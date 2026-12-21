// mtg-ar bridge tests. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * 0.3.2 (a YouTube report: "it has an issue with cards that have an exception rule to them ... Nazgul allowing multiple
 * copies of itself"). Commander is singleton except for cards that say "A deck can have any number of cards named ..."
 * (Relentless Rats, Shadowborn Apostle, Persistent Petitioners, Rat Colony, Dragon's Approach, Slime Against Humanity,
 * Hare Apparent, Templar Knight, Tempest Hawk, Cid, Timeless Artificer) or "up to N cards named ..." (Nazgûl 9, Seven
 * Dwarves 7). Registered in LiveTests.
 *   deckLimitsImport    the import / Deck Lab check: 9 Nazgûl ok, 10 refused (naming the limit); "Nazgul" without its
 *                       accent is the same card; 40 Relentless Rats ok; 7 Seven Dwarves ok, 8 refused
 *   deckLimitsSeats     Test vs AI's up-front seat check and a tournament accept those decks from your folder
 */
final class DeckLimitTests {
    private DeckLimitTests() {}

    static String deck(String commander, int copies, String card, String basic) {
        StringBuilder b = new StringBuilder("1 ").append(commander).append(" *CMDR*\n");
        b.append(copies).append(' ').append(card).append('\n');
        b.append(99 - copies).append(' ').append(basic).append('\n');
        return b.toString();
    }

    static DeckImport.Result parse(String text) {
        return DeckImport.parse("limit test", text, true, List.of());
    }

    /** The deck's Commander legality as the import / Deck Lab report it (null = legal). */
    static String legality(String text) {
        DeckImport.Result r = parse(text);
        LiveTests.check(r.ok(), "the list reads: " + r.problems());
        return r.legality();
    }

    static void deckLimitsImport() throws Exception {
        String naz9 = legality(deck("Sauron, the Dark Lord", 9, "Nazgûl", "Swamp"));
        LiveTests.check(naz9 == null, "9 Nazgûl with Sauron is a legal Commander deck: " + naz9);
        String naz10 = legality(deck("Sauron, the Dark Lord", 10, "Nazgûl", "Swamp"));
        LiveTests.check(naz10 != null && naz10.contains("more than 9") && naz10.contains("Nazg"), "10 Nazgûl is refused, naming the limit: " + naz10);
        String plain = legality(deck("Sauron, the Dark Lord", 9, "Nazgul", "Swamp"));
        LiveTests.check(plain == null, "'Nazgul' typed without the accent is the same card: " + plain);
        StringBuilder arts = new StringBuilder("1 Sauron, the Dark Lord (LTR) 224 *CMDR*\n");
        for (String n : List.of("100", "551", "552", "553", "554", "555", "556", "557", "558")) arts.append("1 Nazgûl (LTR) ").append(n).append('\n');
        arts.append("90 Swamp\n");
        String nine = legality(arts.toString());
        LiveTests.check(nine == null, "nine Nazgûl arts on nine lines (a Moxfield export) count as 9: " + nine);
        String rats = legality(deck("K'rrik, Son of Yawgmoth", 40, "Relentless Rats", "Swamp"));
        LiveTests.check(rats == null, "40 Relentless Rats: any number is allowed: " + rats);
        String dw7 = legality(deck("Krenko, Mob Boss", 7, "Seven Dwarves", "Mountain"));
        LiveTests.check(dw7 == null, "7 Seven Dwarves is allowed: " + dw7);
        String dw8 = legality(deck("Krenko, Mob Boss", 8, "Seven Dwarves", "Mountain"));
        LiveTests.check(dw8 != null && dw8.contains("more than 7"), "8 Seven Dwarves is refused: " + dw8);
        String bolt = legality(deck("Krenko, Mob Boss", 2, "Lightning Bolt", "Mountain"));
        LiveTests.check(bolt != null && bolt.contains("more than 1"), "an ordinary card is still singleton (2 Lightning Bolt): " + bolt);
        // Standard Brawl has its own check (Formats): "up to N" used to be held to 1 copy there
        String brawl7 = Formats.legality("brawl", parse(deck60("Krenko, Mob Boss", 7, "Seven Dwarves", "Mountain")).deck(), true);
        LiveTests.check(brawl7 == null || !brawl7.contains("copy"), "Standard Brawl allows 7 Seven Dwarves (any other problem is about the card pool): " + brawl7);
        String brawl8 = Formats.legality("brawl", parse(deck60("Krenko, Mob Boss", 8, "Seven Dwarves", "Mountain")).deck(), true);
        LiveTests.check(brawl8 != null && brawl8.contains("more than 7 copies"), "Standard Brawl refuses 8 Seven Dwarves: " + brawl8);
    }

    static String deck60(String commander, int copies, String card, String basic) {
        return "1 " + commander + " *CMDR*\n" + copies + " " + card + "\n" + (59 - copies) + " " + basic + "\n";
    }

    /** Debug probe (only when named): what the import and Forge's own Commander check say for each case. */
    static void deckLimitsProbe() throws Exception {
        String[][] cases = { { "Sauron, the Dark Lord", "9", "Nazgûl", "Swamp" }, { "Sauron, the Dark Lord", "10", "Nazgûl", "Swamp" },
                { "Sauron, the Dark Lord", "9", "Nazgul", "Swamp" }, { "K'rrik, Son of Yawgmoth", "40", "Relentless Rats", "Swamp" },
                { "Krenko, Mob Boss", "8", "Seven Dwarves", "Mountain" }, { "Krenko, Mob Boss", "2", "Lightning Bolt", "Mountain" } };
        for (String[] c : cases) {
            DeckImport.Result r = parse(deck(c[0], Integer.parseInt(c[1]), c[2], c[3]));
            String fp = r.deck() == null ? "no deck" : String.valueOf(forge.deck.DeckFormat.Commander.getDeckConformanceProblem(r.deck()));
            System.out.println("  " + c[1] + " x " + c[2] + ": ok=" + r.ok() + " legality=" + r.legality() + " problems=" + r.problems() + " | Forge: " + fp);
        }
        // Moxfield-style: one line per art (Nazgûl has nine)
        StringBuilder arts = new StringBuilder("1 Sauron, the Dark Lord (LTR) 224 *CMDR*\n");
        for (String n : List.of("100", "551", "552", "553", "554", "555", "556", "557", "558")) arts.append("1 Nazgûl (LTR) ").append(n).append('\n');
        arts.append("90 Swamp\n");
        DeckImport.Result r = parse(arts.toString());
        System.out.println("  9 arts on 9 lines: ok=" + r.ok() + " legality=" + r.legality() + " problems=" + r.problems());
        // a deck file saved as Windows-1252 ("ANSI"), read the way the app reads your decks folder
        java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("ansi");
        java.nio.file.Files.write(dir.resolve("ansi.txt"), deck("Sauron, the Dark Lord", 9, "Nazgûl", "Swamp").getBytes(java.nio.charset.Charset.forName("windows-1252")));
        DeckTester.Config cfg = new DeckTester.Config();
        cfg.myDecks = dir.toString();
        try {
            forge.deck.Deck d = new DeckTester(cfg, new DeckTester.Progress()).resolve("ansi.txt", new java.util.Random(0));
            System.out.println("  ANSI file: main " + d.getMain().countAll() + " cards, Nazgûl " + d.getMain().countByName("Nazgûl") + ", legality " + forge.deck.DeckFormat.Commander.getDeckConformanceProblem(d));
        } catch (RuntimeException e) {
            System.out.println("  ANSI file: " + e);
        }
    }

    /** Debug probe (only when named): precons that hold a card on the Commander banned list. */
    static void bannedPreconsProbe() throws Exception {
        DeckTester.Config cfg = new DeckTester.Config();
        int n = 0;
        for (String p : LiveGame.preconNames()) {
            try {
                forge.deck.Deck d = new DeckTester(cfg, new DeckTester.Progress()).resolve("precon:" + p, new java.util.Random(0));
                List<String> b = HouseRules.banned("commander", d);
                if (!b.isEmpty()) { n++; System.out.println("  " + p + ": " + b); }
            } catch (RuntimeException e) { System.out.println("  " + p + ": " + e.getMessage()); }
        }
        System.out.println("  " + n + " of " + LiveGame.preconNames().size() + " precons hold a banned card; random pool size " + DeckTester.preconsWith("").size());
    }

    static void deckLimitsSeats() throws Exception {
        Path decks = Files.createTempDirectory("limit-seats");
        Files.writeString(decks.resolve("Nazgul Sauron.txt"), deck("Sauron, the Dark Lord", 9, "Nazgûl", "Swamp"));
        Files.writeString(decks.resolve("Rat Pack.txt"), deck("K'rrik, Son of Yawgmoth", 40, "Relentless Rats", "Swamp"));
        TesterServer s = AiVsAiTests.serverWith(decks, Files.createTempDirectory("limit-seats-results"));
        DeckTester.Config cfg = new DeckTester.Config();
        cfg.myDecks = decks.toString();
        cfg.seats.addAll(List.of("Nazgul Sauron.txt", "Rat Pack.txt", "random", "random"));
        JsonObject out = new JsonObject();
        JsonObject refused = TesterServer.checkSeats(cfg, "commander", out);
        LiveTests.check(refused == null, "Test vs AI's seat check accepts a Nazgûl deck and a Rats deck: " + out);
        DeckTester.Config cfg2 = new DeckTester.Config();
        cfg2.myDecks = decks.toString();
        cfg2.seats.addAll(List.of("Nazgul Sauron.txt", "Rat Pack.txt"));
        LiveTests.check(TesterServer.checkSeats(cfg2, "commander", new JsonObject(), true) == null, "so does a tournament's deck check");
        JsonObject chk = s.check(JsonParser.parseString("{\"text\":" + com.google.gson.JsonParser.parseString("\"" + deck("Sauron, the Dark Lord", 9, "Nazgûl", "Swamp").replace("\n", "\\n") + "\"")
                + ",\"format\":\"commander\"}").getAsJsonObject());
        LiveTests.check(chk.get("ok").getAsBoolean(), "the Deck Lab's /api/check accepts 9 Nazgûl: " + chk.get("problems"));
    }
}
