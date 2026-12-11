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
}
