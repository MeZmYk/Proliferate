package forge.ai;

import forge.card.MagicColor;
import forge.card.mana.ManaCost;
import forge.card.mana.ManaCostParser;
import forge.card.mana.ManaCostShard;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardLists;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Proliferate (smarter AI): two ways the AI threw its own cards, or the whole game, away.
 * Pact of Negation and its kind: cast for nothing, and at the next upkeep it couldn't pay and lost the game.
 * Shallow Grave, Goryo's Vengeance, Through the Breach and their kind: the creature has haste and is gone at the end of the
 * turn, and the AI brought it back in somebody else's turn, where it can't attack.
 */
final class SmartTiming {
    private SmartTiming() { }

    static boolean mustWait(final Player ai, final SpellAbility sa) {
        return SmartAi.on(ai, SmartAi.TIMING) && (cantPayAtUpkeep(ai, sa) || borrowedTooEarly(ai, sa));
    }

    private static boolean cantPayAtUpkeep(final Player ai, final SpellAbility sa) {
        for (SpellAbility part = sa; part != null; part = part.getSubAbility()) {
            if (part.getApi() != ApiType.DelayedTrigger || !part.hasParam("Execute")) {
                continue;
            }
            final SpellAbility later = part.getAdditionalAbility("Execute");
            if (later == null || later.getApi() != ApiType.LosesGame || !later.hasParam("UnlessCost")) {
                continue;
            }
            final ManaCost cost;
            try {
                cost = new ManaCost(new ManaCostParser(later.getParam("UnlessCost")));
            } catch (RuntimeException e) {
                return false; // not a plain mana cost
            }
            final CardCollection sources = CardLists.filter(ai.getCardsIn(ZoneType.Battlefield), c -> !c.getManaAbilities().isEmpty());
            if (sources.size() < cost.getCMC()) {
                return true;
            }
            for (final byte color : MagicColor.WUBRG) {
                int need = 0;
                for (final ManaCostShard shard : cost) {
                    need += shard.isColor(color) && shard.isMonoColor() ? 1 : 0;
                }
                if (need > 0 && need > CardLists.count(sources, c -> c.canProduceColorMana(java.util.Set.of(MagicColor.toLongString(color))))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean borrowedTooEarly(final Player ai, final SpellAbility sa) {
        boolean comes = false, leaves = false;
        for (SpellAbility part = sa; part != null; part = part.getSubAbility()) {
            comes |= part.getApi() == ApiType.ChangeZone && "Battlefield".equals(part.getParam("Destination"));
            leaves |= part.hasParam("AtEOT") && String.valueOf(part.getParam("Keywords")).contains("Haste");
        }
        if (!comes || !leaves) {
            return false;
        }
        final PhaseHandler ph = ai.getGame().getPhaseHandler();
        return !ph.isPlayerTurn(ai) || ph.getPhase().isBefore(PhaseType.MAIN1) || ph.getPhase().isAfter(PhaseType.COMBAT_BEGIN);
    }
}
