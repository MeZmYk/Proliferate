// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * R14 release audit (docs/QA-R14/release.md): the launcher's helpers (heap size, log rotation, port file, log tail),
 * the game WebSocket's origin guard (a web page from another site must not get a seat), and the update unpacker
 * cleaning up after a bad zip. No network, no Forge game; ports 7970-7979 only.
 */
final class ReleaseTests {
    private ReleaseTests() {}

    static void check(boolean ok, String what) { LiveTests.check(ok, what); }

    /** ProliferateMain.heapFor: 40% of the RAM, 1.5 to 2.5 GB; unknown RAM -> 2.5 GB. */
    static void launcherHeap() {
        long gb = 1024L * 1024 * 1024;
        check(ProliferateMain.heapFor(-1) == 2560, "unknown RAM -> 2560, got " + ProliferateMain.heapFor(-1));
        check(ProliferateMain.heapFor(2 * gb) == 1536, "2 GB -> 1536 floor, got " + ProliferateMain.heapFor(2 * gb));
        check(ProliferateMain.heapFor(4 * gb) == 1638, "4 GB -> 1638, got " + ProliferateMain.heapFor(4 * gb));
        check(ProliferateMain.heapFor(6 * gb) == 2457, "6 GB -> 2457, got " + ProliferateMain.heapFor(6 * gb));
        check(ProliferateMain.heapFor(8 * gb) == 2560, "8 GB -> 2560 cap, got " + ProliferateMain.heapFor(8 * gb));
        check(ProliferateMain.heapFor(64 * gb) == 2560, "64 GB -> 2560 cap, got " + ProliferateMain.heapFor(64 * gb));
        long phys = ProliferateMain.physicalMemory();
        check(phys != 0, "physicalMemory answers (-1 = unknown is allowed), got " + phys);
    }

    /**
     * 0.3.3 (Store install: "an error java loop something"): with Java's socket folder pointed at the launcher's
     * noSocketDir (a folder that does not exist), a fresh Java still opens a Selector, wakes it, and makes an HttpClient
     * round trip to a local server (Java's TCP fallback), and no socket file is made. noSocketDir removes the folder if
     * something made it.
     */
    static void storeSocketFallback() throws Exception {
        Path tmp = Files.createTempDirectory("prolif-sock");
        String old = System.getProperty("proliferate.data");
        System.setProperty("proliferate.data", tmp.toString());
        try {
            Path made = tmp.resolve("no-socket-files");
            Files.createDirectories(made);
            Files.writeString(made.resolve("x"), "x");
            Path dir = ProliferateMain.noSocketDir();
            LiveTests.check(dir.equals(made) && !Files.exists(dir), "noSocketDir is <data>/no-socket-files and is removed: " + dir);
            Path probe = tmp.resolve("Probe.java");
            Files.writeString(probe, """
                    import java.net.*; import java.net.http.*; import java.nio.channels.*;
                    public class Probe { public static void main(String[] a) throws Exception {
                        Selector s = Selector.open(); s.wakeup(); s.select(2000); s.close();
                        var srv = com.sun.net.httpserver.HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
                        srv.createContext("/", x -> { byte[] b = "ok".getBytes(); x.sendResponseHeaders(200, b.length); x.getResponseBody().write(b); x.close(); });
                        srv.start();
                        String body = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + srv.getAddress().getPort() + "/")).build(),
                                HttpResponse.BodyHandlers.ofString()).body();
                        srv.stop(0);
                        System.out.println("PROBE " + body + " " + System.getProperty("jdk.net.unixdomain.tmpdir"));
                    } }
                    """);
            String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
            Process p = LiveTests.atMost(300, new ProcessBuilder(java, "-D" + ProliferateMain.SOCKET_DIR_PROPERTY + "=" + dir, probe.toString())
                    .redirectErrorStream(true).start());
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            int code = p.waitFor();
            LiveTests.check(code == 0 && out.contains("PROBE ok " + dir), "Selector + HttpClient work with no socket folder: exit " + code + " " + out);
            LiveTests.check(!Files.exists(dir), "and no socket folder or file was made");
        } finally {
            if (old == null) System.clearProperty("proliferate.data"); else System.setProperty("proliferate.data", old);
        }
    }

    /**
     * 0.3.3 (lifecycle audit, BLOCKER): a path with letters outside the code page ("C:\\Users\\Paweł") reaches a child JVM
     * intact through ArgsEnv (as an argument and as a -D value); a plain ASCII argument is passed unchanged.
     */
    static void argsEnvUnicode() throws Exception {
        String odd = "C:\\Users\\Pawe\u0142 \u0416\u65e5\\Documents\\Proliferate\\decks";
        String javaExe = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        java.util.List<String> cmd = java.util.List.of(javaExe, "-Dproliferate.test.path=" + odd, "-cp", System.getProperty("java.class.path"),
                "mtgar.bridge.ArgsEnv", "--my-decks", odd, "--port", "7778");
        ProcessBuilder pb = new ProcessBuilder();
        pb.command(ArgsEnv.wrap(cmd, pb.environment()));
        LiveTests.check(pb.command().stream().allMatch(ArgsEnv::ascii), "every argument passed to the child is ASCII: " + pb.command());
        Process p = LiveTests.atMost(300, pb.redirectErrorStream(true).start());
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        LiveTests.check(p.waitFor() == 0, "the program ended by itself: " + out);
        LiveTests.check(out.contains("\n" + odd) || out.startsWith("--my-decks") && out.contains(odd), "the path arrives intact as an argument: " + out);
        LiveTests.check(out.contains("prop=" + odd), "and as a -D value: " + out);
        LiveTests.check(out.contains("7778"), "plain arguments are unchanged");
    }

    /** 0.3.3 (lifecycle audit): Forge's settings that change our games are at Forge's defaults whatever the player's Forge says. */
    static void forgePrefsPinned() {
        forge.localinstance.properties.ForgePreferences p = forge.model.FModel.getPreferences();
        for (forge.localinstance.properties.ForgePreferences.FPref f : forge.localinstance.properties.ForgePreferences.FPref.values())
            LiveTests.check(f.getDefault().equals(p.getPref(f)), f + " is Forge's default (" + f.getDefault() + "): " + p.getPref(f));
        forge.localinstance.properties.ForgePreferences fresh = new forge.localinstance.properties.ForgePreferences();
        fresh.setPref(forge.localinstance.properties.ForgePreferences.FPref.UI_LANGUAGE, "de-DE");
        fresh.setPref(forge.localinstance.properties.ForgePreferences.FPref.YIELD_AUTO_PASS_NO_ACTIONS, "true");
        LiveGame.pinForgePrefs(fresh);
        LiveTests.check("false".equals(fresh.getPref(forge.localinstance.properties.ForgePreferences.FPref.YIELD_AUTO_PASS_NO_ACTIONS)), "Forge's auto-pass is off in Proliferate");
        LiveTests.check("en-US".equals(fresh.getPref(forge.localinstance.properties.ForgePreferences.FPref.UI_LANGUAGE)), "a German Forge setting is pinned back to en-US");
    }

    /** 0.3.3 (lifecycle audit): a starter deck is given once; one you deleted does not come back at the next start. */
    static void starterDecksOnce() throws Exception {
        Path dir = Files.createTempDirectory("proliferate-033-seed"), seed = dir.resolve("seed"), decks = dir.resolve("decks");
        Files.createDirectories(seed);
        Files.createDirectories(decks);
        Files.writeString(seed.resolve("a.txt"), "1 Sol Ring");
        ProliferateMain.seedDecks(seed, decks);
        check(Files.readString(decks.resolve("a.txt")).equals("1 Sol Ring"), "first run: the starter deck is copied");
        Files.delete(decks.resolve("a.txt"));
        ProliferateMain.seedDecks(seed, decks);
        check(!Files.exists(decks.resolve("a.txt")), "a deleted starter deck stays deleted");
        Files.writeString(seed.resolve("b.txt"), "1 Opt");
        ProliferateMain.seedDecks(seed, decks);
        check(Files.exists(decks.resolve("b.txt")) && !Files.exists(decks.resolve("a.txt")), "a starter deck new in a later version is given once");
        // a folder from 0.3.2 (no list yet) whose player deleted the starter deck
        Path old = dir.resolve("old");
        Files.createDirectories(old);
        Files.writeString(old.resolve("mine.txt"), "1 Forest");
        ProliferateMain.seedDecks(seed, old);
        check(!Files.exists(old.resolve("a.txt")) && Files.readString(old.resolve("mine.txt")).equals("1 Forest"), "a folder from before: nothing comes back, nothing changes");
        ProliferateMain.deleteTree(dir);
    }

    /** 0.3.3: a second launcher waits while the first one starts; another install's does not. */
    static void oneStartAtATime() throws Exception {
        String old = System.getProperty("proliferate.data");
        Path data = Files.createTempDirectory("proliferate-033-lock");
        System.setProperty("proliferate.data", data.toString());
        Path root = data.resolve("Install");
        try {
            check(!ProliferateMain.takeStartLock(root, 5000), "the first start does not wait");
            boolean[] waited = {false};
            long[] took = {0};
            Thread second = new Thread(() -> {
                long t0 = System.currentTimeMillis();
                try { waited[0] = ProliferateMain.takeStartLock(root, 20_000); } catch (InterruptedException e) { return; }
                took[0] = System.currentTimeMillis() - t0;
            });
            java.nio.channels.FileChannel mine = startChannel();
            second.start();
            Thread.sleep(1500);
            check(second.isAlive(), "a second start of the same install waits");
            mine.close();   // the first one's server answers
            second.join(5000);
            check(!second.isAlive() && waited[0] && took[0] >= 1400, "and goes on once the first is up (" + took[0] + " ms)");
            check(!ProliferateMain.takeStartLock(data.resolve("Other"), 5000), "another install does not wait for this one");
        } finally {
            ProliferateMain.releaseStartLock();
            if (old == null) System.clearProperty("proliferate.data"); else System.setProperty("proliferate.data", old);
        }
    }

    private static java.nio.channels.FileChannel startChannel() throws Exception {
        java.lang.reflect.Field f = ProliferateMain.class.getDeclaredField("startLock");
        f.setAccessible(true);
        return (java.nio.channels.FileChannel) f.get(null);
    }

    /** 0.3.3: a launcher that only opened one more window ends once the server is gone, its window open or not. */
    static void secondClickLeaves() throws Exception {
        long old = ProliferateMain.goneMillis;
        ProliferateMain.goneMillis = 3000;
        Process window = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-cp", System.getProperty("java.class.path"),
                "mtgar.bridge.ReleaseTests", "sleep").redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        try {
            java.net.ServerSocket server = new java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"));
            String base = "http://127.0.0.1:" + server.getLocalPort();
            Thread second = new Thread(() -> ProliferateMain.watchWindow(window, base, true));
            Thread first = new Thread(() -> ProliferateMain.watchWindow(window, base, false));
            first.setDaemon(true);
            second.setDaemon(true);
            first.start();
            second.start();
            Thread.sleep(6000);
            check(second.isAlive(), "it stays while the server is up");
            server.close();
            second.join(15_000);
            check(!second.isAlive() && window.isAlive(), "it leaves once the server is gone, with the window still open");
            check(first.isAlive(), "the launcher that started the server stays (it restarts it)");
        } finally {
            window.destroyForcibly();
            ProliferateMain.goneMillis = old;
        }
    }

    /** 0.3.3: the icon clicked while the app is too busy to answer: wait for it; never when it has ended, and not for ever. */
    static void busyAppIsWaitedFor() throws Exception {
        String old = System.getProperty("proliferate.data");
        Path data = Files.createTempDirectory("proliferate-033-running"), root = data.resolve("Install"), portFile = data.resolve("server.port");
        System.setProperty("proliferate.data", data.toString());
        java.util.concurrent.atomic.AtomicLong busyUntil = new java.util.concurrent.atomic.AtomicLong();
        com.sun.net.httpserver.HttpServer s = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        s.setExecutor(java.util.concurrent.Executors.newCachedThreadPool(r -> { Thread t = new Thread(r); t.setDaemon(true); return t; }));
        s.createContext("/api/status", ex -> {
            try { while (System.currentTimeMillis() < busyUntil.get()) Thread.sleep(50); } catch (InterruptedException e) { return; }
            byte[] b = ("{\"status\":\"idle\",\"appRoot\":" + new com.google.gson.JsonPrimitive(root.toString()) + "}").getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, b.length);
            ex.getResponseBody().write(b);
            ex.close();
        });
        s.start();
        try {
            Files.writeString(portFile, s.getAddress().getPort() + "\n");
            java.util.List<Path> ports = java.util.List.of(portFile);
            busyUntil.set(Long.MAX_VALUE);
            check(took(root, ports, 20_000) < 1500, "no lock (a crash, another program on the port): no wait");
            ProliferateMain.holdRunLock(root);
            check(took(data.resolve("Other"), ports, 20_000) < 1500, "another install does not wait for this one");
            busyUntil.set(System.currentTimeMillis() + 7000);
            long ms = took(root, ports, 30_000);
            check(ms >= 6000 && ms < 20_000, "busy for 7 seconds: waited until it answered (" + ms + " ms)");
            busyUntil.set(Long.MAX_VALUE);
            Thread ends = new Thread(() -> { try { Thread.sleep(2000); } catch (InterruptedException e) { return; } ProliferateMain.releaseRunLock(); });
            ends.start();
            ms = took(root, ports, 60_000);
            check(ms >= 1900 && ms < 25_000, "it ends while a click waits: go on and start (" + ms + " ms)");
            ends.join();
            ProliferateMain.holdRunLock(root);
            ms = took(root, ports, 3000);
            check(ms >= 3000 && ms < 25_000, "stuck for good: not for ever (" + ms + " ms)");
        } finally {
            ProliferateMain.releaseRunLock();
            s.stop(0);
            if (old == null) System.clearProperty("proliferate.data"); else System.setProperty("proliferate.data", old);
        }
    }

    /** 0.3.3: a second copy never empties the log that the first one is writing. */
    static void logOfRunningCopyStays() throws Exception {
        Path logs = Files.createTempDirectory("proliferate-033-log"), one = logs.resolve("server.log"), two = logs.resolve("server-2.log");
        check(ProliferateMain.freeLog(logs).equals(one), "the first start: server.log");
        try (java.io.FileOutputStream first = new java.io.FileOutputStream(one.toFile())) {   // open as a server's output is
            first.write("first\n".getBytes());
            if (System.getProperty("os.name").startsWith("Windows")) {
                check(ProliferateMain.freeLog(logs).equals(two), "a second copy beside it: server-2.log");
                Files.writeString(two, "second\n");
                check(ProliferateMain.rotate(two) && Files.readString(logs.resolve("server-2.previous.log")).equals("second\n"), "its restart keeps its own earlier log");
                check(Files.notExists(logs.resolve("server.previous.log")), "and leaves the first one's names alone");
            } else {   // the first one goes on writing into the renamed file
                check(ProliferateMain.freeLog(logs).equals(one) && Files.readString(logs.resolve("server.previous.log")).equals("first\n"), "nothing is lost");
            }
            first.write("still first\n".getBytes());
        }
        String kept = Files.readString(Files.exists(one) ? one : logs.resolve("server.previous.log"));
        check(kept.equals("first\nstill first\n"), "the first one's log is whole: " + kept);
        check(ProliferateMain.freeLog(logs).equals(one) && Files.exists(logs.resolve("server.previous.log")), "once it has ended: server.log again, the last one kept");
        ProliferateMain.deleteTree(logs);
    }

    private static long took(Path root, java.util.List<Path> ports, long millis) throws Exception {
        long t0 = System.currentTimeMillis();
        ProliferateMain.waitForRunning(root, ports, millis);
        return System.currentTimeMillis() - t0;
    }

    /** "sleep": a stand-in for the app window's browser process (secondClickLeaves). */
    public static void main(String[] args) throws Exception {
        if (args.length > 0 && args[0].equals("sleep")) Thread.sleep(60_000);
    }

    /** 0.3.3: another install is asked to close only when no game, deck test or tournament runs there. */
    static void otherInstallBusy() throws Exception {
        java.util.Map<String, String> answers = new java.util.concurrent.ConcurrentHashMap<>();
        com.sun.net.httpserver.HttpServer s = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        s.createContext("/", ex -> {
            String a = answers.get(ex.getRequestURI().getPath());
            byte[] b = (a == null ? "no" : a).getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(a == null ? 404 : 200, b.length);
            ex.getResponseBody().write(b);
            ex.close();
        });
        s.start();
        int port = s.getAddress().getPort();
        try {
            check(!ProliferateMain.busy(port), "a version without these answers: not busy, as before");
            answers.put("/api/game/status", "{\n  \"ready\": true,\n  \"running\": false,\n  \"status\": \"over\"\n}");
            answers.put("/api/status", "{\n  \"status\": \"idle\"\n}");
            answers.put("/api/tournament/status", "{\"status\":\"none\"}");
            check(!ProliferateMain.busy(port), "a finished game is not busy");
            answers.put("/api/game/status", "{\n  \"ready\": true,\n  \"running\": true\n}");
            check(ProliferateMain.busy(port), "a game in progress is");
            answers.put("/api/game/status", "{\"running\": false}");
            answers.put("/api/status", "{\n  \"status\": \"running\"\n}");
            check(ProliferateMain.busy(port), "a deck test is");
            answers.put("/api/status", "{\"status\":\"done\"}");
            answers.put("/api/tournament/status", "{\"status\":\"paused\"}");
            check(ProliferateMain.busy(port), "a paused tournament is");
        } finally {
            s.stop(0);
        }
    }

    /** 0.3.3: the unwritable-Documents message says what and how; decks left in OneDrive's Documents are found. */
    static void userFolderMessages() throws Exception {
        Path docs = Path.of("C:\\Users\\x\\Documents\\Proliferate");
        String m = ProliferateMain.cannotWrite(docs, new java.nio.file.AccessDeniedException(docs.toString()));
        check(m.contains(docs.toString()) && m.contains("access denied") && (m.contains("Controlled folder access") || m.contains("Files and Folders")), m);
        Path dir = Files.createTempDirectory("proliferate-033-onedrive");
        java.util.Map<String, String> env = java.util.Map.of("OneDrive", dir.toString());
        check(ProliferateMain.leftInOneDrive(java.util.Map.of()) == null && ProliferateMain.leftInOneDrive(env) == null, "no OneDrive, or nothing in it: no");
        Path decks = dir.resolve("Documents/Proliferate/decks");
        Files.createDirectories(decks);
        Files.writeString(decks.resolve(".starter-decks"), "a.txt");
        check(ProliferateMain.leftInOneDrive(env) == null, "no decks there: no");
        Files.writeString(decks.resolve("Mine.txt"), "1 Forest");
        check(dir.resolve("Documents/Proliferate").equals(ProliferateMain.leftInOneDrive(env)), "decks there: that folder");
        ProliferateMain.deleteTree(dir);
    }

    /** 0.3.3: a deck save that fails leaves the old deck whole and no temp file. */
    static void deckSaveKeepsOldOnFailure() throws Exception {
        Path dir = Files.createTempDirectory("proliferate-033-save"), f = dir.resolve("Deck.txt");
        AppServer.writeAtomic(f, "1 Sol Ring");
        AppServer.writeAtomic(f, "1 Opt");
        check(Files.readString(f).equals("1 Opt"), "a save replaces the deck");
        try {
            AppServer.writeAtomic(f, "1 Forest \ud800");   // cannot be written as UTF-8: a save that fails
            throw new AssertionError("expected a failed write");
        } catch (java.io.IOException expected) {
            // fine
        }
        check(Files.readString(f).equals("1 Opt"), "after a failed save the old deck is whole");
        try (var s = Files.list(dir)) {
            check(s.count() == 1, "and no temp file is left");
        }
        ProliferateMain.deleteTree(dir);
    }

    /** Log rotation, the remembered-port file and the log tail used in the error message. */
    static void launcherFiles() throws Exception {
        Path dir = Files.createTempDirectory("proliferate-r14-launcher");
        check(ProliferateMain.writable(dir), "temp folder is writable");
        Path log = dir.resolve("server.log");
        Files.writeString(log, "first start\nline 2\n");
        ProliferateMain.rotate(log);
        check(!Files.exists(log) && Files.readString(dir.resolve("server.previous.log")).startsWith("first start"),
                "server.log moved to server.previous.log");
        StringBuilder big = new StringBuilder();
        for (int i = 1; i <= 5000; i++) big.append("line ").append(i).append('\n');
        Files.writeString(log, big);
        String tail = ProliferateMain.tail(log, 3);
        check(tail.equals("line 4998\nline 4999\nline 5000"), "tail = last 3 lines, got " + tail);
        check(ProliferateMain.tail(dir.resolve("missing.log"), 3).isEmpty(), "tail of a missing file is empty");
        Path port = dir.resolve("server.port");
        check(ProliferateMain.readPort(port) == -1, "no port file -> -1");
        Files.writeString(port, "7971\n");
        check(ProliferateMain.readPort(port) == 7971, "port file read");
        Files.writeString(port, "junk");
        check(ProliferateMain.readPort(port) == -1, "junk port file -> -1");
        check(ProliferateMain.Launcherless.OWN_PROFILE_FLAGS.stream().anyMatch(f -> f.startsWith("--disk-cache-size=")),
                "the own window profile caps its cache");
    }

    /** WebSocketServer.originAllowed and a real handshake on 127.0.0.1 (a free port). */
    static void wsOriginGuard() throws Exception {
        check(WebSocketServer.originAllowed("127.0.0.1", "127.0.0.1:7779", null), "no Origin (Java client) allowed");
        check(WebSocketServer.originAllowed("127.0.0.1", "127.0.0.1:7779", "http://127.0.0.1:7778"), "the app page allowed");
        check(WebSocketServer.originAllowed("127.0.0.1", "localhost:7779", "http://localhost:7778"), "localhost allowed");
        check(WebSocketServer.originAllowed("127.0.0.1", "[::1]:7779", "http://[::1]:7778"), "[::1] allowed");
        check(!WebSocketServer.originAllowed("127.0.0.1", "127.0.0.1:7779", "https://evil.example"), "another site refused");
        check(!WebSocketServer.originAllowed("127.0.0.1", "127.0.0.1:7779", "null"), "a sandboxed/file page refused");
        check(!WebSocketServer.originAllowed("127.0.0.1", "evil.example:7779", "http://evil.example:7779"), "DNS rebinding refused");
        check(!WebSocketServer.originAllowed("127.0.0.1", "127.0.0.1:7779", "http://127.0.0.1.evil.example"), "look-alike host refused");
        check(WebSocketServer.originAllowed("0.0.0.0", "192.168.1.5:7777", "http://192.168.1.5:7777"), "dev live mode: own page allowed");
        check(!WebSocketServer.originAllowed("0.0.0.0", "192.168.1.5:7777", "https://evil.example"), "dev live mode: other site refused");

        int port;   // 0.2.1 QA: a free port, not a fixed 7975 (another run or app may hold it)
        try (java.net.ServerSocket free = new java.net.ServerSocket(0)) { port = free.getLocalPort(); }
        WebSocketServer ws = new WebSocketServer("127.0.0.1", port);
        ws.start();
        try {
            ws.seat(1, "You");
            check(handshake(port, "https://evil.example").startsWith("HTTP/1.1 403"), "handshake from another site -> 403");
            check(handshake(port, "http://127.0.0.1:7778").startsWith("HTTP/1.1 101"), "handshake from the app page -> 101");
            check(handshake(port, null).startsWith("HTTP/1.1 101"), "handshake without Origin -> 101");
        } finally {
            ws.stop();
        }
    }

    /** First line of the server's answer to a WebSocket handshake. */
    static String handshake(int port, String origin) throws Exception {
        try (Socket s = new Socket("127.0.0.1", port)) {
            s.setSoTimeout(5000);
            String req = "GET / HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                    + "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nSec-WebSocket-Version: 13\r\n"
                    + (origin == null ? "" : "Origin: " + origin + "\r\n") + "\r\n";
            OutputStream out = s.getOutputStream();
            out.write(req.getBytes(StandardCharsets.US_ASCII));
            out.flush();
            InputStream in = s.getInputStream();
            StringBuilder line = new StringBuilder();
            for (int c; (c = in.read()) != -1 && c != '\n'; ) line.append((char) c);
            return line.toString().trim();
        }
    }

    /** A zip with an unsafe path is refused AND leaves no half-unpacked .update-new behind. */
    static void extractCleansUp() throws Exception {
        Path root = Files.createTempDirectory("proliferate-r14-extract");
        Path zip = root.resolve("bad.zip");
        try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(zip))) {
            z.putNextEntry(new ZipEntry("Proliferate/app/bridge.jar"));
            z.write(new byte[1024]);
            z.closeEntry();
            z.putNextEntry(new ZipEntry("Proliferate/../../evil.txt"));
            z.write("x".getBytes(StandardCharsets.UTF_8));
            z.closeEntry();
        }
        boolean refused = false;
        try {
            AppUpdate.extract(zip, root, "9.9.9", "0".repeat(64));
        } catch (java.io.IOException e) {
            refused = e.getMessage().contains("unsafe path");
        }
        check(refused, "unsafe zip path refused");
        check(!Files.exists(root.resolve(Updater.NEW_DIR)), ".update-new removed after the refused zip");
        check(!Files.exists(root.getParent().resolve("evil.txt")), "nothing written outside the install folder");
    }

    /**
     * R15 release (D20): request bodies are capped. A Content-Length over the cap gets 413 before anything is read; a
     * chunked body (no length) that goes past the cap fails instead of filling the heap; ordinary requests still work.
     */
    static void bodyCap() throws Exception {
        int port;
        try (java.net.ServerSocket free = new java.net.ServerSocket(0)) { port = free.getLocalPort(); }
        Path out = Files.createTempDirectory("proliferate-r15-bodycap");
        TesterServer server = new TesterServer(out.resolve("decks").toFile(), out.resolve("results").toFile(), out.resolve("tester.html").toFile());
        server.start(port);
        // 1. a declared length over the cap: refused at once (only the headers are sent)
        try (Socket s = new Socket("127.0.0.1", port)) {
            s.setSoTimeout(5000);
            String req = "POST /api/run/cancel HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\nContent-Type: application/json\r\nContent-Length: "
                    + (TesterServer.MAX_REQUEST_BODY + 1) + "\r\n\r\n";
            s.getOutputStream().write(req.getBytes(StandardCharsets.US_ASCII));
            String status = new java.io.BufferedReader(new java.io.InputStreamReader(s.getInputStream(), StandardCharsets.US_ASCII)).readLine();
            check(status != null && status.contains(" 413"), "declared body over the cap answers 413: " + status);
        }
        var http = java.net.http.HttpClient.newHttpClient();
        // 2. a chunked body past the cap (no Content-Length): fails, the server stays up
        long size = TesterServer.MAX_REQUEST_BODY + 1024 * 1024;
        InputStream big = new InputStream() {
            long left = size;
            @Override public int read() { return left-- > 0 ? '1' : -1; }
            @Override public int read(byte[] b, int off, int len) {
                if (left <= 0) return -1;
                int n = (int) Math.min(len, left);
                java.util.Arrays.fill(b, off, off + n, (byte) '1');
                left -= n;
                return n;
            }
        };
        int code;
        try {
            code = http.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:" + port + "/api/run"))
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofInputStream(() -> big)).build(),
                    java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode();
        } catch (java.io.IOException e) {
            code = -1;   // the server may close the connection while the client is still sending: also refused
        }
        check(code != 200, "chunked body over the cap refused (HTTP " + code + ")");
        // 3. ordinary requests still work
        int ok = http.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:" + port + "/api/run/cancel"))
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString("{}")).build(), java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode();
        check(ok == 200, "a small POST still answers 200 (" + ok + ")");
        int st = http.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:" + port + "/api/status")).build(),
                java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode();
        check(st == 200, "GET /api/status still 200 after the refused bodies (" + st + ")");
    }
}
