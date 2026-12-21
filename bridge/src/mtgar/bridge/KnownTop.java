// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

import com.google.common.eventbus.Subscribe;
import com.google.gson.JsonObject;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.card.CardCollectionView;
import forge.game.event.GameEvent;
import forge.game.event.GameEventCardChangeZone;
import forge.game.event.GameEventShuffle;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.zone.ZoneType;

/**
 * R19 rules (#11, owner: "Enlightened Tutor... it did not go to my hand"): the top card(s) of a player's library that
 * this player knows, because they put them there themselves (a tutor's "shuffle and put that card on top", Brainstorm's
 * cards put back, a scry kept on top). ViewJson adds the known top card to the player's OWN view as "nextDraw"
 * {"id","name"} (never to anyone else's: it is hidden information); the table shows "Next draw: NAME" by the library.
 * After a search that puts the card on top (shuffle, then the card on top), the seat also gets a calm "info" line:
 * "Timely Ward is on top of your library: you'll draw it next turn".
 *
 * Known cards are remembered in order (newest on top); a shuffle forgets them all, and a card is only shown while it really
 * is the top card (drawn, milled or covered by an unknown card: no hint). Cards placed by the starting setup (no zone
 * before) never count. Only a hint: any failure means no hint.
 */
final class KnownTop {
    private static final Map<Game, KnownTop> BY_GAME = java.util.Collections.synchronizedMap(new WeakHashMap<>());

    // R19 coordinator: weak, so the WeakHashMap entry (key = this game) can be freed when the game is over
    private final java.lang.ref.WeakReference<Game> gameRef;
    private final Map<Integer, Deque<Integer>> known = new HashMap<>();   // player id -> card ids, top first
    private final Map<Integer, Boolean> shuffled = new HashMap<>();       // player id -> a shuffle just happened (a search)
    private final Map<Player, Card> pendingNotes = new HashMap<>();       // told when the spell / ability has resolved

    private KnownTop(Game game) { this.gameRef = new java.lang.ref.WeakReference<>(game); }

    /** The tracker of this game, made and subscribed on first use (ViewJson.view, before anything is played). */
    static KnownTop of(Game game) {
        if (game == null) return null;
        synchronized (BY_GAME) {
            KnownTop k = BY_GAME.get(game);
            if (k == null) {
                k = new KnownTop(game);
                BY_GAME.put(game, k);
                try { game.subscribeToEvents(k); } catch (RuntimeException e) { /* only a hint */ }
            }
            return k;
        }
    }

    @Subscribe
    public void onEvent(GameEvent event) {
        try {
            if (event instanceof GameEventShuffle s && s.player() != null) {
                synchronized (this) {
                    known.remove(s.player().getId());
                    shuffled.put(s.player().getId(), true);
                }
                return;
            }
            // "a shuffle just happened" only lasts until the effect is done (a fetch land's shuffle then a later scry: no note)
            if (event instanceof forge.game.event.GameEventSpellResolved || event instanceof forge.game.event.GameEventTurnPhase) {
                Map<Player, Card> notes;
                synchronized (this) { shuffled.clear(); notes = new HashMap<>(pendingNotes); pendingNotes.clear(); }
                // the note goes after the "Enlightened Tutor resolves" log line (the seats got it with this event first)
                for (Map.Entry<Player, Card> n : notes.entrySet()) tellOwner(n.getKey(), n.getValue());
                return;
            }
            if (!(event instanceof GameEventCardChangeZone e) || e.card() == null || e.to() == null) return;
            if (e.to().zoneType() != ZoneType.Library) {
                synchronized (this) { shuffled.clear(); }
                return;
            }
            if (e.from() == null) return;   // the starting setup / a test state: nobody looked at it
            Game game = gameRef.get();
            if (game == null) return;
            Player owner = e.to().player() == null ? null : game.getPlayer(e.to().player());
            if (owner == null) return;
            CardCollectionView lib = owner.getCardsIn(ZoneType.Library);
            if (lib.isEmpty() || lib.get(0).getId() != e.card().getId()) return;   // not put on top
            boolean search = e.from().zoneType() == ZoneType.Library;
            boolean afterShuffle;
            synchronized (this) {
                known.computeIfAbsent(owner.getId(), k -> new ArrayDeque<>()).remove(e.card().getId());
                known.get(owner.getId()).addFirst(e.card().getId());
                afterShuffle = Boolean.TRUE.equals(shuffled.remove(owner.getId()));
            }
            // a search back into the library: shuffle, then the card on top (Enlightened / Mystical / Worldly / Vampiric Tutor)
            if (search && afterShuffle) synchronized (this) { pendingNotes.put(owner, lib.get(0)); }
        } catch (RuntimeException ex) {
            // only a hint
        }
    }

    private void tellOwner(Player owner, Card top) {
        Game game = gameRef.get();
        if (game == null) return;
        Decider d = Decider.forPlayer(game, owner);
        Card now = knownTop(owner);
        if (d == null || now == null || now.getId() != top.getId()) return;   // still on top (nothing drew it meanwhile)
        boolean thisTurn = game.getPhaseHandler().isPlayerTurn(owner) && game.getPhaseHandler().getPhase() != null
                && game.getPhaseHandler().getPhase().isBefore(PhaseType.DRAW);
        d.note("info", top.getName() + " is on top of your library: you'll draw it " + (thisTurn ? "this turn" : "next turn"));
    }

    /** The top card of p's library if p knows it, else null. */
    synchronized Card knownTop(Player p) {
        Deque<Integer> q = known.get(p.getId());
        if (q == null || q.isEmpty()) return null;
        CardCollectionView lib = p.getCardsIn(ZoneType.Library);
        if (lib.isEmpty()) return null;
        java.util.Set<Integer> inLib = new java.util.HashSet<>();
        for (Card c : lib) inLib.add(c.getId());
        q.removeIf(id -> !inLib.contains(id));   // drawn, milled, exiled...
        Integer first = q.peekFirst();
        return first != null && first == lib.get(0).getId() ? lib.get(0) : null;
    }

    /** ViewJson: "nextDraw":{"id","name"} on the viewer's own player object, while its top card is known to it. */
    static void addTo(Game game, Player viewer, JsonObject pj) {
        try {
            KnownTop k = of(game);
            Card c = k == null ? null : k.knownTop(viewer);
            // 0.3.3 (zones audit: Oracle of Mul Daya / Courser of Kruphix): your top card revealed by an effect is known too
            if (c == null) {
                forge.game.card.CardCollectionView lib = viewer.getCardsIn(forge.game.zone.ZoneType.Library);
                if (!lib.isEmpty() && forge.game.card.CardView.get(lib.get(0)).canBeShownTo(viewer.getView())) c = lib.get(0);
            }
            if (c == null) return;
            JsonObject o = new JsonObject();
            o.addProperty("id", c.getId());
            o.addProperty("name", c.getName());
            pj.add("nextDraw", o);
        } catch (RuntimeException e) {
            // only a hint
        }
    }
}
