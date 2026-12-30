"""외주 마켓 AI (의뢰 요약 · 받은 의뢰 분석 · 의뢰 올리기 점검) 요청·응답 모양. Spring 서버와 주고받아요."""
from typing import Literal

from pydantic import BaseModel, Field


class RequestText(BaseModel):
    """의뢰 내용 (의뢰 상세·의뢰함·올리기 폼 공통)"""
    title: str = Field(max_length=200)
    description: str = Field(default="", max_length=20000)
    category: str | None = Field(default=None, description="DEV_APP, DEV_WEB, DESIGN, DOC, VIDEO, MARKETING")
    budgetType: str | None = Field(default=None, description="FIXED 금액 고정 / RANGE 범위 / QUOTE 견적 받기")
    budgetMin: int | None = None
    budgetMax: int | None = None
    workDays: int | None = Field(default=None, ge=1, le=365, description="희망 작업 기간(일): 외주가 시작된 날부터. 없으면 협의")
    deliverables: list[str] = Field(default_factory=list, max_length=30)


# ── ① 의뢰 AI 요약 ─────────────────────────────────────────────

class RequestSummary(BaseModel):
    """Claude 가 채우는 결과"""
    oneLine: str = Field(description="무엇을 맡기려는지 한 문장 (40자 안팎)")
    requirements: list[str] = Field(description="꼭 필요한 요구사항. 짧은 문장 3~7개")
    deliverables: list[str] = Field(description="받고 싶어 하는 결과물 (파일·화면·문서 등). 없으면 빈 목록")
    questions: list[str] = Field(description="지원 전에 의뢰인에게 확인하면 좋은 점. 0~5개")


class RequestSummaryResponse(RequestSummary):
    model: str


# ── ② 받은 의뢰 분석 (작업자) ───────────────────────────────────

class ProfileInfo(BaseModel):
    name: str = ""
    skills: list[str] = Field(default_factory=list, max_length=50)
    members: list[str] = Field(default_factory=list, max_length=30, description="팀원 이름 (개인이면 본인)")


class AnalysisRequest(BaseModel):
    request: RequestText
    profile: ProfileInfo = Field(default_factory=ProfileInfo)


class Feature(BaseModel):
    area: str = Field(description="어느 쪽 기능인지 묶음 이름 (예: 고객 앱, 관리자 웹, 공통·서버, 디자인, 문서)")
    name: str = Field(description="기능 이름 (예: 회원가입·로그인)")
    part: Literal["SCREEN", "SERVER", "ETC"] = Field(description="SCREEN 화면 / SERVER 서버·DB / ETC 디자인·문서·배포 등")
    level: Literal["EASY", "NORMAL", "HARD"]
    note: str | None = Field(default=None, description="어려운 이유나 주의점 한 줄 (없으면 null)")


class StackItem(BaseModel):
    layer: str = Field(description="어디에 쓰는지 (예: 앱, 웹 화면, 서버, DB, 결제, 배포·호스팅, 디자인 툴)")
    tech: str = Field(description="추천 기술 이름 (예: React Native, Spring Boot, PostgreSQL, 토스페이먼츠, Figma)")
    reason: str = Field(description="왜 이걸 쓰는지 한 문장")
    teamHas: bool = Field(default=False, description="프로필 기술에 있는지 (서버가 다시 맞춰요)")


class TaskDraft(BaseModel):
    title: str = Field(description="할 일 카드 제목 (짧게)")
    milestone: str = Field(description="어느 단계에 들어가는지 (quote.milestones 의 title 중 하나)")
    assignee: str | None = Field(default=None, description="팀원 이름 중 맞는 사람. 모르면 null")


class StepDraft(BaseModel):
    title: str
    ratioPct: int = Field(description="정산 비율 %. 모두 더하면 100")
    days: int | None = Field(default=None, description="이 단계에 걸리는 날 수")


class QuoteDraft(BaseModel):
    price: int = Field(description="제안 금액 (원)")
    days: int = Field(description="전체 작업 기간 (일)")
    milestones: list[StepDraft] = Field(description="2~5단계")
    reason: str = Field(description="금액·기간을 이렇게 잡은 이유 한두 문장")


class Analysis(BaseModel):
    """Claude 가 채우는 결과"""
    oneLine: str
    requirements: list[str]
    questions: list[str] = Field(description="의뢰인에게 물어볼 것 0~5개")
    features: list[Feature] = Field(description="만들어야 할 기능 3~20개, area 로 묶어서")
    stack: list[StackItem] = Field(description="추천 기술 3~10개. 프로필 기술로 할 수 있으면 그걸 우선")
    risks: list[str] = Field(description="일정·비용이 늘 수 있는 위험 0~5개 (예: 앱스토어 심사, 결제 계약)")
    tasks: list[TaskDraft] = Field(description="할 일 초안 3~20개")
    quote: QuoteDraft


class Fit(BaseModel):
    """팀 기술과 맞는 정도 (서버가 계산)"""
    level: Literal["HIGH", "MID", "LOW"]
    matched: int
    total: int
    label: str


class AnalysisResponse(Analysis):
    fit: Fit
    model: str


# ── ③ 의뢰 올리기 점검 (의뢰인) ─────────────────────────────────

class PastProject(BaseModel):
    title: str
    days: int = Field(description="계약부터 완료까지 걸린 날")
    amount: int | None = None


class CheckRequest(BaseModel):
    request: RequestText
    history: list[PastProject] = Field(default_factory=list, max_length=20,
                                       description="같은 분야에서 Orbit 으로 끝난 외주 (예상 기간 근거)")


class Missing(BaseModel):
    point: str = Field(description="빠진 점 (예: 개인정보 수집 동의)")
    why: str = Field(description="왜 필요한지 한 문장")
    addText: str = Field(description="의뢰 설명에 그대로 붙일 수 있는 한두 문장 (의뢰인 말투)")


class Check(BaseModel):
    """Claude 가 채우는 결과"""
    minDays: int
    maxDays: int
    daysReason: str = Field(description="예상 기간의 근거 한 문장")
    missing: list[Missing] = Field(description="빠진 요구사항 0~6개. 중요한 것부터")
    good: list[str] = Field(description="잘 쓴 점 0~3개")


class CheckResponse(Check):
    model: str


# ── ③' 의뢰 글 정리 (질문에 답한 것 → 제목·설명) ───────────────────

class RequestDraftRequest(BaseModel):
    category: str | None = None
    what: str = Field(min_length=1, max_length=3000, description="무엇을 맡기고 싶은지 의뢰인이 적은 말")
    needs: list[str] = Field(default_factory=list, max_length=20, description="꼭 필요하다고 고르거나 적은 것")


class RequestDraft(BaseModel):
    """Claude 가 채우는 결과"""
    title: str = Field(description="의뢰 제목. 무엇을 맡기는지 한눈에 (30자 안팎)")
    description: str = Field(description="의뢰 설명. 의뢰인 말투 (~해요). 문단과 '- ' 목록")
    deliverables: list[str] = Field(description="받을 결과물 0~5개. 답에서 알 수 있는 것만")


class RequestDraftResponse(RequestDraft):
    model: str


# ── ④ 외주 팀 공간 할 일 쪼개기 ────────────────────────────────

class PlanStep(BaseModel):
    title: str
    description: str | None = Field(default=None, description="이 단계에서 낼 것")
    dueDate: str | None = None


class PlanMember(BaseModel):
    name: str
    skills: list[str] = Field(default_factory=list, max_length=30)


class PlanRequest(BaseModel):
    title: str = Field(max_length=200)
    category: str | None = None
    description: str = Field(default="", max_length=20000, description="의뢰 내용 또는 서비스 설명")
    includes: list[str] = Field(default_factory=list, max_length=30, description="서비스 패키지에 포함된 것")
    steps: list[PlanStep] = Field(min_length=1, max_length=20, description="계약 단계 (순서대로)")
    members: list[PlanMember] = Field(default_factory=list, max_length=30)
    hints: list[str] = Field(default_factory=list, max_length=40, description="의뢰함 AI 분석에서 나온 기능·할 일 (참고)")


class PlanTask(BaseModel):
    step: int = Field(description="몇 번째 단계인지 (1부터)")
    title: str = Field(description="할 일 카드 제목. 무엇을 만드는지 구체적으로 (예: '로그인·회원가입 화면', '주문 API')")
    detail: str = Field(description="무엇을 해야 하는지 2~5줄: 들어갈 화면 요소·기능·완료 기준")
    kind: Literal["SCREEN", "SERVER", "DESIGN", "DOC", "TEST", "ETC"] = Field(
        description="SCREEN 화면 구현 / SERVER API·DB / DESIGN 디자인 / DOC 문서·기획 / TEST 테스트·배포 / ETC")
    assignee: str | None = Field(default=None, description="팀원 이름 중 맞는 사람. 모르면 null")
    checklist: list[str] = Field(default_factory=list, max_length=10,
                                 description="체크박스로 들어갈 세부 작업·완료 기준 3~7개. 하나씩 끝낼 수 있게 짧고 구체적으로")
    priority: Literal["HIGH", "MEDIUM", "LOW"] = Field(
        default="MEDIUM", description="HIGH 다른 일이 기다리는 일·핵심 기능 / MEDIUM 보통 / LOW 마무리·있으면 좋은 것")
    estimateHours: int | None = Field(default=None, description="예상 작업 시간 (시간 단위, 1~80). 모르면 null")


class Plan(BaseModel):
    """Claude 가 채우는 결과"""
    tasks: list[PlanTask] = Field(description="단계마다 2~8개, 모두 30개 이하")


class PlanResponse(Plan):
    model: str


# ── ⑤ 외주 진행 일지 초안 (의뢰인에게 보낼 쉬운 말) ──────────────────

class DevlogStep(BaseModel):
    title: str = Field(max_length=200)
    status: str = Field(description="PENDING 예정 / SUBMITTED 납품함 / REVISION 수정 요청 / APPROVED 승인")
    dueDate: str | None = None


class DevlogRequest(BaseModel):
    title: str = Field(max_length=200, description="외주 제목")
    category: str | None = None
    periodStart: str
    periodEnd: str
    progressPct: int = Field(default=0, ge=0, le=100, description="할 일 보드 전체 진행률")
    steps: list[DevlogStep] = Field(default_factory=list, max_length=20)
    doneTasks: list[str] = Field(default_factory=list, max_length=40, description="이번 기간에 끝낸 할 일 카드")
    openTasks: list[str] = Field(default_factory=list, max_length=20, description="아직 안 끝난 카드")
    commits: list[str] = Field(default_factory=list, max_length=60, description="커밋 메시지 첫 줄 (근거로만)")
    images: list[str] = Field(default_factory=list, max_length=20, description="이번 기간에 올린 그림 파일 이름")
    minutes: list[str] = Field(default_factory=list, max_length=4, description="회의록 요약")
    previousTitle: str | None = Field(default=None, description="지난번 공유한 일지 제목")


class DevlogDraft(BaseModel):
    """Claude 가 채우는 결과"""
    title: str = Field(description="이번 기간을 한 문장으로 (예: '예약 화면과 관리자 페이지를 만들었어요')")
    body: str = Field(description="이번에 한 일 2~5줄, 줄마다 '- '. 의뢰인이 쓰는 말로")
    nextPlan: str = Field(description="다음에 할 일 1~3줄, 줄마다 '- '")
    question: str | None = Field(default=None, description="의뢰인에게 꼭 확인받을 것 한 문장. 없으면 null")


class DevlogResponse(DevlogDraft):
    model: str
