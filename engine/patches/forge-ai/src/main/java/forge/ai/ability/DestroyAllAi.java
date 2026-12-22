package forge.ai.ability;

import forge.ai.*;
import forge.card.MagicColor;
import forge.game.ability.ApiType;
import forge.game.card.*;
import forge.game.combat.Combat;
import forge.game.cost.Cost;
import forge.game.cost.CostDamage;
import forge.game.keyword.Keyword;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.player.PlayerCollection;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.collect.FCollectionView;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

public class DestroyAllAi extends SpellAbilityAi {

    private static final Predicate<Card> predicate = c -> !(c.hasKeyword(Keyword.INDESTRUCTIBLE) || c.getCounters(CounterEnumType.SHIELD) > 0 || c.hasSVar("SacMe"));

    /* (non-Javadoc)
     * @see forge.card.abilityfactory.SpellAiLogic#doTriggerAINoCost(forge.game.player.Player, java.util.Map, forge.card.spellability.SpellAbility, boolean)
     */
    @Override
    protected AiAbilityDecision doTriggerNoCost(Player ai, SpellAbility sa, boolean mandatory) {
        if (mandatory) {
            return super.doTriggerNoCost(ai, sa, mandatory);
        }

        return doMassRemovalLogic(ai, sa);
    }

    @Override
    public AiAbilityDecision chkDrawback(Player aiPlayer, SpellAbility sa) {
        final Integer x = sa.getRootAbility().getXManaCostPaid();
        if (wipesFromX(sa) > (x == null ? 0 : x) && canWipeWithX(aiPlayer, sa, false)
                && survivesNextAttacks(aiPlayer, aiPlayer.getOpponents())) {
            // too small an X now, but untapped it would be enough: the card is worth more next turn, if there is one
            return new AiAbilityDecision(0, AiPlayDecision.AnotherTime);
        }
        return doMassRemovalLogic(aiPlayer, sa);
    }

    @Override
    protected AiAbilityDecision checkApiLogic(final Player ai, SpellAbility sa) {
        // AI needs to be expanded, since this function can be pretty complex
        // based on what the expected targets could be
        final String aiLogic = sa.getParamOrDefault("AILogic", "");

        if ("FellTheMighty".equals(aiLogic)) {
            return SpecialCardAi.FellTheMighty.consider(ai, sa);
        }

        return doMassRemovalLogic(ai, sa);
    }

    /**
     * 0.3.3 (fb-0072: Martial Coup for X = 2, two Soldiers and nothing destroyed): the X from which on this spell also
     * destroys creatures ("if X is 5 or more, destroy all other creatures"), or 0 when it isn't such a spell.
     */
    private static int wipesFromX(final SpellAbility sa) {
        for (SpellAbility part = sa.getRootAbility(); part != null; part = part.getSubAbility()) {
            if (part.getApi() == ApiType.DestroyAll && part.getParamOrDefault("ValidCards", "").startsWith("Creature")
                    && "X".equals(part.getParam("ConditionCheckSVar")) && "Count$xPaid".equals(part.getSVar("X"))
                    && part.getParamOrDefault("ConditionSVarCompare", "").matches("GE[0-9]+")) {
                return Integer.parseInt(part.getParam("ConditionSVarCompare").substring(2));
            }
        }
        return 0;
    }

    /** Whether the AI has the mana for such a spell with its wipe: right now, or with everything it has untapped. */
    public static boolean canWipeWithX(final Player ai, final SpellAbility sa, final boolean now) {
        final int x = wipesFromX(sa);
        return x > 0 && ComputerUtilMana.getAvailableManaEstimate(ai, now) >= x + sa.getRootAbility().getPayCosts().getTotalMana().getCMC();
    }

    public static AiAbilityDecision doMassRemovalLogic(Player ai, SpellAbility sa) {
        final Card source = sa.getHostCard();
        final String logic = sa.getParamOrDefault("AILogic", "");

        // if we hit the whole board, the other opponents who are not the reason to cast this probably still suffer a bit too
        final int CREATURE_EVAL_THRESHOLD = 200 / (!sa.usesTargeting() ? ai.getOpponents().size() : 1);

        if (logic.equals("Always")) {
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        }

        String valid = sa.getParamOrDefault("ValidCards", "");

        if (valid.contains("X") && sa.getSVar("X").equals("Count$xPaid")) {
            ComputerUtilCost.setMaxXValue(sa, ai, sa.isTrigger());
        }

        if (!sa.usesTargeting()) {
            // 0.3.3 (F-65: the AI kept its wipe whenever the first rival on its list had no creatures): it hits everybody, so
            // what all rivals lose together counts
            return considerRivals(ai, sa, valid, logic, CREATURE_EVAL_THRESHOLD, ai.getOpponents());
        }

        // TODO should probably sort results when targeted to use on biggest threat instead of first match
        AiAbilityDecision decision = new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        for (Player opponent : ai.getOpponents()) {
            sa.resetTargets();
            if (!sa.canTarget(opponent)) {
                continue;
            }
            final AiAbilityDecision d = considerRivals(ai, sa, valid, logic, CREATURE_EVAL_THRESHOLD, new PlayerCollection(opponent));
            if (d.willingToPlay()) {
                sa.resetTargets();
                sa.getTargets().add(opponent);
                return d;
            }
            if (d.decision() == AiPlayDecision.WaitForMain2) {
                decision = d;
            }
        }
        sa.resetTargets();
        return decision;
    }

    /** Whether destroying what these rivals have is worth what the AI's side loses; a targeted wipe hits only its target. */
    private static AiAbilityDecision considerRivals(final Player ai, final SpellAbility sa, final String valid,
            final String logic, final int creatureThreshold, final PlayerCollection rivals) {
        final Card source = sa.getHostCard();
        CardCollection opplist = CardLists.getValidCards(rivals.getCardsIn(ZoneType.Battlefield), valid, source.getController(), source, sa);
        // 0.3.3 (hunt batch 1 #13: your Team battle ally cast Wrath of God into your four Dreadmaws): what the whole team
        // would lose counts, not only the AI's own. Without teams getYourTeam() is the AI alone: the same list as before.
        CardCollection ailist = CardLists.getValidCards(ai.getYourTeam().getCardsIn(ZoneType.Battlefield), valid, source.getController(), source, sa);

        opplist = CardLists.filter(opplist, predicate);
        ailist = CardLists.filter(ailist, predicate);
        if (opplist.isEmpty()) {
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }
        // a wipe is for what threatens us: a lone Spellskite, or a creature that cannot attack (Moat), is not worth the card
        if (CardLists.getNotType(opplist, "Creature").isEmpty() && !"Always".equals(logic)) {
            final CardCollection threats = ComputerUtilCard.withoutHarmlessCreatures(ai, opplist);
            if (threats.isEmpty()) {
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            }
            opplist = threats;
        }

        if (sa.usesTargeting()) {
            ailist.clear();
        }

        // Special handling for Raiding Party
        if (logic.equals("RaidingParty")) {
            int numAiCanSave = Math.min(CardLists.count(ai.getCreaturesInPlay(), CardPredicates.isColor(MagicColor.WHITE).and(CardPredicates.UNTAPPED)) * 2, ailist.size());
            int numOppsCanSave = Math.min(CardLists.count(ai.getOpponents().getCreaturesInPlay(), CardPredicates.isColor(MagicColor.WHITE).and(CardPredicates.UNTAPPED)) * 2, opplist.size());

            if (numOppsCanSave < opplist.size() && (ailist.size() - numAiCanSave < opplist.size() - numOppsCanSave)) {
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            } else if (numAiCanSave < ailist.size() && (opplist.size() - numOppsCanSave < ailist.size() - numAiCanSave)) {
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            }
        }

        // If effect is destroying creatures and AI is about to lose, activate effect anyway no matter what!
        if ((!CardLists.getType(opplist, "Creature").isEmpty()) && (ai.getGame().getPhaseHandler().is(PhaseType.COMBAT_DECLARE_BLOCKERS))
                && (ai.getGame().getCombat() != null && ComputerUtilCombat.lifeInSeriousDanger(ai, ai.getGame().getCombat()))) {
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        }

        // If effect is destroying creatures and AI is about to get low on life, activate effect anyway if difference in lost permanents not very much
        if ((!CardLists.getType(opplist, "Creature").isEmpty()) && (ai.getGame().getPhaseHandler().is(PhaseType.COMBAT_DECLARE_BLOCKERS))
                && (ai.getGame().getCombat() != null && ComputerUtilCombat.lifeInDanger(ai, ai.getGame().getCombat()))
                && ((ComputerUtilCard.evaluatePermanentList(ailist) - 6) >= ComputerUtilCard.evaluatePermanentList(opplist))) {
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        }

        // if only creatures are affected evaluate both lists and pass only if human creatures are more valuable
        if (CardLists.getNotType(opplist, "Creature").isEmpty() && CardLists.getNotType(ailist, "Creature").isEmpty()) {
            if (ComputerUtilCard.evaluateCreatureList(ailist) + creatureThreshold < ComputerUtilCard.evaluateCreatureList(opplist)
                    && !leadsSafely(ai, rivals, ailist, opplist, ComputerUtilCard::evaluateCreatureList)) {
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);

            }

            if (ai.getGame().getPhaseHandler().getPhase().isBefore(PhaseType.MAIN2)) {
                return new AiAbilityDecision(0, AiPlayDecision.WaitForMain2);
            }

            // test whether one of them can kill the ai next turn
            for (final Player rival : rivals) {
                Combat combat = new Combat(rival);
                boolean containsAttacker = false;
                for (Card att : rival.getCreaturesInPlay()) {
                    if (ComputerUtilCombat.canAttackNextTurn(att, ai)) {
                        combat.addAttacker(att, ai);
                        containsAttacker = containsAttacker || opplist.contains(att);
                    }
                }
                if (!containsAttacker) {
                    continue;
                }
                AiBlockController block = new AiBlockController(ai, false);
                block.assignBlockersForCombat(combat);

                if (ComputerUtilCombat.lifeInSeriousDanger(ai, combat)) {
                    return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
                }
            }
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        } // only lands involved
        else if (CardLists.getNotType(opplist, "Land").isEmpty() && CardLists.getNotType(ailist, "Land").isEmpty()) {
            if (ai.isCardInPlay("Crucible of Worlds") && rivals.stream().noneMatch(p -> p.isCardInPlay("Crucible of Worlds"))) {
                // TODO Should care about any land recursion, not just Crucible of Worlds
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);

            }
            // evaluate the situation with creatures on the battlefield separately, as that's where the AI typically makes mistakes
            CardCollection aiCreatures = ai.getCreaturesInPlay();
            // against each of them alone: lands lost by two rivals don't make up for the AI falling behind one
            int mostLands = 0;
            for (final Player rival : rivals) {
                CardCollection oppCreatures = rival.getCreaturesInPlay();
                if (!oppCreatures.isEmpty()
                        && ComputerUtilCard.evaluateCreatureList(aiCreatures) < ComputerUtilCard.evaluateCreatureList(oppCreatures) + creatureThreshold) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }
                mostLands = Math.max(mostLands, ComputerUtilCard.evaluatePermanentList(CardLists.filterControlledBy(opplist, rival)));
            }
            // check if the AI would lose more lands than the opponent would
            if (ComputerUtilCard.evaluatePermanentList(ailist) > mostLands + 1) {
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            }
        } // otherwise evaluate both lists by CMC and pass only if human permanents are more valuable
        else if ((ComputerUtilCard.evaluatePermanentList(ailist) + 3) >= ComputerUtilCard.evaluatePermanentList(opplist)
                || leadsSafely(ai, rivals, ailist, opplist, ComputerUtilCard::evaluatePermanentList)) {
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }
        return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
    }

    /**
     * Whether the AI's side would lose more than any single rival side, and their next attacks together wouldn't kill it. Then
     * it is winning, and small losses of several rivals don't add up to a reason to wipe its own board.
     */
    private static boolean leadsSafely(final Player ai, final PlayerCollection rivals, final CardCollection ailist,
            final CardCollection opplist, final ToIntFunction<CardCollection> worth) {
        final int own = worth.applyAsInt(ailist);
        for (final Player rival : rivals) {
            if (worth.applyAsInt(CardLists.filterControlledBy(opplist, rival.getYourTeam())) >= own) {
                return false;
            }
        }

        return survivesNextAttacks(ai, rivals);
    }

    /** Whether the AI outlives the next attack of each of these rivals, added up. */
    private static boolean survivesNextAttacks(final Player ai, final PlayerCollection rivals) {
        // Predicting blocks is slow on big boards: only when they could kill the AI unblocked.
        final List<Combat> attacks = new ArrayList<>();
        int damage = 0;
        for (final Player rival : rivals) {
            final Combat combat = new Combat(rival);
            for (final Card att : rival.getCreaturesInPlay()) {
                if (ComputerUtilCombat.canAttackNextTurn(att, ai)) {
                    combat.addAttacker(att, ai);
                }
            }
            if (!combat.getAttackers().isEmpty()) {
                attacks.add(combat);
                damage += Math.max(0, ai.getLife() - ComputerUtilCombat.lifeThatWouldRemain(ai, combat));
            }
        }
        if (damage < ai.getLife()) {
            return true;
        }

        // each attacks in its own turn, so the AI's creatures can block every time
        damage = 0;
        for (final Combat combat : attacks) {
            new AiBlockController(ai, false).assignBlockersForCombat(combat);
            damage += Math.max(0, ai.getLife() - ComputerUtilCombat.lifeThatWouldRemain(ai, combat));
            if (damage >= ai.getLife()) {
                return false;
            }
        }
        return true;
    }

    @Override
    public boolean willPayUnlessCost(Player payer, SpellAbility sa, Cost cost, boolean alreadyPaid, FCollectionView<Player> payers) {
        final Card source = sa.getHostCard();
        if (payers.size() > 1) {
            if (alreadyPaid) {
                return false;
            }
        }
        String valid = sa.getParamOrDefault("ValidCards", "");

        CardCollection ailist = CardLists.getValidCards(payer.getCardsIn(ZoneType.Battlefield), valid, source.getController(), source, sa);
        ailist = CardLists.filter(ailist, predicate);

        if (ailist.isEmpty()) {
            return false;
        }

        if (cost.hasSpecificCostType(CostDamage.class)) {
            if (!payer.canLoseLife()) {
                return false;
            }
            final CostDamage pay = cost.getCostPartByType(CostDamage.class);
            int realDamage = ComputerUtilCombat.predictDamageTo(payer, pay.getAbilityAmount(sa), source, false);
            if (realDamage > payer.getLife()) {
                return false;
            }
            if (realDamage > ailist.size() * 3) { // three life points per one creature
                return false;
            }
        }

        return super.willPayUnlessCost(payer, sa, cost, alreadyPaid, payers);
    }
}