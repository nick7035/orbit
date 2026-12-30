"""실시간 코딩 AI (커밋 메시지 · PR 초안 · 리뷰) 요청·응답 모양. Spring 서버와 주고받아요."""
from typing import Literal

from pydantic import BaseModel, Field


class FileDiff(BaseModel):
    path: str
    status: str = Field(description="A 새 파일 / M 고침 / D 지움 (GitHub PR 이면 added / modified / removed)")
    diff: str = Field(default="", description="바뀐 줄 (unified diff 모양). 비밀 값은 Spring 서버가 미리 가려서 보내요")
    truncated: bool = Field(default=False, description="너무 길어서 잘랐는지")


class TaskRef(BaseModel):
    number: int
    title: str


# ── 커밋 메시지 ───────────────────────────────────────────────

class CommitMessageRequest(BaseModel):
    branch: str
    files: list[FileDiff] = Field(min_length=1, max_length=60)
    tasks: list[TaskRef] = Field(default_factory=list, description="아직 안 끝난 할 일 카드. 관련 있으면 #번호를 붙여요")


class CommitDraft(BaseModel):
    """Claude 가 채우는 결과"""
    type: Literal["feat", "fix", "refactor", "style", "db", "docs", "chore", "test"] = Field(
        description="feat 새 기능 / fix 버그 / refactor 정리 / style 화면 / db 마이그레이션 / docs 문서 / chore 설정 / test 테스트")
    subject: str = Field(description="한 일을 한국어 한 줄로 (60자 안쪽, 마침표 없이). 종류 접두어는 빼고")
    body: list[str] = Field(description="바뀐 점을 짧은 한국어 문장 0~5개. 한 줄 제목으로 충분하면 빈 목록")
    doneTasks: list[int] = Field(description="이 커밋으로 끝난 것이 분명한 할 일 번호. 애매하면 넣지 마")


class CommitMessageResponse(BaseModel):
    message: str = Field(description="그대로 커밋 메시지로 쓸 수 있는 글")
    doneTasks: list[int]
    model: str


# ── PR 초안 ──────────────────────────────────────────────────

class PrDraftRequest(BaseModel):
    head: str
    base: str
    files: list[FileDiff] = Field(min_length=1, max_length=100)
    commits: list[str] = Field(default_factory=list, description="이 브랜치의 커밋 메시지 (최근 것부터)")


class PrDraft(BaseModel):
    title: str = Field(description="PR 제목 한국어 한 줄 (60자 안쪽)")
    what: list[str] = Field(description="무엇을 했는지 1~6개")
    howToCheck: list[str] = Field(description="리뷰어가 확인하는 방법 1~4개 (화면 주소, 눌러 볼 것 등)")
    notes: list[str] = Field(description="DB 변경·설정 변경·주의할 점. 없으면 빈 목록")


class PrDraftResponse(BaseModel):
    title: str
    body: str = Field(description="PR 설명 (마크다운)")
    model: str


# ── 리뷰 ─────────────────────────────────────────────────────

class ReviewRequest(BaseModel):
    title: str
    body: str = ""
    head: str
    base: str
    files: list[FileDiff] = Field(min_length=1, max_length=100)


class ReviewComment(BaseModel):
    file: str = Field(description="파일 경로. 받은 파일 목록에 있는 것만")
    line: int | None = Field(description="새 코드 기준 줄 번호. 모르면 null")
    severity: Literal["BUG", "SECURITY", "SUGGESTION", "QUESTION"]
    comment: str = Field(description="한국어 1~3문장. 왜 문제인지와 어떻게 고치면 좋은지")


class Review(BaseModel):
    """Claude 가 채우는 결과"""
    summary: str = Field(description="이 PR 이 하는 일 2~3문장")
    risk: Literal["LOW", "MEDIUM", "HIGH"] = Field(description="합쳤을 때 문제가 생길 가능성")
    comments: list[ReviewComment] = Field(description="짚을 곳. 중요한 것부터 최대 12개. 사소한 취향 차이는 빼")
    good: list[str] = Field(description="잘한 점 0~3개")


class ReviewResponse(Review):
    model: str
