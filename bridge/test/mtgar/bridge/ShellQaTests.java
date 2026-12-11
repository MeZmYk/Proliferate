// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.LiveTests.check;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import com.google.gson.JsonObject;

import forge.deck.DeckSection;

/**
 * R14 shell audit (docs/QA-R14/shell.md): deck lists pasted in the formats people really use (DeckImport), and the
 * deck-file routes (AppServer save / rename / delete / restore) refusing every name that could reach outside the
 * decks folder. No game, no network; deck files only in a temporary folder.
 */
final class ShellQaTests {
    private ShellQaTests() {}

    private static final String CMDR = "Commander\n1 The Wise Mothman\nDeck\n";

    /** DeckImport: export formats and messy text (each case was a failure before R14). */
    static void importFormats() throws Exception {
        LiveGame.initForge();
        // MTGO .dec sideboard lines
        DeckImport.Result sb = DeckImport.parse("sb", "4 Llanowar Elves\n56 Forest\nSB: 2 Naturalize\n", false);
        check(sb.ok() && sb.deck().get(DeckSection.Sideboard).countAll() == 2 && sb.deck().getMain().countAll() == 60, "MTGO \"SB:\" lines go to the sideboard: " + sb.problems());
        // count after the name
        DeckImport.Result trail = DeckImport.parse("t", CMDR + "Sol Ring x1\nArcane Signet (x1)\nForest x 97\n", true);
        check(trail.ok() && trail.deck().getMain().countAll() == 99, "\"Card x1\" counts: " + trail.problems());
        // type groups between cards, with blank lines between them (no Deck line after the commander)
        DeckImport.Result cats = DeckImport.parse("c", "Commander (1)\n1 The Wise Mothman\n\nCreatures (1)\n1 Llanowar Elves\n\nLands (98)\n98 Forest\n", true);
        check(cats.ok() && cats.deck().getCommanders().size() == 1 && cats.deck().getMain().countAll() == 99, "\"Creatures (n)\" groups are Main deck cards: " + cats.problems());
        // Commander, blank line, the 99 (no Deck line)
        DeckImport.Result blank = DeckImport.parse("b", "Commander\n1 The Wise Mothman\n\n1 Sol Ring\n98 Forest\n", true);
        check(blank.ok() && blank.deck().getCommanders().size() == 1 && blank.deck().getMain().countAll() == 99, "a blank line ends the Commander section: " + blank.problems());
        // Deckstats comments and commander marker, TappedOut *F-Etch*
        DeckImport.Result ds = DeckImport.parse("d", "//Main\n1 Sol Ring # ramp\n1 Arcane Signet *F-Etch*\n97 Forest\n1 The Wise Mothman # !Commander\n", true);
        check(ds.ok() && ds.deck().getCommanders().size() == 1 && ds.deck().getMain().countAll() == 99, "Deckstats \"# !Commander\" and \"# comment\": " + ds.problems());
        // Archidekt maybeboard category is not part of the deck
        DeckImport.Result archi = DeckImport.parse("a", "1x The Wise Mothman [Commander{top}]\n1x Sol Ring [Ramp]\n1x Cultivate [Maybeboard{noDeck}{noPrice},Ramp]\n98x Forest\n", true);
        check(archi.ok() && archi.deck().getMain().countAll() == 99 && !archi.deck().getMain().toString().contains("Cultivate"), "Archidekt {noDeck} cards are skipped: " + archi.deck().getMain());
        // byte-order mark, no-break spaces, the AE ligature
        DeckImport.Result odd = DeckImport.parse("o", "\uFEFFCommander\n1\u00A0The Wise Mothman\nDeck\n1\u00A0Sol Ring\n1 \u00C6ther Vial\n97 Forest\n", true);
        check(odd.ok() && odd.deck().getMain().countAll() == 99, "BOM, no-break spaces and \u00C6 are read: " + odd.problems());
        // companion stays outside the 100
        DeckImport.Result comp = DeckImport.parse("cp", "Companion\n1 Jegantha, the Wellspring\n" + CMDR + "99 Forest\n", true);
        check(comp.ok() && comp.deck().getMain().countAll() == 99 && comp.deck().get(DeckSection.Sideboard).countAll() == 1, "a companion goes to the sideboard: " + comp.problems());
        // a Commander list checked as Constructed counts its commander
        DeckImport.Result asCon = DeckImport.parse("k", CMDR + "59 Forest\n", false);
        check(asCon.ok() && asCon.deck().getMain().countAll() == 60, "Constructed: the commander is one more card: " + asCon.legality());
        // a silly count is a clear problem, not a server error
        DeckImport.Result huge = DeckImport.parse("h", CMDR + "99999999999 Forest\n", true);
        check(!huge.ok() && huge.problems().toString().contains("more than any deck can hold"), "huge count: " + huge.problems());
        // a list with no playable cards says why
        DeckImport.Result zero = DeckImport.parse("z", CMDR + "0 Sol Ring\n", true);
        check(!zero.ok() && zero.problems().toString().contains("no cards in the deck"), "empty deck explained: " + zero.problems());
        // many unknown names: still answered quickly (suggestions only for the first 30)
        StringBuilder junk = new StringBuilder(CMDR);
        for (int i = 0; i < 120; i++) junk.append("1 Notacard").append(i).append('\n');
        long t0 = System.currentTimeMillis();
        DeckImport.Result many = DeckImport.parse("j", junk.toString(), true);
        long ms = System.currentTimeMillis() - t0;
        check(!many.ok() && many.problems().size() >= 120 && ms < 20000, "120 unknown names in " + ms + " ms");

        // R15 screens-firstrun (docs/QA-R14/review-screens-firstrun.md): lists without section lines, in blocks
        String spells = "1 Sol Ring\n1 Arcane Signet\n1 Llanowar Elves\n", lands = "96 Forest\n";
        DeckImport.Result top = DeckImport.parse("r1", "1 The Wise Mothman\n\n" + spells + lands, true);
        check(top.ok() && top.deck().getCommanders().size() == 1 && top.deck().getMain().countAll() == 99, "commander, blank line, the 99: " + top.problems());
        DeckImport.Result groups = DeckImport.parse("r2", "1 The Wise Mothman\n\n" + spells + "\n" + lands, true);
        check(groups.ok() && groups.deck().getCommanders().size() == 1 && groups.deck().getMain().countAll() == 99, "commander, then blocks: " + groups.problems());
        DeckImport.Result tail = DeckImport.parse("r3", spells + "\n" + lands + "\n1 The Wise Mothman\n", true);
        check(tail.ok() && tail.deck().getCommanders().size() == 1 && tail.deck().getMain().countAll() == 99, "blocks, then the commander (MTGO): " + tail.problems());
        DeckImport.Result notCmd = DeckImport.parse("r4", "1 Sol Ring\n\n1 Arcane Signet\n1 Llanowar Elves\n96 Forest\n1 The Wise Mothman\n", true);
        check(!notCmd.ok() && notCmd.deck() == null && notCmd.parsed().getMain().countAll() == 100, "a first block that cannot lead stays in the deck (pick the commander): " + notCmd.parsed().getMain().countAll());
        DeckImport.Result mtgoCon = DeckImport.parse("r5", "4 Llanowar Elves\n56 Forest\n\n2 Naturalize\n", false);
        check(mtgoCon.ok() && mtgoCon.deck().getMain().countAll() == 60 && mtgoCon.deck().get(DeckSection.Sideboard).countAll() == 2, "Constructed: deck, blank line, sideboard");
        DeckImport.Result conGroups = DeckImport.parse("r6", "4 Llanowar Elves\n32 Grizzly Bears\n\n24 Forest\n", false);
        check(conGroups.ok() && conGroups.deck().getMain().countAll() == 60, "Constructed: blocks of a 60-card list stay in the deck");
        // bullets, dividers, a link, custom group headings, About Face, spreadsheet columns
        DeckImport.Result misc = DeckImport.parse("r7", "https://www.moxfield.com/decks/abc\nCommander:\n- 1 The Wise Mothman\n-----\nRamp (2)\n* 1 Sol Ring\n\u2022 1x Arcane Signet\n\nMana Base (96)\n1\tAbout Face\tULG\n95 Forest\n", true);
        check(misc.ok() && misc.deck().getCommanders().size() == 1 && misc.deck().getMain().countAll() == 98 && misc.deck().getMain().toString().contains("About Face"),
                "bullets, a divider, a link, \"Ramp (2)\" headings, About Face, tab columns: " + misc.problems());
        // MTGO .dek (XML): cards and the sideboard commander are read, other tags skipped; a line of only tags is no error
        DeckImport.Result dek = DeckImport.parse("r8", "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<Deck xmlns:xsd=\"http://www.w3.org/2001/XMLSchema\">\n<NetDeckID>0</NetDeckID>\n"
                + "<Cards CatID=\"1\" Quantity=\"1\" Sideboard=\"false\" Name=\"Sol Ring\" />\n<Cards CatID=\"2\" Quantity=\"98\" Sideboard=\"false\" Name=\"Forest\" />\n"
                + "<Cards CatID=\"3\" Quantity=\"1\" Sideboard=\"true\" Name=\"The Wise Mothman\" />\n</Deck>\n1 <b>\n", true);
        check(dek.ok() && dek.deck().getCommanders().size() == 1 && dek.deck().getMain().countAll() == 99, "MTGO .dek XML: " + dek.problems());
        // each known line says its section (the Deck Lab leaves sideboard / companion cards out of counts and hands)
        DeckImport.Result sec = DeckImport.parse("r9", CMDR + "1 Sol Ring\n98 Forest\n\nSideboard\n1 Naturalize\n", true);
        String secs = sec.lines().toString();
        check(secs.contains("\"name\":\"Naturalize\",\"section\":\"sideboard\"") && secs.contains("\"name\":\"The Wise Mothman\",\"section\":\"commander\"")
                && secs.contains("\"name\":\"Sol Ring\",\"section\":\"main\""), "line sections: " + secs);
        String dekSecs = dek.lines().toString();
        check(dekSecs.contains("\"name\":\"The Wise Mothman\",\"section\":\"commander\"") && top.lines().toString().contains("\"name\":\"The Wise Mothman\",\"section\":\"commander\""),
                "sections follow the commander found at the end: " + dekSecs);
    }

    /** AppServer deck routes: hostile names never leave the decks folder; friendly names survive. */
    static void deckRoutes() throws Exception {
        Path dir = Files.createTempDirectory("r14-shell-decks");
        Path outside = dir.getParent().resolve(dir.getFileName() + "-outside.txt");
        try {
            AppServer app = new AppServer(dir.toFile(), LiveTests.bridge.resolve("web"), 7969);
            String text = CMDR + "99 Forest\n";
            for (String bad : new String[] {"../" + outside.getFileName(), "..\\x", "C:\\Windows\\x", "C:/x", "\\\\127.0.0.1\\c$\\x", "/etc/x", "a/../../b"}) {
                JsonObject r = app.saveDeck(save(bad, text));
                String file = r.has("file") ? r.get("file").getAsString() : "";
                check(!file.contains("/") && !file.contains("\\") && !file.contains(":") && !file.startsWith("."), "save \"" + bad + "\" stays inside: " + r);
            }
            check(!Files.exists(outside), "nothing written next to the decks folder");
            for (String dev : new String[] {"CON", "nul", "Aux.v2", "COM1", "lpt9"}) {
                JsonObject r = app.saveDeck(save(dev, text));
                check(r.has("ok") && r.get("ok").getAsBoolean() && r.get("file").getAsString().toLowerCase().contains(" deck"), "Windows device name \"" + dev + "\" saved under a usable name: " + r);
            }
            JsonObject acc = app.saveDeck(save("J\u00F6tun Gr\u00FCnt \uD83D\uDD25", text));
            check(acc.get("ok").getAsBoolean() && acc.get("file").getAsString().equals("J\u00F6tun Gr\u00FCnt.txt"), "accents kept, emoji dropped: " + acc);
            check(Files.readString(dir.resolve("J\u00F6tun Gr\u00FCnt.txt"), StandardCharsets.UTF_8).equals(text), "the accented file reads back");
            // rename / delete / restore refuse paths
            for (String bad : new String[] {"../x.txt", "..\\x.txt", "C:\\x.txt", ".trash", "sub/x.txt"}) {
                check(!app.renameDeck(ren(bad, "y")).get("ok").getAsBoolean(), "rename from \"" + bad + "\" refused");
                JsonObject del = new JsonObject();
                del.addProperty("file", bad);
                check(!app.deleteDeck(del).get("ok").getAsBoolean(), "delete \"" + bad + "\" refused");
            }
            JsonObject res = new JsonObject();
            res.addProperty("trashed", "20261210-000000__../../x.txt");
            check(!app.restoreDeck(res).get("ok").getAsBoolean(), "restore with a path refused");
            JsonObject r2 = app.renameDeck(ren("J\u00F6tun Gr\u00FCnt.txt", "../../escape"));
            check(r2.get("ok").getAsBoolean() && !r2.get("file").getAsString().contains("/") && Files.exists(dir.resolve(r2.get("file").getAsString())), "rename to a path stays inside: " + r2);
        } finally {
            try (var s = Files.walk(dir)) { s.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete()); }
            Files.deleteIfExists(outside);
        }
    }

    private static JsonObject save(String name, String text) {
        JsonObject o = new JsonObject();
        o.addProperty("name", name);
        o.addProperty("text", text);
        return o;
    }

    private static JsonObject ren(String from, String to) {
        JsonObject o = new JsonObject();
        o.addProperty("from", from);
        o.addProperty("to", to);
        return o;
    }
}
