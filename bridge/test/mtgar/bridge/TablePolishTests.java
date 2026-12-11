// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.LiveTests.check;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * R15 table-polish (docs/QA-R14/review-table-polish.md): server sides of the game-table leftovers.
 */
final class TablePolishTests {
    private TablePolishTests() {}

    /**
     * boards-c C-8: during the Mindslaver turn the controlling player's state carries the controlled player's hand (real
     * names, "handControlled"), only during that turn; its spells are offered from "Opponent's hand" (playFrom), so the
     * table's "Playable now" tray can show them.
     */
    static void mindslaverHand() throws Exception {
        // (no turn numbers: who wins the coin toss depends on the tests run before; the controlled turn is turn 2 or 3)
        MechanicsQaTests.Recorder you = MechanicsQaTests.rec(
                "{'kind':'priority','if':{'stack':'empty'},'pick':'Mindslaver'}", "{'kind':'target','pick':'Opponent'}",
                "{'kind':'priority','if':{'phase':'MAIN1','stack':'empty'},'pick':'Cast Lightning Bolt'}", "{'kind':'target','pick':'Opponent'}",
                "{'concede':true,'if':{'turn':4}}");
        MechanicsQaTests.Recorder opp = MechanicsQaTests.rec("{'concede':true,'if':{'turn':6}}");
        MechanicsQaTests.play("mech-mindslaver.state", false, null, null, you, opp, 120);
        boolean sawHand = false, sawBolt = false, offeredFromHand = false, leaked = false;
        java.util.List<JsonObject> seen;
        synchronized (you.received()) { seen = new java.util.ArrayList<>(you.received()); }
        for (JsonObject d : seen) {
            if (!d.has("state") || !d.get("state").isJsonObject()) continue;
            JsonObject st = d.getAsJsonObject("state");
            int turn = st.has("turn") && !st.get("turn").isJsonNull() ? st.get("turn").getAsInt() : 0;
            JsonObject o = LiveTests.playerIn(d, "Opponent");
            if (o != null && o.has("hand")) {
                if ("Opponent".equals(ScriptPolicy.str(st, "activePlayer")) && turn <= 3) {
                    sawHand = true;
                    check(o.has("handControlled") && o.get("handControlled").getAsBoolean(), "the controlled hand is marked handControlled");
                    for (JsonElement e : o.getAsJsonArray("hand")) {
                        String n = ScriptPolicy.str(e.getAsJsonObject(), "name");
                        check(!"(hidden)".equals(n), "the controller sees the controlled hand's cards: " + n);
                        if ("Lightning Bolt".equals(n)) sawBolt = true;
                    }
                } else leaked = true;
            }
            if ("Opponent".equals(ScriptPolicy.str(st, "activePlayer")) && "decision".equals(ScriptPolicy.str(d, "type")) && "priority".equals(ScriptPolicy.str(d, "kind"))) {
                for (JsonElement e : d.getAsJsonArray("options")) {
                    JsonObject op = e.getAsJsonObject();
                    if (ScriptPolicy.str(op, "label").startsWith("Cast Lightning Bolt") && op.has("playFrom")
                            && op.getAsJsonObject("playFrom").has("controlled")) offeredFromHand = true;
                }
            }
        }
        check(sawHand, "during the controlled turn You's state has the Opponent's hand");
        check(sawBolt, "Lightning Bolt is seen in the Opponent's hand during that turn");
        check(!leaked, "outside the controlled turn the Opponent's hand is never in You's state");
        check(offeredFromHand, "the Opponent's Lightning Bolt is offered with playFrom {zone: Hand, controlled}");
        java.util.List<JsonObject> theirs;
        synchronized (opp.received()) { theirs = new java.util.ArrayList<>(opp.received()); }
        for (JsonObject d : theirs) {
            if (!d.has("state") || !d.get("state").isJsonObject()) continue;
            JsonObject y = LiveTests.playerIn(d, "You");
            check(y == null || !y.has("hand"), "the Opponent never sees You's hand");
        }
        check(LiveTests.life(MechanicsQaTests.last(you), "Opponent") == 17, "the Opponent's own Bolt hit it (17): " + LiveTests.life(MechanicsQaTests.last(you), "Opponent"));
    }

    /**
     * LO-16: the X estimate counts cost reducers. Ruby Medallion + 4 Mountains: Fireball ({X}{R}) can be cast with X = 4
     * ({4}{R} minus {1}); "affordableMax" said 3. Then X = 4 really is paid: the Opponent takes 4.
     */
    static void xEstimateWithReducer() throws Exception {
        MechanicsQaTests.Recorder you = MechanicsQaTests.rec(
                "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Fireball'}", "{'kind':'number','number':4}",
                "{'kind':'target','pick':'Opponent'}", "{'concede':true,'if':{'turn':3}}");   // (no turn: the coin toss varies)
        MechanicsQaTests.play("tp-xreducer.state", false, null, null, you, null, 120);   // the Opponent is Forge's AI (LO-13 below)
        Integer est = null;
        for (JsonObject d : MechanicsQaTests.qs(you)) if ("number".equals(ScriptPolicy.str(d, "kind")) && d.has("affordableMax")) est = d.get("affordableMax").getAsInt();
        check(est != null, "the X question carries affordableMax");
        check(est != null && est == 4, "Ruby Medallion counted: X up to 4 is affordable (was 3): " + est);
        check(LiveTests.life(MechanicsQaTests.last(you), "Opponent") == 16, "Fireball X=4 was paid and hit for 4: " + LiveTests.life(MechanicsQaTests.last(you), "Opponent"));
        // LO-13: after the Fireball resolved (the AI held priority over it), Undo's reason is never "Something random happened"
        boolean cast = false;
        String why = null;
        synchronized (you.received()) {
            for (JsonObject m : you.received()) {
                if (!"decision".equals(ScriptPolicy.str(m, "type"))) continue;
                if ("number".equals(ScriptPolicy.str(m, "kind"))) cast = true;
                if (cast && why == null && "priority".equals(ScriptPolicy.str(m, "kind")) && m.has("undo") && m.getAsJsonObject("undo").has("why")) why = ScriptPolicy.str(m.getAsJsonObject("undo"), "why");
            }
        }
        System.out.println("  undo after the Fireball resolved: " + why);
        check(why == null || !why.startsWith("Something random"), "Undo names the real reason, not randomness: " + why);
    }

    /**
     * live-practice: delve is ONE question (choose up to 7 graveyard cards to exile), not "how many" + one per card.
     * Treasure Cruise with one Island and seven cards in the graveyard: all seven exiled, {U} paid, three cards drawn.
     */
    static void delveOneQuestion() throws Exception {
        MechanicsQaTests.Recorder you = MechanicsQaTests.rec(
                "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Treasure Cruise'}",
                "{'kind':'choose','pick':['Opt','Ponder','Brainstorm','Shock','Island','Forest','Mountain']}",
                "{'concede':true,'if':{'turn':3}}");   // (no turn: the coin toss varies)
        MechanicsQaTests.Recorder opp = MechanicsQaTests.rec("{'concede':true,'if':{'turn':5}}");
        MechanicsQaTests.play("tp-delve.state", false, null, null, you, opp, 120);
        MechanicsQaTests.dump("You", you);
        int delveQs = 0;
        for (JsonObject d : MechanicsQaTests.qs(you)) {
            String p = ScriptPolicy.str(d, "prompt");
            if (p.contains("Delve") || p.contains("Exile which card")) {
                delveQs++;
                check(d.get("max").getAsInt() == 7 && d.get("min").getAsInt() == 0, "up to 7, none is fine: min " + d.get("min") + " max " + d.get("max"));
            }
        }
        check(delveQs == 1, "one delve question (was 1 + 7): " + delveQs);
        JsonObject fin = MechanicsQaTests.last(you);
        JsonObject me = LiveTests.playerIn(fin, "You");
        check(me.getAsJsonArray("exile").size() == 7, "seven cards exiled by delve: " + me.getAsJsonArray("exile").size());
        check(me.get("handSize").getAsInt() >= 3, "Treasure Cruise drew 3: hand " + me.get("handSize"));
    }

    /** sweep2 polish: an aftermath back half cast from the graveyard is offered as "Cast Dawn (...) from your graveyard". */
    static void aftermathLabel() throws Exception {
        MechanicsQaTests.Recorder you = MechanicsQaTests.rec("{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Dawn'}",
                "{'concede':true,'if':{'turn':3}}");
        MechanicsQaTests.play("tp-aftermath.state", false, null, null, you, null, 120);
        String label = null;
        synchronized (you.received()) {
            for (JsonObject m : you.received()) {
                if (!"decision".equals(ScriptPolicy.str(m, "type")) || !"priority".equals(ScriptPolicy.str(m, "kind"))) continue;
                for (JsonElement e : m.getAsJsonArray("options")) {
                    String l = ScriptPolicy.str(e.getAsJsonObject(), "label");
                    if (l.contains("Dawn") && label == null) label = l;
                }
            }
        }
        System.out.println("  aftermath option: " + label);
        check(label != null && label.startsWith("Cast Dawn (") && label.contains("from your graveyard") && !label.contains("Dusk"), "names the face: " + label);
        check(MechanicsQaTests.count(MechanicsQaTests.last(you), "You", "hand", "Grizzly Bears") == 1, "Dawn returned Grizzly Bears");
    }

    /** LO-13: the plain words for Forge's barrier reasons. */
    static void undoReasons() {
        check("An opponent has acted since".equals(UndoSupport.friendly("Another player had priority")), "another player's priority: " + UndoSupport.friendly("Another player had priority"));
        check(UndoSupport.friendly("randomness used (3 draws)").startsWith("Something random"), "a real random draw still says so");
    }
}
