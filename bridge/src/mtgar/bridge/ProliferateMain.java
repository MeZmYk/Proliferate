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
     *  minimised window's timers run about once a minute. 0.3.3: 15 min on a Mac: a Safari tab (no Chrome or Edge) has no
     *  profile lock to show it is still open, and Safari can hold a background tab's timers back for longer than that; a
     *  closed tab still ends the server within seconds (its pagehide signal). */
    static final int IDLE_EXIT = intEnv("IDLE_EXIT", isMac() ? 900 : 150);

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
        if (Release.storeBuild()) System.setProperty(SOCKET_DIR_PROPERTY, noSocketDir().toString());   // 0.3.3: see noSocketDir (before any HttpClient)
        if (isWindows()) {   // 0.3.3 (GitHub issue #5): see loopbackProblem
            IOException bad = loopbackProblem();
            if (bad != null && System.getProperty(SOCKET_DIR_PROPERTY) == null) {
                Integer code = startWithoutSocketFiles();
                if (code != null) System.exit(code);
            }
            if (bad != null) {
                fail(loopbackHelp(bad), null);
                System.exit(1);
            }
        }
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
        // 0.3.3: the icon clicked while an update is about to swap (or swaps) the program's folders: this launcher runs from
        // those folders, so staying (or starting the old version) made the update fail. The updater opens the app when it is done.
        if (!Release.storeBuild() && !isMac() && env(Updater.FROM_UPDATER) == null && env(Updater.UPDATING) == null && Updater.swapping(root)) {
            System.out.println("Proliferate is being updated; it opens by itself when that is done.");
            return;
        }
        boolean waited = takeStartLock(root, START_WAIT_MS);   // 0.3.3: one start at a time (see takeStartLock)
        if (!Release.storeBuild() && !isMac()) Updater.recoverIfInterrupted(root);   // an app update that stopped half way is rolled back (see Updater); a Store install and the Mac app have none
        Path docs = userFolder();   // R14 release: Documents\Proliferate (OneDrive-aware; PROLIFERATE_DOCS_DIR for tests)
        Path prefs = docs.resolve("prefs.json");   // Round 9: the page's settings mirror (see Launcherless.openAppWindow)
        Path logs = logsFolder(home);   // R14 release: home\logs, or %LOCALAPPDATA%\Proliferate\logs when the install folder is read-only
        Path myDecks = docs.resolve("decks");
        // 0.3.3: also in your own data folder: another Windows account that uses this same install writes the one in home\\logs
        List<Path> portFiles = List.of(logs.resolve("server.port"), Release.dataDir().resolve("logs").resolve("server.port"));

        if (env(Updater.UPDATING) == null) waitForRunning(root, portFiles, RUNNING_WAIT_MS);   // 0.3.3: open, but too busy to answer at once

        // R14 release: a running copy of this install that had to move off the usual port (see below) is found again
        for (int remembered : portFiles.stream().mapToInt(ProliferateMain::readPort).distinct().toArray()) {
            if (remembered <= 0 || remembered == port || !answers("http://127.0.0.1:" + remembered + "/app/")
                    || !ownServer(remembered, root) || !sameDecks(remembered, myDecks)) continue;
            releaseStartLock();
            Launcherless.useProfileInUse(root);
            if (waited) Thread.sleep(WAITED_LINGER_MS);
            else if (!noWindow()) watchWindow(Launcherless.openAppWindow("http://127.0.0.1:" + remembered + "/app/" + placeToOpen(remembered), prefs),
                    "http://127.0.0.1:" + remembered, true);
            return;
        }
        if (answers(url)) {
            boolean sameInstall = ownServer(port, root);
            if (sameInstall && sameDecks(port, myDecks)) {   // this install is already running: just show it
                releaseStartLock();
                // waited = the icon was clicked twice while the app started: the first click opens the window
                if (waited) Thread.sleep(WAITED_LINGER_MS);
                else if (!noWindow()) watchWindow(Launcherless.openAppWindow(url + placeToOpen(port), prefs), "http://127.0.0.1:" + port, true);
                return;
            }
            // Something else holds the port: an older copy of Proliferate (another folder, an older version, a dev
            // server). Reusing it showed that copy's old pages and decks, so ask it to quit like its own Quit button,
            // and if it will not let go, run this install on free ports instead.
            // 0.3.3 (lifecycle audit): never while it has a game or a deck test going (it ended without a word, e.g. on
            // opening the Store version with the zip's game open): then this install runs beside it, on free ports too.
            if (sameInstall) {
                // 0.3.3: another Windows account signed in on this PC has it open: its decks and its game showed here
                System.out.println("Another account on this PC is using this Proliferate; starting your own beside it.");
                logs = Release.dataDir().resolve("logs");   // not into the log file the other one is writing
                Files.createDirectories(logs);
            } else if (!isProliferate(port)) {   // 0.3.3: never ask some other program's web server to quit
                System.out.println("Another program answers on port " + port + "; leaving it alone.");
            } else if (busy(port)) {
                System.out.println("Another Proliferate on port " + port + " has a game or a deck test running; leaving it alone.");
                Launcherless.besideRoot = root;   // 0.3.3: a window profile of its own (see besideRoot)
            } else {
                System.out.println("Another Proliferate is using port " + port + "; asking it to close.");
                post("http://127.0.0.1:" + port + "/api/app/quit");
                for (int t = 0; t < 30 && answers(url); t++) Thread.sleep(500);
            }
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
        Path decks = myDecks, results = docs.resolve("results");
        try {
            Files.createDirectories(decks);
            Files.createDirectories(results);
            seedDecks(home.resolve("decks-seed"), decks);
        } catch (IOException e) {
            throw new IOException(cannotWrite(docs, e), e);   // 0.3.3: the message was only the folder's name
        }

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
        boolean noSocketFiles = System.getProperty(SOCKET_DIR_PROPERTY) != null;
        if (noSocketFiles) cmd.add(1, "-D" + SOCKET_DIR_PROPERTY + "=" + noSocketDir());   // 0.3.3: the server too (see noSocketDir)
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
        Path log = freeLog(logs);   // R14 release: the previous start's log is kept as server.previous.log (a crash log survives a relaunch)
        lastLog = log;
        // 2026-12-20 Mac app: like the Store build, Forge runs from a copy in the data folder (Proliferate.app stays unchanged:
        // macOS checks an app bundle, and one opened from Downloads may even run from a read-only copy)
	// Linux: same copy, because AppImage and /usr/lib/ installs are read-only
        Path forgeRun = Release.storeBuild() || isMac() || System.getProperty("os.name").startsWith("Linux") ? storeForgeRun(home.resolve("forge-run")) : home.resolve("forge-run");
        Process server = serverProcess(cmd, forgeRun, log);
        java.util.concurrent.atomic.AtomicReference<Process> current = new java.util.concurrent.atomic.AtomicReference<>(server);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> { Process p = current.get(); if (p != null) p.destroy(); }));

        boolean up = waitUp(server, url, isWindows() && !noSocketFiles ? log : null);
        if (!up && isWindows() && !noSocketFiles && loopbackInLog(log)) {
            // 0.3.3 (issue #5): the launcher could make its sockets, the server (another program file) could not
            System.out.println("The server could not make its local sockets; starting it again without socket files.");
            server.destroy();
            server.waitFor();
            rotate(log);
            cmd.add(1, "-D" + SOCKET_DIR_PROPERTY + "=" + noSocketDir());
            server = serverProcess(cmd, forgeRun, log);
            current.set(server);
            up = waitUp(server, url, null);
        }
        // 0.3.3: a page left open from before (or install.sh on a Mac) reaches the new server before this launcher has seen it
        // answer (it asks every half second): "Restart now" and Quit then showed "stopped while starting (exit code 75)"
        while (!up && !server.isAlive() && server.exitValue() == RESTART_EXIT) {
            System.out.println("Restart requested while starting: starting the server again.");
            for (int t = 0; t < 40 && !portFree(port); t++) Thread.sleep(250);
            rotate(log);
            server = serverProcess(cmd, forgeRun, log);
            current.set(server);
            up = waitUp(server, url, null);
        }
        if (!up && !server.isAlive() && server.exitValue() == 0) {
            System.out.println("Proliferate was closed while it was starting.");
            System.exit(0);
        }
        if (!up) {
            boolean alive = server.isAlive();
            if (alive) server.destroy();
            fail(isWindows() && loopbackInLog(log) ? loopbackHelp(null) : alive ? "Proliferate's server did not answer after " + START_WAIT_MS / 60000 + " minutes, so it was stopped."
                    : "Proliferate's server stopped while starting (exit code " + server.exitValue() + ").", log);
            System.exit(1);
        }
        for (Path portFile : new java.util.LinkedHashSet<>(List.of(logs.resolve("server.port"), portFiles.get(1)))) {
            try {
                Files.createDirectories(portFile.getParent());
                Files.writeString(portFile, port + "\n");
            } catch (IOException e) {
                // only used to find this copy again from a second launch
            }
        }
        everUp = true;
        holdRunLock(root);
        releaseStartLock();   // 0.3.3: a second click waiting for this start finds the server now
        if (!noWindow()) {   // env var: tests
            Process window = Launcherless.openAppWindow(url, prefs);
            windowProcess = window;
            int serverPort = port;
            Thread w = new Thread(() -> watchWindow(window, "http://127.0.0.1:" + serverPort, false), "window-watch");
            w.setDaemon(true);
            w.start();
            String openUrl = url;
            long[] lastClick = {System.currentTimeMillis()};
            macDock(() -> {
                        synchronized (lastClick) {   // a double click opens one window; none while the first one is still coming up
                            long now = System.currentTimeMillis();
                            boolean tooSoon = now - lastClick[0] < 3000;
                            lastClick[0] = now;
                            Path lock = Launcherless.ownProfileLock();
                            if (tooSoon || stillOpening(windowProcess, lock != null && profileInUse(lock), lock != null, Launcherless.macFellBack)) return;
                        }
                        Process again = Launcherless.openAppWindow(openUrl + placeToOpen(serverPort), prefs);
                        if (again != null && windowProcess == null) windowProcess = again;
                    },
                    () -> post("http://127.0.0.1:" + serverPort + "/api/app/quit"));
        }
        int code = server.waitFor();   // the app's Quit button (/api/app/quit) ends the server, and this with it
        releaseRunLock();   // at once: neither the restart below nor an error message may hold up a new start
        while (code == RESTART_EXIT) {   // 2026-12-18: "Restart now" (/api/app/restart): the same server again, same ports
            // 0.3.3: a click on the icon while the server is down waits for this start, as at the first one (it found the port
            // free, started a second server into the same log and said "stopped unexpectedly" although the app was fine)
            // Asked also when this launcher did not have to wait: the old server lets go of the port before it ends, and a click
            // in between can have started the app and given the lock back already.
            takeStartLock(root, START_WAIT_MS);
            if (!portFree(port) && answers(url) && ownServer(port, root) && sameDecks(port, myDecks)) {
                System.out.println("Proliferate was already started again by another click.");
                code = 0;
                break;
            }
            System.out.println("Restart requested: starting the server again.");
            for (int t = 0; t < 40 && !portFree(port); t++) Thread.sleep(250);   // the old process lets go of the port
            rotate(log);
            server = serverProcess(cmd, forgeRun, log);
            current.set(server);
            waitUp(server, url, null);
            holdRunLock(root);
            releaseStartLock();
            code = server.waitFor();
            releaseRunLock();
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

    /**
     * Waits until the server answers: up to six minutes (the first start reads the cards, and a virus scanner checking the
     * new files can slow it a lot). False = it ended, did not answer in time, or (watch != null) its log says that it
     * cannot make its local sockets: it then goes on loading cards for a while before it ends.
     */
    static boolean waitUp(Process server, String url, Path watch) throws InterruptedException {
        long until = System.currentTimeMillis() + START_WAIT_MS;
        for (int i = 1; System.currentTimeMillis() < until && server.isAlive(); i++) {
            if (answers(url)) return true;
            if (watch != null && i % 4 == 0 && loopbackInLog(watch)) return false;
            Thread.sleep(500);
        }
        return false;
    }

    // ------------------------------------------------------------------ 0.3.3 (issue #5): "Unable to establish loopback connection"

    static final String LOOPBACK_ERROR = "Unable to establish loopback connection";

    /**
     * null when this Java can make the pair of local sockets that every HttpClient and server needs, else the error. On some
     * Windows PCs Java 17 makes the socket file in %TEMP% but cannot connect to it, from the zip as well as from the Store
     * (GitHub issue #5), and nothing starts. Java's own TCP way (see noSocketDir) works there, but Java reads its socket
     * folder once per process, so a process that has failed stays broken: a fresh Java has to be started with it
     * (startWithoutSocketFiles). Where this test passes, everything starts exactly as before.
     */
    static IOException loopbackProblem() {
        try {
            java.nio.channels.Selector.open().close();
            return null;
        } catch (IOException e) {
            return e;
        } catch (RuntimeException | Error e) {
            return new IOException(e.toString(), e);
        }
    }

    /** This launcher again in a fresh Java that makes no socket files; its exit code, or null when it could not be started. */
    private static Integer startWithoutSocketFiles() {
        try {
            Path jar = Path.of(ProliferateMain.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            Path java = jar.getParent().resolveSibling("runtime").resolve("bin").resolve("java.exe");
            if (!Files.exists(java)) java = Path.of(System.getProperty("java.home"), "bin", "java.exe");
            System.out.println("This PC cannot use Java's local socket files; starting again without them.");
            Process p = new ProcessBuilder(java.toString(), "-Xmx512m", "-D" + SOCKET_DIR_PROPERTY + "=" + noSocketDir(),
                    "-cp", jar.toString(), "mtgar.bridge.ProliferateMain").redirectErrorStream(true).start();
            p.getOutputStream().close();
            Thread out = new Thread(() -> {   // not waited for: a browser it starts can keep this pipe open after it has ended
                try { p.getInputStream().transferTo(System.out); } catch (IOException e) { /* it ended */ }
            }, "launcher-output");
            out.setDaemon(true);
            out.start();
            int code = p.waitFor();
            out.join(500);
            return code;
        } catch (Exception e) {
            e.printStackTrace();
            return null;
        }
    }

    static boolean loopbackInLog(Path log) { return tail(log, 1000).contains(LOOPBACK_ERROR); }

    /** Both ways failed: something on this PC blocks 127.0.0.1. */
    static String loopbackHelp(IOException e) {
        String why = e == null ? LOOPBACK_ERROR : e.getMessage() + (e.getCause() == null ? "" : ": " + e.getCause().getMessage());
        return "Proliferate could not start: something on this PC stops it from connecting to itself.\n\n"
                + "The app runs a small server on your own PC (address 127.0.0.1) and its window talks to that. Nothing goes over the internet for "
                + "this, but some security programs, firewalls and VPNs block it.\n\n"
                + "What to try, in this order:\n"
                + "1. Restart the PC, then open Proliferate again.\n"
                + "2. If you use a VPN, close it, then open Proliferate again.\n"
                + "3. In your security program or firewall, allow Proliferate.exe and runtime\\bin\\java.exe (both are in Proliferate's folder).\n\n"
                + "(Java says: " + why + ")";
    }

    /** 0.3.3 (lifecycle audit, BLOCKER): non-ASCII paths go to the server by environment (ArgsEnv), not as arguments. */
    static Process serverProcess(List<String> cmd, Path forgeRun, Path log) throws IOException {
        ProcessBuilder pb = new ProcessBuilder();
        pb.command(ArgsEnv.wrap(cmd, pb.environment()));
        return pb.directory(forgeRun.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
    }

    // ------------------------------------------------------------------ 0.3.3 (lifecycle audit): one start at a time

    /** A launcher that waited for another one ends this much later: when the icon is clicked during an update, the waiting
     *  one can be the updater's own, and an updater (0.3.2's too) takes one that ends before it saw the server for a failed start. */
    private static final long WAITED_LINGER_MS = 8000;

    /** Held from the start of launch() until the server answers (or the start failed). */
    private static java.nio.channels.FileChannel startLock;
    /** The server answered once: a failure from now on is not a failed start (see fail). */
    private static volatile boolean everUp;

    /**
     * The first start can take a while and shows nothing yet, so people click the icon again. Both launchers then found
     * the port free and started a server; the second one could not bind and its launcher said "stopped unexpectedly"
     * although the app was fine (and both wrote the same log and the Store's card copy). A launcher now holds this
     * install's lock file while it starts; the next one waits here, then finds the server up. The system frees the lock
     * when a launcher ends in any way. Without a lock file (a read-only data folder), or after millis: go on as before.
     *
     * @return true when another launcher of this install was starting and this one had to wait for it
     */
    static boolean takeStartLock(Path root, long millis) throws InterruptedException {
        boolean waited = false;
        try {
            Path dir = Release.dataDir();
            Files.createDirectories(dir);
            // one lock per install folder (the data folder is shared); not in home\\logs: an update moves home
            Path file = dir.resolve("starting-" + installId(root) + ".lock");
            java.nio.channels.FileChannel ch = java.nio.channels.FileChannel.open(file, java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.WRITE);
            long until = System.currentTimeMillis() + millis;
            while (true) {
                java.nio.channels.FileLock lock;
                try {
                    lock = ch.tryLock();
                } catch (java.nio.channels.OverlappingFileLockException e) {
                    lock = null;   // held in this same process (tests)
                }
                if (lock != null) {
                    startLock = ch;
                    return waited;
                }
                if (!waited) System.out.println("Proliferate is already starting; waiting for it.");
                waited = true;
                if (System.currentTimeMillis() > until) {
                    ch.close();
                    return false;
                }
                Thread.sleep(250);
            }
        } catch (IOException e) {
            return false;
        }
    }

    /** A short name for an install folder. */
    static String installId(Path root) {
        return Integer.toHexString(root.toAbsolutePath().normalize().toString().toLowerCase(java.util.Locale.ROOT).hashCode());
    }

    // ------------------------------------------------------------------ 0.3.3: open, but not answering right now

    /** How long a click on the icon waits for a running copy of this install that does not answer. */
    private static final long RUNNING_WAIT_MS = 10_000;

    /** Held by the launcher while its server runs; the system frees it when the launcher ends in any way. */
    private static java.nio.channels.FileChannel runLock;

    /** The lock, or null when another launcher of this install holds it. */
    private static java.nio.channels.FileChannel tryRunLock(Path root) throws IOException {
        Files.createDirectories(Release.dataDir());
        java.nio.channels.FileChannel ch = java.nio.channels.FileChannel.open(Release.dataDir().resolve("running-" + installId(root) + ".lock"),
                java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.WRITE);
        try {
            if (ch.tryLock() != null) return ch;
        } catch (java.nio.channels.OverlappingFileLockException e) {
            // held in this same process (tests)
        } catch (IOException e) {
            ch.close();
            throw e;
        }
        ch.close();
        return null;
    }

    static void holdRunLock(Path root) {
        try {
            runLock = tryRunLock(root);
        } catch (IOException e) {
            runLock = null;   // no such file possible: a second start does not wait, as before
        }
    }

    static void releaseRunLock() {
        java.nio.channels.FileChannel ch = runLock;
        runLock = null;
        try {
            if (ch != null) ch.close();
        } catch (IOException e) {
            // the lock goes with this process
        }
    }

    /**
     * A server that did not answer within 4 seconds (a slow PC, a very big game) counted as not running: a click on the icon
     * started a second one in the same folder. While its launcher holds the lock it is there, so wait until it answers; the
     * caller then shows it. Nobody is kept out: after a crash the lock is free at once, another program on the port has no
     * such lock, and a server that is stuck for good is left alone after millis (then: a second one on free ports, as before).
     */
    static void waitForRunning(Path root, List<Path> portFiles, long millis) throws InterruptedException {
        long until = System.currentTimeMillis() + millis;
        boolean said = false;
        try {
            while (true) {
                java.nio.channels.FileChannel free = tryRunLock(root);
                if (free != null) {
                    free.close();
                    return;
                }
                java.util.Set<Integer> ports = new java.util.LinkedHashSet<>(List.of(PORT));   // each once: a busy one takes 5 seconds to ask, and both files name the same
                for (Path f : portFiles) if (readPort(f) > 0) ports.add(readPort(f));
                for (int p : ports) if (ownServer(p, root)) return;
                if (System.currentTimeMillis() > until) {
                    System.out.println("The running Proliferate still does not answer; starting another one beside it.");
                    return;
                }
                if (!said) System.out.println("Proliferate is open but does not answer yet; waiting for it.");
                said = true;
                Thread.sleep(500);
            }
        } catch (IOException e) {
            // no lock file: as before
        }
    }

    static void releaseStartLock() {
        java.nio.channels.FileChannel ch = startLock;
        startLock = null;
        try {
            if (ch != null) ch.close();
        } catch (IOException e) {
            // the lock goes with this process
        }
    }

    /** True when what answers on this port is a Proliferate (or a Stackwise, its name before 0.2.0). */
    static boolean isProliferate(int port) {
        return says(port, "/api/status", "\"status\"\\s*:") && says(port, "/app/", "(?i)proliferate|stackwise");
    }

    /** True when the Proliferate on this port has a game in progress, or a deck test / tournament running. */
    static boolean busy(int port) {
        return says(port, "/api/game/status", "\"running\"\\s*:\\s*true")
                || says(port, "/api/status", "\"status\"\\s*:\\s*\"(running|starting)\"")
                || says(port, "/api/tournament/status", "\"status\"\\s*:\\s*\"(running|starting|paused)\"");
    }

    private static boolean says(int port, String path, String regex) {
        try {
            HttpClient http = HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(1)).build();
            HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                    .timeout(java.time.Duration.ofSeconds(4)).build(), HttpResponse.BodyHandlers.ofString());
            return r.statusCode() == 200 && java.util.regex.Pattern.compile(regex).matcher(r.body()).find();
        } catch (Exception e) {
            return false;   // an old version without it, or not Proliferate: as before
        }
    }

    /** What to do when Documents\\Proliferate cannot be made or written (after "Proliferate could not start: "). */
    static String cannotWrite(Path docs, IOException e) {
        return "it " + cannotWriteText(docs, e);
    }

    /** The same after a subject ("Proliferate can't write to ..."). */
    static String cannotWriteText(Path docs, IOException e) {
        // Windows' Controlled folder access answers "no such file" for a new file in a folder that is there
        boolean blocked = e instanceof java.nio.file.AccessDeniedException || e instanceof java.nio.file.NoSuchFileException;
        boolean full = !blocked && diskFull(docs);
        String why = blocked ? "access denied" : full ? "the disk is full" : e.toString();
        return "can't write to the folder where your decks and settings are kept:\n" + docs + "\n(" + why + ")\n\n"
                + (full ? "Free some space on that disk, then start Proliferate again."
                : isMac() ? "Open System Settings > Privacy & Security > Files and Folders, allow Proliferate to use the Documents folder, then open it again."
                : "If Windows asked about, or blocked, changes to your Documents: open Windows Security > Virus & threat protection > Ransomware protection "
                + "> Allow an app through Controlled folder access, and add Proliferate (its Proliferate.exe and runtime\\bin\\java.exe). "
                + "Also check that the folder is not read-only and that the disk is not full. Then start Proliferate again.");
    }

    /** Less than 1 MB free where p is. */
    static boolean diskFull(Path p) {
        try {
            while (p != null && !Files.exists(p)) p = p.getParent();
            return p != null && Files.getFileStore(p).getUsableSpace() < 1 << 20;
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    /**
     * 0.3.3 (a Mac player: "when I click on the icon ... is it supposed to always take me home? I was just viewing my AI
     * match and now that window is gone"): where a window opened by another click on the icon goes: to the game (also a watched
     * one), the tournament or the deck test that is running, else Home (""). The page joins a running game by itself on
     * #/game; the older window's table then says that the game is open in another window, and offers to take it back.
     * (An open window can't be brought forward from here: neither Chrome nor Edge has a command for that, only for a new one.)
     */
    static String placeToOpen(int port) {
        if (says(port, "/api/game/status", "\"running\"\\s*:\\s*true")) return "#/game";
        if (says(port, "/api/tournament/status", "\"status\"\\s*:\\s*\"(running|starting|paused)\"")) return "#/tournament";
        if (says(port, "/api/status", "\"status\"\\s*:\\s*\"(running|starting|cancelling)\"")) return "#/lab?tab=test&pick=1";
        return "";
    }

    /** The first window was started but its browser has not taken its profile yet: a second one would only fight it for that. */
    static boolean stillOpening(Process window, boolean profileInUse, boolean ownProfile, boolean fellBack) {
        return ownProfile && !profileInUse && !fellBack && window != null && window.isAlive();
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
     * Documents (OneDrive can move it, e.g. to %USERPROFILE%\\OneDrive\\Documents), else the classic one. 0.3.3: with no
     * Proliferate folder in either, but one with decks still in OneDrive's Documents (its backup was switched off
     * later, and Windows then starts a new, empty Documents): that one, instead of an app that seems to have lost them.
     */
    static Path userFolder() {
        String override = env("DOCS_DIR");
        if (override != null && !override.isBlank()) return Path.of(override).toAbsolutePath();
        Path classic = Path.of(System.getProperty("user.home"), "Documents");
        if (Files.isDirectory(classic.resolve("Proliferate")) || Files.isDirectory(classic.resolve("Stackwise"))) return classic.resolve("Proliferate");
        if (isWindows()) {
            try {
                File d = javax.swing.filechooser.FileSystemView.getFileSystemView().getDefaultDirectory();
                if (d != null && d.isDirectory()) {
                    Path now = d.toPath().resolve("Proliferate");
                    Path left = Files.exists(now) ? null : leftInOneDrive(System.getenv());
                    return left != null ? left : now;
                }
            } catch (Throwable e) {
                // no desktop support: the classic folder
            }
        }
        return classic.resolve("Proliferate");
    }

    /** <OneDrive>\\Documents\\Proliferate when it holds decks, else null (see userFolder). */
    static Path leftInOneDrive(java.util.Map<String, String> env) {
        for (String k : List.of("OneDrive", "OneDriveConsumer", "OneDriveCommercial")) {
            String base = env.get(k);
            if (base == null || base.isBlank()) continue;
            Path p = Path.of(base, "Documents", "Proliferate");
            File[] decks = p.resolve("decks").toFile().listFiles(f -> f.isFile() && f.getName().matches("(?i)[^.].*\\.(txt|dck|dec)"));
            if (decks != null && decks.length > 0) return p;
        }
        return null;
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

    static final String SOCKET_DIR_PROPERTY = "jdk.net.unixdomain.tmpdir";

    /**
     * 0.3.3 (a YouTube viewer: the Microsoft Store install failed with "an error java loop something"; the portable zip
     * worked). Java 17.0.x on Windows wakes its network threads (every HttpClient, the server's sockets) through a pair
     * of local sockets, made since the JDK-8280944 backport as Unix-domain socket files in %TEMP%. In a Store (MSIX)
     * install Windows redirects writes under AppData (file system virtualization, the bindflt driver), and on some PCs
     * the socket file is then made where the connect does not look: "IOException: Unable to establish loopback
     * connection" and nothing starts (OpenJDK nio-dev, "UNIX domain sockets bug on Windows", March 2023: MSIX only, some
     * machines only, the same app from a zip works). A Store build points Java's socket folder (jdk.net.unixdomain.tmpdir)
     * at this folder, which never exists, so the bind fails and Java uses its own built-in fallback: the same pair over
     * TCP 127.0.0.1, as Java always did before. Nothing creates this folder; the launcher removes it if something did.
     */
    static Path noSocketDir() {
        Path dir = Release.dataDir().resolve("no-socket-files");
        try {
            deleteTree(dir);
        } catch (IOException | RuntimeException e) {
            // still no socket files there unless it exists; Java then uses it, as every other install does
        }
        return dir;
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

    /** server.log -> server.previous.log (best effort). False = it is still there: in use or read-only. */
    static boolean rotate(Path log) {
        try {
            if (Files.exists(log)) Files.move(log, log.resolveSibling(log.getFileName().toString().replace(".log", ".previous.log")), StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (IOException e) {
            return false;   // a restart writes over its own log
        }
    }

    /**
     * 0.3.3: this start's log: server.log, or server-2.log ... while another running copy writes to that one (Windows does not
     * let it be renamed then): writing over it emptied that copy's log, just what a bug report needs.
     */
    static Path freeLog(Path logs) {
        for (int i = 1; i <= 9; i++) {
            Path log = logs.resolve(i == 1 ? "server.log" : "server-" + i + ".log");
            if (rotate(log)) return log;
        }
        return logs.resolve("server.log");   // none can be renamed: as before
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
        releaseStartLock();   // 0.3.3: the message can stay open for hours; a new start must not wait for it
        log = outsideStorePackage(log);
        StringBuilder msg = new StringBuilder(what);
        if (log != null) {
            msg.append("\n\nThe log file is:\n").append(log);
            String tail = tail(log, 12);
            if (!tail.isBlank()) msg.append("\n\nIts last lines:\n").append(tail);
        }
        msg.append("\n\nIf this keeps happening, please report it (with the log file) on the project's GitHub Issues page.");
        System.err.println(msg);
        // 0.3.3: started by the updater (Updater.launchAndWait) and never came up: end now, so it puts the previous version
        // back and says why. This message kept the launcher alive, and the failed version counted as installed.
        if (!everUp && env(Updater.UPDATING) != null) return;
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

    /**
     * 0.3.3: a Store (MSIX) install's files under %LOCALAPPDATA% may really be in %LOCALAPPDATA%\\Packages\\<package>\\LocalCache\\Local,
     * and Explorer (outside the package) then finds nothing at the path the app itself uses. That real path when the file is
     * there, else the path as it is. The package's name comes from its folder, WindowsApps\\<name>_<version>_x64__<publisher>.
     */
    static Path outsideStorePackage(Path file) {
        if (file == null || !Release.storeBuild()) return file;
        try {
            Path jar = Path.of(ProliferateMain.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            Path real = inPackage(jar.getParent().getParent().getFileName().toString(), Path.of(System.getenv("LOCALAPPDATA")), file);
            return real != null && Files.exists(real) ? real : file;
        } catch (Exception e) {
            return file;
        }
    }

    /** Where Windows keeps local\\... for the package installed in this folder, or null (not a package, not under local). */
    static Path inPackage(String installFolder, Path local, Path file) {
        String[] part = installFolder.split("_");
        if (part.length != 5 || !file.startsWith(local)) return null;
        return local.resolve("Packages").resolve(part[0] + "_" + part[4]).resolve("LocalCache").resolve("Local").resolve(local.relativize(file).toString());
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
        String theirs = field(port, "/api/status", "appRoot");
        return theirs != null && !theirs.isBlank() && samePath(theirs, root);   // no appRoot: a server from before this check, or not Proliferate at all
    }

    /**
     * 0.3.3: true unless the server on this port says that it uses another decks folder than ours. Every Windows account on a
     * PC shares 127.0.0.1, so with one install for two accounts (the Store version, a shared folder) the second one got the
     * first one's decks, settings and running game.
     */
    static boolean sameDecks(int port, Path decks) {
        String theirs = field(port, "/api/decks", "folder");
        return theirs == null || theirs.isBlank() || samePath(theirs, decks);
    }

    private static boolean samePath(String theirs, Path ours) {
        try {
            return Path.of(theirs).toAbsolutePath().normalize().equals(ours.toAbsolutePath().normalize());
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** One text field of a JSON answer, or null (plain text match: the launcher does not use a JSON library). */
    static String field(int port, String path, String name) {
        try {
            HttpClient http = HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(1)).build();
            String body = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                    .timeout(java.time.Duration.ofSeconds(5)).build(), HttpResponse.BodyHandlers.ofString()).body();
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"" + name + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(body);
            return m.find() ? unescape(m.group(1)) : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** JSON text without its backslashes ("\\\\", "\\/", "\\u0027": Gson writes ' & < > = like that). */
    static String unescape(String s) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '\\' || i + 1 >= s.length()) { out.append(c); continue; }
            char n = s.charAt(++i);
            if (n == 'u' && i + 4 < s.length()) {
                out.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16));
                i += 4;
            } else {
                out.append(n == 'n' ? '\n' : n == 't' ? '\t' : n == 'r' ? '\r' : n);
            }
        }
        return out.toString();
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
     * 0.3.3 (lifecycle audit): secondClick = this launcher only opened one more window of a running app. It leaves once the
     * server has been gone for 12 s: it runs from app\\ and runtime\\, and stayed until every window was closed, so "Restart
     * to update" could not move those folders and undid the update. (The first launcher stays: it restarts the server.)
     */
    static void watchWindow(Process window, String base, boolean secondClick) {
        if (window == null) return;
        long[] lastUp = {System.currentTimeMillis()};
        try {
            while (!window.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) {
                if (secondClick && gone(base, lastUp)) return;
            }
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
                if (secondClick && gone(base, lastUp)) return;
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

    static long goneMillis = 12_000;   // not final: tests

    /** True once nothing has listened on base's port for goneMillis (asked every 2 s at most; lastUp[0] = last seen). */
    static boolean gone(String base, long[] lastUp) {
        long now = System.currentTimeMillis();
        if (now - lastUp[0] < 2000) return false;
        try (java.net.Socket s = new java.net.Socket()) {
            s.connect(new java.net.InetSocketAddress("127.0.0.1", URI.create(base).getPort()), 1000);
            lastUp[0] = now;
            return false;
        } catch (IOException e) {
            return now - lastUp[0] >= goneMillis;
        }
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
        try (java.net.ServerSocket s = new java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))) { return s.getLocalPort(); }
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

    /**
     * First run: copy the starter decks (never overwrites a deck you already have). 0.3.3: each one once: a starter deck
     * you deleted came back at every start. decks\\.starter-decks lists the ones already given (a name with a leading dot is
     * not shown as a deck); a folder from before this file that has anything in it has had them all.
     */
    static void seedDecks(Path seed, Path decks) throws IOException {
        if (!Files.isDirectory(seed)) return;
        Path given = decks.resolve(".starter-decks");
        java.util.Set<String> had = new java.util.TreeSet<>();
        boolean known = Files.isRegularFile(given), used;
        try (var s = Files.list(decks)) {
            used = !known && s.findAny().isPresent();
        }
        if (known) {
            try {
                had.addAll(Files.readAllLines(given));
            } catch (IOException e) {
                return;   // unreadable: rather no starter deck than a deleted one back
            }
        }
        // 0.3.3: the list is there before the first copy, and each deck arrives whole (temp name, then one rename): a first
        // start cut off here left half a deck and a folder that looked used, so the starter deck never came
        if (!known && !used) writeGiven(given, had);
        boolean added = false;
        try (var s = Files.list(seed)) {
            for (Path p : (Iterable<Path>) s::iterator) {
                String name = p.getFileName().toString();
                if (had.contains(name)) continue;
                Path to = decks.resolve(name);
                if (!used && !Files.exists(to)) {
                    Path part = decks.resolve("." + name + ".part");
                    Files.copy(p, part, StandardCopyOption.COPY_ATTRIBUTES, StandardCopyOption.REPLACE_EXISTING);
                    Files.move(part, to);
                }
                added |= had.add(name);
            }
        }
        if (added) writeGiven(given, had);
    }

    private static void writeGiven(Path given, java.util.Set<String> had) {
        try {
            Files.write(given, had);
        } catch (IOException e) {
            // asked again at the next start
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
            int page = url.indexOf('#');
            if (page >= 0) System.out.println("Going back to " + url.substring(page));
            // 0.3.3: the app is in Safari since the app window failed: the game's seat is known only there, not in Chrome
            Path own = ownProfileLock();
            if (macFellBack && own != null && !profileInUse(own)) browsers.clear();
            for (String b : browsers) {
                if (new File(b).exists()) {
                    try {
                        List<String> cmd = new ArrayList<>();
                        if (isMac()) cmd.addAll(macNative(System.getProperty("os.arch"), new File("/usr/bin/arch").canExecute()));
                        cmd.add(b);
                        cmd.addAll(flags);
                        // its output is not read: discard it, so a chatty browser can never block on a full pipe
                        ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true)
                                .redirectOutput(ProcessBuilder.Redirect.DISCARD);
                        if (isMac()) {   // 2026-12-20 Mac app: kept in logs/window.log instead (a file never blocks), for "Report a Mac problem"
                            Path wlog = Release.dataDir().resolve("logs").resolve("window.log");
                            try {
                                Files.createDirectories(wlog.getParent());
                                if (Files.exists(wlog) && Files.size(wlog) > 2_000_000) Files.delete(wlog);   // 0.3.3: it only ever grew
                                pb.redirectOutput(ProcessBuilder.Redirect.appendTo(wlog.toFile()));
                            } catch (IOException ignored) {
                                // keep DISCARD
                            }
                            System.out.println("App window: " + b);
                        }
                        Process p = pb.start();
                        if (isMac()) macWindowGuard(p, url);
                        return p;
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
         * 0.3.3 (Mac CI on Apple silicon: Chrome started by the test shows up in 5-7 s; the first one started by our app sat
         * silent for over 60 s, so Safari opened instead; later starts were quick). The app's main program is a script, which
         * macOS may run as an Intel program, and what it starts then prefers its Intel half too: all of Chrome is translated
         * first. arch asks for the Apple half, and takes the Intel one when a browser has no other. It turns into the
         * browser (same process), so watching and closing the window work as before. Intel Macs: nothing.
         */
        static List<String> macNative(String javaArch, boolean archThere) {
            return "aarch64".equals(javaArch) && archThere ? List.of("/usr/bin/arch", "-arm64", "-x86_64") : List.of();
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
                        if (!window.isAlive()) {
                            Thread.sleep(1500);   // a browser that hands over to another process of its own
                            if (profileInUse(lock)) return;
                            System.out.println("The app window's browser ended at once (exit " + window.exitValue()
                                    + "); opening Proliferate in the default browser instead.");
                            break;
                        }
                        Thread.sleep(500);
                    }
                    if (window.isAlive() && !profileInUse(lock))
                        System.out.println("The app window did not appear in 60 s; opening Proliferate in the default browser too.");
                    else if (window.isAlive()) return;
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

        /**
         * 0.3.3: set when this install runs beside another one of yours that is in a game. With one window profile for both,
         * the second window joined the first one's browser process, and neither server could tell that its own window was
         * closed (the lockfile is held while either is open). The settings are still the same: prefs.json fills a new profile.
         */
        static volatile Path besideRoot;

        /** A second click on an install that runs beside another one opens in the profile it uses. */
        static void useProfileInUse(Path root) {
            besideRoot = root;
            Path lock = ownProfileLock();
            if (lock == null || !profileInUse(lock)) besideRoot = null;
        }

        /** The window's profile folder (see usualProfile), or this install's own one beside it (besideRoot). */
        static Path windowProfile() {
            Path usual = usualProfile(), root = besideRoot;
            return usual == null || root == null ? usual : usual.resolveSibling(usual.getFileName() + "-" + installId(root));
        }

        /** %LOCALAPPDATA%\Proliferate\window-profile (null when LOCALAPPDATA is not set, e.g. not Windows). */
        static Path usualProfile() {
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
