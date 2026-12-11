@echo off
rem Deck tester: run your decks through many Forge AI games and see how they do.
rem Opens http://localhost:7778/tester in your browser. Put deck lists (Moxfield / Archidekt / MTGGoldfish
rem text export, or Forge .dck) in the my-decks folder next to this file. Results go to the results folder.
rem Without the page:  java bridge\Launcher.java test-deck --deck my-deck.txt --games 20
cd /d "%~dp0"
set "JAVA=java"
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set "JAVA=%JAVA_HOME%\bin\java.exe"
"%JAVA%" bridge\Launcher.java tester --open-window true %*
pause
