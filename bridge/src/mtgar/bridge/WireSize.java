// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.http.websocketx.BinaryWebSocketFrame;
import io.netty.handler.codec.http.websocketx.CloseWebSocketFrame;
import io.netty.handler.codec.http.websocketx.ContinuationWebSocketFrame;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocketFrame;
import io.netty.handler.codec.http.websocketx.extensions.WebSocketExtension;
import io.netty.handler.codec.http.websocketx.extensions.WebSocketExtensionData;
import io.netty.handler.codec.http.websocketx.extensions.WebSocketExtensionDecoder;
import io.netty.handler.codec.http.websocketx.extensions.WebSocketExtensionEncoder;
import io.netty.handler.codec.http.websocketx.extensions.WebSocketServerExtension;
import io.netty.handler.codec.http.websocketx.extensions.WebSocketServerExtensionHandler;
import io.netty.handler.codec.http.websocketx.extensions.WebSocketServerExtensionHandshaker;
import io.netty.handler.codec.http.websocketx.extensions.compression.PerMessageDeflateServerExtensionHandshaker;

/**
 * R15 wire: the size of game messages on the wire (docs/QA-R14/review-wire.md).
 *
 * 1. Compression: WebSocket "permessage-deflate" (RFC 7692) on the game WebSocket (WebSocketServer) and on the friends'
 *    home-network listener (OnlineHost). Browsers ask for it on their own and inflate transparently; a client that does
 *    not ask (the JDK WebSocket client used by OnlineHost's forwarding link, the relay link, the Java tests and tools)
 *    gets plain frames exactly as before. Game JSON shrinks about 8-20x. Outgoing frames use Netty's own encoder (level 6,
 *    32 KB window kept between messages). Incoming frames use the small decoder below instead of Netty's, because the
 *    inflater in Netty 4.1.115 has no output limit (a 4 MB frame of zeros would inflate to about 4 GB): ours stops at the
 *    same limit the connection has for plain messages and closes the connection with 1009 "message too big".
 *    -Dmtgar.wsDeflate=false turns compression off (both servers then behave exactly as before).
 *    The relay path is NOT compressed (see review-wire.md): the host's link to the relay and the relay itself
 *    (tools/relay/Relay.java, hand-written framing, text frames only) do not speak the extension.
 *
 * 2. Outgoing size guard: a message over -Dmtgar.wsWarnBytes (default 4 MB) is logged (stderr, at most one line per 5 s).
 *    The relay closes a host's WHOLE link (every friend of the room drops) when one host frame is over 2 MB
 *    (Relay.HOST_FRAME), so fitForRelay() never lets one through: an oversized message loses its "state" (the next
 *    smaller one brings the board back), and if it is still too big the friend gets a short notice instead.
 */
final class WireSize {
    private WireSize() {}

    /**
     * permessage-deflate on our WebSocket servers (default on). R22 gamestart: only where Netty can compress. Netty's
     * encoder takes the JDK's zlib on Java 7+, but on Android (PlatformDependent.javaVersion() is 6 there) it takes JZlib
     * (com.jcraft.jzlib), which the APK does not carry: every message to the table failed with NoClassDefFoundError
     * (the phone's table never got its first message, and the game never started). Off there; nothing else changes.
     */
    static final boolean DEFLATE = !"false".equals(System.getProperty("mtgar.wsDeflate")) && nettyCanDeflate();

    /** R22 gamestart: true when Netty's permessage-deflate encoder will find its zlib (JDK zlib, or JZlib if present). */
    static boolean nettyCanDeflate() {
        if (io.netty.util.internal.PlatformDependent.javaVersion() >= 7) return true;
        try {
            Class.forName("com.jcraft.jzlib.Deflater", false, WireSize.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException | LinkageError e) {
            return false;
        }
    }
    /** Messages bigger than this are logged (they still go out). */
    static final int WARN_BYTES = Integer.getInteger("mtgar.wsWarnBytes", 4 << 20);
    /** Largest host->relay frame the relay accepts is 2 MB (Relay.HOST_FRAME); keep room for the "M<id>:" prefix. */
    static final int RELAY_MAX_BYTES = Integer.getInteger("mtgar.relayMaxBytes", 2 * 1024 * 1024 - 1024);

    /**
     * The handler to put in a server pipeline right before WebSocketServerProtocolHandler (which must then allow
     * extensions). maxInflated = the largest message accepted from the client after inflating.
     */
    static ChannelHandler deflateHandler(int maxInflated) {
        return new WebSocketServerExtensionHandler(new BoundedDeflateHandshaker(maxInflated));
    }

    /** Netty's permessage-deflate negotiation and encoder, with our size-limited decoder. */
    static final class BoundedDeflateHandshaker implements WebSocketServerExtensionHandshaker {
        private final PerMessageDeflateServerExtensionHandshaker netty = new PerMessageDeflateServerExtensionHandshaker();
        private final int maxInflated;

        BoundedDeflateHandshaker(int maxInflated) { this.maxInflated = maxInflated; }

        @Override
        public WebSocketServerExtension handshakeExtension(WebSocketExtensionData data) {
            WebSocketServerExtension inner = netty.handshakeExtension(data);
            if (inner == null) return null;
            return new WebSocketServerExtension() {
                @Override public int rsv() { return inner.rsv(); }
                @Override public WebSocketExtensionEncoder newExtensionEncoder() { return inner.newExtensionEncoder(); }
                @Override public WebSocketExtensionDecoder newExtensionDecoder() { return new BoundedInflater(maxInflated); }
                @Override public WebSocketExtensionData newReponseData() { return inner.newReponseData(); }
            };
        }
    }

    /**
     * Inflates compressed client messages (RSV1 on the first frame), with an output limit per message. One Inflater per
     * connection, kept between messages (the client may keep its compression context: RFC 7692 7.2.2).
     */
    static final class BoundedInflater extends WebSocketExtensionDecoder {
        private static final byte[] TAIL = { 0, 0, (byte) 0xff, (byte) 0xff };
        private final int max;
        private final Inflater inflater = new Inflater(true);
        private boolean inMessage;   // a compressed message is under way (its continuation frames are compressed too)
        private boolean dead;        // closed for a too-big or broken message: drop whatever still comes
        private long size;

        BoundedInflater(int max) { this.max = max; }

        @Override
        public boolean acceptInboundMessage(Object msg) throws Exception {
            if (!super.acceptInboundMessage(msg)) return false;
            WebSocketFrame f = (WebSocketFrame) msg;
            if (f instanceof TextWebSocketFrame || f instanceof BinaryWebSocketFrame) return dead || (f.rsv() & WebSocketExtension.RSV1) != 0;
            return f instanceof ContinuationWebSocketFrame && (dead || inMessage);
        }

        @Override
        protected void decode(ChannelHandlerContext ctx, WebSocketFrame f, List<Object> out) throws Exception {
            if (dead) return;
            if (!(f instanceof ContinuationWebSocketFrame)) { inMessage = true; size = 0; }
            ByteBuf in = f.content();
            int n = in.readableBytes();
            byte[] data = new byte[n + (f.isFinalFragment() ? TAIL.length : 0)];
            in.getBytes(in.readerIndex(), data, 0, n);
            if (f.isFinalFragment()) System.arraycopy(TAIL, 0, data, n, TAIL.length);
            inflater.setInput(data);
            ByteBuf result = ctx.alloc().buffer(Math.min(Math.max(256, n * 4), 1 << 16));
            byte[] buf = new byte[8192];
            try {
                while (true) {
                    int got = inflater.inflate(buf);
                    if (got > 0) {
                        size += got;
                        if (size > max) { result.release(); fail(ctx, 1009, "message too big"); return; }
                        result.writeBytes(buf, 0, got);
                        continue;
                    }
                    if (inflater.finished()) { inflater.reset(); break; }   // the client ended its stream (BFINAL): start fresh
                    break;   // needs more input (the rest comes in the next frame) or a dictionary (never used)
                }
                if (inflater.needsDictionary()) { result.release(); fail(ctx, 1007, "bad compressed data"); return; }
            } catch (DataFormatException e) {
                result.release();
                fail(ctx, 1007, "bad compressed data");
                return;
            }
            if (f.isFinalFragment()) inMessage = false;
            int rsv = f.rsv() & ~WebSocketExtension.RSV1;
            if (f instanceof TextWebSocketFrame) out.add(new TextWebSocketFrame(f.isFinalFragment(), rsv, result));
            else if (f instanceof BinaryWebSocketFrame) out.add(new BinaryWebSocketFrame(f.isFinalFragment(), rsv, result));
            else out.add(new ContinuationWebSocketFrame(f.isFinalFragment(), rsv, result));
        }

        private void fail(ChannelHandlerContext ctx, int code, String why) {
            dead = true;
            System.err.println("[ws] closing a connection: " + why + " (compressed message over " + max / 1024 + " KB inflated, or broken)");
            ctx.writeAndFlush(new CloseWebSocketFrame(code, why)).addListener(ChannelFutureListener.CLOSE);
        }

        @Override
        public void handlerRemoved(ChannelHandlerContext ctx) throws Exception {
            inflater.end();
            super.handlerRemoved(ctx);
        }
    }

    // ------------------------------------------------------------------ outgoing size guard

    private static volatile long lastWarnAt;
    private static final java.util.concurrent.atomic.AtomicInteger warnedSince = new java.util.concurrent.atomic.AtomicInteger();

    /** Logs a message bigger than WARN_BYTES (chars: a cheap lower bound of its UTF-8 size). It is still sent. */
    static void noteSize(String where, String text) {
        if (text.length() <= WARN_BYTES) return;
        long now = System.currentTimeMillis();
        int skipped = warnedSince.incrementAndGet() - 1;
        if (now - lastWarnAt < 5000) return;
        lastWarnAt = now;
        warnedSince.set(0);
        System.err.println("[wire] very large message to " + where + ": " + text.length() / 1024 + " KB (" + head(text) + ")"
                + (skipped > 0 ? "; " + skipped + " more large message(s) since the last note" : ""));
    }

    /** UTF-8 size of a string without encoding it. */
    static long utf8Length(String s) {
        long n = 0;
        for (int i = 0, len = s.length(); i < len; i++) {
            char c = s.charAt(i);
            if (c < 0x80) n++;
            else if (c < 0x800) n += 2;
            else if (Character.isHighSurrogate(c) && i + 1 < len && Character.isLowSurrogate(s.charAt(i + 1))) { n += 4; i++; }
            else n += 3;
        }
        return n;
    }

    /**
     * What may go to a friend through the relay: the text itself when it fits in one relay frame (always, in practice:
     * normal messages are 2-400 KB); else the same message without its "state" ("stateOmitted":true; the next smaller
     * message brings the board back; the table keeps showing the board it has); else a short notice. Logged.
     */
    static String fitForRelay(String text) {
        if (text.length() * 3L <= RELAY_MAX_BYTES) return text;   // fits whatever the characters are
        long bytes = utf8Length(text);
        if (bytes <= RELAY_MAX_BYTES) return text;
        String type = "message";
        try {
            JsonElement e = JsonParser.parseString(text);
            if (e.isJsonObject()) {
                JsonObject o = e.getAsJsonObject();
                if (o.has("type") && o.get("type").isJsonPrimitive()) type = o.get("type").getAsString();
                if (o.has("state")) {
                    o.remove("state");
                    o.addProperty("stateOmitted", true);
                    String t = o.toString();
                    if (utf8Length(t) <= RELAY_MAX_BYTES) {
                        System.err.println("[wire] " + type + " of " + bytes / 1024 + " KB is over the relay's frame limit: sent without its state ("
                                + t.length() / 1024 + " KB)");
                        return t;
                    }
                }
            }
        } catch (RuntimeException ex) {
            // not JSON: fall through to the notice
        }
        System.err.println("[wire] " + type + " of " + bytes / 1024 + " KB is over the relay's frame limit even without its state: replaced by a notice");
        JsonObject n = new JsonObject();
        n.addProperty("type", "notice");
        n.addProperty("text", "The host's game sent a message too big to pass through the online relay (" + bytes / (1024 * 1024)
                + " MB); your table may be out of date until the board gets smaller.");
        return n.toString();
    }

    private static String head(String text) {
        int t = text.indexOf("\"type\":\"");
        if (t < 0 || t > 200) return "?";
        int e = text.indexOf('"', t + 8);
        return e < 0 ? "?" : text.substring(t + 8, Math.min(e, t + 40));
    }

    /** For tests: deflated size of one message, the way permessage-deflate with a fresh context sends it. */
    static int deflatedSize(String text) {
        java.util.zip.Deflater d = new java.util.zip.Deflater(6, true);
        try {
            d.setInput(text.getBytes(StandardCharsets.UTF_8));
            byte[] buf = new byte[1 << 16];
            int total = 0;
            while (true) {
                int got = d.deflate(buf, 0, buf.length, java.util.zip.Deflater.SYNC_FLUSH);
                total += got;
                if (got < buf.length) break;
            }
            return Math.max(0, total - 4);
        } finally {
            d.end();
        }
    }
}
