// mtg-ar bridge. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.HashMap;
import java.util.Map;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * 0.3.3 (checklist A143: 33 Zulaport Cutthroats dying together = 1,089 triggers = one 685 KB question, near the online relay's
 * frame limit): a stack item that reads exactly like an earlier one is sent as {"id":n,"same":first item's id}. Only for a
 * client that says it can read this ("packStack":true in a reply or in its smartStops); every other client gets the stack as
 * before. The order and the ids are unchanged, so the client only has to put the first item's fields back.
 */
final class StackPack {
    private StackPack() {}

    /** Packs state.stack in place. */
    static void pack(JsonObject state) {
        if (state == null || !state.has("stack") || !state.get("stack").isJsonArray()) return;
        JsonArray stack = state.getAsJsonArray("stack"), out = new JsonArray();
        Map<String, JsonElement> first = new HashMap<>();
        for (JsonElement e : stack) {
            JsonObject body = e.getAsJsonObject().deepCopy();
            JsonElement id = body.remove("id");
            JsonElement same = first.putIfAbsent(body.toString(), id);
            if (same == null) { out.add(e); continue; }
            JsonObject o = new JsonObject();
            o.add("id", id);
            o.add("same", same);
            out.add(o);
        }
        state.add("stack", out);
    }

    /** The reply's (or its smartStops') "packStack", or null when it says nothing. */
    static Boolean asked(JsonObject reply) {
        if (reply == null) return null;
        JsonElement p = reply.has("packStack") ? reply.get("packStack")
                : reply.has("smartStops") && reply.get("smartStops").isJsonObject() ? reply.getAsJsonObject("smartStops").get("packStack") : null;
        return p == null || !p.isJsonPrimitive() ? null : (Boolean) p.getAsBoolean();
    }

    /** A message for a page that doesn't read "same": its state's stack in full (nothing to do for most messages). */
    static void unpackAny(JsonObject message) {
        if (message != null && message.has("state") && message.get("state").isJsonObject()) unpackState(message.getAsJsonObject("state"));
    }

    static void unpackState(JsonObject state) {
        if (state == null || !state.has("stack") || !state.get("stack").isJsonArray()) return;
        for (JsonElement e : state.getAsJsonArray("stack")) if (e.isJsonObject() && e.getAsJsonObject().has("same")) { unpack(state); return; }
    }

    /** What the client does. */
    static void unpack(JsonObject state) {
        JsonArray out = new JsonArray();
        Map<Integer, JsonObject> by = new HashMap<>();
        for (JsonElement e : state.getAsJsonArray("stack")) {
            JsonObject o = e.getAsJsonObject();
            if (o.has("same")) {
                JsonObject full = by.get(o.get("same").getAsInt()).deepCopy();
                full.add("id", o.get("id"));
                o = full;
            } else by.put(o.get("id").getAsInt(), o);
            out.add(o);
        }
        state.add("stack", out);
    }
}
