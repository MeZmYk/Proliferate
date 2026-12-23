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
        boolean aura;                 // added by an Aura on the land that is tapped (Market Festival), not by the land
        boolean asks;                 // and that Aura asks which colour (Fertile Ground; not Wild Growth or Utopia Sprawl)
        /** One mana that an Aura on this land adds. */
        static Unit byAura(Extra x, Card land) {
            int mask = x.mask();
            Unit u = new Unit(mask, x.snow(), null, null, land);
            u.aura = true;
            u.asks = Integer.bitCount(mask) > 1;
            return u;
        }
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
        boolean tapsAnother;   // the ability is another card's: this card is tapped to pay for it (Urza)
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
        final Map<Card, String> kept = new java.util.HashMap<>();   // 0.3.3 (PC-16): autoBoard left these out: why, for the player
        List<Unit> fromHand = null;   // 0.3.3 (ST-3): complete but for this mana, which cards in hand could make (Elvish Spirit Guide)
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

    /** One mana for a frame: made by opt (null: floating in the pool), of these types; aura: by an Aura on that land, asks: which asks its colour. */
    record Src(Opt opt, int mask, boolean aura, boolean asks) {}

    // ------------------------------------------------------------------ the board

    /** True when 2 life can pay a pip still owed: a Phyrexian one, or {B} with K'rrik, Son of Yawgmoth. */
    static boolean lifePays(ManaCostBeingPaid cost, Player p) {
        return cost.containsPhyrexianMana() || (p.hasKeyword("PayLifeInsteadOf:B") && cost.hasAnyKind(ManaAtom.BLACK));
    }

    /**
     * Something in play changes what tapping for mana makes: +1 = adds or multiplies, 2 = may make less or other mana.
     * 0.3.3 (PC-8: an opponent's Mirari's Wake kept your turn from ending): only when it applies to this player tapping one of
     * these sources. ManaAdded too (B-40: Caged Sun: a castable Grave Titan was a flat "not enough mana").
     */
    private static int manaChangers(Player p, java.util.Collection<Card> sources) {
        int r = 0;
        for (Card c : p.getGame().getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES)) {
            for (forge.game.trigger.Trigger t : c.getTriggers()) {
                boolean taps = t.getMode() == forge.game.trigger.TriggerType.TapsForMana;
                if (!taps && t.getMode() != forge.game.trigger.TriggerType.ManaAdded) continue;
                if (worksHere(c, t) && auraMana(c, t).isEmpty() && applies(t, p, sources, taps ? "ValidCard" : "ValidSource", taps ? "Activator" : "Player")) r |= 1;
            }
            for (forge.game.replacement.ReplacementEffect re : c.getReplacementEffects()) if (re.getMode() == forge.game.replacement.ReplacementType.ProduceMana && worksHere(c, re)
                    && applies(re, p, sources, "ValidCard", "ValidPlayer", "ValidActivator"))
                r |= re.getOverridingAbility() != null && re.getOverridingAbility().hasParam("ReplaceAmount") ? 1 : 2;
        }
        return r;
    }

    /** Its player rules fit p, and its card rule fits one of these sources (true on any doubt). */
    private static boolean applies(forge.game.TriggerReplacementBase t, Player p, java.util.Collection<Card> sources, String cardRule, String... playerRules) {
        try {
            for (String r : playerRules) if (!t.matchesValidParam(r, p)) return false;
            for (Card c : sources) if (t.matchesValidParam(cardRule, c)) return true;
            return false;
        } catch (RuntimeException e) {
            return true;
        }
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
     * tapped for mana, add more mana": the masks of that extra mana, one per mana, so the board can count it; empty when the
     * trigger is anything else (then it stays "not modelled"). A-87: amounts above one (Overgrowth, Market Festival), "in any
     * combination of colors", and Dawn's Reflection's "EnchantedBy".
     */
    static List<Integer> auraMana(Card aura, forge.game.trigger.Trigger t) {
        try {
            String land = t.getParam("ValidCard");
            if (!aura.isAura() || !("Card.AttachedBy".equals(land) || "Card.EnchantedBy".equals(land))) return List.of();
            SpellAbility ex = t.ensureAbility();
            if (ex == null || ex.getApi() != forge.game.ability.ApiType.Mana || ex.getSubAbility() != null) return List.of();
            String prod = ex.getParamOrDefault("Produced", "");
            int mask = prod.equals("Any") || prod.equals("Combo Any") ? forge.card.MagicColor.ALL_COLORS
                    : prod.equals("Chosen") ? (aura.hasChosenColor() ? forge.card.MagicColor.fromName(aura.getChosenColor()) & 0xFF : 0)
                    : prod.equals("C") ? COLORLESS : prod.matches("[WUBRG]") ? forge.card.MagicColor.fromName(prod) & 0xFF : 0;
            int n = AbilityUtils.calculateAmount(aura, ex.getParamOrDefault("Amount", "1"), ex);
            if (mask == 0 || n < 1 || (n > 1 && prod.equals("Any"))) return List.of();   // "N mana of any one color": not modelled
            return java.util.Collections.nCopies(n, mask);
        } catch (RuntimeException e) {
            return List.of();   // not modelled
        }
    }

    /** auraAdds as masks only. */
    static List<Integer> auraExtras(Card land) { return auraAdds(land).stream().map(Extra::mask).toList(); }

    /** One extra mana from an Aura: its types; snow: made by a snow Aura (0.3.3 review: Glittering Frost's can pay {S}, CR 107.4h). */
    record Extra(int mask, boolean snow) {}

    /** The extra mana Auras on this land add when it is tapped for mana (one entry per mana). */
    static List<Extra> auraAdds(Card land) {
        List<Extra> r = new ArrayList<>();
        if (!land.isLand()) return r;
        for (Card a : land.getEnchantedBy())
            for (forge.game.trigger.Trigger t : a.getTriggers())
                if (t.getMode() == forge.game.trigger.TriggerType.TapsForMana) for (int m : auraMana(a, t)) r.add(new Extra(m, a.isSnow()));
        return r;
    }

    /**
     * 0.3.3 (A-98: Urza, Lord High Artificer and Relic of Legends said "might not be enough mana" and had no Auto): "Tap an
     * untapped artifact you control: Add {U}" is one way to use each such artifact. True when ma is of that kind (its ways are
     * in out, by the card that is tapped).
     */
    private static boolean tapsAnother(Board b, Card c, SpellAbility ma, Map<Card, List<Opt>> out) {
        if (ma.getApi() != ApiType.Mana || ma.getSubAbility() != null || ma.getPayCosts() == null) return false;
        List<CostPart> parts = ma.getPayCosts().getCostParts();
        if (parts.size() != 1 || !(parts.get(0) instanceof forge.game.cost.CostTapType tap) || !"1".equals(tap.getAmount())) return false;
        String type = tap.getType();
        if (type.contains("OriginalHost") || type.contains("sharesCreatureTypeWith") || type.contains("withTotalPower")) return false;
        ma.setActivatingPlayer(b.player);
        if (!ma.getRestrictions().canPlay(c, ma) || !ma.checkRestrictions(c, b.player)) return true;
        List<Unit> made = output(b, c, ma);
        if (made == null || (made.size() > 1 && oneColour(ma))) return false;
        if (made.isEmpty()) return true;
        for (Card t : forge.game.card.CardLists.getValidCards(b.player.getCardsIn(ZoneType.Battlefield), type.split(";"), b.player, c, ma)) {
            if (!forge.game.card.CardPredicates.CAN_TAP.test(t)) continue;
            List<Unit> units = new ArrayList<>();
            for (Unit u : made) units.add(new Unit(u.mask, u.snow, u.part, null, c));
            Opt o = new Opt(t, ma, List.of(), units, 0);
            o.tapsAnother = true;
            out.computeIfAbsent(t, k -> new ArrayList<>()).add(o);
        }
        return true;
    }

    /**
     * 0.3.3 (PC-11, B-29: Nykthos and Nyx Lotus: no Auto, "might not be enough mana"): "{2}, {T}: Choose a color. Add mana of
     * that color equal to your devotion to it": one way per colour, with the amount read for that colour. True when ma is of
     * that kind. extras: what Auras on it add (0.3.3 review: Nykthos under Wild Growth was a sure no with one {G} too little).
     */
    private static boolean choosesColour(Board b, Card c, SpellAbility ma, List<Extra> extras, List<Opt> opts) {
        SpellAbility make = ma.getSubAbility();
        if (ma.getApi() != ApiType.ChooseColor || make == null || make.getApi() != ApiType.Mana || !"Chosen".equals(make.getParam("Produced"))) return false;
        for (String no : new String[] { "Choices", "ColorsFrom", "Exclude", "ExcludeColorsFrom", "TwoColors", "OrColors", "UpTo", "Random", "Defined" }) if (ma.hasParam(no)) return false;
        if (ma.hasParam("UnlessCost") || make.hasParam("UnlessCost") || make.hasParam("RestrictValid")) return false;
        for (SpellAbility s = make.getSubAbility(); s != null; s = s.getSubAbility()) if (s.getApi() != ApiType.Cleanup) return false;
        String amount = make.getParamOrDefault("Amount", "1");
        String count = make.hasSVar(amount) ? make.getSVar(amount) : c.hasSVar(amount) ? c.getSVar(amount) : amount;
        if (!count.matches("\\d+|Count\\$Devotion\\.Chosen")) return false;
        ma.setActivatingPlayer(b.player);
        make.setActivatingPlayer(b.player);
        if (!usable(b.player, c, ma)) return true;
        List<Req> pay = costOf(b, ma);
        if (pay == null) return true;   // costOf said why
        for (byte col : forge.card.MagicColor.WUBRG) {
            int n = AbilityUtils.calculateAmount(c, count.replace("Chosen", forge.card.MagicColor.toShortString(col)), make);
            List<Unit> units = new ArrayList<>();
            for (int i = 0; i < n; i++) units.add(new Unit(col & 0xFF, c.isSnow(), null, null, c));
            for (Extra x : extras) units.add(Unit.byAura(x, c));
            if (n > 0) opts.add(new Opt(c, ma, pay, units, 0));
        }
        return true;
    }

    /** A109: tapping this makes no mana at all now (Command Tower or Arcane Signet with a colourless commander, Exotic Orchard alone). */
    static boolean makesNothing(SpellAbility ma, Player p) {
        try {
            if (ma.getSubAbility() != null) return false;
            ma.setActivatingPlayer(p);
            if (ma.getApi() == ApiType.ManaReflected) return CardUtil.getReflectableManaColors(ma).isEmpty();
            AbilityManaPart m = ma.getManaPart();
            return ma.getApi() == ApiType.Mana && m != null && m.isComboMana() && m.getComboColors(ma).isBlank();
        } catch (RuntimeException e) {
            return false;
        }
    }

    static Board board(Player player) { return board(player, null); }

    /** The same without the mana of this card (fb-0178: what is left once Vivi Ornitier made hers). */
    static Board board(Player player, Card except) {
        Board b = new Board(player);
        try {
            for (Mana m : player.getManaPool()) b.pool.add(new Unit(m.isColorless() ? COLORLESS : (m.getColor() & 0xFF), m.isSnow(), null, m, m.getSourceCard()));
            Map<Card, List<Opt>> tapped = new java.util.LinkedHashMap<>();
            for (Card c : player.getCardsIn(ZoneType.Battlefield)) {
                if (c == except || c.getManaAbilities().isEmpty()) continue;
                List<Opt> opts = new ArrayList<>();
                List<Extra> extras = auraAdds(c);
                for (SpellAbility ma : c.getManaAbilities()) {
                    if (tapsAnother(b, c, ma, tapped) || choosesColour(b, c, ma, extras, opts)) continue;
                    Opt o = opt(b, c, ma);
                    if (o == null || o.out.isEmpty()) continue;
                    int own = o.out.size();
                    if (!extras.isEmpty() && ma.getPayCosts() != null && ma.getPayCosts().hasTapCost()) {
                        List<Unit> more = new ArrayList<>(o.out);
                        for (Extra x : extras) more.add(Unit.byAura(x, c));
                        o = new Opt(c, ma, o.cost, more, o.life);
                    }
                    // 0.3.1 soak: "Add three mana of any ONE color" (Produced$ Any with an Amount; a reflected amount too)
                    // is N mana of a single colour, not N independent any-colour units (one Forest was taken to pay {B}{G}):
                    // one alternative per colour, each N mana of that colour (a card is used once, so they exclude each other)
                    // 0.3.3 (White Knight looked payable with City of Brass and Wild Growth, whose mana is always {G}): the mana
                    // an Aura adds has its own colour
                    if (own > 1 && oneColour(ma)) {
                        int mask = o.out.get(0).mask;
                        for (int bit = 1; bit <= mask; bit <<= 1) {
                            if ((mask & bit) == 0) continue;
                            List<Unit> same = new ArrayList<>();
                            for (Unit u : o.out.subList(0, own)) same.add(new Unit(bit, u.snow, u.part, null, c));
                            same.addAll(o.out.subList(own, o.out.size()));
                            opts.add(new Opt(c, ma, o.cost, same, o.life));
                        }
                        continue;
                    }
                    opts.add(o);
                }
                if (!opts.isEmpty()) b.byCard.put(c, opts);
            }
            for (Map.Entry<Card, List<Opt>> e : tapped.entrySet()) b.byCard.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).addAll(e.getValue());
            // 0.3.3 (hunt batch 1 #10): what changes the mana of a tapped permanent only matters when one can be tapped
            int changers = b.byCard.isEmpty() ? 0 : manaChangers(player, b.byCard.keySet());
            if (changers != 0) b.complete = false;
            b.unsureYes = (changers & 2) != 0;
            if (b.complete && hidesMana(player, b)) b.complete = false;
            // mana from cards in hand (Simian Spirit Guide, Elvish Spirit Guide) or the command zone is not modelled
            // (a land in hand has mana abilities too, but they work only on the battlefield: those don't count)
            for (Card c : player.getCardsIn(List.of(ZoneType.Hand, ZoneType.Command)))
                for (SpellAbility ma : c.getManaAbilities()) {
                    ZoneType z = ma.getRestrictions() == null ? null : ma.getRestrictions().getZone();
                    if (z != ZoneType.Hand && z != ZoneType.Command) continue;
                    // 0.3.3 (ST-3: tapped out with Murder and an Elvish Spirit Guide in hand: five questions a turn): one mana of
                    // one kind is remembered, so "even with it, no" stays a sure no (see check)
                    String makes = ma.getApi() == ApiType.Mana && ma.getSubAbility() == null && "1".equals(ma.getParamOrDefault("Amount", "1")) ? ma.getParamOrDefault("Produced", "") : "";
                    if (z == ZoneType.Hand && makes.matches("[WUBRGC]") && b.complete) {
                        if (b.fromHand == null) b.fromHand = new ArrayList<>();
                        b.fromHand.add(new Unit(makes.equals("C") ? COLORLESS : forge.card.MagicColor.fromName(makes) & 0xFF, false, null, null, c));
                    } else b.complete = false;
                }
            if (!b.complete) b.fromHand = null;
            else if (b.fromHand != null) b.complete = false;
            // abilities that cost life: usable only if the player can pay all of them together (else not modelled)
            if (b.lifeCosts > 0 && !player.canPayLife(b.lifeCosts, false, null)) {
                b.complete = false;
                b.fromHand = null;
                for (List<Opt> l : b.byCard.values()) l.removeIf(o -> o.life > 0);
                b.byCard.values().removeIf(List::isEmpty);
            }
        } catch (RuntimeException e) {
            b.complete = false;
            b.fromHand = null;
        }
        return b;
    }

    /**
     * 0.3.3 (review of the filter lands, K-16, K-17, K-19, K-20: a card you could pay for was a sure no, and your turn ended): is
     * there more mana on this board than its cards show? Then nothing is a sure no. Not counted, only noticed:
     * K-16: K'rrik pays the {B} of a filter land's own cost with life (Sunken Ruins and Twilight Mire make four);
     * K-17: a mana ability that costs less (Blossoming Tortoise with Cabal Coffers, Training Grounds);
     * K-19: a source that sacrifices itself, and a trigger of yours that answers it (Pitiless Plunderer with Eldrazi Spawn);
     * K-20: mana that counts or exiles your graveyard, next to a source that goes there (Crypt of Agadeem with Blood Pet).
     */
    private static boolean hidesMana(Player p, Board b) {
        boolean life = p.hasKeyword("PayLifeInsteadOf:B") && p.canPayLife(2, false, null);
        List<Card> eaten = new ArrayList<>();
        for (Map.Entry<Card, List<Opt>> e : b.byCard.entrySet())
            for (Opt o : e.getValue()) {
                if (life && o.cost.stream().anyMatch(r -> !r.generic() && (r.mask() & ManaAtom.BLACK) != 0)) return true;
                if (o.paid() && costsLess(p, o)) return true;
                if (eatsItself(List.of(o)) && !eaten.contains(e.getKey())) eaten.add(e.getKey());
            }
        if (eaten.isEmpty()) return false;
        for (Card c : p.getCardsIn(ZoneType.Battlefield))
            for (SpellAbility ma : c.getManaAbilities()) {
                if (c.isTapped() && ma.getPayCosts() != null && ma.getPayCosts().hasTapCost()) continue;
                // (a token never stays in the graveyard: Treasures don't count)
                if (reads(ma, "Grave|Yard|Threshold|Delirium") && eaten.stream().anyMatch(x -> x != c && !x.isToken())) return true;
            }
        for (Card c : p.getGame().getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES)) {
            if (c.getController() != p) continue;
            for (forge.game.trigger.Trigger t : c.getTriggers())
                if (worksHere(c, t) && eaten.stream().anyMatch(x -> answers(t, p, x)) && maybeMana(p, t)) return true;
        }
        return false;
    }

    /** Could a discount for activated abilities apply to this way's own cost? (Heartstone never makes it less than one mana.) */
    private static boolean costsLess(Player p, Opt o) {
        if (o.ability.hasParam("ReduceCost")) return true;
        for (Card c : p.getGame().getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES))
            for (StaticAbility st : c.getStaticAbilities()) {
                if (!st.checkMode(forge.game.staticability.StaticAbilityMode.ReduceCost) || "Spell".equals(st.getParam("Type")) || !st.checkConditions()) continue;
                if (!st.matchesValidParam("ValidCard", o.ability.getHostCard()) || !st.matchesValidParam("ValidSpell", o.ability) || !st.matchesValidParam("Activator", p)) continue;
                String min = st.getParamOrDefault("MinMana", "0");
                if (!min.matches("\\d+") || (o.cost.size() > Integer.parseInt(min) && (st.hasParam("Color") || o.cost.stream().anyMatch(Req::generic)))) return true;
            }
        return false;
    }

    /** Does this mana ability (its cost, amount or condition) read such a thing? */
    private static boolean reads(SpellAbility ma, String what) {
        for (SpellAbility s = ma; s != null; s = s.getSubAbility())
            for (Map.Entry<String, String> e : s.getMapParams().entrySet()) {
                if (e.getKey().endsWith("Description")) continue;
                if (java.util.regex.Pattern.compile(what).matcher(e.getValue() + " " + s.getSVar(e.getValue())).find()) return true;
            }
        return false;
    }

    /** Does this trigger answer that very card being sacrificed? (Blood Artist: a creature, not a Treasure.) */
    private static boolean answers(forge.game.trigger.Trigger t, Player p, Card x) {
        switch (t.getMode()) {
            case Sacrificed, SacrificedOnce:
                return applies(t, p, List.of(x), "ValidCard", "ValidPlayer");
            case ChangesZone, ChangesZoneAll:
                return t.getParamOrDefault("Origin", "Any").matches(".*(Any|Battlefield).*") && t.getParamOrDefault("Destination", "Any").matches(".*(Any|Graveyard).*")
                        && applies(t, p, List.of(x), t.getMode() == forge.game.trigger.TriggerType.ChangesZone ? "ValidCard" : "ValidCards");
            default:
                return false;
        }
    }

    /** False when all it does is life, damage, cards or +1/+1 counters: no mana (Blood Artist, Chromatic Star, Korvold). True on any doubt. */
    private static boolean maybeMana(Player p, forge.game.trigger.Trigger t) {
        try {
            for (SpellAbility s = t.ensureAbility(); s != null; s = s.getSubAbility()) {
                ApiType a = s.getApi();
                if (a == ApiType.LoseLife || a == ApiType.GainLife || a == ApiType.DealDamage || a == ApiType.Draw || a == ApiType.Cleanup) continue;
                if (a != ApiType.PutCounter || !"P1P1".equals(s.getParam("CounterType"))) return true;
                for (Card c : p.getCardsIn(ZoneType.Battlefield)) for (SpellAbility ma : c.getManaAbilities()) if (reads(ma, "Power|Counter")) return true;
            }
            return t.ensureAbility() == null;
        } catch (RuntimeException e) {
            return true;
        }
    }

    private static boolean usable(Player p, Card c, SpellAbility ma) {
        try {
            return ma.getRestrictions().canPlay(c, ma) && ma.checkRestrictions(c, p) && CostPayment.canPayAdditionalCosts(ma.getPayCosts(), ma, false);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** The mana in a "{2}, {T}" cost; null (and the board isn't complete) when there is anything else in it. */
    private static List<Req> costOf(Board b, SpellAbility ma) {
        List<Req> pay = new ArrayList<>();
        boolean taps = false;
        for (CostPart part : ma.getPayCosts().getCostParts()) {
            if (part instanceof CostTap) { taps = true; continue; }
            if (!(part instanceof CostPartMana pm) || pm.getMana() == null || pm.getMana().countX() > 0) { b.complete = false; return null; }
            for (ManaCostShard sh : pm.getMana()) {
                Req r = req(sh, false);
                if (r == null) { b.complete = false; return null; }
                pay.add(r);
            }
            for (int i = 0; i < pm.getMana().getGenericCost(); i++) pay.add(new Req(true, 0, false, false));
        }
        if (!taps) { b.complete = false; return null; }
        return pay;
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
                // 0.3.3 (review, K-18: Bottomless Vault with four storage counters and a Swamp: a five-drop was a sure no): how many
                // counters come off is asked while paying, so what it makes can't be told; without counters it makes nothing
                if (part instanceof forge.game.cost.CostRemoveCounter rc && part.convertAmount() == null) {
                    if (rc.counter == null || c.getCounters(rc.counter) > 0) b.complete = false;
                    return null;
                }
            } else {
                b.complete = false;   // tap another permanent, discard, exile...: not modelled
                return null;
            }
        }
        if (!once) { b.complete = false; return null; }   // repeatable (no tap, no sacrifice): not modelled
        List<Unit> out = reads(ma, "xPaid") ? null : output(b, c, ma);   // (K-18)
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
            if (sa.getPayCosts() == null || (!board.complete && board.fromHand == null)) return null;
            // 0.3.3 (PC-6: two Treasures, Fatal Grudge and an Elvish Spirit Guide glowed, then failed): its mana counts as floating
            if (!board.complete) board = handFloating(board, sa);
            for (forge.game.cost.CostPart part : sa.getPayCosts().getCostParts()) {
                if (!(part instanceof forge.game.cost.CostSacrifice sac) || sac.payCostFromSource()) continue;
                int n = sac.getAbilityAmount(sa);
                List<Card> can = forge.game.card.CardLists.getValidCards(player.getCardsIn(ZoneType.Battlefield),
                        sac.getType().split(";"), player, sa.getHostCard(), sa);
                if (can.isEmpty() || can.size() < n) continue;
                // 0.3.3 (hunt batch 1 #4: Natural Order with Llanowar Elves, Crop Rotation with one Forest said "Not enough
                // mana"): mana abilities come before costs (CR 601.2g, 601.2h), so a source that only taps can make its mana and
                // still be sacrificed; only one whose mana ability sacrifices or exiles itself (a Treasure) is gone either way
                List<Card> gone = new ArrayList<>();
                for (Card c : can) if (board.byCard.containsKey(c) && eatsItself(board.byCard.get(c))) gone.add(c);
                // 0.3.3 (PC-6, PC-17: Deadly Dispute with two Treasures, Costly Plunder with a Treasure and a Lotus Petal, glowed
                // and then failed): with more to sacrifice than the cost needs, some of these must still be left for it: each
                // way to leave them out is tried
                int keep = n - (can.size() - gone.size());
                if (keep > 0 && !payableKeeping(board, sa, player, gone, 0, keep, new ArrayList<>(), new java.util.HashSet<>())) return Verdict.NO;
            }
        } catch (RuntimeException e) {
            // no opinion
        }
        return null;
    }

    /** Can the cost still be paid (or can't it be told) with `keep` more of these sources left unused? */
    private static boolean payableKeeping(Board board, SpellAbility sa, Player player, List<Card> from, int i, int keep, List<Card> kept, java.util.Set<String> tried) {
        if (keep == 0) {
            StringBuilder key = new StringBuilder();
            for (Card c : kept) key.append(c.getName()).append('|');
            if (!tried.add(key.toString())) return false;   // the same names again
            if (tried.size() > 100) return true;   // too many to tell
            Board without = board;
            for (Card c : kept) without = without(without, c);
            return check(without, sa, player, null, true).verdict() != Verdict.NO;
        }
        for (int k = i; k <= from.size() - keep; k++) {
            kept.add(from.get(k));
            boolean ok = payableKeeping(board, sa, player, from, k + 1, keep - 1, kept, tried);
            kept.remove(kept.size() - 1);
            if (ok) return true;
        }
        return false;
    }

    static Result check(Board board, SpellAbility sa, Player player, ManaCostBeingPaid cost) {
        Result r = check(board, sa, player, cost == null || board.fromHand == null ? cost : new ManaCostBeingPaid(cost), false);
        if (r.verdict() != Verdict.UNKNOWN || board.fromHand == null) return r;
        Result all = check(handFloating(board, sa), sa, player, cost, false);   // 0.3.3 (ST-3): still no means surely no
        return all.verdict() == Verdict.NO ? all : r;
    }

    /** The board as if the mana cards in hand could make (Spirit Guides, not the card being cast) were floating. */
    private static Board handFloating(Board board, SpellAbility sa) {
        Board with = without(board, null);
        with.complete = true;
        for (Unit u : board.fromHand) if (u.card != sa.getHostCard()) with.pool.add(u);
        return with;
    }

    /** Could something you sacrifice for a cost make mana by it (Pitiless Plunderer, a creature that leaves a Treasure)? True on any doubt. */
    private static boolean sacrificeMakesMana(Player p) {
        for (Card c : p.getGame().getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES))
            for (forge.game.trigger.Trigger t : c.getTriggers()) {
                if (c.getController() != p || !worksHere(c, t)) continue;
                for (Card x : p.getCardsIn(ZoneType.Battlefield)) if (answers(t, p, x) && maybeMana(p, t)) return true;
            }
        return false;
    }

    /** Could paying this part make mana? A sacrifice: see above; exile, return, tap: a trigger of yours on that kind of move; anything else: true. */
    private static boolean payingMakesMana(Player p, CostPart part) {
        if (part instanceof CostSacrifice) return sacrificeMakesMana(p);
        String n = part.getClass().getSimpleName();
        boolean taps = n.equals("CostTapType");
        if (!taps && !n.equals("CostReturn") && !n.equals("CostExile")) return true;
        for (Card c : p.getGame().getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES))
            for (forge.game.trigger.Trigger t : c.getTriggers()) {
                String mode = String.valueOf(t.getMode());
                boolean moves = taps ? mode.startsWith("Tap") && t.getMode() != forge.game.trigger.TriggerType.TapsForMana
                        : (mode.startsWith("ChangesZone") && !"Battlefield".equals(t.getParam("Destination"))) || mode.startsWith("Exile");
                if (moves && c.getController() == p && worksHere(c, t) && maybeMana(p, t)) return true;
            }
        return false;
    }

    /** The same board without one card's mana (an Offering's sacrifice can't pay for its own spell). */
    static Board without(Board board, Card gone) {
        Board b = new Board(board.player);
        b.complete = board.complete; b.unsureYes = board.unsureYes; b.lifeCosts = board.lifeCosts;
        b.pool.addAll(board.pool);
        for (Map.Entry<Card, List<Opt>> e : board.byCard.entrySet()) {
            if (e.getKey() == gone) continue;
            // 0.3.3 (CA-19, review: Elder Deep-Fiend with Urza and three artifacts looked payable, though Urza was the one to
            // sacrifice): an ability of the missing card that taps other cards is kept under those cards, and goes with it
            List<Opt> left = e.getValue();
            if (gone != null && left.stream().anyMatch(o -> tapsFor(o, gone))) left = new ArrayList<>(left.stream().filter(o -> !tapsFor(o, gone)).toList());
            if (!left.isEmpty()) b.byCard.put(e.getKey(), left);
        }
        return b;
    }

    /**
     * The board when this card makes its mana first and is sacrificed after it; null when that gives nothing more than
     * without(board, c). What makes mana by sacrificing the card itself (Blood Pet) is left out: the card is gone then.
     */
    static Board tappedFirst(Board board, Card c) {
        List<Opt> own = board.byCard.getOrDefault(c, List.of()), keep = own.stream().filter(o -> !eatsItself(List.of(o))).toList();
        if (keep.isEmpty() && board.byCard.values().stream().noneMatch(l -> l.stream().anyMatch(o -> tapsFor(o, c)))) return null;
        if (keep.size() == own.size()) return board;
        Board b = without(board, null);
        if (keep.isEmpty()) b.byCard.remove(c); else b.byCard.put(c, new ArrayList<>(keep));
        return b;
    }

    /** This way to make mana is an ability of `host` that taps another card (Urza, Springleaf Drum). */
    static boolean tapsFor(Opt o, Card host) { return o.tapsAnother && o.ability != null && o.ability.getHostCard() == host; }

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
            if (cost == null) {
                if (sa.isEmerge()) return StackCost.emerge(board, sa, player);   // 0.3.3 (CA-19)
                cost = StackCost.cost(sa, player, 0);   // 0.3.3: as it will be once cast (PC-10f, CO-4)
                StackCost.release(sa);
            }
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
                    // 0.3.3 (Village Rites with a creature and only a Forest untapped: five questions a turn): what isn't there with every
                    // source counted, the ones to sacrifice, exile, return or tap too, isn't there without them. Never sure when paying
                    // that can itself make mana (untapping a land) or a cheaper cost
                    if (!noSource && (payingMakesMana(player, part) || StackCost.mayCostLess(sa, player))) return Result.UNKNOWN;
                    setAside = true;
                }
            }
            // more ways to pay than mana (emerge is an option of its own: StackCost.emerge), 0.3.3: only with something there to
            // convoke, improvise or delve with (delve: a source used for mana may go to the graveyard and be delved, Lotus Petal).
            // What they can add is counted below
            boolean delve = host != null && sa.isSpell() && host.hasKeyword(Keyword.DELVE);
            boolean help = delve && !noSource || (host != null && sa.isSpell() && (delve || host.hasKeyword(Keyword.CONVOKE)
                    || host.hasKeyword(Keyword.IMPROVISE)) && canHelpPay(host, player));
            if (help && (host.hasKeyword(Keyword.ASSIST) || StackCost.mayCostLessBesides(sa, player))) exhaustive = false;
            StaticAbility may = sa.getMayPlay();
            boolean anyType = may != null && (may.hasParam("MayPlayIgnoreColor") || may.hasParam("MayPlayIgnoreType"));
            // the pips; {2/W} is either its colour or two generic: each combination is tried (at most 16)
            List<Req> reqs = new ArrayList<>();
            List<Req> or2 = new ArrayList<>();
            for (ManaCostShard s : cost.getUnpaidShards()) {
                if (s == ManaCostShard.X || s == ManaCostShard.COLORED_X) continue;   // X as Forge's own test: 0 when not chosen
                if (s.isOr2Generic()) {
                    Req r = req(s, anyType);
                    if (r == null) return Result.UNKNOWN;
                    // 0.3.3 (PC-10a: K'rrik with Beseech the Queen was never offered): life pays the {B} of {2/B} too
                    if (!r.generic() && (r.mask() & ManaAtom.BLACK) != 0 && player.hasKeyword("PayLifeInsteadOf:B")) r = new Req(false, r.mask(), r.snow(), true);
                    or2.add(r);
                    continue;
                }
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
            // creatures and artifacts already counted as convoke, improvise, waterbend or harmonize help can't be tapped again
            boolean helping = host != null && !host.isInZone(ZoneType.Stack) && ((sa.isSpell() && (host.hasKeyword(Keyword.CONVOKE)
                    || host.hasKeyword(Keyword.IMPROVISE))) || sa.isHarmonize() || (sa.getMaxWaterbend() != null && sa.getMaxWaterbend() > 0));
            for (Map.Entry<Card, List<Opt>> e : board.byCard.entrySet()) {
                if (hostCost && e.getKey() == host) continue;
                List<Opt> l = e.getValue();
                if (helping && l.stream().anyMatch(o -> o.tapsAnother)) {
                    exhaustive = false;
                    l = new ArrayList<>(l);
                    l.removeIf(o -> o.tapsAnother);
                    if (l.isEmpty()) continue;
                }
                cards.add(l);
            }
            int paidCards = 0;   // PC-11: a free way matters to another card's cost only (Nykthos alone can't pay for itself)
            for (List<Opt> l : cards) if (l.stream().anyMatch(Opt::paid)) paidCards++;
            for (List<Opt> l : cards) {   // a card with a free and a paid way (Mystic Gate): its free way can't pay a filter here
                boolean free = false, paidWay = false;
                for (Opt o : l) { if (o.paid()) paidWay = true; else free = true; }
                if (free && paidWay && paidCards > 1) exhaustive = false;
                // 0.3.3 (review: Fetid Heath under Fertile Ground, a Swamp too through Urborg: a sure no for Putrid Leech): of
                // several free ways that make more than one mana each, only one is looked at beside a paid way (feasible)
                if (free && paidWay && Search.merge(l.stream().filter(o -> !o.paid()).toList()) == null) exhaustive = false;
            }
            Result r = search(board, sa, player, cards, reqs, or2);
            if (r.verdict() == Verdict.YES) return setAside ? Result.UNKNOWN : r;
            // 0.3.3 (review: with two Mystic Gates an eight-drop on turn 3 was "can't tell", and stopped both main phases every turn):
            // not every way was looked at, but even the most mana there is can't be enough
            boolean limit = false;
            if (r.verdict() == Verdict.UNKNOWN || !exhaustive) {
                if (!board.complete || symbols(reqs) + symbols(or2) <= most(board, cards) || StackCost.mayCostLess(sa, player)) return Result.UNKNOWN;
                r = new Result(Verdict.NO, List.of());
                limit = true;
            }
            // 0.3.3 (Stoke the Flames with a Forest and two green creatures: no red anywhere): sure only when it can't be paid with
            // every untapped creature (artifact) as one more mana of its colours either, on top of the mana it makes. Delve pays
            // generic mana only: all of it, however full the graveyard is or gets (Murderous Cut without a black source)
            if (help && !limit) {
                Board more = without(board, null);
                for (Card c : player.getCardsIn(ZoneType.Battlefield)) {
                    if (c.isTapped()) continue;
                    boolean convokes = host.hasKeyword(Keyword.CONVOKE) && c.isCreature();
                    if (convokes || (host.hasKeyword(Keyword.IMPROVISE) && c.isArtifact()))
                        more.pool.add(new Unit(COLORLESS | (convokes ? c.getColor().getColor() : 0), false, null, null, null));
                }
                List<Req> rest = delve ? reqs.stream().filter(q -> !q.generic() || q.snow()).toList() : reqs;
                if (search(more, sa, player, cards, rest, delve ? List.of() : or2).verdict() != Verdict.NO) return Result.UNKNOWN;
            }
            // 0.3.3 (CA-10): Assist: another person may pay the generic part, as much as their mana allows
            if (host != null && sa.isSpell() && !host.isInZone(ZoneType.Stack) && host.hasKeyword(Keyword.ASSIST)) {
                int theirs = StackCost.friendsMana(player);
                List<Req> less = new ArrayList<>(reqs);
                for (int i = less.size() - 1; i >= 0 && theirs > 0; i--) if (less.get(i).generic() && !less.get(i).snow()) { less.remove(i); theirs--; }
                if (less.size() < reqs.size() && (limit ? symbols(less) + symbols(or2) <= most(board, cards) : search(board, sa, player, cards, less, or2).verdict() != Verdict.NO)) return Result.UNKNOWN;
            }
            return r;
        } catch (RuntimeException e) {
            return Result.UNKNOWN;
        }
    }

    /**
     * An upper limit of the mana these cards and the pool can give a spell, colours not looked at: for each card its best way,
     * less the mana that way costs (whatever pays it isn't left for the spell: a Mystic Gate turns one mana into two, so it adds
     * one). A card that can be used without tapping it (Blood Pet) may be tapped first: all its ways count.
     */
    private static int most(Board board, List<List<Opt>> cards) {
        int total = board.pool.size();
        for (List<Opt> l : cards) {
            int best = 0, all = 0;
            boolean twice = false;
            for (Opt o : l) {
                int net = o.out.size() - symbols(o.cost);
                best = Math.max(best, net);
                all += Math.max(0, net);
                twice |= !o.tapsAnother && (o.ability == null || o.ability.getPayCosts() == null || !o.ability.getPayCosts().hasTapCost());
            }
            total += twice ? all : best;
        }
        return total;
    }

    /** How many mana these symbols take at least: a Phyrexian one may be paid with life, {2/W} with one mana. */
    private static int symbols(List<Req> reqs) {
        int n = 0;
        for (Req r : reqs) if (!r.phyrexian()) n++;
        return n;
    }

    /** How many searches ran so far: tests count them, since time depends on the machine. */
    static volatile int searches;

    /** The search itself: YES with a plan, NO, or UNKNOWN past the cap. Each {2/W} is tried as its colour and as two generic. */
    private static Result search(Board board, SpellAbility sa, Player player, List<List<Opt>> cards, List<Req> reqs, List<Req> or2) {
        searches++;
        Search s = new Search(player, sa, board.pool, cards);
        for (int combo = 0; combo < (1 << or2.size()); combo++) {
            List<Req> all = new ArrayList<>(reqs);
            for (int i = 0; i < or2.size(); i++) {
                if ((combo & (1 << i)) != 0) all.add(or2.get(i));
                else { all.add(new Req(true, 0, false, false)); all.add(new Req(true, 0, false, false)); }
            }
            List<Opt> plan = s.run(all);
            if (plan != null) return new Result(Verdict.YES, plan, s.plan);
            if (s.capped) return Result.UNKNOWN;
        }
        return new Result(Verdict.NO, List.of());
    }

    /**
     * 0.3.4 (fb-0176: with Peri Brown's convoke, creatures enough and too few lands, the card only said "Might not be enough
     * mana"): can this spell, not cast yet, be paid with X = x when creatures (convoke) or artifacts (improvise) help? The
     * keyword may be its own or one it gets on the stack. Each such permanent is one more way to use that card: its own mana or
     * one mana of its colours (improvise: generic only), never both, so true is a real payment. Only for a cost that is all mana.
     */
    static boolean paidWithHelp(Board[] board, SpellAbility sa, Player player, int x) {
        try {
            Card host = sa.getHostCard();
            if (!ENABLED || host == null || !sa.isSpell() || host.isInZone(ZoneType.Stack) || sa.isEmerge() || sa.isOffering() || sa.isHarmonize()
                    || sa.getPayCosts() == null || (sa.getMaxWaterbend() != null && sa.getMaxWaterbend() > 0)) return false;
            boolean convoke = host.hasKeyword(Keyword.CONVOKE), improvise = host.hasKeyword(Keyword.IMPROVISE);
            for (String g : StackCost.grantsOnStack(sa, player)) {
                convoke |= g.startsWith("Convoke\u0000");
                improvise |= g.startsWith("Improvise\u0000");
            }
            if (!convoke && !improvise) return false;
            for (CostPart part : sa.getPayCosts().getCostParts()) if (!(part instanceof CostPartMana)) return false;
            if (!CastQuestions.withEachMode(sa, player).isEmpty()) return false;   // Spree: a mode's price comes on top
            // the whole cost: Forge's test would already take off the creatures it would tap, by its own guess
            ManaCostBeingPaid[] cost = { null };
            player.runWithController(() -> cost[0] = StackCost.cost(sa, player, x), new forge.ai.PlayerControllerAi(player.getGame(), player, player.getOriginalLobbyPlayer()) {
                @Override
                public Map<Card, ManaCostShard> chooseCardsForConvokeOrImprovise(SpellAbility s, forge.card.mana.ManaCost mana, forge.game.card.CardCollectionView untapped,
                                                                                 boolean artifacts, boolean creatures, Integer most) {
                    return new HashMap<>();
                }
            });
            if (board[0] == null) board[0] = board(player);
            Board more = without(board[0], null);
            for (Card c : player.getCardsIn(ZoneType.Battlefield)) {
                boolean creature = convoke && c.isCreature();
                if (!creature && !(improvise && c.isArtifact()) || !forge.game.card.CardPredicates.CAN_TAP.test(c)) continue;
                List<Opt> ways = new ArrayList<>(more.byCard.getOrDefault(c, List.of()));
                ways.add(new Opt(c, null, List.of(), List.of(new Unit(creature ? c.getColor().getColor() : 0, false, null, null, c)), 0));
                more.byCard.put(c, ways);
            }
            return check(more, sa, player, cost[0]).verdict() == Verdict.YES;
        } catch (RuntimeException e) {
            return false;   // only a hint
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
                    Src src = new Src(u.mana != null ? null : owner.get(u), u.mask & cons.get(ci).mask() | (cons.get(ci).generic() ? u.mask : 0), u.aura, u.asks);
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

    /**
     * 0.3.3 (merge audit, PC-16: Twiddle on your only Treasure, and Auto sacrificed that Treasure for the {U}): the board for Auto's
     * plans. A target of the spell being paid for doesn't give itself up for mana; by hand you still may.
     */
    static Board autoBoard(Player player, SpellAbility sa) {
        Board b = board(player);
        List<SpellAbility> paid = new ArrayList<>(List.of(sa));
        // a Signet's own cost, opened by hand while a spell or ability is being paid for: what that one needs, too (its targets, and
        // what it sacrifices). A field of our engine patch: the bridge is compiled against the Forge jar as it was
        if (sa.isManaAbility() && AutoPay.field(player.getGame().getStack(), "paying") instanceof java.util.Collection<?> all)
            for (Object o : all) if (o instanceof SpellAbility outer && outer != sa && outer.getActivatingPlayer() == player) { paid.add(outer); keepForCost(b, outer, player); }
        for (SpellAbility p : paid) {
            Map<Card, String> keep = new java.util.LinkedHashMap<>();
            String byHand = " could pay this, so Auto leaves it alone. Tap it yourself if you want that.";
            if (p.isActivatedAbility() && p.getHostCard().isInPlay()) keep.put(p.getHostCard(), "Only " + p.getHostCard().getName() + " itself" + byHand);   // the card whose ability it is
            for (SpellAbility s = p; s != null; s = s.getSubAbility())
                if (s.usesTargeting()) for (Card t : s.getTargets().getTargetCards()) keep.put(t, "Only the " + (p.isSpell() ? "spell" : "ability") + "'s own target" + byHand);
            for (Card t : keep.keySet()) {
                List<Opt> l = b.byCard.get(t);
                if (l == null) continue;
                List<Opt> left = new ArrayList<>(l);
                left.removeIf(o -> eatsItself(List.of(o)));
                if (left.size() < l.size()) b.kept.put(t, keep.get(t));   // a target that only taps (Llanowar Elves) isn't left out
                if (left.isEmpty()) b.byCard.remove(t); else b.byCard.put(t, left);
            }
        }
        return b;
    }

    /** Leaves out as many of the Treasures and the like as this spell's own sacrifice still needs (Deadly Dispute with one Treasure). */
    private static void keepForCost(Board b, SpellAbility outer, Player player) {
        if (outer.getPayCosts() == null) return;
        for (CostPart part : outer.getPayCosts().getCostParts()) {
            if (!(part instanceof CostSacrifice sac) || sac.payCostFromSource() || "All".equals(sac.getAmount())) continue;
            var given = outer.getPaidList("Sacrificed", true);
            if (given != null && !given.isEmpty()) continue;   // that part is paid
            List<Card> can = forge.game.card.CardLists.getValidCards(player.getCardsIn(forge.game.zone.ZoneType.Battlefield), sac.getType().split(";"), player, outer.getHostCard(), outer);
            List<Card> gone = new ArrayList<>();
            for (Card c : can) if (eatsItself(b.byCard.get(c))) gone.add(c);
            int keep = sac.getAbilityAmount(outer) - (can.size() - gone.size());
            for (int i = 0; i < keep && i < gone.size(); i++) {
                b.byCard.remove(gone.get(i));
                b.kept.put(gone.get(i), "Only " + gone.get(i).getName() + " could pay this, and " + outer.getHostCard().getName() + " needs it for its own cost, so Auto leaves it alone.");
            }
        }
    }

    /** Auto can't pay the rest, but it could with a card it keeps (see autoBoard: the spell's own target): the words for that, or null. */
    static String onlyWithKept(forge.gamemodes.match.input.InputPayMana input) {
        try {
            if (!(AutoPay.field(input, "manaCost") instanceof ManaCostBeingPaid cost) || !(AutoPay.field(input, "saPaidFor") instanceof SpellAbility sa)
                    || !(AutoPay.field(input, "player") instanceof Player p) || cost.isPaid()) return null;
            Board auto = autoBoard(p, sa);
            if (auto.kept.isEmpty() || check(auto, sa, p, new ManaCostBeingPaid(cost)).verdict() != Verdict.NO) return null;
            Result all = check(board(p), sa, p, new ManaCostBeingPaid(cost));
            if (all.verdict() != Verdict.YES) return null;
            for (Opt o : AutoPlans.used(all)) if (auto.kept.containsKey(o.card) && eatsItself(List.of(o))) return auto.kept.get(o.card);
            return null;
        } catch (RuntimeException e) {
            return null;   // only a hint
        }
    }

    /**
     * 0.3.3 (A3): it isn't sure that the rest can't be paid by hand (Ashnod's Altar and only a creature Auto doesn't give up).
     * Asked of everything you have, not of autoBoard: what Auto leaves alone you may still use (review: Twiddle on Chromatic
     * Star with an Unknown Shores said "Not enough mana", but the Shores' {C} pays the Star's {1}). With Mycosynth Lattice ChainPay's "no" doesn't count (AutoPlans.converts).
     */
    static boolean cantTell(forge.gamemodes.match.input.InputPayMana input) {
        try {
            if (!(AutoPay.field(input, "manaCost") instanceof ManaCostBeingPaid cost) || !(AutoPay.field(input, "saPaidFor") instanceof SpellAbility sa)
                    || !(AutoPay.field(input, "player") instanceof Player p) || AutoPlans.converts(input)) return true;
            Board all = board(p);
            return check(all, sa, p, new ManaCostBeingPaid(cost)).verdict() != Verdict.NO;
        } catch (RuntimeException e) {
            return true;
        }
    }

    /** ChainPay for the rest of an open payment (Forge's InputPayMana): its remaining cost, the pool, untapped sources. */
    static Result forPrompt(forge.gamemodes.match.input.InputPayMana input) {
        try {
            Object mc = AutoPay.field(input, "manaCost"), sp = AutoPay.field(input, "saPaidFor"), pl = AutoPay.field(input, "player");
            if (!(mc instanceof ManaCostBeingPaid cost) || !(sp instanceof SpellAbility sa) || !(pl instanceof Player player)) return Result.UNKNOWN;
            if (cost.isPaid() || TRIED.containsKey(input)) return Result.UNKNOWN;   // Auto ran once here: never offer it in a loop
            return check(autoBoard(player, sa), sa, player, new ManaCostBeingPaid(cost));
        } catch (RuntimeException e) {
            return Result.UNKNOWN;
        }
    }

    /** forPrompt without the "Auto ran here" guard (soak B4: HeadlessGui re-checks the rest after taps by hand). */
    static Result forPromptUnchecked(forge.gamemodes.match.input.InputPayMana input) {
        Object mc = AutoPay.field(input, "manaCost"), sp = AutoPay.field(input, "saPaidFor"), pl = AutoPay.field(input, "player");
        if (!(mc instanceof ManaCostBeingPaid cost) || !(sp instanceof SpellAbility sa) || !(pl instanceof Player player)) return Result.UNKNOWN;
        return check(autoBoard(player, sa), sa, player, new ManaCostBeingPaid(cost));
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
        execute(input, forPromptUnchecked(input), still, flush);
    }

    /** The same with this plan (AutoPlans: fewer lands, or none that hurt). */
    static void execute(forge.gamemodes.match.input.InputPayMana input, Result r, java.util.function.BooleanSupplier still, Runnable flush) {
        TRIED.put(input, Boolean.TRUE);
        Object pl = AutoPay.field(input, "player");
        if (!(pl instanceof Player player)) return;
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

    /**
     * 0.3.3 (A-87: Auto tapped a Forest with Market Festival, then asked to divide its two mana, and any other answer left the
     * {U} unpaid): the same for the mana an Aura on the land adds. The mana that can be the fewest colours is given first.
     * 0: not such a question (or not our Auto).
     */
    static byte auraColor(Player player, SpellAbility sa, byte offered) {
        Exec ex = player == null ? null : EXEC.get(player);
        if (ex == null || ex.auraWants == null || sa == null || sa.getHostCard() == null || !sa.getHostCard().isAura()) return 0;
        int best = -1;
        for (int i = 0; i < ex.auraWants.size(); i++) {
            int fits = ex.auraWants.get(i) & offered;
            if (fits != 0 && (best < 0 || Integer.bitCount(ex.auraWants.get(i)) < Integer.bitCount(ex.auraWants.get(best)))) best = i;
        }
        // more mana than the cost needs: the colour your cards in play have most of
        int want = best < 0 ? PayHelp.mostUseful(offered, player.getCardsIn(ZoneType.Battlefield)) : ex.auraWants.remove(best) & offered;
        for (byte c : forge.card.MagicColor.WUBRG) if ((want & c) != 0) return c;
        return 0;
    }

    /** "Two mana in any combination of colors" (Market Festival, Dawn's Reflection) during our Auto; null: ask the player. */
    static Map<Byte, Integer> auraCombo(Player player, SpellAbility sa, byte offered, int amount) {
        Map<Byte, Integer> out = new java.util.LinkedHashMap<>();
        for (int i = 0; i < amount; i++) {
            byte c = auraColor(player, sa, offered);
            if (c == 0) return null;
            out.merge(c, 1, Integer::sum);
        }
        return out;
    }

    /** One run of our Auto: what has been activated, and the plans for the prompts it opens (by the source's card). */
    private static final class Exec {
        final Plan plan;
        final java.util.Set<Opt> done = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        final Map<Card, List<Src>> pending = new HashMap<>();
        /** The mana types the plan wants from the source being activated now (0: none): answers Forge's colour question. */
        volatile int colorHint;
        /** The mana the plan wants from the Auras on the land being tapped now, one mask each (null: nothing is being tapped). */
        List<Integer> auraWants;
        Exec(Plan plan) { this.plan = plan; }

        /**
         * What the plan pays with mana of this source: that of the Auras on it that ask for a colour, or its own; over the cost
         * and every activation. 0.3.3 (Deft Duelist, a Forest with Utopia Sprawl for white and Fertile Ground: Fertile Ground's
         * question got Utopia Sprawl's white, and the {U} stayed unpaid): mana nobody asks about isn't an answer.
         */
        private List<Integer> wants(Opt o, boolean aura) {
            List<Integer> r = new ArrayList<>();
            for (Src s : plan.root) if (s.opt() == o && s.aura() == aura && s.asks() == aura) r.add(s.mask());
            for (List<Src> f : plan.frames.values()) for (Src s : f) if (s.opt() == o && s.aura() == aura && s.asks() == aura) r.add(s.mask());
            return r;
        }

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
                List<Integer> prevAura = auraWants, own = wants(o, false);
                // the land's own colour question: not the mana of the Aura on it (own mana not needed: any it makes)
                colorHint = !src.aura() ? src.mask() : own.isEmpty() ? o.out.get(0).mask : own.get(0);
                auraWants = wants(o, true);
                try {
                    if (!activate(input, o, ab)) System.err.println("[chainPay] Forge refused " + o.card.getName());
                } finally {
                    colorHint = prevHint;
                    auraWants = prevAura;
                }
                flush.run();
            }
        }
    }

    /** The card the plan taps for another card's ability (Urza): answers Forge's "which one" once. */
    private static final Map<Player, Card> TAP_FOR = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    private static boolean activate(forge.gamemodes.match.input.InputPayMana input, Opt o, SpellAbility ab) {
        Player p = ab.getActivatingPlayer();
        boolean another = o.card != ab.getHostCard() && p != null;
        if (another) TAP_FOR.put(p, o.card);
        try {
            return input.selectAbility(ab);
        } finally {
            if (another) TAP_FOR.remove(p);
        }
    }

    /** HeadlessGui: "choose what to tap" opened by our Auto: tap the card the plan says (A-98). True if it did. */
    static boolean tapChoice(forge.gamemodes.match.input.InputSelectEntitiesFromList<?> list, Player p, Runnable flush) {
        Card c = p == null ? null : TAP_FOR.remove(p);
        if (c == null || !list.getValidChoices().contains(c)) return false;
        list.selectCard(c, null, null);
        flush.run();
        list.selectButtonOK();
        flush.run();
        return true;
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
            Result r = check(autoBoard(player, sa), sa, player, new ManaCostBeingPaid(cost));
            if (r.verdict() != Verdict.YES) return;
            if (lifePays(cost, player) && r.plan() != null && r.plan().root.isEmpty()) { input.selectPlayer(player, null); flush.run(); if (cost.getConvertedManaCost() >= before) return; continue; }
            Opt next = null;
            for (Opt o : r.order()) if (!o.paid()) { next = o; break; }
            if (next == null) return;   // only filters left: leave it to the player (the prompt asks again)
            try {
                next.ability.setActivatingPlayer(player);
                if (!activate(input, next, next.ability)) return;
            } catch (RuntimeException e) {
                System.err.println("[chainPay] " + next.card.getName() + ": " + e);
                return;
            }
            flush.run();
            if (cost.getConvertedManaCost() >= before && !cost.isPaid()) return;   // no progress: stop
        }
    }
}
