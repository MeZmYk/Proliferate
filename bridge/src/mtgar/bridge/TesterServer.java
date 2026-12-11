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
import com.sun.net.httpserver.HttpExchange;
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
    /** The desktop app's routes (/app, /pic, /api/game/..., see AppServer); null = deck tester only. */
    private AppServer app;

    TesterServer(File myDecks, File results, File page) {
        this.myDecks = myDecks;
        this.results = results;
        this.page = page;
    }

    public static void main(String[] args) throws Exception {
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
        CardSync.applyPending(java.nio.file.Path.of("").toAbsolutePath(), System.out::println);   // a staged card update goes in before Forge opens the zips
        boolean appMode = t.app != null;
        Thread loader = new Thread(() -> {   // load cards while the page opens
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
            }
        }, "forge-loader");
        loader.start();
        t.start(port);
        t.startIdleExit(Integer.parseInt(opt.getOrDefault("idle-exit-seconds", "0")));
        t.quiet = Boolean.parseBoolean(opt.getOrDefault("quiet", "false"));   // --quiet true: automated tests, no sound in the page
        if (appMode) AppUpdate.startBackground(port);   // automatic card + app update checks (background, after a pause)
        String url = "http://localhost:" + port + "/tester";
        System.out.println("Deck tester: " + url + "   (your decks: " + t.myDecks + ")");
        if (t.app != null) System.out.println("Proliferate app: http://127.0.0.1:" + port + "/app/");
        if (Boolean.parseBoolean(opt.getOrDefault("open-window", "false"))) LiveGame.openUrl(url);
    }

    /** Add the desktop app's routes (bridge/web/app/, games over WebSocket); see AppServer and docs/APP-API.md. */
    void enableApp(int wsPort) {
        app = new AppServer(myDecks, page.getAbsoluteFile().getParentFile().toPath(), wsPort);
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
        server.createContext("/", ex -> {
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

    private void serve(HttpExchange ex) {
        try {
            handle(ex);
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
                if (idle < seconds) continue;
                boolean testing = progress.status.equals("running") || progress.status.equals("starting");
                boolean playing = false;
                try {
                    playing = app != null && app.status().get("running").getAsBoolean();
                } catch (RuntimeException e) {
                    // can't tell: count it as playing (the longer limit applies)
                    playing = true;
                }
                if (testing || (playing && idle < 6L * seconds)) continue;
                System.out.println("No app window for " + idle + " s" + (playing ? " (a game was left waiting)" : "")
                        + ": the server is exiting.");
                System.exit(0);
            }
        }, "idle-exit");
        watch.setDaemon(true);
        watch.start();
    }

    private void handle(HttpExchange ex) throws Exception {
        String path = ex.getRequestURI().getPath();
        if (!sameComputer(ex)) {   // R10 security (docs/MULTIPLAYER.md): only pages of this server on this computer
            send(ex, 403, "text/plain", "forbidden".getBytes());
            return;
        }
        if (!capBody(ex)) return;   // R15 release (D20)
        if (path.startsWith("/api/")) lastPageCall = System.currentTimeMillis();
        if (app != null && app.handle(ex)) return;
        if (path.equals("/") || path.equals("/tester")) {
            send(ex, 200, "text/html; charset=utf-8", Files.readAllBytes(page.toPath()));
        } else if (path.equals("/api/decks")) {
            json(ex, decks());
        } else if (path.equals("/api/status")) {
            JsonObject st = status();
            if (quiet) st.addProperty("quiet", true);   // --quiet: test servers; the page plays no sound at all
            json(ex, st);
        } else if (path.equals("/api/check") && ex.getRequestMethod().equals("POST")) {
            json(ex, check(body(ex)));
        } else if (path.equals("/api/deckfile")) {
            String q = ex.getRequestURI().getQuery();
            json(ex, deckFile(q == null ? "" : java.net.URLDecoder.decode(q.replaceFirst("^name=", ""), StandardCharsets.UTF_8)));
        } else if (path.equals("/api/run") && ex.getRequestMethod().equals("POST")) {
            json(ex, run(body(ex)));
        } else if (path.equals("/api/run/cancel") && ex.getRequestMethod().equals("POST")) {
            json(ex, cancel());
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
    static boolean sameComputer(HttpExchange ex) {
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
    static boolean capBody(HttpExchange ex) throws IOException {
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
                out.addProperty("text", DeckImport.toText(forge.deck.io.DeckSerializer.fromFile(pf)));
                out.addProperty("name", pf.getName().replaceFirst("\\.dck$", ""));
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
        if (name.toLowerCase().endsWith(".dck")) {
            DeckImport.Result r = DeckImport.read(f, true);
            out.addProperty("text", r.parsed() == null ? "" : DeckImport.toText(r.parsed()));
        } else {
            out.addProperty("text", Files.readString(f.toPath(), StandardCharsets.UTF_8));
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
        // R10 formats: Brawl (60 / 100) and Oathbreaker use their own Forge checks and commander choices (Formats)
        String fmt = req.has("format") ? req.get("format").getAsString().toLowerCase() : "commander";
        if (fmt.equals("brawl") || fmt.equals("brawl100") || fmt.equals("oathbreaker")) {
            String problem = d.getMain().countAll() > 0 ? Formats.legality(fmt, d) : null;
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

    static DeckImport.Result parsePasted(JsonObject req, boolean commander) {
        List<String> chosen = new java.util.ArrayList<>();
        if (req.has("commanders")) for (JsonElement e : req.getAsJsonArray("commanders")) chosen.add(e.getAsString());
        String name = req.has("name") && !req.get("name").getAsString().isBlank() ? req.get("name").getAsString().trim() : "My deck";
        return DeckImport.parse(name, req.get("text").getAsString(), commander, chosen);
    }

    synchronized JsonObject run(JsonObject req) {
        JsonObject out = new JsonObject();
        if ("running".equals(progress.status) || "cancelling".equals(progress.status)) {
            out.addProperty("error", "cancelling".equals(progress.status) ? "the last test is still stopping; try again in a moment"
                    : "a test is already running");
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
        if (req.has("games")) cfg.games = Math.max(1, Math.min(10000, req.get("games").getAsInt()));
        if (req.has("maxMinutes")) cfg.maxSeconds = 60 * Math.max(1, req.get("maxMinutes").getAsInt());
        if (req.has("maxRounds")) cfg.maxRounds = req.get("maxRounds").getAsInt();
        if (req.has("seed")) cfg.seed = req.get("seed").getAsLong();
        if (req.has("threads")) cfg.threads = Math.max(1, Math.min(maxGameThreads(), req.get("threads").getAsInt()));
        if (req.has("earlyEnd")) cfg.earlyEnd = req.get("earlyEnd").getAsBoolean();
        if (req.has("concede")) cfg.concede = req.get("concede").getAsBoolean();
        if (req.has("aiThinkSeconds")) cfg.aiThinkSeconds = Math.max(0, req.get("aiThinkSeconds").getAsInt());
        if (req.has("strongAi")) cfg.strongAi = req.get("strongAi").getAsBoolean();
        if (req.has("quiet")) cfg.quiet = req.get("quiet").getAsBoolean();
        DeckTester.Progress p = new DeckTester.Progress();
        p.status = "starting";
        p.total = cfg.games;
        // R18 lab: the screen that started the run, so the Deck Lab can say whose results these are
        if (req.has("source") && req.get("source").isJsonPrimitive()) {
            String src = req.get("source").getAsString();
            if (src.matches("[a-z]{1,16}")) p.source = src;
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
        return Math.max(1, Math.min(16, Runtime.getRuntime().availableProcessors() - 2));
    }

    synchronized JsonObject cancel() {
        DeckTester.Progress p = progress;
        JsonObject out = new JsonObject();
        out.addProperty("ok", true);
        boolean active = "running".equals(p.status) || "starting".equals(p.status);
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

    private static JsonObject body(HttpExchange ex) throws IOException {
        return JsonParser.parseString(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private static void json(HttpExchange ex, JsonObject o) throws IOException {
        send(ex, 200, "application/json", DeckTester.GSON.toJson(o).getBytes(StandardCharsets.UTF_8));
    }

    private static void send(HttpExchange ex, int code, String type, byte[] body) throws IOException {
        ex.getResponseHeaders().set("Content-Type", type);
        ex.sendResponseHeaders(code, body.length);
        ex.getResponseBody().write(body);
        ex.close();
    }
}
