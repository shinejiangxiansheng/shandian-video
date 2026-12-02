@echo off
setlocal
chcp 65001 >nul
cd /d "%~dp0"
echo Uploading committed project files to GitHub...
echo If a browser sign-in opens, use your existing GitHub account.
echo No password or token needs to be copied into this window.
echo.
git -c safe.directory="%CD%" push -u origin main
if errorlevel 1 goto upload_failed
echo.
echo Upload completed successfully.
echo https://github.com/shinejiangxiansheng/shandian-video
start "" "https://github.com/shinejiangxiansheng/shandian-video"
pause
exit /b 0
:upload_failed
echo.
echo Upload did not complete. Keep this window open and share the error message.
echo Do not share passwords, access tokens or one-time sign-in codes.
pause
exit /b 1
