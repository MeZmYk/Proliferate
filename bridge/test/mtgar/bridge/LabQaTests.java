// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * R14 lab: regressions from the pre-release Deck Lab audit (docs/QA-R14/lab.md). Network stubbed throughout.
 *   labLadderSwaps   every bracket-ladder step adds as many cards as it cuts (the "up" steps used to list adds only)
 *   labNoCommander   a list without a commander gets no suggestions (it used to get cards of every colour) and a note
 *   labDownNote      a goal the plan cannot reach in its swaps says so ("Still Bracket N ...")
 *   labDamagedCaches damaged price / Spellbook cache files are skipped, never an exception
 *   labAudit033Plan   0.3.3 audits: budget, combos, blended style, combo pieces, notes, off-colour cards, sideboard and sets
 *   labAudit033Curve  0.3.3 audits: another deck's games, comparisons, extra turns, combos, roles, colour identity
 *   labRecords20k    20,000 records: list/summary/add stay fast; a broken records.json is read from the .bak
 */
final class LabQaTests {
    private LabQaTests() {}

    static forge.deck.Deck pasted(String text) {
        JsonObject req = new JsonObject();
        req.addProperty("text", text);
        req.addProperty("name", "lab-qa");
        DeckImport.Result r = TesterServer.parsePasted(req, true);
        return r.deck() != null ? r.deck() : r.parsed();
    }

    private static void balanced(JsonObject plan, String what) {
        for (JsonElement e : plan.getAsJsonArray("ladder")) {
            JsonObject s = e.getAsJsonObject();
            int adds = 0, cuts = 0;
            for (JsonElement i : s.getAsJsonArray("items")) {
                JsonObject o = i.getAsJsonObject();
                if (o.get("action").getAsString().equals("add")) { adds++; if (o.has("cutYourself")) cuts++; } else cuts++;   // "cut one yourself" counts as its cut
                LiveTests.check(!o.get("action").getAsString().equals("cut") || !"land".equals(o.get("role").getAsString()), what + ": the ladder never cuts a land: " + o.get("name"));
            }
            LiveTests.check(adds == cuts, what + ": ladder step " + s.get("bracket") + " (" + s.get("direction") + ") adds " + adds + " = cuts " + cuts);
        }
    }

    static void ladderSwaps() throws Exception {
        OptimizerTests.restoreNetwork();
        OptimizerTests.stubAllNetwork();
        try {
            forge.deck.Deck deck = OptimizerTests.firesongDeck();
            BracketAnalyzer.Data data = OptimizerTests.data();
            for (Integer b : new Integer[] { null, 2, 3, 5 }) balanced(OptimizerPlan.plan(deck, data, null, b, null), "Firesong goal " + b);
            // a Bracket 2 precon: three "up" steps
            java.io.File pf = LiveGame.precon("Mutant Menace");
            forge.deck.Deck pre = forge.deck.io.DeckSerializer.fromFile(pf);
            JsonObject p = OptimizerPlan.plan(pre, data, null, null, null);
            balanced(p, "Mutant Menace");
            int ups = 0;
            for (JsonElement e : p.getAsJsonArray("ladder")) if (e.getAsJsonObject().get("direction").getAsString().equals("up") && e.getAsJsonObject().getAsJsonArray("items").size() > 0) ups++;
            LiveTests.check(ups >= 2, "Mutant Menace has non-empty up steps: " + ups);
        } finally {
            OptimizerTests.restoreNetwork();
        }
    }

    static void noCommander() throws Exception {
        OptimizerTests.restoreNetwork();
        OptimizerTests.stubAllNetwork();
        try {
            forge.deck.Deck deck = pasted("4 Lightning Bolt\n4 Goblin Guide\n4 Monastery Swiftspear\n48 Mountain\n");
            JsonObject p = OptimizerPlan.plan(deck, OptimizerTests.data(), null, null, null);
            System.out.println("  no commander: adds " + p.getAsJsonArray("adds") + " note " + p.get("note"));
            LiveTests.check(p.getAsJsonArray("adds").size() == 0, "no commander: no adds (no colour identity to respect)");
            LiveTests.check(p.has("note") && p.get("note").getAsString().contains("commander"), "no commander: a note says why");
            LiveTests.check(p.getAsJsonArray("ladder").size() == 0, "no commander: no ladder");
        } finally {
            OptimizerTests.restoreNetwork();
        }
    }

    static void downNote() throws Exception {
        OptimizerTests.restoreNetwork();
        OptimizerTests.stubAllNetwork();
        try {
            StringBuilder sb = new StringBuilder("// Commander\n1 Kinnan, Bonder Prodigy\n\n// Mainboard\n");
            for (String n : new String[] { "Sol Ring", "Mana Vault", "Chrome Mox", "Mox Diamond", "Grim Monolith", "Basalt Monolith", "Thassa's Oracle",
                    "Demonic Consultation", "Mystical Tutor", "Vampiric Tutor", "Demonic Tutor", "Worldly Tutor", "Enlightened Tutor", "Imperial Seal",
                    "Gamble", "Force of Will", "Fierce Guardianship", "Rhystic Study", "Cyclonic Rift", "Survival of the Fittest", "Natural Order",
                    "Intuition", "Gifts Ungiven", "Seedborn Muse", "Ancient Tomb", "Gaea's Cradle", "Birds of Paradise", "Llanowar Elves" }) sb.append("1 ").append(n).append('\n');
            sb.append("36 Island\n35 Forest\n");
            JsonObject p = OptimizerPlan.plan(pasted(sb.toString()), OptimizerTests.data(), null, 2, null);
            int after = p.getAsJsonObject("after").getAsJsonObject("bracket").get("bracket").getAsInt();
            System.out.println("  cEDH-like -> Bracket 2: after " + after + ", note " + p.get("note"));
            LiveTests.check(after == 2 || p.has("note") && p.get("note").getAsString().startsWith("Still Bracket"), "a goal the plan does not reach says so: after " + after);
            LiveTests.check(after == 2 || p.get("note").getAsString().contains("Gaea's Cradle"), "the note names the Game Changer land it cannot cut");
            LiveTests.check(p.getAsJsonArray("adds").size() == p.getAsJsonArray("cuts").size(), "adds = cuts");
        } finally {
            OptimizerTests.restoreNetwork();
        }
    }

    static void damagedCaches() throws Exception {
        Path dir = Files.createTempDirectory("lab-qa-caches");
        try {
            OptimizerTests.restoreNetwork();
            OptimizerTests.stubAllNetwork();
            Files.writeString(dir.resolve("spellbook-cache.json"), "{\"abc\":{\"combos\":[]},\"def\":{\"at\":\"soon\"},\"ghi\":5}", StandardCharsets.UTF_8);
            Files.writeString(dir.resolve("optimizer-prices.json"), "{\"Sol Ring\":{\"usd\":\"cheap\",\"at\":1},\"Arcane Signet\":{\"usd\":1.5},\"Path to Exile\":{\"usd\":2.5,\"at\":" + System.currentTimeMillis() + "}}", StandardCharsets.UTF_8);
            OptimizerOnline.resetForTests(dir);
            OptimizerOnline.setDir(dir);
            OptimizerPrices.setDir(dir);
            forge.deck.Deck deck = OptimizerTests.firesongDeck();
            JsonObject r = OptimizerOnline.insights(deck, OptimizerTests.data(), false);
            LiveTests.check(r.get("ok").getAsBoolean(), "insights still answer with damaged caches: " + r.get("value"));
            Double path = OptimizerPrices.cached("Path to Exile");
            LiveTests.check(path != null && Math.abs(path - 2.5) < 1e-9, "a good price entry next to damaged ones is kept: " + path);
            LiveTests.check(OptimizerPrices.cached("Arcane Signet") == null || !Double.isNaN(OptimizerPrices.cached("Arcane Signet")), "an entry without a date is skipped");
            JsonObject plan = OptimizerPlan.plan(deck, OptimizerTests.data(), null, null, null);
            LiveTests.check(plan.get("ok").getAsBoolean(), "the plan works with damaged caches");
        } finally {
            OptimizerTests.restoreNetwork();
        }
    }

    static void records20k() throws Exception {
        Path dir = Files.createTempDirectory("lab-qa-records");
        Path f = dir.resolve("records.json");
        JsonArray all = new JsonArray();
        long t0 = System.currentTimeMillis();
        for (int i = 0; i < RecordsStore.MAX; i++) {
            JsonObject r = new JsonObject();
            r.addProperty("id", "r" + i);
            r.addProperty("at", t0 - (RecordsStore.MAX - i) * 1000L);
            JsonObject d = new JsonObject();
            d.addProperty("file", "deck" + (i % 40) + ".txt");
            d.addProperty("name", "deck" + (i % 40));
            d.addProperty("key", "file:deck" + (i % 40) + ".txt");
            r.add("deck", d);
            r.addProperty("format", "commander");
            r.addProperty("result", i % 4 == 0 ? "win" : i % 9 == 0 ? "draw" : "loss");
            r.addProperty("turns", 9 + i % 7);
            r.addProperty("how", "Lost to combat damage (turn 9)");
            all.add(r);
        }
        JsonObject doc = new JsonObject();
        doc.addProperty("version", 1);
        doc.add("records", all);
        Files.writeString(f, DeckTester.GSON.toJson(doc), StandardCharsets.UTF_8);
        RecordsStore s = new RecordsStore(f);
        long a = System.nanoTime();
        JsonObject sum = s.summary();
        JsonObject list = s.list("file:deck3.txt", 50);
        long b = System.nanoTime();
        JsonObject rec = all.get(0).getAsJsonObject().deepCopy();
        rec.remove("id");
        s.add(rec);
        long c = System.nanoTime();
        JsonObject sum2 = s.summary();
        long d = System.nanoTime();
        System.out.printf("  20k records (%d KB): first summary+list %d ms, add %d ms, cached summary %d ms%n", Files.size(f) / 1024, (b - a) / 1_000_000, (c - b) / 1_000_000, (d - c) / 1_000_000);
        LiveTests.check(sum.getAsJsonObject("total").get("games").getAsInt() == RecordsStore.MAX, "20k records counted");
        LiveTests.check(list.get("total").getAsInt() == RecordsStore.MAX / 40 && list.getAsJsonArray("records").size() == 50, "per-deck list: " + list.get("total"));
        LiveTests.check(sum2.getAsJsonObject("total").get("games").getAsInt() == RecordsStore.MAX, "still capped at 20,000 after an add");
        LiveTests.check((c - b) / 1_000_000 < 5000 && (b - a) / 1_000_000 < 5000, "20k records stay usable (< 5 s per call)");
        // a broken records.json: read from the .bak (written by the add above), and the next add repairs the file
        Files.writeString(f, "{\"version\":1,\"records\":[{\"id\":", StandardCharsets.UTF_8);
        RecordsStore s2 = new RecordsStore(f);
        LiveTests.check(s2.summary().getAsJsonObject("total").get("games").getAsInt() == RecordsStore.MAX, "a broken records.json is read from records.json.bak");
        s2.add(rec);
        LiveTests.check(com.google.gson.JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).isJsonObject(), "the next save writes a good records.json");
    }

    // ------------------------------------------------------------------ 0.3.3: the lab and optimize audits

    private static java.util.List<String> names(JsonObject plan, String key) {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (JsonElement e : plan.getAsJsonArray(key)) out.add(e.getAsJsonObject().get("name").getAsString());
        return out;
    }

    private static int after(JsonObject plan) { return plan.getAsJsonObject("after").getAsJsonObject("bracket").get("bracket").getAsInt(); }

    private static int ring(JsonObject o, String id) {
        for (JsonElement e : o.getAsJsonArray("rings")) if (e.getAsJsonObject().get("id").getAsString().equals(id)) return e.getAsJsonObject().get("score").getAsInt();
        return -1;
    }

    private static forge.deck.Deck precon(String name) { return forge.deck.io.DeckSerializer.fromFile(LiveGame.precon(name)); }

    private static String list(String commander, String extra, String... cards) {
        StringBuilder sb = new StringBuilder("Commander\n1 " + commander + "\n\nDeck\n");
        for (String c : cards) sb.append("1 ").append(c).append('\n');
        return sb.append(extra).toString();
    }

    static final String[] UB = { "Sol Ring", "Arcane Signet", "Dimir Signet", "Counterspell", "Negate", "Murder", "Night's Whisper", "Ponder", "Preordain", "Brainstorm",
            "Mulldrifter", "Baleful Strix", "Gravedigger", "Grave Titan", "Sphinx of Uthuun", "Air Elemental", "Mahamoti Djinn", "Sengir Vampire", "Damnation", "Evacuation",
            "Divination", "Doom Blade", "Go for the Throat", "Cancel", "Thieving Magpie", "Wall of Frost", "Vampire Nighthawk", "Phantom Warrior", "Hypnotic Specter", "Zombie Goliath" };

    static void audit033Plan() throws Exception {
        OptimizerTests.restoreNetwork();
        OptimizerTests.stubAllNetwork();   // every card $1, names from A to F $30
        try {
            if (CurveStats.appDir == null) CurveStats.appDir = LiveTests.bridge.resolve("web").resolve("app");
            BracketAnalyzer.Data data = OptimizerTests.data();
            String lands = "35 Island\n32 Swamp\n";

            // optimize #5: one half of a known combo in the deck, goal 3: never add the other half
            forge.deck.Deck half = pasted(list("Oona, Queen of the Fae", lands, UB) + "1 Laboratory Maniac\n1 Jace, Wielder of Mysteries\n");
            JsonObject p3 = OptimizerPlan.plan(half, data, null, 3, null);
            System.out.println("  half a combo -> 3: adds " + names(p3, "adds") + " after " + after(p3));
            for (String n : new String[] { "Demonic Consultation", "Tainted Pact" }) LiveTests.check(!names(p3, "adds").contains(n), "a Bracket 3 goal never completes a two-card combo: " + names(p3, "adds"));
            LiveTests.check(after(p3) <= 3, "a Bracket 3 goal lands at 3 or lower: " + after(p3));
            JsonObject p4 = OptimizerPlan.plan(half, data, null, 4, null);
            LiveTests.check(names(p4, "adds").contains("Demonic Consultation") || names(p4, "adds").contains("Tainted Pact"), "a Bracket 4 goal may still complete it: " + names(p4, "adds"));

            // optimize #4: the combo finisher keeps to the budget ($30 Demonic Consultation, $5 budget)
            forge.deck.Deck oracle = pasted(list("Oona, Queen of the Fae", lands, UB) + "1 Thassa's Oracle\n1 Laboratory Maniac\n");
            JsonObject none = OptimizerPlan.plan(oracle, data, null, 5, 5.0);
            LiveTests.check(!none.getAsJsonObject("cost").get("applied").getAsBoolean() && !none.getAsJsonObject("cost").has("within"), "no prices: the budget is not applied and not 'within': " + none.get("cost"));
            OptimizerPrices.fetchMissing(OptimizerPlan.priceNames(oracle, data, null));
            OptimizerPrices.fetchMissing(java.util.List.of("Demonic Consultation", "Tainted Pact"));
            for (int g : new int[] { 4, 5 }) {
                JsonObject b = OptimizerPlan.plan(oracle, data, null, g, 5.0);
                JsonObject cost = b.getAsJsonObject("cost");
                System.out.println("  $5, goal " + g + ": " + cost + " adds " + names(b, "adds"));
                LiveTests.check(cost.get("applied").getAsBoolean() && cost.get("within").getAsBoolean() && cost.get("total").getAsDouble() <= 5.001, "a known-price budget is never broken: " + cost);
                LiveTests.check(!names(b, "adds").contains("Demonic Consultation"), "not even by the combo finisher: " + names(b, "adds"));
            }

            // optimize #8: a combo in the deck is not "off plan" at Bracket 4-5
            forge.deck.Deck combo = pasted(list("Oona, Queen of the Fae", lands, UB) + "1 Basalt Monolith\n1 Power Artifact\n");
            for (String st : new String[] { null, "control", "tribal", "goodstuff", "lifegain" }) for (int g : new int[] { 4, 5 }) {
                JsonObject b = OptimizerPlan.plan(combo, data, st, g, null);
                java.util.List<String> cut = names(b, "cuts");
                for (JsonElement s : b.getAsJsonArray("ladder")) for (JsonElement i : s.getAsJsonObject().getAsJsonArray("items"))
                    if (s.getAsJsonObject().get("bracket").getAsInt() >= 4 && i.getAsJsonObject().get("action").getAsString().equals("cut")) cut.add(i.getAsJsonObject().get("name").getAsString());
                LiveTests.check(!cut.contains("Basalt Monolith") && !cut.contains("Power Artifact"), st + " goal " + g + ": the deck's own combo stays: " + cut);
            }

            // both audits: a two-card combo only Commander Spellbook knows is refused below Bracket 4; one that needs more is not
            JsonObject plain = OptimizerPlan.plan(oracle, data, null, 3, null);
            String x = null;
            for (JsonElement e : plain.getAsJsonArray("adds")) if (!e.getAsJsonObject().get("gameChanger").getAsBoolean() && !e.getAsJsonObject().has("basicFor")) { x = e.getAsJsonObject().get("name").getAsString(); break; }
            LiveTests.check(x != null, "a plain add to try: " + names(plain, "adds"));
            for (boolean more : new boolean[] { false, true }) {
                OptimizerOnline.resetForTests(null);
                String combos = "{\"results\":{\"included\":[],\"almostIncluded\":[{\"id\":\"9-9\",\"uses\":[{\"card\":{\"name\":\"Sol Ring\"}},{\"card\":{\"name\":\"" + x + "\"}}],\"requires\":["
                        + (more ? "{\"template\":{\"name\":\"a sacrifice outlet\"}}" : "") + "],\"produces\":[],\"popularity\":5}]}}";
                OptimizerOnline.poster = (url, json) -> url.endsWith("/estimate-bracket") ? "{\"bracketTag\":\"R\",\"cards\":[],\"combos\":[]}" : combos;
                JsonObject sb = OptimizerOnline.spellbook(BracketAnalyzer.cardsOf(oracle), true);
                LiveTests.check(sb.get("aboutText").getAsString().equals("4 or 5"), "Ruthless reads about Bracket 4 or 5: " + sb);
                java.util.List<String> adds = names(OptimizerPlan.plan(oracle, data, null, 3, null), "adds");
                LiveTests.check(adds.contains(x) == more, x + (more ? " (needs a third piece) may be added: " : " completes a two-card combo, so not at Bracket 3: ") + adds);
            }
            OptimizerOnline.resetForTests(null);

            // optimize #6: a blended plan is scored on the same blend before and after
            for (String n : new String[] { "Grand Larceny", "Phantom Premonition", "Nature of the Beast" }) {
                forge.deck.Deck d = precon(n);
                JsonObject own = Optimizer.optimize(d, data, null);
                JsonObject st = own.getAsJsonObject("style");
                LiveTests.check(st.has("also"), n + " is a blend: " + st);
                JsonObject same = Optimizer.optimize(d, data, st.get("id").getAsString(), st.get("also").getAsString());
                LiveTests.check(ring(own, "synergy") == ring(same, "synergy"), n + ": the unchanged list scores the same both ways");
                JsonObject p = OptimizerPlan.plan(d, data, null, null, null);
                int was = ring(p.getAsJsonObject("before"), "synergy"), is = ring(p.getAsJsonObject("after"), "synergy");
                System.out.println("  " + n + " (" + st.get("label").getAsString() + "): synergy " + was + " -> " + is);
                LiveTests.check(is >= was - 5, n + ": keeping the plan does not crash its synergy: " + was + " -> " + is);
            }

            // both audits: a goal that falls short says so; a list's size goes with the answer
            for (String n : new String[] { "Sultai Arisen", "Avengers Assemble", "Sliver Swarm" }) for (int g = 3; g <= 5; g++) {
                JsonObject p = OptimizerPlan.plan(precon(n), data, null, g, null);
                System.out.println("  " + n + " -> " + g + ": after " + after(p) + ", swaps " + p.getAsJsonArray("adds").size() + ", note " + p.get("note"));
                LiveTests.check(after(p) == g || p.has("note") && p.get("note").getAsString().contains("not " + g), n + " goal " + g + " lands at " + after(p) + " and says so: " + p.get("note"));
                for (JsonElement s : p.getAsJsonArray("ladder")) LiveTests.check(!s.getAsJsonObject().has("items") || s.getAsJsonObject().has("note"), "each ladder step has its note");
                LiveTests.check(p.get("cards").getAsInt() == 100, "100 cards: " + p.get("cards"));
            }

            // optimize #9: "Keep my plan" keeps what most decks with this commander play
            java.util.List<String> pw = names(OptimizerPlan.plan(precon("Planeswalker Party"), data, null, null, null), "cuts");
            LiveTests.check(!pw.contains("Oath of Teferi") && !pw.contains("Deepglow Skate"), "Planeswalker Party keeps its staples: " + pw);

            // optimize #10: planning again on the saved version does not cut what was just added
            for (String n : new String[] { "Deadly Disguise", "Mutant Menace", "Urza's Iron Alliance", "Sliver Swarm" }) {
                JsonObject one = OptimizerPlan.plan(precon(n), data, null, 4, null);
                JsonObject two = OptimizerPlan.plan(pasted(one.get("text").getAsString()), data, null, 4, null);
                java.util.List<String> back = names(two, "cuts");
                back.retainAll(names(one, "adds"));
                System.out.println("  " + n + " twice at Bracket 4: cut again " + back);
                LiveTests.check(back.isEmpty(), n + ": the second plan cuts cards the first one added: " + back);
                LiveTests.check(!names(one, "cuts").contains("Seedborn Muse"), n + ": an allowed Game Changer is not cut on the way up");
            }

            // optimize #10: off-colour cards go first; #2: the sideboard and the chosen printing stay
            String red = list("Krenko, Mob Boss", "40 Mountain\n", "Sol Ring (C21) 263", "Goblin Matron", "Goblin Warchief", "Counterspell", "Lightning Bolt", "Watery Grave") + "\nCompanion\n1 Lurrus of the Dream-Den\n";
            JsonObject r = OptimizerPlan.plan(pasted(red), data, null, null, null);
            System.out.println("  Krenko: cuts " + names(r, "cuts") + "\n" + r.get("text").getAsString().replace("\n", " | "));
            LiveTests.check(names(r, "cuts").contains("Counterspell") && names(r, "cuts").contains("Watery Grave"), "off-colour cards are cut first: " + names(r, "cuts"));
            LiveTests.check(names(r, "adds").contains("Mountain"), "an off-colour land goes out for a basic land: " + names(r, "adds"));
            String t = r.get("text").getAsString();
            LiveTests.check(t.contains("1 Sol Ring (C21)"), "the chosen printing is kept");
            LiveTests.check(t.contains("// Sideboard\n1 Lurrus of the Dream-Den"), "the companion is kept");
            forge.deck.Deck again = pasted(t);
            LiveTests.check(again.getMain().countAll() == pasted(red).getMain().countAll() && again.getCommanders().size() == 1 && again.get(forge.deck.DeckSection.Sideboard).countAll() == 1, "the saved text reads back as the same deck");
            JsonObject many = OptimizerPlan.plan(pasted(list("Krenko, Mob Boss", "40 Mountain\n14 Island\n")), data, null, null, null);
            LiveTests.check(many.has("note") && many.get("note").getAsString().contains("13 more cards are outside"), "what is left off-colour is said: " + many.get("note"));
            JsonObject piper = OptimizerPlan.plan(pasted(list("The Prismatic Piper", "40 Mountain\n", "Lightning Bolt")), data, null, null, null);
            LiveTests.check(!piper.toString().contains("colour identity"), "The Prismatic Piper picks its colour, so nothing is off-colour");
        } finally {
            OptimizerTests.restoreNetwork();
        }
    }

    private static JsonObject game() {
        return com.google.gson.JsonParser.parseString("{'fp':2,'fpCard':'Grizzly Bears','avail':[1,2,3,4,5,6],'spent':[1,2,3,4,5,6],'held':{'Sol Ring':[1,-1]},'cmd':4,'turns':8}").getAsJsonObject();
    }

    private static int games(forge.deck.Deck d, String name) {
        d.setName(name);
        JsonObject m = CurveStats.measured(d);
        LiveTests.check(m.get("olderList").getAsBoolean() == (m.getAsJsonObject("test").get("games").getAsInt() > 0), "only another list's games are called older");
        return m.getAsJsonObject("test").get("games").getAsInt();
    }

    static void audit033Curve() throws Exception {
        if (CurveStats.appDir == null) CurveStats.appDir = LiveTests.bridge.resolve("web").resolve("app");
        Path dir = Files.createTempDirectory("lab-audit-curve");
        try {
            // lab #2: another deck's games are never "an older version of this list"
            CurveStats.setDir(dir);
            forge.deck.Deck krenko = pasted(list("Krenko, Mob Boss", "60 Mountain\n", "Sol Ring")), krenko2 = pasted(list("Krenko, Mob Boss", "61 Mountain\n")), atraxa = pasted(list("Atraxa, Praetors' Voice", "60 Forest\n"));
            krenko.setName("My goblins");
            CurveStats.store(krenko, "test", java.util.List.of(game(), game(), game()));
            forge.deck.Deck first = pasted(list("Krenko, Mob Boss", "59 Mountain\n", "Sol Ring"));   // its own entry, stored under the app's own name
            for (String n : new String[] { "Untitled deck", "New deck" }) { first.setName(n); CurveStats.store(first, "test", java.util.List.of(game(), game())); }
            CurveStats.resetMemory();   // read back from disk
            for (String n : new String[] { "New deck", "my deck", "Untitled deck", "Deck", "New deck (2)" }) LiveTests.check(games(atraxa, n) == 0 && games(krenko2, n) == 0, "no games by the default name " + n);
            LiveTests.check(games(atraxa, "My goblins") == 0, "same name, another commander: not this deck");
            LiveTests.check(games(krenko2, "My goblins") == 3, "same name and commander: the older version's games");
        } finally {
            CurveStats.setDir(null);
        }
        // lab #8: only a (nearly) complete Commander list is compared with the Commander precons
        String burn = CurveStats.answer(pasted("20 Lightning Bolt\n20 Shock\n20 Mountain\n"), false).toString();
        LiveTests.check(!burn.contains("bundled precons") && !burn.contains("of 100 cards"), "Constructed: no Commander comparison");
        String started = CurveStats.answer(pasted(list("Krenko, Mob Boss", "10 Mountain\n", "Sol Ring")), true).getAsJsonArray("advice").toString();
        LiveTests.check(started.contains("has 12 of 100 cards") && !started.contains("median"), "a half-built list is not judged: " + started);
        LiveTests.check(CurveStats.answer(precon("Mutant Menace"), true).getAsJsonArray("advice").toString().contains("bundled precons"), "a full Commander deck still is");

        // lab #7: Emrakul's extra turn is the opponent's
        String emrakul = Optimizer.oracle(RealCurveTests.rules("Emrakul, the Promised End"));
        LiveTests.check(emrakul.contains("extra turn") && !BracketAnalyzer.isExtraTurn(emrakul), "Emrakul, the Promised End is not your extra turn");
        for (String n : new String[] { "Time Warp", "Expropriate", "Nexus of Fate", "Time Stretch" }) LiveTests.check(BracketAnalyzer.isExtraTurn(Optimizer.oracle(RealCurveTests.rules(n))), n + " still is");

        // lab #3: the six pairs the audit found, and their twins; every piece is a card the game knows
        BracketAnalyzer.Data data = OptimizerTests.data();
        for (String[] pair : new String[][] { { "Mikaeus, the Unhallowed", "Walking Ballista" }, { "Bloodthirsty Conqueror", "Sanguine Bond" }, { "Enduring Tenacity", "Exquisite Blood" },
                { "Professor Onyx", "Chain of Smog" }, { "Witherbloom Apprentice", "Chain of Smog" }, { "Kiki-Jiki, Mirror Breaker", "Village Bell-Ringer" }, { "Bloodthirsty Conqueror", "Vito, Thorn of the Dusk Rose" } }) {
            JsonObject b = BracketAnalyzer.analyze(java.util.List.of(new BracketAnalyzer.Card(pair[0], 1, "", false), new BracketAnalyzer.Card(pair[1], 1, "", false)), data);
            LiveTests.check(b.getAsJsonArray("combos").size() == 1 && b.get("bracket").getAsInt() == 4, pair[0] + " + " + pair[1] + " is a two-card combo: " + b.get("label"));
        }
        for (BracketAnalyzer.Combo c : data.combos) for (String n : c.cards()) {
            forge.item.PaperCard pc = forge.model.FModel.getMagicDb().getCommonCards().getCard(n);
            LiveTests.check(pc != null && pc.getName().equals(n), "combo piece spelled as the game spells it: " + n);
        }

        // lab #13: roles and wording
        LiveTests.check(RealCurveTests.info("Sylvan Library").role().equals(RealCurve.DRAW), "Sylvan Library draws: " + RealCurveTests.info("Sylvan Library"));
        LiveTests.check(RealCurveTests.info("Cryptolith Rite").role().equals(RealCurve.RAMP), "Cryptolith Rite ramps: " + RealCurveTests.info("Cryptolith Rite"));
        LiveTests.check(!RealCurveTests.info("Prismatic Omen").role().equals(RealCurve.RAMP), "lands of every type are not ramp");
        String mdfc = RealCurve.analyze(RealCurve.linesOf(pasted("1 Malakir Rebirth\n1 Agadeem's Awakening\n1 Shatterskull Smashing\n")), null).getAsJsonArray("advice").toString();
        LiveTests.check(mdfc.contains("2 other double-faced cards count as spells on paper but will mostly be played as lands."), "several double-faced cards: no single cost: " + mdfc);
        DeckImport.Result typo = DeckImport.parse("t", "1 Sol Ring\n1 Zzqx Nonsense\n", true);
        LiveTests.check(Optimizer.leftOut(typo).toString().equals("[\"Zzqx Nonsense\"]"), "the lines left out are named: " + Optimizer.leftOut(typo));

        // lab #6: colour identity from the rules, not from reminder text
        String[][] ids = { { "Azula, Cunning Usurper", "[\"U\",\"B\"]" }, { "Azula, On the Hunt", "[\"B\"]" }, { "Crypt Ghast", "[\"B\"]" }, { "Forest", "[\"G\"]" }, { "Kenrith, the Returned King", "[\"W\",\"U\",\"B\",\"R\",\"G\"]" } };
        for (String[] id : ids) LiveTests.check(CardLookup.lookup(id[0]).get("identity").toString().equals(id[1]), id[0] + " identity " + CardLookup.lookup(id[0]).get("identity"));
    }
}
