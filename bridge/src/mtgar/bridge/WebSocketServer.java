// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpServerCodec;
import io.netty.handler.codec.http.websocketx.CloseWebSocketFrame;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocketServerProtocolHandler;

/**
 * A small WebSocket server (Netty, already inside Forge's jar) so clients such as a Quest headset
 * can play over the network. Each message is one JSON object in one text frame.
 *
 * Connecting: open ws://<this computer's IP>:<port>/ and send {"type":"join","seat":1}
 * (or just {"type":"join"} for the first free seat). The server answers
 * {"type":"welcome","seat":1,"name":"You","token":"..."}; after that the messages are the same as over stdin/stdout.
 * Binding to 0.0.0.0 means other devices on your home network (LAN) can connect.
 *
 * Reconnect: keep the "token" from the welcome. If the connection drops, the game simply waits for that
 * seat (it does NOT concede). Connect again and send {"type":"join","token":"..."}: the server answers
 * {"type":"welcome",...,"rejoined":true,"state":{latest view}} and re-sends the open decision, if any.
 * 0.3.3 (J-38): a first join may carry a random "key" (16 to 100 characters). If its welcome never arrives, the client has no
 * token; a later {"type":"join","key":"..."} with the same key then takes the seat back, answered like a rejoin with the token.
 * If nobody rejoins within the grace time (default 5 minutes), the seat concedes (simple and predictable).
 */
public class WebSocketServer {
    private static final JsonObject DISCONNECTED = new JsonObject();   // marker put in a seat's queue on disconnect
    private static final JsonObject FORFEIT = new JsonObject();        // R15 live-friends: marker: the host removed this seat

    private final String host;
    private final int port;
    private final Map<Integer, Seat> seats = new ConcurrentHashMap<>();
    private EventLoopGroup boss;
    private EventLoopGroup workers;
    /** How long a disconnected seat may stay away before it concedes (milliseconds). */
    private volatile long graceMillis = 5 * 60 * 1000;
    private final java.util.concurrent.atomic.AtomicLong connections = new java.util.concurrent.atomic.AtomicLong();   // counted as they come in

    public WebSocketServer(String host, int port) {
        this.host = host;
        this.port = port;
    }

    public void setGraceSeconds(long seconds) { graceMillis = seconds * 1000; }

    /**
     * R14 release: may a WebSocket handshake with these headers connect? No Origin = not a web page (the app's own Java
     * clients, OnlineHost's guest link, test clients): yes. A web page: its origin must be this computer
     * (127.0.0.1 / localhost / [::1], any port). On a server bound to this computer only, the Host header must name this
     * computer too (stops DNS rebinding). On a server bound to the network (the developer "live" mode), a page served by
     * this same server (Origin = http://<Host>) is also fine.
     */
    static boolean originAllowed(String bindHost, String hostHeader, String origin) {
        boolean localOnly = bindHost != null && TesterServer.loopbackHost(bindHost.contains(":") && !bindHost.startsWith("[") ? "[" + bindHost + "]" : bindHost);
        if (localOnly && hostHeader != null && !TesterServer.loopbackHost(hostHeader)) return false;
        if (origin == null) return true;
        try {
            java.net.URI u = java.net.URI.create(origin.trim());
            if (!("http".equals(u.getScheme()) || "https".equals(u.getScheme())) || u.getHost() == null) return false;
            String authority = u.getHost() + (u.getPort() > 0 ? ":" + u.getPort() : "");
            if (TesterServer.loopbackHost(authority)) return true;
            return !localOnly && hostHeader != null && u.getRawAuthority() != null && u.getRawAuthority().equalsIgnoreCase(hostHeader.trim());
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Reserve a seat for a remote player; the returned Channel works once a client has joined it. */
    public Channel seat(int number, String name) {
        return seat(number, name, null);
    }

    /**
     * R10 play with friends: a seat whose token is chosen beforehand (OnlineHost hands it to the guest in the lobby).
     * Such a seat can only ever be joined with {"type":"join","token":...}; the first join with it is a normal join
     * (no "rejoined"). token == null = a random token, given out in the welcome (the old behaviour).
     */
    public Channel seat(int number, String name, String token) {
        Seat s = new Seat(number, name, token);
        seats.put(number, s);
        return s;
    }

    public void start() throws InterruptedException {
        boss = new NioEventLoopGroup(1);
        workers = new NioEventLoopGroup(2);
        new ServerBootstrap().group(boss, workers)
                .channel(NioServerSocketChannel.class)
                // 0.3.3 (GitHub issue #1): stated, not left to the platform default: on macOS / Linux the last game's
                // connections wait ~60 s in TIME_WAIT, and only a reusable address can be bound again meanwhile. Never on
                // Windows, where SO_REUSEADDR would let another program bind the same port.
                .option(io.netty.channel.ChannelOption.SO_REUSEADDR, AppServer.REUSE_ADDRESS)
                .childHandler(new ChannelInitializer<SocketChannel>() {
                    @Override
                    protected void initChannel(SocketChannel ch) {
                        ch.pipeline().addLast(new HttpServerCodec(),
                                new HttpObjectAggregator(1 << 20),
                                new PageHandler());   // plain browser requests get the desktop test window page
                        // R15 wire: permessage-deflate when the client asks for it (browsers do; see WireSize)
                        if (WireSize.DEFLATE) ch.pipeline().addLast(WireSize.deflateHandler(1 << 22));
                        ch.pipeline().addLast(new WebSocketServerProtocolHandler("/", null, WireSize.DEFLATE, 1 << 22),
                                new FrameHandler());
                    }
                })
                .bind(host, port).sync();
        System.err.println("Bridge WebSocket server listening on ws://" + host + ":" + port + "/");
        if (page != null) System.err.println("Desktop test window: http://localhost:" + port + "/window");
    }

    /** The HTML file served at http://<host>:<port>/window (read on every request, so edits show on refresh). */
    private volatile java.nio.file.Path page;

    public void setPage(java.nio.file.Path htmlFile) { page = htmlFile; }

    /**
     * Serves the desktop test window: a normal browser GET (no WebSocket "Upgrade" header) for "/" or
     * "/window" gets the HTML page. Everything else goes on to the WebSocket handler.
     */
    private class PageHandler extends SimpleChannelInboundHandler<io.netty.handler.codec.http.FullHttpRequest> {
        PageHandler() { super(false); }   // we pass requests on ourselves, so don't free them here

        @Override
        protected void channelRead0(ChannelHandlerContext ctx, io.netty.handler.codec.http.FullHttpRequest req) throws Exception {
            String path = req.uri().replaceAll("\\?.*", "");
            boolean upgrade = req.headers().contains("Upgrade");
            if (upgrade && !originAllowed(host, req.headers().get("Host"), req.headers().get("Origin"))) {
                // R14 release: browsers let ANY web page open a WebSocket to 127.0.0.1 (no same-origin rule for
                // WebSockets), which could take a free seat or watch a game. Only this computer's own pages may connect.
                req.release();
                var resp = new io.netty.handler.codec.http.DefaultFullHttpResponse(io.netty.handler.codec.http.HttpVersion.HTTP_1_1,
                        io.netty.handler.codec.http.HttpResponseStatus.FORBIDDEN, io.netty.buffer.Unpooled.EMPTY_BUFFER);
                resp.headers().set("Content-Length", 0);
                ctx.writeAndFlush(resp).addListener(ChannelFutureListener.CLOSE);
                return;
            }
            if (!upgrade && page != null && (path.equals("/play") || path.startsWith("/play/") || path.equals("/pic"))) {
                try { servePlay(ctx, req, path); } finally { req.release(); }
                return;
            }
            if (upgrade || page == null || !(path.equals("/") || path.equals("/window"))) {
                ctx.fireChannelRead(req);   // a WebSocket connection: let the next handler do the handshake
                return;
            }
            req.release();
            byte[] html = java.nio.file.Files.readAllBytes(page);
            var resp = new io.netty.handler.codec.http.DefaultFullHttpResponse(io.netty.handler.codec.http.HttpVersion.HTTP_1_1,
                    io.netty.handler.codec.http.HttpResponseStatus.OK, io.netty.buffer.Unpooled.wrappedBuffer(html));
            resp.headers().set("Content-Type", "text/html; charset=utf-8");
            resp.headers().set("Content-Length", html.length);
            resp.headers().set("Cache-Control", "no-store");
            ctx.writeAndFlush(resp).addListener(ChannelFutureListener.CLOSE);
        }
    }

    /** Folders searched for already-downloaded card images (Forge / NeoForge caches): dir/SET/Name[art].fullborder.jpg */
    private final java.util.List<java.nio.file.Path> picDirs = new java.util.ArrayList<>();
    public void addPicDir(java.nio.file.Path dir) { if (java.nio.file.Files.isDirectory(dir)) picDirs.add(dir); }

    private static final java.util.Map<String, String> TYPES = java.util.Map.of(
            "html", "text/html; charset=utf-8", "js", "text/javascript; charset=utf-8", "css", "text/css; charset=utf-8",
            "svg", "image/svg+xml", "png", "image/png", "jpg", "image/jpeg", "json", "application/json");

    /**
     * The new table client (bridge/web/play/, served at /play) and local card images (/pic?set=&name=&art=).
     * Files are read on every request, so edits show on refresh. /pic answers 404 when no local image exists;
     * the client then falls back to Scryfall.
     */
    private void servePlay(ChannelHandlerContext ctx, io.netty.handler.codec.http.FullHttpRequest req, String path) throws Exception {
        java.nio.file.Path file = null;
        if (path.equals("/pic")) {
            var q = new io.netty.handler.codec.http.QueryStringDecoder(req.uri()).parameters();
            String set = q.getOrDefault("set", java.util.List.of("")).get(0).replaceAll("[^A-Za-z0-9_]", "");
            String name = q.getOrDefault("name", java.util.List.of("")).get(0).replaceAll("[\\\\/:*?\"<>|]", "");
            String art = q.getOrDefault("art", java.util.List.of("")).get(0).replaceAll("[^0-9]", "");
            outer:
            for (java.nio.file.Path dir : picDirs) {
                for (String n : new String[]{name + art, name, name + "1"}) {
                    java.nio.file.Path f = dir.resolve(set).resolve(n + ".fullborder.jpg").normalize();
                    if (!set.isEmpty() && f.startsWith(dir) && java.nio.file.Files.exists(f)) { file = f; break outer; }
                }
            }
        } else {
            java.nio.file.Path root = page.getParent().resolve("play").normalize();
            String rel = path.equals("/play") || path.equals("/play/") ? "index.html" : path.substring("/play/".length());
            java.nio.file.Path f = root.resolve(rel).normalize();
            if (f.startsWith(root) && java.nio.file.Files.isRegularFile(f)) file = f;
        }
        io.netty.handler.codec.http.FullHttpResponse resp;
        if (file == null) {
            // #36: a missing picture is 204 No Content (no console error in the browser); other missing files 404
            resp = new io.netty.handler.codec.http.DefaultFullHttpResponse(io.netty.handler.codec.http.HttpVersion.HTTP_1_1,
                    path.equals("/pic") ? io.netty.handler.codec.http.HttpResponseStatus.NO_CONTENT
                            : io.netty.handler.codec.http.HttpResponseStatus.NOT_FOUND, io.netty.buffer.Unpooled.EMPTY_BUFFER);
            if (!path.equals("/pic")) resp.headers().set("Content-Length", 0);
        } else {
            byte[] body = java.nio.file.Files.readAllBytes(file);
            String fn = file.getFileName().toString();
            String ext = fn.substring(fn.lastIndexOf('.') + 1).toLowerCase();
            resp = new io.netty.handler.codec.http.DefaultFullHttpResponse(io.netty.handler.codec.http.HttpVersion.HTTP_1_1,
                    io.netty.handler.codec.http.HttpResponseStatus.OK, io.netty.buffer.Unpooled.wrappedBuffer(body));
            resp.headers().set("Content-Type", TYPES.getOrDefault(ext, "application/octet-stream"));
            resp.headers().set("Content-Length", body.length);
            resp.headers().set("Cache-Control", path.equals("/pic") ? "max-age=86400" : "no-store");
        }
        ctx.writeAndFlush(resp).addListener(ChannelFutureListener.CLOSE);
    }

    /** Block until every reserved seat has a connected client. */
    public void awaitAllSeats() throws InterruptedException {
        for (Seat s : seats.values()) s.joined.await();
    }

    /**
     * R10 play with friends: wait (forever) for the seat "first" (the host's own table), then up to otherMillis for the
     * other seats. A seat still empty after that counts as disconnected from now on: the game starts without waiting,
     * and that seat concedes after the grace time unless its player joins (with its token) before. So one friend whose
     * connection never comes up cannot hold the game back for everyone.
     */
    public void awaitSeats(int first, long otherMillis) throws InterruptedException {
        Seat f = seats.get(first);
        if (f != null) f.joined.await();
        long deadline = System.currentTimeMillis() + otherMillis;
        for (Seat s : seats.values()) {
            if (s == f) continue;
            // R15 live-friends: while a friend's table is still connecting (after a short grace, so a normal start does not
            // flicker), the others see "Waiting for Gus…", repeated every 5 s; that also keeps the host's table from
            // looking stalled (and reconnecting itself) during the up-to-a-minute wait
            long left = deadline - System.currentTimeMillis();
            boolean in = left > 0 && s.joined.await(Math.min(left, 1500), java.util.concurrent.TimeUnit.MILLISECONDS), shown = false;
            while (!in && (left = deadline - System.currentTimeMillis()) > 0) {
                waitingFor(s, "join", false);
                shown = true;
                in = s.joined.await(Math.min(left, 5000), java.util.concurrent.TimeUnit.MILLISECONDS);
            }
            if (shown && in) waitingFor(s, null, false);
            if (in) continue;
            synchronized (s) {
                if (s.connection != null || s.joined.getCount() == 0) continue;
                s.disconnectedAt = System.currentTimeMillis();
                s.incoming.add(DISCONNECTED);
                s.absent = true;
            }
            System.err.println("Seat " + s.number + " (" + s.name + ") did not connect in time; the game starts, the seat has "
                    + graceMillis / 1000 + " s to join");
        }
    }

    /**
     * R10: tell every other connected seat whose decision the game waits for: {"type":"waitingFor","seat":2,"name":"Bob",
     * "kind":"block"} when a decision goes out, {"type":"waitingFor","seat":2,"name":null} once it is answered, and
     * {"type":"waitingFor","seat":2,"name":"Bob","disconnected":true,"graceLeft":180} while the game waits for a dropped seat
     * to come back. Only in games with more than one remote (bridge) seat; clients that don't know the message ignore it.
     */
    private void tellOthers(Seat from, JsonObject msg) {
        if (seats.size() < 2) return;
        String text = msg.toString();
        for (Seat s : seats.values()) {
            if (s == from) continue;
            synchronized (s) {
                io.netty.channel.Channel c = s.connection;
                if (c != null) c.writeAndFlush(new TextWebSocketFrame(text));
            }
        }
    }

    private void waitingFor(Seat seat, String kind, boolean disconnected) {
        if (seats.size() < 2) return;
        JsonObject w = new JsonObject();
        w.addProperty("type", "waitingFor");
        w.addProperty("seat", seat.number);
        w.addProperty("name", kind == null && !disconnected ? null : seat.name);
        if (kind != null) w.addProperty("kind", kind);
        if (disconnected) {
            w.addProperty("disconnected", true);
            w.addProperty("graceLeft", Math.max(0, (seat.disconnectedAt + graceMillis - System.currentTimeMillis()) / 1000));
        }
        tellOthers(seat, w);
    }

    /**
     * R15 live-friends (M4): the host removed this friend's seat mid-game (they stayed connected but stopped answering,
     * which the grace time does not cover). The seat concedes at once if the game waits for it (else at its next
     * decision), its connection gets {"type":"ended","reason"} and close 4001, and its token never joins again.
     * Only seats whose token was handed out by OnlineHost. False = no such seat.
     */
    public boolean forfeit(String token, String reason) {
        Seat seat = null;
        for (Seat s : seats.values()) if (s.presetToken && token != null && java.security.MessageDigest.isEqual(s.token.getBytes(), token.getBytes())) seat = s;
        if (seat == null) return false;
        io.netty.channel.Channel c;
        synchronized (seat) {
            seat.forfeited = true;
            c = seat.connection;
            seat.connection = null;   // its close is not a disconnect any more (channelInactive ignores it)
        }
        seat.incoming.add(FORFEIT);
        if (c != null) {
            JsonObject ended = new JsonObject();
            ended.addProperty("type", "ended");
            ended.addProperty("reason", reason == null ? "The host removed you from the game." : reason);
            c.writeAndFlush(new TextWebSocketFrame(ended.toString()));
            c.writeAndFlush(new CloseWebSocketFrame(4001, "ended")).addListener(ChannelFutureListener.CLOSE);
        }
        System.err.println("Seat " + seat.number + " (" + seat.name + ") was removed by the host; it concedes");
        return true;
    }

    /**
     * R22 gamestart: a message could not be ENCODED for this connection (not a dropped connection: that is a
     * ClosedChannelException and the table reconnects). It would fail the same way every time, so the table would wait
     * forever on an empty board ("Connecting..."). Close with 4002 and the reason in words: the table shows it instead.
     * Close frames bypass the compression extension, so this one still goes out.
     */
    static void unsendable(io.netty.channel.Channel c, Throwable cause) {
        if (c == null || cause == null || !c.isActive()) return;
        Throwable root = cause;
        while (root.getCause() != null && root.getCause() != root) root = root.getCause();
        boolean broken = cause instanceof io.netty.handler.codec.EncoderException || cause instanceof Error || root instanceof Error;
        if (!broken) return;
        String why = "The game server could not send the game to this screen (" + root.getClass().getSimpleName() + ").";
        if (why.length() > 120) why = "The game server could not send the game to this screen.";
        c.writeAndFlush(new CloseWebSocketFrame(4002, why)).addListener(ChannelFutureListener.CLOSE);
    }

    private static JsonObject concedeReply() {
        JsonObject c = new JsonObject();
        c.addProperty("concede", true);
        return c;
    }

    private volatile boolean stopping = false;

    public void stop() {
        stop(null);
    }

    /**
     * Stop the server. reason != null (the game was ended from outside: the app's stop, a new game replacing this one,
     * quitting): each connected client first gets {"type":"ended","reason":"..."} and the connection is closed with
     * code 4001 "ended", so the client can show "This game has ended" instead of reconnecting (QA R2-12).
     */
    public void stop(String reason) {
        stopping = true;
        for (Seat s : seats.values()) {
            io.netty.channel.Channel c = s.connection;
            if (c == null) continue;
            if (reason != null) {
                JsonObject ended = new JsonObject();
                ended.addProperty("type", "ended");
                ended.addProperty("reason", reason);
                c.writeAndFlush(new TextWebSocketFrame(ended.toString()));
                c.writeAndFlush(new CloseWebSocketFrame(4001, "ended")).addListener(ChannelFutureListener.CLOSE);
            } else {
                // A polite "goodbye" frame, sent after any messages still queued (like gameOver)
                c.writeAndFlush(new CloseWebSocketFrame()).addListener(ChannelFutureListener.CLOSE);
            }
        }
        try { Thread.sleep(200); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        if (boss != null) boss.shutdownGracefully();
        if (workers != null) workers.shutdownGracefully();
    }

    /** One seat's pipe: messages from the client queue up until the game asks for them. */
    private class Seat implements Channel {
        final int number;
        final String name;
        final String token;   // secret for (re)joining this seat
        final boolean presetToken;   // R10: chosen by OnlineHost: only a join with this token takes the seat
        volatile boolean absent;      // R10: never joined before the game started (see awaitSeats)
        volatile boolean forfeited;   // R15 live-friends: the host removed this seat (see forfeit)
        final BlockingQueue<JsonObject> incoming = new LinkedBlockingQueue<>();
        final CountDownLatch joined = new CountDownLatch(1);
        volatile String joinKey;      // 0.3.3 (J-38): the "key" of the first join, null = none. Never logged, never sent
        volatile io.netty.channel.Channel connection;
        volatile long connectionNumber;   // 0.3.3 (J-38): ... and its place in the order the connections came in
        volatile long disconnectedAt;
        // Remembered so a rejoining client can catch up:
        volatile JsonObject lastState;         // the newest "state" we sent
        /** 0.3.3 (A143): the page on THIS connection has said it reads a packed stack; a new connection starts at false. */
        volatile boolean readsPacked;
        volatile JsonObject lastPause;         // R19 pause: the newest {"type":"pause"} (a rejoin's welcome repeats it)
        volatile JsonObject pendingDecision;   // the decision waiting for an answer (null = none)
        volatile JsonObject lastDecision;      // the newest decision sent (answered or not), for "noDecision"
        // 0.3.3 (J-18: a friend who came back after the end saw the last board and no result). Set under the seat's lock.
        volatile JsonObject lastOver;          // the finished game's "gameOver" as this seat got it, until the next game begins
        // 0.3.3 (J-18: back after the time was up, a friend was out and still got the old question on the old board). Set under the seat's lock.
        volatile boolean timedOut;             // the time ran out in this game: no old question or board for whoever comes back
        private boolean shownOut;              // ... and a board that shows this player as out was sent since
        private boolean tellTimedOut;          // ... and they haven't been told why yet
        private boolean betweenGames;          // 0.3.3: the result is out and nothing of the next game yet: an answer that comes now is the last game's. Under the seat's lock.
        private boolean played;                // ... a result went out since the last game began (a late board of that game doesn't undo it, as it does betweenGames)
        volatile java.util.function.Consumer<JsonObject> settingsSink;   // R15 table-polish (LO-14): see Channel.onSettings

        @Override
        public void onSettings(java.util.function.Consumer<JsonObject> sink) {
            settingsSink = sink;
            // 0.3.3 (J-18): a new game begins (LiveGame.play), its first board comes later: until then no board, result or
            // "away too long" of the last one (timedOut stays until that board: an answer to the old question is still ignored)
            synchronized (this) { lastOver = lastState = null; tellTimedOut = false; if (played) forgetReplies(); }
        }

        /**
         * 0.3.3: a rematch begins on the same seat. What nobody read in the last game (a friend conceded while somebody else
         * decided, and that ended the game) doesn't count in this one: the friend was out at their first question. Whether they
         * are here is said anew: the game may have read it already, and would wait for ever for one who is gone. Hold the seat's lock.
         */
        private void forgetReplies() {
            played = false;
            betweenGames = true;
            incoming.clear();
            if (forfeited) incoming.add(FORFEIT);
            else if (connection == null) incoming.add(DISCONNECTED);
        }

        Seat(int number, String name, String token) {
            this.number = number;
            this.name = name;
            this.presetToken = token != null;
            this.token = token != null ? token : java.util.UUID.randomUUID().toString();
        }

        @Override
        public void send(JsonObject message) {
            String t = type(message);
            String text = null;
            io.netty.channel.Channel c;
            // QA3 N1: under the seat's lock, so a (re)join can never slip in between "remember this decision" and
            // "write it": the join handler takes the same lock, switches the connection first and then re-sends the
            // open decision. Before, a decision sent while a rejoin was half done went to the old (closing)
            // connection and was never seen by the new one: the table waited forever ("Ashling is thinking...").
            synchronized (this) {
                if (!readsPacked) StackPack.unpackAny(message);
                if (message.has("state")) {
                    lastState = message.getAsJsonObject("state");
                    if (outIn(lastState)) shownOut = true;
                    else if (shownOut) timedOut = tellTimedOut = false;   // in the game again: a rematch
                }
                if ("gameOver".equals(t) && !outIn(lastState)) timedOut = tellTimedOut = false;   // the game ended before they were out
                if ("gameOver".equals(t)) betweenGames = played = true;
                else if ("decision".equals(t) || message.has("state")) betweenGames = false;
                if ("gameOver".equals(t)) lastOver = message;
                else if (message.has("state")) lastOver = null;   // another game's board
                if ("pause".equals(t)) lastPause = message;   // R19 pause
                if ("decision".equals(t)) {
                    pendingDecision = message; lastDecision = message;
                    timedOut = tellTimedOut = false;   // who is out is never asked: this is the next game
                }
                c = connection;
                if (c != null) {
                    text = message.toString();
                    WireSize.noteSize("seat " + number, text);   // R15 wire: log a very large message (it still goes out)
                    final String what = describe(message);
                    c.writeAndFlush(new TextWebSocketFrame(text)).addListener(f -> {
                        if (!f.isSuccess()) {
                            System.err.println("[ws seat " + number + "] write FAILED for " + what + ": " + f.cause());
                            unsendable(c, f.cause());   // R22 gamestart: never a silent table
                        }
                    });
                }
            }
            // (while disconnected, messages are dropped; the rejoin sends the latest state + open decision)
            if ("decision".equals(t)) waitingFor(this, message.has("kind") ? message.get("kind").getAsString() : "decision", false);
            if ("decision".equals(t) || "error".equals(t)) {
                log("-> " + describe(message) + (c == null ? " (NOT CONNECTED: kept for the rejoin)" : ""));
            }
        }

        /** {"type":"resend"} (or a second join on the same connection): send the open decision again (same seq). */
        synchronized JsonObject resendTo(io.netty.channel.Channel ch) {
            JsonObject p = pendingDecision;
            if (p != null && !readsPacked) StackPack.unpackAny(p);
            if (p != null) ch.writeAndFlush(new TextWebSocketFrame(p.toString()));
            return p;
        }

        @Override
        public JsonObject takeSaid() {   // 0.3.3 (J-1)
            if (forfeited) return concedeReply();
            for (JsonObject m : incoming) if (Channel.concedes(m) && incoming.remove(m)) return m;
            return null;
        }

        @Override
        public JsonObject receive() {
            try {
                while (true) {
                    JsonObject m = incoming.take();
                    if (m == FORFEIT || forfeited) return concedeReply();   // R15 live-friends: removed by the host
                    if (m != DISCONNECTED) {
                        synchronized (this) {
                            // answered (if it was wrong, the game asks again). A reply to an older decision (stale
                            // seq) does not close the open one: the Decider ignores it and keeps waiting.
                            JsonObject p = pendingDecision;
                            if (p == null || !m.has("seq") || !p.has("seq") || seqOf(m) == seqOf(p)) pendingDecision = null;
                        }
                        log("<- " + describeReply(m));
                        if (pendingDecision == null) waitingFor(this, null, false);
                        return m;
                    }
                    waitingFor(this, null, true);
                    if (!waitForRejoin()) return forfeited ? concedeReply() : null;   // grace time over: the game concedes for this seat
                }
            } catch (InterruptedException e) {
                return null;
            }
        }

        void log(String text) {
            if (LOG) System.err.println("[ws seat " + number + " " + java.time.LocalTime.now().withNano(0) + "] " + text);
        }

        /** The client went away: wait (up to the grace time) until it comes back. True = it's back. */
        private boolean waitForRejoin() throws InterruptedException {
            while (true) {
                synchronized (this) {   // 0.3.3 (J-18): a rejoin takes this lock too: back in time with the question, or out without it
                    if (forfeited || timedOut) return false;
                    if (connection != null) return true;
                    if (System.currentTimeMillis() >= disconnectedAt + graceMillis) {   // (read here: lost twice in a row, the last time counts)
                        if (pendingDecision != null) timeIsUp();   // (null: the host's seat between two games, nobody is out)
                        return false;
                    }
                }
                Thread.sleep(100);
            }
        }

        /** 0.3.3 (J-18): the time ran out, the game takes this player out. Hold the seat's lock. */
        private void timeIsUp() {
            pendingDecision = null;
            if (timedOut || outIn(lastState)) return;   // out already, for another reason
            timedOut = tellTimedOut = true;
            shownOut = false;
        }

        /** The board for whoever joins this seat now: after the time ran out only one that shows them as out (the game sends it at once). */
        JsonObject boardForJoin() { return timedOut && !outIn(lastState) ? null : lastState; }

        /** Right after the welcome, once: why they are out; null = nothing to say. */
        JsonObject whyOut() {
            if (!tellTimedOut) return null;
            tellTimedOut = false;
            JsonObject m = new JsonObject();
            m.addProperty("type", "info");
            m.addProperty("text", "You were away too long, so you're out of this game.");
            return m;
        }

        @Override
        public JsonObject takeConcede() {   // 0.3.3 (J-2)
            if (forfeited) return concedeReply();
            for (JsonObject m : incoming) if (Channel.concedes(m) && incoming.remove(m)) return m;
            synchronized (this) {   // (a lost connection and its time are set together)
                if (connection != null || disconnectedAt <= 0 || System.currentTimeMillis() < disconnectedAt + graceMillis) return null;
                timeIsUp();   // 0.3.3 (J-18)
                return Channel.gone();
            }
        }
    }

    /** Handles one client connection: the first message must be "join", the rest go to the seat. */
    private class FrameHandler extends SimpleChannelInboundHandler<TextWebSocketFrame> {
        private Seat mine;
        private final long number = connections.incrementAndGet();

        @Override
        protected void channelRead0(ChannelHandlerContext ctx, TextWebSocketFrame frame) {
            JsonObject msg;
            try {
                msg = JsonParser.parseString(frame.text()).getAsJsonObject();
            } catch (RuntimeException e) {
                reply(ctx, "error", "not a JSON object");
                return;
            }
            if ("lookup".equals(type(msg))) {   // card lookup by name: any connection, any time (see CardLookup)
                JsonObject answer;
                if (!LiveGame.forgeReady()) {
                    answer = new JsonObject();
                    answer.addProperty("type", "error");
                    answer.addProperty("error", "the card database is still loading; try again in a few seconds");
                } else {
                    answer = CardLookup.answer(msg);
                }
                ctx.channel().writeAndFlush(new TextWebSocketFrame(answer.toString()));
                return;
            }
            if ("resend".equals(type(msg))) {
                // QA3 N1: the client has seen nothing for a while: send the open decision again (same seq). With no
                // decision open (an AI is playing) the answer is {"type":"noDecision","seq":<last seq sent>}.
                if (mine == null) {
                    reply(ctx, "error", "send {\"type\":\"join\",\"seat\":1} first");
                    return;
                }
                if (mine.connection != ctx.channel()) {
                    // this connection lost the seat (replaced) or a rejoin is under way: it must join again
                    reply(ctx, "error", "this connection does not hold the seat any more; join again with your token");
                    mine.log("resend asked on a connection that no longer holds the seat");
                    return;
                }
                JsonObject sent = mine.resendTo(ctx.channel());
                if (sent == null) {
                    JsonObject none = new JsonObject();
                    none.addProperty("type", "noDecision");
                    JsonObject last = mine.lastDecision;
                    if (last != null && last.has("seq")) none.add("seq", last.get("seq"));
                    none.addProperty("text", "No decision is open for you right now; the game is running.");
                    ctx.channel().writeAndFlush(new TextWebSocketFrame(none.toString()));
                }
                mine.log("resend requested: " + (sent != null ? "re-sent " + describe(sent) : "no decision open"));
                return;
            }
            if (mine != null && "join".equals(type(msg)) && mine.connection == ctx.channel()) {
                // A second join on the connection that already holds the seat: answer like a rejoin (welcome with the
                // newest state, then the open decision again), instead of queueing it as a bad reply.
                synchronized (mine) {
                    JsonObject welcome = welcome(mine, true);
                    ctx.channel().writeAndFlush(new TextWebSocketFrame(welcome.toString()));
                    mine.resendTo(ctx.channel());
                }
                mine.log("join again on the same connection: welcome + open decision re-sent");
                return;
            }
            if (mine != null && mine.connection == ctx.channel() && StackPack.asked(msg) != null) mine.readsPacked = StackPack.asked(msg);   // 0.3.3 (A143)
            if ("settings".equals(type(msg))) {
                // R15 table-polish (LO-14): a table setting changed while waiting applies now, not with the next answer.
                // Never queued as a reply; ignored quietly from a connection that does not hold a seat.
                java.util.function.Consumer<JsonObject> sink = mine != null && mine.connection == ctx.channel() ? mine.settingsSink : null;
                if (sink != null && msg.has("smartStops") && msg.get("smartStops").isJsonObject()) {
                    try {
                        sink.accept(msg.getAsJsonObject("smartStops"));
                    } catch (RuntimeException e) {
                        mine.log("settings message ignored: " + e);
                    }
                }
                return;
            }
            if (mine != null) {
                if (mine.connection != ctx.channel()) {
                    // a replaced (or dropped) connection: its messages must not answer the seat's decisions any more
                    reply(ctx, "error", "this connection does not hold the seat any more; join again with your token");
                    mine.log("ignored a message from a connection that no longer holds the seat: " + describeReply(msg));
                    return;
                }
                if (mine.timedOut && type(msg) == null) {   // 0.3.3 (J-18): an answer to the question from before: not for this game, nor the next
                    mine.log("ignored, this player's time ran out: " + describeReply(msg));
                    return;
                }
                synchronized (mine) {
                    if (!mine.betweenGames || type(msg) != null) { mine.incoming.add(msg); return; }
                }
                mine.log("ignored, that game is over: " + describeReply(msg));
                return;
            }
            if (!"join".equals(type(msg))) {
                reply(ctx, "error", "send {\"type\":\"join\",\"seat\":1} first");
                return;
            }
            synchronized (seats) { join(ctx, msg); }   // 0.3.3: one at a time: "who holds the seat" and taking it are one step
        }

        /**
         * Hold the lock of "seats". Only joins take it, always before a seat's own lock, and whoever holds a seat's lock never waits for
         * anything: so a join can wait for the game, but never the game for a join that is stuck.
         */
        private void join(ChannelHandlerContext ctx, JsonObject msg) {
            Seat seat = null;
            boolean rejoin = msg.has("token");
            if (rejoin) {
                String tok = msg.get("token").isJsonPrimitive() ? msg.get("token").getAsString() : "";
                for (Seat s : seats.values()) if (java.security.MessageDigest.isEqual(s.token.getBytes(), tok.getBytes())) seat = s;
                if (seat == null) {
                    reply(ctx, "error", "unknown token");
                    return;
                }
                if (seat.forfeited) {   // R15 live-friends: the host removed this seat from the game
                    reply(ctx, "error", "The host removed this seat from the game.");
                    return;
                }
                if (tooLate(seat)) {
                    sayReplaced(ctx.channel());   // not an "error": the page would throw its token away, and other tabs use it too
                    return;
                }
                // R10: the first join of a seat whose token was handed out in a lobby is a normal join, not a rejoin
                if (seat.presetToken && seat.joined.getCount() > 0 && seat.connection == null) rejoin = false;
                if (seat.absent) rejoin = true;   // the game started without it: it needs the newest state
                replace(seat, ctx);
            } else {
                String key = joinKey(msg);
                if (msg.has("seat")) {
                    seat = seats.get(msg.get("seat").getAsInt());
                } else {
                    for (Seat s : seats.values()) if (sameKey(s, key)) seat = s;
                    if (seat == null) for (Seat s : seats.values()) if (s.connection == null && s.joined.getCount() > 0 && !s.presetToken) { seat = s; break; }
                }
                // A seat that was joined once can only be taken back with its token (R10: a lobby seat only with its token), or by the
                // page that joined it, with its key: that page may never have got the token.
                if (seat != null && sameKey(seat, key)) {
                    if (tooLate(seat)) {
                        reply(ctx, "error", "that seat is not available");
                        return;
                    }
                    rejoin = true;
                    replace(seat, ctx);
                } else if (seat == null || seat.connection != null || seat.joined.getCount() == 0 || seat.presetToken) {
                    reply(ctx, "error", "that seat is not available");
                    return;
                } else {
                    seat.joinKey = key;
                }
            }
            mine = seat;
            // QA3 N1: switch the seat to this connection FIRST, then send welcome + the open decision, all under the
            // seat's lock (Seat.send takes it too): every decision is either in "pending" here or sent after the
            // switch, never written to the old connection in between.
            JsonObject resent;
            synchronized (seat) {
                seat.connection = ctx.channel();
                seat.connectionNumber = number;
                seat.readsPacked = false;   // 0.3.3 (A143): maybe an older page; it gets every stack in full until it says it reads "same"
                StackPack.unpackState(seat.lastState);
                StackPack.unpackAny(seat.pendingDecision);
                io.netty.channel.Channel ch = ctx.channel();
                final int seatNo = seat.number;
                ch.writeAndFlush(new TextWebSocketFrame(welcome(seat, rejoin).toString())).addListener(f -> {   // R22 gamestart
                    if (!f.isSuccess()) {
                        System.err.println("[ws seat " + seatNo + "] write FAILED for the welcome: " + f.cause());
                        unsendable(ch, f.cause());
                    }
                });
                JsonObject why = rejoin ? seat.whyOut() : null;   // 0.3.3 (J-18)
                if (why != null) ch.writeAndFlush(new TextWebSocketFrame(why.toString()));
                resent = rejoin ? seat.pendingDecision : null;
                if (resent != null) ctx.channel().writeAndFlush(new TextWebSocketFrame(resent.toString()));
                if (rejoin && seat.lastOver != null) ch.writeAndFlush(new TextWebSocketFrame(seat.lastOver.toString()));   // 0.3.3 (J-18): the result, last
            }
            seat.joined.countDown();
            // R15 live-friends: the others' "Waiting for Gus to reconnect (0:00)…" was never replaced after a rejoin (only an
            // answer cleared it): now they see "Waiting for Gus…" again if a decision is open for him, else nothing
            JsonObject open = seat.pendingDecision;
            waitingFor(seat, open == null ? null : open.has("kind") ? open.get("kind").getAsString() : "decision", false);
            if (rejoin) {
                System.err.println("Seat " + seat.number + " (" + seat.name + ") rejoined");
                seat.log("rejoined" + (resent != null ? "; re-sent " + describe(resent) : "; no decision open"));
            } else {
                seat.log("joined");
            }
        }

        /**
         * 0.3.3 (J-38): a join that was stuck (up to 90 s were seen) and arrives after the page's newer one: the page has given this
         * connection up, and the one it plays on would be told that the game was opened in another window. Refused while the newer
         * one is open. (A friend over the internet: OnlineHost makes this connection only when the join arrives, so it is never older.)
         */
        private boolean tooLate(Seat seat) {
            io.netty.channel.Channel holds = seat.connection;
            return holds != null && holds.isActive() && seat.connectionNumber > number;
        }

        /** The old connection is replaced. Tell it why first, so that client can stop auto-reconnecting (two windows would otherwise
         *  kick each other forever) and offer "Play here instead", which simply joins again with the same token and takes the seat back. */
        private void replace(Seat seat, ChannelHandlerContext ctx) {
            io.netty.channel.Channel old = seat.connection;
            if (old != null && old != ctx.channel()) sayReplaced(old);
        }

        private void sayReplaced(io.netty.channel.Channel old) {
            JsonObject bye = new JsonObject();
            bye.addProperty("type", "replaced");
            bye.addProperty("text", "This game was opened in another window.");
            old.writeAndFlush(new TextWebSocketFrame(bye.toString()))
                    .addListener(f -> old.writeAndFlush(new CloseWebSocketFrame(4000, "replaced"))
                            .addListener(ChannelFutureListener.CLOSE));
        }

        /** The "key" of a join, or null: none, not a text, too short to be random, or too long. */
        private String joinKey(JsonObject msg) {
            if (!msg.has("key") || !msg.get("key").isJsonPrimitive()) return null;
            String key = msg.get("key").getAsString();
            return key.length() < 16 || key.length() > 100 ? null : key;
        }

        private boolean sameKey(Seat s, String key) {
            String has = s.joinKey;
            return key != null && has != null && !s.presetToken && !s.forfeited
                    && java.security.MessageDigest.isEqual(has.getBytes(java.nio.charset.StandardCharsets.UTF_8), key.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }

        /** {"type":"welcome",...}; rejoin adds "rejoined":true and the newest state this seat was sent. */
        private JsonObject welcome(Seat seat, boolean rejoin) {
            JsonObject welcome = new JsonObject();
            welcome.addProperty("type", "welcome");
            welcome.addProperty("seat", seat.number);
            welcome.addProperty("name", seat.name);
            welcome.addProperty("token", seat.token);
            if (rejoin) {
                welcome.addProperty("rejoined", true);
                JsonObject board = seat.boardForJoin();   // 0.3.3 (J-18)
                if (board != null) welcome.add("state", board);
            }
            // R19 pause: the game is paused right now (a reload, a friend joining): {"paused":true,"by":"..."}; the open
            // decision re-sent after this may carry an older state without "pause"
            JsonObject lp = seat.lastPause;
            if (lp != null && lp.has("paused") && lp.get("paused").getAsBoolean()) {
                JsonObject p = new JsonObject();
                p.addProperty("paused", true);
                if (lp.has("by")) p.add("by", lp.get("by"));
                welcome.add("pause", p);
            }
            return welcome;
        }

        @Override
        public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
            // QA3 N1: never swallow a handler error silently (a bad frame must not take a seat's messages with it)
            System.err.println("[ws] error on " + (mine == null ? "an unseated connection" : "seat " + mine.number) + ": " + cause);
            if (cause instanceof java.io.IOException) ctx.close();   // the connection itself broke
            else reply(ctx, "error", "the server could not handle that message: " + cause.getMessage());
        }

        @Override
        public void channelInactive(ChannelHandlerContext ctx) {
            // Only if this is still the seat's current connection (a rejoin may already have replaced it).
            if (mine == null || stopping) return;
            synchronized (mine) {
                if (mine.connection != ctx.channel()) return;
                mine.connection = null;
                mine.disconnectedAt = System.currentTimeMillis();
                mine.incoming.add(DISCONNECTED);   // the game waits for a rejoin (see Seat.receive)
            }
            System.err.println("Seat " + mine.number + " (" + mine.name + ") disconnected; waiting "
                    + graceMillis / 1000 + " s for it to rejoin");
        }

        private void reply(ChannelHandlerContext ctx, String type, String text) {
            JsonObject j = new JsonObject();
            j.addProperty("type", type);
            j.addProperty("error", text);
            ctx.channel().writeAndFlush(new TextWebSocketFrame(j.toString()));
        }
    }

    /** Does this board show the player it was made for as out? */
    private static boolean outIn(JsonObject state) {
        if (state == null || !state.has("you") || !state.has("players")) return false;
        for (var e : state.getAsJsonArray("players")) {
            JsonObject p = e.getAsJsonObject();
            if (state.get("you").equals(p.get("name"))) return p.has("eliminated") && p.get("eliminated").getAsBoolean();
        }
        return false;
    }

    private static String type(JsonObject m) {
        return m.has("type") && m.get("type").isJsonPrimitive() ? m.get("type").getAsString() : null;
    }

    /**
     * QA3 N1: log (stderr) every decision sent and every reply received, with its seq, so a "lost decision" can be
     * traced afterwards. On by default; -Dmtgar.wslog=false turns it off.
     */
    static volatile boolean LOG = !"false".equals(System.getProperty("mtgar.wslog"));

    private static int seqOf(JsonObject m) {
        try { return m.get("seq").getAsInt(); } catch (RuntimeException e) { return -1; }
    }

    /** "decision seq=7 kind=block" / "error seq=7: ..." (short, for the log). */
    private static String describe(JsonObject m) {
        String t = type(m);
        StringBuilder b = new StringBuilder(t == null ? "message" : t);
        if (m.has("seq")) b.append(" seq=").append(seqOf(m));
        if (m.has("kind")) b.append(" kind=").append(m.get("kind").getAsString());
        if ("error".equals(t) && m.has("error")) b.append(": ").append(m.get("error").getAsString());
        return b.toString();
    }

    private static String describeReply(JsonObject m) {
        StringBuilder b = new StringBuilder(type(m) != null ? type(m) : "reply");
        if (m.has("seq")) b.append(" seq=").append(seqOf(m));
        for (String k : new String[] {"choose", "number", "amounts", "text", "concede"}) {
            if (m.has(k)) b.append(' ').append(k).append('=').append(m.get(k));
        }
        return b.length() > 200 ? b.substring(0, 200) + "..." : b.toString();
    }
}
