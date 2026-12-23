// mtg-ar bridge tests. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.BoardsQaTests.concede;
import static mtgar.bridge.BoardsQaTests.is;
import static mtgar.bridge.BoardsQaTests.opt;
import static mtgar.bridge.BoardsQaTests.pick;
import static mtgar.bridge.LiveTests.check;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;

/**
 * fb-0100, Karmic Guide and Sister Hospitaller bring each other back while a sacrifice outlet kills them. Registered in LiveTests.
 *   returnLoopStop    you are asked before the trigger resolves while its creature can still be sacrificed for the next one, once each
 *                     time, and not in the boards that only look like it
 *   returnLoopRepeat  the combo is offered as a repeat after a few rounds by hand, and kills
 *   returnLoopPass    End turn, Resolve all and Pass let the trigger resolve
 */
final class ReturnLoopTests {
    private ReturnLoopTests() {}

    static final String STOP = "can still be sacrificed";

    /** One game: what was asked, the opponent's lowest life, sacrifices by hand, the repeats. */
    static final class Run {
        HuntStopsTests.Seat you;
        int life = 99, used, offers;
        final List<String> questions = new ArrayList<>(), ends = new ArrayList<>();
        boolean pressed;   // Resolve all
        int stops() { return (int) you.asks.stream().filter(a -> a.contains(STOP)).count(); }
    }

    private static boolean out(JsonObject d, String name) { return BoardsQaTests.count(d.getAsJsonObject("state"), "You", "battlefield", name) > 0; }

    private static JsonObject held(JsonObject answer) {
        answer.add("smartStops", BoardsQaTests.j("{'enabled':true,'oppPace':'off','hold':true}"));
        return answer;
    }

    /** Casts `card`, then at each question with its or the other's trigger waiting uses `outlet` on the one that is out. most: by hand; rounds: of a repeat. */
    static Run play(String card, String outlet, String battlefield, String yard, String hand, int life, String extra, String press, int most, int rounds) throws Exception {
        Run r = new Run();
        boolean[] cast = { false };
        boolean hold = press.equals("hold");   // Hold pressed again with every answer
        r.you = new HuntStopsTests.Seat(extra, d -> {
            JsonObject s = d.getAsJsonObject("state");
            if (is(d, "priority")) r.life = Math.min(r.life, BoardsQaTests.player(s, "Opponent").get("life").getAsInt());
            if (BoardsQaTests.turn(d) > 1) return concede();
            if (r.questions.size() < 60) r.questions.add(ScriptPolicy.str(d, "kind") + ": " + ScriptPolicy.str(d, "prompt").replace("\n", " / ") + (d.has("cycleOffer") ? " OFFER " + d.get("cycleOffer") : ""));
            if (d.has("cycleOffer") && rounds > 0) {
                r.offers++;
                JsonObject a = pick(d, d.getAsJsonObject("cycleOffer").get("answer").getAsInt()), c = new JsonObject();
                c.addProperty("n", rounds);
                a.add("cycle", c);
                return a;
            }
            if (is(d, "priority")) {
                if (BoardsQaTests.stackEmpty(d)) {
                    if (cast[0]) return concede();
                    cast[0] = true;
                    JsonObject a = pick(d, opt(d, "Cast " + card));
                    if (press.equals("endTurn")) a.add("smartStops", BoardsQaTests.j("{'enabled':true,'oppPace':'off','endTurn':true}"));
                    return hold || press.equals("resolveAll") ? held(a) : a;
                }
                if (press.equals("resolveAll") && ScriptPolicy.str(d, "stop").contains("holding")) {   // over the creature spell itself
                    JsonObject a = pick(d, opt(d, "Pass"));
                    a.add("smartStops", BoardsQaTests.j("{'enabled':true,'oppPace':'off','resolveAll':true}"));
                    r.pressed = true;
                    return a;
                }
                if (r.used < most && (out(d, "Karmic Guide") || out(d, "Sister Hospitaller")) && opt(d, outlet) >= 0) { r.used++; return hold ? held(pick(d, opt(d, outlet))) : pick(d, opt(d, outlet)); }
                return hold ? held(pick(d, opt(d, "Pass"))) : null;
            }
            for (String name : new String[] { "Karmic Guide", "Sister Hospitaller" }) if (!is(d, "priority") && opt(d, name) >= 0 && (is(d, "target") || is(d, "select") || is(d, "choose"))) return pick(d, opt(d, name));
            return null;
        });
        JsonObject res = HuntStopsTests.go(HuntStopsTests.board(2, "p0hand=" + card + (hand.isEmpty() ? "" : ";" + hand), "p0graveyard=" + yard, "p0battlefield=" + battlefield + ";" + BoardsQaTests.many("Plains", 5) + ";Swamp", "p1life=" + life),
                null, forge.game.GameType.Constructed, 1, r.you, HuntStopsTests.bot());
        if ("You".equals(ScriptPolicy.str(res, "winner"))) r.life = 0;
        for (String l : r.you.log.toString().split("\n")) if (l.contains("\"loop\"") && l.contains("reason")) r.ends.add(l);
        r.you.show(card + " with " + outlet + " | " + battlefield + " | " + yard + " | " + press + ": opponent at " + r.life + ", " + r.used + " by hand, " + r.offers + " offers " + r.ends);
        System.out.println("    " + String.join("\n    ", r.questions));
        return r;
    }

    private static final String PAIR = "Zulaport Cutthroat;", AUTO = "{'autoEndTurn':true}";

    static void returnLoopStop() throws Exception {
        List<String> bad = new ArrayList<>();
        String[][] rows = {   // your card, outlet option, battlefield, graveyard, asked?
            { "Karmic Guide", "Viscera Seer", PAIR + "Viscera Seer", "Sister Hospitaller", "yes" },
            { "Karmic Guide", "Ashnod's Altar", PAIR + "Ashnod's Altar", "Sister Hospitaller", "yes" },
            { "Karmic Guide", "Ashnod's Altar", "Ashnod's Altar", "Sister Hospitaller", "yes" },   // endless mana
            { "Karmic Guide", "Viscera Seer", PAIR + "Viscera Seer", "Grizzly Bears", "no" },      // nothing comes round again
            { "Karmic Guide", "Viscera Seer", PAIR + "Hill Giant", "Sister Hospitaller", "no" },   // no outlet
            { "Karmic Guide", "Phyrexian Vault", PAIR + "Phyrexian Vault|Tapped", "Sister Hospitaller", "no" },
            { "Karmic Guide", "Phyrexian Vault", PAIR + "Phyrexian Vault", "Sister Hospitaller", "no" },   // it costs mana
            { "Karmic Guide", "Krark-Clan Ironworks", PAIR + "Krark-Clan Ironworks", "Sister Hospitaller", "no" },   // takes artifacts only
        };
        for (String[] w : rows) {
            Run r = play(w[0], w[1], w[2], w[3], "", 30, AUTO, "", 6, 0);
            String title = w[1] + " | " + w[2] + " | " + w[3];
            if ((r.stops() > 0) != w[4].equals("yes")) bad.add(title + ": " + r.you.asks);
            if (w[4].equals("yes") && (r.used != 6 || r.stops() < 6 || r.stops() > 7)) bad.add(title + ": " + r.used + " sacrifices, " + r.stops() + " stops");
            if (w[2].startsWith(PAIR) && w[4].equals("yes") && r.life > 24) bad.add(title + ": opponent at " + r.life);
        }
        check(bad.isEmpty(), "asked exactly while the creature can still be sacrificed for the next round: " + bad);
    }

    static void returnLoopRepeat() throws Exception {
        List<String> bad = new ArrayList<>();
        for (String outlet : new String[] { "Viscera Seer", "Ashnod's Altar" }) {
            Run r = play("Karmic Guide", outlet, PAIR + outlet, "Sister Hospitaller", "", 40, AUTO, "", 30, 100);
            if (r.life > 0 || r.offers == 0 || r.used > 12) bad.add(outlet + ": opponent at " + r.life + ", " + r.offers + " offers, " + r.used + " by hand, " + r.ends);
        }
        check(bad.isEmpty(), "offered as a repeat, and it kills: " + bad);
    }

    static void returnLoopPass() throws Exception {
        List<String> bad = new ArrayList<>();
        for (String press : new String[] { "endTurn", "resolveAll" }) {
            Run r = play("Karmic Guide", "Viscera Seer", PAIR + "Viscera Seer", "Sister Hospitaller", "", 30, AUTO, press, 6, 0);
            if (r.stops() > 0 || press.equals("resolveAll") && !r.pressed) bad.add(press + ": " + r.you.asks);
        }
        Run r = play("Karmic Guide", "Viscera Seer", PAIR + "Viscera Seer", "Sister Hospitaller", "", 30, AUTO, "", 0, 0);   // passing each time: the Guide's trigger, no more
        if (r.stops() != 1) bad.add("passed: " + r.you.asks);
        check(bad.isEmpty(), "it lets the trigger resolve: " + bad);
    }

    /** How the combo went before the stop: Hold pressed with the cast. A measurement, only when named. */
    static void returnLoopHold() throws Exception {
        play("Karmic Guide", "Viscera Seer", PAIR + "Viscera Seer", "Sister Hospitaller", "", 30, AUTO, "hold", 6, 0);
    }
}
