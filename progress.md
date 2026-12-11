# Progress

## Milestone 1: prove the bridge
Goal: drive a Forge game from our own code (start game, read state, submit a move), headless.

### Done (2026-11-15, verified by running)
- Toolchain: Temurin JDK 17.0.21 + Maven 3.9.9 tarballs in `tools/` (Forge pom enforces Java 17, Maven ≥ 3.8.1). apt mirror returned HTTP 500, so no apt.
- Forge cloned (`--depth 1`, upstream commit 50b6a8fa, 2026-11-15) and built: `mvn -B -pl forge-gui-desktop -am -DskipTests package` → BUILD SUCCESS in 1:36 min, 0 errors.
- Headless AI-vs-AI game via Forge's built-in `sim` mode (`forge.view.SimulateMatch`), with our decks
  `engine/decks/mono-green.dck` vs `mono-red.dck`, seed 42: green won on turn 9 in ~1.9 s. Full log: `engine/sim-game1.log`.
  3-game run: green 2 – red 1, no exceptions.
- Fixed: first run crashed with `MissingResourceException: en-US` because Forge resolves `res/` from cwd → run from `forge/forge-gui`.

### Key Forge classes for the bridge (all under engine/forge/)
Bootstrapping
- `forge-gui-desktop/.../forge/view/SimulateMatch.java` – **the template**: `FModel.initialize(null,null)`, build `GameRules`, `RegisteredPlayer`s, `new Match(rules, players, title)`, `mc.createGame()`, `game.setNoGUIUser()`, `mc.startGame(game)` (runs the whole game synchronously on the calling thread).
- `forge-gui/.../forge/model/FModel.java` – loads card DB, prefs, decks (needs `GuiBase.setInterface(...)` first; see `view/Main.java`).
- `forge-core/.../forge/deck/io/DeckSerializer.fromFile(File)` – load `.dck`.
- `forge-gui/.../forge/player/GamePlayerUtil.createAiPlayer(name, avatarIdx, profile)`; `LobbyPlayer.createIngamePlayer(game, id)` decides which `PlayerController` a seat gets (see `LobbyPlayerHuman`, `forge-ai/.../LobbyPlayerAi`).

Game state (read)
- `forge-game/.../forge/game/Game.java` – `getPlayers()`, `getPhaseHandler()`, `getStack()`, `getCardsIn(ZoneType)`, `isGameOver()`, `getOutcome()`, `getGameLog()`, `getView()`, `subscribeToEvents(Object)` (Guava EventBus).
- `game/GameView.java`, `player/PlayerView.java`, `card/CardView.java` – serializable "view" snapshots; Forge's own network play already ships these to clients. Likely the right shape to JSON-ify.
- `game/player/Player.java` – `getLife()`, `getZone(ZoneType)`, `getCardsIn(ZoneType)`, `getOpponents()`.
- `game/phase/PhaseHandler.java` – `getTurn()`, `getPhase()`, `getPlayerTurn()`, `getPriorityPlayer()`.
- `game/zone/ZoneType.java` (Hand, Library, Battlefield, Graveyard, Exile, Stack, Command…), `zone/Zone.java`.
- `game/event/GameEvent*.java` – ~60 events (TurnBegan, CardChangeZone, SpellAbilityCast, AttackersDeclared, PlayerLivesChanged, GameOutcome…) with `IGameEventVisitor`. Good for push updates to Unity.

Submitting moves
- `game/player/PlayerController.java` (abstract, ~100 decision hooks) – the seam. Key ones: `chooseSpellAbilityToPlay()` (priority: what to cast/activate, empty = pass), `playChosenSpellAbility(sa)`, `declareAttackers(Player, Combat)`, `declareBlockers(Player, Combat)`, `mulliganKeepHand(...)`, `chooseTargetsFor(sa)`, `chooseSingleEntityForEffect(...)`, `confirmAction(...)`.
- `forge-ai/.../forge/ai/PlayerControllerAi.java` – full implementation; good fallback to delegate unimplemented decisions to.
- `forge-gui/.../forge/player/PlayerControllerHuman.java` + `gamemodes/match/input/InputQueue.java` + `gui/interfaces/IGuiGame.java` + `interfaces/IGameController.java` – the real human path: the engine thread blocks on Inputs; the UI answers via `IGameController.selectCard/selectButtonOk/selectAbility/...`.
- `forge-gui/src/test/java/forge/player/HumanControlledGame.java` (+ `FakeGuiGame`) – test harness that wires `PlayerControllerHuman` to a fake GUI without the desktop UI. Closest existing example of what the bridge does.
- `forge-gui-desktop/src/test/.../gamesimulationtests/util/PlayerControllerForTests.java` – scripted controller subclass.
- `forge-gui/.../gamemodes/net/` (`server/FServerManager`, `RemoteClientGuiGame`, `ProtocolMethod`, `DeltaPacket`) – Forge's existing netty multiplayer (Java-serialized). Not usable from Unity directly, but shows which calls a remote UI needs.

### Done: bridge step 1 – read game state as JSON (2026-11-15, verified)
- `bridge/src/mtgar/bridge/SnapshotGame.java` (~150 lines, GPL-3.0-or-later): SimulateMatch-style setup, seeded RNG,
  subscribes to `GameEventTurnBegan` on Forge's event bus, writes a JSON snapshot per turn + a final `gameOver`
  (Gson 2.13.2 from the Forge jar, Java records as the JSON schema). Built with plain `javac`, no Maven.
- `bridge/test.sh`: PASS — 17 turn snapshots, winner Ai(1)-Mono Green Beasts, final life 15 / -6 (seed 42).
  Seed 42 output is byte-identical across runs; seed 7 → red wins.
- Gotchas found: `Game.getPlayers()` drops players who lost → use `getRegisteredPlayers()` for the final snapshot.
  Forge must run with cwd = `engine/forge/forge-gui`, so run.sh makes the output path absolute.
- Snapshot shows *all* hands (fine for debugging; a real client must only see its own hand).

### Done: bridge step 2, submitting moves from outside (2026-11-15, verified) — milestone 1 met
- `ScriptedController extends PlayerControllerAi` overrides `chooseSpellAbilityToPlay` + `declareAttackers`;
  moves come from a JSON Lines file or stdin. Legal options come from Forge (`Card.getAllPossibleAbilities(p, true)`,
  `ComputerUtilMana.canPayManaCost`, `ComputerUtilAbility.isFullyTargetable`, `CombatUtil.canAttack`).
- Repeatable start: Forge `GameState` file applied via `match.startGame(game, hook)` (how Forge puzzles start).
- `bridge/demo.sh`: Forest → Llanowar Elves (turn 1) → attack (turn 3) → `attackResult` opponent 20 → 19.
- `bridge/test-moves.sh`: PASS (demo; block: Hill Giant blocks, Grizzly Bears dies; illegal: 4 error lines, no crash).
  Passed 3 runs in a row. `bridge/test.sh` still PASS.
- Gotchas found and fixed:
  - `GameState.applyToGame` only runs synchronously on a Forge "Game" thread; from `main` it raced the game loop
    (opponent's hand missing). Fix: run the match via `ThreadUtil.invokeInGameThread` and wait.
  - `game.setGameOver(Draw)` on a running game marks both players as winners → we print `demoEnd` instead of a winner.
  - At combat end, dead attackers/blockers are already gone from the event → record attackers when declared
    and blockers from `GameEventBlockersDeclared` (map is attacker → blockers; unblocked attacker maps to itself).
  - In the block scenario the AI attacked with its Hill Giant on its turn, so it was tapped when we attacked;
    scenario now attacks on turn 1.
- Limits: moves only cover play land / cast from hand / attack / pass. No activated abilities, choosing
  targets, or blocking yet (the AI does those). `legalMoves` lists only playLand/cast.

### Done: step 3, live real-rules play (overnight 2026-11-15/16, verified by running)
- Design: the bridge seat uses **Forge's own human controller** (`PlayerControllerHuman`, what Forge's network
  play uses), so Forge runs casting, costs, targets, modes and payments exactly as for a human. We only turn its
  questions into JSON: `BridgeController` overrides priority / attack / block; `HeadlessGui` (a `java.lang.reflect.Proxy`
  over `IGuiGame`) turns dialogs into decisions and drives click prompts (Inputs) one answer at a time through
  Forge's `awaitInput` hook. Options always come from Forge; bad replies get an `error` and the same question again.
- Hidden info: `ViewJson.view(game, viewer)` uses Forge's `CardView.canBeShownTo`; opponent hand = size only; no
  library contents. Audited automatically in the random games (opponent card names only appear after being public).
- Network: Netty WebSocket server from Forge's jar (`WebSocketServer`, default 0.0.0.0:7777), JDK WebSocket client,
  command-line `Client` (script or interactive). One remote vs AI, or both remote.
- Smoothness: priority is skipped when nothing is playable; "Pass until end of turn"; default auto-pass in minor steps
  while the stack is empty (client can change with `autoPass`); no "which ability?" question when there's only one;
  multi-card selections (discard 2) are one decision.
- Tests (`java bridge/Launcher.java test` = `bridge/test-live.sh`), all PASS:
  liveDemoVsAi, opponentRespondsToAttack (they Shock our attacker, we answer with Giant Growth: 5 damage),
  weRespondOnTheirTurn (block + Giant Growth kills Hill Giant), ordersModesSacrificeDiscard (trigger order, Boros Charm
  mode, Diabolic Edict sacrifice choice, Mind Rot discard 2), abilityAndFlashOnTheirTurn (Prodigal Pyromancer ping +
  flash Ambush Viper block), randomGames (5 full games, both seats random legal moves, no hangs/errors/leaks),
  networkVsAi, networkBothRemote, stdioSubprocess, snapshotGame. Old `test.sh` / `test-moves.sh` still PASS.
- Windows prep: `bridge/Launcher.java` (check/setup/test/live/client; downloads Maven, fetches Forge at the pinned commit,
  builds) + `setup.bat test.bat play.bat client.bat` + `docs/PC-SETUP.md`. Dry run on the box from a `git archive` zip
  in a fresh folder with only JDK+Git on PATH: setup → SETUP DONE, test → ALL PASS. Tyler ran setup.bat + test.bat on his Windows PC (zip of 527b74a): works.

### Done: closing rules gaps (2026-11-16, verified by running)
- Now asked to the player (options and limits from Forge; nothing decided by the bridge):
  - combat damage split among several blockers / with trample (`assignDamage`, Auto + amounts; checks copied from
    Forge's own damage screen `VAssignCombatDamage`, the only place Forge has them);
  - dividing damage/counters among targets (`divide`, Forge's per-target max and "at least 1");
  - scry (`libraryBottom` + `libraryTop`), surveil, "look at the top N, put back in any order", partial orders;
  - "where in the list" (`insertInList`), open-ended numbers like X (`{"number":n}`), free text (`{"text":...}`);
  - mana abilities at priority (float mana; `manaPool` in state); spells Forge thinks you can't pay for are listed
    with `affordable:false` (affordability = the same Forge check as the desktop's playable-card highlighting).
- New tests (all PASS): splitDamage (Rolling Thunder X=3 divided 1/2 after a rejected 0/3; trampling Dreadmaw blocked by
  Hill Giant: a split skipping lethal is rejected, then 3 to the Giant + 3 to the player; Craw Wurm double-blocked:
  Auto), libraryChoices (Preordain scry 2, Ponder reorder, Notion Rain surveil 2; the drawn cards prove where each
  went), floatMana, xKickerPlaneswalker (Chandra +1 at Garruk, Fireball X=1, kicked Burst Lightning, Bears attack
  Garruk). randomGames now also plays 15 random games from the rules tables: 0 `autoDecided`, no errors.

### Done: Commander precons (2026-11-16, verified by running)
- Decks: Forge ships both official precons in `res/quest/commanderprecons/`: `Mutant Menace [PIP] [2024].dck`
  (commander The Wise Mothman) and `The Fantastic Four [MSC] [2026].dck` (Marvel Super Heroes Commander, released
  2026-06-26; Forge's file lists Mister Fantastic as commander, Invisible Woman / Human Torch / The Thing in the 99,
  same 100 cards as Wizards' list). `DeckCheck`: 100 cards each, every card resolves in Forge's card DB at the pinned
  commit 50b6a8fa, Forge's Commander check says legal. No pin bump needed.
- `--format commander` (LiveGame) = Forge's own Commander rules, set up like Forge's simulator: 40 life, command
  zone, commander tax, 21 commander damage, color identity. State JSON: `command`, `commanders` (zone, timesCast,
  tax), `commanderDamage`, player `counters` (rad...), card `counters`. Casting from the command zone is a normal
  priority option.
- Tests: commanderDecksResolve; commanderMothman (vs Forge AI playing The Fantastic Four: cast Mothman from the command
  zone, rad counters on both players, Putrefy it -> "command zone?" confirm, recast at {3}{U}{B}{G}, rad mill on both
  turns -> Mothman's "up to X targets" trigger, 2 +1/+1 counters, 5 commander damage tracked); commanderRandomGames
  (3 full random Commander games Mutant Menace vs Fantastic Four: 0 autoDecided; the only new decision type was
  Convoke/Improvise, now named `convoke`).

### Done: all precons + 4-player pods (2026-11-16, verified by running)
- All 184 precons in Forge's `res/quest/commanderprecons/` are selectable by name (`--deck "Mutant Menace"`,
  unique substring, case-insensitive; ambiguous names are refused with the matches). `Launcher decks` lists them,
  `Launcher check-decks --all` (DeckCheck): **184/184 OK**: 100 cards each, 0 unresolved cards, all legal per
  Forge's Commander check. No pin bump.
- `--players 2..4` with `--seatN ws|stdio|ai`, `--nameN`, `--deckN`, `--max-turns`: Forge's own free-for-all
  multiplayer. State JSON: `turnOrder`, per player `seat`, `eliminated`, `lostBecause`; combat `attacking` = the
  chosen defender; `PlayerEliminated` update; gameOver `eliminated`, `survivors`, `turnCapReached` (capped = draw).
- Tests: commanderPod (scripted 4-player: attack options for all 3 opponents, Mothman -> Bob and Ghoul -> Carol,
  3 commander damage on Bob credited to Mothman/You, Carol eliminated + left turnOrder, cap -> draw);
  commanderPodRandom (Mutant Menace vs Fantastic Four / Science! / Avengers Assemble AIs, 2 games with 1 random
  bridge seat + 1 game with all 4 bridge seats, cap 40: eliminations in 2 games, 0 autoDecided, no new decision kinds).
- Demo: `bridge/pod-demo.sh` (GreedyPolicy bridge seat vs 3 AIs, seed 7) -> `bridge/out/pod-demo-summary.md`:
  Alice (The Fantastic Four) won on turn 44; Bob out t37, You t39, Carol t44.

### Done: reconnect (2026-11-16, verified by running)
- WebSocket seats get a `token` in `welcome`. A dropped seat is not conceded: the game waits at its open decision
  for `--grace-seconds` (default 300), then concedes. Rejoin with `{"type":"join","token":...}` -> welcome with
  `rejoined` + newest `state`, then the open decision again (same seq). `client.bat` rejoins automatically.
- Test reconnectMidGame: client killed (no close frame) at decision 15, rejoined 1.5 s later, got the state and
  seq 15 again, played 52 more decisions to gameOver, no concede. Second game: client never returns, grace 2 s ->
  seat conceded, opponent wins.

### Done: visual data for the Quest client (2026-11-16, verified by running)
- Cards: types/subtypes/supertypes, colors, token, set/collectorNumber/art, basePower/baseToughness, attachments /
  attachedTo, produces + manaArtifact. Players: `lands` per color (count + tapped), `firstLands` per color.
  Updates with details: AttackersDeclared, DamageDealt, CreatureDied, LandPlayed, SpellAbilityCast, TokenCreated,
  PlayerEliminated (docs/PROTOCOL.md).
- Test visualState (scenarios/visuals.state): Bonesplitter Bears 4/2 over 2/2, Weakness Giant 1/2 under 3/3,
  attachments both ways, Breeding Pool -> U+G, Sol Ring = mana artifact, lands {G:3 (1 tapped), U:2}, first G look
  stays the first Forest after playing another; events for Forest played, Sprout cast + Saproling token, Prey Upon
  fight (4 non-combat damage, Hill Giant died), attack and 4 combat damage.

### Done: desktop test window (2026-11-16, verified by running)
- `window.bat` -> `live --seat1 ws --port 7777 --open-window true`: the bridge serves `bridge/web/window.html` at
  `/window` on the WebSocket port and opens the default browser (Java's Desktop.browse). One plain HTML/JS file:
  players (life, poison, commander damage, lands per color + tapped, mana artifacts, floating mana), battlefield
  (P/T green/red vs base, tapped, attachments, counters), hand, stack, log, decision buttons (single click,
  multi-select + Submit, number input, damage split inputs pre-filled), concede; rejoins with its token on reload.
- `bridge/test-window.sh`: headless Chrome + `tools/drive-window.mjs` (DevTools Protocol) CLICKS the page's buttons:
  visuals.state (land, Sprout, Prey Upon with two targets, attack multi-select) and damage.state (X typed = 3,
  Rolling Thunder split typed 1 + 2, two attackers), each played with defaults to game over (both: Opponent milled,
  turn 22). Screenshot: `bridge/out/desktop-client.png` (at Prey Upon's second target).
- Not exercised in the browser run: `assignDamage` (the AI never double-blocked; same split UI as `divide`), `text`.

### Done: fast startup, several games per server, card lookup (2026-11-16, verified by running)
- Startup cost was Forge reading every card file: measured (file access times) 36,124 files opened before the
  first game state: 34,468 card scripts, 864 token scripts, 687 editions, ~100 others. Forge's own
  CardStorageReader reads `res/cardsfolder/cardsfolder.zip` (what Forge's releases ship) but ALSO any loose .txt
  next to it, so the zip has to live in a folder without them. The Launcher (setup step 4, or automatically on the
  first play/test after updating) builds `engine/forge/forge-run/`: a copy of forge-gui/res without the loose card
  and token scripts (and without Forge's unused Adventure mode) plus `res/cardsfolder/cardsfolder.zip` and
  `res/tokenscripts/cardsfolder.zip`, and runs Forge from there. Rebuilt when the Forge commit changes
  (`PACKED_FROM.txt`). Forge code unchanged; same card data.
- Measured on the box (Linux, `bridge/tools/startup-time.py`, process start -> first game state):
  loose files 4.6 / 4.8 s cold cache, 4.4 s warm; packed 4.6 / 4.6 s cold, 4.6 s warm. Files opened: 36,124 ->
  794 (687 of them are editions/*.txt: Forge has no zip support for editions). On Linux opening files is cheap, so
  the box shows no time change; the ~35,000 fewer opens are what should help on Windows (Defender scans each open).
  Not measured on Tyler's PC yet.
- The server also starts loading cards right away, while players are still connecting (it used to wait for them).
- One server, many games: see PROTOCOL.md "Several games on one server". window.html has a **New game** button.
  Test rematchSameServer: game 2 started 33 ms after `newGame` with new decks, Forge's "Read cards" ran once.
  test-window.sh also presses New game after each game.
- Card lookup by name (PROTOCOL.md "Card lookup"): test cardLookup (exact, typo, punctuation/accents, split card,
  not found + suggestions, over WebSocket with `ref`, and in the middle of a decision on an in-memory connection).

### Done: deck tester (2026-11-17, verified by running)
Tyler: "load decks I've built, pick how many other players and what decks they use, run tons of matches, see results".
- `tester.bat` -> http://localhost:7778/tester (README "Deck tester"); CLI `Launcher test-deck`, `check-my-decks`.
- `DeckImport`: Moxfield/Archidekt/MTGGoldfish/MTGO/Arena text lists and .dck. Unknown names listed with CardLookup
  suggestions ("Llanowar Elfs" -> did you mean Llanowar Elves...); Forge's legality check shown as a warning.
- `DeckTester`: each game is `LiveGame.play` with all seats Forge AI (Seat.ai with an imported Deck); seats are a
  file, a precon, `random` or `random:UG` (picked per game). Round cap (default 25 rounds) and a 10-minute wall limit
  per game, both end as draws ("timeout/draw"). Threads: games run in parallel without errors (8- and 20-game runs
  on 4 threads, 0 exceptions), but Forge's random generator is one global, so threaded runs aren't repeatable.
- `LiveGame` additions (no Forge change): Seat can carry a Deck; elimination `how`; spells cast per player;
  optional wall-time limit. The watcher only listens to Forge's events.
- Measured on the box (8 CPUs), 4-player Commander, round cap 25: 1 thread 1.5 games/min (2 games, 77 s);
  4 threads 2.0 games/min (8 games, 238 s) and 1.6 games/min (20 games, 752 s, one game hit the 10-minute limit
  at round 14). Forge's AI already keeps ~2 cores busy per game (user CPU / wall time of the 1-thread run), so threads help little. Short capped games (test,
  6 rounds) run ~11 games/min.
- Sample (seed 7, 4 threads): Mutant Menace vs 3 random precons, 20 games: won 5 (25.0%, fair share 25%); wins in
  round 10.2 avg; losses: combat damage 11, commander damage 2, noncombat 2; 1 game timed out.
- Tests: deckImport, deckTesterBatch (4 games, 4-player Commander, totals checked in the files), testerServer
  (HTTP API), `bridge/test-tester.sh` (headless Chrome clicks Run on /tester, screenshot `bridge/out/tester.png`).
- Slow / not done: big runs take time (100 games of 4-player Commander ~ 1 hour). Per-card stats count spells cast,
  not lands played or abilities. Partner commanders in imported lists: both go under Commander (untested).

### Done: deck tester "card counter" (lands and mana) (2026-11-17, verified by running)
Tyler: "a card counter so in my custom deck I made how often I can get lands out and what not".
- `ManaWatcher` listens to Forge's events in every tester game and, at the end of each player's own turn (first
  10), writes down lands on the battlefield, whether a land was played, land still in hand, mana sources (lands +
  other permanents with a mana ability), the colors they make, hand size; plus the kept opening hand, mulligans
  (Forge's count), cards that went library -> hand, and the own turn the commander was first cast.
- Report section "Your lands and mana" (report.md/html, /tester page, `mana.csv`, `summary.json` "yourMana"):
  turns 1-8 avg lands, % with N+ lands, avg mana sources, % played a land, % all deck colors; missed land drops in
  turns 1-5; % stuck on <=3 lands at turn 5; % flooded at turn 8 (7+ lands, <=1 nonland in hand); all colors by
  turn 3/5; opening hand land counts; mulligan rate/counts; commander turn; cards drawn per game. cards.csv now has
  "games seen" (opening hand or drawn).
- Sample, Mutant Menace vs 3 random precons, 20 games (seed 7, 4 threads, 1074 s = 1.1 games/min, 4 games hit the
  10-minute limit): lands avg 1.0 / 2.3 / 3.2 / 4.1 / 5.0 / 5.6 / 6.1 / 7.0 on turns 1-8; on curve (N+ lands) 100 /
  100 / 95 / 80 / 70 / 60 / 42 / 33%; missed drops 11 of 100 early turns, all with no land in hand; stuck at turn 5
  10%; flooded at turn 8 17%; all 3 colors by turn 3 80%, turn 5 95%; kept hands 2 lands x7, 3 x9, 4 x4; mulligans
  15% (three double mulligans); Mothman first cast turn 6.8 avg / 7 median (18 of 20 games); 19 cards drawn/game.
- Test: deckTesterBatch checks the numbers are there and sane (counts add up to the games, lands <= turn + 2,
  sources >= lands, missed <= early turns, mana.csv rows); test-tester.sh checks the page shows the table.
- Weak: these are the Forge AI's land and mulligan choices, not optimal play (the AI may hold a land, or keep a
  2-lander a person would ship). "Mana sources" counts each permanent once (Sol Ring = 1, not 2), and ignores
  rituals/treasures. Stats stop at a player's own turn 10 and when they're eliminated, so late turns cover fewer games.
  Draws include tutors to hand. Stats are for your deck only (opponents are collected but not reported).

### Done: /tester page redesign (2026-11-17, verified by running)
Tyler's flow, one page, four steps: 1 paste your deck -> Check deck (every line marked; unknown names with clickable
"did you mean" fixes; count, legality warning, commander/partner picker) -> Confirm deck; 2 one column per opponent
(+ Add player / remove; deck type = random precon or random by colors, precon by name with search, or a pasted list
with the same check); 3 games (advanced: threads, round cap, minutes per game, seed); 4 results (how your games
ended, head-to-head, card counter, your cards, all decks) with Play again and Edit deck.
- New server calls: POST /api/check, GET /api/deckfile (my-decks file or precon as text); /api/run takes pasted lists.
- Archetypes: Forge's precon .dck files only have Name and Set, so deck types are by colors only.
- Threads/time limit measured (same 8 pods, seed 7): 2 threads 118 s (games 13-51 s); 4 threads 836 s (games up
  to 761 s). One pod that timed out at 4 threads took 94 s alone; another took 871 s (14.5 min) alone. Defaults now
  2 threads and 20 minutes per game. Why 4 threads is so much slower isn't known (not GC: heap ~0.4 GB live).
- Tests: test-tester.sh drives the whole flow (typo -> did-you-mean fix -> confirm -> precon by name + random red
  -> 2 games -> results -> Play again -> Edit deck), screenshots bridge/out/tester-step1..6.png; testerServer checks
  /api/check and /api/deckfile.

### Operating model (game night or a card shop)
Start the server once (window.bat / play.bat) and leave it running: Forge loads the cards once, then every game
starts in about a second (New game / `{"type":"newGame"}`, decks can change per game). Players' devices connect over
the home network to `ws://<PC's IP>:7777/` (the bridge already listens on the LAN). A card shop could run the same
thing as a hub server on one PC for several tables later (today: one game at a time per server process; several
tables = several ports, or a future version that hosts several games in one process).

### Open question for Tyler (card scanner)
When the AR scanner reads a physical card, what should it mean? (a) You play from your physical deck and Forge
mirrors it: you shuffle and draw real cards, the scanner tells Forge which card you drew/played (Forge would then
need to accept the real library order). (b) Forge shuffles a digital copy of your deck and decides what you draw;
the scanner is only for building/registering the deck or looking cards up. (c) Something else? The lookup request
works for any of these; we have not designed how scanned cards map to a hand or library.

### Known gaps
- Library "put anywhere" dialogs (`manipulateCardList` with toAnywhere) → keeps the order, `autoDecided` note.
  (Not hit by any test or random game.)
- Old-style damage assignment order (Forge's "legacy order combatants" option) is implemented but untested; Forge's
  default (modern rules) is what the tests use. `text` and `insertInList` decisions exist but no test card asks them.
- Priority is not asked when the only things you could do are tapping for mana or spells marked unaffordable.
- Sideboarding and game-speed GUI calls are not handled (not used in a single game).
- No undo. (Reconnect and several games per server: done, see above.)
- Commander: free-for-all only (no Two-Headed Giant/teams); partner/background commanders untested.
- When a hit takes a player both to 0 life and 21+ commander damage, Forge records `LifeReachedZero`.
- Forge AI pods are slow-ish (~40 s per 4-player game on the box, some take 10 minutes).

### Next
1. Unity/Quest client speaking docs/PROTOCOL.md over WebSocket.
1b. More Commander precons as they get modeled (each brings new mechanics; DeckCheck + a random-games run per deck).
2. Reconnect, more card tests as real decks get used.

## Notes for the future Quest client (from Tyler, via Ivy, 2026-11-16)
- Creatures with several attack animations (e.g. Mirelurk Queen: claw slam, acid spit) get one clip each from Blake; on each attack the client picks ONE clip at random. The bridge's attack event (attacker card id) is the trigger; the choice is purely visual, client-side.
- Radgull and Scorchbeast idle on the ground and take off only when interacted with or attacking: the client plays a takeoff from idle on those events.
- Land effects, Tyler's rules (first pass, planning only, no code yet): each mana color gets one effect at the table edge with a land counter; the effect grows at 1, 3 and 6 lands of that color. Tapping lands dims the effect but never shrinks it or drops a tier. The first land of a color played in a game sets that color's look for the rest of the game.
- Mana artifacts (e.g. Talisman of Curiosity): no model; a small icon in that color's table-edge mana area, dims when tapped, flashes briefly when it deals damage to its controller.
- Equipment and Auras (e.g. Nuka-Nuke Launcher): no held model, no attack effect; a small card icon floats over the creature's head at all times, multiple icons stack neatly.
- Inspecting/tapping a creature shows current power/toughness including equipment/aura changes (green when boosted, red when lowered); tapping an icon shows that card and its text. Hidden until inspected. (Bridge state already carries power/toughness, attachments should be exposed per card if not already.)
- Instants/sorceries: card image spins above table center until caster picks targets, then flies to target with a hit effect. Board-wide untargeted spells (e.g. Finality) burst in the center and sweep outward over every creature affected.
- Destroy/damage deaths: collapse-and-fade. Exile: hole opens under the creature, it falls in, black particles, hole closes. (Needs a zone-change event distinguishing exile vs graveyard.)
- Static enchantments (e.g. Hardened Scales): small icon in owner's table-edge strip; quick flash on the creature when they trigger. (Needs trigger events with source + affected card.)
- Sagas: vertical stack above owner's edge, newest on top, show chapter (lore counters I/II/III), effects build per chapter, burst/fade when sacrificed.
- Layout: each player's lands, mana rocks, static enchantments, Sagas in one strip along their own edge.
- Planeswalkers: full model with loyalty shown; hit reaction + loyalty tick down when attacked; collapse at 0. Ability activation: one generic cast clip, rising glow for plus, flare for minus; card image spins above table like spells.
- Tokens: upright coin with token image on its face; inspect same as creatures; no 3D models.

## V2 ideas for the deck tester (saved 2026-11-17, Tyler: don't start yet)
- Fast mode: Forge's AI thinks less deeply for quicker games, at some cost to accuracy.
- Play type / aggression level per seat (Tyler's deck and every simulated player).
- Play style per deck when a deck can win several ways, e.g. mill, spellslinger, combat. Check what Forge's AI profiles (res/ai/*.ai) can steer; never write our own rules.
- Speed ideas for V2: stop early once one player is clearly winning (count it as a likely win); concede for AI seats with no outs; cap AI thinking time per decision; skip unneeded event/visual tracking during batch runs; fewer-player quick mode; reuse one Java process per worker; measure where time goes first (profile one slow game) before changing anything.

## Deck tester speed-ups (done 2026-11-18; ideas 1-4 of the V2 speed list)
Early end (likely win), concede with no outs, AI seconds per decision (Forge's AI_TIMEOUT, 2 s vs Forge's 5 s) and
batch mode, each an Advanced checkbox on /tester and a CLI flag, all on by default; rules in README "Deck tester
speed-ups" and bridge/src/mtgar/bridge/Shortcuts.java. Tests: live test speedShortcuts (scenarios/clear-lead.state:
off = turn-cap draw as before, early end = likely win, concede = real win, a commander in the command zone = no
concession), deckTesterBatch checks the new columns/counts, test-tester.sh checks the defaults and the counts line.

Measured on the box (6 games, 4-player Commander, example-mutant-menace vs 3 random precons, 2 threads, round cap 15):
| Seed | Off (old behavior) | On | Your wins off / on | Early ends | Concessions |
|---|---|---|---|---|---|
| 1 | 204 s, 1.8 games/min | 134 s, 2.7 games/min | 3 / 1 | 1 | 0 |
| 101 | 84 s, 4.3 games/min | 362 s, 1.0 games/min (one game hit the 4-min limit: 310 s) | 3 / 2 | 1 | 0 |

Summed game time: seed 1 286 -> 221 s (-23%); seed 101, leaving out game 6 (16 s off, 310 s on = time limit),
138 -> 133 s (-4%). Win rate shift: 50% -> 17% and 50% -> 33% for your deck - within 6-game noise (1 game = 17%).
Honest read: with 6 games the noise (games differ run to run even on one seed, and one slow pod dominates) is bigger
than the speed-ups. Early end fired in 1 of 6 games per run, concede never fired. Profiling one batch (JFR) showed
~0% of CPU in the bridge's own listeners and ~63% in Forge's AI, so batch mode can't save much; the big lever is
stopping slow AI pods. A third pair (seed 201) was dropped: the old-behavior run had a pod that ignored the time limit
(the game thread kept thinking after setGameOver; DeckTester's 60 s wait then threw) and a Forge card-script error
("No element named Library,Sorcery.wasCastFromYourLibrary in enum Zone").
Next: profile one slow pod; make the time limit really stop a stuck game thread; with more games, compare win rates
on/off (needs ~100 games per side to see a few-% shift).
