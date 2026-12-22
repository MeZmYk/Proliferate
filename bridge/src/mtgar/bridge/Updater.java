// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.IOException;
import java.io.PrintStream;
import java.io.Reader;
import java.io.Writer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Installs a downloaded, verified app update (JDK only; no Gson, no Forge). The running Proliferate.exe cannot replace
 * itself, so AppUpdate (in the app server) extracts the new version into <install>/.update-new/, copies the current
 * runtime and bridge.jar to %LOCALAPPDATA%\Proliferate/updates/updater/ and starts this class from there. Then the app
 * server and the launcher exit, and this:
 *
 *   1. waits for them to end (--wait-pid, up to 2 minutes),
 *   2. moves the program items (PROGRAM: app/, runtime/, home/, Proliferate.exe, README.txt, LICENSE-GPL3.txt) into
 *      <install>/previous-version/ and the new ones from .update-new/ into place (renames inside one folder; a journal
 *      file <install>/.update-journal records each step),
 *   3. copies user data from the previous home/ into the new one (carryOver: logs, anything else someone put in home/
 *      or home/forge-run/ that the new version does not have). NOT carried over: home/forge-run/res (the new
 *      release's card database wins; the next start re-checks Forge for newer cards against the new engine) and the old
 *      engine's card-update state (backups/, cardsync-pending/, cardsync-staging/, cardsync.lock, cardsync-auto.json).
 *      They stay in previous-version/. Documents\Proliferate (decks, results) is never touched.
 *   4. starts the new Proliferate.exe and waits until it answers on http://127.0.0.1:<port>/app/. If the install or
 *      the first start fails, everything moves back (rollback), the old version starts again, and the result file says
 *      why (the app shows it once).
 *
 * The previous version stays in previous-version/ until the next update replaces it. If the computer stops in the
 * middle of step 2, the next start of Proliferate.exe finds the journal and rolls back (recoverIfInterrupted).
 */
public final class Updater {
    private Updater() {}

    static final List<String> PROGRAM = List.of("app", "runtime", "home", "Proliferate.exe", "README.txt", "LICENSE-GPL3.txt",
            "THIRD-PARTY-NOTICES.txt",   // R14 release: the notices file ships from now on
            "NOTICE.txt");   // 0.3.3: an in-place update kept the old one (from the update after 0.3.3 on: the installed version's list counts)
    static final String NEW_DIR = ".update-new", PREVIOUS = "previous-version", JOURNAL = ".update-journal",
            FAILED_DIR = ".update-failed", INFO = "update.properties",
            HELPER_DIR = ".update-helper",   // 0.3.3: see AppUpdate.helperDir
            FROM_UPDATER = "FROM_UPDATER",   // 0.3.3: PROLIFERATE_FROM_UPDATER=1: this start comes from the updater, not from a click (see swapping)
            UPDATING = "UPDATING";   // 0.3.3: PROLIFERATE_UPDATING=1 tells the new version it is being checked (ProliferateMain.fail)
    /** R15 release (D18): written into the install folder while the program items are being swapped and removed when
     *  the swap ends (installed or rolled back). A power cut right after app\ moved away leaves a Proliferate.exe that
     *  cannot start (jpackage finds no app\bridge.jar), so recoverIfInterrupted never runs: this note tells the user
     *  how to put the previous version back by hand. */
    static final String RECOVER_NOTE = "UPDATE-INTERRUPTED-READ-ME.txt";
    /** In home/forge-run: never copied from the old version (new card database wins; old card-update state is stale). */
    static final Set<String> FORGE_RUN_SKIP = Set.of("res", "backups", "cardsync-pending", "cardsync-staging", "cardsync.lock",
            "cardsync-auto.json");

    /** Retry window for renames (a virus scanner or a slow-closing process can hold a file for a while). */
    static long retryMillis = 30_000;
    /** Tests only: called before each new item moves in (throw to simulate a failure half way). */
    static Consumer<String> testHook;

    // ------------------------------------------------------------------ the install itself (tested on temp folders)

    /** A new version extracted into root/.update-new is complete enough to install; null = fine, else why not. */
    static String checkNew(Path newDir) {
        if (!Files.isDirectory(newDir)) return "no update is waiting (" + newDir + " is missing)";
        for (String need : List.of("Proliferate.exe", "app/bridge.jar", "runtime", "home/forge-run/res", "home/web")) {
            if (!Files.exists(newDir.resolve(need))) return "the downloaded update is incomplete (no " + need + ")";
        }
        return null;
    }

    /**
     * Swaps root's program items for the ones in root/.update-new, keeping the old ones in root/previous-version and
     * carrying user data over. On any failure everything is moved back before the exception is thrown.
     */
    static void install(Path root, Consumer<String> log) throws IOException {
        Path newDir = root.resolve(NEW_DIR), prev = root.resolve(PREVIOUS), journal = root.resolve(JOURNAL);
        String bad = checkNew(newDir);
        if (bad != null) throw new IOException(bad);
        if (Files.exists(prev)) {   // the version before last: replaced by the one being updated now
            log.accept("Removing the older previous version " + prev);
            deleteTree(prev);
        }
        Files.createDirectories(prev);
        Files.writeString(journal, "started " + Instant.now() + "\n");
        writeRecoverNote(root);   // R15 release (D18)
        try {
            for (String item : PROGRAM) {
                Path from = root.resolve(item);
                if (!Files.exists(from)) continue;
                move(from, prev.resolve(item));
                Files.writeString(journal, "old " + item + "\n", StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.APPEND);
            }
            for (String item : PROGRAM) {
                Path from = newDir.resolve(item);
                if (!Files.exists(from)) continue;
                if (testHook != null) testHook.accept(item);
                move(from, root.resolve(item));
                Files.writeString(journal, "new " + item + "\n", StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.APPEND);
            }
            carryOver(prev.resolve("home"), root.resolve("home"), log);
            if (Files.exists(newDir.resolve(INFO))) Files.copy(newDir.resolve(INFO), prev.resolve("updated-to.properties"), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException e) {
            log.accept("Install failed (" + e + "); restoring the previous version.");
            try {
                rollback(root, log);
            } catch (IOException | RuntimeException back) {
                throw new NotRestored("The update could not be installed (" + reason(e) + "), and putting the previous version back did not finish either ("
                        + reason(back) + "). Start Proliferate again to finish that; the previous version is in " + PREVIOUS + ".", back);
            }
            throw e instanceof IOException io ? io : new IOException(e);
        }
        finished(root, log);
        log.accept("Installed the new version; the previous one is in " + prev);
    }

    /** An install that failed and could not be undone (the journal stays, so the next start tries again). */
    static final class NotRestored extends IOException {
        NotRestored(String m, Throwable cause) { super(m, cause); }
    }

    /** Why a file could not be written or moved, without its path (0.3.3: the message repeated two long ones). */
    static String reason(Throwable e) {
        if (e instanceof java.nio.file.AccessDeniedException) return "access denied";
        if (e instanceof java.nio.file.NoSuchFileException) return "a file is missing: " + name(((java.nio.file.NoSuchFileException) e).getFile());
        if (e instanceof java.nio.file.FileSystemException f && f.getReason() != null) return f.getReason().trim().replaceFirst("\\.$", "");
        return e.getMessage() == null ? e.toString() : e.getMessage();
    }

    private static String name(String file) {
        try {
            return String.valueOf(Path.of(file).getFileName());
        } catch (RuntimeException e) {
            return file;
        }
    }

    /** The end of an install: no journal, no note, nothing waiting. */
    private static void finished(Path root, Consumer<String> log) throws IOException {
        Path newDir = root.resolve(NEW_DIR);
        Files.deleteIfExists(root.resolve(JOURNAL));
        Files.deleteIfExists(root.resolve(RECOVER_NOTE));   // R15 release (D18)
        try {
            deleteTree(newDir);
        } catch (IOException e) {
            log.accept("Could not tidy " + newDir + ": " + e);
        }
    }

    /**
     * 0.3.3 (lifecycle audit): the power went off after the whole new version was in place, before the last touches. The
     * program that runs now IS the new version, so it cannot be moved away (each start tried for 30 s and failed):
     * the install is completed instead. True only when app, runtime, home and Proliferate.exe have all moved in and the
     * old ones are all in previous-version.
     */
    static boolean finishInterrupted(Path root, Consumer<String> log) throws IOException {
        Path newDir = root.resolve(NEW_DIR), prev = root.resolve(PREVIOUS);
        if (checkNew(root) != null) return false;
        for (String item : List.of("app", "runtime", "home", "Proliferate.exe")) {
            if (Files.exists(newDir.resolve(item)) || !Files.exists(prev.resolve(item))) return false;
        }
        for (String item : PROGRAM) {   // the texts beside Proliferate.exe
            if (Files.exists(newDir.resolve(item)) && !Files.exists(root.resolve(item))) move(newDir.resolve(item), root.resolve(item));
        }
        carryOver(prev.resolve("home"), root.resolve("home"), log);
        finished(root, log);
        log.accept("Finished an interrupted update; the previous version is in " + prev);
        return true;
    }

    /** Copies user data from the old home/ into the new one (never overwrites what the new version brought). */
    static void carryOver(Path oldHome, Path newHome, Consumer<String> log) throws IOException {
        if (!Files.isDirectory(oldHome)) return;
        Files.createDirectories(newHome);
        try (Stream<Path> s = Files.list(oldHome)) {
            for (Path p : s.toList()) {
                String name = p.getFileName().toString();
                if (name.equals("forge-run") && Files.isDirectory(p)) {
                    try (Stream<Path> fr = Files.list(p)) {
                        for (Path q : fr.toList()) {
                            String n = q.getFileName().toString();
                            Path to = newHome.resolve("forge-run").resolve(n);
                            if (FORGE_RUN_SKIP.contains(n) || Files.exists(to)) continue;
                            copyTree(q, to);
                            log.accept("Kept " + oldHome.relativize(q));
                        }
                    }
                } else if (!Files.exists(newHome.resolve(name))) {
                    copyTree(p, newHome.resolve(name));
                    log.accept("Kept " + oldHome.relativize(p));
                }
            }
        }
    }

    /** Puts root's previous version back (after a failed install or a failed first start of the new version). */
    static void rollback(Path root, Consumer<String> log) throws IOException {
        Path prev = root.resolve(PREVIOUS), failed = root.resolve(FAILED_DIR);
        if (!Files.isDirectory(prev)) throw new IOException("there is no previous version to restore (" + prev + ")");
        deleteTree(failed);
        Files.createDirectories(failed);
        for (String item : PROGRAM) {
            Path saved = prev.resolve(item), live = root.resolve(item);
            if (!Files.exists(saved)) continue;
            if (Files.exists(live)) move(live, failed.resolve(item));
            move(saved, live);
        }
        Files.deleteIfExists(root.resolve(JOURNAL));
        Files.deleteIfExists(root.resolve(RECOVER_NOTE));   // R15 release (D18)
        try {
            Files.delete(failed);   // 0.3.3: nothing of the new version had moved in: no empty folder stays
            log.accept("Restored the previous version.");
        } catch (IOException notEmpty) {
            log.accept("Restored the previous version; the failed one is in " + failed);
        }
    }

    /** R15 release (D18): the by-hand recovery note (best effort: the install goes on without it). */
    static void writeRecoverNote(Path root) {
        String nl = System.lineSeparator();
        String text = String.join(nl,
                "Proliferate was being updated when this file was written.",
                "",
                "If the update finished, this file is deleted automatically. If you can still read it and Proliferate.exe",
                "does not start, the update was interrupted (for example by a power cut). To get your previous version back:",
                "",
                "  1. Make sure Proliferate is closed.",
                "  2. Make a new folder here, for example \"failed-update\", and move into it whichever of these are in this",
                "     folder: " + String.join(", ", PROGRAM) + ".",
                "  3. Open the folder \"" + PREVIOUS + "\" (in this folder) and move everything in it back into this folder.",
                "  4. Delete the file \"" + JOURNAL + "\" (if you see it) and this file.",
                "  5. Start Proliferate.exe again. It will offer the update again later.",
                "",
                "Your decks and results (Documents\\Proliferate) are not touched by updates.",
                "If this does not help, download the latest zip from the project's GitHub Releases page and unzip it.", "");
        try {
            Files.writeString(root.resolve(RECOVER_NOTE), text, StandardCharsets.UTF_8);
        } catch (IOException e) {
            // a note only: the install itself does not depend on it
        }
    }

    /** True while an updater is at work on this install (its process id is in the .pid file and it runs). */
    static boolean working(Path root) {
        Path file = root.resolve(JOURNAL + ".pid");
        String pid = readProps(file).getProperty("pid");
        if (pid == null || !pid.matches("\\d{1,18}")) return false;
        ProcessHandle p = ProcessHandle.of(Long.parseLong(pid)).orElse(null);
        if (p == null || !p.isAlive()) return false;
        // 0.3.3: after a power cut the number can belong to another program. The updater writes this file itself, so it
        // started before the file was written; a program that started later is not it. (Unknown start time: assume it is.)
        Instant started = p.info().startInstant().orElse(null);
        try {
            return started == null || !started.isAfter(Files.getLastModifiedTime(file).toInstant().plusSeconds(5));
        } catch (IOException e) {
            return started == null;   // the file went away meanwhile: the updater is done
        }
    }

    /**
     * 0.3.3: an updater works on this install and has not finished moving the folders: the new version still waits whole in
     * .update-new, or the swap is on (journal). Afterwards (it starts the new version and checks it) this is false. Never
     * true for a file older than 15 minutes (an updater waits 2 minutes, then moves), so nothing can keep the app closed.
     */
    static boolean swapping(Path root) {
        try {
            long age = System.currentTimeMillis() - Files.getLastModifiedTime(root.resolve(JOURNAL + ".pid")).toMillis();
            return age < 15 * 60_000L && working(root) && (Files.exists(root.resolve(JOURNAL)) || checkNew(root.resolve(NEW_DIR)) == null);
        } catch (IOException e) {
            return false;   // no updater
        }
    }

    /** Called first thing by ProliferateMain: an install that stopped half way (power cut) is rolled back. */
    static boolean recoverIfInterrupted(Path root) {
        Path journal = root.resolve(JOURNAL);
        if (!Files.exists(journal)) return false;
        long retry = retryMillis;
        try {
            Properties lock = readProps(root.resolve(JOURNAL + ".pid"));
            if (working(root)) return false;
            retryMillis = Math.min(retry, 2000);   // 0.3.3: nothing here is about to close; do not hold up every start for 30 s
            if (finishInterrupted(root, System.out::println)) {
                Files.deleteIfExists(root.resolve(JOURNAL + ".pid"));
                writeResult(Release.resultFile(), true, lock.getProperty("from"), lock.getProperty("to"), null);
                return true;
            }
            rollback(root, System.out::println);
            Files.deleteIfExists(root.resolve(JOURNAL + ".pid"));
            writeResult(Release.resultFile(), false, lock.getProperty("from"), lock.getProperty("to"),
                    "The update was interrupted (the computer stopped or the updater was closed); the previous version was restored.");
            return true;
        } catch (Exception e) {
            System.err.println("Could not recover from an interrupted update: " + e);
            return false;
        } finally {
            retryMillis = retry;
        }
    }

    // ------------------------------------------------------------------ main: wait, install, relaunch, check

    /**
     * Updater --root R --wait-pid P [--wait-pid P2] --port 7778 --from 0.2.0 --to 0.3.0 --result F [--log F]
     *         [--no-relaunch]
     */
    public static void main(String[] args) throws Exception {
        args = ArgsEnv.unwrap(args);   // 0.3.3: see ArgsEnv
        Path root = null, result = null, logFile = null;
        List<Long> pids = new ArrayList<>();
        int port = 7778;
        String from = "?", to = "?";
        boolean relaunch = true;
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            switch (a) {
                case "--root" -> root = Path.of(args[++i]).toAbsolutePath().normalize();
                case "--wait-pid" -> pids.add(Long.parseLong(args[++i]));
                case "--port" -> port = Integer.parseInt(args[++i]);
                case "--from" -> from = args[++i];
                case "--to" -> to = args[++i];
                case "--result" -> result = Path.of(args[++i]);
                case "--log" -> logFile = Path.of(args[++i]);
                case "--no-relaunch" -> relaunch = false;
                default -> { }
            }
        }
        if (root == null || result == null) {
            System.err.println("usage: Updater --root <install folder> --result <file> [--wait-pid N] [--port N] [--from V --to V]");
            System.exit(2);
        }
        PrintStream out = logFile == null ? System.out : new PrintStream(Files.newOutputStream(logFile), true, StandardCharsets.UTF_8);
        Consumer<String> log = s -> out.println(Instant.now() + " " + s);
        log.accept("Updating " + root + " from " + from + " to " + to);
        Properties pidInfo = new Properties();
        pidInfo.setProperty("pid", String.valueOf(ProcessHandle.current().pid()));
        pidInfo.setProperty("from", from);
        pidInfo.setProperty("to", to);
        writeProps(root.resolve(JOURNAL + ".pid"), pidInfo);
        try {
            for (long pid : pids) waitFor(pid, 120_000, log);
            Thread.sleep(1500);   // let Windows release the files of the processes that just ended
            try {
                install(root, log);
            } catch (Exception e) {
                writeResult(result, false, from, to, e instanceof NotRestored ? e.getMessage()
                        : "The update could not be installed: " + reason(e) + ". Your version was put back as it was.");
                if (relaunch) launch(root, log);
                return;
            }
            if (!relaunch) {
                writeResult(result, true, from, to, null);
                return;
            }
            Boolean started = launchAndWait(root, port, log);
            if (Boolean.FALSE.equals(started)) {
                log.accept("The new version did not start; going back.");
                try {
                    rollback(root, log);
                    writeResult(result, false, from, to, "Proliferate " + to + " did not start, so " + from + " was restored. See "
                            + (logFile == null ? "the updater log" : logFile) + ".");
                } catch (Exception e) {
                    writeResult(result, false, from, to, "Proliferate " + to + " did not start and restoring " + from + " failed: " + e.getMessage()
                            + ". The previous version is in " + root.resolve(PREVIOUS) + ".");
                }
                launch(root, log);
            } else {
                writeResult(result, true, from, to, null);
            }
        } finally {
            Files.deleteIfExists(root.resolve(JOURNAL + ".pid"));
            log.accept("Updater done.");
            out.flush();
        }
    }

    static void waitFor(long pid, long millis, Consumer<String> log) throws InterruptedException {
        Optional<ProcessHandle> h = ProcessHandle.of(pid);
        if (h.isEmpty()) return;
        log.accept("Waiting for process " + pid + " to end");
        try {
            h.get().onExit().get(millis, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.TimeoutException | java.util.concurrent.ExecutionException e) {
            log.accept("Process " + pid + " is still running after " + millis / 1000 + " s; trying anyway.");
        }
    }

    static Process launch(Path root, Consumer<String> log) { return launch(root, false, log); }

    /** checking = the launcher ends at once (no message box) if it cannot start: see launchAndWait. */
    private static Process launch(Path root, boolean checking, Consumer<String> log) {
        try {
            log.accept("Starting " + root.resolve("Proliferate.exe"));
            ProcessBuilder pb = new ProcessBuilder(root.resolve("Proliferate.exe").toString()).directory(root.toFile())
                    .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD);
            pb.environment().remove("PROLIFERATE_" + UPDATING);
            pb.environment().put("PROLIFERATE_" + FROM_UPDATER, "1");
            if (checking) pb.environment().put("PROLIFERATE_" + UPDATING, "1");
            return pb.start();
        } catch (IOException e) {
            log.accept("Could not start Proliferate.exe: " + e);
            return null;
        }
    }

    /** true = the new version answers; false = it ended (or could not start) without answering; null = still loading. */
    static Boolean launchAndWait(Path root, int port, Consumer<String> log) throws InterruptedException {
        long launched = System.currentTimeMillis();
        Process p = launch(root, true, log);
        if (p == null) return false;
        HttpClient http;
        try {
            http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        } catch (RuntimeException e) {   // 0.3.3 (issue #5): this Java cannot make its local sockets; the new version tests that for itself
            log.accept("Cannot check the new version (" + e + "); leaving it running.");
            return null;
        }
        // the first start reads the card database: give it up to 7 minutes. 0.3.3: longer than the launcher itself waits
        // (6 minutes, ProliferateMain.START_WAIT_MS), so a version that never comes up is seen to end and is rolled back
        boolean ended = false;
        while (System.currentTimeMillis() - launched < 7 * 60_000L) {
            // R15 release (D19): the new version may come up on other ports than the old one (a foreign program on 7778
            // makes ProliferateMain move); it writes the port it used to logs\server.port once it answers
            for (int candidate : startedPorts(root, port, launched)) {
                String url = "http://127.0.0.1:" + candidate + "/app/";
                try {
                    if (http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(3)).build(),
                            HttpResponse.BodyHandlers.discarding()).statusCode() < 500) {
                        log.accept("The new version answers on " + url);
                        return true;
                    }
                } catch (IOException e) {
                    // not up yet
                }
            }
            if (ended) {
                log.accept("Proliferate.exe ended with code " + p.exitValue() + " before answering.");
                return false;
            }
            ended = !p.isAlive();   // 0.3.3: then the ports are asked once more: another launcher (a click on the icon) may have started it
            Thread.sleep(1000);
        }
        log.accept("The new version is still starting after 7 minutes; leaving it running.");
        return null;
    }

    /**
     * R15 release (D19): the ports to try for the relaunched version: the old server's port, plus any port that
     * ProliferateMain wrote to server.port (home\logs, or the data folder's logs when home is read-only) since the
     * launch. An older server.port (carried over from the previous version) is ignored.
     */
    static List<Integer> startedPorts(Path root, int port, long since) {
        List<Integer> ports = new ArrayList<>(List.of(port));
        for (Path f : List.of(root.resolve("home").resolve("logs").resolve("server.port"), Release.dataDir().resolve("logs").resolve("server.port"))) {
            try {
                if (!Files.isRegularFile(f) || Files.getLastModifiedTime(f).toMillis() < since - 2000) continue;
                int p = Integer.parseInt(Files.readString(f).trim());
                if (p > 0 && p < 65536 && !ports.contains(p)) ports.add(p);
            } catch (IOException | RuntimeException e) {
                // being written, or not a number: the next round reads it again
            }
        }
        return ports;
    }

    // ------------------------------------------------------------------ results and files

    static void writeResult(Path file, boolean ok, String from, String to, String error) {
        Properties p = new Properties();
        p.setProperty("id", String.valueOf(System.currentTimeMillis()));
        p.setProperty("ok", String.valueOf(ok));
        p.setProperty("from", from == null ? "?" : from);
        p.setProperty("to", to == null ? "?" : to);
        p.setProperty("at", Instant.now().toString());
        if (error != null) p.setProperty("error", error);
        try {
            writeProps(file, p);
        } catch (IOException e) {
            System.err.println("Could not write " + file + ": " + e);
        }
    }

    static Properties readProps(Path f) {
        Properties p = new Properties();
        if (f == null || !Files.isRegularFile(f)) return p;
        try (Reader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
            p.load(r);
        } catch (IOException e) {
            // empty
        }
        return p;
    }

    static void writeProps(Path f, Properties p) throws IOException {
        Files.createDirectories(f.toAbsolutePath().getParent());
        Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
        try (Writer w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
            p.store(w, "Proliferate update");
        }
        Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
    }

    /** Rename, retrying while Windows reports the item in use (up to retryMillis). */
    static void move(Path from, Path to) throws IOException {
        long end = System.currentTimeMillis() + retryMillis;
        Files.createDirectories(to.getParent());
        while (true) {
            try {
                Files.move(from, to);
                return;
            } catch (FileAlreadyExistsException e) {
                throw e;
            } catch (IOException e) {
                if (System.currentTimeMillis() > end) throw new IOException(
                        "\"" + from.getFileName() + "\" is in use (" + reason(e) + "). Close every Proliferate window, start Proliferate and try again", e);
                try {
                    Thread.sleep(500);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }

    static void copyTree(Path from, Path to) throws IOException {
        if (Files.isDirectory(from)) {
            try (Stream<Path> s = Files.walk(from)) {
                for (Path p : s.toList()) {
                    Path t = to.resolve(from.relativize(p).toString());
                    if (Files.isDirectory(p)) Files.createDirectories(t);
                    else {
                        Files.createDirectories(t.getParent());
                        Files.copy(p, t, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
                    }
                }
            }
        } else {
            Files.createDirectories(to.getParent());
            Files.copy(from, to, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
        }
    }

    static void deleteTree(Path dir) throws IOException {
        if (!Files.exists(dir)) return;
        try (Stream<Path> s = Files.walk(dir)) {
            for (Path p : s.sorted(Comparator.reverseOrder()).toList()) {
                try {
                    Files.deleteIfExists(p);
                } catch (java.nio.file.AccessDeniedException e) {   // read-only file
                    p.toFile().setWritable(true);
                    Files.deleteIfExists(p);
                }
            }
        }
    }
}
