"""요청·응답 모양. Spring 서버와 주고받는 JSON 이 이 모양이에요."""
from typing import Literal

from pydantic import BaseModel, Field


class ChatMessage(BaseModel):
    id: int
    sender: str = Field(description="보낸 사람 이름 (화면에 보이는 이름)")
    content: str
    sentAt: str | None = Field(default=None, description="보낸 시각 (ISO 문자열)")


class Member(BaseModel):
    userId: int
    name: str = Field(description="화면에 보이는 이름 (별명이 있으면 별명)")


class SummarizeRequest(BaseModel):
    roomName: str | None = None
    messages: list[ChatMessage] = Field(min_length=1, max_length=500)
    members: list[Member] = Field(default_factory=list, description="팀원 목록. 할 일 담당자는 이 안에서만 골라요")
    existingTasks: list[str] = Field(default_factory=list, description="보드에 이미 있는 카드 제목. 겹치는 할 일은 제안하지 않아요")
    today: str | None = Field(default=None, description="오늘 날짜 YYYY-MM-DD (서울). 비우면 AI 서버가 계산해요")


class RequestItem(BaseModel):
    """누가 누구에게 무엇을 부탁했는지"""
    to: str = Field(description="부탁받은 사람 이름. 대화에 나온 이름 그대로")
    by: str = Field(description="부탁한 사람 이름")
    content: str = Field(description="부탁한 내용 한 문장")


class TaskDraft(BaseModel):
    """Claude 가 뽑은 할 일 제안"""
    title: str = Field(description="카드 제목. '~하기' 꼴의 짧은 말")
    assigneeUserId: int | None = Field(description="담당자 userId. 팀원 목록에 있는 사람만, 모르면 null")
    dueDate: str | None = Field(description="마감일 YYYY-MM-DD. 대화에 기한이 없으면 null")
    sourceMessageId: int | None = Field(description="이 할 일이 나온 메시지 번호")
    reason: str = Field(description="왜 할 일로 봤는지 한 문장")


class Summary(BaseModel):
    """Claude 가 채워 주는 결과 (structured outputs 로 이 모양이 보장돼요)"""
    decided: list[str] = Field(description="결정된 것. 한 항목에 한 문장")
    discussing: list[str] = Field(description="아직 논의 중인 것. 한 항목에 한 문장")
    requests: list[RequestItem] = Field(description="누군가에게 요청된 것")
    tasks: list[TaskDraft] = Field(description="보드에 카드로 만들 만한 할 일 제안")


class TaskSuggestion(TaskDraft):
    assigneeName: str | None = Field(default=None, description="담당자 이름 (팀원 목록에서 채워요)")


class ReportTask(BaseModel):
    """주간 리포트에 나온 카드 한 장"""
    title: str
    assignee: str | None = Field(default=None, description="담당자 이름. 없으면 null")
    status: str | None = Field(default=None, description="목표 카드면 DONE(달성) / MISSED(못 함) / PENDING(마감 전)")
    dueDate: str | None = None
    daysOverdue: int | None = Field(default=None, description="넘어온 카드면 며칠 지났는지")


class ReportMember(BaseModel):
    name: str
    done: int = Field(description="그 주에 완료한 카드 수")
    uploads: int


class ReportSignal(BaseModel):
    """서버가 규칙으로 찾은 사실 하나 (밀린 선행 작업, 한 사람에게 몰린 마감 …)"""
    id: str
    text: str


class ReportCommentRequest(BaseModel):
    """주간 리포트 한 주치. Spring 의 ReportService 가 보내요"""
    teamName: str | None = None
    weekStart: str = Field(description="그 주 월요일 YYYY-MM-DD")
    weekEnd: str = Field(description="그 주 일요일 YYYY-MM-DD")
    goalTotal: int
    goalDone: int
    goalPercent: int | None = Field(default=None, description="목표 달성 비율. 목표가 없으면 null")
    progressPercent: int = Field(description="팀 전체 진행률")
    progressDelta: int | None = Field(default=None, description="지난 리포트 대비 진행률 변화 (%p)")
    goals: list[ReportTask] = Field(default_factory=list, max_length=200)
    completed: list[ReportTask] = Field(default_factory=list, max_length=200)
    carriedOver: list[ReportTask] = Field(default_factory=list, max_length=200, description="못 끝내서 다음 주로 넘어간 카드")
    nextWeek: list[ReportTask] = Field(default_factory=list, max_length=200, description="다음 주에 마감인 카드")
    members: list[ReportMember] = Field(default_factory=list, max_length=100)
    signals: list[ReportSignal] = Field(default_factory=list, max_length=12, description="서버가 찾은 신호. 짚을 것의 근거")


class ReportInsight(BaseModel):
    """회의에서 바로 쓸 한 가지. 근거로 삼은 신호 번호를 꼭 대요"""
    kind: Literal["RISK", "SUGGEST", "AGENDA"] = Field(description="RISK(위험) / SUGGEST(제안) / AGENDA(회의 안건)")
    text: str = Field(description="한두 문장, 존댓말")
    signals: list[str] = Field(description="근거로 삼은 <신호> 번호 (예: S1)")


class ReportNoteDraft(BaseModel):
    """Claude 가 채워 주는 모양"""
    comment: str = Field(description="한 주를 돌아보는 한두 문장")
    insights: list[ReportInsight] = Field(description="최대 6개. 신호가 없으면 빈 목록")


class ReportCommentResponse(BaseModel):
    comment: str = Field(description="AI 한마디 (한두 문장)")
    insights: list[ReportInsight] = Field(default_factory=list, description="위험·제안·회의 안건")
    model: str = Field(description="쓴 모델. 가짜 모드면 'fake'")


# ── 기여도: 내가 한 일 글로 정리 (POST /contribution/write) ──

class WorkItem(BaseModel):
    no: int = Field(description="번호. 글의 근거로 이 번호를 대요")
    kind: str = Field(description="업무 완료 / 파일 기여 / 코드 커밋 …")
    title: str
    date: str = Field(description="YYYY-MM-DD")


class ContributionWriteRequest(BaseModel):
    teamName: str | None = None
    period: str
    style: Literal["SUBMIT", "PORTFOLIO"] = Field(description="SUBMIT(과제 제출용) / PORTFOLIO(포트폴리오용)")
    items: list[WorkItem] = Field(min_length=1, max_length=150)


class WorkSection(BaseModel):
    title: str = Field(description="비슷한 일을 묶은 소제목")
    body: str = Field(description="그 일을 설명하는 글 1~4문장")
    items: list[int] = Field(description="근거로 삼은 활동 번호")


class WorkDraft(BaseModel):
    sections: list[WorkSection]


class ContributionWriteResponse(WorkDraft):
    model: str = Field(description="쓴 모델. 가짜 모드면 'fake'")


class SummarizeResponse(BaseModel):
    decided: list[str]
    discussing: list[str]
    requests: list[RequestItem]
    tasks: list[TaskSuggestion]
    model: str = Field(description="요약에 쓴 모델. 가짜 모드면 'fake'")


# ── 자료 요약·태그 (POST /files/summarize) ──

class FileSummaryDraft(BaseModel):
    """Claude 가 채워 주는 자료 요약 (structured outputs 로 이 모양이 보장돼요)"""
    lines: list[str] = Field(description="정확히 세 문장: 어떤 자료인지 / 핵심 내용 / 팀에서 쓸 곳이나 눈여겨볼 점")
    tags: list[str] = Field(description="자료의 주제·용도를 나타내는 짧은 한국어 명사 2~5개. '#' 없이")


class FileSummaryResponse(BaseModel):
    status: str = Field(description="DONE(요약함) 또는 SKIPPED(요약하지 않는 형식이거나 글자가 없음)")
    lines: list[str] = Field(default_factory=list, description="세 줄 요약")
    tags: list[str] = Field(default_factory=list, description="태그 2~5개")
    reason: str | None = Field(default=None, description="SKIPPED 인 이유 (화면에 보여 줘요)")
    truncated: bool = Field(default=False, description="파일이 길어서 앞부분만 읽었는지")
    model: str | None = Field(default=None, description="요약에 쓴 모델. 가짜 모드면 'fake'")


# ── 회의 음성 → 글 ──

class TranscribeSegment(BaseModel):
    startMs: int
    endMs: int
    text: str


class TranscribeResponse(BaseModel):
    """segments 가 비어 있으면 말소리가 없는 녹음이에요"""
    segments: list[TranscribeSegment]
    model: str


class TranscribeStatus(BaseModel):
    ready: bool
    model: str
    fake: bool = False
    reason: str | None = None


# ── AI 회의록 작성 (POST /meetings/minutes) ──

class TranscriptEntry(BaseModel):
    speaker: str = Field(description="말한 사람 이름")
    at: str | None = Field(default=None, description="시각 표기 (예: 10:15)")
    text: str


class MeetingChatEntry(BaseModel):
    sender: str
    at: str | None = None
    content: str


class MeetingMinutesRequest(BaseModel):
    title: str = Field(min_length=1, max_length=200)
    date: str | None = Field(default=None, description="회의 날짜 YYYY-MM-DD (서울)")
    attendees: list[str] = Field(default_factory=list, max_length=100)
    transcript: list[TranscriptEntry] = Field(default_factory=list, max_length=5000)
    chats: list[MeetingChatEntry] = Field(default_factory=list, max_length=500)
    truncatedByTime: bool = Field(default=False, description="시간 제한(예: 30분)으로 뒷부분이 제외됐는지")
    limitMinutes: int | None = Field(default=None, description="적용된 정리 최대 시간(분)")


class MinutesAgenda(BaseModel):
    title: str = Field(description="안건 제목 (짧고 명확하게)")
    points: list[str] = Field(description="해당 안건에서 논의된 핵심 내용 (항목당 한 문장)")


class MinutesActionItem(BaseModel):
    title: str = Field(description="할 일 내용 ('~하기' 꼴의 짧은 문장)")
    assignee: str | None = Field(default=None, description="담당자 이름. 분명하지 않으면 null")
    dueDate: str | None = Field(default=None, description="마감일 YYYY-MM-DD 또는 언급된 기한. 없으면 null")
    reason: str | None = Field(default=None, description="배경이나 참고 한 문장. 없으면 null")


class MeetingMinutesDraft(BaseModel):
    """Claude 가 채워 주는 최종 회의록 (Structured Outputs)"""
    overview: str = Field(description="회의 핵심 요약 (2~3문장, 존댓말)")
    agendas: list[MinutesAgenda] = Field(description="안건별 논의 내용")
    decided: list[str] = Field(description="합의해 결정된 사항 (항목당 한 문장)")
    discussing: list[str] = Field(description="결론이 나지 않아 추가 논의가 필요한 사항")
    actionItems: list[MinutesActionItem] = Field(description="누가 무엇을 하기로 했는지 분명한 할 일")


class ChunkSummaryDraft(BaseModel):
    """긴 회의 분할(Map) 단계의 구간 중간 요약"""
    topics: list[MinutesAgenda] = Field(description="이 구간에서 논의된 안건과 핵심 내용")
    decided: list[str] = Field(description="이 구간에서 결정된 사항")
    discussing: list[str] = Field(description="이 구간에서 추가 논의로 남은 사항")
    actionItems: list[MinutesActionItem] = Field(description="이 구간에서 나온 할 일")


class MeetingMinutesResponse(BaseModel):
    overview: str
    agendas: list[MinutesAgenda] = Field(default_factory=list)
    decided: list[str] = Field(default_factory=list)
    discussing: list[str] = Field(default_factory=list)
    actionItems: list[MinutesActionItem] = Field(default_factory=list)
    truncated: bool = Field(default=False, description="시간 제한이나 길이 상한으로 일부만 반영됐는지")
    chunks: int = Field(default=1, description="분할 처리한 구간 수 (단일 호출이면 1)")
    model: str = Field(description="사용한 모델. 가짜 모드면 'fake'")
