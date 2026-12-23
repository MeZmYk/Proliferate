// mtg-ar bridge tests. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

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
 * fb-0193, your commander goes back to the command zone. Registered in LiveTests.
 *   kiloTakenBack   a cancelled, half-paid or undone cast of your commander costs no tax and nothing you paid
 *   kiloWhy         the question about your commander's move says what countered, exiled or killed it
 */
final class CommanderHomeTests {
    private CommanderHomeTests() {}

    /** Your side as you see it: commander box, mana pool, lands and artifacts with what is tapped, command zone. */
    private static String side(JsonObject d) {
        JsonObject p = player(d.getAsJsonObject("state"), "You");
        List<String> bf = new ArrayList<>();
        for (JsonElement e : p.getAsJsonArray("battlefield")) bf.add(ScriptPolicy.str(e.getAsJsonObject(), "name") + (e.getAsJsonObject().has("tapped") && e.getAsJsonObject().get("tapped").getAsBoolean() ? " tapped" : ""));
        java.util.Collections.sort(bf);
        return p.get("commanders") + " " + bf + " pool " + p.get("manaPool") + " command " + p.getAsJsonArray("command").size() + " life " + p.get("life");
    }

    private static List<String> kilo(String lands, String theirs) {
        return HuntStopsTests.board(2, "p0life=38", "p1life=40", "p0command=Kilo, Apogee Mind|IsCommander", "p1command=Mister Fantastic|IsCommander", "p0battlefield=" + lands,
                "p1hand=" + theirs, "p1battlefield=Island;Island;Swamp;Swamp;Mountain;Mountain;Plains");
    }

    /**
     * fb-0193: a cast of your commander that is cancelled at once, cancelled half paid, or undone gives everything back: it is in the
     * command zone, cast 0 times, no tax, and what was tapped or sacrificed for it is there again. Then it can be cast for its own price.
     */
    static void kiloTakenBack() throws Exception {
        String basic = "Island;Mountain;Plains;Sol Ring", signet = "Island;Mountain;Wastes;Azorius Signet", petal = "Island;Mountain;Lotus Petal";
        List<String> bad = new ArrayList<>();
        for (String[] w : new String[][] { {basic, "cancel"}, {signet, "cancel"}, {petal, "cancel"}, {basic, "half", "Mountain"}, {signet, "half", "Azorius Signet"}, {signet, "half", "Azorius Signet", "Wastes"}, {petal, "half", "Lotus Petal"},
                {basic, "undo"}, {signet, "undo"}, {petal + ";Forest", "undo"} }) {   // (Petal: a Forest more, for with nothing left to tap Hold has nothing to stop for)
            String[] at = { null, null, null };   // your side before the cast, after it was taken back, at the end
            boolean[] did = { false, false };   // cast, taken back
            int[] paid = { 0 };   // sources tapped before Cancel
            HuntStopsTests.Seat you = new HuntStopsTests.Seat("{'autoEndTurn':true}", d -> {
                if (is(d, "payMana") && !did[1] && !w[1].equals("undo")) {
                    // (Cancel at the Signet's own {1} only drops the Signet: Cancel again at Kilo's payment)
                    int step = 2 + paid[0];
                    if (step < w.length) { paid[0]++; if (opt(d, w[step]) < 0) bad.add(w[step] + " not offered"); else return pick(d, opt(d, w[step])); }
                    return pick(d, opt(d, "Cancel"));
                }
                if (!is(d, "priority")) return null;
                if (!did[0]) {
                    did[0] = true;
                    at[0] = side(d);
                    JsonObject r = pick(d, opt(d, "Cast Kilo"));
                    if (w[1].equals("undo")) r.add("smartStops", BoardsQaTests.j("{'enabled':true,'oppPace':'off','hold':true}"));
                    return r;
                }
                if (w[1].equals("undo") && !did[1]) {
                    did[1] = true;
                    if (!d.has("undo")) { bad.add("no undo offered at " + ScriptPolicy.str(d, "stop")); return null; }
                    JsonObject r = BoardsQaTests.j("{'undo':true}");
                    r.addProperty("seq", d.get("seq").getAsInt());
                    return r;
                }
                did[1] = true;
                if (at[1] == null) { at[1] = side(d); return opt(d, "Cast Kilo") < 0 ? concede() : pick(d, opt(d, "Cast Kilo")); }
                at[2] = side(d);
                return concede();
            });
            HuntStopsTests.go(kilo(w[0], ""), null, forge.game.GameType.Commander, 2, you, HuntStopsTests.bot());
            if (at[2] == null) at[2] = side(BoardsQaTests.j("{'state':" + you.lastState.toString().replace("'", "") + "}"));
            System.out.println("  " + String.join(" / ", w) + "\n    before " + at[0] + "\n    after  " + at[1] + "\n    end    " + at[2]);
            if (at[0] == null || !at[0].equals(at[1])) bad.add(String.join(" / ", w) + ": before " + at[0] + ", after " + at[1]);
            if (!at[0].contains("\"timesCast\":0") || !at[2].contains("\"timesCast\":1") || !at[2].contains("Kilo, Apogee Mind")) bad.add(String.join(" / ", w) + ": at the end " + at[2]);
        }
        check(bad.isEmpty(), "taking the cast back gives back the cast count and what was paid: " + bad);
    }

    /** fb-0193: the question that sends your commander home says what happened to it (the page tells you when its setting answers), and the tax is there. */
    static void kiloWhy() throws Exception {
        List<String> bad = new ArrayList<>();
        for (String[] w : new String[][] { {"Counterspell", "was countered by Counterspell"}, {"Swords to Plowshares", "was exiled by Swords to Plowshares"}, {"Murder", "died to Murder"},
                {"Diabolic Edict", "died to Diabolic Edict"}, {"Lightning Strike", "died"} }) {
            boolean counter = w[0].equals("Counterspell");
            boolean[] cast = { false };
            JsonObject[] asked = { null };
            HuntStopsTests.Seat you = new HuntStopsTests.Seat("{'autoEndTurn':true}", d -> {
                if (d.has("commanderMove")) { asked[0] = d; return pick(d, opt(d, "Yes")); }
                if (asked[0] != null || BoardsQaTests.turn(d) > 2) return concede();
                if (is(d, "priority") && !cast[0]) { cast[0] = true; return pick(d, opt(d, "Cast Kilo")); }
                return null;
            });
            BoardsQaTests.Bot opp = new BoardsQaTests.Bot(d -> {
                if (is(d, "priority") && cast[0] && counter != stackEmpty(d) && opt(d, "Cast " + w[0]) >= 0) return pick(d, opt(d, "Cast " + w[0]));
                if (is(d, "target")) return pick(d, opt(d, w[0].equals("Diabolic Edict") ? "You" : "Kilo"));
                return null;
            });
            HuntStopsTests.go(kilo("Island;Mountain;Plains;Sol Ring", w[0]), null, forge.game.GameType.Commander, 3, you, opp);
            if (asked[0] == null) { bad.add(w[0] + ": never asked"); continue; }
            System.out.println("  " + w[0] + ": why=" + asked[0].get("why") + " | " + ScriptPolicy.str(asked[0], "prompt") + " | " + player(asked[0].getAsJsonObject("state"), "You").get("commanders"));
            if (!w[1].equals(ScriptPolicy.str(asked[0], "why"))) bad.add(w[0] + ": " + asked[0].get("why"));
            if (!player(asked[0].getAsJsonObject("state"), "You").get("commanders").toString().contains("\"tax\":2")) bad.add(w[0] + ": no tax in the box");
        }
        check(bad.isEmpty(), "why your commander left is said: " + bad);
    }
}
