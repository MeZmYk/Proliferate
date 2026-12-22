// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.Deflater;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import forge.game.GameType;
import io.netty.bootstrap.Bootstrap;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioSocketChannel;
import io.netty.handler.codec.http.DefaultHttpHeaders;
import io.netty.handler.codec.http.HttpClientCodec;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.websocketx.CloseWebSocketFrame;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocketClientHandshaker;
import io.netty.handler.codec.http.websocketx.WebSocketClientHandshakerFactory;
import io.netty.handler.codec.http.websocketx.WebSocketClientProtocolHandler;
import io.netty.handler.codec.http.websocketx.WebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocketFrameAggregator;
import io.netty.handler.codec.http.websocketx.WebSocketVersion;
import io.netty.handler.codec.http.websocketx.extensions.compression.WebSocketClientCompressionHandler;

/**
 * R15 wire (docs/QA-R14/review-wire.md): the size of game messages on the wire.
 *   wireDeflateSocket  the game WebSocket with a compressing client (Netty's permessage-deflate, like a browser) and a
 *                      plain one: same text, bytes on the wire, CPU, compressed replies, the inflate limit (1009), the
 *                      server survives it.
 *   wireLanFriends     the same on OnlineHost's home-network listener (64 KB inbound limit after inflating).
 *   wireRelayFit       a message over the relay's 2 MB frame limit is cut down (state dropped, else a notice).
 *   wireGame4p         4-player Commander (GreedyPolicy seat): messages, states, bytes, deflated bytes (only when named).
 *   wireBigBoard       boards-b's 600/900-permanent board with the same meter (only when named).
 * Ports: free ports, or -Dwire.port=N (N..N+2); wireBrowserServe uses -Dwire.port or 8084.
 */
final class WireTests {
    private WireTests() {}

    static void check(boolean ok, String what) { LiveTests.check(ok, what); }

    static final int PORT = Integer.getInteger("wire.port", 8084);   // wireBrowserServe (the browser page needs a known port)

    /** -Dwire.port=N: ports N, N+1, N+2; else free ports (so a full LiveTests run never collides with anything). */
    static int port(int offset) throws Exception {
        Integer p = Integer.getInteger("wire.port");
        return p != null ? p + offset : OnlineTests.freePort();
    }

    // ------------------------------------------------------------------ a Netty WebSocket client (optionally compressing)

    static final class NettyWs implements AutoCloseable {
        final EventLoopGroup group = new NioEventLoopGroup(1);
        final io.netty.channel.Channel ch;
        final LinkedBlockingQueue<String> texts = new LinkedBlockingQueue<>();
        final AtomicLong wireIn = new AtomicLong(), wireOut = new AtomicLong();
        final CountDownLatch closed = new CountDownLatch(1);
        volatile int closeCode = -1;
        final boolean deflateOn;

        NettyWs(String url, boolean compress) throws Exception {
            URI uri = URI.create(url);
            WebSocketClientHandshaker hs = WebSocketClientHandshakerFactory.newHandshaker(uri, WebSocketVersion.V13, null, compress,
                    new DefaultHttpHeaders(), 64 << 20);
            CountDownLatch ready = new CountDownLatch(1);
            ch = new Bootstrap().group(group).channel(NioSocketChannel.class).handler(new ChannelInitializer<SocketChannel>() {
                @Override
                protected void initChannel(SocketChannel c) {
                    c.pipeline().addLast(new io.netty.channel.ChannelDuplexHandler() {   // raw bytes, both ways
                        @Override public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
                            if (msg instanceof ByteBuf b) wireIn.addAndGet(b.readableBytes());
                            ctx.fireChannelRead(msg);
                        }
                        @Override public void write(ChannelHandlerContext ctx, Object msg, io.netty.channel.ChannelPromise p) throws Exception {
                            if (msg instanceof ByteBuf b) wireOut.addAndGet(b.readableBytes());
                            ctx.write(msg, p);
                        }
                    });
                    c.pipeline().addLast(new HttpClientCodec(), new HttpObjectAggregator(1 << 16));
                    if (compress) c.pipeline().addLast(WebSocketClientCompressionHandler.INSTANCE);
                    c.pipeline().addLast(new WebSocketClientProtocolHandler(hs, false), new WebSocketFrameAggregator(64 << 20),
                            new SimpleChannelInboundHandler<WebSocketFrame>() {
                                @Override protected void channelRead0(ChannelHandlerContext ctx, WebSocketFrame f) {
                                    if (f instanceof TextWebSocketFrame t) texts.add(t.text());
                                    else if (f instanceof CloseWebSocketFrame cf) { closeCode = cf.statusCode(); ctx.close(); }
                                }
                                @Override public void userEventTriggered(ChannelHandlerContext ctx, Object evt) throws Exception {
                                    if (evt == WebSocketClientProtocolHandler.ClientHandshakeStateEvent.HANDSHAKE_COMPLETE) ready.countDown();
                                    super.userEventTriggered(ctx, evt);
                                }
                                @Override public void channelInactive(ChannelHandlerContext ctx) { closed.countDown(); ready.countDown(); }
                                @Override public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) { ctx.close(); }
                            });
                }
            }).connect(uri.getHost(), uri.getPort()).sync().channel();
            if (!ready.await(10, TimeUnit.SECONDS) || !ch.isActive()) throw new IllegalStateException("no WebSocket handshake with " + url);
            boolean d = false;
            for (String n : ch.pipeline().names()) if (n.contains("PerMessageDeflate")) d = true;
            deflateOn = d;
            wireIn.set(0);
            wireOut.set(0);
        }

        void send(String text) throws InterruptedException { ch.writeAndFlush(new TextWebSocketFrame(text)).sync(); }

        String next(long ms) throws InterruptedException { return texts.poll(ms, TimeUnit.MILLISECONDS); }
        /** R15 engine-leftovers: the next message the game sent, skipping the server's own "waitingFor" notices (since R15
         *  live-friends every join tells the other seats {"type":"waitingFor","name":null}: a deliberate "clear", not a duplicate). */
        String nextGame(long ms) throws InterruptedException {
            String t;
            while ((t = next(ms)) != null && t.startsWith("{\"type\":\"waitingFor\"")) { }
            return t;
        }

        JsonObject nextOfType(String type, long ms) throws InterruptedException {
            long end = System.currentTimeMillis() + ms;
            while (System.currentTimeMillis() < end) {
                String t = next(Math.max(1, end - System.currentTimeMillis()));
                if (t == null) return null;
                JsonObject o = JsonParser.parseString(t).getAsJsonObject();
                if (type.equals(ScriptPolicy.str(o, "type"))) return o;
            }
            return null;
        }

        @Override
        public void close() {
            ch.close();
            group.shutdownGracefully(0, 1, TimeUnit.SECONDS);
        }
    }

    /** Sample game messages: the table's bigboard fixture (a decision with a 138-permanent state), as text. */
    static String sampleMessage() throws Exception {
        return JsonParser.parseString(Files.readString(LiveTests.bridge.resolve("web/app/table/fixtures/bigboard.json"))).toString();
    }

    static long cpuNanos() {
        return ((com.sun.management.OperatingSystemMXBean) java.lang.management.ManagementFactory.getOperatingSystemMXBean()).getProcessCpuTime();
    }

    // ------------------------------------------------------------------ the game WebSocket

    static void deflateSocket() throws Exception {
        int port = port(0);
        WebSocketServer srv = new WebSocketServer("127.0.0.1", port);
        Channel s1 = srv.seat(1, "You"), s2 = srv.seat(2, "Bob");
        srv.start();
        String url = "ws://127.0.0.1:" + port + "/";
        try (NettyWs z = new NettyWs(url, true); NettyWs p = new NettyWs(url, false)) {
            check(z.deflateOn == WireSize.DEFLATE, "a client that asks for permessage-deflate gets it (server switch " + WireSize.DEFLATE + "): " + z.deflateOn);
            check(!p.deflateOn, "a client that does not ask gets plain frames");
            z.send("{\"type\":\"join\",\"seat\":1}");
            p.send("{\"type\":\"join\",\"seat\":2}");
            JsonObject w1 = z.nextOfType("welcome", 5000), w2 = p.nextOfType("welcome", 5000);
            check(w1 != null && w2 != null, "both join: " + w1 + " / " + w2);
            // an update (a decision would also send "waitingFor" to the other seat)
            JsonObject sm = JsonParser.parseString(sampleMessage()).getAsJsonObject();
            sm.addProperty("type", "update");
            sm.addProperty("event", "Sample");
            String sample = sm.toString();
            int n = Integer.getInteger("wire.n", 200);
            long payload = (long) sample.getBytes(StandardCharsets.UTF_8).length * n;
            for (int round = 1; round <= 3; round++) {   // round 1 warms the JIT up; rounds 2-3 are the numbers
                long z0 = z.wireIn.get(), p0 = p.wireIn.get();
                long c0 = cpuNanos(), t0 = System.nanoTime();
                for (int i = 0; i < n; i++) s1.send(JsonParser.parseString(sample).getAsJsonObject());
                int gotZ = 0;
                boolean sameZ = true;
                for (int i = 0; i < n; i++) { String t = z.nextGame(10000); if (t == null) break; gotZ++; if (!t.equals(sample)) sameZ = false; }
                long cz = cpuNanos() - c0, tz = System.nanoTime() - t0;
                c0 = cpuNanos(); t0 = System.nanoTime();
                for (int i = 0; i < n; i++) s2.send(JsonParser.parseString(sample).getAsJsonObject());
                int gotP = 0;
                boolean sameP = true;
                for (int i = 0; i < n; i++) { String t = p.nextGame(10000); if (t == null) break; gotP++; if (!t.equals(sample)) sameP = false; }
                long cp = cpuNanos() - c0, tp = System.nanoTime() - t0;
                long wz = z.wireIn.get() - z0, wp = p.wireIn.get() - p0;
                System.out.printf("  round %d: %d x %d KB message: payload %.1f MB; compressed client: %.2f MB on the wire (%.1fx), %d ms, CPU %d ms; plain client: %.2f MB, %d ms, CPU %d ms%n",
                        round, n, sample.length() / 1024, payload / 1e6, wz / 1e6, (double) payload / Math.max(1, wz), tz / 1_000_000, cz / 1_000_000,
                        wp / 1e6, tp / 1_000_000, cp / 1_000_000);
                System.out.printf("  round %d: CPU per message (server deflate + client inflate + JSON, same JVM): %.2f ms compressed vs %.2f ms plain%n",
                        round, cz / 1e6 / n, cp / 1e6 / n);
                check(gotZ == n && sameZ && gotP == n && sameP, "every message arrives unchanged on both clients: " + gotZ + "/" + gotP + " " + sameZ + "/" + sameP);
                if (WireSize.DEFLATE) check(wz * 5 < payload, "compressed at least 5x on the wire: " + payload + " -> " + wz);
                check(wp >= payload, "the plain client gets plain frames: " + wp + " >= " + payload);
            }
            long d0 = System.nanoTime();
            int dz = 0;
            for (int i = 0; i < 200; i++) dz = WireSize.deflatedSize(sample);
            System.out.printf("  deflate alone (fresh context, level 6): %d KB -> %d KB in %.2f ms per message%n", sample.length() / 1024, dz / 1024, (System.nanoTime() - d0) / 1e6 / 200);

            // compressed replies from the client reach the seat (small and large)
            String reply = "{\"seq\":7,\"choose\":[1],\"pad\":\"" + "x".repeat(5000) + "\"}";
            z.send(reply);
            JsonObject r = LiveTests.heard(s1);
            check(r != null && reply.equals(r.toString()), "a compressed reply reaches the seat unchanged");
            String big = "{\"seq\":8,\"pad\":\"" + "ab".repeat(1_500_000) + "\"}";   // 3 MB, under the 4 MB limit
            z.send(big);
            r = LiveTests.heard(s1);
            check(r != null && r.toString().length() == big.length(), "a 3 MB compressed reply (under the 4 MB limit) reaches the seat");

            // a decompression bomb (8 MB of spaces, ~8 KB compressed) closes that connection with 1009; the server lives on
            if (WireSize.DEFLATE) {
                long cw = z.wireOut.get();
                z.send("{\"pad\":\"" + " ".repeat(8 << 20) + "\"}");
                System.out.println("  bomb: 8 MB message went out as " + (z.wireOut.get() - cw) / 1024 + " KB");
                check(z.closed.await(10, TimeUnit.SECONDS) && z.closeCode == 1009, "an 8 MB inflated message closes the connection with 1009: " + z.closeCode);
                try (NettyWs again = new NettyWs(url, true)) {
                    again.send("{\"type\":\"join\",\"token\":\"" + w1.get("token").getAsString() + "\"}");
                    JsonObject wb = again.nextOfType("welcome", 5000);
                    check(wb != null && wb.has("rejoined"), "the seat can rejoin after that (server alive): " + wb);
                    s1.send(JsonParser.parseString("{\"type\":\"update\",\"event\":\"Ping\"}").getAsJsonObject());
                    check(again.nextOfType("update", 5000) != null, "and gets messages again");
                }
            }
        } finally {
            srv.stop();
        }
    }

    /**
     * For a real browser (only when named): a game WebSocket on PORT with seat 1. After the browser joins, it gets the
     * sample update (39 KB), a 1.5 MB update and a stateless update; the page answers {"echo":[lengths],"extensions":...}
     * (sent compressed by the browser), and this checks the lengths. The browser has a minute to join.
     */
    static void browserServe() throws Exception {
        WebSocketServer srv = new WebSocketServer("127.0.0.1", PORT);
        Channel s1 = srv.seat(1, "You");
        srv.start();
        try {
            System.out.println("  WIRE serving ws://127.0.0.1:" + PORT + "/ for a browser");
            LiveTests.seatsIn(srv);
            JsonObject sm = JsonParser.parseString(sampleMessage()).getAsJsonObject();
            sm.addProperty("type", "update");
            sm.addProperty("event", "Sample");
            JsonObject big = sm.deepCopy();
            JsonArray pad = new JsonArray();
            for (int i = 0; i < 30_000; i++) pad.add("card " + i + " with a little text");
            big.getAsJsonObject("state").add("pad", pad);
            JsonObject bare = JsonParser.parseString("{\"type\":\"update\",\"event\":\"TurnPhase\",\"log\":[]}").getAsJsonObject();
            List<Integer> lens = List.of(sm.toString().length(), big.toString().length(), bare.toString().length());
            s1.send(sm);
            s1.send(big);
            s1.send(bare);
            JsonObject r = LiveTests.heard(s1);
            System.out.println("  WIRE browser answered: " + (r == null ? null : r.toString().substring(0, Math.min(300, r.toString().length()))));
            check(r != null && r.has("echo") && r.get("echo").toString().equals(lens.toString().replace(" ", "")),
                    "the browser received the three messages whole: " + lens + " vs " + (r == null ? null : r.get("echo")));
            check(WireSize.DEFLATE == ScriptPolicy.str(r, "extensions").contains("permessage-deflate"), "the browser negotiated permessage-deflate: " + ScriptPolicy.str(r, "extensions"));
        } finally {
            srv.stop();
        }
    }

    // ------------------------------------------------------------------ OnlineHost's home-network listener

    static void lanFriends() throws Exception {
        Path tmp = Files.createTempDirectory("proliferate-wire-test");
        Path decks = tmp.resolve("my-decks");
        Files.createDirectories(decks);
        int wsPort = port(1), lan = port(2);
        AppServer app = new AppServer(decks.toFile(), LiveTests.bridge.resolve("web"), wsPort);
        app.prefs = null;
        app.configureOnline(lan, "127.0.0.1", null);
        OnlineHost on = app.online();
        try {
            JsonObject h = on.host(OnlineTests.obj("{'name':'Hana','format':'commander','deck':{'random':true},'seats':[{'kind':'friend'},{'kind':'friend'},{'kind':'ai'}],'lan':true,'online':false}"));
            check(h.get("ok").getAsBoolean(), "hosting started: " + h);
            String code = h.get("code").getAsString();
            String url = "ws://127.0.0.1:" + lan + "/r/" + code;
            try (NettyWs z = new NettyWs(url, true); NettyWs p = new NettyWs(url, false)) {
                check(z.deflateOn == WireSize.DEFLATE && !p.deflateOn, "the friends' listener negotiates deflate only when asked: " + z.deflateOn + "/" + p.deflateOn);
                z.send("{\"type\":\"hello\",\"room\":\"" + code + "\",\"name\":\"Zed\",\"key\":\"zed-key-0123456789\"}");
                p.send("{\"type\":\"hello\",\"room\":\"" + code + "\",\"name\":\"Pip\",\"key\":\"pip-key-0123456789\"}");
                JsonObject lz = z.nextOfType("lobby", 5000), lp = p.nextOfType("lobby", 5000);
                check(lz != null && lp != null, "both friends get the lobby (compressed and plain): " + lz + " / " + lp);
                System.out.println("  lobby: compressed client " + z.wireIn.get() + " bytes in, plain client " + p.wireIn.get() + " bytes in");
                if (WireSize.DEFLATE) {
                    z.send("{\"type\":\"chat\",\"text\":\"" + "y".repeat(200_000) + "\"}");   // 200 KB inflated > 64 KB limit
                    check(z.closed.await(10, TimeUnit.SECONDS) && z.closeCode == 1009, "a compressed 200 KB friend message closes with 1009: " + z.closeCode);
                }
                p.send("{\"type\":\"ping\"}");
                check(p.nextOfType("pong", 5000) != null, "the other friend's connection is unaffected");
                try (NettyWs again = new NettyWs(url, true)) {
                    again.send("{\"type\":\"hello\",\"room\":\"" + code + "\",\"name\":\"Zed\",\"key\":\"" + lz.get("key").getAsString() + "\"}");
                    check(again.nextOfType("lobby", 5000) != null, "the friend can come back (listener alive)");
                }
            }
        } finally {
            on.stopHosting("test over");
            app.stop("test over");
        }
    }

    // ------------------------------------------------------------------ the relay's frame limit

    static void relayFit() throws Exception {
        String small = sampleMessage();
        check(WireSize.fitForRelay(small) == small, "a normal message passes unchanged (same object)");
        JsonObject huge = JsonParser.parseString(small).getAsJsonObject();
        JsonObject state = huge.getAsJsonObject("state");
        JsonArray pad = new JsonArray();
        for (int i = 0; i < 40_000; i++) pad.add("card number " + i + " with some text to make it long enough");
        state.add("pad", pad);
        String text = huge.toString();
        check(WireSize.utf8Length(text) > WireSize.RELAY_MAX_BYTES, "test message is over the relay limit: " + text.length());
        String fit = WireSize.fitForRelay(text);
        JsonObject f = JsonParser.parseString(fit).getAsJsonObject();
        check(WireSize.utf8Length(fit) <= WireSize.RELAY_MAX_BYTES && !f.has("state") && f.get("stateOmitted").getAsBoolean()
                && "decision".equals(ScriptPolicy.str(f, "type")) && f.getAsJsonArray("options").size() == huge.getAsJsonArray("options").size(),
                "over the limit: the same decision without its state (" + fit.length() / 1024 + " KB)");
        JsonObject noState = new JsonObject();
        noState.addProperty("type", "decision");
        noState.add("options", pad);
        noState.add("more", pad);
        String fit2 = WireSize.fitForRelay(noState.toString());
        check("notice".equals(ScriptPolicy.str(JsonParser.parseString(fit2).getAsJsonObject(), "type")), "still too big: a short notice instead: " + fit2);
        check(WireSize.utf8Length("aé€😀") == 1 + 2 + 3 + 4, "UTF-8 length counts multi-byte characters");
    }

    // ------------------------------------------------------------------ meters for real games

    /** Counts what a seat receives: raw bytes and the bytes permessage-deflate would send (one context per connection). */
    static final class Meter {
        long msgs, updates, updatesWithState, decisions, raw, deflated, deflateNs, maxMsg;
        final Deflater d = new Deflater(6, true);
        final byte[] buf = new byte[1 << 16];

        final List<JsonObject> run = new ArrayList<>();   // the current run of updates without a state
        JsonArray captured;                               // the first batch with 2+ stateless updates (wire.capture = file)

        JsonObject lastState;

        synchronized void add(JsonObject m) {
            String text = m.toString();
            if (m.has("state") && m.get("state").isJsonObject()) lastState = m.getAsJsonObject("state");
            if ("update".equals(ScriptPolicy.str(m, "type")) && captured == null) {
                run.add(m.deepCopy());
                if (m.has("state")) {
                    if (run.size() >= 3) {
                        captured = new JsonArray();
                        for (JsonObject u : run) captured.add(u);
                        String f = System.getProperty("wire.capture");
                        if (f != null) {
                            try { Files.writeString(Path.of(f), captured.toString()); } catch (java.io.IOException e) { System.out.println("  capture failed: " + e); }
                        }
                    }
                    run.clear();
                }
            } else run.clear();
            byte[] b = text.getBytes(StandardCharsets.UTF_8);
            msgs++;
            raw += b.length;
            maxMsg = Math.max(maxMsg, b.length);
            String type = ScriptPolicy.str(m, "type");
            if (type.equals("update")) { updates++; if (m.has("state")) updatesWithState++; }
            if (type.equals("decision")) decisions++;
            long t0 = System.nanoTime();
            d.setInput(b);
            long out = 0;
            while (true) {
                int got = d.deflate(buf, 0, buf.length, Deflater.SYNC_FLUSH);
                out += got;
                if (got < buf.length) break;
            }
            deflateNs += System.nanoTime() - t0;
            deflated += out - 4;   // permessage-deflate drops the 00 00 ff ff tail
        }

        @Override
        public synchronized String toString() {
            return String.format("msgs=%d updates=%d (with state %d) decisions=%d raw=%.2f MB deflated=%.2f MB (%.1fx) maxMsg=%d KB rawPerUpdateOrDecision=%.1f KB deflateMs=%d (%.2f ms/msg)",
                    msgs, updates, updatesWithState, decisions, raw / 1e6, deflated / 1e6, (double) raw / Math.max(1, deflated), maxMsg / 1024,
                    raw / 1024.0 / Math.max(1, updates + decisions), deflateNs / 1_000_000, deflateNs / 1e6 / Math.max(1, msgs));
        }
    }

    /** 4-player Commander, seat 1 = GreedyPolicy with the app's smart stops; like PerfHarness, with the meter. */
    static void game4p() throws Exception {
        long seed = Long.getLong("wire.seed", 7);
        int turns = Integer.getInteger("wire.turns", 12);
        Meter meter = new Meter();
        GreedyPolicy policy = new GreedyPolicy("You");
        LinkedBlockingQueue<JsonObject> replies = new LinkedBlockingQueue<>();
        boolean[] stopsSent = { false };
        Channel ch = new Channel() {
            @Override public void send(JsonObject m) {
                meter.add(m);
                if (!"decision".equals(ScriptPolicy.str(m, "type"))) return;
                JsonObject r = policy.onMessage(m.deepCopy());
                if (r == null) r = new JsonObject();
                if (!stopsSent[0]) {
                    stopsSent[0] = true;
                    r.add("smartStops", JsonParser.parseString("{\"enabled\":true,\"myStops\":[\"MAIN1\",\"MAIN2\"],\"theirStops\":[],"
                            + "\"stopWhenTargeted\":true,\"stopWhenAttacked\":true,\"stopOnMassEffects\":true,\"stopBeforeMyTurn\":true,"
                            + "\"stopOnEveryOpponentSpell\":false,\"endTurnInterrupts\":true,\"aiPaceMs\":" + Integer.getInteger("wire.pace", 0) + "}").getAsJsonObject());
                }
                replies.add(r);
            }
            @Override public JsonObject receive() {
                try { return replies.poll(10, TimeUnit.MINUTES); } catch (InterruptedException e) { return null; }
            }
        };
        String dir = "res/quest/commanderprecons/";
        String[] decks = { dir + "Mutant Menace [PIP] [2024].dck", dir + "The Fantastic Four [MSC] [2026].dck",
                dir + "Abzan Armor [TDC] [2025].dck", dir + "Arcane Maelstrom [C20] [2020].dck" };
        String[] names = { "You", "Alice", "Bob", "Carol" };
        List<LiveGame.Seat> seats = new ArrayList<>();
        for (int i = 0; i < 4; i++) seats.add(new LiveGame.Seat(names[i], decks[i], i == 0 ? ch : null));
        long t0 = System.currentTimeMillis();
        JsonObject r = LiveGame.play(null, seats, seed, null, GameType.Commander, turns, 0, new Shortcuts.Options(false, false, 2, false));
        Thread.sleep(300);
        System.out.println("  WIRE game4p seed=" + seed + " oneStatePerBatch=" + Decider.ONE_STATE_PER_BATCH + " turns=" + r.get("turns")
                + " winner=" + r.get("winner") + " " + meter + " in " + (System.currentTimeMillis() - t0) / 1000 + " s");
        if (meter.lastState != null) {
            StringBuilder b = new StringBuilder("  last state: turn " + meter.lastState.get("turn"));
            for (JsonElement e : meter.lastState.getAsJsonArray("players")) {
                JsonObject pl = e.getAsJsonObject();
                b.append("; ").append(ScriptPolicy.str(pl, "name")).append(" life ").append(pl.get("life"))
                        .append(" field ").append(pl.has("battlefield") ? pl.getAsJsonArray("battlefield").size() : 0);
            }
            System.out.println(b + "; state " + meter.lastState.toString().length() / 1024 + " KB");
        }
        check(meter.decisions > 0 && meter.updates > 0, "the seat got updates and decisions");
        if (Decider.ONE_STATE_PER_BATCH) check(meter.updatesWithState <= meter.updates, "states counted");
        else check(meter.updatesWithState == meter.updates, "old way: every update has a state");
    }

    /** boards-b's big board (default 600 permanents; -Dboards.big=900 for 901 with the opponent's) with the meter. */
    static void bigBoard() throws Exception {
        int n = Integer.getInteger("boards.big", 600);
        Meter meter = new Meter();
        List<String> sc = new ArrayList<>(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true",
                "p0life=20", "p1life=1000000", "p0hand=", "p0library=" + BoardsQaTests.LIB, "p1library=" + BoardsQaTests.many("Island", 30),
                "p0battlefield=" + BoardsQaTests.many("Forest", n / 2) + ";" + BoardsQaTests.many("Llanowar Elves", n / 4) + ";" + BoardsQaTests.many("Grizzly Bears", n / 4),
                "p1battlefield=" + BoardsQaTests.many("Island", n / 2)));
        BoardsQaTests.Bot you = new BoardsQaTests.Bot(d -> {
            if (BoardsQaTests.is(d, "attack") && BoardsQaTests.turn(d) == 1) {
                List<Integer> ids = new ArrayList<>();
                for (JsonElement e : d.getAsJsonArray("options")) if (!e.getAsJsonObject().has("button")) ids.add(e.getAsJsonObject().get("id").getAsInt());
                return BoardsQaTests.pick(d, ids.stream().mapToInt(Integer::intValue).toArray());
            }
            if (BoardsQaTests.turn(d) >= 3 && BoardsQaTests.is(d, "priority")) return BoardsQaTests.concede();
            return null;
        }) {
            @Override public synchronized JsonObject onMessage(JsonObject msg) {
                meter.add(msg);
                return super.onMessage(msg);
            }
        };
        long t0 = System.currentTimeMillis();
        JsonObject r = BoardsQaTests.play(sc, 900, new BoardsQaTests.S("You", you), new BoardsQaTests.S("Opponent", null));
        System.out.println("  WIRE bigBoard n=" + n + " oneStatePerBatch=" + Decider.ONE_STATE_PER_BATCH + " " + meter + " in " + (System.currentTimeMillis() - t0) / 1000 + " s");
        if (you.lastState != null) {
            String st = you.lastState.toString();
            System.out.println("  one state: " + st.length() / 1024 + " KB, deflated alone " + WireSize.deflatedSize(st) / 1024 + " KB");
        }
        check(you.stats.errors == 0 && !r.has("timedOut"), "no errors, no time-out");
    }

    /** boards-b's Kiki-Jiki + Zealous Conscripts loop (-Dboards.kiki tokens, default 300), every message metered. */
    static void kikiMeter() throws Exception {
        int target = Integer.getInteger("boards.kiki", 300);
        Meter meter = new Meter();
        BoardsQaTests.Bot bot = new BoardsQaTests.Bot(d -> {
            JsonObject st = d.getAsJsonObject("state");
            int tokens = BoardsQaTests.count(st, "You", "battlefield", "Zealous Conscripts") - 1;
            if (BoardsQaTests.turn(d) == 1 && BoardsQaTests.phase(d).equals("MAIN1") && BoardsQaTests.is(d, "priority") && BoardsQaTests.stackEmpty(d) && tokens < target) {
                for (JsonElement e : d.getAsJsonArray("options")) {
                    String l = ScriptPolicy.str(e.getAsJsonObject(), "label");
                    if (l.startsWith("Activate") && l.contains("Kiki-Jiki")) return BoardsQaTests.pick(d, e.getAsJsonObject().get("id").getAsInt());
                }
            }
            if (BoardsQaTests.is(d, "target") || BoardsQaTests.is(d, "choose")) {
                String src = BoardsQaTests.sourceName(d);
                if (src.contains("Kiki-Jiki") && BoardsQaTests.opt(d, "Zealous Conscripts") >= 0) return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Zealous Conscripts"));
                if (src.contains("Zealous Conscripts") && BoardsQaTests.opt(d, "Kiki-Jiki") >= 0) return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Kiki-Jiki"));
            }
            if (BoardsQaTests.turn(d) >= 2 && BoardsQaTests.is(d, "priority")) return BoardsQaTests.concede();
            return null;
        }) {
            @Override public synchronized JsonObject onMessage(JsonObject msg) {
                meter.add(msg);
                return super.onMessage(msg);
            }
        };
        bot.measureEvery = 20;
        long t0 = System.currentTimeMillis();
        JsonObject r = BoardsQaTests.play(BoardsQaTests.scenarioFile("boards-kiki.state"), 1800, new BoardsQaTests.S("You", bot), new BoardsQaTests.S("Opponent", null));
        System.out.println("  WIRE kiki target=" + target + " oneStatePerBatch=" + Decider.ONE_STATE_PER_BATCH + " " + meter + " in " + (System.currentTimeMillis() - t0) / 1000 + " s");
        check(!r.has("timedOut") && bot.stats.errors == 0, "no time-out, no errors");
    }

    /** The Kiki-Jiki loop of boards-b (-Dboards.kiki, default 300) and the deflated size of its biggest state. */
    static void kikiDeflate() throws Exception {
        BoardsQaTests.run("boardsKiki");
        JsonObject big = BoardsQaTests.biggestState[0];
        if (big != null) {
            String st = big.toString();
            System.out.println("  WIRE kiki biggest state: " + st.length() / 1024 + " KB, deflated alone " + WireSize.deflatedSize(st) / 1024 + " KB");
        }
    }
}
