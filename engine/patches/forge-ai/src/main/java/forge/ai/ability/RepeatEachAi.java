package forge.ai.ability;

import forge.ai.*;
import forge.game.ability.AbilityUtils;
import forge.game.ability.ApiType;
import forge.game.card.*;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.player.PlayerCollection;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.TextUtil;
import org.apache.commons.lang3.StringUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;


public class RepeatEachAi extends SpellAbilityAi {

    /* (non-Javadoc)
     * @see forge.card.abilityfactory.SpellAiLogic#canPlayAI(forge.game.player.Player, forge.card.spellability.SpellAbility)
     */
    @Override
    protected AiAbilityDecision canPlay(Player aiPlayer, SpellAbility sa) {
        String logic = sa.getParam("AILogic");

        if ("PriceOfProgress".equals(logic)) {
            return SpecialCardAi.PriceOfProgress.consider(aiPlayer, sa);
        } else if ("Never".equals(logic)) {
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        } else if ("CloneAllTokens".equals(logic)) {
            List<Card> humTokenCreats = CardLists.filter(aiPlayer.getOpponents().getCreaturesInPlay(), CardPredicates.TOKEN);
            // 0.3.3 (F-67): each token's controller gets the copy, so a teammate's count too, and only creatures are copied
            List<Card> compTokenCreats = CardLists.filter(aiPlayer.getYourTeam().getCreaturesInPlay(), CardPredicates.TOKEN);

            if (compTokenCreats.size() > humTokenCreats.size()) {
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            } else {
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            }
        } else if ("BalanceLands".equals(logic)) {
            if (aiPlayer.getLandsInPlay().size() >= 5) {
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            }

            List<Player> opponents = aiPlayer.getOpponents();
            for(Player opp : opponents) {
                if (opp.getLandsInPlay().size() < 4) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }
            }
        } else if ("AllPlayerLoseLife".equals(logic)) {
            final Card source = sa.getHostCard();
            SpellAbility repeat = sa.getAdditionalAbility("RepeatSubAbility");

            String svar = repeat.getSVar(repeat.getParam("LifeAmount"));
            // replace RememberedPlayerCtrl with YouCtrl
            String svarYou = TextUtil.fastReplace(svar, "RememberedPlayer", "You");

            // Currently all Cards with that are affect all player, including AI
            if (aiPlayer.canLoseLife()) {
                int lossYou = AbilityUtils.calculateAmount(source, svarYou, repeat);

                // if playing it would cause AI to lose most life, don't do that
                if (lossYou + 5 > aiPlayer.getLife()) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }
            }

            boolean hitOpp = false;
            // need a copy for source so YouCtrl can be faked
            final Card sourceLKI = CardCopyService.getLKICopy(source);

            // check if any opponent is affected
            for (final Player opp : aiPlayer.getOpponents()) {
                if (opp.canLoseLife()) {
                    sourceLKI.setOwner(opp);
                    int lossOpp = AbilityUtils.calculateAmount(source, svarYou, repeat);
                    if (lossOpp > 0) {
                        hitOpp = true;
                    }
                }
            }

            if (hitOpp) {
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            } else {
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            }
        } else if ("EquipAll".equals(logic)) {
            if (aiPlayer.getGame().getPhaseHandler().is(PhaseType.MAIN1, aiPlayer)) {
                final CardCollection unequipped = CardLists.filter(aiPlayer.getCardsIn(ZoneType.Battlefield), card -> card.isEquipment() && card.getAttachedTo() != sa.getHostCard());

                if (!unequipped.isEmpty()) {
                    return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
                } else {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }
            }

            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }

        if (losesMostWhenTheRestGoes(aiPlayer, sa)) {
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }

        // TODO Add some normal AI variability here

        return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
    }

    /**
     * 0.3.3 (F-67: the AI cast Promise of Loyalty and sacrificed the rest of its own, better board): for "each player keeps
     * some of their permanents, the rest is sacrificed, destroyed or returned", whether the AI's side would lose about as
     * much as its rivals together. False for every other effect.
     */
    static boolean losesMostWhenTheRestGoes(final Player ai, final SpellAbility sa) {
        if (!"Player".equals(sa.getParam("RepeatPlayers")) && !"Player".equals(sa.getParam("Defined"))) {
            return false;
        }
        final List<SpellAbility> parts = new ArrayList<>();
        addParts(sa, parts);

        SpellAbility keep = null;
        String rest = null;
        for (final SpellAbility part : parts) {
            final ApiType api = part.getApi();
            if (api == ApiType.ChooseType) {
                return false; // how many each player keeps depends on the type they choose
            }
            if (keep == null && (api == ApiType.ChooseCard || (api == ApiType.PutCounter && part.hasParam("Choices")))) {
                keep = part;
            } else if (rest == null && (api == ApiType.SacrificeAll || api == ApiType.DestroyAll
                    || (api == ApiType.ChangeZoneAll && "Battlefield".equals(part.getParam("Origin"))))) {
                rest = part.getParam(api == ApiType.ChangeZoneAll ? "ChangeType" : "ValidCards");
            }
        }
        if (keep == null || rest == null) {
            return false;
        }

        // the cards it is about, without "not one of the chosen ones": nothing is chosen yet
        final StringBuilder valid = new StringBuilder();
        for (final String alternative : rest.split(",")) {
            final String[] type = alternative.split("\\.", 2);
            if (type.length < 2 || !(type[1].contains("!IsRemembered") || type[1].contains("nonChosenCard") || type[1].contains("!ChosenCard"))) {
                return false;
            }
            final StringBuilder more = new StringBuilder();
            for (final String property : type[1].split("\\+")) {
                if (!property.contains("Remembered") && !property.contains("ChosenCard")) {
                    more.append(more.length() == 0 ? "." : "+").append(property);
                }
            }
            valid.append(valid.length() == 0 ? "" : ",").append(type[0]).append(more);
        }

        final PlayerCollection rivals = ai.getOpponents();
        int ours = 0;
        for (final Player p : ai.getYourTeam()) {
            ours += valueOfTheRest(p, sa, keep, valid.toString());
        }
        int theirs = 0;
        for (final Player p : rivals) {
            theirs += valueOfTheRest(p, sa, keep, valid.toString());
        }
        // the same margin as for a board wipe (DestroyAllAi)
        return ours + 200 / Math.max(1, rivals.size()) >= theirs;
    }

    private static void addParts(final SpellAbility sa, final List<SpellAbility> parts) {
        for (SpellAbility part = sa; part != null; part = part.getSubAbility()) {
            parts.add(part);
            final SpellAbility repeat = part.getAdditionalAbility("RepeatSubAbility");
            if (repeat != null) {
                addParts(repeat, parts);
            }
        }
    }

    /** What a player loses if they keep their best cards. */
    private static int valueOfTheRest(final Player p, final SpellAbility sa, final SpellAbility keep, final String valid) {
        final Card source = sa.getHostCard();
        final List<Card> rest = new ArrayList<>(CardLists.getValidCards(p.getCardsIn(ZoneType.Battlefield), valid, source.getController(), source, sa));
        rest.sort(Comparator.comparingInt(RepeatEachAi::value).reversed());
        if (keep.hasParam("ChooseEach")) {
            for (final String type : keep.getParam("ChooseEach").split(" & ")) {
                for (final Card c : rest) {
                    if (c.getType().hasStringType(type)) {
                        rest.remove(c);
                        break;
                    }
                }
            }
        } else {
            final String amount = keep.getParamOrDefault("Amount", "1");
            final int n = keep.hasParam("EachBasicType") ? 5 : StringUtils.isNumeric(amount) ? Integer.parseInt(amount) : 1;
            rest.subList(0, Math.min(n, rest.size())).clear();
        }
        int sum = 0;
        for (final Card c : rest) {
            sum += value(c);
        }
        return sum;
    }

    private static int value(final Card c) {
        return c.isCreature() ? ComputerUtilCard.evaluateCreature(c) : 100 + 20 * c.getCMC();
    }

    @Override
    protected Card chooseSingleCard(Player ai, SpellAbility sa, Iterable<Card> options, boolean isOptional, Player targetedPlayer, Map<String, Object> params) {
        return ComputerUtilCard.getBestCreatureAI(options);
    }
}
