// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import forge.card.mana.ManaAtom;
import forge.card.mana.ManaCost;
import forge.card.mana.ManaCostShard;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.cost.CostPart;
import forge.game.cost.CostPayLife;
import forge.game.cost.CostTap;
import forge.game.keyword.Keyword;
import forge.game.mana.ManaCostBeingPaid;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.gamemodes.match.input.InputPayMana;

/**
 * Round 10: a smarter auto-pay for the human seat (Forge issues #7621, #7658, #9848, #12953, #12899: "auto-pay taps the
 * wrong lands"). Forge's planner (ComputerUtilMana, the "Auto" button) is good; this layer only steps in for plain costs
 * and plain sources, where its choice can be checked and executed exactly, and only when its plan is no larger than
 * Forge's (or keeps open a card Forge's plan would not):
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
 *
 * R26 mana (play-tester: "in U/B, auto-pay paid the {2} with my Islands and I couldn't Counterspell"). The hand weighting
 * above was only a soft score: every pip of every card in hand counted the same, so two black sorceries outweighed the
 * Counterspell and the {2} went to the Islands. Now the plan is built around HOLDS: cards in hand to keep castable after
 * this payment, worked out with an exact check (a matching of mana units to untapped sources), not a score:
 *   - cards you pinned ("Keep mana open for this", SmartStops.holdUp) first, then, without asking, your instant-speed
 *     cards (instants and flash), cheapest first; each is kept if the cost and every hold kept so far still fit together;
 *   - every tap of the plan must leave the rest of the cost AND the kept holds payable (so a plan is always found when
 *     one exists); among those taps the old preferences above still choose;
 *   - flexible sources (Command Tower, City of Brass, Treasures) are never spent by this plan but do count as mana kept
 *     open for a hold.
 * report() then says what the plan Auto will use keeps open ("keepOpen", "Keeps open: Island ×2 for Counterspell", only
 * when it matters: a pinned card, or a card Forge's own plan would have tapped out) and, for a pinned card that no plan
 * keeps castable, "holdWarning": "This leaves you unable to cast Counterspell". Nothing is asked: the table only shows it.
 * -Dmtgar.smartPay=false switches it off (Forge's plan always); the table's "Auto-pay plan: Forge's plan" does the same per
 * seat ("payMode":"forge" in smartStops).
 */
final class SmartPay {
    private SmartPay() {}

    static final boolean ENABLED = !"false".equalsIgnoreCase(System.getProperty("mtgar.smartPay", "true"));

    /** One activation: this ability of this card, for this colour ('generic' when it pays generic mana). */
    record Pick(Card card, SpellAbility ability, String color, boolean generic) {}

    /** R26 mana: a card to keep castable after this payment; its cost as mana units (each: the colours that can pay it). */
    record Hold(Card card, List<Set<String>> units, boolean pinned) {}

    private static final String[] COLORS = { "W", "U", "B", "R", "G" };
    private static final String[] TYPES = { "W", "U", "B", "R", "G", "C" };   // ManaAtom.MANATYPES order
    private static final Set<String> ANY = Set.of("W", "U", "B", "R", "G", "C");

    /** An untapped mana source: its plain single-colour abilities (what this plan may tap it for) and all it can make. */
    static final class Source {
        final Card card;
        final Map<String, SpellAbility> byColor = new HashMap<>();
        final Set<String> makes = new HashSet<>();   // every colour (and C) it makes with no mana paid: mana kept open
        final Set<String> hurts = new HashSet<>();   // colours of makes it only makes by hurting you (pain lands, Talismans)
        boolean creature;
        double cost;
        Source(Card card) { this.card = card; }
    }

    /** One mana to find a source for: of the cost being paid (spend: a plain ability of the source) or of a hold. */
    private record Unit(Set<String> colors, boolean spend) {}

    /** R26 mana: one payment prompt as SmartPay sees it (made on the game thread by prepare()). */
    static final class Payment {
        Player player;
        SpellAbility sa;
        final Map<String, Integer> pips = new HashMap<>();
        int generic;
        boolean plannable;                              // a plain cost SmartPay pays itself
        final List<Source> sources = new ArrayList<>();
        final List<Hold> holds = new ArrayList<>();     // pinned cards first, then instant-speed cards, cheapest first
        List<Hold> kept = List.of();                    // the holds SmartPay's plan keeps castable
        List<Pick> plan;                                // SmartPay's plan, or null (Forge's plan is used)
    }

    /** A plan for the rest of this payment, or null when SmartPay does not apply (Forge's plan is used). */
    static List<Pick> plan(InputPayMana input) {
        Payment p = prepare(input, Set.of(), true);
        return p == null ? null : p.plan;
    }

    /**
     * R26 mana: everything about this payment: SmartPay's plan (when smart and the cost is plain) and the cards to keep
     * castable (pinned = hand card ids the player pinned; smart = also the instant-speed cards, and SmartPay may plan).
     * Null when the prompt can't be read. Never throws: only an improvement.
     */
    static Payment prepare(InputPayMana input, Set<Integer> pinned, boolean smart) {
        try {
            Object mc = AutoPay.field(input, "manaCost"), sp = AutoPay.field(input, "saPaidFor"), pl = AutoPay.field(input, "player");
            if (!(mc instanceof ManaCostBeingPaid cost) || !(sp instanceof SpellAbility sa) || !(pl instanceof Player player)) return null;
            Payment p = new Payment();
            p.player = player;
            p.sa = sa;
            boolean plain = !cost.isPaid() && player.getManaPool().isEmpty() && !sa.tracksManaSpent();
            for (ManaCostShard s : cost.getUnpaidShards()) {
                if (s == ManaCostShard.GENERIC) { p.generic++; continue; }
                String c = switch (s) { case WHITE -> "W"; case BLUE -> "U"; case BLACK -> "B"; case RED -> "R"; case GREEN -> "G"; default -> null; };
                if (c == null) { plain = false; continue; }   // hybrid, Phyrexian, X, {C}, snow...: Forge's planner knows these
                p.pips.merge(c, 1, Integer::sum);
            }
            if (p.generic == 0 && p.pips.isEmpty()) plain = false;
            p.plannable = plain && ENABLED && smart;
            sources(p);
            holds(p, pinned == null ? Set.of() : pinned, smart && ENABLED);
            if (p.plannable) p.plan = plan(p);
            return p;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Tests and older callers: a plan for a plain cost with no pinned cards (instant-speed cards in hand are kept). */
    static List<Pick> plan(Player player, SpellAbility sa, Map<String, Integer> pips, int generic) {
        Payment p = new Payment();
        p.player = player;
        p.sa = sa;
        p.pips.putAll(pips);
        p.generic = generic;
        p.plannable = true;
        sources(p);
        holds(p, Set.of(), true);
        return plan(p);
    }

    private static void sources(Payment p) {
        Player player = p.player;
        for (Card c : player.getCardsIn(ZoneType.Battlefield)) {
            if (c.isTapped() || c.getManaAbilities().isEmpty()) continue;
            Source s = new Source(c);
            Set<String> painless = new HashSet<>();
            for (SpellAbility ma : c.getManaAbilities()) {
                ma.setActivatingPlayer(player);
                if (!usable(ma)) continue;
                List<String> made = new ArrayList<>();
                for (String col : COLORS) if (canProduce(ma, col)) made.add(col);
                boolean free = !ma.getPayCosts().hasManaCost();   // a Signet's {1},{T} gives no mana you didn't have
                if (free) {
                    s.makes.addAll(made);
                    if (canProduce(ma, "C")) s.makes.add("C");
                    // 0.2.1 QA (M8): a Talisman's / pain land's {U}/{B} deals damage through a sub-ability, not a life cost
                    (painOf(ma) || hurtsYou(ma) ? s.hurts : painless).addAll(made);
                }
                if (made.isEmpty() && canProduce(ma, "C")) made.add("C");   // {C}: pays generic only (a pain land's free ability)
                if (made.size() != 1 || !plain(ma)) continue;   // any-colour / combo abilities: never spent by this plan
                boolean life = painOf(ma);
                SpellAbility prev = s.byColor.get(made.get(0));
                if (prev == null || (painOf(prev) && !life)) s.byColor.put(made.get(0), ma);   // the painless one for a colour
            }
            s.hurts.removeAll(painless);
            if (s.byColor.isEmpty() && s.makes.isEmpty()) continue;
            s.creature = c.isCreature();
            p.sources.add(s);
        }
        Map<String, Integer> supply = new HashMap<>();   // untapped sources (plain or flexible) per colour
        for (Source s : p.sources) for (String col : s.makes) if (!"C".equals(col)) supply.merge(col, 1, Integer::sum);
        // what the rest of your hand needs (the spell being paid for doesn't count); R26: instant-speed cards count double
        Map<String, Integer> need = new HashMap<>();
        for (Card h : player.getCardsIn(ZoneType.Hand)) {
            if (isHost(p, h) || h.getManaCost() == null) continue;
            int w = instantSpeed(h) ? 2 : 1;
            ManaCost mc = h.getManaCost();
            for (String col : COLORS) {
                int n = 0;
                for (ManaCostShard s : mc) if (s.isMonoColor() && !s.isOr2Generic() && !s.isPhyrexian() && s.isColor((byte) atom(col))) n++;
                if (n > 0) need.merge(col, w * Math.min(3, n), Integer::sum);
            }
        }
        boolean myTurnBeforeCombat = player.getGame().getPhaseHandler().isPlayerTurn(player)
                && player.getGame().getPhaseHandler().getPhase() != null
                && player.getGame().getPhaseHandler().getPhase().isBefore(forge.game.phase.PhaseType.COMBAT_DECLARE_ATTACKERS);
        for (Source s : p.sources) {
            double cost = 0;
            if (s.creature) cost += 40 + (myTurnBeforeCombat && !s.card.isSick() ? 15 : 0);
            Set<String> colors = new HashSet<>(s.makes);
            colors.remove("C");
            Set<String> easy = new HashSet<>(colors);
            easy.removeAll(s.hurts);   // 0.2.1 QA: colours that cost life are worth less kept open: its painless {C} pays first
            cost += 6 * Math.max(0, easy.size() - 1);                      // flexible sources later
            for (String col : colors) {
                int n = need.getOrDefault(col, 0);
                if (n > 0) cost += (s.hurts.contains(col) ? 4.0 : 8.0) * n / Math.max(1, supply.getOrDefault(col, 1));   // keep scarce colours your hand needs
            }
            s.cost = cost;
        }
    }

    /** R26 mana: the cards to keep castable: pinned ones, then (smart) instants and flash cards, cheapest first. */
    private static void holds(Payment p, Set<Integer> pinned, boolean smart) {
        List<Hold> pins = new ArrayList<>(), fast = new ArrayList<>();
        for (Card h : p.player.getCardsIn(ZoneType.Hand)) {
            if (isHost(p, h) || h.isLand()) continue;
            boolean pin = pinned.contains(h.getId());
            if (!pin && !(smart && instantSpeed(h))) continue;
            List<Set<String>> units = units(h.getManaCost());
            if (units == null || units.isEmpty()) continue;
            Hold hold = new Hold(h, units, pin);
            if (match(List.of(), List.of(hold), p.sources, Set.of()) == null) continue;   // not castable now anyway
            (pin ? pins : fast).add(hold);
        }
        fast.sort(Comparator.<Hold>comparingInt(h -> h.units().size()).thenComparingInt(h -> h.card().getId()));
        p.holds.addAll(pins);
        p.holds.addAll(fast);
    }

    /** A card's cost as mana units; null when it can't be read. X is 0, Phyrexian pips are life, snow is generic. */
    static List<Set<String>> units(ManaCost mc) {
        if (mc == null || mc.isNoCost()) return null;
        List<Set<String>> out = new ArrayList<>();
        for (ManaCostShard s : mc) {
            if (s.isOfKind(ManaAtom.IS_X) || s.isPhyrexian()) continue;
            if (s.isSnow() || s.isOr2Generic()) { out.add(ANY); continue; }
            Set<String> ok = new HashSet<>();
            for (int i = 0; i < TYPES.length; i++) if (s.canBePaidWithManaOfColor(ManaAtom.MANATYPES[i])) ok.add(TYPES[i]);
            out.add(ok.isEmpty() ? ANY : ok);
        }
        for (int i = 0; i < mc.getGenericCost(); i++) out.add(ANY);
        return out;
    }

    static boolean instantSpeed(Card c) {
        try {
            return c.isInstant() || c.hasKeyword(Keyword.FLASH);
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static boolean isHost(Payment p, Card h) {
        return p.sa.getHostCard() != null && h.getId() == p.sa.getHostCard().getId();
    }

    private static int atom(String col) {
        return switch (col) { case "W" -> ManaAtom.WHITE; case "U" -> ManaAtom.BLUE; case "B" -> ManaAtom.BLACK; case "R" -> ManaAtom.RED; case "G" -> ManaAtom.GREEN; default -> ManaAtom.COLORLESS; };
    }

    private static List<Pick> plan(Payment p) {
        List<Source> sources = p.sources;
        // the cost as units: coloured pips first, scarcest colour first; then generic
        List<String> order = new ArrayList<>(p.pips.keySet());
        order.sort(Comparator.<String>comparingInt(col -> (int) sources.stream().filter(s -> s.byColor.containsKey(col)).count())
                .thenComparing(col -> col));
        List<Unit> cost = new ArrayList<>();
        for (String col : order) for (int i = 0; i < p.pips.get(col); i++) cost.add(new Unit(Set.of(col), true));
        for (int i = 0; i < p.generic; i++) cost.add(new Unit(ANY, true));
        // R26: the holds that fit together with the whole cost (pinned first, then instant-speed cards)
        List<Hold> kept = new ArrayList<>();
        for (Hold h : p.holds) {
            List<Hold> t = new ArrayList<>(kept);
            t.add(h);
            if (match(cost, t, sources, Set.of()) != null) kept = t;
        }
        p.kept = List.copyOf(kept);
        if (match(cost, kept, sources, Set.of()) == null) return null;   // not even the cost alone: Forge decides
        List<Pick> picks = new ArrayList<>();
        Set<Source> used = new HashSet<>();
        List<Unit> rest = new ArrayList<>(cost);
        while (!rest.isEmpty()) {
            Unit u = rest.remove(0);
            boolean generic = u.colors().size() > 1;
            String col = generic ? null : u.colors().iterator().next();
            List<Source> cands = new ArrayList<>();
            for (Source s : sources) if (!used.contains(s) && (generic ? !s.byColor.isEmpty() : s.byColor.containsKey(col))) cands.add(s);
            cands.sort(Comparator.<Source>comparingDouble(s -> s.cost + (generic
                    ? (s.byColor.values().stream().allMatch(SmartPay::painOf) ? 25 : 0)
                    : (painOf(s.byColor.get(col)) ? 25 : 0))).thenComparingInt(s -> s.card.getId()));
            Source best = null;
            for (Source s : cands) {   // the cheapest tap that still leaves the rest of the cost and the holds payable
                used.add(s);
                if (match(rest, kept, sources, used) != null) { best = s; break; }
                used.remove(s);
            }
            if (best == null) return null;
            if (generic) {
                Source s = best;
                SpellAbility ma = s.byColor.values().stream().filter(m -> !painOf(m)).findFirst().orElse(s.byColor.values().iterator().next());
                String made = s.byColor.entrySet().stream().filter(e -> e.getValue() == ma).map(Map.Entry::getKey).findFirst().orElse("?");
                picks.add(new Pick(s.card, ma, made, true));
            } else {
                picks.add(new Pick(best.card, best.byColor.get(col), col, false));
            }
        }
        return picks;
    }

    /**
     * Can these units of the cost (plain abilities only) and these holds (anything the sources make) all be paid by
     * different sources not in used? The source chosen for each unit (index into sources), or null. Bipartite matching
     * (augmenting paths): a few lands and a few pips, so it is cheap.
     */
    private static int[] match(List<Unit> cost, List<Hold> holds, List<Source> sources, Set<Source> used) {
        List<Unit> units = new ArrayList<>(cost);
        for (Hold h : holds) for (Set<String> u : h.units()) units.add(new Unit(u, false));
        int[] srcOf = new int[units.size()];
        int[] unitOf = new int[sources.size()];
        java.util.Arrays.fill(unitOf, -1);
        if (units.size() > sources.size() - used.size()) return null;
        for (int i = 0; i < units.size(); i++) {
            if (!augment(i, units, sources, used, srcOf, unitOf, new boolean[sources.size()])) return null;
        }
        return srcOf;
    }

    private static boolean augment(int i, List<Unit> units, List<Source> sources, Set<Source> used, int[] srcOf, int[] unitOf, boolean[] seen) {
        Unit u = units.get(i);
        for (int j = 0; j < sources.size(); j++) {
            Source s = sources.get(j);
            if (seen[j] || used.contains(s) || !serves(u, s)) continue;
            seen[j] = true;
            if (unitOf[j] < 0 || augment(unitOf[j], units, sources, used, srcOf, unitOf, seen)) {
                unitOf[j] = i;
                srcOf[i] = j;
                return true;
            }
        }
        return false;
    }

    private static boolean serves(Unit u, Source s) {
        for (String c : u.colors()) if (u.spend() ? s.byColor.containsKey(c) : s.makes.contains(c)) return true;
        return false;
    }

    /**
     * R26 mana: true when SmartPay's plan keeps open a card that Forge's plan would tap out: then it is the plan Auto uses
     * even when it taps more sources than Forge's (a Sol Ring Forge would tap instead of two lands, say).
     */
    static boolean savesHold(Payment p, List<Card> forge) {
        if (p == null || p.plan == null || p.plan.isEmpty() || forge == null || p.kept.isEmpty()) return false;
        List<Source> after = without(p.sources, ids(forge));
        for (Hold h : p.kept) if (match(List.of(), List.of(h), after, Set.of()) == null) return true;
        return false;
    }

    /**
     * R26 mana: what the plan Auto will use (used) keeps open, added to the payment: "keepOpen" (cards and the sources
     * left for them), "keepOpenText" (also appended to "autoPayText"), and for a pinned card no longer castable afterwards
     * "holdWarning" / "holdBroken". A card kept without being pinned is only mentioned when Forge's plan would have
     * tapped it out (it is the reason this plan was chosen).
     */
    static void report(Payment p, List<Card> used, List<Card> forge, JsonObject extra) {
        if (p == null || used == null || used.isEmpty()) return;
        try {
            List<Source> after = without(p.sources, ids(used));
            // the most specific sources first, so the text names Islands rather than the Command Tower
            after.sort(Comparator.<Source>comparingInt(s -> s.makes.size()).thenComparingInt(s -> s.card.getId()));
            List<Hold> check = new ArrayList<>();
            for (Hold h : p.holds) if (h.pinned()) check.add(h);
            for (Hold h : p.kept) if (!h.pinned()) check.add(h);
            List<Hold> keep = new ArrayList<>(), broken = new ArrayList<>();
            for (Hold h : check) {
                List<Hold> t = new ArrayList<>(keep);
                t.add(h);
                if (match(List.of(), t, after, Set.of()) != null) keep = t;
                else if (h.pinned() && !chainKeeps(p, used, h)) broken.add(h);
            }
            List<Source> forgeAfter = forge == null ? null : without(p.sources, ids(forge));
            keep.removeIf(h -> !h.pinned() && (forgeAfter == null || match(List.of(), List.of(h), forgeAfter, Set.of()) != null));
            if (!keep.isEmpty()) {
                int[] at = match(List.of(), keep, after, Set.of());
                if (at != null) {
                    JsonArray arr = new JsonArray();
                    List<String> parts = new ArrayList<>();
                    int k = 0;
                    for (Hold h : keep) {
                        JsonObject j = new JsonObject();
                        j.addProperty("id", h.card().getId());
                        j.addProperty("name", h.card().getName());
                        if (h.pinned()) j.addProperty("pinned", true);
                        JsonArray src = new JsonArray();
                        Map<String, Integer> names = new LinkedHashMap<>();
                        for (int n = 0; n < h.units().size(); n++, k++) {
                            Source s = after.get(at[k]);
                            JsonObject o = new JsonObject();
                            o.addProperty("id", s.card.getId());
                            o.addProperty("name", s.card.getName());
                            src.add(o);
                            names.merge(s.card.getName(), 1, Integer::sum);
                        }
                        j.add("sources", src);
                        arr.add(j);
                        List<String> ns = new ArrayList<>();
                        for (Map.Entry<String, Integer> e : names.entrySet()) ns.add(e.getValue() > 1 ? e.getKey() + " ×" + e.getValue() : e.getKey());
                        parts.add(String.join(", ", ns) + " for " + h.card().getName());
                    }
                    String text = "Keeps open: " + String.join("; ", parts);
                    extra.add("keepOpen", arr);
                    extra.addProperty("keepOpenText", text);
                    if (extra.has("autoPayText")) extra.addProperty("autoPayText", extra.get("autoPayText").getAsString() + " · " + text);
                }
            }
            if (!broken.isEmpty()) {
                JsonArray arr = new JsonArray();
                List<String> names = new ArrayList<>();
                for (Hold h : broken) {
                    JsonObject j = new JsonObject();
                    j.addProperty("id", h.card().getId());
                    j.addProperty("name", h.card().getName());
                    arr.add(j);
                    names.add(h.card().getName());
                }
                extra.add("holdBroken", arr);
                extra.addProperty("holdWarning", "This leaves you unable to cast " + String.join(" or ", names));
            }
        } catch (RuntimeException e) {
            // only a hint: never break a payment
        }
    }

    /**
     * 0.2.4 (Mothman report follow-up): this model only counts sources whose mana costs no mana, so a pinned card that the
     * sources left after this payment can cast only by chaining a filter land / Signet (Swamp pays Darkwater Catacombs'
     * {1}, its {U} and an Island make {U}{U}) got a false "This leaves you unable to cast ...". Before warning, ChainPay
     * checks the board without the cards this payment uses (and without floating mana). Only asked when a filter is left.
     */
    private static boolean chainKeeps(Payment p, List<Card> used, Hold h) {
        try {
            ChainPay.Board b = ChainPay.board(p.player);
            b.pool.clear();
            for (Card c : used) b.byCard.remove(c);
            if (!b.anyPaid()) return false;   // no filter left: the matching above was exact
            SpellAbility sa = h.card().getFirstSpellAbility();
            if (sa == null) return false;
            sa.setActivatingPlayer(p.player);
            return ChainPay.check(b, sa, p.player, null).verdict() == ChainPay.Verdict.YES;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static Set<Integer> ids(List<Card> cards) {
        Set<Integer> out = new HashSet<>();
        for (Card c : cards) out.add(c.getId());
        return out;
    }

    private static List<Source> without(List<Source> sources, Set<Integer> ids) {
        List<Source> out = new ArrayList<>();
        for (Source s : sources) if (!ids.contains(s.card.getId())) out.add(s);
        return out;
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

    /** A sub-ability that deals damage to you or makes you lose life (Talismans, pain lands: "deals 1 damage to you"). */
    private static boolean hurtsYou(SpellAbility ma) {
        try {
            for (SpellAbility sub = ma.getSubAbility(); sub != null; sub = sub.getSubAbility()) {
                if ((sub.getApi() == ApiType.DealDamage || sub.getApi() == ApiType.LoseLife) && "You".equals(sub.getParam("Defined"))) return true;
            }
        } catch (RuntimeException e) {
            // unreadable: treat as painless (the old behaviour)
        }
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
