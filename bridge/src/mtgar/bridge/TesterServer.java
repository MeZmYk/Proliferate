// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.File;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;

/**
 * The deck tester's web page: http://localhost:7778/tester (only this computer can reach it).
 *   GET  /tester        the page (bridge/web/tester.html)
 *   GET  /api/decks     your deck files in my-decks/ and Forge's precons (with colors)
 *   GET  /api/deckfile?name=x.txt   one of your files (or name=precon:Name) as text (for the paste box)
 *   POST /api/check     check a pasted list: {"text","format","commanders":[...]} -> each card line, did-you-mean
 *   POST /api/run       start a test run: {"deck","opponents":[...],"games","format","maxRounds","seed","threads",
 *                       "maxMinutes","earlyEnd","concede","aiThinkSeconds","quiet"}; a deck is a spec string or a pasted list {"name","text","commanders"}
 *   GET  /api/status    progress and, when done, the summary
 *   GET  /results/...   the result files
 * One run at a time. Uses the JDK's small built-in web server.
 * With --app true (java bridge/Launcher.java app) it also serves the desktop app: /app/, /pic, /api/deck/save,
 * /api/card, /api/game/start|status|stop, /api/app/quit, /api/prefs (see AppServer, docs/APP-API.md); --ws-port (default 7779)
 * is the game WebSocket's port; --prefs FILE = where the app's settings are mirrored (default: prefs.json next to the
 * --my-decks folder).
 */
public final class TesterServer {
    private final File myDecks, results, page;
    private volatile DeckTester.Progress progress = new DeckTester.Progress();
    /** 0.3.2: the AI tournament running or last run (null = none since the server started). */
    volatile Tournament tournament;

    boolean tournamentActive() {
        Tournament t = tournament;
        String now = t == null ? "" : t.status;   // read once: it can go from starting to running between two readings, and then none of them matched
        return now.equals("running") || now.equals("paused") || now.equals("starting");
    }
    /** The desktop app's routes (/app, /pic, /api/game/..., see AppServer); null = deck tester only. */
    private AppServer app;

    TesterServer(File myDecks, File results, File page) {
        this.myDecks = myDecks;
        this.results = results;
        this.page = page;
    }

    public static void main(String[] args) throws Exception {
        args = ArgsEnv.unwrap(args);   // 0.3.3: paths with non-ASCII letters come by environment (ArgsEnv), before any NIO
        Map<String, String> opt = new LinkedHashMap<>();
        for (int i = 0; i + 1 < args.length; i += 2) opt.put(args[i].replaceFirst("^--", ""), args[i + 1]);
        int port = Integer.parseInt(opt.getOrDefault("port", "7778"));
        TesterServer t = new TesterServer(new File(opt.getOrDefault("my-decks", "my-decks")).toPath().toAbsolutePath().normalize().toFile(),
                new File(opt.getOrDefault("results", "results")).toPath().toAbsolutePath().normalize().toFile(),
                new File(opt.getOrDefault("page", "tester.html")).getAbsoluteFile());
        if (Boolean.parseBoolean(opt.getOrDefault("app", "false"))) t.enableApp(Integer.parseInt(opt.getOrDefault("ws-port", "7779")));   // "java bridge/Launcher.java app"
        if (t.app != null) {   // R10 play with friends (OnlineHost, docs/MULTIPLAYER.md): the friends' port, its address, the relay
            t.app.configureOnline(Integer.parseInt(opt.getOrDefault("online-port", "-1")), opt.get("online-bind"), opt.get("relay"));
        }
        if (t.app != null && opt.containsKey("prefs")) {   // Round 9: where the app's settings are mirrored (AppServer.Prefs)
            t.app.prefs = new AppServer.Prefs(new File(opt.get("prefs")).toPath());
        } else if (t.app != null && Boolean.parseBoolean(opt.getOrDefault("quiet", "false"))) {
            t.app.prefs = null;   // a --quiet test server never touches the real settings mirror (unless --prefs is given)
        }
        if (t.app != null && opt.containsKey("records")) {   // R10 value pack: where win-loss records go (ValuePack)
            t.app.value.setRecords(new File(opt.get("records")).toPath());
        } else if (t.app != null && Boolean.parseBoolean(opt.getOrDefault("quiet", "false"))) {
            t.app.value.setRecords(null);   // a --quiet test server never touches the real records (unless --records is given)
        }
        AppUpdate.cardsAtStart(java.nio.file.Path.of("").toAbsolutePath(), System.out::println);   // a staged card update goes in before Forge opens the zips
        boolean appMode = t.app != null;
        Thread loader = new Thread(() -> loadForge(appMode), "forge-loader");   // load cards while the page opens
        loader.start();
        t.start(port);
        // 2026-12-17 evening: the app window's profile lockfile (ProliferateMain passes it): held while that browser runs
        if (opt.containsKey("window-lock")) t.windowLock = java.nio.file.Path.of(opt.get("window-lock"));
        AppServer.restartable = Boolean.parseBoolean(opt.getOrDefault("restartable", "false"));   // 2026-12-18: "Restart now"
        t.startIdleExit(Integer.parseInt(opt.getOrDefault("idle-exit-seconds", "0")));
        t.quiet = Boolean.parseBoolean(opt.getOrDefault("quiet", "false"));   // --quiet true: automated tests, no sound in the page
        if (appMode) FilesReplaced.watch(AppUpdate.packagedRoot() == null ? null : AppUpdate.packagedRoot().toFile());
        if (appMode) AppUpdate.startBackground(port);   // automatic card + app update checks (background, after a pause)
        if (appMode && t.app.prefs != null) {   // 0.3.3: can we still write there? (Notices)
            Thread check = new Thread(() -> Notices.checkFolders(t.myDecks, t.app.prefs.file, t.app.value.records), "folder-check");
            check.setDaemon(true);
            check.start();
        }
        String url = "http://localhost:" + port + "/tester";
        System.out.println("Deck tester: " + url + "   (your decks: " + t.myDecks + ")");
        if (t.app != null) System.out.println("Proliferate app: http://127.0.0.1:" + port + "/app/");
        if (Boolean.parseBoolean(opt.getOrDefault("open-window", "false"))) LiveGame.openUrl(url);
    }

    /** Loads Forge's cards (main's "forge-loader" thread; the Android app calls it on its own thread). */
    public static void loadForge(boolean appMode) {
        LiveGame.initForge();
        if (appMode) {
            // QA3 N2: warm up what the first "Start game" needs (precon list + colors for random opponents, the card
            // name index), so the first game after launch starts as fast as later ones
            long t0 = System.currentTimeMillis();
            try {
                DeckTester.preconColors();
                JsonObject probe = new JsonObject();
                probe.addProperty("name", "Sol Ring");
                CardLookup.answer(probe);
            } catch (RuntimeException e) {
                System.err.println("App warm-up skipped: " + e);
            }
            System.err.println("App warm-up done in " + (System.currentTimeMillis() - t0) + " ms");
            // 2026-12-17 speed: Deck Lab's first Optimize took 6-9 s (Forge's Commander deck data loads on first use, under
            // a class lock); load it now in the background, at low priority, so the first Optimize answers in a blink
            Thread opt = new Thread(() -> {
                try { Thread.sleep(5000); OptimizerPool.source(); }
                catch (Throwable e) { System.err.println("Optimizer warm-up skipped: " + e); }
            }, "optimizer-warmup");
            opt.setDaemon(true);
            opt.setPriority(Thread.MIN_PRIORITY);
            if (!Platform.ANDROID) opt.start();   // a phone keeps its memory for the game
        }
    }

    /**
     * R21 android (docs/ANDROID-PLAN.md 3.2): the app server for a host that serves HTTP itself (the Android app's Netty
     * front): the same routes as "java bridge/Launcher.java app", with the app's own folders. The host passes every
     * request to dispatch(). wsPort = the game WebSocket's port; prefs / records = the settings mirror and the records
     * file (null = off). Call loadForge(true) on a background thread afterwards.
     */
    public static TesterServer forHost(File myDecks, File results, File page, int wsPort, File prefs, File records) {
        TesterServer t = new TesterServer(myDecks.getAbsoluteFile(), results.getAbsoluteFile(), page.getAbsoluteFile());
        t.enableApp(wsPort);
        t.app.configureOnline(-1, null, null);
        t.app.prefs = prefs == null ? null : new AppServer.Prefs(prefs.toPath());
        t.app.value.setRecords(records == null ? null : records.toPath());
        t.myDecks.mkdirs();
        t.results.mkdirs();
        return t;
    }

    /** R21 android: one request from a host's own HTTP server: the same routes and slow-route split as start(). */
    public void dispatch(HttpCall ex) {
        if (slow(ex.getRequestURI().getPath())) {
            try {
                SLOW.execute(() -> serve(ex));
                return;
            } catch (java.util.concurrent.RejectedExecutionException full) {
                // queue full: answer on this thread
            }
        }
        serve(ex);
    }

    /** R21 android: ends a host's app server: stops a running game and the friends' room. */
    public void shutdown() {
        cancelTests();   // 0.3.3: the finished games are saved in the background (the phone's process lives on for a while)
        if (app != null) app.stop("The app was closed.");
    }

    /** Add the desktop app's routes (bridge/web/app/, games over WebSocket); see AppServer and docs/APP-API.md. */
    void enableApp(int wsPort) {
        app = new AppServer(myDecks, page.getAbsoluteFile().getParentFile().toPath(), wsPort);
        app.stopTests = this::stopTestForExit;   // 0.3.3: Restart now, Restart to update and Quit save a running test first
    }

    void start(int port) throws IOException {
        myDecks.mkdirs();
        results.mkdirs();
        // R14 final: a deep accept queue: when a burst of connections overflowed the default (50) while the server was busy
        // for a moment, Windows clients only retried after 3 + 6 + 12 s, which looked like a 20 s freeze
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 512);
        // several requests at once (the app polls status while a game starts or stops). R14 final: a bounded pool (it was
        // an unbounded cached pool), and the slow routes (deck checks with typo suggestions, card lookups, the Deck Lab's
        // analysis) run on their own small pool, so a burst of them never takes the threads that serve pages, pictures
        // and /api/status.
        server.setExecutor(pool("tester-http", 48));
        server.createContext("/", jdk -> {
            HttpCall ex = new JdkHttpCall(jdk);   // R21 arch: the routes see an HttpCall (Android serves them over Netty)
            if (slow(ex.getRequestURI().getPath())) {
                try {
                    SLOW.execute(() -> serve(ex));
                    return;
                } catch (java.util.concurrent.RejectedExecutionException full) {
                    // queue full: answer on this thread (still correct, just not isolated)
                }
            }
            serve(ex);
        });
        server.start();
    }

    /** R14 final: the routes that can take seconds (CardLookup suggestions, bracket / curve / optimize analysis). */
    static boolean slow(String path) {
        return path.equals("/api/check") || path.equals("/api/card") || path.equals("/api/deckfile")
                || path.equals("/api/bracket") || path.startsWith("/api/bracket/")
                || path.equals("/api/curve") || path.startsWith("/api/curve/");
    }

    private static final java.util.concurrent.ThreadPoolExecutor SLOW = slowPool();

    private static java.util.concurrent.ThreadPoolExecutor slowPool() {
        int n = Math.max(2, Math.min(6, Runtime.getRuntime().availableProcessors() / 2));
        java.util.concurrent.ThreadPoolExecutor p = new java.util.concurrent.ThreadPoolExecutor(n, n, 30, java.util.concurrent.TimeUnit.SECONDS,
                new java.util.concurrent.LinkedBlockingQueue<>(512), daemon("tester-slow"));
        p.allowCoreThreadTimeOut(true);
        return p;
    }

    /** A fixed-size pool whose idle threads end after 30 s; extra tasks wait in the queue. */
    static java.util.concurrent.ThreadPoolExecutor pool(String name, int threads) {
        java.util.concurrent.ThreadPoolExecutor p = new java.util.concurrent.ThreadPoolExecutor(threads, threads, 30, java.util.concurrent.TimeUnit.SECONDS,
                new java.util.concurrent.LinkedBlockingQueue<>(), daemon(name));
        p.allowCoreThreadTimeOut(true);
        return p;
    }

    private static java.util.concurrent.ThreadFactory daemon(String name) {
        return r -> {
            Thread th = new Thread(r, name);
            th.setDaemon(true);
            return th;
        };
    }

    private static final byte[] REPLACED = ("{\"ok\":false,\"error\":\"" + FilesReplaced.TITLE + ". " + FilesReplaced.TEXT + "\"}").getBytes(StandardCharsets.UTF_8);

    private void serve(HttpCall ex) {
        try {
            handle(ex);
        } catch (LinkageError e) {   // 0.3.3: a class could not be read. The page got no answer at all and waited for a minute
            if (!FilesReplaced.lookNow()) throw e;
            try {
                send(ex, 200, "application/json", REPLACED);
            } catch (Exception ignored) {
                ex.close();
            }
        } catch (Exception e) {
            try {
                send(ex, 500, "text/plain", String.valueOf(e).getBytes(StandardCharsets.UTF_8));
            } catch (Exception ignored) {
                ex.close();
            }
        }
    }

    // ------------------------------------------------------------------ Round 6 (d): exit when the window is gone

    /** When a page last called /api/... (the app shell polls /api/status every 5 s); 0 = no page yet. */
    private volatile long lastPageCall = 0;
    /** R33: the app window said it is closing (pagehide beacon): end soon, even with a game left open. Any page call clears it. */
    private volatile boolean pageClosed = false;
    private volatile long pageClosedAt = 0;
    /** How long after that the server ends: 10 s (2026-12-17 evening: also after the launcher's signal, which was 2 s; a
     *  window Edge reopens after relaunching itself calls /api/status within that and cancels it). */
    private volatile long closeGraceMs = 10_000;
    /** The app window profile's lockfile (--window-lock), or null. While a browser holds it the window is not closed. */
    volatile java.nio.file.Path windowLock;
    /** --quiet true: the page plays no sound (automated test games; the owner hears test audio otherwise). */
    volatile boolean quiet = false;

    /**
     * --idle-exit-seconds N (N > 0; the packaged app passes it, see ProliferateMain): end this server once no page has
     * called /api/... for N seconds and nothing is running (no app game in progress, no deck test). With a game still
     * "in progress" (a closed window leaves the game waiting for its player) it ends after 6 N. Only armed after the first
     * page call, so a slow first start or a window that never opened can't end it. N should stay well above 60:
     * browsers slow a minimised window's timers to about one per minute.
     */
    void startIdleExit(int seconds) {
        if (seconds <= 0) return;
        Thread watch = new Thread(() -> {
            long lastTick = System.currentTimeMillis();
            while (true) {
                try { Thread.sleep(5000); } catch (InterruptedException e) { return; }
                long tick = System.currentTimeMillis();
                // The computer slept (or the clock jumped): the page could not call either. Start counting afresh,
                // so waking the PC never ends the server before the window has had a chance to call again.
                if (tick - lastTick > 30_000 && lastPageCall != 0) lastPageCall = tick;
                lastTick = tick;
                long seen = lastPageCall;
                if (seen == 0) continue;
                long idle = (System.currentTimeMillis() - seen) / 1000;
                if (idle < seconds && !pageClosed) continue;
                String test = progress.status;   // read once, see tournamentActive
                boolean testing = test.equals("running") || test.equals("starting") || tournamentActive();   // 0.3.2: + tournaments
                boolean playing = false;
                try {
                    playing = app != null && app.status().get("running").getAsBoolean();
                } catch (RuntimeException e) {
                    // can't tell: count it as playing (the longer limit applies)
                    playing = true;
                }
                // R33: a window that said it closed ends the server closeGraceMs later (10 s; the launcher's signal comes once the browser
                // has let go of the app profile for 3 s), a game left open or not: the old 15 minute
                // wait kept the files locked, so unzipping an update over the folder failed ("being used by another process")
                if (pageClosed) {
                    if (System.currentTimeMillis() - pageClosedAt < closeGraceMs) continue;
                    // 2026-12-17 evening (owner: Watch AI stuck on "Connecting...", the server had exited 13 s after the
                    // game started): Edge can restart itself mid-session; the old page says goodbye, the reopened
                    // window can take longer than the grace. While its browser still holds the app profile, stay.
                    if (windowLock != null && ProliferateMain.profileInUse(windowLock)) continue;
                    // 2026-12-18 QA S-M1: a deck test used to keep the server (and the folder's files) alive with no
                    // window until the last game, up to 10000 games. Only the explicit closed / window-gone signals get
                    // here (a minimised window never sends them): stop the test like its Cancel button (the finished
                    // games keep their report), then exit. A page that called meanwhile (a reload) keeps the server.
                    if (testing || "cancelling".equals(progress.status)) {
                        stopTestForExit();
                        if (!pageClosed) continue;
                    }
                } else {
                    if (idle < seconds || testing || (playing && idle < 6L * seconds)) continue;
                    // 0.3.1 (owner: "server has stopped" with the window still open after ~30 min in the background):
                    // Chrome and Edge slow down or freeze a minimised or covered window's page, so it can stop calling
                    // for longer than any limit. While the window's browser still holds the app profile, the window is
                    // open: keep the server.
                    if (windowLock != null && ProliferateMain.profileInUse(windowLock)) continue;
                }
                System.out.println("No app window for " + idle + " s" + (playing ? " (a game was left waiting)" : "")
                        + ": the server is exiting.");
                System.exit(0);
            }
        }, "idle-exit");
        watch.setDaemon(true);
        watch.start();
    }

    /** 2026-12-18 QA m4: the sites the app links to (and their subdomains); only these open through /api/app/open-url. */
    static final List<String> OUTSIDE_HOSTS = List.of("scryfall.com", "github.com", "ko-fi.com", "commanderspellbook.com",
            "edhrec.com", "tcgplayer.com", "cardkingdom.com", "cardmarket.com",
            "youtube.com", "youtu.be",
            "proliferatemtg.com",
            "discord.gg", "discord.com");   // 0.3.3: Report a bug opens the Discord #bug-reports invite   // 2026-12-20 Mac app: the download page (AppUpdate.DOWNLOAD_PAGE)   // 2026-12-20 owner: the Proliferate channel and its videos (common/store.js)

    /** The link to open in the default browser, or null: https only, an OUTSIDE_HOSTS site, default port, no user
     *  name, and nothing that could split or quote the command-line argument it becomes. */
    static String outsideUrl(String s) {
        if (s == null || s.isEmpty() || s.length() > 2000) return null;
        // 2026-12-18 final QA (P-9): the link as sent must already be plain printable ASCII (the app encodes its links):
        // no space, control or non-ASCII character (scryfall.com/ with an accented letter was accepted once encoded), no double quote,
        // backslash or encoded NUL. (An apostrophe stays allowed: encodeURIComponent keeps it, as in card names.)
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c <= ' ' || c > '~' || c == '"' || c == '\\') return null;
        }
        if (s.toLowerCase(java.util.Locale.ROOT).contains("%00")) return null;
        try {
            java.net.URI u = new java.net.URI(s);
            String host = u.getHost();
            if (!"https".equalsIgnoreCase(u.getScheme()) || host == null || u.getRawUserInfo() != null
                    || (u.getPort() != -1 && u.getPort() != 443)) return null;
            host = host.toLowerCase(java.util.Locale.ROOT);
            boolean known = false;
            for (String h : OUTSIDE_HOSTS) if (host.equals(h) || host.endsWith("." + h)) known = true;
            if (!known) return null;
            String out = u.toASCIIString();
            for (int i = 0; i < out.length(); i++) {
                char c = out.charAt(i);
                if (c <= ' ' || c > '~' || c == '"' || c == '\\') return null;
            }
            return out;
        } catch (java.net.URISyntaxException e) {
            return null;
        }
    }

    /** POST /api/app/open-url {"url"} (2026-12-18 QA m4): open one of the app's outside links in the default browser
     *  (not the app window's own browser profile). {"ok":true} or {"ok":false,"error"}: the page then opens it itself. */
    static JsonObject openOutside(JsonObject req) {
        JsonObject out = new JsonObject();
        String url = outsideUrl(req != null && req.has("url") && req.get("url").isJsonPrimitive() ? req.get("url").getAsString() : null);
        String why = url == null ? "not a link this app opens"
                : !Platform.WINDOWS && !Platform.MAC ? "not on this system" : null;
        if (why == null && Platform.MAC) {   // 2026-12-20 Mac app: the default browser (open), not the app window's profile
            if (!Platform.openWithSystem(url)) why = "could not start the browser";
        } else if (why == null) {
            try {
                new ProcessBuilder("rundll32.exe", "url.dll,FileProtocolHandler", url).redirectErrorStream(true)
                        .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            } catch (IOException | RuntimeException e) {
                why = "could not start the browser";
            }
        }
        out.addProperty("ok", why == null);
        if (why != null) out.addProperty("error", why);
        return out;
    }

    static final long EXIT_WAIT_MS = 20_000;   // the longest the app waits for a stopped test's report before it exits

    private static boolean active(DeckTester.Progress p) {
        String now = p.status;   // read once, see tournamentActive
        return "running".equals(now) || "starting".equals(now) || "cancelling".equals(now);
    }

    /** Cancels a running Test vs AI and tournament. Takes no lock: a start that is still loading cards never holds up the exit. */
    private void cancelTests() {
        DeckTester.Progress p = progress;
        Tournament t = tournament;
        if (active(p)) p.cancel();
        if (t != null && tournamentActive()) t.cancel();
    }

    /** QA S-M1: the app is ending (window closed, Restart now, Restart to update, Quit) during a deck test: cancel it (as
     *  its Cancel button does, so the finished games are saved as a partial report) and wait up to 20 s for that.
     *  0.3.3: the same for a tournament, which used to be lost. */
    void stopTestForExit() {
        DeckTester.Progress p = progress;
        Tournament t = tournament;
        boolean test = active(p), event = tournamentActive();
        if (!test && !event) return;
        System.out.println("The app is closing during a " + (event ? "tournament (" + t.gamesDone + "/" + t.gamesTotal : "deck test (" + p.done + "/" + p.total)
                + " games): stopping it; the finished games are saved.");
        cancelTests();
        long until = System.currentTimeMillis() + EXIT_WAIT_MS;
        while (System.currentTimeMillis() < until && (test && active(p) || event && tournamentActive())) {
            try { Thread.sleep(100); } catch (InterruptedException e) { return; }
        }
        if (test) System.out.println("Deck test " + p.status + (p.resultsDir != null ? " (results: " + p.resultsDir + ")" : "") + ".");
        if (event) System.out.println("Tournament " + t.status + (t.resultsDir != null ? " (results: " + t.resultsDir + ")" : "") + ".");
    }

    private void handle(HttpCall ex) throws Exception {
        String path = ex.getRequestURI().getPath();
        if (!sameComputer(ex)) {   // R10 security (docs/MULTIPLAYER.md): only pages of this server on this computer
            send(ex, 403, "text/plain", "forbidden".getBytes());
            return;
        }
        if (!capBody(ex)) return;   // R15 release (D20)
        if (path.equals("/api/app/closed")) {   // R33: navigator.sendBeacon from the app window's pagehide
            closeGraceMs = 10_000;   // a reload calls /api/status again at once and cancels it
            pageClosed = true;
            pageClosedAt = System.currentTimeMillis();
            send(ex, 204, "text/plain", new byte[0]);
            return;
        }
        if (path.equals("/api/app/window-gone")) {   // 2026-12-17: the launcher saw the app window's browser let go of its profile
            closeGraceMs = 10_000;   // was 2 s; a window Edge reopens after relaunching itself calls /api/status within this
            pageClosed = true;
            pageClosedAt = System.currentTimeMillis();
            send(ex, 204, "text/plain", new byte[0]);
            return;
        }
        if (path.startsWith("/api/")) { lastPageCall = System.currentTimeMillis(); pageClosed = false; }
        if (path.equals("/api/app/open-url") && ex.getRequestMethod().equals("POST")) {   // 2026-12-18 QA m4
            json(ex, openOutside(body(ex)));
            return;
        }
        if (app != null && app.handle(ex)) return;
        if (path.equals("/") || path.equals("/tester")) {
            send(ex, 200, "text/html; charset=utf-8", Files.readAllBytes(page.toPath()));
        } else if (path.equals("/api/decks")) {
            json(ex, decks());
        } else if (path.equals("/api/status")) {
            JsonObject st = status();
            if (quiet) st.addProperty("quiet", true);   // --quiet: test servers; the page plays no sound at all
            st.addProperty("platform", Platform.name());   // R21 android: the web app hides desktop-only items on "android"
            st.addProperty("os", Platform.os());   // 2026-12-20 Mac app: a few hints are worded for Windows or the Mac
            st.addProperty("online", Release.onlineEnabled());   // 2026-12-17: false = public build, Play with friends says "Coming soon"
            st.addProperty("flavour", Release.flavour());        // "public" | "friends" (release.properties online=)
            st.addProperty("restartable", AppServer.restartable);   // 2026-12-18: the launcher can restart the server
            if (Platform.ANDROID) {   // R21 android: what a phone allows (docs/ANDROID-PLAN.md 3.9)
                JsonObject lim = new JsonObject();
                lim.addProperty("maxGames", Platform.ANDROID_MAX_GAMES);
                lim.addProperty("gameThreads", maxGameThreads());
                lim.addProperty("maxSeatsByMemory", Memory.maxSeats());   // R21 coordinator (r21-memory proposal)
                st.add("limits", lim);
            }
            json(ex, st);
        } else if (path.equals("/api/check") && ex.getRequestMethod().equals("POST")) {
            JsonObject req = body(ex);
            String missing = Notices.missing(req, "text");   // 0.3.3: it answered 500 NullPointerException
            if (missing != null) send(ex, 400, "application/json", DeckTester.GSON.toJson(AppServer.error("the field \"" + missing + "\" is missing")).getBytes(StandardCharsets.UTF_8));
            else json(ex, check(req));
        } else if (path.equals("/api/deckfile")) {
            // 2026-12-18 final QA (B): the raw query, decoded once (getQuery() is decoded already, so a second decode
            // turned the '+' of "Tymna + Thrasios.txt" into a space: "No such deck file")
            json(ex, deckFile(AppServer.query(ex, "name")));
        } else if (path.equals("/api/run") && ex.getRequestMethod().equals("POST")) {
            json(ex, run(body(ex)));
        } else if (path.equals("/api/run/cancel") && ex.getRequestMethod().equals("POST")) {
            json(ex, cancel());
        } else if (path.equals("/api/tournament/start") && ex.getRequestMethod().equals("POST")) {   // 0.3.2: AI tournaments
            json(ex, startTournament(body(ex)));
        } else if (path.equals("/api/tournament/status")) {
            Tournament t = tournament;
            JsonObject st = t == null ? new JsonObject() : t.state();
            if (t == null) st.addProperty("status", "idle");
            json(ex, st);
        } else if (path.equals("/api/tournament/pause") && ex.getRequestMethod().equals("POST")) {
            Tournament t = tournament;
            if (t != null) t.pause(true);
            json(ex, t == null ? new JsonObject() : t.state());
        } else if (path.equals("/api/tournament/resume") && ex.getRequestMethod().equals("POST")) {
            Tournament t = tournament;
            if (t != null) t.pause(false);
            json(ex, t == null ? new JsonObject() : t.state());
        } else if (path.equals("/api/tournament/cancel") && ex.getRequestMethod().equals("POST")) {
            Tournament t = tournament;
            if (t != null && tournamentActive()) t.cancel();
            json(ex, t == null ? new JsonObject() : t.state());
        } else if (path.equals("/api/tournament/estimate")) {
            json(ex, Tournament.estimateBasis(results));
        } else if (path.equals("/api/whatsnew")) {   // 0.3.2: the one-time "What's new" panel after an update (common/whatsnew.js)
            JsonObject o = new JsonObject();
            o.addProperty("version", Release.current());
            o.addProperty("notes", Release.notes());
            json(ex, o);
        } else if (path.equals("/api/test-history")) {   // 0.3.2: Past runs of Test vs AI (?id=... = one run's summary)
            json(ex, testHistory(AppServer.query(ex, "id")));
        } else if (path.startsWith("/results/")) {
            File f = new File(results, path.substring("/results/".length())).getCanonicalFile();
            if (!f.toPath().startsWith(results.getCanonicalFile().toPath()) || !f.isFile()) {
                send(ex, 404, "text/plain", "not found".getBytes());
                return;
            }
            String type = f.getName().endsWith(".html") ? "text/html; charset=utf-8"
                    : f.getName().endsWith(".json") ? "application/json" : "text/plain; charset=utf-8";
            send(ex, 200, type, Files.readAllBytes(f.toPath()));
        } else {
            send(ex, 404, "text/plain", "not found".getBytes());
        }
    }

    /**
     * R10 security: the server listens on 127.0.0.1 only, but a web page from anywhere can still make the browser send
     * requests to it. So: the Host header must name this computer (127.0.0.1 / localhost / [::1]; stops DNS rebinding,
     * where a site's own name points at 127.0.0.1), and a request that changes something (not GET/HEAD) carrying an
     * Origin must come from such an origin too (stops other sites from posting /api/deck/delete or /api/app/quit).
     * Requests without these headers (Java's own clients, curl, the launcher) are not affected.
     */
    static boolean sameComputer(HttpCall ex) {
        String host = ex.getRequestHeaders().getFirst("Host");
        if (host != null && !loopbackHost(host)) return false;
        String m = ex.getRequestMethod();
        if (m.equals("GET") || m.equals("HEAD")) return true;
        String origin = ex.getRequestHeaders().getFirst("Origin");
        if (origin == null) return true;   // ("null", a sandboxed or file:// page, is refused below)
        try {
            java.net.URI u = java.net.URI.create(origin);
            return ("http".equals(u.getScheme()) || "https".equals(u.getScheme())) && u.getHost() != null
                    && loopbackHost(u.getHost() + (u.getPort() > 0 ? ":" + u.getPort() : ""));
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * R15 release (D20): the largest request body any route accepts. Real bodies are a pasted deck list, a deck file or
     * the settings mirror (AppServer.Prefs caps that at 2 MB): far below this. Several routes read the whole body into
     * memory, so without a cap a local program could make the server run out of memory.
     */
    static final long MAX_REQUEST_BODY = 16L * 1024 * 1024;

    /**
     * R15 release (D20): answers 413 when Content-Length is over MAX_REQUEST_BODY (false = answered, stop), and caps
     * the body stream for requests without a length (chunked): reading past the cap throws, which serve() answers 500.
     */
    static boolean capBody(HttpCall ex) throws IOException {
        String len = ex.getRequestHeaders().getFirst("Content-Length");
        if (len != null) {
            long n;
            try {
                n = Long.parseLong(len.trim());
            } catch (NumberFormatException e) {
                n = Long.MAX_VALUE;
            }
            if (n > MAX_REQUEST_BODY) {
                send(ex, 413, "text/plain", "request body too large".getBytes(StandardCharsets.UTF_8));
                return false;
            }
        }
        ex.setStreams(new CappedInput(ex.getRequestBody(), MAX_REQUEST_BODY), null);
        return true;
    }

    /** An input stream that throws once more than max bytes have been read (R15 release, D20). */
    static final class CappedInput extends java.io.FilterInputStream {
        private final long max;
        private long count;

        CappedInput(java.io.InputStream in, long max) {
            super(in);
            this.max = max;
        }

        private int counted(int n) throws IOException {
            if (n > 0 && (count += n) > max) throw new IOException("request body too large (over " + max / (1024 * 1024) + " MB)");
            return n;
        }

        @Override public int read() throws IOException {
            int b = super.read();
            if (b >= 0) counted(1);
            return b;
        }

        @Override public int read(byte[] b, int off, int len) throws IOException {
            return counted(super.read(b, off, len));
        }

        @Override public long skip(long n) throws IOException {
            long k = super.skip(n);
            if (k > 0 && (count += k) > max) throw new IOException("request body too large");
            return k;
        }
    }

    /** "127.0.0.1:7778", "localhost", "[::1]:7778" ... (the port is not checked). */
    static boolean loopbackHost(String hostHeader) {
        String h = hostHeader.trim().toLowerCase();
        if (h.startsWith("[")) h = h.substring(1, Math.max(1, h.indexOf(']')));
        else if (h.indexOf(':') >= 0 && h.indexOf(':') == h.lastIndexOf(':')) h = h.substring(0, h.indexOf(':'));
        return h.equals("127.0.0.1") || h.equals("localhost") || h.equals("::1");
    }

    /** Your deck files (names only; the page loads one into the paste box) and the precons with their colors. */
    JsonObject decks() {
        JsonObject out = new JsonObject();
        out.addProperty("ready", LiveGame.forgeReady());
        out.addProperty("folder", myDecks.getPath());
        if (!LiveGame.forgeReady()) return out;   // the page asks again in a moment
        JsonArray mine = new JsonArray();
        JsonObject mtimes = new JsonObject();   // R14 final: last modified (ms) per file, so the app can refresh stale tiles
        File[] files = myDecks.listFiles(f -> f.isFile() && !f.getName().startsWith(".") && !f.getName().equalsIgnoreCase("README.txt"));
        if (files != null) {
            java.util.Arrays.sort(files);
            for (File f : files) {
                mine.add(f.getName());
                mtimes.addProperty(f.getName(), f.lastModified());
            }
        }
        out.add("mine", mine);
        out.add("mtimes", mtimes);
        JsonArray precons = new JsonArray();
        for (Map.Entry<String, String> e : DeckTester.preconColors().entrySet()) {
            JsonObject p = new JsonObject();
            p.addProperty("name", e.getKey());
            p.addProperty("colors", e.getValue());
            precons.add(p);
        }
        out.add("precons", precons);
        return out;
    }

    /** A file from my-decks as text for the paste box (.dck files are turned into a plain list). */
    JsonObject deckFile(String name) throws IOException {
        JsonObject out = new JsonObject();
        if (name.startsWith("precon:")) {   // a Forge precon as a list, to start from
            try {
                File pf = LiveGame.precon(name.substring(7));
                forge.deck.Deck pd = forge.deck.io.DeckSerializer.fromFile(pf);
                out.addProperty("text", DeckImport.toText(pd));
                out.addProperty("name", pf.getName().replaceFirst("\\.dck$", ""));
                out.add("aiSkips", aiSkips(pd));   // 0.2.4 import audit (D2): what the AI will not play when it plays this precon
            } catch (Exception e) {
                out.addProperty("error", e.getMessage());
            }
            return out;
        }
        File f = new File(myDecks, name);
        if (!f.getCanonicalFile().getParentFile().equals(myDecks.getCanonicalFile()) || !f.isFile()) {
            out.addProperty("error", "no such deck file: " + name);
            return out;
        }
        String no = Notices.notADeck(f);
        if (no != null) {
            out.addProperty("error", name + ": " + no);
            return out;
        }
        if (name.toLowerCase().endsWith(".dck")) {
            DeckImport.Result r = DeckImport.read(f, true);
            if (r.parsed() == null) {
                out.addProperty("error", name + ": " + DeckImport.notADeck(r));
                return out;
            }
            out.addProperty("text", DeckImport.toText(r.parsed()));
        } else {
            // 0.3.3 (deck audit): a list saved by Notepad as ANSI or UTF-16 imported fine but Open / Share / Play failed with
            // "Server error 500: MalformedInputException": read it as DeckImport does (BOM-aware, UTF-8 else Windows-1252)
            out.addProperty("text", DeckImport.readText(f.toPath()));
        }
        out.addProperty("name", name.replaceFirst("\\.[^.]+$", ""));
        return out;
    }

    /** Check a pasted list: {"text", "format", "commanders": [names]} -> every card line, problems, commander choices. */
    static JsonObject check(JsonObject req) {
        boolean commander = !req.has("format") || !"constructed".equalsIgnoreCase(req.get("format").getAsString());
        DeckImport.Result r = parsePasted(req, commander);
        JsonObject out = new JsonObject();
        out.addProperty("ok", r.ok());
        out.add("lines", r.lines());
        JsonArray problems = new JsonArray();
        r.problems().forEach(problems::add);
        out.add("problems", problems);
        if (!r.notes().isEmpty()) {   // 0.3.3 (checklist A-154, A-163): cards read as outside the deck, or as a heading; never stops a game
            JsonArray notes = new JsonArray();
            r.notes().forEach(notes::add);
            out.add("notes", notes);
        }
        if (r.leftOut() != null) out.addProperty("leftOut", r.leftOut());   // fb-0150
        out.addProperty("legality", r.legality());
        forge.deck.Deck d = r.parsed();
        out.addProperty("cards", d.getAllCardsInASinglePool().countAll());
        out.addProperty("mainCards", d.getMain().countAll());
        JsonArray cmd = new JsonArray();
        d.getCommanders().forEach(c -> cmd.add(c.getName()));
        out.add("commanders", cmd);
        JsonArray options = new JsonArray();
        DeckImport.commanderOptions(d).forEach(options::add);
        out.add("commanderOptions", options);
        out.add("aiSkips", aiSkips(d));
        // R10 formats: Brawl (60 / 100) and Oathbreaker use their own Forge checks and commander choices (Formats)
        String fmt = req.has("format") ? req.get("format").getAsString().toLowerCase() : "commander";
        // 2026-12-17 house rules: "banned" (the format's banned list, always), "bannedWarning"; with "houseRules":true
        // the legality check leaves the banned list out (card pool, colour identity, size, singleton still count)
        boolean houseRules = HouseRules.flag(req);
        try {
            HouseRules.describe(out, fmt, d, houseRules);
            // Forge's Commander check never tests the banned list: without house rules the banned cards make it illegal
            if (!houseRules && fmt.equals("commander") && r.legality() == null && d.getMain().countAll() > 0) {
                String p = HouseRules.problem("commander", d);
                if (p != null) out.addProperty("legality", p);
            }
            if (houseRules) out.addProperty("houseRules", true);
        } catch (RuntimeException e) {
            // Forge still loading: no banned list yet
        }
        // 2026-12-18 QA F1: every problem of the deck at once ("legality" keeps Forge's first one, for older callers)
        try {
            out.add("issues", issues(fmt, d, r.problems(), houseRules, r.legality(), meantCompanions(r.lines())));
        } catch (RuntimeException e) {
            out.add("issues", new JsonArray());   // Forge still loading
        }
        String legalIn = fmt.equals("constructed") && d.getMain().countAll() > 0 ? LegalIn.asked(req) : null;   // fb-0024: Standard, Modern...
        if (legalIn != null) {
            List<LegalIn.Problem> broken = LegalIn.problems(legalIn, d);
            out.addProperty("legalIn", legalIn);
            if (!broken.isEmpty()) {   // else Forge's own answer stays (stickers, attractions...)
                JsonArray all = new JsonArray();
                broken.forEach(p -> all.add(issue(p.kind(), p.text(), p.cards(), false)));
                out.add("issues", all);
                out.addProperty("legality", String.join(" ", broken.stream().map(LegalIn.Problem::text).toList()));
            }
        }
        companion(out, fmt, d, r.lines());
        if (fmt.equals("brawl") || fmt.equals("brawl100") || fmt.equals("oathbreaker")) {
            String problem = d.getMain().countAll() > 0 ? Formats.legality(fmt, d, houseRules) : null;
            out.addProperty("legality", problem);
            out.addProperty("formatNote", Formats.formatNote(fmt, problem));
            out.addProperty("formatLegal", problem == null && r.ok());
            JsonArray fo = new JsonArray();
            Formats.commanderOptions(fmt, d).forEach(fo::add);
            out.add("commanderOptions", fo);
            if (fmt.equals("oathbreaker")) {   // R15 shell-polish: each Oathbreaker box lists its own cards (with colour identity)
                JsonArray obs = new JsonArray(), sigs = new JsonArray();
                java.util.Set<String> seen = new java.util.HashSet<>();
                for (forge.item.PaperCard pc : d.getAllCardsInASinglePool().toFlatList()) {
                    forge.card.CardRules cr = pc.getRules();
                    if (!seen.add(pc.getName()) || !(cr.canBeOathbreaker() || cr.canBeSignatureSpell())) continue;
                    forge.card.ColorSet ci = cr.getColorIdentity();
                    JsonObject o = new JsonObject();
                    o.addProperty("name", pc.getName());
                    o.addProperty("colors", (ci.hasWhite() ? "W" : "") + (ci.hasBlue() ? "U" : "") + (ci.hasBlack() ? "B" : "") + (ci.hasRed() ? "R" : "") + (ci.hasGreen() ? "G" : ""));
                    (cr.canBeOathbreaker() ? obs : sigs).add(o);
                }
                out.add("oathbreakers", obs);
                out.add("signatures", sigs);
            }
        }
        return out;
    }

    /**
     * 2026-12-18 QA F1: all of a deck's rule problems for the chosen format, each {"kind","text","cards":[...],"blocks"}.
     * kind: commander | size | identity | copies | banned | legality. blocks = a game cannot start with it today
     * (AppServer.start refuses a deck with no commander, and banned cards without the house rule); the rest Forge still
     * plays as a casual game. Commander is checked rule by rule; the other formats keep their one Forge / Formats answer
     * (still shown in "formatNote"). Unrecognized names are reported per line, not here.
     */
    static JsonArray issues(String fmt, forge.deck.Deck d, List<String> problems, boolean houseRules, String legality, java.util.Set<String> companions) {
        JsonArray out = new JsonArray();
        boolean cmdFormat = fmt.equals("commander") || fmt.equals("brawl") || fmt.equals("brawl100") || fmt.equals("oathbreaker");
        if (!cmdFormat || d == null) {
            if (legality != null && d != null && d.getMain().countAll() > 0) out.add(issue("legality", legality, List.of(), false));
            return out;
        }
        List<forge.item.PaperCard> cmds = d.getCommanders();
        if (cmds.isEmpty() && problems.stream().anyMatch(p -> p.startsWith("no commander")))
            out.add(issue("commander", "No commander yet: pick it in the Commander box, or put it under a \"Commander\" line in the list. A game cannot start without one.", List.of(), true));
        if (!fmt.equals("commander")) {   // Brawl / Oathbreaker: Formats.legality (its banned lists included)
            String p = d.getMain().countAll() > 0 ? Formats.legality(fmt, d, houseRules) : null;
            if (p != null && !cmds.isEmpty()) out.add(issue("legality", p.replace("\n", ", ").replace(":, ", ": "), List.of(), false));
            return out;
        }
        if (d.getMain().countAll() == 0) return out;   // an empty list: the problems already say so
        if (!cmds.isEmpty()) {
            String pair = forge.deck.DeckFormat.Commander.getCommanderConformanceProblem(d);
            // colour identity is its own issue below
            if (pair != null && !pair.contains("color identity")) out.add(issue("commander", "Commander: " + pair + ".", List.of(), false));
            // 0.2.4 import audit (B2): Forge accepts a Background alone as the commander; the rules need a creature with
            // "Choose a Background" next to it
            else if (pair == null && cmds.stream().allMatch(c -> c.getRules().getType().hasSubtype("Background")))
                out.add(issue("commander", "Commander: a Background (" + cmds.get(0).getName() + ") cannot be a commander on its own; pick a commander with \"Choose a Background\" and keep the Background as its partner.", List.of(cmds.get(0).getName()), false));
        }
        int total = d.getMain().countAll() + cmds.size();
        if (total != 100) out.add(issue("size", "A Commander deck has exactly 100 cards, commander included; this one has " + total + ".", List.of(), false));
        if (!cmds.isEmpty()) {
            int mask = 0;
            for (forge.item.PaperCard c : cmds) mask |= c.getRules().getColorIdentity().getColor();
            List<String> off = new java.util.ArrayList<>();
            List<forge.item.PaperCard> own = new java.util.ArrayList<>(d.getMain().toFlatList());
            if (d.has(forge.deck.DeckSection.Sideboard)) for (forge.item.PaperCard pc : d.get(forge.deck.DeckSection.Sideboard).toFlatList()) if (companions.contains(pc.getName())) own.add(pc);   // CO-7
            for (forge.item.PaperCard pc : own) {
                int ci = pc.getRules().getColorIdentity().getColor();
                if ((ci & ~mask) != 0 && !off.contains(pc.getName())) off.add(pc.getName());
            }
            if (!off.isEmpty()) out.add(issue("identity", (off.size() == 1 ? "Outside the commander's colour identity: " : off.size() + " cards outside the commander's colour identity: ")
                    + String.join(", ", off) + ".", off, false));
        }
        Map<String, Integer> copies = new LinkedHashMap<>();
        Map<String, Integer> limit = new java.util.HashMap<>();   // 0.2.4 import audit (B1): Seven Dwarves 7, Nazgul 9 (Forge's DeckLimit)
        List<forge.item.PaperCard> all = new java.util.ArrayList<>(d.getMain().toFlatList());
        all.addAll(cmds);
        for (forge.item.PaperCard pc : all) {
            if (forge.deck.DeckFormat.canHaveAnyNumberOf(pc)) continue;
            copies.merge(pc.getName(), 1, Integer::sum);
            Integer lim = forge.deck.DeckFormat.canHaveSpecificNumberInDeck(pc);
            if (lim != null) limit.put(pc.getName(), lim);
        }
        List<String> dup = new java.util.ArrayList<>(), dupText = new java.util.ArrayList<>();
        for (Map.Entry<String, Integer> e : copies.entrySet()) if (e.getValue() > limit.getOrDefault(e.getKey(), 1)) { dup.add(e.getKey()); dupText.add(e.getKey() + " (" + e.getValue() + (limit.containsKey(e.getKey()) ? ", at most " + limit.get(e.getKey()) : "") + ")"); }
        if (!dup.isEmpty()) out.add(issue("copies", "Commander allows one copy of each card (basic lands aside): " + String.join(", ", dupText) + ".", dup, false));
        List<String> banned = HouseRules.banned("commander", d);
        if (!banned.isEmpty()) out.add(issue("banned", "Banned in Commander: " + String.join(", ", banned) + (houseRules
                ? ". Allowed in this game by the Allow banned cards house rule." : ". Needs the Allow banned cards house rule to play."), banned, !houseRules));
        // anything else Forge objects to (e.g. a companion or sideboard rule) that the checks above do not name
        if (out.isEmpty() && legality != null && !legality.contains("banned list")) out.add(issue("legality", legality.replace("\n", ", "), List.of(), false));
        return out;
    }

    /**
     * 0.3.3 (CO-7: a companion whose rule the deck breaks was left out of the game without a word): kind "companion" for a card
     * under a Companion heading. A card with companion that is only in the sideboard may be there for another reason: a note.
     */
    private static void companion(JsonObject out, String fmt, forge.deck.Deck d, JsonArray lines) {
        if (!List.of("commander", "brawl", "brawl100", "oathbreaker", "constructed").contains(fmt) || d.getMain().countAll() == 0) return;
        java.util.Set<String> meant = meantCompanions(lines);
        for (CompanionCheck.Problem p : CompanionCheck.problems(d)) {
            if (!fmt.equals("commander")) p = companionIn(fmt, p, d);
            if (p == null) continue;
            if (meant.contains(p.companion())) { out.getAsJsonArray("issues").add(issue("companion", p.text() + " The game starts without it.", p.cards(), false)); continue; }
            if (!out.has("notes")) out.add("notes", new JsonArray());
            out.getAsJsonArray("notes").add("In the sideboard: " + p.text());
        }
    }

    /** CompanionCheck answers for Commander. In the other formats the game doesn't ban Lutri, and Yorion needs 60 + 20 cards where a deck has 60. Null = it fits. */
    private static CompanionCheck.Problem companionIn(String fmt, CompanionCheck.Problem p, forge.deck.Deck d) {
        String c = p.companion(), start = c + " can't be your companion: ";
        if (c.equals("Yorion, Sky Nomad") && !fmt.startsWith("brawl")) return d.getMain().countAll() + d.getCommanders().size() >= 80 ? null : new CompanionCheck.Problem(c, start + "it needs a deck of at least 80 cards.", p.cards());
        if (!c.equals("Lutri, the Spellchaser")) return p;
        java.util.Set<String> names = new java.util.HashSet<>();
        List<forge.item.PaperCard> deck = new java.util.ArrayList<>(d.getCommanders());
        deck.addAll(d.getMain().toFlatList());
        for (forge.item.PaperCard pc : deck)
            if (!pc.getRules().getType().isLand() && !names.add(pc.getName())) return new CompanionCheck.Problem(c, start + pc.getName() + " doesn't fit its rule.", List.of(c, pc.getName()));
        return null;
    }

    /** The cards under a Companion heading. */
    private static java.util.Set<String> meantCompanions(JsonArray lines) {
        java.util.Set<String> meant = new java.util.HashSet<>();
        for (JsonElement e : lines) if (e.getAsJsonObject().has("companion")) meant.add(e.getAsJsonObject().get("name").getAsString());
        return meant;
    }

    private static JsonObject issue(String kind, String text, List<String> cards, boolean blocks) {
        JsonObject o = new JsonObject();
        o.addProperty("kind", kind);
        o.addProperty("text", text);
        JsonArray a = new JsonArray();
        cards.forEach(a::add);
        o.add("cards", a);
        o.addProperty("blocks", blocks);
        return o;
    }

    /**
     * 0.3.2: POST /api/tournament/start {"decks":[specs], "rounds", "gamesPerPod", "finalTable", "format", "maxRounds",
     * "maxMinutes", "threads", "strongAi", "aiThinkSeconds", "seed", "houseRules"}. Specs as /api/run: "file.txt" or
     * "precon:Name" (random seats are not offered: a tournament is about named decks).
     */
    synchronized JsonObject startTournament(JsonObject req) {
        JsonObject out = new JsonObject();
        if (tournamentActive()) { out.addProperty("error", "a tournament is already running"); return out; }
        if (active(progress)) {
            out.addProperty("error", "a Test vs AI run is going; wait for it or cancel it first");
            return out;
        }
        Tournament.Config tc = new Tournament.Config();
        java.util.Set<String> seen = new java.util.LinkedHashSet<>();
        if (req.has("decks") && req.get("decks").isJsonArray())
            for (JsonElement e : req.getAsJsonArray("decks")) if (e.isJsonPrimitive()) seen.add(e.getAsString().trim());
        seen.removeIf(x -> x.isEmpty() || DeckTester.isRandom(x));
        tc.decks.addAll(seen);
        int n = tc.decks.size();
        if (n < Tournament.MIN_DECKS || n > Tournament.MAX_DECKS || n == 5) {
            out.addProperty("error", n == 5 ? "Pick 4 decks, or 6 or more (5 can't be split into pods of 3 or 4)."
                    : "Pick between " + Tournament.MIN_DECKS + " and " + Tournament.MAX_DECKS + " different decks (now " + n + ").");
            return out;
        }
        tc.rounds = req.has("rounds") ? Math.max(1, Math.min(8, req.get("rounds").getAsInt())) : 3;
        tc.gamesPerPod = req.has("gamesPerPod") && req.get("gamesPerPod").getAsInt() >= 3 ? 3 : 1;
        tc.finalTable = !req.has("finalTable") || req.get("finalTable").getAsBoolean();
        DeckTester.Config b = tc.base;
        b.myDecks = myDecks.getPath();
        b.results = results.getPath();
        if (req.has("format")) b.commander = !"constructed".equalsIgnoreCase(req.get("format").getAsString());
        if (req.has("maxMinutes")) b.maxSeconds = 60 * Math.max(1, req.get("maxMinutes").getAsInt());
        if (req.has("maxRounds")) b.maxRounds = req.get("maxRounds").getAsInt();
        if (req.has("seed")) b.seed = req.get("seed").getAsLong();
        if (req.has("strongAi")) b.strongAi = req.get("strongAi").getAsBoolean();
        if (req.has("aiThinkSeconds")) b.aiThinkSeconds = Math.max(0, req.get("aiThinkSeconds").getAsInt());
        b.houseRules = HouseRules.flag(req);
        tc.threads = req.has("threads") ? Math.max(1, Math.min(maxGameThreads(), req.get("threads").getAsInt())) : Math.min(2, maxGameThreads());
        String fmt = req.has("format") ? req.get("format").getAsString().toLowerCase() : "commander";
        b.seats.addAll(tc.decks);
        LiveGame.initForge();   // 0.3.3: the checks below need the cards (started in the first seconds, they were skipped)
        JsonObject refused = checkSeats(b, fmt, out, true);
        if (refused != null) return refused;
        // 0.3.3: every deck is read once, here, and the whole event plays that list: a deck renamed, deleted or edited
        // while the event runs changes nothing (each pod used to read the file again, and a missing one ended the event).
        // Precons lose the cards banned since they were printed in every seat (seat 1 of a pod used to keep them).
        for (String spec : tc.decks) {
            try {
                forge.deck.Deck d = new DeckTester(b, new DeckTester.Progress()).resolve(spec, new java.util.Random(0));
                if (b.commander && !b.houseRules) d = HouseRules.legalForRival("commander", d);
                b.inline.put(spec, d);
            } catch (RuntimeException e) {
                String why = e.getMessage() == null ? e.toString() : e.getMessage();
                out.addProperty("error", "The deck " + seatLabel(spec) + " can't be used: "
                        + (why.startsWith("No deck or precon called") ? "it was not found (renamed or deleted?)" : why) + ". Fix it or take it out, then start again.");
                return out;
            }
        }
        b.seats.clear();
        Tournament t = new Tournament(tc);
        tournament = t;
        Thread th = new Thread(t::run, "tournament");
        th.setDaemon(true);
        th.start();
        return t.state();
    }

    /**
     * 0.3.2 (Savon: "save the Test vs AI result history"): the runs already saved as results/<time>_<deck>/summary.json.
     * Without an id: the newest 60 runs of Test vs AI (runs saved before 0.3.2 have no "source" and are listed too),
     * each with its standings. With an id (a folder name, nothing else): that run's whole summary.
     */
    JsonObject testHistory(String id) {
        JsonObject out = new JsonObject();
        File root = results;
        if (id != null && !id.isBlank()) {
            File dir = new File(root, id), f = new File(dir, "summary.json");
            try {
                // 0.3.3 (E-9): a folder directly in results, whatever it is called (a renamed one, "Copy of ...", was "no such run")
                if (id.startsWith(".") || id.matches("(?s).*[/\\\\:].*") || !root.getCanonicalFile().equals(dir.getCanonicalFile().getParentFile())) throw new IOException("not a run");
                JsonObject s = com.google.gson.JsonParser.parseString(Files.readString(f.toPath())).getAsJsonObject();
                s.addProperty("id", id);
                unfinished(s, dir);
                report(s, dir);
                return s;
            } catch (Exception e) {
                out.addProperty("error", "no such run");
                return out;
            }
        }
        JsonArray runs = new JsonArray();
        File[] dirs = root.listFiles(File::isDirectory);
        if (dirs != null) {
            java.util.Arrays.sort(dirs, (a, b) -> b.getName().compareTo(a.getName()));   // folder names start with the time
            for (File d : dirs) {
                if (runs.size() >= 60) break;
                if (runningTest(d)) continue;   // 0.3.3: still being played: it joins the list when it ends
                File f = new File(d, "summary.json");
                if (!f.isFile()) continue;
                try {
                    JsonObject s = com.google.gson.JsonParser.parseString(Files.readString(f.toPath())).getAsJsonObject();
                    String src = s.has("source") ? s.get("source").getAsString() : null;
                    if (src != null && !src.equals("test") && !src.equals("tournament")) continue;   // the Real curve's and Optimize's quick games
                    JsonObject r = new JsonObject();
                    r.addProperty("id", d.getName());
                    r.addProperty("when", s.has("finishedAt") ? s.get("finishedAt").getAsString() : s.has("savedAt") ? s.get("savedAt").getAsString()
                            : java.time.Instant.ofEpochMilli(f.lastModified()).toString());
                    for (String k : List.of("games", "players", "format", "yourDeck", "yourWinRate", "houseRules", "champion", "rounds", "status",
                            "partial", "gamesPlanned", "gamesFailed", "errors", "error"))
                        if (s.has(k)) r.add(k, s.get(k));
                    unfinished(r, d);
                    report(r, d);
                    if ("tournament".equals(src)) {   // 0.3.2: an AI tournament: its standings (points) instead of seats
                        r.addProperty("kind", "tournament");
                        if (s.has("decks") && s.get("decks").isJsonPrimitive()) r.add("decks", s.get("decks"));
                        if (s.has("standings")) r.add("standings", s.get("standings"));
                    }
                    if (s.has("seats")) {
                        JsonArray seats = new JsonArray();
                        for (JsonElement e : s.getAsJsonArray("seats")) {
                            JsonObject o = e.getAsJsonObject(), t = new JsonObject();
                            for (String k : List.of("seat", "deck", "wins", "losses", "draws", "winRate", "varied")) if (o.has(k)) t.add(k, o.get(k));
                            seats.add(t);
                        }
                        r.add("seats", seats);
                    }
                    runs.add(r);
                } catch (Exception e) {
                    // a half-written or old summary: left out
                }
            }
        }
        out.add("runs", runs);
        return out;
    }

    /** 0.3.3 (E-9): the run's full report, "/results/<folder>/report.html", only when the file is there: Past runs could not open it. */
    private static void report(JsonObject run, File dir) {
        run.remove("report");
        if (!new File(dir, "report.html").isFile()) return;
        try {
            run.addProperty("report", new java.net.URI(null, null, "/results/" + dir.getName() + "/report.html", null).toASCIIString());
        } catch (java.net.URISyntaxException e) {
            // no address for it: no link
        }
    }

    /** This folder holds the games so far of the test that is running now (DeckTester.saveSoFar). */
    private boolean runningTest(File dir) {
        DeckTester.Progress p = progress;
        String now = p.savedDir;
        return now != null && active(p) && new File(now).equals(dir.getAbsoluteFile());
    }

    /** 0.3.3: a tournament or test saved as "running" is only running if it is this app's own: otherwise the app or the PC went
     *  down during it, and Past runs says "unfinished" (the file itself is not touched). */
    private void unfinished(JsonObject run, File dir) {
        if (!run.has("status") || !"running".equals(run.get("status").getAsString()) || runningTest(dir)) return;
        Tournament t = tournament;
        String now = t == null ? null : t.resultsDir;
        if (now == null || !tournamentActive() || !new File(now).equals(dir.getAbsoluteFile())) run.addProperty("status", "unfinished");
    }

    /**
     * 0.3.2: every seat that holds one of your decks has its commander (Commander formats) and no banned card (unless
     * house rules): the refusal names the seat. Precons and random seats are Forge's own lists. null = all fine.
     * Used by Test vs AI (seat 1 = "Your deck") and by tournaments (every deck is a "seat").
     */
    static JsonObject checkSeats(DeckTester.Config cfg, String fmt, JsonObject out) { return checkSeats(cfg, fmt, out, false); }

    /** event = a tournament's decks: precons are skipped everywhere, the refusal names the deck, not a seat. */
    static JsonObject checkSeats(DeckTester.Config cfg, String fmt, JsonObject out, boolean event) {
        if (LiveGame.forgeReady()) {
            for (int i = 0; i < cfg.seats.size(); i++) {
                String spec = cfg.seats.get(i).trim();
                String lower = spec.toLowerCase(java.util.Locale.ROOT);
                if (DeckTester.isRandom(spec) || ((event || i > 0) && lower.startsWith("precon:"))) continue;
                String who = event ? "The deck " + seatLabel(spec) : i == 0 ? "Your deck" : "Seat " + (i + 1) + " (" + seatLabel(spec) + ")";
                forge.deck.Deck d;
                try {
                    d = new DeckTester(cfg, new DeckTester.Progress()).resolve(spec, new java.util.Random(0));
                } catch (RuntimeException e) {
                    if (cfg.commander && e.getMessage() != null && e.getMessage().contains("no commander")) {
                        out.addProperty("error", (i == 0 && !event ? "Your deck (" + e.getMessage().replaceFirst(":.*$", "") + ")" : who)
                                + " has no commander, so a Commander test cannot run. Pick one in the Commander box under the list"
                                + " (or mark it *CMDR* in the list), then try again.");
                        out.addProperty("noCommander", true);
                        if (i > 0 && !event) out.addProperty("seat", i + 1);
                        return out;
                    }
                    continue;   // a deck problem: DeckTester reports it as before
                }
                if (cfg.commander && d != null && d.getCommanders().isEmpty()) {
                    out.addProperty("error", who + " has no commander, so a Commander test cannot run. Pick one in the Commander box"
                            + " under the list (or mark it *CMDR* in the list), then try again.");
                    out.addProperty("noCommander", true);
                    if (i > 0 && !event) out.addProperty("seat", i + 1);
                    return out;
                }
                if (!cfg.houseRules && d != null) {
                    List<String> banned = HouseRules.banned(fmt, d);
                    if (!banned.isEmpty()) {
                        out.addProperty("error", HouseRules.refusal(who, banned));
                        out.addProperty("banned", true);
                        if (i > 0 && !event) out.addProperty("seat", i + 1);
                        return out;
                    }
                }
            }
        }
        return null;
    }

    /** 0.3.2: a seat's deck in words for a message: "Firesong v6b", "the pasted list", "Science!" */
    static String seatLabel(String spec) {
        if (spec.startsWith("pasted:")) return "the pasted list";
        if (spec.startsWith("precon:")) return spec.substring(7);
        return spec.replaceFirst("(?i)\\.(txt|dck|dec)$", "");
    }

    /**
     * 0.2.4 import audit (D2): the deck's cards that Forge's AI never plays when it pilots the deck (Deck Lab tests, an AI
     * opponent with this list). Their scripts say AI:RemoveDeck:All, and Forge's standard AI drops every such spell and
     * ability from its choices (engine/forge/forge-ai AiController.java, the saList.removeIf near line 2151); a commander
     * is still cast. Strong AI
     * (Flat Monte Carlo) may still try them through its rollouts. Main deck only, sorted, each name once. 0.3.4: without the
     * ones it plays after all (SmartAi.playsAnyway: Flicker, Conjurer's Closet).
     */
    static JsonArray aiSkips(forge.deck.Deck d) {
        java.util.TreeSet<String> names = new java.util.TreeSet<>();
        if (d != null && d.has(forge.deck.DeckSection.Main))
            for (forge.item.PaperCard pc : d.getMain().toFlatList()) if (pc.getRules().getAiHints().getRemAIDecks() && !pc.getRules().getType().isBasicLand() && !playsAnyway(pc)) names.add(pc.getName());
        JsonArray a = new JsonArray();
        names.forEach(a::add);
        return a;
    }

    private static boolean playsAnyway(forge.item.PaperCard pc) {
        try { return forge.ai.SmartAi.playsAnyway(forge.game.card.CardFactory.getCard(pc, null, 0, null)); }   // number 0: with -1 (for display) it has no abilities
        catch (RuntimeException e) { return false; }   // only a note
    }

    static DeckImport.Result parsePasted(JsonObject req, boolean commander) {
        List<String> chosen = new java.util.ArrayList<>();
        if (req.has("commanders")) for (JsonElement e : req.getAsJsonArray("commanders")) chosen.add(e.getAsString());
        String name = req.has("name") && !req.get("name").getAsString().isBlank() ? req.get("name").getAsString().trim() : "My deck";
        return DeckImport.parse(name, req.get("text").getAsString(), commander, chosen);
    }

    synchronized JsonObject run(JsonObject req) {
        JsonObject out = new JsonObject();
        if (active(progress)) {   // 0.3.3: "starting" too: a second start replaced the first run, whose results then never showed
            out.addProperty("error", "cancelling".equals(progress.status) ? "the last test is still stopping; try again in a moment"
                    : "a test is already running");
            return out;
        }
        if (tournamentActive()) {   // 0.3.2: one AI event at a time (they share the CPU and Forge)
            out.addProperty("error", "a tournament is running (Deck Lab > Simulate a tournament); wait for it or cancel it first");
            return out;
        }
        DeckTester.Config cfg = new DeckTester.Config();
        cfg.myDecks = myDecks.getPath();
        cfg.results = results.getPath();
        if (req.has("format")) cfg.commander = !"constructed".equalsIgnoreCase(req.get("format").getAsString());
        // a seat is a spec string ("precon:X", "random", "random:UG", "file.txt") or a pasted list {"name","text","commanders"}
        List<JsonElement> seats = new java.util.ArrayList<>();
        seats.add(req.get("deck"));
        req.getAsJsonArray("opponents").forEach(seats::add);
        for (JsonElement e : seats) {
            if (e.isJsonPrimitive()) {
                cfg.seats.add(e.getAsString());
                continue;
            }
            DeckImport.Result r = parsePasted(e.getAsJsonObject(), cfg.commander);
            if (!r.ok()) {
                out.addProperty("error", r.name() + ": " + String.join("; ", r.problems()));
                return out;
            }
            String key = "pasted:" + (cfg.inline.size() + 1);
            cfg.inline.put(key, r.deck());
            cfg.seats.add(key);
        }
        if (req.has("games")) cfg.games = Math.max(1, Math.min(Platform.ANDROID ? Platform.ANDROID_MAX_GAMES : 10000, req.get("games").getAsInt()));   // R21 android: phone cap
        if (req.has("maxMinutes")) cfg.maxSeconds = 60 * Math.max(1, req.get("maxMinutes").getAsInt());
        if (req.has("maxRounds")) cfg.maxRounds = req.get("maxRounds").getAsInt();
        if (req.has("seed")) cfg.seed = req.get("seed").getAsLong();
        if (req.has("threads")) cfg.threads = Math.max(1, Math.min(maxGameThreads(), req.get("threads").getAsInt()));
        if (req.has("earlyEnd")) cfg.earlyEnd = req.get("earlyEnd").getAsBoolean();
        if (req.has("concede")) cfg.concede = req.get("concede").getAsBoolean();
        if (req.has("aiThinkSeconds")) cfg.aiThinkSeconds = Math.max(0, req.get("aiThinkSeconds").getAsInt());
        if (req.has("strongAi")) cfg.strongAi = req.get("strongAi").getAsBoolean();
        if (req.has("quiet")) cfg.quiet = req.get("quiet").getAsBoolean();
        // 2026-12-17 house rules: the tested deck (seat 1) may hold cards from the format's banned list only with
        // "houseRules":true (the run is then tagged and kept out of the deck's measured games); rivals are unchanged
        cfg.houseRules = HouseRules.flag(req);
        String fmt = req.has("format") ? req.get("format").getAsString().toLowerCase() : "commander";
        // 2026-12-18 owner: a Commander-format test never runs your deck without its commander: say so at once (a deck
        // file with none used to fail only inside the test thread; a precon / .dck file without one was played as is).
        // 0.3.2 (AI vs AI with your decks): every seat that holds one of your decks is checked, not only seat 1, and the
        // message names the seat. Precons and random seats are Forge's own lists: not checked.
        JsonObject refused = checkSeats(cfg, fmt, out);
        if (refused != null) return refused;
        DeckTester.Progress p = new DeckTester.Progress();
        p.status = "starting";
        p.total = cfg.games;
        // R18 lab: the screen that started the run, so the Deck Lab can say whose results these are
        if (req.has("source") && req.get("source").isJsonPrimitive()) {
            String src = req.get("source").getAsString();
            if (src.matches("[a-z]{1,16}")) { p.source = src; cfg.source = src; }
        }
        progress = p;
        Thread t = new Thread(() -> {
            try {
                new DeckTester(cfg, p).run();
                if (p.cancelled) p.status = "cancelled";
            } catch (Throwable e) {
                if (p.cancelled) {
                    p.status = "cancelled";
                } else {
                    p.error = e.getCause() != null ? e.getCause().getMessage() : e.getMessage();
                    p.status = "failed";
                }
            }
        }, "deck-tester");
        t.setDaemon(true);
        t.start();
        out.addProperty("started", true);
        return out;
    }

    /**
     * POST /api/run/cancel (QA #26): stop the running test. Games not started are skipped and running ones are
     * interrupted; status goes "cancelling" and then "cancelled". Since QA R2-17 the games that finished still get a
     * report: "cancelled" then carries "summary" (with "partial":true, "gamesPlanned"), "report" and "folder" like
     * "done" (no summary if no game had finished). {"ok":true,"cancelled":bool}.
     */
    /**
     * R15 stalls: games a test runs at the same time, at most: two cores stay free for the page, the table and Windows
     * (cores - 2, at least 1, at most 16). More threads than cores never made a test faster (DeckTester.Config.threads),
     * and every parallel game holds its own game state in memory: 16 games on a 4-core PC with the app's 1.5 GB
     * heap came close to the out-of-memory exit (1.3 GB live on a 2 GB heap, measured).
     */
    static int maxGameThreads() {
        if (Platform.ANDROID || Memory.smallHeap()) return 1;   // R21 android: one game at a time on a phone (heap, docs/ANDROID-PLAN.md 3.8); R21 memory: any small heap
        return Math.max(1, Math.min(16, Runtime.getRuntime().availableProcessors() - 2));
    }

    synchronized JsonObject cancel() {
        DeckTester.Progress p = progress;
        JsonObject out = new JsonObject();
        out.addProperty("ok", true);
        String now = p.status;   // read once, see tournamentActive: a Cancel right at the start counted for nothing
        boolean active = "running".equals(now) || "starting".equals(now);
        out.addProperty("cancelled", active);
        if (!active) return out;
        p.status = "cancelling";
        p.cancel();   // queued games never start; the ones being played are interrupted
        return out;
    }

    JsonObject status() {
        DeckTester.Progress p = progress;
        JsonObject o = new JsonObject();
        o.addProperty("ready", LiveGame.forgeReady());
        // which install this server belongs to: Proliferate.exe only reuses a running server from its own folder
        o.addProperty("appRoot", System.getProperty("proliferate.root", ""));
        o.addProperty("appVersion", Release.current());
        o.addProperty("status", p.status);
        o.addProperty("done", p.done);
        o.addProperty("total", p.total);
        o.addProperty("seconds", p.startedMs == 0 ? 0 : (System.currentTimeMillis() - p.startedMs) / 1000);
        // QA R2-17: exact milliseconds too (the Lab shows a steady clock from them)
        o.addProperty("ms", p.startedMs == 0 ? 0 : System.currentTimeMillis() - p.startedMs);
        o.addProperty("startedMs", p.startedMs);
        if (p.error != null) o.addProperty("error", p.error);
        if (p.source != null) o.addProperty("source", p.source);   // R18 lab
        if (p.summary != null) {
            o.add("summary", p.summary);
            o.addProperty("report", "/results/" + new File(p.resultsDir).getName() + "/report.html");
            o.addProperty("folder", p.resultsDir);
        }
        return o;
    }

    private static JsonObject body(HttpCall ex) throws IOException {
        return JsonParser.parseString(new String(IoCompat.readAll(ex.getRequestBody()), StandardCharsets.UTF_8)).getAsJsonObject();   // R21 android: IoCompat (Android 8-12)
    }

    private static void json(HttpCall ex, JsonObject o) throws IOException {
        send(ex, 200, "application/json", DeckTester.GSON.toJson(o).getBytes(StandardCharsets.UTF_8));
    }

    private static void send(HttpCall ex, int code, String type, byte[] body) throws IOException {
        ex.getResponseHeaders().set("Content-Type", type);
        ex.sendResponseHeaders(code, body.length);
        ex.getResponseBody().write(body);
        ex.close();
    }
}
