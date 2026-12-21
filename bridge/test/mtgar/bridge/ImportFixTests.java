// Proliferate import fixes (0.2.4). GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import forge.deck.DeckSection;

/**
 * 0.2.4 import fixes, one check per fix (findings in reports/audit-0.2.4/import/IMPORT-AUDIT.md):
 * A1 companion in an MTGO sideboard, A2 Archidekt "commander" categories, A3 headings, A4 "x1" and prices, A5 "Name "
 * lines, A6 ANSI / UTF-16 files, A7 .dck cards Forge lacks, B1 Seven Dwarves / Nazgul, B2 a lone Background, C1 flavour
 * names (Secret Lair, Crimson Vow Dracula names, Godzilla), unknown / too-new cards (honest note, no unrelated
 * suggestions, typos keep theirs, "# left out" lines), D2 the AI-ignored cards (aiSkips) for pasted lists and precons.
 *
 * Run: cwd engine/forge/forge-run, java -cp "bridge/build-importaudit;forge jar" mtgar.bridge.ImportFixTests [SCRYFALL_INDEX.json.gz]
 * Exit code = failures.
 */
public final class ImportFixTests {
    private ImportFixTests() {}

    static int fails = 0, passes = 0;

    static void check(boolean ok, String what) {
        if (ok) passes++; else fails++;
        System.out.println((ok ? "PASS  " : "FAIL  ") + what);
    }

    static JsonObject chk(String text) { return chk(text, "commander"); }
    static JsonObject chk(String text, String fmt) {
        JsonObject req = new JsonObject();
        req.addProperty("text", text);
        req.addProperty("format", fmt);
        return TesterServer.check(req);
    }
    static List<String> cmds(JsonObject r) { List<String> o = new ArrayList<>(); r.getAsJsonArray("commanders").forEach(e -> o.add(e.getAsString())); return o; }
    static List<String> kinds(JsonObject r) { List<String> o = new ArrayList<>(); r.getAsJsonArray("issues").forEach(e -> o.add(e.getAsJsonObject().get("kind").getAsString())); return o; }
    static JsonObject bad(JsonObject r) { for (JsonElement e : r.getAsJsonArray("lines")) if (!e.getAsJsonObject().get("ok").getAsBoolean()) return e.getAsJsonObject(); return null; }
    static int nBad(JsonObject r) { int n = 0; for (JsonElement e : r.getAsJsonArray("lines")) if (!e.getAsJsonObject().get("ok").getAsBoolean()) n++; return n; }
    static String nameOf(JsonObject r, String typed) {
        for (JsonElement e : r.getAsJsonArray("lines")) { JsonObject o = e.getAsJsonObject(); if (o.get("typed").getAsString().equals(typed)) return o.has("name") ? o.get("name").getAsString() : null; }
        return null;
    }
    static String basics(String c, int n) { return ImportAuditFormats.basics(c, n); }

    public static void main(String[] args) throws Exception {
        LiveGame.initForge();
        Path tmp = Files.createTempDirectory("importfix");
        ScryfallBulk.resetForTests(null);   // no Scryfall index first

        // A1: MTGO sideboard with commander + companion
        JsonObject a1 = chk("1 Sol Ring\n" + basics("WUBG", 98) + "\nSIDEBOARD:\n1 Atraxa, Praetors' Voice\n1 Kaheera, the Orphanguard\n");
        check(cmds(a1).equals(List.of("Atraxa, Praetors' Voice")) && a1.get("mainCards").getAsInt() == 99 && kinds(a1).isEmpty()
                && a1.getAsJsonArray("lines").toString().contains("\"name\":\"Kaheera, the Orphanguard\",\"section\":\"sideboard\""), "A1 companion in an MTGO sideboard stays the companion: " + cmds(a1) + " " + kinds(a1));
        JsonObject a1b = chk("1 Sol Ring\n" + basics("WUBG", 97) + "\nSIDEBOARD:\n1 Thrasios, Triton Hero\n1 Tymna the Weaver\n");
        check(cmds(a1b).size() == 2, "A1 a real partner pair in the sideboard is still both commanders");
        // A2
        JsonObject a2 = chk("1x Atraxa, Praetors' Voice [Commander{top}]\n1x Deepglow Skate [Commander Synergy]\n1x Sol Ring [Ramp,Commander Staples]\n" + basics("WUBG", 97));
        check(cmds(a2).equals(List.of("Atraxa, Praetors' Voice")) && kinds(a2).isEmpty(), "A2 only the [Commander] category marks a commander: " + cmds(a2));
        JsonObject a2b = chk("1x Atraxa, Praetors' Voice [Legend,Commander{top}]\n1x Sol Ring [Ramp]\n" + basics("WUBG", 98));
        check(cmds(a2b).equals(List.of("Atraxa, Praetors' Voice")), "A2 [Legend,Commander{top}] still marks the commander");
        // A3
        JsonObject a3 = chk("Commander\n1 Wilson, Refined Grizzly\nBackground\n1 Raised by Giants\nMain Deck\n1 Sol Ring\n" + basics("G", 97)
                + "\nAttractions\n1 Balloon Stand\nStickers\n1 Ancestral Hot Dog Minotaur\nContraptions\n1 Bee-Bee Gun\n");
        check(nBad(a3) == 0 && cmds(a3).size() == 2 && a3.get("ok").getAsBoolean() && kinds(a3).isEmpty(), "A3 Main Deck / Background / Attractions / Stickers / Contraptions headings: " + kinds(a3));
        JsonObject a3b = chk("Commander\n1 Thrasios, Triton Hero\nPartner\n1 Tymna the Weaver\nDeck\n1 Sol Ring\n" + basics("WUBG", 97));
        check(cmds(a3b).size() == 2 && nBad(a3b) == 0, "A3 a Partner heading");
        // A4
        JsonObject a4 = chk("Commander\n1 Atraxa, Praetors' Voice\nDeck\nx1 Sol Ring\n1 Arcane Signet $1.49\n1 Command Tower 0,25 \u20AC\n1 Cultivate \u00A30.30\n" + basics("WUBG", 95));
        check(nBad(a4) == 0 && a4.get("mainCards").getAsInt() == 99, "A4 'x1' and pasted prices are read: " + bad(a4));
        // A5
        JsonObject a5 = chk("About\nName Name Sticker Deck\n\nCommander\n1 Atraxa, Praetors' Voice\nDeck\nName Sticker Goblin\n" + basics("WUBG", 98));
        check(nBad(a5) == 0 && "\"Name Sticker\" Goblin".equals(nameOf(a5, "Name Sticker Goblin")) && a5.get("lines").getAsJsonArray().size() == 6,
                "A5 Arena's Name line skipped; a 'Name ...' card line is read (\"Name Sticker\" Goblin), not dropped: " + a5.get("lines"));
        // A6
        String list = "Commander\n1 Atraxa, Praetors' Voice\nDeck\n1 Lim-D\u00FBl's Vault\n1 \u00C6ther Vial\n" + basics("WUBG", 97);
        Path ansi = tmp.resolve("ansi.txt");
        Files.write(ansi, list.getBytes(Charset.forName("windows-1252")));
        DeckImport.Result r6 = DeckImport.read(ansi.toFile(), true);
        check(r6.ok() && r6.deck().getMain().toString().contains("Vault"), "A6 an ANSI (Windows-1252) file reads: " + r6.problems());
        Path u16 = tmp.resolve("u16.txt");
        byte[] body = list.getBytes(StandardCharsets.UTF_16LE), bom = new byte[body.length + 2];
        bom[0] = (byte) 0xFF; bom[1] = (byte) 0xFE;
        System.arraycopy(body, 0, bom, 2, body.length);
        Files.write(u16, bom);
        DeckImport.Result r6b = DeckImport.read(u16.toFile(), true);
        check(r6b.ok(), "A6 a UTF-16 (Notepad 'Unicode') file reads: " + r6b.problems());
        Path u8 = tmp.resolve("u8.txt");
        Files.writeString(u8, list, StandardCharsets.UTF_8);
        check(DeckImport.read(u8.toFile(), true).ok(), "A6 a UTF-8 file still reads");
        // A7
        Path dck = tmp.resolve("x.dck");
        Files.writeString(dck, "[metadata]\nName=X\n[Commander]\n1 Atraxa, Praetors' Voice\n[Main]\n1 Muad'Dib, Prophet Foretold|SLD\n1 Sol Ring\n" + basics("WUBG", 97), StandardCharsets.UTF_8);
        DeckImport.Result r7 = DeckImport.read(dck.toFile(), true);
        check(!r7.ok() && r7.problems().toString().contains("Muad'Dib"), "A7 a .dck card Forge lacks is a problem (deck not started with a blank card): " + r7.problems());
        check(r7.parsed() != null && DeckImport.toText(r7.parsed()).contains("Muad'Dib"), "A7 the paste box text keeps the line, so the editor shows it");
        // B1
        JsonObject b1 = chk("Commander\n1 Sauron, the Dark Lord\nDeck\n7 Seven Dwarves\n9 Nazg\u00FBl\n" + basics("UBR", 83));
        check(!kinds(b1).contains("copies"), "B1 7 Seven Dwarves and 9 Nazgul are legal: " + kinds(b1));
        JsonObject b1b = chk("Commander\n1 Sauron, the Dark Lord\nDeck\n8 Seven Dwarves\n10 Nazg\u00FBl\n" + basics("UBR", 81));
        check(kinds(b1b).contains("copies") && b1b.get("issues").toString().contains("at most 7") && b1b.get("issues").toString().contains("at most 9"), "B1 8 / 10 are flagged with their limits");
        // B2
        JsonObject b2 = chk("Commander\n1 Raised by Giants\nDeck\n1 Sol Ring\n" + basics("G", 98));
        check(kinds(b2).contains("commander") && b2.get("issues").toString().contains("Background"), "B2 a lone Background is a commander issue: " + kinds(b2));
        JsonObject b2b = chk("Commander\n1 Wilson, Refined Grizzly\n1 Raised by Giants\nDeck\n1 Sol Ring\n" + basics("G", 97));
        check(kinds(b2b).isEmpty(), "B2 a commander + Background is still legal");
        // C1 flavour names
        JsonObject c1 = chk("Commander\n1 Atraxa, Praetors' Voice\nDeck\n1 Optimus Prime\n1 Dwight Schrute, Hay King\n1 Abraham Van Helsing\n1 Godzilla, Doom Inevitable\n1 Mothra, Supersonic Queen\n1 Rick, Steadfast Leader\n" + basics("WUBG", 93));
        check(nBad(c1) == 0, "C1 flavour names resolve: unknown " + bad(c1));
        check("Darksteel Colossus".equals(nameOf(c1, "Optimus Prime")) && "Heliod, Sun-Crowned".equals(nameOf(c1, "Dwight Schrute, Hay King"))
                && "Savior of Ollenbock".equals(nameOf(c1, "Abraham Van Helsing")) && "Yidaro, Wandering Monster".equals(nameOf(c1, "Godzilla, Doom Inevitable"))
                && "Luminous Broodmoth".equals(nameOf(c1, "Mothra, Supersonic Queen")), "C1 to the right cards (Secret Lair, Crimson Vow Dracula, Godzilla)");
        check(DeckImportFlavorNames.size() > 500, "C1 alias table loaded: " + DeckImportFlavorNames.size());
        // unknown and too-new cards
        JsonObject u = chk("Commander\n1 Atraxa, Praetors' Voice\nDeck\n1 Muad'Dib, Prophet Foretold\n1 Sol Rnig\n1 Llanowar Elfs\n1 Wise Mothman\n" + basics("WUBG", 95));
        JsonObject muad = null, sol = null, elf = null, moth = null;
        for (JsonElement e : u.getAsJsonArray("lines")) {
            JsonObject o = e.getAsJsonObject();
            String t = o.get("typed").getAsString();
            if (t.startsWith("Muad")) muad = o; else if (t.startsWith("Sol")) sol = o; else if (t.startsWith("Llan")) elf = o; else if (t.startsWith("Wise")) moth = o;
        }
        check(muad != null && muad.getAsJsonArray("suggestions").isEmpty() && muad.get("note").getAsString().contains("no card called"), "unknown name: no unrelated suggestions, a plain note: " + muad);
        check(sol != null && sol.getAsJsonArray("suggestions").size() > 0 && sol.getAsJsonArray("suggestions").get(0).getAsString().equals("Sol Ring"), "a typo keeps its suggestion (Sol Ring)");
        check(elf != null && elf.getAsJsonArray("suggestions").get(0).getAsString().equals("Llanowar Elves"), "a typo keeps its suggestion (Llanowar Elves)");
        check(moth == null || (moth.getAsJsonArray("suggestions").size() > 0 && moth.getAsJsonArray("suggestions").toString().contains("The Wise Mothman")), "a partial name keeps its suggestion (The Wise Mothman): " + moth);
        JsonObject left = chk("Commander\n1 Atraxa, Praetors' Voice\nDeck\n# left out (the game cannot play it): 1 Muad'Dib, Prophet Foretold\n1 Sol Ring\n" + basics("WUBG", 98));
        check(left.get("ok").getAsBoolean() && nBad(left) == 0, "'Play without these cards' (the line as a # left out comment): the deck can start");
        if (args.length > 0) {   // with the app's Scryfall index: a real card Forge lacks is named as too new
            Files.copy(Path.of(args[0]), tmp.resolve("scryfall-cards.json.gz"));
            ScryfallBulk.resetForTests(tmp);
            JsonObject n = chk("Commander\n1 Atraxa, Praetors' Voice\nDeck\n1 Muad'Dib, Prophet Foretold\n1 Notacard Atall\n" + basics("WUBG", 97));
            JsonObject m2 = null, x = null;
            for (JsonElement e : n.getAsJsonArray("lines")) { JsonObject o = e.getAsJsonObject(); if (o.get("typed").getAsString().startsWith("Muad")) m2 = o; if (o.get("typed").getAsString().startsWith("Notacard")) x = o; }
            check(m2 != null && m2.has("tooNew") && m2.get("note").getAsString().contains("too new"), "too new: " + (m2 == null ? null : m2.get("note")));
            check(x != null && !x.has("tooNew"), "a made-up name is not called too new");
            ScryfallBulk.resetForTests(null);
        }
        // D2 AI-ignored cards
        JsonObject d2 = chk("Commander\n1 Atraxa, Praetors' Voice\nDeck\n1 Beast Within\n1 Toxic Deluge\n1 Sol Ring\n" + basics("WUBG", 96));
        JsonArray sk = d2.getAsJsonArray("aiSkips");
        check(sk != null && sk.toString().equals("[\"Beast Within\",\"Toxic Deluge\"]"), "D2 aiSkips lists the cards the AI never plays: " + sk);
        JsonObject d2b = chk("Commander\n1 Atraxa, Praetors' Voice\nDeck\n1 Sol Ring\n" + basics("WUBG", 98));
        check(d2b.getAsJsonArray("aiSkips").isEmpty(), "D2 a deck without them: empty aiSkips");
        int withSkips = 0, precons = 0;
        TesterServer ts = new TesterServer(tmp.toFile(), tmp.toFile(), tmp.resolve("tester.html").toFile());
        for (String p : LiveGame.preconNames()) {
            precons++;
            JsonObject f = ts.deckFile("precon:" + p);
            if (f.has("aiSkips") && !f.getAsJsonArray("aiSkips").isEmpty()) withSkips++;
        }
        check(withSkips > 150, "D2 precon deck files carry aiSkips (" + withSkips + " of " + precons + ")");
        System.out.println("IMPORT FIXES: " + passes + " passed, " + fails + " failed");
        System.exit(fails);
    }
}
