package mtgar.bridge;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 0.3.3 (hunt: when two games run in the same app, triggered abilities silently stop working in one of them): Forge's id
 * counters are one per app, and every game start set Trigger's back to 50000, so a game already running got numbers it
 * had already used and TriggerHandler dropped those triggers. Engine patch: the six counters are AtomicIntegers and
 * resetIDs only ever moves Trigger's up.
 *   triggerIdsTwoGames   game A (30 Soul Wardens) starts game B beside it, then copies a Soul Warden with Clone and casts
 *                        Grizzly Bears: all 31 Wardens trigger. Plus: after a reset, a new id is above every earlier one.
 */
final class TriggerIdTests {
    private TriggerIdTests() {}

    static int nextId(Class<?> c) throws Exception {
        java.lang.reflect.Method m = c.getDeclaredMethod("nextId");
        m.setAccessible(true);
        return (Integer) m.invoke(null);
    }

    static void twoGames() throws Exception {
        // 1. the counter never goes back: ids handed out after a game start are above the ones before it
        forge.game.trigger.Trigger.resetIDs();   // a first game start
        for (int i = 0; i < 20; i++) nextId(forge.game.trigger.Trigger.class);
        int before = nextId(forge.game.trigger.Trigger.class);
        forge.game.trigger.Trigger.resetIDs();
        int after = nextId(forge.game.trigger.Trigger.class);
        System.out.println("  Trigger id before a game start " + before + ", after " + after);
        LiveTests.check(after > before, "a game start never hands out a trigger number already used: " + before + " then " + after);

        // 2. two games side by side
        CountDownLatch bStarted = new CountDownLatch(1);
        Thread[] gameB = { null };
        int[] step = { 0 };
        int[] life = { -1, -1, -1 };
        BoardsQaTests.Bot a = new BoardsQaTests.Bot(d -> {
            if (BoardsQaTests.is(d, "priority") && BoardsQaTests.stackEmpty(d)) {
                int me = myLife(d);
                switch (step[0]) {
                    case 0 -> {
                        BoardsQaTests.Bot b = new BoardsQaTests.Bot(x -> { bStarted.countDown(); return BoardsQaTests.is(x, "priority") ? BoardsQaTests.concede() : null; });
                        gameB[0] = new Thread(() -> {
                            try { BoardsQaTests.play(BoardsQaTests.scenarioFile("ids-game-b.state"), 60, new BoardsQaTests.S("You", b), new BoardsQaTests.S("Opponent", null)); }
                            catch (Exception e) { System.out.println("  game B: " + e); bStarted.countDown(); }
                        }, "game-B");
                        gameB[0].start();
                        try { bStarted.await(60, TimeUnit.SECONDS); } catch (InterruptedException e) { /* go on */ }
                        step[0] = 1;
                        life[0] = me;
                        return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Cast Clone"));
                    }
                    case 1 -> {
                        step[0] = 2;
                        life[1] = me;
                        return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Cast Grizzly Bears"));
                    }
                    case 2 -> {
                        step[0] = 3;
                        life[2] = me;
                        return BoardsQaTests.concede();
                    }
                    default -> { return null; }
                }
            }
            if (step[0] == 1 && !BoardsQaTests.is(d, "priority") && !BoardsQaTests.is(d, "payMana")) {   // Clone: copy a Soul Warden
                int w = BoardsQaTests.opt(d, "Soul Warden");
                if (w >= 0) return BoardsQaTests.pick(d, w);
            }
            return null;
        });
        BoardsQaTests.play(BoardsQaTests.scenarioFile("ids-game-a.state"), 90, new BoardsQaTests.S("You", a), new BoardsQaTests.S("Opponent", null));
        if (gameB[0] != null) gameB[0].join(60000);
        System.out.println("  game A life: before Clone " + life[0] + ", after Clone " + life[1] + ", after Grizzly Bears " + life[2]);
        LiveTests.check(life[1] - life[0] == 30, "Clone entering: all 30 Soul Wardens trigger: +" + (life[1] - life[0]));
        LiveTests.check(life[2] - life[1] == 31, "Grizzly Bears entering: 30 Soul Wardens and the Clone trigger (game B started beside it): +" + (life[2] - life[1]));
    }

    static int myLife(JsonObject d) {
        for (JsonElement p : d.getAsJsonObject("state").getAsJsonArray("players"))
            if ("You".equals(ScriptPolicy.str(p.getAsJsonObject(), "name"))) return p.getAsJsonObject().get("life").getAsInt();
        return -1;
    }

    /** Probe (named only): three seeded AI games one at a time; prints each result, to compare runs with and without the patch. */
    static void seedProbe() throws Exception {
        for (long seed : new long[] {7, 11, 23}) {
            java.util.List<LiveGame.Seat> seats = new java.util.ArrayList<>();
            seats.add(new LiveGame.Seat("A", "mono-green.dck", null));
            seats.add(new LiveGame.Seat("B", "mono-red.dck", null));
            JsonObject r = LiveGame.play(LiveTests.decksDir(), seats, seed, null);
            System.out.println("  seed " + seed + ": winner=" + r.get("winner") + " turns=" + r.get("turns") + " eliminated=" + r.get("eliminated") + " cast=" + r.get("cast"));
        }
    }
}
