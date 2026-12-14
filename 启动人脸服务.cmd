@echo off
cd /d "%~dp0"
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp009-face-inference\Initialize-And-Start.ps1"
if errorlevel 1 pause
