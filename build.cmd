@echo off
setlocal
pushd "%~dp0"
dotnet publish G-Tech.ServerMonitor.csproj -c Release -r win-x64 --self-contained true -p:PublishSingleFile=true -p:EnableWindowsTargeting=true -o dist
if errorlevel 1 goto fail
if not exist "dist\G-Tech-Server-Monitor.exe" goto fail
start "" /wait "%CD%\dist\G-Tech-Server-Monitor.exe" --self-test
if errorlevel 1 goto fail
echo SUCCESS: %CD%\dist\G-Tech-Server-Monitor.exe
popd
exit /b 0
:fail
echo ERROR: Build or self-test failed.
popd
exit /b 1
