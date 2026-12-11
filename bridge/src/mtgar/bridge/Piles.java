// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.card.CardView;
import forge.game.player.PlayerView;

/**
 * Round 10 bug fix: "choose a pile" (Fact or Fiction, Steam Augury, Truth or Tale...). Forge's human controller
 * (PlayerControllerHuman.chooseCardsPile) asks it as ONE list: a fake card "-- Pile 1 (2 cards) --", the cards of pile 1,
 * "-- Pile 2 (3 cards) --", the cards of pile 2, and only accepts one of the two headers. The table showed only the real
 * cards, so you could not tell which pile you picked (and picking a card asked again).
 *
 * Now the decision has exactly two options, one per pile, each with its cards:
 *   {"kind":"choose","prompt":"Choose a pile","min":1,"max":1,
 *    "options":[{"id":0,"label":"Pile 1 (2 cards): Island, Opt","pile":1,"cards":[{card}...]},
 *               {"id":1,"label":"Pile 2 (3 cards): ...","pile":2,"cards":[...]}],
 *    "piles":[{"pile":1,"option":0,"count":2,"cards":[...]},{"pile":2,"option":1,"count":3,"cards":[...]}]}
 * A pile Forge keeps face down for you has "hidden":n (cards not shown) and its cards list is empty. Old clients see two
 * readable options.
 */
final class Piles {
    private Piles() {}

    private static final Pattern HEADER = Pattern.compile("^--\\s*Pile\\s+(\\d)\\s*\\((\\d+)\\s+cards?\\)\\s*--$");

    private static int pileOf(Object o) {
        if (!(o instanceof CardView cv) || cv.getName() == null) return 0;
        if (cv.getId() != Integer.MIN_VALUE && cv.getId() != Integer.MIN_VALUE + 1) return 0;
        Matcher m = HEADER.matcher(cv.getName().trim());
        return m.matches() ? Integer.parseInt(m.group(1)) : 0;
    }

    /** True for Forge's "choose a pile" list (two pile header rows). */
    static boolean isPileChoice(List<?> choices) {
        int headers = 0;
        for (Object o : choices) if (pileOf(o) > 0) headers++;
        return headers == 2;
    }

    /** Ask which pile; returns the chosen pile's header (the answer Forge's list expects). */
    static Object ask(Decider decider, String prompt, List<?> choices, Game game, PlayerView me) {
        Object[] header = new Object[3];
        List<List<CardView>> cards = List.of(new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        int[] count = new int[3];
        int current = 0;
        for (Object o : choices) {
            int p = pileOf(o);
            if (p > 0 && p <= 2) {
                current = p;
                header[p] = o;
                Matcher m = HEADER.matcher(((CardView) o).getName().trim());
                if (m.matches()) count[p] = Integer.parseInt(m.group(2));
            } else if (current > 0 && o instanceof CardView cv) {
                cards.get(current).add(cv);
            }
        }
        Decider.Options options = new Decider.Options();
        JsonArray piles = new JsonArray();
        for (int p = 1; p <= 2; p++) {
            JsonArray list = new JsonArray();
            List<String> names = new ArrayList<>();
            for (CardView cv : cards.get(p)) {
                Card c = game.findById(cv.getId());
                JsonObject j = c != null ? ViewJson.card(c, me) : new JsonObject();
                if (c == null) { j.addProperty("id", cv.getId()); j.addProperty("name", cv.getName()); }
                list.add(j);
                names.add(j.has("name") ? j.get("name").getAsString() : "?");
            }
            int n = Math.max(count[p], list.size());
            int hidden = n - list.size();
            String what = names.isEmpty() ? (n == 0 ? "empty" : "face down") : String.join(", ", names);
            JsonObject extra = new JsonObject();
            extra.addProperty("pile", p);
            extra.add("cards", list);
            int id = options.add("Pile " + p + " (" + n + (n == 1 ? " card" : " cards") + "): " + what, extra);
            JsonObject pj = new JsonObject();
            pj.addProperty("pile", p);
            pj.addProperty("option", id);
            pj.addProperty("count", n);
            if (hidden > 0) pj.addProperty("hidden", hidden);
            pj.add("cards", list.deepCopy());
            piles.add(pj);
        }
        JsonObject extra = new JsonObject();
        extra.add("piles", piles);
        String p = prompt == null || prompt.isBlank() ? "Choose a pile" : prompt;
        int choice = decider.askOne("choose", p, options, extra);
        return header[choice == 1 ? 2 : 1];
    }
}
