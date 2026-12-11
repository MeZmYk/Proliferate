// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * A simple client "brain" that answers bridge decisions from a script of intents, used by the
 * tests and the command-line client. Each intent says what to pick the next time a matching
 * decision shows up, by matching option labels (case-insensitive: an exact label first, then
 * "contains", then "contains every word", so "Hill Giant blocks Colossal" finds
 * "Hill Giant (Opponent, #150) blocks Colossal Dreadmaw (You, #132)"):
 *
 *   {"kind":"priority","pick":"Cast Llanowar Elves"}
 *   {"kind":"payMana","pick":"Forest"}
 *   {"kind":"attack","pick":["Llanowar Elves"]}
 *   {"kind":"target","pick":"Bob"}
 *   {"kind":"priority","pick":"Shock","if":{"turn":2,"phase":"COMBAT_DECLARE_ATTACKERS","stack":"empty"}}
 *   {"kind":"assignDamage","amounts":{"Grizzly Bears":2,"Opponent":3}}     (split by label)
 *   {"kind":"number","number":3}          (typed answers, e.g. X; or {"kind":"text","text":"Island"})
 *   {"concede":true}                      (or {"concede":true,"if":{"turn":3}})
 *
 * An intent waits until a decision of its kind offers all the options it names. Every other
 * decision gets a safe default: pass priority, Auto-pay mana, keep the hand, don't attack/block,
 * press OK when it's offered, otherwise the first option(s).
 */
public class ScriptPolicy {
    private final Deque<JsonObject> intents;
    private final List<JsonObject> received = Collections.synchronizedList(new ArrayList<>());
    protected int decisionsAnswered = 0;

    public ScriptPolicy(List<JsonObject> intents) {
        this.intents = new ArrayDeque<>(intents);
    }

    public List<JsonObject> received() { return received; }
    public int intentsLeft() { return intents.size(); }

    /** Handle one message from the bridge; returns the reply to send, or null if none is needed. */
    public synchronized JsonObject onMessage(JsonObject msg) {
        received.add(msg);
        if (!"decision".equals(str(msg, "type"))) return null;
        decisionsAnswered++;
        return decide(msg);
    }

    /** Pick an answer for one decision (tests can override this, e.g. to play randomly). */
    protected JsonObject decide(JsonObject msg) {
        JsonObject next = intents.peek();
        if (next != null && next.has("concede") && matches(next, msg)) {
            intents.poll();
            JsonObject r = new JsonObject();
            r.addProperty("concede", true);
            return r;
        }
        if (decisionsAnswered > 3000) {   // safety net: never loop forever
            JsonObject r = new JsonObject();
            r.addProperty("concede", true);
            return r;
        }
        if (next != null && matches(next, msg) && (next.has("number") || next.has("text"))
                && openEnded(msg)) {   // typed answers: X, a name...
            intents.poll();
            JsonObject r = new JsonObject();
            r.addProperty("seq", msg.get("seq").getAsInt());
            if (next.has("number")) r.add("number", next.get("number"));
            else r.add("text", next.get("text"));
            return r;
        }
        if (next != null && matches(next, msg) && next.has("amounts")) {   // split damage / divide
            JsonObject amounts = resolveAmounts(next.getAsJsonObject("amounts"), msg.getAsJsonArray("options"));
            if (amounts != null) {
                intents.poll();
                JsonObject r = new JsonObject();
                r.addProperty("seq", msg.get("seq").getAsInt());
                r.add("amounts", amounts);
                return r;
            }
        }
        if (next != null && matches(next, msg) && !next.has("amounts") && !next.has("number") && !next.has("text")) {
            List<Integer> ids = resolve(next.get("pick"), msg.getAsJsonArray("options"));
            if (ids != null) {
                intents.poll();
                return choose(msg, ids);
            }
        }
        JsonObject special = specialDefault(msg);
        return special != null ? special : choose(msg, defaults(msg));
    }

    private static boolean matches(JsonObject intent, JsonObject decision) {
        if (intent.has("kind") && !str(intent, "kind").equals(str(decision, "kind"))) return false;
        if (!intent.has("if")) return true;
        JsonObject cond = intent.getAsJsonObject("if");
        JsonObject state = decision.getAsJsonObject("state");
        if (cond.has("turn") && cond.get("turn").getAsInt() != state.get("turn").getAsInt()) return false;
        if (cond.has("phase") && !str(cond, "phase").equals(str(state, "phase"))) return false;
        if (cond.has("stack")) {
            boolean empty = state.getAsJsonArray("stack").isEmpty();
            if (str(cond, "stack").equals("empty") != empty) return false;   // "empty" or "nonEmpty"
        }
        return true;
    }

    /** Find one option per wanted label; null if any is missing (the intent then waits). */
    private static List<Integer> resolve(JsonElement pick, JsonArray options) {
        List<String> wanted = new ArrayList<>();
        if (pick == null) return List.of();
        if (pick.isJsonArray()) for (JsonElement e : pick.getAsJsonArray()) wanted.add(e.getAsString());
        else wanted.add(pick.getAsString());
        List<Integer> ids = new ArrayList<>();
        for (String w : wanted) {
            Integer found = null;
            for (JsonElement e : options) {   // an exact label wins ("Opponent" the player, not "Hill Giant (Opponent, #5)")
                JsonObject o = e.getAsJsonObject();
                int id = o.get("id").getAsInt();
                if (!ids.contains(id) && str(o, "label").equalsIgnoreCase(w)) { found = id; break; }
            }
            if (found == null) for (JsonElement e : options) {
                JsonObject o = e.getAsJsonObject();
                int id = o.get("id").getAsInt();
                if (!ids.contains(id) && str(o, "label").toLowerCase().contains(w.toLowerCase())) { found = id; break; }
            }
            if (found == null) for (JsonElement e : options) {   // last try: every word appears ("Hill Giant blocks Colossal")
                JsonObject o = e.getAsJsonObject();
                int id = o.get("id").getAsInt();
                String label = str(o, "label").toLowerCase();
                boolean all = true;
                for (String word : w.toLowerCase().split(" ")) if (!label.contains(word)) all = false;
                if (!ids.contains(id) && all) { found = id; break; }
            }
            if (found == null) return null;
            ids.add(found);
        }
        return ids;
    }

    /** {"Forked Bolt target label part": 1, ...} -> {"<option id>": 1, ...}; null if a label isn't offered. */
    private static JsonObject resolveAmounts(JsonObject wanted, JsonArray options) {
        JsonObject out = new JsonObject();
        for (String label : wanted.keySet()) {
            List<Integer> ids = resolve(new com.google.gson.JsonPrimitive(label), options);
            if (ids == null) return null;
            out.addProperty(String.valueOf(ids.get(0)), wanted.get(label).getAsInt());
        }
        return out;
    }

    /** A typed-answer decision: no options except buttons (an X question may carry a "Cancel" button, QA3 N4). */
    protected static boolean openEnded(JsonObject d) {
        for (JsonElement e : d.getAsJsonArray("options")) if (!e.getAsJsonObject().has("button")) return false;
        return true;
    }

    /** Default answers for decisions that are not a list of option ids. null = use defaults(). */
    protected static JsonObject specialDefault(JsonObject d) {
        String kind = str(d, "kind");
        JsonObject r = new JsonObject();
        r.addProperty("seq", d.get("seq").getAsInt());
        if (kind.equals("text")) {
            r.addProperty("text", str(d, "initial"));
            return r;
        }
        if (kind.equals("number") && openEnded(d)) {
            r.addProperty("number", d.get("min").getAsInt());
            return r;
        }
        if (kind.equals("divide")) {      // give each target its minimum, the rest to whoever still has room
            JsonArray options = d.getAsJsonArray("options");
            int left = d.get("total").getAsInt();
            int[] a = new int[options.size()];
            for (int i = 0; i < a.length; i++) {
                a[i] = options.get(i).getAsJsonObject().get("min").getAsInt();
                left -= a[i];
            }
            for (int i = 0; i < a.length && left > 0; i++) {
                int room = options.get(i).getAsJsonObject().get("max").getAsInt() - a[i];
                int give = Math.min(room, left);
                a[i] += give;
                left -= give;
            }
            JsonObject amounts = new JsonObject();
            for (int i = 0; i < a.length; i++) amounts.addProperty(String.valueOf(i), a[i]);
            r.add("amounts", amounts);
            return r;
        }
        return null;   // assignDamage defaults to its "Auto" button via defaults()
    }

    private static List<Integer> defaults(JsonObject d) {
        String kind = str(d, "kind");
        JsonArray options = d.getAsJsonArray("options");
        int min = d.get("min").getAsInt();
        if (kind.equals("priority") || kind.equals("attack") || kind.equals("block")) {
            return kind.equals("priority") ? List.of(0) : List.of();   // pass / no attack / no block
        }
        if (d.has("ordered")) {   // keep Forge's order; choose as few as allowed
            List<Integer> ids = new ArrayList<>();
            for (int i = 0; i < min; i++) ids.add(i);
            return ids;
        }
        for (String preferred : new String[] { "Keep", "Auto" }) {         // keep hand, auto-pay mana
            List<Integer> ids = resolve(new com.google.gson.JsonPrimitive(preferred), options);
            if (ids != null && min <= 1) return ids;
        }
        for (JsonElement e : options) {                                    // press OK if Forge offers it
            JsonObject o = e.getAsJsonObject();
            if ("ok".equals(str(o, "button"))) return List.of(o.get("id").getAsInt());
        }
        List<Integer> ids = new ArrayList<>();
        for (int i = 0; i < Math.max(min, kind.startsWith("input") || kind.equals("target") || kind.equals("select") ? 1 : 0); i++) ids.add(i);
        return ids;
    }

    protected static JsonObject choose(JsonObject decision, List<Integer> ids) {
        JsonObject r = new JsonObject();
        r.addProperty("seq", decision.get("seq").getAsInt());
        JsonArray a = new JsonArray();
        for (int id : ids) a.add(id);
        r.add("choose", a);
        return r;
    }

    static String str(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() ? "" : e.getAsString();
    }
}
