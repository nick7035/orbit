"""회의 음성 → 글을 Groq 에 맡겨요 (Whisper large-v3-turbo). ai-server/.env 에 GROQ_API_KEY 가 있을 때만 써요.

음성이 Groq(외부 서비스)로 나가요. 쓴 만큼 요금이 있고, 조직마다 시간당·하루 사용 한도가 있어요
(https://console.groq.com/settings/limits). 한도를 넘거나 키가 틀리면 녹음 탓이 아니라서, 잠시 쉰다고 표시해 두고(_pause)
429 로 답해요. 그러면 backend 가 실패로 세지 않고 기다렸다가 이어서 변환해요.
"""
import logging
import os
import threading
import time
from datetime import datetime, timedelta, timezone

import httpx

from .claude import AiError
from .schemas import TranscribeResponse, TranscribeSegment

log = logging.getLogger("uvicorn.error")

SEOUL = timezone(timedelta(hours=9))
MAX_BYTES = 25 * 1024 * 1024  # Groq 에 바로 올릴 수 있는 크기
TIMEOUT = httpx.Timeout(180.0, connect=10.0)

BAD_AUDIO = "녹음 파일을 읽지 못했어요"
TOO_BIG = "녹음 파일이 너무 커요 (25MB 까지)"
BAD_KEY = "음성 변환 서비스 설정에 문제가 있어요. 관리자에게 알려 주세요"
OFFLINE = "음성 변환 서비스에 연결하지 못했어요. 잠시 뒤에 이어서 변환해요"
TROUBLE = "음성 변환 서비스에 문제가 생겼어요"

# 쉬는 시간(초)
LIMIT_DEFAULT = 60
LIMIT_MIN = 5
LIMIT_MAX = 24 * 60 * 60
KEY_PAUSE = 10 * 60
OFFLINE_PAUSE = 60

# 쉬는 중이면 (언제까지(monotonic), 이유). 서버를 다시 켜면 지워져요
_paused: tuple[float, str] | None = None
_pause_lock = threading.Lock()


def api_key() -> str:
    return os.getenv("GROQ_API_KEY", "").strip()


def enabled() -> bool:
    return bool(api_key())


def model_name() -> str:
    return os.getenv("GROQ_STT_MODEL", "").strip() or "whisper-large-v3-turbo"


def _url() -> str:
    base = os.getenv("GROQ_BASE_URL", "").strip() or "https://api.groq.com/openai/v1"
    return base.rstrip("/") + "/audio/transcriptions"


def paused_reason() -> str | None:
    """쉬는 중이면 화면에 보여 줄 이유, 아니면 None"""
    global _paused
    with _pause_lock:
        if _paused is None:
            return None
        until, reason = _paused
        if time.monotonic() >= until:
            _paused = None
            return None
        return reason


def _pause(seconds: float, reason: str) -> AiError:
    global _paused
    with _pause_lock:
        _paused = (time.monotonic() + seconds, reason)
    return AiError(reason, 429)


def _limit_reason(seconds: float, now: datetime) -> str:
    """언제쯤 이어서 하는지. 1분 단위로 올려서 말해요"""
    at = now + timedelta(seconds=seconds + 59)
    if at.date() == now.date():
        day = ""
    elif at.date() == (now + timedelta(days=1)).date():
        day = "내일 "
    else:
        day = f"{at.month}월 {at.day}일 "
    return f"음성 변환 사용 한도를 다 써서 쉬고 있어요. {day}{at:%H:%M}쯤 이어서 변환해요"


def _retry_after(res: httpx.Response) -> float:
    try:
        seconds = float(res.headers.get("retry-after", ""))
    except ValueError:
        return LIMIT_DEFAULT
    if not seconds > 0:  # 0·음수·nan
        return LIMIT_MIN
    return min(max(seconds, LIMIT_MIN), LIMIT_MAX)


def _file_type(data: bytes) -> tuple[str, str] | None:
    """브라우저가 만든 녹음 형식. Groq 는 파일 이름의 확장자로 형식을 봐서 맞는 이름을 붙여야 해요"""
    if data[:4] == b"\x1aE\xdf\xa3":
        return "audio.webm", "audio/webm"
    if data[:4] == b"OggS":
        return "audio.ogg", "audio/ogg"
    if data[4:8] == b"ftyp":
        return "audio.mp4", "audio/mp4"
    if data[:4] == b"RIFF" and data[8:12] == b"WAVE":
        return "audio.wav", "audio/wav"
    return None


def transcribe(data: bytes) -> TranscribeResponse:
    kind = _file_type(data)
    if kind is None:
        raise AiError(BAD_AUDIO, 422)
    if len(data) > MAX_BYTES:
        raise AiError(TOO_BIG, 413)
    reason = paused_reason()
    if reason:
        raise AiError(reason, 429)
    name, mime = kind
    try:
        res = httpx.post(_url(), timeout=TIMEOUT, headers={"Authorization": f"Bearer {api_key()}"},
                         files={"file": (name, data, mime)},
                         data={"model": model_name(), "language": "ko", "response_format": "verbose_json",
                               "temperature": "0"})
    except (httpx.ConnectError, httpx.ConnectTimeout) as e:
        log.warning("Groq 에 연결하지 못했어요: %s", type(e).__name__)
        raise _pause(OFFLINE_PAUSE, OFFLINE) from e
    except httpx.HTTPError as e:
        # 보낸 뒤에 끊긴 것은 이 녹음 탓일 수도 있어서 시도 횟수에 들어가게 해요
        log.warning("Groq 응답을 받지 못했어요: %s", type(e).__name__)
        raise AiError(TROUBLE, 504) from e
    if res.status_code != 200:
        raise _failure(res)
    try:
        segments = clean(res.json()["segments"])
    except (ValueError, KeyError, TypeError, AttributeError) as e:
        log.warning("Groq 응답 모양이 달라요: %s", type(e).__name__)
        raise AiError(TROUBLE, 502) from e
    return TranscribeResponse(segments=segments, model=f"groq/{model_name()}")


def _failure(res: httpx.Response) -> AiError:
    code = _error_code(res)
    status = res.status_code
    if status == 429:
        seconds = _retry_after(res)
        log.warning("Groq 사용 한도를 넘었어요. %.0f초 쉬어요", seconds)
        return _pause(seconds, _limit_reason(seconds, datetime.now(SEOUL)))
    log.warning("Groq 음성 변환 실패: HTTP %s %s", status, code)
    if status in (401, 403, 404):  # 키가 틀렸거나, 막혔거나, 모델 이름이 틀렸어요
        return _pause(KEY_PAUSE, BAD_KEY)
    if status == 413:
        return AiError(TOO_BIG, 413)
    if status in (400, 422):
        return AiError(BAD_AUDIO, 422)
    return AiError(TROUBLE, 502)


def _error_code(res: httpx.Response) -> str:
    """로그에 남길 짧은 오류 이름 (본문은 남기지 않아요)"""
    try:
        error = res.json()["error"]
        return str(error.get("code") or error.get("type") or "")[:60]
    except (ValueError, KeyError, TypeError, AttributeError):
        return ""


# Whisper 가 조용한 소리에서 지어내기로 알려진 말 (유튜브 자막에서 배운 것). 띄어쓰기·문장 부호는 빼고 비교해요
_MADE_UP = {
    "시청해주셔서감사합니다", "시청해주셔서고맙습니다", "영상시청해주셔서감사합니다", "끝까지시청해주셔서감사합니다",
    "구독과좋아요부탁드립니다", "구독좋아요부탁드립니다", "좋아요와구독부탁드립니다", "다음영상에서만나요",
    "한글자막by한효정", "한국어자막by한효정",
    # Groq 는 조용한 30초마다 이 말을 지어내고 no_speech_prob 도 0 으로 줘서, 진짜 인사와 구분할 수 없어요.
    # 한 줄이 통째로 이 말뿐일 때만 빼요 (회의록에는 없어도 되는 말이에요)
    "감사합니다", "고맙습니다", "아멘",
}


def _made_up(text: str) -> bool:
    return "".join(ch for ch in text.lower() if ch.isalnum()) in _MADE_UP


def clean(found: list[dict]) -> list[TranscribeSegment]:
    """말이 아닌 구간을 빼고 시각을 밀리초로 바꿔요.
    PC 에서 바꿀 때는 조용한 구간을 미리 잘라 내지만(vad_filter) Groq 는 그 기능이 없어서 결과에서 걸러요"""
    out = []
    for s in found:
        text = (s.get("text") or "").strip()
        if not text or _made_up(text):
            continue
        # Whisper 의 기본 기준: 말소리가 아닐 확률이 높고 글에도 자신이 없으면 조용한 구간이에요
        if (s.get("no_speech_prob") or 0) > 0.6 and (s.get("avg_logprob") or 0) < -1.0:
            continue
        # 같은 말만 되풀이하는 구간
        if (s.get("compression_ratio") or 0) > 2.4:
            continue
        start = max(0, round(float(s["start"]) * 1000))
        out.append(TranscribeSegment(startMs=start, endMs=max(start, round(float(s["end"]) * 1000)), text=text))
    return out
