package mtgar.bridge;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/** 0.3.3 hunt batches 1 and 2: stops, Resolve all, Team battle windows. Each entry of TESTS: name, "always" or "named" (runs only when named). */
final class HuntStopsTests {
    private HuntStopsTests() {}

    static final String[][] TESTS = {
        {"huntManaChangers", "always"}, {"huntResolveAllNew", "always"}, {"huntDrainOther", "always"},
        {"huntLastChance", "always"}, {"huntAllySpells", "always"}, {"huntGiftCounter", "always"},
    };

    static void run(String name) throws Exception {
        switch (name) {
            case "huntManaChangers" -> manaChangers();
            case "huntResolveAllNew" -> resolveAllNew();
            case "huntDrainOther" -> drainOther();
            case "huntLastChance" -> lastChance();
            case "huntAllySpells" -> allySpells();
            case "huntGiftCounter" -> giftCounter();
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }

    // ------------------------------------------------------------------ harness

    /** A seat with smart stops on (plus extra settings) that writes down every priority question and every message. */
    static final class Seat extends BoardsQaTests.Bot {
        final JsonObject extra;
        final List<String> asks = new ArrayList<>();   // "T2 MAIN1 | the stop's words | the stack"
        final StringBuilder log = new StringBuilder();

        Seat(String extra, Function<JsonObject, JsonObject> brain) {
            super(brain);
            this.extra = BoardsQaTests.j(extra);
        }

        @Override
        public synchronized JsonObject onMessage(JsonObject msg) {
            if (BoardsQaTests.is(msg, "priority") && "decision".equals(ScriptPolicy.str(msg, "type"))) {
                StringBuilder st = new StringBuilder();
                for (JsonElement e : msg.getAsJsonObject("state").getAsJsonArray("stack")) st.append(e.toString(), 0, Math.min(140, e.toString().length())).append(' ');
                asks.add("T" + BoardsQaTests.turn(msg) + " " + BoardsQaTests.phase(msg) + " | " + ScriptPolicy.str(msg, "stop") + " | " + st);
            } else {
                JsonObject k = msg.deepCopy();
                k.remove("state");
                log.append(k).append('\n');
            }
            JsonObject r = super.onMessage(msg);
            if (r != null && !r.has("concede") && !r.has("smartStops")) {
                JsonObject s = BoardsQaTests.j("{'enabled':true,'oppPace':'off'}");
                for (var e : extra.entrySet()) s.add(e.getKey(), e.getValue());
                r.add("smartStops", s);
            }
            return r;
        }

        boolean asked(String... parts) { return first(parts) != null; }

        String first(String... parts) {
            for (String a : asks) {
                boolean all = true;
                for (String p : parts) if (!a.contains(p)) all = false;
                if (all) return a;
            }
            return null;
        }

        void show(String title) {
            System.out.println("  " + title + ": " + asks.size() + " questions");
            for (String a : asks) System.out.println("    " + a);
        }
    }

    /** Casts these cards in order, each on an empty stack; "Card>Target" aims it at that option. */
    static Function<JsonObject, JsonObject> casts(String... cards) {
        int[] i = { 0 };
        String[] aim = { null };
        return d -> {
            if (BoardsQaTests.is(d, "priority")) {
                if (i[0] >= cards.length || !BoardsQaTests.stackEmpty(d)) return null;
                String[] c = cards[i[0]].split(">");
                int o = BoardsQaTests.opt(d, "Cast " + c[0]);
                if (o < 0) return null;
                i[0]++;
                aim[0] = c.length > 1 ? c[1] : null;
                return BoardsQaTests.pick(d, o);
            }
            return aim(d, aim);
        };
    }

    private static JsonObject aim(JsonObject d, String[] aim) {
        if (aim[0] == null || !BoardsQaTests.is(d, "target")) return null;
        int o = -1;
        for (JsonElement e : d.getAsJsonArray("options")) if (ScriptPolicy.str(e.getAsJsonObject(), "label").equals(aim[0])) o = e.getAsJsonObject().get("id").getAsInt();
        if (o < 0) o = BoardsQaTests.opt(d, aim[0]);
        if (o < 0) return null;
        aim[0] = null;
        return BoardsQaTests.pick(d, o);
    }

    private static List<String> board(int players, String... lines) {
        List<String> b = new ArrayList<>(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true"));
        for (int i = 0; i < players; i++) {
            b.add("p" + i + "life=30");
            b.add("p" + i + "hand=");
            b.add("p" + i + "library=" + BoardsQaTests.many(i == 0 ? "Island" : "Mountain", 10));
            b.add("p" + i + "battlefield=" + (i == 0 ? "Island" : "Mountain"));
        }
        for (String l : lines) { String k = l.substring(0, l.indexOf('=') + 1); b.removeIf(x -> x.startsWith(k)); b.add(l); }
        return b;
    }

    private static final Formats.Spec TEAM = new Formats.Spec("constructed", "team", 0, "random", "random");

    /** 2 seats: You, Opponent. 4 seats: You, Ally, Rival1, Rival2 (teams only with a team spec). */
    private static JsonObject go(List<String> board, Formats.Spec spec, forge.game.GameType type, int turns, ScriptPolicy... seats) throws Exception {
        String[] names = seats.length == 2 ? new String[] { "You", "Opponent" } : new String[] { "You", "Ally", "Rival1", "Rival2" };
        List<LiveGame.Seat> ss = new ArrayList<>();
        for (int i = 0; i < seats.length; i++) {
            String file = type == forge.game.GameType.Commander ? (i == 0 ? LiveTests.MUTANT_MENACE : LiveTests.FANTASTIC_FOUR) : i % 2 == 0 ? "mono-green.dck" : "mono-red.dck";
            ss.add(new LiveGame.Seat(names[i], file, seats[i] == null ? null : LiveTests.connect(seats[i])));
        }
        JsonObject r = LiveGame.play(LiveTests.decksDir(), ss, 7, board, type, turns, 60, Shortcuts.Options.OFF, AiStyles.Setup.NONE, spec);
        Thread.sleep(200);
        System.out.println("  result: turns=" + r.get("turns") + " timedOut=" + r.get("timedOut") + " stoppedBy=" + r.get("stoppedBy"));
        return r;
    }

    private static JsonObject duel(List<String> board, int turns, ScriptPolicy you, ScriptPolicy opp) throws Exception {
        return go(board, null, forge.game.GameType.Constructed, turns, you, opp);
    }

    private static BoardsQaTests.Bot bot(String... cards) { return new BoardsQaTests.Bot(casts(cards)); }

    // ------------------------------------------------------------------ batch 1 #10

    /** A card that changes what mana makes counts only where it works; tapped out with no mana source is a sure "no". */
    static void manaChangers() throws Exception {
        String auto = "{'autoEndTurn':true}";
        String[][] quiet = {
            // title, your battlefield, your hand, the opponent's battlefield, the opponent's graveyard
            { "one Swamp up, Mirari's Wake, Kinnan and Forbidden Orchard in their graveyard", "Swamp", "Murder;Craw Wurm", "Hill Giant;Mountain", "Mirari's Wake;Kinnan, Bonder Prodigy;Forbidden Orchard" },
            { "tapped out, Forbidden Orchard on their battlefield", "Swamp|Tapped;Swamp|Tapped", "Murder;Craw Wurm", "Hill Giant;Forbidden Orchard", "" },
            { "tapped out, a creature to sacrifice to Village Rites, nothing to convoke with", "Swamp|Tapped;Grizzly Bears|Tapped", "Village Rites;Stoke the Flames", "Hill Giant;Mountain", "" },
        };
        List<String> bad = new ArrayList<>();
        for (String[] q : quiet) {
            Seat you = new Seat(auto, d -> null);
            BoardsQaTests.Bot opp = new BoardsQaTests.Bot(d -> BoardsQaTests.is(d, "attack") && BoardsQaTests.opt(d, "Hill Giant") >= 0 ? BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Hill Giant")) : null);
            duel(board(2, "activeplayer=p0", "p0battlefield=" + q[1], "p0hand=" + q[2], "p1battlefield=" + q[3], "p1graveyard=" + q[4]), 2, you, opp);
            you.show(q[0]);
            LiveTests.check(you.stats.decisions > 0 || you.log.length() > 0, "the game ran");
            if (!you.asks.isEmpty()) bad.add(q[0] + " (" + you.asks.size() + ")");
        }
        // your commander with a mana trigger, still in the command zone
        Seat cmd = new Seat(auto, d -> null);
        go(board(2, "p0command=Kinnan, Bonder Prodigy|IsCommander", "p1command=Mister Fantastic|IsCommander", "p0battlefield=Island", "p0hand=Divination;Craw Wurm", "p1battlefield=Mountain"),
                null, forge.game.GameType.Commander, 2, cmd, new BoardsQaTests.Bot(d -> null));
        cmd.show("one Island up, Kinnan waiting in the command zone");
        if (!cmd.asks.isEmpty()) bad.add("Kinnan in the command zone (" + cmd.asks.size() + ")");

        // the opposite: it works where it is, so "can't pay" isn't sure and your main phase is asked
        Seat wake = new Seat(auto, d -> null);
        duel(board(2, "p0battlefield=Mirari's Wake;Forest;Forest", "p0hand=Trained Armodon"), 1, wake, bot());
        wake.show("Mirari's Wake on your battlefield, two Forests, Trained Armodon");
        Seat convoke = new Seat(auto, d -> null);
        duel(board(2, "p0battlefield=Mountain|Tapped;Grizzly Bears;Grizzly Bears;Llanowar Elves;Hill Giant", "p0hand=Stoke the Flames"), 1, convoke, bot());
        convoke.show("lands tapped, four creatures to convoke Stoke the Flames with");
        boolean[] cast = { false };
        Seat tide = new Seat(auto, d -> {
            if (BoardsQaTests.is(d, "priority") && !cast[0] && BoardsQaTests.opt(d, "Cast High Tide") >= 0) { cast[0] = true; return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Cast High Tide")); }
            return null;
        });
        duel(board(2, "p0battlefield=Island;Island;Island", "p0hand=High Tide;Divination"), 1, tide, bot());
        tide.show("High Tide resolved (an effect in the command zone), two Islands, Divination");
        LiveTests.check(bad.isEmpty(), "no questions when nothing can be paid: asked at " + bad);
        LiveTests.check(wake.asked("T1 MAIN1"), "Mirari's Wake on the battlefield still counts: your main phase is asked");
        LiveTests.check(convoke.asked("T1 MAIN1"), "creatures that can convoke still count: your main phase is asked");
        LiveTests.check(cast[0] && tide.asks.size() >= 2 && tide.asks.get(1).startsWith("T1 MAIN1") && tide.asks.get(1).endsWith("| "),
                "High Tide's effect in the command zone still counts: asked again after it resolved: " + tide.asks);
    }

    // ------------------------------------------------------------------ batch 2 #22

    /** Presses Resolve all at the first question whose stop contains `at`. */
    private static Seat presses(String at, boolean[] pressed) {
        return new Seat("{}", d -> {
            if (!pressed[0] && BoardsQaTests.is(d, "priority") && ScriptPolicy.str(d, "stop").contains(at)) {
                pressed[0] = true;
                JsonObject r = BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Pass"));
                r.add("smartStops", BoardsQaTests.j("{'enabled':true,'oppPace':'off','resolveAll':true}"));
                return r;
            }
            return null;
        });
    }

    static void resolveAllNew() throws Exception {
        String lands = BoardsQaTests.many("Island", 11) + ";Mountain;Mountain";
        // 1. the next spell, cast after the stack emptied
        boolean[] p1 = { false };
        Seat a = presses("Memnite", p1);
        duel(board(2, "turn=2", "activeplayer=p1", "p0hand=Counterspell", "p0battlefield=Island;Island", "p1hand=Memnite;Omniscience", "p1battlefield=" + lands), 2, a, bot("Memnite", "Omniscience"));
        a.show("Resolve all at Memnite, then Omniscience");
        // 2. a spell cast on top of what is left of the stack: Memnite resolved, its Soul Warden trigger waits, they cast Opt
        boolean[] p2 = { false }, opt = { false };
        Seat b = presses("Memnite", p2);
        Function<JsonObject, JsonObject> memnite = casts("Memnite");
        BoardsQaTests.Bot respond = new BoardsQaTests.Bot(d -> {
            if (BoardsQaTests.is(d, "priority") && !opt[0] && d.getAsJsonObject("state").get("stack").toString().contains("Soul Warden") && BoardsQaTests.opt(d, "Cast Opt") >= 0) {
                opt[0] = true;
                return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Cast Opt"));
            }
            return memnite.apply(d);
        });
        duel(board(2, "turn=2", "activeplayer=p1", "p0hand=Counterspell", "p0battlefield=Island;Island", "p1hand=Memnite;Opt", "p1battlefield=Soul Warden;" + lands), 2, b, respond);
        b.show("Resolve all at Memnite, then Opt in response to Soul Warden's trigger");
        // 3. the triggers of the items that were there: no question (with a control: without Resolve all Stifle gets one)
        Seat control = new Seat("{}", d -> null);
        boolean[] p3 = { false };
        Seat c = presses("Memnite", p3);
        for (Seat s : new Seat[] { control, c })
            duel(board(2, "turn=2", "activeplayer=p1", "p0hand=Counterspell;Stifle", "p0battlefield=Island;Island;Island", "p1hand=Memnite", "p1battlefield=Soul Warden;Soul Warden;" + lands), 2, s, bot("Memnite"));
        control.show("control: Memnite with two Soul Wardens, no Resolve all");
        c.show("Resolve all at Memnite with two Soul Wardens");
        // 4. the copies made by a storm trigger that was there
        boolean[] p4 = { false };
        Seat e = presses("Empty the Warrens", p4);
        duel(board(2, "turn=2", "activeplayer=p1", "p0hand=Counterspell;Stifle", "p0battlefield=Island;Island;Island", "p1hand=Ornithopter;Memnite;Empty the Warrens", "p1battlefield=" + lands), 2, e,
                bot("Ornithopter", "Memnite", "Empty the Warrens"));
        e.show("Resolve all at Empty the Warrens' storm trigger");

        LiveTests.check(p1[0] && a.asked("Omniscience", "Counterspell can respond"), "a new spell after Resolve all finished stops you: " + a.asks);
        LiveTests.check(p2[0] && opt[0] && b.asked("Opt is on the stack", "Counterspell can respond"), "a new spell on top of the rest stops you: " + b.asks);
        LiveTests.check(control.asked("Soul Warden", "Stifle can respond"), "control: a Soul Warden trigger alone stops you for Stifle");
        LiveTests.check(p3[0] && c.first("Soul Warden") == null, "the triggers of what was there resolve without a question: " + c.asks);
        int warrens = 0;
        for (String s : e.asks) if (s.contains("Empty the Warrens")) warrens++;
        LiveTests.check(p4[0] && warrens == 1, "the copies resolve without a question: " + e.asks);
        LiveTests.check(BoardsQaTests.count(e.lastState, "Opponent", "battlefield", "Goblin") >= 1 || String.valueOf(e.lastState).contains("Goblin"), "and Empty the Warrens made its Goblins");
    }

    /**
     * Resolve all pressed at an AI-style drain loop (Vito + Exquisite Blood) lets that trigger repeat, but a different spell
     * (Lightning Bolt at you) and a different trigger (Satyr Firedancer at your creature) still stop you, and the loop goes on.
     */
    static void drainOther() throws Exception {
        boolean[] cast = { false }, bolt = { false };
        int[] pressed = { 0 }, vitoAfter = { 0 };
        String[] aimYou = { null }, aimBolt = { null };
        Seat you = new Seat("{}", d -> {
            if (BoardsQaTests.is(d, "priority")) {
                if (!cast[0] && BoardsQaTests.opt(d, "Cast Sign in Blood") >= 0) { cast[0] = true; aimYou[0] = "You"; return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Cast Sign in Blood")); }
                String stop = ScriptPolicy.str(d, "stop");
                boolean vito = stop.startsWith("Vito") || stop.contains("Vito, Thorn of the Dusk Rose (");
                if (vito && pressed[0] > 0) vitoAfter[0]++;
                if ((vito && d.has("repeatStop") && pressed[0] == 0) || stop.contains("Lightning Bolt") || stop.contains("Satyr Firedancer")) {
                    pressed[0]++;
                    JsonObject r = BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Pass"));
                    r.add("smartStops", BoardsQaTests.j("{'enabled':true,'oppPace':'off','resolveAll':true}"));
                    return r;
                }
                return null;
            }
            return aim(d, aimYou);
        });
        BoardsQaTests.Bot opp = new BoardsQaTests.Bot(d -> {
            if (BoardsQaTests.is(d, "priority")) {
                if (pressed[0] == 1 && !bolt[0] && d.getAsJsonObject("state").get("stack").toString().contains("Vito") && BoardsQaTests.opt(d, "Cast Lightning Bolt") >= 0) {
                    bolt[0] = true;
                    aimBolt[0] = "You";
                    return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Cast Lightning Bolt"));
                }
                return null;
            }
            JsonObject r = aim(d, aimBolt);
            if (r != null || !BoardsQaTests.is(d, "target")) return r;
            int o = BoardsQaTests.opt(d, "Prodigal Sorcerer");   // Satyr Firedancer
            if (o < 0) o = BoardsQaTests.opt(d, "You");           // Vito
            return o < 0 ? null : BoardsQaTests.pick(d, o);
        });
        JsonObject r = duel(board(2, "p0life=40", "p0hand=Sign in Blood", "p0battlefield=Swamp;Swamp;Prodigal Sorcerer", "p1hand=Lightning Bolt",
                "p1battlefield=Vito, Thorn of the Dusk Rose;Exquisite Blood;Satyr Firedancer;Mountain"), 1, you, opp);
        you.show("drain loop, then Lightning Bolt and Satyr Firedancer");
        LiveTests.check(pressed[0] >= 1 && bolt[0], "Resolve all was pressed at the loop and Lightning Bolt was cast during it");
        LiveTests.check(you.asked("Lightning Bolt targets you", "Resolve all was cancelled"), "a different spell at you still stops you: " + you.asks);
        LiveTests.check(you.asked("Satyr Firedancer", "targets your Prodigal Sorcerer"), "a different trigger at your creature still stops you: " + you.asks);
        LiveTests.check(vitoAfter[0] == 0, "Vito's own trigger never stops you again: " + vitoAfter[0]);
        LiveTests.check("Opponent".equals(ScriptPolicy.str(r, "winner")), "the loop ran to its end: " + r.get("winner"));
    }

    // ------------------------------------------------------------------ batch 1 #11

    static void lastChance() throws Exception {
        String last = "Last chance before your turn";
        String[] b = { "p0hand=Lightning Bolt", "p0battlefield=Mountain;Mountain" };
        Seat team = new Seat("{}", d -> null);
        go(board(4, b), TEAM, forge.game.GameType.Constructed, 2, team, bot(), bot(), bot());
        team.show("Team battle");
        Seat ffa = new Seat("{}", d -> null);
        go(board(4, b), null, forge.game.GameType.Constructed, 4, ffa, bot(), bot(), bot());
        ffa.show("free-for-all");
        Seat warp = new Seat("{}", d -> null);
        duel(board(2, "turn=2", "activeplayer=p1", b[0], b[1], "p1hand=Time Warp", "p1battlefield=" + BoardsQaTests.many("Island", 5)), 3, warp, bot("Time Warp>Opponent"));
        warp.show("the opponent takes an extra turn");
        LiveTests.check(team.asked("T2 END_OF_TURN", last), "Team battle: the rivals' end step stops you: " + team.asks);
        LiveTests.check(ffa.asked("T4 END_OF_TURN", last), "free-for-all: the end step of the player before you stops you");
        LiveTests.check(!ffa.asked("T2 END_OF_TURN", last) && !ffa.asked("T3 END_OF_TURN", last), "but not the end steps before that: " + ffa.asks);
        LiveTests.check(warp.asked("Time Warp"), "Time Warp was cast");
        LiveTests.check(!warp.asked("T2 END_OF_TURN", last), "the end step before their extra turn isn't your last chance: " + warp.asks);
        LiveTests.check(warp.asked("T3 END_OF_TURN", last), "the end step of the extra turn is: " + warp.asks);
    }

    // ------------------------------------------------------------------ batch 1 #12

    static void allySpells() throws Exception {
        String wide = "Plains;Plains;Plains;Plains;Forest;Forest;Mountain;Mountain;Swamp;Swamp;Swamp;Island;Island";
        // End turn, and the ally pumps its own creature
        Seat end = new Seat("{'endTurn':true}", d -> null);
        go(board(4, "p0hand=Lightning Bolt", "p0battlefield=Mountain;Mountain", "p1hand=Rancor", "p1battlefield=Savannah Lions;" + wide), TEAM, forge.game.GameType.Constructed, 1,
                end, bot("Rancor>Savannah Lions"), bot(), bot());
        end.show("End turn, the ally's Rancor on its own Savannah Lions");
        // Counterspell in hand: the ally's own spells, then what does reach you
        String[] counter = { "p0hand=Counterspell", "p0battlefield=Colossal Dreadmaw;Island;Island", "p1battlefield=" + wide };
        Map<String, Seat> seats = new java.util.LinkedHashMap<>();
        String[][] ally = {
            { "quiet", "Grizzly Bears;Hill Giant;Time Warp;Ruinous Ultimatum" }, { "wrath", "Wrath of God" }, { "plague", "Plague Wind" }, { "murder", "Murder" },
        };
        String[][] script = { { "Grizzly Bears", "Hill Giant" }, { "Wrath of God" }, { "Plague Wind" }, { "Murder>Colossal Dreadmaw" } };
        for (int i = 0; i < ally.length; i++) {
            Seat s = new Seat("{}", d -> null);
            seats.put(ally[i][0], s);
            go(board(4, counter[0], counter[1], counter[2], "p1hand=" + ally[i][1]), TEAM, forge.game.GameType.Constructed, 1, s, bot(script[i]), bot(), bot());
            s.show("Counterspell in hand, the ally casts " + String.join(", ", script[i]));
        }
        for (String card : new String[] { "Time Warp>Ally", "Ruinous Ultimatum" }) {
            Seat s = new Seat("{}", d -> null);
            seats.put(card, s);
            go(board(4, counter[0], counter[1], counter[2], "p1hand=" + card.split(">")[0], "p2battlefield=Hill Giant;Mountain"), TEAM, forge.game.GameType.Constructed, 1, s, bot(card), bot(), bot());
            s.show("Counterspell in hand, the ally casts " + card);
        }
        Seat rival = new Seat("{}", d -> null);
        go(board(4, "turn=2", "activeplayer=p2", counter[0], counter[1], "p2hand=Hill Giant", "p2battlefield=" + wide), TEAM, forge.game.GameType.Constructed, 2, rival, bot(), bot("Hill Giant"), bot());
        rival.show("Counterspell in hand, a rival casts Hill Giant");

        LiveTests.check(end.log.toString().contains("Rancor"), "the ally's Rancor was cast");
        LiveTests.check(!end.asked("Rancor"), "End turn keeps running through the ally's Rancor: " + end.asks);
        Seat q = seats.get("quiet");
        LiveTests.check(BoardsQaTests.count(q.lastState, "Ally", "battlefield", "Hill Giant") == 1 && BoardsQaTests.count(q.lastState, "Ally", "battlefield", "Grizzly Bears") == 1, "the ally's creatures resolved");
        LiveTests.check(!q.asked("on the stack"), "no stop for the ally's creatures: " + q.asks);
        LiveTests.check(seats.get("wrath").asked("Wrath of God", "affects everyone"), "the ally's Wrath of God stops you");
        LiveTests.check(seats.get("plague").asked("Plague Wind", "affects everyone"), "the ally's Plague Wind (creatures it doesn't control) stops you");
        LiveTests.check(seats.get("murder").asked("Murder targets your Colossal Dreadmaw"), "the ally's Murder on your Dreadmaw stops you");
        LiveTests.check(seats.get("Time Warp>Ally").log.toString().contains("Time Warp") && !seats.get("Time Warp>Ally").asked("Time Warp"), "the ally's Time Warp was cast and doesn't stop you: " + seats.get("Time Warp>Ally").asks);
        LiveTests.check(seats.get("Ruinous Ultimatum").log.toString().contains("Ruinous Ultimatum") && !seats.get("Ruinous Ultimatum").asked("Ruinous Ultimatum"), "nor its wipe of the rivals only: " + seats.get("Ruinous Ultimatum").asks);
        LiveTests.check(rival.asked("Hill Giant", "Counterspell can respond"), "a rival's creature still stops you: " + rival.asks);
    }

    // ------------------------------------------------------------------ Long River's Pull

    static void giftCounter() throws Exception {
        for (String card : new String[] { "Omniscience", "Hill Giant" }) {
            Function<JsonObject, JsonObject> pull = d -> {
                if (BoardsQaTests.is(d, "priority") && !BoardsQaTests.stackEmpty(d) && BoardsQaTests.opt(d, "Cast Long River's Pull") >= 0)
                    return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Cast Long River's Pull"));
                if (!BoardsQaTests.is(d, "priority") && !BoardsQaTests.is(d, "payMana")) {
                    System.out.println("    question: " + ScriptPolicy.str(d, "kind") + " " + ScriptPolicy.str(d, "prompt").replace("\n", " / ") + " " + d.get("options").toString().substring(0, Math.min(300, d.get("options").toString().length())));
                    int gift = card.equals("Omniscience") ? BoardsQaTests.opt(d, "gift") : -1;
                    if (gift >= 0) return BoardsQaTests.pick(d, gift);
                    if (BoardsQaTests.is(d, "target") && BoardsQaTests.opt(d, card) >= 0) return BoardsQaTests.pick(d, BoardsQaTests.opt(d, card));
                }
                return null;
            };
            Seat you = new Seat("{}", pull);
            duel(board(2, "turn=2", "activeplayer=p1", "p0hand=Long River's Pull", "p0battlefield=Island;Island", "p1hand=" + card, "p1battlefield=" + BoardsQaTests.many("Island", 10) + ";Mountain"), 2, you, bot(card));
            you.show("Long River's Pull against " + card);
            LiveTests.check(you.asked(card, "Long River's Pull can respond"), "Long River's Pull gets a window against " + card + ": " + you.asks);
            LiveTests.check(BoardsQaTests.count(you.lastState, "Opponent", "graveyard", card) == 1, "and it counters " + card);
        }
    }
}
