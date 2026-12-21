// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Entry point of the packaged desktop app (tools/package-app.ps1 -> dist/Proliferate/Proliferate.exe).
 *
 * Layout of the packaged folder:
 *   Proliferate/Proliferate.exe    jpackage launcher (runs this class)
 *   Proliferate/runtime/             bundled Java (with bin/java.exe)
 *   Proliferate/app/                 bridge.jar + forge.jar
 *   Proliferate/home/web/            the app's pages (bridge/web)
 *   Proliferate/home/forge-run/res/  Forge's card database and resources (card scripts packed in cardsfolder.zip)
 *   Proliferate/home/decks-seed/     starter decks copied to Documents\Proliferate\decks on first run
 *
 * It starts the app server (TesterServer --app true) as a child Java process whose working folder is home/forge-run
 * (Forge reads res/ relative to it), waits until http://127.0.0.1:7778/app/ answers, then opens it in an Edge or Chrome
 * app window. If the server is already running (second launch), it only opens the window.
 * User data: Documents\Proliferate\decks (your decks), Documents\Proliferate\results (test reports), logs in home/logs
 * (R14 release: or %LOCALAPPDATA%\Proliferate\logs when the install folder is read-only). Test overrides:
 * PROLIFERATE_DOCS_DIR (the user folder), PROLIFERATE_PROFILE_DIR (the window profile), PROLIFERATE_DATA_DIR,
 * PROLIFERATE_HEAP_MB, PROLIFERATE_START_WAIT (seconds), PROLIFERATE_QUIET (server --quiet true: no sound).
 * The app was called Stackwise before 0.2.0: on the first start, if Documents\Proliferate does not exist yet and
 * Documents\Stackwise does, everything in it is COPIED over (the old folder is never moved or deleted).
 * Round 9: the page's settings are mirrored in Documents\Proliferate\prefs.json (server --prefs, AppServer.Prefs), and
 * once that file exists the window opens in its own browser profile (%LOCALAPPDATA%\Proliferate\window-profile) so it
 * is its own browser process and the autoplay switch applies (music without a click); see Launcherless.
 */
public final class ProliferateMain {
    private ProliferateMain() {}

    // PROLIFERATE_PORT / PROLIFERATE_WS_PORT: other ports (tests, or if 7778/7779 are taken). Every PROLIFERATE_*
    // switch also accepts its old STACKWISE_* name as a fallback (the app was called Stackwise before 0.2.0).
    static final int PORT = intEnv("PORT", 7778);
    static final int WS_PORT = intEnv("WS_PORT", 7779);
    /** Seconds without the app page before the server ends itself (PROLIFERATE_IDLE_EXIT; 0 = never). Above 60: a
     *  minimised window's timers run about once a minute. */
    static final int IDLE_EXIT = intEnv("IDLE_EXIT", 150);

    /** PROLIFERATE_name, else the old STACKWISE_name, else null. */
    static String env(String name) {
        String v = System.getenv("PROLIFERATE_" + name);
        return v != null ? v : System.getenv("STACKWISE_" + name);
    }

    static int intEnv(String name, int def) {
        try { return Integer.parseInt(env(name).trim()); } catch (Exception e) { return def; }
    }

    /** 2026-12-18: the server's exit code for "Restart now" (/api/app/restart): the launcher starts it again. */
    static final int RESTART_EXIT = 75;

    /** PROLIFERATE_NO_WINDOW (or the old STACKWISE_NO_WINDOW) set: start the server only, no window (tests). */
    static boolean noWindow() { return env("NO_WINDOW") != null; }

    /** 2026-12-18: the maker's mark, first line of every launch log (see NOTICE.md). */
    static final String MAKER = "Original Proliferate by Smiles - grown from a single seed, one counter at a time.";

    public static void main(String[] args) throws Exception {
        System.out.println(MAKER);
        // R14 release: never end silently. The packaged exe has no console, so any failure before the window opens
        // (no free port, a read-only folder, the server crashing while it loads) used to look like "nothing happens".
        try {
            launch();
        } catch (Throwable e) {
            e.printStackTrace();
            fail("Proliferate could not start: " + (e.getMessage() == null ? e.toString() : e.getMessage()), lastLog);
            System.exit(1);
        }
    }

    /** The server's log of this start (for the error message); null until it is known. */
    private static volatile Path lastLog;

    static void launch() throws Exception {
        Path jar = Path.of(ProliferateMain.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path appDir = jar.getParent();
        Path root = appDir.getParent();
        Path home = root.resolve("home");
        int port = PORT, wsPort = WS_PORT;
        String url = "http://127.0.0.1:" + port + "/app/";
        if (!Release.storeBuild() && !isMac()) Updater.recoverIfInterrupted(root);   // an app update that stopped half way is rolled back (see Updater); a Store install and the Mac app have none
        Path docs = userFolder();   // R14 release: Documents\Proliferate (OneDrive-aware; PROLIFERATE_DOCS_DIR for tests)
        Path prefs = docs.resolve("prefs.json");   // Round 9: the page's settings mirror (see Launcherless.openAppWindow)
        Path logs = logsFolder(home);   // R14 release: home\logs, or %LOCALAPPDATA%\Proliferate\logs when the install folder is read-only
        Path portFile = logs.resolve("server.port");

        // R14 release: a running copy of this install that had to move off the usual port (see below) is found again
        int remembered = readPort(portFile);
        if (remembered > 0 && remembered != port && answers("http://127.0.0.1:" + remembered + "/app/") && ownServer(remembered, root)) {
            if (!noWindow()) watchWindow(Launcherless.openAppWindow("http://127.0.0.1:" + remembered + "/app/", prefs),
                    "http://127.0.0.1:" + remembered);
            return;
        }
        if (answers(url)) {
            if (ownServer(port, root)) {   // this install is already running: just show it
                if (!noWindow()) watchWindow(Launcherless.openAppWindow(url, prefs), "http://127.0.0.1:" + port);
                return;
            }
            // Something else holds the port: an older copy of Proliferate (another folder, an older version, a dev
            // server). Reusing it showed that copy's old pages and decks, so ask it to quit like its own Quit button,
            // and if it will not let go, run this install on free ports instead.
            System.out.println("Another Proliferate is using port " + port + "; asking it to close.");
            post("http://127.0.0.1:" + port + "/api/app/quit");
            for (int t = 0; t < 30 && answers(url); t++) Thread.sleep(500);
        }
        // R14 release: a port held by any other program (not only an HTTP server) used to make the server fail to bind
        // and end at once, silently. Both ports are checked before the start and replaced by free ones if taken.
        boolean moved = false;
        if (!portFree(port)) { port = freePort(); moved = true; }
        if (!portFree(wsPort) || wsPort == port) { wsPort = freePort(); moved = true; }
        if (moved) {
            url = "http://127.0.0.1:" + port + "/app/";
            System.out.println("Port " + PORT + " or " + WS_PORT + " is in use by another program; using ports " + port + "/" + wsPort + ".");
        }

        migrateOldFolder(docs.resolveSibling("Stackwise"), docs);   // before 0.2.0 the app was called Stackwise
        Path decks = docs.resolve("decks"), results = docs.resolve("results");
        Files.createDirectories(decks);
        Files.createDirectories(results);
        seedDecks(home.resolve("decks-seed"), decks);

        Path java = root.resolve("runtime").resolve("bin").resolve(isWindows() ? "java.exe" : "java");
        if (!Files.exists(java)) java = Path.of(System.getProperty("java.home"), "bin", isWindows() ? "java.exe" : "java");
        String cp = appDir.resolve("bridge.jar") + File.pathSeparator + appDir.resolve("forge.jar");
        // R14 release: the heap follows the PC (40% of the memory, 1.5 to 2.5 GB; PROLIFERATE_HEAP_MB overrides) instead
        // of a fixed 4 GB that a 4 GB laptop cannot back; an out-of-memory error ends the server (and says so) instead of
        // leaving a half-working game.
        List<String> cmd = new ArrayList<>(List.of(java.toString(), "-Xmx" + heapMb() + "m", "-XX:+ExitOnOutOfMemoryError", "-XX:+UseStringDeduplication",
                // R14: Forge calls System.gc() once per game (a 140-190 ms pause); run it concurrently instead
                "-XX:+ExplicitGCInvokesConcurrent",
                "-Dio.netty.tryReflectionSetAccessible=true",
                "-Dfile.encoding=UTF-8",
                // app updates (AppUpdate): where this install lives, and which process to wait for while updating
                "-Dproliferate.root=" + root, "-Dproliferate.launcherPid=" + ProcessHandle.current().pid(),
                "-cp", cp, "mtgar.bridge.TesterServer",
                "--port", String.valueOf(port), "--ws-port", String.valueOf(wsPort), "--page", home.resolve("web").resolve("tester.html").toString(), "--app", "true",
                "--my-decks", decks.toString(), "--results", results.toString(), "--prefs", prefs.toString(),
                // Round 6 (d): closing the window ends the 4 GB server: once the page stops polling (/api/status every
                // 5 s) for IDLE_EXIT s and no game or deck test is running (TesterServer.startIdleExit). 0 = never.
                "--idle-exit-seconds", String.valueOf(IDLE_EXIT)));
        if (moved) cmd.addAll(List.of("--online-port", String.valueOf(WS_PORT + 1)));   // friends keep the usual port
        // 2026-12-20 Mac app: the server never shows a Dock icon of its own (only the launcher's Proliferate icon)
        if (isMac()) cmd.add(1, "-Dapple.awt.UIElement=true");
        // 2026-12-17 evening: see TesterServer.startIdleExit. 0.3.1: the Mac too (Chrome's SingletonLock, see
        // profileInUse): a window left in the background never ends the server. Chrome on the Mac keeps running with no
        // window open, so there the app runs until Quit (Dock or the app's Quit), like other Mac apps; the launcher then
        // ends that browser process (below).
        Path windowLock = noWindow() ? null : Launcherless.ownProfileLock();
        if (windowLock != null) cmd.addAll(List.of("--window-lock", windowLock.toString()));
        cmd.addAll(List.of("--restartable", "true"));   // 2026-12-18: this launcher restarts the server on RESTART_EXIT
        if (env("QUIET") != null) cmd.addAll(List.of("--quiet", "true"));   // R14 release: PROLIFERATE_QUIET=1 (tests): the page plays no sound
        Path log = logs.resolve("server.log");
        rotate(log);   // R14 release: the previous start's log is kept as server.previous.log (a crash log survives a relaunch)
        lastLog = log;
        // 2026-12-20 Mac app: like the Store build, Forge runs from a copy in the data folder (Proliferate.app stays unchanged:
        // macOS checks an app bundle, and one opened from Downloads may even run from a read-only copy)
        Path forgeRun = Release.storeBuild() || isMac() ? storeForgeRun(home.resolve("forge-run")) : home.resolve("forge-run");
        Process server = new ProcessBuilder(cmd).directory(forgeRun.toFile())
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        java.util.concurrent.atomic.AtomicReference<Process> current = new java.util.concurrent.atomic.AtomicReference<>(server);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> { Process p = current.get(); if (p != null) p.destroy(); }));

        boolean up = false;
        // up to six minutes: the first start reads the cards, and a virus scanner checking the new files can slow it a lot
        long until = System.currentTimeMillis() + START_WAIT_MS;
        while (System.currentTimeMillis() < until && server.isAlive() && !up) {
            up = answers(url);
            if (!up) Thread.sleep(500);
        }
        if (!up) {
            boolean alive = server.isAlive();
            if (alive) server.destroy();
            fail(alive ? "Proliferate's server did not answer after " + START_WAIT_MS / 60000 + " minutes, so it was stopped."
                    : "Proliferate's server stopped while starting (exit code " + server.exitValue() + ").", log);
            System.exit(1);
        }
        try {
            Files.writeString(portFile, port + "\n");
        } catch (IOException e) {
            // only used to find this copy again from a second launch
        }
        if (!noWindow()) {   // env var: tests
            Process window = Launcherless.openAppWindow(url, prefs);
            windowProcess = window;
            int serverPort = port;
            Thread w = new Thread(() -> watchWindow(window, "http://127.0.0.1:" + serverPort), "window-watch");
            w.setDaemon(true);
            w.start();
            String openUrl = url;
            macDock(() -> { Process again = Launcherless.openAppWindow(openUrl, prefs); if (again != null && windowProcess == null) windowProcess = again; },
                    () -> post("http://127.0.0.1:" + serverPort + "/api/app/quit"));
        }
        int code = server.waitFor();   // the app's Quit button (/api/app/quit) ends the server, and this with it
        while (code == RESTART_EXIT) {   // 2026-12-18: "Restart now" (/api/app/restart): the same server again, same ports
            System.out.println("Restart requested: starting the server again.");
            for (int t = 0; t < 40 && !portFree(port); t++) Thread.sleep(250);   // the old process lets go of the port
            rotate(log);
            server = new ProcessBuilder(cmd).directory(forgeRun.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
            current.set(server);
            code = server.waitFor();
        }
        // 2026-12-20 Mac app: Chrome on the Mac keeps running after its last window closes; the app's own browser process
        // (its own profile) ends with the app
        Process window = windowProcess;
        if (isMac() && window != null && window.isAlive()) window.destroy();
        // Quit, idle exit and "restart to update" end with 0; anything else is a crash (or out of memory)
        if (code != 0 && !shuttingDown) fail("Proliferate's server stopped unexpectedly (exit code " + code + ")."
                + (code == 3 ? " It ran out of memory." : ""), log);
        System.exit(code);
    }

    /** The app window's own browser process started by this launcher, or null (2026-12-20 Mac app: ended with the app). */
    private static volatile Process windowProcess;

    /**
     * 2026-12-20 Mac app: the Dock. Clicking Proliferate again while it runs does not start a second launcher (macOS
     * reopens the running app instead), so a reopen opens the app window again; Quit in the Dock or the app menu quits
     * the app like its own Quit button. Uses AWT (the launcher's Dock icon), never in tests (PROLIFERATE_NO_WINDOW).
     */
    static void macDock(Runnable reopen, Runnable quit) {
        if (!isMac() || noWindow() || java.awt.GraphicsEnvironment.isHeadless()) return;
        try {
            java.awt.Desktop d = java.awt.Desktop.getDesktop();
            if (d.isSupported(java.awt.Desktop.Action.APP_EVENT_REOPENED)) {
                d.addAppEventListener((java.awt.desktop.AppReopenedListener) e -> new Thread(reopen, "reopen-window").start());
            }
            if (d.isSupported(java.awt.Desktop.Action.APP_QUIT_HANDLER)) {
                d.setQuitHandler((e, response) -> {
                    quit.run();
                    response.performQuit();
                });
            }
        } catch (Throwable e) {
            System.out.println("Dock: " + e);   // the app still works; only Dock clicks do nothing
        }
    }

    /** Set by the shutdown hook path: the launcher itself is being closed, so a non-zero exit is not a crash. */
    private static volatile boolean shuttingDown;
    static { Runtime.getRuntime().addShutdownHook(new Thread(() -> shuttingDown = true)); }

    /** How long the launcher waits for the server's first answer (PROLIFERATE_START_WAIT seconds, default 360). */
    static final long START_WAIT_MS = 1000L * intEnv("START_WAIT", 360);

    // ------------------------------------------------------------------ R14 release: folders, heap, errors

    /**
     * The user folder: PROLIFERATE_DOCS_DIR when set (tests), else Documents\Proliferate. "Documents" is the classic
     * %USERPROFILE%\Documents when Proliferate (or Stackwise) already lives there, else the folder Windows itself calls
     * Documents (OneDrive can move it, e.g. to %USERPROFILE%\OneDrive\Documents), else the classic one.
     */
    static Path userFolder() {
        String override = env("DOCS_DIR");
        if (override != null && !override.isBlank()) return Path.of(override).toAbsolutePath();
        Path classic = Path.of(System.getProperty("user.home"), "Documents");
        if (Files.isDirectory(classic.resolve("Proliferate")) || Files.isDirectory(classic.resolve("Stackwise"))) return classic.resolve("Proliferate");
        if (isWindows()) {
            try {
                File d = javax.swing.filechooser.FileSystemView.getFileSystemView().getDefaultDirectory();
                if (d != null && d.isDirectory()) return d.toPath().resolve("Proliferate");
            } catch (Throwable e) {
                // no desktop support: the classic folder
            }
        }
        return classic.resolve("Proliferate");
    }

    /**
     * 2026-12-18 Microsoft Store build (Release.storeBuild): the install folder is read-only, but Forge writes beside
     * res/ (card updates: cardsync-pending/, backups/, res/cardsync.json). Forge runs from <data folder>\forge-run, a
     * copy of the installed home\forge-run made on the first start and again whenever the installed version changes
     * (a Store update brings newer cards). The copy is built beside the old one and swapped in, so a stopped copy is
     * never used. On failure the installed folder is used (the game still runs; card updates then can't be saved).
     */
    static Path storeForgeRun(Path installed) {
        Path target = Release.dataDir().resolve("forge-run");
        Path stamp = target.resolve(".installed-from");
        String want = Release.current();
        try {
            if (Files.isDirectory(target.resolve("res")) && Files.exists(stamp) && want.equals(Files.readString(stamp).trim())) return target;
            System.out.println("Copying the card data to " + target + " (first start of " + want + ")");
            Path tmp = target.resolveSibling("forge-run.new");
            deleteTree(tmp);
            try (var walk = Files.walk(installed)) {
                for (Path p : (Iterable<Path>) walk::iterator) {
                    Path to = tmp.resolve(installed.relativize(p).toString());
                    if (Files.isDirectory(p)) Files.createDirectories(to);
                    else Files.copy(p, to, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
            Files.writeString(tmp.resolve(".installed-from"), want);
            Path old = target.resolveSibling("forge-run.old");
            deleteTree(old);
            if (Files.exists(target)) Files.move(target, old);
            Files.move(tmp, target);
            deleteTree(old);
            return target;
        } catch (IOException e) {
            System.out.println("Could not prepare " + target + " (" + e + "); using the installed card data");
            return installed;
        }
    }

    static void deleteTree(Path p) throws IOException {
        if (!Files.exists(p)) return;
        try (var walk = Files.walk(p)) {
            for (Path x : (Iterable<Path>) walk.sorted(java.util.Comparator.reverseOrder())::iterator) Files.deleteIfExists(x);
        }
    }

    /** home\logs when it can be written, else <data folder>\logs (an install in Program Files is read-only). */
    static Path logsFolder(Path home) throws IOException {
        Path own = home.resolve("logs");
        if (!isMac() && writable(own)) return own;   // 2026-12-20 Mac app: never inside Proliferate.app
        Path data = Release.dataDir().resolve("logs");
        Files.createDirectories(data);
        return data;
    }

    static boolean writable(Path dir) {
        try {
            Files.createDirectories(dir);
            Path probe = Files.createTempFile(dir, ".write-test", ".tmp");
            Files.delete(probe);
            return true;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    /** server.log -> server.previous.log (best effort). */
    static void rotate(Path log) {
        try {
            if (Files.exists(log)) Files.move(log, log.resolveSibling("server.previous.log"), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            // still in use or read-only: the new start writes over it
        }
    }

    static int readPort(Path f) {
        try {
            int p = Integer.parseInt(Files.readString(f).trim());
            return p > 0 && p < 65536 ? p : -1;
        } catch (Exception e) {
            return -1;
        }
    }

    /** -Xmx for the server in MB: PROLIFERATE_HEAP_MB, else heapFor(physical memory). */
    static int heapMb() {
        int env = intEnv("HEAP_MB", -1);
        return env >= 512 ? env : heapFor(physicalMemory());
    }

    /**
     * 40% of the physical memory, at least 1536 MB, at most 2560 MB. R14 perf (docs/QA-R14/perf.md): a 4-player
     * Commander game peaks at 570-730 MB live heap (1.0-1.3 GB committed); this audit measured 922 MB in a 3-game
     * deck test. 2560 MB leaves plenty of room without reserving 4 GB.
     */
    static int heapFor(long physicalBytes) {
        if (physicalBytes <= 0) return 2560;   // unknown
        long part = physicalBytes * 2 / 5 / (1024 * 1024);
        return (int) Math.max(1536, Math.min(2560, part));
    }

    /** Total physical memory in bytes, or -1 (needs the jdk.management module; package-app.ps1 adds it). */
    static long physicalMemory() {
        try {
            Object os = java.lang.management.ManagementFactory.getOperatingSystemMXBean();
            Class<?> c = Class.forName("com.sun.management.OperatingSystemMXBean");
            if (!c.isInstance(os)) return -1;
            for (String m : List.of("getTotalMemorySize", "getTotalPhysicalMemorySize")) {
                try {
                    return ((Number) c.getMethod(m).invoke(os)).longValue();
                } catch (NoSuchMethodException e) {
                    // older name below
                }
            }
        } catch (Throwable e) {
            // not available
        }
        return -1;
    }

    /**
     * Tells the user what went wrong (a message box, as the packaged exe has no console) with the log's path and its
     * last lines, and offers to open the log folder. PROLIFERATE_NO_WINDOW (tests): printed only.
     */
    static void fail(String what, Path log) {
        StringBuilder msg = new StringBuilder(what);
        if (log != null) {
            msg.append("\n\nThe log file is:\n").append(log);
            String tail = tail(log, 12);
            if (!tail.isBlank()) msg.append("\n\nIts last lines:\n").append(tail);
        }
        msg.append("\n\nIf this keeps happening, please report it (with the log file) on the project's GitHub Issues page.");
        System.err.println(msg);
        if (noWindow() || java.awt.GraphicsEnvironment.isHeadless()) return;
        try {
            Object[] options = log != null ? new Object[]{"Open the log folder", "Close"} : new Object[]{"Close"};
            javax.swing.JTextArea text = new javax.swing.JTextArea(msg.toString(), Math.min(24, msg.toString().split("\n").length + 1), 80);
            text.setEditable(false);
            text.setLineWrap(true);
            text.setWrapStyleWord(true);
            int pick = javax.swing.JOptionPane.showOptionDialog(null, new javax.swing.JScrollPane(text), "Proliferate",
                    javax.swing.JOptionPane.DEFAULT_OPTION, javax.swing.JOptionPane.ERROR_MESSAGE, null, options, options[0]);
            if (log != null && pick == 0 && isWindows()) new ProcessBuilder("explorer.exe", log.getParent().toString()).start();
            else if (log != null && pick == 0 && isMac()) new ProcessBuilder("open", log.getParent().toString()).start();   // Finder
        } catch (Throwable e) {
            // no desktop: the message is in the console / log
        }
    }

    /** The last n lines of a text file (at most 64 KB read), or "". */
    static String tail(Path f, int n) {
        try {
            if (f == null || !Files.isRegularFile(f)) return "";
            long size = Files.size(f);
            byte[] b;
            try (var ch = Files.newByteChannel(f)) {
                ch.position(Math.max(0, size - 65536));
                java.nio.ByteBuffer buf = java.nio.ByteBuffer.allocate((int) Math.min(size, 65536));
                while (buf.hasRemaining() && ch.read(buf) > 0) { }
                b = java.util.Arrays.copyOf(buf.array(), buf.position());
            }
            String[] lines = new String(b, java.nio.charset.StandardCharsets.UTF_8).split("\r?\n");
            return String.join("\n", java.util.Arrays.copyOfRange(lines, Math.max(0, lines.length - n), lines.length));
        } catch (IOException e) {
            return "";
        }
    }

    /** True when the server on this port reports this same install folder (its /api/status appRoot). */
    static boolean ownServer(int port, Path root) {
        try {
            HttpClient http = HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(1)).build();
            String body = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/status"))
                    .timeout(java.time.Duration.ofSeconds(3)).build(), HttpResponse.BodyHandlers.ofString()).body();
            // plain text match (the launcher's classpath has no JSON library): "appRoot":"C:\\...\\Proliferate"
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"appRoot\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(body);
            if (!m.find()) return false;
            String theirs = m.group(1).replace("\\\\", "\\").replace("\\/", "/");
            return !theirs.isBlank() && Path.of(theirs).toAbsolutePath().normalize().equals(root.toAbsolutePath().normalize());
        } catch (Exception e) {
            return false;   // no appRoot: a server from before this check, or not Proliferate at all
        }
    }

    /**
     * 2026-12-17 (owner: unzipping a new version over the folder failed, "being used by another process", with the app
     * closed): the app window runs in its own browser process (its own profile, see Launcherless). When that process
     * ends after the window was really open, tell the server straight away, so it exits within seconds and frees the
     * files. The page's pagehide beacon alone can be missed, and then the server waited 2.5 min (15 with a game open).
     * A window that joined an app window already open ends its own process at once: that is not a close.
     * 2026-12-17 evening (owner: Watch AI sat on "Connecting..." for ever, the server had exited 13 s after the game
     * started): Edge relaunches itself. The process started here often ends at once and another Edge process keeps the
     * window, and Edge can do that again later in a session. The ended process is not the window, so the window counts as
     * closed only once the app profile's lockfile (held by the browser while any of its windows is open) has been free
     * for 3 s. With the shared profile (no lockfile of ours) only the page's beacon tells the server.
     */
    static void watchWindow(Process window, String base) {
        if (window == null) return;
        try {
            window.waitFor();
        } catch (InterruptedException e) {
            return;
        }
        Path lock = Launcherless.ownProfileLock();
        if (lock == null) return;
        long freeSince = 0;
        try {
            while (true) {
                Thread.sleep(500);
                long now = System.currentTimeMillis();
                if (profileInUse(lock)) freeSince = 0;
                else if (freeSince == 0) freeSince = now;
                else if (now - freeSince >= 3000) break;
            }
        } catch (InterruptedException e) {
            return;
        }
        if (Launcherless.macFellBack) return;   // 2026-12-20 Mac app: the default browser shows the app now (see macWindowGuard)
        post(base + "/api/app/window-gone");
    }

    /** True while a browser holds the profile's lockfile (Chromium keeps it open, unshared, while it runs). Never creates it. */
    static boolean profileInUse(Path lock) {
        // 2026-12-20 Mac app: Chromium's SingletonLock is a link to "<host>-<pid>" (no real file): in use while that
        // process runs (a link left by a crashed browser names a process that is gone)
        if (lock.getFileName().toString().equals("SingletonLock")) {
            try {
                if (!Files.isSymbolicLink(lock)) return false;
                String target = Files.readSymbolicLink(lock).toString();
                long pid = Long.parseLong(target.substring(target.lastIndexOf('-') + 1));
                return ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false);
            } catch (IOException | RuntimeException e) {
                return false;
            }
        }
        if (!Files.exists(lock)) return false;
        try (java.nio.channels.FileChannel ch = java.nio.channels.FileChannel.open(lock, java.nio.file.StandardOpenOption.WRITE)) {
            return false;
        } catch (IOException e) {
            return Files.exists(lock);   // in use (sharing violation); gone meanwhile = not in use
        }
    }

    static void post(String url) {
        try {
            HttpClient http = HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(1)).build();
            http.send(HttpRequest.newBuilder(URI.create(url)).timeout(java.time.Duration.ofSeconds(3))
                    .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.discarding());
        } catch (Exception ignored) {
            // it may close the connection while quitting
        }
    }

    static boolean portFree(int port) {
        try (java.net.ServerSocket s = new java.net.ServerSocket()) {
            s.bind(new java.net.InetSocketAddress("127.0.0.1", port));
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    static int freePort() throws IOException {
        try (java.net.ServerSocket s = new java.net.ServerSocket(0)) { return s.getLocalPort(); }
    }

    static boolean answers(String url) {
        try {
            HttpClient http = HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(1)).build();
            // R14 release: a request timeout too; a program that accepts the connection but never answers HTTP (found by
            // the port test) used to hang the launcher for ever, with no window and no message
            return http.send(HttpRequest.newBuilder(URI.create(url)).timeout(java.time.Duration.ofSeconds(4)).build(),
                    HttpResponse.BodyHandlers.discarding()).statusCode() < 500;
        } catch (IOException | InterruptedException e) {
            return false;
        }
    }

    /** One-time move to the new name: when the new user folder does not exist yet and the old one does, COPY the old
     *  folder's whole contents (decks, results, anything else) into it. The old folder is left exactly as it was.
     *  The copy goes into "<new>.partial" first and is renamed when complete, so an interrupted copy is finished on
     *  the next start instead of leaving a half-filled new folder that would stop the migration. */
    static void migrateOldFolder(Path old, Path neu) {
        if (Files.exists(neu) || !Files.isDirectory(old)) return;
        Path tmp = neu.resolveSibling(neu.getFileName() + ".partial");
        try (var walk = Files.walk(old)) {
            for (Path p : (Iterable<Path>) walk::iterator) {
                Path to = tmp.resolve(old.relativize(p).toString());
                if (Files.isDirectory(p)) Files.createDirectories(to);
                else if (!Files.exists(to)) Files.copy(p, to, StandardCopyOption.COPY_ATTRIBUTES);
            }
            Files.move(tmp, neu);
            System.out.println("Copied your decks and results from " + old + " to " + neu + " (the old folder is kept).");
        } catch (IOException e) {
            System.err.println("Could not copy " + old + " to " + neu + ": " + e);
        }
    }

    /** First run: copy the starter decks (never overwrites a deck you already have). */
    static void seedDecks(Path seed, Path decks) throws IOException {
        if (!Files.isDirectory(seed)) return;
        try (var s = Files.list(seed)) {
            for (Path p : (Iterable<Path>) s::iterator) {
                Path to = decks.resolve(p.getFileName().toString());
                if (!Files.exists(to)) Files.copy(p, to, StandardCopyOption.COPY_ATTRIBUTES);
            }
        }
    }

    static boolean isWindows() { return System.getProperty("os.name").toLowerCase().contains("win"); }

    /** 2026-12-20 Mac app (os.name read here: the launcher does not need Forge's classes, see Platform.MAC). */
    static boolean isMac() { return System.getProperty("os.name").toLowerCase().startsWith("mac"); }

    /**
     * Opens a URL as an app window (Edge, then Chrome, with --app=), else the default browser.
     *
     * Round 9 (owner: the music must start when the app opens, without a click): Edge's autoplay switch only applies when
     * it starts a NEW browser process; with Edge already running (startup boost) the window joined it and the switch was
     * ignored. So the window gets its own profile folder (%LOCALAPPDATA%\Proliferate\window-profile) = its own process,
     * where the switches apply. A new profile has an empty localStorage, so this is done only once the settings mirror
     * (prefsFile, written by the page through /api/prefs) exists: the first launch after this update still opens the
     * usual profile, whose page copies its settings to the mirror; from the next launch on the own profile is used and
     * common/prefsync.js copies the settings in before the app reads them. PROLIFERATE_SHARED_PROFILE=1: never.
     */
    static final class Launcherless {
        /** @return the app window's browser process (null: the default browser was used, or nothing opened) */
        static Process openAppWindow(String url, Path prefsFile) {
            List<String> browsers = new ArrayList<>();
            if (isWindows()) {
                for (String env : List.of("ProgramFiles(x86)", "ProgramFiles", "LOCALAPPDATA")) {
                    String base = System.getenv(env);
                    if (base != null) browsers.add(base + "/Microsoft/Edge/Application/msedge.exe");
                }
                for (String env : List.of("ProgramFiles", "ProgramFiles(x86)", "LOCALAPPDATA")) {
                    String base = System.getenv(env);
                    if (base != null) browsers.add(base + "/Google/Chrome/Application/chrome.exe");
                }
            } else if (isMac()) {   // 2026-12-20 Mac app: a Chromium browser makes the app window (in /Applications or ~/Applications)
                for (String app : List.of("Google Chrome.app/Contents/MacOS/Google Chrome", "Microsoft Edge.app/Contents/MacOS/Microsoft Edge",
                        "Brave Browser.app/Contents/MacOS/Brave Browser", "Chromium.app/Contents/MacOS/Chromium")) {
                    browsers.add("/Applications/" + app);
                    browsers.add(System.getProperty("user.home") + "/Applications/" + app);
                }
            }
            List<String> flags = windowFlags(url, prefsFile);
            for (String b : browsers) {
                if (new File(b).exists() && isMac()) {
                    Process p = macOpenBrowser(b, flags, url);
                    if (p != null) return p;
                    continue;
                }
                if (new File(b).exists()) {
                    try {
                        List<String> cmd = new ArrayList<>();
                        cmd.add(b);
                        cmd.addAll(flags);
                        // its output is not read: discard it, so a chatty browser can never block on a full pipe
                        return new ProcessBuilder(cmd).redirectErrorStream(true)
                                .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
                    } catch (IOException ignored) {
                        // try the next one
                    }
                }
            }
            if (isMac()) {   // 2026-12-20 Mac app: no Chrome or Edge: the default browser (Safari) opens it as a page
                try {
                    new ProcessBuilder("open", url).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
                } catch (IOException e) {
                    System.err.println("Open " + url + " in your browser.");
                }
                return null;
            }
            try {
                java.awt.Desktop.getDesktop().browse(URI.create(url));
            } catch (Exception e) {
                System.err.println("Open " + url + " in your browser.");
            }
            return null;
        }

        /**
         * 2026-12-20 Mac app: the browser starts through Launch Services (open -n -a), as its own app. Started as a child of
         * the launcher, Chrome on Apple silicon could wait for minutes before its first line on the first run after Open
         * Anyway (macOS checks a newly approved app, and the processes it starts wait for that). The returned Process
         * stands for the browser itself, found through its profile's SingletonLock (see MacWindow).
         */
        static Process macOpenBrowser(String binary, List<String> flags, String url) {
            int at = binary.indexOf(".app/");
            if (at < 0) return null;
            String bundle = binary.substring(0, at + 4);
            Path lock = ownProfileLock();
            Path wlog = Release.dataDir().resolve("logs").resolve("window.log");
            List<String> logOpts = List.of();
            try {
                Files.createDirectories(wlog.getParent());
                if (!Files.exists(wlog)) Files.createFile(wlog);
                logOpts = List.of("--stdout", wlog.toString(), "--stderr", wlog.toString());
            } catch (IOException ignored) {
                // no browser log
            }
            System.out.println("App window: " + bundle);
            boolean started = macOpen(bundle, logOpts, flags) || (!logOpts.isEmpty() && macOpen(bundle, List.of(), flags));
            if (!started) {
                System.out.println("open could not start " + bundle);
                return null;
            }
            MacWindow w = new MacWindow(lock);   // (lock null: PROLIFERATE_SHARED_PROFILE, the browser's own profile)
            macWindowGuard(w, url);
            return w;
        }

        /** open -n -a bundle [log options] --args flags: true when open started it */
        static boolean macOpen(String bundle, List<String> logOpts, List<String> flags) {
            List<String> cmd = new ArrayList<>(List.of("open", "-n", "-a", bundle));
            cmd.addAll(logOpts);
            cmd.add("--args");
            cmd.addAll(flags);
            try {
                Process open = new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
                if (!open.waitFor(30, java.util.concurrent.TimeUnit.SECONDS)) {
                    open.destroy();
                    return false;
                }
                return open.exitValue() == 0;
            } catch (IOException e) {
                return false;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }

        /**
         * 2026-12-20 Mac app: the app window's browser started by open(1): its process is the one named by the profile's
         * SingletonLock ("host-pid"). Until that appears (60 s at most) it counts as starting.
         */
        static final class MacWindow extends Process {
            private final Path lock;
            private final long started = System.currentTimeMillis();
            private volatile ProcessHandle handle;

            MacWindow(Path lock) { this.lock = lock; }

            private ProcessHandle handle() {
                if (handle == null && lock != null && profileInUse(lock)) {
                    try {
                        String t = Files.readSymbolicLink(lock).toString();
                        handle = ProcessHandle.of(Long.parseLong(t.substring(t.lastIndexOf('-') + 1))).orElse(null);
                    } catch (IOException | RuntimeException ignored) {
                        // not there yet
                    }
                }
                return handle;
            }

            private boolean starting() { return System.currentTimeMillis() - started < 60_000; }

            @Override public boolean isAlive() {
                ProcessHandle h = handle();
                return h != null ? h.isAlive() : starting();
            }

            @Override public int waitFor() throws InterruptedException {
                while (true) {
                    ProcessHandle h = handle();
                    if (h != null) {
                        try {
                            h.onExit().get();
                        } catch (java.util.concurrent.ExecutionException e) {
                            // gone
                        }
                        return 0;
                    }
                    if (!starting()) return 0;
                    Thread.sleep(500);
                }
            }

            @Override public int exitValue() {
                if (isAlive()) throw new IllegalThreadStateException("running");
                return 0;
            }

            @Override public void destroy() {
                ProcessHandle h = handle();
                if (h != null) h.destroy();
            }

            @Override public java.io.OutputStream getOutputStream() { return java.io.OutputStream.nullOutputStream(); }
            @Override public java.io.InputStream getInputStream() { return java.io.InputStream.nullInputStream(); }
            @Override public java.io.InputStream getErrorStream() { return java.io.InputStream.nullInputStream(); }
        }

        /** 2026-12-20 Mac app: set when the app window's browser failed and the default browser was opened instead
         *  (watchWindow then does not report the window gone: the page in the default browser keeps the server). */
        static volatile boolean macFellBack;

        /**
         * 2026-12-20 Mac app (owner: Mac users must never be left with nothing on screen): the Chromium app window must
         * take its profile within 60 s. If its browser ends at once or never gets that far, the app opens in the
         * default browser (Safari) instead, like a Mac without Chrome or Edge.
         */
        static void macWindowGuard(Process window, String url) {
            Path lock = ownProfileLock();
            if (lock == null) return;
            Thread t = new Thread(() -> {
                long start = System.currentTimeMillis();
                try {
                    while (System.currentTimeMillis() - start < 60_000) {
                        if (profileInUse(lock)) {
                            System.out.println("App window is up (" + (System.currentTimeMillis() - start) / 1000 + " s).");
                            return;
                        }
                        Thread.sleep(500);
                    }
                    if (profileInUse(lock)) return;
                    System.out.println("The app window did not appear in 60 s; opening Proliferate in the default browser instead.");
                    macFellBack = true;
                    new ProcessBuilder("open", url).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
                } catch (InterruptedException | IOException e) {
                    System.out.println("Open " + url + " in your browser.");
                }
            }, "mac-window-guard");
            t.setDaemon(true);
            t.start();
        }

        /** The browser switches for the app window (own profile only when the settings mirror exists). */
        static List<String> windowFlags(String url, Path prefsFile) {
            List<String> flags = new ArrayList<>(List.of("--app=" + url, "--window-size=1440,900",
                    "--autoplay-policy=no-user-gesture-required"));
            Path profile = windowProfile();
            // R9c (owner: music still waited for a click): always the own profile now. The settings mirror exists for every
            // install that ran the R9 build once; with no mirror there is nothing to carry over (a fresh install).
            if (profile != null && env("SHARED_PROFILE") == null) {
                flags.add("--user-data-dir=" + profile);
                flags.addAll(OWN_PROFILE_FLAGS);
            }
            return flags;
        }

        /** No first-run / welcome / default-browser / sync prompts in the app's own profile, and no background process. */
        static final List<String> OWN_PROFILE_FLAGS = List.of("--no-first-run", "--no-default-browser-check",
                "--disable-sync", "--disable-background-mode", "--disable-features=msEdgeWelcomePage,msImplicitSignin,SigninIntercept",
                "--disk-cache-size=268435456");   // R14 release: the profile's cache (mostly card images) stays under 256 MB

        /** The app profile's lockfile when the window uses the app's own profile (see windowFlags), else null. Chromium
         *  on the Mac (and Linux) marks a profile in use with a SingletonLock link instead (see profileInUse). */
        static Path ownProfileLock() {
            Path profile = windowProfile();
            return profile != null && env("SHARED_PROFILE") == null ? profile.resolve(isWindows() ? "lockfile" : "SingletonLock") : null;
        }

        /** %LOCALAPPDATA%\Proliferate\window-profile (null when LOCALAPPDATA is not set, e.g. not Windows). */
        static Path windowProfile() {
            String own = env("PROFILE_DIR");   // R14 release: tests point the window profile into a scratch folder
            if (own != null && !own.isBlank()) return Path.of(own).toAbsolutePath();
            String data = System.getenv("PROLIFERATE_DATA_DIR");
            if (data != null && !data.isBlank()) return Path.of(data, "window-profile").toAbsolutePath();
            String local = System.getenv("LOCALAPPDATA");
            if (isMac()) return Release.dataDir().resolve("window-profile");   // 2026-12-20 Mac app: ~/Library/Application Support/Proliferate
            return local == null || local.isBlank() ? null : Path.of(local, "Proliferate", "window-profile");
        }
    }
}
