package mtgar.bridge;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import mtgar.bridge.BoardsQaTests.Bot;

/**
 * 0.3.3 (hunt N6 to N9, P1 to P8): "lethalDoubt" and "lethalDoubtFirst", what may still save you although no card in play says so
 * (Lethal.lingers, steadyAtBlocks), and that the stop after blocks never says "lethal" where you live.
 */
final class LethalDoubtTests {
    private LethalDoubtTests() {}

    static final String[][] TESTS = { { "lethalDoubt", "always" }, { "lethalDoubtFirst", "always" }, { "lethalDoubtStolen", "always" }, { "lethalDoubtCost", "always" } };

    static void run(String name) throws Exception {
        List<String> bad = new ArrayList<>();
        switch (name) {
            case "lethalDoubt" -> effects(bad);
            case "lethalDoubtFirst" -> between(bad);
            case "lethalDoubtStolen" -> stolen(bad);
            default -> cost(bad);
        }
        LiveTests.check(bad.isEmpty(), "all boards as expected; missed: " + String.join(" || ", bad));
    }

    private static final Function<JsonObject, JsonObject> NOTHING = d -> null;
    private static volatile Channel server;   // the bridge side of your seat in the board that runs

    /** The attacker's side: its own plays, then the attacks with these labels. */
    private static Function<JsonObject, JsonObject> attacks(Function<JsonObject, JsonObject> plays, String... labels) {
        return d -> {
            if (!BoardsQaTests.is(d, "attack")) return plays.apply(d);
            List<Integer> ids = new ArrayList<>();
            for (JsonElement e : d.getAsJsonArray("options"))
                for (String l : labels) if (ScriptPolicy.str(e.getAsJsonObject(), "label").matches(l)) ids.add(e.getAsJsonObject().get("id").getAsInt());
            return BoardsQaTests.pick(d, ids.stream().mapToInt(Integer::intValue).toArray());
        };
    }

    private static JsonObject you(JsonObject state) {
        if (state != null) for (JsonElement e : state.getAsJsonArray("players")) if ("You".equals(ScriptPolicy.str(e.getAsJsonObject(), "name"))) return e.getAsJsonObject();
        return new JsonObject();
    }

    /** One combat at you. doubt: "", "all" (lethalDoubt) or "first" (lethalDoubtFirst) at the question for blocks; after: your life in the end, 0 = you are dead, -1 = you live. */
    private static void board(List<String> bad, String title, String doubt, int life, int after, boolean commander, String[] names, List<Function<JsonObject, JsonObject>> brains, String... lines) throws Exception {
        JsonObject[] at = { null };
        String[] stop = { "" };
        int n = names.length;
        Bot me = new Bot(d -> { if (BoardsQaTests.is(d, "block")) at[0] = d.getAsJsonObject("state"); if (ScriptPolicy.str(d, "stop").startsWith("Blocks are set")) stop[0] = ScriptPolicy.str(d, "stop"); return brains.get(0).apply(d); });
        List<LiveGame.Seat> seats = new ArrayList<>();
        List<String> b = new ArrayList<>(List.of("turn=" + n, "activeplayer=p" + (n - 1), "activephase=MAIN1", "removesummoningsickness=true"));
        for (int i = 0; i < n; i++) {
            seats.add(new LiveGame.Seat(names[i], commander ? (i == 0 ? LiveTests.MUTANT_MENACE : LiveTests.FANTASTIC_FOUR) : i % 2 == 0 ? "mono-green.dck" : "mono-red.dck", i == 0 ? me.server = LiveTests.connect(me) : LiveTests.connect(new Bot(brains.get(i)))));
            if (i == 0) server = me.server;
            b.addAll(List.of("p" + i + "life=" + (i == 0 ? life : 30), "p" + i + "hand=", "p" + i + "library=" + BoardsQaTests.many("Craw Wurm", 12)));
        }
        if (commander) b.addAll(List.of("p0command=Kinnan, Bonder Prodigy|IsCommander", "p1command=Mister Fantastic|IsCommander"));
        for (String l : lines) { String k = l.substring(0, l.indexOf('=') + 1); b.removeIf(x -> x.startsWith(k)); b.add(l); }
        JsonObject r = LiveGame.play(LiveTests.decksDir(), seats, 7, b, commander ? forge.game.GameType.Commander : forge.game.GameType.Constructed, n, 60, Shortcuts.Options.OFF, AiStyles.Setup.NONE, null);
        Thread.sleep(150);
        boolean dead = false;
        for (JsonElement e : r.has("eliminated") ? r.getAsJsonArray("eliminated") : new JsonArray()) dead |= "You".equals(ScriptPolicy.str(e.getAsJsonObject(), "player"));
        JsonObject then = you(at[0]), end = you(me.lastState);
        int left = dead ? 0 : end.has("life") ? end.get("life").getAsInt() : -99;
        StringBuilder hits = new StringBuilder();
        if (at[0] != null && at[0].has("combat")) for (JsonElement e : at[0].getAsJsonArray("combat")) hits.append(' ').append(ScriptPolicy.str(e.getAsJsonObject(), "name")).append(' ').append(e.getAsJsonObject().get("hits"));
        System.out.println("  " + title + ": lethalDoubt " + then.get("lethalDoubt") + ", lethalDoubtFirst " + then.get("lethalDoubtFirst") + ", cantLoseLife " + then.get("cantLoseLife") + ", savedOnce " + then.get("savedOnce") + ", hits" + hits + "; in the end " + (dead ? "dead" : "life " + left) + "; " + stop[0]);
        if (at[0] == null) bad.add(title + ": no question for blocks");
        else if (then.has("lethalDoubt") != doubt.equals("all") || then.has("lethalDoubtFirst") != doubt.equals("first")) bad.add(title + ": the doubt is " + then.get("lethalDoubt") + "/" + then.get("lethalDoubtFirst") + ", not \"" + doubt + "\"");
        if (after != 0 && stop[0].contains("lethal")) bad.add(title + ": you live, and the stop says: " + stop[0]);
        if (after < 0 ? dead : left != after) bad.add(title + ": your life in the end is " + left + ", not " + after);
    }

    private static void duel(List<String> bad, String title, String doubt, boolean commander, int life, int after, Function<JsonObject, JsonObject> you, Function<JsonObject, JsonObject> opp, String... lines) throws Exception {
        board(bad, title + (commander ? " (Commander)" : ""), doubt, life, after, commander, new String[] { "You", "Opponent" }, List.of(you, attacks(opp, ".*")), lines);
    }

    static void effects(List<String> bad) throws Exception {
        String wurm = "p1battlefield=Craw Wurm", bears = "p0battlefield=Grizzly Bears";
        for (boolean commander : new boolean[] { true, false }) {
            duel(bad, "Craw Wurm, nothing else", "", commander, 6, 0, NOTHING, NOTHING, wurm, bears);
            Function<JsonObject, JsonObject> cry = HuntStopsTests.casts("Battle Cry");
            duel(bad, "Battle Cry resolved, Grizzly Bears block a 5/5 trampler", "all", commander, 3, 1, d -> BoardsQaTests.is(d, "block") ? BoardsQaTests.pick(d, 0) : cry.apply(d), NOTHING,
                    "p1battlefield=Moss Kami", bears + ";Plains;Plains;Plains", "p0hand=Battle Cry");
        }
        // told by other fields (cantLoseLife, hits), so they don't cost the word
        duel(bad, "Stunning Reversal resolved", "", false, 6, 1, HuntStopsTests.casts("Stunning Reversal"), NOTHING, wurm, bears + ";Swamp;Swamp;Swamp;Swamp", "p0hand=Stunning Reversal");
        duel(bad, "Snag resolved", "", false, 6, 6, HuntStopsTests.casts("Snag"), NOTHING, wurm, bears + ";Forest;Forest;Forest;Forest", "p0hand=Snag");
        // everyday
        duel(bad, "their emblem (creatures get +2/+2 and flying)", "", false, 8, 0, NOTHING, d -> BoardsQaTests.is(d, "priority") && BoardsQaTests.opt(d, "emblem") >= 0 ? BoardsQaTests.pick(d, BoardsQaTests.opt(d, "emblem")) : null,
                wurm + ";Elspeth, Sun's Champion|Counters:LOYALTY=7", "p0battlefield=Giant Spider");
        duel(bad, "Giant Growth on the attacker", "", false, 9, 0, NOTHING, HuntStopsTests.casts("Giant Growth>Craw Wurm"), wurm + ";Forest", "p1hand=Giant Growth", bears);
        Function<JsonObject, JsonObject> jace = attacks(d -> BoardsQaTests.is(d, "priority") && BoardsQaTests.opt(d, "gets -1/-0") >= 0 ? BoardsQaTests.pick(d, BoardsQaTests.opt(d, "gets -1/-0")) : null);
        board(bad, "Jace's +1 on your turn, then an ordinary attack: 5 damage at 5 life", "", 5, 0, false, new String[] { "You", "Opponent" }, List.of(jace, attacks(NOTHING, ".* attacks You.*")),
                "turn=1", "activeplayer=p0", wurm, "p0battlefield=Jace, Architect of Thought|Counters:LOYALTY=4;Grizzly Bears");
        duel(bad, "an Adventure waits in exile", "", false, 8, 0, NOTHING, LethalDoubtTests::gift, wurm + ";Plains;Plains", "p1hand=Faerie Guidemother", "p0battlefield=Giant Spider");
    }

    /** Something happens between the first-strike and the regular damage; and boards with a first striker where nothing does. */
    static void between(List<String> bad) throws Exception {
        String blade = "p1battlefield=Boros Swiftblade", bolt = "Lightning Bolt";
        duel(bad, "Spiritualize on a double striker", "first", false, 2, 2, HuntStopsTests.casts("Spiritualize>Boros Swiftblade"), NOTHING, blade, "p0battlefield=Plains;Plains;Plains;Grizzly Bears;Mountain", "p0hand=Spiritualize;" + bolt);
        Function<JsonObject, JsonObject> glyph = HuntStopsTests.casts("Glyph of Life>Wall of Wood"), rot = HuntStopsTests.casts("Shriveling Rot"), bond = HuntStopsTests.casts("Arcbond>Horned Turtle");
        duel(bad, "Glyph of Life on your Wall, it blocks a first striker", "first", false, 5, 2, d -> blocks(d, "Wall of Wood.* blocks White Knight.*", glyph), NOTHING, "p1battlefield=White Knight;Moss Kami", "p0battlefield=Plains;Wall of Wood", "p0hand=Glyph of Life");
        duel(bad, "Shriveling Rot, your first striker blocks a trampler", "first", false, 4, 4, d -> BoardsQaTests.is(d, "priority") || BoardsQaTests.opt(d, "is dealt damage, destroy it") < 0 ? blocks(d, "Tundra Wolves.* blocks Moss Kami.*", rot)
                : BoardsQaTests.pick(d, BoardsQaTests.opt(d, "is dealt damage, destroy it")), NOTHING, "p1battlefield=Moss Kami", "p0battlefield=Swamp;Swamp;Swamp;Swamp;Tundra Wolves", "p0hand=Shriveling Rot");
        duel(bad, "Arcbond on what your first striker blocks", "first", false, 4, 2, d -> blocks(d, "White Knight.* blocks Horned Turtle.*", bond), NOTHING, "p1battlefield=Horned Turtle;Grizzly Bears;Grizzly Bears", "p0battlefield=Mountain;Mountain;Mountain;White Knight", "p0hand=Arcbond");
        // cast after the attack, so before the question for blocks
        duel(bad, "Harsh Justice, the attacker is at 1 life", "first", false, 2, -1, HuntStopsTests.casts("Harsh Justice"), NOTHING, blade, "p1life=1", "p0battlefield=Plains;Plains;Plains;Grizzly Bears", "p0hand=Harsh Justice");
        // delayed triggers, which no card shows
        Function<JsonObject, JsonObject> blood = HuntStopsTests.casts("Searing Blood>Hill Giant");
        boolean[] list = { false };
        duel(bad, "Searing Blood on an attacker, your first striker kills it, its controller is at 3 life", "first", false, 6, -1, d -> {
            if (BoardsQaTests.is(d, "block")) list[0] = HeadlessGui.field(Decider.forChannel(server).game().getTriggerHandler(), Lethal.DELAYED) instanceof List<?> l && !l.isEmpty();
            return blocks(d, "White Knight.* blocks Hill Giant.*", blood);
        }, NOTHING, "p1life=3", "p1battlefield=Hill Giant;Craw Wurm", "p0battlefield=Mountain;Mountain;White Knight", "p0hand=Searing Blood");
        if (!list[0]) bad.add("TriggerHandler has no list " + Lethal.DELAYED + " with Searing Blood's trigger in it: Lethal.steady sees no delayed trigger");
        duel(bad, "Optimus Prime, Autobot Leader: the first striker's hit turns it into a 4/8", "first", false, 9, 1, NOTHING, NOTHING, "p1battlefield=Optimus Prime, Hero|Transformed;White Knight", "p0battlefield=Grizzly Bears");
        duel(bad, "tokens to sacrifice at the next end step (Thatcher Revolt), a first striker and Craw Wurm", "", false, 8, 0, NOTHING, HuntStopsTests.casts("Thatcher Revolt"),
                "p1battlefield=White Knight;Craw Wurm;Mountain;Mountain;Mountain", "p1hand=Thatcher Revolt", "p0battlefield=Grizzly Bears");
        // nothing changes: the clear word stays
        duel(bad, "a double striker, no spell", "", true, 2, 0, NOTHING, NOTHING, blade, "p0battlefield=Grizzly Bears;Mountain", "p0hand=" + bolt);
        duel(bad, "a first striker and Craw Wurm, lands and a mana rock", "", false, 8, 0, NOTHING, NOTHING, "p1battlefield=White Knight;Craw Wurm;Sol Ring;Temple Garden;Bojuka Bog", "p0battlefield=Grizzly Bears;Mountain", "p0hand=" + bolt);
        duel(bad, "the same first striker, Light Up the Stage resolved: they may play two exiled cards", "", false, 8, 0, NOTHING, HuntStopsTests.casts("Light Up the Stage"), "p1battlefield=White Knight;Craw Wurm;Mountain;Mountain;Mountain", "p1hand=Light Up the Stage", "p0battlefield=Grizzly Bears");
        duel(bad, "Craw Wurm, stolen from you, no first striker", "", false, 6, 0, NOTHING, NOTHING, "p1battlefield=Craw Wurm|Owner:P0", "p0battlefield=Grizzly Bears");
    }

    private static JsonObject blocks(JsonObject d, String label, Function<JsonObject, JsonObject> else_) {
        if (!BoardsQaTests.is(d, "block")) return else_.apply(d);
        for (JsonElement e : d.getAsJsonArray("options")) if (ScriptPolicy.str(e.getAsJsonObject(), "label").matches(label)) return BoardsQaTests.pick(d, e.getAsJsonObject().get("id").getAsInt());
        return null;
    }

    /** What both questions cost for one view on a big board. */
    static void cost(List<String> bad) throws Exception {
        double[] ms = { -1 };
        Function<JsonObject, JsonObject> measure = d -> {
            if (!BoardsQaTests.is(d, "block") || ms[0] >= 0) return null;
            forge.game.Game g = Decider.forChannel(server).game();   // it waits for this answer
            for (int i = 0; i < 300; i++) { Lethal.lingers(g); Lethal.steadyAtBlocks(g, g.getCombat()); }
            long t = System.nanoTime();
            for (int i = 0; i < 300; i++) { Lethal.lingers(g); Lethal.steadyAtBlocks(g, g.getCombat()); }
            ms[0] = (System.nanoTime() - t) / 300 / 1e6;
            return null;
        };
        String many = BoardsQaTests.many("White Knight", 15) + ";" + BoardsQaTests.many("Grizzly Bears", 15) + ";" + BoardsQaTests.many("Glorious Anthem", 5) + ";" + BoardsQaTests.many("Plains", 15);
        duel(bad, "a big board, all harmless", "", false, 1000, -1, measure, NOTHING, "p0battlefield=" + many, "p1battlefield=" + many);
        System.out.printf(java.util.Locale.ROOT, "  both questions for one view: %.3f ms%n", ms[0]);
        if (ms[0] < 0 || ms[0] > 3) bad.add("both questions take " + ms[0] + " ms");   // the goal is under 1; other tests may run beside this one
    }

    /** The Adventure's option reads "Cast Faerie Guidemother (Opponent, #8) - Gift of the Fae". */
    private static JsonObject gift(JsonObject d) {
        int o = BoardsQaTests.is(d, "priority") && BoardsQaTests.stackEmpty(d) ? BoardsQaTests.opt(d, "- Gift of the Fae") : BoardsQaTests.is(d, "target") ? BoardsQaTests.opt(d, "Craw Wurm") : -1;
        return o < 0 ? null : BoardsQaTests.pick(d, o);
    }

    /** Carol attacks you with the Craw Wurm she stole from Bob, and Bob, who has 2 life, with another creature. (Owner: with a capital P: Forge's GameState reads "p1" as seat 0.) */
    static void stolen(List<String> bad) throws Exception {
        for (String[] t : new String[][] { { "White Knight", "|Owner:P1", "6" }, { "Grizzly Bears", "|Owner:P1", "0" }, { "White Knight", "", "0" } }) {
            int after = Integer.parseInt(t[2]);
            board(bad, (t[1].isEmpty() ? "her own" : "stolen") + " Craw Wurm at you, " + t[0] + " at Bob", after > 0 || !t[1].isEmpty() && t[0].equals("White Knight") ? "first" : "", 6, after, false, new String[] { "You", "Bob", "Carol" },
                    List.of(NOTHING, NOTHING, attacks(NOTHING, "Craw Wurm.*You.*", t[0] + ".*Bob.*")), "p0battlefield=Grizzly Bears", "p1life=2", "p2battlefield=" + t[0] + ";Craw Wurm" + t[1]);
        }
        // 0.3.3 (E-1): Bob's Crusade goes with him
        for (String bobs : new String[] { "Crusade", "" }) {
            boolean crusade = !bobs.isEmpty();
            board(bad, "Savannah Lions at you, White Knight at Bob, who has " + (crusade ? "Crusade" : "nothing"), crusade ? "first" : "", crusade ? 3 : 2, crusade ? 1 : 0, false, new String[] { "You", "Bob", "Carol" },
                    List.of(NOTHING, NOTHING, attacks(NOTHING, "Savannah Lions.*You.*", "White Knight.*Bob.*")), "p0battlefield=Grizzly Bears", "p1life=2", "p1battlefield=" + bobs, "p2battlefield=White Knight;Savannah Lions");
        }
    }
}
