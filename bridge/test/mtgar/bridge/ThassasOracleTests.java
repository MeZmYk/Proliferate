// mtg-ar bridge tests. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.BoardsQaTests.concede;
import static mtgar.bridge.BoardsQaTests.is;
import static mtgar.bridge.BoardsQaTests.opt;
import static mtgar.bridge.BoardsQaTests.pick;
import static mtgar.bridge.BoardsQaTests.stackEmpty;
import static mtgar.bridge.LiveTests.check;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;

/**
 * fb-0194, Thassa's Oracle and a card that empties your library. Registered in LiveTests.
 *   oracleAnswer    with her trigger on the stack you are asked while Demonic Consultation can still make it win
 *   oracleOrders    the same two cards in the other orders win too
 */
final class ThassasOracleTests {
    private ThassasOracleTests() {}

    /**
     * fb-0194: Thassa's Oracle, then a card that empties the library: the trigger waits for it, without Hold. Only for a card that can
     * really take what is left, that can be paid, and while the trigger wouldn't win yet.
     */
    static void oracleAnswer() throws Exception {
        String big = BoardsQaTests.many("Grizzly Bears", 12), four = "Island;Island;Swamp;Swamp", five = BoardsQaTests.many("Island", 5);
        String[][] rows = {   // your card, lands, library, asked with the trigger on the stack?, who wins
            { "Demonic Consultation", four, big, "yes", "You" },
            { "Tainted Pact", four, "Grizzly Bears;Hill Giant;Craw Wurm;Forest;Mountain;Opt;Shock;Murder", "yes", "You" },
            { "Demonic Consultation", "Island;Island;Mountain", big, "no", "" },
            { "Demonic Consultation", four, "Grizzly Bears;Grizzly Bears", "no", "You" },
            { "Quick Study", five, "Grizzly Bears;Grizzly Bears;Grizzly Bears;Grizzly Bears", "yes", "You" },
            { "Quick Study", five, big, "no", "" },
            { "Murder", "Island;Island;Swamp;Swamp;Swamp", big, "no", "" },
        };
        List<String> bad = new ArrayList<>();
        for (String[] w : rows) {
            boolean[] cast = { false, false };
            HuntStopsTests.Seat you = new HuntStopsTests.Seat("{'autoEndTurn':true}", d -> {
                if (BoardsQaTests.turn(d) > 1) return concede();
                if (d.has("nameACard")) return pick(d, opt(d, "Thassa's Oracle"));
                if (is(d, "confirm") && ScriptPolicy.str(d, "prompt").contains("Tainted Pact") && opt(d, "No") >= 0) return pick(d, opt(d, "No"));
                if (!is(d, "priority")) return null;
                if (!cast[0]) { cast[0] = true; return pick(d, opt(d, "Cast Thassa's Oracle")); }
                if (!stackEmpty(d) && !cast[1] && opt(d, "Cast " + w[0]) >= 0) { cast[1] = true; return pick(d, opt(d, "Cast " + w[0])); }
                return null;
            });
            JsonObject r = HuntStopsTests.go(HuntStopsTests.board(2, "p0hand=Thassa's Oracle;" + w[0], "p0battlefield=" + w[1], "p0library=" + w[2]), null, forge.game.GameType.Constructed, 2, you, HuntStopsTests.bot());
            String title = w[0] + " with " + w[1] + " and " + w[2].split(";").length + " cards left";
            you.show(title + ", winner " + r.get("winner"));
            if (you.asked("trigger hasn't resolved yet: " + w[0]) != w[3].equals("yes")) bad.add(title + ": " + you.asks);
            if (w[4].equals("You") != "You".equals(ScriptPolicy.str(r, "winner"))) bad.add(title + ": winner " + r.get("winner"));
            if (w[4].equals("You") && !"Thassa's Oracle".equals(ScriptPolicy.str(r, "wonBy"))) bad.add(title + ": won by " + r.get("wonBy"));
        }
        check(bad.isEmpty(), "asked exactly when the card could still make the Oracle win: " + bad);
    }

    /** fb-0194, the other orders: the card on top of the Oracle spell itself (Hold), and before the Oracle: a win both times. */
    static void oracleOrders() throws Exception {
        List<String> bad = new ArrayList<>();
        for (String card : new String[] {"Demonic Consultation", "Tainted Pact"}) for (boolean first : new boolean[] {true, false}) {
            boolean[] cast = { false, false };
            HuntStopsTests.Seat you = new HuntStopsTests.Seat("{'autoEndTurn':true}", d -> {
                if (BoardsQaTests.turn(d) > 1) return concede();
                if (d.has("nameACard")) return pick(d, opt(d, "Thassa's Oracle"));
                if (is(d, "confirm") && ScriptPolicy.str(d, "prompt").contains("Tainted Pact") && opt(d, "No") >= 0) return pick(d, opt(d, "No"));
                if (!is(d, "priority")) return null;
                if (!cast[1] && (first || cast[0]) && opt(d, "Cast " + card) >= 0) { cast[1] = true; return pick(d, opt(d, "Cast " + card)); }
                if (cast[0] || !stackEmpty(d)) return null;
                cast[0] = true;
                JsonObject r = pick(d, opt(d, "Cast Thassa's Oracle"));
                if (!first) r.add("smartStops", BoardsQaTests.j("{'enabled':true,'oppPace':'off','hold':true}"));
                return r;
            });
            JsonObject r = HuntStopsTests.go(HuntStopsTests.board(2, "p0hand=Thassa's Oracle;" + card, "p0battlefield=Island;Island;Swamp;Swamp", "p0library=Grizzly Bears;Hill Giant;Craw Wurm;Forest;Mountain;Opt;Shock;Murder"),
                    null, forge.game.GameType.Constructed, 2, you, HuntStopsTests.bot());
            you.show(card + (first ? " first" : " on top of the Oracle spell") + ", winner " + r.get("winner"));
            if (!cast[0] || !cast[1] || !"You".equals(ScriptPolicy.str(r, "winner")) || !"Thassa's Oracle".equals(ScriptPolicy.str(r, "wonBy"))) bad.add(card + (first ? " first: " : " on the spell: ") + r.get("winner") + " " + you.asks);
        }
        check(bad.isEmpty(), "every order wins: " + bad);
    }
}
