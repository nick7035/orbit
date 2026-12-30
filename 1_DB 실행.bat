@echo off
cd /d "%~dp0"
echo [Orbit] PostgreSQL 18 을 Docker 로 켜요...
docker compose up -d db
if errorlevel 1 (
  echo.
  echo [Orbit] Docker Desktop 이 켜져 있는지 확인해 주세요.
  pause
  exit /b 1
)
echo [Orbit] DB 준비 완료: localhost:5432  (DB/계정/비밀번호: orbit / orbit / orbit)
pause
