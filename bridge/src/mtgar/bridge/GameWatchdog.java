// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.Collection;

import com.google.common.eventbus.Subscribe;

import forge.game.Game;
import forge.game.GameEndReason;
import forge.game.event.GameEvent;
import forge.game.event.GameEventSpellResolved;
import forge.game.event.GameEventTurnPhase;
import forge.game.player.Player;
import forge.game.zone.ZoneType;

/**
 * R14 engine: the game must never freeze on the AI or on an endless loop. Forge's AI keeps to its own time budget
 * (Game.AI_TIMEOUT, checked inside its decision loops), but nothing stops a game whose engine thread stops moving or
 * that spins in a mandatory loop. This watchdog runs beside each live game; time a person spends on a decision
 * (Decider.waitingSince) never counts.
 *
 *   - Stall: no game event for STALL_NOTICE_MS while no person is deciding: every bridge seat gets a notice ("An AI
 *     player is taking a long time..."); after STALL_END_MS the game is ended as a draw with a clear message
 *     (Forge stops at its next check; LiveGame.play gives up waiting STALL_ABANDON_MS later, so the table never hangs).
 *   - Endless loop: more than LOOP_RESOLUTIONS stack resolutions in ONE step with no decision asked of any person
 *     (only the AI or mandatory triggers are acting) for over LOOP_MS, AND the board keeps coming back to the same few
 *     states (R15 boards-a: a long but finite chain, e.g. 250 death triggers that each drain a life, changes the board
 *     every time and is left alone): a draw (rule 104.4b, a mandatory loop no one can stop), with a message. A loop that
 *     never repeats a state (it grows) is still stopped after LOOP_RESOLUTIONS x 10 resolutions and LOOP_MS x 5.
 *   - Stuck (0.3.3, E-1): somebody left the game, no game event for STUCK_MS, no question is open, and the game's thread was
 *     outside Forge's AI in STUCK_LOOKS looks: a loop that waits for the player who left. No word about an AI; the game is
 *     stopped. Who left has conceded, for the others it doesn't count ("stuck"). The same after STALL_END_MS for a loop with
 *     events, when no priority, step or resolution came in all that time.
 *   - A very big board (0.3.3, GitHub issue 6): an attack with thousands of tokens is worked out for minutes, and no AI is thinking.
 *     After BIG_MS without a question every seat is told that the game is still working, again 4 x BIG_MS later, then every
 *     10 x BIG_MS (counted from the last time it was said, so your answers in between don't bring it back sooner). No AI is
 *     blamed, and while no AI is thinking the two limits that stop a game wait BIG_PATIENCE times as long.
 * Every event is logged to stderr ("[watchdog] ...").
 */
final class GameWatchdog {
    // limits (system properties so tests can shorten them; read per game)
    private final long STALL_NOTICE_MS = Long.getLong("mtgar.watchdog.noticeMs", 120_000);
    private final long STALL_END_MS = Long.getLong("mtgar.watchdog.endMs", 600_000);
    private static final long STALL_ABANDON_MS = 60_000;
    private final long STUCK_MS = Long.getLong("mtgar.watchdog.stuckMs", 180_000);   // 0.3.3 (E-1)
    private static final int STUCK_LOOKS = 10;
    private final long BIG_MS = Long.getLong("mtgar.watchdog.bigMs", 6_000);
    private final int BIG_BOARD = Integer.getInteger("mtgar.watchdog.bigBoard", 500);   // permanents
    private static final int BIG_PATIENCE = 3;
    private final int LOOP_RESOLUTIONS = Integer.getInteger("mtgar.watchdog.loopResolutions", 3000);
    private final long LOOP_MS = Long.getLong("mtgar.watchdog.loopMs", 60_000);

    private final Game game;
    private final Collection<Decider> deciders;
    private volatile long lastEvent = System.currentTimeMillis();
    private volatile long stepStart = System.currentTimeMillis();
    private volatile int stepResolutions = 0;
    private volatile long stepDecisions = 0;
    /** R15 boards-a: the board states (life, poison, zone sizes, stack size) seen since the step's counter last reset. */
    private final java.util.Set<Long> stepStates = new java.util.HashSet<>();
    private volatile boolean noticeSent = false;
    private volatile long endedAt = 0;
    volatile String endedBecause = null;
    volatile Thread gameThread = null;            // 0.3.3 (E-1): set by LiveGame, null = not known
    volatile boolean stuck = false;               // ended because of a player who left
    private volatile long lastMove = System.currentTimeMillis();   // the last priority, step or resolution
    private volatile int looks = 0;               // looks since the last event that found the game's thread outside the AI
    private volatile boolean stopped = false;
    static volatile long testAhead = 0;           // tests: how far the clock jumped, as after the PC slept
    private static long now() { return System.currentTimeMillis() + testAhead; }
    private Thread thread;

    GameWatchdog(Game game, Collection<Decider> deciders) {
        this.game = game;
        this.deciders = deciders;
    }

    /** R19 pause: time the game was held paused (Pause / Play, Watch the AI's Pause), all seats; the loop timer leaves it out. */
    private long pausedMs() {
        long n = 0;
        for (Decider d : deciders) n += d.pausedTotalMs;
        return n;
    }

    private volatile long stepPausedMs = 0;

    private long decisions() {
        long n = 0;
        for (Decider d : deciders) n += d.choicesAsked;   // 0.3.3 (A138: your own Worldgorger Dragon + Animate Dead never became a draw: each loop asked the order of your returning lands, which can't end it)
        return n;
    }

    @Subscribe
    public void onGameEvent(GameEvent event) {
        long now = now();
        lastEvent = now;
        looks = 0;
        if (event instanceof GameEventTurnPhase || event instanceof GameEventSpellResolved || event instanceof forge.game.event.GameEventPlayerPriority) lastMove = now;
        if (noticeSent) noticeSent = false;   // it moves again
        if (event instanceof GameEventTurnPhase) {
            stepStart = now;
            stepPausedMs = pausedMs();   // R19 pause
            stepResolutions = 0;
            stepDecisions = decisions();
            stepStates.clear();
        } else if (event instanceof GameEventSpellResolved) {
            checkMemory();   // R15 boards-b
            if (decisions() != stepDecisions) {   // a person took part: their loop, their choice
                stepDecisions = decisions();
                stepResolutions = 0;
                stepStart = now;
                stepPausedMs = pausedMs();   // R19 pause
                stepStates.clear();
            }
            stepResolutions++;
            if (stepStates.size() < 100_000) stepStates.add(boardState());   // R15 boards-a
            // R15 boards-a: a real endless loop keeps returning to the same few board states (each seen 4+ times on
            // average); a long finite chain changes the board every time. A loop that never repeats is stopped later.
            boolean repeating = stepStates.size() * 4L <= stepResolutions;
            long stepMs = now - stepStart - (pausedMs() - stepPausedMs);   // R19 pause: time held paused does not count
            boolean longPast = stepResolutions > LOOP_RESOLUTIONS * 10L && stepMs > LOOP_MS * 5;
            if (stepResolutions > LOOP_RESOLUTIONS && stepMs > LOOP_MS && (repeating || longPast) && endedBecause == null) {
                end("An endless loop that no one can stop (" + stepResolutions + " stack resolutions in one step): the game is a draw (rule 104.4b)");
            }
        }
    }

    /** 0.3.3 (SG-1): the main game hears nothing while a subgame is played: a new step there shows that it moves. */
    final class InSubgame {
        @Subscribe
        public void on(GameEventTurnPhase e) {
            lastEvent = lastMove = busySince = now();
            looks = 0;
            noticeSent = false;
        }
    }

    /** R15 boards-a: a cheap fingerprint of the board (every player's life, poison and zone sizes, the stack size). */
    private long boardState() { return boardState(game); }

    static long boardState(Game game) {
        long h = game.getStack().size();
        try {
            for (Player p : game.getPlayers()) {
                h = h * 31 + p.getLife();
                h = h * 31 + p.getPoisonCounters();
                for (ZoneType z : LOOP_ZONES) h = h * 31 + p.getZone(z).size();
            }
        } catch (RuntimeException e) {
            // only a hint
        }
        return h;
    }

    private static final ZoneType[] LOOP_ZONES = { ZoneType.Hand, ZoneType.Library, ZoneType.Graveyard, ZoneType.Battlefield, ZoneType.Exile, ZoneType.Command };

    // R15 boards-b: memory guard. A huge board can exhaust the heap inside Forge: Kiki-Jiki + Zealous Conscripts to 1,000
    // hasty tokens, then their 1,000 end-step sacrifice triggers each copy the whole battlefield as "last known information"
    // -> OutOfMemoryError at 2 GB, and the packaged app runs with -XX:+ExitOnOutOfMemoryError (ProliferateMain), so the
    // whole app would close mid-game. Checked every MEM_EVERY stack resolutions: live heap after the last old-generation
    // GC above MEM_FRACTION of the maximum while at least MEM_MIN_PERMANENTS permanents are out = a draw with a message.
    private final double MEM_FRACTION = Double.parseDouble(System.getProperty("mtgar.watchdog.memFraction", "0.85"));
    // R15 engine-leftovers: a calm early word at MEM_WARN_FRACTION (once per game), so the end never comes as a surprise
    private final double MEM_WARN_FRACTION = Double.parseDouble(System.getProperty("mtgar.watchdog.memWarnFraction", "0.65"));
    private boolean memWarned = false;
    private final int MEM_MIN_PERMANENTS = Integer.getInteger("mtgar.watchdog.memMinPermanents", Platform.ANDROID ? 120 : 300);   // R21 android: a phone heap is ~4x smaller
    private static final int MEM_EVERY = 10;
    private int memChecks = 0;
    // R25 android-crash: no java.lang.management type may appear in this class's own fields or signatures. On Android
    // (ART) the class failed to link ("NoClassDefFoundError: Failed resolution of MemoryPoolMXBean") and every game ended
    // at once. The PC-only bean lives in OldGen, which is loaded only when not on Android.
    private static final boolean HAS_OLD_GEN = !Platform.ANDROID && OldGen.available();

    /** PC only (HotSpot): the old-generation pool, measured after its last GC. Never loaded on Android. */
    private static final class OldGen {
        private static final java.lang.management.MemoryPoolMXBean POOL = find();

        private static java.lang.management.MemoryPoolMXBean find() {
            try {
                for (java.lang.management.MemoryPoolMXBean p : java.lang.management.ManagementFactory.getMemoryPoolMXBeans()) {
                    String n = p.getName().toLowerCase();
                    if (p.getType() == java.lang.management.MemoryType.HEAP && p.isCollectionUsageThresholdSupported()
                            && (n.contains("old") || n.contains("tenured"))) return p;
                }
            } catch (RuntimeException | Error e) {
                // no management beans: no guard
            }
            return null;
        }

        static boolean available() {
            try {
                return POOL != null;
            } catch (Throwable e) {
                return false;
            }
        }

        /** Bytes in use after the last old-generation GC, or -1. */
        static long usedAfterGc() {
            java.lang.management.MemoryUsage u = POOL.getCollectionUsage();
            return u == null ? -1 : u.getUsed();
        }
    }

    /** R21 android: when this process last asked for a full GC to measure the live heap (Android has no memory beans). */
    private static volatile long lastAndroidGc = 0;

    /**
     * R21 android (docs/ANDROID-PLAN.md A6): Android has no java.lang.management, so the live heap is measured from
     * Runtime: used = total - free; only when that looks high, one System.gc() (at most every 5 s) and measure again.
     */
    private static long androidLiveHeap(long max, double low) {
        Runtime rt = Runtime.getRuntime();
        long used = rt.totalMemory() - rt.freeMemory();
        if (used < max * low) return used;
        long now = System.currentTimeMillis();
        if (now - lastAndroidGc < 5000) return used;
        lastAndroidGc = now;
        System.gc();
        return rt.totalMemory() - rt.freeMemory();
    }

    private void checkMemory() {
        if ((!HAS_OLD_GEN && !Platform.ANDROID) || endedBecause != null || ++memChecks % MEM_EVERY != 0) return;
        try {
            long max = Runtime.getRuntime().maxMemory();
            long liveUsed;
            if (HAS_OLD_GEN) {
                liveUsed = OldGen.usedAfterGc();
                if (liveUsed < 0) return;
            } else {
                liveUsed = androidLiveHeap(max, Math.min(MEM_FRACTION, MEM_WARN_FRACTION));
            }
            if (max == Long.MAX_VALUE || liveUsed < max * Math.min(MEM_FRACTION, MEM_WARN_FRACTION)) return;
            int permanents = game.getCardsIn(ZoneType.Battlefield).size();
            if (permanents < MEM_MIN_PERMANENTS) return;
            if (liveUsed < max * MEM_FRACTION) {   // R15 engine-leftovers: warn once, calmly
                if (!memWarned) {
                    memWarned = true;
                    tell("This board is getting very big (" + permanents + " permanents) and uses most of the memory set aside"
                            + " for the game. You can keep playing; if it grows much more, the game will end as a draw to keep the app running.");
                    // 0.3.3 (endgame audit #5): a repeating loop ran straight past this warning into the draw: pause it
                    for (Decider d : deciders) d.stopLoopForMemory();
                }
                return;
            }
            // R15 engine-leftovers: calmer words (was "The board got too big for this computer's memory (...): the game was
            // ended as a draw")
            end("This board grew too big for this " + (Platform.ANDROID ? "device" : "computer") + "'s memory (" + permanents + " permanents, " + liveUsed / (1024 * 1024)
                    + " of " + max / (1024 * 1024) + " MB). To keep the app running, the game ends here as a draw");
        } catch (RuntimeException e) {
            // only a guard
        }
    }

    /** True while a person is deciding (their time never counts). */
    private boolean someoneDeciding() {
        for (Decider d : deciders) if (d.waitingSince != 0) return true;
        return false;
    }

    private boolean someoneLeft() {
        for (Decider d : deciders) if (d.hasConceded()) return true;
        return false;
    }

    /** Is a thread with this stack thinking for an AI player? */
    static boolean inAi(StackTraceElement[] stack) {
        for (StackTraceElement e : stack) if (e.getClassName().startsWith("forge.ai.")) return true;
        return false;
    }

    /** Is it an AI player the game waits for right now? Not known = no. */
    private boolean aiThinks() {
        Thread gt = gameThread;
        return gt != null && inAi(gt.getStackTrace());
    }

    void start() {
        thread = new Thread(() -> {
            while (!stopped && !game.isGameOver()) {
                long before = now();
                try {
                    Thread.sleep(Math.min(2000, STUCK_MS / STUCK_LOOKS / 4));
                } catch (InterruptedException e) {
                    return;
                }
                // 0.3.3 (E-1): or the PC slept; that time is nobody's either
                if (someoneDeciding() || now() - before > 10_000) { lastEvent = lastMove = busySince = now(); looks = 0; continue; }
                long idle = now() - lastEvent;
                // 0.3.3 (E-1): somebody left, and the game's thread is busy with something else than an AI player's choice
                Thread gt = gameThread;
                int patience = bigBoard() && !aiThinks() ? BIG_PATIENCE : 1;   // an AI that hangs is ended as before
                boolean noMove = now() - lastMove > STALL_END_MS * patience;
                boolean look = gt != null && gt.isAlive() && (noMove || idle > Math.min(STALL_NOTICE_MS, STUCK_MS) / 2) && someoneLeft();
                boolean other = look && !inAi(gt.getStackTrace());
                if (other) looks++;
                else if (look) looks = 0;   // an AI player is thinking after all
                boolean silent = looks >= STUCK_LOOKS;
                if ((silent && idle > STUCK_MS * patience || noMove && other) && endedBecause == null) {
                    stuck = true;
                    end("The game got stuck after a player left or was out, so it was stopped. It doesn't count for those who were still playing");
                }
                String busy = other || endedBecause != null ? null : longStep(now());   // 0.3.3 (F-5)
                if (busy != null) light("notice", busy);
                if (idle > STALL_NOTICE_MS && !noticeSent && !silent && !other) {   // other: this very look found no AI thinking
                    noticeSent = true;
                    light("notice", gameThread == null || aiThinks() ? "An AI player is taking a long time (" + idle / 1000 + " s). The game goes on as soon as it decides."
                            : "The game is still working on this step (" + idle / 1000 + " s so far). It goes on by itself.");   // GitHub issue 6: your own big attack
                }
                if (idle > STALL_END_MS * patience && endedBecause == null) {
                    end((gameThread == null || aiThinks() ? "An AI player" : "The game") + " stopped responding for " + idle / 60000 + " minutes: the game was ended as a draw");
                }
            }
        }, "game-watchdog");
        thread.setDaemon(true);
        thread.start();
    }

    // 0.3.3 (F-5): since when nobody was asked anything (your last answer), and the turn this was said in
    private volatile long busySince = System.currentTimeMillis();
    private int busyToldTurn = -1;

    /**
     * 0.3.3 (F-5: an AI can think for minutes on a big board and you weren't told, because something small happens every few
     * seconds, so the stall timer above starts again): what to say when one step has gone on for STALL_NOTICE_MS without a
     * question to you, once a turn, else null. Pauses, the opponent pace's waits and a loop or combo you let run don't count.
     * It says "the AI", so it waits for a look that finds one thinking (every 2 s), and a loop is nobody's thinking: your own
     * Worldgorger Dragon + Animate Dead, whose orders are kept and not asked, was called the AI's (F-5, A138).
     */
    String longStep(long now) {
        try {
            for (Decider d : deciders) if (d.loop.running() || d.cycle.running()) { busySince = now; return null; }
            int kept = 0;
            for (Decider d : deciders) kept += d.ordersKept;
            if (kept != keptSeen) { keptSeen = kept; busySince = now; return null; }
            long held = pausedMs() + pacedMs();
            long since = Math.max(stepStart, busySince);
            if (since != busyFrom) { busyFrom = since; busyHeld = held; }
            long busy = now - since - (held - busyHeld);
            boolean loops = stepResolutions > 100 && stepStates.size() * 4L <= stepResolutions;   // the same few boards again and again
            if (busy > BIG_MS && now - bigSaidAt > bigGap && !loops && gameThread != null && endedBecause == null && bigBoard() && !aiThinks()) {
                bigGap = since == bigSince ? 10 * BIG_MS : 4 * BIG_MS;   // the page shows it for 5 s only
                bigSince = since;
                bigSaidAt = now;
                light("info", "This board is very big, so the game is still working on this step. It goes on by itself.");
            }
            int turn = game.getPhaseHandler().getTurn();
            if (busy <= STALL_NOTICE_MS || turn == busyToldTurn || endedBecause != null) return null;
            if (loops) return null;
            // 0.3.3 (E-1): a loop that waits for who left, with an event now and then: no AI's fault. The game's thread not known: only then a guess
            if ((gameThread != null || someoneLeft()) && !aiThinks()) return null;
            busyToldTurn = turn;
            noticeSent = true;   // not the other notice as well
            return "The AI has a lot to work out on this board (" + busy / 1000 + " s so far in this step). The game goes on as soon as it is done.";
        } catch (RuntimeException e) {
            return null;   // the game is changing: the next check says it
        }
    }
    private long busyFrom = -1, busyHeld = 0;
    private long bigSince = -1, bigSaidAt = 0, bigGap = 0;   // the wait it was last said in, when, and how long it rests

    private boolean bigBoard() {
        try {
            int n = 0;
            for (Player p : game.getPlayers()) n += p.getZone(ZoneType.Battlefield).size();
            return n >= BIG_BOARD;
        } catch (RuntimeException e) {
            return false;   // the game is changing: the next look says it
        }
    }
    private int keptSeen = 0;

    private long pacedMs() {
        long n = 0;
        for (Decider d : deciders) n += d.pacedTotalMs;
        return n;
    }

    private void end(String why) {
        endedBecause = why;
        endedAt = System.currentTimeMillis();
        System.err.println("[watchdog] " + why);
        tell(why);
        try {
            game.setGameOver(GameEndReason.Draw);
        } catch (RuntimeException e) {
            System.err.println("[watchdog] could not end the game: " + e);
        }
    }

    /** The game thread did not stop after the watchdog ended the game: LiveGame.play should stop waiting for it. */
    boolean abandoned() {
        return endedAt > 0 && System.currentTimeMillis() - endedAt > (stuck ? 3000 : STALL_ABANDON_MS);
    }

    /** From this thread while the game's own thread is busy: sent as it is. Decider.note may build the board first, which only the game's thread may do. */
    private void light(String type, String text) {
        System.err.println("[watchdog] " + text);
        for (Decider d : deciders) {
            com.google.gson.JsonObject m = new com.google.gson.JsonObject();
            m.addProperty("type", type);
            m.addProperty("text", text);
            try {
                d.sendLight(m);
            } catch (RuntimeException e) {
                // a seat that is gone
            }
        }
    }

    private void tell(String text) {
        System.err.println("[watchdog] " + text);
        for (Decider d : deciders) {
            try {
                d.note("notice", text);
            } catch (RuntimeException e) {
                // a seat that is gone
            }
        }
    }

    void stop() {
        stopped = true;
        if (thread != null) thread.interrupt();
    }
}
