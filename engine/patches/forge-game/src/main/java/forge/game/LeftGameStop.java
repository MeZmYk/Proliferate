// Copyright (C) 2026 Smiles. GPL-3.0-or-later.
package forge.game;

/**
 * Proliferate (0.3.3, E-1): stops an effect that asks a player who left (or anybody after the game's end) the same thing for
 * ever: many effects ask again until they get a real answer. An Error, so no "catch (Exception)" on the way swallows it.
 * Game over: it ends the game's thread. Else the spell or ability that was resolving stops here (MagicStack.resolveStack)
 * and the others play on.
 */
public final class LeftGameStop extends Error {
    private static final long serialVersionUID = 1L;

    public LeftGameStop(final String why) {
        super(why, null, false, false);
    }
}
