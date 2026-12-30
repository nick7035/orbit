"""내부 토큰: AI_INTERNAL_TOKEN 이 있으면 /health 말고는 X-Internal-Token 이 같아야 해요.
실행: ai-server 폴더에서  python -m pytest -q
"""
import os

import pytest

os.environ["AI_FAKE"] = "true"

from fastapi.testclient import TestClient  # noqa: E402

from app import main  # noqa: E402
from app.main import app  # noqa: E402

client = TestClient(app, client=("127.0.0.1", 50000))
BODY = {"branch": "feature/x", "files": [{"path": "a.js", "status": "A", "diff": "+1"}], "tasks": []}


def test_토큰이_있으면_헤더가_맞아야_통과(monkeypatch):
    monkeypatch.setenv("AI_INTERNAL_TOKEN", "secret-token")
    assert client.post("/code/commit-message", json=BODY).status_code == 401
    assert client.post("/code/commit-message", json=BODY, headers={"X-Internal-Token": "wrong"}).status_code == 401
    ok = client.post("/code/commit-message", json=BODY, headers={"X-Internal-Token": "secret-token"})
    assert ok.status_code == 200


def test_health_는_항상_통과(monkeypatch):
    monkeypatch.setenv("AI_INTERNAL_TOKEN", "secret-token")
    assert client.get("/health").status_code == 200


# ── 토큰이 없을 때: 같은 PC 에서 온 요청만 ──────────────────────

def _from(host: str) -> TestClient:
    return TestClient(app, client=(host, 50000))


def test_토큰이_없으면_밖에서_온_요청은_거절(monkeypatch):
    monkeypatch.delenv("AI_INTERNAL_TOKEN", raising=False)
    r = _from("10.0.0.5").post("/code/commit-message", json=BODY)
    assert r.status_code == 401
    assert r.json()["code"] == "UNAUTHORIZED" and "AI_INTERNAL_TOKEN" in r.json()["message"]


def test_토큰이_없어도_같은_PC_요청은_통과(monkeypatch):
    monkeypatch.delenv("AI_INTERNAL_TOKEN", raising=False)
    for host in ("127.0.0.1", "127.8.9.10", "::1", "::ffff:127.0.0.1"):
        assert _from(host).post("/code/commit-message", json=BODY).status_code == 200, host
    assert _from("::ffff:10.0.0.5").post("/code/commit-message", json=BODY).status_code == 401


def test_토큰이_없어도_health_는_밖에서도_통과(monkeypatch):
    monkeypatch.delenv("AI_INTERNAL_TOKEN", raising=False)
    assert _from("10.0.0.5").get("/health").status_code == 200


def test_주소를_읽을_수_없으면_거절():
    from types import SimpleNamespace
    from app import main
    assert main._is_loopback(SimpleNamespace(client=None)) is False
    assert main._is_loopback(SimpleNamespace(client=SimpleNamespace(host="testclient"))) is False


# ── 본문 크기 ─────────────────────────────────────────────

def test_틀린_토큰이면_큰_본문도_401(monkeypatch):
    monkeypatch.setenv("AI_INTERNAL_TOKEN", "secret-token")
    monkeypatch.setattr(main, "MAX_BODY", 1000)
    r = client.post("/code/commit-message", content=b"x" * 5000,
                    headers={"X-Internal-Token": "wrong", "Content-Type": "application/json"})
    assert r.status_code == 401


def test_맞는_토큰이어도_Content_Length_가_크면_413(monkeypatch):
    monkeypatch.setenv("AI_INTERNAL_TOKEN", "secret-token")
    monkeypatch.setattr(main, "MAX_BODY", 1000)
    r = client.post("/code/commit-message", content=b"x" * 5000,
                    headers={"X-Internal-Token": "secret-token", "Content-Type": "application/json"})
    assert r.status_code == 413
    assert r.json()["code"] == "TOO_LARGE"


def _chunks(total: int, size: int = 400):
    for _ in range(total // size):
        yield b"x" * size


def test_Content_Length_없이_chunked_JSON_이_크면_413(monkeypatch):
    monkeypatch.delenv("AI_INTERNAL_TOKEN", raising=False)
    monkeypatch.setattr(main, "MAX_BODY", 1000)
    r = client.post("/code/commit-message", content=_chunks(4000), headers={"Content-Type": "application/json"})
    assert r.status_code == 413 and r.json()["code"] == "TOO_LARGE"


def test_Content_Length_없이_chunked_multipart_가_크면_413(monkeypatch):
    monkeypatch.delenv("AI_INTERNAL_TOKEN", raising=False)
    monkeypatch.setattr(main, "MAX_BODY", 1000)
    boundary = "orbitboundary"

    def body():
        yield (f"--{boundary}\r\nContent-Disposition: form-data; name=\"name\"\r\n\r\na.txt\r\n"
               f"--{boundary}\r\nContent-Disposition: form-data; name=\"file\"; filename=\"a.txt\"\r\n"
               "Content-Type: text/plain\r\n\r\n").encode()
        yield from _chunks(4000)
        yield f"\r\n--{boundary}--\r\n".encode()

    r = client.post("/files/summarize", content=body(),
                    headers={"Content-Type": f"multipart/form-data; boundary={boundary}"})
    assert r.status_code == 413 and r.json()["code"] == "TOO_LARGE"


def test_Content_Length_가_숫자가_아니면_받은_바이트로_센다(monkeypatch):
    import asyncio
    monkeypatch.setattr(main, "MAX_BODY", 10)
    seen = []

    async def inner(scope, receive, send):
        while True:
            message = await receive()
            seen.append(message)
            if not message.get("more_body"):
                return

    messages = [{"type": "http.request", "body": b"x" * 6, "more_body": True},
                {"type": "http.request", "body": b"x" * 6, "more_body": False}]

    async def receive():
        return messages.pop(0)

    async def send(_):
        pass

    scope = {"type": "http", "headers": [(b"content-length", b"abc")]}
    with pytest.raises(main.BodyTooLarge):
        asyncio.run(main.LimitBodySize(inner)(scope, receive, send))
    assert len(seen) == 1


def test_http_가_아닌_요청은_그대로_통과():
    import asyncio
    called = []

    async def inner(scope, receive, send):
        called.append(scope["type"])

    asyncio.run(main.LimitBodySize(inner)({"type": "lifespan"}, None, None))
    assert called == ["lifespan"]
