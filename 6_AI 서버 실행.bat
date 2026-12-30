@echo off
cd /d "%~dp0ai-server"
if not exist .venv (
  echo [Orbit] 처음이라 파이썬 가상환경을 만들어요...
  py -3 -m venv .venv
  if errorlevel 1 (
    echo [Orbit] 가상환경 만들기 실패. Python 3.12 이상이 설치돼 있는지 확인해 주세요: https://www.python.org
    pause
    exit /b 1
  )
)
echo [Orbit] 라이브러리를 확인해요...
call .venv\Scripts\python -m pip install -q -r requirements.txt
if errorlevel 1 (
  echo [Orbit] 라이브러리 설치 실패
  pause
  exit /b 1
)
if not exist .env (
  copy .env.example .env > nul
  echo [Orbit] ai-server\.env 를 만들었어요. ANTHROPIC_API_KEY 를 넣어 주세요. 비어 있으면 가짜 응답 모드예요.
)
echo [Orbit] AI 서버를 켜요: http://localhost:8000/docs
call .venv\Scripts\python -m uvicorn app.main:app --port 8000 --reload
pause
