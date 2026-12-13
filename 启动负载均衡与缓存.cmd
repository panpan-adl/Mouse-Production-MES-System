@echo off
cd /d "%~dp0"
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp008-environment\Start-Task2-Lab.ps1" -SkipBuild
if errorlevel 1 (
  echo Task-two startup failed. See .runtime\logs.
  pause
  exit /b 1
)
start "" "http://127.0.0.1:8090/login"
pause
