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
        InputStream body = new StallGuard(res.body());   // 0.3.3
        return new Net.Response() {
            @Override public int statusCode() { return res.statusCode(); }
            @Override public Optional<String> header(String name) { return res.headers().firstValue(name); }
            @Override public InputStream body() { return body; }
        };
    }

    /** How long a download may bring nothing before it counts as dead (tests change it). */
    static long stallMillis = 60_000;

    private static final java.util.concurrent.ScheduledThreadPoolExecutor WATCH = watch();

    private static java.util.concurrent.ScheduledThreadPoolExecutor watch() {
        java.util.concurrent.ScheduledThreadPoolExecutor x = new java.util.concurrent.ScheduledThreadPoolExecutor(1, r -> {
            Thread t = new Thread(r, "download-watch");
            t.setDaemon(true);
            return t;
        });
        x.setRemoveOnCancelPolicy(true);
        return x;
    }

    /**
     * 0.3.3 (lifecycle audit): java.net.http's request timeout ends once the headers are in, so when the Wi-Fi dropped or
     * the PC slept in the middle of a download the read waited for ever ("Downloading 41%", and "already running" until a
     * restart). A read that gets nothing for stallMillis closes the stream and fails like any lost connection, for the app
     * update, card updates and Scryfall alike (each already deletes its partial file and offers or makes another try).
     */
    private static final class StallGuard extends java.io.FilterInputStream {
        private volatile boolean stalled;

        StallGuard(InputStream in) { super(in); }

        private interface Read { int get() throws IOException; }

        private int guarded(Read r) throws IOException {
            if (stalled) throw new java.net.SocketTimeoutException("the connection was lost");
            java.util.concurrent.ScheduledFuture<?> alarm = WATCH.schedule(() -> {
                stalled = true;
                try {
                    in.close();
                } catch (IOException e) {
                    // the read below ends either way
                }
            }, stallMillis, java.util.concurrent.TimeUnit.MILLISECONDS);
            int n;
            try {
                n = r.get();
            } catch (IOException e) {
                if (stalled) throw new java.net.SocketTimeoutException("the connection was lost (nothing arrived for " + stallMillis / 1000 + " seconds)");
                throw e;
            } finally {
                alarm.cancel(false);
            }
            if (stalled && n < 0) throw new java.net.SocketTimeoutException("the connection was lost (nothing arrived for " + stallMillis / 1000 + " seconds)");
            return n;
        }

        @Override public int read() throws IOException { return guarded(in::read); }

        @Override public int read(byte[] b, int off, int len) throws IOException { return guarded(() -> in.read(b, off, len)); }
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
