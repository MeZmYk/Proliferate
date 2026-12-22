// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import forge.ai.ComputerUtilMana;
import forge.card.mana.ManaAtom;
import forge.card.mana.ManaCostShard;
import forge.game.ability.AbilityUtils;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardUtil;
import forge.game.cost.Cost;
import forge.game.cost.CostPart;
import forge.game.cost.CostPartMana;
import forge.game.cost.CostPayLife;
import forge.game.cost.CostPayment;
import forge.game.cost.CostSacrifice;
import forge.game.cost.CostTap;
import forge.game.keyword.Keyword;
import forge.game.mana.Mana;
import forge.game.mana.ManaCostBeingPaid;
import forge.game.player.Player;
import forge.game.spellability.AbilityManaPart;
import forge.game.spellability.SpellAbility;
import forge.game.staticability.StaticAbility;
import forge.game.zone.ZoneType;

/**
 * Player report (0.2.3, first game, The Wise Mothman): "I have the mana to pay for the Mothman, but it says I'm 1 short.
 * Island gets me 1 to pay for the U/B land. Blue again pays for the U/G land. 1 of any color from the Bobblehead."
 *
 * Forge's payability test (ComputerUtilMana.canPayManaCost, used for the "affordable" glow, the cantCast reasons, smart
 * stops and the Auto button) plans greedily and, in test mode, refuses to use a mana ability that costs mana right after
 * another one (ComputerUtilMana.payManaCost: "chaining filters risks misplay"). So a cost that can only be paid by
 * chaining filter lands / Signets (Island pays Darkwater Catacombs' {1}, its {U} pays Overflowing Basin's {1}) was called
 * unpayable: "Not enough mana (needs 1 more)", no Auto button, and on a phone the card could not be cast at all.
 *
 * This is an exact check of our own, used where Forge's says no. It models every untapped mana source of the player as
 * "pay this mana (maybe nothing), get these mana units" (a unit may be one of several colours: Command Tower, a
 * Bobblehead, Exotic Orchard), and searches activation orders: a source's mana can pay the activation cost of a source
 * activated after it, or the cost itself. Each order is checked with a bipartite matching of mana units to the pips that
 * need them (colour, {C}, snow, hybrid, Phyrexian with life, {2/W}, mana restrictions such as Powerstones), so a "yes"
 * is a real payment. A "no" is only claimed when every source and the whole search could be modelled (exhaustive);
 * otherwise the answer is UNKNOWN and callers keep Forge's answer but word it as uncertain.
 *
 * Only abilities whose other costs are {T} (and/or sacrificing the source, paying life, removing/putting a counter on it)
 * are used: each use taps or sacrifices its card, so each card is used at most once. Repeatable abilities with no tap
 * (Ashnod's Altar), mana from cards in hand (Simian Spirit Guide), "Special" mana and mana abilities with a mana-making
 * sub-ability are not modelled (they make the result non-exhaustive, never a false "yes").
 *
 * Fast: the board is read once per priority (Board), the search only runs for options Forge rejects, and it is capped
 * (MAX_MATCHINGS); past the cap the answer is UNKNOWN.
 *
 * 0.2.4: Forge itself is patched too (engine/patches, ComputerUtilMana "chained filters"): its test now retries with
 * chained filters when that was the only obstacle, and its real payment (the AI's, and the human Auto's) activates such a
 * plan in a workable order. So on most chained boards Forge already says yes and pays; this check stays as the fallback
 * for what Forge's greedy planner still misses, and for the exact "surely not" (no "?").
 */
final class ChainPay {
    private ChainPay() {}

    enum Verdict { YES, NO, UNKNOWN }

    static final int MAX_MATCHINGS = 6000;
    /** -Dmtgar.chainPay=false (or env MTGAR_CHAINPAY=false, for tests) switches it off: Forge's answer only. */
    static final boolean ENABLED = !"false".equalsIgnoreCase(System.getProperty("mtgar.chainPay", System.getenv().getOrDefault("MTGAR_CHAINPAY", "true")));
    private static final int COLORLESS = ManaAtom.COLORLESS;
    private static final int ALL_COLORS = ManaAtom.ALL_MANA_COLORS;

    /** One mana unit that can be made: its possible types (ManaAtom bits), and what limits where it may be spent. */
    static final class Unit {
        final int mask;
        final boolean snow;
        final AbilityManaPart part;   // restrictions of the ability that makes it (null: none)
        final Mana mana;              // floating mana in the pool (null: made by an ability)
        final Card card;
        Unit(int mask, boolean snow, AbilityManaPart part, Mana mana, Card card) {
            this.mask = mask; this.snow = snow; this.part = part; this.mana = mana; this.card = card;
        }
    }

    /** One pip to pay: generic (any unit), or the types that can pay it; optional = a Phyrexian pip (2 life instead). */
    record Req(boolean generic, int mask, boolean snow, boolean phyrexian) {}

    /** One way to use a card: activate this ability, paying cost, making out. */
    static final class Opt {
        final Card card;
        final SpellAbility ability;
        final List<Req> cost;
        final List<Unit> out;
        final int life;
        List<Opt> alts = List.of();   // a merged free card: its real abilities (one is chosen when it is activated)
        Opt(Card card, SpellAbility ability, List<Req> cost, List<Unit> out, int life) {
            this.card = card; this.ability = ability; this.cost = cost; this.out = out; this.life = life;
        }
        boolean paid() { return !cost.isEmpty(); }
    }

    /** A player's mana sources, read once (per priority). */
    static final class Board {
        final Player player;
        final List<Unit> pool = new ArrayList<>();
        final Map<Card, List<Opt>> byCard = new java.util.LinkedHashMap<>();
        boolean complete = true;   // every mana source the player has could be modelled
        boolean unsureYes;
        int lifeCosts;
        Board(Player player) { this.player = player; }
        boolean anyPaid() {
            for (List<Opt> l : byCard.values()) for (Opt o : l) if (o.paid()) return true;
            return false;
        }
    }

    /** The outcome: the verdict, and for YES the activations in order (the mana abilities that cost mana, then the rest). */
    record Result(Verdict verdict, List<Opt> order, Plan plan) {
        Result(Verdict verdict, List<Opt> order) { this(verdict, order, null); }
        static final Result UNKNOWN = new Result(Verdict.UNKNOWN, List.of());
    }

    /**
     * How to pay, for the executor: for the cost (frame null) and for each activation that costs mana (frame = that Opt),
     * the producers of the mana that pays it, in pip order: an Opt (activate it; if it already was, take its mana from the
     * pool) or a pool unit (its Unit, Opt null).
     */
    static final class Plan {
        final Map<Opt, List<Src>> frames = new java.util.IdentityHashMap<>();
        final List<Src> root = new ArrayList<>();
        int life;   // pips of the cost itself paid with 2 life each
    }

    /** One mana for a frame: made by opt (null: floating in the pool), of these types. */
    record Src(Opt opt, int mask) {}

    // ------------------------------------------------------------------ the board

    /** True when 2 life can pay a pip still owed: a Phyrexian one, or {B} with K'rrik, Son of Yawgmoth. */
    static boolean lifePays(ManaCostBeingPaid cost, Player p) {
        return cost.containsPhyrexianMana() || (p.hasKeyword("PayLifeInsteadOf:B") && cost.hasAnyKind(ManaAtom.BLACK));
    }

    /** Something in play changes what tapping for mana makes: +1 = adds or multiplies, 2 = may make less or other mana. */
    private static int manaChangers(Player p) {
        int r = 0;
        for (Card c : p.getGame().getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES)) {
            for (forge.game.trigger.Trigger t : c.getTriggers()) if (t.getMode() == forge.game.trigger.TriggerType.TapsForMana && worksHere(c, t) && auraMana(c, t) == 0) r |= 1;
            for (forge.game.replacement.ReplacementEffect re : c.getReplacementEffects()) if (re.getMode() == forge.game.replacement.ReplacementType.ProduceMana && worksHere(c, re))
                r |= re.getOverridingAbility() != null && re.getOverridingAbility().hasParam("ReplaceAmount") ? 1 : 2;
        }
        return r;
    }

    /**
     * 0.3.3 (hunt batch 1 #10: tapped out and still asked five times a turn, because Kinnan or Forbidden Orchard was in
     * someone's graveyard): the trigger or replacement effect works in the zone its card is in. A script that names no zone
     * means the battlefield, or for an effect or emblem (High Tide's) the command zone; a plane names the command zone, and a
     * commander waiting there names the battlefield.
     */
    private static boolean worksHere(Card c, forge.game.TriggerReplacementBase t) {
        if (!t.zonesCheck(c.getGame().getZoneOf(c))) return false;
        return (t.getActiveZone() != null && !t.getActiveZone().isEmpty()) || c.isInZone(ZoneType.Battlefield)
                || (c.isImmutable() && c.isInZone(ZoneType.Command));
    }

    /**
     * 0.3.3 (payment audit: Utopia Sprawl, Fertile Ground, Wild Growth, Overgrowth): an Aura's "whenever enchanted land is
     * tapped for mana, add one more mana of [the chosen colour / any colour / a colour]": the mask of that one extra mana,
     * so the board can count it; 0 when the trigger is anything else (then it stays "not modelled").
     */
    static int auraMana(Card aura, forge.game.trigger.Trigger t) {
        try {
            if (!aura.isAura() || !"Card.AttachedBy".equals(t.getParam("ValidCard"))) return 0;
            SpellAbility ex = t.ensureAbility();
            if (ex == null || ex.getApi() != forge.game.ability.ApiType.Mana || ex.getSubAbility() != null) return 0;
            if (!"1".equals(ex.getParamOrDefault("Amount", "1"))) return 0;
            String prod = ex.getParamOrDefault("Produced", "");
            if (prod.equals("Any")) return forge.card.MagicColor.ALL_COLORS;
            if (prod.equals("Chosen")) return aura.hasChosenColor() ? forge.card.MagicColor.fromName(aura.getChosenColor()) & 0xFF : 0;
            if (prod.matches("[WUBRGC]")) return prod.equals("C") ? COLORLESS : forge.card.MagicColor.fromName(prod) & 0xFF;
        } catch (RuntimeException e) {
            // not modelled
        }
        return 0;
    }

    /** The extra mana Auras on this land add when it is tapped for mana (masks, one per Aura). */
    private static List<Integer> auraExtras(Card land) {
        List<Integer> r = new ArrayList<>();
        if (!land.isLand()) return r;
        for (Card a : land.getEnchantedBy())
            for (forge.game.trigger.Trigger t : a.getTriggers())
                if (t.getMode() == forge.game.trigger.TriggerType.TapsForMana) { int m = auraMana(a, t); if (m != 0) r.add(m); }
        return r;
    }

    static Board board(Player player) {
        Board b = new Board(player);
        try {
            for (Mana m : player.getManaPool()) b.pool.add(new Unit(m.isColorless() ? COLORLESS : (m.getColor() & 0xFF), m.isSnow(), null, m, m.getSourceCard()));
            for (Card c : player.getCardsIn(ZoneType.Battlefield)) {
                if (c.getManaAbilities().isEmpty()) continue;
                List<Opt> opts = new ArrayList<>();
                List<Integer> extras = auraExtras(c);
                for (SpellAbility ma : c.getManaAbilities()) {
                    Opt o = opt(b, c, ma);
                    if (o == null || o.out.isEmpty()) continue;
                    if (!extras.isEmpty() && ma.getPayCosts() != null && ma.getPayCosts().hasTapCost()) {
                        List<Unit> more = new ArrayList<>(o.out);
                        for (int m : extras) more.add(new Unit(m, false, null, null, c));
                        o = new Opt(c, ma, o.cost, more, o.life);
                    }
                    // 0.3.1 soak: "Add three mana of any ONE color" (Produced$ Any with an Amount; a reflected amount too)
                    // is N mana of a single colour, not N independent any-colour units (one Forest was taken to pay {B}{G}):
                    // one alternative per colour, each N mana of that colour (a card is used once, so they exclude each other)
                    if (o.out.size() > 1 && oneColour(ma)) {
                        int mask = o.out.get(0).mask;
                        for (int bit = 1; bit <= mask; bit <<= 1) {
                            if ((mask & bit) == 0) continue;
                            List<Unit> same = new ArrayList<>();
                            for (Unit u : o.out) same.add(new Unit(bit, u.snow, u.part, null, c));
                            opts.add(new Opt(c, ma, o.cost, same, o.life));
                        }
                        continue;
                    }
                    opts.add(o);
                }
                if (!opts.isEmpty()) b.byCard.put(c, opts);
            }
            // 0.3.3 (hunt batch 1 #10): what changes the mana of a tapped permanent only matters when one can be tapped
            int changers = b.byCard.isEmpty() ? 0 : manaChangers(player);
            if (changers != 0) b.complete = false;
            b.unsureYes = (changers & 2) != 0;
            // mana from cards in hand (Simian Spirit Guide, Elvish Spirit Guide) or the command zone is not modelled
            // (a land in hand has mana abilities too, but they work only on the battlefield: those don't count)
            for (Card c : player.getCardsIn(List.of(ZoneType.Hand, ZoneType.Command)))
                for (SpellAbility ma : c.getManaAbilities()) {
                    ZoneType z = ma.getRestrictions() == null ? null : ma.getRestrictions().getZone();
                    if (z == ZoneType.Hand || z == ZoneType.Command) b.complete = false;
                }
            // abilities that cost life: usable only if the player can pay all of them together (else not modelled)
            if (b.lifeCosts > 0 && !player.canPayLife(b.lifeCosts, false, null)) {
                b.complete = false;
                for (List<Opt> l : b.byCard.values()) l.removeIf(o -> o.life > 0);
                b.byCard.values().removeIf(List::isEmpty);
            }
        } catch (RuntimeException e) {
            b.complete = false;
        }
        return b;
    }

    /** The card's mana ability as an Opt, or null when it can't be used now (or can't be modelled: complete = false). */
    private static Opt opt(Board b, Card c, SpellAbility ma) {
        Player p = b.player;
        ma.setActivatingPlayer(p);
        boolean usable;
        try {
            usable = ma.getRestrictions().canPlay(c, ma) && ma.checkRestrictions(c, p)
                    && CostPayment.canPayAdditionalCosts(ma.getPayCosts(), ma, false);
        } catch (RuntimeException e) {
            usable = false;
        }
        if (!usable) return null;   // tapped, summoning sick, no fodder, a condition not met: Forge would not let it be used
        if (ma.getApi() != ApiType.Mana && ma.getApi() != ApiType.ManaReflected) { b.complete = false; return null; }
        for (SpellAbility sub = ma.getSubAbility(); sub != null; sub = sub.getSubAbility())
            if (sub.getManaPart() != null || sub.getApi() == ApiType.Mana) { b.complete = false; return null; }
        Cost cost = ma.getPayCosts();
        boolean once = false;
        int life = 0;
        List<Req> pay = new ArrayList<>();
        for (CostPart part : cost.getCostParts()) {
            if (part instanceof CostPartMana pm) {
                forge.card.mana.ManaCost mc = pm.getMana();
                if (mc == null) continue;
                if (mc.countX() > 0) { b.complete = false; return null; }
                for (ManaCostShard s : mc) {
                    Req r = req(s, false);
                    if (r == null) { b.complete = false; return null; }
                    pay.add(r);
                }
                int generic = mc.getGenericCost();
                for (int i = 0; i < generic; i++) pay.add(new Req(true, 0, false, false));
            } else if (part instanceof CostTap) {
                once = true;
            } else if (part instanceof CostSacrifice && part.payCostFromSource()) {
                once = true;
            } else if (part instanceof CostPayLife pl) {
                Integer n = pl.convertAmount();
                if (n == null) { b.complete = false; return null; }
                life += n;
            } else if (part instanceof forge.game.cost.CostRemoveCounter || part instanceof forge.game.cost.CostPutCounter) {
                if (!part.payCostFromSource()) { b.complete = false; return null; }
            } else {
                b.complete = false;   // tap another permanent, discard, exile...: not modelled
                return null;
            }
        }
        if (!once) { b.complete = false; return null; }   // repeatable (no tap, no sacrifice): not modelled
        List<Unit> out = output(b, c, ma);
        if (out == null) { b.complete = false; return null; }
        b.lifeCosts += life;
        return new Opt(c, ma, pay, out, life);
    }

    /** Its several mana must all be one colour: "Add N mana of any one color" (not "in any combination"), or reflected. */
    private static boolean oneColour(SpellAbility ma) {
        AbilityManaPart m = ma.getManaPart();
        if (ma.getApi() == ApiType.ManaReflected) return true;
        return m != null && m.isAnyMana() && !m.isComboMana();
    }

    /** The units this ability makes, or null when it can't be told. */
    private static List<Unit> output(Board b, Card c, SpellAbility ma) {
        AbilityManaPart m = ma.getManaPart();
        if (m == null) return null;
        if (!ma.metConditions()) return List.of();
        int amount = ma.hasParam("Amount") ? AbilityUtils.calculateAmount(c, ma.getParam("Amount"), ma) : 1;
        if (amount <= 0) return List.of();
        boolean snow = c.isSnow();
        AbilityManaPart restrict = (m.getManaRestrictions() == null || m.getManaRestrictions().isEmpty())
                && (m.getExtraManaRestriction() == null || m.getExtraManaRestriction().isEmpty()) ? null : m;
        List<Unit> out = new ArrayList<>();
        if (ma.getApi() == ApiType.ManaReflected) {
            int mask = 0;
            for (String col : CardUtil.getReflectableManaColors(ma)) mask |= atom(col);
            if (mask == 0) return List.of();
            for (int i = 0; i < amount; i++) out.add(new Unit(mask, snow, restrict, null, c));
            return out;
        }
        if (m.isSpecialMana()) return null;
        if (m.isComboMana() || m.isAnyMana()) {
            int mask = 0;
            if (m.isComboMana()) for (String t : m.getComboColors(ma).trim().split("\\s+")) { if (!t.isEmpty()) { int a = atom(t); if (a == 0) return null; mask |= a; } }
            else mask = ALL_COLORS;
            if (mask == 0) return List.of();   // Command Tower without a commander
            for (int i = 0; i < amount; i++) out.add(new Unit(mask, snow, restrict, null, c));
            return out;
        }
        String made = m.mana(ma);
        if (made == null || made.isBlank()) return List.of();
        for (int i = 0; i < amount; i++) {
            for (String t : made.trim().split("\\s+")) {
                int a = atom(t);
                if (a == 0) return null;
                out.add(new Unit(a, snow, restrict, null, c));
            }
        }
        return out;
    }

    /** "W" / "white" / "C" / "colorless" -> ManaAtom bit; 0 if unknown. */
    static int atom(String s) {
        if (s == null) return 0;
        switch (s.trim().toLowerCase()) {
            case "w": case "white": return ManaAtom.WHITE;
            case "u": case "blue": return ManaAtom.BLUE;
            case "b": case "black": return ManaAtom.BLACK;
            case "r": case "red": return ManaAtom.RED;
            case "g": case "green": return ManaAtom.GREEN;
            case "c": case "colorless": return COLORLESS;
            default: return 0;
        }
    }

    /** A cost shard as a pip to pay (null: X, or a kind this check does not model). or2 = {2/W} taken as its colour. */
    private static Req req(ManaCostShard s, boolean ignoreColor) {
        if (s == ManaCostShard.X || s == ManaCostShard.COLORED_X) return null;
        if (s == ManaCostShard.GENERIC) return new Req(true, 0, false, false);
        if (s.isSnow()) return new Req(true, 0, true, false);
        int mask = 0;
        for (byte b : ManaAtom.MANACOLORS) if (s.isColor(b)) mask |= b;
        if (s.isColorless()) mask |= COLORLESS;
        if (mask == 0) return null;
        if (ignoreColor) return new Req(true, 0, false, s.isPhyrexian());
        return new Req(false, mask, false, s.isPhyrexian());
    }

    // ------------------------------------------------------------------ checks

    /**
     * Can the player pay this ability's whole mana cost (commander tax, cost changes, X as already chosen or 0) with what
     * they have? Builds the board itself; prefer check(board, ...) when several options are checked in one priority.
     */
    static Result check(SpellAbility sa, Player player) {
        return check(board(player), sa, player, null);
    }

    /** As check(sa, player), on a board already read; cost = null: the ability's own cost as Forge's test computes it. */
    /**
     * 0.3.3 (payment audit: Deadly Dispute with a Swamp and one Treasure): a cost that sacrifices N permanents when only N can
     * be sacrificed, and some of them make mana: they are gone before they could pay. NO when the mana cost can't be paid
     * without them (complete boards only), else null (no opinion).
     */
    static Verdict sacrificeEatsMana(Board board, SpellAbility sa, Player player) {
        try {
            if (sa.getPayCosts() == null || !board.complete) return null;
            for (forge.game.cost.CostPart part : sa.getPayCosts().getCostParts()) {
                if (!(part instanceof forge.game.cost.CostSacrifice sac) || sac.payCostFromSource()) continue;
                int n = sac.getAbilityAmount(sa);
                List<Card> can = forge.game.card.CardLists.getValidCards(player.getCardsIn(ZoneType.Battlefield),
                        sac.getType().split(";"), player, sa.getHostCard(), sa);
                if (can.isEmpty() || can.size() != n) continue;
                // 0.3.3 (hunt batch 1 #4: Natural Order with Llanowar Elves, Crop Rotation with one Forest said "Not enough
                // mana"): mana abilities come before costs (CR 601.2g, 601.2h), so a source that only taps can make its mana and
                // still be sacrificed; only one whose mana ability sacrifices or exiles itself (a Treasure) is gone either way
                List<Card> gone = new ArrayList<>();
                for (Card c : can) if (board.byCard.containsKey(c) && eatsItself(board.byCard.get(c))) gone.add(c);
                if (gone.isEmpty()) continue;
                Board without = new Board(player);
                without.complete = board.complete; without.unsureYes = board.unsureYes; without.lifeCosts = board.lifeCosts;
                without.pool.addAll(board.pool);
                for (Map.Entry<Card, List<Opt>> e : board.byCard.entrySet()) if (!gone.contains(e.getKey())) without.byCard.put(e.getKey(), e.getValue());
                if (check(without, sa, player, null, true).verdict() == Verdict.NO) return Verdict.NO;
            }
        } catch (RuntimeException e) {
            // no opinion
        }
        return null;
    }

    static Result check(Board board, SpellAbility sa, Player player, ManaCostBeingPaid cost) {
        return check(board, sa, player, cost, false);
    }

    /** The same board without one card's mana (an Offering's sacrifice can't pay for its own spell). */
    static Board without(Board board, Card gone) {
        Board b = new Board(board.player);
        b.complete = board.complete; b.unsureYes = board.unsureYes; b.lifeCosts = board.lifeCosts;
        b.pool.addAll(board.pool);
        for (Map.Entry<Card, List<Opt>> e : board.byCard.entrySet()) if (e.getKey() != gone) b.byCard.put(e.getKey(), e.getValue());
        return b;
    }

    /** Every way this card makes mana sacrifices or exiles the card itself (a Treasure, a Lotus Petal). */
    private static boolean eatsItself(List<Opt> opts) {
        if (opts == null || opts.isEmpty()) return false;
        for (Opt o : opts) {
            List<Opt> all = o.alts.isEmpty() ? List.of(o) : o.alts;
            for (Opt a : all) {
                boolean self = false;
                if (a.ability != null && a.ability.getPayCosts() != null)
                    for (CostPart part : a.ability.getPayCosts().getCostParts())
                        if ((part instanceof CostSacrifice || part instanceof forge.game.cost.CostExile) && part.payCostFromSource()) self = true;
                if (!self) return false;
            }
        }
        return true;
    }

    /** sacrificeSetAside: the sacrifice is already taken out of the board (sacrificeEatsMana): don't give up on it. */
    private static Result check(Board board, SpellAbility sa, Player player, ManaCostBeingPaid cost, boolean sacrificeSetAside) {
        try {
            if (!ENABLED || sa.getPayCosts() == null || !sa.getPayCosts().hasManaCost()) return Result.UNKNOWN;
            if (cost == null) cost = ComputerUtilMana.calculateManaCost(sa.getPayCosts(), sa, player, true, 0, false);
            boolean exhaustive = board.complete;
            // costs of the spell itself that use permanents (tap / sacrifice another creature, return a land...) could
            // need the very sources counted here: then only Forge's answer counts
            Card host = sa.getHostCard();
            boolean hostCost = false, setAside = false;
            // 0.3.3 (hunt batch 1 #10: tapped out with Village Rites and a creature: five questions a turn): with nothing that
            // makes mana, whatever the cost sacrifices, taps or returns isn't a mana source either: the floating mana decides
            boolean noSource = board.complete && board.byCard.isEmpty();
            for (CostPart part : sa.getPayCosts().getCostParts()) {
                if (part instanceof CostPartMana) continue;
                // payability resweep (0.2.4): {T} / {Q} are costs of the source too (CostTap's type is "Card", so
                // payCostFromSource() is false for it): Rogue's Passage's {4},{T} can't use the Passage's own {C}
                if (part.payCostFromSource() || part instanceof CostTap || part instanceof forge.game.cost.CostUntap) { hostCost = true; continue; }
                String n = part.getClass().getSimpleName();
                if (n.equals("CostTapType") || n.equals("CostUntapType") || n.equals("CostReturn") || n.equals("CostExile")
                        || n.equals("CostGainControl") || n.equals("CostExiledMoveToGrave") || (part instanceof CostSacrifice && !sacrificeSetAside)) {
                    if (!noSource) return Result.UNKNOWN;
                    setAside = true;
                }
            }
            if (host != null && sa.isSpell() && (host.hasKeyword(Keyword.CONVOKE) || host.hasKeyword(Keyword.IMPROVISE)
                    || host.hasKeyword(Keyword.DELVE) || host.hasKeyword(Keyword.EMERGE))
                    && !(noSource && !canHelpPay(host, player))) exhaustive = false;   // more ways to pay than mana
            StaticAbility may = sa.getMayPlay();
            boolean anyType = may != null && (may.hasParam("MayPlayIgnoreColor") || may.hasParam("MayPlayIgnoreType"));
            // the pips; {2/W} is either its colour or two generic: each combination is tried (at most 16)
            List<Req> reqs = new ArrayList<>();
            List<Req> or2 = new ArrayList<>();
            for (ManaCostShard s : cost.getUnpaidShards()) {
                if (s == ManaCostShard.X || s == ManaCostShard.COLORED_X) continue;   // X as Forge's own test: 0 when not chosen
                if (s.isOr2Generic()) { Req r = req(s, anyType); if (r == null) return Result.UNKNOWN; or2.add(r); continue; }
                Req r = req(s, anyType);
                if (r == null) return Result.UNKNOWN;
                reqs.add(r);
            }
            if (or2.size() > 4) return Result.UNKNOWN;
            if (board.unsureYes) return Result.UNKNOWN;
            if (player.hasKeyword("PayLifeInsteadOf:B"))
                for (int i = 0; i < reqs.size(); i++) { Req q = reqs.get(i); if (!q.generic() && (q.mask() & ManaAtom.BLACK) != 0) reqs.set(i, new Req(false, q.mask(), q.snow(), true)); }
            // the sources: every card but the one this ability taps / sacrifices for its own cost
            List<List<Opt>> cards = new ArrayList<>();
            for (Map.Entry<Card, List<Opt>> e : board.byCard.entrySet()) {
                if (hostCost && e.getKey() == host) continue;
                cards.add(e.getValue());
            }
            for (List<Opt> l : cards) {   // a card with a free and a paid way (Mystic Gate): its free way can't pay a filter here
                boolean free = false, paidWay = false;
                for (Opt o : l) { if (o.paid()) paidWay = true; else free = true; }
                if (free && paidWay) exhaustive = false;
            }
            Search s = new Search(player, sa, board.pool, cards);
            for (int combo = 0; combo < (1 << or2.size()); combo++) {
                List<Req> all = new ArrayList<>(reqs);
                for (int i = 0; i < or2.size(); i++) {
                    if ((combo & (1 << i)) != 0) all.add(or2.get(i));
                    else { all.add(new Req(true, 0, false, false)); all.add(new Req(true, 0, false, false)); }
                }
                List<Opt> plan = s.run(all);
                if (plan != null) return setAside ? Result.UNKNOWN : new Result(Verdict.YES, plan, s.plan);
                if (s.capped) return Result.UNKNOWN;
            }
            return exhaustive ? new Result(Verdict.NO, List.of()) : Result.UNKNOWN;
        } catch (RuntimeException e) {
            return Result.UNKNOWN;
        }
    }

    /** 0.3.3 (hunt batch 1 #10): something is there to convoke, improvise, delve or emerge with. */
    static boolean canHelpPay(Card spell, Player p) {
        if (spell.hasKeyword(Keyword.EMERGE) && !p.getCreaturesInPlay().isEmpty()) return true;
        if (spell.hasKeyword(Keyword.DELVE) && !p.getCardsIn(ZoneType.Graveyard).isEmpty()) return true;
        for (Card c : p.getCardsIn(ZoneType.Battlefield))
            if (!c.isTapped() && ((spell.hasKeyword(Keyword.CONVOKE) && c.isCreature()) || (spell.hasKeyword(Keyword.IMPROVISE) && c.isArtifact()))) return true;
        return false;
    }

    /** The search over activation orders for one list of pips. */
    private static final class Search {
        final Player player;
        final SpellAbility sa;
        final List<Unit> base = new ArrayList<>();          // mana there from the start: the pool, free single-option sources
        final List<List<Opt>> branchFree = new ArrayList<>();   // free sources with several different ways to tap
        final List<Card> paidCards = new ArrayList<>();
        final List<List<Opt>> paidOpts = new ArrayList<>();    // per paid card: its options (free ones included)
        final List<Opt> baseOpts = new ArrayList<>();
        final Map<Unit, Map<SpellAbility, Boolean>> allowed = new java.util.IdentityHashMap<>();
        int matchings;
        boolean capped;
        List<Req> spell;
        final Map<Unit, Opt> owner = new java.util.IdentityHashMap<>();
        Plan plan;   // the payment found (set with the plan run() returns)
        private List<Opt> lastExtra = List.of();

        Search(Player player, SpellAbility sa, List<Unit> pool, List<List<Opt>> cards) {
            this.player = player;
            this.sa = sa;
            base.addAll(pool);
            for (List<Opt> opts : cards) for (Opt o : opts) for (Unit u : o.out) owner.put(u, o);
            for (List<Opt> opts : cards) {
                boolean anyPaid = false;
                for (Opt o : opts) anyPaid |= o.paid();
                if (anyPaid) { paidCards.add(opts.get(0).card); paidOpts.add(opts); continue; }
                Opt merged = merge(opts);
                if (merged != null) { base.addAll(merged.out); baseOpts.add(merged); for (Unit u : merged.out) owner.put(u, merged); }
                else branchFree.add(opts);
            }
            // the most mana for the least first: finds the usual plans quickly
            List<Integer> idx = new ArrayList<>();
            for (int i = 0; i < paidOpts.size(); i++) idx.add(i);
            idx.sort((x, y) -> Integer.compare(net(paidOpts.get(y)), net(paidOpts.get(x))));
            List<Card> pc = new ArrayList<>(); List<List<Opt>> po = new ArrayList<>();
            for (int i : idx) { pc.add(paidCards.get(i)); po.add(paidOpts.get(i)); }
            paidCards.clear(); paidCards.addAll(pc); paidOpts.clear(); paidOpts.addAll(po);
        }

        private static int net(List<Opt> opts) {
            int best = Integer.MIN_VALUE;
            for (Opt o : opts) best = Math.max(best, o.out.size() - o.cost.size());
            return best;
        }

        /** A free card whose every way makes one mana, none restricted: one unit of all those types. Else null. */
        private static Opt merge(List<Opt> opts) {
            if (opts.size() == 1) return opts.get(0);
            int mask = 0;
            boolean snow = false;
            int life = Integer.MAX_VALUE;
            for (Opt o : opts) {
                if (o.out.size() != 1 || o.out.get(0).part != null) return null;
                mask |= o.out.get(0).mask;
                snow = o.out.get(0).snow;
                life = Math.min(life, o.life);
            }
            Opt first = opts.get(0);
            Opt m = new Opt(first.card, first.ability, List.of(), List.of(new Unit(mask, snow, null, null, first.card)), life);
            m.alts = opts;
            return m;
        }

        /** A plan paying these pips (activations in order), or null. */
        List<Opt> run(List<Req> reqs) {
            spell = reqs;
            List<Opt> chosenFree = new ArrayList<>();
            return free(0, chosenFree);
        }

        private List<Opt> free(int i, List<Opt> chosen) {
            if (capped) return null;
            if (i == branchFree.size()) {
                List<Unit> start = new ArrayList<>(base);
                for (Opt o : chosen) start.addAll(o.out);
                List<Opt> seq = new ArrayList<>();
                List<Opt> plan = paid(start, seq, new boolean[paidOpts.size()]);
                if (plan == null) return null;
                List<Opt> all = new ArrayList<>(plan);
                all.addAll(baseOpts);
                all.addAll(chosen);
                all.addAll(lastExtra);
                return all;
            }
            for (Opt o : branchFree.get(i)) {
                chosen.add(o);
                List<Opt> r = free(i + 1, chosen);
                chosen.remove(chosen.size() - 1);
                if (r != null) return r;
            }
            return null;
        }

        /** Depth-first over orders of activations that cost mana; seq = activated so far, in order. */
        private List<Opt> paid(List<Unit> start, List<Opt> seq, boolean[] used) {
            if (capped) return null;
            // free options of the paid cards (a filter land's {T}: Add {C}) act like any free source: add them all at the
            // end, where they can only help (a card used for its free ability is not available as a filter)
            if (feasible(start, seq, true, used)) { capture(start, seq, used); return new ArrayList<>(seq); }
            for (int c = 0; c < paidOpts.size(); c++) {
                if (used[c]) continue;
                for (Opt o : paidOpts.get(c)) {
                    if (!o.paid()) continue;
                    used[c] = true;
                    seq.add(o);
                    if (feasible(start, seq, false, used)) {
                        List<Opt> r = paid(start, seq, used);
                        if (r != null) return r;
                    }
                    seq.remove(seq.size() - 1);
                    used[c] = false;
                    if (capped) return null;
                }
            }
            return null;
        }

        /**
         * Can the activation costs of seq (in this order) be paid, and (withSpell) the spell's pips too? A unit made by the
         * activation at position j can pay only what comes after it: the cost of a later activation, or the spell. With the
         * spell, the free abilities of the paid cards not in seq count as mana from the start.
         */
        private boolean feasible(List<Unit> start, List<Opt> seq, boolean withSpell, boolean[] used) {
            return feasible(start, seq, withSpell, used, null, null);
        }

        /** The matching of the plan just found, as a Plan (which mana pays which cost). */
        private void capture(List<Unit> start, List<Opt> seq, boolean[] used) {
            List<Opt> extras = new ArrayList<>();
            Plan p = new Plan();
            matchings--;   // not a new search step
            if (!feasible(start, seq, true, used, extras, p)) return;
            lastExtra = extras;
            plan = p;
        }

        private boolean feasible(List<Unit> start, List<Opt> seq, boolean withSpell, boolean[] used, List<Opt> extras, Plan out) {
            if (++matchings > MAX_MATCHINGS) { capped = true; return false; }
            List<Unit> units = new ArrayList<>(start);
            List<Integer> uTime = new ArrayList<>();
            for (int i = 0; i < start.size(); i++) uTime.add(0);
            if (withSpell) {
                for (int c = 0; c < paidOpts.size(); c++) {
                    if (used[c]) continue;
                    Opt best = null;   // its free way that makes the most (and fits most colours)
                    for (Opt o : paidOpts.get(c)) if (!o.paid() && (best == null || o.out.size() > best.out.size())) best = o;
                    if (best == null) continue;
                    List<Opt> frees = new ArrayList<>();
                    for (Opt o : paidOpts.get(c)) if (!o.paid()) frees.add(o);
                    Opt m = merge(frees);
                    Opt use = m != null ? m : best;
                    for (Unit u : use.out) { units.add(u); uTime.add(0); owner.putIfAbsent(u, use); }
                    if (extras != null) extras.add(use);
                }
            }
            List<Req> cons = new ArrayList<>();
            List<Integer> cTime = new ArrayList<>();
            List<SpellAbility> cFor = new ArrayList<>();
            for (int j = 0; j < seq.size(); j++) {
                for (Unit u : seq.get(j).out) { units.add(u); uTime.add(j + 1); }
                for (Req r : seq.get(j).cost) { cons.add(r); cTime.add(j + 1); cFor.add(seq.get(j).ability); }
            }
            if (withSpell) for (Req r : spell) { cons.add(r); cTime.add(Integer.MAX_VALUE); cFor.add(sa); }
            // mandatory pips first, Phyrexian ones (2 life instead) last
            List<Integer> order = new ArrayList<>();
            for (int i = 0; i < cons.size(); i++) if (!cons.get(i).phyrexian()) order.add(i);
            int mandatory = order.size();
            for (int i = 0; i < cons.size(); i++) if (cons.get(i).phyrexian()) order.add(i);
            if (mandatory > units.size()) return false;
            int[] unitOf = new int[cons.size()];
            int[] consOf = new int[units.size()];
            java.util.Arrays.fill(unitOf, -1);
            java.util.Arrays.fill(consOf, -1);
            int unmatchedPhyrexian = 0;
            for (int k = 0; k < order.size(); k++) {
                int ci = order.get(k);
                boolean[] seen = new boolean[units.size()];
                if (!augment(ci, cons, cTime, cFor, units, uTime, unitOf, consOf, seen)) {
                    if (k < mandatory) return false;
                    unmatchedPhyrexian++;
                }
            }
            if (unmatchedPhyrexian > 0) {
                int lifeUsed = 0;
                for (Opt o : seq) lifeUsed += o.life;
                if (!player.canPayLife(2 * unmatchedPhyrexian + lifeUsed, false, sa)) return false;
            }
            if (out != null) {
                for (int ci = 0; ci < cons.size(); ci++) {
                    if (unitOf[ci] < 0) { if (cTime.get(ci) == Integer.MAX_VALUE) out.life++; continue; }   // a Phyrexian pip paid with life
                    Unit u = units.get(unitOf[ci]);
                    Src src = new Src(u.mana != null ? null : owner.get(u), u.mask & cons.get(ci).mask() | (cons.get(ci).generic() ? u.mask : 0));
                    int t = cTime.get(ci);
                    if (t == Integer.MAX_VALUE) out.root.add(src);
                    else out.frames.computeIfAbsent(seq.get(t - 1), k -> new ArrayList<>()).add(src);
                }
            }
            return true;
        }

        private boolean augment(int ci, List<Req> cons, List<Integer> cTime, List<SpellAbility> cFor, List<Unit> units,
                                List<Integer> uTime, int[] unitOf, int[] consOf, boolean[] seen) {
            for (int u = 0; u < units.size(); u++) {
                if (seen[u] || uTime.get(u) >= cTime.get(ci) || !fits(units.get(u), cons.get(ci), cFor.get(ci))) continue;
                seen[u] = true;
                if (consOf[u] < 0 || augment(consOf[u], cons, cTime, cFor, units, uTime, unitOf, consOf, seen)) {
                    consOf[u] = ci;
                    unitOf[ci] = u;
                    return true;
                }
            }
            return false;
        }

        private boolean fits(Unit u, Req r, SpellAbility forSa) {
            if (r.snow() && !u.snow) return false;
            if (!r.generic() && (u.mask & r.mask()) == 0) return false;
            // payability resweep (0.2.4): "This mana can't be spent to pay generic mana costs" (Jegantha, the Wellspring)
            AbilityManaPart shardPart = u.mana != null ? u.mana.getManaAbility() : u.part;
            if (r.generic() && shardPart != null) {
                byte col = (byte) COLORLESS;
                for (byte b : ManaAtom.MANATYPES) if ((u.mask & b) != 0) { col = b; break; }
                try {
                    if (!shardPart.meetsManaShardRestrictions(ManaCostShard.GENERIC, col)) return false;
                } catch (RuntimeException e) {
                    return false;
                }
            }
            if (u.part == null && u.mana == null && (forSa == null || !forSa.hasParam("ManaRestriction"))) return true;
            Map<SpellAbility, Boolean> per = allowed.computeIfAbsent(u, k -> new java.util.IdentityHashMap<>());
            Boolean ok = per.get(forSa);
            if (ok == null) {
                try {
                    ok = (u.part == null || u.part.meetsManaRestrictions(forSa)) && (u.mana == null || u.mana.meetsManaRestrictions(forSa));
                    if (ok && u.card != null && forSa != null) {
                        byte any = 0;
                        for (byte b : ManaAtom.MANATYPES) if ((u.mask & b) != 0) { any = b; break; }
                        ok = forSa.allowsPayingWithShard(u.card, any);
                    }
                } catch (RuntimeException e) {
                    ok = false;
                }
                per.put(forSa, ok);
            }
            return ok;
        }
    }

    // ------------------------------------------------------------------ helpers for callers

    /** Forge's own test, or ours when Forge says no (a board read lazily into holder[0]). */
    static boolean payable(SpellAbility sa, Player player, ManaCostBeingPaid cost, Board[] holder) {
        if (ComputerUtilMana.canPayManaCost(cost, sa, player, false)) return true;
        if (holder[0] == null) holder[0] = board(player);
        return check(holder[0], sa, player, cost).verdict() == Verdict.YES;
    }

    /** Short text for logs and tests: "Darkwater Catacombs, Overflowing Basin, Island, Strength Bobblehead". */
    static String describe(List<Opt> plan) {
        List<String> names = new ArrayList<>();
        for (Opt o : plan) names.add(o.card.getName());
        return String.join(", ", names);
    }

    /** The cards whose mana abilities cost mana in this plan, in activation order ("Darkwater Catacombs and Overflowing Basin"). */
    static List<String> filters(List<Opt> plan) {
        List<String> names = new ArrayList<>();
        for (Opt o : plan) if (o.paid() && !names.contains(o.card.getName())) names.add(o.card.getName());
        return names;
    }
    // ------------------------------------------------------------------ the payment prompt

    /** Payment prompts where our Auto already ran (if Forge's routine left something unpaid, it is not offered again). */
    private static final Map<Object, Boolean> TRIED = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /** ChainPay for the rest of an open payment (Forge's InputPayMana): its remaining cost, the pool, untapped sources. */
    static Result forPrompt(forge.gamemodes.match.input.InputPayMana input) {
        try {
            Object mc = AutoPay.field(input, "manaCost"), sp = AutoPay.field(input, "saPaidFor"), pl = AutoPay.field(input, "player");
            if (!(mc instanceof ManaCostBeingPaid cost) || !(sp instanceof SpellAbility sa) || !(pl instanceof Player player)) return Result.UNKNOWN;
            if (cost.isPaid() || TRIED.containsKey(input)) return Result.UNKNOWN;   // Auto ran once here: never offer it in a loop
            return check(board(player), sa, player, new ManaCostBeingPaid(cost));
        } catch (RuntimeException e) {
            return Result.UNKNOWN;
        }
    }

    /** forPrompt without the "Auto ran here" guard (soak B4: HeadlessGui re-checks the rest after taps by hand). */
    static Result forPromptUnchecked(forge.gamemodes.match.input.InputPayMana input) {
        Object mc = AutoPay.field(input, "manaCost"), sp = AutoPay.field(input, "saPaidFor"), pl = AutoPay.field(input, "player");
        if (!(mc instanceof ManaCostBeingPaid cost) || !(sp instanceof SpellAbility sa) || !(pl instanceof Player player)) return Result.UNKNOWN;
        return check(board(player), sa, player, new ManaCostBeingPaid(cost));
    }

    /** The cards a plan uses (for the "plannedTaps" preview). */
    static List<Card> cards(List<Opt> plan) {
        List<Card> out = new ArrayList<>();
        for (Opt o : plan) if (!out.contains(o.card)) out.add(o.card);
        return out;
    }

    /** "Auto-pay will chain Darkwater Catacombs and Overflowing Basin, tapping: Island, Strength Bobblehead". */
    static String autoPayText(List<Opt> plan) {
        List<String> f = filters(plan), rest = new ArrayList<>();
        for (Opt o : plan) if (!o.paid() && !rest.contains(o.card.getName())) rest.add(o.card.getName());
        // 0.2.4 audit: with no costed source in the plan this read "Auto-pay will use  (each paid with ...) and tap: ..."
        if (f.isEmpty()) return "Auto-pay will tap: " + String.join(", ", rest);
        String t = "Auto-pay will use " + BridgeController.andList(f) + " (each paid with your other mana)";
        return rest.isEmpty() ? t : t + " and tap: " + String.join(", ", rest);
    }

    /**
     * Game thread (the payment prompt's Auto click): pay the rest by ChainPay's plan. Each activation that costs mana is
     * activated, and its own payment prompt (Forge opens one inside this one) is answered from the plan by runFrame (called
     * by HeadlessGui before it would ask): the mana that pays a filter's {1} comes from the source the plan says, which may
     * itself be a filter activated inside that prompt (Island inside Darkwater Catacombs inside Overflowing Basin). Then
     * whatever is left: floating mana first, then a fresh plan of free sources. Anything still unpaid is asked again.
     */
    static void execute(forge.gamemodes.match.input.InputPayMana input, java.util.function.BooleanSupplier still, Runnable flush) {
        TRIED.put(input, Boolean.TRUE);
        Object pl = AutoPay.field(input, "player");
        if (!(pl instanceof Player player)) return;
        Result r = forPromptUnchecked(input);
        if (r.verdict() == Verdict.YES && r.plan() != null) {
            Exec ex = new Exec(r.plan());
            EXEC.put(player, ex);
            try {
                for (int i = 0; i < r.plan().life && still.getAsBoolean(); i++) { input.selectPlayer(player, null); flush.run(); }   // before a source is tapped into those pips
                ex.frame(input, r.plan().root, still, flush);
            } catch (RuntimeException e) {
                System.err.println("[chainPay] " + e);
            } finally {
                EXEC.remove(player);
            }
        }
        finish(input, still, flush);
    }

    /** HeadlessGui: a payment prompt our Auto opened (a filter's own cost): pay it from the plan. True if it did. */
    static boolean runFrame(forge.gamemodes.match.input.InputPayMana input, java.util.function.BooleanSupplier still, Runnable flush) {
        try {
            Object pl = AutoPay.field(input, "player"), sp = AutoPay.field(input, "saPaidFor");
            if (!(pl instanceof Player player) || !(sp instanceof SpellAbility sa)) return false;
            Exec ex = EXEC.get(player);
            if (ex == null) return false;
            List<Src> srcs = ex.pending.remove(sa.getHostCard());
            if (srcs == null) return false;
            ex.frame(input, srcs, still, flush);
            if (still.getAsBoolean()) finish(input, still, flush);
            return true;
        } catch (RuntimeException e) {
            System.err.println("[chainPay] " + e);
            return false;
        }
    }

    private static final Map<Player, Exec> EXEC = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /**
     * BridgeController.chooseColor: while our Auto activates a source, the colour Forge asks for ("Select Mana to Produce")
     * is answered from the plan: the first of the offered colours (WUBRG order) that the plan's unit may be (for a generic
     * pip that is every colour the source makes). 0 when our Auto is not running (or none fits): the player is asked as usual.
     */
    static byte colorHint(Player player, byte offered) {
        Exec ex = player == null ? null : EXEC.get(player);
        int hint = ex == null ? 0 : ex.colorHint;
        if (hint == 0 || offered == 0) return 0;
        for (byte c : forge.card.MagicColor.WUBRG) if ((offered & c) != 0 && (hint & c) != 0) return c;
        return 0;
    }

    /** One run of our Auto: what has been activated, and the plans for the prompts it opens (by the source's card). */
    private static final class Exec {
        final Plan plan;
        final java.util.Set<Opt> done = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        final Map<Card, List<Src>> pending = new HashMap<>();
        /** The mana types the plan wants from the source being activated now (0: none): answers Forge's colour question. */
        volatile int colorHint;
        Exec(Plan plan) { this.plan = plan; }

        void frame(forge.gamemodes.match.input.InputPayMana input, List<Src> srcs, java.util.function.BooleanSupplier still, Runnable flush) {
            for (Src src : srcs) {
                if (!still.getAsBoolean()) return;
                if (src.opt() == null || done.contains(src.opt())) { fromPool(input, src.mask(), flush); continue; }
                Opt o = src.opt();
                done.add(o);
                SpellAbility ab = o.ability;
                for (Opt a : o.alts) if (!a.out.isEmpty() && (a.out.get(0).mask & src.mask()) != 0) { ab = a.ability; break; }
                if (o.paid()) pending.put(o.card, plan.frames.getOrDefault(o, List.of()));
                Object pl = AutoPay.field(input, "player");
                if (pl instanceof Player p) ab.setActivatingPlayer(p);
                // 0.2.4: an any-colour source (Bobblehead, Command Tower, Exotic Orchard) activated for a filter's {1} made
                // Forge ask "Select Mana to Produce" in the middle of Auto: the plan's colour answers it (chooseColor)
                int prevHint = colorHint;
                colorHint = src.mask();
                try {
                    if (!input.selectAbility(ab)) System.err.println("[chainPay] Forge refused " + o.card.getName());
                } finally {
                    colorHint = prevHint;
                }
                flush.run();
            }
        }
    }

    /** Pay one pip from floating mana: a colour of mask if one fits, else any floating mana that pays something. */
    private static void fromPool(forge.gamemodes.match.input.InputPayMana input, int mask, Runnable flush) {
        Object mc = AutoPay.field(input, "manaCost"), pl = AutoPay.field(input, "player");
        if (!(mc instanceof ManaCostBeingPaid cost) || !(pl instanceof Player player) || cost.isPaid()) return;
        for (int pass = 0; pass < 2; pass++) {
            for (byte color : ManaAtom.MANATYPES) {
                if (pass == 0 && (mask & color) == 0) continue;
                if (player.getManaPool().getAmountOfColor(color) <= 0 || !cost.isAnyPartPayableWith(color, player.getManaPool())) continue;
                int before = cost.getConvertedManaCost();
                input.useManaFromPool(color);
                flush.run();
                if (cost.getConvertedManaCost() < before) return;
            }
        }
    }

    /** What is left after a plan ran: floating mana first, then fresh plans made of free sources (a few rounds). */
    private static void finish(forge.gamemodes.match.input.InputPayMana input, java.util.function.BooleanSupplier still, Runnable flush) {
        for (int round = 0; round < 12 && still.getAsBoolean(); round++) {
            Object mc = AutoPay.field(input, "manaCost"), pl = AutoPay.field(input, "player"), sp = AutoPay.field(input, "saPaidFor");
            if (!(mc instanceof ManaCostBeingPaid cost) || !(pl instanceof Player player) || !(sp instanceof SpellAbility sa) || cost.isPaid()) return;
            int before = cost.getConvertedManaCost();
            fromPool(input, 0, flush);
            if (cost.getConvertedManaCost() < before) continue;
            Result r = check(board(player), sa, player, new ManaCostBeingPaid(cost));
            if (r.verdict() != Verdict.YES) return;
            if (lifePays(cost, player) && r.plan() != null && r.plan().root.isEmpty()) { input.selectPlayer(player, null); flush.run(); if (cost.getConvertedManaCost() >= before) return; continue; }
            Opt next = null;
            for (Opt o : r.order()) if (!o.paid()) { next = o; break; }
            if (next == null) return;   // only filters left: leave it to the player (the prompt asks again)
            try {
                next.ability.setActivatingPlayer(player);
                if (!input.selectAbility(next.ability)) return;
            } catch (RuntimeException e) {
                System.err.println("[chainPay] " + next.card.getName() + ": " + e);
                return;
            }
            flush.run();
            if (cost.getConvertedManaCost() >= before && !cost.isPaid()) return;   // no progress: stop
        }
    }
}
