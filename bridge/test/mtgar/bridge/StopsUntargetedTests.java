package mtgar.bridge;

import java.util.ArrayList;
import java.util.List;

/** 0.3.3: answers that counter or exile what is on the stack without a target, and a charm whose mode exiles graveyards. */
final class StopsUntargetedTests {
    private StopsUntargetedTests() {}

    static final String[][] TESTS = { {"stopsUntargeted", "always"} };

    static void run(String name) throws Exception {
        String five = "Plains;Island;Island;Island;Island", yard = "p1graveyard=Serra Angel", reanimate = "Reanimate>Serra Angel";
        String[][] rows = {   // your card, your battlefield, their play, their lands, asked?
            { "Whirlwind Denial", "Island;Island;Island", "Rhystic Study", "Island;Island;Island", "yes" }, { "Whirlwind Denial", "Island;Island", "Rhystic Study", "Island;Island;Island", "no" },
            { "Summary Dismissal", "Island;Island;Island;Island", "Rhystic Study", "Island;Island;Island", "yes" },
            { "Swift Silence", five, "Rhystic Study", "Island;Island;Island", "yes" }, { "Glen Elendra's Answer", five, "Rhystic Study", "Island;Island;Island", "yes" },
            { "Reverse the Polarity", five, "Rhystic Study", "Island;Island;Island", "yes" },
            { "Rakdos Charm", "Swamp;Mountain", reanimate, "Swamp", "yes" }, { "Rakdos Charm", "Swamp;Mountain", "Grizzly Bears", "Forest;Forest", "no" },
            { "Rakdos Charm", "Swamp;Swamp", reanimate, "Swamp", "no" }, { "Tormod's Crypt", "Tormod's Crypt", reanimate, "Swamp", "yes" },
        };
        List<String> bad = new ArrayList<>();
        for (String[] w : rows) {
            boolean table = w[0].equals(w[1]);
            String title = w[0] + " with " + w[1] + " against " + w[2];
            Stops4.Seen s = Stops4.play(title, w[0], w[2], 1, "p0hand=" + (table ? "" : w[0]), "p0battlefield=" + w[1], "p1battlefield=" + w[3], yard);
            if (s.asked("your " + w[0] + " can respond to it") != w[4].equals("yes")) bad.add(title + ": " + s.asks());
        }
        // never for your own spell, nor for your ally's
        String deck = "p0hand=Whirlwind Denial;Glen Elendra's Answer;Memnite", lands = "p0battlefield=" + five;
        HuntStopsTests.Seat own = new HuntStopsTests.Seat("{}", HuntStopsTests.casts("Memnite"));
        HuntStopsTests.go(HuntStopsTests.board(2, deck, lands), null, forge.game.GameType.Constructed, 1, own, HuntStopsTests.bot());
        own.show("your own Memnite");
        LiveTests.check(BoardsQaTests.count(own.lastState, "You", "battlefield", "Memnite") == 1, "your Memnite resolved");
        if (own.asked("can respond to it")) bad.add("your own spell: " + own.asks);
        HuntStopsTests.Seat ally = new HuntStopsTests.Seat("{}", d -> null);
        HuntStopsTests.go(HuntStopsTests.board(4, "activeplayer=p1", "p0hand=Whirlwind Denial;Glen Elendra's Answer", lands, "p1hand=Memnite"), HuntStopsTests.TEAM, forge.game.GameType.Constructed, 1,
                ally, HuntStopsTests.bot("Memnite"), HuntStopsTests.bot(), HuntStopsTests.bot());
        ally.show("your ally's Memnite");
        LiveTests.check(BoardsQaTests.count(ally.lastState, "Ally", "battlefield", "Memnite") == 1, "the ally's Memnite resolved");
        if (ally.asked("can respond to it")) bad.add("your ally's spell: " + ally.asks);
        LiveTests.check(bad.isEmpty(), "asked exactly when it could answer an opponent's play: " + bad);
    }
}
