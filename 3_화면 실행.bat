@echo off
cd /d "%~dp0frontend"
rem 다른 사람이 라이브러리를 추가했을 수 있어서 켤 때마다 확인해요 (이미 있으면 몇 초 만에 끝나요)
echo [Orbit] 라이브러리를 확인해요...
call npm install --no-audit --no-fund
if errorlevel 1 (
  echo [Orbit] 설치 실패. Node.js 24 가 설치돼 있는지 확인해 주세요: https://nodejs.org
  echo [Orbit] rolldown native binding 오류면 frontend\node_modules 폴더를 지우고 다시 실행해 보세요.
  pause
  exit /b 1
)
echo [Orbit] 화면을 켜요: http://localhost:5173
call npm run dev
pause
