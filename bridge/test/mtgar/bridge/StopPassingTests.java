package mtgar.bridge;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * 0.3.3 (a Mac player "couldn't get back out of End turn"): End turn and Resolve all in real games, by what you are asked and when.
 * Only names that 0.3.2 has too, so the same tests can be run against it. Each test first plays the board without the button (or
 * without switching it off): when that doesn't show the moment it is about, it says BOARD NOT REACHED.
 *   endTurnEndsAtYourTurn   pressed in turn 2, nothing to do in your turn 3: in turn 4 you are asked again
 *   endTurnOffByHand        pressed in turn 1, switched off in the opponent's turn 2: you are asked in that same turn
 *   resolveAllOffByHand     pressed with two spells on the stack, switched off after the first: you are asked about the second
 */
final class StopPassingTests {
    private StopPassingTests() {}

    private static void reached(boolean ok, String what) { LiveTests.check(ok, "BOARD NOT REACHED: " + what); }

    /** A seat's connection that also gives the table's settings to the game the moment they are changed, as the app's WebSocket does. */
    private static final class Seat implements Channel {
        private final Channel inner;
        private final String start;
        private volatile java.util.function.Consumer<JsonObject> sink;

        Seat(ScriptPolicy policy, String start) { inner = LiveTests.connect(policy); this.start = start; }

        @Override public void send(JsonObject m) { inner.send(m); }
        @Override public JsonObject receive() { return inner.receive(); }
        @Override public void onSettings(java.util.function.Consumer<JsonObject> s) { sink = s; s.accept(BoardsQaTests.j(start)); }
        void set(String settings) { sink.accept(BoardsQaTests.j(settings)); }
    }

    /** What a game showed: every priority question of yours and the opponent's ("turn 2 MAIN1 [Shock]"), and when the button was pressed and switched off. */
    private static final class Seen {
        final List<String> you = new ArrayList<>(), bob = new ArrayList<>();
        volatile String pressed, off;

        boolean asked(String moment) { synchronized (you) { return you.stream().anyMatch(q -> q.startsWith(moment)); } }
        boolean bobAsked(String moment) { synchronized (bob) { return bob.stream().anyMatch(q -> q.startsWith(moment)); } }
        @Override public String toString() { return "you were asked " + you + ", pressed at " + pressed + ", switched off at " + off + "; Bob was asked " + bob; }
    }

    private static String moment(JsonObject d) {
        List<String> stack = new ArrayList<>();
        JsonArray s = d.getAsJsonObject("state").getAsJsonArray("stack");
        for (JsonElement e : s) stack.add(ScriptPolicy.str(e.getAsJsonObject().getAsJsonObject("source"), "name"));
        return "turn " + BoardsQaTests.turn(d) + " " + BoardsQaTests.phase(d) + " " + stack;
    }

    /**
     * One game of two. button: pressed (with a pass) at your first question that starts with pressAt; null = never.
     * offAt: switched off when Bob is asked at that moment after it, from outside the game's thread, while no question of yours is open; null = never.
     */
    private static Seen play(List<String> board, String settings, String button, String pressAt, String offAt) throws Exception {
        Seen seen = new Seen();
        Seat[] mine = { null };
        ScriptPolicy you = new BoardsQaTests.Bot(d -> null) {
            @Override public synchronized JsonObject onMessage(JsonObject m) {
                JsonObject r = super.onMessage(m);
                if (!"decision".equals(str(m, "type")) || !BoardsQaTests.is(m, "priority")) return r;
                String at = moment(m);
                synchronized (seen.you) { seen.you.add(at); }
                if (button != null && seen.pressed == null && at.startsWith(pressAt) && r != null) {
                    r.add("smartStops", BoardsQaTests.j("{'" + button + "':true}"));
                    seen.pressed = at;
                }
                return r;
            }
        };
        ScriptPolicy bob = new BoardsQaTests.Bot(d -> {
            if (!BoardsQaTests.is(d, "priority")) return null;
            String at = moment(d);
            synchronized (seen.bob) { seen.bob.add(at); }
            if (BoardsQaTests.turn(d) >= 5) return BoardsQaTests.concede();
            if (offAt != null && seen.pressed != null && seen.off == null && at.startsWith(offAt)) {
                mine[0].set("{'" + button + "':false}");
                seen.off = at;
            }
            int spell = BoardsQaTests.turn(d) == 2 && seen.pressed == null ? BoardsQaTests.opt(d, "Cast Revitalize") : -1;
            return spell < 0 ? null : BoardsQaTests.pick(d, spell);
        });
        mine[0] = new Seat(you, settings);
        LiveGame.play(LiveTests.decksDir(), List.of(new LiveGame.Seat("You", "mono-green.dck", mine[0]), new LiveGame.Seat("Bob", "mono-red.dck", LiveTests.connect(bob))),
                7, board, forge.game.GameType.Constructed, 6, 60);
        System.out.println("  " + (button == null ? "no button" : button + (offAt == null ? "" : ", switched off")) + ": " + seen);
        return seen;
    }

    /** Bob has a Prodigal Sorcerer in every board, which he never uses: a seat is only asked when it could do something. */
    private static List<String> board(int turn, String active, String yours, String bobs, String bobsHand) {
        return List.of("turn=" + turn, "activeplayer=" + active, "activephase=MAIN1", "removesummoningsickness=true", "p0life=30", "p1life=30",
                "p0library=" + "Grizzly Bears;".repeat(9) + "Grizzly Bears", "p1library=" + "Mountain;".repeat(9) + "Mountain", "p0battlefield=" + yours, "p1battlefield=" + bobs, "p1hand=" + bobsHand);
    }

    private static String settings(String more) { return "{'enabled':true,'oppPace':'off','autoEndTurn':false,'endTurnInterrupts':false,'myStops':['MAIN1']" + more + "}"; }

    /**
     * Nettling Imp can only be used in an opponent's turn before the attack, and Steel Golem keeps you from casting the Bears you
     * draw: in your turn there is nothing you can do. Nothing interrupts End turn here, so only its own end can let you be asked in turn 4.
     */
    static void endTurnEndsAtYourTurn() throws Exception {
        List<String> board = board(2, "p1", "Nettling Imp;Steel Golem", "Mountain;Prodigal Sorcerer", "Mountain");
        String set = settings(",'theirStops':['MAIN1'],'stopBeforeMyTurn':false");
        Seen without = play(board, set, null, null, null);
        reached(without.asked("turn 2 MAIN1") && !without.asked("turn 3") && without.asked("turn 4 MAIN1"), "without End turn you are asked in turns 2 and 4, and not in your own turn 3: " + without);
        Seen with = play(board, set, "endTurn", "turn 2 MAIN1", null);
        reached(with.pressed != null && !with.asked("turn 3") && with.bobAsked("turn 4 MAIN1"), "End turn pressed in turn 2, nothing asked in turn 3, and turn 4 came: " + with);
        LiveTests.check(with.asked("turn 4 MAIN1"), "End turn pressed in turn 2 ended with your turn 3: you are asked in turn 4 again: " + with);
    }

    static void endTurnOffByHand() throws Exception {
        List<String> board = board(1, "p0", "Prodigal Sorcerer", "Mountain;Prodigal Sorcerer", "Mountain");
        String set = settings(",'stopBeforeMyTurn':true");
        Seen without = play(board, set, null, null, null);
        reached(without.asked("turn 1 MAIN1") && without.asked("turn 2 "), "without End turn you are asked in turn 1 and in Bob's turn 2: " + without);
        Seen with = play(board, set, "endTurn", "turn 1 MAIN1", null);
        reached(with.pressed != null && !with.asked("turn 2 "), "End turn passes Bob's turn 2: " + with);
        Seen off = play(board, set, "endTurn", "turn 1 MAIN1", "turn 2 MAIN1");
        reached(off.pressed != null && off.off != null && off.bobAsked("turn 3"), "End turn was switched off in Bob's turn 2, and turn 3 came: " + off);
        LiveTests.check(off.asked("turn 2 "), "End turn switched off in Bob's turn 2: you are asked in that same turn: " + off);
    }

    static void resolveAllOffByHand() throws Exception {
        List<String> board = board(2, "p1", "Prodigal Sorcerer", "Plains;Plains;Plains;Plains;Prodigal Sorcerer", "Revitalize;Revitalize");
        String set = settings(",'stopOnEveryOpponentSpell':true"), two = "turn 2 MAIN1 [Revitalize, Revitalize]", one = "turn 2 MAIN1 [Revitalize]";
        Seen without = play(board, set, null, null, null);
        reached(without.asked(two) && without.asked(one), "without Resolve all you are asked about both spells: " + without);
        Seen with = play(board, set, "resolveAll", two, null);
        reached(with.pressed != null && !with.asked(one), "Resolve all lets both resolve: " + with);
        Seen off = play(board, set, "resolveAll", two, one);
        reached(off.pressed != null && off.off != null, "Resolve all was switched off with one spell left: " + off);
        LiveTests.check(off.asked(one), "Resolve all switched off after the first spell: you are asked about the second: " + off);
    }
}
