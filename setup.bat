@echo off
rem One-time setup: downloads Maven and Forge (the exact tested version) and builds everything.
rem Needs: Temurin JDK 17 and Git installed (see docs\PC-SETUP.md).
cd /d "%~dp0"
set "JAVA=java"
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set "JAVA=%JAVA_HOME%\bin\java.exe"
"%JAVA%" bridge\Launcher.java setup
pause
