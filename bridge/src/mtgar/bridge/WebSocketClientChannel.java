// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * The client side of the WebSocket connection, using Java's built-in WebSocket (no extra library).
 * Used by the command-line Client and by the network test. A Unity/Quest client would do the same
 * thing in C#: connect, send {"type":"join","seat":1}, then answer decisions.
 */
public class WebSocketClientChannel implements Channel {
    private static final JsonObject CLOSED = new JsonObject();
    private final BlockingQueue<JsonObject> incoming = new LinkedBlockingQueue<>();
    private final WebSocket socket;

    public WebSocketClientChannel(String url, Integer seat) {
        this(url, seat, null);
    }

    /** token != null = rejoin the seat that token belongs to (it came in the first "welcome"). */
    public WebSocketClientChannel(String url, Integer seat, String token) {
        StringBuilder partial = new StringBuilder();   // a long message can arrive in several pieces
        WebSocket.Listener listener = new WebSocket.Listener() {
            @Override
            public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
                partial.append(data);
                if (last) {
                    incoming.add(JsonParser.parseString(partial.toString()).getAsJsonObject());
                    partial.setLength(0);
                }
                ws.request(1);
                return null;
            }

            @Override
            public CompletionStage<?> onClose(WebSocket ws, int statusCode, String reason) {
                incoming.add(CLOSED);
                return null;
            }

            @Override
            public void onError(WebSocket ws, Throwable error) {
                incoming.add(CLOSED);
            }
        };
        socket = HttpClient.newHttpClient().newWebSocketBuilder().buildAsync(URI.create(url), listener).join();
        JsonObject join = new JsonObject();
        join.addProperty("type", "join");
        if (token != null) join.addProperty("token", token);
        else if (seat != null) join.addProperty("seat", seat);
        send(join);
    }

    @Override
    public synchronized void send(JsonObject message) {
        socket.sendText(message.toString(), true).join();
    }

    @Override
    public JsonObject receive() {
        try {
            JsonObject m = incoming.take();
            return m == CLOSED ? null : m;
        } catch (InterruptedException e) {
            return null;
        }
    }

    /** Drop the connection without saying goodbye (like a crash or Wi-Fi loss). Used by the reconnect test. */
    public void abort() {
        socket.abort();
        incoming.add(CLOSED);   // the listener hears nothing of an abort: whoever waits in receive() would wait for ever
    }

    public void close() {
        socket.sendClose(WebSocket.NORMAL_CLOSURE, "bye");
    }
}
