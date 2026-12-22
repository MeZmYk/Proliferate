// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import forge.deck.Deck;
import forge.deck.io.DeckSerializer;
import forge.game.GameType;
import forge.item.PaperCard;

/**
 * Deck tester: run many Forge AI-vs-AI games with your deck and see how it did. Forge's own AI plays every
 * seat and Forge decides every rule; we only pick the decks, run the games and count.
 *
 * Deck "specs" (what goes in a seat):
 *   a file path ("my-decks/elves.txt", a .dck or a text list), a file name in the my-decks folder ("elves.txt"),
 *   a precon name ("Mutant Menace" or "precon:Mutant Menace"),
 *   "random" (a random Commander precon, picked again for every game) or "random:UG" (only precons whose
 *   commander's colors include U and G).
 *
 * CLI: DeckTester --deck elves.txt [--opponents 3] [--opp1 "The Fantastic Four"] [--opp2 random:R] [--games 20]
 *                 [--format commander|constructed] [--max-rounds 25] [--seed 1] [--threads 2] [--max-minutes 20]
 *                 [--early-end true] [--concede true] [--ai-think-seconds 2] [--strong-ai false] [--batch true] [--forge-log file]
 *                 [--my-decks dir] [--results dir]
 */
public final class DeckTester {

    /** Everything a test run needs. seats.get(0) is your deck; the others are the opponents. */
    public static class Config {
        public List<String> seats = new ArrayList<>();
        public int games = 10;
        public boolean commander = true;
        public int maxRounds = 25;     // stop a game as a draw after each player had this many turns (0 = no cap)
        // Per game; a game still running is stopped as a draw. Measured on the box: one slow 4-player game took
        // 14.5 minutes even alone, so 20 minutes.
        public int maxSeconds = 1200;
        public long seed = 1;
        // Games at the same time. Measured on the box (8 CPUs, same 8 Mutant Menace pods): 2 threads 118 s, all games
        // 13-51 s; 4 threads 836 s, two games over 10 minutes. So 2.
        public int threads = 2;
        public String myDecks = "my-decks";
        public String results = "results";
        // Speed-ups (see Shortcuts and README "Deck tester speed"): stop clearly decided games early (a "likely win",
        // counted separately), let a player with no outs concede, cap Forge's AI time per decision (Forge's default
        // is 5 s), and keep Forge's console chatter out of the way (quiet; forgeLog = a file to keep it in instead).
        public boolean earlyEnd = true, concede = true, quiet = true;
        // Forge's lookahead AI (as in a normal desktop match): plays better, games take longer. See README "Deck tester".
        public boolean strongAi = false;
        public int aiThinkSeconds = 2;
        public String forgeLog;
        /** Decks pasted on the /tester page: spec "pasted:1" -> deck. */
        public final Map<String, Deck> inline = new HashMap<>();
        /**
         * 2026-12-17: a Test vs AI run with the "Allow banned cards" house rule (seat 1's deck may hold banned cards).
         * Its summary says "houseRules":true and its games are not stored as the deck's measured games (CurveStats).
         */
        public boolean houseRules = false;
        /** 0.3.2: the screen that started the run ("test", "curve", "optimize"), saved in summary.json for Past runs */
        public String source;
        /** 0.3.3 (checklist B-107): a game the engine failed on is played once more with another seed (tournaments: every deck
         *  of the pod would be a result short). Test vs AI leaves it out and says so. */
        public boolean replayFailed = false;
    }

    /** Live progress, read by the /tester page. */
    public static class Progress {
        public volatile int done, total;
        public volatile int replayed;       // 0.3.3: games that failed and were then played with another seed
        public volatile String savedDir;    // 0.3.3: the folder that holds the games so far (saveSoFar), until the report is written
        public volatile long startedMs;
        public volatile String status = "idle", error, resultsDir;
        /** R18 lab: which screen started the run ("test" = Test vs AI, "curve" = Real curve, "optimize"); null = unknown. */
        public volatile String source;
        public volatile JsonObject summary;
        /** Set by a cancel (QA #26): games not started yet are skipped, running ones are interrupted. */
        public volatile boolean cancelled;
        volatile List<Future<?>> futures;

        /** Cancel the run: queued games never start, running ones are interrupted; run() returns soon after. */
        public void cancel() {
            cancelled = true;
            List<Future<?>> fs = futures;
            if (fs != null) for (Future<?> f : List.copyOf(fs)) f.cancel(true);
        }
    }

    /** Tests only, null in the app: told when a game starts and ends, and each turn (Shortcuts), so a test on a slow machine can
     *  say where its time went. Called on the thread that plays the game. */
    static volatile java.util.function.Consumer<String> testLog;

    private static void tell(java.util.function.Supplier<String> what) {
        java.util.function.Consumer<String> log = testLog;
        if (log != null) log.accept(what.get());
    }

    private final Config cfg;
    private final Progress progress;
    private final Map<String, Deck> loaded = new HashMap<>();   // spec -> deck (files and precons load once)

    public DeckTester(Config cfg, Progress progress) {
        this.cfg = cfg;
        this.progress = progress == null ? new Progress() : progress;
    }

    // ------------------------------------------------------------------ decks

    /** All precon names with their commanders' color identity, e.g. "Mutant Menace" -> "UBG". Loaded once. */
    private static Map<String, String> preconColors;

    static synchronized Map<String, String> preconColors() {
        if (preconColors != null) return preconColors;
        LiveGame.initForge();
        Map<String, String> m = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (String name : LiveGame.preconNames()) {
            Deck d = DeckSerializer.fromFile(new File(LiveGame.PRECONS, name + ".dck"));
            if (d == null) continue;
            StringBuilder colors = new StringBuilder();
            for (String c : List.of("W", "U", "B", "R", "G")) {
                for (PaperCard cmd : d.getCommanders()) {
                    if (cmd.getRules().getColorIdentity().hasAnyColor(forge.card.MagicColor.fromName(c))) {
                        colors.append(c);
                        break;
                    }
                }
            }
            m.put(name, colors.toString());
        }
        preconColors = m;
        return m;
    }

    /** Precons whose commander colors include every letter in colors ("" = all). */
    static List<String> preconsWith(String colors) {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, String> e : preconColors().entrySet()) {
            boolean all = true;
            for (char ch : colors.toUpperCase().toCharArray()) if (e.getValue().indexOf(ch) < 0) all = false;
            if (all) out.add(e.getKey());
        }
        return out;
    }

    /**
     * 0.3.3: only "random" and "random:<colors>" mean a random precon. A deck of yours called "Random Goblins.txt" used to
     * be swapped for a random precon without a word (every check read "starts with random"). A file name cannot hold a ':'.
     */
    static boolean isRandom(String spec) {
        String s = spec == null ? "" : spec.trim();
        return s.equalsIgnoreCase("random") || s.regionMatches(true, 0, "random:", 0, 7);
    }

    /** Turn a spec into a deck. random specs pick with the given Random. Throws with a clear message on problems. */
    Deck resolve(String spec, Random random) {
        return resolve(spec, random, null);
    }

    /** Same; a random spec never picks the precon named notThis (the deck under test), unless it is the only one with the colors. */
    Deck resolve(String spec, Random random, String notThis) {
        String s = spec.trim();
        if (isRandom(s)) {
            String colors = s.contains(":") ? s.substring(s.indexOf(':') + 1).trim() : "";
            List<String> pool = randomPool(colors, notThis);
            if (pool.isEmpty()) throw new IllegalArgumentException("no precon has the colors " + colors);
            return resolve("precon:" + pool.get(random.nextInt(pool.size())), random);
        }
        if (cfg.inline.containsKey(s)) return cfg.inline.get(s);
        synchronized (loaded) {
            Deck cached = loaded.get(s);
            if (cached != null) return cached;
            Deck deck;
            File file = s.startsWith("precon:") ? null : findFile(s);
            if (file != null) {
                DeckImport.Result r = DeckImport.read(file, cfg.commander);
                if (!r.ok()) throw new IllegalArgumentException(file.getName() + ": " + String.join("; ", r.problems()));
                deck = r.deck();
            } else {
                File precon = LiveGame.precon(s.replaceFirst("^precon:", ""));   // exact/unique name, or a clear error
                deck = DeckSerializer.fromFile(precon);
                deck.setName(precon.getName().replaceFirst("\\.dck$", ""));
            }
            loaded.put(s, deck);
            return deck;
        }
    }

    /** 2026-12-19: the precons a random opponent picks from: those with the colors, minus the deck under test (a 200-game
     *  run of a precon met itself in 7 seats, and the Deck Lab counted those seats as the tested deck's games). */
    static List<String> randomPool(String colors, String notThis) {
        List<String> pool = preconsWith(colors);
        if (notThis != null && pool.size() > 1) {
            List<String> rest = new ArrayList<>(pool);
            rest.removeIf(n -> n.equalsIgnoreCase(notThis.trim()));
            if (!rest.isEmpty()) pool = rest;
        }
        return pool;
    }

    private File findFile(String s) {
        File f = new File(s);
        if (f.isFile()) return f;
        f = new File(cfg.myDecks, s);
        return f.isFile() ? f : null;
    }

    // ------------------------------------------------------------------ running

    /** One finished game, as the reports need it. */
    record GameRecord(int game, long seed, List<String> decks, int winner, int turns, boolean timeout,
                      List<String> how, List<Integer> lostTurn, List<String> yourCasts, String error,
                      JsonObject yourStats, String yourColors, double seconds, boolean wallLimit, boolean early,
                      List<Integer> ownTurns,    // 0.3.3: turns each seat really began (null = not known: worked out from the game's turns)
                      List<Boolean> drew) {      // 0.3.3: out in the game's last moment, with everyone else left (null = not known: Report.drew)
        GameRecord(int game, long seed, List<String> decks, int winner, int turns, boolean timeout,
                   List<String> how, List<Integer> lostTurn, List<String> yourCasts, String error,
                   JsonObject yourStats, String yourColors, double seconds, boolean wallLimit, boolean early, List<Integer> ownTurns) {
            this(game, seed, decks, winner, turns, timeout, how, lostTurn, yourCasts, error, yourStats, yourColors, seconds, wallLimit, early, ownTurns, null);
        }
        GameRecord(int game, long seed, List<String> decks, int winner, int turns, boolean timeout,
                   List<String> how, List<Integer> lostTurn, List<String> yourCasts, String error,
                   JsonObject yourStats, String yourColors, double seconds, boolean wallLimit, boolean early) {
            this(game, seed, decks, winner, turns, timeout, how, lostTurn, yourCasts, error, yourStats, yourColors, seconds, wallLimit, early, null);
        }
    }

    /** Run all games, write the results folder, return the summary. */
    public JsonObject run() throws Exception {
        LiveGame.initForge();
        if (cfg.quiet) quietOn(cfg.forgeLog);   // batch mode: Forge's per-game console messages go nowhere (or to forgeLog)
        try {
            return runGames();
        } finally {
            if (cfg.quiet) quietOff();
        }
    }

    // 0.3.2: System.out / System.err are the whole process's: two quiet runs at once (a tournament's pods side by side)
    // used to save and restore each other's sink, which left the process silent for good (the server's log, the test
    // suite's PASS lines). Now the first quiet run switches the console off and the last one switches it back on.
    private static final Object QUIET_LOCK = new Object();
    private static int quietRuns;
    private static java.io.PrintStream realOut, realErr;

    static void quietOn(String forgeLog) throws java.io.IOException {
        synchronized (QUIET_LOCK) {
            if (quietRuns > 0) { quietRuns++; return; }
            java.io.PrintStream sink = forgeLog == null ? new java.io.PrintStream(new java.io.OutputStream() { @Override public void write(int b) { } @Override public void write(byte[] b, int o, int n) { } })   /* R22 artsweep: OutputStream.nullOutputStream is API 33 */
                    : new java.io.PrintStream(new java.io.FileOutputStream(forgeLog, true), true);
            realOut = System.out;
            realErr = System.err;
            System.setOut(sink);
            System.setErr(sink);
            quietRuns = 1;
        }
    }

    static void quietOff() {
        synchronized (QUIET_LOCK) {
            if (quietRuns == 0 || --quietRuns > 0) return;
            System.setOut(realOut);
            System.setErr(realErr);
        }
    }

    static final int SAVE_EVERY = 10;
    private final Object saveLock = new Object();
    private File soFar;             // the run's folder once SAVE_EVERY games are in (guarded by saveLock)
    private int soFarGames;
    private boolean reporting;      // the report is being written: nothing may be saved over it any more

    /**
     * 0.3.3 (checklist B-121): the finished games are on disk every SAVE_EVERY games, so a crash or a power cut no longer loses
     * a long run. Past runs shows such a run as unfinished (Report.write says how it is marked); the report at the end goes
     * into the same folder. A disk problem here never stops the test: the report at the end tries again and says so.
     */
    void saveSoFar(List<GameRecord> finished) {
        synchronized (saveLock) {
            if (reporting || finished.size() <= soFarGames) return;   // two games finishing at once: the longer list wins
            try {
                finished.sort((a, b) -> Integer.compare(a.game(), b.game()));
                if (soFar == null) soFar = Report.runDir(cfg, finished);
                progress.savedDir = soFar.getAbsolutePath();
                Report.write(cfg, finished, System.currentTimeMillis() - progress.startedMs, true, soFar, true);
                soFarGames = finished.size();
            } catch (Exception e) {
                System.err.println("Deck test: could not save the games so far: " + e);
            }
        }
    }

    /** The report of the whole run (or of the games before a cancel), over the games saved so far. */
    private JsonObject report(List<GameRecord> finished, boolean partial) throws Exception {
        File dir;
        synchronized (saveLock) {
            reporting = true;
            dir = soFar;
        }
        return Report.write(cfg, finished, System.currentTimeMillis() - progress.startedMs, partial, dir == null ? Report.runDir(cfg, finished) : dir, false);
    }

    static final long REPLAY_SEED = 1_000_003;

    /** The game, or when the engine failed on it, one more try with another seed (the first failure stays if that fails too). */
    static GameRecord orReplay(GameRecord first, java.util.function.LongFunction<GameRecord> again) {
        if (first.error() == null) return first;
        GameRecord second = again.apply(first.seed() + REPLAY_SEED);
        return second != null && second.error() == null ? second : first;
    }

    private JsonObject runGames() throws Exception {
        progress.total = cfg.games;
        progress.done = 0;
        progress.startedMs = System.currentTimeMillis();
        if (!progress.cancelled) progress.status = "running";
        // Resolve the fixed decks now, so a bad deck fails before any game runs.
        for (String spec : cfg.seats) if (!isRandom(spec)) resolve(spec, null);
        String[] names = new String[cfg.seats.size()];
        names[0] = "You";
        for (int i = 1; i < names.length; i++) names[i] = "Opponent " + i;

        List<GameRecord> records = Collections.synchronizedList(new ArrayList<>());
        // R15 stalls: the test's games run below normal priority (Windows honours Java thread priorities; the game thread
        // LiveGame starts from here inherits it), so on a busy PC the threads that serve the page and the table win.
        // R21 memory: one game at a time on a small heap (a phone): every parallel game holds its own game state
        ExecutorService pool = Executors.newFixedThreadPool(Memory.gameThreads(cfg.threads), r -> {
            Thread t = new Thread(r, "deck-test-game");
            t.setDaemon(true);
            t.setPriority(Thread.NORM_PRIORITY - 2);
            return t;
        });
        List<Future<?>> futures = Collections.synchronizedList(new ArrayList<>());
        progress.futures = futures;
        for (int g = 0; g < cfg.games; g++) {
            final int game = g + 1;
            final long seed = cfg.seed + g;
            futures.add(pool.submit(() -> {
                if (progress.cancelled) return null;
                // R21 memory: on a small heap (a phone) a game only starts when there is room for it; otherwise the run
                // stops like a cancel (the finished games keep their report) instead of the app running out of memory
                if (!Memory.roomForGame(names.length)) {
                    progress.error = Memory.lowMemoryNote(progress.done, cfg.games);
                    progress.cancel();
                    return null;
                }
                GameRecord first = playOne(game, seed, names);
                GameRecord rec = !cfg.replayFailed ? first
                        : orReplay(first, s -> progress.cancelled || !Memory.roomForGame(names.length) ? null : playOne(game, s, names));
                tell(() -> "game " + game + " ends: " + rec.turns() + " turns in " + rec.seconds() + " s, winner " + (rec.winner() < 0 ? "none" : names[rec.winner()]) + ", how "
                        + rec.how() + (rec.timeout() ? ", turn or time limit" : "") + (rec.wallLimit() ? " (time limit)" : "") + (rec.early() ? ", ended early" : "")
                        + (rec.error() == null ? "" : ", error " + rec.error()) + (progress.cancelled ? ", the run was cancelled" : ""));
                List<GameRecord> soFar = null;
                synchronized (records) {   // 0.3.3: counted and kept in one step (two games finishing at once lost one from the counter)
                    if (progress.cancelled) return null;
                    records.add(rec);
                    if (rec != first) progress.replayed++;
                    progress.done++;
                    if (records.size() % SAVE_EVERY == 0 && records.size() < cfg.games) soFar = new ArrayList<>(records);
                }
                if (soFar != null) saveSoFar(soFar);
                return null;
            }));
            if (progress.cancelled) futures.get(futures.size() - 1).cancel(true);
        }
        for (Future<?> f : List.copyOf(futures)) {
            try {
                f.get();
            } catch (java.util.concurrent.CancellationException | java.util.concurrent.ExecutionException e) {
                if (!progress.cancelled) throw e;
            }
        }
        pool.shutdown();
        if (progress.cancelled) {
            // QA R2-17: a cancelled run still reports the games that finished (status "cancelled", summary.partial)
            List<GameRecord> finished;
            synchronized (records) { finished = new ArrayList<>(records); }
            if (finished.isEmpty()) {
                progress.status = "cancelled";
                return new JsonObject();
            }
            finished.sort((a, b) -> Integer.compare(a.game(), b.game()));
            try {
                JsonObject summary = report(finished, true);
                if (cfg.houseRules) summary.addProperty("houseRules", true);   // 2026-12-17
                storeCurve(finished);   // R10 real curve
                progress.summary = summary;
                progress.resultsDir = summary.get("resultsDir").getAsString();
            } catch (Exception e) {
                // no report after all: the run stays "cancelled" without a summary, and says why (0.3.3)
                progress.error = "The " + finished.size() + " finished games could not be saved: " + (e.getMessage() == null ? e : e.getMessage());
            }
            progress.status = "cancelled";
            return progress.summary == null ? new JsonObject() : progress.summary;
        }
        records.sort((a, b) -> Integer.compare(a.game(), b.game()));
        JsonObject summary = report(records, false);
        if (cfg.houseRules) summary.addProperty("houseRules", true);   // 2026-12-17: shown with a "House rules" badge
        storeCurve(records);   // R10 real curve: before "done", so the Deck Lab finds the games when it asks
        progress.summary = summary;
        progress.resultsDir = summary.get("resultsDir").getAsString();
        progress.status = "done";
        return summary;
    }

    /** R10 real curve: your deck's per-game counters go to the per-deck store (CurveStats; a "random" seat is skipped). */
    private void storeCurve(List<GameRecord> recs) {
        if (cfg.houseRules) return;   // 2026-12-17: house-rules games stay out of the deck's measured games and win rate
        try {
            String spec = cfg.seats.get(0).trim();
            if (!isRandom(spec)) CurveStats.recordRun(resolve(spec, null), recs);
        } catch (RuntimeException e) {
            System.err.println("Real curve: " + e);
        }
    }

    private GameRecord playOne(int game, long seed, String[] names) {
        Random random = new Random(seed * 31 + 7);   // picks the random precons for this game
        List<String> decks = new ArrayList<>();
        List<LiveGame.Seat> seats = new ArrayList<>();
        try {
            for (int i = 0; i < names.length; i++) {
                Deck d = resolve(cfg.seats.get(i), random, i == 0 ? null : decks.get(0));   // a random opponent is never your deck
                // R35 review: opponents never play a card banned since their precon was printed (house rules: as printed)
                if (i > 0 && cfg.commander && !cfg.houseRules) d = HouseRules.legalForRival("commander", d);
                decks.add(d.getName());
                seats.add(LiveGame.Seat.ai(names[i], d));
            }
            tell(() -> "game " + game + " starts: seed " + seed + ", " + decks);
            long t0 = System.currentTimeMillis();
            JsonObject r = LiveGame.play(null, seats, seed, null, cfg.commander ? GameType.Commander : GameType.Constructed,
                    cfg.maxRounds * names.length, cfg.maxSeconds,
                    new Shortcuts.Options(cfg.earlyEnd, cfg.concede, cfg.aiThinkSeconds, cfg.strongAi));
            int winner = -1;
            String w = r.get("winner").isJsonNull() ? null : r.get("winner").getAsString();
            List<String> how = new ArrayList<>(Collections.nCopies(names.length, (String) null));
            List<Integer> lostTurn = new ArrayList<>(Collections.nCopies(names.length, (Integer) null));
            List<Boolean> drew = new ArrayList<>(Collections.nCopies(names.length, false));
            boolean early = r.has("endedEarly");
            if (early) w = r.get("likelyWinner").getAsString();   // a likely win, flagged as such in the report
            for (int i = 0; i < names.length; i++) if (names[i].equals(w)) winner = i;
            for (JsonElement e : r.getAsJsonArray("eliminated")) {
                JsonObject el = e.getAsJsonObject();
                for (int i = 0; i < names.length; i++) {
                    if (names[i].equals(el.get("player").getAsString())) {
                        how.set(i, el.has("how") && !el.get("how").isJsonNull() ? el.get("how").getAsString() : el.get("reason").getAsString());
                        if ("Conceded".equals(el.get("reason").getAsString())) how.set(i, "conceded (no outs)");
                        lostTurn.set(i, el.get("turn").getAsInt());
                        drew.set(i, el.has("drew") && el.get("drew").getAsBoolean());
                    }
                }
            }
            boolean timeout = r.has("timedOut") || r.get("turnCapReached").getAsBoolean();
            for (int i = 0; i < names.length; i++) {
                if (i != winner && how.get(i) == null) how.set(i, early ? "behind at early end" : timeout ? "timeout/draw" : "draw");
            }
            List<String> casts = new ArrayList<>();
            JsonObject stats = r.getAsJsonObject("stats");
            // 0.3.3: only cards you own ("Your cards" listed opponents' cards you cast with a steal effect)
            JsonObject you = stats.has("You") ? stats.getAsJsonObject("You") : new JsonObject();
            if (you.has("castOwn")) for (JsonElement e : you.getAsJsonArray("castOwn")) casts.add(e.getAsString());
            List<Integer> ownTurns = new ArrayList<>();
            JsonObject took = r.getAsJsonObject("playerStats");
            for (String n : names) ownTurns.add(Math.max(1, took.getAsJsonObject(n).get("turns").getAsInt()));
            return new GameRecord(game, seed, decks, winner, r.get("turns").getAsInt(), timeout, how, lostTurn, casts, null,
                    you, colors(seats.get(0).deck()),
                    (System.currentTimeMillis() - t0) / 1000.0, r.has("timedOut"), early, ownTurns, drew);
        } catch (Exception e) {
            while (decks.size() < names.length) decks.add("?");
            return new GameRecord(game, seed, decks, -1, 0, false, Collections.nCopies(names.length, "error"),
                    Collections.nCopies(names.length, null), List.of(), String.valueOf(e), new JsonObject(), "", 0, false, false);
        }
    }

    /**
     * The deck's colors, e.g. "UBG": in Commander the commander's color identity, otherwise the colors of the
     * deck's nonland cards. Used for "all your colors available by turn 3".
     */
    String colors(Deck deck) {
        int mask = 0;
        if (cfg.commander) {
            for (PaperCard c : deck.getCommanders()) mask |= c.getRules().getColorIdentity().getColor();
        } else {
            for (PaperCard c : deck.getMain().toFlatList()) if (!c.getRules().getType().isLand()) mask |= c.getRules().getColor().getColor();
        }
        forge.card.ColorSet set = forge.card.ColorSet.fromMask(mask);
        StringBuilder out = new StringBuilder();
        for (String c : List.of("W", "U", "B", "R", "G")) if (set.hasAnyColor(forge.card.MagicColor.fromName(c))) out.append(c);
        return out.toString();
    }

    // ------------------------------------------------------------------ CLI

    public static void main(String[] args) throws Exception {
        Map<String, String> opt = new LinkedHashMap<>();
        for (int i = 0; i < args.length; i++) {
            String key = args[i].replaceFirst("^--", "");
            // a bare flag (last argument, or followed by another --option) means true, e.g. --strong-ai
            if (i + 1 >= args.length || args[i + 1].startsWith("--")) opt.put(key, "true");
            else opt.put(key, args[++i]);
        }
        Config cfg = new Config();
        cfg.commander = !"constructed".equalsIgnoreCase(opt.getOrDefault("format", "commander"));
        int opponents = Integer.parseInt(opt.getOrDefault("opponents", cfg.commander ? "3" : "1"));
        if (!opt.containsKey("deck")) {
            System.out.println("Usage: DeckTester --deck <file or precon> [--opponents 1-3] [--opp1 spec] ... [--games 20]");
            System.exit(2);
        }
        cfg.seats.add(opt.get("deck"));
        for (int i = 1; i <= opponents; i++) cfg.seats.add(opt.getOrDefault("opp" + i, opt.getOrDefault("opp", "random")));
        cfg.games = Integer.parseInt(opt.getOrDefault("games", "10"));
        cfg.maxRounds = Integer.parseInt(opt.getOrDefault("max-rounds", "25"));
        cfg.seed = Long.parseLong(opt.getOrDefault("seed", "1"));
        cfg.threads = Integer.parseInt(opt.getOrDefault("threads", String.valueOf(cfg.threads)));
        cfg.maxSeconds = 60 * Integer.parseInt(opt.getOrDefault("max-minutes", String.valueOf(cfg.maxSeconds / 60)));
        cfg.earlyEnd = Boolean.parseBoolean(opt.getOrDefault("early-end", String.valueOf(cfg.earlyEnd)));
        cfg.concede = Boolean.parseBoolean(opt.getOrDefault("concede", String.valueOf(cfg.concede)));
        cfg.aiThinkSeconds = Integer.parseInt(opt.getOrDefault("ai-think-seconds", String.valueOf(cfg.aiThinkSeconds)));
        cfg.strongAi = Boolean.parseBoolean(opt.getOrDefault("strong-ai", String.valueOf(cfg.strongAi)));
        cfg.quiet = Boolean.parseBoolean(opt.getOrDefault("batch", opt.getOrDefault("quiet", String.valueOf(cfg.quiet))));   // --batch = --quiet
        cfg.forgeLog = opt.get("forge-log");
        cfg.myDecks = opt.getOrDefault("my-decks", cfg.myDecks);
        cfg.results = opt.getOrDefault("results", cfg.results);
        java.io.PrintStream out = System.out;   // our progress and report (Forge's messages: see Config.quiet)
        Progress p = new Progress();
        Thread ticker = new Thread(() -> {
            int last = -1;
            while (!"done".equals(p.status)) {
                if (p.done != last && p.total > 0) {
                    last = p.done;
                    out.println("  " + p.done + "/" + p.total + " games");
                }
                try { Thread.sleep(1000); } catch (InterruptedException e) { return; }
            }
        });
        ticker.setDaemon(true);
        ticker.start();
        JsonObject summary = new DeckTester(cfg, p).run();
        out.println(Report.text(summary));
        out.println("Results: " + summary.get("resultsDir").getAsString());
        System.exit(0);
    }

    static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");

    static String stamp() { return LocalDateTime.now().format(STAMP); }

    static void write(Path p, String text) throws java.io.IOException {
        Files.writeString(p, text, StandardCharsets.UTF_8);
    }

    /** Same through a temp file, so a crash or a power cut leaves the old file or the new one, never half of one. */
    static void writeSafe(Path p, String text) throws java.io.IOException {
        Path tmp = p.resolveSibling(p.getFileName() + ".tmp");
        write(tmp, text);
        for (int i = 0; ; i++) {
            try {
                Files.move(tmp, p, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
                return;
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(tmp, p, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                return;
            } catch (java.io.IOException e) {   // a virus scanner or Past runs has the file open for a moment (Windows)
                if (i >= 5) throw e;
                try { Thread.sleep(100); } catch (InterruptedException x) { Thread.currentThread().interrupt(); throw e; }
            }
        }
    }
}
