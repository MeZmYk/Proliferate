// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.player.PlayerView;
import forge.game.zone.ZoneType;

/**
 * 0.3.3 checklist rows: public facts about permanents and commanders that ViewJson did not send. Everything here is what
 * every player at a real table can see; a card a viewer may not know still goes through ViewJson.card's own checks.
 */
final class CardMarks {
    private CardMarks() {}

    /**
     * 0.3.3 (D9, D10, D11 / D41, D12, D14, D29): what a permanent has become, which was in no field: "classLevel" (a Class
     * on the battlefield, 1 to 3), and, only when so, "solved", "saddled", "exerted" (it won't untap in its controller's next
     * untap step), "suspected", "renowned", "monstrous". A Siege's protector is "chosen":{"player"}.
     */
    static void addTo(JsonObject j, Card c) {
        if (!c.isInPlay()) return;
        try {
            if (c.isSaddled()) j.addProperty("saddled", true);
            if (c.isExertedBy(c.getController())) j.addProperty("exerted", true);
            if (c.isSuspected()) j.addProperty("suspected", true);
            if (c.isRenowned()) j.addProperty("renowned", true);
            if (c.isMonstrous()) j.addProperty("monstrous", true);
            if (c.isFaceDown()) return;   // the rest would say what the card is
            if (c.isClassCard()) j.addProperty("classLevel", c.getClassLevel());
            if (c.isSolved()) j.addProperty("solved", true);
            if (c.isBattle() && c.getProtectingPlayer() != null) {
                JsonObject ch = j.has("chosen") ? j.getAsJsonObject("chosen") : new JsonObject();
                ch.addProperty("player", c.getProtectingPlayer().getName());
                j.add("chosen", ch);
            }
        } catch (RuntimeException e) {
            // only extra information: never let it break the state
        }
    }

    /**
     * 0.3.3 (D13, D88: Teferi's Protection, Slip Out the Back: the permanents vanished from the table): "phasedOut", the
     * player's permanents that are phased out, as cards like the battlefield's. Left out when there are none. They are never
     * in "battlefield": the game treats them as if they didn't exist.
     */
    static void addPhasedOut(JsonObject pj, Player p, PlayerView viewer) {
        JsonArray out = new JsonArray();
        for (Card c : p.getCardsIn(ZoneType.Battlefield, false)) if (c.isPhasedOut()) out.add(ViewJson.card(c, viewer));
        if (!out.isEmpty()) pj.add("phasedOut", out);
    }
}
