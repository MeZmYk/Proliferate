// 0.3.3 (H-11). Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
package mtgar.bridge;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import forge.card.CardStateName;
import forge.game.Game;
import forge.game.ability.AbilityUtils;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardView;
import forge.game.player.Player;
import forge.game.player.PlayerView;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.WrappedAbility;

/**
 * 0.3.3 (H-11: Luminous Broodmoth's two triggers, two Fiend Hunters, persist on two creatures read the same, so the table
 * ordered them as "identical" and the player never chose what comes back first): the cards each trigger of an order question
 * puts onto the battlefield, and under whom, for the "about" field of its option. Nothing for a token (it doesn't come back) or
 * a card the player may not know.
 */
final class OrderAbout {
    private OrderAbout() {}

    /** A card on its way to the battlefield, and the player it arrives under (null = can't be told yet). */
    private record Back(Card card, Player under) {}

    /** What this trigger is already set to put onto the battlefield (nothing chosen later: a target, a search). */
    private static List<Back> returned(Game game, SpellAbility trigger) {
        Map<Integer, Back> out = new LinkedHashMap<>();
        SpellAbility x = trigger instanceof WrappedAbility w ? w.getWrappedAbility() : trigger;
        boolean remembersLater = false;   // an earlier part remembers something: "Remembered" is not known yet
        for (int depth = 0; x != null && depth < 20; x = x.getSubAbility(), depth++) {
            try {
                for (Card c : cards(x, remembersLater)) {
                    // as it is now: what a trigger remembers can be a copy from before the card moved or was turned face down
                    Card now = game.findById(c.getId());
                    if (now == null || now.isToken() || c.isToken() || now.getZone() == null || !from(x.getParamOrDefault("Origin", ""), now.getZone().getZoneType().name())) continue;
                    if (x.getApi() == ApiType.ChangeZone && !c.equalsWithGameTimestamp(now)) continue;   // it has moved since: Forge leaves it there
                    out.putIfAbsent(now.getId(), new Back(now, under(x, now)));
                }
            } catch (RuntimeException e) {
                // only a hint: what was read so far counts
            }
            for (String k : x.getMapParams().keySet()) remembersLater |= k.startsWith("Remember");
        }
        return new ArrayList<>(out.values());
    }

    /** Is this zone one the script takes the card from? "All" (Edea, Possessed Sorceress) is every zone. */
    private static boolean from(String origin, String zone) {
        return origin.equals("All") || origin.equals("Any") || origin.contains(zone);
    }

    private static Iterable<Card> cards(SpellAbility x, boolean remembersLater) {
        if (x.getApi() == null || x.usesTargeting() || !"Battlefield".equals(x.getParam("Destination"))) return List.of();
        Card host = x.getHostCard();
        String from = x.getParamOrDefault("Origin", "");
        if (x.getApi() == ApiType.ChangeZoneAll) {
            String type = x.getParamOrDefault("ChangeType", "");
            CardCollection all = new CardCollection();
            if (type.contains("IsRemembered") && !remembersLater) for (Object o : host.getRemembered()) if (o instanceof Card c) all.add(c);
            if (type.contains("ExiledWithSource")) all.addAll(host.getExiledCards());
            return all.isEmpty() ? all : AbilityUtils.filterListByType(all, type, x);
        }
        if (x.getApi() != ApiType.ChangeZone) return List.of();
        String def = x.getParam("Defined");
        if (def == null) {
            if (x.hasParam("ChangeType") || x.hasParam("ChooseFromDefined") || from.contains("Library") || from.contains("Hand")) return List.of();
            def = "Self";
        }
        if (remembersLater && def.startsWith("Remembered")) return List.of();
        return AbilityUtils.getDefinedCards(host, def, x);
    }

    /** As Forge does it when the trigger resolves (ChangeZoneEffect, ChangeZoneAllEffect). */
    private static Player under(SpellAbility x, Card c) {
        String g = x.getParam("GainControl");
        if (g == null) return c.getController();
        if (g.equals("True") || x.getApi() == ApiType.ChangeZoneAll) return x.getActivatingPlayer() != null ? x.getActivatingPlayer() : x.getHostCard().getController();
        List<Player> l = new ArrayList<>();
        for (Player p : AbilityUtils.getDefinedPlayers(x.getHostCard(), g, x)) l.add(p);
        return l.isEmpty() ? null : l.get(0);
    }

    /**
     * fb-0097 (Felidar Guardian twice: the order window didn't show the targets): will this trigger ask me for a target when it goes
     * on the stack, right after the order is chosen? (Forge puts the last one of the order on the stack first, so it asks first.)
     */
    static boolean asksTarget(SpellAbility trigger, Player me) {
        try {
            if (!me.equals(trigger.getActivatingPlayer())) return false;
            return targets(trigger instanceof WrappedAbility w ? w.getWrappedAbility() : trigger);
        } catch (RuntimeException e) {
            return false;   // only a hint
        }
    }

    private static boolean targets(SpellAbility x) {
        for (int depth = 0; x != null && depth < 20; x = x.getSubAbility(), depth++) {
            if (x.usesTargeting() && !x.hasParam("TargetingPlayer") && x.getTargetRestrictions().hasCandidates(x)) return true;
            if (x.getApi() == ApiType.Charm) for (SpellAbility mode : x.getAdditionalAbilityList("Choices")) if (targets(mode)) return true;
        }
        return false;
    }

    /** [{id, name, under}, ...] of the cards this trigger puts onto the battlefield that the viewer may know; empty when there is none. */
    static JsonArray of(Game game, SpellAbility trigger, PlayerView viewer) {
        JsonArray out = new JsonArray();
        for (Back b : returned(game, trigger)) {
            Card c = b.card();
            CardView v = CardView.get(c);
            if (!v.canBeShownTo(viewer) || !v.canFaceDownBeShownTo(viewer)) continue;
            String name = c.isFaceDown() ? c.getState(CardStateName.Original).getName() : c.getName();
            if (name == null || name.isBlank()) continue;
            JsonObject o = new JsonObject();
            o.addProperty("id", c.getId());
            o.addProperty("name", name);
            if (b.under() != null) o.addProperty("under", b.under().getName());   // = players[].name of the state
            out.add(o);
        }
        return out;
    }

    /**
     * What makes two triggers that read the same different: the names of the cards that come back and under whom, never the ids
     * (the page compares the same way: aboutCards in util.js). "" = nothing said, which is not compared with anything.
     */
    static String key(JsonElement about) {
        if (about == null || !about.isJsonArray() || about.getAsJsonArray().isEmpty()) return "";
        List<String> l = new ArrayList<>();
        for (JsonElement e : about.getAsJsonArray()) {
            JsonObject c = e.getAsJsonObject();
            l.add((c.has("name") ? c.get("name").getAsString() : "") + (c.has("under") ? " under " + c.get("under").getAsString() : ""));
        }
        java.util.Collections.sort(l);
        return l.toString();
    }

    /** Forge doesn't ask for the order of triggers whose text is the same; true when different cards come back all the same. */
    static boolean onlyCardsDiffer(Game game, List<SpellAbility> triggers, PlayerView viewer) {
        if (triggers.size() < 2) return false;
        String text = triggers.get(0).toString();
        for (SpellAbility sa : triggers) if (!sa.isTrigger() || !text.equals(sa.toString())) return false;
        Set<String> keys = new HashSet<>();
        for (SpellAbility sa : triggers) keys.add(key(of(game, sa, viewer)));
        keys.remove("");
        return keys.size() > 1;
    }
}
