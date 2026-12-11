// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import forge.deck.Deck;
import forge.deck.DeckFormat;
import forge.deck.io.DeckSerializer;
import forge.item.PaperCard;
import forge.model.FModel;

/**
 * Checks a .dck file against Forge's card database: does every card line resolve to a card
 * Forge knows (so Forge can play it), how many cards are there, and does Forge's own Commander
 * deck check (100 cards, singleton, color identity) accept it?
 *
 * Working directory = engine/forge/forge-gui.
 */
public class DeckCheck {

    /** Returns {"deck","cards","commanders","missing":[...],"commanderProblem"}. */
    public static JsonObject check(File file) throws Exception {
        LiveGame.initForge();
        JsonObject r = new JsonObject();
        r.addProperty("deck", file.getName());
        int cards = 0;
        JsonArray missing = new JsonArray();
        for (String line : Files.readAllLines(file.toPath())) {
            // card lines look like "1 The Wise Mothman|PIP|1" (count, name, optional set and art)
            if (!line.matches("^\\d+ .+")) continue;
            int count = Integer.parseInt(line.substring(0, line.indexOf(' ')));
            String[] parts = line.substring(line.indexOf(' ') + 1).trim().split("\\|");
            PaperCard card = FModel.getMagicDb().getCommonCards().getCard(parts[0]);   // name lookup, any printing
            if (card == null) missing.add(parts[0]);
            cards += count;
        }
        r.addProperty("cards", cards);
        r.add("missing", missing);
        Deck deck = DeckSerializer.fromFile(file);
        List<String> commanders = new ArrayList<>();
        if (deck != null) for (PaperCard c : deck.getCommanders()) commanders.add(c.getName());
        r.addProperty("commanders", String.join(", ", commanders));
        String problem = deck == null ? "deck did not load" : DeckFormat.Commander.getDeckConformanceProblem(deck);
        r.addProperty("commanderProblem", problem);   // null = Forge says it's a legal Commander deck
        return r;
    }

    /**
     * Command line: DeckCheck <deck.dck|precon name> ...   or   DeckCheck --all  (every precon Forge ships).
     * Prints one JSON line per deck, then totals. Exit code 1 if any deck has a problem.
     */
    public static void main(String[] args) throws Exception {
        List<String> decks = List.of(args).contains("--all") ? LiveGame.preconNames() : List.of(args);
        int ok = 0;
        List<String> failures = new ArrayList<>();
        for (String d : decks) {
            File f = new File(d).exists() ? new File(d) : LiveGame.precon(d);
            JsonObject r = check(f);
            boolean good = r.getAsJsonArray("missing").isEmpty() && r.get("commanderProblem").isJsonNull();
            if (good) ok++; else failures.add(r.toString());
            System.out.println((good ? "OK   " : "FAIL ") + r);
        }
        System.out.println("TOTAL " + decks.size() + " decks: " + ok + " OK, " + failures.size() + " with problems");
        for (String f : failures) System.out.println("  problem: " + f);
        System.exit(failures.isEmpty() ? 0 : 1);
    }
}
