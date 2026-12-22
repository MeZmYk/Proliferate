package forge.ai.ability;

import forge.ai.AiAbilityDecision;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtilCombat;
import forge.ai.SpellAbilityAi;
import forge.game.Game;
import forge.game.ability.AbilityUtils;
import forge.game.card.Card;
import forge.game.card.CardCollectionView;
import forge.game.card.CardLists;
import forge.game.card.CardPredicates;
import forge.game.combat.CombatUtil;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.player.PlayerCollection;
import forge.game.player.PlayerPredicates;
import forge.game.spellability.AbilitySub;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;

import java.util.Comparator;
import java.util.List;

public class TapAllAi extends SpellAbilityAi {
    @Override
    protected AiAbilityDecision checkApiLogic(final Player ai, SpellAbility sa) {
        // If tapping all creatures do it either during declare attackers of AIs turn
        // or during upkeep/begin combat?

        final Card source = sa.getHostCard();
        final Game game = ai.getGame();

        if (game.getPhaseHandler().getPhase().isAfter(PhaseType.COMBAT_BEGIN)) {
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }

        final String valid = sa.getParamOrDefault("ValidCards", "");

        CardCollectionView validTappables = game.getCardsIn(ZoneType.Battlefield);

        if (sa.usesTargeting()) {
            sa.resetTargets();
            final Player opp = opponentToTap(ai, getTapAllTargets(valid, source, sa), sa);
            if (opp == null) { // Proliferate: nobody it may target (it was given one all the same)
                return new AiAbilityDecision(0, AiPlayDecision.TargetingFailed);
            }
            sa.getTargets().add(opp);
            validTappables = opp.getCardsIn(ZoneType.Battlefield);
        }

        validTappables = CardLists.getValidCards(validTappables, valid, source.getController(), source, sa);
        validTappables = CardLists.filter(validTappables, CardPredicates.UNTAPPED);

        if (sa.hasParam("AILogic")) {
            String logic = sa.getParam("AILogic");
            if (logic.startsWith("AtLeast")) {
                int num = AbilityUtils.calculateAmount(source, logic.substring(7), sa);
                if (validTappables.size() < num) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }
            }
        }

        if (validTappables.isEmpty()) {
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }

        // Proliferate: every opponent's permanents count when it has no target, not only those of the one with the most life
        final List<Card> human = CardLists.filter(validTappables, CardPredicates.isControlledByAnyOf(ai.getOpponents()));
        // Proliferate: the whole team's permanents count (Team battle), not only the AI's own
        final List<Card> compy = CardLists.filter(validTappables, CardPredicates.isControlledByAnyOf(ai.getYourTeam()));
        if (human.size() <= compy.size()) {
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }
        // in AI's turn, check if there are possible attackers, before tapping blockers
        if (game.getPhaseHandler().isPlayerTurn(ai)) {
            // Proliferate: an attacker this spell taps too is no reason to cast it
            final CardCollectionView wouldTap = validTappables;
            final boolean any = ai.getCardsIn(ZoneType.Battlefield).anyMatch(c -> !wouldTap.contains(c) && CombatUtil.canAttack(c) && ComputerUtilCombat.canAttackNextTurn(c));
            return any ? new AiAbilityDecision(100, AiPlayDecision.WillPlay) : new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }
        return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
    }

    /** Proliferate: the opponent with the most to tap, not just the one with the most life (that one among equals). Null: none can be targeted. */
    private static Player opponentToTap(final Player ai, final CardCollectionView tappables, final SpellAbility sa) {
        final PlayerCollection targetableOpps = ai.getOpponents().filter(PlayerPredicates.isTargetableBy(sa));
        final Comparator<Player> mostToTap = Comparator.comparingInt(p -> CardLists.filterControlledBy(tappables, p).size());
        return targetableOpps.max(mostToTap.thenComparing(PlayerPredicates.compareByLife()));
    }

    private CardCollectionView getTapAllTargets(final String valid, final Card source, SpellAbility sa) {
        final Game game = source.getGame();
        CardCollectionView tmpList = game.getCardsIn(ZoneType.Battlefield);
        tmpList = CardLists.getValidCards(tmpList, valid, source.getController(), source, sa);
        tmpList = CardLists.filter(tmpList, CardPredicates.UNTAPPED);
        return tmpList;
    }

    @Override
    protected AiAbilityDecision doTriggerNoCost(final Player ai, SpellAbility sa, boolean mandatory) {
        final Card source = sa.getHostCard();

        final String valid = sa.getParamOrDefault("ValidCards", "");

        CardCollectionView validTappables = getTapAllTargets(valid, source, sa);

        if (sa.usesTargeting()) {
            Player target = opponentToTap(ai, validTappables, sa);
            if (target == null && mandatory) {
                target = ai;
            }
            sa.resetTargets();
            if (target == null) { // Proliferate: no opponent can be targeted (null was added as the target)
                if (isOwnEnterTrigger(sa) && !sa.getTargetRestrictions().hasCandidates(sa)) {
                    return new AiAbilityDecision(100, AiPlayDecision.WillPlay); // nobody at all: the trigger just does nothing
                }
                return new AiAbilityDecision(0, AiPlayDecision.TargetingFailed);
            }
            sa.getTargets().add(target);
            // Proliferate: only what it would tap counts, not everything the target has
            validTappables = CardLists.filterControlledBy(validTappables, target);
        }

        if (mandatory) {
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        }

        // Proliferate: the two were the wrong way round, so the AI wanted to tap only its own side
        final int human = CardLists.count(validTappables, CardPredicates.isControlledByAnyOf(ai.getOpponents()));
        final int compy = CardLists.count(validTappables, CardPredicates.isControlledByAnyOf(ai.getYourTeam()));
        if (human > compy || (compy == 0 && isOwnEnterTrigger(sa))) {
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        }
        return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
    }

    /**
     * Proliferate: a creature's own enter trigger that costs nothing. The AI asks about it before it casts the creature: with nothing to
     * tap there is no reason to hold the creature back, as long as its own side loses nothing.
     */
    private static boolean isOwnEnterTrigger(final SpellAbility sa) {
        final Trigger t = sa.getTrigger();
        return t != null && sa instanceof AbilitySub && sa.getHostCard().isCreature() && t.getMode() == TriggerType.ChangesZone
                && ZoneType.Battlefield.toString().equals(t.getParam("Destination")) && t.getParamOrDefault("ValidCard", "").contains("Self");
    }
}
