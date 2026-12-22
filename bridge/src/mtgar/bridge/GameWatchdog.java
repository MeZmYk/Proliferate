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
 * Every event is logged to stderr ("[watchdog] ...").
 */
final class GameWatchdog {
    // limits (system properties so tests can shorten them; read per game)
    private final long STALL_NOTICE_MS = Long.getLong("mtgar.watchdog.noticeMs", 120_000);
    private final long STALL_END_MS = Long.getLong("mtgar.watchdog.endMs", 600_000);
    private static final long STALL_ABANDON_MS = 60_000;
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
    private volatile boolean stopped = false;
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
        for (Decider d : deciders) n += d.decisionsAsked;
        return n;
    }

    @Subscribe
    public void onGameEvent(GameEvent event) {
        long now = System.currentTimeMillis();
        lastEvent = now;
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

    /** R15 boards-a: a cheap fingerprint of the board (every player's life, poison and zone sizes, the stack size). */
    private long boardState() {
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

    void start() {
        thread = new Thread(() -> {
            while (!stopped && !game.isGameOver()) {
                try {
                    Thread.sleep(2000);
                } catch (InterruptedException e) {
                    return;
                }
                if (someoneDeciding()) { lastEvent = System.currentTimeMillis(); continue; }
                long idle = System.currentTimeMillis() - lastEvent;
                if (idle > STALL_NOTICE_MS && !noticeSent) {
                    noticeSent = true;
                    tell("An AI player is taking a long time (" + idle / 1000 + " s). The game goes on as soon as it decides.");
                }
                if (idle > STALL_END_MS && endedBecause == null) {
                    end("An AI player stopped responding for " + idle / 60000 + " minutes: the game was ended as a draw");
                }
            }
        }, "game-watchdog");
        thread.setDaemon(true);
        thread.start();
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
        return endedAt > 0 && System.currentTimeMillis() - endedAt > STALL_ABANDON_MS;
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
