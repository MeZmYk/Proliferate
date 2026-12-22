// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import forge.card.CardRules;
import forge.card.CardType;
import forge.card.ICardFace;
import forge.item.PaperCard;
import forge.model.FModel;

/**
 * Card lookup by name, for the future AR card scanner: {"type":"lookup","name":"llanowar elfs"} ->
 * {"type":"card","found":true,"name":"Llanowar Elves",...}. Only Forge's card database is used.
 *
 * Matching: case, accents and punctuation don't matter ("lim dul's vault" = "Lim-Dûl's Vault"). If there is no
 * exact match, the closest name wins when it is only a small typo away (edit distance 1-3, depending on length)
 * and no other name is just as close. Otherwise found = false. Either way "suggestions" lists close names.
 */
final class CardLookup {
    private CardLookup() {}

    // R14 final: built once, then only read, so lookups need no lock (they used to be synchronized on the class, and one
    // pasted list with typos, about 1.1 s per unknown name, blocked every other request for its whole length)
    private static volatile Map<String, String> nameByKey;   // simplified name -> Forge's card name
    private static volatile List<String> keys;
    /** R14 final: answers for names that are not exact (typo matches and unknown names), by key; LRU, 1024 entries. */
    private static final Map<String, JsonObject> NOT_EXACT = java.util.Collections.synchronizedMap(
            new java.util.LinkedHashMap<String, JsonObject>(256, .75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, JsonObject> e) {
                    return size() > 1024;
                }
            });

    private static synchronized void ensureIndex() {
        if (nameByKey == null) buildIndex();
    }

    /** Answer one lookup request (the reply message). */
    static JsonObject answer(JsonObject request) {
        String query = request.has("name") ? request.get("name").getAsString() : "";
        JsonObject out = lookup(query);
        if (request.has("ref")) out.add("ref", request.get("ref"));   // echoed, so a client can match replies
        return out;
    }

    /** 0.3.3: the card whose name matches up to case, spacing and punctuation, or null (an index lookup, no typo search). */
    static String exactName(String query) {
        if (nameByKey == null) ensureIndex();
        return nameByKey.get(key(query));
    }

    static JsonObject lookup(String query) {
        if (nameByKey == null) ensureIndex();
        JsonObject out;
        String k = key(query);
        String exact = nameByKey.get(k);
        if (exact == null) {   // R14 final: an unknown name or typo costs ~1 s once, then microseconds
            JsonObject hit = NOT_EXACT.get(k);
            if (hit != null) {
                out = hit.deepCopy();
                out.addProperty("query", query);
                return out;
            }
        }
        // distance from the query to every name (fast enough: ~30k short names)
        List<String[]> scored = new ArrayList<>();   // {key, distance}
        if (exact == null && !k.isEmpty()) {
            for (String other : keys) {
                scored.add(new String[] {other, String.valueOf(distance(k, other))});
            }
            scored.sort(Comparator.<String[]>comparingInt(s -> Integer.parseInt(s[1])).thenComparing(s -> s[0]));
        }
        String fuzzy = null;
        // Round 8: a token name ("Goblin Token", "Spirit Token") is never "a small typo" of a real card: it used to give
        // "Goblin-town" (2 letters away), whose rules a client then showed for the token. Exact names only.
        boolean tokenName = k.endsWith(" token") || k.equals("token");
        if (exact == null && !scored.isEmpty() && !tokenName) {
            int best = Integer.parseInt(scored.get(0)[1]);
            boolean unique = scored.size() < 2 || Integer.parseInt(scored.get(1)[1]) > best;
            if (best <= allowedTypos(k) && unique) fuzzy = nameByKey.get(scored.get(0)[0]);
        }
        String name = exact != null ? exact : fuzzy;
        if (name != null) {
            out = card(name);
            out.addProperty("match", exact != null ? "exact" : "typo");
        } else {
            out = new JsonObject();
            out.addProperty("type", "card");
            out.addProperty("found", false);
        }
        if (exact == null) {
            out.add("suggestions", suggestions(k, scored));
            NOT_EXACT.put(k, out.deepCopy());
        }
        out.addProperty("query", query);
        return out;
    }

    /**
     * Up to 5 close names. Names sharing the query's rarer words come first (a word found in few card names,
     * like "mothman", counts more than "the"), then the fewest typos away.
     */
    private static JsonArray suggestions(String k, List<String[]> scored) {
        List<String> words = new ArrayList<>();
        for (String w : k.split(" ")) if (w.length() >= 3) words.add(w);
        Map<String, Integer> namesWithWord = new HashMap<>();
        for (String w : words) {
            int n = 0;
            for (String other : keys) if ((" " + other + " ").contains(" " + w + " ")) n++;
            namesWithWord.put(w, n);
        }
        Map<String, Double> wordScore = new HashMap<>();
        Map<String, Integer> typos = new HashMap<>();
        for (String[] s : scored) {
            double score = 0;
            for (String w : words) {
                if ((" " + s[0] + " ").contains(" " + w + " ")) score += 1.0 / namesWithWord.get(w);
            }
            wordScore.put(s[0], score);
            typos.put(s[0], Integer.parseInt(s[1]));
        }
        List<String> ranked = new ArrayList<>(wordScore.keySet());
        // R15 screens-firstrun: Arena-only rebalanced cards ("A-Base Camp") come after paper cards, unless asked for
        boolean alchemyQuery = k.startsWith("a ");
        ranked.sort(Comparator.<String>comparingInt(x -> !alchemyQuery && x.startsWith("a ") && nameByKey.get(x).startsWith("A-") ? 1 : 0)
                .thenComparingDouble(x -> -wordScore.get(x)).thenComparingInt(typos::get).thenComparing(x -> x));
        JsonArray out = new JsonArray();
        for (String key : ranked.subList(0, Math.min(5, ranked.size()))) out.add(nameByKey.get(key));
        return out;
    }

    /** Small typos allowed: 1 for short names, 2 up to 12 letters, 3 for longer ones. */
    private static int allowedTypos(String k) {
        return k.length() <= 5 ? 1 : k.length() <= 12 ? 2 : 3;
    }

    /** The card as JSON, with the same field names as cards in the game state (ViewJson). */
    static JsonObject card(String name) {
        PaperCard paper = FModel.getMagicDb().getCommonCards().getCard(name);   // Forge's default printing
        CardRules rules = paper.getRules();
        JsonObject j = face(rules.getMainPart());
        j.addProperty("type", "card");
        j.addProperty("found", true);
        j.addProperty("name", rules.getName());   // e.g. "Fire // Ice" for split cards
        j.add("colors", colors(rules.getColor()));
        j.add("identity", colors(rules.getColorIdentity()));   // 0.3.3 (lab audit): the real colour identity (common/cards.js guessed it from the text)
        j.addProperty("manaValue", rules.getManaCost().getCMC());
        j.addProperty("set", paper.getEdition());
        j.addProperty("collectorNumber", paper.getCollectorNumber());
        j.addProperty("art", paper.getArtIndex());
        j.addProperty("printings", FModel.getMagicDb().getCommonCards().getAllCards(rules.getName()).size());
        if (rules.getOtherPart() != null) {   // the back face / second half
            j.addProperty("layout", rules.getSplitType().toString());
            j.add("otherFace", face(rules.getOtherPart()));
        }
        return j;
    }

    private static JsonObject face(ICardFace f) {
        JsonObject j = new JsonObject();
        j.addProperty("name", f.getName());
        j.addProperty("manaCost", f.getManaCost() == null ? "" : f.getManaCost().toString());
        CardType type = f.getType();
        JsonArray types = new JsonArray(), sub = new JsonArray(), sup = new JsonArray();
        for (CardType.CoreType t : type.getCoreTypes()) types.add(t.toString());
        for (String t : type.getSubtypes()) sub.add(t);
        for (CardType.Supertype t : type.getSupertypes()) sup.add(t.toString());
        j.add("types", types);
        j.add("subtypes", sub);
        if (!sup.isEmpty()) j.add("supertypes", sup);
        j.add("colors", colors(f.getColor()));
        if (type.isCreature()) {
            addNumber(j, "power", f.getPower());
            addNumber(j, "toughness", f.getToughness());
        }
        if (f.getInitialLoyalty() != null && !f.getInitialLoyalty().isEmpty()) addNumber(j, "loyalty", f.getInitialLoyalty());
        if (f.getDefense() != null && !f.getDefense().isEmpty()) addNumber(j, "defense", f.getDefense());
        j.addProperty("oracleText", f.getOracleText() == null ? "" : f.getOracleText().replace("\\n", "\n"));
        return j;
    }

    /** "3" -> 3, "*" stays "*" (cards like Tarmogoyf). */
    private static void addNumber(JsonObject j, String field, String value) {
        if (value == null) return;
        try {
            j.addProperty(field, Integer.parseInt(value));
        } catch (NumberFormatException e) {
            j.addProperty(field, value);
        }
    }

    private static JsonArray colors(forge.card.ColorSet set) {
        JsonArray colors = new JsonArray();
        for (byte color : forge.card.MagicColor.WUBRG) {
            if (set.hasAnyColor(color)) colors.add(forge.card.MagicColor.toShortString(color));
        }
        return colors;
    }

    private static void buildIndex() {
        Map<String, String> nameByKey = new HashMap<>();   // R14 final: published only when complete
        // Two passes: real card names and front faces first, back faces last, so a card that IS called "Lightning Bolt"
        // wins over a double-faced card whose back face shares the name (Dec 10 fix: it returned "Emeritus of Conflict").
        for (PaperCard pc : FModel.getMagicDb().getCommonCards().getUniqueCards()) {
            CardRules r = pc.getRules();
            nameByKey.putIfAbsent(key(r.getName()), r.getName());
            // each face's own name finds the card too ("Fire" -> "Fire // Ice")
            nameByKey.putIfAbsent(key(r.getMainPart().getName()), r.getName());
        }
        for (PaperCard pc : FModel.getMagicDb().getCommonCards().getUniqueCards()) {
            CardRules r = pc.getRules();
            if (r.getOtherPart() != null) nameByKey.putIfAbsent(key(r.getOtherPart().getName()), r.getName());   // a back face -> the card
        }
        List<String> keys = new ArrayList<>(nameByKey.keySet());
        keys.sort(null);
        CardLookup.keys = keys;
        CardLookup.nameByKey = nameByKey;   // last: lookup() checks nameByKey, so keys is already set
    }

    /** Lowercase, no accents, apostrophes dropped, other punctuation = space: "Lim-Dûl's Vault" -> "lim duls vault". */
    static String key(String name) {
        String s = Normalizer.normalize(name, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase();
        s = s.replace("'", "").replace("’", "");
        s = s.replaceAll("[^a-z0-9]+", " ").trim();
        return s;
    }

    /** Levenshtein edit distance: how many letters to add, remove or change to turn a into b. */
    static int distance(String a, String b) {
        int[] prev = new int[b.length() + 1], cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int change = prev[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1);
                cur[j] = Math.min(change, Math.min(prev[j] + 1, cur[j - 1] + 1));
            }
            int[] t = prev; prev = cur; cur = t;
        }
        return prev[b.length()];
    }
}
