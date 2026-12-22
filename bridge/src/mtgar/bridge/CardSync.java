// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;

import forge.card.CardEdition;
import forge.card.CardRarity;
import forge.card.CardRules;
import forge.card.CardStateName;
import forge.game.ability.AbilityFactory;
import forge.game.card.Card;
import forge.game.card.CardFactory;
import forge.game.card.CardState;
import forge.game.keyword.Keyword;
import forge.game.trigger.Trigger;
import forge.item.PaperCard;
import forge.util.FileUtil;

/**
 * Card updates: brings this engine's card scripts up to date with Forge's GitHub repository (Card-Forge/forge,
 * GPL-3.0, branch master) without updating the engine itself.
 *
 *   check    2 GitHub API calls: the master commit, then its whole git tree (recursive). Every upstream blob SHA under
 *            forge-gui/res/cardsfolder, res/tokenscripts and res/editions is compared with the git blob SHA of the
 *            local copy (sha1 of "blob <len>\0<bytes>", also tried with CRLF turned into LF) read from
 *            forge-run/res/cardsfolder/cardsfolder.zip, res/tokenscripts/cardsfolder.zip and res/editions/*.txt.
 *            Nothing is downloaded. Files someone installed by hand (zip entries newer than the packed snapshot, or
 *            changed after a sync) are kept unless upstream changed them later (one commits?path= call each).
 *   update   check, then download only the new/changed files from raw.githubusercontent.com (8 at a time, SHA
 *            verified), validate every script against THIS engine (Forge's own CardRules.Reader, then a real Card
 *            from CardFactory with every trigger and sub-ability built, plus a vocabulary check: ability parameters,
 *            Count$ functions and keywords that no local script uses mean "needs a newer engine"), back up the
 *            current files to forge-run/backups/cards-<time>/, and stage the new zips + edition files in
 *            forge-run/cardsync-pending/. A running Forge keeps cardsfolder.zip open (Windows cannot replace it), so
 *            the staged files are moved in at the next start (TesterServer calls applyPending first thing).
 *   rollback cancel a staged update, or restore the last backup (also staged, applied at the next start).
 * The files Proliferate repaired itself (0.3.3, OurCards: res/proliferate-cards.json) are never offered, counted, replaced, moved or
 * removed; what is staged and what is live get them back at the start where an earlier card update had replaced them (repair).
 * Manifest: forge-run/res/cardsync.json (upstream commit, files installed with their SHAs, failed cards, files kept
 * because someone changed them by hand). Last check: forge-run/res/cardsync-check.json.
 *
 * CLI (java bridge/Launcher.java update-cards [--check-only | --rollback | --status]); cwd = forge-run.
 * HTTP (AppServer delegates /api/cards/...): GET status, POST check | update | rollback. See docs/APP-API.md.
 */
public final class CardSync {
    static final String REPO = "Card-Forge/forge", BRANCH = "master";
    static String api = "https://api.github.com/repos/" + REPO, raw = "https://raw.githubusercontent.com/" + REPO + "/";   // not final: CardSyncTests' stand-in
    static final String USER_AGENT = "proliferate-card-sync";
    static final int PARALLEL = 8, KEEP_BACKUPS = 5, SAMPLE = 25;
    static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    /** The three kinds of files synced. key = path under res/ (e.g. "cardsfolder/a/abc.txt"), same as upstream. */
    enum Kind {
        CARD("cardsfolder/", "forge-gui/res/cardsfolder/"),
        TOKEN("tokenscripts/", "forge-gui/res/tokenscripts/"),
        EDITION("editions/", "forge-gui/res/editions/");
        final String key, upstream;
        Kind(String key, String upstream) { this.key = key; this.upstream = upstream; }
        String label() { return this == CARD ? "cards" : this == TOKEN ? "tokens" : "editions"; }
    }

    final Path run;   // engine/forge/forge-run (Forge's working folder: res/ is in it)
    final Consumer<String> log;
    private final Net.Client http = Net.client(Duration.ofSeconds(20), true);   // R21 android: Net (was java.net.http)
    // last GitHub API rate-limit headers
    volatile int rateLimit = -1, rateRemaining = -1;
    volatile long rateReset = 0;

    CardSync(Path forgeRun, Consumer<String> log) {
        this.run = forgeRun.toAbsolutePath().normalize();
        this.log = log == null ? s -> { } : log;
    }

    Path res() { return run.resolve("res"); }
    Path cardZip() { return res().resolve("cardsfolder/cardsfolder.zip"); }
    Path tokenZip() { return res().resolve("tokenscripts/cardsfolder.zip"); }
    Path editionDir() { return res().resolve("editions"); }
    Path manifestFile() { return res().resolve("cardsync.json"); }
    Path checkFile() { return res().resolve("cardsync-check.json"); }
    Path pendingDir() { return run.resolve("cardsync-pending"); }
    Path stagingDir() { return run.resolve("cardsync-staging"); }
    Path backupsDir() { return run.resolve("backups"); }

    private volatile OurCards ours;
    /** 0.3.3: the files Proliferate repaired itself. */
    OurCards ours() {
        if (ours == null) {
            ours = OurCards.load(res(), developerFolder());
            if (ours.broken) log.accept("Card updates: " + res().resolve(OurCards.FILE) + " is missing, empty or can't be read. Until an app update brings a new one, card updates change none of the cards that came with the app.");
        }
        return ours;
    }

    /** The project's own forge-run (this file is never shipped): several builds share it, so nothing is repaired there. */
    boolean developerFolder() { return Files.exists(run.resolve("PACKED_FROM.txt")); }

    // ================================================================== local state

    /** One local file: its git blob SHA (and the SHA with CRLF made LF), time, card name. */
    record Local(String key, String sha, String shaLf, long time, String name, boolean manual) { }

    /** Words the engine's scripts use: ability parameter keys, Count$ functions, keyword heads (K: lines). */
    static final class Vocab {
        final Set<String> params = new HashSet<>(), counts = new HashSet<>(), keywords = new HashSet<>();
        int scripts;
    }

    static final Pattern PARAM_KEY = Pattern.compile("(?:^|\\|)\\s*([A-Za-z][A-Za-z0-9]*)\\$");
    static final Pattern COUNT_FN = Pattern.compile("Count\\$([A-Za-z][A-Za-z0-9]*)");
    static final Pattern SVAR_REF = Pattern.compile("(SubAbility|Execute)\\$\\s*([A-Za-z0-9_]+)");
    static final Pattern TOKEN_REF = Pattern.compile("TokenScript\\$\\s*([^|\\n]+)");

    /** Adds the words of one script to vocab (null = just return them). */
    static Vocab words(String text, Vocab into) {
        Vocab v = into == null ? new Vocab() : into;
        v.scripts++;
        for (String raw : text.split("\n")) {
            String line = stripVariant(raw.trim());
            String body = null;
            if (line.startsWith("A:") || line.startsWith("T:") || line.startsWith("S:") || line.startsWith("R:")) body = line.substring(2);
            else if (line.startsWith("SVar:")) {
                int c = line.indexOf(':', 5);
                body = c < 0 ? "" : line.substring(c + 1);
            } else if (line.startsWith("K:")) {
                String k = line.substring(2).trim();
                int c = k.indexOf(':');
                v.keywords.add(c < 0 ? k : k.substring(0, c));
                continue;
            }
            if (body == null) continue;
            Matcher m = PARAM_KEY.matcher(body);
            while (m.find()) v.params.add(m.group(1));
            m = COUNT_FN.matcher(body);
            while (m.find()) v.counts.add(m.group(1));
        }
        return v;
    }

    /** "Variant:F:SVar:X:..." (functional variants) -> "SVar:X:..." */
    static String stripVariant(String line) {
        if (!line.startsWith("Variant:")) return line;
        int c = line.indexOf(':', 8);
        return c < 0 ? line : line.substring(c + 1);
    }

    static String nameOf(String text) {
        for (String line : text.split("\n")) {
            if (line.startsWith("Name:")) return line.substring(5).trim();
        }
        return null;
    }

    /** "princess_irulan_corrino.txt" -> "Princess Irulan Corrino" (for names of files not downloaded yet). */
    static String nameFromFile(String key) {
        String base = key.substring(key.lastIndexOf('/') + 1).replaceFirst("\\.txt$", "");
        if (key.startsWith(Kind.EDITION.key)) return base;
        StringBuilder sb = new StringBuilder();
        for (String w : base.split("_")) {
            if (w.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
        return sb.toString();
    }

    /** The minute most entries were written in (the pack time) + 10 minutes: newer entries were added later by hand. */
    static long addedLaterThreshold(List<Long> times) {
        Map<Long, Integer> byMinute = new HashMap<>();
        for (long t : times) byMinute.merge(t / 60000, 1, Integer::sum);
        long mode = byMinute.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(0L);
        return (mode + 10) * 60000;
    }

    /** Reads a packed zip: key -> Local. vocab (may be null) collects the scripts' words. */
    Map<String, Local> readZip(Path zip, Kind kind, Vocab vocab, Map<String, byte[]> keepBytes) throws IOException {
        Map<String, Local> out = new LinkedHashMap<>();
        if (!Files.isRegularFile(zip)) return out;
        List<Object[]> rows = new ArrayList<>();
        try (ZipFile z = new ZipFile(zip.toFile())) {
            for (ZipEntry e : Collections.list(z.entries())) {
                if (e.isDirectory() || !e.getName().endsWith(".txt")) continue;
                byte[] b;
                try (InputStream in = z.getInputStream(e)) { b = IoCompat.readAll(in); }   // R21 android: IoCompat (Android 8-12)
                String text = new String(b, StandardCharsets.UTF_8);
                if (vocab != null) words(text, vocab);
                if (keepBytes != null) keepBytes.put(kind.key + e.getName(), b);
                rows.add(new Object[] {kind.key + e.getName(), b, e.getTime(), nameOf(text)});
            }
        }
        long later = addedLaterThreshold(rows.stream().map(r -> (Long) r[2]).toList());
        for (Object[] r : rows) {
            byte[] b = (byte[]) r[1];
            String sha = blobSha(b), lf = blobShaLf(b);
            long t = (Long) r[2];
            out.put((String) r[0], new Local((String) r[0], sha, lf, t, (String) r[3], t > later));
        }
        return out;
    }

    Map<String, Local> readEditions() throws IOException {
        Map<String, Local> out = new LinkedHashMap<>();
        if (!Files.isDirectory(editionDir())) return out;
        List<Path> files;
        try (Stream<Path> s = Files.list(editionDir())) {
            files = s.filter(p -> p.getFileName().toString().endsWith(".txt")).sorted().toList();
        }
        List<Long> times = new ArrayList<>();
        for (Path p : files) times.add(Files.getLastModifiedTime(p).toMillis());
        long later = addedLaterThreshold(times);
        for (int i = 0; i < files.size(); i++) {
            byte[] b = Files.readAllBytes(files.get(i));
            String key = Kind.EDITION.key + files.get(i).getFileName();
            out.put(key, new Local(key, blobSha(b), blobShaLf(b), times.get(i), files.get(i).getFileName().toString(), times.get(i) > later));
        }
        return out;
    }

    static String blobSha(byte[] b) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            md.update(("blob " + b.length + "\0").getBytes(StandardCharsets.US_ASCII));
            md.update(b);
            StringBuilder sb = new StringBuilder();
            for (byte x : md.digest()) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** SHA of the content with CRLF line ends made LF (git stores LF; some local copies were checked out with CRLF). */
    static String blobShaLf(byte[] b) {
        boolean cr = false;
        for (byte x : b) if (x == '\r') { cr = true; break; }
        if (!cr) return null;
        return blobSha(new String(b, StandardCharsets.UTF_8).replace("\r\n", "\n").getBytes(StandardCharsets.UTF_8));
    }

    // ================================================================== manifest

    JsonObject readJson(Path f) {
        try {
            if (!Files.isRegularFile(f)) return null;
            JsonElement e = JsonParser.parseString(Files.readString(f));
            return e.isJsonObject() ? e.getAsJsonObject() : null;
        } catch (Exception e) {
            return null;
        }
    }

    JsonObject manifest() {
        JsonObject m = readJson(manifestFile());
        return m == null ? new JsonObject() : m;
    }

    static JsonObject obj(JsonObject o, String name) {
        return o != null && o.has(name) && o.get(name).isJsonObject() ? o.getAsJsonObject(name) : new JsonObject();
    }

    static String str(JsonObject o, String name) {
        return o != null && o.has(name) && o.get(name).isJsonPrimitive() ? o.get(name).getAsString() : null;
    }

    // ================================================================== GitHub

    static final class RateLimitException extends IOException {
        RateLimitException(String m) { super(m); }
    }

    private Net.Response api(String url) throws IOException, InterruptedException {
        Net.Request req = Net.Request.get(url).timeout(Duration.ofSeconds(180))
                .header("User-Agent", USER_AGENT).header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28");
        Net.Response r = http.send(req);
        r.header("x-ratelimit-limit").ifPresent(v -> rateLimit = Integer.parseInt(v));
        r.header("x-ratelimit-remaining").ifPresent(v -> rateRemaining = Integer.parseInt(v));
        r.header("x-ratelimit-reset").ifPresent(v -> rateReset = Long.parseLong(v));
        if (r.statusCode() == 200) return r;
        String body;
        try (InputStream in = r.body()) { body = new String(IoCompat.readAll(in), StandardCharsets.UTF_8); }   // R21 android: IoCompat (Android 8-12)
        if ((r.statusCode() == 403 || r.statusCode() == 429) && (rateRemaining == 0 || body.contains("rate limit"))) {
            throw new RateLimitException("GitHub's limit for this computer is used up (" + (rateLimit > 0 ? rateLimit : 60)
                    + " requests per hour without signing in). Try again after " + resetTime() + ".");
        }
        throw new IOException("GitHub answered " + r.statusCode() + " for " + url + ": " + body.substring(0, Math.min(200, body.length())));
    }

    String resetTime() {
        if (rateReset <= 0) return "an hour";
        return LocalDateTime.ofInstant(Instant.ofEpochSecond(rateReset), ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"));
    }

    JsonObject rateJson() {
        JsonObject o = new JsonObject();
        o.addProperty("limit", rateLimit);
        o.addProperty("remaining", rateRemaining);
        if (rateReset > 0) o.addProperty("resetsAt", Instant.ofEpochSecond(rateReset).toString());
        return o;
    }

    record Upstream(String commit, String date, Map<String, String> files) { }   // files: key -> blob sha

    /** The master commit and every card/token/edition file in its tree (2 API calls). */
    Upstream upstream() throws IOException, InterruptedException {
        String commit, date;
        try (InputStream in = api(api + "/commits/" + BRANCH).body()) {
            JsonObject c = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            commit = c.get("sha").getAsString();
            date = c.getAsJsonObject("commit").getAsJsonObject("committer").get("date").getAsString();
        }
        Map<String, String> files = new TreeMap<>();
        boolean truncated = false;
        try (JsonReader r = new JsonReader(new InputStreamReader(api(api + "/git/trees/" + commit + "?recursive=1").body(), StandardCharsets.UTF_8))) {
            r.beginObject();
            while (r.hasNext()) {
                String n = r.nextName();
                if (n.equals("truncated")) truncated = r.nextBoolean();
                else if (n.equals("tree")) {
                    r.beginArray();
                    while (r.hasNext()) {
                        String path = null, type = null, sha = null;
                        r.beginObject();
                        while (r.hasNext()) {
                            switch (r.nextName()) {
                                case "path" -> path = r.nextString();
                                case "type" -> type = r.nextString();
                                case "sha" -> sha = r.nextString();
                                default -> r.skipValue();
                            }
                        }
                        r.endObject();
                        if (!"blob".equals(type) || path == null || !path.endsWith(".txt")) continue;
                        // never let a repository path act as a Windows path (backslash, drive colon) or climb out (..)
                        if (path.contains("\\") || path.contains(":") || path.contains("/../") || path.contains("/./")) continue;
                        for (Kind k : Kind.values()) {
                            if (!path.startsWith(k.upstream)) continue;
                            String rel = path.substring(k.upstream.length());
                            if (k == Kind.EDITION && rel.contains("/")) continue;   // only the edition files themselves
                            files.put(k.key + rel, sha);
                        }
                    }
                    r.endArray();
                } else r.skipValue();
            }
            r.endObject();
        }
        if (truncated) throw new IOException("GitHub sent a shortened (truncated) file list; try again later.");
        return new Upstream(commit, date, files);
    }

    static String upstreamPath(String key) {
        for (Kind k : Kind.values()) if (key.startsWith(k.key)) return k.upstream + key.substring(k.key.length());
        throw new IllegalArgumentException(key);
    }

    static Kind kindOf(String key) {
        for (Kind k : Kind.values()) if (key.startsWith(k.key)) return k;
        throw new IllegalArgumentException(key);
    }

    static String encodePath(String path) {
        StringBuilder sb = new StringBuilder();
        for (String seg : path.split("/")) {
            if (sb.length() > 0) sb.append('/');
            sb.append(URLEncoder.encode(seg, StandardCharsets.UTF_8).replace("+", "%20"));
        }
        return sb.toString();
    }

    /** When upstream last changed a file (one API call), or null if unknown. */
    Instant lastUpstreamChange(String key, String commit) {
        try (InputStream in = api(api + "/commits?per_page=1&sha=" + commit + "&path=" + encodePath(upstreamPath(key))).body()) {
            JsonArray a = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonArray();
            if (a.isEmpty()) return null;
            return Instant.parse(a.get(0).getAsJsonObject().getAsJsonObject("commit").getAsJsonObject("committer").get("date").getAsString());
        } catch (Exception e) {
            log.accept("  could not get the history of " + key + ": " + e.getMessage());
            return null;
        }
    }

    // ================================================================== check

    /** What a check found. Lists hold keys. */
    static final class Plan {
        Upstream up;
        final Map<Kind, List<String>> added = new LinkedHashMap<>(), changed = new LinkedHashMap<>(),
                onlyLocal = new LinkedHashMap<>();
        final Map<String, String> moves = new LinkedHashMap<>();         // upstream key -> local key it replaces
        final Map<String, String> keptManual = new LinkedHashMap<>();    // key -> why
        final Map<String, String> updatedManual = new LinkedHashMap<>(); // key -> why
        Map<String, Local> cards, tokens, editions;
        Vocab vocab;
        Map<String, byte[]> cardBytes;
        OurCards ours;
        int same;

        Plan() {
            for (Kind k : Kind.values()) {
                added.put(k, new ArrayList<>());
                changed.put(k, new ArrayList<>());
                onlyLocal.put(k, new ArrayList<>());
            }
        }

        Map<String, Local> local(Kind k) { return k == Kind.CARD ? cards : k == Kind.TOKEN ? tokens : editions; }
        int count(Map<Kind, List<String>> m) { return m.values().stream().mapToInt(List::size).sum(); }
    }

    /** Compares upstream with the local files (no downloads). forUpdate = also keep card bytes + vocabulary. */
    Plan check(boolean forUpdate, Progress p) throws IOException, InterruptedException {
        Plan plan = new Plan();
        p.phase("Asking GitHub for the latest card list", 0, 0);
        plan.up = upstream();
        log.accept("Upstream " + REPO + "@" + plan.up.commit.substring(0, 10) + " (" + plan.up.date + "): " + plan.up.files.size()
                + " files. GitHub API calls left this hour: " + rateRemaining + "/" + rateLimit);
        p.phase("Reading the installed cards", 0, 0);
        plan.vocab = forUpdate ? new Vocab() : null;
        plan.cardBytes = forUpdate ? new HashMap<>() : null;
        plan.cards = readZip(cardZip(), Kind.CARD, plan.vocab, plan.cardBytes);
        plan.tokens = readZip(tokenZip(), Kind.TOKEN, null, null);
        plan.editions = readEditions();
        JsonObject files = obj(manifest(), "files");
        JsonObject cache = obj(readJson(checkFile()), "upstreamDates");   // key@sha -> date (saves API calls)
        Map<String, Local> manualToDate = new LinkedHashMap<>();
        OurCards ours = plan.ours = ours().forCheck(plan, files);
        List<String> forgeChanged = new ArrayList<>();   // ours, and Forge has a version we don't know

        for (Kind k : Kind.values()) {
            Map<String, Local> local = plan.local(k);
            for (Map.Entry<String, String> e : plan.up.files.entrySet()) {
                if (!e.getKey().startsWith(k.key)) continue;
                String key = e.getKey(), sha = e.getValue();
                if (ours.owns(key)) {   // 0.3.3: Proliferate's own repair: not offered, not counted
                    OurCards.Entry o = ours.files.get(key);
                    if (o != null && !o.sha().equals(sha) && !o.before().contains(sha)) {
                        forgeChanged.add(k == Kind.CARD && nameOf(o.text()) != null ? nameOf(o.text()) : nameFromFile(key));
                    }
                    continue;
                }
                Local l = local.get(key);
                if (l == null) {
                    if (k == Kind.CARD && ours.wasOurs(sha)) continue;   // 0.3.3: one of ours under another file name: it could never be installed (ownsName in update)
                    plan.added.get(k).add(key);
                } else if (sha.equals(l.sha) || sha.equals(l.shaLf)) {
                    plan.same++;
                } else {
                    JsonObject rec = obj(files, key);
                    String recSha = str(rec, "sha"), recUp = str(rec, "upstream");
                    if (recSha != null && recSha.equals(l.sha)) {
                        plan.changed.get(k).add(key);                  // we installed it; upstream changed it since
                    } else if (recSha != null) {                       // we installed it, then someone edited it
                        if (!sha.equals(recUp)) {
                            plan.changed.get(k).add(key);
                            plan.updatedManual.put(key, "changed by hand after a card update, and changed upstream since");
                        } else plan.keptManual.put(key, "changed by hand after a card update; upstream has not changed it since");
                    } else if (l.manual) {
                        manualToDate.put(key, l);
                    } else {
                        plan.changed.get(k).add(key);
                    }
                }
            }
            for (String key : local.keySet()) if (!plan.up.files.containsKey(key) && !ours.owns(key)) plan.onlyLocal.get(k).add(key);
            // moves (e.g. "Migrate upcoming": upcoming/x.txt -> x/x.txt): a new upstream file with the same file name
            // as a local file upstream no longer has replaces it
            Map<String, String> orphanByBase = new HashMap<>();
            for (String key : plan.onlyLocal.get(k)) orphanByBase.put(key.substring(key.lastIndexOf('/') + 1), key);
            for (String key : plan.added.get(k)) {
                String old = orphanByBase.get(key.substring(key.lastIndexOf('/') + 1));
                if (old == null) continue;
                plan.moves.put(key, old);
                if (local.get(old).manual) manualToDate.put(key, local.get(old));
            }
        }
        if (!forgeChanged.isEmpty()) log.accept("Forge has another version of " + forgeChanged.size() + " cards Proliferate repaired itself; ours stay: "
                + String.join(", ", forgeChanged));
        // hand-installed files: replaced only if upstream changed them after they were installed
        int i = 0;
        for (Map.Entry<String, Local> e : manualToDate.entrySet()) {
            String key = e.getKey();
            Local l = e.getValue();
            Kind k = kindOf(key);
            p.phase("Checking cards you installed by hand", ++i, manualToDate.size());
            String cacheKey = key + "@" + plan.up.files.get(key);
            Instant changedUp = null;
            if (cache.has(cacheKey)) changedUp = Instant.parse(cache.get(cacheKey).getAsString());
            else if (rateRemaining < 0 || rateRemaining > 3) {
                changedUp = lastUpstreamChange(key, plan.up.commit);
                if (changedUp != null) cache.addProperty(cacheKey, changedUp.toString());
            }
            boolean moved = plan.moves.containsKey(key);
            String when = Instant.ofEpochMilli(l.time).toString();
            if (changedUp != null && changedUp.toEpochMilli() > l.time) {
                if (!moved) plan.changed.get(k).add(key);
                plan.updatedManual.put(moved ? plan.moves.get(key) : key, "installed by hand " + when + "; upstream changed it " + changedUp);
            } else {
                if (moved) {
                    plan.added.get(k).remove(key);
                    plan.keptManual.put(plan.moves.remove(key), "installed by hand " + when + "; upstream moved it to " + key + " without a newer version");
                } else {
                    plan.keptManual.put(key, changedUp == null ? "installed by hand " + when + "; upstream history unavailable (kept yours)"
                            : "installed by hand " + when + "; upstream last changed it " + changedUp);
                }
            }
        }
        saveCheck(plan, cache);
        return plan;
    }

    JsonObject summary(Plan plan) {
        JsonObject o = new JsonObject();
        o.addProperty("upstreamCommit", plan.up.commit);
        o.addProperty("upstreamDate", plan.up.date);
        o.addProperty("checkedAt", Instant.now().toString());
        JsonObject counts = new JsonObject();
        for (Kind k : Kind.values()) {
            JsonObject c = new JsonObject();
            c.addProperty("new", plan.added.get(k).size());
            c.addProperty("changed", plan.changed.get(k).size());
            c.addProperty("removedUpstream", plan.onlyLocal.get(k).size());
            counts.add(k.label(), c);
        }
        o.add("counts", counts);
        o.addProperty("new", plan.count(plan.added));
        o.addProperty("changed", plan.count(plan.changed));
        o.addProperty("removedUpstream", plan.count(plan.onlyLocal));
        o.addProperty("moved", plan.moves.size());
        o.addProperty("unchanged", plan.same);
        o.addProperty("upToDate", plan.count(plan.added) + plan.count(plan.changed) == 0);
        o.add("sampleNew", names(plan.added.get(Kind.CARD), plan));
        o.add("sampleChanged", names(plan.changed.get(Kind.CARD), plan));
        o.add("newEditions", names(plan.added.get(Kind.EDITION), plan));
        o.add("keptManual", reasons(plan.keptManual, plan));
        o.add("updatedManual", reasons(plan.updatedManual, plan));
        o.add("rateLimit", rateJson());
        return o;
    }

    JsonArray names(List<String> keys, Plan plan) {
        JsonArray a = new JsonArray();
        for (String key : keys.subList(0, Math.min(SAMPLE, keys.size()))) a.add(displayName(key, plan));
        return a;
    }

    JsonArray reasons(Map<String, String> m, Plan plan) {
        JsonArray a = new JsonArray();
        for (Map.Entry<String, String> e : m.entrySet()) {
            JsonObject o = new JsonObject();
            o.addProperty("name", displayName(e.getKey(), plan));
            o.addProperty("file", e.getKey());
            o.addProperty("why", e.getValue());
            a.add(o);
        }
        return a;
    }

    String displayName(String key, Plan plan) {
        Local l = plan == null ? null : plan.local(kindOf(key)).get(key);
        return l != null && l.name != null && kindOf(key) != Kind.EDITION ? l.name : nameFromFile(key);
    }

    void saveCheck(Plan plan, JsonObject dateCache) {
        try {
            JsonObject o = summary(plan);
            o.add("upstreamDates", dateCache);
            Files.writeString(checkFile(), GSON.toJson(o));
        } catch (IOException e) {
            log.accept("could not save " + checkFile() + ": " + e);
        }
    }

    // ================================================================== download + validate

    /** Downloads the files into staging (8 at a time, SHA verified). Returns key -> bytes; failures in errors. */
    Map<String, byte[]> download(Plan plan, List<String> keys, Map<String, String> errors, Progress p) throws Exception {
        Path staging = stagingDir();
        deleteTree(staging);
        Files.createDirectories(staging);
        Map<String, byte[]> got = Collections.synchronizedMap(new LinkedHashMap<>());
        AtomicInteger done = new AtomicInteger();
        p.phase("Downloading card scripts", 0, keys.size());
        ExecutorService pool = Executors.newFixedThreadPool(PARALLEL, r -> {
            Thread t = new Thread(r, "card-sync-download");
            t.setDaemon(true);
            return t;
        });
        try {
            List<Future<?>> fs = new ArrayList<>();
            for (String key : keys) {
                fs.add(pool.submit(() -> {
                    String want = plan.up.files.get(key);
                    String url = raw + plan.up.commit + "/" + encodePath(upstreamPath(key));
                    String err = null;
                    for (int attempt = 0; attempt < 4; attempt++) {
                        try {
                            Net.Response r = http.send(Net.Request.get(url).timeout(Duration.ofSeconds(60)).header("User-Agent", USER_AGENT));
                            byte[] rb = r.bytes();   // R21 android: read whole, as ofByteArray did
                            if (r.statusCode() == 200) {
                                byte[] b = rb;
                                if (blobSha(b).equals(want)) {
                                    Path f = staging.resolve(key).normalize();
                                    if (f.startsWith(staging)) {
                                        Files.createDirectories(f.getParent());
                                        Files.write(f, b);
                                    }
                                    got.put(key, b);
                                    err = null;
                                    break;
                                }
                                err = "downloaded file does not match its git SHA";
                            } else if (r.statusCode() == 404) {
                                err = "not found on raw.githubusercontent.com";
                                break;
                            } else {
                                err = "HTTP " + r.statusCode();
                                long wait = r.header("retry-after").map(Long::parseLong).orElse(2L << attempt);
                                Thread.sleep(Math.min(60, wait) * 1000);
                                continue;
                            }
                        } catch (IOException e) {
                            err = e.toString();
                        }
                        Thread.sleep(1000L << attempt);
                    }
                    if (err != null) errors.put(key, "download failed: " + err);
                    p.step(done.incrementAndGet());
                    return null;
                }));
            }
            for (Future<?> f : fs) f.get();
        } finally {
            pool.shutdownNow();
        }
        return got;
    }

    /** A validation problem: newerEngine = the script uses something this engine does not have. */
    record Problem(String error, boolean newerEngine) { }

    /** Validates one card or token script against this engine; null = fine. Needs Forge loaded (LiveGame.initForge). */
    static Problem validate(String text, String fileName, Vocab vocab, Set<String> tokenNames, boolean token) {
        return validate(text, fileName, vocab, tokenNames, token, null);
    }

    /** oldText = the installed version of the same file (null = new): problems it already has are not held against the update. */
    static Problem validate(String text, String fileName, Vocab vocab, Set<String> tokenNames, boolean token, String oldText) {
        String name = nameOf(text);
        if ((name == null || name.isBlank()) && !text.contains("CopyFaceFrom:")) return new Problem("no Name: line (not a Forge card script)", false);
        // 1) words this engine's scripts never use: a newer engine feature
        if (vocab != null) {
            Vocab w = words(text, null);
            List<String> unknown = new ArrayList<>();
            for (String s : w.params) if (!vocab.params.contains(s)) unknown.add(s + "$");
            for (String s : w.counts) if (!vocab.counts.contains(s)) unknown.add("Count$" + s);
            for (String s : w.keywords) {
                if (vocab.keywords.contains(s)) continue;
                try {
                    if (Keyword.getInstance(s).getKeyword() != Keyword.UNDEFINED) continue;
                } catch (Exception e) {
                    // fall through: unknown
                }
                unknown.add("keyword " + s);
            }
            if (!unknown.isEmpty()) {
                Collections.sort(unknown);
                return new Problem("uses " + String.join(", ", unknown) + ", which this engine does not know", true);
            }
        }
        // 2) token scripts it creates must exist
        if (tokenNames != null) {
            Matcher m = TOKEN_REF.matcher(text);
            while (m.find()) {
                for (String t : m.group(1).split(",")) {
                    t = t.trim();
                    if (t.matches("[a-z0-9_]+") && !tokenNames.contains(t)) return new Problem("needs the token script " + t + ", which is not available", true);
                }
            }
        }
        // 3) sub-abilities and trigger effects must point at an SVar of the script
        Set<String> svars = new HashSet<>();
        for (String line : text.split("\n")) {
            String l = stripVariant(line.trim());
            if (l.startsWith("SVar:") && l.indexOf(':', 5) > 5) svars.add(l.substring(5, l.indexOf(':', 5)));
        }
        Matcher ref = SVAR_REF.matcher(text);
        while (ref.find()) {
            if (svars.contains(ref.group(2))) continue;
            if (oldText != null && !oldText.contains("SVar:" + ref.group(2) + ":")) continue;   // the installed version has the same gap
            return new Problem("script error: " + ref.group(1) + "$ " + ref.group(2) + " has no SVar:" + ref.group(2) + " line", false);
        }
        // 4) Forge's own reader, then a real Card with every ability, trigger and sub-ability built
        try {
            List<String> lines = FileUtil.readAllLines(new StringReader(text), true);
            CardRules rules = new CardRules.Reader().readCard(lines, fileName.replaceFirst("\\.txt$", ""));
            if (text.contains("CopyFaceFrom:")) return null;   // faces copied from other cards: resolved by the card database
            if (rules.getName() == null || rules.getName().isBlank()) return new Problem("Forge read no card name", false);
            PaperCard pc = new PaperCard(rules, CardEdition.UNKNOWN_CODE, token ? CardRarity.Token : CardRarity.Unknown);
            // a positive id: Forge builds abilities only for real cards (negative ids are view-only copies)
            Card c;
            try {
                c = CardFactory.getCard(pc, null, 1, null);
            } catch (NullPointerException e) {
                if (String.valueOf(e.getMessage()).contains("\"game\" is null")) return null;   // needs a game to build; parsed fine
                throw e;
            }
            for (CardStateName sn : c.getStates()) {
                CardState st = c.getState(sn);
                for (Trigger t : st.getTriggers()) outOfGame(() -> t.ensureAbility(st));
                for (Map.Entry<String, String> sv : new ArrayList<>(st.getSVars().entrySet())) {
                    String v = sv.getValue().trim();
                    if (v.startsWith("DB$") || v.startsWith("AB$") || v.startsWith("SP$")) outOfGame(() -> AbilityFactory.getAbility(st, sv.getKey(), st));
                }
            }
        } catch (Throwable e) {
            String msg = rootMessage(e);
            boolean newer = msg.contains("not found in") || msg.contains("No element named") || msg.contains("No enum constant")
                    || msg.contains("Unknown") || msg.contains("unknown");
            return new Problem((newer ? "this engine does not support it: " : "script error: ") + msg, newer);
        }
        return null;
    }

    /** Runs a lazy part of a card (normally built inside a game); an error that only means "no game here" is fine. */
    static void outOfGame(Runnable r) {
        try {
            r.run();
        } catch (NullPointerException e) {
            if (String.valueOf(e.getMessage()).contains("\"game\" is null")) return;
            throw e;
        }
    }

    static String rootMessage(Throwable e) {
        StringBuilder sb = new StringBuilder();
        Set<Throwable> seen = new HashSet<>();
        for (Throwable t = e; t != null && seen.add(t); t = t.getCause()) {
            String m = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
            if (sb.indexOf(m) >= 0) continue;
            if (sb.length() > 0) sb.append(" <- ");
            sb.append(m);
        }
        String s = sb.toString().replaceAll("\\s+", " ");
        return s.length() > 300 ? s.substring(0, 300) + "..." : s;
    }

    /** Lets the edition reader read one file (CardEdition.Reader.read is protected). */
    static final class EditionCheck extends CardEdition.Reader {
        EditionCheck(java.io.File dir) { super(dir); }
        CardEdition readOne(java.io.File f) { return read(f); }
    }

    static Problem validateEdition(Path file) {
        try {
            CardEdition e = new EditionCheck(file.getParent().toFile()).readOne(file.toFile());
            if (e == null || e.getCode() == null || e.getCode().isBlank()) return new Problem("Forge read no set code", false);
            return null;
        } catch (Throwable e) {
            return new Problem("Forge's edition reader failed: " + rootMessage(e), true);
        }
    }

    // ================================================================== update

    /** Check, download, validate, back up, stage. Returns the result (also saved in the manifest). */
    synchronized JsonObject update(Progress p) throws Exception {
        if (Files.exists(pendingDir().resolve("apply.json"))) {
            throw new IllegalStateException("An earlier card update is waiting for a restart. Restart the app first (or Undo it).");
        }
        if (!LiveGame.forgeReady()) {
            p.phase("Waiting for the card database to load", 0, 0);
            LiveGame.initForge();
        }
        Plan plan = check(true, p);
        List<String> want = new ArrayList<>();
        for (Kind k : Kind.values()) {
            want.addAll(plan.added.get(k));
            want.addAll(plan.changed.get(k));
        }
        JsonObject result = summary(plan);
        if (want.isEmpty()) {
            result.addProperty("ok", true);
            result.addProperty("message", "Your cards are up to date.");
            result.add("installed", counts(0, 0, 0));
            result.add("failed", new JsonArray());
            result.addProperty("pendingRestart", false);
            return result;
        }
        Map<String, String> errors = new TreeMap<>();
        Map<String, byte[]> got = download(plan, want, errors, p);
        if (got.isEmpty() && !errors.isEmpty() && errors.size() == want.size()) {
            throw new IOException("Every download failed (first: " + errors.values().iterator().next() + ")");
        }

        // validate: tokens first (cards may need new tokens), then editions, then cards
        Set<String> tokenNames = new HashSet<>();
        for (String key : plan.tokens.keySet()) tokenNames.add(base(key));
        Map<String, Problem> problems = new TreeMap<>();
        List<String> keys = new ArrayList<>(got.keySet());
        keys.sort(Comparator.comparing((String key) -> kindOf(key) == Kind.TOKEN ? 0 : kindOf(key) == Kind.EDITION ? 1 : 2).thenComparing(key -> key));
        int n = 0;
        for (String key : keys) {
            p.phase("Checking the new scripts against this engine", ++n, keys.size());
            Kind k = kindOf(key);
            String text = new String(got.get(key), StandardCharsets.UTF_8);
            Problem pr;
            if (k == Kind.EDITION) pr = validateEdition(stagingDir().resolve(key));
            else {
                byte[] old = k == Kind.CARD ? plan.cardBytes.get(key) : null;
                pr = validate(text, base(key) + ".txt", plan.vocab, k == Kind.CARD ? tokenNames : null, k == Kind.TOKEN,
                        old == null ? null : new String(old, StandardCharsets.UTF_8));
            }
            // 0.3.3: Forge gave one of our cards another file name: a second copy could win over ours
            if (k == Kind.CARD && plan.ours.ownsName(nameOf(text))) pr = new Problem("Proliferate has its own repaired version of this card; it stays", false);
            if (pr != null) problems.put(key, pr);
            else if (k == Kind.TOKEN) tokenNames.add(base(key));
        }
        for (Map.Entry<String, String> e : errors.entrySet()) problems.put(e.getKey(), new Problem(e.getValue(), false));

        // what goes in
        Map<String, byte[]> put = new LinkedHashMap<>();
        for (String key : keys) if (!problems.containsKey(key)) put.put(key, got.get(key));
        Set<String> remove = new HashSet<>();
        for (Map.Entry<String, String> mv : plan.moves.entrySet()) if (put.containsKey(mv.getKey())) remove.add(mv.getValue());
        // a card now installed under a new file name: drop a stale local copy with the same Name (not upstream any more)
        Map<String, String> installedNames = new HashMap<>();
        for (String key : put.keySet()) {
            if (kindOf(key) != Kind.CARD) continue;
            String nm = nameOf(new String(put.get(key), StandardCharsets.UTF_8));
            if (nm != null) installedNames.put(nm.toLowerCase(Locale.ROOT), key);
        }
        for (String key : plan.onlyLocal.get(Kind.CARD)) {
            Local l = plan.cards.get(key);
            if (l.name == null || remove.contains(key) || !installedNames.containsKey(l.name.toLowerCase(Locale.ROOT))) continue;
            String newKey = installedNames.get(l.name.toLowerCase(Locale.ROOT));
            if (l.manual) {
                Instant changedUp = lastUpstreamChange(newKey, plan.up.commit);
                if (changedUp == null || changedUp.toEpochMilli() <= l.time) {   // keep the hand-made copy
                    put.remove(newKey);
                    plan.keptManual.put(key, "installed by hand; upstream's " + newKey + " is not newer");
                    continue;
                }
                plan.updatedManual.put(key, "installed by hand; upstream's " + newKey + " is newer");
            }
            remove.add(key);
        }

        p.phase("Backing up and installing", 0, 0);
        int cards = 0, tokens = 0, editions = 0;
        for (String key : put.keySet()) {
            switch (kindOf(key)) {
                case CARD -> cards++;
                case TOKEN -> tokens++;
                default -> editions++;
            }
        }
        JsonArray failed = new JsonArray();
        int newer = 0;
        for (Map.Entry<String, Problem> e : problems.entrySet()) {
            JsonObject f = new JsonObject();
            String key = e.getKey();
            String nm = got.containsKey(key) && kindOf(key) != Kind.EDITION ? nameOf(new String(got.get(key), StandardCharsets.UTF_8)) : null;
            f.addProperty("name", nm != null ? nm : displayName(key, plan));
            f.addProperty("file", key);
            f.addProperty("error", e.getValue().error);
            f.addProperty("newerEngine", e.getValue().newerEngine);
            f.addProperty("isNew", plan.added.get(kindOf(key)).contains(key));
            if (e.getValue().newerEngine) newer++;
            failed.add(f);
        }

        boolean any = !put.isEmpty() || !remove.isEmpty();
        String backup = null;
        if (any) {
            try {
                backup = stage(plan, put, remove, result, failed);
            } catch (IOException e) {
                pruneBackups();   // its copy of the card file is no backup (no backup.json yet) and only takes room
                throw e;
            }
        } else {   // 0.3.3: remember what this engine can't use, or the notice offers it again every day
            JsonObject m = manifest(), last = obj(m, "lastUpdate");
            last.add("failed", failed);
            m.add("lastUpdate", last);
            writeWhole(manifestFile(), GSON.toJson(m));
            if (!errors.isEmpty()) throw new IOException(errors.size() + (errors.size() == 1 ? " file could" : " files could") + " not be downloaded (first: "
                    + errors.values().iterator().next() + "). Nothing was installed; try again later.");
        }
        log.accept("Installed " + cards + " card, " + tokens + " token and " + editions + " edition files; "
                + problems.size() + " not installed (" + newer + " need a newer engine); removed " + remove.size() + " moved/duplicate files.");
        result.addProperty("ok", true);
        result.add("installed", counts(cards, tokens, editions));
        result.addProperty("removed", remove.size());
        result.add("failed", failed);
        result.addProperty("failedCount", problems.size());
        result.addProperty("needsNewerEngine", newer);
        result.add("keptManual", reasons(plan.keptManual, plan));
        result.add("updatedManual", reasons(plan.updatedManual, plan));
        if (backup != null) result.addProperty("backup", backup);
        // Forge (loaded for the validation) keeps cardsfolder.zip open, so the staged files go in at the next start
        result.addProperty("pendingRestart", any);
        result.addProperty("message", !any ? "Nothing could be installed." : "Installed. Restart the app to use the new cards.");
        deleteTree(stagingDir());
        return result;
    }

    static String base(String key) {
        return key.substring(key.lastIndexOf('/') + 1).replaceFirst("\\.txt$", "");
    }

    static JsonObject counts(int cards, int tokens, int editions) {
        JsonObject o = new JsonObject();
        o.addProperty("cards", cards);
        o.addProperty("tokens", tokens);
        o.addProperty("editions", editions);
        return o;
    }

    /** Backs up the live files and writes the new ones into cardsync-pending/ (applied at the next start). */
    String stage(Plan plan, Map<String, byte[]> put, Set<String> remove, JsonObject result, JsonArray failed) throws IOException {
        boolean cardsChange = false, tokensChange = false;
        List<String> editionFiles = new ArrayList<>();
        for (String key : put.keySet()) {
            Kind k = kindOf(key);
            if (k == Kind.CARD) cardsChange = true;
            else if (k == Kind.TOKEN) tokensChange = true;
            else editionFiles.add(key.substring(Kind.EDITION.key.length()));
        }
        for (String key : remove) {
            if (kindOf(key) == Kind.CARD) cardsChange = true;
            else if (kindOf(key) == Kind.TOKEN) tokensChange = true;
        }
        pruneBackups();   // first: what failed updates left takes no room from this one
        // 1) backup of what is live now
        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        Path bdir = backupsDir().resolve("cards-" + stamp);
        Files.createDirectories(bdir);
        JsonObject binfo = new JsonObject();
        binfo.addProperty("createdAt", Instant.now().toString());
        binfo.addProperty("beforeUpdateTo", plan.up.commit);
        if (cardsChange) Files.copy(cardZip(), bdir.resolve("cardsfolder.zip"), StandardCopyOption.REPLACE_EXISTING);
        if (tokensChange) Files.copy(tokenZip(), bdir.resolve("tokenscripts.zip"), StandardCopyOption.REPLACE_EXISTING);
        binfo.addProperty("cardsZip", cardsChange);
        binfo.addProperty("tokensZip", tokensChange);
        JsonArray replaced = new JsonArray(), addedEd = new JsonArray();
        for (String f : editionFiles) {
            Path live = editionDir().resolve(f);
            if (Files.exists(live)) {
                Files.createDirectories(bdir.resolve("editions"));
                Files.copy(live, bdir.resolve("editions").resolve(f), StandardCopyOption.REPLACE_EXISTING);
                replaced.add(f);
            } else addedEd.add(f);
        }
        binfo.add("replacedEditions", replaced);
        binfo.add("addedEditions", addedEd);
        JsonObject oldManifest = readJson(manifestFile());
        if (oldManifest != null) binfo.add("manifest", oldManifest);
        binfo.addProperty("app", Release.current());   // 0.3.3: latestBackup
        log.accept("Backed up the current files to " + run.relativize(bdir));

        // 2) the new files, staged (0.3.3: whatever the check said, none of ours is among them)
        put.keySet().removeIf(plan.ours::owns);
        remove.removeIf(plan.ours::owns);
        Path pend = pendingDir();
        deleteTree(pend);
        Files.createDirectories(pend);
        JsonObject apply = new JsonObject();
        apply.addProperty("kind", "update");
        apply.addProperty("backup", bdir.getFileName().toString());
        apply.addProperty("upstreamCommit", plan.up.commit);
        if (ours().broken || !ours().files.isEmpty()) apply.addProperty("keepsOurs", true);   // made without touching any file that may be ours
        if (cardsChange) {
            writeZip(cardZip(), Kind.CARD, put, remove, pend.resolve("cardsfolder.zip"));
            apply.addProperty("cardsZip", true);
        }
        if (tokensChange) {
            writeZip(tokenZip(), Kind.TOKEN, put, remove, pend.resolve("tokenscripts.zip"));
            apply.addProperty("tokensZip", true);
        }
        JsonArray eds = new JsonArray();
        for (String f : editionFiles) {
            Files.createDirectories(pend.resolve("editions"));
            Files.write(pend.resolve("editions").resolve(f), put.get(Kind.EDITION.key + f));
            eds.add(f);
        }
        apply.add("editions", eds);
        apply.add("deleteEditions", new JsonArray());

        // 3) the new manifest
        JsonObject m = oldManifest == null ? new JsonObject() : oldManifest.deepCopy();
        m.addProperty("version", 1);
        m.addProperty("upstreamRepo", REPO);
        m.addProperty("upstreamCommit", plan.up.commit);
        m.addProperty("upstreamCommitDate", plan.up.date);
        m.addProperty("installedAt", Instant.now().toString());
        m.addProperty("backup", "backups/" + bdir.getFileName());
        JsonObject files = obj(m, "files");
        for (Map.Entry<String, byte[]> e : put.entrySet()) {
            JsonObject rec = new JsonObject();
            rec.addProperty("sha", blobSha(e.getValue()));
            rec.addProperty("upstream", plan.up.files.get(e.getKey()));
            rec.addProperty("commit", plan.up.commit);
            files.add(e.getKey(), rec);
        }
        for (String key : remove) files.remove(key);
        m.add("files", files);
        JsonObject manual = new JsonObject();
        for (Map.Entry<String, String> e : plan.keptManual.entrySet()) {
            Local l = plan.local(kindOf(e.getKey())).get(e.getKey());
            JsonObject rec = new JsonObject();
            if (l != null) {
                rec.addProperty("sha", l.sha);
                rec.addProperty("time", Instant.ofEpochMilli(l.time).toString());
            }
            rec.addProperty("why", e.getValue());
            manual.add(e.getKey(), rec);
        }
        m.add("keptManual", manual);
        JsonObject last = new JsonObject();
        last.addProperty("at", Instant.now().toString());
        last.addProperty("upstreamCommit", plan.up.commit);
        int c = 0, t = 0, ed = 0;
        JsonArray names = new JsonArray();
        for (String key : put.keySet()) {
            Kind k = kindOf(key);
            if (k == Kind.CARD) {
                c++;
                if (names.size() < 300) {
                    String nm = nameOf(new String(put.get(key), StandardCharsets.UTF_8));
                    names.add(nm == null ? nameFromFile(key) : nm);
                }
            } else if (k == Kind.TOKEN) t++;
            else ed++;
        }
        last.add("installed", counts(c, t, ed));
        JsonArray newCards = new JsonArray();
        for (String key : plan.added.get(Kind.CARD)) {
            if (!put.containsKey(key)) continue;
            String nm = nameOf(new String(put.get(key), StandardCharsets.UTF_8));
            newCards.add(nm == null ? nameFromFile(key) : nm);
        }
        last.add("newCards", newCards);
        last.add("installedCards", names);
        JsonArray rem = new JsonArray();
        remove.forEach(rem::add);
        last.add("removed", rem);
        last.add("failed", failed);
        m.add("lastUpdate", last);
        writeWhole(pend.resolve("cardsync.json"), GSON.toJson(m));
        apply.addProperty("manifest", true);
        repairStaged();   // the staged zip is the whole local one plus Forge's files: one of ours already lost there goes back too
        apply.addProperty("app", Release.current());   // 0.3.3: which version staged it (AppUpdate.dropOldCardState)
        try {
            Files.writeString(bdir.resolve("backup.json"), GSON.toJson(binfo));   // not earlier: an update that fails half way must not leave an Undo that undoes nothing
            writeWhole(pend.resolve("apply.json"), GSON.toJson(apply));   // written last: the "ready" marker
        } catch (IOException e) {
            Files.deleteIfExists(bdir.resolve("backup.json"));   // also half of it, from a full disk
            throw e;
        }
        pruneBackups();
        return "backups/" + bdir.getFileName();
    }

    /** Copies zip with entries replaced/added/removed (unchanged entries keep their time) into out. */
    static void writeZip(Path zip, Kind kind, Map<String, byte[]> put, Set<String> remove, Path out) throws IOException {
        Path tmp = out.resolveSibling(out.getFileName() + ".tmp");
        Set<String> written = new HashSet<>();
        try (ZipFile src = new ZipFile(zip.toFile());
             ZipOutputStream zo = new ZipOutputStream(Files.newOutputStream(tmp))) {
            zo.setLevel(1);
            for (ZipEntry e : Collections.list(src.entries())) {
                String key = kind.key + e.getName();
                if (remove.contains(key) || !written.add(e.getName())) continue;
                ZipEntry ne = new ZipEntry(e.getName());
                byte[] b = put.get(key);
                if (b == null) {
                    ne.setTime(e.getTime());
                    zo.putNextEntry(ne);
                    try (InputStream in = src.getInputStream(e)) { IoCompat.copy(in, zo); }   // R21 android: IoCompat (Android 8-12)
                } else {
                    zo.putNextEntry(ne);
                    zo.write(b);
                }
                zo.closeEntry();
            }
            for (Map.Entry<String, byte[]> e : put.entrySet()) {
                if (!e.getKey().startsWith(kind.key)) continue;
                String name = e.getKey().substring(kind.key.length());
                if (!written.add(name)) continue;
                zo.putNextEntry(new ZipEntry(name));
                zo.write(e.getValue());
                zo.closeEntry();
            }
        }
        try (ZipFile check = new ZipFile(tmp.toFile())) {   // make sure the new zip opens
            if (check.size() == 0) throw new IOException("the new " + out.getFileName() + " is empty");
        }
        Files.move(tmp, out, StandardCopyOption.REPLACE_EXISTING);
    }

    void pruneBackups() {
        if (!Files.isDirectory(backupsDir())) return;
        try (Stream<Path> s = Files.list(backupsDir())) {
            // a folder without backup.json was left by an update that failed half way (every version wrote that file into a whole
            // one). With new cards installed by themselves, each start could leave another on a nearly full disk
            for (Path p : s.filter(p -> p.getFileName().toString().matches("cards-\\d{8}-\\d{6}") && Files.isDirectory(p) && Files.notExists(p.resolve("backup.json"))).toList()) deleteTree(p);   // notExists: Windows refusing the look isn't "no file"
        } catch (IOException e) {
            log.accept("could not remove what a failed card update left: " + e);
        }
        try (Stream<Path> s = Files.list(backupsDir())) {
            List<Path> all = s.filter(p -> p.getFileName().toString().startsWith("cards-") && Files.exists(p.resolve("backup.json")))
                    .sorted(Comparator.comparing((Path p) -> p.getFileName().toString().substring(6, Math.min(21, p.getFileName().toString().length()))).reversed()).toList();
            for (Path old : all.subList(Math.min(KEEP_BACKUPS, all.size()), all.size())) deleteTree(old);
        } catch (IOException e) {
            log.accept("could not prune old backups: " + e);
        }
    }

    // ================================================================== apply (at start) and rollback

    /**
     * Moves a staged update/rollback (forge-run/cardsync-pending/) into place. Call before Forge loads its cards
     * (TesterServer does, first thing). Safe to call any time: if a file is in use it stops and tries again next
     * start; each step is idempotent. Returns true if everything was applied (or nothing was pending).
     */
    static boolean applyPending(Path forgeRun, Consumer<String> log) {
        CardSync cs = new CardSync(forgeRun, log);
        boolean staged = Files.exists(cs.pendingDir().resolve("apply.json"));
        if (!staged && !cs.repair(true)) return true;
        try (Lock lock = cs.lock()) {
            if (!staged) {
                if (lock != null) cs.repair(false);   // else the other one is at it
                return true;
            }
            if (lock == null) {
                log.accept("Card updates: another card update is running; staged files are applied at the next start.");
                return false;
            }
            return cs.applyPendingLocked();
        } catch (IOException e) {
            log.accept("Card updates: could not lock " + forgeRun.resolve("cardsync.lock") + ": " + e.getMessage());
            return !staged;
        }
    }

    /** applyPending for a caller that already holds the lock. */
    boolean applyPendingLocked() {
        CardSync cs = this;
        Path pend = cs.pendingDir(), marker = pend.resolve("apply.json");
        if (!Files.exists(marker)) return true;
        try {
            JsonObject a = JsonParser.parseString(Files.readString(marker)).getAsJsonObject();
            if (cs.ours().broken && !a.has("keepsOurs") && !cs.developerFolder()) {   // which of its cards would undo a repair can't be told
                log.accept("Card updates: the staged " + str(a, "kind") + " waits: it may hold older versions of the cards Proliferate repaired.");
                return false;
            }
            cs.repairStaged();   // 0.3.3: before anything moves, so the loose files (zipIn) are right too
            boolean cardsIn = zipIn(pend.resolve("cardsfolder.zip"), cs.cardZip(), cs.overlay(Kind.CARD));
            if (cardsIn) deleteTree(cs.overlay(Kind.CARD));   // at once: it is all in the zip now, and older loose files must not win while the token zip waits
            boolean tokensIn = zipIn(pend.resolve("tokenscripts.zip"), cs.tokenZip(), cs.overlay(Kind.TOKEN));
            if (tokensIn) deleteTree(cs.overlay(Kind.TOKEN));
            if (!cardsIn || !tokensIn) {
                log.accept("Card updates: another Forge process has the card zip open, so the changed scripts are in use as loose"
                        + " files (res/cardsfolder/" + OVERLAY + "/) until the zip can be replaced at a later start.");
                return false;
            }
            if (a.has("editions")) for (JsonElement f : a.getAsJsonArray("editions")) {
                moveIn(pend.resolve("editions").resolve(f.getAsString()), cs.editionDir().resolve(f.getAsString()));
            }
            if (a.has("deleteEditions")) for (JsonElement f : a.getAsJsonArray("deleteEditions")) {
                Files.deleteIfExists(cs.editionDir().resolve(f.getAsString()));
            }
            if (a.has("deleteManifest") && a.get("deleteManifest").getAsBoolean()) Files.deleteIfExists(cs.manifestFile());
            moveIn(pend.resolve("cardsync.json"), cs.manifestFile());
            Files.delete(marker);
            deleteTree(pend);
            log.accept("Card updates: applied the staged " + str(a, "kind") + " (" + str(a, "upstreamCommit") + ").");
            cs.repair(false);   // the edition files
            return true;
        } catch (Exception e) {
            log.accept("Card updates: the staged files could not be applied yet (" + e.getMessage() + "); they will be applied at the next start.");
            cs.looseOurs();
            return false;
        }
    }

    /**
     * Moves a staged zip into place. If another process has the live zip open (Windows cannot replace an open file),
     * writes the entries that differ as loose files into overlayDir instead and returns false. Forge reads loose
     * scripts before the zip into a set keyed by file name, so a loose copy wins over the zip's entry.
     */
    private boolean zipIn(Path staged, Path live, Path overlayDir) throws IOException {
        if (!Files.exists(staged)) return true;
        try {
            moveIn(staged, live);
            return true;
        } catch (IOException e) {
            if (!Files.exists(live)) throw e;
            deleteTree(overlayDir);
            Files.createDirectories(overlayDir);
            int n = 0;
            try (ZipFile now = new ZipFile(live.toFile()); ZipFile next = new ZipFile(staged.toFile())) {
                for (ZipEntry e2 : Collections.list(next.entries())) {
                    if (e2.isDirectory() || !e2.getName().endsWith(".txt")) continue;
                    byte[] b;
                    try (InputStream in = next.getInputStream(e2)) { b = IoCompat.readAll(in); }   // R21 android: IoCompat (Android 8-12)
                    ZipEntry old = now.getEntry(e2.getName());
                    if (old != null) {
                        try (InputStream in = now.getInputStream(old)) {
                            if (java.util.Arrays.equals(IoCompat.readAll(in), b)) continue;   // R21 android: IoCompat (Android 8-12)
                        }
                    }
                    Files.write(overlayDir.resolve(base(e2.getName()) + ".txt"), b);
                    n++;
                }
            }
            log.accept("Card updates: " + live.getFileName() + " in " + live.getParent().getFileName() + " is in use (" + e.getMessage()
                    + "); " + n + " changed scripts written to " + run.relativize(overlayDir));
            return false;
        }
    }

    /** 0.3.3: loose files win over the zip, so where an older version left another text of one of our cards there, ours goes in its place. Only in _cardsync, which only card updates write; other cards there stay. */
    private void looseOurs() {
        if (developerFolder()) return;
        for (Map.Entry<String, OurCards.Entry> e : ours().files.entrySet()) {
            Kind k = kindOf(e.getKey());
            if (k == Kind.EDITION) continue;
            Path loose = overlay(k).resolve(base(e.getKey()) + ".txt");
            try {
                if (!Files.isRegularFile(loose)) continue;
                byte[] b = Files.readAllBytes(loose);
                if (e.getValue().is(blobSha(b), blobShaLf(b))) continue;
                Files.write(loose, e.getValue().bytes());
                log.accept("Card updates: our " + loose.getFileName() + " is back in " + run.relativize(overlay(k)) + ".");
            } catch (IOException x) {
                log.accept("Card updates: could not put our " + loose.getFileName() + " back: " + x);
            }
        }
    }

    /** 0.3.3: puts our files into the staged zips where Forge's versions (or older ones of ours) are; edition files follow in repair(). */
    private void repairStaged() throws IOException {
        if (ours().files.isEmpty() || developerFolder()) return;
        Path mf = pendingDir().resolve("cardsync.json");
        JsonObject m = readJson(mf), files = obj(m, "files");
        Path cards = pendingDir().resolve("cardsfolder.zip"), tokens = pendingDir().resolve("tokenscripts.zip");
        Set<String> done = new HashSet<>(repairZip(cards, Kind.CARD, files, cards));
        done.addAll(repairZip(tokens, Kind.TOKEN, files, tokens));
        if (done.isEmpty()) return;
        log.accept("Card updates: " + done.size() + " of Proliferate's own repaired files stay ours in the staged cards.");
        if (m == null) return;
        for (String key : done) files.remove(key);
        m.add("files", files);
        writeWhole(mf, GSON.toJson(m));
    }

    /**
     * 0.3.3: our own repaired files win over what an earlier card update (or a restored backup) left here: the zips, the loose files
     * and the edition files. A file changed by hand stays (OurCards says how it is told apart). dry = only look; true = something is
     * wrong. Never throws: what fails is tried again at the next start.
     */
    boolean repair(boolean dry) {
        if (ours().files.isEmpty() || developerFolder()) return false;
        try {
            JsonObject m = readJson(manifestFile()), files = obj(m, "files");
            Set<String> done = new HashSet<>();
            boolean wrong = false;
            for (Kind k : List.of(Kind.CARD, Kind.TOKEN)) {
                Path live = k == Kind.CARD ? cardZip() : tokenZip(), fixed = stagingDir().resolve("ours-" + k.label() + ".zip");
                if (!dry) Files.createDirectories(stagingDir());
                Set<String> z = repairZip(live, k, files, dry ? null : fixed);
                wrong |= !z.isEmpty();
                if (!dry && !z.isEmpty()) {
                    if (!zipIn(fixed, live, overlay(k))) continue;   // in use elsewhere: the right cards are there as loose files now
                    done.addAll(z);
                }
                // the zip is right: a loose copy of one of ours goes, Forge's and ours (it would hide a later change in the zip). Only card updates write there
                for (Map.Entry<String, OurCards.Entry> e : ours().files.entrySet()) {
                    if (kindOf(e.getKey()) != k) continue;
                    Path loose = overlay(k).resolve(base(e.getKey()) + ".txt");
                    if (!Files.isRegularFile(loose)) continue;
                    wrong = true;
                    if (dry) continue;
                    Files.delete(loose);
                    log.accept("Card updates: removed the loose " + run.relativize(loose) + "; the card file has the right one.");
                    try (Stream<Path> left = Files.list(overlay(k))) { if (left.findAny().isPresent()) continue; }
                    Files.delete(overlay(k));
                }
            }
            for (Map.Entry<String, OurCards.Entry> e : ours().files.entrySet()) {
                String key = e.getKey();
                if (kindOf(key) != Kind.EDITION) continue;
                Path f = res().resolve(key);
                byte[] b = Files.isRegularFile(f) ? Files.readAllBytes(f) : null;
                if (b != null && (e.getValue().is(blobSha(b), blobShaLf(b)) || !ours().replaceable(key, key, blobSha(b), blobShaLf(b), files))) continue;
                wrong = true;
                if (dry) continue;
                Path fixed = stagingDir().resolve("ours-edition.txt");
                Files.write(fixed, e.getValue().bytes());
                moveIn(fixed, f);
                done.add(key);
            }
            if (dry) return wrong;
            deleteTree(stagingDir());
            if (!done.isEmpty()) {
                if (m != null) {   // no longer "installed by a card update"
                    for (String key : done) files.remove(key);
                    m.add("files", files);
                    writeWhole(manifestFile(), GSON.toJson(m));
                }
                log.accept("Card updates: put back " + done.size() + " of Proliferate's own repaired files: " + String.join(", ", done.stream().sorted().limit(SAMPLE).toList()));
            }
            return wrong;
        } catch (IOException | RuntimeException e) {
            log.accept("Card updates: Proliferate's own repaired cards could not be put back yet (" + e + "); tried again at the next start.");
            return false;
        }
    }

    /** One packed zip with our files in it, written to out (null = only look). Returns the entries that were wrong. */
    private Set<String> repairZip(Path zip, Kind kind, JsonObject records, Path out) throws IOException {
        Map<String, byte[]> put = new LinkedHashMap<>();
        Set<String> remove = new HashSet<>();
        if (!Files.isRegularFile(zip)) return remove;
        try (ZipFile z = new ZipFile(zip.toFile())) {
            Map<String, List<ZipEntry>> here = new HashMap<>();
            for (ZipEntry e : Collections.list(z.entries())) {
                if (e.isDirectory() || !e.getName().endsWith(".txt") || !ours().owns(kind.key + e.getName())) continue;
                here.computeIfAbsent(OurCards.place(kind.key + e.getName()), x -> new ArrayList<>()).add(e);
            }
            for (Map.Entry<String, OurCards.Entry> o : ours().files.entrySet()) {
                String key = o.getKey();
                if (kindOf(key) != kind) continue;
                boolean there = false, theirs = false;
                List<String> others = new ArrayList<>();
                for (ZipEntry e : here.getOrDefault(OurCards.place(key), List.of())) {
                    byte[] b;
                    try (InputStream in = z.getInputStream(e)) { b = IoCompat.readAll(in); }   // Android 8-12
                    String at = kind.key + e.getName(), sha = blobSha(b), lf = blobShaLf(b);
                    boolean same = o.getValue().is(sha, lf);
                    if (at.equals(key) && same) there = true;
                    else if (!same && !ours().replaceable(key, at, sha, lf, records)) theirs = true;
                    else if (!at.equals(key)) others.add(at);   // the same card in another folder: a card update moved it (upcoming/ -> x/)
                }
                if (theirs) continue;   // changed by hand
                if (!there) put.put(key, o.getValue().bytes());
                remove.addAll(others);
            }
        }
        if (out != null && !(put.isEmpty() && remove.isEmpty())) writeZip(zip, kind, put, remove, out);
        remove.addAll(put.keySet());
        return remove;
    }

    /** Loose overlay folder (never named "upcoming": Forge skips that folder outside development builds). */
    Path overlay(Kind k) { return res().resolve(k == Kind.TOKEN ? "tokenscripts" : "cardsfolder").resolve(OVERLAY); }
    static final String OVERLAY = "_cardsync";

    /** A second file, then moved into place: a full disk or a closed app never leaves half a file, or none. */
    private static void writeWhole(Path f, String text) throws IOException {
        Path tmp = f.resolveSibling(f.getFileName() + ".new");
        Files.writeString(tmp, text);
        moveIn(tmp, f);
    }

    private static void moveIn(Path from, Path to) throws IOException {
        if (!Files.exists(from)) return;   // already moved on an earlier try
        Files.createDirectories(to.getParent());
        try {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** Whether a start has already moved some of this staged change into place: a file it names is no longer waiting. */
    private boolean begun(JsonObject a) {
        if (a == null) return false;
        Path pend = pendingDir();
        for (String[] z : new String[][] { { "cardsZip", "cardsfolder.zip" }, { "tokensZip", "tokenscripts.zip" } })
            if (a.has(z[0]) && a.get(z[0]).getAsBoolean() && !Files.exists(pend.resolve(z[1]))) return true;
        if (a.has("editions")) for (JsonElement f : a.getAsJsonArray("editions")) if (!Files.exists(pend.resolve("editions").resolve(f.getAsString()))) return true;
        return false;
    }

    /** Undo: cancel a staged change, else restore the newest backup (staged, applied now if possible). */
    synchronized JsonObject rollback() throws IOException {
        JsonObject out = new JsonObject();
        Path marker = pendingDir().resolve("apply.json");
        if (!Files.exists(marker)) deleteTree(pendingDir());   // left by an update that failed half way: nothing of it is in, and nothing waits
        if (Files.exists(marker)) {
            JsonObject a = readJson(marker);
            String b = str(a, "backup");
            if (begun(a)) {   // 0.3.3: a start put some of it in, then a file was in use: cancelling now would leave new cards with the old record
                out.addProperty("ok", false);
                out.addProperty("error", "update".equals(str(a, "kind")) ? "Part of this card update is already in. Restart the app to finish it, then undo it."
                        : "The last card update is already partly undone. Restart the app to finish that.");
                return out;
            }
            if (b != null && "update".equals(str(a, "kind")) && Files.isDirectory(backupsDir().resolve(b))) {
                Files.move(backupsDir().resolve(b), backupsDir().resolve(b + "-cancelled"));
            }
            deleteTree(pendingDir());
            deleteTree(overlay(Kind.CARD));
            deleteTree(overlay(Kind.TOKEN));
            out.addProperty("ok", true);
            out.addProperty("cancelled", true);
            out.addProperty("pendingRestart", false);
            out.addProperty("message", "Cancelled the card " + (a == null ? "change" : str(a, "kind")) + " that was waiting for a restart. Nothing else changed.");
            return out;
        }
        Path b = latestBackup();
        if (b == null) {
            out.addProperty("ok", false);
            out.addProperty("error", "There is no card update to undo.");
            return out;
        }
        if (ours().broken && !developerFolder()) {   // the backup may hold older versions of our cards, and which ones can't be told
            out.addProperty("ok", false);
            out.addProperty("error", "The last card update can't be undone right now: the list of the cards Proliferate repaired is missing or can't be read. The next app update brings a new one.");
            return out;
        }
        JsonObject info = readJson(b.resolve("backup.json"));
        Path pend = pendingDir();
        Files.createDirectories(pend);
        JsonObject apply = new JsonObject();
        apply.addProperty("kind", "rollback");
        apply.addProperty("backup", b.getFileName().toString());
        for (String[] z : new String[][] { { "cardsZip", "cardsfolder.zip" }, { "tokensZip", "tokenscripts.zip" } }) {
            if (!Files.exists(b.resolve(z[1]))) continue;
            Files.copy(b.resolve(z[1]), pend.resolve(z[1]));
            apply.addProperty(z[0], true);   // see begun()
        }
        JsonArray eds = new JsonArray();
        for (JsonElement f : info.has("replacedEditions") ? info.getAsJsonArray("replacedEditions") : new JsonArray()) {
            Files.createDirectories(pend.resolve("editions"));
            Files.copy(b.resolve("editions").resolve(f.getAsString()), pend.resolve("editions").resolve(f.getAsString()));
            eds.add(f.getAsString());
        }
        apply.add("editions", eds);
        apply.add("deleteEditions", info.has("addedEditions") ? info.getAsJsonArray("addedEditions") : new JsonArray());
        if (info.has("manifest")) {
            Files.writeString(pend.resolve("cardsync.json"), GSON.toJson(info.get("manifest")));
            String was = str(info.getAsJsonObject("manifest"), "upstreamCommit");
            apply.addProperty("upstreamCommit", was == null ? "the original engine cards" : was);   // a fresh package's record names no commit
        } else {
            apply.addProperty("deleteManifest", true);
            apply.addProperty("upstreamCommit", "the original engine cards");
        }
        apply.addProperty("app", Release.current());
        Files.writeString(pend.resolve("apply.json"), GSON.toJson(apply));
        Files.move(b, b.resolveSibling(b.getFileName() + "-undone"));
        boolean applied = !LiveGame.forgeReady() && applyPendingLocked();   // a running Forge keeps the zip open
        out.addProperty("ok", true);
        out.addProperty("restored", "backups/" + b.getFileName());
        out.addProperty("applied", applied);
        out.addProperty("pendingRestart", !applied);
        out.addProperty("message", applied ? "Restored the cards from before the last update." : "Restart the app to finish undoing the last card update.");
        return out;
    }

    /**
     * The newest backup this version made. One without its mark (0.3.2, after going back to it by unzipping) holds that version's whole
     * card file: Undo would take away every card this version brought. Those are not offered and stay where they are.
     */
    Path latestBackup() throws IOException {
        if (!Files.isDirectory(backupsDir())) return null;
        try (Stream<Path> s = Files.list(backupsDir())) {
            return s.filter(p -> p.getFileName().toString().matches("cards-\\d{8}-\\d{6}") && Files.exists(p.resolve("backup.json"))
                            && Release.current().equals(str(readJson(p.resolve("backup.json")), "app")))
                    .max(Comparator.comparing(p -> p.getFileName().toString())).orElse(null);
        }
    }

    // ================================================================== status

    /**
     * 0.3.3: what this check found has been installed since: Settings offered it again until the next check, up to a day later.
     * Only as it is shown, the file stays: after an Undo the record names the older commit, and it counts again. A card whose
     * download failed is still to come, so then the check stays as it is.
     */
    static boolean installedSince(JsonObject check, JsonObject m) {
        String commit = str(check, "upstreamCommit"), checked = str(check, "checkedAt"), installed = str(m, "installedAt");
        if (commit == null || checked == null || installed == null || !commit.equals(str(m, "upstreamCommit"))) return false;
        JsonObject last = obj(m, "lastUpdate");
        if (last.has("failed")) for (JsonElement e : last.getAsJsonArray("failed")) {
            if (String.valueOf(str(e.getAsJsonObject(), "error")).startsWith("download failed")) return false;
        }
        try {
            return !Instant.parse(checked).isAfter(Instant.parse(installed));
        } catch (java.time.format.DateTimeParseException e) {
            return false;
        }
    }

    JsonObject status() {
        JsonObject o = new JsonObject();
        o.addProperty("ok", true);
        JsonObject m = manifest();
        o.addProperty("upstreamRepo", REPO);
        o.addProperty("installedCommit", str(m, "upstreamCommit"));
        o.addProperty("installedCommitDate", str(m, "upstreamCommitDate"));
        o.addProperty("installedAt", str(m, "installedAt"));
        o.addProperty("filesFromUpdates", obj(m, "files").size());
        if (m.has("lastUpdate")) o.add("lastUpdate", m.get("lastUpdate"));
        JsonObject check = readJson(checkFile());
        if (check != null) {
            check.remove("upstreamDates");
            if (installedSince(check, m)) check.addProperty("upToDate", true);
            o.add("lastCheck", check);
        }
        JsonObject a = readJson(pendingDir().resolve("apply.json"));
        o.addProperty("pendingRestart", a != null);
        // staged, but in use already as loose files because another Forge process kept the zip open
        o.addProperty("inUseAsLooseFiles", a != null && Files.isDirectory(overlay(Kind.CARD)));
        JsonObject staged = a == null ? null : readJson(pendingDir().resolve("cardsync.json"));
        if (staged != null && "update".equals(str(a, "kind"))) {   // what goes live at the next start
            JsonObject s = new JsonObject();
            s.addProperty("upstreamCommit", str(staged, "upstreamCommit"));
            s.addProperty("upstreamCommitDate", str(staged, "upstreamCommitDate"));
            s.addProperty("stagedAt", str(staged, "installedAt"));
            if (staged.has("lastUpdate")) s.add("lastUpdate", staged.get("lastUpdate"));
            o.add("staged", s);
        }
        if (a != null) o.addProperty("pendingKind", str(a, "kind"));
        try {
            o.addProperty("canUndo", a != null || latestBackup() != null);
        } catch (IOException e) {
            o.addProperty("canUndo", false);
        }
        String packed = null;
        try {
            Path pf = run.resolve("PACKED_FROM.txt");
            if (Files.exists(pf)) packed = Files.getLastModifiedTime(pf).toInstant().toString();
        } catch (IOException e) {
            // no info
        }
        o.addProperty("enginePackedAt", packed);
        o.add("rateLimit", rateJson());
        return o;
    }

    // ================================================================== locking, progress, files

    /** A lock across processes (the app and the CLI) on forge-run/cardsync.lock; null = someone else has it. */
    static final class Lock implements AutoCloseable {
        final FileChannel ch;
        final FileLock lock;
        Lock(FileChannel ch, FileLock lock) { this.ch = ch; this.lock = lock; }
        @Override public void close() throws IOException {
            lock.release();
            ch.close();
        }
    }

    Lock lock() throws IOException {
        FileChannel ch = FileChannel.open(run.resolve("cardsync.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        try {
            FileLock l = ch.tryLock();
            if (l == null) {
                ch.close();
                return null;
            }
            return new Lock(ch, l);
        } catch (OverlappingFileLockException e) {
            ch.close();
            return null;
        }
    }

    /** Progress of the running job (polled by GET /api/cards/status). */
    static class Progress {
        volatile String phase = "";
        volatile int done, total;
        void phase(String text, int done, int total) {
            this.phase = text;
            this.done = done;
            this.total = total;
        }
        void step(int done) { this.done = done; }
    }

    static void deleteTree(Path dir) throws IOException {
        if (!Files.exists(dir)) return;
        try (Stream<Path> s = Files.walk(dir)) {
            for (Path p : s.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
        }
    }

    // ================================================================== HTTP (AppServer delegates /api/cards/...)

    private static CardSync shared;
    private static final Object JOB_LOCK = new Object();
    private static Job job;   // the running or last job

    static final class Job extends Progress {
        final String kind;
        final long startedAt = System.currentTimeMillis();
        volatile boolean running = true;
        volatile JsonObject result;
        volatile String error;
        volatile long finishedAt;
        Job(String kind) { this.kind = kind; }
        JsonObject json() {
            JsonObject o = new JsonObject();
            o.addProperty("kind", kind);
            o.addProperty("running", running);
            o.addProperty("phase", phase);
            o.addProperty("done", done);
            o.addProperty("total", total);
            o.addProperty("startedAt", Instant.ofEpochMilli(startedAt).toString());
            o.addProperty("seconds", ((running ? System.currentTimeMillis() : finishedAt) - startedAt) / 1000.0);
            if (error != null) o.addProperty("error", error);
            if (result != null) o.add("result", result);
            return o;
        }
    }

    static synchronized CardSync shared() {
        if (shared == null) shared = new CardSync(Platform.forgeRun(), s -> System.out.println("[cards] " + s));   // R21 android: Forge's folder (was Path.of(""): the same on the desktop)
        return shared;
    }

    /** GET /api/cards/status, POST /api/cards/check | update | rollback. null = not one of ours. */
    static JsonObject api(HttpCall ex, String path, String method) {
        CardSync cs = shared();
        try {
            if (path.equals("/api/cards/status")) {
                JsonObject o = cs.status();
                synchronized (JOB_LOCK) {
                    if (job != null) o.add("job", job.json());
                }
                return o;
            }
            if (!method.equals("POST")) return null;
            IoCompat.readAll(ex.getRequestBody());   // R21 android: IoCompat (Android 8-12)
            switch (path) {
                case "/api/cards/check" -> { return start(cs, "check"); }
                case "/api/cards/update" -> { return start(cs, "update"); }
                case "/api/cards/rollback" -> {
                    synchronized (JOB_LOCK) {
                        if (job != null && job.running) return AppServer.error("A card " + job.kind + " is running; wait for it to finish.");
                    }
                    try (Lock l = cs.lock()) {
                        if (l == null) return AppServer.error("Another card update is running (maybe from the command line).");
                        return cs.rollback();
                    }
                }
                default -> { return null; }
            }
        } catch (Exception e) {
            return AppServer.error(e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    /** Starts a background check/update job (also used by AppUpdate's automatic card install). */
    static JsonObject start(CardSync cs, String kind) {
        synchronized (JOB_LOCK) {
            if (job != null && job.running) return AppServer.error("A card " + job.kind + " is already running.");
            Job j = new Job(kind);
            job = j;
            Thread t = new Thread(() -> {
                try (Lock l = cs.lock()) {
                    if (l == null) throw new IllegalStateException("Another card update is running (maybe from the command line).");
                    if (kind.equals("check")) {
                        Plan plan = cs.check(false, j);
                        JsonObject r = cs.summary(plan);
                        r.addProperty("ok", true);
                        r.addProperty("pendingRestart", Files.exists(cs.pendingDir().resolve("apply.json")));
                        j.result = r;
                    } else {
                        j.result = cs.update(j);
                        j.error = nothingIn(j.result);
                        if (j.error != null) System.out.println("[cards] " + kind + ": " + j.error);
                    }
                } catch (Throwable e) {
                    long free = Long.MAX_VALUE, need = 0;
                    try {
                        need = 3 * Files.size(cs.cardZip());   // the new card file, the backup and what is downloaded
                        free = Files.getFileStore(cs.run).getUsableSpace();
                    } catch (IOException | RuntimeException x) { /* can't tell */ }
                    j.error = reason(e, free, need);
                    System.out.println("[cards] " + kind + " failed: " + j.error);
                } finally {
                    j.phase = j.error == null ? "Done" : "Failed";
                    j.finishedAt = System.currentTimeMillis();
                    j.running = false;
                }
            }, "card-sync-" + kind);
            t.setDaemon(true);
            t.start();
            JsonObject o = new JsonObject();
            o.addProperty("ok", true);
            o.addProperty("started", kind);
            return o;
        }
    }

    /** 0.3.3: an update that ended well but could use none of the cards it was offered: why, else null. The page shows it as an error. */
    static String nothingIn(JsonObject result) {
        JsonArray failed = result.has("failed") ? result.getAsJsonArray("failed") : new JsonArray();
        if (failed.isEmpty() || !result.has("pendingRestart") || result.get("pendingRestart").getAsBoolean()) return null;
        for (JsonElement e : failed) {
            JsonObject f = e.getAsJsonObject();
            if (!f.get("newerEngine").getAsBoolean()) return "None of these cards could be installed. The first: " + str(f, "name") + " (" + str(f, "error") + ").";
        }
        return "None of these cards could be installed: they need a newer version of Proliferate.";
    }

    /** 0.3.3: why a job failed. A full disk is said in fixed words: Windows says it in the PC's own language, which the page can't read. */
    static String reason(Throwable e, long free, long need) {
        String said = e.getMessage() == null || e.getMessage().isBlank() ? e.toString() : e.getMessage();
        String type = e.getClass().getName();
        boolean other = type.startsWith("java.net.") || type.startsWith("javax.net.") || e instanceof java.nio.file.AccessDeniedException || said.contains("GitHub") || said.contains("download")
                || said.contains("HTTP/") || said.contains("GOAWAY");   // Java's web client: a connection that broke off, as a plain IOException
        for (StackTraceElement f : e.getStackTrace()) other |= f.getClassName().equals(CardSync.class.getName()) && List.of("upstream", "api").contains(f.getMethodName());   // only reads from GitHub
        if (e.getClass() == java.nio.file.FileSystemException.class && !other && free < need && free >= 1_000_000) return "The disk may be full (" + said + ")";   // or in use: Windows says which in its own language
        return e instanceof IOException && (!other && free < need || free < 1_000_000) ? "The disk is full (" + said + ")" : said;
    }

    // ================================================================== CLI

    /**
     * java bridge/Launcher.java update-cards [--check-only | --rollback | --status | --apply-pending]
     * (cwd = engine/forge/forge-run). Developer checks: --validate file.txt ... | --self-test N (N random local scripts).
     */
    public static void main(String[] args) throws Exception {
        List<String> a = List.of(args);
        Consumer<String> out = System.out::println;
        CardSync cs = new CardSync(Path.of("").toAbsolutePath(), out);
        if (!Files.isRegularFile(cs.cardZip())) {
            System.out.println("No " + cs.cardZip() + " here: run this from engine/forge/forge-run (the launcher does).");
            System.exit(2);
        }
        int code = 0;
        if (a.contains("--apply-pending")) {
            code = applyPending(cs.run, out) ? 0 : 1;
        } else if (a.contains("--status")) {
            System.out.println(GSON.toJson(cs.status()));
        } else if (a.contains("--rollback")) {
            applyPending(cs.run, out);
            try (Lock l = cs.lock()) {
                if (l == null) throw new IllegalStateException("Another card update is running.");
                JsonObject r = cs.rollback();
                System.out.println(r.has("error") ? r.get("error").getAsString() : r.get("message").getAsString());
                code = r.get("ok").getAsBoolean() ? 0 : 1;
            }
        } else if (a.contains("--validate") || a.contains("--self-test")) {
            code = selfTest(cs, a);
        } else {
            boolean checkOnly = a.contains("--check-only");
            if (!checkOnly) applyPending(cs.run, out);
            Progress p = new Progress() {
                String last = "";
                @Override void phase(String text, int done, int total) {
                    super.phase(text, done, total);
                    if (!text.equals(last)) System.out.println("== " + text + (total > 0 ? " (" + total + ")" : ""));
                    last = text;
                }
            };
            try (Lock l = cs.lock()) {
                if (l == null) throw new IllegalStateException("Another card update is running (the app?). Try again when it is done.");
                if (checkOnly) {
                    JsonObject s = cs.summary(cs.check(false, p));
                    s.remove("rateLimit");
                    System.out.println(GSON.toJson(s));
                    System.out.println("GitHub API calls left this hour: " + cs.rateRemaining + "/" + cs.rateLimit);
                } else {
                    JsonObject r = cs.update(p);
                    printUpdate(r);
                    System.out.println("GitHub API calls left this hour: " + cs.rateRemaining + "/" + cs.rateLimit);
                }
            } catch (Exception e) {
                System.out.println("Card update failed: " + (e.getMessage() == null ? e : e.getMessage()));
                code = 1;
            }
        }
        System.exit(code);
    }

    static void printUpdate(JsonObject r) {
        JsonObject inst = r.getAsJsonObject("installed");
        System.out.println("Upstream " + str(r, "upstreamCommit") + " (" + str(r, "upstreamDate") + ")");
        System.out.println("Installed: " + inst.get("cards") + " cards, " + inst.get("tokens") + " tokens, " + inst.get("editions") + " editions"
                + (r.has("removed") ? "; removed " + r.get("removed") + " moved/duplicate files" : ""));
        JsonArray failed = r.getAsJsonArray("failed");
        if (failed != null && !failed.isEmpty()) {
            System.out.println("Not installed (" + failed.size() + "):");
            for (JsonElement e : failed) {
                JsonObject f = e.getAsJsonObject();
                System.out.println("  " + (f.get("newerEngine").getAsBoolean() ? "[needs newer engine] " : "[error] ") + str(f, "name")
                        + " (" + str(f, "file") + "): " + str(f, "error"));
            }
        }
        JsonArray kept = r.getAsJsonArray("keptManual");
        if (kept != null && !kept.isEmpty()) {
            System.out.println("Kept your hand-installed versions (" + kept.size() + "):");
            for (JsonElement e : kept) System.out.println("  " + str(e.getAsJsonObject(), "name") + ": " + str(e.getAsJsonObject(), "why"));
        }
        System.out.println(str(r, "message"));
    }

    /** --validate f1.txt f2.txt: validate given scripts; --self-test N: validate N random installed scripts. */
    static int selfTest(CardSync cs, List<String> a) throws Exception {
        LiveGame.initForge();
        Vocab vocab = new Vocab();
        Map<String, byte[]> bytes = new HashMap<>();
        cs.readZip(cs.cardZip(), Kind.CARD, vocab, bytes);
        Set<String> tokenNames = new HashSet<>();
        for (String key : cs.readZip(cs.tokenZip(), Kind.TOKEN, null, null).keySet()) tokenNames.add(base(key));
        System.out.println("vocabulary: " + vocab.params.size() + " parameters, " + vocab.counts.size() + " Count$ functions, "
                + vocab.keywords.size() + " keyword heads from " + vocab.scripts + " scripts");
        List<String[]> todo = new ArrayList<>();   // name, text
        if (a.contains("--validate")) {
            for (String f : a.subList(a.indexOf("--validate") + 1, a.size())) {
                if (f.startsWith("--")) break;
                todo.add(new String[] {Path.of(f).getFileName().toString(), Files.readString(Path.of(f))});
            }
        } else {
            int n = Integer.parseInt(a.get(a.indexOf("--self-test") + 1));
            List<String> keys = new ArrayList<>(bytes.keySet());
            Collections.shuffle(keys, new Random(42));
            for (String key : keys.subList(0, Math.min(n, keys.size()))) todo.add(new String[] {base(key) + ".txt", new String(bytes.get(key), StandardCharsets.UTF_8)});
        }
        int bad = 0;
        long t0 = System.currentTimeMillis();
        for (String[] s : todo) {
            Problem p = validate(s[1], s[0], vocab, tokenNames, false, null);
            if (p != null) {
                bad++;
                System.out.println((p.newerEngine ? "NEWER-ENGINE " : "ERROR ") + s[0] + ": " + p.error);
            } else if (a.contains("--validate")) System.out.println("OK " + s[0]);
        }
        System.out.printf("%d checked, %d problems, %d ms%n", todo.size(), bad, System.currentTimeMillis() - t0);
        return bad == 0 ? 0 : 1;
    }

}
