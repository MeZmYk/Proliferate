// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * R12 optimizer: card PRICES from Scryfall, only when the user asks (the "Load prices" button).
 * Scryfall's rules (https://scryfall.com/docs/api, /docs/api/rate-limits, checked 2026-12-10): a real User-Agent and an
 * Accept header; /cards/collection takes up to 75 names per request and allows 2 requests a second (we wait 550 ms);
 * back off on HTTP 429; cache at least 24 hours (prices change once a day). Only card names are sent, nothing else.
 * Cache: optimizer-prices.json next to records.json ({"name":{"usd":1.23,"at":epochMillis}}; usd null = no USD price
 * known), memory only when the server keeps no data folder. A price is the USD price of the printing Scryfall returns
 * for the name (usually a recent one), so it is a daily ESTIMATE, labelled as such.
 * R13 insights: requests only behind the "Online deck insights" switch (OptimizerOnline.allowed; the page sends
 * "online": true). The shared User-Agent names the app and its version. Each entry also keeps Scryfall's purchase_uris
 * ("buy": TCGplayer / Card Kingdom / Cardmarket links, as-is). When no fresh price was fetched, cached() falls back to
 * the Scryfall bulk index (ScryfallBulk, at most 7 days old) so upgrade candidates get prices without per-card calls;
 * quote() gives the newest known price of any age (offline: "Prices from <date>").
 */
final class OptimizerPrices {
    private OptimizerPrices() {}

    static final String API = "https://api.scryfall.com/cards/collection";
    /** R13: the shared app User-Agent ("Proliferate/<version> (...)"), see OptimizerOnline.userAgent. */
    static String userAgent() { return OptimizerOnline.userAgent(); }
    static final long DAY = 24L * 3600 * 1000;
    static final int BATCH = 75;
    static final long GAP_MS = 550;

    /** name -> {usd (may be null), at}; "fetcher" is swapped out by the tests (no network in tests). */
    private static final Map<String, JsonObject> CACHE = new ConcurrentHashMap<>();
    private static volatile Path file;
    private static volatile boolean loaded;
    interface Fetcher { String post(String json) throws Exception; }
    static final Fetcher HTTP_FETCHER = OptimizerPrices::httpPost;
    static volatile Fetcher fetcher = HTTP_FETCHER;
    private static long lastCall;

    static synchronized void setDir(Path dir) {
        Path f = dir == null ? null : dir.resolve("optimizer-prices.json");
        if (f == null ? file == null : f.equals(file)) return;
        file = f;
        loaded = false;
    }

    private static synchronized void loadOnce() {
        if (loaded) return;
        loaded = true;
        Path f = file;
        if (f == null || !Files.isRegularFile(f)) return;
        try {
            JsonObject o = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            for (Map.Entry<String, JsonElement> e : o.entrySet()) {   // R14 lab: a damaged entry (no "at", or a "usd" that is not a number) is skipped
                if (!e.getValue().isJsonObject()) continue;
                JsonObject v = e.getValue().getAsJsonObject();
                boolean usdOk = v.has("usd") && (v.get("usd").isJsonNull() || v.get("usd").isJsonPrimitive() && v.get("usd").getAsJsonPrimitive().isNumber());
                if (usdOk && OptimizerOnline.validAt(v)) CACHE.put(e.getKey(), v);
            }
        } catch (Exception bad) {
            System.err.println("Optimizer prices: ignoring " + f + ": " + bad);
        }
    }

    private static synchronized void save() {
        Path f = file;
        if (f == null) return;
        try {
            JsonObject o = new JsonObject();
            long now = System.currentTimeMillis();
            CACHE.forEach((k, v) -> { if (now - v.get("at").getAsLong() < 30 * DAY) o.add(k, v); });   // R13: kept a month for offline "Prices from <date>"
            Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
            Files.writeString(tmp, o.toString(), StandardCharsets.UTF_8);
            Files.move(tmp, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception bad) {
            System.err.println("Optimizer prices: could not save " + f + ": " + bad);
        }
    }

    /**
     * The cached price (USD) if fresh (under 24 h), else (R13) the Scryfall bulk index price when that index is under
     * 7 days old: null = unknown or stale; NaN = Scryfall has no USD price.
     */
    static Double cached(String name) {
        loadOnce();
        JsonObject o = CACHE.get(name);
        long now = System.currentTimeMillis();
        if (o != null && now - o.get("at").getAsLong() <= DAY) return o.get("usd").isJsonNull() ? Double.NaN : o.get("usd").getAsDouble();
        ScryfallBulk.Info b = ScryfallBulk.card(name);
        if (b != null && now - ScryfallBulk.cardsAt() <= 7 * DAY) return b.usd() == null ? Double.NaN : b.usd();
        return null;
    }

    /** True when a price fetched less than 24 h ago is known (from /cards/collection or a bulk index under a day old). */
    static boolean fresh(String name) {
        loadOnce();
        JsonObject o = CACHE.get(name);
        long now = System.currentTimeMillis();
        if (o != null && now - o.get("at").getAsLong() <= DAY) return true;
        return ScryfallBulk.card(name) != null && now - ScryfallBulk.cardsAt() <= DAY;
    }

    /** R13: a price of any age, with when it was fetched; usd null = no USD price known. null = never priced. */
    record Quote(Double usd, long at, String source) {}

    static Quote quote(String name) {
        loadOnce();
        JsonObject o = CACHE.get(name);
        Quote a = o == null ? null : new Quote(o.get("usd").isJsonNull() ? null : o.get("usd").getAsDouble(), o.get("at").getAsLong(), "collection");
        ScryfallBulk.Info b = ScryfallBulk.card(name);
        Quote z = b == null ? null : new Quote(b.usd(), ScryfallBulk.cardsAt(), "bulk");
        if (a == null) return z;
        if (z == null) return a;
        if (a.usd() == null && z.usd() != null) return z;
        return z.at() > a.at() && z.usd() != null ? z : a;
    }

    /** R13: Scryfall's purchase links for a card ({"tcgplayer","cardkingdom","cardmarket"}), as-is; empty when unknown. */
    static JsonObject buy(String name) {
        loadOnce();
        JsonObject o = CACHE.get(name);
        if (o != null && o.has("buy") && o.getAsJsonObject("buy").size() > 0) return o.getAsJsonObject("buy").deepCopy();
        JsonObject out = new JsonObject();
        ScryfallBulk.Info b = ScryfallBulk.card(name);
        if (b != null) b.buy().forEach(out::addProperty);
        return out;
    }

    /** When the oldest of these known prices was fetched (millis), or 0. */
    static long oldest(Collection<String> names) {
        long t = 0;
        for (String n : names) {
            Quote q = quote(n);
            if (q != null && q.usd() != null) t = t == 0 ? q.at() : Math.min(t, q.at());
        }
        return t;
    }

    /** Fetches the names that have no fresh price (user action only). Returns {"ok","fetched","requests","offline"?,"error"?}. */
    static JsonObject fetchMissing(Collection<String> names) {
        loadOnce();
        Set<String> want = new LinkedHashSet<>();
        for (String n : names) if (n != null && !n.isBlank() && !fresh(n)) want.add(n);
        JsonObject out = new JsonObject();
        out.addProperty("ok", true);
        int fetched = 0, requests = 0;
        List<String> list = new ArrayList<>(want);
        try {
            for (int i = 0; i < list.size(); i += BATCH) {
                List<String> part = list.subList(i, Math.min(list.size(), i + BATCH));
                JsonArray ids = new JsonArray();
                for (String n : part) {
                    JsonObject id = new JsonObject();
                    id.addProperty("name", n.contains(" // ") ? n.substring(0, n.indexOf(" // ")) : n);
                    ids.add(id);
                }
                JsonObject body = new JsonObject();
                body.add("identifiers", ids);
                String res = rateLimited(body.toString());
                requests++;
                JsonObject r = JsonParser.parseString(res).getAsJsonObject();
                long now = System.currentTimeMillis();
                Set<String> got = new LinkedHashSet<>();
                if (r.has("data")) {
                    for (JsonElement e : r.getAsJsonArray("data")) {
                        JsonObject c = e.getAsJsonObject();
                        String name = c.has("name") ? c.get("name").getAsString() : "";
                        Double usd = price(c);
                        JsonObject buy = new JsonObject();
                        if (c.has("purchase_uris") && c.get("purchase_uris").isJsonObject())
                            for (String k : new String[] { "tcgplayer", "cardkingdom", "cardmarket" })
                                if (c.getAsJsonObject("purchase_uris").has(k)) buy.add(k, c.getAsJsonObject("purchase_uris").get(k));
                        for (String n : part) {
                            String front = n.contains(" // ") ? n.substring(0, n.indexOf(" // ")) : n;
                            if (n.equalsIgnoreCase(name) || front.equalsIgnoreCase(name) || name.toLowerCase().startsWith(front.toLowerCase() + " // ")) {
                                put(n, usd, now, buy);
                                got.add(n);
                            }
                        }
                    }
                }
                for (String n : part) if (!got.contains(n)) put(n, null, now, null);   // not found: remember for a day, no retry storm
                fetched += got.size();
            }
        } catch (java.net.ConnectException | java.net.UnknownHostException | java.net.http.HttpConnectTimeoutException off) {
            out.addProperty("ok", false);
            out.addProperty("offline", true);
            out.addProperty("error", "Could not reach Scryfall (offline?). Suggestions still work; prices show as unknown.");
        } catch (Exception e) {
            out.addProperty("ok", false);
            out.addProperty("error", "Scryfall prices failed: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));   // R14 lab: never "null"
        }
        if (requests > 0) save();
        out.addProperty("fetched", fetched);
        out.addProperty("requests", requests);
        out.addProperty("asked", list.size());
        return out;
    }

    private static void put(String name, Double usd, long at, JsonObject buy) {
        JsonObject o = new JsonObject();
        if (usd == null) o.add("usd", com.google.gson.JsonNull.INSTANCE); else o.addProperty("usd", usd);
        o.addProperty("at", at);
        if (buy != null && buy.size() > 0) o.add("buy", buy);
        CACHE.put(name, o);
    }

    /** usd, else usd_etched, else usd_foil (strings in Scryfall's answer). */
    static Double price(JsonObject card) {
        if (!card.has("prices") || !card.get("prices").isJsonObject()) return null;
        JsonObject p = card.getAsJsonObject("prices");
        for (String k : new String[] { "usd", "usd_etched", "usd_foil" }) {
            if (p.has(k) && !p.get(k).isJsonNull()) {
                try { return Double.parseDouble(p.get(k).getAsString()); } catch (NumberFormatException ignored) { /* next */ }
            }
        }
        return null;
    }

    private static String rateLimited(String body) throws Exception {
        synchronized (OptimizerPrices.class) {
            long wait = lastCall + GAP_MS - System.currentTimeMillis();
            if (wait > 0) Thread.sleep(wait);
            lastCall = System.currentTimeMillis();
        }
        return fetcher.post(body);
    }

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();

    private static String httpPost(String json) throws Exception {
        for (int attempt = 0; attempt < 3; attempt++) {
            HttpRequest rq = HttpRequest.newBuilder(URI.create(API)).timeout(Duration.ofSeconds(20))
                    .header("User-Agent", userAgent()).header("Accept", "application/json;q=0.9,*/*;q=0.8")
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8)).build();
            HttpResponse<String> res = HTTP.send(rq, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (res.statusCode() == 429) { Thread.sleep(2000L * (attempt + 1)); continue; }   // Scryfall: never ignore 429
            if (res.statusCode() / 100 != 2) throw new java.io.IOException("HTTP " + res.statusCode());
            return res.body();
        }
        throw new java.io.IOException("Scryfall asked us to slow down (HTTP 429); try again in a minute");
    }

    /** For tests: forget everything (memory only). */
    static synchronized void resetForTests() { CACHE.clear(); file = null; loaded = true; lastCall = 0; }
}
