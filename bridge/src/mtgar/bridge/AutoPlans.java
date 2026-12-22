// mtg-ar bridge. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import forge.ai.ComputerUtilMana;
import forge.ai.PlayerControllerAi;
import forge.card.mana.ManaAtom;
import forge.game.ability.AbilityKey;
import forge.game.ability.AbilityUtils;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardLists;
import forge.game.card.CardPredicates;
import forge.game.card.CounterEnumType;
import forge.game.cost.CostPart;
import forge.game.cost.CostPayLife;
import forge.game.cost.CostTapType;
import forge.game.mana.ManaCostBeingPaid;
import forge.game.player.Player;
import forge.game.replacement.ReplacementEffect;
import forge.game.replacement.ReplacementType;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;
import forge.gamemodes.match.input.InputPayMana;

/**
 * 0.3.3 checklist: what Auto's plan does to the player, and a better plan when Forge's is wasteful or deadly.
 *   harm      PC-5, A4, PC-10e: the life and damage of the mana ability the plan really uses (a pain land's painless {C} is
 *             free), with what other permanents do when it is tapped (Manabarbs);
 *   fewer     PC-10d: Forge's planner doesn't see the extra mana of Wild Growth while it chooses, so it tapped a land too many;
 *   painless  PC-5: when Forge's plan would kill the player, a plan whose sources don't hurt at all, or not in the way that kills.
 * Both plans are ChainPay's own (exact) and are carried out by ChainPay.execute.
 */
final class AutoPlans {
    private AutoPlans() {}

    /**
     * One mana ability a plan uses, and the card it taps: another card than its own for Urza (null: not known which). earlier: how
     * often the plan has used this way before; each time taps another card.
     */
    record Use(SpellAbility ability, Card tapped, int earlier) {
        Card card() { return tapped != null ? tapped : ability.getHostCard(); }
        int harm(Player me, boolean poison) { return AutoPlans.harm(ability, tapped, earlier, me, poison); }
        /** The least life it costs: less than harm when an effect in play can prevent, lower or redirect the damage. */
        int least(Player me) { return AutoPlans.harm(ability, tapped, earlier, me, Count.LEAST); }
    }

    /** What is counted: the most life it can cost (what may kill), the least, or the poison counters. */
    private enum Count { MOST, LEAST, POISON }

    /** More than any life total: what the damage becomes can't be told, so it counts as lethal. */
    static final int UNKNOWN = 1_000_000;

    /** Forge's own plan: which cards Urza taps isn't known. */
    static List<Use> uses(List<SpellAbility> forge) {
        List<Use> out = new ArrayList<>();
        Map<String, Integer> times = new java.util.HashMap<>();
        for (SpellAbility ma : forge) out.add(new Use(ma, null, times.merge(ma.getHostCard().getId() + " " + ma.getPayCosts(), 1, Integer::sum) - 1));
        return out;
    }

    /**
     * Life paid and damage taken when this player uses this mana ability once.
     * 0.3.3 (PC-5: Urza, Lord High Artificer taps an artifact under Haunting Wind, and Auto called it free): "tap an untapped
     * artifact you control" sets off what happens when that artifact becomes tapped, not when Urza does. tapped: that card;
     * when it isn't known (null, Forge's own plan) the most any of the cards it may tap would cost, after the earlier ones.
     * poison: the poison counters instead (Relic Putrescence); ten of those kill at any life.
     */
    static int harm(SpellAbility ma, Card tapped, int earlier, Player me, boolean poison) {
        return harm(ma, tapped, earlier, me, poison ? Count.POISON : Count.MOST);
    }

    private static int harm(SpellAbility ma, Card tapped, int earlier, Player me, Count what) {
        Card c = ma.getHostCard();
        int n = 0;
        boolean taps = false;
        if (ma.getPayCosts() != null) {
            taps = ma.getPayCosts().hasTapCost();
            for (CostPart part : ma.getPayCosts().getCostParts()) {
                try {
                    if (what != Count.POISON && part instanceof CostPayLife pl && pl.convertAmount() != null) n += lost(pl.convertAmount(), me, false, what);
                } catch (RuntimeException e) { /* unknown amount */ }
            }
        }
        for (SpellAbility s = ma; s != null; s = s.getSubAbility()) n += hits(s, c, me, false, what);
        if (taps) n += whenTapped(c, me, true, what);
        return n + (tapped != null && !(taps && tapped == c) ? whenTapped(tapped, me, false, what) : worstTapped(ma, earlier, me, what));
    }

    // ---- PF-3: what is set off when a source sacrifices itself

    /** At this much life or less (or this many poison counters from ten), what a sacrifice could set off is asked about first. */
    private static final int LOW_LIFE = 10, LOW_POISON = 3;

    /** The cards in play with a trigger on something being sacrificed, dying or leaving that could cost somebody life. Nearly always none. */
    static List<Trigger> risky(Player me) {
        List<Trigger> out = new ArrayList<>();
        if (!lowLife(me) && !lowPoison(me)) return out;
        for (Card o : me.getGame().getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES)) for (Trigger t : o.getTriggers()) {
            if (!GONE.contains(t.getMode())) continue;
            try {
                if (!t.zonesCheck(me.getGame().getZoneOf(o)) || !o.isInZone(ZoneType.Battlefield) && (t.getActiveZone() == null || t.getActiveZone().isEmpty())) continue;
                if (hurts(t.ensureAbility(), true) != null) out.add(t);
            } catch (RuntimeException e) { /* no readable ability */ }
        }
        return out;
    }

    private static boolean lowLife(Player me) { return me.canLoseLife() && me.getLife() <= LOW_LIFE; }
    private static boolean lowPoison(Player me) { return me.getGame().getRules().getPoisonCountersToLose() - me.getPoisonCounters() <= LOW_POISON; }

    /**
     * 0.3.3 (PF-3: a Treasure against Mayhem Devil at low life: Auto was pressed by the table, and nothing was said): what using these
     * could do to me, in one sentence ("Mayhem Devil could deal damage to you when Treasure is sacrificed"), or null: nothing.
     */
    static String risk(List<Use> uses, Player me, List<Trigger> risky) {
        Set<String> out = new java.util.LinkedHashSet<>();
        for (Use u : uses) risks(u.ability(), me, risky, out);
        return out.isEmpty() ? null : String.join(", and ", out.stream().limit(2).toList());
    }

    /** One of this card's mana abilities sacrifices it, and that could hurt me. */
    static boolean risks(Card c, Player me, List<Trigger> risky) {
        Set<String> out = new java.util.HashSet<>();
        if (!risky.isEmpty()) for (SpellAbility ma : c.getManaAbilities()) risks(ma, me, risky, out);
        return !out.isEmpty();
    }

    private static void risks(SpellAbility ma, Player me, List<Trigger> risky, Set<String> out) {
        Card c = ma.getHostCard();
        if (risky.isEmpty() || ma.getPayCosts() == null || !c.isInPlay()) return;
        for (CostPart part : ma.getPayCosts().getCostParts()) {
            boolean dies = part instanceof forge.game.cost.CostSacrifice;
            if (!part.payCostFromSource() || !dies && !(part instanceof forge.game.cost.CostExile)) continue;
            for (Trigger t : risky) {
                Card o = t.getHostCard();
                String you = me.getSharedTeam().size() > 1 ? "your team" : "you", when = " when " + c.getName().replaceFirst(" Token$", "") + (dies ? " is sacrificed" : " is exiled");
                if (lowLife(me) && setsOff(t, c, dies, ma, me, Count.MOST) > 0)
                    out.add(o.getName() + (hurts(t.ensureAbility(), false) == ApiType.LoseLife ? " could take life from " : " could deal damage to ") + you + when);
                if (lowPoison(me) && setsOff(t, c, dies, ma, me, Count.POISON) > 0) out.add(o.getName() + " could give " + you + " poison counters" + when);
            }
        }
    }

    /** What this trigger does to me when this card goes (0: nothing, or it doesn't trigger; UNKNOWN: can't be told). Asked the way Forge asks when it happens. */
    private static int setsOff(Trigger t, Card c, boolean dies, SpellAbility ma, Player me, Count what) {
        forge.game.Game game = me.getGame();
        Card o = t.getHostCard();
        TriggerType mode = t.getMode();
        if (!dies && (mode == TriggerType.Sacrificed || mode == TriggerType.SacrificedOnce)) return 0;
        try {
            if (what == Count.LEAST && t.hasParam("OptionalDecider")) return 0;
            boolean moves = mode == TriggerType.ChangesZone || mode == TriggerType.ChangesZoneAll;
            Map<AbilityKey, Object> event = event(mode, c, dies && !(moves && exiledInstead(c, ma, me)), ma, me);
            if (t.limitByActivations(1) == 0 || !t.requirementsCheck(game) || !t.meetsRequirementsOnTriggeredObjects(game, event) || !t.performTest(event)
                    || !t.isStatic() && forge.game.staticability.StaticAbilityDisableTriggers.disabled(game, t, event)) return 0;
            SpellAbility s = t.ensureAbility().copy(o, o.getController(), false, true);
            s.setTriggeringObjects(new forge.game.trigger.TriggerWaiting(mode, event).getTriggeringObjects(t));
            int x = pending(s, me, what, false, false);
            // a part inside another effect ("if ..., else ..."): only another player's counts, and how much isn't worked out
            if (x == 0 && what != Count.LEAST && o.getController().isOpponentOf(me))
                for (SpellAbility a = s; a != null && x == 0; a = a.getSubAbility())
                    for (SpellAbility b : a.getAdditionalAbilities().values()) { ApiType h = hurts(b, true); if (h != null && (h == ApiType.Poison) == (what == Count.POISON)) x = UNKNOWN; }
            return Math.min(x, UNKNOWN);
        } catch (RuntimeException e) {
            return what == Count.LEAST ? 0 : UNKNOWN;
        }
    }

    /** Rest in Peace, Leyline of the Void: this card is sacrificed, but it is exiled instead, so it doesn't die. Not sure: false. */
    private static boolean exiledInstead(Card c, SpellAbility ma, Player me) {
        Map<AbilityKey, Object> move = AbilityKey.mapFromAffected(c);
        move.put(AbilityKey.CardLKI, c);
        move.put(AbilityKey.Cause, ma);
        move.put(AbilityKey.Origin, ZoneType.Battlefield);
        move.put(AbilityKey.Destination, ZoneType.Graveyard);
        for (Card o : me.getGame().getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES)) for (ReplacementEffect re : o.getReplacementEffects()) {
            if (re.getMode() != ReplacementType.Moved || re.hasParam("Optional") || re.hasParam("OptionalDecider")) continue;
            try {
                if (!re.zonesCheck(me.getGame().getZoneOf(o)) || !re.requirementsCheck(me.getGame()) || !re.canReplace(move)) continue;
                SpellAbility with = re.ensureAbility();
                if (with != null && with.getApi() == ApiType.ChangeZone && "Exile".equals(with.getParam("Destination"))) return true;
            } catch (RuntimeException e) { /* can't be told */ }
        }
        return false;
    }

    /** What Forge tells the triggers when this card goes (GameAction.changeZone, Player.addSacrificedThisTurn). */
    private static Map<AbilityKey, Object> event(TriggerType mode, Card c, boolean dies, SpellAbility ma, Player me) {
        Map<AbilityKey, Object> m = AbilityKey.newMap();
        m.put(AbilityKey.Cause, ma);
        ZoneType to = dies ? ZoneType.Graveyard : ZoneType.Exile;
        var here = me.getGame().getCardsIn(ZoneType.Battlefield);
        var buried = me.getGame().getCardsIn(ZoneType.Graveyard);
        switch (mode) {
            case ChangesZoneAll -> {
                var table = new forge.game.card.CardZoneTable(here, buried);
                table.put(ZoneType.Battlefield, to, c);
                m.put(AbilityKey.Cards, table);
            }
            case ChangesZone -> {
                m.put(AbilityKey.Card, c);
                m.put(AbilityKey.CardLKI, c);
                m.put(AbilityKey.Origin, ZoneType.Battlefield.name());
                m.put(AbilityKey.Destination, to.name());
                m.put(AbilityKey.LastStateBattlefield, here);
                m.put(AbilityKey.LastStateGraveyard, buried);
            }
            case SacrificedOnce -> {
                m.put(AbilityKey.Player, me);
                m.put(AbilityKey.Cards, new forge.game.card.CardCollection(c));
            }
            default -> {
                m.put(AbilityKey.Player, me);
                m.put(AbilityKey.Card, c);
                m.put(AbilityKey.CostStack, me.getGame().costPaymentStack);
                m.put(AbilityKey.IndividualCostPaymentInstance, me.getGame().costPaymentStack.peek());
            }
        }
        return m;
    }

    private static final Set<TriggerType> GONE = java.util.EnumSet.of(TriggerType.Sacrificed, TriggerType.SacrificedOnce, TriggerType.ChangesZone, TriggerType.ChangesZoneAll);
    private static final Set<ApiType> HURTS = java.util.EnumSet.of(ApiType.LoseLife, ApiType.DealDamage, ApiType.DamageAll, ApiType.EachDamage, ApiType.SetLife, ApiType.Poison);

    /** The first part of this ability that could cost somebody life or give poison (poison: that too); null: there is none. */
    private static ApiType hurts(SpellAbility sa, boolean poison) {
        for (SpellAbility s = sa; s != null; s = s.getSubAbility()) {
            if (HURTS.contains(s.getApi()) && (poison || s.getApi() != ApiType.Poison)) return s.getApi();
            for (SpellAbility a : s.getAdditionalAbilities().values()) { ApiType h = hurts(a, poison); if (h != null) return h; }
            for (var l : s.getAdditionalAbilityLists().values()) for (SpellAbility a : l) { ApiType h = hurts(a, poison); if (h != null) return h; }
        }
        return null;
    }

    /** The cards this ability's cost taps besides its own ("tap an untapped creature you control"): the most they can cost. */
    private static int worstTapped(SpellAbility ma, int earlier, Player me, Count what) {
        int n = 0;
        if (ma.getPayCosts() == null) return n;
        for (CostPart part : ma.getPayCosts().getCostParts()) {
            if (!(part instanceof CostTapType tap)) continue;
            try {
                List<Integer> each = new ArrayList<>();
                for (Card t : CardLists.getValidCards(me.getCardsIn(ZoneType.Battlefield), tap.getType().split(";"), me, ma.getHostCard(), ma))
                    if (CardPredicates.CAN_TAP.test(t)) each.add(whenTapped(t, me, false, what));
                each.sort(java.util.Comparator.reverseOrder());
                int many = tap.convertAmount() == null ? 1 : tap.convertAmount();
                for (int i = earlier * many; i < each.size() && i < (earlier + 1) * many; i++) n += each.get(i);
            } catch (RuntimeException e) { /* a cost that can't be read */ }
        }
        return n;
    }

    /** What the permanents in play do to me when I tap this card. forMana: by its own {T} mana ability (Manabarbs). */
    private static int whenTapped(Card c, Player me, boolean forMana, Count what) {
        int n = 0;
        for (Card o : me.getGame().getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES)) {
            for (Trigger t : o.getTriggers()) {
                if (t.getMode() != TriggerType.Taps && !(forMana && t.getMode() == TriggerType.TapsForMana)) continue;
                try {
                    boolean zone = t.zonesCheck(me.getGame().getZoneOf(o))
                            && (o.isInZone(ZoneType.Battlefield) || (t.getActiveZone() != null && !t.getActiveZone().isEmpty()));
                    if (!zone || !t.matchesValidParam("ValidCard", c) || !t.matchesValidParam("Activator", me) || !t.requirementsCheck(me.getGame())) continue;
                    for (SpellAbility s = t.ensureAbility(); s != null; s = s.getSubAbility()) n += hits(s, o, me, true, what);
                } catch (RuntimeException e) { /* no readable ability */ }
            }
        }
        return n;
    }

    /** The damage or life loss this effect of card c deals to me. trigger: "that player" is the one who tapped the source. */
    private static int hits(SpellAbility s, Card c, Player me, boolean trigger, Count what) {
        if (trigger && s.getApi() == ApiType.Charm) {   // Relic Bind: its controller chooses, so the worst of its modes
            int worst = 0;
            for (SpellAbility mode : s.getAdditionalAbilityList("Choices")) {
                int n = 0;
                for (SpellAbility m = mode; m != null; m = m.getSubAbility()) n += hits(m, c, me, true, what);
                worst = Math.max(worst, n);
            }
            return worst;
        }
        boolean damage = s.getApi() == ApiType.DealDamage, poison = what == Count.POISON;
        if (poison ? s.getApi() != ApiType.Poison : !damage && s.getApi() != ApiType.LoseLife) return 0;
        String who = s.getParamOrDefault("Defined", "");
        boolean mine = who.equals("You") ? c.getController() == me
                : trigger && (who.equals("TriggeredActivator") || who.equals("TriggeredCardController") || who.equals("Player"));
        String aim = s.getParam("ValidTgts");
        if (trigger && aim != null && c.getController().isOpponentOf(me))   // an opponent aims it: at you, if it can
            mine = aim.equals("Any") || me.isValid(aim.split(","), c.getController(), c, s);
        if (!mine) return 0;
        try {
            return amount(s, c, me, what);
        } catch (RuntimeException e) {
            return 0;   // unknown amount
        }
    }

    /** What this effect, a DealDamage, LoseLife or Poison that hits me, comes to with the effects in play. */
    private static int amount(SpellAbility s, Card c, Player me, Count what) {
        if (what == Count.POISON) return me.canReceiveCounters(CounterEnumType.POISON, AbilityKey.newMap()) ? AbilityUtils.calculateAmount(c, s.getParamOrDefault("Num", "1"), s) : 0;
        boolean damage = s.getApi() == ApiType.DealDamage;
        int n = AbilityUtils.calculateAmount(c, s.getParamOrDefault(damage ? "NumDmg" : "LifeAmount", "0"), s);
        return lost(damage ? dealt(n, c, s, me, what) : n, me, damage, what);
    }

    /**
     * 0.3.3 (K-13: War Room's {3} at 4 life with a three-colour commander: Auto tapped City of Brass, 3 life were still to pay, and
     * the City's trigger killed): the life that is still paid after this mana: the rest of the cost of everything being paid for (also
     * of the ability a Signet was tapped for), and "Pay 2 life" chosen by hand, which is paid at the end. UNKNOWN when it can't be told.
     */
    static int owed(Player me, Iterable<?> inputs) {
        try {
            int n = 0;
            for (var e : me.getGame().costPaymentStack) {
                SpellAbility sa = e.payment().getAbility();
                if (sa.getActivatingPlayer() != me) continue;
                if (!(AutoPay.field(e.payment(), "adjustedCost") instanceof forge.game.cost.Cost cost) || !(AutoPay.field(e.payment(), "paidCostParts") instanceof List<?> paid)) return UNKNOWN;
                for (CostPart part : cost.getCostParts())
                    if (part instanceof CostPayLife && part != e.cost() && paid.stream().noneMatch(p -> p == part)) n += lost(part.getAbilityAmount(sa), me, false);
            }
            for (Object in : inputs) if (in instanceof InputPayMana && AutoPay.field(in, "player") == me && AutoPay.field(in, "phyLifeToLose") instanceof Integer life) n += lost(life, me, false);
            return n;
        } catch (RuntimeException e) {
            return UNKNOWN;
        }
    }

    /**
     * 0.3.3 (K-14: two City of Brass at 2 life, one tapped by hand, and Auto for the rest killed): the life (or poison counters) that
     * triggers cost me which have triggered and not resolved: held back until the payment ends, or on the stack. UNKNOWN when it
     * can't be told.
     */
    static int waiting(Player me, boolean poison) {
        try {
            Count what = poison ? Count.POISON : Count.MOST;
            forge.game.trigger.TriggerHandler handler = me.getGame().getTriggerHandler();
            Object stack = me.getGame().getStack();
            if (!(AutoPay.field(handler, "waitingTriggers") instanceof List<?> events) || !(AutoPay.field(stack, "simultaneousStackEntryList") instanceof List<?> next)) return UNKNOWN;
            int n = 0;
            for (Object o : List.copyOf(events)) {
                forge.game.trigger.TriggerWaiting wt = (forge.game.trigger.TriggerWaiting) o;
                for (Trigger t : wt.getTriggers() != null ? wt.getTriggers() : handler.getActiveTrigger(wt.getMode(), wt.getParams())) {
                    if (t.isStatic()) continue;
                    SpellAbility s = t.ensureAbility();
                    if (s == null) continue;
                    s = s.copy(t.getHostCard(), t.getHostCard().getController(), false, true);   // as it is made when it goes on the stack
                    // asked of a copy: Forge keeps the answer, and the event itself is only asked when the trigger goes on the stack
                    s.setTriggeringObjects(new forge.game.trigger.TriggerWaiting(wt.getMode(), wt.getParams()).getTriggeringObjects(t));
                    n += pending(s, me, what, false, false);
                }
            }
            for (Object o : List.copyOf(next)) n += pending((SpellAbility) o, me, what, false, false);
            Object now = AutoPay.field(stack, "curResolving");   // "unless you pay": paid, that part of it doesn't happen
            for (forge.game.spellability.SpellAbilityStackInstance si : me.getGame().getStack())
                if (si.getSpellAbility() != now && si.getSpellAbility().isTrigger()) n += pending(si.getSpellAbility(), me, what, true, false);
            if (now instanceof SpellAbility s) n += pending(s, me, what, true, true);
            return n;
        } catch (RuntimeException e) {
            return UNKNOWN;
        }
    }

    /** aimed: its targets are chosen. paying: it is resolving, and asks for this payment. */
    private static int pending(SpellAbility sa, Player me, Count what, boolean aimed, boolean paying) {
        int n = 0;
        for (SpellAbility s = sa instanceof forge.game.trigger.WrappedAbility w ? w.getWrappedAbility() : sa; s != null; s = s.getSubAbility()) {
            Card c = s.getHostCard();
            if (paying && s.hasParam("UnlessCost") && !s.hasParam("UnlessSwitched")) continue;
            if (s.getApi() == ApiType.Charm && !aimed) {   // its mode is chosen when it goes on the stack: the worst one
                int worst = 0;
                for (SpellAbility mode : s.getAdditionalAbilityList("Choices")) worst = Math.max(worst, pending(mode, me, what, false, false));
                n += worst;
                continue;
            }
            if (what == Count.POISON ? s.getApi() != ApiType.Poison : s.getApi() != ApiType.DealDamage && s.getApi() != ApiType.LoseLife) {
                // damage to everyone and the like: how much is yours isn't worked out
                if (what != Count.POISON && (s.getApi() == ApiType.DamageAll && s.hasParam("ValidPlayers") || s.getApi() == ApiType.EachDamage || s.getApi() == ApiType.SetLife)
                        && !spares(s, c, me)) n += UNKNOWN;
                continue;
            }
            String aim = s.getParam("ValidTgts");
            // 0.3.3 (CR 810.9: Syr Konrad's "1 damage to each opponent" takes 2 of the life you share in Team battle, and Auto counted 1):
            // everybody whose life is yours (without teams that is you)
            List<Player> hit = new ArrayList<>();
            int most = Integer.MAX_VALUE;   // how many of them at once
            if (aim == null)   // "that player and you" is written "TriggeredAttackingPlayer & You"
                for (String who : s.getParamOrDefault("Defined", "You").split(" & ")) hit.addAll(AbilityUtils.getDefinedPlayers(c, who, s));
            else if (aimed) s.getTargets().forEach(t -> { if (t instanceof Player p) hit.add(p); });
            else if (c.getController().isOpponentOf(me)) {   // yours: you aim it
                for (Player p : me.getSharedTeam()) if ((aim.equals("Any") || p.isValid(aim.split(","), c.getController(), c, s)) && p.canBeTargetedBy(s)) hit.add(p);   // not with Leyline of Sanctity
                most = s.getMaxTargets();
            }
            if (aim != null && s.isDividedAsYouChoose()) most = 1;   // all of it is the most, however it is divided
            List<Integer> each = new ArrayList<>();
            for (Player p : me.getSharedTeam()) if (hit.contains(p)) each.add(amount(s, c, p, what));
            each.sort(java.util.Comparator.reverseOrder());
            for (int i = 0; i < each.size() && i < most; i++) n += each.get(i);
        }
        return n;
    }

    /**
     * 0.3.3 (N1: Vindictive Vampire's "1 damage to each opponent" waited, and at 40 life Auto was refused as soon as it needed City of
     * Brass): this effect of yours can't hit you: it is only for opponents, or its target can't be you. Not sure: false.
     */
    private static boolean spares(SpellAbility s, Card c, Player me) {
        if (s.getActivatingPlayer() != me) return false;
        String aim = s.getParam("ValidTgts"), who = s.getParam(s.getApi() == ApiType.DamageAll ? "ValidPlayers" : "Defined");
        if (aim != null && s.getApi() != ApiType.DamageAll) return !aim.equals("Any") && me.getSharedTeam().stream().noneMatch(p -> p.isValid(aim.split(","), me, c, s));
        return who != null && (who.startsWith("Opp") || who.startsWith("Player.Opponent"));   // Opponent, OppNonTriggeredTarget ("each other opponent")
    }

    /**
     * 0.3.3 (A lost game: City of Brass at 3 life with Fiery Emancipation, and Auto was offered): what this damage becomes. Forge's
     * staticReplaceDamage knows some twenty cards by name; here the replacement effects in play are asked (CR 616.1). An increase
     * always counts for MOST, prevention and redirection never do: a shield can be used up by the next source.
     */
    private static int dealt(int n, Card source, SpellAbility cause, Player me, Count what) {
        Map<AbilityKey, Object> params = AbilityKey.mapFromAffected(me);
        params.put(AbilityKey.DamageSource, source);
        params.put(AbilityKey.Cause, cause);
        params.put(AbilityKey.IsCombat, false);
        return replaced(n, ReplacementType.DamageDone, AbilityKey.DamageAmount, params, me, what);
    }

    /** What losing this much life becomes (Bloodletter of Aclazotz: twice as much; Worship: damage leaves you at 1). */
    static int lost(int n, Player me, boolean damage) { return lost(n, me, damage, Count.MOST); }

    private static int lost(int n, Player me, boolean damage, Count what) {
        Map<AbilityKey, Object> params = AbilityKey.mapFromAffected(me);
        params.put(AbilityKey.IsDamage, damage);
        return replaced(n, ReplacementType.LifeReduced, AbilityKey.Amount, params, me, what);
    }

    private static int replaced(int n, ReplacementType mode, AbilityKey amount, Map<AbilityKey, Object> params, Player me, Count what) {
        if (n <= 0 || n >= UNKNOWN) return n;
        List<ReplacementEffect> all = new ArrayList<>();
        for (Card c : me.getGame().getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES))
            for (ReplacementEffect re : c.getReplacementEffects())
                if (re.getMode() == mode && re.zonesCheck(me.getGame().getZoneOf(c)) && re.requirementsCheck(me.getGame())) all.add(re);
        return all.isEmpty() ? n : replaced(n, all, amount, params, what);
    }

    /** Every order of the effects (CR 616.1: one is applied, then it is looked again at what applies): the most or the least. */
    private static int replaced(int n, List<ReplacementEffect> left, AbilityKey amount, Map<AbilityKey, Object> params, Count what) {
        List<ReplacementEffect> apply = new ArrayList<>();
        boolean may = false;   // one of them is optional
        for (ReplacementEffect re : left) {
            params.put(amount, n);
            boolean can;
            try { can = re.canReplace(params); } catch (RuntimeException e) { can = true; }
            if (!can) continue;
            SpellAbility with = re.ensureAbility();
            boolean changes = false;
            for (SpellAbility s = with; s != null; s = s.getSubAbility()) changes |= s.getApi() == ApiType.ReplaceEffect && amount.name().equals(s.getParam("VarName"));
            if (!changes || re.hasParam("Prevent") || re.hasParam("PreventionEffect")) {   // prevented, redirected or something else instead
                if (what == Count.LEAST) return 0;
                continue;
            }
            apply.add(re);
            may |= re.hasParam("Optional") || re.hasParam("OptionalDecider");
        }
        if (n <= 0 || apply.isEmpty()) return n;
        if (apply.size() > 6) return what == Count.LEAST ? n : UNKNOWN;   // too many orders to try
        int best = may ? n : -1;
        for (ReplacementEffect re : apply) {
            int now = becomes(n, re, amount);
            if (now < UNKNOWN) {
                List<ReplacementEffect> rest = new ArrayList<>(left);
                rest.remove(re);
                now = replaced(now, rest, amount, params, what);
            } else if (what == Count.LEAST) now = n;
            best = best < 0 ? now : what == Count.LEAST ? Math.min(best, now) : Math.max(best, now);
        }
        return best;
    }

    /** The amount after this one effect, or UNKNOWN when it can't be worked out beforehand (Goblin Bowling Team rolls a die for it). */
    private static int becomes(int n, ReplacementEffect re, AbilityKey amount) {
        try {
            SpellAbility with = re.ensureAbility().copy();   // the real one isn't touched
            if (with.getApi() != ApiType.ReplaceEffect || !amount.name().equals(with.getParam("VarName"))) return UNKNOWN;
            with.setReplacingObject(amount, n);
            return Math.min(UNKNOWN, Math.max(0, AbilityUtils.calculateAmount(with.getHostCard(), with.getParam("VarValue"), with)));
        } catch (RuntimeException e) {
            return UNKNOWN;
        }
    }

    /** The most any one mana ability of this card costs its player (when it isn't known which one Auto uses). */
    static int worst(Card c, Player me, boolean poison) {
        int best = 0;
        for (SpellAbility ma : c.getManaAbilities()) best = Math.max(best, harm(ma, null, 0, me, poison));
        return best;
    }

    /** It has a mana ability without {T}, which one payment can use several times. */
    static boolean repeats(Card c) {
        for (SpellAbility ma : c.getManaAbilities()) if (ma.getPayCosts() != null && !ma.getPayCosts().hasTapCost()) return true;
        return false;
    }

    /** The mana abilities Forge's Auto would use for the rest of this payment, or null. It clears an Offering's sacrifice (G-13). */
    static List<SpellAbility> forgeAbilities(InputPayMana pay) {
        if (!(AutoPay.field(pay, "manaCost") instanceof ManaCostBeingPaid cost) || !(AutoPay.field(pay, "saPaidFor") instanceof SpellAbility sa)
                || !(AutoPay.field(pay, "player") instanceof Player p)) return null;
        boolean effect = Boolean.TRUE.equals(AutoPay.field(pay, "effect"));
        List<SpellAbility> out = new ArrayList<>();
        boolean[] ok = { false };
        p.runWithController(() -> {
            try {   // our engine patch: the bridge is compiled against the Forge jar as it was
                Object r = ComputerUtilMana.class.getMethod("getManaAbilitiesToPayCost", ManaCostBeingPaid.class, SpellAbility.class, Player.class, boolean.class)
                        .invoke(null, new ManaCostBeingPaid(cost), sa, p, effect);
                if (r instanceof List<?> l) { ok[0] = true; for (Object o : l) out.add((SpellAbility) o); }
            } catch (ReflectiveOperationException e) {
                // an older engine: the worst case is used
            }
        }, new PlayerControllerAi(p.getGame(), p, p.getOriginalLobbyPlayer()));
        return ok[0] ? out : null;
    }

    /** Has this player a permanent whose mana ability sacrifices or exiles another one (Ashnod's Altar, Phyrexian Tower)? */
    static boolean hasOutlet(InputPayMana pay) {
        if (!(AutoPay.field(pay, "player") instanceof Player p)) return false;
        for (Card c : p.getCardsIn(ZoneType.Battlefield)) for (SpellAbility ma : c.getManaAbilities()) if (AutoPay.sacrificesOther(ma)) return true;
        return false;
    }

    /** Does Auto's plan use such an ability? uses: our own plan's (null: Forge's plan); said: what its preview says, when the plan can't be read. which: gets those abilities, as far as known. */
    static boolean sacrifices(InputPayMana pay, List<Use> uses, boolean said, List<SpellAbility> which) {
        if (uses != null) {
            for (Use u : uses) if (u.ability() != null && AutoPay.sacrificesOther(u.ability())) which.add(u.ability());
            return !which.isEmpty() || said && uses.stream().anyMatch(u -> u.ability() == null);
        }
        try {
            List<SpellAbility> all = forgeAbilities(pay);
            if (all == null || all.isEmpty()) return said;
            for (SpellAbility ma : all) if (AutoPay.sacrificesOther(ma)) which.add(ma);
            return !which.isEmpty();
        } catch (RuntimeException e) {
            return said;
        }
    }

    /**
     * 0.3.3 (PC-15: "Auto finds no way to pay this" with two Bears and Ashnod's Altar on the table): why there is no Auto when only a
     * plan that gives something up can pay, and how you pay it yourself. which: see sacrifices.
     */
    static String wont(InputPayMana pay, List<SpellAbility> which, com.google.gson.JsonArray options) {
        List<SpellAbility> all = new ArrayList<>(which);
        if (all.isEmpty() && AutoPay.field(pay, "player") instanceof Player p)   // the plan couldn't be read
            for (Card c : p.getCardsIn(ZoneType.Battlefield)) for (SpellAbility ma : c.getManaAbilities()) if (AutoPay.sacrificesOther(ma)) all.add(ma);
        Set<String> gives = new java.util.LinkedHashSet<>(), names = new java.util.LinkedHashSet<>();
        boolean click = true;   // every one of them can be clicked in this window (an Altar's {C} for a Signet's {1} only in the Signet's)
        for (SpellAbility ma : all) {
            Card c = ma.getHostCard();
            gives.add(AutoPay.takes(ma.getPayCosts()));
            names.add(c.isFaceDown() ? "" : c.getName());
            boolean here = false;
            for (var e : options) {
                var o = e.getAsJsonObject();
                here |= o.has("card") && !o.has("useless") && !o.has("untap") && o.getAsJsonObject("card").get("id").getAsInt() == c.getId();
            }
            click &= here;
        }
        String who = names.contains("") || (which.isEmpty() && names.size() > 1) ? "" : String.join(" and ", names);
        return "Auto won't " + String.join(" or ", gives) + " for mana. To pay, "
                + (who.isEmpty() ? "tap your sources by hand" : click ? "click " + who + " yourself" : "tap your sources by hand, " + who + " among them,") + " and choose what goes.";
    }

    /** A plan that sacrifices nothing but its own sources, or null (ChainPay never plans with an outlet). */
    static ChainPay.Result withoutOutlets(InputPayMana pay) {
        try {
            return AutoPay.field(pay, "player") instanceof Player p ? on(pay, p, o -> true) : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** The options a ChainPay plan really uses, in its order (its order also lists every other free source). */
    static List<ChainPay.Opt> used(ChainPay.Result r) {
        if (r.plan() == null) return r.order();
        Set<ChainPay.Opt> in = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        List<ChainPay.Src> todo = new ArrayList<>(r.plan().root);
        while (!todo.isEmpty()) {
            ChainPay.Opt o = todo.remove(todo.size() - 1).opt();
            if (o != null && in.add(o)) todo.addAll(r.plan().frames.getOrDefault(o, List.of()));
        }
        List<ChainPay.Opt> out = new ArrayList<>();
        for (ChainPay.Opt o : r.order()) if (in.contains(o) && !out.contains(o)) out.add(o);
        return out;
    }

    /** The mana abilities ChainPay.execute activates for this plan (its choice between a card's ways: the first that fits). */
    static List<Use> abilities(ChainPay.Result r) {
        List<Use> out = new ArrayList<>();
        List<ChainPay.Src> all = new ArrayList<>();
        if (r.plan() != null) { all.addAll(r.plan().root); for (List<ChainPay.Src> l : r.plan().frames.values()) all.addAll(l); }
        for (ChainPay.Opt o : used(r)) {
            SpellAbility ab = o.ability;
            for (ChainPay.Src s : all) {
                if (s.opt() != o) continue;
                for (ChainPay.Opt a : o.alts) if (!a.out.isEmpty() && (a.out.get(0).mask & s.mask()) != 0) { ab = a.ability; break; }
                break;   // the source's first mana decides how it is activated
            }
            out.add(new Use(ab, o.card, 0));
        }
        return out;
    }

    /**
     * PC-10d: with an enchanted land among them, can fewer of the cards Forge's plan taps pay? The smaller plan, or null. Only
     * cards of Forge's plan are used, so nothing is tapped that Auto would not have tapped anyway.
     */
    static ChainPay.Result fewer(InputPayMana pay, List<Card> forge) {
        try {
            if (forge == null || forge.size() < 2) return null;
            if (AutoPay.field(pay, "saPaidFor") instanceof SpellAbility paid && paid.tracksManaSpent()) return null;   // converge and the like: Forge's plan stands
            boolean extra = false;
            for (Card c : forge) extra |= !ChainPay.auraExtras(c).isEmpty();
            if (!extra || !(AutoPay.field(pay, "player") instanceof Player p)) return null;
            List<Card> keep = new ArrayList<>(new java.util.LinkedHashSet<>(forge));
            int all = keep.size();
            ChainPay.Result best = null;
            for (boolean plainFirst : new boolean[] { true, false }) {   // drop the lands without an Aura first
                for (Card c : List.copyOf(keep)) {
                    if (ChainPay.auraExtras(c).isEmpty() != plainFirst || keep.size() < 2) continue;
                    List<Card> t = new ArrayList<>(keep);
                    t.remove(c);
                    ChainPay.Result r = on(pay, p, o -> t.contains(o.card));
                    if (r != null && r.plan() != null && r.plan().life == 0) { keep = t; best = r; }   // never life (Dismember) instead of a land
                }
            }
            return keep.size() < all ? best : null;
        } catch (RuntimeException e) {
            return null;   // Forge's plan stands
        }
    }

    /**
     * PC-5: a plan that costs no life and deals no damage (life), and gives no poison counters (poison), or null. With only one of
     * the two asked for, the other may still kill: the caller checks that.
     */
    static ChainPay.Result painless(InputPayMana pay, boolean life, boolean poison) { return painless(pay, life, poison, List.of()); }

    /** risky: also without a source whose sacrifice could set one of these off (PF-3). */
    static ChainPay.Result painless(InputPayMana pay, boolean life, boolean poison, List<Trigger> risky) {
        try {
            if (!(AutoPay.field(pay, "player") instanceof Player p)) return null;
            ChainPay.Result r = on(pay, p, o -> !(life && harm(o.ability, o.card, 0, p, false) > 0) && !(poison && harm(o.ability, o.card, 0, p, true) > 0)
                    && (risky.isEmpty() || risk(List.of(new Use(o.ability, o.card, 0)), p, risky) == null));
            return r != null && r.plan() != null && r.plan().life == 0 ? r : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** How many symbols life pays when only the cards the question says Auto taps are used. -1 when that can't be told. */
    static int lifeWith(InputPayMana pay, Player p, com.google.gson.JsonObject said) {
        Set<Integer> ids = new java.util.HashSet<>();   // none: what floats, and life
        if (said.has("plannedTaps")) for (var e : said.getAsJsonArray("plannedTaps")) if (e.getAsJsonObject().has("id")) ids.add(e.getAsJsonObject().get("id").getAsInt());
        ChainPay.Result r = on(pay, p, o -> ids.contains(o.card.getId()));
        return r == null ? -1 : r.plan().life;
    }

    /** The least mana the cards Auto taps make: one each; none for a card with a way that costs mana (Prismatic Lens gives back only what it takes). */
    static int leastMana(com.google.gson.JsonObject said, Player p) {
        int n = 0;
        if (said.has("plannedTaps")) for (var e : said.getAsJsonArray("plannedTaps")) {
            Card c = e.getAsJsonObject().has("id") ? p.getGame().findById(e.getAsJsonObject().get("id").getAsInt()) : null;
            if (c != null && c.getManaAbilities().stream().noneMatch(m -> m.getPayCosts() != null && m.getPayCosts().hasManaCost())) n++;
        }
        return n;
    }

    /** ChainPay's plan for the rest of this payment with only the options that pass, or null when there is none. */
    private static ChainPay.Result on(InputPayMana pay, Player p, java.util.function.Predicate<ChainPay.Opt> ok) {
        if (!(AutoPay.field(pay, "manaCost") instanceof ManaCostBeingPaid cost) || !(AutoPay.field(pay, "saPaidFor") instanceof SpellAbility sa)) return null;
        ChainPay.Board b = ChainPay.autoBoard(p, sa);
        for (Map.Entry<Card, List<ChainPay.Opt>> e : b.byCard.entrySet()) {
            List<ChainPay.Opt> l = new ArrayList<>(e.getValue());
            l.removeIf(o -> !ok.test(o));
            e.setValue(l);
        }
        b.byCard.values().removeIf(List::isEmpty);
        ChainPay.Result r = ChainPay.check(b, sa, p, new ManaCostBeingPaid(cost));
        return r.verdict() == ChainPay.Verdict.YES && r.plan() != null ? r : null;
    }

    /**
     * 0.3.3 (R-1: 1 life, City of Brass, Ashnod's Altar, Grizzly Bears, Centaur Courser {2}{G}: "Tap your sources by hand if you see
     * one", and the only way kills you): a coloured symbol that's still owed can only come from sources that take your last life. The
     * words for that, or null: another source may make that colour, or it can't be told. "could": City of Brass's damage goes on the
     * stack, and you may gain life first.
     */
    static String onlyLethal(InputPayMana pay, com.google.gson.JsonArray options) {
        try {
            if (!(AutoPay.field(pay, "manaCost") instanceof ManaCostBeingPaid cost) || !(AutoPay.field(pay, "saPaidFor") instanceof SpellAbility sa)
                    || !(AutoPay.field(pay, "player") instanceof Player me)) return null;
            if (!me.canLoseLife() || Lethal.cantLose(me, forge.game.player.GameLossReason.LifeReachedZero) || !me.getManaPool().isEmpty()
                    || me.getManaPool().isSnowForColor() || converts(pay)) return null;   // (Exquisite Archangel; Draugr Necromancer: snow mana as any colour)
            if (sa.hasParam("TapCreaturesForMana") || sa.isSpell() && sa.getHostCard().hasKeyword(forge.game.keyword.Keyword.CONVOKE)) return null;
            Set<Card> cards = new java.util.LinkedHashSet<>();
            for (Card c : me.getCardsIn(List.of(ZoneType.Battlefield, ZoneType.Hand, ZoneType.Graveyard, ZoneType.Exile, ZoneType.Command))) cards.add(c);
            for (var e : options) {
                var o = e.getAsJsonObject();
                if (o.has("payLife") || o.has("untap")) return null;   // a source tapped for this payment can be untapped, and make the other colour
                if (o.has("card")) cards.add(me.getGame().findById(o.getAsJsonObject("card").get("id").getAsInt()));   // also a land of someone else you may tap
            }
            cards.remove(null);
            // what makes another colour, or more mana, of a source: not read here
            for (Card c : me.getGame().getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES)) {
                for (Trigger t : c.getTriggers()) {
                    SpellAbility does = t.ensureAbility();
                    if (does != null && (t.getMode() == TriggerType.TapsForMana && does.getApi() != ApiType.DealDamage || does.getApi() == ApiType.Mana || does.getApi() == ApiType.ManaReflected)) return null;
                }
                for (ReplacementEffect re : c.getReplacementEffects()) if (re.getMode() == ReplacementType.ProduceMana) return null;
            }
            for (forge.card.mana.ManaCostShard shard : cost.getDistinctShards()) {
                if (!shard.isMonoColor() || shard.isHybrid() || shard.isPhyrexian() || shard.isGeneric()) continue;
                Set<String> names = new java.util.LinkedHashSet<>();
                int least = UNKNOWN, most = 0;
                boolean other = false;
                for (Card c : cards) for (SpellAbility ma : c.getManaAbilities()) {
                    if (other) break;
                    if (ma.getPayCosts() != null && ma.getPayCosts().hasTapCost() && c.isTapped()) continue;
                    // known: only a plain list of symbols, or "Any". Everything else ("Chosen", "Combo ColorIdentity", "Special ...", Exotic
                    // Orchard's ManaReflected, a way that isn't read here) may be this colour, and then nothing is said
                    boolean makes = false, sure = false, read = false;
                    for (SpellAbility s = ma; s != null; s = s.getSubAbility()) {
                        if (!s.getAdditionalAbilities().isEmpty() || !s.getAdditionalAbilityLists().isEmpty()) makes = true;
                        if (s.getManaPart() == null) continue;
                        read = true;
                        if (!s.getManaPart().meetsManaRestrictions(sa)) continue;
                        String made = s.getApi() == ApiType.Mana ? String.valueOf(s.getManaPart().getOrigProduced()) : "?", colour = shard.toString().replaceAll("[{}]", "");
                        boolean known = made.equals("Any") || made.matches("(Combo )?[WUBRGC ]+"), it = made.equals("Any") || made.replace("Combo", "").contains(colour);
                        makes |= !known || it;
                        sure |= known && it;
                    }
                    makes |= !read;
                    if (!makes) continue;
                    int takes = new Use(ma, null, 0).least(me);
                    other |= takes < me.getLife() || !sure;
                    least = Math.min(least, takes);
                    most = Math.max(most, takes);
                    names.add(c.getName());
                }
                if (other || names.isEmpty() || least >= UNKNOWN) continue;
                return "Only " + String.join(" or ", names) + (names.size() == 1 ? " makes" : " make") + " the " + shard + " you need, and using it costs you " + (least < most ? "at least " : "") + least + " life, which could be lethal at " + me.getLife() + " life.";
            }
            return null;
        } catch (RuntimeException e) {
            return null;   // only a hint
        }
    }

    /**
     * PC-10c (Mycosynth Lattice: "Can't pay this" after the first Island): the pool spends some mana as another colour for this
     * payment. ChainPay doesn't know that, so its "no" doesn't count then.
     */
    static boolean converts(InputPayMana pay) {
        if (!(AutoPay.field(pay, "player") instanceof Player p)) return false;
        for (byte c : ManaAtom.MANATYPES) if ((p.getManaPool().getPossibleColorUses(c) & ~c) != 0) return true;
        return false;
    }
}
