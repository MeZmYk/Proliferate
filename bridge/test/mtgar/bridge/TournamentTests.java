// mtg-ar bridge tests. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * 0.3.2 tournament mode (owner: "available, but not forced"). Registered in LiveTests.
 *   tournamentSchedule     pod sizes (4s, then 3s; 5 refused), every deck once per round, round 2 seats by points,
 *                          the planned game count (no Forge)
 *   tournamentRanking      points, then wins, then the earlier average winning round (no Forge)
 *   tournamentEstimate     the time estimate reads this PC's Test vs AI runs (88 s per game-thread by default) and the
 *                          event's shape (pods share the threads) (no Forge)
 *   tournamentRefusals     5 decks, 3 decks, and one of your decks without a commander are refused up front
 *   tournamentLiveSmall    a real event: 6 decks (pods of 3), 2 rounds, 1 game per pod, a final table, paused and
 *                          resumed on the way: 7 games, every game counted once, a champion, saved and in Past runs
 *   tournamentCancel       a cancelled event stops soon, keeps the games already played, and is saved as cancelled
 *   tournamentCancelKeepsGames  0.3.3: 3 games per pod, cancelled after 2 games: those games are in the standings
 *   tournamentWindowClosed      0.3.3: the window closes during an event: it stops within the limit, finished games saved
 *   tournamentCrashKeepsPods    0.3.3: with no goodbye at all, the finished pods are on disk and Past runs says "unfinished"
 *   tournamentDeckRenamed       0.3.3: a deck deleted or edited mid-event changes nothing; a missing or unreadable deck is
 *                               refused at the start; seat 1's precon loses its banned cards like the others
 *   tournamentFailedGame        0.3.3: a failed game is named in its pod and in the totals, nobody gets points for it
 *   restartSavesTests           0.3.3: /api/app/quit and /api/app/restart stop and save a running test / event first
 *   quietRunsSideBySide    two quiet runs at once give the console back (it used to stay silent after a tournament)
 */
final class TournamentTests {
    private TournamentTests() {}

    static void tournamentSchedule() throws Exception {
        for (int n = 4; n <= 32; n++) {
            if (n == 5) {
                boolean refused = false;
                try { Tournament.podSizes(5); } catch (IllegalArgumentException e) { refused = true; }
                LiveTests.check(refused, "5 decks can't be split into pods of 3 or 4");
                continue;
            }
            List<Integer> sizes = Tournament.podSizes(n);
            LiveTests.check(sizes.stream().mapToInt(Integer::intValue).sum() == n, n + " decks: pods add up: " + sizes);
            LiveTests.check(sizes.stream().allMatch(s -> s == 3 || s == 4), n + " decks: pods of 3 or 4 only: " + sizes);
            LiveTests.check(sizes.size() == (n + 3) / 4, n + " decks: as few pods as possible: " + sizes);
        }
        LiveTests.check(Tournament.podSizes(12).equals(List.of(4, 4, 4)) && Tournament.podSizes(10).equals(List.of(4, 3, 3))
                && Tournament.podSizes(6).equals(List.of(3, 3)), "12 = 4+4+4, 10 = 4+3+3, 6 = 3+3");
        LiveTests.check(Tournament.plannedGames(12, 3, 1, true, 3) == 12 && Tournament.plannedGames(16, 3, 3, false, 3) == 36
                && Tournament.plannedGames(4, 2, 1, true, 3) == 2, "planned games: 12 decks 3 rounds 1 game + final = 12; 16 x 3 x 3 = 36; 4 decks have no final");
        // every deck exactly once per round; from round 2 the leaders sit together
        List<Tournament.Row> rows = new ArrayList<>();
        for (int i = 0; i < 12; i++) rows.add(new Tournament.Row("d" + i + ".txt", "d" + i, i));
        Random rnd = new Random(5);
        List<List<Tournament.Row>> r1 = Tournament.pods(rows, 1, rnd);
        Set<String> seen = new HashSet<>();
        r1.forEach(p -> p.forEach(r -> seen.add(r.spec)));
        LiveTests.check(seen.size() == 12 && r1.size() == 3, "round 1: 3 pods, every deck once");
        for (int i = 0; i < 12; i++) rows.get(i).points = i % 4 == 0 ? 6 : i % 4 == 1 ? 3 : 0;   // d0, d4, d8 lead with 6
        List<List<Tournament.Row>> r2 = Tournament.pods(rows, 2, rnd);
        Set<String> top = new HashSet<>();
        r2.get(0).forEach(r -> top.add(r.spec));
        LiveTests.check(top.containsAll(List.of("d0.txt", "d4.txt", "d8.txt")), "round 2: the three leaders share the first pod: " + top);
        Set<String> seen2 = new HashSet<>();
        r2.forEach(p -> p.forEach(r -> seen2.add(r.spec)));
        LiveTests.check(seen2.size() == 12, "round 2: every deck once");
    }

    static void tournamentRanking() throws Exception {
        Tournament.Row a = new Tournament.Row("a", "a", 0), b = new Tournament.Row("b", "b", 1), c = new Tournament.Row("c", "c", 2), d = new Tournament.Row("d", "d", 3);
        a.points = 6; a.wins = 2;
        b.points = 6; b.wins = 1; b.draws = 3;       // same points, fewer wins
        c.points = 3; c.wins = 1; c.winRoundSum = 9; c.winRoundCount = 1;
        d.points = 3; d.wins = 1; d.winRoundSum = 12; d.winRoundCount = 1;   // same points and wins, won later
        List<Tournament.Row> rows = new ArrayList<>(List.of(d, c, b, a));
        rows.sort(Tournament.RANK);
        LiveTests.check(rows.stream().map(r -> r.spec).toList().equals(List.of("a", "b", "c", "d")), "points, then wins, then the earlier winning round: " + rows.stream().map(r -> r.spec).toList());
    }

    static void tournamentEstimate() throws Exception {
        Path results = Files.createTempDirectory("tour-estimate");
        JsonObject none = Tournament.estimateBasis(results.toFile());
        LiveTests.check(none.get("gameThreadSeconds").getAsDouble() == Tournament.DEFAULT_GAME_THREAD_SECONDS && none.get("fromRuns").getAsInt() == 0,
                "no runs yet: the measured default (88 s per game-thread): " + none);
        // the owner's PC: 8 games, 2 at once, 351 s; a Real curve run and a tournament are not counted
        write(results.resolve("2026-12-21_09-43-35_x"), "{\"source\":\"test\",\"games\":8,\"players\":4,\"seconds\":351,\"threads\":2}");
        write(results.resolve("2026-12-21_09-50-00_y"), "{\"source\":\"curve\",\"games\":8,\"players\":4,\"seconds\":10,\"threads\":2}");
        write(results.resolve("2026-12-21_10-00-00_t"), "{\"source\":\"tournament\",\"games\":8,\"players\":4,\"seconds\":10,\"threads\":2}");
        JsonObject b = Tournament.estimateBasis(results.toFile());
        // 0.3.3: 3-player runs, old quick runs (no source, low round cap) and cancelled runs would skew it; Strong AI is on its own
        write(results.resolve("2026-12-21_10-01-00_three"), "{\"source\":\"test\",\"games\":8,\"players\":3,\"seconds\":80,\"threads\":2}");
        write(results.resolve("2026-12-21_10-02-00_quick"), "{\"games\":50,\"players\":4,\"seconds\":100,\"threads\":2,\"maxRounds\":8}");
        write(results.resolve("2026-12-21_10-03-00_stopped"), "{\"source\":\"test\",\"games\":2,\"players\":4,\"seconds\":900,\"threads\":2,\"partial\":true}");
        write(results.resolve("2026-12-21_10-04-00_strong"), "{\"source\":\"test\",\"games\":4,\"players\":4,\"seconds\":600,\"threads\":2,\"speedUps\":{\"strongAi\":true}}");
        b = Tournament.estimateBasis(results.toFile());
        LiveTests.check(b.get("strongFromRuns").getAsInt() == 1 && b.get("strongGameThreadSeconds").getAsInt() == 300, "Strong AI runs are timed on their own: " + b);
        LiveTests.check(b.get("fromRuns").getAsInt() == 1 && Math.abs(b.get("gameThreadSeconds").getAsDouble() - 88) <= 1, "from your test run: about 88 s per game-thread: " + b);
        // 12 decks (3 pods), 3 rounds, 1 game, final 3 games, 2 at once, 88 s: rounds 3 x ceil(3/2)=2 x 88 = 528, final ceil(3/2)=2 x 88 = 176
        LiveTests.check(Tournament.estimateSeconds(12, 3, 1, true, 3, 2, 88) == 704, "12 decks, 3 rounds, final, 2 at once: 704 s (about 12 min)");
        LiveTests.check(Tournament.estimateSeconds(4, 2, 1, true, 3, 2, 88) == 176, "4 decks: 2 rounds of one pod, no final");
    }

    /** Quiet runs side by side (a tournament's pods) give the console back when the last one ends, in either order. */
    static void quietRunsSideBySide() throws Exception {
        // a run that an earlier test left going keeps the console off too (Mac run of 2026-12-22): wait for it. If it goes on,
        // the console is given back here, or neither this failure nor any later line would be seen.
        for (int i = 0; i < 300 && quietRuns() > 0; i++) Thread.sleep(200);
        int left = quietRuns();
        for (int i = 0; i < left; i++) DeckTester.quietOff();
        LiveTests.check(left == 0, left + " deck test(s) started by an earlier test still run and kept the console off: the PASS and FAIL lines before this one are missing");
        java.io.PrintStream out = System.out, err = System.err;
        DeckTester.quietOn(null);   // pod A
        DeckTester.quietOn(null);   // pod B
        java.io.PrintStream sink = System.out;
        DeckTester.quietOff();      // A ends first
        boolean stillQuiet = System.out == sink;
        DeckTester.quietOff();      // B ends
        boolean back = System.out == out && System.err == err;
        DeckTester.quietOn(null);
        DeckTester.quietOn(null);
        DeckTester.quietOff();
        DeckTester.quietOff();
        boolean backAgain = System.out == out && System.err == err;
        DeckTester.quietOff();      // one too many: harmless
        LiveTests.check(stillQuiet && back && backAgain && System.out == out, "the console stays off while a pod runs and comes back after the last one");
    }

    private static int quietRuns() throws Exception {
        java.lang.reflect.Field f = DeckTester.class.getDeclaredField("quietRuns"), lock = DeckTester.class.getDeclaredField("QUIET_LOCK");
        f.setAccessible(true);
        lock.setAccessible(true);
        synchronized (lock.get(null)) { return f.getInt(null); }
    }

    static void write(Path dir, String json) throws Exception {
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("summary.json"), json);
    }

    static TesterServer server(Path decks, Path results) { return AiVsAiTests.serverWith(decks, results); }

    static void tournamentRefusals() throws Exception {
        Path decks = Files.createTempDirectory("tour-bad");
        Files.writeString(decks.resolve("No Commander Pile.txt"), "60 Forest\n40 Mountain\n");
        TesterServer s = server(decks, Files.createTempDirectory("tour-bad-results"));
        List<String> p = LiveGame.preconNames();
        JsonObject five = s.startTournament(req(List.of("precon:" + p.get(0), "precon:" + p.get(1), "precon:" + p.get(2), "precon:" + p.get(3), "precon:" + p.get(4)), 2));
        LiveTests.check(five.has("error") && five.get("error").getAsString().contains("5 can't be split"), "5 decks refused: " + five);
        JsonObject three = s.startTournament(req(List.of("precon:" + p.get(0), "precon:" + p.get(1), "precon:" + p.get(2)), 2));
        LiveTests.check(three.has("error") && three.get("error").getAsString().contains("between 4 and 32"), "3 decks refused: " + three);
        JsonObject nocmd = s.startTournament(req(List.of("precon:" + p.get(0), "precon:" + p.get(1), "precon:" + p.get(2), "No Commander Pile.txt"), 2));
        LiveTests.check(nocmd.has("error") && nocmd.get("error").getAsString().startsWith("The deck No Commander Pile has no commander") && !nocmd.has("seat"),
                "a deck of yours without a commander is refused, by name: " + nocmd);
        LiveTests.check(!s.tournamentActive(), "nothing started");
    }

    static JsonObject req(List<String> decks, int rounds) {
        JsonObject r = new JsonObject();
        com.google.gson.JsonArray a = new com.google.gson.JsonArray();
        decks.forEach(a::add);
        r.add("decks", a);
        r.addProperty("rounds", rounds);
        r.addProperty("gamesPerPod", 1);
        r.addProperty("finalTable", true);
        r.addProperty("format", "commander");
        r.addProperty("maxRounds", 6);
        r.addProperty("threads", 2);
        r.addProperty("seed", 3);
        return r;
    }

    static JsonObject waitEnd(TesterServer s, int seconds) throws Exception {
        for (int i = 0; i < seconds * 2; i++) {
            if (!s.tournamentActive()) return s.tournament.state();
            Thread.sleep(500);
        }
        throw new AssertionError("the tournament did not end in " + seconds + " s");
    }

    static void tournamentLiveSmall() throws Exception {
        Path decks = Files.createTempDirectory("tour-live");
        Files.copy(LiveTests.bridge.resolve("../my-decks/example-mutant-menace.txt"), decks.resolve("example-mutant-menace.txt"));
        Path results = Files.createTempDirectory("tour-live-results");
        TesterServer s = server(decks, results);
        List<String> p = LiveGame.preconNames();
        List<String> six = List.of("example-mutant-menace.txt", "precon:" + p.get(0), "precon:" + p.get(1), "precon:" + p.get(2), "precon:" + p.get(3), "precon:" + p.get(4));
        JsonObject st = s.startTournament(req(six, 2));
        LiveTests.check(!st.has("error") && st.get("gamesTotal").getAsInt() == 7, "6 decks, 2 rounds of 2 pods x 1 game + a final of 3 = 7 games planned: " + st);
        JsonObject again = s.startTournament(req(six, 2));
        LiveTests.check(again.has("error"), "a second tournament is refused while one runs");
        JsonObject run = s.run(JsonParser.parseString("{\"deck\":\"precon:" + p.get(0) + "\",\"opponents\":[\"random\"],\"games\":1}").getAsJsonObject());
        LiveTests.check(run.has("error") && run.get("error").getAsString().contains("tournament"), "a Test vs AI run is refused while it runs: " + run);
        // pause: no new pod starts; then resume
        s.tournament.pause(true);
        LiveTests.check("paused".equals(s.tournament.state().get("status").getAsString()), "paused");
        Thread.sleep(1500);
        s.tournament.pause(false);
        LiveTests.check("running".equals(s.tournament.state().get("status").getAsString()), "resumed");
        JsonObject end = waitEnd(s, 900);
        System.out.println("  " + end.get("gamesDone") + " games; standings " + end.get("standings") + "; champion " + (end.has("final") ? end.getAsJsonObject("final").get("champion") : null));
        LiveTests.check("done".equals(end.get("status").getAsString()), "the event finishes: " + end.get("status") + " " + end.get("error"));
        LiveTests.check(end.get("gamesDone").getAsInt() == 7, "7 games played: " + end.get("gamesDone"));
        int seatGames = 0, wins = 0;
        for (JsonElement e : end.getAsJsonArray("standings")) {
            JsonObject r = e.getAsJsonObject();
            seatGames += r.get("games").getAsInt();
            wins += r.get("wins").getAsInt();
            LiveTests.check(r.get("wins").getAsInt() + r.get("losses").getAsInt() + r.get("draws").getAsInt() == r.get("games").getAsInt(), "a row adds up: " + r);
        }
        // rounds: 2 rounds x (3 + 3) seats x 1 game = 12 seat-games; final: 4 seats x 3 games = 12
        LiveTests.check(seatGames == 24, "every seat of every game counted once: 24 seat-games, got " + seatGames);
        LiveTests.check(wins <= 7, "at most one winner per game: " + wins + " wins in 7 games");
        LiveTests.check(end.getAsJsonArray("roundsLog").size() == 2 && end.getAsJsonObject("final").has("champion"), "2 rounds logged and a champion from the final table");
        Path dir = Path.of(end.get("resultsDir").getAsString());
        JsonObject sum = JsonParser.parseString(Files.readString(dir.resolve("summary.json"))).getAsJsonObject();
        LiveTests.check("tournament".equals(sum.get("source").getAsString()) && sum.has("champion") && Files.size(dir.resolve("tournament.json")) > 0,
                "saved: summary.json (source tournament, champion) and tournament.json");
        JsonObject h = s.testHistory(null);
        JsonObject first = h.getAsJsonArray("runs").get(0).getAsJsonObject();
        LiveTests.check("tournament".equals(first.get("kind").getAsString()) && first.getAsJsonArray("standings").size() == 6 && h.getAsJsonArray("runs").size() == 1,
                "Past runs lists the event (and not its pods): " + first.get("kind"));
    }

    static void tournamentCancel() throws Exception {
        Path decks = Files.createTempDirectory("tour-cancel");
        Path results = Files.createTempDirectory("tour-cancel-results");
        TesterServer s = server(decks, results);
        List<String> p = LiveGame.preconNames();
        List<String> eight = new ArrayList<>();
        for (int i = 0; i < 8; i++) eight.add("precon:" + p.get(i));
        JsonObject st = s.startTournament(req(eight, 3));
        LiveTests.check(!st.has("error"), "started: " + st);
        for (int i = 0; i < 240 && s.tournament.state().get("gamesDone").getAsInt() < 1; i++) Thread.sleep(500);
        long t0 = System.currentTimeMillis();
        s.tournament.cancel();
        JsonObject end = waitEnd(s, 120);
        System.out.println("  cancelled after " + end.get("gamesDone") + " games, stopped in " + (System.currentTimeMillis() - t0) + " ms");
        LiveTests.check("cancelled".equals(end.get("status").getAsString()), "status cancelled");
        LiveTests.check(end.get("gamesDone").getAsInt() >= 1 && end.get("gamesDone").getAsInt() < end.get("gamesTotal").getAsInt(), "games played so far are kept: " + end.get("gamesDone"));
        JsonObject sum = JsonParser.parseString(Files.readString(Path.of(end.get("resultsDir").getAsString(), "summary.json"))).getAsJsonObject();
        LiveTests.check("cancelled".equals(sum.get("status").getAsString()), "saved as cancelled");
    }

    // ------------------------------------------------------------------ 0.3.3: a result is never lost

    static List<String> precons(int n) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < n; i++) out.add("precon:" + LiveGame.preconNames().get(i));
        return out;
    }

    static JsonObject req(List<String> decks, int rounds, int gamesPerPod, int maxRounds) {
        JsonObject r = req(decks, rounds);
        r.addProperty("gamesPerPod", gamesPerPod);
        r.addProperty("maxRounds", maxRounds);
        return r;
    }

    static void waitGames(TesterServer s, int n) throws Exception {
        for (int i = 0; i < 1200 && s.tournament.gamesDone < n && s.tournamentActive(); i++) Thread.sleep(100);
        LiveTests.check(s.tournament.gamesDone >= n && s.tournamentActive(), n + " games finished and the event goes on: " + s.tournament.gamesDone);
    }

    /** The standings hold every finished game: seat-games = the sum over the pods of games x seats, games = as counted live. */
    static void checkCounted(JsonObject st, JsonObject saved) {
        int seatGames = 0, games = 0, podSeatGames = 0;
        for (JsonElement e : st.getAsJsonArray("standings")) seatGames += e.getAsJsonObject().get("games").getAsInt();
        for (JsonElement r : st.getAsJsonArray("roundsLog")) for (JsonElement e : r.getAsJsonObject().getAsJsonArray("pods")) {
            JsonObject pod = e.getAsJsonObject();
            if (!pod.has("seats")) continue;
            games += pod.get("games").getAsInt();
            podSeatGames += pod.get("games").getAsInt() * pod.getAsJsonArray("seats").size();
        }
        int savedSeatGames = 0;
        for (JsonElement e : saved.getAsJsonArray("standings")) savedSeatGames += e.getAsJsonObject().get("games").getAsInt();
        LiveTests.check(games == st.get("gamesDone").getAsInt() && seatGames == podSeatGames && seatGames > 0,
                st.get("gamesDone") + " finished games, all in the standings: " + games + " in the pods, " + seatGames + " of " + podSeatGames + " seat-games");
        LiveTests.check(saved.get("games").getAsInt() == games && savedSeatGames == seatGames, "and all on disk: " + saved.get("games") + " games, " + savedSeatGames + " seat-games");
    }

    static JsonObject saved(TesterServer s) throws Exception {
        return JsonParser.parseString(Files.readString(Path.of(s.tournament.resultsDir, "summary.json"))).getAsJsonObject();
    }

    static void tournamentCancelKeepsGames() throws Exception {
        TesterServer s = server(Files.createTempDirectory("tour-keep"), Files.createTempDirectory("tour-keep-results"));
        JsonObject st = s.startTournament(req(precons(16), 2, 3, 8));
        LiveTests.check(!st.has("error"), "started: " + st);
        waitGames(s, 2);
        s.tournament.cancel();
        JsonObject end = waitEnd(s, 60);
        System.out.println("  cancelled after " + end.get("gamesDone") + " games: " + end.get("roundsLog"));
        LiveTests.check("cancelled".equals(end.get("status").getAsString()), "status cancelled");
        checkCounted(end, saved(s));
    }

    static void tournamentWindowClosed() throws Exception {
        TesterServer s = server(Files.createTempDirectory("tour-close"), Files.createTempDirectory("tour-close-results"));
        s.stopTestForExit();   // nothing running: returns at once
        s.startTournament(req(precons(8), 3, 3, 8));
        waitGames(s, 1);
        long t0 = System.currentTimeMillis();
        s.stopTestForExit();   // System.exit(0) is the next line there
        long ms = System.currentTimeMillis() - t0;
        System.out.println("  stopped and saved in " + ms + " ms with " + s.tournament.gamesDone + " games");
        LiveTests.check(ms < TesterServer.EXIT_WAIT_MS && !s.tournamentActive(), "the event stopped within the limit: " + ms + " ms, " + s.tournament.status);
        checkCounted(s.tournament.state(), saved(s));
        JsonObject run = s.testHistory(null).getAsJsonArray("runs").get(0).getAsJsonObject();
        LiveTests.check("tournament".equals(run.get("kind").getAsString()) && "cancelled".equals(run.get("status").getAsString())
                && run.get("games").getAsInt() >= 1 && run.get("gamesPlanned").getAsInt() == 21, "after reopening, Past runs has the event and says it stopped early: " + run);
    }

    static void tournamentCrashKeepsPods() throws Exception {
        Path decks = Files.createTempDirectory("tour-crash"), results = Files.createTempDirectory("tour-crash-results");
        TesterServer s = server(decks, results);
        s.startTournament(req(precons(8), 3, 1, 6));
        for (int i = 0; i < 1200 && s.tournament.gamesCounted < 2; i++) Thread.sleep(100);
        // what the disk holds at this moment is what a power cut leaves; another server reads it as the next start would
        JsonObject here = s.testHistory(null).getAsJsonArray("runs").get(0).getAsJsonObject();
        boolean active = s.tournamentActive();
        JsonObject next = server(decks, results).testHistory(null).getAsJsonArray("runs").get(0).getAsJsonObject();
        LiveTests.check(active && "running".equals(here.get("status").getAsString()), "in the app that plays it, it is running: " + here.get("status"));
        LiveTests.check("unfinished".equals(next.get("status").getAsString()) && next.get("games").getAsInt() >= 2 && next.get("gamesPlanned").getAsInt() == 9,
                "after a crash the finished pods are kept, marked unfinished: " + next);
        int seatGames = 0;
        for (JsonElement e : next.getAsJsonArray("standings")) seatGames += e.getAsJsonObject().get("games").getAsInt();
        LiveTests.check(seatGames == next.get("games").getAsInt() * 4, "with their standings: " + seatGames + " seat-games");
        s.tournament.cancel();
        waitEnd(s, 60);
        try (var files = Files.list(Path.of(s.tournament.resultsDir))) { LiveTests.check(files.noneMatch(f -> f.toString().endsWith(".tmp")), "no temp files left"); }
    }

    static void tournamentDeckRenamed() throws Exception {
        Path decks = Files.createTempDirectory("tour-rename");
        Files.copy(LiveTests.bridge.resolve("../my-decks/example-mutant-menace.txt"), decks.resolve("mine.txt"));
        Files.copy(LiveTests.bridge.resolve("../my-decks/example-mutant-menace.txt"), decks.resolve("edited.txt"));
        Files.writeString(decks.resolve("Broken.txt"), "Commander\n1 Krenko, Mob Boss\n\nDeck\n1 Not A Real Card Xyzzy\n98 Mountain\n");
        TesterServer s = server(decks, Files.createTempDirectory("tour-rename-results"));
        List<String> bad = new ArrayList<>(precons(3));
        bad.add("Broken.txt");
        JsonObject no = s.startTournament(req(bad, 1));
        LiveTests.check(no.has("error") && no.get("error").getAsString().startsWith("The deck Broken can't be used"), "an unreadable deck is refused at the start, by name: " + no);
        bad.set(3, "Gone.txt");
        no = s.startTournament(req(bad, 1));
        LiveTests.check(no.has("error") && no.get("error").getAsString().startsWith("The deck Gone can't be used: it was not found"), "a missing deck too: " + no);
        LiveTests.check(!s.tournamentActive(), "nothing started");

        List<String> d = new ArrayList<>(List.of("mine.txt", "edited.txt"));
        d.addAll(precons(5));
        String banned = LiveGame.preconNames().stream().filter(n -> n.startsWith("Mystic Intellect")).findFirst().orElseThrow();
        d.add("precon:" + banned);
        JsonObject r = req(d, 2);
        r.addProperty("finalTable", false);
        LiveTests.check(!s.startTournament(r).has("error"), "the event starts");
        LiveTests.check(!HouseRules.banned("commander", new DeckTester(new DeckTester.Config(), null).resolve("precon:" + banned, new Random(0))).isEmpty(), banned + " as printed holds a banned card");
        LiveTests.check(HouseRules.banned("commander", s.tournament.cfg.base.inline.get("precon:" + banned)).isEmpty(), "in the event it does not, whatever its seat");
        for (int i = 0; i < 1200 && s.tournament.gamesDone < 1; i++) Thread.sleep(100);
        Files.delete(decks.resolve("mine.txt"));
        Files.writeString(decks.resolve("edited.txt"), "not a deck any more\n");
        JsonObject end = waitEnd(s, 600);
        LiveTests.check("done".equals(end.get("status").getAsString()) && end.get("gamesDone").getAsInt() == 4, "the event plays all its games: " + end.get("status") + " " + end.get("error") + " " + end.get("gamesDone"));
        for (JsonElement e : end.getAsJsonArray("standings")) LiveTests.check(e.getAsJsonObject().get("games").getAsInt() == 2, "every deck played both rounds: " + e);
        checkCounted(end, saved(s));
    }

    static void tournamentFailedGame() throws Exception {
        Tournament.Config tc = new Tournament.Config();
        tc.decks.addAll(List.of("a.txt", "b.txt", "c.txt", "d.txt"));
        Tournament t = new Tournament(tc);
        List<Tournament.Row> pod = new ArrayList<>();
        for (int i = 0; i < 4; i++) pod.add(new Tournament.Row(tc.decks.get(i), "" + (char) ('a' + i), i));
        DeckTester.Config c = new DeckTester.Config();
        c.seats.addAll(tc.decks);
        c.results = Files.createTempDirectory("tour-failed").toString();
        List<String> names = List.of("a", "b", "c", "d");
        JsonObject s = Report.write(c, List.of(
                new DeckTester.GameRecord(1, 1, names, 1, 40, false, java.util.Arrays.asList("combat damage", null, "poison", "decked"), java.util.Arrays.asList(30, null, 33, 40), List.of(), null, new JsonObject(), "", 1, false, false),
                new DeckTester.GameRecord(2, 2, names, -1, 0, false, List.of("error", "error", "error", "error"), java.util.Arrays.asList(null, null, null, null), List.of(), "java.lang.IllegalStateException: boom", new JsonObject(), "", 0, false, false)), 1000);
        JsonObject log = new JsonObject();
        t.count(pod, s, null, log, true);
        LiveTests.check(log.get("games").getAsInt() == 1 && log.get("errors").getAsInt() == 1 && log.get("errorReasons").toString().contains("boom"), "the pod says one game failed, and why: " + log);
        LiveTests.check(pod.get(1).points == 3 && pod.stream().allMatch(r -> r.games == 1) && pod.get(0).points == 0, "only the finished game counts");
        JsonObject st = t.state();
        LiveTests.check(st.get("gamesFailed").getAsInt() == 1 && st.get("gamesCounted").getAsInt() == 1, "and so do the totals: " + st);
        JsonObject log2 = new JsonObject();
        t.count(pod, new JsonObject(), "Not enough memory", log2, true);
        LiveTests.check("Not enough memory".equals(log2.get("note").getAsString()) && !log2.has("seats"), "a pod that stopped without a game says why");
    }

    /**
     * What the tester's games do, printed while they run: each start and end, any turn of 10 s or more, and every 20 s the
     * run's status with the turn of each running game. When one turn lasts a minute, where its threads are (3 times at most).
     * (The Mac run of 2026-12-22 waited 209 s for one game and could not say why.)
     */
    private static final class GameLog implements java.util.function.Consumer<String> {
        private record At(String turn, long since) { }
        private final java.io.PrintStream out = System.out;   // before a quiet run switches it off
        private final long t0 = System.currentTimeMillis();
        private final java.util.Map<Thread, At> now = new java.util.concurrent.ConcurrentHashMap<>();
        private final Set<String> dumped = new HashSet<>();
        private long said = t0;

        long seconds() { return (System.currentTimeMillis() - t0) / 1000; }

        void say(String line) { out.println("  [" + java.time.LocalTime.now().withNano(0) + ", " + seconds() + " s] " + line); }

        @Override public void accept(String line) {
            if (!line.startsWith("turn ")) { say(line); return; }
            long ms = System.currentTimeMillis();
            At was = now.put(Thread.currentThread(), new At(line, ms));
            if (was != null && ms - was.since >= 10_000) say(Thread.currentThread().getName() + ": " + was.turn + " took " + (ms - was.since) / 1000 + " s");
        }

        /** Called again and again while a test waits. */
        void tick(JsonObject st) {
            now.keySet().removeIf(t -> !t.isAlive());
            long ms = System.currentTimeMillis();
            for (var e : now.entrySet()) {
                String key = e.getKey().getName() + " " + e.getValue().turn;
                if (ms - e.getValue().since > 60_000 && dumped.size() < 3 && dumped.add(key)) dump(key + " has lasted a minute");
            }
            if (ms - said < 20_000) return;
            said = ms;
            say(state(st));
        }

        String state(JsonObject st) {
            StringBuilder b = new StringBuilder("status " + st.get("status").getAsString() + ", " + st.get("done") + " of " + st.get("total") + " games done"
                    + (st.has("error") ? ", error " + st.get("error") : "") + ", heap " + (Memory.usedNow() >> 20) + " of " + (Memory.maxHeap() >> 20) + " MB");
            now.forEach((t, a) -> b.append("; ").append(t.getName()).append(": ").append(a.turn).append(" for ").append((System.currentTimeMillis() - a.since) / 1000).append(" s"));
            return b.toString();
        }

        /** Every thread that plays or thinks for a game. */
        void dump(String why) {
            say("threads (" + why + "):");
            Thread.getAllStackTraces().forEach((t, st) -> {
                if (!t.getName().startsWith("Game") && !t.getName().startsWith("deck-test") && java.util.Arrays.stream(st).noneMatch(f -> f.getClassName().startsWith("forge."))) return;
                out.println("    " + t.getName() + " (" + t.getState() + ")");
                for (int i = 0; i < Math.min(st.length, 45); i++) out.println("        at " + st[i]);
            });
        }
    }

    /** A run that goes from "starting" to "running" is active the whole time, whenever somebody asks (restartSavesTests: "no tournament" a moment after its start). */
    private static void startIsSeen() throws Exception {
        TesterServer s = new TesterServer(Files.createTempDirectory("start-decks").toFile(), Files.createTempDirectory("start-results").toFile(), Files.createTempDirectory("start-web").resolve("tester.html").toFile());
        Tournament.Config c = new Tournament.Config();
        c.decks.addAll(List.of("a", "b", "c", "d"));
        Tournament t = new Tournament(c);   // never played: only its status changes
        s.tournament = t;
        Thread starts = new Thread(() -> { while (!Thread.currentThread().isInterrupted()) { t.status = "starting"; for (int i = 0; i < 40; i++) Thread.onSpinWait(); t.status = "running"; for (int i = 0; i < 40; i++) Thread.onSpinWait(); } }, "starts");
        starts.setDaemon(true);
        starts.start();
        long asked = 0, missed = 0, until = System.currentTimeMillis() + 1000;
        while (System.currentTimeMillis() < until) for (int i = 0; i < 1000; i++) { asked++; if (!s.tournamentActive()) missed++; }
        starts.interrupt();
        LiveTests.check(missed == 0, "a tournament that is starting or running is always seen: missed " + missed + " of " + asked + " times");
    }

    /** Cancel pressed while a Test vs AI goes from "starting" to "running" always counts. */
    private static void cancelIsSeen() throws Exception {
        TesterServer s = new TesterServer(Files.createTempDirectory("start-decks").toFile(), Files.createTempDirectory("start-results").toFile(), Files.createTempDirectory("start-web").resolve("tester.html").toFile());
        java.lang.reflect.Field f = TesterServer.class.getDeclaredField("progress");
        f.setAccessible(true);
        DeckTester.Progress p = (DeckTester.Progress) f.get(s);   // never played: only its status changes
        p.status = "starting";
        Thread starts = new Thread(() -> { while (!Thread.currentThread().isInterrupted()) { p.status = "starting"; for (int i = 0; i < 40; i++) Thread.onSpinWait(); p.status = "running"; for (int i = 0; i < 40; i++) Thread.onSpinWait(); } }, "starts");
        starts.setDaemon(true);
        starts.start();
        long asked = 0, missed = 0, until = System.currentTimeMillis() + 1000;
        while (System.currentTimeMillis() < until) {
            while (p.status.equals("cancelling")) Thread.onSpinWait();   // set by the Cancel before; the run is started again
            asked++;
            if (!s.cancel().get("cancelled").getAsBoolean()) missed++;
        }
        starts.interrupt();
        LiveTests.check(missed == 0, "a Cancel at the start always counts: missed " + missed + " of " + asked + " times");
    }

    static void restartSavesTests() throws Exception {
        startIsSeen();
        cancelIsSeen();
        Path results = Files.createTempDirectory("exit-results"), web = Files.createTempDirectory("exit-web");
        TesterServer s = new TesterServer(Files.createTempDirectory("exit-decks").toFile(), results.toFile(), web.resolve("tester.html").toFile());
        s.enableApp(freePort());
        int port = freePort();
        s.start(port);
        var exits = new java.util.concurrent.ArrayBlockingQueue<String>(4);
        boolean wasRestartable = AppServer.restartable;
        GameLog log = new GameLog();
        DeckTester.testLog = log;
        log.say(Runtime.getRuntime().availableProcessors() + " processors, at most " + TesterServer.maxGameThreads() + " games at once, heap " + (Memory.maxHeap() >> 20) + " MB");
        // "the app ends here": what Past runs would hold at that moment
        Platform.setExit(code -> exits.add(code + " " + s.testHistory(null).getAsJsonArray("runs")));
        try {
            List<String> p = LiveGame.preconNames();
            JsonObject r = s.run(JsonParser.parseString("{\"deck\":\"precon:" + p.get(2) + "\",\"opponents\":[\"random\",\"random\",\"random\"],\"games\":60,\"maxRounds\":8,"
                    + "\"threads\":2,\"quiet\":true,\"source\":\"test\"}").getAsJsonObject());
            LiveTests.check(!r.has("error"), "a 60-game test starts: " + r);
            // one game at a time on a small machine: then game 1 alone decides how long this takes. Two at once on the owner's PC:
            // game 2 (33 turns) was the first to end in all 7 runs of Dec 21, after 5 to 60 s, with game 1 still being played.
            JsonObject st = s.status();
            while (st.get("done").getAsInt() < 1 && List.of("starting", "running").contains(st.get("status").getAsString()) && log.seconds() < 600) {
                Thread.sleep(100);
                st = s.status();
                log.tick(st);
            }
            log.say("before Quit: " + log.state(st));
            int done = st.get("done").getAsInt();
            if (done < 1) log.dump("no game finished");
            LiveTests.check(done >= 1, "no game finished in " + log.seconds() + " s, so there is nothing for Quit to save (this says nothing about Quit): " + log.state(st));
            LiveTests.check("running".equals(st.get("status").getAsString()), "it is still going: " + log.state(st));
            long quit = System.currentTimeMillis();
            post(port, "/api/app/quit");
            String at = exits.poll(30, java.util.concurrent.TimeUnit.SECONDS);
            log.say("Quit took " + (System.currentTimeMillis() - quit) + " ms: " + log.state(s.status()));
            LiveTests.check(at != null && at.startsWith("0 [{") && at.contains("\"partial\":true") && at.contains("\"gamesPlanned\":60"),
                    "Quit: the finished games are saved before the app ends (" + log.state(s.status()) + "): " + at);
            int kept = JsonParser.parseString(at.substring(2)).getAsJsonArray().get(0).getAsJsonObject().get("games").getAsInt();
            LiveTests.check(kept >= done, "all of them: " + kept + " saved, " + done + " were finished");

            LiveTests.check(!s.startTournament(req(precons(8), 3, 3, 8)).has("error"), "a tournament starts");
            waitGames(s, 1);
            AppServer.restartable = true;
            post(port, "/api/app/restart");
            at = exits.poll(30, java.util.concurrent.TimeUnit.SECONDS);
            LiveTests.check(at != null && at.startsWith(ProliferateMain.RESTART_EXIT + " [{") && at.contains("\"kind\":\"tournament\"") && at.contains("\"status\":\"cancelled\""),
                    "Restart now: the event is saved before the app ends: " + at);
            checkCounted(s.tournament.state(), saved(s));
        } finally {
            s.stopTestForExit();   // after a failed check: no run goes on behind the next tests (it also keeps the console off)
            DeckTester.testLog = null;
            Platform.setExit(null);
            AppServer.restartable = wasRestartable;
            s.shutdown();
        }
    }

    private static int freePort() throws Exception {
        try (java.net.ServerSocket free = new java.net.ServerSocket(0)) { return free.getLocalPort(); }
    }

    private static void post(int port, String path) throws Exception {
        var res = java.net.http.HttpClient.newHttpClient().send(java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:" + port + path))
                .header("Content-Type", "application/json").POST(java.net.http.HttpRequest.BodyPublishers.ofString("{}")).build(), java.net.http.HttpResponse.BodyHandlers.ofString());
        LiveTests.check(res.statusCode() == 200 && res.body().contains("\"ok\""), path + ": " + res.statusCode() + " " + res.body());
    }
}
