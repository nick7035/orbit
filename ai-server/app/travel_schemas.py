"""여행 도우미(여행 팀 옆 패널) 요청·응답 모양. Spring 서버(TripChatService)와 주고받아요.
AI 는 장소 "이름"만 추천하고, 진짜 장소인지는 Spring 이 카카오 지역 검색으로 찾아서 붙여요 (없으면 "찾지 못했어요")."""
from typing import Literal

from pydantic import BaseModel, Field


class TravelTurn(BaseModel):
    role: Literal["user", "assistant"]
    text: str = Field(max_length=4000)
    places: list[str] = Field(default_factory=list, max_length=5, description="그 답에서 추천한 장소")


class TravelChatRequest(BaseModel):
    now: str | None = Field(default=None, description="지금 서울 시각 YYYY-MM-DDTHH:MM")
    tripName: str = ""
    destination: str = ""
    startDate: str | None = None
    endDate: str | None = None
    members: int = 0
    budget: int = 0
    spent: int = 0
    schedule: list[str] = Field(default_factory=list, max_length=120, description="날짜·시간·제목·종류·장소 한 줄씩")
    savedPlaces: list[str] = Field(default_factory=list, max_length=80, description="팀이 저장한 장소 이름·분류")
    conversation: list[TravelTurn] = Field(default_factory=list, max_length=24, description="이전 대화 + 마지막 질문")
    weather: list[str] = Field(default_factory=list, max_length=20, description="여행 날짜의 날씨 예보 한 줄씩")
    candidates: list[str] = Field(default_factory=list, max_length=40,
                                  description="카카오에서 찾은 장소 한 줄씩 (번호 = 목록 순서 + 1)")


class PlaceIdea(BaseModel):
    name: str = Field(description="카카오맵에서 검색할 실제 장소 이름 (예: 안목해변 카페거리, 초당순두부마을). 지어내지 마")
    area: str = Field(default="", description="동네·지역 (예: 강릉 안목). 검색을 정확하게 하려고 써요")
    reason: str = Field(description="추천 이유 한 문장")
    day: str | None = Field(default=None, description="넣기 좋은 날짜 YYYY-MM-DD (여행 기간 안). 모르면 null")
    time: str | None = Field(default=None, description="넣기 좋은 시작 시각 HH:MM. 모르면 null")
    minutes: int | None = Field(default=None, description="머무를 시간(분). 모르면 null")
    kind: str = Field(default="", description="일정 종류 짧게: 식사, 카페, 관광, 이동, 쇼핑, 휴식, 체험")
    ref: int | None = Field(default=None, description="<후보> 목록의 번호. 후보에서 고른 곳이면 꼭 적어. 아니면 null")


class TravelOutput(BaseModel):
    reply: str = Field(description="한국어 답 (짧고 쉬운 말, 6문장 안쪽)")
    places: list[PlaceIdea] = Field(default_factory=list, description="답에서 추천한 장소 (0~5개)")


class TravelChatResponse(BaseModel):
    reply: str
    places: list[PlaceIdea] = Field(default_factory=list)
    model: str = ""


# ── 후보 찾기 전에: 카카오맵에서 무엇을 찾을지 ─────────────────────────────

class PlaceSearch(BaseModel):
    area: str = Field(default="", description="찾을 곳: 일정·저장한 장소 이름, 동네, 시·군. 여행지 전체면 빈 글")
    query: str = Field(default="", description="카카오맵 검색창에 넣을 업종·음식·시설 이름 한 낱말 (예: 순두부, 박물관)")
    category: Literal["FOOD", "CAFE", "SIGHT", "CULTURE", "ACTIVITY", "STAY", "ANY"] = "ANY"


class TravelSearchOutput(BaseModel):
    searches: list[PlaceSearch] = Field(default_factory=list, description="찾을 것 (0~4개). 장소 추천이 필요 없으면 빈 목록")


class TravelSearchResponse(BaseModel):
    searches: list[PlaceSearch] = Field(default_factory=list)
    model: str = ""


# ── 영수증 읽기 (여행 경비 "영수증으로 추가") ─────────────────────────────

class ReceiptRequest(BaseModel):
    image: str = Field(max_length=8_000_000, description="영수증 사진 base64 (5MB 까지, Spring 이 검사해요)")
    mediaType: Literal["image/png", "image/jpeg", "image/webp"]
    today: str | None = Field(default=None, description="오늘 YYYY-MM-DD (연도가 없는 영수증 날짜를 맞출 때)")
    categories: list[str] = Field(default_factory=list, max_length=20, description="고를 수 있는 항목 코드")


class ReceiptOutput(BaseModel):
    is_receipt: bool = Field(description="영수증·계산서·카드 전표 사진이면 true")
    date: str | None = Field(default=None, description="결제한 날 YYYY-MM-DD. 안 보이면 null")
    title: str = Field(default="", description="가게 이름이나 산 것 짧게 (예: 초당순두부 점심, KTX 강릉행)")
    amount: int | None = Field(default=None, description="실제로 낸 최종 합계 금액(원, 숫자만). 안 보이면 null")
    category: str = Field(default="ETC", description="항목 코드 하나: TRANSPORT, STAY, FOOD, SIGHT, SHOPPING, ETC")


class ReceiptResponse(BaseModel):
    date: str | None = None
    title: str = ""
    amount: int | None = None
    category: str = "ETC"
    model: str = ""
