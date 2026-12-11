// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

import forge.card.mana.ManaCostShard;
import forge.game.card.Card;
import forge.game.cost.CostPart;
import forge.game.cost.CostPayLife;
import forge.game.cost.CostTap;
import forge.game.mana.ManaCostBeingPaid;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.gamemodes.match.input.InputPayMana;

/**
 * Round 10: a smarter auto-pay for the human seat (Forge issues #7621, #7658, #9848, #12953, #12899: "auto-pay taps the
 * wrong lands"). Forge's planner (ComputerUtilMana, the "Auto" button) is good; this layer only steps in for plain costs
 * and plain sources, where its choice can be checked and executed exactly, and only when its plan is no larger than
 * Forge's:
 *   - costs made of generic mana and single coloured pips ({2}{G}{G}); anything else (hybrid, Phyrexian, X, {C}, snow,
 *     floating mana in the pool, spells that track the mana spent) is left to Forge;
 *   - sources: your untapped permanents whose mana abilities cost only {T} (and maybe life) and make exactly one mana of
 *     ONE colour each (basics, duals, pain lands...). Sources that make any colour (Command Tower, City of Brass, Birds)
 *     are never spent by this plan: flexible sources stay untapped;
 * and it prefers, in this order: lands that make only the needed colour; keeping colours the cards in your hand need
 * (scarce colours are protected); no life payment (pain lands last); no creatures (mana dorks last, attackers even later).
 * If no such plan pays the whole cost, Forge's plan stands. The preview ("plannedTaps") shows whichever plan Auto will use,
 * and Auto then activates exactly those abilities, coloured pips first; if anything is left unpaid (a source Forge did not
 * accept) the payment simply asks again with Forge's preview for the rest.
 * -Dmtgar.smartPay=false switches it off (Forge's plan always).
 */
final class SmartPay {
    private SmartPay() {}

    static final boolean ENABLED = !"false".equalsIgnoreCase(System.getProperty("mtgar.smartPay", "true"));

    /** One activation: this ability of this card, for this colour ('generic' when it pays generic mana). */
    record Pick(Card card, SpellAbility ability, String color, boolean generic) {}

    private static final String[] COLORS = { "W", "U", "B", "R", "G" };

    /** A plan for the rest of this payment, or null when SmartPay does not apply (Forge's plan is used). */
    static List<Pick> plan(InputPayMana input) {
        if (!ENABLED) return null;
        try {
            Object mc = AutoPay.field(input, "manaCost"), sp = AutoPay.field(input, "saPaidFor"), pl = AutoPay.field(input, "player");
            if (!(mc instanceof ManaCostBeingPaid cost) || !(sp instanceof SpellAbility sa) || !(pl instanceof Player player)) return null;
            if (cost.isPaid() || !player.getManaPool().isEmpty() || sa.tracksManaSpent()) return null;
            Map<String, Integer> pips = new HashMap<>();
            int generic = 0;
            for (ManaCostShard s : cost.getUnpaidShards()) {
                if (s == ManaCostShard.GENERIC) { generic++; continue; }
                String c = switch (s) { case WHITE -> "W"; case BLUE -> "U"; case BLACK -> "B"; case RED -> "R"; case GREEN -> "G"; default -> null; };
                if (c == null) return null;   // hybrid, Phyrexian, X, {C}, snow...: Forge's planner knows these
                pips.merge(c, 1, Integer::sum);
            }
            if (generic == 0 && pips.isEmpty()) return null;
            return plan(player, sa, pips, generic);
        } catch (RuntimeException e) {
            return null;   // only an improvement: never let it break a payment
        }
    }

    /** A plain source and its usable single-colour abilities, by colour. */
    private static final class Source {
        final Card card;
        final Map<String, SpellAbility> byColor = new HashMap<>();
        boolean pain, creature, flexibleOnly;
        double cost;
        Source(Card card) { this.card = card; }
    }

    static List<Pick> plan(Player player, SpellAbility sa, Map<String, Integer> pips, int generic) {
        List<Source> sources = new ArrayList<>();
        Map<String, Integer> supply = new HashMap<>();   // untapped sources (plain or flexible) per colour
        for (Card c : player.getCardsIn(ZoneType.Battlefield)) {
            if (c.isTapped() || c.getManaAbilities().isEmpty()) continue;
            Source s = new Source(c);
            Set<String> any = new HashSet<>();
            for (SpellAbility ma : c.getManaAbilities()) {
                ma.setActivatingPlayer(player);
                if (!usable(ma)) continue;
                List<String> made = new ArrayList<>();
                for (String col : COLORS) if (canProduce(ma, col)) made.add(col);
                any.addAll(made);
                if (made.isEmpty() && canProduce(ma, "C")) made.add("C");   // {C}: pays generic only (a pain land's free ability)
                if (made.size() != 1 || !plain(ma)) continue;   // any-colour / combo abilities: never spent by this plan
                boolean life = false;
                for (CostPart p : ma.getPayCosts().getCostParts()) if (p instanceof CostPayLife) life = true;
                SpellAbility prev = s.byColor.get(made.get(0));
                if (prev == null || (painOf(prev) && !life)) s.byColor.put(made.get(0), ma);   // the painless one for a colour
                if (life) s.pain = true;
            }
            for (String col : any) supply.merge(col, 1, Integer::sum);
            if (s.byColor.isEmpty()) continue;
            s.creature = c.isCreature();
            // pain only matters if every way to make what we need costs life; recomputed below per colour
            sources.add(s);
        }
        // what the rest of your hand needs (the spell being paid for doesn't count)
        Map<String, Integer> need = new HashMap<>();
        for (Card h : player.getCardsIn(ZoneType.Hand)) {
            if (sa.getHostCard() != null && h.getId() == sa.getHostCard().getId()) continue;
            if (h.getManaCost() == null) continue;
            String mc = h.getManaCost().getSimpleString();   // "{2}{G}{G}"
            for (String col : COLORS) {
                int n = 0;
                for (int i = mc.indexOf("{" + col + "}"); i >= 0; i = mc.indexOf("{" + col + "}", i + 1)) n++;
                if (n > 0) need.merge(col, Math.min(3, n), Integer::sum);
            }
        }
        boolean myTurnBeforeCombat = player.getGame().getPhaseHandler().isPlayerTurn(player)
                && player.getGame().getPhaseHandler().getPhase() != null
                && player.getGame().getPhaseHandler().getPhase().isBefore(forge.game.phase.PhaseType.COMBAT_DECLARE_ATTACKERS);
        for (Source s : sources) {
            double cost = 0;
            if (s.creature) cost += 40 + (myTurnBeforeCombat && !s.card.isSick() ? 15 : 0);
            Set<String> colors = new HashSet<>();
            for (SpellAbility ma : s.card.getManaAbilities()) for (String col : COLORS) if (usable(ma) && canProduce(ma, col)) colors.add(col);
            cost += 6 * Math.max(0, colors.size() - 1);                    // flexible sources later
            for (String col : colors) {
                int n = need.getOrDefault(col, 0);
                if (n > 0) cost += 8.0 * n / Math.max(1, supply.getOrDefault(col, 1));   // keep scarce colours your hand needs
            }
            s.cost = cost;
        }
        Comparator<Source> cheap = Comparator.<Source>comparingDouble(x -> x.cost).thenComparingInt(x -> x.card.getId());
        List<Pick> picks = new ArrayList<>();
        Set<Source> used = new HashSet<>();
        // coloured pips first, scarcest colour first
        List<String> order = new ArrayList<>(pips.keySet());
        order.sort(Comparator.comparingInt(col -> (int) sources.stream().filter(s -> s.byColor.containsKey(col)).count()));
        for (String col : order) {
            for (int i = 0; i < pips.get(col); i++) {
                Source best = null;
                double bestCost = Double.MAX_VALUE;
                for (Source s : sources) {
                    if (used.contains(s) || !s.byColor.containsKey(col)) continue;
                    double c = s.cost + (painOf(s.byColor.get(col)) ? 25 : 0);
                    if (c < bestCost || (c == bestCost && best != null && s.card.getId() < best.card.getId())) { best = s; bestCost = c; }
                }
                if (best == null) return null;   // this colour needs a flexible or special source: Forge decides
                used.add(best);
                picks.add(new Pick(best.card, best.byColor.get(col), col, false));
            }
        }
        // then generic, cheapest first (any colour the source makes; painless ability preferred)
        List<Source> rest = new ArrayList<>(sources);
        rest.removeAll(used);
        rest.sort(Comparator.<Source>comparingDouble(s -> s.cost + (s.byColor.values().stream().allMatch(SmartPay::painOf) ? 25 : 0))
                .thenComparingInt(s -> s.card.getId()));
        for (int i = 0; i < generic; i++) {
            if (i >= rest.size()) return null;
            Source s = rest.get(i);
            SpellAbility ma = s.byColor.values().stream().filter(m -> !painOf(m)).findFirst().orElse(s.byColor.values().iterator().next());
            String col = s.byColor.entrySet().stream().filter(e -> e.getValue() == ma).map(Map.Entry::getKey).findFirst().orElse("?");
            picks.add(new Pick(s.card, ma, col, true));
        }
        return picks;
    }

    private static boolean usable(SpellAbility ma) {
        try {
            return ma.isManaAbility() && ma.canPlay() && ma.getManaPart() != null;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static boolean canProduce(SpellAbility ma, String col) {
        try {
            return ma.getManaPart().canProduce(col, ma);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** {T} (and maybe life) only, one mana, undoable, nothing else attached: Forge can activate it with no question. */
    private static boolean plain(SpellAbility ma) {
        if (!ma.isUndoable() || ma.getSubAbility() != null) return false;
        String r = ma.getManaPart().getManaRestrictions();
        if (r != null && !r.isEmpty()) return false;
        if (ma.amountOfManaGenerated(true) != 1) return false;
        boolean tap = false;
        for (CostPart p : ma.getPayCosts().getCostParts()) {
            if (p instanceof CostTap) tap = true;
            else if (!(p instanceof CostPayLife)) return false;
        }
        return tap;
    }

    private static boolean painOf(SpellAbility ma) {
        for (CostPart p : ma.getPayCosts().getCostParts()) if (p instanceof CostPayLife) return true;
        return false;
    }

    /** The cards of a plan (for the preview). */
    static List<Card> cards(List<Pick> plan) {
        List<Card> out = new ArrayList<>();
        for (Pick p : plan) out.add(p.card());
        return out;
    }

    /** True when this plan really differs from Forge's and is no larger: then it is the one Auto uses. */
    static boolean better(List<Pick> mine, List<Card> forge) {
        if (mine == null || forge == null || mine.isEmpty()) return false;
        if (mine.size() > forge.size()) return false;
        if ("always".equals(System.getProperty("mtgar.smartPay"))) return true;   // tests: run SmartPay's own activations
        Set<Integer> a = new HashSet<>(), b = new HashSet<>();
        for (Pick p : mine) a.add(p.card().getId());
        for (Card c : forge) b.add(c.getId());
        return !a.equals(b);
    }

    /**
     * Game thread (the payment prompt's click handler): activate the planned abilities, coloured pips first. still = is
     * the payment prompt still open; flush = let Forge's UI thread catch up between two activations.
     */
    static void execute(InputPayMana input, List<Pick> plan, BooleanSupplier still, Runnable flush) {
        for (Pick p : plan) {
            if (!still.getAsBoolean()) return;
            try {
                p.ability().setActivatingPlayer(p.card().getController());
                input.selectAbility(p.ability());
            } catch (RuntimeException e) {
                System.err.println("[smartPay] " + p.card().getName() + ": " + e);
                return;   // the prompt asks again with Forge's preview for the rest
            }
            flush.run();
        }
    }

    /** Short text for logs and tests: "Forest(G) Plains(W) Island(generic)". */
    static String describe(List<Pick> plan) {
        StringBuilder sb = new StringBuilder();
        for (Pick p : plan) sb.append(p.card().getName()).append('(').append(p.generic() ? "generic" : p.color()).append(") ");
        return sb.toString().trim();
    }
}
