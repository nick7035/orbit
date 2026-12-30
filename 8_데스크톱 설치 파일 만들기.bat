@echo off
cd /d "%~dp0desktop"
rem 팀원에게 나눠 줄 설치 파일(.exe)을 만들어요. 결과: desktop\dist 폴더
echo [Orbit] 라이브러리를 확인해요...
call npm install --no-audit --no-fund
if errorlevel 1 (
  echo [Orbit] 설치 실패. Node.js 24 가 설치돼 있는지 확인해 주세요: https://nodejs.org
  pause
  exit /b 1
)
echo [Orbit] 설치 파일을 만들어요... (처음에는 3~5분 걸려요)
call npm run dist
if errorlevel 1 (
  echo [Orbit] 만들기 실패. 위의 오류를 확인해 주세요.
  pause
  exit /b 1
)
echo.
echo [Orbit] 다 됐어요. desktop\dist 폴더를 열어요.
echo   - Orbit-...-setup.exe : 설치 파일 (시작 메뉴·바탕화면 바로가기)
echo   - Orbit-...-portable.exe : 설치 없이 바로 실행
explorer dist
pause
