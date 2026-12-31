@echo off
setlocal
pushd "%~dp0"
set "CSC=%WINDIR%\Microsoft.NET\Framework64\v4.0.30319\csc.exe"
set "OUT=%CD%\dist\G-Tech-Server-Monitor.exe"
if not exist "%CSC%" (
    echo ERROR: 64-bit .NET Framework C# compiler not found.
    echo Run on a 64-bit Windows build agent with .NET Framework 4.7.2 or later.
    popd
    exit /b 1
)
if not exist "dist" mkdir "dist"
if exist "%OUT%" del /q "%OUT%"
echo Building G-Tech Server Monitor...
"%CSC%" /nologo /target:winexe /platform:x64 /langversion:5 /optimize+ /out:"%OUT%" /win32manifest:app.manifest /reference:System.dll /reference:System.Core.dll /reference:System.Drawing.dll /reference:System.Windows.Forms.dll /reference:System.ServiceProcess.dll Monitor.cs Dashboard.cs
if errorlevel 1 goto fail
if not exist "%OUT%" goto fail
echo Running self-test...
start "" /wait "%OUT%" --self-test
if errorlevel 1 goto fail
echo SUCCESS: %OUT%
popd
exit /b 0
:fail
echo ERROR: Build or self-test failed.
if exist "%OUT%" del /q "%OUT%"
popd
exit /b 1
