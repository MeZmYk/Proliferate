package mtgar.bridge;

import static mtgar.bridge.BoardsQaTests.LIB;
import static mtgar.bridge.BoardsQaTests.concede;
import static mtgar.bridge.BoardsQaTests.is;
import static mtgar.bridge.BoardsQaTests.many;
import static mtgar.bridge.BoardsQaTests.player;
import static mtgar.bridge.LiveTests.check;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import forge.ai.PlayerControllerAi;
import forge.card.mana.ManaCost;
import forge.game.Game;
import forge.game.GameLogEntry;
import forge.game.SecretExile;
import forge.game.ability.AbilityFactory;
import forge.game.ability.AbilityKey;
import forge.game.ability.AbilityUtils;
import forge.game.card.Card;
import forge.game.cost.CostDecisionMakerBase;
import forge.game.cost.CostPartMana;
import forge.game.mana.ManaConversionMatrix;
import forge.game.player.Player;
import forge.game.player.PlaySpellAbility;
import forge.game.spellability.AlternativeCost;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * 0.3.3 (E-10): what the others read about a commander while its cast is made, cancelled, undone or countered. Bob gets a board at
 * every event and at every question you are asked. Each entry of TESTS: name, "always" or "named" (runs only when named).
 *   rowsCancelFaceDown  drawn, then cast face down and cancelled (nothing paid; and with a City of Brass tapped): still "Library"
 *   rowsCancelFaceUp    the same face up; nothing is named while it isn't paid for
 *   rowsCancelGonti     Bob's commander, exiled face down by your Gonti, cast and cancelled: still "Library", not marked in exile; really cast it is named
 *   rowsUndoFaceDown    a finished cast taken back with Undo while the spell is on the stack, face down and face up (once it has resolved
 *                       Undo isn't offered any more); a land tapped after it; turned face up (refused); foretold; cast from the command zone and cancelled
 *   rowsUndoTurnedUp    a card turned face up: no Undo while another person is there (also cut off, or out and watching), with the true reason;
 *                       against AIs alone all is put back, unless a card was drawn since
 *   rowsUndoShown       what is taken back is gone from Bob's board too, at once and without a word about what it was: a spell on the stack
 *                       (Undo), and the life and the land a cancelled cast had cost
 *   rowsCounteredShown  the opposite: countered or returned by Remand it is public, face up and face down
 *   rowsRefusedFaceDown a person casts Murder from exile and the stack refuses it after the payment: face down there, the log doesn't name
 *                       it and it is face down again; face up there, it is named
 *   rowsRefusedLinks    J-14: the same for the card hidden under Mosswort Bridge, a foretold or plotted one, and one an effect lets you play this turn:
 *                       you can still cast it afterwards
 */
final class RowsCancelLeakTests {
    private RowsCancelLeakTests() {}

    static final String[][] TESTS = {
        { "rowsCancelFaceDown", "always" }, { "rowsCancelFaceUp", "always" }, { "rowsCancelGonti", "always" },
        { "rowsUndoFaceDown", "always" }, { "rowsUndoTurnedUp", "always" }, { "rowsUndoShown", "always" }, { "rowsCounteredShown", "always" }, { "rowsRefusedFaceDown", "always" }, { "rowsRefusedLinks", "always" },
    };

    static void run(String name) throws Exception {
        switch (name) {
            case "rowsCancelFaceDown" -> faceDown();
            case "rowsCancelFaceUp" -> faceUp();
            case "rowsCancelGonti" -> gonti();
            case "rowsUndoFaceDown" -> undone();
            case "rowsUndoTurnedUp" -> turnedUp();
            case "rowsUndoShown" -> undoShown();
            case "rowsCounteredShown" -> countered();
            case "rowsRefusedFaceDown" -> refused();
            case "rowsRefusedLinks" -> links();
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }

    private static final String ARNO = "Arno Dorian", KRENKO = "Krenko", BOLT = "Demon Bolt", DOWN = "face down", DRAW = "Reach Through Mists";

    /** What was seen: Bob's box for the commander, each change once ("Library", "Hand", "On the stack with its id"...). */
    private static final class Seen {
        final List<String> bob = new ArrayList<>(), wrong = new ArrayList<>(), you = new ArrayList<>();
        int unpaid;   // boards Bob got while you were asked something in the middle of a cast
        volatile boolean ended;
        final List<String> named = new ArrayList<>();   // where else Bob read the commander's name once you had begun: your zones, the stack, the log, an event
        final List<String> after = new ArrayList<>();   // the same from the moment the first Undo begins to put the game back
        boolean undone;    // it has begun
        String why;        // "no undo": the reason given
        boolean onStack;   // "undo": the spell was still on the stack
        JsonObject board;  // the last one Bob got
        String last() { return bob.isEmpty() ? "" : bob.get(bob.size() - 1); }
    }

    private static String box(JsonObject state, String whose) {
        JsonObject p = state == null ? null : player(state, whose);
        if (p == null || !p.has("commanders") || p.getAsJsonArray("commanders").isEmpty()) return null;
        JsonObject b = p.getAsJsonArray("commanders").get(0).getAsJsonObject();
        if (!ScriptPolicy.str(b, "name").startsWith(ARNO) && !ScriptPolicy.str(b, "name").startsWith("Krenko")) return null;   // the deck's own, before the board is set up
        return ScriptPolicy.str(b, "zoneLabel") + (b.has("id") ? " with its id" : "");
    }

    /**
     * Where this reader finds the card: a commander by its box; any other card of yours by its name in your hand or exile, or, for
     * who can't read it there, how many cards you hold and how many lie face down in your exile.
     */
    private static String place(JsonObject state, String whose, String him) {
        if (him.equals(ARNO) || him.equals(KRENKO)) return box(state, whose);
        JsonObject p = state == null ? null : player(state, whose);
        if (p == null) return null;
        for (String zone : new String[] { "hand", "exile" }) if (String.valueOf(p.get(zone)).contains(him)) return "named in " + zone;
        int down = 0;
        for (JsonElement e : p.getAsJsonArray("exile")) if (e.getAsJsonObject().has("faceDown")) down++;
        return p.get("handSize").getAsInt() + " in hand, " + down + " face down in exile";
    }

    private static Seen play(String whose, String reply, List<String> steps, String... lines) throws Exception {
        return play(whose.equals("You") ? ARNO : KRENKO, whose, reply, steps, lines);
    }

    /**
     * him: the card Bob may not read, whose: its owner. steps, in order. At a priority question: "Cast X" (the option with this text, never the face-down way; "face down" is that
     * way), "undo", or "no undo" (with an empty stack Undo must be refused; the reason is kept). "+X" is chosen while a spell is on the stack. In the middle of a cast: "cancel", or the text of an option. When no step fits: the default (Auto; pass). Bob
     * answers your commander's spell with reply (null: nothing).
     */
    private static Seen play(String him, String whose, String reply, List<String> steps, String... lines) throws Exception {
        List<String> l = new ArrayList<>(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true", "p0life=40", "p1life=40"));
        l.addAll(List.of(lines));
        for (String d : new String[] { "p0hand=", "p1hand=", "p0library=" + LIB, "p1library=" + LIB, "p0battlefield=Wastes", "p1battlefield=Wastes" })
            if (l.stream().noneMatch(x -> x.startsWith(d.substring(0, d.indexOf('=') + 1)))) l.add(d);
        Deque<String> todo = new ArrayDeque<>(steps);
        Seen seen = new Seen();
        BoardsQaTests.Bot[] me = { null };
        Decider[] his = { null };
        me[0] = new BoardsQaTests.Bot(d -> {
            if (d.has("commanderMove")) return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "No"));   // it stays where it is
            if (is(d, "priority")) {
                if (his[0] == null) {
                    Decider mine = Decider.forChannel(me[0].server);
                    his[0] = Decider.forPlayer(mine.game(), mine.player().getOpponents().get(0));
                    mine.game().subscribeToEvents(new RowsViewTests.Pusher(his[0]));
                    final Decider bobs = his[0];
                    mine.game().subscribeToEvents(new Object() {   // his board at both ends of an Undo, before anything else is said about it
                        @com.google.common.eventbus.Subscribe
                        public void on(forge.game.event.GameEventSnapshotRestored e) { bobs.pushState(e.start() ? "TestUndo" : "TestRestored"); }
                    });
                }
                String b = place(d.getAsJsonObject("state"), whose, him);
                if (b != null) seen.you.add(b);
                boolean empty = BoardsQaTests.stackEmpty(d);
                if (todo.isEmpty() && empty || BoardsQaTests.turn(d) > 1) {
                    his[0].pushState("TestEnd");
                    return concede();
                }
                if ("no undo".equals(todo.peek())) {
                    if (!empty) return null;
                    todo.poll();
                    JsonObject u = d.has("undo") ? d.getAsJsonObject("undo") : new JsonObject();
                    if (!u.has("can") || u.get("can").getAsBoolean()) seen.wrong.add("Undo was offered: " + u);
                    seen.why = ScriptPolicy.str(u, "why");
                    his[0].pushState("TestEnd");
                    return concede();
                }
                if ("undo".equals(todo.peek())) {
                    seen.onStack = !empty;
                    if (!d.has("undo") || !d.getAsJsonObject("undo").get("can").getAsBoolean()) { seen.wrong.add("Undo wasn't offered: " + d.get("undo")); return concede(); }
                    System.out.println("  reached: Undo with " + (empty ? "nothing" : "a spell") + " on the stack: " + d.get("undo"));
                    todo.poll();
                    JsonObject r = new JsonObject();
                    r.addProperty("seq", d.get("seq").getAsInt());
                    r.addProperty("undo", true);
                    return r;
                }
                boolean over = !todo.isEmpty() && todo.peek().startsWith("+");
                int o = !todo.isEmpty() && empty != over ? option(d, over ? todo.peek().substring(1) : todo.peek()) : -1;
                if (o < 0) return null;
                todo.poll();
                return BoardsQaTests.pick(d, o);
            }
            if (his[0] == null) return null;
            if (is(d, "payMana") || is(d, "target")) his[0].pushState("TestAsk");   // his board in the middle of the cast
            if ("cancel".equals(todo.peek())) {
                int o = is(d, "payMana") ? CastBackTests.backOption(d) : -1;
                if (o < 0) return null;
                todo.poll();
                return BoardsQaTests.pick(d, o);
            }
            int o = todo.isEmpty() ? -1 : BoardsQaTests.opt(d, todo.peek());
            if (o >= 0 && (is(d, "payMana") || !todo.peek().startsWith("Cast "))) { todo.poll(); return BoardsQaTests.pick(d, o); }
            o = is(d, "payMana") ? -1 : BoardsQaTests.opt(d, KRENKO);   // the card Gonti exiles
            return o < 0 ? null : BoardsQaTests.pick(d, o);
        });
        boolean[] replied = { false };
        BoardsQaTests.Bot bob = new BoardsQaTests.Bot(d -> {
            if (d.has("commanderMove")) return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "No"));
            if (reply == null || !is(d, "priority") || replied[0] || BoardsQaTests.stackEmpty(d) || d.getAsJsonObject("state").getAsJsonArray("stack").toString().contains(DRAW)) return null;
            int o = BoardsQaTests.opt(d, "Cast " + reply);
            if (o < 0) return null;
            replied[0] = true;
            return BoardsQaTests.pick(d, o);
        }) {
            @Override public synchronized JsonObject onMessage(JsonObject m) {
                String event = ScriptPolicy.str(m, "event");
                if ("TestEnd".equals(event)) note(m);
                if ("TestEnd".equals(event)) seen.ended = true;
                if (!seen.ended) note(m);
                return super.onMessage(m);
            }

            private void note(JsonObject m) {
                List<String> named = seen.undone ? seen.after : seen.named;
                String event = ScriptPolicy.str(m, "event");
                // the log, the event's details: first, and in every message. Only the last update of a run carries a board (Decider,
                // ONE_STATE_PER_BATCH), so "SpellAbilityCast" with its log line usually comes without one and was never read here
                if (seen.unpaid > 0 || him.equals(BOLT)) for (var e : m.entrySet())   // foretelling: a special action, its cost is the first thing asked
                    if (!e.getKey().equals("state") && e.getValue().toString().contains(him)) named.add(e.getKey() + " at " + event + ": " + e.getValue());
                JsonObject s = m.getAsJsonObject("state");
                String b = place(s, whose, him);
                if (b == null) return;
                seen.board = s;
                if (!b.equals(seen.last())) seen.bob.add(b);
                // all of the board but the commander's own box (its place is what "bob" follows): his side too, the top card, combat, phased out...
                JsonObject all = s.deepCopy();
                for (JsonElement p : all.getAsJsonArray("players")) for (String k : new String[] { "commanders", "commanderDamage" }) p.getAsJsonObject().remove(k);
                if (all.toString().contains(him)) named.add("the board at " + event + ": " + all);
                // set and number name a card as well as its name does
                for (JsonElement p : s.getAsJsonArray("players")) for (String zone : new String[] { "battlefield", "exile" }) {
                    if (!p.getAsJsonObject().has(zone)) continue;
                    for (JsonElement c : p.getAsJsonObject().getAsJsonArray(zone)) for (String k : new String[] { "set", "collectorNumber", "imageKey" })
                        if (c.getAsJsonObject().has("faceDown") && c.getAsJsonObject().has(k)) seen.wrong.add("a face-down card shows its printing (" + k + ") at " + event + ": " + c);
                }
                if ("TestUndo".equals(event)) seen.undone = true;   // that board is still the old one
                if ("TestAsk".equals(ScriptPolicy.str(m, "event"))) seen.unpaid++;
                for (JsonElement e : player(s, whose).getAsJsonArray("exile")) if (e.getAsJsonObject().has("commander")) seen.wrong.add("marked in exile");
            }
        };
        RowsViewTests.play(true, l, 90, me[0], bob);
        System.out.println("  " + steps + ": Bob read " + seen.bob + ", you " + seen.you + ", boards in the middle of a cast " + seen.unpaid + ", wrong " + seen.wrong);
        RowsViewTests.reached(todo.isEmpty(), "never offered: " + todo + " " + seen.wrong);
        RowsViewTests.reached(reply == null || replied[0], "Bob never answered with " + reply);
        RowsViewTests.reached(seen.ended && seen.unpaid > 0, "Bob got no board in the middle of a cast or at the end");
        check(seen.wrong.isEmpty(), "nothing else wrong: " + seen.wrong);
        return seen;
    }

    /** The option with this text; for a "Cast X" never the face-down way. */
    private static int option(JsonObject d, String text) {
        for (JsonElement e : d.getAsJsonArray("options")) {
            String label = ScriptPolicy.str(e.getAsJsonObject(), "label").toLowerCase();
            if (label.contains(text.toLowerCase()) && (!text.startsWith("Cast ") || !label.contains(DOWN))) return e.getAsJsonObject().get("id").getAsInt();
        }
        return -1;
    }

    /** Your commander is on top of your library; you draw it with Reach Through Mists. */
    private static String[] drawn(String lands, String... more) {
        List<String> l = new ArrayList<>(List.of("p0hand=" + DRAW, "p0library=" + ARNO + "|IsCommander;" + LIB, "p0battlefield=Island;" + lands));
        l.addAll(List.of(more));
        return l.toArray(new String[0]);
    }

    private static void only(Seen s, String place) {
        check(s.bob.equals(List.of(place)), "Bob reads only \"" + place + "\", all the time: " + s.bob);
    }

    private static final String FOUR = "Swamp;Swamp;Mountain;Mountain";

    static void faceDown() throws Exception {
        Seen s = play("You", null, List.of("Cast " + DRAW, DOWN, "cancel"), drawn(FOUR));
        only(s, "Library");
        check(s.you.get(s.you.size() - 1).startsWith("Hand"), "you see it in your hand: " + s.you);
        // Cancel gives the tapped City of Brass back too: the whole game goes back (E-8)
        only(play("You", null, List.of("Cast " + DRAW, DOWN, "City of Brass", "cancel"), drawn("City of Brass;Swamp;Swamp;Mountain")), "Library");
    }

    static void faceUp() throws Exception {
        only(play("You", null, List.of("Cast " + DRAW, "Cast " + ARNO, "cancel"), drawn(FOUR)), "Library");
        only(play("You", null, List.of("Cast " + DRAW, "Cast " + ARNO, "City of Brass", "cancel"), drawn("City of Brass;Swamp;Mountain;Mountain")), "Library");
    }

    static void gonti() throws Exception {
        RowsViewTests.Boards all = new RowsViewTests.Boards();
        for (List<String> way : List.of(List.of("cancel"), List.of("City of Brass", "cancel"))) {
            List<String> steps = new ArrayList<>(List.of("Cast Gonti", "Cast Krenko"));
            steps.addAll(way);
            all.at("Gonti, " + way, () -> only(play("Bob", null, steps, "p0hand=Gonti, Lord of Luxury", "p0battlefield=City of Brass;City of Brass;" + many("Swamp", 8),
                    "p1library=Krenko, Mob Boss|IsCommander;" + LIB), "Library"));
        }
        // the opposite: really cast, it is named on the stack and where it goes
        all.at("Gonti, really cast", () -> {
            Seen cast = play("Bob", null, List.of("Cast Gonti", "Cast Krenko"), "p0hand=Gonti, Lord of Luxury", "p0battlefield=" + many("Swamp", 8),
                    "p1library=Krenko, Mob Boss|IsCommander;" + LIB);
            check(cast.bob.size() >= 3 && cast.bob.get(0).equals("Library") && cast.bob.get(1).startsWith("On the stack") && cast.bob.get(1).endsWith("with its id")
                    && cast.last().startsWith("Battlefield"), "cast for real, Bob reads where it is: " + cast.bob);
        });
        all.end();
    }

    /** The one ability on these boards that isn't mana or a spell: turning the face-down card up. */
    private static final String UP = "Activate ";

    private static void unnamed(Seen s) { check(s.named.isEmpty() && s.after.isEmpty(), "Bob is sent its name nowhere: " + s.named + s.after); }

    static void undone() throws Exception {
        RowsViewTests.Boards all = new RowsViewTests.Boards();
        // A finished cast can be taken back while the spell waits on the stack: the caster gets priority first (CR 117.3c), and nobody else
        // has had it. You are asked there if you hold priority, or without smart stops (as here) if you could answer: Mogg Fanatic,
        // "Sacrifice this creature: It deals 1 damage to any target." These boards had only an Ornithopter for that, which can't be cast
        // then, so you were asked after the opponent had priority and the spell had resolved: both end the Undo (Decider.undoBarriers).
        String[] board = drawn(FOUR + ";Mogg Fanatic");
        all.at("face down, undone on the stack", () -> {
            Seen down = play("You", null, List.of("Cast " + DRAW, DOWN, "undo"), board);
            RowsViewTests.reached(down.onStack, "the spell was still on the stack");
            only(down, "Library");
            check(down.you.get(down.you.size() - 1).startsWith("Hand"), "it is back in your hand: " + down.you);
            unnamed(down);
        });
        all.at("face up, undone on the stack", () -> {
            Seen up = play("You", null, List.of("Cast " + DRAW, "Cast " + ARNO, "undo"), board);
            RowsViewTests.reached(up.onStack, "the spell was still on the stack");
            check(up.bob.equals(List.of("Library", "On the stack with its id", "Library")), "face up: where it was while it was cast, then as before: " + up.bob);
            check(up.you.get(up.you.size() - 1).startsWith("Hand"), "it is back in your hand: " + up.you);
            check(up.undone && up.after.isEmpty(), "from the Undo on Bob is sent its name nowhere: " + up.after);
        });
        // something done AFTER the face-down cast: Undo puts the whole game back, with the face-down card in it
        all.at("face down, a land tapped over it, both undone", () -> {
            Seen tap = play("You", null, List.of("Cast " + DRAW, DOWN, "+Tap for mana", "undo", "undo"), drawn(FOUR + ";Forest;Mogg Fanatic"));
            only(tap, "Library");
            check(tap.you.get(tap.you.size() - 1).startsWith("Hand"), "it is back in your hand: " + tap.you);
            unnamed(tap);
        });
        all.at("face down on the battlefield, a land tapped later, undone", () -> {
            String[] b = drawn(FOUR + ";Forest");
            b[0] += ";Ornithopter";
            Seen tap = play("You", null, List.of("Cast " + DRAW, DOWN, "Tap for mana", "undo"), b);
            only(tap, "Library");
            check(tap.undone, "the Undo really began");
            check(tap.you.get(tap.you.size() - 1).startsWith("Battlefield, face down"), "it is still there, face down: " + tap.you);
            unnamed(tap);
        });
        // Turning it up doesn't use the stack (a special action, CR 116.2b), so you are asked at once. Bob saw it: no Undo, and the reason is
        // the true one (it was "You saw hidden cards since then"). Who else may be there: rowsUndoTurnedUp.
        all.at("disguised, turned face up", () -> {
            String[] b = drawn("Wastes;Wastes;Wastes;Swamp;Mountain");   // Disguise {B}{R}
            b[0] += ";Ornithopter";
            Seen s = play("You", null, List.of("Cast " + DRAW, DOWN, "Wastes", "Wastes", "Wastes", UP, "no undo"), b);
            check(UndoSupport.TURNED_UP.equals(s.why) && s.last().equals("Battlefield with its id"), "why: " + s.why + ", Bob reads " + s.bob);
        });
        // Soul Summons, {1}{W}: "Manifest the top card of your library. (Put it onto the battlefield face down as a 2/2 creature. Turn it face
        // up any time for its mana cost if it's a creature card.)"
        all.at("manifested, turned face up", () -> {
            Seen s = play("You", null, List.of("Cast Soul Summons", "Wastes", UP, "no undo"),
                    "p0hand=Soul Summons;Ornithopter", "p0library=" + ARNO + "|IsCommander;" + LIB, "p0battlefield=Plains;Wastes;Wastes;Wastes;Swamp;Mountain");
            check(UndoSupport.TURNED_UP.equals(s.why) && s.last().equals("Battlefield with its id"), "why: " + s.why + ", Bob reads " + s.bob);
        });
        // Demon Bolt: "Foretell {R}". Foretelling is a special action too (CR 702.143a, 116.2h: pay {2}, exile it from your hand face down):
        // no stack, so you are asked at once (Shock and the third Mountain are left) and Undo is there.
        all.at("foretold, undone", () -> {
            Seen told = play(BOLT, "You", null, List.of("Activate " + BOLT, "undo"), "p0hand=" + BOLT + ";Shock", "p0battlefield=Mountain;Mountain;Mountain");
            String before = "2 in hand, 0 face down in exile", foretold = "1 in hand, 1 face down in exile";
            RowsViewTests.reached(told.undone && told.bob.contains(foretold), "Bob saw a card face down in your exile, then the Undo: " + told.bob);
            RowsViewTests.reached(told.you.contains("named in exile"), "you had foretold it: " + told.you);
            check(told.last().equals(before) && told.bob.indexOf(before) < told.bob.indexOf(foretold), "for Bob your hand and exile are as before: " + told.bob);
            check(told.you.get(told.you.size() - 1).equals("named in hand"), "it is back in your hand: " + told.you);
            unnamed(told);
        });
        // the opposite: once it has resolved it can't be taken back, and the reason is the true one
        String[] later = drawn(FOUR);
        later[0] += ";Ornithopter";   // so that you are asked again in this turn
        for (String way : List.of(DOWN, "Cast " + ARNO)) all.at(way + ", resolved", () -> {
            Seen late = play("You", null, List.of("Cast " + DRAW, way, "no undo"), later);
            check("Something on the stack resolved".equals(late.why), "why Undo isn't offered: " + late.why);
            check(late.last().equals(way.equals(DOWN) ? "Library" : "Battlefield with its id"), "Bob reads what he may know: " + late.bob);
            if (way.equals(DOWN)) unnamed(late);
        });
        // from the command zone everybody knew it: it stays there until it is cast, and after Cancel
        all.at("from the command zone, cancelled", () -> only(play("You", null, List.of("Cast " + ARNO, "cancel"), "p0command=" + ARNO + "|IsCommander", "p0battlefield=" + FOUR), "Command zone with its id"));
        all.end();
    }

    // ------------------------------------------------------------------ turned face up

    /** One table for rowsUndoTurnedUp: you and an AI, and Bob, if he is there. */
    private static final class Table {
        final List<String> steps = new ArrayList<>(), boards = new ArrayList<>();   // each step taken at a priority question, and your board right before it; at the end "end"
        String why = "";        // "no undo": the reason
        boolean undone, onStack, bobSaw, bobOut;
        String board(String step, int nth) {
            for (int i = 0; i < steps.size(); i++) if (steps.get(i).equals(step) && nth-- == 0) return boards.get(i);
            throw new AssertionError("BOARD NOT REACHED: " + step + " in " + steps);
        }
    }

    /** What is yours to see, with the numbers of your cards: equal before and after means that the Undo put it all back. */
    private static String mine(JsonObject state) {
        JsonObject p = player(state, "You");
        List<String> l = new ArrayList<>();
        for (JsonElement e : p.getAsJsonArray("battlefield")) {
            JsonObject c = e.getAsJsonObject();
            l.add(ScriptPolicy.str(c, "name") + "#" + c.get("id") + (c.has("faceDown") ? " face down" : "") + (c.get("tapped").getAsBoolean() ? " tapped" : ""));
        }
        l.sort(null);
        return l + ", hand " + p.get("handSize") + ", life " + p.get("life") + ", commanders " + p.get("commanders");
    }

    private static boolean faceUp(JsonObject state, String him) {
        JsonObject p = state == null ? null : player(state, "You");
        if (p != null) for (JsonElement e : p.getAsJsonArray("battlefield"))
            if (ScriptPolicy.str(e.getAsJsonObject(), "name").equals(him) && !e.getAsJsonObject().has("faceDown")) return true;
        return false;
    }

    /**
     * bob: "nobody" (only you and the AI), "here", "lost connection" (the server drops what is sent to him, and the game goes on until it
     * needs him), "watching" (he conceded and stays) or "gone" (his connection was lost for good). Steps as in play(), at a priority
     * question; "Wastes": pay with it.
     */
    private static Table table(String bob, String him, List<String> steps, String... lines) throws Exception {
        List<String> l = new ArrayList<>(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true"));
        l.addAll(List.of(lines));
        for (int i = 0; i < (bob.equals("nobody") ? 2 : 3); i++) for (String d : new String[] { "life=40", "hand=", "library=" + LIB, "battlefield=Wastes" }) {
            String key = "p" + i + d.substring(0, d.indexOf('=') + 1);
            if (l.stream().noneMatch(x -> x.startsWith(key))) l.add("p" + i + d);
        }
        Table t = new Table();
        Deque<String> todo = new ArrayDeque<>(steps);
        QueueChannel[] you = QueueChannel.pair(), his = QueueChannel.pair();
        java.util.concurrent.atomic.AtomicBoolean cut = new java.util.concurrent.atomic.AtomicBoolean();
        java.util.concurrent.CountDownLatch end = new java.util.concurrent.CountDownLatch(1);
        Channel bobs = new Channel() {
            @Override public void send(JsonObject m) { if (!cut.get()) his[0].send(m); }   // WebSocketServer.Seat.send: dropped while disconnected
            @Override public JsonObject receive() { return his[0].receive(); }
            @Override public JsonObject takeConcede() { return his[0].takeConcede(); }
            @Override public JsonObject takeSaid() { return his[0].takeSaid(); }
        };
        boolean[] begun = { false };
        BoardsQaTests.Bot me = new BoardsQaTests.Bot(d -> {
            if (d.has("commanderMove")) return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "No"));
            if (is(d, "payMana")) {
                int o = "Wastes".equals(todo.peek()) ? BoardsQaTests.opt(d, "Wastes") : -1;
                if (o < 0) return null;
                todo.poll();
                return BoardsQaTests.pick(d, o);
            }
            if (is(d, "target")) {   // Break Open: the only one it can have; the first answer offered is Cancel
                int o = BoardsQaTests.opt(d, "Face-down");
                return o < 0 ? null : BoardsQaTests.pick(d, o);
            }
            if (!is(d, "priority")) return null;
            if (!begun[0]) {   // he leaves now; the game reads it before anybody gets priority again
                begun[0] = true;
                if (bob.equals("lost connection")) cut.set(true);
                if (bob.equals("watching")) his[1].send(concede());
                if (bob.equals("gone")) his[1].close();
            }
            boolean empty = BoardsQaTests.stackEmpty(d);
            String step = todo.isEmpty() ? "end" : todo.peek();
            JsonObject undo = d.has("undo") ? d.getAsJsonObject("undo") : new JsonObject(), r = null;
            boolean can = undo.has("can") && undo.get("can").getAsBoolean();
            if (step.equals("end") || step.equals("no undo") || BoardsQaTests.turn(d) > 1) {
                if (!empty && BoardsQaTests.turn(d) == 1) return null;
                if (step.equals("no undo") && BoardsQaTests.turn(d) == 1) {
                    todo.poll();
                    t.why = can ? "Undo was offered: " + undo : ScriptPolicy.str(undo, "why");
                }
                r = concede();
                Decider b = bob.equals("nobody") ? null : Decider.forChannel(bobs);
                if (b != null) {
                    t.bobOut = b.hasConceded();
                    b.pushState("TestEnd");
                    try { if (!cut.get() && !bob.equals("gone")) end.await(20, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException e) { return r; }
                    if (!b.hasConceded()) his[1].send(concede());   // so that the game ends
                }
            } else if (step.equals("undo")) {
                if (!can) { todo.clear(); t.why = "Undo wasn't offered: " + undo; return concede(); }
                t.undone = true;
                t.onStack = !empty;
                r = new JsonObject();
                r.addProperty("seq", d.get("seq").getAsInt());
                r.addProperty("undo", true);
                todo.poll();
            } else {
                int o = empty ? option(d, step) : -1;
                if (o < 0) return null;
                todo.poll();
                r = BoardsQaTests.pick(d, o);
            }
            t.steps.add(step);
            t.boards.add(mine(d.getAsJsonObject("state")));
            return r;
        });
        BoardsQaTests.Bot him2 = new BoardsQaTests.Bot(d -> d.has("commanderMove") ? BoardsQaTests.pick(d, BoardsQaTests.opt(d, "No")) : null) {
            @Override public synchronized JsonObject onMessage(JsonObject m) {
                if (faceUp(m.getAsJsonObject("state"), him)) t.bobSaw = true;
                if ("TestEnd".equals(ScriptPolicy.str(m, "event"))) end.countDown();
                return super.onMessage(m);
            }
        };
        List<LiveGame.Seat> seats = new ArrayList<>();
        me.server = you[0];
        LiveTests.runClient(you[1], me);
        seats.add(new LiveGame.Seat("You", LiveTests.MUTANT_MENACE, you[0]));
        if (!bob.equals("nobody")) {
            him2.server = bobs;
            LiveTests.runClient(his[1], him2);
            seats.add(new LiveGame.Seat("Bob", LiveTests.MUTANT_MENACE, bobs));
        }
        seats.add(new LiveGame.Seat("Computer", LiveTests.MUTANT_MENACE, null));
        JsonObject r = LiveGame.play(LiveTests.decksDir(), seats, 42, l, forge.game.GameType.Commander, 0, 90);
        System.out.println("  Bob " + bob + ", " + steps + ": why [" + t.why + "], Bob saw it face up " + t.bobSaw);
        for (int i = 0; i < t.steps.size(); i++) System.out.println("    " + t.steps.get(i) + ": " + t.boards.get(i));
        check(!r.has("timedOut"), "no time-out");
        check(!t.why.startsWith("Undo was"), t.why);
        RowsViewTests.reached(todo.isEmpty(), "never offered: " + todo + ", taken " + t.steps);
        RowsViewTests.reached(t.bobOut == (bob.equals("watching") || bob.equals("gone")), "Bob " + bob + ", out of the game " + t.bobOut);
        return t;
    }

    /** Turned up, taken back, turned up again: each time all is as it was. */
    private static void backAndAgain(Table t) {
        String down = t.board(UP, 0), up = t.board("undo", 0);
        RowsViewTests.reached(t.undone && down.contains("face down") && !up.contains("face down"), "it was turned face up: " + down + " / " + up);
        check(t.board(UP, 1).equals(down), "after Undo all is as before, face down, the lands untapped: " + down + " / " + t.board(UP, 1));
        check(t.board("end", 0).equals(up), "it can be turned face up again, for the same: " + up + " / " + t.board("end", 0));
    }

    private static final String HIDDEN = "You saw hidden cards since then", BEARS = "Grizzly Bears", DELVER = "Delver of Secrets";

    /** Soul Summons manifests this card. The lands: Plains and a Wastes for it, and exactly what turning the card up costs. */
    private static String[] manifest(String card, String lands) {
        return new String[] { "p0hand=Soul Summons;Ornithopter", "p0library=" + card + ";" + LIB, "p0battlefield=Plains;Wastes;" + lands };
    }

    /**
     * The rule (Home base, Dec 22): a card turned face up isn't turned down again while another person is there to have seen it, and the
     * reason says so. Against AIs alone it can be taken back, unless something hidden was shown since.
     */
    static void turnedUp() throws Exception {
        RowsViewTests.Boards all = new RowsViewTests.Boards();
        List<String> refused = List.of("Cast Soul Summons", "Wastes", UP, "no undo"), again = List.of("Cast Soul Summons", "Wastes", UP, "undo", UP);
        // Delver of Secrets // Insectile Aberration is double-faced: Forge tells Bob nothing, so Undo was offered
        for (String bob : List.of("here", "lost connection")) all.at("a double-faced card, Bob " + bob, () -> {
            Table t = table(bob, DELVER, refused, manifest(DELVER, "Island"));
            check(UndoSupport.TURNED_UP.equals(t.why), "why Undo isn't offered: " + t.why);
            RowsViewTests.reached(t.bobSaw == bob.equals("here"), "Bob saw it face up: " + t.bobSaw);
        });
        // he is out of the game, so Forge doesn't tell him, but he still gets every board
        all.at("Bob conceded and watches", () -> {
            Table t = table("watching", BEARS, refused, manifest(BEARS, "Forest;Wastes"));
            check(UndoSupport.TURNED_UP.equals(t.why), "why Undo isn't offered: " + t.why);
            RowsViewTests.reached(t.bobSaw, "Bob saw it face up");
        });
        all.at("Bob here, a land tapped after it", () -> {
            Table t = table("here", DELVER, List.of("Cast Soul Summons", "Wastes", UP, "Tap for mana", "undo", "no undo"), manifest(DELVER, "Island;Plains"));   // double-faced: Forge itself wouldn't stop the second Undo
            check(t.board("no undo", 0).equals(t.board("Tap for mana", 0)), "the land is untapped, the card stays face up: " + t.board("Tap for mana", 0) + " / " + t.board("no undo", 0));
            check(!HIDDEN.equals(t.why), "no untrue reason: " + t.why);
        });
        // Break Open: "Turn target face-down creature an opponent controls face up." Nothing is face up while it waits on the stack.
        // Mogg Fanatic: something to answer with, so you are asked there. (Not "FaceDown:Manifested": Forge can't set that up)
        all.at("Bob here, Break Open on the stack", () -> {
            Table t = table("here", BEARS, List.of("Cast Break Open", "undo"), "p0hand=Break Open", "p0battlefield=Mountain;Mountain;Mogg Fanatic", "p1battlefield=Wastes;Grizzly Bears|FaceDown");
            RowsViewTests.reached(t.undone && t.onStack, "undone with the spell on the stack");
            check(t.board("end", 0).equals(t.board("Cast Break Open", 0)), "the spell is back in your hand: " + t.boards);
        });
        // nobody else is there to have seen it
        for (String bob : List.of("nobody", "gone")) all.at("manifested, Bob " + bob, () -> backAndAgain(table(bob, BEARS, again, manifest(BEARS, "Forest;Wastes"))));
        all.at("a double-faced card, nobody else", () -> backAndAgain(table("nobody", DELVER, again, manifest(DELVER, "Island"))));
        all.at("your commander, nobody else", () -> backAndAgain(table("nobody", ARNO, again, manifest(ARNO + "|IsCommander", "Wastes;Wastes;Swamp;Mountain"))));
        all.at("disguised, nobody else", () -> backAndAgain(table("nobody", ARNO, List.of(DOWN, "Wastes", "Wastes", "Wastes", UP, "undo", UP),   // Disguise {B}{R}
                "p0hand=" + ARNO + ";Ornithopter", "p0battlefield=Wastes;Wastes;Wastes;Swamp;Mountain")));
        // Secret Plans: "Whenever a permanent you control is turned face up, draw a card."
        all.at("turned up and a card drawn, nobody else", () -> {
            String[] b = manifest(BEARS, "Forest;Wastes");
            b[2] += ";Secret Plans";
            Table t = table("nobody", BEARS, refused, b);
            check(List.of("Something on the stack resolved", "A card was drawn (hidden information)", "A card left a library (hidden information)", "An opponent has acted since").contains(t.why),
                    "a true reason: " + t.why);
            RowsViewTests.reached(t.board("no undo", 0).contains("hand 2"), "the card was drawn: " + t.board("no undo", 0));
        });
        all.end();
    }

    /**
     * What Bob was sent by the bridge itself: nothing here pushes him a board (play() above does, so it can't show this). At each question
     * you get, mark() waits until he has read everything sent before it.
     */
    private static final class Watching extends BoardsQaTests.Bot {
        final List<String> told = new ArrayList<>();   // an update that says what was undone
        private int marks = 0;
        Watching() { super(d -> null); }

        @Override public synchronized JsonObject onMessage(JsonObject m) {
            if ("TestMark".equals(ScriptPolicy.str(m, "type"))) { marks++; notifyAll(); return null; }
            if (m.has("undone") || "Undo".equals(ScriptPolicy.str(m, "event"))) told.add(ScriptPolicy.str(m, "event") + " " + m.get("undone"));
            return super.onMessage(m);
        }

        /** His board now, in short. */
        synchronized String board() {
            int want = marks + 1;
            JsonObject m = new JsonObject();
            m.addProperty("type", "TestMark");
            Decider.forChannel(server).sendLight(m);
            try { for (int i = 0; i < 100 && marks < want; i++) wait(100); } catch (InterruptedException e) { return "interrupted"; }
            if (marks < want || lastState == null) return "no answer";
            JsonObject you = player(lastState, "You");
            int tapped = 0;
            for (JsonElement e : you.getAsJsonArray("battlefield")) if (e.getAsJsonObject().get("tapped").getAsBoolean()) tapped++;
            return "stack " + lastState.getAsJsonArray("stack").size() + ", hand " + you.get("handSize") + ", life " + you.get("life") + ", tapped " + tapped;
        }
    }

    /** You cast this spell; at the first question after that where then answers, his board is noted; at the next priority question again. */
    private static List<String> watched(Watching bob, String spell, java.util.function.Function<JsonObject, JsonObject> then, String... more) throws Exception {
        List<String> l = new ArrayList<>(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true", "p0life=40", "p1life=40",
                "p1hand=", "p0library=" + LIB, "p1library=" + LIB, "p1battlefield=Wastes"));
        l.addAll(List.of(more));
        List<String> boards = new ArrayList<>();
        boolean[] cast = { false };
        RowsViewTests.play(true, l, 90, new BoardsQaTests.Bot(d -> {
            if (!cast[0]) {
                int o = is(d, "priority") ? BoardsQaTests.opt(d, "Cast " + spell) : -1;
                if (o < 0) return null;
                cast[0] = true;
                boards.add(bob.board());
                return BoardsQaTests.pick(d, o);
            }
            if (boards.size() == 1) {
                JsonObject r = then.apply(d);
                if (r != null && !r.has("again")) boards.add(bob.board());
                if (r != null) r.remove("again");
                return r;
            }
            if (!is(d, "priority")) return null;
            if (boards.size() == 2) boards.add(bob.board());
            return concede();
        }), bob);
        System.out.println("  " + spell + ": Bob saw " + boards + ", told " + bob.told);
        return boards;
    }

    static void undoShown() throws Exception {
        RowsViewTests.Boards all = new RowsViewTests.Boards();
        all.at("a spell on the stack, undone", () -> {
            Watching bob = new Watching();
            // Mogg Fanatic: something to answer with, so you are asked while the spell waits (see rowsUndoFaceDown)
            List<String> b = watched(bob, "Grizzly Bears", d -> {
                if (!is(d, "priority") || BoardsQaTests.stackEmpty(d) || !d.has("undo") || !d.getAsJsonObject("undo").get("can").getAsBoolean()) return null;
                JsonObject r = new JsonObject();
                r.addProperty("seq", d.get("seq").getAsInt());
                r.addProperty("undo", true);
                return r;
            }, "p0hand=Grizzly Bears", "p0battlefield=Forest;Forest;Mogg Fanatic");
            RowsViewTests.reached(b.size() == 3 && b.get(1).equals("stack 1, hand 0, life 40, tapped 2"), "Bob saw the spell before the Undo: " + b);
            check(b.get(2).equals("stack 0, hand 1, life 40, tapped 0"), "after the Undo Bob sees no spell, and the card and the lands back: " + b);
            check(bob.told.isEmpty(), "he isn't told what was undone: " + bob.told);
        });
        // CR 733.1: a reversed cast returns its payments and reverses its mana abilities. Ancient Tomb: "{T}: Add {C}{C}. This land deals 2 damage to you."
        all.at("a cancelled cast", () -> {
            Watching bob = new Watching();
            boolean[] tomb = { false };
            List<String> b = watched(bob, "Hill Giant", d -> {
                if (!is(d, "payMana")) return null;
                int o = tomb[0] ? CastBackTests.backOption(d) : BoardsQaTests.opt(d, "Ancient Tomb");
                if (o < 0) return null;
                JsonObject r = BoardsQaTests.pick(d, o);
                if (!tomb[0]) r.addProperty("again", true);   // the board that counts is the one at the next question
                tomb[0] = true;
                return r;
            }, "p0hand=Hill Giant", "p0battlefield=Ancient Tomb;Mountain;Mountain");
            RowsViewTests.reached(b.size() == 3 && b.get(1).contains("life 38, tapped 1"), "Bob saw what the Tomb did: " + b);
            check(b.get(2).equals("stack 0, hand 1, life 40, tapped 0"), "after Cancel Bob sees the life and the Tomb back: " + b);
            check(bob.told.isEmpty(), "he isn't told what was cancelled: " + bob.told);
        });
        all.end();
    }

    static void countered() throws Exception {
        for (boolean down : new boolean[] { true, false }) {
            for (String[] c : new String[][] { { "Remand", "Hand" }, { "Counterspell", "Graveyard with its id" } }) {
                Seen s = play("You", c[0], List.of("Cast " + DRAW, down ? DOWN : "Cast " + ARNO), drawn(FOUR, "p1hand=" + c[0], "p1battlefield=Island;Island"));
                check(s.last().equals(c[1]), c[0] + (down ? " on the face-down spell" : "") + ": everybody knows where it is now: " + s.bob);
                check(s.bob.contains("On the stack with its id") != down, "on the stack it was " + (down ? "not named" : "named") + ": " + s.bob);
            }
        }
    }

    /** CR 601.2e: a cast that turns out illegal is reversed. So the card's tie to exile is still there, and it can be cast again. */
    static void links() throws Exception {
        Throwable[] err = { null };
        Thread th = new Thread(() -> {
            String wrong = "";
            for (String kind : List.of("Mosswort Bridge", "foretold", "plotted", "Abbot of Keral Keep", "Dire Fleet Daredevil", "Light Up the Stage", "Gonti, Lord of Luxury")) {
                try { links(kind); } catch (Throwable e) { System.out.println("  WRONG: " + e); wrong += e + " / "; }   // all are shown, also when one is wrong
            }
            if (!wrong.isEmpty()) err[0] = new AssertionError(wrong);
        }, "Game-RowsCancelLeak");
        th.start();
        th.join();
        if (err[0] instanceof Exception e) throw e;
        if (err[0] instanceof Error e) throw e;
    }

    /**
     * What the player is offered for this card in exile: for its foretell cost, plotted, or because an effect lets you play it. The
     * Bridge's card isn't offered by itself: its ability finds the card the Bridge exiled ("you may play the exiled card").
     */
    private static SpellAbility offered(String kind, Card card, Player you) {
        for (SpellAbility s : card.getAllPossibleAbilities(you, false))
            if (kind.equals("foretold") ? s.isForetold() : kind.equals("plotted") ? s.isAlternativeCost(AlternativeCost.Plotted) : s.getMayPlay() != null) return s;
        return null;
    }

    /**
     * kind: what lets you cast the card from exile. A card's name: that card's own script makes the effect. Lost when the stack
     * refused the spell: ExileOnMoved, "the effect ends when the card leaves exile" (Abbot, Daredevil). Never lost, the opposite
     * case: ForgetOnMoved (Light Up the Stage, Gonti), which doesn't count a move to the stack.
     */
    private static void links(String kind) {
        boolean bridge = kind.equals("Mosswort Bridge"), foretold = kind.equals("foretold"), plotted = kind.equals("plotted"), gonti = kind.startsWith("Gonti");
        boolean effect = !bridge && !foretold && !plotted, down = bridge || foretold || gonti;
        String name = foretold ? "Demon Bolt" : "Murder", land = foretold ? "Mountain" : "Swamp";
        PayAudit.BoardSpec b = new PayAudit.BoardSpec();
        b.hand.add(name);
        if (kind.equals("Light Up the Stage")) b.hand.add(kind);
        b.bf.addAll(List.of(land, land, land));
        if (bridge || effect && b.hand.size() == 1) b.bf.add(kind);
        Game game = PayAudit.build(b);
        Player you = game.getPlayers().get(0);
        Card host = null, inHand = null;
        for (Card c : you.getCardsIn(List.of(ZoneType.Battlefield, ZoneType.Hand))) { if (c.getName().equals(kind)) host = c; if (c.getName().equals(name)) inHand = c; }
        Card card = game.getAction().moveTo(ZoneType.Exile, inHand, null, AbilityKey.newMap());
        SpellAbility murder = card.getFirstSpellAbility();   // face down it has none
        if (down) {
            card.turnFaceDown(true);
            card.addMayLookFaceDownExile(you);
        }
        if (foretold) card.setForetold(true);
        if (plotted) card.setPlotted(true);
        if (foretold || plotted) card.setTurnInZone(game.getPhaseHandler().getTurn() - 1);
        if (bridge) {   // as hideaway leaves it
            card.setExiledWith(host);
            card.setExiledBy(you);
            host.addExiledCard(card);
        }
        if (effect) {   // "you may play that card this turn", as the card's own script does it after it exiled the card
            host.addRemembered(card);
            SpellAbility may = AbilityFactory.getAbility(host, "DBEffect");
            may.setActivatingPlayer(you);
            AbilityUtils.resolve(may);
            game.getAction().checkStaticAbilities();
        }
        // the set-up is right: before the cast the way to cast it is there
        SpellAbility sa = bridge ? murder : offered(kind, card, you);
        String how = name + (effect ? " with " : ", ") + kind;
        System.out.println("  " + how + ", before the cast: " + sa + ", exiled with " + card.getExiledWith() + ", foretold " + card.isForetold() + ", plotted " + card.isPlotted());
        check(sa != null && (!bridge || card.getExiledWith() == host && host.getExiledCards().contains(card)), "before the cast it can be cast from exile (else the set-up is wrong): " + how);
        boolean[] cast = { false };
        PlayerControllerAi person = new PlayerControllerAi(game, you, you.getOriginalLobbyPlayer()) {
            @Override public boolean chooseTargetsFor(SpellAbility s) { return s.getTargets().add(game.getPlayers().get(1).getCreaturesInPlay().get(0)); }
            @Override public boolean payManaCost(ManaCost cost, CostPartMana part, SpellAbility s, String prompt, ManaConversionMatrix matrix, boolean effect) {
                boolean paid = super.payManaCost(cost, part, s, prompt, matrix, effect);
                s.clearTargets();   // the target is gone when the spell is put on the stack
                return paid;
            }
            @Override public CostDecisionMakerBase getCostDecisionMaker(Player p, SpellAbility s, boolean effect, String prompt) {
                if (plotted) s.clearTargets();   // the same for a spell that costs nothing
                return super.getCostDecisionMaker(p, s, effect, prompt);
            }
        };
        you.runWithController(() -> {
            Card secret = SecretExile.open(card, you);
            try {
                sa.setActivatingPlayer(you);
                sa.getRestrictions().setZone(ZoneType.Exile);
                cast[0] = PlaySpellAbility.playSpellAbility(person, you, sa);
            } finally {
                SecretExile.close(secret);
            }
        }, person);
        game.getAction().checkStaticAbilities();
        Card now = game.getCardState(card);
        String what = how + ": in " + now.getZone() + ", exiled with " + now.getExiledWith() + ", foretold " + now.isForetold() + ", plotted " + now.isPlotted();
        System.out.println("  " + what);
        check(cast[0] && game.getStack().isEmpty() && now.isInZone(ZoneType.Exile) && now.isFaceDown() == down, "refused by the stack, in exile again, face " + (down ? "down" : "up") + ": " + what);
        if (bridge) {
            check(now.getExiledWith() == host && now.getExiledBy() == you && host.getExiledCards().size() == 1 && host.getExiledCards().get(0) == now,
                    "the Bridge still has its card: " + host.getExiledCards() + ", " + what);
            return;
        }
        SpellAbility again = offered(kind, now, you);
        System.out.println("  casting it again is " + (again == null ? "not offered any more" : "offered: " + again));
        check(again != null, (foretold ? "it can be cast for its foretell cost again: " : plotted ? "it is still plotted and can be cast: " : "you may still play it: ") + what);
        if (foretold) check(!now.isForetoldCostByEffect(), "for its own foretell cost: " + what);
        if (gonti) check(ScriptPolicy.str(ViewJson.card(now, game.getPlayers().get(1).getView()), "name").equals("(hidden)") && ViewJson.card(now, you.getView()).toString().contains("Murder"),
                "Gonti's card is hidden from the others, and you may look at it: " + what);
    }

    static void refused() throws Exception {
        Throwable[] err = { null };
        Thread th = new Thread(() -> {
            try {
                refused(true, false);
                refused(true, true);
                refused(false, false);
            } catch (Throwable e) { err[0] = e; }
        }, "Game-RowsCancelLeak");   // GameState applies at once there
        th.start();
        th.join();
        if (err[0] instanceof Exception e) throw e;
        if (err[0] instanceof Error e) throw e;
    }

    /** down: Murder is face down in exile. asked: another card asks about it (hideaway), so it is face up already when it is cast. */
    private static void refused(boolean down, boolean asked) {
        PayAudit.BoardSpec b = new PayAudit.BoardSpec();
        b.hand.add("Murder");
        b.bf.addAll(List.of("Swamp", "Swamp", "Swamp"));
        Game game = PayAudit.build(b);
        Player you = game.getPlayers().get(0);
        Card card = game.getAction().moveTo(ZoneType.Exile, you.getCardsIn(ZoneType.Hand).get(0), null, AbilityKey.newMap());
        SpellAbility sa = card.getFirstSpellAbility();
        sa.setActivatingPlayer(you);
        sa.getRestrictions().setZone(ZoneType.Exile);   // you may cast it from there
        if (down) {
            card.turnFaceDown(true);
            card.addMayLookFaceDownExile(you);
        }
        int before = game.getGameLog().getAllEntries().size();
        boolean[] paid = { false }, cast = { false };
        PlayerControllerAi person = new PlayerControllerAi(game, you, you.getOriginalLobbyPlayer()) {
            @Override public boolean chooseTargetsFor(SpellAbility s) {
                return s.getTargets().add(game.getPlayers().get(1).getCreaturesInPlay().get(0));
            }
            @Override public boolean payManaCost(ManaCost cost, CostPartMana part, SpellAbility s, String prompt, ManaConversionMatrix matrix, boolean effect) {
                paid[0] = super.payManaCost(cost, part, s, prompt, matrix, effect);
                s.clearTargets();   // the target is gone when the spell is put on the stack
                return paid[0];
            }
        };
        you.runWithController(() -> {
            Card secret = SecretExile.open(card, you);   // as BridgeController and PlayEffect do it
            if (asked) card.forceTurnFaceUp();
            try {
                cast[0] = PlaySpellAbility.playSpellAbility(person, you, sa);   // the way of a person's cast, not the AI's
            } finally {
                SecretExile.close(secret);
            }
        }, person);
        List<GameLogEntry> all = game.getGameLog().getAllEntries();
        List<String> log = new ArrayList<>();
        for (GameLogEntry e : all.subList(before, all.size())) log.add(String.valueOf(LogWords.logLine(game, e)));
        String what = "Murder from exile, face " + (down ? "down" : "up") + (asked ? ", asked about" : "") + ": " + log;
        System.out.println("  " + what);
        check(cast[0] && paid[0] && game.getStack().isEmpty(), "paid for, and refused by the stack: " + what);
        String name = down ? "A spell" : "Murder";
        for (String line : List.of("Couldn't add to stack", "could not be put on the stack"))
            check(log.stream().anyMatch(l -> l.contains(line) && l.contains(name)), "\"" + line + "\" with " + name + ": " + what);
        if (down) check(log.stream().noneMatch(l -> l.contains("Murder") || l.contains("Destroy target creature")), "nothing names it: " + what);
        Card now = game.getCardState(card);
        check(now.isInZone(ZoneType.Exile) && now.isFaceDown() == down, "back in " + now.getZone() + ", face down " + now.isFaceDown() + ": " + what);
        String others = ScriptPolicy.str(ViewJson.card(now, game.getPlayers().get(1).getView()), "name");
        check(others.equals(down ? "(hidden)" : "Murder"), "the others see " + others + ": " + what);
        check(ViewJson.card(now, you.getView()).toString().contains("Murder"), "you may still look at it: " + what);
    }
}
