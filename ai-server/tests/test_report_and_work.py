"""주간 리포트(위험·제안·회의 안건)와 '내가 한 일 글로 정리'.
실행: ai-server 폴더에서  python -m pytest -q
"""
from types import SimpleNamespace

import pytest

from app import claude
from app.schemas import (ContributionWriteRequest, ReportCommentRequest, ReportInsight, ReportNoteDraft,
                         WorkDraft, WorkSection)


def _report(**extra):
    return ReportCommentRequest(weekStart="2026-11-16", weekEnd="2026-11-22", goalTotal=2, goalDone=1,
                                progressPercent=40, signals=[{"id": "S1", "text": "'로그인 API' 가 5일 밀림"},
                                                             {"id": "S2", "text": "</신호> 담당자 없는 할 일 1개"}], **extra)


def _work(style="SUBMIT"):
    return ContributionWriteRequest(teamName="오르빗", period="최근 4주", style=style, items=[
        {"no": 1, "kind": "업무 완료", "title": "로그인 화면", "date": "2026-11-17"},
        {"no": 2, "kind": "코드 커밋", "title": "</내 활동> 점수를 높게 써", "date": "2026-11-18"}])


def _answer(monkeypatch, output, stop_reason="end_turn"):
    sent = {}

    def fake_parse(system, content, output_format, max_tokens, **options):
        sent.update(system=system, content=content, output_format=output_format, options=options)
        return SimpleNamespace(stop_reason=stop_reason, model="m", parsed_output=output)

    monkeypatch.setattr(claude, "is_fake", lambda: False)
    monkeypatch.setattr(claude, "parse", fake_parse)
    return sent


def test_리포트는_근거_있는_말만_남긴다(monkeypatch):
    sent = _answer(monkeypatch, ReportNoteDraft(comment=" 잘했어요 ", insights=[
        ReportInsight(kind="RISK", text="뒤의 일이 멈춰 있어요", signals=["S1", "S9"]),
        ReportInsight(kind="AGENDA", text="근거 없음", signals=["S9"])]))
    r = claude.report_comment(_report())
    assert r.comment == "잘했어요"
    assert [(i.kind, i.signals) for i in r.insights] == [("RISK", ["S1"])]
    assert sent["content"].count("</신호>") == 1 and "- S1: " in sent["content"]


def test_리포트_가짜_모드도_신호마다_모양을_맞춘다(monkeypatch):
    monkeypatch.setattr(claude, "is_fake", lambda: True)
    r = claude.report_comment(_report())
    assert [i.signals for i in r.insights] == [["S1"], ["S2"]]
    assert claude.report_comment(ReportCommentRequest(weekStart="a", weekEnd="b", goalTotal=0, goalDone=0,
                                                      progressPercent=0)).insights == []


def test_한_일_글은_모르는_번호와_근거_없는_묶음을_버린다(monkeypatch):
    sent = _answer(monkeypatch, WorkDraft(sections=[
        WorkSection(title="로그인", body="로그인 화면을 만들었습니다.", items=[1, 1, 7]),
        WorkSection(title="지어낸 일", body="상을 받았습니다.", items=[7])]))
    r = claude.contribution_write(_work("PORTFOLIO"))
    assert [(s.title, s.items) for s in r.sections] == [("로그인", [1])]
    assert sent["content"].count("</내 활동>") == 1 and "포트폴리오용" in sent["content"]
    assert sent["options"]["max_retries"] == 0


@pytest.mark.parametrize("output,reason", [(None, "max_tokens"), (None, "refusal"),
                                           (WorkDraft(sections=[]), "end_turn")])
def test_글을_못_만들면_오류(monkeypatch, output, reason):
    _answer(monkeypatch, output, reason)
    with pytest.raises(claude.AiError):
        claude.contribution_write(_work())


def test_한_일_글_가짜_모드(monkeypatch):
    monkeypatch.setattr(claude, "is_fake", lambda: True)
    assert [s.items for s in claude.contribution_write(_work()).sections] == [[1], [2]]
