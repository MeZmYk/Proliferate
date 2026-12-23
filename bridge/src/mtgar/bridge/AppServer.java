// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.File;
import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import forge.deck.Deck;
import forge.deck.io.DeckSerializer;
import forge.game.Game;
import forge.game.GameType;

/**
 * The desktop app's routes, added to the deck tester's web server (TesterServer, 127.0.0.1:7778) by
 * "java bridge/Launcher.java app". See docs/APP-PLAN.md and docs/APP-API.md.
 *   GET  /app/...            the single-page app (bridge/web/app/), read per request (edit + refresh)
 *   GET  /pic?set=&name=&art=   a card image from the Forge / NeoForge caches (404 = not downloaded); &token=key for tokens
 *   POST /api/deck/save      {"name","text","overwrite"} -> my-decks/<name>.txt
 *   POST /api/deck/rename    {"from","to"} (never overwrites)   POST /api/deck/delete {"file"} (moves it to my-decks/.trash)
 *   POST /api/deck/restore   {"trashed"} (back from .trash)
 *   GET  /api/card?name=     CardLookup's answer (Oracle text, types, cost, did-you-mean)
 *   POST /api/game/start     one live game: you (WebSocket seat 1, ws://127.0.0.1:7779/) against Forge's AI
 *   GET  /api/game/status    {running, status, players, startedAt, ...}
 *   POST /api/game/stop      concede, end the game, close the WebSocket port
 *   GET  /api/prefs          Round 9: the app's saved settings (its localStorage keys) mirrored on disk:
 *                            {"ok":true,"exists":bool,"keys":{"app.audio":"...",...},"savedAt":ms}
 *   POST /api/prefs          {"set":{"key":"raw value",...},"remove":["key",...]} merged into prefs.json (see Prefs)
 *   POST /api/app/quit       stop the game and end this server process (the app's Quit; nothing else can stop it
 *                            short of closing its console window)
 * One game at a time; a new start ends the old game first.
 */
public final class AppServer {

    /**
     * 0.3.3 (GitHub issue #1, MaloSoreau: "port 7779 is busy" when a game starts within ~60 s of the last one, on Linux):
     * the game port check bound with SO_REUSEADDR off, so the last game's connections waiting in TIME_WAIT (~60 s on Linux
     * and macOS) made a free port look busy for a minute, and the game gave up after 10 s. The check binds as the game
     * server does: address reuse on, except on Windows (there it would let another program share the port).
     */
    static final boolean REUSE_ADDRESS = !System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).startsWith("windows");

    /** Can the game WebSocket server bind host:port right now (with the same address-reuse setting)? */
    static boolean listenPortFree(String host, int port) {
        try (java.net.ServerSocket probe = new java.net.ServerSocket()) {
            probe.setReuseAddress(REUSE_ADDRESS);
            probe.bind(new java.net.InetSocketAddress(host, port));
            return true;
        } catch (IOException e) {
            return false;
        }
    }
    /** 2026-12-18: started by the Proliferate launcher (--restartable true), which restarts the server on RESTART_EXIT. */
    static volatile boolean restartable;

    /** 0.3.3: stops a running Test vs AI or tournament and saves its finished games (TesterServer.stopTestForExit); every
     *  way the app ends itself (Restart now, Restart to update, Quit) calls it first. */
    volatile Runnable stopTests = () -> { };

    private void endTests() {
        try { stopTests.run(); } catch (Throwable e) { System.err.println("stopping the test: " + e); }
    }

    static final String WS_HOST = "127.0.0.1";
    static final int DEFAULT_WS_PORT = 7779;

    private final File myDecks;
    private final Path appDir, windowPage;
    private final List<Path> picDirs = new ArrayList<>(), tokenDirs = new ArrayList<>();
    private final int wsPort;
    private volatile GameSession game;   // the current (or last) game; changed only under the lock
    /** Round 9: where the app's settings are mirrored (TesterServer --prefs; default prefs.json next to my-decks). */
    volatile Prefs prefs;
    /** R10 value pack: brackets, win-loss records (records.json next to prefs.json), AI styles (ValuePack). */
    final ValuePack value;

    AppServer(File myDecks, Path webDir) {
        this(myDecks, webDir, DEFAULT_WS_PORT);
    }

    /** wsPort = the game WebSocket's port (TesterServer --ws-port, default 7779). */
    AppServer(File myDecks, Path webDir, int wsPort) {
        this.myDecks = myDecks;
        this.wsPort = wsPort;
        File parent = myDecks.getAbsoluteFile().getParentFile();
        this.prefs = new Prefs((parent == null ? myDecks.getAbsoluteFile() : parent).toPath().resolve("prefs.json"));
        this.value = new ValuePack(myDecks, webDir.resolve("app").toAbsolutePath().normalize());   // R10 value pack
        this.appDir = webDir.resolve("app").toAbsolutePath().normalize();
        this.windowPage = webDir.resolve("window.html").toAbsolutePath().normalize();
        String pics = System.getenv("LOCALAPPDATA") + "/Forge/Cache/pics/cards;"
                + System.getProperty("user.home") + "/Desktop/NeoForge/datos/cache/pics/cards";
        for (String d : pics.split(";")) {
            if (d.isBlank() || d.startsWith("null")) continue;
            Path dir = Path.of(d).toAbsolutePath().normalize();
            if (Files.isDirectory(dir)) picDirs.add(dir);
            Path tokens = dir.getParent() == null ? null : dir.getParent().resolve("tokens");
            if (tokens != null && Files.isDirectory(tokens)) tokenDirs.add(tokens);
        }
    }

    /** Handles the request if it is one of the app's routes; false = not ours (TesterServer goes on). */
    boolean handle(HttpCall ex) throws Exception {
        String path = ex.getRequestURI().getPath();
        String method = ex.getRequestMethod();
        if (path.equals("/app")) {   // relative links in the page need the trailing slash
            ex.getResponseHeaders().set("Location", "/app/");
            send(ex, 302, "text/plain", new byte[0], null);
        } else if (path.startsWith("/app/")) {
            serveApp(ex, path.substring("/app/".length()));
        } else if (path.equals("/pic")) {
            servePic(ex);
        } else if (path.equals("/api/game/log")) {   // 2026-12-17: the whole game as a text file (gameLogText)
            serveGameLog(ex);
        } else if (path.equals("/api/prefs")) {   // Round 9: settings mirror (common/prefsync.js)
            JsonObject out;
            byte[] body = null;
            if (method.equals("POST")) {   // 0.3.3: read first: a page closed in the middle of a save is not a failed save
                try {
                    body = IoCompat.readUpTo(ex.getRequestBody(), Prefs.MAX_BODY + 1);   // R21 android: IoCompat (Android 8-12)
                } catch (IOException e) {
                    json(ex, error(e.getMessage() == null ? e.toString() : e.getMessage()));
                    return true;
                }
            }
            try {
                Prefs p = prefs;
                if (p == null) out = error("the settings mirror is off (a --quiet test server without --prefs)");
                else out = body != null ? p.update(body) : p.get();
                if (body != null) Notices.clear(Notices.SETTINGS);
            } catch (Exception e) {
                out = error(e.getMessage() == null ? e.toString() : e.getMessage());
                Prefs p = prefs;
                if (p != null && e instanceof IOException) Notices.notSaved(Notices.SETTINGS, "Your settings were", p.file, e);   // 0.3.3: nobody was told
            }
            json(ex, out);
        } else if (path.equals("/api/app/restart") && method.equals("POST")) {
            // 2026-12-18 (owner): "Restart now" after a card update. The launcher (ProliferateMain) starts the server
            // again when it ends with RESTART_EXIT; staged card updates go in as it starts (CardSync.applyPending).
            if (!restartable) {
                json(ex, error("Close Proliferate and start it again to finish (this copy was not started by the Proliferate launcher)."));
                return true;
            }
            JsonObject out = new JsonObject();
            out.addProperty("ok", true);
            out.addProperty("restarting", true);
            json(ex, out);
            Thread q = new Thread(() -> {
                try {
                    OnlineHost o = online;
                    if (o != null) {
                        try { o.stopHosting("The host restarted Proliferate."); } catch (RuntimeException e) { System.err.println("restart: " + e); }
                    }
                    stop("Proliferate is restarting.");
                } finally {
                    endTests();
                    System.out.println("App server: restart requested, exiting with " + ProliferateMain.RESTART_EXIT + ".");
                    Platform.exit(ProliferateMain.RESTART_EXIT);
                }
            }, "app-restart");
            q.start();
        } else if (path.equals("/api/app/quit") && method.equals("POST")) {
            JsonObject out = new JsonObject();
            out.addProperty("ok", true);
            out.addProperty("quitting", true);
            json(ex, out);
            Thread q = new Thread(() -> {
                try {
                    // R22 p2p: close an open room first (friends are told, the friends' port, Wi-Fi discovery and a router
                    // forward end). On Android Quit only closes the window and the process lives on, so it must not stay open.
                    OnlineHost o = online;
                    if (o != null) {
                        try { o.stopHosting("The host closed Proliferate."); } catch (RuntimeException e) { System.err.println("quit: " + e); }
                    }
                    stop("The app was closed.");
                } finally {
                    endTests();
                    System.out.println("App server: quit requested, exiting.");
                    Platform.exit(0);   // R21 android: System.exit on the desktop; the phone closes its window instead
                }
            }, "app-quit");
            q.start();
        } else if (Platform.ANDROID && !method.equals("GET") && (path.startsWith("/api/update/") || path.startsWith("/api/cards/"))) {
            // R21 android: no self-update or card download on the phone (a new APK brings both; plan A13, 3.5)
            json(ex, error("On the phone, updates come with a new version of the app."));
        } else if (path.startsWith("/api/update/")) {   // automatic updates: AppUpdate (docs/APP-API.md "Automatic updates")
            JsonObject out = AppUpdate.api(ex, path, method, () -> { try { stop("Proliferate is restarting to update."); } finally { endTests(); } });
            if (out == null) return false;
            json(ex, out);
        } else if (path.startsWith("/api/online/") && !Release.onlineEnabled()) {
            // 2026-12-17 public build (release.properties online=off): no online play at all. 404 + "disabled", and no
            // OnlineHost is ever made, so no friends' port, relay link, Wi-Fi discovery or router forward can start.
            JsonObject out = onlineDisabled();
            send(ex, 404, "application/json; charset=utf-8", DeckTester.GSON.toJson(out).getBytes(StandardCharsets.UTF_8), "no-store");
        } else if (path.startsWith("/api/online/")) {   // R10 play with friends: OnlineHost (docs/MULTIPLAYER.md)
            JsonObject out;
            try {
                out = online().api(ex, path, method);
            } catch (Exception e) {
                out = error(e.getMessage() == null ? e.toString() : e.getMessage());
            }
            if (out == null) return false;
            json(ex, out);
        } else if (path.startsWith("/api/cards/")) {   // card updates: CardSync (docs/APP-API.md "Card updates")
            JsonObject out = CardSync.api(ex, path, method);
            if (out == null) return false;
            json(ex, out);
        } else if (path.equals("/api/bracket") || path.startsWith("/api/bracket/") || path.equals("/api/records")
                || path.startsWith("/api/records/") || path.startsWith("/api/ai/")
                || path.equals("/api/formats")
                || path.equals("/api/curve") || path.startsWith("/api/curve/")) {   // R10 value pack: ValuePack; R10 formats: /api/formats; R10 real curve: /api/curve
            JsonObject out;
            try {
                out = value.api(ex, path, method);
            } catch (Exception e) {
                out = error(e.getMessage() == null ? e.toString() : e.getMessage());
            }
            if (out == null) return false;
            json(ex, out);
        } else if (path.startsWith("/api/deck/") || path.startsWith("/api/game/") || path.equals("/api/card")
                || path.startsWith("/api/practice/")) {   // R10 goldfish: /api/practice/cards (sandbox card names)
            JsonObject out;
            try {
                out = api(ex, path, method);
            } catch (Exception e) {
                out = error(Notices.words(e, myDecks));   // 0.3.3: a refused save was only a file path
            }
            if (out == null) return false;
            json(ex, out);
        } else {
            return false;
        }
        return true;
    }

    /** The JSON routes; null = not one of them. */
    private JsonObject api(HttpCall ex, String path, String method) throws Exception {
        if (path.equals("/api/deck/save") && method.equals("POST")) {
            return saveDeck(body(ex));
        } else if (path.equals("/api/deck/open-folder") && method.equals("POST")) {
            return openDeckFolder();
        } else if (path.equals("/api/deck/rename") && method.equals("POST")) {
            return renameDeck(body(ex));
        } else if (path.equals("/api/deck/compare") && method.equals("POST")) {   // fb-0045: see DeckUpdate
            return DeckUpdate.compare(myDecks, body(ex));
        } else if (path.equals("/api/deck/update") && method.equals("POST")) {
            return updateDeck(body(ex));
        } else if (path.equals("/api/deck/delete") && method.equals("POST")) {
            return deleteDeck(body(ex));
        } else if (path.equals("/api/deck/restore") && method.equals("POST")) {
            return restoreDeck(body(ex));
        } else if (path.equals("/api/card")) {
            return card(query(ex, "name"));
        } else if (path.equals("/api/game/start") && method.equals("POST")) {
            return start(body(ex));
        } else if (path.equals("/api/game/status")) {
            return status();
        } else if (path.equals("/api/game/stop") && method.equals("POST")) {
            return stop("The game was ended from the app.");
        } else if (path.equals("/api/practice/cards")) {   // R10 goldfish: card name autocomplete for the sandbox's Add card
            String lim = query(ex, "limit");
            return SandboxSupport.names(query(ex, "q"), lim == null || !lim.matches("[0-9]{1,3}") ? 12 : Integer.parseInt(lim));
        }
        return null;
    }

    // ------------------------------------------------------------------ static files and pictures

    private static final Map<String, String> TYPES = Map.ofEntries(
            Map.entry("html", "text/html; charset=utf-8"), Map.entry("js", "text/javascript; charset=utf-8"),
            Map.entry("mjs", "text/javascript; charset=utf-8"), Map.entry("css", "text/css; charset=utf-8"),
            Map.entry("svg", "image/svg+xml"), Map.entry("png", "image/png"), Map.entry("jpg", "image/jpeg"),
            Map.entry("jpeg", "image/jpeg"), Map.entry("webp", "image/webp"), Map.entry("gif", "image/gif"),
            Map.entry("ico", "image/x-icon"), Map.entry("json", "application/json; charset=utf-8"),
            Map.entry("woff2", "font/woff2"), Map.entry("woff", "font/woff"), Map.entry("ttf", "font/ttf"),
            Map.entry("txt", "text/plain; charset=utf-8"), Map.entry("map", "application/json; charset=utf-8"),
            Map.entry("mp3", "audio/mpeg"), Map.entry("ogg", "audio/ogg"), Map.entry("wav", "audio/wav"));

    static String type(String fileName) {
        String ext = fileName.substring(fileName.lastIndexOf('.') + 1).toLowerCase();
        return TYPES.getOrDefault(ext, "application/octet-stream");
    }

    /** bridge/web/app/<rel> (index.html for a folder); nothing outside that folder. */
    private void serveApp(HttpCall ex, String rel) throws IOException {
        if (rel.contains("..") || rel.contains("\\") || rel.contains(":") || rel.contains("\0")) {
            send(ex, 400, "text/plain", "bad path".getBytes(), null);
            return;
        }
        if (!Release.onlineEnabled() && (rel.equals("join.html") || rel.startsWith("join.html?"))) {
            // 2026-12-17 public build: the friends' join page (invite links) shows "Coming soon" instead of a Join form
            send(ex, 200, "text/html; charset=utf-8", COMING_SOON_PAGE.getBytes(StandardCharsets.UTF_8), "no-store");
            return;
        }
        Path f = appDir.resolve(rel.isEmpty() ? "index.html" : rel).normalize();
        if (Files.isDirectory(f)) f = f.resolve("index.html");
        if (!f.startsWith(appDir) || !Files.isRegularFile(f)) {
            send(ex, 404, "text/plain", "not found".getBytes(), null);
            return;
        }
        // R6 audio: the app's own sounds and music (assets/sfx, assets/music; made by tools/audio) may be cached
        String t = type(f.getFileName().toString());
        boolean audio = t.startsWith("audio/") && (rel.startsWith("assets/sfx/") || rel.startsWith("assets/music/"));
        send(ex, 200, t, Files.readAllBytes(f), audio ? "max-age=3600" : "no-store");
    }

    /** 2026-12-17: join.html in the public build (online=off): the same words as the app's Play with friends screen. */
    static final String COMING_SOON_PAGE = """
            <!doctype html>
            <html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
            <title>Play with friends · Proliferate</title>
            <link rel="icon" href="/app/assets/logo.svg"><link rel="stylesheet" href="/app/app.css"><link rel="stylesheet" href="/app/online.css">
            </head><body class="join-page"><main class="view" style="max-width:640px;margin:40px auto;padding:0 16px">
            <section class="panel coming-soon" aria-labelledby="cs-h">
            <div class="eyebrow">Play with friends</div><h1 id="cs-h">Coming soon</h1>
            <p>Online play is being tested and will come in a free update.</p>
            <ul class="cs-list"><li>Host a table and share a room code</li><li>Friends join from their own PC or phone with their own decks</li><li>Empty seats are filled by the AI</li></ul>
            <p class="small dim">Until then you can play against Forge's AI: open Proliferate and pick Play.</p>
            </section></main></body></html>
            """;

    /**
     * A card image already downloaded by Forge or NeoForge: <dir>/<SET>/<Name><art>.fullborder.jpg (or <Name>,
     * <Name>1), then the same names in the token folders. token=<Forge image key> ("t:name|SET|num", as in the state's
     * "imageKey") finds token pictures the way Forge names them. 404 when there is none (the client uses Scryfall).
     */
    private void servePic(HttpCall ex) throws IOException {
        String set = query(ex, "set").replaceAll("[^A-Za-z0-9_]", "");
        String name = query(ex, "name").replaceAll("[\\\\/:*?\"<>|]", "").replace("..", "");
        String art = query(ex, "art").replaceAll("[^0-9]", "");
        String token = query(ex, "token");
        // R14 final: a picture that is not on disk is remembered for 60 s (each miss costs up to 30 file checks; a board
        // of ~500 unknown printings asked for them all at once)
        String missKey = set + "|" + name + "|" + art + "|" + token;
        Long missed = PIC_MISSES.get(missKey);
        if (missed != null && System.currentTimeMillis() - missed < 60_000) {
            send(ex, 204, "image/jpeg", new byte[0], "max-age=60");
            return;
        }
        Path file = null;
        if (!name.isEmpty()) {
            List<String> names = List.of(name + art, name, name + "1");
            List<Path> dirs = new ArrayList<>(picDirs);
            dirs.addAll(tokenDirs);
            outer:
            for (Path dir : dirs) {
                for (String n : names) {
                    for (String ext : List.of(".fullborder.jpg", ".full.jpg", ".jpg")) {
                        Path f = (set.isEmpty() ? dir : dir.resolve(set)).resolve(n + ext).normalize();
                        if (f.startsWith(dir) && Files.isRegularFile(f)) { file = f; break outer; }
                    }
                    if (set.isEmpty()) break;   // without a set only the plain name in the folder itself
                }
            }
        }
        if (file == null && !token.isEmpty()) file = tokenPic(token);
        if (file == null) {
            // #36: 204 No Content (not 404) = no local image, so the browser console stays quiet; the client then
            // tries Scryfall. Short cache so a picture Forge downloads later is found.
            PIC_MISSES.put(missKey, System.currentTimeMillis());
            send(ex, 204, "image/jpeg", new byte[0], "max-age=60");
            return;
        }
        send(ex, 200, "image/jpeg", Files.readAllBytes(file), "max-age=86400");
    }

    /**
     * 2026-12-17 (owner: "a non-intrusive way to download a log ... load it up into an AI or watch a play-by-play"):
     * GET /api/game/log = the current or just-finished game as one plain-text file: who played which deck, how and when
     * each player went out, the spells each player cast, the deck lists (deckLists) and the engine's whole play-by-play (the
     * table's own log keeps only its last 900 lines). Only on this computer (sameComputer, like every route).
     * fb-0069: ?times=1 (the Save log button) puts the clock time in front of every line of the play-by-play. Without it the
     * file is as before: the table reads that one back into its own log (gamelog.js).
     */
    private void serveGameLog(HttpCall ex) throws IOException {
        GameSession s = game;
        Game g = s == null || s.human == null ? null : s.human.game;
        if (g == null) {
            send(ex, 404, "text/plain; charset=utf-8", "There is no game to save yet.".getBytes(StandardCharsets.UTF_8), "no-store");
            return;
        }
        String text = logText(s, g, "1".equals(query(ex, "times")));
        String stamp = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HHmm"));
        ex.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"Proliferate game " + stamp + ".txt\"");
        send(ex, 200, "text/plain; charset=utf-8", text.getBytes(StandardCharsets.UTF_8), "no-store");
    }

    private static final java.util.regex.Pattern LOG_TURN = java.util.regex.Pattern.compile("^Turn: Turn (\\d+) \\((.+)\\)\\s*$");

    /** 0.3.3 (D219): everyone who won (a team wins together, "winners"), else the one winner; empty = nobody (also a game left while others played on). */
    static List<String> winners(JsonObject result) {
        List<String> out = new ArrayList<>();
        if (result != null && result.has("winners") && result.get("winners").isJsonArray()) {
            for (JsonElement e : result.getAsJsonArray("winners")) out.add(e.getAsString());
            return out;   // 0.3.3 (D210): an empty list means it
        }
        if (result != null && !str(result, "winner").isEmpty()) out.add(str(result, "winner"));
        return out;
    }

    String gameLogText(GameSession s, Game g) { return logText(s, g, false); }

    private static final java.time.format.DateTimeFormatter LOG_CLOCK = java.time.format.DateTimeFormatter.ofPattern("'['HH:mm:ss'] '");

    private String logText(GameSession s, Game g, boolean times) {
        final String nl = "\r\n";
        StringBuilder b = new StringBuilder();
        // 0.3.3 (a finished game's log said "still going" once its session was stopped): the game itself knows it is over
        JsonObject r = "over".equals(s.status) || g.isGameOver() ? s.lastResult : null;
        int turn = 0;
        try { turn = g.getPhaseHandler().getTurn(); } catch (RuntimeException e) { /* the game is changing */ }
        b.append("PROLIFERATE GAME LOG").append(nl);
        b.append("Proliferate ").append(Release.current()).append(" (rules engine: Forge) - saved ")
                .append(java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a", java.util.Locale.ENGLISH))).append(nl);
        b.append("Format: ").append(s.format == null ? "?" : s.format.name()).append(" - ").append(s.names.size()).append(" players")
                .append(s.watch ? " - watched: Forge's AI played seat 1" : "").append(s.practice ? " - practice" : "")
                .append(s.houseRules ? " - house rules: banned cards allowed" : "").append(nl);
        if (r != null) {
            int turns = r.has("turns") ? r.get("turns").getAsInt() : turn;
            List<String> won = winners(r);   // 0.3.3 (D219: a team win was "Ally won")
            if (r.has("stuck") && r.get("stuck").getAsBoolean()) {
                // 0.3.3 (E-1: a game stopped because it got stuck after somebody left was "a draw"): for those still in it is neither a draw nor a loss
                b.append("Result: no winner, the game got stuck after a player left or was out and was stopped on turn ").append(turns);
            } else if (r.has("draw") && r.get("draw").getAsBoolean()) {
                b.append("Result: a draw after ").append(turns).append(" turns");
                if (!str(r, "drawReason").isEmpty()) b.append(". ").append(str(r, "drawReason"));   // 0.3.3 (A8): why
            } else if (won.size() > 1) b.append("Result: ").append(String.join(", ", won.subList(0, won.size() - 1))).append(" and ").append(won.get(won.size() - 1)).append(" won on turn ").append(turns);
            else if (won.isEmpty()) b.append("Result: no winner (the game ended early) after ").append(turns).append(" turns");
            else b.append("Result: ").append(won.get(0)).append(" won on turn ").append(turns);
            b.append(nl);
        } else {
            b.append("Result: the game was still going (turn ").append(turn).append(") when this was saved").append(nl);
        }
        b.append(nl).append("Tip: give this file to an AI and ask, for example, \"Why did my deck lose? When did each commander come out? What killed me, and what could my deck do better?\"").append(nl);

        Map<String, Integer> life = new java.util.HashMap<>();
        Map<String, String> outWhy = new java.util.HashMap<>();
        try {
            for (forge.game.player.Player pl : g.getRegisteredPlayers()) {
                life.put(pl.getName(), pl.getLife());
                if (pl.hasLost()) outWhy.put(pl.getName(), ViewJson.lossReason(pl));
            }
        } catch (RuntimeException e) { /* the game is changing */ }
        // 2026-12-18 (QA F11f): watching, seat 1's pasted deck was named after the seat ("Your AI's deck"): its own name
        // when the start request gave one, else say what it is
        List<String> deckNames = new ArrayList<>();
        for (int i = 0; i < s.names.size(); i++) {
            String dn = s.decks.get(i).getName();
            if (s.watch && i == 0 && (s.names.get(0) + "'s deck").equals(dn)) {
                String real = null;
                JsonElement hs = s.humanSpec;
                if (hs != null && hs.isJsonObject()) {
                    for (String k : List.of("name", "deckName", "title")) {
                        JsonElement v = hs.getAsJsonObject().get(k);
                        if (v != null && v.isJsonPrimitive() && !v.getAsString().isBlank()) { real = v.getAsString().trim(); break; }
                    }
                }
                dn = real != null ? real : "the deck list you gave the AI (no name)";
            }
            deckNames.add(dn);
        }
        b.append(nl).append("PLAYERS").append(nl);
        for (int i = 0; i < s.names.size(); i++) {
            String n = s.names.get(i);
            Deck d = s.decks.get(i);
            boolean ai = !s.person(i);   // 0.3.3: a friend was "(AI)"
            b.append(i + 1).append(". ").append(n).append(ai ? " (AI)" : i == 0 ? " (you)" : " (a friend)").append(" - deck: ")
                    .append(i > 0 && !s.person(i) && !isOver(s, g) ? "named when the game is over" : deckNames.get(i));   // 0.3.3: a precon's name is its list; people's deck names are in the lobby
            List<forge.item.PaperCard> cmd = d.getCommanders();
            if (cmd != null && !cmd.isEmpty()) {
                List<String> cn = new ArrayList<>();
                for (forge.item.PaperCard c : cmd) cn.add(c.getName());
                b.append(" - commander: ").append(String.join(" + ", cn));
            }
            if (life.containsKey(n)) b.append(" - life: ").append(life.get(n));
            if (outWhy.containsKey(n)) b.append(" - OUT (").append(outWhy.get(n) == null ? "lost" : outWhy.get(n)).append(")");
            b.append(nl);
        }
        // 2026-12-18 (QA F11e): commander damage each player took, per commander (only where 21 of it is a loss: ViewJson)
        try {
            if (g.getRules().hasAppliedVariant(GameType.Commander)) {
                List<String> cdl = CommanderTrack.savedDamage(g, s.names.get(0), s.watch, r != null);   // 0.3.3 (E-10)
                b.append(nl).append("COMMANDER DAMAGE (21 from one commander and that player loses)").append(nl);
                if (cdl.isEmpty()) b.append("None dealt.").append(nl);
                for (String l : cdl) b.append(l).append(nl);
            }
        } catch (RuntimeException e) { /* the game is changing */ }
        if (r != null && r.has("eliminated") && r.get("eliminated").isJsonArray() && r.getAsJsonArray("eliminated").size() > 0) {
            b.append(nl).append("KNOCKED OUT, IN ORDER").append(nl);
            for (JsonElement e : r.getAsJsonArray("eliminated")) {
                if (!e.isJsonObject()) continue;
                JsonObject o = e.getAsJsonObject();
                b.append("- ").append(str(o, "player")).append(" on turn ").append(str(o, "turn"));
                String why = str(o, "reason"), how = str(o, "how");
                if (!why.isEmpty()) b.append(": ").append(why);
                String mate = str(o, "teammate");   // 0.3.3 (D218)
                if (!mate.isEmpty()) b.append(" (").append(mate).append(how.equals("conceded") ? " conceded" : " drew from an empty library").append(")");
                else if (!how.isEmpty() && !how.equalsIgnoreCase(why)) b.append(" (").append(how).append(")");   // 2026-12-18 (QA): not "Conceded (conceded)"
                b.append(nl);
            }
        }
        if (r != null && r.has("cast") && r.get("cast").isJsonObject()) {
            b.append(nl).append("SPELLS EACH PLAYER CAST, IN ORDER").append(nl);
            for (Map.Entry<String, JsonElement> e : r.getAsJsonObject("cast").entrySet()) {
                List<String> names = new ArrayList<>();
                if (e.getValue().isJsonArray()) for (JsonElement c : e.getValue().getAsJsonArray()) names.add(c.getAsString());
                b.append(e.getKey()).append(" (").append(names.size()).append("): ").append(String.join(", ", names)).append(nl);
            }
        }
        b.append(deckLists(s, g, deckNames, s.watch ? -1 : 0));   // this computer's player asks: seat 1; watching, nobody has a seat
        // 2026-12-18 (QA F11): readable play-by-play: (a) no per-step "Phase:" lines, one "-- Combat --" marker before a
        // turn's attacks; (b) "Life: Life: ..." once; (c) an entry wrapped mid-sentence is one line; (d) no "restored
        // control over themself" / "Match Duration" noise; (g) a concession the engine did not log is noted at its turn
        List<forge.game.GameLogEntry> all = g.getGameLog().getAllEntries();
        List<String> lines = new ArrayList<>(), clock = new ArrayList<>();   // clock: what stands in front of each line
        List<Long> written = new ArrayList<>();
        int nth = 0;
        for (String entry : ViewJson.logLines(g, all, 0, written)) {   // 0.3.3 (D135): one line for a Command Tower
            String when = times ? LOG_CLOCK.format(java.time.Instant.ofEpochMilli(written.get(nth++)).atZone(java.time.ZoneId.systemDefault())) : "";
            String cur = null;
            for (String part : entry.split("\\R")) {
                part = part.trim();
                if (part.isEmpty()) continue;
                if (cur != null && !cur.matches(".*[.!?:)\\]]$")) cur = cur + " " + part;
                else { if (cur != null) lines.add(cur); cur = part; }
            }
            if (cur != null) lines.add(cur);
            while (clock.size() < lines.size()) clock.add(when);
        }
        java.util.TreeMap<Integer, List<String>> conceded = new java.util.TreeMap<>();
        if (r != null && r.has("eliminated") && r.get("eliminated").isJsonArray()) {
            for (JsonElement e : r.getAsJsonArray("eliminated")) {
                if (!e.isJsonObject()) continue;
                JsonObject o = e.getAsJsonObject();
                String who = str(o, "player");
                if (who.isEmpty() || !(str(o, "reason") + " " + str(o, "how")).toLowerCase().contains("concede")) continue;
                String low = who.toLowerCase();
                boolean logged = false;
                for (String l : lines) { String ll = l.toLowerCase(); if (ll.contains(low) && ll.contains("conceded")) { logged = true; break; } }
                if (logged) continue;
                int t;
                try { t = Integer.parseInt(str(o, "turn")); } catch (NumberFormatException ex) { t = Integer.MAX_VALUE; }
                conceded.computeIfAbsent(t, k -> new ArrayList<>()).add(who);
            }
        }
        b.append(nl).append("PLAY-BY-PLAY (the rules engine's log, oldest first; the step-by-step \"Phase\" lines are left out").append(times ? "; [hour:minute:second] on this computer's clock" : "").append(")").append(nl);
        boolean attacks = false;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            line = line.replaceFirst("^([A-Za-z][A-Za-z ]{0,24}): \\1: ", "$1: ").replace(" Token token", " token");   // QA F16: Forge's "Treasure Token token"
            java.util.regex.Matcher m = LOG_TURN.matcher(line);
            if (m.matches()) {
                int t = Integer.parseInt(m.group(1));
                while (!conceded.isEmpty() && conceded.firstKey() < t)
                    for (String who : conceded.pollFirstEntry().getValue()) b.append("Concession: ").append(who).append(" conceded").append(nl);
                b.append(nl).append(clock.get(i)).append("--- Turn ").append(m.group(1)).append(" (").append(m.group(2)).append(") ---").append(nl);
                attacks = false;
                continue;
            }
            if (line.startsWith("Phase:")) { attacks = line.contains("Declare Attackers"); continue; }
            if (line.matches("^Control: (.* restored control over (themself|themselves|himself|herself)|You have control over yourself again)\\.?$") || line.startsWith("Result: Match Duration")
                    || line.matches("^Result: Turn \\d+$")) continue;   // Forge's own count (not the game's turn: "Turn 26" after turn 51)
            if (attacks && line.startsWith("Combat:") && line.contains(" to attack ")) { b.append("-- Combat --").append(nl); attacks = false; }
            b.append(clock.get(i)).append(line).append(nl);
        }
        for (List<String> whos : conceded.values()) for (String who : whos) b.append("Concession: ").append(who).append(" conceded").append(nl);
        if (r == null) {   // the game goes on: no result list yet; a player who conceded is noted at the end
            for (Map.Entry<String, String> e : outWhy.entrySet()) {
                if (e.getValue() == null || !e.getValue().toLowerCase().contains("concede")) continue;
                String low = e.getKey().toLowerCase();
                boolean logged = false;
                for (String l : lines) { String ll = l.toLowerCase(); if (ll.contains(low) && ll.contains("conceded")) { logged = true; break; } }
                if (!logged) b.append("Concession: ").append(e.getKey()).append(" conceded (the game goes on without them)").append(nl);
            }
        }
        return b.toString();
    }

    /**
     * 0.3.3 (a log saved during the game had everyone's deck list; owner's rule): the log's DECK LISTS part for the player in
     * seat "asker" (0 = seat 1; -1 = nobody, a watched game). While the game runs, also after that player is out of it: only
     * their own list. After it: the AIs' lists too. Another person's list never: the app shows it to nobody, and a saved log
     * can end up in a public bug report.
     */
    private String deckLists(GameSession s, Game g, List<String> deckNames, int asker) {
        final String nl = "\r\n";
        boolean over = isOver(s, g);
        StringBuilder b = new StringBuilder(nl).append("DECK LISTS").append(nl);
        for (int i = 0; i < s.names.size(); i++) {
            boolean named = over || i == 0 || s.person(i);
            b.append(nl).append("== ").append(s.names.get(i)).append(named ? ": " + deckNames.get(i) : "").append(" ==").append(nl);
            if (i != asker && (!over || s.person(i))) {
                b.append(s.person(i) ? "Not in this log: another player's list." : "Left out until the game is over.").append(nl);
                continue;
            }
            Deck d = s.decks.get(i);
            for (forge.deck.DeckSection sec : List.of(forge.deck.DeckSection.Commander, forge.deck.DeckSection.Main)) {
                forge.deck.CardPool pool = d.get(sec);
                if (pool == null || pool.isEmpty()) continue;
                b.append(sec == forge.deck.DeckSection.Commander ? "Commander" : "Deck").append(nl);
                List<String> lines = new ArrayList<>();
                for (Map.Entry<forge.item.PaperCard, Integer> e : pool) lines.add(e.getValue() + " " + e.getKey().getName());
                java.util.Collections.sort(lines, (x, y) -> x.substring(x.indexOf(' ') + 1).compareToIgnoreCase(y.substring(y.indexOf(' ') + 1)));
                for (String l : lines) b.append(l).append(nl);
            }
        }
        return b.toString();
    }

    /** The game is over, or broke off with an error: nothing in it is a secret of the AI's any more. */
    private static boolean isOver(GameSession s, Game g) {
        return g.isGameOver() || "over".equals(s.status) || "failed".equals(s.status);
    }

    /** R14 final: /pic misses (key -> when), at most 4096, oldest dropped first. */
    private static final Map<String, Long> PIC_MISSES = java.util.Collections.synchronizedMap(
            new java.util.LinkedHashMap<String, Long>(512, .75f, false) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Long> e) {
                    return size() > 4096;
                }
            });

    /** Forge's own token file names (ImageKeys.getImageFile): name_SET_num, SET/num_name, SET/name, name. */
    private Path tokenPic(String key) {
        String[] p = key.replaceFirst("^t:", "").split("\\|");
        String base = p[0].replaceAll("[^A-Za-z0-9_\\-]", "");
        String set = p.length > 1 ? p[1].replaceAll("[^A-Za-z0-9_]", "") : "";
        String num = p.length > 2 ? p[2].replaceAll("[^A-Za-z0-9]", "") : "";
        if (base.isEmpty()) return null;
        List<String> candidates = new ArrayList<>();
        if (!set.isEmpty() && !num.isEmpty()) candidates.add(base + "_" + set + "_" + num);
        if (!set.isEmpty() && !num.isEmpty()) candidates.add(set + "/" + num + "_" + base);
        if (!set.isEmpty()) candidates.add(set + "/" + base);
        if (!set.isEmpty()) candidates.add(base + "_" + set);
        candidates.add(base);
        for (Path dir : tokenDirs) {
            for (String c : candidates) {
                for (String ext : List.of(".jpg", ".fullborder.jpg", ".full.jpg", ".png")) {
                    Path f = dir.resolve(c + ext).normalize();
                    if (f.startsWith(dir) && Files.isRegularFile(f)) return f;
                }
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ decks and cards

    /**
     * 0.3.3 (lifecycle audit): saving over a deck emptied the file first, so a crash or a full disk at that moment lost the
     * deck. The text goes to a hidden temp file beside it, then replaces the deck in one move (the old file stays whole
     * until then). The temp name never looks like a deck (".name.txt.saving").
     */
    static void writeAtomic(Path file, String text) throws IOException {
        Path tmp = file.resolveSibling("." + file.getFileName() + ".saving");
        try {
            Files.writeString(tmp, text, StandardCharsets.UTF_8);
            Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    /** {"name","text","overwrite"} -> my-decks/<safe name>.txt (UTF-8). Refuses to replace a file unless overwrite. */
    JsonObject saveDeck(JsonObject req) throws IOException {
        String raw = str(req, "name");
        String text = str(req, "text");
        boolean overwrite = req.has("overwrite") && req.get("overwrite").getAsBoolean();
        String name = cleanDeckName(raw);
        if (name.isEmpty() || name.equalsIgnoreCase("README")) return error("give the deck a name");
        if (text.isBlank()) return error("the deck list is empty");
        File f = new File(myDecks, name + ".txt");
        if (!f.getCanonicalFile().getParentFile().equals(myDecks.getCanonicalFile())) return error("bad deck name");
        if (f.exists() && !overwrite) {
            JsonObject out = error("my-decks/" + f.getName() + " already exists (send \"overwrite\":true to replace it)");
            out.addProperty("exists", true);
            out.addProperty("file", f.getCanonicalFile().getName());   // R15 shell-polish: the name as on disk ("Krenko.txt" for "krenko")
            return out;
        }
        myDecks.mkdirs();
        boolean fresh = !f.exists();
        writeAtomic(f.toPath(), text);   // 0.3.3: see writeAtomic
        if (fresh) setAside(f.getName(), newestTrash(f.getName()));   // 0.3.3 (D115): a new deck starts without games
        JsonObject out = new JsonObject();
        out.addProperty("ok", true);
        out.addProperty("file", f.getCanonicalFile().getName());   // R15 shell-polish: Windows keeps an existing file's case
        return out;
    }

    /** fb-0045: a new list over a saved deck; the old version stays as a copy, which starts without games. */
    synchronized JsonObject updateDeck(JsonObject req) throws IOException {
        JsonObject out = DeckUpdate.update(myDecks, req);
        if (out.has("copy")) setAside(str(out, "copy"), newestTrash(str(out, "copy")));
        return out;
    }

    /**
     * A deck name as saveDeck/renameDeck write it: letters (any language, R14 shell: accented names stay as typed),
     * digits, space and _ . , ( ) ' & + - ; emoji are dropped; no ".."; max 80; Windows' reserved device names
     * (CON, NUL, COM1...) get " deck" added. The same rules live in common/decksave.js cleanDeckName.
     */
    static String cleanDeckName(String raw) {
        String name = raw.replaceFirst("(?i)\\.(txt|dck|dec)$", "").replaceAll("[\\p{So}\\p{Sk}\\p{Cs}\\uFE0F\\u200D]", "")
                .replaceAll("[^\\p{L}\\p{N}\\p{M} _.,()'&+\\-]", " ").replaceAll("( *- *){2,}", " - ").replaceAll("_{2,}", "_")
                .replaceAll(" {2,}", " ").replaceAll("\\.{2,}", ".").replaceAll("^[ ._\\-]+|[ ._\\-]+$", "").trim();   // 2026-12-18 QA F5
        if (name.length() > 80) name = name.substring(0, 80).trim();
        if (name.matches("(?i)(con|prn|aux|nul|com[0-9]|lpt[0-9])(\\..*)?")) name = name.replaceFirst("^([^.]*)", "$1 deck");   // R14 shell
        return name;
    }

    // ------------------------------------------------------------------ R8: rename / delete (to .trash) / restore
    // Deck files are never removed for good: "delete" moves the file (and its "<file>.*" side files, e.g. the
    // deck tester's x.txt.sf.json) into <decks>/.trash/<stamp>__<file>, and restore moves it back. Every name is a
    // plain file name directly inside the decks folder (no folders, no "..", no leading dot); canonical paths are
    // checked as well, so nothing outside the decks folder (or its .trash) can be touched.

    private static final String TRASH = ".trash";

    /** A plain file name directly inside dir, or null (folders, "..", drive letters, a leading dot are refused). */
    static File plainFileIn(File dir, String name) throws IOException {
        if (name == null || name.isBlank() || name.startsWith(".") || name.contains("/") || name.contains("\\")
                || name.contains(":") || name.contains("\0") || name.contains("..")) return null;
        File f = new File(dir, name);
        File parent = f.getCanonicalFile().getParentFile();
        return parent != null && parent.equals(dir.getCanonicalFile()) ? f : null;
    }

    static boolean isDeckName(String n) {
        return n.matches("(?i).+\\.(txt|dck|dec)$") && !n.equalsIgnoreCase("README.txt");
    }

    /** Side files that belong to a deck file: "<file>.<anything>" in the same folder (x.txt -> x.txt.sf.json). */
    private static List<File> sideFiles(File dir, String file) {
        List<File> out = new ArrayList<>();
        File[] all = dir.listFiles(f -> f.isFile() && f.getName().startsWith(file + ".") && f.getName().length() > file.length() + 1);
        if (all != null) for (File f : all) out.add(f);
        return out;
    }

    /** Windows: a rename that only changes upper/lower case needs a step through a temporary name. */
    private static void moveFile(File from, File to) throws IOException {
        if (from.getCanonicalFile().equals(to.getCanonicalFile()) && !from.getName().equals(to.getName())) {
            Path tmp = from.toPath().resolveSibling(".rename-" + System.nanoTime() + ".tmp");
            Files.move(from.toPath(), tmp);
            Files.move(tmp, to.toPath());
        } else {
            Files.move(from.toPath(), to.toPath());   // no REPLACE_EXISTING: never overwrites
        }
    }

    /**
     * POST /api/deck/rename {"from":"x.txt","to":"New name"} -> {"ok":true,"from":"x.txt","file":"New name.txt"}.
     * The new name is cleaned like /api/deck/save and keeps the old ending (.txt/.dck/.dec). Refuses to replace an
     * existing deck ({"ok":false,"exists":true,...}); a change of upper/lower case only is allowed.
     */
    synchronized JsonObject renameDeck(JsonObject req) throws IOException {
        String fromName = str(req, "from");
        File from = plainFileIn(myDecks, fromName);
        if (from == null || !isDeckName(fromName)) return error("bad deck file name");
        if (!from.isFile()) return error("no such deck file: " + fromName);
        String ext = fromName.substring(fromName.lastIndexOf('.'));
        String name = cleanDeckName(str(req, "to"));
        if (name.isEmpty() || name.equalsIgnoreCase("README")) return error("give the deck a name");
        File to = plainFileIn(myDecks, name + ext);
        if (to == null) return error("bad deck name");
        if (to.getName().equals(from.getName())) return error("the deck already has that name");
        boolean caseOnly = to.getName().equalsIgnoreCase(from.getName());
        if (!caseOnly && to.exists()) {
            JsonObject out = error("a deck called \"" + name + "\" already exists; pick another name");   // 0.3.3 (D127): without ".txt"
            out.addProperty("exists", true);
            out.addProperty("file", to.getName());
            return out;
        }
        List<File> sides = sideFiles(myDecks, from.getName());
        moveFile(from, to);
        // 0.3.3 (D115): the name of a deleted deck: its games move aside, unless this is that very deck, taken out of .trash by
        // hand ("20261221-225500__Atraxa.txt") and now getting its name back
        if (fromName.matches(TRASH_STAMP + "__" + java.util.regex.Pattern.quote(to.getName()))) recordBack(fromName, to.getName());
        else if (!caseOnly) setAside(to.getName(), newestTrash(to.getName()));
        for (File s : sides) {
            File t = new File(myDecks, to.getName() + s.getName().substring(from.getName().length()));
            if (!t.exists() || caseOnly) {
                try { moveFile(s, t); } catch (IOException e) { System.err.println("Deck rename: side file " + s.getName() + " stayed: " + e); }
            }
        }
        value.renamed(from.getName(), to.getName());   // R10: the deck's win-loss history follows it
        gameDeckMoved(from.getName(), to.getName());   // 0.3.3 (D130)
        JsonObject out = new JsonObject();
        out.addProperty("ok", true);
        out.addProperty("from", from.getName());
        out.addProperty("file", to.getName());
        return out;
    }

    /**
     * POST /api/deck/delete {"file":"x.txt"} -> {"ok":true,"file":"x.txt","trashed":"20261210-153000__x.txt"}.
     * Moves the deck (and its side files) into <decks>/.trash; nothing is deleted. "trashed" is the key for restore.
     */
    synchronized JsonObject deleteDeck(JsonObject req) throws IOException {
        String name = str(req, "file");
        File f = plainFileIn(myDecks, name);
        if (f == null || !isDeckName(name)) return error("bad deck file name");
        if (!f.isFile()) return error("no such deck file: " + name);
        File trash = new File(myDecks, TRASH);
        if (!trash.isDirectory() && !trash.mkdirs()) return error("could not make the .trash folder");
        String stamp = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss").format(new java.util.Date());
        String last = newestTrash(f.getName());   // 0.3.3 (D115): always after the one before it, also when an earlier one left .trash
        int next = last != null && last.startsWith(stamp) ? trashNumber(last) + 1 : 1;
        String key = stamp + (next > 1 ? "-" + next : "") + "__" + f.getName();
        for (int i = next + 1; new File(trash, key).exists(); i++) key = stamp + "-" + i + "__" + f.getName();
        String prefix = key.substring(0, key.indexOf("__") + 2);
        List<File> sides = sideFiles(myDecks, f.getName());
        Files.move(f.toPath(), new File(trash, key).toPath());
        for (File s : sides) {
            try { Files.move(s.toPath(), new File(trash, prefix + s.getName()).toPath()); }
            catch (IOException e) { System.err.println("Deck delete: side file " + s.getName() + " stayed: " + e); }
        }
        // its games stay on file under its name (it can come back, also by hand) until a new deck takes that name: setAside
        JsonObject out = new JsonObject();
        out.addProperty("ok", true);
        out.addProperty("file", f.getName());
        out.addProperty("trashed", key);
        return out;
    }

    /**
     * POST /api/deck/restore {"trashed":"20261210-153000__x.txt"} -> {"ok":true,"file":"x.txt"}: moves a deck from
     * .trash back to its old name. Refuses when a deck of that name exists again ({"ok":false,"exists":true}).
     */
    synchronized JsonObject restoreDeck(JsonObject req) throws IOException {
        String key = str(req, "trashed");
        File trash = new File(myDecks, TRASH);
        int cut = key.indexOf("__");
        File t = cut > 0 ? plainFileIn(trash, key) : null;
        if (t == null || !key.substring(0, cut).matches(TRASH_STAMP)) return error("bad trash entry");
        if (!t.isFile()) return error("that deck is no longer in the trash");
        String orig = key.substring(cut + 2);
        File to = plainFileIn(myDecks, orig);
        if (to == null || !isDeckName(orig)) return error("bad deck file name");
        if (to.exists()) {
            JsonObject out = error("a deck called \"" + orig.replaceFirst("(?i)\\.(txt|dck|dec)$", "") + "\" exists again; rename it first, then undo");   // 0.3.3 (D127): without ".txt"
            out.addProperty("exists", true);
            out.addProperty("file", orig);
            return out;
        }
        String prefix = key.substring(0, cut + 2);
        List<File> sides = sideFiles(trash, key);
        Files.move(t.toPath(), to.toPath());
        recordBack(key, orig);   // 0.3.3 (D115)
        for (File s : sides) {
            File back = new File(myDecks, s.getName().substring(prefix.length()));
            if (back.exists()) continue;
            try { Files.move(s.toPath(), back.toPath()); }
            catch (IOException e) { System.err.println("Deck restore: side file " + s.getName() + " stayed: " + e); }
        }
        JsonObject out = new JsonObject();
        out.addProperty("ok", true);
        out.addProperty("file", orig);
        return out;
    }

    /** What a .trash key starts with, before "__" and the file name: the time, and -2, -3... for more in one second. */
    private static final String TRASH_STAMP = "[0-9]{8}-[0-9]{6}(-[0-9]{1,6})?";

    /** .trash keys in the order the decks were deleted. */
    private static int compareTrash(String a, String b) {
        String x = a.substring(0, 15), y = b.substring(0, 15);
        return x.equals(y) ? Integer.compare(trashNumber(a), trashNumber(b)) : x.compareTo(y);
    }

    private static int trashNumber(String key) {
        String n = key.substring(15, key.indexOf("__"));
        return n.isEmpty() ? 1 : Integer.parseInt(n.substring(1));
    }

    /** The .trash key of the last deleted deck with this file name, or null. */
    private String newestTrash(String file) {
        String[] all = new File(myDecks, TRASH).list((d, n) -> n.matches(TRASH_STAMP + "__" + java.util.regex.Pattern.quote(file)));
        return all == null ? null : java.util.Arrays.stream(all).max(AppServer::compareTrash).orElse(null);
    }

    /**
     * 0.3.3 (D115: a new deck inherited the record of a deleted deck with the same name): records are filed under the file
     * name, so when another deck takes that name the games on file there move to a name of their own (deletedName), and so does
     * a game still being played with the deleted deck. key = the deleted deck they belong to (newestTrash). Not known, or it
     * has its own games put aside already (its file was removed by hand)? Then the present time tells them apart.
     */
    private void setAside(String file, String key) {
        String aside = key == null || value.hasRecords(deletedName(key))
                ? deletedName(new java.text.SimpleDateFormat("yyyyMMdd-HHmmss").format(new java.util.Date()) + "__" + file) : deletedName(key);
        value.renamed(file, aside);
        gameDeckMoved(file, aside);
    }

    /** 0.3.3 (D115): the deck with this .trash key has its name back, so its games do too; those of a deck deleted later move aside. */
    private void recordBack(String key, String file) {
        String newest = newestTrash(file);   // without this deck: it has left .trash
        boolean later = newest != null && compareTrash(newest, key) > 0;
        if (later || value.hasRecords(deletedName(key))) setAside(file, later ? newest : null);
        value.renamed(deletedName(key), file);
        gameDeckMoved(deletedName(key), file);
    }

    /**
     * 0.3.3 (D115): the name a deleted deck's games are filed under once a new deck has its name, from its .trash key ("20261221-225500__Atraxa.txt" ->
     * "Atraxa (deleted 2026-12-21 22.55.00).txt"): the history list shows it, and no new deck gets that name by accident.
     */
    static String deletedName(String key) {
        int cut = key.indexOf("__"), dot = key.lastIndexOf('.');
        String when = key.substring(0, cut).replaceFirst("^(\\d{4})(\\d\\d)(\\d\\d)-(\\d\\d)(\\d\\d)(\\d\\d)", "$1-$2-$3 $4.$5.$6");
        return key.substring(cut + 2, dot) + " (deleted " + when + ")" + key.substring(dot);
    }

    /**
     * 0.3.3 (D130: a deck renamed during its own game had that game filed under the old name): the game being played (or
     * waiting for a rematch) files its result under the file's new name.
     */
    private void gameDeckMoved(String from, String to) {
        GameSession s = game;
        JsonElement spec = s == null ? null : movedSpec(s.humanSpec, from, to);
        if (spec != null) s.humanSpec = spec;
    }

    /** The deck spec with its file changed from -> to, or null when it isn't that file. Never changes the given one. */
    static JsonElement movedSpec(JsonElement spec, String from, String to) {
        if (spec == null || spec.isJsonNull()) return null;
        if (spec.isJsonPrimitive()) return sameDeckFile(spec.getAsString(), from) ? new com.google.gson.JsonPrimitive(to) : null;
        if (!spec.isJsonObject() || !sameDeckFile(str(spec.getAsJsonObject(), "file"), from)) return null;
        JsonObject o = spec.getAsJsonObject().deepCopy();
        o.addProperty("file", to);
        return o;
    }

    private static boolean sameDeckFile(String spec, String file) {
        return spec.trim().equalsIgnoreCase(file) || (spec.trim() + ".txt").equalsIgnoreCase(file);   // resolveDeck adds ".txt"
    }

    /**
     * POST /api/deck/open-folder (QA #35): show my-decks in the file manager on this computer, so the app never has
     * to print the full path (it contains the Windows user name). {"ok":true} or {"ok":false,"error"}.
     */
    JsonObject openDeckFolder() {
        if (Platform.ANDROID) return error("decks are kept inside the app on this device");   // R21 android: no file manager (plan A8)
        try {
            myDecks.mkdirs();
            File dir = myDecks.getCanonicalFile();
            if (System.getProperty("os.name", "").toLowerCase().contains("win")) {
                new ProcessBuilder("explorer.exe", dir.getPath()).start();
            } else if (Platform.MAC) {   // 2026-12-20 Mac app: Finder (the server runs headless: no AWT)
                if (!Platform.openWithSystem(dir.getPath())) return error("could not open Finder");
            } else if (java.awt.Desktop.isDesktopSupported() && java.awt.Desktop.getDesktop().isSupported(java.awt.Desktop.Action.OPEN)) {
                java.awt.Desktop.getDesktop().open(dir);
            } else {
                return error("this computer has no file manager the app can open");
            }
            JsonObject out = new JsonObject();
            out.addProperty("ok", true);
            return out;
        } catch (Exception | Error e) {
            return error("could not open the folder: " + e.getMessage());
        }
    }

    static JsonObject card(String name) {
        if (!LiveGame.forgeReady()) return error("the card database is still loading; try again in a few seconds");
        JsonObject req = new JsonObject();
        req.addProperty("name", name);
        return CardLookup.answer(req);
    }

    /**
     * A deck for one seat: {"file":"x.txt"} (my-decks), {"text":"1 Sol Ring...","name":..,"commanders":[..]},
     * {"precon":"Calling All Angels"} or {"random":true} (or "random":"UG" for colors); a plain string is a
     * tester spec ("random", "random:UG", "precon:Name", "file.txt"). Throws with a clear message on problems.
     */
    Deck resolveDeck(JsonElement spec, boolean commander, Random random, String seatName) throws IOException {
        return resolveDeck(spec, commander, random, seatName, null);
    }

    /**
     * 2026-12-18 QA (M2: "Match AI decks to my bracket" gave all three rivals the same precon): {@code taken} = the
     * precons already at this table (one set per game start; null = no memory). A random precon is picked among those
     * not taken; with the bracket option, among the closest brackets that still have one left (so a bracket with too
     * few precons widens to its neighbours instead of repeating). A repeat only when every precon in the pool is taken.
     */
    Deck resolveDeck(JsonElement spec, boolean commander, Random random, String seatName, java.util.Set<String> taken) throws IOException {
        Deck deck = resolveDeck0(spec, commander, random, seatName, taken);
        return commander ? deck : commanderIntoMain(deck);
    }

    /**
     * 0.3.3 (formats audit #10: Mutant Menace played as Constructed had 99 cards and no Mothman): outside Commander a deck's
     * Commander section is played as part of the main deck, as DeckImport.parse already does for text lists (.dck files and
     * precons kept it apart). A copy: the cached deck is never changed.
     */
    static Deck commanderIntoMain(Deck deck) {
        if (deck == null || !deck.has(forge.deck.DeckSection.Commander) || deck.get(forge.deck.DeckSection.Commander).isEmpty()) return deck;
        Deck copy = new Deck(deck);
        copy.getMain().addAll(copy.get(forge.deck.DeckSection.Commander));
        copy.get(forge.deck.DeckSection.Commander).clear();
        return copy;
    }

    private Deck resolveDeck0(JsonElement spec, boolean commander, Random random, String seatName, java.util.Set<String> taken) throws IOException {
        if (spec == null || spec.isJsonNull()) throw new IllegalArgumentException(seatName + ": no deck given");
        JsonObject d;
        if (spec.isJsonPrimitive()) {
            String s = spec.getAsString().trim();
            d = new JsonObject();
            if (DeckTester.isRandom(s)) d.addProperty("random", s.contains(":") ? s.substring(s.indexOf(':') + 1) : "");
            else if (s.startsWith("precon:")) d.addProperty("precon", s.substring(7));
            else d.addProperty("file", s);
        } else {
            d = spec.getAsJsonObject();
        }
        if (d.has("file")) {
            String n = d.get("file").getAsString().trim();
            File f = new File(myDecks, n);
            if (!f.isFile() && !n.contains(".")) f = new File(myDecks, n + ".txt");
            if (!f.isFile() || !f.getCanonicalFile().getParentFile().equals(myDecks.getCanonicalFile())) {
                throw new IllegalArgumentException(("You".equals(seatName) ? "Your deck" : seatName + "'s deck") + " \"" + n.replaceFirst("(?i)\\.(txt|dck|dec)$", "")
                        + "\" is not in your decks any more: it was renamed or deleted. Pick another deck in Play setup.");
            }
            String key = "file:" + commander + ":" + f.getCanonicalPath();
            Deck cached = cachedDeck(key, f);
            if (cached != null) return cached;
            String no = Notices.notADeck(f);   // 0.3.3: a picture named x.txt filled the message with raw characters
            if (no != null) throw new IllegalArgumentException(seatName + ": " + f.getName() + ": " + no);
            long at = f.lastModified(), size = f.length();   // 0.3.3: before reading: a file still being written is read again next time
            DeckImport.Result r = DeckImport.read(f, commander);
            if (!r.ok()) throw new IllegalArgumentException(seatName + ": " + f.getName() + ": " + String.join("; ", r.problems()));
            if (deckCache.size() > 200) deckCache.clear();
            deckCache.put(key, new CachedDeck(at, size, r.deck()));
            return r.deck();
        }
        if (d.has("text")) {
            JsonObject req = d.deepCopy();
            if (!req.has("name")) req.addProperty("name", "You".equals(seatName) ? "Your deck" : seatName + "'s deck");
            DeckImport.Result r = TesterServer.parsePasted(req, commander);
            if (!r.ok()) throw new IllegalArgumentException(seatName + ": " + String.join("; ", r.problems()));
            return r.deck();
        }
        if (d.has("precon")) {
            if (taken != null) taken.add(d.get("precon").getAsString());   // M2: a random rival does not repeat it
            File pf = LiveGame.precon(d.get("precon").getAsString());
            if (taken != null) taken.add(pf.getName().replaceFirst("\\.dck$", ""));   // P-6: its full name ("Mirror Mastery" names a precon only in part)
            String key = "precon:" + pf.getName();
            Deck cached = cachedDeck(key, pf);
            if (cached != null) return cached;
            Deck deck = DeckSerializer.fromFile(pf);
            if (deck == null) throw new IllegalArgumentException(seatName + ": Forge could not read " + pf.getName());
            deck.setName(pf.getName().replaceFirst("\\.dck$", ""));
            return remember(key, pf, deck);
        }
        if (d.has("random")) {   // a random Commander precon, as the deck tester picks them
            JsonElement r = d.get("random");
            String colors = r.isJsonPrimitive() && r.getAsJsonPrimitive().isString() ? r.getAsString().trim() : "";
            List<String> pool = DeckTester.preconsWith(colors);
            if (pool.isEmpty()) throw new IllegalArgumentException(seatName + ": no precon has the colors " + colors);
            // M2: precons already at this table are left out (unless every one of the pool is taken)
            if (taken != null && !taken.isEmpty()) {
                List<String> free = new ArrayList<>();
                for (String n : pool) if (!taken.contains(n)) free.add(n);
                if (!free.isEmpty()) pool = free;
            }
            // R10 "Match AI decks to my bracket": {"random":true,"bracket":3} picks among the precons closest to it
            // (of those still free, so the next-nearest bracket is used once the nearest is used up)
            // 2026-12-18 final QA (P-7): every such seat at this table picks at random among the same precons ("among",
            // set by reservePrecons: the nearest brackets widened until there is one per seat), not the nearest first
            if (d.has("bracket") && d.get("bracket").isJsonPrimitive()) {
                List<String> in = new ArrayList<>();
                if (d.has("among") && d.get("among").isJsonArray()) for (JsonElement e : d.getAsJsonArray("among")) if (pool.contains(e.getAsString())) in.add(e.getAsString());
                pool = !in.isEmpty() ? in : value.nearBracket(pool, d.get("bracket").getAsInt());
            }
            JsonObject p = new JsonObject();
            p.addProperty("precon", pool.get(random.nextInt(pool.size())));
            return resolveDeck(p, commander, random, seatName, taken);
        }
        throw new IllegalArgumentException(seatName + ": a deck needs \"file\", \"text\", \"precon\" or \"random\"");
    }

    /**
     * 2026-12-18 final QA (P-6): before any random seat is dealt, every precon named at this table is taken (a Random
     * rival used to pick the precon a LATER seat chose by name), and so is your own deck's precon when your deck is a
     * file named like one. P-7: each "match my bracket" random seat gets the precons to pick from ("among", on a copy of
     * its spec): the nearest brackets, widened until there are as many as such seats. specs may be changed (copies).
     */
    void reservePrecons(List<JsonElement> specs, java.util.Set<String> taken) {
        int bracketSeats = 0;
        for (int i = 0; i < specs.size(); i++) {
            JsonElement s = specs.get(i);
            try {
                if (s != null && s.isJsonPrimitive() && s.getAsString().trim().startsWith("precon:")) {
                    taken.add(LiveGame.precon(s.getAsString().trim().substring(7)).getName().replaceFirst("\\.dck$", ""));
                } else if (s != null && s.isJsonObject() && s.getAsJsonObject().has("precon")) {
                    taken.add(LiveGame.precon(s.getAsJsonObject().get("precon").getAsString()).getName().replaceFirst("\\.dck$", ""));
                } else if (i == 0 && s != null && (s.isJsonPrimitive() || s.getAsJsonObject().has("file"))) {
                    String f = s.isJsonPrimitive() ? s.getAsString().trim() : s.getAsJsonObject().get("file").getAsString().trim();
                    String base = f.replaceFirst("\\.(txt|dck|dec|dek)$", "");
                    for (String n : LiveGame.preconNames()) if (n.equalsIgnoreCase(base)) taken.add(n);
                }
            } catch (RuntimeException e) { /* not a precon this table can name: resolveDeck says so */ }
            if (s != null && s.isJsonObject() && s.getAsJsonObject().has("random") && s.getAsJsonObject().has("bracket")) bracketSeats++;
        }
        for (int i = 0; i < specs.size() && bracketSeats > 0; i++) {
            JsonElement s = specs.get(i);
            if (s == null || !s.isJsonObject() || !s.getAsJsonObject().has("random") || !s.getAsJsonObject().has("bracket")) continue;
            JsonObject c = s.getAsJsonObject().deepCopy();
            try {
                JsonElement r = c.get("random");
                List<String> pool = new ArrayList<>(DeckTester.preconsWith(r.isJsonPrimitive() && r.getAsJsonPrimitive().isString() ? r.getAsString().trim() : ""));
                List<String> free = new ArrayList<>(pool);
                free.removeIf(taken::contains);
                JsonArray among = new JsonArray();
                value.nearBracket(free.isEmpty() ? pool : free, c.get("bracket").getAsInt(), bracketSeats).forEach(among::add);
                c.add("among", among);
            } catch (RuntimeException e) { /* resolveDeck picks as before */ }
            specs.set(i, c);
        }
    }

    /** 2026-12-18 final QA (P-6): the precons led by the same commander(s) as deck (none for a precon-free commander). */
    static java.util.Set<String> preconsLedBy(Deck deck) {
        java.util.Set<String> out = new java.util.HashSet<>();
        if (deck == null || !deck.has(forge.deck.DeckSection.Commander)) return out;
        java.util.Set<String> mine = new java.util.TreeSet<>();
        for (var c : deck.getCommanders()) mine.add(c.getName());
        if (mine.isEmpty()) return out;
        for (Map.Entry<String, java.util.Set<String>> e : preconCommanders().entrySet()) if (e.getValue().equals(mine)) out.add(e.getKey());
        return out;
    }

    /** 0.3.3: the precons a list of the player's own (a file or pasted text) copies: read with its commander kept apart, also for Constructed. */
    private java.util.Set<String> preconsCopiedBy(JsonElement spec, String seatName) {
        try { return preconsLedBy(resolveDeck(spec, true, new Random(), seatName)); }
        catch (IOException | RuntimeException e) { return java.util.Set.of(); }   // no commander, or not readable: said when its seat is dealt
    }

    private static Map<String, java.util.Set<String>> preconCommanders;

    /** Precon name -> its commanders' names, read once from the .dck files' [Commander] sections (text only: fast). */
    static synchronized Map<String, java.util.Set<String>> preconCommanders() {
        if (preconCommanders != null) return preconCommanders;
        Map<String, java.util.Set<String>> m = new java.util.HashMap<>();
        for (String name : LiveGame.preconNames()) {
            try {
                java.util.Set<String> c = new java.util.TreeSet<>();
                boolean in = false;
                for (String l : Files.readAllLines(new File(LiveGame.PRECONS, name + ".dck").toPath(), StandardCharsets.UTF_8)) {
                    String t = l.trim();
                    if (t.startsWith("[")) { in = t.equalsIgnoreCase("[commander]"); continue; }
                    if (!in || t.isEmpty()) continue;
                    t = t.replaceFirst("^\\d+\\s+", "");
                    int bar = t.indexOf('|');
                    c.add((bar >= 0 ? t.substring(0, bar) : t).trim());
                }
                if (!c.isEmpty()) m.put(name, c);
            } catch (IOException | RuntimeException e) { /* an unreadable precon: skip it */ }
        }
        preconCommanders = m;
        return m;
    }

    // QA3 N2: decks read once (per file and modification time) instead of at every start and rematch. Forge only
    // reads a Deck when a game is set up (the deck tester reuses its decks the same way).
    private record CachedDeck(long modified, long size, Deck deck) {}
    private final Map<String, CachedDeck> deckCache = new java.util.concurrent.ConcurrentHashMap<>();

    private Deck cachedDeck(String key, File f) {
        CachedDeck c = deckCache.get(key);
        return c != null && c.modified() == f.lastModified() && c.size() == f.length() ? c.deck() : null;
    }

    private Deck remember(String key, File f, Deck deck) {
        if (deckCache.size() > 200) deckCache.clear();
        deckCache.put(key, new CachedDeck(f.lastModified(), f.length(), deck));
        return deck;
    }

    // ------------------------------------------------------------------ games

    /** POST /api/game/start (body: see docs/APP-PLAN.md). Answers at once; the game waits for the client to join. */
    synchronized JsonObject start(JsonObject req) {
        try {
            LiveGame.initForge();
            Formats.Spec fspec = Formats.parse(req);   // R10 formats: format + variant (Brawl, Oathbreaker, Planechase, Archenemy, Team)
            boolean commander = fspec.commanderDecks();
            long seed = req.has("seed") && !req.get("seed").isJsonNull() ? req.get("seed").getAsLong() : new Random().nextLong();
            boolean strongAi = req.has("strongAi") && !req.get("strongAi").isJsonNull() && req.get("strongAi").getAsBoolean();
            // Dec 10: cap Forge's AI thinking per decision (Forge default 5 s) so AI turns feel snappy; 0 = Forge's own
            int aiThink = req.has("aiThinkSeconds") && !req.get("aiThinkSeconds").isJsonNull()
                    ? Math.max(0, Math.min(10, req.get("aiThinkSeconds").getAsInt())) : (strongAi ? 3 : 2);
            Random random = new Random(seed * 31 + 7);
            JsonObject you = req.has("you") && req.get("you").isJsonObject() ? req.getAsJsonObject("you") : new JsonObject();
            JsonArray opps = req.has("opponents") && req.get("opponents").isJsonArray() ? req.getAsJsonArray("opponents") : new JsonArray();
            // R10 goldfish: Practice = you against one dummy seat (SandboxSupport: never acts, 999 life); no records
            boolean practice = req.has("practice") && req.get("practice").isJsonPrimitive() && req.get("practice").getAsBoolean();
            if (practice) opps = JsonParser.parseString("[{\"name\":\"" + SandboxSupport.DUMMY_NAME + "\",\"deck\":\"random\"}]").getAsJsonArray();
            // R18 watch: "watch":true = Forge's AI plays seat 1 too; you watch from behind its seat (WatchMode)
            boolean watch = req.has("watch") && req.get("watch").isJsonPrimitive() && req.get("watch").getAsBoolean();
            if (watch && practice) return error("a Practice game cannot be watched: start it as a normal game");
            if (watch && (str(you, "name").isBlank() || str(you, "name").trim().equals("You"))) you.addProperty("name", "Your AI");
            // 2026-12-17 house rules: "houseRules":true = banned cards allowed in YOUR deck for this game (never remembered)
            boolean houseRules = HouseRules.flag(req);
            if (opps.isEmpty()) return error("add at least one opponent");
            if (opps.size() > 5) return error("at most 5 opponents");
            String formatProblem = fspec.problem(1 + opps.size());   // R10 formats
            if (formatProblem != null) return error(formatProblem);
            List<String> names = new ArrayList<>();
            List<Deck> decks = new ArrayList<>();
            List<JsonElement> specs = new ArrayList<>();
            names.add(uniqueName(str(you, "name").isBlank() ? "You" : str(you, "name").trim(), names));
            specs.add(you.get("deck"));
            Map<String, String> styles = new java.util.HashMap<>();   // R10: AI personality per seat ("style")
            for (int i = 0; i < opps.size(); i++) {
                JsonObject o = opps.get(i).isJsonObject() ? opps.get(i).getAsJsonObject() : new JsonObject();
                if (opps.get(i).isJsonPrimitive()) o.add("deck", opps.get(i));
                names.add(uniqueName(str(o, "name").isBlank() ? "Opponent " + (i + 1) : str(o, "name").trim(), names));
                specs.add(o.has("deck") ? o.get("deck") : JsonParser.parseString("{\"random\":true}"));
                if (!str(o, "style").isBlank()) styles.put(names.get(names.size() - 1), str(o, "style"));
            }
            // R10 value pack: starting life (0/missing = the format's own) and AI mulligans (default on)
            int startingLife = req.has("startingLife") && !req.get("startingLife").isJsonNull() ? req.get("startingLife").getAsInt() : 0;
            if (startingLife < 0 || startingLife > 999) return error("starting life must be between 1 and 999");
            boolean aiMulligans = !req.has("aiMulligans") || req.get("aiMulligans").isJsonNull() || req.get("aiMulligans").getAsBoolean();
            boolean spreadAttacks = req.has("spreadAttacks") && req.get("spreadAttacks").isJsonPrimitive() && req.get("spreadAttacks").getAsBoolean();   // 0.3.4 (fb-0119, fb-0186)
            AiStyles.Setup setup = new AiStyles.Setup(styles, startingLife, aiMulligans, houseRules, spreadAttacks);
            long t0 = System.currentTimeMillis();
            java.util.Set<String> taken = new java.util.HashSet<>();   // 2026-12-18 QA M2: no precon twice at one table
            if (!practice) for (int i = 1; i < specs.size(); i++) {   // 0.3.3: P-6 for a rival's saved copy of a precon too
                JsonElement sp = specs.get(i);
                if (sp == null || !sp.isJsonObject() || !sp.getAsJsonObject().has("file")) continue;
                taken.addAll(preconsCopiedBy(sp, names.get(i)));
            }
            if (!practice && !commander && HouseRules.ownList(specs.get(0))) taken.addAll(preconsCopiedBy(specs.get(0), names.get(0)));   // Constructed: its commander is in the main deck below
            if (!practice) reservePrecons(specs, taken);   // 2026-12-18 final QA (P-6, P-7)
            for (int i = 0; i < specs.size(); i++) {
                decks.add(practice && i > 0 ? SandboxSupport.dummyDeck(commander)   // R10 goldfish
                        : resolveFor(fspec, specs.get(i), random, names.get(i), taken));   // R10 formats
                if (i == 0 && !practice) taken.addAll(preconsLedBy(decks.get(0)));   // P-6: a file copy of a precon is that precon
            }
            // 2026-12-17: the format's banned list. Your deck: only with the house rule. An AI rival's list you pasted or
            // picked from your files: never (house rules cover your own deck); precons and random decks are as before.
            // 2026-12-18 owner: a Commander-style game never starts without your commander (Play setup, Home and the
            // Deck Lab block it first; this is the backstop, e.g. for a .dck or precon file with no commander section)
            String commanderProblem = commanderProblem(fspec, decks);
            if (commanderProblem != null) return error(commanderProblem);
            String bannedProblem = bannedProblem(fspec.format(), decks, specs, names, houseRules, practice);
            if (bannedProblem != null) return error(bannedProblem);
            // R35 review: AI rivals' precons / random decks never play a card banned since they were printed (a basic
            // land takes its place); with house rules on they play as printed
            if (!houseRules) for (int i = 1; i < decks.size(); i++) decks.set(i, HouseRules.legalForRival(fspec.format(), decks.get(i)));
            long t1 = System.currentTimeMillis();

            stopCurrent("A new game was started.");   // the decks are fine: a second start ends the old game first
            long t2 = System.currentTimeMillis();
            GameSession s = new GameSession(names, decks, fspec.isNew() ? fspec.baseType() : commander ? GameType.Commander : GameType.Constructed, seed, strongAi, aiThink);
            s.fspec = fspec;              // R10 formats
            s.setup = setup;              // R10 value pack: AI styles, starting life, AI mulligans; 0.3.4: spread attacks
            s.specs = specs;              // 0.3.3: a rematch reads saved decks again
            s.humanSpec = specs.get(0);   // R10: which deck the win-loss record is filed under
            s.practice = practice;        // R10 goldfish: practice games are never recorded; Reset starts the next game at once
            s.watch = watch;              // R18 watch: never recorded either (not your game)
            s.houseRules = houseRules;    // 2026-12-17: a rematch with a new deck is checked the same way
            s.open();   // the WebSocket port; the game itself starts once the client has joined seat 1
            game = s;
            // QA3 N2: where the time goes between "Start game" and the seat being open (stderr, for diagnosis)
            System.err.println("App game start: decks " + (t1 - t0) + " ms, ending the old game " + (t2 - t1)
                    + " ms, opening the seat " + (System.currentTimeMillis() - t2) + " ms");
            JsonObject out = new JsonObject();
            out.addProperty("ok", true);
            out.addProperty("ws", "ws://" + WS_HOST + ":" + wsPort + "/");
            out.addProperty("seat", 1);
            out.add("players", s.playersJson());
            out.addProperty("seed", seed);
            if (practice) out.addProperty("practice", true);   // R10 goldfish
            if (watch) out.addProperty("watch", true);   // R18 watch
            if (houseRules) {   // 2026-12-17
                out.addProperty("houseRules", true);
                List<String> b = HouseRules.banned(fspec.format(), decks.get(0));
                if (!b.isEmpty()) out.addProperty("bannedWarning", HouseRules.warning(b));
            }
            out.addProperty("format", fspec.isNew() ? fspec.id() : commander ? "commander" : "constructed");   // R10 formats: "brawl", "commander+planechase"...
            out.addProperty("formatLabel", fspec.label());
            return out;
        } catch (Throwable e) {
            return error(e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    /**
     * 2026-12-18 owner: why a game in a format played with commanders (Commander, Brawl, Oathbreaker...) may not start
     * with seat 1's deck (yours, or your AI's when watching), or null: the deck has no commander.
     */
    static String commanderProblem(Formats.Spec fspec, List<Deck> decks) {
        if (fspec == null || !fspec.commanderDecks() || decks.isEmpty() || decks.get(0) == null) return null;
        if (!decks.get(0).getCommanders().isEmpty()) return null;
        return "Your deck has no commander, so this " + fspec.label() + " game cannot start. Pick one in Play setup"
                + " (the Commander box under your list), or mark it in the list (*CMDR*, or a \"Commander\" line above it).";
    }

    /**
     * 2026-12-17 house rules: why these decks may not start, or null. Seat 1 (you) may hold banned cards only with the
     * house rule; a rival's list from your files or pasted by you never (precons / random decks: unchanged).
     */
    static String bannedProblem(String format, List<Deck> decks, List<JsonElement> specs, List<String> names, boolean houseRules, boolean practice) {
        if (decks.isEmpty()) return null;
        List<String> mine = HouseRules.banned(format, decks.get(0));
        if (!mine.isEmpty() && !houseRules) return HouseRules.refusal("Your deck", mine);
        if (practice) return null;   // the practice dummy has no real deck
        for (int i = 1; i < decks.size() && i < specs.size(); i++) {
            if (!HouseRules.ownList(specs.get(i))) continue;
            List<String> b = HouseRules.banned(format, decks.get(i));
            if (!b.isEmpty()) return HouseRules.rivalRefusal(names.get(i), b);
        }
        return null;
    }

    /** R22 gamestart: what the table says when a game stops because of an error (GameSession.error), in words. */
    static String failText(String error) {
        String e = error == null || error.isBlank() ? "" : error.trim();
        if (e.contains("OutOfMemoryError"))   // the most likely failure on a phone: say it in words
            return "This game ran out of memory on this " + (Platform.ANDROID ? "device" : "computer") + " (the board grew too big for it)"
                    + " and had to stop. Please start a new game; fewer opponents use less memory.";
        if (e.length() > 300) e = e.substring(0, 300) + "...";
        return "This game stopped because of an error" + (e.isEmpty() ? "" : " (" + e + ")") + ". Please start a new game.";
    }

    /** R10 formats: a seat's deck; random decks in Brawl / Oathbreaker are generated by Forge (no precons exist). */
    Deck resolveFor(Formats.Spec fspec, JsonElement spec, Random random, String seatName) throws IOException {
        return resolveFor(fspec, spec, random, seatName, null);
    }

    /** The same, remembering the precons already at this table in {@code taken} (2026-12-18 QA M2). */
    Deck resolveFor(Formats.Spec fspec, JsonElement spec, Random random, String seatName, java.util.Set<String> taken) throws IOException {
        if (fspec != null && fspec.generatesDecks() && Formats.isRandom(spec)) return Formats.randomDeck(fspec, seatName);
        return resolveDeck(spec, fspec == null || fspec.commanderDecks(), random, seatName, taken);
    }

    JsonObject status() {
        JsonObject o = new JsonObject();
        o.addProperty("ready", LiveGame.forgeReady());
        GameSession s = game;
        // QA #10/#25: "running" = a game is in progress (waiting for you to join, or being played). A finished game
        // (status "over": the result is shown, a rematch is possible) is NOT running; "over" + "winner" say how it
        // ended. "session" = the game socket is still open (Rejoin works: look at the board / rematch).
        // 0.3.3: both read once, and again when the status changed in between: a rematch that starts at that moment clears the
        // result, and the answer was neither running nor over (a table that reconnects then says "The game was stopped.")
        String st;
        JsonObject last;
        do {
            st = s == null ? "none" : s.status;
            last = s == null ? null : s.lastResult;
        } while (s != null && !st.equals(s.status));
        boolean inProgress = s != null && s.running() && (st.equals("playing") || st.equals("waiting") || st.equals("starting"));
        o.addProperty("running", inProgress);
        o.addProperty("over", s != null && st.equals("over") && last != null);
        o.addProperty("session", s != null && s.running());
        if (s == null) {
            o.addProperty("status", "none");
            return o;
        }
        o.addProperty("status", st);
        Game g = s.human == null ? null : s.human.game;
        o.add("players", s.playersJson(g));
        // QA R2-11 / R2-5: your own seat, kept on the server: out of the game (and why), and this game's counters.
        Decider d = s.human == null ? null : Decider.forChannel(s.human);
        if (d != null && d.player() != null && d.game() != null && d.game() == g) {
            JsonObject you = d.counters();
            forge.game.player.Player me = d.player();
            boolean out = d.hasConceded();
            you.addProperty("out", out);
            if (out) {
                String reason = ViewJson.lossReason(me);
                you.addProperty("reason", reason != null ? reason : "Conceded");
            }
            you.addProperty("elapsedMs", Math.max(0, (s.endedAt > s.gameStartedAt ? s.endedAt : System.currentTimeMillis()) - s.gameStartedAt));
            o.add("you", you);
        }
        o.addProperty("startedAt", s.gameStartedAt);       // the current (or last) game, rematches included
        o.addProperty("sessionStartedAt", s.startedAt);    // the first game of this session
        if (g != null && inProgress) {
            try { o.addProperty("turn", g.getPhaseHandler().getTurn()); } catch (RuntimeException e) { /* game changing */ }
        }
        if (last != null && st.equals("over")) {   // "winner" only for the game that just ended
            JsonElement w = last.get("winner");
            // 0.3.3 (D219: "Ally won" for a team win): you when you are among the winners, and everyone who won
            List<String> won = winners(last);
            o.addProperty("winner", !s.watch && won.contains(s.names.get(0)) ? s.names.get(0) : w == null || w.isJsonNull() ? null : w.getAsString());
            JsonArray wa = new JsonArray();
            won.forEach(wa::add);
            o.add("winners", wa);
            if (last.has("draw")) o.add("draw", last.get("draw"));
            if (last.has("stuck")) o.add("stuck", last.get("stuck"));   // 0.3.3 (E-1): stopped because of a player who left
            if (last.has("turns")) o.add("turns", last.get("turns"));
            o.addProperty("endedAt", s.endedAt);
        }
        o.addProperty("ws", "ws://" + WS_HOST + ":" + wsPort + "/");
        o.addProperty("seat", 1);
        o.addProperty("games", s.gamesPlayed);
        if (s.practice) o.addProperty("practice", true);   // R10 goldfish
        if (s.watch) o.addProperty("watch", true);   // R18 watch: a game you are watching (Forge's AI plays every seat)
        if (s.houseRules) o.addProperty("houseRules", true);   // 2026-12-17: "Allow banned cards" in this game
        if (last != null) o.add("lastResult", last);
        if (s.error != null) o.addProperty("error", s.error);
        if (s.error != null) o.addProperty("errorText", failText(s.error));   // R22 gamestart: what the table shows, in words
        return o;
    }

    synchronized JsonObject stop() {
        return stop("The game was ended from the app.");
    }

    // ------------------------------------------------------------------ R10: play with friends (OnlineHost)

    private volatile OnlineHost online;
    private int onlinePort = -1;
    private String onlineBind = "0.0.0.0", onlineRelay = null;

    /** TesterServer flags --online-port (default: game port + 1), --online-bind (default 0.0.0.0), --relay (default release.properties). */
    void configureOnline(int port, String bind, String relay) {
        onlinePort = port;
        if (bind != null && !bind.isBlank()) onlineBind = bind.trim();
        onlineRelay = relay;
    }

    /** 2026-12-17: the answer of every /api/online/ route in the public build (online=off). */
    static JsonObject onlineDisabled() {
        JsonObject o = error("Play with friends is not in this version of Proliferate yet: it is being tested and will come in a free update.");
        o.addProperty("disabled", true);
        o.addProperty("online", false);
        return o;
    }

    synchronized OnlineHost online() {
        // 2026-12-17: never in the public build (the route above answers "disabled"; this guards any other caller)
        if (!Release.onlineEnabled()) throw new IllegalStateException("online play is off in this build");
        if (online == null) online = new OnlineHost(this, onlinePort > 0 ? onlinePort : wsPort + 1, onlineBind, onlineRelay);
        return online;
    }

    int wsPort() { return wsPort; }

    /** bridge/web/app (OnlineHost serves a few static table files from it to friends' plain browsers). */
    Path appDir() { return appDir; }

    /**
     * R10 play with friends: a game with several human seats (OnlineHost starts it from its lobby). names / decks in seat
     * order; seat 1 is the host's own table on this computer (ws://127.0.0.1:wsPort/, as for /api/game/start); tokens.get(i)
     * != null = a friend's seat, joined only with that token (through OnlineHost's guest connection); null = Forge's AI.
     */
    synchronized JsonObject startOnline(List<String> names, List<Deck> decks, List<String> tokens, boolean commander,
                                        boolean strongAi, int aiThink) {
        return startOnline(names, decks, tokens, commander, strongAi, aiThink, false);
    }

    /** 2026-12-17: houseRules = the host's "Allow banned cards" (OnlineHost checked every human deck already). */
    synchronized JsonObject startOnline(List<String> names, List<Deck> decks, List<String> tokens, boolean commander,
                                        boolean strongAi, int aiThink, boolean houseRules) {
        try {
            LiveGame.initForge();
            long seed = new Random().nextLong();
            stopCurrent("A new game was started.");
            GameSession s = new GameSession(names, decks, commander ? GameType.Commander : GameType.Constructed, seed, strongAi, aiThink, tokens);
            if (houseRules) s.setup = AiStyles.Setup.NONE.withHouseRules(true);   // log line, chip, records tagged
            s.houseRules = houseRules;
            s.open();
            game = s;
            JsonObject out = new JsonObject();
            out.addProperty("ok", true);
            out.addProperty("ws", "ws://" + WS_HOST + ":" + wsPort + "/");
            out.addProperty("seat", 1);
            out.add("players", s.playersJson());
            out.addProperty("format", commander ? "commander" : "constructed");
            if (houseRules) out.addProperty("houseRules", true);
            return out;
        } catch (Throwable e) {
            return error(e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    /** R10: true while the current game is still the one these seat tokens belong to (OnlineHost's guests). */
    boolean gameHasToken(String token) {
        GameSession s = game;
        return s != null && s.running() && s.tokens != null && token != null && s.tokens.contains(token);
    }

    /** R15 live-friends (M4): the host removes a friend mid-game: that seat concedes (WebSocketServer.forfeit). */
    boolean forfeitSeat(String token, String reason) {
        GameSession s = game;
        WebSocketServer w = s == null ? null : s.ws;
        return gameHasToken(token) && w != null && w.forfeit(token, reason);
    }

    /** reason = what connected clients are told ({"type":"ended","reason":...}) before the game socket closes. */
    synchronized JsonObject stop(String reason) {
        boolean was = game != null && game.running();
        stopCurrent(reason);
        JsonObject o = new JsonObject();
        o.addProperty("ok", true);
        o.addProperty("stopped", was);
        return o;
    }

    private void stopCurrent(String reason) {
        if (game != null) game.stop(reason);
    }

    private static String uniqueName(String name, List<String> taken) {
        String n = name;
        for (int i = 2; taken.contains(n); i++) n = name + " (" + i + ")";
        return n;
    }

    /** One live game (and its rematches) with its own WebSocket server on 127.0.0.1:7779. */
    private final class GameSession {
        final List<String> names;
        List<Deck> decks;
        final GameType format;
        final long seed;
        final boolean strongAi;
        final int aiThink;
        final long startedAt = System.currentTimeMillis();
        volatile long gameStartedAt = startedAt, endedAt = 0;
        volatile String status = "starting";   // waiting (for the client) / playing / over (waiting for newGame) / stopped / failed
        volatile JsonObject lastResult;
        volatile String error;
        volatile int gamesPlayed = 0;
        volatile boolean stopped = false;
        WebSocketServer ws;
        StoppableChannel human;
        Thread runner;
        /** R10 value pack: game-start options, seat 1's deck spec (for records), you were out before a stop. */
        volatile AiStyles.Setup setup = AiStyles.Setup.NONE;
        volatile JsonElement humanSpec;
        /** 0.3.3: what each seat's deck was started from, seat 1 first (null = not kept: play with friends). */
        volatile List<JsonElement> specs;
        volatile boolean outBeforeStop;
        /** R10 goldfish: a Practice (goldfish) session: never filed in the records; a sandbox Reset starts the next game. */
        volatile boolean practice;
        /** R18 watch: Forge's AI plays seat 1 as well; the client only watches (WatchMode). Never recorded. */
        volatile boolean watch;
        /** 2026-12-17: "Allow banned cards" (house rules) for this session's games (setup.houseRules says the same). */
        volatile boolean houseRules;
        /** R10 formats: the format and variant (Formats.Spec); null = plain Commander/Constructed. */
        volatile Formats.Spec fspec;
        /** R10 play with friends: per seat, the friend's seat token (null = AI; seat 1 = you); null list = no friends. */
        final List<String> tokens;
        /** R10: per seat, the friend's channel (null = AI or you). */
        final List<StoppableChannel> remotes = new ArrayList<>();

        GameSession(List<String> names, List<Deck> decks, GameType format, long seed, boolean strongAi, int aiThink) {
            this(names, decks, format, seed, strongAi, aiThink, null);
        }

        GameSession(List<String> names, List<Deck> decks, GameType format, long seed, boolean strongAi, int aiThink, List<String> tokens) {
            this.tokens = tokens;
            this.names = names;
            this.decks = decks;
            this.format = format;
            this.seed = seed;
            this.strongAi = strongAi;
            this.aiThink = aiThink;
        }

        boolean running() { return !stopped && runner != null && runner.isAlive(); }

        /** Seat i + 1 is played by a person: you, or a friend (R10). */
        boolean person(int i) { return i == 0 ? !watch : tokens != null && i < tokens.size() && tokens.get(i) != null; }

        JsonArray playersJson() { return playersJson(null); }

        /** g = the game being played (or just ended): each seat also gets "out" (+ "lostBecause") from it. */
        JsonArray playersJson(Game g) {
            JsonArray a = new JsonArray();
            for (int i = 0; i < names.size(); i++) {
                JsonObject p = new JsonObject();
                p.addProperty("seat", i + 1);
                p.addProperty("name", names.get(i));
                p.addProperty("deck", decks.get(i).getName());
                boolean friend = tokens != null && i > 0 && i < tokens.size() && tokens.get(i) != null;
                p.addProperty("ai", (i > 0 || watch) && !friend);   // R18 watch: seat 1 is an AI too
                if (friend) p.addProperty("friend", true);   // R10: a friend's seat (play with friends)
                if (g != null) {
                    try {
                        for (forge.game.player.Player pl : g.getRegisteredPlayers()) {
                            if (!pl.getName().equals(names.get(i))) continue;
                            p.addProperty("out", pl.hasLost());
                            if (pl.hasLost()) p.addProperty("lostBecause", ViewJson.lossReason(pl));
                        }
                    } catch (RuntimeException e) {
                        // the game is changing right now: leave "out" away
                    }
                }
                a.add(p);
            }
            return a;
        }

        /** Bind the WebSocket port (waiting a little for the last game's port to be released) and start the runner. */
        void open() throws Exception {
            Exception last = null;
            for (int attempt = 0; attempt < 40; attempt++) {
                if (portFree()) {
                    WebSocketServer s = new WebSocketServer(WS_HOST, wsPort);
                    if (Files.exists(windowPage)) s.setPage(windowPage);   // also turns on /play and /pic on this port
                    for (Path d : picDirs) s.addPicDir(d);
                    Channel seat = s.seat(1, names.get(0));
                    remotes.clear();
                    remotes.add(null);
                    for (int i = 1; i < names.size(); i++) {   // R10: friends' seats, each joined only with its token
                        String tok = tokens != null && i < tokens.size() ? tokens.get(i) : null;
                        remotes.add(tok == null ? null : new StoppableChannel(s.seat(i + 1, names.get(i), tok)));
                    }
                    // 0.3.3: alone against the AI nobody is waiting, so the game waits for you (10 years = no limit; it conceded after 5 minutes away)
                    s.setGraceSeconds(tokens != null ? OnlineHost.GRACE_SECONDS : 10L * 365 * 24 * 3600);
                    try {
                        s.start();
                        ws = s;
                        human = new StoppableChannel(seat);
                        for (StoppableChannel r : remotes) if (r != null) r.host = human;
                        if (watch) WatchMode.register(human);   // R18 watch: before the runner starts (LiveGame reads it)
                        break;
                    } catch (Exception e) {
                        last = e;
                        s.stop();
                    }
                }
                Thread.sleep(250);
            }
            if (ws == null) throw new IOException("port " + wsPort + " is busy" + (last == null ? "" : ": " + last));
            status = "waiting";
            runner = new Thread(this::run, "app-game");
            runner.setDaemon(true);
            runner.start();
        }

        private boolean portFree() {
            return listenPortFree(WS_HOST, wsPort);
        }

        private void run() {
            try {
                // the client joins seat 1 (a decision sent before that would be lost); R10: friends get a minute more
                if (tokens == null) ws.awaitAllSeats();
                else ws.awaitSeats(1, OnlineHost.JOIN_WAIT_MS);
                for (int n = 1; !stopped; n++) {
                    status = "playing";
                    lastResult = null;   // 0.3.3: the last game's result is not this one's (a rematch that is stopped or fails); after the status, so "over" always has one
                    gameStartedAt = System.currentTimeMillis();
                    List<LiveGame.Seat> seats = new ArrayList<>();
                    seats.add(new LiveGame.Seat(names.get(0), decks.get(0).getName(), human, decks.get(0)));
                    for (int i = 1; i < names.size(); i++) seats.add(new LiveGame.Seat(names.get(i), decks.get(i).getName(), i < remotes.size() ? remotes.get(i) : null, decks.get(i)));
                    JsonObject result = LiveGame.play(myDecks.getPath(), seats, seed + n - 1, null, format, 0, 0,
                            new Shortcuts.Options(false, false, aiThink, strongAi), setup, fspec);   // R10 formats: fspec
                    gamesPlayed = n;
                    JsonObject shown = result.deepCopy();
                    shown.remove("stats");
                    lastResult = shown;
                    List<String> deckNames = new ArrayList<>();   // R10 value pack: file the game in records.json
                    for (Deck dk : decks) deckNames.add(dk.getName());
                    // R18 watch: a watched game is not yours: never recorded
                    if (!practice && !watch) value.recordGame(names, deckNames, humanSpec, fspec != null ? fspec.commanderDecks() : format == GameType.Commander, result, seed + n - 1, setup,
                            stopped, outBeforeStop, gameStartedAt);
                    endedAt = System.currentTimeMillis();
                    if (stopped) break;
                    if (practice && result.has("practiceReset")) continue;   // R10 goldfish: Reset = the same deck reshuffled, now
                    status = "over";
                    if (!waitForNewGame()) break;
                }
            } catch (InterruptedException e) {
                // stopped while waiting for the client
            } catch (Throwable e) {
                if (!stopped) {
                    error = e.getMessage() == null ? e.toString() : e.getMessage();
                    status = "failed";
                    System.err.println("App game failed: " + error);
                }
            } finally {
                if (!"failed".equals(status)) status = stopped ? "stopped" : "over";
                if (!stopped) {   // the game thread ended by itself (failure): release the port
                    stopped = true;
                    // R22 gamestart: the table says why in words ({"type":"ended","reason"} + close 4001), not just
                    // "The game was stopped." after its reconnect attempts
                    ws.stop("failed".equals(status) ? failText(error) : null);
                }
            }
        }

        /**
         * Rematch, as LiveGame's own server does it (PROTOCOL.md): "waiting", then {"type":"newGame"} with optional
         * "decks" (one per seat, in seat order; each a deck object or a spec string). False = stopped.
         */
        private boolean waitForNewGame() {
            JsonObject hint = new JsonObject();
            hint.addProperty("type", "waiting");
            hint.addProperty("text", "Send {\"type\":\"newGame\"} to play again (optional \"decks\":[one per seat])");
            human.send(hint);
            while (!stopped) {
                JsonObject m = human.receive();
                if (stopped) return false;
                if (m == null) continue;   // the client left; it can rejoin with its token
                String type = m.has("type") ? m.get("type").getAsString() : "";
                if (type.equals("lookup")) {
                    human.send(CardLookup.answer(m));
                    continue;
                }
                if (!type.equals("newGame")) continue;
                try {
                    List<Deck> next = new ArrayList<>(decks);
                    if (m.has("decks")) {
                        JsonArray ds = m.getAsJsonArray("decks");
                        Random random = new Random();
                        for (int i = 0; i < ds.size() && i < names.size(); i++) {
                            if (!ds.get(i).isJsonNull()) next.set(i, fspec != null ? resolveFor(fspec, ds.get(i), random, names.get(i))   // R10 formats
                                    : resolveDeck(ds.get(i), format == GameType.Commander, random, names.get(i)));
                        }
                        // 2026-12-17: a rematch with new decks is checked like a start (house rules: your deck only)
                        List<JsonElement> nspecs = new ArrayList<>();
                        for (int i = 0; i < names.size(); i++) nspecs.add(i < ds.size() ? ds.get(i) : JsonNull.INSTANCE);
                        String fmt = fspec != null ? fspec.format() : format == GameType.Commander ? "commander" : "constructed";
                        String bp = bannedProblem(fmt, next, nspecs, names, houseRules, practice);
                        if (bp != null) throw new IllegalArgumentException(bp);
                        if (ds.size() > 0 && !ds.get(0).isJsonNull()) humanSpec = ds.get(0);   // R10: records follow your new deck
                        if (specs != null) {   // 0.3.3: the next plain rematch reads these decks again, not the first ones
                            List<JsonElement> now = new ArrayList<>(specs);
                            for (int i = 0; i < ds.size() && i < now.size(); i++) if (!ds.get(i).isJsonNull()) now.set(i, ds.get(i));
                            specs = now;
                        }
                    } else {
                        readDeckFiles(next);
                    }
                    human.game = null;   // 0.3.3: the finished game goes with its decks (its log would list the new ones, before the rematch began)
                    decks = next;
                    return true;
                } catch (Exception e) {
                    JsonObject err = new JsonObject();
                    err.addProperty("type", "error");
                    err.addProperty("error", e.getMessage());
                    human.send(err);
                }
            }
            return false;
        }

        /**
         * 0.3.3: a deck picked from your files (yours or a rival's) is played as it is now, not as it was when the first game started.
         * Throws, in words, when it is gone, can't be read, has no commander or holds a banned card, or was changed and is
         * not legal (Play setup asks about that); a deck nobody changed plays as before, and so does a pasted list.
         * Your own deck that is gone (deleted or renamed meanwhile) or can't be read right now plays on as you just had it.
         */
        private void readDeckFiles(List<Deck> next) throws IOException {
            if (specs == null || practice) return;
            for (int i = 0; i < names.size() && i < specs.size(); i++) {
                JsonElement sp = specs.get(i);
                if (sp == null || !sp.isJsonObject() || !sp.getAsJsonObject().has("file")) continue;
                if (i == 0) {
                    String n = sp.getAsJsonObject().get("file").getAsString().trim();
                    File f = new File(myDecks, n);
                    if (!f.isFile() && !n.contains(".")) f = new File(myDecks, n + ".txt");
                    if (!f.isFile() || f.length() == 0) continue;
                }
                String whose = "You".equals(names.get(i)) ? "Your deck" : names.get(i) + "'s deck";
                boolean allow = i == 0 && houseRules;   // house rules cover your own deck only
                String noCommander = whose + " has no commander any more. Pick one in the Deck Lab and save the deck.";
                Deck d;
                try {
                    d = resolveFor(fspec, sp, new Random(), names.get(i));
                } catch (IllegalArgumentException e) {   // the import refuses such a list first, in its own words
                    String why = String.valueOf(e.getMessage());
                    if (i == 0 && (why.contains("could not read")   // locked while it syncs, or only empty lines so far
                            || why.contains("no cards in the deck yet") && (why.contains("no commander:") || fspec != null && !fspec.commanderDecks()))) continue;
                    throw String.valueOf(e.getMessage()).contains(": no commander:") ? new IllegalArgumentException(noCommander) : e;
                } catch (IOException e) {
                    if (i == 0) continue;
                    throw e;
                }
                if (fspec != null && fspec.commanderDecks() && d.getCommanders().isEmpty()) throw new IllegalArgumentException(noCommander);
                String fmt = fspec != null ? fspec.format() : format == GameType.Commander ? "commander" : "constructed";
                List<String> b = HouseRules.banned(fmt, d);
                if (!b.isEmpty() && !allow) throw new IllegalArgumentException(i == 0 ? HouseRules.refusal(whose, b).replace("Allow banned cards", "Allow banned cards in Play setup") : HouseRules.rivalRefusal(names.get(i), b));
                if (cardsOf(d).equals(cardsOf(next.get(i)))) { next.set(i, d); continue; }   // maybe another printing
                String no = Formats.legality(fmt, d, allow);
                if (no != null) throw new IllegalArgumentException(whose + " was changed and is not legal now: it " + no.trim().replaceAll(":\\s*\\n+\\s*", ": ").replaceAll("\\s*\\n+\\s*", ", ")
                        + ". Go to Play setup to change it or play it anyway.");
                next.set(i, d);
            }
        }

        /** Every card of a deck with its count, per section. */
        private static Map<String, Integer> cardsOf(Deck d) {
            Map<String, Integer> m = new java.util.TreeMap<>();
            for (Map.Entry<forge.deck.DeckSection, forge.deck.CardPool> s : d)
                for (Map.Entry<forge.item.PaperCard, Integer> c : s.getValue()) m.merge(s.getKey() + "|" + c.getKey().getName(), c.getValue(), Integer::sum);
            return m;
        }

        /** R10 value pack: seat 1 has lost or conceded in the game being played (before any stop). */
        private boolean humanOut() {
            try {
                Decider d = human == null ? null : Decider.forChannel(human);
                if (d == null || d.player() == null || d.inSubgame()) return false;
                return d.hasConceded() || d.player().hasLost() || !stopped && human.takeConcede() != null;   // 0.3.3 (J-2): conceded, and the game hasn't read it yet
            } catch (RuntimeException e) {
                return false;
            }
        }

        /**
         * Concede for the human seat, end the game, close the WebSocket server (port free again).
         * The game is ended on Forge's own game thread (StoppableChannel.send, at the next update): ending it from
         * this thread could deadlock (Game lock here, Decider lock on the game thread, each waiting for the other).
         */
        void stop(String reason) {
            if (stopped && (runner == null || !runner.isAlive())) return;
            outBeforeStop = humanOut();   // R10 value pack: you had lost or conceded already = the game still counts
            stopped = true;
            if (human != null) WatchMode.leave(human);   // R18 watch: a paused or pacing watch game ends at once
            if (human != null) GamePause.release(human);   // R19 pause: a paused game goes on at once, so it can end
            human.stopNow();   // a waiting receive() returns at once: the Decider concedes for you
            for (StoppableChannel r : remotes) if (r != null) r.stopNow();   // R10: friends' seats too
            if (runner != null) {
                if ("waiting".equals(status)) runner.interrupt();   // still waiting for the client to join
                // QA3 N2: wait at most 3 s for Forge to wind the old game down. A game you were only watching (you
                // are out, the AIs play on) can take longer to reach its next check; it is already marked stopped
                // (your seat answers "concede", nothing more is sent, Forge ends it at its next update), so it may
                // finish in the background while the new game's seat opens at once.
                try { runner.join(3000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                if (runner.isAlive()) System.err.println("App game: the old game is still ending after 3 s; it finishes in the background");
            }
            ws.stop(reason);   // QA R2-12: connected clients get {"type":"ended","reason":...} before the socket closes
            status = "stopped";
            if (runner != null && runner.isAlive()) {   // still ending (see above): make sure Forge ends it soon
                Game g = human.game;
                Thread nudge = new Thread(() -> {
                    try {
                        runner.join(20000);
                        if (runner.isAlive() && g != null && !g.isGameOver()) {
                            System.err.println("App game: ending the old game from outside after 20 s");
                            human.end(g);
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }, "app-game-ender");
                nudge.setDaemon(true);
                nudge.start();
            }
            for (int i = 0; i < 40 && !portFree(); i++) {   // Netty closes the port shortly after stop()
                try { Thread.sleep(100); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
            }
        }
    }

    /**
     * The human seat's channel with a stop switch. It also notes which game it is talking about: ViewJson
     * remembers (per thread) the game it last described, and every state sent to the seat was built just before.
     */
    private static final class StoppableChannel implements Channel {
        private static final JsonObject CONCEDE = JsonParser.parseString("{\"concede\":true}").getAsJsonObject();
        private final Channel inner;
        private volatile boolean stopped = false;
        private volatile Thread waiting;
        volatile Game game;

        StoppableChannel(Channel inner) { this.inner = inner; }

        @Override
        public void onSettings(java.util.function.Consumer<JsonObject> sink) { inner.onSettings(sink); }   // R15 table-polish (LO-14)

        @Override
        public void send(JsonObject message) {
            if (message.has("state")) {
                Game g = ViewJson.lastViewedGame();
                if (g != null) game = g;
                // stopped: end the game here, on the thread that runs it (see GameSession.stop)
                if (stopped && g != null && !g.isGameOver()) end(g);
            }
            if (!stopped) inner.send(message);
        }

        volatile StoppableChannel host;   // a friend's seat: the seat of whoever may stop the game (null = this one)

        /** 0.3.3 (J-1): the stop ends the game: whoever stopped it is out before a winner is named (it named you, or your ally). */
        void end(Game g) {
            Decider d = Decider.forChannel(host == null ? this : host);
            if (d != null) d.outBeforeTheEnd(g);
            g.setGameOver(forge.game.GameEndReason.Draw);
        }

        /**
         * What this seat answers after the stop: it concedes. A friend's seat ends the game first, with whoever stopped it out: the friend
         * conceded instead, and My stats filed a win for you. (Not "game": a friend may not have been sent a board yet.)
         */
        private JsonObject left() {
            Decider d = host == null ? null : Decider.forChannel(host);
            Game g = d == null ? null : d.game();
            if (g != null && !g.isGameOver()) end(g);
            return CONCEDE.deepCopy();
        }

        @Override
        public JsonObject takeConcede() { return stopped ? left() : inner.takeConcede(); }   // 0.3.3 (J-2)

        @Override
        public JsonObject takeSaid() { return stopped ? left() : inner.takeSaid(); }   // 0.3.3 (J-1)

        @Override
        public JsonObject receive() {
            if (stopped) return left();
            waiting = Thread.currentThread();
            try {
                if (stopped) return left();
                JsonObject m = inner.receive();
                return stopped ? left() : m;
            } finally {
                waiting = null;
                Thread.interrupted();   // don't leave a stop's interrupt on Forge's game thread
            }
        }

        void stopNow() {
            stopped = true;
            Thread t = waiting;
            if (t != null) t.interrupt();   // WebSocketServer's seat answers null (= concede) when interrupted
        }
    }

    // ------------------------------------------------------------------ Round 9: settings mirror

    /**
     * Round 9: the app keeps its settings in the page's localStorage, which belongs to one browser profile. The app window
     * now opens in its own profile (so Edge's autoplay switch applies and the music starts without a click), so the
     * settings are mirrored here: common/prefsync.js copies them in when a profile has none, and sends every change.
     * File: {"version":1,"savedAt":ms,"keys":{"<localStorage key>":"<raw string value>",...}}. Only the app's own keys
     * (KEY_OK) are accepted. Each write goes to prefs.json.tmp and is moved over prefs.json; the previous file is kept
     * as prefs.json.bak. Caps: body MAX_BODY, file MAX_FILE, value MAX_VALUE.
     */
    static final class Prefs {
        static final int MAX_BODY = 2 * 1024 * 1024, MAX_FILE = 2 * 1024 * 1024, MAX_VALUE = 512 * 1024, MAX_KEYS = 400;
        static final java.util.regex.Pattern KEY_OK =
                java.util.regex.Pattern.compile("(app|play|stackwise|tw|updates)\\.[A-Za-z0-9_.\\-]{1,100}");
        final Path file;

        Prefs(Path file) { this.file = file.toAbsolutePath().normalize(); }

        /** The app's own settings key (same rule as prefsync.js: prefixes app. play. stackwise. tw. updates.). */
        static boolean keyOk(String k) { return k != null && KEY_OK.matcher(k).matches(); }

        synchronized JsonObject get() {
            JsonObject out = new JsonObject();
            out.addProperty("ok", true);
            JsonObject stored = read();
            out.addProperty("exists", stored != null);
            out.add("keys", stored != null && stored.has("keys") && stored.get("keys").isJsonObject() ? stored.getAsJsonObject("keys") : new JsonObject());
            if (stored != null && stored.has("savedAt")) out.add("savedAt", stored.get("savedAt"));
            out.addProperty("file", file.toString());
            return out;
        }

        /** Merge {"set":{...},"remove":[...]} into the file. */
        synchronized JsonObject update(byte[] raw) throws IOException {
            if (raw.length > MAX_BODY) return error("prefs too large");
            JsonObject req;
            try {
                req = JsonParser.parseString(new String(raw, StandardCharsets.UTF_8)).getAsJsonObject();
            } catch (RuntimeException bad) {
                return error("the body must be a JSON object");
            }
            JsonObject stored = read();
            JsonObject keys = stored != null && stored.has("keys") && stored.get("keys").isJsonObject() ? stored.getAsJsonObject("keys").deepCopy() : new JsonObject();
            int changed = 0, skipped = 0;
            if (req.has("set") && req.get("set").isJsonObject()) {
                for (var e : req.getAsJsonObject("set").entrySet()) {
                    JsonElement v = e.getValue();
                    if (!keyOk(e.getKey()) || v == null || !v.isJsonPrimitive() || !v.getAsJsonPrimitive().isString()
                            || v.getAsString().length() > MAX_VALUE) { skipped++; continue; }
                    if (!v.equals(keys.get(e.getKey()))) { keys.add(e.getKey(), v); changed++; }
                }
            }
            if (req.has("remove") && req.get("remove").isJsonArray()) {
                for (JsonElement k : req.getAsJsonArray("remove")) {
                    if (k.isJsonPrimitive() && keys.has(k.getAsString())) { keys.remove(k.getAsString()); changed++; }
                }
            }
            if (keys.size() > MAX_KEYS) return error("too many prefs keys");
            JsonObject out = new JsonObject();
            out.addProperty("ok", true);
            out.addProperty("changed", changed);
            if (skipped > 0) out.addProperty("skipped", skipped);
            if (changed == 0 && stored != null) {   // nothing new: the file stays as it is
                if (stored.has("savedAt")) out.add("savedAt", stored.get("savedAt"));
                return out;
            }
            long now = Math.max(System.currentTimeMillis(), stored != null && stored.has("savedAt") ? stored.get("savedAt").getAsLong() + 1 : 0);
            JsonObject doc = new JsonObject();
            doc.addProperty("version", 1);
            doc.addProperty("savedAt", now);
            doc.add("keys", keys);
            byte[] bytes = DeckTester.GSON.toJson(doc).getBytes(StandardCharsets.UTF_8);
            if (bytes.length > MAX_FILE) return error("prefs too large");
            write(bytes);
            out.addProperty("savedAt", now);
            return out;
        }

        /** The stored document, or null when there is none (or it cannot be read: then the .bak is tried). */
        private JsonObject read() {
            for (Path p : List.of(file, file.resolveSibling(file.getFileName() + ".bak"))) {
                try {
                    if (!Files.isRegularFile(p)) continue;
                    JsonElement e = JsonParser.parseString(Files.readString(p, StandardCharsets.UTF_8));
                    if (e.isJsonObject()) return e.getAsJsonObject();
                } catch (Exception bad) {
                    System.err.println("Prefs: could not read " + p + ": " + bad);
                }
            }
            return null;
        }

        private void write(byte[] bytes) throws IOException {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.write(tmp, bytes);
            if (Files.isRegularFile(file)) {
                Files.copy(file, file.resolveSibling(file.getFileName() + ".bak"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            try {
                Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    static JsonObject error(String text) {
        JsonObject o = new JsonObject();
        o.addProperty("ok", false);
        o.addProperty("error", text);
        return o;
    }

    private static String str(JsonObject o, String field) {
        return o.has(field) && !o.get(field).isJsonNull() ? o.get(field).getAsString() : "";
    }

    static String query(HttpCall ex, String name) {
        String q = ex.getRequestURI().getRawQuery();
        if (q == null) return "";
        for (String part : q.split("&")) {
            int eq = part.indexOf('=');
            String k = eq < 0 ? part : part.substring(0, eq);
            if (URLDecoder.decode(k, StandardCharsets.UTF_8).equals(name)) {
                return eq < 0 ? "" : URLDecoder.decode(part.substring(eq + 1), StandardCharsets.UTF_8);
            }
        }
        return "";
    }

    private static JsonObject body(HttpCall ex) throws IOException {
        String text = new String(IoCompat.readAll(ex.getRequestBody()), StandardCharsets.UTF_8);   // R21 android: IoCompat (Android 8-12)
        if (text.isBlank()) return new JsonObject();
        JsonElement e;
        try {
            e = JsonParser.parseString(text);
        } catch (RuntimeException bad) {
            throw new IllegalArgumentException("the body is not valid JSON");
        }
        if (!e.isJsonObject()) throw new IllegalArgumentException("the body must be a JSON object");
        return e.getAsJsonObject();
    }

    private static void json(HttpCall ex, JsonObject o) throws IOException {
        send(ex, 200, "application/json; charset=utf-8", DeckTester.GSON.toJson(o).getBytes(StandardCharsets.UTF_8), "no-store");
    }

    private static void send(HttpCall ex, int code, String type, byte[] body, String cache) throws IOException {
        ex.getResponseHeaders().set("Content-Type", type);
        if (cache != null) ex.getResponseHeaders().set("Cache-Control", cache);
        ex.sendResponseHeaders(code, body.length == 0 ? -1 : body.length);
        if (body.length > 0) ex.getResponseBody().write(body);
        ex.close();
    }
}
