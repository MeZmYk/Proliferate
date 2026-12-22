// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import com.google.gson.JsonObject;

/**
 * A two-way pipe of JSON messages between the bridge and ONE player's client.
 * Implementations: stdin/stdout (StdioChannel), WebSocket (WebSocketServer), in-memory (QueueChannel, for tests).
 */
public interface Channel {
    /** Send one JSON message to the client. Must be safe to call from any thread. */
    void send(JsonObject message);

    /** Wait for the client's next JSON message. Returns null if the client is gone. */
    JsonObject receive();

    /**
     * R15 table-polish (LO-14): where a {"type":"settings","smartStops":{...}} message goes the moment it arrives, even
     * while no decision is open (a table setting changed during the opponents' turns used to wait for the next answer,
     * so the turn in progress followed the old setting). Channels that cannot deliver it early ignore this.
     */
    default void onSettings(java.util.function.Consumer<JsonObject> sink) {}

    /**
     * 0.3.3 (J-2): this player conceded, or is gone for good ("gone": true), and nobody has read it yet because the game is
     * busy with somebody else: that message, taken out of the line, else null. Never waits.
     */
    default JsonObject takeConcede() { return null; }

    /**
     * The same, but only what this player said (or the host, who removed them), never "gone". takeConcede() may note that their time is
     * up, so ask it only when "gone" really takes them out.
     */
    default JsonObject takeSaid() { return null; }

    static boolean concedes(JsonObject m) { return m.has("concede") && m.get("concede").isJsonPrimitive() && m.get("concede").getAsBoolean(); }

    static JsonObject gone() {
        JsonObject m = new JsonObject();
        m.addProperty("concede", true);
        m.addProperty("gone", true);
        return m;
    }
}
