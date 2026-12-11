// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Round 10 value pack: an ESTIMATE of a Commander deck's bracket under Wizards' Commander Brackets (beta; see
 * bridge/web/app/data/commander-brackets.json for the rules, the dated Game Changers list and its source).
 *
 * What it looks at, per the current official rules (Oct 21 2025 / Feb 9 2026):
 *   - Game Changers: 0 = Brackets 1-2, 1-3 = Bracket 3, 4+ = Bracket 4.
 *   - Mass land denial (a curated list): Bracket 4+.
 *   - Extra turns (from the rules text "extra turn"): one or two are fine in Brackets 2-3 (not chained);
 *     three or more are counted as "likely to chain" = Bracket 4.
 *   - Two-card combos (a small curated list of well-known ones): any = at least Bracket 3; one that can win or lock
 *     early = Bracket 4.
 *   - Tutors (rules text "search your library for a ... card", lands left out): shown for information only; Wizards
 *     removed the tutor limits in October 2025 (efficient tutors are Game Changers now).
 * Bracket 1 (Exhibition) is about theme and intent, so it is never assigned; Bracket 5 (cEDH) only for lists that
 * look like it on every count (many Game Changers, many tutors and an early combo). The answer is always labelled
 * "estimated". Pure Java (no Forge) except cardsOf(Deck), so it can be tested without the card database.
 */
final class BracketAnalyzer {
    private BracketAnalyzer() {}

    /** One card of the deck: name, copies, its rules text (may be empty), commander or not. */
    record Card(String name, int count, String oracle, boolean commander) {}

    record Combo(List<String> cards, String what, boolean early) {}

    /** The data file: dated Game Changers list plus Proliferate's curated lists. */
    static final class Data {
        final String listDate, checked, source, sourceUpdate, machineSource;
        final Map<String, String> gameChangers = new HashMap<>();   // lower-case name -> official spelling
        final Map<String, String> massLandDenial = new HashMap<>();
        final Map<String, String> extraTurns = new HashMap<>();
        final List<Combo> combos = new ArrayList<>();
        final JsonArray brackets;
        final String origin;   // "bundled" or "downloaded"

        Data(JsonObject o, String origin) {
            this.origin = origin;
            listDate = str(o, "listDate");
            checked = str(o, "checked");
            source = str(o, "source");
            sourceUpdate = str(o, "sourceUpdate");
            machineSource = str(o, "machineSource");
            fill(o, "gameChangers", gameChangers);
            fill(o, "massLandDenial", massLandDenial);
            fill(o, "extraTurns", extraTurns);
            if (o.has("combos")) {
                for (JsonElement e : o.getAsJsonArray("combos")) {
                    JsonObject c = e.getAsJsonObject();
                    List<String> cards = new ArrayList<>();
                    for (JsonElement n : c.getAsJsonArray("cards")) cards.add(n.getAsString());
                    combos.add(new Combo(cards, str(c, "what"), c.has("early") && c.get("early").getAsBoolean()));
                }
            }
            brackets = o.has("brackets") ? o.getAsJsonArray("brackets") : new JsonArray();
        }

        private static void fill(JsonObject o, String key, Map<String, String> into) {
            if (!o.has(key) || !o.get(key).isJsonArray()) return;
            for (JsonElement e : o.getAsJsonArray(key)) into.put(norm(e.getAsString()), e.getAsString());
        }

        /** The Game Changers list replaced by another (downloaded) one; everything else stays. */
        Data withGameChangers(List<String> names, String date, String checkedOn, String origin0) {
            JsonObject o = toJson();
            JsonArray gc = new JsonArray();
            names.forEach(gc::add);
            o.add("gameChangers", gc);
            o.addProperty("listDate", date);
            o.addProperty("checked", checkedOn);
            return new Data(o, origin0);
        }

        JsonObject toJson() {
            JsonObject o = new JsonObject();
            o.addProperty("listDate", listDate);
            o.addProperty("checked", checked);
            o.addProperty("source", source);
            o.addProperty("sourceUpdate", sourceUpdate);
            o.addProperty("machineSource", machineSource);
            o.add("gameChangers", names(gameChangers));
            o.add("massLandDenial", names(massLandDenial));
            o.add("extraTurns", names(extraTurns));
            JsonArray cs = new JsonArray();
            for (Combo c : combos) {
                JsonObject j = new JsonObject();
                JsonArray cards = new JsonArray();
                c.cards().forEach(cards::add);
                j.add("cards", cards);
                j.addProperty("what", c.what());
                j.addProperty("early", c.early());
                cs.add(j);
            }
            o.add("combos", cs);
            o.add("brackets", brackets);
            return o;
        }

        private static JsonArray names(Map<String, String> m) {
            JsonArray a = new JsonArray();
            m.values().stream().sorted(String.CASE_INSENSITIVE_ORDER).forEach(a::add);
            return a;
        }

        String bracketName(int n) {
            for (JsonElement e : brackets) {
                JsonObject b = e.getAsJsonObject();
                if (b.get("n").getAsInt() == n) return str(b, "name");
            }
            return switch (n) { case 1 -> "Exhibition"; case 2 -> "Core"; case 3 -> "Upgraded"; case 4 -> "Optimized"; default -> "cEDH"; };
        }
    }

    /** Reads a data file (the bundled one or a downloaded copy). */
    static Data load(Path file, String origin) throws java.io.IOException {
        return new Data(JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject(), origin);
    }

    /** Names are compared in lower case, without accents' worth of fuss: "Lim-Dûl" stays as typed. */
    static String norm(String name) {
        return name == null ? "" : name.trim().toLowerCase(Locale.ROOT).replace('’', '\'');
    }

    /** "Boom // Bust" also matches "Boom"; "Tergrid, God of Fright // Tergrid's Lantern" matches "Tergrid, God of Fright". */
    private static String lookup(Map<String, String> m, String name) {
        String n = norm(name);
        String hit = m.get(n);
        if (hit == null && n.contains(" // ")) hit = m.get(n.substring(0, n.indexOf(" // ")));
        return hit;
    }

    // ------------------------------------------------------------------ rules text checks

    private static final Pattern EXTRA_TURN = Pattern.compile(
            "(?i)\\btakes?\\s+(?:an?|one|two|three|that many|x)?\\s*extra turns?\\b|\\bextra turn after this one\\b");
    private static final Pattern NO_EXTRA = Pattern.compile("(?i)can(?:'|no)t take extra turns|skips? (?:that|their|the) extra turn");
    private static final Pattern TUTOR = Pattern.compile(
            "(?i)search(?:es)? (?:your|their|his or her|its owner's) library for (?:a|an|one|two|three|up to \\w+|any number of|x)\\b([^.]*?)\\bcards?\\b");
    private static final Pattern LANDISH = Pattern.compile(
            "(?i)\\b(?:lands?|plains|island|swamp|mountain|forest|basic|gate|desert|locus|wastes)\\b");

    static boolean isExtraTurn(String oracle) {
        if (oracle == null || oracle.isBlank()) return false;
        String t = NO_EXTRA.matcher(oracle.replace("\\n", "\n")).replaceAll(" ");
        return EXTRA_TURN.matcher(t).find();
    }

    /** A card that puts a nonland card of your choice from your library into your hand / onto the battlefield. */
    static boolean isTutor(String oracle) {
        if (oracle == null || oracle.isBlank()) return false;
        String t = oracle.replace("\\n", "\n");
        if (t.toLowerCase(Locale.ROOT).contains("card named") || t.toLowerCase(Locale.ROOT).contains("cards named")) return false;
        Matcher m = TUTOR.matcher(t);
        while (m.find()) {
            if (!LANDISH.matcher(m.group(1)).find()) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ the analysis

    /**
     * cards: every card of the deck (commanders included). Returns
     * {"ok":true,"applies":bool,"bracket":n,"name":"Upgraded","label":"Bracket 3 · Upgraded (estimated)","estimated":true,
     *  "reasons":[..],"notes":[..],"gameChangers":[..],"massLandDenial":[..],"extraTurns":[..],"tutors":[..],
     *  "combos":[{"cards":[a,b],"what","early"}],"list":{"date","source","count","origin"}}.
     * applies = false for a deck without a commander (brackets are a Commander thing); the numbers are still there.
     */
    static JsonObject analyze(List<Card> cards, Data data) {
        Set<String> gc = new LinkedHashSet<>(), mld = new LinkedHashSet<>(), extra = new LinkedHashSet<>(), tutors = new LinkedHashSet<>();
        Map<String, String> have = new HashMap<>();   // lower-case names (and front faces) in the deck
        boolean anyCommander = false;
        int total = 0;
        for (Card c : cards) {
            if (c.name() == null || c.name().isBlank()) continue;
            total += Math.max(1, c.count());
            anyCommander |= c.commander();
            String n = norm(c.name());
            have.put(n, c.name());
            if (n.contains(" // ")) have.put(n.substring(0, n.indexOf(" // ")), c.name());
            String g = lookup(data.gameChangers, c.name());
            if (g != null) gc.add(g);
            String m = lookup(data.massLandDenial, c.name());
            if (m != null) mld.add(m);
            boolean oracleKnown = c.oracle() != null && !c.oracle().isBlank();
            if (oracleKnown ? isExtraTurn(c.oracle()) : lookup(data.extraTurns, c.name()) != null) extra.add(c.name());
            if (oracleKnown && isTutor(c.oracle())) tutors.add(c.name());
        }
        List<Combo> found = new ArrayList<>();
        for (Combo combo : data.combos) {
            boolean all = true;
            for (String piece : combo.cards()) if (!have.containsKey(norm(piece))) { all = false; break; }
            if (all) found.add(combo);
        }
        boolean earlyCombo = found.stream().anyMatch(Combo::early);

        List<String> reasons = new ArrayList<>(), notes = new ArrayList<>();
        int bracket = 2;
        if (gc.size() >= 4) {
            bracket = 4;
            reasons.add(gc.size() + " Game Changers (Bracket 3 allows up to three)");
        } else if (!gc.isEmpty()) {
            bracket = 3;
            reasons.add(gc.size() + " Game Changer" + (gc.size() == 1 ? "" : "s") + " (Brackets 1 and 2 allow none, Bracket 3 up to three)");
        }
        if (!mld.isEmpty()) {
            bracket = Math.max(bracket, 4);
            reasons.add("Mass land denial: " + String.join(", ", mld) + " (only Brackets 4 and 5)");
        }
        if (extra.size() >= 3) {
            bracket = Math.max(bracket, 4);
            reasons.add(extra.size() + " extra-turn cards, likely to chain (Brackets 2 and 3 don't chain extra turns)");
        } else if (!extra.isEmpty()) {
            reasons.add(extra.size() + " extra-turn card" + (extra.size() == 1 ? "" : "s") + ": fine in Brackets 2 and 3 as long as they aren't chained");
        }
        for (Combo c : found) {
            String pair = String.join(" + ", c.cards());
            if (c.early()) {
                bracket = Math.max(bracket, 4);
                reasons.add("Two-card combo that can end the game early: " + pair + " (" + c.what() + ")");
            } else {
                bracket = Math.max(bracket, 3);
                reasons.add("Two-card combo: " + pair + " (" + c.what() + "; Bracket 3 allows it only after turn six)");
            }
        }
        if (bracket == 4 && gc.size() >= 6 && earlyCombo && tutors.size() >= 5) {
            bracket = 5;
            reasons.add("Many Game Changers, " + tutors.size() + " tutors and an early combo: built like a competitive (cEDH) list");
        }
        if (reasons.isEmpty()) reasons.add("No Game Changers, mass land denial, chained extra turns or known two-card combos");
        if (!tutors.isEmpty()) notes.add(tutors.size() + " tutor" + (tutors.size() == 1 ? "" : "s") + " (no longer limits the bracket since October 2025; shown for information)");
        if (bracket == 2) notes.add("Bracket 1 (Exhibition) is about theme and intent: pick it yourself if the deck is built that way.");
        if (bracket == 4) notes.add("Bracket 5 (cEDH) is about building for the competitive metagame; this estimate only says 5 when a list looks like it on every count.");
        notes.add("Estimated from the list only: Wizards' brackets also ask how the deck plays, so talk it over with your table.");
        if (found.isEmpty()) notes.add("Combos are checked against a short list of well-known two-card combos only.");

        JsonObject out = new JsonObject();
        out.addProperty("ok", true);
        out.addProperty("applies", anyCommander);
        out.addProperty("bracket", bracket);
        out.addProperty("name", data.bracketName(bracket));
        out.addProperty("label", "Bracket " + bracket + " · " + data.bracketName(bracket) + " (estimated)");
        out.addProperty("estimated", true);
        out.addProperty("cards", total);
        out.add("reasons", array(reasons));
        out.add("notes", array(notes));
        out.add("gameChangers", array(gc));
        out.add("massLandDenial", array(mld));
        out.add("extraTurns", array(extra));
        out.add("tutors", array(tutors));
        JsonArray combos = new JsonArray();
        for (Combo c : found) {
            JsonObject j = new JsonObject();
            j.add("cards", array(c.cards()));
            j.addProperty("what", c.what());
            j.addProperty("early", c.early());
            combos.add(j);
        }
        out.add("combos", combos);
        JsonObject list = new JsonObject();
        list.addProperty("date", data.listDate);
        list.addProperty("checked", data.checked);
        list.addProperty("source", data.source);
        list.addProperty("count", data.gameChangers.size());
        list.addProperty("origin", data.origin);
        out.add("list", list);
        return out;
    }

    /** A short form for tiles and the precon cache: {"bracket":3,"name":"Upgraded","gc":2,"applies":true}. */
    static JsonObject brief(JsonObject full) {
        JsonObject o = new JsonObject();
        o.add("bracket", full.get("bracket"));
        o.add("name", full.get("name"));
        o.addProperty("gc", full.getAsJsonArray("gameChangers").size());
        o.add("applies", full.get("applies"));
        return o;
    }

    private static JsonArray array(Iterable<String> items) {
        JsonArray a = new JsonArray();
        for (String s : items) a.add(s);
        return a;
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : "";
    }

    // ------------------------------------------------------------------ Forge decks

    /** The main deck and commander(s) of a Forge deck (sideboard / maybeboard left out). */
    static List<Card> cardsOf(forge.deck.Deck deck) {
        List<Card> out = new ArrayList<>();
        for (Map.Entry<forge.deck.DeckSection, forge.deck.CardPool> part : deck) {
            forge.deck.DeckSection s = part.getKey();
            if (s != forge.deck.DeckSection.Main && s != forge.deck.DeckSection.Commander) continue;
            for (Map.Entry<forge.item.PaperCard, Integer> e : part.getValue()) {
                forge.item.PaperCard pc = e.getKey();
                String oracle = "";
                try {
                    forge.card.CardRules r = pc.getRules();
                    StringBuilder sb = new StringBuilder();
                    if (r.getMainPart() != null && r.getMainPart().getOracleText() != null) sb.append(r.getMainPart().getOracleText());
                    if (r.getOtherPart() != null && r.getOtherPart().getOracleText() != null) sb.append('\n').append(r.getOtherPart().getOracleText());
                    oracle = sb.toString();
                } catch (RuntimeException ignored) {
                    // no rules text: the curated lists still apply
                }
                out.add(new Card(pc.getName(), e.getValue(), oracle, s == forge.deck.DeckSection.Commander));
            }
        }
        return out;
    }
}
