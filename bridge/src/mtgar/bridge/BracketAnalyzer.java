// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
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
 * The rules are those of Wizards' Commander Brackets Beta update of December 14 2026 (RULES_VERSION):
 *   1 Exhibition, 2 Battlecruiser, 3 Clash, 4 High-Power, 5 Unlimited (the old 4 Optimized and 5 cEDH merged).
 *   Limits per bracket (the most a deck may have; no entry = no limit):
 *                              B1  B2  B3  B4  B5
 *     Game Changers             0   0   3   6   -
 *     ... of them Permanent     0   0   0   3   -     (fastMana in the data file; Sol Ring is not a Game Changer)
 *         Fast Mana
 *     extra-turn cards          1   1   1   -   -     (Wizards: "do you intend to take more than one extra turn?";
 *                                                      two or more extra-turn cards read as that intent)
 *     two-card combos           0   0   0   -   -     (the deck's own; a combo that needs an opponent's card is fine)
 *     mass land denial          0   0   0   0   -
 * The estimate is the lowest bracket from 2 up whose limits the list meets: Bracket 2 by default; any Game Changer
 * = 3; a fast-mana Game Changer, more than three Game Changers, a known two-card combo or two+ extra-turn cards = 4;
 * more than six Game Changers, more than three fast-mana Game Changers or any mass land denial = 5.
 * Bracket 1 (Exhibition) is about theme and intent, so it is never assigned (a note says so); a list that also looks
 * like cEDH (many Game Changers, tutors and an early combo) only gets a note inside Bracket 5. "early" on a combo and
 * tutors are shown for information only. The answer also carries a per-bracket checklist (each limit, pass / fail and
 * the cards responsible) and the fewest cards to take out to reach each lower bracket ("toReach", "stepDown").
 * The answer is always labelled "estimated". Pure Java (no Forge) except cardsOf(Deck), so it can be tested without
 * the card database.
 */
final class BracketAnalyzer {
    private BracketAnalyzer() {}

    /** The Wizards update these rules follow; part of every cache key, so answers worked out under older rules are redone. */
    static final String RULES_VERSION = "2026-12-14";

    static final int NO_LIMIT = Integer.MAX_VALUE;

    /** The most Game Changers a deck of bracket b may have. */
    static int gcLimit(int b) { return b <= 2 ? 0 : b == 3 ? 3 : b == 4 ? 6 : NO_LIMIT; }

    /** The most Permanent Fast Mana Game Changers a deck of bracket b may have. */
    static int fastLimit(int b) { return b <= 3 ? 0 : b == 4 ? 3 : NO_LIMIT; }

    /** The most extra-turn cards (more than one = the intent to take several extra turns). */
    static int extraLimit(int b) { return b <= 3 ? 1 : NO_LIMIT; }

    /** The most two-card combos the deck builds itself. */
    static int comboLimit(int b) { return b <= 3 ? 0 : NO_LIMIT; }

    /** The most mass land denial cards. */
    static int mldLimit(int b) { return b <= 4 ? 0 : NO_LIMIT; }

    /** Game Changer lands (the analyzer does not always know card types; Card.land() covers the rest). */
    static final Set<String> GC_LANDS = Set.of("ancient tomb", "gaea's cradle", "gemstone caverns", "mishra's workshop", "serra's sanctum",
            "field of the dead", "glacial chasm", "the tabernacle at pendrell vale");

    /** One card of the deck: name, copies, its rules text (may be empty), commander or not, a land or not. */
    record Card(String name, int count, String oracle, boolean commander, boolean land) {
        Card(String name, int count, String oracle, boolean commander) { this(name, count, oracle, commander, false); }
    }

    record Combo(List<String> cards, String what, boolean early) {}

    /** The data file: dated Game Changers list plus Proliferate's curated lists. */
    static final class Data {
        final String listDate, checked, source, sourceUpdate, sourceBanned, machineSource, nextReview, rulesVersion;
        final int version;
        final Map<String, String> gameChangers = new HashMap<>();   // lower-case name -> official spelling
        final Map<String, String> fastMana = new HashMap<>();       // Permanent Fast Mana Game Changers (bundled file only)
        final Map<String, String> massLandDenial = new HashMap<>();
        final Map<String, String> extraTurns = new HashMap<>();
        final List<Combo> combos = new ArrayList<>();
        final JsonArray brackets;
        final JsonArray scheduledUpdates;
        final String origin;   // "bundled" or "downloaded"

        Data(JsonObject o, String origin) {
            this.origin = origin;
            listDate = str(o, "listDate");
            checked = str(o, "checked");
            source = str(o, "source");
            sourceUpdate = str(o, "sourceUpdate");
            sourceBanned = str(o, "sourceBanned");
            machineSource = str(o, "machineSource");
            nextReview = str(o, "nextReview");
            rulesVersion = str(o, "rulesVersion");
            version = o.has("version") && o.get("version").isJsonPrimitive() ? o.get("version").getAsInt() : 1;
            fill(o, "gameChangers", gameChangers);
            fill(o, "fastMana", fastMana);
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
            scheduledUpdates = o.has("scheduledUpdates") && o.get("scheduledUpdates").isJsonArray() ? o.getAsJsonArray("scheduledUpdates") : new JsonArray();
        }

        private static void fill(JsonObject o, String key, Map<String, String> into) {
            if (!o.has(key) || !o.get(key).isJsonArray()) return;
            for (JsonElement e : o.getAsJsonArray(key)) into.put(norm(e.getAsString()), e.getAsString());
        }

        /**
         * The Game Changers list replaced by another (downloaded) one; everything else stays, the fast-mana category
         * included (a downloaded list has names only: Scryfall has no categories).
         */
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
            o.addProperty("version", version);
            o.addProperty("rulesVersion", rulesVersion);
            o.addProperty("listDate", listDate);
            o.addProperty("checked", checked);
            o.addProperty("nextReview", nextReview);
            o.add("scheduledUpdates", scheduledUpdates);
            o.addProperty("source", source);
            o.addProperty("sourceUpdate", sourceUpdate);
            o.addProperty("sourceBanned", sourceBanned);
            o.addProperty("machineSource", machineSource);
            o.add("gameChangers", names(gameChangers));
            o.add("fastMana", names(fastMana));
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

        private JsonObject bracket(int n) {
            for (JsonElement e : brackets) {
                JsonObject b = e.getAsJsonObject();
                if (b.get("n").getAsInt() == n) return b;
            }
            return null;
        }

        String bracketName(int n) {
            JsonObject b = bracket(n);
            if (b != null && !str(b, "name").isEmpty()) return str(b, "name");
            return switch (n) { case 1 -> "Exhibition"; case 2 -> "Battlecruiser"; case 3 -> "Clash"; case 4 -> "High-Power"; default -> "Unlimited"; };
        }

        /** Wizards' "about N turns" before you could lose; 0 = no expectation (Bracket 5: fast). */
        int turns(int n) {
            JsonObject b = bracket(n);
            if (b != null && b.has("turns")) return b.get("turns").isJsonNull() ? 0 : b.get("turns").getAsInt();
            return switch (n) { case 1 -> 9; case 2 -> 8; case 3 -> 7; case 4 -> 5; default -> 0; };
        }

        String turnsText(int n) {
            int t = turns(n);
            return t > 0 ? "about " + t + " turns" : "fast games";
        }

        /** Is this Game Changer in the Permanent Fast Mana category? (Only when it is still a Game Changer.) */
        boolean isFastMana(String name) {
            return lookup(fastMana, name) != null && lookup(gameChangers, name) != null;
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
    // 2026-12-17 review: an extra turn given to an opponent (Perch Protection's "Gift an extra turn (... they take an
    // extra turn after this one.)") is not you taking extra turns
    private static final Pattern NO_EXTRA = Pattern.compile("(?i)can(?:'|no)t take extra turns|skips? (?:that|their|the) extra turn"
            + "|after that turn, that player takes an extra turn"   // 0.3.3 (lab audit): Emrakul, the Promised End gives it to the opponent
            + "|gift an extra turn\\s*\\([^)]*\\)|\\b(?:an|target|each|that) opponent takes? (?:an?|one|two) extra turns?(?: after this one)?");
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

    /** What a list holds that the brackets limit (names as the deck spells them, Game Changers as Wizards does). */
    private static final class Found {
        final Set<String> gc = new LinkedHashSet<>(), fast = new LinkedHashSet<>(), mld = new LinkedHashSet<>(), extra = new LinkedHashSet<>(),
                tutors = new LinkedHashSet<>(), commanders = new LinkedHashSet<>(), lands = new LinkedHashSet<>();
        final Map<String, String> have = new HashMap<>();   // lower-case names (and front faces) in the deck -> the deck's spelling
        final Map<String, String> deckName = new HashMap<>();   // lower-case official / deck name -> the deck's spelling
        final List<Combo> combos = new ArrayList<>();
        boolean anyCommander, solRing;
        int total;

        int count(String limit) {
            return switch (limit) {
                case "gameChangers" -> gc.size();
                case "fastMana" -> fast.size();
                case "extraTurns" -> extra.size();
                case "combos" -> combos.size();
                default -> mld.size();
            };
        }
    }

    private static Found scan(List<Card> cards, Data data, Set<String> without) {
        Found f = new Found();
        for (Card c : cards) {
            if (c.name() == null || c.name().isBlank()) continue;
            if (without != null && without.contains(norm(c.name()))) continue;
            f.total += Math.max(1, c.count());
            f.anyCommander |= c.commander();
            String n = norm(c.name());
            f.have.put(n, c.name());
            if (n.contains(" // ")) f.have.put(n.substring(0, n.indexOf(" // ")), c.name());
            if (c.commander()) f.commanders.add(c.name());
            if (c.land() || GC_LANDS.contains(n)) f.lands.add(c.name());
            if (n.equals("sol ring")) f.solRing = true;
            String g = lookup(data.gameChangers, c.name());
            if (g != null) {
                f.gc.add(g);
                f.deckName.put(norm(g), c.name());
                if (lookup(data.fastMana, c.name()) != null) f.fast.add(g);
            }
            String m = lookup(data.massLandDenial, c.name());
            if (m != null) { f.mld.add(m); f.deckName.put(norm(m), c.name()); }
            boolean oracleKnown = c.oracle() != null && !c.oracle().isBlank();
            if (oracleKnown ? isExtraTurn(c.oracle()) : lookup(data.extraTurns, c.name()) != null) f.extra.add(c.name());
            if (oracleKnown && isTutor(c.oracle())) f.tutors.add(c.name());
        }
        for (Combo combo : data.combos) {
            boolean all = true;
            for (String piece : combo.cards()) if (!f.have.containsKey(norm(piece))) { all = false; break; }
            if (all) f.combos.add(combo);
        }
        return f;
    }

    /** Does the list fit bracket b? */
    private static boolean fits(Found f, int b) {
        return f.gc.size() <= gcLimit(b) && f.fast.size() <= fastLimit(b) && f.extra.size() <= extraLimit(b)
                && f.combos.size() <= comboLimit(b) && f.mld.size() <= mldLimit(b);
    }

    /** The estimate: the lowest bracket from 2 up whose limits the list meets (Bracket 1 is the player's call). */
    private static int bracketOf(Found f) {
        for (int b = 2; b < 5; b++) if (fits(f, b)) return b;
        return 5;
    }

    static String limitLabel(String id) {
        return switch (id) {
            case "gameChangers" -> "Game Changers";
            case "fastMana" -> "Permanent Fast Mana (Game Changers)";
            case "extraTurns" -> "Extra-turn cards";
            case "combos" -> "Two-card combos";
            default -> "Mass land denial";
        };
    }

    static int limit(String id, int b) {
        return switch (id) {
            case "gameChangers" -> gcLimit(b);
            case "fastMana" -> fastLimit(b);
            case "extraTurns" -> extraLimit(b);
            case "combos" -> comboLimit(b);
            default -> mldLimit(b);
        };
    }

    static final List<String> LIMITS = List.of("gameChangers", "fastMana", "combos", "extraTurns", "massLandDenial");

    /** "Brackets 1 and 2 allow none, Bracket 3 up to three, Bracket 4 up to six" etc.: where a limit stands, in words. */
    static String allowance(String id) {
        return switch (id) {
            case "gameChangers" -> "Brackets 1 and 2 allow none, Bracket 3 up to three, Bracket 4 up to six, Bracket 5 any number";
            case "fastMana" -> "Brackets 1-3 allow none, Bracket 4 up to three, Bracket 5 any number";
            case "extraTurns" -> "Brackets 1-3 allow one (more reads as intending to take several extra turns); Bracket 4 and 5 any number";
            case "combos" -> "Brackets 1-3 allow none built into the deck; Brackets 4 and 5 allow them";
            default -> "only Bracket 5 allows it";
        };
    }

    private static List<String> comboNames(List<Combo> combos) {
        List<String> out = new ArrayList<>();
        for (Combo c : combos) out.add(String.join(" + ", c.cards()));
        return out;
    }

    private static String words(int n) {
        return switch (n) { case 0 -> "none"; case 1 -> "one"; case 2 -> "two"; case 3 -> "three"; case 4 -> "four"; case 5 -> "five"; case 6 -> "six"; default -> String.valueOf(n); };
    }

    private static String plural(int n, String one, String many) { return n + " " + (n == 1 ? one : many); }

    /**
     * cards: every card of the deck (commanders included). Returns
     * {"ok":true,"applies":bool,"bracket":n,"name":"Clash","label":"Bracket 3 · Clash (estimated)","estimated":true,
     *  "turns":7,"turnsText":"about 7 turns","rules":"2026-12-14",
     *  "reasons":[..],"notes":[..],"gameChangers":[..],"fastMana":[..],"massLandDenial":[..],"extraTurns":[..],"tutors":[..],
     *  "combos":[{"cards":[a,b],"what","early"}],
     *  "checklist":[{"bracket","name","turns","turnsText","pass","limits":[{"id","label","have","limit"(null = none),"pass","cards"}]}],
     *  "toReach":{"2":{..},"3":{..}}, "stepDown":{"from","to","name","reaches","cuts":[{"name","why","land","kinds"}],"blocked":[..]} | null,
     *  "list":{"date","checked","source","sourceUpdate","count","fastMana","origin","nextReview","version"}}.
     * applies = false for a deck without a commander (brackets are a Commander thing); the numbers are still there.
     */
    static JsonObject analyze(List<Card> cards, Data data) {
        Found f = scan(cards, data, null);
        int bracket = bracketOf(f);

        List<String> reasons = new ArrayList<>(), notes = new ArrayList<>();
        if (!f.mld.isEmpty())
            reasons.add("Mass land denial: " + String.join(", ", f.mld) + " (only Bracket 5 allows it)");
        if (f.gc.size() > 6)
            reasons.add(f.gc.size() + " Game Changers: more than Bracket 4's six, so Bracket 5");
        else if (f.gc.size() > 3)
            reasons.add(f.gc.size() + " Game Changers: more than Bracket 3's three (Bracket 4 allows up to six)");
        else if (!f.gc.isEmpty())
            reasons.add(plural(f.gc.size(), "Game Changer", "Game Changers") + ": " + String.join(", ", f.gc) + " (Brackets 1 and 2 allow none, Bracket 3 up to three)");
        if (f.fast.size() > 3)
            reasons.add(f.fast.size() + " Permanent Fast Mana Game Changers: " + String.join(", ", f.fast) + " (Bracket 4 allows up to three, so Bracket 5)");
        else if (!f.fast.isEmpty())
            reasons.add("Permanent Fast Mana: " + String.join(", ", f.fast) + " (Bracket 3 allows none; Bracket 4 up to three)");
        for (Combo c : f.combos)
            reasons.add("Two-card combo: " + String.join(" + ", c.cards()) + " (" + c.what() + "): Brackets 1-3 allow none, so at least Bracket 4");
        if (f.extra.size() >= 2)
            reasons.add(f.extra.size() + " extra-turn cards: " + String.join(", ", f.extra) + ". More than one reads as intending to take several extra turns: Bracket 4 and up");
        // 0.3.3 (lab audit): only the well-known pairs in data/commander-brackets.json are checked: say so, not "no combos"
        if (reasons.isEmpty()) reasons.add("No Game Changers, mass land denial or more than one extra-turn card, and none of the well-known two-card combos we check");

        if (f.extra.size() == 1) notes.add("One extra-turn card (" + f.extra.iterator().next() + ") is fine in Brackets 1-3, as long as you don't plan to take it again and again (heavy recursion of instants and sorceries).");
        if (f.solRing) notes.add("Sol Ring is not a Game Changer: every deck may have one.");
        long early = f.combos.stream().filter(Combo::early).count();
        if (early > 0) notes.add(plural((int) early, "combo", "combos") + " can end the game in the first few turns (shown for information: any two-card combo means Bracket 4 or 5).");
        if (!f.tutors.isEmpty()) notes.add(plural(f.tutors.size(), "tutor", "tutors") + " (no longer limits the bracket since October 2025; shown for information)");
        if (bracket == 2) notes.add("Bracket 1 (Exhibition) is about theme and intent: pick it yourself if the deck is built that way.");
        if (bracket == 5) {
            notes.add("Bracket 5 (Unlimited) includes competitive (cEDH) decks but is not only for them.");
            if (f.gc.size() >= 6 && early > 0 && f.tutors.size() >= 5)
                notes.add("This list also looks built for a competitive (cEDH) table: many Game Changers, " + f.tutors.size() + " tutors and an early combo.");
        }
        notes.add("Estimated from the list only: Wizards' brackets also ask how the deck plays, so talk it over with your table.");
        notes.add("A combo that needs an opponent's card is not counted; an accidental two-card combo still counts (Wizards suggests replacing it).");
        if (f.combos.isEmpty()) notes.add("Combos are checked against a short list of well-known two-card combos only.");

        JsonObject out = new JsonObject();
        out.addProperty("ok", true);
        out.addProperty("applies", f.anyCommander);
        out.addProperty("bracket", bracket);
        out.addProperty("name", data.bracketName(bracket));
        out.addProperty("label", "Bracket " + bracket + " · " + data.bracketName(bracket) + " (estimated)");
        out.addProperty("estimated", true);
        out.addProperty("rules", RULES_VERSION);
        out.addProperty("turns", data.turns(bracket));
        out.addProperty("turnsText", data.turnsText(bracket));
        out.addProperty("cards", f.total);
        out.add("reasons", array(reasons));
        out.add("notes", array(notes));
        out.add("gameChangers", array(f.gc));
        out.add("fastMana", array(f.fast));
        out.add("massLandDenial", array(f.mld));
        out.add("extraTurns", array(f.extra));
        out.add("tutors", array(f.tutors));
        JsonArray combos = new JsonArray();
        for (Combo c : f.combos) {
            JsonObject j = new JsonObject();
            j.add("cards", array(c.cards()));
            j.addProperty("what", c.what());
            j.addProperty("early", c.early());
            combos.add(j);
        }
        out.add("combos", combos);
        out.add("checklist", checklist(f, data));
        JsonObject toReach = new JsonObject();
        JsonElement stepDown = com.google.gson.JsonNull.INSTANCE;
        for (int t = 2; t < bracket; t++) {
            JsonObject plan = reach(cards, data, f, t);
            toReach.add(String.valueOf(t), plan);
            if (t == bracket - 1) stepDown = plan;
        }
        out.add("toReach", toReach);
        out.add("stepDown", stepDown);
        JsonObject list = new JsonObject();
        list.addProperty("date", data.listDate);
        list.addProperty("checked", data.checked);
        list.addProperty("source", data.source);
        list.addProperty("sourceUpdate", data.sourceUpdate);
        list.addProperty("count", data.gameChangers.size());
        int fastInList = 0;
        for (String k : data.fastMana.keySet()) if (data.gameChangers.containsKey(k)) fastInList++;
        list.addProperty("fastMana", fastInList);
        list.addProperty("origin", data.origin);
        list.addProperty("nextReview", data.nextReview);
        list.addProperty("version", data.version);
        out.add("list", list);
        return out;
    }

    /** Every bracket, every limit: pass / fail and the cards responsible. */
    private static JsonArray checklist(Found f, Data data) {
        JsonArray out = new JsonArray();
        for (int b = 1; b <= 5; b++) {
            JsonObject row = new JsonObject();
            row.addProperty("bracket", b);
            row.addProperty("name", data.bracketName(b));
            row.addProperty("turns", data.turns(b));
            row.addProperty("turnsText", data.turnsText(b));
            boolean all = true;
            JsonArray limits = new JsonArray();
            for (String id : LIMITS) {
                JsonObject l = new JsonObject();
                int lim = limit(id, b), have = f.count(id);
                l.addProperty("id", id);
                l.addProperty("label", limitLabel(id));
                l.addProperty("have", have);
                if (lim == NO_LIMIT) l.add("limit", com.google.gson.JsonNull.INSTANCE); else l.addProperty("limit", lim);
                boolean pass = have <= lim;
                all &= pass;
                l.addProperty("pass", pass);
                l.add("cards", array(switch (id) {
                    case "gameChangers" -> new ArrayList<>(f.gc);
                    case "fastMana" -> new ArrayList<>(f.fast);
                    case "extraTurns" -> new ArrayList<>(f.extra);
                    case "combos" -> comboNames(f.combos);
                    default -> new ArrayList<>(f.mld);
                }));
                limits.add(l);
            }
            row.addProperty("pass", all);
            if (b == 1) row.addProperty("note", "Bracket 1 is also about theme and intent; the list alone cannot say.");
            row.add("limits", limits);
            out.add(row);
        }
        return out;
    }

    /**
     * The fewest cards to take out of the list to reach bracket `target` (greedy: a card that clears two limits at once,
     * a Game Changer that is also a combo piece, goes first). Commanders are never cut: a commander that breaks a limit
     * is named in "blocked". A land cut says to put a basic land in its place.
     */
    static JsonObject reach(List<Card> cards, Data data, int target) { return reach(cards, data, scan(cards, data, null), target); }

    private static JsonObject reach(List<Card> cards, Data data, Found f, int target) {
        Map<String, List<String>> cut = new java.util.LinkedHashMap<>();   // deck name -> why
        Map<String, Set<String>> kinds = new HashMap<>();
        List<String> blocked = new ArrayList<>();
        Set<String> cmd = new HashSet<>();
        for (String c : f.commanders) cmd.add(norm(c));
        java.util.function.Function<String, String> deck = n -> f.deckName.getOrDefault(norm(n), f.have.getOrDefault(norm(n), n));
        java.util.function.BiConsumer<String, String[]> take = (name, whyKind) -> {
            cut.computeIfAbsent(name, k -> new ArrayList<>()).add(whyKind[0]);
            kinds.computeIfAbsent(name, k -> new LinkedHashSet<>()).add(whyKind[1]);
        };
        java.util.function.Predicate<String> isCut = n -> cut.containsKey(deck.apply(n));
        java.util.function.Predicate<String> isCmd = n -> cmd.contains(norm(deck.apply(n)));
        java.util.function.Predicate<String> isLand = n -> f.lands.contains(deck.apply(n)) || GC_LANDS.contains(norm(n));
        String tn = "Bracket " + target;

        // 1. mass land denial
        if (mldLimit(target) == 0) for (String m : f.mld) {
            if (isCmd.test(m)) blocked.add("Your commander " + deck.apply(m) + " is mass land denial: only Bracket 5 allows it.");
            else take.accept(deck.apply(m), new String[] { "mass land denial (only Bracket 5)", "massLandDenial" });
        }
        // 2. Permanent Fast Mana Game Changers past the allowance (spells before lands: a land needs a basic in its place)
        List<String> fast = new ArrayList<>(f.fast);
        fast.sort(Comparator.comparing((String n) -> isLand.test(n) ? 1 : 0));
        int fastOver = fast.size() - fastLimit(target);
        for (String n : fast) {
            if (fastOver <= 0) break;
            if (isCmd.test(n)) continue;
            take.accept(deck.apply(n), new String[] { "Permanent Fast Mana (" + tn + " allows " + words(fastLimit(target)) + ")", "fastMana" });
            fastOver--;
        }
        if (fastOver > 0) blocked.add("Your commander is Permanent Fast Mana: " + tn + " allows " + words(fastLimit(target)) + ".");
        // 3. two-card combos: one piece of each (a Game Changer piece first when Game Changers must go too, then a piece of several combos)
        int gcNeed = f.gc.size() - gcLimit(target);
        if (comboLimit(target) == 0) {
            for (Combo combo : f.combos) {
                boolean broken = false;
                for (String p : combo.cards()) if (isCut.test(p)) { broken = true; break; }
                if (broken) continue;
                String pick = null;
                double best = -1;
                for (String p : combo.cards()) {
                    if (isCmd.test(p)) continue;
                    int shared = 0;
                    for (Combo o : f.combos) if (o != combo) for (String q : o.cards()) if (norm(q).equals(norm(p))) shared++;
                    boolean gcPiece = lookup(data.gameChangers, p) != null;
                    double score = shared + (gcPiece && gcNeed > 0 ? 2 : 0) + (isLand.test(p) ? -0.5 : 0);
                    if (score > best) { best = score; pick = p; }
                }
                if (pick == null) blocked.add("Your commanders form the combo " + String.join(" + ", combo.cards()) + ": " + tn + " allows no two-card combos.");
                else take.accept(deck.apply(pick), new String[] { "breaks the two-card combo " + String.join(" + ", combo.cards()) + " (" + tn + " allows none)", "combos" });
            }
        }
        // 4. Game Changers past the allowance
        int gcLeft = 0;
        for (String g : f.gc) if (!isCut.test(g)) gcLeft++;
        int gcOver = gcLeft - gcLimit(target);
        if (gcOver > 0) {
            List<String> rest = new ArrayList<>();
            for (String g : f.gc) if (!isCut.test(g) && !isCmd.test(g)) rest.add(g);
            rest.sort(Comparator.comparing((String n) -> isLand.test(n) ? 1 : 0));
            for (String g : rest) {
                if (gcOver <= 0) break;
                take.accept(deck.apply(g), new String[] { "a Game Changer (" + tn + " allows " + words(gcLimit(target)) + ")", "gameChangers" });
                gcOver--;
            }
            if (gcOver > 0) {
                List<String> cg = new ArrayList<>();
                for (String g : f.gc) if (isCmd.test(g)) cg.add(deck.apply(g));
                blocked.add("Your commander" + (cg.size() == 1 ? " " + cg.get(0) + " is a Game Changer" : "s " + String.join(", ", cg) + " are Game Changers")
                        + ": " + tn + " allows " + words(gcLimit(target)) + ". It takes another commander.");
            }
        }
        // 5. extra-turn cards past one
        int extraLeft = 0;
        for (String e : f.extra) if (!isCut.test(e)) extraLeft++;
        int extraOver = extraLeft - extraLimit(target);
        if (extraOver > 0) {
            List<String> rest = new ArrayList<>();
            for (String e : f.extra) if (!isCut.test(e) && !isCmd.test(e)) rest.add(e);
            for (int i = rest.size() - 1; i >= 0 && extraOver > 0; i--, extraOver--)
                take.accept(deck.apply(rest.get(i)), new String[] { "a second extra-turn card (" + tn + " allows one)", "extraTurns" });
        }

        Set<String> without = new HashSet<>();
        for (String n : cut.keySet()) without.add(norm(n));
        Found after = scan(cards, data, without);
        JsonObject o = new JsonObject();
        o.addProperty("from", bracketOf(f));
        o.addProperty("to", target);
        o.addProperty("name", data.bracketName(target));
        o.addProperty("reaches", blocked.isEmpty() && fits(after, target));
        o.addProperty("count", cut.size());
        JsonArray cuts = new JsonArray();
        for (Map.Entry<String, List<String>> e : cut.entrySet()) {
            JsonObject c = new JsonObject();
            c.addProperty("name", e.getKey());
            c.addProperty("why", String.join("; ", e.getValue()));
            boolean land = isLand.test(e.getKey());
            c.addProperty("land", land);
            if (land) c.addProperty("replaceWith", "a basic land");
            c.add("kinds", array(kinds.get(e.getKey())));
            cuts.add(c);
        }
        o.add("cuts", cuts);
        o.add("blocked", array(blocked));
        return o;
    }

    /** A short form for tiles and the precon cache: {"bracket":3,"name":"Clash","gc":2,"fast":0,"applies":true,"rules":"2026-12-14"}. */
    static JsonObject brief(JsonObject full) {
        JsonObject o = new JsonObject();
        o.add("bracket", full.get("bracket"));
        o.add("name", full.get("name"));
        o.addProperty("gc", full.getAsJsonArray("gameChangers").size());
        if (full.has("fastMana")) o.addProperty("fast", full.getAsJsonArray("fastMana").size());
        o.add("applies", full.get("applies"));
        o.addProperty("rules", RULES_VERSION);
        // 2026-12-17 review: deck tiles say "not Commander-legal" too (they showed a normal bracket badge)
        if (full.has("banned") && full.get("banned").isJsonArray() && !full.getAsJsonArray("banned").isEmpty())
            o.addProperty("banned", full.getAsJsonArray("banned").size());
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
                boolean land = false;
                try { land = pc.getRules().getType().isLand(); } catch (RuntimeException ignored) { /* unknown type */ }
                out.add(new Card(pc.getName(), e.getValue(), oracle, s == forge.deck.DeckSection.Commander, land));
            }
        }
        return out;
    }
}
