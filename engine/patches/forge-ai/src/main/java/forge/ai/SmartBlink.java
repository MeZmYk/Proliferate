package forge.ai;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import forge.game.ability.AbilityKey;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardCollectionView;
import forge.game.card.CounterEnumType;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.spellability.SpellAbilityStackInstance;
import forge.game.staticability.StaticAbility;
import forge.game.staticability.StaticAbilityDisableTriggers;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.trigger.WrappedAbility;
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
        return sa != null && sa.usesTargeting() && returns(sa);
    }

    /** "Exile this creature, then return it" (Deadeye Navigator). */
    private static boolean isSelfBlink(final SpellAbility sa) {
        return sa.isActivatedAbility() && !sa.usesTargeting() && "Self".equals(sa.getParam("Defined")) && returns(sa);
    }

    private static boolean returns(final SpellAbility sa) {
        if (sa.getApi() != ApiType.ChangeZone || !"Battlefield".equals(sa.getParam("Origin")) || !"Exile".equals(sa.getParam("Destination"))) {
            return false;
        }
        // Sword of Hearth and Home looks for a land before the creature comes back
        for (SpellAbility back = sa.getSubAbility(); back != null; back = back.getSubAbility()) {
            final SpellAbility what = back.getApi() == ApiType.DelayedTrigger ? back.getAdditionalAbility("Execute") : back;
            final String defined = what == null ? "" : what.getParamOrDefault("Defined", "");
            if (what != null && what.getApi() == ApiType.ChangeZone && "Battlefield".equals(what.getParam("Destination"))
                    && ("Exile".equals(what.getParam("Origin")) || "All".equals(what.getParam("Origin")))
                    && (defined.contains("Remembered") || defined.contains("Imprinted") || defined.contains("Targeted"))) {
                return true;
            }
        }
        return false;
    }

    /** At most three a turn that aren't rescues: with endless mana it would draw its library. */
    private static boolean tooOften(final Player ai) {
        return ai.getController() instanceof PlayerControllerAi pc && pc.getAi().blinks[0] == ai.getGame().getPhaseHandler().getTurn()
                && pc.getAi().blinks[1] >= 3;
    }

    /** Called when the AI really puts an ability on the stack. */
    static void played(final Player ai, final SpellAbility sa) {
        if (sa.isActivatedAbility() && (isBlink(sa) || isSelfBlink(sa)) && ai.getController() instanceof PlayerControllerAi pc) {
            final int[] used = pc.getAi().blinks;
            final int turn = ai.getGame().getPhaseHandler().getTurn();
            used[1] = used[0] == turn ? used[1] + 1 : 1;
            used[0] = turn;
        }
    }

    /** True or false for an ability that blinks its own creature; null when it is something else. */
    static Boolean decideSelf(final Player ai, final SpellAbility sa) {
        if (!SmartAi.on(ai, SmartAi.BLINK) || !isSelfBlink(sa)) {
            return null;
        }
        final Card c = sa.getHostCard();
        if (!ai.getGame().getStack().isEmpty()) {
            return !c.isToken() && c.getOwner() == ai && saves(sa, c) && ComputerUtil.predictThreatenedObjects(ai, sa).contains(c);
        }
        final PhaseHandler ph = ai.getGame().getPhaseHandler();
        final boolean moment = ph.is(PhaseType.MAIN2, ai) || (ph.is(PhaseType.END_OF_TURN) && ph.getNextTurn() == ai);
        return moment && !tooOften(ai) && gain(ai, c) >= WORTH_A_CARD;
    }

    /**
     * "Exile any number of your creatures until this leaves the battlefield" (Lumbering Battlement): only what can't block anyway
     * and gives something when it comes back, and nothing while a big attack threatens. The rest stays in play.
     */
    public static CardCollection toKeepAway(final Player ai, final CardCollectionView own) {
        final CardCollection result = new CardCollection();
        if (!SmartAi.bigAttackThreatens(ai)) {
            for (final Card c : own) {
                if (c.isTapped() && !c.isCommander() && gain(ai, c) > 0) {
                    result.add(c);
                }
            }
        }
        return result;
    }

    /** Which creature to pair with one that lets both blink themselves; null when that isn't the case or none gains by it. */
    public static Card partner(final Player ai, final Card host, final Iterable<Card> options) {
        boolean gives = false;
        for (final StaticAbility s : host.getStaticAbilities()) {
            for (final String name : s.getParamOrDefault("AddAbility", "").split(" & ")) {
                final String text = name.isEmpty() ? "" : host.getSVar(name);
                gives |= text.contains("Defined$ Self") && text.contains("Origin$ Battlefield") && text.contains("Destination$ Exile");
            }
        }
        Card best = null;
        int most = 0;
        if (gives) {
            for (final Card c : options) {
                final int gain = gain(ai, c);
                if (gain > most) {
                    most = gain;
                    best = c;
                }
            }
        }
        return best;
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
        return sa.isSpell() && host.isPermanent() && blinks(host) && ai.getCreaturesInPlay().anyMatch(c -> c != host && gain(ai, c) > 0);
    }

    /** Whether the card blinks at all, by a spell, an ability or a trigger. */
    static boolean blinks(final Card c) {
        return c.getTriggers().stream().anyMatch(t -> isBlink(t.ensureAbility())) || c.getSpellAbilities().stream().anyMatch(SmartBlink::isBlink);
    }

    private static boolean comesBackLater(final SpellAbility sa) {
        return sa.getSubAbility() != null && sa.getSubAbility().getApi() == ApiType.DelayedTrigger;
    }

    /** Whether leaving really saves this from the top of the stack: back at once, it is there again for a board wipe. */
    public static boolean saves(final SpellAbility sa, final Card c) {
        if (c.getGame().getStack().isEmpty()) {
            return true; // a trigger on its way to the empty stack: nothing to save it from, there is another reason to blink it
        }
        final SpellAbility top = c.getGame().getStack().peekAbility();
        if (isBlink(top instanceof WrappedAbility w ? w.getWrappedAbility() : top) && !top.getActivatingPlayer().isOpponentOf(c.getController())) {
            return false; // the AI's own blink is no threat: another Conjurer's Closet takes another creature
        }
        return comesBackLater(sa) || (top.usesTargeting() && top.getTargets().contains(c));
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
        gain += othersGain(ai, c, gain);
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

    /** What the AI's other permanents make of a creature that enters (Preston copies it, others draw or make tokens). */
    private static int othersGain(final Player ai, final Card c, final int own) {
        int gain = 0;
        for (final Card other : ai.getCardsIn(ZoneType.Battlefield)) {
            for (final Trigger t : other.getTriggers()) {
                if (other == c || t.getMode() != TriggerType.ChangesZone || !ZoneType.Battlefield.name().equals(t.getParam("Destination"))) {
                    continue;
                }
                final String from = t.getParamOrDefault("Origin", "Any");
                // it comes back without being cast
                final String valid = t.getParamOrDefault("ValidCard", "").replace("+!wasCast", "");
                if (!(from.contains("Any") || from.contains("Exile")) || valid.isEmpty() || valid.contains("Self") || valid.contains("wasCast")
                        || !c.isValid(valid.split(","), ai, other, t.ensureAbility())) {
                    continue;
                }
                final ApiType does = t.ensureAbility().getApi();
                if (does == ApiType.CopyPermanent) {
                    gain += 40 + Math.max(0, own);
                } else if (does == ApiType.Draw || does == ApiType.Token) {
                    gain += 40;
                } else if (does == ApiType.PutCounter || does == ApiType.DealDamage || does == ApiType.GainLife || does == ApiType.LoseLife) {
                    gain += 10;
                }
            }
        }
        return gain;
    }

    /** Another blink of the AI's on the stack takes it already: the second would find a new creature and do nothing. */
    private static boolean alreadyTaken(final Player ai, final SpellAbility sa, final Card c) {
        for (final SpellAbilityStackInstance si : ai.getGame().getStack()) {
            final SpellAbility other = si.getSpellAbility();
            if (other != sa && ai.equals(other.getActivatingPlayer()) && isBlink(other instanceof WrappedAbility w ? w.getWrappedAbility() : other)
                    && other.getTargets().contains(c)) {
                return true;
            }
        }
        return false;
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
        if (!saves && sa.isActivatedAbility() && tooOften(ai)) {
            return false;
        }
        final int needed = sa.isTrigger() || sa.isAbility() ? 1 : WORTH_A_CARD;
        final Map<Card, Integer> gains = new HashMap<>();
        for (final Card c : legal) {
            if (c.getController() == ai && !sa.getTargets().contains(c) && !alreadyTaken(ai, sa, c)) {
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
                        && (gains.getOrDefault(c, -1) >= 0 || (c.isLand() && c.getEnchantedBy().isEmpty() && !c.hasETBTrigger(false)));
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
