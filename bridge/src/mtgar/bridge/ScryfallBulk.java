// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * R13 insights: Scryfall BULK data, kept on disk for offline use (docs/DECK-DATA-SOURCES.md sections 1 and 8).
 *
 *   oracle_cards (one card per Oracle ID, ~25 MB gzipped JSONL)  -> scryfall-cards.json.gz, refreshed at most DAILY
 *       per card: edhrec_rank (a global popularity rank Scryfall publishes; shown as "popularity", never as EDHREC data),
 *       game_changer, a daily USD price estimate, oracle_id and Scryfall's purchase_uris (TCGplayer / Card Kingdom /
 *       Cardmarket links, used as-is).
 *   oracle_tags (Scryfall Tagger tags, ~6 MB)                     -> scryfall-tags.json.gz, refreshed at most WEEKLY
 *       reduced to a few role tags Proliferate understands (ramp, removal, draw, tokens, ...), each with its child tags.
 *
 * Refreshes run in ONE background thread and only when the caller passes online = true (the "Online deck insights"
 * switch, OptimizerOnline.allowed). The bulk list (api.scryfall.com/bulk-data) is one ordinary API request; the files
 * come from data.scryfall.io (no rate limit). Offline (or switch off) everything reads the last good copy, or nothing.
 * Files live next to records.json (the server's data folder); a server without one keeps nothing.
 */
final class ScryfallBulk {
    private ScryfallBulk() {}

    static final String LIST = "https://api.scryfall.com/bulk-data";
    static final long DAY = 24L * 3600 * 1000;
    static final long CARDS_MAX_AGE = DAY, TAGS_MAX_AGE = 7 * DAY;

    /** Role tag -> the Tagger tag labels that mean it (each label also brings its child tags). */
    static final Map<String, List<String>> ROLE_TAGS = new LinkedHashMap<>();
    static {
        ROLE_TAGS.put("ramp", List.of("ramp", "mana rock", "mana dork", "ritual"));
        ROLE_TAGS.put("removal", List.of("removal"));
        ROLE_TAGS.put("draw", List.of("draw", "card advantage"));
        ROLE_TAGS.put("tutor", List.of("tutor"));
        ROLE_TAGS.put("wipe", List.of("sweeper"));
        ROLE_TAGS.put("counter", List.of("counterspell"));
        ROLE_TAGS.put("protection", List.of("protection", "protects-creature"));
        ROLE_TAGS.put("burn", List.of("burn"));
        ROLE_TAGS.put("lifegain", List.of("lifegain", "lifegain matters"));
        ROLE_TAGS.put("recursion", List.of("recursion", "reanimate"));
        ROLE_TAGS.put("mill", List.of("mill"));
        ROLE_TAGS.put("tokens", List.of("repeatable token generator", "repeatable creature tokens", "token doubler", "synergy-token"));
        ROLE_TAGS.put("sacrifice", List.of("sacrifice outlet"));
        ROLE_TAGS.put("anthem", List.of("anthem"));
        ROLE_TAGS.put("counters", List.of("gives +1/+1 counters", "synergy-proliferate"));
        ROLE_TAGS.put("spells", List.of("synergy-instant", "synergy-sorcery", "copy-spell"));
        ROLE_TAGS.put("enchantments", List.of("synergy-enchantment"));
        ROLE_TAGS.put("artifacts", List.of("synergy-artifact"));
        ROLE_TAGS.put("landfall", List.of("landfall"));
        ROLE_TAGS.put("evasion", List.of("evasion", "gives haste"));
        ROLE_TAGS.put("typal", List.of("typal"));
        ROLE_TAGS.put("discard", List.of("discard"));
        ROLE_TAGS.put("extraturn", List.of("extra turn"));
    }

    /** One card of the compact index. usd may be null; buy holds Scryfall's purchase links as-is. */
    record Info(String name, String oracleId, int rank, boolean gameChanger, Double usd, Map<String, String> buy) {}

    /** Network for the tests: GET a URL, return a stream (gzip already removed when the server sent it gzipped). */
    interface Getter { InputStream get(String url) throws Exception; }
    static volatile Getter getter = ScryfallBulk::httpGet;

    private static volatile Path dir;
    private static volatile Map<String, Info> cards;          // lower-case name (and front face) -> info
    private static volatile Map<String, Set<String>> tags;    // oracle_id -> role tags
    private static volatile long cardsAt, tagsAt;             // when the local copies were built (millis), 0 = none
    private static volatile int maxRank = 1;
    private static volatile boolean loaded;
    private static volatile Thread refresher;
    private static volatile String lastError;
    private static volatile long lastListCheck;

    static synchronized void setDir(Path d) {
        if (d == null ? dir == null : d.equals(dir)) return;
        dir = d;
        loaded = false;
        cards = null; tags = null; cardsAt = 0; tagsAt = 0;
    }

    private static synchronized void loadOnce() {
        if (loaded) return;
        loaded = true;
        Path d = dir;
        if (d == null) return;
        try {
            Path f = d.resolve("scryfall-cards.json.gz");
            if (Files.isRegularFile(f)) readCards(f);
        } catch (Exception bad) {
            System.err.println("Scryfall bulk: ignoring the card index: " + bad);
        }
        try {
            Path f = d.resolve("scryfall-tags.json.gz");
            if (Files.isRegularFile(f)) readTags(f);
        } catch (Exception bad) {
            System.err.println("Scryfall bulk: ignoring the tag index: " + bad);
        }
    }

    // ------------------------------------------------------------------ lookups (no network)

    static Info card(String name) {
        loadOnce();
        Map<String, Info> m = cards;
        if (m == null || name == null) return null;
        String n = BracketAnalyzer.norm(name);
        Info i = m.get(n);
        if (i == null && n.contains(" // ")) i = m.get(n.substring(0, n.indexOf(" // ")));
        return i;
    }

    /** Role tags of a card (empty when the tag file is missing). */
    static Set<String> tags(String name) {
        Info i = card(name);
        Map<String, Set<String>> t = tags;
        if (i == null || t == null || i.oracleId() == null) return Set.of();
        return t.getOrDefault(i.oracleId(), Set.of());
    }

    /** Popularity 0-1 from the rank: 1 - ln(rank) / ln(maxRank); -1 when unknown. */
    static double popularity(String name) {
        Info i = card(name);
        if (i == null || i.rank() <= 0) return -1;
        return Math.max(0, 1 - Math.log(i.rank()) / Math.log(Math.max(2, maxRank)));
    }

    static boolean hasCards() { loadOnce(); return cards != null; }
    static boolean hasTags() { loadOnce(); return tags != null; }
    static long cardsAt() { loadOnce(); return cardsAt; }
    static long tagsAt() { loadOnce(); return tagsAt; }

    static JsonObject status() {
        loadOnce();
        JsonObject o = new JsonObject();
        o.addProperty("cards", cards == null ? 0 : cards.size());
        o.addProperty("cardsAt", cardsAt);
        o.addProperty("tagged", tags == null ? 0 : tags.size());
        o.addProperty("tagsAt", tagsAt);
        o.addProperty("refreshing", refresher != null && refresher.isAlive());
        if (lastError != null) o.addProperty("error", lastError);
        return o;
    }

    // ------------------------------------------------------------------ background refresh (online only)

    /** Starts one background refresh when a local copy is missing or too old. online = false: does nothing at all. */
    static synchronized boolean refreshIfStale(boolean online) {
        if (!online || dir == null) return false;
        loadOnce();
        long now = System.currentTimeMillis();
        boolean wantCards = now - cardsAt > CARDS_MAX_AGE, wantTags = now - tagsAt > TAGS_MAX_AGE;
        if (!wantCards && !wantTags) return false;
        if (refresher != null && refresher.isAlive()) return false;
        if (now - lastListCheck < 3600_000L) return false;   // at most one bulk-list request an hour (a failed try waits too)
        lastListCheck = now;
        Thread t = new Thread(() -> refresh(wantCards, wantTags), "scryfall-bulk");
        t.setDaemon(true);
        refresher = t;
        t.start();
        return true;
    }

    /** For tests and the background thread: one refresh, synchronously. */
    static void refresh(boolean wantCards, boolean wantTags) {
        try {
            JsonObject list;
            try (InputStream in = getter.get(LIST)) {
                list = JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
            }
            String cardsUri = null, tagsUri = null;
            for (JsonElement e : list.getAsJsonArray("data")) {
                JsonObject b = e.getAsJsonObject();
                String type = str(b, "type");
                String uri = b.has("jsonl_download_uri") ? str(b, "jsonl_download_uri") : str(b, "download_uri");
                if ("oracle_cards".equals(type)) cardsUri = uri;
                if ("oracle_tags".equals(type)) tagsUri = uri;
            }
            if (wantCards && cardsUri != null) buildCards(cardsUri);
            if (wantTags && tagsUri != null) buildTags(tagsUri);
            lastError = null;
        } catch (Exception e) {
            lastError = "Scryfall bulk data: " + e.getMessage();
            System.err.println(lastError);
        }
    }

    private static void buildCards(String uri) throws Exception {
        Map<String, Info> m = new HashMap<>();
        int max = 1;
        try (InputStream raw = getter.get(uri); BufferedReader r = new BufferedReader(new InputStreamReader(raw, StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null; ) {
                line = line.trim();
                if (line.startsWith("[") || line.startsWith("]")) line = line.substring(1).trim();   // a JSON-array file works too
                if (line.endsWith(",")) line = line.substring(0, line.length() - 1);
                if (line.isEmpty() || !line.startsWith("{")) continue;
                JsonObject c = JsonParser.parseString(line).getAsJsonObject();
                if (!"card".equals(str(c, "object")) || "token".equals(str(c, "layout")) || "art_series".equals(str(c, "layout"))) continue;
                String name = str(c, "name");
                if (name == null) continue;
                int rank = c.has("edhrec_rank") && !c.get("edhrec_rank").isJsonNull() ? c.get("edhrec_rank").getAsInt() : 0;
                max = Math.max(max, rank);
                Map<String, String> buy = new LinkedHashMap<>();
                if (c.has("purchase_uris") && c.get("purchase_uris").isJsonObject()) {
                    for (Map.Entry<String, JsonElement> e : c.getAsJsonObject("purchase_uris").entrySet()) {
                        if (e.getKey().equals("tcgplayer") || e.getKey().equals("cardkingdom") || e.getKey().equals("cardmarket")) buy.put(e.getKey(), e.getValue().getAsString());
                    }
                }
                Info i = new Info(name, str(c, "oracle_id"), rank, c.has("game_changer") && c.get("game_changer").getAsBoolean(), OptimizerPrices.price(c), buy);
                put(m, i);
            }
        }
        if (m.size() < 1000) throw new java.io.IOException("the oracle_cards file looked too small (" + m.size() + " cards)");
        long at = System.currentTimeMillis();
        writeCards(m, at);
        synchronized (ScryfallBulk.class) { cards = m; cardsAt = at; maxRank = max; }
    }

    private static void put(Map<String, Info> m, Info i) {
        String n = BracketAnalyzer.norm(i.name());
        m.put(n, i);
        if (n.contains(" // ")) m.putIfAbsent(n.substring(0, n.indexOf(" // ")), i);
    }

    private static void buildTags(String uri) throws Exception {
        Map<String, JsonObject> byId = new HashMap<>();
        Map<String, String> idByLabel = new HashMap<>();
        try (InputStream raw = getter.get(uri); BufferedReader r = new BufferedReader(new InputStreamReader(raw, StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null; ) {
                line = line.trim();
                if (line.startsWith("[") || line.startsWith("]")) line = line.substring(1).trim();
                if (line.endsWith(",")) line = line.substring(0, line.length() - 1);
                if (line.isEmpty() || !line.startsWith("{")) continue;
                JsonObject t = JsonParser.parseString(line).getAsJsonObject();
                String id = str(t, "id"), label = str(t, "label");
                if (id == null || label == null) continue;
                JsonObject slim = new JsonObject();   // keep only what the role mapping needs
                slim.add("child_ids", t.has("child_ids") ? t.get("child_ids") : new JsonArray());
                JsonArray oids = new JsonArray();
                if (t.has("taggings")) for (JsonElement g : t.getAsJsonArray("taggings")) { JsonObject go = g.getAsJsonObject(); if (go.has("oracle_id")) oids.add(go.get("oracle_id")); }
                if (t.has("oracle_ids")) for (JsonElement g : t.getAsJsonArray("oracle_ids")) oids.add(g);
                slim.add("oids", oids);
                byId.put(id, slim);
                idByLabel.put(label.toLowerCase(java.util.Locale.ROOT), id);
            }
        }
        Map<String, Set<String>> out = rolesFrom(byId, idByLabel);
        if (out.size() < 100) throw new java.io.IOException("the oracle_tags file looked too small");
        long at = System.currentTimeMillis();
        writeTags(out, at);
        synchronized (ScryfallBulk.class) { tags = out; tagsAt = at; }
    }

    /** oracle_id -> role tags, each role from its labels and all their descendants (pure; tested). */
    static Map<String, Set<String>> rolesFrom(Map<String, JsonObject> byId, Map<String, String> idByLabel) {
        Map<String, Set<String>> out = new HashMap<>();
        for (Map.Entry<String, List<String>> role : ROLE_TAGS.entrySet()) {
            Set<String> seen = new HashSet<>();
            List<String> stack = new ArrayList<>();
            for (String l : role.getValue()) { String id = idByLabel.get(l); if (id != null) stack.add(id); }
            while (!stack.isEmpty()) {
                String id = stack.remove(stack.size() - 1);
                if (!seen.add(id) || seen.size() > 5000) continue;
                JsonObject t = byId.get(id);
                if (t == null) continue;
                for (JsonElement o : t.getAsJsonArray("oids")) out.computeIfAbsent(o.getAsString(), k -> new HashSet<>()).add(role.getKey());
                for (JsonElement c : t.getAsJsonArray("child_ids")) stack.add(c.getAsString());
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ files (gzip JSON, written atomically)

    private static void writeCards(Map<String, Info> m, long at) throws Exception {
        Path d = dir;
        if (d == null) return;
        JsonObject o = new JsonObject();
        o.addProperty("at", at);
        o.addProperty("source", "Scryfall oracle_cards bulk data (https://scryfall.com/docs/api/bulk-data)");
        JsonArray rows = new JsonArray();
        Set<Info> done = Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (Info i : m.values()) {
            if (!done.add(i)) continue;
            JsonArray r = new JsonArray();
            r.add(i.name());
            r.add(i.oracleId());
            r.add(i.rank());
            r.add(i.gameChanger() ? 1 : 0);
            if (i.usd() == null) r.add(com.google.gson.JsonNull.INSTANCE); else r.add(i.usd());
            JsonObject b = new JsonObject();
            i.buy().forEach(b::addProperty);
            r.add(b);
            rows.add(r);
        }
        o.add("cards", rows);
        writeGz(d.resolve("scryfall-cards.json.gz"), o);
    }

    private static void readCards(Path f) throws Exception {
        JsonObject o = readGz(f);
        Map<String, Info> m = new HashMap<>();
        int max = 1;
        for (JsonElement e : o.getAsJsonArray("cards")) {
            JsonArray r = e.getAsJsonArray();
            Map<String, String> buy = new LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> b : r.get(5).getAsJsonObject().entrySet()) buy.put(b.getKey(), b.getValue().getAsString());
            Info i = new Info(r.get(0).getAsString(), r.get(1).isJsonNull() ? null : r.get(1).getAsString(), r.get(2).getAsInt(), r.get(3).getAsInt() == 1,
                    r.get(4).isJsonNull() ? null : r.get(4).getAsDouble(), buy);
            max = Math.max(max, i.rank());
            put(m, i);
        }
        cards = m;
        cardsAt = o.get("at").getAsLong();
        maxRank = max;
    }

    private static void writeTags(Map<String, Set<String>> t, long at) throws Exception {
        Path d = dir;
        if (d == null) return;
        JsonObject o = new JsonObject();
        o.addProperty("at", at);
        o.addProperty("source", "Scryfall oracle_tags bulk data (Tagger), reduced to Proliferate's role tags");
        JsonObject roles = new JsonObject();
        for (String role : ROLE_TAGS.keySet()) roles.add(role, new JsonArray());
        t.forEach((oid, rs) -> rs.forEach(r -> roles.getAsJsonArray(r).add(oid)));
        o.add("roles", roles);
        writeGz(d.resolve("scryfall-tags.json.gz"), o);
    }

    private static void readTags(Path f) throws Exception {
        JsonObject o = readGz(f);
        Map<String, Set<String>> t = new HashMap<>();
        for (Map.Entry<String, JsonElement> e : o.getAsJsonObject("roles").entrySet())
            for (JsonElement oid : e.getValue().getAsJsonArray()) t.computeIfAbsent(oid.getAsString(), k -> new HashSet<>()).add(e.getKey());
        tags = t;
        tagsAt = o.get("at").getAsLong();
    }

    private static void writeGz(Path f, JsonObject o) throws Exception {
        Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
        try (Writer w = new OutputStreamWriter(new GZIPOutputStream(Files.newOutputStream(tmp)), StandardCharsets.UTF_8)) {
            w.write(o.toString());
        }
        Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    private static JsonObject readGz(Path f) throws Exception {
        try (InputStream in = new GZIPInputStream(Files.newInputStream(f))) {
            return JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    // ------------------------------------------------------------------ HTTP

    private static InputStream httpGet(String url) throws Exception {
        java.net.http.HttpRequest rq = java.net.http.HttpRequest.newBuilder(java.net.URI.create(url)).timeout(java.time.Duration.ofMinutes(5))
                .header("User-Agent", OptimizerOnline.userAgent()).header("Accept", "application/json;q=0.9,*/*;q=0.8")
                .header("Accept-Encoding", "gzip").GET().build();
        java.net.http.HttpResponse<InputStream> res = OptimizerOnline.HTTP.send(rq, java.net.http.HttpResponse.BodyHandlers.ofInputStream());
        if (res.statusCode() == 429) { res.body().close(); throw new java.io.IOException("Scryfall asked us to slow down (HTTP 429); trying again later"); }
        if (res.statusCode() / 100 != 2) { res.body().close(); throw new java.io.IOException("HTTP " + res.statusCode() + " for " + url); }
        InputStream in = res.body();
        boolean gz = res.headers().firstValue("Content-Encoding").map(v -> v.toLowerCase().contains("gzip")).orElse(false) || url.endsWith(".gz");
        return gz ? new GZIPInputStream(in, 1 << 16) : in;
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : null;
    }

    /** For tests: forget everything; d = the folder to use (null = memory only). */
    static synchronized void resetForTests(Path d) {
        dir = d; loaded = false; cards = null; tags = null; cardsAt = 0; tagsAt = 0; maxRank = 1; lastListCheck = 0; lastError = null;
        getter = ScryfallBulk::httpGet;
    }
}
