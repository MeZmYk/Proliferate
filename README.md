# Proliferate

A free app for **Windows and Mac**: play Magic: The Gathering **Commander** (and other formats) against AI opponents, and
test your deck over many simulated games. The rules and the AI are [Forge](https://github.com/Card-Forge/forge)
(GPL-3.0). Proliferate adds its own table, Deck Lab and deck testing, on top of Tyler Domingue's original bridge
between Forge and a web table. Website: [proliferatemtg.com](https://proliferatemtg.com/)

**Proliferate is a free, unofficial fan project. It is not approved or endorsed by Wizards of the Coast.
Portions of the materials used are property of Wizards of the Coast. ©Wizards of the Coast LLC.**
It is free: no ads, no paid features, no account. Optional tips (Ko-fi) never unlock anything.

![Home screen](docs/edhrec-pitch/1-home.png)
![The game table](docs/edhrec-pitch/5-game-table.png)

## Download and run

**Windows 10/11 (64-bit):** get it free from the [Microsoft Store](https://apps.microsoft.com/detail/9PHPQQ023R9X). It
updates itself.

**Mac (macOS 11 or later, Apple silicon and Intel):**

1. Download `Proliferate-<version>-mac.dmg` from the **Releases** page, open it and drag Proliferate into Applications.
2. Open Proliferate. macOS says it can't check the app, because it isn't notarized by Apple. Close the message.
3. Open **System Settings > Privacy & Security**, scroll down, press **Open Anyway** and confirm. You only do this once.
   (On macOS 14 or older, right-click > **Open** works too.)

**Windows without the Store (portable ZIP):**

1. Download `Proliferate-<version>-windows.zip` from the **Releases** page (about 110 MB; 210 MB unpacked).
2. Right-click the zip > **Extract All...** into a plain folder of its own, such as `C:\Proliferate` (not
   `C:\Program Files`: the app updates itself in place and cannot do that in a read-only folder). Windows cannot start it from
   a folder whose name has a semicolon (`;`), or letters your Windows language does not use (inside some user folders).
3. Double-click `Proliferate.exe`. The first start reads the card database (up to a minute); later starts are faster.

Updating by hand? Close every Proliferate window, wait half a minute, then unzip the new version to the same place as
before and let Windows replace the files. If you had added new cards, install them once more (Settings > Card updates).

**"Windows protected your PC" / SmartScreen.** The portable ZIP is not code-signed (signing certificates cost money
each year), so Windows may show a blue warning for a new download. Click **More info**, check that the file is
`Proliferate.exe`, then **Run anyway**. Some antivirus programs also scan the bundled Java for a while on the first
start. Every release zip is listed with its SHA-256 in `latest.json` and signed (see [SECURITY.md](SECURITY.md)); only
download it from this repository's Releases page.

It needs no Java install (Java is bundled) and uses Microsoft Edge (built into Windows) or Google Chrome for its window;
without either it opens in your default browser (then music starts after your first click).
Memory: 8 GB of RAM recommended; it adapts to 4 GB machines (Forge needs about 1-1.5 GB while playing).

Your decks and results live in `Documents\Proliferate` and are never touched by updates. Logs: `home\logs` in the
app folder (or `%LOCALAPPDATA%\Proliferate\logs` if the app folder is read-only). If the app cannot start, it shows a
message with the log file's location.

## Download and run (Mac, macOS 11 or later)

One app for Apple silicon and Intel Macs.

1. Download `Proliferate-<version>-mac.dmg` from the **Releases** page.
2. Open it and drag **Proliferate** into **Applications**.
3. Open Proliferate. The first time, macOS checks apps that come from outside the App Store: if it says it can't
   check Proliferate, press **Done**, then open **System Settings > Privacy & Security** and press **Open Anyway**
   next to Proliferate. You only do this once.

Or install it from Terminal in one line (no Open Anyway step; it checks the download's SHA-256 first, and you can
read [the script](tools/mac/install.sh) before running it):

```
curl -fsSL https://github.com/cmiles7888/Proliferate/releases/latest/download/install.sh | bash
```

The window uses Google Chrome or Microsoft Edge if one is installed (Brave works too), otherwise Safari. Your decks
and results live in `Documents/Proliferate`; app data and logs in `~/Library/Application Support/Proliferate`.
Settings > App updates tells you when a new version is out (download it the same way; your decks are kept).
More: [docs/MAC.md](docs/MAC.md).

## Features

- Play Commander with up to three AI opponents, and other formats (Brawl, Oathbreaker, Planechase, Archenemy, Team, constructed)
  against Forge's AI, with undo, auto-pay, smart stops and a full game log.
- **Deck Lab**: import a list (Moxfield, Archidekt, MTGO, Arena or plain names), check it, estimate its bracket, see a
  "real" mana curve, run hundreds of AI games and read the results.
- **Not in the public download yet:** playing with friends (the code is here, see [docs/MULTIPLAYER.md](docs/MULTIPLAYER.md)).
  Phone, web and Linux versions are on the list too. No dates.
- Automatic updates (signed) and new card scripts from Forge.
- Player guide: [docs/PROLIFERATE-GUIDE.md](docs/PROLIFERATE-GUIDE.md).

## Privacy

No account, no analytics, no tracking. Details: [PRIVACY.md](PRIVACY.md). In short, the app connects to:
Scryfall (card images and, in the Deck Lab, prices), GitHub (checking for app and card updates), Commander Spellbook
and Scryfall data (only when you switch on online deck insights), and a relay or your friends' computers (only when you
host or join an online room). Everything else stays on your computer.

## Reporting bugs

Open an issue on this repository's **Issues** page (there is a bug-report template). Please include what you did,
what happened, your Proliferate version (Settings) and the log file `home\logs\server.log` (after a crash and a
restart, also `server.previous.log`; they contain your deck and card names but no personal data; remove anything you
don't want to share). Security problems: see
[SECURITY.md](SECURITY.md), please don't post them publicly.

## Credits

- **Original Proliferate by Smiles.** Copyright (C) 2026 Smiles; credits and the attribution term in [NOTICE.md](NOTICE.md).
- [Forge](https://github.com/Card-Forge/forge) and its contributors: the rules engine and AI (GPL-3.0).
- **RageOfAbyss:** ideas and findings for smarter AI opponents, from their own GPL-3.0 work on Proliferate's AI.
- **Tyler Domingue:** the original bridge between Forge and a web table, Copyright (C) 2026, GPL-3.0-or-later, used and
  extended with permission.
- [Scryfall](https://scryfall.com): card images and data (loaded at runtime, never bundled). Proliferate is not
  produced by or endorsed by Scryfall.
- [Commander Spellbook](https://commanderspellbook.com): combo data for the optional deck insights.
- Sound effects: CC0 recordings by Kenney and Freesound contributors ([tools/audio/SOURCES.md](tools/audio/SOURCES.md));
  music composed procedurally for this project.
- Bundled libraries and their licences: [tools/release/THIRD-PARTY-NOTICES.txt](tools/release/THIRD-PARTY-NOTICES.txt).

## License
GPL-3.0-or-later (see `LICENSE`). Forge is GPL-3.0 and the bridge links Forge's Java classes directly, so the whole
app is GPL-3.0; this repository is its complete source (the Forge engine is fetched at the commit in
`engine/FORGE_COMMIT`). One additional term (GPL section 7(b), in [NOTICE.md](NOTICE.md)): copies and modified
versions keep the attribution "Original Proliferate by Smiles".

## For developers
Architecture: **Forge** (open-source rules engine) → thin **bridge server** (`bridge/`) → the app's web pages
(`bridge/web/app/`). Releases: `docs/GITHUB-SETUP.md`. Version: `version.txt`. Update location: `release.properties`.

## Quick start (any OS)
Needs only Temurin JDK 17 and Git. Step-by-step for Windows: **`docs/PC-SETUP.md`**.
```
java bridge/Launcher.java setup     # one time: Maven + Forge (pinned commit 50b6a8fa) + engine/patches + build
java bridge/Launcher.java test      # all Java tests -> "ALL LIVE TESTS PASSED"
java bridge/Launcher.java live --seat1 ws --port 7777          # game server: you (WebSocket) vs Forge AI
java bridge/Launcher.java client --url ws://localhost:7777/ --interactive true   # play it in a terminal
```
Windows double-click versions: `setup.bat`, `test.bat`, `play.bat`, `client.bat`.
The live protocol is in **`docs/PROTOCOL.md`**.

## Deck tester (run your decks through many AI games)
Double-click **`tester.bat`** (or `java bridge/Launcher.java tester --open-window true`): your browser opens
http://localhost:7778/tester (only this PC can reach it). Forge's own AI plays every seat; Forge decides every rule.
The page walks four steps:
1. **Your deck**: paste your list (Moxfield / Archidekt / MTGGoldfish / MTGO / Arena export, or just card names one
   per line), or load one from **`my-decks/`** (text or Forge `.dck`) or a Forge precon to start from. **Check deck**
   marks every line: ✓ known, ✗ not recognized with clickable "did you mean …?" buttons that fix the line. It shows
   the card count, Forge's legality warnings (the deck still plays) and, for Commander, a commander (and partner)
   picker. **Confirm deck** locks it in (**Change deck** unlocks).
2. **Players**: one column per opponent (**+ Add player**, ✕ to remove, up to 3 opponents). Each column: a deck type
   (any random precon, or a random precon with the colors you click, e.g. R or U+G; picked again every game), a
   precon by name (type to search), or a pasted list (same check and did-you-mean). Forge's precon files have no
   archetype info, so deck types are colors only.
3. **Games**: how many. *Advanced*: threads (default 2), round cap (25: a game where each player had 25 turns ends
   as a draw), minutes per game (default 20, then a draw), seed. **Run**: a progress bar with time left.
   *Advanced* also has the four speed-ups, all on by default (untick to get the old, slower behavior):
   **End clear games early**, **Hopeless players concede**, **AI seconds per decision** (2; 0 = Forge's 5) and
   **Batch mode** - see "Deck tester speed" below.
4. **Results**: how your games ended, you vs each opponent deck, the card counter (lands and mana, below), your
   cards, all decks. **Play again** reruns the same setup; **Edit deck** goes back to step 1 with everything kept.

Results go to `results/<date_time>_<deck>/`: `report.html` / `report.md` (readable), `games.csv` (one row per
game: decks per seat, winner, round, how each seat lost), `decks.csv` (per deck: win %, average/median round of wins
and losses, how it lost: combat damage / noncombat damage or life loss / commander damage / poison / decked /
alternate win / timeout-draw), `head-to-head.csv` (your deck vs each opponent deck), `cards.csv` (your spells: games
cast, games seen (opening hand or drawn), win % when cast vs not cast), `mana.csv` and the report's **"Your lands and mana"** section (the card
counter, read from Forge's game state at the end of each of your own turns): average lands and % with N+ lands on
turns 1-8, mana sources (lands + rocks/dorks), % of turns you played a land, missed land drops in turns 1-5, % stuck
on 3 or fewer lands at turn 5, % flooded at turn 8 (7+ lands, at most 1 nonland card in hand), % with all your
colors by turn 3/5, kept opening hand land counts, mulligan rate and count, the turn you first cast your commander,
and cards drawn per game after the opening hand. `summary.json` has everything.

The newest 200 test reports are kept: after each test, older automatic report folders are deleted, oldest first.
A folder you renamed, or added anything to (notes, a screenshot), is never deleted or counted. <!-- R15 lab-verify -->

Without the page: `java bridge/Launcher.java test-deck --deck my-deck.txt --games 20 [--opponents 3]
[--opp1 "The Fantastic Four"] [--opp2 random:R] [--format constructed] [--max-rounds 25] [--threads 4] [--seed 1]
[--early-end true] [--concede true] [--ai-think-seconds 2] [--batch true]`.
Check your lists only: `java bridge/Launcher.java check-my-decks`.
Speed (box, 8 CPUs, 4-player Commander): 2 threads ran 8 games in 118 s (4.1 games/minute); 4 threads ran the same
8 pods in 836 s with two games over 10 minutes, so the default is 2 threads. Some pods are slow even alone (one took
14.5 minutes), hence the 20-minute limit. Same seed = same random deck picks; the games themselves vary run to run.

### Deck tester additions (2026-12-09)
- **Strong AI** (`--strong-ai true`, or the *Strong AI (slower)* box under Advanced): turns on this Forge build's
  lookahead AI ("Flat Monte Carlo", max strength) for every seat, as a normal Forge desktop match does. The tester used
  to create games without it. About 8x slower (1.1 vs 8.8 games/minute, 3-player Commander, 2 threads).
- **Win-rate ranges**: every win rate now comes with a 95% range (Wilson), so you can see how much a result could move
  by chance. 100 games is about +-10 points; compare two decks on the same `--seed` (same random opponents per game)
  with `python tools/compare-runs.py <run A> <run B>`.
- **Commander and draw engine** section (report, page, `summary.json` "yourMana.engine"): per own turn, % of games with
  your commander out / out and untapped / protected (hexproof, shroud, ward, indestructible) and the number of draw
  punishers out; per game, commander activations, casts, times it left the battlefield, life opponents lost to your
  spells and abilities (and which cards did it), and ability uses per card.
- The per-card "win % when cast" columns now say they show correlation, not card strength.
- Forge AI fixes (in `engine/patches/`, see its README, and `docs/TESTER-REVIEW-2026-12-09.md`): draw engines may draw past
  7 cards; "you and target opponent draw" aims at the opponent it hurts; Mind Over Matter untaps your own permanents;
  "tap enchanted creature" no longer taps your own. `AI:RemoveDeck:All` was removed from Freed from the Real,
  Magewright's Stone, Mind Over Matter, Jace's Archivist, Psychosis Crawler, Windfall, Whispering Madness, Dark Deal,
  Vizier of Tumbling Sands, Dualcaster Mage, Riot Control and Timely Ward (Forge's AI ignored those cards completely).
- Tools: `tools/add-card.py` (add or change card scripts), `tools/price-deck.py` (cheapest Scryfall price per card).

### Deck tester speed-ups (`bridge/src/mtgar/bridge/Shortcuts.java`)
Forge still plays every game and decides every rule; these only stop hopeless games sooner or cap thinking time.
- **Early end** (`--early-end true|false`): from round 4, a player P is *clearly winning* when, against every other
  player still in, P has at least twice their life, P's creature power on the battlefield is at least their life, and
  at least twice their creature power. If that holds at the start of every turn for one full round, the game stops and
  P gets a **"likely win (early end)"**: counted in wins but also shown separately everywhere (`ended_early` column and
  `likely win (early end)` result in `games.csv`, `likely_wins_early_end` in `decks.csv`, "of which likely" in the
  report, `gamesEndedEarly` / `yourLikelyWins` in `summary.json`). The others get "behind at early end".
- **Concede** (`--concede true|false`): from round 3, at the start of their own turn a player concedes (Forge's own
  concede) if they control no creatures, hold at most 1 card, have no commander waiting in the command zone, and an
  opponent's creature power on the battlefield is at least their life. Shown as "conceded (no outs)"; `concessions`
  counts them.
- **AI seconds per decision** (`--ai-think-seconds 2`, 0 = Forge default 5): Forge's own AI time limit
  (`Game.AI_TIMEOUT`, the "AI timeout" preference in Forge); Forge's AI logic is unchanged.
- **Batch mode** (`--batch true|false`, alias `--quiet`; `--forge-log file` keeps the messages): Forge's console
  chatter is dropped. Batch games already run without the bridge's view/snapshot tracking (no bridge seats, so no
  `update` messages or final views); the only listeners are the results counters.
Measured on the box (6 games, 4-player Commander, Mutant Menace vs 3 random precons, 2 threads, round cap 15): see
progress.md "Deck tester speed-ups".

## Layout
- `engine/forge/` – shallow clone of https://github.com/Card-Forge/forge (gitignored)
- `engine/decks/` – our test decks (`.dck`): `mono-green.dck`, `mono-red.dck`. Commander precons come straight from
  Forge's `res/quest/commanderprecons/` (e.g. Mutant Menace, The Fantastic Four); see docs/PC-SETUP.md.
- `engine/run-sim.sh` – headless AI-vs-AI game runner
- `engine/sim-game1.log` – full log from the first headless game
- `bridge/` – our GPL-3.0 bridge (Java, plain `javac`): `SnapshotGame` (AI vs AI, JSON per turn),
  `ScriptedGame` + `ScriptedController` (we play seat 1 from JSON moves), `GameJson` (shared JSON shapes),
  `scenarios/` (fixed starting tables + move scripts), scripts `run.sh`, `test.sh`, `demo.sh`, `test-moves.sh`
- `bridge/` live play (step 3): `LiveGame` (starts a game; seats are stdio / WebSocket / AI),
  `BridgeController` (Forge's human controller with priority/attack/block sent as JSON decisions),
  `HeadlessGui` (answers every other Forge question/click prompt as a JSON decision), `Decider` (sends decisions,
  validates replies), `ViewJson` (what one player may see), `WebSocketServer` / `WebSocketClientChannel`,
  `StdioChannel`, `QueueChannel`, `Client` (command-line client), `ScriptPolicy` (scripted client brain);
  tests in `bridge/test/` (`LiveTests`, `RandomPolicy`); `Launcher.java` (cross-platform build/test/run)
- deck tester: `DeckImport` (deck lists), `DeckTester` (batch of AI games), `Report` (stats + files),
  `TesterServer` + `bridge/web/tester.html` (the /tester page), `tester.bat`, `my-decks/`, `results/` (gitignored)
- `docs/PROTOCOL.md` (live JSON protocol), `docs/PC-SETUP.md` (Windows setup)
- `tools/env.sh` – puts JDK 17 + Maven on PATH (`source tools/env.sh`)

## Setup (Linux box)
```sh
# Toolchain (apt mirror was down, so tarballs under tools/)
cd tools
curl -fsSL -o jdk17.tgz "https://api.adoptium.net/v3/binary/latest/17/ga/linux/x64/jdk/hotspot/normal/eclipse"
curl -fsSL -o maven.tgz https://archive.apache.org/dist/maven/maven-3/3.9.9/binaries/apache-maven-3.9.9-bin.tar.gz
tar xzf jdk17.tgz && tar xzf maven.tgz && rm *.tgz
source env.sh            # Temurin 17.0.21, Maven 3.9.9

# Forge, at the pinned commit, with Proliferate's changes (engine/patches) - or simply: java bridge/Launcher.java setup
mkdir -p engine/forge && cd engine/forge
git init -q && git remote add origin https://github.com/Card-Forge/forge.git
git fetch --depth 1 origin "$(cat ../FORGE_COMMIT)" && git checkout -q FETCH_HEAD
cd ../.. && cp -r engine/patches/forge-* engine/forge/ && cd engine/forge
mvn -B -pl forge-gui-desktop -am -DskipTests package     # ~1.5 min on 8 cores
```
Output: `forge-gui-desktop/target/forge-gui-desktop-2.0.17-SNAPSHOT-jar-with-dependencies.jar`

## Building for Linux (x86_64)
Needs JDK 17, Git, curl, rsync, binutils, desktop-file-utils and [nfPM](https://nfpm.goreleaser.com/). Set 'JAVA_HOME' to the JDK and put its 'bin' folder on your 'PATH'.
```sh
java bridge/Launcher.java setup
bash tools/package-linux.sh
```

Output is in 'build/'. Run the AppImage directly, or install one of these:
| System | Command |
| --- | --- |
|Any (per user) | `bash tools/linux/install.sh build/proliferate-linux.tar.gz` |
|Debian/Ubuntu | `sudo apt install ./build/*.deb` |
| Fedora | `sudo dnf install ./build/*.rpm` |
|Arch | `sudo pacman -U build/*.pkg.tar.zst` |

To remove the per-user install: `bash tools/linux/install.sh --uninstall`

## Run a headless AI-vs-AI game
```sh
engine/run-sim.sh                 # one game, full log
engine/run-sim.sh -n 3 -q         # 3 games, results only
engine/run-sim.sh -s 42           # fixed RNG seed
```
Gotcha: Forge looks for `res/` relative to the working directory (for non-"git" version strings),
so the java process must run with cwd = `engine/forge/forge-gui`. The script does this.
Other `sim` flags: `-m 3` best-of-3, `-c 120` timeout secs, `-a <AIprofile> <AIprofile>`, `-f Commander`.
Forge user data goes to `~/.forge` and `~/.cache/forge`.

## Bridge: live play (every decision through the bridge)
```sh
bridge/test-live.sh                       # Linux box: all Java live tests (same as Launcher test)
bridge/live.sh                            # you on stdin/stdout (JSON lines) vs Forge AI
bridge/live.sh --seat1 ws --port 7777     # WebSocket server, LAN-reachable (0.0.0.0)
bridge/live.sh --seat1 ws --seat2 ws      # two remote players
bridge/live.sh --format commander --players 4 --deck1 "Mutant Menace" --deck2 "The Fantastic Four"  # 4-player pod
bridge/pod-demo.sh                        # scripted 4-player demo -> bridge/out/pod-demo-summary.md
bridge/live.sh --seat1 ws --port 7777 --open-window true   # desktop test window at http://localhost:7777/window (Windows: window.bat)
bridge/test-window.sh                     # clicks through the window in headless Chrome -> bridge/out/desktop-client.png
bridge/client.sh --url ws://localhost:7777/ --script bridge/scenarios/live-demo-client.jsonl
bridge/client.sh --url ws://localhost:7777/ --interactive true
```
The game pauses at each decision of a bridge seat and sends `{"type":"decision", kind, prompt, min, max,
options[{id,label,...}], state, log}`; the client replies `{"choose":[ids]}`. Kinds: priority (any step, either
player's turn: lands, spells, instants, flash, activated abilities), payMana (Auto or click sources), target,
attack, block, select (discard/sacrifice), choose (modes, effects), order (triggers), confirm, mulligan,
number. Each player only sees their own hand. Details: `docs/PROTOCOL.md`.

## Bridge: JSON snapshots of a game
```sh
bridge/run.sh                     # seed 42 -> bridge/out/game.jsonl
bridge/run.sh 7 bridge/out/s7.jsonl
bridge/test.sh                    # plays a game and checks the JSON; prints PASS/FAIL
```
`run.sh` compiles with plain `javac` against the Forge jar (no Maven needed for the bridge) and runs
`mtgar.bridge.SnapshotGame`. Output is JSON Lines (one object per line):
- `{"type":"turnStart","turn":N,"phase":"UNTAP","activePlayer":...,"players":[...]}` at the start of each turn
- `{"type":"gameOver","winner":...,"draw":false,"turns":N,"players":[...]}` at the end

Each player: `name, life, handSize, hand[], battlefield[{name, power, toughness, tapped}], graveyard[]`
(`power`/`toughness` are left out for non-creatures). Snapshots are taken just *before* the untap step,
so the active player's permanents can still show `tapped: true`. Example: `bridge/sample-game-seed42.jsonl`.
Same seed → identical output.

## Bridge: play moves from outside Forge (milestone 1 demo)
```sh
bridge/demo.sh                    # play Forest, cast Llanowar Elves, next turn attack -> JSON lines
bridge/test-moves.sh              # 3 scripted games (demo, blocked attack, illegal moves) -> PASS/FAIL
bridge/demo.sh my-moves.jsonl                       # your own moves file
cat my-moves.jsonl | bridge/demo.sh -               # or from stdin
bridge/demo.sh moves.jsonl bridge/scenarios/block.state out.jsonl   # other starting table
```
Seat 1 ("Bridge") is `ScriptedController`, a subclass of Forge's `PlayerControllerAi`: it overrides only
the priority decision and declaring attackers; everything else (paying mana, blocking, mulligans, targets)
is Forge's AI. Moves, one JSON object per line (`#` lines are comments):
```
{"action":"playLand","card":"Forest"}
{"action":"cast","card":"Llanowar Elves"}
{"action":"pass"}                                   # done for this turn
{"action":"attack","attackers":["Llanowar Elves"]}  # used at our next declare-attackers step
```
- playLand/cast/pass are used only in our own main phase with an empty stack; legality is Forge's
  (same check as Forge's `AvailableActions`: playable + affordable + targetable). Attackers must pass `CombatUtil.canAttack`.
- An illegal move prints `{"type":"error", "error":..., "legalMoves":[...]}` and the script moves on.
- When the script runs out we pass, never attack, and the demo stops the game (`demoEnd` line, no winner).
- The starting table comes from a Forge GameState file (`scenarios/*.state`, Forge's puzzle format),
  applied after mulligans, so runs are repeatable.

Output lines: `start`, `move` (with the table after the move resolved), `error`, `attackResult`
(`attackers, blockers, defenderLifeBefore/After, lifeChange, creaturesDied`), `demoEnd`. Example: `bridge/sample-demo.jsonl`.
