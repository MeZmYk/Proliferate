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
 *   reportCounting       0.3.3: everyone left losing at once is a draw for them (rule 104.4a); win and loss rounds are the
 *                        deck's own turns; two opponents on one deck count a game once; a stopped run is saved as partial
 *   stolenCardsNotYours  0.3.3: "Your cards" leaves out opponents' cards you cast (Etali), and own turns add up to the game's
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

    static void reportCounting() throws Exception {
        DeckTester.Config cfg = new DeckTester.Config();
        cfg.games = 10;
        cfg.seats.addAll(List.of("a.txt", "b.txt", "c.txt", "b2.txt"));
        cfg.results = Files.createTempDirectory("report-counting").toString();
        List<String> d = List.of("A", "B", "C", "B");   // two opponents play deck B
        String dead = "noncombat damage or life loss";
        List<DeckTester.GameRecord> recs = new ArrayList<>();
        // D dies on turn 20, then A, B and C die together on turn 40: a draw for those three
        recs.add(game(1, d, -1, 40, false, false, new String[] { dead, dead, dead, "combat damage" }, new Integer[] { 40, 40, 40, 20 }, null));
        // the round cap: A is out, the others are still in: A lost, they drew
        recs.add(game(2, d, -1, 100, true, false, new String[] { "poison", "timeout/draw", "timeout/draw", "timeout/draw" }, new Integer[] { 30, null, null, null }, null));
        // A wins on its own 12th turn; the game's turn 36 / 4 players would read round 9
        recs.add(new DeckTester.GameRecord(3, 3, d, 0, 36, false, Arrays.asList(null, "combat damage", "combat damage", "combat damage"), Arrays.asList(null, 12, 20, 36),
                List.of(), null, new JsonObject(), "", 1.0, false, false, List.of(12, 3, 6, 11)));
        // the second B wins
        recs.add(game(4, d, 3, 40, false, false, new String[] { "combat damage", "combat damage", "combat damage", null }, new Integer[] { 40, 20, 30, null }, null));
        JsonObject s = Report.write(cfg, recs, 1000, true);
        JsonObject a = s.getAsJsonArray("seats").get(0).getAsJsonObject(), last = s.getAsJsonArray("seats").get(3).getAsJsonObject();
        LiveTests.check(a.get("draws").getAsInt() == 1 && a.get("losses").getAsInt() == 2 && a.get("wins").getAsInt() == 1, "A: 1 won, 2 lost, 1 draw (dying together): " + a);
        LiveTests.check(last.get("draws").getAsInt() == 1 && last.get("losses").getAsInt() == 2, "seat 4 died earlier in game 1 (a loss) and drew at the cap: " + last);
        LiveTests.check(a.get("avgWinTurn").getAsDouble() == 12, "the winning round is the deck's own turn: " + a.get("avgWinTurn"));
        LiveTests.check(s.getAsJsonArray("seats").get(1).getAsJsonObject().get("avgLossTurn").getAsDouble() == 4, "so is the losing round (own 3rd turn; turn 20 / 4 = 5 when not known): " + s.getAsJsonArray("seats").get(1));
        int games = 0;
        for (var e : s.getAsJsonArray("headToHead")) {
            JsonObject o = e.getAsJsonObject();
            if (!o.get("opponent").getAsString().equals("B")) continue;
            games = o.get("games").getAsInt();
            LiveTests.check(o.get("yourWins").getAsInt() == 1 && o.get("theirWins").getAsInt() == 1 && o.get("otherOrDraw").getAsInt() == 2, "vs B: you 1, they 1, else 2: " + o);
        }
        LiveTests.check(games == 4, "4 games against deck B, though it sat in two seats: " + games);
        var dir = java.nio.file.Path.of(s.get("resultsDir").getAsString());
        JsonObject saved = com.google.gson.JsonParser.parseString(Files.readString(dir.resolve("summary.json"))).getAsJsonObject();
        LiveTests.check(saved.get("partial").getAsBoolean() && saved.get("gamesPlanned").getAsInt() == 10 && Files.readString(dir.resolve("report.md")).contains("4 of 10 planned games"),
                "a stopped run is saved as partial");
        LiveTests.check(!Report.write(cfg, recs, 1000).has("partial"), "a complete one is not");
        LiveTests.check(!s.get("resultsDir").equals(Report.write(cfg, recs, 1000).get("resultsDir")), "two reports in the same second get two folders");
    }

    static void stolenCardsNotYours() throws Exception {
        var mine = DeckImport.parse("Etali", "Commander\n1 Etali, Primal Storm\n\nDeck\n1 Sol Ring\n98 Mountain\n", true, List.of()).deck();
        var theirs = DeckImport.parse("Books", "Commander\n1 Kozilek, Butcher of Truth\n\nDeck\n70 Divination\n29 Island\n", true, List.of()).deck();
        JsonObject r = null;
        for (long seed = 1; seed <= 4; seed++) {   // until Etali attacked and cast something of theirs
            r = LiveGame.play(null, List.of(LiveGame.Seat.ai("You", mine), LiveGame.Seat.ai("Opponent 1", theirs)), seed, null, forge.game.GameType.Commander, 36, 300,
                    new Shortcuts.Options(false, false, 1, false));
            if (r.getAsJsonObject("cast").has("You") && r.getAsJsonObject("cast").get("You").toString().contains("Divination")) break;
        }
        String cast = r.getAsJsonObject("cast").get("You").toString(), own = r.getAsJsonObject("stats").getAsJsonObject("You").get("castOwn").toString();
        System.out.println("  you cast " + cast + "; your own: " + own);
        LiveTests.check(cast.contains("Divination"), "you cast an opponent's card in this game");
        LiveTests.check(own.contains("Etali") && !own.contains("Divination"), "only your own cards count as yours");
        int turns = 0;
        for (var e : r.getAsJsonObject("playerStats").entrySet()) turns += e.getValue().getAsJsonObject().get("turns").getAsInt();
        LiveTests.check(turns == r.get("turns").getAsInt(), "every turn of the game is one player's own turn: " + turns + " of " + r.get("turns"));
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
