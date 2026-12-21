// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Locale;
import java.util.Properties;
import java.util.regex.Pattern;

/**
 * App version, release location and release signatures (JDK only: the Updater uses this class too, without Gson).
 *
 *   version   version.txt at the project root is the single source of truth. tools/package-app.ps1 copies it into
 *             bridge.jar (mtgar/bridge/version.txt) and passes it to jpackage; the app (About, Settings, update check)
 *             reads it from there, or from the project's version.txt when running from the project.
 *   location  release.properties at the project root (copied into bridge.jar the same way): repo=account/name,
 *             channel, publicKey. While repo is the placeholder OWNER/proliferate (or publicKey is empty) app updates
 *             are "not set up yet" and nothing goes online. Overrides for tests: PROLIFERATE_UPDATE_REPO,
 *             PROLIFERATE_UPDATE_URL (the latest.json URL itself), PROLIFERATE_UPDATE_KEY.
 *   signature Ed25519 over signedMessage(version, sha256 of the zip). The public key (X.509 / SubjectPublicKeyInfo,
 *             base64) is in release.properties; the private key (PKCS#8, base64) stays outside the repository
 *             (tools/release/ReleaseTool.java keygen). The same message format is in ReleaseTool.java: keep them equal.
 */
public final class Release {
    private Release() {}

    static final String PLACEHOLDER_OWNER = "OWNER";
    static final Pattern REPO = Pattern.compile("[A-Za-z0-9](?:[A-Za-z0-9-]{0,38})/[A-Za-z0-9._-]{1,100}");
    static final Pattern VERSION = Pattern.compile("\\d{1,6}(?:\\.\\d{1,6}){0,3}(?:-[0-9A-Za-z.-]{1,40})?");

    // ------------------------------------------------------------------ version

    private static volatile String current;

    /** This app's version: bridge.jar's mtgar/bridge/version.txt, else the project's version.txt, else 0.0.0-dev. */
    static String current() {
        String v = current;
        if (v != null) return v;
        v = readResource("version.txt");
        if (v == null) {
            Path f = findUp("version.txt");
            try {
                if (f != null) v = Files.readString(f);
            } catch (IOException e) {
                v = null;
            }
        }
        v = v == null ? "" : v.trim();
        current = v = VERSION.matcher(v).matches() ? v : "0.0.0-dev";
        return v;
    }

    /**
     * 0.3.2 (owner: "once it's been updated, let them know with their next use ... this version happened and then release
     * notes"): this version's release notes, for the one-time "What's new" panel. bridge.jar's mtgar/bridge/release-notes.md
     * (tools/package-app.ps1 and tools/package-mac.sh copy docs/release-notes/<version>.md there), else the project's
     * docs/release-notes/<version>.md when running from the project; "" when there are none.
     */
    static String notes() {
        String n = readResource("release-notes.md");
        if (n == null) {
            Path f = findUp("version.txt");   // the project root
            try {
                if (f != null) {
                    Path md = f.getParent().resolve("docs").resolve("release-notes").resolve(current() + ".md");
                    if (Files.isRegularFile(md)) n = Files.readString(md);
                }
            } catch (IOException e) {
                n = null;
            }
        }
        return n == null ? "" : n;
    }

    /** -1 / 0 / 1 like a comparator. "v0.3.0" = "0.3.0" = "0.3"; a pre-release ("0.3.0-beta.1") sorts before its release. */
    static int compare(String a, String b) {
        String[] pa = split(a), pb = split(b);
        String[] na = pa[0].split("\\."), nb = pb[0].split("\\.");
        for (int i = 0; i < Math.max(na.length, nb.length); i++) {
            long x = i < na.length ? num(na[i]) : 0, y = i < nb.length ? num(nb[i]) : 0;
            if (x != y) return x < y ? -1 : 1;
        }
        if (pa[1] == null && pb[1] == null) return 0;
        if (pa[1] == null) return 1;
        if (pb[1] == null) return -1;
        // pre-release parts: numeric pieces compare as numbers, others as text (semver-like)
        String[] sa = pa[1].split("\\."), sb = pb[1].split("\\.");
        for (int i = 0; i < Math.min(sa.length, sb.length); i++) {
            boolean da = sa[i].matches("\\d+"), db = sb[i].matches("\\d+");
            int c = da && db ? Long.compare(num(sa[i]), num(sb[i])) : da ? -1 : db ? 1 : sa[i].compareTo(sb[i]);
            if (c != 0) return c < 0 ? -1 : 1;
        }
        return Integer.compare(sa.length, sb.length);
    }

    static boolean isNewer(String candidate, String than) {
        return validVersion(candidate) && compare(candidate, than) > 0;
    }

    static boolean validVersion(String v) {
        return v != null && VERSION.matcher(strip(v)).matches();
    }

    private static String strip(String v) {
        String s = v == null ? "" : v.trim();
        return s.startsWith("v") || s.startsWith("V") ? s.substring(1) : s;
    }

    private static String[] split(String v) {
        String s = strip(v);
        int plus = s.indexOf('+');
        if (plus >= 0) s = s.substring(0, plus);
        int dash = s.indexOf('-');
        return dash < 0 ? new String[] {s, null} : new String[] {s.substring(0, dash), s.substring(dash + 1)};
    }

    private static long num(String s) {
        try { return Long.parseLong(s.trim()); } catch (NumberFormatException e) { return 0; }
    }

    // ------------------------------------------------------------------ release location

    /** repo = "account/name" (or the placeholder), channel, publicKey (base64), manifestUrl (test override; else null). */
    record Config(String repo, String channel, String publicKey, String manifestUrl) {
        boolean placeholder() {
            return repo == null || repo.isBlank() || repo.startsWith(PLACEHOLDER_OWNER + "/") || !REPO.matcher(repo).matches();
        }
        /** null = ready to check; else why app updates are off (shown as "Updates not set up yet"). */
        String notReady() {
            if (manifestUrl == null && placeholder()) return "The release location is not filled in yet (release.properties: repo=" + repo + ").";
            if (publicKey == null || publicKey.isBlank()) return "The release signing key is not filled in yet (release.properties: publicKey).";
            if (decodePublicKey(publicKey) == null) return "The release signing key in release.properties is not a valid Ed25519 public key.";
            return null;
        }
        boolean configured() { return notReady() == null; }
        String latestJsonUrl() {
            return manifestUrl != null ? manifestUrl : "https://github.com/" + repo + "/releases/latest/download/latest.json";
        }
        String apiLatestUrl() { return "https://api.github.com/repos/" + repo + "/releases/latest"; }
        String releasesPage() { return placeholder() ? null : "https://github.com/" + repo + "/releases"; }
    }

    /** bridge.jar's mtgar/bridge/release.properties, else the project's release.properties; env overrides on top. */
    static Config config() {
        Properties p = new Properties();
        String text = readResource("release.properties");
        try {
            if (text == null) {
                Path f = findUp("release.properties");
                if (f != null) text = Files.readString(f);
            }
            if (text != null) {
                try (Reader r = new StringReader(text)) { p.load(r); }
            }
        } catch (IOException e) {
            // no file: placeholder
        }
        String repo = env("PROLIFERATE_UPDATE_REPO", p.getProperty("repo", PLACEHOLDER_OWNER + "/proliferate")).trim();
        String channel = p.getProperty("channel", "stable").trim();
        String key = env("PROLIFERATE_UPDATE_KEY", p.getProperty("publicKey", "")).trim();
        String url = System.getenv("PROLIFERATE_UPDATE_URL");
        return new Config(repo, channel.isEmpty() ? "stable" : channel, key, url == null || url.isBlank() ? null : url.trim());
    }

    // ------------------------------------------------------------------ build flavour: online play (2026-12-17)

    /**
     * The build's own release.properties "online=" (bridge.jar's copy, else the project's): true = the friends build
     * (Play with friends works), false = the public build ("Coming soon", no online networking). Missing = off.
     * tools/package-app.ps1 -Friends and the Android build with -Pfriends=true write online=on into their copy only.
     */
    static boolean onlineInBuild() {
        return on(property("online", "off"));
    }

    /**
     * Whether online play (OnlineHost: hosting, joining, the relay link, Wi-Fi discovery, UPnP) is on in this process:
     * the system property proliferate.online (tests: LiveTests sets "on"; the online-off tests set "off"), else the
     * build's release.properties
     * (onlineInBuild). Local games against the AI over the local WebSocket never depend on it.
     */
    static boolean onlineEnabled() {
        // R35 review: only the test JVM's system property may override the build (no environment variable: a public build
        // must not be switched to the untested online play by anyone who sets one)
        String p = System.getProperty("proliferate.online");
        if (p != null && !p.isBlank()) return on(p);
        return onlineInBuild();
    }

    /**
     * 2026-12-18 Microsoft Store: release.properties "store=on" (tools/package-store.ps1 writes it into the Store
     * package's bridge.jar copy only). The Store installs and updates this build: the app's own updater is off
     * (AppUpdate), and the install folder is read-only, so Forge runs from a copy in dataDir()/forge-run
     * (ProliferateMain.storeForgeRun), where card updates (CardSync) can be written.
     */
    static boolean storeBuild() {
        return on(property("store", "off"));
    }

    /** "friends" (online=on in this build's release.properties) or "public": the updater keeps it (AppUpdate). */
    static String flavour() { return onlineInBuild() ? "friends" : "public"; }

    private static boolean on(String v) {
        String s = v == null ? "" : v.trim().toLowerCase(Locale.ROOT);
        return s.equals("on") || s.equals("true") || s.equals("yes") || s.equals("1");
    }

    /** One value of release.properties (bridge.jar's copy, else the project's), or def. */
    static String property(String name, String def) {
        Properties p = new Properties();
        String text = readResource("release.properties");
        try {
            if (text == null) {
                Path f = findUp("release.properties");
                if (f != null) text = Files.readString(f);
            }
            if (text != null) {
                try (Reader r = new StringReader(text)) { p.load(r); }
            }
        } catch (IOException e) {
            return def;
        }
        String v = p.getProperty(name);
        return v == null ? def : v.trim();
    }

    private static String env(String name, String def) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? def : v;
    }

    private static String readResource(String name) {
        try (InputStream in = Release.class.getResourceAsStream(name)) {
            return in == null ? null : new String(IoCompat.readAll(in), StandardCharsets.UTF_8);   // R21 android: IoCompat (Android 8-12)
        } catch (IOException e) {
            return null;
        }
    }

    /** name in the working folder or up to 5 folders above it (from engine/forge/forge-run that is the project root). */
    static Path findUp(String name) {
        Path d = Path.of("").toAbsolutePath();
        for (int i = 0; i < 6 && d != null; i++, d = d.getParent()) {
            Path f = d.resolve(name);
            if (Files.isRegularFile(f) && Files.isDirectory(d.resolve("bridge"))) return f;
        }
        return null;
    }

    // ------------------------------------------------------------------ where update files live

    /** PROLIFERATE_DATA_DIR, else %LOCALAPPDATA%\Proliferate, else ~/.proliferate (settings, update state, downloads). */
    static Path dataDir() {
        String d = System.getProperty("proliferate.data", System.getenv("PROLIFERATE_DATA_DIR"));
        if (d != null && !d.isBlank()) return Path.of(d).toAbsolutePath();
        String local = System.getenv("LOCALAPPDATA");
        if (local != null && !local.isBlank()) return Path.of(local, "Proliferate");
        // 2026-12-20 Mac app: the Mac's place for app data (window profile, card data copy, logs, update state)
        // (os.name read here, not Platform.MAC: the Updater runs with bridge.jar alone, without Forge's classes)
        if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("mac")) return Path.of(System.getProperty("user.home"), "Library", "Application Support", "Proliferate");
        return Path.of(System.getProperty("user.home"), ".proliferate");
    }

    static Path updatesDir() { return dataDir().resolve("updates"); }

    /** Written by the Updater after an install (ok, from, to, error); the app shows it once. */
    static Path resultFile() { return updatesDir().resolve("last-update.properties"); }

    // ------------------------------------------------------------------ hashes and signatures

    static String sha256(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[1 << 16];
            for (int n; (n = in.read(buf)) > 0; ) md.update(buf, 0, n);
            return hex(md.digest());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    /** What the release key signs. Same text in tools/release/ReleaseTool.java. */
    static byte[] signedMessage(String version, String sha256) {
        return ("proliferate-release-v1\n" + strip(version) + "\n" + sha256.trim().toLowerCase(Locale.ROOT)).getBytes(StandardCharsets.UTF_8);
    }

    static PublicKey decodePublicKey(String b64) {
        try {
            return KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(b64.trim())));
        } catch (Exception e) {
            return null;
        }
    }

    static PrivateKey decodePrivateKey(String b64) throws Exception {
        return KeyFactory.getInstance("Ed25519").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(b64.trim())));
    }

    static String sign(PrivateKey key, String version, String sha256) throws Exception {
        Signature s = Signature.getInstance("Ed25519");
        s.initSign(key);
        s.update(signedMessage(version, sha256));
        return Base64.getEncoder().encodeToString(s.sign());
    }

    /** true only if signatureB64 is the release key's signature of (version, sha256). Never throws. */
    static boolean verify(String publicKeyB64, String version, String sha256, String signatureB64) {
        try {
            PublicKey k = decodePublicKey(publicKeyB64);
            if (k == null || signatureB64 == null || sha256 == null || version == null) return false;
            Signature s = Signature.getInstance("Ed25519");
            s.initVerify(k);
            s.update(signedMessage(version, sha256));
            return s.verify(Base64.getDecoder().decode(signatureB64.trim()));
        } catch (Exception e) {
            return false;
        }
    }

    /** For messages: "155 MB". */
    static String mb(long bytes) {
        return bytes >= 10L << 20 ? (bytes >> 20) + " MB" : String.format(Locale.ROOT, "%.1f MB", bytes / 1048576.0);
    }
}
