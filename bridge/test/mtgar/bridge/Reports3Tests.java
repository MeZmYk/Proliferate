package mtgar.bridge;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * 0.3.3, player reports of Dec 22 2026 (fb-0066, fb-0067, fb-0068). Each entry of TESTS: name, "always" or "named" (runs only
 * when named). Uses only helpers that 0.3.2 has too, so the same file runs against the public version.
 */
final class Reports3Tests {
    private Reports3Tests() {}

    static final String[][] TESTS = {
        {"elugeHeld", "always"}, {"elugeTargeted", "always"}, {"elugeGeneric", "always"}, {"elugeAttack", "always"}, {"elugePhyrexian", "always"}, {"elugeSymbols", "always"}, {"elugeSorceries", "always"},
        {"elugeStory", "always"}, {"elugePierce", "always"}, {"elugeEachTurn", "always"}, {"elugeUndo", "always"}, {"elugeAiCounters", "always"}, {"elugeAiAttack", "named"},
        {"labDoubler", "always"}, {"labKeep", "always"},
    };

    static void run(String name) throws Exception {
        switch (name) {
            case "elugeHeld" -> held();
            case "elugeTargeted" -> targeted();
            case "elugeGeneric" -> generic();
            case "elugeAttack" -> attack();
            case "elugePhyrexian" -> phyrexian();
            case "elugeSymbols" -> symbols();
            case "elugeSorceries" -> sorceries();
            case "elugeStory" -> story();
            case "elugePierce" -> pierce();
            case "elugeEachTurn" -> eachTurn(false);
            case "elugeUndo" -> eachTurn(true);
            case "elugeAiCounters" -> aiCounters();
            case "elugeAiAttack" -> aiAttack();
            case "labDoubler" -> labDoubler();
            case "labKeep" -> labKeep();
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }

    // ------------------------------------------------------------------ harness

    private static final String FLOODED = "Island|Tapped|Counters:FLOOD=1";

    /** Smart stops as the table sends them; writes down every priority question ("T2 MAIN1 | the stop's words"). */
    private static final class Seat extends BoardsQaTests.Bot {
        final List<String> asks = new ArrayList<>();
        final List<String> pays = new ArrayList<>();
        boolean hold;   // keep priority after the next cast
        int untapped = -1;   // your untapped lands in the last thing sent on turn 2 (turn 3 begins with your untap step)
        Seat(Function<JsonObject, JsonObject> brain) { super(brain); smartStops = true; }

        @Override
        public synchronized JsonObject onMessage(JsonObject msg) {
            if (msg.has("state") && msg.getAsJsonObject("state").has("turn") && BoardsQaTests.turn(msg) == 2) untapped = LiveTests.untappedLands(msg, "You");
            if ("decision".equals(ScriptPolicy.str(msg, "type"))) {
                if (BoardsQaTests.is(msg, "priority")) asks.add("T" + BoardsQaTests.turn(msg) + " " + BoardsQaTests.phase(msg) + " | " + ScriptPolicy.str(msg, "stop"));
                if (BoardsQaTests.is(msg, "payMana")) pays.add(ScriptPolicy.str(msg, "prompt"));
            }
            JsonObject r = super.onMessage(msg);
            if (hold && r != null && r.has("smartStops")) r.getAsJsonObject("smartStops").addProperty("hold", true);
            hold = false;
            return r;
        }

        /** What the engine asks for this card in hand right now ("free" = nothing). The game thread waits for this seat meanwhile. */
        String price(String card) {
            forge.game.player.Player p = Decider.forChannel(server).player();
            for (forge.game.card.Card c : p.getCardsIn(forge.game.zone.ZoneType.Hand)) if (c.getName().equals(card)) {
                forge.game.spellability.SpellAbility sa = c.getFirstSpellAbility().copy(p);
                forge.game.mana.ManaCostBeingPaid m = forge.ai.ComputerUtilMana.calculateManaCost(sa.getPayCosts(), sa, p, true, 0, false);
                return m.isPaid() ? "free" : m.toString();
            }
            return "not in hand";
        }
    }

    /** Casts these cards in order whenever each is offered, aims at `aim`; notes whether the cast option counted as payable. */
    private static Function<JsonObject, JsonObject> casts(List<String> cast, String aim, String... cards) {
        int[] i = { 0 };
        return d -> {
            if (BoardsQaTests.is(d, "priority") && i[0] < cards.length) {
                for (JsonElement e : d.getAsJsonArray("options")) {
                    JsonObject o = e.getAsJsonObject();
                    if (!ScriptPolicy.str(o, "label").startsWith("Cast " + cards[i[0]])) continue;
                    if (o.has("affordable") && !o.get("affordable").getAsBoolean()) return null;
                    cast.add("T" + BoardsQaTests.turn(d) + " " + BoardsQaTests.phase(d) + " " + cards[i[0]++]);
                    return BoardsQaTests.pick(d, o.get("id").getAsInt());
                }
            }
            if (BoardsQaTests.is(d, "target") && aim != null && BoardsQaTests.opt(d, aim) >= 0) return BoardsQaTests.pick(d, BoardsQaTests.opt(d, aim));
            return null;
        };
    }

    private static List<String> board(String... lines) {
        List<String> b = new ArrayList<>(List.of("turn=2", "activeplayer=p1", "activephase=MAIN1", "removesummoningsickness=true",
                "p0life=30", "p1life=30", "p0hand=", "p1hand=", "p0library=" + BoardsQaTests.many("Island", 12), "p1library=" + BoardsQaTests.many("Forest", 12),
                "p1battlefield=" + BoardsQaTests.many("Forest", 7) + ";Mountain"));
        for (String l : lines) { String k = l.substring(0, l.indexOf('=') + 1); b.removeIf(x -> x.startsWith(k)); b.add(l); }
        return b;
    }

    /** Ends the game when "You" are asked anything on turn `turn` or later. */
    private static Function<JsonObject, JsonObject> until(int turn, Function<JsonObject, JsonObject> brain) {
        return d -> d.has("state") && BoardsQaTests.turn(d) >= turn ? BoardsQaTests.concede() : brain.apply(d);
    }

    private static void show(String title, Seat you, List<String> cast) {
        System.out.println("  " + title + ": cast " + cast + ", payments asked " + you.pays);
        for (String a : you.asks) System.out.println("    " + a);
    }

    private static String eluge(int flooded) { return "p0battlefield=Eluge, the Shoreless Sea;" + BoardsQaTests.many(FLOODED, flooded); }

    // ------------------------------------------------------------------ fb-0068

    /** Tapped out on the opponent's turn, four flooded Islands: a spell that doesn't aim at you is on the stack; you are asked and counter it for nothing. */
    static void held() throws Exception {
        List<String> cast = new ArrayList<>();
        Seat you = new Seat(until(3, casts(cast, "Craw Wurm", "Counterspell")));
        BoardsQaTests.Bot opp = new BoardsQaTests.Bot(casts(new ArrayList<>(), null, "Craw Wurm"));
        BoardsQaTests.play(board(eluge(4), "p0hand=Counterspell;Fact or Fiction", "p1hand=Craw Wurm"), 60, new BoardsQaTests.S("You", you), new BoardsQaTests.S("Opponent", opp));
        show("held Counterspell, tapped out", you, cast);
        LiveTests.check(cast.equals(List.of("T2 MAIN1 Counterspell")), "you are asked and Counterspell is payable: " + cast + " " + you.asks);
        LiveTests.check(BoardsQaTests.count(you.lastState, "Opponent", "graveyard", "Craw Wurm") == 1, "Craw Wurm was countered");
        LiveTests.check(BoardsQaTests.count(you.lastState, "Opponent", "battlefield", "Craw Wurm") == 0, "and never entered");
        // only the FIRST instant or sorcery of a turn is cheaper: Fact or Fiction now costs its full {3}{U}, so the end step has no question
        LiveTests.check(you.asks.stream().noneMatch(a -> a.contains("END_OF_TURN")), "the second spell of the turn isn't cheaper: " + you.asks);
    }

    /** What one priority question offered for this card: "castable" / "not castable" / "not offered", and the engine's price. */
    private static String offer(Seat you, JsonObject d, String card) {
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (ScriptPolicy.str(o, "label").startsWith("Cast " + card))
                return card + (o.has("affordable") && !o.get("affordable").getAsBoolean() ? " not castable" : " castable") + ", " + you.price(card);
        }
        return card + " not offered, " + you.price(card);
    }

    /** The player's words: their turn, five flood counters, every land tapped, a spell that targets nothing. A stop, castable, free, and it works. */
    static void story() throws Exception {
        List<String> seen = new ArrayList<>(), cast = new ArrayList<>();
        Seat[] seat = new Seat[1];
        Function<JsonObject, JsonObject> counter = casts(cast, "Craw Wurm", "Counterspell");
        seat[0] = new Seat(until(3, d -> {
            if (BoardsQaTests.is(d, "priority") && cast.isEmpty())
                seen.add(offer(seat[0], d, "Counterspell") + ", untapped lands " + LiveTests.untappedLands(d, "You") + ", stop: " + ScriptPolicy.str(d, "stop"));
            return counter.apply(d);
        }));
        BoardsQaTests.Bot opp = new BoardsQaTests.Bot(casts(new ArrayList<>(), null, "Craw Wurm"));
        BoardsQaTests.play(board(eluge(5), "p0hand=Counterspell", "p1hand=Craw Wurm"), 60, new BoardsQaTests.S("You", seat[0]), new BoardsQaTests.S("Opponent", opp));
        show("fb-0068 as told: " + seen, seat[0], cast);
        LiveTests.check(!seen.isEmpty(), "you get a chance to answer");
        LiveTests.check(seen.get(0).startsWith("Counterspell castable, free, untapped lands 0"), "castable, for nothing, with every land tapped: " + seen);
        LiveTests.check(cast.equals(List.of("T2 MAIN1 Counterspell")) && seat[0].pays.isEmpty(), "cast on their turn, nothing to pay: " + cast + " " + seat[0].pays);
        LiveTests.check(BoardsQaTests.count(seat[0].lastState, "Opponent", "graveyard", "Craw Wurm") == 1, "Craw Wurm was countered");
    }

    /** The same report's other card, and "or cheaper": Spell Pierce {U} is free with one flooded land; Counterspell costs {U} then, and one untapped Island pays it. */
    static void pierce() throws Exception {
        for (String[] w : new String[][] { { "Spell Pierce", "", "Rampant Growth", "free" }, { "Counterspell", ";Island", "Craw Wurm", "{U}" } }) {
            List<String> seen = new ArrayList<>(), cast = new ArrayList<>();
            Seat[] seat = new Seat[1];
            Function<JsonObject, JsonObject> counter = casts(cast, w[2], w[0]);
            seat[0] = new Seat(until(3, d -> {
                if (BoardsQaTests.is(d, "priority") && cast.isEmpty()) seen.add(offer(seat[0], d, w[0]));
                return counter.apply(d);
            }));
            BoardsQaTests.Bot opp = new BoardsQaTests.Bot(casts(new ArrayList<>(), null, w[2]));
            BoardsQaTests.play(board(eluge(1) + w[1], "p0hand=" + w[0], "p1hand=" + w[2]), 60, new BoardsQaTests.S("You", seat[0]), new BoardsQaTests.S("Opponent", opp));
            show(w[0] + " with one flooded land, tapped" + w[1] + ": " + seen, seat[0], cast);
            LiveTests.check(!seen.isEmpty() && seen.get(0).equals(w[0] + " castable, " + w[3]), w[0] + " is castable for " + w[3] + " on their turn: " + seen);
            LiveTests.check(cast.equals(List.of("T2 MAIN1 " + w[0])) && BoardsQaTests.count(seat[0].lastState, "Opponent", "battlefield", w[2]) == 0
                    && BoardsQaTests.count(seat[0].lastState, "Opponent", "graveyard", w[2]) == 1 && BoardsQaTests.count(seat[0].lastState, "You", "graveyard", w[0]) == 1, "cast on their turn, and it countered " + w[2] + ": " + cast);
        }
    }

    /**
     * "Each turn": Opt on your own turn, then the opponent's turn. The first instant or sorcery of each turn is free, the second costs
     * its full {U}{U} (two untapped Islands without a counter pay it). undo: both free casts are taken back once and cast again.
     */
    static void eachTurn(boolean undo) throws Exception {
        List<String> seen = new ArrayList<>();
        int[] step = { 0 };
        Seat[] seat = new Seat[1];
        seat[0] = new Seat(until(3, d -> {
            Seat you = seat[0];
            if (BoardsQaTests.is(d, "target")) for (String aim : new String[] { "Craw Wurm", "Grizzly Bears" })
                if (BoardsQaTests.opt(d, aim) >= 0) return BoardsQaTests.pick(d, BoardsQaTests.opt(d, aim));
            if (!BoardsQaTests.is(d, "priority")) return null;
            String card = step[0] < 3 ? "Opt" : "Counterspell";
            String now = "T" + BoardsQaTests.turn(d) + " ";
            switch (step[0]) {
                case 0, 3 -> {   // the first of the turn
                    if (step[0] == 3 && BoardsQaTests.turn(d) != 2) return null;
                    seen.add(now + "first: " + offer(you, d, card));
                    step[0]++;
                    you.hold = true;
                }
                case 1, 4 -> {   // it is on the stack: the next one this turn
                    seen.add(now + "next: Counterspell " + you.price("Counterspell"));
                    step[0]++;
                    if (!undo) { step[0]++; return null; }
                    JsonObject r = new JsonObject();
                    r.addProperty("seq", d.get("seq").getAsInt());
                    r.addProperty("undo", true);
                    return r;
                }
                case 2, 5 -> {   // taken back: the same moment again
                    seen.add(now + "after undo: " + offer(you, d, card));
                    step[0]++;
                }
                case 6 -> {
                    if (d.getAsJsonObject("state").getAsJsonArray("stack").toString().contains("Grizzly Bears")) {
                        seen.add(now + "second: " + offer(you, d, card) + ", untapped " + LiveTests.untappedLands(d, "You"));
                        step[0]++;
                    } else return null;
                }
                default -> {
                    if (step[0]++ == 7) seen.add("untapped after it " + LiveTests.untappedLands(d, "You"));
                    return null;
                }
            }
            int at = -1;
            for (JsonElement e : d.getAsJsonArray("options")) if (ScriptPolicy.str(e.getAsJsonObject(), "label").startsWith("Cast " + card)) { at = e.getAsJsonObject().get("id").getAsInt(); break; }
            return at < 0 ? null : BoardsQaTests.pick(d, at);
        }));
        BoardsQaTests.Bot opp = new BoardsQaTests.Bot(casts(new ArrayList<>(), null, "Craw Wurm", "Grizzly Bears"));
        BoardsQaTests.play(board("turn=1", "activeplayer=p0", eluge(4) + ";Island;Island", "p0hand=Opt;Counterspell;Counterspell", "p1hand=Craw Wurm;Grizzly Bears"), 90,
                new BoardsQaTests.S("You", seat[0]), new BoardsQaTests.S("Opponent", opp));
        show((undo ? "each turn, with Undo: " : "each turn: ") + seen, seat[0], List.of());
        List<String> want = new ArrayList<>(List.of("T1 first: Opt castable, free", "T1 next: Counterspell {U}{U}"));
        if (undo) want.add("T1 after undo: Opt castable, free");
        want.addAll(List.of("T2 first: Counterspell castable, free", "T2 next: Counterspell {U}{U}"));
        if (undo) want.add("T2 after undo: Counterspell castable, free");
        want.add("T2 second: Counterspell castable, {U}{U}, untapped 2");
        LiveTests.check(seen.size() >= want.size() && seen.subList(0, want.size()).equals(want), "the first of each turn is free, the second is not: wanted " + want + ", got " + seen);
        LiveTests.check(seat[0].untapped == 0, "the second one really took both Islands: untapped at the end of turn 2: " + seat[0].untapped);
        LiveTests.check(BoardsQaTests.count(seat[0].lastState, "Opponent", "graveyard", "Craw Wurm") == 1 && BoardsQaTests.count(seat[0].lastState, "Opponent", "graveyard", "Grizzly Bears") == 1, "both were countered");
    }

    /** The same when the opponent's spell aims at you. */
    static void targeted() throws Exception {
        List<String> cast = new ArrayList<>();
        Seat you = new Seat(until(3, casts(cast, "Lightning Bolt", "Counterspell")));
        BoardsQaTests.Bot opp = new BoardsQaTests.Bot(casts(new ArrayList<>(), "You", "Lightning Bolt"));
        BoardsQaTests.play(board(eluge(4), "p0hand=Counterspell", "p1hand=Lightning Bolt"), 60, new BoardsQaTests.S("You", you), new BoardsQaTests.S("Opponent", opp));
        show("Lightning Bolt at you, tapped out", you, cast);
        LiveTests.check(cast.equals(List.of("T2 MAIN1 Counterspell")), "you are asked and Counterspell is payable: " + cast + " " + you.asks);
        LiveTests.check(BoardsQaTests.player(you.lastState, "You").get("life").getAsInt() == 30, "the Bolt was countered");
    }

    /**
     * More flooded lands than blue symbols: the rest takes off generic mana ("or {1}"). Fact or Fiction {3}{U}, every flooded land
     * tapped: free with four; with three it costs {1}, so no question on their turn while nothing can pay it, and with one untapped
     * Plains you are asked, it costs {1} and the Plains pays.
     */
    static void generic() throws Exception {
        for (String[] w : new String[][] { { "4", "", "free" }, { "3", "", null }, { "3", ";Plains", "{1}" } }) {
            List<String> cast = new ArrayList<>(), seen = new ArrayList<>();
            Seat[] seat = new Seat[1];
            Function<JsonObject, JsonObject> brain = casts(cast, "Opponent", "Fact or Fiction");
            seat[0] = new Seat(until(3, d -> {
                if (BoardsQaTests.is(d, "priority") && cast.isEmpty()) seen.add(BoardsQaTests.phase(d) + " " + offer(seat[0], d, "Fact or Fiction"));
                return brain.apply(d);
            }));
            Seat you = seat[0];
            BoardsQaTests.play(board(eluge(Integer.parseInt(w[0])) + w[1], "p0hand=Fact or Fiction"), 60, new BoardsQaTests.S("You", you), new BoardsQaTests.S("Opponent", new BoardsQaTests.Bot(d -> null)));
            show("Fact or Fiction with " + w[0] + " flooded lands, tapped" + w[1] + ": " + seen, you, cast);
            if (w[2] == null) {
                LiveTests.check(cast.isEmpty() && you.asks.stream().noneMatch(a -> a.startsWith("T2")), "it still costs {1} and nothing can pay: no question on their turn: " + cast + " " + you.asks);
                continue;
            }
            LiveTests.check(seen.equals(List.of("END_OF_TURN Fact or Fiction castable, " + w[2])), "asked in the opponent's end step, castable at " + w[2] + ": " + seen + " " + you.asks);
            LiveTests.check(cast.equals(List.of("T2 END_OF_TURN Fact or Fiction")) && BoardsQaTests.count(you.lastState, "You", "graveyard", "Fact or Fiction") == 1, "cast and resolved: " + cast);
            LiveTests.check(you.untapped == 0 && you.pays.size() == (w[1].isEmpty() ? 0 : 1), "paid with the Plains, or nothing: untapped " + you.untapped + ", payments " + you.pays);
        }
    }

    /** Eluge's own trigger makes the counter: she attacks on your turn, and on the opponent's turn Counterspell is free. */
    static void attack() throws Exception {
        List<String> cast = new ArrayList<>();
        Function<JsonObject, JsonObject> counter = casts(cast, "Craw Wurm", "Counterspell");
        Seat you = new Seat(until(3, d -> {
            if (BoardsQaTests.is(d, "attack") && BoardsQaTests.opt(d, "Eluge") >= 0) return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Eluge"));
            // the plain Island: the only land of yours without a counter
            if (BoardsQaTests.is(d, "target") && BoardsQaTests.turn(d) == 1) for (JsonElement e : d.getAsJsonArray("options")) {
                JsonObject o = e.getAsJsonObject();
                if (ScriptPolicy.str(o, "label").startsWith("Plains")) return BoardsQaTests.pick(d, o.get("id").getAsInt());
            }
            return BoardsQaTests.turn(d) == 2 ? counter.apply(d) : null;
        }));
        BoardsQaTests.Bot opp = new BoardsQaTests.Bot(casts(new ArrayList<>(), null, "Craw Wurm"));
        BoardsQaTests.play(board("turn=1", "activeplayer=p0", eluge(1) + ";Plains|Tapped", "p0hand=Counterspell", "p1hand=Craw Wurm"), 60, new BoardsQaTests.S("You", you), new BoardsQaTests.S("Opponent", opp));
        show("Eluge attacked, then the opponent's turn", you, cast);
        LiveTests.check(cast.equals(List.of("T2 MAIN1 Counterspell")), "two counters, one from the attack, make it free: " + cast + " " + you.asks);
        LiveTests.check(BoardsQaTests.count(you.lastState, "Opponent", "graveyard", "Craw Wurm") == 1, "Craw Wurm was countered");
    }

    /** A Phyrexian blue symbol is a blue symbol: Mental Misstep ({U/P}) is free with one flooded land, no 2 life. */
    static void phyrexian() throws Exception {
        List<String> cast = new ArrayList<>();
        Seat you = new Seat(until(3, casts(cast, "Llanowar Elves", "Mental Misstep")));
        BoardsQaTests.Bot opp = new BoardsQaTests.Bot(casts(new ArrayList<>(), null, "Llanowar Elves"));
        BoardsQaTests.play(board(eluge(1), "p0hand=Mental Misstep", "p1hand=Llanowar Elves"), 60, new BoardsQaTests.S("You", you), new BoardsQaTests.S("Opponent", opp));
        show("Mental Misstep with one flooded land, tapped out", you, cast);
        LiveTests.check(cast.equals(List.of("T2 MAIN1 Mental Misstep")), "Mental Misstep was cast: " + cast + " " + you.asks);
        LiveTests.check(BoardsQaTests.count(you.lastState, "Opponent", "graveyard", "Llanowar Elves") == 1, "it countered Llanowar Elves");
        LiveTests.check(BoardsQaTests.player(you.lastState, "You").get("life").getAsInt() == 30, "and cost no life: " + BoardsQaTests.player(you.lastState, "You").get("life"));
        LiveTests.check(you.pays.isEmpty(), "nothing was left to pay: " + you.pays);
    }

    private static forge.game.mana.ManaCostBeingPaid cost(String mana) {
        return new forge.game.mana.ManaCostBeingPaid(new forge.card.mana.ManaCost(new forge.card.mana.ManaCostParser(mana)));
    }

    /**
     * What {U} less takes off, in this order: {U}, a hybrid symbol ({U/R}, {2/U}), generic mana, and a Phyrexian symbol only when
     * nothing else is left: it can be paid with life, so {3} would be dearer than {2}{U/P} with two lands. Costs in Forge's
     * script spelling: { cost, less, what is left ("" = nothing) }.
     */
    static void symbols() {
        String[][] want = {
            { "U U", "U", "U" }, { "3 U", "U U U", "1" }, { "1 R", "U", "R" }, { "R R", "U", "R R" },       // as in Forge
            { "UP", "U", "" }, { "U UP", "U", "UP" }, { "U UP", "U U", "" },
            { "3 UP", "U", "2 UP" }, { "1 UP", "U U", "" }, { "1 BP BP", "B", "BP BP" }, { "1 BP BP", "B B", "BP" }, { "1 RP", "U U", "RP" },
            { "2U 2U 2U", "U", "2U 2U" }, { "2 2U", "U", "2" }, { "2 UR", "U", "2" }, { "2 UR", "U U", "1" }, { "UR UR", "U", "UR" },
            { "2 G GUP U", "U U", "1 G GUP" }, { "2 G GUP U", "U U U U", "G" }, { "GUP", "U", "" },                // Tamiyo: {G/U/P} waits like {U/P}
            { "2 UP", "2 U", "" }, { "2 UP", "1 U", "UP" },                                                      // a reduction with its own generic part (offering)
        };
        List<String> bad = new ArrayList<>();
        for (String[] w : want) {
            forge.game.mana.ManaCostBeingPaid c = cost(w[0]);
            c.subtractManaCost(new forge.card.mana.ManaCost(new forge.card.mana.ManaCostParser(w[1])));
            boolean ok = w[2].isEmpty() ? c.isPaid() : c.toString().equals(cost(w[2]).toString());
            if (!ok) bad.add(w[0] + " less " + w[1] + ": wanted [" + w[2] + "], got " + (c.isPaid() ? "nothing" : c));
        }
        LiveTests.check(bad.isEmpty(), "what {U} less takes off: " + bad);
    }

    /** One flooded land, tapped, and two untapped lands on your turn: Tezzeret's Gambit for {2} and 2 life, Advice from the Fae for {U}{U}. */
    static void sorceries() throws Exception {
        for (String[] w : new String[][] { { "Tezzeret's Gambit", "Plains", "2 UP", "28" }, { "Advice from the Fae", "Island", "2U 2U", "30" } }) {
            List<String> cast = new ArrayList<>(), seen = new ArrayList<>();
            Seat[] seat = new Seat[1];
            Function<JsonObject, JsonObject> brain = casts(cast, null, w[0]);
            seat[0] = new Seat(until(2, d -> {
                if (BoardsQaTests.is(d, "priority") && seen.isEmpty()) seen.add(offer(seat[0], d, w[0]));
                return brain.apply(d);
            }));
            BoardsQaTests.play(board("turn=1", "activeplayer=p0", eluge(1) + ";" + w[1] + ";" + w[1], "p0hand=" + w[0]), 60,
                    new BoardsQaTests.S("You", seat[0]), new BoardsQaTests.S("Opponent", new BoardsQaTests.Bot(d -> null)));
            show(w[0] + ": " + seen, seat[0], cast);
            LiveTests.check(seen.equals(List.of(w[0] + " castable, " + cost(w[2]))), w[0] + " is castable at " + cost(w[2]) + ": " + seen);
            LiveTests.check(cast.size() == 1 && BoardsQaTests.count(seat[0].lastState, "You", "graveyard", w[0]) == 1, w[0] + " was cast and resolved: " + cast);
            LiveTests.check(BoardsQaTests.player(seat[0].lastState, "You").get("life").getAsInt() == Integer.parseInt(w[3]), w[0] + " leaves you at " + w[3] + " life");
        }
    }

    // ------------------------------------------------------------------ fb-0067: the AI with the same board

    /** The AI holds Eluge, four tapped flooded Islands and Counterspell: it counters your six-drop for nothing on your turn. */
    static void aiCounters() throws Exception {
        List<String> cast = new ArrayList<>();
        Seat you = new Seat(until(2, casts(cast, null, "Craw Wurm")));
        BoardsQaTests.play(board("turn=1", "activeplayer=p0", "p0hand=Craw Wurm", "p0battlefield=" + BoardsQaTests.many("Forest", 6), "p0library=" + BoardsQaTests.many("Forest", 12),
                "p1hand=Counterspell", eluge(4).replace("p0", "p1"), "p1library=" + BoardsQaTests.many("Island", 12)), 90, new BoardsQaTests.S("You", you), new BoardsQaTests.S("Opponent", null));
        show("Craw Wurm into the AI's Eluge", you, cast);
        LiveTests.check(cast.size() == 1, "you cast Craw Wurm: " + cast);
        LiveTests.check(BoardsQaTests.count(you.lastState, "Opponent", "graveyard", "Counterspell") == 1, "the AI cast Counterspell while tapped out");
        LiveTests.check(BoardsQaTests.count(you.lastState, "You", "graveyard", "Craw Wurm") == 1, "Craw Wurm was countered");
    }

    /** Measures, no verdict: does the AI attack with Eluge when a blocker could stop her, and where does the counter go? */
    static void aiAttack() throws Exception {
        for (String mine : new String[] { "", "Grizzly Bears", "Wall of Stone", "Grizzly Bears;Hill Giant;Craw Wurm" }) {
            Seat you = new Seat(until(3, d -> null));
            BoardsQaTests.play(board("p0battlefield=Forest" + (mine.isEmpty() ? "" : ";" + mine), "p1battlefield=Eluge, the Shoreless Sea;Island|Counters:FLOOD=1;" + BoardsQaTests.many("Island", 4),
                    "p1library=" + BoardsQaTests.many("Island", 12)), 90, new BoardsQaTests.S("You", you), new BoardsQaTests.S("Opponent", null));
            int flooded = 0;
            for (JsonElement e : BoardsQaTests.player(you.lastState, "Opponent").getAsJsonArray("battlefield")) if (e.toString().toLowerCase().contains("flood\"")) flooded++;
            System.out.println("  AI Eluge 5/5 against [" + mine + "]: lands with a flood counter after her turn " + flooded + " (1 before); your life "
                    + BoardsQaTests.player(you.lastState, "You").get("life"));
        }
    }

    // ------------------------------------------------------------------ fb-0066

    /** Veloci-Ramp-Tor (Pantlaza, Dinosaurs) with Doubling Season for this card. */
    private static forge.deck.Deck dinosaurs(String out, String in) throws Exception { return precon("Veloci-Ramp-Tor", out, in); }

    private static forge.deck.Deck precon(String name, String out, String in) throws Exception {
        if (CurveStats.appDir == null) CurveStats.appDir = LiveTests.bridge.resolve("web").resolve("app");
        forge.deck.Deck deck = forge.deck.io.DeckSerializer.fromFile(LiveGame.precon(name));
        swap(deck, out, in);
        return deck;
    }

    private static void swap(forge.deck.Deck deck, String out, String in) {
        forge.item.PaperCard gone = null;
        for (java.util.Map.Entry<forge.item.PaperCard, Integer> e : deck.getMain()) if (e.getKey().getName().equals(out)) gone = e.getKey();
        LiveTests.check(gone != null, out + " is in the deck");
        deck.getMain().remove(gone);
        deck.getMain().add(forge.model.FModel.getMagicDb().getCommonCards().getCard(in));
    }

    private static String cutWhy(JsonObject plan, String name) {
        for (JsonElement e : plan.getAsJsonArray("cuts")) if (ScriptPolicy.str(e.getAsJsonObject(), "name").equals(name)) return ScriptPolicy.str(e.getAsJsonObject(), "why");
        return null;
    }

    private static String engine(forge.deck.Deck deck) throws Exception { return String.valueOf(Optimizer.optimize(deck, OptimizerTests.data(), null).get("engine")); }

    /** Doubling Season in a Dinosaur deck: no cut while enough cards make tokens or counters, still a fair cut in a deck where nothing does. */
    static void labDoubler() throws Exception {
        forge.deck.Deck deck = dinosaurs("Lifecrafter's Bestiary", "Doubling Season");
        JsonObject style = Optimizer.optimize(deck, OptimizerTests.data(), null).getAsJsonObject("style");
        List<String> bad = new ArrayList<>();
        for (String st : new String[] { null, "tribal" }) for (int bracket : new int[] { 2, 3, 4 }) {
            String why = cutWhy(OptimizerPlan.plan(deck, OptimizerTests.data(), st, bracket, null), "Doubling Season");
            System.out.println("  " + style.get("label") + ", style " + st + ", bracket " + bracket + ": Doubling Season " + (why == null ? "stays" : "is cut: " + why));
            if (why != null) bad.add(st + "/" + bracket + ": " + why);
        }
        // a deck built on +1/+1 counters and tokens (The Swarmlord, Tyranids): the clear case
        forge.deck.Deck swarm = precon("Tyranid Swarm", "Aetherize", "Doubling Season");
        for (String st : new String[] { null, "tribal", "counters" }) for (int bracket : new int[] { 2, 3, 4 }) {
            String why = cutWhy(OptimizerPlan.plan(swarm, OptimizerTests.data(), st, bracket, null), "Doubling Season");
            System.out.println("  Tyranid Swarm, style " + st + ", bracket " + bracket + ": Doubling Season " + (why == null ? "stays" : "is cut: " + why));
            if (why != null) bad.add("Tyranid Swarm " + st + "/" + bracket + ": " + why);
        }
        LiveTests.check(engine(swarm).contains("\"Doubling Season\""), "Doubling Season is protected in Tyranid Swarm");   // so the deck has makers enough for the next check too
        LiveTests.check(!engine(precon("Tyranid Swarm", "Aetherize", "Halving Season")).contains("\"Halving Season\""), "Halving Season halves what opponents make: not protected");
        // the Dinosaur deck with its token and counter makers replaced by Dinosaurs that make neither
        String[][] plain = { { "Bellowing Aegisaur", "Colossal Dreadmaw" }, { "Dinosaur Egg", "Ancient Brontodon" }, { "Quartzwood Crasher", "Charging Monstrosaur" },
            { "Regisaur Alpha", "Frilled Deathspitter" }, { "Rhythm of the Wild", "Fervor" }, { "Savage Stomp", "Prey Upon" }, { "Thundering Spineback", "Gigantosaurus" } };
        for (String[] s : plain) swap(deck, s[0], s[1]);
        String why = cutWhy(OptimizerPlan.plan(deck, OptimizerTests.data(), null, 3, null), "Doubling Season");
        System.out.println("  with nothing to double: " + why);
        LiveTests.check(bad.isEmpty(), "Doubling Season stays in a Dinosaur deck with tokens and counters to double: " + bad);
        LiveTests.check(why != null && why.contains("not part of"), "with nothing to double it is still suggested as a cut: " + why);
    }

    /** "Keep this card": the kept cards are in no plan's cuts and no ladder step's, the deck keeps its size; without it they are cut. */
    static void labKeep() throws Exception {
        forge.deck.Deck deck = dinosaurs("Lifecrafter's Bestiary", "Omniscience");   // off plan, off colour and far above the curve: three reasons to cut it
        int size = OptimizerTests.cards(OptimizerPlan.text(deck));
        for (int bracket : new int[] { 2, 3, 5 }) {
            JsonObject before = OptimizerPlan.plan(deck, OptimizerTests.data(), null, bracket, null);
            LiveTests.check(cutWhy(before, "Omniscience") != null, "bracket " + bracket + ": Omniscience is a cut: " + before.get("cuts"));
            List<String> keep = new ArrayList<>(List.of("omniscience"));   // names match in any case
            for (JsonElement e : before.getAsJsonArray("cuts")) keep.add(ScriptPolicy.str(e.getAsJsonObject(), "name"));
            JsonObject after = OptimizerPlan.plan(deck, OptimizerTests.data(), null, bracket, null, keep);
            System.out.println("  bracket " + bracket + ": kept " + keep + "; now cut " + after.getAsJsonArray("cuts").size());
            for (String k : keep) {
                LiveTests.check(cutWhy(after, k) == null, "bracket " + bracket + ": " + k + " stays: " + after.get("cuts"));
                for (JsonElement s : after.getAsJsonArray("ladder")) for (JsonElement i : s.getAsJsonObject().getAsJsonArray("items"))
                    LiveTests.check(!("cut".equals(ScriptPolicy.str(i.getAsJsonObject(), "action")) && k.equalsIgnoreCase(ScriptPolicy.str(i.getAsJsonObject(), "name"))), "the ladder keeps " + k + " too: " + s);
            }
            LiveTests.check(ScriptPolicy.str(after, "text").contains("Omniscience"), "the new list has Omniscience");
            LiveTests.check(OptimizerTests.cards(ScriptPolicy.str(after, "text")) == size, "the deck keeps its size " + size);
        }
        // two extra-turn cards where the bracket allows one: the one the player keeps stays, the other goes
        forge.deck.Deck turns = dinosaurs("Lifecrafter's Bestiary", "Time Warp");
        swap(turns, "Savage Stomp", "Temporal Manipulation");
        String[] two = { "Time Warp", "Temporal Manipulation" };
        for (int i = 0; i < 2; i++) {
            JsonObject p = OptimizerPlan.plan(turns, OptimizerTests.data(), null, 2, null, List.of(two[i]));
            System.out.println("  kept " + two[i] + ": " + two[1 - i] + " is cut: " + cutWhy(p, two[1 - i]));
            LiveTests.check(cutWhy(p, two[i]) == null, two[i] + " stays: " + p.get("cuts"));
            LiveTests.check(cutWhy(p, two[1 - i]) != null, "the other extra-turn card goes: " + p.get("cuts"));
        }
    }
}
