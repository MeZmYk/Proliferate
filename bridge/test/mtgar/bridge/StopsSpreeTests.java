package mtgar.bridge;

import java.util.ArrayList;
import java.util.List;

/** 0.3.3: a Spree spell always costs one of its modes too: no questions while not even the cheapest mode can be paid. */
final class StopsSpreeTests {
    private StopsSpreeTests() {}

    static final String[][] TESTS = { {"stopsSpree", "always"} };

    static void run(String name) throws Exception {
        String steps = "Three Steps Ahead", treasure = "T:c_a_treasure_sac";
        String[][] rows = {   // title, your battlefield, asked at their spell?
            { "one Island", "Island", "no" },
            { "two Islands: {U} and the cheapest mode's {2} are three", "Island;Island", "no" },
            { "three Islands", "Island;Island;Island", "yes" },
            { "one Island and two Treasures", "Island;" + treasure + ";" + treasure, "yes" },
            { "two Islands and Sapphire Medallion", "Island;Island;Sapphire Medallion", "yes" }, { "one Island and Sapphire Medallion", "Island;Sapphire Medallion", "no" },
            { "three Islands and Trinisphere", "Island;Island;Island;Trinisphere", "yes" }, { "two Islands and Trinisphere", "Island;Island;Trinisphere", "no" },
        };
        List<String> bad = new ArrayList<>();
        for (String[] w : rows) {
            Stops4.Seen s = Stops4.play(steps + ", " + w[0], steps, "Grizzly Bears", 1, "p0hand=" + steps, "p0battlefield=" + w[1], "p1battlefield=Forest;Forest;Forest");
            if (w[2].equals("yes") ? !s.asked("respond to it", "| Grizzly Bears") : !s.asks().isEmpty()) bad.add(w[0] + ": " + s.asks());
        }
        // on your own turn, held open by a Memnite: what the card says is missing
        String[][] words = { { "Island", "Not enough mana (needs 2 more)" }, { "Island;Sapphire Medallion", "Not enough mana (needs 1 more)" },
                { "Plains;Plains;Plains", "Not enough mana (needs 1 more; no untapped source of yours makes blue)" } };
        for (String[] w : words) {
            Stops4.Seen own = Stops4.play(steps + ", your turn with " + w[0], steps, null, 1, "p0hand=" + steps + ";Memnite", "p0battlefield=" + w[0]);
            if (own.why().isEmpty() || !own.why().get(0).startsWith(w[1])) bad.add("the reason with " + w[0] + ": " + own.why() + own.asks());
        }
        LiveTests.check(bad.isEmpty(), "asked only when at least one mode can be paid too: " + bad);
    }
}
