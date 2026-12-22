// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.LiveTests.check;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * R19 pause. Registered in LiveTests.
 *   pauseVsAi       - fix #3: Pause in a normal game vs the AI holds it (nothing sent, the stall watchdog never fires),
 *                     Play goes on to the end; the time held counts as paused.
 *   pauseHostOnly   - fix #3: only the host seat can pause; every seat is told; a stop releases it.
 *   ownSpellNoWait  - fix #13: your own targeted spell (Lightning Bolt at the Opponent, real Normal opponent pace): from the
 *                     moment it resolves to your next question there is no presentation wait (the arrow and the game move on).
 */
final class PauseTests {
    private PauseTests() {}

    /** A smart-stops Recorder (Normal opponent pace, as the table) that also notes when each message arrived. */
    static final class Timed extends MechanicsQaTests.Recorder {
        final List<long[]> at = new ArrayList<>();   // {index into received(), arrival ms}
        final String pace;
        Timed(String pace, String... intents) {
            super(intents(intents));
            this.pace = pace;
        }
        static List<JsonObject> intents(String... s) {
            List<JsonObject> l = new ArrayList<>();
            for (String x : s) l.add(JsonParser.parseString(x.replace('\'', '"')).getAsJsonObject());
            return l;
        }
        @Override
        public synchronized JsonObject onMessage(JsonObject msg) {
            long now = System.currentTimeMillis();
            JsonObject r = super.onMessage(msg);
            at.add(new long[] { received().size() - 1, now });
            if (r != null && !r.has("concede") && "decision".equals(ScriptPolicy.str(msg, "type"))) {
                JsonObject stops = new JsonObject();
                stops.addProperty("enabled", true);
                stops.addProperty("oppPace", pace);
                stops.addProperty("autoEndTurn", false);
                r.add("smartStops", stops);
            }
            return r;
        }
        synchronized List<Object[]> timeline() {
            List<Object[]> out = new ArrayList<>();
            for (long[] a : at) out.add(new Object[] { received().get((int) a[0]), a[1] });
            return out;
        }
    }

    static String brief(JsonObject m) {
        String t = ScriptPolicy.str(m, "type");
        if ("decision".equals(t)) return "decision " + ScriptPolicy.str(m, "kind") + " " + ScriptPolicy.str(m, "prompt").replace('\n', ' ');
        if ("update".equals(t)) return "update " + ScriptPolicy.str(m, "event");
        return t;
    }

    static int lastTurn(List<JsonObject> ms) {
        int t = 0;
        for (JsonObject m : ms) if (m.has("state") && m.getAsJsonObject("state").has("turn")) t = m.getAsJsonObject("state").get("turn").getAsInt();
        return t;
    }

    static List<JsonObject> snap(ScriptPolicy p) { synchronized (p.received()) { return new ArrayList<>(p.received()); } }

    /**
     * Fix #3: Pause in a normal game vs the AI. Paused at turn 2: the game holds at its next event (every seat gets a
     * "pause" message and a "Paused" update whose state says so), nothing at all is sent for 8 s while the stall watchdog
     * runs with a 2 s notice / 5 s end (it never fires), Play goes on to the end (a concession at turn 4), and the time held
     * is counted as paused, not as a stall.
     */
    static void pauseVsAi() throws Exception {
        System.setProperty("mtgar.watchdog.noticeMs", "2000");
        System.setProperty("mtgar.watchdog.endMs", "5000");
        try {
            ScriptPolicy you = EngineQaTests.smart(false, "{'concede':true,'if':{'turn':4}}");
            Channel ch = LiveTests.connect(you);
            List<LiveGame.Seat> seats = new ArrayList<>();
            seats.add(new LiveGame.Seat("You", "mono-green.dck", ch));
            seats.add(new LiveGame.Seat("Opponent", "mono-red.dck", null));
            JsonObject[] result = new JsonObject[1];
            Throwable[] failed = new Throwable[1];
            Thread game = new Thread(() -> {
                try {
                    result[0] = LiveGame.play(LiveTests.decksDir(), seats, 42, null, forge.game.GameType.Constructed, 0, 0);
                } catch (Throwable t) {
                    failed[0] = t;
                }
            }, "pause-test-game");
            game.setDaemon(true);
            game.start();
            long until = System.currentTimeMillis() + 120_000;
            while (System.currentTimeMillis() < until && snap(you).stream().noneMatch(m -> m.has("state")
                    && m.getAsJsonObject("state").has("turn") && m.getAsJsonObject("state").get("turn").getAsInt() >= 2)) Thread.sleep(100);
            GamePause p = GamePause.of(ch);
            check(p != null, "a normal game with a person's seat has a Pause");
            if (p == null) return;
            check(!p.request(null, true), "only the host seat may pause");
            check(p.request(p.host(), true), "the host pauses");
            check(!p.request(p.host(), true), "pausing twice changes nothing");
            // the game holds at its next event: a "Paused" update with state.pause
            until = System.currentTimeMillis() + 30_000;
            while (System.currentTimeMillis() < until && snap(you).stream().noneMatch(m -> "Paused".equals(ScriptPolicy.str(m, "event")))) Thread.sleep(50);
            List<JsonObject> atHold = snap(you);
            JsonObject held = atHold.stream().filter(m -> "Paused".equals(ScriptPolicy.str(m, "event"))).findFirst().orElse(null);
            check(held != null && held.has("state") && held.getAsJsonObject("state").has("pause")
                    && held.getAsJsonObject("state").getAsJsonObject("pause").get("paused").getAsBoolean()
                    && "You".equals(ScriptPolicy.str(held.getAsJsonObject("state").getAsJsonObject("pause"), "by")),
                    "the game holds: a \"Paused\" update whose state says paused by You");
            check(atHold.stream().anyMatch(m -> "pause".equals(ScriptPolicy.str(m, "type")) && m.get("paused").getAsBoolean()
                    && "You".equals(ScriptPolicy.str(m, "by"))), "every seat got {\"type\":\"pause\",\"paused\":true,\"by\":\"You\"}");
            Thread.sleep(500);
            int n0 = snap(you).size();
            int turn0 = lastTurn(snap(you));
            Thread.sleep(8000);   // past the watchdog's 2 s notice and 5 s end
            List<JsonObject> after = snap(you);
            System.out.println("  paused at turn " + turn0 + ": " + n0 + " -> " + after.size() + " messages over 8 s; game alive=" + game.isAlive());
            check(after.size() == n0, "nothing happens while paused (" + n0 + " -> " + after.size() + ")");
            check(game.isAlive() && result[0] == null, "the game is still on");
            check(after.stream().noneMatch(m -> ScriptPolicy.str(m, "text").contains("taking a long time") || ScriptPolicy.str(m, "text").contains("still working")
                    || ScriptPolicy.str(m, "text").contains("stopped responding")), "the stall watchdog never counts paused time");
            check(p.request(p.host(), false), "Play");
            game.join(120_000);
            List<JsonObject> fin = snap(you);
            System.out.println("  after Play: " + fin.size() + " messages; result " + (result[0] == null ? null : result[0].get("winner"))
                    + " stoppedBy=" + (result[0] == null ? null : result[0].get("stoppedBy")) + " pausedMs=" + p.host().pausedTotalMs);
            check(failed[0] == null, "no error: " + failed[0]);
            check(fin.stream().anyMatch(m -> "pause".equals(ScriptPolicy.str(m, "type")) && !m.get("paused").getAsBoolean()), "every seat got paused=false");
            check(fin.size() > n0 + 5, "the game goes on after Play");
            check(result[0] != null && !result[0].has("stoppedBy"), "the watchdog never ended it: " + (result[0] == null ? null : result[0].get("stoppedBy")));
            check(result[0] != null && "Opponent".equals(ScriptPolicy.str(result[0], "winner")), "it ended normally (the concession at turn 4)");
            check(p.host().pausedTotalMs >= 7500, "the hold is counted as paused time (" + p.host().pausedTotalMs + " ms)");
            check(fin.subList(n0, fin.size()).stream().filter(m -> m.has("state") && !"Paused".equals(ScriptPolicy.str(m, "event")))
                    .noneMatch(m -> m.getAsJsonObject("state").has("pause")),
                    "no \"pause\" on states after Play");
        } finally {
            System.clearProperty("mtgar.watchdog.noticeMs");
            System.clearProperty("mtgar.watchdog.endMs");
        }
    }

    /** Fix #3: in a game with friends only the host pauses; every seat is told who paused. No game needed. */
    static void pauseHostOnly() throws Exception {
        QueueChannel[] a = QueueChannel.pair(), b = QueueChannel.pair();
        Decider host = new Decider(a[0]), friend = new Decider(b[0]);
        GamePause p = new GamePause();
        p.add(host, a[0]);
        p.add(friend, b[0]);
        check(GamePause.of(a[0]) == p && GamePause.of(b[0]) == null, "the pause is found by the host's channel only");
        p.apply(friend, JsonParser.parseString("{\"pause\":true}").getAsJsonObject());
        check(!p.isPaused(), "a friend's seat can't pause");
        p.apply(host, JsonParser.parseString("{\"pause\":true}").getAsJsonObject());
        check(p.isPaused(), "the host pauses");
        JsonObject ma = a[1].receive(), mb = b[1].receive();
        check("pause".equals(ScriptPolicy.str(ma, "type")) && ma.get("paused").getAsBoolean(), "the host is told: " + ma);
        check("pause".equals(ScriptPolicy.str(mb, "type")) && mb.get("paused").getAsBoolean(), "the friend is told: " + mb);
        JsonObject st = new JsonObject();
        p.decorate(st);
        check(st.has("pause") && st.getAsJsonObject("pause").get("paused").getAsBoolean(), "states say paused: " + st);
        GamePause.release(a[0]);
        check(!p.isPaused(), "stopping the game releases the pause");
        check(!p.request(host, true), "and it can't be paused again after the stop");
    }

    /** Fix #13 probe (only when named): a 4-player pod, two Bolts of yours, every message timed (all turns 1-2). */
    static void probePod() throws Exception {
        Timed you = new Timed("normal",
                "{'kind':'priority','if':{'turn':1,'phase':'MAIN1','stack':'empty'},'pick':'Cast Lightning Bolt'}",
                "{'kind':'target','pick':'Alice'}",
                "{'kind':'priority','if':{'turn':1,'phase':'MAIN1','stack':'empty'},'pick':'Cast Lightning Bolt'}",
                "{'kind':'target','pick':'Bob'}",
                "{'concede':true,'if':{'turn':6}}");
        LiveTests.podGame("pause-bolt-pod.state", java.util.Arrays.asList(you, null, null, null), 42, 6);
        List<Object[]> tl = you.timeline();
        long prev = tl.isEmpty() ? 0 : (Long) tl.get(0)[1], t0 = prev;
        for (Object[] e : tl) {
            JsonObject m = (JsonObject) e[0];
            long t = (Long) e[1];
            String gap = t - prev >= 250 ? "   <-- " + (t - prev) + " ms" : "";
            String turn = m.has("turn") ? "t" + m.get("turn") : m.has("state") && m.getAsJsonObject("state").has("turn") ? "t" + m.getAsJsonObject("state").get("turn") : "";
            String ph = m.has("state") ? ScriptPolicy.str(m.getAsJsonObject("state"), "phase") : m.has("phase") ? ScriptPolicy.str(m, "phase") : "";
            String extra = m.has("player") ? " " + ScriptPolicy.str(m, "player") + (m.has("name") ? " " + ScriptPolicy.str(m, "name") : "") + (m.has("spell") ? " spell=" + m.get("spell") : "") : m.has("reason") ? " (" + ScriptPolicy.str(m, "reason") + ")" : "";
            System.out.println("    +" + (t - t0) + " " + turn + " " + ph + "  " + brief(m) + extra + gap);
            prev = t;
        }
    }

    /** Fix #13: no wait between your own spell resolving and the game going on. */
    static void ownSpellNoWait() throws Exception {
        Timed you = new Timed("normal",
                "{'kind':'priority','if':{'turn':1,'phase':'MAIN1','stack':'empty'},'pick':'Cast Lightning Bolt'}",
                "{'kind':'target','pick':'Opponent'}",
                "{'kind':'priority','if':{'turn':1,'phase':'MAIN1','stack':'empty'},'pick':'Cast Lightning Bolt'}",
                "{'kind':'target','pick':'Hill Giant'}",
                "{'concede':true,'if':{'turn':2}}");
        MechanicsQaTests.play("pause-bolt.state", false, null, null, you, null, 120);
        List<Object[]> tl = you.timeline();
        long t0 = tl.isEmpty() ? 0 : (Long) tl.get(0)[1];
        int resolved = 0;
        long worst = 0;
        for (int i = 0; i < tl.size(); i++) {
            JsonObject m = (JsonObject) tl.get(i)[0];
            long t = (Long) tl.get(i)[1];
            if (i < 16) System.out.println("    +" + (t - t0) + " ms  " + brief(m));
            if (!"SpellResolved".equals(ScriptPolicy.str(m, "event"))) continue;
            resolved++;
            // whatever comes next (your priority again, or the game moving on) comes at once: nothing waits after your spell
            if (i + 1 < tl.size()) {
                JsonObject n = (JsonObject) tl.get(i + 1)[0];
                long gap = (Long) tl.get(i + 1)[1] - t;
                worst = Math.max(worst, gap);
                System.out.println("  resolved -> next message: " + gap + " ms (" + brief(n) + ")");
            }
        }
        JsonObject fin = MechanicsQaTests.last(you);
        System.out.println("  Opponent life " + LiveTests.life(fin, "Opponent") + ", resolutions " + resolved);
        check(LiveTests.life(fin, "Opponent") == 17, "the Bolt hit the Opponent");
        check(resolved >= 2, "both Bolts resolved (" + resolved + ")");
        check(worst < 300, "no wait after your own spell resolves (worst " + worst + " ms)");
    }
}
