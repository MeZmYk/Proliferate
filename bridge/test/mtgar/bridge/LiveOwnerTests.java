// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.LiveTests.check;
import static mtgar.bridge.LiveTests.game;
import static mtgar.bridge.LiveTests.isDecision;
import static mtgar.bridge.LiveTests.policy;

import com.google.gson.JsonObject;

/**
 * R15 live-owner: regressions found playing the owner's own deck (firesong-v6b) through the real table.
 */
final class LiveOwnerTests {
    private LiveOwnerTests() {}

    /**
     * Velomachus Lorehold casts Lorehold Command from the top of the library. Forge asks for the modes while the card is
     * still in the library; the questions used to carry "(hidden)" as their card and "(hidden card): ..." on every mode.
     */
    static void castFromLibraryShowsCard() throws Exception {
        ScriptPolicy you = EngineQaTests.smart(null,
                "{'kind':'attack','pick':['Velomachus Lorehold']}",
                "{'kind':'select','pick':'Lorehold Command'}",
                "{'kind':'choose','pick':'Spirit token'}", "{'kind':'choose','pick':'deals 3 damage'}",
                "{'kind':'target','pick':'Opponent'}", "{'kind':'target','pick':'You'}",
                "{'concede':true,'if':{'turn':3}}");
        game("liveowner-velomachus.state", you, policy("{'concede':true,'if':{'turn':4}}"));
        int modes = 0;
        for (JsonObject d : EngineQaTests.questions(you)) {
            if (isDecision(d, "payMana")) continue;
            System.out.println("  Q " + EngineQaTests.brief(d) + " source=" + (d.has("source") ? ScriptPolicy.str(d.getAsJsonObject("source"), "name") : "-"));
            if (!isDecision(d, "choose")) continue;
            modes++;
            String src = d.has("source") ? ScriptPolicy.str(d.getAsJsonObject("source"), "name") : "";
            check("Lorehold Command".equals(src), "the mode question shows the card being cast: " + src);
            for (var e : d.getAsJsonArray("options")) {
                String label = ScriptPolicy.str(e.getAsJsonObject(), "label");
                check(!label.contains("(hidden"), "mode labels name the card: " + label);
            }
        }
        check(modes >= 1, "Lorehold Command's modes were asked (" + modes + ")");
        JsonObject fin = EngineQaTests.lastState(you);
        int opp = LiveTests.life(fin, "Opponent"), me = LiveTests.life(fin, "You");
        System.out.println("  Opponent life=" + opp + " You life=" + me + " left=" + you.intentsLeft());
        check(opp == 20 - 3 - 5, "Lorehold Command (3) and Velomachus (5) hit the opponent: " + opp);
        check(me == 23, "You gained 3 (Lorehold Command): " + me);
    }
}
