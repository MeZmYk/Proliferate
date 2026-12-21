// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import forge.deck.CardPool;
import forge.deck.Deck;
import forge.deck.DeckSection;
import forge.game.Game;
import forge.game.GameFormat;
import forge.game.GameLogEntryType;
import forge.item.PaperCard;
import forge.model.FModel;

/**
 * 2026-12-17 "Allow banned cards" house rule ("Rule 0"): per game, players may agree to play cards on the format's
 * banned list. Only the banned list is relaxed; the format's card pool (e.g. Standard Brawl's sets), colour identity,
 * deck size, singleton and the commander rules stay enforced. It covers the player's own deck(s) only (seat 1, and in a
 * game with friends each friend's deck); AI opponents keep their own decks as before.
 *
 *  - banned(format, deck): the deck's cards on the format's banned list (Commander, Oathbreaker, Brawl; Standard Brawl =
 *    Standard's and Brawl's lists). Constructed has none.
 *  - Deck checks: Forge's DeckFormat checks never test the banned list; Formats.legality adds it (problem() for Commander,
 *    poolProblem for Oathbreaker / Brawl) unless the house rule is on, and then checks the card pool only (noBan).
 *  - The server enforces it (AppServer.start / rematch, OnlineHost, TesterServer /api/run): a deck of yours with banned
 *    cards is refused unless the request carries "houseRules":true, and that flag is kept with the game: the game log
 *    says so at the start, every seat's state has "houseRules":true (the table shows a chip), the result and the
 *    record carry "houseRules":true (RecordsStore keeps such games out of the win-loss tallies).
 *  - The optimizer never suggests banned cards (OptimizerPool filters them, house rules or not).
 */
final class HouseRules {
    private HouseRules() {}

    /** The game log line at the start of a house-rules game (also the table chip's tooltip). */
    static final String LOG_LINE = "House rules: banned cards are allowed in this game (by agreement).";

    /** Format name -> the same card pool without the banned list (built once). */
    private static final Map<String, Predicate<PaperCard>> NO_BAN = new ConcurrentHashMap<>();
    /** Games started with the house rule (weak: a finished game is forgotten with it). */
    private static final Map<Game, Boolean> GAMES = Collections.synchronizedMap(new WeakHashMap<>());

    // ------------------------------------------------------------------ the banned list in the deck checks

    /**
     * "contains cards on the Commander banned list:\nX\nY", or null. Forge's DeckFormat checks (Commander, Oathbreaker,
     * Brawl) test size, singleton, commanders and colour identity but not the banned list; Formats.poolProblem adds it for
     * Oathbreaker and Brawl, and this does for Commander (unless the house rule is on).
     */
    static String problem(String format, Deck deck) {
        List<String> b = banned(format, deck);
        return b.isEmpty() ? null : "contains cards on the " + formatsOf(format).get(formatsOf(format).size() - 1) + " banned list:\n" + String.join("\n", b);
    }

    /** The format's card pool without its banned list (Forge's own filter for the same format, bans left out). */
    static Predicate<PaperCard> noBan(String formatName) {
        return NO_BAN.computeIfAbsent(formatName, n -> {
            GameFormat f = format(n);
            if (f == null) return pc -> true;
            GameFormat open = new GameFormat(f.getName() + " (house rules)", f.getEffectiveDate(), f.getAllowedSetCodes(), List.of(),
                    f.getRestrictedCards(), f.isRestrictedLegendary(), f.getAdditionalCards(), f.getAllowedRarities(), 0,
                    f.getFormatType(), f.getFormatSubType());
            return open.getFilterRules();
        });
    }

    private static GameFormat format(String name) {
        try {
            return name.equals("Standard") ? FModel.getFormats().getStandard() : FModel.getFormats().get(name);
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ which cards are banned

    /** Forge's format names whose banned lists apply to a deck of this Play-setup format ("commander", "brawl", ...). */
    static List<String> formatsOf(String format) {
        return switch (format == null ? "commander" : format.toLowerCase()) {
            case "commander" -> List.of("Commander");
            case "oathbreaker" -> List.of("Oathbreaker");
            case "brawl100" -> List.of("Brawl");
            case "brawl" -> List.of("Standard", "Brawl");
            default -> List.of();   // constructed: no banned list
        };
    }

    /** Banned names of these formats (a set, for lookups). */
    static Set<String> bannedNames(String format) {
        Set<String> out = new LinkedHashSet<>();
        for (String n : formatsOf(format)) {
            GameFormat f = format(n);
            if (f != null) out.addAll(f.getBannedCardNames());
        }
        return out;
    }

    /** The deck's cards on the format's banned list (every section, commanders first), each name once. Empty = none. */
    static List<String> banned(String format, Deck deck) {
        List<String> out = new ArrayList<>();
        if (deck == null) return out;
        Set<String> names = bannedNames(format);
        if (names.isEmpty()) return out;
        List<CardPool> pools = new ArrayList<>();
        if (deck.has(DeckSection.Commander)) pools.add(deck.get(DeckSection.Commander));
        pools.add(deck.getMain());
        if (deck.has(DeckSection.Sideboard)) pools.add(deck.get(DeckSection.Sideboard));
        for (CardPool pool : pools) {
            for (Map.Entry<PaperCard, Integer> e : pool) {
                String n = e.getKey().getName();
                if (names.contains(n) && !out.contains(n)) out.add(n);
            }
        }
        return out;
    }

    /**
     * R35 review: an AI rival's precon printed before a ban (Mystic Intellect's Dockside Extortionist, Political Puppets'
     * Trade Secrets) must not play the banned card in a normal game. A copy of the deck with every banned main-deck
     * card swapped for the basic land the deck already plays most (Wastes for a colourless deck); the cached deck is
     * never changed (Forge's Deck copy duplicates its card pools). Returns the same deck when nothing is banned.
     */
    static Deck legalForRival(String format, Deck deck) {
        List<String> bad = banned(format, deck);
        if (bad.isEmpty()) return deck;
        Deck copy = new Deck(deck, deck.getName());
        CardPool main = copy.getMain();
        String basic = null;
        int most = 0;
        for (Map.Entry<PaperCard, Integer> e : main) {
            if (!OptimizerPlan.BASICS.contains(e.getKey().getName())) continue;
            if (e.getValue() > most) { most = e.getValue(); basic = e.getKey().getName(); }
        }
        if (basic == null) basic = "Wastes";
        for (String n : bad) {
            PaperCard hit = null;
            int count = 0;
            for (Map.Entry<PaperCard, Integer> e : main) if (e.getKey().getName().equals(n)) { hit = e.getKey(); count = e.getValue(); break; }
            if (hit == null) continue;   // a banned commander stays: the caller's check reports it
            main.removeAll(hit);
            main.add(basic, count);
        }
        return copy;
    }

    /** "Contains 2 banned cards (allowed by house rules): X, Y". */
    static String warning(List<String> banned) {
        return "Contains " + count(banned) + " (allowed by house rules): " + String.join(", ", banned);
    }

    /** Why a deck is refused without the house rule (whose: "Your deck", "Ann's deck"). */
    static String refusal(String whose, List<String> banned) {
        return (whose == null || whose.isBlank() ? "This deck" : whose) + " contains " + count(banned) + ": "
                + String.join(", ", banned) + ". Turn on House rules > Allow banned cards to play them by agreement.";
    }

    /** Why an AI rival's own list is refused: house rules cover the players' own decks only. */
    static String rivalRefusal(String seatName, List<String> banned) {
        return seatName + "'s deck contains " + count(banned) + ": " + String.join(", ", banned)
                + ". House rules cover your own deck only; AI rivals play legal decks.";
    }

    /** A deck spec the player wrote or picked themself ({"file"} / {"text"}), not a precon or a random one. */
    static boolean ownList(com.google.gson.JsonElement spec) {
        if (spec == null || spec.isJsonNull()) return false;
        if (spec.isJsonPrimitive()) {
            String s = spec.getAsString().trim().toLowerCase();
            return !DeckTester.isRandom(s) && !s.startsWith("precon:");
        }
        return spec.isJsonObject() && (spec.getAsJsonObject().has("file") || spec.getAsJsonObject().has("text"));
    }

    private static String count(List<String> banned) {
        return banned.size() + " banned card" + (banned.size() == 1 ? "" : "s");
    }

    /** {"banned":[...],"bannedWarning":"..."} on an answer (only when there are banned cards). */
    static void describe(JsonObject out, String format, Deck deck, boolean houseRules) {
        List<String> b = banned(format, deck);
        JsonArray a = new JsonArray();
        b.forEach(a::add);
        out.add("banned", a);
        if (!b.isEmpty()) out.addProperty("bannedWarning", houseRules ? warning(b) : "Contains " + count(b) + ": " + String.join(", ", b));
    }

    // ------------------------------------------------------------------ games with the house rule

    /** LiveGame: this game was started with the house rule; its log says so first. */
    static void attach(Game game) {
        if (game == null) return;
        GAMES.put(game, Boolean.TRUE);
        try {
            game.getGameLog().add(GameLogEntryType.INFORMATION, LOG_LINE);
        } catch (RuntimeException e) {
            // only a log line
        }
    }

    static boolean isOn(Game game) {
        return game != null && GAMES.containsKey(game);
    }

    /** Decider: "houseRules":true in every seat's state of such a game (the table's chip). */
    static void decorate(Game game, JsonObject state) {
        if (state != null && isOn(game)) state.addProperty("houseRules", true);
    }

    static void forget(Game game) {
        if (game != null) GAMES.remove(game);
    }

    /** A request's "houseRules" flag (true / "on"; anything else = off). */
    static boolean flag(JsonObject req) {
        try {
            return req != null && req.has("houseRules") && !req.get("houseRules").isJsonNull() && req.get("houseRules").getAsBoolean();
        } catch (RuntimeException e) {
            return false;
        }
    }
}
