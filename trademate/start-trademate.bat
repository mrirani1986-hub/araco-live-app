@echo off
REM Double-click to start TradeMate. Keep this window open while you use the app.
cd /d "%~dp0backend"
if not exist .venv\Scripts\activate.bat (
  echo TradeMate is not installed yet - see README step 2.
  pause
  exit /b 1
)
call .venv\Scripts\activate.bat
python run.py
pause
