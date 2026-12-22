// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import com.google.gson.JsonObject;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.card.CounterEnumType;
import forge.game.player.Player;
import forge.game.zone.ZoneType;

/**
 * Round 10 (table pack): the player-level designations Forge tracks that the table did not show yet, as JSON for the
 * state ("status" per player, plus "dayNight" / "monarch" / "initiative" for the whole game). All of it is public
 * information: everyone at a real table can see who is the monarch, the Ring's level, a player's speed and counters.
 *
 *   players[i].status = {"monarch":true, "initiative":true, "blessing":true, "enduringStory":true, "speed":3, "maxSpeed":true,
 *                        "ring":{"level":2,"tempted":2,"bearer":{"id":12,"name":"Frodo"}},
 *                        "dungeon":{"name":"Undercity","room":"Forge"}, "dungeonsCompleted":1,
 *                        "energy":4, "experience":2, "rad":3, "tickets":5}
 *   only the keys that apply right now are present ({} = nothing to show).
 *   state.dayNight = "day" | "night" (absent while the game is neither), state.monarch / state.initiative = names.
 *
 * Forge getters: Game.getMonarch(), Game.getHasInitiative(), Game.getDayTime() (null = neither, true = night),
 * Player.getSpeed() (0 = no speed yet, 4 = max), getNumRingTemptedYou(), getRingBearer(), hasBlessing(),
 * getCompletedDungeons(), the dungeon card in the command zone (Card.getCurrentRoom()), player counters.
 */
final class PlayerStatus {
    private PlayerStatus() {}

    /** The designations of one player that apply right now. Never throws (a missing value is left out). */
    static JsonObject of(Game game, Player p) {
        JsonObject s = new JsonObject();
        try {
            if (game.getMonarch() == p) s.addProperty("monarch", true);
            if (game.getHasInitiative() == p) s.addProperty("initiative", true);
            if (p.hasBlessing()) s.addProperty("blessing", true);
            if (p.hasEnduringStory()) s.addProperty("enduringStory", true);   // 0.3.3 (B15: nobody could see who has it)
            int speed = p.getSpeed();
            if (speed > 0) {
                s.addProperty("speed", speed);
                if (p.maxSpeed()) s.addProperty("maxSpeed", true);
            }
            int tempted = p.getNumRingTemptedYou();
            if (tempted > 0) {
                JsonObject ring = new JsonObject();
                ring.addProperty("level", Math.min(4, tempted));   // the Ring has four abilities; more temptations add none
                ring.addProperty("tempted", tempted);
                Card bearer = p.getRingBearer();
                if (bearer != null && bearer.isInPlay()) {
                    JsonObject b = new JsonObject();
                    b.addProperty("id", bearer.getId());
                    b.addProperty("name", bearer.getName());
                    ring.add("bearer", b);
                }
                s.add("ring", ring);
            }
            for (Card c : p.getCardsIn(ZoneType.Command)) {
                if (c.getType() != null && c.getType().isDungeon()) {
                    JsonObject d = new JsonObject();
                    d.addProperty("name", c.getName());
                    if (c.getCurrentRoom() != null) d.addProperty("room", c.getCurrentRoom());
                    s.add("dungeon", d);
                    break;
                }
            }
            int done = p.getCompletedDungeons().size();
            if (done > 0) s.addProperty("dungeonsCompleted", done);
            counter(s, "energy", p, CounterEnumType.ENERGY);
            counter(s, "experience", p, CounterEnumType.EXPERIENCE);
            counter(s, "rad", p, CounterEnumType.RAD);
            counter(s, "tickets", p, CounterEnumType.TICKET);
        } catch (RuntimeException e) {
            // a state Forge can't describe right now: send what we have
        }
        return s;
    }

    private static void counter(JsonObject s, String key, Player p, CounterEnumType type) {
        int n = p.getCounters(type);
        if (n > 0) s.addProperty(key, n);
    }

    /** Game-wide: "dayNight" ("day" / "night"; absent = neither yet), "monarch" and "initiative" (player names). */
    static void addGame(JsonObject v, Game game) {
        try {
            Boolean dt = game.getDayTime();   // Forge: null = neither, true = night, false = day
            if (dt != null) v.addProperty("dayNight", dt ? "night" : "day");
            if (game.getMonarch() != null) v.addProperty("monarch", game.getMonarch().getName());
            if (game.getHasInitiative() != null) v.addProperty("initiative", game.getHasInitiative().getName());
        } catch (RuntimeException e) {
            // leave them out
        }
    }
}
