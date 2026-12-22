// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import com.google.gson.JsonObject;

import forge.game.Game;
import forge.game.player.Player;
import forge.util.AITimeoutTracker;

/**
 * R19 pause (owner: "I'm trying to talk to you right now but the AI keeps playing in the background"): Pause / Play for a
 * normal game, the same idea as Watch the AI's Pause (WatchMode). One per game with at least one person's seat.
 *
 *   - Who may pause: the HOST only, i.e. the first person's seat of the game (seat 1: the app's own player; in a game with
 *     friends, the one who hosts it). Friends' seats can't pause; everyone sees "Paused by <host>". A vs-AI game has only
 *     the host. Asked as {"type":"settings","smartStops":{"pause":true|false}} (LiveGame's settings sink).
 *   - What it does: the game thread waits at its next game event (Decider.onGameEvent, before anything is sent), so the
 *     AIs' turns, attacks and responses stop until Play. A question already open to a person stays open (the game is
 *     waiting for them anyway); their answer runs until the next event, then the game holds.
 *   - Never inside an AI's timed decision: while Forge's AI time budget (AITimeoutTracker) is running on the game thread, or
 *     any AI of this game has a decision session open, the hold waits for the next event, so a pause never eats an AI's
 *     thinking time (it would cut its decision short).
 *   - No timer counts paused time: the holding seat counts as "a person is deciding" (Decider.waitingSince: the
 *     GameWatchdog's stall timer skips it), its pausedTotalMs grows (the watchdog's endless-loop timer subtracts it), and
 *     a presentation pause owed when the hold began is moved later by the time held (Decider.shiftPace).
 *   - Every seat is told at once: {"type":"pause","paused":true,"by":"<host name>"} (light, no state), and while paused
 *     every state carries "pause":{"paused":true,"by":"<host name>"} (a reload or a friend joining sees it).
 *   - Ends at once when the app stops the game (release(channel)) or the game is over.
 */
final class GamePause {

    /** Weak keys AND weak values: a pause holds its seats' Deciders, which hold their channels (a strong value would keep the key). */
    private static final Map<Channel, java.lang.ref.WeakReference<GamePause>> BY_HOST = Collections.synchronizedMap(new WeakHashMap<>());

    /** The pause of the game whose host seat talks over this channel (null if none). */
    static GamePause of(Channel hostChannel) {
        java.lang.ref.WeakReference<GamePause> r = hostChannel == null ? null : BY_HOST.get(hostChannel);
        return r == null ? null : r.get();
    }

    /** The app stops the game (or the host leaves): a held game goes on at once, so it can end. */
    static void release(Channel hostChannel) {
        GamePause p = of(hostChannel);
        if (p != null) p.stop();
    }

    private final Object lock = new Object();
    private final List<Decider> seats = new ArrayList<>();
    private Decider host;
    private volatile boolean paused = false, stopped = false;
    private volatile Game game;

    /** A person's seat of this game; the first one added is the host. */
    synchronized void add(Decider d, Channel channel) {
        seats.add(d);
        if (host == null) {
            host = d;
            BY_HOST.put(channel, new java.lang.ref.WeakReference<>(this));
        }
        d.pause = this;
    }

    void bind(Game g) { game = g; }

    boolean isPaused() { return paused; }

    String hostName() {
        Decider h = host;
        Player p = h == null ? null : h.player();
        return p == null ? "the host" : p.getName();
    }

    /**
     * A seat asks for Pause (true) or Play (false). Only the host may; returns whether it changed anything. Any thread: every
     * seat gets the light "pause" message at once; the game thread picks the change up at its next event.
     */
    boolean request(Decider from, boolean pause) {
        if (from == null || from != host) return false;
        Game g = game;
        if (pause && (stopped || (g != null && g.isGameOver()))) return false;
        if (paused == pause) return false;
        paused = pause;
        synchronized (lock) { lock.notifyAll(); }
        tell(pause);
        return true;
    }

    /** {"type":"pause","paused":p,"by":host} to every seat, at once. */
    private void tell(boolean p) {
        JsonObject m = new JsonObject();
        m.addProperty("type", "pause");
        m.addProperty("paused", p);
        m.addProperty("by", hostName());
        List<Decider> all;
        synchronized (this) { all = new ArrayList<>(seats); }
        for (Decider d : all) {
            try {
                d.sendLight(m);
            } catch (RuntimeException e) {
                // a seat that is gone
            }
        }
    }

    /** The game is over (LiveGame): a game that ended while paused tells every seat it is not paused any more. */
    void finish() {
        boolean was = paused;
        stop();
        if (was) tell(false);
    }

    /** Settings from a seat (LiveGame's sink): {"pause":true|false}. */
    void apply(Decider from, JsonObject smartStops) {
        if (smartStops == null || !smartStops.has("pause") || !smartStops.get("pause").isJsonPrimitive()) return;
        try {
            request(from, smartStops.get("pause").getAsBoolean());
        } catch (RuntimeException e) {
            // not a boolean: ignored
        }
    }

    private void stop() {
        stopped = true;
        paused = false;
        synchronized (lock) { lock.notifyAll(); }
    }

    /** "pause" on a state while paused (any seat). Game thread. */
    void decorate(JsonObject state) {
        if (!paused || state == null) return;
        JsonObject p = new JsonObject();
        p.addProperty("paused", true);
        p.addProperty("by", hostName());
        state.add("pause", p);
    }

    /**
     * True while an AI of this game is inside a timed decision (its time budget runs on the clock): holding there would use
     * up its thinking time. Forge's AI decides on the game thread, so the thread's own armed deadline tells it; the
     * per-player sessions cover the moments between a session's begin and its arm.
     */
    static boolean aiDeciding(Game g) {
        try {
            if (AITimeoutTracker.remainingNanos() != Long.MAX_VALUE) return true;
            if (g == null) return false;
            for (Player p : g.getPlayers()) if (AITimeoutTracker.isActive(AITimeoutTracker.key(g.getId(), p.getId()))) return true;
        } catch (RuntimeException e) {
            // only a guard
        }
        return false;
    }

    /** At every game event of every seat, on the game thread, before anything is sent: hold here while paused. */
    void gate(Decider d, Game g) {
        if (!paused || stopped || g == null || g.isGameOver() || g.getAction().isEnteringTogether()) return;   // tokens entering together: when all are there
        if (aiDeciding(g)) return;   // the next event outside the AI's timed decision holds instead
        List<Decider> all;
        synchronized (this) { all = new ArrayList<>(seats); }
        for (Decider s : all) {
            try {
                s.pushState("Paused");   // every seat sees the board as it is, with "pause" on the state
            } catch (RuntimeException e) {
                // a seat that is gone
            }
        }
        long t0 = System.currentTimeMillis();
        d.waitingSince = t0;   // the stall watchdog never counts a held game
        try {
            while (paused && !stopped && !g.isGameOver()) {
                synchronized (lock) {
                    if (paused && !stopped) {
                        try { lock.wait(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
                    }
                }
            }
        } finally {
            d.waitingSince = 0;
            long held = System.currentTimeMillis() - t0;
            d.pausedTotalMs += held;
            for (Decider s : all) s.shiftPace(t0, held);
        }
    }

    /** Tests: the host seat. */
    Decider host() { return host; }
}
