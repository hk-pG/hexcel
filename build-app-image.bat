@echo off
powershell.exe -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0build-app-image.ps1"
exit /b %ERRORLEVEL%
