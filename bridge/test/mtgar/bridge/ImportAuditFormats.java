// Proliferate import audit (0.2.4). GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Import audit, part 1: every deck-list format and edge case the import code handles, plus the shapes real exports from
 * Moxfield, Archidekt, MTGGoldfish, MTGO (.txt / .dek), Arena, TappedOut, Deckstats and Forge (.dck) take. Each case goes
 * through the same server call the Deck editor's "Check deck" uses (TesterServer.check: lines, problems, issues, commander
 * options) or, for files, DeckImport.read (my-decks\ and the Play screen). The expectation is what a player should get;
 * a FAIL is a finding (the observed answer is printed next to it).
 *
 * Run: cwd engine/forge/forge-run, java -cp "bridge/build-importaudit;forge jar" mtgar.bridge.ImportAuditFormats OUT_DIR
 * Writes OUT_DIR/data/formats-results.tsv. Exit code = number of FAILs (0 = all as expected).
 */
public final class ImportAuditFormats {
    private ImportAuditFormats() {}

    record Case(String id, String source, String fmt, String text, String expect, Predicate<JsonObject> ok) {}

    static final List<Case> CASES = new ArrayList<>();
    static Path tmp;

    static void add(String id, String source, String fmt, String text, String expect, Predicate<JsonObject> ok) {
        CASES.add(new Case(id, source, fmt, text, expect, ok));
    }

    // ------------------------------------------------------------------ helpers on the check answer

    static int main(JsonObject r) { return r.get("mainCards").getAsInt(); }
    static int all(JsonObject r) { return r.get("cards").getAsInt(); }
    static List<String> cmds(JsonObject r) {
        List<String> out = new ArrayList<>();
        for (JsonElement e : r.getAsJsonArray("commanders")) out.add(e.getAsString());
        return out;
    }
    static int bad(JsonObject r) { int n = 0; for (JsonElement e : r.getAsJsonArray("lines")) if (!e.getAsJsonObject().get("ok").getAsBoolean()) n++; return n; }
    static List<String> badTyped(JsonObject r) {
        List<String> out = new ArrayList<>();
        for (JsonElement e : r.getAsJsonArray("lines")) if (!e.getAsJsonObject().get("ok").getAsBoolean()) out.add(e.getAsJsonObject().get("typed").getAsString());
        return out;
    }
    static List<String> issueKinds(JsonObject r) {
        List<String> out = new ArrayList<>();
        if (r.has("issues")) for (JsonElement e : r.getAsJsonArray("issues")) out.add(e.getAsJsonObject().get("kind").getAsString());
        return out;
    }
    static boolean names(JsonObject r, String name) {   // a known line resolved to this Forge card
        for (JsonElement e : r.getAsJsonArray("lines")) {
            JsonObject o = e.getAsJsonObject();
            if (o.get("ok").getAsBoolean() && name.equals(o.get("name").getAsString())) return true;
        }
        return false;
    }
    static String section(JsonObject r, String name) {
        for (JsonElement e : r.getAsJsonArray("lines")) {
            JsonObject o = e.getAsJsonObject();
            if (o.get("ok").getAsBoolean() && name.equals(o.get("name").getAsString())) return o.has("section") ? o.get("section").getAsString() : "?";
        }
        return null;
    }
    /** Ready to play with no issues: ok, 99 in the main deck, these commanders, nothing unknown, no rule issue. */
    static Predicate<JsonObject> clean(String... commanders) {
        return r -> r.get("ok").getAsBoolean() && bad(r) == 0 && cmds(r).size() == commanders.length && cmds(r).containsAll(List.of(commanders))
                && main(r) + commanders.length == 100 && issueKinds(r).isEmpty();
    }

    /** Basic lands filling a list up to `total` cards of main deck. */
    static String basics(String colors, int n) {
        String[] b = new String[colors.length()];
        for (int i = 0; i < colors.length(); i++) b[i] = switch (colors.charAt(i)) {
            case 'W' -> "Plains"; case 'U' -> "Island"; case 'B' -> "Swamp"; case 'R' -> "Mountain"; case 'G' -> "Forest"; default -> "Wastes";
        };
        StringBuilder s = new StringBuilder();
        int each = n / b.length, extra = n % b.length;
        for (int i = 0; i < b.length; i++) { int k = each + (i < extra ? 1 : 0); if (k > 0) s.append(k).append(' ').append(b[i]).append('\n'); }
        return s.toString();
    }

    // eight real Atraxa-deck staples (WUBG), as several sites print them
    static final String[] STAPLES = {"Sol Ring", "Arcane Signet", "Command Tower", "Swords to Plowshares", "Counterspell", "Cultivate", "Demonic Tutor", "Doubling Season"};
    static final String ATRAXA = "Atraxa, Praetors' Voice";

    static void cases() {
        String st = String.join("\n", List.of(STAPLES).stream().map(s -> "1 " + s).toList()) + "\n";
        String fill91 = basics("WUBG", 91);

        // ---------------- Moxfield
        add("MOX-1", "Moxfield: Export > MTGA (Commander/Deck headers, set + collector number)", "commander",
                "Commander\n1 Atraxa, Praetors' Voice (2X2) 190\n\nDeck\n1 Sol Ring (CMM) 400\n1 Arcane Signet (CMM) 371\n1 Command Tower (CMM) 1011\n1 Swords to Plowshares (STA) 10\n1 Counterspell (CMM) 81\n1 Cultivate (C21) 182\n1 Demonic Tutor (CMM) 136\n1 Doubling Season (2X2) 133\n" + fill91,
                "ready to play, Atraxa commander, 99 main", clean(ATRAXA));
        add("MOX-2", "Moxfield: Export > Text (plain): the 99, blank line, commander at the end (MTGO-like)", "commander",
                st + fill91 + "\n1 Atraxa, Praetors' Voice\n", "commander found from the last block", clean(ATRAXA));
        add("MOX-3", "Moxfield: Export > MTGO: SIDEBOARD: header with the commander", "commander",
                st + fill91 + "\nSIDEBOARD:\n1 Atraxa, Praetors' Voice\n", "commander found in a 1-card sideboard", clean(ATRAXA));
        add("MOX-4", "Moxfield MTGO export of a deck WITH a companion: commander + companion both in SIDEBOARD:", "commander",
                st.replace("1 Doubling Season\n", "") + basics("WUBG", 91) + "1 Plains\n\nSIDEBOARD:\n1 Atraxa, Praetors' Voice\n1 Kaheera, the Orphanguard\n",
                "Atraxa is the commander; Kaheera (companion, not a partner) stays outside the deck",
                r -> cmds(r).equals(List.of(ATRAXA)) && main(r) == 99);
        add("MOX-5", "Moxfield full export: foil *F*, etched *E*, lowercase set code, The List / Secret Lair collector numbers", "commander",
                "Commander\n1 Atraxa, Praetors' Voice (2x2) 190 *F*\n\nDeck\n1 Sol Ring (plst) C21-263\n1 Arcane Signet (sld) 1234★ *E*\n1 Command Tower (PCMM) 1011p\n1 Swords to Plowshares (STA) 10e *F*\n1 Counterspell (30A) 55\n1 Cultivate (C21) 182\n1 Demonic Tutor (UMA) 93\n1 Doubling Season (2X2) 133\n" + fill91,
                "ready to play", clean(ATRAXA));
        add("MOX-6", "Moxfield: partner pair under Commander", "commander",
                "Commander\n1 Thrasios, Triton Hero\n1 Tymna the Weaver\n\nDeck\n1 Sol Ring\n1 Arcane Signet\n1 Command Tower\n1 Swords to Plowshares\n1 Counterspell\n1 Cultivate\n1 Demonic Tutor\n" + basics("WUBG", 91),
                "both partners are commanders, legal", clean("Thrasios, Triton Hero", "Tymna the Weaver"));
        add("MOX-7", "Moxfield: Choose a Background pair", "commander",
                "Commander\n1 Wilson, Refined Grizzly\n1 Raised by Giants\n\nDeck\n1 Sol Ring\n1 Arcane Signet\n1 Cultivate\n" + basics("G", 95),
                "Wilson + background, legal", clean("Wilson, Refined Grizzly", "Raised by Giants"));
        add("MOX-8", "Moxfield: Doctor + Doctor's companion", "commander",
                "Commander\n1 The Eleventh Doctor\n1 Clara Oswald\n\nDeck\n1 Sol Ring\n1 Arcane Signet\n" + basics("U", 96),
                "Doctor + companion, legal", clean("The Eleventh Doctor", "Clara Oswald"));
        add("MOX-9", "Moxfield: Partner with (named pair)", "commander",
                "Commander\n1 Pir, Imaginative Rascal\n1 Toothy, Imaginary Friend\n\nDeck\n1 Sol Ring\n1 Arcane Signet\n" + basics("UG", 96),
                "named partners, legal", clean("Pir, Imaginative Rascal", "Toothy, Imaginary Friend"));
        add("MOX-10", "Moxfield: two legends that are NOT partners", "commander",
                "Commander\n1 Atraxa, Praetors' Voice\n1 Krenko, Mob Boss\n\nDeck\n1 Sol Ring\n" + basics("WUBRG", 97),
                "a commander issue says the pair is not allowed", r -> issueKinds(r).contains("commander"));
        add("MOX-11", "Moxfield Arena export with a Companion section", "commander",
                "Commander\n1 Atraxa, Praetors' Voice (2X2) 190\n\nCompanion\n1 Kaheera, the Orphanguard (IKO) 214\n\nDeck\n" + st + fill91,
                "ready to play; Kaheera outside the deck", r -> clean(ATRAXA).test(r) && "sideboard".equals(section(r, "Kaheera, the Orphanguard")));
        add("MOX-12", "Moxfield: Maybeboard / Considering / Tokens sections are ignored", "commander",
                "Commander\n1 Atraxa, Praetors' Voice\n\nDeck\n" + st + fill91 + "\nMaybeboard\n1 Craterhoof Behemoth\n\nConsidering (2)\n1 Rhystic Study\n1 Smothering Tithe\n\nTokens\n1 Elf Warrior\n",
                "ready to play, maybe cards not in the deck", clean(ATRAXA));
        add("MOX-13", "Moxfield: Sideboard section in a Commander deck (cards outside the 100)", "commander",
                "Commander\n1 Atraxa, Praetors' Voice\n\nDeck\n" + st + fill91 + "\nSideboard\n1 Craterhoof Behemoth\n1 Rhystic Study\n",
                "ready to play (sideboard outside the deck, no rule issue)", clean(ATRAXA));

        // ---------------- Archidekt
        add("ARC-1", "Archidekt: Export text with categories, tags, lowercase sets, Commander{top}", "commander",
                "1x Atraxa, Praetors' Voice (2x2) 190 [Commander{top}]\n1x Sol Ring (cmm) 400 [Ramp,Artifact]\n1x Arcane Signet (cmm) 371 [Ramp] ^Have,#37d67a^\n1x Command Tower (cmm) 1011 [Land]\n1x Swords to Plowshares (sta) 10 [Removal]\n1x Counterspell (cmm) 81 [Interaction]\n1x Cultivate (c21) 182 [Ramp]\n1x Demonic Tutor (cmm) 136 [Tutor]\n1x Doubling Season (2x2) 133 [Combo]\n1x Craterhoof Behemoth (cmm) 285 [Maybeboard{noDeck}{noPrice},Finisher]\n1x Rhystic Study (pcy) 45 [Sideboard{noDeck}{noPrice}]\n"
                        + basics("WUBG", 91).replace("\n", " [Land]\n").replaceAll("(?m)^(\\d+) ", "$1x "),
                "ready to play; maybe/side cards dropped", clean(ATRAXA));
        add("ARC-2", "Archidekt: partner commanders both [Commander{top}]", "commander",
                "1x Thrasios, Triton Hero (c16) 46 [Commander{top}]\n1x Tymna the Weaver (c16) 48 [Commander{top}]\n1x Sol Ring (cmm) 400 [Ramp]\n" + basics("WUBG", 97).replaceAll("(?m)^(\\d+) ", "$1x "),
                "both are commanders", clean("Thrasios, Triton Hero", "Tymna the Weaver"));
        add("ARC-3", "Archidekt: custom commander category name [Commanders{top}] and a 'Commander' tag word", "commander",
                "1x Atraxa, Praetors' Voice [Commanders{top}]\n1x Sol Ring [Ramp]\n1x Commander's Sphere [Ramp]\n" + basics("WUBG", 97).replaceAll("(?m)^(\\d+) ", "$1x "),
                "Atraxa is the commander, Commander's Sphere is not", clean(ATRAXA));
        add("ARC-4", "Archidekt: a non-commander card in a category whose name contains 'commander' ([Commander Synergy])", "commander",
                "1x Atraxa, Praetors' Voice [Commander{top}]\n1x Sol Ring [Ramp]\n1x Deepglow Skate [Commander Synergy]\n" + basics("WUBG", 97).replaceAll("(?m)^(\\d+) ", "$1x "),
                "only Atraxa is the commander (Deepglow Skate is a main-deck card)", clean(ATRAXA));

        // ---------------- MTGGoldfish
        add("GF-1", "MTGGoldfish: Download (text): the 99, blank line, commander", "commander",
                st + fill91 + "\n1 Atraxa, Praetors' Voice\n", "commander found", clean(ATRAXA));
        add("GF-2", "MTGGoldfish: Arena export (Commander / Deck)", "commander",
                "Commander\n1 Atraxa, Praetors' Voice\n\nDeck\n" + st + fill91, "ready", clean(ATRAXA));
        add("GF-3", "MTGGoldfish: 60-card constructed with a 15-card sideboard after a blank line", "constructed",
                "4 Llanowar Elves\n4 Elvish Mystic\n4 Lightning Bolt\n24 Forest\n24 Mountain\n\n4 Naturalize\n4 Pyroblast\n4 Tormod's Crypt\n3 Rest in Peace\n",
                "60 main, 15 sideboard", r -> r.get("ok").getAsBoolean() && main(r) == 60 && all(r) == 75);

        // ---------------- MTGO
        add("MTGO-1", "MTGO .txt: split cards written Fire/Ice and Wear/Tear (no spaces)", "commander",
                "1 Fire/Ice\n1 Wear/Tear\n1 Sol Ring\n" + basics("UR", 96) + "\n1 Niv-Mizzet, Parun\n",
                "both split cards resolve, Niv-Mizzet commander", r -> bad(r) == 0 && cmds(r).equals(List.of("Niv-Mizzet, Parun")));
        add("MTGO-2", "MTGO .dek XML: commander in the sideboard, &apos; in names, a DFC by front name", "commander",
                "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<Deck xmlns:xsd=\"http://www.w3.org/2001/XMLSchema\" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\">\n  <NetDeckID>0</NetDeckID>\n  <PreconstructedDeckID>0</PreconstructedDeckID>\n"
                        + "  <Cards CatID=\"1\" Quantity=\"1\" Sideboard=\"false\" Name=\"Urza&apos;s Saga\" Annotation=\"0\" />\n  <Cards CatID=\"2\" Quantity=\"1\" Sideboard=\"false\" Name=\"Delver of Secrets\" Annotation=\"0\" />\n"
                        + "  <Cards CatID=\"3\" Quantity=\"97\" Sideboard=\"false\" Name=\"Island\" Annotation=\"0\" />\n  <Cards CatID=\"4\" Quantity=\"1\" Sideboard=\"true\" Name=\"Talrand, Sky Summoner\" Annotation=\"0\" />\n</Deck>\n",
                "ready, Talrand commander", clean("Talrand, Sky Summoner"));
        add("MTGO-3", "MTGO .dec: SB: lines with the commander", "commander",
                "1 Sol Ring\n98 Island\nSB: 1 Talrand, Sky Summoner\n", "Talrand commander", clean("Talrand, Sky Summoner"));

        // ---------------- Arena
        add("ARENA-1", "Arena export: About / Name lines, Commander, Deck, Arena-only set codes (DAR, Y22)", "commander",
                "About\nName Atraxa Superfriends\n\nCommander\n1 Atraxa, Praetors' Voice (ONE) 196\n\nDeck\n1 Sol Ring (CMM) 400\n1 Arcane Signet (CMM) 371\n1 Command Tower (ELD) 333\n1 Swords to Plowshares (STA) 10\n1 Counterspell (DAR) 46\n1 Cultivate (Y22) 133\n1 Demonic Tutor (CMM) 136\n1 Doubling Season (2X2) 133\n" + fill91,
                "ready", clean(ATRAXA));
        add("ARENA-2", "Arena: Alchemy (A-) rebalanced card names", "commander",
                "Commander\n1 Atraxa, Praetors' Voice\n\nDeck\n1 A-Luminarch Aspirant (Y22) 1\n1 A-Omnath, Locus of Creation\n1 Sol Ring\n" + basics("WUBG", 96),
                "A- names resolve to Forge's Alchemy cards (A-Omnath outside the identity is a rule issue, not unknown)",
                r -> bad(r) == 0 && names(r, "A-Luminarch Aspirant"));
        add("ARENA-3", "Arena Historic Brawl export (Commander + Deck + Sideboard)", "commander",
                "Commander\n1 Atraxa, Praetors' Voice (ONE) 196\n\nDeck\n" + st + fill91 + "\nSideboard\n1 Rhystic Study (MKC) 106\n",
                "ready (sideboard ignored)", clean(ATRAXA));
        add("ARENA-4", "Arena: the commander is listed under Commander AND again in Deck (some third-party Arena exports)", "commander",
                "Commander\n1 Atraxa, Praetors' Voice\n\nDeck\n1 Atraxa, Praetors' Voice\n" + st + fill91,
                "commander counted once (or a clear 'listed twice' message)",
                r -> main(r) == 99 || r.get("issues").toString().contains("Atraxa"));

        // ---------------- TappedOut / Deckstats / misc sites
        add("TO-1", "TappedOut: *CMDR* marker, *f* foil, 1x counts", "commander",
                "1x Atraxa, Praetors' Voice *CMDR*\n1x Sol Ring *f*\n" + basics("WUBG", 98).replaceAll("(?m)^(\\d+) ", "$1x "),
                "ready", clean(ATRAXA));
        add("DS-1", "Deckstats: //Commander header and '# !Commander' marker", "commander",
                "//Commander\n1 Atraxa, Praetors' Voice # !Commander\n//Main\n1 Sol Ring # ramp\n" + basics("WUBG", 98), "ready", clean(ATRAXA));

        // ---------------- headings
        add("HDR-1", "Heading 'Main Deck' (two words, no count)", "commander",
                "Commander\n1 Atraxa, Praetors' Voice\n\nMain Deck\n1 Sol Ring\n" + basics("WUBG", 98), "heading read as a section, not a card", clean(ATRAXA));
        add("HDR-2", "Headings 'COMMANDERS:' / 'MAINBOARD:' / 'SIDEBOARD:' with colons and caps", "commander",
                "COMMANDERS:\n1 Atraxa, Praetors' Voice\nMAINBOARD:\n1 Sol Ring\n" + basics("WUBG", 98) + "SIDEBOARD:\n1 Rhystic Study\n", "ready", clean(ATRAXA));
        add("HDR-3", "Headings 'Commander (1)', 'Mainboard (99)', 'Main Deck (99)'", "commander",
                "Commander (1)\n1 Atraxa, Praetors' Voice\nMain Deck (99)\n1 Sol Ring\n" + basics("WUBG", 98), "ready", clean(ATRAXA));
        add("HDR-4", "Heading 'Partner' / 'Background' used by some builders for the second commander", "commander",
                "Commander\n1 Wilson, Refined Grizzly\nBackground\n1 Raised by Giants\nDeck\n1 Sol Ring\n" + basics("G", 97),
                "both commanders, or at least no unknown 'Background' line", r -> bad(r) == 0);
        add("HDR-5", "Moxfield Unfinity sections 'Attractions' / 'Stickers'", "commander",
                "Commander\n1 Atraxa, Praetors' Voice\n\nDeck\n1 Sol Ring\n" + basics("WUBG", 98) + "\nAttractions\n1 Balloon Stand\n\nStickers\n1 Ancestral Hot Dog Minotaur\n",
                "ready; Attractions/Stickers not treated as deck cards", clean(ATRAXA));

        // ---------------- quantities
        add("QTY-1", "Quantity forms: '1x', '1 x', '1X', '01', tab, 'x1' suffix, '(x1)' suffix", "commander",
                "Commander\n1x Atraxa, Praetors' Voice\nDeck\n1 x Sol Ring\n1X Arcane Signet\n01 Command Tower\n1\tCultivate\nCounterspell x1\nDemonic Tutor (x1)\n" + basics("WUBG", 93),
                "all read", r -> bad(r) == 0 && main(r) == 99);
        add("QTY-2", "Quantity 'x1 Sol Ring' (x before the number)", "commander",
                "Commander\n1 Atraxa, Praetors' Voice\nDeck\nx1 Sol Ring\n" + basics("WUBG", 98), "read as 1 Sol Ring", r -> bad(r) == 0 && main(r) == 99);
        add("QTY-3", "Forge/Shandalar line pasted as text: '1 Sol Ring|C21|1'", "commander",
                "Commander\n1 Atraxa, Praetors' Voice|ONE|1\nDeck\n1 Sol Ring|C21\n" + basics("WUBG", 98), "read as Sol Ring", r -> bad(r) == 0 && main(r) == 99);
        add("QTY-4", "Price column pasted along (TCGplayer / Deckbox style): '1 Sol Ring $1.49'", "commander",
                "Commander\n1 Atraxa, Praetors' Voice\nDeck\n1 Sol Ring $1.49\n" + basics("WUBG", 98), "price ignored, or a clear message", r -> bad(r) == 0);
        add("QTY-5", "Name with no count at all (typed by hand)", "commander",
                "Commander\nAtraxa, Praetors' Voice\nDeck\nSol Ring\n" + basics("WUBG", 98), "read as 1", r -> bad(r) == 0 && main(r) == 99);

        // ---------------- names
        add("NAME-1", "Double-faced, split, adventure, aftermath, flip, room, omen and MDFC names in every spelling", "commander",
                "Commander\n1 Esika, God of the Tree // The Prismatic Bridge\nDeck\n1 Delver of Secrets // Insectile Aberration\n1 Fire // Ice\n1 Wear // Tear\n1 Bonecrusher Giant // Stomp\n1 Dusk // Dawn\n1 Erayo, Soratami Ascendant // Erayo's Essence\n1 Shatterskull Smashing // Shatterskull, the Hammer Pass\n1 Insectile Aberration\n1 Stomp\n1 Funeral Room // Awakening Hall\n1 Bala Ged Recovery\n" + basics("WUBRG", 87),
                "every name resolves (front, back, both, split, adventure halves)", r -> bad(r) == 0);
        add("NAME-2", "Accents, ligatures, curly quotes, punctuation-heavy names", "commander",
                "Commander\n1 Atraxa, Praetors\u2019 Voice\nDeck\n1 Lim-D\u00FBl's Vault\n1 Lim-Dul's Vault\n1 J\u00F6tun Grunt\n1 Jotun Grunt\n1 \u00C6ther Vial\n1 Urza\u2019s Saga\n1 Borrowing 100,000 Arrows\n1 +2 Mace\n1 Circle of Protection: Red\n1 Kongming, \u201CSleeping Dragon\u201D\n1 Ach! Hans, Run!\n1 B.F.M. (Big Furry Monster)\n" + basics("WUBG", 87),
                "every name resolves", r -> bad(r) == 0);
        add("NAME-3", "Universes Beyond / Secret Lair flavour names (Godzilla, Walking Dead, Stranger Things)", "commander",
                "Commander\n1 Atraxa, Praetors' Voice\nDeck\n1 Godzilla, Doom Inevitable\n1 Rick, Steadfast Leader\n1 Greymond, Avacyn's Stalwart\n1 Sol Ring\n" + basics("WUBG", 95),
                "flavour names resolve to the real card", r -> bad(r) == 0);
        add("NAME-4", "Typo'd names (did-you-mean)", "commander",
                "Commander\n1 Atraxa, Praetors Voice\nDeck\n1 Sol Rnig\n1 Llanowar Elfs\n1 Cultivat\n" + basics("WUBG", 96),
                "each typo is offered the right card first", r -> {
                    for (JsonElement e : r.getAsJsonArray("lines")) {
                        JsonObject o = e.getAsJsonObject();
                        if (o.get("ok").getAsBoolean()) continue;
                        JsonArray s = o.getAsJsonArray("suggestions");
                        String t = o.get("typed").getAsString();
                        String want = t.startsWith("Sol") ? "Sol Ring" : t.startsWith("Llan") ? "Llanowar Elves" : t.startsWith("Cult") ? "Cultivate" : "?";
                        if (s == null || s.isEmpty() || !s.get(0).getAsString().equals(want)) return false;
                    }
                    return true;
                });
        add("NAME-5", "A brand-new card Forge does not have (Dune Secret Lair: Muad'Dib, Prophet Foretold)", "commander",
                "Commander\n1 Atraxa, Praetors' Voice\nDeck\n1 Muad'Dib, Prophet Foretold\n1 Sol Ring\n" + basics("WUBG", 97),
                "line shown as not recognized; a wrong card is never offered as the first suggestion",
                r -> bad(r) == 1 && !r.get("ok").getAsBoolean());

        // ---------------- basics and any-number cards
        add("CNT-1", "Any-number cards: 30 Relentless Rats, Snow-Covered basics, Wastes", "commander",
                "Commander\n1 Ayara, First of Locthwain\nDeck\n30 Relentless Rats\n30 Snow-Covered Swamp\n39 Swamp\n", "no 'copies' issue", r -> !issueKinds(r).contains("copies") && bad(r) == 0);
        add("CNT-2", "Seven Dwarves x7 and Nazg\u00FBl x9 (limited-number cards)", "commander",
                "Commander\n1 Sauron, the Dark Lord\nDeck\n7 Seven Dwarves\n9 Nazg\u00FBl\n" + basics("UBR", 83),
                "no 'copies' issue for 7 Dwarves / 9 Nazgul", r -> !issueKinds(r).contains("copies"));
        add("CNT-3", "Seven Dwarves x8 (over its limit)", "commander",
                "Commander\n1 Sauron, the Dark Lord\nDeck\n8 Seven Dwarves\n" + basics("UBR", 91), "a 'copies' issue", r -> issueKinds(r).contains("copies"));
        add("CNT-4", "The same card on two lines (1 Sol Ring twice)", "commander",
                "Commander\n1 Atraxa, Praetors' Voice\nDeck\n1 Sol Ring\n1 Sol Ring (C21) 263\n" + basics("WUBG", 97), "a 'copies' issue names Sol Ring", r -> issueKinds(r).contains("copies"));

        // ---------------- commanders that need care
        add("CMD-1", "Headerless list, the commander first then a blank line", "commander",
                "1 Atraxa, Praetors' Voice\n\n" + st + fill91, "commander from the first block", clean(ATRAXA));
        add("CMD-2", "Headerless list, commander in the middle (no blank lines)", "commander",
                "1 Sol Ring\n1 Atraxa, Praetors' Voice\n" + basics("WUBG", 98), "no commander yet; Atraxa offered in the picker",
                r -> cmds(r).isEmpty() && r.getAsJsonArray("commanderOptions").toString().contains("Atraxa"));
        add("CMD-3", "Planeswalker commander (can be your commander)", "commander",
                "Commander\n1 Teferi, Temporal Archmage\nDeck\n1 Sol Ring\n" + basics("U", 98), "ready", clean("Teferi, Temporal Archmage"));
        add("CMD-4", "Background without its partner (lone background as commander)", "commander",
                "Commander\n1 Raised by Giants\nDeck\n1 Sol Ring\n" + basics("G", 98), "a commander issue", r -> issueKinds(r).contains("commander") || !r.get("ok").getAsBoolean());
        add("CMD-5", "MTGO list with commander + 2 sideboard cards after the blank line (3-card block)", "commander",
                "1 Sol Ring\n" + basics("WUBG", 98) + "\n1 Atraxa, Praetors' Voice\n1 Rhystic Study\n1 Smothering Tithe\n",
                "no commander picked silently; the picker offers Atraxa", r -> cmds(r).isEmpty() && r.getAsJsonArray("commanderOptions").toString().contains("Atraxa"));
        add("CMD-6", "Companion header with a commander-able companion (Lurrus) and no Commander header", "commander",
                "Companion\n1 Lurrus of the Dream-Den\n\nDeck\n1 Sol Ring\n" + basics("WB", 98) + "\n",
                "Lurrus is NOT taken as the commander", r -> !cmds(r).contains("Lurrus of the Dream-Den"));

        // ---------------- misc text shapes
        add("TXT-1", "Mac line endings (CR only) and CRLF mixed", "commander",
                "Commander\r1 Atraxa, Praetors' Voice\r\nDeck\r\n1 Sol Ring\r" + basics("WUBG", 98).replace("\n", "\r\n"), "ready", clean(ATRAXA));
        add("TXT-2", "A 'Name' card typed without count ('Name Sticker' Goblin family / any card starting 'Name ')", "commander",
                "Commander\n1 Atraxa, Praetors' Voice\nDeck\nName Sticker Goblin\n" + basics("WUBG", 99), "read (or flagged), never silently dropped",
                r -> bad(r) == 1 || r.getAsJsonArray("lines").toString().contains("Name Sticker"));
        add("TXT-3", "Empty list", "commander", "", "a clear 'no cards' problem", r -> !r.get("ok").getAsBoolean() && r.get("problems").toString().contains("no cards"));
        add("TXT-4", "A Commander list checked as Constructed", "constructed",
                "Commander\n1 Atraxa, Praetors' Voice\nDeck\n1 Sol Ring\n" + basics("WUBG", 98), "100-card constructed deck", r -> r.get("ok").getAsBoolean() && main(r) == 100);
    }

    // ------------------------------------------------------------------ file cases (DeckImport.read: my-decks\, Play)

    static List<String[]> fileCases() throws Exception {
        List<String[]> out = new ArrayList<>();   // id, source, expect, observed, PASS/FAIL
        String list = "Commander\n1 Atraxa, Praetors' Voice\nDeck\n1 Lim-D\u00FBl's Vault\n1 \u00C6ther Vial\n" + basics("WUBG", 97);
        // Windows Notepad "ANSI" (cp1252)
        Path ansi = tmp.resolve("importaudit-ansi.txt");
        Files.write(ansi, list.getBytes(Charset.forName("windows-1252")));
        DeckImport.Result a = DeckImport.read(ansi.toFile(), true);
        out.add(row("FILE-1", "my-decks .txt saved by Notepad as ANSI (Windows-1252) with Lim-D\u00FBl's Vault / \u00C6ther Vial", "reads the deck",
                a.ok() + " " + a.problems(), a.ok()));
        // Notepad "Unicode" (UTF-16 LE with BOM)
        Path u16 = tmp.resolve("importaudit-utf16.txt");
        byte[] body = list.getBytes(StandardCharsets.UTF_16LE);
        byte[] withBom = new byte[body.length + 2];
        withBom[0] = (byte) 0xFF; withBom[1] = (byte) 0xFE;
        System.arraycopy(body, 0, withBom, 2, body.length);
        Files.write(u16, withBom);
        DeckImport.Result b = DeckImport.read(u16.toFile(), true);
        out.add(row("FILE-2", "my-decks .txt saved by Notepad as 'Unicode' (UTF-16 LE)", "reads the deck",
                b.ok() + " " + abbreviate(b.problems().toString()), b.ok()));
        // UTF-8 with BOM
        Path bom = tmp.resolve("importaudit-utf8bom.txt");
        Files.write(bom, ("\uFEFF" + list).getBytes(StandardCharsets.UTF_8));
        DeckImport.Result c = DeckImport.read(bom.toFile(), true);
        out.add(row("FILE-3", "my-decks .txt UTF-8 with BOM", "reads the deck", c.ok() + " " + c.problems(), c.ok()));
        // Forge .dck with an unknown card and a set code Forge lacks
        Path dck = tmp.resolve("importaudit-unknown.dck");
        Files.writeString(dck, "[metadata]\nName=Audit dck\n[Commander]\n1 Atraxa, Praetors' Voice|ONE\n[Main]\n1 Sol Ring|C21\n1 Muad'Dib, Prophet Foretold|SLD\n1 Arcane Signet|ZZZ\n" + basics("WUBG", 96), StandardCharsets.UTF_8);
        DeckImport.Result d = DeckImport.read(dck.toFile(), true);
        int dMain = d.parsed() == null ? -1 : d.parsed().getMain().countAll();
        out.add(row("FILE-4", "Forge .dck with a card Forge lacks (Muad'Dib) and an unknown set code", "the unknown card is reported (not dropped silently)",
                "ok=" + d.ok() + " main=" + dMain + " problems=" + d.problems() + " legality=" + d.legality(), !d.problems().isEmpty() && d.problems().toString().contains("Muad")));
        // .dck converted to the paste box text (TesterServer.deckFile / DeckImport.toText) keeps partner pairs and the sideboard
        Path dck2 = tmp.resolve("importaudit-partners.dck");
        Files.writeString(dck2, "[metadata]\nName=Partners\n[Commander]\n1 Thrasios, Triton Hero\n1 Tymna the Weaver\n[Main]\n1 Sol Ring\n" + basics("WUBG", 97) + "[Sideboard]\n1 Rhystic Study\n", StandardCharsets.UTF_8);
        DeckImport.Result e = DeckImport.read(dck2.toFile(), true);
        String text = DeckImport.toText(e.parsed());
        DeckImport.Result e2 = DeckImport.parse("again", text, true);
        out.add(row("FILE-5", "Forge .dck -> paste box text -> check again (round trip, partners + sideboard)", "same deck back",
                "ok=" + e2.ok() + " cmds=" + e2.deck() + " problems=" + e2.problems(), e2.ok() && e2.deck().getCommanders().size() == 2));
        return out;
    }

    static String abbreviate(String s) { return s.length() > 300 ? s.substring(0, 300) + "..." : s; }

    static String[] row(String id, String src, String expect, String observed, boolean pass) {
        return new String[] {id, src, expect, observed.replace('\n', ' ').replace('\t', ' '), pass ? "PASS" : "FAIL"};
    }

    static String observe(JsonObject r) {
        StringBuilder s = new StringBuilder();
        s.append("ok=").append(r.get("ok").getAsBoolean()).append(" main=").append(main(r)).append(" all=").append(all(r)).append(" cmds=").append(cmds(r));
        if (bad(r) > 0) s.append(" unknown=").append(badTyped(r));
        if (!issueKinds(r).isEmpty()) {
            s.append(" issues=[");
            for (JsonElement e : r.getAsJsonArray("issues")) s.append(e.getAsJsonObject().get("kind").getAsString()).append(": ").append(e.getAsJsonObject().get("text").getAsString()).append(" | ");
            s.append("]");
        }
        List<String> probs = new ArrayList<>();
        for (JsonElement e : r.getAsJsonArray("problems")) if (!e.getAsString().startsWith("unknown card")) probs.add(e.getAsString());
        if (!probs.isEmpty()) s.append(" problems=").append(probs);
        for (JsonElement e : r.getAsJsonArray("lines")) {
            JsonObject o = e.getAsJsonObject();
            if (!o.get("ok").getAsBoolean() && o.has("suggestions")) s.append(" didYouMean(").append(o.get("typed").getAsString()).append(")=").append(o.get("suggestions"));
        }
        return abbreviate(s.toString().replace('\n', ' ').replace('\t', ' ')) ;
    }

    public static void main(String[] args) throws Exception {
        Path outDir = Path.of(args[0]);
        tmp = outDir.resolve("data/tmp");
        Files.createDirectories(tmp);
        LiveGame.initForge();
        cases();
        List<String[]> rows = new ArrayList<>();
        for (Case c : CASES) {
            JsonObject req = new JsonObject();
            req.addProperty("text", c.text());
            req.addProperty("format", c.fmt());
            JsonObject r;
            boolean pass;
            String obs;
            try {
                r = TesterServer.check(req);
                obs = observe(r);
                pass = c.ok().test(r);
            } catch (Throwable t) {
                obs = "EXCEPTION " + t;
                pass = false;
            }
            rows.add(row(c.id(), c.source(), c.expect(), obs, pass));
        }
        rows.addAll(fileCases());
        StringBuilder tsv = new StringBuilder("# id\tsource\texpected\tobserved\tresult\n");
        int fails = 0;
        for (String[] r : rows) {
            tsv.append(String.join("\t", r)).append('\n');
            System.out.println(r[4] + "  " + r[0] + "  " + r[1] + "\n        expected: " + r[2] + "\n        observed: " + r[3]);
            if (r[4].equals("FAIL")) fails++;
        }
        Files.writeString(outDir.resolve("data/formats-results.tsv"), tsv, StandardCharsets.UTF_8);
        System.out.println("IMPORT FORMATS: " + rows.size() + " cases, " + (rows.size() - fails) + " as expected, " + fails + " FAIL");
        System.exit(fails);
    }
}
