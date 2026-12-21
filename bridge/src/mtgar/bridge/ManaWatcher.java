// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.HashMap;
import java.util.Map;
import java.util.TreeSet;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import forge.game.Game;
import forge.game.GameStage;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * The deck tester's "card counter": watches Forge's game events and writes down, for every player, what their
 * mana looked like. Only reads the game; Forge plays it. Per player (result "stats"):
 *   openingHand: {size, lands, mulligans, cards} the hand they kept (after mulligans), at the start of turn 1
 *   turns: [{lands, landPlayed, landInHand, sources, colors, hand, nonlandsInHand}, ...]
 *          one entry per OWN turn (first 10), taken when that turn is over: lands on the battlefield, whether they
 *          played a land that turn, whether they still had one in hand, mana sources (lands + other permanents
 *          with a mana ability, e.g. Sol Ring or Llanowar Elves; each counted once), the colors those can make,
 *          and cards in hand
 *   castOwn: names of the spells the player cast that are the player's own cards
 *   drawn: card names that went from library to hand after the game started (draws, also tutors)
 *   commanderCast: their own turn number when they first cast their commander (absent if never)
 *   commander and engine (added 2026-12-09): each turn entry also has cmdOut (commander on the battlefield), cmdReady
 *          (on the battlefield, untapped), cmdProtected (hexproof, shroud, ward or indestructible) and punishers
 *          (permanents that make opponents lose life when someone draws: Sheoldred, Underworld Dreams, Psychosis
 *          Crawler ...); per game: cmdCasts, cmdLeft (times the commander left the battlefield), cmdActivations (its
 *          activated abilities used), firstActivation (own turn), uses {card: activated/triggered abilities put on the
 *          stack}, drain (life opponents lost while one of this player's spells or abilities resolved) and drainBy {card: life}
 */
public class ManaWatcher {
    static final int TURNS = 10;
    private final Game game;
    final JsonObject stats = new JsonObject();
    private final Map<String, Integer> ownTurns = new HashMap<>();     // own turns started so far
    private final Map<String, Integer> landsPlayed = new HashMap<>();  // lands played in the current own turn
    private int lastTurn = 0;
    private Player turnOwner = null;
    private boolean openingDone = false;
    final CurveStats.Tracker curve;   // R10 real curve: first proactive play, mana used vs available, cards held (stats "curve")

    ManaWatcher(Game game) {
        this.game = game;
        this.curve = new CurveStats.Tracker(game, null);   // R10 real curve
    }

    private JsonObject of(Player p) {
        if (!stats.has(p.getName())) {
            JsonObject o = new JsonObject();
            o.add("turns", new JsonArray());
            o.add("drawn", new JsonArray());
            stats.add(p.getName(), o);
        }
        return stats.getAsJsonObject(p.getName());
    }

    @com.google.common.eventbus.Subscribe
    public void onGameEvent(forge.game.event.GameEvent event) {
        if (game.getAge() != GameStage.Play) return;   // mulligans etc. are before this
        if (!openingDone) {
            openingDone = true;
            for (Player p : game.getRegisteredPlayers()) {
                JsonObject h = new JsonObject();
                h.addProperty("size", p.getCardsIn(ZoneType.Hand).size());
                h.addProperty("lands", (int) p.getCardsIn(ZoneType.Hand).stream().filter(Card::isLand).count());
                h.addProperty("mulligans", p.getStats().getMulliganCount());
                JsonArray names = new JsonArray();
                for (Card c : p.getCardsIn(ZoneType.Hand)) names.add(c.getName());
                h.add("cards", names);
                of(p).add("openingHand", h);
                try { of(p).add("curve", curve.json(p)); } catch (RuntimeException e) { /* R10 real curve (paused) */ }   // R10 real curve: a live record, updated in place by the tracker
            }
        }
        try { curve.onEvent(event); } catch (RuntimeException e) { /* R10 real curve (paused): never break the deck tester's stats */ }
        // A new turn starts: the previous turn's owner is done -> write down their table.
        int turn = game.getPhaseHandler().getTurn();
        if (event instanceof forge.game.event.GameEventTurnPhase && turn != lastTurn) {
            if (turnOwner != null) snapshot(turnOwner);
            lastTurn = turn;
            turnOwner = game.getPhaseHandler().getPlayerTurn();
            ownTurns.merge(turnOwner.getName(), 1, Integer::sum);
            landsPlayed.put(turnOwner.getName(), 0);
        }
        if (event instanceof forge.game.event.GameEventLandPlayed lp) {
            landsPlayed.merge(lp.player().getName(), 1, Integer::sum);
        }
        if (event instanceof forge.game.event.GameEventCardChangeZone z && z.from() != null && z.to() != null
                && z.from().zoneType() == ZoneType.Library && z.to().zoneType() == ZoneType.Hand && z.to().player() != null) {
            Player p = game.getPlayer(z.to().player());
            if (p != null && z.card() != null) of(p).getAsJsonArray("drawn").add(z.card().getName());
        }
        if (event instanceof forge.game.event.GameEventSpellAbilityCast c && c.sa().isSpell() && c.sa().getHostCard() != null
                && c.sa().getHostCard().isCommander() && c.si() != null && c.si().getActivatingPlayer() != null) {
            Player p = game.getPlayer(c.si().getActivatingPlayer());
            if (!of(p).has("commanderCast")) of(p).addProperty("commanderCast", Math.max(1, ownTurns.getOrDefault(p.getName(), 1)));
            add(of(p), "cmdCasts", 1);
        }
        // 0.3.3: the spells each player cast from among their own cards ("Your cards" in the deck tester's report)
        if (event instanceof forge.game.event.GameEventSpellAbilityCast c && c.sa().isSpell() && c.sa().getHostCard() != null
                && c.si() != null && c.si().getActivatingPlayer() != null && c.si().getActivatingPlayer().equals(c.sa().getHostCard().getOwner())) {
            JsonObject o = of(game.getPlayer(c.si().getActivatingPlayer()));
            if (!o.has("castOwn")) o.add("castOwn", new JsonArray());
            o.getAsJsonArray("castOwn").add(c.sa().getHostCard().getName());
        }
        // abilities put on the stack (activated, non-mana, and triggered), by card; the commander's activations
        // (mana abilities never use the stack, so every non-spell here is an activated or a triggered ability)
        if (event instanceof forge.game.event.GameEventSpellAbilityCast c && !c.sa().isSpell() && c.sa().getHostCard() != null
                && c.si() != null && c.si().getActivatingPlayer() != null) {
            Player p = game.getPlayer(c.si().getActivatingPlayer());
            if (p != null) {
                JsonObject o = of(p);
                if (!o.has("uses")) o.add("uses", new JsonObject());
                add(o.getAsJsonObject("uses"), c.sa().getHostCard().getName(), 1);
                if (!c.si().isTrigger() && isCommanderOf(p, c.sa().getHostCard().getId())) {
                    add(o, "cmdActivations", 1);
                    if (!o.has("firstActivation")) o.addProperty("firstActivation", Math.max(1, ownTurns.getOrDefault(p.getName(), 1)));
                }
            }
        }
        // the commander leaves the battlefield (dies, exiled, bounced ...)
        if (event instanceof forge.game.event.GameEventCardChangeZone z && z.card() != null && z.from() != null
                && z.from().zoneType() == ZoneType.Battlefield && (z.to() == null || z.to().zoneType() != ZoneType.Battlefield)) {
            for (Player p : game.getRegisteredPlayers()) if (isCommanderOf(p, z.card().getId())) add(of(p), "cmdLeft", 1);
        }
        // life an opponent loses while one of a player's spells or abilities resolves = that player's drain
        if (event instanceof forge.game.event.GameEventPlayerLivesChanged lc && lc.newLives() < lc.oldLives()) {
            SpellAbility r = game.getStack().getResolvingAbility();
            Player loser = game.getPlayer(lc.player());
            if (r != null && r.getActivatingPlayer() != null && loser != null && r.getActivatingPlayer().isOpponentOf(loser)) {
                JsonObject o = of(r.getActivatingPlayer());
                int lost = lc.oldLives() - lc.newLives();
                add(o, "drain", lost);
                if (!o.has("drainBy")) o.add("drainBy", new JsonObject());
                if (r.getHostCard() != null) add(o.getAsJsonObject("drainBy"), r.getHostCard().getName(), lost);
            }
        }
    }

    private static boolean isCommanderOf(Player p, int cardId) {
        for (Card cmd : p.getCommanders()) if (cmd.getId() == cardId) return true;
        return false;
    }

    private static void add(JsonObject o, String key, int n) {
        o.addProperty(key, (o.has(key) ? o.get(key).getAsInt() : 0) + n);
    }

    /** Permanents of p that make opponents lose life when a card is drawn (theirs or p's). */
    static int punishers(Player p) {
        int n = 0;
        for (Card c : p.getCardsIn(ZoneType.Battlefield)) {
            for (forge.game.trigger.Trigger t : c.getTriggers()) {
                if (t.getMode() != forge.game.trigger.TriggerType.Drawn) continue;
                String vc = t.getParamOrDefault("ValidCard", ""), vp = t.getParamOrDefault("ValidPlayer", "");
                String exec = t.hasParam("Execute") ? c.getSVar(t.getParam("Execute")) : "";
                boolean hurts = exec.contains("LoseLife") || exec.contains("DealDamage") || exec.contains("Opponent");
                if (hurts && (vc.contains("Opp") || vp.contains("Opponent") || exec.contains("Opponent"))) {
                    n++;
                    break;
                }
            }
        }
        return n;
    }

    private static boolean isProtected(Card c) {
        return c.hasKeyword(forge.game.keyword.Keyword.HEXPROOF) || c.hasKeyword(forge.game.keyword.Keyword.SHROUD)
                || c.hasKeyword(forge.game.keyword.Keyword.WARD) || c.hasKeyword(forge.game.keyword.Keyword.INDESTRUCTIBLE);
    }

    /** One own turn is over: lands, mana sources and colors on the battlefield, cards in hand. */
    private void snapshot(Player p) {
        JsonArray turns = of(p).getAsJsonArray("turns");
        if (p.hasLost() || turns.size() >= TURNS) return;
        int lands = 0, sources = 0;
        TreeSet<String> colors = new TreeSet<>();
        for (Card c : p.getCardsIn(ZoneType.Battlefield)) {
            if (c.isLand()) lands++;
            if (c.getManaAbilities().isEmpty()) continue;
            sources++;
            colors.addAll(ViewJson.produces(c));
        }
        colors.remove("C");
        long landsInHand = p.getCardsIn(ZoneType.Hand).stream().filter(Card::isLand).count();
        JsonObject t = new JsonObject();
        t.addProperty("lands", lands);
        t.addProperty("landPlayed", landsPlayed.getOrDefault(p.getName(), 0) > 0);
        t.addProperty("landInHand", landsInHand > 0);
        t.addProperty("sources", sources);
        StringBuilder wubrg = new StringBuilder();
        for (String c : new String[] {"W", "U", "B", "R", "G"}) if (colors.contains(c)) wubrg.append(c);
        t.addProperty("colors", wubrg.toString());
        t.addProperty("hand", p.getCardsIn(ZoneType.Hand).size());
        t.addProperty("nonlandsInHand", p.getCardsIn(ZoneType.Hand).size() - landsInHand);
        boolean out = false, ready = false, prot = false;
        for (Card c : p.getCardsIn(ZoneType.Battlefield)) {   // the battlefield copy (Forge makes a new object per zone move)
            if (c.isCommander() && c.getOwner() == p) {
                out = true;
                ready |= c.isUntapped();
                prot |= isProtected(c);
            }
        }
        t.addProperty("cmdOut", out);
        t.addProperty("cmdReady", ready);
        t.addProperty("cmdProtected", prot);
        t.addProperty("punishers", punishers(p));
        turns.add(t);
    }
}
