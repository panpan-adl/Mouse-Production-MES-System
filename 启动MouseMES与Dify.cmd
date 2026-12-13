@echo off
setlocal
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp008-environment\Start-MouseMESWithDify.ps1" -SkipBuild
if errorlevel 1 (
    pause
    exit /b 1
)
start "" "http://127.0.0.1:5176/dify-op30"
