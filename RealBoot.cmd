@echo off
setlocal
cd /d "%~dp0"
py -3.12 --version >nul 2>&1
if errorlevel 1 (
  echo Python 3.12 for Windows is required. Install it from python.org.
  pause
  exit /b 1
)
py -3.12 "%~dp0tools\run_real_boot.py" %*
set "RESULT=%ERRORLEVEL%"
pause
exit /b %RESULT%
