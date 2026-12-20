// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import com.google.gson.JsonObject;

/**
 * 2026-12-19: a 200-game Test vs AI of a precon against 3 random precons showed Won 101 + Lost 105 + Draw 1 = 207 tiles
 * (the headline 98 of 200 was right): random opponents drew the tested precon 7 times and the tiles read the per-deck
 * row, which counts every seat that played the deck. Registered in LiveTests.
 *   labTilesSumToGames   the summary's "you" (what the Deck Lab tiles read) counts your seat only: won + lost + draw =
 *                        games, won = yourWins, even when an opponent seat played the same deck (synthetic games, no Forge)
 *   randomSkipsYourDeck  a random opponent never picks the precon under test (it is in the pool, so this is not empty-true)
 */
final class MirrorSeatTests {
    private MirrorSeatTests() {}

    /** One game record with only what Report counts. lost = round each seat lost (null = still in / winner). */
    private static DeckTester.GameRecord game(int n, List<String> decks, int winner, int turns, boolean timeout, boolean early,
                                              String[] how, Integer[] lost, String error) {
        return new DeckTester.GameRecord(n, n, decks, winner, turns, timeout, Arrays.asList(how), Arrays.asList(lost),
                List.of(), error, new JsonObject(), "", 1.0, false, early);
    }

    /** What labtest.js shows in the Won / Lost / Draw tiles: summary.you, else (older summaries) the deck's row. */
    static JsonObject tilesOf(JsonObject s) {
        if (s.has("you")) return s.getAsJsonObject("you");
        for (var e : s.getAsJsonArray("decks")) {
            if (e.getAsJsonObject().get("deck").getAsString().equals(s.get("yourDeck").getAsString())) return e.getAsJsonObject();
        }
        throw new AssertionError("no row for " + s.get("yourDeck"));
    }

    static void labTilesSumToGames() throws Exception {
        DeckTester.Config cfg = new DeckTester.Config();
        cfg.seats.addAll(List.of("precon:Mine", "random", "random", "random"));
        cfg.results = Files.createTempDirectory("mirror-seat").toString();
        List<String> mirror = List.of("Mine", "Other", "Mine", "Third");   // seat 3 drew your deck
        List<DeckTester.GameRecord> recs = new ArrayList<>();
        // you win
        recs.add(game(1, mirror, 0, 40, false, false, new String[] { null, "combat damage", "combat damage", "combat damage" },
                new Integer[] { null, 30, 35, 38 }, null));
        // the mirror seat wins: a loss for you, a win for the deck's row
        recs.add(game(2, mirror, 2, 36, false, false, new String[] { "combat damage", "combat damage", null, "poison" },
                new Integer[] { 20, 25, null, 33 }, null));
        // nobody won at the round cap: a draw for you (and for the mirror seat)
        recs.add(game(3, mirror, -1, 100, true, false, new String[] { "timeout/draw", "timeout/draw", "timeout/draw", "timeout/draw" },
                new Integer[] { null, null, null, null }, null));
        // another deck wins, early end
        recs.add(game(4, mirror, 1, 30, false, true, new String[] { "behind at early end", null, "behind at early end", "behind at early end" },
                new Integer[] { null, null, null, null }, null));
        // a failed game is left out of every number
        recs.add(game(5, mirror, -1, 0, false, false, new String[] { "error", "error", "error", "error" },
                new Integer[] { null, null, null, null }, "java.lang.IllegalStateException: test"));

        JsonObject s = Report.write(cfg, recs, 1000);
        JsonObject t = tilesOf(s);
        int games = s.get("games").getAsInt(), w = t.get("wins").getAsInt(), l = t.get("losses").getAsInt(), d = t.get("draws").getAsInt();
        System.out.println("  games " + games + ", tiles won " + w + " + lost " + l + " + draw " + d + " = " + (w + l + d) + "; yourWins " + s.get("yourWins"));
        LiveTests.check(games == 4, "4 games counted (the failed one left out): " + games);
        LiveTests.check(w + l + d == games, "Won + Lost + Draw tiles = the games played: " + w + " + " + l + " + " + d + " vs " + games);
        LiveTests.check(w == s.get("yourWins").getAsInt() && w == 1, "Won tile = the headline's wins: " + w + " vs " + s.get("yourWins"));
        LiveTests.check(l == 2 && d == 1, "lost 2 (incl. the mirror seat's win), drew 1: " + t);
        LiveTests.check(t.get("likelyWins").getAsInt() == 0, "no likely wins of yours (game 4 was someone else's): " + t);
        LiveTests.check(t.getAsJsonObject("lossesBy").get("combat damage").getAsInt() == 1
                && !t.getAsJsonObject("lossesBy").has("poison"), "How you lost: your seat's reasons only: " + t.get("lossesBy"));
        // the per-deck table still counts every seat of the deck (decks.csv / report.md)
        for (var e : s.getAsJsonArray("decks")) {
            JsonObject o = e.getAsJsonObject();
            if (o.get("deck").getAsString().equals("Mine")) LiveTests.check(o.get("games").getAsInt() == 8, "the deck's row counts both seats: " + o);
        }
    }

    static void randomSkipsYourDeck() throws Exception {
        String want = "Veloci-Ramp-Tor [LCC] [2023]";   // the run that showed the bug
        List<String> all = DeckTester.preconsWith("");
        String mine = all.stream().filter(want::equalsIgnoreCase).findFirst().orElse(all.get(0));
        String colors = DeckTester.preconColors().get(mine);
        DeckTester.Config cfg = new DeckTester.Config();
        DeckTester t = new DeckTester(cfg, new DeckTester.Progress());
        for (String spec : new String[] { "random", "random:" + colors }) {
            int pool = DeckTester.preconsWith(spec.contains(":") ? colors : "").size();
            LiveTests.check(DeckTester.preconsWith(spec.contains(":") ? colors : "").contains(mine), spec + ": " + mine + " is in the pool");
            LiveTests.check(!DeckTester.randomPool(spec.contains(":") ? colors : "", mine).contains(mine), spec + ": not in the opponents' pool");
            LiveTests.check(DeckTester.randomPool(spec.contains(":") ? colors : "", mine).size() == pool - 1, spec + ": only your deck is left out");
            // the picker itself, over many games' seeds (playOne's Random); the colour pool is small, so the old picker hit it
            int hitsBefore = 0;
            for (long seed = 1; seed <= 400; seed++) {
                Random r = new Random(seed * 31 + 7);
                String picked = t.resolve(spec, r, mine).getName();
                LiveTests.check(!picked.equalsIgnoreCase(mine), spec + " seed " + seed + ": a random opponent picked your deck " + picked);
                if (t.resolve(spec, new Random(seed * 31 + 7)).getName().equalsIgnoreCase(mine)) hitsBefore++;   // no "not this"
            }
            System.out.println("  " + spec + ": pool " + pool + ", 400 seeds: 0 picks of " + mine + " (without the exclusion: " + hitsBefore + ")");
        }
        // a colour pool that is only your deck still gives an opponent (the mirror), not an error
        String solo = null;
        for (String c : new String[] { "WUBRG", "WUBR", "UBRG", "WBRG", "WURG", "WUBG" }) {
            List<String> p = DeckTester.preconsWith(c);
            if (p.size() == 1) { solo = c; mine = p.get(0); break; }
        }
        if (solo != null) {
            LiveTests.check(DeckTester.randomPool(solo, mine).equals(Collections.singletonList(mine)), "the only " + solo + " precon stays pickable");
        }
    }
}
