@echo off
cd /d "%~dp0"
gradle %*
exit /b %ERRORLEVEL%
