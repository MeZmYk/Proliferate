// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import forge.game.card.Card;
import forge.game.player.PlayerView;
import forge.gamemodes.match.input.InputPayMana;

/**
 * Round 10: the auto-pay preview. While a cost is being paid, Forge's payment prompt (InputPayMana) works out which of
 * your sources its "Auto" button would tap (ComputerUtilMana.getManaSourcesToPayCost, the same planner the button runs,
 * kept in its private autoPayManaSources) to light them up on its own screen. The bridge sends that plan with the
 * payMana decision, so the table can highlight those cards and say "Auto-pay will tap: Forest, Command Tower" before
 * you accept (Auto) or tap sources yourself:
 *   "plannedTaps":[{"id":134,"name":"Forest"},{"id":140,"name":"Command Tower"}],
 *   "autoPayText":"Auto-pay will tap: Forest, Command Tower"
 * Absent when Forge finds no way to pay (then "canPay":false) or the cost needs no source.
 * When SmartPay has a better plan for this cost (see SmartPay), the plan is SmartPay's and "smartPay":true is added;
 * choosing Auto then taps exactly those sources.
 */
final class AutoPay {
    private AutoPay() {}

    /** Forge's plan for the Auto button, or null (not known yet / cannot pay). */
    static List<Card> forgePlan(InputPayMana input) {
        Object known = field(input, "autoPayManaSourcesKnown");
        if (!(known instanceof Boolean b) || !b) return null;
        Object plan = field(input, "autoPayManaSources");
        if (!(plan instanceof Iterable<?> it)) return null;
        List<Card> out = new ArrayList<>();
        for (Object o : it) if (o instanceof Card c) out.add(c);
        return out;
    }

    /** Adds "plannedTaps" and "autoPayText" for these sources (nothing if the list is empty). */
    static void describe(List<Card> plan, PlayerView me, JsonObject extra) {
        if (plan == null || plan.isEmpty()) return;
        JsonArray taps = new JsonArray();
        Map<String, Integer> names = new LinkedHashMap<>();
        for (Card c : plan) {
            JsonObject j = new JsonObject();
            j.addProperty("id", c.getId());
            j.addProperty("name", c.getName());
            taps.add(j);
            names.merge(c.getName(), 1, Integer::sum);
        }
        extra.add("plannedTaps", taps);
        List<String> parts = new ArrayList<>();
        for (Map.Entry<String, Integer> e : names.entrySet()) parts.add(e.getValue() > 1 ? e.getKey() + " ×" + e.getValue() : e.getKey());
        extra.addProperty("autoPayText", "Auto-pay will tap: " + String.join(", ", parts));
    }

    static Object field(Object o, String name) {
        for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(o);
            } catch (NoSuchFieldException e) {
                // try the superclass
            } catch (IllegalAccessException | RuntimeException e) {
                return null;
            }
        }
        return null;
    }
}
