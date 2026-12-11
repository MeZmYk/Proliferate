// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.Gson;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.zone.ZoneType;

/** Turns Forge's game objects into small JSON-friendly records. Shared by all bridge programs. */
public final class GameJson {
    private GameJson() {}

    public static final Gson GSON = new Gson();

    // ---- The JSON shapes. Gson turns these records into JSON automatically. ----

    public record CardJson(String name, Integer power, Integer toughness, boolean tapped) {}

    public record PlayerJson(String name, int life, int handSize, List<String> hand,
                             List<CardJson> battlefield, List<String> graveyard) {}

    /** The whole visible table right now. */
    public record StateJson(int turn, String phase, String activePlayer, List<PlayerJson> players) {}

    public static StateJson state(Game game) {
        Player active = game.getPhaseHandler().getPlayerTurn();
        return new StateJson(game.getPhaseHandler().getTurn(),
                String.valueOf(game.getPhaseHandler().getPhase()),
                active == null ? null : active.getName(),
                players(game));
    }

    public static List<PlayerJson> players(Game game) {
        List<PlayerJson> result = new ArrayList<>();
        // getRegisteredPlayers() = everyone who started, including players who already lost
        // (getPlayers() drops losers, so a final snapshot would miss them).
        for (Player p : game.getRegisteredPlayers()) {
            List<CardJson> battlefield = new ArrayList<>();
            for (Card c : p.getCardsIn(ZoneType.Battlefield)) {
                boolean creature = c.isCreature();
                battlefield.add(new CardJson(c.getName(),
                        creature ? c.getNetPower() : null,       // lands etc. have no power/toughness
                        creature ? c.getNetToughness() : null,
                        c.isTapped()));
            }
            List<String> hand = names(p, ZoneType.Hand);
            result.add(new PlayerJson(p.getName(), p.getLife(), hand.size(), hand,
                    battlefield, names(p, ZoneType.Graveyard)));
        }
        return result;
    }

    public static List<String> names(Player p, ZoneType zone) {
        List<String> result = new ArrayList<>();
        for (Card c : p.getCardsIn(zone)) {
            result.add(c.getName());
        }
        return result;
    }
}
