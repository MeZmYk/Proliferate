// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import forge.card.CardRules;
import forge.model.FModel;

/**
 * R10 real curve tests (run from LiveTests: "realCurveCards", "realCurveDeck", "realCurveMeasured"):
 * effective cost and role of known cards from Forge's card scripts (RealCurve), a whole deck's curves and advice, and
 * the measured counters (CurveStats) from real all-AI games: first proactive play, mana used vs available, cards held,
 * commander turn, the aggregate, the per-deck store (file round trip) and the trackers' own time.
 */
final class RealCurveTests {
    private RealCurveTests() {}

    static CardRules rules(String name) {
        var pc = FModel.getMagicDb().getCommonCards().getCard(name);
        LiveTests.check(pc != null, "card in Forge's database: " + name);
        return pc.getRules();
    }

    static RealCurve.Info info(String name) {
        RealCurve.Info i = RealCurve.classify(rules(name));
        System.out.println("  " + name + ": " + i.role() + " " + i.tags() + ", " + i.printed() + " -> " + i.effective() + " (" + i.reason() + ")"
                + (i.notes().isEmpty() ? "" : " notes " + i.notes()));
        return i;
    }

    static void expect(String name, String role, int printed, int effective) {
        RealCurve.Info i = info(name);
        LiveTests.check(i.role().equals(role), name + " role " + role + ": " + i.role());
        LiveTests.check(i.printed() == printed, name + " printed " + printed + ": " + i.printed());
        LiveTests.check(i.effective() == effective, name + " effective " + effective + ": " + i.effective());
    }

    static void cards() throws Exception {
        expect("Swiftfoot Boots", RealCurve.PROACTIVE, 2, 3);
        LiveTests.check(info("Swiftfoot Boots").reason().equals("cast 2 + equip 1 = plays like a 3"), "Boots reason reads as the post says");
        LiveTests.check(info("Swiftfoot Boots").tags().contains("protection"), "Boots tagged protection");
        expect("Lightning Greaves", RealCurve.PROACTIVE, 2, 2);
        expect("Sol Ring", RealCurve.RAMP, 1, 1);
        expect("Arcane Signet", RealCurve.RAMP, 2, 2);
        expect("Llanowar Elves", RealCurve.RAMP, 1, 1);
        expect("Counterspell", RealCurve.REACTIVE, 2, 2);
        LiveTests.check(info("Counterspell").tags().contains("counter"), "Counterspell tagged counter");
        expect("Swords to Plowshares", RealCurve.REACTIVE, 1, 1);
        LiveTests.check(info("Swords to Plowshares").tags().contains("removal"), "Swords tagged removal");
        expect("Beast Within", RealCurve.REACTIVE, 3, 3);
        expect("Wrath of God", RealCurve.WIPE, 4, 4);
        expect("Toxic Deluge", RealCurve.WIPE, 3, 3);
        expect("Cultivate", RealCurve.RAMP, 3, 3);
        expect("Rampant Growth", RealCurve.RAMP, 2, 2);
        expect("Demonic Tutor", RealCurve.TUTOR, 2, 2);
        expect("Harmonize", RealCurve.DRAW, 4, 4);
        expect("Rhystic Study", RealCurve.DRAW, 3, 3);
        expect("Fog", RealCurve.REACTIVE, 1, 1);
        expect("Heroic Intervention", RealCurve.REACTIVE, 2, 2);
        expect("Oblivion Ring", RealCurve.REACTIVE, 3, 3);
        // X spells: X = 3 for damage / draw, X = 2 otherwise
        expect("Fireball", RealCurve.REACTIVE, 1, 4);
        expect("Stroke of Genius", RealCurve.DRAW, 3, 6);
        // kicker: cheap kicker paid (Gatekeeper B on a 2-drop), an expensive one only noted (Burst Lightning 4 on a 1-drop)
        expect("Gatekeeper of Malakir", RealCurve.REACTIVE, 2, 3);   // R15 lab-advice: a creature that enters with removal is removal
        RealCurve.Info burst = info("Burst Lightning");
        LiveTests.check(burst.effective() == 1 && burst.notes().contains("kicked: 5 mana"), "Burst Lightning: 1, kicked 5 noted");
        expect("Everflowing Chalice", RealCurve.RAMP, 0, 2);   // multikicker once
        // MDFC with a land face, cycling land, channel land: lands with an option
        RealCurve.Info mdfc = info("Valakut Awakening");
        LiveTests.check(mdfc.land() && mdfc.landOption() && mdfc.role().equals(RealCurve.LAND) && mdfc.printed() == 3 && mdfc.effective() == 0,
                "Valakut Awakening: a land with a spell option: " + mdfc);
        RealCurve.Info moor = info("Barren Moor");
        LiveTests.check(moor.land() && moor.landOption() && moor.reason().contains("cycling"), "Barren Moor: land with cycling");
        RealCurve.Info ota = info("Otawara, Soaring City");
        LiveTests.check(ota.land() && ota.landOption() && ota.reason().contains("channel"), "Otawara: land with channel");
        RealCurve.Info forest = info("Forest");
        LiveTests.check(forest.land() && !forest.landOption(), "Forest: plain land");
        // auras: needs a target; a removal aura is reactive
        RealCurve.Info rancor = info("Rancor");
        LiveTests.check(rancor.needsTarget() && rancor.role().equals(RealCurve.PROACTIVE), "Rancor needs a target");
        LiveTests.check(info("Pacifism").role().equals(RealCurve.REACTIVE), "Pacifism is removal");
        // paid activation is the point; convoke / delve / affinity gently; free spells noted; wincons
        expect("Jalum Tome", RealCurve.DRAW, 3, 5);
        RealCurve.Info cruise = info("Treasure Cruise");
        LiveTests.check(cruise.effective() == 6 && cruise.reason().contains("delve"), "Treasure Cruise: delve about -2");
        RealCurve.Info fierce = info("Fierce Guardianship");
        LiveTests.check(fierce.free() && fierce.role().equals(RealCurve.REACTIVE), "Fierce Guardianship: free alternative cost noted");
        LiveTests.check(info("Thassa's Oracle").role().equals(RealCurve.WINCON), "Thassa's Oracle is a wincon");
        LiveTests.check(info("Craterhoof Behemoth").role().equals(RealCurve.WINCON), "Craterhoof is a finisher");
        LiveTests.check(info("Grizzly Bears").role().equals(RealCurve.PROACTIVE) && info("Grizzly Bears").effective() == 2, "Grizzly Bears: a plain 2-drop");
        LiveTests.check(info("Solemn Simulacrum").role().equals(RealCurve.RAMP), "Solemn: ramp");
        // R10 real curve (R11): fixes found on the owner's decks: modal spells read every mode, spell bounce, Treasure, free casts, split cards
        expect("Farewell", RealCurve.WIPE, 6, 6);
        expect("Austere Command", RealCurve.WIPE, 6, 6);
        expect("Deafening Clarion", RealCurve.WIPE, 3, 3);
        expect("Jeska's Will", RealCurve.RAMP, 3, 3);
        expect("Reprieve", RealCurve.REACTIVE, 2, 2);
        expect("Smothering Tithe", RealCurve.RAMP, 4, 4);
        LiveTests.check(!info("Survival Cache").free() && !info("Sunforger").free() && !info("Whispering Madness").free(), "rebound / cipher / Sunforger are not free casts");
        LiveTests.check(info("Flawless Maneuver").free(), "Flawless Maneuver is still a free cast");
        RealCurve.Info find = info("Find // Finality");
        LiveTests.check(find.printed() == 8 && find.effective() == 2 && find.reason().contains("split card"), "Find // Finality plays like a 2: " + find);
        // the "proactive play" test used by the measured counters
        LiveTests.check(info("Grizzly Bears").proactivePermanent() && info("Swiftfoot Boots").proactivePermanent(), "creatures and equipment are proactive plays");
        LiveTests.check(!info("Sol Ring").proactivePermanent() && !info("Llanowar Elves").proactivePermanent() && !info("Oblivion Ring").proactivePermanent()
                && !info("Counterspell").proactivePermanent(), "rocks, dorks, removal and instants are not");
    }

    /** A whole deck: curves (commander out, MDFC in the printed curve only), roles, advice. */
    static void deck() throws Exception {
        String list = String.join("\n", "Commander", "1 Atraxa, Praetors' Voice", "Deck", "1 Swiftfoot Boots", "1 Sol Ring", "1 Counterspell",
                "1 Swords to Plowshares", "1 Llanowar Elves", "1 Lightning Greaves", "1 Fireball", "1 Burst Lightning",
                "1 Valakut Awakening", "1 Grizzly Bears", "1 Wrath of God", "1 Harmonize", "1 Demonic Tutor", "30 Forest", "29 Plains", "28 Island");
        JsonObject req = new JsonObject();
        req.addProperty("text", list);
        req.addProperty("name", "Curve test");
        DeckImport.Result r = TesterServer.parsePasted(req, true);
        forge.deck.Deck deck = r.deck() != null ? r.deck() : r.parsed();
        LiveTests.check(deck != null, "deck parsed: " + r.problems());
        CurveStats.setDir(null);
        JsonObject a = CurveStats.answer(deck);
        System.out.println("  summary " + a.get("summary") + "\n  roles " + a.get("roles") + "\n  advice " + a.get("advice"));
        LiveTests.check(a.get("estimated").getAsBoolean(), "labelled estimated");
        JsonObject s = a.getAsJsonObject("summary");
        LiveTests.check(s.get("spells").getAsInt() == 12, "12 nonland, non-commander cards: " + s);
        LiveTests.check(s.get("mdfcLands").getAsInt() == 1 && s.get("landsWithOptions").getAsInt() == 1, "Valakut Awakening is a land with an option");
        int printedTotal = 0, effTotal = 0;
        for (JsonElement e : a.getAsJsonArray("printed")) printedTotal += e.getAsJsonObject().get("total").getAsInt();
        for (JsonElement e : a.getAsJsonArray("effective")) effTotal += e.getAsJsonObject().get("total").getAsInt();
        LiveTests.check(printedTotal == 13 && effTotal == 12, "printed curve has the MDFC face (13), effective does not (12): " + printedTotal + "/" + effTotal);
        JsonObject b3 = a.getAsJsonArray("effective").get(3).getAsJsonObject();
        LiveTests.check(b3.get("proactive").getAsInt() >= 1, "Swiftfoot Boots sits at 3 in the effective curve: " + b3);
        boolean commanderListed = false;
        for (JsonElement e : a.getAsJsonArray("cards")) commanderListed |= e.getAsJsonObject().has("commander");
        LiveTests.check(commanderListed, "the commander is listed (but not in the curves)");
        boolean boots = false;
        for (JsonElement e : a.getAsJsonArray("advice")) boots |= e.getAsString().startsWith("Swiftfoot Boots plays more like a 3-drop");
        LiveTests.check(boots, "advice names Swiftfoot Boots as a 3-drop: " + a.get("advice"));
        LiveTests.check(a.getAsJsonObject("measured").getAsJsonObject("test").get("games").getAsInt() == 0, "no games yet");
    }

    /** Real all-AI games: the counters are there and make sense; the aggregate, the store and the trackers' cost. */
    static void measured() throws Exception {
        Path dir = Files.createTempDirectory("real-curve");
        CurveStats.setDir(dir);
        Path out = Files.createTempDirectory("real-curve-results");
        DeckTester.Config cfg = new DeckTester.Config();
        cfg.seats.addAll(List.of("example-mutant-menace.txt", "random", "random", "random"));
        cfg.games = 4;
        cfg.maxRounds = 8;
        cfg.threads = 2;
        cfg.myDecks = LiveTests.bridge.resolve("../my-decks").toString();
        cfg.results = out.toString();
        long nanos0 = CurveStats.NANOS.sum(), t0 = System.nanoTime();
        JsonObject s = new DeckTester(cfg, new DeckTester.Progress()).run();
        long wall = System.nanoTime() - t0, mine = CurveStats.NANOS.sum() - nanos0;
        System.out.printf("  4 games in %.1f s; trackers took %.1f ms (%.3f%% of the wall time, over 2 threads)%n", wall / 1e9, mine / 1e6, 100.0 * mine / wall);
        LiveTests.check(mine < wall / 100, "trackers cost under 1% of the run");
        JsonObject rc = s.getAsJsonObject("yourMana").getAsJsonObject("realCurve");
        System.out.println("  realCurve " + rc);
        LiveTests.check(rc.get("games").getAsInt() == 4, "4 games aggregated");
        JsonArray mt = rc.getAsJsonObject("manaUse").getAsJsonArray("byTurn");
        JsonObject t1 = mt.get(0).getAsJsonObject();
        // R10 real curve (R11): a turn-1 tapland legitimately gives 0 available mana, so 4 games can average below 1 on
        // turn 1; check that mana is counted by turn 3 instead (a 50-game Firesong run measured 0.9 / 2.1 / 3.1 on turns 1-3)
        JsonObject t3 = mt.get(2).getAsJsonObject();
        LiveTests.check(t1.get("games").getAsInt() == 4 && t1.get("avail").getAsDouble() <= 3, "turn 1: at most a few mana available: " + t1);
        LiveTests.check(t3.get("avail").getAsDouble() >= 1.5 && t3.get("avail").getAsDouble() >= t1.get("avail").getAsDouble(), "turn 3: mana available is counted and growing: " + t3);
        for (JsonElement e : mt) {
            JsonObject t = e.getAsJsonObject();
            if (t.get("games").getAsInt() == 0 || t.get("pct").isJsonNull()) continue;
            LiveTests.check(t.get("pct").getAsDouble() >= 0 && t.get("pct").getAsDouble() <= 100, "turn " + t.get("turn") + " share 0-100: " + t);
            LiveTests.check(t.get("avail").getAsDouble() <= t.get("turn").getAsInt() + 4, "turn " + t.get("turn") + " available mana is sane: " + t);
        }
        double pct = rc.getAsJsonObject("manaUse").get("pct").getAsDouble();
        LiveTests.check(pct > 10 && pct <= 100, "mana used turns 1-6 is a real share: " + pct);
        JsonObject fp = rc.getAsJsonObject("firstProactive");
        LiveTests.check(!fp.get("avg").isJsonNull() && fp.get("avg").getAsDouble() >= 1 && fp.get("avg").getAsDouble() <= 8, "first proactive play found: " + fp);
        // the stored games of the deck: file written, read back by fingerprint
        LiveTests.check(Files.size(dir.resolve("real-curve.json")) > 0, "real-curve.json written next to the records");
        CurveStats.resetMemory();
        DeckImport.Result r = DeckImport.read(LiveTests.bridge.resolve("../my-decks/example-mutant-menace.txt").toFile(), true);
        JsonObject m = CurveStats.measured(r.deck());
        LiveTests.check(m.getAsJsonObject("test").get("games").getAsInt() == 4 && !m.get("olderList").getAsBoolean(), "4 test games stored for this exact list: " + m);
        // per-game records: held cards' turns are in order, spent counted
        JsonObject g = JsonParser.parseString(Files.readString(dir.resolve("real-curve.json"))).getAsJsonObject().getAsJsonObject("decks")
                .entrySet().iterator().next().getValue().getAsJsonObject().getAsJsonArray("games").get(0).getAsJsonObject();
        int spent = 0;
        for (JsonElement e : g.getAsJsonArray("spent")) spent += e.getAsInt();
        LiveTests.check(spent > 0, "mana spent counted (Forge's paid mana): " + g);
        for (var e : g.getAsJsonObject("held").entrySet()) {
            JsonArray h = e.getValue().getAsJsonArray();
            LiveTests.check(h.get(0).getAsInt() >= 1 && (h.get(1).getAsInt() < 0 || h.get(1).getAsInt() >= h.get(0).getAsInt()), "held turns in order: " + e);
        }
        // the aggregate on hand-made records
        List<JsonObject> fake = new ArrayList<>();
        fake.add(JsonParser.parseString("{'fp':2,'fpCard':'Grizzly Bears','avail':[1,2,3,4,5,6],'spent':[1,2,3,4,5,6],'held':{'Bad Card':[1,-1],'Good Card':[1,2]},'cmd':4,'turns':8}").getAsJsonObject());
        fake.add(JsonParser.parseString("{'fp':4,'fpCard':'Hill Giant','avail':[1,2,3,4,5,6],'spent':[0,0,0,2,5,9],'held':{'Bad Card':[2,-1],'Good Card':[1,1]},'cmd':0,'turns':6}").getAsJsonObject());
        JsonObject agg = CurveStats.aggregate(fake);
        System.out.println("  aggregate " + agg);
        LiveTests.check(agg.getAsJsonObject("firstProactive").get("avg").getAsDouble() == 3.0, "first proactive avg 3");
        LiveTests.check(agg.getAsJsonObject("firstProactive").get("pctByTurn2").getAsDouble() == 50.0, "by turn 2: 50%");
        // used = min(avail, spent): game 1 all 21, game 2 0+0+0+2+5+6 = 13 -> 34 of 42
        LiveTests.check(agg.getAsJsonObject("manaUse").get("pct").getAsDouble() == 81.0, "mana used 34/42 = 81%: " + agg.getAsJsonObject("manaUse"));
        JsonObject worst = agg.getAsJsonArray("stuck").get(0).getAsJsonObject();
        LiveTests.check(worst.get("card").getAsString().equals("Bad Card") && worst.get("pctNever").getAsDouble() == 100.0
                && worst.get("avgHeld").getAsDouble() == 6.5, "Bad Card stuck longest (8 and 5 turns, never cast): " + worst);
        LiveTests.check(agg.getAsJsonObject("commander").get("games").getAsInt() == 1 && agg.getAsJsonObject("commander").get("avg").getAsDouble() == 4.0, "commander turn 4 in 1 game");
        JsonArray adv = CurveStats.measuredAdvice(m, CurveStats.baseline());
        LiveTests.check(adv.size() >= 1 && adv.get(0).getAsString().startsWith("On turns 1–6 you spent ") && adv.get(0).getAsString().contains("of the mana you had available"), "measured advice: " + adv);   // R17 lab: plain wording
        CurveStats.setDir(null);
    }
}
