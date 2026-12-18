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
        LiveTests.check(d.gameChangers.size() == 59, "59 Game Changers in the data file (Dec 14 2026): " + d.gameChangers.size());
        LiveTests.check("2026-12-14".equals(d.listDate), "list date 2026-12-14: " + d.listDate);
        LiveTests.check(d.fastMana.size() == 12, "12 Permanent Fast Mana Game Changers: " + d.fastMana.size());
        for (String f : d.fastMana.values()) LiveTests.check(d.gameChangers.containsKey(BracketAnalyzer.norm(f)), "fast mana is a Game Changer: " + f);
        LiveTests.check(!d.gameChangers.containsKey("sol ring"), "Sol Ring is not a Game Changer");
        LiveTests.check(d.version >= 2 && "2027-03-08".equals(d.nextReview), "data version 2+, next review Mar 8 2027: " + d.version + " " + d.nextReview);

        // rules-text checks
        LiveTests.check(BracketAnalyzer.isExtraTurn("Take an extra turn after this one. Exile Time Warp."), "extra turn found");
        LiveTests.check(BracketAnalyzer.isExtraTurn("Target player takes an extra turn after this one."), "target player extra turn");
        LiveTests.check(!BracketAnalyzer.isExtraTurn("Your opponents can't take extra turns."), "can't take extra turns is not one");
        LiveTests.check(!BracketAnalyzer.isExtraTurn("Gift an extra turn (You may promise an opponent a gift as you cast this spell. If you do, they take an extra turn after this one.) Create four 2/2 blue Bird creature tokens with flying."),
                "an extra turn gifted to an opponent is not yours (Perch Protection)");
        LiveTests.check(BracketAnalyzer.isExtraTurn("Target player takes two extra turns after this one."), "Time Stretch still counts");
        LiveTests.check(BracketAnalyzer.isTutor("Search your library for a card, put that card into your hand, then shuffle."), "Demonic Tutor is a tutor");
        LiveTests.check(BracketAnalyzer.isTutor("Search your library for a creature card, reveal it, put it into your hand, then shuffle."), "creature tutor");
        LiveTests.check(!BracketAnalyzer.isTutor("Search your library for a basic land card, put it onto the battlefield tapped, then shuffle."), "ramp is not a tutor");
        LiveTests.check(!BracketAnalyzer.isTutor("Search your library for up to two basic land cards and/or Gate cards"), "gates are not a tutor");
        LiveTests.check(!BracketAnalyzer.isTutor("search your library for a card named Squadron Hawk"), "card named X is not a tutor");

        // a plain deck: Battlecruiser
        JsonObject core = BracketAnalyzer.analyze(deck("Llanowar Elves|{T}: Add {G}.", "Cultivate|Search your library for up to two basic land cards"), d);
        LiveTests.check(core.get("bracket").getAsInt() == 2 && core.get("applies").getAsBoolean(), "plain deck = Bracket 2: " + core);
        LiveTests.check(core.get("label").getAsString().equals("Bracket 2 · Battlecruiser (estimated)"), "label: " + core.get("label"));
        LiveTests.check(core.get("turns").getAsInt() == 8 && core.get("stepDown").isJsonNull(), "Bracket 2: about 8 turns, nothing to step down to");

        // two Game Changers (one double-faced name), a tutor: Clash
        JsonObject up = BracketAnalyzer.analyze(deck("Rhystic Study|", "Tergrid, God of Fright // Tergrid's Lantern|",
                "Demonic Tutor|Search your library for a card, put that card into your hand, then shuffle."), d);
        LiveTests.check(up.get("bracket").getAsInt() == 3 && "Clash".equals(up.get("name").getAsString()), "3 Game Changers (no fast mana) = Bracket 3 Clash: " + up.get("label"));
        LiveTests.check(up.getAsJsonArray("gameChangers").size() == 3, "3 GCs named (Demonic Tutor is one too): " + up.getAsJsonArray("gameChangers"));
        LiveTests.check(up.getAsJsonArray("tutors").size() == 1, "1 tutor: " + up.getAsJsonArray("tutors"));

        // four Game Changers, one of them fast mana: High-Power
        JsonObject four = BracketAnalyzer.analyze(deck("Rhystic Study", "Cyclonic Rift", "Mana Vault", "The One Ring"), d);
        LiveTests.check(four.get("bracket").getAsInt() == 4 && "High-Power".equals(four.get("name").getAsString()), "4 GCs = Bracket 4 High-Power: " + four.get("label"));

        // mass land denial: Unlimited
        JsonObject mld = BracketAnalyzer.analyze(deck("Armageddon|Destroy all lands."), d);
        LiveTests.check(mld.get("bracket").getAsInt() == 5 && mld.getAsJsonArray("massLandDenial").size() == 1, "MLD = Bracket 5: " + mld.get("label"));

        // extra turns: one is fine, two read as intent
        String et = "|Take an extra turn after this one.";
        JsonObject one = BracketAnalyzer.analyze(deck("Time Warp" + et), d);
        LiveTests.check(one.get("bracket").getAsInt() == 2 && one.getAsJsonArray("extraTurns").size() == 1, "1 extra-turn card stays Bracket 2: " + one.get("label"));
        JsonObject two = BracketAnalyzer.analyze(deck("Time Warp" + et, "Temporal Manipulation" + et), d);
        LiveTests.check(two.get("bracket").getAsInt() == 4 && two.getAsJsonArray("extraTurns").size() == 2, "2 extra-turn cards = Bracket 4: " + two.get("label"));
        // no rules text: the curated list
        JsonObject noText = BracketAnalyzer.analyze(deck("Time Warp"), d);
        LiveTests.check(noText.getAsJsonArray("extraTurns").size() == 1, "extra turn from the list when there is no text: " + noText.get("extraTurns"));

        // combos: any two-card combo = Bracket 4 (early or not)
        JsonObject late = BracketAnalyzer.analyze(deck("Exquisite Blood", "Sanguine Bond"), d);
        LiveTests.check(late.get("bracket").getAsInt() == 4 && late.getAsJsonArray("combos").size() == 1, "late combo = Bracket 4: " + late.get("label"));
        JsonObject early = BracketAnalyzer.analyze(deck("Heliod, Sun-Crowned", "Walking Ballista"), d);
        LiveTests.check(early.get("bracket").getAsInt() == 4, "early combo = Bracket 4: " + early.get("label"));

        // a cEDH-looking list: Bracket 5 with a cEDH note, not a bracket of its own
        String tut = "|Search your library for a card, put that card into your hand, then shuffle.";
        JsonObject cedh = BracketAnalyzer.analyze(deck("Thassa's Oracle", "Demonic Consultation", "Demonic Tutor" + tut, "Vampiric Tutor" + tut,
                "Imperial Seal" + tut, "Mystical Tutor" + tut, "Enlightened Tutor" + tut, "Mana Vault", "Chrome Mox"), d);
        LiveTests.check(cedh.get("bracket").getAsInt() == 5 && "Unlimited".equals(cedh.get("name").getAsString()), "cEDH-looking list = Bracket 5 Unlimited: " + cedh.get("label"));
        LiveTests.check(cedh.getAsJsonArray("notes").toString().contains("cEDH"), "the cEDH look is a note: " + cedh.get("notes"));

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
        LiveTests.check(pa.get("applies").getAsBoolean() && pa.get("bracket").getAsInt() >= 2 && pa.get("bracket").getAsInt() <= 5, precon + ": " + pa.get("label"));
        // a known extra-turn card through Forge's rules text
        forge.item.PaperCard tw = forge.model.FModel.getMagicDb().getCommonCards().getCard("Time Warp");
        LiveTests.check(tw != null && BracketAnalyzer.isExtraTurn(tw.getRules().getOracleText()), "Forge's Time Warp text is an extra turn");
        forge.item.PaperCard dt = forge.model.FModel.getMagicDb().getCommonCards().getCard("Demonic Tutor");
        LiveTests.check(dt != null && BracketAnalyzer.isTutor(dt.getRules().getOracleText()), "Forge's Demonic Tutor text is a tutor");
        forge.item.PaperCard cu = forge.model.FModel.getMagicDb().getCommonCards().getCard("Cultivate");
        LiveTests.check(cu != null && !BracketAnalyzer.isTutor(cu.getRules().getOracleText()), "Forge's Cultivate text is not a tutor");
    }

    /**
     * Brackets Beta update of Dec 14 2026: one focused check per new limit, the per-bracket checklist, the fewest cuts to
     * step down, the downloaded list keeping the fast-mana category, and old cached answers being worked out again.
     */
    static void bracketsDec2026() throws Exception {
        BracketAnalyzer.Data d = data();
        // Sol Ring alone stays Bracket 2 (not a Game Changer, not fast mana)
        JsonObject sol = BracketAnalyzer.analyze(deck("Sol Ring|{T}: Add {C}{C}."), d);
        LiveTests.check(sol.get("bracket").getAsInt() == 2 && sol.getAsJsonArray("gameChangers").size() == 0 && sol.getAsJsonArray("fastMana").size() == 0,
                "Sol Ring alone = Bracket 2: " + sol.get("label"));
        // fast mana in Bracket 3: one fast-mana Game Changer alone = Bracket 4
        JsonObject fast1 = BracketAnalyzer.analyze(deck("Mana Vault"), d);
        LiveTests.check(fast1.get("bracket").getAsInt() == 4 && fast1.getAsJsonArray("fastMana").size() == 1, "one Permanent Fast Mana Game Changer = Bracket 4 (Bracket 3 allows none): " + fast1.get("label"));
        LiveTests.check(fast1.getAsJsonArray("reasons").toString().contains("Bracket 3 allows none"), "the reason names Bracket 3's limit: " + fast1.get("reasons"));
        JsonObject three = BracketAnalyzer.analyze(deck("Rhystic Study", "Cyclonic Rift", "Smothering Tithe"), d);
        LiveTests.check(three.get("bracket").getAsInt() == 3, "three non-fast-mana Game Changers = Bracket 3: " + three.get("label"));
        // 4-6 Game Changers = 4
        String[] six = { "Rhystic Study", "Cyclonic Rift", "Smothering Tithe", "Demonic Tutor", "Vampiric Tutor", "Force of Will" };
        for (int n = 4; n <= 6; n++) {
            JsonObject a = BracketAnalyzer.analyze(deck(java.util.Arrays.copyOf(six, n)), d);
            LiveTests.check(a.get("bracket").getAsInt() == 4, n + " Game Changers = Bracket 4: " + a.get("label"));
        }
        // 7 = 5
        JsonObject seven = BracketAnalyzer.analyze(deck("Rhystic Study", "Cyclonic Rift", "Smothering Tithe", "Demonic Tutor", "Vampiric Tutor", "Force of Will", "Necropotence"), d);
        LiveTests.check(seven.get("bracket").getAsInt() == 5, "7 Game Changers = Bracket 5: " + seven.get("label"));
        // 3 fast mana = 4, 4 fast mana = 5
        JsonObject fast3 = BracketAnalyzer.analyze(deck("Mana Vault", "Chrome Mox", "Mox Diamond"), d);
        LiveTests.check(fast3.get("bracket").getAsInt() == 4, "3 fast mana = Bracket 4: " + fast3.get("label"));
        JsonObject fast4 = BracketAnalyzer.analyze(deck("Mana Vault", "Chrome Mox", "Mox Diamond", "Mox Opal"), d);
        LiveTests.check(fast4.get("bracket").getAsInt() == 5, "4 fast mana = Bracket 5: " + fast4.get("label"));
        // a two-card combo = 4, even with no Game Changer
        JsonObject combo = BracketAnalyzer.analyze(deck("Exquisite Blood", "Sanguine Bond"), d);
        LiveTests.check(combo.get("bracket").getAsInt() == 4, "a two-card combo = Bracket 4: " + combo.get("label"));
        // two extra-turn cards = 4
        String et = "|Take an extra turn after this one.";
        JsonObject extra = BracketAnalyzer.analyze(deck("Time Warp" + et, "Temporal Manipulation" + et), d);
        LiveTests.check(extra.get("bracket").getAsInt() == 4, "two extra-turn cards = Bracket 4: " + extra.get("label"));
        // MLD = 5
        JsonObject mld = BracketAnalyzer.analyze(deck("Armageddon|Destroy all lands."), d);
        LiveTests.check(mld.get("bracket").getAsInt() == 5, "mass land denial = Bracket 5: " + mld.get("label"));
        // names of the new brackets
        String[] names = { "Exhibition", "Battlecruiser", "Clash", "High-Power", "Unlimited" };
        for (int b = 1; b <= 5; b++) LiveTests.check(names[b - 1].equals(d.bracketName(b)), "Bracket " + b + " is " + names[b - 1] + ": " + d.bracketName(b));
        LiveTests.check(d.turns(1) == 9 && d.turns(2) == 8 && d.turns(3) == 7 && d.turns(4) == 5 && d.turns(5) == 0, "turn expectations 9 / 8 / 7 / 5 / fast");

        // the checklist: five brackets, five limits each, the cards responsible
        JsonArray cl = fast1.getAsJsonArray("checklist");
        LiveTests.check(cl.size() == 5, "checklist has five brackets");
        JsonObject b3 = cl.get(2).getAsJsonObject(), b4 = cl.get(3).getAsJsonObject();
        LiveTests.check(!b3.get("pass").getAsBoolean() && b4.get("pass").getAsBoolean(), "Mana Vault fails Bracket 3, passes Bracket 4");
        JsonObject fastRow = null;
        for (com.google.gson.JsonElement e : b3.getAsJsonArray("limits")) if (e.getAsJsonObject().get("id").getAsString().equals("fastMana")) fastRow = e.getAsJsonObject();
        LiveTests.check(fastRow != null && !fastRow.get("pass").getAsBoolean() && fastRow.get("limit").getAsInt() == 0 && fastRow.getAsJsonArray("cards").get(0).getAsString().equals("Mana Vault"),
                "Bracket 3 fast-mana row: 1/0, Mana Vault: " + fastRow);
        // the data file's limits table matches the code
        JsonObject raw = JsonParser.parseString(Files.readString(LiveTests.bridge.resolve("web/app/data/commander-brackets.json"), StandardCharsets.UTF_8)).getAsJsonObject().getAsJsonObject("limits");
        for (int b = 1; b <= 5; b++) {
            String k = String.valueOf(b);
            LiveTests.check(BracketAnalyzer.gcLimit(b) == (raw.getAsJsonObject("gameChangers").has(k) ? raw.getAsJsonObject("gameChangers").get(k).getAsInt() : BracketAnalyzer.NO_LIMIT), "GC limit B" + b + " matches the file");
            LiveTests.check(BracketAnalyzer.fastLimit(b) == (raw.getAsJsonObject("fastMana").has(k) ? raw.getAsJsonObject("fastMana").get(k).getAsInt() : BracketAnalyzer.NO_LIMIT), "fast limit B" + b + " matches the file");
            LiveTests.check(BracketAnalyzer.extraLimit(b) == (raw.getAsJsonObject("extraTurns").has(k) ? raw.getAsJsonObject("extraTurns").get(k).getAsInt() : BracketAnalyzer.NO_LIMIT), "extra limit B" + b + " matches the file");
            LiveTests.check(BracketAnalyzer.comboLimit(b) == (raw.getAsJsonObject("twoCardCombos").has(k) ? raw.getAsJsonObject("twoCardCombos").get(k).getAsInt() : BracketAnalyzer.NO_LIMIT), "combo limit B" + b + " matches the file");
            LiveTests.check(BracketAnalyzer.mldLimit(b) == (raw.getAsJsonObject("massLandDenial").has(k) ? raw.getAsJsonObject("massLandDenial").get(k).getAsInt() : BracketAnalyzer.NO_LIMIT), "MLD limit B" + b + " matches the file");
        }

        // stepping down: the fewest cuts, a combo-piece Game Changer counts twice, the plan reaches the bracket
        List<BracketAnalyzer.Card> big = deck("Thassa's Oracle", "Demonic Consultation", "Rhystic Study", "Mana Vault", "Time Warp" + et, "Temporal Manipulation" + et);
        JsonObject a = BracketAnalyzer.analyze(big, d);
        LiveTests.check(a.get("bracket").getAsInt() == 4, "Oracle + Consultation + Rhystic + Mana Vault + 2 extra turns = Bracket 4: " + a.get("label"));
        JsonObject down = a.getAsJsonObject("stepDown");
        System.out.println("  step down to 3: " + down);
        LiveTests.check(down.get("to").getAsInt() == 3 && down.get("reaches").getAsBoolean(), "the step-down plan reaches Bracket 3: " + down);
        LiveTests.check(down.get("count").getAsInt() == 3, "three cuts: Mana Vault, one combo piece, one extra-turn card: " + down.get("cuts"));
        LiveTests.check(down.toString().contains("Mana Vault"), "Mana Vault is cut for Bracket 3");
        JsonObject to2 = a.getAsJsonObject("toReach").getAsJsonObject("2");
        LiveTests.check(to2.get("reaches").getAsBoolean() && to2.get("count").getAsInt() == 5, "Bracket 2: Mana Vault, Rhystic Study, both combo pieces are Game Changers (one cut breaks the combo), one extra turn: " + to2.get("cuts"));
        // a Game Changer commander cannot be cut: blocked, said plainly
        List<BracketAnalyzer.Card> tg = new ArrayList<>();
        tg.add(new BracketAnalyzer.Card("Tergrid, God of Fright // Tergrid's Lantern", 1, "", true));
        for (int i = 0; i < 99; i++) tg.add(new BracketAnalyzer.Card("Swamp", 1, "", false, true));
        JsonObject tga = BracketAnalyzer.analyze(tg, d);
        LiveTests.check(tga.get("bracket").getAsInt() == 3 && !tga.getAsJsonObject("stepDown").get("reaches").getAsBoolean()
                && tga.getAsJsonObject("stepDown").getAsJsonArray("blocked").toString().contains("commander"), "Tergrid as commander: Bracket 2 is blocked by the commander: " + tga.get("stepDown"));
        // a fast-mana land: a basic land in its place
        List<BracketAnalyzer.Card> tomb = deck("Ancient Tomb");
        JsonObject ta = BracketAnalyzer.analyze(tomb, d);
        JsonObject tc = ta.getAsJsonObject("stepDown").getAsJsonArray("cuts").get(0).getAsJsonObject();
        LiveTests.check(ta.get("bracket").getAsInt() == 4 && tc.get("land").getAsBoolean() && tc.get("replaceWith").getAsString().contains("basic land"), "Ancient Tomb: Bracket 4, swap for a basic land: " + tc);

        // the Commander banned list of Dec 14 2026 (engine/patches/forge-gui/res/formats/Casual/Commander.txt)
        forge.game.GameFormat cf = forge.model.FModel.getFormats().get("Commander");
        LiveTests.check(cf != null && !cf.getBannedCardNames().contains("Griselbrand") && !cf.getBannedCardNames().contains("Sylvan Primordial"),
                "Griselbrand and Sylvan Primordial are legal in Forge's Commander format");
        for (String banned : List.of("Iona, Shield of Emeria", "Sundering Titan", "Jeweled Lotus"))
            LiveTests.check(cf.getBannedCardNames().contains(banned), banned + " is still banned in Commander");
        LiveTests.check(!cf.getBannedCardNames().contains("Biorhythm"), "Biorhythm stays legal (unbanned Feb 2026)");
        forge.item.PaperCard gris = forge.model.FModel.getMagicDb().getCommonCards().getCard("Griselbrand");
        LiveTests.check(gris != null && forge.deck.DeckFormat.Commander.isLegalCard(gris), "Griselbrand passes Forge's Commander deck check");

        // a downloaded list (names only, newer date) keeps the fast-mana category
        List<String> names2 = new ArrayList<>(d.gameChangers.values());
        BracketAnalyzer.Data dl = d.withGameChangers(names2, "2027-03-08", "2027-03-08", "downloaded");
        LiveTests.check(dl.fastMana.size() == 12 && dl.isFastMana("Mox Opal") && "downloaded".equals(dl.origin), "a downloaded list keeps the 12 fast-mana cards");
        names2.remove("Mox Opal");
        BracketAnalyzer.Data dl2 = d.withGameChangers(names2, "2027-03-08", "2027-03-08", "downloaded");
        LiveTests.check(!dl2.isFastMana("Mox Opal"), "a card dropped from the Game Changers list stops counting as fast mana");

        // an old cached answer is worked out again: precon cache key and per-entry rules version
        int nPrecons = 3;
        JsonObject old = new JsonObject();
        old.addProperty("key", d.listDate + "|" + d.gameChangers.size() + "|" + d.massLandDenial.size() + "|" + d.combos.size() + "|" + nPrecons);   // the pre-2026-12 key format
        JsonObject pre = new JsonObject();
        JsonObject oldEntry = new JsonObject();
        oldEntry.addProperty("bracket", 4);
        oldEntry.addProperty("name", "Optimized");
        oldEntry.addProperty("gc", 4);
        oldEntry.addProperty("applies", true);
        pre.add("Old Precon", oldEntry);
        old.add("precons", pre);
        LiveTests.check(!ValuePack.cacheCurrent(old, d, nPrecons), "a precon cache in the old key format is not used");
        JsonObject sameKeyOldEntry = old.deepCopy();
        sameKeyOldEntry.addProperty("key", ValuePack.cacheKey(d, nPrecons));
        LiveTests.check(!ValuePack.cacheCurrent(sameKeyOldEntry, d, nPrecons), "an entry without the rules version (\"Optimized\") is not used either");
        JsonObject fresh = new JsonObject();
        fresh.addProperty("key", ValuePack.cacheKey(d, nPrecons));
        JsonObject fp = new JsonObject();
        fp.add("New Precon", BracketAnalyzer.brief(BracketAnalyzer.analyze(deck("Rhystic Study"), d)));
        fresh.add("precons", fp);
        LiveTests.check(ValuePack.cacheCurrent(fresh, d, nPrecons), "a cache written under the current rules is used");
        LiveTests.check(!ValuePack.answerKey(d).equals(d.listDate), "the deck-answer key carries the rules version: " + ValuePack.answerKey(d));
        // the whole thing through ValuePack with a scratch data folder holding an old precon-brackets.json and an old game-changers.json
        Path dir = Files.createTempDirectory("proliferate-brackets-test");
        try {
            Files.writeString(dir.resolve("precon-brackets.json"), old.toString(), StandardCharsets.UTF_8);
            JsonObject oldDl = new JsonObject();
            oldDl.addProperty("listDate", "2026-03-01");
            JsonArray gcOld = new JsonArray();
            for (int i = 0; i < 25; i++) gcOld.add("Card " + i);
            oldDl.add("gameChangers", gcOld);
            Files.writeString(dir.resolve("game-changers.json"), oldDl.toString(), StandardCharsets.UTF_8);
            ValuePack vp = new ValuePack(dir.resolve("my-decks").toFile(), LiveTests.bridge.resolve("web/app"));
            vp.setRecords(dir.resolve("records.json"));
            BracketAnalyzer.Data used = vp.data();
            LiveTests.check("bundled".equals(used.origin) && used.gameChangers.size() == 59, "a downloaded list older than Dec 14 2026 is ignored: " + used.origin + " " + used.gameChangers.size());
            JsonObject newerDl = oldDl.deepCopy();
            newerDl.addProperty("listDate", "2027-01-01");
            JsonArray gcNew = new JsonArray();
            for (String n : d.gameChangers.values()) gcNew.add(n);
            newerDl.add("gameChangers", gcNew);
            Files.writeString(dir.resolve("game-changers.json"), newerDl.toString(), StandardCharsets.UTF_8);
            Files.setLastModifiedTime(dir.resolve("game-changers.json"), java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() + 5000));
            BracketAnalyzer.Data used2 = vp.data();
            LiveTests.check("downloaded".equals(used2.origin) && used2.fastMana.size() == 12, "a newer downloaded list wins and keeps fast mana: " + used2.origin + " " + used2.fastMana.size());
        } finally {
            CurveStats.setDir(null);
            try (var w = Files.walk(dir)) { w.sorted(java.util.Comparator.reverseOrder()).forEach(f -> f.toFile().delete()); }
        }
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
