@echo off
REM Double-click to download the latest TradeMate. Close the TradeMate window first.
REM Your .env, .venv and data folder are not touched.
REM Tries the main branch first, then the original work branch.
powershell -NoProfile -ExecutionPolicy Bypass -Command "try { $s = irm https://raw.githubusercontent.com/mrirani1986-hub/araco-live-app/main/trademate/get-trademate.ps1 } catch { $s = irm https://raw.githubusercontent.com/mrirani1986-hub/araco-live-app/ccr-f3720eb0-bwhk6p/trademate/get-trademate.ps1 }; iex $s"
if errorlevel 1 (
  echo.
  echo UPDATE FAILED - see the red message above. Check the internet connection and try again in a few minutes.
  pause
  exit /b 1
)
cd /d "%~dp0backend"
call .venv\Scripts\activate.bat
pip install -q --disable-pip-version-check -r requirements.txt
if errorlevel 1 (
  echo.
  echo UPDATE FAILED while installing packages - see the messages above.
  pause
  exit /b 1
)
echo.
echo Updated successfully. Now double-click start-trademate.bat
pause
