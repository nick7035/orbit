"""AI 비서(일정 질문·캘린더 일정 넣기·회의 예약) 요청·응답 모양. Spring 서버(AssistantService)와 주고받아요.
AI 는 아무것도 만들지 않고 "만들 내용"만 제안해요. 만드는 것은 화면이 사용자 확인을 받은 뒤 기존 API 로 해요."""
from typing import Literal

from pydantic import BaseModel, Field


class ChatTurn(BaseModel):
    role: Literal["user", "assistant"]
    text: str


class EventGroup(BaseModel):
    label: str = Field(description="묶음 이름: 지난주 이전 / 이번 주 지난 날 / 오늘 / 이번 주 남은 날 / 다음 주 / 그 뒤")
    lines: list[str] = Field(default_factory=list, max_length=120, description="그 묶음에 걸친 일정 (여러 날 일정은 걸치는 묶음마다)")


class AssistantRequest(BaseModel):
    now: str | None = Field(default=None, description="지금 서울 시각 YYYY-MM-DDTHH:MM (없으면 서버 시계)")
    teamName: str = ""
    asker: str = Field(default="", description="지금 묻는 사람의 표시 이름")
    members: list[str] = Field(default_factory=list, max_length=100)
    groups: list[EventGroup] = Field(default_factory=list, max_length=10, description="Spring 이 묶음별 한 줄로 줄여 보낸 일정")
    eventsNote: str = ""
    tasks: list[str] = Field(default_factory=list, max_length=80, description="Spring 이 한 줄로 줄여 보낸 안 끝난 카드")
    tasksNote: str = ""
    teamInfo: str = ""
    canEvent: bool = True
    canMeeting: bool = True
    hasTasks: bool = True
    conversation: list[ChatTurn] = Field(min_length=1, max_length=20)


ActionKind = Literal["CREATE_EVENT", "CREATE_MEETING", "DELETE_EVENT", "CANCEL_MEETING"]


class AssistantAction(BaseModel):
    kind: ActionKind = Field(description="CREATE_EVENT 일정 만들기 / CREATE_MEETING 회의 예약 / DELETE_EVENT 일정 지우기 / CANCEL_MEETING 예약 회의 취소")
    title: str = Field(description="일정 또는 회의 제목. 회의에서 말이 없으면 '회의'")
    start: str = Field(description="서울 시각 글자. 시각 있으면 YYYY-MM-DDTHH:MM, 종일이면 YYYY-MM-DD (시간대 표시 없이). 지우기·취소는 빈 글자")
    end: str | None = Field(description="start 와 같은 모양. 없으면 null. 종일은 끝나는 날짜(포함). 회의는 항상 null")
    allDay: bool = Field(description="종일 일정이면 true. 회의는 항상 false")
    location: str | None = Field(description="말한 장소만. 없으면 null")
    description: str | None = Field(description="말한 메모만. 없으면 null")
    targetId: int | None = Field(description="DELETE_EVENT 는 <일정> 줄의 [E번호] 숫자, CANCEL_MEETING 은 [M번호] 숫자. 만들기 제안은 null")


class AssistantOutput(BaseModel):
    """Claude 가 채우는 결과"""
    reply: str = Field(description="사용자에게 할 말 (한국어 해요체, 짧게, 순수 글자만)")
    actions: list[AssistantAction] = Field(description="만들기·지우기·취소 제안 (최대 3개). 질문에 답만 하면 빈 목록")
    needInfo: bool = Field(description="정보가 모자라 되물었으면 true")


class AssistantResponse(BaseModel):
    reply: str
    actions: list[AssistantAction]
    needInfo: bool
    model: str
