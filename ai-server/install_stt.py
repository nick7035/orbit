"""음성 인식 모델 내려받기. '9_음성 변환 설치.bat' 이 불러요"""
from pathlib import Path

from dotenv import load_dotenv

load_dotenv(Path(__file__).resolve().parent / ".env")

from faster_whisper import download_model  # noqa: E402

from app import stt  # noqa: E402

print(f"[Orbit] model: {stt.model_name()}", flush=True)
download_model(stt.model_name())
status = stt.status()
print(f"[Orbit] ready: {status.ready} {status.reason or ''}", flush=True)
raise SystemExit(0 if status.ready else 1)
