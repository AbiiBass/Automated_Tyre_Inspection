@echo off
setlocal
cd /d "%~dp0"
echo ============================================
echo  SMRT Fleet Inspection - build desktop app
echo ============================================

where python >nul 2>nul || (echo [ERROR] Python not found. Install Python 3.12 64-bit and tick "Add python.exe to PATH". & pause & exit /b 1)
if not exist ".env.local" (echo [ERROR] .env.local is missing - the app needs it to reach the database. & pause & exit /b 1)

if not exist venv (
  echo Creating virtual environment...
  python -m venv venv || (pause & exit /b 1)
)
call venv\Scripts\activate.bat

echo Installing dependencies...
python -m pip install --upgrade pip >nul
pip install -r requirements-desktop.txt || (echo [ERROR] pip install failed. & pause & exit /b 1)

echo Building the app with PyInstaller...
pyinstaller smrt.spec --noconfirm --clean || (echo [ERROR] PyInstaller failed. & pause & exit /b 1)

set "ISCC="
if exist "%LOCALAPPDATA%\Programs\Inno Setup 6\ISCC.exe" set "ISCC=%LOCALAPPDATA%\Programs\Inno Setup 6\ISCC.exe"
if exist "%ProgramFiles(x86)%\Inno Setup 6\ISCC.exe" set "ISCC=%ProgramFiles(x86)%\Inno Setup 6\ISCC.exe"
if exist "%ProgramFiles%\Inno Setup 6\ISCC.exe" set "ISCC=%ProgramFiles%\Inno Setup 6\ISCC.exe"

if defined ISCC (
  echo Building the installer...
  "%ISCC%" installer.iss || (echo [ERROR] Inno Setup failed. & pause & exit /b 1)
  echo.
  echo DONE. Share this file:  installer_output\SMRT_Fleet_Inspection_Setup.exe
) else (
  echo.
  echo App built in dist\SMRTFleetInspection\  - test it by running SMRTFleetInspection.exe there.
  echo Inno Setup not found. Install it from https://jrsoftware.org/isdl.php then double-click installer.iss and press Compile.
)
rem Put .env.local next to the exe in dist so you can test it straight from there
rem (the installer places its own copy in the install folder).
if exist "dist\SMRTFleetInspection" copy /y ".env.local" "dist\SMRTFleetInspection\.env.local" >nul
pause
