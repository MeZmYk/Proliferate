// mtg-ar bridge tests. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.LiveTests.check;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import forge.deck.DeckSection;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Paste a new list over a saved deck (fb-0045, DeckUpdate) and what an import leaves out (fb-0150). Registered in LiveTests.
 *   pasteListCompare      what changes: cards, counts, commander; nothing is saved
 *   pasteListUpdate       the old version stays as a dated copy, twice on one day too; .dck stays a Forge file; records stay
 *   pasteListRefused      unknown cards, no commander, an empty list, a file outside the folder: the deck is not changed
 *   pasteListLink         a deck link: say to paste the text
 *   importLeftOut         maybeboard / sideboard / tokens as each site exports them: not among the 100, and counted in one line
 *   importSideboardBlock  100 cards, a blank line, a few more: the sideboard
 */
final class PasteListTests {
    private PasteListTests() {}

    static final String ATRAXA = "Commander\n1 Atraxa, Praetors' Voice\n\n", LIST = ATRAXA + "Deck\n1 Sol Ring\n1 Naturalize\n97 Forest\n";

    /** A server of its own on an empty decks folder. */
    private static final class Srv {
        final Path dir = Files.createTempDirectory("pastelist"), res = Files.createTempDirectory("pastelist-res");
        final int port = OnlineTests.freePort();
        Srv() throws Exception { TesterServer.forHost(dir.toFile(), res.toFile(), LiveTests.bridge.resolve("web/tester.html").toFile(), OnlineTests.freePort(), null, null).start(port); }
        JsonObject post(String path, String... kv) throws Exception {
            JsonObject q = new JsonObject();
            for (int i = 0; i < kv.length; i += 2) q.addProperty(kv[i], kv[i + 1]);
            return JsonParser.parseString(HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                    .POST(HttpRequest.BodyPublishers.ofString(q.toString())).build(), HttpResponse.BodyHandlers.ofString()).body()).getAsJsonObject();
        }
        String read(String f) throws Exception { return Files.readString(dir.resolve(f)); }
        long files() throws Exception { try (var s = Files.list(dir)) { return s.filter(Files::isRegularFile).count(); } }
    }

    static void compare() throws Exception {
        Srv s = new Srv();
        Files.writeString(s.dir.resolve("Test.txt"), LIST);
        JsonObject c = s.post("/api/deck/compare", "file", "Test.txt", "text", "Commander\n1 Krenko, Mob Boss\n\nDeck\n1 Sol Ring\n1 Counterspell\n1 Atraxa, Praetors' Voice\n95 Forest\n\nMaybeboard\n1 Rhystic Study\n");
        System.out.println("  " + c);
        check(c.get("added").toString().equals("[{\"name\":\"Counterspell\",\"count\":1},{\"name\":\"Krenko, Mob Boss\",\"count\":1}]"), "added: " + c.get("added"));
        check(c.get("removed").toString().equals("[{\"name\":\"Forest\",\"count\":2},{\"name\":\"Naturalize\",\"count\":1}]"), "removed: " + c.get("removed"));
        check(c.get("before").getAsInt() == 100 && c.get("after").getAsInt() == 99, "sizes, without the maybeboard");
        check(c.get("commandersBefore").toString().contains("Atraxa") && c.get("commandersAfter").toString().equals("[\"Krenko, Mob Boss\"]"), "the commander changed");
        check(c.get("format").getAsString().equals("commander") && s.files() == 1 && s.read("Test.txt").equals(LIST), "nothing is saved");
        Files.writeString(s.dir.resolve("Sixty.txt"), "4 Lightning Bolt\n56 Mountain\n\nSideboard\n2 Pyroblast\n");
        c = s.post("/api/deck/compare", "file", "Sixty.txt", "text", "4 Lightning Bolt\n56 Mountain\n\nSideboard\n2 Pyroblast\n1 Naturalize\n");
        check(c.get("format").getAsString().equals("constructed") && c.get("removed").toString().equals("[]")
                && c.get("added").toString().equals("[{\"name\":\"Naturalize\",\"count\":1,\"side\":true}]"), "a 60-card deck's sideboard counts too: " + c);
    }

    static void update() throws Exception {
        Srv s = new Srv();
        Files.writeString(s.dir.resolve("Test.txt"), LIST);
        String two = LIST.replace("1 Naturalize", "1 Counterspell"), three = two.replace("1 Sol Ring", "1 Cultivate");
        String copy = s.post("/api/deck/compare", "file", "Test.txt", "text", "").get("copy").getAsString();
        check(copy.matches("Test \\(before [A-Z][a-z]{2} \\d{1,2}\\)\\.txt"), "a dated name: " + copy);
        JsonObject a = s.post("/api/deck/update", "file", "Test.txt", "text", two, "format", "commander");
        check(a.get("ok").getAsBoolean() && a.get("file").getAsString().equals("Test.txt") && a.get("copy").getAsString().equals(copy), "updated under its own name: " + a);
        check(s.read("Test.txt").equals(two) && s.read(copy).equals(LIST), "the new list, and the old one in the copy");
        a = s.post("/api/deck/update", "file", "Test.txt", "text", three, "format", "commander");
        String copy2 = a.get("copy").getAsString();
        check(!copy2.equals(copy) && s.read(copy).equals(LIST) && s.read(copy2).equals(two) && s.read("Test.txt").equals(three), "a second time that day: the first copy stays: " + copy2);
        check(copy2.replace(".txt", "").equals(AppServer.cleanDeckName(copy2)), "the copy's name is one the app itself accepts");

        String dck = "[metadata]\nName=Forge\n[Commander]\n1 Atraxa, Praetors' Voice\n[Main]\n1 Sol Ring\n98 Forest\n";
        Files.writeString(s.dir.resolve("Forge.dck"), dck);
        a = s.post("/api/deck/update", "file", "Forge.dck", "text", two, "format", "commander");
        DeckImport.Result r = DeckImport.read(s.dir.resolve("Forge.dck").toFile(), true);
        check(r.ok() && r.deck().getMain().countAll() == 99 && r.deck().getMain().toString().contains("Counterspell") && s.read(a.get("copy").getAsString()).equals(dck), "a .dck stays one: " + a + r.problems());

        String lng = "A".repeat(80) + ".txt";
        Files.writeString(s.dir.resolve(lng), LIST);
        a = s.post("/api/deck/update", "file", lng, "text", two, "format", "commander");
        check(a.get("ok").getAsBoolean() && a.get("copy").getAsString().contains("(before ") && a.get("copy").getAsString().length() <= 84, "a very long name: " + a);
    }

    static void refused() throws Exception {
        Srv s = new Srv();
        Files.writeString(s.dir.resolve("Test.txt"), LIST);
        for (String[] t : new String[][] {{LIST + "1 Notacard Atall\n", "Notacard Atall"}, {"1 Sol Ring\n99 Forest\n", "no commander"}, {"  ", "empty"}, {"https://moxfield.com/decks/abc", "link"}}) {
            JsonObject a = s.post("/api/deck/update", "file", "Test.txt", "text", t[0], "format", "commander");
            check(!a.get("ok").getAsBoolean() && a.get("error").getAsString().contains(t[1]) && !a.has("copy"), t[1] + ": " + a);
        }
        for (String f : List.of("../Test.txt", "Other.txt", "")) check(s.post("/api/deck/update", "file", f, "text", LIST, "format", "commander").get("error").getAsString().startsWith("no such deck file"), "no such file: " + f);
        check(s.files() == 1 && s.read("Test.txt").equals(LIST), "the deck is untouched and there is no copy");
    }

    static void link() {
        for (String t : List.of("https://archidekt.com/decks/123/my_deck", "moxfield.com/decks/abc-DEF", "www.moxfield.com/decks/abc\n")) {
            DeckImport.Result r = DeckImport.parse("t", t, true);
            check(!r.ok() && r.problems().equals(List.of(DeckImport.ONLY_LINK)), t.trim() + ": " + r.problems());
        }
        DeckImport.Result r = DeckImport.parse("t", "https://archidekt.com/decks/123/my_deck\n" + LIST, true);
        check(r.ok() && r.problems().isEmpty(), "a link above a real list is ignored, as before: " + r.problems());
    }

    private static void left(String what, String text, boolean commander, int main, int side, String want) {
        DeckImport.Result r = DeckImport.parse("t", text, commander);
        int s = r.parsed().has(DeckSection.Sideboard) ? r.parsed().get(DeckSection.Sideboard).countAll() : 0;
        check(r.ok() && r.parsed().getMain().countAll() == main && s == side && java.util.Objects.equals(r.leftOut(), want),
                what + ": main " + r.parsed().getMain().countAll() + ", sideboard " + s + ", " + r.leftOut() + " " + r.problems());
    }

    static void leftOut() {
        String deck = "1 Sol Ring\n98 Forest\n";
        left("Moxfield", ATRAXA + "Deck\n" + deck + "\nSideboard\n1 Naturalize\n2 Duress\n\nConsidering\n1 Opt\n\nMaybeboard\n3 Shock\n\nTokens\n1 Elf Warrior\n", true, 99, 3, "Left out: 4 maybeboard cards, 3 sideboard cards, 1 token");
        left("Archidekt", "1x Atraxa, Praetors' Voice (2x2) 190 [Commander{top}]\n1x Sol Ring (cmr) 472 [Ramp] ^Have,#37d67a^\n98x Forest (cmr) 510 [Land]\n1x Opt (dom) 60 [Maybeboard{noDeck}{noPrice},Ramp] ^Want,#aabbcc^\n"
                + "2x Shock (m21) 159 *F* [Maybeboard{noDeck}{noPrice}]\n1x Naturalize (m19) 190 [Sideboard{noDeck}]\n1x Duress (m19) 94 [Ideas{noDeck}]\n1x Cultivate (m21) 177 [Maybeboard]\n", true, 99, 0,
                "Left out: 4 maybeboard cards, 1 other card, 1 sideboard card");
        left("Deckstats", "//Main\n1 [2X2#190] Atraxa, Praetors' Voice # !Commander\n" + deck + "\n//Sideboard\nSB: 1 [M19#190] Naturalize\n\n//Maybeboard\n1 Opt\n", true, 99, 1, "Left out: 1 maybeboard card, 1 sideboard card");
        left("ManaBox", "// COMMANDER\n1 Atraxa, Praetors' Voice (2X2) 190\n\n// MAINBOARD\n" + deck + "\n// SIDEBOARD\n1 Naturalize (M19) 190\n\n// MAYBEBOARD\n1 Opt (DOM) 60\n", true, 99, 1, "Left out: 1 maybeboard card, 1 sideboard card");
        left("TappedOut", "1x Atraxa, Praetors' Voice (2X2) *CMDR*\n" + deck + "\nSideboard:\n1x Naturalize\n\nMaybeboard:\n7x Opt\n", true, 99, 1, "Left out: 7 maybeboard cards, 1 sideboard card");
        left("MTGO lines", ATRAXA + deck + "SB: 2 Naturalize\nSB: 1 Duress\n", true, 99, 3, "Left out: 3 sideboard cards");
        left("a companion is not left out", ATRAXA + "Companion\n1 Kaheera, the Orphanguard\n\nDeck\n" + deck, true, 99, 1, null);
        left("a plain list", LIST, true, 99, 0, null);
        String sixty = "4 Lightning Bolt\n56 Mountain\n";
        left("60 cards, headings", "Deck\n" + sixty + "\nSideboard\n3 Pyroblast\n\nMaybeboard\n1 Opt\n", false, 60, 3, "Left out: 1 maybeboard card");
        left("60 cards, Archidekt", "4x Lightning Bolt (m10) 146 [Burn]\n56x Mountain [Land]\n3x Pyroblast (ice) 213 [Sideboard{noDeck}{noPrice}]\n1x Opt [Maybeboard{noDeck}]\n", false, 60, 3, "Left out: 1 maybeboard card");
        JsonObject q = new JsonObject();
        q.addProperty("text", ATRAXA + "Deck\n" + deck + "\nMaybeboard\n7 Opt\n");
        check(TesterServer.check(q).get("leftOut").getAsString().equals("Left out: 7 maybeboard cards"), "the deck check carries it");
        q.addProperty("text", ATRAXA + "Deck\n" + deck + "\nSideboard\n1 Lightning Bolt\n1 Sol Ring\n1 Opt\n");
        check(TesterServer.check(q).getAsJsonArray("issues").isEmpty(), "a sideboard card of another colour, or one that is in the deck too, is no problem: " + TesterServer.check(q).get("issues"));
    }

    static void sideboardBlock() {
        String side = "\n1 Naturalize\n1 Duress\n1 Opt\n", want = "Left out: 3 sideboard cards";
        left("commander first", "1 Atraxa, Praetors' Voice\n\n1 Sol Ring\n98 Forest\n" + side, true, 99, 3, want);
        left("commander marked", "1 Atraxa, Praetors' Voice *CMDR*\n1 Sol Ring\n98 Forest\n" + side, true, 99, 3, want);
        left("commander after the 99", "1 Sol Ring\n98 Forest\n\n1 Atraxa, Praetors' Voice\n" + side, true, 99, 3, want);
        left("a legend in the sideboard", "1 Atraxa, Praetors' Voice\n\n1 Sol Ring\n98 Forest\n\n1 Krenko, Mob Boss\n", true, 99, 1, "Left out: 1 sideboard card");
        left("groups that make 100 stay the deck", "1 Atraxa, Praetors' Voice\n\n1 Sol Ring\n\n90 Forest\n\n8 Island\n", true, 99, 0, null);
        left("MTGO, the commander last", "1 Sol Ring\n98 Forest\n\n1 Atraxa, Praetors' Voice\n", true, 99, 0, null);
    }
}
