package mtgar.bridge;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * 0.3.4, player reports about paying: fb-0176 (convoke spells "forced", Peri Brown) and fb-0178 (Vivi Ornitier's blue and red).
 * Each entry of TESTS: name, "always" or "named" (runs only when named).
 */
final class ManaReportsTests {
    private ManaReportsTests() {}

    static final String[][] TESTS = {
        {"convokeOffered", "always"}, {"convokeCast", "always"}, {"convokeTheirTurn", "always"}, {"viviSplit", "always"}, {"viviNoQuestion", "always"}, {"viviCancel", "always"},
    };

    static void run(String name) throws Exception {
        switch (name) {
            case "convokeOffered" -> offered();
            case "convokeCast" -> cast();
            case "convokeTheirTurn" -> theirTurn();
            case "viviSplit" -> split();
            case "viviNoQuestion" -> noQuestion();
            case "viviCancel" -> cancel();
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }

    // ------------------------------------------------------------------ harness

    private static List<String> board(boolean theirs, String... lines) {
        List<String> b = new ArrayList<>(List.of("turn=" + (theirs ? 2 : 1), "activeplayer=" + (theirs ? "p1" : "p0"), "activephase=MAIN1", "removesummoningsickness=true",
                "p0life=30", "p1life=30", "p0hand=", "p1hand=" + (theirs ? "Craw Wurm" : ""), "p0battlefield=", "p1battlefield=" + BoardsQaTests.many("Forest", 7),
                "p0library=" + BoardsQaTests.many("Island", 12), "p1library=" + BoardsQaTests.many("Forest", 12)));
        for (String l : lines) { String k = l.substring(0, l.indexOf('=') + 1); b.removeIf(x -> x.startsWith(k)); b.add(l); }
        return b;
    }

    private static final class Brain implements java.util.function.Function<JsonObject, JsonObject> {
        Seat seat;
        @Override public JsonObject apply(JsonObject d) { return seat.answer(d); }
    }

    /**
     * Your seat: casts `card` the first time it is offered as payable, taps `helpers` for convoke (names, in that order), pays with
     * Auto, or with `first` before it. `amounts` answers a "divide" question (part of the option's words -> how much; null: Cancel).
     */
    private static final class Seat extends BoardsQaTests.Bot {
        final String card, aim, first;
        final List<String> helpers;
        final List<String> says = new ArrayList<>();      // what the card said at each priority until it was cast: "T1 MAIN1 yes"
        final List<JsonObject> divides = new ArrayList<>();
        final List<Map<String, Integer>> answers = new ArrayList<>();
        final boolean play;
        boolean cast;
        boolean anyway;   // "Click again to try anyway": her mana isn't counted when the table says what is castable
        int pays, firsts;
        JsonObject after;   // the state at the first priority after the cast

        Seat(String card, boolean play, String aim, String first, List<String> helpers) {
            this(new Brain(), card, play, aim, first, helpers);
        }

        private Seat(Brain brain, String card, boolean play, String aim, String first, List<String> helpers) {
            super(brain);
            brain.seat = this;
            this.card = card; this.play = play; this.aim = aim; this.first = first; this.helpers = new ArrayList<>(helpers);
        }

        @Override
        public synchronized JsonObject onMessage(JsonObject msg) {
            JsonObject r = super.onMessage(msg);
            if (r != null && !r.has("concede")) {
                JsonObject s = BoardsQaTests.j("{'enabled':true,'oppPace':'off','autoEndTurn':true}");
                if (cast && after == null) s.addProperty("hold", true);   // through the target question too
                r.add("smartStops", s);
            }
            return r;
        }

        /** Null: ScriptPolicy's own answer (pass, the first option...). */
        JsonObject answer(JsonObject d) {
            if (BoardsQaTests.is(d, "priority")) {
                if (cast) {
                    if (after == null) after = d.getAsJsonObject("state");
                    return BoardsQaTests.turn(d) > 2 ? BoardsQaTests.concede() : null;
                }
                if (BoardsQaTests.turn(d) > 2) return BoardsQaTests.concede();
                String s = says(d, card);
                says.add("T" + BoardsQaTests.turn(d) + " " + BoardsQaTests.phase(d) + " " + s);
                if (!play) return BoardsQaTests.concede();
                if (!s.equals("yes") && (!anyway || s.equals("-"))) return null;
                cast = true;
                return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Cast " + card));
            }
            if (BoardsQaTests.is(d, "convoke")) {
                for (JsonElement e : d.getAsJsonArray("options")) {
                    JsonObject o = e.getAsJsonObject();
                    if (helpers.isEmpty() || o.has("selected") || !ScriptPolicy.str(o, "label").contains(helpers.get(0))) continue;
                    helpers.remove(0);
                    return BoardsQaTests.pick(d, o.get("id").getAsInt());
                }
                return BoardsQaTests.pick(d, BoardsQaTests.okButton(d));
            }
            if (BoardsQaTests.is(d, "divide") && !answers.isEmpty()) {
                divides.add(d.deepCopy());
                Map<String, Integer> want = answers.remove(0);
                if (want == null) return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Cancel"));
                JsonObject r = new JsonObject(), a = new JsonObject();
                r.addProperty("seq", d.get("seq").getAsInt());
                for (Map.Entry<String, Integer> w : want.entrySet()) a.addProperty(String.valueOf(BoardsQaTests.opt(d, w.getKey())), w.getValue());
                r.add("amounts", a);
                return r;
            }
            if (BoardsQaTests.is(d, "divide")) divides.add(d.deepCopy());
            if (BoardsQaTests.is(d, "payMana")) {
                if (++pays > 12) return BoardsQaTests.concede();
                int f = first == null || firsts > 3 ? -1 : BoardsQaTests.opt(d, first);
                if (f >= 0) { firsts++; return BoardsQaTests.pick(d, f); }
                int auto = BoardsQaTests.opt(d, "Auto");
                return BoardsQaTests.pick(d, auto >= 0 ? auto : BoardsQaTests.opt(d, "Cancel"));
            }
            if (BoardsQaTests.is(d, "target") && aim != null && BoardsQaTests.opt(d, aim) >= 0) return BoardsQaTests.pick(d, BoardsQaTests.opt(d, aim));
            return null;
        }

        String pool() { return after == null ? "never cast" : BoardsQaTests.player(after, "You").getAsJsonObject("manaPool").toString(); }

        int count(String who, String zone, String name) { return BoardsQaTests.count(lastState, who, zone, name); }
    }

    /** "yes" (payable as shown), "maybe: why" (the "?" on the card), "no: why" or "-" (not offered). */
    private static String says(JsonObject d, String card) {
        String best = "-";
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (!ScriptPolicy.str(o, "label").startsWith("Cast " + card)) continue;
            if (!o.has("affordable") || o.get("affordable").getAsBoolean()) return "yes";
            best = (o.has("maybe") && o.get("maybe").getAsBoolean() ? "maybe: " : "no: ") + ScriptPolicy.str(o, "reason");
        }
        return best;
    }

    /** The opponent casts Craw Wurm on their own turn when they have it. */
    private static BoardsQaTests.Bot opponent() {
        return new BoardsQaTests.Bot(d -> BoardsQaTests.is(d, "priority") && BoardsQaTests.stackEmpty(d) && BoardsQaTests.opt(d, "Cast Craw Wurm") >= 0
                ? BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Cast Craw Wurm")) : null);
    }

    private static Seat go(Seat you, List<String> board) throws Exception {
        BoardsQaTests.play(board, 60, new BoardsQaTests.S("You", you), new BoardsQaTests.S("Opponent", opponent()));
        return you;
    }

    // ------------------------------------------------------------------ fb-0176

    private static final String PERI = "Peri Brown|Tapped;";

    /** Your own turn, too few lands: is the spell shown as castable exactly when the creatures can pay? */
    private static void offered() throws Exception {
        String wall = "Wall of Wood";
        Object[][] rows = {   // hand, battlefield, payable?, why
            { "Stoke the Flames", "Mountain|Tapped;Hill Giant;Hill Giant;Grizzly Bears;Grizzly Bears", true, "its own convoke: two red creatures and two more" },
            { "Stoke the Flames", "Mountain|Tapped;Hill Giant;Grizzly Bears;Grizzly Bears;Grizzly Bears", false, "one red creature for {R}{R}" },
            { "Siege Wurm", "Avacyn's Pilgrim;Avacyn's Pilgrim;" + BoardsQaTests.many("Hill Giant", 5), true, "{5}{G}{G}: a Pilgrim makes {W}, but it is green and can be tapped for {G}" },
            { "Siege Wurm", "Avacyn's Pilgrim;" + BoardsQaTests.many("Hill Giant", 6), false, "only one green creature for {G}{G}" },
            { "Steel Hellkite", PERI + "Forest;Forest;" + BoardsQaTests.many(wall, 4), true, "Peri Brown: two lands and four creatures for {6}" },
            { "Steel Hellkite", PERI + "Forest;Forest;" + BoardsQaTests.many(wall, 3), false, "one short" },
            { "Steel Hellkite", "Peri Brown;" + BoardsQaTests.many(wall, 5), true, "Peri Brown herself can be tapped too" },
            { "The Sixth Doctor", PERI + "Forest;Island;" + BoardsQaTests.many(wall, 4), true, "a legendary creature is historic: {4}{G}{U}" },
            { "Venser, Shaper Savant", PERI + "Merfolk of the Pearl Trident;Merfolk of the Pearl Trident;Hill Giant;Hill Giant", true, "{2}{U}{U} from two blue creatures and two more" },
            { "Venser, Shaper Savant", PERI + "Merfolk of the Pearl Trident;Hill Giant;Hill Giant;Hill Giant", false, "one blue creature for {U}{U}" },
            { "Steel Hellkite", PERI + "Llanowar Elves;" + BoardsQaTests.many(wall, 5), true, "a mana creature is one of the six" },
            { "Steel Hellkite", PERI + "Llanowar Elves;" + BoardsQaTests.many(wall, 4), false, "a mana creature isn't counted twice" },
            { "Craw Wurm", PERI + BoardsQaTests.many(wall, 7), false, "not historic: no convoke" },
            { "Stonecoil Serpent", PERI + wall + ";" + wall, true, "{X}: X = 1 or 2 from two creatures" },
        };
        List<String> bad = new ArrayList<>();
        for (Object[] r : rows) {
            // Arid Mesa: a play that is always there, so your main phase is always asked
            Seat you = go(new Seat((String) r[0], false, null, null, List.of()), board(false, "p0hand=" + r[0], "p0battlefield=" + r[1] + ";Arid Mesa"));
            String s = you.says.isEmpty() ? "never asked" : you.says.get(0);
            boolean ok = !you.says.isEmpty() && s.endsWith(" yes") == (Boolean) r[2] && !s.endsWith(" -");
            System.out.println("  " + (ok ? "ok   " : "WRONG") + ": " + r[0] + " (" + r[3] + "): " + s);
            if (!ok) bad.add(r[0] + " (" + r[3] + "): " + s);
        }
        LiveTests.check(bad.isEmpty(), bad.size() + " wrong: " + String.join(" / ", bad));
    }

    /** It can really be paid that way, with "End my turn automatically" on and nothing else to do. */
    private static void cast() throws Exception {
        Object[][] rows = {   // hand, battlefield, who is tapped
            { "Steel Hellkite", PERI + "Forest;Forest;" + BoardsQaTests.many("Wall of Wood", 4), List.of("Wall of Wood", "Wall of Wood", "Wall of Wood", "Wall of Wood") },
            { "Siege Wurm", "Avacyn's Pilgrim;Avacyn's Pilgrim;" + BoardsQaTests.many("Hill Giant", 5), List.of("Pilgrim", "Pilgrim", "Hill Giant", "Hill Giant", "Hill Giant", "Hill Giant", "Hill Giant") },
        };
        for (Object[] r : rows) {
            @SuppressWarnings("unchecked") Seat you = go(new Seat((String) r[0], true, null, null, (List<String>) r[2]), board(false, "p0hand=" + r[0], "p0battlefield=" + r[1]));
            System.out.println("  " + r[0] + ": " + you.says + ", payments " + you.pays);
            LiveTests.check(you.cast && you.says.equals(List.of("T1 MAIN1 yes")), r[0] + " is castable at once: " + you.says);
            LiveTests.check(you.count("You", "battlefield", (String) r[0]) == 1, r[0] + " was paid for and entered");
        }
    }

    /** The opponent's turn, no lands at all: you are asked while Craw Wurm is on the stack, the card is castable, and it works. */
    private static void theirTurn() throws Exception {
        String fish = "Merfolk of the Pearl Trident", giant = "Hill Giant", bears = "Grizzly Bears";
        Seat you = go(new Seat("Venser, Shaper Savant", true, "Craw Wurm", null, List.of(fish, fish, giant, giant)),
                board(true, "p0hand=Venser, Shaper Savant", "p0battlefield=" + PERI + String.join(";", fish, fish, giant, giant)));
        System.out.println("  Peri Brown, Venser: " + you.says);
        LiveTests.check(you.cast && you.says.equals(List.of("T2 MAIN1 yes")), "Venser is castable by convoke on their turn: " + you.says);
        LiveTests.check(you.count("You", "battlefield", "Venser, Shaper Savant") == 1, "and he entered");
        you = go(new Seat("Scatter the Seeds", true, null, null, List.of(bears, bears, giant, giant, giant)),
                board(true, "p0hand=Scatter the Seeds", "p0battlefield=" + String.join(";", bears, bears, giant, giant, giant)));
        System.out.println("  Scatter the Seeds: " + you.says);
        LiveTests.check(you.cast && you.says.get(0).startsWith("T2 ") && you.says.get(0).endsWith(" yes"), "Scatter the Seeds is castable by its own convoke on their turn: " + you.says);
        LiveTests.check(you.count("You", "graveyard", "Scatter the Seeds") == 1, "and it resolved");
        // one blue creature: {U}{U} can't be paid, so it isn't shown as castable
        you = go(new Seat("Venser, Shaper Savant", true, "Craw Wurm", null, List.of()),
                board(true, "p0hand=Venser, Shaper Savant", "p0battlefield=" + PERI + String.join(";", fish, giant, giant, giant)));
        System.out.println("  Venser with one blue creature: " + you.says);
        LiveTests.check(!you.cast, "not castable with one blue creature: " + you.says);
    }

    // ------------------------------------------------------------------ fb-0178

    /** Vivi with this power, and these lands. */
    private static String vivi(int power, String lands) { return "p0battlefield=Vivi Ornitier|Counters:P1P1=" + power + (lands.isEmpty() ? "" : ";" + lands); }

    private static int max(JsonObject d, String colour) {
        for (JsonElement e : d.getAsJsonArray("options")) if (ScriptPolicy.str(e.getAsJsonObject(), "label").toLowerCase().contains(colour)) return e.getAsJsonObject().get("max").getAsInt();
        return -1;
    }

    /** Several splits work and leave something different: you are asked, only the splits that can pay are offered, and yours is made. */
    private static void split() throws Exception {
        Object[][] rows = {   // spell, power, lands, blue, red, the most blue / red offered, what floats after it, why
            { "Opt", 2, "", 1, 1, 2, 1, "{\"R\":1}", "{U}: the second mana floats, blue or red" },
            { "Opt", 2, "", 2, 0, 2, 1, "{\"U\":1}", "the same, both blue" },
            { "Lightning Bolt", 3, "", 2, 1, 2, 3, "{\"U\":2}", "{R}: two float" },
            { "Slaying Fire", 3, "", 0, 3, 2, 3, "{}", "adamant: it counts the red mana spent" },
            { "Crackling Drake", 2, "Island;Island;Mountain;Mountain", 0, 2, 2, 2, "{}", "{U}{U}{R}{R}: which lands stay untapped" },
        };
        List<String> bad = new ArrayList<>();
        for (Object[] r : rows) {
            Seat you = new Seat((String) r[0], true, "Opponent", "Vivi", List.of());
            you.anyway = true;
            you.answers.add(Map.of("blue", (Integer) r[3], "red", (Integer) r[4]));
            // (the Island in hand: with nothing left to do you wouldn't be asked again before the mana is gone)
            go(you, board(false, "p0hand=" + r[0] + ";Island", vivi((Integer) r[1], (String) r[2])));
            String got = you.divides.size() + " questions" + (you.divides.isEmpty() ? "" : ", most blue " + max(you.divides.get(0), "blue") + ", most red " + max(you.divides.get(0), "red")) + ", floating " + you.pool();
            boolean ok = got.equals("1 questions, most blue " + r[5] + ", most red " + r[6] + ", floating " + r[7]);
            if (r[0].equals("Slaying Fire")) { int life = BoardsQaTests.player(you.lastState, "Opponent").get("life").getAsInt(); ok &= life == 25; got += ", their life " + life; }   // 4 and Vivi's 1
            if (!((String) r[2]).isEmpty()) { int left = LiveTests.untappedLands(asDecision(you.after), "You"); ok &= left == 2; got += ", lands untapped " + left; }
            System.out.println("  " + (ok ? "ok   " : "WRONG") + ": " + r[0] + " with power " + r[1] + " (" + r[8] + "): " + got);
            if (!ok) bad.add(r[0] + " (" + r[8] + "): " + got);
        }
        LiveTests.check(bad.isEmpty(), bad.size() + " wrong: " + String.join(" / ", bad));
    }

    private static JsonObject asDecision(JsonObject state) { JsonObject d = new JsonObject(); d.add("state", state == null ? new JsonObject() : state); return d; }

    /** One split works, or it makes no difference: no question, and the spell is paid. */
    private static void noQuestion() throws Exception {
        Object[][] rows = {   // spell, power, lands, what floats, why
            { "Expressive Iteration", 2, "", "{}", "{U}{R}: one blue, one red" },
            { "Divination", 3, "", "{}", "{2}{U}: everything is spent either way" },
            { "Divination", 2, "Island", "{}", "the Island pays the rest; two red would only make it harder" },
            { "Crackling Drake", 2, "Island;Mountain", "{}", "{U}{U}{R}{R}: the lands make one of each" },
            { "Mind Stone", 2, "", "{}", "{2}" },
        };
        List<String> bad = new ArrayList<>();
        for (Object[] r : rows) {
            Seat you = new Seat((String) r[0], true, null, "Vivi", List.of());
            you.anyway = true;
            go(you, board(false, "p0hand=" + r[0], vivi((Integer) r[1], (String) r[2])));
            String got = you.divides.size() + " questions, floating " + you.pool();
            boolean ok = got.equals("0 questions, floating " + r[3]) && you.firsts == 1;
            System.out.println("  " + (ok ? "ok   " : "WRONG") + ": " + r[0] + " with power " + r[1] + " (" + r[4] + "): " + got);
            if (!ok) bad.add(r[0] + " (" + r[4] + "): " + got);
        }
        LiveTests.check(bad.isEmpty(), bad.size() + " wrong: " + String.join(" / ", bad));
    }

    /** Cancel at the question: Vivi isn't used (once each turn!), the cast stays open, and she can be clicked again. */
    private static void cancel() throws Exception {
        Seat you = new Seat("Opt", true, null, "Vivi", List.of());
        you.anyway = true;
        you.answers.add(null);
        you.answers.add(Map.of("blue", 1, "red", 1));
        go(you, board(false, "p0hand=Opt", vivi(2, "")));
        System.out.println("  questions " + you.divides.size() + ", clicks on Vivi " + you.firsts + ", floating " + you.pool());
        LiveTests.check(you.divides.size() == 2 && you.firsts == 2, "asked again after Cancel: " + you.divides.size() + " questions, " + you.firsts + " clicks");
        LiveTests.check(you.pool().equals("{\"R\":1}"), "then paid as chosen: " + you.pool());
    }
}
