// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Automatic updates, run inside the app server (TesterServer --app true):
 *
 *   cards  At most once per 24 h (time kept in forge-run/cardsync-auto.json, written only when a check worked, so an
 *          offline start simply tries again next start), 45 s after the server starts, CardSync's check runs in the
 *          background (2 GitHub API calls). New/changed card scripts (minus the ones the last update left out because
 *          they need a newer engine) are offered by the shell ("42 new cards available (from Forge) - Install / Later").
 *          With "Install new cards automatically" on (update-settings.json, default off) CardSync's update job starts
 *          by itself and the shell then says "Installed 42 new cards; restart to use them".
 *   app    At most once per 24 h (and on "Check now"), latest.json is fetched from the GitHub release location in
 *          release.properties (Release.config): https://github.com/<repo>/releases/latest/download/latest.json, else the
 *          GitHub API's latest release and its latest.json asset. Not set up / private repo / no release yet / offline
 *          are quiet states, never errors. A newer version is downloaded on request to %LOCALAPPDATA%\Proliferate/updates
 *          (size + SHA-256 + Ed25519 signature checked; on any mismatch the file is deleted and nothing changes), then
 *          extracted to <install>/.update-new/. "Restart to update" starts the Updater (see Updater.java) and ends
 *          the server; the Updater swaps the folders, keeps the previous version and restarts the app.
 *
 * HTTP (AppServer delegates /api/update/...): GET status, POST check {"what":"app"|"cards"}, download, apply,
 * settings {"autoInstallCards":bool}. See docs/APP-API.md "Automatic updates".
 */
final class AppUpdate {
    private AppUpdate() {}

    static final long DAY_MS = 24L * 3600 * 1000;
    static final long APP_CHECK_MS = 6L * 3600 * 1000;   // a new app version is looked for more often than new cards, and while the app stays open
    static final long MAX_ZIP = 2L << 30;   // 2 GB
    static final String USER_AGENT = "proliferate-updater";
    static final Pattern SHA256 = Pattern.compile("[0-9a-fA-F]{64}");

    static volatile int port = 7778;
    private static final Net.Client HTTP = Net.client(Duration.ofSeconds(15), true);   // R21 android: Net (was java.net.http)

    // ------------------------------------------------------------------ files

    static Path stateFile() { return Release.dataDir().resolve("update-state.json"); }
    static Path settingsFile() { return Release.dataDir().resolve("update-settings.json"); }

    /** The packaged app's folder (ProliferateMain passes -Dproliferate.root); null when running from the project. */
    static Path packagedRoot() {
        String r = System.getProperty("proliferate.root");
        if (r == null || r.isBlank()) return null;
        Path root = Path.of(r).toAbsolutePath().normalize();
        return Files.exists(root.resolve("Proliferate.exe")) && Files.isDirectory(root.resolve("app")) ? root : null;
    }

    /** 0.3.3: an installed app, not a run from the project: also the Mac app, which has no Proliferate.exe (Settings said "running from the project"). */
    static boolean packaged() {
        if (packagedRoot() != null) return true;
        String r = System.getProperty("proliferate.root");
        return manualInstall() && r != null && !r.isBlank() && Files.isRegularFile(Path.of(r).resolve("app").resolve("bridge.jar"));
    }

    static JsonObject readJson(Path f) {
        try {
            if (!Files.isRegularFile(f)) return new JsonObject();
            JsonElement e = JsonParser.parseString(Files.readString(f));
            return e.isJsonObject() ? e.getAsJsonObject() : new JsonObject();
        } catch (Exception e) {
            return new JsonObject();
        }
    }

    static void writeJson(Path f, JsonObject o) {
        try {
            Files.createDirectories(f.getParent());
            Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
            Files.writeString(tmp, CardSync.GSON.toJson(o));
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            System.out.println("[update] could not save " + f + ": " + e);
        }
    }

    static boolean autoInstallCards() {
        JsonObject s = readJson(settingsFile());
        return s.has("autoInstallCards") && s.get("autoInstallCards").getAsBoolean();
    }

    // ------------------------------------------------------------------ manifest

    /**
     * latest.json: what a release says about itself. friends = this entry is the friends build's zip (2026-12-17: the
     * build flavour, see parseManifest); the stored copy (update-state.json) keeps it as "flavour":"friends".
     */
    record Manifest(String version, String date, String notes, String url, long size, String sha256, String signature, boolean friends) {
        Manifest(String version, String date, String notes, String url, long size, String sha256, String signature) {
            this(version, date, notes, url, size, sha256, signature, false);
        }

        JsonObject json() {
            JsonObject o = new JsonObject();
            o.addProperty("version", version);
            o.addProperty("date", date);
            o.addProperty("notes", notes);
            o.addProperty("url", url);
            o.addProperty("size", size);
            o.addProperty("sha256", sha256);
            o.addProperty("signature", signature);
            if (friends) o.addProperty("flavour", "friends");
            return o;
        }
    }

    /**
     * 2026-12-17: the release has no friends build (latest.json without a "friends" entry) and this app is the friends
     * build: it is never swapped for the public build (that would switch online play off without a word).
     */
    static final class NoFriendsBuild extends NotAvailable {
        NoFriendsBuild(String version) { super("latest.json for " + version + " has no friends build"); }
    }

    /** 2026-12-20 Mac app: a release without a Mac build (its latest.json has no "mac" entry) is not offered on the Mac. */
    static final class NoMacBuild extends NotAvailable {
        NoMacBuild(String version) { super("latest.json for " + version + " has no Mac build"); }
    }

    /** This app's flavour: true = the friends build (release.properties online=on in bridge.jar). */
    static boolean friendsBuild() { return "friends".equals(Release.flavour()); }

    /**
     * 2026-12-20 Mac app: the Mac build checks for new versions like the zip does (latest.json, signature checked), but
     * does not install them itself: a new Proliferate.app comes from the download page (an app bundle replaced in
     * place would break macOS's checks on it). Settings shows "Get the new version" instead of Download / Restart.
     */
    static boolean manualInstall() {
        String forced = System.getProperty("proliferate.updatePlatform");   // tests: "mac" or "zip" on any system
        if (forced != null) return forced.equals("mac");
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("mac");
    }

    /** Where the Mac build sends you for a new version. */
    static final String DOWNLOAD_PAGE = "https://proliferatemtg.com/download/";

    /** Parses latest.json for this app's own flavour (see the two-argument form). */
    static Manifest parseManifest(String text) throws IOException {
        return parseManifest(text, friendsBuild());
    }

    /**
     * Parses and sanity-checks latest.json (not the signature: see Release.verify). Throws with a plain reason.
     * 2026-12-17 build flavour: the updater keeps the build's flavour. The public build takes the top-level
     * url / size / sha256 / signature (the public zip) and refuses an entry marked "flavour":"friends". The friends
     * build (friends = true) takes the optional "friends":{"url","size","sha256","signature"} entry (the friends zip,
     * signed the same way: version + its own SHA-256), or a stored entry marked "flavour":"friends"; a latest.json
     * without one throws NoFriendsBuild (Settings then says to get the new friends build from whoever shared it).
     */
    static Manifest parseManifest(String text, boolean friends) throws IOException {
        JsonObject o;
        try {
            JsonElement e = JsonParser.parseString(text);
            if (!e.isJsonObject()) throw new IOException("latest.json is not a JSON object");
            o = e.getAsJsonObject();
        } catch (RuntimeException e) {
            throw new IOException("latest.json is not valid JSON");
        }
        String version = str(o, "version");
        if (version != null && (version.startsWith("v") || version.startsWith("V"))) version = version.substring(1);
        if (!Release.validVersion(version)) throw new IOException("latest.json has no valid version");
        JsonObject src = o;   // 2026-12-17: where this flavour's zip is described
        boolean storedFriends = "friends".equals(str(o, "flavour"));
        if (friends) {
            if (o.has("friends") && o.get("friends").isJsonObject()) src = o.getAsJsonObject("friends");
            else if (!storedFriends) throw new NoFriendsBuild(version);
        } else if (storedFriends) {
            throw new IOException("latest.json describes a friends build, not this public build");
        }
        // 2026-12-20 Mac app: the Mac reads only the "mac" entry ({url, size, sha256, signature} of the .dmg, signed like
        // the zip), or a stored entry marked "platform":"mac"; never the Windows zip at the top level
        if (manualInstall()) {
            if (o.has("mac") && o.get("mac").isJsonObject()) src = o.getAsJsonObject("mac");
            else if (!"mac".equals(str(o, "platform"))) throw new NoMacBuild(version);
        }
        String url = str(src, "url"), sha = str(src, "sha256"), sig = str(src, "signature");
        // https only (plain http just for a test server on this computer; the signature protects the file either way)
        if (url == null || !(url.startsWith("https://") || url.startsWith("http://127.0.0.1:") || url.startsWith("http://localhost:"))) {
            throw new IOException("latest.json has no https download url");
        }
        if (sha == null || !SHA256.matcher(sha).matches()) throw new IOException("latest.json has no valid sha256");
        if (sig == null || sig.isBlank()) throw new IOException("latest.json is not signed");
        long size;
        try {
            size = src.get("size").getAsLong();
        } catch (RuntimeException e) {
            throw new IOException("latest.json has no size");
        }
        if (size <= 0 || size > MAX_ZIP) throw new IOException("latest.json has an impossible size: " + size);
        String notes = str(o, "notes");
        return new Manifest(version, str(o, "date"), notes == null ? "" : notes, url, size, sha.toLowerCase(Locale.ROOT), sig.trim(), friends);
    }

    static String str(JsonObject o, String k) {
        return o != null && o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : null;
    }

    // ------------------------------------------------------------------ app update state (one at a time)

    /** idle, checking, notConfigured, notAvailable, offline, untrusted, upToDate, available, downloading, verified,
     *  ready, applying, error */
    static volatile String state = "idle";
    static volatile String message = "";
    static volatile Manifest latest;
    static volatile long downloadDone, downloadTotal;
    static volatile String lastCheck;
    private static final Object LOCK = new Object();
    private static volatile boolean busy;

    static void loadState() {
        JsonObject s = readJson(stateFile());
        lastCheck = str(s, "lastCheck");
        try {
            if (s.has("latest")) latest = parseManifest(s.get("latest").toString());
        } catch (IOException e) {
            latest = null;
        }
        Release.Config c = Release.config();
        if (!c.configured()) {
            state = "notConfigured";
            message = "Updates not set up yet.";
            return;
        }
        String outcome = str(s, "outcome");
        if (latest != null && Release.isNewer(latest.version, Release.current())) {
            state = "available";
            message = "Proliferate " + latest.version + " is available.";
            Path root = packagedRoot();
            if (root != null && stagedVersion(root) != null && stagedVersion(root).equals(latest.version)) {
                state = "ready";
                message = "Proliferate " + latest.version + " is ready. Restart to update.";
            }
        } else if (outcome != null) {
            state = outcome.equals("available") ? "upToDate" : outcome;
            message = messageFor(state);
        }
    }

    static String messageFor(String st) {
        return switch (st) {
            case "notConfigured" -> "Updates not set up yet.";
            case "notAvailable" -> "Updates not available yet.";
            case "friendsManual" -> "This is the friends build (online play on). A new version is installed by hand: get the new friends build from whoever shared it with you. Automatic updates install only a friends build.";
            case "offline" -> "Could not reach the update server; Proliferate tries again at the next start.";
            case "untrusted" -> "The update information did not pass the signature check, so it was ignored.";
            case "upToDate" -> "You have the latest version.";
            case "store" -> "This copy came from the Microsoft Store, which installs Proliferate's updates for you.";
            default -> "";
        };
    }

    /** The version waiting in <root>/.update-new (complete and newer than this one), or null. */
    static String stagedVersion(Path root) {
        Path dir = root.resolve(Updater.NEW_DIR);
        Properties p = Updater.readProps(dir.resolve(Updater.INFO));
        String v = p.getProperty("version");
        if (v == null || Updater.checkNew(dir) != null || !Release.isNewer(v, Release.current())) return null;
        return v;
    }

    /** Fetches latest.json (direct link, then the GitHub API). Sets state; persists the time unless offline. */
    static void check() { check(false); }

    /**
     * quiet = the daily check while an update is already waiting ("ready"): only a newer version than the waiting one changes
     * anything (0.3.3: the check stopped as soon as one was waiting); a failed or empty answer leaves the waiting one on offer.
     */
    static void check(boolean quiet) {
        if (Release.storeBuild()) {   // 2026-12-18: the Microsoft Store installs this build's updates
            state = "store";
            message = messageFor("store");
            return;
        }
        Release.Config c = Release.config();
        if (c.notReady() != null) {
            state = "notConfigured";
            message = "Updates not set up yet.";
            return;
        }
        synchronized (LOCK) {
            if (busy) return;
            busy = true;
        }
        String before = state;
        boolean keep = quiet && before.equals("ready");
        if (!keep) state = "checking";
        try {
            if (keep) {
                checkForNewer(c);
                return;
            }
            Manifest m;
            try {
                m = fetchManifest(c);
            } catch (NoFriendsBuild e) {   // 2026-12-17: the friends build never turns into the public one by itself
                finishCheck("friendsManual", null, e.getMessage());
                return;
            } catch (NoMacBuild e) {   // 2026-12-20 Mac app: a Windows-only release: nothing newer for this Mac
                finishCheck("upToDate", null, e.getMessage());
                return;
            } catch (NotAvailable e) {
                finishCheck("notAvailable", null, e.getMessage());
                return;
            } catch (IOException | InterruptedException | RuntimeException e) {   // 0.3.3: + an answer that is not JSON (a blocked or filtered GitHub): it said "Checking..." for ever
                System.out.println("[update] check failed (offline?): " + e);
                if (latest != null && Release.isNewer(latest.version, Release.current())) {   // keep offering what we already know
                    state = before.equals("ready") ? "ready" : "available";
                    message = "Proliferate " + latest.version + (state.equals("ready") ? " is ready. Restart to update." : " is available.");
                } else {
                    state = "offline";
                    message = messageFor("offline");
                }
                return;
            }
            if (!Release.verify(c.publicKey(), m.version, m.sha256, m.signature)) {
                System.out.println("[update] latest.json for " + m.version + " has a bad signature; ignored.");
                finishCheck("untrusted", null, null);
                return;
            }
            finishCheck(Release.isNewer(m.version, Release.current()) ? "available" : "upToDate", m, null);
        } finally {
            busy = false;
        }
    }

    /** See check(quiet): a newer version than the one that waits is offered instead of it; anything else changes nothing. */
    private static void checkForNewer(Release.Config c) {
        Manifest m;
        try {
            m = fetchManifest(c);
        } catch (IOException | InterruptedException | RuntimeException e) {
            System.out.println("[update] daily check: " + e);
            return;
        }
        Manifest waiting = latest;
        if (!state.equals("ready")) return;   // "Restart to update" was pressed meanwhile
        if (waiting != null && Release.isNewer(m.version, waiting.version) && Release.verify(c.publicKey(), m.version, m.sha256, m.signature)) {
            finishCheck("available", m, null);
            return;
        }
        lastCheck = Instant.now().toString();
        JsonObject s = readJson(stateFile());
        s.addProperty("lastCheck", lastCheck);
        writeJson(stateFile(), s);
    }

    private static void finishCheck(String outcome, Manifest m, String detail) {
        lastCheck = Instant.now().toString();
        JsonObject s = readJson(stateFile());
        s.addProperty("lastCheck", lastCheck);
        s.addProperty("outcome", outcome);
        if (m != null) {
            JsonObject stored = m.json();
            if (manualInstall()) stored.addProperty("platform", "mac");   // 2026-12-20 Mac app: read back by parseManifest
            s.add("latest", stored);
        }
        else if (!outcome.equals("upToDate")) s.remove("latest");
        writeJson(stateFile(), s);
        latest = outcome.equals("available") ? m : null;
        Path root = packagedRoot();
        if (outcome.equals("available") && root != null && m.version.equals(stagedVersion(root))) {
            state = "ready";
            message = "Proliferate " + m.version + " is ready. Restart to update.";
        } else {
            state = outcome;
            message = outcome.equals("available") ? "Proliferate " + m.version + " is available." : messageFor(outcome);
        }
        if (detail != null) System.out.println("[update] " + detail);
    }

    /** "No release that everyone can download": private repository, no release yet, or no latest.json in it. */
    static class NotAvailable extends IOException {   // 2026-12-17: not final (NoFriendsBuild)
        NotAvailable(String m) { super(m); }
    }

    static Manifest fetchManifest(Release.Config c) throws IOException, InterruptedException {
        Got r = get(c.latestJsonUrl());
        if (r.statusCode() == 200) return parseManifest(new String(r.body(), StandardCharsets.UTF_8));
        if (c.manifestUrl() != null || (r.statusCode() != 404 && r.statusCode() != 403)) {
            if (r.statusCode() == 404) throw new NotAvailable("no latest.json at " + c.latestJsonUrl());
            throw new IOException("HTTP " + r.statusCode() + " for " + c.latestJsonUrl());
        }
        // fallback: the GitHub API's latest release, then its latest.json asset
        Got api = get(c.apiLatestUrl());
        if (api.statusCode() == 404) throw new NotAvailable("no public release in " + c.repo() + " (private repository or nothing released yet)");
        if (api.statusCode() != 200) throw new IOException("GitHub API answered " + api.statusCode());
        String u = latestJsonAsset(new String(api.body(), StandardCharsets.UTF_8));
        if (u == null) throw new NotAvailable("the latest release of " + c.repo() + " has no latest.json");
        Got m = get(u);
        if (m.statusCode() == 200) return parseManifest(new String(m.body(), StandardCharsets.UTF_8));
        throw new NotAvailable("latest.json asset answered " + m.statusCode());
    }

    /** latest.json's address in the GitHub API's answer, or null. 0.3.3: an answer that is not that JSON (a web page from
     *  a filter) is an IOException like being offline; it used to leave the state at "Checking..." for ever. */
    static String latestJsonAsset(String answer) throws IOException {
        try {
            JsonObject rel = JsonParser.parseString(answer).getAsJsonObject();
            if (rel.has("assets")) for (JsonElement a : rel.getAsJsonArray("assets")) {
                JsonObject asset = a.getAsJsonObject();
                if (!"latest.json".equals(str(asset, "name"))) continue;
                String u = str(asset, "browser_download_url");
                return u == null || !u.startsWith("https://") ? null : u;
            }
            return null;
        } catch (RuntimeException e) {
            throw new IOException("GitHub's answer is not a release description: " + e.getMessage());
        }
    }

    /** R21 android: a small answer read whole (status + body). */
    private record Got(int statusCode, byte[] body) { }

    private static Got get(String url) throws IOException, InterruptedException {
        Net.Response r = HTTP.send(Net.Request.get(url).timeout(Duration.ofSeconds(30))
                .header("User-Agent", USER_AGENT).header("Accept", "application/json, application/octet-stream"));
        return new Got(r.statusCode(), r.bytes(1 << 20));   // manifests are small: 1 MB is plenty
    }

    // ------------------------------------------------------------------ download, verify, extract

    /** Downloads m's zip into dir, checking size, SHA-256 and the signature. Returns the verified zip; deletes it on any mismatch. */
    static Path downloadVerified(Manifest m, String publicKey, Path dir) throws IOException, InterruptedException {
        if (!Release.verify(publicKey, m.version, m.sha256, m.signature)) throw new IOException("the update's signature is not valid");
        Files.createDirectories(dir);
        Path part = dir.resolve("Proliferate-" + m.version + "-windows.zip.part");
        Path zip = dir.resolve("Proliferate-" + m.version + "-windows.zip");
        Files.deleteIfExists(part);
        downloadDone = 0;
        downloadTotal = m.size;
        Net.Response r = HTTP.send(Net.Request.get(m.url).timeout(Duration.ofMinutes(60)).header("User-Agent", USER_AGENT));
        if (r.statusCode() != 200) {
            r.body().close();
            throw new IOException("the download answered HTTP " + r.statusCode());
        }
        MessageDigest md;
        try {
            md = MessageDigest.getInstance("SHA-256");
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        try (InputStream in = r.body(); OutputStream out = Files.newOutputStream(part)) {
            byte[] buf = new byte[1 << 16];
            long n = 0;
            for (int k; (k = in.read(buf)) > 0; ) {
                n += k;
                if (n > m.size) throw new IOException("the download is larger than announced");
                md.update(buf, 0, k);
                out.write(buf, 0, k);
                downloadDone = n;
            }
            if (n != m.size) throw new IOException("the download stopped early (" + n + " of " + m.size + " bytes)");
        } catch (IOException e) {
            Files.deleteIfExists(part);
            throw e;
        }
        String sha = Release.hex(md.digest());
        if (!sha.equalsIgnoreCase(m.sha256) || !Release.verify(publicKey, m.version, sha, m.signature)) {
            Files.deleteIfExists(part);
            throw new IOException("the downloaded file does not match its signature (SHA-256 " + sha.substring(0, 12) + "...), so it was deleted");
        }
        Files.move(part, zip, StandardCopyOption.REPLACE_EXISTING);
        return zip;
    }

    /**
     * Extracts the release zip (one top folder "Proliferate/", as package-app.ps1 -Zip makes it; backslash names from
     * Windows PowerShell's Compress-Archive are accepted) into root/.update-new and checks it is complete.
     */
    static void extract(Path zip, Path root, String version, String sha) throws IOException {
        Path dir = root.resolve(Updater.NEW_DIR).toAbsolutePath().normalize();
        Updater.deleteTree(dir);
        Files.createDirectories(dir);
        try (ZipInputStream in = new ZipInputStream(Files.newInputStream(zip))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                String name = e.getName().replace('\\', '/');
                while (name.startsWith("/")) name = name.substring(1);
                if (name.startsWith("Proliferate/")) name = name.substring("Proliferate/".length());
                if (name.isEmpty()) continue;
                if (name.contains(":") || List.of(name.split("/")).contains("..")) throw new IOException("the update contains an unsafe path: " + e.getName());
                Path out = dir.resolve(name).normalize();
                if (!out.startsWith(dir)) throw new IOException("the update contains an unsafe path: " + e.getName());
                if (e.isDirectory() || name.endsWith("/")) Files.createDirectories(out);
                else {
                    Files.createDirectories(out.getParent());
                    Files.copy(in, out, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        } catch (IOException | RuntimeException e) {
            // R14 release: a full disk or a bad zip must not leave a half-unpacked .update-new (hundreds of MB) behind
            try {
                Updater.deleteTree(dir);
            } catch (IOException ignored) {
                // best effort
            }
            throw e;
        }
        String bad = Updater.checkNew(dir);
        if (bad != null) {
            Updater.deleteTree(dir);
            throw new IOException(bad);
        }
        Properties p = new Properties();
        p.setProperty("version", version);
        p.setProperty("sha256", sha);
        p.setProperty("from", Release.current());
        p.setProperty("extractedAt", Instant.now().toString());
        Updater.writeProps(dir.resolve(Updater.INFO), p);
    }

    /**
     * 0.3.3 (IN-3): app.freeBytes for the page's "not enough disk space" before the download. Left out when it can't be read or
     * is 0 (File.getUsableSpace says 0 on an error too). The zip and the updater's copy go to the data folder, the unpacked
     * version into the install folder: on two drives, the tighter one counts, with app.needBytes = what goes on that one.
     */
    static void space(JsonObject app, Path root, Path updates, long zip) {
        try {
            Path a = existing(root), b = existing(updates);
            boolean same = a != null && b != null && Files.getFileStore(a).equals(Files.getFileStore(b));
            space(app, a == null ? 0 : a.toFile().getUsableSpace(), b == null ? 0 : b.toFile().getUsableSpace(), same, zip);
        } catch (IOException | RuntimeException e) {
            // not known: the page asks nothing
        }
    }

    static void space(JsonObject app, long atRoot, long atUpdates, boolean same, long zip) {
        if (atRoot <= 0 || atUpdates <= 0) return;
        if (same) {
            app.addProperty("freeBytes", atRoot);   // needBytes: the page's own rule (everything on one drive)
            return;
        }
        if (zip <= 0) {
            app.addProperty("freeBytes", Math.min(atRoot, atUpdates));
            return;
        }
        // 0.3.2: zip 119 MB, unpacked about 250, the updater's copy 116; and 50 MB to spare
        long needRoot = zip * 22 / 10 + (50L << 20), needUpdates = zip * 2 + (50L << 20);
        boolean rootTighter = atRoot - needRoot <= atUpdates - needUpdates;
        app.addProperty("freeBytes", rootTighter ? atRoot : atUpdates);
        app.addProperty("needBytes", rootTighter ? needRoot : needUpdates);
    }

    /** The folder itself, or the nearest one above it that is there. */
    private static Path existing(Path p) {
        for (Path q = p.toAbsolutePath(); q != null; q = q.getParent()) if (Files.isDirectory(q)) return q;
        return null;
    }

    /** Why this install folder cannot be updated, or null when it can be written. */
    static String cannotUpdateHere(Path root) {
        Path probe = root.resolve(".write-test");
        try {
            Files.writeString(probe, "x");
            Files.delete(probe);
            return null;
        } catch (IOException e) {
            return "Proliferate cannot write to its folder (" + root + "), so it cannot update itself there. "
                    + "Download the new zip from the releases page and unzip it instead.";
        }
    }

    /** 0.3.3: a download or unpacking error in words ("closed" and a bare path said nothing). */
    static String plain(Throwable e, Path folder) {
        String m = e.getMessage() == null ? "" : e.getMessage();
        if (ProliferateMain.diskFull(folder) || m.matches("(?is).*(not enough space|no space left).*")) return "the disk is full (about 500 MB are needed)";
        if (e instanceof java.nio.file.FileSystemException f)
            return e instanceof java.nio.file.AccessDeniedException ? "Proliferate cannot write to " + f.getFile() : Updater.reason(f) + " (" + f.getFile() + ")";
        if (e instanceof java.net.UnknownHostException || e instanceof java.net.SocketException || e.getClass().getSimpleName().matches("HttpTimeoutException|HttpConnectTimeoutException")
                || e instanceof java.io.EOFException
                || m.matches("(?is)closed|.*(connection reset|connection (was )?closed|forcibly closed|connection aborted|GOAWAY|timed out|EOF reached|end of (file|stream)|premature|stopped early|stream .*(reset|cancel)).*"))
            return "the connection was lost";
        return m.isEmpty() ? e.toString() : m;
    }

    static void startDownload() {
        if (Release.storeBuild()) throw new IllegalStateException(messageFor("store"));
        if (manualInstall()) throw new IllegalStateException("Get the new version from " + DOWNLOAD_PAGE + " (the Mac app is replaced, not updated in place).");
        Manifest m = latest;
        Release.Config c = Release.config();
        if (m == null || !Release.isNewer(m.version, Release.current())) throw new IllegalStateException("No newer version to download. Check for updates first.");
        Path here = packagedRoot();   // 0.3.3: tested before the 119 MB download, not only when it is installed
        String no = here == null ? null : cannotUpdateHere(here);
        if (no != null) throw new IllegalStateException(no);
        synchronized (LOCK) {
            if (busy) throw new IllegalStateException("An update check or download is already running.");
            busy = true;
        }
        state = "downloading";
        message = "Downloading Proliferate " + m.version + "...";
        Thread t = new Thread(() -> {
            Path zip = null;
            try {
                zip = downloadVerified(m, c.publicKey(), Release.updatesDir());
                Path root = packagedRoot();
                if (root == null) {
                    state = "verified";
                    message = "Proliferate " + m.version + " was downloaded and verified (" + zip + "). Installing works in the packaged app only.";
                    return;
                }
                message = "Unpacking Proliferate " + m.version + "...";
                extract(zip, root, m.version, m.sha256);
                try {
                    Files.deleteIfExists(zip);
                } catch (IOException held) {
                    // still open in a virus scanner: tidy() deletes it at a later start
                }   // the unpacked copy in .update-new is what gets installed
                state = "ready";
                message = "Proliferate " + m.version + " is ready. Restart to update.";
            } catch (Throwable e) {
                Path root = packagedRoot();
                String why = plain(e, zip != null && root != null ? root : Release.updatesDir());   // before the clean-up frees the disk
                try {
                    if (zip != null) Files.deleteIfExists(zip);   // 0.3.3: 119 MB stayed after an unpacking that failed
                } catch (IOException left) {
                    // tidy() tries again at a later start
                }
                state = "error";
                message = "The update was not installed: " + why + ". Nothing was changed.";
                System.out.println("[update] " + message);
            } finally {
                busy = false;
            }
        }, "app-update-download");
        t.setDaemon(true);
        t.start();
    }

    /** "Restart to update": starts the Updater from a copy of the runtime, then quit (stops the game) ends this server. */
    static synchronized JsonObject apply(Runnable quit) throws IOException {
        if (Release.storeBuild()) return AppServer.error(messageFor("store"));
        if (manualInstall()) return AppServer.error("Get the new version from " + DOWNLOAD_PAGE + ".");
        Path root = packagedRoot();
        if (root == null) return AppServer.error("Installing updates works in the packaged app only.");
        String v = stagedVersion(root);
        if (v == null) return AppServer.error("No downloaded update is ready. Download it first.");
        String no = cannotUpdateHere(root);
        if (no != null) return AppServer.error(no);
        Path upd = Release.updatesDir(), helper = helperDir(root, upd);
        if (!Files.isDirectory(root.resolve("runtime")) || !Files.isRegularFile(root.resolve("app/bridge.jar"))) {
            return AppServer.error("This Proliferate folder is incomplete (no runtime or app\\bridge.jar), so it cannot update itself. "
                    + "Download the new zip from the releases page and unzip it instead.");
        }
        try {
            Updater.deleteTree(helper);
            Updater.copyTree(root.resolve("runtime"), helper.resolve("runtime"));
            Files.copy(root.resolve("app/bridge.jar"), helper.resolve("bridge.jar"), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            String why = plain(e, upd);
            try {
                Updater.deleteTree(helper);   // 0.3.3: a full disk kept up to 116 MB of a half copy
            } catch (IOException left) {
                // tidy() tries again at a later start
            }
            return AppServer.error("Could not prepare the updater: " + why + ". Nothing was changed.");
        }
        Path java = helper.resolve("runtime/bin/java.exe");
        if (!Files.exists(java)) java = helper.resolve("runtime/bin/java");
        // 0.3.3 (lifecycle audit): the class path goes as it is (java.exe can read it, see helperDir); every other path with
        // letters outside the code page (a user name like "Paweł") goes by environment (ArgsEnv)
        List<String> cmd = new ArrayList<>(List.of(java.toString(), "-cp", helper.resolve("bridge.jar").toString(), "mtgar.bridge.Updater",
                "--root", root.toString(), "--port", String.valueOf(port), "--from", Release.current(), "--to", v,
                "--result", Release.resultFile().toString(), "--log", upd.resolve("updater.log").toString(),
                "--wait-pid", String.valueOf(ProcessHandle.current().pid())));
        String sockets = System.getProperty(ProliferateMain.SOCKET_DIR_PROPERTY);   // 0.3.3 (issue #5): the updater checks the new version over HTTP
        if (sockets != null) cmd.add(1, "-D" + ProliferateMain.SOCKET_DIR_PROPERTY + "=" + sockets);
        String launcher = System.getProperty("proliferate.launcherPid");
        if (launcher != null && launcher.matches("\\d+")) cmd.addAll(List.of("--wait-pid", launcher));
        Files.deleteIfExists(Release.resultFile());
        Files.deleteIfExists(root.resolve(Updater.JOURNAL + ".pid"));   // a stopped updater's: updaterStarted waits for the new one
        ProcessBuilder upb = new ProcessBuilder();
        upb.command(ArgsEnv.wrap(cmd, upb.environment()));
        Process updater = upb.directory(upd.toFile()).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        if (!updaterStarted(updater, root, 30_000)) {
            return AppServer.error("The updater could not start on this PC, so nothing was changed. "
                    + "Download the new zip from the releases page and unzip it instead.");
        }
        state = "applying";
        message = "Restarting to update to " + v + "...";
        Thread q = new Thread(() -> {
            try {
                Thread.sleep(800);   // let the answer reach the page
                quit.run();
            } catch (Throwable e) {
                // exiting anyway
            } finally {
                System.out.println("[update] restarting to install " + v);
                System.exit(0);
            }
        }, "app-update-quit");
        q.start();
        JsonObject o = new JsonObject();
        o.addProperty("ok", true);
        o.addProperty("restarting", true);
        o.addProperty("version", v);
        return o;
    }

    /**
     * 0.3.3 (lifecycle audit): where the updater's copy of the runtime goes: %LOCALAPPDATA%\\Proliferate\\updates\\updater as
     * before, unless java.exe cannot start from there (a Windows user name outside the code page: "could not find
     * java.dll"; the app then closed for the update and never came back). Then it goes into the install folder, where
     * this server's own Java runs. Tidied at a later start (tidy).
     */
    static Path helperDir(Path root, Path updates) {
        Path usual = updates.resolve("updater");
        return ArgsEnv.javaCanRead(usual) ? usual : root.resolve(Updater.HELPER_DIR);
    }

    /**
     * The updater runs once it has written its process id into the install folder (Updater.main, before it waits for this
     * server to end). False = it ended without getting that far: the app must then stay open. Still starting after millis
     * (a slow PC): true, as before this check.
     */
    static boolean updaterStarted(Process p, Path root, long millis) {
        long until = System.currentTimeMillis() + millis;
        try {
            while (System.currentTimeMillis() < until) {
                if (String.valueOf(p.pid()).equals(Updater.readProps(root.resolve(Updater.JOURNAL + ".pid")).getProperty("pid"))) return true;
                if (p.waitFor(100, java.util.concurrent.TimeUnit.MILLISECONDS)) return false;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return p.isAlive();
    }

    /**
     * 0.3.3 (lifecycle audit): deletes what a finished update leaves behind and nothing uses again: the updater's copy of
     * the runtime (~116 MB) and a version that was rolled back (.update-failed, ~250 MB; its logs stay, for a report).
     * Never previous-version\\, a waiting update, or anything while an updater works. A folder still in use cannot be
     * renamed, so it is left whole for a later start.
     */
    static synchronized void tidy(Path root, Path updates) throws IOException {
        if ("applying".equals(state) || Files.exists(root.resolve(Updater.JOURNAL)) || Updater.working(root)) return;
        for (Path helper : List.of(updates.resolve("updater"), root.resolve(Updater.HELPER_DIR))) {
            Path old = helper.resolveSibling(helper.getFileName() + ".old");
            try {
                Updater.deleteTree(old);
                if (!Files.isDirectory(helper)) continue;
                Files.move(helper, old);
                Updater.deleteTree(old);
                System.out.println("[update] removed " + helper);
            } catch (IOException e) {
                System.out.println("[update] left " + helper + " for later: " + e);
            }
        }
        tidyDownloads(root, updates);
        Path failed = root.resolve(Updater.FAILED_DIR);
        if (!Files.isDirectory(failed)) return;
        for (String item : Updater.PROGRAM) {
            if (!item.equals("home")) Updater.deleteTree(failed.resolve(item));
        }
        for (String item : List.of("web", "forge-run", "decks-seed")) Updater.deleteTree(failed.resolve("home").resolve(item));
        try {
            Files.deleteIfExists(failed);   // 0.3.3: only when nothing is left in it
        } catch (IOException notEmpty) {
            // logs stay
        }
    }

    /**
     * 0.3.3: what a download that never finished leaves: a .part or .zip in the updates folder (the app was closed while it
     * downloaded or unpacked) and a .update-new that is incomplete, or not newer than this version (unzipped by hand
     * meanwhile). Not while a check or a download runs: the leftovers are renamed under the same lock, then deleted.
     */
    private static void tidyDownloads(Path root, Path updates) {
        List<Path> gone = new ArrayList<>();
        Path old = root.resolve(Updater.NEW_DIR + ".old");
        synchronized (LOCK) {
            if (busy) return;
            try {
                Path waiting = root.resolve(Updater.NEW_DIR);
                Updater.deleteTree(old);
                if (Files.isDirectory(waiting) && stagedVersion(root) == null) {
                    Files.move(waiting, old);
                    gone.add(old);
                }
            } catch (IOException e) {
                System.out.println("[update] left " + Updater.NEW_DIR + " for later: " + e);
            }
            try (java.nio.file.DirectoryStream<Path> s = Files.isDirectory(updates) ? Files.newDirectoryStream(updates, "Proliferate-*-windows.{zip,zip.part}") : null) {
                if (s != null) for (Path p : s) {
                    Files.deleteIfExists(p);
                    System.out.println("[update] removed " + p);
                }
            } catch (IOException | java.nio.file.DirectoryIteratorException e) {
                System.out.println("[update] left a download for later: " + e);
            }
        }
        for (Path p : gone) {
            try {
                Updater.deleteTree(p);
                System.out.println("[update] removed an unfinished or old " + Updater.NEW_DIR);
            } catch (IOException e) {
                System.out.println("[update] left " + p + " for later: " + e);
            }
        }
    }

    // ------------------------------------------------------------------ card updates of an older version

    /** In forge-run: the version whose start last looked after the old card-update files (dropOldCardState). */
    static final String CARDS_STAMP = "cards-of-version.txt";

    /** First thing at a start, before Forge opens the card zips: old card-update files away, then a staged update goes in. */
    static void cardsAtStart(Path run, java.util.function.Consumer<String> log) {
        if (packagedRoot() == null || dropOldCardState(run, Release.current(), log)) CardSync.applyPending(run, log);
    }

    /**
     * 0.3.3: a new version unzipped over the old folder (the README's "Updating by hand") brings a new card zip, but what the
     * old version had staged or backed up stays, and each holds the old version's WHOLE card zip: the staged one replaced the
     * new zip at the first start, Undo did later. So once per version: staged and loose files go (they are downloads); backups\\
     * gets another name, where Undo does not look (it may hold cards someone added by hand). Each step on its own; if one
     * fails, the next start tries again.
     * What this version staged itself always stays (CardSync writes "app" into apply.json; the old ones have none): a step
     * that keeps failing does not stop it, and an old update staged after going back and forth between versions still goes.
     *
     * @return false when an old staged update is still there: it must not be applied
     */
    static boolean dropOldCardState(Path run, String version, java.util.function.Consumer<String> log) {
        Path stamp = run.resolve(CARDS_STAMP), staged = run.resolve("cardsync-pending/apply.json");
        boolean waiting = Files.exists(staged), own = waiting && version.equals(str(readJson(staged), "app"));
        try {
            if ((own || !waiting) && Files.exists(stamp) && version.equals(Files.readString(stamp).trim())) return true;
        } catch (IOException e) {
            log.accept("Card updates: could not read " + stamp + ": " + e);
        }
        boolean ok = true;
        // apply.json first: without it nothing is applied, even when the rest of the folder is in use
        for (String old : own ? List.<String>of() : List.of("cardsync-pending/apply.json", "cardsync-pending", "cardsync-staging", "res/cardsfolder/" + CardSync.OVERLAY,
                "res/tokenscripts/" + CardSync.OVERLAY, "cardsync-auto.json", "res/cardsync-check.json")) {   // the last two: what the old version's check found (Settings said "up to date")
            Path p = run.resolve(old);
            try {
                if (!Files.exists(p)) continue;
                Updater.deleteTree(p);
                log.accept("Card updates: removed " + old + " of an older version.");
            } catch (IOException | RuntimeException e) {
                ok = false;
                log.accept("Card updates: could not remove " + old + " of an older version: " + e);
            }
        }
        Path backups = run.resolve("backups");
        try {
            if (Files.isDirectory(backups)) {
                Path to = run.resolve("cards-before-" + version);
                for (int i = 2; Files.exists(to); i++) to = run.resolve("cards-before-" + version + "-" + i);
                Files.move(backups, to);
                log.accept("Card updates: the backups of an older version are now in " + to.getFileName() + ".");
            }
        } catch (IOException | RuntimeException e) {
            ok = false;
            log.accept("Card updates: could not rename the backups of an older version: " + e);
        }
        try {
            if (ok) Files.writeString(stamp, version);
        } catch (IOException e) {
            log.accept("Card updates: could not write " + stamp + ": " + e);
        }
        return own || !Files.exists(staged);
    }

    // ------------------------------------------------------------------ automatic card updates

    static Path cardAutoFile() { return CardSync.shared().run.resolve("cardsync-auto.json"); }
    static volatile String cardsState = "idle";   // idle, checking, offline, done, installing
    static volatile String cardsError;

    /** Card scripts the last update left out (most need a newer engine): they are not counted in the notice, or it
     *  would offer the same unusable scripts every day. They are still tried whenever an update installs.
     *  0.3.3: not the ones whose download failed: those are offered again. */
    static Set<String> needsNewerEngine(JsonObject manifest) {
        Set<String> out = new HashSet<>();
        JsonObject last = CardSync.obj(manifest, "lastUpdate");
        if (last.has("failed")) for (JsonElement e : last.getAsJsonArray("failed")) {
            JsonObject f = e.getAsJsonObject();
            if (str(f, "file") != null && !String.valueOf(str(f, "error")).startsWith("download failed")) out.add(str(f, "file"));
        }
        return out;
    }

    /** Runs CardSync's check (force = ignore the 24 h limit); saves what is worth offering in cardsync-auto.json. */
    static void checkCards(boolean force) {
        CardSync cs = CardSync.shared();
        JsonObject auto = readJson(cardAutoFile());
        Long at = auto.has("checkedAtMs") ? auto.get("checkedAtMs").getAsLong() : null;
        if (!force && at != null && System.currentTimeMillis() - at < DAY_MS) {
            maybeAutoInstall();
            return;
        }
        if (!Files.isRegularFile(cs.cardZip())) return;   // not a Forge folder
        cardsState = "checking";
        try (CardSync.Lock l = cs.lock()) {
            if (l == null) {   // a card job is running (Settings or the command line): try again next start
                cardsState = "idle";
                return;
            }
            CardSync.Plan plan = cs.check(false, new CardSync.Progress());
            Set<String> skip = needsNewerEngine(cs.manifest());
            List<String> fresh = new ArrayList<>(), changed = new ArrayList<>();
            for (String k : plan.added.get(CardSync.Kind.CARD)) if (!skip.contains(k)) fresh.add(k);
            for (String k : plan.changed.get(CardSync.Kind.CARD)) if (!skip.contains(k)) changed.add(k);
            JsonObject o = new JsonObject();
            o.addProperty("checkedAtMs", System.currentTimeMillis());
            o.addProperty("checkedAt", Instant.now().toString());
            o.addProperty("upstreamCommit", plan.up.commit());
            o.addProperty("upstreamDate", plan.up.date());
            o.addProperty("newCards", fresh.size());
            o.addProperty("changedCards", changed.size());
            int other = plan.count(plan.added) + plan.count(plan.changed) - plan.added.get(CardSync.Kind.CARD).size() - plan.changed.get(CardSync.Kind.CARD).size();
            o.addProperty("otherFiles", other);
            o.add("sampleNew", cs.names(fresh, plan));
            writeJson(cardAutoFile(), o);
            cardsState = "done";
            cardsError = null;
            System.out.println("[update] card check: " + fresh.size() + " new, " + changed.size() + " changed cards (Forge " + plan.up.commit().substring(0, 10) + ")");
        } catch (Throwable e) {   // offline, rate limit, ...: quiet; the time is not saved, so the next start tries again
            cardsState = "offline";
            cardsError = e.getMessage() == null ? e.toString() : e.getMessage();
            System.out.println("[update] card check skipped: " + cardsError);
            return;
        }
        maybeAutoInstall();
    }

    /** With "Install new cards automatically" on: start CardSync's update when the last check found something. */
    static void maybeAutoInstall() {
        if (!autoInstallCards()) return;
        JsonObject c = cardsJson();
        if (!c.get("available").getAsBoolean()) return;
        JsonObject r = CardSync.start(CardSync.shared(), "update");
        if (r.has("ok") && r.get("ok").getAsBoolean()) {
            cardsState = "installing";
            System.out.println("[update] installing new cards automatically");
        }
    }

    /** What the shell needs for the card notice. */
    static JsonObject cardsJson() {
        CardSync cs = CardSync.shared();
        JsonObject auto = readJson(cardAutoFile());
        JsonObject st = cs.status();
        JsonObject o = new JsonObject();
        o.addProperty("autoInstall", autoInstallCards());
        String commit = str(auto, "upstreamCommit");
        int fresh = auto.has("newCards") ? auto.get("newCards").getAsInt() : 0, changed = auto.has("changedCards") ? auto.get("changedCards").getAsInt() : 0;
        o.addProperty("checkedAt", str(auto, "checkedAt"));
        o.addProperty("upstreamCommit", commit);
        o.addProperty("upstreamDate", str(auto, "upstreamDate"));
        o.addProperty("newCards", fresh);
        o.addProperty("changedCards", changed);
        o.add("sampleNew", auto.has("sampleNew") ? auto.get("sampleNew") : new JsonArray());
        boolean pending = st.get("pendingRestart").getAsBoolean();
        JsonObject staged = st.has("staged") ? st.getAsJsonObject("staged") : null;
        String stagedCommit = staged == null ? null : str(staged, "upstreamCommit");
        String installedCommit = str(st, "installedCommit");
        boolean installed = commit != null && (commit.equals(installedCommit) || commit.equals(stagedCommit));
        boolean jobRunning = false;
        // a card job of this session (Settings, the notice or the automatic install): CardSync keeps it in memory
        JsonObject job = jobJson();
        if (job != null) {
            jobRunning = job.get("running").getAsBoolean();
            o.add("job", job);
        }
        o.addProperty("installing", jobRunning && job != null && "update".equals(str(job, "kind")));
        // 2026-12-18 QA m1: "installing" stayed after the install had finished (Settings said so until a restart)
        if ("installing".equals(cardsState) && !jobRunning) cardsState = "done";
        o.addProperty("state", cardsState);
        o.addProperty("available", commit != null && fresh + changed > 0 && !installed && !pending && !jobRunning);
        o.addProperty("pendingRestart", pending);
        if (pending && staged != null && staged.has("lastUpdate")) {
            JsonObject lu = staged.getAsJsonObject("lastUpdate");
            o.addProperty("pendingCommit", stagedCommit);
            o.addProperty("pendingCards", lu.has("installed") ? lu.getAsJsonObject("installed").get("cards").getAsInt() : 0);
            o.addProperty("pendingNewCards", lu.has("newCards") ? lu.getAsJsonArray("newCards").size() : 0);
        }
        if (cardsError != null) o.addProperty("lastError", cardsError);
        return o;
    }

    private static JsonObject jobJson() {
        JsonObject s = CardSync.api(null, "/api/cards/status", "GET");
        return s != null && s.has("job") ? s.getAsJsonObject("job") : null;
    }

    // ------------------------------------------------------------------ background start + HTTP

    private static volatile boolean started;

    /** Called by TesterServer in app mode: loads the state, then (after a pause, so startup stays fast) checks both. */
    static void startBackground(int serverPort) {
        port = serverPort;
        if (started) return;
        started = true;
        loadState();
        Thread tidy = new Thread(() -> {
            try {
                Thread.sleep(60_000);   // an updater that just started this version is done by then
                Path root = packagedRoot();
                if (root != null) tidy(root, Release.updatesDir());
            } catch (Exception e) {
                System.out.println("[update] tidy: " + e);
            }
        }, "update-tidy");
        tidy.setDaemon(true);
        tidy.setPriority(Thread.MIN_PRIORITY);
        tidy.start();
        if (System.getenv("PROLIFERATE_NO_AUTO_UPDATE") != null) return;
        long delay = 45;
        try {
            delay = Long.parseLong(System.getenv().getOrDefault("PROLIFERATE_UPDATE_DELAY", "45").trim());
        } catch (NumberFormatException e) {
            // default
        }
        long wait = delay;
        Thread t = new Thread(() -> {
            try {
                Thread.sleep(wait * 1000);
                checkCards(false);
                while (Release.config().configured() && !Release.storeBuild()) {
                    if (dueForCheck()) check(true);
                    Thread.sleep(3600_000);
                }
            } catch (Throwable e) {
                System.out.println("[update] background check stopped: " + e);
            }
        }, "auto-update");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    static boolean dueForCheck() {
        if (state.equals("downloading")) return false;
        try {
            return lastCheck == null || System.currentTimeMillis() - Instant.parse(lastCheck).toEpochMilli() >= APP_CHECK_MS;
        } catch (RuntimeException e) {
            return true;
        }
    }

    static JsonObject status() {
        Release.Config c = Release.config();
        JsonObject o = new JsonObject();
        o.addProperty("ok", true);
        o.addProperty("version", Release.current());
        o.addProperty("flavour", Release.flavour());   // 2026-12-17: "public" | "friends"; an update keeps it
        o.addProperty("store", Release.storeBuild());   // 2026-12-18: updates come from the Microsoft Store
        o.addProperty("manual", manualInstall());   // 2026-12-20 Mac app: a new version comes from the download page
        if (manualInstall()) o.addProperty("downloadPage", DOWNLOAD_PAGE);
        o.addProperty("channel", c.channel());
        o.addProperty("repo", c.placeholder() ? null : c.repo());
        o.addProperty("releasesPage", c.releasesPage());
        o.addProperty("configured", c.configured());
        if (!c.configured()) o.addProperty("notConfiguredReason", c.notReady());
        Path root = packagedRoot();
        o.addProperty("packaged", packaged());
        JsonObject app = new JsonObject();
        app.addProperty("state", Release.storeBuild() ? "store" : state);
        app.addProperty("message", Release.storeBuild() ? messageFor("store") : message);
        app.addProperty("lastCheck", lastCheck);
        Manifest m = latest;
        if (m != null) {
            JsonObject l = new JsonObject();
            l.addProperty("version", m.version);
            l.addProperty("date", m.date);
            l.addProperty("notes", m.notes);
            l.addProperty("size", m.size);
            l.addProperty("sizeText", Release.mb(m.size));
            app.add("latest", l);
        }
        if (state.equals("downloading")) {
            app.addProperty("done", downloadDone);
            app.addProperty("total", downloadTotal);
        }
        app.addProperty("canApply", state.equals("ready") && root != null);
        if (root != null && !Release.storeBuild() && !manualInstall()) space(app, root, Release.updatesDir(), m == null ? 0 : m.size);
        Properties r = Updater.readProps(Release.resultFile());
        if (r.getProperty("id") != null) {
            JsonObject res = new JsonObject();
            for (String k : List.of("id", "from", "to", "at", "error")) if (r.getProperty(k) != null) res.addProperty(k, r.getProperty(k));
            res.addProperty("ok", Boolean.parseBoolean(r.getProperty("ok")));
            app.add("lastResult", res);
        }
        o.add("app", app);
        FilesReplaced.look();
        o.add("notices", Notices.json());   // 0.3.3: things to tell the player once (Notices)
        try {
            o.add("cards", cardsJson());
        } catch (RuntimeException e) {
            JsonObject cj = new JsonObject();
            cj.addProperty("available", false);
            cj.addProperty("lastError", String.valueOf(e.getMessage()));
            o.add("cards", cj);
        }
        return o;
    }

    /** GET /api/update/status, POST /api/update/check | download | apply | settings. null = not ours. */
    static JsonObject api(HttpCall ex, String path, String method, Runnable quit) {
        try {
            if (path.equals("/api/update/status")) return status();
            if (!method.equals("POST")) return null;
            String body = new String(IoCompat.readAll(ex.getRequestBody()), StandardCharsets.UTF_8);   // R21 android: IoCompat (Android 8-12)
            JsonObject req = body.isBlank() ? new JsonObject() : JsonParser.parseString(body).getAsJsonObject();
            switch (path) {
                case "/api/update/check" -> {
                    String what = str(req, "what") == null ? "app" : str(req, "what");
                    Thread t = new Thread(() -> {
                        if (what.equals("cards") || what.equals("both")) checkCards(true);
                        if (what.equals("app") || what.equals("both")) check();
                    }, "update-check");
                    t.setDaemon(true);
                    t.start();
                    return status();
                }
                case "/api/update/download" -> {
                    startDownload();
                    return status();
                }
                case "/api/update/apply" -> { return apply(quit); }
                case "/api/update/settings" -> {
                    JsonObject s = readJson(settingsFile());
                    if (req.has("autoInstallCards")) s.addProperty("autoInstallCards", req.get("autoInstallCards").getAsBoolean());
                    writeJson(settingsFile(), s);
                    if (autoInstallCards()) {
                        Thread t = new Thread(AppUpdate::maybeAutoInstall, "update-cards-auto");
                        t.setDaemon(true);
                        t.start();
                    }
                    return status();
                }
                default -> { return null; }
            }
        } catch (Exception e) {
            return AppServer.error(e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }
}
