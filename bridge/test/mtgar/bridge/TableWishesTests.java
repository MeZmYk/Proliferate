// mtg-ar bridge tests. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.BoardsQaTests.Bot;
import static mtgar.bridge.BoardsQaTests.concede;
import static mtgar.bridge.BoardsQaTests.is;
import static mtgar.bridge.BoardsQaTests.opt;
import static mtgar.bridge.BoardsQaTests.pick;
import static mtgar.bridge.BoardsQaTests.player;
import static mtgar.bridge.BoardsQaTests.stackEmpty;
import static mtgar.bridge.LiveTests.check;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;

/**
 * Players' reports about clarity on the table: what the server says (the page's part is in web/tokenmark.check.mjs
 * and web/pickall.check.mjs). Registered in LiveTests.
 *   legendWhichToken   fb-0191: the legend rule's question says which one you keep, and marks the token copy
 *   clansAllThree      fb-0198: Signal the Clans says that fewer than three cards with different names get you nothing; Gifts
 *                      Ungiven, which may find fewer, says nothing of the kind; Burning-Rune Demon needs exactly two
 */
final class TableWishesTests {
    private TableWishesTests() {}

    static List<JsonObject> options(JsonObject d) {
        List<JsonObject> l = new ArrayList<>();
        for (JsonElement e : d.getAsJsonArray("options")) l.add(e.getAsJsonObject());
        return l;
    }

    static void legendWhichToken() throws Exception {
        JsonObject[] legend = { null }, sac = { null };
        boolean[] cast = { false, false };
        Bot you = new Bot(d -> {
            if (is(d, "target")) return pick(d, opt(d, "Uugguu"));
            if (is(d, "select") && ScriptPolicy.str(d, "prompt").contains("legendary")) {
                legend[0] = d;
                for (JsonObject o : options(d)) if (!o.getAsJsonObject("card").has("token")) return pick(d, o.get("id").getAsInt());
            }
            if (is(d, "select") && opt(d, "Grizzly Bears") >= 0) { sac[0] = d; return pick(d, opt(d, "Grizzly Bears")); }
            if (!is(d, "priority") || !stackEmpty(d)) return null;
            if (!cast[0]) { cast[0] = true; return pick(d, opt(d, "Cast Cackling Counterpart")); }
            if (!cast[1]) { cast[1] = true; return pick(d, opt(d, "Cast Altar's Reap")); }
            return concede();
        });
        BoardsQaTests.play(BoardsQaTests.scenarioFile("table-legend-token.state"), 60, new BoardsQaTests.S("You", you), new BoardsQaTests.S("Opponent", null));
        check(legend[0] != null, "the legend rule asked");
        System.out.println("  legend: " + ScriptPolicy.str(legend[0], "prompt").replace("\n", " / ") + " source=" + legend[0].get("source") + " " + legend[0].get("options"));
        List<JsonObject> two = options(legend[0]);
        check(two.size() == 2 && two.stream().filter(o -> o.getAsJsonObject("card").has("token")).count() == 1, "one of the two says it is a token");
        check(ScriptPolicy.str(legend[0], "prompt").matches("(?s)Legend rule: choose the one you keep\\b.*graveyard.*"), "the question says which one: the one you keep");
        check(sac[0] != null && options(sac[0]).stream().filter(o -> o.has("card") && o.getAsJsonObject("card").has("token")).count() == 2, "the sacrifice question marks the two Soldier tokens");
        check(BoardsQaTests.count(you.lastState, "You", "battlefield", "Uugguu, the Omniplasm") == 1, "the one that was chosen stayed");
    }

    /** Casts one spell of a board and returns the first question that offers a card of the library, answered with the first `take` cards. */
    private static JsonObject search(List<String> board, String spell, List<String> wanted, Bot[] seat) throws Exception {
        JsonObject[] asked = { null };
        boolean[] cast = { false };
        seat[0] = new Bot(d -> {
            if (is(d, "confirm")) return pick(d, opt(d, "Yes") >= 0 ? opt(d, "Yes") : 0);
            if ((is(d, "choose") || is(d, "select")) && opt(d, "Craw Wurm") >= 0 && asked[0] == null) {
                asked[0] = d;
                return pick(d, wanted.stream().mapToInt(w -> opt(d, w)).toArray());
            }
            if (is(d, "priority") && !cast[0]) { cast[0] = true; return pick(d, opt(d, "Cast " + spell)); }
            return is(d, "priority") && stackEmpty(d) || asked[0] != null && !is(d, "priority") ? concede() : null;
        });
        BoardsQaTests.play(board, 60, new BoardsQaTests.S("You", seat[0]), new BoardsQaTests.S("Opponent", null));
        check(asked[0] != null, spell + ": the search asked");
        System.out.println("  " + spell + ": " + asked[0].get("kind") + " " + asked[0].get("min") + "-" + asked[0].get("max") + " allOrNothing=" + asked[0].get("allOrNothing")
                + " " + ScriptPolicy.str(asked[0], "prompt").replace("\n", " / "));
        return asked[0];
    }

    static void clansAllThree() throws Exception {
        Bot[] me = { null };
        List<String> board = BoardsQaTests.scenarioFile("table-signal-clans.state");
        JsonObject d = search(board, "Signal the Clans", List.of("Grizzly Bears", "Hill Giant", "Craw Wurm"), me);
        JsonObject need = d.has("allOrNothing") ? d.getAsJsonObject("allOrNothing") : new JsonObject();
        check(need.has("need") && need.get("need").getAsInt() == 3 && need.has("differentNames"), "Signal the Clans: fewer than three different names get nothing: " + need);
        check(ScriptPolicy.str(d, "prompt").endsWith("Select 3 cards from your library"), "and the question itself doesn't say \"up to 3\" or \"0 to 3\"");
        int hand = player(me[0].lastState, "You").getAsJsonArray("hand").size();
        check(hand == 2, "with three names one card came to the hand beside Gifts Ungiven, hand " + hand);

        d = search(board, "Gifts Ungiven", List.of("Grizzly Bears"), me);
        check(!d.has("allOrNothing"), "Gifts Ungiven may find fewer: nothing is said");

        List<String> demon = BigNumberTests.board("p0life=20", "p0hand=Burning-Rune Demon", "p0battlefield=" + BoardsQaTests.many("Swamp", 6), "p1life=20", "p1battlefield=",
                "p0library=Craw Wurm;Grizzly Bears;Hill Giant;Forest;Forest");
        d = search(demon, "Burning-Rune Demon", List.of("Craw Wurm"), me);
        check(d.has("allOrNothing") && d.getAsJsonObject("allOrNothing").get("need").getAsInt() == 2 && d.getAsJsonObject("allOrNothing").has("oneByOne"), "Burning-Rune Demon: exactly two, asked one after another: " + d.get("allOrNothing"));
    }
}
