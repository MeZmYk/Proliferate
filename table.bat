@echo off
rem New table client (round 2 proof-of-concept): you vs 3 Forge AI opponents in Commander.
rem Usage: double-click (plays my-decks\firesong-v6b.txt), or:  table.bat my-decks\irulan-budget-v4c.txt
cd /d "%~dp0"
set DECK=%~1
if "%DECK%"=="" set DECK=my-decks\firesong-v6b.txt
echo Starting the game server with %DECK% ...
start "Game server" /min java bridge/Launcher.java live --seat1 ws --players 4 --format commander --host 127.0.0.1 --port 7777 --deck1 "%CD%\%DECK%" --deck2 "Calling All Angels" --deck3 "Jeskai Striker" --deck4 "Divine Convocation" --name1 You --name2 Alice --name3 Bob --name4 Carol
timeout /t 8 /nobreak >nul
start "" http://localhost:7777/play
echo The table opened in your browser. Close the "Game server" window to stop.
