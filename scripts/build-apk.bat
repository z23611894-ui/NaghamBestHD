@echo off
setlocal
cd /d "%~dp0\.."
echo [BUILD] Starting NaghamBestHD debug APK build...
call gradlew.bat --no-daemon clean assembleDebug > build-apk.log 2>&1
if errorlevel 1 goto failed
if not exist "app\build\outputs\apk\debug\app-debug.apk" goto failed
echo [OK] APK built successfully:
echo app\build\outputs\apk\debug\app-debug.apk
exit /b 0
:failed
echo [ERROR] APK build failed. No valid APK was produced.
echo Read build-apk.log for the exact Gradle error.
type build-apk.log
exit /b 1
