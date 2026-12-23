package mtgar.bridge;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.zone.ZoneType;

/** 0.3.3 checklist rows: what counts as castable. Each entry of TESTS: name, "always" or "named" (runs only when named). */
final class RowsAffordTests {
    private RowsAffordTests() {}

    static final String[][] TESTS = {
        {"affordChangers", "always"}, {"affordStackCosts", "always"}, {"affordSacrifice", "always"}, {"affordHelpers", "always"},
        {"affordBigBoard", "always"}, {"affordXTargets", "always"}, {"affordXMax", "always"}, {"affordArtisans", "always"},
        {"affordEmergeAssist", "always"}, {"affordCommander", "always"}, {"affordCompanion", "always"}, {"affordStopped", "always"},
        {"affordNoMana", "always"}, {"affordAnyColour", "always"}, {"affordDungeonLands", "always"}, {"affordOneAnswer", "always"}, {"affordWaterbendX", "always"},
        {"affordAdventureLands", "always"}, {"affordTeamAssist", "always"}, {"affordEmergeOnce", "always"}, {"affordDivideCounters", "always"},
        {"affordEmergeUrza", "always"}, {"affordTurnEnds", "always"}, {"affordFilterLands", "always"}, {"affordHiddenMana", "always"}, {"affordOutlet", "always"}, {"affordEluge", "always"}, {"affordCostNow", "always"}, {"affordPlainPrice", "always"},
    };

    static void run(String name) throws Exception {
        switch (name) {
            case "affordChangers" -> changers();
            case "affordStackCosts" -> stackCosts();
            case "affordSacrifice" -> sacrifice();
            case "affordHelpers" -> helpers();
            case "affordBigBoard" -> bigBoard();
            case "affordXTargets" -> xTargets();
            case "affordXMax" -> xMax();
            case "affordArtisans" -> artisans();
            case "affordEmergeAssist" -> emergeAssist();
            case "affordCommander" -> commander();
            case "affordCompanion" -> companion();
            case "affordStopped" -> stopped();
            case "affordNoMana" -> noMana();
            case "affordAnyColour" -> anyColour();
            case "affordDungeonLands" -> dungeonLands();
            case "affordOneAnswer" -> oneAnswer();
            case "affordWaterbendX" -> RowsEngineTests.patched(RowsAffordTests::waterbendX, "c/crashing_wave");
            case "affordAdventureLands" -> adventureLands();
            case "affordTeamAssist" -> teamAssist();
            case "affordEmergeOnce" -> emergeOnce();
            case "affordDivideCounters" -> divideCounters();
            case "affordEmergeUrza" -> emergeUrza();
            case "affordTurnEnds" -> turnEnds();
            case "affordFilterLands" -> filterLands();
            case "affordHiddenMana" -> hiddenMana();
            case "affordOutlet" -> outlet();
            case "affordEluge" -> eluge();
            case "affordCostNow" -> costNow();
            case "affordPlainPrice" -> plainPrice();
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }

    // ------------------------------------------------------------------ harness

    /** Failed checks of one test, so one run shows them all. */
    private static final class Checks {
        final List<String> bad = new ArrayList<>();
        void is(boolean ok, String what) { System.out.println("  " + (ok ? "ok   " : "WRONG") + ": " + what); if (!ok) bad.add(what); }
        void done() { LiveTests.check(bad.isEmpty(), bad.size() + " wrong: " + String.join(" / ", bad)); }
    }

    private static List<String> board(String... lines) {
        List<String> b = new ArrayList<>(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true", "p0life=20", "p1life=20",
                "p0hand=", "p1hand=", "p0battlefield=", "p1battlefield=Mountain", "p0library=" + BoardsQaTests.many("Island", 12), "p1library=" + BoardsQaTests.many("Mountain", 12)));
        for (String l : lines) { String k = l.substring(0, l.indexOf('=') + 1); b.removeIf(x -> x.startsWith(k)); b.add(l); }
        return b;
    }

    /**
     * With Arid Mesa on your side: a play that is always there, costs no mana and makes none. Without it a main phase in which
     * nothing can be paid (or nothing is offered) is passed without a question, and a right answer looks like a broken test.
     */
    private static List<String> withPlay(List<String> board) {
        List<String> b = new ArrayList<>();
        for (String l : board) b.add(!l.startsWith("p0battlefield=") ? l : l + (l.endsWith("=") ? "" : ";") + "Arid Mesa");
        return b;
    }

    /** Smart stops in look(): on as at the table, off for plainPrice(). */
    private static boolean smart = true;

    /** Your seat as at the table, but no turn ends by itself. */
    private static HuntStopsTests.Seat seat(Function<JsonObject, JsonObject> brain) { return new HuntStopsTests.Seat(smart ? "{'autoEndTurn':false}" : "{'enabled':false}", brain); }

    private static JsonObject go(boolean cmd, List<String> board, int seconds, BoardsQaTests.Bot you, BoardsQaTests.Bot opp) throws Exception {
        List<LiveGame.Seat> seats = new ArrayList<>();
        BoardsQaTests.Bot[] bots = { you, opp };
        for (int i = 0; i < 2; i++) {
            Channel ch = null;
            if (bots[i] != null) {
                QueueChannel[] pair = QueueChannel.pair();
                LiveTests.runClient(pair[1], bots[i]);
                bots[i].server = pair[0];
                bots[i].measureEvery = 1000000;
                ch = pair[0];
            }
            seats.add(new LiveGame.Seat(i == 0 ? "You" : "Opponent", cmd ? (i == 0 ? LiveTests.MUTANT_MENACE : LiveTests.FANTASTIC_FOUR) : i == 0 ? "mono-green.dck" : "mono-red.dck", ch));
        }
        JsonObject r = LiveGame.play(LiveTests.decksDir(), seats, 7, board, cmd ? forge.game.GameType.Commander : forge.game.GameType.Constructed, 3, seconds);
        Thread.sleep(100);
        return r;
    }

    private static boolean mine(JsonObject d) {
        return BoardsQaTests.is(d, "priority") && BoardsQaTests.stackEmpty(d) && BoardsQaTests.turn(d) == 1 && BoardsQaTests.phase(d).equals("MAIN1");
    }

    /** The first question of your main phase; with setup: after it ran and an Ornithopter was cast (so the options are fresh). */
    private static JsonObject look(boolean cmd, Consumer<Player> setup, BoardsQaTests.Bot opp, String... lines) throws Exception {
        JsonObject[] out = { null };
        boolean[] ready = { setup == null };
        BoardsQaTests.Bot[] me = { null };
        me[0] = seat(d -> {
            if (!mine(d)) return null;
            if (!ready[0]) {
                ready[0] = true;
                setup.accept(Decider.forChannel(me[0].server).player());
                return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Cast Ornithopter"));
            }
            out[0] = d;
            return BoardsQaTests.concede();
        });
        go(cmd, withPlay(board(lines)), 40, me[0], opp);
        LiveTests.check(out[0] != null, "your main phase was asked: " + String.join(", ", lines));
        LiveTests.check((out[0].has("smartStops") && out[0].getAsJsonObject("smartStops").get("enabled").getAsBoolean()) == smart && option(out[0], "Activate Arid Mesa") != null,
                "asked with smart stops " + (smart ? "on" : "off") + ", and with the play that is always there: " + String.join(", ", lines));
        return out[0];
    }

    private static JsonObject look(String... lines) throws Exception { return look(false, null, null, lines); }

    private static JsonObject option(JsonObject d, String label) {
        for (JsonElement e : d.getAsJsonArray("options")) if (ScriptPolicy.str(e.getAsJsonObject(), "label").startsWith(label)) return e.getAsJsonObject();
        return null;
    }

    /**
     * "yes" (offered, affordable), "maybe: reason", "no: reason", or "-" (not offered). With several ways to cast it the card
     * reads as at the table (decide.js, where the hand is marked): one way that can be paid is enough for yes, one "maybe" for maybe.
     */
    private static String says(JsonObject d, String label) {
        String best = "-";
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (!ScriptPolicy.str(o, "label").startsWith(label)) continue;
            if (!o.has("affordable") || o.get("affordable").getAsBoolean()) return "yes";
            if (best.equals("-") || (best.startsWith("no") && o.get("maybe").getAsBoolean())) best = (o.get("maybe").getAsBoolean() ? "maybe: " : "no: ") + ScriptPolicy.str(o, "reason");
        }
        return best;
    }

    /** What the table says about casting it; a board that never asked is one wrong answer, and the boards after it still run. */
    private static String cast(String card, String... lines) throws Exception {
        try {
            return says(look(lines), "Cast " + card);
        } catch (AssertionError e) {
            return "(" + e.getMessage() + ")";
        }
    }

    /** What came of casting (or activating) this and pressing Auto. */
    private static final class Paid { JsonObject pay, after, number; boolean cast; int pays; List<String> asked = new ArrayList<>(); final List<String> notes = new ArrayList<>(); }

    /** Picks the option, chooses X (null: the most it says), aims at `target`, answers `pick` when offered, presses Auto. */
    private static Paid auto(String label, Integer x, String target, String pick, String... lines) throws Exception {
        Paid r = new Paid();
        BoardsQaTests.Bot b = seat(d -> {
            String k = ScriptPolicy.str(d, "kind");
            if (!r.cast) {
                int id = mine(d) ? idOf(d, label) : -1;
                if (id < 0) return mine(d) ? BoardsQaTests.concede() : null;
                r.cast = true;
                return BoardsQaTests.pick(d, id);
            }
            if (k.equals("priority")) { if (!BoardsQaTests.stackEmpty(d)) return null; r.after = d; return BoardsQaTests.concede(); }
            r.asked.add(k + ": " + ScriptPolicy.str(d, "prompt"));
            if (r.asked.size() > 40) return BoardsQaTests.concede();
            if (d.has("affordableMax") && r.number == null) {
                r.number = d;
                return BoardsQaTests.number(d, x != null ? x : d.get("affordableMax").getAsInt());
            }
            if (k.equals("payMana")) {
                if (r.pay == null) r.pay = d;
                r.pays++;
                int a = BoardsQaTests.opt(d, "Auto");
                return BoardsQaTests.pick(d, a >= 0 && r.pays < 6 ? a : BoardsQaTests.opt(d, "Cancel"));
            }
            for (String want : new String[] { target, pick }) {
                int id = want == null ? -1 : BoardsQaTests.opt(d, want);
                if (id >= 0) return BoardsQaTests.pick(d, id);
            }
            return null;
        });
        go(false, withPlay(board(lines)), 40, b, null);
        if (!r.cast) r.asked.add("never offered: " + label);
        for (JsonObject m : b.kept) r.notes.add(m.toString());
        return r;
    }

    private static int idOf(JsonObject d, String label) { JsonObject o = option(d, label); return o == null ? -1 : o.get("id").getAsInt(); }

    private static boolean resolved(Paid r, String zone, String card) { return r.after != null && MechanicsQaTests.count(r.after, "You", zone, card) == 1; }

    private static int life(Paid r) { return r.after == null ? -1 : BoardsQaTests.player(r.after.getAsJsonObject("state"), "You").get("life").getAsInt(); }

    // ------------------------------------------------------------------ PC-8, B-40

    private static void changers() throws Exception {
        Checks c = new Checks();
        String s = cast("Colossal Dreadmaw", "p0battlefield=Forest;Forest", "p0hand=Colossal Dreadmaw", "p1battlefield=Mirari's Wake;Forest");
        c.is(s.startsWith("no: Not enough mana"), "an opponent's Mirari's Wake doesn't make your two Forests unsure: " + s);
        s = cast("Trained Armodon", "p0battlefield=Mirari's Wake;Forest;Forest", "p0hand=Trained Armodon");
        c.is(s.equals("yes") || s.startsWith("maybe"), "your own Mirari's Wake still counts: " + s);
        s = cast("Grave Titan", "p0battlefield=Caged Sun|ChosenColor:black;Swamp;Swamp;Swamp", "p0hand=Grave Titan");
        c.is(s.equals("yes") || s.startsWith("maybe"), "Caged Sun and three Swamps: Grave Titan is never a flat no: " + s);
        HuntStopsTests.Seat you = new HuntStopsTests.Seat("{'autoEndTurn':true}", d -> null);
        go(false, board("p0battlefield=Caged Sun|ChosenColor:black;Swamp;Swamp;Swamp", "p0hand=Grave Titan"), 30, you, new BoardsQaTests.Bot(d -> null));
        you.show("Caged Sun, three Swamps, Grave Titan");
        c.is(you.asked("T1 MAIN1"), "and the turn isn't skipped");
        HuntStopsTests.Seat idle = new HuntStopsTests.Seat("{'autoEndTurn':true}", d -> null);
        go(false, board("p0battlefield=Forest;Forest", "p0hand=Colossal Dreadmaw", "p1battlefield=Mirari's Wake;Forest"), 30, idle, new BoardsQaTests.Bot(d -> null));
        idle.show("an opponent's Mirari's Wake");
        c.is(!idle.asked("T1 MAIN1") && idle.told("\"idle\":true,\"turn\":1,"), "with the opponent's Wake your turn still ends by itself (and says so)");
        c.done();
    }

    // ------------------------------------------------------------------ PC-10f, PC-10a

    private static void stackCosts() throws Exception {
        Checks c = new Checks();
        String s = cast("Heroic Intervention", "p0battlefield=Witherbloom, the Balancer;Trinisphere;Forest", "p0hand=Heroic Intervention");
        c.is(s.startsWith("no"), "Witherbloom with Trinisphere: one Forest isn't enough: " + s);
        s = cast("Heroic Intervention", "p0battlefield=Witherbloom, the Balancer;Trinisphere;Forest;Forest;Forest", "p0hand=Heroic Intervention");
        c.is(s.equals("yes"), "with three Forests it is: " + s);
        s = cast("Heroic Intervention", "p0battlefield=Witherbloom, the Balancer;Trinisphere|Tapped;Forest", "p0hand=Heroic Intervention");
        c.is(s.equals("yes"), "a tapped Trinisphere does nothing: one Forest: " + s);
        String[] krrik = { "p0battlefield=K'rrik, Son of Yawgmoth", "p0hand=Beseech the Queen" };
        s = cast("Beseech the Queen", krrik);
        c.is(s.equals("yes"), "K'rrik pays Beseech the Queen's {2/B} with life: " + s);
        Paid r = auto("Cast Beseech the Queen", null, null, "Island", krrik);
        c.is(resolved(r, "graveyard", "Beseech the Queen") && life(r) == 14, "and Auto casts it for 6 life: " + life(r) + " " + r.asked);
        s = cast("Beseech the Queen", "p0battlefield=Grizzly Bears", "p0hand=Beseech the Queen");
        c.is(s.startsWith("no"), "without K'rrik it isn't: " + s);
        c.done();
    }

    // ------------------------------------------------------------------ PC-6, PC-17

    private static final String TREASURE = "T:c_a_treasure_sac";

    private static void sacrifice() throws Exception {
        Checks c = new Checks();
        // CR 601.2g-h: mana is made first, then the costs are paid. A Treasure makes mana by being sacrificed, so it can't also be
        // the artifact sacrificed for the cost: {1}{B} and a sacrifice take three of them
        String s = cast("Deadly Dispute", "p0battlefield=" + BoardsQaTests.many(TREASURE, 2), "p0hand=Deadly Dispute");
        c.is(s.startsWith("no"), "Deadly Dispute with two Treasures and nothing else: " + s);
        s = cast("Costly Plunder", "p0battlefield=" + TREASURE + ";Lotus Petal", "p0hand=Costly Plunder");
        c.is(s.startsWith("no"), "Costly Plunder with a Treasure and a Lotus Petal: " + s);
        s = cast("Deadly Dispute", "p0battlefield=" + BoardsQaTests.many(TREASURE, 3), "p0hand=Deadly Dispute");
        c.is(s.equals("yes"), "three Treasures are enough: " + s);
        s = cast("Deadly Dispute", "p0battlefield=" + BoardsQaTests.many(TREASURE, 2) + ";Grizzly Bears", "p0hand=Deadly Dispute");
        c.is(s.equals("yes"), "two Treasures and a creature to sacrifice: " + s);
        s = cast("Costly Plunder", "p0battlefield=Swamp;" + TREASURE + ";Lotus Petal", "p0hand=Costly Plunder");
        c.is(s.equals("yes"), "a Swamp, a Treasure and a Petal: " + s);
        // Fatal Grudge is {B}{R} and a nonland permanent: one Treasure is the sacrifice, so the Guide must make {B} or {R}
        for (String guide : new String[] { "Elvish Spirit Guide", "Simian Spirit Guide" }) {
            s = cast("Fatal Grudge", "p0battlefield=" + BoardsQaTests.many(TREASURE, 2), "p0hand=Fatal Grudge;" + guide);
            c.is(guide.startsWith("Simian") ? s.equals("yes") : s.startsWith("no"), "Fatal Grudge with two Treasures and " + guide + " in hand: " + s);
        }
        c.done();
    }

    // ------------------------------------------------------------------ PC-7a, PC-7b, B-5, A-103

    private static void helpers() throws Exception {
        Checks c = new Checks();
        String five = "Ornithopter;Ornithopter;Ornithopter;Grizzly Bears;Grizzly Bears";
        String s = cast("Benevolent River Spirit", "p0battlefield=Island;Island;" + five, "p0hand=Benevolent River Spirit");
        c.is(s.equals("yes"), "Waterbend {5} as an extra cost, five things to tap: " + s);
        s = cast("Benevolent River Spirit", "p0battlefield=Island;Island;Ornithopter;Ornithopter;Ornithopter;Grizzly Bears", "p0hand=Benevolent River Spirit");
        c.is(s.startsWith("no"), "with four things to tap it isn't: " + s);
        JsonObject k = look("p0battlefield=Katara, Water Tribe's Hope;Ornithopter;Ornithopter");
        c.is(says(k, "Activate Katara").equals("yes"), "Katara's Waterbend {X} with two Ornithopters: " + says(k, "Activate Katara"));
        s = cast("Nature's Rhythm", "p0battlefield=Forest;Forest;Forest;Forest;Hill Giant", "p0graveyard=Nature's Rhythm");
        c.is(s.equals("yes"), "Harmonize {X}{G}{G}{G}{G} with four Forests and a creature to tap: " + s);
        s = cast("Nature's Rhythm", "p0battlefield=Forest;Forest;Forest;Hill Giant", "p0graveyard=Nature's Rhythm");
        c.is(s.startsWith("no") || s.startsWith("maybe"), "with three Forests it's shown, but isn't payable: " + s);
        // on the opponent's turn, a Lightning Bolt aimed at you
        for (int creatures : new int[] { 4, 2 }) {
            JsonObject[] at = { null };
            BoardsQaTests.Bot you = new BoardsQaTests.Bot(d -> {
                if (!BoardsQaTests.is(d, "priority") || BoardsQaTests.stackEmpty(d)) return null;
                at[0] = d;
                return BoardsQaTests.concede();
            });
            BoardsQaTests.Bot opp = new BoardsQaTests.Bot(HuntStopsTests.casts("Lightning Bolt>You"));
            go(false, withPlay(board("activeplayer=p1", "p0battlefield=" + BoardsQaTests.many("Savannah Lions", creatures), "p0hand=Clever Concealment", "p1hand=Lightning Bolt", "p1battlefield=Mountain;Craw Wurm;Craw Wurm")), 40, you, opp);
            String g = at[0] == null ? "not asked" : says(at[0], "Cast Clever Concealment");
            c.is(creatures == 4 ? g.equals("yes") : g.startsWith("no:") || g.startsWith("maybe:"), "Clever Concealment ({2}{W}{W}, convoke) with " + creatures + " white creatures on the opponent's turn: " + g);
        }
        c.done();
    }

    // ------------------------------------------------------------------ ST-11

    private static void bigBoard() throws Exception {
        long[] ms = { -1 };
        java.util.Set<String> scanned = new java.util.TreeSet<>();
        BoardsQaTests.Bot[] me = { null };
        me[0] = new BoardsQaTests.Bot(d -> {
            if (!BoardsQaTests.is(d, "priority")) return null;
            try {   // the game thread waits for this answer: time the scan that runs at every priority
                BridgeController bc = (BridgeController) Decider.forChannel(me[0].server).player().getController();
                java.lang.reflect.Method m = BridgeController.class.getDeclaredMethod("playableAbilities");
                m.setAccessible(true);
                long t = System.nanoTime();
                Object list = m.invoke(bc);
                ms[0] = (System.nanoTime() - t) / 1_000_000;
                for (Object p : (List<?>) list) scanned.add(((BridgeController.Playable) p).sa().getHostCard().getName());
            } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
            return BoardsQaTests.concede();
        });
        String many = BoardsQaTests.many("Grizzly Bears", 20) + ";" + BoardsQaTests.many("Hill Giant", 20);
        go(false, board("activeplayer=p1", "p0hand=Chord of Calling;Stoke the Flames;Clever Concealment;Giant Growth;Elder Deep-Fiend", "p0battlefield=Forest;Forest;Forest;Mountain;" + many,
                "p1battlefield=Mountain;" + many), 120, me[0], new BoardsQaTests.Bot(d -> null));
        System.out.println("  one scan with three convoke cards, an emerge card and 40 creatures on each side: " + ms[0] + " ms");
        LiveTests.check(scanned.containsAll(List.of("Chord of Calling", "Stoke the Flames", "Clever Concealment", "Elder Deep-Fiend")), "all three convoke cards and the emerge card were looked at: " + scanned);
        LiveTests.check(ms[0] >= 0 && ms[0] < 1500, "one priority's scan is quick: " + ms[0] + " ms");
    }

    // ------------------------------------------------------------------ Crashing Wave, Hama (waterbend X)

    private static Paid wave(int x, List<String> targets, List<String> stun, String... lines) throws Exception { return divide("Crashing Wave", x, targets, stun, lines); }

    /** Casts this card: X, these targets, every Ornithopter tapped to help, counters on these creatures, always as many as are offered. */
    private static Paid divide(String card, int x, List<String> targets, List<String> stun, String... lines) throws Exception {
        Paid r = new Paid();
        int[] aimed = { 0 };
        BoardsQaTests.Bot b = seat(d -> {
            String k = ScriptPolicy.str(d, "kind");
            if (!r.cast) {
                int id = mine(d) ? idOf(d, "Cast " + card) : -1;
                if (id < 0) return mine(d) ? BoardsQaTests.concede() : null;
                r.cast = true;
                return BoardsQaTests.pick(d, id);
            }
            if (k.equals("priority")) { if (!BoardsQaTests.stackEmpty(d)) return null; r.after = d; return BoardsQaTests.concede(); }
            r.asked.add(k + ": " + ScriptPolicy.str(d, "prompt"));
            if (r.asked.size() > 40) return BoardsQaTests.concede();
            if (d.has("affordableMax") && r.number == null) { r.number = d; return BoardsQaTests.number(d, x); }
            if (k.equals("target")) return BoardsQaTests.pick(d, aimed[0] < targets.size() ? BoardsQaTests.opt(d, targets.get(aimed[0]++)) : BoardsQaTests.okButton(d));
            if (k.equals("convoke")) {
                for (JsonElement e : d.getAsJsonArray("options")) {
                    JsonObject o = e.getAsJsonObject();
                    if (ScriptPolicy.str(o, "label").contains("Ornithopter") && !o.has("selected")) return BoardsQaTests.pick(d, o.get("id").getAsInt());
                }
                return BoardsQaTests.pick(d, BoardsQaTests.okButton(d));
            }
            if (k.equals("payMana")) { r.pays++; return BoardsQaTests.pick(d, BoardsQaTests.opt(d, r.pays < 6 ? "Auto" : "Cancel")); }
            if (aimed[0] < targets.size() && BoardsQaTests.opt(d, targets.get(aimed[0])) >= 0) return BoardsQaTests.pick(d, BoardsQaTests.opt(d, targets.get(aimed[0]++)));   // a target in a graveyard
            int[] ids = stun.stream().mapToInt(n -> BoardsQaTests.opt(d, n)).toArray();
            if (java.util.Arrays.stream(ids).allMatch(i -> i >= 0)) return BoardsQaTests.pick(d, ids);
            int most = -1;
            List<String> numbers = new ArrayList<>();
            for (JsonElement e : d.getAsJsonArray("options")) {
                String l = ScriptPolicy.str(e.getAsJsonObject(), "label");
                if (l.matches("\\d+")) { numbers.add(l); most = e.getAsJsonObject().get("id").getAsInt(); }
            }
            if (most >= 0) { r.notes.add(String.join(" ", numbers)); return BoardsQaTests.pick(d, most); }
            return null;
        });
        go(false, withPlay(board(lines)), 40, b, null);
        if (!r.cast) r.asked.add("never offered: Cast " + card);
        return r;
    }

    /** The counters of this kind on this card after it resolved; -1: not there. */
    private static int counters(JsonObject d, String player, String name, String kind) {
        if (d != null) for (JsonElement e : BoardsQaTests.player(d.getAsJsonObject("state"), player).getAsJsonArray("battlefield")) {
            JsonObject o = e.getAsJsonObject();
            if (!name.equals(ScriptPolicy.str(o, "name"))) continue;
            if (o.has("counters")) for (var c : o.getAsJsonObject("counters").entrySet()) if (c.getKey().equalsIgnoreCase(kind)) return c.getValue().getAsInt();
            return 0;
        }
        return -1;
    }

    /** "tapped, 2 stun" for this card after it resolved. */
    private static String look(Paid r, String player, String name) {
        if (r.after == null) return "(never resolved)";
        for (JsonElement e : BoardsQaTests.player(r.after.getAsJsonObject("state"), player).getAsJsonArray("battlefield")) {
            JsonObject o = e.getAsJsonObject();
            if (!name.equals(ScriptPolicy.str(o, "name"))) continue;
            int stun = 0;
            if (o.has("counters")) for (var c : o.getAsJsonObject("counters").entrySet()) if (c.getKey().equalsIgnoreCase("stun")) stun = c.getValue().getAsInt();
            return (o.get("tapped").getAsBoolean() ? "tapped" : "untapped") + ", " + stun + " stun";
        }
        return "(gone)";
    }

    /** An AI with Crashing Wave and a good board for it: it may hold the card, but a cast must be a real one, and the turn goes on. */
    private static void aiWave(Checks c) throws Exception {
        JsonObject[] after = { null };
        boolean[] next = { false };
        BoardsQaTests.Bot you = new BoardsQaTests.Bot(d -> {
            if (!BoardsQaTests.is(d, "priority")) return null;
            if (BoardsQaTests.turn(d) >= 2) { next[0] = true; return BoardsQaTests.concede(); }
            if (after[0] == null && MechanicsQaTests.count(d, "Opponent", "graveyard", "Crashing Wave") == 1) after[0] = d;
            return null;
        });
        go(false, board("activeplayer=p1", "p1hand=Crashing Wave", "p1battlefield=" + BoardsQaTests.many("Island", 6) + ";Trained Armodon;War Mammoth;Ornithopter;Ornithopter",
                "p1library=" + BoardsQaTests.many("Island", 12), "p0battlefield=Forest;Craw Wurm;Hill Giant"), 60, you, null);
        int mine = Math.max(0, counters(after[0], "You", "Craw Wurm", "stun")) + Math.max(0, counters(after[0], "You", "Hill Giant", "stun"));
        System.out.println("  the AI " + (after[0] == null ? "held Crashing Wave" : "cast Crashing Wave: " + mine + " stun counters on your creatures"));
        c.is(next[0], "the AI's turn with Crashing Wave in hand came to its end");
        c.is(after[0] == null || (mine == 3 && counters(after[0], "Opponent", "Trained Armodon", "stun") == 0 && counters(after[0], "Opponent", "War Mammoth", "stun") == 0),
                "the AI held it, or put its three counters on your creatures: " + mine);
    }

    /**
     * Invoke Justice: "distribute four +1/+1 counters among any number of creatures and/or Vehicles": each chosen one gets at
     * least one (CR 601.2d, for the choice made on resolution 608.2d). The table's name for the counter is "+1/+1", not "P1P1".
     */
    private static void divideCounters() throws Exception {
        Checks c = new Checks();
        String[] lines = { "p0hand=Invoke Justice", "p0battlefield=" + BoardsQaTests.many("Plains", 5) + ";Craw Wurm;Hill Giant", "p0graveyard=Grizzly Bears" };
        String[][] want = { { "Craw Wurm", "Hill Giant", "Grizzly Bears", "2 1 1", "1 2" }, { "Craw Wurm", "Hill Giant", "", "3 1 0", "1 2 3" }, { "Craw Wurm", "", "", "4 0 0", "" } };
        for (String[] w : want) {
            List<String> on = new ArrayList<>();
            for (int i = 0; i < 3; i++) if (!w[i].isEmpty()) on.add(w[i]);
            Paid r = divide("Invoke Justice", 0, List.of("Grizzly Bears", "You"), on, lines);
            String got = counters(r.after, "You", "Craw Wurm", "+1/+1") + " " + counters(r.after, "You", "Hill Giant", "+1/+1") + " " + counters(r.after, "You", "Grizzly Bears", "+1/+1");
            c.is(got.equals(w[3]) && String.join(" / ", r.notes).equals(w[4]), "four counters on " + on + ", the most each time: " + got + ", offered " + r.notes + " " + r.asked);
        }
        c.done();
    }

    private static void waterbendX() throws Exception {
        Checks c = new Checks();
        Paid r = wave(2, List.of("Craw Wurm", "Hill Giant"), List.of("Craw Wurm", "Grizzly Bears"), "p0hand=Crashing Wave", "p0battlefield=Island;Island;Ornithopter;Ornithopter",
                "p1battlefield=Mountain;Craw Wurm;Hill Giant;Trained Armodon;Grizzly Bears|Tapped");
        c.is(r.number != null && r.number.get("affordableMax").getAsInt() == 2, "Crashing Wave asks for X, and says up to 2: " + r.asked);
        c.is(resolved(r, "graveyard", "Crashing Wave") && look(r, "You", "Ornithopter").startsWith("tapped"), "it resolves, paid by tapping the Ornithopters: " + r.asked);
        List<String> tap = r.asked.stream().filter(q -> q.startsWith("convoke: ")).map(q -> q.replaceFirst("(?s).*(You may select up to -?\\d+ more).*", "$1")).toList();
        c.is(tap.equals(List.of("You may select up to 2 more", "You may select up to 1 more", "You may select up to 0 more")), "the tap question counts what is left: " + tap);
        c.is(look(r, "Opponent", "Craw Wurm").equals("tapped, 2 stun") && look(r, "Opponent", "Hill Giant").equals("tapped, 0 stun") && look(r, "Opponent", "Grizzly Bears").equals("tapped, 1 stun")
                && look(r, "Opponent", "Trained Armodon").equals("untapped, 0 stun"), "X = 2 taps the two targets, and three counters go on two of the tapped creatures: Wurm " + look(r, "Opponent", "Craw Wurm")
                + "; Giant " + look(r, "Opponent", "Hill Giant") + "; Bears " + look(r, "Opponent", "Grizzly Bears") + "; Armodon " + look(r, "Opponent", "Trained Armodon"));
        c.is(r.notes.equals(List.of("1 2")), "with two creatures the first may get one or two, never all three: " + r.notes);
        r = wave(2, List.of("Craw Wurm", "Hill Giant"), List.of("Craw Wurm", "Hill Giant", "Grizzly Bears"), "p0hand=Crashing Wave", "p0battlefield=Island;Island;Ornithopter;Ornithopter",
                "p1battlefield=Mountain;Craw Wurm;Hill Giant;Trained Armodon;Grizzly Bears|Tapped");
        c.is(counters(r.after, "Opponent", "Craw Wurm", "stun") == 1 && counters(r.after, "Opponent", "Hill Giant", "stun") == 1 && counters(r.after, "Opponent", "Grizzly Bears", "stun") == 1 && r.notes.isEmpty(),
                "with three creatures each gets one, and nothing is asked: " + r.notes + " " + r.asked);
        r = wave(0, List.of(), List.of("Grizzly Bears"), "p0hand=Crashing Wave", "p0battlefield=Island;Island", "p1battlefield=Mountain;Hill Giant|Tapped;Craw Wurm|Tapped;Grizzly Bears|Tapped;Trained Armodon");
        c.is(look(r, "Opponent", "Grizzly Bears").equals("tapped, 3 stun") && look(r, "Opponent", "Hill Giant").equals("tapped, 0 stun") && look(r, "Opponent", "Trained Armodon").equals("untapped, 0 stun"),
                "X = 0 still works, and all three counters may go on one creature: " + look(r, "Opponent", "Grizzly Bears") + " " + r.asked);
        aiWave(c);
        // Hama: the exiled card costs waterbend {its mana value}: Hama and two Ornithopters are three things to tap
        for (int help : new int[] { 2, 1 }) {
            r = auto("Cast Hama", null, "Opponent", "Divination", "p0hand=Hama, the Bloodbender", "p0battlefield=" + BoardsQaTests.many("Swamp", 5) + ";" + BoardsQaTests.many("Ornithopter", help),
                    "p1library=" + BoardsQaTests.many("Divination", 12));
            String s = r.after == null ? "(no question after it)" : says(r.after, "Cast Divination");
            c.is(help == 2 ? s.equals("yes") : s.startsWith("no:") || s.startsWith("maybe:"), "Hama and " + help + " Ornithopters, tapped out: the exiled Divination: " + s + " " + r.asked);
        }
        c.done();
    }

    // ------------------------------------------------------------------ PC-9

    private static void xTargets() throws Exception {
        Checks c = new Checks();
        String isl = "Island;Island;Island";
        c.is(cast("Repeal", "p0battlefield=" + isl, "p0hand=Repeal").equals("-"), "Repeal with no nonland permanent isn't offered");
        c.is(cast("Spell Blast", "p0battlefield=" + isl, "p0hand=Spell Blast").equals("-"), "Spell Blast with an empty stack isn't offered");
        JsonObject[] at = { null };
        BoardsQaTests.Bot you = new BoardsQaTests.Bot(d -> {
            if (!BoardsQaTests.is(d, "priority") || BoardsQaTests.stackEmpty(d)) return null;
            at[0] = d;
            return BoardsQaTests.concede();
        });
        go(false, withPlay(board("activeplayer=p1", "p0battlefield=" + isl, "p0hand=Spell Blast", "p1hand=Grizzly Bears", "p1battlefield=Forest;Forest")), 40, you, new BoardsQaTests.Bot(HuntStopsTests.casts("Grizzly Bears")));
        c.is(at[0] != null && says(at[0], "Cast Spell Blast").equals("yes"), "Spell Blast with a two-drop on the stack is: " + (at[0] == null ? "not asked" : says(at[0], "Cast Spell Blast")));
        c.is(cast("Repeal", "p0battlefield=" + isl, "p0hand=Repeal", "p1battlefield=Mountain;Craw Wurm").equals("-"), "Repeal with only a six-drop and three Islands isn't offered");
        String s = cast("Repeal", "p0battlefield=" + isl, "p0hand=Repeal", "p1battlefield=Mountain;Grizzly Bears");
        c.is(s.equals("yes"), "Repeal with Grizzly Bears out is: " + s);
        Paid r = auto("Cast Repeal", 1, "Grizzly Bears", null, "p0battlefield=" + isl, "p0hand=Repeal", "p1battlefield=Mountain;Grizzly Bears");
        String xs = r.number == null ? "not asked" : r.number.get("options").toString();
        c.is(xs.contains("\"label\":\"2\"") && !xs.contains("\"label\":\"1\"") && !xs.contains("\"label\":\"3\"") && resolved(r, "graveyard", "Repeal"), "X = 1 has no target: only 2 is offered, and Repeal is still cast: " + xs);
        r = auto("Cast Repeal", 2, "Grizzly Bears", null, "p0battlefield=" + isl, "p0hand=Repeal", "p1battlefield=Mountain;Grizzly Bears");
        c.is(resolved(r, "graveyard", "Repeal") && !r.notes.toString().contains("nothing to target"), "X = 2 returns the Bears");
        c.done();
    }

    // ------------------------------------------------------------------ A-85, A-104, PC-7b

    private static void xMax() throws Exception {
        Checks c = new Checks();
        String[][] rows = {   // option, the most it should say, your battlefield, your hand
            { "Cast Torment of Hailfire", "22", "Nyxbloom Ancient;" + BoardsQaTests.many("Swamp", 8), "Torment of Hailfire" },
            { "Cast Chord of Calling", "3", "Forest;Forest;Forest;Hill Giant;Hill Giant;Hill Giant", "Chord of Calling" },
            { "Activate Katara", "2", "Katara, Water Tribe's Hope|Tapped;Ornithopter;Ornithopter", "" },
            { "Cast Banefire", "4", BoardsQaTests.many("Mountain", 5), "Banefire" },
            { "Cast Foggy Swamp Visions", "2", "Swamp;Swamp;Swamp;Ornithopter;Ornithopter", "Foggy Swamp Visions" },
            { "Cast Waterbender's Restoration", "2", "Island;Island;Ornithopter;Ornithopter", "Waterbender's Restoration" },
        };
        for (String[] w : rows) {
            Paid r = auto(w[0], 0, "Opponent", null, "p0battlefield=" + w[2], "p0hand=" + w[3], "p0graveyard=Grizzly Bears;Hill Giant;Craw Wurm");
            String max = r.number == null ? "not said, asked " + r.asked : r.number.get("affordableMax").getAsString();
            c.is(max.equals(w[1]), w[0] + ": you can afford up to " + max + " (should be " + w[1] + ")");
        }
        c.done();
    }

    // ------------------------------------------------------------------ A-87, A-98, PC-11, B-29

    private static void artisans() throws Exception {
        Checks c = new Checks();
        String[][] rows = {   // spell, zone it ends in, your battlefield, castable?
            { "Divination", "graveyard", "Urza, Lord High Artificer;Ornithopter;Ornithopter;Ornithopter", "yes" },
            { "Divination", "graveyard", "Urza, Lord High Artificer;Ornithopter;Ornithopter", "no" },
            { "Trained Armodon", "battlefield", "Relic of Legends;Isamaru, Hound of Konda;Isamaru, Hound of Konda;Forest", "yes" },
            { "Colossal Dreadmaw", "battlefield", "Nykthos, Shrine to Nyx;Forest;Forest;Leatherback Baloth;Leatherback Baloth", "yes" },
            { "Colossal Dreadmaw", "battlefield", "Nykthos, Shrine to Nyx;Forest;Forest;Leatherback Baloth", "no" },
            { "Trained Armodon", "battlefield", "Forest|Id:500;Overgrowth|AttachedTo:500", "yes" },
            { "Divination", "graveyard", "Forest|Id:500;Market Festival|AttachedTo:500", "yes" },
            { "Divination", "graveyard", "Forest|Id:500;Dawn's Reflection|AttachedTo:500", "yes" },
            { "Craw Wurm", "battlefield", "Forest|Id:500;Overgrowth|AttachedTo:500;Forest", "no" },
            { "Rhox War Monk", "battlefield", "Forest|Id:500;Market Festival|AttachedTo:500", "yes" },   // {G}{W}{U}: the two are different colours
            { "Rhox War Monk", "battlefield", "City of Brass|Id:500;Market Festival|AttachedTo:500", "yes" },   // the land asks for a colour too
            { "Grizzly Bears", "battlefield", "City of Brass|Id:500;Wild Growth|AttachedTo:500", "yes" },
            { "White Knight", "battlefield", "City of Brass|Id:500;Wild Growth|AttachedTo:500", "no" },   // {W}{W}, but Wild Growth: "adds an additional {G}"
            { "White Knight", "battlefield", "City of Brass|Id:500;Fertile Ground|AttachedTo:500", "yes" },   // "one mana of any color"
            // {W}{U}: Utopia Sprawl's mana is white without a question, so Fertile Ground's must be the blue one
            { "Deft Duelist", "battlefield", "Forest|Id:500;Utopia Sprawl|ChosenColor:white|AttachedTo:500;Fertile Ground|AttachedTo:500", "yes" },
            // devotion to green: Baloth {G}{G}{G} and Wild Growth {G}: {2} makes {G}{G}{G}{G}, and Wild Growth adds {G}
            { "Stampeding Rhino", "battlefield", "Nykthos, Shrine to Nyx|Id:500;Wild Growth|AttachedTo:500;Forest;Forest;Leatherback Baloth", "yes" },
            { "Colossal Dreadmaw", "battlefield", "Nykthos, Shrine to Nyx|Id:500;Wild Growth|AttachedTo:500;Forest;Forest;Leatherback Baloth", "no" },
        };
        for (String[] w : rows) {
            String[] b = { "p0battlefield=" + w[2], "p0hand=" + w[0] };
            String s = cast(w[0], b);
            c.is(w[3].equals("yes") ? s.equals("yes") : s.startsWith("no"), w[0] + " with " + w[2] + ": " + s);
            if (!w[3].equals("yes")) continue;
            Paid r = auto("Cast " + w[0], null, null, null, b);
            c.is(r.pays == 1 && r.asked.size() == 1 && resolved(r, w[1], w[0]), "and one press of Auto casts it: " + (r.pay == null ? null : r.pay.get("autoPayText")) + " " + r.asked);
        }
        // {B}{G}: the Heath, a Swamp too, makes {B}, and Fertile Ground {G}. Not a sure no (its three ways aren't all looked at)
        String leech = cast("Putrid Leech", "p0battlefield=Fetid Heath|Id:500;Fertile Ground|AttachedTo:500;Urborg, Tomb of Yawgmoth|Tapped", "p0hand=Putrid Leech");
        c.is(leech.equals("yes") || leech.startsWith("maybe"), "Putrid Leech with Fetid Heath, Fertile Ground and Urborg: " + leech);
        // Narfi: "{S}{S}{S}: Return this card from your graveyard to the battlefield tapped". Glittering Frost is snow, and so is
        // the land under it; Fertile Ground isn't
        for (String aura : new String[] { "Glittering Frost", "Fertile Ground" }) {
            String[] b = { "p0battlefield=Forest|Id:500;" + aura + "|AttachedTo:500;Snow-Covered Forest", "p0graveyard=Narfi, Betrayer King" };
            String s = says(look(b), "Activate Narfi");
            c.is(aura.startsWith("Glittering") ? s.equals("yes") : s.startsWith("no"), "Narfi's {S}{S}{S} with " + aura + ": " + s);
            if (!aura.startsWith("Glittering")) continue;
            Paid r = auto("Activate Narfi", null, null, null, b);
            c.is(resolved(r, "battlefield", "Narfi, Betrayer King"), "and Auto pays it: " + r.asked);
        }
        List<String> hand = byHand("Forest", "p0battlefield=Forest|Id:500;Market Festival|AttachedTo:500", "p0hand=Divination");
        c.is(hand.size() > 1 && hand.get(1).startsWith("divide: Market Festival"), "tapped by hand, you still say which two colours Market Festival adds: " + hand);
        c.done();
    }

    /** Casts Divination and taps this land by hand, not with Auto: the questions asked. */
    private static List<String> byHand(String land, String... lines) throws Exception {
        List<String> asked = new ArrayList<>();
        boolean[] cast = { false };
        BoardsQaTests.Bot b = seat(d -> {
            String k = ScriptPolicy.str(d, "kind");
            if (k.equals("priority")) {
                if (cast[0]) return BoardsQaTests.concede();
                if (!mine(d)) return null;
                cast[0] = true;
                return BoardsQaTests.pick(d, idOf(d, "Cast Divination"));
            }
            if (!cast[0]) return null;   // the coin toss and the mulligan
            asked.add(k + ": " + ScriptPolicy.str(d, "prompt"));
            if (!k.equals("payMana")) return asked.size() > 6 ? BoardsQaTests.concede() : null;
            return asked.size() == 1 ? BoardsQaTests.pick(d, BoardsQaTests.opt(d, land)) : BoardsQaTests.concede();
        });
        go(false, withPlay(board(lines)), 40, b, null);
        return asked;
    }

    // ------------------------------------------------------------------ CA-19, CA-10

    private static void emergeAssist() throws Exception {
        Checks c = new Checks();
        String s = cast("Elder Deep-Fiend", "p0battlefield=Island;Island;Craw Wurm", "p0hand=Elder Deep-Fiend");
        c.is(s.equals("yes"), "Elder Deep-Fiend with two Islands and Craw Wurm to emerge from: " + s);
        s = cast("Elder Deep-Fiend", "p0battlefield=Island;Island;Grizzly Bears", "p0hand=Elder Deep-Fiend");
        c.is(s.equals("no: Not enough mana (needs 3 more with emerge)"), "with Grizzly Bears it says what emerge still needs: " + s);
        s = cast("Elder Deep-Fiend", "p0battlefield=Island;Island", "p0hand=Elder Deep-Fiend");
        c.is(s.startsWith("no") && !s.contains("emerge"), "with nothing to sacrifice it's the printed cost: " + s);
        String[] huddle = { "p0battlefield=Island;Island", "p0hand=Huddle Up", "p1battlefield=Mountain;Mountain" };
        s = says(look(false, null, new BoardsQaTests.Bot(d -> null), huddle), "Cast Huddle Up");
        c.is(s.startsWith("maybe"), "Assist, a person with two Mountains across the table: " + s);
        s = says(look(huddle), "Cast Huddle Up");
        c.is(s.startsWith("no"), "Assist, only an AI player: " + s);
        s = says(look(false, null, new BoardsQaTests.Bot(d -> null), "p0battlefield=Mountain;Mountain", "p0hand=Huddle Up", "p1battlefield=Mountain;Mountain"), "Cast Huddle Up");
        c.is(s.startsWith("no"), "Assist can't pay the {U}: " + s);
        c.done();
    }

    // ------------------------------------------------------------------ CA-8, CO-4a, CO-4b, CO-9, CO-22, CO-25

    private static JsonObject cmd(int casts, String name, String... lines) throws Exception {
        List<String> all = new ArrayList<>(List.of("p0command=" + name + "|IsCommander", "p1command=Mister Fantastic|IsCommander", "p0life=40", "p1life=40", "p0hand=Ornithopter"));
        for (String l : lines) { String k = l.substring(0, l.indexOf('=') + 1); all.removeIf(x -> x.startsWith(k)); all.add(l); }
        return look(true, p -> {
            for (Card k : p.getCardsIn(ZoneType.Command)) if (k.isCommander()) for (int i = 0; i < casts; i++) p.incCommanderCast(k);
        }, null, all.toArray(new String[0]));
    }

    /** The prices of every way to cast it: "altCost or -: price". */
    private static List<String> prices(JsonObject d, String label) {
        List<String> out = new ArrayList<>();
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (ScriptPolicy.str(o, "label").startsWith(label)) out.add((o.has("altCost") ? ScriptPolicy.str(o, "altCost") : "-") + ": " + ScriptPolicy.str(o, "cost"));
        }
        return out;
    }

    private static void commander() throws Exception {
        Checks c = new Checks();
        List<String> p = prices(cmd(1, "Kolaghan, the Storm's Fury", "p0battlefield=" + BoardsQaTests.many("Mountain", 5) + ";" + BoardsQaTests.many("Swamp", 5)), "Cast Kolaghan");
        c.is(p.contains("-: {5}{B}{R}") && p.contains("Dash: {5}{B}{R}"), "Kolaghan cast once: both prices have the tax: " + p);
        p = prices(cmd(1, "Brokkos, Apex of Forever", "p0battlefield=Grizzly Bears;" + BoardsQaTests.many("Forest", 4) + ";" + BoardsQaTests.many("Swamp", 4) + ";" + BoardsQaTests.many("Island", 4)), "Cast Brokkos");
        c.is(p.stream().anyMatch(x -> x.startsWith("Mutate: {4}")) && p.contains("-: {4}{B}{G}{U}"), "Brokkos cast once: mutate has the tax too: " + p);
        p = prices(cmd(0, "Kolaghan, the Storm's Fury", "p0battlefield=" + BoardsQaTests.many("Mountain", 5) + ";" + BoardsQaTests.many("Swamp", 5)), "Cast Kolaghan");
        c.is(p.contains("-: {3}{B}{R}") && p.contains("Dash: {3}{B}{R}"), "never cast: no tax: " + p);
        p = prices(cmd(2, "Krenko, Mob Boss", "p0battlefield=Myth Unbound;" + BoardsQaTests.many("Mountain", 6)), "Cast Krenko");
        c.is(p.contains("-: {4}{R}{R}"), "Krenko cast twice with Myth Unbound: {2}{R}{R} + 4 - 2: " + p);
        // a reducer that takes off exactly the tax: the price reads like the printed one, and the tax is still sent
        for (int lands : new int[] { 4, 3 }) {
            JsonObject same = cmd(1, "Krenko, Mob Boss", "p0battlefield=Ruby Medallion;Ruby Medallion;" + BoardsQaTests.many("Mountain", lands));
            JsonObject k = option(same, "Cast Krenko");
            c.is(prices(same, "Cast Krenko").equals(List.of("-: {2}{R}{R}")) && k.has("commanderTax") && k.get("commanderTax").getAsInt() == 2,
                    "Krenko cast once with two Ruby Medallions: {2}{R}{R} + 2 - 2, tax 2: " + prices(same, "Cast Krenko") + " " + (k == null ? null : k.get("commanderTax")));
            c.is(says(same, "Cast Krenko").equals(lands == 4 ? "yes" : "no: Not enough mana (needs 1 more)"), "with " + lands + " Mountains: " + says(same, "Cast Krenko"));
        }
        JsonObject d = cmd(1, "Liesa, Shroud of Dusk", "p0battlefield=Plains;Plains;Swamp;Swamp;Swamp");
        c.is(says(d, "Cast Liesa").equals("yes") && prices(d, "Cast Liesa").contains("-: {2}{W}{W}{B}, Pay 2 life"), "Liesa cast once, five lands: " + says(d, "Cast Liesa") + " " + prices(d, "Cast Liesa"));
        JsonObject o = option(d, "Cast Liesa");
        c.is(o != null && o.has("commanderTaxLife") && o.get("commanderTaxLife").getAsInt() == 2 && !o.has("commanderTax"), "her tax is sent as life");
        d = cmd(1, "Liesa, Shroud of Dusk", "p0battlefield=Plains;Plains;Swamp;Swamp");
        c.is(says(d, "Cast Liesa").equals("no: Not enough mana (needs 1 more)"), "with four lands she's one short: " + says(d, "Cast Liesa"));
        d = cmd(1, "Liesa, Shroud of Dusk", "p0battlefield=Plains;Plains;Swamp;Swamp;Swamp", "p0life=1");
        c.is(says(d, "Cast Liesa").startsWith("no"), "at 1 life the tax can't be paid: " + says(d, "Cast Liesa"));
        d = cmd(0, "Rakdos, Lord of Riots", "p0battlefield=Swamp;Swamp;Mountain;Mountain");
        String why = "";
        for (JsonElement e : BoardsQaTests.player(d.getAsJsonObject("state"), "You").getAsJsonArray("command")) if (ScriptPolicy.str(e.getAsJsonObject(), "name").startsWith("Rakdos")) why = ScriptPolicy.str(e.getAsJsonObject(), "cantCast");
        c.is(why.contains("unless an opponent lost life this turn"), "Rakdos quotes his rule: " + why);
        c.done();
    }

    // ------------------------------------------------------------------ CO-8c

    private static void companion() throws Exception {
        Checks c = new Checks();
        for (int lands : new int[] { 2, 3 }) {
            JsonObject d = look(true, p -> {
                for (Card k : p.getCardsIn(ZoneType.Command)) if (k.getName().startsWith("Obosh")) { p.getZone(ZoneType.Command).add(Player.createCompanionEffect(k)); break; }
            }, null, "p0command=Krenko, Mob Boss|IsCommander;Obosh, the Preypiercer", "p1command=Mister Fantastic|IsCommander", "p0hand=Ornithopter", "p0battlefield=" + BoardsQaTests.many("Mountain", lands));
            String s = says(d, "Activate Obosh");
            c.is(lands == 3 ? s.equals("yes") : s.equals("no: Not enough mana (needs 1 more; it's {3} to put it into your hand)"), "Obosh as companion with " + lands + " lands: " + s);
        }
        c.done();
    }

    // ------------------------------------------------------------------ PC-20

    private static void oneAnswer() throws Exception {
        Checks c = new Checks();
        // Ashnod's Altar: "Sacrifice a creature: Add {C}{C}". Two Forests and two creatures make {G}{G}{C}{C}{C}{C}, exactly {4}{G}{G}: a
        // plain yes (CR 601.2g, 605.3a). "Maybe" was expected here once, from what ChainPay couldn't count, not from the rules
        String s = cast("Colossal Dreadmaw", "p0battlefield=Forest;Forest;Ashnod's Altar;Grizzly Bears;Grizzly Bears", "p0hand=Colossal Dreadmaw");
        c.is(s.equals("yes"), "certain: two Forests and two sacrifices are exactly {4}{G}{G}: " + s);
        s = cast("Colossal Dreadmaw", "p0battlefield=Forest;Forest;Ashnod's Altar;Grizzly Bears", "p0hand=Colossal Dreadmaw");
        c.is(s.startsWith("no: Not enough mana") || s.startsWith("maybe: Might not be enough mana"), "with one creature they make four: never a yes: " + s);
        // Doomed Traveler: "When this creature dies, create a 1/1 white Spirit creature token with flying." Sacrificed before you cast, he
        // makes {C}{C}, and his Spirit the other {C}{C} (the mana stays until the phase ends, CR 500.5). Neither Forge nor ChainPay
        // foresees the Spirit: not certain, so not a sure no
        s = cast("Colossal Dreadmaw", "p0battlefield=Forest;Forest;Ashnod's Altar;Doomed Traveler", "p0hand=Colossal Dreadmaw");
        c.is(s.startsWith("maybe: Might not be enough mana"), "not certain: the words and the flag both say so: " + s);
        // Elvish Spirit Guide ("Exile this card from your hand: Add {G}") and a Forest make two mana, and {4}{G}{G} is six: certain
        s = cast("Colossal Dreadmaw", "p0battlefield=Forest", "p0hand=Colossal Dreadmaw;Elvish Spirit Guide");
        c.is(s.equals("no: Not enough mana (needs 4 more)"), "certain, the Guide's mana counted: both say no: " + s);
        s = cast("Colossal Dreadmaw", "p0battlefield=Forest", "p0hand=Colossal Dreadmaw");
        c.is(s.equals("no: Not enough mana (needs 5 more)"), "certain: both say no: " + s);
        c.is(CastWhy.sure("Might not be enough mana (looks 2 short; no untapped source of yours makes red)").equals("Not enough mana (needs 2 more; no untapped source of yours makes red)")
                && CastWhy.sure("Might not be enough mana of the right colours").equals("Not enough mana of the right colours") && CastWhy.sure("Nothing to target").equals("Nothing to target"), "the certain wording");
        c.done();
    }

    // ------------------------------------------------------------------ CO-1b

    private static void stopped() throws Exception {
        Checks c = new Checks();
        String lands = "p0battlefield=" + BoardsQaTests.many("Mountain", 5);
        c.is(cast("Devil's Play", lands, "p0graveyard=Devil's Play").equals("yes"), "Devil's Play's flashback is offered");
        c.is(cast("Devil's Play", lands, "p0graveyard=Devil's Play", "p1battlefield=Grafdigger's Cage").equals("-"), "with Grafdigger's Cage it isn't");
        c.is(cast("Banefire", lands, "p0hand=Banefire").equals("yes"), "Banefire in hand is offered");
        c.is(cast("Banefire", lands + ";Experimental Frenzy", "p0hand=Banefire").equals("-"), "with Experimental Frenzy an X spell in hand isn't");
        String s = cast("Torment of Hailfire", "p0battlefield=" + BoardsQaTests.many("Swamp", 5), "p0hand=Torment of Hailfire", "p1battlefield=Void Winnower");
        c.is(s.equals("yes"), "a rule about mana value (Void Winnower) depends on X: still offered: " + s);
        c.done();
    }

    // ------------------------------------------------------------------ A-109

    private static void noMana() throws Exception {
        Checks c = new Checks();
        for (String cmd : new String[] { "Karn, Silver Golem", "Krenko, Mob Boss" }) {
            JsonObject d = look(true, null, null, "p0command=" + cmd + "|IsCommander", "p1command=Mister Fantastic|IsCommander", "p0battlefield=Command Tower;Arcane Signet;Mountain", "p0hand=Sol Ring");
            boolean tower = option(d, "Tap for mana: Command Tower") != null, signet = option(d, "Tap for mana: Arcane Signet") != null, land = option(d, "Tap for mana: Mountain") != null;
            boolean want = cmd.startsWith("Krenko");
            c.is(land && tower == want && signet == want, cmd + ": Command Tower " + tower + ", Arcane Signet " + signet + ", Mountain " + land);
        }
        c.done();
    }

    // ------------------------------------------------------------------ A-96

    private static void anyColour() throws Exception {
        Checks c = new Checks();
        String s = cast("Liliana of the Veil", "p0battlefield=Oath of Nissa;Forest;Forest;Forest", "p0hand=Liliana of the Veil");
        c.is(s.equals("yes"), "Oath of Nissa: a planeswalker with three Forests: " + s);
        s = cast("Divination", "p0battlefield=Oath of Nissa;Forest;Forest;Forest", "p0hand=Divination");
        c.is(s.startsWith("no"), "but not another spell: " + s);
        JsonObject d = look("p0battlefield=Agatha's Soul Cauldron;Shivan Dragon;Forest;Swamp|Id:7", "p0hand=");
        c.is(says(d, "Activate Shivan Dragon").equals("yes"), "Agatha's Soul Cauldron: Shivan Dragon's {R} with a Forest: " + says(d, "Activate Shivan Dragon"));
        d = look("p0battlefield=Shivan Dragon;Forest", "p0hand=");
        c.is(says(d, "Activate Shivan Dragon").startsWith("no"), "without the Cauldron it isn't: " + says(d, "Activate Shivan Dragon"));
        c.done();
    }

    // ------------------------------------------------------------------ D-65

    /** Runestone Caverns with this library; picks: the names to play there, in this order. */
    private static final class Caverns { final List<String> plays = new ArrayList<>(); JsonObject end; HuntStopsTests.Seat you; }

    private static Caverns caverns(String battlefield, String library, String... picks) throws Exception {
        Caverns r = new Caverns();
        int[] n = { 0 };
        r.you = seat(d -> {
            String k = ScriptPolicy.str(d, "kind");
            if (k.equals("priority")) {
                if (!mine(d)) return null;
                if (n[0]++ < 5 && option(d, "Activate Secret Door") != null) return BoardsQaTests.pick(d, idOf(d, "Activate Secret Door"));
                r.end = d;
                return BoardsQaTests.concede();
            }
            for (String room : new String[] { "Mad Mage", "Lost Level", "Goblin Bazaar", "Runestone" }) if (BoardsQaTests.opt(d, room) >= 0) return BoardsQaTests.pick(d, BoardsQaTests.opt(d, room));
            if (n[0] == 5 && !k.equals("payMana")) {
                r.plays.add(ScriptPolicy.str(d, "prompt") + " " + d.getAsJsonArray("options").size());
                if (r.plays.size() > 10) return BoardsQaTests.concede();
                for (String name : picks) if (BoardsQaTests.opt(d, name) >= 0) return BoardsQaTests.pick(d, BoardsQaTests.opt(d, name));
            }
            return null;
        });
        go(false, withPlay(board("p0battlefield=Secret Door;" + battlefield, "p0library=" + library)), 60, r.you, null);
        System.out.println("  asked in the Caverns: " + r.plays);
        return r;
    }

    private static int has(Caverns r, String zone, String name) { return r.end == null ? -1 : MechanicsQaTests.count(r.end, "You", zone, name); }

    private static void dungeonLands() throws Exception {
        Caverns r = caverns(BoardsQaTests.many("Island", 25), BoardsQaTests.many("Island", 12), "Island");
        LiveTests.check(has(r, "exile", "Island") == 1 && has(r, "battlefield", "Island") == 26, "Runestone Caverns was reached: one Island played, one still in exile");
        LiveTests.check(r.plays.size() == 1, "the second land isn't offered: " + r.plays);
        LiveTests.check(r.you.told("you can't play that land right now"), "and the player is told why");
    }

    /** One Island and one other land are exiled; the Island is played first, so the land drop is used. */
    private static void adventureLands() throws Exception {
        Checks c = new Checks();
        String lands = BoardsQaTests.many("Volcanic Island", 30), lindblum = "Lindblum, Industrial Regency";
        Caverns r = caverns(lands, BoardsQaTests.many("Island;" + lindblum, 8), "Island", "Lindblum");
        c.is(has(r, "battlefield", "Island") == 1, "the Island used the land drop: " + r.plays);
        c.is(has(r, "battlefield", "Wizard Token") + has(r, "battlefield", "Wizard") == 1 && has(r, "exile", lindblum) == 1 && has(r, "battlefield", lindblum) == 0,
                "Lindblum was still offered, and Mage Siege made its Wizard: " + r.plays);
        r = caverns(lands, BoardsQaTests.many("Island;Riverglide Pathway", 8), "Island", "Riverglide");
        c.is(has(r, "battlefield", "Island") == 1 && has(r, "exile", "Riverglide Pathway") == 1 && r.plays.size() == 1 && r.you.told("you can't play that land right now"),
                "a Pathway, a land on both sides, isn't offered: " + r.plays);
        c.done();
    }

    // ------------------------------------------------------------------ CA-10, Team battle

    /** Your first main phase in a Team battle: You and Ally against Rival1 and Rival2, all three AIs. */
    private static JsonObject team(String... lines) throws Exception { return team(false, lines); }

    /** person: your ally is a person (who answers nothing), not an AI. */
    private static JsonObject team(boolean person, String... lines) throws Exception {
        JsonObject[] out = { null };
        HuntStopsTests.Seat you = seat(d -> { if (!mine(d)) return null; out[0] = d; return BoardsQaTests.concede(); });
        List<LiveGame.Seat> seats = new ArrayList<>();
        for (String name : new String[] { "You", "Ally", "Rival1", "Rival2" })
            seats.add(new LiveGame.Seat(name, name.startsWith("Rival") ? "mono-red.dck" : "mono-green.dck", name.equals("You") ? LiveTests.connect(you) : person && name.equals("Ally") ? LiveTests.connect(new BoardsQaTests.Bot(d -> null)) : null));
        List<String> all = new ArrayList<>(List.of("p0life=30", "p1life=30", "p2life=30", "p3life=30", "p1battlefield=", "p2hand=", "p3hand=", "p2battlefield=", "p3battlefield=",
                "p2library=" + BoardsQaTests.many("Mountain", 12), "p3library=" + BoardsQaTests.many("Mountain", 12)));
        for (String l : lines) { String k = l.substring(0, l.indexOf('=') + 1); all.removeIf(x -> x.startsWith(k)); all.add(l); }
        LiveGame.play(LiveTests.decksDir(), seats, 7, withPlay(board(all.toArray(new String[0]))), forge.game.GameType.Constructed, 3, 60, Shortcuts.Options.OFF, AiStyles.Setup.NONE,
                new Formats.Spec("constructed", "team", 0, "random", "random"));
        LiveTests.check(out[0] != null, "your main phase was asked in Team battle: " + String.join(", ", lines));
        return out[0];
    }

    private static void teamAssist() throws Exception {
        Checks c = new Checks();
        String[] you = { "p0battlefield=Island;Island", "p0hand=Huddle Up" };
        String s = says(team(you[0], you[1], "p1battlefield=Mountain;Mountain"), "Cast Huddle Up");
        c.is(s.startsWith("maybe"), "Assist, an AI ally with two Mountains: " + s);
        s = says(team(you[0], you[1], "p2battlefield=Mountain;Mountain", "p3battlefield=Mountain;Mountain"), "Cast Huddle Up");
        c.is(s.startsWith("no"), "only the AI rivals have mana: " + s);
        s = says(team("p0battlefield=Mountain;Mountain", you[1], "p1battlefield=Island;Island"), "Cast Huddle Up");
        c.is(s.startsWith("no"), "an ally can't pay the {U}: " + s);
        s = says(team(true, you[0], you[1], "p1battlefield=Mountain;Mountain"), "Cast Huddle Up");
        c.is(s.startsWith("maybe"), "Assist, an ally who is a person, with two Mountains: " + s);
        s = says(team(true, you[0], you[1], "p2battlefield=Mountain;Mountain", "p3battlefield=Mountain;Mountain"), "Cast Huddle Up");
        c.is(s.startsWith("no"), "that ally has no mana, only the AI rivals do: " + s);
        s = says(team(true, "p0battlefield=Mountain;Mountain", you[1], "p1battlefield=Island;Island"), "Cast Huddle Up");
        c.is(s.startsWith("no"), "that ally can't pay the {U} either: " + s);
        c.done();
    }

    // ------------------------------------------------------------------ CA-19, Urza as the sacrifice

    private static void emergeUrza() throws Exception {
        Checks c = new Checks();
        String urza = "p0battlefield=Urza, Lord High Artificer;", hand = "p0hand=Elder Deep-Fiend";
        String s = cast("Elder Deep-Fiend", urza + BoardsQaTests.many("Ruby Medallion", 3), hand);
        c.is(s.startsWith("maybe"), "Urza is the only creature to sacrifice: only by tapping three artifacts before the cast for the {1}{U}{U} left: " + s);
        s = cast("Elder Deep-Fiend", urza + BoardsQaTests.many("Ruby Medallion", 2), hand);
        c.is(s.startsWith("no"), "two artifacts are too few even then: " + s);
        s = cast("Elder Deep-Fiend", "p0battlefield=Island;Island;Island;Leyline Prowler", hand);
        c.is(s.startsWith("maybe"), "Leyline Prowler tapped first, then sacrificed, for {2}{U}{U}: " + s);
        s = cast("Elder Deep-Fiend", "p0battlefield=Island;Island;Leyline Prowler", hand);
        c.is(s.startsWith("no"), "with one Island less it's no: " + s);
        s = cast("Elder Deep-Fiend", "p0battlefield=" + BoardsQaTests.many("Island", 5) + ";Blood Pet", hand);
        c.is(s.startsWith("no"), "Blood Pet makes mana by sacrificing itself, so it can't do both, for {4}{U}{U}: " + s);
        s = cast("Elder Deep-Fiend", urza + "Island;Island;Island;" + BoardsQaTests.many("Ruby Medallion", 3), hand);
        c.is(s.equals("yes"), "three Islands pay it without him: " + s);
        s = cast("Elder Deep-Fiend", urza + "Craw Wurm;" + BoardsQaTests.many("Ruby Medallion", 2), hand);
        c.is(s.equals("yes"), "Craw Wurm is sacrificed and Urza taps two artifacts: " + s);
        s = cast("Elder Deep-Fiend", urza + "Grizzly Bears;" + BoardsQaTests.many("Ruby Medallion", 5), hand);
        c.is(s.equals("yes"), "the smaller Grizzly Bears is sacrificed and Urza taps five: " + s);
        c.done();
    }

    // ------------------------------------------------------------------ "End my turn automatically" on, as players have it

    /** Your turn 1 with "End my turn automatically" on and nothing else to do than what these lines give. */
    private static HuntStopsTests.Seat ends(String title, String... lines) throws Exception {
        HuntStopsTests.Seat you = new HuntStopsTests.Seat("{'autoEndTurn':true}", d -> null);
        go(false, board(lines), 30, you, new BoardsQaTests.Bot(d -> null));
        you.show(title);
        return you;
    }

    private static void turnEnds() throws Exception {
        Checks c = new Checks();
        String[][] both = {
            // the special way to pay, your hand, a battlefield that can pay, one that can't (and the opponent's, both times)
            { "convoke", "Stoke the Flames", "Mountain|Tapped;Hill Giant;Hill Giant;Hill Giant;Hill Giant", "Mountain|Tapped;Hill Giant|Tapped;Hill Giant|Tapped" },
            { "a Treasure sacrificed for the cost", "Deadly Dispute", BoardsQaTests.many(TREASURE, 3), BoardsQaTests.many(TREASURE, 2) },
            { "emerge", "Elder Deep-Fiend", "Island;Island;Craw Wurm|Tapped", "Island;Island;Grizzly Bears|Tapped" },
            { "emerge after tapping artifacts for Urza", "Elder Deep-Fiend", "Urza, Lord High Artificer|Tapped;" + BoardsQaTests.many("Ruby Medallion", 3), "Urza, Lord High Artificer|Tapped;Ruby Medallion" },
            { "assist", "Huddle Up", "Island;Island", "Island;Island", "Mountain", "Mountain|Tapped" },
            { "Chief Engineer's convoke", "Chromatic Lantern", "Chief Engineer|Tapped;Wall of Wood;Wall of Wood;Wall of Wood", "Chief Engineer|Tapped;Wall of Wood;Wall of Wood" },
            { "Chief Engineer's convoke (artifacts only)", "Craw Wurm", null, "Chief Engineer|Tapped;" + BoardsQaTests.many("Wall of Wood", 7) },
            // a Spirit Guide in hand is one mana more, not a reason to stop: five walls and the Guide pay {6}, one wall is far too few
            { "Chief Engineer's convoke and a Spirit Guide", "Steel Hellkite;Elvish Spirit Guide", "Chief Engineer|Tapped;" + BoardsQaTests.many("Wall of Wood", 5), "Chief Engineer|Tapped;Wall of Wood" },
            // Herigast: "each creature spell you cast has emerge. The emerge cost is equal to its mana cost": with him sacrificed (mana value 9) {4}{G}{G} is {G}{G}
            { "Herigast's emerge", "Craw Wurm", "Herigast, Erupting Nullkite|Tapped;Forest;Forest", "Herigast, Erupting Nullkite|Tapped;Forest" },
            // Moss Diamond is tapped for {G} or for improvise (Inspiring Statuary), not both: {1}{G} needs one artifact more
            { "Inspiring Statuary's improvise", "Grizzly Bears", "Inspiring Statuary|Tapped;Moss Diamond;Sapphire Medallion", "Inspiring Statuary|Tapped;Moss Diamond" },
            // CR 702.126a: improvise pays for generic mana only, never for {U}{U}
            { "Inspiring Statuary's improvise for {U}{U}", "Master of the Pearl Trident", null, "Inspiring Statuary|Tapped;Ruby Medallion;Ruby Medallion" },
            // {2/W}{2/W}{2/W} may be paid as {6} (CR 107.4e), and improvise pays generic mana
            { "Inspiring Statuary's improvise for {2/W}", "Spectral Procession", "Inspiring Statuary|Tapped;" + BoardsQaTests.many("Sapphire Medallion", 6), "Inspiring Statuary|Tapped;" + BoardsQaTests.many("Sapphire Medallion", 5) },
            { "Nykthos under Wild Growth", "Stampeding Rhino", "Nykthos, Shrine to Nyx|Id:500;Wild Growth|AttachedTo:500;Forest;Forest;Leatherback Baloth|Tapped", "Nykthos, Shrine to Nyx|Id:500;Wild Growth|AttachedTo:500;Forest;Leatherback Baloth|Tapped" },
            // {G}{W}{U}: the land's one mana of any color and Market Festival's two "in any combination of colors"
            { "Market Festival on City of Brass", "Rhox War Monk", "City of Brass|Id:500;Market Festival|AttachedTo:500", "City of Brass|Id:500|Tapped;Market Festival|AttachedTo:500" },
            // Ironheart: "noncreature spells you cast have improvise": Bonecrusher Giant is one when cast as Stomp ({1}{R})
            { "Ironheart's improvise for Stomp", "Bonecrusher Giant", "Ironheart, Clever Champion|Tapped;Mountain;Sapphire Medallion", "Ironheart, Clever Champion|Tapped;Mountain|Tapped;Sapphire Medallion" },
        };
        for (String[] b : both) {
            HuntStopsTests.Seat you;
            if (b[2] != null) {
                you = ends(b[0] + ": payable", "p0hand=" + b[1], "p0battlefield=" + b[2], "p1battlefield=" + (b.length > 4 ? b[4] : "Mountain"));
                c.is(you.asked("T1 MAIN1"), b[1] + " payable only with " + b[0] + ": your turn doesn't end by itself: " + you.asks);
            }
            you = ends(b[0] + ": not payable", "p0hand=" + b[1], "p0battlefield=" + b[3], "p1battlefield=" + (b.length > 4 ? b[5] : "Mountain"));
            c.is(!you.asked("T1 MAIN1") && !you.asked("T1 MAIN2") && you.told("\"idle\":true,\"turn\":1,"), b[1] + " can't be paid even with " + b[0] + ": the turn ends by itself and says so: " + you.asks);
        }
        // the card's words agree with the turn that stays open: six walls convoke for {6} (0.3.4, fb-0176: castable, not "might not be enough mana"), five surely can't
        for (int walls : new int[] { 6, 5 }) {
            String s = cast("Steel Hellkite", "p0hand=Steel Hellkite", "p0battlefield=Chief Engineer|Tapped;" + BoardsQaTests.many("Wall of Wood", walls));
            c.is(s.startsWith(walls == 6 ? "yes" : "no: Not enough mana"), "Steel Hellkite with Chief Engineer and " + walls + " walls says: " + s);
        }
        // Peri Brown: "The first historic spell you cast each turn has convoke": after Ornithopter, Steel Hellkite has none
        for (boolean first : new boolean[] { false, true }) {
            boolean[] cast = { false };
            HuntStopsTests.Seat you = new HuntStopsTests.Seat("{'autoEndTurn':true}", d -> {
                if (cast[0] || !mine(d) || idOf(d, "Cast Ornithopter") < 0) return null;
                cast[0] = true;
                return BoardsQaTests.pick(d, idOf(d, "Cast Ornithopter"));
            });
            go(false, board("p0hand=Steel Hellkite" + (first ? ";Ornithopter" : ""), "p0battlefield=Peri Brown|Tapped;" + BoardsQaTests.many("Wall of Wood", 6)), 30, you, new BoardsQaTests.Bot(d -> null));
            you.show("Peri Brown" + (first ? ", an Ornithopter cast first" : ""));
            c.is(first ? cast[0] && !you.asked("T1 MAIN2") && you.told("\"idle\":true,\"turn\":1,") : you.asked("T1 MAIN1") && you.asked("T1 MAIN2"),
                    first ? "after the first historic spell the turn ends by itself: " + you.asks : "her convoke pays Steel Hellkite: your turn doesn't end by itself: " + you.asks);
        }
        c.done();
    }

    /**
     * Two lands that each make mana in a free and a paid way (Mystic Gate: "{T}: Add {C}", "{W/U}, {T}: Add {W}{W}, {W}{U}, or
     * {U}{U}"): not every way is looked at, but a card out of reach is still a sure no, and your turn ends by itself. All the
     * "stays" boards can really be paid.
     */
    private static void filterLands() throws Exception {
        String gates = "Mystic Gate;Mystic Gate;", four = "Plains;Plains;Plains;Plains";
        String[][] rows = {   // your hand, your battlefield, does the turn stay?, why
            { "Angel of Deliverance", gates + "Plains;Plains", "ends", "{6}{W}{W}, and four lands make four" },
            { "Sun Titan", gates + "Plains;Plains", "ends", "{4}{W}{W}: a Gate's two mana cost one" },
            { "Elesh Norn, Grand Cenobite", gates + four, "ends", "{5}{W}{W}, one more than six lands make" },
            { "Sun Titan", gates + four, "stays", "{4}{W}{W}, exactly what six lands make" },
            { "Master of the Pearl Trident", "Mystic Gate;Rugged Prairie;Mountain", "stays", "{U}{U}: the Mountain's {R} makes {W} in the Prairie, and that {U}{U} in the Gate" },
            { "Typhoid Rats", "Unknown Shores;Unknown Shores", "stays", "{B}: the {C} of one pays the {1} of the other" },
            { "Angel of Salvation", gates + "Plains;Plains;" + BoardsQaTests.many("Wall of Wood", 4), "stays", "{6}{W}{W} with convoke: four lands and four creatures" },
            { "Angel of Deliverance", gates + "Plains;Plains;Inspiring Statuary|Tapped;" + BoardsQaTests.many("Sapphire Medallion", 4), "stays", "improvise from Inspiring Statuary: four lands and four artifacts" },
        };
        staysOrEnds(rows);
    }

    /**
     * More mana than the cards show (review of the filter lands, K-16 to K-20): all "stays" boards can really be paid, so none may be
     * a sure no. The "ends" boards are ordinary ones that must not stop you.
     */
    private static void hiddenMana() throws Exception {
        String spawn = "T:c_0_1_eldrazi_spawn_sac", treasure = "T:c_a_treasure_sac";
        staysOrEnds(new String[][] {
            { "Akroan Horse", "K'rrik, Son of Yawgmoth|Tapped;Sunken Ruins;Twilight Mire", "stays", "K-16, {4}: K'rrik's life pays both {B}s, two lands make four" },
            { "Cat-Gator", "Blossoming Tortoise|Tapped;Cabal Coffers;Swamp;Swamp;Swamp;Swamp", "stays", "K-17, {6}{B}: Coffers costs {1}, four and three Swamps are seven" },
            { "Agency Coroner", "Bottomless Vault|Counters:STORAGE=4;Swamp", "stays", "K-18, {4}{B}: four counters and a Swamp" },
            { "Arcbound Fiend", "Pitiless Plunderer|Tapped;" + spawn + ";" + spawn + ";" + spawn, "stays", "K-19, {6}: each Spawn makes {C} and leaves a Treasure" },
            { "Agency Coroner", "Crypt of Agadeem;Blood Pet|Tapped;Swamp;Swamp", "stays", "K-20, {4}{B}: Blood Pet is the fourth black creature card; four and a Swamp", "Typhoid Rats;Typhoid Rats;Typhoid Rats" },
            { "Blood Artist", "Titans' Nest;Lotus Petal", "stays", "K-20, {1}{B}: the Petal is what the Nest exiles" },
            { "Angel of Deliverance", "Mystic Gate;Mystic Gate;Plains;Plains", "ends", "two filter lands, nothing hidden" },
            { "Angel of Deliverance", "Plains;Island;Azorius Signet;" + treasure + ";Blood Artist|Tapped", "ends", "Blood Artist doesn't answer a Treasure" },
            { "Angel of Deliverance", "Plains;" + spawn + ";Blood Artist|Tapped", "ends", "he answers a Spawn, but with life, not mana" },
            { "Craw Wurm", "Forest;Chromatic Star", "ends", "its card isn't mana" },
            { "Agency Coroner", "Bottomless Vault;Swamp", "ends", "no storage counters" },
            { "Angel of Deliverance", "Pitiless Plunderer|Tapped;" + treasure + ";Plains", "ends", "a Treasure is no creature" },
        });
    }

    /** Rows: your hand, your battlefield, does the turn stay?, why, your graveyard (optional). */
    private static void staysOrEnds(String[][] rows) throws Exception {
        Checks c = new Checks();
        for (String[] w : rows) {
            String what = w[0] + " with " + w[1] + " (" + w[3] + ")";
            String[] lines = { "p0hand=" + w[0], "p0battlefield=" + w[1], "p0graveyard=" + (w.length > 4 ? w[4] : "") };
            HuntStopsTests.Seat you = ends(what, lines);
            String s = cast(w[0], lines);
            if (w[2].equals("ends")) c.is(!you.asked("T1 MAIN1") && !you.asked("T1 MAIN2") && you.told("\"idle\":true,\"turn\":1,") && s.startsWith("no: Not enough mana"), what + ": the turn ends by itself, and the card says: " + s + " " + you.asks);
            else c.is(you.asked("T1 MAIN1") && (s.equals("yes") || s.startsWith("maybe")), what + ": your turn stays, and the card says: " + s + " " + you.asks);
        }
        c.done();
    }

    /**
     * Merge audit, join 5: Village Rites ({B}, sacrifice a creature), Phyrexian Altar ("Sacrifice a creature: Add one mana of any
     * color") and one creature. With Grizzly Bears it can't be paid (one creature, two sacrifices), yet your turn stays: the
     * Altar's mana can't be counted, so it isn't a sure no. With Doomed Traveler it can: he dies for {B}, his Spirit for the
     * cost (the mana stays until the phase ends, CR 500.5). A rule that ends the turn for the Bears must not end it here.
     */
    private static void outlet() throws Exception {
        Checks c = new Checks();
        for (String creature : new String[] { "Grizzly Bears", "Doomed Traveler" }) {
            String[] rites = { "(not looked at)" };
            HuntStopsTests.Seat[] me = { null };
            me[0] = new HuntStopsTests.Seat("{'autoEndTurn':true}", d -> {
                if (!mine(d)) return null;
                try {   // the game thread waits for this answer
                    Player p = Decider.forChannel(me[0].server).player();
                    java.lang.reflect.Method m = BridgeController.class.getDeclaredMethod("playableAbilities");
                    m.setAccessible(true);
                    for (Object o : (List<?>) m.invoke(p.getController())) {
                        BridgeController.Playable x = (BridgeController.Playable) o;
                        if (x.sa().getHostCard().getName().equals("Village Rites")) rites[0] = x.affordable() ? "yes" : x.surelyNot() ? "surely not" : "can't tell";
                    }
                } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
                return null;
            });
            go(false, board("p0hand=Village Rites", "p0battlefield=Phyrexian Altar;" + creature + "|Tapped"), 30, me[0], new BoardsQaTests.Bot(d -> null));
            me[0].show("Village Rites, Phyrexian Altar and " + creature);
            c.is(me[0].asked("T1 MAIN1") && (rites[0].equals("can't tell") || (creature.equals("Doomed Traveler") && rites[0].equals("yes"))), creature + ": the turn stays, Village Rites: " + rites[0] + " " + me[0].asks);
        }
        c.done();
    }

    // ------------------------------------------------------------------ player report: Eluge's discount

    private static void eluge() throws Exception {
        Checks c = new Checks();
        String flooded = "Island|Tapped|Counters:FLOOD=1", eluge = "p0battlefield=Eluge, the Shoreless Sea;", hand = "p0hand=Fact or Fiction";
        String s = cast("Fact or Fiction", eluge + BoardsQaTests.many(flooded, 4), hand);
        c.is(s.equals("yes"), "tapped out, four flooded lands pay all of {3}{U}: " + s);
        s = cast("Fact or Fiction", eluge + flooded + ";Plains", hand);
        c.is(s.equals("no: Not enough mana (needs 2 more)"), "one flooded land pays the {U}, so blue isn't what is missing: " + s);
        s = cast("Fact or Fiction", eluge + "Island|Tapped;Plains", hand);
        c.is(s.startsWith("no") && s.contains("no untapped source of yours makes blue"), "with no flood counter blue is missing: " + s);
        c.done();
    }

    // ------------------------------------------------------------------ costNow

    /** "cost > costNow" of this option ("-" without the field). */
    private static String price(JsonObject d, String label) {
        JsonObject o = option(d, label);
        return o == null ? "not offered" : ScriptPolicy.str(o, "cost") + " > " + (o.has("costNow") ? ScriptPolicy.str(o, "costNow") : "-");
    }

    private static void costNow() throws Exception {
        Checks c = new Checks();
        String flooded = "Island|Tapped|Counters:FLOOD=1", eluge = "p0battlefield=Eluge, the Shoreless Sea;";
        String s = price(look(eluge + flooded + ";Plains;Plains;Plains", "p0hand=Fact or Fiction"), "Cast Fact or Fiction");
        c.is(s.equals("{3}{U} > {3}"), "Eluge with one flooded land takes the {U} off: " + s);
        s = price(look(eluge + BoardsQaTests.many(flooded, 4), "p0hand=Fact or Fiction"), "Cast Fact or Fiction");
        c.is(s.equals("{3}{U} > {0}"), "with four it's free: " + s);
        // two cards, one that can be paid and one that can't; {G} has nothing to reduce
        JsonObject d = look("p0battlefield=Ruby Medallion;Mountain;Mountain", "p0hand=Open Fire;Hill Giant;Lightning Bolt;Grizzly Bears", "p1battlefield=Mountain");
        c.is(price(d, "Cast Open Fire").equals("{2}{R} > {1}{R}"), "Ruby Medallion, payable: " + price(d, "Cast Open Fire"));
        c.is(price(d, "Cast Hill Giant").equals("{3}{R} > {2}{R}"), "Ruby Medallion, not payable yet: " + price(d, "Cast Hill Giant"));
        c.is(price(d, "Cast Lightning Bolt").equals("{R} > -") && price(d, "Cast Grizzly Bears").equals("{1}{G} > -"),
                "nothing to take off, no field: " + price(d, "Cast Lightning Bolt") + ", " + price(d, "Cast Grizzly Bears"));
        // a price that depends on the target: the opponent's Boreal Elemental costs {2} more to aim at
        d = look("p0battlefield=Ruby Medallion;Mountain;Mountain", "p0hand=Open Fire;Hill Giant", "p1battlefield=Boreal Elemental");
        c.is(price(d, "Cast Open Fire").equals("{2}{R} > -"), "Boreal Elemental could be the target: no field: " + price(d, "Cast Open Fire"));
        c.is(price(d, "Cast Hill Giant").equals("{3}{R} > {2}{R}"), "a creature spell has no target: " + price(d, "Cast Hill Giant"));
        s = price(look("p0battlefield=Sapphire Medallion;" + BoardsQaTests.many("Island", 5), "p0hand=Bury in Books", "p1battlefield=Grizzly Bears"), "Cast Bury in Books");
        c.is(s.equals("{4}{U} > -"), "Bury in Books costs less for an attacking creature: no field: " + s);
        // X, Phyrexian mana, a cost that isn't mana
        d = look("p0battlefield=Sapphire Medallion;" + BoardsQaTests.many("Island", 5), "p0hand=Stroke of Genius;Braingeyser");
        c.is(price(d, "Cast Stroke of Genius").equals("{X}{2}{U} > {X}{1}{U}"), "the X stays: " + price(d, "Cast Stroke of Genius"));
        c.is(price(d, "Cast Braingeyser").equals("{X}{U}{U} > -"), "the reduction would come off the X: no field: " + price(d, "Cast Braingeyser"));
        d = look("p0battlefield=Jet Medallion;Swamp;Swamp;Swamp;Hill Giant", "p0hand=Dismember;Deadly Dispute");
        c.is(price(d, "Cast Dismember").equals("{1}{B/P}{B/P} > {B/P}{B/P}"), "Phyrexian mana stays as it is: " + price(d, "Cast Dismember"));
        s = price(d, "Cast Deadly Dispute");
        c.is(s.startsWith("{1}{B}, ") && s.endsWith(" > {B}"), "the sacrifice stays in the text: " + s);
        s = price(look("p0battlefield=Jet Medallion;Swamp;Hill Giant", "p0hand=Torgaar, Famine Incarnate"), "Cast Torgaar");
        c.is(s.startsWith("{6}{B}{B}, ") && s.endsWith(" > -"), "Torgaar costs less for each creature sacrificed: no field: " + s);
        // commander tax: in `cost` already
        s = price(cmd(1, "Krenko, Mob Boss", "p0battlefield=Ruby Medallion;" + BoardsQaTests.many("Mountain", 5)), "Cast Krenko");
        c.is(s.equals("{3}{R}{R} > -"), "Krenko cast once, one Ruby Medallion: `cost` has the tax and the reduction: " + s);
        s = price(cmd(1, "Moraug, Fury of Akoum", "p0battlefield=Ragemonger;" + BoardsQaTests.many("Mountain", 7)), "Cast Moraug");
        c.is(s.endsWith(" > {6}{R}"), "Moraug cast once, Ragemonger takes a {R} off: {4}{R}{R} + 2 - {R}: " + s);
        s = price(cmd(0, "Krenko, Mob Boss", "p0battlefield=Ruby Medallion;" + BoardsQaTests.many("Mountain", 5)), "Cast Krenko");
        c.is(s.equals("{2}{R}{R} > {1}{R}{R}"), "never cast: only the reduction: " + s);
        c.done();
    }

    /** "cost, costNow, commanderTax, commanderTaxLife, playFrom.how" of this option, as far as it has them. */
    private static String priceFields(JsonObject d, String label) {
        JsonObject o = option(d, label);
        if (o == null) return "not offered";
        StringBuilder b = new StringBuilder();
        for (String k : new String[] { "cost", "costNow", "commanderTax", "commanderTaxLife" }) if (o.has(k)) b.append(k).append(' ').append(o.get(k).getAsString()).append("; ");
        if (o.has("playFrom")) b.append("how ").append(ScriptPolicy.str(o.getAsJsonObject("playFrom"), "how"));
        return b.toString().trim();
    }

    private interface Board { JsonObject look() throws Exception; }

    /** The same board with smart stops on and off gives the same prices (off: the options had none, and a card's menu showed none). */
    private static void plainPrice() throws Exception {
        Checks c = new Checks();
        String swamps = BoardsQaTests.many("Swamp", 3);
        Object[][] rows = {   // board, option, what its price must have
            { (Board) () -> look("p0battlefield=Ruby Medallion;Mountain;Mountain", "p0hand=Open Fire"), "Cast Open Fire", "cost {2}{R}; costNow {1}{R};" },
            { (Board) () -> cmd(1, "Moraug, Fury of Akoum", "p0battlefield=Ragemonger;" + BoardsQaTests.many("Mountain", 7)), "Cast Moraug", "costNow {6}{R}; commanderTax 2;" },
            { (Board) () -> look("p0battlefield=Gorilla Shaman;" + BoardsQaTests.many("Mountain", 5), "p1battlefield=Mountain;Mind Stone"), "Activate Gorilla Shaman", "cost {X}{X}{1};" },
            { (Board) () -> look("p0battlefield=Wild Mongrel;Forest", "p0hand=Hill Giant"), "Activate Wild Mongrel", "iscard" },
            { (Board) () -> look("p0battlefield=" + swamps, "p0hand=Swamp", "p0graveyard=Raven's Crime"), "Cast Raven's Crime", "iscard" },
        };
        for (Object[] w : rows) {
            String on = priceFields(((Board) w[0]).look(), (String) w[1]), off;
            smart = false;
            try { off = priceFields(((Board) w[0]).look(), (String) w[1]); } finally { smart = true; }
            c.is(on.contains((String) w[2]), w[1] + ", smart stops on: " + on);
            c.is(off.equals(on), "off, the same: " + off);
        }
        // "{0}" is only said when it is the whole cost
        for (boolean on : new boolean[] { true, false }) {
            smart = on;
            try {
                String with = on ? ", smart stops on: " : ", smart stops off: ";
                String much = priceFields(look("p0battlefield=Simic Manipulator|Counters:P1P1=3", "p1battlefield=Mountain;Grizzly Bears"), "Activate Simic Manipulator");
                c.is(much.startsWith("cost {T}, Remove ") && !much.contains("{0}"), "Simic Manipulator, no {0}" + with + much);
                String free = priceFields(look("p0battlefield=Blinking Spirit"), "Activate Blinking Spirit");
                c.is(free.equals("cost {0};"), "Blinking Spirit, free" + with + free);
            } finally {
                smart = true;
            }
        }
        for (String[] w : new String[][] { { "{0}", "{0}" }, { "{0}, Exile a card", "Exile a card" }, { "{T}, {0}", "{T}" }, { "{T}, {0}, Remove a counter", "{T}, Remove a counter" }, { "{10}, {T}", "{10}, {T}" }, { "{2}{U}", "{2}{U}" } })
            c.is(BridgeController.withoutZero(w[0]).equals(w[1]), w[0] + " -> " + BridgeController.withoutZero(w[0]));
        // the plain list's labels don't change: two ways with one label stay as they were (the list with smart stops names the price)
        smart = false;
        try {
            JsonObject d = look("p0battlefield=Omniscience;Mountain", "p0hand=Lightning Bolt");
            List<String> labels = new ArrayList<>(), costs = new ArrayList<>();
            for (JsonElement e : d.getAsJsonArray("options")) {
                JsonObject o = e.getAsJsonObject();
                if (!ScriptPolicy.str(o, "label").startsWith("Cast Lightning Bolt")) continue;
                labels.add(ScriptPolicy.str(o, "label"));
                costs.add(ScriptPolicy.str(o, "cost"));
            }
            c.is(labels.size() == 2 && labels.stream().noneMatch(l -> l.endsWith("(free)") || l.endsWith("({R})")), "Omniscience, smart stops off, labels as before: " + labels);
            c.is(costs.contains("{R}") && costs.stream().distinct().count() == 2, "and each has its own price: " + costs);
        } finally {
            smart = true;
        }
        c.done();
    }

    // ------------------------------------------------------------------ CA-19, work per scan

    /** Searches one priority's scan and its reasons ran, with this board; found: the emerge option was in it. */
    private static int searches(boolean[] found, String... lines) throws Exception {
        int[] n = { -1 };
        BoardsQaTests.Bot[] me = { null };
        me[0] = new BoardsQaTests.Bot(d -> {
            if (!BoardsQaTests.is(d, "priority")) return null;
            try {   // the game thread waits for this answer
                Player p = Decider.forChannel(me[0].server).player();
                java.lang.reflect.Method m = BridgeController.class.getDeclaredMethod("playableAbilities");
                m.setAccessible(true);
                int was = ChainPay.searches;
                @SuppressWarnings("unchecked") List<BridgeController.Playable> list = (List<BridgeController.Playable>) m.invoke(p.getController());
                p.runWithController(() -> CastWhy.record(p.getGame(), p, list), new forge.ai.PlayerControllerAi(p.getGame(), p, p.getOriginalLobbyPlayer()));
                n[0] = ChainPay.searches - was;
                found[0] = list.stream().anyMatch(x -> x.sa().isEmerge());
            } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
            return BoardsQaTests.concede();
        });
        go(false, withPlay(board(lines)), 60, me[0], new BoardsQaTests.Bot(d -> null));
        return n[0];
    }

    private static void emergeOnce() throws Exception {
        Checks c = new Checks();
        String two = "Grizzly Bears", fifteen = "Grizzly Bears;Runeclaw Bear;Balduvian Bears;Savannah Lions;Goblin Piker;Coral Merfolk;Glory Seeker;Walking Corpse;Gray Ogre;Trained Armodon;"
                + "Pearled Unicorn;Scathe Zombies;Hurloon Minotaur;Hill Giant;War Mammoth";
        for (String more : new String[] { "", ";Springleaf Drum" }) {
            boolean[] a = { false }, b = { false };
            int few = searches(a, "p0hand=Elder Deep-Fiend", "p0battlefield=Island" + more + ";" + two), many = searches(b, "p0hand=Elder Deep-Fiend", "p0battlefield=Island" + more + ";" + fifteen);
            c.is(a[0] && b[0] && few > 0 && many <= few + 6, "fifteen different creatures need about as many searches as one" + more + ": " + few + " and " + many);
        }
        // the choice itself: the biggest creature is found among small ones, and a creature that makes the mana isn't given up for it
        String s = cast("Elder Deep-Fiend", "p0battlefield=Island;Island;Grizzly Bears;Hill Giant;Craw Wurm;Gray Ogre", "p0hand=Elder Deep-Fiend");
        c.is(s.equals("yes"), "Craw Wurm among smaller creatures: " + s);
        s = cast("Elder Deep-Fiend", "p0battlefield=Island;Leyline Prowler;Hill Giant", "p0hand=Elder Deep-Fiend");
        c.is(s.equals("no: Not enough mana (needs 1 more with emerge)"), "Leyline Prowler pays when Hill Giant is the one sacrificed: " + s);
        c.done();
    }
}
