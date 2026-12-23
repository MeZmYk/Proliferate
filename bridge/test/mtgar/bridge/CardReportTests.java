// Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.BoardsQaTests.is;
import static mtgar.bridge.BoardsQaTests.many;
import static mtgar.bridge.BoardsQaTests.opt;
import static mtgar.bridge.BoardsQaTests.pick;
import static mtgar.bridge.BoardsQaTests.stackEmpty;
import static mtgar.bridge.LiveTests.check;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonObject;

import mtgar.bridge.BoardsQaTests.Bot;
import mtgar.bridge.BoardsQaTests.S;

/** Reports about single cards after 0.3.3 (Goblin Welder, Scute Swarm, Davros). Registered in LiveTests. */
final class CardReportTests {
    private CardReportTests() {}

    private static JsonObject concede() { return BoardsQaTests.concede(); }
    private static String prompt(JsonObject d) { return ScriptPolicy.str(d, "prompt").replace("\n", " / "); }
    private static List<String> labels(JsonObject d) {
        List<String> l = new ArrayList<>();
        for (var e : d.getAsJsonArray("options")) l.add(ScriptPolicy.str(e.getAsJsonObject(), "label"));
        return l;
    }

    // ------------------------------------------------------------------ fb-0195, fb-0205

    /** Uses Goblin Welder on this artifact, then picks this card; what was asked, and the last state. */
    private static Bot weld(String artifact, String card, List<String> asked, String... lines) throws Exception {
        boolean[] used = { false };
        Bot you = new Bot(d -> {
            if (is(d, "priority")) {
                if (used[0]) return stackEmpty(d) ? concede() : null;
                used[0] = true;
                int act = opt(d, "Activate Goblin Welder");
                asked.add("offered " + (act >= 0));
                return act < 0 ? concede() : pick(d, act);
            }
            if (is(d, "target")) {
                asked.add(prompt(d) + " " + labels(d));
                int o = opt(d, card) >= 0 ? opt(d, card) : opt(d, artifact);
                return o < 0 ? concede() : pick(d, o);
            }
            return null;
        });
        you.smartStops = true;
        BoardsQaTests.play(BigNumberTests.board(lines), 60, new S("You", you), new S("Bob", null));
        System.out.println("  Welder on " + artifact + " for " + card + ": " + asked);
        return you;
    }

    private static int have(Bot b, String who, String zone, String name) { return BoardsQaTests.count(b.lastState, who, zone, name); }

    /** The Welder's second target depends on the first one's controller: it was never offered, because no first target was chosen yet. */
    static void goblinWelder() throws Exception {
        String mine = "p0battlefield=Goblin Welder;Sol Ring;Mind Stone;Mountain", yard = "p0graveyard=Wurmcoil Engine;Ornithopter;Grizzly Bears";
        List<String> asked = new ArrayList<>();
        Bot b = weld("Sol Ring", "Wurmcoil Engine", asked, "p0life=20", "p0hand=", mine, yard, "p1life=20", "p1battlefield=Howling Mine", "p1graveyard=Grizzly Bears");
        check(asked.get(0).equals("offered true"), "the ability is offered: " + asked);
        check(asked.size() == 3 && asked.get(2).contains("Ornithopter") && !asked.get(2).contains("Grizzly"), "two targets, the second an artifact card in your graveyard: " + asked);
        check(have(b, "You", "battlefield", "Wurmcoil Engine") == 1 && have(b, "You", "graveyard", "Sol Ring") == 1 && have(b, "You", "battlefield", "Sol Ring") == 0, "they changed places");
        // another player's: both belong to them
        asked.clear();
        b = weld("Howling Mine", "Darksteel Ingot", asked, "p0life=20", "p0hand=", mine, "p0graveyard=", "p1life=20", "p1battlefield=Howling Mine", "p1graveyard=Darksteel Ingot");
        check(have(b, "Bob", "battlefield", "Darksteel Ingot") == 1 && have(b, "Bob", "graveyard", "Howling Mine") == 1, "Bob's two changed places: " + asked);
        // a first target whose controller has no artifact card in the graveyard: nothing happens, and the Welder can still be used
        asked.clear();
        b = weld("Howling Mine", "nothing", asked, "p0life=20", "p0hand=", mine, yard, "p1life=20", "p1battlefield=Howling Mine", "p1graveyard=Grizzly Bears");
        check(have(b, "Bob", "battlefield", "Howling Mine") == 1 && have(b, "You", "battlefield", "Goblin Welder") == 1, "nobody lost anything: " + asked);
        for (var c : BoardsQaTests.player(b.lastState, "You").getAsJsonArray("battlefield"))
            if (ScriptPolicy.str(c.getAsJsonObject(), "name").equals("Goblin Welder")) check(!c.getAsJsonObject().has("tapped") || !c.getAsJsonObject().get("tapped").getAsBoolean(), "the Welder isn't tapped: " + asked);
        // your artifacts, but only Bob has an artifact card in the graveyard: nothing to do, so not offered
        asked.clear();
        weld("Sol Ring", "Darksteel Ingot", asked, "p0life=20", "p0hand=", mine, "p0graveyard=Grizzly Bears", "p1life=20", "p1battlefield=Hill Giant", "p1graveyard=Darksteel Ingot");
        check(asked.equals(List.of("offered false")), "no player has both: not offered: " + asked);
    }

    /** What is offered at the first priority of this board. */
    private static List<String> offered(String... lines) throws Exception {
        List<String> l = new ArrayList<>();
        Bot you = new Bot(d -> {
            if (!is(d, "priority")) return null;
            if (l.isEmpty()) l.addAll(labels(d));
            return concede();
        });
        BoardsQaTests.play(BigNumberTests.board(lines), 60, new S("You", you), new S("Bob", null));
        System.out.println("  offered: " + l);
        return l;
    }

    /** The other cards whose later target depends on the one before it. */
    static void laterTarget() throws Exception {
        String hand = "p0hand=Mutiny;Breaking of the Fellowship;Searing Blaze;The Fall of Kroog", mine = "p0battlefield=Keeper of the Dead;" + many("Mountain", 5) + ";" + many("Swamp", 2), yard = "p0graveyard=Grizzly Bears;Hill Giant";
        List<String> all = List.of("Cast Mutiny", "Cast Breaking of the Fellowship", "Cast Searing Blaze", "Cast The Fall of Kroog", "Activate Keeper of the Dead");
        List<String> two = offered("p0life=20", hand, mine, yard, "p1life=20", "p1hand=", "p1battlefield=Hill Giant;Grizzly Bears;Plains");
        for (String s : all) check(two.stream().anyMatch(o -> o.startsWith(s)), s + " with two creatures and a land there: " + two);
        // one creature: Mutiny and Breaking of the Fellowship need two; no land for The Fall of Kroog
        List<String> one = offered("p0life=20", hand, mine, yard, "p1life=20", "p1hand=", "p1battlefield=Hill Giant");
        for (String s : all) check(one.stream().anyMatch(o -> o.startsWith(s)) == (s.contains("Searing") || s.contains("Keeper")), s + " with one creature and no land: " + one);
    }
}
