"""회의 음성 → 글.

- GROQ_API_KEY 가 있으면 Groq 에 맡겨요 (stt_groq.py. 음성이 밖으로 나가요). 배포 서버는 이쪽이에요
- 없으면 faster-whisper 로 이 PC 에서 바꿔요 (음성이 밖으로 나가지 않아요)

faster-whisper 는 따로 설치해요 ('9_음성 변환 설치.bat'). 없어도 AI 서버의 다른 기능은 그대로 돌아가요.
"""
import importlib.util
import io
import logging
import os
import threading
import time

from . import stt_groq
from .claude import AiError
from .schemas import TranscribeResponse, TranscribeSegment, TranscribeStatus

log = logging.getLogger("uvicorn.error")

MAX_BYTES = 30 * 1024 * 1024
NOT_INSTALLED = ("음성 변환이 준비되지 않았어요. ai-server/.env 에 GROQ_API_KEY 를 넣거나 "
                 "'9_음성 변환 설치.bat' 을 실행해 주세요")
NOT_LOADED = "음성 인식 모델을 준비하지 못했어요. '9_음성 변환 설치.bat' 을 실행해 주세요"
BAD_AUDIO = "녹음 파일을 읽지 못했어요"

_model = None
# 모델 하나를 같이 써서 한 번에 하나씩 바꿔요
_lock = threading.Lock()

# 모델 파일 확인: 찾으면 계속 기억하고, 없으면 이만큼(초) 지나야 다시 봐요
RECHECK_SECONDS = 30
_found = False
_checked_at = None
_check_lock = threading.Lock()


def model_name() -> str:
    return os.getenv("STT_MODEL", "").strip() or "large-v3-turbo"


def is_fake() -> bool:
    return os.getenv("STT_FAKE", "false").lower() == "true"


def installed() -> bool:
    return importlib.util.find_spec("faster_whisper") is not None


def _downloaded() -> bool:
    """모델 파일이 이 PC 에 있는지 (인터넷에 묻지 않아요)"""
    global _found, _checked_at
    if _model is not None or os.path.isdir(model_name()):
        return True
    with _check_lock:
        if _found:
            return True
        now = time.monotonic()
        if _checked_at is not None and now - _checked_at < RECHECK_SECONDS:
            return False
        _checked_at = now
        try:
            from faster_whisper.utils import download_model
            download_model(model_name(), local_files_only=True)
            _found = True
        except Exception:  # noqa: BLE001  없거나 이름이 틀렸거나, 어느 쪽이든 준비가 안 된 것
            pass
        return _found


def status() -> TranscribeStatus:
    if is_fake():
        return TranscribeStatus(ready=True, model="fake", fake=True)
    if stt_groq.enabled():
        reason = stt_groq.paused_reason()
        return TranscribeStatus(ready=reason is None, model=stt_groq.model_name(), reason=reason)
    if not installed():
        return TranscribeStatus(ready=False, model=model_name(), reason=NOT_INSTALLED)
    if not _downloaded():
        return TranscribeStatus(ready=False, model=model_name(), reason=NOT_LOADED)
    return TranscribeStatus(ready=True, model=model_name())


def _get_model():
    global _model
    if _model is None:
        from faster_whisper import WhisperModel
        device = os.getenv("STT_DEVICE", "").strip() or "cpu"
        # 회의 중에 큰 파일을 몰래 받지 않게, 설치 때 받아 둔 모델만 써요
        _model = WhisperModel(model_name(), device=device,
                              compute_type=os.getenv("STT_COMPUTE_TYPE", "").strip() or "int8",
                              local_files_only=True)
    return _model


def transcribe(data: bytes) -> TranscribeResponse:
    if not data:
        raise AiError("녹음이 비어 있어요", 422)
    if len(data) > MAX_BYTES:
        raise AiError("녹음 파일이 너무 커요 (30MB 까지)", 413)
    if is_fake():
        return TranscribeResponse(segments=[TranscribeSegment(startMs=0, endMs=2000, text=f"(가짜) {len(data)}바이트 녹음이에요")],
                                  model="fake")
    if stt_groq.enabled():
        return stt_groq.transcribe(data)
    if not installed():
        raise AiError(NOT_INSTALLED, 503)
    with _lock:
        try:
            model = _get_model()
        except Exception as e:  # noqa: BLE001
            log.warning("음성 인식 모델 준비 실패: %r", e)
            raise AiError(NOT_LOADED, 503) from e
        try:
            # vad_filter: 말이 없는 구간을 빼요 (조용한 곳에서 없는 말을 지어내는 것을 막아요)
            found, _ = model.transcribe(io.BytesIO(data), language="ko", vad_filter=True, beam_size=5,
                                        condition_on_previous_text=False)
            segments = clean(found)
        except Exception as e:  # noqa: BLE001  깨진 파일은 디코더마다 다른 예외가 나요
            log.warning("음성 변환 실패: %r", e)
            raise AiError(BAD_AUDIO, 422) from e
    return TranscribeResponse(segments=segments, model=model_name())


def clean(found) -> list[TranscribeSegment]:
    """빈 글을 빼고 시각을 밀리초로 바꿔요"""
    out = []
    for s in found:
        text = (s.text or "").strip()
        if text:
            start = max(0, round(s.start * 1000))
            out.append(TranscribeSegment(startMs=start, endMs=max(start, round(s.end * 1000)), text=text))
    return out
