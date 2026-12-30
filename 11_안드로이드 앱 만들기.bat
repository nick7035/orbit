@echo off
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0android\make-apk.ps1"
set "result=%errorlevel%"
pause
exit /b %result%
