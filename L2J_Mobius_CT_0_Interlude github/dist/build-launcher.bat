@echo off
REM ===========================================================================
REM  Developer build of the Living World Launcher.
REM  Run this on a machine with the .NET 8 SDK installed:
REM      https://dotnet.microsoft.com/download/dotnet/8.0
REM  It publishes the launcher as a plain self-contained folder into
REM  dist\LivingWorldLauncher\ (LivingWorld.exe plus its DLLs, nothing packed).
REM  Releases are built by build-pack.ps1 -BuildLauncher instead.
REM ===========================================================================
setlocal
cd /d "%~dp0"

where dotnet >nul 2>&1
if errorlevel 1 (
  echo [FAIL] The .NET 8 SDK was not found on PATH.
  echo        Install it from https://dotnet.microsoft.com/download/dotnet/8.0 and run this again.
  pause
  exit /b 1
)

echo Building the launcher (this can take a minute the first time)...
dotnet publish "launcher-app\LivingWorld.csproj" -c Release -o "LivingWorldLauncher"
if errorlevel 1 (
  echo [FAIL] Build failed - see the messages above.
  pause
  exit /b 1
)

echo.
echo [ OK ] Built dist\LivingWorldLauncher\LivingWorld.exe
echo.
pause
endlocal
