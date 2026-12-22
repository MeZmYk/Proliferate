// mtg-ar bridge. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package forge.game;

import java.lang.ref.WeakReference;
import java.util.Map;

import com.google.common.collect.MapMaker;

import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.player.PlayerView;
import forge.game.spellability.SpellAbility;
import forge.game.zone.Zone;
import forge.game.zone.ZoneType;

/**
 * Proliferate 0.3.3: a card that is face down in exile is never shown to the other players, not even for a moment.
 *
 * FC8: Forge put a card that is exiled face down (Gonti, Necropotence, hideaway, foretell...) into exile face up and turned it
 * face down after the move. Every event of that move can make the bridge send the board, so the others could read the card.
 *
 * FC7: "you may play the exiled card" (Rabble Rousing, hideaway lands): Forge turns the card face up in exile, then asks. Until it
 * leaves exile it counts as face down for everyone but the player who is asked and those who may look at it: see hides. The bridge
 * asks that wherever it shows a card. If it wasn't played, it is face down again.
 */
public final class SecretExile {
    /** The cards that are being asked about, and who is asked. By identity: another game has cards with the same ids. */
    private static final Map<Card, WeakReference<Player>> OPEN = new MapMaker().weakKeys().makeMap();

    private SecretExile() {}

    /** Before a face-down card in exile is turned face up to ask this player about it. Returns the card, or null if it isn't one. */
    public static Card open(final Card card, final Player asked) {
        if (card == null || asked == null || !card.isFaceDown() || !card.isInZone(ZoneType.Exile)) {
            return null;
        }
        OPEN.put(card, new WeakReference<>(asked));
        return card;
    }

    /** The question is over (card = what open returned): still in exile = not played, so it is face down again. */
    public static void close(final Card card) {
        if (card == null) {
            return;
        }
        final WeakReference<Player> asked = asked(card);
        final Card now = card.getGame().getCardState(card, null); // a cancelled spell comes back as another object
        if (now != null && now.isInZone(ZoneType.Exile) && !now.isFaceDown()) {
            now.turnFaceDown(true);
            if (now != card && asked != null && asked.get() != null) {
                now.addMayLookFaceDownExile(asked.get());
            }
        }
        OPEN.remove(card);
    }

    /** Who is asked about this card, or null. A cancelled spell comes back to exile as another object, face up until it is turned down. */
    private static WeakReference<Player> asked(final Card card) {
        final WeakReference<Player> same = OPEN.get(card);
        if (same != null) {
            return same;
        }
        for (final Map.Entry<Card, WeakReference<Player>> e : OPEN.entrySet()) {
            if (e.getKey().getId() == card.getId() && e.getKey().getGame() == card.getGame()) {
                return e.getValue();
            }
        }
        return null;
    }

    /** Is this a card in exile that was turned face up only for a question? */
    public static boolean isOpen(final Card card) {
        return card != null && card.isInZone(ZoneType.Exile) && asked(card) != null;
    }

    /** Must this viewer still see it as a face-down card they can't look at? */
    public static boolean hides(final Card card, final PlayerView viewer) {
        if (!isOpen(card)) {
            return false;
        }
        final WeakReference<Player> ref = asked(card);
        final Player asked = ref == null ? null : ref.get();
        if (viewer == null || asked == null) {
            return true;
        }
        final PlayerView who = asked.getView();
        return viewer != who && viewer != who.getMindSlaveMaster() && !card.getView().mayPlayerLook(viewer);
    }

    /** GameAction.changeZone, just before the card is put into its new zone: turns it face down if that is how it is exiled. */
    static void arriving(final Card card, final SpellAbility cause, final Zone to) {
        if (cause == null || !to.is(ZoneType.Exile) || card.isFaceDown()) {
            return;
        }
        if (cause.hasParam("ExileFaceDown") || cause.isForetelling() || cause.getApi() == ApiType.Heist
                || cause.getApi() == ApiType.MakeCard && cause.hasParam("FaceDown")) {
            card.turnFaceDown(true);
        }
    }
}
