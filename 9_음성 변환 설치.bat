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
echo [Orbit] 음성 변환 라이브러리를 설치해요...
call .venv\Scripts\python -m pip install -q -r requirements.txt -r requirements-stt.txt
if errorlevel 1 (
  echo [Orbit] 라이브러리 설치 실패
  pause
  exit /b 1
)
if not exist .env copy .env.example .env > nul
echo [Orbit] 음성 인식 모델을 내려받아요 (약 1.6GB, 처음 한 번만)...
call .venv\Scripts\python install_stt.py
if errorlevel 1 (
  echo [Orbit] 모델 준비 실패. 인터넷 연결과 남은 용량을 확인하고 다시 실행해 주세요.
  pause
  exit /b 1
)
echo [Orbit] 다 됐어요. AI 서버를 켜 두었다면 껐다가 '6_AI 서버 실행.bat' 으로 다시 켜 주세요.
pause
