# Setting up mtg-ar on your Windows PC

Do these one at a time. Each step says what you should see. You type commands in **Terminal**
(press the Windows key, type `terminal`, press Enter). After installing something, **close Terminal
and open a new one** so it notices the new program.

Forge version used (pinned, so your PC runs exactly what was tested):
`50b6a8fa93451e515a292cabe90690a4a1dbe299` (Card-Forge/forge, 2026-11-15). The setup script fetches it for you.

---

## Step 1: Install Java (Temurin JDK 17)
In Terminal:
```
winget install EclipseAdoptium.Temurin.17.JDK
```
(No winget? Go to https://adoptium.net/temurin/releases/?version=17, pick **Windows, x64, JDK, .msi**,
run it, and on the "Custom Setup" screen turn on **Set JAVA_HOME** and **Add to PATH**.)

Close Terminal, open a new one, type:
```
java -version
```
✅ Success: a line containing `openjdk version "17.0.x"` and `Temurin`.

## Step 2: Install Git
```
winget install --id Git.Git -e
```
(Or download from https://git-scm.com/download/win and click Next through the installer.)
New Terminal, then:
```
git --version
```
✅ Success: `git version 2.x.x.windows.x`.

Maven (Forge's build tool) is **not** a separate install: the setup script downloads it into `tools\`.

## Step 3: Get the mtg-ar code onto your PC
Pick one (ask Grok Bot for whichever you prefer):
- **A. Zip file (simplest, nothing public).** Grok Bot makes `mtg-ar-bridge.zip` on its computer and
  copies it to your PC (or to your Google Drive) once you say OK.
- **B. Private GitHub repo (easiest for updates).** Only if you say yes: create a *private* repo on your
  GitHub account and push the code there; then on the PC: `git clone https://github.com/<you>/mtg-ar.git C:\mtg-ar`.
  Nothing gets pushed anywhere without your yes.

For the zip: right-click it → **Extract All…** → type `C:\` as the destination, so you end up with
`C:\mtg-ar\` containing `setup.bat`, `test.bat`, `bridge\`, `engine\`, `docs\`.
(A short folder like `C:\mtg-ar` avoids Windows' long-path limits.)

✅ Success: `C:\mtg-ar\setup.bat` exists.

## Step 4: One-time setup (downloads + builds Forge)
Double-click `C:\mtg-ar\setup.bat`, or in Terminal:
```
cd C:\mtg-ar
java bridge\Launcher.java setup
```
It checks Java and Git, downloads Maven (~9 MB), downloads Forge at the pinned commit (a few hundred MB),
builds Forge (first time 5–15 minutes: Maven also downloads Forge's libraries), compiles the bridge, and
packs Forge's ~35,000 card files into two zip files (`engine\forge\forge-run\`, the same layout Forge's own
releases use) so every later start opens a few hundred files instead of ~36,000 (Windows Defender scans each one).
If you set up before this existed, nothing to do: the first `play.bat` / `window.bat` / `test.bat` packs them once
(a minute or two) and says so.

✅ Success: it ends with
```
SETUP DONE. Next: java bridge/Launcher.java test
```
Any time, `java bridge\Launcher.java check` shows what's installed:
```
OK      Java 17.0.21 at C:\Program Files\Eclipse Adoptium\jdk-17...
OK      Git
OK      Maven 3.9.9 in tools
OK      Forge source at 50b6a8fa93451e515a292cabe90690a4a1dbe299
OK      Forge built: engine\forge\forge-gui-desktop\target\forge-gui-desktop-2.0.17-SNAPSHOT-jar-with-dependencies.jar
```

## Step 5: Run the tests
Double-click `test.bat`, or `java bridge\Launcher.java test`. Takes about 30 seconds.

✅ Success: (the numbers can differ slightly)
```
PASS liveDemoVsAi (1.3 s)
PASS opponentRespondsToAttack (0.7 s)
PASS weRespondOnTheirTurn (0.6 s)
PASS ordersModesSacrificeDiscard (0.7 s)
PASS abilityAndFlashOnTheirTurn (0.6 s)
  random game seed 1: winner=You turns=19 decisions=53+59 autoDecided(seat1)=0
  ...
PASS randomGames (4.9 s)
PASS networkVsAi (1.2 s)
PASS networkBothRemote (0.8 s)
PASS stdioSubprocess (5.5 s)
  17 turn snapshots, winner = Ai(1)-Mono Green Beasts
PASS snapshotGame (6.7 s)
ALL LIVE TESTS PASSED
```

## Step 6: Play a game in the terminal
1. Double-click `play.bat`. It says `Bridge WebSocket server listening on ws://0.0.0.0:7777/` and
   `Waiting for players to connect...`. If Windows Firewall asks about Java, tick **Private networks** and
   click **Allow** (the Quest will need this later; never tick Public).
2. Double-click `client.bat`. You see the board and numbered options. Type a number and press Enter,
   or just Enter for the suggested answer, or `c` to concede.
   If the connection drops (Wi-Fi, closed window), the game waits up to 5 minutes (`play.bat --grace-seconds 600`
   for longer). `client.bat` rejoins by itself; from a new window use `client.bat --token <token>` with the
   token it printed when it joined.

For the Quest later: find your PC's address with `ipconfig` (the "IPv4 Address", like `192.168.1.23`);
the headset connects to `ws://192.168.1.23:7777/`. The message format is in `docs/PROTOCOL.md`.

---

## Common problems
| You see | Fix |
|---|---|
| `'java' is not recognized...` | Java isn't on PATH. Reinstall Temurin with **Add to PATH** on, then open a **new** Terminal. |
| `java -version` says 1.8 or 11 | An older Java is first on PATH. Uninstall it (Settings → Apps), or reinstall Temurin 17 with **Add to PATH**. |
| `PROBLEM Java ... install Temurin JDK 17 (a JDK, not just a JRE)` | You have a JRE (no compiler). Install the **JDK** from Step 1. |
| `'git' is not recognized` / `PROBLEM Git` | Install Git (Step 2), open a new Terminal. |
| `Please run this from the mtg-ar folder` | `cd C:\mtg-ar` first (or use the .bat files). |
| Setup fails while downloading Forge | Internet hiccup. Delete the folder `C:\mtg-ar\engine\forge` and run setup again. |
| `Filename too long` | Move the folder to `C:\mtg-ar`, run `git config --global core.longpaths true`, delete `engine\forge`, run setup again. |
| Forge build: `OutOfMemoryError` | Close other programs and run setup again. |
| Forge build: `Could not transfer artifact` / `Could not resolve dependencies` | Network or antivirus blocked Maven's downloads. Run setup again; if it keeps failing, pause antivirus web scanning for the build. |
| Build very slow | Antivirus scanning thousands of files; it's only slow the first time. |
| A test `FAIL` | Look at the lines under it and at `bridge\out\test-live-forge.log` (Forge's own messages). The game transcripts are in `bridge\out\*.jsonl`. Send them to Grok Bot. |
| `play.bat`: `Address already in use` | Another program uses port 7777 (maybe an old play.bat window). Close it, or run `play.bat --port 7778` and `client.bat --url ws://localhost:7778/`. |
| `client.bat`: `Connection refused` | Start `play.bat` first and wait for `Waiting for players to connect...`. |
| The Quest can't connect later | PC and Quest must be on the same Wi-Fi; allow Java on Private networks in Windows Firewall; your Wi-Fi must be set to "Private network" in Windows. |

## Desktop test window (play in your browser)
Double-click **`window.bat`**. It starts a game (you vs the Forge AI) and opens
`http://localhost:7777/window` in your default browser. If no browser opens, open that address yourself.
The page shows every player's life, poison, commander damage, lands per mana color (with how many are tapped),
mana artifacts, battlefield cards (power/toughness green when boosted, red when lowered; tapped cards are tilted;
Equipment/Auras listed under the creature they're on), your hand, the stack and the game log. The open decision
is a set of buttons:
- one click answers a single choice (Pass, Play Forest, a target...);
- for several picks (attackers, blockers, discards, ordering) click options (numbers show the order), then **Submit**;
- numbers (X) and damage splits have input boxes (a split is pre-filled; change it and press **Submit split**).
The same flags as play.bat work, e.g.
```
window.bat --format commander --deck1 "Mutant Menace" --deck2 "The Fantastic Four"
window.bat --format commander --players 4 --seat2 ws --deck1 "Mutant Menace" --deck2 "The Fantastic Four"
```
With `--seat2 ws`, open `http://localhost:7777/window?seat=2` in a second tab (or on another PC: use this PC's IP).
Closing or reloading the tab doesn't end the game: reopen the page within 5 minutes and it rejoins your seat.
When a game ends, keep the window open and press **New game**: the next game starts in about a second (the cards
are already loaded). Close the black server window to stop.
The page is one file, `bridge\web\window.html` (plain HTML + JavaScript, no install); edit it and press F5.

## Playing a Commander precon
Forge ships 184 official Commander precon decklists. Pick them by name (any unique part of the name, any case):
```
java bridge\Launcher.java decks                     (list all 184 names)
java bridge\Launcher.java check-decks --all         (check every card resolves + Forge's Commander legality)
play.bat --format commander --deck1 "Mutant Menace" --deck2 "The Fantastic Four"
```
If a name matches several decks (e.g. "PIP"), the bridge stops and lists them; type more of the name.

## 4-player Commander pod (free-for-all)
```
play.bat --format commander --players 4 --deck1 "Mutant Menace" --deck2 "The Fantastic Four" --deck3 "Science!" --deck4 "Avengers Assemble"
```
Flags (seats are numbered 1..N in turn order):
| flag | meaning |
|---|---|
| `--players N` | 2 to 4 players (default 2) |
| `--seatN ws\|stdio\|ai` | who plays seat N (play.bat makes seat 1 `ws`; other seats default to Forge's `ai`) |
| `--nameN Alice` | player name (default "You", "Player 2", ...) |
| `--deckN "Precon name"` | that seat's deck; `--deck X` sets every seat |
| `--max-turns 60` | stop after turn 60 and call it a draw |

Several remote players: `play.bat --format commander --players 4 --seat2 ws --seat3 ws` and one `client.bat`
per remote seat. Each client only sees its own hand.
