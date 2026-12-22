package mtgar.bridge;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import forge.card.mana.ManaCost;
import forge.game.mana.ManaCostBeingPaid;

/** 0.3.3 checklist rows: the payment screen and Auto. Each entry of TESTS: name, "always" or "named" (runs only when named). */
final class RowsPayTests {
    private RowsPayTests() {}

    static final String[][] TESTS = {
        {"rowsPayWords", "always"}, {"rowsPayConversions", "always"}, {"rowsPayPain", "always"}, {"rowsPayGone", "always"}, {"rowsPayLife", "always"}, {"rowsPayUnknownLife", "always"}, {"rowsPayFewerLife", "always"},
        {"rowsPayKept", "always"}, {"rowsPayColours", "always"}, {"rowsPayAuras", "always"}, {"rowsPayCancel", "always"},
        {"rowsPayHelpers", "always"}, {"rowsPayBack", "always"}, {"rowsPayLeave", "always"},
        {"rowsPayFilter", "always"}, {"rowsPayAuraBack", "always"}, {"rowsPayInner", "always"}, {"rowsPayTapOther", "always"}, {"rowsPayHidden", "always"}, {"rowsPayEmergeAi", "always"},
    };

    /** Failed checks of this test: every board is played and printed, and a test with a wrong one fails at its end. */
    private static final List<String> BAD = new ArrayList<>();

    private static void check(boolean ok, String what) {
        System.out.println("  " + (ok ? "ok   " : "WRONG") + ": " + what);
        if (!ok) BAD.add(what);
    }

    static void run(String name) throws Exception {
        BAD.clear();
        try {
            test(name);
        } catch (RuntimeException e) {   // after a wrong check there may be nothing to read
            if (BAD.isEmpty()) throw e;
            check(false, "it stopped there: " + e);
        }
        LiveTests.check(BAD.isEmpty(), BAD.size() + " wrong: " + String.join(" / ", BAD));
    }

    private static void test(String name) throws Exception {
        switch (name) {
            case "rowsPayWords" -> words();
            case "rowsPayConversions" -> conversions();
            case "rowsPayPain" -> pain();
            case "rowsPayGone" -> gone();
            case "rowsPayLife" -> life();
            case "rowsPayUnknownLife" -> unknownLife();
            case "rowsPayFewerLife" -> fewerLife();
            case "rowsPayKept" -> kept();
            case "rowsPayColours" -> colours();
            case "rowsPayAuras" -> auras();
            case "rowsPayCancel" -> cancel();
            case "rowsPayHelpers" -> helpers();
            case "rowsPayBack" -> back();
            case "rowsPayLeave" -> leave();
            case "rowsPayFilter" -> filter();
            case "rowsPayAuraBack" -> auraBack();
            case "rowsPayInner" -> inner();
            case "rowsPayTapOther" -> tapOther();
            case "rowsPayHidden" -> hidden();
            case "rowsPayEmergeAi" -> emergeAi();
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }

    // ------------------------------------------------------------------ harness

    /**
     * An AI casts Wretched Gryff for its emerge cost {5}{U} less the 2 of a Grizzly Bears: four Islands, never seven lands for the full
     * price. One creature goes, not two. An AI that doesn't cast it proves nothing: that is a failure, and says so.
     */
    static void emergeAi() throws Exception {
        int[] most = { 0, 0, 0 };   // Gryff on the battlefield, Bears in the graveyard, turn it came
        BoardsQaTests.Bot you = new BoardsQaTests.Bot(d -> BoardsQaTests.turn(d) >= 4 ? BoardsQaTests.concede() : null) {
            @Override
            public synchronized JsonObject onMessage(JsonObject m) {
                if (m.has("state")) {
                    JsonObject s = m.getAsJsonObject("state");
                    if (BoardsQaTests.count(s, "Opponent", "battlefield", "Wretched Gryff") > 0 && most[0]++ == 0 && "decision".equals(ScriptPolicy.str(m, "type"))) most[2] = BoardsQaTests.turn(m);
                    most[1] = Math.max(most[1], BoardsQaTests.count(s, "Opponent", "graveyard", "Grizzly Bears"));
                }
                return super.onMessage(m);
            }
        };
        LiveGame.play(LiveTests.decksDir(), List.of(new LiveGame.Seat("You", "mono-green.dck", LiveTests.connect(you)), new LiveGame.Seat("Opponent", "mono-red.dck", null)), 7,
                board("activeplayer=p1", "p1hand=Wretched Gryff", "p1battlefield=Island;Island;Island;Island;Grizzly Bears;Grizzly Bears"), forge.game.GameType.Constructed, 1, 60, Shortcuts.Options.OFF, AiStyles.Setup.NONE, null);
        System.out.println("  an AI with Wretched Gryff, four Islands and two Grizzly Bears: Gryff " + (most[0] > 0 ? "came, turn " + most[2] : "didn't come") + ", Bears in the graveyard " + most[1]);
        if (most[0] == 0) check(false, "NOT REACHED: the AI didn't cast Wretched Gryff, so this board shows nothing about its payment");
        else check(most[1] == 1, "the AI gave up exactly one Grizzly Bears for it: " + most[1]);
    }

    private static List<String> board(String... lines) {
        List<String> b = new ArrayList<>(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true"));
        for (int i = 0; i < 2; i++) {
            b.add("p" + i + "life=20");
            b.add("p" + i + "hand=");
            b.add("p" + i + "library=" + BoardsQaTests.many(i == 0 ? "Island" : "Plains", 10));
            b.add("p" + i + "battlefield=Plains");
        }
        for (String l : lines) { String k = l.substring(0, l.indexOf('=') + 1); b.removeIf(x -> x.startsWith(k)); b.add(l); }
        return b;
    }

    /** What a player's table sends with every answer (Bot adds it only to its brain's). */
    private static JsonObject smart(JsonObject answer, boolean autoEndTurn) {
        if (answer == null || answer.has("concede")) return answer;
        JsonObject stops = new JsonObject();
        stops.addProperty("enabled", true);
        stops.addProperty("oppPace", "off");
        stops.addProperty("autoEndTurn", autoEndTurn);
        answer.add("smartStops", stops);
        return answer;
    }

    /**
     * The last table with an empty stack, for when nothing is asked any more. before: the one so far. A question in the middle of
     * something (a payment) starts over: its table isn't the outcome. Updates within 80 ms travel together with one table
     * (Decider.COALESCE_MS), so the first one after the spell can be that of turn 2, where the game ends (your lands stay tapped:
     * 502.3, only the active player's permanents untap).
     */
    private static JsonObject quiet(JsonObject m, JsonObject before) {
        if ("decision".equals(ScriptPolicy.str(m, "type")) && !BoardsQaTests.is(m, "priority") && !BoardsQaTests.is(m, "attack")) return null;
        if (!m.has("state") || "gameOver".equals(ScriptPolicy.str(m, "type")) || BoardsQaTests.turn(m) > 2 || !BoardsQaTests.stackEmpty(m)) return before;
        JsonObject o = new JsonObject();
        o.add("state", m.get("state"));
        return o;
    }

    /**
     * Plays turn 1 of a board. cards: what to cast in order, each on an empty stack ("Name>Target"; "*text": the option with this text). clicks: the answers to the
     * payment questions in order; after them Auto, or Cancel when there is no Auto. Stops when every card was cast.
     */
    private static class Play extends BoardsQaTests.Bot {
        final String[] cards;
        final String[] clicks;
        final List<JsonObject> pays = new ArrayList<>(), priorities = new ArrayList<>(), others = new ArrayList<>();
        final List<String> missed = new ArrayList<>();
        int card, click;
        String aim;
        long asked, waited;   // from the first cast to its payment question, in ns
        JsonObject end;   // the last priority question: the stack is empty and everything was cast (or, unasked, the last table)
        JsonObject quiet;

        Play(String cards, String... clicks) {
            super(d -> null);
            this.cards = cards.split(";");
            this.clicks = clicks;
            smartStops = true;
        }

        @Override
        public synchronized JsonObject onMessage(JsonObject msg) {
            if (card >= cards.length) quiet = quiet(msg, quiet);
            if (!"decision".equals(ScriptPolicy.str(msg, "type"))) {
                super.onMessage(msg);
                return null;
            }
            JsonObject mine = smart(answer(msg), false);
            JsonObject other = super.onMessage(msg);
            return mine != null ? mine : other;
        }

        private JsonObject answer(JsonObject d) {
            if (BoardsQaTests.is(d, "priority")) {
                priorities.add(d);
                if (BoardsQaTests.turn(d) > 1) return BoardsQaTests.concede();
                if (!BoardsQaTests.stackEmpty(d)) return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Pass"));
                if (card >= cards.length) { end = d; return BoardsQaTests.concede(); }
                String[] c = cards[card++].split(">");
                aim = c.length > 1 ? c[1] : null;
                if (card == 1) asked = System.nanoTime();
                int o = c[0].startsWith("*") ? BoardsQaTests.opt(d, c[0].substring(1)) : at(d, c[0].startsWith("Tap ") ? "Tap for mana: " + c[0].substring(4) : "Cast " + c[0]);
                if (o < 0) { missed.add(c[0]); end = d; return BoardsQaTests.concede(); }
                return BoardsQaTests.pick(d, o);
            }
            if (BoardsQaTests.is(d, "payMana")) {
                pays.add(d);
                if (pays.size() == 1) waited = System.nanoTime() - asked;
                String want = click < clicks.length ? clicks[click++] : "Auto";
                int o = at(d, want);
                if (o < 0) { if (click <= clicks.length && !want.equals("Auto")) missed.add(want); o = at(d, "Cancel"); }
                return o < 0 ? null : BoardsQaTests.pick(d, o);
            }
            if (!priorities.isEmpty()) others.add(d);   // (not the coin toss and the opening hand)
            if (aim != null) {
                int o = BoardsQaTests.opt(d, aim);
                if (o >= 0) { if (BoardsQaTests.is(d, "target")) aim = null; return BoardsQaTests.pick(d, o); }
            }
            return null;
        }

        /** The option whose label starts with this. */
        private static int at(JsonObject d, String label) {
            JsonObject o = option(d, label);
            return o == null ? -1 : o.get("id").getAsInt();
        }

        /** How often a colour was asked for mana. */
        long colourAsks() { return others.stream().filter(o -> ScriptPolicy.str(o, "prompt").contains("Mana to Produce")).count(); }

        JsonObject pay(int i) { return i < pays.size() ? pays.get(i) : new JsonObject(); }
        int life() { return end == null ? -1 : BoardsQaTests.player(end.getAsJsonObject("state"), "You").get("life").getAsInt(); }
        int mine(String zone, String name) { return end == null ? -1 : BoardsQaTests.count(end.getAsJsonObject("state"), "You", zone, name); }

        int untapped(String name) {
            int n = 0;
            if (end != null) for (JsonElement e : BoardsQaTests.player(end.getAsJsonObject("state"), "You").getAsJsonArray("battlefield")) {
                JsonObject c = e.getAsJsonObject();
                if (name.equals(ScriptPolicy.str(c, "name")) && !(c.has("tapped") && c.get("tapped").getAsBoolean())) n++;
            }
            return n;
        }

        String show() {
            StringBuilder s = new StringBuilder("life " + life() + ", missed " + missed + ", payments:");
            for (JsonObject p : pays) s.append("\n      ").append(ScriptPolicy.str(p, "prompt").replace("\n", " / ")).append(" | ").append(p.get("canPay")).append(' ')
                    .append(p.get("autoPayText")).append(' ').append(p.get("reason"));
            for (JsonObject p : others) s.append("\n      ").append(ScriptPolicy.str(p, "kind")).append(": ").append(ScriptPolicy.str(p, "prompt").replace("\n", " / "));
            return s.toString();
        }
    }

    private static JsonObject option(JsonObject d, String label) {
        if (d.has("options")) for (JsonElement e : d.getAsJsonArray("options")) if (ScriptPolicy.str(e.getAsJsonObject(), "label").startsWith(label)) return e.getAsJsonObject();
        return null;
    }

    private static boolean auto(JsonObject pay) { return option(pay, "Auto") != null; }

    /** A payment question without Auto, for this reason. */
    private static boolean noAuto(JsonObject pay, String reason) { return pay.has("options") && !auto(pay) && ScriptPolicy.str(pay, "reason").equals(reason); }

    private static Play play(String title, List<String> board, Play you, ScriptPolicy opp) throws Exception {
        boolean commander = board.stream().anyMatch(l -> l.contains("|IsCommander"));
        List<LiveGame.Seat> seats = List.of(new LiveGame.Seat("You", commander ? LiveTests.MUTANT_MENACE : "mono-green.dck", LiveTests.connect(you)),
                new LiveGame.Seat("Opponent", commander ? LiveTests.FANTASTIC_FOUR : "mono-red.dck", opp == null ? null : LiveTests.connect(opp)));
        JsonObject r = LiveGame.play(LiveTests.decksDir(), seats, 7, board, commander ? forge.game.GameType.Commander : forge.game.GameType.Constructed, 1, 40, Shortcuts.Options.OFF, AiStyles.Setup.NONE, null);
        Thread.sleep(150);
        if (you.end == null) you.end = you.quiet;
        System.out.println("  " + title + ": " + you.show());
        check(!r.has("timedOut") || !r.get("timedOut").getAsBoolean(), title + ": the game ended by itself");
        // a card or a button that was never offered proves nothing
        check(you.missed.isEmpty() && you.card == you.cards.length && you.click == you.clicks.length,
                title + ": everything was offered: missed " + you.missed + ", cards " + you.card + " of " + you.cards.length + ", clicks " + you.click + " of " + you.clicks.length);
        return you;
    }

    private static Play play(String title, List<String> board, Play you) throws Exception { return play(title, board, you, null); }

    /** The same in Team battle: you and Ally (p1) against Rival1 (p2) and Rival2 (p3), who are AIs. */
    private static Play team(String title, List<String> board, Play you) throws Exception {
        List<LiveGame.Seat> seats = new ArrayList<>();
        for (String name : new String[] { "You", "Ally", "Rival1", "Rival2" })
            seats.add(new LiveGame.Seat(name, name.startsWith("Rival") ? "mono-red.dck" : "mono-green.dck", name.equals("You") ? LiveTests.connect(you) : null));
        LiveGame.play(LiveTests.decksDir(), seats, 7, board, forge.game.GameType.Constructed, 1, 60, Shortcuts.Options.OFF, AiStyles.Setup.NONE,
                new Formats.Spec("constructed", "team", 0, "random", "random"));
        Thread.sleep(150);
        if (you.end == null) you.end = you.quiet;
        System.out.println("  " + title + ": " + you.show());
        check(you.missed.isEmpty() && you.card == you.cards.length && you.click == you.clicks.length, title + ": everything was offered: missed " + you.missed + ", clicks " + you.click + " of " + you.clicks.length);
        return you;
    }

    private static ManaCostBeingPaid cost(String mana) { return new ManaCostBeingPaid(new ManaCost(mana)); }

    // ------------------------------------------------------------------ PC-13, PC-14, PC-12, A106, D135, D2, PC-10h: words and small rules

    static void words() {
        check(PayHelp.lifePaid("Pay Mana Cost: {2} (4 life paid for phyrexian mana)").equals("Pay Mana Cost: {2} (4 life paid)"), "PC-13: life paid, no 'phyrexian'");
        check("{B/P}".equals(PayHelp.nextPhyrexian(cost("4 B BP"))), "PC-14: the symbol life pays next: " + PayHelp.nextPhyrexian(cost("4 B BP")));
        check(PayHelp.nextPhyrexian(cost("4 B")) == null, "PC-14: none without a Phyrexian symbol");

        check(PayHelp.withHurt("Auto-pay will tap: Forest", 0, 1).equals("Auto-pay will tap: Forest, and get 1 poison counter")
                && PayHelp.withHurt("Auto-pay will tap: Forest \u00b7 Keeps open: Shock", 2, 0).equals("Auto-pay will tap: Forest, and lose 2 life \u00b7 Keeps open: Shock"), "PC-10e: the words, before what stays open");
        check(PayHelp.withLife(null, -1).equals("Auto-pay may pay life") && PayHelp.withLife(null, 4).equals("Auto-pay will pay 4 life")
                && PayHelp.withLife("Auto-pay will tap: Swamp", -1).equals("Auto-pay will tap: Swamp, and may pay life"), "life for the cost itself, not \"will may pay\": " + PayHelp.withLife(null, -1));

        String[][] first = {
            // title, start, now, krrik, life paid, mana left to make, can untap, life, said
            {"K'rrik, three Swamps tapped into {3}{B}{B}", "3 B B", "2", "y", "0", "0", "y", "20", "Untap those sources"},
            {"the same with sources that can't untap", "3 B B", "2", "y", "0", "0", "n", "20", "Cancel"},
            {"Dismember, a land on the Phyrexian symbol", "1 BP BP", "1", "n", "2", "0", "y", "20", "Untap"},
            {"no K'rrik", "3 B B", "2", "n", "0", "0", "y", "20", null},
            {"too little mana whatever the order", "5 B", "4", "y", "0", "0", "y", "20", null},
            {"a colour is missing", "1 U B", "U", "y", "0", "0", "y", "20", null},
            {"the life would kill you", "3 B B", "2", "y", "0", "0", "y", "4", null},
            {"other lands can pay the rest", "3 B B", "2", "y", "0", "2", "y", "20", null},
            {"an Altar: what it can make isn't known", "3 B B", "2", "y", "0", "-1", "y", "20", null},
        };
        for (String[] f : first) {
            String s = PayHelp.payLifeFirst(cost(f[1]), cost(f[2]), f[3].equals("y"), Integer.parseInt(f[4]), Integer.parseInt(f[5]), f[6].equals("y"), Integer.parseInt(f[7]));
            check(f[8] == null ? s == null : s != null && s.contains(f[8]), "PC-12: " + f[0] + ": " + s);
        }
        Object[][] rest = { { 1, 1, 0, 20, true }, { 1, 1, 0, 3, true }, { 1, 1, 0, 2, false }, { 2, 1, 0, 20, false }, { 2, 1, 1, 20, true }, { 2, 0, 2, 1, true }, { 2, 2, 0, 4, false }, { 0, 0, 0, 20, false } };
        for (Object[] r : rest) check(PayHelp.restWithoutCards((int) r[0], (int) r[1], (int) r[2], (int) r[3]) == (boolean) r[4],
                r[0] + " owed, " + r[1] + " that life can pay, " + r[2] + " floating, " + r[3] + " life: payable without cards = " + r[4]);
        check(PayHelp.atLeast(8, 0, 3) == 5 && PayHelp.atLeast(3, 0, 5) == 0 && PayHelp.atLeast(3, 0, -1) == 0, "A106: at least the mana that is missing; nothing when unsure");
        check(PayHelp.needText(5, 8).contains("at least 5") && PayHelp.needText(9, 8).contains("isn't enough") && PayHelp.needText(0, 8).isEmpty(), "A106: the words");
        check(HeadlessGui.staysTapped(List.of()).isEmpty() && HeadlessGui.staysTapped(List.of("Llanowar Elves")).contains("Llanowar Elves stays tapped"), "D2: the words");

        List<String> log = ViewJson.mergeMana(List.of("Land: Ashling picked {U}", "Land: Ashling picked {U}", "Mana: Command Tower (12) - {T}: Add one mana of any color in your commander's color identity.",
                "Land: You played Island (3)", "Mana: Island (3) - {T}: Add {U}.", "Mana: City of Brass picked {G}", "Mana: City of Brass (9) - {T}: Add one mana of any color.", "Land: Ashling picked {R}"));
        check(log.equals(List.of("Mana: Command Tower made {U} (Ashling)", "Land: You played Island (3)", "Mana: Island (3) - {T}: Add {U}.", "Mana: City of Brass made {G}", "Land: Ashling picked {R}")),
                "D135: one line for a Command Tower, other lines as they were: " + log);

        // PC-10h: looking up a token (one of several artworks) is not a random event of the game
        var tokens = forge.model.FModel.getMagicDb().getAllTokens();
        tokens.getToken("c_a_treasure_sac", "XYZ");
        long before = forge.util.MyRandom.callCount();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String set : new String[] { "AFR", "SNC", "MOM", "CLB", "XYZ" }) for (int i = 0; i < 20; i++) { var t = tokens.getToken("c_a_treasure_sac", set); if (t != null) seen.add(t.getEdition() + t.getCollectorNumber()); }
        System.out.println("  Treasure printings seen: " + seen.size());
        check(seen.size() > 1 && forge.util.MyRandom.callCount() == before, "PC-10h: token artwork takes no random number of the game: " + (forge.util.MyRandom.callCount() - before));
    }

    // ------------------------------------------------------------------ PC-3, PC-24, PC-10c

    static void conversions() throws Exception {
        Play cheat = play("PC-3 Vizier, three Islands, Cultivate", board("p0hand=Cultivate", "p0battlefield=Vizier of the Menagerie;Island;Island;Island",
                "p0library=Grizzly Bears;Island;Island;Island;Island"), new Play("Cultivate"));
        check(!cheat.pays.isEmpty() && !auto(cheat.pay(0)), "PC-3: Vizier's conversion is for creature spells only: Cultivate has no Auto with three Islands");
        check(cheat.mine("graveyard", "Cultivate") == 0, "PC-3: and it wasn't cast");
        Play bears = play("Vizier, two Islands, Grizzly Bears on top", board("p0hand=Cultivate", "p0battlefield=Vizier of the Menagerie;Island;Island;Island",
                "p0library=Grizzly Bears;Island;Island;Island;Island"), new Play("Grizzly Bears"));
        check(bears.mine("battlefield", "Grizzly Bears") == 1, "Vizier still pays a creature spell with any mana");
        // (a guard: by reading it passes without the fix too, the next look at your hand already cleared Celestial Dawn's colours)
        Play dawn = play("PC-24 Celestial Dawn, Disenchant it, then Grizzly Bears", board("p0hand=Disenchant;Grizzly Bears;Shock", "p0battlefield=Celestial Dawn;Plains;Plains;Forest;Forest"),
                new Play("Disenchant>Celestial Dawn;Grizzly Bears", "Plains", "Plains"));
        check(dawn.mine("battlefield", "Grizzly Bears") == 1, "PC-24: after Celestial Dawn left, green mana is green again");

        Play lattice = play("PC-10c Mycosynth Lattice, Cultivate with three Islands by hand", board("p0hand=Cultivate", "p0battlefield=Mycosynth Lattice;Island;Island;Island"),
                new Play("Cultivate", "Island", "Island", "Island"));
        check(lattice.pays.size() == 3 && auto(lattice.pay(1)) && auto(lattice.pay(2)), "PC-10c: Auto stays after the first and second Island");
        check(lattice.mine("graveyard", "Cultivate") == 1, "PC-10c: and the third Island pays the {G}");
        // Cultivate costs {2}{G}, and an Island makes only {U}. A spell you can't pay for is still listed, with "affordable":false, and
        // choosing it only starts the payment (docs/PROTOCOL.md, "priority"): so not "it isn't offered", but it can't be paid and stays
        // in your hand. (Memnite: with nothing to play you aren't asked at all)
        Play plain = play("no Lattice", board("p0hand=Cultivate;Memnite", "p0battlefield=Island;Island;Island"), new Play("Cultivate"));
        JsonObject listed = plain.priorities.isEmpty() ? null : option(plain.priorities.get(0), "Cast Cultivate");
        System.out.println("      the question's options: " + (plain.priorities.isEmpty() ? null : plain.priorities.get(0).get("options")));
        check(listed == null || listed.has("affordable") && !listed.get("affordable").getAsBoolean(), "without Lattice three Islands don't pay {G}: not listed as affordable: " + listed);
        check(plain.pays.stream().noneMatch(d -> auto(d)) && plain.mine("hand", "Cultivate") == 1 && plain.untapped("Island") == 3, "and choosing it casts nothing: payments " + plain.pays.size());
    }

    // ------------------------------------------------------------------ PC-5, A4, PC-10e

    static void pain() throws Exception {
        Play p3 = play("PC-5 pain lands and a Talisman at 3 life, Worn Powerstone", board("p0life=3", "p0hand=Worn Powerstone", "p0battlefield=Adarkar Wastes;Yavimaya Coast;Talisman of Dominance"), new Play("Worn Powerstone"));
        check(auto(p3.pay(0)) && p3.mine("battlefield", "Worn Powerstone") == 1 && p3.life() == 3, "PC-5: painless {C} pays, Auto is offered and costs no life: " + p3.life());
        Play p1 = play("A4 Shivan Reef and two Forests at 1 life, Mind Stone", board("p0life=1", "p0hand=Mind Stone", "p0battlefield=Shivan Reef;Forest;Forest"), new Play("Mind Stone"));
        check(auto(p1.pay(0)) && p1.mine("battlefield", "Mind Stone") == 1 && p1.life() == 1, "A4: Auto is offered at 1 life: " + p1.life());
        Play used = play("Shivan Reef needed for {R} at 1 life", board("p0life=1", "p0hand=Mogg Fanatic", "p0battlefield=Shivan Reef"), new Play("Mogg Fanatic"));
        check(!auto(used.pay(0)) && ScriptPolicy.str(used.pay(0), "reason").contains("lethal"), "the coloured mana that would kill is still refused: " + used.pay(0).get("reason"));
        Play barbs = play("PC-10e Manabarbs at 3 life, three Forests", board("p0life=3", "p0hand=Worn Powerstone", "p0battlefield=Forest;Forest;Forest", "p1battlefield=Manabarbs"), new Play("Worn Powerstone"));
        check(!auto(barbs.pay(0)) && ScriptPolicy.str(barbs.pay(0), "reason").contains("3 damage"), "PC-10e: Manabarbs' damage counts: " + barbs.pay(0).get("reason"));
        Play four = play("Manabarbs at 4 life", board("p0life=4", "p0hand=Worn Powerstone", "p0battlefield=Forest;Forest;Forest", "p1battlefield=Manabarbs"), new Play("Worn Powerstone"));
        check(auto(four.pay(0)) && four.life() == 1 && four.mine("battlefield", "Worn Powerstone") == 1, "Manabarbs at 4 life: Auto is offered: " + four.life());
        // Manabarbs: "Whenever a player taps a land for mana, this enchantment deals 1 damage to that player."
        hurt(four, "Auto-pay will tap: Forest \u00d73, and lose 3 life", 3);
        hurt(p3, "Auto-pay will tap: Adarkar Wastes, Yavimaya Coast, Talisman of Dominance", 0);   // their {C} doesn't hurt
        hurt(p1, "Auto-pay will tap: Shivan Reef, Forest", 0);
        hurt(play("Mana Confluence for {U}", board("p0hand=Fugitive Wizard", "p0battlefield=Mana Confluence"), new Play("Fugitive Wizard")), "Auto-pay will tap: Mana Confluence, and lose 1 life", 1);
        hurt(play("three Forests, nothing that hurts", board("p0hand=Worn Powerstone", "p0battlefield=Forest;Forest;Forest"), new Play("Worn Powerstone")), "Auto-pay will tap: Forest \u00d73", 0);
        // City of Brass: "Whenever City of Brass becomes tapped, it deals 1 damage to you." Fiery Emancipation: "If a source you control
        // would deal damage to a permanent or player, it deals triple that damage to that permanent or player instead."
        String wizard = "p0hand=Fugitive Wizard";
        for (String[] f : new String[][] { { "Fiery Emancipation", "3" }, { "Angrath's Marauders", "2" }, { "Fiery Emancipation;Angrath's Marauders", "6" } }) {
            String field = "p0battlefield=City of Brass;" + f[0];
            Play dead = play("City of Brass with " + f[0] + " at " + f[1] + " life", board("p0life=" + f[1], wizard, field), new Play("Fugitive Wizard"));
            check(!dead.pays.isEmpty() && !auto(dead.pay(0)) && ScriptPolicy.str(dead.pay(0), "reason").contains(f[1] + " damage") && dead.life() == Integer.parseInt(f[1]),
                    "PC-5: Auto isn't offered, it would kill you: life " + dead.life() + ", " + dead.pay(0).get("reason"));
            Play lives = play("the same at 7 life", board("p0life=7", wizard, field), new Play("Fugitive Wizard"));
            check(lives.life() == 7 - Integer.parseInt(f[1]), "it costs " + f[1] + ": life " + lives.life());
            hurt(lives, "Auto-pay will tap: City of Brass, and lose " + f[1] + " life", Integer.parseInt(f[1]));
        }
        // Urza's Armor: "If a source would deal damage to you, prevent 1 of that damage."
        hurt(play("City of Brass with Urza's Armor", board(wizard, "p0battlefield=City of Brass;Urza's Armor"), new Play("Fugitive Wizard")), "Auto-pay will tap: City of Brass, and lose up to 1 life", 1);
        Play other = play("City of Brass at 1 life, with lands that don't hurt", board("p0life=1", "p0hand=Counterspell;Grizzly Bears", "p0battlefield=City of Brass;Forest;Island;Island"), new Play("Grizzly Bears"));
        check(auto(other.pay(0)) && other.life() == 1 && other.mine("battlefield", "Grizzly Bears") == 1, "PC-5: Auto pays with the lands that don't hurt: " + other.life());
        StringBuilder wrong = new StringBuilder();   // all of these are shown, also when one is wrong
        owedLife(wrong);
        waitingDamage(wrong);
        sharedDamage(wrong);
        check(wrong.isEmpty(), wrong.toString());
    }

    private static void note(StringBuilder wrong, boolean ok, String what) {
        System.out.println("    " + (ok ? "ok: " : "WRONG: ") + what);
        if (!ok) wrong.append(what).append(" / ");
    }

    /** This payment has no Auto, and says that you could die. */
    private static boolean refused(Play p, int i) { return p.pays.size() > i && !auto(p.pay(i)) && ScriptPolicy.str(p.pay(i), "reason").contains("could kill you"); }

    /**
     * K-13. War Room: "{3}, {T}, Pay life equal to the number of colors in your commanders' color identity: Draw a card." The Wise
     * Mothman: black, green, blue. The mana is paid first, then 3 life, then City of Brass' trigger resolves: 4 life are gone (704.5a).
     */
    private static void owedLife(StringBuilder wrong) throws Exception {
        String cmd = "p0command=The Wise Mothman|IsCommander", opp = "p1command=Mister Fantastic|IsCommander", hand = "p0hand=";
        String need = "p0battlefield=War Room;City of Brass;Forest;Forest", card = "*Draw a card";
        Play four = play("K-13 War Room at 4 life, City of Brass and two Forests", board(cmd, opp, hand, "p0life=4", need), new Play(card));
        note(wrong, refused(four, 0) && four.life() == 4, "K-13: Auto isn't offered, 1 damage and 3 life would kill you: life " + four.life() + ", " + four.pay(0).get("reason"));
        Play forty = play("the same at 40 life", board(cmd, opp, hand, "p0life=40", need), new Play(card));
        note(wrong, auto(forty.pay(0)) && forty.life() == 36 && forty.mine("hand", "Island") == 1, "at 40 life Auto is offered: life " + forty.life());
        Play spare = play("War Room at 4 life with a third Forest", board(cmd, opp, hand, "p0life=4", need + ";Forest"), new Play(card));
        note(wrong, auto(spare.pay(0)) && spare.life() == 1 && spare.untapped("City of Brass") == 1 && spare.mine("hand", "Island") == 1, "with enough Forests Auto pays with those: life " + spare.life());
        // Azorius Signet: "{1}, {T}: Add {W}{U}." Its {1}, paid in a window of its own while War Room's 3 life are still to pay
        Play signet = play("War Room at 4 life, a Forest and an Azorius Signet by hand", board(cmd, opp, hand, "p0life=4", "p0battlefield=War Room;City of Brass;Forest;Azorius Signet"),
                new Play(card, "Forest", "Azorius Signet"));
        note(wrong, refused(signet, 2) && ScriptPolicy.str(signet.pay(2), "prompt").contains("Azorius Signet") && signet.life() == 4, "K-13: nor in the Signet's own payment: " + signet.pay(2).get("reason"));
    }

    /** K-14: what a land tapped by hand triggered waits until the payment ends, and counts. */
    private static void waitingDamage(StringBuilder wrong) throws Exception {
        String stone = "p0hand=Mind Stone", two = "p0battlefield=City of Brass;City of Brass";
        Play both = play("K-14 two Cities of Brass at 2 life, one by hand", board("p0life=2", stone, two), new Play("Mind Stone", "City of Brass"));
        note(wrong, refused(both, 1) && both.life() == 2 && both.untapped("City of Brass") == 2, "K-14: no Auto for the rest, both together kill you: life " + both.life() + ", " + both.pay(1).get("reason"));
        Play forty = play("the same at 40 life", board("p0life=40", stone, two), new Play("Mind Stone", "City of Brass"));
        note(wrong, auto(forty.pay(1)) && forty.life() == 38 && forty.mine("battlefield", "Mind Stone") == 1, "at 40 life Auto pays the rest: life " + forty.life());
        Play spare = play("two Cities and a Forest at 2 life, one City by hand", board("p0life=2", stone, two + ";Forest"), new Play("Mind Stone", "City of Brass"));
        note(wrong, auto(spare.pay(1)) && spare.life() == 1 && spare.untapped("City of Brass") == 1 && spare.mine("battlefield", "Mind Stone") == 1, "with a Forest Auto pays with that: life " + spare.life());
        // Fiery Emancipation: "... it deals triple that damage ... instead": 3 and 3
        Play triple = play("two Cities with Fiery Emancipation at 6 life, one by hand", board("p0life=6", stone, two + ";Fiery Emancipation"), new Play("Mind Stone", "City of Brass"));
        note(wrong, refused(triple, 1) && triple.life() == 6, "K-14: the damage that waits is tripled too: life " + triple.life() + ", " + triple.pay(1).get("reason"));
        // N1. Vindictive Vampire: "Whenever another creature you control dies, this creature deals 1 damage to each opponent and you gain 1
        // life." Blood Pet: "Sacrifice this creature: Add {B}." That trigger waits, and it can't hurt you
        Play vampire = play("Vindictive Vampire at 40 life, Blood Pet by hand, City of Brass for the rest", board("p0life=40", stone, "p0battlefield=Vindictive Vampire;Blood Pet;City of Brass"), new Play("Mind Stone", "Blood Pet"));
        note(wrong, vampire.pays.size() > 1 && auto(vampire.pay(1)) && vampire.mine("battlefield", "Mind Stone") == 1 && vampire.untapped("City of Brass") == 0,
                "N1: your own damage to each opponent waits, and Auto is offered: " + vampire.pay(1).get("reason"));
        // the opposite. Plague Spitter: "When this creature dies, it deals 1 damage to each creature and each player." Ashnod's Altar:
        // "Sacrifice a creature: Add {C}{C}." 1 and City of Brass' 1 are your 2 life (704.5a)
        Play spitter = play("Plague Spitter at 2 life, sacrificed by hand, City of Brass for the rest", board("p0life=2", "p0hand=Chromatic Lantern", "p0battlefield=Plague Spitter;Ashnod's Altar;City of Brass"),
                new Play("Chromatic Lantern>Plague Spitter", "Ashnod's Altar"));
        note(wrong, refused(spitter, 1) && spitter.life() == 2, "N1: yours that hits you too counts, no Auto: life " + spitter.life() + ", " + spitter.pay(1).get("reason"));
        // Manabarbs: "Whenever a player taps a land for mana, this enchantment deals 1 damage to that player."
        Play barbs = play("Manabarbs at 2 life, two Forests, one by hand", board("p0life=2", stone, "p0battlefield=Forest;Forest", "p1battlefield=Manabarbs"), new Play("Mind Stone", "Forest"));
        note(wrong, refused(barbs, 1) && barbs.life() == 2, "K-14: the same for Manabarbs: life " + barbs.life() + ", " + barbs.pay(1).get("reason"));
    }

    /**
     * CR 810.9. Syr Konrad, the Grim, a rival's: "Whenever another creature dies, ... Syr Konrad deals 1 damage to each opponent." Blood Pet:
     * "Sacrifice this creature: Add {B}." You and your ally are hit: 2 of the life you share, and City of Brass takes 1 more.
     */
    private static void sharedDamage(StringBuilder wrong) throws Exception {
        for (int life : new int[] { 3, 4 }) {
            Play p = team("Team battle at " + life + " life, Blood Pet by hand, City of Brass for the rest, a rival's Syr Konrad", board("p0life=" + life, "p1life=" + life, "p2life=30", "p3life=30",
                    "p0hand=Mind Stone", "p0battlefield=Blood Pet;City of Brass", "p1battlefield=", "p2hand=", "p3hand=", "p2battlefield=Syr Konrad, the Grim", "p3battlefield=",
                    "p2library=" + BoardsQaTests.many("Mountain", 12), "p3library=" + BoardsQaTests.many("Mountain", 12)), new Play("Mind Stone", "Blood Pet"));
            if (life == 3) note(wrong, refused(p, 1) && ScriptPolicy.str(p.pay(1), "reason").contains("already triggered takes 2 life"), "Team battle: 2 and 1 are your 3 life, no Auto: " + p.pay(1).get("reason"));
            // P-1: Cancel either takes all of it back (then you are at 3 again), or the question says that it doesn't
            boolean back = p.pay(1).has("cancelTakesAllBack");
            if (life == 3) note(wrong, ScriptPolicy.str(p.pay(1), "reason").endsWith("Cancel doesn't stop what already triggered.") != back && p.life() == (back ? 3 : 1),
                    "Team battle: Cancel " + (back ? "takes all of it back" : "doesn't stop Konrad, and it says so") + ": life " + p.life());
            if (life == 4) note(wrong, p.pays.size() > 1 && auto(p.pay(1)) && p.life() == 1 && p.mine("battlefield", "Mind Stone") == 1, "Team battle: at 4 life Auto is offered, and 1 is left: life " + p.life() + ", " + p.pay(1).get("reason"));
        }
    }

    /** Auto is there, waits for you, and its text says this. */
    private static void asks(Play p, String says, String what) {
        check(p.pays.size() > 0 && auto(p.pay(0)) && p.pay(0).has("autoPaysLife") && ScriptPolicy.str(p.pay(0), "autoPayText").contains(says), what + ": Auto waits for you: " + p.pay(0).get("autoPayText") + " " + p.pay(0).get("reason"));
    }

    /** Auto is there, and the table may press it by itself. */
    private static void pressed(Play p, String what) {
        check(p.pays.size() > 0 && auto(p.pay(0)) && !p.pay(0).has("autoPaysLife") && !ScriptPolicy.str(p.pay(0), "autoPayText").contains("could"), what + ": Auto as always: " + p.pay(0).get("autoPayText") + " " + p.pay(0).get("reason"));
    }

    /**
     * PF-3: what is set off when a source sacrifices itself, at 10 life or less. Mayhem Devil: "Whenever a player sacrifices a permanent,
     * this creature deals 1 damage to any target." Treasure: "{T}, Sacrifice this token: Add one mana of any color." Bonesplitter {1},
     * Mind Stone {2}.
     */
    static void gone() throws Exception {
        String treasure = "T:c_a_treasure_sac", devil = "p1battlefield=Mayhem Devil", one = "p0hand=Bonesplitter", stone = "p0hand=Mind Stone", says = "Mayhem Devil could deal ";
        for (int life : new int[] { 5, 10 }) asks(play("a Treasure at " + life + " life against Mayhem Devil", board("p0life=" + life, one, "p0battlefield=" + treasure, devil), new Play("Bonesplitter")), says, "PF-3 at " + life);
        Play p = play("the same at 40 life", board("p0life=40", one, "p0battlefield=" + treasure, devil), new Play("Bonesplitter"));
        check(p.pays.size() > 0 && auto(p.pay(0)) && !p.pay(0).has("autoPaysLife"), "at 40 life the table may press it: " + p.pay(0).get("autoPayText"));
        pressed(play("a Treasure at 5 life, no such card in play", board("p0life=5", one, "p0battlefield=" + treasure, "p1battlefield=Grizzly Bears"), new Play("Bonesplitter")), "a Treasure alone");
        p = play("a Treasure and a Forest at 5 life", board("p0life=5", one, "p0battlefield=" + treasure + ";Forest", devil), new Play("Bonesplitter"));
        pressed(p, "a Forest can pay instead");
        check(p.life() == 5 && p.untapped("Forest") == 0 && p.mine("battlefield", "Bonesplitter") == 1, "and it does: life " + p.life());
        // Syr Konrad, the Grim: "Whenever another creature dies, ... deals 1 damage to each opponent." Blood Pet: "Sacrifice this creature: Add {B}."
        String konrad = "Syr Konrad, the Grim", pet = "p0battlefield=Blood Pet;Swamp";
        for (int life : new int[] { 5, 40 }) {
            p = team("Team battle at " + life + " life: Blood Pet and a Swamp against Syr Konrad", board("p0life=" + life, "p1life=" + life, "p2life=30", "p3life=30", stone, pet, "p1battlefield=", "p2hand=", "p3hand=",
                    "p2battlefield=" + konrad, "p3battlefield=", "p2library=" + BoardsQaTests.many("Mountain", 12), "p3library=" + BoardsQaTests.many("Mountain", 12)), new Play("Mind Stone"));
            if (life == 5) asks(p, konrad + " could deal ", "PF-3 with the team's life at 5");
            else check(p.pays.size() > 0 && auto(p.pay(0)) && !p.pay(0).has("autoPaysLife"), "the team at 40: the table may press it: " + p.pay(0).get("autoPayText"));
        }
        // the other known boards wait for you at low life too: what tapping does
        asks(play("City of Brass at 5 life with Fiery Emancipation", board("p0life=5", one, "p0battlefield=City of Brass;Fiery Emancipation"), new Play("Bonesplitter")), "lose 3 life", "City of Brass, tripled");
        asks(play("Manabarbs at 5 life", board("p0life=5", one, "p0battlefield=Forest", "p1battlefield=Manabarbs"), new Play("Bonesplitter")), "lose 1 life", "Manabarbs");
        // a creature isn't a Treasure, another player's "you control" isn't yours, and your own Blood Artist hits whom you choose
        String[][] free = { { "a Treasure against Syr Konrad", "p0battlefield=" + treasure, "p1battlefield=" + konrad }, { "Blood Pet against Zulaport Cutthroat", "p0battlefield=Blood Pet", "p1battlefield=Zulaport Cutthroat" },
                { "Blood Pet with your own Blood Artist", "p0battlefield=Blood Pet;Blood Artist", "p1battlefield=Plains" } };
        for (String[] f : free) pressed(play(f[0] + " at 5 life", board("p0life=5", one, f[1], f[2]), new Play("Bonesplitter")), f[0]);
        asks(play("Blood Pet against Blood Artist at 5 life", board("p0life=5", one, "p0battlefield=Blood Pet", "p1battlefield=Blood Artist"), new Play("Bonesplitter")), "Blood Artist could take ", "another player's Blood Artist");
        // Leyline of Sanctity: "You have hexproof": Mayhem Devil can't aim at you (without it: the first boards)
        pressed(play("a Treasure at 1 life with Leyline of Sanctity", board("p0life=1", one, "p0battlefield=" + treasure + ";Leyline of Sanctity", devil), new Play("Bonesplitter")), "you can't be the target");
        asks(play("the same without the Leyline", board("p0life=1", one, "p0battlefield=" + treasure, devil), new Play("Bonesplitter")), says, "you can");
        // Rest in Peace: "If a card or token would be put into a graveyard from anywhere, exile it instead": it doesn't die, but it is sacrificed
        String rest = ";Rest in Peace";
        pressed(play("Blood Pet against Blood Artist at 5 life with Rest in Peace", board("p0life=5", one, "p0battlefield=Blood Pet", "p1battlefield=Blood Artist" + rest), new Play("Bonesplitter")), "exiled instead of dying");
        asks(play("a Treasure against Mayhem Devil at 5 life with Rest in Peace", board("p0life=5", one, "p0battlefield=" + treasure, devil + rest), new Play("Bonesplitter")), says, "exiled, but sacrificed all the same");
        // Leyline of the Void: "If a card would be put into an opponent's graveyard": yours, when it is theirs
        pressed(play("Blood Pet against Blood Artist at 5 life with their Leyline of the Void", board("p0life=5", one, "p0battlefield=Blood Pet", "p1battlefield=Blood Artist;Leyline of the Void"), new Play("Bonesplitter")), "their Leyline exiles your card");
        asks(play("the same with your own Leyline of the Void", board("p0life=5", one, "p0battlefield=Blood Pet;Leyline of the Void", "p1battlefield=Blood Artist"), new Play("Bonesplitter")), "Blood Artist could take ", "your own Leyline doesn't");
        // the time from the cast to the payment question, 10 Treasures among 40 permanents: with and without Mayhem Devil
        String many = "p0life=5", mine = "p0battlefield=" + BoardsQaTests.many(treasure, 10) + ";" + BoardsQaTests.many("Grizzly Bears", 10), theirs = BoardsQaTests.many("Runeclaw Bear", 19);
        long[] best = { Long.MAX_VALUE, Long.MAX_VALUE };
        for (int i = 0; i < 6; i++) {
            p = play("40 permanents, 10 Treasures" + (i % 2 == 1 ? ", Mayhem Devil" : ""), board(many, "p0hand=Worn Powerstone", mine, "p1battlefield=" + theirs + ";" + (i % 2 == 1 ? "Mayhem Devil" : "Runeclaw Bear")), new Play("Worn Powerstone"));
            if (p.pays.size() > 0) best[i % 2] = Math.min(best[i % 2], p.waited / 1000);
        }
        check(best[0] < Long.MAX_VALUE && best[1] < best[0] + 150_000, "TIME from cast to payment question: " + best[0] / 1000.0 + " ms, with Mayhem Devil " + best[1] / 1000.0 + " ms");
    }

    /** What the first payment says about Auto, and whether the table may press it by itself ("autoPaysLife": no). */
    private static void hurt(Play p, String text, int life) {
        JsonObject d = p.pay(0);
        check(text.equals(ScriptPolicy.str(d, "autoPayText")) && d.has("autoPaysLife") == life > 0 && (life > 0 ? d.has("autoHurts") && d.get("autoHurts").getAsInt() == life : !d.has("autoHurts")),
                "PC-10e: Auto says \"" + text + "\"" + (life > 0 ? " and waits for you" : "") + ": " + d.get("autoPayText") + ", autoPaysLife " + d.get("autoPaysLife") + ", autoHurts " + d.get("autoHurts"));
    }

    /** Urza taps another card for mana: what that card's tapping does to you counts. */
    static void tapOther() throws Exception {
        String urza = "Urza, Lord High Artificer;Darksteel Relic", wizard = "p0hand=Fugitive Wizard", wind = "p1battlefield=Haunting Wind";
        Play only = play("Urza and an artifact under Haunting Wind at 1 life", board("p0life=1", wizard, "p0battlefield=" + urza, wind), new Play("Fugitive Wizard"));
        check(!only.pays.isEmpty() && !auto(only.pay(0)) && ScriptPolicy.str(only.pay(0), "reason").contains("lethal") && only.life() == 1,
                "Auto doesn't tap the artifact that kills you: " + only.pay(0).get("reason"));
        Play both = play("the same with City of Brass", board("p0life=1", wizard, "p0battlefield=City of Brass;" + urza, wind), new Play("Fugitive Wizard"));
        check(!both.pays.isEmpty() && !auto(both.pay(0)) && ScriptPolicy.str(both.pay(0), "reason").contains("lethal") && both.life() == 1,
                "the artifact isn't the painless way round City of Brass: " + both.pay(0).get("reason"));
        Play two = play("Haunting Wind at 2 life", board("p0life=2", wizard, "p0battlefield=" + urza, wind), new Play("Fugitive Wizard"));
        check(auto(two.pay(0)) && two.life() == 1 && two.mine("battlefield", "Fugitive Wizard") == 1, "at 2 life Auto is offered and costs 1: " + two.life());
        Play three = play("three artifacts at 3 life, Worn Powerstone", board("p0life=3", "p0hand=Worn Powerstone", "p0battlefield=" + urza + ";Darksteel Relic;Darksteel Relic", wind), new Play("Worn Powerstone"));
        check(!three.pays.isEmpty() && !auto(three.pay(0)) && ScriptPolicy.str(three.pay(0), "reason").contains("3 damage") && three.life() == 3,
                "every artifact Urza taps counts: " + three.pay(0).get("reason"));
        // each use taps another artifact: with one harmful and one safe one, two uses cost 2 life, not 4
        Play mixed = play("one artifact with Artifact Possession, one safe, at 3 life, Mind Stone", board("p0life=3", "p0hand=Mind Stone",
                "p0battlefield=Urza, Lord High Artificer;Darksteel Relic|Id:700;Darksteel Relic", "p1battlefield=Artifact Possession|AttachedTo:700"), new Play("Mind Stone"));
        check(auto(mixed.pay(0)) && mixed.life() == 1 && mixed.mine("battlefield", "Mind Stone") == 1, "Auto is offered and costs 2 of 3 life: " + mixed.life());
        // Relic Putrescence: poison kills at ten, whatever your life is
        String putrid = "p1battlefield=Relic Putrescence|AttachedTo:700", bad = "p0battlefield=Urza, Lord High Artificer;Darksteel Relic|Id:700";
        Play nine = play("Relic Putrescence at 9 poison counters", board("p0counters=POISON=9", wizard, bad, putrid), new Play("Fugitive Wizard"));
        check(!nine.pays.isEmpty() && !auto(nine.pay(0)) && ScriptPolicy.str(nine.pay(0), "reason").contains("poison"), "Auto doesn't give you the tenth: " + nine.pay(0).get("reason"));
        // Urza: "Tap an untapped artifact you control: Add {U}." The player chooses which, and Auto's plan names it and taps that one
        // (ChainPay.tapChoice), wherever it stands: the safe one leaves you at 9 counters (704.5c: ten lose)
        for (String pair : new String[] { "Darksteel Relic|Id:700;Ornithopter", "Ornithopter;Darksteel Relic|Id:700" }) {
            Play way = play("9 poison counters, " + pair, board("p0counters=POISON=9", wizard, "p0battlefield=Urza, Lord High Artificer;" + pair, putrid), new Play("Fugitive Wizard"));
            check(auto(way.pay(0)) && way.pay(0).get("plannedTaps").toString().contains("Ornithopter") && way.untapped("Darksteel Relic") == 1 && way.untapped("Ornithopter") == 0
                    && way.mine("battlefield", "Fugitive Wizard") == 1, "Auto taps the safe one: " + way.pay(0).get("plannedTaps") + " " + way.pay(0).get("reason"));
        }
        Play eight = play("Relic Putrescence at 8 poison counters", board("p0counters=POISON=8", wizard, bad, putrid), new Play("Fugitive Wizard"));
        check(auto(eight.pay(0)) && eight.mine("battlefield", "Fugitive Wizard") == 1, "at 8 Auto is offered: " + eight.pay(0).get("reason"));
        // each has its own limit: what hurts in the way that doesn't kill may pay
        String mox = "p0battlefield=Mox Sapphire|Id:700;City of Brass";
        Play brass = play("Relic Putrescence at 9 poison counters, City of Brass at 20 life", board("p0counters=POISON=9", wizard, mox, putrid), new Play("Fugitive Wizard"));
        check(auto(brass.pay(0)) && brass.life() == 19 && brass.mine("battlefield", "Fugitive Wizard") == 1 && brass.untapped("Mox Sapphire") == 1,
                "Auto pays with City of Brass for 1 life: " + brass.life() + " " + brass.pay(0).get("reason"));
        Play counter = play("Manabarbs at 1 life, Relic Putrescence at no poison counters", board("p0life=1", wizard, "p0battlefield=Manalith|Id:700;Island",
                "p1battlefield=Manabarbs;Relic Putrescence|AttachedTo:700"), new Play("Fugitive Wizard"));
        check(auto(counter.pay(0)) && counter.life() == 1 && counter.mine("battlefield", "Fugitive Wizard") == 1 && counter.untapped("Island") == 1,
                "Auto pays with the artifact for one harmless poison counter: " + counter.life() + " " + counter.pay(0).get("reason"));
        Play none = play("9 poison counters and 1 life", board("p0life=1", "p0counters=POISON=9", wizard, mox, putrid), new Play("Fugitive Wizard"));
        check(!none.pays.isEmpty() && !auto(none.pay(0)) && none.life() == 1, "each of the two would kill, so there is no Auto: " + none.pay(0).get("reason"));
        // Relic Bind: your opponent chooses between damage and life
        Play bind = play("Relic Bind at 1 life", board("p0life=1", wizard, bad, "p1battlefield=Relic Bind|AttachedTo:700"), new Play("Fugitive Wizard"));
        check(!bind.pays.isEmpty() && !auto(bind.pay(0)) && ScriptPolicy.str(bind.pay(0), "reason").contains("lethal"), "your opponent can deal the last damage: " + bind.pay(0).get("reason"));
        Play free = play("City of Brass and Urza at 1 life, no Haunting Wind", board("p0life=1", wizard, "p0battlefield=City of Brass;" + urza), new Play("Fugitive Wizard"));
        check(auto(free.pay(0)) && free.life() == 1 && free.mine("battlefield", "Fugitive Wizard") == 1 && free.untapped("Darksteel Relic") == 0,
                "without it the artifact is the painless way: " + free.life());
    }

    // ------------------------------------------------------------------ PC-4, PC-12, PC-13, PC-14

    /**
     * Damping Sphere changes what lands make and what spells cost, so how much life Auto pays isn't known. Dismember {1}{B/P}{B/P}:
     * 4 life at most. City of Brass: 1 damage. 5 life are gone (704.5a).
     */
    static void unknownLife() throws Exception {
        String hand = "p0hand=Dismember", city = "p0battlefield=City of Brass", sphere = "p1battlefield=Wall of Stone;Damping Sphere", none = "p1battlefield=Wall of Stone", cast = "Dismember>Wall of Stone";
        for (int life : new int[] { 3, 5 }) {   // (at 3 the City and life can't pay it at all)
            Play p = play("Dismember, City of Brass, Damping Sphere at " + life + " life", board("p0life=" + life, hand, city, sphere), new Play(cast));
            check(!p.pays.isEmpty() && !auto(p.pay(0)) && (life == 3 || ScriptPolicy.str(p.pay(0), "reason").contains("lethal")) && p.life() == life, "no Auto that could kill you: life " + p.life() + ", " + p.pay(0).get("reason"));
            check(option(p.pay(0), "Pay 2 life") != null && option(p.pay(0), "City of Brass") != null, "both are still there to click: " + p.pay(0).get("options"));
        }
        Play hand5 = play("the same at 5 life, all by hand", board("p0life=5", hand, city, sphere), new Play(cast, "Pay 2 life", "Pay 2 life", "City of Brass"));
        check(hand5.pays.size() == 3 && hand5.pays.stream().noneMatch(RowsPayTests::auto), "by hand it can be paid, and no Auto on the way: " + hand5.pays.size());
        for (int life : new int[] { 6, 20 }) {
            Play p = play("the same at " + life + " life", board("p0life=" + life, hand, city, sphere), new Play(cast));
            check(auto(p.pay(0)) && p.pay(0).has("autoPaysLife") && p.life() == life - 5 && p.mine("graveyard", "Dismember") == 1, "at " + life + " life you live, and Auto stays: life " + p.life() + ", " + p.pay(0).get("reason"));
        }
        // no land that hurts: 2 life promised by hand, and Auto would pay the last 2 of your 4
        Play second = play("Dismember, a Mountain, Damping Sphere at 4 life, life once by hand", board("p0life=4", hand, "p0battlefield=Mountain", sphere), new Play(cast, "Pay 2 life", "Cancel"));
        check(second.pays.size() > 1 && !auto(second.pay(1)) && second.life() == 4, "the life promised by hand counts too: " + second.pay(1).get("reason"));
        // without the Sphere the life is known: as before
        Play known = play("Dismember, City of Brass at 5 life, no Sphere", board("p0life=5", hand, city, none), new Play(cast));
        check(!known.pays.isEmpty() && !auto(known.pay(0)) && ScriptPolicy.str(known.pay(0), "reason").contains("lethal") && known.life() == 5, "known, lethal: no Auto, as before: " + known.pay(0).get("reason"));
        Play swamps = play("Dismember, three Swamps at 1 life, no Sphere", board("p0life=1", hand, "p0battlefield=Swamp;Swamp;Swamp", none), new Play(cast));
        check(auto(swamps.pay(0)) && !swamps.pay(0).has("autoPaysLife") && swamps.life() == 1 && swamps.mine("graveyard", "Dismember") == 1, "the lands pay it all: Auto as before: " + swamps.pay(0).get("reason"));
        Play plain = play("Mind Stone, two Forests, Damping Sphere at 1 life", board("p0life=1", "p0hand=Mind Stone", "p0battlefield=Forest;Forest", sphere), new Play("Mind Stone"));
        check(auto(plain.pay(0)) && plain.life() == 1 && plain.mine("battlefield", "Mind Stone") == 1, "no symbol life can pay: Auto stays: " + plain.pay(0).get("reason"));
        // enough lands: no life is needed, also where it can't be worked out (the Sphere, a sacrifice in the cost)
        Play three = play("Dismember, three Swamps, Damping Sphere at 4 life", board("p0life=4", hand, "p0battlefield=Swamp;Swamp;Swamp", sphere), new Play(cast));
        check(auto(three.pay(0)) && three.life() == 4 && three.mine("graveyard", "Dismember") == 1, "three lands under the Sphere: Auto stays: life " + three.life() + ", " + three.pay(0).get("reason"));
        // Birthing Pod: "{1}{G/P}, {T}, Sacrifice a creature: Search your library ..." Village Rites {B}: "As an additional cost ..., sacrifice a creature."
        Play pod = play("Birthing Pod, two Forests at 2 life", board("p0life=2", "p0hand=", "p0battlefield=Birthing Pod;Grizzly Bears;Forest;Forest", none), new Play("*Birthing Pod>Grizzly Bears"));
        check(auto(pod.pay(0)) && pod.life() == 2 && pod.untapped("Forest") == 0 && pod.untapped("Birthing Pod") == 0, "the Forests pay it: Auto stays: life " + pod.life() + ", " + pod.pay(0).get("reason"));
        Play rites = play("K'rrik, Village Rites, a Swamp at 2 life", board("p0life=2", "p0hand=Village Rites", "p0battlefield=K'rrik, Son of Yawgmoth;Grizzly Bears;Swamp", none), new Play("Village Rites>Grizzly Bears"));
        check(auto(rites.pay(0)) && rites.life() == 2 && rites.mine("graveyard", "Village Rites") == 1, "the Swamp pays it: Auto stays: life " + rites.life() + ", " + rites.pay(0).get("reason"));
        // K'rrik: "For each {B} in a cost, you may pay 2 life rather than pay that mana." Sign in Blood {B}{B}, no lands
        Play sign = play("K'rrik, Sign in Blood, Damping Sphere at 4 life", board("p0life=4", "p0hand=Sign in Blood", "p0battlefield=K'rrik, Son of Yawgmoth", sphere), new Play("Sign in Blood>Opponent"));
        check(!sign.pays.isEmpty() && !auto(sign.pay(0)) && option(sign.pay(0), "Pay 2 life") != null && sign.life() == 4, "K'rrik's {B} count too: no Auto: " + sign.pay(0).get("reason"));
    }

    /**
     * Fewer lands with an enchanted one among them, but never life instead of a land. Wild Growth and Utopia Sprawl: "... adds an additional ..."
     * one mana, Overgrowth: {G}{G}. Dismember {1}{B/P}{B/P}, Act of Aggression {3}{R/P}{R/P}, Gitaxian Probe {U/P}.
     */
    static void fewerLife() throws Exception {
        String wild = "Forest|Id:901;Wild Growth|AttachedTo:901", stone = "p1battlefield=Wall of Stone", dismember = "Dismember>Wall of Stone";
        for (int life : new int[] { 4, 5, 20 }) landsPay("Dismember, Forest with Wild Growth, two Swamps", life, "Dismember", wild + ";Swamp;Swamp", dismember, stone);
        landsPay("Dismember, Forest with Utopia Sprawl, two Swamps", 4, "Dismember", "Forest|Id:901;Utopia Sprawl|AttachedTo:901|ChosenColor:white;Swamp;Swamp", dismember, stone);
        landsPay("Act of Aggression, Forest with Overgrowth, two Mountains", 4, "Act of Aggression", "Forest|Id:901;Overgrowth|AttachedTo:901;Mountain;Mountain", "Act of Aggression>Hill Giant", "p1battlefield=Hill Giant");
        landsPay("Gitaxian Probe, Forest with Wild Growth, an Island", 2, "Gitaxian Probe", wild + ";Island", "Gitaxian Probe>Opponent", stone);
        landsPay("K'rrik, Sign in Blood and a land for it", 4, "Sign in Blood", "K'rrik, Son of Yawgmoth;Swamp|Id:901;Wild Growth|AttachedTo:901;Swamp", "Sign in Blood>Opponent", stone);
        // one Swamp too few: 2 life are needed, so it is said, and the table never presses it
        Play need = play("Dismember, Forest with Wild Growth, one Swamp at 20 life", board("p0life=20", "p0hand=Dismember", "p0battlefield=" + wild + ";Swamp", stone), new Play(dismember));
        saidIsLost(need, 20, "one Swamp short");
        // the Auto button runs Forge's plan: once the lands can't pay everything, every such symbol costs life
        Play five = play("Dismember, two City of Brass at 5 life", board("p0life=5", "p0hand=Dismember", "p0battlefield=City of Brass;City of Brass", stone), new Play(dismember));
        check(!five.pays.isEmpty() && !auto(five.pay(0)) && five.life() == 5, "4 life and the City's damage are your 5: no Auto: life " + five.life() + ", " + five.pay(0).get("reason"));
        for (String two : new String[] { "City of Brass;City of Brass", "Swamp;Swamp", "Mountain", "Swamp;Sol Ring" })
            saidIsLost(play("Dismember, " + two + " at 20 life", board("p0life=20", "p0hand=Dismember", "p0battlefield=" + two, stone), new Play(dismember)), 20, "Dismember, " + two);
        saidIsLost(play("K'rrik, Sign in Blood, one Swamp at 20 life", board("p0life=20", "p0hand=Sign in Blood", "p0battlefield=K'rrik, Son of Yawgmoth;Swamp", stone), new Play("Sign in Blood>Opponent")), 20, "K'rrik, one Swamp");
        saidIsLost(play("K'rrik, Nekrataal, two Swamps at 20 life", board("p0life=20", "p0hand=Nekrataal", "p0battlefield=K'rrik, Son of Yawgmoth;Swamp;Swamp", "p1battlefield=Plains"), new Play("Nekrataal")), 20, "K'rrik, Nekrataal, two Swamps");
        for (int life : new int[] { 1, 3 }) landsPay("Dismember, three Swamps", life, "Dismember", "Swamp;Swamp;Swamp", dismember, stone);
        landsPay("Act of Aggression, Sol Ring, three Mountains", 2, "Act of Aggression", "Sol Ring;Mountain;Mountain;Mountain", "Act of Aggression>Hill Giant", "p1battlefield=Hill Giant");
        Play less = play("Sakura-Tribe Elder, Forest with Wild Growth, a Forest", board("p0life=4", "p0hand=Sakura-Tribe Elder", "p0battlefield=" + wild + ";Forest", stone), new Play("Sakura-Tribe Elder"));
        check(auto(less.pay(0)) && !less.pay(0).has("autoPaysLife") && less.untapped("Forest") == 1 && less.life() == 4 && less.mine("battlefield", "Sakura-Tribe Elder") == 1,
                "fewer lands where that is right, and the table may press it: Forests untapped " + less.untapped("Forest"));
    }

    /** Auto is there, waits for you, and takes exactly the life its text says (the cost's, and what the lands do). */
    private static void saidIsLost(Play p, int from, String what) {
        JsonObject d = p.pay(0);
        int cost = d.has("autoLife") ? d.get("autoLife").getAsInt() : 0, hurts = d.has("autoHurts") ? d.get("autoHurts").getAsInt() : 0;
        String says = ScriptPolicy.str(d, "autoPayText");
        check(p.pays.size() == 1 && auto(d) && d.has("autoPaysLife") && cost + hurts > 0 && from - p.life() == cost + hurts && (cost == 0 || says.contains("pay " + cost + " life")) && (hurts == 0 || says.contains("lose " + hurts + " life")),
                what + ": the life it says is the life it takes: " + (from - p.life()) + " of " + from + ", said " + cost + " and " + hurts + ": " + says + " " + d.get("reason"));
    }

    private static void landsPay(String title, int life, String card, String lands, String cast, String theirs) throws Exception {
        Play p = play(title + " at " + life + " life", board("p0life=" + life, "p0hand=" + card, "p0battlefield=" + lands, theirs), new Play(cast));
        check(p.pays.size() == 1 && auto(p.pay(0)) && !p.pay(0).has("autoPaysLife") && p.life() == life && p.mine("graveyard", card) == 1,
                title + " at " + life + ": the lands pay all of it, no life: life " + p.life() + ", " + p.pay(0).get("autoPayText") + " " + p.pay(0).get("reason"));
    }

    static void life() throws Exception {
        // reading: K'rrik ("for each {B} in a cost, you may pay 2 life"), a sacrifice in the cost, and a land that can't make {B}
        Play rites = play("K'rrik, Ancient Tomb, Village Rites", board("p0battlefield=K'rrik, Son of Yawgmoth;Grizzly Bears;Ancient Tomb", "p0hand=Village Rites"), new Play("Village Rites"));
        check(rites.pay(0).has("options") && option(rites.pay(0), "Pay 2 life") != null && (auto(rites.pay(0)) || !ScriptPolicy.str(rites.pay(0), "reason").startsWith("Not enough mana")),
                "life can pay the {B}: never \"not enough mana\": Auto " + auto(rites.pay(0)) + ", " + rites.pay(0).get("reason"));
        Play act = play("PC-4 Act of Aggression, life twice, two Mountains, one untapped", board("p0hand=Act of Aggression", "p0battlefield=Mountain;Mountain;Mountain;Mountain", "p1battlefield=Hill Giant"),
                new Play("Act of Aggression>Hill Giant", "Pay 2 life", "Pay 2 life", "Mountain", "Mountain", "Untap Mountain"));
        check(act.pays.size() > 5 && ScriptPolicy.str(act.pay(5), "prompt").contains("{2}"), "PC-4: {2} is left after the untap: " + ScriptPolicy.str(act.pay(5), "prompt"));
        check(act.life() == 16 && act.untapped("Mountain") == 1, "PC-4: 4 life and three Mountains in all: life " + act.life() + ", untapped " + act.untapped("Mountain"));
        check(ScriptPolicy.str(act.pay(2), "prompt").contains("(4 life paid)"), "PC-13: 4 life paid: " + ScriptPolicy.str(act.pay(2), "prompt"));

        String[] krrik = { "p0hand=Gray Merchant of Asphodel", "p0battlefield=K'rrik, Son of Yawgmoth;Swamp;Swamp;Swamp" };
        Play stuck = play("PC-12 K'rrik, Swamps tapped first", board(krrik), new Play("Gray Merchant of Asphodel", "Swamp", "Swamp", "Swamp", "Cancel"));
        check(ScriptPolicy.str(stuck.pay(0), "prompt").contains("Pay the life before you tap"), "A90: said before the first tap: " + ScriptPolicy.str(stuck.pay(0), "prompt"));
        check(ScriptPolicy.str(stuck.pay(3), "reason").contains("choose \"Pay 2 life\" first"), "PC-12: the stuck payment says what to do: " + stuck.pay(3).get("reason"));
        Play right = play("K'rrik, life first", board(krrik), new Play("Gray Merchant of Asphodel", "Pay 2 life", "Pay 2 life", "Swamp", "Swamp", "Swamp"));
        check(right.mine("battlefield", "Gray Merchant of Asphodel") == 1, "life first pays it");
        Play lands = play("K'rrik with enough Swamps", board("p0hand=Sign in Blood", "p0battlefield=K'rrik, Son of Yawgmoth;Swamp;Swamp"), new Play("Sign in Blood>Opponent"));
        check(!ScriptPolicy.str(lands.pay(0), "prompt").contains("before you tap") && lands.life() == 20, "no advice when the lands pay it all");

        Play both = play("PC-14 K'rrik and a Phyrexian symbol", board("p0hand=Vraska, Betrayal's Sting", "p0battlefield=K'rrik, Son of Yawgmoth;Swamp;Swamp;Swamp;Swamp;Swamp"), new Play("Vraska, Betrayal's Sting", "Pay 2 life", "Pay 2 life"));
        check(option(both.pay(0), "Pay 2 life for {B/P}") != null && option(both.pay(1), "Pay 2 life instead of {B}") != null, "PC-14: the button names the symbol: " + both.pay(0).get("options"));
    }

    // ------------------------------------------------------------------ PC-15, PC-16, PC-18, PC-19

    static void kept() throws Exception {
        String unsure = "Auto finds no way to pay this. Tap your sources by hand if you see one.";
        // Don't repair this back (PC-15, PC-16, payment audit #10): Auto never sacrifices another permanent for mana. These boards once
        // expected that it did when you pressed it, with a creature the spell didn't need. That was wrong: which creature goes is your
        // choice, one press gave it up without asking, and it can't be undone. Right is: no Auto, this reason, the Altar can be clicked.
        // Colossal Dreadmaw {4}{G}{G}: two Forests, and {C}{C} from each Bears
        String sac = "Auto won't sacrifice another permanent for mana. To pay, ", ashnod = sac + "click Ashnod's Altar yourself and choose what goes.", phyrexian = sac + "click Phyrexian Altar yourself and choose what goes.";
        String altar = "p0battlefield=Forest;Forest;Ashnod's Altar;Grizzly Bears";
        Play maw = play("Colossal Dreadmaw, two Forests, Ashnod's Altar, two Grizzly Bears", board("p0hand=Colossal Dreadmaw", altar + ";Grizzly Bears"), new Play("Colossal Dreadmaw"));
        JsonObject offer = maw.priorities.isEmpty() ? null : option(maw.priorities.get(0), "Cast Colossal Dreadmaw");
        check(offer != null && (!offer.has("affordable") || offer.get("affordable").getAsBoolean()), "Dreadmaw: the cast is offered as payable: " + offer);
        check(noAuto(maw.pay(0), ashnod) && option(maw.pay(0), "Ashnod's Altar") != null && !maw.pay(0).has("autoSacrifices") && !maw.pay(0).has("plannedTaps"), "Dreadmaw: no Auto, and it says why: " + maw.pay(0).get("reason"));
        check(maw.mine("battlefield", "Grizzly Bears") == 2 && maw.mine("hand", "Colossal Dreadmaw") == 1, "Dreadmaw: nothing was sacrificed");
        Back mawHand = back("the same by hand", board("p0hand=Colossal Dreadmaw", altar + ";Grizzly Bears"),
                "^Cast Colossal Dreadmaw", "^Ashnod's Altar", "Grizzly Bears", "?^OK", "^Ashnod's Altar", "Grizzly Bears", "?^OK", "?^Forest", "?^Forest");
        check(mawHand.missed == null && mawHand.zone("battlefield", "Grizzly Bears") == 0 && mawHand.zone("battlefield", "Colossal Dreadmaw") == 1, "Dreadmaw: by hand both sacrifices pay for it: " + mawHand.missed);
        // R-1: Centaur Courser {2}{G}: City of Brass has to pay the {G}, and its 1 damage is your last life. That comes before how to pay
        Play courser = play("Centaur Courser at 1 life, City of Brass, Ashnod's Altar, Grizzly Bears", board("p0life=1", "p0hand=Centaur Courser", "p0battlefield=City of Brass;Ashnod's Altar;Grizzly Bears"), new Play("Centaur Courser"));
        String dies = String.valueOf(ScriptPolicy.str(courser.pay(0), "reason"));
        check(courser.pays.size() > 0 && !auto(courser.pay(0)) && dies.contains("City of Brass") && dies.contains("lethal") && !dies.contains("To pay, "), "R-1: it says that you would die, not how to pay: " + dies);
        // with a Forest for the {G} the City isn't needed: the Forest and the Altar pay, by hand
        Play forest = play("Centaur Courser at 1 life, City of Brass, Forest, Ashnod's Altar, Grizzly Bears", board("p0life=1", "p0hand=Centaur Courser", "p0battlefield=City of Brass;Forest;Ashnod's Altar;Grizzly Bears"), new Play("Centaur Courser"));
        String lives = String.valueOf(ScriptPolicy.str(forest.pay(0), "reason"));
        check(forest.pays.size() > 0 && !auto(forest.pay(0)) && !lives.contains("lethal"), "R-1: another source makes the {G}, so it doesn't say that you would die: " + lives);
        // no Altar: City of Brass and two Forests at 1 life
        Play brass = play("Centaur Courser at 1 life, City of Brass, two Forests", board("p0life=1", "p0hand=Centaur Courser", "p0battlefield=City of Brass;Forest;Forest"), new Play("Centaur Courser"));
        String third = String.valueOf(ScriptPolicy.str(brass.pay(0), "reason"));
        check(brass.pays.size() > 0 && !auto(brass.pay(0)) && brass.life() == 1 && third.contains("City of Brass") && third.contains("lethal"), "City of Brass as the third land at 1 life: " + third);
        // E-1: Exotic Orchard makes the {G} too, with an opponent's Forest. Giant Spider {3}{G} takes all three
        String general = "Auto finds no way to pay this. Tap your sources by hand if you see one.";
        Play orchard = play("Giant Spider at 1 life, City of Brass, Exotic Orchard, Ashnod's Altar, Grizzly Bears", board("p0life=1", "p0hand=Giant Spider", "p0battlefield=City of Brass;Exotic Orchard;Ashnod's Altar;Grizzly Bears", "p1battlefield=Forest"), new Play("Giant Spider"));
        check(noAuto(orchard.pay(0), general), "R-1: Exotic Orchard may make the {G}, so City of Brass isn't called the only way: " + orchard.pay(0).get("reason"));
        // E-2: Rhox Brute {2}{R}{G}: Taiga tapped for {R} can be untapped, and make the {G} beside the Mountain's {R}
        Back taiga = back("Rhox Brute at 1 life, City of Brass, Taiga, Mountain, Ashnod's Altar, Grizzly Bears", board("p0life=1", "p0hand=Rhox Brute", "p0battlefield=City of Brass;Taiga;Mountain;Ashnod's Altar;Grizzly Bears"),
                "^Cast Rhox Brute", "^Taiga", "?Add {R}", "?red", "?^Auto", "Cancel");
        JsonObject rest = taiga.pays.size() > 1 ? taiga.pays.get(1) : new JsonObject();
        check(option(rest, "Untap Taiga") != null && ScriptPolicy.str(rest, "prompt").contains("{G}") && !ScriptPolicy.str(rest, "prompt").contains("{R}"), "R-1: Taiga paid the {R} and can be untapped: " + ScriptPolicy.str(rest, "prompt"));
        check(noAuto(rest, general), "R-1: untapped, Taiga makes the {G}, so City of Brass isn't called the only way: " + rest.get("reason"));
        check(taiga.life() == 1 && taiga.zone("battlefield", "Grizzly Bears") == 1 && taiga.zone("hand", "Rhox Brute") == 1 && !taiga.tapped("City of Brass") && !taiga.tapped("Taiga") && !taiga.tapped("Mountain"),
                "Rhox Brute: nothing was given up, and Cancel takes it all back: life " + taiga.life() + ", Bears " + taiga.zone("battlefield", "Grizzly Bears"));
        // Auto was still offered from the plan made before the tap. Living Twister {R}{R}{G}, Taiga tapped for {G}: the Altar can make one {R},
        // nothing makes the other. That Auto, pressed here if it is offered, sacrificed the Bears and stopped
        Back twister = back("Living Twister, Taiga tapped for {G}, Forest, Phyrexian Altar, Grizzly Bears", board("p0hand=Living Twister", "p0battlefield=Taiga;Forest;Phyrexian Altar;Grizzly Bears"),
                "^Cast Living Twister", "^Taiga", "?Add {G}", "?green", "?^Auto", "Cancel");
        JsonObject owed = twister.pays.size() > 1 ? twister.pays.get(1) : new JsonObject();
        check(ScriptPolicy.str(owed, "prompt").contains("{R}{R}") && !ScriptPolicy.str(owed, "prompt").contains("{G}") && option(owed, "Phyrexian Altar") != null, "Living Twister: Taiga paid the {G}: " + ScriptPolicy.str(owed, "prompt"));
        check(owed.has("options") && !auto(owed) && !owed.has("plannedTaps"), "Living Twister: no Auto for a rest it can't pay: " + owed.get("reason"));
        check(twister.zone("battlefield", "Grizzly Bears") == 1 && twister.zone("graveyard", "Grizzly Bears") == 0 && twister.zone("hand", "Living Twister") == 1 && !twister.tapped("Taiga") && !twister.tapped("Forest"),
                "Living Twister: nothing was sacrificed, and Cancel takes it all back: Bears " + twister.zone("battlefield", "Grizzly Bears"));
        // and after a tap by hand Auto stays when it can pay the rest
        Back armodon = back("Trained Armodon, one Forest by hand, then Auto", board("p0hand=Trained Armodon", altar + ";Forest"), "^Cast Trained Armodon", "^Forest", "^Auto");
        check(armodon.zone("battlefield", "Trained Armodon") == 1 && armodon.zone("battlefield", "Grizzly Bears") == 1, "Trained Armodon: after one Forest by hand Auto pays the rest, and sacrifices nothing");
        // the same old plan another way: Mana Confluence pays a part of Cabal Coffers' own {2}, and that payment is cancelled: the life can't come back, so it stays tapped. Nothing is paid for
        // Goblin Chieftain {1}{R}{R} yet, its {G} floats, and the Altar can make only one {R}
        Back coffers = back("Goblin Chieftain, Mana Confluence spent on Cabal Coffers' {2}, that one cancelled", board("p0hand=Goblin Chieftain", "p0battlefield=Mana Confluence;Swamp;Cabal Coffers;Phyrexian Altar;Grizzly Bears"),
                "^Cast Goblin Chieftain", "^Cabal Coffers", "^Mana Confluence", "?green", "?^Yes", "^Cancel", "?^Auto", "^Cancel");
        JsonObject again = new JsonObject();
        int asked = 0;
        for (JsonObject d : coffers.pays) if (ScriptPolicy.str(d, "prompt").startsWith("Goblin Chieftain") && ++asked == 2) again = d;
        check(asked >= 2 && option(again, "Mana Confluence") == null && option(again, "Phyrexian Altar") != null, "Goblin Chieftain: asked again, with Mana Confluence tapped: " + ScriptPolicy.str(again, "prompt"));
        check(again.has("options") && !auto(again), "Goblin Chieftain: no Auto from the plan with Mana Confluence: " + again.get("reason"));
        check(coffers.zone("battlefield", "Grizzly Bears") == 1 && coffers.zone("hand", "Goblin Chieftain") == 1, "Goblin Chieftain: nothing was sacrificed: Bears " + coffers.zone("battlefield", "Grizzly Bears"));
        // Emerge: the creature chosen for it stays chosen when the rest is planned again after a tap by hand. Wretched Gryff {5}{U} less 2
        Back gryff = back("Wretched Gryff for its emerge cost, the Island by hand, then Auto", board("p0hand=Wretched Gryff", "p0battlefield=Island;Darksteel Ingot;Darksteel Ingot;Darksteel Ingot;Grizzly Bears"),
                "emerge", "Grizzly Bears", "?^OK", "^Island", "^Auto");
        check(gryff.zone("battlefield", "Wretched Gryff") == 1 && gryff.zone("graveyard", "Grizzly Bears") == 1 && gryff.pays.size() == 2, "Wretched Gryff: Auto pays the rest at once: " + gryff.pays.size() + " payment questions");
        gryff = back("Wretched Gryff for its emerge cost, Auto at once", board("p0hand=Wretched Gryff", "p0battlefield=Island;Darksteel Ingot;Darksteel Ingot;Darksteel Ingot;Grizzly Bears"), "emerge", "Grizzly Bears", "?^OK", "^Auto");
        check(gryff.zone("battlefield", "Wretched Gryff") == 1 && gryff.zone("graveyard", "Grizzly Bears") == 1 && gryff.pays.size() == 1, "Wretched Gryff: Auto pays all of it at once: " + gryff.pays.size() + " payment questions");
        // how long asking Forge's planner again takes with 1,000 Treasures: printed only
        long[] took = { -1 };
        Back rich = new Back("^Cast Trained Armodon", "^Forest", "^Auto") {
            @Override
            public synchronized JsonObject onMessage(JsonObject m) {
                if ("decision".equals(ScriptPolicy.str(m, "type")) && BoardsQaTests.is(m, "payMana") && pays.size() == 1
                        && ((BridgeController) Decider.forChannel(server).player().getController()).getInputQueue().getInput() instanceof forge.gamemodes.match.input.InputPayMana pay) {
                    long t = System.nanoTime();   // the game waits for this answer
                    boolean pays = AutoPay.stillPays(pay);
                    took[0] = pays ? (System.nanoTime() - t) / 1_000_000 : -2;
                }
                return super.onMessage(m);
            }
        };
        rich.server = LiveTests.connect(rich);
        LiveGame.play(LiveTests.decksDir(), List.of(new LiveGame.Seat("You", "mono-green.dck", rich.server), new LiveGame.Seat("Opponent", "mono-red.dck", null)), 7,
                board("p0hand=Trained Armodon", "p0battlefield=Forest;Forest;Forest;" + BoardsQaTests.many("T:c_a_treasure_sac", 1000)), forge.game.GameType.Constructed, 1, 120, Shortcuts.Options.OFF, AiStyles.Setup.NONE, null);
        System.out.println("  TIME stillPays with 1,000 Treasures: " + took[0] + " ms (-1: not measured, -2: it said no)");
        Play lands = play("Trained Armodon, three Forests, Ashnod's Altar, Grizzly Bears", board("p0hand=Trained Armodon", altar + ";Forest"), new Play("Trained Armodon"));
        check(auto(lands.pay(0)) && lands.mine("battlefield", "Trained Armodon") == 1 && lands.mine("battlefield", "Grizzly Bears") == 1, "with enough lands Auto stays, and sacrifices nothing");
        // Elvish Spirit Guide, "Exile this card from your hand: Add {G}": Auto may use it when a land is missing, but says so, and the table doesn't press it by itself
        Play spirit = play("Trained Armodon, two Forests, Elvish Spirit Guide in hand", board("p0hand=Trained Armodon;Elvish Spirit Guide", "p0battlefield=Forest;Forest"), new Play("Trained Armodon"));
        check(auto(spirit.pay(0)) && spirit.pay(0).has("autoSacrifices") && ScriptPolicy.str(spirit.pay(0), "autoPayText").contains("exile Elvish Spirit Guide from your hand"), "Spirit Guide: Auto says that it exiles your card: " + spirit.pay(0).get("autoPayText"));
        check(spirit.mine("battlefield", "Trained Armodon") == 1 && spirit.mine("exile", "Elvish Spirit Guide") == 1, "Spirit Guide: pressed, it pays with it");
        Play threeForests = play("the same with three Forests", board("p0hand=Trained Armodon;Elvish Spirit Guide", "p0battlefield=Forest;Forest;Forest"), new Play("Trained Armodon"));
        check(auto(threeForests.pay(0)) && !threeForests.pay(0).has("autoSacrifices") && threeForests.mine("hand", "Elvish Spirit Guide") == 1 && threeForests.mine("battlefield", "Trained Armodon") == 1, "Spirit Guide: with enough lands it stays in your hand: " + threeForests.pay(0).get("autoPayText"));
        // the same for a card from your hand. Skirge Familiar: "Discard a card: Add {B}." Typhoid Rats {B}
        String[] skirge = { "p0hand=Typhoid Rats;Grizzly Bears;Ornithopter", "p0battlefield=Skirge Familiar" };
        Play rats = play("Typhoid Rats, Skirge Familiar, two other cards in hand", board(skirge), new Play("Typhoid Rats"));
        JsonObject cast = rats.priorities.isEmpty() ? null : option(rats.priorities.get(0), "Cast Typhoid Rats");
        check(cast != null && (!cast.has("affordable") || cast.get("affordable").getAsBoolean()), "Skirge Familiar: the cast is offered as payable: " + cast);
        check(noAuto(rats.pay(0), "Auto won't discard a card for mana. To pay, click Skirge Familiar yourself and choose what goes.") && option(rats.pay(0), "Skirge Familiar") != null && !rats.pay(0).has("autoSacrifices") && !rats.pay(0).has("plannedTaps"), "Skirge Familiar: no Auto, and it says why: " + rats.pay(0).get("reason"));
        check(rats.mine("hand", "Typhoid Rats") == 1 && rats.mine("hand", "Grizzly Bears") == 1 && rats.mine("graveyard", "Grizzly Bears") == 0 && rats.mine("graveyard", "Ornithopter") == 0, "Skirge Familiar: nothing was discarded");
        Back ratsHand = back("the same by hand", board(skirge), "^Cast Typhoid Rats", "^Skirge Familiar", "Grizzly Bears", "?^OK");
        check(ratsHand.missed == null && ratsHand.zone("battlefield", "Typhoid Rats") == 1 && ratsHand.zone("graveyard", "Grizzly Bears") == 1 && ratsHand.zone("graveyard", "Ornithopter") == 0, "Skirge Familiar: by hand the card you choose pays for it: " + ratsHand.missed);
        Play swamp = play("the same with a Swamp", board(skirge[0], skirge[1] + ";Swamp"), new Play("Typhoid Rats"));
        check(auto(swamp.pay(0)) && !swamp.pay(0).has("autoSacrifices") && swamp.mine("battlefield", "Typhoid Rats") == 1 && swamp.mine("graveyard", "Grizzly Bears") == 0 && swamp.mine("graveyard", "Ornithopter") == 0,
                "with a Swamp Auto stays, and discards nothing: " + swamp.pay(0).get("autoPayText"));
        // the costs as the card files have them: what each takes from you, or nothing
        String[][] takes = { { "Discard<1/Card>", "discard a card" }, { "B T Discard<1/Card>", "discard a card" }, { "Discard<1/Card> Sac<1/CARDNAME>", "discard a card" }, { "Discard<1/Random>", "discard a card" },
                { "Sac<1/CARDNAME> Discard<0/Hand>", "discard your hand" }, { "Sac<1/Creature>", "sacrifice another permanent" }, { "Exile<1/Creature>", "exile another permanent" }, { "ExileFromHand<1/Card>", "exile a card from your hand" }, { "ExileFromGrave<1/Card>", "exile a card from your graveyard" },
                { "T CollectEvidence<3>", "exile cards from your graveyard" }, { "Return<1/Land>", "return another card to your hand" }, { "RemoveAnyCounter<X1+/P1P1/Artifact>", "remove counters from another permanent" },
                { "T Sac<1/CARDNAME>", null }, { "ExileFromHand<1/CARDNAME>", null }, { "R Return<1/CARDNAME>", null }, { "T SubCounter<1/CHARGE>", null }, { "T PayLife<1>", null }, { "tapXType<1/Creature>", null }, { "T Mill<1>", null } };
        for (String[] t : takes) {
            String said = AutoPay.takes(new forge.game.cost.Cost(t[0], true));
            check(java.util.Objects.equals(said, t[1]), "what the cost " + t[0] + " takes: " + said);
        }

        Play one = play("PC-15 Phyrexian Altar, one creature, Village Rites", board("p0hand=Village Rites", "p0battlefield=Phyrexian Altar;Grizzly Bears"), new Play("Village Rites"));
        check(!one.pays.isEmpty() && !auto(one.pay(0)) && one.mine("battlefield", "Grizzly Bears") == 1, "PC-15: Auto doesn't sacrifice the only creature for mana");
        Play two = play("two creatures", board("p0hand=Village Rites", "p0battlefield=Phyrexian Altar;Grizzly Bears;Grizzly Bears"), new Play("Village Rites"));
        check(noAuto(two.pay(0), phyrexian) && option(two.pay(0), "Phyrexian Altar") != null && two.mine("battlefield", "Grizzly Bears") == 2 && two.mine("hand", "Village Rites") == 1, "with two creatures it can be paid, but which one goes for the mana is your choice: " + two.pay(0).get("reason"));
        Play aim = play("PC-16 Giant Growth on Memnite, Altar, Grizzly Bears", board("p0hand=Giant Growth", "p0battlefield=Phyrexian Altar;Memnite;Grizzly Bears"), new Play("Giant Growth>Memnite"));
        check(noAuto(aim.pay(0), phyrexian) && option(aim.pay(0), "Phyrexian Altar") != null && aim.mine("battlefield", "Memnite") == 1 && aim.mine("battlefield", "Grizzly Bears") == 1, "PC-16: Auto sacrifices neither the target nor the other creature: " + aim.pay(0).get("reason"));
        // the same when the Altar's mana goes into another source's cost (Gruul Signet: "{1}, {T}: Add {R}{G}")
        // (its {C} can't pay the {G} itself: the Altar is clicked in the Signet's window, so the words differ)
        Play signet = play("the same through Ashnod's Altar and a Gruul Signet", board("p0hand=Giant Growth", "p0battlefield=Gruul Signet;Ashnod's Altar;Memnite;Grizzly Bears"), new Play("Giant Growth>Memnite"));
        check(noAuto(signet.pay(0), sac + "tap your sources by hand, Ashnod's Altar among them, and choose what goes.") && option(signet.pay(0), "Gruul Signet") != null && signet.mine("battlefield", "Memnite") == 1 && signet.mine("battlefield", "Grizzly Bears") == 1, "PC-16: nor for the {1} of a Signet: " + signet.pay(0).get("reason"));

        // Twiddle: "tap or untap target artifact, creature, or land". Its target sacrificed for the {U} is no target any more (608.2b)
        String treasure = "T:c_a_treasure_sac";
        Play own = play("Twiddle on your only Treasure", board("p0hand=Twiddle", "p0battlefield=" + treasure), new Play("Twiddle>Treasure"));
        check(!own.pays.isEmpty() && !auto(own.pay(0)) && ScriptPolicy.str(own.pay(0), "reason").equals("Only the spell's own target could pay this, so Auto leaves it alone. Tap it yourself if you want that."), "PC-16: Auto doesn't pay with the target: " + own.pay(0).get("reason"));
        check(option(own.pay(0), "Treasure") != null && own.mine("battlefield", "Treasure") == 1 && own.mine("hand", "Twiddle") == 1, "by hand you may; cancelled, both are still there");
        Play second = play("Twiddle on one of two Treasures", board("p0hand=Twiddle", "p0battlefield=" + treasure + ";" + treasure), new Play("Twiddle>Treasure"));
        check(auto(second.pay(0)) && second.mine("battlefield", "Treasure") == 1 && second.mine("graveyard", "Twiddle") == 1 && !second.told("no longer legal"), "with a second Treasure Auto pays with that one: " + second.kept);
        // Walking Ballista: "{4}: Put a +1/+1 counter on this creature." Sacrificed for the mana, it gets no counter
        String[] two4 = { "p0hand=", "p0battlefield=Ashnod's Altar;Forest;Forest;Walking Ballista|Counters:P1P1=1" };
        Play ballista = play("Walking Ballista's {4}, Ashnod's Altar, two Forests", board(two4), new Play("*Put a +1/+1 counter"));
        check(!ballista.pays.isEmpty() && !auto(ballista.pay(0)) && ballista.mine("battlefield", "Walking Ballista") == 1, "PC-16: Auto doesn't sacrifice the card whose ability you pay for: " + ballista.pay(0).get("reason"));
        Play fed = play("the same with a Grizzly Bears", board(two4[0], two4[1] + ";Grizzly Bears"), new Play("*Put a +1/+1 counter"));
        check(noAuto(fed.pay(0), ashnod) && option(fed.pay(0), "Ashnod's Altar") != null && fed.mine("battlefield", "Walking Ballista") == 1 && fed.mine("battlefield", "Grizzly Bears") == 1, "nor another creature: " + fed.pay(0).get("reason"));
        // Azorius Signet: "{1}, {T}: Add {W}{U}." Its {1}, paid in a window of its own when you tap the Signet by hand
        Play inside = play("Twiddle on your Treasure, a Signet tapped by hand", board("p0hand=Twiddle", "p0battlefield=Azorius Signet;" + treasure), new Play("Twiddle>Treasure", "Azorius Signet"));
        check(inside.pays.size() > 1 && ScriptPolicy.str(inside.pay(1), "prompt").contains("Azorius Signet") && !auto(inside.pay(1)) && ScriptPolicy.str(inside.pay(1), "reason").contains("own target"),
                "PC-16: nor does Auto in the Signet's own payment: " + inside.pay(1).get("reason"));
        check(inside.mine("battlefield", "Treasure") == 1, "the Treasure is still there");
        // the same window while an ABILITY is being paid for (its card never goes to the stack zone). Bonesplitter: "Equip {1}"; Memnite
        // gone, the Equip has no target left (608.2b)
        Play equip = play("Bonesplitter's Equip on Memnite, a Signet tapped by hand, Ashnod's Altar", board("p0hand=", "p0battlefield=Bonesplitter;Azorius Signet;Ashnod's Altar;Memnite"),
                new Play("*Equip>Memnite", "Azorius Signet"));
        check(equip.pays.size() > 1 && ScriptPolicy.str(equip.pay(1), "prompt").contains("Azorius Signet") && !auto(equip.pay(1)) && equip.mine("battlefield", "Memnite") == 1,
                "PC-16: nor when an ability is being paid for: " + equip.pay(1).get("reason"));
        // A3: "not enough mana" is only said when it is sure. Bonesplitter: "Equip {1}"; Ashnod's Altar: "Sacrifice a creature: Add {C}{C}."
        check(ScriptPolicy.str(equip.pay(1), "reason").equals(unsure), "A3: the Altar could pay it: " + equip.pay(1).get("reason"));
        // (Ornithopter, {0}: with nothing left that you could do you aren't asked again, and the test never saw how it ended; the same
        // for Shock below, where you were never asked at all)
        Back hand = back("A3 Bonesplitter's Equip on Memnite, only Ashnod's Altar, paid by hand", board("p0hand=Ornithopter", "p0battlefield=Bonesplitter;Ashnod's Altar;Memnite"),
                "Equip", "Memnite", "^Ashnod's Altar", "?Memnite", "?Yes", "?^OK");
        check(!hand.pays.isEmpty() && !auto(hand.pays.get(0)) && ScriptPolicy.str(hand.pays.get(0), "reason").equals(unsure), "A3: it doesn't say there isn't enough mana: " + hand.pays);
        check(hand.pays.size() == 1 && hand.zone("battlefield", "Memnite") == 0 && !hand.told("Cancelled"), "A3: and by hand it can be paid, with Memnite");
        Play red = play("A3 Shock with an Island and a Forest", board("p0hand=Shock;Ornithopter", "p0battlefield=Island;Forest"), new Play("Shock>Opponent"));
        check(!red.pays.isEmpty() && !auto(red.pay(0)) && ScriptPolicy.str(red.pay(0), "reason").startsWith("Not enough mana"), "A3: no source of {R}: " + red.pay(0).get("reason"));
        // Chromatic Star: "{1}, {T}, Sacrifice: Add one mana of any color" (the draw is a trigger of its own); Unknown Shores: "{T}: Add {C}"
        // or "{1}, {T}: Add one mana of any color". The Shores' {C} pays the Star's {1} and the Star makes the {U}. That is legal although
        // the Star is Twiddle's target (601.2g-h; Twiddle then has no legal target and doesn't resolve, 608.2b), so "not enough" is untrue
        Play star = play("A3 Twiddle on Chromatic Star, with Unknown Shores", board("p0hand=Twiddle;Ornithopter", "p0battlefield=Chromatic Star;Unknown Shores"), new Play("Twiddle>Chromatic Star"));
        String why = ScriptPolicy.str(star.pay(0), "reason");
        check(!star.pays.isEmpty() && !auto(star.pay(0)) && option(star.pay(0), "Chromatic Star") != null && !why.isEmpty() && !why.startsWith("Not enough mana"), "A3: by hand it can be paid, so it doesn't say there isn't enough mana: " + why);
        Play apart = play("A3 Twiddle on another card, with the Star and Unknown Shores", board("p0hand=Twiddle;Ornithopter", "p0battlefield=Chromatic Star;Unknown Shores;Grizzly Bears"), new Play("Twiddle>Grizzly Bears"));
        why = ScriptPolicy.str(apart.pay(0), "reason");
        check(!apart.pays.isEmpty() && (auto(apart.pay(0)) || !why.isEmpty() && !why.startsWith("Not enough mana")), "A3: with another target Auto pays it, or says that you may: " + why);
        Play spent = play("the same with the Star tapped", board("p0hand=Twiddle;Ornithopter", "p0battlefield=Chromatic Star|Tapped;Unknown Shores"), new Play("Twiddle>Chromatic Star"));
        check(!spent.pays.isEmpty() && !auto(spent.pay(0)) && ScriptPolicy.str(spent.pay(0), "reason").startsWith("Not enough mana"), "A3: a tapped Star makes nothing, so there isn't enough: " + spent.pay(0).get("reason"));
        // Chromatic Sphere looks the same, but "Draw a card" is part of its ability: it takes a card from the library, so it is no mana
        // ability (605.1a, SpellAbility.isManaAbility) and can't be used during a payment (601.2g). The Shores alone make {C}: not enough
        // is true. This check once expected the opposite, from a wrong reading of the Sphere: don't repair the code for it
        Play sphere = play("A3 Twiddle on Chromatic Sphere, with Unknown Shores", board("p0hand=Twiddle;Ornithopter", "p0battlefield=Chromatic Sphere;Unknown Shores"), new Play("Twiddle>Chromatic Sphere"));
        check(!sphere.pays.isEmpty() && !auto(sphere.pay(0)) && option(sphere.pay(0), "Chromatic Sphere") == null && ScriptPolicy.str(sphere.pay(0), "reason").startsWith("Not enough mana"), "A3: the Sphere is no mana ability, so there isn't enough: " + sphere.pay(0).get("reason"));
        // {6}{W}{W}; two Mystic Gates and two Plains make four mana at most (affordFilterLands): that is sure in the payment too. A card the
        // app knows you can't pay is still in the list ("affordable":false), and casting it opens this window. Ornithopter: so that you are asked at all
        Play gates = play("A3 Angel of Deliverance with two Mystic Gates and two Plains", board("p0hand=Angel of Deliverance;Ornithopter", "p0battlefield=Mystic Gate;Mystic Gate;Plains;Plains"), new Play("Angel of Deliverance"));
        JsonObject angel = gates.priorities.isEmpty() ? null : option(gates.priorities.get(0), "Cast Angel of Deliverance");
        // the page says this at the first click on the card, and only a second click opens the window (decide.js, "Click again to try anyway")
        check(angel != null && angel.has("affordable") && !angel.get("affordable").getAsBoolean() && "Not enough mana (needs 4 more)".equals(ScriptPolicy.str(angel, "reason")), "A3: eight mana, and four lands make four: the card says so: " + angel);
        check(!gates.pays.isEmpty() && !auto(gates.pay(0)) && ScriptPolicy.str(gates.pay(0), "reason").startsWith("Not enough mana"), "A3: four lands can't make eight mana: " + gates.pay(0).get("reason"));
        Play free = play("the same with a Forest", board("p0hand=", "p0battlefield=Bonesplitter;Azorius Signet;Ashnod's Altar;Memnite;Forest"), new Play("*Equip>Memnite", "Azorius Signet"));
        check(free.pays.size() > 1 && auto(free.pay(1)) && free.mine("battlefield", "Memnite") == 1 && free.untapped("Forest") == 0, "with a Forest Auto pays the Signet's {1} with that");
        // Village Rites: "As an additional cost to cast this spell, sacrifice a creature."
        Play rites = play("Village Rites with one creature, a Signet tapped by hand, Ashnod's Altar", board("p0hand=Village Rites", "p0battlefield=Dimir Signet;Ashnod's Altar;Memnite"),
                new Play("Village Rites", "Dimir Signet"));
        check(rites.pays.size() > 1 && ScriptPolicy.str(rites.pay(1), "prompt").contains("Dimir Signet") && !auto(rites.pay(1)) && rites.mine("battlefield", "Memnite") == 1 && rites.mine("hand", "Village Rites") == 1,
                "PC-15: nor the only creature the spell itself needs: " + rites.pay(1).get("reason"));
        Play spareOne = play("the same with two creatures", board("p0hand=Village Rites", "p0battlefield=Dimir Signet;Ashnod's Altar;Memnite;Memnite"), new Play("Village Rites", "Dimir Signet"));
        check(spareOne.pays.size() > 1 && noAuto(spareOne.pay(1), ashnod) && option(spareOne.pay(1), "Ashnod's Altar") != null && spareOne.mine("battlefield", "Memnite") == 2, "nor one of two, in the Signet's own window: " + spareOne.pay(1).get("reason"));
        Play last = play("PC-18 two Swamps and the only Treasure, Deadly Dispute", board("p0hand=Deadly Dispute", "p0battlefield=Swamp;Swamp;" + treasure), new Play("Deadly Dispute"));
        JsonObject t = option(last.pay(0), "Treasure");
        check(t != null && t.has("useless") && ScriptPolicy.str(t, "hint").contains("Deadly Dispute needs it"), "PC-18: the only Treasure is needed for the cost: " + t);
        check(last.mine("graveyard", "Deadly Dispute") == 1, "and the Swamps cast it");
        Play spare = play("a Treasure to spare", board("p0hand=Deadly Dispute", "p0battlefield=Swamp;" + treasure + ";" + treasure), new Play("Deadly Dispute"));
        t = option(spare.pay(0), "Treasure");
        check(t != null && !t.has("useless") && spare.mine("graveyard", "Deadly Dispute") == 1, "with two Treasures one may pay: " + t);

        BoardsQaTests.Bot opp = new BoardsQaTests.Bot(d -> null);
        StringBuilder log = new StringBuilder();
        ScriptPolicy seen = new ScriptPolicy(List.of()) {
            @Override
            public synchronized JsonObject onMessage(JsonObject m) {
                if (m.has("log")) for (JsonElement e : m.getAsJsonArray("log")) log.append(e.getAsString()).append('\n');
                return opp.onMessage(m);
            }
        };
        Play gen = play("PC-19 two Treasures and a Coral Merfolk, Mind Stone, Llanowar Elves in hand", board("p0hand=Mind Stone;Llanowar Elves;Giant Growth", "p0battlefield=Coral Merfolk;" + treasure + ";" + treasure), new Play("Mind Stone"), seen);
        System.out.println("  the opponent's log:\n" + log.toString().replaceAll("(?m)^", "      "));
        check(gen.mine("battlefield", "Mind Stone") == 1 && log.toString().contains("made {U}") && !log.toString().contains("made {W}") && !log.toString().contains("made {G}"),
                "PC-19: a Treasure's mana for a generic cost is a colour of what you have in play, and doesn't tell what is in your hand");
        int lines = 0;
        for (String l : log.toString().split("\n")) if (l.contains("{U}") || l.contains("Treasure") && l.startsWith("Mana")) lines++;
        check(lines == 2, "D135: one log line per Treasure: " + lines);
    }

    // ------------------------------------------------------------------ D116, A47

    static void colours() throws Exception {
        Play gen = play("D116 Mind Stone with two Cities of Brass by hand", board("p0hand=Mind Stone", "p0battlefield=City of Brass;City of Brass"), new Play("Mind Stone", "City of Brass", "City of Brass"));
        check(gen.colourAsks() == 0 && gen.mine("battlefield", "Mind Stone") == 1, "D116: no colour question for generic mana: " + gen.colourAsks());
        Play two = play("Lightning Helix with City of Brass", board("p0hand=Lightning Helix", "p0battlefield=City of Brass;City of Brass"), new Play("Lightning Helix>Opponent", "City of Brass", "City of Brass"));
        check(two.colourAsks() == 1 && two.mine("graveyard", "Lightning Helix") == 1, "a colour that matters is still asked ({R} or {W}, once): " + two.colourAsks());

        // the colour nobody asked about is in the log: it is the same whatever you hold
        String[] logs = new String[2];
        for (int i = 0; i < 2; i++) {
            StringBuilder log = new StringBuilder();
            ScriptPolicy opp = new BoardsQaTests.Bot(d -> null) {
                @Override
                public synchronized JsonObject onMessage(JsonObject m) {
                    if (m.has("log")) for (JsonElement e : m.getAsJsonArray("log")) if (e.getAsString().contains("made {")) log.append(e.getAsString()).append('\n');
                    return super.onMessage(m);
                }
            };
            play("Mind Stone by hand and by Auto, holding " + (i == 0 ? "blue" : "red") + " cards", board("p0hand=Mind Stone;Mind Stone;" + (i == 0 ? "Counterspell;Ponder" : "Shock;Lightning Bolt"),
                    "p0battlefield=City of Brass;City of Brass;City of Brass;City of Brass"), new Play("Mind Stone;Mind Stone", "City of Brass", "City of Brass"), opp);
            logs[i] = log.toString();
        }
        System.out.println("  the opponent's log: " + logs[0].replace("\n", " / ") + " and " + logs[1].replace("\n", " / "));
        check(logs[0].contains("made {") && logs[0].equals(logs[1]), "the colours made for generic mana don't depend on your hand");

        // a hybrid symbol none of whose colours is the main colour of the board
        Play hybrid = play("Burning-Tree Emissary by Auto from two Treasures, with a Savannah Lions in play", board("p0hand=Burning-Tree Emissary", "p0battlefield=Savannah Lions;T:c_a_treasure_sac;T:c_a_treasure_sac"), new Play("Burning-Tree Emissary"));
        check(auto(hybrid.pay(0)) && hybrid.mine("battlefield", "Burning-Tree Emissary") == 1, "Auto pays {R/G} from a Treasure whatever colour the board is");

        // A47: {G} from Secluded Courtyard (Elf spells only) and from a Forest float; Llanowar Elves takes the Courtyard's
        Play elf = play("A47 restricted and free {G} floating, Llanowar Elves then Giant Growth", board("p0hand=Llanowar Elves;Giant Growth", "p0battlefield=Forest;Secluded Courtyard;Grizzly Bears"),
                new Play("Tap Forest;Tap Secluded Courtyard>Elf;Llanowar Elves;Giant Growth>Grizzly Bears", "Use {G}", "Use {G}") {
                    @Override
                    public synchronized JsonObject onMessage(JsonObject m) {
                        if ("decision".equals(ScriptPolicy.str(m, "type")) && !BoardsQaTests.is(m, "priority") && !BoardsQaTests.is(m, "payMana")) {
                            int o = BoardsQaTests.opt(m, "Elf");
                            if (o < 0) o = BoardsQaTests.opt(m, "Green");
                            if (o >= 0) return BoardsQaTests.pick(m, o);
                        }
                        if (BoardsQaTests.is(m, "priority") && card == 1) {   // the Courtyard's second ability, for {G}
                            int o = BoardsQaTests.opt(m, "Spend this m");
                            if (o >= 0) { card++; return BoardsQaTests.pick(m, o); }
                        }
                        return super.onMessage(m);
                    }
                });
        check(elf.mine("battlefield", "Llanowar Elves") == 1 && elf.mine("graveyard", "Giant Growth") == 1, "A47: the mana that only pays Elf spells went first, so Giant Growth could be paid");
    }

    /** D116: a card paid for face down (foretell, morph) isn't given away by the colour nobody asked about. */
    static void hidden() throws Exception {
        String[][] pairs = { { "*Foretell", "Demon Bolt", "Mammoth Growth", "2" }, { "*Morph (face down", "Snapping Thragg", "Treespring Lorian", "3" } };
        for (String[] p : pairs) for (boolean byHand : new boolean[] { true, false }) {
            int lands = Integer.parseInt(p[3]);
            String cities = BoardsQaTests.many("City of Brass", lands);
            String[] logs = new String[2];
            for (int i = 0; i < 2; i++) {
                StringBuilder log = new StringBuilder();
                ScriptPolicy opp = new BoardsQaTests.Bot(d -> null) {
                    @Override
                    public synchronized JsonObject onMessage(JsonObject m) {
                        if (m.has("log")) for (JsonElement e : m.getAsJsonArray("log")) if (e.getAsString().contains("made {")) log.append(e.getAsString()).append('\n');
                        return super.onMessage(m);
                    }
                };
                Play you = play(p[0].substring(1) + " " + p[1 + i] + (byHand ? " by hand" : " by Auto"), board("p0hand=" + p[1 + i], "p0battlefield=" + cities),
                        new Play(p[0], byHand ? cities.split(";") : new String[0]), opp);
                check(!you.pays.isEmpty() && you.colourAsks() == 0 && you.untapped("City of Brass") == 0 && you.mine("hand", p[1 + i]) == 0, p[1 + i] + " was paid for, no colour asked");
                logs[i] = log.toString();
            }
            System.out.println("  the opponent's log: " + logs[0].replace("\n", " / ") + " and " + logs[1].replace("\n", " / "));
            check(logs[0].contains("made {") && logs[0].equals(logs[1]), "the same colours for a red and a green card: the log doesn't tell which it is");
        }
    }

    // ------------------------------------------------------------------ PC-10d, A88

    static void auras() throws Exception {
        String wild = "Forest|Id:500;Wild Growth|AttachedTo:500";
        Play g = play("PC-10d Wild Growth and a second Forest, Sakura-Tribe Elder", board("p0hand=Sakura-Tribe Elder", "p0battlefield=" + wild + ";Forest"), new Play("Sakura-Tribe Elder"));
        check(g.pay(0).has("plannedTaps") && g.pay(0).getAsJsonArray("plannedTaps").size() == 1, "PC-10d: Auto plans one land: " + g.pay(0).get("plannedTaps"));
        check(g.mine("battlefield", "Sakura-Tribe Elder") == 1 && g.untapped("Forest") == 1, "PC-10d: and leaves the other Forest untapped: " + g.untapped("Forest"));
        Play all = play("Wild Growth and a second Forest, both needed", board("p0hand=Trained Armodon", "p0battlefield=" + wild + ";Forest"), new Play("Trained Armodon"));
        check(all.mine("battlefield", "Trained Armodon") == 1 && all.untapped("Forest") == 0, "both lands are tapped when both are needed");

        Play sprawl = play("A88 Forest with a blue Utopia Sprawl, Ponder by hand", board("p0hand=Ponder", "p0battlefield=Forest|Id:500;Utopia Sprawl|AttachedTo:500|ChosenColor:blue"), new Play("Ponder", "Forest"));
        JsonObject forest = option(sprawl.pay(0), "Forest");
        check(forest != null && !forest.has("useless"), "A88: the Forest can be clicked for {U}: " + forest);
        check(sprawl.pays.size() == 1 && sprawl.mine("graveyard", "Ponder") == 1, "A88: one click pays Ponder: " + sprawl.pays.size());
        Play not = play("the same land without the Aura", board("p0hand=Ponder", "p0battlefield=Forest;Island"), new Play("Ponder", "Cancel"));
        forest = option(not.pay(0), "Forest");
        check(forest != null && forest.has("useless"), "a plain Forest still can't pay {U}: " + forest);
    }

    // ------------------------------------------------------------------ D2, B72, B19

    static void cancel() throws Exception {
        Play elves = play("D2 Elves of Deep Shadow tapped for Mind Stone, then Cancel", board("p0hand=Mind Stone", "p0battlefield=Elves of Deep Shadow;Swamp"), new Play("Mind Stone", "Elves of Deep Shadow", "Cancel"));
        String warn = ScriptPolicy.str(option(elves.pay(1), "Cancel"), "warning");
        check(warn.isEmpty() && elves.pay(1).has("cancelTakesAllBack"), "D2: Cancel gives everything back, so it warns of nothing: " + warn);
        check(elves.life() == 20 && elves.untapped("Elves of Deep Shadow") == 1 && !elves.told("Cancelled, but"), "D2: the creature is untapped and the damage gone: life " + elves.life());
        Back neonate = back("B72 Insolent Neonate, discard, then No to the sacrifice", board("p0hand=Mountain;Shock", "p0battlefield=Insolent Neonate;Forest"), "Insolent Neonate", "Mountain", "No");
        check(neonate.zone("hand", "Mountain") == 1 && neonate.zone("battlefield", "Insolent Neonate") == 1, "B72: a cancelled activation gives the discarded card and the creature back");
        Play clean = play("a Swamp tapped, then Cancel", board("p0hand=Mind Stone", "p0battlefield=Swamp;Swamp"), new Play("Mind Stone", "Swamp", "Cancel"));
        check(!clean.told("Cancelled, but") && clean.untapped("Swamp") == 2, "a Cancel that gives everything back says nothing");
    }

    // ------------------------------------------------------------------ A106

    static void helpers() throws Exception {
        String grave = "p0graveyard=" + BoardsQaTests.many("Memnite", 8);
        Play cruise = play("A106 Treasure Cruise with three Islands and eight cards to delve", board("p0hand=Treasure Cruise", grave, "p0battlefield=Island;Island;Island"), new Play("Treasure Cruise"));
        check(cruise.others.toString().contains("You need at least 5"), "A106: delve says how many are needed");
        Play rich = play("Treasure Cruise with eight Islands", board("p0hand=Treasure Cruise", grave, "p0battlefield=" + BoardsQaTests.many("Island", 8)), new Play("Treasure Cruise"));
        check(rich.others.toString().contains("none is fine") && !rich.others.toString().contains("at least"), "with enough lands none is fine");
        Play stoke = play("Stoke the Flames with one Mountain and four creatures", board("p0hand=Stoke the Flames", "p0battlefield=Mountain;Grizzly Bears;Grizzly Bears;Hill Giant;Hill Giant"), new Play("Stoke the Flames>Opponent"));
        check(stoke.others.toString().contains("You need at least 3 with"), "A106: convoke says how many are needed");
    }

    // ------------------------------------------------------------------ E-8: backing out of a land that hurts you

    /**
     * Follows a list of labels, one per question: "a&b" = the option whose label contains both, "^x" = it starts with x, "?x" = only if it is offered,
     * "Z" = Undo. A label that isn't there ends the game (missed). Afterwards passes until the stack is empty.
     */
    private static class Back extends BoardsQaTests.Bot {
        final List<String> steps;
        final List<String> seen = new ArrayList<>();
        String missed;
        JsonObject end, quiet;
        final List<JsonObject> pays = new ArrayList<>();
        boolean started;

        /** How often a colour was asked for mana. */
        long colourAsks() { return seen.stream().filter(s -> s.contains("Mana to Produce")).count(); }

        Back(String... steps) { super(d -> null); this.steps = new ArrayList<>(List.of(steps)); smartStops = true; }

        @Override
        public synchronized JsonObject onMessage(JsonObject m) {
            if (steps.isEmpty()) quiet = quiet(m, quiet);
            started |= "decision".equals(ScriptPolicy.str(m, "type")) && BoardsQaTests.is(m, "priority");   // after the coin toss and the opening hand
            if ("decision".equals(ScriptPolicy.str(m, "type")) && end == null && started) seen.add(ScriptPolicy.str(m, "kind") + " \"" + ScriptPolicy.str(m, "prompt").replace("\n", " / ") + "\" "
                    + (m.has("stop") ? "stop \"" + ScriptPolicy.str(m, "stop") + "\" " : "") + labels(m) + " life " + life(m) + (m.has("undo") ? " undo " + m.get("undo") : ""));
            if ("decision".equals(ScriptPolicy.str(m, "type")) && BoardsQaTests.is(m, "payMana")) pays.add(m);
            JsonObject own = "decision".equals(ScriptPolicy.str(m, "type")) && started ? smart(next(m), true) : null;
            JsonObject other = super.onMessage(m);
            return own != null ? own : other;
        }

        private JsonObject next(JsonObject d) {
            while (!steps.isEmpty()) {
                String s = steps.remove(0);
                if (s.equals("Z")) {
                    if (!d.has("undo") || !d.getAsJsonObject("undo").get("can").getAsBoolean()) { missed = "Z"; end = d; return BoardsQaTests.concede(); }
                    JsonObject r = new JsonObject();
                    r.addProperty("seq", d.get("seq").getAsInt());
                    r.addProperty("undo", true);
                    return r;
                }
                boolean maybe = s.startsWith("?");
                String[] parts = (maybe ? s.substring(1) : s).toLowerCase().split("&");
                for (JsonElement e : d.getAsJsonArray("options")) {
                    String l = ScriptPolicy.str(e.getAsJsonObject(), "label").toLowerCase();
                    boolean all = true;
                    for (String p : parts) all &= p.startsWith("^") ? l.startsWith(p.substring(1)) : l.contains(p);
                    if (all) return BoardsQaTests.pick(d, e.getAsJsonObject().get("id").getAsInt());
                }
                if (!maybe) { missed = s; end = d; return BoardsQaTests.concede(); }
            }
            if (!BoardsQaTests.is(d, "priority")) return null;
            if (BoardsQaTests.turn(d) > 1) return BoardsQaTests.concede();
            if (!BoardsQaTests.stackEmpty(d) && end == null) return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Pass"));
            if (end == null) end = d;
            return BoardsQaTests.concede();
        }

        private static String labels(JsonObject d) {
            StringBuilder b = new StringBuilder("[");
            for (JsonElement e : d.getAsJsonArray("options")) b.append(ScriptPolicy.str(e.getAsJsonObject(), "label")).append(" | ");
            return b.append(']').toString();
        }

        private static String life(JsonObject d) { return "" + BoardsQaTests.player(d.getAsJsonObject("state"), "You").get("life"); }

        int life() { return end == null ? -999 : BoardsQaTests.player(end.getAsJsonObject("state"), "You").get("life").getAsInt(); }
        int zone(String zone, String name) { return end == null ? -1 : BoardsQaTests.count(end.getAsJsonObject("state"), "You", zone, name); }

        boolean tapped(String name) {
            for (JsonElement e : BoardsQaTests.player(end.getAsJsonObject("state"), "You").getAsJsonArray("battlefield")) {
                JsonObject c = e.getAsJsonObject();
                if (name.equals(ScriptPolicy.str(c, "name")) && c.has("tapped") && c.get("tapped").getAsBoolean()) return true;
            }
            return false;
        }

        /** Nothing left of it: the land untapped, that life, no floating mana, nothing on the stack, no word about it. */
        void allBack(String land, int life) {
            check(end != null && missed == null, title + ": every step was offered (missing: " + missed + ")");
            if (end == null) return;
            var pool = LiveTests.manaPool(end.getAsJsonObject("state"), "You");
            check(!tapped(land) && life() == life && pool.isEmpty() && BoardsQaTests.stackEmpty(end) && !told("Cancelled, but"),
                    title + ": all of it is taken back: tapped " + tapped(land) + ", life " + life() + ", mana " + pool + ", " + kept);
        }
        String title;
    }

    private static Back back(String title, List<String> board, String... steps) throws Exception { return back(title, board, null, steps); }

    /** opp null: an AI opponent, as in the report. */
    private static Back back(String title, List<String> board, ScriptPolicy opp, String... steps) throws Exception {
        Back you = new Back(steps);
        you.title = title;
        List<LiveGame.Seat> seats = List.of(new LiveGame.Seat("You", "mono-green.dck", LiveTests.connect(you)),
                new LiveGame.Seat("Opponent", "mono-red.dck", opp == null ? null : LiveTests.connect(opp)));
        LiveGame.play(LiveTests.decksDir(), seats, 7, board, forge.game.GameType.Constructed, 1, 40, Shortcuts.Options.OFF, AiStyles.Setup.NONE, null);
        Thread.sleep(150);
        if (you.end == null) you.end = you.quiet;
        System.out.println("  " + title + ": missed " + you.missed);
        for (String s : you.seen) System.out.println("      " + (s.length() > 420 ? s.substring(0, 420) : s));
        for (JsonObject m : you.kept) if (m.has("text")) System.out.println("      said: " + m.get("text"));
        check(you.end != null && you.missed == null && you.steps.stream().allMatch(s -> s.startsWith("?")), title + ": every step was offered (missing: " + you.missed + ", left " + you.steps + ")");
        return you;
    }

    /**
     * E-8 trial: conceding while a cast is open cancels it; that Cancel took the game back to before the concession, and it went on to
     * turn 18 with the player who had left as the winner.
     */
    static void leave() throws Exception {
        String[] b = { "p0hand=Lightning Bolt;Burning-Tree Emissary", "p0battlefield=Karplusan Forest;Forest;Mountain" };
        String[][] cases = {
            // where, the seats, the steps before the concession. With four, the others play on until one is left (800.4a: only the
            // player who left is out; 104.2a: the last one in the game wins), so that game needs more than the one turn
            {"at the target", "2", "Cast Lightning Bolt"},
            {"in a payment, nothing tapped", "2", "Cast Burning-Tree Emissary"},
            {"in a payment, a pain land tapped", "2", "Cast Burning-Tree Emissary", "Karplusan Forest", "?{R} or {G}", "red"},
            {"in a payment with four players", "4", "Cast Burning-Tree Emissary", "Karplusan Forest", "?{R} or {G}", "red"},
        };
        for (String[] c : cases) {
            Back you = new Back(java.util.Arrays.copyOfRange(c, 2, c.length)) {
                @Override
                public synchronized JsonObject onMessage(JsonObject m) {
                    boolean decision = "decision".equals(ScriptPolicy.str(m, "type"));
                    if (decision && started && steps.isEmpty() && !BoardsQaTests.is(m, "priority")) {
                        end = m;
                        missed = "left at " + ScriptPolicy.str(m, "kind");
                        return BoardsQaTests.concede();
                    }
                    if (decision && end != null) missed += ", asked again";
                    return super.onMessage(m);
                }
            };
            List<LiveGame.Seat> seats = new ArrayList<>(List.of(new LiveGame.Seat("You", "mono-green.dck", LiveTests.connect(you))));
            List<String> board = board(b);
            for (int i = 1; i < Integer.parseInt(c[1]); i++) {
                seats.add(new LiveGame.Seat("Opponent " + i, "mono-red.dck", null));
                if (i > 1) board.addAll(List.of("p" + i + "life=20", "p" + i + "hand=", "p" + i + "battlefield=Plains", "p" + i + "library=Plains;Plains"));
            }
            JsonObject r = LiveGame.play(LiveTests.decksDir(), seats, 7, board, forge.game.GameType.Constructed, c[1].equals("2") ? 1 : 60, 60, Shortcuts.Options.OFF, AiStyles.Setup.NONE, null);
            System.out.println("  conceding " + c[0] + ": " + you.missed + ", winner " + r.get("winner") + ", turns " + r.get("turns"));
            check(you.missed != null && you.missed.startsWith("left at") && !you.missed.contains("again"), "conceding " + c[0] + ": you left there and nothing more was asked: " + you.missed);
            check(!"You".equals(ScriptPolicy.str(r, "winner")) && !ScriptPolicy.str(r, "winner").isEmpty(), "conceding " + c[0] + ": somebody else won: " + r.get("winner"));
            if (c[1].equals("2")) check(r.get("turns").getAsInt() == 1, "conceding " + c[0] + ": the game ended on that turn: " + r.get("turns"));
        }
    }

    /** Review 1: a source that costs mana asks its colour once, before anything is tapped. */
    static void filter() throws Exception {
        for (String src : new String[] { "Unknown Shores", "Prophetic Prism" }) {
            String[] b = { "p0hand=Burning-Tree Emissary;Shock", "p0battlefield=" + src + ";Forest;Plains" };
            Back one = back(src + " for {R}, its {1} from a Plains", board(b), "Cast Burning-Tree Emissary", src, "?any color", "red", "Plains", "Forest");
            check(one.colourAsks() == 1 && one.zone("battlefield", "Burning-Tree Emissary") == 1, src + ": the colour is asked once: " + one.colourAsks());
            Back alone = back(src + " at priority, its {1} from a Plains", board(b), "Tap for mana: " + src + "&any color", "red", "Plains", "Z");
            alone.allBack(src, 20);
            check(alone.colourAsks() == 1 && !alone.tapped("Plains"), src + " at priority: the colour is asked once: " + alone.colourAsks());
            back(src + ", Cancel at the colour", board(b), "Cast Burning-Tree Emissary", src, "?any color", "Cancel", "Cancel").allBack(src, 20);
        }
    }

    /** Review 2: backing out of an enchanted land's colour leaves the mana that was floating already alone. */
    static void auraBack() throws Exception {
        String[] b = { "p0hand=Nivix Cyclops", "p0battlefield=City of Brass|Id:500;Wild Growth|AttachedTo:500;Forest;Island;Mountain" };
        Back back = back("{G} floating, City of Brass with Wild Growth, Cancel at the colour", board(b), "Tap for mana: Forest", "Cast Nivix Cyclops", "City of Brass", "Cancel", "Cancel");
        check(back.colourAsks() == 1 && back.pays.size() == 2, "the colour was asked and the payment came back: " + back.pays.size());
        for (JsonObject p : back.pays) check(ScriptPolicy.str(p, "prompt").contains("{1}{U}{R}"), "nothing was paid by the click that was taken back: " + ScriptPolicy.str(p, "prompt"));
        Back taps = back("the same, the City really tapped", board(b), "Tap for mana: Forest", "Cast Nivix Cyclops", "City of Brass", "blue", "Mountain");
        check(taps.zone("battlefield", "Nivix Cyclops") == 1, "tapped, the Aura's {G} pays the {1}");
    }

    /** Review 3: Cancel at a source's own cost promises only what it does; cancelling the cast gives the rest back. */
    static void inner() throws Exception {
        Back b = back("School of the Unseen's {2}, a Treasure spent on it, Cancel, then Cancel the cast", board("p0hand=Burning-Tree Emissary", "p0battlefield=School of the Unseen;Forest;Plains;T:c_a_treasure_sac"),
                "Cast Burning-Tree Emissary", "School of the Unseen", "?any color", "red", "Treasure", "Yes", "Cancel", "Cancel");   // Yes: "Sacrifice Treasure Token?", its cost
        check(b.pays.size() == 4, "the cast's payment, the School's twice, the cast's again: " + b.pays.size());
        check(b.pays.get(0).has("cancelTakesAllBack") && b.pays.get(3).has("cancelTakesAllBack"), "Cancel at the cast's own payment takes all back");
        check(!b.pays.get(1).has("cancelTakesAllBack") && !b.pays.get(2).has("cancelTakesAllBack"), "Cancel at the School's {2} doesn't promise that");
        String w = ScriptPolicy.str(option(b.pays.get(2), "Cancel"), "warning");
        check(w.contains("Treasure") && w.contains("Cancelling the whole cast gives it back"), "it says the Treasure stays spent, and how it comes back: " + w);
        b.allBack("School of the Unseen", 20);
        check(b.zone("battlefield", "Treasure") == 1, "and cancelling the cast gives the Treasure back");
    }

    /** The steps, with Yes to the question about the life after the colour when the land asks one. */
    private static String[] red(boolean asks, String... steps) {
        List<String> l = new ArrayList<>(List.of(steps));
        if (asks) l.add(l.indexOf("red") + 1, "Yes");
        return l.toArray(new String[0]);
    }

    static void back() throws Exception {
        for (String land : new String[] { "City of Brass", "Mana Confluence", "Karplusan Forest" }) {
            String tap = "Tap for mana: " + land + (land.startsWith("Karp") ? "&{R} or {G}" : ""), two = "?{R} or {G}";
            // Mana Confluence: "{T}, Pay 1 life: Add one mana of any color." Life that is a cost is asked about, after the colour;
            // City of Brass and Karplusan Forest deal damage instead, which is no cost and no question
            boolean asks = land.equals("Mana Confluence");
            String[] b = { "p0hand=Burning-Tree Emissary;Shock", "p0battlefield=" + land + ";Forest" }, one = { b[0], b[1], "p0life=1" };
            // 1: the colour question comes before the tap, with a Cancel
            back(land + " at priority, Cancel at the colour", board(b), tap, "Cancel").allBack(land, 20);
            Back in = back(land + " in a payment, Cancel at the colour, then the Forest and Cancel", board(b), "Cast Burning-Tree Emissary", land, two, "Cancel", "^Forest", "Cancel");   // (^: not Karplusan Forest)
            in.allBack(land, 20);
            check(in.zone("hand", "Burning-Tree Emissary") == 1, land + ": the spell is back in hand");
            // 2: tapped for a payment, then Cancel; at 1 life too
            back(land + " tapped in a payment, Cancel", board(b), red(asks, "Cast Burning-Tree Emissary", land, two, "red", "Cancel")).allBack(land, 20);
            if (asks) back(land + ", No to the life, Cancel", board(b), "Cast Burning-Tree Emissary", land, "red", "No", "Cancel").allBack(land, 20);
            back(land + " tapped in a payment at 1 life, Cancel", board(one), red(asks, "Cast Burning-Tree Emissary", land, two, "red", "Cancel")).allBack(land, 1);
            // 3: tapped on its own, then Z
            back(land + " tapped at priority, Z", board(b), red(asks, tap, "red", "Z")).allBack(land, 20);
            // and it still does what it says when it isn't taken back
            Back paid = back(land + " and the Forest pay for it", board(b), red(asks, "Cast Burning-Tree Emissary", land, two, "red", "Forest"));
            check(paid.missed == null && paid.life() == 19 && paid.zone("battlefield", "Burning-Tree Emissary") == 1 && paid.tapped(land), land + ": paid for, it costs 1 life: " + paid.life());
        }
        // untapped by itself mid-payment: its trigger goes with it
        Back city = back("City of Brass untapped in the payment, two Plains pay", board("p0hand=Mind Stone;Shock", "p0battlefield=City of Brass;Plains;Plains"),
                "Cast Mind Stone", "City of Brass", "Untap City of Brass", "Plains", "Plains");
        check(city.missed == null && city.life() == 20 && !city.tapped("City of Brass") && city.zone("battlefield", "Mind Stone") == 1, "City of Brass untapped mid-payment deals no damage: " + city.life());
        // a human opponent is told the colour: no secret, Z still works
        back("City of Brass at priority against another player, Z", board("p0hand=Burning-Tree Emissary;Shock", "p0battlefield=City of Brass;Forest"), new BoardsQaTests.Bot(d -> null),
                "Tap for mana: City of Brass", "red", "Z").allBack("City of Brass", 20);
        // a Treasure comes back too
        Back gold = back("a Treasure in a payment, Cancel", board("p0hand=Burning-Tree Emissary", "p0battlefield=Forest;T:c_a_treasure_sac"), "Cast Burning-Tree Emissary", "Treasure", "red", "Yes", "Cancel");   // Yes: the sacrifice, its cost
        gold.allBack("Forest", 20);
        check(gold.zone("battlefield", "Treasure") == 1, "the Treasure is back: " + gold.end.getAsJsonObject("state").get("players"));
        // Chromatic Sphere: "{1}, {T}, Sacrifice this artifact: Add one mana of any color. Draw a card." It draws, so it is no mana ability
        // in this engine (605.1a as SpellAbility.isManaAbility has it): it uses the stack and isn't offered for a payment
        Back sphere = back("Chromatic Sphere beside two Forests", board("p0hand=Burning-Tree Emissary", "p0battlefield=Chromatic Sphere;Forest;Forest"), "Cast Burning-Tree Emissary", "^Forest", "Cancel");
        check(!sphere.pays.isEmpty() && option(sphere.pays.get(0), "Chromatic Sphere") == null && option(sphere.pays.get(0), "Forest") != null, "the Sphere isn't offered in the payment");
        sphere.allBack("Forest", 20);
        check(sphere.zone("battlefield", "Chromatic Sphere") == 1 && sphere.zone("hand", "Island") == 0, "the Sphere is still there and nothing was drawn");
        // What a payment does offer and can't be taken back: mana abilities that roll, reveal or scry (605.1a excludes only targets, loyalty
        // and cards moved to or from a library): Vexing Puzzlebox, Metalworker, Under-Construction Skyscraper. Each empties the undo history
        // (random draws, "Information revealed", "Scry"), so Cancel never lets you try again after you saw the result (733.1), and says so.
        // Vexing Puzzlebox: "{T}: Add one mana of any color. Roll a d20."
        Back roll = back("Vexing Puzzlebox tapped in a payment, Cancel", board("p0hand=Mind Stone", "p0battlefield=Vexing Puzzlebox;Forest"), "Cast Mind Stone", "Vexing Puzzlebox", "Cancel");
        check(roll.pays.size() == 2 && roll.pays.get(0).has("cancelTakesAllBack") && !roll.pays.get(1).has("cancelTakesAllBack"), "after the roll Cancel no longer promises to take all back");
        check(roll.told("Cancelled, but Vexing Puzzlebox is still tapped. It can't be taken back: Something random happened (shuffle, coin flip, die roll)."), "what stayed and why is said: " + roll.kept);
        check(roll.tapped("Vexing Puzzlebox") && !roll.tapped("Forest") && roll.zone("hand", "Mind Stone") == 1, "the die roll stays, the spell is back in hand");
        // More than one thing since the last question: the last one shown is the reason. "roll": what is left after a die was told; "scry": as
        // Forge marks a look at your library; "shuffle": random numbers and nothing shown
        String random = "Something random happened (shuffle, coin flip, die roll)", hidden = "You saw hidden cards since then";
        String[][] rows = { { "roll", random }, { "shuffle", random }, { "scry", hidden }, { "shuffle,scry", hidden }, { "roll,scry", hidden }, { "scry,roll", random } };
        RowsViewTests.board(false, (g, you, bob) -> {
            UndoSupport undo = (UndoSupport) AutoPay.field(you.getController(), "undo");
            for (String[] r : rows) {
                undo.checkpoint();
                for (String what : r[0].split(",")) {
                    if (!what.equals("scry")) forge.util.MyRandom.getRandom().nextInt(20);
                    if (!what.equals("shuffle")) UndoSupport.barrier(g, what.equals("roll") ? UndoSupport.RANDOM_RESULT : "Scry");
                }
                undo.checkpoint();
                check(!undo.canUndo() && undo.whyNot().equals(r[1]), "after " + r[0] + ": " + undo.whyNot());
            }
        });
    }
}
