// mtg-ar bridge tests. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.jar.JarOutputStream;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import com.google.gson.JsonObject;

/**
 * 0.3.3 (install hunt 2): starting, updating and saving, on temporary installs with a small stand-in for the app server (the
 * real launcher and updater classes, free ports, own data and Documents folders; no Forge, no window).
 *
 * Usage: java -cp bridge/build;forge.jar mtgar.bridge.InstallTests [names]     (also part of LiveTests)
 */
final class InstallTests {
    private InstallTests() {}

    public static void main(String[] args) {
        int bad = 0;
        for (var t : all().entrySet()) {
            if (args.length > 0 && !List.of(args).contains(t.getKey())) continue;
            long t0 = System.currentTimeMillis();
            try {
                t.getValue().run();
                System.out.println("PASS " + t.getKey() + " (" + (System.currentTimeMillis() - t0) / 1000.0 + " s)");
            } catch (Throwable e) {
                bad++;
                System.out.println("FAIL " + t.getKey() + ": " + e);
                e.printStackTrace(System.out);
            }
        }
        System.exit(bad == 0 ? 0 : 1);
    }

    static Map<String, UpdateTests.Test> all() {
        Map<String, UpdateTests.Test> m = new java.util.LinkedHashMap<>();
        m.put("startPlain", InstallTests::startPlain);
        m.put("startLoopbackBroken", InstallTests::startLoopbackBroken);
        m.put("startLoopbackBrokenServerOnly", InstallTests::startLoopbackBrokenServerOnly);
        m.put("startLoopbackBlocked", InstallTests::startLoopbackBlocked);
        m.put("startSecondAccount", InstallTests::startSecondAccount);
        m.put("startClickDuringRestart", InstallTests::startClickDuringRestart);
        m.put("replacedWhileRunning", InstallTests::replacedWhileRunning);
        m.put("startWhileBusy", InstallTests::startWhileBusy);
        m.put("startEndedEarly", InstallTests::startEndedEarly);
        m.put("startClickDuringUpdate", InstallTests::startClickDuringUpdate);
        m.put("startForeignWebServer", InstallTests::startForeignWebServer);
        m.put("starterDeckAfterCutStart", InstallTests::starterDeckAfterCutStart);
        m.put("updaterMessages", InstallTests::updaterMessages);
        m.put("updateLeftovers", InstallTests::updateLeftovers);
        m.put("updateDownloadRefused", InstallTests::updateDownloadRefused);
        m.put("updateNewerWhileReady", InstallTests::updateNewerWhileReady);
        m.put("savingBlocked", InstallTests::savingBlocked);
        m.put("recordsDamaged", InstallTests::recordsDamaged);
        m.put("binaryDeckFile", InstallTests::binaryDeckFile);
        m.put("storeLogPath", InstallTests::storeLogPath);
        m.put("settingsNoticeOnlyOnFailedWrite", InstallTests::settingsNoticeOnlyOnFailedWrite);
        m.put("macBrowserNative", InstallTests::macBrowserNative);
        m.put("oldCardUpdateAfterUnzip", InstallTests::oldCardUpdateAfterUnzip);
        m.put("oldCardUpdateFileInUse", InstallTests::oldCardUpdateFileInUse);
        m.put("oldCardUpdateOwnList", InstallTests::oldCardUpdateOwnList);
        m.put("cardCheckInstalledSince", InstallTests::cardCheckInstalledSince);
        m.put("updateSpaceReported", InstallTests::updateSpaceReported);
        m.put("clickGoesBackToTheGame", InstallTests::clickGoesBackToTheGame);
        return m;
    }

    static void check(boolean ok, String what) { LiveTests.check(ok, what); }

    // ------------------------------------------------------------------ a stand-in install

    /** The stand-in for TesterServer: the few routes the launcher uses. */
    private static final String SERVER = """
            package mtgar.bridge;
            import java.net.*; import java.util.*;
            public class TesterServer {
                public static void main(String[] a0) throws Exception {
                    String[] a = ArgsEnv.unwrap(a0);
                    Map<String, String> o = new HashMap<>();
                    for (int i = 0; i + 1 < a.length; i += 2) o.put(a[i], a[i + 1]);
                    String sock = System.getProperty("jdk.net.unixdomain.tmpdir", "none");
                    if (System.getenv("FAKE_SERVER_BROKEN") != null && sock.equals("none")) {
                        System.out.println("java.io.IOException: Unable to establish loopback connection");
                        Thread.sleep(120_000);   // the real one goes on loading its cards
                    }
                    String early = System.getenv("FAKE_EARLY_EXIT");   // the first server ends before the launcher has seen it answer
                    if (early != null && new java.io.File(System.getProperty("proliferate.root"), "early").createNewFile()) {
                        System.out.println("ENDED EARLY");
                        System.exit(Integer.parseInt(early));
                    }
                    Thread.sleep(Long.parseLong(System.getenv().getOrDefault("FAKE_DELAY", "0")));
                    String once = System.getenv("FAKE_RESTART_ONCE");   // restarted before the launcher saw it answer
                    if (once != null && new java.io.File(once).createNewFile()) System.exit(75);
                    var s = com.sun.net.httpserver.HttpServer.create(new InetSocketAddress("127.0.0.1", Integer.parseInt(o.get("--port"))), 50);
                    Map<String, String> say = new HashMap<>();
                    say.put("/app/", "<title>Proliferate</title>");
                    say.put("/api/status", "{\\"appRoot\\":\\"" + esc(System.getProperty("proliferate.root")) + "\\",\\"status\\":\\"idle\\",\\"sock\\":\\"" + esc(sock) + "\\",\\"pid\\":" + ProcessHandle.current().pid() + "}");
                    say.put("/api/decks", "{\\"folder\\":\\"" + esc(o.get("--my-decks")) + "\\"}");
                    say.put("/api/game/status", "{\\"running\\":" + (System.getenv("FAKE_GAME") != null) + "}");
                    for (var e : say.entrySet()) s.createContext(e.getKey(), x -> { while (new java.io.File(System.getProperty("proliferate.root"), "busy").exists()) { try { Thread.sleep(50); } catch (InterruptedException i) { } } byte[] b = e.getValue().getBytes("UTF-8"); x.sendResponseHeaders(200, b.length); x.getResponseBody().write(b); x.close(); });
                    for (var e : Map.of("/api/app/quit", 0, "/api/app/restart", 75).entrySet()) s.createContext(e.getKey(), x -> { x.sendResponseHeaders(204, -1); x.close(); new Thread(() -> {
                        String slow = System.getenv("FAKE_SLOW_EXIT");   // the real one also closes its port first and ends later
                        if (slow != null) { s.stop(0); try { Thread.sleep(Long.parseLong(slow)); } catch (InterruptedException i) { } }
                        System.exit(e.getValue()); }).start(); });
                    s.start();
                    System.out.println("SERVER UP");
                }
                static String esc(String s) { return s.replace("\\\\", "\\\\\\\\").replace("'", "\\\\u0027").replace("&", "\\\\u0026"); }
            }
            """;

    static final class Fake implements AutoCloseable {
        final Path dir, root;
        final int port, ws;
        final List<Process> started = new ArrayList<>();

        Fake(String name) throws Exception {
            dir = Files.createTempDirectory("prolif-inst");
            root = dir.resolve(name);
            int[] p = freePorts();
            port = p[0];
            ws = p[1];
            Path src = Files.createDirectories(dir.resolve("src/mtgar/bridge")).resolve("TesterServer.java"), out = Files.createDirectories(dir.resolve("classes"));
            Files.writeString(src, SERVER);
            Path ours = Path.of(ProliferateMain.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            java.io.ByteArrayOutputStream err = new java.io.ByteArrayOutputStream();
            int rc = javax.tools.ToolProvider.getSystemJavaCompiler().run(null, err, err, "-d", out.toString(), "-cp", ours.toString(), "-proc:none", src.toString());
            check(rc == 0, "the stand-in server compiles: " + err);
            Files.createDirectories(root.resolve("app"));
            try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(root.resolve("app/bridge.jar")))) {
                try (Stream<Path> s = Files.list(ours.resolve("mtgar/bridge"))) {
                    for (Path c : s.filter(f -> f.getFileName().toString().matches("(ProliferateMain|Updater|Release|ArgsEnv|IoCompat)(\\$.*)?\\.class")).toList()) add(jar, "mtgar/bridge/" + c.getFileName(), Files.readAllBytes(c));
                }
                add(jar, "mtgar/bridge/TesterServer.class", Files.readAllBytes(out.resolve("mtgar/bridge/TesterServer.class")));
                add(jar, "mtgar/bridge/version.txt", "0.3.3".getBytes());
                add(jar, "mtgar/bridge/release.properties", "store=off\nonline=off\n".getBytes());
            }
            Files.writeString(root.resolve("app/forge.jar"), "");
            Files.createDirectories(root.resolve("home/forge-run/res"));
            Files.createDirectories(root.resolve("home/web"));
            Files.writeString(root.resolve("Proliferate.exe"), "stand-in");
        }

        private static void add(JarOutputStream j, String name, byte[] b) throws IOException {
            j.putNextEntry(new ZipEntry(name));
            j.write(b);
            j.closeEntry();
        }

        /** Clicks the icon as this user; env = more environment (name, value, ...). Output goes to <dir>/<n>.txt. */
        Click click(String user, String... env) throws IOException {
            Path docs = dir.resolve(user).resolve("Documents").resolve("Proliferate"), out = dir.resolve("click-" + started.size() + ".txt");
            Files.createDirectories(docs.getParent());
            ProcessBuilder pb = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx64m",
                    "-cp", root.resolve("app/bridge.jar").toString(), "mtgar.bridge.ProliferateMain").redirectErrorStream(true).redirectOutput(out.toFile());
            pb.environment().putAll(Map.of("PROLIFERATE_NO_WINDOW", "1", "PROLIFERATE_DOCS_DIR", docs.toString(), "PROLIFERATE_DATA_DIR", dir.resolve(user).resolve("data").toString(),
                    "PROLIFERATE_PORT", "" + port, "PROLIFERATE_WS_PORT", "" + ws, "PROLIFERATE_START_WAIT", "60", "PROLIFERATE_HEAP_MB", "512"));
            pb.environment().remove("PROLIFERATE_" + Updater.FROM_UPDATER);
            for (int i = 0; i + 1 < env.length; i += 2) pb.environment().put(env[i], env[i + 1]);
            Process p = pb.start();
            started.add(p);
            return new Click(p, out);
        }

        String get(int port, String path) {
            try {
                return HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).timeout(java.time.Duration.ofSeconds(4)).build(),
                        HttpResponse.BodyHandlers.ofString()).body();
            } catch (Exception e) {
                return "";
            }
        }

        String waitFor(int port) throws Exception {
            for (int i = 0; i < 120; i++) {
                String s = get(port, "/api/status");
                if (!s.isEmpty()) return s;
                Thread.sleep(250);
            }
            return "";
        }

        /** The server's log of this user's start: in the install folder, on a Mac in the user's data folder (ProliferateMain.logsFolder). */
        Path log(String user) {
            return ProliferateMain.isMac() ? dir.resolve(user).resolve("data/logs/server.log") : root.resolve("home/logs/server.log");
        }

        @Override public void close() throws Exception {
            for (Process p : started) {   // only what this test started
                p.descendants().forEach(ProcessHandle::destroyForcibly);
                p.destroyForcibly();
            }
            for (Process p : started) p.waitFor(60, java.util.concurrent.TimeUnit.SECONDS);
            Thread.sleep(300);
            try { Updater.deleteTree(dir); } catch (IOException e) { System.out.println("  left " + dir + ": " + e); }
        }
    }

    record Click(Process p, Path out) {
        String text() throws IOException { return Files.readString(out); }
        /** Its exit code within seconds, or -99 when it still runs. */
        int ends(int seconds) throws Exception { return p.waitFor(seconds, java.util.concurrent.TimeUnit.SECONDS) ? p.exitValue() : -99; }
    }

    static int[] freePorts() throws IOException {
        try (java.net.ServerSocket a = new java.net.ServerSocket(0); java.net.ServerSocket b = new java.net.ServerSocket(0)) {
            return new int[] {a.getLocalPort(), b.getLocalPort()};
        }
    }

    // ------------------------------------------------------------------ issue #5: "Unable to establish loopback connection"

    /**
     * JAVA_TOOL_OPTIONS that break the real Java like the reported PCs: sockets = connecting to a socket file fails
     * ("Invalid argument: connect"), else the pair of sockets can't be made at all. Built from the JDK's own source
     * (lib/src.zip); null where that is missing.
     */
    static String breakJava(Path dir, boolean sockets) throws Exception {
        Path zip = Path.of(System.getProperty("java.home"), "lib", "src.zip");
        if (!Files.isRegularFile(zip) || !ProliferateMain.isWindows()) return null;
        String cls = sockets ? "UnixDomainSockets" : "PipeImpl", src;
        try (ZipFile z = new ZipFile(zip.toFile()); InputStream in = z.getInputStream(z.getEntry("java.base/sun/nio/ch/" + cls + ".java"))) {
            src = new String(in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
        String at = sockets ? "    static int connect(FileDescriptor fd, Path path) throws IOException {\n" : "        public Void run() throws IOException {\n";
        check(src.contains(at), "the JDK's " + cls + " looks as expected");
        src = src.replace(at, at + (sockets ? "if (true) throw new java.net.SocketException(\"Invalid argument: connect\");\n"
                : "if (true) throw new IOException(\"Unable to establish loopback connection\", new java.net.ConnectException(\"Connection timed out: connect\"));\n"));
        Path s = Files.createDirectories(dir.resolve("patch-src")).resolve(cls + ".java"), out = Files.createDirectories(dir.resolve("patch"));
        Files.writeString(s, src);
        java.io.ByteArrayOutputStream err = new java.io.ByteArrayOutputStream();
        int rc = javax.tools.ToolProvider.getSystemJavaCompiler().run(null, err, err, "-nowarn", "--patch-module", "java.base=" + dir.resolve("patch-src"), "-d", out.toString(), s.toString());
        check(rc == 0, "the broken " + cls + " compiles: " + err);
        return "--patch-module=java.base=\"" + out + "\"";
    }

    /** On a PC without the problem nothing changes: no socket property, one launcher, one server. A second click finds it. */
    static void startPlain() throws Exception {
        try (Fake f = new Fake("O'Brien & Söhne")) {
            Click a = f.click("anna");
            String st = f.waitFor(f.port);
            check(st.contains("\"sock\":\"none\""), "the server runs with Java's own way: " + st + a.text());
            check(f.click("anna").ends(20) == 0 && a.p.isAlive(), "a second click finds the running app (a folder with ' and &)");
            f.get(f.port, "/api/app/quit");
            check(a.ends(20) == 0, "Quit ends the launcher with 0");
            String log = Files.readString(f.log("anna"));
            check(log.contains("SERVER UP") && !log.contains("loopback"), "nothing about sockets in the log: " + log);
            if (ProliferateMain.isMac()) check(!Files.exists(f.root.resolve("home/logs")), "nothing is written inside Proliferate.app");
        }
    }

    static void startLoopbackBroken() throws Exception {
        try (Fake f = new Fake("Proliferate")) {
            String broken = breakJava(f.dir, true);
            if (broken == null) { System.out.println("  skipped: no lib/src.zip in this Java, or not Windows"); return; }
            Click a = f.click("anna", "JAVA_TOOL_OPTIONS", broken);
            String st = f.waitFor(f.port);
            check(st.contains("no-socket-files"), "launcher and server start without socket files: " + st + a.text());
            check(a.text().contains("starting again without them"), a.text());
            check(f.click("anna", "JAVA_TOOL_OPTIONS", broken).ends(30) == 0, "a second click finds it");
            f.get(f.port, "/api/app/quit");
            check(a.ends(20) == 0, "Quit ends both launchers with 0");
        }
    }

    /** The launcher is fine but the server's java.exe is not: it is started once more, the other way. */
    static void startLoopbackBrokenServerOnly() throws Exception {
        if (!ProliferateMain.isWindows()) { System.out.println("  skipped: only Windows starts the server a second time, without socket files"); return; }
        try (Fake f = new Fake("Proliferate")) {
            Click a = f.click("anna", "FAKE_SERVER_BROKEN", "1");
            String st = f.waitFor(f.port);
            check(st.contains("no-socket-files"), "the second server runs without socket files: " + st + a.text());
        }
    }

    static void startLoopbackBlocked() throws Exception {
        try (Fake f = new Fake("Proliferate")) {
            String broken = breakJava(f.dir, false);
            if (broken == null) { System.out.println("  skipped: no lib/src.zip in this Java, or not Windows"); return; }
            Click a = f.click("anna", "JAVA_TOOL_OPTIONS", broken);
            check(a.ends(30) == 1, "ends with 1");
            String t = a.text();
            check(t.contains("stops it from connecting to itself") && t.contains("What to try") && t.contains("runtime\\bin\\java.exe") && t.contains("timed out"), t);
            check(t.indexOf("What to try") == t.lastIndexOf("What to try"), "said once: " + t);
        }
    }

    // ------------------------------------------------------------------ two accounts, clicks at bad moments, other programs

    static void startSecondAccount() throws Exception {
        try (Fake f = new Fake("Proliferate")) {
            f.click("anna", "FAKE_GAME", "1");
            String anna = f.waitFor(f.port);
            Click b = f.click("ben");
            Path file = f.dir.resolve("ben/data/logs/server.port");
            for (int i = 0; i < 100 && !Files.exists(file); i++) Thread.sleep(200);
            int port = ProliferateMain.readPort(file);
            check(port > 0 && port != f.port, "Ben gets his own server: " + port + " " + b.text());
            check(f.get(port, "/api/decks").contains("ben") && f.get(f.port, "/api/decks").contains("anna"), "each with their own decks");
            check(f.get(f.port, "/api/status").equals(anna), "Anna's server goes on");
            check(Files.exists(f.dir.resolve("ben/data/logs/server.log")), "Ben's log is his own");
            check(f.click("ben").ends(20) == 0 && f.click("anna").ends(20) == 0, "second clicks find the own copy of each");
        }
    }

    /** 0.3.3: a new version unzipped over the running app: said, and only then. */
    static void replacedWhileRunning() throws Exception {
        Path root = Files.createTempDirectory("proliferate-033-replaced"), app = Files.createDirectories(root.resolve("app"));
        Path bridge = app.resolve("bridge.jar"), forge = app.resolve("forge.jar");
        byte[] old = new byte[200_000];
        new java.util.Random(1).nextBytes(old);
        try {
            Files.write(bridge, old);
            Files.write(forge, old);
            FilesReplaced.watch(null);
            Files.write(bridge, new byte[10]);
            check(!replacedNow() && !noticeUp(), "a run from the project, the Mac app: never");
            Files.write(bridge, old);
            FilesReplaced.watch(root.toFile());
            check(!replacedNow() && !noticeUp(), "nothing happened: nothing said");
            Files.setLastModifiedTime(forge, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() - 3_600_000));
            check(!replacedNow(), "the same file with another time (a drive's summer time)");
            Files.move(app, root.resolve("app-old"));   // the app's own updater moves the whole folder, and back if it fails
            check(!replacedNow(), "the folder is moved away");
            Files.move(root.resolve("app-old"), app);
            check(!replacedNow() && !noticeUp(), "and back");
            byte[] same = old.clone();
            same[same.length - 100]++;
            Files.write(forge, same);
            Files.setLastModifiedTime(forge, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() - 60_000));
            check(!FilesReplaced.look(), "not looked at more than every few seconds");
            check(replacedNow() && noticeUp(), "another file of the same size: said");
            Files.write(forge, old);
            check(replacedNow(), "it stays said: classes may be missing already");
            FilesReplaced.watch(root.toFile());
            Files.write(bridge, java.util.Arrays.copyOf(old, 150_000));
            check(replacedNow() && noticeUp(), "a new size (also half way through the copy): said");
        } finally {
            Notices.clear(FilesReplaced.ID);
            FilesReplaced.watch(null);
            Updater.deleteTree(root);
        }
    }

    private static boolean replacedNow() { return FilesReplaced.lookNow(); }

    private static boolean noticeUp() {
        for (var e : Notices.json()) if (e.getAsJsonObject().get("id").getAsString().equals(FilesReplaced.ID)) return true;
        return false;
    }

    /**
     * Two good ends. Nearly always the first launcher takes the start lock as soon as its server has ended: the click waits, finds
     * the app and leaves. On a very busy PC the click can be first: it then starts the server and stays, and the first launcher
     * leaves. Either way: one server, no crash message. (The limit is long because the click alone sits through a second
     * server start and an 8 s pause: 13 to 18 s on a quiet PC.)
     */
    static void startClickDuringRestart() throws Exception {
        clickDuringRestart(false);
        clickDuringRestart(true);   // the old server ends 15 s after its port is free: the click has started the app by then
        try (Fake f = new Fake("Proliferate")) {   // "restart" before the launcher has seen the server answer: no failed start
            Click a = f.click("anna", "FAKE_DELAY", "1000", "FAKE_RESTART_ONCE", f.dir.resolve("restarted").toString());
            check(!f.waitFor(f.port).isEmpty(), "the server is started again: " + a.text());
            check(a.p.isAlive() && Files.exists(f.dir.resolve("restarted")) && !a.text().contains("stopped while starting"), a.text());
        }
    }

    private static void clickDuringRestart(boolean slowExit) throws Exception {
        try (Fake f = new Fake("Proliferate")) {
            Click a = slowExit ? f.click("anna", "FAKE_DELAY", "1000", "FAKE_SLOW_EXIT", "15000") : f.click("anna", "FAKE_DELAY", "4000");
            String before = f.waitFor(f.port);
            f.get(f.port, "/api/app/restart");
            for (int i = 0; i < 100 && !ProliferateMain.portFree(f.port); i++) Thread.sleep(50);
            Thread.sleep(300);
            Click b = f.click("anna", "FAKE_DELAY", slowExit ? "1000" : "4000");
            for (int i = 0; i < 600 && a.p.isAlive() && b.p.isAlive(); i++) Thread.sleep(200);
            boolean clickLeft = !b.p.isAlive();
            Click left = clickLeft ? b : a, stays = clickLeft ? a : b;
            String both = " | first launcher: " + a.text() + " | click: " + b.text();
            check(left.ends(1) == 0 && stays.p.isAlive(), "one of the two launchers leaves, and well" + both);
            check(left.text().contains(clickLeft ? "already starting" : "already started again by another click"), "because it found the other one" + both);
            String after = f.waitFor(f.port);
            check(!after.isEmpty() && !after.equals(before), "the restarted server runs: " + after + both);
            check(!both.contains("stopped unexpectedly") && !both.contains("stopped while starting"), both);
            if (!clickLeft) System.out.println("  the click was first this time" + (slowExit ? " (slow end)" : ""));
            if (slowExit) return;   // the old server still wrote to the log when the new one started
            String log = Files.readString(f.log("anna"));
            check(log.indexOf("SERVER UP") == log.lastIndexOf("SERVER UP"), "one server in the log: " + log);
        }
    }

    /** "Restart now" or Quit from a page left open, before the launcher has seen the new server answer: no crash message. A crash still has one. */
    static void startEndedEarly() throws Exception {
        try (Fake f = new Fake("Proliferate")) {
            Click a = f.click("anna", "FAKE_EARLY_EXIT", "" + ProliferateMain.RESTART_EXIT);
            check(!f.waitFor(f.port).isEmpty() && a.p.isAlive(), "Restart: the server is started again: " + a.text());
            check(a.text().contains("Restart requested while starting") && !a.text().contains("stopped"), "and nothing is called a crash: " + a.text());
            check(f.click("anna").ends(20) == 0, "a second click finds it");
            f.get(f.port, "/api/app/quit");
            check(a.ends(20) == 0, "Quit ends the launcher with 0: " + a.text());
        }
        try (Fake f = new Fake("Proliferate")) {
            Click a = f.click("anna", "FAKE_EARLY_EXIT", "0");
            check(a.ends(30) == 0 && a.text().contains("closed while it was starting") && !a.text().contains("stopped"), "Quit: the launcher ends too, without a message: " + a.text());
        }
        try (Fake f = new Fake("Proliferate")) {
            Click a = f.click("anna", "FAKE_EARLY_EXIT", "1");
            check(a.ends(30) == 1 && a.text().contains("stopped while starting (exit code 1)"), "a server that crashes is still told: " + a.text());
        }
    }

    static void startClickDuringUpdate() throws Exception {
        if (ProliferateMain.isMac()) {
            // no updater ever runs there, so there is no swap to wait for: both ways into it refuse
            check(AppUpdate.manualInstall(), "the Mac app is replaced by hand or by install.sh");
            String no = "";
            try { AppUpdate.startDownload(); } catch (IllegalStateException e) { no = e.getMessage(); }
            check(no.contains("replaced, not updated in place"), "no download into the app: " + no);
            JsonObject r = AppUpdate.apply(() -> { throw new AssertionError("the app was closed for an update"); });
            check(r.has("error") && r.get("error").getAsString().startsWith("Get the new version"), "and no restart to update: " + r);
            System.out.println("  the click itself is skipped: the Mac app has no updater that swaps its folders (AppUpdate.manualInstall)");
            return;
        }
        try (Fake f = new Fake("Proliferate")) {
            stage(f.root, "0.3.4");
            Properties p = new Properties();
            p.setProperty("pid", String.valueOf(ProcessHandle.current().pid()));   // this test stands in for the updater
            Path pid = f.root.resolve(Updater.JOURNAL + ".pid");
            Updater.writeProps(pid, p);
            check(Updater.swapping(f.root), "the updater is about to swap");
            Click a = f.click("anna");
            check(a.ends(20) == 0 && a.text().contains("being updated"), "a click ends at once: " + a.text());
            check(ProliferateMain.portFree(f.port), "and starts nothing");
            Click u = f.click("anna", "PROLIFERATE_" + Updater.FROM_UPDATER, "1");
            check(!f.waitFor(f.port).isEmpty(), "the updater's own start is never held up: " + u.text());
            // 0.3.2's updater does not say who it is; it starts the new version after the swap
            Updater.deleteTree(f.root.resolve(Updater.NEW_DIR));
            check(Updater.working(f.root) && !Updater.swapping(f.root), "after the swap nothing waits");
            // a number that another program has now: the file is older than that program
            Files.setLastModifiedTime(pid, java.nio.file.attribute.FileTime.fromMillis(ProcessHandle.current().info().startInstant().orElseThrow().toEpochMilli() - 60_000));
            stage(f.root, "0.3.4");
            check(!Updater.working(f.root) && !Updater.swapping(f.root), "another program with the updater's old number is not the updater");
        }
    }

    static void stage(Path root, String version) throws IOException {
        Path n = root.resolve(Updater.NEW_DIR);
        for (String d : List.of("app", "runtime", "home/forge-run/res", "home/web")) Files.createDirectories(n.resolve(d));
        Files.writeString(n.resolve("app/bridge.jar"), version);
        Files.writeString(n.resolve("Proliferate.exe"), version);
        Properties p = new Properties();
        p.setProperty("version", version);
        Updater.writeProps(n.resolve(Updater.INFO), p);
    }

    /** 0.3.3: the icon clicked while the app is too busy to answer: no second one beside it; one that never answers again keeps nobody out. */
    static void startWhileBusy() throws Exception {
        try (Fake f = new Fake("Proliferate")) {
            Click a = f.click("anna");
            Path file = f.dir.resolve("anna/data/logs/server.port"), busy = f.root.resolve("busy");
            check(!f.waitFor(f.port).isEmpty(), "the app runs: " + a.text());
            for (int i = 0; i < 100 && !Files.exists(file); i++) Thread.sleep(100);
            Thread.sleep(500);
            Files.writeString(busy, "");
            Click b = f.click("anna");
            Thread.sleep(8000);
            Files.delete(busy);
            check(b.p().waitFor(20, java.util.concurrent.TimeUnit.SECONDS) && !b.text().contains("using ports"), "busy for 8 seconds: the click finds it, no second one: " + b.text());
            check(ProliferateMain.readPort(file) == f.port, "still the one on its own port");
            Files.writeString(busy, "");
            long t0 = System.currentTimeMillis();
            Click c = f.click("anna");
            for (int i = 0; i < 400 && !c.text().contains("using ports"); i++) Thread.sleep(100);
            long ms = System.currentTimeMillis() - t0;
            check(c.text().contains("using ports") && ms > 9000 && ms < 20_000, "it never answers: another one beside it after " + ms + " ms: " + c.text());
            if (!ProliferateMain.isWindows()) return;   // elsewhere the first one goes on writing into its renamed log
            Path two = f.log("anna").resolveSibling("server-2.log");
            for (int i = 0; i < 100 && !(Files.exists(two) && Files.readString(two).contains("SERVER UP")); i++) Thread.sleep(100);
            check(Files.readString(f.log("anna")).contains("SERVER UP") && Files.readString(two).contains("SERVER UP"), "each one has its own log");
            Files.delete(busy);
        }
    }

    static void startForeignWebServer() throws Exception {
        try (Fake f = new Fake("Proliferate")) {
            List<String> asked = java.util.Collections.synchronizedList(new ArrayList<>());
            var s = com.sun.net.httpserver.HttpServer.create(new InetSocketAddress("127.0.0.1", f.port), 10);
            s.createContext("/", x -> { asked.add(x.getRequestMethod() + " " + x.getRequestURI()); x.sendResponseHeaders(404, -1); x.close(); });
            s.start();
            try {
                long t0 = System.currentTimeMillis();
                Click a = f.click("anna");
                Path file = f.dir.resolve("anna/data/logs/server.port");
                for (int i = 0; i < 100 && !Files.exists(file); i++) Thread.sleep(100);
                long ms = System.currentTimeMillis() - t0;
                check(!f.get(ProliferateMain.readPort(file), "/app/").isEmpty(), "started on another port: " + a.text());
                check(asked.stream().allMatch(r -> r.startsWith("GET ")), "the other program is asked nothing but GET: " + asked);
                check(ms < 10_000, "without the 15 s wait: " + ms + " ms");
            } finally {
                s.stop(0);
            }
        }
    }

    static void starterDeckAfterCutStart() throws Exception {
        Path dir = Files.createTempDirectory("prolif-seed"), seed = Files.createDirectories(dir.resolve("seed")), decks = Files.createDirectories(dir.resolve("decks"));
        Files.writeString(seed.resolve("a.txt"), "1 Sol Ring");
        Files.createDirectory(decks.resolve(".a.txt.part"));   // the copy can't be made: like a start cut off right there
        Files.writeString(decks.resolve(".a.txt.part/x"), "x");
        Path clean = Files.createDirectories(dir.resolve("clean"));
        Files.writeString(clean.resolve(".starter-decks"), "");   // what a cut-off first start leaves: the list, and half a copy
        Files.writeString(clean.resolve(".a.txt.part"), "1 So");
        ProliferateMain.seedDecks(seed, clean);
        check(Files.readString(clean.resolve("a.txt")).equals("1 Sol Ring") && !Files.exists(clean.resolve(".a.txt.part")), "the next start brings the whole deck");
        Path empty = Files.createDirectories(dir.resolve("empty"));
        Files.createDirectory(seed.resolve("b.txt"));
        Files.writeString(seed.resolve("b.txt/x"), "x");   // a seed that can't be copied as a file: the copy stops half way
        try { ProliferateMain.seedDecks(seed, empty); } catch (IOException expected) { /* fine */ }
        check(Files.isRegularFile(empty.resolve(".starter-decks")), "the list is there before the copies");
        ProliferateMain.deleteTree(dir);
    }

    // ------------------------------------------------------------------ updates

    static void updaterMessages() throws Exception {
        Path dir = Files.createTempDirectory("prolif-upd"), root = dir.resolve("Proliferate");
        long old = Updater.retryMillis;
        Updater.retryMillis = 300;
        try {
            for (String d : List.of("app", "runtime", "home/forge-run/res", "home/web")) Files.createDirectories(root.resolve(d));
            Files.writeString(root.resolve("app/bridge.jar"), "old");
            Files.writeString(root.resolve("Proliferate.exe"), "old");
            Files.writeString(root.resolve("NOTICE.txt"), "old");
            stage(root, "0.3.4");
            Files.writeString(root.resolve(".update-new/NOTICE.txt"), "new");
            if (ProliferateMain.isWindows()) {
                Path result = dir.resolve("r.properties");
                try (var hold = new java.io.RandomAccessFile(root.resolve("app/bridge.jar").toFile(), "rw")) {
                    Updater.main(new String[] {"--root", root.toString(), "--result", result.toString(), "--no-relaunch", "--from", "0.3.3", "--to", "0.3.4"});
                }
                String error = Updater.readProps(result).getProperty("error");
                check(error.contains("\"app\" is in use") && error.contains("put back as it was") && !error.contains(root.toString()) && !error.contains("Nothing was changed"), error);
                check(!Files.exists(root.resolve(Updater.FAILED_DIR)), "no empty .update-failed stays");
                check(Files.readString(root.resolve("app/bridge.jar")).equals("old"), "the old version is there");
            }
            Updater.install(root, s -> { });
            check(Files.readString(root.resolve("NOTICE.txt")).equals("new"), "NOTICE.txt is updated too");
            Updater.rollback(root, s -> { });
            check(Files.readString(root.resolve("NOTICE.txt")).equals("old") && Files.exists(root.resolve(Updater.FAILED_DIR)), "and rolled back; a real failed version is kept");
        } finally {
            Updater.retryMillis = old;
            ProliferateMain.deleteTree(dir);
        }
    }

    static void updateLeftovers() throws Exception {
        Path dir = Files.createTempDirectory("prolif-tidy"), root = Files.createDirectories(dir.resolve("root")), upd = Files.createDirectories(dir.resolve("updates"));
        String old = System.getProperty("proliferate.data");
        System.setProperty("proliferate.data", dir.resolve("data").toString());
        try {
            Files.writeString(upd.resolve("Proliferate-9.9.9-windows.zip"), "x");
            Files.writeString(upd.resolve("Proliferate-9.9.9-windows.zip.part"), "x");
            Files.writeString(upd.resolve("last-update.properties"), "ok=true");
            stage(root, "9.9.9");
            AppUpdate.tidy(root, upd);
            check("9.9.9".equals(AppUpdate.stagedVersion(root)), "a waiting newer version stays");
            try (var s = Files.list(upd)) { check(s.map(p -> p.getFileName().toString()).toList().equals(List.of("last-update.properties")), "the zip and the .part are gone, the result stays"); }
            stage(root, "0.0.0-0");
            AppUpdate.tidy(root, upd);
            check(!Files.exists(root.resolve(Updater.NEW_DIR)), "an older one goes");
            Files.createDirectories(root.resolve(Updater.NEW_DIR).resolve("app"));
            Files.createDirectories(root.resolve(Updater.FAILED_DIR));
            AppUpdate.tidy(root, upd);
            try (var s = Files.list(root)) { check(s.findAny().isEmpty(), "half an update and an empty .update-failed go"); }
        } finally {
            if (old == null) System.clearProperty("proliferate.data"); else System.setProperty("proliferate.data", old);
            ProliferateMain.deleteTree(dir);
        }
    }

    static void updateDownloadRefused() throws Exception {
        Path dir = Files.createTempDirectory("prolif-ro");
        Files.createDirectories(dir.resolve(".write-test"));   // the test file can't be made: like a folder without permission
        String no = AppUpdate.cannotUpdateHere(dir);
        check(no != null && no.contains("cannot write to its folder") && no.contains("unzip"), String.valueOf(no));
        Files.delete(dir.resolve(".write-test"));
        check(AppUpdate.cannotUpdateHere(dir) == null, "a normal folder is fine");
        for (Exception e : List.of(new IOException("closed"), new java.net.SocketException("Connection reset"), new IOException("the download stopped early (3 of 9 bytes)"),
                new java.io.EOFException(), new java.net.UnknownHostException("github.com"), new java.net.http.HttpTimeoutException("request timed out")))
            check(AppUpdate.plain(e, dir).equals("the connection was lost"), e + " -> " + AppUpdate.plain(e, dir));
        check(AppUpdate.plain(new IOException("There is not enough space on the disk"), dir).startsWith("the disk is full"), "full disk");
        check(AppUpdate.plain(new IOException("the downloaded file does not match its signature"), dir).contains("signature"), "other reasons stay");
        ProliferateMain.deleteTree(dir);
        String root = System.getProperty("proliferate.root"), plat = System.getProperty("proliferate.updatePlatform");
        Path app = Files.createTempDirectory("prolif-mac");
        Files.createDirectories(app.resolve("app"));
        Files.writeString(app.resolve("app/bridge.jar"), "x");
        try {
            System.setProperty("proliferate.root", app.toString());
            System.setProperty("proliferate.updatePlatform", "mac");
            check(AppUpdate.packaged() && AppUpdate.packagedRoot() == null, "the Mac app is not \"running from the project\"");
            System.setProperty("proliferate.updatePlatform", "zip");
            check(!AppUpdate.packaged(), "a Windows folder without Proliferate.exe is");
        } finally {
            if (root == null) System.clearProperty("proliferate.root"); else System.setProperty("proliferate.root", root);
            if (plat == null) System.clearProperty("proliferate.updatePlatform"); else System.setProperty("proliferate.updatePlatform", plat);
            ProliferateMain.deleteTree(app);
        }
    }

    /** A forge-run as after unzipping a new version over one with a waiting card update, a backup and loose files. */
    private static Path unzippedOver() throws Exception {
        Path run = Files.createTempDirectory("prolif-cards").resolve("forge-run");
        put(run, "res/cardsfolder/cardsfolder.zip", "NEW cards");
        put(run, "res/tokenscripts/cardsfolder.zip", "NEW tokens");
        put(run, "res/editions/A.txt", "NEW edition");
        put(run, "res/cardsync.json", "{\"new\":1}");
        staged(run, "OLD");
        put(run, "backups/cards-20261201-101010/cardsfolder.zip", "OLD backup");
        put(run, "backups/cards-20261201-101010/backup.json", "{}");
        put(run, "res/cardsfolder/_cardsync/x.txt", "OLD loose");
        put(run, "res/tokenscripts/_cardsync/y.txt", "OLD loose");
        put(run, "cardsync-staging/z.txt", "OLD");
        put(run, "cardsync-auto.json", "{}");
        put(run, "res/cardsync-check.json", "{\"upToDate\":true}");
        put(run, "PACKED_FROM.txt", "x");   // no list of our own cards in this made-up folder; with one: oldCardUpdateOwnList, CardSyncTests
        return run;
    }

    private static void staged(Path run, String who) throws Exception {
        put(run, "cardsync-pending/cardsfolder.zip", who + " cards");
        put(run, "cardsync-pending/tokenscripts.zip", who + " tokens");
        put(run, "cardsync-pending/editions/A.txt", who + " edition");
        put(run, "cardsync-pending/cardsync.json", "{\"" + who + "\":1}");
        put(run, "cardsync-pending/apply.json", "{\"kind\":\"update\",\"editions\":[\"A.txt\"],\"deleteEditions\":[]"
                + (who.equals("OWN") ? ",\"app\":\"" + Release.current() + "\",\"keepsOurs\":true" : "") + "}");   // as CardSync.stage() writes it; 0.3.2 and older wrote neither
    }

    /** What check() hands to stage(): one changed edition. The list of our own cards (Plan.ours) came with fix/0.3.3-group4; without it there is nothing to set. */
    private static CardSync.Plan plan(CardSync cs, String commit) throws Exception {
        CardSync.Plan plan = new CardSync.Plan();
        plan.up = new CardSync.Upstream(commit, "2026-12-22T00:00:00Z", new java.util.HashMap<>(Map.of("editions/A.txt", "sha")));
        for (var f : CardSync.Plan.class.getDeclaredFields()) {
            if (!f.getName().equals("ours")) continue;
            var ours = CardSync.class.getDeclaredMethod("ours");
            ours.setAccessible(true);
            f.setAccessible(true);
            f.set(plan, ours.invoke(cs));
        }
        return plan;
    }

    private static void put(Path run, String file, String text) throws IOException {
        Files.createDirectories(run.resolve(file).getParent());
        Files.writeString(run.resolve(file), text);
    }

    private static String cards(Path run) throws IOException {
        return Files.readString(run.resolve("res/cardsfolder/cardsfolder.zip")) + ", " + Files.readString(run.resolve("res/tokenscripts/cardsfolder.zip")) + ", "
                + Files.readString(run.resolve("res/editions/A.txt"));
    }

    /** Every file below run with its text. */
    private static String all(Path run) throws IOException {
        StringBuilder b = new StringBuilder();
        try (Stream<Path> s = Files.walk(run)) {
            for (Path p : s.filter(Files::isRegularFile).sorted().toList()) b.append(run.relativize(p)).append('=').append(Files.readString(p)).append('\n');
        }
        return b.toString();
    }

    /** One start of an installed app (its folder has Proliferate.exe and app), as TesterServer does it. */
    private static String startCards(Path run) throws Exception {
        Path root = run.resolveSibling("install");
        Files.createDirectories(root.resolve("app"));
        Files.writeString(root.resolve("Proliferate.exe"), "");
        Path data = run.resolveSibling("data");
        String before = System.getProperty("proliferate.root"), dataBefore = System.getProperty("proliferate.data");
        StringBuilder log = new StringBuilder();
        System.setProperty("proliferate.root", root.toString());
        System.setProperty("proliferate.data", data.toString());
        try {
            put(data, "update-settings.json", "{\"autoInstallCards\":true}");
            AppUpdate.cardsAtStart(run, x -> log.append(x).append('\n'));
            check(AppUpdate.autoInstallCards(), "\"Install new cards automatically\" stays on");
        } finally {
            if (dataBefore == null) System.clearProperty("proliferate.data"); else System.setProperty("proliferate.data", dataBefore);
            if (before == null) System.clearProperty("proliferate.root"); else System.setProperty("proliferate.root", before);
        }
        return log.toString();
    }

    /** A version unzipped over the old folder keeps its own cards: nothing the old version staged or backed up covers them. */
    static void oldCardUpdateAfterUnzip() throws Exception {
        String fresh = "NEW cards, NEW tokens, NEW edition";
        Path run = unzippedOver();
        String log = startCards(run);
        check(cards(run).equals(fresh), "the new version's cards stay: " + cards(run) + "\n" + log);
        check(Files.readString(run.resolve("res/cardsync.json")).contains("new"), "and its list");
        for (String gone : List.of("cardsync-pending", "cardsync-staging", "backups", "res/cardsfolder/_cardsync", "res/tokenscripts/_cardsync", "cardsync-auto.json", "res/cardsync-check.json"))
            check(!Files.exists(run.resolve(gone)), gone + " is gone\n" + log);
        Path kept = run.resolve("cards-before-" + Release.current()).resolve("cards-20261201-101010/cardsfolder.zip");
        check(Files.readString(kept).equals("OLD backup"), "the old backup is kept under another name");
        check(new CardSync(run, x -> { }).latestBackup() == null, "Undo does not find it");
        String after = all(run);
        log = startCards(run);
        check(log.isEmpty(), "a second start says nothing, but it logged: " + log);
        String then = all(run);
        check(then.equals(after), "a second start changes no file:\nbefore: " + after + "\nafter: " + then);

        staged(run, "OWN");   // this version's own card update, with its backup
        put(run, "backups/cards-20261222-101010/cardsfolder.zip", "NEW cards");
        put(run, "backups/cards-20261222-101010/backup.json", "{\"app\":\"" + Release.current() + "\"}");
        log = startCards(run);
        check(cards(run).equals("OWN cards, OWN tokens, OWN edition"), "an update staged by this version goes in: " + cards(run) + "\n" + log);
        check(new CardSync(run, x -> { }).latestBackup() != null && Files.exists(kept), "with its Undo, and the old backup still there");

        staged(run, "OLD");   // back to 0.3.2, which stages an update, and this version unzipped over it again: the note is already there
        put(run, "cardsync-auto.json", "{}");
        put(run, "res/cardsfolder/cardsfolder.zip", "NEW cards");
        put(run, "res/tokenscripts/cardsfolder.zip", "NEW tokens");
        put(run, "res/editions/A.txt", "NEW edition");
        log = startCards(run);
        check(cards(run).equals(fresh) && !Files.exists(run.resolve("cardsync-pending")), "back and forth: the new version's cards stay: " + cards(run) + "\n" + log);
        check(Files.exists(kept) && !Files.exists(run.resolve("cardsync-auto.json")), "the first old backup is still there, the old card count is not");

        CardSync cs = new CardSync(run, x -> { });   // staged by the real CardSync: its mark must be there, or a start could remove it
        CardSync.Plan plan = plan(cs, "0123456789abcdef");
        cs.stage(plan, new java.util.LinkedHashMap<>(java.util.Map.of("editions/A.txt", "REAL edition".getBytes())), new java.util.HashSet<>(), new JsonObject(), new com.google.gson.JsonArray());
        log = startCards(run);
        check(cards(run).equals("NEW cards, NEW tokens, REAL edition"), "what CardSync itself staged goes in: " + cards(run) + "\n" + log);
        ProliferateMain.deleteTree(run.getParent());

        Path clean = Files.createTempDirectory("prolif-cards").resolve("forge-run");   // a first start without anything old
        put(clean, "res/cardsfolder/cardsfolder.zip", "NEW cards");
        put(clean, "res/cardsync.json", "{}");
        put(clean, "PACKED_FROM.txt", "x");   // as in unzippedOver
        String was = all(clean);
        log = startCards(clean);
        Files.delete(clean.resolve(AppUpdate.CARDS_STAMP));
        check(log.isEmpty() && all(clean).equals(was), "only the note of the version is new: " + log + all(clean));
        ProliferateMain.deleteTree(clean.getParent());
    }

    /** One old file in use: the other steps still run, nothing old is applied, and the next start finishes it. */
    static void oldCardUpdateFileInUse() throws Exception {
        if (!System.getProperty("os.name", "").startsWith("Windows")) return;   // only Windows keeps an open file from being deleted
        for (String busy : List.of("cardsync-pending/apply.json", "cardsync-pending/cardsfolder.zip", "backups/cards-20261201-101010/cardsfolder.zip")) {
            Path run = unzippedOver();
            String log;
            try (java.io.RandomAccessFile open = new java.io.RandomAccessFile(run.resolve(busy).toFile(), "r")) {   // without the right to delete
                log = startCards(run);
            }
            check(cards(run).startsWith("NEW cards, NEW tokens"), busy + ": the new cards stay: " + cards(run) + "\n" + log);
            check(log.contains("could not"), busy + ": said in the log: " + log);
            check(!Files.exists(run.resolve(AppUpdate.CARDS_STAMP)), busy + ": not marked as done");
            check(!Files.exists(run.resolve("res/cardsfolder/_cardsync")) && !Files.exists(run.resolve("cardsync-staging")), busy + ": the other steps ran\n" + log);
            log = startCards(run);
            check(cards(run).equals("NEW cards, NEW tokens, NEW edition") && !Files.exists(run.resolve("backups")) && !Files.exists(run.resolve("cardsync-pending"))
                    && Files.exists(run.resolve(AppUpdate.CARDS_STAMP)), busy + ": the next start finishes it\n" + log);
            ProliferateMain.deleteTree(run.getParent());
        }
        Path run = unzippedOver();   // a backup in use for two starts: this version's own card update goes in all the same
        try (java.io.RandomAccessFile open = new java.io.RandomAccessFile(run.resolve("backups/cards-20261201-101010/cardsfolder.zip").toFile(), "r")) {
            String log = startCards(run);
            check(log.contains("could not rename") && !Files.exists(run.resolve(AppUpdate.CARDS_STAMP)), "the backups could not be renamed: " + log);
            staged(run, "OWN");
            log = startCards(run);
            check(cards(run).equals("OWN cards, OWN tokens, OWN edition"), "the update staged by this version goes in: " + cards(run) + "\n" + log);
        }
        String log = startCards(run);
        check(cards(run).startsWith("OWN cards") && !Files.exists(run.resolve("backups")) && Files.exists(run.resolve(AppUpdate.CARDS_STAMP)), "free again: finished: " + log);
        ProliferateMain.deleteTree(run.getParent());
    }

    /**
     * As a player has it (no PACKED_FROM.txt), with an old backup in use: this version's own card update goes in with the list of
     * our own cards, and also if that list got lost, because stage() marked it (keepsOurs). Without that mark and without the list it waits.
     */
    static void oldCardUpdateOwnList() throws Exception {
        for (String state : List.of("list", "no list", "no list, no mark")) {
            Path run = unzippedOver();
            Files.delete(run.resolve("PACKED_FROM.txt"));
            zip(run, "res/cardsfolder/cardsfolder.zip", "z/zz_card.txt", "NEW cards");
            zip(run, "res/tokenscripts/cardsfolder.zip", "zz_token.txt", "NEW tokens");
            if (state.equals("list")) {
                String ours = "[metadata]\nCode=ZZO\nName=Zz Ours\n";
                put(run, "res/editions/Zz Ours.txt", ours);
                JsonObject e = new JsonObject(), files = new JsonObject(), list = new JsonObject();
                e.addProperty("sha", CardSync.blobSha(ours.getBytes(StandardCharsets.UTF_8)));
                e.add("before", new com.google.gson.JsonArray());
                e.addProperty("text", ours);
                files.add("editions/Zz Ours.txt", e);
                list.add("files", files);
                put(run, "res/proliferate-cards.json", list.toString());
            }
            try (java.io.RandomAccessFile open = new java.io.RandomAccessFile(run.resolve("backups/cards-20261201-101010/cardsfolder.zip").toFile(), "r")) {
                String log = startCards(run);
                check(zipped(run).equals("NEW cards, NEW tokens, NEW edition") && !Files.exists(run.resolve("cardsync-pending")), state + ": the old update is gone: " + zipped(run) + "\n" + log);
                if (System.getProperty("os.name", "").startsWith("Windows")) check(log.contains("could not rename"), state + ": the backup is in use: " + log);
                staged(run, "OWN");
                zip(run, "cardsync-pending/cardsfolder.zip", "z/zz_card.txt", "OWN cards");
                zip(run, "cardsync-pending/tokenscripts.zip", "zz_token.txt", "OWN tokens");
                Path apply = run.resolve("cardsync-pending/apply.json");
                if (state.endsWith("no mark")) Files.writeString(apply, Files.readString(apply).replace(",\"keepsOurs\":true", ""));
                log = startCards(run);
                boolean waits = state.endsWith("no mark");
                check(log.contains("proliferate-cards.json is missing") != state.equals("list"), state + ": the list: " + log);
                check(zipped(run).equals(waits ? "NEW cards, NEW tokens, NEW edition" : "OWN cards, OWN tokens, OWN edition"), state + ": " + zipped(run) + "\n" + log);
                check(Files.exists(apply) == waits, state + ": " + (waits ? "it waits" : "nothing waits any more") + "\n" + log);
            }
            ProliferateMain.deleteTree(run.getParent());
        }
    }

    /** Settings and the notice after a card update is in: nothing offered; after its Undo it is offered again; newer cards always are. */
    static void cardCheckInstalledSince() throws Exception {
        String a = "a".repeat(40), b = "b".repeat(40);
        Path run = Files.createTempDirectory("prolif-cards").resolve("forge-run");
        put(run, "res/cardsfolder/cardsfolder.zip", "NEW cards");
        put(run, "res/tokenscripts/cardsfolder.zip", "NEW tokens");
        put(run, "res/editions/A.txt", "NEW edition");
        put(run, "PACKED_FROM.txt", "x");   // as in unzippedOver
        startCards(run);
        checked(run, a);
        check(offered(run).equals("Settings true, notice true"), "checked, not installed: " + offered(run));
        CardSync cs = new CardSync(run, x -> { });
        CardSync.Plan plan = plan(cs, a);
        cs.stage(plan, new java.util.LinkedHashMap<>(Map.of("editions/A.txt", "REAL edition".getBytes())), new java.util.HashSet<>(), new JsonObject(), new com.google.gson.JsonArray());
        String log = startCards(run);
        check(cards(run).endsWith("REAL edition"), "installed: " + cards(run) + "\n" + log);
        check(offered(run).equals("Settings false, notice false"), "installed and restarted: " + offered(run));
        checked(run, b);
        check(offered(run).equals("Settings true, notice true"), "newer cards: " + offered(run));
        checked(run, a);
        Path record = run.resolve("res/cardsync.json");
        String was = Files.readString(record);
        JsonObject m = com.google.gson.JsonParser.parseString(was).getAsJsonObject();
        for (String error : List.of("download failed: HTTP 503", "unknown parameter Station$")) {
            m.getAsJsonObject("lastUpdate").add("failed", com.google.gson.JsonParser.parseString("[{\"file\":\"cardsfolder/z/z.txt\",\"error\":\"" + error + "\"}]"));
            Files.writeString(record, m.toString());
            check(offered(run).startsWith("Settings " + error.startsWith("download")), error + ": " + offered(run));
        }
        Files.writeString(record, was);
        JsonObject r = new CardSync(run, x -> { }).rollback();
        check(r.get("ok").getAsBoolean(), "undone: " + r);
        log = startCards(run);
        check(cards(run).endsWith("NEW edition"), "undone and restarted: " + cards(run) + "\n" + log);
        check(offered(run).equals("Settings true, notice true"), "offered again after the Undo: " + offered(run));
        ProliferateMain.deleteTree(run.getParent());
    }

    /** The two files a check leaves, from a minute ago: one new card. */
    private static void checked(Path run, String commit) throws IOException {
        String at = java.time.Instant.now().minusSeconds(60).toString();
        put(run, "res/cardsync-check.json", "{\"upstreamCommit\":\"" + commit + "\",\"checkedAt\":\"" + at + "\",\"new\":1,\"changed\":0,\"upToDate\":false}");
        put(run, "cardsync-auto.json", "{\"upstreamCommit\":\"" + commit + "\",\"checkedAt\":\"" + at + "\",\"checkedAtMs\":" + (System.currentTimeMillis() - 60_000) + ",\"newCards\":1,\"changedCards\":0}");
    }

    /** Whether Settings (the stored check) and the notice offer cards. */
    private static String offered(Path run) throws Exception {
        var shared = CardSync.class.getDeclaredField("shared");
        shared.setAccessible(true);
        Object before = shared.get(null);
        String data = System.getProperty("proliferate.data");
        try {
            System.setProperty("proliferate.data", run.resolveSibling("data").toString());
            shared.set(null, new CardSync(run, x -> { }));
            return "Settings " + !CardSync.shared().status().getAsJsonObject("lastCheck").get("upToDate").getAsBoolean()
                    + ", notice " + AppUpdate.cardsJson().get("available").getAsBoolean();
        } finally {
            shared.set(null, before);
            if (data == null) System.clearProperty("proliferate.data"); else System.setProperty("proliferate.data", data);
        }
    }

    private static void zip(Path run, String file, String entry, String text) throws IOException {
        Files.createDirectories(run.resolve(file).getParent());
        try (var z = new java.util.zip.ZipOutputStream(Files.newOutputStream(run.resolve(file)))) {
            z.putNextEntry(new java.util.zip.ZipEntry(entry));
            z.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    /** cards(), for real zips. */
    private static String zipped(Path run) throws IOException {
        StringBuilder b = new StringBuilder();
        for (String[] x : new String[][] {{"res/cardsfolder/cardsfolder.zip", "z/zz_card.txt"}, {"res/tokenscripts/cardsfolder.zip", "zz_token.txt"}}) {
            try (var z = new java.util.zip.ZipFile(run.resolve(x[0]).toFile())) {
                b.append(new String(z.getInputStream(z.getEntry(x[1])).readAllBytes(), StandardCharsets.UTF_8)).append(", ");
            }
        }
        return b + Files.readString(run.resolve("res/editions/A.txt"));
    }

    /** The free space the page asks for before the download; nothing at all when it is not known. */
    static void updateSpaceReported() throws Exception {
        long mb = 1L << 20, zip = 119 * mb;
        check(said(900 * mb, 900 * mb, true, zip).equals(900 * mb + "/-"), "one drive: free only, the page knows the rest");
        for (long[] x : new long[][] {{0, 900 * mb}, {900 * mb, 0}, {0, 0}}) for (boolean same : new boolean[] {true, false})
            check(said(x[0], x[1], same, zip).equals("-/-"), "an unreadable drive: nothing is said");
        check(said(300 * mb, 9000 * mb, false, zip).startsWith(300 * mb + "/"), "two drives: the full install drive");
        String c = said(9000 * mb, 400 * mb, false, zip);
        check(c.equals(400 * mb + "/" + 288 * mb), "400 MB left on C: is enough for the download there: " + c);
        check(said(9000 * mb, 400 * mb, false, 0).equals(400 * mb + "/-"), "size not known yet: the smaller one");
        Path dir = Files.createTempDirectory("prolif-space");
        JsonObject o = new JsonObject();
        AppUpdate.space(o, dir, dir.resolve("not/made/yet"), zip);
        long real = dir.toFile().getUsableSpace();
        check(Math.abs(o.get("freeBytes").getAsLong() - real) < 500 * mb && !o.has("needBytes"), "the real drive: " + o + " " + real);
        ProliferateMain.deleteTree(dir);
    }

    private static String said(long root, long updates, boolean same, long zip) {
        JsonObject o = new JsonObject();
        AppUpdate.space(o, root, updates, same, zip);
        return (o.has("freeBytes") ? o.get("freeBytes").getAsString() : "-") + "/" + (o.has("needBytes") ? o.get("needBytes").getAsString() : "-");
    }

    /** The daily check while an update waits: only a newer, signed version replaces it. */
    static void updateNewerWhileReady() throws Exception {
        if (Release.config().notReady() != null || System.getenv("PROLIFERATE_UPDATE_URL") == null) {
            // the release address comes from the environment, so this runs in a Java of its own
            var k = java.security.KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
            String[] answer = {""};
            var s = com.sun.net.httpserver.HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 10);
            s.createContext("/latest.json", x -> { byte[] b = answer[0].getBytes(StandardCharsets.UTF_8); x.sendResponseHeaders(b.length == 0 ? 404 : 200, b.length == 0 ? -1 : b.length); if (b.length > 0) x.getResponseBody().write(b); x.close(); });
            s.createContext("/say", x -> {
                String[] q = x.getRequestURI().getQuery().split(",");
                String sha = "a".repeat(64);
                try {
                    answer[0] = q[0].equals("none") ? "" : q[0].equals("junk") ? "<html>blocked</html>" : UpdateTests.manifestJson(q[0], "https://example.org/P.zip", 9, sha, q[1].equals("good") ? Release.sign(k.getPrivate(), q[0], sha) : "AAAA");
                } catch (Exception e) { throw new IOException(e); }
                x.sendResponseHeaders(204, -1); x.close(); });
            s.start();
            Path data = Files.createTempDirectory("prolif-ready");
            try {
                String base = "http://127.0.0.1:" + s.getAddress().getPort();
                ProcessBuilder pb = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Dproliferate.data=" + data, "-Dproliferate.updatePlatform=zip",
                        "-cp", System.getProperty("java.class.path"), "mtgar.bridge.InstallTests", "updateNewerWhileReady").redirectErrorStream(true);
                pb.environment().putAll(Map.of("PROLIFERATE_UPDATE_URL", base + "/latest.json", "PROLIFERATE_UPDATE_KEY", java.util.Base64.getEncoder().encodeToString(k.getPublic().getEncoded())));
                Process p = LiveTests.atMost(300, pb.start());
                String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                check(p.waitFor() == 0, out);
            } finally {
                s.stop(0);
                ProliferateMain.deleteTree(data);
            }
            return;
        }
        String say = System.getenv("PROLIFERATE_UPDATE_URL").replace("latest.json", "say?");
        HttpClient http = HttpClient.newHttpClient();
        AppUpdate.latest = new AppUpdate.Manifest("9.0.0", "", "", "https://example.org/P.zip", 9, "a".repeat(64), "x");
        AppUpdate.state = "ready";
        AppUpdate.lastCheck = "2026-01-01T00:00:00Z";
        check(AppUpdate.dueForCheck(), "a waiting update does not stop the daily check");
        for (String q : List.of("none,x", "9.0.0,good", "8.0.0,good", "9.1.0,bad")) {
            http.send(HttpRequest.newBuilder(URI.create(say + q)).build(), HttpResponse.BodyHandlers.discarding());
            AppUpdate.check(true);
            check(AppUpdate.state.equals("ready") && AppUpdate.latest.version().equals("9.0.0"), q + " leaves 9.0.0 ready: " + AppUpdate.state);
        }
        // fb-0185: players closed and opened the app themselves, which never installs it: the line says so (here: a filtered GitHub)
        http.send(HttpRequest.newBuilder(URI.create(say + "junk,x")).build(), HttpResponse.BodyHandlers.discarding());
        AppUpdate.check();
        check(AppUpdate.state.equals("ready") && AppUpdate.message.contains("Closing and opening Proliferate yourself doesn't install it"), "still ready, and says what installs it: " + AppUpdate.state + " " + AppUpdate.message);
        http.send(HttpRequest.newBuilder(URI.create(say + "9.1.0,good")).build(), HttpResponse.BodyHandlers.discarding());
        AppUpdate.check(true);
        check(AppUpdate.state.equals("available") && AppUpdate.latest.version().equals("9.1.0"), "9.1.0 is offered instead: " + AppUpdate.state + " " + AppUpdate.message);
    }

    // ------------------------------------------------------------------ saving

    static JsonObject notice(String id) {
        for (var e : Notices.json()) if (e.getAsJsonObject().get("id").getAsString().startsWith(id)) return e.getAsJsonObject();
        return null;
    }

    static void savingBlocked() throws Exception {
        Path docs = Files.createTempDirectory("prolif-docs");
        var denied = new java.nio.file.AccessDeniedException(docs.resolve("decks/.Krenko.txt.saving").toString());
        String w = Notices.words(denied, docs.toFile());
        check(w.startsWith("Not saved: Proliferate can't write to the folder") && w.contains("Windows Security") == !ProliferateMain.isMac() && !w.contains(".saving"), w);
        check(Notices.words(new java.nio.file.NoSuchFileException(docs.resolve(".a.txt.saving").toString()), docs.toFile()).startsWith("Not saved"), "Controlled folder access's \"no such file\"");
        check(Notices.words(new IllegalArgumentException("give the deck a name"), docs.toFile()).equals("give the deck a name"), "other errors stay as they are");
        // a finished game that can't be written: told, and kept for the next one
        RecordsStore r = new RecordsStore(docs.resolve("records.json"));
        Files.createDirectory(docs.resolve("records.json.tmp"));   // the write fails
        Files.writeString(docs.resolve("records.json.tmp/x"), "x");
        JsonObject g = new JsonObject();
        g.addProperty("result", "win");
        boolean failed = false;
        try { r.add(g); } catch (IOException e) { failed = true; Notices.notSaved(Notices.GAME, "Your last game was", r.file, e); }
        check(failed && notice(Notices.GAME) != null && notice(Notices.GAME).get("title").getAsString().equals("Your last game was not saved"), "told");
        Files.delete(docs.resolve("records.json.tmp/x"));
        Files.delete(docs.resolve("records.json.tmp"));
        r.add(g);
        check(new RecordsStore(r.file).list(null, 0).get("total").getAsInt() == 2 && notice(Notices.GAME) == null, "the next save brings both games and takes the notice away");
        // at the start
        Notices.checkFolders(docs.resolve("decks").toFile(), docs.resolve("prefs.json"), r);
        check(notice(Notices.SAVE) == null, "a folder that can be written: nothing to say");
        try (var s = Files.list(docs)) { check(s.noneMatch(p -> p.getFileName().toString().startsWith(".write-test")), "no test file stays"); }
        if (ProliferateMain.isWindows()) {
            String me = System.getProperty("user.name");
            icacls(docs, "/deny", me + ":(WD,AD)");
            try {
                Notices.checkFolders(docs.resolve("decks").toFile(), docs.resolve("prefs.json"), r);
                check(notice(Notices.SAVE) != null && notice(Notices.SAVE).get("text").getAsString().contains("access denied"), "a blocked folder is told at the start");
            } finally {
                icacls(docs, "/remove:d", me);
                Notices.clear(Notices.SAVE);
            }
        }
        ProliferateMain.deleteTree(docs);
    }

    private static void icacls(Path p, String... a) throws Exception {
        List<String> c = new ArrayList<>(List.of("icacls", p.toString()));
        c.addAll(List.of(a));
        LiveTests.atMost(120, new ProcessBuilder(c).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()).waitFor();
    }

    static void recordsDamaged() throws Exception {
        Path docs = Files.createTempDirectory("prolif-rec");
        RecordsStore r = new RecordsStore(docs.resolve("records.json"));
        JsonObject g = new JsonObject();
        g.addProperty("result", "win");
        r.add(g);
        r.add(g);
        Files.writeString(r.file, "{\"version\":1,\"records\":[{\"resu");
        RecordsStore again = new RecordsStore(r.file);
        again.check();
        check(notice("records-damaged") != null && notice("records-damaged").get("text").getAsString().contains("backup"), "told at the start");
        check(Files.exists(docs.resolve("records.damaged.json")), "the damaged file is kept");
        check(again.list(null, 0).get("total").getAsInt() == 1, "the backup is used");
        Notices.clear(notice("records-damaged").get("id").getAsString());
        ProliferateMain.deleteTree(docs);
    }

    static void binaryDeckFile() throws Exception {
        Path dir = Files.createTempDirectory("prolif-bin");
        byte[] b = new byte[4000];
        new java.util.Random(7).nextBytes(b);
        Files.write(dir.resolve("photo.txt"), b);
        Files.writeString(dir.resolve("deck.txt"), "1 Lim-D\u00FBl's Vault\r\n\t2 Island\u000B\r\n\u001A");
        Files.write(dir.resolve("utf16.txt"), "\uFEFF1 Sol Ring\r\n".getBytes(StandardCharsets.UTF_16LE));
        check(Notices.NOT_A_DECK.equals(Notices.notADeck(dir.resolve("photo.txt").toFile())), "a picture is refused in words");
        check(Notices.notADeck(dir.resolve("deck.txt").toFile()) == null && Notices.notADeck(dir.resolve("utf16.txt").toFile()) == null, "deck lists are not");
        JsonObject o = new TesterServer(dir.toFile(), dir.toFile(), dir.resolve("p.html").toFile()).deckFile("photo.txt");
        check(o.get("error").getAsString().equals("photo.txt: " + Notices.NOT_A_DECK) && !o.has("text"), o.toString());
        check("text".equals(Notices.missing(new JsonObject(), "text")), "/api/check names the missing field");
        ProliferateMain.deleteTree(dir);
    }

    /** A page closed in the middle of a save is not "Your settings were not saved"; a failed write is. */
    static void settingsNoticeOnlyOnFailedWrite() throws Exception {
        Path dir = Files.createTempDirectory("prolif-prefs");
        AppServer s = new AppServer(dir.toFile(), dir);
        Path file = dir.resolve("prefs.json");
        s.prefs = new AppServer.Prefs(file);
        String good = "{\"set\":{\"app.test\":\"1\"}}";
        Notices.clear(Notices.SETTINGS);
        String cut = post(s, new InputStream() {
            @Override public int read() throws IOException { throw new IOException("connection reset"); }
        });
        check(cut.contains("connection reset") && notice(Notices.SETTINGS) == null && !Files.exists(file), "a cut-off request: no notice: " + cut);
        Files.createDirectories(file.resolve("x"));   // a folder where the file should be: the write fails
        String failed = post(s, new java.io.ByteArrayInputStream(good.getBytes(StandardCharsets.UTF_8)));
        check(failed.contains("error") && notice(Notices.SETTINGS) != null, "a failed write is told: " + failed);
        post(s, new InputStream() {
            @Override public int read() throws IOException { throw new IOException("connection reset"); }
        });
        check(notice(Notices.SETTINGS) != null, "a cut-off request does not take it away");
        ProliferateMain.deleteTree(file);
        String saved = post(s, new java.io.ByteArrayInputStream(good.getBytes(StandardCharsets.UTF_8)));
        check(Files.isRegularFile(file) && notice(Notices.SETTINGS) == null, "the next good save does: " + saved);
        ProliferateMain.deleteTree(dir);
    }

    private static String post(AppServer s, InputStream body) throws Exception {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        HttpCall.Headers h = new HttpCall.Headers() {
            @Override public String getFirst(String name) { return null; }
            @Override public void set(String name, String value) { }
        };
        s.handle(new HttpCall() {
            @Override public URI getRequestURI() { return URI.create("/api/prefs"); }
            @Override public String getRequestMethod() { return "POST"; }
            @Override public Headers getRequestHeaders() { return h; }
            @Override public Headers getResponseHeaders() { return h; }
            @Override public InputStream getRequestBody() { return body; }
            @Override public java.io.OutputStream getResponseBody() { return out; }
            @Override public void sendResponseHeaders(int code, long length) { }
            @Override public void setStreams(InputStream in, java.io.OutputStream o) { }
            @Override public void close() { }
        });
        return out.toString(StandardCharsets.UTF_8);
    }

    /** Another click on the icon: the running game, tournament or deck test, else Home (a Mac player's report). */
    static void clickGoesBackToTheGame() throws Exception {
        Map<String, String> say = new java.util.concurrent.ConcurrentHashMap<>();
        var s = com.sun.net.httpserver.HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 10);
        s.createContext("/", x -> {
            byte[] b = say.getOrDefault(x.getRequestURI().getPath(), "").getBytes(StandardCharsets.UTF_8);
            x.sendResponseHeaders(b.length == 0 ? 404 : 200, b.length == 0 ? -1 : b.length);
            if (b.length > 0) x.getResponseBody().write(b);
            x.close();
        });
        s.start();
        int port = s.getAddress().getPort();
        try {
            check(ProliferateMain.placeToOpen(port).isEmpty(), "a server that says nothing: Home");
            say.put("/api/game/status", "{\n  \"ready\": true,\n  \"running\": false,\n  \"over\": true,\n  \"status\": \"over\"\n}");
            say.put("/api/tournament/status", "{\"status\": \"idle\"}");
            say.put("/api/status", "{\"status\": \"done\"}");
            check(ProliferateMain.placeToOpen(port).isEmpty(), "everything finished: Home");
            say.put("/api/status", "{\"status\": \"running\"}");
            check(ProliferateMain.placeToOpen(port).equals("#/lab?tab=test&pick=1"), "a deck test");
            say.put("/api/tournament/status", "{\"status\": \"paused\"}");
            check(ProliferateMain.placeToOpen(port).equals("#/tournament"), "a tournament");
            say.put("/api/game/status", "{\n  \"running\": true,\n  \"watch\": true\n}");
            check(ProliferateMain.placeToOpen(port).equals("#/game"), "a watched game comes first");
        } finally {
            s.stop(0);
        }
        check(ProliferateMain.placeToOpen(port).isEmpty(), "no server: Home");
        Process alive = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "jshell").toString()).start();   // waits for its input
        try {
            check(ProliferateMain.stillOpening(alive, false, true, false), "the first window is still coming up: no second one");
            check(!ProliferateMain.stillOpening(alive, true, true, false) && !ProliferateMain.stillOpening(alive, false, true, true)
                    && !ProliferateMain.stillOpening(alive, false, false, false) && !ProliferateMain.stillOpening(null, false, true, false), "else a click opens one");
        } finally {
            alive.descendants().forEach(ProcessHandle::destroy);
            alive.destroy();
            LiveTests.atMost(60, alive).waitFor();
        }
        check(!ProliferateMain.stillOpening(alive, false, true, false), "a window that was closed: a click opens one");
    }

    static void macBrowserNative() {
        check(ProliferateMain.Launcherless.macNative("aarch64", true).equals(List.of("/usr/bin/arch", "-arm64", "-x86_64")), "Apple silicon: the browser's Apple half first");
        check(ProliferateMain.Launcherless.macNative("x86_64", true).isEmpty() && ProliferateMain.Launcherless.macNative("aarch64", false).isEmpty(), "Intel, or no arch: as before");
    }

    static void storeLogPath() {
        Path local = Path.of("C:\\Users\\a\\AppData\\Local"), log = local.resolve("Proliferate").resolve("logs").resolve("server.log");
        if (!ProliferateMain.isWindows()) { System.out.println("  skipped: the Store version is for Windows"); return; }
        check(local.resolve("Packages\\Proliferate.Proliferate_abc123\\LocalCache\\Local\\Proliferate\\logs\\server.log")
                .equals(ProliferateMain.inPackage("Proliferate.Proliferate_0.3.3.0_x64__abc123", local, log)), "the package's own folder");
        check(ProliferateMain.inPackage("Proliferate", local, log) == null, "a zip install has none");
    }
}
