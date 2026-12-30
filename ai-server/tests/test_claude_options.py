"""Claude 부르기 설정: 호출마다 timeout·재시도를 바꾸는지, 시간 초과 문구, 서울 날짜.
실행: ai-server 폴더에서  python -m pytest -q
"""
import os
from types import SimpleNamespace

os.environ["AI_FAKE"] = "true"

import anthropic  # noqa: E402
import httpx  # noqa: E402
import pytest  # noqa: E402

from app import claude, travel  # noqa: E402
from app.travel_schemas import TravelChatRequest, TravelOutput  # noqa: E402


class FakeClient:
    def __init__(self, error=None):
        self.options = None
        self.error = error
        self.messages = self

    def with_options(self, **options):
        self.options = options
        return self

    def parse(self, **_):
        if self.error:
            raise self.error
        return "ok"


def _use(monkeypatch, client):
    monkeypatch.setattr(claude, "_get_client", lambda: client)


def test_옵션을_안_주면_기본_클라이언트_그대로(monkeypatch):
    c = FakeClient()
    _use(monkeypatch, c)
    assert claude.parse("s", "c", TravelOutput, 10) == "ok"
    assert c.options is None


def test_재시도_0_도_빠지지_않고_전달된다(monkeypatch):
    c = FakeClient()
    _use(monkeypatch, c)
    claude.parse("s", "c", TravelOutput, 10, timeout=30.0, max_retries=0)
    assert c.options == {"timeout": 30.0, "max_retries": 0}


def test_시간이_초과되면_504_와_늦다는_문구(monkeypatch):
    err = anthropic.APITimeoutError(request=httpx.Request("POST", "http://x"))
    _use(monkeypatch, FakeClient(err))
    with pytest.raises(claude.AiError) as e:
        claude.parse("s", "c", TravelOutput, 10)
    assert e.value.status == 504 and "늦어요" in e.value.message


def test_연결_실패는_그대로_연결_문구(monkeypatch):
    err = anthropic.APIConnectionError(request=httpx.Request("POST", "http://x"))
    _use(monkeypatch, FakeClient(err))
    with pytest.raises(claude.AiError) as e:
        claude.parse("s", "c", TravelOutput, 10)
    assert e.value.status == 502 and "연결하지 못했어요" in e.value.message


def test_여행_도우미는_30초_재시도_없음으로_부른다(monkeypatch):
    seen = {}

    def fake_parse(system, content, output_format, max_tokens, timeout=None, max_retries=None):
        seen.update(timeout=timeout, max_retries=max_retries)
        raise claude.AiError("stop", 502)

    monkeypatch.setattr(travel, "is_fake", lambda: False)
    monkeypatch.setattr(travel, "parse", fake_parse)
    with pytest.raises(claude.AiError):
        travel.respond(TravelChatRequest(conversation=[{"role": "user", "text": "추천해줘"}]))
    assert seen == {"timeout": 30.0, "max_retries": 0}


def test_오늘_날짜는_고정_UTC_9_로_구한다():
    assert claude.SEOUL.utcoffset(None).total_seconds() == 9 * 3600
    assert not hasattr(claude, "ZoneInfo")
    assert isinstance(claude._today(SimpleNamespace(today=None)).year, int)
