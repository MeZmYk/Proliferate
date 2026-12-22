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

    /**
     * 0.3.1 browser check: Forge refreshes its plan only after a source that costs mana; after a free source was tapped by
     * hand (a Bobblehead), "Auto-pay will tap" still named it. For the preview only (not for choosing how Auto pays): a
     * plan naming a tapped card is out of date, so plan the rest again the way Forge's Auto pays it (onOk: payManaCost on
     * the cost still owed), as a test under an AI controller (Forge's ensureAutoPayManaSources). Else the plan as given.
     */
    static List<Card> previewPlan(InputPayMana input, List<Card> plan) {
        if (plan == null || plan.stream().noneMatch(Card::isTapped)) return plan;
        List<Card> out = new ArrayList<>(plan);
        try {
            Object mc = field(input, "manaCost"), sa = field(input, "saPaidFor"), pl = field(input, "player"), ef = field(input, "effect");
            if (mc instanceof forge.game.mana.ManaCostBeingPaid cost && sa instanceof forge.game.spellability.SpellAbility spell
                    && pl instanceof forge.game.player.Player p) {
                boolean effect = ef instanceof Boolean e && e;
                forge.game.mana.ManaCostBeingPaid copy = new forge.game.mana.ManaCostBeingPaid(cost);
                Object[] fresh = { null };
                p.runWithController(() -> fresh[0] = forge.ai.ComputerUtilMana.getManaSourcesToPayCost(copy, spell, p, effect),
                        new forge.ai.PlayerControllerAi(p.getGame(), p, p.getOriginalLobbyPlayer()));
                out = new ArrayList<>();
                if (fresh[0] instanceof Iterable<?> f) for (Object o : f) if (o instanceof Card c) out.add(c);
            }
        } catch (RuntimeException e) {
            out.removeIf(Card::isTapped);   // at least never name a tapped card
        }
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
        // 0.3.3 (payment audit #10: Phyrexian Altar + 3 Grizzly Bears read "Auto-pay will tap: Phyrexian Altar" and Auto then
        // sacrificed creatures without asking which): a source that sacrifices or exiles another permanent is named as such, and
        // such a plan is never accepted for the player ("autoSacrifices": the table doesn't press Auto by itself)
        List<String> outlets = new ArrayList<>();
        for (Card c : plan) {
            try {
                for (forge.game.spellability.SpellAbility ma : c.getManaAbilities()) {
                    if (ma.getPayCosts() == null) continue;
                    for (forge.game.cost.CostPart part : ma.getPayCosts().getCostParts())
                        if ((part instanceof forge.game.cost.CostSacrifice || part instanceof forge.game.cost.CostExile) && !part.payCostFromSource()
                                && !outlets.contains(c.getName())) outlets.add(c.getName());
                }
            } catch (RuntimeException e) { /* only a hint */ }
        }
        String text = "Auto-pay will tap: " + String.join(", ", parts);
        if (!outlets.isEmpty()) {
            extra.addProperty("autoSacrifices", true);
            text += ", and sacrifice (or exile) something for " + String.join(" and ", outlets) + " without asking which: pay by hand to choose";
        }
        extra.addProperty("autoPayText", text);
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
