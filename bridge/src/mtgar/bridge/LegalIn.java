// mtg-ar bridge. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import com.google.gson.JsonObject;

import forge.deck.CardPool;
import forge.deck.Deck;
import forge.deck.DeckFormat;
import forge.deck.DeckSection;
import forge.game.GameFormat;
import forge.item.PaperCard;
import forge.model.FModel;

/**
 * fb-0024: a Constructed deck checked for Standard, Pioneer, Modern, Pauper or Legacy, with Forge's own lists
 * (res/formats/Sanctioned). Only a check: the game itself is the same Constructed game, and nothing is refused.
 * POST /api/check asks for it with "legalIn":"modern" next to "format":"constructed"; without it nothing changes.
 */
final class LegalIn {
    private LegalIn() {}

    static final List<String> FORMATS = List.of("Standard", "Pioneer", "Modern", "Pauper", "Legacy");
    static final int MIN_MAIN = 60, MAX_SIDE = 15, MAX_COPIES = 4;

    /** One broken rule: kind = size | sideboard | copies | banned | legality, as in TesterServer.issues. */
    record Problem(String kind, String text, List<String> cards) {}

    /** The format's name ("Modern") a request asks for, or null: any cards. */
    static String asked(JsonObject req) {
        if (!req.has("legalIn") || !req.get("legalIn").isJsonPrimitive()) return null;
        String want = req.get("legalIn").getAsString().trim();
        for (String f : FORMATS) if (f.equalsIgnoreCase(want)) return f;
        return null;
    }

    /** Every rule of the format the deck breaks (main deck and sideboard), in plain words. Empty = legal. */
    static List<Problem> problems(String format, Deck deck) {
        List<Problem> out = new ArrayList<>();
        int main = deck.getMain().countAll();
        CardPool side = deck.has(DeckSection.Sideboard) ? deck.get(DeckSection.Sideboard) : new CardPool();
        if (main < MIN_MAIN) out.add(new Problem("size", "A " + format + " deck has at least " + MIN_MAIN + " cards, the sideboard not counted; this one has " + main + ".", List.of()));
        if (side.countAll() > MAX_SIDE) out.add(new Problem("sideboard", "A sideboard has at most " + MAX_SIDE + " cards; this one has " + side.countAll() + ".", List.of()));

        GameFormat f = FModel.getFormats().get(format);
        Map<String, Integer> copies = new LinkedHashMap<>(), limits = new LinkedHashMap<>();
        TreeSet<String> banned = new TreeSet<>(), outside = new TreeSet<>();
        for (CardPool pool : List.of(deck.getMain(), side)) {
            for (Map.Entry<PaperCard, Integer> e : pool) {
                PaperCard pc = e.getKey();
                String name = pc.getName();
                if (!DeckFormat.canHaveAnyNumberOf(pc)) {
                    copies.merge(name, e.getValue(), Integer::sum);
                    Integer own = DeckFormat.canHaveSpecificNumberInDeck(pc);   // Seven Dwarves 7, Nazgul 9
                    limits.put(name, own != null ? own : MAX_COPIES);
                }
                if (f == null || f.getFilterRules().test(pc)) continue;
                (f.getBannedCardNames().contains(name) ? banned : outside).add(name);
            }
        }
        List<String> many = new ArrayList<>(), said = new ArrayList<>();
        copies.forEach((name, n) -> {
            int max = limits.get(name);
            if (n <= max) return;
            many.add(name);
            said.add(name + " (" + n + ", at most " + max + ")");
        });
        if (!many.isEmpty()) out.add(new Problem("copies", "Too many copies, sideboard included: " + String.join("; ", said) + ".", many));
        if (!banned.isEmpty()) out.add(new Problem("banned", "Banned in " + format + ": " + String.join("; ", banned) + ".", new ArrayList<>(banned)));
        if (!outside.isEmpty()) out.add(new Problem("legality", "Not legal in " + format + (format.equals("Pauper") ? " (never printed as a common)" : "") + ": " + String.join("; ", outside) + ".", new ArrayList<>(outside)));
        return out;
    }
}
