// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;

import com.sun.net.httpserver.HttpExchange;

/**
 * R21 arch: HttpCall over the JDK's built-in server (the desktop app; TesterServer.start). Every call goes straight to
 * the HttpExchange, so the desktop behaves exactly as before. Desktop only: the Android build leaves this file out.
 */
final class JdkHttpCall implements HttpCall {
    private final HttpExchange ex;
    private final Headers request, response;

    JdkHttpCall(HttpExchange ex) {
        this.ex = ex;
        this.request = wrap(ex.getRequestHeaders());
        this.response = wrap(ex.getResponseHeaders());
    }

    private static Headers wrap(com.sun.net.httpserver.Headers h) {
        return new Headers() {
            @Override public String getFirst(String name) { return h.getFirst(name); }
            @Override public void set(String name, String value) { h.set(name, value); }
        };
    }

    @Override public URI getRequestURI() { return ex.getRequestURI(); }
    @Override public String getRequestMethod() { return ex.getRequestMethod(); }
    @Override public Headers getRequestHeaders() { return request; }
    @Override public Headers getResponseHeaders() { return response; }
    @Override public InputStream getRequestBody() { return ex.getRequestBody(); }
    @Override public OutputStream getResponseBody() { return ex.getResponseBody(); }
    @Override public void sendResponseHeaders(int code, long length) throws IOException { ex.sendResponseHeaders(code, length); }
    @Override public void setStreams(InputStream in, OutputStream out) { ex.setStreams(in, out); }
    @Override public void close() { ex.close(); }
}
