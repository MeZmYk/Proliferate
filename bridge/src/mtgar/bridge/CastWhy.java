// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import forge.ai.ComputerUtilAbility;
import forge.ai.ComputerUtilMana;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardLists;
import forge.game.cost.Cost;
import forge.game.cost.CostDiscard;
import forge.game.cost.CostExile;
import forge.game.cost.CostPart;
import forge.game.cost.CostPartMana;
import forge.game.cost.CostPayLife;
import forge.game.cost.CostPayment;
import forge.game.cost.CostRemoveCounter;
import forge.game.cost.CostSacrifice;
import forge.game.cost.CostTap;
import forge.game.cost.CostUntap;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.staticability.StaticAbility;
import forge.game.staticability.StaticAbilityCantBeCast;
import forge.game.staticability.StaticAbilityMode;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;

/**
 * R16 castable (owner report: "Jaya's Immolating Inferno isn't glowing and I can't even click it"): a short plain-English
 * reason for each card in your hand (and your commander in the command zone) that you can't play right now, worked out
 * from Forge's own checks each time you get priority: "Legendary sorcery: you need a legendary creature or planeswalker",
 * "Sorcery speed: only in your main phase, with an empty stack", "Not enough mana (needs 2 more)", "No legal targets",
 * "You already played a land this turn", "Rule of Law stops you casting this right now"...
 *
 * BridgeController.record runs on the game thread at every priority of a bridge seat (it already scans what is playable
 * there); ViewJson.view adds the reasons to that seat's own hand / command-zone cards as "cantCast" while it is still the
 * same turn and step (a reason from an older step is left out: the table then falls back to its own timing guess).
 * Only a hint: any failure leaves the card without a reason, never breaks the view or the priority question.
 */
final class CastWhy {
    private CastWhy() {}

    /**
     * The reasons from this player's last priority (card id -> reason; seen = every card looked at, playable ones too),
     * with the turn and step they were made in.
     */
    private record Snapshot(int turn, String phase, Map<Integer, String> why, java.util.Set<Integer> seen) {}

    private static final Map<Player, Snapshot> LAST = Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * Work out the reasons for this priority. Call with the AI controller in place (no prompts) and the list
     * BridgeController.playableAbilities just made. Returns card id -> reason (also kept for ViewJson.view).
     */
    static Map<Integer, String> record(Game game, Player player, List<BridgeController.Playable> playable) {
        Map<Integer, String> why = new HashMap<>();
        java.util.Set<Integer> seen = new java.util.HashSet<>();
        StackCost.SHORT.set(new HashMap<>());   // 0.3.3 (CA-19): an emerge shortfall is worked out once per scan
        try {
            Map<Integer, Boolean> offered = new HashMap<>();   // card id -> any non-mana option affordable
            Map<Integer, SpellAbility> unaffordable = new HashMap<>();
            Map<Integer, String> companion = new HashMap<>();
            Map<Integer, ChainPay.Verdict> chainOf = new HashMap<>();   // ChainPay's verdict for that option
            java.util.Set<Integer> onlyZero = new java.util.HashSet<>();   // 0.3.3: X = 0 can be paid and may do something (atZero)
            for (BridgeController.Playable p : playable) {
                SpellAbility sa = p.sa();
                if (sa.isManaAbility() || sa.getHostCard() == null) continue;
                int id = sa.getHostCard().getId();
                offered.merge(id, p.affordable(), Boolean::logicalOr);
                if (p.onlyZero()) onlyZero.add(id);
                if (!p.affordable() && (sa.isSpell() || sa.isLandAbility())) {
                    // 0.3.3 (CA-19): with something to sacrifice, emerge is the cost to reach, not the printed {8}
                    SpellAbility had = unaffordable.get(id);
                    if (had == null || (sa.isEmerge() && !had.isEmerge() && StackCost.emergeShort(sa, player, ChainPay.board(player)) > 0)) { unaffordable.put(id, sa); chainOf.put(id, p.chain()); }
                }
                // 0.3.3 (CO-8c: "Not enough mana for Obosh" about a companion that costs {3} to take): say what it would do
                if (!p.affordable() && companionMove(sa)) companion.put(id, companionReason(sa, player, p.chain()));
            }
            why.putAll(companion);
            seen.addAll(companion.keySet());
            int[] avail = { Integer.MIN_VALUE };   // mana this player could make (Forge's estimate), computed when needed
            for (Card c : cardsToExplain(player)) {
                seen.add(c.getId());
                Boolean any = offered.get(c.getId());
                if (Boolean.TRUE.equals(any)) continue;   // playable now: nothing to explain
                String r;
                if (onlyZero.contains(c.getId())) {
                    r = ONLY_ZERO;
                } else if (any != null) {   // offered, but Forge thinks it can't be paid for
                    SpellAbility sa = unaffordable.get(c.getId());
                    List<SpellAbility> kicked = sa == null ? List.of() : kickedOnly(sa, player);
                    r = sa == null ? "Not enough mana" : manaReason(kicked.isEmpty() ? sa : kicked.get(0), player, avail, chainOf.get(c.getId()));
                    if (!kicked.isEmpty() && kicked.get(0).isKicked()) r = r.replaceFirst("^(Not enough mana|Might not be enough mana)", "$1 to kick it") + "; without the kicker it has no target";
                } else {
                    r = diagnose(game, player, c, avail, true);
                }
                if (r != null) why.put(c.getId(), r);
            }
        } catch (RuntimeException e) {
            // only a hint
        } finally {
            StackCost.SHORT.remove();
        }
        Object phase = game.getPhaseHandler().getPhase();
        LAST.put(player, new Snapshot(game.getPhaseHandler().getTurn(), String.valueOf(phase), why, seen));
        return why;
    }

    /** The companion rule's "{3}: put it into your hand" (not a commander's own ability in the command zone). */
    static boolean companionMove(SpellAbility sa) {
        Card c = sa.getHostCard();
        return c != null && !sa.isSpell() && !c.isCommander() && c.isInZone(ZoneType.Command) && c.hasKeyword(forge.game.keyword.Keyword.COMPANION)
                && sa.getApi() == forge.game.ability.ApiType.ChangeZone && "Hand".equals(sa.getParam("Destination"));
    }

    private static String companionReason(SpellAbility sa, Player player, ChainPay.Verdict known) {
        String price = sa.getPayCosts().getTotalMana().toString(), r = manaReason(sa, player, new int[] { Integer.MIN_VALUE }, known);
        return r.endsWith(")") ? r.substring(0, r.length() - 1) + "; it's " + price + " to put it into your hand)" : r + " (it's " + price + " to put it into your hand)";
    }

    /** Your hand, and your commanders waiting in the command zone. */
    private static List<Card> cardsToExplain(Player player) {
        List<Card> out = new java.util.ArrayList<>(player.getCardsIn(ZoneType.Hand));
        for (Card c : player.getCardsIn(ZoneType.Command)) if (c.isCommander() && c.getOwner() == player) out.add(c);
        return out;
    }

    /**
     * Why this card (not offered at all) can't be played now; null when it can't be told. full = false: only the quick
     * checks that need no mana or target scan (split second, legendary, timing, land drops, "can't be cast" effects), for
     * ViewJson between priorities.
     */
    private static String diagnose(Game game, Player player, Card card, int[] avail, boolean full) {
        // the card's own spells (Forge's getAllPossibleAbilities drops the ones it can't cast at all, which are the very ones
        // to explain); a modal double-faced card's back face too
        List<SpellAbility> all = new java.util.ArrayList<>(card.getSpellAbilities());
        if (card.isModal() && card.hasState(forge.card.CardStateName.Backside))
            all.addAll(card.getState(forge.card.CardStateName.Backside).getSpellAbilities());
        SpellAbility spell = null, land = null;
        for (SpellAbility sa : all) {
            if (sa.isLandAbility() && land == null) land = sa;
            else if (sa.isSpell() && spell == null) spell = sa;
        }
        if (spell == null && land == null) return null;
        if (full) { if (spell != null) spell.setActivatingPlayer(player); if (land != null) land.setActivatingPlayer(player); }
        if (spell == null || (card.isLand() && land != null)) return landReason(game, player, card, land);
        if (game.getStack().isSplitSecondOnStack()) return "Split second: nothing can be cast until that spell resolves";
        // CR 205.4e: a legendary instant or sorcery needs a legendary creature or planeswalker
        if ((card.isSorcery() || card.isInstant()) && card.getType().isLegendary() && CardLists.getValidCardCount(
                player.getCardsIn(ZoneType.Battlefield), "Creature.Legendary,Planeswalker.Legendary", player, card, spell) <= 0)
            return "Legendary " + (card.isSorcery() ? "sorcery" : "instant") + ": you need a legendary creature or planeswalker";
        if (!spell.canCastTiming(card, player) && !forge.game.staticability.StaticAbilityCastWithFlash.anyWithFlashNeedsInfo(spell, card, player))
            return game.getPhaseHandler().isPlayerTurn(player) ? "Sorcery speed: only in your main phase, with an empty stack"
                    : "Sorcery speed: only in your own main phase, with an empty stack";
        if (spell.getPayCosts() != null && spell.getPayCosts().hasManaCost() && spell.getPayCosts().getCostMana().getMana().isNoCost())
            return "It has no mana cost, so it can't be cast normally";
        String stopper = stoppedBy(game, player, card, spell);   // Rule of Law, Silence, Drannith Magistrate...
        if (stopper != null) return stopper;
        if (!full) return null;
        if (!spell.getRestrictions().canPlay(card, spell)) return condition(card, "Its casting condition isn't met right now");
        if (!CostPayment.canPayAdditionalCosts(spell.getPayCosts(), spell, false)) {
            String add = sentence(card, "(?i)additional cost");
            return add != null ? "You can't pay its additional cost: \"" + add + "\"" : "You can't pay its additional cost right now";
        }
        if (!targetable(spell)) return anyXTarget(spell) ? "Nothing to target with an X you can pay for" : "No legal targets";
        if (noLegalMode(spell)) return "No legal targets for any of its modes";   // soak B12
        if (spell.getPayCosts() != null && spell.getPayCosts().hasManaCost() && !ComputerUtilMana.canPayManaCost(spell, player, 0, false)
                && ChainPay.check(spell, player).verdict() != ChainPay.Verdict.YES) return manaReason(spell, player, avail);
        return condition(card, "Can't be cast right now");
    }

    /**
     * Soak B12 (0.2.4 audit, Decisive Denial): a modal spell / ability ("Choose one -") none of whose modes has its targets
     * (no creature of yours to fight with, no spell to counter). Forge's playable test looks only at the modal spell itself
     * (it has no targets), so it was offered as playable; choosing it found no mode to choose and silently gave priority
     * back. Forge's own mode filter (CharmEffect.makePossibleOptions, CR 603.3c) plus each mode's whole target chain. Only
     * for "choose one or more" modals (no "up to" / minimum-0 ones); false when unsure.
     */
    /**
     * 0.3.3 (audit: March of Otherworldly Light, Repeal, Entrancing Melody, Spell Blast were never offered; ~55 scripts):
     * Forge's target check runs with X still 0, so "target ... with mana value X (or less)" found nothing to target. When
     * the cost has an X and a target rule compares with X, X decides the targets: the cast is offered and the targets are
     * checked once X is chosen.
     */
    static final java.util.regex.Pattern X_TARGET = java.util.regex.Pattern.compile("[A-Za-z]+(?:LE|EQ|GE|LT|GT)X(?![A-Za-z])");

    /** "Count$Kicked.A.B" and the like: A when kicked / gift promised / teamwork paid, B when not. */
    static final java.util.regex.Pattern FLAG_COUNT = java.util.regex.Pattern.compile("^Count\\$(Kicked|PromisedGift|Teamwork)[^.]*\\.(\\d+)\\.(\\d+)");

    /**
     * 0.3.3 (hunt batch 1 #7: Tear Asunder with only a creature to exile, Bloodchief's Thirst, Long River's Pull: never
     * offered, because Forge counts the targets with the kicker / gift not chosen): for a spell whose target counts depend on
     * its kicker, gift or teamwork, null when none does; else whether the version with (on) or without it has every target it
     * needs. Read from the scripts' numbers: nothing on the spell is changed.
     */
    static Boolean flagBranchTargetable(SpellAbility sa, boolean on) {
        boolean depends = false;
        try {
            Card host = sa.getHostCard();
            for (SpellAbility s = sa; s != null; s = s.getSubAbility()) {
                if (!s.usesTargeting()) continue;
                String min = s.getParamOrDefault("TargetMin", "1");
                int need;
                java.util.regex.Matcher m = host == null || !host.hasSVar(min) ? null : FLAG_COUNT.matcher(host.getSVar(min));
                if (m != null && m.find()) {
                    depends = true;
                    need = Integer.parseInt(on ? m.group(2) : m.group(3));
                } else {
                    try { need = Integer.parseInt(min); } catch (NumberFormatException e) { need = 1; }
                }
                if (need <= 0) continue;
                if (s.getActivatingPlayer() == null && sa.getActivatingPlayer() != null) s.setActivatingPlayer(sa.getActivatingPlayer());
                if (s.getTargetRestrictions() == null || !s.getTargetRestrictions().hasCandidates(s)) return depends ? Boolean.FALSE : null;
            }
        } catch (RuntimeException e) {
            return null;
        }
        return depends ? Boolean.TRUE : null;
    }

    /**
     * 0.3.3 (channel review of hunt #7: Tear Asunder with two lands looked castable, though only the kicked version had a target
     * and the kicker couldn't be paid): when only the kicked / gifted version has its targets, that spell with each such
     * cost added (copies: the real one is untouched); empty when the plain version is fine.
     */
    static List<SpellAbility> kickedOnly(SpellAbility sa, Player player) {
        List<SpellAbility> out = new java.util.ArrayList<>();
        try {
            if (!sa.isSpell() || sa.getOptionalCosts().iterator().hasNext() || !Boolean.FALSE.equals(flagBranchTargetable(sa, false)) || !Boolean.TRUE.equals(flagBranchTargetable(sa, true))) return out;
            for (forge.game.spellability.OptionalCostValue v : forge.game.GameActionUtil.getOptionalCostValues(sa)) {
                switch (v.getType()) {
                    case Kicker1, Kicker2, PromiseGift, Teamwork -> {
                        if (!v.getCost().canPay(sa, player, false)) continue;   // its mana part always counts as payable here
                        SpellAbility k = forge.game.GameActionUtil.addOptionalCosts(sa, List.of(v));
                        k.setActivatingPlayer(player);
                        out.add(k);
                    }
                    default -> { }
                }
            }
        } catch (RuntimeException e) {
            out.clear();
        }
        return out;
    }

    static boolean targetable(SpellAbility sa) {
        forge.game.cost.Cost cost = sa.getPayCosts();   // "one or more counters": none there, no use (Simic Manipulator is its own target at X = 0)
        if (cost != null && cost.hasManaCost() && cost.getCostMana().getXMin() > 0 && sa.getActivatingPlayer() != null && !enoughForX(sa, sa.getActivatingPlayer(), 1)) return false;
        if (ComputerUtilAbility.isFullyTargetable(sa) || laterTargetable(sa)) return true;
        if (sa.isDisturb() && disturbTargetable(sa)) return true;
        // 0.3.3 (hunt batch 1 #7): either the kicked / gifted version or the plain one has its targets
        if (Boolean.TRUE.equals(flagBranchTargetable(sa, true)) || Boolean.TRUE.equals(flagBranchTargetable(sa, false))) return true;
        try {
            if (!paysX(sa)) return false;
            for (SpellAbility s = sa; s != null; s = s.getSubAbility()) {
                if (s.usesTargeting() && X_TARGET.matcher(s.getParamOrDefault("ValidTgts", "")).find()) return payableXTarget(sa);
            }
        } catch (RuntimeException e) {
            // Forge's answer stands
        }
        return false;
    }

    /** The parts of a script that say whom or what a part may target. */
    private static final List<String> AIMS = List.of("ValidTgts", "TargetsWithDefinedController", "TargetsWithRelatedProperty", "TargetsWithSharedCardType");

    /** Does this part's target depend on what a part before it targets ("artifact card in that player's graveyard")? */
    private static boolean aimsByEarlier(SpellAbility s) {
        if (!s.usesTargeting() || s.getParent() == null) return false;
        for (String k : AIMS) if (s.hasParam(k) && (k.equals("TargetsWithRelatedProperty") || s.getParam(k).contains("Target"))) return true;   // Targeted..., ParentTarget...
        return false;
    }

    /**
     * fb-0195, fb-0205 (Goblin Welder was never offered; Mutiny, Searing Blaze, The Fall of Kroog, Keeper of the Dead and others
     * neither): Forge's test asks for each target alone, with the ones before it not chosen yet, so "a card in THAT player's
     * graveyard" found nothing. For those: is there a first target with which the later parts have theirs too? The targets are
     * tried on the ability itself, and what it had is put back.
     */
    private static boolean laterTargetable(SpellAbility sa) {
        try {
            boolean depends = false, perPlayer = true;
            for (SpellAbility s = sa; s != null; s = s.getSubAbility()) {
                if (!aimsByEarlier(s)) continue;
                depends = true;
                // only the first target's controller matters: one card of each player is enough to look at (a thousand Treasures)
                if (!"ParentTargetedController".equals(s.getParam("TargetsWithDefinedController")) || s.hasParam("TargetUnique") || s.getParam("ValidTgts").contains("Target")) perPlayer = false;
            }
            return depends && targetsFrom(sa, perPlayer);
        } catch (RuntimeException e) {
            return false;   // Forge's answer stands
        }
    }

    private static boolean targetsFrom(SpellAbility s, boolean perPlayer) {
        while (s != null && !s.usesTargeting()) s = s.getSubAbility();
        if (s == null) return true;
        SpellAbility next = s.getSubAbility();
        int need = s.getMinTargets();
        if (s.getTargetRestrictions().getNumCandidates(s) < need) return false;
        if (need <= 0 && targetsFrom(next, perPlayer)) return true;
        boolean later = false;
        for (SpellAbility n = next; n != null; n = n.getSubAbility()) later |= aimsByEarlier(n);
        if (!later) return need > 0 && targetsFrom(next, perPlayer);
        forge.game.spellability.TargetChoices was = s.getTargets();
        java.util.Set<Player> seen = new java.util.HashSet<>();
        try {
            for (forge.game.GameEntity e : s.getTargetRestrictions().getAllCandidates(s)) {
                if (perPlayer && e instanceof Card c && !seen.add(c.getController())) continue;
                s.resetTargets();
                s.getTargets().add(e);
                if (targetsFrom(next, perPlayer)) return true;
            }
        } finally {
            s.setTargets(was);
        }
        return false;
    }

    /**
     * 0.3.3 (found with hunt batch 2 #24: Dorothea in the graveyard was never offered with disturb): a card disturbed as an Aura
     * was asked for targets while it still showed its creature side, which can't enchant anything. Asked again with the side
     * that is cast (Forge's own look-ahead copy of the card); the ability gets its real card back at once.
     */
    private static boolean disturbTargetable(SpellAbility sa) {
        Card real = sa.getHostCard();
        try {
            Card back = sa.getAlternateHost(real);
            if (back == null) return false;
            sa.setHostCard(back);
            return ComputerUtilAbility.isFullyTargetable(sa);
        } catch (RuntimeException e) {
            return false;
        } finally {
            sa.setHostCard(real);
        }
    }

    /** The largest X looked at for targets. */
    private static final int X_LOOK = 40;

    /** Has this spell every target it needs once X = x is chosen? */
    static boolean targetableAt(SpellAbility sa, int x) {
        Integer was = sa.getXManaCostPaid();
        try {
            sa.setXManaCostPaid(x);
            return ComputerUtilAbility.isFullyTargetable(sa);
        } finally {
            sa.setXManaCostPaid(was);
        }
    }

    /**
     * 0.3.3 (PC-9: Repeal with no nonland permanents, Spell Blast with an empty stack: it glowed, your turn waited for it, and
     * the click did nothing): some X has a target, and that X can be paid (or it can't be told).
     */
    private static boolean payableXTarget(SpellAbility sa) {
        Player p = sa.getActivatingPlayer();
        for (int x = 1; x <= X_LOOK; x++) {
            if (p != null && !enoughForX(sa, p, x)) return false;   // a bigger X only costs more
            if (targetableAt(sa, x)) return p == null || !Boolean.FALSE.equals(exactPlay(sa, p, x));
        }
        return false;
    }

    /**
     * Does the player choose an X that is paid: {X}, or, 0.3.3 (found with fb-0079), X loyalty (Sorin, Tamiyo: -X), X counters, X
     * energy, X artifacts to tap (Resonance Technician)? Those were never offered without a target of value 0.
     */
    static boolean paysX(SpellAbility sa) {
        forge.game.cost.Cost c = sa.getPayCosts();
        if (c == null) return false;
        return c.hasManaCost() && c.getTotalMana().countX() > 0 || c.hasXInAnyCostPart() && "Count$xPaid".equals(sa.getSVar("X"));
    }

    /** Is there enough loyalty, energy, artifacts to tap... for X = x (the mana is exactPlay's part)? True when it can't be told. */
    static boolean enoughForX(SpellAbility sa, Player p, int x) {
        for (forge.game.cost.CostPart part : sa.getPayCosts().getCostParts()) {   // not getMaxForNonManaX: with "X can't be 0" it turns a maximum of 0 into "no limit"
            if (!"X".equals(part.getAmount())) continue;
            Integer most = part.getMaxAmountX(sa, p, false);
            if (most != null && x > most) return false;
        }
        return true;
    }

    /** What an ability that only steals one target may say (see onlyMineAlready). "Untap", "gains haste"... do something to a creature of yours too. */
    private static final java.util.Set<String> JUST_STEALS = java.util.Set.of("AB", "Cost", "ValidTgts", "TgtPrompt", "SpellDescription", "StackDescription", "CostDesc", "PrecostDesc", "LoseControl", "SorcerySpeed", "Planeswalker", "Ultimate");

    /**
     * 0.3.3 (Simic Manipulator with two counters and nobody else's creature it could take: both your main phases and every last
     * chance before your turn asked): "gain control of target ..." when all it can take is yours already, owned and controlled.
     * True only when that is sure. It stays offered; only the end of your turn and the last chance before it don't wait for it.
     */
    static boolean onlyMineAlready(SpellAbility sa, Player me) {
        if (sa.getApi() != ApiType.GainControl || !sa.isActivatedAbility() || !sa.usesTargeting() || sa.getSubAbility() != null || sa.getPayCosts() == null) return false;
        Integer was = sa.getXManaCostPaid();
        try {
            Card host = sa.getHostCard();
            for (String k : sa.getMapParams().keySet()) if (!JUST_STEALS.contains(k) && !k.startsWith("AI")) return false;
            if (me.getSharedTeam().size() > 1 || sa.getMinTargets() != 1 || sa.getMaxTargets() != 1) return false;
            for (CostPart p : sa.getPayCosts().getCostParts()) {
                if (p instanceof CostPartMana || p instanceof CostTap) continue;
                // counters you would rather keep, and only from the card itself (a -1/-1 counter is good to be rid of)
                if (!(p instanceof CostRemoveCounter c) || !p.payCostFromSource() || c.counter == null
                        || !c.counter.is(forge.game.card.CounterEnumType.P1P1) && !c.counter.is(forge.game.card.CounterEnumType.LOYALTY)) return false;
            }
            if (host.hasKeyword(forge.game.keyword.Keyword.UNDYING)) return false;   // without its +1/+1 counter it comes back
            for (Trigger t : host.getTriggers()) if (t.getMode() == TriggerType.Untaps) return false;   // inspired: tapping it is worth something
            if (!paysX(sa)) return allMine(sa, me) && !rewarded(sa, host, me);
            int most = 0;
            while (most <= X_LOOK && enoughForX(sa, me, most + 1)) most++;
            if (most > X_LOOK) return false;   // X is paid with mana, or very many counters: not looked at
            boolean orLess = false, other = false;   // "power X or less": the highest X has every target a smaller one has
            java.util.regex.Matcher m = X_TARGET.matcher(sa.getParam("ValidTgts"));
            while (m.find()) if (m.group().endsWith("LEX")) orLess = true; else other = true;
            for (int x = orLess && !other ? most : 0; x <= most; x++) {
                sa.setXManaCostPaid(x);
                if (sa.getTargetRestrictions().hasCandidates(sa) && !allMine(sa, me)) return false;
            }
            return sa.getTargetRestrictions().hasCandidates(sa) && !rewarded(sa, host, me);
        } catch (RuntimeException e) {
            return false;
        } finally {
            sa.setXManaCostPaid(was);
        }
    }

    /** Everything it can target now (something, that is) is a card this player owns and controls, and none reacts to being targeted. */
    private static boolean allMine(SpellAbility sa, Player me) {
        List<forge.game.GameEntity> all = sa.getTargetRestrictions().getAllCandidates(sa);
        for (forge.game.GameEntity e : all) {
            if (!(e instanceof Card c) || c.getOwner() != me || c.getController() != me) return false;
            // yours only for now (Act of Treason on your own creature under their Control Magic): stealing it again keeps it
            if (!(AutoPay.field(c, "tempControllers") instanceof Map<?, ?> under) || under.values().stream().anyMatch(p -> p != me)) return false;
            if (AutoPay.field(c, "controller") instanceof Player base && base != me) return false;
            for (Trigger t : c.getTriggers()) if (t.getMode() == TriggerType.BecomesTarget || t.getMode() == TriggerType.BecomesTargetOnce) return false;
        }
        return !all.isEmpty();
    }

    /** Does any X have a target (whatever it costs)? */
    private static boolean anyXTarget(SpellAbility sa) {
        try {
            if (!xTargets(sa)) return false;
            for (int x = 0; x <= X_LOOK; x++) if (targetableAt(sa, x)) return true;
        } catch (RuntimeException e) {
            // the plain words
        }
        return false;
    }

    /** Does X decide what this spell can target ("target spell with mana value X")? */
    static boolean xTargets(SpellAbility sa) {
        if (!paysX(sa)) return false;
        for (SpellAbility s = sa; s != null; s = s.getSubAbility())
            if (s.usesTargeting() && X_TARGET.matcher(s.getParamOrDefault("ValidTgts", "")).find()) return true;
        return false;
    }

    /**
     * 0.3.3 (player report fb-0079, The Mycosynth Gardens: "copy of target artifact with mana value X"): the values of X that have
     * a target, when X must EQUAL something of the target; empty when X is free, when no value has one, or when it can't be told.
     */
    static List<Integer> onlyX(SpellAbility sa) {
        List<Integer> out = new java.util.ArrayList<>();
        try {
            if (!xTargets(sa)) return List.of();
            for (SpellAbility s = sa; s != null; s = s.getSubAbility()) {
                if (!s.usesTargeting()) continue;
                java.util.regex.Matcher m = X_TARGET.matcher(s.getParamOrDefault("ValidTgts", ""));
                while (m.find()) if (!m.group().endsWith("EQX")) return List.of();   // "X or less": a bigger X is a choice too
            }
            java.util.Set<Integer> look = new java.util.TreeSet<>();
            for (int x = 0; x <= X_LOOK; x++) look.add(x);
            for (Card c : sa.getHostCard().getGame().getCardsIn(List.of(ZoneType.Battlefield, ZoneType.Stack, ZoneType.Graveyard, ZoneType.Exile)))
                for (int v : new int[] { c.getCMC(), c.getNetPower(), c.getNetToughness() }) if (v > X_LOOK) look.add(v);
            for (int x : look) if (targetableAt(sa, x)) out.add(x);
            return out.size() == look.size() ? List.of() : out;   // every value: the target is optional
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    static boolean noLegalMode(SpellAbility sa) {
        try {
            if (sa == null || sa.getApi() != forge.game.ability.ApiType.Charm || sa.hasParam("MinCharmNum") || sa.hasParam("Optional")) return false;
            for (forge.game.spellability.AbilitySub m : forge.game.ability.effects.CharmEffect.makePossibleOptions(sa)) {
                if (m.getActivatingPlayer() == null && sa.getActivatingPlayer() != null) m.setActivatingPlayer(sa.getActivatingPlayer());
                if (ComputerUtilAbility.isFullyTargetable(m) || laterTargetable(m)) return false;
            }
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * The card's own casting condition, quoted ("Cast this spell only during combat."), when Forge says no and none of
     * the reasons above fits; otherwise the fallback.
     */
    private static String condition(Card card, String fallback) {
        String s = sentence(card, "(?i)(\\bonly (if|during|before|after|when|as|while|on)\\b|can't be cast|can be cast only|cast this spell only|activate only)");
        return s != null ? "Only when its condition is met: \"" + s + "\"" : fallback;
    }

    /** The first sentence of the card's rules text that matches (reminder text in parentheses left out), or null. */
    private static String sentence(Card card, String regex) {
        try {
            String text = card.getView() == null || card.getView().getText() == null ? "" : card.getView().getText();
            text = text.replaceAll("\\([^)]*\\)", " ");
            java.util.regex.Pattern p = java.util.regex.Pattern.compile(regex);
            for (String part : text.split("(?<=[.!])\\s*|\\n+")) {
                String t = part.trim();
                if (!t.isEmpty() && p.matcher(t).find()) return t.length() > 110 ? t.substring(0, 107) + "..." : t;
            }
        } catch (RuntimeException e) {
            // only a hint
        }
        return null;
    }

    private static String landReason(Game game, Player player, Card card, SpellAbility land) {
        if (!game.getPhaseHandler().isPlayerTurn(player)) return "Lands: only on your own turn";
        if (!player.canCastSorcery() && (land == null || !land.withFlash(card, player))) return "Lands: only in your main phase, with an empty stack";
        if (!player.getMaxLandPlaysInfinite() && player.getLandsPlayedThisTurn() >= player.getMaxLandPlays())
            return "You already played a land this turn";
        if (land != null && StaticAbilityCantBeCast.cantPlayLandAbility(land, card, player)) return "Something stops you playing lands right now";
        return null;
    }

    /** "Rule of Law stops you casting this right now" (a "can't be cast" static ability), or null. */
    private static String stoppedBy(Game game, Player player, Card card, SpellAbility spell) {
        String[] why = { null };
        BridgeController.castFromHere(card, spell, () -> { why[0] = stoppedByNow(game, player, card, spell); return true; });   // 0.3.3 (hunt batch 1 #6)
        return why[0];
    }

    private static String stoppedByNow(Game game, Player player, Card card, SpellAbility spell) {
        if (spell.checkRestrictions(card, player)) return null;
        for (Card ca : game.getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES)) {
            for (StaticAbility st : ca.getStaticAbilities()) {
                if (!st.checkConditions(StaticAbilityMode.CantBeCast)) continue;
                if (StaticAbilityCantBeCast.applyCantBeCastAbility(st, spell, card, player))
                    return ca == card ? ownRule(st) : ca.getName() + " stops you casting this right now";
            }
        }
        return "Something stops you casting this right now";
    }

    /** 0.3.3 (CO-22: Rakdos, Lord of Riots only said "Its own rules stop you casting this right now"): with the rule quoted. */
    private static String ownRule(StaticAbility st) {
        String rule = st.getParamOrDefault("Description", "").replace("CARDNAME", st.getHostCard().getName()).replace("NICKNAME", st.getHostCard().getName()).trim();
        return "Its own rules stop you casting this right now" + (rule.isEmpty() ? "" : ": \"" + rule + "\"");
    }

    /**
     * 0.3.3 (CO-1b: an X spell you may not cast from exile, the graveyard or the library was offered, and the click did
     * nothing): something stops this X spell or ability whatever X will be. A rule about mana value can depend on the X chosen
     * later, so it doesn't count (the option stays, as before).
     */
    static boolean stoppedForAnyX(Card card, SpellAbility sa, Player player) {
        boolean[] stopped = { false };
        BridgeController.castFromHere(card, sa, () -> {
            if (sa.checkRestrictions(player)) return true;
            java.util.Set<Card> from = new java.util.LinkedHashSet<>();
            for (Card c : player.getGame().getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES)) from.add(c);
            from.add(card);
            for (Card ca : from)
                for (StaticAbility st : ca.getStaticAbilities()) {
                    if ((st.getParamOrDefault("ValidCard", "") + st.getParamOrDefault("ValidSA", "")).contains("cmc") || st.hasParam("cmcGT")) continue;
                    if (sa.isSpell() ? st.checkConditions(StaticAbilityMode.CantBeCast) && StaticAbilityCantBeCast.applyCantBeCastAbility(st, sa, card, player)
                            : st.checkConditions(StaticAbilityMode.CantBeActivated) && StaticAbilityCantBeCast.applyCantBeActivatedAbility(st, sa, card, player)) stopped[0] = true;
                }
            return false;
        });
        return stopped[0];
    }

    /**
     * "Not enough mana (needs 2 more)" (X counted as 0; commander tax and cost changes included), or the colour case.
     * The shortfall is the fewest generic mana that, taken off the cost, makes Forge's own affordability test pass (so
     * Treasures and other any-colour sources count, and mana that can't pay for this spell, like a Powerstone's, does not);
     * if no amount of generic mana is the problem: "Not enough mana of the right colours".
     */
    private static String manaReason(SpellAbility sa, Player player, int[] avail) { return manaReason(sa, player, avail, null); }

    private static String manaReason(SpellAbility sa, Player player, int[] avail, ChainPay.Verdict known) {
        String r = manaReasonInner(sa, player, avail);
        // Player report (0.2.3, The Wise Mothman): Forge's test can be wrong (it would not chain filter lands). Say it as a
        // fact only when ChainPay checked every source and found no payment; otherwise say it might not be enough.
        try {
            ChainPay.Verdict v = known != null ? known : ChainPay.check(sa, player).verdict();
            if (r.startsWith("Not enough mana") && v == ChainPay.Verdict.UNKNOWN)   // YES here: an X spell at X = 1 (said as is)
                return unsure(r);
        } catch (RuntimeException e) {
            return unsure(r);
        }
        return r;
    }

    /** "Not enough mana (needs 1 more)" -> "Might not be enough mana (looks 1 short)": the wording when it isn't certain. */
    static String unsure(String r) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^Not enough mana \\(needs (\\d+) more(.*)\\)$").matcher(r);
        if (m.matches()) return "Might not be enough mana (looks " + m.group(1) + " short" + m.group(2) + ")";
        if (r.startsWith("Not enough mana")) return "Might not be enough mana" + r.substring("Not enough mana".length());
        return r;
    }

    /** The other way round (0.3.3, PC-20): the wording when it is certain. */
    static String sure(String r) {
        return r.replaceFirst("^Might not be enough mana \\(looks (\\d+) short", "Not enough mana (needs $1 more").replaceFirst("^Might not be enough mana", "Not enough mana");
    }

    private static String manaReasonInner(SpellAbility sa, Player player, int[] avail) {
        ChainPay.Board[] board = { null };
        try {
            if (sa.isEmerge()) {   // 0.3.3 (CA-19: "looks 6 short" ignored the creature you would sacrifice)
                int n = StackCost.emergeShort(sa, player, ChainPay.board(player));
                if (n > 0) return "Not enough mana (needs " + n + " more with emerge)";
            }
            forge.game.mana.ManaCostBeingPaid cost = StackCost.cost(sa, player, 0);
            StackCost.release(sa);
            int cheapest = 0;   // 0.3.3 (ST-20 C1): a Spree spell costs its cheapest mode too
            for (forge.game.mana.ManaCostBeingPaid c : CastQuestions.withEachMode(sa, player)) {
                int n = shortfall(sa, player, c, board);
                if (n > 0 && (cheapest == 0 || n < cheapest)) cheapest = n;
            }
            int generic = cost.getGenericManaAmount();
            if (avail[0] == Integer.MIN_VALUE) avail[0] = ComputerUtilMana.getAvailableManaEstimate(player, true);
            int more = cost.getConvertedManaCost() - Math.max(0, avail[0]);
            // R19 rules (#9, the owner's Starstorm "needs 1 more" with only a Plains): a colour none of your untapped sources
            // makes is the real blocker; say it, with the shortfall counting those shards (they can't be paid at all now)
            List<String> missing = new java.util.ArrayList<>();
            int unpayable = missingColours(sa, player, missing);
            // R19 rules (#9): an X spell payable only with X = 0 (BridgeController.playableAbilities marks it not affordable)
            forge.card.mana.ManaCost total = sa.getPayCosts().getTotalMana();
            if (unpayable == 0 && total != null && total.countX() > 0 && ComputerUtilMana.canPayManaCost(sa, player, 0, false)) {
                // payability audit 0.2.4 (N1): the fewest extra mana that pays X = 1 with the real cost, not the estimate
                int n = shortfall(sa, player, StackCost.cost(sa, player, 1), board);
                int need = total.getCMC() + total.countX() - Math.max(0, avail[0]) - player.getManaPool().totalMana();
                return "Not enough mana for X of 1 or more (needs " + (n > 0 ? n : Math.max(1, need)) + " more)";
            }
            // payability audit 0.2.4 (N1): Forge's estimate counts lands of the wrong colour and mana that can't pay this
            // (Plaza of Heroes, Powerstones), so "needs N more" was too small; it is now the fewest extra mana (of any colour)
            // that makes the real cost payable (ChainPay's exact check with that much extra mana)
            if (unpayable > 0) {
                int n = shortfall(sa, player, cost, board);
                return "Not enough mana (needs " + Math.max(cheapest, n > 0 ? n : Math.max(more, unpayable)) + " more; no untapped source of yours makes "
                        + BridgeController.andList(missing).replace(" and ", " or ") + ")";
            }
            if (cheapest > 0) return "Not enough mana (needs " + cheapest + " more)";
            // the fewest extra mana of any kind (colourless counts) that makes it payable: then any extra mana does it. With
            // extra mana in the pool (not generic taken off the cost): one more mana can start a chain of filter lands
            int any = shortfall(sa, player, cost, board, forge.card.mana.ManaAtom.COLORLESS);
            if (any > 0) return "Not enough mana (needs " + any + " more)";
            if (any < 0) {   // ChainPay can't tell: Forge's test with generic mana taken off the cost
                int lo = 1, hi = generic;
                java.util.function.IntPredicate less = n -> {
                    forge.game.mana.ManaCostBeingPaid c = new forge.game.mana.ManaCostBeingPaid(cost);
                    c.decreaseGenericMana(n);
                    return ChainPay.payable(sa, player, c, board);
                };
                if (hi >= 1 && less.test(hi)) {
                    while (lo < hi) { int mid = (lo + hi) / 2; if (less.test(mid)) hi = mid; else lo = mid + 1; }
                    return "Not enough mana (needs " + lo + " more)";
                }
            }
            if ((generic == 0 && more > 0) || (generic > 0 && more > generic)) {
                int n = shortfall(sa, player, cost, board);
                return "Not enough mana (needs " + (n > 0 ? n : more) + " more)";
            }
            return "Not enough mana of the right colours";
        } catch (RuntimeException e) {
            return "Not enough mana";
        }
    }

    /**
     * Payability audit 0.2.4 (N1): the fewest extra mana units of any colour that make this cost payable (ChainPay's exact
     * check with that many extra any-colour mana in the pool), or -1 when it can't be told (ChainPay off, or not even the
     * whole cost in extra mana is enough by its check).
     */
    static int shortfall(SpellAbility sa, Player player, forge.game.mana.ManaCostBeingPaid cost, ChainPay.Board[] board) {
        return shortfall(sa, player, cost, board, forge.card.mana.ManaAtom.ALL_MANA_COLORS | forge.card.mana.ManaAtom.COLORLESS);
    }

    /** As shortfall, with extra mana of these types only (ManaAtom bits; COLORLESS: mana that pays generic costs only). */
    static int shortfall(SpellAbility sa, Player player, forge.game.mana.ManaCostBeingPaid cost, ChainPay.Board[] board, int mask) {
        try {
            if (!ChainPay.ENABLED || cost == null) return -1;
            if (board[0] == null) board[0] = ChainPay.board(player);
            ChainPay.Board b = board[0];
            java.util.function.IntPredicate with = n -> {
                List<ChainPay.Unit> extra = new java.util.ArrayList<>();
                for (int i = 0; i < n; i++)
                    extra.add(new ChainPay.Unit(mask, false, null, null, null));
                b.pool.addAll(extra);
                try {
                    return ChainPay.check(b, sa, player, new forge.game.mana.ManaCostBeingPaid(cost)).verdict() == ChainPay.Verdict.YES;
                } finally {
                    b.pool.removeAll(extra);
                }
            };
            int hi = Math.max(1, cost.getConvertedManaCost());
            if (!with.test(hi)) return -1;
            int lo = 1;
            while (lo < hi) { int mid = (lo + hi) / 2; if (with.test(mid)) hi = mid; else lo = mid + 1; }
            return lo;
        } catch (RuntimeException e) {
            return -1;
        }
    }

    /**
     * R19 rules (#9): how many coloured shards of this ability's mana cost no untapped mana source of the player (nor the
     * mana pool) can pay, adding the colour names to out ("red", "white or blue" for hybrid). Generic, X, snow, {2/W} and
     * Phyrexian shards never count (they can be paid otherwise); a "spend mana as though it were mana of any type" play
     * permission (Gonti) counts nothing. Only a hint: 0 on any doubt.
     */
    static int missingColours(SpellAbility sa, Player player, List<String> out) {
        try {
            if (sa.getPayCosts() == null || !sa.getPayCosts().hasManaCost()) return 0;
            StaticAbility may = sa.getMayPlay();
            if (may != null && (may.hasParam("MayPlayIgnoreColor") || may.hasParam("MayPlayIgnoreType"))) return 0;
            forge.card.mana.ManaCost mc = sa.getPayCosts().getTotalMana();
            java.util.Set<String> have = forge.ai.ComputerUtilCost.getAvailableManaColors(player, (List<Card>) null);
            byte mask = 0;
            for (String c : have) mask |= forge.card.MagicColor.fromName(c);
            for (byte b : forge.card.MagicColor.WUBRG) if (player.getManaPool().getAmountOfColor(b) > 0) mask |= b;
            boolean colorless = have.contains(forge.card.MagicColor.Constant.COLORLESS);
            int n = missingShards(mc, mask, colorless, out);
            // 0.3.3 (player report, Eluge: Fact or Fiction "no untapped source of yours makes blue" though her discount pays
            // the {U}): the printed cost has a colour you can't make; what counts is the cost with its reductions
            if (n > 0) {
                List<String> real = new java.util.ArrayList<>();
                List<forge.card.mana.ManaCostShard> shards = realShards(sa, player);
                int left = shards == null ? n : missingShards(shards, mask, colorless, real);
                if (shards != null && left < n) { n = left; out.clear(); out.addAll(real); }
            }
            return n;
        } catch (RuntimeException e) {
            out.clear();
            return 0;
        }
    }

    /** The mana symbols of the cost as it would really be paid (X = 0); null when that can't be told. */
    private static List<forge.card.mana.ManaCostShard> realShards(SpellAbility sa, Player player) {
        try {
            Object[] out = { null };
            Runnable r = () -> out[0] = StackCost.cost(sa, player, 0).getUnpaidShards();
            if (player.getController() != null && player.getController().isAI()) r.run();
            else player.runWithController(r, new forge.ai.PlayerControllerAi(player.getGame(), player, player.getOriginalLobbyPlayer()));
            @SuppressWarnings("unchecked") List<forge.card.mana.ManaCostShard> l = (List<forge.card.mana.ManaCostShard>) out[0];
            return l;
        } catch (RuntimeException e) {
            return null;
        } finally {
            StackCost.release(sa);
        }
    }

    /** missingColours for these symbols: mask and colorless say what the player's mana can be. */
    private static int missingShards(Iterable<forge.card.mana.ManaCostShard> shards, byte mask, boolean colorless, List<String> out) {
        try {
            int n = 0;
            for (forge.card.mana.ManaCostShard s : shards) {
                if (s.isGeneric() || s.isPhyrexian()) continue;
                boolean ok = (s.isColorless() && colorless);
                for (byte b : forge.card.MagicColor.WUBRG) if (s.isColor(b) && (mask & b) != 0) ok = true;
                if (ok) continue;
                n++;
                List<String> names = new java.util.ArrayList<>();
                for (byte b : forge.card.MagicColor.WUBRG) if (s.isColor(b)) names.add(forge.card.MagicColor.toLongString(b).toLowerCase());
                if (s.isColorless()) names.add("colorless mana");
                String name = String.join(" or ", names);
                if (!name.isEmpty() && !out.contains(name)) out.add(name);
            }
            return n;
        } catch (RuntimeException e) {
            out.clear();
            return 0;
        }
    }

    /**
     * R19 rules (#9, owner report: main phase 1 waited with one Plains and nothing castable): is this option something the
     * player could really do now, for "End my turn automatically"? Forge's affordable flag counts; when it says no, the
     * available-mana estimate (colours ignored, for "mana of any type", cost reductions and the like) only counts when the
     * colours are there too (Banefire's {R} with only a Plains is not a play). An X spell counts with X = 1 (Banefire for 0
     * is not a play), except a noncreature artifact (Chalice of the Void at 0 is). Convoke / delve / improvise always count.
     * avail = Forge's estimate of the mana the player can make (colours ignored).
     * Payability audit 0.2.4: when it can be told, the answer is exact for the real cost (CastBack.payableAt: commander tax,
     * reducers, Sphere / Thalia, how many sources of each colour, chained filters); the estimate is only the fallback.
     */
    static boolean realPlay(SpellAbility sa, Player player, boolean affordable, int avail) {
        if (!affordable) {   // 0.3.3 (channel review of hunt #7): only the kicked version has a target: that is the cost to reach
            List<SpellAbility> kicked = kickedOnly(sa, player);
            for (SpellAbility k : kicked) if (realPlay(k, player, false, avail)) return true;
            if (!kicked.isEmpty()) return false;
        }
        if (sa.isManaAbility()) return false;
        if (sa.getPayCosts() == null || !sa.getPayCosts().hasManaCost()) return affordable;
        Card host = sa.getHostCard();
        if (host != null && sa.isSpell() && (host.hasKeyword(forge.game.keyword.Keyword.CONVOKE) || host.hasKeyword(forge.game.keyword.Keyword.DELVE)
                || host.hasKeyword(forge.game.keyword.Keyword.IMPROVISE))
                && ChainPay.canHelpPay(host, player)) return true;   // 0.3.3 (hunt batch 1 #10): only with something to convoke, delve or improvise with
        forge.card.mana.ManaCost mc = sa.getPayCosts().getTotalMana();
        int xs = mc == null ? 0 : mc.countX();
        avail += player.getManaPool().totalMana();   // floating mana pays too
        if (affordable && xs == 0) return true;
        if (mc == null) return affordable;
        // 0.3.3 (staples audit #7): a search at X = 0 is a real play (Green Sun's Zenith for Dryad Arbor), like a noncreature artifact
        // 0.3.3 (Talon of Pain without counters, tapped out: your turn waited): not an artifact's ability when you choose its X and 0 surely
        // does nothing. An X that counts something (Bargaining Table) stays as it was
        boolean chosen = xs > 0 && host != null && (sa.getSVar("X").isEmpty() ? host.getSVar("X") : sa.getSVar("X")).startsWith("Count$xPaid");
        int xMin = host != null && host.isArtifact() && !host.isCreature() && !(chosen && sa.isAbility() && atZero(sa) == AtZero.NOTHING)
                || sa.getApi() == forge.game.ability.ApiType.ChangeZone && sa.getParamOrDefault("Origin", "").contains("Library")
                || xs > 0 && atZero(sa, true) == AtZero.SOMETHING ? 0 : 1;   // 0.3.3 (channel review: Pernicious Deed for 0 against tokens)
        if (chosen && xMin > 0 && !enoughForX(sa, player, 1)) return false;   // no counter to remove for X: it can only be 0
        // payability audit 0.2.4 (R1, R3, R4, F): the real cost (commander tax, reducers, Sphere / Thalia, X = 1) checked
        // exactly (Forge's test, then ChainPay, then the generic mana the sources can really spend) when that can be told;
        // the printed mana value against the estimate only when it can't
        Boolean exact = exactPlay(sa, player, xs > 0 ? xMin : 0);
        if (exact != null) return exact;
        // an X spell Forge can pay at X = 0 but not at X = 1, and ChainPay can't tell: like any other spell Forge says no to
        // and ChainPay can't confirm, it doesn't glow (it stays clickable; BridgeController's maybe / "?" comes from the
        // affordable = false path below)
        if (affordable && xs > 0 && xMin > 0) return false;
        int cmc = realManaValue(sa, player, xs > 0 ? xMin : 0, mc.getCMC() + xs * xMin);
        if (affordable) return cmc <= avail;   // Forge counts X as 0: is X = 1 within reach?
        if (missingColours(sa, player, new java.util.ArrayList<>()) > 0) return false;
        return cmc <= avail;
    }

    /** What an X spell or ability does for X = 0 (see atZero). */
    enum AtZero { NOTHING, SOMETHING, UNSURE }

    /** 0.3.3: the label of an option that only X = 0 can be paid for, when X = 0 may still do something. */
    static final String ONLY_ZERO = "X can only be 0 right now";

    /** The parts of an ability that do nothing at all when this number is 0. */
    private static final Map<ApiType, String> HOW_MUCH = Map.ofEntries(Map.entry(ApiType.DealDamage, "NumDmg"), Map.entry(ApiType.DamageAll, "NumDmg"), Map.entry(ApiType.PreventDamage, "Amount"),
            Map.entry(ApiType.Token, "TokenAmount"), Map.entry(ApiType.Draw, "NumCards"), Map.entry(ApiType.Discard, "NumCards"), Map.entry(ApiType.Mill, "NumCards"),
            Map.entry(ApiType.GainLife, "LifeAmount"), Map.entry(ApiType.LoseLife, "LifeAmount"), Map.entry(ApiType.PutCounter, "CounterNum"), Map.entry(ApiType.PutCounterAll, "CounterNum"),
            Map.entry(ApiType.RemoveCounter, "CounterNum"), Map.entry(ApiType.Dig, "DigNum"), Map.entry(ApiType.Scry, "ScryNum"), Map.entry(ApiType.Surveil, "Amount"), Map.entry(ApiType.Investigate, "Num"),
            Map.entry(ApiType.Radiation, "Num"), Map.entry(ApiType.Sacrifice, "Amount"), Map.entry(ApiType.Mana, "Amount"), Map.entry(ApiType.RearrangeTopOfLibrary, "NumCards"),
            Map.entry(ApiType.Repeat, "MaxRepeat"), Map.entry(ApiType.Counter, "UnlessCost"));   // "counter it unless they pay {0}"

    private static final java.util.Set<TriggerType> CAST = java.util.EnumSet.of(TriggerType.SpellCast, TriggerType.SpellCastOrCopy, TriggerType.SpellAbilityCast, TriggerType.AbilityCast);

    /**
     * 0.3.3 (channel review: tapped out, Pernicious Deed gave no stop against ten attacking tokens; Electrodominance for {R}{R}
     * with Living End in hand was a sure no; Genesis Wave for {G}{G}{G} glowed): what paying X = 0 is worth. One answer for
     * the glow (realPlay), the stop, the label and the end of your turn (BridgeController.playableAbilities).
     * SOMETHING, only when it can be seen on the table: the spell or ability destroys, returns, exiles, counters or steals a
     * target, or destroys (damages, returns) everything of a kind, and a card of an opponent is there for it.
     * NOTHING, only when it is sure: X can't be 0, there is no target, or every part comes to nothing (an amount of 0, or cards
     * you can see, of which none fits), and nothing of yours rewards the play itself (Monastery Mentor, prowess, Blood Artist
     * for a sacrifice). UNSURE, everything else: it stops you when there is a threat and never lets your turn end by itself,
     * but it doesn't glow.
     * "Not sure" always comes from a card on the table, never from the X card alone when all its parts are amounts of 0:
     * a trigger of yours that could see the play (heard), its costs, targets or moves (rewarded), a 0/0 token entering or
     * dying (partAtZero), or a static that keeps the 0/0 alive or makes your creatures bigger (couldBe, grows).
     */
    static AtZero atZero(SpellAbility sa) { return atZero(sa, false); }

    /** glow: only SOMETHING matters to the caller, so your triggers aren't looked at (realPlay asks for every X card at every priority). */
    private static AtZero atZero(SpellAbility sa, boolean glow) {
        Integer was = sa.getXManaCostPaid();
        try {
            sa.setXManaCostPaid(0);
            Card host = sa.getHostCard();
            Player me = sa.getActivatingPlayer() != null ? sa.getActivatingPlayer() : host.getController();
            if (sa.getPayCosts() != null && sa.getPayCosts().hasManaCost() && sa.getPayCosts().getCostMana().getXMin() > 0) return AtZero.NOTHING;
            if (xTargets(sa) && flagBranchTargetable(sa, true) == null && !ComputerUtilAbility.isFullyTargetable(sa)) return AtZero.NOTHING;
            if (sa.getApi() == ApiType.PermanentCreature) return glow || !diesAtOnce(sa, host, me) || rewarded(sa, host, me) ? AtZero.UNSURE : AtZero.NOTHING;
            boolean unsure = glow;
            for (SpellAbility s = sa; s != null; s = s.getSubAbility()) {
                AtZero part = partAtZero(s, host, me);
                if (part == AtZero.SOMETHING) return part;
                if (part == AtZero.UNSURE) unsure = true;
            }
            return unsure || rewarded(sa, host, me) ? AtZero.UNSURE : AtZero.NOTHING;
        } catch (RuntimeException e) {
            return AtZero.UNSURE;
        } finally {
            sa.setXManaCostPaid(was);
        }
    }

    /** One part of the ability, with X = 0 set on it. */
    private static AtZero partAtZero(SpellAbility s, Card host, Player me) {
        ApiType api = s.getApi();
        if (api == null || !s.getAdditionalAbilityLists().isEmpty()) return AtZero.UNSURE;   // modes, votes...
        switch (api) {
            case Cleanup, StoreSVar, Shuffle, DamageResolve, BlankLine -> { return AtZero.NOTHING; }
            default -> { }
        }
        boolean condition = false;
        for (String k : s.getMapParams().keySet()) condition |= k.startsWith("Condition") && !k.equals("ConditionDescription");
        if (condition) {   // "if X is 5 or more" is a sure no; a condition about the target or the board isn't
            if (!s.hasParam("ConditionCheckSVar") || s.hasParam("ConditionDefined") || s.hasParam("ConditionPresent") || s.getActivatingPlayer() == null || !readable(s, host, s.getParam("ConditionCheckSVar"))) return AtZero.UNSURE;
            if (!s.metConditions()) return AtZero.NOTHING;
        }
        String much = HOW_MUCH.get(api);
        if (much != null && zero(s, host, much)) return AtZero.NOTHING;
        if (s.hasParam("UnlessCost")) return zero(s, host, "UnlessCost") && !s.hasParam("UnlessSwitched") ? AtZero.NOTHING : AtZero.UNSURE;   // Excise: they pay {0}
        if ((api == ApiType.Pump || api == ApiType.PumpAll) && (s.hasParam("NumAtt") || s.hasParam("NumDef")) && !s.hasParam("KW") && !s.hasParam("AtEOT")   // Puffer Extract for {0} still destroys your creature
                && (!s.hasParam("NumAtt") || zero(s, host, "NumAtt")) && (!s.hasParam("NumDef") || zero(s, host, "NumDef"))) return AtZero.NOTHING;
        // a 0/0 token, or your own creatures made 0/0 (Slime Molding, Mirror Entity, Minsc): they only die
        boolean own = api == ApiType.Token || api == ApiType.Animate && s.usesTargeting() && s.getParamOrDefault("ValidTgts", "").matches("[^,]*YouCtrl[^,]*") || !s.usesTargeting() && (api == ApiType.Animate && "Self".equals(s.getParamOrDefault("Defined", "Self"))
                || api == ApiType.AnimateAll && s.getParamOrDefault("ValidCards", "").matches("[^,]*YouCtrl[^,]*"));
        if (own && zero(s, host, api == ApiType.Token ? "TokenToughness" : "Toughness")) {
            if (api != ApiType.Token) return listens(me, null, CastWhy::onDeath) || s.hasParam("AddAllCreatureTypes") && grows(me) ? AtZero.UNSURE : AtZero.NOTHING;
            // 0.3.3 (X = 0 family): the token enters before it dies (Impact Tremors), and Glorious Anthem keeps it alive
            String script = s.getParamOrDefault("TokenScript", "");
            return listens(me, null, t -> (t.getMode() == TriggerType.TokenCreated || t.getMode() == TriggerType.TokenCreatedOnce) && t.matchesValidParam("ValidPlayer", me)
                    || (onDeath(t) || t.getMode() == TriggerType.ChangesZone && "Battlefield".equals(t.getParam("Destination")) || t.getMode() == TriggerType.ChangesZoneAll && "Battlefield".equals(t.getParam("Destination")))
                    && couldBe(t.getParamOrDefault("ValidCard", t.getParamOrDefault("ValidCards", "Card")), script))
                    || lords(me).stream().anyMatch(st -> couldBe(st.getParam("Affected"), script)) || changes(me, script) ? AtZero.UNSURE : AtZero.NOTHING;
        }
        if (api == ApiType.ChangeZone && "Stack".equals(s.getParam("Origin")) && !s.usesTargeting()) return AtZero.NOTHING;   // the spell itself: exiled, or shuffled away
        return s.usesTargeting() && !s.hasParam("ChangeType") && api != ApiType.ChangeZoneAll && api != ApiType.DamageAll && api != ApiType.DestroyAll ? targetsAtZero(s, host, me) : cardsAtZero(s, host, me);
    }

    /** Targets: none at all is a sure no; an opponent's card is worth it when the part removes, counters or steals it. */
    private static AtZero targetsAtZero(SpellAbility s, Card host, Player me) {
        if (s.hasParam("TargetMax") && zero(s, host, "TargetMax") || s.getTargetRestrictions().getNumCandidates(s) == 0) return AtZero.NOTHING;
        String from = s.getParamOrDefault("Origin", "");
        ApiType api = s.getApi();
        if (api != ApiType.Destroy && api != ApiType.GainControl && api != ApiType.Counter && !(api == ApiType.ChangeZone && (from.equals("Battlefield") || from.equals("Stack")))) return AtZero.UNSURE;
        for (forge.game.GameEntity e : s.getTargetRestrictions().getAllCandidates(s))
            if (e instanceof Card c && c.isInZone(ZoneType.Battlefield) && !me.sharesTeamWith(c.getController())
                    && !(api == ApiType.Destroy && c.hasKeyword(forge.game.keyword.Keyword.INDESTRUCTIBLE))) return AtZero.SOMETHING;
        if (s.getTargetRestrictions().getZone().contains(ZoneType.Stack))
            for (forge.game.spellability.SpellAbilityStackInstance i : me.getGame().getStack())
                if (!me.sharesTeamWith(i.getActivatingPlayer()) && s.canTargetSpellAbility(i.getSpellAbility())) return AtZero.SOMETHING;
        return AtZero.UNSURE;
    }

    /** A part about cards of a kind in zones you can see (your own hand too): none there is a sure no. */
    private static AtZero cardsAtZero(SpellAbility s, Card host, Player me) {
        String filter, from;
        boolean all = false, free = false;
        switch (s.getApi()) {
            case DestroyAll, DamageAll, SacrificeAll -> { filter = s.getParam("ValidCards"); from = "Battlefield"; all = true; }
            case ChangeZoneAll -> { filter = s.getParam("ChangeType"); from = s.getParam("Origin"); all = true; }
            case ChangeZone -> { filter = s.usesTargeting() || s.hasParam("Defined") || s.hasParam("DefinedPlayer") ? null : s.getParam("ChangeType"); from = s.getParam("Origin"); }
            case Clone -> { filter = s.getParam("Choices"); from = s.getParamOrDefault("ChoiceZone", "Battlefield"); }
            case Play -> {   // Electrodominance: a card of your hand with mana value 0
                filter = s.getParamOrDefault("ValidSA", "").matches("[^,]*cmc(LE|EQ)X") ? s.getParam("Valid") : null;
                from = s.getParamOrDefault("ValidZone", "Hand");
                free = true;
            }
            default -> { return AtZero.UNSURE; }
        }
        if (filter == null || from == null || s.hasParam("ValidPlayers") || filter.matches(".*(Target|Chosen|Named).*")) return AtZero.UNSURE;
        boolean found = false;
        for (ZoneType z : ZoneType.listValueOf(from)) {
            boolean hand = z == ZoneType.Hand && !all;
            if (!hand && z != ZoneType.Battlefield && z != ZoneType.Graveyard && z != ZoneType.Exile && z != ZoneType.Command) return AtZero.UNSURE;   // what is there isn't yours to know
            for (Card c : hand ? me.getCardsIn(z) : me.getGame().getCardsIn(z)) {
                if (hand && c == host || free && c.getCMC() > 0 || !c.isValid(filter.split(","), me, host, s)) continue;
                if (s.getApi() == ApiType.DestroyAll && c.hasKeyword(forge.game.keyword.Keyword.INDESTRUCTIBLE)) continue;   // Darksteel Citadel
                if (all && z == ZoneType.Battlefield && !s.usesTargeting() && !me.sharesTeamWith(c.getController())) return AtZero.SOMETHING;
                found = true;
            }
        }
        return found ? AtZero.UNSURE : AtZero.NOTHING;
    }

    /** Is this number there, readable, and 0? */
    private static boolean zero(SpellAbility s, Card host, String param) {
        if (!s.hasParam(param)) return false;
        String n = s.getParam(param).replaceFirst("^[+-]", "");
        return (n.matches("\\d+") || readable(s, host, n)) && forge.game.ability.AbilityUtils.calculateAmount(host, n, s) == 0;
    }

    /** Numbers only known once the targets are chosen or the costs are paid: they read as 0 before. */
    private static final java.util.regex.Pattern LATER = java.util.regex.Pattern.compile("Target|Chosen|Sacrificed|Discarded|Exiled|Returned|Tapped|Revealed|Spent|Converge");

    /** Can this script number be worked out now? */
    private static boolean readable(SpellAbility s, Card host, String name) {
        for (int i = 0; i < 4; i++) {
            String how = s.getSVar(name).isEmpty() ? host.getSVar(name) : s.getSVar(name);
            if (how.isEmpty() || LATER.matcher(how).find()) return false;
            if (!how.startsWith("SVar$")) return true;
            name = how.substring(5).split("/")[0];
        }
        return false;
    }

    /** Is the play itself worth something, whatever X is: a trigger of yours on it or on its costs, or a cost we don't know? */
    private static boolean rewarded(SpellAbility sa, Card host, Player me) {
        if (heard(sa, host, me)) return true;
        if (sa.isSpell()) for (Trigger t : host.getTriggers()) if (CAST.contains(t.getMode()) && ownTriggerCounts(t, host, me)) return true;
        if (sa.getPayCosts() != null && paid(sa.getPayCosts(), sa, host, me)) return true;
        List<StaticAbility> taxes = new java.util.ArrayList<>();   // "spells that target this cost an additional 3 life" (Terror of the Peaks)
        for (Card c : me.getGame().getCardsIn(List.of(ZoneType.Battlefield, ZoneType.Command))) for (StaticAbility st : c.getStaticAbilities()) {
            if (!st.checkMode(StaticAbilityMode.RaiseCost) || !st.hasParam("Cost") || !st.checkConditions() || !st.matchesValidParam("Activator", me)
                    || !st.matchesValidParam("ValidCard", host) || !st.matchesValidParam("ValidSpell", sa)
                    || st.hasParam("Type") && !st.getParam("Type").equals(sa.isSpell() ? "Spell" : "Ability")) continue;
            if (st.hasParam("ValidTarget")) taxes.add(st);
            else if (paid(new Cost(st.getParam("Cost"), sa.isAbility()), sa, null, me)) return true;
        }
        // 0.3.3 (reading: Heat Ray for 0 kills Phantasmal Bear, and the turn ended): being targeted is enough
        for (SpellAbility s = sa; s != null; s = s.getSubAbility()) {
            if (!s.usesTargeting() || s.hasParam("TargetMax") && zero(s, host, "TargetMax")) continue;
            if (listens(me, null, t -> t.getMode() == TriggerType.BecomesTarget || t.getMode() == TriggerType.BecomesTargetOnce || t.getMode() == TriggerType.CommitCrime)) return true;
            for (forge.game.GameEntity e : s.getTargetRestrictions().getAllCandidates(s)) {
                for (StaticAbility st : taxes) if (st.matchesValidParam("ValidTarget", e) && paid(new Cost(st.getParam("Cost"), sa.isAbility()), sa, null, me)) return true;
                if (!(e instanceof Card c)) continue;
                for (Trigger t : c.getTriggers())
                    if ((t.getMode() == TriggerType.BecomesTarget || t.getMode() == TriggerType.BecomesTargetOnce) && t.getKeyword() == null) return true;   // ward: only what paying for it gives you
                if (c.getController().isOpponentOf(me)) for (forge.game.keyword.KeywordInterface k : c.getKeywords(forge.game.keyword.Keyword.WARD))
                    if (k instanceof forge.game.keyword.Ward w) for (Cost cost : w.getCosts() != null ? w.getCosts().values() : Collections.singletonList(w.getCost()))
                        if (cost != null && paid(cost, sa, null, me)) return true;
            }
        }
        return false;
    }

    /** Does paying this give you something? host: whose own cost it is; null for a cost put on top (a tax, ward). */
    private static boolean paid(Cost cost, SpellAbility sa, Card host, Player me) {
        for (CostPart p : cost.getCostParts()) {
            // 0.3.3 (X = 0 family: Corrosive Gale's {G/P} with Font of Agonies): 2 life can pay it; K'rrik does that for every {B}
            if (p instanceof CostPartMana mana && me.canPayLife(2, false, sa) && ChainPay.lifePays(new forge.game.mana.ManaCostBeingPaid(mana.getMana()), me) && paysLife(me)) return true;
            if (p instanceof CostPartMana || host != null && "X".equals(p.getAmount()) && sa.getSVar("X").startsWith("Count$xPaid")) continue;   // 0 life, 0 counters, 0 cards
            Card self = p.payCostFromSource() ? host : null;
            if (p instanceof CostTap) {
                if (listens(me, host, t -> t.getMode() == TriggerType.Taps || t.getMode() == TriggerType.TapAll)) return true;
            } else if (p instanceof CostUntap) {
                if (listens(me, host, t -> t.getMode() == TriggerType.Untaps)) return true;
            } else if (p instanceof CostPayLife) {
                if (paysLife(me) && (host != null || !p.getAmount().matches("\\d+") || me.canPayLife(Integer.parseInt(p.getAmount()), false, sa))) return true;
            } else if (p instanceof CostRemoveCounter) {
                if (listens(me, self, t -> t.getMode() == TriggerType.CounterRemoved || t.getMode() == TriggerType.CounterRemovedOnce)) return true;
            } else if (p instanceof CostExile exile) {
                if (listens(me, self, t -> t.getMode() == TriggerType.Exiled || moves(t) && to(t, "Destination", "Exile") && exile.getFrom().stream().anyMatch(z -> to(t, "Origin", z.name())))) return true;
            } else if (p instanceof CostSacrifice) {
                if (listens(me, p.payCostFromSource() ? host : null, CastWhy::onDeath)) return true;
            } else if (p instanceof CostDiscard) {
                if (listens(me, null, t -> t.getMode() == TriggerType.Discarded || t.getMode() == TriggerType.DiscardedAll)) return true;
                for (Card c : me.getCardsIn(ZoneType.Hand)) if (c.hasKeyword(forge.game.keyword.Keyword.MADNESS)) return true;
            } else return true;
        }
        return false;
    }

    /** A trigger of yours on paying or losing life yourself. */
    private static boolean paysLife(Player me) {
        return listens(me, null, t -> (t.getMode() == TriggerType.LifeLost || t.getMode() == TriggerType.LifeLostAll || t.getMode() == TriggerType.PayLife) && t.matchesValidParam("ValidPlayer", me));
    }

    /** Words about a spell or ability that only become true while it is cast: before that they can't say no. */
    private static final java.util.regex.Pattern AT_CAST = java.util.regex.Pattern.compile("^!?(wasCast|CastSa|MayPlaySource|kicked|Kicked|ManaSpent|ManaFrom|singleTarget|numTargets|IsTargeting|SacrificedToPay|CountersRemovedToPay|Modal|ThisTurnCast)");
    private static final java.util.regex.Pattern CAST_FROM = java.util.regex.Pattern.compile("(!?)wasCastFrom(Your|Their)?(Hand|Graveyard|Exile|Library|Command)(ByYou)?");

    /**
     * 0.3.3 (X = 0 family; Elrond, Moon-Reader draws a card for Mirror Entity's {0}): could a trigger of yours see this being
     * cast or activated? Asked before the cast, so what is only known during it (mana spent, targets chosen) counts as a yes.
     * A sure no: it isn't about such a card, not this turn, used up this turn, its targets can't be had, or not from this zone.
     */
    private static boolean heard(SpellAbility sa, Card host, Player me) {
        Game game = me.getGame();
        for (Card c : me.getCardsIn(List.of(ZoneType.Battlefield, ZoneType.Command, ZoneType.Graveyard, ZoneType.Exile))) for (Trigger t : c.getTriggers()) {
            if (!CAST.contains(t.getMode()) || (sa.isSpell() ? t.getMode() == TriggerType.AbilityCast : t.getMode() != TriggerType.SpellAbilityCast && t.getMode() != TriggerType.AbilityCast)) continue;
            if (sa.isSpell() && c == host && t.getParamOrDefault("ValidCard", "").contains("Card.Self")) continue;   // ownTriggerCounts
            if ((c.isInZone(ZoneType.Graveyard) || c.isInZone(ZoneType.Exile)) && !t.hasParam("TriggerZones")) continue;   // Aurora Eidolon says where it works
            if (!t.zonesCheck(game.getZoneOf(c)) || !now(t, game) || !t.matchesValidParam("ValidActivatingPlayer", me)) continue;
            if (mayMatch(t, "ValidCard", host, host, me) && mayMatch(t, "ValidSA", sa, host, me) && targetsMay(t, sa, host)) return true;
        }
        // where the spell goes: to your graveyard afterwards, or out of it when it is cast from there
        if (sa.isSpell() && !host.isPermanent() && listens(me, host, t -> moves(t) && to(t, "Origin", "Stack") && to(t, "Destination", "Graveyard"))) return true;
        if (sa.isSpell() && host.isInZone(ZoneType.Graveyard) && listens(me, host, t -> moves(t) && to(t, "Origin", "Graveyard") && to(t, "Destination", "Stack"))) return true;
        if (!sa.isSpell() || !listens(me, null, t -> t.getMode() == TriggerType.ManaExpend)) return false;
        int spent = me.getExpentThisTurn(), more = realManaValue(sa, me, 0, host.getManaCost().getCMC());
        return listens(me, null, t -> t.getMode() == TriggerType.ManaExpend && t.matchesValidParam("Player", me)
                && Integer.parseInt(t.getParam("Amount")) > spent && Integer.parseInt(t.getParam("Amount")) <= spent + more);
    }

    /** Can it trigger at this moment (whose turn, which phase), and hasn't it used up its "only once each turn"? */
    private static boolean now(Trigger t, Game game) { return t.phasesCheck(game) && t.limitByActivations(1) > 0; }

    /** matchesValidParam before the cast: see AT_CAST. The zone it is cast from is the one it is in now. */
    private static boolean mayMatch(Trigger t, String param, Object o, Card host, Player me) {
        if (!t.hasParam(param)) return true;
        for (String alt : t.getParam(param).split(",")) {
            String[] w = alt.split("\\.", 2);
            StringBuilder keep = new StringBuilder(w[0]);
            boolean out = false, first = true;
            if (w.length > 1) for (String prop : w[1].split("\\+")) {
                java.util.regex.Matcher m = CAST_FROM.matcher(prop);
                if (m.matches()) {
                    boolean from = host.isInZone(ZoneType.smartValueOf(m.group(3))) && (!"Your".equals(m.group(2)) || host.getOwner() == me);
                    out |= from == m.group(1).equals("!");
                } else if (AT_CAST.matcher(prop).find()) {
                    out |= prop.contains("MayPlaySource") && !prop.startsWith("!") && host.isInZone(ZoneType.Hand)
                            || prop.startsWith("kicked") && !host.hasKeyword(forge.game.keyword.Keyword.KICKER);
                } else {
                    keep.append(first ? "." : "+").append(prop);
                    first = false;
                }
            }
            if (!out && t.matchesValid(o, new String[] { keep.toString() })) return true;
        }
        return false;
    }

    /** "that targets this creature" (heroic): is such a target there for it? */
    private static boolean targetsMay(Trigger t, SpellAbility sa, Card host) {
        if (!t.hasParam("TargetsValid") && !t.hasParam("IsSingleTarget")) return true;
        for (SpellAbility s = sa; s != null; s = s.getSubAbility()) {
            if (!s.usesTargeting() || s.hasParam("TargetMax") && zero(s, host, "TargetMax")) continue;
            if (s.getTargetRestrictions().getZone().contains(ZoneType.Stack)) return true;
            for (forge.game.GameEntity e : s.getTargetRestrictions().getAllCandidates(s)) if (t.matchesValidParam("TargetsValid", e)) return true;
        }
        return false;
    }

    private static boolean moves(Trigger t) { return t.getMode() == TriggerType.ChangesZone || t.getMode() == TriggerType.ChangesZoneAll; }

    private static boolean to(Trigger t, String param, String zone) {
        List<String> z = List.of(t.getParamOrDefault(param, "Any").split(","));
        return z.contains("Any") || z.contains(zone);
    }

    /** The "+1/+1 for creatures" statics that work for you (Glorious Anthem, lords), not those of one card or of opponents. */
    private static List<StaticAbility> lords(Player me) {
        List<StaticAbility> l = new java.util.ArrayList<>();
        for (Card c : me.getGame().getCardsIn(List.of(ZoneType.Battlefield, ZoneType.Command))) for (StaticAbility st : c.getStaticAbilities()) {
            String who = st.getParamOrDefault("Affected", "");
            if (st.hasParam("AddToughness") && !st.getParam("AddToughness").startsWith("-") && !who.isEmpty()
                    && (c.getController() == me ? !who.matches(".*(OppCtrl|YouDontCtrl).*") : !who.contains("YouCtrl"))) l.add(st);
        }
        return l;
    }

    /**
     * 0.3.3 (N1: Slime Molding for {G} with Chatterfang makes a Squirrel, with Renata a 1/1 that lives, and the turn ended): does a
     * card of yours replace how this token is created ("those tokens plus...") or how it enters ("with a +1/+1 counter")?
     */
    private static boolean changes(Player me, String script) {
        for (Card c : me.getCardsIn(List.of(ZoneType.Battlefield, ZoneType.Command))) for (forge.game.replacement.ReplacementEffect re : c.getReplacementEffects()) {
            if (!re.zonesCheck(me.getGame().getZoneOf(c))) continue;
            if (re.getMode() == forge.game.replacement.ReplacementType.CreateToken && couldBe(re.getParamOrDefault("ValidToken", "Card"), script)
                    || re.getMode() == forge.game.replacement.ReplacementType.Moved && "Battlefield".equals(re.getParam("Destination"))
                    && "Any".equals(re.getParamOrDefault("Origin", "Any")) && couldBe(re.getParamOrDefault("ValidCard", "Card"), script)) return true;   // not Grafdigger's Cage: a token comes from nowhere
        }
        return false;
    }

    /** Could this filter be about a creature token of this script (g_x_x_ooze)? A creature type has to be in its name. */
    private static boolean couldBe(String filter, String script) {
        if (script.contains("_a_")) script += "_artifact";   // c_x_x_a_golem
        boolean every = script.contains("changeling");   // it is every creature type (CR 702.73a)
        for (String alt : filter.split(",")) {
            String[] w = alt.split("[.+]");
            boolean ok = w[0].matches("Creature|Permanent|Card") || every || script.contains(w[0].toLowerCase(java.util.Locale.ROOT));
            for (int i = 1; i < w.length; i++) {
                if (w[i].matches("Self|StrictlySelf|AttachedBy|EquippedBy|EnchantedBy|OppCtrl|YouDontCtrl|!token|nonCreature|IsCommander|faceDown.*")) ok = false;
                else if (w[i].matches("[A-Z][a-z]+") && !w[i].matches("Other|White|Blue|Black|Red|Green|Creature|Permanent|Colorless") && !every && !script.contains(w[i].toLowerCase(java.util.Locale.ROOT))) ok = false;
            }
            if (ok) return true;
        }
        return false;
    }

    /** Mirror Entity for 0: every creature type at base 0/0. Is one of yours bigger that way, with the lords it doesn't have yet? */
    private static boolean grows(Player me) {
        List<StaticAbility> lords = lords(me);
        for (Card c : me.getCreaturesInPlay()) {
            int power = 0, toughness = 0;
            for (StaticAbility st : lords) {
                Card lord = st.getHostCard();
                String who = st.getParam("Affected");
                if (who.matches(".*(Self|AttachedBy|EquippedBy|EnchantedBy).*") || lord == c && who.contains("Other") || c.isValid(who.split(","), lord.getController(), lord, st)) continue;
                String p = st.getParamOrDefault("AddPower", "0"), t = st.getParam("AddToughness");
                if (!p.matches("-?\\d+") || !t.matches("\\d+")) return true;
                power += Integer.parseInt(p);
                toughness += Integer.parseInt(t);
            }
            if (power > c.getCurrentPower() || toughness > c.getCurrentToughness()) return true;
        }
        return false;
    }

    /** "When you cast this" or "when this enters / dies" on the card itself: does it do anything for X = 0? */
    private static boolean ownTriggerCounts(Trigger t, Card host, Player me) {
        if (!t.getParamOrDefault("ValidCard", "").contains("Card.Self")) return false;
        SpellAbility does = t.ensureAbility();
        if (does == null) return true;
        for (SpellAbility s = does; s != null; s = s.getSubAbility()) if (partAtZero(s, host, me) != AtZero.NOTHING) return true;
        return false;
    }

    private static boolean onDeath(Trigger t) {
        return t.getMode() == TriggerType.Sacrificed || t.getMode() == TriggerType.SacrificedOnce
                || (t.getMode() == TriggerType.ChangesZone || t.getMode() == TriggerType.ChangesZoneAll)
                && t.getParamOrDefault("Origin", "Any").matches(".*(Battlefield|Any).*") && !"Battlefield".equals(t.getParam("Destination"));
    }

    /** Do you control a trigger of this kind, about this card (null: about any)? */
    private static boolean listens(Player me, Card about, java.util.function.Predicate<Trigger> kind) {
        for (Card c : me.getCardsIn(List.of(ZoneType.Battlefield, ZoneType.Command)))
            for (Trigger t : c.getTriggers())
                if (t.zonesCheck(me.getGame().getZoneOf(c)) && now(t, me.getGame()) && kind.test(t)
                        && (about == null || t.matchesValidParam("ValidCard", about) && t.matchesValidParam("ValidCards", about))) return true;
        return false;
    }

    /** A creature spell that is a 0/0 for X = 0 and dies as soon as it enters, with nothing gained from that (Walking Ballista). */
    private static boolean diesAtOnce(SpellAbility sa, Card host, Player me) {
        if (host.getNetToughness() > 0) return false;
        for (forge.game.keyword.KeywordInterface k : host.getKeywords()) {
            String[] w = k.getOriginal().split(":");
            if (w[0].equals("ETBReplacement")) return false;   // a copy, a choice
            if (!w[0].equals("etbCounter") || w.length < 3) continue;
            if (!w[2].matches("\\d+") && !readable(sa, host, w[2]) || forge.game.ability.AbilityUtils.calculateAmount(host, w[2], sa) != 0) return false;   // Gyrus: the mana for its colours counts
        }
        for (Card c : me.getGame().getCardsIn(List.of(ZoneType.Battlefield, ZoneType.Command))) {
            for (StaticAbility st : c.getStaticAbilities())
                if (st.hasParam("AddToughness") && st.hasParam("Affected") && host.isValid(st.getParam("Affected").split(","), c.getController(), c, st)) return false;
            if (c.getController() == me) for (forge.game.replacement.ReplacementEffect re : c.getReplacementEffects())
                if (re.getMode() == forge.game.replacement.ReplacementType.Moved && re.matchesValidParam("ValidCard", host)) return false;
        }
        for (Trigger t : host.getTriggers()) if (t.getMode() == TriggerType.ChangesZone && ownTriggerCounts(t, host, me)) return false;
        return !listens(me, host, t -> onDeath(t) || t.getMode() == TriggerType.ChangesZone && "Battlefield".equals(t.getParam("Destination")));
    }

    /** CastBack.payableAt with X = x, under an AI controller when the player's isn't one (it never prompts). */
    static Boolean exactPlay(SpellAbility sa, Player player, int x) {
        try {
            Object[] out = { null };
            Runnable r = () -> out[0] = CastBack.payableAt(player, sa, x, new ChainPay.Board[] { null });
            if (player.getController() != null && player.getController().isAI()) r.run();
            else player.runWithController(r, new forge.ai.PlayerControllerAi(player.getGame(), player, player.getOriginalLobbyPlayer()));
            return (Boolean) out[0];
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** The mana value of the cost as it would really be paid (tax, reducers, increasers; X = x); fallback on any doubt. */
    private static int realManaValue(SpellAbility sa, Player player, int x, int fallback) {
        try {
            int[] out = { fallback };
            Runnable r = () -> out[0] = StackCost.cost(sa, player, x).getConvertedManaCost();
            if (player.getController() != null && player.getController().isAI()) r.run();
            else player.runWithController(r, new forge.ai.PlayerControllerAi(player.getGame(), player, player.getOriginalLobbyPlayer()));
            return out[0];
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    /** ViewJson: add "cantCast" to the viewer's own hand and command-zone cards (pj = the viewer's player object). */
    static void decorate(Game game, Player viewer, JsonObject pj) {
        try {
            Snapshot s = LAST.get(viewer);
            if (s != null && (s.turn() != game.getPhaseHandler().getTurn()
                    || !s.phase().equals(String.valueOf(game.getPhaseHandler().getPhase())))) s = null;   // from an older step
            // Forge's full answer from this step's priority; for a card it did not look at (no priority yet this step, or
            // drawn since): the quick checks only (an opponent's turn: "Sorcery speed: ...", the legendary rule, land drops)
            Map<Integer, String> why = new HashMap<>();
            for (Card c : cardsToExplain(viewer)) {
                if (s != null && s.seen().contains(c.getId())) { String r = s.why().get(c.getId()); if (r != null) why.put(c.getId(), r); continue; }
                String r = diagnose(game, viewer, c, null, false);
                if (r != null) why.put(c.getId(), r);
            }
            if (why.isEmpty()) return;
            for (String zone : new String[] { "hand", "command" }) {
                JsonArray a = pj.has(zone) && pj.get(zone).isJsonArray() ? pj.getAsJsonArray(zone) : null;
                if (a == null) continue;
                for (JsonElement e : a) {
                    JsonObject c = e.getAsJsonObject();
                    String r = c.has("id") ? why.get(c.get("id").getAsInt()) : null;
                    if (r != null) c.addProperty("cantCast", r);
                }
            }
            JsonArray cm = pj.has("commanders") && pj.get("commanders").isJsonArray() ? pj.getAsJsonArray("commanders") : null;
            if (cm != null) for (JsonElement e : cm) {
                JsonObject c = e.getAsJsonObject();
                String r = c.has("id") ? why.get(c.get("id").getAsInt()) : null;
                if (r != null) c.addProperty("cantCast", r);
            }
        } catch (RuntimeException e) {
            // only a hint: never break the view
        }
    }
}
