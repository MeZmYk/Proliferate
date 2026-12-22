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
        if (plan == null || !planGone(input)) return plan;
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

    /**
     * 0.3.3 (R-1: Living Twister {R}{R}{G}, Taiga tapped by hand for {G}): can Forge's Auto pay what is still owed? Its button stays
     * on from the plan made before that tap. Pressed, it could sacrifice your creature to Phyrexian Altar for one {R}, find nothing
     * for the other and stop. Planned again here as a test, the way Auto pays (see previewPlan). Not sure: no.
     */
    static boolean stillPays(InputPayMana input) {
        try {
            if (!(field(input, "manaCost") instanceof forge.game.mana.ManaCostBeingPaid cost) || !(field(input, "saPaidFor") instanceof forge.game.spellability.SpellAbility spell)
                    || !(field(input, "player") instanceof forge.game.player.Player p)) return false;
            boolean effect = field(input, "effect") instanceof Boolean e && e;
            forge.game.mana.ManaCostBeingPaid copy = new forge.game.mana.ManaCostBeingPaid(cost);
            boolean[] pays = { false };
            p.runWithController(() -> pays[0] = forge.ai.ComputerUtilMana.getManaSourcesToPayCost(copy, spell, p, effect) != null,
                    new forge.ai.PlayerControllerAi(p.getGame(), p, p.getOriginalLobbyPlayer()));
            return pays[0];
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** 0.3.3: Forge's plan names a card that is tapped or gone: made before something else was paid (a source's own cost, cancelled halfway). */
    static boolean planGone(InputPayMana input) {
        List<Card> plan = forgePlan(input);
        return plan != null && field(input, "player") instanceof forge.game.player.Player p && plan.stream().anyMatch(c -> c.isTapped()
                || !p.getCardsIn(List.of(forge.game.zone.ZoneType.Battlefield, forge.game.zone.ZoneType.Hand, forge.game.zone.ZoneType.Command)).contains(c));
    }

    /** Adds "plannedTaps" and "autoPayText" for these sources (nothing if the list is empty). */
    static void describe(List<Card> plan, PlayerView me, JsonObject extra) { describe(plan, me, extra, null); }

    /** owed: the cost still owed (decides whether a card like Phyrexian Tower would use its plain ability; null: assume so). */
    static void describe(List<Card> plan, PlayerView me, JsonObject extra, InputPayMana pay) {
        if (plan == null || plan.isEmpty()) return;
        forge.game.mana.ManaCostBeingPaid owed = pay != null && field(pay, "manaCost") instanceof forge.game.mana.ManaCostBeingPaid m ? m : null;
        forge.game.mana.ManaPool pool = pay != null && field(pay, "player") instanceof forge.game.player.Player pl ? pl.getManaPool() : null;
        JsonArray taps = new JsonArray();
        Map<String, Integer> names = new LinkedHashMap<>(), hand = new LinkedHashMap<>();
        for (Card c : plan) {
            JsonObject j = new JsonObject();
            j.addProperty("id", c.getId());
            j.addProperty("name", c.getName());
            taps.add(j);
            (c.isInZone(forge.game.zone.ZoneType.Hand) ? hand : names).merge(c.getName(), 1, Integer::sum);
        }
        extra.add("plannedTaps", taps);
        List<String> parts = new ArrayList<>();
        for (Map.Entry<String, Integer> e : names.entrySet()) parts.add(e.getValue() > 1 ? e.getKey() + " ×" + e.getValue() : e.getKey());
        // 0.3.3 (payment audit #10: Phyrexian Altar + 3 Grizzly Bears read "Auto-pay will tap: Phyrexian Altar" and Auto then
        // sacrificed creatures without asking which): a source that sacrifices or exiles another permanent is named as such, and
        // such a plan is never accepted for the player ("autoSacrifices": the table doesn't press Auto by itself)
        // 0.3.3 (channel review: Phyrexian Tower also has a plain "{T}: Add {C}", so paying {1} with it said "and sacrifice
        // something" and Auto stopped being pressed): a card counts only when it has no plain mana ability, or its plain
        // one can't pay anything still owed (Tower needed for {B})
        List<String> outlets = new ArrayList<>();
        java.util.Set<String> gives = new java.util.LinkedHashSet<>();   // what those abilities take ("discard a card")
        // the plan's cards can't make the amount owed with their plain abilities: its outlets use the sacrificing one
        // (Phyrexian Tower alone paying {2}: its {B}{B})
        boolean shortPlain = false;
        try {
            if (owed != null) {
                int plainTotal = 0;
                for (Card c : plan) plainTotal += plainAmount(c);
                shortPlain = plainTotal < owed.getConvertedManaCost();
            }
        } catch (RuntimeException e) { /* only a hint */ }
        for (Card c : plan) {
            try {
                java.util.Set<String> takes = new java.util.LinkedHashSet<>();
                for (forge.game.spellability.SpellAbility ma : c.getManaAbilities()) if (sacrificesOther(ma)) takes.add(takes(ma.getPayCosts()));
                if (!takes.isEmpty() && (shortPlain || outletUsed(c, owed, pool)) && !outlets.contains(c.getName())) { outlets.add(c.getName()); gives.addAll(takes); }
            } catch (RuntimeException e) { /* only a hint */ }
        }
        String text = parts.isEmpty() ? "Auto-pay will " : "Auto-pay will tap: " + String.join(", ", parts);
        // 0.3.3: Elvish or Simian Spirit Guide is exiled from your hand for its mana: said, and the table doesn't press Auto by itself
        if (!hand.isEmpty()) {
            List<String> gone = new ArrayList<>();
            for (Map.Entry<String, Integer> e : hand.entrySet()) gone.add(e.getValue() > 1 ? e.getKey() + " ×" + e.getValue() : e.getKey());
            extra.addProperty("autoSacrifices", true);
            text += (parts.isEmpty() ? "" : ", and ") + "exile " + String.join(" and ", gone) + " from your hand";
        }
        if (!outlets.isEmpty()) {
            extra.addProperty("autoSacrifices", true);
            text += ", and " + String.join(" and ", gives) + " for " + String.join(" and ", outlets) + " without asking which: pay by hand to choose";
        }
        extra.addProperty("autoPayText", text);
    }

    /** This mana ability takes something else of yours (Phyrexian Altar, Skirge Familiar), not only its own card (a Treasure): see takes. */
    static boolean sacrificesOther(forge.game.spellability.SpellAbility ma) {
        return ma.getPayCosts() != null && takes(ma.getPayCosts()) != null;
    }

    /**
     * What this cost takes from you beside its own card, in words, or null. Not: tapping another permanent (it untaps), energy, a
     * milled card (nobody knows it), and life (autoPaysLife says that).
     */
    static String takes(forge.game.cost.Cost cost) {
        for (forge.game.cost.CostPart part : cost.getCostParts()) {
            if (part.payCostFromSource()) continue;
            if (part instanceof forge.game.cost.CostSacrifice) return "sacrifice another permanent";
            if (part instanceof forge.game.cost.CostExile ex) return ex.getFrom().isEmpty() || ex.getFrom().contains(forge.game.zone.ZoneType.Battlefield) ? "exile another permanent"
                    : "exile a card from your " + ex.getFrom().get(0).name().toLowerCase(java.util.Locale.ROOT);
            // 0.3.3 (PC-15: Skirge Familiar, "Discard a card: Add {B}": Auto picked the card from your hand)
            if (part instanceof forge.game.cost.CostDiscard) return "Hand".equals(part.getType()) ? "discard your hand" : "discard a card";
            if (part instanceof forge.game.cost.CostCollectEvidence) return "exile cards from your graveyard";   // Cryptex
            if (part instanceof forge.game.cost.CostReturn) return "return another card to your hand";
            if (part instanceof forge.game.cost.CostRemoveCounter || part instanceof forge.game.cost.CostRemoveAnyCounter) return "remove counters from another permanent";   // Jetfire
        }
        return null;
    }

    /** The most mana one plain (not sacrificing) mana ability of this card makes (Sol Ring 2, Forest 1; 0: none). */
    static int plainAmount(Card c) {
        int best = 0;
        for (forge.game.spellability.SpellAbility ma : c.getManaAbilities()) {
            if (sacrificesOther(ma)) continue;
            int n = 1;
            try {
                String prod = ma.getManaPart() == null ? "" : String.valueOf(ma.getManaPart().getOrigProduced());
                if (!prod.contains("Any") && !prod.contains("Combo")) n = Math.max(1, prod.trim().split("\\s+").length);
                n *= Integer.parseInt(ma.getParamOrDefault("Amount", "1"));
            } catch (RuntimeException e) { n = 1; }
            best = Math.max(best, n);
        }
        return best;
    }

    /** Would paying with this card use a mana ability that sacrifices or exiles another permanent? */
    static boolean outletUsed(Card c, forge.game.mana.ManaCostBeingPaid owed, forge.game.mana.ManaPool pool) {
        boolean outlet = false;
        List<forge.game.spellability.SpellAbility> plain = new ArrayList<>();
        for (forge.game.spellability.SpellAbility ma : c.getManaAbilities()) {
            if (sacrificesOther(ma)) outlet = true;
            else plain.add(ma);
        }
        if (!outlet) return false;
        if (plain.isEmpty()) return true;
        if (owed == null || pool == null) return false;
        for (forge.game.spellability.SpellAbility ma : plain) {
            String prod = ma.getManaPart() == null ? "" : String.valueOf(ma.getManaPart().getOrigProduced());
            for (String t : prod.split("\\s+")) {
                byte atom = t.equals("C") ? (byte) forge.card.mana.ManaAtom.COLORLESS
                        : t.equals("Any") ? (byte) forge.card.MagicColor.ALL_COLORS
                        : "WUBRG".contains(t) && t.length() == 1 ? forge.card.MagicColor.fromName(t) : 0;
                if (atom != 0 && owed.isAnyPartPayableWith(atom, pool)) return false;   // its plain ability pays something owed
            }
        }
        return true;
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
