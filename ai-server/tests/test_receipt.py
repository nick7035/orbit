"""영수증 읽기. Claude 는 부르지 않고 가짜 모드·결과 다듬기만 확인해요.
실행: ai-server 폴더에서  python -m pytest -q
"""
import os

os.environ["AI_FAKE"] = "true"
os.environ["AI_INTERNAL_TOKEN"] = ""

import pytest  # noqa: E402
from fastapi.testclient import TestClient  # noqa: E402

from app import receipt  # noqa: E402
from app.claude import AiError  # noqa: E402
from app.main import app  # noqa: E402
from app.travel_schemas import ReceiptOutput  # noqa: E402

client = TestClient(app, client=("127.0.0.1", 50000))


def test_가짜_모드는_연습용_초안():
    r = client.post("/travel/receipt", json={"image": "aGVsbG8=", "mediaType": "image/png", "today": "2026-12-20"})
    assert r.status_code == 200
    b = r.json()
    assert b["model"] == "fake" and b["date"] == "2026-12-20" and b["amount"] == 12000 and b["category"] == "FOOD"


def test_사진이_아닌_종류는_막는다():
    r = client.post("/travel/receipt", json={"image": "aGVsbG8=", "mediaType": "application/pdf"})
    assert r.status_code == 422


def test_이상한_값은_비우고_항목은_기타로():
    out = ReceiptOutput(is_receipt=True, date="2026-13-40", title="  편의점  ", amount=-5, category="BAR")
    r = receipt._clean(out, "m")
    assert r.date is None and r.amount is None and r.category == "ETC" and r.title == "편의점"


def test_영수증이_아니면_안내():
    with pytest.raises(AiError):
        receipt._clean(ReceiptOutput(is_receipt=False), "m")
