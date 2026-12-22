// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import forge.deck.Deck;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpServerCodec;
import io.netty.handler.codec.http.HttpVersion;
import io.netty.handler.codec.http.websocketx.CloseWebSocketFrame;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocketFrameAggregator;
import io.netty.handler.codec.http.websocketx.WebSocketServerProtocolHandler;

/**
 * R10 "Play with friends" (docs/MULTIPLAYER.md): the host side. One player's Proliferate hosts a room; friends join it
 * from their own Proliferate (or, on a home network, from a plain browser) with a short room code, pick their own deck,
 * and play in the host's game. Forge runs on the host's computer only; friends' seats are ordinary bridge seats of the
 * game's WebSocketServer, reached through this class.
 *
 * Security (the threat model is in docs/MULTIPLAYER.md):
 *  - The app's HTTP server (decks, settings, quit...) stays on 127.0.0.1 and never sees a friend. Friends only ever talk
 *    to this class's guest endpoint, which exists only while hosting is on: the home-network listener (bind:port,
 *    default 0.0.0.0:7780) and/or the outgoing relay link (tools/relay, no port forwarding).
 *  - The guest endpoint speaks only the lobby protocol and, once the game started, the game protocol for the friend's
 *    OWN seat: a WebSocket path /r/<room code> (the relay checks the code itself), then {"type":"join","token":...} with
 *    the per-seat token handed out in the lobby. Plain joins, other seats' tokens, "newGame", files, /api/* and /pic
 *    are refused. Each message is re-serialised from parsed JSON and forwarded to the game's own local socket.
 *  - Limits: 64 KB per message, deck text 32 KB / 300 lines / 250 cards, decks checked by Forge (unknown cards refused;
 *    format legality shown, or required with "strict"), message and join rate limits per connection and per address,
 *    at most MAX_GUEST_CONNS guest connections.
 *  - A plain browser on the home network may load the static table files (bridge/web/app/table, common, assets, join.html)
 *    from the listener; nothing else.
 *
 * Host API (127.0.0.1 only, through AppServer): GET /api/online/info, POST /api/online/host, GET /api/online/lobby,
 * POST /api/online/start | stop | kick | chat. Guest protocol: docs/MULTIPLAYER.md.
 */
final class OnlineHost {
    /** A friend whose connection drops may come back within this many seconds; after that the seat concedes. */
    static final long GRACE_SECONDS = 180;
    /** After the host's own table joined, how long the game waits for the friends' tables before it starts anyway. */
    static final long JOIN_WAIT_MS = 60_000;
    static final int MAX_FRAME = 64 * 1024, MAX_DECK_TEXT = 32 * 1024, MAX_DECK_LINES = 300, MAX_DECK_CARDS = 250;
    // R15 live-friends: 12 per address (was 8): a plain browser holds the lobby and table sockets plus up to 6 parallel
    // file requests, and a reconnect overlaps the old socket for a moment
    static final int MAX_GUEST_CONNS = 24, MAX_CONNS_PER_IP = 12, MAX_SEATS = 6, MAX_CHAT = 200;
    static final String CODE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final String[] AI_NAMES = {"Aria", "Bram", "Cyra", "Dorn", "Esme"};
    /**
     * R15 live-friends (M3): the lobby/guest protocol version. The friend's hello carries it as "v" (and its app version as
     * "app"); the lobby message carries the host's ("protocol", "app"). Different protocols can't play together: the friend
     * is refused with a clear "update" message (and lobby.js refuses a host with another protocol itself). Raise it
     * whenever a lobby or guest message changes in a way an older side would misread.
     */
    static final int PROTOCOL = 1;
    /** R15 live-friends (M4): a friend deciding for longer than this is shown as idle (host lobby, tables). */
    static final long IDLE_WARN_SECONDS = 120;

    private final AppServer app;
    private final int lanPort;
    private final String bind, relayFlag;
    private final SecureRandom rnd = new SecureRandom();
    private final Net.Client http = Net.client(Duration.ofSeconds(8), false);   // R21 android: Net (was java.net.http; JDK or Netty WebSockets)
    private volatile Room room;   // null = not hosting
    /** R16 upnp: asks the home router to forward the friends' port ("Let friends join over the internet"). */
    final Upnp upnp = new Upnp();

    OnlineHost(AppServer app, int lanPort, String bind, String relayFlag) {
        this.app = app;
        this.lanPort = lanPort;
        this.bind = bind;
        this.relayFlag = relayFlag;
    }

    // ------------------------------------------------------------------ configuration

    /** The relay's address: --relay, else release.properties "relay=" (empty = online rooms are off). */
    String defaultRelay() {
        if (relayFlag != null) return relayFlag.trim();
        try {
            java.util.Properties p = new java.util.Properties();
            String text = null;
            try (var in = Release.class.getResourceAsStream("release.properties")) {
                if (in != null) text = new String(IoCompat.readAll(in), StandardCharsets.UTF_8);   // R21 android: IoCompat (Android 8-12)
            }
            if (text == null) {
                Path f = Release.findUp("release.properties");
                if (f != null) text = Files.readString(f);
            }
            if (text != null) p.load(new java.io.StringReader(text));
            return p.getProperty("relay", "").trim();
        } catch (IOException | RuntimeException e) {
            return "";
        }
    }

    /** ws:// or wss:// address without a trailing slash, or null if it is not one. */
    static String cleanRelay(String url) {
        if (url == null) return null;
        String u = url.trim().replaceAll("/+$", "");
        if (u.isEmpty() || u.length() > 200 || !u.matches("(?i)wss?://[A-Za-z0-9.\\-\\[\\]:]+(/[A-Za-z0-9._~\\-/]*)?")) return null;
        return u;
    }

    /**
     * R15 live-friends (S8): this computer's Tailscale addresses (100.64.0.0/10, the range Tailscale gives out). Java does
     * not count them as private, so lanAddresses() leaves them out; friends on the host's Tailscale network join with them.
     */
    static List<String> tailscaleAddresses() {
        List<String> out = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a instanceof Inet4Address && isTailscale(a.getHostAddress()) && !out.contains(a.getHostAddress())) out.add(a.getHostAddress());
                }
            }
        } catch (IOException | RuntimeException e) {
            // none shown
        }
        return out;
    }

    /** 100.64.0.0 - 100.127.255.255 (shared address space, used by Tailscale for its devices). */
    static boolean isTailscale(String ip) {
        String[] p = ip == null ? new String[0] : ip.split("\\.");
        if (p.length != 4) return false;
        try {
            int a = Integer.parseInt(p[0]), b = Integer.parseInt(p[1]);
            return a == 100 && b >= 64 && b <= 127;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /** This computer's home-network (private) IPv4 addresses, best first. */
    static List<String> lanAddresses() {
        List<String> out = new ArrayList<>(), other = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback() || ni.isVirtual()) continue;
                String n = (ni.getName() + " " + ni.getDisplayName()).toLowerCase();
                if (isCellular(ni.getName())) continue;   // R21 connect: a phone's mobile-data address (carriers hand out 10.x) is unreachable for friends
                boolean virtualish = n.contains("vmware") || n.contains("virtualbox") || n.contains("hyper-v") || n.contains("vethernet")
                        || n.contains("docker") || n.contains("wsl") || n.contains("tailscale") || n.contains("zerotier");
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (!(a instanceof Inet4Address) || !a.isSiteLocalAddress()) continue;
                    (virtualish ? other : out).add(a.getHostAddress());
                }
            }
        } catch (IOException | RuntimeException e) {
            // no list: the page says so
        }
        out.addAll(other);
        return out;
    }

    /** R21 connect: Android's mobile-data interfaces (rmnet*, ccmni* on MediaTek, pdp*, wwan*, clat v4-*, seth_* on Spreadtrum). */
    static boolean isCellular(String name) {
        String n = name == null ? "" : name.toLowerCase();
        return n.startsWith("rmnet") || n.startsWith("ccmni") || n.startsWith("pdp") || n.startsWith("wwan") || n.startsWith("v4-")
                || n.startsWith("seth_") || n.startsWith("rev_rmnet");
    }

    // ------------------------------------------------------------------ room state

    private static final class SeatPlan {
        final String kind;        // "friend" or "ai"
        final JsonElement deck;   // AI: deck spec ({"random":true}, {"precon":..}); friend: null
        SeatPlan(String kind, JsonElement deck) { this.kind = kind; this.deck = deck; }
    }

    final class Guest {
        final String id = randomId(6), key = randomId(18), token = randomId(24);
        String name, deckName, commander, legality, via;
        /** 2026-12-17: "Contains 2 banned cards (allowed by house rules): X, Y" (null = none). */
        String bannedNote;
        Deck deck;
        boolean ready, inGame;
        int seat;   // seat number in the game (2...), 0 = not in a game
        Session lobby;
        final long joinedAt = System.currentTimeMillis();
        /** R15 live-friends: the friend's app version (from its hello; "" = unknown, e.g. a plain browser). */
        String app = "";
        /** R15 live-friends (M4): since when the game waits for this friend's answer (0 = it doesn't). */
        volatile long decisionSince;
    }

    final class Room {
        String code, key = randomId(18);
        boolean commander = true, strict = false, strongAi = false, lan = true, online = false;
        /** 2026-12-17: the host's "Allow banned cards" house rule (only the host sets it; every friend sees it in the lobby). */
        boolean houseRules = false;
        String hostName = "Host", hostDeckName, hostCommander, relayUrl, hostBannedNote;
        Deck hostDeck;
        List<SeatPlan> plan = new ArrayList<>();
        final Map<String, Guest> guests = new LinkedHashMap<>();
        final Deque<JsonObject> chat = new ArrayDeque<>();
        boolean started;
        long createdAt = System.currentTimeMillis();
        LanListener listener;
        String lanError;
        LanDiscovery.Responder discovery;   // R22 p2p: answers "Games on your Wi-Fi" (null = not answering)
        String discoveryError;
        RelayLink relay;
        volatile String relayStatus = "off", relayError;
        // R16 upnp: "Let friends join over the internet" (Upnp). netStatus: off | opening | ready | refused | shared |
        // noRouter | error (the friends' port itself could not open). netGen: a newer request makes an older answer stale.
        boolean internet = false;
        volatile String netStatus = "off", netIp;
        volatile int netPort;
        volatile Upnp.Mapping netMapping;
        int netGen;
        final List<Session> sessions = Collections.synchronizedList(new ArrayList<>());

        int friendSlots() { int n = 0; for (SeatPlan p : plan) if (p.kind.equals("friend")) n++; return n; }
    }

    String randomId(int bytes) {
        byte[] b = new byte[bytes];
        rnd.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    String newCode() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 6; i++) sb.append(CODE_CHARS.charAt(rnd.nextInt(CODE_CHARS.length())));
        return sb.toString();
    }

    static String cleanName(String raw, String fallback) {
        String n = raw == null ? "" : raw.replaceAll("[\\p{Cntrl}<>\"`\\\\]", "").replaceAll("\\s+", " ").trim();
        if (n.length() > 24) n = n.substring(0, 24).trim();
        // 0.3.3 (CO-12: a seat named "You" was mixed up with yourself in the log and notices, "You's Sol Ring"): not a name
        return n.isEmpty() || n.equalsIgnoreCase("You") ? fallback : n;
    }

    private static String str(JsonObject o, String k) {
        return o != null && o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : "";
    }

    private static boolean bool(JsonObject o, String k, boolean def) {
        try { return o != null && o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsBoolean() : def; } catch (RuntimeException e) { return def; }
    }

    private static JsonObject error(String text) {
        JsonObject o = new JsonObject();
        o.addProperty("ok", false);
        o.addProperty("error", text);
        return o;
    }

    private static JsonObject body(HttpCall ex) throws IOException {
        byte[] b = IoCompat.readUpTo(ex.getRequestBody(), 256 * 1024);   // R21 android: IoCompat (Android 8-12)
        String s = new String(b, StandardCharsets.UTF_8);
        if (s.isBlank()) return new JsonObject();
        JsonElement e = JsonParser.parseString(s);
        return e.isJsonObject() ? e.getAsJsonObject() : new JsonObject();
    }

    // ------------------------------------------------------------------ host API (127.0.0.1 only, via AppServer)

    JsonObject api(HttpCall ex, String path, String method) throws Exception {
        boolean post = method.equals("POST");
        switch (path) {
            case "/api/online/info": return info();
            case "/api/online/lobby": return hostView();
            case "/api/online/host": return post ? host(body(ex)) : null;
            case "/api/online/start": return post ? start(body(ex)) : null;
            case "/api/online/stop": return post ? stopHosting("The host closed the room.") : null;
            case "/api/online/kick": return post ? kick(str(body(ex), "id")) : null;
            case "/api/online/chat": return post ? hostChat(str(body(ex), "text")) : null;
            case "/api/online/internet": return post ? internet(bool(body(ex), "on", false)) : null;   // R16 upnp
            case "/api/online/discover": return discover();   // R22 p2p: games on this Wi-Fi (LanDiscovery)
            default: return null;
        }
    }

    JsonObject info() {
        JsonObject o = new JsonObject();
        o.addProperty("ok", true);
        String relay = defaultRelay();
        o.addProperty("relayDefault", relay);
        o.addProperty("relayConfigured", cleanRelay(relay) != null);
        o.addProperty("lanPort", lanPort);
        o.addProperty("bind", bind);
        JsonArray a = new JsonArray();
        lanAddresses().forEach(a::add);
        o.add("addresses", a);
        o.addProperty("ready", LiveGame.forgeReady());
        o.addProperty("hosting", room != null);
        o.addProperty("graceSeconds", GRACE_SECONDS);
        // R15 live-friends: version check (M3), idle warning (M4), Tailscale addresses (S8)
        o.addProperty("appVersion", Release.current());
        o.addProperty("protocol", PROTOCOL);
        o.addProperty("idleWarnSeconds", IDLE_WARN_SECONDS);
        JsonArray ts = new JsonArray();
        tailscaleAddresses().forEach(ts::add);
        o.add("tailscale", ts);
        return o;
    }

    /**
     * POST /api/online/host {"name","format":"commander|constructed","deck":<spec as for /api/game/start>,
     * "seats":[{"kind":"friend"},{"kind":"ai","deck":{"random":true}},...] (the other seats, max 5),
     * "lan":true,"online":true,"relay":"wss://...","strict":false,"strongAi":false}
     * Starts hosting (or, before the game started, changes the room: same code, friends keep their seats).
     */
    synchronized JsonObject host(JsonObject req) {
        if (!LiveGame.forgeReady()) return error("The card database is still loading; try again in a few seconds.");
        boolean commander = !"constructed".equalsIgnoreCase(str(req, "format"));
        JsonArray seats = req.has("seats") && req.get("seats").isJsonArray() ? req.getAsJsonArray("seats") : new JsonArray();
        if (seats.isEmpty()) return error("Add at least one friend or AI seat.");
        if (seats.size() + 1 > MAX_SEATS) return error("At most " + MAX_SEATS + " players in a game.");
        List<SeatPlan> plan = new ArrayList<>();
        int friends = 0;
        for (JsonElement e : seats) {
            JsonObject s = e.isJsonObject() ? e.getAsJsonObject() : new JsonObject();
            boolean friend = !"ai".equals(str(s, "kind"));
            if (friend) friends++;
            plan.add(new SeatPlan(friend ? "friend" : "ai", friend ? null : s.has("deck") ? s.get("deck") : JsonParser.parseString("{\"random\":true}")));
        }
        if (friends == 0) return error("Add at least one seat for a friend.");
        String name = cleanName(str(req, "name"), "Host");
        boolean houseRules = bool(req, "houseRules", false);   // 2026-12-17: only the host's own API can set it
        Deck hostDeck;
        List<String> hostBanned;
        try {
            Random hr = new Random();
            hostDeck = app.resolveDeck(req.get("deck"), commander, hr, name);
            hostBanned = HouseRules.banned(commander ? "commander" : "constructed", hostDeck);
            // 0.3.3: the host's own "random precon" is drawn again when it holds a banned card, as a friend's is (0.3.2):
            // the suite's upnpListenerLimits hit Trade Secrets
            boolean randomDeck = req.has("deck") && req.get("deck").isJsonObject() && req.getAsJsonObject("deck").has("random");
            for (int tries = 0; tries < 12 && randomDeck && !houseRules && !hostBanned.isEmpty(); tries++) {
                hostDeck = app.resolveDeck(req.get("deck"), commander, hr, name);
                hostBanned = HouseRules.banned(commander ? "commander" : "constructed", hostDeck);
            }
        } catch (Exception e) {
            return error(e.getMessage() == null ? e.toString() : e.getMessage());
        }
        if (!hostBanned.isEmpty() && !houseRules) return error(HouseRules.refusal("Your deck", hostBanned));
        Room r = room;
        boolean fresh = r == null || r.started;
        if (r != null && r.started) stopHosting("The host opened a new room.");
        if (fresh) {
            r = new Room();
            r.code = newCode();
        }
        r.commander = commander;
        // 2026-12-17: a change of the house rule asks every friend to ready up again (they see it before they do); turned
        // off, a friend's deck with banned cards must be picked again
        if (r.houseRules != houseRules) {
            for (Guest g : r.guests.values()) {
                g.ready = false;
                if (!houseRules && g.deck != null && !HouseRules.banned(commander ? "commander" : "constructed", g.deck).isEmpty()) {
                    g.deck = null; g.deckName = null; g.commander = null; g.legality = null; g.bannedNote = null;
                    if (g.lobby != null) g.lobby.sendJson(simple("deckError", "The host turned house rules off: your deck has banned cards, so pick a deck again."));
                } else if (g.lobby != null) {
                    g.lobby.sendJson(simple("notice", houseRules ? "The host turned on house rules: banned cards are allowed in this game. Ready up again if that is fine with you."
                            : "The host turned house rules off: banned cards are not allowed. Ready up again."));
                }
            }
        }
        r.houseRules = houseRules;
        r.hostBannedNote = hostBanned.isEmpty() ? null : HouseRules.warning(hostBanned);
        r.strict = bool(req, "strict", false);
        r.strongAi = bool(req, "strongAi", false);
        r.hostName = name;
        r.hostDeck = hostDeck;
        r.hostDeckName = hostDeck.getName();
        r.hostCommander = commanderNames(hostDeck);
        r.plan = plan;
        // friends beyond the new number of friend seats lose their place (latest first)
        List<Guest> gs = new ArrayList<>(r.guests.values());
        for (int i = gs.size() - 1; i >= 0 && r.guests.size() > friends; i--) {
            Guest g = gs.get(i);
            r.guests.remove(g.id);
            if (g.lobby != null) { g.lobby.sendJson(simple("closed", "The host changed the table: there is no seat for you any more.")); g.lobby.conn.close(1000, "no seat"); }
        }
        // a format change makes every friend's deck check stale
        for (Guest g : r.guests.values()) {
            if (g.deck != null && (commander != (g.deck.getCommanders() != null && !g.deck.getCommanders().isEmpty()))) {
                g.deck = null; g.deckName = null; g.commander = null; g.ready = false;
                if (g.lobby != null) g.lobby.sendJson(simple("deckError", "The host changed the format: pick your deck again."));
            }
        }
        boolean wantLan = bool(req, "lan", true);
        boolean wantNet = bool(req, "internet", false);   // R16 upnp: internet friends come in through the same listener
        String relayUrl = cleanRelay(req.has("relay") && !str(req, "relay").isBlank() ? str(req, "relay") : defaultRelay());
        boolean wantOnline = bool(req, "online", relayUrl != null) && relayUrl != null;
        room = r;
        // home-network listener (R16 upnp: also for internet friends: the router forwards them to it)
        if ((wantLan || wantNet) && r.listener == null) {
            try {
                r.listener = new LanListener(r);
                r.listener.start();
                r.lanError = null;
            } catch (Exception e) {
                r.listener = null;
                r.lanError = "Could not open port " + lanPort + " for your home network (" + (e.getMessage() == null ? e : e.getMessage())
                        + "). Is another Proliferate hosting?";
            }
        } else if (!wantLan && !wantNet && r.listener != null) {
            r.listener.stop();
            r.listener = null;
        }
        r.lan = wantLan;
        updateDiscovery(r);   // R22 p2p: answer "Games on your Wi-Fi" while the room is open for the home network
        setInternet(r, wantNet);
        // relay
        if (wantOnline && (r.relay == null || !relayUrl.equals(r.relayUrl))) {
            if (r.relay != null) r.relay.close();
            r.relayUrl = relayUrl;
            r.relay = new RelayLink(r, relayUrl);
            r.relay.connect();
        } else if (!wantOnline && r.relay != null) {
            r.relay.close();
            r.relay = null;
            r.relayStatus = "off";
        }
        r.online = wantOnline;
        if (fresh) System.err.println("Online: hosting room " + r.code + (wantLan ? " (home network port " + lanPort + ")" : "") + (wantOnline ? " (online via relay)" : "")
                + (wantNet ? " (internet through the router)" : ""));
        broadcastLobby();
        return hostView();
    }

    static String commanderNames(Deck d) {
        if (d == null || d.getCommanders() == null || d.getCommanders().isEmpty()) return null;
        List<String> n = new ArrayList<>();
        d.getCommanders().forEach(c -> n.add(c.getName()));
        return String.join(" & ", n);
    }

    synchronized JsonObject stopHosting(String reason) {
        Room r = room;
        if (r == null) {
            JsonObject o = new JsonObject();
            o.addProperty("ok", true);
            o.addProperty("hosting", false);
            return o;
        }
        room = null;
        List<Session> all;
        synchronized (r.sessions) { all = new ArrayList<>(r.sessions); }
        for (Session s : all) {
            if ("lobby".equals(s.kind)) s.sendJson(simple("closed", reason));
            s.conn.close(4001, "ended");
            s.onClose();
        }
        stopInternet(r);   // R16 upnp: the router stops forwarding the friends' port
        updateDiscovery(r);   // R22 p2p: (room is null now) no more answers to "Games on your Wi-Fi"
        if (r.listener != null) r.listener.stop();
        if (r.relay != null) r.relay.close();
        // a running game with these friends ends too (their seats would only wait and then concede)
        for (Guest g : r.guests.values()) {
            if (g.inGame && app.gameHasToken(g.token)) { app.stop(reason); break; }
        }
        System.err.println("Online: room " + r.code + " closed");
        JsonObject o = new JsonObject();
        o.addProperty("ok", true);
        o.addProperty("hosting", false);
        return o;
    }

    synchronized JsonObject kick(String id) {
        Room r = room;
        if (r == null) return error("You are not hosting a room.");
        Guest g = r.guests.get(id);
        if (g == null) return error("No such player in the room.");
        boolean playing = g.inGame && app.gameHasToken(g.token);
        // R15 live-friends (M4): a friend who stays connected but stops answering used to stall the game for good (the
        // 3-minute concede covers dropped connections only). The host may now remove a player mid-game: their seat
        // concedes, their table is told why, and their seat token never joins again.
        if (playing && !app.forfeitSeat(g.token, "The host removed you from the game.")) return error("Could not remove that player from the game; try again.");
        r.guests.remove(id);
        g.inGame = false;
        g.decisionSince = 0;
        if (g.lobby != null) {
            g.lobby.sendJson(simple("kicked", playing ? "The host removed you from the game; your seat conceded." : "The host removed you from the room."));
            g.lobby.conn.close(1000, "removed");
        }
        if (playing) {
            List<Session> all;
            synchronized (r.sessions) { all = new ArrayList<>(r.sessions); }
            for (Session s : all) if (s.guest == g && "game".equals(s.kind)) s.conn.close(4001, "The host removed you from the game.");
            System.err.println("Online: the host removed " + g.name + " from the game in room " + r.code + " (the seat concedes)");
        }
        broadcastLobby();
        return hostView();
    }

    // ------------------------------------------------------------------ R16 upnp: internet friends through the router

    /** POST /api/online/internet {"on":true|false}: switch "Let friends join over the internet" while the room is open. */
    synchronized JsonObject internet(boolean on) {
        Room r = room;
        if (r == null) return error("You are not hosting a room.");
        if (on && r.listener == null) {
            try {
                r.listener = new LanListener(r);
                r.listener.start();
                r.lanError = null;
            } catch (Exception e) {
                r.listener = null;
                r.lanError = "Could not open port " + lanPort + " for your friends (" + (e.getMessage() == null ? e : e.getMessage()) + "). Is another Proliferate hosting?";
            }
        }
        // switching it off keeps the listener: friends who already joined stay connected (it still needs the room code)
        setInternet(r, on);
        updateDiscovery(r);   // R22 p2p
        return hostView();
    }

    // ------------------------------------------------------------------ R22 p2p: games on your Wi-Fi (LanDiscovery)

    /** Answers LAN discovery while this room is open and "Home network" is on (its listener is up); else stops answering. */
    private void updateDiscovery(Room r) {
        boolean want = room == r && r.lan && r.listener != null;
        if (want && r.discovery == null) {
            try {
                r.discovery = new LanDiscovery.Responder(() -> announce(r));
                r.discoveryError = null;
            } catch (IOException | RuntimeException e) {
                r.discoveryError = String.valueOf(e.getMessage() == null ? e : e.getMessage());
                System.err.println("Online: Wi-Fi discovery is off (UDP port " + LanDiscovery.port + ": " + r.discoveryError + "); friends type the invite instead");
            }
        } else if (!want && r.discovery != null) {
            r.discovery.close();
            r.discovery = null;
        }
    }

    /** The discovery answer for room r: its host's display name, the code, the friends' port, seats free. null = not open. */
    JsonObject announce(Room r) {
        synchronized (this) {
            if (room != r || !r.lan || r.listener == null) return null;
            JsonObject o = new JsonObject();
            o.addProperty("name", r.hostName);
            o.addProperty("code", r.code);
            o.addProperty("port", lanPort);
            if (!"0.0.0.0".equals(bind) && !"::".equals(bind)) o.addProperty("address", bind);
            o.addProperty("app", Release.current());
            o.addProperty("protocol", PROTOCOL);
            o.addProperty("format", r.commander ? "commander" : "constructed");
            o.addProperty("open", Math.max(0, r.friendSlots() - r.guests.size()));
            o.addProperty("started", r.started && anyInGame(r));
            return o;
        }
    }

    /** GET /api/online/discover: rooms answering on this network (not our own), {ok, games:[{name, code, invite...}]}. */
    JsonObject discover() {
        Room own = room;
        com.google.gson.JsonArray games = new com.google.gson.JsonArray();
        for (JsonObject g : LanDiscovery.browse(1200)) {
            if (own != null && own.code.equals(g.get("code").getAsString())) continue;
            JsonObject c = g.deepCopy();
            c.addProperty("compatible", c.get("protocol").getAsInt() == PROTOCOL);
            games.add(c);
        }
        JsonObject o = new JsonObject();
        o.addProperty("ok", true);
        o.add("games", games);
        return o;
    }

    /** On: ask the router (again, unless it is ready or asking now). Off: the router stops forwarding the port. */
    private void setInternet(Room r, boolean want) {
        if (want && (!r.internet || !("ready".equals(r.netStatus) || "opening".equals(r.netStatus)))) {
            stopInternet(r);
            r.internet = true;
            startInternet(r);
        } else if (!want && r.internet) {
            stopInternet(r);
            r.internet = false;
        }
    }

    private void startInternet(Room r) {
        int gen = ++r.netGen;
        r.netIp = null;
        r.netPort = 0;
        if (r.listener == null) { r.netStatus = "error"; return; }
        r.netStatus = "opening";
        Thread t = new Thread(() -> {
            Upnp.Result res;
            try {
                res = upnp.open(lanPort);
            } catch (RuntimeException e) {
                res = Upnp.Result.of("refused", e.toString());
            }
            Upnp.Mapping stale = null;
            synchronized (OnlineHost.this) {
                if (room == r && r.internet && r.netGen == gen) {
                    r.netStatus = res.outcome;
                    r.netIp = "ready".equals(res.outcome) ? res.externalIp : null;
                    r.netPort = res.externalPort;
                    r.netMapping = res.mapping;
                } else {
                    stale = res.mapping;   // the room closed or the switch went off meanwhile
                }
            }
            if (stale != null) upnp.close(stale);
            // the public address is not logged (logs go into bug reports); the host's screen shows it
            System.err.println("Internet: " + res.outcome + ("ready".equals(res.outcome) ? " (external port " + res.externalPort + ")" : "") + ": " + res.detail);
        }, "internet-port");
        t.setDaemon(true);
        t.start();
    }

    private void stopInternet(Room r) {
        r.netGen++;
        Upnp.Mapping m = r.netMapping;
        r.netMapping = null;
        r.netStatus = "off";
        r.netIp = null;
        r.netPort = 0;
        if (m != null) {
            Thread t = new Thread(() -> upnp.close(m), "internet-port-close");
            t.setDaemon(true);
            t.start();
        }
    }

    /** "home" for this house (private, loopback, link-local, Tailscale), else "internet" (a friend through the router). */
    static String viaFor(String ip) {
        if (ip == null || !Upnp.ipv4(ip)) return "home";
        return Upnp.shared(ip) || ip.startsWith("169.254.") ? "home" : "internet";
    }

    synchronized JsonObject hostChat(String text) {
        Room r = room;
        if (r == null) return error("You are not hosting a room.");
        addChat(r, r.hostName, text);
        return hostView();
    }

    /** POST /api/online/start {"force":false}: start the game. Friends not ready (or seats nobody took) get an AI. */
    synchronized JsonObject start(JsonObject req) {
        Room r = room;
        if (r == null) return error("You are not hosting a room.");
        if (r.started) {
            for (Guest g : r.guests.values()) if (g.inGame && app.gameHasToken(g.token)) return error("The game is already running.");
            r.started = false;   // the last game ended: a new one from the same room
            for (Guest g : r.guests.values()) { g.inGame = false; g.seat = 0; }
        }
        boolean force = bool(req, "force", false);
        List<Guest> ready = new ArrayList<>(), waiting = new ArrayList<>();
        for (Guest g : r.guests.values()) (g.ready && g.deck != null && g.lobby != null ? ready : waiting).add(g);
        if (!waiting.isEmpty() && !force) {
            List<String> n = new ArrayList<>();
            waiting.forEach(g -> n.add(g.name));
            JsonObject o = error(String.join(", ", n) + (n.size() == 1 ? " is" : " are") + " not ready yet.");
            o.addProperty("notReady", true);
            return o;
        }
        List<String> names = new ArrayList<>(), tokens = new ArrayList<>();
        List<Deck> decks = new ArrayList<>();
        names.add(r.hostName);
        decks.add(r.hostDeck);
        tokens.add(null);
        int fi = 0, ai = 0;
        Random random = new Random();
        List<Guest> playing = new ArrayList<>();
        try {
            for (SeatPlan p : r.plan) {
                if (p.kind.equals("friend") && fi < ready.size()) {
                    Guest g = ready.get(fi++);
                    names.add(unique(g.name, names));
                    decks.add(g.deck);
                    tokens.add(g.token);
                    g.seat = names.size();
                    playing.add(g);
                } else {
                    String n = unique(AI_NAMES[ai++ % AI_NAMES.length], names);
                    names.add(n);
                    decks.add(app.resolveDeck(p.deck == null ? JsonParser.parseString("{\"random\":true}") : p.deck, r.commander, random, n));
                    tokens.add(null);
                }
            }
        } catch (Exception e) {
            return error(e.getMessage() == null ? e.toString() : e.getMessage());
        }
        // 2026-12-17: the banned list once more for every person's deck (the flag may have changed since a deck was sent)
        if (!r.houseRules) {
            String fmt = r.commander ? "commander" : "constructed";
            List<String> hb = HouseRules.banned(fmt, r.hostDeck);
            if (!hb.isEmpty()) return error(HouseRules.refusal("Your deck", hb));
            for (Guest g : playing) {
                List<String> gb = HouseRules.banned(fmt, g.deck);
                if (!gb.isEmpty()) return error(HouseRules.refusal(g.name + "'s deck", gb));
            }
        }
        int aiThink = r.strongAi ? 3 : 2;
        JsonObject out = app.startOnline(names, decks, tokens, r.commander, r.strongAi, aiThink, r.houseRules);
        if (!out.has("ok") || !out.get("ok").getAsBoolean()) return out;
        r.started = true;
        for (Guest g : playing) {
            g.inGame = true;
            sendStart(g);
        }
        for (Guest g : waiting) {
            if (g.lobby != null) g.lobby.sendJson(simple("notice", "The game started without you (you were not ready). You can stay for the next one."));
        }
        System.err.println("Online: room " + r.code + " started a game: " + names);
        broadcastLobby();
        JsonObject view = hostView();
        view.addProperty("ws", out.get("ws").getAsString());
        view.add("players", out.get("players"));
        return view;
    }

    private void sendStart(Guest g) {
        if (g.lobby == null) return;
        JsonObject s = new JsonObject();
        s.addProperty("type", "start");
        s.addProperty("seat", g.seat);
        s.addProperty("name", g.name);
        s.addProperty("token", g.token);
        g.lobby.sendJson(s);
    }

    private static String unique(String name, List<String> taken) {
        String n = name;
        for (int i = 2; taken.contains(n); i++) n = name + " (" + i + ")";
        return n;
    }

    // ------------------------------------------------------------------ lobby views

    /** What the host's own screen shows (GET /api/online/lobby): everything but the friends' secrets. */
    synchronized JsonObject hostView() {
        JsonObject o = new JsonObject();
        o.addProperty("ok", true);
        Room r = room;
        o.addProperty("hosting", r != null);
        if (r == null) return o;
        o.addProperty("code", r.code);
        o.addProperty("format", r.commander ? "commander" : "constructed");
        o.addProperty("strict", r.strict);
        o.addProperty("houseRules", r.houseRules);   // 2026-12-17
        o.addProperty("started", r.started && anyInGame(r));
        JsonObject lan = new JsonObject();
        lan.addProperty("enabled", r.lan);
        lan.addProperty("listening", r.listener != null);
        lan.addProperty("port", lanPort);
        if (r.lanError != null) lan.addProperty("error", r.lanError);
        lan.addProperty("discovery", r.discovery != null ? "on" : r.discoveryError != null ? "error" : "off");   // R22 p2p
        JsonArray addrs = new JsonArray();
        List<String> list = "0.0.0.0".equals(bind) || "::".equals(bind) ? lanAddresses() : List.of(bind);
        for (String a : list) addrs.add(a + ":" + lanPort);
        lan.add("addresses", addrs);
        if (!list.isEmpty()) {
            lan.addProperty("invite", list.get(0) + ":" + lanPort + "/" + r.code);
            lan.addProperty("link", "http://" + list.get(0) + ":" + lanPort + "/r/" + r.code);
        }
        o.add("lan", lan);
        JsonObject on = new JsonObject();
        on.addProperty("enabled", r.online);
        on.addProperty("status", r.online ? r.relayStatus : "off");
        if (r.relayUrl != null) on.addProperty("relay", r.relayUrl);
        if (r.relayError != null) on.addProperty("error", r.relayError);
        if (r.online && "ready".equals(r.relayStatus)) on.addProperty("code", r.code);
        o.add("online", on);
        // R16 upnp: the internet invite (address:port/CODE), or why there is none
        JsonObject net = new JsonObject();
        net.addProperty("enabled", r.internet);
        net.addProperty("status", r.internet ? r.netStatus : "off");
        net.addProperty("port", lanPort);
        if (r.internet && "ready".equals(r.netStatus) && r.netIp != null) {
            String a = r.netIp + ":" + r.netPort;
            net.addProperty("address", a);
            net.addProperty("invite", a + "/" + r.code);
            net.addProperty("link", "http://" + a + "/r/" + r.code);
        }
        if (r.internet && "error".equals(r.netStatus)) net.addProperty("error", r.lanError != null ? r.lanError : "The friends' port is not open.");
        o.add("internet", net);
        o.add("seats", seatsJson(r, null, true));
        o.add("chat", chatJson(r));
        return o;
    }

    private boolean anyInGame(Room r) {
        for (Guest g : r.guests.values()) if (g.inGame && app.gameHasToken(g.token)) return true;
        return false;
    }

    /** The table of seats: host, friends (joined or open), AI. hostView adds deck problems for the host. */
    private JsonArray seatsJson(Room r, Guest viewer, boolean forHost) {
        JsonArray a = new JsonArray();
        JsonObject h = new JsonObject();
        h.addProperty("seat", 1);
        h.addProperty("kind", "host");
        h.addProperty("name", r.hostName);
        h.addProperty("deck", r.hostDeckName);
        if (r.hostCommander != null) h.addProperty("commander", r.hostCommander);
        if (r.hostBannedNote != null) h.addProperty("banned", r.hostBannedNote);   // 2026-12-17
        h.addProperty("ready", true);
        a.add(h);
        List<Guest> gs = new ArrayList<>(r.guests.values());
        int gi = 0, n = 2, ai = 0;
        for (SeatPlan p : r.plan) {
            JsonObject s = new JsonObject();
            s.addProperty("seat", n++);
            if (p.kind.equals("friend")) {
                if (gi < gs.size()) {
                    Guest g = gs.get(gi++);
                    s.addProperty("kind", "friend");
                    s.addProperty("name", g.name);
                    if (g.deckName != null) s.addProperty("deck", g.deckName);
                    if (g.commander != null) s.addProperty("commander", g.commander);
                    s.addProperty("ready", g.ready);
                    s.addProperty("connected", g.lobby != null);
                    s.addProperty("via", g.via);
                    if (g.legality != null) s.addProperty("legality", g.legality);
                    if (g.bannedNote != null) s.addProperty("banned", g.bannedNote);   // 2026-12-17
                    if (viewer == g) s.addProperty("you", true);
                    if (forHost) s.addProperty("id", g.id);
                    if (g.inGame) s.addProperty("inGame", true);
                    // R15 live-friends: how long the game has waited for this friend (M4), and their app version (M3)
                    long since = g.decisionSince;
                    if (forHost && g.inGame && since > 0) s.addProperty("deciding", Math.max(0, (System.currentTimeMillis() - since) / 1000));
                    if (forHost && !g.app.isEmpty()) s.addProperty("app", g.app);
                } else {
                    s.addProperty("kind", "open");
                }
            } else {
                s.addProperty("kind", "ai");
                s.addProperty("name", AI_NAMES[ai++ % AI_NAMES.length]);
                JsonElement d = p.deck;
                s.addProperty("deck", d != null && d.isJsonObject() && d.getAsJsonObject().has("precon")
                        ? d.getAsJsonObject().get("precon").getAsString() : "Random precon");
            }
            a.add(s);
        }
        return a;
    }

    private JsonArray chatJson(Room r) {
        JsonArray a = new JsonArray();
        synchronized (r.chat) { r.chat.forEach(a::add); }
        return a;
    }

    private JsonObject lobbyFor(Room r, Guest g) {
        JsonObject o = new JsonObject();
        o.addProperty("type", "lobby");
        o.addProperty("room", r.code);
        o.addProperty("format", r.commander ? "commander" : "constructed");
        o.addProperty("strict", r.strict);
        o.addProperty("houseRules", r.houseRules);   // 2026-12-17: every friend sees it before they ready up
        o.addProperty("host", r.hostName);
        o.addProperty("you", g.id);
        o.addProperty("name", g.name);
        o.addProperty("key", g.key);
        o.addProperty("started", r.started && g.inGame);
        o.addProperty("protocol", PROTOCOL);          // R15 live-friends (M3)
        o.addProperty("app", Release.current());
        o.add("seats", seatsJson(r, g, false));
        o.add("chat", chatJson(r));
        return o;
    }

    private void broadcastLobby() {
        Room r = room;
        if (r == null) return;
        for (Guest g : r.guests.values()) if (g.lobby != null) g.lobby.sendJson(lobbyFor(r, g));
    }

    private void addChat(Room r, String from, String text) {
        String t = text == null ? "" : text.replaceAll("\\p{Cntrl}", " ").trim();
        if (t.isEmpty()) return;
        if (t.length() > MAX_CHAT) t = t.substring(0, MAX_CHAT);
        JsonObject c = new JsonObject();
        c.addProperty("type", "chat");
        c.addProperty("from", from);
        c.addProperty("text", t);
        c.addProperty("at", System.currentTimeMillis());
        synchronized (r.chat) {
            r.chat.addLast(c);
            while (r.chat.size() > 40) r.chat.removeFirst();
        }
        List<Session> all;
        synchronized (r.sessions) { all = new ArrayList<>(r.sessions); }
        for (Session s : all) if (s.kind != null) s.sendJson(c);   // lobby pages and friends' tables
    }

    static JsonObject simple(String type, String text) {
        JsonObject o = new JsonObject();
        o.addProperty("type", type);
        o.addProperty("text", text);
        if (type.equals("error") || type.equals("deckError") || type.equals("refused")) o.addProperty("error", text);
        return o;
    }

    // ------------------------------------------------------------------ guest connections (any transport)

    /** One guest connection, home network or relay. */
    interface Conn {
        void send(String text);
        void close(int code, String reason);
        String via();      // "home" or "online"
        String address();  // for per-address limits (the relay hides it: "relay")
    }

    /** Token bucket: rate per second, burst. */
    static final class Bucket {
        final double rate, burst;
        double tokens;
        long last = System.nanoTime();
        Bucket(double rate, double burst) { this.rate = rate; this.burst = burst; this.tokens = burst; }
        synchronized boolean take() {
            long now = System.nanoTime();
            tokens = Math.min(burst, tokens + (now - last) / 1e9 * rate);
            last = now;
            if (tokens < 1) return false;
            tokens -= 1;
            return true;
        }
    }

    /** The state of one guest connection: unknown, then "lobby" (a hello) or "game" (a join with a seat token). */
    final class Session {
        final Conn conn;
        final Room r;
        volatile String kind;
        Guest guest;
        Upstream up;
        final Bucket messages = new Bucket(20, 60), lookups = new Bucket(3, 10), chats = new Bucket(0.5, 4), decks = new Bucket(0.2, 3);
        /**
         * R15 live-friends: a seat's answers come as fast as the game asks (a mana payment or a long chain of quick
         * questions: 70+ in two seconds in the online test). Over the lobby's 20 a second the answer was DROPPED silently
         * and the game waited for it (the test's "both friends decide" timeout; a real table only recovers with its 10 s
         * resend). Game connections get a budget sized for that; floods are still cut (strikes).
         */
        final Bucket gameMessages = new Bucket(60, 300);
        int strikes = 0;

        Session(Conn conn, Room r) {
            this.conn = conn;
            this.r = r;
            r.sessions.add(this);
        }

        void sendJson(JsonObject o) { conn.send(o.toString()); }

        void refuse(String text) {
            sendJson(simple("refused", text));
            conn.close(1008, "refused");
        }

        void onText(String text) {
            if (text.length() > MAX_FRAME) { conn.close(1009, "too big"); return; }
            if (!("game".equals(kind) ? gameMessages : messages).take()) {
                if (++strikes > 20) conn.close(1008, "too many messages");
                return;
            }
            JsonObject msg;
            try {
                JsonElement e = JsonParser.parseString(text);
                if (!e.isJsonObject()) throw new IllegalArgumentException();
                msg = e.getAsJsonObject();
            } catch (RuntimeException e) {
                sendJson(simple("error", "not a JSON object"));
                return;
            }
            String type = str(msg, "type");
            try {
                if (kind == null) first(type, msg);
                else if (kind.equals("lobby")) lobbyMessage(type, msg);
                else gameMessage(type, msg);
            } catch (RuntimeException e) {
                System.err.println("Online: a guest message failed: " + e);
                sendJson(simple("error", "The host could not handle that message."));
            }
        }

        private void first(String type, JsonObject msg) {
            if (room != r) { refuse("This room is closed."); return; }
            if (type.equals("hello")) {
                if (!r.code.equalsIgnoreCase(str(msg, "room"))) { refuse("Wrong room code."); return; }
                String mismatch = versionMismatch(msg);
                if (mismatch != null) { refuse(mismatch); return; }
                hello(msg);
            } else if (type.equals("join")) {
                String tok = str(msg, "token");
                Guest g = null;
                synchronized (OnlineHost.this) {
                    for (Guest x : r.guests.values()) if (java.security.MessageDigest.isEqual(x.token.getBytes(), tok.getBytes())) g = x;
                }
                if (g == null || !g.inGame || !app.gameHasToken(tok)) {
                    // the table asks again with a plain join after this; that is refused the same way
                    sendJson(simple("error", "This seat is not in a running game. Join the room again from Play with friends."));
                    return;
                }
                guest = g;
                kind = "game";
                up = new Upstream(this);
                up.open(g.token);
            } else {
                sendJson(simple("error", "Say hello first (Play with friends)."));
            }
        }

        private void hello(JsonObject msg) {
            synchronized (OnlineHost.this) {
                String key = str(msg, "key");
                Guest g = null;
                if (!key.isEmpty()) for (Guest x : r.guests.values()) if (java.security.MessageDigest.isEqual(x.key.getBytes(), key.getBytes())) g = x;
                if (g == null) {
                    if (r.started && anyInGame(r)) { refuse("The game has already started. Ask the host for the next one."); return; }
                    if (r.guests.size() >= r.friendSlots()) { refuse("The room is full."); return; }
                    g = new Guest();
                    List<String> taken = new ArrayList<>();
                    taken.add(r.hostName);
                    for (Guest x : r.guests.values()) taken.add(x.name);
                    for (String a : AI_NAMES) taken.add(a);
                    g.name = unique(cleanName(str(msg, "name"), "Friend"), taken);
                    r.guests.put(g.id, g);
                    System.err.println("Online: " + g.name + " joined room " + r.code + " (" + conn.via() + ")");
                } else if (g.lobby != null && g.lobby != this) {
                    g.lobby.sendJson(simple("closed", "You opened the room in another window."));
                    g.lobby.conn.close(4000, "replaced");
                }
                g.lobby = this;
                g.via = conn.via();
                g.app = cleanVersion(str(msg, "app"));
                guest = g;
                kind = "lobby";
                sendJson(lobbyFor(r, g));
                if (g.inGame && app.gameHasToken(g.token)) sendStart(g);   // a reloaded page goes back to its table
                broadcastLobby();
            }
        }

        private void lobbyMessage(String type, JsonObject msg) {
            Guest g = guest;
            switch (type) {
                case "deck" -> {
                    if (!decks.take()) { sendJson(simple("deckError", "One deck at a time, please; try again in a few seconds.")); return; }
                    deck(g, msg);
                }
                case "ready" -> {
                    synchronized (OnlineHost.this) {
                        boolean want = bool(msg, "ready", true);
                        if (want && g.deck == null) { sendJson(simple("deckError", "Pick your deck first.")); return; }
                        g.ready = want;
                        broadcastLobby();
                    }
                }
                case "chat" -> { if (chats.take()) synchronized (OnlineHost.this) { addChat(r, g.name, str(msg, "text")); } }
                case "leave" -> {
                    synchronized (OnlineHost.this) {
                        if (!g.inGame) r.guests.remove(g.id);
                        g.lobby = null;
                        broadcastLobby();
                    }
                    conn.close(1000, "left");
                }
                case "ping" -> sendJson(simple("pong", ""));
                default -> sendJson(simple("error", "unknown lobby message"));
            }
        }

        private void gameMessage(String type, JsonObject msg) {
            switch (type) {
                case "", "resend" -> {
                    if (type.isEmpty() && guest != null) guest.decisionSince = 0;   // R15 live-friends: an answer
                    up.send(msg.toString());
                }
                case "join" -> {   // the table joins again on the same connection: only ever with its own seat token
                    JsonObject j = new JsonObject();
                    j.addProperty("type", "join");
                    j.addProperty("token", guest.token);
                    up.send(j.toString());
                }
                case "lookup" -> { if (lookups.take()) up.send(msg.toString()); }
                case "chat" -> { if (chats.take()) synchronized (OnlineHost.this) { addChat(r, guest.name, str(msg, "text")); } }
                default -> { /* "newGame" and anything else: the host decides; dropped */ }
            }
        }

        void onClose() {
            r.sessions.remove(this);
            if (up != null) up.close();
            Guest g = guest;
            if (g != null && "lobby".equals(kind)) {
                synchronized (OnlineHost.this) {
                    if (g.lobby == this) {
                        g.lobby = null;
                        // before the game: a friend who closes the page keeps the seat for a reload (same key), but is no longer ready
                        if (!g.inGame) g.ready = false;
                        broadcastLobby();
                    }
                }
            }
        }
    }

    /** {"type":"deck","name","text","commanders":[...]} | {"type":"deck","precon":"Name"} | {"type":"deck","random":true}. */
    private void deck(Guest g, JsonObject msg) {
        Room r = room;
        if (r == null || g == null) return;
        if (!LiveGame.forgeReady()) { g.lobby.sendJson(simple("deckError", "The host's card database is still loading; try again in a few seconds.")); return; }
        Deck d;
        String legality = null;
        List<String> banned = List.of();
        try {
            if (msg.has("text")) {
                String text = str(msg, "text");
                if (text.length() > MAX_DECK_TEXT) throw new IllegalArgumentException("That deck list is too long (max " + MAX_DECK_TEXT / 1024 + " KB).");
                if (text.split("\n", -1).length > MAX_DECK_LINES) throw new IllegalArgumentException("That deck list has too many lines (max " + MAX_DECK_LINES + ").");
                JsonObject req = new JsonObject();
                req.addProperty("name", cleanDeckName(str(msg, "name")));
                req.addProperty("text", text);
                if (msg.has("commanders") && msg.get("commanders").isJsonArray()) {
                    JsonArray cs = new JsonArray();
                    for (JsonElement e : msg.getAsJsonArray("commanders")) {
                        if (cs.size() < 2 && e.isJsonPrimitive() && e.getAsString().length() <= 120) cs.add(e.getAsString());
                    }
                    req.add("commanders", cs);
                }
                DeckImport.Result res = TesterServer.parsePasted(req, r.commander);
                if (!res.ok()) {
                    List<String> p = res.problems().size() > 8 ? new ArrayList<>(res.problems().subList(0, 8)) : res.problems();
                    throw new IllegalArgumentException(String.join("; ", p) + (res.problems().size() > 8 ? "; ..." : ""));
                }
                d = res.deck();
                legality = res.legality();
            } else if (msg.has("precon")) {
                String n = str(msg, "precon");
                if (n.length() > 120 || n.contains("/") || n.contains("\\") || n.contains("..")) throw new IllegalArgumentException("Unknown precon.");
                JsonObject spec = new JsonObject();
                spec.addProperty("precon", n);
                d = app.resolveDeck(spec, r.commander, new Random(), g.name);
            } else if (bool(msg, "random", false)) {
                // 0.3.2: "random precon" never hands a friend a deck the lobby then refuses: 2 of 184 precons hold a card
                // now on the Commander banned list (Dockside Extortionist, Trade Secrets); without house rules those are
                // drawn again (the suite's online tests failed now and then on exactly that)
                Random rnd = new Random();
                d = app.resolveDeck(JsonParser.parseString("{\"random\":true}"), r.commander, rnd, g.name);
                for (int tries = 0; tries < 12 && !r.houseRules && !HouseRules.banned(r.commander ? "commander" : "constructed", d).isEmpty(); tries++)
                    d = app.resolveDeck(JsonParser.parseString("{\"random\":true}"), r.commander, rnd, g.name);
            } else {
                throw new IllegalArgumentException("Send a deck list, a precon name or random.");
            }
            int cards = d.getAllCardsInASinglePool().countAll();
            if (cards < 1 || cards > MAX_DECK_CARDS) throw new IllegalArgumentException("A deck needs 1 to " + MAX_DECK_CARDS + " cards (this one has " + cards + ").");
            // 2026-12-17 house rules: banned cards only when the host allows them; then legality leaves the banned list out
            banned = HouseRules.banned(r.commander ? "commander" : "constructed", d);
            if (!banned.isEmpty() && !r.houseRules) throw new IllegalArgumentException(HouseRules.refusal("Your deck", banned));
            if (legality == null && r.commander) legality = forge.deck.DeckFormat.Commander.getDeckConformanceProblem(d);
            if (r.strict && legality != null) throw new IllegalArgumentException("Not legal for this format: " + legality + " (the host only allows legal decks).");
        } catch (Exception e) {
            g.lobby.sendJson(simple("deckError", e.getMessage() == null ? e.toString() : e.getMessage()));
            return;
        }
        synchronized (this) {
            g.deck = d;
            g.deckName = d.getName();
            g.commander = commanderNames(d);
            g.legality = legality;
            g.bannedNote = banned.isEmpty() ? null : HouseRules.warning(banned);
            g.ready = false;
            JsonObject ok = new JsonObject();
            ok.addProperty("type", "deckOk");
            ok.addProperty("name", g.deckName);
            if (g.commander != null) ok.addProperty("commander", g.commander);
            ok.addProperty("cards", d.getAllCardsInASinglePool().countAll());
            if (legality != null) ok.addProperty("legality", legality);
            if (g.bannedNote != null) ok.addProperty("banned", g.bannedNote);   // 2026-12-17
            g.lobby.sendJson(ok);
            broadcastLobby();
        }
    }

    /** R15 live-friends: "0.2.1" style, at most 40 characters, nothing else. */
    static String cleanVersion(String raw) {
        String v = raw == null ? "" : raw.replaceAll("[^0-9A-Za-z.\\-+]", "");
        return v.length() > 40 ? v.substring(0, 40) : v;
    }

    /**
     * R15 live-friends (M3): null when this friend's Proliferate can play with ours, else the friendly refusal. The hello's
     * "v" is the guest protocol (old friends send 1); "app" its app version, only quoted in the message.
     */
    static String versionMismatch(JsonObject hello) {
        int v = 1;
        try { if (hello.has("v")) v = hello.get("v").getAsInt(); } catch (RuntimeException e) { v = -1; }
        if (v == PROTOCOL) return null;
        String theirs = cleanVersion(str(hello, "app")), ours = Release.current();
        String yours = theirs.isEmpty() ? "" : " (" + theirs + ")", host = ours.isEmpty() ? "" : " (" + ours + ")";
        return v < PROTOCOL
                ? "Your Proliferate" + yours + " is older than your host's" + host + ", so you can't play together. Update Proliferate, then join again."
                : "Your host's Proliferate" + host + " is older than yours" + yours + ", so you can't play together. Ask your host to update, then join again.";
    }

    static String cleanDeckName(String raw) {
        String n = raw == null ? "" : raw.replaceAll("[\\p{Cntrl}<>\"`\\\\/]", "").trim();
        if (n.length() > 60) n = n.substring(0, 60).trim();
        return n.isEmpty() ? "Friend's deck" : n;
    }

    // ------------------------------------------------------------------ the friend's seat: a local connection to the game

    /** Forwards a friend's table to the game's own WebSocket (127.0.0.1:wsPort) and back. */
    final class Upstream implements Net.WsListener {
        final Session s;
        private Net.WebSocket ws;
        private final List<String> early = new ArrayList<>();
        private CompletableFuture<?> chain = CompletableFuture.completedFuture(null);
        private volatile boolean closed;

        Upstream(Session s) { this.s = s; }

        void open(String token) {
            JsonObject j = new JsonObject();
            j.addProperty("type", "join");
            j.addProperty("token", token);
            synchronized (this) { early.add(0, j.toString()); }
            connect(1);
        }

        /** R15 coordinator: a busy PC can drop one loopback connect; try three times, a second apart, before giving up. */
        private void connect(int attempt) {
            http.webSocket(URI.create("ws://127.0.0.1:" + app.wsPort() + "/"), Duration.ofSeconds(5), this)
                    .whenComplete((w, e) -> {
                        if (e != null && attempt < 3 && !closed) {
                            Thread retry = new Thread(() -> {   // R21 android: was CompletableFuture.delayedExecutor (Android 12+ only)
                                try { Thread.sleep(1000); } catch (InterruptedException ie) { return; }
                                connect(attempt + 1);
                            }, "friend-retry");
                            retry.setDaemon(true);
                            retry.start();
                            return;
                        }
                        if (e != null) {
                            s.sendJson(simple("error", "The host's game is not reachable right now."));
                            s.conn.close(1011, "game unreachable");
                            return;
                        }
                        List<String> q;
                        synchronized (this) {
                            ws = w;
                            q = new ArrayList<>(early);
                            early.clear();
                        }
                        if (closed) { w.abort(); return; }
                        for (String t : q) send(t);
                    });
        }

        void send(String text) {
            synchronized (this) {
                if (ws == null) { if (early.size() < 50) early.add(text); return; }
                Net.WebSocket w = ws;
                chain = chain.thenCompose(v -> w.sendText(text, true)).exceptionally(t -> null);
            }
        }

        void close() {
            closed = true;
            Net.WebSocket w;
            synchronized (this) { w = ws; }
            if (w == null) return;
            synchronized (this) {
                chain = chain.thenCompose(v -> w.sendClose(Net.WebSocket.NORMAL_CLOSURE, "friend left")).exceptionally(t -> { w.abort(); return null; });
            }
        }

        @Override
        public void onText(Net.WebSocket w, String t) {   // R21 android: whole messages (Net joins the fragments)
            {
                Guest g = s.guest;   // R15 live-friends (M4): the game now waits for this friend's answer (cheap prefix test)
                if (g != null && g.decisionSince == 0 && t.startsWith("{\"type\":\"decision\"")) g.decisionSince = System.currentTimeMillis();
                else if (g != null && t.startsWith("{\"type\":\"gameOver\"")) g.decisionSince = 0;
                s.conn.send(t);
            }
        }

        @Override
        public void onClose(Net.WebSocket w, int code, String reason) {
            if (!closed) s.conn.close(code, reason);
        }

        @Override
        public void onError(Net.WebSocket w, Throwable error) {
            if (!closed) s.conn.close(1011, "game connection lost");
        }
    }

    // ------------------------------------------------------------------ home network: a listener for friends only

    private final Map<String, Integer> perIp = new ConcurrentHashMap<>();
    private final Map<String, Deque<Long>> attempts = new ConcurrentHashMap<>(), fileRequests = new ConcurrentHashMap<>();
    private final Map<String, Long> blockedUntil = new ConcurrentHashMap<>();
    private final java.util.concurrent.atomic.AtomicInteger guestConns = new java.util.concurrent.atomic.AtomicInteger();

    /** Rate limit for game/lobby socket attempts (WebSocket upgrades) per address. False = refuse. */
    boolean allowAttempt(String ip) {
        return !blocked(ip) && withinRate(attempts, ip, 30);   // at most 30 socket attempts a minute from one address
    }

    /**
     * R15 live-friends: any connection (file requests included). Each static file is its own connection (no keep-alive),
     * and the table alone is ~26 modules plus styles and pictures, so the old 30-a-minute limit for every connection made
     * a plain-browser friend's table fail to load (an empty screen) right when the game started.
     */
    boolean allowConnection(String ip) {
        sweepLimits();
        return !blocked(ip) && withinRate(fileRequests, ip, 600);
    }

    /**
     * R16 upnp: with the port open to the internet, scanners from thousands of addresses reach it; the per-address
     * entries were never forgotten. Once a minute, entries with nothing in the last minute (and ended blocks) go.
     */
    private volatile long lastSweep = System.currentTimeMillis();
    void sweepLimits() {
        long now = System.currentTimeMillis();
        if (now - lastSweep < 60_000) return;
        lastSweep = now;
        sweepAt(now);
    }

    /** Forget per-address entries idle at time now (tests pass a later time). */
    void sweepAt(long now) {
        blockedUntil.values().removeIf(t -> t < now);
        for (Map<String, Deque<Long>> m : List.of(attempts, fileRequests)) {
            m.entrySet().removeIf(e -> { Deque<Long> d = e.getValue(); synchronized (d) { return d.isEmpty() || now - d.peekLast() > 60_000; } });
        }
        if (wrongCodes.size() > 10_000) wrongCodes.clear();
    }

    /** Test hook: entries kept for the per-address limits. */
    int limitEntries() { return attempts.size() + fileRequests.size() + blockedUntil.size() + wrongCodes.size(); }

    boolean blocked(String ip) {
        Long until = blockedUntil.get(ip);
        return until != null && until > System.currentTimeMillis();
    }

    private static boolean withinRate(Map<String, Deque<Long>> map, String ip, int perMinute) {
        Deque<Long> d = map.computeIfAbsent(ip, k -> new ArrayDeque<>());
        long now = System.currentTimeMillis();
        synchronized (d) {
            while (!d.isEmpty() && now - d.peekFirst() > 60_000) d.removeFirst();
            d.addLast(now);
            return d.size() <= perMinute;
        }
    }

    private final Map<String, Integer> wrongCodes = new ConcurrentHashMap<>();

    void wrongCode(String ip) {
        int n = wrongCodes.merge(ip, 1, Integer::sum);
        if (n >= 10) {   // ten wrong room codes: that address waits 10 minutes
            blockedUntil.put(ip, System.currentTimeMillis() + 10 * 60_000);
            wrongCodes.remove(ip);
        }
    }

    final class LanListener {
        final Room r;
        EventLoopGroup boss, workers;
        io.netty.channel.Channel server;

        LanListener(Room r) { this.r = r; }

        void start() throws Exception {
            boss = new NioEventLoopGroup(1);
            workers = new NioEventLoopGroup(2);
            try {
                server = new ServerBootstrap().group(boss, workers).channel(NioServerSocketChannel.class)
                        .childHandler(new ChannelInitializer<SocketChannel>() {
                            @Override
                            protected void initChannel(SocketChannel ch) {
                                ch.pipeline().addLast(new HttpServerCodec(4096, 8192, 8192),
                                        new HttpObjectAggregator(16 * 1024),
                                        new GateHandler(r));
                                // R15 wire: permessage-deflate when the friend's browser asks for it (WireSize); inbound
                                // messages stay limited to MAX_FRAME after inflating
                                if (WireSize.DEFLATE) ch.pipeline().addLast(WireSize.deflateHandler(MAX_FRAME));
                                ch.pipeline().addLast(new WebSocketServerProtocolHandler("/", null, WireSize.DEFLATE, MAX_FRAME),
                                        new WebSocketFrameAggregator(MAX_FRAME),
                                        new GuestFrameHandler(r));
                            }
                        }).bind(new InetSocketAddress(bind, lanPort)).sync().channel();
            } catch (Exception e) {
                stop();
                throw e;
            }
        }

        void stop() {
            if (server != null) server.close();
            if (boss != null) boss.shutdownGracefully();
            if (workers != null) workers.shutdownGracefully();
        }
    }

    /**
     * R16 upnp (security): an internet-facing port must not let idle sockets pile up. A connection has HANDSHAKE_SECONDS
     * to send its request (a slowloris that trickles headers is cut), and a friend's socket has FIRST_MESSAGE_SECONDS to
     * say hello or join after the WebSocket opened.
     */
    static int HANDSHAKE_SECONDS = 10, FIRST_MESSAGE_SECONDS = 30;
    private static final io.netty.util.AttributeKey<Boolean> UPGRADED = io.netty.util.AttributeKey.valueOf("proliferate.upgraded");

    private static String ipOf(ChannelHandlerContext ctx) {
        var a = ctx.channel().remoteAddress();
        return a instanceof InetSocketAddress i && i.getAddress() != null ? i.getAddress().getHostAddress() : "?";
    }

    /** Lets through only "GET /r/<room code>" WebSocket upgrades; plain GETs may load the static table files. */
    private final class GateHandler extends SimpleChannelInboundHandler<FullHttpRequest> {
        final Room r;
        boolean counted;

        GateHandler(Room r) { super(false); this.r = r; }

        @Override
        public void channelActive(ChannelHandlerContext ctx) throws Exception {
            String ip = ipOf(ctx);
            if (!allowConnection(ip) || guestConns.get() >= MAX_GUEST_CONNS || perIp.getOrDefault(ip, 0) >= MAX_CONNS_PER_IP) {
                ctx.close();
                return;
            }
            counted = true;
            guestConns.incrementAndGet();
            perIp.merge(ip, 1, Integer::sum);
            // R16 upnp: no request (or no finished WebSocket handshake) in time: closed
            ctx.executor().schedule(() -> { if (ctx.channel().isActive() && !Boolean.TRUE.equals(ctx.channel().attr(UPGRADED).get())) ctx.close(); },
                    HANDSHAKE_SECONDS, java.util.concurrent.TimeUnit.SECONDS);
            super.channelActive(ctx);
        }

        @Override
        public void channelInactive(ChannelHandlerContext ctx) throws Exception {
            if (counted) {
                counted = false;
                guestConns.decrementAndGet();
                perIp.computeIfPresent(ipOf(ctx), (k, v) -> v <= 1 ? null : v - 1);
            }
            super.channelInactive(ctx);
        }

        @Override
        protected void channelRead0(ChannelHandlerContext ctx, FullHttpRequest req) throws Exception {
            String path = req.uri().replaceAll("[?#].*", "");
            boolean upgrade = "websocket".equalsIgnoreCase(req.headers().get("Upgrade"));
            String code = path.matches("/r/[A-Za-z0-9]{4,12}/?") ? path.replaceAll("^/r/|/$", "") : null;
            boolean codeOk = code != null && room == r && r.code.equalsIgnoreCase(code);
            if (upgrade) {
                if (!allowAttempt(ipOf(ctx))) {   // R15 live-friends: the strict limit is for sockets only
                    req.release();
                    respond(ctx, HttpResponseStatus.TOO_MANY_REQUESTS, "text/plain; charset=utf-8", "Slow down.".getBytes(StandardCharsets.UTF_8), false);
                    return;
                }
                if (!codeOk) {
                    wrongCode(ipOf(ctx));
                    req.release();
                    respond(ctx, HttpResponseStatus.NOT_FOUND, "text/plain; charset=utf-8", "No such room.".getBytes(StandardCharsets.UTF_8), false);
                    return;
                }
                req.setUri("/");
                ctx.fireChannelRead(req);   // the WebSocket handshake
                return;
            }
            try {
                if (!req.method().name().equals("GET") && !req.method().name().equals("HEAD")) {
                    respond(ctx, HttpResponseStatus.METHOD_NOT_ALLOWED, "text/plain", new byte[0], false);
                } else if (code != null) {
                    if (!codeOk) { wrongCode(ipOf(ctx)); respond(ctx, HttpResponseStatus.NOT_FOUND, "text/plain; charset=utf-8", "No such room.".getBytes(StandardCharsets.UTF_8), false); }
                    else serveStatic(ctx, "join.html");
                } else if (path.startsWith("/app/")) {
                    serveStatic(ctx, path.substring("/app/".length()));
                } else if (path.equals("/pic")) {
                    respond(ctx, HttpResponseStatus.NO_CONTENT, "image/jpeg", new byte[0], true);   // friends' pictures come from Scryfall
                } else {
                    respond(ctx, HttpResponseStatus.NOT_FOUND, "text/plain; charset=utf-8", "Not found.".getBytes(StandardCharsets.UTF_8), false);
                }
            } finally {
                req.release();
            }
        }
    }

    /** Static files a friend's plain browser needs for the table; nothing else from the app folder. */
    static boolean staticAllowed(String rel) {
        if (rel.isEmpty() || rel.contains("..") || rel.contains("\\") || rel.contains(":") || rel.contains("\0") || rel.contains("//")) return false;
        if (rel.startsWith("table/fixtures/") || rel.equals("table/standalone.html")) return false;
        return rel.equals("join.html") || rel.equals("app.css") || rel.equals("online.css")
                || rel.startsWith("table/") || rel.startsWith("common/") || rel.startsWith("assets/");
    }

    private void serveStatic(ChannelHandlerContext ctx, String rel) throws IOException {
        Path root = app.appDir();
        Path f = root.resolve(rel).normalize();
        if (!staticAllowed(rel) || !f.startsWith(root) || !Files.isRegularFile(f)) {
            respond(ctx, HttpResponseStatus.NOT_FOUND, "text/plain; charset=utf-8", "Not found.".getBytes(StandardCharsets.UTF_8), false);
            return;
        }
        String type = AppServer.type(f.getFileName().toString());
        boolean audio = type.startsWith("audio/");
        respond(ctx, HttpResponseStatus.OK, type, Files.readAllBytes(f), audio);
    }

    private static void respond(ChannelHandlerContext ctx, HttpResponseStatus status, String type, byte[] body, boolean cache) {
        FullHttpResponse resp = new DefaultFullHttpResponse(HttpVersion.HTTP_1_1, status, Unpooled.wrappedBuffer(body));
        resp.headers().set("Content-Type", type);
        resp.headers().set("Content-Length", body.length);
        resp.headers().set("Cache-Control", cache ? "max-age=3600" : "no-store");
        resp.headers().set("X-Content-Type-Options", "nosniff");
        resp.headers().set("Referrer-Policy", "no-referrer");
        // R15 live-friends: say that the connection closes after this answer; without it a client could reuse the
        // closing connection for its next request (seen: an online test request that never got an answer)
        resp.headers().set("Connection", "close");
        ctx.writeAndFlush(resp).addListener(ChannelFutureListener.CLOSE);
    }

    /** A friend's WebSocket on the home-network listener. */
    private final class GuestFrameHandler extends SimpleChannelInboundHandler<WebSocketFrame> {
        final Room r;
        Session session;

        GuestFrameHandler(Room r) { this.r = r; }

        @Override
        public void userEventTriggered(ChannelHandlerContext ctx, Object evt) throws Exception {
            if (evt instanceof WebSocketServerProtocolHandler.HandshakeComplete) {
                io.netty.channel.Channel ch = ctx.channel();
                String ip = ipOf(ctx);
                session = new Session(new Conn() {
                    @Override public void send(String text) { if (ch.isActive()) { WireSize.noteSize("friend (home network)", text); ch.writeAndFlush(new TextWebSocketFrame(text)); } }   // R15 wire
                    @Override public void close(int code, String reason) {
                        if (!ch.isActive()) return;
                        int c = code == 1005 || code == 1006 || code < 1000 ? 1000 : code;
                        ch.writeAndFlush(new CloseWebSocketFrame(c, reason == null ? "" : reason)).addListener(ChannelFutureListener.CLOSE);
                    }
                    @Override public String via() { return viaFor(ip); }   // R16 upnp: "internet" for a friend through the router
                    @Override public String address() { return ip; }
                }, r);
                // R16 upnp: the socket is open; it must say hello (lobby) or join (table) soon
                ch.attr(UPGRADED).set(true);
                Session s0 = session;
                ctx.executor().schedule(() -> { if (ch.isActive() && s0.kind == null) ch.close(); }, FIRST_MESSAGE_SECONDS, java.util.concurrent.TimeUnit.SECONDS);
            }
            super.userEventTriggered(ctx, evt);
        }

        @Override
        protected void channelRead0(ChannelHandlerContext ctx, WebSocketFrame frame) {
            if (!(frame instanceof TextWebSocketFrame t)) { ctx.close(); return; }
            if (session != null) session.onText(t.text());
        }

        @Override
        public void channelInactive(ChannelHandlerContext ctx) throws Exception {
            if (session != null) session.onClose();
            session = null;
            super.channelInactive(ctx);
        }

        @Override
        public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
            ctx.close();   // too big, bad frame, broken connection: the friend's table reconnects
        }
    }

    // ------------------------------------------------------------------ online: the outgoing link to the relay

    /**
     * The host's link to the relay (tools/relay/Relay.java, docs/MULTIPLAYER.md). Text frames, first letter = kind:
     *   host -> relay  "H<room>:<key>" register (the key lets the same host take its room back after a drop),
     *                  "M<id>:<text>" to friend id, "C<id>:<code>:<reason>" close friend id
     *   relay -> host  "K<room>" registered, "E<reason>" refused (e.g. "Etaken"), "O<id>" a friend connected,
     *                  "M<id>:<text>" from friend id, "C<id>" friend id left
     * The relay only forwards; it stores nothing. A dropped link is retried with backoff while hosting.
     */
    final class RelayLink implements Net.WsListener {
        final Room r;
        final String base;
        private volatile Net.WebSocket ws;
        private CompletableFuture<?> chain = CompletableFuture.completedFuture(null);
        private final Map<Integer, Session> sessions = new ConcurrentHashMap<>();
        private volatile boolean closed;
        /** R15 live-friends: the relay refused this room for good (traffic limit, too many rooms): no more retries. */
        private volatile boolean refused;
        private int backoff = 2;

        RelayLink(Room r, String base) { this.r = r; this.base = base; }

        void connect() {
            if (closed) return;
            r.relayStatus = "connecting";
            http.webSocket(URI.create(base + "/host"), Duration.ofSeconds(10), this)
                    .whenComplete((w, e) -> {
                        if (e != null) {
                            r.relayError = "Could not reach the relay (" + rootCause(e) + ").";
                            r.relayStatus = "error";
                            retry();
                        }
                    });
        }

        private String rootCause(Throwable e) {
            Throwable t = e;
            while (t.getCause() != null) t = t.getCause();
            return t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
        }

        private void retry() {
            if (closed || refused || room != r) return;
            int wait = backoff;
            backoff = Math.min(30, backoff * 2);
            Thread t = new Thread(() -> {
                try { Thread.sleep(wait * 1000L); } catch (InterruptedException ie) { return; }
                connect();
            }, "relay-retry");
            t.setDaemon(true);
            t.start();
        }

        void send(String text) {
            Net.WebSocket w = ws;
            if (w == null) return;
            synchronized (this) {
                chain = chain.thenCompose(v -> w.sendText(text, true)).exceptionally(t -> null);
            }
        }

        void close() {
            closed = true;
            for (Session s : sessions.values()) s.onClose();
            sessions.clear();
            Net.WebSocket w = ws;
            if (w != null) synchronized (this) { chain = chain.thenCompose(v -> w.sendClose(Net.WebSocket.NORMAL_CLOSURE, "closed")).exceptionally(t -> { w.abort(); return null; }); }
        }

        @Override
        public void onOpen(Net.WebSocket w) {
            ws = w;
            send("H" + r.code + ":" + r.key);
        }

        @Override
        public void onText(Net.WebSocket w, String t) {   // R21 android: whole messages (Net joins the fragments)
            try { handle(t); } catch (RuntimeException e) { System.err.println("Online: relay message failed: " + e); }
        }

        private void handle(String t) {
            if (t.isEmpty()) return;
            char k = t.charAt(0);
            String rest = t.substring(1);
            switch (k) {
                case 'K' -> { r.relayStatus = "ready"; r.relayError = null; backoff = 2; System.err.println("Online: room " + r.code + " is open on the relay"); }
                case 'E' -> {
                    if (rest.startsWith("taken")) {
                        synchronized (OnlineHost.this) {
                            if (r.guests.isEmpty()) {   // nobody has the code yet: take another one
                                r.code = newCode();
                                send("H" + r.code + ":" + r.key);
                                return;
                            }
                        }
                    }
                    r.relayStatus = "error";
                    // R15 live-friends: the relay's traffic budget (M5) and other refusals in plain words
                    if (rest.startsWith("limit") || rest.startsWith("toomany")) refused = true;
                    r.relayError = rest.startsWith("limit") ? "The online relay's traffic limit for this room was reached, so online play stopped. Friends on your home network can still join; for online play, open a new room later."
                            : rest.startsWith("toomany") ? "The online relay allows only a few rooms from one internet address at a time. Close another room, then open this one again."
                            : rest.startsWith("full") ? "The online relay is full right now; it tries again by itself."
                            : "The relay refused the room: " + rest;
                }
                case 'O' -> {
                    int id = Integer.parseInt(rest.trim());
                    Session s = new Session(new Conn() {
                        @Override public void send(String text) { RelayLink.this.send("M" + id + ":" + WireSize.fitForRelay(text)); }   // R15 wire: never over the relay's 2 MB frame limit
                        @Override public void close(int code, String reason) {
                            if (sessions.remove(id) == null) return;
                            int c = code == 1005 || code == 1006 || code < 1000 ? 1000 : code;
                            RelayLink.this.send("C" + id + ":" + c + ":" + (reason == null ? "" : reason.replace(':', ' ')));
                        }
                        @Override public String via() { return "online"; }
                        @Override public String address() { return "relay"; }
                    }, r);
                    sessions.put(id, s);
                }
                case 'M' -> {
                    int c = rest.indexOf(':');
                    if (c < 0) return;
                    Session s = sessions.get(Integer.parseInt(rest.substring(0, c)));
                    if (s != null) s.onText(rest.substring(c + 1));
                }
                case 'C' -> {
                    int c = rest.indexOf(':');
                    Session s = sessions.remove(Integer.parseInt(c < 0 ? rest.trim() : rest.substring(0, c)));
                    if (s != null) s.onClose();
                }
                default -> { /* unknown: ignore (newer relay) */ }
            }
        }

        @Override
        public void onClose(Net.WebSocket w, int code, String reason) {
            lost("the relay closed the link" + (reason == null || reason.isEmpty() ? "" : ": " + reason));
        }

        @Override
        public void onError(Net.WebSocket w, Throwable error) {
            lost(rootCause(error));
        }

        private void lost(String why) {
            ws = null;
            for (Session s : sessions.values()) s.onClose();
            sessions.clear();
            if (closed || refused) return;   // R15 live-friends: a refusal keeps its message
            r.relayStatus = "connecting";
            r.relayError = "Reconnecting to the relay (" + why + ")...";
            retry();
        }
    }
}
