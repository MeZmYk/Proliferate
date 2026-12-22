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
        {"rowsSacrificeYou", "always"},
    };

    static void run(String name) throws Exception {
        switch (name) {
            case "rowsSacrificeYou" -> sacrificeYou();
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
        Seat other = seat();
        go(board(4, "activeplayer=p2", you[0], you[1], "p2battlefield=Ulamog's Crusher;Mountain"), null, forge.game.GameType.Constructed, 2, other,
                bot(d -> null), bot(d -> BoardsQaTests.is(d, "attack") ? all(d, "attacks Rival2") : null), bot(d -> null));
        other.show("Ulamog's Crusher attacks Rival2");
        expect(crusher.asked("Ulamog's Crusher (Opponent's) makes you sacrifice 2 permanents"), "annihilator at you: " + crusher.asks);
        expect(nefarox.asked("makes you sacrifice a creature"), "Nefarox: " + nefarox.asks);
        expect(!bare.asked("sacrifice") && bare.asked("attacks you"), "nothing to sacrifice, only the attack stops you: " + bare.asks);
        expect(pox.asked("Pox makes you sacrifice"), "Pox: " + pox.asks);
        expect(drain.asked("could end the game for you (lose 1 life)"), "the defending player's drain: " + drain.asks);
        expect(!braids.asked("Braids"), "Braids on the opponent's upkeep is quiet: " + braids.asks);
        expect(String.valueOf(other.lastState).contains("Ulamog") && !other.asked("sacrifice"), "annihilator at Rival2 is quiet: " + other.asks);
        done();
    }
}
