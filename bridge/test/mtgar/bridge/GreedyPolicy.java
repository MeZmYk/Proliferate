// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * A simple "aggressive player" for demos: it only ever picks options Forge offered.
 *  - priority: play a land, else cast our commander, else the first spell Forge says is affordable
 *    (never "Activate", to avoid loops)
 *  - targets: something an opponent controls (or an opponent) if offered
 *  - attack: every creature attacks the opponent with the lowest life still in the game
 *  - everything else: ScriptPolicy's safe defaults (Auto-pay, keep hand, OK...)
 */
public class GreedyPolicy extends ScriptPolicy {
    private final String me;
    private int castsThisTurn = 0, lastTurn = -1, samePayMana = 0;

    public GreedyPolicy(String me) {
        super(List.of());
        this.me = me;
    }

    @Override
    protected JsonObject decide(JsonObject d) {
        if (decisionsAnswered > 3000) return super.decide(d);   // ScriptPolicy's safety net concedes
        String kind = str(d, "kind");
        JsonObject state = d.getAsJsonObject("state");
        int turn = state.get("turn").getAsInt();
        if (turn != lastTurn) { lastTurn = turn; castsThisTurn = 0; }
        var options = d.getAsJsonArray("options");

        if (kind.equals("payMana")) {   // Auto, but give up (Cancel) if Forge keeps asking for the same payment
            samePayMana++;
            if (samePayMana > 3) {
                samePayMana = 0;
                List<Integer> cancel = idsWithLabel(d, "Cancel");
                if (cancel.isEmpty()) cancel = idsWithLabel(d, "Don't pay");   // R15 boards-c: an "unless" payment's Cancel
                if (!cancel.isEmpty()) return choose(d, cancel);
            }
            return super.decide(d);
        }
        samePayMana = 0;

        if (kind.equals("priority") && state.getAsJsonArray("stack").isEmpty() && castsThisTurn < 8) {
            // order of preference: a land, our commander from the command zone, any other spell
            for (String verb : new String[] { "Play ", "Command", "Cast " }) {
                for (JsonElement e : options) {
                    JsonObject o = e.getAsJsonObject();
                    boolean affordable = !o.has("affordable") || o.get("affordable").getAsBoolean();
                    boolean match = verb.equals("Command") ? str(o, "label").startsWith("Cast ") && "Command".equals(str(o, "zone"))
                            : str(o, "label").startsWith(verb);
                    if (match && affordable) {
                        castsThisTurn++;
                        return choose(d, List.of(o.get("id").getAsInt()));
                    }
                }
            }
        }
        if (kind.equals("target")) {
            for (JsonElement e : options) {
                JsonObject o = e.getAsJsonObject();
                String label = str(o, "label");
                if (o.has("button") || label.equals(me) || label.contains("(" + me + ",")) continue;
                return choose(d, List.of(o.get("id").getAsInt()));   // an opponent or their permanent
            }
        }
        if (kind.equals("attack")) {
            String victim = weakestOpponent(state);
            List<Integer> ids = new ArrayList<>();
            for (JsonElement e : options) {
                JsonObject o = e.getAsJsonObject();
                if (victim != null && victim.equals(str(o, "defender"))) ids.add(o.get("id").getAsInt());
            }
            return choose(d, ids);
        }
        return super.decide(d);
    }

    private String weakestOpponent(JsonObject state) {
        String best = null;
        int bestLife = Integer.MAX_VALUE;
        for (JsonElement e : state.getAsJsonArray("players")) {
            JsonObject p = e.getAsJsonObject();
            if (str(p, "name").equals(me) || p.has("eliminated")) continue;
            if (p.get("life").getAsInt() < bestLife) { bestLife = p.get("life").getAsInt(); best = str(p, "name"); }
        }
        return best;
    }

    private static List<Integer> idsWithLabel(JsonObject d, String label) {
        List<Integer> ids = new ArrayList<>();
        for (JsonElement e : d.getAsJsonArray("options")) {
            if (str(e.getAsJsonObject(), "label").equals(label)) ids.add(e.getAsJsonObject().get("id").getAsInt());
        }
        return ids;
    }
}
