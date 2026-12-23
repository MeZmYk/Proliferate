package forge.ai;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import forge.card.MagicColor;
import forge.card.mana.ManaCostShard;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardLists;
import forge.game.card.CardPredicates;
import forge.game.player.Player;
import forge.game.zone.ZoneType;

/**
 * Proliferate (smarter AI): which land to take out of the library: one for the colour the cards in hand and the commander are
 * short of (idea by RageOfAbyss). The old choice was the basic land type it has fewest of, whether it needs that colour or not.
 */
public final class SmartLand {
    private SmartLand() { }

    /** The lands of the list that help most with what the AI wants to cast; the whole list when no colour is short. */
    public static List<Card> thatHelpMost(final Player ai, final List<Card> list) {
        final Map<String, Integer> short_ = shortOf(ai);
        if (short_.isEmpty()) {
            return list;
        }
        int best = 0;
        final CardCollection helpful = new CardCollection();
        for (final Card c : list) {
            if (!c.isLand()) {
                continue;
            }
            int helps = 0;
            for (final String color : c.getProducibleColors()) {
                helps += short_.getOrDefault(color, 0);
            }
            if (helps > best) {
                best = helps;
                helpful.clear();
            }
            if (helps > 0 && helps == best) {
                helpful.add(c);
            }
        }
        return helpful.isEmpty() ? list : helpful;
    }

    /** Per colour, how many coloured symbols of the cards it wants to cast its mana sources and the lands in hand can't pay. */
    private static Map<String, Integer> shortOf(final Player ai) {
        final CardCollection sources = CardLists.filter(ai.getCardsIn(ZoneType.Battlefield), c -> !c.getManaAbilities().isEmpty());
        sources.addAll(CardLists.filter(ai.getCardsIn(ZoneType.Hand), CardPredicates.LANDS));
        final Map<String, Integer> have = new HashMap<>();
        for (final Card c : sources) {
            for (final String color : c.getProducibleColors()) {
                have.merge(color, 1, Integer::sum);
            }
        }
        final CardCollection wanted = CardLists.filter(ai.getCardsIn(ZoneType.Hand), c -> !c.isLand());
        wanted.addAll(CardLists.filter(ai.getCardsIn(ZoneType.Command), Card::isCommander));
        final Map<String, Integer> result = new HashMap<>();
        for (final Card c : wanted) {
            final Map<String, Integer> needs = new HashMap<>();
            for (final ManaCostShard shard : c.getManaCost()) {
                if (shard.isMonoColor() && !shard.isPhyrexian() && !shard.isOr2Generic()) {
                    needs.merge(MagicColor.toLongString(shard.getColorMask()), 1, Integer::sum);
                }
            }
            needs.forEach((color, n) -> {
                final int missing = n - have.getOrDefault(color, 0);
                if (missing > 0) {
                    result.merge(color, missing, Integer::sum);
                }
            });
        }
        return result;
    }
}
