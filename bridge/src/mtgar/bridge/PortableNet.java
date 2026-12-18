// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import io.netty.bootstrap.Bootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOption;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioSocketChannel;
import io.netty.handler.codec.http.DefaultHttpHeaders;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpClientCodec;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.websocketx.CloseWebSocketFrame;
import io.netty.handler.codec.http.websocketx.PingWebSocketFrame;
import io.netty.handler.codec.http.websocketx.PongWebSocketFrame;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocketClientHandshaker;
import io.netty.handler.codec.http.websocketx.WebSocketClientHandshakerFactory;
import io.netty.handler.codec.http.websocketx.WebSocketFrameAggregator;
import io.netty.handler.codec.http.websocketx.WebSocketVersion;
import io.netty.handler.ssl.SslContext;
import io.netty.handler.ssl.SslContextBuilder;
import io.netty.handler.ssl.SslProvider;

/**
 * R21 android: Net without java.net.http (docs/ANDROID-PLAN.md A4/A5): requests over HttpURLConnection (on Android
 * backed by OkHttp: redirects, timeouts, TLS), WebSockets over Netty's client (no Origin header, like the JDK client;
 * wss:// with the platform's TLS through Netty's JDK SSL engine). The listener's callbacks run one at a time on a
 * worker pool, never on Netty's event loop, so a slow callback (a deck check) cannot stall other sockets.
 * Used on Android, and on the PC with -Dproliferate.net=portable (tests of the Android path).
 */
final class PortableNet extends Net.Client {
    /** The largest message we accept (the game's own server allows 4 MB frames, the relay 2 MB). */
    static final int MAX_MESSAGE = 64 << 20;

    private final Duration connect;
    private final boolean followRedirects;

    PortableNet(Duration connect, boolean followRedirects) {
        this.connect = connect;
        this.followRedirects = followRedirects;
    }

    // ------------------------------------------------------------------ HTTP

    @Override
    public Net.Response send(Net.Request r) throws IOException, InterruptedException {
        if (Thread.interrupted()) throw new InterruptedException();
        HttpURLConnection c = (HttpURLConnection) r.uri.toURL().openConnection();
        c.setInstanceFollowRedirects(followRedirects);
        c.setUseCaches(false);
        if (connect != null) c.setConnectTimeout((int) Math.min(Integer.MAX_VALUE, Math.max(1, connect.toMillis())));
        if (r.timeout != null) c.setReadTimeout((int) Math.min(Integer.MAX_VALUE, Math.max(1, r.timeout.toMillis())));
        c.setRequestMethod(r.method);
        for (String[] h : r.headers) c.setRequestProperty(h[0], h[1]);
        if (r.body != null) {
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(r.body.length);
        }
        try {
            c.connect();
        } catch (SocketTimeoutException e) {
            Net.ConnectTimeoutException t = new Net.ConnectTimeoutException("connect timed out: " + r.uri.getHost());
            t.initCause(e);
            throw t;
        }
        if (r.body != null) {
            try (OutputStream out = c.getOutputStream()) { out.write(r.body); }
        }
        int code = c.getResponseCode();
        InputStream in;
        if (code >= 400) {
            InputStream err = c.getErrorStream();
            in = err == null ? new ByteArrayInputStream(new byte[0]) : err;
        } else {
            InputStream ok;
            try {
                ok = c.getInputStream();
            } catch (IOException e) {
                ok = new ByteArrayInputStream(new byte[0]);   // e.g. 204 / 304 on some stacks
            }
            in = ok;
        }
        InputStream body = new java.io.FilterInputStream(in) {
            @Override public void close() throws IOException {
                try { super.close(); } finally { c.disconnect(); }
            }
        };
        return new Net.Response() {
            @Override public int statusCode() { return code; }
            @Override public Optional<String> header(String name) { return Optional.ofNullable(c.getHeaderField(name)); }
            @Override public InputStream body() { return body; }
        };
    }

    // ------------------------------------------------------------------ WebSocket (Netty client)

    private static volatile EventLoopGroup group;
    private static final ExecutorService CALLBACKS = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "net-ws-callback");
        t.setDaemon(true);
        return t;
    });

    private static EventLoopGroup group() {
        EventLoopGroup g = group;
        if (g != null) return g;
        synchronized (PortableNet.class) {
            if (group == null) {
                group = new NioEventLoopGroup(2, r -> {
                    Thread t = new Thread(r, "net-ws");
                    t.setDaemon(true);
                    return t;
                });
            }
            return group;
        }
    }

    @Override
    public CompletableFuture<Net.WebSocket> webSocket(URI uri, Duration connectTimeout, Net.WsListener listener) {
        CompletableFuture<Net.WebSocket> done = new CompletableFuture<>();
        try {
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(java.util.Locale.ROOT);
            if (!scheme.equals("ws") && !scheme.equals("wss")) throw new IllegalArgumentException("not a WebSocket URL: " + uri);
            boolean tls = scheme.equals("wss");
            String host = uri.getHost();
            int port = uri.getPort() > 0 ? uri.getPort() : tls ? 443 : 80;
            SslContext ssl = tls ? SslContextBuilder.forClient().sslProvider(SslProvider.JDK).build() : null;
            WebSocketClientHandshaker hs = WebSocketClientHandshakerFactory.newHandshaker(uri, WebSocketVersion.V13, null, false,
                    new DefaultHttpHeaders(), MAX_MESSAGE, true, false, 10_000L, false, false);   // last false: no Origin header
            Handler h = new Handler(hs, listener, done);
            Bootstrap b = new Bootstrap().group(group()).channel(NioSocketChannel.class)
                    .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, (int) Math.max(1, connectTimeout == null ? 10_000 : connectTimeout.toMillis()))
                    .option(ChannelOption.TCP_NODELAY, true)
                    .handler(new ChannelInitializer<SocketChannel>() {
                        @Override
                        protected void initChannel(SocketChannel ch) {
                            if (ssl != null) {   // check the server's name too (Netty's client engine does not by default)
                                io.netty.handler.ssl.SslHandler sh = ssl.newHandler(ch.alloc(), host, port);
                                javax.net.ssl.SSLParameters sp = sh.engine().getSSLParameters();
                                sp.setEndpointIdentificationAlgorithm("HTTPS");
                                sh.engine().setSSLParameters(sp);
                                ch.pipeline().addLast(sh);
                            }
                            ch.pipeline().addLast(new HttpClientCodec(), new HttpObjectAggregator(1 << 16),
                                    new WebSocketFrameAggregator(MAX_MESSAGE), h);
                        }
                    });
            b.connect(host, port).addListener((ChannelFuture f) -> {
                if (!f.isSuccess()) done.completeExceptionally(f.cause());
            });
        } catch (Exception e) {
            done.completeExceptionally(e);
        }
        return done;
    }

    /** Runs a socket's callbacks one at a time, in order, on the shared callback pool. */
    private static final class Serial {
        private final ConcurrentLinkedQueue<Runnable> q = new ConcurrentLinkedQueue<>();
        private final AtomicBoolean running = new AtomicBoolean();

        void run(Runnable r) {
            q.add(r);
            drain();
        }

        private void drain() {
            if (!running.compareAndSet(false, true)) return;
            CALLBACKS.execute(() -> {
                try {
                    for (Runnable r; (r = q.poll()) != null; ) {
                        try { r.run(); } catch (RuntimeException e) { System.err.println("WebSocket callback failed: " + e); }
                    }
                } finally {
                    running.set(false);
                    if (!q.isEmpty()) drain();
                }
            });
        }
    }

    private static CompletableFuture<Void> future(ChannelFuture f) {
        CompletableFuture<Void> c = new CompletableFuture<>();
        f.addListener(x -> {
            if (x.isSuccess()) c.complete(null);
            else c.completeExceptionally(x.cause() == null ? new IOException("send failed") : x.cause());
        });
        return c;
    }

    private static final class Handler extends SimpleChannelInboundHandler<Object> {
        private final WebSocketClientHandshaker hs;
        private final Net.WsListener l;
        private final CompletableFuture<Net.WebSocket> done;
        private final Serial serial = new Serial();
        private final AtomicBoolean ended = new AtomicBoolean();
        private volatile Channel ch;
        private volatile boolean closeSent, opened;
        private final Net.WebSocket socket = new Net.WebSocket() {
            @Override public CompletableFuture<?> sendText(String text) {
                Channel c = ch;
                if (c == null || !c.isActive()) {
                    CompletableFuture<Void> f = new CompletableFuture<>();
                    f.completeExceptionally(new IOException("WebSocket closed"));
                    return f;
                }
                return future(c.writeAndFlush(new TextWebSocketFrame(text)));
            }

            @Override public CompletableFuture<?> sendClose(int code, String reason) {
                Channel c = ch;
                if (c == null || !c.isActive()) return CompletableFuture.completedFuture(null);
                closeSent = true;
                CompletableFuture<Void> f = future(c.writeAndFlush(new CloseWebSocketFrame(code, reason == null ? "" : reason)));
                c.eventLoop().schedule(() -> { c.close(); }, 5, TimeUnit.SECONDS);   // the other side should close first
                return f;
            }

            @Override public void abort() {
                Channel c = ch;
                if (c != null) c.close();
            }
        };

        Handler(WebSocketClientHandshaker hs, Net.WsListener l, CompletableFuture<Net.WebSocket> done) {
            this.hs = hs;
            this.l = l;
            this.done = done;
        }

        @Override
        public void channelActive(ChannelHandlerContext ctx) {
            ch = ctx.channel();
            hs.handshake(ctx.channel());
        }

        @Override
        protected void channelRead0(ChannelHandlerContext ctx, Object msg) {
            if (!hs.isHandshakeComplete()) {
                if (msg instanceof FullHttpResponse) {
                    try {
                        hs.finishHandshake(ctx.channel(), (FullHttpResponse) msg);
                    } catch (Exception e) {
                        done.completeExceptionally(e);
                        ended.set(true);
                        ctx.close();
                        return;
                    }
                    opened = true;
                    serial.run(() -> {
                        l.onOpen(socket);
                        done.complete(socket);
                    });
                }
                return;
            }
            if (msg instanceof TextWebSocketFrame) {
                String t = ((TextWebSocketFrame) msg).text();
                serial.run(() -> l.onText(socket, t));
            } else if (msg instanceof PingWebSocketFrame) {
                ctx.writeAndFlush(new PongWebSocketFrame(((PingWebSocketFrame) msg).content().retain()));
            } else if (msg instanceof CloseWebSocketFrame) {
                CloseWebSocketFrame f = (CloseWebSocketFrame) msg;
                int code = f.statusCode() < 0 ? 1005 : f.statusCode();
                String reason = f.reasonText();
                if (!closeSent) {
                    closeSent = true;
                    ctx.writeAndFlush(new CloseWebSocketFrame(code == 1005 ? 1000 : code, "")).addListener(x -> ctx.close());
                } else {
                    ctx.close();
                }
                if (ended.compareAndSet(false, true)) serial.run(() -> l.onClose(socket, code, reason == null ? "" : reason));
            }
        }

        @Override
        public void channelInactive(ChannelHandlerContext ctx) {
            if (!opened) {   // the handshake never finished: only the future fails (no listener call, as the JDK client)
                done.completeExceptionally(new IOException("closed before the WebSocket opened"));
                return;
            }
            if (ended.compareAndSet(false, true)) serial.run(() -> l.onError(socket, new IOException("WebSocket connection lost")));
        }

        @Override
        public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
            if (!opened) done.completeExceptionally(cause);
            else if (ended.compareAndSet(false, true)) serial.run(() -> l.onError(socket, cause));
            ctx.close();
        }
    }
}
