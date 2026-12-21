// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import forge.deck.Deck;

/**
 * R13 "Online deck insights": the ONE gate for every deck-insight request, the shared User-Agent, and the Commander
 * Spellbook client (docs/DECK-DATA-SOURCES.md, "Implemented").
 *
 * The gate: the app's Settings switch "Online deck insights" (app.settings.onlineInsights in the page) is sent with each
 * insight request as "online": true. allowed(req) is false for anything else, and then NOTHING here touches the network:
 * prices, combos and the bracket cross-check come from the caches on disk (any age, labelled with their date), the
 * Scryfall bulk refresh is not started. The page also makes no insight call at all while the switch is off.
 *
 * Commander Spellbook (https://backend.commanderspellbook.com, MIT; "a few HTTP calls per user interaction", "80 requests
 * per minute should be a safe rate", name the app in the User-Agent, credit + link):
 *   POST /estimate-bracket  -> bracketTag (R Ruthless, S Spicy, P Powerful, O Oddball, C Core, E Exhibition, B Banned)
 *   POST /find-my-combos    -> combos in the deck ("included") and one card away ("almostIncluded")
 * Two calls per deck VERSION: cached 7 days by a hash of the card list (spellbook-cache.json next to records.json, memory
 * only without a data folder), at least 1 s apart, 429 = wait (Retry-After) and try once more, else "try later".
 * Only card names (commanders + main deck, with counts) are sent.
 *
 * Route (OptimizerApi): POST /api/curve/optimize/insights  deck + {"online": bool}
 *   -> {"ok","online","hash","value":{..},"spellbook":{..},"ours":{"bracket","name"},"bulk":{..},"credits":[..]}
 */
final class OptimizerOnline {
    private OptimizerOnline() {}

    static final String SPELLBOOK = "https://backend.commanderspellbook.com";
    static final long WEEK = 7L * 24 * 3600 * 1000;
    static final long GAP_MS = 1000;
    static final Net.Client HTTP = Net.client(Duration.ofSeconds(8), true);   // R21 android: Net (was java.net.http)

    /** "Proliferate/0.2.0 (free desktop Commander simulator; Deck Lab)": the app's name and version, as both APIs ask. */
    static String userAgent() { return "Proliferate/" + Release.current() + " (free desktop Commander simulator; Deck Lab)"; }

    /** The switch: only a request that says "online": true may reach the network. */
    static boolean allowed(JsonObject req) {
        return req != null && req.has("online") && req.get("online").isJsonPrimitive() && req.get("online").getAsBoolean();
    }

    // ------------------------------------------------------------------ Commander Spellbook client

    interface Poster { String post(String url, String json) throws Exception; }
    static final Poster HTTP_POSTER = OptimizerOnline::httpPost;
    static volatile Poster poster = HTTP_POSTER;
    static volatile int calls;   // for tests: how many Spellbook requests were sent

    private static final Map<String, JsonObject> CACHE = new ConcurrentHashMap<>();   // hash -> {"at","bracket","combos"}
    private static final Map<String, Object> LOCKS = new ConcurrentHashMap<>();
    private static volatile Path file;
    private static volatile boolean loaded;
    private static long lastCall;

    static synchronized void setDir(Path dir) {
        Path f = dir == null ? null : dir.resolve("spellbook-cache.json");
        if (f == null ? file == null : f.equals(file)) return;
        file = f;
        loaded = false;
        CACHE.clear();
    }

    private static synchronized void loadOnce() {
        if (loaded) return;
        loaded = true;
        Path f = file;
        if (f == null || !Files.isRegularFile(f)) return;
        try {
            JsonObject o = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            for (Map.Entry<String, JsonElement> e : o.entrySet()) if (e.getValue().isJsonObject() && validAt(e.getValue().getAsJsonObject())) CACHE.put(e.getKey(), e.getValue().getAsJsonObject());   // R14 lab: a damaged entry is skipped
        } catch (Exception bad) {
            System.err.println("Spellbook cache: ignoring " + f + ": " + bad);
        }
    }

    /** R14 lab: a cache entry needs a numeric "at" (a hand-edited or damaged file must not break the Deck Lab). */
    static boolean validAt(JsonObject o) {
        try { return o.has("at") && o.get("at").isJsonPrimitive() && o.get("at").getAsJsonPrimitive().isNumber() && o.get("at").getAsLong() > 0; }
        catch (RuntimeException bad) { return false; }
    }

    private static synchronized void save() {
        Path f = file;
        if (f == null) return;
        try {
            JsonObject o = new JsonObject();
            long now = System.currentTimeMillis();
            CACHE.forEach((k, v) -> { if (now - v.get("at").getAsLong() < 5 * WEEK) o.add(k, v); });   // kept longer for offline use
            Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
            Files.writeString(tmp, o.toString(), StandardCharsets.UTF_8);
            Files.move(tmp, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception bad) {
            System.err.println("Spellbook cache: could not save " + f + ": " + bad);
        }
    }

    /** A deck version: SHA-256 of the sorted card list (commanders marked), first 16 hex digits. */
    static String hash(List<BracketAnalyzer.Card> cards) {
        List<String> lines = new ArrayList<>();
        for (BracketAnalyzer.Card c : cards) lines.add((c.commander() ? "C:" : "M:") + Math.max(1, c.count()) + " " + BracketAnalyzer.norm(c.name()));
        lines.sort(null);
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(String.join("\n", lines).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 8; i++) sb.append(String.format("%02x", d[i]));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(lines.hashCode());
        }
    }

    /** The request body both endpoints take: {"commanders":[{"card","quantity"}],"main":[...]} (names only). */
    static String deckJson(List<BracketAnalyzer.Card> cards) {
        JsonArray cmd = new JsonArray(), main = new JsonArray();
        for (BracketAnalyzer.Card c : cards) {
            JsonObject o = new JsonObject();
            o.addProperty("card", c.name());
            o.addProperty("quantity", Math.max(1, c.count()));
            (c.commander() ? cmd : main).add(o);
        }
        JsonObject o = new JsonObject();
        o.add("commanders", cmd);
        o.add("main", main);
        return o.toString();
    }

    /** The cached Spellbook answer for a deck version (any age), or null. */
    static JsonObject cached(String hash) { loadOnce(); return CACHE.get(hash); }

    /**
     * The Spellbook part of the insights: cached if under 7 days old; else (online only) two requests. Offline / off /
     * failed: the last cached answer (any age) with "stale": true, or {"ok":false,...}.
     */
    static JsonObject spellbook(List<BracketAnalyzer.Card> cards, boolean online) {
        loadOnce();
        String h = hash(cards);
        Object lock = LOCKS.computeIfAbsent(h, k -> new Object());   // Overview and Optimize asking at once: one pair of calls
        synchronized (lock) {
            JsonObject hit = CACHE.get(h);
            long now = System.currentTimeMillis();
            if (hit != null && now - hit.get("at").getAsLong() < WEEK) return view(hit, true, false, null);
            if (!online) {
                if (hit != null) return view(hit, true, true, null);
                JsonObject o = new JsonObject();
                o.addProperty("ok", false);
                o.addProperty("off", true);
                return o;
            }
            try {
                String body = deckJson(cards);
                JsonObject br = JsonParser.parseString(rateLimited(SPELLBOOK + "/estimate-bracket", body)).getAsJsonObject();
                JsonObject fc = JsonParser.parseString(rateLimited(SPELLBOOK + "/find-my-combos", body)).getAsJsonObject();
                JsonObject entry = parse(br, fc, cards);
                entry.addProperty("at", now);
                CACHE.put(h, entry);
                save();
                return view(entry, false, false, null);
            } catch (java.net.ConnectException | java.net.UnknownHostException off) {   // R21 android: a connect timeout is a Net.ConnectTimeoutException (a ConnectException)
                return hit != null ? view(hit, true, true, "offline") : failed("Could not reach Commander Spellbook (offline?).", true);
            } catch (Exception e) {
                String why = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();   // R14 lab: never "null"
                return hit != null ? view(hit, true, true, why) : failed("Commander Spellbook: " + why, false);
            }
        }
    }

    private static JsonObject failed(String msg, boolean offline) {
        JsonObject o = new JsonObject();
        o.addProperty("ok", false);
        o.addProperty("error", msg);
        if (offline) o.addProperty("offline", true);
        return o;
    }

    private static JsonObject view(JsonObject entry, boolean cached, boolean stale, String error) {
        JsonObject o = entry.deepCopy();
        o.addProperty("ok", true);
        o.addProperty("cached", cached);
        if (stale) o.addProperty("stale", true);
        if (error != null) o.addProperty("error", error);
        // 0.3.3 (lab audit): Spellbook's top two tags were made for the old Brackets 4 and 5; since Dec 2026 those are one, so no single number
        String tag = str(o, "bracketTag");
        if (tag != null && TAG_BRACKET.containsKey(tag)) o.addProperty("aboutText", tag.equals("R") || tag.equals("S") ? "4 or 5" : String.valueOf(TAG_BRACKET.get(tag)));
        return o;
    }

    static final Map<String, String> TAG_LABEL = Map.of("R", "Ruthless", "S", "Spicy", "P", "Powerful", "O", "Oddball", "C", "Core", "E", "Exhibition", "B", "Banned");
    /** Our approximation of Wizards' bracket for a Spellbook tag (Spellbook's scale is its own; labelled "about"). */
    static final Map<String, Integer> TAG_BRACKET = Map.of("R", 4, "S", 4, "P", 3, "O", 2, "C", 2, "E", 1);

    /** Spellbook's two answers -> the compact entry we cache and show (pure; tested with canned answers). */
    static JsonObject parse(JsonObject bracket, JsonObject combos, List<BracketAnalyzer.Card> deck) {
        JsonObject out = new JsonObject();
        String tag = bracket != null && bracket.has("bracketTag") && !bracket.get("bracketTag").isJsonNull() ? bracket.get("bracketTag").getAsString() : null;
        if (tag != null) {
            out.addProperty("bracketTag", tag);
            out.addProperty("bracketLabel", TAG_LABEL.getOrDefault(tag, tag));
            if (TAG_BRACKET.containsKey(tag)) out.addProperty("aboutBracket", TAG_BRACKET.get(tag));
        }
        JsonArray flags = new JsonArray();   // cards Spellbook flags (Game Changer, mass land denial, extra turn, banned)
        if (bracket != null && bracket.has("cards") && bracket.get("cards").isJsonArray()) {
            for (JsonElement e : bracket.getAsJsonArray("cards")) {
                JsonObject c = e.getAsJsonObject();
                List<String> why = new ArrayList<>();
                if (bool(c, "gameChanger")) why.add("Game Changer");
                if (bool(c, "massLandDenial")) why.add("mass land denial");
                if (bool(c, "extraTurn")) why.add("extra turn");
                if (bool(c, "banned")) why.add("banned");
                if (why.isEmpty()) continue;
                JsonObject f = new JsonObject();
                f.addProperty("name", c.has("card") && c.get("card").isJsonObject() ? str(c.getAsJsonObject("card"), "name") : str(c, "card"));
                f.addProperty("flags", String.join(", ", why));
                flags.add(f);
            }
        }
        out.add("flags", flags);
        JsonObject res = combos == null ? new JsonObject() : combos.has("results") && combos.get("results").isJsonObject() ? combos.getAsJsonObject("results") : combos;
        Set<String> have = new LinkedHashSet<>();
        for (BracketAnalyzer.Card c : deck) { String n = BracketAnalyzer.norm(c.name()); have.add(n); if (n.contains(" // ")) have.add(n.substring(0, n.indexOf(" // "))); }
        out.add("combos", variants(res, "included", have, false, 12));
        out.add("almost", variants(res, "almostIncluded", have, true, 12));
        JsonArray pairs = new JsonArray();   // 0.3.3: every card that alone completes a two-card combo (the list above stops at 12)
        for (JsonElement e : variants(res, "almostIncluded", have, true, Integer.MAX_VALUE)) if (isPair(e.getAsJsonObject())) pairs.add(e.getAsJsonObject().get("missing").getAsString());
        out.add("almostPairs", pairs);
        int inc = res.has("included") && res.get("included").isJsonArray() ? res.getAsJsonArray("included").size() : 0;
        int alm = res.has("almostIncluded") && res.get("almostIncluded").isJsonArray() ? res.getAsJsonArray("almostIncluded").size() : 0;
        out.addProperty("comboCount", inc);
        out.addProperty("almostCount", alm);
        return out;
    }

    /** Variants -> [{"id","cards","produces","bracketTag","popularity","link","missing"?}], most popular first. */
    private static JsonArray variants(JsonObject res, String key, Set<String> have, boolean wantMissing, int max) {
        JsonArray out = new JsonArray();
        if (!res.has(key) || !res.get(key).isJsonArray()) return out;
        List<JsonObject> list = new ArrayList<>();
        for (JsonElement e : res.getAsJsonArray(key)) {
            JsonObject v = e.getAsJsonObject();
            JsonObject o = new JsonObject();
            String id = str(v, "id");
            o.addProperty("id", id);
            JsonArray cards = new JsonArray();
            List<String> missing = new ArrayList<>();
            if (v.has("uses")) for (JsonElement u : v.getAsJsonArray("uses")) {
                JsonObject uo = u.getAsJsonObject();
                String n = uo.has("card") && uo.get("card").isJsonObject() ? str(uo.getAsJsonObject("card"), "name") : str(uo, "card");
                if (n == null) continue;
                cards.add(n);
                String nn = BracketAnalyzer.norm(n);
                if (!have.contains(nn) && !(nn.contains(" // ") && have.contains(nn.substring(0, nn.indexOf(" // "))))) missing.add(n);
            }
            o.add("cards", cards);
            if (v.has("requires") && v.get("requires").isJsonArray() && v.getAsJsonArray("requires").size() > 0) o.addProperty("needsMore", true);   // + "a sacrifice outlet" etc.
            JsonArray produces = new JsonArray();
            if (v.has("produces")) for (JsonElement p : v.getAsJsonArray("produces")) {
                JsonObject po = p.getAsJsonObject();
                String n = po.has("feature") && po.get("feature").isJsonObject() ? str(po.getAsJsonObject("feature"), "name") : str(po, "name");
                if (n != null && produces.size() < 3) produces.add(n);
            }
            o.add("produces", produces);
            String tag = str(v, "bracketTag");
            if (tag != null) { o.addProperty("bracketTag", tag); o.addProperty("bracketLabel", TAG_LABEL.getOrDefault(tag, tag)); }
            int pop = v.has("popularity") && !v.get("popularity").isJsonNull() ? v.get("popularity").getAsInt() : 0;
            o.addProperty("popularity", pop);
            if (id != null) o.addProperty("link", "https://commanderspellbook.com/combo/" + id + "/");
            if (wantMissing) {
                if (missing.size() != 1) continue;   // "one card away" = exactly one card not in the deck
                o.addProperty("missing", missing.get(0));
            }
            list.add(o);
        }
        list.sort((a, b) -> Integer.compare(b.get("popularity").getAsInt(), a.get("popularity").getAsInt()));
        for (JsonObject o : list) { if (out.size() >= max) break; out.add(o); }
        return out;
    }

    /** Cards one card away from a Spellbook combo for this deck (from the cache only, no network): lower-case names. */
    static Set<String> almostCards(Deck deck) {
        Set<String> out = new LinkedHashSet<>();
        JsonObject hit = cached(hash(BracketAnalyzer.cardsOf(deck)));
        if (hit != null && hit.has("almost")) for (JsonElement e : hit.getAsJsonArray("almost")) {
            JsonObject o = e.getAsJsonObject();
            if (o.has("missing")) out.add(BracketAnalyzer.norm(o.get("missing").getAsString()));
        }
        return out;
    }

    /** 0.3.3: exactly two named cards and nothing else. */
    private static boolean isPair(JsonObject combo) { return combo.getAsJsonArray("cards").size() == 2 && !combo.has("needsMore"); }

    /** 0.3.3: lower-case names that alone complete a TWO-card Spellbook combo with this deck (cache only, no network). */
    static Set<String> almostPairs(Deck deck) {
        Set<String> out = new LinkedHashSet<>();
        JsonObject hit = cached(hash(BracketAnalyzer.cardsOf(deck)));
        if (hit == null) return out;
        if (hit.has("almostPairs")) for (JsonElement e : hit.getAsJsonArray("almostPairs")) out.add(BracketAnalyzer.norm(e.getAsString()));
        else if (hit.has("almost")) for (JsonElement e : hit.getAsJsonArray("almost"))   // an answer cached before 0.3.3
            if (isPair(e.getAsJsonObject()) && e.getAsJsonObject().has("missing")) out.add(BracketAnalyzer.norm(e.getAsJsonObject().get("missing").getAsString()));
        return out;
    }

    /** 0.3.3: lower-case names of the cards in this deck's own two-card Spellbook combos (cache only, no network). */
    static Set<String> pairPieces(Deck deck) {
        Set<String> out = new LinkedHashSet<>();
        JsonObject hit = cached(hash(BracketAnalyzer.cardsOf(deck)));
        if (hit != null && hit.has("combos")) for (JsonElement e : hit.getAsJsonArray("combos"))
            if (isPair(e.getAsJsonObject())) for (JsonElement n : e.getAsJsonObject().getAsJsonArray("cards")) out.add(BracketAnalyzer.norm(n.getAsString()));
        return out;
    }

    private static String rateLimited(String url, String body) throws Exception {
        synchronized (OptimizerOnline.class) {
            long wait = lastCall + GAP_MS - System.currentTimeMillis();
            if (wait > 0) Thread.sleep(wait);
            lastCall = System.currentTimeMillis();
        }
        calls++;
        return poster.post(url, body);
    }

    private static String httpPost(String url, String json) throws Exception {
        for (int attempt = 0; attempt < 2; attempt++) {
            Net.Request rq = Net.Request.get(url).timeout(Duration.ofSeconds(30))
                    .header("User-Agent", userAgent()).header("Accept", "application/json")
                    .header("Content-Type", "application/json")
                    .post(json);
            Net.Response res = HTTP.send(rq);
            String resBody = res.string();
            if (res.statusCode() == 429) {   // never ignore 429: wait as asked (at most 20 s here), then once more
                long s = res.header("Retry-After").map(v -> { try { return Long.parseLong(v.trim()); } catch (NumberFormatException e) { return 10L; } }).orElse(10L);
                if (attempt == 0 && s <= 20) { Thread.sleep(s * 1000); continue; }
                throw new java.io.IOException("asked us to slow down (HTTP 429); try again in a minute");
            }
            if (res.statusCode() / 100 != 2) throw new java.io.IOException("HTTP " + res.statusCode());
            return resBody;
        }
        throw new java.io.IOException("asked us to slow down (HTTP 429); try again in a minute");
    }

    // ------------------------------------------------------------------ the insights answer

    /**
     * Everything the Deck Lab shows about a deck's value, combos and second-opinion bracket. online = false: no network.
     * prices: the deck's cards (commanders included) via Scryfall /cards/collection (OptimizerPrices: 75 a request,
     * 550 ms apart, 429 back-off, 24 h cache); then the value from fresh prices, else from the newest cached ones.
     */
    static JsonObject insights(Deck deck, BracketAnalyzer.Data data, boolean online) {
        List<BracketAnalyzer.Card> cards = BracketAnalyzer.cardsOf(deck);
        JsonObject out = new JsonObject();
        out.addProperty("ok", true);
        out.addProperty("online", online);
        out.addProperty("hash", hash(cards));
        List<String> names = new ArrayList<>();
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (BracketAnalyzer.Card c : cards) { counts.merge(c.name(), Math.max(1, c.count()), Integer::sum); }
        names.addAll(counts.keySet());
        JsonObject fetch = null;
        if (online) fetch = OptimizerPrices.fetchMissing(names);
        out.add("value", value(counts, online, fetch));
        out.add("spellbook", spellbook(cards, online));
        JsonObject ours = BracketAnalyzer.analyze(cards, data);
        JsonObject o = new JsonObject();
        o.add("bracket", ours.get("bracket"));
        o.add("name", ours.get("name"));
        o.addProperty("gameChangers", ours.getAsJsonArray("gameChangers").size());
        o.addProperty("combos", ours.getAsJsonArray("combos").size());
        out.add("ours", o);
        boolean started = ScryfallBulk.refreshIfStale(online);
        JsonObject bulk = ScryfallBulk.status();
        if (started) bulk.addProperty("refreshing", true);
        out.add("bulk", bulk);
        JsonArray credits = new JsonArray();
        credits.add(credit("Card data and prices from Scryfall (daily estimates)", "https://scryfall.com"));
        credits.add(credit("Combos and bracket tag from Commander Spellbook", "https://commanderspellbook.com"));
        out.add("credits", credits);
        return out;
    }

    static final java.util.regex.Pattern BASIC = java.util.regex.Pattern.compile("(?i)(snow-covered )?(plains|island|swamp|mountain|forest|wastes)");

    /** The deck's value (basic lands left out): fresh prices (24 h) where known, else the newest cached price; with the oldest price date used. */
    static JsonObject value(Map<String, Integer> counts, boolean online, JsonObject fetch) {
        double total = 0;
        int priced = 0, unknown = 0;
        long oldest = 0;
        boolean stale = false;
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            if (BASIC.matcher(e.getKey()).matches()) continue;   // basic lands: worth cents, and Scryfall's printing often has no USD price
            OptimizerPrices.Quote q = OptimizerPrices.quote(e.getKey());
            if (q == null || q.usd() == null) { unknown++; continue; }
            total += q.usd() * e.getValue();
            priced++;
            oldest = oldest == 0 ? q.at() : Math.min(oldest, q.at());
            stale |= System.currentTimeMillis() - q.at() > OptimizerPrices.DAY;
        }
        JsonObject v = new JsonObject();
        v.addProperty("total", OptimizerPlan.round2(total));
        v.addProperty("priced", priced);
        v.addProperty("unknown", unknown);
        v.addProperty("at", oldest);
        v.addProperty("stale", stale || !online);
        v.addProperty("label", priced == 0 ? (online ? "Prices not available yet" : "Offline estimate: no saved prices yet")
                : online && !stale ? "Today's prices (Scryfall daily estimates)"
                : "Prices from " + java.time.Instant.ofEpochMilli(oldest).atZone(java.time.ZoneId.systemDefault()).toLocalDate() + (online ? "" : " (offline estimate)"));
        if (fetch != null) {
            v.addProperty("requests", fetch.get("requests").getAsInt());
            if (fetch.has("error")) v.addProperty("error", fetch.get("error").getAsString());
            if (fetch.has("offline")) v.addProperty("offline", true);
        }
        return v;
    }

    private static JsonObject credit(String text, String link) {
        JsonObject o = new JsonObject();
        o.addProperty("text", text);
        o.addProperty("link", link);
        return o;
    }

    private static boolean bool(JsonObject o, String k) { return o.has(k) && o.get(k).isJsonPrimitive() && o.get(k).getAsBoolean(); }

    private static String str(JsonObject o, String k) {
        return o.has(k) && !o.get(k).isJsonNull() && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : null;
    }

    /** For tests: forget everything (memory only, or the given folder). */
    static synchronized void resetForTests(Path dir) {
        CACHE.clear(); LOCKS.clear(); file = dir == null ? null : dir.resolve("spellbook-cache.json"); loaded = dir == null; lastCall = 0; calls = 0;
        poster = HTTP_POSTER;
    }
}
