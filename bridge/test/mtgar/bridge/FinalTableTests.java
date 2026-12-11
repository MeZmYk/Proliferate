// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.LiveTests.check;
import static mtgar.bridge.LiveTests.game;
import static mtgar.bridge.LiveTests.isDecision;
import static mtgar.bridge.LiveTests.playerIn;
import static mtgar.bridge.LiveTests.policy;
import static mtgar.bridge.PlayZoneTests.option;
import static mtgar.bridge.PlayZoneTests.priorities;
import static mtgar.bridge.PlayZoneTests.smart;
import static mtgar.bridge.PlayZoneTests.stackEmpty;
import static mtgar.bridge.PlayZoneTests.turn;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * R15 final-table (acceptance F4, the owner's Jeska's Will complaint in another form): cards exiled "you may play them"
 * are always shown once (the priority in which they became playable is never passed without asking), named in the log,
 * and listed in the state's "mayPlay" (the "Playable now" tray) until the permission ends, castable right now or not.
 * Also (acceptance F3) every update carries the turn it happened in.
 */
final class FinalTableTests {
    private FinalTableTests() {}

    /** Names in the viewer's state.players[You].mayPlay of this message. */
    static List<String> mayPlay(JsonObject m) {
        List<String> out = new ArrayList<>();
        if (!m.has("state")) return out;
        JsonObject me = playerIn(m, "You");
        if (me == null || !me.has("mayPlay")) return out;
        for (JsonElement e : me.getAsJsonArray("mayPlay")) out.add(ScriptPolicy.str(e.getAsJsonObject().getAsJsonObject("card"), "name"));
        return out;
    }

    static JsonObject mayPlayEntry(JsonObject m, String name) {
        for (JsonElement e : playerIn(m, "You").getAsJsonArray("mayPlay"))
            if (name.equals(ScriptPolicy.str(e.getAsJsonObject().getAsJsonObject("card"), "name"))) return e.getAsJsonObject();
        return null;
    }

    /** Every log line this seat received, in order. */
    static List<String> logLines(ScriptPolicy p) {
        List<String> out = new ArrayList<>();
        synchronized (p.received()) {
            for (JsonObject m : p.received()) if (m.has("log") && m.get("log").isJsonArray()) for (JsonElement e : m.getAsJsonArray("log")) out.add(e.getAsString());
        }
        return out;
    }

    /** The first priority question of turn t, stack empty, whose stop says cards became playable. */
    static JsonObject freshStop(ScriptPolicy p, int t) {
        for (JsonObject d : priorities(p)) if (turn(d) == t && stackEmpty(d) && ScriptPolicy.str(d, "stop").startsWith("You may play")) return d;
        return null;
    }

    static int freshStops(ScriptPolicy p, int t) {
        int n = 0;
        for (JsonObject d : priorities(p)) if (turn(d) == t && ScriptPolicy.str(d, "stop").startsWith("You may play")) n++;
        return n;
    }

    /** Every update this seat received carries a "turn" (acceptance F3: the log files it under that turn). */
    static void updatesCarryTurn(ScriptPolicy p) {
        int updates = 0, without = 0;
        synchronized (p.received()) {
            for (JsonObject m : p.received()) {
                if (!"update".equals(ScriptPolicy.str(m, "type"))) continue;
                updates++;
                if (!m.has("turn") || !m.get("turn").isJsonPrimitive()) without++;
            }
        }
        System.out.println("  updates=" + updates + " without turn=" + without);
        check(updates > 0 && without == 0, "every update carries its turn (" + without + " of " + updates + " without)");
    }

    /**
     * finaltable-luts.state: Light Up the Stage exiles Counterspell and Island with the land drop already used: nothing is
     * affordable, yet the table stops once in main phase 1 (stop "You may play Counterspell and Island from exile until the
     * end of your next turn"), the state lists both in mayPlay (Counterspell is not castable: no spell to counter), the log
     * names them, and on your next turn they are still listed (the Island is offered from exile).
     */
    static void lightUpTheStage() throws Exception {
        ScriptPolicy you = smart("{'kind':'priority','pick':'Cast Light Up the Stage'}", "{'concede':true,'if':{'turn':5}}");
        game("finaltable-luts.state", you, policy("{'concede':true,'if':{'turn':6}}"));
        JsonObject stop = freshStop(you, 1);
        check(stop != null, "turn 1: a priority question after Light Up the Stage resolved (not passed automatically)");
        if (stop == null) return;
        System.out.println("  stop=" + stop.get("stop") + " phase=" + PlayZoneTests.phase(stop) + " mayPlay=" + mayPlay(stop));
        check(ScriptPolicy.str(stop, "stop").contains("Counterspell and Island") && ScriptPolicy.str(stop, "stop").contains("until the end of your next turn"),
                "the stop names the cards and how long: " + stop.get("stop"));
        check(mayPlay(stop).contains("Counterspell") && mayPlay(stop).contains("Island"), "mayPlay lists Counterspell and Island: " + mayPlay(stop));
        JsonObject cs = mayPlayEntry(stop, "Counterspell");
        JsonObject pf = cs.getAsJsonObject("playFrom");
        check("Exile".equals(ScriptPolicy.str(pf, "zone")) && "nextTurn".equals(ScriptPolicy.str(pf, "untilKind")), "Counterspell: exile, until your next turn: " + pf);
        check(option(stop, "Counterspell") == null, "Counterspell is not offered (nothing to counter) but is still listed");
        check(freshStops(you, 1) == 1, "stopped once for them on turn 1, not again: " + freshStops(you, 1));
        String line = "You exiled Counterspell and Island: you may play them until the end of your next turn";
        boolean logged = false;
        for (String l : logLines(you)) if (l.contains(line)) logged = true;
        check(logged, "the log names the exiled cards: " + line);
        // the table files log lines by the engine's "Turn: Turn N (Name)" lines (table.js addLog TURN_LINE): keep that format
        List<String> turnLines = new ArrayList<>();
        for (String l : logLines(you)) if (l.startsWith("Turn: ")) turnLines.add(l);
        System.out.println("  turn lines=" + turnLines);
        check(turnLines.size() >= 3 && turnLines.stream().allMatch(l -> l.matches("^Turn: Turn [0-9]+ [(].+[)][ ]*$")) && turnLines.contains("Turn: Turn 3 (You)"),
                "the engine's turn lines read 'Turn: Turn N (Name)': " + turnLines);
        boolean later = false, islandOffered = false;
        for (JsonObject d : priorities(you)) {
            if (turn(d) != 3) continue;
            if (mayPlay(d).contains("Counterspell")) later = true;
            if (option(d, "Play Island from exile") != null) islandOffered = true;
        }
        check(later, "turn 3 (your next turn): Counterspell is still listed in mayPlay");
        check(islandOffered, "turn 3: the Island is offered from exile");
        boolean gone = true;
        synchronized (you.received()) {
            for (JsonObject m : you.received()) if (m.has("state") && m.getAsJsonObject("state").get("turn").getAsInt() >= 4 && mayPlay(m).contains("Counterspell")) gone = false;
        }
        check(gone, "after your next turn Counterspell is no longer listed (the permission ended)");
        updatesCarryTurn(you);
        // acceptance F7: the pay prompt, stack and log said "You exile the top two cards of their library" about your own library
        int their = 0, your = 0;
        synchronized (you.received()) {
            for (JsonObject m : you.received()) {
                String j = m.toString();
                if (j.contains("You exile the top two cards of their library")) their++;
                if (j.contains("You exile the top two cards of your library")) your++;
            }
        }
        System.out.println("  messages saying 'their library'=" + their + " 'your library'=" + your);
        check(their == 0 && your > 0, "the prompt and log say 'your library' (their=" + their + ", your=" + your + ")");
        check(Decider.cleanText("Ashling exiles the top card of their library.", null).contains("their library")
                && Decider.cleanText("You exile the top card of target player's library. Each player shuffles their hand into their library.", null).contains("their hand")
                && Decider.cleanText("You exile the top card of their library. You may cast it.", null).startsWith("You exile the top card of your library"),
                "'their' becomes 'your' only when You do it to your own library");
    }

    /**
     * finaltable-expressive.state: Expressive Iteration with the last two lands. Its permission reads "You may play the
     * exiled card until end of turn": the card is listed "This turn" (it showed no time limit), the stop and log say so.
     */
    static void expressiveIteration() throws Exception {
        ScriptPolicy you = smart("{'kind':'priority','pick':'Cast Expressive Iteration'}", "{'concede':true,'if':{'turn':3}}");
        game("finaltable-expressive.state", you, policy("{'concede':true,'if':{'turn':4}}"));
        JsonObject stop = freshStop(you, 1);
        check(stop != null, "turn 1: a priority question after Expressive Iteration resolved");
        if (stop == null) return;
        System.out.println("  stop=" + stop.get("stop") + " mayPlay=" + mayPlay(stop));
        check(mayPlay(stop).size() == 1, "one card exiled and listed: " + mayPlay(stop));
        JsonObject pf = playerIn(stop, "You").getAsJsonArray("mayPlay").get(0).getAsJsonObject().getAsJsonObject("playFrom");
        check("This turn".equals(ScriptPolicy.str(pf, "until")) && "turn".equals(ScriptPolicy.str(pf, "untilKind")), "until this turn: " + pf);
        check(ScriptPolicy.str(stop, "stop").endsWith("from exile this turn"), "the stop says this turn: " + stop.get("stop"));
        boolean logged = false;
        for (String l : logLines(you)) if (l.startsWith("Info: You exiled ") && l.endsWith(": you may play it this turn")) logged = true;
        check(logged, "the log names the card and 'this turn'");
    }

    /**
     * finaltable-jeska-nomana.state (the owner's report): Jeska's Will with the last mana, land drop used, Opponent's hand
     * empty: Monastery Swiftspear, Mountain and Lightning Bolt are exiled and none is affordable. The turn does not pass by
     * itself: one stop lists them (unaffordable), the log names them.
     */
    static void jeskaNoMana() throws Exception {
        ScriptPolicy you = smart("{'kind':'priority','pick':'Cast Jeska'}",
                "{'pick':'Add {R}'}",
                "{'pick':'Exile the top three'}",
                "{'concede':true,'if':{'turn':3}}");
        game("finaltable-jeska-nomana.state", you, policy("{'concede':true,'if':{'turn':4}}"));
        JsonObject stop = freshStop(you, 1);
        check(stop != null, "turn 1: a priority question after Jeska's Will resolved (the turn did not end by itself)");
        if (stop == null) return;
        System.out.println("  stop=" + stop.get("stop") + " phase=" + PlayZoneTests.phase(stop) + " mayPlay=" + mayPlay(stop) + " pool=" + LiveTests.manaPool(stop, "You"));
        check(mayPlay(stop).containsAll(List.of("Monastery Swiftspear", "Mountain", "Lightning Bolt")), "mayPlay lists all three: " + mayPlay(stop));
        JsonObject sw = option(stop, "Cast Monastery Swiftspear from exile");
        check(sw == null || (sw.has("affordable") && !sw.get("affordable").getAsBoolean()), "Swiftspear is not affordable: " + sw);
        check(freshStops(you, 1) == 1, "stopped once: " + freshStops(you, 1));
        String line = "You exiled Monastery Swiftspear, Mountain and Lightning Bolt: you may play them this turn";
        boolean logged = false;
        for (String l : logLines(you)) if (l.contains(line)) logged = true;
        check(logged, "the log names the exiled cards: " + line);
        updatesCarryTurn(you);
    }
}
