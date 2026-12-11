package forge.ai.ability;

import forge.ai.AiAbilityDecision;
import forge.ai.AiPlayDecision;
import forge.game.ability.AbilityUtils;
import forge.game.card.Card;
import forge.game.card.CardLists;
import forge.game.zone.ZoneType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;

public class TapOrUntapAi extends TapAiBase {

    /* (non-Javadoc)
     * @see forge.card.abilityfactory.SpellAiLogic#canPlayAI(forge.game.player.Player, java.util.Map, forge.card.spellability.SpellAbility)
     */
    @Override
    protected AiAbilityDecision checkApiLogic(Player ai, SpellAbility sa) {
        final Card source = sa.getHostCard();

        if (!sa.usesTargeting()) {
            // assume we are looking to tap human's stuff
            // TODO - check for things with untap abilities, and don't tap those.

            boolean bFlag = false;
            for (final Card c : AbilityUtils.getDefinedCards(source, sa.getParam("Defined"), sa)) {
                bFlag |= c.isUntapped();
            }

            if (!bFlag) {
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            }
        } else {
            sa.resetTargets();
            if (untapOwnTapAbility(ai, sa)) {
                return new AiAbilityDecision(90, AiPlayDecision.WillPlay);
            }
            if (!tapPrefTargeting(ai, source, sa, false)) {
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            }
        }

        return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
    }


    /**
     * MTGsimV2 change (2026-12-09): target one of our own tapped permanents that has a non-mana {T} ability it can use
     * again once untapped (Mind Over Matter on Princess Irulan Corrino); the commander first. The effect's "tap or
     * untap" choice then untaps it (PlayerControllerAi.chooseBinary, TapOrUntap: untap our own permanents).
     */
    private static boolean untapOwnTapAbility(final Player ai, final SpellAbility sa) {
        Card best = null;
        for (final Card c : CardLists.getTargetableCards(ai.getCardsIn(ZoneType.Battlefield), sa)) {
            if (!c.isTapped() || c.equals(sa.getHostCard()) || (c.isCreature() && c.isSick())) {
                continue;
            }
            for (final SpellAbility ab : c.getSpellAbilities()) {
                if (ab.isActivatedAbility() && !ab.isManaAbility() && ab.getPayCosts() != null && ab.getPayCosts().hasTapCost()) {
                    if (best == null || c.isCommander()) {
                        best = c;
                    }
                    break;
                }
            }
        }
        if (best == null) {
            return false;
        }
        sa.getTargets().add(best);
        return true;
    }
}
