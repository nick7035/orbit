@echo off
cd /d "%~dp0"
docker compose down
echo [Orbit] 껐어요. (DB 데이터는 남아 있어요. 지우려면: docker compose down -v)
pause
