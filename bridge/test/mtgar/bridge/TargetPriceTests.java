// mtg-ar bridge tests. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.BoardsQaTests.concede;
import static mtgar.bridge.BoardsQaTests.is;
import static mtgar.bridge.BoardsQaTests.opt;
import static mtgar.bridge.BoardsQaTests.pick;
import static mtgar.bridge.LiveTests.check;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;

/**
 * fb-0101, costs that depend on the target (Cloud, Planet's Champion: "equip abilities you activate that target Cloud cost {2}
 * less"). Registered in LiveTests.
 *   targetPriceStops   your turn waits for a play that can only be paid with a target that makes it cheaper, and only then
 *   targetPricePaid    the free equip works, any other target costs its full price, and cancelling gives everything back
 */
final class TargetPriceTests {
    private TargetPriceTests() {}

    /** The first option with these words in a question, or null. */
    static JsonObject option(JsonObject d, String words) {
        int i = opt(d, words);
        return i < 0 ? null : d.getAsJsonArray("options").get(i).getAsJsonObject();
    }

    static void targetPriceStops() throws Exception {
        String cloud = "Cloud, Planet's Champion|SummonSick", bears = "Grizzly Bears|SummonSick", tapped = "Mountain|Tapped";
        String[][] rows = {   // the option, your hand, your battlefield, the opponent's battlefield, is your turn waiting for it?
            { "Vulshok Morningstar", "", cloud + ";Vulshok Morningstar;" + tapped, "Mountain", "yes" },
            { "Vulshok Morningstar", "", cloud + ";" + bears + ";Vulshok Morningstar", "Mountain", "yes" },
            { "Vulshok Morningstar", "", bears + ";Vulshok Morningstar;" + tapped, "Mountain", "no" },
            { "Vulshok Morningstar", "", bears + ";Vulshok Morningstar;" + tapped, cloud, "no" },   // theirs: no target, no discount
            { "Vulshok Morningstar", "", cloud + "|Id:900;" + bears + ";Vulshok Morningstar|AttachedTo:900;" + tapped, "Mountain", "no" },   // it is on Cloud already
            { "Loxodon Warhammer", "", cloud + ";Loxodon Warhammer;" + tapped, "Mountain", "no" },   // {1} is left
            { "Loxodon Warhammer", "", cloud + ";Loxodon Warhammer;Mountain", "Mountain", "yes" },
            { "Belt of Giant Strength", "", "Worldspine Wurm|SummonSick;Belt of Giant Strength;" + tapped, "Mountain", "yes" },
            { "Belt of Giant Strength", "", bears + ";Belt of Giant Strength;" + tapped, "Mountain", "no" },
            { "Raft Security Officer", "", "Raft Security Officer;Island", "Hill Giant", "yes" },
            { "Raft Security Officer", "", "Raft Security Officer|Tapped;Island", "Hill Giant", "no" },
            { "Ajani's Response", "Ajani's Response", "Plains;Plains", "Hill Giant|Tapped", "yes" },
            { "Ajani's Response", "Ajani's Response", "Plains;Plains", "Hill Giant", "no" },
            { "Ajani's Response", "Ajani's Response", "Plains;Mountain|Tapped", "Hill Giant|Tapped", "no" },
            { "Pacifism", "Pacifism", "Killian, Ink Duelist|SummonSick;Plains", "Hill Giant", "yes" },
            { "Fireball", "Fireball", "Killian, Ink Duelist|SummonSick;Mountain", "Hill Giant", "yes" },   // X = 1 at a creature: {R}
            { "Fireball", "Fireball", "Mountain", "Hill Giant", "no" },
            { "Kolaghan's Command", "Kolaghan's Command", "Killian, Ink Duelist|SummonSick;Swamp;Mountain", "Hill Giant", "yes" },   // one of its modes at a creature
            { "Kolaghan's Command", "Kolaghan's Command", "Hill Giant|SummonSick;Swamp;Mountain", "Hill Giant", "no" },
            { "Hex", "Hex", "Battlefield Thaumaturge|SummonSick;Swamp;Swamp", BoardsQaTests.many("Hill Giant", 6), "yes" },   // {1} less for each of its six targets
            { "Hex", "Hex", "Hill Giant|SummonSick;Swamp;Swamp", BoardsQaTests.many("Hill Giant", 6), "no" },
        };
        List<String> bad = new ArrayList<>();
        for (String[] w : rows) for (String phase : new String[] { "MAIN1", "MAIN2" }) {
            JsonObject[] seen = { null };
            HuntStopsTests.Seat you = new HuntStopsTests.Seat("{'autoEndTurn':true}", d -> {
                if (BoardsQaTests.turn(d) > 1) return concede();
                if (is(d, "priority") && seen[0] == null) seen[0] = option(d, w[0]);
                return null;
            });
            HuntStopsTests.go(HuntStopsTests.board(2, "activephase=" + phase, "p0hand=" + w[1], "p0battlefield=" + w[2], "p1battlefield=" + w[3]), null, forge.game.GameType.Constructed, 1, you, HuntStopsTests.bot());
            String title = phase + ": " + w[0] + " with " + w[2] + " against " + w[3];
            you.show(title + ", option " + seen[0]);
            if (you.asked("T1 " + phase) != w[4].equals("yes")) bad.add(title + ": " + you.asks);
            if (w[4].equals("yes") && (seen[0] == null || seen[0].has("affordable"))) bad.add(title + ": not offered as payable: " + seen[0]);
        }
        check(bad.isEmpty(), "your turn waits exactly for what a target makes payable: " + bad);
    }

    private static boolean equipped(JsonObject d, String equipment) {
        for (JsonElement e : BoardsQaTests.player(d.getAsJsonObject("state"), "You").getAsJsonArray("battlefield"))
            if (ScriptPolicy.str(e.getAsJsonObject(), "name").equals(equipment)) return e.getAsJsonObject().has("attachedTo");
        return false;
    }

    static void targetPricePaid() throws Exception {
        List<String> bad = new ArrayList<>();
        // at Cloud: free. At the Bears with no mana: it can't be paid, nothing is lost, and Cloud can still be chosen
        for (boolean bearsFirst : new boolean[] { false, true }) {
            List<String> asked = new ArrayList<>();
            boolean[] on = { false }, tried = { false };
            HuntStopsTests.Seat you = new HuntStopsTests.Seat("{'autoEndTurn':true}", d -> {
                if (BoardsQaTests.turn(d) > 1) return concede();
                on[0] |= equipped(d, "Vulshok Morningstar");
                asked.add(ScriptPolicy.str(d, "kind") + ": " + ScriptPolicy.str(d, "prompt").replace("\n", " / "));
                if (is(d, "priority")) return on[0] || asked.size() > 12 ? null : pick(d, opt(d, "Vulshok Morningstar"));
                if (is(d, "target")) {
                    boolean bears = bearsFirst && !tried[0];
                    tried[0] = true;
                    return pick(d, opt(d, bears ? "Grizzly Bears" : "Cloud"));
                }
                if (opt(d, "Cancel") >= 0) return pick(d, opt(d, "Cancel"));
                return null;
            });
            HuntStopsTests.go(HuntStopsTests.board(2, "activephase=MAIN2", "p0battlefield=Cloud, Planet's Champion;Grizzly Bears;Vulshok Morningstar;Mountain|Tapped"), null, forge.game.GameType.Constructed, 1, you, HuntStopsTests.bot());
            you.show("the Bears first: " + bearsFirst + ", equipped " + on[0] + "\n    " + String.join("\n    ", asked) + "\n    " + you.log);
            // (it is on Cloud: nothing is left to do, so the turn ends by itself and the board is read from the last state seen)
            JsonObject end = new JsonObject();
            end.add("state", you.lastState);
            if (!equipped(end, "Vulshok Morningstar")) bad.add("bears first " + bearsFirst + ": Cloud wasn't equipped: " + asked);
            if (on[0]) bad.add("bears first " + bearsFirst + ": the turn waits although the equipment is on Cloud: " + asked);
        }
        // with mana: Cloud is free, the Bears cost {2}; cancelling at the payment gives it back
        for (String who : new String[] { "Cloud", "Grizzly Bears", "cancel" }) {
            List<String> asked = new ArrayList<>();
            int[] tapped = { -1 };
            boolean[] did = { false }, on = { false };
            HuntStopsTests.Seat you = new HuntStopsTests.Seat("{'autoEndTurn':true}", d -> {
                if (BoardsQaTests.turn(d) > 1) return concede();
                asked.add(ScriptPolicy.str(d, "kind") + ": " + ScriptPolicy.str(d, "prompt").replace("\n", " / "));
                if (is(d, "priority")) {
                    if (did[0]) {
                        on[0] = equipped(d, "Vulshok Morningstar");
                        tapped[0] = 0;
                        for (JsonElement e : BoardsQaTests.player(d.getAsJsonObject("state"), "You").getAsJsonArray("battlefield"))
                            if (ScriptPolicy.str(e.getAsJsonObject(), "name").matches("Mountain|Swamp") && e.getAsJsonObject().has("tapped") && e.getAsJsonObject().get("tapped").getAsBoolean()) tapped[0]++;
                        return concede();
                    }
                    did[0] = true;
                    return pick(d, opt(d, "Vulshok Morningstar"));
                }
                if (is(d, "target")) return pick(d, opt(d, who.equals("Cloud") ? "Cloud" : "Grizzly Bears"));
                if (who.equals("cancel") && opt(d, "Cancel") >= 0) return pick(d, opt(d, "Cancel"));
                return null;
            });
            HuntStopsTests.go(HuntStopsTests.board(2, "p0hand=Shock", "p0battlefield=Cloud, Planet's Champion;Grizzly Bears;Vulshok Morningstar;Mountain;Swamp", "p1battlefield=Hill Giant"), null, forge.game.GameType.Constructed, 1, you, HuntStopsTests.bot());
            you.show(who + ": equipped " + on[0] + ", lands tapped " + tapped[0] + "\n    " + String.join("\n    ", asked));
            boolean price = asked.stream().anyMatch(a -> a.startsWith("payMana") && a.endsWith("Pay Mana Cost: {2}"));
            if (on[0] == who.equals("cancel") || price == who.equals("Cloud") || tapped[0] != (who.equals("Grizzly Bears") ? 2 : 0)) bad.add(who + ": equipped " + on[0] + ", asked for {2} " + price + ", lands tapped " + tapped[0]);
        }
        check(bad.isEmpty(), "Cloud for free, the others at full price, cancel gives it back: " + bad);
    }
}
