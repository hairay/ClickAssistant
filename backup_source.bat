@echo off
setlocal EnableExtensions
REM ============================================================
REM  ClickAssistant source code backup
REM
REM  Output : ClickAssistant_Source_yyyyMMdd_HHmmss.zip
REM           in project root (git-ignored: ClickAssistant_Source*.zip)
REM  Include: full source, Gradle config, docs, signing assets
REM  Exclude: .git, .gradle, build outputs, old backup zips
REM
REM  NOTE: keep this file pure ASCII. Chinese text in a .bat
REM        breaks cmd.exe parsing unless the console codepage
REM        matches the file encoding exactly.
REM ============================================================

cd /d "%~dp0"

REM Timestamp yyyyMMdd_HHmmss via PowerShell (locale-independent)
for /f %%i in ('powershell -NoProfile -Command "Get-Date -Format yyyyMMdd_HHmmss"') do set "TIMESTAMP=%%i"

set "ZIP_NAME=ClickAssistant_Source_%TIMESTAMP%.zip"

echo ============================================
echo  ClickAssistant source backup
echo  Output: %ZIP_NAME%
echo ============================================
echo.

REM Must use Windows built-in bsdtar (System32): only bsdtar can
REM write .zip via -a. A GNU tar earlier in PATH (e.g. Git/MinGW)
REM would treat -a as --append and fail.
set "TAR_EXE=%SystemRoot%\System32\tar.exe"

"%TAR_EXE%" -a -c -f "%ZIP_NAME%" ^
  --exclude=".git" ^
  --exclude=".gradle" ^
  --exclude=".idea" ^
  --exclude="build" ^
  --exclude="app/build" ^
  --exclude="ClickAssistant_Source*.zip" ^
  .vscode app gradle ^
  AGENTS.md CODE_REVIEW.md README.md USER_MANUAL.md ^
  build.gradle.kts settings.gradle.kts gradle.properties ^
  gradlew gradlew.bat local.properties release.jks

if errorlevel 1 (
    echo.
    echo [FAILED] Backup failed!
    if exist "%ZIP_NAME%" del "%ZIP_NAME%"
    pause
    exit /b 1
)

for %%A in ("%ZIP_NAME%") do set "ZIP_SIZE=%%~zA"
set /a ZIP_KB=%ZIP_SIZE% / 1024

echo.
echo [OK] Backup created: %ZIP_NAME% ^(approx. %ZIP_KB% KB^)
echo.
echo NOTE: this zip contains the signing key (release.jks) and
echo       local.properties (keystore passwords).
echo       Keep it in a safe, private place.
echo.
pause
