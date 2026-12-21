// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * R18 watch ("Watch the AI"): seat 1 is Forge's AI and the client only watches (WatchMode). Registered in LiveTests.
 *   watchGameVsTwo  - a 3-seat Commander game: the client gets the watched seat's hand on its states, "state.watch",
 *                     opponents' hands only with Show all hands, captions of what the watched AI decided, a gameOver,
 *                     and never one decision; the game ends by the turn cap and its engine thread ends.
 *   watchPauseLeave - the same at Normal speed: Pause holds the game (nothing is sent while paused), Leave ends it as a
 *                     draw at once, from the paused state, and the engine thread ends.
 */
final class WatchTests {
    private WatchTests() {}

    static final String ME = "Your AI";

    /** Messages the client side received, in order, read on their own thread until gameOver (or the channel closes). */
    static final class Collector {
        final List<JsonObject> got = Collections.synchronizedList(new ArrayList<>());
        final AtomicBoolean over = new AtomicBoolean();
        final Thread thread;

        Collector(QueueChannel client) {
            thread = new Thread(() -> {
                while (true) {
                    JsonObject m = client.receive();
                    if (m == null) return;
                    got.add(m);
                    if ("gameOver".equals(ScriptPolicy.str(m, "type"))) { over.set(true); return; }
                }
            }, "watch-test-client");
            thread.setDaemon(true);
            thread.start();
        }

        List<JsonObject> snapshot() { synchronized (got) { return new ArrayList<>(got); } }
    }

    static JsonObject player(JsonObject state, String name) {
        if (state == null || !state.has("players")) return null;
        for (JsonElement e : state.getAsJsonArray("players")) {
            JsonObject p = e.getAsJsonObject();
            if (name.equals(ScriptPolicy.str(p, "name"))) return p;
        }
        return null;
    }

    static int gameThreads() {
        int n = 0;
        for (Thread t : Thread.getAllStackTraces().keySet()) if (t.isAlive() && t.getName().startsWith("Game-live-")) n++;
        return n;
    }

    static List<LiveGame.Seat> seats(Channel watched) {
        List<LiveGame.Seat> seats = new ArrayList<>();
        seats.add(new LiveGame.Seat(ME, "Mutant Menace", watched));
        seats.add(new LiveGame.Seat("Alice", "The Fantastic Four", null));
        seats.add(new LiveGame.Seat("Bob", "Science!", null));
        return seats;
    }

    static void watchGameVsTwo() throws Exception {
        int threadsBefore = gameThreads();
        QueueChannel[] pair = QueueChannel.pair();
        WatchMode w = WatchMode.register(pair[0]);
        w.apply(JsonParser.parseString("{\"watch\":{\"speed\":\"instant\",\"showHands\":true}}").getAsJsonObject());
        Collector c = new Collector(pair[1]);
        long t0 = System.currentTimeMillis();
        JsonObject result = LiveGame.play(LiveTests.decksDir(), seats(pair[0]), 7, null, forge.game.GameType.Commander, 6, 600);
        c.thread.join(10000);
        List<JsonObject> got = c.snapshot();
        System.out.println("  watch vs 2: " + got.size() + " messages, " + (System.currentTimeMillis() - t0) + " ms, winner="
                + ScriptPolicy.str(result, "winner") + " turns=" + result.get("turns") + " draw=" + result.get("draw"));

        long decisions = got.stream().filter(m -> "decision".equals(ScriptPolicy.str(m, "type"))).count();
        LiveTests.check(decisions == 0, "the viewer is never asked anything (got " + decisions + " decisions)");
        LiveTests.check(c.over.get(), "the client got a gameOver");
        LiveTests.check(got.stream().anyMatch(m -> m.has("state") && ME.equals(ScriptPolicy.str(m.getAsJsonObject("state"), "you"))),
                "the states are from the watched seat's point of view");
        LiveTests.check(got.stream().anyMatch(m -> {
                    JsonObject p = m.has("state") ? player(m.getAsJsonObject("state"), ME) : null;
                    return p != null && p.has("hand") && p.getAsJsonArray("hand").size() > 0
                            && p.getAsJsonArray("hand").get(0).getAsJsonObject().has("name");
                }), "the watched seat's hand is on the states, face up");
        LiveTests.check(got.stream().anyMatch(m -> m.has("state") && m.getAsJsonObject("state").has("watch")
                        && ME.equals(ScriptPolicy.str(m.getAsJsonObject("state").getAsJsonObject("watch"), "seat"))),
                "states carry \"watch\" with the watched seat");
        LiveTests.check(got.stream().anyMatch(m -> {
                    JsonObject p = m.has("state") ? player(m.getAsJsonObject("state"), "Alice") : null;
                    return p != null && p.has("hand") && p.has("handRevealed");
                }), "Show all hands: an opponent's hand is on the states");
        LiveTests.check(got.stream().anyMatch(m -> "watch".equals(ScriptPolicy.str(m, "type")) && "keep".equals(ScriptPolicy.str(m, "kind"))),
                "a caption says how many cards the AI kept");
        long captions = got.stream().filter(m -> "watch".equals(ScriptPolicy.str(m, "type"))).count();
        LiveTests.check(captions >= 3, "captions of the watched AI's decisions (" + captions + ")");
        LiveTests.check(got.stream().filter(m -> "watch".equals(ScriptPolicy.str(m, "type")))
                        .allMatch(m -> ME.equals(ScriptPolicy.str(m, "player")) && m.has("caption")),
                "every caption is about the watched seat and has text");
        got.stream().filter(m -> "watch".equals(ScriptPolicy.str(m, "type"))).limit(12)
                .forEach(m -> System.out.println("    caption t" + m.get("turn") + ": " + ScriptPolicy.str(m, "caption")
                        + (m.has("why") ? "  [" + ScriptPolicy.str(m, "why") + "]" : "")
                        + (m.has("targets") ? " -> " + m.get("targets") : "")));
        LiveTests.check(result.has("turns"), "a result");
        Thread.sleep(500);
        LiveTests.check(gameThreads() <= threadsBefore, "the game's engine thread ended");
    }

    /**
     * 0.3.3 (Discord #bug-reports, MythNight: "Watch AI play it" with Strong AI, "our hands keep on changing ... it feels two
     * or three games got mixed into one"). Strong AI tries its moves on copies of the game (Forge's GameCopier), and the
     * copier kept the watched seat's lobby player, so every copy re-attached the watched Decider to itself: the viewer was
     * sent the simulated games. Here: a watched game with Strong AI, sampled while it runs; the watched seat must only ever
     * be bound to the real game, and every state it sends must be about that one game (turn never goes back).
     */
    static void watchStrongAiRealGame() throws Exception {
        int threadsBefore = gameThreads();
        QueueChannel[] pair = QueueChannel.pair();
        WatchMode w = WatchMode.register(pair[0]);
        w.apply(JsonParser.parseString("{\"watch\":{\"speed\":\"instant\",\"showHands\":true}}").getAsJsonObject());
        Collector c = new Collector(pair[1]);
        JsonObject[] result = new JsonObject[1];
        Throwable[] failed = new Throwable[1];
        Thread game = new Thread(() -> {
            try {
                result[0] = LiveGame.play(LiveTests.decksDir(), seats(pair[0]), 7, null, forge.game.GameType.Commander, 4, 600,
                        new Shortcuts.Options(false, false, 3, true));   // Strong AI (Forge's look-ahead), as the app's switch
            } catch (Throwable t) {
                failed[0] = t;
            }
        }, "watch-strong-test-game");
        game.setDaemon(true);
        game.start();
        java.util.Set<forge.game.Game> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        int samples = 0, onCopy = 0;
        while (game.isAlive()) {
            Decider d = w.decider();
            forge.game.player.Player p = d == null ? null : d.player();
            if (p != null) {
                samples++;
                seen.add(p.getGame());
                if (p.getGame().isSimulationCopy()) onCopy++;
            }
            Thread.sleep(5);
        }
        c.thread.join(10000);
        Decider d = w.decider();
        boolean endsOnCopy = d != null && d.player() != null && d.player().getGame().isSimulationCopy();
        List<JsonObject> got = c.snapshot();
        int back = 0, lastTurn = -1;
        for (JsonObject m : got) {
            if (!m.has("state") || !m.getAsJsonObject("state").has("turn")) continue;
            int t = m.getAsJsonObject("state").get("turn").getAsInt();
            if (t < lastTurn) back++;
            lastTurn = Math.max(lastTurn, t);
        }
        System.out.println("  watch + Strong AI: " + got.size() + " messages, " + samples + " samples, games seen by the watched seat "
                + seen.size() + ", on a simulation copy " + onCopy + ", turn went back " + back + "x, result "
                + (result[0] == null ? null : result[0].get("turns")) + " turns");
        LiveTests.check(failed[0] == null, "the game ended without an error: " + failed[0]);
        LiveTests.check(samples > 0, "the watched seat was sampled while the game ran");
        LiveTests.check(onCopy == 0 && !endsOnCopy, "the watched seat never shows one of Strong AI's simulated copies ("
                + onCopy + " samples on a copy" + (endsOnCopy ? ", and it ended on one" : "") + ")");
        LiveTests.check(seen.size() == 1, "the watched seat saw exactly one game (" + seen.size() + ")");
        LiveTests.check(back == 0, "states never jump back a turn (" + back + ")");
        LiveTests.check(c.over.get(), "the client got a gameOver");
        LiveTests.check(got.stream().noneMatch(m -> "decision".equals(ScriptPolicy.str(m, "type"))), "never a decision");
        Thread.sleep(500);
        LiveTests.check(gameThreads() <= threadsBefore, "the game's engine thread ended");
    }

    /**
     * The other side of watchStrongAiRealGame: a normal game (a person's seat, answered here by RandomPolicy) against two
     * Strong AIs still plays to its end, the person is asked decisions, and the states only ever move forward.
     */
    static void strongAiNormalGame() throws Exception {
        QueueChannel[] pair = QueueChannel.pair();
        RandomPolicy you = new RandomPolicy(21);
        List<JsonObject> got = Collections.synchronizedList(new ArrayList<>());
        AtomicBoolean over = new AtomicBoolean();
        Thread client = new Thread(() -> {
            JsonObject m;
            while ((m = pair[1].receive()) != null) {
                got.add(m);
                JsonObject reply = you.onMessage(m);
                if (reply != null) pair[1].send(reply);
                if ("gameOver".equals(ScriptPolicy.str(m, "type"))) { over.set(true); return; }
            }
        }, "strong-normal-client");
        client.setDaemon(true);
        client.start();
        List<LiveGame.Seat> seats = new ArrayList<>();
        seats.add(new LiveGame.Seat("You", "Mutant Menace", pair[0]));
        seats.add(new LiveGame.Seat("Alice", "The Fantastic Four", null));
        seats.add(new LiveGame.Seat("Bob", "Science!", null));
        JsonObject result = LiveGame.play(LiveTests.decksDir(), seats, 7, null, forge.game.GameType.Commander, 4, 600,
                new Shortcuts.Options(false, false, 3, true));
        client.join(10000);
        long decisions;
        int back = 0, lastTurn = -1;
        synchronized (got) {
            decisions = got.stream().filter(m -> "decision".equals(ScriptPolicy.str(m, "type"))).count();
            for (JsonObject m : got) {
                if (!m.has("state") || !m.getAsJsonObject("state").has("turn")) continue;
                int t = m.getAsJsonObject("state").get("turn").getAsInt();
                if (t < lastTurn) back++;
                lastTurn = Math.max(lastTurn, t);
            }
        }
        System.out.println("  normal game vs 2 Strong AIs: " + got.size() + " messages, " + decisions + " decisions, turns="
                + result.get("turns") + ", turn went back " + back + "x");
        LiveTests.check(over.get(), "the person's seat got a gameOver");
        LiveTests.check(decisions > 0, "the person was asked decisions (" + decisions + ")");
        LiveTests.check(back == 0, "states never jump back a turn (" + back + ")");
        LiveTests.check(result.has("turns"), "a result");
    }

    static void watchPauseLeave() throws Exception {
        int threadsBefore = gameThreads();
        QueueChannel[] pair = QueueChannel.pair();
        WatchMode w = WatchMode.register(pair[0]);   // Normal speed: every action paced
        Collector c = new Collector(pair[1]);
        JsonObject[] result = new JsonObject[1];
        Throwable[] failed = new Throwable[1];
        Thread game = new Thread(() -> {
            try {
                result[0] = LiveGame.play(LiveTests.decksDir(), seats(pair[0]), 11, null, forge.game.GameType.Commander, 0, 900);
            } catch (Throwable t) {
                failed[0] = t;
            }
        }, "watch-test-game");
        game.setDaemon(true);
        game.start();
        // wait until turn 1 is under way, then pause
        long until = System.currentTimeMillis() + 120_000;
        while (System.currentTimeMillis() < until && c.snapshot().stream().noneMatch(m -> m.has("state")
                && m.getAsJsonObject("state").has("turn") && m.getAsJsonObject("state").get("turn").getAsInt() >= 1)) Thread.sleep(200);
        w.apply(JsonParser.parseString("{\"watch\":{\"paused\":true}}").getAsJsonObject());
        Thread.sleep(6000);   // a paced action in progress (at most ~5 s) finishes, then the game holds at the next event
        int atPause = c.snapshot().size();
        Thread.sleep(3000);
        int later = c.snapshot().size();
        System.out.println("  paused: " + atPause + " -> " + later + " messages over 3 s");
        LiveTests.check(later == atPause, "nothing moves while paused (" + atPause + " -> " + later + ")");
        // Show all hands while paused: a fresh state comes at once, with the opponents' hands
        w.apply(JsonParser.parseString("{\"watch\":{\"showHands\":true}}").getAsJsonObject());
        Thread.sleep(1500);
        List<JsonObject> afterShow = c.snapshot().subList(later, c.snapshot().size());
        LiveTests.check(afterShow.stream().anyMatch(m -> "WatchSettings".equals(ScriptPolicy.str(m, "event")) && m.has("state")
                && player(m.getAsJsonObject("state"), "Bob") != null && player(m.getAsJsonObject("state"), "Bob").has("hand")
                && m.getAsJsonObject("state").getAsJsonObject("watch").get("paused").getAsBoolean()),
                "Show all hands while paused sends a fresh state with every hand (still paused)");
        long left = System.currentTimeMillis();
        WatchMode.leave(pair[0]);
        game.join(30_000);
        long took = System.currentTimeMillis() - left;
        System.out.println("  left: game over in " + took + " ms, result " + (result[0] == null ? null : result[0].get("draw")) + " turns="
                + (result[0] == null ? null : result[0].get("turns")));
        LiveTests.check(failed[0] == null, "the game ended without an error: " + failed[0]);
        LiveTests.check(!game.isAlive() && result[0] != null, "Leave ends the game");
        LiveTests.check(took < 15_000, "Leave ends it quickly (" + took + " ms)");
        LiveTests.check(result[0].get("draw").getAsBoolean(), "a game left by the viewer is a draw");
        c.thread.join(5000);
        LiveTests.check(c.over.get(), "the client got a gameOver after Leave");
        LiveTests.check(c.snapshot().stream().noneMatch(m -> "decision".equals(ScriptPolicy.str(m, "type"))), "never a decision");
        Thread.sleep(500);
        LiveTests.check(gameThreads() <= threadsBefore, "the game's engine thread ended");
    }
}
