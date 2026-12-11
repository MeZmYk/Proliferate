@echo off
rem Starts a game server: you (over WebSocket, port 7777) vs the Forge AI.
rem Then open a second window and run client.bat to play in the terminal.
rem Extra flags are passed on, e.g.:  play.bat --seat2 ws   (two remote players)
rem 4-player Commander:  play.bat --format commander --players 4 --deck1 "Mutant Menace" --deck2 "The Fantastic Four"
rem List precon names:   java bridge\Launcher.java decks
cd /d "%~dp0"
set "JAVA=java"
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set "JAVA=%JAVA_HOME%\bin\java.exe"
"%JAVA%" bridge\Launcher.java live --seat1 ws --port 7777 %*
pause
