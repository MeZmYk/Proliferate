package forge.ai;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import forge.game.ability.AbilityKey;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollectionView;
import forge.game.card.CounterEnumType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.staticability.StaticAbilityDisableTriggers;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;
import forge.util.AITimeoutTracker;

/**
 * Proliferate (smarter AI): exile a permanent and bring it back ("blink"). The idea to let the AI play these cards, and to blink
 * only what gains something, is RageOfAbyss's (their Blink AI, stages 1 and 2, GPL-3.0); this is our own version of it, by
 * effect and without card names. The AI's own judgement of an enter effect decides whether it is worth having again: a Skyclave
 * Apparition with nothing to exile is not.
 */
public final class SmartBlink {
    /** What a spell that is used up has to gain; a trigger that comes every turn may take less. */
    private static final int WORTH_A_CARD = 40;

    private SmartBlink() { }

    /** Exiles targets from the battlefield and returns them, at once or later. */
    public static boolean isBlink(final SpellAbility sa) {
        if (sa == null || sa.getApi() != ApiType.ChangeZone || !sa.usesTargeting()
                || !"Battlefield".equals(sa.getParam("Origin")) || !"Exile".equals(sa.getParam("Destination"))) {
            return false;
        }
        SpellAbility back = sa.getSubAbility();
        if (back != null && back.getApi() == ApiType.DelayedTrigger) {
            back = back.getAdditionalAbility("Execute");
        }
        return back != null && back.getApi() == ApiType.ChangeZone && "Battlefield".equals(back.getParam("Destination"))
                && ("Exile".equals(back.getParam("Origin")) || "All".equals(back.getParam("Origin")));
    }

    /**
     * Whether a card marked "not for the AI" may be played after all: it blinks, or it is a permanent that does, and there is
     * something on the AI's side it would help.
     */
    static boolean mayPlay(final Player ai, final SpellAbility sa) {
        final Card host = sa.getHostCard();
        if (host == null) {
            return false;
        }
        if (isBlink(sa)) {
            return true; // the target choice decides
        }
        if (!sa.isSpell() || !host.isPermanent()) {
            return false;
        }
        boolean blinks = host.getTriggers().stream().anyMatch(t -> isBlink(t.ensureAbility()));
        blinks |= host.getSpellAbilities().stream().anyMatch(a -> a != sa && !a.isSpell() && isBlink(a));
        return blinks && ai.getCreaturesInPlay().anyMatch(c -> c != host && gain(ai, c) > 0);
    }

    private static boolean comesBackLater(final SpellAbility sa) {
        return sa.getSubAbility() != null && sa.getSubAbility().getApi() == ApiType.DelayedTrigger;
    }

    /** Whether leaving really saves this from the top of the stack: back at once, it is there again for a board wipe. */
    public static boolean saves(final SpellAbility sa, final Card c) {
        final SpellAbility top = c.getGame().getStack().peekAbility();
        return top == null || comesBackLater(sa) || (top.usesTargeting() && top.getTargets().contains(c));
    }

    /** Everything else of the AI's that is about to go, for a spell that can take several. */
    public static void addThreatened(final Player ai, final SpellAbility sa, final CardCollectionView legal) {
        if (ai.getGame().getStack().isEmpty()) {
            return;
        }
        final List<?> threatened = ComputerUtil.predictThreatenedObjects(ai, sa);
        final List<Card> mine = new ArrayList<>(ComputerUtil.getSafeTargets(ai, sa, legal));
        mine.removeIf(c -> c.getController() != ai || c.getOwner() != ai || c.isToken() || !threatened.contains(c) || !saves(sa, c));
        mine.sort(Comparator.<Card>comparingInt(c -> c.isCreature() ? ComputerUtilCard.evaluateCreature(c) : 20 * c.getCMC()).reversed());
        for (final Card c : mine) {
            if (sa.canAddMoreTarget() && !sa.getTargets().contains(c) && sa.canTarget(c)) {
                sa.getTargets().add(c);
            }
        }
    }

    /** What the AI gets out of its own permanent leaving and coming back; below 0 = it loses. */
    static int gain(final Player ai, final Card c) {
        if (c.isToken() || c.getOwner() != ai || c.isLand() || c.isPlaneswalker() || ComputerUtilCard.wouldDieToStaticPT(c)) {
            return -1;
        }
        int gain = 0;
        for (final Trigger t : c.getTriggers()) {
            if (t.getMode() != TriggerType.ChangesZone || !ZoneType.Battlefield.name().equals(t.getParam("Destination"))) {
                continue;
            }
            final String valid = t.getParamOrDefault("ValidCard", "");
            if (!valid.contains("Self") || valid.contains("kicked") || valid.contains("wasCast") || !t.requirementsCheck(ai.getGame())) {
                continue;
            }
            final Map<AbilityKey, Object> params = AbilityKey.mapFromCard(c);
            params.put(AbilityKey.Destination, ZoneType.Battlefield.name());
            if (StaticAbilityDisableTriggers.disabled(ai.getGame(), t, params)) {
                continue;
            }
            if (wants(ai, t)) {
                gain += 60;
            } else if (!t.hasParam("OptionalDecider") && !t.ensureAbility().usesTargeting()) {
                gain -= 60; // it happens anyway, and the AI would rather not
            }
        }
        // what stays behind
        gain -= 15 * c.getCounters(CounterEnumType.P1P1);
        gain += 20 * c.getCounters(CounterEnumType.M1M1);
        for (final Card on : c.getAttachedCards()) {
            if (on.isAura()) {
                gain += on.getController().isOpponentOf(ai) ? 60 : -40;
            }
        }
        return gain;
    }

    private static boolean wants(final Player ai, final Trigger t) {
        if (!(ai.getController() instanceof PlayerControllerAi pc)) {
            return false;
        }
        try {
            final SpellAbility effect = t.ensureAbility().copy(ai);
            effect.setTrigger(t);
            return pc.getAi().doTrigger(effect, false);
        } catch (final AITimeoutTracker.Expired e) {
            throw e;
        } catch (final RuntimeException e) {
            return false; // it needs to know more than we can say in advance
        }
    }

    /**
     * Adds what is worth blinking to the targets the ability may already have, best first; to reach a fixed number ("two target
     * creatures") also something that loses nothing. False, and no targets, when it isn't worth it.
     */
    public static boolean choose(final Player ai, final SpellAbility sa, final CardCollectionView legal) {
        final boolean saves = !sa.getTargets().isEmpty();
        final int needed = sa.isTrigger() || sa.isAbility() ? 1 : WORTH_A_CARD;
        final Map<Card, Integer> gains = new HashMap<>();
        for (final Card c : legal) {
            if (c.getController() == ai && !sa.getTargets().contains(c)) {
                gains.put(c, gain(ai, c));
            }
        }
        final List<Card> order = new ArrayList<>(gains.keySet());
        order.sort(Comparator.<Card>comparingInt(gains::get).reversed().thenComparingInt(Card::getId));
        boolean worth = saves;
        for (final Card c : order) {
            if (sa.canAddMoreTarget() && gains.get(c) >= (worth ? 1 : needed) && sa.canTarget(c)) {
                sa.getTargets().add(c);
                worth = true;
            }
        }
        if (worth && !sa.isTargetNumberValid()) {
            for (final Card c : legal) {
                final boolean harmless = c.getController() == ai && !sa.getTargets().contains(c) && c.getOwner() == ai && !c.isToken()
                        && (gains.get(c) >= 0 || (c.isLand() && c.getEnchantedBy().isEmpty() && !c.hasETBTrigger(false)));
                if (harmless && sa.canAddMoreTarget() && !sa.isTargetNumberValid() && sa.canTarget(c)) {
                    sa.getTargets().add(c);
                }
            }
        }
        if (!worth || !sa.isTargetNumberValid()) {
            sa.resetTargets();
            return false;
        }
        return true;
    }
}
