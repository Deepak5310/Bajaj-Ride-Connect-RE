@echo off
powershell.exe -NoProfile -File "%~dp0build.ps1" -Launch
if errorlevel 1 (
    pause
    exit /b 1
)
