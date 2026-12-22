package forge.game.staticability;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

public class StaticAbilityCantSacrifice {

    // Proliferate (GitHub issue 6): the cards to ask, found once while many cards are counted, see countingWith
    private static final ThreadLocal<List<Card>> SOURCES = new ThreadLocal<>();

    /**
     * Proliferate: counts what can be sacrificed for one cost. With 6,144 tokens every card in play was walked again for each of
     * them. The search lasts for this one count only, and nothing changes on the table while counting.
     */
    public static <T> T countingWith(final Game game, final Supplier<T> count) {
        final List<Card> outer = SOURCES.get();
        final List<Card> found = new ArrayList<>();
        for (final Card ca : game.getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES)) {
            for (final StaticAbility stAb : ca.getStaticAbilities()) {
                if (stAb.checkMode(StaticAbilityMode.CantSacrifice)) {
                    found.add(ca);
                    break;
                }
            }
        }
        SOURCES.set(found);
        try {
            return count.get();
        } finally {
            if (outer == null) {
                SOURCES.remove();
            } else {
                SOURCES.set(outer);
            }
        }
    }

    public static boolean cantSacrifice(final Card card, final SpellAbility cause, final boolean effect)  {
        final Game game = card.getGame();
        final List<Card> known = SOURCES.get();
        for (final Card ca : known != null ? known : game.getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES)) {
            for (final StaticAbility stAb : ca.getStaticAbilities()) {
                if (!stAb.checkConditions(StaticAbilityMode.CantSacrifice)) {
                    continue;
                }

                if (applyCantSacrificeAbility(stAb, card, cause, effect)) {
                    return true;
                }
            }
        }
        return false;
    }

    public static boolean applyCantSacrificeAbility(final StaticAbility stAb, final Card card, final SpellAbility cause, final boolean effect) {
        if (!stAb.matchesValidParam("ValidCard", card)) {
            return false;
        }
        if (stAb.hasParam("ForCost")) {
            if ("True".equalsIgnoreCase(stAb.getParam("ForCost")) == effect) {
                return false;
            }
        }
        if (!stAb.matchesValidParam("ValidCause", cause)) {
            return false;
        }
        return true;
    }
}
