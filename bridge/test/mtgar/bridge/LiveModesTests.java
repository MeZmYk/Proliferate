package mtgar.bridge;

import static mtgar.bridge.LiveTests.check;
import static mtgar.bridge.LiveTests.game;
import static mtgar.bridge.LiveTests.isDecision;
import static mtgar.bridge.LiveTests.policy;

import com.google.gson.JsonObject;

/** R15 live-modes: engine-side faults found while playing every game mode through the real table. */
final class LiveModesTests {
    private LiveModesTests() {}

    /**
     * Thrilling Discovery "you may discard two cards": Forge offers Cancel, so the select question goes out with min 1
     * (Cancel alone must be a valid reply) and the table let you press OK with ONE card, which Forge refused ("choose 2").
     * The question now carries pickMin 2; picking two cards discards them and draws three.
     */
    static void optionalDiscardTwo() throws Exception {
        ScriptPolicy you = EngineQaTests.smart(null,
                "{'kind':'priority','pick':'Cast Thrilling Discovery'}",
                "{'kind':'select','pick':['Island','Swamp']}",
                "{'concede':true,'if':{'turn':3}}");
        game("optional-discard-two.state", you, policy("{'concede':true,'if':{'turn':4}}"));
        JsonObject sel = null;
        for (JsonObject d : EngineQaTests.questions(you)) if (isDecision(d, "select") && ScriptPolicy.str(d, "prompt").contains("discard")) { sel = d; break; }
        check(sel != null, "the optional discard question was asked");
        System.out.println("  min=" + sel.get("min") + " max=" + sel.get("max") + " pickMin=" + sel.get("pickMin"));
        check(sel.has("pickMin") && sel.get("pickMin").getAsInt() == 2, "pickMin 2 (an OK needs two cards): " + sel.get("pickMin"));
        check(sel.get("min").getAsInt() == 1, "min stays 1 so that Cancel alone is a valid reply");
        JsonObject fin = EngineQaTests.lastState(you);
        int gy = PlayZoneTests.zoneCount(fin, "You", "graveyard", "Island") + PlayZoneTests.zoneCount(fin, "You", "graveyard", "Swamp");
        int wastes = PlayZoneTests.zoneCount(fin, "You", "hand", "Wastes");
        System.out.println("  discarded=" + gy + " drawn Wastes in hand=" + wastes + " life=" + LiveTests.life(fin, "You"));
        check(gy == 2, "Island and Swamp were discarded: " + gy);
        check(wastes >= 3, "three cards were drawn: " + wastes);
        check(LiveTests.life(fin, "You") == 22, "gained 2 life");
    }

    /**
     * Forge's "can't be cast" statics are checked only when a spell is played, so the priority list offered spells that
     * could not be cast and a click did nothing (live: an Oathbreaker's signature spell while the Oathbreaker was not on
     * the battlefield). Rule of Law: after Shock, Lightning Bolt must not be offered any more this turn.
     */
    static void cantBeCastNotOffered() throws Exception {
        ScriptPolicy you = EngineQaTests.smart(false,
                "{'kind':'priority','pick':'Cast Shock'}",
                "{'kind':'target','pick':'Opponent'}",
                "{'concede':true,'if':{'turn':3}}");
        game("cant-be-cast.state", you, policy("{'concede':true,'if':{'turn':4}}"));
        int before = 0, after = 0, offeredAfter = 0;
        synchronized (you.received()) {
            for (JsonObject m : you.received()) {
                if (!isDecision(m, "priority") || !m.has("state") || EngineQaTests.turn(m) != 1) continue;
                boolean shockGone = PlayZoneTests.zoneCount(m, "You", "graveyard", "Shock") == 1;
                boolean bolt = PlayZoneTests.option(m, "Cast Lightning Bolt") != null;
                if (!shockGone) { if (bolt) before++; }
                else { after++; if (bolt) offeredAfter++; }
            }
        }
        System.out.println("  Bolt offered before Shock: " + before + "; priorities after Shock: " + after + ", Bolt offered in " + offeredAfter);
        check(before > 0, "Lightning Bolt is offered before the first spell");
        check(after > 0, "there was a priority after Shock resolved");
        check(offeredAfter == 0, "Lightning Bolt is not offered once Rule of Law forbids it (" + offeredAfter + ")");
        check(LiveTests.life(EngineQaTests.lastState(you), "Opponent") == 18, "Shock dealt 2");
    }
}
