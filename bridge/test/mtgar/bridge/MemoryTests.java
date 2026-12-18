// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * R21 memory: does a real 4-player Commander game fit a phone's Java heap (largeHeap ~512 MB)? Registered in LiveTests
 * (named-only: slow, and only meaningful under a small -Xmx, e.g. -Xmx448m).
 *   memoryPod4   - 4-player pod (You = random legal clicks, the way a person plays with undo on; Alice, Bob, Carol = AI)
 *                  played to the end (turn cap 60), then a Watch-the-AI pod (4 AIs, instant speed). The client keeps
 *                  no message history (as the web app), unlike the other live tests' policies. A sampler thread runs a
 *                  full GC every few seconds and records the live heap; prints the peak and checks it stays under
 *                  maxMemory with room to spare, and that the finished games are freed.
 */
final class MemoryTests {
    private MemoryTests() {}

    /** A random-clicking seat that, like the real web app, does not keep every message it was sent. */
    static final class LeanRandom extends RandomPolicy {
        LeanRandom(long seed) { super(seed); }

        @Override
        public synchronized JsonObject onMessage(JsonObject msg) {
            if (!"decision".equals(str(msg, "type"))) return null;
            decisionsAnswered++;
            return decide(msg);
        }
    }

    /** Full GC + live heap every periodMs on its own daemon thread; peak() = the highest live heap seen. */
    static final class Sampler implements AutoCloseable {
        final AtomicLong peak = new AtomicLong();
        final AtomicLong samples = new AtomicLong();
        private volatile boolean stop;
        private final Thread t;

        Sampler(long periodMs) {
            t = new Thread(() -> {
                while (!stop) {
                    long live = liveNow();
                    peak.accumulateAndGet(live, Math::max);
                    samples.incrementAndGet();
                    try { Thread.sleep(periodMs); } catch (InterruptedException e) { return; }
                }
            }, "memory-sampler");
            t.setDaemon(true);
            t.start();
        }

        @Override public void close() throws InterruptedException { stop = true; t.interrupt(); t.join(5000); }
    }

    static long liveNow() {
        System.gc();
        Runtime rt = Runtime.getRuntime();
        return rt.totalMemory() - rt.freeMemory();
    }

    static long mb(long b) { return b >> 20; }

    static void memoryPod4() throws Exception {
        long max = Runtime.getRuntime().maxMemory();
        long base = liveNow();
        System.out.println("  maxMemory " + mb(max) + " MB, live after card DB " + mb(base) + " MB, undo budget "
                + mb(Memory.undoBudgetBytes()) + " MB, small heap " + Memory.smallHeap());
        int turns = Integer.getInteger("mtgar.test.podTurns", 60);
        int seed = Integer.getInteger("mtgar.test.podSeed", 1);
        long peakPod, peakWatch;
        JsonObject result;
        LeanRandom you = new LeanRandom(seed * 10L);
        try (Sampler s = new Sampler(3000)) {
            List<ScriptPolicy> policies = new ArrayList<>();
            policies.add(you);
            for (int i = 1; i < 4; i++) policies.add(null);
            long t0 = System.currentTimeMillis();
            result = podLean(policies, seed, turns);
            peakPod = s.peak.get();
            System.out.println("  pod: winner=" + ScriptPolicy.str(result, "winner") + " turns=" + result.get("turns")
                    + " decisions=" + you.decisionsAnswered + " in " + (System.currentTimeMillis() - t0) / 1000 + " s; peak live "
                    + mb(peakPod) + " MB over " + s.samples.get() + " samples");
        }
        check(result.has("turns") && result.get("turns").getAsInt() > 0, "the pod was played");
        check(you.decisionsAnswered < 4000, "the pod finished on its own");
        long afterPod = liveNow();
        System.out.println("  live after the pod ended " + mb(afterPod) + " MB");
        dumpHeap("mtgar.test.heapDumpAfterPod");
        try (Sampler s = new Sampler(3000)) {
            QueueChannel[] pair = QueueChannel.pair();
            WatchMode w = WatchMode.register(pair[0]);
            w.apply(JsonParser.parseString("{\"watch\":{\"speed\":\"instant\",\"showHands\":true}}").getAsJsonObject());
            Thread drain = new Thread(() -> {
                JsonObject m;
                while ((m = pair[1].receive()) != null) if ("gameOver".equals(ScriptPolicy.str(m, "type"))) return;
            }, "memory-watch-client");
            drain.setDaemon(true);
            drain.start();
            List<LiveGame.Seat> seats = new ArrayList<>();
            seats.add(new LiveGame.Seat("Your AI", LiveTests.POD_DECKS.get(0), pair[0]));
            for (int i = 1; i < 4; i++) seats.add(new LiveGame.Seat(LiveTests.POD_NAMES.get(i), LiveTests.POD_DECKS.get(i), null));
            long t0 = System.currentTimeMillis();
            JsonObject r = LiveGame.play(LiveTests.decksDir(), seats, seed + 7, null, forge.game.GameType.Commander, turns, 900);
            drain.join(10000);
            peakWatch = s.peak.get();
            System.out.println("  watch: winner=" + ScriptPolicy.str(r, "winner") + " turns=" + r.get("turns") + " in "
                    + (System.currentTimeMillis() - t0) / 1000 + " s; peak live " + mb(peakWatch) + " MB");
        }
        long after = liveNow();
        System.out.println("  live after both games " + mb(after) + " MB (before " + mb(base) + " MB)");
        // room to spare: the peak live heap (sampled) stays below 85 % of the heap
        check(peakPod < max * 85 / 100, "pod peak live " + mb(peakPod) + " MB < 85% of " + mb(max) + " MB");
        check(peakWatch < max * 85 / 100, "watch peak live " + mb(peakWatch) + " MB < 85% of " + mb(max) + " MB");
        check(after < base + (64L << 20), "finished games are freed (" + mb(after) + " MB live, " + mb(base) + " MB before)");
    }

    /**
     * memoryBatch: a Test vs AI batch (4-player Commander, 4 games, 2 threads asked) on a small heap runs one game at a
     * time and finishes; the live heap afterwards is back near where it started; roomForGame refuses a game that cannot
     * fit (a 40-seat game).
     */
    static void memoryBatch() throws Exception {
        long base = liveNow();
        java.nio.file.Path out = java.nio.file.Files.createTempDirectory("memory-batch");
        DeckTester.Config cfg = new DeckTester.Config();
        cfg.seats.addAll(List.of("precon:Mutant Menace", "precon:The Fantastic Four", "precon:Science!", "precon:Avengers Assemble"));
        cfg.games = Integer.getInteger("mtgar.test.batchGames", 4);
        cfg.maxRounds = 15;
        cfg.threads = 2;
        cfg.myDecks = LiveTests.bridge.resolve("../my-decks").toString();
        cfg.results = out.toString();
        DeckTester.Progress progress = new DeckTester.Progress();
        long peak;
        try (Sampler s = new Sampler(3000)) {
            new DeckTester(cfg, progress).run();
            peak = s.peak.get();
        }
        long after = liveNow();
        System.out.println("  batch: " + progress.done + "/" + cfg.games + " games, status " + progress.status + ", threads "
                + Memory.gameThreads(cfg.threads) + ", peak live " + mb(peak) + " MB, after " + mb(after) + " MB (before " + mb(base) + " MB)"
                + (progress.error == null ? "" : ", note: " + progress.error));
        if (Memory.smallHeap()) {
            check(Memory.gameThreads(cfg.threads) == 1 && TesterServer.maxGameThreads() == 1, "one game thread on a small heap");
            check(!Memory.roomForGame(40), "a game that cannot fit is refused");
        }
        check(Memory.roomForGame(4), "a 4-player game fits after the batch");
        check("done".equals(progress.status) && progress.done == cfg.games, "the batch finished: " + progress.status);
        check(peak < Runtime.getRuntime().maxMemory() * 85 / 100, "batch peak live " + mb(peak) + " MB < 85% of the heap");
        check(after < base + (64L << 20), "the batch's games are freed (" + mb(after) + " MB live, " + mb(base) + " MB before)");
    }

    /**
     * memoryUndoCap: the phone path keeps undo working (R10/R18 undo tests with "small heap" forced and the LKI trim on),
     * and over the undo memory cap undo pauses with a plain reason instead of filling the heap. Runs at any -Xmx (forces
     * the small-heap rules with -Dmtgar.smallHeapMb set by the test itself, restored afterwards).
     */
    static void memoryUndoCap() throws Exception {
        String oldSmall = System.getProperty("mtgar.smallHeapMb"), oldCap = System.getProperty("mtgar.undoCapMb");
        try {
            System.setProperty("mtgar.smallHeapMb", String.valueOf(Long.MAX_VALUE >> 21));
            check(Memory.smallHeap() && Memory.trimLki(), "small-heap rules forced");
            TablePackTests.undoAndAutoPayPreview();   // undo + its labels as on the PC
            CastBackTests.backOutEverywhere();        // R18 cast Back
            System.setProperty("mtgar.undoCapMb", "1");
            List<String> notes = new ArrayList<>();
            ScriptPolicy you = new ScriptPolicy(List.of()) {
                int step = 0;
                @Override
                protected JsonObject decide(JsonObject d) {
                    JsonObject r = new JsonObject();
                    r.addProperty("seq", d.get("seq").getAsInt());
                    if (!"priority".equals(str(d, "kind"))) return choose(d, List.of(0));
                    if (step == 0) { step = 1; r.add("choose", TablePackTests.ids(d, "Tap for mana: Forest")); return r; }
                    notes.add(String.valueOf(d.get("undo")));
                    r.addProperty("concede", true);
                    return r;
                }
            };
            LiveTests.game("table-undo.state", you, LiveTests.policy());
            System.out.println("  undo over the cap: " + notes);
            check(!notes.isEmpty() && notes.get(0).contains("\"can\":false") && notes.get(0).contains("memory"),
                    "over the memory cap undo pauses with a reason: " + notes);
        } finally {
            if (oldSmall == null) System.clearProperty("mtgar.smallHeapMb"); else System.setProperty("mtgar.smallHeapMb", oldSmall);
            if (oldCap == null) System.clearProperty("mtgar.undoCapMb"); else System.setProperty("mtgar.undoCapMb", oldCap);
        }
    }

    /** Debug: -D{prop}=FILE.hprof writes a heap dump (live objects) there. */
    static void dumpHeap(String prop) {
        String file = System.getProperty(prop);
        if (file == null || file.isBlank()) return;
        try {
            var bean = java.lang.management.ManagementFactory.newPlatformMXBeanProxy(java.lang.management.ManagementFactory.getPlatformMBeanServer(),
                    "com.sun.management:type=HotSpotDiagnostic", com.sun.management.HotSpotDiagnosticMXBean.class);
            java.nio.file.Files.deleteIfExists(java.nio.file.Path.of(file));
            bean.dumpHeap(file, true);
            System.out.println("  heap dump: " + file);
        } catch (Exception e) {
            System.out.println("  heap dump failed: " + e);
        }
    }

    static JsonObject podLean(List<ScriptPolicy> policies, long seed, int maxTurns) throws Exception {
        List<LiveGame.Seat> seats = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            ScriptPolicy p = policies.get(i);
            seats.add(new LiveGame.Seat(LiveTests.POD_NAMES.get(i), LiveTests.POD_DECKS.get(i), p == null ? null : LiveTests.connect(p)));
        }
        return LiveGame.play(LiveTests.decksDir(), seats, seed, null, forge.game.GameType.Commander, maxTurns, 1800);
    }

    static void check(boolean ok, String what) { LiveTests.check(ok, what); }
}
