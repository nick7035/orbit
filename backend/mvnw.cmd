@echo off
rem ---------------------------------------------------------------
rem  Maven launcher for Orbit.
rem  - Always runs on JDK 25+ (only inside this window; the system
rem    JAVA_HOME used by other projects is not changed).
rem  - Uses its own Maven copy in %USERPROFILE%\.m2\wrapper
rem    (downloaded once), not a "mvn" installed elsewhere.
rem ---------------------------------------------------------------
setlocal

set "ORBIT_JDK="
for /d %%D in ("%ProgramFiles%\Eclipse Adoptium\jdk-2*" "%ProgramFiles%\Java\jdk-2*" "%ProgramFiles%\Microsoft\jdk-2*" "%ProgramFiles%\Zulu\zulu-2*") do (
  if exist "%%~D\release" findstr /r /c:"JAVA_VERSION=.2[5-9]" "%%~D\release" >nul 2>nul && set "ORBIT_JDK=%%~D"
)
if not defined ORBIT_JDK (
  echo [Orbit] JDK 25 was not found under "%ProgramFiles%".
  echo         Install Temurin 25 from https://adoptium.net and try again.
  exit /b 1
)
set "JAVA_HOME=%ORBIT_JDK%"
set "PATH=%ORBIT_JDK%\bin;%PATH%"
rem Ignore personal mavenrc files that could force another Java version
set "MAVEN_SKIP_RC=1"
echo [Orbit] Java: %JAVA_HOME%

set "MVN_VER=3.9.11"
set "MVN_HOME=%USERPROFILE%\.m2\wrapper\apache-maven-%MVN_VER%"

if not exist "%MVN_HOME%\bin\mvn.cmd" (
  echo [Orbit] Maven %MVN_VER% not found. Downloading it once...
  powershell -NoProfile -ExecutionPolicy Bypass -Command "$ErrorActionPreference='Stop'; $ProgressPreference='SilentlyContinue'; $z=Join-Path $env:TEMP 'apache-maven-%MVN_VER%.zip'; Invoke-WebRequest -Uri 'https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/%MVN_VER%/apache-maven-%MVN_VER%-bin.zip' -OutFile $z; Expand-Archive -Path $z -DestinationPath (Join-Path $env:USERPROFILE '.m2\wrapper') -Force; Remove-Item $z"
  if errorlevel 1 (
    echo [Orbit] Download failed. Install Maven from https://maven.apache.org/download.cgi and try again.
    exit /b 1
  )
)

call "%MVN_HOME%\bin\mvn.cmd" %*
exit /b %errorlevel%
