// mtg-ar bridge tests. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * 0.3.2 (Savon / owner: "importing your decks and then having the options to pick which one plays the other. Being able
 * to select 4 AI players with the decks you imported and/or precons"). Registered in LiveTests.
 *   aiVsAiSeatStandings    the summary's "seats": one row per seat, a mirror deck counted per seat, W + L + D = games in
 *                          every row, a random seat named "Random precon" (synthetic games, no Forge)
 *   aiVsAiHistory          Past runs (/api/test-history) lists Test vs AI's runs newest first with their standings, leaves
 *                          out the Real curve's runs, keeps runs saved before 0.3.2, and refuses odd ids (no Forge)
 *   aiVsAiRefusesBadSeat   one of your decks with no commander in seat 2 is refused up front, naming the seat
 *   aiVsAiLiveRun          a real run: your deck in seats 2 and 4 (a mirror), a precon in seat 1, random in seat 3:
 *                          every seat's row adds up to the games, the run is saved with "source":"test" and listed
 *   randomNamedDeck        0.3.3: a deck file called "Random Goblins" is played as itself in every seat, in a tournament and
 *                          by "Watch AI play it" (it was swapped for a random precon without a word)
 *   cancelledGamesStop     0.3.3: a cancelled run's games end within seconds; another game going on is not touched
 */
final class AiVsAiTests {
    private AiVsAiTests() {}

    private static DeckTester.GameRecord game(int n, List<String> decks, int winner, String[] how, Integer[] lost) {
        return new DeckTester.GameRecord(n, n, decks, winner, 40, winner < 0, Arrays.asList(how), Arrays.asList(lost),
                List.of(), null, new JsonObject(), "", 1.0, false, false);
    }

    /** Four seats: Mine in seats 1 and 3 (a mirror), Firesong in seat 2, a random precon (a different one each game) in seat 4. */
    static List<DeckTester.GameRecord> fourGames() {
        List<DeckTester.GameRecord> r = new ArrayList<>();
        r.add(game(1, List.of("Mine", "Firesong", "Mine", "Science!"), 2,
                new String[] { "combat damage", "combat damage", null, "combat damage" }, new Integer[] { 20, 25, null, 30 }));
        r.add(game(2, List.of("Mine", "Firesong", "Mine", "Avengers"), 0,
                new String[] { null, "combat damage", "commander damage", "poison" }, new Integer[] { null, 22, 26, 31 }));
        r.add(game(3, List.of("Mine", "Firesong", "Mine", "Science!"), 1,
                new String[] { "combat damage", null, "combat damage", "combat damage" }, new Integer[] { 21, null, 27, 29 }));
        r.add(game(4, List.of("Mine", "Firesong", "Mine", "Avengers"), -1,
                new String[] { "timeout/draw", "timeout/draw", "timeout/draw", "timeout/draw" }, new Integer[] { null, null, null, null }));
        return r;
    }

    static void aiVsAiSeatStandings() throws Exception {
        DeckTester.Config cfg = new DeckTester.Config();
        cfg.seats.addAll(List.of("mine.txt", "firesong.txt", "mine.txt", "random"));
        cfg.results = Files.createTempDirectory("aivai-seats").toString();
        cfg.source = "test";
        JsonObject s = Report.write(cfg, fourGames(), 1000);
        var seats = s.getAsJsonArray("seats");
        LiveTests.check(seats != null && seats.size() == 4, "one standings row per seat: " + seats);
        int games = s.get("games").getAsInt(), totalWins = 0;
        for (JsonElement e : seats) {
            JsonObject o = e.getAsJsonObject();
            int w = o.get("wins").getAsInt(), l = o.get("losses").getAsInt(), d = o.get("draws").getAsInt();
            totalWins += w;
            LiveTests.check(w + l + d == games, "seat " + o.get("seat") + ": won + lost + draw = " + games + ": " + o);
        }
        JsonObject s1 = seats.get(0).getAsJsonObject(), s2 = seats.get(1).getAsJsonObject(), s3 = seats.get(2).getAsJsonObject(), s4 = seats.get(3).getAsJsonObject();
        LiveTests.check(s1.get("deck").getAsString().equals("Mine") && s3.get("deck").getAsString().equals("Mine"), "the mirror deck sits in seats 1 and 3");
        LiveTests.check(s1.get("wins").getAsInt() == 1 && s3.get("wins").getAsInt() == 1, "each mirror seat keeps its own win: " + s1 + " / " + s3);
        LiveTests.check(s2.get("wins").getAsInt() == 1 && s4.get("wins").getAsInt() == 0, "Firesong won once, the random seat never");
        LiveTests.check(totalWins == 3, "3 decided games, 1 draw: wins across seats = 3, got " + totalWins);
        LiveTests.check(s4.get("deck").getAsString().equals("Random precon") && s4.get("varied").getAsBoolean()
                && s4.get("spec").getAsString().equals("random"), "the random seat reads 'Random precon': " + s4);
        LiveTests.check(!s1.get("varied").getAsBoolean() && s1.get("seat").getAsInt() == 1, "a fixed seat is not 'varied': " + s1);
        LiveTests.check("test".equals(s.get("source").getAsString()) && s.has("finishedAt"), "the run says which screen started it, and when");
        // the saved summary.json holds the same rows (Past runs reads it)
        JsonObject saved = JsonParser.parseString(Files.readString(Path.of(s.get("resultsDir").getAsString(), "summary.json"))).getAsJsonObject();
        LiveTests.check(saved.getAsJsonArray("seats").size() == 4 && "test".equals(saved.get("source").getAsString()), "summary.json keeps the seats and the source");
    }

    static void aiVsAiHistory() throws Exception {
        Path results = Files.createTempDirectory("aivai-history");
        Path decks = Files.createTempDirectory("aivai-history-decks");
        TesterServer server = new TesterServer(decks.toFile(), results.toFile(), decks.resolve("none.html").toFile());
        DeckTester.Config cfg = new DeckTester.Config();
        cfg.seats.addAll(List.of("mine.txt", "firesong.txt", "mine.txt", "random"));
        cfg.results = results.toString();
        // a Real curve run (left out), an old run with no source (kept), then a Test vs AI run (newest, first)
        cfg.source = "curve";
        String curve = Path.of(Report.write(cfg, fourGames(), 1000).get("resultsDir").getAsString()).getFileName().toString();
        Thread.sleep(1100);   // folder names start with the time, to the second
        cfg.source = null;
        String old = Path.of(Report.write(cfg, fourGames(), 1000).get("resultsDir").getAsString()).getFileName().toString();
        Path oldSummary = results.resolve(old).resolve("summary.json");   // as saved before 0.3.2: no seats, no source
        JsonObject o = JsonParser.parseString(Files.readString(oldSummary)).getAsJsonObject();
        o.remove("seats");
        Files.writeString(oldSummary, o.toString());
        Thread.sleep(1100);
        cfg.source = "test";
        String test = Path.of(Report.write(cfg, fourGames(), 1000).get("resultsDir").getAsString()).getFileName().toString();

        JsonObject h = server.testHistory(null);
        var runs = h.getAsJsonArray("runs");
        List<String> ids = new ArrayList<>();
        runs.forEach(e -> ids.add(e.getAsJsonObject().get("id").getAsString()));
        LiveTests.check(ids.equals(List.of(test, old)), "Past runs: the Test vs AI run first, the old run kept, the Real curve's left out: " + ids + " (curve " + curve + ")");
        JsonObject first = runs.get(0).getAsJsonObject();
        LiveTests.check(first.getAsJsonArray("seats").size() == 4 && first.get("games").getAsInt() == 4 && first.has("when"),
                "a listed run carries its standings, games and time: " + first);
        LiveTests.check(!runs.get(1).getAsJsonObject().has("seats"), "an old run is listed without seats (the screen falls back to its deck rows)");
        JsonObject one = server.testHistory(test);
        LiveTests.check(one.has("seats") && test.equals(one.get("id").getAsString()), "one run by id: its whole summary");
        for (String bad : List.of("..", "../" + test, "a/b", ".hidden", "x\\y", test + "/../" + test))
            LiveTests.check(server.testHistory(bad).has("error"), "an odd id is refused: " + bad);
    }

    /** 0.3.2: the one-time "What's new" panel reads this version's notes (Release.notes / GET /api/whatsnew). */
    static void whatsNewNotes() throws Exception {
        String v = Release.current(), notes = Release.notes();
        LiveTests.check(!notes.isBlank() && notes.contains(v), "this version's release notes are found (" + v + ")");
        Path decks = Files.createTempDirectory("whatsnew");
        TesterServer s = serverWith(decks, Files.createTempDirectory("whatsnew-results"));
        int port;
        try (java.net.ServerSocket free = new java.net.ServerSocket(0)) { port = free.getLocalPort(); }
        s.start(port);
        String body = java.net.http.HttpClient.newHttpClient().send(java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:" + port + "/api/whatsnew")).build(),
                java.net.http.HttpResponse.BodyHandlers.ofString()).body();
        JsonObject o = JsonParser.parseString(body).getAsJsonObject();
        LiveTests.check(v.equals(o.get("version").getAsString()) && o.get("notes").getAsString().equals(notes), "GET /api/whatsnew: the version and its notes");
    }

    static TesterServer serverWith(Path decks, Path results) {
        return new TesterServer(decks.toFile(), results.toFile(), decks.resolve("none.html").toFile());
    }

    static JsonObject waitDone(TesterServer server, int seconds) throws Exception {
        for (int i = 0; i < seconds * 2; i++) {
            JsonObject st = server.status();
            String status = st.has("status") ? st.get("status").getAsString() : "";
            if (status.equals("done") || status.equals("error") || status.equals("cancelled")) return st;
            Thread.sleep(500);
        }
        throw new AssertionError("the run did not finish in " + seconds + " s");
    }

    static void aiVsAiRefusesBadSeat() throws Exception {
        Path decks = Files.createTempDirectory("aivai-bad");
        Files.copy(LiveTests.bridge.resolve("../my-decks/example-mutant-menace.txt"), decks.resolve("example-mutant-menace.txt"));
        Files.writeString(decks.resolve("No Commander Pile.txt"), "60 Forest\n40 Mountain\n");
        TesterServer server = serverWith(decks, Files.createTempDirectory("aivai-bad-results"));
        JsonObject req = JsonParser.parseString("{\"deck\":\"example-mutant-menace.txt\",\"opponents\":[\"No Commander Pile.txt\",\"random\",\"random\"],"
                + "\"format\":\"commander\",\"games\":1,\"source\":\"test\"}").getAsJsonObject();
        JsonObject r = server.run(req);
        LiveTests.check(r.has("error") && r.get("error").getAsString().startsWith("Seat 2 (No Commander Pile) has no commander")
                && r.get("seat").getAsInt() == 2 && r.get("noCommander").getAsBoolean(), "a deck without a commander in seat 2 is refused, naming the seat: " + r);
        LiveTests.check(!"running".equals(server.status().get("status").getAsString()), "nothing started");
    }

    static void randomNamedDeck() throws Exception {
        for (String s : List.of("random", " Random ", "RANDOM:ug", "random:")) LiveTests.check(DeckTester.isRandom(s), "a random seat: '" + s + "'");
        for (String s : List.of("Random Goblins.txt", "random.txt", "Randomizer.dck", "precon:Random", "pasted:1", "")) LiveTests.check(!DeckTester.isRandom(s), "not a random seat: '" + s + "'");
        Path decks = Files.createTempDirectory("random-name");
        String mine = "Random Goblins.txt";
        Files.copy(LiveTests.bridge.resolve("../my-decks/example-mutant-menace.txt"), decks.resolve(mine));
        TesterServer server = serverWith(decks, Files.createTempDirectory("random-name-results"));
        JsonObject r = server.run(JsonParser.parseString("{\"deck\":\"" + mine + "\",\"opponents\":[\"" + mine + "\",\"random\"],"
                + "\"format\":\"commander\",\"games\":2,\"maxRounds\":2,\"quiet\":true,\"source\":\"test\"}").getAsJsonObject());
        LiveTests.check(!r.has("error"), "the run starts: " + r);
        JsonObject st = waitDone(server, 300);
        LiveTests.check("done".equals(st.get("status").getAsString()), "the run finishes: " + st.get("error"));
        JsonObject s = st.getAsJsonObject("summary");
        var seats = s.getAsJsonArray("seats");
        LiveTests.check("Random Goblins".equals(s.get("yourDeck").getAsString()) && "Random Goblins".equals(seats.get(0).getAsJsonObject().get("deck").getAsString())
                && "Random Goblins".equals(seats.get(1).getAsJsonObject().get("deck").getAsString()), "seats 1 and 2 played the deck that was picked: " + seats);
        LiveTests.check(!"Random Goblins".equals(seats.get(2).getAsJsonObject().get("deck").getAsString()), "seat 3 is a random precon");
        // a tournament keeps it: 4 picked, 4 play
        List<String> p = LiveGame.preconNames();
        JsonObject t = server.startTournament(TournamentTests.req(List.of(mine, "precon:" + p.get(0), "precon:" + p.get(1), "precon:" + p.get(2)), 1));
        LiveTests.check(!t.has("error") && t.get("decks").getAsInt() == 4 && t.get("standings").toString().contains("Random Goblins"), "a tournament keeps the deck: " + t);
        server.tournament.cancel();
        TournamentTests.waitEnd(server, 60);
        // Watch AI play it sends the file name as a plain string
        AppServer app = new AppServer(decks.toFile(), decks);
        var spec = new com.google.gson.JsonPrimitive(mine);
        LiveTests.check("Random Goblins".equals(app.resolveDeck(spec, true, new java.util.Random(1), "Your AI").getName()), "Watch AI play it: the picked deck");
        LiveTests.check(HouseRules.ownList(spec) && !Formats.isRandom(spec), "house rules and the other formats see one of your decks");
        LiveTests.check(!HouseRules.ownList(new com.google.gson.JsonPrimitive("random:UG")) && Formats.isRandom(new com.google.gson.JsonPrimitive("random:UG")), "random:UG is still random");
    }

    private static java.util.Set<Thread> gameThreads() {
        java.util.Set<Thread> out = new java.util.HashSet<>();
        for (Thread t : Thread.getAllStackTraces().keySet()) if (t.getName().startsWith("Game-live") && t.isAlive()) out.add(t);
        return out;
    }

    static void cancelledGamesStop() throws Exception {
        List<String> p = LiveGame.preconNames();
        // another game going on, as a real game on the table would be
        List<LiveGame.Seat> other = new ArrayList<>();
        for (int i = 0; i < 4; i++) other.add(LiveGame.Seat.ai("Other " + i, forge.deck.io.DeckSerializer.fromFile(new java.io.File(LiveGame.PRECONS, p.get(20 + i) + ".dck"))));
        java.util.Set<Thread> before = gameThreads();
        var pool = java.util.concurrent.Executors.newSingleThreadExecutor();
        var otherGame = pool.submit(() -> LiveGame.play(null, other, 5, null, forge.game.GameType.Commander, 60, 600, new Shortcuts.Options(false, false, 1, false)));
        for (int i = 0; i < 100 && gameThreads().equals(before); i++) Thread.sleep(100);
        java.util.Set<Thread> mineNot = gameThreads();   // the other game's thread (and older ones)
        TesterServer server = serverWith(Files.createTempDirectory("cancel-decks"), Files.createTempDirectory("cancel-results"));
        // a machine with 3 processors or fewer plays one game of a run at a time (a Mac at GitHub): then that one is cancelled
        int games = Math.min(2, TesterServer.maxGameThreads());
        if (games < 2) System.out.println("  this machine plays one game at a time: tested with one instead of two");
        try {
        JsonObject r = server.run(JsonParser.parseString("{\"deck\":\"precon:" + p.get(3) + "\",\"opponents\":[\"random\",\"random\",\"random\"],"
                + "\"games\":20,\"threads\":2,\"maxRounds\":0,\"quiet\":true,\"source\":\"test\"}").getAsJsonObject());
        LiveTests.check(!r.has("error"), "the run starts: " + r);
        java.util.Set<Thread> tester = java.util.Set.of();
        for (int i = 0; i < 300 && tester.size() < games; i++) { Thread.sleep(100); tester = gameThreads(); tester.removeAll(mineNot); }
        LiveTests.check(tester.size() >= games, games + " of the run's games being played: " + tester.size());
        Thread.sleep(1500);
        tester = gameThreads();
        tester.removeAll(mineNot);
        boolean otherGoing = !otherGame.isDone();
        server.cancel();
        LiveTests.check(tester.size() >= games && otherGoing, "at the cancel " + tester.size() + " of the run's games and the other game were being played");
        waitDone(server, 30);
        long t0 = System.currentTimeMillis();
        while (tester.stream().anyMatch(Thread::isAlive) && System.currentTimeMillis() - t0 < 60_000) Thread.sleep(200);
        long left = gameThreads().stream().filter(t -> !mineNot.contains(t)).count();
        System.out.println("  the cancelled games were gone " + (System.currentTimeMillis() - t0) + " ms after 'cancelled'; still playing: " + left);
        LiveTests.check(left == 0, "a cancelled run's games stop playing: " + left + " still going after 60 s");
        JsonObject o = otherGame.get(600, java.util.concurrent.TimeUnit.SECONDS);
        LiveTests.check(!o.has("timedOut") && (o.get("turnCapReached").getAsBoolean() || !o.get("winner").isJsonNull()), "the other game went on to its own end: turns " + o.get("turns") + ", winner " + o.get("winner"));
        } finally {
            server.stopTestForExit();   // after a failed check: 20 games without a turn limit went on behind all later tests, with the console off
            pool.shutdownNow();
        }
    }

    static void aiVsAiLiveRun() throws Exception {
        Path decks = Files.createTempDirectory("aivai-live");
        Files.copy(LiveTests.bridge.resolve("../my-decks/example-mutant-menace.txt"), decks.resolve("example-mutant-menace.txt"));
        Path results = Files.createTempDirectory("aivai-live-results");
        TesterServer server = serverWith(decks, results);
        String precon = LiveGame.preconNames().stream().filter(n -> n.contains("Fantastic Four")).findFirst().orElse(LiveGame.preconNames().get(0));
        JsonObject req = JsonParser.parseString("{\"deck\":\"precon:" + precon + "\",\"opponents\":[\"example-mutant-menace.txt\",\"random\",\"example-mutant-menace.txt\"],"
                + "\"format\":\"commander\",\"games\":2,\"threads\":2,\"maxRounds\":6,\"seed\":7,\"quiet\":true,\"source\":\"test\"}").getAsJsonObject();
        JsonObject r = server.run(req);
        LiveTests.check(!r.has("error"), "the run starts with your deck in two opponent seats: " + r);
        JsonObject st = waitDone(server, 600);
        LiveTests.check("done".equals(st.get("status").getAsString()), "the run finishes: " + st.get("status") + " " + st.get("error"));
        JsonObject s = st.getAsJsonObject("summary");
        var seats = s.getAsJsonArray("seats");
        int games = s.get("games").getAsInt();
        System.out.println("  " + games + " games; standings " + seats);
        LiveTests.check(games == 2 && seats.size() == 4, "2 games, 4 standings rows");
        for (JsonElement e : seats) {
            JsonObject o = e.getAsJsonObject();
            LiveTests.check(o.get("wins").getAsInt() + o.get("losses").getAsInt() + o.get("draws").getAsInt() == games, "seat row adds up: " + o);
        }
        String yours = seats.get(1).getAsJsonObject().get("deck").getAsString();
        LiveTests.check(yours.equals(seats.get(3).getAsJsonObject().get("deck").getAsString()) && !seats.get(1).getAsJsonObject().get("varied").getAsBoolean(),
                "seats 2 and 4 both play your deck (a mirror): " + yours);
        LiveTests.check(seats.get(0).getAsJsonObject().get("deck").getAsString().equals(precon), "seat 1 is the chosen precon");
        JsonObject h = server.testHistory(null);
        LiveTests.check(h.getAsJsonArray("runs").size() == 1 && h.getAsJsonArray("runs").get(0).getAsJsonObject().getAsJsonArray("seats").size() == 4,
                "the run is in Past runs with its standings");
    }
}
