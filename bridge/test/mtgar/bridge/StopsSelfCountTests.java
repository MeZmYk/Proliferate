package mtgar.bridge;

import java.util.ArrayList;
import java.util.List;

/** 0.3.3: a creature that counters "mana value X or less, X = the Faeries you control" as it enters counts itself. */
final class StopsSelfCountTests {
    private StopsSelfCountTests() {}

    static final String[][] TESTS = { {"stopsSelfCount", "always"} };

    static void run(String name) throws Exception {
        String sprite = "Spellstutter Sprite";
        String[][] rows = {   // title, your battlefield, their spell, their lands, asked?
            { "alone, mana value 1", "Island;Island", "Llanowar Elves", "Forest", "yes" },
            { "alone, mana value 2", "Island;Island", "Grizzly Bears", "Forest;Forest", "no" },
            { "with another Faerie, mana value 2", "Island;Island;Faerie Miscreant", "Grizzly Bears", "Forest;Forest", "yes" },
            { "with another Faerie, mana value 3", "Island;Island;Faerie Miscreant", "Trained Armodon", "Forest;Forest;Forest", "no" },
            { "one Island, not payable", "Island", "Llanowar Elves", "Forest", "no" },
        };
        List<String> bad = new ArrayList<>();
        for (String[] w : rows) {
            Stops4.Seen s = Stops4.play(sprite + ", " + w[0], sprite, w[2], 1, "p0hand=" + sprite, "p0battlefield=" + w[1], "p1battlefield=" + w[3]);
            if (s.asked("respond to it", "| " + w[2]) != w[4].equals("yes")) bad.add(w[0] + ": " + s.asks());
        }
        LiveTests.check(bad.isEmpty(), "asked exactly when the Sprite could counter it: " + bad);
    }
}
