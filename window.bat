@echo off
rem Desktop test window: starts a game (you = a browser page, vs the Forge AI) and opens
rem http://localhost:7777/window in your browser. Click the buttons to play.
rem Extra flags are passed on, e.g.:
rem   window.bat --format commander --deck1 "Mutant Menace" --deck2 "The Fantastic Four"
rem   window.bat --format commander --players 4 --deck1 "Mutant Menace" --deck2 "The Fantastic Four" --deck3 "Science!" --deck4 "Avengers Assemble"
rem Closing the browser tab doesn't end the game: reopen http://localhost:7777/window within 5 minutes.
cd /d "%~dp0"
set "JAVA=java"
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set "JAVA=%JAVA_HOME%\bin\java.exe"
"%JAVA%" bridge\Launcher.java live --seat1 ws --port 7777 --open-window true %*
pause
