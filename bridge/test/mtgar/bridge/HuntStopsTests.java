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
        {"huntManaChangers", "always"},
    };

    static void run(String name) throws Exception {
        switch (name) {
            case "huntManaChangers" -> manaChangers();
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

}
