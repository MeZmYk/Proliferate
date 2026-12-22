// Proliferate: AI tournaments (0.3.2). Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * 0.3.2 (owner: "roll a tournament mode into 0.3.2 ... available, but not forced"): an AI-only event for 4 to 32 decks.
 * Rounds of 4-player pods (3-player pods when the count is not a multiple of 4), drawn at random in round 1 and by
 * points after that, then (optionally) the top 4 play a final table. Points per game: win 3, draw 1, loss 0; ties: most
 * wins, then the lower average winning round, then the seed's draw order.
 *
 * Every pod is an ordinary Test vs AI run (DeckTester with 4 fixed seats), so the AI, the caps, the per-seat counting
 * and the results files are the tested ones; this class only schedules pods, adds up points, and can pause (no new pod
 * starts; running pods finish) or cancel (running pods are cancelled; finished games stay counted).
 *
 * 0.3.3: the event is saved after every pod (status "running"), so a crash or a power cut keeps the finished pods; the
 * status changes to done / cancelled / error only once the last save is on disk (the app waits for that before it exits).
 */
final class Tournament {
    static final int MIN_DECKS = 4, MAX_DECKS = 32, POINTS_WIN = 3, POINTS_DRAW = 1;

    /** What /api/tournament/start sends. */
    static final class Config {
        List<String> decks = new ArrayList<>();
        int rounds = 3, gamesPerPod = 1, finalGames = 3;
        boolean finalTable = true;
        DeckTester.Config base = new DeckTester.Config();   // format, caps, AI, seed, folders (seats/games are set per pod)
        int threads = 2;
    }

    /** One deck's line in the standings. */
    static final class Row {
        final String spec, name;
        int points, wins, losses, draws, games, order;
        double winRoundSum;
        int winRoundCount;
        Row(String spec, String name, int order) { this.spec = spec; this.name = name; this.order = order; }
        double avgWinRound() { return winRoundCount == 0 ? 999 : winRoundSum / winRoundCount; }
        JsonObject json() {
            JsonObject o = new JsonObject();
            o.addProperty("deck", name);
            o.addProperty("spec", spec);
            o.addProperty("points", points);
            o.addProperty("wins", wins);
            o.addProperty("losses", losses);
            o.addProperty("draws", draws);
            o.addProperty("games", games);
            o.addProperty("winRate", games == 0 ? 0 : Math.round(1000.0 * wins / games) / 10.0);
            return o;
        }
    }

    static final Comparator<Row> RANK = Comparator.comparingInt((Row r) -> -r.points).thenComparingInt(r -> -r.wins)
            .thenComparingDouble(Row::avgWinRound).thenComparingInt(r -> r.order);

    // ------------------------------------------------------------------ schedule (pure, tested on its own)

    /** Pod sizes for n decks: as many pods of 4 as possible, the rest 3 (n = 5 cannot be split: one pod of 5 is refused). */
    static List<Integer> podSizes(int n) {
        if (n == 4) return List.of(4);
        if (n < 6) throw new IllegalArgumentException("pick 4 decks, or 6 or more");
        int pods = (n + 3) / 4, base = n / pods, extra = n % pods;
        List<Integer> sizes = new ArrayList<>();
        for (int i = 0; i < pods; i++) sizes.add(base + (i < extra ? 1 : 0));
        return sizes;
    }

    /** The pods of one round: round 1 in a random order, later rounds by standing (similar points sit together). */
    static List<List<Row>> pods(List<Row> rows, int round, Random rnd) {
        List<Row> order = new ArrayList<>(rows);
        if (round == 1) Collections.shuffle(order, rnd);
        else {
            Collections.shuffle(order, rnd);   // equal standings meet in a random mix
            order.sort(Comparator.comparingInt((Row r) -> -r.points).thenComparingInt(r -> -r.wins));
        }
        List<List<Row>> out = new ArrayList<>();
        int i = 0;
        for (int size : podSizes(rows.size())) {
            out.add(new ArrayList<>(order.subList(i, i + size)));
            i += size;
        }
        return out;
    }

    /** Games this event will play: rounds x pods x games per pod, plus the final table. */
    static int plannedGames(int decks, int rounds, int gamesPerPod, boolean finalTable, int finalGames) {
        return rounds * podSizes(decks).size() * gamesPerPod + (finalTable && decks > 4 ? finalGames : 0);
    }

    // ------------------------------------------------------------------ live state, read by /api/tournament/status

    final Config cfg;
    private final List<Row> rows = new ArrayList<>();
    private final JsonArray roundsLog = new JsonArray();
    private JsonObject finalLog;
    volatile String status = "starting", error, warning, resultsDir, phase = "";
    volatile int gamesCounted;   // games in the standings
    volatile int gamesFailed;    // 0.3.3: games the engine failed on: in no deck's numbers, and the screen says so
    volatile int gamesDone, gamesTotal, round, podsDone, podsInRound;
    volatile long startedMs;
    volatile boolean paused, cancelled;
    private final List<DeckTester.Progress> running = Collections.synchronizedList(new ArrayList<>());
    private ExecutorService pool;

    Tournament(Config cfg) {
        this.cfg = cfg;
        for (int i = 0; i < cfg.decks.size(); i++) rows.add(new Row(cfg.decks.get(i), displayName(cfg.decks.get(i)), i));
        gamesTotal = plannedGames(cfg.decks.size(), cfg.rounds, cfg.gamesPerPod, cfg.finalTable, cfg.finalGames);
    }

    static String displayName(String spec) {
        if (spec.startsWith("precon:")) return spec.substring(7);
        return spec.replaceFirst("(?i)\\.(txt|dck|dec)$", "");
    }

    // 0.3.3 (channel review: tournamentLiveSmall saw "running" after a pause): a pause while the event is still "starting"
    // counts too; run() then starts in the state the player chose
    void pause(boolean p) { paused = p; String now = status; if ("running".equals(now) || "paused".equals(now) || "starting".equals(now)) status = p ? "paused" : "running"; }   // read once, see TesterServer.tournamentActive

    /**
     * 0.3.3: no pool.shutdownNow() here: it interrupted the pod threads while they wrote their report, so a pod of 3 games
     * lost the games it had finished (and a pod still in the queue left run() waiting for ever). Pods not started yet see
     * "cancelled" and return; run() then counts what finished, saves and ends.
     */
    void cancel() {
        cancelled = true;
        paused = false;
        synchronized (running) { for (DeckTester.Progress p : running) p.cancel(); }
    }

    synchronized JsonObject state() {
        JsonObject o = new JsonObject();
        o.addProperty("status", status);
        if (error != null) o.addProperty("error", error);
        if (warning != null) o.addProperty("warning", warning);   // 0.3.3: the results could not be written to disk
        o.addProperty("phase", phase);
        o.addProperty("round", round);
        o.addProperty("rounds", cfg.rounds);
        o.addProperty("podsDone", podsDone);
        o.addProperty("podsInRound", podsInRound);
        o.addProperty("gamesDone", gamesDone);
        o.addProperty("gamesCounted", gamesCounted);
        o.addProperty("gamesTotal", gamesTotal);
        if (gamesFailed > 0) o.addProperty("gamesFailed", gamesFailed);
        o.addProperty("startedMs", startedMs);
        o.addProperty("decks", rows.size());
        o.addProperty("gamesPerPod", cfg.gamesPerPod);
        o.addProperty("finalTable", cfg.finalTable && rows.size() > 4);
        o.add("standings", standings());
        o.add("roundsLog", roundsLog.deepCopy());
        if (finalLog != null) o.add("final", finalLog.deepCopy());
        if (resultsDir != null) o.addProperty("resultsDir", resultsDir);
        return o;
    }

    private JsonArray standings() {
        List<Row> sorted = new ArrayList<>(rows);
        sorted.sort(RANK);
        JsonArray a = new JsonArray();
        for (int i = 0; i < sorted.size(); i++) {
            JsonObject r = sorted.get(i).json();
            r.addProperty("rank", i + 1);
            a.add(r);
        }
        return a;
    }

    // ------------------------------------------------------------------ the run

    void run() {
        startedMs = System.currentTimeMillis();
        status = paused ? "paused" : "running";
        pool = Executors.newFixedThreadPool(Math.max(1, cfg.threads));
        String end = "error";
        File saved = null;
        try {
            Random rnd = new Random(cfg.base.seed);
            File dir = Report.newDir(new File(cfg.base.results), DeckTester.stamp() + "_tournament-" + rows.size() + "-decks");
            File podsDir = new File(dir, "pods");
            podsDir.mkdirs();
            saved = dir;
            resultsDir = dir.getAbsolutePath();
            for (int r = 1; r <= cfg.rounds && !cancelled; r++) {
                round = r;
                phase = "round";
                List<List<Row>> pods = pods(rows, r, rnd);
                podsInRound = pods.size();
                podsDone = 0;
                JsonArray roundPods = new JsonArray();
                synchronized (this) { JsonObject ro = new JsonObject(); ro.addProperty("round", r); ro.add("pods", roundPods); roundsLog.add(ro); }
                List<Future<?>> futures = new ArrayList<>();
                for (int p = 0; p < pods.size(); p++) {
                    List<Row> pod = pods.get(p);
                    long seed = cfg.base.seed * 7919 + r * 1000L + p;
                    JsonObject podJson = new JsonObject();
                    podJson.addProperty("pod", p + 1);
                    synchronized (this) { roundPods.add(podJson); }
                    futures.add(pool.submit(() -> { playPod(pod, cfg.gamesPerPod, seed, podsDir, podJson, true); return null; }));
                }
                Throwable failed = null;   // 0.3.3: one pod's error waits until the others of the round are counted and saved
                for (Future<?> f : futures) {
                    try { f.get(); } catch (java.util.concurrent.ExecutionException e) { if (failed == null) failed = e.getCause() == null ? e : e.getCause(); }
                }
                if (failed != null) throw failed;
            }
            if (!cancelled && cfg.finalTable && rows.size() > 4) {
                phase = "final";
                round = cfg.rounds + 1;
                podsInRound = 1;
                podsDone = 0;
                List<Row> top = new ArrayList<>(rows);
                top.sort(RANK);
                top = top.subList(0, 4);
                JsonObject fin = new JsonObject();
                synchronized (this) { finalLog = fin; }
                playPod(top, cfg.finalGames, cfg.base.seed * 7919 + 99_000L, podsDir, fin, false);
                // the final table's winner: most wins at the final table, then the standings. 0.3.3: no winner is named when the
                // final was cancelled part-way or none of its games finished
                if (!cancelled && fin.has("games") && fin.get("games").getAsInt() > 0) {
                    List<Row> finalists = new ArrayList<>(top);
                    Map<String, Integer> finalWins = new LinkedHashMap<>();
                    for (JsonElement e : fin.getAsJsonArray("seats")) {
                        JsonObject s = e.getAsJsonObject();
                        finalWins.put(s.get("spec").getAsString(), s.get("wins").getAsInt());
                    }
                    finalists.sort(Comparator.comparingInt((Row x) -> -finalWins.getOrDefault(x.spec, 0)).thenComparing(RANK));
                    synchronized (this) {
                        fin.addProperty("champion", finalists.get(0).name);
                        fin.addProperty("championSpec", finalists.get(0).spec);
                    }
                }
            }
            end = cancelled ? "cancelled" : "done";
        } catch (Throwable e) {
            if (cancelled) end = "cancelled";
            else error = String.valueOf(e.getMessage() == null ? e : e.getMessage());
        } finally {
            pool.shutdown();
            phase = "";
            if (saved != null) keep(saved, end);
            status = end;   // last: "not active any more" means the results are on disk
        }
    }

    /** Saves the event so far; a disk problem never stops the event, the screen says it. */
    private void keep(File dir, String as) {
        try {
            save(dir, as);
            warning = null;
        } catch (Exception e) {
            warning = "The results could not be saved: " + (e.getMessage() == null ? e : e.getMessage());
        }
    }

    /** One pod: an ordinary Test vs AI run with fixed seats; its seat rows feed the standings (counted = a round pod). */
    private void playPod(List<Row> pod, int games, long seed, File podsDir, JsonObject log, boolean counted) throws Exception {
        while (paused && !cancelled) Thread.sleep(300);
        if (cancelled) return;
        DeckTester.Config c = new DeckTester.Config();
        c.seats.addAll(pod.stream().map(r -> r.spec).toList());
        c.games = games;
        c.commander = cfg.base.commander;
        c.maxRounds = cfg.base.maxRounds;
        c.maxSeconds = cfg.base.maxSeconds;
        c.seed = seed;
        c.threads = counted ? 1 : Math.max(1, Math.min(cfg.threads, games));   // pods run side by side; the final's games do
        c.myDecks = cfg.base.myDecks;
        c.results = podsDir.getPath();
        c.earlyEnd = cfg.base.earlyEnd;
        c.concede = cfg.base.concede;
        c.aiThinkSeconds = cfg.base.aiThinkSeconds;
        c.strongAi = cfg.base.strongAi;
        c.quiet = true;
        c.houseRules = cfg.base.houseRules;
        c.source = "tournament-pod";
        c.replayFailed = true;   // 0.3.3 (checklist B-107): a failed game left the whole pod one result short
        c.inline.putAll(cfg.base.inline);
        DeckTester.Progress p = new DeckTester.Progress();
        running.add(p);
        if (cancelled) p.cancel();   // cancelled between the check above and the line before: cancel() did not see this pod
        JsonObject s;
        try {
            Thread counter = new Thread(() -> {   // live game count while the pod plays
                int seen = 0;
                while (!Thread.currentThread().isInterrupted()) {
                    int d = p.done;
                    if (d > seen) { synchronized (this) { gamesDone += d - seen; } seen = d; }
                    try { Thread.sleep(400); } catch (InterruptedException e) { break; }
                }
                int d = p.done;
                if (d > seen) synchronized (this) { gamesDone += d - seen; }
            }, "tournament-count");
            counter.setDaemon(true);
            counter.start();
            try { s = new DeckTester(c, p).run(); } finally { counter.interrupt(); counter.join(2000); }
        } finally {
            running.remove(p);
        }
        count(pod, s, p.error, log, counted);
        if (p.replayed > 0) synchronized (this) { log.addProperty("replayed", p.replayed); }   // 0.3.3: games that failed once and then counted
        // 0.3.3: every finished pod is on disk before the next one starts
        if (s != null && s.has("seats")) keep(podsDir.getParentFile(), "running");
    }

    /** Adds one pod's results (a Test vs AI summary) to the standings and to the log. problem = why it stopped early, or null. */
    void count(List<Row> pod, JsonObject s, String problem, JsonObject log, boolean counted) {
        if (problem != null) synchronized (this) { log.addProperty("note", problem); }
        if (s == null || !s.has("seats")) return;
        synchronized (this) {
            JsonArray seats = s.getAsJsonArray("seats");
            JsonArray named = new JsonArray();
            for (int i = 0; i < seats.size() && i < pod.size(); i++) {
                JsonObject seat = seats.get(i).getAsJsonObject();
                Row r = pod.get(i);
                int w = seat.get("wins").getAsInt(), d = seat.get("draws").getAsInt(), g = seat.get("games").getAsInt();
                r.wins += w;
                r.draws += d;
                r.losses += g - w - d;
                r.games += g;
                if (counted) r.points += POINTS_WIN * w + POINTS_DRAW * d;
                if (w > 0 && seat.has("avgWinTurn") && !seat.get("avgWinTurn").isJsonNull()) {
                    try { r.winRoundSum += seat.get("avgWinTurn").getAsDouble() * w; r.winRoundCount += w; } catch (RuntimeException ignored) { /* "" */ }
                }
                JsonObject n = new JsonObject();
                n.addProperty("deck", r.name);
                n.addProperty("spec", r.spec);
                n.addProperty("wins", w);
                n.addProperty("draws", d);
                n.addProperty("losses", g - w - d);
                n.addProperty("points", counted ? POINTS_WIN * w + POINTS_DRAW * d : 0);
                named.add(n);
            }
            log.add("seats", named);
            log.addProperty("games", s.get("games").getAsInt());
            gamesCounted += s.get("games").getAsInt();
            int failed = s.has("errors") ? s.get("errors").getAsInt() : 0;
            if (failed > 0) {   // 0.3.3: a failed game gives nobody points: the pod says it, with the reason
                gamesFailed += failed;
                log.addProperty("errors", failed);
                if (s.has("errorReasons")) log.add("errorReasons", s.get("errorReasons"));
            }
            podsDone++;
        }
    }

    /**
     * tournament.json (everything) and summary.json (what Past runs lists: source "tournament", the standings). as = the
     * status to save: "running" after each pod (then "savedAt", no "finishedAt": Past runs shows such an event as not
     * finished), or how the event ended. Each file is replaced in one step, so a crash never leaves half a file.
     */
    private synchronized void save(File dir, String as) throws Exception {
        dir.mkdirs();
        JsonObject st = state();
        st.addProperty("status", as);
        st.addProperty("running".equals(as) ? "savedAt" : "finishedAt", java.time.Instant.now().toString());
        DeckTester.writeSafe(dir.toPath().resolve("tournament.json"), DeckTester.GSON.toJson(st));
        JsonObject sum = new JsonObject();
        sum.addProperty("source", "tournament");
        for (String k : List.of("finishedAt", "savedAt")) if (st.has(k)) sum.add(k, st.get(k));
        sum.addProperty("games", gamesCounted);   // the games in the standings (the live count can be ahead of it)
        sum.addProperty("gamesPlanned", gamesTotal);
        if (gamesFailed > 0) sum.addProperty("gamesFailed", gamesFailed);
        sum.addProperty("players", Math.min(4, rows.size()));
        sum.addProperty("decks", rows.size());
        sum.addProperty("rounds", cfg.rounds);
        sum.addProperty("status", as);
        if (error != null) sum.addProperty("error", error);
        sum.addProperty("format", cfg.base.commander ? "Commander" : "Constructed");
        sum.add("standings", st.get("standings"));
        if (finalLog != null && finalLog.has("champion")) sum.addProperty("champion", finalLog.get("champion").getAsString());
        sum.addProperty("resultsDir", dir.getAbsolutePath());
        DeckTester.writeSafe(dir.toPath().resolve("summary.json"), DeckTester.GSON.toJson(sum));
    }

    // ------------------------------------------------------------------ estimate from this PC's own runs

    /**
     * Seconds one 4-player AI game takes on this PC on one thread, from the newest finished 4-player Test vs AI runs in the
     * results folder (0.3.3: 3-player runs, cancelled runs and the quick low-cap runs saved before 0.3.2, which have no
     * "source", are left out; Strong AI runs are averaged on their own: "strongGameThreadSeconds"):
     * seconds x threads / games of each, averaged over up to 8 runs. Measured 2026-12-21 on the owner's PC:
     * 8 games, 2 at once, 351 s = about 88 s per game-thread; used when there is no run yet.
     */
    static final double DEFAULT_GAME_THREAD_SECONDS = 88;

    static JsonObject estimateBasis(File results) {
        double[] sum = new double[2];   // [0] Standard AI, [1] Strong AI
        int[] n = new int[2];
        File[] dirs = results.listFiles(File::isDirectory);
        if (dirs != null) {
            java.util.Arrays.sort(dirs, (a, b) -> b.getName().compareTo(a.getName()));
            for (File d : dirs) {
                if (n[0] >= 8 && n[1] >= 8) break;
                File f = new File(d, "summary.json");
                if (!f.isFile()) continue;
                try {
                    JsonObject s = JsonParser.parseString(Files.readString(f.toPath())).getAsJsonObject();
                    if (s.has("source") && !"test".equals(s.get("source").getAsString())) continue;
                    int games = s.has("games") ? s.get("games").getAsInt() : 0, players = s.has("players") ? s.get("players").getAsInt() : 0;
                    double secs = s.has("seconds") ? s.get("seconds").getAsDouble() : 0;
                    int threads = s.has("threads") ? Math.max(1, s.get("threads").getAsInt()) : 1;
                    int cap = s.has("maxRounds") ? s.get("maxRounds").getAsInt() : 0;
                    boolean quick = !s.has("source") && cap > 0 && cap < 15;   // the Real curve's and Optimize's runs before 0.3.2
                    if (games < 2 || players != 4 || secs <= 0 || quick || s.has("partial")) continue;
                    JsonElement sp = s.get("speedUps");
                    int k = sp != null && sp.isJsonObject() && sp.getAsJsonObject().has("strongAi") && sp.getAsJsonObject().get("strongAi").getAsBoolean() ? 1 : 0;
                    if (n[k] >= 8) continue;
                    sum[k] += secs * Math.min(threads, games) / games;
                    n[k]++;
                } catch (Exception ignored) { /* an unreadable summary */ }
            }
        }
        JsonObject o = new JsonObject();
        o.addProperty("gameThreadSeconds", n[0] == 0 ? DEFAULT_GAME_THREAD_SECONDS : Math.round(sum[0] / n[0]));
        o.addProperty("fromRuns", n[0]);
        if (n[1] > 0) {
            o.addProperty("strongGameThreadSeconds", Math.round(sum[1] / n[1]));
            o.addProperty("strongFromRuns", n[1]);
        }
        o.addProperty("maxThreads", TesterServer.maxGameThreads());
        return o;
    }

    /** The wall time of an event: each round's pods share the threads; the final's games share them too. */
    static long estimateSeconds(int decks, int rounds, int gamesPerPod, boolean finalTable, int finalGames, int threads, double gameThreadSeconds) {
        int pods = podSizes(decks).size(), t = Math.max(1, threads);
        double perRound = Math.ceil((double) pods / t) * gamesPerPod * gameThreadSeconds;
        double fin = finalTable && decks > 4 ? Math.ceil((double) finalGames / t) * gameThreadSeconds : 0;
        return Math.round(rounds * perRound + fin);
    }

    static Path dir(String resultsDir) { return Path.of(resultsDir); }
}
