// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * R10 value pack tests (run from LiveTests: "valuePackBrackets", "valuePackRecords", "valuePackAiSetup"):
 * the bracket analyser (Game Changers, mass land denial, extra turns, combos, tutors, the bracket it lands on, a real
 * precon), the win-loss records store (add / list / summary / rename / .bak recovery / atomic write) and the record
 * built from a game result (win, loss, concede, draw, abandoned), and an all-AI game with AI styles, 30 life and no
 * AI mulligans.
 */
final class ValuePackTests {
    private ValuePackTests() {}

    static BracketAnalyzer.Data data() throws Exception {
        return BracketAnalyzer.load(LiveTests.bridge.resolve("web/app/data/commander-brackets.json"), "bundled");
    }

    static List<BracketAnalyzer.Card> deck(String... namesAndOracle) {
        List<BracketAnalyzer.Card> out = new ArrayList<>();
        out.add(new BracketAnalyzer.Card("Atraxa, Praetors' Voice", 1, "Flying, vigilance, deathtouch, lifelink", true));
        for (String n : namesAndOracle) {
            String[] p = n.split("\\|", 2);
            out.add(new BracketAnalyzer.Card(p[0], 1, p.length > 1 ? p[1] : "", false));
        }
        for (int i = 0; i < 60; i++) out.add(new BracketAnalyzer.Card("Forest", 1, "", false));
        return out;
    }

    static void brackets() throws Exception {
        BracketAnalyzer.Data d = data();
        LiveTests.check(d.gameChangers.size() == 53, "53 Game Changers in the data file: " + d.gameChangers.size());
        LiveTests.check("2026-02-09".equals(d.listDate), "list date 2026-02-09: " + d.listDate);

        // rules-text checks
        LiveTests.check(BracketAnalyzer.isExtraTurn("Take an extra turn after this one. Exile Time Warp."), "extra turn found");
        LiveTests.check(BracketAnalyzer.isExtraTurn("Target player takes an extra turn after this one."), "target player extra turn");
        LiveTests.check(!BracketAnalyzer.isExtraTurn("Your opponents can't take extra turns."), "can't take extra turns is not one");
        LiveTests.check(BracketAnalyzer.isTutor("Search your library for a card, put that card into your hand, then shuffle."), "Demonic Tutor is a tutor");
        LiveTests.check(BracketAnalyzer.isTutor("Search your library for a creature card, reveal it, put it into your hand, then shuffle."), "creature tutor");
        LiveTests.check(!BracketAnalyzer.isTutor("Search your library for a basic land card, put it onto the battlefield tapped, then shuffle."), "ramp is not a tutor");
        LiveTests.check(!BracketAnalyzer.isTutor("Search your library for up to two basic land cards and/or Gate cards"), "gates are not a tutor");
        LiveTests.check(!BracketAnalyzer.isTutor("search your library for a card named Squadron Hawk"), "card named X is not a tutor");

        // a plain deck: Core
        JsonObject core = BracketAnalyzer.analyze(deck("Llanowar Elves|{T}: Add {G}.", "Cultivate|Search your library for up to two basic land cards"), d);
        LiveTests.check(core.get("bracket").getAsInt() == 2 && core.get("applies").getAsBoolean(), "plain deck = Bracket 2: " + core);
        LiveTests.check(core.get("label").getAsString().equals("Bracket 2 · Core (estimated)"), "label: " + core.get("label"));

        // two Game Changers (one double-faced name), a tutor: Upgraded
        JsonObject up = BracketAnalyzer.analyze(deck("Rhystic Study|", "Tergrid, God of Fright // Tergrid's Lantern|",
                "Demonic Tutor|Search your library for a card, put that card into your hand, then shuffle."), d);
        LiveTests.check(up.get("bracket").getAsInt() == 3, "2 Game Changers = Bracket 3: " + up);
        LiveTests.check(up.getAsJsonArray("gameChangers").size() == 3, "3 GCs named (Demonic Tutor is one too): " + up.getAsJsonArray("gameChangers"));
        LiveTests.check(up.getAsJsonArray("tutors").size() == 1, "1 tutor: " + up.getAsJsonArray("tutors"));

        // four Game Changers: Optimized
        JsonObject four = BracketAnalyzer.analyze(deck("Rhystic Study", "Cyclonic Rift", "Mana Vault", "The One Ring"), d);
        LiveTests.check(four.get("bracket").getAsInt() == 4, "4 GCs = Bracket 4: " + four);

        // mass land denial: Optimized
        JsonObject mld = BracketAnalyzer.analyze(deck("Armageddon|Destroy all lands."), d);
        LiveTests.check(mld.get("bracket").getAsInt() == 4 && mld.getAsJsonArray("massLandDenial").size() == 1, "MLD = Bracket 4: " + mld);

        // extra turns: two are fine, three chain
        String et = "|Take an extra turn after this one.";
        JsonObject two = BracketAnalyzer.analyze(deck("Time Warp" + et, "Temporal Manipulation" + et), d);
        LiveTests.check(two.get("bracket").getAsInt() == 2 && two.getAsJsonArray("extraTurns").size() == 2, "2 extra turns stay Bracket 2: " + two);
        JsonObject three = BracketAnalyzer.analyze(deck("Time Warp" + et, "Temporal Manipulation" + et, "Capture of Jingzhou" + et), d);
        LiveTests.check(three.get("bracket").getAsInt() == 4, "3 extra turns = Bracket 4: " + three);
        // no rules text: the curated list
        JsonObject noText = BracketAnalyzer.analyze(deck("Time Warp"), d);
        LiveTests.check(noText.getAsJsonArray("extraTurns").size() == 1, "extra turn from the list when there is no text: " + noText);

        // combos: late = 3, early = 4
        JsonObject late = BracketAnalyzer.analyze(deck("Exquisite Blood", "Sanguine Bond"), d);
        LiveTests.check(late.get("bracket").getAsInt() == 3 && late.getAsJsonArray("combos").size() == 1, "late combo = Bracket 3: " + late);
        JsonObject early = BracketAnalyzer.analyze(deck("Heliod, Sun-Crowned", "Walking Ballista"), d);
        LiveTests.check(early.get("bracket").getAsInt() == 4, "early combo = Bracket 4: " + early);

        // a cEDH-looking list
        String tut = "|Search your library for a card, put that card into your hand, then shuffle.";
        JsonObject cedh = BracketAnalyzer.analyze(deck("Thassa's Oracle", "Demonic Consultation", "Demonic Tutor" + tut, "Vampiric Tutor" + tut,
                "Imperial Seal" + tut, "Mystical Tutor" + tut, "Enlightened Tutor" + tut, "Mana Vault", "Chrome Mox"), d);
        LiveTests.check(cedh.get("bracket").getAsInt() == 5, "cEDH-looking list = Bracket 5: " + cedh);

        // no commander: brackets don't apply (numbers still there)
        List<BracketAnalyzer.Card> sixty = new ArrayList<>();
        sixty.add(new BracketAnalyzer.Card("Force of Will", 4, "", false));
        JsonObject con = BracketAnalyzer.analyze(sixty, d);
        LiveTests.check(!con.get("applies").getAsBoolean() && con.getAsJsonArray("gameChangers").size() == 1, "no commander: applies=false: " + con);

        // a real precon through Forge (rules text from Forge's card database)
        String precon = LiveGame.preconNames().get(0);
        forge.deck.Deck pd = forge.deck.io.DeckSerializer.fromFile(LiveGame.precon(precon));
        List<BracketAnalyzer.Card> cards = BracketAnalyzer.cardsOf(pd);
        long withText = cards.stream().filter(c -> !c.oracle().isBlank()).count();
        JsonObject pa = BracketAnalyzer.analyze(cards, d);
        LiveTests.check(cards.size() > 50 && withText > cards.size() / 2, "precon cards with rules text: " + withText + "/" + cards.size());
        LiveTests.check(pa.get("applies").getAsBoolean() && pa.get("bracket").getAsInt() >= 2 && pa.get("bracket").getAsInt() <= 4, precon + ": " + pa.get("label"));
        // a known extra-turn card through Forge's rules text
        forge.item.PaperCard tw = forge.model.FModel.getMagicDb().getCommonCards().getCard("Time Warp");
        LiveTests.check(tw != null && BracketAnalyzer.isExtraTurn(tw.getRules().getOracleText()), "Forge's Time Warp text is an extra turn");
        forge.item.PaperCard dt = forge.model.FModel.getMagicDb().getCommonCards().getCard("Demonic Tutor");
        LiveTests.check(dt != null && BracketAnalyzer.isTutor(dt.getRules().getOracleText()), "Forge's Demonic Tutor text is a tutor");
        forge.item.PaperCard cu = forge.model.FModel.getMagicDb().getCommonCards().getCard("Cultivate");
        LiveTests.check(cu != null && !BracketAnalyzer.isTutor(cu.getRules().getOracleText()), "Forge's Cultivate text is not a tutor");
    }

    static void records() throws Exception {
        Path dir = Files.createTempDirectory("proliferate-records-test");
        try {
            RecordsStore s = new RecordsStore(dir.resolve("records.json"));
            LiveTests.check(s.list(null, 10).get("total").getAsInt() == 0, "empty store");
            JsonObject deckA = new JsonObject();
            deckA.addProperty("file", "Atraxa.txt");
            JsonObject r1 = rec(deckA, "win"), r2 = rec(deckA, "loss"), r3 = rec(deckA, "win");
            JsonObject prec = new JsonObject();
            prec.addProperty("precon", "Mutant Menace");
            JsonObject r4 = rec(prec, "draw");
            s.add(r1); s.add(r2); s.add(r3); s.add(r4);
            LiveTests.check(Files.isRegularFile(dir.resolve("records.json")) && Files.isRegularFile(dir.resolve("records.json.bak")), "file and .bak written");
            LiveTests.check(!Files.exists(dir.resolve("records.json.tmp")), "no .tmp left behind");
            JsonObject sum = s.summary();
            JsonObject a = sum.getAsJsonObject("decks").getAsJsonObject("file:Atraxa.txt");
            LiveTests.check(a.get("wins").getAsInt() == 2 && a.get("losses").getAsInt() == 1 && a.get("games").getAsInt() == 3, "Atraxa 2-1: " + a);
            LiveTests.check(sum.getAsJsonObject("decks").getAsJsonObject("precon:Mutant Menace").get("draws").getAsInt() == 1, "precon draw");
            JsonObject list = s.list("file:Atraxa.txt", 2);
            LiveTests.check(list.get("total").getAsInt() == 3 && list.getAsJsonArray("records").size() == 2, "list limit 2 of 3: " + list.get("total"));
            LiveTests.check(list.getAsJsonArray("records").get(0).getAsJsonObject().get("id").getAsString().equals(r3.get("id").getAsString()), "newest first");
            // rename moves history
            LiveTests.check(s.renameDeck("Atraxa.txt", "Atraxa v2.txt") == 3, "3 records moved on rename");
            JsonObject after = s.summary().getAsJsonObject("decks");
            LiveTests.check(!after.has("file:Atraxa.txt") && after.getAsJsonObject("file:Atraxa v2.txt").get("games").getAsInt() == 3, "history under the new name: " + after.keySet());
            LiveTests.check(s.list("file:Atraxa v2.txt", 1).getAsJsonArray("records").get(0).getAsJsonObject().getAsJsonObject("deck").get("name").getAsString().equals("Atraxa v2"), "name follows");
            // a broken records.json: read from the .bak, and the next save does not overwrite the good .bak with junk
            Files.writeString(dir.resolve("records.json"), "{broken", StandardCharsets.UTF_8);
            RecordsStore s2 = new RecordsStore(dir.resolve("records.json"));
            int fromBak = s2.list(null, 0).get("total").getAsInt();
            LiveTests.check(fromBak >= 3, "broken file: records read from .bak (" + fromBak + ")");
            s2.add(rec(deckA, "loss"));
            JsonObject bak = JsonParser.parseString(Files.readString(dir.resolve("records.json.bak"))).getAsJsonObject();
            LiveTests.check(bak.has("records"), ".bak still a good file");
            LiveTests.check(s2.list(null, 0).get("total").getAsInt() == fromBak + 1, "added after recovery");

            // records built from game results
            List<String> names = List.of("You", "Alice", "Bob");
            List<String> decks = List.of("Atraxa", "Precon A", "Precon B");
            JsonObject spec = JsonParser.parseString("{\"file\":\"Atraxa.txt\"}").getAsJsonObject();
            AiStyles.Setup setup = new AiStyles.Setup(Map.of("Alice", "reckless"), 30, false);
            JsonObject win = ValuePack.buildRecord(names, decks, spec, true, result("You", false, el("Bob", "combat damage", 7), el("Alice", "poison", 9)), 5, setup, false, 0);
            LiveTests.check(win.get("result").getAsString().equals("win") && win.get("how").getAsString().contains("poison"), "win: " + win);
            LiveTests.check(win.get("startingLife").getAsInt() == 30 && !win.get("aiMulligans").getAsBoolean(), "life 30, no AI mulligans recorded");
            JsonArray opps = win.getAsJsonArray("opponents");
            LiveTests.check(opps.size() == 2 && opps.get(0).getAsJsonObject().get("style").getAsString().equals("Reckless")
                    && opps.get(1).getAsJsonObject().get("deck").getAsString().equals("Precon B"), "opponents with deck and style: " + opps);
            LiveTests.check(win.getAsJsonObject("deck").get("key").getAsString().equals("file:Atraxa.txt"), "filed under the deck file");
            JsonObject loss = ValuePack.buildRecord(names, decks, spec, true, result("Alice", false, el("You", "commander damage", 11)), 5, setup, false, 0);
            LiveTests.check(loss.get("result").getAsString().equals("loss") && loss.get("how").getAsString().startsWith("Lost to commander damage"), "loss: " + loss);
            JsonObject conc = ValuePack.buildRecord(names, decks, spec, true, result(null, true, el("You", "conceded", 4)), 5, setup, true, 0);
            LiveTests.check(conc.get("result").getAsString().equals("loss") && conc.get("how").getAsString().startsWith("Conceded"), "concede then stop = loss: " + conc);
            JsonObject draw = ValuePack.buildRecord(names, decks, spec, true, result(null, true), 5, setup, false, 0);
            LiveTests.check(draw.get("result").getAsString().equals("draw"), "draw: " + draw);
            JsonObject pre = ValuePack.buildRecord(names, decks, JsonParser.parseString("{\"random\":true}"), true, result("You", false), 5, null, false, 0);
            LiveTests.check(pre.getAsJsonObject("deck").get("key").getAsString().equals("precon:Atraxa"), "random deck filed as its precon: " + pre.get("deck"));

            // recordGame: abandoned games are not filed, a stop after you were out is
            ValuePack vp = new ValuePack(dir.resolve("decks").toFile(), LiveTests.bridge.resolve("web/app"));
            vp.setRecords(dir.resolve("r2.json"));
            vp.recordGame(names, decks, spec, true, result(null, true, el("You", "conceded", 4)), 1, setup, true, false, 0);
            LiveTests.check(!Files.exists(dir.resolve("r2.json")), "abandoned game (stopped while you were in) not recorded");
            vp.recordGame(names, decks, spec, true, result(null, true, el("You", "conceded", 4)), 1, setup, true, true, 0);
            vp.recordGame(names, decks, spec, true, result("You", false), 1, setup, false, false, 0);
            JsonObject t = vp.records.summary().getAsJsonObject("total");
            LiveTests.check(t.get("games").getAsInt() == 2 && t.get("wins").getAsInt() == 1 && t.get("losses").getAsInt() == 1, "1-1 after concede + win: " + t);
            vp.renamed("Atraxa.txt", "Atraxa 3.txt");
            LiveTests.check(vp.records.summary().getAsJsonObject("decks").has("file:Atraxa 3.txt"), "rename hook moves history");
        } finally {
            try (var w = Files.walk(dir)) { w.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete()); }
        }
    }

    static void aiSetup() throws Exception {
        List<String> styles = AiStyles.available();
        LiveTests.check(styles.containsAll(List.of("Default", "Cautious", "Reckless")), "Forge's AI profiles found: " + styles);
        LiveTests.check(AiStyles.clean("cautious").equals("Cautious") && AiStyles.clean("nonsense").isEmpty(), "profile names cleaned");
        AiStyles.Setup s = new AiStyles.Setup(Map.of("A", "Reckless", "B", "bogus"), 30, false);
        LiveTests.check(s.style("A").equals("Reckless") && s.style("B").isEmpty() && !s.isDefault(), "setup keeps known styles only");
        LiveTests.check(AiStyles.Setup.NONE.isDefault(), "NONE is the default");
        // an all-AI Commander game with styles, 30 life and no AI mulligans runs (capped at 3 turns)
        String p1 = LiveGame.preconNames().get(0), p2 = LiveGame.preconNames().get(1);
        forge.deck.Deck d1 = forge.deck.io.DeckSerializer.fromFile(LiveGame.precon(p1));
        forge.deck.Deck d2 = forge.deck.io.DeckSerializer.fromFile(LiveGame.precon(p2));
        List<LiveGame.Seat> seats = List.of(LiveGame.Seat.ai("Cautious AI", d1), LiveGame.Seat.ai("Reckless AI", d2));
        AiStyles.Setup setup = new AiStyles.Setup(Map.of("Cautious AI", "Cautious", "Reckless AI", "Reckless"), 30, false);
        JsonObject r = LiveGame.play(".", seats, 7, null, forge.game.GameType.Commander, 3, 120, Shortcuts.Options.OFF, setup);
        LiveTests.check(r.has("turns") && r.get("turns").getAsInt() >= 1, "styled all-AI game played: " + r.get("turns"));
    }

    private static JsonObject rec(JsonObject deck, String result) {
        JsonObject r = new JsonObject();
        JsonObject d = deck.deepCopy();
        d.addProperty("key", RecordsStore.deckKey(d));
        d.addProperty("name", d.has("file") ? d.get("file").getAsString().replace(".txt", "") : d.get("precon").getAsString());
        r.add("deck", d);
        r.addProperty("result", result);
        r.addProperty("id", "t" + System.nanoTime());
        return r;
    }

    private static JsonObject el(String player, String how, int turn) {
        JsonObject e = new JsonObject();
        e.addProperty("player", player);
        e.addProperty("how", how);
        e.addProperty("turn", turn);
        return e;
    }

    private static JsonObject result(String winner, boolean draw, JsonObject... eliminated) {
        JsonObject r = new JsonObject();
        if (winner == null) r.add("winner", com.google.gson.JsonNull.INSTANCE);
        else r.addProperty("winner", winner);
        r.addProperty("draw", draw);
        r.addProperty("turns", 12);
        JsonArray a = new JsonArray();
        for (JsonObject e : eliminated) a.add(e);
        r.add("eliminated", a);
        return r;
    }
}
