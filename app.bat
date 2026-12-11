@echo off
rem Proliferate desktop app (formerly Stackwise): play against Forge's AI and build/test decks in one window.
rem Starts the local server (http://127.0.0.1:7778/app/) and opens it in an Edge/Chrome app window.
rem Closing this console window stops the server.
cd /d "%~dp0"
set "JAVA=java"
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set "JAVA=%JAVA_HOME%\bin\java.exe"
if not "%~1"=="--here" (
  start "Proliferate server" /min cmd /c ""%~f0" --here"
  exit /b
)
"%JAVA%" bridge\Launcher.java app
if errorlevel 1 pause
