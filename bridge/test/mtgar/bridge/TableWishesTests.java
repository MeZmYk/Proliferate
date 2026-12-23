// mtg-ar bridge tests. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.BoardsQaTests.Bot;
import static mtgar.bridge.BoardsQaTests.concede;
import static mtgar.bridge.BoardsQaTests.is;
import static mtgar.bridge.BoardsQaTests.opt;
import static mtgar.bridge.BoardsQaTests.pick;
import static mtgar.bridge.BoardsQaTests.stackEmpty;
import static mtgar.bridge.LiveTests.check;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;

/**
 * Players' reports about clarity on the table: what the server says (the page's part is in web/tokenmark.check.mjs). Registered in LiveTests.
 *   legendWhichToken   fb-0191: the legend rule's question says which one you keep, and marks the token copy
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
}
