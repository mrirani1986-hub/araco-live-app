@echo off
REM Double-click to test the setup (AI key, login, MetaTrader 5 connection).
cd /d "%~dp0backend"
call .venv\Scripts\activate.bat
python -m app.cli check
echo.
pause
