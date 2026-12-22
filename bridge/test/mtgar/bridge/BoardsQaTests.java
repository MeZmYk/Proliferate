// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.LiveTests.check;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * R15 boards-b: combo and extreme-board scenarios through the real protocol (a scripted human seat): mandatory and optional
 * loops, huge boards and numbers, many triggers, extra turns, eliminations mid-stack, replacement ordering, "repeat this?".
 * Each test checks: no crash / hang / desync, every decision reaches the right seat and is answered, the result follows the
 * rules; the big ones also print bytes per message and serialisation time (docs/QA-R14/review-boards-b.md).
 */
final class BoardsQaTests {
    private BoardsQaTests() {}

    /** Test names (LiveTests runs them only when named: java bridge/Launcher.java test boardsKiki ...). */
    static final String[][] TESTS = {
        {"boardsSanguineShort"}, {"boardsSanguineLong"}, {"boardsKiki"}, {"boardsNumbers"}, {"boardsLifeOverflow"}, {"boardsLifeChoice"},
        {"boardsTriggers"}, {"boardsBigBoard"}, {"boardsStorm"}, {"boardsExtraTurns"}, {"boardsMill"},
        {"boardsEliminatedMidStack"}, {"boardsSimultaneous"}, {"boardsDrawnGame"}, {"boardsConcedeMidStack"},
        {"boardsReplacementScales"}, {"boardsReplacementCorpsejack"}, {"boardsRedirectHarm"}, {"boardsRedirectSalve"},
        {"boardsAdNauseamStop"}, {"boardsAdNauseamAll"}, {"boardsPariah"}, {"boardsPariahFirstStrike"},
    };

    static void run(String name) throws Exception {
        switch (name) {
            case "boardsSanguineShort" -> sanguineShort();
            case "boardsSanguineLong" -> sanguineLong();
            case "boardsKiki" -> kiki();
            case "boardsNumbers" -> numbers();
            case "boardsLifeOverflow" -> lifeOverflow();
            case "boardsLifeChoice" -> lifeChoice();
            case "boardsTriggers" -> triggers();
            case "boardsBigBoard" -> bigBoard();
            case "boardsStorm" -> storm();
            case "boardsExtraTurns" -> extraTurns();
            case "boardsMill" -> mill();
            case "boardsEliminatedMidStack" -> eliminatedMidStack();
            case "boardsSimultaneous" -> simultaneous();
            case "boardsDrawnGame" -> drawnGame();
            case "boardsConcedeMidStack" -> concedeMidStack();
            case "boardsReplacementScales" -> replacement("Hardened", 4);
            case "boardsReplacementCorpsejack" -> replacement("Corpsejack", 3);
            case "boardsRedirectHarm" -> redirect("Harm", 20, 18);
            case "boardsRedirectSalve" -> redirect("Salve", 20, 20);
            case "boardsAdNauseamStop" -> adNauseamStop();
            case "boardsAdNauseamAll" -> adNauseamAll();
            case "boardsPariah" -> pariah("boards-pariah.state", false);
            case "boardsPariahFirstStrike" -> pariah("boards-pariah-fs.state", true);
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }

    // ------------------------------------------------------------------ harness

    /** Size / time numbers of one run. */
    static final class Stats {
        int decisions, updates, errors, sampled;
        long decisionBytesMax, decisionBytesSum, updateBytesMax, updateBytesSum, totalBytes;
        long serialiseMsMax, viewMsMax, viewMsSum, views;
        String biggestKind = "";
        final Map<String, Integer> kinds = new LinkedHashMap<>();

        @Override
        public String toString() {
            return "decisions=" + decisions + " updates=" + updates + " errors=" + errors + " totalMB=" + totalBytes / 1_000_000.0
                    + " decisionMaxKB=" + decisionBytesMax / 1000 + " (" + biggestKind + ") decisionAvgKB="
                    + (decisions == 0 ? 0 : decisionBytesSum / decisions / 1000) + " updateMaxKB=" + updateBytesMax / 1000
                    + " updateAvgKB=" + (updates == 0 ? 0 : updateBytesSum / updates / 1000) + " serialiseMsMax=" + serialiseMsMax
                    + " viewMsMax=" + viewMsMax + " viewMsAvg=" + (views == 0 ? 0 : viewMsSum / views) + " kinds=" + kinds;
        }
    }

    /**
     * A scripted human that does NOT keep every message (a 1,000-token board makes thousands of 100+ KB messages): it keeps
     * the last state, notices/errors, the game over, and the numbers. brain(decision) returns the reply, or null for the
     * ScriptPolicy defaults (pass, auto-pay, keep, OK, Forge's order...).
     */
    static class Bot extends ScriptPolicy {
        final Function<JsonObject, JsonObject> brain;
        final Stats stats = new Stats();
        final List<JsonObject> kept = new ArrayList<>();   // notices, errors, gameOver, concede notes
        final List<JsonObject> decisionsKept = new ArrayList<>();   // decisions this test wants to look at (keep())
        volatile JsonObject lastState, gameOver;
        Channel server;   // the bridge side of this seat (to time ViewJson.view while the game thread waits for us)
        int measureEvery = 1;
        boolean smartStops = false;
        Function<JsonObject, Boolean> keep = d -> false;

        Bot(Function<JsonObject, JsonObject> brain) {
            super(new ArrayList<>());
            this.brain = brain;
        }

        @Override
        public synchronized JsonObject onMessage(JsonObject msg) {
            String type = str(msg, "type");
            if (msg.has("state")) lastState = msg.getAsJsonObject("state");
            boolean decision = "decision".equals(type);
            int n = decision ? ++stats.decisions : "update".equals(type) ? ++stats.updates : 0;
            if (n > 0 && (n % measureEvery == 0 || n < 50)) {
                long t0 = System.nanoTime();
                int bytes = msg.toString().getBytes(StandardCharsets.UTF_8).length;
                long ms = (System.nanoTime() - t0) / 1_000_000;
                stats.serialiseMsMax = Math.max(stats.serialiseMsMax, ms);
                stats.totalBytes += (long) bytes * (n < 50 ? 1 : measureEvery);
                if (decision) {
                    stats.decisionBytesSum += (long) bytes * (n < 50 ? 1 : measureEvery);
                    if (bytes > stats.decisionBytesMax) { stats.decisionBytesMax = bytes; stats.biggestKind = str(msg, "kind"); }
                } else {
                    stats.updateBytesSum += (long) bytes * (n < 50 ? 1 : measureEvery);
                    stats.updateBytesMax = Math.max(stats.updateBytesMax, bytes);
                }
                if (decision && server != null) {   // the game thread is blocked on this decision: time a fresh view
                    Decider d = Decider.forChannel(server);
                    if (d != null && d.game() != null && d.player() != null) {
                        long v0 = System.nanoTime();
                        ViewJson.view(d.game(), d.player());
                        long vms = (System.nanoTime() - v0) / 1_000_000;
                        stats.viewMsMax = Math.max(stats.viewMsMax, vms);
                        stats.viewMsSum += vms;
                        stats.views++;
                    }
                }
            }
            if ("error".equals(type)) stats.errors++;
            if ("gameOver".equals(type)) gameOver = msg;
            if (!decision && !"update".equals(type)) { JsonObject k = msg.deepCopy(); k.remove("state"); kept.add(k); }
            if (!decision) return null;
            stats.kinds.merge(str(msg, "kind"), 1, Integer::sum);
            if (keep.apply(msg)) decisionsKept.add(msg);
            decisionsAnswered = 0;   // ScriptPolicy's 3,000-answer safety net: these tests count on their own
            JsonObject r = brain.apply(msg);
            if (r == null) r = super.decide(msg);
            if (smartStops && r != null && !r.has("concede")) {
                JsonObject stops = new JsonObject();
                stops.addProperty("enabled", true);
                stops.addProperty("oppPace", "off");
                r.add("smartStops", stops);
            }
            return r;
        }

        boolean told(String text) {
            for (JsonObject m : kept) if (m.toString().contains(text)) return true;
            return false;
        }
    }

    static JsonObject j(String s) { return JsonParser.parseString(s.replace('\'', '"')).getAsJsonObject(); }

    /** The id of the first option whose label contains text (case-insensitive), or -1. */
    static int opt(JsonObject d, String text) {
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (ScriptPolicy.str(o, "label").toLowerCase().contains(text.toLowerCase())) return o.get("id").getAsInt();
        }
        return -1;
    }

    /** The id of the "ok" button option, or -1. */
    static int okButton(JsonObject d) {
        for (JsonElement e : d.getAsJsonArray("options")) if ("ok".equals(ScriptPolicy.str(e.getAsJsonObject(), "button"))) return e.getAsJsonObject().get("id").getAsInt();
        return -1;
    }

    /** An answer to an ordered question with the option containing 'first' put first (the others in Forge's order). */
    static JsonObject orderFirst(JsonObject d, String first) {
        int f = opt(d, first);
        List<Integer> ids = new ArrayList<>();
        ids.add(f);
        for (JsonElement e : d.getAsJsonArray("options")) { JsonObject o = e.getAsJsonObject(); if (!o.has("button") && o.get("id").getAsInt() != f) ids.add(o.get("id").getAsInt()); }
        return pick(d, ids.stream().mapToInt(Integer::intValue).toArray());
    }

    /** The option that rolls the planar die, by its card's name (its label changes), or -1. */
    static int planarDie(JsonObject d) {
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (o.has("card") && "Planar Dice".equals(ScriptPolicy.str(o.getAsJsonObject("card"), "name"))) return o.get("id").getAsInt();
        }
        return -1;
    }

    static JsonObject pick(JsonObject d, int... ids) {
        JsonObject r = new JsonObject();
        r.addProperty("seq", d.get("seq").getAsInt());
        JsonArray a = new JsonArray();
        for (int id : ids) a.add(id);
        r.add("choose", a);
        return r;
    }

    static JsonObject number(JsonObject d, long n) {
        JsonObject r = new JsonObject();
        r.addProperty("seq", d.get("seq").getAsInt());
        r.addProperty("number", n);
        return r;
    }

    static JsonObject concede() { return j("{'concede':true}"); }

    static boolean is(JsonObject d, String kind) { return kind.equals(ScriptPolicy.str(d, "kind")); }
    static int turn(JsonObject d) { return d.getAsJsonObject("state").get("turn").getAsInt(); }
    static String phase(JsonObject d) { return ScriptPolicy.str(d.getAsJsonObject("state"), "phase"); }
    static boolean stackEmpty(JsonObject d) { return d.getAsJsonObject("state").getAsJsonArray("stack").isEmpty(); }
    static String sourceName(JsonObject d) { return d.has("source") ? ScriptPolicy.str(d.getAsJsonObject("source"), "name") : ""; }

    static JsonObject player(JsonObject state, String name) {
        if (state == null) return null;
        for (JsonElement e : state.getAsJsonArray("players")) if (name.equals(ScriptPolicy.str(e.getAsJsonObject(), "name"))) return e.getAsJsonObject();
        return null;
    }

    static int count(JsonObject state, String who, String zone, String name) {
        JsonObject p = player(state, who);
        if (p == null || !p.has(zone)) return -1;
        int n = 0;
        for (JsonElement e : p.getAsJsonArray(zone)) { String nm = ScriptPolicy.str(e.getAsJsonObject(), "name"); if (name == null || nm.equals(name) || nm.equals(name + " Token")) n++; }
        return n;
    }

    /** "Name*N" -> N copies, joined with ';' (Forge GameState card lists). */
    static String many(String card, int n) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) b.append(i == 0 ? "" : ";").append(card);
        return b.toString();
    }

    static List<String> scenarioFile(String name) throws Exception {
        return Files.readAllLines(LiveTests.bridge.resolve("scenarios").resolve(name));
    }

    /** One seat of a test game: a Bot (bridge seat) or null = Forge AI. */
    record S(String name, Bot bot) {}

    /** Play a scenario; bridge seats get the bots. Returns the result (gameOver). maxSeconds caps the test. */
    static JsonObject play(List<String> scenario, int maxSeconds, S... seats) throws Exception {
        List<LiveGame.Seat> list = new ArrayList<>();
        int i = 0;
        for (S s : seats) {
            Channel ch = null;
            if (s.bot() != null) {
                QueueChannel[] pair = QueueChannel.pair();
                LiveTests.runClient(pair[1], s.bot());
                s.bot().server = pair[0];
                ch = pair[0];
            }
            list.add(new LiveGame.Seat(s.name(), i++ % 2 == 0 ? "mono-green.dck" : "mono-red.dck", ch));
        }
        long t0 = System.currentTimeMillis();
        JsonObject r = LiveGame.play(LiveTests.decksDir(), list, 42, scenario, forge.game.GameType.Constructed, 0, maxSeconds);
        Thread.sleep(300);
        System.out.println("  result: winner=" + r.get("winner") + " draw=" + r.get("draw") + " turns=" + r.get("turns")
                + " stoppedBy=" + r.get("stoppedBy") + " timedOut=" + r.get("timedOut") + " eliminated=" + r.get("eliminated")
                + " in " + (System.currentTimeMillis() - t0) + " ms");
        return r;
    }

    static final String LIB = many("Plains", 30);

    // ------------------------------------------------------------------ 1. Sanguine Bond + Exquisite Blood

    /**
     * A mandatory loop that ends when the opponent dies: You gain 5 (Chaplain's Blessing) -> Sanguine Bond: Opponent loses
     * 5 -> Exquisite Blood: you gain 5 -> ... It must finish with a WIN, never be called a draw by the endless-loop rule.
     * oppLife sets the length (2 resolutions per 5 life); smart = the app's smart stops on.
     */
    static JsonObject sanguine(int oppLife, boolean smart, int maxSeconds) throws Exception {
        List<String> sc = new ArrayList<>(scenarioFile("boards-sanguine.state"));
        sc.removeIf(l -> l.startsWith("p1life")); sc.add("p1life=" + oppLife);
        boolean[] cast = { false };
        Bot you = new Bot(d -> {
            if (is(d, "priority") && !cast[0] && stackEmpty(d) && opt(d, "Cast Chaplain") >= 0) { cast[0] = true; return pick(d, opt(d, "Cast Chaplain")); }
            return null;
        });
        you.smartStops = smart;
        you.measureEvery = 25;
        JsonObject r = play(sc, maxSeconds, new S("You", you), new S("Opponent", null));
        System.out.println("  " + you.stats);
        check(cast[0], "Chaplain's Blessing was cast");
        check("You".equals(ScriptPolicy.str(r, "winner")), "the loop ended with You winning (not a draw): " + r.get("winner") + " draw=" + r.get("draw"));
        check(!r.has("stoppedBy"), "the watchdog did not call a finite loop endless: " + r.get("stoppedBy"));
        check(!r.has("timedOut"), "no time-out");
        check(you.gameOver != null, "the human seat got gameOver");
        JsonObject opp = player(you.gameOver.getAsJsonObject("state"), "Opponent");
        check(opp != null && opp.get("life").getAsInt() <= 0, "Opponent's life <= 0: " + (opp == null ? null : opp.get("life")));
        check(you.stats.errors == 0, "no protocol errors");
        return r;
    }

    static void sanguineShort() throws Exception { sanguine(40, true, 120); }

    /** 2,000 life = 800 resolutions of a mandatory loop with nobody deciding: finishes as a win under the default watchdog. */
    static void sanguineLong() throws Exception { sanguine(2000, true, 400); }

    // ------------------------------------------------------------------ 2. Kiki-Jiki + Zealous Conscripts

    /**
     * An optional loop the human repeats and stops: Kiki-Jiki copies Zealous Conscripts, whose token untaps Kiki-Jiki.
     * N tokens (-Dboards.kiki=N, default 300), then the human stops; at the end step every token is sacrificed (N delayed
     * triggers: the ordering question). Prints bytes per message and view time as the board grows.
     */
    static void kiki() throws Exception {
        int target = Integer.getInteger("boards.kiki", 300);
        List<String> sc = scenarioFile("boards-kiki.state");
        int[] made = { 0 };
        long[] lastPrint = { System.currentTimeMillis() };
        List<String> growth = new ArrayList<>();
        List<String> trace = new ArrayList<>();
        String[] lastUndo = { null };
        Bot bot = new Bot(d -> {
            JsonObject st = d.getAsJsonObject("state");
            int tokens = count(st, "You", "battlefield", "Zealous Conscripts") - 1;
            String where = "t" + turn(d) + " " + phase(d) + (stackEmpty(d) ? "" : " stack" + st.getAsJsonArray("stack").size());
            if (trace.isEmpty() || !trace.get(trace.size() - 1).startsWith(where + ":")) trace.add(where + ": " + tokens + " " + ScriptPolicy.str(d, "kind"));
            if (turn(d) == 1 && phase(d).equals("MAIN1") && is(d, "priority") && stackEmpty(d) && tokens < target) {
                int a = -1;
                for (JsonElement e : d.getAsJsonArray("options")) {
                    String l = ScriptPolicy.str(e.getAsJsonObject(), "label");
                    if (l.startsWith("Activate") && l.contains("Kiki-Jiki")) { a = e.getAsJsonObject().get("id").getAsInt(); break; }
                }
                if (tokens > made[0]) { made[0] = tokens; biggestState[0] = st; lastUndo[0] = d.has("undo") ? d.get("undo").toString() : null; }
                if (tokens % 100 == 0 && (growth.isEmpty() || !growth.get(growth.size() - 1).startsWith(tokens + " "))) {
                    lastPrint[0] = System.currentTimeMillis();
                    growth.add(tokens + " tokens: decision " + d.toString().length() / 1000 + " KB");
                }
                if (a >= 0) return pick(d, a);
            }
            if (is(d, "target") || is(d, "choose")) {
                String src = sourceName(d);
                if (src.contains("Kiki-Jiki") && opt(d, "Zealous Conscripts") >= 0) return pick(d, opt(d, "Zealous Conscripts"));
                if (src.contains("Zealous Conscripts") && opt(d, "Kiki-Jiki") >= 0) return pick(d, opt(d, "Kiki-Jiki"));
            }
            if (turn(d) >= 2 && is(d, "priority")) {
                if (Boolean.getBoolean("boards.debug")) {
                    System.out.println("  t2 battlefield: " + player(st, "You").getAsJsonArray("battlefield"));
                    System.out.println("  t2 graveyard/exile: " + player(st, "You").get("graveyard") + " " + player(st, "You").get("exile") + " log=" + d.get("log"));
                }
                return concede();
            }
            if (Boolean.getBoolean("boards.debug") && turn(d) == 1 && phase(d).equals("END_OF_TURN") && stackEmpty(d)) { StringBuilder b = new StringBuilder(); for (JsonElement e : player(st, "You").getAsJsonArray("battlefield")) { JsonObject c = e.getAsJsonObject(); b.append(c.get("id")).append('=').append(ScriptPolicy.str(c, "name")).append(c.has("token") ? "(T)" : "").append(c.has("faceDown") ? "(FD)" : "").append(", "); } System.out.println("  t1 end, stack empty: " + b + " log=" + d.get("log")); }
            return null;
        });
        bot.measureEvery = 20;
        bot.keep = d -> d.has("ordered");
        long t0 = System.currentTimeMillis();
        JsonObject r = play(sc, 1800, new S("You", bot), new S("Opponent", null));
        System.out.println("  " + bot.stats + " in " + (System.currentTimeMillis() - t0) / 1000 + " s");
        JsonObject last = bot.gameOver == null ? bot.lastState : bot.gameOver.getAsJsonObject("state");
        int left = count(last, "You", "battlefield", "Zealous Conscripts");
        System.out.println("  Conscripts on the battlefield at the end: " + left + "; growth: " + growth);
        System.out.println("  trace (first 40): " + trace.subList(0, Math.min(40, trace.size())));
        for (JsonObject d : bot.decisionsKept) {
            if (d.has("ordered")) System.out.println("  ordering question: options=" + d.getAsJsonArray("options").size() + " min=" + d.get("min")
                    + " max=" + d.get("max") + " bytes=" + d.toString().length() + " prompt=" + ScriptPolicy.str(d, "prompt"));
        }
        // the view of the biggest board, and what grouping identical tokens would save
        JsonObject big = biggestState[0];
        if (big != null) groupingReport(big);
        long secs = (System.currentTimeMillis() - t0) / 1000;
        System.out.println("  undo on the biggest board: " + lastUndo[0]);
        check(!r.has("timedOut"), "no time-out");
        check(bot.stats.errors == 0, "no protocol errors: " + bot.stats.errors);
        if (ScriptPolicy.str(r, "stoppedBy").contains("memory")) {   // R15 boards-b (B-10): the memory guard, never an OutOfMemoryError
            System.out.println("  stopped by the memory guard at " + made[0] + " tokens: " + r.get("stoppedBy"));
            check(r.get("draw").getAsBoolean() && bot.told("memory"), "a draw, and the player was told why");
            return;
        }
        check("Opponent".equals(ScriptPolicy.str(r, "winner")), "the human conceded on turn 2 (the loop stopped when asked)");
        check(left == 1, "every token was sacrificed at the end step (1 Conscripts left): " + left);
        // R15 boards-b (B-7): undo pauses on a huge board instead of a full snapshot before every click (536 s -> about 40 s at 300)
        if (target >= 200 && UndoSupport.ENABLED) {
            // the pause starts where snapshots get slower than 400 ms: about 300 cards on the test PC, so it is only
            // required on bigger runs; the time bound always holds
            if (target >= 500) check(lastUndo[0] != null && lastUndo[0].contains("paused"), "undo paused on the huge board: " + lastUndo[0]);
            // 300 tokens: 536 s with the old fault on the test PC; without it 66 to 96 s on GitHub's Windows and 149 to 159 s on its slower Intel Mac
            int limit = System.getProperty("os.name", "").startsWith("Mac") ? target : target / 2;
            check(secs < limit, "the loop stays fast: " + secs + " s for " + target + " tokens (limit " + limit + ")");
        }
    }

    static final JsonObject[] biggestState = { null };

    /** Prints the size of one state and of the same state with identical cards grouped (one entry + "ids"). */
    static void groupingReport(JsonObject state) {
        int raw = state.toString().length();
        JsonObject g = state.deepCopy();
        int entries = 0, groups = 0;
        for (JsonElement pe : g.getAsJsonArray("players")) {
            JsonObject p = pe.getAsJsonObject();
            if (!p.has("battlefield")) continue;
            Map<String, JsonObject> byLook = new LinkedHashMap<>();
            for (JsonElement ce : p.getAsJsonArray("battlefield")) {
                JsonObject c = ce.getAsJsonObject().deepCopy();
                int id = c.remove("id").getAsInt();
                String key = c.toString();
                JsonObject grp = byLook.get(key);
                if (grp == null) { grp = c; grp.add("ids", new JsonArray()); byLook.put(key, grp); }
                grp.getAsJsonArray("ids").add(id);
                entries++;
            }
            JsonArray out = new JsonArray();
            for (JsonObject o : byLook.values()) out.add(o);
            groups += byLook.size();
            p.add("battlefield", out);
        }
        System.out.println("  state " + raw / 1000 + " KB with " + entries + " battlefield entries; grouped identical cards: "
                + g.toString().length() / 1000 + " KB in " + groups + " groups");
    }

    // ------------------------------------------------------------------ 3. huge numbers

    /**
     * Fireball X=1000 with 1,001 floating red mana (the manaPool field shows {"R":1001}); the X question first gets hostile
     * numbers (4294967297 wraps to 1 in Gson's getAsInt, 1.5, 1e10, a string) that must each be refused with an error, then
     * X = 1,000,000 that cannot be paid (the cast must cancel cleanly), then X = 1000. Then a 1,000,000-power attack: the
     * opponent's life goes to about -1,000,000 and the JSON numbers stay exact.
     */
    static void numbers() throws Exception {
        List<String> sc = new ArrayList<>(scenarioFile("boards-numbers.state"));
        sc.removeIf(l -> l.startsWith("p1life")); sc.add("p1life=1500");
        sc.add("p0manapool=" + String.join(" ", java.util.Collections.nCopies(1001, "R")));
        String[] bad = { "4294967297", "1.5", "1e10", "\"lots\"", "-1" };
        int[] badSent = { 0 }, xAsked = { 0 }, casts = { 0 }, targeted = { 0 };
        boolean[] cancelled = { false }, poolSeen = { false };
        int[] oppLifeAfterFireball = { Integer.MIN_VALUE };
        Bot you = new Bot(d -> {
            JsonObject me = player(d.getAsJsonObject("state"), "You");
            if (me != null && me.getAsJsonObject("manaPool").has("R") && me.getAsJsonObject("manaPool").get("R").getAsInt() == 1001) poolSeen[0] = true;
            if (turn(d) == 1 && is(d, "priority") && stackEmpty(d) && opt(d, "Cast Fireball") >= 0 && casts[0] < 3) {
                casts[0]++;
                return pick(d, opt(d, "Cast Fireball"));
            }
            if (is(d, "number") && sourceName(d).contains("Fireball")) {
                xAsked[0]++;
                if (badSent[0] < bad.length) {
                    JsonObject r = j("{'seq':" + d.get("seq").getAsInt() + ",'number':" + bad[badSent[0]++].replace("\"", "'") + "}");
                    return r;
                }
                return number(d, cancelled[0] ? 1000 : 1_000_000);
            }
            if (is(d, "payMana") && !cancelled[0]) {   // X = 1,000,000: cannot be paid; cancel the cast
                int c = -1;
                for (JsonElement e : d.getAsJsonArray("options")) if ("cancel".equals(ScriptPolicy.str(e.getAsJsonObject(), "button"))) c = e.getAsJsonObject().get("id").getAsInt();
                if (c < 0) c = opt(d, "Cancel");
                if (c >= 0) { cancelled[0] = true; return pick(d, c); }
            }
            if (is(d, "target") && sourceName(d).contains("Fireball")) {   // "any number of targets": Opponent, then OK
                if (targeted[0]++ % 2 == 0 && opt(d, "Opponent") >= 0) return pick(d, opt(d, "Opponent"));
                int ok = okButton(d);
                if (ok >= 0) return pick(d, ok);
            }
            if (is(d, "attack") && opt(d, "Grizzly Bears") >= 0) {
                oppLifeAfterFireball[0] = player(d.getAsJsonObject("state"), "Opponent").get("life").getAsInt();
                return pick(d, opt(d, "Grizzly Bears"));
            }
            return null;
        });
        JsonObject r = play(sc, 300, new S("You", you), new S("Opponent", null));
        System.out.println("  " + you.stats + " xAsked=" + xAsked[0] + " badSent=" + badSent[0] + " cancelled=" + cancelled[0]
                + " casts=" + casts[0] + " oppLifeAfterFireball=" + oppLifeAfterFireball[0]);
        JsonObject end = you.gameOver.getAsJsonObject("state");
        JsonObject opp = player(end, "Opponent");
        System.out.println("  end: opponent life " + opp.get("life") + ", bears " + you.gameOver.toString().contains("\"power\":1000000"));
        check(poolSeen[0], "the mana pool field showed {\"R\":1001}");
        check(you.stats.errors >= bad.length, "every hostile number was refused with an error: " + you.stats.errors);
        check(cancelled[0], "X = 1,000,000 could not be paid and the cast was cancelled");
        check(oppLifeAfterFireball[0] == 500, "Fireball X=1000 took the opponent from 1500 to 500 (not X=1 from a wrapped number): " + oppLifeAfterFireball[0]);
        check(opp.get("life").getAsInt() == 500 - 1_000_000, "the 1,000,000-power attack: life " + opp.get("life"));
        check("You".equals(ScriptPolicy.str(r, "winner")), "You won");
    }

    /** Life gain past 2^31-1 (2,147,483,645 + 5): Forge's int life total must not wrap to a negative number and kill you. */
    static void lifeOverflow() throws Exception {
        List<String> sc = new ArrayList<>(scenarioFile("boards-numbers.state"));
        sc.add("p0life=2147483645");
        sc.add("p0manapool=W");
        boolean[] cast = { false };
        long[] lifeSeen = { 0 };
        Bot you = new Bot(d -> {
            JsonObject me = player(d.getAsJsonObject("state"), "You");
            if (cast[0]) lifeSeen[0] = me.get("life").getAsLong();
            if (!cast[0] && is(d, "priority") && stackEmpty(d) && opt(d, "Cast Chaplain") >= 0) { cast[0] = true; return pick(d, opt(d, "Cast Chaplain")); }
            if (cast[0] && stackEmpty(d) && is(d, "priority")) return concede();
            return null;
        });
        JsonObject r = play(sc, 120, new S("You", you), new S("Opponent", null));
        JsonObject me = player(you.gameOver.getAsJsonObject("state"), "You");
        System.out.println("  " + you.stats + " lives=" + lifeOf(you.gameOver.getAsJsonObject("state")) + " log=" + you.gameOver.get("log"));
        System.out.println("  life after gaining 5 at 2,147,483,645: " + me.get("life") + " lostBecause=" + me.get("lostBecause") + " lifeSeen=" + lifeSeen[0]);
        // KNOWN FORGE ISSUE (engine, not the bridge; review-boards-b.md B-3): Player.gainLife does "life += lifeGain" in int,
        // so this prints a negative life and a LifeReachedZero loss until the engine patch is in. A probe: it reports, never fails.
        boolean wrapped = me.get("life").getAsLong() <= 0;
        System.out.println(wrapped ? "  KNOWN FORGE ISSUE: life wrapped to " + me.get("life") + " (" + me.get("lostBecause") + ")" : "  life did not wrap: OK");
    }

    /**
     * "Pay any amount of life" at 100,000 life (Plague of Vermin): Forge lists every number 0..life as a choice; the bridge
     * must ask one "number" question instead of sending 100,001 options. Pay 3, then 0.
     */
    static void lifeChoice() throws Exception {
        List<String> sc = new ArrayList<>(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "p0life=100000", "p1life=20",
                "p0hand=Plague of Vermin", "p0manapool=B B B B B B B", "p0battlefield=Swamp", "p0library=" + LIB,
                "p1battlefield=Island", "p1library=" + many("Island", 30)));
        boolean[] cast = { false };
        int[] asked = { 0 }, firstOptions = { -1 }, firstBytes = { 0 };
        Bot you = new Bot(d -> {
            if (!cast[0] && is(d, "priority") && stackEmpty(d) && opt(d, "Cast Plague") >= 0) { cast[0] = true; return pick(d, opt(d, "Cast Plague")); }
            if (is(d, "number") && sourceName(d).contains("Plague")) {
                asked[0]++;
                if (firstOptions[0] < 0) { firstOptions[0] = d.getAsJsonArray("options").size(); JsonObject c = d.deepCopy(); c.remove("state"); firstBytes[0] = c.toString().length(); }
                int n = asked[0] == 1 ? 3 : 0;
                return ScriptPolicy.openEnded(d) ? number(d, n) : pick(d, opt(d, String.valueOf(n)));
            }
            if (cast[0] && stackEmpty(d) && is(d, "priority")) return concede();
            return null;
        });
        play(sc, 120, new S("You", you), new S("Opponent", null));
        JsonObject me = player(you.lastState, "You");
        System.out.println("  asked=" + asked[0] + " first question: options=" + firstOptions[0] + " bytes(without state)=" + firstBytes[0]
                + " life=" + me.get("life") + " rats=" + count(you.lastState, "You", "battlefield", "Rat") + " " + you.stats.kinds);
        check(firstOptions[0] >= 0 && firstOptions[0] <= 2, "one typed-number question, not 100,001 options: " + firstOptions[0]);
        check(me.get("life").getAsInt() == 100000 - 3, "paid 3 life: " + me.get("life"));
        check(count(you.lastState, "You", "battlefield", "Rat") == 3, "3 Rats: " + player(you.lastState, "You").get("battlefield"));
        check(you.stats.errors == 0, "no errors");
    }

    // ------------------------------------------------------------------ 4. 36 simultaneous triggers

    static void triggers() throws Exception {
        List<String> sc = scenarioFile("boards-triggers.state");
        boolean[] cast = { false };
        Bot you = new Bot(d -> {
            if (!cast[0] && is(d, "priority") && stackEmpty(d) && opt(d, "Cast Wrath") >= 0) { cast[0] = true; return pick(d, opt(d, "Cast Wrath")); }
            if (cast[0] && turn(d) == 1 && is(d, "priority") && stackEmpty(d) && phase(d).equals("MAIN1")) return concede();
            return null;
        });
        you.keep = d -> d.has("ordered") || is(d, "confirm");
        JsonObject r = play(sc, 300, new S("You", you), new S("Opponent", null));
        System.out.println("  " + you.stats);
        int orders = 0, confirms = 0;
        for (JsonObject d : you.decisionsKept) {
            if (d.has("ordered")) {
                orders++;
                JsonObject copy = d.deepCopy(); copy.remove("state");
                System.out.println("  ordering question #" + orders + ": options=" + d.getAsJsonArray("options").size() + " min=" + d.get("min") + " max=" + d.get("max")
                        + " bytes(without state)=" + copy.toString().length() + " with state=" + d.toString().length() + " prompt=" + ScriptPolicy.str(d, "prompt")
                        + " first=" + d.getAsJsonArray("options").get(0));
            } else confirms++;
        }
        JsonObject st = you.lastState;
        System.out.println("  after: spirits=" + count(st, "You", "battlefield", "Spirit") + " finks=" + count(st, "You", "battlefield", "Kitchen Finks")
                + " hand=" + player(st, "You").get("handSize") + " life=" + player(st, "You").get("life") + " confirms=" + confirms);
        check(cast[0], "Wrath was cast");
        check(you.stats.errors == 0, "no errors");
        check(count(st, "You", "battlefield", "Spirit") == 12, "12 Spirit tokens");
        check(count(st, "You", "battlefield", "Kitchen Finks") == 12, "12 Finks came back (persist)");
        check(player(st, "You").get("life").getAsInt() == 20 + 24, "12 Finks ETB: +24 life: " + player(st, "You").get("life"));
        check(orders >= 1 && orders <= 3, "the ordering was asked once per batch of simultaneous triggers (not per trigger): " + orders);
    }

    // ------------------------------------------------------------------ 5. 500+ permanents

    static void bigBoard() throws Exception {
        int n = Integer.getInteger("boards.big", 600);
        List<String> sc = new ArrayList<>(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true",
                "p0life=20", "p1life=1000000", "p0hand=", "p0library=" + LIB, "p1library=" + many("Island", 30),
                "p0battlefield=" + many("Forest", n / 2) + ";" + many("Llanowar Elves", n / 4) + ";" + many("Grizzly Bears", n / 4),
                "p1battlefield=" + many("Island", n / 2)));
        int[] attacked = { 0 };
        Bot you = new Bot(d -> {
            if (is(d, "attack") && turn(d) == 1) {
                JsonArray o = d.getAsJsonArray("options");
                List<Integer> ids = new ArrayList<>();
                for (JsonElement e : o) if (!e.getAsJsonObject().has("button")) ids.add(e.getAsJsonObject().get("id").getAsInt());
                attacked[0] = ids.size();
                return pick(d, ids.stream().mapToInt(Integer::intValue).toArray());
            }
            if (turn(d) >= 3 && is(d, "priority")) return concede();
            return null;
        });
        you.keep = d -> is(d, "attack");
        long t0 = System.currentTimeMillis();
        JsonObject r = play(sc, 900, new S("You", you), new S("Opponent", null));
        System.out.println("  " + you.stats + " attackers=" + attacked[0] + " in " + (System.currentTimeMillis() - t0) / 1000 + " s");
        if (you.lastState != null) groupingReport(you.lastState);
        for (JsonObject d : you.decisionsKept) { JsonObject c = d.deepCopy(); c.remove("state"); System.out.println("  attack question without state: " + c.toString().length() / 1000 + " KB, options " + d.getAsJsonArray("options").size()); }
        int life = player(you.gameOver.getAsJsonObject("state"), "Opponent").get("life").getAsInt();
        check(attacked[0] == n / 2, "all " + n / 2 + " creatures could attack: " + attacked[0]);
        check(life == 1_000_000 - n / 4 * 3, "the attack hit for " + n / 4 * 3 + " (Elves 1 + Bears 2 each): " + life);
        check(you.stats.errors == 0 && !r.has("timedOut"), "no errors, no time-out");
    }

    // ------------------------------------------------------------------ 6. storm 60, hand of 61

    static void storm() throws Exception {
        List<String> sc = new ArrayList<>(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "p0life=20", "p1life=100",
                "p0hand=" + many("Ornithopter", 60) + ";Grapeshot", "p0battlefield=Mountain;Mountain", "p0library=" + LIB,
                "p1battlefield=Island", "p1library=" + many("Island", 30)));
        int[] thopters = { 0 };
        boolean[] shot = { false };
        int[] biggestHandDecision = { 0 };
        Bot you = new Bot(d -> {
            if (turn(d) != 1) return is(d, "priority") ? concede() : null;
            if (is(d, "priority") && stackEmpty(d) && biggestHandDecision[0] == 0) biggestHandDecision[0] = d.toString().length();
            if (is(d, "priority") && stackEmpty(d) && opt(d, "Cast Ornithopter") >= 0) { thopters[0]++; return pick(d, opt(d, "Cast Ornithopter")); }
            if (is(d, "priority") && stackEmpty(d) && !shot[0] && opt(d, "Cast Grapeshot") >= 0) { shot[0] = true; return pick(d, opt(d, "Cast Grapeshot")); }
            if ((is(d, "target") || is(d, "choose")) && opt(d, "Opponent") >= 0 && sourceName(d).contains("Grapeshot")) return pick(d, opt(d, "Opponent"));
            if (is(d, "confirm") && sourceName(d).contains("Grapeshot")) return pick(d, opt(d, "No") >= 0 ? opt(d, "No") : 1);   // keep the copies' target
            return null;
        });
        you.measureEvery = 5;
        JsonObject r = play(sc, 600, new S("You", you), new S("Opponent", null));
        int life = player(you.gameOver.getAsJsonObject("state"), "Opponent").get("life").getAsInt();
        System.out.println("  " + you.stats + " ornithopters=" + thopters[0] + " firstHandDecisionKB=" + biggestHandDecision[0] / 1000 + " opponent life=" + life);
        check(thopters[0] == 60, "60 Ornithopters cast from a 61-card hand: " + thopters[0]);
        check(shot[0], "Grapeshot cast");
        check(life == 100 - 61, "Grapeshot + 60 storm copies: 61 damage: " + life);
        check(you.stats.errors == 0, "no errors");
    }

    // ------------------------------------------------------------------ 7. extra turns

    static void extraTurns() throws Exception {
        List<String> sc = scenarioFile("boards-extraturns.state");
        Map<Integer, String> active = new java.util.TreeMap<>();
        int[] warps = { 0 };
        Bot you = new Bot(d -> {
            JsonObject st = d.getAsJsonObject("state");
            active.put(turn(d), ScriptPolicy.str(st, "activePlayer"));
            if (turn(d) == 1 && is(d, "priority") && stackEmpty(d) && opt(d, "Cast Time Warp") >= 0) { warps[0]++; return pick(d, opt(d, "Cast Time Warp")); }
            if ((is(d, "target") || is(d, "choose")) && sourceName(d).contains("Time Warp") && opt(d, "You") >= 0) return pick(d, opt(d, "You"));
            if (turn(d) >= 8 && is(d, "priority")) return concede();
            return null;
        });
        you.keep = d -> false;
        JsonObject r = play(sc, 300, new S("You", you), new S("Opponent", null));
        System.out.println("  " + you.stats + " warps=" + warps[0] + " active by turn=" + active);
        check(warps[0] == 6, "6 Time Warps cast");
        for (int t = 2; t <= 7; t++) check("You".equals(active.get(t)), "turn " + t + " is yours: " + active.get(t));
        check(you.stats.errors == 0, "no errors");
    }

    // ------------------------------------------------------------------ 8. 200-card mill

    static void mill() throws Exception {
        List<String> sc = new ArrayList<>(scenarioFile("boards-mill.state"));
        sc.add("p1library=" + many("Island", 200));
        boolean[] used = { false };
        Bot you = new Bot(d -> {
            if (!used[0] && is(d, "priority") && stackEmpty(d) && opt(d, "Altar of Dementia") >= 0) { used[0] = true; return pick(d, opt(d, "Altar of Dementia")); }
            if ((is(d, "target") || is(d, "choose") || is(d, "select")) && opt(d, "Grizzly Bears") >= 0 && sourceName(d).contains("Altar")) return pick(d, opt(d, "Grizzly Bears"));
            if ((is(d, "target") || is(d, "choose")) && opt(d, "Opponent") >= 0 && sourceName(d).contains("Altar")) return pick(d, opt(d, "Opponent"));
            if (turn(d) >= 4 && is(d, "priority")) return concede();
            return null;
        });
        JsonObject r = play(sc, 300, new S("You", you), new S("Opponent", null));
        System.out.println("  " + you.stats);
        JsonObject opp = player(you.gameOver.getAsJsonObject("state"), "Opponent");
        System.out.println("  opponent graveyard=" + opp.getAsJsonArray("graveyard").size() + " library=" + opp.get("librarySize") + " lostBecause=" + opp.get("lostBecause"));
        check(used[0], "Altar activated");
        check("You".equals(ScriptPolicy.str(r, "winner")), "the milled opponent lost at their draw");
        check(opp.getAsJsonArray("graveyard").size() >= 200, "200 cards milled");
        check("Milled".equals(ScriptPolicy.str(opp, "lostBecause")), "lost because Milled: " + opp.get("lostBecause"));
    }

    // ------------------------------------------------------------------ 9. eliminations

    /** Alice (3 life) is Bolted while her Divination is on the stack: it leaves the stack; the game goes on with Bob. */
    static void eliminatedMidStack() throws Exception {
        List<String> sc = scenarioFile("boards-eliminate.state");
        boolean[] bolted = { false };
        List<String> afterStacks = new ArrayList<>();
        Bot you = new Bot(d -> {
            if (!bolted[0] && is(d, "priority") && !stackEmpty(d) && opt(d, "Cast Lightning Bolt") >= 0) { bolted[0] = true; return pick(d, opt(d, "Cast Lightning Bolt")); }
            if (is(d, "target") && sourceName(d).contains("Lightning Bolt") && opt(d, "Alice") >= 0) return pick(d, opt(d, "Alice"));
            if (bolted[0] && is(d, "priority") && afterStacks.size() < 3) afterStacks.add(d.getAsJsonObject("state").getAsJsonArray("stack").toString());
            if (bolted[0] && turn(d) >= 2 && is(d, "priority")) return concede();
            return null;
        });
        JsonObject r = play(sc, 300, new S("You", you), new S("Alice", null), new S("Bob", null));
        System.out.println("  " + you.stats + " stacks after the bolt: " + afterStacks);
        JsonObject alice = player(you.gameOver.getAsJsonObject("state"), "Alice");
        check(bolted[0], "bolted Alice in response");
        check(alice.has("eliminated") && "LifeReachedZero".equals(ScriptPolicy.str(alice, "lostBecause")), "Alice eliminated: " + alice);
        check(alice.get("handSize").getAsInt() == 0, "her Divination left the stack without resolving (hand 0): " + alice.get("handSize"));
        check("Bob".equals(ScriptPolicy.str(r, "winner")), "the game went on and Bob won after you conceded");
        check(you.stats.errors == 0, "no errors");
    }

    static JsonObject quake(int youLife, String... opponents) throws Exception {
        List<String> sc = new ArrayList<>(scenarioFile("boards-earthquake.state"));
        sc.add("p0life=" + youLife);
        for (int i = 0; i < opponents.length; i++) {
            sc.add("p" + (i + 1) + "life=2");
            if (i > 0) { sc.add("p" + (i + 1) + "battlefield=Island"); sc.add("p" + (i + 1) + "library=" + many("Island", 10)); }
        }
        boolean[] cast = { false };
        Bot you = new Bot(d -> {
            if (!cast[0] && is(d, "priority") && stackEmpty(d) && opt(d, "Cast Earthquake") >= 0) { cast[0] = true; return pick(d, opt(d, "Cast Earthquake")); }
            if (is(d, "number")) return d.has("min") && ScriptPolicy.openEnded(d) ? number(d, 2) : pick(d, opt(d, "2"));
            if (cast[0] && turn(d) >= 2 && is(d, "priority")) return concede();
            return null;
        });
        List<S> seats = new ArrayList<>(List.of(new S("You", you)));
        for (String o : opponents) seats.add(new S(o, null));
        JsonObject r = play(sc, 120, seats.toArray(new S[0]));
        check(cast[0], "Earthquake cast");
        check(you.stats.errors == 0, "no errors");
        check(!r.has("stoppedBy") && !r.has("timedOut"), "ended by the rules (no watchdog, no time-out)");
        return r;
    }

    /** Both opponents die at once to Earthquake: you win. */
    static void simultaneous() throws Exception {
        JsonObject r = quake(20, "Alice", "Bob");
        check("You".equals(ScriptPolicy.str(r, "winner")), "You won when both opponents died at once: " + r.get("winner"));
        check(r.getAsJsonArray("eliminated").size() == 2, "two eliminations: " + r.get("eliminated"));
    }

    /** You and the only opponent die at once: a draw (rule 104.4a). */
    static void drawnGame() throws Exception {
        JsonObject r = quake(2, "Opponent");
        check(r.get("draw").getAsBoolean() && r.get("winner").isJsonNull(), "a drawn game: draw=" + r.get("draw") + " winner=" + r.get("winner"));
    }

    /** The last opponent (a bridge seat) concedes while your Lightning Bolt is on the stack: you win at once. */
    static void concedeMidStack() throws Exception {
        List<String> sc = new ArrayList<>(scenarioFile("boards-eliminate.state"));
        sc.removeIf(l -> l.startsWith("p2") || l.startsWith("p1putonstack"));
        boolean[] cast = { false }, conceded = { false };
        Bot you = new Bot(d -> {
            if (!cast[0] && is(d, "priority") && stackEmpty(d) && opt(d, "Cast Lightning Bolt") >= 0) { cast[0] = true; return pick(d, opt(d, "Cast Lightning Bolt")); }
            if (is(d, "target") && sourceName(d).contains("Lightning Bolt") && opt(d, "Bob") >= 0) return pick(d, opt(d, "Bob"));
            return null;
        });
        Bot bob = new Bot(d -> {
            if (is(d, "priority") && !stackEmpty(d)) { conceded[0] = true; return concede(); }
            return null;
        });
        sc.removeIf(l -> l.startsWith("p1hand") || l.startsWith("p1life"));
        sc.add("p1life=20");
        sc.add("p1hand=Opt");   // something Bob could respond with, so his seat is asked while the Bolt is on the stack
        JsonObject r = play(sc, 120, new S("You", you), new S("Bob", bob));
        System.out.println("  you: " + you.stats.kinds + " bob: " + bob.stats.kinds + " cast=" + cast[0]);
        check(cast[0] && conceded[0], "Bob conceded with the Bolt on the stack");
        check("You".equals(ScriptPolicy.str(r, "winner")), "You won: " + r.get("winner"));
        check(you.gameOver != null && bob.gameOver != null, "both seats got gameOver");
        check(you.stats.errors == 0 && bob.stats.errors == 0, "no errors");
    }

    // ------------------------------------------------------------------ 10. replacement ordering

    static void replacement(String first, int expected) throws Exception {
        List<String> sc = scenarioFile("boards-replacement.state");
        boolean[] cast = { false };
        List<String> asked = new ArrayList<>();
        Bot you = new Bot(d -> {
            if (!cast[0] && is(d, "priority") && stackEmpty(d) && opt(d, "Cast Battlegrowth") >= 0) { cast[0] = true; return pick(d, opt(d, "Cast Battlegrowth")); }
            if (is(d, "target") && opt(d, "Grizzly Bears") >= 0) return pick(d, opt(d, "Grizzly Bears"));
            if ((is(d, "choose") || is(d, "chooseAbility") || is(d, "order")) && opt(d, first) >= 0 && opt(d, first.equals("Hardened") ? "Corpsejack" : "Hardened") >= 0) {
                asked.add(ScriptPolicy.str(d, "kind") + ": " + ScriptPolicy.str(d, "prompt") + " " + d.getAsJsonArray("options"));
                return d.has("ordered") ? orderFirst(d, first) : pick(d, opt(d, first));
            }
            if (cast[0] && stackEmpty(d) && is(d, "priority")) return concede();
            return null;
        });
        play(sc, 120, new S("You", you), new S("Opponent", null));
        int counters = -1;
        for (JsonElement e : player(you.lastState, "You").getAsJsonArray("battlefield")) {
            JsonObject c = e.getAsJsonObject();
            if (ScriptPolicy.str(c, "name").equals("Grizzly Bears")) System.out.println("  bears: " + c.get("counters") + " " + c.get("power"));
            if (ScriptPolicy.str(c, "name").equals("Grizzly Bears") && c.has("counters")) for (var ce : c.getAsJsonObject("counters").entrySet()) counters = ce.getValue().getAsInt();
        }
        System.out.println("  " + you.stats.kinds + " asked=" + asked + " counters=" + counters);
        check(!asked.isEmpty(), "the order of the two replacement effects was asked");
        check(counters == expected, first + " first: " + expected + " counters: " + counters);
    }

    static void redirect(String first, int youLife, int oppLife) throws Exception {
        List<String> sc = scenarioFile("boards-redirect.state");
        boolean[] harm = { false }, salve = { false };
        List<String> asked = new ArrayList<>();
        Bot you = new Bot(d -> {
            if (is(d, "priority") && !stackEmpty(d) && !harm[0] && opt(d, "Cast Harm's Way") >= 0) { harm[0] = true; return pick(d, opt(d, "Cast Harm's Way")); }
            if (is(d, "priority") && !stackEmpty(d) && harm[0] && !salve[0] && opt(d, "Cast Healing Salve") >= 0) { salve[0] = true; return pick(d, opt(d, "Cast Healing Salve")); }
            if (!is(d, "priority") && sourceName(d).contains("Healing Salve") && opt(d, "prevent") >= 0 && opt(d, "gain") >= 0) return pick(d, opt(d, "prevent"));
            if (sourceName(d).contains("Harm's Way") && (is(d, "target") || is(d, "choose"))) {
                if (opt(d, "Lightning Bolt") >= 0) return pick(d, opt(d, "Lightning Bolt"));
                if (opt(d, "Opponent") >= 0) return pick(d, opt(d, "Opponent"));
            }
            if (sourceName(d).contains("Healing Salve") && is(d, "target") && opt(d, "You") >= 0) return pick(d, opt(d, "You"));
            if ((is(d, "choose") || is(d, "chooseAbility") || is(d, "order")) && opt(d, first) >= 0 && opt(d, first.equals("Harm") ? "Salve" : "Harm") >= 0) {
                asked.add(ScriptPolicy.str(d, "kind") + ": " + ScriptPolicy.str(d, "prompt") + " " + d.getAsJsonArray("options"));
                return d.has("ordered") ? orderFirst(d, first) : pick(d, opt(d, first));
            }
            if (harm[0] && salve[0] && stackEmpty(d) && is(d, "priority")) return concede();
            return null;
        });
        play(sc, 120, new S("You", you), new S("Opponent", null));
        Map<String, Integer> life = lifeOf(you.lastState);
        System.out.println("  " + you.stats.kinds + " asked=" + asked + " life=" + life);
        check(harm[0] && salve[0], "both responses cast");
        check(!asked.isEmpty(), "the order of prevention / redirection was asked");
        check(life.get("You") == youLife && life.get("Opponent") == oppLife, first + " first: You " + youLife + ", Opponent " + oppLife + ": " + life);
    }

    // ------------------------------------------------------------------ 2026-12-17: Pariah's Shield (owner question)

    /** Four attackers at once: all their damage goes to the equipped creature; with a first striker, the rest gets through. */
    static void pariah(String file, boolean firstStrike) throws Exception {
        List<String> sc = scenarioFile(file);
        Bot you = new Bot(d -> turn(d) >= 3 && is(d, "priority") ? concede() : null);
        play(sc, 180, new S("You", you), new S("Opponent", null));
        JsonObject me = player(you.lastState, "You");
        int life = me.get("life").getAsInt();
        String grave = String.valueOf(me.get("graveyard"));
        System.out.println("  life=" + life + " goblinDied=" + grave.contains("Hulking Goblin"));
        check(grave.contains("Hulking Goblin"), "the equipped creature took the damage and died");
        if (firstStrike) check(life < 20, "the first striker killed it first, so the regular damage hit you: life " + life);
        else check(life == 20, "every attacker's damage went to the equipped creature, you stay at 20: life " + life);
    }

    // ------------------------------------------------------------------ 11. "repeat this?" (Ad Nauseam)

    static JsonObject adNauseam(int yesTimes) throws Exception {
        List<String> sc = scenarioFile("boards-adnauseam.state");
        boolean[] cast = { false };
        int[] asked = { 0 };
        Bot you = new Bot(d -> {
            if (!cast[0] && is(d, "priority") && stackEmpty(d) && opt(d, "Cast Ad Nauseam") >= 0) { cast[0] = true; return pick(d, opt(d, "Cast Ad Nauseam")); }
            if (is(d, "confirm") && sourceName(d).contains("Ad Nauseam")) {
                asked[0]++;
                return pick(d, asked[0] <= yesTimes ? 0 : 1);
            }
            if (cast[0] && stackEmpty(d) && is(d, "priority")) return concede();
            return null;
        });
        JsonObject r = play(sc, 300, new S("You", you), new S("Opponent", null));
        JsonObject me = player(you.lastState, "You");
        System.out.println("  asked=" + asked[0] + " hand=" + me.get("handSize") + " library=" + me.get("librarySize") + " life=" + me.get("life"));
        check(cast[0], "Ad Nauseam cast");
        check(!r.has("timedOut") && you.stats.errors == 0, "no hang, no errors");
        JsonObject o = new JsonObject();
        o.addProperty("asked", asked[0]);
        o.add("me", me);
        return o;
    }

    static void adNauseamStop() throws Exception {
        JsonObject o = adNauseam(5);
        check(o.get("asked").getAsInt() == 6, "asked 6 times (5 yes, then No stopped it): " + o.get("asked"));
        check(o.getAsJsonObject("me").get("handSize").getAsInt() == 6, "6 cards revealed and put in hand: " + o.getAsJsonObject("me").get("handSize"));
    }

    static void adNauseamAll() throws Exception {
        JsonObject o = adNauseam(1000);
        check(o.getAsJsonObject("me").get("librarySize").getAsInt() == 0, "always Yes: it stopped when the library was empty");
        // Forge keeps offering "repeat?" with an empty library (legal: nothing happens); the answer No always ends it
        // (review-boards-b.md B-6). The AI always answers No (RepeatAi.confirmAction), so it can never spin here.
        check(o.get("asked").getAsInt() == 1001, "1,000 Yes then No: asked 1,001 times and stopped at the No: " + o.get("asked"));
        check(o.getAsJsonObject("me").get("handSize").getAsInt() == 25, "all 25 cards in hand");
    }

    // ------------------------------------------------------------------ helpers

    static Map<String, Integer> lifeOf(JsonObject state) {
        Map<String, Integer> m = new HashMap<>();
        if (state == null) return m;
        for (JsonElement e : state.getAsJsonArray("players")) m.put(ScriptPolicy.str(e.getAsJsonObject(), "name"), e.getAsJsonObject().get("life").getAsInt());
        return m;
    }
}
