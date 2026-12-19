@echo off
rem Builds a signed GydFile APK with the stable key from local.properties.
cd /d "%~dp0"
set "JAVA_HOME=%USERPROFILE%\.jdks\jbr-21.0.11"
echo Building GydFile... log: build-apk.log
call gradlew.bat --no-daemon :app:assembleRelease > build-apk.log 2>&1
if errorlevel 1 (echo BUILD FAILED>> build-apk.log) else (copy /y app\build\outputs\apk\release\app-release.apk GydFile.apk >nul && echo BUILD OK>> build-apk.log)
type build-apk.log | more +0 >nul
echo Done. You can close this window.
pause
