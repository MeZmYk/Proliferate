// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * R21 android: the bridge's outgoing HTTP requests and WebSocket links (docs/ANDROID-PLAN.md A4/A5). Android has no
 * java.net.http, so every HttpClient user (AppUpdate, CardSync, OnlineHost, OptimizerOnline, OptimizerPrices,
 * ScryfallBulk, Upnp, ValuePack) goes through this small facade instead.
 *
 *   desktop   JdkNet: the JDK HttpClient / WebSocket, configured exactly as each caller configured it before (unchanged).
 *   Android   PortableNet: HttpURLConnection (Android backs it with OkHttp) and a Netty WebSocket client (Netty is in
 *             Forge's jars already). -Dproliferate.net=portable uses it on the PC too, to test the Android path.
 *
 * The method names follow java.net.http (statusCode, body, sendText, sendClose, abort), so the callers barely changed.
 */
public final class Net {
    private Net() {}

    /** True = PortableNet (Android, or -Dproliferate.net=portable on the PC). */
    static final boolean PORTABLE = Platform.ANDROID || "portable".equals(System.getProperty("proliferate.net"));

    /** A client like HttpClient.newBuilder().connectTimeout(connect).followRedirects(NORMAL or NEVER).build(). */
    public static Client client(Duration connect, boolean followRedirects) {
        return PORTABLE ? new PortableNet(connect, followRedirects) : new JdkNet(connect, followRedirects, false);
    }

    /** The same, forced to HTTP/1.1 (Upnp: home routers speak nothing else). HttpURLConnection is always HTTP/1.1. */
    static Client http11(Duration connect, boolean followRedirects) {
        return PORTABLE ? new PortableNet(connect, followRedirects) : new JdkNet(connect, followRedirects, true);
    }

    /** A connect that timed out (a ConnectException, so "offline" catch clauses see it, as HttpConnectTimeoutException before). */
    public static final class ConnectTimeoutException extends java.net.ConnectException {
        public ConnectTimeoutException(String m) { super(m); }
    }

    /** One request: GET unless post(...) gave a body. */
    public static final class Request {
        final URI uri;
        String method = "GET";
        byte[] body;
        Duration timeout;
        final List<String[]> headers = new ArrayList<>();

        private Request(URI uri) { this.uri = uri; }

        public static Request get(String url) { return new Request(URI.create(url)); }

        public static Request get(URI uri) { return new Request(uri); }

        public Request header(String name, String value) {
            headers.add(new String[] { name, value });
            return this;
        }

        public Request timeout(Duration d) {
            timeout = d;
            return this;
        }

        /** POST with this UTF-8 text as the body. */
        public Request post(String text) {
            method = "POST";
            body = text.getBytes(StandardCharsets.UTF_8);
            return this;
        }
    }

    /** An answer; body() streams it (close it, or use bytes()/string(), which close it). */
    public interface Response extends Closeable {
        int statusCode();

        /** The first value of a response header (case-insensitive name). */
        Optional<String> header(String name);

        InputStream body();

        /** The whole body (closes it). */
        default byte[] bytes() throws IOException {
            try (InputStream in = body()) { return IoCompat.readAll(in); }
        }

        /** At most max bytes of the body (closes it). */
        default byte[] bytes(int max) throws IOException {
            try (InputStream in = body()) { return IoCompat.readUpTo(in, max); }
        }

        /** The whole body as UTF-8 text (closes it). */
        default String string() throws IOException {
            return new String(bytes(), StandardCharsets.UTF_8);
        }

        @Override
        default void close() throws IOException {
            body().close();
        }
    }

    /** What the callers send requests and open WebSockets with (one per caller, like their HttpClient). */
    public abstract static class Client {
        public abstract Response send(Request r) throws IOException, InterruptedException;

        /** Opens a WebSocket (ws:// or wss://); the future completes once the handshake is done (after onOpen). */
        public abstract CompletableFuture<WebSocket> webSocket(URI uri, Duration connectTimeout, WsListener listener);
    }

    /** An open WebSocket (text frames only: all the bridge uses). */
    public interface WebSocket {
        int NORMAL_CLOSURE = 1000;

        CompletableFuture<?> sendText(String text);

        /** As java.net.http's sendText(text, last); only whole messages are sent (last is always true here). */
        default CompletableFuture<?> sendText(String text, boolean last) { return sendText(text); }

        CompletableFuture<?> sendClose(int code, String reason);

        /** Drops the connection at once. */
        void abort();
    }

    /**
     * Callbacks of one WebSocket, called one at a time and never on the caller's thread. onText gets whole messages
     * (fragments are joined). Exactly one of onClose / onError ends a socket that was open.
     */
    public interface WsListener {
        default void onOpen(WebSocket w) {}

        void onText(WebSocket w, String text);

        void onClose(WebSocket w, int code, String reason);

        void onError(WebSocket w, Throwable error);
    }
}
