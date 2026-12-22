// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Round 10 value pack: the win-loss record of every finished app game, in records.json next to prefs.json (that is,
 * next to the decks folder: Documents\Proliferate\records.json in the installed app).
 *
 * File: {"version":1,"records":[record, ...]} oldest first. A record:
 *   {"id","at":ms,"date":"2026-12-10T15:40:12","deck":{"key":"file:Atraxa.txt","file":"Atraxa.txt","name":"Atraxa"}
 *    (or {"key":"precon:<name>","precon":..,"name":..} or {"key":"pasted","name":"Pasted list"}),
 *    "format":"commander","you":"You","opponents":[{"name","deck","style"}],"result":"win"|"loss"|"draw",
 *    "turns":12,"how":"Lost to combat damage","durationMs","seed","startingLife"}
 * Writes go to records.json.tmp, the old file is copied to records.json.bak, then the tmp file is moved over
 * records.json (atomic where the disk allows). A broken records.json is read from the .bak instead. Only the newest
 * MAX records are kept. Deck rename moves a deck's history to its new name; delete keeps it (the deck goes to .trash
 * and can come back, with Undo or by hand). Only when a new deck takes a deleted deck's name does that history move aside, to
 * "Atraxa (deleted 2026-12-21 22.55.00)" (0.3.3, AppServer.setAside).
 */
final class RecordsStore {
    static final int MAX = 20000;
    final Path file;

    RecordsStore(Path file) { this.file = file.toAbsolutePath().normalize(); }

    /** The key a deck's records are filed under: "file:<deck file>", "precon:<name>" or "pasted". */
    static String deckKey(JsonObject deck) {
        if (deck == null) return "pasted";
        if (deck.has("file") && !deck.get("file").isJsonNull()) return "file:" + deck.get("file").getAsString();
        if (deck.has("precon") && !deck.get("precon").isJsonNull()) return "precon:" + deck.get("precon").getAsString();
        return "pasted";
    }

    synchronized void add(JsonObject record) throws IOException {
        JsonArray all = records();
        JsonObject r = record.deepCopy();
        if (!r.has("id")) r.addProperty("id", System.currentTimeMillis() + "-" + Integer.toHexString((int) (Math.random() * 0xffff)));
        if (!r.has("at")) r.addProperty("at", System.currentTimeMillis());
        unsaved.add(r);   // 0.3.3: a game that could not be written (Documents blocked) goes in with the next one that can
        JsonArray next = all.deepCopy();
        next.addAll(unsaved);
        while (next.size() > MAX) next.remove(0);
        save(next);
        unsaved = new JsonArray();
        Notices.clear(Notices.GAME);
    }

    private JsonArray unsaved = new JsonArray();

    /** At the start: reads the file once, so a damaged one is noticed (and told: Notices) before the next game hides it. */
    synchronized void check() { records(); }

    /** 0.3.3: the backup is one game behind, and nobody was told. The damaged file is kept for a look (records.damaged.json). */
    private void damaged(boolean backup) {
        Path keep = file.resolveSibling("records.damaged.json");
        long when = 0;
        try {
            when = Files.getLastModifiedTime(file).toMillis();
            Files.copy(file, keep, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            System.err.println("Records: could not keep the damaged file: " + e);
        }
        Notices.put("records-damaged-" + when, "warn", "A game may be missing", backup
                ? "The file with your finished games was damaged (a power cut can do that), so Proliferate uses its backup. Your newest game may be missing from Records."
                : "The file with your finished games was damaged and there was no backup, so Records starts again from here. The damaged file is kept: " + keep);
    }

    /** {"ok":true,"total":n,"records":[newest first]}; deckKey null/empty = every deck; limit <= 0 = all. */
    synchronized JsonObject list(String deckKey, int limit) {
        JsonArray all = records();
        JsonArray out = new JsonArray();
        int total = 0;
        for (int i = all.size() - 1; i >= 0; i--) {
            JsonObject r = all.get(i).getAsJsonObject();
            if (deckKey != null && !deckKey.isEmpty() && !deckKey.equals(keyOf(r))) continue;
            total++;
            if (limit <= 0 || out.size() < limit) out.add(r);
        }
        JsonObject o = new JsonObject();
        o.addProperty("ok", true);
        o.addProperty("total", total);
        o.add("records", out);
        o.add("summary", tally(all, deckKey));
        return o;
    }

    /** {"ok":true,"decks":{"file:x.txt":{"wins","losses","draws","games","lastAt","name"},...},"total":{...}}. */
    synchronized JsonObject summary() {
        JsonArray all = records();
        JsonObject decks = new JsonObject();
        for (JsonElement e : all) {
            JsonObject r = e.getAsJsonObject();
            String k = keyOf(r);
            if (!decks.has(k)) decks.add(k, emptyTally());
            count(decks.getAsJsonObject(k), r);
        }
        JsonObject o = new JsonObject();
        o.addProperty("ok", true);
        o.add("decks", decks);
        o.add("total", tally(all, null));
        return o;
    }

    /** A deck file was renamed: its records follow (key, file and name). Returns how many moved. */
    synchronized int renameDeck(String fromFile, String toFile) throws IOException {
        JsonArray all = records();
        int moved = 0;
        String from = "file:" + fromFile;
        for (JsonElement e : all) {
            JsonObject r = e.getAsJsonObject();
            if (!from.equals(keyOf(r))) continue;
            JsonObject d = r.has("deck") && r.get("deck").isJsonObject() ? r.getAsJsonObject("deck") : new JsonObject();
            d.addProperty("key", "file:" + toFile);
            d.addProperty("file", toFile);
            d.addProperty("name", toFile.replaceFirst("(?i)\\.(txt|dck|dec)$", ""));
            r.add("deck", d);
            moved++;
        }
        if (moved > 0) save(all);
        return moved;
    }

    // ------------------------------------------------------------------ internals

    private static String keyOf(JsonObject r) {
        if (r.has("deck") && r.get("deck").isJsonObject()) {
            JsonObject d = r.getAsJsonObject("deck");
            if (d.has("key") && !d.get("key").isJsonNull()) return d.get("key").getAsString();
            return deckKey(d);
        }
        return "pasted";
    }

    private static JsonObject emptyTally() {
        JsonObject t = new JsonObject();
        t.addProperty("wins", 0);
        t.addProperty("losses", 0);
        t.addProperty("draws", 0);
        t.addProperty("games", 0);
        return t;
    }

    /**
     * 2026-12-17: house-rules games (banned cards allowed, "houseRules":true) are kept out of the normal win-loss tallies
     * (deck tiles, the Deck Lab's record, the totals); they are only counted in "houseRules" (games) and still listed.
     */
    static boolean houseRules(JsonObject r) {
        try {
            return r.has("houseRules") && r.get("houseRules").getAsBoolean();
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static void count(JsonObject t, JsonObject r) {
        if (houseRules(r)) {
            t.addProperty("houseRules", (t.has("houseRules") ? t.get("houseRules").getAsInt() : 0) + 1);
            return;
        }
        String res = r.has("result") ? r.get("result").getAsString() : "";
        String field = res.equals("win") ? "wins" : res.equals("loss") ? "losses" : "draws";
        t.addProperty(field, t.get(field).getAsInt() + 1);
        t.addProperty("games", t.get("games").getAsInt() + 1);
        if (r.has("at")) t.add("lastAt", r.get("at"));
        if (r.has("deck") && r.get("deck").isJsonObject() && r.getAsJsonObject("deck").has("name")) t.add("name", r.getAsJsonObject("deck").get("name"));
    }

    private static JsonObject tally(JsonArray all, String deckKey) {
        JsonObject t = emptyTally();
        for (JsonElement e : all) {
            JsonObject r = e.getAsJsonObject();
            if (deckKey == null || deckKey.isEmpty() || deckKey.equals(keyOf(r))) count(t, r);
        }
        return t;
    }

    /** The stored records (a copy), or [] when there is no file; a broken file is read from records.json.bak. */
    private JsonArray records() {
        try {
            if (cache != null && Files.isRegularFile(file) && Files.getLastModifiedTime(file).toMillis() == cacheStamp[0]
                    && Files.size(file) == cacheStamp[1]) return cache;
        } catch (IOException ignored) {
            // read it again below
        }
        cache = null;
        boolean broken = false;
        for (Path p : List.of(file, file.resolveSibling(file.getFileName() + ".bak"))) {
            try {
                if (!Files.isRegularFile(p)) continue;
                JsonElement e = JsonParser.parseString(Files.readString(p, StandardCharsets.UTF_8));
                if (e.isJsonObject() && e.getAsJsonObject().has("records") && e.getAsJsonObject().get("records").isJsonArray()) {
                    JsonArray a = e.getAsJsonObject().getAsJsonArray("records");
                    if (p.equals(file)) remember(a);
                    else if (broken) damaged(true);
                    return a;
                }
                broken |= p.equals(file);
            } catch (Exception bad) {
                broken |= p.equals(file) && !(bad instanceof java.nio.file.FileSystemException);   // not when it is only in use or blocked
                System.err.println("Records: could not read " + p + ": " + bad);
            }
        }
        if (broken) damaged(false);
        return new JsonArray();
    }

    private JsonArray cache;   // the parsed file, while its time stamp and size stay the same
    private final long[] cacheStamp = new long[2];

    private void remember(JsonArray a) {
        try {
            cacheStamp[0] = Files.getLastModifiedTime(file).toMillis();
            cacheStamp[1] = Files.size(file);
            cache = a;
        } catch (IOException e) {
            cache = null;
        }
    }

    private void save(JsonArray all) throws IOException {
        cache = null;
        JsonObject doc = new JsonObject();
        doc.addProperty("version", 1);
        doc.addProperty("savedAt", System.currentTimeMillis());
        doc.add("records", all);
        Files.createDirectories(file.getParent());
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(tmp, DeckTester.GSON.toJson(doc), StandardCharsets.UTF_8);
        if (Files.isRegularFile(file)) {
            // keep the last good file as .bak (only if it still reads: a broken file never replaces a good backup)
            try {
                JsonElement cur = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
                if (cur.isJsonObject()) Files.copy(file, file.resolveSibling(file.getFileName() + ".bak"), StandardCopyOption.REPLACE_EXISTING);
            } catch (Exception broken) {
                System.err.println("Records: " + file + " was unreadable; the .bak is kept as it is");
            }
        }
        try {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        }
        remember(all);
    }
}
