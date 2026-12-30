@echo off
cd /d "%~dp0"
echo [Orbit] DB + ���� + ȭ���� Docker �� �����ϰ� �ѿ� (ó���� �� �� �ɷ���)...
docker compose up -d --build
if errorlevel 1 (
  echo.
  echo [Orbit] �����߾��. Docker Desktop �� ���� �ִ��� Ȯ���� �ּ���.
  pause
  exit /b 1
)
echo [Orbit] �Ϸ�: http://localhost:3000
start "" http://localhost:3000
pause