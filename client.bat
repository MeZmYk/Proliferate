@echo off
rem Text client: connects to play.bat's server and lets you type your choices.
cd /d "%~dp0"
set "JAVA=java"
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set "JAVA=%JAVA_HOME%\bin\java.exe"
"%JAVA%" bridge\Launcher.java client --url ws://localhost:7777/ --interactive true %*
pause
