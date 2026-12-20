// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.File;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * R11 optimizer tests (run from LiveTests: "optimizerScores", "optimizerInsights"): the Optimize tab's rings and
 * insights (Optimizer.java) on the owner's Firesong v6b list, plus the anchor formula itself.
 */
final class OptimizerTests {
    private OptimizerTests() {}

    static JsonObject firesong() throws Exception { return firesong(null); }

    static forge.deck.Deck firesongDeck() throws Exception {
        if (CurveStats.appDir == null) CurveStats.appDir = LiveTests.bridge.resolve("web").resolve("app");
        File f = LiveTests.bridge.resolve("..").resolve("my-decks").resolve("firesong-v6b.txt").toFile();
        LiveTests.check(f.isFile(), "my-decks/firesong-v6b.txt exists");
        DeckImport.Result r = DeckImport.read(f, true);
        forge.deck.Deck deck = r.deck() != null ? r.deck() : r.parsed();
        LiveTests.check(deck != null, "deck read: " + r.problems());
        deck.setName("firesong-v6b");
        return deck;
    }

    static BracketAnalyzer.Data data() throws Exception {
        return BracketAnalyzer.load(LiveTests.bridge.resolve("web").resolve("app").resolve("data").resolve("commander-brackets.json"), "bundled");
    }

    static JsonObject firesong(String style) throws Exception {
        if (CurveStats.appDir == null) CurveStats.appDir = LiveTests.bridge.resolve("web").resolve("app");
        File f = LiveTests.bridge.resolve("..").resolve("my-decks").resolve("firesong-v6b.txt").toFile();
        LiveTests.check(f.isFile(), "my-decks/firesong-v6b.txt exists");
        DeckImport.Result r = DeckImport.read(f, true);
        forge.deck.Deck deck = r.deck() != null ? r.deck() : r.parsed();
        LiveTests.check(deck != null, "deck read: " + r.problems());
        deck.setName("firesong-v6b");
        BracketAnalyzer.Data data = BracketAnalyzer.load(LiveTests.bridge.resolve("web").resolve("app").resolve("data").resolve("commander-brackets.json"), "bundled");
        JsonObject o = Optimizer.optimize(deck, data, style);
        System.out.println("  style " + o.get("style") + "\n  styles " + o.get("styles") + "\n  rings " + o.get("rings").getAsJsonArray().size() + ", cuts " + o.get("cuts") + "\n  needs " + o.get("needs")
                + "\n  themes " + o.get("themes") + "\n  intro " + o.getAsJsonObject("intro").get("text").getAsString().replace("\n", " | "));
        return o;
    }

    static JsonObject ring(JsonObject o, String id) {
        for (JsonElement e : o.getAsJsonArray("rings")) if (e.getAsJsonObject().get("id").getAsString().equals(id)) return e.getAsJsonObject();
        throw new AssertionError("no ring " + id);
    }

    static void scores() throws Exception {
        // the anchor formula: 0 -> 0, p25 -> 50, median -> 70, p75 -> 90, p75 + spread -> 100
        double[] q = { 4, 5, 7 };
        LiveTests.check(Optimizer.anchored(0, q) == 0 && Optimizer.anchored(4, q) == 50 && Optimizer.anchored(5, q) == 70
                && Optimizer.anchored(7, q) == 90 && Optimizer.anchored(10, q) == 100 && Optimizer.anchored(30, q) == 100, "anchor formula");
        LiveTests.check(Optimizer.word(49).equals("Low") && Optimizer.word(50).equals("OK") && Optimizer.word(75).equals("Strong"), "words");
        JsonObject o = firesong();
        LiveTests.check(o.get("ok").getAsBoolean() && o.get("estimated").getAsBoolean(), "ok and labelled estimated");
        LiveTests.check(o.getAsJsonArray("rings").size() == 8, "eight rings");
        for (String id : new String[] { "draw", "ramp", "lands", "interaction", "wipes", "protection", "curve" }) {
            JsonObject r = ring(o, id);
            int s = r.get("score").getAsInt();
            System.out.println("  " + id + " " + s + "% " + r.get("word").getAsString() + " (" + r.get("count").getAsInt() + ") " + r.get("detail").getAsString());
            LiveTests.check(s >= 0 && s <= 100, id + " score in 0-100: " + s);
        }
        JsonObject lands = ring(o, "lands");
        LiveTests.check(lands.get("count").getAsInt() >= 30 && lands.get("count").getAsInt() <= 42, "Firesong runs 30-42 lands: " + lands.get("count"));
        LiveTests.check(ring(o, "wipes").get("count").getAsInt() >= 3, "Firesong v6b has 3+ wipes (Blasphemous Act, Farewell, Deafening Clarion, Earthquake...)");
        LiveTests.check(ring(o, "wipes").getAsJsonArray("cards").toString().contains("Farewell"), "Farewell listed under wipes");
        JsonObject syn = ring(o, "synergy");
        LiveTests.check(syn.get("estimated").getAsBoolean() && !syn.get("score").isJsonNull(), "synergy scored and labelled estimated: " + syn.get("detail"));
        LiveTests.check(o.getAsJsonArray("themes").toString().contains("spells"), "Firesong's text gives the instants-and-sorceries theme");
        LiveTests.check(syn.get("score").getAsInt() >= 50, "a spells deck under Firesong scores at least OK on synergy: " + syn.get("score"));
    }

    static void insights() throws Exception {
        JsonObject o = firesong();
        for (JsonElement e : o.getAsJsonArray("cuts")) {
            JsonObject c = e.getAsJsonObject();
            LiveTests.check(c.get("suggestion").getAsBoolean() && !c.get("reason").getAsString().isBlank(), "each cut is a suggestion with a reason: " + c);
        }
        LiveTests.check(o.getAsJsonArray("cuts").size() <= 8, "at most 8 cut suggestions");
        for (JsonElement e : o.getAsJsonArray("needs")) LiveTests.check(e.getAsString().matches("^[+-]\\d+ .*|^Lower the curve.*"), "needs read '+N ...': " + e);
        JsonObject intro = o.getAsJsonObject("intro");
        LiveTests.check(intro.getAsJsonArray("commanders").toString().contains("Firesong and Sunspeaker"), "intro names the commander");
        LiveTests.check(intro.get("bracket").getAsString().startsWith("Bracket "), "intro has the bracket: " + intro.get("bracket"));
        LiveTests.check(intro.get("archetype").getAsString().startsWith("Spellslinger"), "archetype guess is Spellslinger: " + intro.get("archetype"));
        LiveTests.check(intro.get("text").getAsString().contains("Commander: Firesong and Sunspeaker") && intro.get("text").getAsString().contains("Roles: "), "copyable intro text");
    }

    /** R12: no style bias. Firesong (spellslinger / burn) must NOT be told to cut its burn, in its own plan or as burn. */
    static void styles() throws Exception {
        java.util.Set<String> burn = java.util.Set.of("Jaya's Immolating Inferno", "Lorehold Command", "Invoke Calamity", "Fiery Confluence", "Comet Storm");
        JsonObject auto = firesong(null);
        String cur = auto.getAsJsonObject("style").get("id").getAsString();
        LiveTests.check(auto.getAsJsonObject("style").get("mode").getAsString().equals("auto"), "no style given = the deck's own plan (auto)");
        LiveTests.check(cur.equals("spellslinger") || cur.equals("burn"), "Firesong's own plan reads as spellslinger or burn: " + cur);
        LiveTests.check(auto.getAsJsonObject("intro").get("archetype").getAsString().startsWith("Spellslinger"), "intro plan: " + auto.getAsJsonObject("intro").get("archetype"));
        int n = auto.getAsJsonArray("styles").size();
        LiveTests.check(n >= 3 && n <= 6, "3-6 styles suit the commander: " + n);
        String ids = auto.getAsJsonArray("styles").toString();
        LiveTests.check(ids.contains("\"spellslinger\"") && ids.contains("\"burn\""), "spellslinger and burn are offered for Firesong: " + ids);
        LiveTests.check(auto.getAsJsonArray("styles").get(0).getAsJsonObject().has("current"), "the first chip is the current plan");
        for (String style : new String[] { null, "spellslinger", "burn" }) {
            JsonObject o = style == null ? auto : firesong(style);
            for (JsonElement e : o.getAsJsonArray("cuts")) {
                JsonObject c = e.getAsJsonObject();
                String name = c.get("name").getAsString();
                LiveTests.check(!burn.contains(name), (style == null ? "own plan" : style) + ": burn is the plan, not a cut: " + c);
                LiveTests.check(!c.get("reason").getAsString().contains("interaction cards"), (style == null ? "own plan" : style) + ": no 'too much interaction' cut: " + c);
            }
            LiveTests.check(o.getAsJsonArray("onPlan").toString().contains("Jaya's Immolating Inferno") || !"burn".equals(style), "Jaya's Immolating Inferno is on plan for burn");
            int inter = ring(o, "interaction").get("score").getAsInt();
            LiveTests.check(inter >= 75, (style == null ? "own plan" : style) + ": lots of burn reads Strong, not as a problem: " + inter);
        }
        // the bands really follow the style
        JsonObject volt = firesong("voltron");
        LiveTests.check(volt.getAsJsonObject("style").get("mode").getAsString().equals("chosen") && volt.getAsJsonObject("style").get("id").getAsString().equals("voltron"), "a chosen style is used");
        LiveTests.check(ring(volt, "protection").get("detail").getAsString().contains("Voltron target"), "protection band is Voltron's: " + ring(volt, "protection").get("detail"));
        LiveTests.check(ring(volt, "synergy").get("score").getAsInt() < ring(auto, "synergy").get("score").getAsInt(), "a spells deck is less on plan as Voltron than as itself");
        JsonObject good = firesong("goodstuff");
        LiveTests.check(ring(good, "draw").get("detail").getAsString().contains("precons"), "good stuff keeps the precon quartiles");
        LiveTests.check(OptimizerStyles.STYLES.size() >= 17, "17+ style profiles: " + OptimizerStyles.STYLES.size());
        for (OptimizerStyles.Style s : OptimizerStyles.STYLES) LiveTests.check(s.wipes() != null && s.protection() != null && s.landsLo() <= s.landsHi() && s.share() > 0, "style " + s.id() + " is complete");
    }

    static JsonObject precon(String name, String style) throws Exception {
        if (CurveStats.appDir == null) CurveStats.appDir = LiveTests.bridge.resolve("web").resolve("app");
        File pf = LiveGame.precon(name);
        forge.deck.Deck deck = forge.deck.io.DeckSerializer.fromFile(pf);
        deck.setName(pf.getName().replaceFirst("\\.dck$", ""));
        return Optimizer.optimize(deck, data(), style);
    }

    /** R12 C3: the styles offered follow the commander (rules text, colour identity, creature types). */
    static void commanderStyles() throws Exception {
        String[][] cases = {
            { "Ahoy Mateys", "tribal" },          // Admiral Brass: Pirates
            { "Adaptive Enchantment", "enchantress" },   // Estrid
            { "Token Triumph", "tokens" },
            { "Reign of Dragons", "tribal" },
        };
        for (String[] c : cases) {
            JsonObject o = precon(c[0], null);
            String ids = o.getAsJsonArray("styles").toString();
            System.out.println("  " + c[0] + ": plan " + o.getAsJsonObject("style").get("label") + ", offered " + ids.replaceAll("\"blurb\":\"[^\"]*\",", "").replaceAll("\"why\":\"[^\"]*\",?", ""));
            int n = o.getAsJsonArray("styles").size();
            LiveTests.check(n >= 3 && n <= 6, c[0] + ": 3-6 styles: " + n);
            LiveTests.check(ids.contains("\"" + c[1] + "\""), c[0] + " is offered " + c[1] + ": " + ids);
        }
    }

    /**
     * 2026-12-18 (owner: "$24 to get to bracket 5 is unrealistic with the unpriced cards"): /cards/collection returns
     * Mox Diamond as its Magic Online-only Tempest Remastered printing (no USD price). The cheapest paper printing is
     * used instead, a "no price" answer is only fresh after that search ran, and a card with no paper price stays unpriced.
     */
    static void paperPrices() throws Exception {
        OptimizerPrices.resetForTests();
        int[] searches = {0};
        OptimizerPrices.fetcher = json -> "{\"data\":[{\"name\":\"Mox Diamond\",\"set\":\"tpr\",\"prices\":{\"usd\":null,\"usd_foil\":null,\"tix\":\"12.0\"}},"
                + "{\"name\":\"Sol Ring\",\"set\":\"c21\",\"prices\":{\"usd\":\"1.50\"}},"
                + "{\"name\":\"Digital Only Thing\",\"set\":\"pz2\",\"prices\":{\"usd\":null}}]}";
        OptimizerPrices.getter = url -> {
            searches[0]++;
            LiveTests.check(url.contains("game%3Apaper") && url.contains("order=usd") && url.contains("dir=asc"), "paper search asks for the cheapest paper printing: " + url);
            if (url.contains("Mox+Diamond")) return "{\"data\":[{\"name\":\"Mox Diamond\",\"set\":\"sth\",\"prices\":{\"usd\":\"1153.34\"},"
                    + "\"purchase_uris\":{\"tcgplayer\":\"https://www.tcgplayer.com/product/5382\"}}]}";
            return null;   // Scryfall's 404: no paper printing with a price
        };
        try {
            JsonObject r = OptimizerPrices.fetchMissing(java.util.List.of("Mox Diamond", "Sol Ring", "Digital Only Thing"));
            LiveTests.check(r.get("ok").getAsBoolean(), "prices ok: " + r);
            LiveTests.check(OptimizerPrices.cached("Mox Diamond") == 1153.34, "Mox Diamond priced from its paper printing: " + OptimizerPrices.cached("Mox Diamond"));
            LiveTests.check(OptimizerPrices.cached("Sol Ring") == 1.50, "a printing with a USD price is used as it is");
            LiveTests.check(Double.isNaN(OptimizerPrices.cached("Digital Only Thing")), "no paper price anywhere: still unpriced");
            LiveTests.check(searches[0] == 2, "one paper search per unpriced card, none for priced ones: " + searches[0]);
            LiveTests.check(OptimizerPrices.buy("Mox Diamond").get("tcgplayer").getAsString().contains("5382"), "the buy link points at the paper printing");
            LiveTests.check(OptimizerPrices.fresh("Mox Diamond") && OptimizerPrices.fresh("Digital Only Thing"), "both are fresh after the paper search");
            int before = searches[0];
            OptimizerPrices.fetchMissing(java.util.List.of("Mox Diamond", "Digital Only Thing"));
            LiveTests.check(searches[0] == before, "no second search within a day");
        } finally {
            OptimizerPrices.resetForTests();
            OptimizerPrices.fetcher = OptimizerPrices.HTTP_FETCHER;
        }
    }

    /** Scryfall stubbed: every card costs $1, except names starting with A-F cost $30 (so a budget has to choose). */
    static void stubPrices() {
        OptimizerPrices.resetForTests();
        OptimizerPrices.fetcher = json -> {
            com.google.gson.JsonObject req = com.google.gson.JsonParser.parseString(json).getAsJsonObject();
            com.google.gson.JsonArray data = new com.google.gson.JsonArray();
            for (JsonElement e : req.getAsJsonArray("identifiers")) {
                String n = e.getAsJsonObject().get("name").getAsString();
                JsonObject c = new JsonObject();
                c.addProperty("name", n);
                JsonObject pr = new JsonObject();
                pr.addProperty("usd", Character.toUpperCase(n.charAt(0)) <= 'F' ? "30.00" : "1.00");
                c.add("prices", pr);
                data.add(c);
            }
            JsonObject r = new JsonObject();
            r.add("data", data);
            return r.toString();
        };
    }

    static int cards(String text) {
        int n = 0;
        for (String l : text.split("\n")) if (l.matches("^\\d+ .*")) n += Integer.parseInt(l.substring(0, l.indexOf(' ')));
        return n;
    }

    static void printPlan(String what, JsonObject p) {
        StringBuilder sb = new StringBuilder("  " + what + ": goal " + p.get("goal") + " cost " + p.get("cost") + "\n");
        for (JsonElement e : p.getAsJsonArray("cuts")) sb.append("    - ").append(e.getAsJsonObject().get("name").getAsString()).append(": ").append(e.getAsJsonObject().get("why").getAsString()).append('\n');
        for (JsonElement e : p.getAsJsonArray("adds")) { JsonObject a = e.getAsJsonObject(); sb.append("    + ").append(a.get("name").getAsString()).append(" [").append(a.get("price")).append("] ").append(a.get("why").getAsString()).append(" | ").append(a.getAsJsonObject("synergy").get("label").getAsString()).append(" | ").append(a.get("does").getAsString()).append('\n'); }
        sb.append("    after: ").append(p.getAsJsonObject("after").get("bracket"));
        System.out.println(sb);
    }

    /** R12 C4-C6: one plan per goal (style + bracket + budget), the bracket ladder, prices with the network stubbed. */
    static void plan() throws Exception {
        stubPrices();
        try {
            forge.deck.Deck deck = firesongDeck();
            BracketAnalyzer.Data data = data();
            int size = cards(OptimizerPlan.text(deck));
            JsonObject p = OptimizerPlan.plan(deck, data, null, null, null);
            printPlan("Firesong, own plan", p);
            LiveTests.check(p.get("ok").getAsBoolean(), "plan ok");
            int adds = p.getAsJsonArray("adds").size(), cuts = p.getAsJsonArray("cuts").size();
            LiveTests.check(adds == cuts && adds <= OptimizerPlan.MAX_SWAPS, "adds = cuts <= 10: " + adds + "/" + cuts);
            LiveTests.check(cards(p.get("text").getAsString()) == size, "the upgraded list keeps the deck size " + size + ": " + cards(p.get("text").getAsString()));
            java.util.Set<String> in = new java.util.HashSet<>();
            for (forge.deck.DeckSection s : new forge.deck.DeckSection[] { forge.deck.DeckSection.Main, forge.deck.DeckSection.Commander })
                if (deck.has(s)) for (java.util.Map.Entry<forge.item.PaperCard, Integer> e : deck.get(s)) in.add(e.getKey().getName());
            for (JsonElement e : p.getAsJsonArray("adds")) {
                JsonObject a = e.getAsJsonObject();
                LiveTests.check(!in.contains(a.get("name").getAsString()), "an add is new to the deck: " + a.get("name"));
                LiveTests.check(!a.get("does").getAsString().isBlank() && !a.get("why").getAsString().isBlank() && a.has("synergy"), "each add says what it does, why, and its synergy: " + a);
                forge.item.PaperCard pc = forge.model.FModel.getMagicDb().getCommonCards().getCard(a.get("name").getAsString());
                LiveTests.check((pc.getRules().getColorIdentity().getColor() & ~(forge.card.MagicColor.WHITE | forge.card.MagicColor.RED)) == 0, "inside Firesong's colours: " + a.get("name"));
            }
            for (JsonElement e : p.getAsJsonArray("cuts")) LiveTests.check(!java.util.Set.of("Jaya's Immolating Inferno", "Lorehold Command", "Fiery Confluence").contains(e.getAsJsonObject().get("name").getAsString()), "own plan: burn not cut: " + e);
            com.google.gson.JsonArray ladder = p.getAsJsonArray("ladder");
            LiveTests.check(ladder.size() == 4, "ladder 2-5");
            int current = 0;
            for (JsonElement e : ladder) if (e.getAsJsonObject().get("current").getAsBoolean()) current++;
            LiveTests.check(current == 1, "one current step");
            for (JsonElement e : ladder) System.out.println("    ladder " + e.getAsJsonObject().get("bracket") + " " + e.getAsJsonObject().get("direction") + ": " + e.getAsJsonObject().getAsJsonArray("items").size() + " items, $" + e.getAsJsonObject().get("cost"));

            // Bracket 3 and 2: Game Changers cut down to the allowance; no combos left
            JsonObject b3 = OptimizerPlan.plan(deck, data, null, 3, null);
            printPlan("Firesong -> Bracket 3", b3);
            JsonObject a3 = b3.getAsJsonObject("after").getAsJsonObject("bracket");
            LiveTests.check(a3.get("gameChangers").getAsInt() <= 3 && a3.get("bracket").getAsInt() <= 3, "Bracket 3 plan lands at Bracket 3 or lower: " + a3);
            JsonObject b2 = OptimizerPlan.plan(deck, data, null, 2, null);
            JsonObject a2 = b2.getAsJsonObject("after").getAsJsonObject("bracket");
            LiveTests.check(a2.get("gameChangers").getAsInt() == 0 && a2.get("bracket").getAsInt() == 2, "Bracket 2 plan: no Game Changers: " + a2);
            for (JsonElement e : b2.getAsJsonArray("adds")) LiveTests.check(!e.getAsJsonObject().get("gameChanger").getAsBoolean(), "no Game Changer added at Bracket 2: " + e);

            // prices (stubbed network) and a budget
            JsonObject f = OptimizerPrices.fetchMissing(OptimizerPlan.priceNames(deck, data, null));
            System.out.println("  prices " + f);
            LiveTests.check(f.get("ok").getAsBoolean() && f.get("requests").getAsInt() >= 1, "prices fetched in batches: " + f);
            JsonObject again = OptimizerPrices.fetchMissing(OptimizerPlan.priceNames(deck, data, null));
            LiveTests.check(again.get("requests").getAsInt() == 0, "second time: all cached, no request: " + again);
            JsonObject cheap = OptimizerPlan.plan(deck, data, null, null, 5.0);
            printPlan("Firesong, $5", cheap);
            LiveTests.check(cheap.getAsJsonObject("cost").get("total").getAsDouble() <= 5.0 && cheap.getAsJsonObject("cost").get("within").getAsBoolean(), "a $5 budget is kept: " + cheap.get("cost"));
            LiveTests.check(cheap.getAsJsonObject("prices").get("loaded").getAsBoolean(), "prices loaded");

            // offline: a friendly answer, no exception
            OptimizerPrices.resetForTests();
            OptimizerPrices.fetcher = json -> { throw new java.net.ConnectException("offline"); };
            JsonObject off = OptimizerPrices.fetchMissing(java.util.List.of("Sol Ring"));
            LiveTests.check(!off.get("ok").getAsBoolean() && off.get("offline").getAsBoolean(), "offline is reported gently: " + off);

            // another commander: a tokens precon gets a tokens plan
            JsonObject t = OptimizerPlan.plan(forge.deck.io.DeckSerializer.fromFile(LiveGame.precon("Token Triumph")), data, "tokens", null, null);
            printPlan("Token Triumph as tokens", t);
            LiveTests.check(t.getAsJsonArray("adds").size() == t.getAsJsonArray("cuts").size(), "tokens plan balanced");
        } finally {
            OptimizerPrices.resetForTests();
            OptimizerPrices.fetcher = OptimizerPrices.HTTP_FETCHER;
        }
    }

    // ------------------------------------------------------------------ R13 online deck insights (network stubbed)

    /** Every network door of the insights, counted: Scryfall prices, Commander Spellbook, Scryfall bulk. */
    static final int[] NET = new int[3];

    static void stubAllNetwork() {
        java.util.Arrays.fill(NET, 0);
        stubPrices();
        OptimizerPrices.Fetcher prices = OptimizerPrices.fetcher;
        OptimizerPrices.fetcher = json -> { NET[0]++; return prices.post(json); };
        OptimizerOnline.poster = (url, json) -> {
            NET[1]++;
            LiveTests.check(json.contains("\"commanders\"") && json.contains("\"main\""), "Spellbook gets a deck body: " + json.substring(0, Math.min(80, json.length())));
            return url.endsWith("/estimate-bracket") ? CANNED_BRACKET : CANNED_COMBOS;
        };
        ScryfallBulk.getter = url -> { NET[2]++; throw new java.io.IOException("no bulk in this test"); };
    }

    static void restoreNetwork() {
        OptimizerPrices.resetForTests();
        OptimizerPrices.fetcher = OptimizerPrices.HTTP_FETCHER;
        OptimizerOnline.resetForTests(null);
        ScryfallBulk.resetForTests(null);
    }

    /** A canned estimate-bracket answer (the shape of Spellbook's EstimateBracketResult, API 7.6.1). */
    static final String CANNED_BRACKET = "{\"bracketTag\":\"S\",\"cards\":[{\"card\":{\"name\":\"Jeska's Will\"},\"quantity\":1,\"banned\":false,"
            + "\"gameChanger\":true,\"massLandDenial\":false,\"extraTurn\":false},{\"card\":{\"name\":\"Sol Ring\"},\"quantity\":1,\"banned\":false,"
            + "\"gameChanger\":false,\"massLandDenial\":false,\"extraTurn\":false}],\"combos\":[]}";
    /** A canned find-my-combos answer: one combo in the deck, one a card away, one two cards away (ignored). */
    static final String CANNED_COMBOS = "{\"count\":null,\"next\":null,\"previous\":null,\"results\":{\"identity\":\"RW\","
            + "\"included\":[{\"id\":\"1234-5678\",\"uses\":[{\"card\":{\"name\":\"Firesong and Sunspeaker\"},\"quantity\":1},{\"card\":{\"name\":\"Sol Ring\"},\"quantity\":1}],"
            + "\"produces\":[{\"feature\":{\"name\":\"Infinite damage\"},\"quantity\":1}],\"bracketTag\":\"P\",\"popularity\":900}],"
            + "\"almostIncluded\":[{\"id\":\"42-43\",\"uses\":[{\"card\":{\"name\":\"Sol Ring\"},\"quantity\":1},{\"card\":{\"name\":\"Basalt Monolith\"},\"quantity\":1}],"
            + "\"produces\":[{\"feature\":{\"name\":\"Infinite colorless mana\"},\"quantity\":1}],\"bracketTag\":\"S\",\"popularity\":500},"
            + "{\"id\":\"77-78\",\"uses\":[{\"card\":{\"name\":\"Zirda, the Dawnwaker\"},\"quantity\":1},{\"card\":{\"name\":\"Walking Ballista\"},\"quantity\":1}],"
            + "\"produces\":[],\"popularity\":100}],"
            + "\"almostIncludedByAddingColors\":[],\"includedByChangingCommanders\":[],\"almostIncludedByChangingCommanders\":[],\"almostIncludedByAddingColorsAndChangingCommanders\":[]}}";

    /** R13: switch OFF = no request of any kind (prices, Spellbook, bulk), cached data only, labelled offline. */
    static void insightsConsent() throws Exception {
        try {
            restoreNetwork();
            stubAllNetwork();
            forge.deck.Deck deck = firesongDeck();
            JsonObject r = OptimizerOnline.insights(deck, data(), false);
            System.out.println("  off: " + r.get("value") + " " + r.get("spellbook"));
            LiveTests.check(NET[0] == 0 && NET[1] == 0 && NET[2] == 0, "switch off: no network at all: " + java.util.Arrays.toString(NET));
            LiveTests.check(!r.get("online").getAsBoolean() && r.getAsJsonObject("value").get("stale").getAsBoolean(), "labelled offline: " + r.get("value"));
            LiveTests.check(r.getAsJsonObject("value").get("label").getAsString().startsWith("Offline estimate"), "offline label: " + r.get("value"));
            LiveTests.check(!r.getAsJsonObject("spellbook").get("ok").getAsBoolean() && r.getAsJsonObject("spellbook").get("off").getAsBoolean(), "no Spellbook answer while off");
            LiveTests.check(!r.getAsJsonObject("bulk").get("refreshing").getAsBoolean(), "no bulk refresh while off");
            LiveTests.check(!OptimizerOnline.allowed(com.google.gson.JsonParser.parseString("{}").getAsJsonObject())
                    && !OptimizerOnline.allowed(com.google.gson.JsonParser.parseString("{\"online\":false}").getAsJsonObject())
                    && OptimizerOnline.allowed(com.google.gson.JsonParser.parseString("{\"online\":true}").getAsJsonObject()), "the gate reads only \"online\": true");
            LiveTests.check(!ScryfallBulk.refreshIfStale(false), "bulk refresh refuses when off");
            // the plan itself never touches the network either
            OptimizerPlan.plan(deck, data(), null, null, null);
            LiveTests.check(NET[0] == 0 && NET[1] == 0 && NET[2] == 0, "the plan makes no request: " + java.util.Arrays.toString(NET));
            // ON once (stubbed), then OFF: the cached answers come back, labelled with their date, still no request
            OptimizerOnline.insights(deck, data(), true);
            int[] before = NET.clone();
            JsonObject off2 = OptimizerOnline.insights(deck, data(), false);
            LiveTests.check(java.util.Arrays.equals(before, NET), "off after on: no new request: " + java.util.Arrays.toString(NET));
            LiveTests.check(off2.getAsJsonObject("value").get("priced").getAsInt() > 50 && off2.getAsJsonObject("value").get("label").getAsString().startsWith("Prices from"), "offline value from cached prices: " + off2.get("value"));
            LiveTests.check(off2.getAsJsonObject("spellbook").get("ok").getAsBoolean(), "offline Spellbook from cache: " + off2.get("spellbook"));
        } finally {
            restoreNetwork();
        }
    }

    /** R13: caching: prices 24 h, Spellbook 7 days per deck version (two calls), kept on disk and read back. */
    static void insightsCache() throws Exception {
        java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("insights-test");
        try {
            restoreNetwork();
            stubAllNetwork();
            OptimizerOnline.resetForTests(dir);
            OptimizerOnline.poster = (url, json) -> { NET[1]++; return url.endsWith("/estimate-bracket") ? CANNED_BRACKET : CANNED_COMBOS; };
            forge.deck.Deck deck = firesongDeck();
            JsonObject a = OptimizerOnline.insights(deck, data(), true);
            System.out.println("  first: value " + a.get("value") + ", spellbook calls " + NET[1]);
            LiveTests.check(NET[1] == 2, "two Spellbook calls for a new deck version: " + NET[1]);
            LiveTests.check(NET[0] >= 1 && NET[0] <= 2, "deck prices in 1-2 Scryfall requests (75 a batch): " + NET[0]);
            LiveTests.check(a.getAsJsonObject("value").get("total").getAsDouble() > 0 && a.getAsJsonObject("value").get("label").getAsString().startsWith("Today"), "value from today's prices: " + a.get("value"));
            LiveTests.check(!a.getAsJsonObject("spellbook").get("cached").getAsBoolean(), "first answer is fresh");
            JsonObject b = OptimizerOnline.insights(deck, data(), true);
            LiveTests.check(NET[1] == 2 && NET[0] <= 2, "second open: everything cached, no request: " + java.util.Arrays.toString(NET));
            LiveTests.check(b.getAsJsonObject("spellbook").get("cached").getAsBoolean(), "second answer from the cache");
            LiveTests.check(java.nio.file.Files.isRegularFile(dir.resolve("spellbook-cache.json")), "cache kept on disk");
            OptimizerOnline.resetForTests(dir);   // a restart: memory gone, the file stays
            OptimizerOnline.poster = (url, json) -> { NET[1]++; return CANNED_BRACKET; };
            OptimizerOnline.insights(deck, data(), true);
            LiveTests.check(NET[1] == 2, "after a restart the disk cache answers: " + NET[1]);
            // another deck version (one card changed) = a new hash = new calls
            String h1 = OptimizerOnline.hash(BracketAnalyzer.cardsOf(deck));
            forge.deck.Deck changed = OptimizerPlan.apply(deck, java.util.Set.of(deck.getMain().toFlatList().get(0).getName()), java.util.Set.of("Sol Ring"));
            LiveTests.check(!h1.equals(OptimizerOnline.hash(BracketAnalyzer.cardsOf(changed))), "a changed list is a new deck version");
            // 429 from Spellbook: a gentle error, the old answer (if any) stays usable
            OptimizerOnline.poster = (url, json) -> { NET[1]++; throw new java.io.IOException("asked us to slow down (HTTP 429)"); };
            JsonObject e = OptimizerOnline.spellbook(BracketAnalyzer.cardsOf(changed), true);
            LiveTests.check(!e.get("ok").getAsBoolean() && e.get("error").getAsString().contains("429"), "429 reported gently: " + e);
            // the bulk index: built from a stubbed oracle_cards / oracle_tags, then read for popularity, Game Changers, buy links
            ScryfallBulk.resetForTests(dir);
            ScryfallBulk.getter = url -> {
                NET[2]++;
                StringBuilder sb = new StringBuilder();
                if (url.equals(ScryfallBulk.LIST)) sb.append("{\"data\":[{\"type\":\"oracle_cards\",\"jsonl_download_uri\":\"https://x/oc.jsonl.gz\"},{\"type\":\"oracle_tags\",\"jsonl_download_uri\":\"https://x/ot.jsonl.gz\"}]}");
                else if (url.contains("oc.jsonl")) {
                    sb.append("{\"object\":\"card\",\"name\":\"Sol Ring\",\"oracle_id\":\"oid-sol\",\"edhrec_rank\":1,\"game_changer\":false,\"prices\":{\"usd\":\"1.50\"},\"purchase_uris\":{\"tcgplayer\":\"https://tcg/sol\",\"cardkingdom\":\"https://ck/sol\"}}\n");
                    sb.append("{\"object\":\"card\",\"name\":\"Fire // Ice\",\"oracle_id\":\"oid-fi\",\"edhrec_rank\":900,\"game_changer\":false,\"prices\":{\"usd\":null,\"usd_foil\":\"2.00\"}}\n");
                    for (int i = 0; i < 1200; i++) sb.append("{\"object\":\"card\",\"name\":\"Card ").append(i).append("\",\"oracle_id\":\"oid-").append(i).append("\",\"edhrec_rank\":").append(10 + i * 20).append(",\"game_changer\":").append(i == 7).append("}\n");
                } else {
                    sb.append("{\"object\":\"tag\",\"id\":\"t-ramp\",\"label\":\"ramp\",\"child_ids\":[\"t-rock\"],\"taggings\":[]}\n");
                    sb.append("{\"object\":\"tag\",\"id\":\"t-rock\",\"label\":\"mana rock\",\"child_ids\":[],\"taggings\":[{\"oracle_id\":\"oid-sol\",\"weight\":\"median\"}]}\n");
                    StringBuilder ids = new StringBuilder();
                    for (int i = 0; i < 150; i++) ids.append(i == 0 ? "" : ",").append("{\"oracle_id\":\"oid-").append(i).append("\"}");
                    sb.append("{\"object\":\"tag\",\"id\":\"t-burn\",\"label\":\"burn\",\"child_ids\":[],\"taggings\":[").append(ids).append("]}\n");
                }
                return new java.io.ByteArrayInputStream(sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            };
            ScryfallBulk.refresh(true, true);
            LiveTests.check(ScryfallBulk.hasCards() && ScryfallBulk.hasTags(), "bulk index built: " + ScryfallBulk.status());
            LiveTests.check(ScryfallBulk.popularity("Sol Ring") > 0.99 && ScryfallBulk.popularity("Card 1000") < ScryfallBulk.popularity("Card 3"), "popularity from rank");
            LiveTests.check(ScryfallBulk.card("Card 7").gameChanger() && ScryfallBulk.card("Fire").usd() == 2.0, "Game Changer flag, split-card front face, foil price fallback");
            LiveTests.check(ScryfallBulk.tags("Sol Ring").contains("ramp") && ScryfallBulk.tags("Card 3").contains("burn"), "role tags with child tags: " + ScryfallBulk.tags("Sol Ring"));
            OptimizerPrices.resetForTests();
            LiveTests.check(OptimizerPrices.cached("Sol Ring") == 1.5 && OptimizerPrices.buy("Sol Ring").get("tcgplayer").getAsString().equals("https://tcg/sol"), "candidate price and buy link from the bulk index");
            ScryfallBulk.resetForTests(dir);   // restart: read back from disk
            LiveTests.check(ScryfallBulk.hasCards() && ScryfallBulk.tags("Sol Ring").contains("ramp"), "bulk index read back from disk");
            int n = NET[2];
            ScryfallBulk.getter = url -> { NET[2]++; throw new java.io.IOException("x"); };
            LiveTests.check(!ScryfallBulk.refreshIfStale(true), "fresh bulk index: no refresh");
            LiveTests.check(NET[2] == n, "no bulk request when fresh");
        } finally {
            restoreNetwork();
            try (java.util.stream.Stream<java.nio.file.Path> w = java.nio.file.Files.walk(dir)) { w.sorted(java.util.Comparator.reverseOrder()).forEach(f -> f.toFile().delete()); }
        }
    }

    /** R13: Commander Spellbook answers parsed: bracket tag, flags, combos in the deck, one card away, links. */
    static void insightsCombos() throws Exception {
        java.util.List<BracketAnalyzer.Card> deck = java.util.List.of(new BracketAnalyzer.Card("Firesong and Sunspeaker", 1, "", true),
                new BracketAnalyzer.Card("Sol Ring", 1, "", false), new BracketAnalyzer.Card("Jeska's Will", 1, "", false));
        JsonObject e = OptimizerOnline.parse(com.google.gson.JsonParser.parseString(CANNED_BRACKET).getAsJsonObject(),
                com.google.gson.JsonParser.parseString(CANNED_COMBOS).getAsJsonObject(), deck);
        System.out.println("  parsed: " + e);
        LiveTests.check("S".equals(e.get("bracketTag").getAsString()) && "Spicy".equals(e.get("bracketLabel").getAsString()) && e.get("aboutBracket").getAsInt() == 4, "bracket tag S = Spicy, about Bracket 4");
        LiveTests.check(e.getAsJsonArray("flags").size() == 1 && e.getAsJsonArray("flags").get(0).getAsJsonObject().get("flags").getAsString().equals("Game Changer"), "flags: only flagged cards");
        LiveTests.check(e.getAsJsonArray("combos").size() == 1 && e.get("comboCount").getAsInt() == 1, "one combo in the deck");
        JsonObject c = e.getAsJsonArray("combos").get(0).getAsJsonObject();
        LiveTests.check(c.getAsJsonArray("cards").size() == 2 && c.getAsJsonArray("produces").get(0).getAsString().equals("Infinite damage")
                && c.get("link").getAsString().equals("https://commanderspellbook.com/combo/1234-5678/") && c.get("bracketLabel").getAsString().equals("Powerful"), "combo cards, result, link, tag: " + c);
        LiveTests.check(e.getAsJsonArray("almost").size() == 1 && e.get("almostCount").getAsInt() == 2 && e.getAsJsonArray("almost").get(0).getAsJsonObject().get("missing").getAsString().equals("Basalt Monolith"),
                "one card away: exactly one missing card (the two-cards-away entry is left out): " + e.get("almost"));
        // a bare (unpaginated) answer and an empty one parse too
        JsonObject bare = OptimizerOnline.parse(new JsonObject(), com.google.gson.JsonParser.parseString(CANNED_COMBOS).getAsJsonObject().getAsJsonObject("results"), deck);
        LiveTests.check(bare.getAsJsonArray("combos").size() == 1 && !bare.has("bracketTag"), "unpaginated answer, no tag");
        JsonObject empty = OptimizerOnline.parse(null, null, deck);
        LiveTests.check(empty.getAsJsonArray("combos").size() == 0 && empty.getAsJsonArray("almost").size() == 0, "empty answers");
        LiveTests.check(OptimizerOnline.deckJson(deck).equals("{\"commanders\":[{\"card\":\"Firesong and Sunspeaker\",\"quantity\":1}],\"main\":[{\"card\":\"Sol Ring\",\"quantity\":1},{\"card\":\"Jeska's Will\",\"quantity\":1}]}"),
                "only card names and counts are sent: " + OptimizerOnline.deckJson(deck));
        LiveTests.check(OptimizerOnline.userAgent().startsWith("Proliferate/") && OptimizerOnline.userAgent().contains("Commander"), "User-Agent names the app: " + OptimizerOnline.userAgent());
    }

    /** R13: synergy v2: the baseline is decks of the SAME colour identity, damped for small samples. */
    static void synergyBaseline() throws Exception {
        // made-up corpus: two Boros (RW = 1|... masks) commanders and one Dimir; card X is in every Dimir deck, 1 in 10 Boros
        int rw = forge.card.MagicColor.RED | forge.card.MagicColor.WHITE, ub = forge.card.MagicColor.BLUE | forge.card.MagicColor.BLACK;
        java.util.Map<String, java.util.Map<String, Integer>> k = new java.util.HashMap<>();
        k.put("Boros A", new java.util.HashMap<>(java.util.Map.of("Y", 2)));
        k.put("Boros B", new java.util.HashMap<>(java.util.Map.of("X", 5, "Z", 90)));
        k.put("Dimir C", new java.util.HashMap<>(java.util.Map.of("X", 40)));
        java.util.Map<String, Integer> n = java.util.Map.of("Boros A", 2, "Boros B", 98, "Dimir C", 40);
        java.util.Map<String, Integer> masks = java.util.Map.of("Boros A", rw, "Boros B", rw, "Dimir C", ub);
        java.util.Map<String, Integer> cardMask = java.util.Map.of("X", 0, "Y", (int) forge.card.MagicColor.RED, "Z", 0);
        OptimizerPool.Stats st = new OptimizerPool.Stats(k, n, masks, cardMask);
        LiveTests.check(st.identityDecks(rw) == 100 && st.identityDecks(ub) == 40, "decks per identity: " + st.identityDecks(rw) + "/" + st.identityDecks(ub));
        double usualX = st.usual.get("X");
        double baseRW = st.base("X", rw), baseUB = st.base("X", ub);
        System.out.printf("  X: usual %.3f, base RW %.3f, base UB %.3f%n", usualX, baseRW, baseUB);
        LiveTests.check(Math.abs(baseRW - (5 + 30 * usualX) / (100 + 30)) < 1e-9, "RW baseline pools only RW decks (5 of 100), shrunk toward usual");
        LiveTests.check(baseUB > 0.6 && baseRW < 0.2 && baseRW < usualX, "the same card has a different baseline per colour identity");
        // damping: Boros A runs Y in 2 of 2 decks: not 100%
        double baseY = st.base("Y", rw), incY = st.damped("Boros A", "Y", baseY);
        LiveTests.check(st.with("Boros A", "Y") == 1.0 && incY < 0.4 && incY > baseY, "2 of 2 decks is damped: inc' " + incY + ", base " + baseY);
        LiveTests.check(st.with("Nobody", "Y") == -1, "unknown commander = -1");
        // real data: Firesong's suggestions use the same-identity baseline and say "Our estimate", never "EDHREC"
        forge.deck.Deck deck = firesongDeck();
        LiveTests.check(OptimizerPool.load(), "corpus loads: " + OptimizerPool.loadError());
        System.out.println("  corpus: " + OptimizerPool.source() + ", Boros decks " + OptimizerPool.identityDecks(rw));
        LiveTests.check(OptimizerPool.source().contains("precons"), "Forge precons are part of the corpus: " + OptimizerPool.source());
        LiveTests.check(OptimizerPool.identityDecks(rw) >= 5, "some Boros sample decks: " + OptimizerPool.identityDecks(rw));
        double bSol = OptimizerPool.baseline("Sol Ring", rw);
        LiveTests.check(bSol > 0.3, "Sol Ring is in most Boros decks: " + bSol);
        JsonObject p = OptimizerPlan.plan(deck, data(), null, null, null);
        for (JsonElement e : p.getAsJsonArray("adds")) {
            String l = e.getAsJsonObject().getAsJsonObject("synergy").get("label").getAsString();
            LiveTests.check(l.startsWith("Our estimate") && !l.contains("EDHREC"), "labelled our estimate: " + l);
            LiveTests.check(e.getAsJsonObject().has("buy"), "each add carries its buy links object");
        }
        LiveTests.check(p.getAsJsonObject("data").get("source").getAsString().contains("Forge"), "plan names its data source: " + p.get("data"));
    }
}
