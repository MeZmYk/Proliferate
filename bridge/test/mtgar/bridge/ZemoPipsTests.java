// mtg-ar bridge tests. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import com.google.gson.JsonObject;

/**
 * 0.3.3 (a player's report on Baron Helmut Zemo's Boast: "it counts cards and not pips"). Forge's own cost code
 * (engine/patches/forge-gui/.../HumanCostDecision.java) said "Select one or more to exile", never how many black mana
 * symbols each card has, and a choice with too few failed without a word. Registered in LiveTests.
 *   zemoBoastPips   scenario zemo-boast-pips.state: the prompt names the goal and each card's black symbols; Obliterator
 *                   alone (4) is refused with a message saying 4 of 15; all seven cards (15) pay, and the player casts
 *                   three free copies
 */
final class ZemoPipsTests {
    private ZemoPipsTests() {}

    static void zemoBoastPips() throws Exception {
        MechanicsQaTests.Recorder you = MechanicsQaTests.rec("{'kind':'priority','pick':'Boast'}",
                "{'kind':'select','pick':['Phyrexian Obliterator']}",
                "{'kind':'priority','pick':'Boast'}",
                "{'kind':'select','pick':['Phyrexian Obliterator','Necropotence','Gray Merchant of Asphodel','Hymn to Tourach','Specter','Dark Ritual','Duress']}");
        MechanicsQaTests.Recorder opp = MechanicsQaTests.rec();
        JsonObject end = MechanicsQaTests.play("zemo-boast-pips.state", false, null, null, you, opp, 60);
        String prompt = null;
        for (JsonObject[] a : you.answered) {
            String p = ScriptPolicy.str(a[0], "prompt");
            if ("select".equals(ScriptPolicy.str(a[0], "kind")) && p.contains("mana symbols in total")) { prompt = p; break; }
        }
        LiveTests.check(prompt != null, "the exile choice names the goal: " + prompt);
        LiveTests.check(prompt.contains("15 or more black mana symbols") && prompt.contains("Phyrexian Obliterator 4")
                && prompt.contains("Necropotence 3") && prompt.contains("Duress 1"), "and each card's black symbols: " + prompt);
        boolean told = false;
        for (JsonObject m : you.received())
            if ("message".equals(ScriptPolicy.str(m, "type")) && ScriptPolicy.str(m, "text").contains("Those cards have 4 black mana symbols") && ScriptPolicy.str(m, "text").contains("needs 15")) told = true;
        LiveTests.check(told, "Obliterator alone (4 symbols) is refused, and the player is told 4 of 15");
        String cast = end.has("cast") && end.getAsJsonObject("cast").has("You") ? end.getAsJsonObject("cast").get("You").toString() : "";
        LiveTests.check(cast.contains("Phyrexian Obliterator") && cast.contains("Necropotence") && cast.contains("Gray Merchant of Asphodel"),
                "all seven cards (15 symbols) pay, and three free copies are cast: " + cast);
    }
}
