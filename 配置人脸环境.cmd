@echo off
cd /d "%~dp0"
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp009-face-inference\Setup-Windows.ps1"
pause
