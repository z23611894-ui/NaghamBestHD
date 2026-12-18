@echo off
setlocal
set GRADLE_VERSION=8.13
if not "%GRADLE_USER_HOME%"=="" (set GH=%GRADLE_USER_HOME%) else (set GH=%USERPROFILE%\.gradle)
set INSTALL=%GH%\nagham-wrapper\gradle-%GRADLE_VERSION%
if exist "%INSTALL%\bin\gradle.bat" (
  call "%INSTALL%\bin\gradle.bat" -p "%~dp0" %*
  exit /b %ERRORLEVEL%
)
where gradle >nul 2>nul
if %ERRORLEVEL%==0 (
  gradle -p "%~dp0" %*
  exit /b %ERRORLEVEL%
)
if not exist "%GH%\nagham-wrapper" mkdir "%GH%\nagham-wrapper"
set ZIP=%GH%\nagham-wrapper\gradle-%GRADLE_VERSION%-bin.zip
echo Downloading Gradle %GRADLE_VERSION% for first run...
powershell -NoProfile -ExecutionPolicy Bypass -Command "Invoke-WebRequest 'https://services.gradle.org/distributions/gradle-%GRADLE_VERSION%-bin.zip' -OutFile '%ZIP%'"
if errorlevel 1 exit /b 1
powershell -NoProfile -ExecutionPolicy Bypass -Command "Expand-Archive -Force '%ZIP%' '%GH%\nagham-wrapper\unpack'"
if errorlevel 1 exit /b 1
move "%GH%\nagham-wrapper\unpack\gradle-%GRADLE_VERSION%" "%INSTALL%" >nul
call "%INSTALL%\bin\gradle.bat" -p "%~dp0" %*
exit /b %ERRORLEVEL%
