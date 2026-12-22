package mtgar.bridge;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import mtgar.bridge.BoardsQaTests.Bot;
import mtgar.bridge.HuntStopsTests.Seat;

/** 0.3.3 checklist rows: stops. Each entry of TESTS: name, "always" or "named" (runs only when named). */
final class RowsStopsTests {
    private RowsStopsTests() {}

    static final String[][] TESTS = {
        {"rowsSacrificeYou", "always"}, {"rowsItems", "always"}, {"rowsSmall", "always"}, {"rowsQuiet", "always"}, {"rowsOwnItems", "always"}, {"rowsCanPay", "always"},
        {"rowsCombat", "always"}, {"rowsLethal", "always"}, {"rowsExiled", "always"}, {"rowsOutletTeam", "always"},
        {"rowsXZero", "always"}, {"rowsLivingDeath", "always"}, {"rowsLethalSure", "always"}, {"rowsAllyCreatures", "always"}, {"rowsMaySacrifice", "always"}, {"rowsNamesAnswer", "always"},
    };

    static void run(String name) throws Exception {
        switch (name) {
            case "rowsSacrificeYou" -> sacrificeYou();
            case "rowsItems" -> items();
            case "rowsSmall" -> small();
            case "rowsQuiet" -> quiet();
            case "rowsOwnItems" -> ownItems();
            case "rowsCanPay" -> canPay();
            case "rowsCombat" -> combat();
            case "rowsLethal" -> lethals();
            case "rowsExiled" -> exiled();
            case "rowsOutletTeam" -> outletAndTeam();
            case "rowsXZero" -> xZero();
            case "rowsLivingDeath" -> livingDeath();
            case "rowsLethalSure" -> lethalSure();
            case "rowsAllyCreatures" -> allyCreatures();
            case "rowsMaySacrifice" -> maySacrifice();
            case "rowsNamesAnswer" -> namesAnswer();
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }

    // ------------------------------------------------------------------ harness

    private static final List<String> BAD = new ArrayList<>();   // every board of a test runs; the misses are told together

    private static void expect(boolean ok, String what) {
        if (!ok) { BAD.add(what); System.out.println("  MISS: " + what); }
    }

    private static void done() {
        List<String> bad = new ArrayList<>(BAD);
        BAD.clear();
        LiveTests.check(bad.isEmpty(), "all boards as expected; missed: " + String.join(" || ", bad));
    }

    /** Boards start on turn 2, the opponent's (p1) main phase, unless a line says otherwise. */
    private static List<String> board(int players, String... lines) {
        List<String> b = new ArrayList<>(List.of("turn=2", "activeplayer=p1", "activephase=MAIN1", "removesummoningsickness=true"));
        for (int i = 0; i < players; i++) {
            b.add("p" + i + "life=30");
            b.add("p" + i + "hand=");
            b.add("p" + i + "library=" + BoardsQaTests.many(i == 0 ? "Island" : "Mountain", 10));
            b.add("p" + i + "battlefield=" + (i == 0 ? "Island" : "Mountain"));
        }
        for (String l : lines) { String k = l.substring(0, l.indexOf('=') + 1); b.removeIf(x -> x.startsWith(k)); b.add(l); }
        return b;
    }

    private static JsonObject go(List<String> board, Formats.Spec spec, forge.game.GameType type, int turns, ScriptPolicy... seats) throws Exception {
        String[] names = seats.length == 2 ? new String[] { "You", "Opponent" } : new String[] { "You", "Ally", "Rival1", "Rival2" };
        List<LiveGame.Seat> ss = new ArrayList<>();
        for (int i = 0; i < seats.length; i++) {
            String file = type == forge.game.GameType.Commander ? (i == 0 ? LiveTests.MUTANT_MENACE : LiveTests.FANTASTIC_FOUR) : i % 2 == 0 ? "mono-green.dck" : "mono-red.dck";
            ss.add(new LiveGame.Seat(names[i], file, LiveTests.connect(seats[i])));
        }
        JsonObject r = LiveGame.play(LiveTests.decksDir(), ss, 7, board, type, turns, 60, Shortcuts.Options.OFF, AiStyles.Setup.NONE, spec);
        Thread.sleep(150);
        if (!"null".equals(String.valueOf(r.get("timedOut"))) && r.get("timedOut").getAsBoolean()) expect(false, "a game ran into its time limit: " + board);
        return r;
    }

    /** You against one opponent who casts these cards ("Card>Target") and attacks with everything named in `attackers`. */
    private static Seat duel(String title, int turns, Seat you, Function<JsonObject, JsonObject> opp, String... lines) throws Exception {
        go(board(2, lines), null, forge.game.GameType.Constructed, turns, you, bot(opp));
        you.show(title);
        return you;
    }

    private static Seat seat() { return seat("{}", d -> null); }
    private static Seat seat(String extra, Function<JsonObject, JsonObject> brain) { return new Seat(extra, safe(brain)); }
    private static Bot bot(Function<JsonObject, JsonObject> brain) { return new Bot(safe(brain)); }

    /** A brain that throws would leave the game waiting for ever (and the test queue with it): it concedes instead. */
    private static Function<JsonObject, JsonObject> safe(Function<JsonObject, JsonObject> brain) {
        return d -> {
            try {
                return brain.apply(d);
            } catch (RuntimeException e) {
                expect(false, "a bot failed at " + ScriptPolicy.str(d, "kind") + " \"" + ScriptPolicy.str(d, "prompt") + "\": " + e);
                return BoardsQaTests.concede();
            }
        };
    }

    /** Attacks with every creature whose option contains one of these texts; else the cards are cast in order. */
    private static Function<JsonObject, JsonObject> attacks(String[] who, String... cards) {
        Function<JsonObject, JsonObject> cast = HuntStopsTests.casts(cards);
        return d -> BoardsQaTests.is(d, "attack") ? all(d, who) : cast.apply(d);
    }

    /** The options containing one of these texts, all of them. */
    private static JsonObject all(JsonObject d, String... texts) {
        List<Integer> ids = new ArrayList<>();
        for (JsonElement e : d.getAsJsonArray("options"))
            for (String t : texts) if (ScriptPolicy.str(e.getAsJsonObject(), "label").contains(t)) { ids.add(e.getAsJsonObject().get("id").getAsInt()); break; }
        return BoardsQaTests.pick(d, ids.stream().mapToInt(Integer::intValue).toArray());
    }

    // ------------------------------------------------------------------ A79

    /** An effect that makes ONE player sacrifice or lose life stops you when that player is you, and only then. */
    static void sacrificeYou() throws Exception {
        String[] you = { "p0hand=Lightning Bolt", "p0battlefield=Mountain;Mountain;Grizzly Bears;Grizzly Bears" };
        Seat crusher = duel("Ulamog's Crusher attacks you", 2, seat(), attacks(new String[] { "Ulamog's Crusher" }), you[0], you[1], "p1battlefield=Ulamog's Crusher;Mountain");
        Seat nefarox = duel("Nefarox attacks you alone", 2, seat(), attacks(new String[] { "Nefarox" }), you[0], you[1], "p1battlefield=Nefarox, Overlord of Grixis;Swamp");
        Seat bare = duel("Nefarox attacks you, you have no creature", 2, seat(), attacks(new String[] { "Nefarox" }), you[0], "p0battlefield=Mountain;Mountain", "p1battlefield=Nefarox, Overlord of Grixis;Swamp");
        Seat pox = duel("Pox", 2, seat(), HuntStopsTests.casts("Pox"), you[0], you[1], "p1hand=Pox", "p1battlefield=Swamp;Swamp;Swamp");
        Seat drain = duel("Agate-Blade Assassin attacks you at 1 life", 2, seat(), attacks(new String[] { "Agate-Blade Assassin" }), you[0], you[1], "p0life=1", "p1battlefield=Agate-Blade Assassin;Swamp");
        // the quiet side: Braids on the opponent's own upkeep; annihilator aimed at somebody else
        Seat braids = duel("Braids on the opponent's own upkeep", 2, seat(), d -> null, "turn=1", "activeplayer=p0", "activephase=END_OF_TURN", you[0], you[1],
                "p1battlefield=Braids, Cabal Minion;Swamp;Swamp");
        // Braids, Arisen Nightmare: you MAY sacrifice, else you lose 2 life
        Seat may = duel("Braids, Arisen Nightmare at the opponent's end step", 2, seat(), d -> null, you[0], you[1], "p1battlefield=Braids, Arisen Nightmare;Memnite;Swamp");
        Seat mayDie = duel("Braids, Arisen Nightmare, you at 2 life", 2, seat(), d -> null, you[0], you[1], "p0life=2", "p1battlefield=Braids, Arisen Nightmare;Memnite;Swamp");
        Seat other = seat();
        go(board(4, "activeplayer=p2", you[0], you[1], "p2battlefield=Ulamog's Crusher;Mountain"), null, forge.game.GameType.Constructed, 2, other,
                bot(d -> null), bot(d -> BoardsQaTests.is(d, "attack") ? all(d, "attacks Rival2") : null), bot(d -> null));
        other.show("Ulamog's Crusher attacks Rival2");
        expect(crusher.asked("Ulamog's Crusher (Opponent's) makes you sacrifice 2 permanents"), "annihilator at you: " + crusher.asks);
        expect(nefarox.asked("makes you sacrifice a creature"), "Nefarox: " + nefarox.asks);
        expect(!bare.asked("sacrifice") && bare.asked("attacks you"), "nothing to sacrifice, only the attack stops you: " + bare.asks);
        expect(pox.asked("Pox makes you sacrifice"), "Pox: " + pox.asks);
        expect(drain.asked("could end the game for you (lose 1 life)"), "the defending player's drain: " + drain.asks);
        expect(!may.asked("Braids") && String.valueOf(may.lastState).contains("Braids"), "an optional sacrifice is quiet: " + may.asks);
        expect(mayDie.asked("could end the game for you (lose 2 life)"), "refusing it would be lethal: " + mayDie.asks);
        expect(!braids.asked("Braids"), "Braids on the opponent's upkeep is quiet: " + braids.asks);
        expect(String.valueOf(other.lastState).contains("Ulamog") && !other.asked("sacrifice"), "annihilator at Rival2 is quiet: " + other.asks);
        done();
    }

    // ------------------------------------------------------------------ what an item on the stack does to you (ST-9, ST-10, A60-A62, A65, A74, A75, A80)

    private static final String WIDE = BoardsQaTests.many("Swamp", 5) + ";" + BoardsQaTests.many("Plains", 3) + ";" + BoardsQaTests.many("Forest", 3) + ";" + BoardsQaTests.many("Mountain", 4);

    /** The opponent casts `cast` on turn 2; you hold Lightning Bolt with a Mountain up. want: words of the stop, or null for none about it. */
    private static void item(String title, String cast, String want, String... lines) throws Exception {
        String card = cast.split(">")[0];
        List<String> l = new ArrayList<>(List.of("p0hand=Lightning Bolt", "p0battlefield=Mountain;Grizzly Bears", "p1hand=" + card, "p1battlefield=Memnite;" + WIDE));
        for (String x : lines) { String k = x.substring(0, x.indexOf('=') + 1); l.removeIf(y -> y.startsWith(k)); l.add(x); }
        Seat s = duel(title, 2, seat(), HuntStopsTests.casts(cast), l.toArray(new String[0]));
        String all = s.log + String.valueOf(s.lastState);
        expect(all.contains(card), title + ": it was cast");
        if (want == null) expect(!s.asked(card), title + ": no stop: " + s.asks);
        else expect(s.asked(card, want), title + ": a stop with \"" + want + "\": " + s.asks);
    }

    static void items() throws Exception {
        String none = "p0battlefield=Mountain";
        item("Ghostway on their own side", "Ghostway", null);
        item("Hellion Eruption on their own side", "Hellion Eruption", null);
        item("Maelstrom Pulse on their own Memnite", "Maelstrom Pulse>Memnite", null);
        item("Maelstrom Pulse on their Grizzly Bears, you have some too", "Maelstrom Pulse>Grizzly Bears (Opponent", "affects everyone", "p1battlefield=Grizzly Bears;" + WIDE);
        item("Wrath of God", "Wrath of God", "affects everyone");
        item("Kindred Dominance: the type is chosen later", "Kindred Dominance", "affects everyone", "p1battlefield=Memnite;Swamp;Swamp;Swamp;Swamp;" + WIDE);
        item("Syphon Flesh", "Syphon Flesh", "affects everyone");
        item("Syphon Flesh, you have no creature", "Syphon Flesh", null, none);
        Seat pact = duel("Grave Pact", 2, seat(), HuntStopsTests.casts("Village Rites"), "p0hand=Lightning Bolt", "p0battlefield=Mountain;Grizzly Bears", "p1hand=Village Rites", "p1battlefield=Memnite;Grave Pact;Swamp");
        expect(pact.asked("Grave Pact", "affects everyone"), "Grave Pact stops you: " + pact.asks);
        item("Triumph of the Hordes", "Triumph of the Hordes", "infect");
        item("Triumph of the Hordes with no creature", "Triumph of the Hordes", null, "p1battlefield=" + WIDE);
        item("Rise of the Dark Realms", "Rise of the Dark Realms", "creatures from all graveyards", "p0graveyard=Colossal Dreadmaw", "p1battlefield=Swamp;Swamp;Swamp;Swamp;" + WIDE);
        item("Rise of the Dark Realms, empty graveyards", "Rise of the Dark Realms", null, "p1battlefield=Swamp;Swamp;Swamp;Swamp;" + WIDE);
        item("Replenish against Tormod's Crypt", "Replenish", "Tormod's Crypt can respond", "p0hand=", "p0battlefield=Tormod's Crypt", "p1graveyard=Glorious Anthem", "p1battlefield=Plains;" + WIDE);
        item("Hill Giant against Tormod's Crypt", "Hill Giant", null, "p0hand=", "p0battlefield=Tormod's Crypt", "p1graveyard=Glorious Anthem");
        String devotion = "p1battlefield=Phyrexian Obliterator;Phyrexian Obliterator;" + WIDE;
        item("Gray Merchant for 10 of your 16 life", "Gray Merchant of Asphodel", "makes you lose 10 of your 16 life", "p0life=16", devotion);
        item("Gray Merchant for 10 of your 30 life", "Gray Merchant of Asphodel", null, devotion);
        item("Scrambleverse", "Scrambleverse", "changes who controls permanents");
        item("Elesh Norn, Grand Cenobite", "Elesh Norn, Grand Cenobite", "makes your creatures smaller");
        item("Elesh Norn, you have no creature", "Elesh Norn, Grand Cenobite", null, none);
        done();
    }

    /** F-1: what is picked while it resolves can be yours; F-3: a planar die already rolled; F-4: Share the Spoils; F-6: Custodi Squire. */
    static void small() throws Exception {
        String isles = "p1battlefield=Memnite;Island;Island;Island;" + WIDE, none = "p0battlefield=Mountain";
        item("Seize the Spotlight", "Seize the Spotlight", "may take one of your creatures");
        item("Seize the Spotlight, you have no creature", "Seize the Spotlight", null, none);
        item("Order of Succession", "Order of Succession", "changes who controls creatures", isles);
        item("Trap the Trespassers", "Trap the Trespassers", "starts a vote about your permanents", isles);
        item("Trap the Trespassers, you have no creature", "Trap the Trespassers", null, none, isles);
        item("Truth or Consequences", "Truth or Consequences", "may deal damage to you", none, isles);
        item("Custodi Squire", "Custodi Squire", null, "p1graveyard=Runeclaw Bear");

        // Planechase from the start (a set-up board has no planar die), with a deck of lands: each turn a land and the free roll
        java.nio.file.Path decks = java.nio.file.Files.createTempDirectory("rows-decks");
        for (String f : new String[] { "a.dck", "b.dck" }) java.nio.file.Files.writeString(decks.resolve(f), "[metadata]\nName=Lands\n[Main]\n60 Mountain\n");
        int[] turn = { 0 }, rolls = { 0 }, nag = { 0 };
        boolean[] rolled = { false }, landed = { false };
        Seat die = seat("{'autoEndTurn':true}", d -> {
            if (!BoardsQaTests.is(d, "priority") || !BoardsQaTests.stackEmpty(d)) return null;
            if (turn[0] != BoardsQaTests.turn(d)) { turn[0] = BoardsQaTests.turn(d); rolled[0] = landed[0] = false; }
            if (!BoardsQaTests.phase(d).startsWith("MAIN")) return null;
            if (!landed[0] && BoardsQaTests.opt(d, "Play Mountain") >= 0) { landed[0] = true; return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Play Mountain")); }
            if (!rolled[0] && BoardsQaTests.planarDie(d) >= 0) { rolled[0] = true; rolls[0]++; return BoardsQaTests.pick(d, BoardsQaTests.planarDie(d)); }
            if (rolled[0] && landed[0] && ScriptPolicy.str(d, "stop").startsWith("Main phase")) nag[0]++;
            return null;
        });
        Formats.Spec planes = new Formats.Spec("constructed", "planechase", 0, "random", "random");
        LiveGame.play(decks.toString(), List.of(new LiveGame.Seat("You", "a.dck", LiveTests.connect(die)), new LiveGame.Seat("Opponent", "b.dck", LiveTests.connect(bot(d -> null)))), 7, null, planes.baseType(), 8, 60,
                Shortcuts.Options.OFF, AiStyles.Setup.NONE, planes);
        die.show("Planechase, only lands");
        expect(rolls[0] >= 3, "the free roll was used on your turns: " + rolls[0]);
        expect(nag[0] == 0, "after the land and the free roll no main phase is asked: " + nag[0]);

        Seat spoils = duel("the opponent's Share the Spoils", 5, seat(), HuntStopsTests.casts("Share the Spoils"), "p1hand=Share the Spoils", "p1battlefield=Mountain;Mountain",
                "p0library=" + BoardsQaTests.many("Craw Wurm", 9), "p1library=" + BoardsQaTests.many("Air Elemental", 9), none);
        int told = 0;
        for (String a : spoils.asks) if (a.contains("from exile")) told++;
        expect(told == 1 && spoils.asked("T3", "You may play", "from exile"), "told once, not every turn: " + spoils.asks);
        expect(!spoils.log.toString().contains("You exiled"), "and not that you exiled them");
        done();
    }

    // ------------------------------------------------------------------ "always", Resolve all, End turn and Hold (ST-7, ST-8, A69, A82, A83, PC-22)

    private static Function<JsonObject, JsonObject> pestilence(int times, boolean stacked) {
        int[] n = { 0 };
        return d -> {
            if (!BoardsQaTests.is(d, "priority") || n[0] >= times || !(stacked || BoardsQaTests.stackEmpty(d)) || !"MAIN1".equals(BoardsQaTests.phase(d))) return null;
            int o = BoardsQaTests.opt(d, "Activate Pestilence");
            if (o < 0) return null;
            n[0]++;
            return BoardsQaTests.pick(d, o);
        };
    }

    /** A seat that puts these names on its "always let resolve" list after its first answer (what a game starts with doesn't count). */
    private static Seat lists(String later, String... names) {
        int[] n = { 0 };
        Seat[] me = { null };
        me[0] = seat("{}", d -> {
            com.google.gson.JsonArray a = new com.google.gson.JsonArray();
            if (n[0]++ > 0) for (String s : names) a.add(s);
            me[0].extra.add("yieldTo", a);
            if (n[0] > 1) for (var e : BoardsQaTests.j(later).entrySet()) me[0].extra.add(e.getKey(), e.getValue());
            return null;
        });
        return me[0];
    }

    static void quiet() throws Exception {
        String[] b = { "p0hand=Fog", "p0battlefield=Forest;Grizzly Bears", "p1battlefield=Pestilence;Swamp;Swamp;Swamp;Plains;Plains" };
        Seat plain = duel("Pestilence three times", 2, seat(), pestilence(3, false), b);
        String[] t1 = { "turn=1", "activeplayer=p0" };
        Seat always = duel("Pestilence three times, always let it resolve", 2, lists("{}", "Pestilence"), pestilence(3, false), t1[0], t1[1], b[0], b[1], b[2]);
        boolean[] pressed = { false };
        Seat all = duel("three Pestilence abilities on the stack, Resolve all at the first", 2, seat("{}", d -> {
            if (pressed[0] || !BoardsQaTests.is(d, "priority") || !ScriptPolicy.str(d, "stop").contains("Pestilence")) return null;
            pressed[0] = true;
            JsonObject r = BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Pass"));
            r.add("smartStops", BoardsQaTests.j("{'enabled':true,'oppPace':'off','resolveAll':true}"));
            return r;
        }), pestilence(3, true), b);
        Seat wrath = duel("Wrath of God on the list still stops", 2, lists("{}", "Wrath of God"), HuntStopsTests.casts("Wrath of God"), t1[0], t1[1], b[0], b[1],
                "p1hand=Wrath of God", "p1battlefield=Plains;Plains;Plains;Plains");
        int asked = 0;
        for (String s : all.asks) if (s.contains("Pestilence (")) asked++;
        int control = 0;
        for (String s : plain.asks) if (s.contains("affects everyone")) control++;
        expect(control == 3, "without the list each activation asks: " + plain.asks);
        expect(!always.asks.isEmpty() && !always.asked("Pestilence"), "\"always\" covers the ability: " + always.asks);
        expect(pressed[0] && asked == 1, "Resolve all covers the other two: " + all.asks);
        expect(wrath.asked("Wrath of God", "affects everyone"), "a wipe is never waved through: " + wrath.asks);

        // End turn: your own turn 1, then the opponent's turn 2
        String[] mine = { "turn=1", "activeplayer=p0" };
        String[] warden = { mine[0], mine[1], "p0hand=Stifle;Opt", "p0battlefield=Island", "p1hand=Memnite", "p1battlefield=Soul Warden;Plains" };
        String end = "{'endTurn':true}";
        // your main phase 1 is asked first (the list is still empty), then main phase 2 (End turn pressed, the name is on it)
        Seat listed = lists(end, "Soul Warden");
        Seat earlier = seat("{'yieldTo':['Soul Warden']}", d -> null);   // A72: on the list since an earlier game
        duel("End turn in main phase 2, Soul Warden on the list, Stifle in hand", 2, listed, HuntStopsTests.casts("Memnite"), warden);
        duel("Soul Warden on the list since an earlier game", 2, earlier, HuntStopsTests.casts("Memnite"), warden);
        expect(earlier.asked("Soul Warden", "Stifle can respond"), "the list is for one game: " + earlier.asks);
        Seat unlisted = duel("End turn, Soul Warden not on the list", 2, seat(end, d -> null), HuntStopsTests.casts("Memnite"), warden);
        expect(listed.asks.size() >= 2 && !listed.asked("Soul Warden"), "End turn passes what you always let resolve: " + listed.asks);
        expect(unlisted.asked("Soul Warden", "Stifle can respond"), "control: " + unlisted.asks);
        Seat bolt = duel("End turn with Lightning Bolt up", 2, seat(end, d -> null), d -> null, mine[0], mine[1], "p0hand=Lightning Bolt", "p0battlefield=Mountain");
        Seat pinger = duel("End turn with only Prodigal Sorcerer", 2, seat(end, d -> null), d -> null, mine[0], mine[1], "p0hand=Divination", "p0battlefield=Island;Island;Island;Prodigal Sorcerer");
        expect(bolt.asked("T2 END_OF_TURN", "Last chance before your turn", "Lightning Bolt"), "End turn keeps the last window for an instant: " + bolt.asks);
        expect(pinger.first("T2") == null && !pinger.asks.isEmpty(), "but not for an ability on the battlefield: " + pinger.asks);

        // Hold: used up by the turn it was pressed in, and by a moment with nothing to do (this seat holds from its opening hand on)
        Seat hold = duel("Hold with End turn, unused", 3, seat("{'hold':true,'endTurn':true}", d -> null), d -> null, mine[0], mine[1], "p0hand=Divination", "p0battlefield=Island;Island;Island");
        expect(hold.asked("T1", "holding") && hold.asked("T3") && !hold.asked("T3", "holding"), "Hold ends with its turn: " + hold.asks);
        boolean[] cast = { false };
        Seat empty = duel("Hold on your last card", 3, seat("{}", d -> {
            if (!BoardsQaTests.is(d, "priority") || cast[0] || BoardsQaTests.opt(d, "Cast Shock") < 0) return BoardsQaTests.is(d, "target") ? all(d, "Opponent") : null;
            cast[0] = true;
            JsonObject r = BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Cast Shock"));
            r.add("smartStops", BoardsQaTests.j("{'enabled':true,'oppPace':'off','hold':true}"));
            return r;
        }), d -> null, mine[0], mine[1], "p0hand=Shock", "p0battlefield=Mountain", "p0library=" + BoardsQaTests.many("Lightning Bolt", 8));
        expect(cast[0] && !empty.asked("holding"), "a Hold with nothing else to do is used up: " + empty.asks);

        // the player before you skips their turn
        Seat skip = seat();
        go(board(4, "turn=3", "activeplayer=p2", "p0hand=Lightning Bolt", "p0battlefield=Mountain", "p3hand=Meditate", "p3battlefield=Island;Island;Island"), null, forge.game.GameType.Constructed, 3, skip,
                bot(d -> null), bot(d -> null), bot(HuntStopsTests.casts("Meditate")));
        skip.show("Rival2 skips their turn (Meditate)");
        expect(skip.asked("T3 END_OF_TURN", "Last chance before your turn"), "Rival1's end step is your last chance: " + skip.asks);
        done();
    }

    // ------------------------------------------------------------------ your own spell or trigger on the stack (A31, D84, D85)

    /** Your turn 1: you cast `cast` with these cards; is there a question with your own item on the stack containing `want`? */
    private static void own(String title, String cast, String want, String hand, String battlefield) throws Exception {
        boolean[] did = { false };
        Seat s = duel(title, 1, seat("{}", d -> {
            if (BoardsQaTests.is(d, "target")) return all(d, "Opponent");
            if (!BoardsQaTests.is(d, "priority") || did[0]) return null;
            // one you can pay, and evoked only when that is what we want: "Mulldrifter's Evoke" (by the option's own words: the
            // card's text says "Evoke" for the full cast too, and a price you can't pay is only marked "affordable":false)
            boolean evoke = cast.endsWith("'s Evoke");
            for (JsonElement e : d.getAsJsonArray("options")) {
                JsonObject o = e.getAsJsonObject();
                if (!ScriptPolicy.str(o, "label").startsWith("Cast " + cast.replace("'s Evoke", "")) || o.has("affordable") && !o.get("affordable").getAsBoolean()
                        || evoke != "Evoke".equals(ScriptPolicy.str(o, "altCost"))) continue;
                did[0] = true;
                return BoardsQaTests.pick(d, o.get("id").getAsInt());
            }
            return null;
        }), d -> null, "turn=1", "activeplayer=p0", "p0hand=" + hand, "p0battlefield=" + battlefield);
        expect(did[0], title + ": it was cast");
        if (cast.startsWith("Mulldrifter")) {   // it really was: two cards drawn, and only the evoked one is gone
            expect(BoardsQaTests.count(s.lastState, "You", cast.endsWith("'s Evoke") ? "graveyard" : "battlefield", "Mulldrifter") == 1, title + ": where it is now: " + s.lastState);
            expect(BoardsQaTests.count(s.lastState, "You", "hand", "Island") == 2, title + ": two cards drawn: " + s.lastState);
        }
        boolean asked = false;
        for (String a : s.asks) if (!a.endsWith("| ") && (want == null || a.contains(want))) asked = true;
        expect(asked == (want != null), title + ": " + (want == null ? "no question on your own item: " : "a question with \"" + want + "\": ") + s.asks);
    }

    static void ownItems() throws Exception {
        own("Divination with Twincast", "Divination", "Twincast can respond", "Divination;Twincast", BoardsQaTests.many("Island", 5));
        own("Divination, Twincast can't be paid any more", "Divination", null, "Divination;Twincast", BoardsQaTests.many("Island", 3));
        own("Lava Spike with Dualcaster Mage", "Lava Spike", "Dualcaster Mage can respond", "Lava Spike;Dualcaster Mage", BoardsQaTests.many("Mountain", 4));
        own("Grizzly Bears with Twincast", "Grizzly Bears", null, "Grizzly Bears;Twincast", "Forest;Forest;Island;Island");
        own("Grizzly Bears with Double Major", "Grizzly Bears", "Double Major can respond", "Grizzly Bears;Double Major", "Forest;Forest;Forest;Island");
        own("Divination with Lithoform Engine", "Divination", "Lithoform Engine can respond", "Divination", "Lithoform Engine;" + BoardsQaTests.many("Island", 7));
        own("Grizzly Bears with Lithoform Engine", "Grizzly Bears", null, "Grizzly Bears", "Lithoform Engine;" + BoardsQaTests.many("Forest", 7));
        own("Mulldrifter evoked with Ephemerate", "Mulldrifter's Evoke", "Ephemerate can save it", "Mulldrifter;Ephemerate", "Island;Plains;Plains;Plains");
        own("Mulldrifter cast in full with Ephemerate", "Mulldrifter", null, "Mulldrifter;Ephemerate", "Island;Island;Island;Island;Island;Plains");
        done();
    }

    // ------------------------------------------------------------------ X costs and hand mana (ST-3, ST-3b, ST-5, CA-20), flash creatures (A66, B22)

    static void canPay() throws Exception {
        String auto = "{'autoEndTurn':true}";
        String[] mine = { "turn=1", "activeplayer=p0" };
        String[][] boards = {   // title, battlefield, hand, "quiet" or what is asked
            { "Secure the Wastes with one Plains (only X = 0)", "Plains", "Secure the Wastes", "quiet" },
            { "Secure the Wastes with two Plains", "Plains;Plains", "Secure the Wastes", "asked" },
            { "Valki, God of Lies, tapped out", "Swamp|Tapped;Swamp|Tapped;Valki, God of Lies|Tapped", "", "quiet" },
            { "tapped out, Murder and an Elvish Spirit Guide", "Swamp|Tapped;Swamp|Tapped", "Murder;Craw Wurm;Elvish Spirit Guide", "quiet" },
            { "two Swamps, Murder and an Elvish Spirit Guide", "Swamp;Swamp", "Murder;Elvish Spirit Guide", "asked" },
        };
        for (String[] b : boards) {
            Seat s = duel(b[0], 2, seat(auto, d -> null), d -> null, mine[0], mine[1], "p0battlefield=" + b[1], "p0hand=" + b[2], "p1battlefield=Hill Giant;Mountain", "p0library=" + BoardsQaTests.many("Craw Wurm", 9));
            expect(s.asks.isEmpty() == b[3].equals("quiet"), b[0] + " (" + b[3] + "): " + s.asks);
        }
        item("Spell Blast with four Islands against Grizzly Bears", "Grizzly Bears", "Spell Blast can respond", "p0hand=Spell Blast", "p0battlefield=" + BoardsQaTests.many("Island", 4));
        item("Spell Blast with two Islands against Grizzly Bears", "Grizzly Bears", null, "p0hand=Spell Blast", "p0battlefield=Island;Island");

        String swamps = "p0battlefield=Swamp;Swamp;Swamp;Forest;Forest;Forest;Forest", big = "p1battlefield=Island;Island;Island;" + WIDE;
        item("Opposition Agent against Demonic Tutor", "Demonic Tutor", "Opposition Agent can respond", "p0hand=Opposition Agent", swamps, big);
        item("Opposition Agent against Divination", "Divination", null, "p0hand=Opposition Agent", swamps, big);
        item("Orcish Bowmasters against Divination", "Divination", "Orcish Bowmasters can respond", "p0hand=Orcish Bowmasters", swamps, big);
        item("Orcish Bowmasters against Demonic Tutor", "Demonic Tutor", null, "p0hand=Orcish Bowmasters", swamps, big);
        item("Briarpack Alpha against Divination", "Divination", null, "p0hand=Briarpack Alpha", swamps, big);
        item("Opposition Agent, tapped out", "Demonic Tutor", null, "p0hand=Opposition Agent", "p0battlefield=Swamp|Tapped;Swamp|Tapped;Swamp|Tapped", big);
        boolean[] did = { false };
        Seat fetch = duel("Opposition Agent against Evolving Wilds", 2, seat(), d -> {
            if (!BoardsQaTests.is(d, "priority") || did[0] || BoardsQaTests.opt(d, "Activate Evolving Wilds") < 0) return null;
            did[0] = true;
            return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Activate Evolving Wilds"));
        }, "p0hand=Opposition Agent", swamps, "p1battlefield=Evolving Wilds");
        expect(did[0] && fetch.asked("Evolving Wilds", "Opposition Agent can respond"), "a fetch land: " + fetch.asks);
        done();
    }

    // ------------------------------------------------------------------ combat (A56, D32, A57, B24, PC-10g)

    /** Your turn 1: you attack with everything called `who`; the opponent blocks with `block` (null: not at all). */
    private static Seat attack(String title, String who, String block, String... lines) throws Exception {
        List<String> l = new ArrayList<>(List.of("turn=1", "activeplayer=p0", "p1battlefield=Mountain;Hill Giant"));
        for (String x : lines) { String k = x.substring(0, x.indexOf('=') + 1); l.removeIf(y -> y.startsWith(k)); l.add(x); }
        return duel(title, 1, seat("{}", d -> BoardsQaTests.is(d, "attack") ? all(d, who) : null), d -> BoardsQaTests.is(d, "block") && block != null ? all(d, block) : null, l.toArray(new String[0]));
    }

    static void combat() throws Exception {
        String free = "Your attack isn't blocked";
        Seat growth = attack("Grizzly Bears unblocked, Giant Growth", "Grizzly Bears", null, "p0hand=Giant Growth", "p0battlefield=Forest;Grizzly Bears");
        Seat murder = attack("Grizzly Bears unblocked, Murder and Unsummon", "Grizzly Bears", null, "p0hand=Murder;Unsummon", "p0battlefield=Swamp;Swamp;Swamp;Island;Grizzly Bears");
        Seat broke = attack("Grizzly Bears unblocked, Giant Growth can't be paid", "Grizzly Bears", null, "p0hand=Giant Growth", "p0battlefield=Forest|Tapped;Grizzly Bears");
        Seat wolf = attack("Grizzly Bears unblocked, Kessig Wolf Run", "Grizzly Bears", null, "p0battlefield=Kessig Wolf Run;Forest;Mountain;Forest;Forest;Grizzly Bears");
        Seat najeela = attack("Najeela unblocked, five colours", "Najeela", null, "p0battlefield=Najeela, the Blade-Blossom;Plains;Island;Swamp;Mountain;Forest");
        Seat breath = attack("Shivan Dragon unblocked", "Shivan Dragon", null, "p0battlefield=Shivan Dragon;Mountain");
        Seat home = attack("Grizzly Bears unblocked, Shivan Dragon at home", "Grizzly Bears", null, "p0battlefield=Shivan Dragon|Tapped;Grizzly Bears;Mountain");
        expect(growth.asked("COMBAT_DECLARE_BLOCKERS", free, "Giant Growth"), "a pump for an unblocked attacker: " + growth.asks);
        int n = 0;
        for (String a : growth.asks) if (a.contains(free)) n++;
        expect(n == 1, "asked once: " + growth.asks);
        expect(!murder.asked(free), "removal is no reason: " + murder.asks);
        expect(!broke.asked(free), "nor a pump you can't pay: " + broke.asks);
        expect(wolf.asked(free, "Kessig Wolf Run"), "Kessig Wolf Run: " + wolf.asks);
        expect(najeela.asked(free, "Najeela"), "Najeela: " + najeela.asks);
        expect(breath.asked(free, "Shivan Dragon"), "firebreathing on the attacker: " + breath.asks);
        expect(!home.asked(free), "firebreathing on a creature that stayed home: " + home.asks);

        // between first-strike and regular damage
        String first = "COMBAT_FIRST_STRIKE_DAMAGE";
        String[] b = { "p0hand=Giant Growth", "p0battlefield=Forest;Hill Giant", "p1battlefield=White Knight;Plains" };
        Function<JsonObject, JsonObject> knight = attacks(new String[] { "White Knight" });
        Seat blocked = duel("White Knight blocked by your Hill Giant, Giant Growth", 2, seat("{}", d -> BoardsQaTests.is(d, "block") ? all(d, "Hill Giant") : null), knight, b);
        Seat open = duel("White Knight not blocked", 2, seat(), knight, b);
        Seat bare = duel("White Knight blocked, nothing castable", 2, seat("{}", d -> BoardsQaTests.is(d, "block") ? all(d, "Hill Giant") : null), knight, "p0hand=Divination", "p0battlefield=Island;Island;Island;Hill Giant;Prodigal Sorcerer", b[2]);
        expect(blocked.asked(first, "regular damage is next", "Giant Growth"), "your blocker is in the fight: " + blocked.asks);
        expect(!open.asked(first), "no creature of yours in combat: " + open.asks);
        expect(!bare.asked(first), "no instant: " + bare.asks);

        // Firebending: the mana is asked about once, and the stop says so
        Seat zuko = attack("Zuko attacks with Lightning Bolt in hand", "Zuko, Exiled Prince", null, "p0hand=Lightning Bolt", "p0battlefield=Zuko, Exiled Prince");
        int floating = 0;
        for (String a : zuko.asks) if (a.contains("mana floating")) floating++;
        expect(floating == 1 && zuko.asked("mana floating until combat ends", "you may not be asked again"), "asked once, and told so: " + zuko.asks);
        done();
    }

    // ------------------------------------------------------------------ "lethal" (ST-6b, D211, Worship)

    private static JsonObject me(JsonObject state) { return BoardsQaTests.player(state, "You"); }

    /** The opponent attacks with `who`; you block with `block`. want: words after "Blocks are set", null = not lethal. fields: name=value on you at the block question. */
    private static void hit(String title, String who, String block, String want, String field, String... lines) throws Exception {
        JsonObject[] at = { null };
        List<String> l = new ArrayList<>(List.of("p0hand=Lightning Bolt", "p0battlefield=Mountain;Grizzly Bears"));
        for (String x : lines) { String k = x.substring(0, x.indexOf('=') + 1); l.removeIf(y -> y.startsWith(k)); l.add(x); }
        Seat s = duel(title, 2, seat("{}", d -> {
            if (!BoardsQaTests.is(d, "block")) return null;
            at[0] = d.getAsJsonObject("state");
            return block == null ? null : all(d, block);
        }), attacks(new String[] { who }), l.toArray(new String[0]));
        lethal(title, s, want);
        if (field != null) {
            String[] f = field.split("=");
            expect(at[0] != null && me(at[0]).has(f[0]) == !f[1].equals("absent") && (f[1].equals("absent") || me(at[0]).get(f[0]).getAsString().equals(f[1])), title + ": " + field + " for the block screen: " + (at[0] == null ? "no block question" : me(at[0]).get(f[0])));
        }
    }

    private static void lethal(String title, Seat s, String want) {
        String a = s.first("Blocks are set");
        expect(a != null && (want == null ? !a.contains("lethal") : a.contains(want)), title + ": " + (want == null ? "not lethal" : want) + ": " + s.asks);
    }

    static void lethals() throws Exception {
        String giant = "p1battlefield=Hill Giant;Mountain";
        hit("Hill Giant at 3 life", "Hill Giant", null, "3 unblocked damage at you is lethal", "cantLoseLife=absent", "p0life=3", giant);
        hit("Worship at 3 life", "Hill Giant", null, null, "cantLoseLife=true", "p0life=3", "p0battlefield=Mountain;Grizzly Bears;Worship", giant);
        hit("Worship without a creature", "Hill Giant", null, "is lethal", null, "p0life=3", "p0battlefield=Mountain;Worship", giant);
        hit("Ali from Cairo at 1 life", "Hill Giant", null, null, "cantLoseLife=true", "p0life=1", "p0battlefield=Mountain;Ali from Cairo", giant);
        hit("Platinum Angel at 1 life", "Hill Giant", null, null, "cantLoseLife=true", "p0life=1", "p0battlefield=Mountain;Platinum Angel", giant);
        hit("Bloodletter of Aclazotz doubles the loss at 6 life", "Hill Giant", null, "is lethal", "lethalDamage=3", "p0life=6", "p1battlefield=Hill Giant;Bloodletter of Aclazotz;Swamp");
        hit("Colossal Dreadmaw tramples over Grizzly Bears at 4 life", "Colossal Dreadmaw", "Grizzly Bears", "4 damage at you is lethal (4 trample)", null, "p0life=4", "p1battlefield=Colossal Dreadmaw;Forest");
        hit("the same at 5 life", "Colossal Dreadmaw", "Grizzly Bears", null, null, "p0life=5", "p1battlefield=Colossal Dreadmaw;Forest");
        hit("Glistener Elf at 9 poison", "Glistener Elf", null, "1 poison at you is lethal", null, "p0counters=POISON=9", "p1battlefield=Glistener Elf;Forest");
        hit("Glistener Elf at 1 life", "Glistener Elf", null, null, null, "p0life=1", "p1battlefield=Glistener Elf;Forest");
        hit("Melira at 9 poison", "Glistener Elf", null, null, "poisonNotSure=true", "p0counters=POISON=9", "p0battlefield=Mountain;Melira, Sylvok Outcast", "p1battlefield=Glistener Elf;Forest");
        // 21 commander damage at 40 life
        Seat cmd = seat();
        go(board(2, "p0life=40", "p0command=Kinnan, Bonder Prodigy|IsCommander", "p0hand=Lightning Bolt", "p0battlefield=Mountain", "p1battlefield=Mister Fantastic|IsCommander|Counters:P1P1=21;Island"), null, forge.game.GameType.Commander, 2, cmd,
                bot(attacks(new String[] { "Mister Fantastic" })));
        cmd.show("a commander with 21 or more power at 40 life");
        lethal("commander damage", cmd, "commander damage)");
        // Team battle: at your teammate, with a shared life total
        Seat team = seat();
        go(board(4, "activeplayer=p2", "p0life=3", "p1life=3", "p0hand=Lightning Bolt", "p0battlefield=Mountain", "p1battlefield=Mountain", "p2battlefield=Hill Giant;Mountain"), new Formats.Spec("constructed", "team", 0, "random", "random"),
                forge.game.GameType.Constructed, 2, team, bot(d -> null), bot(d -> BoardsQaTests.is(d, "attack") ? all(d, "attacks Ally") : null), bot(d -> null));
        team.show("Hill Giant attacks your ally, 3 shared life");
        lethal("your ally is attacked", team, "3 unblocked damage at your team is lethal");
        done();
    }

    // ------------------------------------------------------------------ channel review of the first commits: each of these could lose you the game

    /** An X play that only X = 0 can pay for still stops you when X = 0 does something. */
    static void xZero() throws Exception {
        String ten = "p1battlefield=" + BoardsQaTests.many("T:w_1_1_soldier", 10), giant = "p1battlefield=Hill Giant";
        String[] deed = { "p0hand=", "p0battlefield=Pernicious Deed;Swamp|Tapped" }, repeal = { "p0hand=Repeal", "p0battlefield=Island" };
        Seat tokens = duel("Pernicious Deed, tapped out, ten Soldier tokens attack", 2, seat(), attacks(new String[] { "Soldier" }), deed[0], deed[1], ten);
        Seat big = duel("Pernicious Deed, tapped out, Hill Giant attacks", 2, seat(), attacks(new String[] { "Hill Giant" }), deed[0], deed[1], giant);
        Seat bounce = duel("Repeal with one Island, a Soldier token attacks", 2, seat(), attacks(new String[] { "Soldier" }), repeal[0], repeal[1], "p1battlefield=T:w_1_1_soldier");
        Seat none = duel("Repeal with one Island, Hill Giant attacks", 2, seat(), attacks(new String[] { "Hill Giant" }), repeal[0], repeal[1], giant);
        expect(tokens.asked("attacks you with 10 creatures"), "Pernicious Deed for 0 kills the tokens: " + tokens.asks);
        expect(!big.asked("attacks you"), "but not Hill Giant: " + big.asks);
        expect(bounce.asked("attacks you"), "Repeal for 0 returns a token: " + bounce.asks);
        expect(!none.asked("attacks you"), "but not Hill Giant: " + none.asks);
        // the glow and its label say the same (looked at in your own main phase, Memnite in hand so that you are asked)
        String[][] looks = { { "T:w_1_1_soldier", "yes" }, { "Hill Giant", "no" } };
        for (String[] l : looks) {
            String[] says = { null };
            Seat s = duel("your main phase, Pernicious Deed with only X = 0, the opponent has " + l[0], 1, seat("{}", d -> {
                if (says[0] != null || !BoardsQaTests.is(d, "priority") || !"MAIN1".equals(BoardsQaTests.phase(d))) return null;
                for (JsonElement e : d.getAsJsonArray("options"))
                    if (ScriptPolicy.str(e.getAsJsonObject(), "label").startsWith("Activate Pernicious Deed")) says[0] = e.getAsJsonObject().has("affordable") ? "no: " + ScriptPolicy.str(e.getAsJsonObject(), "reason") : "yes";
                return null;
            }), d -> null, "turn=1", "activeplayer=p0", "p0hand=Memnite", "p0battlefield=Pernicious Deed;Swamp|Tapped", "p1battlefield=" + l[0]);
            expect(says[0] != null && says[0].startsWith(l[1]), "Pernicious Deed against " + l[0] + " can be used: " + l[1] + ", it says " + says[0] + ": " + s.asks);
        }
        done();
    }

    /** Every graveyard comes back: a stop also when you have no creature to lose. */
    static void livingDeath() throws Exception {
        String none = "p0battlefield=Mountain", dead = "p1graveyard=Colossal Dreadmaw", back = "creatures from all graveyards";
        item("Living Death, you have no creature", "Living Death", back, none, dead);
        item("Living Death, your creature dies", "Living Death", "affects everyone", dead);
        item("Living Death, no creature anywhere", "Living Death", null, none, "p1battlefield=" + WIDE);
        item("Living Death against Tormod's Crypt", "Living Death", back + ": your Tormod's Crypt can respond to it", "p0hand=", "p0battlefield=Tormod's Crypt", dead);
        item("Living Death against Tormod's Crypt, your creature dies", "Living Death", "affects everyone: your Tormod's Crypt can respond to it", "p0hand=", "p0battlefield=Tormod's Crypt;Grizzly Bears", dead);
        item("Wrath of God with Counterspell: only what it does", "Wrath of God", "affects everyone |", "p0hand=Counterspell", "p0battlefield=Island;Island;Grizzly Bears");
        Seat end = duel("Living End comes off suspend, you have no creature", 2, seat(), d -> null, "turn=1", "activeplayer=p0", "p0hand=Lightning Bolt", none, dead, "p1exile=Living End|Counters:TIME=1");
        expect(end.asked("Living End", back), "Living End: " + end.asks);
        done();
    }

    /** A stop names your answer too: against a spell that targets your graveyard, and in End turn with "every opponent spell" on. */
    static void namesAnswer() throws Exception {
        String crypt = "p0battlefield=Tormod's Crypt", yard = "p0graveyard=Colossal Dreadmaw", want = "targets your Colossal Dreadmaw: your Tormod's Crypt can respond to it";
        item("Reanimate on a creature in your graveyard, Tormod's Crypt up", "Reanimate>Colossal Dreadmaw", want + " |", "p0hand=", crypt, yard);
        item("the same with nothing that answers it", "Reanimate>Colossal Dreadmaw", "targets your Colossal Dreadmaw |", yard);
        String end = "{'endTurn':true}", every = "{'endTurn':true,'stopOnEveryOpponentSpell':true}", off = " (End turn was cancelled)";
        Seat yours = duel("End turn, Reanimate on a creature in your graveyard, Tormod's Crypt up", 2, seat(end, d -> null), HuntStopsTests.casts("Reanimate>Colossal Dreadmaw"),
                "turn=1", "activeplayer=p0", crypt, yard, "p1hand=Reanimate", "p1battlefield=" + WIDE);
        expect(yours.asked("T2", want + off), "End turn, Reanimate: " + yours.asks);
        // (Opt: something to do on your own turn 1, so that End turn gets pressed)
        Seat counter = duel("End turn with every opponent spell on, Counterspell up", 2, seat(every, d -> null), HuntStopsTests.casts("Memnite"),
                "turn=1", "activeplayer=p0", "p0hand=Counterspell;Opt", "p0battlefield=Island;Island;Island", "p1hand=Memnite");
        expect(counter.asked("T2", "Memnite is on the stack: your Counterspell can respond to it" + off), "End turn, Counterspell: " + counter.asks);
        Seat none = duel("End turn with every opponent spell on, only Opt", 2, seat(every, d -> null), HuntStopsTests.casts("Memnite"),
                "turn=1", "activeplayer=p0", "p0hand=Opt", "p0battlefield=Island;Island;Island", "p1hand=Memnite");
        expect(none.asked("T2", "Opponent put Memnite on the stack" + off), "End turn, nothing that answers it: " + none.asks);
        done();
    }

    /** "Lethal" is only said when it is: first strike, double strike, deathtouch and lifelink on your blockers. */
    static void lethalSure() throws Exception {
        String ball = "p1battlefield=Ball Lightning;Mountain", twice = "p1battlefield=Ball Lightning;Blade Historian;Mountain", maw = "p1battlefield=Colossal Dreadmaw;Forest";
        String bears = "p0battlefield=Mountain;Grizzly Bears", knight = "p0battlefield=Mountain;White Knight", four = "4 damage at you is lethal (4 trample)";
        hit("Ball Lightning into Grizzly Bears at 4 life", "Ball Lightning", "Grizzly Bears", four, null, "p0life=4", ball, bears);
        hit("Ball Lightning into White Knight: it dies first", "Ball Lightning", "White Knight", null, null, "p0life=4", ball, knight);
        hit("double strike into Grizzly Bears at 10 life", "Ball Lightning", "Grizzly Bears", "10 damage at you is lethal (10 trample)", null, "p0life=10", twice, bears);
        hit("double strike into White Knight at 10 life: only the first hit comes", "Ball Lightning", "White Knight", null, null, "p0life=10", twice, knight);
        hit("double strike into White Knight at 4 life: the first hit is enough", "Ball Lightning", "White Knight", four, null, "p0life=4", twice, knight);
        hit("Colossal Dreadmaw into Glissa, first strike and deathtouch", "Colossal Dreadmaw", "Glissa", null, null, "p0life=3", maw, "p0battlefield=Mountain;Glissa, the Traitor");
        hit("Colossal Dreadmaw into Typhoid Rats, deathtouch alone", "Colossal Dreadmaw", "Typhoid Rats", "5 damage at you is lethal", null, "p0life=5", maw, "p0battlefield=Mountain;Typhoid Rats");
        hit("Colossal Dreadmaw into Child of Night at 5 life: lifelink saves you", "Colossal Dreadmaw", "Child of Night", null, null, "p0life=5", maw, "p0battlefield=Mountain;Child of Night");
        hit("the same at 3 life", "Colossal Dreadmaw", "Child of Night", "5 damage at you is lethal", null, "p0life=3", maw, "p0battlefield=Mountain;Child of Night");
        done();
    }

    /** Team battle: your main phase comes back when your ally has new creatures and you can use them: once, or each time when your play helps their creatures too. */
    static void allyCreatures() throws Exception {
        String[][] boards = {   // your hand, your lands, how many, how often main phase 1 is asked again
            { "Dwarven Lightsmith", "Plains", "7", "3" }, { "Dirge of Dread", "Swamp", "5", "3" }, { "Overrun", "Forest", "5", "1" },
            { "Grizzly Bears", "Forest", "5", "1" }, { "Giant Growth", "Forest", "5", "0" }, { "Overrun;Giant Growth", "Forest", "4", "0" },
        };
        for (String[] b : boards) {
            Seat s = seat();
            go(board(4, "turn=1", "activeplayer=p0", "p0hand=" + b[0], "p0battlefield=" + BoardsQaTests.many(b[1], Integer.parseInt(b[2])), "p1hand=Memnite;Ornithopter;Llanowar Elves", "p1battlefield=" + WIDE), new Formats.Spec("constructed", "team", 0, "random", "random"),
                    forge.game.GameType.Constructed, 1, s, bot(HuntStopsTests.casts("Memnite", "Ornithopter", "Llanowar Elves")), bot(d -> null), bot(d -> null));
            s.show("your ally casts three creatures, " + b[0] + " in hand, " + b[2] + " " + b[1]);
            int again = 0, first = 0;
            for (String a : s.asks) if (a.contains("your ally has new creatures")) { if (a.contains("Main phase 1")) again++; } else if (a.contains("Main phase 1")) first++;
            expect(BoardsQaTests.count(s.lastState, "Ally", "battlefield", "Llanowar Elves") == 1, "the ally's creatures resolved");
            expect(first == 1 && again == Integer.parseInt(b[3]), b[0] + " with " + b[2] + " " + b[1] + ": main phase 1 asked again " + b[3] + " times: " + s.asks);
        }
        done();
    }

    /** A sacrifice you may refuse isn't announced on the stack: you are asked about it when it resolves. */
    static void maySacrifice() throws Exception {
        String[] you = { "p0hand=Lightning Bolt", "p0battlefield=Mountain;Grizzly Bears" };
        String[][] boards = { { "Braids, Arisen Nightmare", "2" }, { "Desecration Demon", "2" }, { "Pillar Tombs of Aku", "3" } };
        for (String[] b : boards) {
            Seat s = duel(b[0], Integer.parseInt(b[1]), seat(), d -> !BoardsQaTests.is(d, "priority") && !BoardsQaTests.is(d, "attack") && BoardsQaTests.opt(d, "Memnite") >= 0 ? BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Memnite")) : null,
                    you[0], you[1], "p1battlefield=" + b[0] + ";Memnite;Swamp");
            String question = null;
            for (String l : s.log.toString().split("\n")) if (question == null && l.contains("\"decision\"") && l.contains(b[0]) && l.contains("acrifice")) question = l;
            System.out.println("    asked: " + (question == null ? "nothing" : question.substring(0, Math.min(300, question.length()))));
            expect(question != null, b[0] + ": you are asked whether to sacrifice");
        }
        done();
    }

    // ------------------------------------------------------------------ cards in exile (B96, B97, CA-9), the outlet (B26), Team battle (D221), smart stops off (PC-25)

    static void exiled() throws Exception {
        boolean[] cast = { false };
        Seat stage = duel("Light Up the Stage: a Mountain and a Lightning Bolt until the end of your next turn", 3, seat("{}", d -> {
            if (BoardsQaTests.is(d, "attack")) return BoardsQaTests.pick(d);
            if (!BoardsQaTests.is(d, "priority") || cast[0] || BoardsQaTests.opt(d, "Cast Light Up the Stage") < 0) return null;
            cast[0] = true;
            return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Cast Light Up the Stage"));
        }), d -> null, "turn=1", "activeplayer=p0", "p0hand=Light Up the Stage", "p0battlefield=Mountain;Mountain;Mountain", "p0library=Lightning Bolt;Mountain;" + BoardsQaTests.many("Craw Wurm", 6));
        expect(cast[0], "Light Up the Stage was cast");
        expect(!stage.asked("T1 END_OF_TURN", "Last chance") && !stage.asked("T1 MAIN2", "Last chance"), "nothing expires this turn: " + stage.asks);
        expect(stage.asked("T3 MAIN2", "Last chance: Mountain (from exile)", "lands only in a main phase"), "the land's reminder in main phase 2: " + stage.asks);
        expect(stage.asked("T3 END_OF_TURN", "Last chance: Lightning Bolt (from exile)"), "the spell's reminder in the end step: " + stage.asks);

        boolean[] told = { false };
        Seat saw = duel("Saw It Coming, foretold", 2, seat("{}", d -> {
            if (!BoardsQaTests.is(d, "priority") || told[0]) return null;
            for (JsonElement e : d.getAsJsonArray("options")) if (ScriptPolicy.str(e.getAsJsonObject(), "label").contains("oretell")) { told[0] = true; return BoardsQaTests.pick(d, e.getAsJsonObject().get("id").getAsInt()); }
            return null;
        }), HuntStopsTests.casts("Grizzly Bears"), "turn=1", "activeplayer=p0", "p0hand=Saw It Coming", "p0battlefield=Island;Island;Island;Island", "p1hand=Grizzly Bears", "p1battlefield=Forest;Forest");
        expect(told[0] && saw.asked("Grizzly Bears", "your Saw It Coming can respond"), "a foretold card has its name: " + saw.asks);
        done();
    }

    static void outletAndTeam() throws Exception {
        for (String creature : new String[] { "Solemn Simulacrum", "Runeclaw Bear" }) {
            boolean own = creature.startsWith("Solemn");
            Seat s = duel("Phyrexian Altar and " + creature + " against Swords to Plowshares", 2, seat(), HuntStopsTests.casts("Swords to Plowshares>" + creature), "p0battlefield=Phyrexian Altar;" + creature,
                    "p1hand=Swords to Plowshares", "p1battlefield=Plains");
            expect(s.asked("Swords to Plowshares", "targets your " + creature) == own, "the Altar " + (own ? "is" : "isn't") + " worth a stop for " + creature + ": " + s.asks);
        }
        Seat idle = duel("your own turn with Phyrexian Altar and Solemn Simulacrum", 1, seat("{'autoEndTurn':true}", d -> BoardsQaTests.is(d, "attack") ? BoardsQaTests.pick(d) : null), d -> null, "turn=1", "activeplayer=p0",
                "p0battlefield=Phyrexian Altar;Solemn Simulacrum");
        expect(idle.asks.isEmpty(), "your own main phase isn't asked because of it: " + idle.asks);

        Formats.Spec teamSpec = new Formats.Spec("constructed", "team", 0, "random", "random");
        Seat team = seat();
        go(board(4, "turn=1", "activeplayer=p0", "p0hand=Lightning Bolt", "p0battlefield=Mountain;Mountain", "p1hand=Memnite;Ornithopter;Hill Giant;Llanowar Elves;Savannah Lions;Grizzly Bears", "p1battlefield=" + WIDE), teamSpec, forge.game.GameType.Constructed, 1, team,
                bot(HuntStopsTests.casts("Memnite", "Ornithopter", "Llanowar Elves", "Savannah Lions", "Grizzly Bears", "Hill Giant")), bot(d -> null), bot(d -> null));
        team.show("your ally casts six creatures in your shared main phase, Lightning Bolt in hand");
        int main = 0, main2 = 0;
        for (String a : team.asks) { if (a.contains("Main phase 1")) main++; if (a.contains("Main phase 2")) main2++; }
        expect(BoardsQaTests.count(team.lastState, "Ally", "battlefield", "Hill Giant") == 1, "the ally's creatures resolved");
        expect(main == 1 && main2 <= 1, "each main phase is asked once: " + team.asks);
        int[] n = { 0 };
        Seat mine = seat("{}", d -> {
            if (!BoardsQaTests.is(d, "priority") || n[0] > 0 || BoardsQaTests.opt(d, "Cast Memnite") < 0) return null;
            n[0]++;
            return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Cast Memnite"));
        });
        go(board(4, "turn=1", "activeplayer=p0", "p0hand=Memnite;Grizzly Bears", "p0battlefield=Forest;Forest"), teamSpec, forge.game.GameType.Constructed, 1, mine, bot(d -> null), bot(d -> null), bot(d -> null));
        mine.show("you cast something yourself");
        main = 0;
        for (String a : mine.asks) if (a.contains("Main phase 1")) main++;
        expect(n[0] == 1 && main == 2, "your own play asks you again: " + mine.asks);

        // PC-25: smart stops off, your spell on the stack, a second one cancelled at its target
        int[] step = { 0 };
        List<String> seen = new ArrayList<>();
        Bot off = bot(d -> {
            boolean own = d.getAsJsonObject("state").getAsJsonArray("stack").toString().contains("Divination");
            if (BoardsQaTests.is(d, "priority")) {
                if (own) seen.add(step[0] == 2 ? "again" : "stack");
                if (step[0] == 0 && BoardsQaTests.opt(d, "Cast Divination") >= 0) { step[0] = 1; return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Cast Divination")); }
                if (step[0] == 1 && own) return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Cast Lightning Bolt"));
                return null;
            }
            if (BoardsQaTests.is(d, "target") && step[0] == 1) { step[0] = 2; return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Cancel")); }
            return null;
        });
        go(board(2, "turn=1", "activeplayer=p0", "p0hand=Divination;Lightning Bolt", "p0battlefield=Island;Island;Island;Mountain"), null, forge.game.GameType.Constructed, 1, off, bot(d -> null));
        System.out.println("  smart stops off, a cancelled Lightning Bolt over Divination: " + seen);
        expect(step[0] == 2 && seen.contains("again"), "you are asked again before Divination resolves: " + seen);
        done();
    }
}
