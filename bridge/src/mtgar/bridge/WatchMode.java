// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import forge.LobbyPlayer;
import forge.ai.LobbyPlayerAi;
import forge.game.Game;
import forge.game.GameEndReason;
import forge.game.card.Card;
import forge.game.card.CardView;
import forge.game.event.GameEvent;
import forge.game.event.GameEventAttackersDeclared;
import forge.game.event.GameEventBlockersDeclared;
import forge.game.event.GameEventLandPlayed;
import forge.game.event.GameEventMulligan;
import forge.game.event.GameEventSpellAbilityCast;
import forge.game.event.GameEventTurnBegan;
import forge.game.player.IGameEntitiesFactory;
import forge.game.player.Player;
import forge.game.player.PlayerController;
import forge.game.player.PlayerView;
import forge.game.spellability.SpellAbility;
import forge.game.spellability.SpellAbilityStackInstance;
import forge.game.zone.ZoneType;

/**
 * R18 watch ("Watch the AI": the owner loves watching an AI pilot their deck from behind its seat, as NeoForge does).
 *
 * Seat 1 of a watch game is Forge's AI, but its Decider still streams the game to the client from that seat's point of view
 * (its hand face up, everything else as that player sees it). The Decider never asks anything: the seat's controller is
 * Forge's own PlayerControllerAi. This class adds, for that one seat:
 *   - controls from the client, sent as {"type":"settings","smartStops":{"watch":{"paused":true,"speed":"slow",
 *     "showHands":true,"leave":true}}} (the existing settings path, applied the moment it arrives);
 *   - pacing of EVERY player's actions (the watched seat's too) at the chosen speed (Decider's own presentation pauses;
 *     Slow 1.6x, Normal 1x, Fast 0.5x of the Normal times), and Pause: the game thread waits at the next game event;
 *   - "state.watch" on every state ({seat, paused, speed, showHands}) and, with Show all hands, every opponent's hand;
 *   - captions of what the watched AI decides, with a short reason where Forge tells us (the ability's kind):
 *     {"type":"watch","kind":"cast","caption":"Casts Cultivate","why":"Ramp: puts a land onto the battlefield",...}.
 * Leave (or the app stopping the game) ends the game as a draw on the game thread.
 * Normal games never create one of these: everything here is reached only through WatchMode.of(channel) != null.
 */
final class WatchMode {

    // ------------------------------------------------------------------ registry (seat 1's channel -> its watch)

    /** Weak keys; the value holds the Decider only weakly (a Decider holds its channel: a strong value would keep the key). */
    private static final Map<Channel, WatchMode> REG = Collections.synchronizedMap(new WeakHashMap<>());

    /** Mark this seat channel as a watch seat (AppServer, tests). Its games stay watch games, rematches included. */
    static WatchMode register(Channel channel) {
        WatchMode w = new WatchMode();
        REG.put(channel, w);
        return w;
    }

    /** The watch for this seat channel, or null for a normal (human) seat. */
    static WatchMode of(Channel channel) {
        return channel == null ? null : REG.get(channel);
    }

    /** The viewer left (or the app ends the game): the game ends at its next event; any pause or pacing wait ends now. */
    static void leave(Channel channel) {
        WatchMode w = of(channel);
        if (w != null) w.leave();
    }

    // ------------------------------------------------------------------ controls

    private final Object lock = new Object();
    volatile boolean paused = false;
    volatile boolean showHands = false;
    volatile boolean leaving = false;
    volatile String speed = "normal";
    /** A control changed while the game was paused: send a fresh state from the game thread (hands shown/hidden). */
    private volatile boolean dirty = false;
    private java.lang.ref.WeakReference<Decider> decider = new java.lang.ref.WeakReference<>(null);

    /** The pacing multiplier (Decider.paceFactor): Slow 1.6, Normal 1, Fast 0.5; "instant" (tests) and leaving = none. */
    double factor() {
        if (leaving) return 0;
        return switch (speed) {
            case "slow" -> 1.6;
            case "fast" -> 0.5;
            case "instant" -> 0;
            default -> 1.0;
        };
    }

    /** The watched seat's current Decider, or null (tests). */
    Decider decider() { return decider.get(); }

    /** A new game on this seat (first game or a rematch): its Decider, a fresh start (playing, not paused). */
    void bind(Decider d, Channel channel) {
        decider = new java.lang.ref.WeakReference<>(d);
        d.watch = this;
        paused = false;
        leaving = false;
        mulligans = 0;
        keptSent = false;
        channel.onSettings(this::apply);   // replaces the normal seat's smart-stops sink: nothing here can touch the game's rules
    }

    /** Settings from the client (any thread): only the "watch" part counts. */
    void apply(JsonObject smartStops) {
        if (smartStops == null || !smartStops.has("watch") || !smartStops.get("watch").isJsonObject()) return;
        JsonObject w = smartStops.getAsJsonObject("watch");
        if (bool(w, "leave")) { leave(); return; }
        if (w.has("paused")) paused = bool(w, "paused");
        if (w.has("showHands")) showHands = bool(w, "showHands");
        if (w.has("speed") && w.get("speed").isJsonPrimitive()) {
            String s = w.get("speed").getAsString().toLowerCase();
            if (List.of("slow", "normal", "fast", "instant").contains(s)) speed = s;
        }
        dirty = true;
        synchronized (lock) { lock.notifyAll(); }
    }

    void leave() {
        leaving = true;
        paused = false;
        synchronized (lock) { lock.notifyAll(); }
    }

    private static boolean bool(JsonObject o, String k) {
        try {
            return o.has(k) && o.get(k).isJsonPrimitive() && o.get(k).getAsBoolean();
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * Called by the Decider at every game event, on the game thread, before anything is sent. Ends the game when the viewer
     * left; while paused, waits here (the Decider counts as "waiting for a person", so the stall watchdog never fires).
     */
    void gate(Decider d, Game game) {
        if (game == null || game.isGameOver()) return;
        if (leaving) { end(game); return; }
        if (dirty && !paused) dirty = false;   // the next state carries the new settings anyway
        if (!paused || game.getAction().isEnteringTogether()) return;   // tokens entering together: when all are there
        if (GamePause.aiDeciding(game)) return;   // R19 pause: never inside an AI's timed decision (it would eat its thinking time)
        d.flushPending();
        long t0 = System.currentTimeMillis();
        d.waitingSince = t0;
        try {
            while (paused && !leaving && !game.isGameOver()) {
                if (dirty) { dirty = false; d.pushState("WatchSettings"); }   // e.g. Show all hands while paused
                synchronized (lock) {
                    if (paused && !leaving && !dirty) {
                        try { lock.wait(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
                    }
                }
            }
        } finally {
            d.waitingSince = 0;
            long held = System.currentTimeMillis() - t0;   // R19 pause: no timer counts the time held
            d.pausedTotalMs += held;
            d.shiftPace(t0, held);
        }
        if (leaving) end(game);
    }

    /** A presentation pause (Decider.payOwedPause) that ends early when the viewer leaves. */
    void sleep(long ms) {
        long end = System.currentTimeMillis() + ms;
        synchronized (lock) {
            long left;
            while (!leaving && (left = end - System.currentTimeMillis()) > 0) {
                try { lock.wait(left); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
            }
        }
    }

    private static void end(Game game) {
        try {
            if (!game.isGameOver()) game.setGameOver(GameEndReason.Draw);   // Forge stops at its next check
        } catch (RuntimeException e) {
            System.err.println("[watch] could not end the game: " + e);
        }
    }

    /** "watch" on the watched seat's state, plus every opponent's hand while Show all hands is on. Game thread. */
    void decorate(Game game, Player viewer, JsonObject state) {
        if (game == null || viewer == null || state == null) return;
        JsonObject w = new JsonObject();
        w.addProperty("seat", viewer.getName());
        w.addProperty("paused", paused);
        w.addProperty("speed", speed);
        w.addProperty("showHands", showHands);
        state.add("watch", w);
        if (!showHands || !state.has("players")) return;
        try {
            for (JsonElement e : state.getAsJsonArray("players")) {
                JsonObject pj = e.getAsJsonObject();
                String name = pj.has("name") ? pj.get("name").getAsString() : "";
                if (name.equals(viewer.getName()) || pj.has("hand")) continue;
                for (Player p : game.getRegisteredPlayers()) {
                    if (!p.getName().equals(name) || p.hasLost()) continue;
                    pj.add("hand", ViewJson.cards(p.getCardsIn(ZoneType.Hand), p.getView()));   // as that player sees it
                    pj.addProperty("handRevealed", true);
                }
            }
        } catch (RuntimeException e) {
            // only a view: never break the state
        }
    }

    // ------------------------------------------------------------------ captions

    private int mulligans = 0;
    private boolean keptSent = false;

    /** After the Decider queued this event's update (game thread): a caption when the watched AI decided something. */
    void onEvent(Decider d, Game game, GameEvent event) {
        Player me = d.player();
        if (me == null || game == null) return;
        try {
            JsonObject c = caption(game, me, event);
            if (c == null) return;
            c.addProperty("type", "watch");
            c.addProperty("player", me.getName());
            c.addProperty("turn", game.getPhaseHandler().getTurn());
            d.send(c);
        } catch (RuntimeException e) {
            // only a caption: never break the game
        }
    }

    private JsonObject caption(Game game, Player me, GameEvent event) {
        int myId = me.getId();
        if (event instanceof GameEventMulligan e && e.player() != null && e.player().getId() == myId) {
            mulligans++;
            return cap("mulligan", "Mulligans", "Not happy with the opening hand: shuffles it away for a new one", null);
        }
        if (event instanceof GameEventTurnBegan e && !keptSent && e.turnNumber() >= 1) {
            keptSent = true;
            int n = me.getCardsIn(ZoneType.Hand).size();
            return cap("keep", "Keeps " + n + " cards",
                    mulligans == 0 ? "Happy with the opening hand" : "After " + mulligans + (mulligans == 1 ? " mulligan" : " mulligans"), null);
        }
        if (event instanceof GameEventLandPlayed e && e.player() != null && e.player().getId() == myId) {
            JsonObject c = cap("land", "Plays " + e.land().getName(), "Its land for the turn", null);
            c.addProperty("card", e.land().getId());
            return c;
        }
        if (event instanceof GameEventSpellAbilityCast e && e.si() != null && e.si().getActivatingPlayer() != null
                && e.si().getActivatingPlayer().getId() == myId) {
            SpellAbilityStackInstance si = null;
            for (SpellAbilityStackInstance s : game.getStack()) if (s.getId() == e.si().getId()) { si = s; break; }
            SpellAbility sa = si != null ? si.getSpellAbility() : null;
            CardView host = e.sa().getHostCard();
            String name = host == null ? "something" : host.getName();
            boolean trigger = si != null ? si.isTrigger() : e.si().isTrigger();
            String kind = e.sa().isSpell() ? "cast" : trigger ? "trigger" : "ability";
            String text = kind.equals("cast") ? "Casts " + name : kind.equals("trigger") ? name + " triggers" : "Activates " + name;
            List<String> targets = sa == null ? List.of() : targets(sa, me);
            JsonObject c = cap(kind, text, sa == null ? null : why(sa), targets);
            if (host != null) c.addProperty("card", host.getId());
            return c;
        }
        if (event instanceof GameEventAttackersDeclared e && e.player() != null && e.player().getId() == myId && !e.attackersMap().isEmpty()) {
            Map<String, List<CardView>> by = new LinkedHashMap<>();
            for (var a : e.attackersMap().entries()) {
                String def = a.getKey() instanceof PlayerView pv ? pv.getName() : a.getKey().getName();
                by.computeIfAbsent(def, k -> new ArrayList<>()).add(a.getValue());
            }
            List<String> parts = new ArrayList<>(), whys = new ArrayList<>();
            for (var en : by.entrySet()) {
                List<String> names = new ArrayList<>();
                int power = 0;
                for (CardView cv : en.getValue()) {
                    names.add(cv.getName());
                    try { power = forge.util.BigNum.add(power, Math.max(0, cv.getCurrentState().getPower())); } catch (RuntimeException ex) { /* unknown */ }
                }
                parts.add(en.getKey() + " with " + (names.size() > 3 ? names.size() + " creatures" : String.join(", ", names)));
                Integer life = null;
                for (var a : e.attackersMap().keySet()) if (a instanceof PlayerView pv && pv.getName().equals(en.getKey())) life = pv.getLife();
                whys.add(power + " power at " + en.getKey() + (life != null ? " (" + life + " life)" : ""));
            }
            return cap("attack", "Attacks " + String.join(" and ", parts), String.join("; ", whys), null);
        }
        if (event instanceof GameEventBlockersDeclared e && e.defendingPlayer() != null && e.defendingPlayer().getId() == myId) {
            List<String> blocks = new ArrayList<>(), whys = new ArrayList<>();
            for (var m : e.blockers().values()) {
                for (var b : m.entries()) {
                    CardView att = b.getKey(), blk = b.getValue();
                    if (att.getId() == blk.getId()) continue;   // unblocked: listed as itself
                    blocks.add(att.getName() + " with " + blk.getName());
                    whys.add(blockWhy(att, blk));
                }
            }
            if (blocks.isEmpty()) return null;
            return cap("block", "Blocks " + String.join(", ", blocks), String.join("; ", dedupe(whys)), null);
        }
        return null;
    }

    private static List<String> dedupe(List<String> l) {
        List<String> out = new ArrayList<>();
        for (String s : l) if (!out.contains(s)) out.add(s);
        return out;
    }

    private static String blockWhy(CardView att, CardView blk) {
        try {
            int ap = att.getCurrentState().getPower(), at = att.getCurrentState().getToughness();
            int bp = blk.getCurrentState().getPower(), bt = blk.getCurrentState().getToughness();
            boolean kills = bp >= at, survives = bt > ap;
            if (kills && survives) return blk.getName() + " kills the attacker and survives";
            if (kills) return "a trade: both creatures die";
            if (survives) return blk.getName() + " survives the hit";
            return "a chump block, to save life";
        } catch (RuntimeException e) {
            return "to stop the damage";
        }
    }

    private static JsonObject cap(String kind, String caption, String why, List<String> targets) {
        JsonObject c = new JsonObject();
        c.addProperty("kind", kind);
        c.addProperty("caption", caption);
        if (why != null && !why.isBlank()) c.addProperty("why", SmartStops.cap(why));
        if (targets != null && !targets.isEmpty()) {
            JsonArray t = new JsonArray();
            targets.forEach(t::add);
            c.add("targets", t);
        }
        return c;
    }

    /** Names of what this spell or ability targets ("Opponent 1", "Llanowar Elves"), in order, without repeats. */
    static List<String> targets(SpellAbility sa, Player me) {
        List<String> out = new ArrayList<>();
        for (SpellAbility s = sa; s != null; s = s.getSubAbility()) {
            if (s.getTargets() == null) continue;
            for (Card c : s.getTargets().getTargetCards()) if (!out.contains(c.getName())) out.add(c.getName());
            for (Player p : s.getTargets().getTargetPlayers()) {
                String n = p == me ? "itself" : p.getName();
                if (!out.contains(n)) out.add(n);
            }
            for (SpellAbility t : s.getTargets().getTargetSpells()) {
                String n = t.getHostCard() == null ? "a spell" : t.getHostCard().getName();
                if (!out.contains(n)) out.add(n);
            }
        }
        return out;
    }

    /**
     * A short reason for a spell or ability, from what Forge says it does (its ability kind and zones): "Ramp: puts a land
     * onto the battlefield", "Removal: destroys a permanent", "Card draw"... At most two parts; null when nothing is known.
     */
    static String why(SpellAbility sa) {
        List<String> parts = new ArrayList<>();
        for (SpellAbility s = sa; s != null && parts.size() < 2; s = s.getSubAbility()) {
            String w = whyOne(s);
            if (w != null && !parts.contains(w)) parts.add(w);
        }
        Card host = sa.getHostCard();
        if (parts.isEmpty() && sa.isSpell() && host != null) {
            if (host.isCreature()) parts.add("Adds a creature to the board");
            else if (host.isPlaneswalker()) parts.add("Adds a planeswalker to the board");
            else if (host.isArtifact() && !host.getManaAbilities().isEmpty()) parts.add("Ramp: a mana rock");
            else if (host.isEquipment()) parts.add("Equipment for its creatures");
            else if (host.isAura()) parts.add("An aura");
            else if (host.isPermanent()) parts.add("A permanent with a lasting effect");
        }
        return parts.isEmpty() ? null : String.join("; ", parts);
    }

    private static boolean fetchLand(SpellAbility s) {
        SpellAbility root = s.getRootAbility();
        if (s.getHostCard() == null || !s.getHostCard().isLand() || root.getPayCosts() == null) return false;
        for (forge.game.cost.CostPart p : root.getPayCosts().getCostParts()) if (p instanceof forge.game.cost.CostSacrifice && p.payCostFromSource()) return true;
        return false;
    }

    /** Does a later part of this ability let someone play the cards (an effect with a MayPlay static ability)? */
    private static boolean mayPlayAfter(SpellAbility s) {
        for (SpellAbility n = s.getSubAbility(); n != null; n = n.getSubAbility()) {
            if (!n.hasParam("StaticAbilities")) continue;
            for (String st : n.getParam("StaticAbilities").split(",")) if (n.getSVar(st.trim()).contains("MayPlay$ True")) return true;
        }
        return false;
    }

    private static String whyOne(SpellAbility s) {
        if (s.getApi() == null) return null;
        String api = s.getApi().name();
        String origin = String.valueOf(s.getParam("Origin")), dest = String.valueOf(s.getParam("Destination"));
        String type = String.valueOf(s.getParam("ChangeType"));
        boolean all = api.endsWith("All");
        switch (api) {
            case "ChangeZone", "ChangeZoneAll": {
                if (origin.contains("Library")) {
                    // 0.3.3 (F-26): a land that sacrifices itself for another one (Evolving Wilds) is no ramp
                    if (type.contains("Land") && fetchLand(s)) return "Fetches a land";
                    if (type.contains("Land") && dest.contains("Battlefield")) return "Ramp: puts a land onto the battlefield";
                    if (type.contains("Land")) return "Fetches a land";
                    if (dest.contains("Hand")) return "Tutor: searches the library for a card";
                    if (dest.contains("Battlefield")) return "Puts a card from the library onto the battlefield";
                    return null;
                }
                if (origin.contains("Graveyard")) {
                    if (dest.contains("Battlefield")) return "Reanimation: brings a card back onto the battlefield";
                    if (dest.contains("Hand")) return "Gets a card back from the graveyard";
                    if (dest.contains("Exile")) return "Exiles cards from a graveyard";
                    return null;
                }
                if (origin.contains("Battlefield") || origin.equals("null")) {
                    if (dest.contains("Exile")) return all ? "Board wipe: exiles permanents" : "Removal: exiles a permanent";
                    if (dest.contains("Hand")) return all ? "Bounces permanents to their owners' hands" : "Bounces a permanent to its owner's hand";
                    if (dest.contains("Library")) return "Removal: puts a permanent into its owner's library";
                    if (dest.contains("Battlefield")) return "Puts a card onto the battlefield";
                }
                return null;
            }
            case "Destroy": return "Removal: destroys a permanent";
            case "DestroyAll": return "Board wipe: destroys permanents";
            case "SacrificeAll": return "Board wipe: makes players sacrifice";
            case "Sacrifice": return "Makes a sacrifice";
            case "DealDamage": return "Deals damage";
            case "DamageAll": return "Damages everything at once";
            case "Draw": return "Card draw";
            case "Dig", "DigUntil": {
                // 0.3.3 (F-26): Prosper, Light Up the Stage: exiled to be played, not dug for
                if (("" + s.getParam("DestinationZone") + s.getParam("FoundDestination")).contains("Exile") && mayPlayAfter(s))
                    return "1".equals(s.getParam("DigNum")) ? "Exiles a card it may play" : "Exiles cards it may play";
                return "Digs for cards";
            }
            case "Scry": return "Scry: sets up its next draws";
            case "Surveil": return "Surveil: sets up its next draws";
            case "Counter": return "Counters a spell";
            case "Token", "CopyPermanent": return "Makes tokens";
            case "Pump": return "Pumps a creature";
            case "PumpAll": return "Pumps its creatures";
            case "PutCounter", "PutCounterAll": return "Adds counters";
            case "GainLife": return "Gains life";
            case "LoseLife": return "Drains life";
            case "Discard": return "Makes a player discard";
            case "Attach": return "Attaches it (equip / enchant)";
            case "Mill": return "Mills cards";
            case "GainControl": return "Takes control of a permanent";
            case "Fight": return "Removal: makes creatures fight";
            case "Protection", "ProtectionAll": return "Protects its permanents";
            case "AddTurn": return "Takes an extra turn";
            case "CopySpellAbility": return "Copies a spell";
            case "Animate", "AnimateAll": return "Turns something into a creature";
            case "Tap", "TapAll": return "Taps down blockers";
            case "Untap", "UntapAll": return "Untaps permanents";
            case "Regenerate": return "Protects a creature (regenerate)";
            case "Play": return "Plays a card without paying for it";
            case "Mana", "ManaReflected": return "For mana";
            default: return null;
        }
    }

    // ------------------------------------------------------------------ the watched seat's lobby player

    /**
     * Wraps the AI lobby player made exactly as for any AI seat (style, keep-hand, planar die): the in-game player and its
     * PlayerControllerAi come from it unchanged; the Decider only gets attached so the seat's view streams to the client.
     */
    static LobbyPlayer lobbyPlayer(LobbyPlayer base, Decider decider) {
        return new WatchedAi(base, decider);
    }

    static final class WatchedAi extends LobbyPlayerAi {
        private final LobbyPlayer base;
        private final Decider decider;
        /** The game this seat is watched in: the first one it was made for (LiveGame makes a new WatchedAi per game). */
        private Game real;

        WatchedAi(LobbyPlayer base, Decider decider) {
            super(base.getName(), null);
            this.base = base;
            this.decider = decider;
            setAvatarIndex(base.getAvatarIndex());
            if (base instanceof LobbyPlayerAi ai) setAiProfile(ai.getAiProfile());
        }

        @Override
        public Player createIngamePlayer(Game game, int id) {
            Player p = ((IGameEntitiesFactory) base).createIngamePlayer(game, id);
            // 0.3.3 (Discord, MythNight: with Strong AI "our hands keep on changing ... two or three games mixed into one"):
            // Strong AI tries its moves on copies of the game, and Forge's GameCopier keeps any LobbyPlayerAi, so it calls this
            // for every copy too. Attaching there pointed the watched view at the simulated games. Only the real game (the
            // first one) gets the Decider; Game.isSimulationCopy() can't tell yet, Forge sets it after this constructor call.
            synchronized (this) {
                if (real == null) real = game;
            }
            if (real == game) decider.attach(game, p, () -> {});   // never asked anything: no concede path
            return p;
        }

        @Override
        public PlayerController createMindSlaveController(Player master, Player slave) {
            return ((IGameEntitiesFactory) base).createMindSlaveController(master, slave);
        }
    }
}
