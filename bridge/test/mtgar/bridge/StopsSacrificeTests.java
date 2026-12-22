package mtgar.bridge;

import java.util.ArrayList;
import java.util.List;

/** 0.3.3: no questions for a card whose coloured mana surely isn't there, though its cost also sacrifices something or it has convoke. */
final class StopsSacrificeTests {
    private StopsSacrificeTests() {}

    static final String[][] TESTS = { {"stopsSacrifice", "always"} };

    static void run(String name) throws Exception {
        String rites = "Village Rites", stoke = "Stoke the Flames";
        String dust = "Cling to Dust", yard = ";" + BoardsQaTests.many("Craw Wurm", 5);
        String treasure = "T:c_a_treasure_sac", spawn = "T:c_0_1_eldrazi_spawn_sac";
        String[][] rows = {   // title, card, your battlefield, asked? ("own": not in the opponent's turn; your own main phases stay open for convoke and delve, as in 0.3.2)
            { "one Forest and a creature", rites, "Forest;Grizzly Bears", "no" }, { "a Forest and Llanowar Elves, both only green", rites, "Forest;Llanowar Elves", "no" },
            { "one Forest and a tapped creature", stoke, "Forest;Grizzly Bears|Tapped", "no" }, { "control: Murder with one Forest", "Murder", "Forest;Grizzly Bears", "no" },
            { "a Swamp and a creature", rites, "Swamp;Grizzly Bears", "yes" }, { "a Forest and a Treasure", rites, "Forest;Grizzly Bears;" + treasure, "yes" },
            { "the only creature makes the black mana and is sacrificed after it", rites, "Forest;Birds of Paradise", "yes" },
            { "the Forest makes any colour", rites, "Forest;Grizzly Bears;Chromatic Lantern|Tapped", "yes" },
            { "black mana can be paid with life", rites, "Forest;K'rrik, Son of Yawgmoth", "yes" },
            { "a creature dying makes a Treasure", rites, "Forest;Grizzly Bears;Pitiless Plunderer", "yes" },
            { "a discount leaves only the Swamp to pay", "Deadly Dispute", "Swamp;Grizzly Bears;Jet Medallion", "yes" },
            { "Dark Ritual can make it", "Dark Ritual", "Swamp;Grizzly Bears", "yes" },
            { "four red creatures to convoke with", stoke, BoardsQaTests.many("Raging Goblin", 4), "yes" },
            { "two Mountains and two creatures", stoke, "Mountain;Mountain;Grizzly Bears;Grizzly Bears", "yes" },
            { "a Forest and two untapped green creatures", stoke, "Forest;Grizzly Bears;Grizzly Bears", "own" },
            { "four mana's worth, but only one red", stoke, "Mountain;Grizzly Bears;Grizzly Bears;Grizzly Bears", "own" },
            { "four mana's worth, a Mountain and a red creature", stoke, "Mountain;Raging Goblin;Grizzly Bears;Grizzly Bears", "yes" },
            { "an Eldrazi Spawn to sacrifice, only green and colourless mana", rites, "Forest;" + spawn, "no" },
            { "an Eldrazi Spawn pays, the creature is sacrificed", "Deadly Dispute", "Swamp;Grizzly Bears;" + spawn, "yes" },
            { "a Treasure pays, the creature is sacrificed", "Deadly Dispute", "Forest;Grizzly Bears;" + treasure, "yes" },
            { "Phyrexian Altar makes it from a second creature", rites, "Forest;Grizzly Bears;Grizzly Bears;Phyrexian Altar", "yes" },
            { "Mirari's Wake doubles the Swamp", "Deadly Dispute", "Swamp;Grizzly Bears;Mirari's Wake", "yes" },
            { "emerge from Hill Giant", "Wretched Gryff", "Island;Island;Hill Giant", "yes" },
            { "offering a Goblin", "Patron of the Akki", BoardsQaTests.many("Mountain", 5) + ";Raging Goblin", "yes" },
            // a cost that exiles, returns or taps something (the last column: your graveyard)
            { "escape, no black", dust, BoardsQaTests.many("Forest", 4), "no", dust + yard }, { "escape, a Swamp among them", dust, "Swamp;Forest;Forest;Forest", "yes", dust + yard },
            { "escape, a Treasure for the black", dust, "Forest;Forest;Forest;" + treasure, "yes", dust + yard },
            { "return a land, no red", "Devour in Flames", "Forest;Forest;Forest", "no" }, { "return a land, the Mountain makes its mana first", "Devour in Flames", "Mountain;Forest;Forest", "yes" },
            { "tap four creatures, no blue", "Shared Discovery", "Forest;" + BoardsQaTests.many("Grizzly Bears", 4), "no" },
            { "tap four creatures, an Island", "Shared Discovery", "Island;" + BoardsQaTests.many("Grizzly Bears", 4), "yes" },
            { "tap four creatures, a fifth makes the blue", "Shared Discovery", "Birds of Paradise;" + BoardsQaTests.many("Grizzly Bears", 4), "yes" },
            { "tap four creatures, a Dwarf among them makes a Treasure", "Shared Discovery", "Forest;Magda, Brazen Outlaw;" + BoardsQaTests.many("Grizzly Bears", 3), "yes" },
            // delve pays generic mana only
            { "delve, no black", "Murderous Cut", "Forest", "own", "Craw Wurm" }, { "delve, two Swamps", "Murderous Cut", "Swamp;Swamp", "yes", "Craw Wurm;Craw Wurm" },
            { "a Lotus Petal used for mana is delved after it", "Gurmag Angler", BoardsQaTests.many("Swamp", 5) + ";Lotus Petal", "yes" },
            { "Phyrexian mana", "Dismember", "Forest;Grizzly Bears", "yes" },
        };
        List<String> bad = new ArrayList<>();
        for (String[] w : rows) {
            Stops4.Seen s = Stops4.play(w[1] + ", " + w[0], w[1], null, 2, "p0hand=" + (w[1].equals(dust) ? "" : w[1]) + (w[1].equals("Dark Ritual") ? ";Deadly Dispute" : ""), "p0battlefield=" + w[2],
                    "p0graveyard=" + (w.length > 4 ? w[4] : ""));
            if (w[3].equals("own") ? s.asked("T2 ") : w[3].equals("no") ? !s.asks().isEmpty() : !s.asked("T1 MAIN1", "may cast: " + w[1])) bad.add(w[1] + ", " + w[0] + ": " + s.asks());
        }
        LiveTests.check(bad.isEmpty(), "asked only when the mana may be there: " + bad);
    }
}
