@echo off
rem 팀 클라우드·회의 화면 분할에서 Word·PPT·Excel 미리보기에 쓰는 LibreOffice 를 설치해요 (한 번만)
set "SOFFICE=C:\Program Files\LibreOffice\program\soffice.exe"
if exist "%SOFFICE%" goto done
if exist "C:\Program Files (x86)\LibreOffice\program\soffice.exe" goto done

where winget >nul 2>&1
if errorlevel 1 (
  echo [Orbit] winget 이 없어서 자동으로 설치할 수 없어요.
  echo  https://www.libreoffice.org/download 에서 LibreOffice 를 직접 내려받아 설치해 주세요.
  pause
  exit /b 1
)

echo [Orbit] 문서 미리보기용 LibreOffice 를 설치해요 (약 350MB, 몇 분 걸려요)...
echo  설치 중 관리자 권한을 묻는 창이 뜨면 '예' 를 눌러 주세요.
winget install -e --id TheDocumentFoundation.LibreOffice --accept-package-agreements --accept-source-agreements
if not exist "%SOFFICE%" if not exist "C:\Program Files (x86)\LibreOffice\program\soffice.exe" (
  echo [Orbit] 설치를 마치지 못했어요. 인터넷 연결을 확인하고 다시 실행하거나,
  echo  https://www.libreoffice.org/download 에서 직접 설치해 주세요.
  pause
  exit /b 1
)

:done
echo [Orbit] LibreOffice 가 준비됐어요. 서버를 켜 두었다면 껐다가 '2_서버 실행.bat' 으로 다시 켜 주세요.
echo  ^(도커로 실행할 때는 이미 들어 있어서 따로 설치하지 않아도 돼요^)
pause
