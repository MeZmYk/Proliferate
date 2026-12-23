// Forge (https://github.com/Card-Forge/forge), GPL-3.0-or-later. Changed for Proliferate (fb-0069): an entry knows when it was written.
package forge.game;

import java.io.Serializable;

import forge.game.card.CardView;

public record GameLogEntry(GameLogEntryType type, String message, CardView sourceCard, long at) implements Serializable {
    /** Proliferate: at = the clock when it was written (System.currentTimeMillis). */
    public GameLogEntry(final GameLogEntryType type, final String message, final CardView sourceCard) {
        this(type, message, sourceCard, System.currentTimeMillis());
    }

    GameLogEntry(final GameLogEntryType type, final String message) {
        this(type, message, null);
    }

    @Override
    public String toString() {
        return type.getCaption() + ": " + message;
    }
}
