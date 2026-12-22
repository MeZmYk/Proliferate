package forge.ai.ability;

import com.google.common.collect.Lists;
import forge.ai.*;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.*;
import forge.game.combat.Combat;
import forge.game.keyword.Keyword;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.player.PlayerPredicates;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.Aggregates;
import forge.util.IterableUtil;

import java.util.List;
import java.util.Map;

public class ChooseCardAi extends SpellAbilityAi {

    /**
     * The rest of the logic not covered by the canPlayAI template is defined here
     */
    @Override
    protected AiAbilityDecision checkApiLogic(final Player ai, final SpellAbility sa) {
        if (!sa.hasParam("AILogic")) {
            if (RepeatEachAi.losesMostWhenTheRestGoes(ai, sa)) {
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            }
            if (choosesDamageTaker(sa) && !damageTakerHelps(ai, sa)) {
                return new AiAbilityDecision(0, AiPlayDecision.WaitForCombat);
            }
        }
        if (sa.usesTargeting()) {
            sa.resetTargets();
            // search targetable Opponents
            final List<Player> oppList = ai.getOpponents().filter(PlayerPredicates.isTargetableBy(sa));

            if (oppList.isEmpty()) {
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            }

            sa.getTargets().add(oppList.get(0));
        }
        return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
    }

    /**
     * "Choose a permanent you control, this turn's damage is dealt to it instead" (Gideon's Sacrifice): an effect made only of
     * replacements for damage.
     */
    private static boolean choosesDamageTaker(final SpellAbility sa) {
        final SpellAbility effect = sa.getSubAbility();
        if (effect == null || effect.getApi() != ApiType.Effect || !effect.hasParam("ReplacementEffects")
                || !sa.getParamOrDefault("Choices", "").contains("YouCtrl")) {
            return false;
        }
        for (final String name : effect.getParam("ReplacementEffects").split(",")) {
            final String svar = effect.getSVar(name);
            if (!svar.contains("Event$ DamageDone") || !svar.contains("DamageTarget$")) {
                return false;
            }
        }
        return true;
    }

    /** The one that loses least by taking all the damage. */
    private static Card damageTaker(final Iterable<Card> options) {
        final CardCollection indestructible = CardLists.filter(options, c -> c.isCreature() && c.hasKeyword(Keyword.INDESTRUCTIBLE));
        return ComputerUtilCard.getWorstAI(indestructible.isEmpty() ? options : indestructible);
    }

    /** 0.3.3 (F-70: cast while nothing dealt damage): once blockers are known, if it saves the AI or more than it costs. */
    private static boolean damageTakerHelps(final Player ai, final SpellAbility sa) {
        final Combat combat = ai.getGame().getCombat();
        if (combat == null || !ai.getGame().getPhaseHandler().is(PhaseType.COMBAT_DECLARE_BLOCKERS)) {
            return false;
        }
        final Card host = sa.getHostCard();
        final Card taker = damageTaker(CardLists.getValidCards(ai.getCardsIn(ZoneType.Battlefield), sa.getParam("Choices"), ai, host, sa));
        if (taker == null) {
            return false;
        }
        if (ComputerUtilCombat.lifeInDanger(ai, combat)) {
            return true;
        }
        int saved = 0;
        for (final Card c : ai.getCreaturesInPlay()) {
            if (c != taker && !c.hasKeyword(Keyword.INDESTRUCTIBLE) && (combat.isAttacking(c) || combat.isBlocking(c))
                    && ComputerUtilCombat.combatantWouldBeDestroyed(ai, c, combat)) {
                saved += ComputerUtilCard.evaluateCreature(c);
            }
        }
        final boolean taken = !taker.isCreature() || !(taker.hasKeyword(Keyword.INDESTRUCTIBLE)
                || ((combat.isAttacking(taker) || combat.isBlocking(taker)) && ComputerUtilCombat.combatantWouldBeDestroyed(ai, taker, combat)));
        final int cost = !taken ? 0 : taker.isCreature() ? ComputerUtilCard.evaluateCreature(taker) : 200;
        return saved > cost + 50;
    }

    /**
     * Checks if the AI will play a SpellAbility with the specified AiLogic
     */
    @Override
    protected boolean checkAiLogic(final Player ai, final SpellAbility sa, final String aiLogic) {
        final Card host = sa.getHostCard();
        final Game game = ai.getGame();

        List<ZoneType> choiceZone;
        if (sa.hasParam("ChoiceZone")) {
            choiceZone = ZoneType.listValueOf(sa.getParam("ChoiceZone"));
        } else {
            choiceZone = Lists.newArrayList(ZoneType.Battlefield);
        }
        CardCollectionView choices = game.getCardsIn(choiceZone);

        if (sa.hasParam("Choices")) {
            choices = CardLists.getValidCards(choices, sa.getParam("Choices"), host.getController(), host, sa);
        }
        if ("Chooser".equals(sa.getParam("ControlledByPlayer"))) {
            choices = CardLists.filterControlledBy(choices, ai.getOpponents());
        }

        if (aiLogic.equals("AtLeast1") || aiLogic.equals("OppPreferred")) {
            return !choices.isEmpty();
        } else if (aiLogic.equals("AtLeast2") || aiLogic.equals("BestBlocker")) {
            return choices.size() >= 2;
        } else if (aiLogic.equals("Clone")) {
            final String filter = "Permanent.YouDontCtrl,Permanent.nonLegendary";
            choices = CardLists.getValidCards(choices, filter, host.getController(), host, sa);
            return !choices.isEmpty();
        } else if (aiLogic.equals("Never")) {
            return false;
        } else if (aiLogic.equals("NeedsPrevention")) {
            if (!game.getPhaseHandler().is(PhaseType.COMBAT_DECLARE_BLOCKERS)) {
                return false;
            }
            final Combat combat = game.getCombat();
            choices = CardLists.filter(choices, c -> {
                if (!combat.isAttacking(c, ai) || !combat.isUnblocked(c)) {
                    return false;
                }
                int ref = ComputerUtilAbility.getAbilitySourceName(sa).equals("Forcefield") ? 1 : 0;
                return ComputerUtilCombat.damageIfUnblocked(c, ai, combat, true) > ref;
            });
            return !choices.isEmpty();
        } else if (aiLogic.equals("Ashiok")) {
            final int loyalty = host.getCounters(CounterEnumType.LOYALTY) - 1;
            for (int i = loyalty; i >= 0; i--) {
                sa.setXManaCostPaid(i);
                choices = game.getCardsIn(choiceZone);
                choices = CardLists.getValidCards(choices, sa.getParam("Choices"), host.getController(), host, sa);
                if (!choices.isEmpty()) {
                    return true;
                }
            }

            return !choices.isEmpty();
        } else if (aiLogic.equals("RandomNonLand")) {
            return !CardLists.getValidCards(choices, "Card.nonLand", host.getController(), host, sa).isEmpty();
        } else if (aiLogic.equals("Duneblast")) {
            CardCollection aiCreatures = ai.getCreaturesInPlay();
            CardCollection oppCreatures = AiAttackController.choosePreferredDefenderPlayer(ai).getCreaturesInPlay();
            aiCreatures = CardLists.getNotKeyword(aiCreatures, Keyword.INDESTRUCTIBLE);
            oppCreatures = CardLists.getNotKeyword(oppCreatures, Keyword.INDESTRUCTIBLE);

            // Use it as a wrath, when the human creatures threat the ai's life
            if (aiCreatures.isEmpty() && ComputerUtilCombat.sumDamageIfUnblocked(oppCreatures, ai) >= ai.getLife()) {
                return true;
            }

            Card chosen = ComputerUtilCard.getBestCreatureAI(aiCreatures);
            aiCreatures.remove(chosen);
            int minGain = 200;

            return (ComputerUtilCard.evaluateCreatureList(aiCreatures) + minGain) < ComputerUtilCard
                    .evaluateCreatureList(oppCreatures);
        } else if (aiLogic.equals("OwnCard")) {
            CardCollectionView ownChoices = CardLists.filter(choices, CardPredicates.isController(ai));
            if (ownChoices.isEmpty()) {
                ownChoices = CardLists.filter(choices, CardPredicates.isControlledByAnyOf(ai.getAllies()));
            }
            return !ownChoices.isEmpty();
        } else if (aiLogic.equals("GoodCreature")) {
            for (Card choice : choices) {
                if (choice.isCreature() && ComputerUtilCard.evaluateCreature(choice) >= 250) {
                    return true;
                }
            }
            return false;
        }
        return true;
    }

    @Override
    public AiAbilityDecision chkDrawback(Player ai, SpellAbility sa) {
        if (sa.hasParam("AILogic") && !checkAiLogic(ai, sa, sa.getParam("AILogic"))) {
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }

        return checkApiLogic(ai, sa);
    }

    /* (non-Javadoc)
     * @see forge.card.ability.SpellAbilityAi#chooseSingleCard(forge.card.spellability.SpellAbility, java.util.List, boolean)
     */
    @Override
    public Card chooseSingleCard(final Player ai, final SpellAbility sa, Iterable<Card> options, boolean isOptional, Player targetedPlayer, Map<String, Object> params) {
        final Card host = sa.getHostCard();
        final Player ctrl = host.getController();
        String logic = sa.getParamOrDefault("AILogic", "");
        if (logic.contains("NotSelf")) {
            CardCollection opt = (CardCollection) options;
            if (opt.contains(host)) {
                opt.remove(host);
            }
            options = opt;
            logic = logic.replace("NotSelf", "");
        }
        Card choice = null;
        if (logic.isEmpty()) {
            // Base Logic is choose "best"
            choice = choosesDamageTaker(sa) ? damageTaker(options) : ComputerUtilCard.getBestAI(options);
        } else if ("WorstCard".equals(logic)) {
            choice = ComputerUtilCard.getWorstAI(options);
        } else if ("OwnCard".equals(logic)) {
            CardCollectionView ownChoices = CardLists.filter(options, CardPredicates.isController(ai));
            if (ownChoices.isEmpty()) {
                ownChoices = CardLists.filter(options, CardPredicates.isControlledByAnyOf(ai.getAllies()));
            }
            choice = ComputerUtilCard.getBestAI(ownChoices);
        } else if ("BestBlocker".equals(logic)) {
            if (IterableUtil.any(options, CardPredicates.UNTAPPED)) {
                options = CardLists.filter(options, CardPredicates.UNTAPPED);
            }
            choice = ComputerUtilCard.getBestCreatureAI(options);
        } else if ("Clone".equals(logic)) {
            final String filter = "Permanent.YouDontCtrl,Permanent.nonLegendary";
            CardCollection newOptions = CardLists.getValidCards(options, filter, ctrl, host, sa);
            if (!newOptions.isEmpty()) {
                options = newOptions;
            }
            choice = ComputerUtilCard.getBestAI(options);
        } else if ("RandomNonLand".equals(logic)) {
            options = CardLists.getValidCards(options, "Card.nonLand", host.getController(), host, sa);
            choice = Aggregates.random(options);
        } else if ("NeedsPrevention".equals(logic)) {
            final Game game = ai.getGame();
            final Combat combat = game.getCombat();
            CardCollectionView better = CardLists.filter(options, c -> {
                if (combat == null || !combat.isAttacking(c, ai) || !combat.isUnblocked(c)) {
                    return false;
                }
                int ref = ComputerUtilAbility.getAbilitySourceName(sa).equals("Forcefield") ? 1 : 0;
                return ComputerUtilCombat.damageIfUnblocked(c, ai, combat, true) > ref;
            });
            if (!better.isEmpty()) {
                choice = ComputerUtilCard.getBestAI(better);
            } else {
                choice = ComputerUtilCard.getBestAI(options);
            }
        } else if ("OppPreferred".equals(logic)) {
            CardCollectionView oppControlled = CardLists.filterControlledBy(options, ai.getOpponents());
            if (!oppControlled.isEmpty()) {
                choice = ComputerUtilCard.getBestAI(oppControlled);
            } else if (!isOptional) {
                CardCollectionView aiControlled = CardLists.filterControlledBy(options, ai);
                choice = ComputerUtilCard.getWorstAI(aiControlled);
            }
        } else if ("LowestCMCCreature".equals(logic)) {
            CardCollection creats = CardLists.filter(options, CardPredicates.CREATURES);
            creats = CardLists.filterToughness(creats, 1);
            if (creats.isEmpty()) {
                choice = ComputerUtilCard.getWorstAI(options);
            } else {
                creats.sort(CardLists.CmcComparator);
                choice = creats.get(0);
            }
        } else if ("NegativePowerFirst".equals(logic)) {
            Card lowest = Aggregates.itemWithMin(options, Card::getNetPower);
            if (lowest.getNetPower() <= 0) {
                choice = lowest;
            } else {
                choice = ComputerUtilCard.getBestCreatureAI(options);
            }
        } else if ("TangleWire".equals(logic)) {
            CardCollectionView betterList = CardLists.filter(options, c -> {
                if (c.isCreature()) {
                    return false;
                }
                for (SpellAbility sa1 : c.getAllSpellAbilities()) {
                    if (sa1.getPayCosts().hasTapCost()) {
                        return false;
                    }
                }
                return true;
            });
            if (!betterList.isEmpty()) {
                choice = betterList.get(0);
            } else {
                choice = ComputerUtilCard.getWorstPermanentAI(options, false, false, false, false);
            }
        } else if ("Duneblast".equals(logic)) {
            CardCollectionView aiCreatures = ai.getCreaturesInPlay();
            aiCreatures = CardLists.getNotKeyword(aiCreatures, Keyword.INDESTRUCTIBLE);

            if (aiCreatures.isEmpty()) {
                return null;
            }

            Card chosen = ComputerUtilCard.getBestCreatureAI(aiCreatures);
            return chosen;
        } else if ("OrzhovAdvokist".equals(logic)) {
            if (ai.equals(sa.getActivatingPlayer()) || // who cares if you can't attack yourself
                    (ai.getOpponents().size() > 1 && // if there is another opponent good to attack, take the counters
                    !AiAttackController.choosePreferredDefenderPlayer(ai).equals(sa.getActivatingPlayer()))) {
                choice = ComputerUtilCard.getBestAI(options);
                // TODO: would also be nice to take the counters if not in a good position to attack anyway
                //  – might also be good to do a separate AI for Noble Heritage
            }
        } else if ("Phylactery".equals(logic)) {
            CardCollection aiArtifacts = CardLists.filter(ai.getCardsIn(ZoneType.Battlefield), CardPredicates.ARTIFACTS);
            CardCollection indestructibles = CardLists.filter(aiArtifacts, CardPredicates.hasKeyword(Keyword.INDESTRUCTIBLE));
            CardCollection nonCreatures = CardLists.filter(aiArtifacts, CardPredicates.NON_CREATURES);
            CardCollection creatures = CardLists.filter(aiArtifacts, CardPredicates.CREATURES);
            if (!indestructibles.isEmpty()) {
                // Choose the worst (smallest) indestructible artifact so that the opponent would have to waste
                // removal on something unpreferred
                choice = ComputerUtilCard.getWorstAI(indestructibles);
            } else if (!nonCreatures.isEmpty()) {
                // The same as above, but for non-indestructible non-creature artifacts (they can't die in combat)
                choice = ComputerUtilCard.getWorstAI(nonCreatures);
            } else if (!creatures.isEmpty()) {
                // Choose the best (hopefully the fattest, whatever) creature so that hopefully it won't die too easily
                choice = ComputerUtilCard.getBestAI(creatures);
            }
        } else if ("NextTurnAttacker".equals(logic)) {
            choice = ComputerUtilCard.getBestCreatureToAttackNextTurnAI(ai, options);
        } else {
            choice = ComputerUtilCard.getBestAI(options);
            System.err.println("Bad ChooseCard AILogic value for " + host.getName() + " - reverting to default");
        }
        return choice;
    }
}
