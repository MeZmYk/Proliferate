// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/**
 * R21 android: Net on the JDK's java.net.http (the desktop app). Each Client wraps one HttpClient built exactly like
 * the caller built its own before, so the desktop behaves as it did. Desktop only: never loaded on Android.
 */
final class JdkNet extends Net.Client {
    private final HttpClient http;

    JdkNet(Duration connect, boolean followRedirects, boolean http11) {
        HttpClient.Builder b = HttpClient.newBuilder();
        if (http11) b.version(HttpClient.Version.HTTP_1_1);
        if (connect != null) b.connectTimeout(connect);
        b.followRedirects(followRedirects ? HttpClient.Redirect.NORMAL : HttpClient.Redirect.NEVER);
        this.http = b.build();
    }

    @Override
    public Net.Response send(Net.Request r) throws IOException, InterruptedException {
        HttpRequest.Builder b = HttpRequest.newBuilder(r.uri);
        if (r.timeout != null) b.timeout(r.timeout);
        for (String[] h : r.headers) b.header(h[0], h[1]);
        if (r.body != null) b.method(r.method, HttpRequest.BodyPublishers.ofByteArray(r.body));
        else b.method(r.method, HttpRequest.BodyPublishers.noBody());
        HttpResponse<InputStream> res;
        try {
            res = http.send(b.build(), HttpResponse.BodyHandlers.ofInputStream());
        } catch (HttpConnectTimeoutException e) {
            Net.ConnectTimeoutException t = new Net.ConnectTimeoutException(e.getMessage() == null ? "connect timed out" : e.getMessage());
            t.initCause(e);
            throw t;
        }
        return new Net.Response() {
            @Override public int statusCode() { return res.statusCode(); }
            @Override public Optional<String> header(String name) { return res.headers().firstValue(name); }
            @Override public InputStream body() { return res.body(); }
        };
    }

    @Override
    public CompletableFuture<Net.WebSocket> webSocket(URI uri, Duration connectTimeout, Net.WsListener l) {
        Adapter a = new Adapter(l);
        java.net.http.WebSocket.Builder b = http.newWebSocketBuilder();
        if (connectTimeout != null) b.connectTimeout(connectTimeout);
        return b.buildAsync(uri, a).thenApply(w -> a.wrap(w));
    }

    /** java.net.http.WebSocket.Listener -> Net.WsListener (joins fragments, requests the next message). */
    private static final class Adapter implements java.net.http.WebSocket.Listener {
        private final Net.WsListener l;
        private final StringBuilder part = new StringBuilder();
        private volatile Net.WebSocket wrapped;

        Adapter(Net.WsListener l) { this.l = l; }

        synchronized Net.WebSocket wrap(java.net.http.WebSocket w) {
            if (wrapped == null) {
                wrapped = new Net.WebSocket() {
                    @Override public CompletableFuture<?> sendText(String text) { return w.sendText(text, true); }
                    @Override public CompletableFuture<?> sendClose(int code, String reason) { return w.sendClose(code, reason); }
                    @Override public void abort() { w.abort(); }
                };
            }
            return wrapped;
        }

        @Override
        public void onOpen(java.net.http.WebSocket w) {
            l.onOpen(wrap(w));
            w.request(1);
        }

        @Override
        public CompletionStage<?> onText(java.net.http.WebSocket w, CharSequence data, boolean last) {
            part.append(data);
            if (last) {
                String t = part.toString();
                part.setLength(0);
                l.onText(wrap(w), t);
            }
            w.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onBinary(java.net.http.WebSocket w, ByteBuffer data, boolean last) {
            w.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(java.net.http.WebSocket w, int code, String reason) {
            l.onClose(wrap(w), code, reason);
            return null;
        }

        @Override
        public void onError(java.net.http.WebSocket w, Throwable error) {
            l.onError(wrap(w), error);
        }
    }
}
