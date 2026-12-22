// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpServer;

/**
 * Automatic-update tests (no Forge needed; a few seconds): version compare, latest.json parsing, SHA-256 + Ed25519
 * signature checks (good and tampered), download + verify from a local web server, zip extraction (incl. unsafe
 * paths), and the Updater's install / carry-over / rollback / interrupted-install recovery on a temp install folder.
 *
 * Usage: java -cp bridge/build;forge.jar mtgar.bridge.UpdateTests        (any working folder; exit code 0 = all passed)
 */
public class UpdateTests {
    static int failures, passed;

    public static void main(String[] args) throws Exception {
        Path tmp = Files.createTempDirectory("proliferate-update-tests");
        System.setProperty("proliferate.data", tmp.resolve("data").toString());
        Updater.retryMillis = 1000;
        System.setProperty("proliferate.updatePlatform", "zip");   // 2026-12-20: the zip's updater, also on a Mac runner
        run("versionCompare", UpdateTests::versionCompare);
        run("manifestParsing", UpdateTests::manifestParsing);
        run("signatures", UpdateTests::signatures);
        run("configPlaceholder", UpdateTests::configPlaceholder);
        run("downloadAndVerify", () -> downloadAndVerify(tmp.resolve("dl")));
        run("extractZip", () -> extractZip(tmp.resolve("ex")));
        run("installKeepsUserData", () -> installKeepsUserData(tmp.resolve("inst")));
        run("rollbackAfterInstall", () -> rollbackAfterInstall(tmp.resolve("rb")));
        run("failureHalfWayRestores", () -> failureHalfWayRestores(tmp.resolve("half")));
        run("incompleteUpdateRefused", () -> incompleteUpdateRefused(tmp.resolve("inc")));
        run("interruptedInstallRecovered", () -> interruptedInstallRecovered(tmp.resolve("intr")));
        run("interruptedAtTheEndFinishes", () -> interruptedAtTheEndFinishes(tmp.resolve("late")));   // 0.3.3
        run("updaterRunsForAnyUserName", () -> updaterRunsForAnyUserName(tmp.resolve("names")));   // 0.3.3
        run("deadUpdaterKeepsTheApp", () -> deadUpdaterKeepsTheApp(tmp.resolve("dead")));   // 0.3.3
        run("stalledDownloadEnds", () -> stalledDownloadEnds(tmp.resolve("stall")));   // 0.3.3
        run("webPageInsteadOfRelease", UpdateTests::webPageInsteadOfRelease);   // 0.3.3
        run("tidyAfterUpdate", () -> tidyAfterUpdate(tmp.resolve("tidy")));   // 0.3.3
        run("cardNoticeSkipsFailed", UpdateTests::cardNoticeSkipsFailed);
        run("recoverNoteDuringInstall", () -> recoverNoteDuringInstall(tmp.resolve("note")));   // R15 release (D18)
        run("relaunchFollowsMovedPort", () -> relaunchFollowsMovedPort(tmp.resolve("port")));   // R15 release (D19)
        run("macReadsMacEntry", UpdateTests::macReadsMacEntry);   // 2026-12-20 Mac app
        Updater.deleteTree(tmp);
        System.out.println(failures == 0 ? "ALL UPDATE TESTS PASSED (" + passed + ")" : failures + " UPDATE TEST(S) FAILED");
        System.exit(failures == 0 ? 0 : 1);
    }

    interface Test { void run() throws Exception; }

    static void run(String name, Test t) {
        try {
            t.run();
            passed++;
            System.out.println("PASS " + name);
        } catch (Throwable e) {
            failures++;
            System.out.println("FAIL " + name + ": " + e);
            e.printStackTrace(System.out);
        }
    }

    static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    // ------------------------------------------------------------------ version, manifest, signatures

    static void versionCompare() {
        check(Release.compare("0.2.0", "0.3.0") < 0, "0.2.0 < 0.3.0");
        check(Release.compare("0.10.0", "0.9.9") > 0, "0.10.0 > 0.9.9 (numbers, not text)");
        check(Release.compare("v1.0", "1.0.0") == 0, "v1.0 == 1.0.0");
        check(Release.compare("1.0.0-beta.1", "1.0.0") < 0, "pre-release before release");
        check(Release.compare("1.0.0-beta.2", "1.0.0-beta.10") < 0, "beta.2 < beta.10");
        check(Release.compare("1.0.0-alpha", "1.0.0-beta") < 0, "alpha < beta");
        check(Release.isNewer("0.3.0", "0.2.0") && !Release.isNewer("0.2.0", "0.2.0") && !Release.isNewer("0.1.9", "0.2.0"), "isNewer");
        check(!Release.isNewer("banana", "0.2.0") && !Release.isNewer("", "0.2.0"), "invalid versions are never newer");
        check(Release.validVersion(Release.current()), "current version is valid: " + Release.current());
    }

    static String manifestJson(String version, String url, long size, String sha, String sig) {
        JsonObject o = new JsonObject();
        o.addProperty("version", version);
        o.addProperty("date", "2026-12-10");
        o.addProperty("notes", "## New\n- things \"quoted\"");
        o.addProperty("url", url);
        o.addProperty("size", size);
        o.addProperty("sha256", sha);
        o.addProperty("signature", sig);
        return o.toString();
    }

    static void manifestParsing() throws Exception {
        String sha = "a".repeat(64);
        AppUpdate.Manifest m = AppUpdate.parseManifest(manifestJson("v0.3.0", "https://github.com/a/b/releases/download/v0.3.0/P.zip", 123, sha.toUpperCase(), "c2ln"));
        check(m.version().equals("0.3.0") && m.size() == 123 && m.sha256().equals(sha) && m.notes().contains("\"quoted\""), "good manifest: " + m);
        for (String[] bad : new String[][] {
                {"not json", "{"}, {"array", "[1]"},
                {"no version", manifestJson("", "https://x/y.zip", 1, sha, "s")},
                {"http url", manifestJson("0.3.0", "http://x/y.zip", 1, sha, "s")},
                {"short sha", manifestJson("0.3.0", "https://x/y.zip", 1, "abc", "s")},
                {"no signature", manifestJson("0.3.0", "https://x/y.zip", 1, sha, "")},
                {"zero size", manifestJson("0.3.0", "https://x/y.zip", 0, sha, "s")},
                {"huge size", manifestJson("0.3.0", "https://x/y.zip", 5L << 30, sha, "s")}}) {
            try {
                AppUpdate.parseManifest(bad[1]);
                throw new AssertionError("accepted a bad manifest: " + bad[0]);
            } catch (IOException expected) {
                // fine
            }
        }
    }

    /** 2026-12-20 Mac app: the Mac's updater takes the "mac" entry (the .dmg), never the top-level Windows zip; a
     *  release without one is not offered; the zip's updater ignores the entry. */
    static void macReadsMacEntry() throws Exception {
        String zipSha = "a".repeat(64), dmgSha = "b".repeat(64);
        String both = "{\"version\":\"0.4.0\",\"url\":\"https://github.com/a/b/releases/download/v0.4.0/P-windows.zip\",\"size\":100,"
                + "\"sha256\":\"" + zipSha + "\",\"signature\":\"zipsig\",\"mac\":{\"url\":\"https://github.com/a/b/releases/download/v0.4.0/P-mac.dmg\","
                + "\"size\":200,\"sha256\":\"" + dmgSha + "\",\"signature\":\"dmgsig\"}}";
        String windowsOnly = manifestJson("0.4.0", "https://github.com/a/b/releases/download/v0.4.0/P-windows.zip", 100, zipSha, "zipsig");
        try {
            System.setProperty("proliferate.updatePlatform", "mac");
            AppUpdate.Manifest m = AppUpdate.parseManifest(both, false);
            check(m.url().endsWith(".dmg") && m.size() == 200 && m.sha256().equals(dmgSha) && m.signature().equals("dmgsig"), "mac entry: " + m);
            try {
                AppUpdate.parseManifest(windowsOnly, false);
                throw new AssertionError("the Mac took a Windows-only release");
            } catch (AppUpdate.NoMacBuild expected) {
                // fine
            }
            com.google.gson.JsonObject stored = m.json();
            stored.addProperty("platform", "mac");
            check(AppUpdate.parseManifest(stored.toString(), false).url().endsWith(".dmg"), "stored mac entry reads back");
            check(AppUpdate.status().get("manual").getAsBoolean(), "status says manual on the Mac");
            System.setProperty("proliferate.updatePlatform", "zip");
            AppUpdate.Manifest w = AppUpdate.parseManifest(both, false);
            check(w.url().endsWith(".zip") && w.sha256().equals(zipSha), "the zip's updater ignores the mac entry: " + w);
        } finally {
            System.setProperty("proliferate.updatePlatform", "zip");
        }
    }

    static KeyPair keys() throws Exception { return KeyPairGenerator.getInstance("Ed25519").generateKeyPair(); }
    static String pub(KeyPair k) { return Base64.getEncoder().encodeToString(k.getPublic().getEncoded()); }

    static void signatures() throws Exception {
        KeyPair k = keys(), other = keys();
        String sha = "0123456789abcdef".repeat(4);
        String sig = Release.sign(k.getPrivate(), "0.3.0", sha);
        check(Release.verify(pub(k), "0.3.0", sha, sig), "good signature verifies");
        check(Release.verify(pub(k), "v0.3.0", sha.toUpperCase(), sig), "v-prefix and upper-case sha are the same message");
        check(!Release.verify(pub(k), "0.3.1", sha, sig), "other version rejected");
        check(!Release.verify(pub(k), "0.3.0", "f" + sha.substring(1), sig), "tampered sha rejected");
        check(!Release.verify(pub(other), "0.3.0", sha, sig), "other key rejected");
        byte[] b = Base64.getDecoder().decode(sig);
        b[5] ^= 1;
        check(!Release.verify(pub(k), "0.3.0", sha, Base64.getEncoder().encodeToString(b)), "tampered signature rejected");
        check(!Release.verify("not-a-key", "0.3.0", sha, sig) && !Release.verify(pub(k), "0.3.0", sha, "!!"), "garbage never verifies");
        // the private key round-trips through its base64 text (what keygen writes and CI's secret holds)
        String privText = Base64.getEncoder().encodeToString(k.getPrivate().getEncoded());
        check(Release.verify(pub(k), "0.3.0", sha, Release.sign(Release.decodePrivateKey(privText), "0.3.0", sha)), "PKCS#8 text round trip");
    }

    static void configPlaceholder() throws Exception {
        String key = pub(keys());
        check(new Release.Config("OWNER/proliferate", "stable", key, null).notReady() != null, "placeholder repo = not set up");
        check(new Release.Config("cmiles7888/Proliferate", "stable", "", null).notReady() != null, "no public key = not set up");
        check(new Release.Config("cmiles7888/Proliferate", "stable", "abc", null).notReady() != null, "bad public key = not set up");
        Release.Config ok = new Release.Config("cmiles7888/Proliferate", "stable", key, null);
        check(ok.configured(), "real repo + key = set up");
        check(ok.latestJsonUrl().equals("https://github.com/cmiles7888/Proliferate/releases/latest/download/latest.json"), ok.latestJsonUrl());
        check(ok.apiLatestUrl().equals("https://api.github.com/repos/cmiles7888/Proliferate/releases/latest"), ok.apiLatestUrl());
        check(new Release.Config("bad repo name", "stable", key, null).notReady() != null, "invalid repo = not set up");
    }

    // ------------------------------------------------------------------ download + verify against a local server

    static void downloadAndVerify(Path dir) throws Exception {
        Files.createDirectories(dir);
        KeyPair k = keys();
        byte[] zip = releaseZip("0.3.0", false);
        Path src = dir.resolve("src.zip");
        Files.write(src, zip);
        String sha = Release.sha256(src);
        String sig = Release.sign(k.getPrivate(), "0.3.0", sha);
        Map<String, byte[]> files = new ConcurrentHashMap<>();
        files.put("/good.zip", zip);
        byte[] bad = zip.clone();
        bad[bad.length / 2] ^= 1;
        files.put("/bad.zip", bad);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            byte[] b = files.get(ex.getRequestURI().getPath());
            if (b == null) {
                ex.sendResponseHeaders(404, -1);
                ex.close();
                return;
            }
            ex.sendResponseHeaders(200, b.length);
            try (OutputStream o = ex.getResponseBody()) { o.write(b); }
        });
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        try {
            // manifest fetch: 200 = parsed, 404 = "not available yet" (private repository / nothing released)
            files.put("/latest.json", manifestJson("0.3.0", "https://example.invalid/x.zip", zip.length, sha, sig).getBytes(StandardCharsets.UTF_8));
            AppUpdate.Manifest fetched = AppUpdate.fetchManifest(new Release.Config("a/b", "stable", pub(k), base + "/latest.json"));
            check(fetched.version().equals("0.3.0") && fetched.sha256().equals(sha), "manifest fetched");
            try {
                AppUpdate.fetchManifest(new Release.Config("a/b", "stable", pub(k), base + "/missing.json"));
                throw new AssertionError("404 should mean not available");
            } catch (AppUpdate.NotAvailable expected) {
                // fine
            }
            AppUpdate.Manifest good = new AppUpdate.Manifest("0.3.0", "", "", base + "/good.zip", zip.length, sha, sig);
            Path got = AppUpdate.downloadVerified(good, pub(k), dir.resolve("updates"));
            check(Files.exists(got) && Release.sha256(got).equals(sha), "good download kept");
            // tampered bytes (same size): SHA mismatch, file deleted
            AppUpdate.Manifest tampered = new AppUpdate.Manifest("0.3.1", "", "", base + "/bad.zip", zip.length, sha,
                    Release.sign(k.getPrivate(), "0.3.1", sha));
            expectFail(() -> AppUpdate.downloadVerified(tampered, pub(k), dir.resolve("updates")), "tampered zip");
            check(!Files.exists(dir.resolve("updates/Proliferate-0.3.1-windows.zip")) && !Files.exists(dir.resolve("updates/Proliferate-0.3.1-windows.zip.part")),
                    "tampered download deleted");
            // signature by another key: refused before downloading
            AppUpdate.Manifest forged = new AppUpdate.Manifest("0.3.2", "", "", base + "/good.zip", zip.length, sha,
                    Release.sign(keys().getPrivate(), "0.3.2", sha));
            expectFail(() -> AppUpdate.downloadVerified(forged, pub(k), dir.resolve("updates")), "forged signature");
            check(!Files.exists(dir.resolve("updates/Proliferate-0.3.2-windows.zip")), "forged download not kept");
            // wrong announced size
            AppUpdate.Manifest shortSize = new AppUpdate.Manifest("0.3.0", "", "", base + "/good.zip", zip.length - 10, sha, sig);
            expectFail(() -> AppUpdate.downloadVerified(shortSize, pub(k), dir.resolve("updates2")), "size larger than announced");
        } finally {
            server.stop(0);
        }
    }

    static void expectFail(Test t, String what) throws Exception {
        try {
            t.run();
        } catch (IOException expected) {
            return;
        }
        throw new AssertionError("should have failed: " + what);
    }

    /** A small release zip like package-app.ps1 -Zip makes (top folder Proliferate/); backslashes = PowerShell 5.1 style. */
    static byte[] releaseZip(String version, boolean backslashes) throws IOException {
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(bytes)) {
            for (String[] f : new String[][] {
                    {"Proliferate/Proliferate.exe", "exe " + version}, {"Proliferate/app/bridge.jar", "jar " + version},
                    {"Proliferate/app/Proliferate.cfg", "cfg"}, {"Proliferate/runtime/bin/java.exe", "java"},
                    {"Proliferate/home/web/app/index.html", "web " + version},
                    {"Proliferate/home/forge-run/res/cardsfolder/cardsfolder.zip", "cards " + version},
                    {"Proliferate/home/decks-seed/a.txt", "deck"}, {"Proliferate/README.txt", "readme " + version}}) {
                z.putNextEntry(new ZipEntry(backslashes ? f[0].replace('/', '\\') : f[0]));
                z.write(f[1].getBytes(StandardCharsets.UTF_8));
                z.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    static void extractZip(Path dir) throws Exception {
        for (boolean bs : new boolean[] {false, true}) {
            Path root = dir.resolve(bs ? "bs" : "fs");
            Files.createDirectories(root);
            Path zip = dir.resolve(bs ? "bs.zip" : "fs.zip");
            Files.write(zip, releaseZip("0.3.0", bs));
            AppUpdate.extract(zip, root, "0.3.0", "x".repeat(64));
            Path n = root.resolve(Updater.NEW_DIR);
            check(Files.readString(n.resolve("app/bridge.jar")).equals("jar 0.3.0"), "extracted bridge.jar (backslashes=" + bs + ")");
            check(Updater.checkNew(n) == null, "extracted update is complete");
            check("0.3.0".equals(Updater.readProps(n.resolve(Updater.INFO)).getProperty("version")), "update.properties written");
        }
        // zip slip
        Path evil = dir.resolve("evil.zip");
        try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(evil))) {
            z.putNextEntry(new ZipEntry("Proliferate/../../escaped.txt"));
            z.write(1);
            z.closeEntry();
        }
        Files.createDirectories(dir.resolve("evil"));
        expectFail(() -> AppUpdate.extract(evil, dir.resolve("evil"), "0.3.0", "x"), "zip slip");
        check(!Files.exists(dir.resolve("escaped.txt")) && !Files.exists(dir.getParent().resolve("escaped.txt")), "nothing escaped");
        // incomplete release
        Path half = dir.resolve("half.zip");
        try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(half))) {
            z.putNextEntry(new ZipEntry("Proliferate/README.txt"));
            z.write(1);
            z.closeEntry();
        }
        Files.createDirectories(dir.resolve("half"));
        expectFail(() -> AppUpdate.extract(half, dir.resolve("half"), "0.3.0", "x"), "incomplete zip");
        check(!Files.exists(dir.resolve("half").resolve(Updater.NEW_DIR)), "incomplete extraction removed");
    }

    // ------------------------------------------------------------------ the swap (Updater) on a fake install folder

    static void write(Path f, String text) throws IOException {
        Files.createDirectories(f.getParent());
        Files.writeString(f, text);
    }

    static String read(Path f) throws IOException { return Files.readString(f); }

    /** An installed 0.2.0 with user data in home/, plus 0.3.0 waiting in .update-new. */
    static Path fakeInstall(Path root) throws IOException {
        write(root.resolve("Proliferate.exe"), "exe 0.2.0");
        write(root.resolve("README.txt"), "readme 0.2.0");
        write(root.resolve("app/bridge.jar"), "jar 0.2.0");
        write(root.resolve("runtime/bin/java.exe"), "java 0.2.0");
        write(root.resolve("home/web/app/index.html"), "web 0.2.0");
        write(root.resolve("home/web/app/old-only.js"), "removed in 0.3.0");
        write(root.resolve("home/forge-run/res/cardsfolder/cardsfolder.zip"), "cards 0.2.0 + local card updates");
        write(root.resolve("home/forge-run/res/cardsync.json"), "{\"upstreamCommit\":\"old\"}");
        write(root.resolve("home/forge-run/backups/cards-20261201-120000/backup.json"), "{}");
        write(root.resolve("home/forge-run/cardsync-pending/apply.json"), "{}");
        write(root.resolve("home/forge-run/cardsync-auto.json"), "{}");
        write(root.resolve("home/forge-run/my-notes.txt"), "user file in forge-run");
        write(root.resolve("home/logs/server.log"), "old log");
        write(root.resolve("home/custom/thing.txt"), "user folder in home");
        write(root.resolve("home/decks-seed/a.txt"), "seed 0.2.0");
        write(root.resolve("user-file-next-to-exe.txt"), "not a program item");
        Path n = root.resolve(Updater.NEW_DIR);
        write(n.resolve("Proliferate.exe"), "exe 0.3.0");
        write(n.resolve("README.txt"), "readme 0.3.0");
        write(n.resolve("app/bridge.jar"), "jar 0.3.0");
        write(n.resolve("runtime/bin/java.exe"), "java 0.3.0");
        write(n.resolve("home/web/app/index.html"), "web 0.3.0");
        write(n.resolve("home/forge-run/res/cardsfolder/cardsfolder.zip"), "cards 0.3.0");
        write(n.resolve("home/decks-seed/a.txt"), "seed 0.3.0");
        Properties p = new Properties();
        p.setProperty("version", "0.3.0");
        Updater.writeProps(n.resolve(Updater.INFO), p);
        return root;
    }

    static final List<String> LOG = new ArrayList<>();

    static void installKeepsUserData(Path dir) throws Exception {
        Path root = fakeInstall(dir);
        Updater.install(root, LOG::add);
        // new program content
        check(read(root.resolve("Proliferate.exe")).equals("exe 0.3.0"), "new exe");
        check(read(root.resolve("app/bridge.jar")).equals("jar 0.3.0"), "new jar");
        check(read(root.resolve("runtime/bin/java.exe")).equals("java 0.3.0"), "new runtime");
        check(read(root.resolve("home/web/app/index.html")).equals("web 0.3.0"), "new web");
        check(!Files.exists(root.resolve("home/web/app/old-only.js")), "files removed in the new version are gone");
        check(read(root.resolve("home/decks-seed/a.txt")).equals("seed 0.3.0"), "new seed decks");
        // the release's card database wins; old card-update state is not carried over
        check(read(root.resolve("home/forge-run/res/cardsfolder/cardsfolder.zip")).equals("cards 0.3.0"), "release cards win");
        check(!Files.exists(root.resolve("home/forge-run/res/cardsync.json")), "old card manifest not carried into the new res");
        check(!Files.exists(root.resolve("home/forge-run/backups")) && !Files.exists(root.resolve("home/forge-run/cardsync-pending"))
                && !Files.exists(root.resolve("home/forge-run/cardsync-auto.json")), "stale card-update state not carried over");
        // user data carried over
        check(read(root.resolve("home/logs/server.log")).equals("old log"), "logs kept");
        check(read(root.resolve("home/forge-run/my-notes.txt")).equals("user file in forge-run"), "user file in forge-run kept");
        check(read(root.resolve("home/custom/thing.txt")).equals("user folder in home"), "user folder in home kept");
        check(read(root.resolve("user-file-next-to-exe.txt")).equals("not a program item"), "files next to the exe untouched");
        // previous version complete
        Path prev = root.resolve(Updater.PREVIOUS);
        check(read(prev.resolve("Proliferate.exe")).equals("exe 0.2.0") && read(prev.resolve("app/bridge.jar")).equals("jar 0.2.0")
                && read(prev.resolve("home/forge-run/res/cardsfolder/cardsfolder.zip")).equals("cards 0.2.0 + local card updates")
                && read(prev.resolve("home/logs/server.log")).equals("old log")
                && Files.exists(prev.resolve("home/forge-run/backups/cards-20261201-120000/backup.json")), "previous version kept whole");
        check(!Files.exists(root.resolve(Updater.NEW_DIR)) && !Files.exists(root.resolve(Updater.JOURNAL)), "staging and journal tidied");
        // a second update replaces previous-version with 0.3.0
        Path n = root.resolve(Updater.NEW_DIR);
        for (String f : List.of("Proliferate.exe", "app/bridge.jar", "runtime/bin/java.exe", "home/web/app/index.html", "home/forge-run/res/x")) write(n.resolve(f), "0.4.0");
        Updater.install(root, LOG::add);
        check(read(root.resolve("app/bridge.jar")).equals("0.4.0") && read(prev.resolve("app/bridge.jar")).equals("jar 0.3.0"), "second update: previous = 0.3.0");
        check(read(root.resolve("home/logs/server.log")).equals("old log"), "logs survive two updates");
    }

    static void rollbackAfterInstall(Path dir) throws Exception {
        Path root = fakeInstall(dir);
        Updater.install(root, LOG::add);
        write(root.resolve("home/logs/new.log"), "written by the failed new version");
        Updater.rollback(root, LOG::add);
        check(read(root.resolve("Proliferate.exe")).equals("exe 0.2.0") && read(root.resolve("app/bridge.jar")).equals("jar 0.2.0")
                && read(root.resolve("runtime/bin/java.exe")).equals("java 0.2.0"), "old program back");
        check(read(root.resolve("home/forge-run/res/cardsfolder/cardsfolder.zip")).equals("cards 0.2.0 + local card updates"), "old cards back");
        check(read(root.resolve("home/logs/server.log")).equals("old log") && read(root.resolve("home/custom/thing.txt")).equals("user folder in home"), "user data back");
        check(Files.exists(root.resolve("home/forge-run/backups/cards-20261201-120000/backup.json")), "card backups back");
        check(read(root.resolve(Updater.FAILED_DIR + "/app/bridge.jar")).equals("jar 0.3.0"), "failed version set aside in .update-failed");
    }

    static void failureHalfWayRestores(Path dir) throws Exception {
        Path root = fakeInstall(dir);
        Updater.testHook = item -> { if (item.equals("home")) throw new IllegalStateException("simulated failure"); };
        try {
            Updater.install(root, LOG::add);
            throw new AssertionError("install should have failed");
        } catch (IOException expected) {
            // fine
        } finally {
            Updater.testHook = null;
        }
        check(read(root.resolve("Proliferate.exe")).equals("exe 0.2.0") && read(root.resolve("app/bridge.jar")).equals("jar 0.2.0")
                && read(root.resolve("runtime/bin/java.exe")).equals("java 0.2.0")
                && read(root.resolve("home/web/app/index.html")).equals("web 0.2.0"), "everything restored after a failure half way");
        check(read(root.resolve("home/logs/server.log")).equals("old log"), "user data intact");
        check(!Files.exists(root.resolve(Updater.JOURNAL)), "journal removed");
    }

    static void incompleteUpdateRefused(Path dir) throws Exception {
        Path root = fakeInstall(dir);
        Files.delete(root.resolve(Updater.NEW_DIR).resolve("app/bridge.jar"));
        try {
            Updater.install(root, LOG::add);
            throw new AssertionError("incomplete update installed");
        } catch (IOException expected) {
            check(expected.getMessage().contains("incomplete"), expected.getMessage());
        }
        check(read(root.resolve("app/bridge.jar")).equals("jar 0.2.0") && !Files.exists(root.resolve(Updater.PREVIOUS)), "nothing changed");
    }

    static void interruptedInstallRecovered(Path dir) throws Exception {
        Path root = fakeInstall(dir);
        // as if the power went off after app/ and runtime/ moved to previous-version and the new app/ moved in
        Path prev = root.resolve(Updater.PREVIOUS);
        Files.createDirectories(prev);
        Files.writeString(root.resolve(Updater.JOURNAL), "started\nold app\nold runtime\n");
        Files.move(root.resolve("app"), prev.resolve("app"));
        Files.move(root.resolve("runtime"), prev.resolve("runtime"));
        Files.move(root.resolve(Updater.NEW_DIR).resolve("app"), root.resolve("app"));
        Properties pid = new Properties();
        pid.setProperty("pid", "999999999");   // no such process: the updater is gone
        pid.setProperty("from", "0.2.0");
        pid.setProperty("to", "0.3.0");
        Updater.writeProps(root.resolve(Updater.JOURNAL + ".pid"), pid);
        Files.deleteIfExists(Release.resultFile());
        check(Updater.recoverIfInterrupted(root), "recovery ran");
        check(read(root.resolve("app/bridge.jar")).equals("jar 0.2.0") && read(root.resolve("runtime/bin/java.exe")).equals("java 0.2.0")
                && read(root.resolve("Proliferate.exe")).equals("exe 0.2.0"), "old version restored");
        check(!Files.exists(root.resolve(Updater.JOURNAL)), "journal cleared");
        Properties r = Updater.readProps(Release.resultFile());
        check("false".equals(r.getProperty("ok")) && "0.3.0".equals(r.getProperty("to")) && r.getProperty("error").contains("interrupted"), "result says interrupted: " + r);
        check(!Updater.recoverIfInterrupted(root), "nothing to recover the second time");
    }

    /** 0.3.3: the power went off with the whole new version in place: the next start completes the install at once. */
    static void interruptedAtTheEndFinishes(Path dir) throws Exception {
        Path root = fakeInstall(dir), prev = root.resolve(Updater.PREVIOUS), n = root.resolve(Updater.NEW_DIR);
        Files.createDirectories(prev);
        Files.writeString(root.resolve(Updater.JOURNAL), "started\n");
        Updater.writeRecoverNote(root);
        for (String i : List.of("app", "runtime", "home", "Proliferate.exe", "README.txt")) Files.move(root.resolve(i), prev.resolve(i));
        for (String i : List.of("app", "runtime", "home", "Proliferate.exe")) Files.move(n.resolve(i), root.resolve(i));
        Files.deleteIfExists(Release.resultFile());
        check(Updater.recoverIfInterrupted(root), "recovery ran");
        check(read(root.resolve("app/bridge.jar")).equals("jar 0.3.0") && read(root.resolve("Proliferate.exe")).equals("exe 0.3.0")
                && read(root.resolve("README.txt")).equals("readme 0.3.0"), "the new version stays and is completed");
        check(read(root.resolve("home/logs/server.log")).equals("old log") && read(root.resolve("home/custom/thing.txt")).equals("user folder in home"), "user data carried over");
        check(read(prev.resolve("app/bridge.jar")).equals("jar 0.2.0"), "the previous version is kept");
        check(!Files.exists(root.resolve(Updater.JOURNAL)) && !Files.exists(n) && !Files.exists(root.resolve(Updater.RECOVER_NOTE)), "nothing left to do");
        check("true".equals(Updater.readProps(Release.resultFile()).getProperty("ok")), "result says updated");
        // one old item is not in previous-version (a rollback had begun): not "finished", so the old way
        Path root2 = fakeInstall(dir.resolveSibling("late2"));
        Files.createDirectories(root2.resolve(Updater.PREVIOUS));
        check(!Updater.finishInterrupted(root2, LOG::add), "an install that never moved anything is not finished");
        check(read(root2.resolve("app/bridge.jar")).equals("jar 0.2.0") && Files.exists(root2.resolve(Updater.NEW_DIR)), "and nothing was touched");
    }

    /** 0.3.3: java.exe cannot run from a folder outside the code page, so the updater's copy goes into the install folder. */
    static void updaterRunsForAnyUserName(Path dir) throws Exception {
        Path root = dir.resolve("install");
        check(AppUpdate.helperDir(root, dir.resolve("Tyler/updates")).equals(dir.resolve("Tyler/updates/updater")), "a plain name: as before");
        String jnu = System.getProperty("sun.jnu.encoding");
        for (String name : List.of("Pawe\u0142", "\u041a\u0438\u0440\u0438\u043b\u043b", "\u65e5\u672c", "Jos\u00e9")) {
            Path upd = dir.resolve(name + "/updates");
            boolean fits = java.nio.charset.Charset.forName(jnu).newEncoder().canEncode(name);
            check(AppUpdate.helperDir(root, upd).equals(fits ? upd.resolve("updater") : root.resolve(Updater.HELPER_DIR)),
                    name + " (" + jnu + " holds it: " + fits + "): " + AppUpdate.helperDir(root, upd));
        }
        // the class path is never handed over as "@env:": the JVM reads it itself (an install in C:\\Users\\Jos\u00e9\\Downloads)
        Map<String, String> env = new java.util.HashMap<>();
        List<String> out = ArgsEnv.wrap(List.of("java", "-Dx=\u0142", "-cp", "C:\\Jos\u00e9\\bridge.jar", "Main", "--a", "\u0142"), env);
        check(out.get(3).equals("C:\\Jos\u00e9\\bridge.jar") && out.get(1).startsWith("-Dx=@env:") && out.get(6).startsWith("@env:") && env.size() == 2, "class path kept: " + out);
        // long values, spaces, quotes and percent signs arrive as they were
        for (String odd : List.of("C:\\Pawe\u0142 \"x\" %PATH% & ^ ;' \\", "\u0416" + "long name ".repeat(800))) {
            ProcessBuilder pb = new ProcessBuilder();
            pb.command(ArgsEnv.wrap(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-cp", System.getProperty("java.class.path"),
                    "mtgar.bridge.ArgsEnv", odd), pb.environment()));
            Process p = LiveTests.atMost(300, pb.redirectErrorStream(true).start());
            String got = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            check(got.replace("\r", "").startsWith(odd + "\n"), "arrives as it was: " + got.substring(0, Math.min(200, got.length())));
        }
    }

    /** 0.3.3: the app closes for an update only once the updater runs. */
    static void deadUpdaterKeepsTheApp(Path root) throws Exception {
        Files.createDirectories(root);
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        Process dead = new ProcessBuilder(java, "-cp", "nowhere", "mtgar.bridge.Updater").redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        check(!AppUpdate.updaterStarted(dead, root, 30_000), "an updater that cannot start is noticed");
        fakeInstall(root);
        ProcessBuilder pb = new ProcessBuilder(java, "-cp", System.getProperty("java.class.path"), "mtgar.bridge.Updater", "--root", root.toString(),
                "--result", root.resolve("result.properties").toString(), "--no-relaunch", "--wait-pid", String.valueOf(ProcessHandle.current().pid()));
        Process live = pb.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        try {
            check(AppUpdate.updaterStarted(live, root, 30_000), "a running updater is recognised");
            check(Updater.working(root) && read(root.resolve("app/bridge.jar")).equals("jar 0.2.0"), "and waits for this process before it touches anything");
        } finally {
            LiveTests.atMost(60, live.destroyForcibly()).waitFor();
        }
    }

    /** 0.3.3: a download that stops half way without closing ends with a message, and Download works again. */
    static void stalledDownloadEnds(Path dir) throws Exception {
        KeyPair k = keys();
        String sha = "ab".repeat(32);
        long old = JdkNet.stallMillis;
        JdkNet.stallMillis = 1500;
        try (java.net.ServerSocket ss = new java.net.ServerSocket(0, 5, java.net.InetAddress.getLoopbackAddress())) {
            Thread srv = new Thread(() -> {
                try (java.net.Socket s = ss.accept()) {
                    s.getInputStream().read(new byte[4096]);
                    s.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 1000000\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                    for (int i = 0; i < 5; i++) {   // slow but alive for longer than the limit: not a stall
                        s.getOutputStream().write(new byte[1000]);
                        s.getOutputStream().flush();
                        Thread.sleep(500);
                    }
                    Thread.sleep(60_000);
                } catch (Exception e) {
                    // the test is over
                }
            });
            srv.setDaemon(true);
            srv.start();
            AppUpdate.Manifest m = new AppUpdate.Manifest("0.3.9", "", "", "http://127.0.0.1:" + ss.getLocalPort() + "/x.zip", 1_000_000, sha, Release.sign(k.getPrivate(), "0.3.9", sha));
            long t0 = System.currentTimeMillis();
            try {
                AppUpdate.downloadVerified(m, pub(k), dir);
                throw new AssertionError("a stalled download was accepted");
            } catch (IOException e) {
                check(e.getMessage().contains("connection was lost"), "says why: " + e);
            }
            long took = System.currentTimeMillis() - t0;
            check(AppUpdate.downloadDone == 5000, "the slow part arrived: " + AppUpdate.downloadDone);
            check(took > 3000 && took < 15_000, "ended " + took + " ms after the start");
            check(!Files.exists(dir.resolve("Proliferate-0.3.9-windows.zip.part")), "no partial file left");
        } finally {
            JdkNet.stallMillis = old;
        }
    }

    /** 0.3.3: a page of HTML where JSON should be (a filtered network) reads as a failed check, not as an endless one. */
    static void webPageInsteadOfRelease() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            byte[] b = "<html>Blocked by your network</html>".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, b.length);
            try (OutputStream o = ex.getResponseBody()) { o.write(b); }
        });
        server.start();
        try {
            AppUpdate.fetchManifest(new Release.Config("a/b", "stable", pub(keys()), "http://127.0.0.1:" + server.getAddress().getPort() + "/latest.json"));
            throw new AssertionError("a web page was read as latest.json");
        } catch (IOException expected) {
            // fine
        } finally {
            server.stop(0);
        }
        try {
            AppUpdate.latestJsonAsset("<html>Blocked</html>");
            throw new AssertionError("a web page was read as GitHub's answer");
        } catch (IOException expected) {
            // fine: check() then says it could not reach the update server
        }
    }

    /** 0.3.3: the updater's runtime copy and a rolled-back version are deleted later; its logs and everything else stay. */
    static void tidyAfterUpdate(Path dir) throws Exception {
        Path root = fakeInstall(dir.resolve("root")), upd = dir.resolve("updates");
        Updater.install(root, LOG::add);
        write(root.resolve("home/logs/server.log"), "why it failed");
        Updater.rollback(root, LOG::add);
        write(upd.resolve("updater/runtime/bin/java.exe"), "copy");
        write(root.resolve(Updater.HELPER_DIR).resolve("bridge.jar"), "copy");
        write(upd.resolve("updater.log"), "log");
        Properties pid = new Properties();
        pid.setProperty("pid", String.valueOf(ProcessHandle.current().pid()));
        Updater.writeProps(root.resolve(Updater.JOURNAL + ".pid"), pid);
        AppUpdate.tidy(root, upd);
        check(Files.exists(upd.resolve("updater")) && Files.exists(root.resolve(Updater.FAILED_DIR).resolve("app")), "nothing is deleted while an updater works");
        Files.delete(root.resolve(Updater.JOURNAL + ".pid"));
        AppUpdate.tidy(root, upd);
        check(!Files.exists(upd.resolve("updater")) && !Files.exists(root.resolve(Updater.HELPER_DIR)), "the runtime copies are gone");
        check(!Files.exists(root.resolve(Updater.FAILED_DIR).resolve("app")) && !Files.exists(root.resolve(Updater.FAILED_DIR).resolve("home/forge-run")), "the failed version is gone");
        check(read(root.resolve(Updater.FAILED_DIR).resolve("home/logs/server.log")).equals("why it failed") && Files.exists(upd.resolve("updater.log")), "its logs stay");
        check(read(root.resolve("app/bridge.jar")).equals("jar 0.2.0") && read(root.resolve("home/custom/thing.txt")).equals("user folder in home"), "the installed version is untouched");
    }

    /** R15 release (D18): the by-hand recovery note exists while the items are swapped, and is gone afterwards. */
    static void recoverNoteDuringInstall(Path dir) throws Exception {
        Path root = fakeInstall(dir), note = root.resolve(Updater.RECOVER_NOTE);
        boolean[] seen = {false};
        Updater.testHook = item -> { if (item.equals("app")) seen[0] = Files.isRegularFile(note); };
        try {
            Updater.install(root, LOG::add);
        } finally {
            Updater.testHook = null;
        }
        check(seen[0], "the note is there while the program items are swapped");
        check(!Files.exists(note), "the note is removed after a good install");
        Path root2 = fakeInstall(dir.resolveSibling("note2"));
        Updater.testHook = item -> { if (item.equals("home")) throw new IllegalStateException("simulated failure"); };
        try {
            Updater.install(root2, LOG::add);
            throw new AssertionError("install should have failed");
        } catch (IOException expected) {
            // fine
        } finally {
            Updater.testHook = null;
        }
        check(!Files.exists(root2.resolve(Updater.RECOVER_NOTE)), "the note is removed after a rollback");
        Updater.writeRecoverNote(root2);
        String text = read(root2.resolve(Updater.RECOVER_NOTE));
        check(text.contains(Updater.PREVIOUS) && text.contains(Updater.JOURNAL), "the note names previous-version and the journal");
    }

    /** R15 release (D19): the relaunch check also tries the port the new version wrote to server.port after the launch. */
    static void relaunchFollowsMovedPort(Path dir) throws Exception {
        Path f = dir.resolve("home/logs/server.port");
        long since = System.currentTimeMillis();
        check(Updater.startedPorts(dir, 7778, since).equals(List.of(7778)), "no port file: only the old port");
        write(f, "53455");
        check(Updater.startedPorts(dir, 7778, since).equals(List.of(7778, 53455)), "a port written after the launch is tried too: " + Updater.startedPorts(dir, 7778, since));
        Files.setLastModifiedTime(f, java.nio.file.attribute.FileTime.fromMillis(since - 60_000));
        check(Updater.startedPorts(dir, 7778, since).equals(List.of(7778)), "an old port file (carried over) is ignored");
        write(f, "not a port");
        check(Updater.startedPorts(dir, 7778, since).equals(List.of(7778)), "garbage is ignored");
        write(f, "7778");
        check(Updater.startedPorts(dir, 7778, since).equals(List.of(7778)), "no duplicate");
    }

    static void cardNoticeSkipsFailed() {
        JsonObject m = com.google.gson.JsonParser.parseString("{\"lastUpdate\":{\"failed\":[{\"file\":\"cardsfolder/a/a.txt\",\"newerEngine\":true},"
                + "{\"file\":\"cardsfolder/b/b.txt\",\"newerEngine\":false}]}}").getAsJsonObject();
        check(AppUpdate.needsNewerEngine(m).equals(java.util.Set.of("cardsfolder/a/a.txt", "cardsfolder/b/b.txt")), "failed scripts are not offered again");
        check(AppUpdate.needsNewerEngine(new JsonObject()).isEmpty(), "no manifest: nothing skipped");
    }

    static void deleteQuietly(Path p) {
        try (Stream<Path> s = Files.walk(p)) {
            s.sorted(Comparator.reverseOrder()).forEach(x -> x.toFile().delete());
        } catch (IOException e) {
            // ignore
        }
    }
}
