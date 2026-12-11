// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import forge.game.Game;
import forge.game.GameType;
import forge.game.player.Player;

/**
 * Round 6 perf: a headless timing run of the app's real game path. 4-player Commander, seat 1 is a bridge seat
 * played by GreedyPolicy (plays lands/spells, attacks) with the app's default smart stops (aiPaceMs 600), the other
 * three are Forge's AI with the app's AI time (2 s per decision). The channel serialises every message to text like
 * the WebSocket does. Prints wall time per turn and the bytes/messages the seat received.
 *
 *   java -cp build;forge.jar mtgar.bridge.PerfHarness <seed> <maxTurns> <deck1> <deck2> <deck3> <deck4>
 *
 * (run from engine/forge/forge-run; deck = a file path or a precon name). Output: one "turn" line per turn and a
 * final "PERF {json}" line.
 */
public class PerfHarness {

    static final class TimingChannel implements Channel {
        final GreedyPolicy policy = new GreedyPolicy("You");
        final LinkedBlockingQueue<JsonObject> replies = new LinkedBlockingQueue<>();
        final long t0 = System.currentTimeMillis();
        boolean stopsSent = false;
        int curTurn = 0;
        long turnStart = System.currentTimeMillis();
        String turnPlayer = "";
        long msgs = 0, bytes = 0, decisions = 0, views = 0, autoPassMsgs = 0;
        Object lastState = null;
        final Map<Integer, JsonObject> turns = new TreeMap<>();
        final List<Double> viewMs = new ArrayList<>();
        int viewBytes = 0;

        @Override
        public synchronized void send(JsonObject m) {
            String text = m.toString();   // what the WebSocket does with every message
            msgs++;
            bytes += text.length();
            String type = m.has("type") ? m.get("type").getAsString() : "";
            if (type.equals("autoPassed")) autoPassMsgs++;
            if (m.has("state") && m.get("state").isJsonObject()) {
                JsonObject st = m.getAsJsonObject("state");
                if (st != lastState) { views++; lastState = st; }   // one state object shared by coalesced updates
                int turn = st.has("turn") ? st.get("turn").getAsInt() : 0;
                if (turn != curTurn) {
                    long now = System.currentTimeMillis();
                    closeTurn(now);
                    curTurn = turn;
                    turnStart = now;
                    turnPlayer = st.has("activePlayer") && !st.get("activePlayer").isJsonNull() ? st.get("activePlayer").getAsString() : "";
                    msgs = 1;
                    views = 1;
                    autoPassMsgs = 0;
                    bytes = text.length();
                }
            }
            if (!type.equals("decision")) return;
            decisions++;
            // every 10th decision: how long one full view takes right now (on the game thread, like the bridge)
            if (decisions % 10 == 0) {
                Game g = ViewJson.lastViewedGame();
                if (g != null) {
                    for (Player p : g.getPlayers()) if (p.getName().equals("You")) {
                        long a = System.nanoTime();
                        JsonObject v = ViewJson.view(g, p);
                        viewMs.add((System.nanoTime() - a) / 1e6);
                        viewBytes = Math.max(viewBytes, v.toString().length());
                    }
                }
            }
            JsonObject r = policy.onMessage(m.deepCopy());
            if (r == null) r = new JsonObject();
            if (!stopsSent) {   // the app's defaults (web/app/common/store.js)
                stopsSent = true;
                r.add("smartStops", JsonParser.parseString("{\"enabled\":true,\"myStops\":[\"MAIN1\",\"MAIN2\"],\"theirStops\":[],"
                        + "\"stopWhenTargeted\":true,\"stopWhenAttacked\":true,\"stopOnMassEffects\":true,\"stopBeforeMyTurn\":true,"
                        + "\"stopOnEveryOpponentSpell\":false,\"endTurnInterrupts\":true,\"aiPaceMs\":"
                        + Integer.getInteger("perf.pace", 600) + "}").getAsJsonObject());
            }
            replies.add(r);
        }

        void closeTurn(long now) {
            if (curTurn <= 0) return;
            JsonObject t = new JsonObject();
            t.addProperty("turn", curTurn);
            t.addProperty("player", turnPlayer);
            t.addProperty("ms", now - turnStart);
            t.addProperty("msgs", msgs);
            t.addProperty("kb", bytes / 1024);
            t.addProperty("views", views);
            t.addProperty("autoPassMsgs", autoPassMsgs);
            turns.put(curTurn, t);
            System.out.println("turn " + t);
        }

        @Override
        public JsonObject receive() {
            try {
                JsonObject r = replies.poll(10, TimeUnit.MINUTES);
                return r;
            } catch (InterruptedException e) {
                return null;
            }
        }
    }

    public static void main(String[] args) throws Exception {
        long seed = Long.parseLong(args[0]);
        int maxTurns = Integer.parseInt(args[1]);
        LiveGame.initForge();
        TimingChannel ch = new TimingChannel();
        List<LiveGame.Seat> seats = new ArrayList<>();
        String[] names = { "You", "Alice", "Bob", "Carol" };
        for (int i = 0; i < 4; i++) seats.add(new LiveGame.Seat(names[i], args[2 + i], i == 0 ? ch : null));
        long start = System.currentTimeMillis();
        JsonObject r = LiveGame.play(null, seats, seed, null, GameType.Commander, maxTurns, 0, new Shortcuts.Options(false, false, 2, false));
        long end = System.currentTimeMillis();
        Thread.sleep(300);   // late coalesced messages
        synchronized (ch) { ch.closeTurn(end); }
        JsonObject out = new JsonObject();
        out.addProperty("seed", seed);
        out.addProperty("totalMs", end - start);
        out.addProperty("turnsPlayed", r.get("turns").getAsInt());
        out.addProperty("winner", r.get("winner").isJsonNull() ? null : r.get("winner").getAsString());
        long sum = 0;
        int n = 0;
        long sumAi = 0;
        int nAi = 0;
        com.google.gson.JsonArray ts = new com.google.gson.JsonArray();
        for (JsonObject t : ch.turns.values()) {
            ts.add(t);
            int turn = t.get("turn").getAsInt();
            if (turn >= 8 && turn <= 15) {
                sum += t.get("ms").getAsLong();
                n++;
                if (!t.get("player").getAsString().equals("You")) { sumAi += t.get("ms").getAsLong(); nAi++; }
            }
        }
        out.addProperty("avgMsTurns8to15", n == 0 ? 0 : sum / n);
        out.addProperty("avgMsAiTurns8to15", nAi == 0 ? 0 : sumAi / nAi);
        double vs = 0;
        for (double v : ch.viewMs) vs += v;
        out.addProperty("viewMsAvg", ch.viewMs.isEmpty() ? 0 : Math.round(vs / ch.viewMs.size() * 10) / 10.0);
        out.addProperty("viewKbMax", ch.viewBytes / 1024);
        out.add("turns", ts);
        System.out.println("PERF " + out);
        System.exit(0);
    }
}
