"""회의 음성 → 글을 Groq 에 맡길 때 (가짜 Groq 서버를 띄워서 확인해요. 진짜 Groq 는 부르지 않아요).
실행: ai-server 폴더에서  python -m pytest -q
"""
import json
import os
import threading
from datetime import datetime
from http.server import BaseHTTPRequestHandler, HTTPServer

os.environ["AI_FAKE"] = "true"

import pytest  # noqa: E402
from fastapi.testclient import TestClient  # noqa: E402

from app import stt_groq  # noqa: E402
from app.main import app  # noqa: E402

client = TestClient(app, client=("127.0.0.1", 50000))
WEBM = b"\x1aE\xdf\xa3" + b"0" * 50


def seg(text, start=0.0, end=1.0, **more):
    return {"start": start, "end": end, "text": text, "no_speech_prob": 0.01, "avg_logprob": -0.2,
            "compression_ratio": 1.1, **more}


class Groq:
    """다음 답을 정해 두고, 받은 요청을 기억해요"""

    def __init__(self):
        self.status, self.headers, self.body, self.seen = 200, {}, {"segments": [seg(" 안녕하세요 ", 0.5, 1.25)]}, []


@pytest.fixture
def groq(monkeypatch):
    fake = Groq()

    class Handler(BaseHTTPRequestHandler):
        def do_POST(self):
            body = self.rfile.read(int(self.headers["Content-Length"]))
            fake.seen.append((self.path, self.headers["Authorization"], body))
            out = fake.body if isinstance(fake.body, bytes) else json.dumps(fake.body).encode()
            self.send_response(fake.status)
            for k, v in fake.headers.items():
                self.send_header(k, v)
            self.send_header("Content-Length", str(len(out)))
            self.end_headers()
            self.wfile.write(out)

        def log_message(self, *_):
            pass

    server = HTTPServer(("127.0.0.1", 0), Handler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    for name in ("AI_INTERNAL_TOKEN", "STT_FAKE", "GROQ_STT_MODEL"):
        monkeypatch.delenv(name, raising=False)
    monkeypatch.setenv("GROQ_API_KEY", "test-key")
    monkeypatch.setenv("GROQ_BASE_URL", f"http://127.0.0.1:{server.server_port}/openai/v1")
    monkeypatch.setattr(stt_groq, "_paused", None)
    yield fake
    server.shutdown()
    server.server_close()


def send(data: bytes = WEBM):
    return client.post("/transcribe", files={"file": ("upload", data)})


def status():
    return client.get("/transcribe/status").json()


def test_Groq_에_맡기고_시각과_글을_돌려준다(groq):
    assert status()["ready"] is True
    res = send()
    assert res.status_code == 200
    assert res.json() == {"segments": [{"startMs": 500, "endMs": 1250, "text": "안녕하세요"}],
                          "model": "groq/whisper-large-v3-turbo"}
    path, auth, body = groq.seen[0]
    assert path == "/openai/v1/audio/transcriptions" and auth == "Bearer test-key"
    assert b'filename="audio.webm"' in body and WEBM in body
    for value in (b"whisper-large-v3-turbo", b"verbose_json", b"\r\n\r\nko\r\n"):
        assert value in body


@pytest.mark.parametrize("head,name", [(b"OggS0000", b"audio.ogg"), (b"0000ftypmp42", b"audio.mp4"),
                                       (b"RIFF0000WAVE", b"audio.wav")])
def test_녹음_형식에_맞는_이름을_붙인다(groq, head, name):
    assert send(head + b"0" * 20).status_code == 200
    assert name in groq.seen[0][2]


def test_음성이_아닌_파일은_보내지_않는다(groq):
    assert send(b"abc").status_code == 422
    assert send(b"").status_code == 422
    assert groq.seen == []


def test_한도를_넘으면_알려_준_시간만큼_쉬고_그동안_부르지_않는다(groq, monkeypatch):
    now = [1000.0]
    monkeypatch.setattr(stt_groq.time, "monotonic", lambda: now[0])
    groq.status, groq.headers = 429, {"retry-after": "120"}
    res = send()
    assert res.status_code == 429 and "한도" in res.json()["message"]
    st = status()
    assert st["ready"] is False and "이어서 변환해요" in st["reason"]

    groq.status = 200
    assert send().status_code == 429 and len(groq.seen) == 1  # 쉬는 중에는 부르지 않아요
    now[0] += 120
    assert status()["ready"] is True
    assert send().status_code == 200


@pytest.mark.parametrize("header,seconds", [(None, 60), ("이상한 값", 60), ("nan", 5), ("0", 5), ("-3", 5),
                                            ("7.5", 7.5), ("999999", 86400)])
def test_쉬는_시간을_읽는다(header, seconds):
    res = stt_groq.httpx.Response(429, headers={} if header is None else {"retry-after": header.encode()})
    assert stt_groq._retry_after(res) == seconds


def test_언제_이어서_하는지_말해_준다():
    now = datetime(2026, 12, 31, 23, 30, 0, tzinfo=stt_groq.SEOUL)
    assert " 23:40쯤" in stt_groq._limit_reason(600, now)
    assert "내일 00:30쯤" in stt_groq._limit_reason(3600, now)
    assert "1월 2일 00:00쯤" in stt_groq._limit_reason(24 * 3600 + 1800, now)


@pytest.mark.parametrize("code", [401, 403, 404])
def test_키나_모델이_틀리면_쉬고_관리자에게_알리게_한다(groq, code):
    groq.status, groq.body = code, {"error": {"message": "Invalid test-key", "code": "invalid_api_key"}}
    res = send()
    # 401·404 를 그대로 돌려주면 backend 가 AI 서버 토큰·버전 문제로 잘못 알아요
    assert res.status_code == 429 and res.json()["message"] == stt_groq.BAD_KEY
    assert status() == {"ready": False, "model": "whisper-large-v3-turbo", "fake": False, "reason": stt_groq.BAD_KEY}


def test_연결이_안_되면_쉬었다가_다시_한다(groq, monkeypatch):
    monkeypatch.setenv("GROQ_BASE_URL", "http://127.0.0.1:1")
    assert send().status_code == 429
    assert status()["reason"] == stt_groq.OFFLINE


@pytest.mark.parametrize("code,answer", [(400, 422), (413, 413), (500, 502), (503, 502)])
def test_그_밖의_실패는_이_녹음의_실패로_본다(groq, code, answer):
    groq.status, groq.body = code, b"<html>"
    assert send().status_code == answer
    assert status()["ready"] is True  # 다음 녹음은 계속해요


@pytest.mark.parametrize("body", [b"not json", {"text": "x"}, {"segments": None}, {"segments": [{"text": "시각 없음"}]}, []])
def test_응답_모양이_이상하면_실패(groq, body):
    groq.body = body
    assert send().status_code == 502


def test_말이_아닌_구간은_뺀다(groq):
    groq.body = {"segments": [
        seg("일정부터 정할게요", 0, 2),
        seg("  "),
        seg("음", no_speech_prob=0.9, avg_logprob=-1.4),        # 조용한 구간
        seg("네네네네네네네네네", compression_ratio=5.0),        # 되풀이
        seg("시청해 주셔서 감사합니다."),                        # 지어낸 말
        seg("네, 준비해 주셔서 감사합니다", 8, 9),              # 다른 말이 함께 있으면 남겨요
        seg("작게 말한 것", 10, 11, no_speech_prob=0.9),        # 글에 자신이 있으면 남겨요
    ]}
    assert [s["text"] for s in send().json()["segments"]] == [
        "일정부터 정할게요", "네, 준비해 주셔서 감사합니다", "작게 말한 것"]


def test_소리가_없는_녹음은_빈_결과(groq):
    """실제 Groq 가 소리 없는 70초 녹음에 준 답 (no_speech_prob 이 0 이에요)"""
    groq.body = {"segments": [
        seg(" 감사합니다.", 0, 2, no_speech_prob=0, avg_logprob=-0.48, compression_ratio=0.65),
        seg(" 감사합니다.", 30, 32, no_speech_prob=0, avg_logprob=-0.45, compression_ratio=0.65),
        seg(" 아멘", 60, 70, no_speech_prob=0, avg_logprob=-0.6, compression_ratio=0.47),
    ]}
    res = send()
    assert res.status_code == 200 and res.json()["segments"] == []


def test_로그에_키와_본문을_남기지_않는다(groq, caplog):
    groq.status, groq.body = 401, {"error": {"message": "Invalid API Key: test-key", "code": "invalid_api_key"}}
    send()
    assert "invalid_api_key" in caplog.text and "test-key" not in caplog.text
