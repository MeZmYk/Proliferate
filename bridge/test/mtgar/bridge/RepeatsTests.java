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
        long ms, heapMb, saved;
        int squirrels, swarms;
        final Map<String, Integer> life = new TreeMap<>();
        final Map<String, Integer> hot = new TreeMap<>();   // code on the game thread's stack, in samples of 10 ms
        final Map<String, Integer> part = new TreeMap<>();  // the same samples, each counted once: whose work it was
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
        for (Card c : g.getCardsIn(ZoneType.Battlefield)) if (c.getName().contains("Squirrel") && c.isToken()) r.squirrels++; else if (c.getName().equals("Scute Swarm")) r.swarms++;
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
                    if (loop && java.util.Arrays.stream(st).anyMatch(f -> f.getMethodName().equals("mainLoopStep"))) r.part.merge(seen.contains("AiController.chooseSpellAbilityToPlay") ? "AI thinks" : seen.contains("BridgeController.chooseSpellAbilityToPlay") ? "your priority"
                            : seen.contains("Game.fireEvent") ? "events to the page" : seen.contains("MagicStack.resolveStack") ? "trigger resolves"
                            : seen.contains("PhaseHandler.checkStateBasedEffects") ? "state-based checks" : "other", 1, Integer::sum);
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
        // 40 triggers, three AIs: each thinks for number 1 and 16 of both kinds, for the last, and when a life total reaches another band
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

    // ------------------------------------------------------------------ fb-0162, fb-0203, fb-0206: Scute Swarm

    /** One land with n Scute Swarms out, beside these other cards of yours: from the land until the stack is empty again. */
    static Run swarm(int n, String payoffs, String hand) throws Exception {
        Run r = new Run();
        long[] t = { 0, 0 };
        boolean[] done = { false };
        Bot[] me = { null };
        me[0] = new Bot(d -> {
            if (!is(d, "priority")) return null;
            int land = opt(d, "Play Forest");
            if (land >= 0 && t[0] == 0) { t[0] = System.nanoTime(); return pick(d, land); }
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
        long before = PlayerReportTests.saved();
        BoardsQaTests.play(BigNumberTests.board("p0life=40", "p0hand=Forest;Giant Growth", "p0battlefield=" + many("Forest", 6) + ";" + many("Scute Swarm", n) + payoffs,
                "p1life=9000", "p2life=9000", "p3life=9000", "p1hand=" + hand, "p2hand=" + hand, "p3hand=" + hand, "p1battlefield=" + FOE, "p2battlefield=" + FOE, "p3battlefield=" + FOE,
                "p2library=" + many("Island", 20), "p3library=" + many("Island", 20)), 900,
                new BoardsQaTests.S("You", me[0]), new BoardsQaTests.S("Ann", null), new BoardsQaTests.S("Ben", null), new BoardsQaTests.S("Cat", null));
        done[0] = true;
        r.saved = PlayerReportTests.saved() - before;
        r.ms = (t[1] - t[0]) / 1_000_000;
        System.out.println("  " + n + " Scute Swarms" + payoffs + ": " + r.ms + " ms, " + r.swarms + " after, life " + r.life + ", decisions saved " + r.saved + "\n    by part " + r.part + "\n    " + r.top(70));
        check(t[1] != 0, "the triggers resolve");
        return r;
    }

    /** fb-0203, fb-0206: every token sets off Soul Warden, so the stack doesn't get shorter each time; no decision was saved then. */
    static void swarmTriggers() throws Exception {
        long thought = PlayerReportTests.counter("THOUGHT");
        Run r = swarm(24, ";Soul Warden", HAND);
        thought = PlayerReportTests.counter("THOUGHT") - thought;
        System.out.println("  thought through in full: " + thought + ", saved: " + r.saved);
        check(r.swarms >= 45 && r.swarms <= 48, "every trigger still makes its token (each AI has two cards it may use on a Swarm): " + r.swarms);
        check(r.life.get("You") >= 61, "Soul Warden saw each one: " + r.life);
        // 48 triggers, three AIs: each thinks for number 1 and 16 of both kinds, again after a card of its own, and for the last (0 saved before)
        check(r.saved >= 75, "the AIs don't think everything through again for each trigger: " + r.saved + " of 144 decisions saved");
    }

    /** The same pile, and halfway through it you cast a big creature with flash: an AI with a Counterspell still answers it. */
    static void swarmAnswer() throws Exception {
        long before = PlayerReportTests.saved();
        long[] at = { 0, 0 };   // decisions saved when the spell was cast; triggers waiting then
        String[] end = { null };
        Bot[] me = { null };
        me[0] = new Bot(d -> {
            if (!is(d, "priority")) return null;
            Game g = Decider.forChannel(me[0].server).game();
            int land = opt(d, "Play Forest"), big = opt(d, "Cast Cloudthresher");
            if (land >= 0) return pick(d, land);
            if (big >= 0 && at[1] == 0 && g.getStack().size() >= 2 && g.getStack().size() <= 14) {
                at[0] = PlayerReportTests.saved() - before;
                at[1] = g.getStack().size();
                return pick(d, big);
            }
            if (at[1] != 0 && BoardsQaTests.stackEmpty(d)) {
                for (Card c : g.getCardsInGame()) if (c.getName().equals("Cloudthresher")) end[0] = String.valueOf(c.getZone().getZoneType());
                return concede();
            }
            return null;
        });
        String foe = many("Island", 4) + ";Hill Giant", hand = "Counterspell;Divination";
        BoardsQaTests.play(BigNumberTests.board("p0life=40", "p0hand=Forest;Giant Growth;Cloudthresher", "p0battlefield=" + many("Forest", 6) + ";" + many("Scute Swarm", 24) + ";Soul Warden",
                "p1life=9000", "p2life=9000", "p3life=9000", "p1hand=" + hand, "p2hand=" + hand, "p3hand=" + hand, "p1battlefield=" + foe, "p2battlefield=" + foe, "p3battlefield=" + foe,
                "p1library=" + many("Island", 20), "p2library=" + many("Island", 20), "p3library=" + many("Island", 20)), 300,
                new BoardsQaTests.S("You", me[0]), new BoardsQaTests.S("Ann", null), new BoardsQaTests.S("Ben", null), new BoardsQaTests.S("Cat", null));
        System.out.println("  Cloudthresher cast with " + at[1] + " waiting, " + at[0] + " decisions saved by then, ended in " + end[0]);
        check(at[0] > 0, "the AIs were passing on the pile without thinking when the spell came: " + at[0]);
        check("Graveyard".equals(end[0]), "an AI counters the spell cast in the middle of the pile: " + end[0]);
    }

    /** A measurement, only when named. SWARM_BOARDS=100,300,100+Soul Warden */
    static void swarmMeasure() throws Exception {
        String boards = System.getenv("SWARM_BOARDS");
        for (String b : (boards == null ? "100,300,50+Soul Warden" : boards).split(",")) {
            String[] x = b.split("\\+", 2);
            swarm(Integer.parseInt(x[0]), x.length > 1 ? ";" + x[1] : "", HAND);
        }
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

    // ------------------------------------------------------------------ fb-0196, fb-0197

    /** One combo played by hand and repeated: the offers, how the repeats ended, every question. */
    static final class Combo {
        final List<JsonObject> offers = new ArrayList<>(), ends = new ArrayList<>();
        final List<Integer> byHandAtOffer = new ArrayList<>();
        final List<String> asked = new ArrayList<>();
        int byHand;
        Bot you;
        int asked(String text) { return (int) asked.stream().filter(a -> a.contains(text)).count(); }
        int count(String zone, String card) {
            int n = 0;
            for (var c : BoardsQaTests.player(you.lastState, zone.equals("exile") ? "Bob" : "You").getAsJsonArray(zone)) if (card.isEmpty() || ScriptPolicy.str(c.getAsJsonObject(), "name").equals(card)) n++;
            return n;
        }
    }

    /** This reply with smart stops on, and Hold pressed. */
    private static JsonObject stops(boolean hold, JsonObject r) {
        JsonObject s = new JsonObject();
        s.addProperty("enabled", true);
        s.addProperty("oppPace", "off");
        s.addProperty("autoEndTurn", false);
        if (hold) s.addProperty("hold", true);
        r.add("smartStops", s);
        return r;
    }

    /**
     * Plays this board by hand (hand: the answer to a question, null = the usual one), takes each repeat offered for the next of
     * these numbers of rounds (-1: 500, and Stop is pressed at once), and concedes at the offer after the last one or once `most` rounds were begun by hand.
     */
    private static Combo combo(List<String> board, String begins, int most, java.util.function.Function<JsonObject, JsonObject> hand, int... rounds) throws Exception {
        Combo c = new Combo();
        boolean[] over = { false }, stop = { false };
        c.you = new Bot(d -> {
            if (over[0]) return null;
            c.asked.add(ScriptPolicy.str(d, "kind") + ": " + ScriptPolicy.str(d, "prompt").replace("\n", " / ") + (d.has("cycleOffer") ? " OFFER " + d.get("cycleOffer") : ""));
            if (d.has("cycleOffer")) {
                c.offers.add(d);
                c.byHandAtOffer.add(c.byHand);
                if (c.offers.size() > rounds.length) { over[0] = true; return concede(); }
                JsonObject r = new JsonObject(), n = new JsonObject();
                r.addProperty("seq", d.get("seq").getAsInt());
                r.add("choose", d.getAsJsonObject("cycleOffer").get("answer"));
                int times = rounds[c.offers.size() - 1];
                stop[0] = times < 0;
                n.addProperty("n", times < 0 ? 500 : times);
                r.add("cycle", n);
                return r;
            }
            JsonObject r = hand.apply(d);
            if (r != null && !r.has("smartStops")) stops(false, r);
            if (is(d, "priority") && BoardsQaTests.stackEmpty(d) && (r == null || c.byHand >= most)) { over[0] = true; return concede(); }
            if (r != null && r.has("choose") && is(d, "priority")
                    && ScriptPolicy.str(d.getAsJsonArray("options").get(r.getAsJsonArray("choose").get(0).getAsInt()).getAsJsonObject(), "label").startsWith(begins)) c.byHand++;
            return r;
        }) {
            @Override
            public synchronized JsonObject onMessage(JsonObject m) {
                if (stop[0] && "loop".equals(ScriptPolicy.str(m, "type")) && m.get("running").getAsBoolean()) {
                    stop[0] = false;
                    Decider.forChannel(server).stops.apply(BoardsQaTests.j("{'loopStop':true}"), null);   // the table's Stop
                }
                return super.onMessage(m);
            }
        };
        BoardsQaTests.play(board, 120, new BoardsQaTests.S("You", c.you), new BoardsQaTests.S("Bob", null));
        for (JsonObject m : c.you.kept) if ("loop".equals(ScriptPolicy.str(m, "type")) && m.has("reason")) c.ends.add(m);
        System.out.println("  by hand " + c.byHand + ", offers " + c.offers.size() + " at " + c.byHandAtOffer + ", ends " + c.ends);
        return c;
    }

    private static String ends(Combo c) { return c.ends.stream().map(m -> m.get("done") + ": " + ScriptPolicy.str(m, "reason")).toList().toString(); }

    /** fb-0196: Ancestral Statue returning itself, soon cast for nothing with Animar: the same card each round. */
    static void statueRepeat() throws Exception {
        java.util.function.Function<JsonObject, JsonObject> self = d -> {
            if (is(d, "priority") && BoardsQaTests.stackEmpty(d)) return pick(d, opt(d, "Cast Ancestral Statue"));
            if (is(d, "select") && opt(d, "Ancestral Statue") >= 0) return pick(d, opt(d, "Ancestral Statue"));
            return null;
        };
        // paid for twice, then free: the first three rounds alike are the third to the fifth
        Combo c = combo(BoardsQaTests.scenarioFile("repeat-statue.state"), "Cast Ancestral Statue", 9, self, 5);
        check(c.offers.size() == 2 && c.byHandAtOffer.get(0) == 5, "offered after three free rounds: " + c.byHandAtOffer + " " + c.asked);
        check("Ancestral Statue".equals(ScriptPolicy.str(c.offers.get(0).getAsJsonObject("cycleOffer"), "source")) && ends(c).equals("[5: Repeated 5 times]"), "5 more rounds: " + ends(c));
        // four Statues cast one after the other, each returning a Mind Stone: four cards, no combo
        List<String> board = new ArrayList<>(BoardsQaTests.scenarioFile("repeat-statue.state"));
        board.removeIf(l -> l.startsWith("p0hand") || l.startsWith("p0battlefield"));
        board.addAll(List.of("p0hand=" + many("Ancestral Statue", 4), "p0battlefield=Animar, Soul of Elements|Counters:P1P1=4;" + many("Mind Stone", 4)));
        Combo four = combo(board, "Cast Ancestral Statue", 9, d -> {
            if (is(d, "priority") && BoardsQaTests.stackEmpty(d)) return opt(d, "Cast Ancestral Statue") < 0 ? null : pick(d, opt(d, "Cast Ancestral Statue"));
            return is(d, "select") ? pick(d, opt(d, "Mind Stone")) : null;
        }, 5);
        check(four.offers.isEmpty() && four.byHand == 4 && four.count("hand", "Mind Stone") == 4, "different Statues are never offered: " + four.byHand + " " + four.asked);
    }

    /** fb-0196: Shrieking Drake returning itself, tapped for mana while its own trigger waits. */
    static void drakeRepeat() throws Exception {
        // the stop to tap it comes from Hold, pressed each round with the cast and again over the Drake itself
        boolean[] over = { false };
        Combo c = combo(BoardsQaTests.scenarioFile("repeat-drake.state"), "Cast Shrieking Drake", 8, d -> {
            if (opt(d, "BLUE") >= 0) return pick(d, opt(d, "BLUE"));
            if (is(d, "select") && opt(d, "Shrieking Drake") >= 0) return pick(d, opt(d, "Shrieking Drake"));
            if (!is(d, "priority")) return null;
            if (BoardsQaTests.stackEmpty(d)) { over[0] = true; return opt(d, "Cast Shrieking Drake") < 0 ? null : stops(true, pick(d, opt(d, "Cast Shrieking Drake"))); }
            int tap = opt(d, "Tap for mana: Shrieking Drake");
            if (tap >= 0 || !over[0]) return tap < 0 ? null : pick(d, tap);
            over[0] = false;
            return stops(true, pick(d, opt(d, "Pass")));
        }, 5);
        check(c.offers.size() == 2 && c.byHandAtOffer.get(0) == 3 && ends(c).equals("[5: Repeated 5 times]"), "with Hold: " + c.byHandAtOffer + " " + ends(c) + " " + c.asked);
        // the stop comes from the reminder about an exiled card: passed over the Drake, used over its trigger
        List<String> board = new ArrayList<>(BoardsQaTests.scenarioFile("repeat-drake.state"));
        board.removeIf(l -> l.startsWith("p0battlefield") || l.startsWith("p1library"));
        board.addAll(List.of("p0battlefield=Enduring Vitality;Shang-Chi, Master of Kung Fu;Badgermole Cub;Kinnan, Bonder Prodigy;Knacksaw Clique;Island", "p1library=Healing Salve;" + many("Plains", 9)));
        boolean[] exiled = { false };
        Combo r = combo(board, "Cast Shrieking Drake", 8, d -> {
            if (opt(d, "BLUE") >= 0) return pick(d, opt(d, "BLUE"));
            if (is(d, "select") && opt(d, "Shrieking Drake") >= 0) return pick(d, opt(d, "Shrieking Drake"));
            if (!is(d, "priority")) return null;
            if (BoardsQaTests.stackEmpty(d)) {
                int tap = exiled[0] ? -1 : opt(d, "Tap for mana: Knacksaw Clique");
                if (tap >= 0) return pick(d, tap);
                if (!exiled[0]) { exiled[0] = true; return pick(d, opt(d, "Activate Knacksaw Clique")); }
                return opt(d, "Cast Shrieking Drake") < 0 ? null : pick(d, opt(d, "Cast Shrieking Drake"));
            }
            int tap = opt(d, "Tap for mana: Shrieking Drake");
            return tap >= 0 ? pick(d, tap) : null;
        }, 5);
        check(r.asked("Mana is floating") >= 6, "the reminder came over the Drake and over its trigger: " + r.asked);
        check(r.offers.size() == 2 && ends(r).equals("[5: Repeated 5 times]"), "with the reminder's stop: " + r.byHandAtOffer + " " + ends(r) + " " + r.asked);
    }

    /** fb-0197: the reminder about exiled cards you could play with floating mana doesn't stop a running repeat, nor hide the next offer. */
    static void repeatReminder() throws Exception {
        java.util.function.Function<JsonObject, JsonObject> clique = d -> {
            if (opt(d, "BLUE") >= 0) return pick(d, opt(d, "BLUE"));
            if (!is(d, "priority") || !BoardsQaTests.stackEmpty(d)) return null;
            int tap = opt(d, "Tap for mana: Knacksaw Clique"), act = opt(d, "Activate Knacksaw Clique");
            return tap >= 0 ? pick(d, tap) : act >= 0 ? pick(d, act) : null;
        };
        Combo c = combo(BoardsQaTests.scenarioFile("repeat-clique.state"), "Activate Knacksaw Clique", 12, clique, 12);
        check(c.byHandAtOffer.equals(List.of(3, 3)) && ends(c).equals("[12: Repeated 12 times]"), "3 rounds by hand, 12 repeated, nothing asked between: " + c.byHandAtOffer + " " + ends(c) + " " + c.asked);
        check(c.count("exile", "") == 15 && c.count("exile", "Healing Salve") == 1, "15 of Bob's cards are exiled, none was played: " + c.count("exile", ""));
        // the instant is exiled first, so the reminder comes in the rounds by hand, but not in the first; Stop, and three more by hand
        List<String> board = new ArrayList<>(BoardsQaTests.scenarioFile("repeat-clique.state"));
        board.removeIf(l -> l.startsWith("p1library"));
        board.add("p1library=Healing Salve;" + many("Plains", 29));
        Combo s = combo(board, "Activate Knacksaw Clique", 12, clique, -1, 4);
        check(s.asked("Mana is floating") >= 2, "the reminder came by hand: " + s.asked);
        check(s.byHandAtOffer.equals(List.of(3, 6, 6)) && s.ends.size() == 2 && ends(s).contains("You stopped it") && ends(s).contains("4: Repeated 4 times"),
                "offered after three rounds, and after Stop again after three more: " + s.byHandAtOffer + " " + ends(s) + " " + s.asked);
    }
}
