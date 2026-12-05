@echo off
REM Double-click to download the latest TradeMate. Stop TradeMate first (close its window).
REM Your .env, .venv and data folder are not touched.
powershell -NoProfile -ExecutionPolicy Bypass -Command "irm https://raw.githubusercontent.com/mrirani1986-hub/araco-live-app/ccr-f3720eb0-bwhk6p/trademate/get-trademate.ps1 | iex"
cd /d "%~dp0backend"
call .venv\Scripts\activate.bat
pip install -q -r requirements.txt
echo.
echo Updated. Now double-click start-trademate.bat
pause
