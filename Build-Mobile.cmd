@echo off
cd /d "%~dp0"
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0Build-Mobile.ps1" %*
echo.
echo Build log: %~dp0outputs\mobile-build.log
pause
