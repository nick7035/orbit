"""Orbit AI 서버. Spring 서버만 불러요 (화면이 직접 부르지 않아요).

켜기: 6_AI 서버 실행.bat  →  http://localhost:8000/docs (Swagger)
"""
import hmac
import ipaddress
import os
from pathlib import Path

from dotenv import load_dotenv

load_dotenv(Path(__file__).resolve().parent.parent / ".env")

import anyio  # noqa: E402
from fastapi import FastAPI, File, Form, UploadFile  # noqa: E402
from fastapi.responses import JSONResponse  # noqa: E402
from starlette.exceptions import HTTPException as StarletteHTTPException  # noqa: E402

from . import assistant, claude, code_ai, files, market_ai, minutes, receipt, stt, travel  # noqa: E402
from .assistant_schemas import AssistantRequest, AssistantResponse  # noqa: E402
from . import community_ai, community_schemas  # noqa: E402
from .code_schemas import (CommitMessageRequest, CommitMessageResponse, PrDraftRequest,  # noqa: E402
                           PrDraftResponse, ReviewRequest, ReviewResponse)
from .market_schemas import (AnalysisRequest, AnalysisResponse, CheckRequest, CheckResponse,  # noqa: E402
                             DevlogRequest, DevlogResponse, PlanRequest, PlanResponse, RequestSummaryResponse, RequestText, RequestDraftRequest, RequestDraftResponse)
from .travel_schemas import (ReceiptRequest, ReceiptResponse, TravelChatRequest, TravelChatResponse,  # noqa: E402
                             TravelSearchResponse)
from .schemas import (ContributionWriteRequest, ContributionWriteResponse, FileSummaryResponse, MeetingMinutesRequest, MeetingMinutesResponse,  # noqa: E402
                      ReportCommentRequest, ReportCommentResponse,
                      SummarizeRequest, SummarizeResponse, TranscribeResponse, TranscribeStatus)

app = FastAPI(title="Orbit AI 서버", version="0.2.0")

# 음성 변환은 모델 하나를 같이 써서 한 번에 하나씩이에요
_stt_limiter = anyio.CapacityLimiter(1)


# 받는 본문 크기 상한 (파일 30MB + 여유). Spring 이 chunked 로 보내면 Content-Length 가 없어서 받은 바이트로도 세요
MAX_BODY = 32 * 1024 * 1024


class BodyTooLarge(StarletteHTTPException):
    """본문을 읽는 도중 상한을 넘었을 때 (FastAPI 가 일반 예외는 400 으로 바꾸지만 HTTPException 은 그대로 둬요)"""

    def __init__(self):
        super().__init__(status_code=413, detail="TOO_LARGE")


_TOO_LARGE = {"code": "TOO_LARGE", "message": "보낸 내용이 너무 커요"}


class LimitBodySize:
    """순수 ASGI 미들웨어: 본문이 MAX_BODY 를 넘으면 413. 토큰 검사 안쪽에 둬서 틀린 토큰은 본문을 받기 전에 401 이에요"""

    def __init__(self, app):
        self.app = app

    async def __call__(self, scope, receive, send):
        if scope["type"] != "http":
            await self.app(scope, receive, send)
            return
        for name, value in scope["headers"]:
            if name == b"content-length":
                try:
                    declared = int(value)
                except ValueError:
                    break  # 숫자가 아니면 무시하고 받은 바이트로 세요
                if declared > MAX_BODY:
                    await JSONResponse(status_code=413, content=_TOO_LARGE)(scope, receive, send)
                    return
                break

        received = 0

        async def limited_receive():
            nonlocal received
            message = await receive()
            if message["type"] == "http.request":
                received += len(message.get("body", b""))
                if received > MAX_BODY:
                    raise BodyTooLarge()
            return message

        await self.app(scope, limited_receive, send)


# 나중에 더한 것이 바깥이에요: 토큰 검사(바깥) → 본문 크기(안쪽)
app.add_middleware(LimitBodySize)


def _is_loopback(request) -> bool:
    """같은 PC 에서 온 요청인지 (127.0.0.0/8, ::1, ::ffff:127.x). 주소를 읽을 수 없으면 아니에요"""
    if request.client is None:
        return False
    try:
        ip = ipaddress.ip_address(request.client.host)
    except ValueError:
        return False
    if ip.version == 6 and ip.ipv4_mapped is not None:  # Python 버전마다 ::ffff:127.x 를 달리 봐요
        ip = ip.ipv4_mapped
    return ip.is_loopback


@app.middleware("http")
async def require_internal_token(request, call_next):
    """AI_INTERNAL_TOKEN 이 설정돼 있으면 /health 말고는 같은 값의 X-Internal-Token 이 있어야 해요.
    토큰이 비어 있으면 로컬 개발이라고 보고 같은 PC 에서 온 요청만 통과시켜요 (밖에서 오면 401)"""
    token = os.getenv("AI_INTERNAL_TOKEN", "").strip()
    if request.url.path != "/health":
        if not token:
            if not _is_loopback(request):
                return JSONResponse(status_code=401, content={
                    "code": "UNAUTHORIZED",
                    "message": "AI 서버에 토큰이 없어서 같은 PC 의 요청만 받아요. 양쪽 .env 에 AI_INTERNAL_TOKEN 을 같은 값으로 넣어 주세요."})
        else:
            given = request.headers.get("x-internal-token", "")
            if not hmac.compare_digest(given.encode(), token.encode()):
                return JSONResponse(status_code=401, content={
                    "code": "UNAUTHORIZED",
                    "message": "AI 서버 토큰이 맞지 않아요. 양쪽 .env 의 AI_INTERNAL_TOKEN 을 확인해 주세요."})
    return await call_next(request)


@app.exception_handler(BodyTooLarge)
async def body_too_large_handler(_, e: BodyTooLarge):
    return JSONResponse(status_code=413, content=_TOO_LARGE)


@app.exception_handler(claude.AiError)
async def ai_error_handler(_, e: claude.AiError):
    return JSONResponse(status_code=e.status, content={"code": "AI_ERROR", "message": e.message})


@app.get("/health", summary="서버 상태와 모드 (가짜 모드인지)")
def health():
    return {"status": "ok", "model": claude.model_name(), "fake": claude.is_fake()}


@app.post("/summarize", response_model=SummarizeResponse, summary="채팅 요약 (결정 / 논의 중 / 요청)")
def summarize(req: SummarizeRequest):
    return claude.summarize(req)


@app.post("/assistant", response_model=AssistantResponse,
          summary="AI 비서 (일정·할 일 질문 답하기, 일정 넣기·회의 예약 제안. 직접 만들지는 않아요)")
def assistant_chat(req: AssistantRequest):
    return assistant.respond(req)


@app.post("/travel/searches", response_model=TravelSearchResponse,
          summary="여행 도우미 준비: 카카오맵에서 무엇을 어디서 찾을지 정해요 (0~4개)")
def travel_searches(req: TravelChatRequest):
    return travel.searches(req)


@app.post("/travel/chat", response_model=TravelChatResponse,
          summary="여행 도우미 (여행 팀 옆 패널: 일정 짜기·장소 추천. 장소는 Spring 이 카카오로 찾아 붙여요)")
def travel_chat(req: TravelChatRequest):
    return travel.respond(req)


@app.post("/travel/receipt", response_model=ReceiptResponse,
          summary="영수증 사진 → 지출 초안 (날짜·내용·금액·항목). 사진은 저장하지 않아요")
def travel_receipt(req: ReceiptRequest):
    return receipt.read(req)


@app.post("/report-comment", response_model=ReportCommentResponse, summary="주간 리포트 AI: 한마디 + 위험·제안·회의 안건")
def report_comment(req: ReportCommentRequest):
    return claude.report_comment(req)


@app.post("/contribution/write", response_model=ContributionWriteResponse,
          summary="내가 한 일을 글로 정리 (제출용·포트폴리오용)")
def contribution_write(req: ContributionWriteRequest):
    return claude.contribution_write(req)


@app.post("/code/commit-message", response_model=CommitMessageResponse, summary="커밋 메시지 초안 (바뀐 줄 → 'feat: ...')")
def code_commit_message(req: CommitMessageRequest):
    return code_ai.commit_message(req)


@app.post("/code/pr-draft", response_model=PrDraftResponse, summary="PR 제목·설명 초안")
def code_pr_draft(req: PrDraftRequest):
    return code_ai.pr_draft(req)


@app.post("/code/review", response_model=ReviewResponse, summary="PR 리뷰 (버그·보안·제안)")
def code_review(req: ReviewRequest):
    return code_ai.review(req)


@app.post("/community/check", response_model=community_schemas.CheckResponse)
def community_check(req: community_schemas.Items):
    return community_ai.check(req)


@app.post("/community/setup-opinion", response_model=community_schemas.OpinionResponse)
def community_opinion(req: community_schemas.Items):
    return community_ai.opinion(req)


@app.post("/market/request-summary", response_model=RequestSummaryResponse,
          summary="외주 의뢰 AI 요약 (한 줄 · 요구사항 · 결과물 · 확인할 점)")
def market_request_summary(req: RequestText):
    return market_ai.request_summary(req)


@app.post("/market/analysis", response_model=AnalysisResponse,
          summary="받은 의뢰 분석 (요약 · 기능 설계 · 할 일 초안 · 견적 초안)")
def market_analysis(req: AnalysisRequest):
    return market_ai.analyze(req)


@app.post("/market/request-check", response_model=CheckResponse,
          summary="의뢰 올리기 점검 (예상 기간 · 빠진 요구사항)")
def market_request_check(req: CheckRequest):
    return market_ai.check(req)


@app.post("/market/request-draft", response_model=RequestDraftResponse,
          summary="의뢰 글 정리 (질문에 답한 것 → 제목 · 설명 · 받을 것)")
def market_request_draft(req: RequestDraftRequest):
    return market_ai.request_draft(req)


@app.post("/market/plan", response_model=PlanResponse,
          summary="외주 팀 공간 할 일 쪼개기 (단계별 화면·API·디자인 카드 + 할 내용 + 담당 추천)")
def market_plan(req: PlanRequest):
    return market_ai.plan(req)


@app.post("/market/devlog", response_model=DevlogResponse,
          summary="외주 진행 일지 초안 (의뢰인용 쉬운 말: 한 일 · 다음 할 일 · 확인 부탁)")
def market_devlog(req: DevlogRequest):
    return market_ai.devlog(req)


@app.post("/files/summarize", response_model=FileSummaryResponse,
          summary="자료 세 줄 요약과 태그 (PDF·Word·PowerPoint·Excel·한글 hwpx·글 파일)")
def summarize_file(
    file: UploadFile = File(description="파일 내용"),
    name: str = Form(description="파일 이름 (확장자로 형식을 판단해요)"),
    teamTags: list[str] = Form(default=[], description="팀이 이미 쓰는 태그. 비슷하면 이 태그를 그대로 써요"),
):
    data = file.file.read(files.MAX_BYTES + 1)
    return files.summarize_file(name, data, teamTags)


@app.get("/transcribe/status", response_model=TranscribeStatus, summary="음성 변환을 할 수 있는 상태인지")
def transcribe_status():
    return stt.status()


@app.post("/transcribe", response_model=TranscribeResponse, summary="회의 음성 → 글 (한 사람의 녹음 한 조각)")
async def transcribe(file: UploadFile = File(description="webm·ogg·mp4 음성")):
    data = await file.read(stt.MAX_BYTES + 1)
    # 차례를 기다리는 동안 다른 API 와 같이 쓰는 스레드를 잡지 않게, 음성 변환 자리(1개)를 따로 둬요
    return await anyio.to_thread.run_sync(stt.transcribe, data, limiter=_stt_limiter)


@app.post("/meetings/minutes", response_model=MeetingMinutesResponse,
          summary="AI 회의록 작성 (음성 기록 + 회의 채팅, 긴 회의는 구간 분할 Map-Reduce)")
def meeting_minutes(req: MeetingMinutesRequest):
    return minutes.generate_minutes(req)
