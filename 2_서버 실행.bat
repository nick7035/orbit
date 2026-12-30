@echo off
cd /d "%~dp0backend"
java -version 2>&1 | findstr /r /c:"version .2[5-9]" /c:"version .[3-9][0-9]" >nul
if errorlevel 1 (
  echo [Orbit] JDK 25 이상이 필요해요. 지금 java 버전:
  java -version
  echo.
  echo  https://adoptium.net 에서 Temurin 25 JDK 를 설치하고 JAVA_HOME 을 바꿔 주세요.
  echo  ^(설치 없이 해 보려면 4_도커로 전체 실행.bat 을 쓰세요^)
  pause
  exit /b 1
)
echo [Orbit] 서버를 켜요: http://localhost:8081/api/health
call mvnw.cmd clean spring-boot:run
pause
