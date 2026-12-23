// Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.BoardsQaTests.is;
import static mtgar.bridge.BoardsQaTests.many;
import static mtgar.bridge.BoardsQaTests.opt;
import static mtgar.bridge.BoardsQaTests.pick;
import static mtgar.bridge.LiveTests.check;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import com.google.gson.JsonObject;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.zone.ZoneType;
import mtgar.bridge.BoardsQaTests.Bot;

/** Triggers and combos that repeat (reports after 0.3.3). Registered in LiveTests. */
final class RepeatsTests {
    private RepeatsTests() {}

    static final String GIRL = "The Unbeatable Squirrel Girl";

    private static JsonObject concede() { JsonObject r = new JsonObject(); r.addProperty("concede", true); return r; }

    /** What one measured game came to. */
    static final class Run {
        long ms, heapMb;
        int squirrels;
        final Map<String, Integer> life = new TreeMap<>();
        final Map<String, Integer> hot = new TreeMap<>();   // code on the game thread's stack, in samples of 10 ms
        List<Map.Entry<String, Integer>> top(int n) {
            List<Map.Entry<String, Integer>> l = new ArrayList<>(hot.entrySet());
            l.sort((a, b) -> b.getValue() - a.getValue());
            return l.subList(0, Math.min(n, l.size()));
        }
    }

    private static final String FOE = "Hill Giant;Grizzly Bears;Serra Angel;Mind Stone;Llanowar Elves;" + many("Plains", 3) + ";" + many("Swamp", 3) + ";" + many("Island", 2);
    private static final String HAND = "Murder;Swords to Plowshares;Counterspell;Serra Angel;Divination";

    /** Squirrel Girl's ability once with n Squirrels out: from the click until the stack is empty again. */
    static Run mine(int n, String payoffs) throws Exception {
        Run r = new Run();
        long[] t = { 0, 0 };
        boolean[] done = { false };
        Bot[] me = { null };
        me[0] = new Bot(d -> {
            if (!is(d, "priority")) return null;
            int act = opt(d, "Activate " + GIRL);
            if (act >= 0 && t[0] == 0) { t[0] = System.nanoTime(); return pick(d, act); }
            if (t[0] != 0 && BoardsQaTests.stackEmpty(d)) {
                t[1] = System.nanoTime();
                done[0] = true;
                look(r, Decider.forChannel(me[0].server).game());
                return concede();
            }
            return null;
        });
        me[0].smartStops = true;
        sample(r, t, done);
        BoardsQaTests.play(BigNumberTests.board("p0life=40", "p0hand=Giant Growth", "p0battlefield=" + GIRL + ";" + many("Forest", 5) + ";" + many("T:g_1_1_squirrel", n) + payoffs,
                "p1life=9000", "p2life=9000", "p3life=9000", "p1hand=" + HAND, "p2hand=" + HAND, "p3hand=" + HAND, "p1battlefield=" + FOE, "p2battlefield=" + FOE, "p3battlefield=" + FOE,
                "p2library=" + many("Island", 20), "p3library=" + many("Island", 20)), 600,
                new BoardsQaTests.S("You", me[0]), new BoardsQaTests.S("Ann", null), new BoardsQaTests.S("Ben", null), new BoardsQaTests.S("Cat", null));
        done[0] = true;
        r.ms = (t[1] - t[0]) / 1_000_000;
        System.out.println("  mine, " + n + " Squirrels" + payoffs + ": " + r.ms + " ms, " + r.squirrels + " after, life " + r.life + ", heap " + r.heapMb + " MB\n    " + r.top(45));
        check(t[1] != 0, "the ability resolves");
        return r;
    }

    /** An AI has Squirrel Girl and n Squirrels; you only pass: how long the first four turns take, one of each player. */
    static Run theirs(int n, String payoffs) throws Exception {
        Run r = new Run();
        long[] t = { 0, 0 };
        boolean[] done = { false };
        Bot[] me = { null };
        me[0] = new Bot(d -> {
            int turn = BoardsQaTests.player(d.getAsJsonObject("state"), "You") == null ? 0 : d.getAsJsonObject("state").get("turn").getAsInt();
            if (t[0] == 0) t[0] = System.nanoTime();   // the first question of the game
            if (turn >= 5) {
                t[1] = System.nanoTime();
                done[0] = true;
                look(r, Decider.forChannel(me[0].server).game());
                return concede();
            }
            return null;
        });
        me[0].smartStops = true;
        sample(r, t, done);
        BoardsQaTests.play(BigNumberTests.board("p0life=9000", "p0hand=", "p0battlefield=" + many("Forest", 5) + ";Grizzly Bears", "p1life=9000", "p2life=9000", "p3life=9000",
                "p1hand=", "p2hand=" + HAND, "p3hand=" + HAND, "p1battlefield=" + GIRL + ";" + many("Forest", 8) + ";" + many("T:g_1_1_squirrel", n) + payoffs, "p2battlefield=" + FOE, "p3battlefield=" + FOE,
                "p2library=" + many("Island", 20), "p3library=" + many("Island", 20)), 600,
                new BoardsQaTests.S("You", me[0]), new BoardsQaTests.S("Ann", null), new BoardsQaTests.S("Ben", null), new BoardsQaTests.S("Cat", null));
        done[0] = true;
        r.ms = (t[1] - t[0]) / 1_000_000;
        System.out.println("  an AI's, " + n + " Squirrels" + payoffs + ": " + r.ms + " ms for a round, " + r.squirrels + " after, life " + r.life + ", heap " + r.heapMb + " MB\n    " + r.top(45));
        return r;
    }

    private static void look(Run r, Game g) {
        for (Card c : g.getCardsIn(ZoneType.Battlefield)) if (c.getName().contains("Squirrel") && c.isToken()) r.squirrels++;
        for (var p : g.getPlayers()) r.life.put(p.getName(), p.getLife());
        System.gc();
        Runtime rt = Runtime.getRuntime();
        r.heapMb = (rt.totalMemory() - rt.freeMemory()) >> 20;
    }

    private static void sample(Run r, long[] t, boolean[] done) {
        Thread s = new Thread(() -> {
            while (!done[0]) {
                try { Thread.sleep(10); } catch (InterruptedException e) { return; }
                if (t[0] == 0) continue;
                for (StackTraceElement[] st : Thread.getAllStackTraces().values()) {
                    boolean loop = false;   // the game's thread, or the one an AI weighs its plays on
                    Set<String> seen = new HashSet<>();
                    for (StackTraceElement f : st) {
                        if (f.getMethodName().equals("mainLoopStep") || f.getClassName().endsWith(".AiController") && f.getMethodName().startsWith("lambda$chooseSpellAbilitiesToPlay")) { loop = true; break; }
                        if (f.getClassName().startsWith("forge") || f.getClassName().startsWith("mtgar")) seen.add(f.getClassName().replaceAll(".*\\.", "") + "." + f.getMethodName());
                    }
                    if (loop) for (String m : seen) r.hot.merge(m, 1, Integer::sum);
                }
            }
        });
        s.setDaemon(true);
        s.start();
    }

    /** fb-0183: every trigger still happens, and the AIs don't think in full about each one (they did, for minutes, as life changed each time). */
    static void squirrelTriggers() throws Exception {
        long before = PlayerReportTests.saved();
        Run r = mine(20, ";Impact Tremors;Soul Warden");
        long saved = PlayerReportTests.saved() - before;
        System.out.println("  decisions saved: " + saved);
        check(r.squirrels == 40, "20 Squirrels become 40: " + r.squirrels);
        for (String foe : new String[] { "Ann", "Ben", "Cat" }) check(r.life.get(foe) == 9000 - 20, foe + " lost a life for each new one: " + r.life);
        check(r.life.get("You") >= 60, "Soul Warden saw each one: " + r.life);
        // 40 triggers, three AIs: each thinks for number 1, 2, 3, 8, 16 and the last of both kinds, and when a life total reaches another band
        check(saved >= 45, "the AIs don't think everything through again for each trigger: " + saved + " of 120 decisions saved");
    }

    /** fb-0183: a measurement, only when named. */
    static void squirrelMeasure() throws Exception {
        mine(50, "");
        mine(200, "");
        mine(25, ";Impact Tremors;Soul Warden");
        mine(50, ";Impact Tremors;Soul Warden");
    }

    static void squirrelMeasureAi() throws Exception {
        theirs(25, "");
        theirs(50, "");
        theirs(25, ";Impact Tremors;Soul Warden");
    }

    // ------------------------------------------------------------------ fb-0131, fb-0138: Sprout Swarm

    /** What the offer was, how many Saprolings are out at the end, your life, how often the spell was cast by hand. */
    static final class Swarm { JsonObject offer; int saprolings, life, byHand; final List<String> prompts = new ArrayList<>(); final List<String> ends = new ArrayList<>(); }

    /** Casts this spell again and again by hand (bought back, convoked), at most `most` times, and takes the first repeat offered, for n rounds. */
    private static Swarm swarm(String spell, int most, int n, String hand, String battlefield, int life) throws Exception {
        Swarm s = new Swarm();
        boolean[] over = { false };
        Bot you = new Bot(d -> {
            if (over[0]) return null;
            String prompt = ScriptPolicy.str(d, "prompt");
            if (s.prompts.size() < 12) s.prompts.add(ScriptPolicy.str(d, "kind") + ": " + prompt.replace("\n", " / "));
            if (d.has("cycleOffer") && s.offer != null || is(d, "priority") && BoardsQaTests.stackEmpty(d) && (s.byHand >= most && s.offer == null || opt(d, "Cast " + spell) < 0)) { over[0] = true; return concede(); }
            if (d.has("cycleOffer")) {
                s.offer = d;
                JsonObject r = new JsonObject(), c = new JsonObject();
                r.addProperty("seq", d.get("seq").getAsInt());
                r.add("choose", d.getAsJsonObject("cycleOffer").get("answer"));
                c.addProperty("n", n);
                r.add("cycle", c);
                return r;
            }
            if (is(d, "priority")) {
                if (!BoardsQaTests.stackEmpty(d)) return null;
                if (s.offer != null) { over[0] = true; return concede(); }   // the repeat has ended
                s.byHand++;
                return pick(d, opt(d, "Cast " + spell));
            }
            if (is(d, "target") && opt(d, "Bob") >= 0) return pick(d, opt(d, "Bob"));
            if (opt(d, "Buyback") >= 0) return pick(d, opt(d, "Buyback"));
            if (is(d, "convoke")) {   // one creature per question, then OK
                for (var e : d.getAsJsonArray("options")) if (ScriptPolicy.str(e.getAsJsonObject(), "label").startsWith("Saproling") && !e.getAsJsonObject().has("selected")
                        && ScriptPolicy.str(d, "prompt").contains("Remaining mana cost is {")) return pick(d, e.getAsJsonObject().get("id").getAsInt());
                return pick(d, opt(d, "OK"));
            }
            return null;
        });
        you.smartStops = true;
        BoardsQaTests.play(BigNumberTests.board("p0life=" + life, "p0hand=" + hand, "p0battlefield=" + battlefield, "p1life=40", "p1battlefield="), 120,
                new BoardsQaTests.S("You", you), new BoardsQaTests.S("Bob", null));
        for (var c : BoardsQaTests.player(you.lastState, "You").getAsJsonArray("battlefield")) if (ScriptPolicy.str(c.getAsJsonObject(), "name").startsWith("Saproling")) s.saprolings++;
        s.life = BoardsQaTests.player(you.lastState, "You").get("life").getAsInt();
        for (JsonObject m : you.kept) if ("loop".equals(ScriptPolicy.str(m, "type")) && m.has("reason")) s.ends.add(m.get("done") + ": " + ScriptPolicy.str(m, "reason"));
        System.out.println("  " + spell + ": " + s.byHand + " by hand, offer " + (s.offer == null ? null : s.offer.get("cycleOffer")) + ", " + s.saprolings + " Saprolings, life " + s.life + ", " + s.ends + "\n    " + s.prompts);
        return s;
    }

    /**
     * A combo of one spell that comes back to your hand (Sprout Swarm bought back, paid by convoke, untapped by Intruder Alarm) has no
     * activated ability in it and got no offer. The same card cast three times is one now; three different cards of one name are not.
     */
    static void sproutSwarm() throws Exception {
        String six = many("T:g_1_1_saproling", 6);
        Swarm s = swarm("Sprout Swarm", 6, 20, "Sprout Swarm", "Intruder Alarm;" + six, 20);
        check(s.offer != null && s.byHand == 3, "offered after three rounds by hand: " + s.byHand + " " + (s.offer == null ? null : s.offer.get("cycleOffer")));
        JsonObject o = s.offer.getAsJsonObject("cycleOffer");
        check("Sprout Swarm".equals(ScriptPolicy.str(o, "source")), "named after the spell: " + o);
        check(o.get("cap").getAsInt() == 200, "it adds a creature a round: at most 200: " + o);
        check(s.saprolings == 6 + 3 + 20 && s.ends.toString().contains("Repeated 20 times"), "3 rounds by hand and 20 repeated: " + s.saprolings + " " + s.ends);
        // Eidolon of the Great Revel: 2 damage for each cast: it stops before the last life
        Swarm e = swarm("Sprout Swarm", 6, 100, "Sprout Swarm", "Intruder Alarm;Eidolon of the Great Revel;" + six, 20);
        check(e.offer != null && e.life > 0 && e.life <= 2 && e.ends.toString().contains("could cost your last life"), "stops with life left: " + e.life + " " + e.ends);
        // no Intruder Alarm: once the creatures are tapped the repeat ends by itself
        Swarm t = swarm("Sprout Swarm", 6, 100, "Sprout Swarm", many("T:g_1_1_saproling", 22), 20);
        check(t.offer != null && t.saprolings < 22 + 12 && !t.ends.isEmpty(), "out of creatures: it stops: " + t.saprolings + " " + t.ends);
        // five Lightning Bolts are five cards, no combo
        Swarm b = swarm("Lightning Bolt", 5, 5, many("Lightning Bolt", 5), many("Mountain", 5), 20);
        check(b.offer == null && b.byHand == 5, "the same spell from different cards is never offered: " + b.byHand);
    }
}
