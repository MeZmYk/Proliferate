// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import forge.deck.Deck;
import forge.deck.io.DeckSerializer;

/**
 * Round 10 value pack routes and helpers for the app server (AppServer keeps the game; this keeps the extras):
 *   GET  /api/bracket/data       the bracket rules and the dated Game Changers list in use
 *   POST /api/bracket            {"file"} | {"precon"} | {"text","commanders"} -> BracketAnalyzer.analyze (full answer)
 *   GET  /api/bracket/decks      {"ok","ready","decks":{"<file>":{"bracket","name","gc","applies"}}} for my-decks
 *   GET  /api/bracket/precons    {"ok","ready","precons":{"<precon>":{...}}} (worked out once in the background, cached)
 *   POST /api/bracket/refresh    fetch the current Game Changers list from Scryfall (public JSON, no account; sends no
 *                                deck or personal data) into game-changers.json next to records.json. Names only: the
 *                                Permanent Fast Mana category always comes from the bundled commander-brackets.json.
 * Cached answers (my decks in memory, precons in precon-brackets.json) are keyed by the list date and
 * BracketAnalyzer.RULES_VERSION, so answers worked out under older bracket rules are redone.
 *   GET  /api/records            ?deck=<key>&limit=<n> -> {"ok","total","records":[newest first],"summary"}
 *   GET  /api/records/summary    {"ok","decks":{"file:x.txt":{"wins","losses","draws","games","lastAt"}},"total"}
 *   GET  /api/ai/styles          the AI personalities this Forge has (AiStyles)
 * Records live in records.json next to prefs.json (RecordsStore); a --quiet test server keeps none unless --records
 * FILE is given (like --prefs).
 */
final class ValuePack {
    private final File myDecks;
    private final Path bundledData;
    volatile RecordsStore records;
    private volatile Path dataDir;   // where game-changers.json / precon-brackets.json go (null = memory only)
    private volatile BracketAnalyzer.Data data;
    private volatile long dataStamp = -1;

    ValuePack(File myDecks, Path appDir) {
        this.myDecks = myDecks;
        this.bundledData = appDir.resolve("data").resolve("commander-brackets.json");
        CurveStats.appDir = appDir;   // R10 real curve: data/real-curve-baseline.json
        File parent = myDecks.getAbsoluteFile().getParentFile();
        setRecords((parent == null ? myDecks.getAbsoluteFile() : parent).toPath().resolve("records.json"));
    }

    /** null = keep no records (a --quiet test server without --records). */
    void setRecords(Path file) {
        records = file == null ? null : new RecordsStore(file);
        dataDir = file == null ? null : file.toAbsolutePath().getParent();
        dataStamp = -1;
        CurveStats.setDir(dataDir);   // R10 real curve: real-curve.json next to records.json (null = memory only)
    }

    /** The routes; null = not one of ours. */
    JsonObject api(HttpCall ex, String path, String method) throws Exception {
        switch (path) {
            case "/api/bracket/data": return bracketData();
            case "/api/bracket/decks": return myDeckBrackets();
            case "/api/bracket/precons": return preconBrackets(false);
            case "/api/ai/styles": return AiStyles.json();
            case "/api/formats": {   // R10 formats: formats, variants, planar and scheme decks (Formats.catalog)
                if (!LiveGame.forgeReady()) return AppServer.error("the card database is still loading; try again in a few seconds");
                return Formats.catalog();
            }
            case "/api/records/summary": {
                RecordsStore r = records;
                if (r == null) return off();
                return r.summary();
            }
            case "/api/records": {
                RecordsStore r = records;
                if (r == null) return off();
                String limit = AppServer.query(ex, "limit");
                return r.list(AppServer.query(ex, "deck"), limit.matches("\\d{1,5}") ? Integer.parseInt(limit) : 50);
            }
            default: break;
        }
        if (path.equals("/api/bracket") && method.equals("POST")) return analyzeRequest(body(ex));
        if (path.equals("/api/bracket/refresh") && method.equals("POST")) { IoCompat.readAll(ex.getRequestBody()); return refreshList(); }   // R21 android: IoCompat (Android 8-12)
        if (path.startsWith("/api/curve/optimize/")) return OptimizerApi.api(ex, path, method, myDecks, data(), dataDir);   // R12 optimizer: plan, prices, styles
        if (path.equals("/api/curve/optimize")) return Optimizer.api(ex, method, myDecks, data());   // R11 optimizer
        if (path.startsWith("/api/curve")) return CurveStats.api(ex, path, method, myDecks);   // R10 real curve
        return null;
    }

    private static JsonObject off() {
        JsonObject o = AppServer.error("records are off on this test server (start it with --records FILE)");
        o.addProperty("off", true);
        return o;
    }

    // ------------------------------------------------------------------ bracket data

    /** The data in use: the bundled file, or a downloaded game-changers.json with a newer list. */
    synchronized BracketAnalyzer.Data data() throws IOException {
        Path dl = dataDir == null ? null : dataDir.resolve("game-changers.json");
        // 0.3.3: the page showed only the file's path
        if (!Files.isRegularFile(bundledData)) throw new IOException("One of Proliferate's own files is missing: " + bundledData.getFileName() + ". Install Proliferate again (no need to remove it first).");
        long stamp = Files.getLastModifiedTime(bundledData).toMillis() ^ (dl != null && Files.isRegularFile(dl) ? Files.getLastModifiedTime(dl).toMillis() * 31 : 0);
        if (data != null && stamp == dataStamp) return data;
        BracketAnalyzer.Data d = BracketAnalyzer.load(bundledData, "bundled");
        if (dl != null && Files.isRegularFile(dl)) {
            try {
                JsonObject o = JsonParser.parseString(Files.readString(dl, StandardCharsets.UTF_8)).getAsJsonObject();
                List<String> names = new ArrayList<>();
                for (JsonElement e : o.getAsJsonArray("gameChangers")) names.add(e.getAsString());
                String date = o.has("listDate") ? o.get("listDate").getAsString() : "";
                // a newer downloaded list replaces the names only: the fast-mana category stays the bundled file's
                if (names.size() >= 20 && date.compareTo(d.listDate) > 0) {
                    d = d.withGameChangers(names, date, o.has("checked") ? o.get("checked").getAsString() : date, "downloaded");
                }
            } catch (Exception bad) {
                System.err.println("Brackets: ignoring " + dl + ": " + bad);
            }
        }
        if (data != null && !answerKey(d).equals(answerKey(data))) { deckCache.clear(); precons = null; }
        data = d;
        dataStamp = stamp;
        return d;
    }

    private JsonObject bracketData() throws IOException {
        BracketAnalyzer.Data d = data();
        JsonObject o = d.toJson();
        o.addProperty("ok", true);
        o.addProperty("origin", d.origin);
        return o;
    }

    // ------------------------------------------------------------------ analysing decks

    private JsonObject analyzeRequest(JsonObject req) throws Exception {
        if (!LiveGame.forgeReady()) return loading();
        Deck deck;
        if (req.has("file")) {
            File f = deckFile(req.get("file").getAsString());
            if (f == null) return AppServer.error("no deck file my-decks/" + req.get("file").getAsString());
            return fileAnalysis(f, true);
        } else if (req.has("precon")) {
            deck = DeckSerializer.fromFile(LiveGame.precon(req.get("precon").getAsString()));
        } else if (req.has("text")) {
            if (!req.has("name")) req.addProperty("name", "Deck");
            DeckImport.Result r = TesterServer.parsePasted(req, true);
            if (DeckImport.notADeck(r) != null) return AppServer.error(DeckImport.notADeck(r));
            deck = r.deck() != null ? r.deck() : r.parsed();
        } else {
            return AppServer.error("send \"file\", \"precon\" or \"text\"");
        }
        if (deck == null) return AppServer.error("could not read that deck");
        return withBanned(BracketAnalyzer.analyze(BracketAnalyzer.cardsOf(deck), data()), deck);
    }

    /**
     * 2026-12-17 house rules: "banned":[names] (the Commander banned list) and "legal":false when there are any. The Deck
     * Lab then shows "Not Commander-legal (house rules)" instead of a bracket number, and the banned cards as their own
     * checklist row; the other limits are worked out as before.
     */
    static JsonObject withBanned(JsonObject a, Deck deck) {
        if (a == null || deck == null || !a.has("bracket")) return a;
        try {
            List<String> b = HouseRules.banned("commander", deck);
            JsonArray arr = new JsonArray();
            b.forEach(arr::add);
            a.add("banned", arr);
            a.addProperty("legal", b.isEmpty());
        } catch (RuntimeException e) {
            // only an extra
        }
        return a;
    }

    private static JsonObject loading() {
        JsonObject o = AppServer.error("the card database is still loading; try again in a few seconds");
        o.addProperty("loading", true);
        return o;
    }

    private File deckFile(String name) throws IOException {
        if (name == null || name.isBlank() || name.contains("/") || name.contains("\\") || name.contains("..") || name.startsWith(".")) return null;
        File f = new File(myDecks, name);
        return f.isFile() && f.getCanonicalFile().getParentFile().equals(myDecks.getCanonicalFile()) ? f : null;
    }

    private record Cached(long modified, long size, String listDate, JsonObject full) {}

    /** Brackets 2026-12: the list date AND the rules the answer was worked out under (an older answer is redone). */
    static String answerKey(BracketAnalyzer.Data d) { return d.listDate + "|" + BracketAnalyzer.RULES_VERSION + "|v" + d.version; }
    private final Map<String, Cached> deckCache = new ConcurrentHashMap<>();

    /** A deck file's analysis, cached per file time stamp, size and list date. */
    private JsonObject fileAnalysis(File f, boolean full) throws IOException {
        BracketAnalyzer.Data d = data();
        String key = f.getCanonicalPath();
        Cached c = deckCache.get(key);
        if (c == null || c.modified() != f.lastModified() || c.size() != f.length() || !c.listDate().equals(answerKey(d))) {
            DeckImport.Result r = DeckImport.read(f, true);
            Deck deck = r.deck() != null ? r.deck() : r.parsed();
            JsonObject a = DeckImport.notADeck(r) != null ? AppServer.error(DeckImport.notADeck(r)) : deck == null ? AppServer.error("could not read " + f.getName()) : withBanned(BracketAnalyzer.analyze(BracketAnalyzer.cardsOf(deck), d), deck);
            if (deckCache.size() > 500) deckCache.clear();
            c = new Cached(f.lastModified(), f.length(), answerKey(d), a);
            deckCache.put(key, c);
        }
        return full ? c.full().deepCopy() : (c.full().has("bracket") ? BracketAnalyzer.brief(c.full()) : c.full());
    }

    private JsonObject myDeckBrackets() throws IOException {
        JsonObject o = new JsonObject();
        o.addProperty("ok", true);
        if (!LiveGame.forgeReady()) { o.addProperty("ready", false); return o; }
        JsonObject decks = new JsonObject();
        File[] files = myDecks.listFiles(f -> f.isFile() && !f.getName().startsWith(".") && f.getName().matches("(?i).+\\.(txt|dck|dec)$")
                && !f.getName().equalsIgnoreCase("README.txt"));
        if (files != null) for (File f : files) {
            try { decks.add(f.getName(), fileAnalysis(f, false)); }
            catch (Exception e) { System.err.println("Brackets: " + f.getName() + ": " + e); }
        }
        o.addProperty("ready", true);
        o.add("decks", decks);
        o.addProperty("listDate", data().listDate);
        return o;
    }

    // ------------------------------------------------------------------ precons (worked out once, cached)

    private volatile Map<String, JsonObject> precons;
    private volatile Thread preconJob;

    /** wait = block until the precons are done (game start with "match my bracket"). */
    JsonObject preconBrackets(boolean wait) throws IOException {
        JsonObject o = new JsonObject();
        o.addProperty("ok", true);
        Map<String, JsonObject> p = precons(wait);
        o.addProperty("ready", p != null);
        if (p != null) {
            JsonObject all = new JsonObject();
            p.forEach(all::add);
            o.add("precons", all);
        }
        o.addProperty("listDate", data().listDate);
        return o;
    }

    private Map<String, JsonObject> precons(boolean wait) throws IOException {
        BracketAnalyzer.Data d = data();
        Map<String, JsonObject> p = precons;
        if (p != null) return p;
        if (!LiveGame.forgeReady() && !wait) return null;
        synchronized (this) {
            if (precons != null) return precons;
            Map<String, JsonObject> disk = readPreconCache(d);
            if (disk != null) { precons = disk; return disk; }
            if (preconJob == null || !preconJob.isAlive()) {
                preconJob = new Thread(() -> computePrecons(d), "precon-brackets");
                preconJob.setDaemon(true);
                preconJob.start();
            }
        }
        if (wait) {
            try { preconJob.join(120_000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
        return precons;
    }

    private void computePrecons(BracketAnalyzer.Data d) {
        try {
            LiveGame.initForge();
            long t0 = System.currentTimeMillis();
            Map<String, JsonObject> m = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            for (String name : LiveGame.preconNames()) {
                try {
                    Deck deck = DeckSerializer.fromFile(new File(LiveGame.PRECONS, name + ".dck"));
                    if (deck != null) m.put(name, BracketAnalyzer.brief(BracketAnalyzer.analyze(BracketAnalyzer.cardsOf(deck), d)));
                } catch (Exception e) {
                    System.err.println("Brackets: precon " + name + ": " + e);
                }
            }
            precons = m;
            System.err.println("Brackets: " + m.size() + " precons analysed in " + (System.currentTimeMillis() - t0) + " ms");
            writePreconCache(d, m);
        } catch (Throwable t) {
            System.err.println("Brackets: precon analysis failed: " + t);
        }
    }

    /**
     * The precon cache's key. Brackets 2026-12: it includes the rules version and the data file's version, so a cache
     * written under the old brackets (names Core / Upgraded / Optimized / cEDH, old limits) is worked out again.
     */
    static String cacheKey(BracketAnalyzer.Data d, int precons) {
        return "rules " + BracketAnalyzer.RULES_VERSION + "|v" + d.version + "|" + d.listDate + "|" + d.gameChangers.size() + "|" + d.fastMana.size()
                + "|" + d.massLandDenial.size() + "|" + d.combos.size() + "|" + precons;
    }

    private static String cacheKey(BracketAnalyzer.Data d) { return cacheKey(d, LiveGame.preconNames().size()); }

    /** Is this precon-brackets.json written for the data and rules in use? (Old caches: no.) */
    static boolean cacheCurrent(JsonObject cache, BracketAnalyzer.Data d, int precons) {
        if (cache == null || !cache.has("key") || !cache.get("key").isJsonPrimitive() || !cache.has("precons") || !cache.get("precons").isJsonObject()) return false;
        if (!cacheKey(d, precons).equals(cache.get("key").getAsString())) return false;
        for (Map.Entry<String, JsonElement> e : cache.getAsJsonObject("precons").entrySet()) {
            JsonElement v = e.getValue();
            if (!v.isJsonObject() || !v.getAsJsonObject().has("rules") || !BracketAnalyzer.RULES_VERSION.equals(v.getAsJsonObject().get("rules").getAsString())) return false;
        }
        return true;
    }

    private Map<String, JsonObject> readPreconCache(BracketAnalyzer.Data d) {
        if (dataDir == null) return null;
        Path f = dataDir.resolve("precon-brackets.json");
        try {
            if (!Files.isRegularFile(f)) return null;
            JsonObject o = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            if (!cacheCurrent(o, d, LiveGame.preconNames().size())) return null;   // Brackets 2026-12: old rules = work it out again
            Map<String, JsonObject> m = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            for (Map.Entry<String, JsonElement> e : o.getAsJsonObject("precons").entrySet()) m.put(e.getKey(), e.getValue().getAsJsonObject());
            return m;
        } catch (Exception e) {
            return null;
        }
    }

    private void writePreconCache(BracketAnalyzer.Data d, Map<String, JsonObject> m) {
        if (dataDir == null) return;
        try {
            JsonObject o = new JsonObject();
            o.addProperty("key", cacheKey(d));
            JsonObject all = new JsonObject();
            m.forEach(all::add);
            o.add("precons", all);
            Files.createDirectories(dataDir);
            Path tmp = dataDir.resolve("precon-brackets.json.tmp");
            Files.writeString(tmp, DeckTester.GSON.toJson(o), StandardCharsets.UTF_8);
            Files.move(tmp, dataDir.resolve("precon-brackets.json"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            System.err.println("Brackets: could not save the precon cache: " + e);
        }
    }

    /**
     * "Match AI decks to my bracket": the precons of pool whose estimated bracket is closest to want (the same
     * bracket when there are any). The pool stays as it is when the precons are not worked out yet.
     */
    List<String> nearBracket(List<String> pool, int want) { return nearBracket(pool, want, 1); }

    /**
     * 2026-12-18 final QA (P-7): the same, widened to the next-nearest brackets until at least {@code need} precons are
     * in it (need = the "match my bracket" seats still to deal), so a bracket with fewer precons than seats does not
     * always give the same ones first: every seat picks at random among them all.
     */
    List<String> nearBracket(List<String> pool, int want, int need) {
        try {
            Map<String, JsonObject> m = precons(true);
            if (m == null || pool.isEmpty()) return pool;
            int best = Integer.MAX_VALUE;
            for (String n : pool) if (m.containsKey(n)) best = Math.min(best, Math.abs(m.get(n).get("bracket").getAsInt() - want));
            if (best == Integer.MAX_VALUE) return pool;
            List<String> out = new ArrayList<>();
            for (int dist = best; dist <= 5; dist++) {
                out.clear();
                for (String n : pool) if (m.containsKey(n) && Math.abs(m.get(n).get("bracket").getAsInt() - want) <= dist) out.add(n);
                if (out.size() >= Math.max(1, need)) break;
            }
            return out.isEmpty() ? pool : out;
        } catch (IOException e) {
            return pool;
        }
    }

    // ------------------------------------------------------------------ refresh the Game Changers list

    private JsonObject refreshList() {
        try {
            Net.Client http = Net.client(Duration.ofSeconds(10), true);   // R21 android: Net (was java.net.http)
            Set<String> names = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            String next = "https://api.scryfall.com/cards/search?q=is%3Agamechanger&unique=cards";
            for (int page = 0; next != null && page < 5; page++) {
                Net.Request rq = Net.Request.get(next).timeout(Duration.ofSeconds(20))
                        .header("User-Agent", OptimizerOnline.userAgent())   /* R14 lab: the shared app User-Agent */.header("Accept", "application/json");
                Net.Response res = http.send(rq);
                String resBody = res.string();
                if (res.statusCode() != 200) return AppServer.error("Scryfall answered " + res.statusCode());
                JsonObject o = JsonParser.parseString(resBody).getAsJsonObject();
                for (JsonElement e : o.getAsJsonArray("data")) {
                    String n = e.getAsJsonObject().get("name").getAsString();
                    names.add(n.contains(" // ") ? n.substring(0, n.indexOf(" // ")) : n);
                }
                next = o.has("has_more") && o.get("has_more").getAsBoolean() && o.has("next_page") ? o.get("next_page").getAsString() : null;
                if (next != null) Thread.sleep(150);   // Scryfall asks for 50-100 ms between requests
            }
            if (names.size() < 20) return AppServer.error("Scryfall sent only " + names.size() + " names; the list was not changed");
            BracketAnalyzer.Data cur = data();
            Set<String> old = new HashSet<>(cur.gameChangers.values());
            JsonArray added = new JsonArray(), removed = new JsonArray();
            for (String n : names) if (!old.contains(n)) added.add(n);
            for (String n : old) if (!names.contains(n)) removed.add(n);
            JsonObject out = new JsonObject();
            out.addProperty("ok", true);
            out.addProperty("count", names.size());
            out.add("added", added);
            out.add("removed", removed);
            if (added.isEmpty() && removed.isEmpty()) {
                out.addProperty("changed", false);
                out.addProperty("listDate", cur.listDate);
                return out;
            }
            String today = LocalDate.now().toString();
            JsonObject doc = new JsonObject();
            doc.addProperty("listDate", today);
            doc.addProperty("checked", today);
            doc.addProperty("source", "https://api.scryfall.com/cards/search?q=is%3Agamechanger&unique=cards");
            JsonArray gc = new JsonArray();
            names.forEach(gc::add);
            doc.add("gameChangers", gc);
            out.addProperty("changed", true);
            out.addProperty("listDate", today);
            if (dataDir == null) {
                synchronized (this) { data = cur.withGameChangers(new ArrayList<>(names), today, today, "downloaded"); deckCache.clear(); precons = null; }
                out.addProperty("saved", false);
                return out;
            }
            Files.createDirectories(dataDir);
            Path tmp = dataDir.resolve("game-changers.json.tmp");
            Files.writeString(tmp, DeckTester.GSON.toJson(doc), StandardCharsets.UTF_8);
            Files.move(tmp, dataDir.resolve("game-changers.json"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            out.addProperty("saved", true);
            return out;
        } catch (Exception e) {
            return AppServer.error("could not fetch the list: " + (e.getMessage() == null ? e.toString() : e.getMessage()));
        }
    }

    // ------------------------------------------------------------------ win-loss records

    /**
     * Files one finished app game. humanSpec = the deck spec seat 1 started with ({"file"}, {"precon"}, {"text"},
     * {"random"}); result = LiveGame.play's answer; outBeforeStop = the game was stopped from the app (new game,
     * End game, Quit) after you had already lost or conceded: that still counts as a loss. A game stopped while you
     * were still in it (abandoned) is not filed.
     */
    void recordGame(List<String> names, List<String> deckNames, JsonElement humanSpec, boolean commander, JsonObject result,
                    long seed, AiStyles.Setup setup, boolean stopped, boolean outBeforeStop, long startedAt) {
        RecordsStore r = records;
        if (r == null || result == null) return;
        if (stopped && !outBeforeStop) return;   // abandoned
        if (result.has("stuck") && !result.get("eliminated").toString().contains("\"player\":" + new com.google.gson.JsonPrimitive(names.get(0)))) return;   // 0.3.3 (E-1): stopped because somebody else left
        try {
            r.add(buildRecord(names, deckNames, humanSpec, commander, result, seed, setup, stopped, startedAt));
        } catch (Exception e) {
            System.err.println("Records: could not save the game: " + e);
            Notices.notSaved(Notices.GAME, "Your last game was", r.file, e);   // 0.3.3: only the log said so
        }
    }

    static JsonObject buildRecord(List<String> names, List<String> deckNames, JsonElement humanSpec, boolean commander,
                                  JsonObject result, long seed, AiStyles.Setup setup, boolean stopped, long startedAt) {
        String you = names.get(0);
        JsonObject deck = new JsonObject();
        JsonObject spec = humanSpec != null && humanSpec.isJsonObject() ? humanSpec.getAsJsonObject() : new JsonObject();
        if (humanSpec != null && humanSpec.isJsonPrimitive()) {
            String s = humanSpec.getAsString();
            if (s.startsWith("precon:")) spec.addProperty("precon", s.substring(7));
            else if (!DeckTester.isRandom(s)) spec.addProperty("file", s);
        }
        if (spec.has("file")) {
            String f = spec.get("file").getAsString();
            deck.addProperty("file", f);
            deck.addProperty("name", f.replaceFirst("(?i)\\.(txt|dck|dec)$", ""));
        } else if (spec.has("precon") || spec.has("random")) {
            deck.addProperty("precon", deckNames.get(0));
            deck.addProperty("name", deckNames.get(0));
        } else {
            deck.addProperty("name", "Pasted list");
        }
        deck.addProperty("key", RecordsStore.deckKey(deck));

        String winner = result.has("winner") && !result.get("winner").isJsonNull() ? result.get("winner").getAsString() : null;
        // R10 formats: in Team battle and Archenemy a team wins together ("winners"); your ally winning is your win
        if (winner != null && !you.equals(winner) && result.has("winners") && result.get("winners").isJsonArray()
                && result.getAsJsonArray("winners").contains(new com.google.gson.JsonPrimitive(you))) winner = you;
        boolean draw = result.has("draw") && result.get("draw").getAsBoolean();
        JsonObject youOut = null, lastOut = null;
        if (result.has("eliminated")) {
            for (JsonElement e : result.getAsJsonArray("eliminated")) {
                JsonObject el = e.getAsJsonObject();
                if (el.has("player") && el.get("player").getAsString().equals(you) && youOut == null) youOut = el;
                lastOut = el;
            }
        }
        String res, how;
        String why = result.has("drawReason") ? result.get("drawReason").getAsString() : "";
        if (youOut != null && youOut.has("drew") && winner == null) {
            // 0.3.3: you and everyone still in died at the same moment: a draw (rule 104.4a), it was filed as a loss
            res = "draw";
            how = "Draw: everyone left lost at the same moment" + turnText(youOut);
        } else if (youOut != null && !you.equals(winner)) {   // 0.3.3 (D210): left after you were out = a loss (nobody has won yet, Formats.decorateResult)
            res = "loss";
            String h = youOut.has("how") && !youOut.get("how").isJsonNull() ? youOut.get("how").getAsString() : "";
            String mate = youOut.has("teammate") ? youOut.get("teammate").getAsString() : null;   // 0.3.3 (D218): the ally's loss took you along
            how = mate != null ? "Lost: " + mate + (h.equals("conceded") ? " conceded" : " drew from an empty library") + turnText(youOut)
                    : h.equals("conceded") ? "Conceded" + turnText(youOut) : h.equals("decked") ? "Lost by drawing from an empty library" + turnText(youOut)
                    : "Lost to " + (h.isEmpty() ? "a card effect" : h) + turnText(youOut);
        } else if (you.equals(winner)) {
            res = "win";
            String h = lastOut != null && lastOut.has("how") && !lastOut.get("how").isJsonNull() ? lastOut.get("how").getAsString() : "";
            how = result.has("wonBy") ? "Won with " + result.get("wonBy").getAsString() : h.isEmpty() ? "Won"
                    : h.equals("decked") ? "Won: the last rival drew from an empty library" : h.equals("conceded") ? "Won: the last rival conceded" : "Won: the last rival lost to " + h;
        } else if (stopped && !draw && winner == null) {   // 0.3.3 (D210): you conceded and left before Forge took you out
            res = "loss";
            how = "Conceded";
        } else if (draw || winner == null) {
            res = "draw";
            how = result.has("turnCapReached") && result.get("turnCapReached").getAsBoolean() ? "Draw: turn limit"
                    : why.isEmpty() ? "Draw" : "Draw. " + why;   // 0.3.3: an endless loop, too big for the memory, a card
        } else {
            res = "loss";
            how = winner + " won";
        }
        JsonObject rec = new JsonObject();
        long now = System.currentTimeMillis();
        rec.addProperty("at", now);
        rec.addProperty("date", LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME).replaceFirst("\\.\\d+$", ""));
        rec.add("deck", deck);
        rec.addProperty("format", commander ? "commander" : "constructed");
        if (result.has("format")) rec.add("format", result.get("format"));             // R10 formats: "brawl", "commander+planechase"...
        if (result.has("formatLabel")) rec.add("formatLabel", result.get("formatLabel"));   // "Standard Brawl · Planechase"
        rec.addProperty("you", you);
        JsonArray opps = new JsonArray(), allies = new JsonArray();
        JsonObject teams = result.has("teams") && result.get("teams").isJsonObject() ? result.getAsJsonObject("teams") : new JsonObject();
        for (int i = 1; i < names.size(); i++) {
            JsonObject o = new JsonObject();
            o.addProperty("name", names.get(i));
            o.addProperty("deck", deckNames.get(i));
            String style = setup == null ? "" : setup.style(names.get(i));
            if (!style.isEmpty()) o.addProperty("style", style);
            // 0.3.3 (D224: your ally was listed among your opponents): Team battle and Archenemy say who is on which team
            boolean ally = teams.has(you) && teams.has(names.get(i)) && teams.get(you).equals(teams.get(names.get(i)));
            (ally ? allies : opps).add(o);
        }
        rec.add("opponents", opps);
        if (!allies.isEmpty()) rec.add("allies", allies);
        rec.addProperty("result", res);
        rec.addProperty("turns", result.has("turns") ? result.get("turns").getAsInt() : 0);
        rec.addProperty("how", how);
        // 0.3.3: a game you left after you were out was still being played: Forge names every survivor a winner, so no name
        if (winner != null && (!stopped || winner.equals(you))) rec.addProperty("winner", winner);
        rec.addProperty("durationMs", startedAt > 0 ? Math.max(0, now - startedAt) : (result.has("durationMs") ? result.get("durationMs").getAsLong() : 0));
        rec.addProperty("seed", seed);
        int life = setup == null ? 0 : setup.startingLife();
        rec.addProperty("startingLife", life > 0 ? life : result.has("startingLife") ? result.get("startingLife").getAsInt() : commander ? 40 : 20);   // R10 formats: the format's own life
        // 0.3.3 (F-27: a Duel Commander game was listed as plain Commander): one rival and 20 life is that format (Play's preset)
        if (commander && names.size() == 2 && rec.get("startingLife").getAsInt() == 20 && (!rec.has("format") || "commander".equals(rec.get("format").getAsString())))
            rec.addProperty("formatLabel", "Duel Commander");
        if (setup != null && !setup.aiMulligans()) rec.addProperty("aiMulligans", false);
        // 2026-12-17: a house-rules game (banned cards allowed): listed with a "House rules" badge, kept out of the
        // win-loss tallies (RecordsStore.count)
        if ((setup != null && setup.houseRules()) || (result.has("houseRules") && result.get("houseRules").getAsBoolean())) rec.addProperty("houseRules", true);
        return rec;
    }

    private static String turnText(JsonObject el) {
        return el.has("turn") ? " (turn " + el.get("turn").getAsInt() + ")" : "";
    }

    /** 0.3.3 (D115): games are on file for this deck file name. */
    boolean hasRecords(String file) {
        RecordsStore r = records;
        return r != null && r.list("file:" + file, 1).get("total").getAsInt() > 0;
    }

    /** A deck file was renamed: its history follows. */
    void renamed(String from, String to) {
        RecordsStore r = records;
        if (r == null) return;
        try { r.renameDeck(from, to); } catch (IOException e) { System.err.println("Records: rename " + from + " -> " + to + ": " + e); }
    }

    private static JsonObject body(HttpCall ex) throws IOException {
        String text = new String(IoCompat.readAll(ex.getRequestBody()), StandardCharsets.UTF_8);   // R21 android: IoCompat (Android 8-12)
        if (text.isBlank()) return new JsonObject();
        JsonElement e = JsonParser.parseString(text);
        if (!e.isJsonObject()) throw new IllegalArgumentException("the body must be a JSON object");
        return e.getAsJsonObject();
    }
}
