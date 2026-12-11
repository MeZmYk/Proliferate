// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.BoardsQaTests.is;
import static mtgar.bridge.BoardsQaTests.opt;
import static mtgar.bridge.BoardsQaTests.orderFirst;
import static mtgar.bridge.BoardsQaTests.phase;
import static mtgar.bridge.BoardsQaTests.pick;
import static mtgar.bridge.BoardsQaTests.player;
import static mtgar.bridge.BoardsQaTests.stackEmpty;
import static mtgar.bridge.LiveTests.check;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * R17 choices (owner, Deflecting Palm): "choose a source" is picked on the table (the decision says it is a source choice
 * and ranks the likely sources: the creature attacking you first), and the order of two replacement effects (Palm's
 * prevention vs Fiendish Duo's doubling) gives the numbers rule 616.1 says: the affected player (You) chooses which applies
 * first. Hill Giant (3) attacks You: Palm alone -> Opponent takes 3. With the Opponent's Fiendish Duo (damage to You is
 * doubled): prevention first -> 3 is prevented, Palm deals 3; doubling first -> 6 is prevented, Palm deals 6. You stay at 20.
 */
final class ChoicesTests {
    private ChoicesTests() {}

    /** What one Palm game saw. */
    static final class Run {
        JsonObject sourceQ, orderQ;
        int youLife = -1, oppLife = -1;
        boolean cast;
    }

    /** Hill Giant attacks; You cast Deflecting Palm choosing it; first = the order answer ("Deflecting" or "Fiendish"). */
    static Run palm(String scenario, String first) throws Exception {
        List<String> sc = BoardsQaTests.scenarioFile(scenario);
        Run run = new Run();
        BoardsQaTests.Bot you = new BoardsQaTests.Bot(d -> {
            if (!run.cast && is(d, "priority") && stackEmpty(d) && opt(d, "Cast Deflecting Palm") >= 0) { run.cast = true; return pick(d, opt(d, "Cast Deflecting Palm")); }
            if (is(d, "choose") && BoardsQaTests.sourceName(d).equals("Deflecting Palm") && opt(d, "Hill Giant") >= 0) { run.sourceQ = d; return pick(d, opt(d, "Hill Giant")); }
            if (is(d, "order") && opt(d, "Fiendish") >= 0 && opt(d, "Deflecting") >= 0) { run.orderQ = d; return first.equals("AUTO") ? autoAnswer(d) : orderFirst(d, first); }
            if (run.cast && is(d, "priority") && stackEmpty(d) && (phase(d).equals("MAIN2") || phase(d).equals("END_OF_TURN"))) return BoardsQaTests.concede();
            return null;
        });
        you.keep = d -> true;
        BoardsQaTests.play(sc, 120, new BoardsQaTests.S("You", you), new BoardsQaTests.S("Opponent", null));
        JsonObject st = you.lastState;
        if (st != null) { run.youLife = player(st, "You").get("life").getAsInt(); run.oppLife = player(st, "Opponent").get("life").getAsInt(); }
        System.out.println("  cast=" + run.cast + " you=" + run.youLife + " opponent=" + run.oppLife);
        if (run.sourceQ != null) System.out.println("  source question: " + brief(run.sourceQ));
        if (run.orderQ != null) System.out.println("  order question: " + brief(run.orderQ));
        String dump = System.getenv("R17_DUMP");   // a folder: the two questions as table fixtures (standalone.html?fixture=)
        if (dump != null) {
            String tag = scenario.replace(".state", "") + "-" + first.toLowerCase();
            for (JsonObject q : new JsonObject[] { run.sourceQ, run.orderQ }) {
                if (q == null) continue;
                com.google.gson.JsonArray arr = new com.google.gson.JsonArray();
                arr.add(q);
                java.nio.file.Files.writeString(java.nio.file.Path.of(dump, tag + "-" + ScriptPolicy.str(q, "kind") + ".json"), arr.toString());
            }
        }
        return run;
    }

    /** The table's Auto button: the decision's "autoOrder" as the answer. */
    static JsonObject autoAnswer(JsonObject d) {
        com.google.gson.JsonArray a = d.getAsJsonArray("autoOrder");
        int[] ids = new int[a == null ? 0 : a.size()];
        for (int i = 0; i < ids.length; i++) ids[i] = a.get(i).getAsInt();
        return pick(d, ids);
    }

    /** The labels of the options in an "autoOrder", first = applies first. */
    static List<String> autoLabels(JsonObject d) {
        List<String> out = new ArrayList<>();
        if (d == null || !d.has("autoOrder")) return out;
        for (JsonElement e : d.getAsJsonArray("autoOrder")) {
            for (JsonElement o : d.getAsJsonArray("options")) if (o.getAsJsonObject().get("id").getAsInt() == e.getAsInt()) out.add(ScriptPolicy.str(o.getAsJsonObject(), "label"));
        }
        return out;
    }

    /**
     * Auto (coordinator): the same order every run, and the better one for You: Fiendish Duo's doubling before Palm's
     * prevention, because Palm deals the prevented damage back (Opponent 14, not 17). Two runs, same order both times.
     */
    static void palmDuoAuto() throws Exception {
        Run a = palm("r17-palm-duo.state", "AUTO");
        Run b = palm("r17-palm-duo.state", "AUTO");
        List<String> la = autoLabels(a.orderQ), lb = autoLabels(b.orderQ);
        System.out.println("  auto 1: " + la + " | auto 2: " + lb);
        check(la.size() == 2 && la.equals(lb), "Auto gives the same order in both runs: " + la + " / " + lb);
        check(!la.isEmpty() && la.get(0).startsWith("Fiendish Duo"), "Auto applies the doubling first (more is dealt back): " + la);
        check(a.oppLife == 14 && b.oppLife == 14, "Auto: Palm deals the doubled 6 both times (Opponent 14): " + a.oppLife + " / " + b.oppLife);
        check(a.youLife == 20 && b.youLife == 20, "You took no damage: " + a.youLife + " / " + b.youLife);
    }

    static String brief(JsonObject d) {
        JsonObject b = d.deepCopy();
        b.remove("state");
        for (JsonElement e : b.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (o.has("card")) { JsonObject c = o.getAsJsonObject("card"); JsonObject s = new JsonObject(); s.add("id", c.get("id")); s.add("name", c.get("name")); o.add("card", s); }
        }
        if (b.has("source")) b.add("source", b.getAsJsonObject("source").get("name"));
        return b.toString();
    }

    /** Ids of the options whose card is named name. */
    static List<JsonObject> optionsNamed(JsonObject d, String name) {
        List<JsonObject> out = new ArrayList<>();
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (o.has("card") && name.equals(ScriptPolicy.str(o.getAsJsonObject("card"), "name"))) out.add(o);
        }
        return out;
    }

    /** Palm alone: the source question is a ranked board pick with the attacker first; 3 prevented, Palm deals 3. */
    static void palmAlone() throws Exception {
        Run r = palm("r17-palm.state", "Deflecting");
        check(r.cast, "Deflecting Palm was cast during the Opponent's attack");
        check(r.sourceQ != null, "the source question was asked");
        if (r.sourceQ != null) {
            check(r.sourceQ.has("sourceChoice") && r.sourceQ.get("sourceChoice").getAsBoolean(), "the decision says it is a source choice");
            List<JsonObject> giant = optionsNamed(r.sourceQ, "Hill Giant");
            check(giant.size() == 1 && giant.get(0).has("rank") && giant.get(0).get("rank").getAsInt() == 0, "Hill Giant is a rank-0 (likely) source: " + giant);
            check(giant.size() == 1 && ScriptPolicy.str(giant.get(0), "likely").contains("attacking you"), "Hill Giant says it is attacking you: " + giant);
            List<JsonObject> land = optionsNamed(r.sourceQ, "Plains");
            check(!land.isEmpty() && land.get(0).get("rank").getAsInt() > giant.get(0).get("rank").getAsInt(), "lands stay choosable but rank below the attacker: " + land);
            check(ScriptPolicy.str(r.sourceQ, "abilityText").contains("prevent that damage"), "the decision says what Palm does: " + r.sourceQ.get("abilityText"));
        }
        check(r.youLife == 20, "You took no damage: " + r.youLife);
        check(r.oppLife == 17, "Palm dealt the prevented 3 to the Opponent: " + r.oppLife);
    }

    /** With Fiendish Duo, prevention applied first: 3 prevented, Palm deals 3. */
    static void palmDuoPreventFirst() throws Exception {
        Run r = palm("r17-palm-duo.state", "Deflecting");
        duoChecks(r);
        check(r.oppLife == 17, "prevention first: Palm deals the undoubled 3 (Opponent 17): " + r.oppLife);
    }

    /** With Fiendish Duo, doubling applied first: 6 prevented, Palm deals 6. */
    static void palmDuoDoubleFirst() throws Exception {
        Run r = palm("r17-palm-duo.state", "Fiendish");
        duoChecks(r);
        check(r.oppLife == 14, "doubling first: Palm deals the doubled 6 (Opponent 14): " + r.oppLife);
    }

    static void duoChecks(Run r) {
        check(r.cast && r.sourceQ != null, "Palm cast, the source chosen");
        check(r.orderQ != null, "the order of the two replacement effects was asked");
        if (r.orderQ != null) {
            boolean cards = true, effects = true;
            for (JsonElement e : r.orderQ.getAsJsonArray("options")) {
                JsonObject o = e.getAsJsonObject();
                if (o.has("button")) continue;
                cards &= o.has("card");
                effects &= !ScriptPolicy.str(o, "effect").isEmpty();
            }
            check(cards, "each replacement effect names its card (Palm, not its effect object): " + brief(r.orderQ));
            check(effects, "each replacement effect has a plain effect text: " + brief(r.orderQ));
            check(!optionsNamed(r.orderQ, "Deflecting Palm").isEmpty() && !optionsNamed(r.orderQ, "Fiendish Duo").isEmpty(), "thumbnails are Deflecting Palm and Fiendish Duo");
        }
        check(r.youLife == 20, "You took no damage: " + r.youLife);
    }
}
