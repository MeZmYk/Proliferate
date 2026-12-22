// mtg-ar bridge. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package forge.game.staticability;

import java.util.ArrayList;
import java.util.List;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.zone.ZoneType;

/**
 * Proliferate (GitHub issue 6): the cards whose static abilities may add a line about blocking to a creature's text.
 * Card.getAbilityText walked every card in the game for each creature, so describing a board of 3,000 tokens (in the state
 * sent to the table, or after "creature tokens you control have vigilance") took 9 million steps. While a scope is open
 * the search is made once. Only open one around code that does not change which static abilities cards have.
 */
public final class BlockTextSources implements AutoCloseable {
    private static final ThreadLocal<BlockTextSources> OPEN = new ThreadLocal<>();

    private final Game game;
    private final BlockTextSources outer;
    private List<Card> cards; // searched when first asked for

    private BlockTextSources(final Game game, final BlockTextSources outer) {
        this.game = game;
        this.outer = outer;
    }

    /** One inside another starts its own search. */
    public static BlockTextSources open(final Game game) {
        final BlockTextSources scope = new BlockTextSources(game, OPEN.get());
        OPEN.set(scope);
        return scope;
    }

    @Override
    public void close() {
        if (outer == null) {
            OPEN.remove();
        } else {
            OPEN.set(outer);
        }
    }

    public static List<Card> of(final Game game) {
        final BlockTextSources scope = OPEN.get();
        if (scope == null || scope.game != game) {
            return find(game);
        }
        if (scope.cards == null) {
            scope.cards = find(game);
        }
        return scope.cards;
    }

    private static List<Card> find(final Game game) {
        final List<Card> found = new ArrayList<>();
        for (final Card c : game.getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES)) {
            for (final StaticAbility stAb : c.getStaticAbilities()) {
                if (stAb.checkMode(StaticAbilityMode.CantBlockBy) || stAb.checkMode(StaticAbilityMode.MinMaxBlocker)) {
                    found.add(c);
                    break;
                }
            }
        }
        return found;
    }
}
