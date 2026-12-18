// Proliferate for Android. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package app.proliferate;

import android.util.Log;

import java.io.IOException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import io.netty.bootstrap.ServerBootstrap;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOption;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpServerCodec;
import io.netty.handler.codec.http.HttpServerKeepAliveHandler;
import io.netty.handler.codec.http.HttpUtil;
import io.netty.handler.codec.http.HttpVersion;

import mtgar.bridge.TesterServer;

/**
 * The app's HTTP server on Android (docs/ANDROID-PLAN.md A2): Netty instead of the JDK's com.sun.net.httpserver, with
 * the same routes (TesterServer.dispatch) and the same limits. Listens on 127.0.0.1 only. Every request is answered on a
 * worker thread (routes block: card lookups, deck checks), never on Netty's event loop.
 *
 * Local security (plan 3.2): any app on the phone can reach 127.0.0.1, so /api/..., /pic and /results/... need the
 * launch secret that MainActivity puts in the WebView's cookie jar (pl_key). The web app's static files stay open.
 */
final class AndroidHttpFront {
    /** The largest request body: TesterServer's own cap (bigger bodies get 413 from the aggregator, as from capBody). */
    static final int MAX_BODY = 16 * 1024 * 1024;

    private final TesterServer server;
    private final String secret;
    private final ThreadPoolExecutor workers;
    private EventLoopGroup boss, loop;
    private Channel channel;

    AndroidHttpFront(TesterServer server, String secret) {
        this.server = server;
        this.secret = secret;
        // 8 threads on a phone (the PC uses 48): the slow routes have their own pool inside TesterServer
        this.workers = new ThreadPoolExecutor(8, 8, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), r -> {
            Thread t = new Thread(r, "app-http");
            t.setDaemon(true);
            return t;
        });
        this.workers.allowCoreThreadTimeOut(true);
    }

    void start(int port) throws IOException {
        boss = new NioEventLoopGroup(1, (java.util.concurrent.ThreadFactory) r -> daemon(r, "app-http-accept"));
        loop = new NioEventLoopGroup(2, (java.util.concurrent.ThreadFactory) r -> daemon(r, "app-http-io"));
        try {
            channel = new ServerBootstrap().group(boss, loop).channel(NioServerSocketChannel.class)
                    .option(ChannelOption.SO_BACKLOG, 512)
                    .childOption(ChannelOption.TCP_NODELAY, true)
                    .childHandler(new ChannelInitializer<SocketChannel>() {
                        @Override
                        protected void initChannel(SocketChannel ch) {
                            ch.pipeline().addLast(new HttpServerCodec(), new HttpServerKeepAliveHandler(),
                                    new HttpObjectAggregator(MAX_BODY), new Handler());
                        }
                    })
                    .bind("127.0.0.1", port).sync().channel();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted while opening the app server");
        } catch (RuntimeException e) {
            throw new IOException("could not open the app server on port " + port + ": " + e, e);
        }
    }

    void stop() {
        if (channel != null) channel.close();
        if (boss != null) boss.shutdownGracefully();
        if (loop != null) loop.shutdownGracefully();
        workers.shutdownNow();
    }

    private static Thread daemon(Runnable r, String name) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        return t;
    }

    /** True = this path needs the launch secret. */
    static boolean guarded(String path) {
        return path.startsWith("/api/") || path.equals("/pic") || path.startsWith("/results/");
    }

    /** The pl_key cookie's value in a Cookie header, or null. */
    static String cookie(String header, String name) {
        if (header == null) return null;
        for (String part : header.split(";")) {
            String p = part.trim();
            int eq = p.indexOf('=');
            if (eq > 0 && p.substring(0, eq).trim().equals(name)) return p.substring(eq + 1).trim();
        }
        return null;
    }

    /** Constant-time comparison of the secret. */
    static boolean same(String a, String b) {
        if (a == null || b == null || a.length() != b.length()) return false;
        int d = 0;
        for (int i = 0; i < a.length(); i++) d |= a.charAt(i) ^ b.charAt(i);
        return d == 0;
    }

    private final class Handler extends SimpleChannelInboundHandler<FullHttpRequest> {
        @Override
        protected void channelRead0(ChannelHandlerContext ctx, FullHttpRequest req) {
            if (!req.decoderResult().isSuccess()) {
                plain(ctx, req, HttpResponseStatus.BAD_REQUEST, "bad request");
                return;
            }
            String uri = req.uri();
            int q = uri.indexOf('?');
            String path = q < 0 ? uri : uri.substring(0, q);
            if (guarded(path) && !same(cookie(req.headers().get(HttpHeaderNames.COOKIE), "pl_key"), secret)) {
                plain(ctx, req, HttpResponseStatus.FORBIDDEN, "forbidden");
                return;
            }
            NettyHttpCall call;
            try {
                call = new NettyHttpCall(ctx, req);
            } catch (RuntimeException e) {
                plain(ctx, req, HttpResponseStatus.BAD_REQUEST, "bad request");
                return;
            }
            try {
                workers.execute(() -> {
                    try {
                        server.dispatch(call);
                    } catch (Throwable t) {
                        Log.w(Engine.TAG, "request failed: " + path, t);
                        call.close();
                    }
                });
            } catch (java.util.concurrent.RejectedExecutionException e) {
                plain(ctx, req, HttpResponseStatus.SERVICE_UNAVAILABLE, "busy");
            }
        }

        @Override
        public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
            ctx.close();
        }
    }

    private static void plain(ChannelHandlerContext ctx, FullHttpRequest req, HttpResponseStatus status, String text) {
        FullHttpResponse resp = new DefaultFullHttpResponse(HttpVersion.HTTP_1_1, status,
                Unpooled.copiedBuffer(text, java.nio.charset.StandardCharsets.UTF_8));
        resp.headers().set(HttpHeaderNames.CONTENT_TYPE, "text/plain; charset=utf-8");
        HttpUtil.setContentLength(resp, resp.content().readableBytes());
        boolean keep = HttpUtil.isKeepAlive(req);
        HttpUtil.setKeepAlive(resp, keep);
        if (keep) ctx.writeAndFlush(resp);
        else ctx.writeAndFlush(resp).addListener(ChannelFutureListener.CLOSE);
    }
}
