// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import forge.deck.Deck;
import forge.deck.DeckFormat;
import forge.deck.DeckSection;
import forge.deck.io.DeckSerializer;
import forge.item.PaperCard;
import forge.model.FModel;

/**
 * Reads a deck the way people share them: a Forge .dck file, or a plain text list exported from Moxfield,
 * Archidekt, MTGGoldfish, MTGO or Arena, e.g.
 *
 *   Commander                       <- section headers: Commander, Deck/Main, Sideboard, Maybeboard...
 *   1 The Wise Mothman (PIP) 4      <- count, name, optional (SET) and collector number
 *   Deck
 *   1x Sol Ring [Ramp]              <- "1x", Archidekt [categories] ("[Commander]" marks the commander)
 *   1 Arcane Signet *CMDR*          <- "*CMDR*" also marks a commander (Moxfield); *F* (foil) is ignored
 *
 * Without headers, a blank line starts the sideboard (MTGO/MTGGoldfish style); in a Commander deck with no
 * commander marked, a 1-2 card sideboard is taken as the commander(s) (that's how MTGO exports put it).
 * Unknown card names never crash: they are listed in "problems" with suggestions from CardLookup.
 * Forge's own Commander/Constructed check decides legality ("legality").
 */
public final class DeckImport {
    private DeckImport() {}

    /** What reading one deck file gave. deck is null if it can't be played (unknown cards, no commander...). */
    public record Result(String name, Deck deck, List<String> problems, String legality, JsonArray lines, Deck parsed) {
        Result(String name, Deck deck, List<String> problems, String legality) { this(name, deck, problems, legality, new JsonArray(), deck); }
        public boolean ok() { return deck != null; }
    }

    private static final Pattern HEADER = Pattern.compile(
            // 0.2.4 import audit (A3): also "Main Deck" (two words), "Partner" / "Background" (a second commander's own
            // heading) and Moxfield's Unfinity "Attractions" / "Stickers" / "Contraptions" (outside the deck, like tokens)
            // 0.3.3 (deck audit): Forge .dck text pasted in ("[Commander]", "[Sideboard]")
            "^(?://\\s*)?\\[?(commanders?|companion|deck|main|mainboard|maindeck|main\\s+deck|sideboard|side|maybeboard|maybe|considering|tokens?"
                    + "|partners?|backgrounds?|attractions?|stickers?|contraptions?)\\]?\\s*:?\\s*(?:\\(\\d+\\))?$",
            Pattern.CASE_INSENSITIVE);
    // 0.2.4 import audit (A4): "x1 Sol Ring" (the x before the number) reads like "1x Sol Ring"
    private static final Pattern COUNT = Pattern.compile("^(?:[xX]\\s?)?(\\d+)\\s*[xX]?\\s+(.+)$");
    // 0.2.4 import audit (A4): a price column pasted along ("1 Sol Ring $1.49", "1 Sol Ring 1,49 €") is not part of the name
    private static final Pattern PRICE = Pattern.compile("\\s+(?:[$\u20AC\u00A3]\\s?\\d+(?:[.,]\\d{1,2})?|\\d+[.,]\\d{2}\\s?[$\u20AC\u00A3])$");
    // 0.2.4 import audit (A2): an Archidekt category list "[Commander{top},Legend]": the commander is the category item
    // that IS "Commander(s)" (flags allowed), not any category that merely contains the word ("[Commander Synergy]")
    private static final Pattern ARCHIDEKT_CMD = Pattern.compile(".*\\[(?:[^\\]]*,)?\\s*[Cc]ommanders?(?:\\{[^}]*\\})*\\s*(?:,[^\\]]*)?\\].*");
    // R14 shell: type groups that exports put between cards ("Creatures (30)", "Lands", "//Instants"): Main deck cards
    private static final Pattern CATEGORY = Pattern.compile(
            "^(?://\\s*)?(creatures?|lands?|instants?|sorcery|sorceries|artifacts?|enchantments?|planeswalkers?|battles?|spells?|other|nonland|non-land)\\s*:?\\s*(?:\\(\\d+\\))?$",
            Pattern.CASE_INSENSITIVE);
    // R14 shell: "Sol Ring x1", "Sol Ring (x1)", "Sol Ring x 1" (count after the name)
    private static final Pattern TRAIL_COUNT = Pattern.compile("^(.+?)\\s+\\(?[xX]\\s?(\\d{1,3})\\)?$");
    private static final Pattern LEAD_SET = Pattern.compile("^\\[([A-Za-z0-9]{2,6})(?:[#:][^\\]]*)?\\]\\s+(.+)$");   // 0.3.3: "[M21] Cultivate"
    private static final Pattern SET = Pattern.compile("^(.*?)\\s*[(\\[]([A-Za-z0-9]{2,6})[)\\]]\\s*(\\S+)?$");
    // R15 screens-firstrun: any other group heading with a count ("Ramp (8)", "Card Draw (5)", "Mana Base (37)") when it
    // is not a card name; a list bullet ("- 1 Sol Ring", "* 1 Sol Ring"); a divider line; a web address pasted with the list
    private static final Pattern GROUP = Pattern.compile("^([A-Za-z][A-Za-z0-9 &/,'+-]{0,40}?)\\s*\\((\\d{1,3})\\)$");
    private static final Pattern BULLET = Pattern.compile("^[-*\\u2022\\u00B7\\u25AA\\u25CF\\u2013]\\s+");
    private static final Pattern DIVIDER = Pattern.compile("^[-=_*~\\u2014\\u2500]{2,}$");
    private static final Pattern URL = Pattern.compile("^(?:https?://|www\\.)\\S*$", Pattern.CASE_INSENSITIVE);
    // R15 screens-firstrun: MTGO's .dek file is XML: <Cards CatID="1" Quantity="1" Sideboard="false" Name="Sol Ring" />
    private static final Pattern DEK_QTY = Pattern.compile("\\bQuantity=\"(\\d+)\"");
    private static final Pattern DEK_NAME = Pattern.compile("\\bName=\"([^\"]*)\"");
    private static final Pattern DEK_SB = Pattern.compile("\\bSideboard=\"true\"", Pattern.CASE_INSENSITIVE);

    /** Read a .dck or text deck file. commander = true for Commander decks (affects checks and the sideboard rule). */
    public static Result read(File file, boolean commander) {
        String name = file.getName().replaceFirst("\\.[^.]+$", "");
        try {
            if (file.getName().toLowerCase().endsWith(".dck")) {
                Deck deck = DeckSerializer.fromFile(file);
                if (deck == null) return new Result(name, null, List.of("Forge could not read this .dck file"), null);
                // 0.2.4 import audit (A7): Forge keeps a card it has no rules for as a blank placeholder ("nonexisting
                // card"); it used to start a game with it. Name it like an unknown line in a pasted list.
                List<String> problems = new ArrayList<>();
                for (var sec : deck) for (var e : sec.getValue())
                    if (e.getKey().getRules().isUnsupported()) problems.add("unknown card: \"" + e.getKey().getName() + "\" - " + unknownNote(e.getKey().getName()));
                Result r = check(name, deck, problems, commander);
                return new Result(r.name(), r.deck(), r.problems(), r.legality(), new JsonArray(), deck);
            }
            return parse(name, readText(file.toPath()), commander);
        } catch (Exception e) {
            return new Result(name, null, List.of("could not read the file: " + e.getMessage()), null);
        }
    }

    /**
     * 0.2.4 import audit (A6): a deck file as text whatever Windows Notepad saved it as: UTF-8 (with or without BOM),
     * "Unicode" (UTF-16 with BOM) or "ANSI" (Windows-1252: accented names such as Lim-D\u00FBl's Vault made the whole file
     * fail with "Input length = 1").
     */
    /**
     * 0.3.3 (deck audit: "SIDEBOARD: Cultivate, Counterspell" became the commanders of an Atraxa list, 102 cards): a 1-2
     * card sideboard is read as the commander(s) only when each card can be a commander, or it is an Oathbreaker pair (a
     * planeswalker and an instant / sorcery), and the main deck plus those cards is at most 100.
     */
    static boolean sideCanCommand(forge.deck.CardPool cmd, forge.deck.Deck deck) {
        if (cmd.isEmpty()) return false;
        int main = deck.getMain() == null ? 0 : deck.getMain().countAll();
        if (main + cmd.countAll() > 100) return false;
        boolean allCmd = true, walker = false, spell = false;
        for (PaperCard pc : cmd.toFlatList()) {
            if (!pc.getRules().canBeCommander()) allCmd = false;
            if (pc.getRules().getType().isPlaneswalker()) walker = true;
            else if (pc.getRules().getType().isInstant() || pc.getRules().getType().isSorcery()) spell = true;
        }
        return allCmd || (walker && spell && cmd.countAll() == 2);
    }

    static String readText(java.nio.file.Path p) throws java.io.IOException {
        byte[] b = Files.readAllBytes(p);
        if (b.length >= 2 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xFE) return new String(b, 2, b.length - 2, StandardCharsets.UTF_16LE);
        if (b.length >= 2 && (b[0] & 0xFF) == 0xFE && (b[1] & 0xFF) == 0xFF) return new String(b, 2, b.length - 2, StandardCharsets.UTF_16BE);
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(b)).toString();
        } catch (java.nio.charset.CharacterCodingException notUtf8) {
            return new String(b, java.nio.charset.Charset.forName("windows-1252"));
        }
    }

    /** Parse a text list. */
    public static Result parse(String name, String text, boolean commander) {
        return parse(name, text, commander, List.of());
    }

    /**
     * Parse a text list. chosenCommanders (card names, may be empty) overrides what the list marks as commander:
     * the /tester page lets you pick it. Result.lines() has one entry per card line for the page:
     * {"line": 3, "typed": "Llanowar Elfs", "count": 1, "ok": false, "suggestions": [...]} or {"ok": true, "name": ...}.
     * R15 screens-firstrun: known cards also carry "section": "commander" | "main" | "sideboard" (sideboard and companion
     * cards are not part of the deck you play, so the Deck Lab leaves them out of its counts and sample hands).
     */
    public static Result parse(String name, String text, boolean commander, List<String> chosenCommanders) {
        LiveGame.initForge();
        JsonArray lines = new JsonArray();
        int lineNo = 0;
        Deck deck = new Deck(name);
        List<String> problems = new ArrayList<>();
        boolean sawHeader = false, sawCards = false;
        DeckSection section = DeckSection.Main;   // null = ignored section (maybeboard, tokens)
        int unknown = 0;   // R14 shell: suggestions cost ~150 ms per name; past 30 unknown names they are skipped
        // R15 screens-firstrun: a list with no section lines is read in blocks (split by blank lines) and sorted at the
        // end: the commander may be the last block (MTGO), the first block (typed by hand) or not marked at all
        List<Object[]> loose = new ArrayList<>();   // {block, PaperCard, count}
        int block = 0;
        boolean blockHasCards = false;
        // 2026-12-18 final QA (minor 1): cards under a "Companion" heading are kept apart, so a companion (Lurrus) is
        // never taken as the commander by the MTGO sideboard rule below
        boolean companionSec = false, afterAbout = false;
        forge.deck.CardPool companions = new forge.deck.CardPool();
        java.util.Set<JsonObject> companionLines = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        // R14 shell: a byte-order mark (Notepad), no-break and other odd spaces from web pages, zero-width characters
        text = text.replaceAll("[\\uFEFF\\u200B-\\u200D\\u2060]", "").replaceAll("[\\u00A0\\u2000-\\u200A\\u202F\\u205F\\u3000]", " ");
        for (String raw : text.split("\\R", -1)) {
            lineNo++;
            String line = BULLET.matcher(raw.trim()).replaceFirst("").trim();   // R15 screens-firstrun: "- 1 Sol Ring"
            if (line.isEmpty()) {
                if (!sawHeader && blockHasCards) { block++; blockHasCards = false; }   // R15 screens-firstrun: next block
                // R14 shell: "Commander / 1 Atraxa / (blank) / the 99" with no "Deck" line: the blank line ends the commanders
                else if (section == DeckSection.Commander && deck.has(DeckSection.Commander) && !deck.get(DeckSection.Commander).isEmpty()) section = DeckSection.Main;
                continue;
            }
            boolean category = CATEGORY.matcher(line).matches();   // R14 shell
            if (line.startsWith("#") || (line.startsWith("//") && !HEADER.matcher(line).matches() && !category)) {   // comments
                // 0.3.3 (deck import batch 2): "// Ramp" right after the commander, no blank line: a comment heading ends the
                // Commander section once it holds a card (Sol Ring and Cultivate became commanders)
                if (line.startsWith("//") && section == DeckSection.Commander && deck.has(DeckSection.Commander) && !deck.get(DeckSection.Commander).isEmpty())
                    section = DeckSection.Main;
                continue;
            }
            // Arena/Moxfield extras (R15 screens-firstrun: only the bare "About" line, so the card About Face still counts)
            // 0.2.4 import audit (A5): Arena's "Name <deck name>" only right after "About" or before the first card, and
            // never when the line is a card name (any count-less line starting "Name " used to be dropped silently)
            if (line.equalsIgnoreCase("About")) { afterAbout = true; continue; }
            if (line.regionMatches(true, 0, "name ", 0, 5) && (afterAbout || !sawCards) && find(line, null, false) == null) { afterAbout = false; continue; }
            afterAbout = false;
            if (DIVIDER.matcher(line).matches() || URL.matcher(line).matches()) continue;   // R15 screens-firstrun
            if (line.startsWith("<")) {   // R15 screens-firstrun: MTGO .dek (XML); its other tags are not cards
                Matcher q = DEK_QTY.matcher(line), dn = DEK_NAME.matcher(line);
                if (!line.startsWith("<Cards") || !q.find() || !dn.find()) continue;
                line = (DEK_SB.matcher(line).find() ? "SB: " : "") + q.group(1) + " " + dn.group(1).replace("&apos;", "'")
                        .replace("&quot;", "\"").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&").trim();
            }
            if (!category) {   // R15 screens-firstrun: "Ramp (8)", a custom group heading, unless a card is called that
                Matcher g = GROUP.matcher(line);
                category = g.matches() && !HEADER.matcher(line).matches() && find(g.group(1).trim(), null, false) == null;
            }
            if (category) {   // R14 shell: a type group inside the deck ("Creatures (30)"): Main, unless in a side/maybe section
                sawHeader = true;
                if (section == DeckSection.Commander) section = DeckSection.Main;
                continue;
            }
            Matcher h = HEADER.matcher(line);
            if (h.matches()) {
                sawHeader = true;
                String w = h.group(1).toLowerCase();
                companionSec = w.startsWith("companion");
                section = w.startsWith("commander") || w.startsWith("partner") || w.startsWith("background") ? DeckSection.Commander   // 0.2.4 audit (A3)
                        : w.startsWith("side") || w.startsWith("companion") ? DeckSection.Sideboard   // R14 shell: a companion is outside the deck
                        : w.startsWith("maybe") || w.startsWith("consider") || w.startsWith("token")
                          || w.startsWith("attraction") || w.startsWith("sticker") || w.startsWith("contraption") ? null   // 0.2.4 audit (A3)
                        : DeckSection.Main;   // deck/main
                continue;
            }
            if (section == null) continue;
            boolean sbLine = false;   // R14 shell: MTGO .dec "SB: 2 Pyroblast"
            if (line.regionMatches(true, 0, "SB:", 0, 3)) {
                sbLine = true;
                line = line.substring(3).trim();
                if (line.isEmpty()) continue;
            }
            if (line.contains("{noDeck}")) continue;   // R14 shell: Archidekt maybeboard/sideboard categories ("[Maybeboard{noDeck}]")
            int count = 1;
            boolean counted = false;   // 0.3.3: a count was given (prefix or trailing x1)
            String rest = line;
            Matcher c = COUNT.matcher(line);
            if (c.matches()) {
                if (c.group(1).length() > 3) {   // R14 shell: "99999999999 Mountain" used to fail with a server error
                    problems.add("line " + lineNo + ": " + c.group(1) + " copies is more than any deck can hold");
                    continue;
                }
                count = Integer.parseInt(c.group(1));
                rest = c.group(2);
                counted = true;
            } else {
                Matcher tc = TRAIL_COUNT.matcher(line);   // R14 shell: "Sol Ring x1"
                if (tc.matches()) {
                    count = Integer.parseInt(tc.group(2));
                    rest = tc.group(1);
                    counted = true;
                }
            }
            rest = PRICE.matcher(rest).replaceFirst("");   // 0.2.4 import audit (A4): "1 Sol Ring $1.49"
            DeckSection target = sbLine ? DeckSection.Sideboard : section;
            if (rest.indexOf('\t') > 0) {   // R15 screens-firstrun: spreadsheet columns ("1<tab>Sol Ring<tab>C21"): name, then set
                String[] cols = rest.split("\\t+");
                // 0.3.3 (decks audit §8): "Forest<tab>10" (name, then count) was 1 Forest of set "10": a plain number after the
                // name is the count when none was given before it
                if (!counted && cols.length > 1 && cols[1].trim().matches("\\d{1,3}")) {
                    count = Integer.parseInt(cols[1].trim());
                    rest = cols[0].trim() + (cols.length > 2 && cols[2].trim().matches("[A-Za-z0-9]{2,6}") ? " (" + cols[2].trim() + ")" : "");
                } else rest = cols[0].trim() + (cols.length > 1 && cols[1].trim().matches("[A-Za-z0-9]{2,6}") ? " (" + cols[1].trim() + ")" : "");
            }
            // markers: *CMDR* / [Commander...] / Deckstats "# !Commander" mark a commander; other *F*, *F-Etch*,
            // [categories], ^tags^, <variants>, # comments go
            if (rest.contains("*CMDR*") || ARCHIDEKT_CMD.matcher(rest).matches()   // 0.2.4 import audit (A2)
                    || rest.matches(".*\\s#\\s*!\\s*[Cc]ommander.*")) target = DeckSection.Commander;
            rest = rest.replaceAll("\\*[A-Za-z][A-Za-z-]*\\*", "").replaceAll("\\^[^^]*\\^", "").replaceAll("<[^>]*>", "")
                    .replaceAll("\\s+#.*$", "").trim();
            rest = rest.replaceAll("\\s*\\[[^\\]]*[a-z ][^\\]]*\\]\\s*$", "").trim();   // Archidekt [Category] (not [SET])
            String set = null;
            // 0.3.3 (deck audit): "1 [M21] Cultivate" (set tag first, .dec / XMage style): SET read it as an empty name, set
            // M21 and number "Cultivate", and the line vanished (a 100-card list became 2 cards). Move a leading tag aside.
            Matcher lead = LEAD_SET.matcher(rest);
            if (lead.matches()) {
                set = lead.group(1).toUpperCase();
                rest = lead.group(2).trim();
            }
            Matcher m = set != null ? SET.matcher("") : SET.matcher(rest);
            if (set == null && m.matches()) {
                rest = m.group(1).trim();
                set = m.group(2).toUpperCase();
            }
            if (rest.isEmpty()) continue;   // R15 screens-firstrun: only markers or tags ("1 <b>"): it used to be an HTTP 500
            PaperCard card = find(rest, set, unknown < 30);   // R14 shell: no fuzzy search past 30 unknown names
            JsonObject info = new JsonObject();
            info.addProperty("line", lineNo);
            info.addProperty("typed", rest);
            info.addProperty("count", count);
            info.addProperty("ok", card != null);
            lines.add(info);
            if (card == null) {
                List<String> sug = ++unknown <= 30 ? suggestionList(rest) : List.of();   // R14 shell
                JsonArray sj = new JsonArray();
                sug.forEach(sj::add);
                info.add("suggestions", sj);
                // 0.2.4 import audit: say what the name is (a real card Forge has no rules for yet, or a name the game does
                // not know); the Deck editor offers "Play without these cards"
                String note = unknownNote(rest);
                info.addProperty("note", note);
                if (ScryfallBulk.card(rest) != null) info.addProperty("tooNew", true);
                problems.add("unknown card: \"" + rest + "\"" + (sug.isEmpty() ? " - " + note : " - did you mean " + String.join(", ", sug) + "?"));
                continue;
            }
            info.addProperty("name", card.getName());
            if (!sawHeader && target == DeckSection.Main) {   // R15 screens-firstrun: sorted into sections below
                loose.add(new Object[] {block, card, count, info});
                blockHasCards = true;
            } else {
                deck.getOrCreate(target).add(card, count);
                info.addProperty("section", target.name().toLowerCase());   // R15 screens-firstrun: see lines() in parse
                if (companionSec && !sbLine && target == DeckSection.Sideboard) { companions.add(card, count); companionLines.add(info); }
            }
            sawCards = true;
        }
        // R15 screens-firstrun: a list without section lines. Commander: a last block (MTGO: the 99, a blank line, the
        // commander) or else a first block (by hand: the commander, a blank line, the rest) of 1-2 cards that can lead a
        // deck is the commander; every other block is the deck (it used to become the sideboard, so a list typed in groups
        // lost most of its cards and its commander). Constructed: a last block of up to 15 cards after 60 or more is the
        // sideboard (MTGO / MTGGoldfish exports).
        if (!loose.isEmpty()) {
            int last = (int) loose.get(loose.size() - 1)[0];
            boolean noCmd = !deck.has(DeckSection.Commander) || deck.get(DeckSection.Commander).isEmpty();
            int cmdBlock = -1, sideBlock = -1;
            if (commander && noCmd) {
                if (last > 0 && commanderBlock(loose, last)) cmdBlock = last;
                else if ((last > 0 || deck.getMain().countAll() > 0) && commanderBlock(loose, 0)) cmdBlock = 0;
            } else if (!commander && last > 0) {
                int lastCount = 0, all = 0;
                for (Object[] e : loose) { all += (int) e[2]; if ((int) e[0] == last) lastCount += (int) e[2]; }
                if (lastCount <= 15 && all - lastCount >= 60) sideBlock = last;
            }
            for (Object[] e : loose) {
                int b = (int) e[0];
                DeckSection s = b == cmdBlock ? DeckSection.Commander : b == sideBlock ? DeckSection.Sideboard : DeckSection.Main;
                deck.getOrCreate(s).add((PaperCard) e[1], (int) e[2]);
                ((JsonObject) e[3]).addProperty("section", s.name().toLowerCase());
            }
        }
        // 0.2.4 import audit (A1): an MTGO-style export of a deck with a companion has the commander AND the companion in
        // the sideboard; the card with the Companion keyword is the companion (it used to become a second commander)
        if (commander && !deck.has(DeckSection.Commander) && deck.has(DeckSection.Sideboard) && companions.isEmpty()
                && deck.get(DeckSection.Sideboard).countAll() == 2) {
            List<PaperCard> side2 = deck.get(DeckSection.Sideboard).toFlatList();
            for (PaperCard pc : side2) {
                if (!isCompanion(pc) || side2.stream().noneMatch(o -> o != pc && o.getRules().canBeCommander())) continue;
                companions.add(pc, 1);
                for (var l : lines) {
                    JsonObject o = l.getAsJsonObject();
                    if (o.has("name") && pc.getName().equals(o.get("name").getAsString()) && o.has("section")
                            && "sideboard".equals(o.get("section").getAsString())) companionLines.add(o);
                }
                break;
            }
        }
        // MTGO-style Commander export: no commander marked, the commander is the 1-2 card "sideboard"
        // (2026-12-18 final QA, minor 1: not a companion; a companion stays in the sideboard, outside the deck)
        if (commander && !deck.has(DeckSection.Commander) && deck.has(DeckSection.Sideboard)
                && deck.get(DeckSection.Sideboard).countAll() - companions.countAll() <= 2
                && (companions.isEmpty() || deck.get(DeckSection.Sideboard).countAll() > companions.countAll())) {
            forge.deck.CardPool side = deck.get(DeckSection.Sideboard);
            forge.deck.CardPool cmd = new forge.deck.CardPool();
            cmd.addAll(side);
            cmd.removeAll(companions);
            if (sideCanCommand(cmd, deck)) {   // 0.3.3 (deck audit): only cards that can be the commander(s)
            deck.getOrCreate(DeckSection.Commander).addAll(cmd);
            for (var l : lines) {   // R15 screens-firstrun: those lines are the commander now
                JsonObject o = l.getAsJsonObject();
                if (o.has("section") && "sideboard".equals(o.get("section").getAsString()) && !companionLines.contains(o)) o.addProperty("section", "commander");
            }
            side.clear();
            side.addAll(companions);
            }   // else: a sideboard of cards that can't command stays the sideboard (outside the deck), as listed
        }
        // R14 shell: a Commander list checked as Constructed: the commander is simply one more card of the deck
        if (!commander && deck.has(DeckSection.Commander) && !deck.get(DeckSection.Commander).isEmpty()) {
            deck.getMain().addAll(deck.get(DeckSection.Commander));
            deck.get(DeckSection.Commander).clear();
        }
        if (commander && !chosenCommanders.isEmpty()) chooseCommanders(deck, chosenCommanders);
        Result r = check(name, deck, problems, commander);
        return new Result(r.name(), r.deck(), r.problems(), r.legality(), lines, deck);
    }

    /** R15 screens-firstrun: block b of a headerless list is 1-2 single cards that can each be a commander. */
    private static boolean commanderBlock(List<Object[]> loose, int b) {
        int n = 0;
        for (Object[] e : loose) {
            if ((int) e[0] != b) continue;
            if ((int) e[2] != 1 || !((PaperCard) e[1]).getRules().canBeCommander()) return false;
            n++;
        }
        return n >= 1 && n <= 2;
    }

    /** Make exactly these cards the commanders (moving the old ones back into the deck). */
    static void chooseCommanders(Deck deck, List<String> names) {
        // 0.3.3 (deck audit): a pick left over from the previous list (not in this one) used to empty this list's own
        // Commander section ("No commander yet"): when no pick is in the deck, the list's own commanders stay
        boolean anyHere = false;
        for (String n : names) {
            for (DeckSection sec : List.of(DeckSection.Commander, DeckSection.Main)) {
                if (!deck.has(sec)) continue;
                for (PaperCard pc : deck.get(sec).toFlatList()) if (pc.getName().equalsIgnoreCase(n)) anyHere = true;
            }
        }
        if (!anyHere) return;
        if (deck.has(DeckSection.Commander)) {
            deck.getMain().addAll(deck.get(DeckSection.Commander));
            deck.get(DeckSection.Commander).clear();
        }
        for (String n : names) {
            for (PaperCard pc : deck.getMain().toFlatList()) {
                if (pc.getName().equalsIgnoreCase(n)) {
                    deck.getMain().remove(pc, 1);
                    deck.getOrCreate(DeckSection.Commander).add(pc, 1);
                    break;
                }
            }
        }
    }

    /**
     * Cards in the deck that may be a commander (legendary creatures etc.; Forge decides). 2026-12-18 final QA (minor 1):
     * the commanders and the main deck only: a companion or sideboard card is outside the deck (chooseCommanders takes
     * a pick from the main deck, so such a pick never became the commander anyway).
     */
    static List<String> commanderOptions(Deck deck) {
        java.util.TreeSet<String> out = new java.util.TreeSet<>();
        for (DeckSection sec : List.of(DeckSection.Commander, DeckSection.Main)) {
            if (!deck.has(sec)) continue;
            for (PaperCard pc : deck.get(sec).toFlatList()) if (pc.getRules().canBeCommander()) out.add(pc.getName());
        }
        return new ArrayList<>(out);
    }

    /** A deck as a plain text list (Commander / Deck / Sideboard sections), e.g. to show a .dck in the paste box. */
    static String toText(Deck deck) {
        StringBuilder b = new StringBuilder();
        for (DeckSection sec : List.of(DeckSection.Commander, DeckSection.Main, DeckSection.Sideboard)) {
            if (!deck.has(sec) || deck.get(sec).isEmpty()) continue;
            b.append(sec == DeckSection.Main ? "Deck" : sec.name()).append('\n');
            for (var e : deck.get(sec)) b.append(e.getValue()).append(' ').append(e.getKey().getName()).append('\n');
            b.append('\n');
        }
        return b.toString().trim() + "\n";
    }

    /** Forge's legality check; unknown cards or a Commander deck without commander make it unplayable. */
    private static Result check(String name, Deck deck, List<String> problems, boolean commander) {
        if (commander && (!deck.has(DeckSection.Commander) || deck.get(DeckSection.Commander).isEmpty())) {
            problems.add("no commander: put it under a \"Commander\" line (or mark it *CMDR*)");
        }
        // R14 shell: say why a list with no playable cards can't start (it used to fail without a reason)
        if (deck.getMain().countAll() == 0 && problems.stream().noneMatch(p -> p.startsWith("unknown card"))) {
            problems.add("no cards in the deck yet: list them one per line" + (commander ? " under a \"Deck\" line" : ""));
        }
        String legality = (commander ? DeckFormat.Commander : DeckFormat.Constructed).getDeckConformanceProblem(deck);
        boolean playable = problems.isEmpty() && deck.getMain().countAll() > 0;
        return new Result(name, playable ? deck : null, problems, legality);
    }

    /** Forge's card by name (and set if it has that printing); also "Front // Back" and punctuation/accent slips. */
    static PaperCard find(String name, String set) { return find(name, set, true); }

    /** fuzzy = false: exact names only (R14 shell: a pasted wall of non-card text stays fast). */
    static PaperCard find(String name, String set, boolean fuzzy) {
        var db = FModel.getMagicDb().getCommonCards();
        name = name.replace("\u00C6", "Ae").replace("\u00E6", "ae");   // R14 shell: older lists spell Aether Vial with the AE ligature
        // 0.3.3 (decks audit §8): two faces written with one slash, spaces or not ("Brazen Borrower/Petty Theft" was unknown):
        // the first face, but only when the second half really is the card's other face ("Start / Fire" quietly became
        // Start // Finish)
        String[] halves = name.split("\\s*/{1,2}\\s*", 2);
        for (String n : halves.length == 2 ? List.of(name, halves[0]) : List.of(name)) {
            PaperCard pc = set != null ? db.getCard(n, set) : null;
            if (pc == null) pc = db.getCard(n);
            if (pc == null) continue;
            if (n != name && !otherFaceIs(pc, halves[1])) continue;
            return pc;
        }
        // 0.2.4 import audit (C1): a flavour / Universes Within name printed on a card ("Godzilla, Doom Inevitable",
        // "Optimus Prime") that Forge's own flavour index does not know: the real card (DeckImportFlavorNames, from Scryfall)
        String real = DeckImportFlavorNames.realName(CardLookup.key(name));
        if (real != null) {
            PaperCard pc = db.getCard(real);
            if (pc == null && real.contains(" // ")) pc = db.getCard(real.substring(0, real.indexOf(" // ")));
            if (pc != null) return pc;
        }
        // the same name up to case, spacing and punctuation ("Lim Duls Vault", "Fire/Ice"): a cheap index lookup, so also past
        // 30 unknown names (0.3.3, decks audit §8: those were refused); only the slow typo search is skipped there
        String found = CardLookup.exactName(name);
        if (found == null && fuzzy) {
            JsonObject j = lookup(name);
            if (j.get("found").getAsBoolean() && "exact".equals(j.get("match").getAsString())) found = j.get("name").getAsString();
        }
        if (found == null) return null;
        // 0.3.3 (decks audit §8): a bare "Goblin" quietly became "_____ Goblin" (blanks don't count in the match key)
        if (found.contains("_") && !name.contains("_")) return null;
        return db.getCard(found);
    }

    /** The card's other face (split, adventure, transform, MDFC) is this name (case and spacing ignored). */
    private static boolean otherFaceIs(PaperCard pc, String half) {
        String want = CardLookup.key(half);
        if (want.isEmpty()) return false;
        for (String face : pc.getName().split("\\s*//\\s*")) if (CardLookup.key(face).equals(want)) return true;
        try {
            var other = pc.getRules().getOtherPart();
            if (other != null && CardLookup.key(other.getName()).equals(want)) return true;
            // 0.3.3 (channel review): a meld card's melded side lives on its partner ("Bruna, the Fading Light // Brisela,
            // Voice of Nightmares": Brisela is Gisela's other face)
            String meld = pc.getRules().getMeldWith();
            if (meld != null && !meld.isEmpty()) {
                PaperCard partner = FModel.getMagicDb().getCommonCards().getCard(meld);
                var melded = partner == null ? null : partner.getRules().getOtherPart();
                if (melded != null && CardLookup.key(melded.getName()).equals(want)) return true;
            }
        } catch (RuntimeException e) { /* single-faced */ }
        return false;
    }

    /**
     * Up to 3 card names Forge knows that look like name (CardLookup's typo match first, then its suggestions).
     * 0.2.4 import audit: only names that really look like it: a small typo away (at most 40% of the letters changed), or
     * containing every word of what was typed (a partial name, "mothman"). A card Forge lacks used to get unrelated
     * names that merely share a word ("Doom Foretold" for "Muad'Dib, Prophet Foretold").
     */
    static List<String> suggestionList(String name) {
        JsonObject j = lookup(name);
        List<String> s = new ArrayList<>();
        if (j.get("found").getAsBoolean()) s.add(j.get("name").getAsString());
        if (j.has("suggestions")) for (var e : j.getAsJsonArray("suggestions")) if (!s.contains(e.getAsString()) && similar(name, e.getAsString())) s.add(e.getAsString());
        return s.subList(0, Math.min(3, s.size()));
    }

    static boolean similar(String typed, String card) {
        String a = CardLookup.key(typed), b = CardLookup.key(card);
        if (a.isEmpty()) return false;
        String[] faces = card.split("\\s+//\\s+");
        for (String f : faces) {
            String k = CardLookup.key(f);
            if (CardLookup.distance(a, k) <= Math.max(1, Math.round(0.4 * Math.max(a.length(), k.length())))) return true;
        }
        boolean all = true;
        for (String w : a.split(" ")) if (!(" " + b + " ").contains(" " + w + " ")) { all = false; break; }
        return all;
    }

    /** A card with the Companion keyword (Lurrus, Jegantha, Kaheera...). */
    static boolean isCompanion(PaperCard pc) {
        for (String k : pc.getRules().getMainPart().getKeywords()) if (k.startsWith("Companion")) return true;
        return false;
    }

    /**
     * 0.2.4 import audit: the plain-English reason a line is not a card of the game. With the app's Scryfall index (Deck
     * Lab online insights) a real card Forge has no rules for yet is named as such; otherwise the name is simply unknown.
     */
    static String unknownNote(String typed) {
        ScryfallBulk.Info i = ScryfallBulk.card(typed);
        if (i != null) return i.name() + " is too new (or too unusual) for the game's rules engine: Forge has no rules for it yet, so it can only be left out.";
        return "the game's card database has no card called \"" + typed + "\" (a misspelling, a card too new for the rules engine, or not a Magic card).";
    }

    // R14 shell: the editor re-checks the whole list as you type; each fuzzy lookup costs ~150 ms, so remember the
    // last answers (a card update needs a restart anyway, so they cannot go stale while the app runs).
    private static final java.util.Map<String, JsonObject> LOOKUPS = java.util.Collections.synchronizedMap(
            new java.util.LinkedHashMap<>(256, 0.75f, true) {
                @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, JsonObject> e) { return size() > 2000; }
            });

    private static JsonObject lookup(String name) {
        JsonObject j = LOOKUPS.get(name);
        if (j == null) { j = CardLookup.lookup(name); LOOKUPS.put(name, j); }
        return j;
    }

    /** CLI: check deck files. DeckImport [--format commander|constructed] file-or-folder... */
    public static void main(String[] args) {
        boolean commander = true;
        List<File> files = new ArrayList<>();
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--format")) commander = args[++i].equalsIgnoreCase("commander");
            else files.add(new File(args[i]));
        }
        int bad = 0;
        for (File f : files) {
            File[] list = f.isDirectory() ? f.listFiles(x -> x.isFile() && !x.getName().startsWith(".")) : new File[] {f};
            if (list == null) continue;
            java.util.Arrays.sort(list);
            for (File d : list) {
                if (d.getName().equalsIgnoreCase("README.txt")) continue;
                Result r = read(d, commander);
                System.out.println((r.ok() ? "OK   " : "FAIL ") + d.getName() + (r.ok() ? " (" + r.deck().getAllCardsInASinglePool().countAll() + " cards)" : ""));
                for (String p : r.problems()) System.out.println("     " + p);
                if (r.legality() != null) System.out.println("     legality (Forge): " + r.legality());
                if (!r.ok()) bad++;
            }
        }
        System.exit(bad == 0 ? 0 : 1);
    }
}
