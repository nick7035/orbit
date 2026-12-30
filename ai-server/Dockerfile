# AI 서버 (FastAPI). backend 만 부르고, 밖(브라우저)에서는 직접 부르지 않아요
# 회의 음성 → 글(STT)은 GROQ_API_KEY 가 있으면 Groq 에 맡겨요. PC 에서 바꾸는 모델은 커서(약 1.6GB) 이 이미지에 넣지 않았어요.
# 키가 없으면 backend 의 음성 변환 일꾼이 저절로 쉬어요
FROM python:3.13-slim
WORKDIR /app

# 파이썬이 .pyc 파일을 만들지 않고, 로그를 바로바로 내보내요
ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1

# 라이브러리를 먼저 설치해 두면, 코드만 바뀌었을 때 다시 받지 않아서 빌드가 빨라요
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt

COPY app ./app

RUN useradd --system --uid 10001 orbit
USER orbit

EXPOSE 8000
# 컨테이너끼리 부를 때는 "같은 PC" 로 보지 않아서, AI_INTERNAL_TOKEN 이 없으면 backend 요청이 모두 401 이 돼요.
# 그래서 토큰이 비어 있으면 이유를 남기고 켜지지 않아요
CMD ["sh", "-c", "if [ -z \"$AI_INTERNAL_TOKEN\" ]; then echo '[ai-server] AI_INTERNAL_TOKEN 이 비어 있어요. 프로젝트 폴더 .env 에 32자 이상 무작위 값을 넣어 주세요'; exit 1; fi; exec uvicorn app.main:app --host 0.0.0.0 --port 8000"]
