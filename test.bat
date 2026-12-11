@echo off
rem Runs all the bridge tests. Success ends with: ALL LIVE TESTS PASSED
cd /d "%~dp0"
set "JAVA=java"
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set "JAVA=%JAVA_HOME%\bin\java.exe"
"%JAVA%" bridge\Launcher.java test %*
pause
