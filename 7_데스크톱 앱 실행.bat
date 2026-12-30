@echo off
cd /d "%~dp0desktop"
rem 데스크톱 앱(Electron)을 개발 모드로 켜요. 서버(2)와 화면(3)이 먼저 켜져 있어야 해요.
echo [Orbit] 데스크톱 앱 라이브러리를 확인해요... (처음에는 Electron 을 받느라 1~2분 걸려요)
call npm install --no-audit --no-fund
if errorlevel 1 (
  echo [Orbit] 설치 실패. Node.js 24 가 설치돼 있는지 확인해 주세요: https://nodejs.org
  pause
  exit /b 1
)
echo [Orbit] 데스크톱 앱을 켜요. 처음이면 서버 주소를 물어봐요 (예: http://localhost:5173)
call npm start
