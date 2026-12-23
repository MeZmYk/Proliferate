// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import com.google.common.eventbus.Subscribe;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.card.CardView;
import forge.game.event.GameEventCardChangeZone;
import forge.game.player.Player;
import forge.game.player.PlayerView;
import forge.game.zone.ZoneType;

/**
 * 0.3.3 (E-10): where everybody knows a commander to be. The box, the damage list and the mark on the card followed the card
 * itself, so a commander manifested from the top of a library was pointed out to the whole table (a face-down card with
 * "commander":true and the box's id), and one drawn from the library was announced as "Hand".
 *
 * The rule: a commander is public while it is face up in a public zone, and stays public when it is turned face down there or
 * moves on from there (cast face down from the command zone, Ixidron, bounced to a hand). Once it leaves a hand or library
 * without being shown, is manifested or cloaked, or is seen face down for the first time, nobody can tell (until it leaves the
 * battlefield, which shows it to everyone): other players keep
 * reading the last place everybody knew, and nothing on the face-down card or in the damage list points to it, until it is face
 * up again. Someone who may look at the card sees the truth.
 *
 * A cast counts from the moment the spell is really on the stack. Forge puts the card into the stack zone before its targets and
 * its payment, and Cancel puts it back without a word (GameActionUtil.rollbackAbility), so until then nothing changes for the
 * others: "you drew your commander, started to cast it and cancelled" told them "Hand". An undone cast is as if it never was: what
 * was known before it is put back (UndoSupport.Journal).
 */
final class CommanderTrack {
    private static final Map<Game, CommanderTrack> BY_GAME = java.util.Collections.synchronizedMap(new WeakHashMap<>());

    /** What is public about one commander. */
    private static final class Known {
        ZoneType real;    // where it was at the last look
        ZoneType shown;   // the last place everybody knew; null = never known
        boolean open;     // everybody knows where it is now
        boolean cast;     // it is (or was, at the last look) a spell on the stack, not a card somebody is still casting
        boolean casting;  // somebody is casting it now: in the stack zone, not on the stack yet
        boolean unsettled;   // that, or the game is just being put back: the others are told nothing new
        java.util.Optional<ZoneType> exiledFrom;   // in exile, straight from a hand or library: what `shown` was before; else null
        final Map<Integer, Integer> damage = new HashMap<>();   // player id -> commander damage dealt while that was so

        Known copy() {
            Known c = new Known();
            c.real = real; c.shown = shown; c.open = open; c.cast = cast; c.exiledFrom = exiledFrom;
            c.damage.putAll(damage);
            return c;
        }
    }

    private final java.lang.ref.WeakReference<Game> gameRef;   // weak: the map's key is this game
    private final Map<Integer, Known> known = new HashMap<>();   // the commander's card id

    private CommanderTrack(Game game) { gameRef = new java.lang.ref.WeakReference<>(game); }

    private static CommanderTrack of(Game game) {
        synchronized (BY_GAME) {
            CommanderTrack t = BY_GAME.get(game);
            if (t == null) {
                t = new CommanderTrack(game);
                BY_GAME.put(game, t);
                try { game.subscribeToEvents(t); } catch (RuntimeException e) { /* looked at with every view then */ }
                final CommanderTrack track = t;
                UndoSupport.journal(game, new UndoSupport.Journal() {
                    @Override public Object save() { return track.save(); }
                    @Override public void restore(Object saved) { track.restore((Map<?, ?>) saved); }
                });
            }
            return t;
        }
    }

    /** A commander moved: look at once, so two moves before the next view (drawn, then cast face down) are both seen. */
    @Subscribe
    public void onMove(GameEventCardChangeZone e) {
        try {
            Game game = gameRef.get();
            if (game == null || e.card() == null) return;
            restoring = false;
            ZoneType left = e.from() == null ? null : e.from().zoneType();
            for (Player p : game.getRegisteredPlayers()) for (Card c : p.getCommanders()) if (c.getId() == e.card().getId()) {
                look(game, c, false, left);
                gone(game, c, left, e.to() == null ? null : e.to().zoneType());
            }
        } catch (RuntimeException ex) {
            // the next view looks again
        }
    }

    private final Map<Integer, String> gone = new java.util.concurrent.ConcurrentHashMap<>();   // fb-0193: the commander's card id -> why it left

    /** fb-0193 (a countered commander was "Commander sent to the command zone", and he didn't know why): what put it into the graveyard or exile. */
    private void gone(Game game, Card c, ZoneType from, ZoneType to) {
        if (from == to || to != ZoneType.Graveyard && to != ZoneType.Exile) return;
        gone.remove(c.getId());
        forge.game.spellability.SpellAbility by = game.getStack().isResolving() ? game.getStack().getResolvingAbility() : null;
        String name = by == null || by.getHostCard() == null || by.getHostCard().isFaceDown() || by.getHostCard().getId() == c.getId() ? "" : by.getHostCard().getName();
        boolean other = by != null && by.getHostCard() != null && by.getHostCard().getId() != c.getId(), counters = false;
        for (forge.game.spellability.SpellAbility x = by; x != null; x = x.getSubAbility()) counters |= x.getApi() == forge.game.ability.ApiType.Counter;
        String what = from == ZoneType.Stack ? !other ? null : to == ZoneType.Graveyard || counters ? "was countered" : "was exiled"
                : from != ZoneType.Battlefield ? null : to == ZoneType.Exile ? "was exiled" : c.isCreature() ? "died" : "left the battlefield";
        if (what == null) return;
        String joined = what.equals("died") ? " to " : what.startsWith("was ") ? " by " : " because of ";
        gone.put(c.getId(), what + (name.isEmpty() ? "" : joined + name));
    }

    /** "was countered by Counterspell", "was exiled by Swords to Plowshares", "died to Murder", "died"; null when it can't be told. */
    static String whyGone(Card c) {
        CommanderTrack t = c == null || c.getGame() == null ? null : BY_GAME.get(c.getGame());
        return t == null ? null : t.gone.get(c.getId());
    }

    /** A commander is really cast: look at once, before it is countered or resolves. */
    @Subscribe
    public void onCast(forge.game.event.GameEventSpellAbilityCast e) {
        try {
            Game game = gameRef.get();
            CardView host = e.sa() == null ? null : e.sa().getHostCard();
            if (game == null || host == null) return;
            for (Player p : game.getRegisteredPlayers()) for (Card c : p.getCommanders()) if (c.getId() == host.getId()) look(game, c, false, null);
        } catch (RuntimeException ex) {
            // the next view looks again
        }
    }

    private volatile boolean restoring, undoing;   // the game is being put back (Forge; UndoSupport, until what was known is back too)

    @Subscribe
    public void onRestore(forge.game.event.GameEventSnapshotRestored e) { restoring = e.start(); }

    /** UndoSupport, around an undo: the views Forge makes of the restored game come before restore(). */
    static void undoing(Game game, boolean on) {
        CommanderTrack t = game == null ? null : BY_GAME.get(game);
        if (t != null) t.undoing = on;
    }

    private synchronized Map<Integer, Known> save() {
        Map<Integer, Known> m = new HashMap<>();
        for (Map.Entry<Integer, Known> e : known.entrySet()) m.put(e.getKey(), e.getValue().copy());
        return m;
    }

    private synchronized void restore(Map<?, ?> saved) {
        for (Map.Entry<?, ?> e : saved.entrySet()) known.put((Integer) e.getKey(), ((Known) e.getValue()).copy());
    }

    /** Is this commander a spell on the stack? */
    private static boolean onStack(Game game, Card listed) {
        for (forge.game.spellability.SpellAbilityStackInstance si : game.getStack())
            if (si.isSpell() && si.getSourceCard() != null && si.getSourceCard().getId() == listed.getId()) return true;
        return false;
    }

    /** In no zone at all: Forge has taken it out of one and not put it into the next yet (the card it lists is an old copy then). */
    private static boolean between(Game game, Card listed, Card now) {
        return now.getZone() != null && !now.getZone().contains(now) && !listed.getOwner().hasLost() && game.getCardState(listed, null) == null;
    }

    private static boolean hidden(ZoneType z) { return z == ZoneType.Hand || z == ZoneType.Library; }

    /**
     * Looks at one commander again. view = for a view (not in the middle of a move): only then is a card that came to exile from a
     * hand or library decided on. Forge exiles it face up and turns it face down a moment later (Gonti, Necropotence, hideaway), so
     * at the move itself, and while the spell or ability that did it still resolves, it can't be told; until then the last place
     * everybody knew stands. left = the zone a move Forge told us about started in (null: no move). Only such a move shows a face-down
     * card (CR 708.9): a card that is back in a hand without one was never cast, or its cast was undone.
     */
    private synchronized Known look(Game game, Card listed, boolean view, ZoneType left) {
        Card now = CardMarks.commanderNow(game, listed);
        ZoneType z = ViewJson.commanderZone(game, listed.getOwner(), listed, now);
        Known k = known.get(listed.getId());
        if (k == null) known.put(listed.getId(), k = new Known());
        k.casting = k.unsettled = false;
        if (z == null || z == ZoneType.None) return k;   // between two zones
        if (left != null && z == ZoneType.Stack) k.cast = false;   // a new cast begins
        k.casting = z == ZoneType.Stack && !k.cast && !onStack(game, listed);
        k.unsettled = k.casting || restoring || undoing || (k.real != null && between(game, listed, now));
        if (k.unsettled) return k;
        boolean faceUp = !hidden(z) && !now.isFaceDown() && !forge.game.SecretExile.isOpen(now);   // 0.3.3 (FC7): face up only for a question
        // a face-down permanent or spell that goes anywhere else is shown to everyone (CR 708.9)
        boolean revealed = !inPlay(z) && (left == ZoneType.Battlefield || left == ZoneType.Stack && k.cast);
        if (z == ZoneType.Stack) k.cast = true;
        else if (left != null) k.cast = false;
        if (k.real == null) {
            k.open = hidden(z) || faceUp;
        } else if (z != k.real) {
            k.exiledFrom = !revealed && z == ZoneType.Exile && hidden(k.real) ? java.util.Optional.ofNullable(k.shown) : null;
            if (k.exiledFrom != null) k.open = false;
            else if (revealed || faceUp) k.open = true;
            else if (hidden(k.real) || now.isManifested() || now.isCloaked()) k.open = false;
        } else if (revealed) {   // a view came between the move and Forge's word of it
            k.open = true;
            k.exiledFrom = null;
        } else if (k.exiledFrom != null) {
            if (!faceUp) {
                k.open = false;
                k.shown = k.exiledFrom.orElse(null);
            } else if (view && !game.getStack().isResolving()) k.open = true;
        } else if (faceUp) k.open = true;   // turned face up
        k.real = z;
        if (!k.open) return k;
        k.shown = z;
        for (Player p : game.getRegisteredPlayers()) {
            for (Map.Entry<Card, Integer> e : p.getCommanderDamage()) if (e.getKey().getId() == listed.getId()) k.damage.put(p.getId(), e.getValue());
        }
        return k;
    }

    private static boolean inPlay(ZoneType z) { return z == ZoneType.Battlefield || z == ZoneType.Stack; }

    /** May this viewer see which card it is, by Forge's own checks (a face-down one nobody can place: only if they may look at it)? */
    private static boolean sees(Card now, Known k, PlayerView viewer) {
        // being cast: its caster; the others know it only where they could read it before
        if (k.unsettled) return casts(now, k, viewer) || k.open && k.real != null && !hidden(k.real);
        // face up in exile, but not decided yet (look): it may be turned face down at once
        if (now.getZone() == null || k.exiledFrom != null && !k.open && !now.isFaceDown()) return k.open;
        if (forge.game.SecretExile.hides(now, viewer)) return false;   // 0.3.3 (FC7)
        CardView v = CardView.get(now);
        return v.canBeShownTo(viewer) && (!now.isFaceDown() || k.open || v.canFaceDownBeShownTo(viewer));
    }

    private static boolean casts(Card now, Known k, PlayerView viewer) {
        if (!k.casting || viewer == null || now.getController() == null) return false;
        PlayerView by = now.getController().getView();
        return viewer == by || viewer == by.getMindSlaveMaster();
    }

    /** One entry of "commanders": the truth where it is public or this viewer may see it, else the last place everybody knew. */
    static JsonObject box(Game game, Card listed, Player viewer) {
        Player owner = listed.getOwner();
        Card now = CardMarks.commanderNow(game, listed);   // the commander as it is now (Forge keeps an older copy in the list)
        Known k = of(game).look(game, listed, true, null);
        ZoneType zone = ViewJson.commanderZone(game, owner, listed, now);
        boolean sees = sees(now, k, viewer.getView());
        // its owner also knows about their own library ("put a card from your hand on top")
        boolean truth = k.unsettled ? casts(now, k, viewer.getView()) : k.open || sees || viewer == owner && zone == ZoneType.Library;
        if (!truth) zone = k.shown;
        JsonObject cj = new JsonObject();
        // no id for who can't see the card (in a hand or library): it would point at it once it is manifested
        if (sees) cj.addProperty("id", listed.getId());
        cj.addProperty("name", CardMarks.ownName(listed));
        cj.addProperty("zone", zone == null ? null : zone.toString());   // Forge's raw zone name (kept as it was)
        // QA R2-7: a friendly name for the chip ("Command zone", "Battlefield", "Graveyard"...)
        cj.addProperty("zoneLabel", owner.hasLost() ? "Out of the game" : !truth ? zone == null ? "Hidden" : ViewJson.zoneLabel(zone)
                : CardMarks.commanderPlace(listed, now, zone, viewer));   // 0.3.3 (CO-8a, CO-14 to CO-17)
        cj.addProperty("timesCast", owner.getCommanderCast(listed));   // from the command zone
        cj.addProperty("tax", 2 * owner.getCommanderCast(listed));     // commander tax: {2} more per earlier cast
        if (owner.getCommanderCast(listed) > 0 && taxInLife(listed)) cj.addProperty("taxLife", 2 * owner.getCommanderCast(listed));   // 0.3.3 (CO-4)
        Formats.commanderRole(game, now, cj);   // R10 formats: Oathbreaker / Signature spell
        return cj;
    }

    /**
     * 0.3.3 (CO-4: Liesa's box said "Tax +2"): "Rather than pay {2} for each previous time you've cast this spell from the command
     * zone this game, pay 2 life that many times". Read from the printed card, so it says the same wherever the card is.
     */
    private static boolean taxInLife(Card listed) {
        try {
            forge.game.card.CardState printed = listed.getState(forge.card.CardStateName.Original);
            if (printed != null) for (forge.game.staticability.StaticAbility st : printed.getStaticAbilities()) {
                if (st.checkMode(forge.game.staticability.StaticAbilityMode.ReduceCost) && "Stack".equals(st.getParam("EffectZone"))
                        && st.getParamOrDefault("ValidCard", "").contains("wasCastFromCommand") && !st.hasParam("Color")) return true;
            }
        } catch (RuntimeException e) {
            // only a hint: the box shows the tax as mana
        }
        return false;
    }

    /**
     * "commanderDamage" of one player: combat damage from each commander; damage by one this viewer can't place isn't in it yet.
     * viewer null = the game is over: all of it.
     */
    static JsonArray damage(Game game, Player hit, Player viewer) {
        JsonArray out = new JsonArray();
        for (Map.Entry<Card, Integer> e : hit.getCommanderDamage()) {
            Card listed = e.getKey(), now = CardMarks.commanderNow(game, listed);
            Known k = of(game).look(game, listed, true, null);
            boolean sees = viewer == null || sees(now, k, viewer.getView());
            int n = k.open || sees ? e.getValue() : k.damage.getOrDefault(hit.getId(), 0);
            if (n <= 0) continue;
            JsonObject d = new JsonObject();
            d.addProperty("commander", CardMarks.ownName(listed));
            if (sees) d.addProperty("id", listed.getId());
            d.addProperty("owner", listed.getOwner().getName());
            d.addProperty("damage", n);   // 21 from one commander = that player loses
            out.add(d);
        }
        return out;
    }

    /**
     * 0.3.3 (E-10: "Save log" during a game named the face-down commander that hit you): the lines of the saved log's COMMANDER
     * DAMAGE part. While the game runs, only what seat 1 (whose log it is) may know; everything once it is over.
     */
    static List<String> savedDamage(Game game, String seat1, boolean watched, boolean over) {
        List<String> out = new ArrayList<>();
        Player viewer = null;
        for (Player p : game.getRegisteredPlayers()) if (p.getName().equals(seat1)) viewer = p;
        if (viewer == null && !over) return out;
        for (Player hit : game.getRegisteredPlayers()) for (JsonElement e : damage(game, hit, over ? null : viewer)) {
            JsonObject d = e.getAsJsonObject();
            String own = d.get("owner").getAsString();   // 2026-12-18 (QA): "your commander", not "You's commander"
            String whose = !watched && "You".equals(own) && own.equals(seat1) ? "your commander" : own + "'s commander";
            int n = d.get("damage").getAsInt();
            out.add("- " + hit.getName() + " took " + n + " from " + d.get("commander").getAsString() + " (" + whose + ")" + (n >= 21 ? ": lethal" : ""));
        }
        return out;
    }

    /** May this viewer be told that this card is a commander? Always, unless it is face down and they can't know. */
    static boolean shows(Card c, PlayerView viewer) {
        if (!c.isFaceDown()) return true;
        Card real = c.getRealCommander();
        if (real == null || c.getGame() == null) return false;
        return sees(c, of(c.getGame()).look(c.getGame(), real, true, null), viewer);
    }
}
