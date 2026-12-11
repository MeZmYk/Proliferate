// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Round 8: tokens are shown as tokens, and opponent pacing settings. Run on its own (not part of the 27 LiveTests):
 *
 *   java -cp bridge/build;forge.jar mtgar.bridge.TokenLookTests <bridge dir>     (from engine/forge/forge-run)
 *
 * 1. Lorehold Command (firesong-v6b) makes Forge's real 3/2 red and white Spirit token. Its state JSON must carry
 *    tokenSet/tokenNumber/imageKey and never set/collectorNumber: Forge files the token under STX #6, and "STX #6" as a
 *    card printing is Wandering Archaic, the real card the owner saw instead of his Spirit.
 * 2. Card lookup never turns a token name into a real card by "typo" ("Goblin Token" used to give "Goblin-town").
 * 3. SmartStops "oppPace" parsing and the End turn / Resolve all rules for presentation pauses.
 * 4. Round 9 presentation times (Normal pace) and the per-turn cap.
 */
public class TokenLookTests {
    static int failures = 0;

    public static void main(String[] args) throws Exception {
        LiveTests.bridge = Path.of(args.length > 0 ? args[0] : "../../../bridge");
        LiveGame.initForge();
        LiveTests.currentTest = "tokenLook";
        spiritToken();
        lookupNeverTypoTokens();
        paceSettings();
        paceTimes();
        System.out.println(failures == 0 ? "TOKEN/PACE TESTS PASSED" : failures + " TOKEN/PACE CHECK(S) FAILED");
        System.exit(failures == 0 ? 0 : 1);
    }

    static void spiritToken() throws Exception {
        ScriptPolicy you = LiveTests.policy(
                "{'kind':'priority','if':{'stack':'empty','phase':'MAIN1'},'pick':'Cast Lorehold Command'}",
                "{'kind':'payMana','pick':'Auto'}",
                "{'concede':true,'if':{'phase':'MAIN2'}}");
        List<String> state = List.of(
                "turn=1", "activeplayer=p0", "activephase=MAIN1",
                "p0life=20", "p0hand=Lorehold Command",
                "p0battlefield=Plains;Plains;Plains;Mountain;Mountain",
                "p0library=Plains;Plains;Plains;Plains;Plains;Plains;Plains;Plains",
                "p1life=20", "p1hand=", "p1battlefield=Mountain",
                "p1library=Mountain;Mountain;Mountain;Mountain;Mountain;Mountain;Mountain;Mountain");
        List<LiveGame.Seat> seats = new ArrayList<>();
        seats.add(new LiveGame.Seat("You", "mono-green.dck", LiveTests.connect(you)));
        seats.add(new LiveGame.Seat("Opponent", "mono-red.dck", null));
        LiveGame.play(LiveTests.decksDir(), seats, 42, state);
        Thread.sleep(300);
        LiveTests.save(you, "seat1");

        JsonObject spirit = null;
        synchronized (you.received()) {
            for (JsonObject m : you.received()) {
                if (m.has("state") && LiveTests.playerIn(m, "You") != null) {
                    JsonObject c = LiveTests.cardIn(m, "You", "Spirit Token");
                    if (c != null) spirit = c;
                }
            }
        }
        check(spirit != null, "Lorehold Command made a Spirit Token");
        if (spirit == null) return;
        System.out.println("  spirit = " + spirit);
        check(spirit.has("token") && spirit.get("token").getAsBoolean(), "flagged as a token");
        check(spirit.get("power").getAsInt() == 3 && spirit.get("toughness").getAsInt() == 2, "the game object is a 3/2");
        check(spirit.getAsJsonArray("colors").toString().equals("[\"W\",\"R\"]"), "red and white");
        check(spirit.getAsJsonArray("subtypes").toString().contains("Spirit"), "a Spirit");
        check(spirit.has("text") && spirit.get("text").getAsString().isEmpty(), "engine rules text present and empty (vanilla)");
        check(!spirit.has("set") && !spirit.has("collectorNumber") && !spirit.has("art"), "no card printing (set/collectorNumber/art)");
        check("STX".equals(ScriptPolicy.str(spirit, "tokenSet")) && "6".equals(ScriptPolicy.str(spirit, "tokenNumber")), "tokenSet STX, tokenNumber 6");
        check(ScriptPolicy.str(spirit, "imageKey") != null && ScriptPolicy.str(spirit, "imageKey").startsWith("t:rw_3_2_spirit"), "imageKey t:rw_3_2_spirit...");
        check("3/2".equals(ScriptPolicy.str(spirit, "tokenPT")) && "".equals(ScriptPolicy.str(spirit, "tokenText")), "printed token PT 3/2, no text");
    }

    static void lookupNeverTypoTokens() {
        for (String n : List.of("Goblin Token", "Spirit Token", "Elemental Token", "Ape Token", "Treasure Token")) {
            JsonObject r = CardLookup.lookup(n);
            check(!r.get("found").getAsBoolean(), "lookup '" + n + "' finds no card (got " + (r.has("name") ? r.get("name") : "none") + ")");
        }
        JsonObject typo = CardLookup.lookup("Llanowar Elfs");
        check(typo.get("found").getAsBoolean() && "Llanowar Elves".equals(ScriptPolicy.str(typo, "name")), "ordinary typos still work");
    }

    static void paceSettings() {
        SmartStops s = new SmartStops();
        check(s.paceFactor() == 0, "smart stops off: no pacing");
        s.apply(JsonParser.parseString("{\"enabled\":true,\"aiPaceMs\":600}").getAsJsonObject(), null);
        check(s.paceFactor() == 1.0, "old client (aiPaceMs 600, no oppPace): Normal");
        s.apply(JsonParser.parseString("{\"aiPaceMs\":0}").getAsJsonObject(), null);
        check(s.paceFactor() == 0, "old client with aiPaceMs 0 ('None'): off");
        s.apply(JsonParser.parseString("{\"oppPace\":\"fast\"}").getAsJsonObject(), null);
        check(s.paceFactor() == 0.5, "Fast = 0.5 (Round 9)");
        s.apply(JsonParser.parseString("{\"oppPace\":\"relaxed\"}").getAsJsonObject(), null);
        check(s.paceFactor() == 1.6 && "relaxed".equals(ScriptPolicy.str(s.toJson(null), "oppPace")), "Relaxed = 1.6, echoed");
        s.apply(JsonParser.parseString("{\"oppPace\":\"bogus\"}").getAsJsonObject(), null);
        check(s.paceFactor() == 1.6, "unknown value keeps the pace");
        check(!s.passingEverything(null), "nothing skipped by default");
        s.apply(JsonParser.parseString("{\"resolveAll\":true}").getAsJsonObject(), null);
        check(s.passingEverything(null), "Resolve all skips the pauses");
    }

    /** Round 9 (owner: "going from attacking to casting a spell to targeting... let my brain process it"). */
    static void paceTimes() {
        check(Decider.PACE_LAND == 700, "land 700 ms");
        check(Decider.castPauseMs(false, true, false) == 1800, "spell without targets 1800");
        check(Decider.castPauseMs(false, true, true) == 1500, "creature spell without targets 1500");
        check(Decider.castPauseMs(true, true, true) == 2800 && Decider.castPauseMs(true, false, false) == 2800, "with targets 2800");
        check(Decider.castPauseMs(false, false, false) == 1500, "activated ability without targets 1500");
        check(Decider.PACE_TRIGGER == 1300 && Decider.PACE_RESOLVE == 1000 && Decider.PACE_RESOLVE_SHOWN == 600, "trigger 1300, resolution 1000 (600 after a targeted one: R19 pause)");
        check(Decider.attackPauseMs(1) == 3000 && Decider.attackPauseMs(2) == 3350 && Decider.attackPauseMs(4) == 4050, "attackers 3000 + 350 each past the first");
        check(Decider.attackPauseMs(10) == 5000, "attackers at most 5000");
        check(Decider.PACE_BLOCK == 2500 && Decider.PACE_DAMAGE == 1800 && Decider.PACE_BEAT == 400, "blockers 2500, combat damage 1800, beat 400");
        check(Decider.turnCapMs(1.0) == 40000 && Decider.turnCapMs(0.5) == 20000 && Decider.turnCapMs(1.6) == 64000, "cap 40 s per turn x pace");
        check(Decider.turnCapMs(Decider.SPECTATOR_FACTOR) == 12000, "watching: 12 s cap");
    }

    static void check(boolean ok, String what) {
        System.out.println((ok ? "  ok   " : "  FAIL ") + what);
        if (!ok) failures++;
    }
}
