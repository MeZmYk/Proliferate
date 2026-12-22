// mtg-ar bridge tests. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import forge.deck.Deck;
import forge.deck.DeckSection;
import forge.item.PaperCard;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 0.3.3, the "decks" rows of the checklist (docs/checklist-0.3.3/RESULT-decks.md). Registered in LiveTests.
 *   decksImportNotes   A-154, A-163: cards after "Maybeboard" / "Creatures (2)" are counted and said; "Counterspell (10)" is a
 *                      heading between counted lines, still a card in a list without counts
 *   decksImportLines   A-149, A-158, A-169: "1 (M21) 15" is reported; pasted .dck text plays; "1996 World Champion" is a card
 *   decksPrintings     B-180: "(MH2) 267" is that Counterspell, through import, the plan's text and import again
 *   decksDrawMoment    B-109: only the players who went out in the last moment share the draw
 *   decksReplay        B-107: a failed game is tried once more with another seed; the pod says so
 *   decksSaveSoFar     B-121: the partial report: how it is marked, never listed while the test runs, "unfinished" after a crash,
 *                      replaced (not doubled) by the finished one
 *   decksSaveLive      B-121 with real games: 12 short games, the folder copied after 10 = the crash; then the finished run; a cancel
 *   decksOldGames      B-154: games stored without a commander are not shown by name alone for a deck that has one
 *   decksOathbreaker   F-84: "Oathbreaker" / "Signature Spell" headings; the cards Signature Spells and Signature Slam stay cards
 *   decksUnusedSections D-18: Attractions, stickers, Contraptions, planes and schemes left out are said (pasted or a .dck file); tokens not
 *   decksUnusedSaved   D-18: a .dck with Attractions opened and saved unchanged: the .dck stays byte for byte, the .txt copy has them all
 *   decksUnusedOptimized D-18: Deck Lab's new list keeps the Attractions, stickers ... line for line, and judges the deck as without them
 *   decksCompanion     CO-7: a companion the deck can't have is an issue under "Companion", only a note under "Sideboard"
 *   decksDckForms      a .dck with a byte order mark, as UTF-16 or ANSI, or with "[Metadata]", "[MAIN]": the same deck everywhere, and it plays
 *   decksDckSame       every .dck Forge brings: the same sections line for line as Forge's own reader; the precons card for card
 *   decksNotText       a picture renamed to .txt / .dck, or pasted: the same clear message everywhere, never a server error
 *   decksReportLink    E-9: Past runs gives the report's address when the file is there, and that address answers over HTTP, also for
 *                      odd folder names; env OLD_RUNS=folder adds runs written by older versions
 *   decksImportDump    only when named, needs env IMPORT_DUMP=file: what every sample list, precon and (env IMPORT_DECKS=folder)
 *                      deck file imports as, to compare two versions of the importer line by line
 */
final class Decks033Tests {
    private Decks033Tests() {}

    /** One import as text: ok, each section's cards (name, set, count), problems and legality. Not the art inside a set. */
    static String shape(DeckImport.Result r) {
        StringBuilder b = new StringBuilder("ok=" + r.ok() + " legality=" + r.legality() + " problems=" + r.problems() + "\n");
        Deck d = r.parsed();
        if (d != null) for (DeckSection s : DeckSection.values()) {
            if (!d.has(s)) continue;
            Map<String, Integer> m = new TreeMap<>();
            for (Map.Entry<PaperCard, Integer> e : d.get(s)) m.merge(e.getKey().getName() + "|" + e.getKey().getEdition(), e.getValue(), Integer::sum);
            b.append("  ").append(s).append(' ').append(m).append('\n');
        }
        return b.toString();
    }

    static void importDump() throws Exception {
        StringBuilder out = new StringBuilder();
        ImportAuditFormats.CASES.clear();
        ImportAuditFormats.cases();
        for (ImportAuditFormats.Case c : ImportAuditFormats.CASES)
            out.append("== ").append(c.id()).append('\n').append(shape(DeckImport.parse("t", c.text(), !c.fmt().equals("constructed"))));
        for (String n : LiveGame.preconNames()) {   // every precon as "1 Name (SET) number", under three kinds of headings
            Deck d = DeckImport.read(LiveGame.precon(n), true).parsed();
            StringBuilder t = new StringBuilder("Commander\n");
            for (Map.Entry<PaperCard, Integer> e : d.get(DeckSection.Commander)) t.append(line(e)).append('\n');
            t.append("\nCreatures (3)\n");
            for (Map.Entry<PaperCard, Integer> e : d.getMain()) t.append(line(e)).append('\n');
            t.append("\nSideboard\n1 Sol Ring\n");
            out.append("== ").append(n).append('\n').append(shape(DeckImport.parse("t", t.toString(), true)));
            out.append("== plain ").append(n).append('\n').append(shape(DeckImport.parse("t", DeckImport.toText(d), true)));
        }
        String dir = System.getenv("IMPORT_DECKS");
        File[] fs = dir == null ? null : new File(dir).listFiles(f -> f.isFile() && f.getName().matches("(?i).*\\.(txt|dck|dec)"));
        if (fs != null) {
            java.util.Arrays.sort(fs);
            for (File f : fs) for (boolean cmd : new boolean[] {true, false}) out.append("== file ").append(f.getName()).append(' ').append(cmd).append('\n').append(shape(DeckImport.read(f, cmd)));
        }
        Files.writeString(Path.of(System.getenv("IMPORT_DUMP")), out.toString());
        System.out.println("  " + out.toString().split("\n== ").length + " imports written");
    }

    private static void check(boolean ok, String what) { LiveTests.check(ok, what); }
    private static DeckImport.Result read(String text) { return DeckImport.parse("t", text, true); }
    private static int main(DeckImport.Result r) { return r.parsed().getMain().countAll(); }
    private static final String ATRAXA = "Commander\n1 Atraxa, Praetors' Voice\n";

    static void importNotes() {
        // a maybeboard on top, then the deck under type headings: the cards are still left out, now it is said, with the way out
        String top = ATRAXA + "\nMaybeboard\n1 Rhystic Study\n\nCreatures (2)\n1 Llanowar Elves\n1 Birds of Paradise\n\nLands (97)\n97 Forest\n";
        DeckImport.Result r = read(top);
        System.out.println("  " + r.notes());
        check(r.notes().size() == 1 && r.notes().get(0).startsWith("100 cards under \"Maybeboard\" are not in the deck, including everything from \"Creatures (2)\" (line 7) on.")
                && r.notes().get(0).contains("a line that says Deck"), "100 cards left out are said: " + r.notes());
        DeckImport.Result fixed = read(top.replace("Creatures (2)", "Deck\nCreatures (2)"));
        check(fixed.ok() && main(fixed) == 99 && fixed.notes().equals(List.of("1 card under \"Maybeboard\" is not in the deck.")), "with the Deck line all 99 are in: " + main(fixed) + " " + fixed.notes());
        DeckImport.Result slash = read(ATRAXA + "Deck\n98 Forest\nConsidering\n2 Rhystic Study\n// Ramp\nSol Ring x3\n");
        check(slash.notes().size() == 1 && slash.notes().get(0).startsWith("5 cards under \"Considering\"") && slash.notes().get(0).contains("\"Ramp\" (line 7)"), "a // heading, and counts after the name: " + slash.notes());
        DeckImport.Result side = read(ATRAXA + "Deck\n60 Forest\nSideboard\n1 Naturalize\nCreatures (38)\n38 Llanowar Elves\n");
        check(side.notes().size() == 1 && side.notes().get(0).startsWith("39 cards under \"Sideboard\" are not in the deck"), "after a Sideboard heading too: " + side.notes());
        DeckImport.Result plain = read(ATRAXA + "Deck\n99 Forest\nSideboard\n1 Naturalize\nTokens\n1 Elf Warrior\n");
        check(plain.ok() && plain.notes().isEmpty(), "an ordinary sideboard or token section says nothing: " + plain.notes());
        JsonObject req = new JsonObject();
        req.addProperty("text", top);
        check(TesterServer.check(req).getAsJsonArray("notes").size() == 1, "the check answer carries the notes");
        req.addProperty("text", ATRAXA + "Deck\n99 Forest\n");
        check(!TesterServer.check(req).has("notes"), "and none for a plain list");

        // a group named like a card
        DeckImport.Result g = read(ATRAXA + "Counterspell (3)\n1 Counterspell\n1 Mana Drain\n1 Negate\nLands (96)\n96 Forest\n");
        check(g.ok() && main(g) == 99 && g.parsed().getMain().countByName("Counterspell") == 1, "\"Counterspell (3)\" is a heading: " + main(g));
        check(g.notes().size() == 1 && g.notes().get(0).equals("Line 3: \"Counterspell (3)\" is read as a heading, not as a card. For 3 copies, write \"3 Counterspell\"."), "and it is said: " + g.notes());
        for (String n : List.of("Counterspell (1)", "Forest (3)")) {
            DeckImport.Result one = read(ATRAXA + "Deck\n" + n + "\n98 Forest\n");
            check(!one.ok() && one.notes().isEmpty() && one.problems().toString().contains(n), n + " is reported, as before: " + one.problems() + one.notes());
        }
        DeckImport.Result bare = read("Commander\nAtraxa, Praetors' Voice (12)\nDeck\nSol Ring (263)\nCounterspell (10)\n");
        check(main(bare) == 2 && bare.parsed().getCommanders().size() == 1, "a list without counts keeps its cards: " + main(bare));
        DeckImport.Result cmd = read("Commander\nAtraxa, Praetors' Voice (12)\nDeck\n99 Forest\n");
        check(cmd.ok() && cmd.parsed().getCommanders().size() == 1, "the commander's own line stays the commander");
        DeckImport.Result basic = read(ATRAXA + "Deck\n98 Swamp\nForest (10)\n");
        check(basic.ok() && main(basic) == 99 && basic.notes().toString().contains("read as 1 Forest. For 10 copies, write \"10 Forest\""), "a basic land is read as before, with a note: " + basic.notes());
    }

    static void importLines() {
        DeckImport.Result lost = read(ATRAXA + "Deck\n98 Forest\n1 (M21) 15\n");
        check(!lost.ok() && lost.problems().equals(List.of("unknown card: \"(M21) 15\" - line 5 has a number but no card name")), "a count without a name is reported: " + lost.problems());
        JsonObject l = lost.lines().get(lost.lines().size() - 1).getAsJsonObject();
        check(l.get("line").getAsInt() == 5 && !l.get("ok").getAsBoolean() && l.has("suggestions") && l.get("note").getAsString().contains("no card name"), "with its line, for the editor's own fix buttons: " + l);
        check(read(ATRAXA + "Deck\n99 Forest\n1 <b>\n").ok(), "a leftover web tag still isn't an error");

        String head = "[metadata]\nName=Test\nComment=Made = with care\nDeck Type=Constructed\nMy Own Key=1\n";
        DeckImport.Result dck = read(head + "[Commander]\n1 Atraxa, Praetors' Voice|ONE\n[Main]\n1 Counterspell|MH2|[308]\n1 Murktide Regent|MH2|1\n97 Forest\n[Sideboard]\n1 Naturalize\n[Schemes]\n1 All in Good Time\n");
        check(dck.ok() && dck.notes().equals(List.of("1 card under \"Schemes\" is not in the deck. An Archenemy game picks its own schemes.")) && main(dck) == 99 && dck.parsed().get(DeckSection.Sideboard).countAll() == 1 && dck.parsed().getCommanders().size() == 1,
                "pasted .dck text plays: " + dck.problems() + " " + main(dck) + " " + dck.notes());
        PaperCard c = dck.parsed().getMain().toFlatList().stream().filter(x -> x.getName().equals("Counterspell")).findFirst().orElseThrow();
        check(c.getEdition().equals("MH2") && c.getCollectorNumber().equals("308"), "with the printing it names: " + c.getEdition() + " " + c.getCollectorNumber());
        check(read("Name=Test\n" + ATRAXA + "Deck\n99 Forest\n").ok(), "also without the [metadata] line");
        check(!read(ATRAXA + "Deck\n98 Forest\nTest=1\n").ok(), "elsewhere an odd line is still reported");

        for (String n : List.of("1996 World Champion", "1 1996 World Champion", "1996 World Champion x1", "1996 World Champion *F*")) {
            DeckImport.Result w = read(ATRAXA + "Deck\n" + n + "\n98 Forest\n");
            check(w.problems().isEmpty() && w.parsed().getMain().countByName("1996 World Champion") == 1 && main(w) == 99, n + ": " + w.problems());
        }
        check(read(ATRAXA + "Deck\n1996 Forest\n").problems().toString().contains("1996 copies is more than any deck can hold"), "1996 Forest is still a count");
    }

    private static PaperCard first(Deck d, String name) { return d.getMain().toFlatList().stream().filter(c -> c.getName().equals(name)).findFirst().orElseThrow(); }

    static void printings() {
        for (String typed : List.of("1 Counterspell (MH2) %s", "1 [MH2#%s] Counterspell", "1 Counterspell (mh2) %s *F*"))
            for (String num : List.of("267", "308")) {
                DeckImport.Result r = read(ATRAXA + "Deck\n" + String.format(typed, num) + "\n98 Forest\n");
                PaperCard c = first(r.parsed(), "Counterspell");
                check(r.ok() && c.getEdition().equals("MH2") && c.getCollectorNumber().equals(num), typed + " " + num + " -> " + c.getEdition() + " " + c.getCollectorNumber());
                // the plan's text and back: the same printing
                String text = OptimizerPlan.text(r.parsed());
                PaperCard again = first(read(text).parsed(), "Counterspell");
                check(again.getEdition().equals("MH2") && again.getCollectorNumber().equals(num), "through the plan's text: " + text.lines().filter(x -> x.contains("Counterspell")).toList());
            }
        PaperCard bySet = DeckImport.find("Counterspell", "MH2", false);
        for (String odd : List.of("9999", "*", "267x")) check(DeckImport.find("Counterspell", "MH2", odd, false).equals(bySet), "a number the set doesn't have: what the set gives (" + odd + ")");
        PaperCard noSet = DeckImport.find("Counterspell", null, false);
        check(DeckImport.find("Counterspell", "ZZZ", "308", false).equals(noSet), "an unknown set: the usual printing");
        // every precon through the plan's text: the same cards and the same printings, wherever a set code can say it
        int cards = 0, off = 0;
        List<String> which = new ArrayList<>();
        for (String n : LiveGame.preconNames()) {
            Deck d = DeckImport.read(LiveGame.precon(n), true).parsed();
            Deck back = read(OptimizerPlan.text(d)).parsed();
            check(names(d).equals(names(back)), n + ": the same cards");
            for (Map.Entry<PaperCard, Integer> e : d.getMain()) {
                cards++;
                if (back.getMain().count(e.getKey()) == 0) { off++; if (which.size() < 8) which.add(e.getKey().getName() + "|" + e.getKey().getEdition() + "|" + e.getKey().getCollectorNumber()); }
            }
        }
        System.out.println("  precon lines " + cards + ", another printing after the round trip " + off + " " + which);
        check(off * 100 <= cards, "nearly every printing survives: " + off + " of " + cards);
    }

    private static Map<String, Integer> names(Deck d) {
        Map<String, Integer> m = new TreeMap<>();
        for (DeckSection s : DeckSection.values()) if (d.has(s)) for (Map.Entry<PaperCard, Integer> e : d.get(s)) m.merge(s + " " + e.getKey().getName(), e.getValue(), Integer::sum);
        return m;
    }

    private static final List<String> DECKS = List.of("Mine", "B", "C", "D");

    private static DeckTester.GameRecord game(int n, int winner, String error, Integer[] lost, List<Boolean> drew) {
        return new DeckTester.GameRecord(n, n, DECKS, winner, 40, false, Arrays.asList("combat damage", "combat damage", "combat damage", "combat damage"),
                Arrays.asList(lost), List.of("Sol Ring"), error, new JsonObject(), "", 1.0, false, false, null, drew);
    }

    static void drawMoment() {
        // B dies to the first Earthquake of turn 40, the other three to the second one
        Integer[] all = { 40, 40, 40, 40 };
        DeckTester.GameRecord g = game(1, -1, null, all, List.of(true, false, true, true));
        check(Report.drew(g, 0) && !Report.drew(g, 1) && Report.drew(g, 2) && Report.drew(g, 3), "only the last three drew");
        DeckTester.GameRecord old = game(1, -1, null, all, null);
        check(Report.drew(old, 1), "a record without the flag: by the turn, as before");
        DeckTester.GameRecord cap = game(1, -1, null, new Integer[] { null, 40, null, null }, List.of(false, false, false, false));
        check(Report.drew(cap, 0) && !Report.drew(cap, 1), "still in at the turn limit = a draw, out before it = a loss");
        check(!Report.drew(game(1, 0, null, new Integer[] { null, 40, 40, 40 }, List.of(false, false, false, false)), 1), "somebody won: no draw");
    }

    static void replay() {
        Integer[] none = { null, null, null, null };
        DeckTester.GameRecord bad = game(3, -1, "boom", none, null), good = game(3, 1, null, none, null);
        long[] seed = { 0 };
        check(DeckTester.orReplay(bad, s -> { seed[0] = s; return good; }) == good && seed[0] == 3 + DeckTester.REPLAY_SEED, "a failed game is played again with another seed");
        check(DeckTester.orReplay(bad, s -> game(3, -1, "again", none, null)) == bad, "failed twice: the first failure stays");
        check(DeckTester.orReplay(bad, s -> null) == bad, "cancelled meanwhile: nothing changes");
        check(DeckTester.orReplay(good, s -> { throw new AssertionError("a good game is never replayed"); }) == good, "a good game stays");
    }

    private static List<DeckTester.GameRecord> games(int n) {
        List<DeckTester.GameRecord> l = new ArrayList<>();
        for (int i = n; i >= 1; i--) l.add(game(i, i % 4, null, new Integer[] { null, 20, 30, 40 }, null));   // out of order, as threads finish
        return l;
    }

    private static JsonObject json(Path p) throws Exception { return JsonParser.parseString(Files.readString(p)).getAsJsonObject(); }
    private static List<String> dirs(Path results) throws Exception { try (var f = Files.list(results)) { return f.map(x -> x.getFileName().toString()).sorted().toList(); } }
    private static TesterServer server(Path results) throws Exception {
        Path decks = Files.createTempDirectory("decks033-decks");
        return AiVsAiTests.serverWith(decks, results);
    }

    static void saveSoFar() throws Exception {
        Path results = Files.createTempDirectory("decks033-sofar");
        DeckTester.Config cfg = new DeckTester.Config();
        cfg.seats.addAll(List.of("mine.txt", "b.txt", "c.txt", "d.txt"));
        cfg.results = results.toString();
        cfg.games = 40;
        cfg.source = "test";
        DeckTester.Progress p = new DeckTester.Progress();
        DeckTester t = new DeckTester(cfg, p);
        t.saveSoFar(games(20));
        t.saveSoFar(games(10));   // the slower thread's shorter list comes late
        check(dirs(results).size() == 1, "one folder: " + dirs(results));
        Path dir = results.resolve(dirs(results).get(0));
        JsonObject s = json(dir.resolve("summary.json"));
        check(s.get("games").getAsInt() == 20, "the longer list stays: " + s.get("games"));
        check(s.get("partial").getAsBoolean() && s.get("gamesPlanned").getAsInt() == 40 && "running".equals(s.get("status").getAsString()) && s.has("savedAt") && !s.has("finishedAt"), "marked as not finished in every way");
        check(new File(p.savedDir).equals(dir.toFile().getAbsoluteFile()) && p.resultsDir == null && p.summary == null, "the page never gets it as a result");
        check(Files.readAllLines(dir.resolve("games.csv")).size() == 21 && Files.readAllLines(dir.resolve("games.csv")).get(1).startsWith("1,"), "games.csv has the 20 games, in order");
        try (var f = Files.list(dir)) { check(f.count() == 2, "only those two files"); }
        // the app after a crash: a new server that runs nothing
        JsonArray runs = server(results).testHistory(null).getAsJsonArray("runs");
        check(runs.size() == 1, "Past runs lists it");
        JsonObject r = runs.get(0).getAsJsonObject();
        check("unfinished".equals(r.get("status").getAsString()) && r.get("partial").getAsBoolean() && r.get("gamesPlanned").getAsInt() == 40 && r.get("when").equals(s.get("savedAt")), "as unfinished: " + r);
        check("unfinished".equals(server(results).testHistory(r.get("id").getAsString()).get("status").getAsString()), "opened by id too");
        check(Tournament.estimateBasis(results.toFile()).get("fromRuns").getAsInt() == 0, "it does not count for the time estimate");
        // the finished report goes over it
        List<DeckTester.GameRecord> all = games(40);
        all.sort((a, b) -> Integer.compare(a.game(), b.game()));
        JsonObject end = Report.write(cfg, all, 1000, false, dir.toFile(), false);
        JsonObject saved = json(dir.resolve("summary.json"));
        check(dirs(results).size() == 1 && saved.equals(JsonParser.parseString(DeckTester.GSON.toJson(end))) && saved.get("games").getAsInt() == 40 && !saved.has("partial") && !saved.has("status") && !saved.has("savedAt") && saved.has("finishedAt"), "one finished run, no trace of the partial one");
        JsonObject fresh = Report.write(cfg, all, 1000);
        for (String k : List.of("resultsDir", "finishedAt")) { fresh.remove(k); end.remove(k); }
        check(fresh.equals(end), "the same numbers as a run that never saved in between");
        // a crash while a file was written: the temp file does not make the folder "changed by the user" (it would never be tidied away)
        for (String n : dirs(results)) Files.writeString(results.resolve(n).resolve("summary.json.tmp"), "{");
        check(Report.prune(results.toFile(), 1, null) == 1 && dirs(results).size() == 1, "old folders with a leftover temp file are still tidied");
    }

    private static JsonObject start(TesterServer server, String precon, int games) {
        JsonObject r = server.run(JsonParser.parseString("{\"deck\":\"precon:" + precon + "\",\"opponents\":[\"precon:" + precon + "\"],\"format\":\"commander\",\"games\":" + games
                + ",\"threads\":2,\"maxRounds\":2,\"seed\":7,\"quiet\":true,\"source\":\"test\"}").getAsJsonObject());
        check(!r.has("error"), "the run starts: " + r);
        return r;
    }

    /** Waits until the running test has saved n games; returns its folder. */
    private static Path waitSaved(TesterServer server, Path results, int n) throws Exception {
        for (int i = 0; i < 6000; i++) {
            check(!"done".equals(server.status().get("status").getAsString()), "saved before the run ends");
            for (String d : dirs(results)) {
                Path f = results.resolve(d).resolve("summary.json");
                if (Files.isRegularFile(f)) try { if (json(f).get("games").getAsInt() >= n) return results.resolve(d); } catch (RuntimeException | java.io.IOException e) { /* being replaced */ }
            }
            Thread.sleep(50);
        }
        throw new AssertionError("nothing saved");
    }

    static void saveLive() throws Exception {
        CurveStats.setDir(null);
        Path results = Files.createTempDirectory("decks033-live"), crashed = Files.createTempDirectory("decks033-crashed");
        TesterServer server = server(results);
        start(server, "Mutant Menace", 14);
        Path dir = waitSaved(server, results, 10);
        Path copy = Files.createDirectory(crashed.resolve(dir.getFileName()));   // the disk as a power cut would leave it
        for (String f : List.of("summary.json", "games.csv")) Files.copy(dir.resolve(f), copy.resolve(f));
        boolean running = "running".equals(server.status().get("status").getAsString());
        int listed = server.testHistory(null).getAsJsonArray("runs").size();
        if (running && "running".equals(server.status().get("status").getAsString())) check(listed == 0, "a running test is not in Past runs yet");
        JsonObject st = AiVsAiTests.waitDone(server, 600);
        check("done".equals(st.get("status").getAsString()), "the run finishes: " + st);
        JsonObject s = json(dir.resolve("summary.json"));
        check(dirs(results).size() == 1 && s.get("games").getAsInt() == 14 && !s.has("partial") && !s.has("status") && Files.isRegularFile(dir.resolve("report.html")), "one folder with the finished run: " + dirs(results));
        check(server.testHistory(null).getAsJsonArray("runs").size() == 1, "listed once");
        check(st.get("folder").getAsString().equals(dir.toFile().getAbsolutePath()), "the page opens that folder");
        JsonObject lost = server(crashed).testHistory(null).getAsJsonArray("runs").get(0).getAsJsonObject();
        System.out.println("  after the crash: " + lost.get("games") + " of " + lost.get("gamesPlanned") + " games, " + lost.get("status"));
        check(lost.get("games").getAsInt() == 10 && "unfinished".equals(lost.get("status").getAsString()), "the crash kept 10 of 14 games: " + lost);

        // a cancel after the first save: one folder, stopped early, nothing marked as running
        Path r2 = Files.createTempDirectory("decks033-cancel");
        TesterServer s2 = server(r2);
        start(s2, "Mutant Menace", 60);
        Path d2 = waitSaved(s2, r2, 10);
        s2.cancel();
        JsonObject c = AiVsAiTests.waitDone(s2, 60);
        JsonObject cs = json(d2.resolve("summary.json"));
        System.out.println("  cancelled after " + cs.get("games") + " of " + cs.get("gamesPlanned"));
        check("cancelled".equals(c.get("status").getAsString()) && dirs(r2).size() == 1 && cs.get("partial").getAsBoolean() && !cs.has("status") && cs.has("finishedAt")
                && cs.get("games").getAsInt() >= 10 && cs.get("games").equals(c.getAsJsonObject("summary").get("games")), "a cancelled run: one folder, stopped early: " + dirs(r2) + " " + cs.get("games"));
        try (var f = Files.list(d2)) { check(f.noneMatch(x -> x.toString().endsWith(".tmp")), "no temp files left"); }
    }

    static void oldGames() throws Exception {
        try {
            Path dir = Files.createTempDirectory("decks033-curve");
            CurveStats.setDir(dir);
            Deck krenko = read("Commander\n1 Krenko, Mob Boss\nDeck\n99 Mountain\n").parsed(), other = read("Commander\n1 Atraxa, Praetors' Voice\nDeck\n99 Forest\n").parsed();
            Deck sixty = DeckImport.parse("t", "60 Mountain\n", false).parsed(), sixty2 = DeckImport.parse("t", "59 Mountain\n1 Shock\n", false).parsed();
            for (Deck d : List.of(krenko, other)) d.setName("Friday deck");
            for (Deck d : List.of(sixty, sixty2)) d.setName("Burn");
            JsonObject g = JsonParser.parseString("{\"fp\":2,\"avail\":[1,2,3,4,5,6],\"spent\":[0,2,3,4,5,6],\"held\":{},\"cmd\":4,\"turns\":8}").getAsJsonObject();
            CurveStats.store(krenko, "test", List.of(g, g, g));
            CurveStats.store(sixty, "test", List.of(g, g));
            // as 0.3.2 wrote them: no commanders on record
            Path f = dir.resolve("real-curve.json");
            JsonObject all = json(f);
            for (var e : all.getAsJsonObject("decks").entrySet()) e.getValue().getAsJsonObject().remove("commanders");
            Files.writeString(f, all.toString());
            CurveStats.setDir(dir);   // read again
            check(n(krenko) == 3 && !CurveStats.measured(krenko).get("olderList").getAsBoolean(), "the very same list still finds its old games");
            check(n(other) == 0, "another deck with the same name doesn't get them");
            check(n(sixty2) == 2 && CurveStats.measured(sixty2).get("olderList").getAsBoolean(), "a deck without a commander still finds its older version by name");
        } finally {
            CurveStats.setDir(null);
        }
    }

    private static List<String> commanders(DeckImport.Result r) { return r.parsed().getCommanders().stream().map(PaperCard::getName).sorted().toList(); }

    static void oathbreaker() {
        List<String> pair = List.of("Brainstorm", "Jace, the Mind Sculptor");
        for (String[] h : new String[][] {{"Oathbreaker", "Signature Spell"}, {"Oathbreaker:", "Signature Spell:"}, {"Oathbreaker (1)", "Signature Spell (1)"},
                {"// OATHBREAKER", "// Signature spell"}, {"[Oathbreaker]", "[Signature Spell]"}, {"Oathbreakers: (1)", "Signature Spells (1)"}, {"Oathbreaker", "Signature Spells"}}) {
            for (String gap : List.of("", "\n")) {
                DeckImport.Result r = DeckImport.parse("t", h[0] + "\n1 Jace, the Mind Sculptor\n" + gap + h[1] + "\n1 Brainstorm\n" + gap + "Deck\n58 Island\n", true);
                check(r.problems().stream().noneMatch(p -> p.contains("unknown card")), h[0] + ": " + r.problems());
                check(commanders(r).equals(pair) && main(r) == 58, h[0] + " / " + h[1] + ": " + commanders(r) + " " + main(r));
            }
        }
        JsonObject req = new JsonObject();
        req.addProperty("format", "oathbreaker");
        req.addProperty("text", "Oathbreaker\n1 Jace, the Mind Sculptor\n\nSignature Spell\n1 Brainstorm\n\nDeck\n58 Island\n");
        JsonObject c = TesterServer.check(req);
        check(c.get("ok").getAsBoolean() && c.getAsJsonArray("commanders").size() == 2 && c.getAsJsonArray("problems").isEmpty(), "the editor's check: " + c);
        // cards whose names begin like that
        DeckImport.Result cards = read(ATRAXA + "Deck\n1 Signature Slam\n1 Signature Spells\nSignature Slam\n96 Forest\n");
        check(cards.lines().toString().contains("\"Signature Slam\"") && main(cards) == 99 && commanders(cards).size() == 1, "cards stay cards: " + cards.problems() + main(cards));
        DeckImport.Result bare = read("Signature Spells\nSignature Slam\nSol Ring\n");
        check(main(bare) == 3, "a list without counts: " + bare.problems() + main(bare));
    }

    static void unusedSections() throws Exception {
        String deck = ATRAXA + "\nDeck\n1 Sol Ring\n98 Forest\n";
        String two = "2 cards under \"Attractions\" are not in the deck. Proliferate can't play Attractions yet.";
        for (String h : List.of("Attractions", "Attractions:", "Attractions (2)", "// Attractions", "[Attractions]")) {
            DeckImport.Result r = read(deck + "\n" + h + "\n1 Balloon Stand\n1 Bumper Cars\n");
            check(r.ok() && main(r) == 99 && r.notes().equals(List.of(two)), h + ": " + r.notes());
        }
        JsonObject req = new JsonObject();
        req.addProperty("text", deck + "\nAttractions\n1 Balloon Stand\n1 Bumper Cars\n");
        check(TesterServer.check(req).getAsJsonArray("notes").get(0).getAsString().equals(two), "the deck check carries it");
        DeckImport.Result all = read(deck + "Attractions\n1 Balloon Stand\n\nStickers\n1 Ancestral Hot Dog Minotaur\n1 Carnival Elephant Meteor\n\nContraptions\n3 Boomflinger\n\nTokens\n1 Elf Warrior\n");
        check(all.ok() && all.notes().equals(List.of("1 card under \"Attractions\" is not in the deck. Proliferate can't play Attractions yet.",
                "2 cards under \"Stickers\" are not in the deck. Proliferate can't play stickers yet.",
                "3 cards under \"Contraptions\" are not in the deck. Proliferate can't play Contraptions yet.")), "each section, and nothing about tokens: " + all.notes());
        DeckImport.Result none = read(deck + "Attractions\n\nTokens\n1 Elf Warrior\n");
        check(none.notes().isEmpty(), "an empty section and tokens say nothing: " + none.notes());
        // Forge's own .dck: as a file, and its text pasted
        String dck = "[metadata]\nName=Fair\n[Commander]\n1 Atraxa, Praetors' Voice\n[Main]\n1 Sol Ring\n98 Forest\n[Attractions]\n1 Balloon Stand\n1 Bumper Cars\n[Planes]\n1 Academy at Tolaria West\n[Schemes]\n2 All in Good Time\n";
        Path dir = Files.createTempDirectory("decks033-dck");
        Files.writeString(dir.resolve("Fair.dck"), dck);
        List<String> want = List.of("1 card under \"Planes\" is not in the deck. A Planechase game picks its own planes.",
                "2 cards under \"Schemes\" are not in the deck. An Archenemy game picks its own schemes.", two);
        DeckImport.Result file = DeckImport.read(dir.resolve("Fair.dck").toFile(), true), pasted = read(dck);
        check(file.ok() && main(file) == 99 && file.notes().stream().sorted().toList().equals(want.stream().sorted().toList()), "the .dck file: " + file.notes());
        check(pasted.ok() && main(pasted) == 99 && pasted.notes().stream().sorted().toList().equals(want.stream().sorted().toList()), "its text pasted: " + pasted.notes());
        String text = AiVsAiTests.serverWith(dir, dir).deckFile("Fair.dck").get("text").getAsString();
        DeckImport.Result opened = read(text);
        check(opened.ok() && main(opened) == 99 && opened.notes().stream().sorted().toList().equals(want.stream().sorted().toList()), "opened in the editor: " + opened.notes() + "\n" + text);
        // not asked for, printed for the report: an Attraction typed into the main deck
        DeckImport.Result inMain = read(ATRAXA + "Deck\n1 Balloon Stand\n98 Forest\n");
        System.out.println("  an Attraction in the main deck: ok=" + inMain.ok() + " main=" + main(inMain) + " legality=" + inMain.legality() + " notes=" + inMain.notes());
    }

    static void unusedSaved() throws Exception {
        Path dir = Files.createTempDirectory("decks033-save");
        String dck = "[metadata]\nName=Fair\n[Commander]\n1 Atraxa, Praetors' Voice\n[Main]\n1 Sol Ring\n98 Forest\n[Sideboard]\n1 Naturalize\n[Attractions]\n1 Balloon Stand\n2 Bumper Cars\n[Planes]\n1 Academy at Tolaria West\n[Schemes]\n2 All in Good Time\n";
        Files.writeString(dir.resolve("Fair.dck"), dck);
        TesterServer t = TesterServer.forHost(dir.toFile(), Files.createTempDirectory("decks033-saveres").toFile(), page(), OnlineTests.freePort(), null, null);
        int port = OnlineTests.freePort();
        t.start(port);
        String text = t.deckFile("Fair.dck").get("text").getAsString();   // what the editor opens
        JsonObject q = new JsonObject();
        q.addProperty("name", "Fair");
        q.addProperty("text", text);
        var a = java.net.http.HttpClient.newHttpClient().send(java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:" + port + "/api/deck/save"))
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString(q.toString())).build(), java.net.http.HttpResponse.BodyHandlers.ofString());
        check(a.body().contains("Fair.txt"), "saved as a .txt beside it: " + a.body());
        check(Files.readString(dir.resolve("Fair.dck")).equals(dck), "the .dck itself is not touched");
        String saved = Files.readString(dir.resolve("Fair.txt"));
        for (String line : dck.split("\n")) if (line.matches("\\d+ .*")) check(saved.lines().filter(line::equals).count() == 1, "the copy has \"" + line + "\": " + saved);
        check(saved.contains("Attractions\n1 Balloon Stand\n2 Bumper Cars\n"), "under their heading: " + saved);
        check(DeckImport.read(dir.resolve("Fair.txt").toFile(), true).notes().stream().sorted().toList()
                .equals(DeckImport.read(dir.resolve("Fair.dck").toFile(), true).notes().stream().sorted().toList()), "and the copy says the same as the .dck");
        check(t.deckFile("Fair.txt").get("text").getAsString().equals(saved), "opened again: the same list");
        // the optimizer's list shows printings: one line too, and a picture the file names stays
        String sets = "[metadata]\nName=Sets\n[Commander]\n1 Atraxa, Praetors' Voice\n[Main]\n1 Sol Ring\n40 Forest\n30 Island|C16\n28 Plains|C16|2\n";
        Files.writeString(dir.resolve("Sets.dck"), sets);
        q = new JsonObject();
        q.addProperty("file", "Sets.dck");
        String list = OptimizerPlan.text(OptimizerApi.readDeck(q, dir.toFile()).deck());
        for (String n : List.of("Forest", "Island", "Plains")) check(list.lines().filter(l -> l.matches("\\d+ " + n + "( .*)?")).count() == 1, "one line for " + n + ": " + list);
        check(list.contains("\n40 Forest\n") && list.lines().anyMatch(l -> l.matches("30 Island \\(C16\\)( .*)?")), "no printing for Forest, the set for Island: " + list);
        check(list.contains("\n1 Sol Ring\n") && list.contains("\n1 Atraxa, Praetors' Voice\n"), "nor for the other cards without a set: " + list);
        PaperCard plains = DeckImport.read(dir.resolve("Sets.dck").toFile(), true).parsed().getMain().toFlatList().stream().filter(x -> x.getName().equals("Plains")).findFirst().orElseThrow(),
                again = read(list).parsed().getMain().toFlatList().stream().filter(x -> x.getName().equals("Plains")).findFirst().orElseThrow();
        check(plains.getEdition().equals("C16") && again.getEdition().equals("C16") && again.getCollectorNumber().equals(plains.getCollectorNumber()), "the Plains it names: " + plains.getCollectorNumber() + ", " + list);
        // a picture without a set, and one beside a foil's, stay as Forge read them; picture 1 is what Forge spreads over all of them
        for (String named : List.of("3 Forest|2", "2 Forest+|C16|2\n3 Forest|C16", "2 Forest|C16|3\n3 Forest|C16|1")) {
            Deck[] d = onePicture(named);
            check(d[1].getMain().countAll() >= 3 && printings(d[1]).equals(printings(d[0])), named + ": " + printings(d[0]) + " became " + printings(d[1]));
        }
        // a foil without a picture gets one printing too, and stays a foil
        java.util.Map<String, Integer> foils = printings(onePicture("1 Sol Ring+\n2 Forest+|C16\n3 Forest|C16")[1]);
        check(foils.size() == 3 && foils.entrySet().stream().allMatch(e -> e.getValue() == (e.getKey().startsWith("Sol Ring ") ? 1 : e.getKey().endsWith(" foil") ? 2 : 3)
                && (!e.getKey().startsWith("Sol Ring ") || e.getKey().endsWith(" foil"))), "one foil Sol Ring, 2 foil Forest, 3 Forest: " + foils);
        Deck first = onePicture("9 Forest|C16|1")[1];
        check(first.getMain().countDistinct() == 1 && first.getMain().countAll() == 9 && printings(first).toString().contains("Forest C16 "), "Forest|C16|1: " + printings(first));
        noHead(t, port, dir, sets.substring(sets.indexOf("[Commander]")));
        everyDck();
    }

    /** A .dck without [metadata]: the editor, a game, a deck test and every page of the Deck Lab say why it can't be read; as .txt it works. */
    private static void noHead(TesterServer t, int port, Path dir, String body) throws Exception {
        Files.writeString(dir.resolve("Bare.dck"), body);
        String why = DeckImport.NO_HEAD;
        JsonObject open = t.deckFile("Bare.dck");
        check(open.get("error").getAsString().equals("Bare.dck: " + why) && !open.has("text"), "the editor: " + open);
        check(DeckImport.read(dir.resolve("Bare.dck").toFile(), true).problems().equals(List.of(why)), "a game and a deck test");
        for (String path : List.of("/api/bracket", "/api/curve", "/api/curve/optimize", "/api/curve/optimize/plan")) {
            var a = java.net.http.HttpClient.newHttpClient().send(java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:" + port + path))
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofString("{\"file\":\"Bare.dck\"}")).build(), java.net.http.HttpResponse.BodyHandlers.ofString());
            check(JsonParser.parseString(a.body()).getAsJsonObject().get("error").getAsString().equals(why), path + ": " + a.body());
        }
        Files.writeString(dir.resolve("Bare2.txt"), body);
        DeckImport.Result txt = DeckImport.read(dir.resolve("Bare2.txt").toFile(), true);
        check(txt.ok() && main(txt) == 99, "with the ending .txt: " + txt.problems());
    }

    /** All a .dck says, as one text: its head, each printing in each section, the unused sections, problems. */
    private static String allOf(Deck d) {
        StringBuilder b = new StringBuilder("Name=" + d.getName() + " Comment=" + d.getComment() + " Type=" + d.getDeckFormat() + " Tags=" + d.getTags() + "\n");
        java.util.Map<String, Integer> m = new java.util.TreeMap<>();
        for (var sec : d) for (var e : sec.getValue()) m.merge(sec.getKey() + ": " + e.getKey().getName() + " " + e.getKey().getEdition() + " " + e.getKey().getCollectorNumber()
                + (e.getKey().isFoil() ? " foil" : ""), e.getValue(), Integer::sum);
        return b.append(m).append("\n").append(DeckImport.unusedText(d)).toString();
    }

    static void dckForms() throws Exception {
        String dck = "[metadata]\nName=Forms\nComment=Lim-D\u00FBl\n[Commander]\n1 Atraxa, Praetors' Voice|C16\n[Main]\n# a remark\n1 Sol Ring+|C16\n25 Forest|C16|2\n73 Forest|C16|3\n[Sideboard]\n1 Naturalize|M19\n[Attractions]\n2 Bumper Cars|UNF|2\n";   // every printing named: Forge deals the others by chance
        var u8 = java.nio.charset.StandardCharsets.UTF_8;
        Map<String, byte[]> forms = new java.util.LinkedHashMap<>();
        forms.put("Plain.dck", dck.getBytes(u8));
        forms.put("Mark.dck", ("\uFEFF" + dck.replace("\n", "\r\n")).getBytes(u8));
        forms.put("Utf16.dck", ("\uFEFF" + dck.replace("\n", "\r\n")).getBytes(java.nio.charset.StandardCharsets.UTF_16LE));
        forms.put("Utf16be.dck", ("\uFEFF" + dck).getBytes(java.nio.charset.StandardCharsets.UTF_16BE));
        forms.put("Ansi.dck", dck.getBytes("windows-1252"));
        forms.put("Ending.DCK", dck.getBytes(u8));
        forms.put("Metadata.dck", dck.replace("[metadata]", "[Metadata]").getBytes(u8));
        forms.put("Small.dck", dck.replace("[Commander]", "[commander]").replace("[Main]", "[main]").replace("[Sideboard]", "[sideboard]").replace("[Attractions]", "[attractions]").getBytes(u8));
        forms.put("Big.dck", dck.replace("[metadata]", "[METADATA]").replace("[Commander]", "[COMMANDER]").replace("[Main]", "[MAIN]").replace("[Sideboard]", "[SIDEBOARD]").replace("[Attractions]", "[ATTRACTIONS]").getBytes(u8));
        Path dir = Files.createTempDirectory("decks033-forms");
        for (var e : forms.entrySet()) Files.write(dir.resolve(e.getKey()), e.getValue());
        List<String> wrong = new ArrayList<>();
        TesterServer t = TesterServer.forHost(dir.toFile(), Files.createTempDirectory("decks033-formsres").toFile(), page(), OnlineTests.freePort(), null, null);
        int port = OnlineTests.freePort();
        t.start(port);
        String want = null, text = null;
        for (String n : forms.keySet()) {
            DeckImport.Result r = DeckImport.read(dir.resolve(n).toFile(), true);
            if (r.parsed() == null) { wrong.add(n + ": " + r.problems()); continue; }
            String all = allOf(r.parsed()), open = t.deckFile(n).get("text").getAsString();
            if (want == null) {
                want = all; text = open;
                System.out.println("  " + all.replace("\n", " / "));
                check(r.ok() && main(r) == 99 && all.contains("Name=Forms") && all.contains("Sol Ring C16") && all.contains(" foil=1") && all.contains("Bumper Cars")
                        && r.parsed().getMain().countDistinct() == 3 && r.parsed().get(DeckSection.Commander).countAll() == 1, "the plain file: " + all + " " + r.problems());
            }
            if (!r.ok() || !all.equals(want)) wrong.add(n + " reads otherwise: " + all + " " + r.problems());
            if (!open.equals(text)) wrong.add(n + " in the editor: " + open);
            for (String path : List.of("/api/bracket", "/api/curve", "/api/curve/optimize", "/api/curve/optimize/plan")) {
                var a = java.net.http.HttpClient.newHttpClient().send(java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:" + port + path))
                        .POST(java.net.http.HttpRequest.BodyPublishers.ofString("{\"file\":\"" + n + "\"}")).build(), java.net.http.HttpResponse.BodyHandlers.ofString());
                if (JsonParser.parseString(a.body()).getAsJsonObject().has("error")) wrong.add(n + " " + path + ": " + a.body());
            }
        }
        // a head without a name, and the old [General]: the file's name; a type that is empty or unknown counts as none
        for (String head : List.of("[metadata]", "[Metadata]", "[general]", "[General]", "[general]\nconstructed", "[metadata]\nDeck Type=", "[metadata]\nDeck Type=Standard",
                "[metadata]\nDeck Type", "[metadata]\nDraftNotes=no colon", "[metadata]\nDraftNotes=Sol Ring:first pick | no colon | Forest : last")) {
            Path f = dir.resolve("Nameless.dck");
            Files.writeString(f, head + "\n" + dck.substring(dck.indexOf("[Commander]")));
            DeckImport.Result r = DeckImport.read(f.toFile(), true);
            if (!r.ok() || main(r) != 99 || !r.deck().getName().equals("Nameless")) wrong.add(head + " without a name: " + r.problems());
            else if (head.contains("Sol Ring") && !r.parsed().getDraftNotes().equals(Map.of("Sol Ring", "first pick", "Forest", "last"))) wrong.add("the good notes stay: " + r.parsed().getDraftNotes());
        }
        // a game that gets only the file's name: each form in one seat
        for (List<String> pair : List.of(List.of("Mark.dck", "Utf16.dck"), List.of("Metadata.dck", "Big.dck"))) try {
            JsonObject g = LiveGame.play(dir.toString(), List.of(new LiveGame.Seat("One", pair.get(0), null), new LiveGame.Seat("Two", pair.get(1), null)), 7, null,
                    forge.game.GameType.Commander, 3, 60);
            System.out.println("  game " + pair + ": " + g.get("turns") + " turns");
            if (g.get("turns").getAsInt() < 3) wrong.add("the game " + pair + ": " + g);
        } catch (IllegalArgumentException e) { wrong.add("no game: " + e.getMessage()); }
        check(wrong.isEmpty(), wrong.size() + " wrong:\n" + String.join("\n", wrong));
    }

    static void dckSame() throws Exception {
        long t0 = System.currentTimeMillis();
        Path res = LiveGame.precon(LiveGame.preconNames().get(0)).getCanonicalFile().toPath().getParent().getParent().getParent();
        List<Path> files;
        try (var w = Files.walk(res)) { files = w.filter(x -> x.toString().toLowerCase().endsWith(".dck")).toList(); }
        int same = 0;
        List<String> other = new ArrayList<>();
        for (Path f : files) {
            var before = forge.util.FileSection.parseSections(forge.util.FileUtil.readFile(f.toFile()));
            var after = DeckImport.dckSections(f.toFile());
            if (before.equals(after) && new ArrayList<>(before.keySet()).equals(new ArrayList<>(after.keySet()))) { same++; continue; }
            // only a file Forge itself misread may read otherwise
            check(before.toString().contains("\uFFFD") || !before.containsKey("metadata") && !before.containsKey("general"), f + " reads otherwise: " + before + "\n" + after);
            if (before.toString().contains("\uFFFD")) check(after.equals(forge.util.FileSection.parseSections(forge.util.FileUtil.readAllLines(
                    new java.io.StringReader(Files.readString(f, java.nio.charset.Charset.forName("windows-1252")))))), f + " is not read as ANSI");
            other.add(f.getFileName().toString());
        }
        System.out.println("  " + files.size() + " .dck files under " + res + ": the same sections, line for line " + same + ", read better now " + other.size() + " " + other.subList(0, Math.min(10, other.size())));
        int decks = 0, cards = 0;
        for (String n : LiveGame.preconNames()) {
            File f = LiveGame.precon(n);
            forge.util.MyRandom.setRandom(new java.util.Random(5));   // Forge deals the pictures of basic lands by chance
            Deck old = forge.deck.io.DeckSerializer.fromFile(f);
            String before = allOf(old);
            forge.util.MyRandom.setRandom(new java.util.Random(5));
            Deck now = DeckImport.readDck(f);
            check(allOf(now).equals(before), n + ": " + before + "\nbecame " + allOf(now));
            decks++;
            cards += now.getAllCardsInASinglePool().countAll();
        }
        System.out.println("  " + decks + " Commander precons, " + cards + " cards: name, comment, sections, printings and foils equal; " + (System.currentTimeMillis() - t0) / 1000 + " s");
        check(files.size() >= 184 && decks >= 184 && cards >= 184 * 100, "they were really read");
    }

    /** {as Forge read it, after onePicture}: a deck with these lines. Forge deals pictures by chance, so both come from one reading. */
    private static Deck[] onePicture(String main) throws Exception {
        Path f = Files.createTempFile("decks033-one", ".dck");
        Files.writeString(f, "[metadata]\nName=One\n[Main]\n" + main + "\n");
        Deck read = forge.deck.io.DeckSerializer.fromFile(f.toFile()), d = new Deck("One");
        d.getMain().addAll(read.getMain());
        DeckImport.onePicture(d, Files.readString(f));
        return new Deck[] {read, d};
    }

    private static java.util.Map<String, Integer> printings(Deck d) {
        java.util.Map<String, Integer> m = new java.util.TreeMap<>();
        for (var e : d.getMain()) m.merge(e.getKey().getName() + " " + e.getKey().getEdition() + " " + e.getKey().getCollectorNumber() + (e.getKey().isFoil() ? " foil" : ""), e.getValue(), Integer::sum);
        return m;
    }

    /** Every .dck Forge brings: the same number of each card in each section before and after onePicture. */
    private static void everyDck() throws Exception {
        long t0 = System.currentTimeMillis();
        Path res = LiveGame.precon(LiveGame.preconNames().get(0)).getCanonicalFile().toPath().getParent().getParent().getParent();
        List<Path> files;
        try (var w = Files.walk(res)) { files = w.filter(x -> x.toString().endsWith(".dck")).toList(); }
        int read = 0, split = 0, still = 0, more = 0;
        for (Path f : files) {
            Deck d;
            try { d = forge.deck.io.DeckSerializer.fromFile(f.toFile()); } catch (RuntimeException e) { continue; }
            if (d == null) continue;
            read++;
            java.util.Map<String, Integer> before = counts(d);
            split += lines(d) - before.size();
            DeckImport.onePicture(d, DeckImport.readText(f));
            check(counts(d).equals(before), f + ": " + before + " became " + counts(d));
            // many files name several pictures of a land themselves: those lines stay. Shown: a name with more printings than its lines in the file
            java.util.Map<String, java.util.Set<String>> inFile = new java.util.HashMap<>(), inDeck = new java.util.TreeMap<>();
            for (String l : DeckImport.readText(f).split("\\R")) if (l.trim().matches("\\d+ .+")) {
                String card = l.trim().replaceFirst("^\\d+ +", "");
                inFile.computeIfAbsent(card.split("\\|")[0].trim().replaceFirst("\\+$", "").toLowerCase(), k -> new java.util.HashSet<>()).add(card);
            }
            for (var sec : d) for (var e : sec.getValue()) inDeck.computeIfAbsent(e.getKey().getName(), k -> new java.util.TreeSet<>())
                    .add(e.getKey().getEdition() + " " + e.getKey().getCollectorNumber() + (e.getKey().isFoil() ? " foil" : ""));
            for (var e : inDeck.entrySet()) {
                java.util.Set<String> named = inFile.getOrDefault(e.getKey().toLowerCase(), java.util.Set.of());
                if (e.getValue().size() > Math.max(1, named.size()) && more++ < 15) System.out.println("  more printings than the file names: " + f.getFileName() + ": " + e.getKey() + " " + e.getValue() + ", in the file " + named);
            }
            still += lines(d) - before.size();
        }
        System.out.println("  " + read + " of " + files.size() + " .dck files under " + res + ": more than one line for a name " + split + " times before, " + still + " after (" + more + " names have more printings than the file names); " + (System.currentTimeMillis() - t0) / 1000 + " s");
        check(read >= 184, "the files were read: " + read);
    }

    private static java.util.Map<String, Integer> counts(Deck d) {
        java.util.Map<String, Integer> m = new java.util.TreeMap<>();
        for (var sec : d) for (var e : sec.getValue()) m.merge(sec.getKey() + " " + e.getKey().getName(), e.getValue(), Integer::sum);
        return m;
    }

    private static int lines(Deck d) {
        int n = 0;
        for (var sec : d) n += sec.getValue().countDistinct();
        return n;
    }

    static void unusedOptimized() throws Exception {
        Path dir = Files.createTempDirectory("decks033-opt");
        String deck = Files.readString(LiveTests.bridge.resolve("../my-decks/example-mutant-menace.txt")).replace("\r\n", "\n").trim() + "\n";
        String extra = "\n// Attractions (3)\n1 Balloon Stand (UNF) 201a\n2 Bumper Cars\n\nStickers\n1 Ancestral Hot Dog Minotaur\n1 No Such Sheet\n\n[Schemes]\n2 All in Good Time\n";
        Files.writeString(dir.resolve("with.txt"), deck + extra);
        Files.writeString(dir.resolve("without.txt"), deck);
        String dck = "[metadata]\nName=Fair\n[Commander]\n1 Atraxa, Praetors' Voice\n[Main]\n1 Sol Ring\n98 Forest\n[Attractions]\n1 Balloon Stand\n2 Bumper Cars\n";
        Files.writeString(dir.resolve("Fair.dck"), dck);
        TesterServer t = TesterServer.forHost(dir.toFile(), Files.createTempDirectory("decks033-optres").toFile(), page(), OnlineTests.freePort(), null, null);
        int port = OnlineTests.freePort();
        t.start(port);
        JsonObject byFile = plan(port, "file", "with.txt"), byText = plan(port, "text", deck + extra), plain = plan(port, "file", "without.txt"), fair = plan(port, "file", "Fair.dck");
        String was = plain.get("text").getAsString();
        for (JsonObject p : List.of(byFile, byText)) {
            String now = p.get("text").getAsString();
            for (String line : extra.trim().split("\n")) if (!line.isBlank()) check(now.lines().filter(line::equals).count() == 1, "\"" + line + "\" is in the new list once: " + now);
            check(now.startsWith(was) && now.substring(was.length()).equals("\n// Sideboard\n" + extra), "the rest is the same list: " + now.substring(Math.min(now.length(), was.length())));
            check(!p.getAsJsonArray("adds").isEmpty() || !p.getAsJsonArray("cuts").isEmpty(), "the plan does change the deck");
            for (String k : List.of("adds", "cuts", "before", "after", "ladder")) check(java.util.Objects.equals(p.get(k), plain.get(k)), k + ": the same as without those sections");
            DeckImport.Result back = read(now), without = read(was);
            check(back.ok() && shape(back).equals(shape(without)) && back.notes().size() == 3, "it imports as the same deck, and says what is left out: " + back.problems() + back.notes());
        }
        check(fair.get("text").getAsString().endsWith("\nAttractions\n1 Balloon Stand\n2 Bumper Cars\n"), "from a .dck: " + fair.get("text").getAsString());
        check(Files.readString(dir.resolve("with.txt")).equals(deck + extra) && Files.readString(dir.resolve("Fair.dck")).equals(dck), "the files are not touched");
    }

    private static JsonObject plan(int port, String key, String value) throws Exception {
        JsonObject q = new JsonObject();
        q.addProperty(key, value);
        q.addProperty("bracket", 3);
        var a = java.net.http.HttpClient.newHttpClient().send(java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:" + port + "/api/curve/optimize/plan"))
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString(q.toString())).build(), java.net.http.HttpResponse.BodyHandlers.ofString());
        JsonObject o = JsonParser.parseString(a.body()).getAsJsonObject();
        check(o.has("text"), "a plan: " + a.body().substring(0, Math.min(300, a.body().length())));
        return o;
    }

    private static JsonObject checked(String text, String format) {
        JsonObject q = new JsonObject();
        q.addProperty("text", text);
        q.addProperty("format", format);
        return TesterServer.check(q);
    }

    private static List<JsonObject> companionIssues(JsonObject c) { return issuesOf(c, "companion"); }

    private static List<JsonObject> issuesOf(JsonObject c, String kind) {
        List<JsonObject> l = new ArrayList<>();
        for (var e : c.getAsJsonArray("issues")) if (e.getAsJsonObject().get("kind").getAsString().equals(kind)) l.add(e.getAsJsonObject());
        return l;
    }

    static void companion() {
        String head = "Commander\n1 Ayli, Eternal Pilgrim\n\n", bad = "\nDeck\n1 Serra Angel\n49 Plains\n49 Swamp\n", good = "\nDeck\n50 Plains\n49 Swamp\n";
        String meant = "Companion\n1 Lurrus of the Dream-Den\n", side = "Sideboard\n1 Lurrus of the Dream-Den\n1 Disenchant\n1 Duress\n";
        JsonObject c = checked(head + meant + bad, "commander");
        List<JsonObject> is = companionIssues(c);
        check(is.size() == 1 && is.get(0).get("text").getAsString().equals("Lurrus of the Dream-Den can't be your companion: Serra Angel doesn't fit its rule. The game starts without it.")
                && !is.get(0).get("blocks").getAsBoolean() && c.get("ok").getAsBoolean() && !c.has("notes"), "said before the game, which may still start: " + c.get("issues") + c.get("notes"));
        c = checked(head + side + bad, "commander");
        check(companionIssues(c).isEmpty() && c.getAsJsonArray("notes").size() == 1 && c.getAsJsonArray("notes").get(0).getAsString().startsWith("In the sideboard: Lurrus"),
                "only in the sideboard: a note, no issue: " + c.get("issues") + c.get("notes"));
        for (String t : List.of(meant, side)) {
            c = checked(head + t + good, "commander");
            check(companionIssues(c).isEmpty() && !c.has("notes"), "a companion that fits: nothing: " + c.get("issues") + c.get("notes"));
        }
        c = checked(head + "Sideboard\n1 Disenchant\n1 Duress\n1 Baneslayer Angel\n" + bad, "commander");
        check(companionIssues(c).isEmpty() && !c.has("notes"), "an ordinary sideboard: nothing");
        // Obosh is black and red, Ayli white and black
        c = checked(head + "Companion\n1 Obosh, the Preypiercer\n" + good, "commander");
        is = issuesOf(c, "identity");
        check(is.size() == 1 && is.get(0).get("text").getAsString().equals("Outside the commander's colour identity: Obosh, the Preypiercer.") && companionIssues(c).size() == 1 && c.getAsJsonArray("issues").size() == 2,
                "a companion outside the commander's colours is said once, and that Ayli (mana value 2) breaks its rule: " + c.get("issues"));
        check(issuesOf(checked(head + "Sideboard\n1 Obosh, the Preypiercer\n1 Disenchant\n1 Duress\n" + good, "commander"), "identity").isEmpty(), "only in the sideboard: no such line");
        // every rule, each with a card that breaks it and cards that fit ("-" = breaks it)
        for (String[] t : new String[][] {
                { "Lurrus of the Dream-Den", "Savannah Lions", "Grizzly Bears", "Fireball", "Wrath of God", "Fire // Ice", "Delver of Secrets", "-Serra Angel", "-Bonecrusher Giant" },
                { "Obosh, the Preypiercer", "Serra Angel", "Fireball", "Bonecrusher Giant", "Delver of Secrets", "-Grizzly Bears", "-Fire // Ice", "-Memnite" },
                { "Gyruda, Doom of Depths", "Grizzly Bears", "Fire // Ice", "Memnite", "-Serra Angel", "-Fireball", "-Wear // Tear" },
                { "Keruga, the Macrosage", "Serra Angel", "Fire // Ice", "Bonecrusher Giant", "-Grizzly Bears", "-Fireball", "-Delver of Secrets" },
                { "Kaheera, the Orphanguard", "Savannah Lions", "Woodland Changeling", "Mistform Ultimus", "Shock", "Sol Ring", "-Grizzly Bears", "-Delver of Secrets", "-Grist, the Hunger Tide" },
                { "Zirda, the Dawnwaker", "Llanowar Elves", "Sol Ring", "Shock", "-Grizzly Bears" } })
            for (int i = 1; i < t.length; i++) {
                boolean breaks = t[i].startsWith("-");
                String card = breaks ? t[i].substring(1) : t[i];
                c = checked("Companion\n1 " + t[0] + "\n\nDeck\n4 " + card + "\n56 Plains\n", "constructed");
                is = companionIssues(c);
                check(c.get("ok").getAsBoolean() && is.size() == (breaks ? 1 : 0) && (!breaks || is.get(0).get("text").getAsString().contains(": " + card + " doesn't fit its rule.")), t[0] + " and " + t[i] + ": " + c.get("issues") + c.get("problems"));
            }
        // the game bans Lutri as a companion in Commander only
        for (String f : List.of("commander", "brawl", "brawl100", "oathbreaker")) {
            is = companionIssues(checked("Commander\n1 Niv-Mizzet, Parun\n\nCompanion\n1 Lutri, the Spellchaser\n\nDeck\n1 Shock\n58 Mountain\n", f));
            check(is.size() == (f.equals("commander") ? 1 : 0), "Lutri in " + f + ": " + is);
            is = companionIssues(checked("Commander\n1 Niv-Mizzet, Parun\n\nCompanion\n1 Lutri, the Spellchaser\n\nDeck\n2 Shock\n57 Mountain\n", f));
            check(is.size() == 1 && is.get(0).get("text").getAsString().contains(f.equals("commander") ? "is banned as a companion" : ": Shock doesn't fit its rule."), "her rule is really asked in " + f + ": " + is);
        }
        // Constructed: the same rules, but Yorion needs 80 cards there and Lutri isn't banned ("" = it fits)
        String yorion = "Companion\n1 Yorion, Sky Nomad\n", lutri = "Companion\n1 Lutri, the Spellchaser\n", jegantha = "Companion\n1 Jegantha, the Wellspring\n";
        for (String[] t : new String[][] {
                { "4 Serra Angel\n56 Plains", meant, "Lurrus of the Dream-Den can't be your companion: Serra Angel doesn't fit its rule. The game starts without it." },
                { "4 Savannah Lions\n56 Plains", meant, "" },
                { "4 Serra Angel\n56 Plains", yorion, "Yorion, Sky Nomad can't be your companion: it needs a deck of at least 80 cards. The game starts without it." },
                { "4 Serra Angel\n76 Plains", yorion, "" },
                { "4 Fire // Ice\n56 Mountain", jegantha, "Jegantha, the Wellspring can't be your companion: Fire // Ice doesn't fit its rule. The game starts without it." },
                { "4 Wear // Tear\n4 Shock\n52 Mountain", jegantha, "" },
                { "4 Shock\n56 Mountain", lutri, "Lutri, the Spellchaser can't be your companion: Shock doesn't fit its rule. The game starts without it." },
                { "1 Shock\n59 Mountain", lutri, "" } }) {
            c = checked("Deck\n" + t[0] + "\n\n" + t[1], "constructed");
            is = companionIssues(c);
            check((is.isEmpty() ? "" : is.get(0).get("text").getAsString()).equals(t[2]) && !c.has("notes"), "Constructed, " + t[0].replace('\n', ' ') + ": " + c.get("issues") + c.get("notes"));
        }
    }

    /** The app's own page: the server looks for the app's data (commander-brackets.json) beside it, as in a real start. */
    private static java.io.File page() { return LiveTests.bridge.resolve("web/tester.html").toFile(); }

    static void notText() throws Exception {
        Path dir = Files.createTempDirectory("decks033-bin");
        byte[] b = new byte[4000];
        new java.util.Random(7).nextBytes(b);
        String msg = Notices.NOT_A_DECK, raw = new String(b, java.nio.charset.StandardCharsets.ISO_8859_1);
        TesterServer s = AiVsAiTests.serverWith(dir, Files.createTempDirectory("decks033-binres"));
        for (String n : List.of("photo.txt", "photo.dck", "photo.dec")) {
            Files.write(dir.resolve(n), b);
            for (boolean cmd : new boolean[] {true, false}) {
                DeckImport.Result r = DeckImport.read(dir.resolve(n).toFile(), cmd);
                check(!r.ok() && r.problems().equals(List.of(msg)) && r.parsed() != null, n + ": " + r.problems());
            }
            check((n + ": " + msg).equals(s.deckFile(n).get("error").getAsString()), "opening it: " + s.deckFile(n));
        }
        JsonObject req = new JsonObject();
        req.addProperty("text", raw);
        JsonObject c = TesterServer.check(req);
        check(!c.get("ok").getAsBoolean() && c.getAsJsonArray("problems").toString().contains(msg) && c.getAsJsonArray("lines").isEmpty(), "pasted or dropped: " + c);
        JsonObject run = JsonParser.parseString("{\"deck\":\"photo.txt\",\"opponents\":[\"precon:Mutant Menace\"],\"games\":1,\"quiet\":true}").getAsJsonObject();
        JsonObject started = s.run(run);
        for (int i = 0; i < 300 && !started.has("error") && !"failed".equals(s.status().get("status").getAsString()); i++) Thread.sleep(100);
        String said = started + " " + s.status();
        check(said.contains(msg), "a deck test with it: " + said);
        // an install with a file missing: a sentence, not only its path
        Path was = CurveStats.appDir, lone = Files.createTempDirectory("decks033-broken");
        String missing = "nothing";
        try { new ValuePack(lone.resolve("decks").toFile(), lone.resolve("app")).data(); } catch (java.io.IOException e) { missing = e.getMessage(); }
        CurveStats.appDir = was;
        CurveStats.setDir(null);
        check(missing.equals("One of Proliferate's own files is missing: commander-brackets.json. Install Proliferate again (no need to remove it first)."), "a missing file: " + missing);
        // every page that studies a list, over HTTP: the message, not a server error and not advice about an empty deck
        TesterServer t = TesterServer.forHost(dir.toFile(), Files.createTempDirectory("decks033-binres").toFile(), page(), OnlineTests.freePort(), null, null);
        int port = OnlineTests.freePort();
        t.start(port);
        var http = java.net.http.HttpClient.newHttpClient();
        for (String path : List.of("/api/check", "/api/bracket", "/api/curve", "/api/curve/optimize", "/api/curve/optimize/plan")) for (String k : List.of("file", "text")) {
            if (path.equals("/api/check") && k.equals("file")) continue;
            JsonObject q = new JsonObject();
            q.addProperty(k, k.equals("file") ? "photo.txt" : raw);
            var a = http.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:" + port + path))
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofString(q.toString())).build(), java.net.http.HttpResponse.BodyHandlers.ofString());
            check(a.statusCode() == 200 && a.body().contains(msg) && a.body().length() < 1000, path + " with " + k + ": " + a.statusCode() + " " + a.body().substring(0, Math.min(300, a.body().length())));
        }
    }

    static void reportLink() throws Exception {
        Path results = Files.createTempDirectory("decks033-links");
        String ok = "{\"games\":4,\"players\":4,\"source\":\"test\",\"report\":\"/results/elsewhere/report.html\"}", cup = "{\"source\":\"tournament\",\"decks\":8,\"status\":\"done\"}";
        List<String> odd = List.of("2026-12-21_10-00-00_My-deck", "Copy of my run", "a+b & c", "100% #1; x=y", "J\u00f6tun \u9f8d", "it's (2) [x]");
        for (String n : odd) {
            Files.writeString(Files.createDirectory(results.resolve(n)).resolve("summary.json"), ok);
            Files.writeString(results.resolve(n).resolve("report.html"), "report of " + n);
        }
        Files.writeString(Files.createDirectory(results.resolve("no-report")).resolve("summary.json"), ok);
        Files.writeString(Files.createDirectory(results.resolve("cup")).resolve("summary.json"), cup);
        Files.writeString(Files.createDirectory(results.resolve("cup-with-report")).resolve("summary.json"), cup);
        Files.writeString(results.resolve("cup-with-report").resolve("report.html"), "report of cup-with-report");
        int old = 0;
        String env = System.getenv("OLD_RUNS");
        if (env != null) for (File d : new File(env).listFiles(File::isDirectory)) {
            Path to = Files.createDirectory(results.resolve(d.getName()));
            for (File f : d.listFiles()) Files.copy(f.toPath(), to.resolve(f.getName()));
            old++;
        }
        Files.writeString(results.getParent().resolve("summary.json"), ok);
        TesterServer s = server(results);
        int port;
        try (java.net.ServerSocket free = new java.net.ServerSocket(0)) { port = free.getLocalPort(); }
        s.start(port);
        var http = java.net.http.HttpClient.newHttpClient();
        JsonArray runs = s.testHistory(null).getAsJsonArray("runs");
        check(runs.size() == odd.size() + 3 + old, "all listed: " + runs.size());
        int links = 0;
        for (var e : runs) {
            JsonObject r = e.getAsJsonObject();
            String id = r.get("id").getAsString();
            JsonObject one = s.testHistory(id);
            check(!one.has("error") && java.util.Objects.equals(one.get("report"), r.get("report")), id + " alone says the same: " + one);
            boolean file = Files.isRegularFile(results.resolve(id).resolve("report.html"));
            check(r.has("report") == file, id + ": a link only when the file is there");
            if (!file) continue;
            String url = r.get("report").getAsString();
            check(url.matches("[!-~]+"), "plain address: " + url);
            var a = http.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://127.0.0.1:" + port + url)).build(), java.net.http.HttpResponse.BodyHandlers.ofString());
            check(a.statusCode() == 200 && a.body().equals(Files.readString(results.resolve(id).resolve("report.html"))) && a.headers().firstValue("Content-Type").orElse("").startsWith("text/html"), url + " answers " + a.statusCode());
            links++;
        }
        System.out.println("  " + links + " reports opened, " + old + " runs from older versions");
        for (String bad : List.of("..", ".", "../x", "a/b", "a\\b", "C:", "nothing", "x\u0000y")) check(s.testHistory(bad).has("error"), "not a run: " + bad);
    }

    private static int n(Deck d) { return CurveStats.measured(d).getAsJsonObject("test").get("games").getAsInt(); }

    private static String line(Map.Entry<PaperCard, Integer> e) {
        return e.getValue() + " " + e.getKey().getName() + " (" + e.getKey().getEdition() + ") " + e.getKey().getCollectorNumber();
    }
}
