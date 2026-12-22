// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import com.google.gson.JsonObject;

/**
 * An in-memory channel: the bridge side and a client side share two queues.
 * Used by tests to play without any network or extra process.
 */
public class QueueChannel implements Channel {
    private static final JsonObject CLOSED = new JsonObject();

    private final BlockingQueue<JsonObject> toClient;
    private final BlockingQueue<JsonObject> toBridge;

    private QueueChannel(BlockingQueue<JsonObject> toClient, BlockingQueue<JsonObject> toBridge) {
        this.toClient = toClient;
        this.toBridge = toBridge;
    }

    /** Returns {bridgeSide, clientSide}. */
    public static QueueChannel[] pair() {
        BlockingQueue<JsonObject> a = new LinkedBlockingQueue<>();
        BlockingQueue<JsonObject> b = new LinkedBlockingQueue<>();
        return new QueueChannel[] { new QueueChannel(a, b), new QueueChannel(b, a) };
    }

    @Override
    public void send(JsonObject message) {
        toClient.add(message.deepCopy());
    }

    @Override
    public JsonObject receive() {
        try {
            JsonObject m = toBridge.poll(10, TimeUnit.MINUTES);
            return m == null || m == CLOSED ? null : m;
        } catch (InterruptedException e) {
            return null;
        }
    }

    @Override
    public JsonObject takeConcede() {
        for (JsonObject m : toBridge) {
            if (m == CLOSED) return Channel.gone();
            if (Channel.concedes(m) && toBridge.remove(m)) return m;
        }
        return null;
    }

    @Override
    public JsonObject takeSaid() {
        for (JsonObject m : toBridge) if (m != CLOSED && Channel.concedes(m) && toBridge.remove(m)) return m;
        return null;
    }

    /** Tell the other side we are gone. */
    public void close() {
        toClient.add(CLOSED);
    }
}
