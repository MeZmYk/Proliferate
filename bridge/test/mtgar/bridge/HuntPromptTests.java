package mtgar.bridge;

import static mtgar.bridge.LiveTests.check;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * 0.3.3 hunt batches 1 and 2: trigger order, reversed questions, lost abilities. Each entry of TESTS: name, "always" or "named" (runs only when named).
 *   huntOrderLife       batch 2 #23: Phyrexian Arena + Fountain of Renewal at 1 life: the order question says the order matters
 *                       ("lifeOrder"); harmless pairs at a healthy life total don't
 *   huntIfYouDo         batch 2 #18: Riddlesmith, Jeskai Ascendancy, Smuggler's Copter, Millikin (own cost) ask "If you do: X";
 *                       Furycalm Snarl and Deep Spawn (a real "unless") keep "(or: X)"
 *   huntLostAbilities   batch 2 #25: a permanent that lost its abilities doesn't send its printed text; others are unchanged
 */
final class HuntPromptTests {
    private HuntPromptTests() {}

    static final String[][] TESTS = {
        {"huntOrderLife", "always"}, {"huntIfYouDo", "always"}, {"huntLostAbilities", "always"},
    };

    static void run(String name) throws Exception {
        switch (name) {
            case "huntOrderLife" -> orderLife();
            case "huntIfYouDo" -> ifYouDo();
            case "huntLostAbilities" -> lostAbilities();
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }

    // ------------------------------------------------------------------ boards

    /** Play a board written here (both seats scripted, constructed) and return your seat's messages. */
    private static List<JsonObject> play(List<String> board, String... intents) throws Exception {
        MechanicsQaTests.Recorder you = MechanicsQaTests.rec(intents), opp = MechanicsQaTests.rec();
        you.tossYouStart = true; opp.tossYouStart = false;
        List<LiveGame.Seat> seats = new ArrayList<>();
        seats.add(new LiveGame.Seat("You", "mono-green.dck", LiveTests.connect(you)));
        seats.add(new LiveGame.Seat("Opponent", "mono-red.dck", LiveTests.connect(opp)));
        LiveGame.play(LiveTests.decksDir(), seats, 42, board, forge.game.GameType.Constructed, 0, 60);
        Thread.sleep(300);
        synchronized (you.received()) { return new ArrayList<>(you.received()); }
    }

    /** The opponent's second main phase of turn 2: the next thing is your turn 3, upkeep first. */
    private static List<String> upkeepBoard(int life, int oppLife, String battlefield) {
        String lib = "Plains;Plains;Plains;Plains;Plains;Plains;Plains;Plains";
        return List.of("turn=2", "activeplayer=p1", "activephase=MAIN2", "removesummoningsickness=true",
                "p0life=" + life, "p0hand=", "p0battlefield=" + battlefield, "p0library=" + lib,
                "p1life=" + oppLife, "p1hand=", "p1battlefield=Mountain", "p1library=" + lib);
    }

    // ------------------------------------------------------------------ #23 the order of life triggers

    /** What the first order question says about life ("" = nothing), with its triggers printed. */
    private static String lifeOrder(int life, int oppLife, String battlefield, String... names) throws Exception {
        for (JsonObject m : play(upkeepBoard(life, oppLife, battlefield), "{'concede':true,'if':{'turn':3,'phase':'MAIN1'}}")) {
            if (!LiveTests.isDecision(m, "order")) continue;
            String labels = String.valueOf(MechanicsQaTests.labels(m));
            System.out.println("  " + life + " life: " + labels + " -> " + ScriptPolicy.str(m, "lifeOrder"));
            for (String n : names) check(labels.contains(n), "the order question has " + n + ": " + labels);
            return ScriptPolicy.str(m, "lifeOrder");
        }
        throw new AssertionError("no order question for " + battlefield);
    }

    static void orderLife() throws Exception {
        String s = lifeOrder(1, 20, "Phyrexian Arena;Fountain of Renewal;Plains", "Phyrexian Arena", "Fountain of Renewal");
        check("lethal".equals(s), "1 life, Arena + Fountain: the order decides whether you die: " + s);
        s = lifeOrder(20, 20, "Phyrexian Arena;Fountain of Renewal;Plains", "Phyrexian Arena", "Fountain of Renewal");
        check("".equals(s), "20 life, Arena + Fountain: nobody can die, so it isn't asked at every upkeep: " + s);
        s = lifeOrder(1, 20, "Phyrexian Arena;Honden of Seeing Winds;Plains", "Phyrexian Arena", "Honden");
        check("lethal".equals(s), "1 life, Arena + a draw trigger: the loss alone could kill you: " + s);
        // the opposite: still ordered without asking
        s = lifeOrder(20, 20, "Phyrexian Arena;Honden of Seeing Winds;Plains", "Phyrexian Arena", "Honden");
        check("".equals(s), "20 life, Arena + a draw trigger: the order can't matter: " + s);
        s = lifeOrder(1, 20, "Subversion;Fountain of Renewal;Plains", "Subversion", "Fountain of Renewal");
        check("".equals(s), "1 life, a drain + a life gain (only the opponent loses life): the order can't matter: " + s);
        s = lifeOrder(1, 20, "Honden of Cleansing Fire;Fountain of Renewal;Plains", "Honden", "Fountain of Renewal");
        check("".equals(s), "1 life, two life gains: the order can't matter: " + s);
    }

    // ------------------------------------------------------------------ #18 "If you do" / "If you don't"

    static void ifYouDo() throws Exception {
        String lib = "Plains;Plains;Plains;Plains;Plains;Plains;Plains;Plains;Plains;Plains;Plains;Plains";
        List<JsonObject> msgs = play(List.of("turn=2", "activeplayer=p1", "activephase=MAIN2", "removesummoningsickness=true",
                "p0life=20", "p0hand=Sol Ring;Furycalm Snarl;Mountain",
                "p0battlefield=Riddlesmith;Jeskai Ascendancy;Smuggler's Copter;Millikin;Deep Spawn;Grizzly Bears;Island;Island",
                "p0library=" + lib, "p1life=20", "p1hand=", "p1battlefield=Mountain", "p1library=" + lib),
                "{'kind':'priority','pick':'Play Furycalm Snarl','if':{'turn':3,'phase':'MAIN1','stack':'empty'}}",
                "{'kind':'priority','pick':'Cast Sol Ring','if':{'turn':3,'phase':'MAIN1','stack':'empty'}}",
                "{'kind':'priority','pick':'Millikin','if':{'turn':3,'phase':'MAIN1','stack':'empty'}}",
                "{'kind':'priority','pick':'Crew','if':{'turn':3,'phase':'MAIN1','stack':'empty'}}",
                "{'pick':'Grizzly Bears'}",
                "{'kind':'attack','pick':['Smuggler']}",
                "{'concede':true,'if':{'turn':3,'phase':'MAIN2'}}");
        Map<String, String> asked = new TreeMap<>();
        for (JsonObject m : msgs) {
            if (!"decision".equals(ScriptPolicy.str(m, "type")) || List.of("priority", "attack", "payMana").contains(ScriptPolicy.str(m, "kind"))) continue;
            String p = ScriptPolicy.str(m, "prompt");
            System.out.println("  " + MechanicsQaTests.src(m) + " [" + ScriptPolicy.str(m, "kind") + "]: " + p.replace("\n", " / "));
            if (p.contains("(or:") || p.contains("If you do")) asked.putIfAbsent(MechanicsQaTests.src(m), p);
        }
        for (String own : List.of("Riddlesmith", "Jeskai Ascendancy", "Smuggler's Copter"))
            check("Do you want to draw a card? If you do: You discard a card.".equals(asked.get(own)), own + " (its own cost): " + asked.get(own));
        String mill = asked.get("Millikin");
        check(mill != null && mill.startsWith("Do you want to mill a card? If you do: ") && mill.contains("{C}"), "Millikin (its own cost): " + mill);
        String snarl = asked.get("Furycalm Snarl");
        check(snarl != null && snarl.contains("(or: enters tapped.") && !snarl.contains("If you do"), "Furycalm Snarl (a real unless) is unchanged: " + snarl);
        String spawn = asked.get("Deep Spawn");
        check(spawn != null && spawn.contains("(or: ") && !spawn.contains("If you do"), "Deep Spawn (unless you mill two) is unchanged: " + spawn);
    }

    // ------------------------------------------------------------------ #25 lost abilities

    /** The cards of the first state that has any, by "seat name: card name" (tokens and copies: the first one). */
    private static Map<String, JsonObject> cards(List<String> board) throws Exception {
        for (JsonObject m : play(board, "{'concede':true,'kind':'priority'}")) {
            if (!m.has("state") || !LiveTests.isDecision(m, "priority")) continue;
            Map<String, JsonObject> out = new TreeMap<>();
            for (JsonElement p : m.getAsJsonObject("state").getAsJsonArray("players"))
                for (String z : new String[] { "battlefield", "hand" }) {
                    if (!p.getAsJsonObject().has(z)) continue;
                    for (JsonElement c : p.getAsJsonObject().getAsJsonArray(z)) {
                        JsonObject o = c.getAsJsonObject();
                        out.putIfAbsent(ScriptPolicy.str(o, "name") + ("hand".equals(z) ? " (hand)" : ""), o);
                    }
                }
            for (var e : out.entrySet())
                System.out.println("  " + e.getKey() + ": lost=" + e.getValue().get("lostAbilities") + " text=" + e.getValue().get("text"));
            return out;
        }
        throw new AssertionError("no priority question");
    }

    private static void is(Map<String, JsonObject> cards, String name, boolean lost, String text) {
        JsonObject c = cards.get(name);
        check(c != null, name + " is on the board");
        check(c.has("lostAbilities") == lost, name + (lost ? " says it lost its abilities: " : " says nothing about lost abilities: ") + c.get("lostAbilities"));
        check(text.equals(c.has("text") ? ScriptPolicy.str(c, "text") : null), name + " text is '" + text + "': " + c.get("text"));
    }

    static void lostAbilities() throws Exception {
        String lib = "Plains;Plains;Plains;Plains;Plains;Plains";
        Map<String, JsonObject> c = cards(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true", "p0life=20",
                "p0hand=Ancient Tomb",
                "p0battlefield=Ancient Tomb;Mutavault;Breeding Pool;Forest;Sol Ring;Grizzly Bears;Llanowar Elves;Serra Angel|Id:801;Kenrith's Transformation|AttachedTo:801;"
                        + "Shivan Dragon|Id:802;Darksteel Mutation|AttachedTo:802;T:c_a_treasure_sac",
                "p0library=" + lib, "p1life=20", "p1hand=", "p1battlefield=Harbinger of the Seas;Mountain", "p1library=" + lib));
        for (String land : List.of("Ancient Tomb", "Mutavault", "Breeding Pool")) is(c, land, true, "{T}: Add {U}.");
        is(c, "Serra Angel", true, "");
        is(c, "Shivan Dragon", true, "Indestructible");
        // unchanged: a card in hand, a basic, normal cards, a vanilla creature, a token, the Harbinger itself
        is(c, "Ancient Tomb (hand)", false, "{T}: Add {C}{C}. Ancient Tomb deals 2 damage to you.");
        is(c, "Forest", false, "({T}: Add {G}.)");
        is(c, "Sol Ring", false, "{T}: Add {C}{C}.");
        is(c, "Grizzly Bears", false, "");
        is(c, "Llanowar Elves", false, "{T}: Add {G}.");
        is(c, "Harbinger of the Seas", false, "Nonbasic lands are Islands.");
        check(c.keySet().stream().anyMatch(n -> n.startsWith("Treasure")), "a Treasure token is on the board");
        for (String n : c.keySet()) if (n.startsWith("Treasure"))
            check(!c.get(n).has("lostAbilities") && ScriptPolicy.str(c.get(n), "text").contains("Add one mana of any color"), "the token is unchanged: " + c.get(n).get("text"));

        c = cards(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true", "p0life=20", "p0hand=",
                "p0battlefield=Serra Angel;Grizzly Bears;Command Tower;Sol Ring;Humility;Blood Moon", "p0library=" + lib,
                "p1life=20", "p1hand=", "p1battlefield=Llanowar Elves;Mountain", "p1library=" + lib));
        is(c, "Serra Angel", true, "");
        is(c, "Llanowar Elves", true, "");
        is(c, "Grizzly Bears", false, "");   // it had none to lose
        is(c, "Command Tower", true, "{T}: Add {R}.");
        is(c, "Mountain", false, "({T}: Add {R}.)");
        is(c, "Sol Ring", false, "{T}: Add {C}{C}.");
    }
}
