// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import com.google.gson.JsonObject;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.zone.ZoneType;

/**
 * Tyler's "first land sets the look" rule (visual only, no game rules): for each player and mana color we
 * remember the FIRST land of that color that reached their battlefield this game (played, or put there by
 * an effect / a test setup). It stays the same for the whole game, even if that land later leaves.
 * The client uses set + collectorNumber + art to pick that color's table-edge effect style.
 */
final class TableLook {
    private TableLook() {}

    // game -> player name -> color -> the first land's info. Weak: forgotten when the game is garbage.
    private static final Map<Game, Map<String, JsonObject>> seen = new WeakHashMap<>();

    /** {"G":{"id":..,"name":"Forest","set":"PIP","collectorNumber":"..","art":1,"turn":1}, ...} */
    static synchronized JsonObject firstLands(Game game, Player p) {
        JsonObject mine = seen.computeIfAbsent(game, g -> new HashMap<>()).computeIfAbsent(p.getName(), n -> new JsonObject());
        List<Card> lands = new ArrayList<>();
        for (Card c : p.getCardsIn(ZoneType.Battlefield)) if (c.isLand()) lands.add(c);
        lands.sort(Comparator.comparingLong(Card::getGameTimestamp));   // earliest arrival first
        for (Card land : lands) {
            for (String color : ViewJson.produces(land)) {
                if (mine.has(color)) continue;
                JsonObject info = new JsonObject();
                info.addProperty("id", land.getId());
                info.addProperty("name", land.getName());
                if (land.getPaperCard() != null) {
                    info.addProperty("set", land.getPaperCard().getEdition());
                    info.addProperty("collectorNumber", land.getPaperCard().getCollectorNumber());
                    info.addProperty("art", land.getPaperCard().getArtIndex());
                }
                info.addProperty("turn", game.getPhaseHandler().getTurn());
                mine.add(color, info);
            }
        }
        return mine.deepCopy();
    }
}
