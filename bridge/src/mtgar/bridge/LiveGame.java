// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CompletableFuture;

import com.google.gson.JsonObject;

import forge.GuiDesktop;
import forge.deck.Deck;
import forge.game.Game;
import forge.game.GameOutcome;
import forge.game.GameRules;
import forge.game.GameState;
import forge.game.GameType;
import forge.game.Match;
import forge.game.player.Player;
import forge.game.player.RegisteredPlayer;
import forge.gui.GuiBase;
import forge.model.FModel;
import forge.player.GamePlayerUtil;
import forge.player.LobbyPlayerHuman;
import forge.util.MyRandom;
import forge.util.ThreadUtil;

/**
 * A live game: each seat is either Forge's AI or a bridge player whose every decision is sent
 * to a client over a Channel (stdin/stdout, WebSocket, or in-memory for tests).
 *
 * Command line (all flags optional):
 *   LiveGame --seat1 stdio|ws|ai --seat2 ai|ws|stdio --deck1 mono-green.dck --deck2 mono-red.dck
 *            --decks <deckDir> --seed 42 --state <scenario.state> --name1 You --name2 Opponent
 *            --host 0.0.0.0 --port 7777 --format constructed|commander --players 2|3|4 --max-turns 0
 *            (--players 4: seats 1-4, each --seatN stdio|ws|ai, --nameN, --deckN; --deck sets every seat's deck)
 * Decks are looked up in --decks first, then as a path from engine/forge/forge-gui (Forge's own
 * precons: "res/quest/commanderprecons/Mutant Menace [PIP] [2024].dck").
 * Run with working directory = engine/forge/forge-gui (Forge finds res/ there).
 */
public class LiveGame {

    /**
     * 0.3.3 (lifecycle audit): a player who also uses Forge got Forge's own settings inside Proliferate (FModel reads
     * %APPDATA%\\Forge): German prompts broke our text matching (surveil, commander tax), "load cards lazily" made card
     * lookups fail (Heroic Intervention "not found"), and the mulligan rule and hand smoothing could change the game. The
     * settings are Forge's defaults here, in memory only (never saved to their file). All of them: Forge's own "auto-pass
     * when there is nothing to do" and "decline optional triggers" settings live there too and are read by the player
     * controller ours extends; a PC without Forge always ran on the defaults.
     */
    static Void pinForgePrefs(forge.localinstance.properties.ForgePreferences p) {
        p.reset();   // forgets what was read from their file; every setting then answers its default
        return null;
    }

    /** One seat at the table. channel == null means Forge's AI plays it. */
    public record Seat(String name, String deckFile, Channel channel, Deck deck) {
        public Seat(String name, String deckFile, Channel channel) { this(name, deckFile, channel, null); }
        /** A Forge AI seat with an already loaded deck (the deck tester). */
        public static Seat ai(String name, Deck deck) { return new Seat(name, deck.getName(), null, deck); }
    }

    private static volatile boolean forgeLoaded = false;   // volatile: read by other threads without the lock

    /** True once Forge's card database is loaded (card lookups need it). */
    static boolean forgeReady() { return forgeLoaded; }

    /** R15 engine-leftovers: numbers the games' own engine threads ("Game-live-N", see play). */
    private static final java.util.concurrent.atomic.AtomicInteger GAME_THREADS = new java.util.concurrent.atomic.AtomicInteger();

    /** Load Forge's card database once per Java process. */
    public static synchronized void initForge() {
        if (forgeLoaded) return;
        System.setProperty("java.awt.headless", "true");
        GuiBase.setInterface(Platform.forgeGui(GuiDesktop::new));   // R21 arch: GuiDesktop unless a host (Android) set its own
        FModel.initialize(null, LiveGame::pinForgePrefs);   // 0.3.3: see pinForgePrefs
        forgeLoaded = true;
    }

    /**
     * Play one game to the end and return the result. Bridge seats get a final "gameOver" message.
     * scenario = optional Forge GameState lines (puzzle format) applied after mulligans.
     */
    public static JsonObject play(String deckDir, List<Seat> seats, long seed, List<String> scenario) throws Exception {
        return play(deckDir, seats, seed, scenario, GameType.Constructed);
    }

    /**
     * Same, with a format: GameType.Constructed (20 life) or GameType.Commander. For Commander, Forge's
     * own Commander rules do everything (40 life, command zone, commander tax, 21 commander damage,
     * color identity), exactly like Forge's own simulator (forge.view.SimulateMatch) sets it up.
     */
    public static JsonObject play(String deckDir, List<Seat> seats, long seed, List<String> scenario, GameType format) throws Exception {
        return play(deckDir, seats, seed, scenario, format, 0);
    }

    /**
     * Same, any number of seats (2-player duel or a free-for-all pod: Forge's own multiplayer handles turn
     * order, who you may attack, and knocking players out). maxTurns > 0 ends the game as a draw once
     * that many turns have been played (a cap for tests and demos); 0 = play to the end.
     */
    public static JsonObject play(String deckDir, List<Seat> seats, long seed, List<String> scenario, GameType format,
                                  int maxTurns) throws Exception {
        return play(deckDir, seats, seed, scenario, format, maxTurns, 0);
    }

    /**
     * Same, with a time limit (maxSeconds > 0): a game still running after that long is stopped as a draw
     * ("timedOut": true), so one stuck AI game can't stall a batch of test games.
     */
    public static JsonObject play(String deckDir, List<Seat> seats, long seed, List<String> scenario, GameType format,
                                  int maxTurns, int maxSeconds) throws Exception {
        return play(deckDir, seats, seed, scenario, format, maxTurns, maxSeconds, Shortcuts.Options.OFF);
    }

    /** Same, with the deck tester's speed-ups (early end, concede, AI time per decision; see Shortcuts). */
    public static JsonObject play(String deckDir, List<Seat> seats, long seed, List<String> scenario, GameType format,
                                  int maxTurns, int maxSeconds, Shortcuts.Options options) throws Exception {
        return play(deckDir, seats, seed, scenario, format, maxTurns, maxSeconds, options, AiStyles.Setup.NONE);
    }

    /**
     * R10 value pack: same, with game-start options (AiStyles.Setup): an AI personality per seat (Forge's res/ai
     * profiles), the starting life of every player, and whether the AI may mulligan.
     */
    public static JsonObject play(String deckDir, List<Seat> seats, long seed, List<String> scenario, GameType format,
                                  int maxTurns, int maxSeconds, Shortcuts.Options options, AiStyles.Setup setup) throws Exception {
        return play(deckDir, seats, seed, scenario, format, maxTurns, maxSeconds, options, setup, null);
    }

    /**
     * R10 formats: same, with a format/variant (Formats.Spec: Brawl, Oathbreaker, Planechase, Archenemy, Team battle).
     * spec == null or a plain Commander/Constructed spec = exactly the setup above.
     */
    public static JsonObject play(String deckDir, List<Seat> seats, long seed, List<String> scenario, GameType format,
                                  int maxTurns, int maxSeconds, Shortcuts.Options options, AiStyles.Setup setup,
                                  Formats.Spec spec) throws Exception {
        Game[] made = { null };
        try {
            return playGame(deckDir, seats, seed, scenario, format, maxTurns, maxSeconds, options, setup, spec, made);
        } finally {
            // 0.3.3 (channel review: a memory leak): maps keyed by this game whose values hold it. They were cleared only after a
            // normal end, so each timed-out, cancelled or failed game (~110 MB in a pod) stayed until the app closed.
            UndoSupport.closeJournals(made[0]);
            SandboxSupport.forget(made[0]);
            Formats.forget(made[0]);
        }
    }

    /** made: gets the game as soon as it exists (play() cleans up after it, however this ends). */
    private static JsonObject playGame(String deckDir, List<Seat> seats, long seed, List<String> scenario, GameType format,
                                       int maxTurns, int maxSeconds, Shortcuts.Options options, AiStyles.Setup setup,
                                       Formats.Spec spec, Game[] made) throws Exception {
        if (spec != null && !spec.isNew()) spec = null;   // R10 formats: the old path for plain Commander/Constructed
        if (spec != null) format = spec.baseType();
        if (setup == null) setup = AiStyles.Setup.NONE;
        initForge();
        MyRandom.setRandom(new Random(seed));

        Map<String, Decider> deciders = new HashMap<>();
        GamePause pause = new GamePause();   // R19 pause: Pause / Play; the first person's seat (the host) may pause
        List<RegisteredPlayer> players = new ArrayList<>();
        int index = 0;
        for (Seat seat : seats) {
            Deck deck = seat.deck();
            if (deck == null) {
                File f = deckFile(deckDir, seat.deckFile());
                if (f.getName().toLowerCase().endsWith(".dck")) deck = DeckImport.readDck(f);   // 0.3.3: a byte order mark, UTF-16, "[Metadata]"
                else {   // a text list (Moxfield/Arena/MTGO export, e.g. my-decks/*.txt)
                    DeckImport.Result r = DeckImport.read(f, Formats.commanderDeck(format));   // R10 formats: Brawl/Oathbreaker decks have a commander too
                    if (!r.ok()) throw new IllegalArgumentException("Could not load deck " + seat.deckFile() + ": " + r.problems());
                    deck = r.deck();
                }
            }
            if (deck == null) throw new IllegalArgumentException("Could not load deck " + seat.deckFile());
            RegisteredPlayer rp = spec != null ? Formats.registered(spec, deck, index, seats.size())   // R10 formats
                    : format == GameType.Commander ? RegisteredPlayer.forCommander(deck) : new RegisteredPlayer(deck);
            if (setup.startingLife() > 0) rp.setStartingLife(setup.startingLife());   // R10: Play setup's starting life
            if (seat.channel() == null && SandboxSupport.isDummyDeck(deck)) {   // R10 goldfish: the practice dummy (999 life, never acts)
                SandboxSupport.setupDummy(rp, seat.name(), index);
            } else if (seat.channel() == null) {
                rp.setPlayer(spec != null && spec.planechase()   // R10 formats: an AI that can roll the planar die (Formats.planarAi)
                        ? Formats.planarAi(seat.name(), index, setup.style(seat.name()), !setup.aiMulligans())
                        : setup.isDefault() ? GamePlayerUtil.createAiPlayer(seat.name(), index)
                        : AiStyles.lobbyPlayer(seat.name(), index, setup.style(seat.name()), !setup.aiMulligans()));   // R10: AI personality
            } else if (WatchMode.of(seat.channel()) != null) {
                // R18 watch: Forge's AI plays this seat (made exactly like any AI seat); its Decider only streams the game
                Decider decider = new Decider(seat.channel());
                deciders.put(seat.name(), decider);
                WatchMode.of(seat.channel()).bind(decider, seat.channel());
                forge.LobbyPlayer ai = spec != null && spec.planechase()
                        ? Formats.planarAi(seat.name(), index, setup.style(seat.name()), !setup.aiMulligans())
                        : setup.isDefault() ? GamePlayerUtil.createAiPlayer(seat.name(), index)
                        : AiStyles.lobbyPlayer(seat.name(), index, setup.style(seat.name()), !setup.aiMulligans());
                rp.setPlayer(WatchMode.lobbyPlayer(ai, decider));
            } else {
                Decider decider = new Decider(seat.channel());
                deciders.put(seat.name(), decider);
                // R15 table-polish (LO-14): settings sent while waiting apply at once ("endTurn" needs the game thread: not here)
                pause.add(decider, seat.channel());   // R19 pause
                seat.channel().onSettings(s -> {
                    pause.apply(decider, s);   // R19 pause: {"pause":true|false} (host only)
                    // 0.3.3 (a Mac player "couldn't get back out of End turn"): stopping End turn needs no game thread, and no
                    // question comes while it runs, so {"endTurn":false} applies at once (starting it still waits for a question)
                    if (s.has("endTurn") && s.get("endTurn").isJsonPrimitive() && !s.get("endTurn").getAsBoolean()) decider.stops.stopPassing();
                    JsonObject c = s.deepCopy(); c.remove("endTurn"); c.remove("pause"); decider.stops.apply(c, null);
                });
                rp.setPlayer(new BridgeLobbyPlayer(seat.name(), decider));
            }
            players.add(rp);
            index++;
        }

        GameRules rules = new GameRules(format);
        rules.setAppliedVariants(spec != null ? spec.variants() : EnumSet.of(format));   // R10 formats: + Planechase/Archenemy/2HG
        Match match = new Match(rules, players, "mtg-ar live game");
        Game game = match.createGame();
        made[0] = game;
        if (!deciders.isEmpty()) UndoSupport.openJournals(game);   // before anything registers a journal
        if (spec != null) Formats.watch(game);   // R10 formats: planar die / planeswalk / scheme log lines (before the seats)
        SandboxSupport.attach(game);   // R10 goldfish: a practice game (a dummy seat) counts damage etc.; before the seats' updates
        if (setup.houseRules()) HouseRules.attach(game);   // 2026-12-17: "Allow banned cards": log line, state.houseRules (table chip)
        if (setup.spreadAttacks() && seats.size() > 2) forge.ai.SmartAi.turnOn(game, forge.ai.SmartAi.TARGET);   // 0.3.4 (fb-0119, fb-0186): "AI attacks: Spread around", this game only
        for (Decider d : deciders.values()) game.subscribeToEvents(d);   // pushes "update" messages
        List<Decider> inOrder = new ArrayList<>(deciders.values());
        inOrder.sort(Decider.BY_SEAT);
        game.getPhaseHandler().beforePriority = () -> {
            for (Decider d : inOrder) d.leaveSubgame(game, null);   // 0.3.3 (SG-1): a subgame that broke off half-way
            Decider.takeOut(inOrder);   // 0.3.3 (J-2)
        };
        pause.bind(game);   // R19 pause
        GameWatchdog watchdog = new GameWatchdog(game, deciders.values());   // R14 engine: AI stalls / endless loops never freeze a game
        game.subscribeToEvents(watchdog);
        match.subscribeToEvents(new Subgames(inOrder, watchdog));   // 0.3.3 (SG-1)
        Watcher watcher = new Watcher(game, maxTurns);
        watcher.seats = deciders;   // 2026-12-18 final QA (8): the turn a seat conceded on
        game.subscribeToEvents(watcher);
        if (Memory.trimLki()) game.subscribeToEvents(new Memory.LkiTrim(game));   // R21 memory: phones (small heaps) only, see Memory
        // Lands/mana per turn, opening hands, draws: only the deck tester reads these (result "stats"), and its games are
        // all-AI. Round 6 (c): games with a bridge seat (the app, tests, network play) no longer run it on every event;
        // their "stats" is {} (callers already drop it). -Dmtgar.manaStats=true turns it on for every game.
        ManaWatcher mana = new ManaWatcher(game);
        boolean wantStats = deciders.isEmpty() || Boolean.getBoolean("mtgar.manaStats");
        if (wantStats) game.subscribeToEvents(mana);
        Shortcuts shortcuts = new Shortcuts(game, options);
        if (options.earlyEnd() || options.concede()) game.subscribeToEvents(shortcuts);
        if (options.aiThinkSeconds() > 0) game.AI_TIMEOUT = options.aiThinkSeconds();   // Forge's own setting (default 5 s)
        if (options.strongAi()) {   // what a normal Forge desktop match turns on (HostedMatch.startGame); match.createGame() does not
            game.AI_FLAT_MONTE_CARLO = true;
            game.AI_FLAT_MONTE_CARLO_MAX = true;
        }

        GameState state = null;
        if (scenario != null) {
            state = new GameState();
            state.parse(scenario.stream().filter(l -> !l.trim().startsWith("#")).toList());
        }
        final GameState fixedStart = state;

        long startedMs = System.currentTimeMillis();
        // Run on a Forge "Game" thread, as the real app does (Forge expects that).
        CompletableFuture<Void> done = new CompletableFuture<>();
        // R15 engine-leftovers: our own "Game-..." thread (ThreadUtil.isGameThread() goes by the name) with a 32 MB stack
        // instead of Forge's pool thread (the JVM default, 1 MB on Windows): Forge resolves nested effects and repeated
        // target prompts recursively, and an overflow ends the whole game. The stack is reserved, not committed: memory is
        // only used as deep as the game really goes. -Dmtgar.gameStackMb changes it (0 = Forge's pool thread, as before).
        Runnable gameBody = () -> {
            try {
                GoneSeat.run(game, () -> match.startGame(game, fixedStart == null ? null : () -> fixedStart.applyToGame(game)));   // 0.3.3 (E-1)
                done.complete(null);
            } catch (Throwable t) {
                done.completeExceptionally(t);
            }
        };
        long stackMb = Long.getLong("mtgar.gameStackMb", 32);
        if (stackMb <= 0) ThreadUtil.invokeInGameThread(gameBody);
        else {
            Thread gt = new Thread(null, gameBody, "Game-live-" + GAME_THREADS.incrementAndGet(), stackMb << 20);
            gt.setDaemon(true);   // like Forge's pool threads: never keeps the app alive
            watchdog.gameThread = gt;   // 0.3.3 (E-1)
            gt.start();
        }
        boolean timedOut = false;
        boolean leftBehind = false;   // 0.3.3 (E-1): the game is over, its thread still busy
        try {
        if (maxSeconds > 0) {
            try {
                done.get(maxSeconds, java.util.concurrent.TimeUnit.SECONDS);
            } catch (java.util.concurrent.TimeoutException e) {
                timedOut = true;
                game.setGameOver(forge.game.GameEndReason.Draw);   // Forge stops at its next check
                try {
                    done.get(60, java.util.concurrent.TimeUnit.SECONDS);
                } catch (java.util.concurrent.TimeoutException stuck) {
                    // R18 lab: an AI stuck in a long think or a loop never reaches that check. It used to throw here, and
                    // the deck tester counted the game as "failed" (the owner's "1 game failed"); it is a game stopped by
                    // the time limit, so it ends as a timed-out draw like the others and its thread is left behind, as
                    // the watchdog does with a stalled game (it ends at Forge's next check).
                    System.err.println("[game] still running 60 s after the time limit: abandoned as a timed-out draw");
                }
            }
        } else {
            // R14 engine: wait for the game, but stop waiting if the watchdog ended a game whose thread no longer moves
            watchdog.start();
            long overSince = 0;
            while (true) {
                try {
                    done.get(1, java.util.concurrent.TimeUnit.SECONDS);
                    break;
                } catch (java.util.concurrent.TimeoutException e) {
                    if (watchdog.abandoned()) { timedOut = true; break; }
                    // 0.3.3 (E-1): over, but the game's thread doesn't come back: nobody waits for it with the end screen
                    if (watchdog.endedBecause != null || game.getAge() != forge.game.GameStage.GameOver) continue;
                    if (overSince == 0) overSince = System.currentTimeMillis();
                    else if (System.currentTimeMillis() - overSince > 3000) {
                        System.err.println("[game] over, but its thread is still busy: the result goes out without it");
                        leftBehind = true;
                        break;
                    }
                }
            }
        }
        } catch (InterruptedException e) {
            // 0.3.3: a cancelled Test vs AI / tournament game: nobody waits for it any more, so end this one game (it used to
            // play on in the background to its natural end, slowing the PC). Forge stops at its next check.
            if (maxSeconds > 0) {   // only the tester's games have a time limit: a real game is never touched here
                watcher.cancelled = true;
                game.setGameOver(forge.game.GameEndReason.Draw);
            }
            throw e;
        } catch (java.util.concurrent.ExecutionException e) {
            // R14 engine: an internal Forge error ended the game: say so to every bridge seat (never a silent stop)
            watchdog.stop();
            Throwable cause = e.getCause() == null ? e : e.getCause();
            System.err.println("[game] the game engine failed: " + cause);
            cause.printStackTrace();
            for (Decider d : deciders.values()) {
                try {
                    if (cause instanceof StackOverflowError)   // R15 engine-leftovers: say what happened in words
                        d.note("error", "The game engine went too deep (an endless chain of nested choices or effects: a stack"
                                + " overflow) and this game had to stop. Sorry: please start a new game.");
                    else
                    d.note("error", "The game engine hit an internal error and this game had to stop (" + cause.getClass().getSimpleName()
                            + (cause.getMessage() == null ? "" : ": " + cause.getMessage()) + "). Sorry: please start a new game.");
                } catch (RuntimeException ignored) {
                    // the seat is gone
                }
            }
            throw e;
        }
        watchdog.stop();
        pause.finish();   // R19 pause: a game that ended while paused is not paused any more (every seat is told)
        if (watchdog.endedBecause != null) System.err.println("[watchdog] game ended: " + watchdog.endedBecause);
        if (!timedOut && !leftBehind) UndoSupport.release(game);   // R14 engine (perf): free the finished game's undo snapshots now
        // R21 memory: Forge's AI keeps its last decision's results in a static cache (forge.ai.AiCache, cleared only when an AI
        // next decides), and those hold this game's Players and Cards: the whole finished game (~110 MB live in a 4-player pod)
        // stayed in memory until the next game's first AI decision. Clearing it costs nothing (it is a per-decision cache).
        try { forge.ai.AiCache.clear(); } catch (RuntimeException | LinkageError ignored) { /* only memory */ }

        JsonObject result = new JsonObject();
        result.addProperty("type", "gameOver");
        GameOutcome outcome = game.getOutcome();
        // Stopped by the turn cap: nobody won (Forge would count every player still in as a "winner").
        boolean draw = outcome == null || outcome.isDraw() || watcher.capReached || timedOut
                || watchdog.endedBecause != null   // R14 engine: stopped by the watchdog (endless loop / AI stall) = a draw
                || deciders.values().stream().anyMatch(d -> d.watch != null && d.watch.leaving);   // R18 watch: the viewer left
        boolean early = shortcuts.likelyWinner != null;   // stopped early by the deck tester's rule: not a real win
        // 0.3.3 (D210: "Alice won on turn 5" about a game you had left): stopped while others played on. Forge ends it as its
        // "Draw" and marks everyone still in as a winner, so nobody has won (not a draw either: you were out)
        boolean left = !draw && !early && outcome.getWinCondition() == forge.game.GameEndReason.Draw;
        result.addProperty("winner", draw || early || left ? null : outcome.getWinningLobbyPlayer().getName());
        if (early) {
            draw = false;
            result.addProperty("likelyWinner", shortcuts.likelyWinner);
            result.addProperty("endedEarly", true);
        }
        result.addProperty("draw", draw);
        if (!shortcuts.conceded.isEmpty()) {
            com.google.gson.JsonArray c = new com.google.gson.JsonArray();
            shortcuts.conceded.forEach(c::add);
            result.add("conceded", c);   // players who conceded by the "no outs" rule
        }
        // 0.3.3: everyone left died at the same moment (you and the last opponent in one Earthquake): a draw for them
        // (rule 104.4a), a loss for whoever was out before
        if (outcome != null && outcome.getWinCondition() == forge.game.GameEndReason.Draw && watchdog.endedBecause == null
                && !watcher.capReached && !timedOut) watcher.markDrew();
        if (draw) {
            String why = drawReason(watchdog.endedBecause, watcher);
            if (why != null) result.addProperty("drawReason", why);
        } else if (outcome != null && !early) {
            for (Player p : game.getRegisteredPlayers()) {   // won by a card (Thassa's Oracle): the end screen names it
                if (p.getOutcome() != null && p.getOutcome().hasWon() && p.getOutcome().altWinSourceName != null) {
                    result.addProperty("wonBy", p.getOutcome().altWinSourceName);
                    break;
                }
            }
        }
        com.google.gson.JsonArray survivors = new com.google.gson.JsonArray();
        for (Player p : game.getRegisteredPlayers()) if (!p.hasLost()) survivors.add(p.getName());
        result.add("survivors", survivors);
        result.addProperty("turns", game.getPhaseHandler().getTurn());
        result.addProperty("turnCapReached", watcher.capReached);
        result.add("eliminated", watcher.eliminated);   // [{"player","reason","how","turn"}] in order
        if (timedOut) result.addProperty("timedOut", true);
        if (watchdog.endedBecause != null) result.addProperty("stoppedBy", watchdog.endedBecause);   // R14 engine
        if (watchdog.stuck) result.addProperty("stuck", true);   // 0.3.3 (E-1): stopped because of a player who left: no draw for the others
        result.add("cast", watcher.cast);               // {"player":["Sol Ring",...]} spells each player cast
        result.add("stats", mana.stats);                // {"player":{openingHand, turns[], drawn[], commanderCast}}
        // QA R2-5: counters kept on the server, so a client that reloaded or rejoined still shows the right numbers.
        // {"You":{"turns":22,"decisions":130,"autoPassed":444},"Alice":{"turns":21}} (decisions/autoPassed: bridge seats)
        result.addProperty("durationMs", System.currentTimeMillis() - startedMs);
        JsonObject playerStats = new JsonObject();
        for (Player p : game.getRegisteredPlayers()) {
            JsonObject ps = new JsonObject();
            ps.addProperty("turns", watcher.turnsTaken.getOrDefault(p.getName(), 0));
            Decider d = deciders.get(p.getName());
            if (d != null) {
                ps.addProperty("decisions", d.decisionsAsked);
                ps.addProperty("autoPassed", d.autoPassCount);
            }
            playerStats.add(p.getName(), ps);
        }
        result.add("playerStats", playerStats);
        Formats.decorateResult(result, game, spec);   // R10 formats: "format", "winners" (teams win together), "startingLife"
        if (HouseRules.isOn(game)) result.addProperty("houseRules", true);   // 2026-12-17: records / test results are tagged
        SandboxSupport.finish(game, result);   // R10 goldfish: "practice" summary, "practiceReset" (practice games only)
        SandboxSupport.forget(game);   // R14 engine (leak): weak-keyed maps whose values hold the game never cleared by themselves
        Formats.forget(game);
        for (Map.Entry<String, Decider> e : deciders.entrySet()) {
            JsonObject msg = result.deepCopy();
            msg.remove("stats");   // only the deck tester uses these
            Player p = e.getValue().player();
            try { if (p != null) msg.add("state", ViewJson.view(game, p)); }
            catch (RuntimeException x) { System.err.println("[game] the result goes out without the board: " + x); }   // 0.3.3 (E-1): an effect broke off half-way, or still runs
            if (msg.has("houseRules") && msg.get("state") != null && msg.get("state").isJsonObject()) msg.getAsJsonObject("state").addProperty("houseRules", true);   // 2026-12-17: the chip stays on the final board
            e.getValue().finish(msg, leftBehind || timedOut);
        }
        HouseRules.forget(game);   // 2026-12-17
        return result;
    }

    /** Where Forge keeps the official Commander precon decklists (relative to engine/forge/forge-gui). */
    public static final String PRECONS = Platform.forgeRes("quest/commanderprecons");   // R21 android: "res/..." unless a host sets proliferate.forgeAssets

    /**
     * Find a deck: first in our deck folder (engine/decks), then as a file path from Forge's folder,
     * then by precon name: "Mutant Menace" finds "res/quest/commanderprecons/Mutant Menace [PIP] [2024].dck".
     */
    static File deckFile(String deckDir, String name) {
        File ours = new File(deckDir, name);
        if (ours.exists()) return ours;
        if (new File(name).exists()) return new File(name);
        return precon(name);
    }

    /** 0.3.3 (SG-1): Shahrazad and the like. Forge plays a subgame inside the spell and tells the match when it begins and ends. */
    static final class Subgames {
        private final List<Decider> seats;
        private final GameWatchdog watchdog;

        Subgames(List<Decider> seats, GameWatchdog watchdog) { this.seats = seats; this.watchdog = watchdog; }

        @com.google.common.eventbus.Subscribe
        public void began(forge.game.event.GameEventSubgameStart e) {
            Game sub = e.subgame();
            List<Decider> here = seats.stream().filter(d -> d.game() == sub).toList();   // the others are out of the main game, or only watch
            sub.getPhaseHandler().beforePriority = () -> {
                for (Game g = sub.getMaingame(); g != null; g = g.getMaingame()) {
                    if (g.getAge() == forge.game.GameStage.GameOver) sub.setGameOver(forge.game.GameEndReason.Draw);   // nobody waits for it any more
                }
                for (Decider d : here) d.leaveSubgame(sub, null);
                Decider.takeOut(here);
            };
            sub.subscribeToEvents(watchdog.new InSubgame());
            for (Decider d : here) {
                sub.subscribeToEvents(d.new SubgameUndo(sub));
                d.note("info", e.message());
            }
        }

        @com.google.common.eventbus.Subscribe
        public void ended(forge.game.event.GameEventSubgameEnd e) {
            String text = words(e.maingame().getPlayers().stream().map(Player::getName).toList(), e.message());
            for (Decider d : seats) d.leaveSubgame(e.maingame(), text);
        }

        /** "Subgame ended. Rival wins. You loses." -> "... You lose.": Forge's sentence built again from the names; unknown or not clear = as it is. */
        static String words(List<String> names, String text) {
            String better = null;
            for (int won = 1; won < 1 << Math.min(names.size(), 10); won++) {
                List<String> win = new ArrayList<>(), lose = new ArrayList<>();
                for (int i = 0; i < names.size(); i++) ((won >> i & 1) == 1 ? win : lose).add(names.get(i));
                if (!text.equals("Subgame ended. " + String.join(", ", win) + " wins. " + String.join(", ", lose) + " loses.")) continue;
                if (better != null) return text;   // names with commas: it could be read in two ways
                better = "Subgame ended. " + side(win, "win", "wins") + (lose.isEmpty() ? "" : " " + side(lose, "lose", "loses"));
            }
            return better == null ? text : better;
        }

        private static String side(List<String> who, String many, String one) {
            if (who.remove("You")) who.add(0, "You");
            int last = who.size() - 1;
            return (last == 0 ? who.get(0) : String.join(", ", who.subList(0, last)) + " and " + who.get(last)) + " " + (last > 0 || who.get(0).equals("You") ? many : one) + ".";
        }
    }

    /** Watches the game: records who gets knocked out (and why, and when), and applies the turn cap. */
    public static class Watcher {
        private final Game game;
        private final int maxTurns;
        final com.google.gson.JsonArray eliminated = new com.google.gson.JsonArray();
        private final java.util.Set<String> seen = new java.util.HashSet<>();
        boolean capReached = false;
        volatile boolean cancelled = false;   // 0.3.3: see play(): a cancel during the mulligans is applied when turn 1 begins
        final Map<String, Integer> turnsTaken = new java.util.concurrent.ConcurrentHashMap<>();   // turns each player began
        final JsonObject cast = new JsonObject();   // player -> names of spells they cast (for per-card stats)
        // the last life each player lost: {turn, combat damage?} - to tell combat deaths from other life loss
        private final Map<String, int[]> lastDamage = new HashMap<>();
        // 0.3.3: players dealt damage whose loss of life is still to come (Forge reports the damage first, then the life)
        // 0.3.3 (D217): player -> the damaged players of their team whose loss is still to come (Team battle: one shared life
        // total, so damage to either head is a loss of life for both, and each head hit is a loss of its own)
        private final Map<String, java.util.Set<String>> damaged = new HashMap<>();
        private int lastOutFrom = 0;    // 0.3.3: where in "eliminated" the players who went out last (together) start
        private String drawCard = null; // 0.3.3: the card that made the game a draw (Divine Intervention)
        private boolean enginesDraw = false, stackFull = false;   // 0.3.3: Forge itself called a draw (an endless loop, a huge stack)
        Map<String, Decider> seats = Map.of();   // 2026-12-18 final QA (8): bridge seats by player name

        Watcher(Game game, int maxTurns) {
            // 0.3.3 (undo audit #6): a spell cast and undone is not listed (its recast is)
            UndoSupport.journal(game, new UndoSupport.Journal() {
                public Object save() { synchronized (cast) { return cast.deepCopy(); } }
                public void restore(Object saved) {
                    synchronized (cast) {
                        for (String k : new java.util.ArrayList<>(cast.keySet())) cast.remove(k);
                        for (var e : ((com.google.gson.JsonObject) saved).entrySet()) cast.add(e.getKey(), e.getValue().deepCopy());
                    }
                }
            });
            this.game = game;
            this.maxTurns = maxTurns;
        }

        /** The loss of life just reported belongs to damage dealt before it (each damaged player of the team counts once). */
        private boolean damageLoss(String who) {
            java.util.Set<String> of = damaged.get(who);
            if (of == null || of.isEmpty()) return false;
            of.remove(of.iterator().next());
            return true;
        }

        /**
         * 0.3.3 (D218: "you lost by drawing from an empty library" when the ally's library ran out): in a Team battle a player
         * who loses takes the team along (CR 810.8a) and Forge copies the reason. The team mate it was really about, or null:
         * they ran out of cards and you didn't, or they conceded and you didn't.
         */
        private String teammateLost(Player p, String how) {
            if (!"decked".equals(how) && !"conceded".equals(how)) return null;
            for (Player mate : game.getRegisteredPlayers()) {
                if (mate == p || !mate.sharesTeamWith(p)) continue;
                if ("decked".equals(how)) {
                    if (!p.getCardsIn(forge.game.zone.ZoneType.Library).isEmpty() && mate.getCardsIn(forge.game.zone.ZoneType.Library).isEmpty()) return mate.getName();
                } else {
                    Decider mine = seats.get(p.getName()), theirs = seats.get(mate.getName());
                    if (mine != null && mine.concededTurn() == 0 && theirs != null && theirs.concededTurn() > 0) return mate.getName();
                }
            }
            return null;
        }

        private String how(Player p) {
            return howLost(p, lastDamage.get(p.getName()), game.getPhaseHandler().getTurn());
        }

        @com.google.common.eventbus.Subscribe
        public void onGameEvent(forge.game.event.GameEvent event) {
            int out = eliminated.size();
            for (Player p : game.getRegisteredPlayers()) {
                if (p.hasLost() && seen.add(p.getName())) {
                    if ("IntentionalDraw".equals(ViewJson.lossReason(p))) {   // 0.3.3: a draw called for the whole table: nobody was knocked out
                        noteEnginesDraw();
                        continue;
                    }
                    JsonObject e = new JsonObject();
                    e.addProperty("player", p.getName());
                    e.addProperty("reason", ViewJson.lossReason(p));
                    String how = how(p);
                    e.addProperty("how", how);
                    String mate = teammateLost(p, how);
                    if (mate != null) e.addProperty("teammate", mate);
                    // 2026-12-18 final QA (8): a concession made in another player's turn is applied by Forge later
                    // (the conceding player's next turn): file it under the turn it was made on
                    Decider d = seats.get(p.getName());
                    int turn = game.getPhaseHandler().getTurn();
                    if ("conceded".equals(how) && d != null && d.concededTurn() > 0) turn = d.concededTurn();
                    e.addProperty("turn", turn);
                    eliminated.add(e);
                    lastOutFrom = out;
                }
            }
            if (event instanceof forge.game.event.GameEventTurnBegan tb && tb.turnOwner() != null) {
                turnsTaken.merge(tb.turnOwner().getName(), 1, Integer::sum);
            }
            if (event instanceof forge.game.event.GameEventPlayerDamaged d && d.amount() > 0) {
                for (Player p : game.getRegisteredPlayers()) {
                    if (p.getId() != d.target().getId() && !p.sharesTeamWith(game.getPlayer(d.target()))) continue;
                    lastDamage.put(p.getName(), new int[] {game.getPhaseHandler().getTurn(), d.combat() ? 1 : 0});
                    if (!d.infect()) damaged.computeIfAbsent(p.getName(), k -> new java.util.LinkedHashSet<>()).add(d.target().getName());
                }
            }
            // 0.3.3: life lost without damage (Gray Merchant's drain after combat) was still called "combat damage"
            if (event instanceof forge.game.event.GameEventPlayerLivesChanged lc && lc.newLives() < lc.oldLives()
                    && !damageLoss(lc.player().getName())) {
                lastDamage.put(lc.player().getName(), new int[] {game.getPhaseHandler().getTurn(), 0});
            }
            if (event instanceof forge.game.event.GameEventSpellResolved || event instanceof forge.game.event.GameEventTurnPhase) damaged.clear();
            if (event instanceof forge.game.event.GameEventSpellAbilityCast c && c.sa().isSpell()
                    && c.si() != null && c.si().getActivatingPlayer() != null && c.sa().getHostCard() != null) {
                String who = c.si().getActivatingPlayer().getName();
                if (!cast.has(who)) cast.add(who, new com.google.gson.JsonArray());
                cast.getAsJsonArray(who).add(c.sa().getHostCard().getName());
            }
            if (cancelled && event instanceof forge.game.event.GameEventTurnBegan && !game.isGameOver()) {
                game.setGameOver(forge.game.GameEndReason.Draw);
            }
            if (maxTurns > 0 && event instanceof forge.game.event.GameEventTurnBegan t && t.turnNumber() > maxTurns
                    && !game.isGameOver()) {
                capReached = true;
                game.setGameOver(forge.game.GameEndReason.Draw);   // same way Forge's simulator stops a long game
            }
        }

        /** 0.3.3: Forge ended the game as a draw for everyone (rule 104.4b, or a card): find out which, while it still shows. */
        private void noteEnginesDraw() {
            if (enginesDraw) return;
            enginesDraw = true;
            stackFull = game.getStack().size() > 999;   // MagicStack.stackLimit
            for (forge.game.spellability.SpellAbility sa = game.getStack().getResolvingAbility(); sa != null; sa = sa.getSubAbility()) {
                if (sa.getApi() == forge.game.ability.ApiType.GameDrawn && sa.getHostCard() != null) drawCard = sa.getHostCard().getName();
            }
        }

        /** 0.3.3: the players who went out last went out together and nobody was left: "drew" (not those who conceded). */
        void markDrew() {
            if (enginesDraw) return;
            for (Player p : game.getRegisteredPlayers()) if (!p.hasLost()) return;
            for (int i = lastOutFrom; i < eliminated.size(); i++) {
                JsonObject e = eliminated.get(i).getAsJsonObject();
                if (!"Conceded".equals(e.get("reason").getAsString())) e.addProperty("drew", true);
            }
        }

        boolean someoneDrew() {
            for (com.google.gson.JsonElement e : eliminated) if (e.getAsJsonObject().has("drew")) return true;
            return false;
        }
    }

    /** 0.3.3: why a game was a draw, in a plain sentence for the end screen and the records; null = nothing more to say. */
    static String drawReason(String stoppedBecause, Watcher w) {
        if (stoppedBecause != null) return stoppedBecause + ".";
        if (w.drawCard != null) return w.drawCard + " made the game a draw.";
        if (w.stackFull) return "More than 1,000 spells and abilities were waiting on the stack, so the game was ended as a draw.";
        if (w.enginesDraw) return "An endless loop that no player can stop: by the rules, the game is a draw.";
        if (w.someoneDrew()) return "Everyone still in the game lost at the same moment.";
        return null;
    }

    /**
     * How a player lost, in plain words: "combat damage", "noncombat damage or life loss", "commander damage",
     * "poison", "decked", "conceded", the card that did it ("Thassa's Oracle"), or Forge's reason. Forge only says "life
     * reached zero"; we call it combat when the last life they lost was to combat damage in that same turn.
     */
    static String howLost(Player p, int[] lastDamage, int turn) {
        String r = ViewJson.lossReason(p);
        if (r == null) return null;
        return switch (r) {
            case "LifeReachedZero" -> lastDamage != null && lastDamage[0] == turn && lastDamage[1] == 1
                    ? "combat damage" : "noncombat damage or life loss";
            case "CommanderDamage" -> "commander damage";
            case "Poisoned" -> "poison";
            case "Milled" -> "decked";
            case "OpponentWon", "SpellEffect" -> p.getOutcome().loseConditionSpell == null || p.getOutcome().loseConditionSpell.isBlank()
                    ? "alternate win / card effect" : p.getOutcome().loseConditionSpell;   // 0.3.3: the card's name
            case "Conceded" -> "conceded";
            default -> r;
        };
    }

    /** All precon names Forge ships, sorted (file names without ".dck"). */
    public static List<String> preconNames() {
        List<String> names = new ArrayList<>();
        File[] files = new File(PRECONS).listFiles((dir, f) -> f.endsWith(".dck"));
        if (files != null) for (File f : files) names.add(f.getName().substring(0, f.getName().length() - 4));
        names.sort(String.CASE_INSENSITIVE_ORDER);
        return names;
    }

    /** The precon whose name matches: exact, then "name [SET]...", then any name containing it (must be just one). */
    public static File precon(String name) {
        String want = name.toLowerCase().replace(".dck", "");
        List<String> all = preconNames();
        List<String> found = new ArrayList<>();
        for (String n : all) if (n.equalsIgnoreCase(want)) found.add(n);
        if (found.isEmpty()) for (String n : all) if (n.toLowerCase().startsWith(want + " [")) found.add(n);
        if (found.isEmpty()) for (String n : all) if (n.toLowerCase().contains(want)) found.add(n);
        if (found.size() != 1) {
            throw new IllegalArgumentException(found.isEmpty() ? "No deck or precon called \"" + name + "\" (see --list-decks)"
                    : "\"" + name + "\" matches several precons, be more specific: " + found);
        }
        return new File(PRECONS, found.get(0) + ".dck");
    }

    /** The lobby (pre-game) side of a bridge player: creates the in-game player with our controller. */
    static class BridgeLobbyPlayer extends LobbyPlayerHuman {
        private final Decider decider;

        BridgeLobbyPlayer(String name, Decider decider) {
            super(name);
            this.decider = decider;
        }

        @Override
        public Player createIngamePlayer(Game game, int id) {
            decider.enterSubgame(game);   // 0.3.3 (SG-1)
            Player player = new Player(getName(), game, id);
            BridgeController controller = new BridgeController(game, player, this, decider);
            controller.setGui(HeadlessGui.create(controller, decider));
            player.setFirstController(controller);
            decider.attach(game, player, controller::concede);
            return player;
        }

        /** R15 boards-c: a player this seat controls for a turn (Mindslaver...) is asked through this seat as bridge decisions. */
        @Override
        public forge.game.player.PlayerController createMindSlaveController(Player master, Player slave) {
            if (master.getController() instanceof BridgeController bc) return new BridgeController(slave, this, bc);
            return super.createMindSlaveController(master, slave);
        }
    }

    // ------------------------------------------------------------------ command line

    /**
     * Between games: tell the host how to start the next one and wait for {"type":"newGame"}. It may carry
     * new decks, one per seat in seat order: {"type":"newGame","decks":["Mutant Menace","The Fantastic Four"]}.
     * Returns the seats for the next game, or null if the host is gone for good (stdin closed).
     */
    static List<Seat> waitForNewGame(Channel host, List<Seat> seats, String deckDir) {
        JsonObject hint = new JsonObject();
        hint.addProperty("type", "waiting");
        hint.addProperty("text", "Send {\"type\":\"newGame\"} to play again (optional \"decks\":[one per seat])");
        host.send(hint);
        while (true) {
            JsonObject m = host.receive();
            if (m == null) {
                if (host instanceof StdioChannel) return null;   // stdin closed: nobody can ask anymore
                continue;   // a remote host that left can rejoin with its token later; the server keeps running
            }
            if (m.has("type") && "lookup".equals(m.get("type").getAsString())) {   // stdio clients can look up cards here too
                host.send(CardLookup.answer(m));
                continue;
            }
            if (!m.has("type") || !"newGame".equals(m.get("type").getAsString())) continue;
            List<Seat> next = new ArrayList<>();
            try {
                for (int i = 0; i < seats.size(); i++) {
                    Seat s = seats.get(i);
                    String deck = m.has("decks") && i < m.getAsJsonArray("decks").size()
                            ? m.getAsJsonArray("decks").get(i).getAsString() : s.deckFile();
                    deckFile(deckDir, deck);   // check it now (unknown/ambiguous names -> error, keep waiting)
                    next.add(new Seat(s.name(), deck, s.channel()));
                }
            } catch (RuntimeException e) {
                JsonObject err = new JsonObject();
                err.addProperty("type", "error");
                err.addProperty("error", e.getMessage());
                host.send(err);
                continue;
            }
            return next;
        }
    }

    /** window.bat: open the desktop test window in the default browser (if this computer has a desktop). */
    static void openWindow(String port) {
        openUrl("http://localhost:" + port + "/window");
    }

    /** Open a page in the default browser (if this computer has a desktop). */
    static void openUrl(String url) {
        try {
            if (java.awt.Desktop.isDesktopSupported() && java.awt.Desktop.getDesktop().isSupported(java.awt.Desktop.Action.BROWSE)) {
                java.awt.Desktop.getDesktop().browse(java.net.URI.create(url));
                return;
            }
        } catch (Exception | Error e) {
            // no browser/desktop available: fall through to the message below
        }
        System.err.println("Open " + url + " in your browser.");
    }

    public static void main(String[] args) throws Exception {
        if (List.of(args).contains("--list-decks")) {   // print the precon names you can use with --deckN
            for (String n : preconNames()) System.out.println(n);
            System.out.println(preconNames().size() + " Commander precons (use e.g. --deck1 \"Mutant Menace\")");
            System.exit(0);
        }
        Map<String, String> opt = new HashMap<>();
        for (int i = 0; i + 1 < args.length; i += 2) {
            if (!args[i].startsWith("--")) throw new IllegalArgumentException("Expected --flag value, got " + args[i]);
            opt.put(args[i].substring(2), args[i + 1]);
        }
        String deckDir = opt.getOrDefault("decks", "../../decks");
        long seed = Long.parseLong(opt.getOrDefault("seed", "42"));
        List<String> scenario = opt.containsKey("state") ? Files.readAllLines(Path.of(opt.get("state"))) : null;

        int players = Integer.parseInt(opt.getOrDefault("players", "2"));   // 2 = duel, 3-4 = free-for-all pod
        StdioChannel stdio = null;
        WebSocketServer server = null;
        List<Seat> seats = new ArrayList<>();
        for (int s = 1; s <= players; s++) {
            String kind = opt.getOrDefault("seat" + s, s == 1 ? "stdio" : "ai");
            String defaultName = players == 2 ? (s == 1 ? "You" : "Opponent") : (s == 1 ? "You" : "Player " + s);
            String name = opt.getOrDefault("name" + s, defaultName);
            String deck = opt.getOrDefault("deck" + s, opt.getOrDefault("deck", s == 1 ? "mono-green.dck" : "mono-red.dck"));
            Channel ch = null;
            if (kind.equals("stdio")) {
                if (stdio != null) throw new IllegalArgumentException("only one seat can use stdio");
                stdio = new StdioChannel();
                ch = stdio;
            } else if (kind.equals("ws")) {
                if (server == null) {
                    server = new WebSocketServer(opt.getOrDefault("host", "0.0.0.0"),
                            Integer.parseInt(opt.getOrDefault("port", "7777")));
                    // A remote seat that drops may rejoin within this many seconds; after that it concedes.
                    server.setGraceSeconds(Long.parseLong(opt.getOrDefault("grace-seconds", "300")));
                    // The desktop test window page (bridge/web/window.html); paths are relative to Forge's folder.
                    java.nio.file.Path page = Path.of(opt.getOrDefault("page", "../../../bridge/web/window.html"));
                    if (Files.exists(page)) server.setPage(page);
                    // Card images Forge or NeoForge already downloaded (served at /pic for the /play client)
                    String pics = opt.getOrDefault("pics", System.getenv("LOCALAPPDATA") + "/Forge/Cache/pics/cards;"
                            + System.getProperty("user.home") + "/Desktop/NeoForge/datos/cache/pics/cards");
                    for (String dir : pics.split(";")) {
                        if (!dir.isBlank()) server.addPicDir(Path.of(dir).toAbsolutePath().normalize());
                    }
                }
                ch = server.seat(s, name);   // each remote seat gets its own connection and its own view
            } else if (!kind.equals("ai")) {
                throw new IllegalArgumentException("--seat" + s + " must be stdio, ws or ai");
            }
            seats.add(new Seat(name, deck, ch));
        }
        // Load Forge's cards in the background right away, while players are still connecting.
        Thread loader = new Thread(LiveGame::initForge, "load-forge");
        loader.start();
        if (server != null) {
            server.start();
            if (Boolean.parseBoolean(opt.getOrDefault("open-window", "false"))) openWindow(opt.getOrDefault("port", "7777"));
            System.err.println("Waiting for players to connect...");
            server.awaitAllSeats();
        }
        initForge();   // waits for the loader (Forge classes like GameType need Forge's language files)
        GameType format = opt.getOrDefault("format", "constructed").equalsIgnoreCase("commander")
                ? GameType.Commander : GameType.Constructed;
        int maxTurns = Integer.parseInt(opt.getOrDefault("max-turns", "0"));
        // Rematch: a server with remote seats keeps running after a game; the first bridge seat (the "host")
        // starts the next one with {"type":"newGame"} (cards are already loaded, so it starts in about a second).
        boolean rematch = Boolean.parseBoolean(opt.getOrDefault("rematch", server != null ? "true" : "false"));
        Channel host = null;
        for (Seat seat : seats) if (seat.channel() != null && host == null) host = seat.channel();
        for (int game = 1; ; game++) {
            JsonObject result = play(deckDir, seats, seed + game - 1, scenario, format, maxTurns);
            JsonObject shown = result.deepCopy();
            shown.remove("stats");   // the deck tester's long per-turn numbers
            System.err.println("Game " + game + " over: " + shown);
            if (!rematch || host == null) break;
            seats = waitForNewGame(host, seats, deckDir);
            if (seats == null) break;
            System.err.println("Starting game " + (game + 1));
        }
        if (server != null) server.stop();
        System.exit(0);
    }
}
