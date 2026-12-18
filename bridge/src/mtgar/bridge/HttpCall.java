// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;

/**
 * R21 arch: one HTTP request to the app's server, as the route handlers (TesterServer, AppServer, OnlineHost,
 * ValuePack, AppUpdate, CardSync, CurveStats, Optimizer, OptimizerApi) see it. The method names are those of the JDK's
 * com.sun.net.httpserver.HttpExchange, which the handlers used before, so their code did not change; the desktop app
 * still runs the JDK's server (JdkHttpCall wraps each exchange). Android has no com.sun.net.httpserver: the Android app
 * implements this interface over Netty (docs/ANDROID-PLAN.md), with no other change to the handlers.
 */
public interface HttpCall {

    /** Request or response headers (case-insensitive names). */
    interface Headers {
        /** The first value of a header, or null. */
        String getFirst(String name);

        /** Replaces a header's values with this one. */
        void set(String name, String value);
    }

    URI getRequestURI();

    String getRequestMethod();

    Headers getRequestHeaders();

    Headers getResponseHeaders();

    InputStream getRequestBody();

    OutputStream getResponseBody();

    /** Status and body length (0 = unknown length, chunked; -1 = no body), as HttpExchange.sendResponseHeaders. */
    void sendResponseHeaders(int code, long length) throws IOException;

    /** Replaces the request body stream and/or the response body stream (null = keep), as HttpExchange.setStreams. */
    void setStreams(InputStream in, OutputStream out);

    /** Ends the exchange (closes the streams). */
    void close();
}
