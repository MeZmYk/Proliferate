// Proliferate for Android. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package app.proliferate;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;

import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.DefaultHttpHeaders;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpHeaders;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpUtil;
import io.netty.handler.codec.http.HttpVersion;

import mtgar.bridge.HttpCall;

/**
 * One request of AndroidHttpFront as the bridge's routes see it (HttpCall = the 9 HttpExchange methods they use).
 * The request body is copied when the call is made (Netty frees its buffer right after); the response is collected and
 * sent as one message when the route closes the call (every route answers with a whole byte array).
 */
final class NettyHttpCall implements HttpCall {
    private final ChannelHandlerContext ctx;
    private final URI uri;
    private final String method;
    private final boolean keepAlive;
    private final Headers request, response;
    private final HttpHeaders responseHeaders = new DefaultHttpHeaders();
    private InputStream in;
    private OutputStream out;
    private final ByteArrayOutputStream body = new ByteArrayOutputStream();
    private int status = -1;
    private long length;
    private boolean closed;

    NettyHttpCall(ChannelHandlerContext ctx, FullHttpRequest req) {
        this.ctx = ctx;
        this.uri = URI.create(req.uri());
        this.method = req.method().name();
        this.keepAlive = HttpUtil.isKeepAlive(req);
        HttpHeaders rh = req.headers().copy();
        this.request = wrap(rh);
        this.response = wrap(responseHeaders);
        this.in = new ByteArrayInputStream(ByteBufUtil.getBytes(req.content()));
        this.out = new OutputStream() {
            @Override public void write(int b) { body.write(b); }
            @Override public void write(byte[] b, int off, int len) { body.write(b, off, len); }
            @Override public void close() { NettyHttpCall.this.close(); }
        };
    }

    private static Headers wrap(HttpHeaders h) {
        return new Headers() {
            @Override public String getFirst(String name) { return h.get(name); }
            @Override public void set(String name, String value) { h.set(name, value); }
        };
    }

    @Override public URI getRequestURI() { return uri; }
    @Override public String getRequestMethod() { return method; }
    @Override public Headers getRequestHeaders() { return request; }
    @Override public Headers getResponseHeaders() { return response; }
    @Override public synchronized InputStream getRequestBody() { return in; }
    @Override public synchronized OutputStream getResponseBody() { return out; }

    @Override
    public synchronized void sendResponseHeaders(int code, long length) throws IOException {
        if (status >= 0) throw new IOException("headers already sent");
        status = code;
        this.length = length;
    }

    @Override
    public synchronized void setStreams(InputStream i, OutputStream o) {
        if (i != null) in = i;
        if (o != null) out = o;
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        if (status < 0) {   // no answer (a failed route): drop the connection, as the JDK server does
            ctx.close();
            return;
        }
        byte[] b = length == -1 || "HEAD".equals(method) ? new byte[0] : body.toByteArray();
        FullHttpResponse resp = new DefaultFullHttpResponse(HttpVersion.HTTP_1_1, HttpResponseStatus.valueOf(status),
                Unpooled.wrappedBuffer(b));
        resp.headers().set(responseHeaders);
        HttpUtil.setContentLength(resp, b.length);
        HttpUtil.setKeepAlive(resp, keepAlive);
        ctx.writeAndFlush(resp);   // HttpServerKeepAliveHandler closes the connection when the request asked for it
    }
}
