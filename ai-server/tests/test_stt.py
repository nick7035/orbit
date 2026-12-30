"""회의 음성 → 글 (모델 없이 돌아가요).
실행: ai-server 폴더에서  python -m pytest -q
"""
import os
import sys
import threading
from functools import partial
from types import ModuleType, SimpleNamespace

os.environ["AI_FAKE"] = "true"

import anyio  # noqa: E402
import httpx  # noqa: E402
import pytest  # noqa: E402
from fastapi.testclient import TestClient  # noqa: E402

from app import stt  # noqa: E402
from app.main import app  # noqa: E402
from app.schemas import TranscribeResponse  # noqa: E402

client = TestClient(app, client=("127.0.0.1", 50000))


@pytest.fixture(autouse=True)
def no_token(monkeypatch):
    monkeypatch.delenv("AI_INTERNAL_TOKEN", raising=False)
    monkeypatch.delenv("STT_FAKE", raising=False)
    monkeypatch.delenv("GROQ_API_KEY", raising=False)  # 내 PC 의 .env 에 키가 있어도 진짜 Groq 를 부르지 않게


def send(data: bytes):
    return client.post("/transcribe", files={"file": ("upload", data)})


def test_가짜_모드(monkeypatch):
    monkeypatch.setenv("STT_FAKE", "true")
    assert client.get("/transcribe/status").json()["ready"] is True
    res = send(b"abc")
    assert res.status_code == 200 and res.json()["model"] == "fake"


def test_빈_녹음은_거절():
    assert send(b"").status_code == 422


def test_설치하지_않았으면_안내(monkeypatch):
    monkeypatch.setattr(stt, "installed", lambda: False)
    status = client.get("/transcribe/status").json()
    assert status["ready"] is False and "9_음성 변환 설치" in status["reason"]
    res = send(b"abc")
    assert res.status_code == 503 and "9_음성 변환 설치" in res.json()["message"]


def test_모델이_없으면_안내(monkeypatch):
    monkeypatch.setattr(stt, "installed", lambda: True)

    def boom():
        raise RuntimeError("no model")

    monkeypatch.setattr(stt, "_get_model", boom)
    assert send(b"abc").status_code == 503


def test_깨진_파일(monkeypatch):
    class Broken:
        def transcribe(self, *_, **__):
            raise ValueError("bad data")

    monkeypatch.setattr(stt, "installed", lambda: True)
    monkeypatch.setattr(stt, "_get_model", lambda: Broken())
    res = send(b"abc")
    assert res.status_code == 422 and res.json()["message"] == stt.BAD_AUDIO


def test_빈_구간은_빼고_밀리초로(monkeypatch):
    class Model:
        def transcribe(self, *_, **__):
            return iter([SimpleNamespace(start=0.5, end=1.25, text=" 안녕하세요 "),
                         SimpleNamespace(start=2, end=3, text="  ")]), None

    monkeypatch.setattr(stt, "installed", lambda: True)
    monkeypatch.setattr(stt, "_get_model", lambda: Model())
    assert send(b"abc").json()["segments"] == [{"startMs": 500, "endMs": 1250, "text": "안녕하세요"}]


def test_모델_파일_확인은_없으면_30초에_한_번_찾으면_계속_기억한다(monkeypatch):
    calls = []
    now = [1000.0]
    there = [False]

    def download_model(*_, **__):
        calls.append(1)
        if not there[0]:
            raise RuntimeError("no model")

    utils = ModuleType("faster_whisper.utils")
    utils.download_model = download_model
    monkeypatch.setitem(sys.modules, "faster_whisper", ModuleType("faster_whisper"))
    monkeypatch.setitem(sys.modules, "faster_whisper.utils", utils)
    monkeypatch.setattr(stt, "_found", False)
    monkeypatch.setattr(stt, "_checked_at", None)
    monkeypatch.setattr(stt, "_model", None)
    monkeypatch.setattr(stt.time, "monotonic", lambda: now[0])

    assert stt._downloaded() is False
    there[0] = True
    now[0] += 29
    assert stt._downloaded() is False and len(calls) == 1
    now[0] += 1
    assert stt._downloaded() is True and len(calls) == 2
    there[0] = False
    now[0] += 100
    assert stt._downloaded() is True and len(calls) == 2


def test_변환을_기다리는_요청은_공용_스레드를_잡지_않는다(monkeypatch):
    release = threading.Event()
    started = threading.Event()
    running = []

    def slow(data):
        running.append(data)
        started.set()
        release.wait(5)
        return TranscribeResponse(segments=[], model="fake")

    monkeypatch.setattr(stt, "transcribe", slow)

    async def scenario():
        # 공용 스레드를 2개로 줄여요. 음성 변환이 그걸 쓰면 3개가 몰렸을 때 다른 API 가 멈춰요
        shared = anyio.to_thread.current_default_thread_limiter()
        before = shared.total_tokens
        shared.total_tokens = 2
        try:
            transport = httpx.ASGITransport(app=app, client=("127.0.0.1", 50000))
            async with httpx.AsyncClient(transport=transport, base_url="http://test") as http:
                async with anyio.create_task_group() as tasks:
                    for _ in range(3):
                        tasks.start_soon(partial(http.post, "/transcribe", files={"file": ("upload", b"abc")}))
                    try:
                        assert await anyio.to_thread.run_sync(started.wait, 5)
                        await anyio.sleep(0.2)
                        assert len(running) == 1  # 한 번에 하나씩
                        with anyio.fail_after(2):
                            assert (await http.get("/transcribe/status")).status_code == 200
                    finally:
                        release.set()
            assert len(running) == 3
        finally:
            shared.total_tokens = before

    anyio.run(scenario)


def test_토큰이_있으면_음성도_막는다(monkeypatch):
    monkeypatch.setenv("AI_INTERNAL_TOKEN", "secret")
    assert send(b"abc").status_code == 401
