@echo off
title Samanvay AI - Microservices Launcher
cd /d "%~dp0"
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0start-all.ps1" %*
if errorlevel 1 (
    echo.
    echo Launcher exited with an error. Press any key to close...
    pause >nul
)
