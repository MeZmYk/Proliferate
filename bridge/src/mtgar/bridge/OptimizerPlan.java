// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import forge.card.CardRules;
import forge.deck.Deck;
import forge.deck.DeckSection;
import forge.item.PaperCard;
import forge.model.FModel;

/**
 * R12 optimizer: ONE PLAN for a goal (style + bracket + budget), the BRACKET LADDER, and the projected deck.
 *
 *   plan(deck, data, style, bracket, budget) ->
 *     {"ok","style","goal":{"style","bracket","budget"},"before":{rings,bracket},"after":{rings,bracket},
 *      "adds":[card],"cuts":[card],"swaps":[{"out","in"}],"cost":{"total","unknown","budget","within"},
 *      "ladder":[{"bracket","name","current","direction","items":[card],"cost","note"}],"text":"upgraded list",
 *      "data":{"source","commanderKnown","sampleDecks"},"prices":{"loaded","oldest"}}
 *   card = {"name","action":"add"|"cut","does","role","ring","ringLabel","gain","synergy":{"with","lift","label"},
 *           "price","why","gameChanger"}
 *
 * How cards are picked (all estimates, labelled in the app):
 *   - Cuts: bracket rules first (Wizards' Brackets Beta update of Dec 14 2026, BracketAnalyzer's limits): mass land
 *     denial below Bracket 5; Permanent Fast Mana Game Changers past the target's allowance (none in Bracket 3, three in
 *     Bracket 4); a piece of each two-card combo below Bracket 4; Game Changers past the allowance (none in Brackets
 *     1-2, three in 3, six in 4); extra-turn cards past one below Bracket 4. A Game Changer LAND the rules ask to cut
 *     (Ancient Tomb, Gaea's Cradle ...) goes out for a basic land of the deck's colours. Then the style-relative cuts
 *     from Optimizer, then (only to make room) the weakest off-plan cards of rings that are above their target.
 *     Commanders are never cut; other lands only by the bracket rules.
 *   - Adds: one per missing point of each ring below the style's target (draw, ramp, interaction, wipes, protection),
 *     then on-plan cards to fill the room the cuts made, then (moving up) Game Changers / fast mana / tutors / combos.
 *     R13 fit score (0-1, "Our estimate", docs/DECK-DATA-SOURCES.md 8.5), with conf = 0 below 3 sample decks for the
 *     commander, rising to 1 at 10:
 *       fit = 0.40 x conf x corpus + (1 - 0.40 x conf) x (0.25 style + 0.15 text + 0.10 combo + 0.10 popularity) / 0.60
 *       corpus     = 0.6 x damped inclusion + 0.4 x min(1, 2.5 x lift)   (OptimizerPool: same-colour-identity baseline)
 *       style      = 1 on plan for the chosen style (OptimizerStyles), 0.6 when a Scryfall Tagger role tag fits it
 *       text       = 1 when the card shares a mechanic named in the commander's text, or the deck's creature type
 *       combo      = 1 when the card is the one missing piece of a combo (Commander Spellbook's cached "one card away",
 *                    or the app's curated two-card list)
 *       popularity = Scryfall's edhrec_rank as 1 - ln(rank)/ln(max rank) (shown as "popularity"), else from "usual"
 *     minus 0.03 per effective mana above 3. Never a Game Changer or a Permanent Fast Mana Game Changer past the
 *     target's allowance, never mass land denial below Bracket 5, never an extra-turn card or a card that completes a
 *     known two-card combo below Bracket 4; never over the budget when the price is known.
 *   - At most 10 swaps, so the plan stays readable. The deck keeps its size (adds = cuts).
 */
final class OptimizerPlan {
    private OptimizerPlan() {}

    static final int MAX_SWAPS = 10;
    // R15 lab-advice: Lion's Eye Diamond left out: it discards your hand, a combo piece rather than fast mana (it was offered to Firesong)
    static final List<String> FAST_MANA = List.of("Mana Vault", "Chrome Mox", "Mox Diamond", "Mox Opal", "Mox Amber", "Lotus Petal",
            "Grim Monolith", "Ancient Tomb", "Simian Spirit Guide", "Elvish Spirit Guide", "Dark Ritual",
            "Cabal Ritual", "Rite of Flame", "Mox Tantalite", "Springleaf Drum", "Jeweled Lotus", "Mana Crypt");
    static final Map<String, String> RING_LABEL = Map.of("draw", "Card draw", "ramp", "Ramp", "interaction", "Removal / interaction",
            "wipes", "Board wipes", "protection", "Protection", "synergy", "Synergy", "curve", "Curve", "lands", "Lands");

    /** Which ring a card fills by its main role / tags (null = none of the counted ones). */
    static String ringOf(RealCurve.Info i) {
        String r = i.role();
        if (r.equals(RealCurve.WIPE)) return "wipes";
        if (r.equals(RealCurve.DRAW) || r.equals(RealCurve.TUTOR)) return "draw";
        if (r.equals(RealCurve.RAMP)) return "ramp";
        if (i.interaction()) return "interaction";   // R15 lab-advice: a reactive card that removes or counters
        if (i.tags().contains("protection")) return "protection";
        return null;
    }

    private static boolean fills(RealCurve.Info i, String ring) {
        return switch (ring) {
            case "draw" -> i.role().equals(RealCurve.DRAW) || i.role().equals(RealCurve.TUTOR);
            case "ramp" -> i.role().equals(RealCurve.RAMP);
            case "interaction" -> i.interaction();
            case "wipes" -> i.role().equals(RealCurve.WIPE) || i.tags().contains("wipe");
            case "protection" -> i.tags().contains("protection");
            default -> false;
        };
    }

    /** 0.3.4 (fb-0182): can this candidate be suggested for that ring's job? A card that needs more copies of itself draws or finds nothing alone. */
    private static boolean doesJob(OptimizerPool.Cand x, String ring) {
        return fills(x.info(), ring) && fitsCost(x.info(), ring) && !(ring.equals("draw") && Optimizer.countsItself(x.card().getRules()));
    }

    /** The goal's working state. */
    private static final class Ctx {
        Deck deck;
        BracketAnalyzer.Data data;
        JsonObject base;
        OptimizerStyles.Style style;
        OptimizerStyles.Ctx sctx;
        List<String> commanders = new ArrayList<>();
        int mask;
        Map<String, RealCurve.Info> deckInfo = new LinkedHashMap<>();
        Map<String, CardRules> deckRules = new LinkedHashMap<>();
        Set<String> onPlan = new HashSet<>();
        Set<String> engine = new HashSet<>();   // R15 lab-advice: cards sharing a mechanic in the commander's text: never cut to make room
        Map<String, Integer> ringCount = new HashMap<>();
        Map<String, Integer> start = new HashMap<>();   // R15 lab-polish: ring counts of the deck as it is (the "why" lines)
        Optimizer.CostCtx costs;                        // R15 lab-polish: miracle set-up, creature / artifact counts
        Map<String, double[]> bands = new HashMap<>();
        int bracketNow, target;
        Set<String> gcInDeck = new LinkedHashSet<>();
        Double budget;
        double spent;
        int unknownPrices;
        Set<String> picked = new LinkedHashSet<>(), cut = new LinkedHashSet<>();
        JsonArray adds = new JsonArray(), cuts = new JsonArray();
        int gcAfter, fastAfter;   // Brackets 2026-12: fast = Permanent Fast Mana Game Changers
        List<String> landsOut = new ArrayList<>(); // 0.3.4 (fb-0106): the lands a lands-only plan takes out, one entry per copy
        List<String> basics = new ArrayList<>();   // basic lands that replace Game Changer lands the bracket rules cut
        Map<String, Double> scores = new HashMap<>();
        Map<String, Boolean> plans = new HashMap<>();
        Set<String> comboRel = new HashSet<>();   // R13: lower-case names one card away from a combo with this deck
        // 0.3.3 (optimize audit)
        OptimizerStyles.Style style2;             // "Keep my plan" can be a blend: its second style is on plan too
        Set<String> pairMissing = Set.of();       // lower-case names that would complete a two-card Spellbook combo
        Set<String> comboKeep = new HashSet<>();  // lower-case pieces of the two-card combos already in the deck
        Set<String> keep = Set.of();              // 0.3.3 (fb-0066): lower-case names the player keeps: never cut, whatever the reason
    }

    static JsonObject plan(Deck deck, BracketAnalyzer.Data data, String styleId, Integer bracket, Double budget) {
        return plan(deck, data, styleId, bracket, budget, List.of());
    }

    /** 0.3.3 (fb-0066): keep = card names the player pressed "Keep this card" for. */
    static JsonObject plan(Deck deck, BracketAnalyzer.Data data, String styleId, Integer bracket, Double budget, List<String> keep) {
        return plan(deck, data, styleId, bracket, budget, keep, false);
    }

    /** 0.3.4 (fb-0106): landsOnly = swap lands for lands and nothing else, at the deck's own bracket (see landPlan). */
    static JsonObject plan(Deck deck, BracketAnalyzer.Data data, String styleId, Integer bracket, Double budget, List<String> keep, boolean landsOnly) {
        Ctx c = setup(deck, data, styleId, landsOnly ? null : bracket, budget);
        c.keep = new HashSet<>();
        for (String k : keep) c.keep.add(BracketAnalyzer.norm(k));
        JsonObject out = new JsonObject();
        out.addProperty("ok", true);
        out.addProperty("estimated", true);
        out.add("style", c.base.get("style"));
        JsonObject goal = new JsonObject();
        goal.addProperty("style", c.style.id());
        goal.addProperty("bracket", c.target);
        if (budget == null) goal.add("budget", com.google.gson.JsonNull.INSTANCE); else goal.addProperty("budget", budget);
        if (landsOnly) goal.addProperty("lands", true);
        out.add("goal", goal);
        JsonObject ds = new JsonObject();
        ds.addProperty("source", OptimizerPool.source());
        ds.addProperty("identityDecks", OptimizerPool.identityDecks(c.mask));
        ds.addProperty("tags", ScryfallBulk.hasTags());
        ds.addProperty("popularity", ScryfallBulk.hasCards());
        ds.addProperty("commanderKnown", OptimizerPool.known(c.commanders));
        ds.addProperty("sampleDecks", OptimizerPool.sampleDecks(c.commanders));
        if (OptimizerPool.loadError() != null) ds.addProperty("error", OptimizerPool.loadError());
        out.add("data", ds);

        // R14 lab: no commander = no colour identity, so no suggestions (it used to suggest cards of every colour)
        List<OptimizerPool.Cand> pool = c.commanders.isEmpty() ? List.of() : OptimizerPool.candidates(c.commanders, c.mask, c.deckInfo.keySet(), data);
        if (landsOnly) {
            if (!c.commanders.isEmpty()) landPlan(c);
        } else {
            bracketCuts(c, pool);
            colourCuts(c);
            styleCuts(c);
            bracketAdds(c, pool, c.target);
            ringAdds(c, pool);
            balance(c, pool);
        }

        out.add("adds", c.adds);
        out.add("cuts", c.cuts);
        out.add("swaps", swaps(c));
        JsonObject cost = new JsonObject();
        cost.addProperty("total", round2(c.spent));
        cost.addProperty("unknown", c.unknownPrices);
        if (budget != null) {
            // 0.3.3 (optimize audit): with no known price among the picks the budget chose nothing: "applied" false, and no "within"
            boolean applied = c.picked.isEmpty() ? anyPrice(c) : c.unknownPrices < c.picked.size();
            cost.addProperty("budget", budget);
            cost.addProperty("applied", applied);
            if (applied) cost.addProperty("within", c.spent <= budget + 0.001);
        }
        out.add("cost", cost);

        JsonObject before = new JsonObject();
        before.add("rings", c.base.get("rings"));
        before.add("bracket", brief(c.base.getAsJsonObject("bracket")));
        out.add("before", before);
        List<String> in = new ArrayList<>(c.picked);
        in.addAll(c.basics);   // Brackets 2026-12: basic lands in place of cut Game Changer lands
        Deck after = apply(deck, landsOnly ? c.landsOut : c.cut, in);
        // 0.3.3 (optimize audit): judged on the same blend of styles as "before" (Grand Larceny read Synergy 95 -> 51)
        JsonObject a = Optimizer.optimize(after, data, c.style.id(), c.style2 == null ? null : c.style2.id());
        JsonObject aft = new JsonObject();
        aft.add("rings", a.get("rings"));
        aft.add("bracket", brief(a.getAsJsonObject("bracket")));
        out.add("after", aft);
        out.addProperty("text", text(after));
        out.add("ladder", c.commanders.isEmpty() || landsOnly ? new JsonArray() : ladder(c, pool));
        // R14 lab: say so plainly when the plan cannot reach the goal (no commander; a down goal that needs more than
        // these swaps, or a Game Changer land, which the plan never cuts)
        int afterBracket = aft.getAsJsonObject("bracket").get("bracket").getAsInt();
        out.addProperty("cards", deck.getMain().countAll() + c.commanders.size());   // 0.3.3: a half-built list never "meets the goal"
        if (c.commanders.isEmpty()) out.addProperty("note", "No commander found: choose one (a \"Commander\" section or the picker under the list) to get suggestions in its colours.");
        else if (landsOnly) out.addProperty("note", landNote(c));
        else if (afterBracket > c.target) {
            List<String> gcLands = new ArrayList<>();
            for (String n : c.gcInDeck) if (c.deckInfo.containsKey(n) && c.deckInfo.get(n).land() && !c.cut.contains(n)) gcLands.add(n);
            List<String> kept = c.gcInDeck.stream().filter(n -> named(c.keep, n) && !gcLands.contains(n)).toList();   // fb-0066: the player's own choice is the reason
            out.addProperty("note", "Still Bracket " + afterBracket + " after these swaps: reaching Bracket " + c.target + " takes more changes"
                    + (gcLands.isEmpty() ? "" : " (" + String.join(", ", gcLands) + (gcLands.size() == 1 ? " is a Game Changer land" : " are Game Changer lands") + ": swap for basic lands yourself)")
                    + (kept.isEmpty() ? "" : ", and you keep " + String.join(", ", kept) + (kept.size() == 1 ? ", a Game Changer" : ", which are Game Changers"))
                    + ". Save this version, then plan again from it.");
        } else if (afterBracket < c.target && c.target > c.bracketNow) {
            // 0.3.3 (both audits): an upward goal that falls short says so too (290 of 357 Bracket 5 goals did, silently)
            out.addProperty("note", (c.picked.isEmpty() ? "Still Bracket " + afterBracket + ", not " + c.target + ": we found no swap that was safe to suggest"
                    : "These swaps get you to Bracket " + afterBracket + ", not " + c.target + ": nothing else "
                      + (budget == null ? "" : "fit your budget or ") + "could be swapped in safely")
                    + ". The Bracket ladder shows what the step up usually takes.");
        }
        int off = offColour(c, after);
        if (off > 0) out.addProperty("note", (out.has("note") ? out.get("note").getAsString() + " " : "") + off + " more card" + (off == 1 ? " is" : "s are")
                + " outside your commander's colour identity: take " + (off == 1 ? "it" : "them") + " out too.");
        JsonObject pr = new JsonObject();
        List<String> names = new ArrayList<>(c.deckInfo.keySet());
        names.addAll(c.picked);
        int known = 0;
        for (String n : names) if (OptimizerPrices.cached(n) != null) known++;
        pr.addProperty("loaded", known > 0);
        pr.addProperty("known", known);
        pr.addProperty("oldest", OptimizerPrices.oldest(names));
        Double deckTotal = 0.0;
        for (Map.Entry<String, RealCurve.Info> e : c.deckInfo.entrySet()) { Double p = OptimizerPrices.cached(e.getKey()); if (p != null && !p.isNaN()) deckTotal += p; }
        pr.addProperty("deckTotal", round2(deckTotal));
        out.add("prices", pr);
        return out;
    }

    /** Is any price known for this deck's cards? */
    private static boolean anyPrice(Ctx c) {
        for (String n : c.deckInfo.keySet()) if (OptimizerPrices.cached(n) != null) return true;
        return false;
    }

    /** Names worth pricing for this goal: the deck and the best candidates of every kind (the "Load prices" button). */
    static List<String> priceNames(Deck deck, BracketAnalyzer.Data data, String styleId) {
        Ctx c = setup(deck, data, styleId, null, null);
        List<String> out = new ArrayList<>(c.deckInfo.keySet());
        out.addAll(c.commanders);
        List<OptimizerPool.Cand> pool = new ArrayList<>(OptimizerPool.candidates(c.commanders, c.mask, c.deckInfo.keySet(), data));
        Map<String, List<OptimizerPool.Cand>> byRing = new HashMap<>();
        for (OptimizerPool.Cand x : pool) {
            String r = ringOf(x.info());
            byRing.computeIfAbsent(r == null ? (onPlan(c, x) ? "plan" : "other") : r, k -> new ArrayList<>()).add(x);
        }
        for (Map.Entry<String, List<OptimizerPool.Cand>> e : byRing.entrySet()) {
            if (e.getKey().equals("other")) continue;
            e.getValue().sort(Comparator.comparingDouble((OptimizerPool.Cand x) -> -score(c, x)));
            int k = e.getKey().equals("plan") ? 40 : 25;
            for (int i = 0; i < Math.min(k, e.getValue().size()); i++) out.add(e.getValue().get(i).name());
        }
        Set<String> pieces = OptimizerStyles.comboPieces(data);
        for (OptimizerPool.Cand x : pool) if (x.gameChanger() || FAST_MANA.contains(x.name()) || pieces.contains(BracketAnalyzer.norm(x.name()))) out.add(x.name());
        List<OptimizerPool.Cand> tutors = new ArrayList<>();
        for (OptimizerPool.Cand x : pool) if (BracketAnalyzer.isTutor(Optimizer.oracle(x.card().getRules()))) tutors.add(x);
        tutors.sort(Comparator.comparingDouble((OptimizerPool.Cand x) -> -score(c, x)));
        for (int i = 0; i < Math.min(12, tutors.size()); i++) out.add(tutors.get(i).name());
        return new ArrayList<>(new LinkedHashSet<>(out));
    }

    private static Ctx setup(Deck deck, BracketAnalyzer.Data data, String styleId, Integer bracket, Double budget) {
        Ctx c = new Ctx();
        c.deck = deck;
        c.data = data;
        c.base = Optimizer.optimize(deck, data, styleId);
        OptimizerStyles.Style st = OptimizerStyles.byId(c.base.getAsJsonObject("style").get("id").getAsString());
        c.style = st;
        if (c.base.getAsJsonObject("style").has("also")) c.style2 = OptimizerStyles.byId(c.base.getAsJsonObject("style").get("also").getAsString());
        List<RealCurve.Line> lines = RealCurve.linesOf(deck);
        List<Optimizer.Theme> themes = new ArrayList<>();
        StringBuilder cmdText = new StringBuilder();
        for (RealCurve.Line l : lines) {
            if (l.commander()) {
                c.commanders.add(l.rules().getName());
                c.mask |= l.rules().getColorIdentity().getColor();
                cmdText.append(Optimizer.oracle(l.rules())).append('\n');
                continue;
            }
            RealCurve.Info i = RealCurve.of(l.rules());
            if (i == null) continue;
            c.deckInfo.put(i.name(), i);
            c.deckRules.put(i.name(), l.rules());
        }
        if (c.commanders.isEmpty()) c.mask = 31;
        for (Optimizer.Theme t : Optimizer.THEMES) if (t.cmd().matcher(cmdText).find()) themes.add(t);
        c.sctx = new OptimizerStyles.Ctx(OptimizerStyles.tribe(lines), OptimizerStyles.comboPieces(data), themes);
        for (JsonElement e : c.base.getAsJsonArray("onPlan")) c.onPlan.add(e.getAsString());
        // R15 lab-advice: the commander's engine (cards sharing a mechanic in its text) is never a "makes room" cut
        if (c.base.has("engine")) for (JsonElement e : c.base.getAsJsonArray("engine")) c.engine.add(e.getAsString());
        for (JsonElement e : c.base.getAsJsonArray("rings")) {
            JsonObject r = e.getAsJsonObject();
            c.ringCount.put(r.get("id").getAsString(), r.get("count").getAsInt());
        }
        c.start.putAll(c.ringCount);
        c.costs = Optimizer.costCtx(lines);
        boolean good = st.id().equals(OptimizerStyles.GOOD);
        JsonObject base = CurveStats.baseline();
        JsonObject sto = base == null || !base.has("static") ? null : base.getAsJsonObject("static");
        c.bands.put("draw", good ? q(sto, "draw", 4, 5, 7) : st.draw());
        c.bands.put("ramp", good ? q(sto, "ramp", 7, 8, 10) : st.ramp());
        c.bands.put("interaction", good ? q(sto, "interaction", 7, 8, 10) : st.interaction());
        c.bands.put("wipes", good ? Optimizer.floorP25(q(sto, "wipes", 1, 2, 3)) : st.wipes());   // R14 lab: precon quartiles, as Optimizer
        c.bands.put("protection", good ? Optimizer.floorP25(q(sto, "protection", 2, 4, 6)) : st.protection());
        JsonObject b = c.base.getAsJsonObject("bracket");
        c.bracketNow = b.get("bracket").getAsInt();
        c.target = bracket == null ? Math.max(2, c.bracketNow) : Math.max(2, Math.min(5, bracket));
        for (JsonElement e : b.getAsJsonArray("gameChangers")) c.gcInDeck.add(e.getAsString());
        c.gcAfter = c.gcInDeck.size();
        if (b.has("fastMana")) c.fastAfter = b.getAsJsonArray("fastMana").size();
        c.budget = budget;
        comboRelevance(c);
        c.pairMissing = OptimizerOnline.almostPairs(deck);
        for (JsonElement e : b.getAsJsonArray("combos")) for (JsonElement p : e.getAsJsonObject().getAsJsonArray("cards")) c.comboKeep.add(BracketAnalyzer.norm(p.getAsString()));
        c.comboKeep.addAll(OptimizerOnline.pairPieces(deck));
        return c;
    }

    /** R13: cards that are the one missing piece of a combo with this deck (Spellbook cache + the curated list). */
    private static void comboRelevance(Ctx c) {
        try { c.comboRel.addAll(OptimizerOnline.almostCards(c.deck)); } catch (RuntimeException ignored) { /* no cache */ }
        if (c.data == null) return;
        for (BracketAnalyzer.Combo combo : c.data.combos) {
            String miss = null;
            int missing = 0;
            for (String p : combo.cards()) if (!inDeckAfter(c, p)) { missing++; miss = p; }
            if (missing == 1) c.comboRel.add(BracketAnalyzer.norm(miss));
        }
    }

    /** A fresh goal state for another bracket, reusing the analysis already done (no second Optimizer run). */
    private static Ctx fork(Ctx c, int target) {
        Ctx d = new Ctx();
        d.deck = c.deck; d.data = c.data; d.base = c.base; d.style = c.style; d.sctx = c.sctx;
        d.commanders = c.commanders; d.mask = c.mask; d.deckInfo = c.deckInfo; d.deckRules = c.deckRules; d.onPlan = c.onPlan; d.engine = c.engine;
        d.bands = c.bands; d.bracketNow = c.bracketNow; d.target = target; d.gcInDeck = c.gcInDeck; d.gcAfter = c.gcInDeck.size();
        JsonObject cb = c.base.getAsJsonObject("bracket");
        d.fastAfter = cb.has("fastMana") ? cb.getAsJsonArray("fastMana").size() : 0;
        d.style2 = c.style2; d.pairMissing = c.pairMissing; d.comboKeep = c.comboKeep; d.keep = c.keep;
        d.scores = c.scores; d.plans = c.plans; d.comboRel = c.comboRel; d.start = c.start; d.costs = c.costs;
        for (JsonElement e : c.base.getAsJsonArray("rings")) {
            JsonObject r = e.getAsJsonObject();
            d.ringCount.put(r.get("id").getAsString(), r.get("count").getAsInt());
        }
        return d;
    }

    private static double[] q(JsonObject st, String key, double a, double b, double cc) {
        if (st != null && st.has(key) && st.get(key).isJsonObject()) {
            JsonObject o = st.getAsJsonObject(key);
            return new double[] { o.get("p25").getAsDouble(), o.get("median").getAsDouble(), o.get("p75").getAsDouble() };
        }
        return new double[] { a, b, cc };
    }

    /** Brackets 2026-12: none in Brackets 1-2, three in 3, six in 4, any in 5 (BracketAnalyzer.gcLimit). */
    static int gcAllowed(int bracket) { return BracketAnalyzer.gcLimit(bracket); }

    // ------------------------------------------------------------------ scoring

    /** Style id -> Scryfall Tagger role tags (ScryfallBulk.ROLE_TAGS) that fit it. */
    static final Map<String, Set<String>> STYLE_TAGS = Map.ofEntries(
            Map.entry("spellslinger", Set.of("spells")), Map.entry("burn", Set.of("burn")), Map.entry("lifegain", Set.of("lifegain")),
            Map.entry("tokens", Set.of("tokens", "anthem")), Map.entry("voltron", Set.of("protection", "evasion")),
            Map.entry("aristocrats", Set.of("sacrifice", "tokens", "recursion")), Map.entry("counters", Set.of("counters")),
            Map.entry("reanimator", Set.of("recursion", "mill")), Map.entry("landfall", Set.of("landfall")),
            Map.entry("artifacts", Set.of("artifacts")), Map.entry("enchantress", Set.of("enchantments")),
            Map.entry("combo", Set.of("tutor")), Map.entry("control", Set.of("removal", "counter", "wipe", "draw")),
            Map.entry("grouphug", Set.of("draw")), Map.entry("stax", Set.of("discard")), Map.entry("tribal", Set.of("typal")),
            Map.entry("tempo", Set.of("evasion", "removal")));   // R15 lab-polish

    /** The parts of the fit score (see the class comment); also used for the "why" line. */
    record Fit(double conf, double corpus, boolean plan, boolean tag, boolean text, boolean combo, double pop, int rank) {}

    static Fit fit(Ctx c, OptimizerPool.Cand x) {
        boolean plan = onPlan(c, x);
        double conf = x.with() < 0 || x.n() < 3 ? 0 : Math.min(1, (x.n() - 2) / 8.0);
        double corpus = x.with() < 0 ? 0 : 0.6 * x.inc() + 0.4 * Math.max(0, Math.min(1, 2.5 * x.lift()));
        Set<String> want = new HashSet<>(c.style == null ? Set.of() : STYLE_TAGS.getOrDefault(c.style.id(), Set.of()));
        if (c.style2 != null) want.addAll(STYLE_TAGS.getOrDefault(c.style2.id(), Set.of()));
        boolean tag = false;
        if (!plan && !want.isEmpty()) for (String t : ScryfallBulk.tags(x.name())) if (want.contains(t)) { tag = true; break; }
        boolean text = false;
        for (Optimizer.Theme t : c.sctx.themes()) if (t.card().matcher(x.hay()).find()) { text = true; break; }
        if (!text && c.sctx.tribe() != null && x.card().getRules().getType().toString().contains(c.sctx.tribe())) text = true;
        boolean combo = c.comboRel.contains(BracketAnalyzer.norm(x.name()));
        double pop = ScryfallBulk.popularity(x.name());
        ScryfallBulk.Info bi = ScryfallBulk.card(x.name());
        if (pop < 0) pop = Math.min(1, 2.5 * x.usual());
        return new Fit(conf, corpus, plan, tag, text, combo, pop, bi == null ? 0 : bi.rank());
    }

    static double score(Ctx c, OptimizerPool.Cand x) {
        Double hit = c.scores.get(x.name());
        if (hit != null) return hit;
        Fit f = fit(c, x);
        double rest = (0.25 * (f.plan() ? 1 : f.tag() ? 0.6 : 0) + 0.15 * (f.text() ? 1 : 0) + 0.10 * (f.combo() ? 1 : 0) + 0.10 * f.pop()) / 0.60;
        double s = 0.40 * f.conf() * f.corpus() + (1 - 0.40 * f.conf()) * rest;
        s -= 0.03 * Math.max(0, x.info().effective() - 3);
        c.scores.put(x.name(), s);
        return s;
    }

    private static boolean onPlan(Ctx c, OptimizerPool.Cand x) {
        return c.plans.computeIfAbsent(x.name(), k -> onPlan(c, x.info(), x.card().getRules(), x.hay()));
    }

    /** 0.3.3 (optimize audit): on plan for the goal's style, or for the second style of a blended "Keep my plan". */
    private static boolean onPlan(Ctx c, RealCurve.Info i, CardRules r, String hay) {
        return c.style != null && OptimizerStyles.onPlan(c.style, c.sctx, i, r, hay) || c.style2 != null && OptimizerStyles.onPlan(c.style2, c.sctx, i, r, hay);
    }

    /** Is this card (or its front face) in a set of lower-case names? */
    private static boolean named(Set<String> set, String name) {
        String n = BracketAnalyzer.norm(name);
        return set.contains(n) || n.contains(" // ") && set.contains(n.substring(0, n.indexOf(" // ")));
    }

    /** Would this card complete a known two-card combo with the deck (after the plan's cuts and adds so far)? */
    private static BracketAnalyzer.Combo completes(Ctx c, String name) {
        String n = BracketAnalyzer.norm(name);
        for (BracketAnalyzer.Combo combo : c.data.combos) {
            boolean has = false, rest = true;
            for (String p : combo.cards()) {
                String pn = BracketAnalyzer.norm(p);
                if (pn.equals(n)) { has = true; continue; }
                if (!inDeckAfter(c, p)) { rest = false; break; }
            }
            if (has && rest) return combo;
        }
        return null;
    }

    private static boolean inDeckAfter(Ctx c, String name) {
        String n = BracketAnalyzer.norm(name);
        for (String d : c.deckInfo.keySet()) if (BracketAnalyzer.norm(d).equals(n) && !c.cut.contains(d)) return true;
        for (String d : c.commanders) if (BracketAnalyzer.norm(d).equals(n)) return true;
        for (String d : c.picked) if (BracketAnalyzer.norm(d).equals(n)) return true;
        return false;
    }

    /** Can this candidate join the deck under the goal's bracket and budget? */
    private static boolean allowed(Ctx c, OptimizerPool.Cand x, boolean comboOk) {
        if (c.picked.contains(x.name()) || c.deckInfo.containsKey(x.name())) return false;
        if (x.gameChanger() && c.gcAfter + 1 > gcAllowed(c.target)) return false;
        if (c.data.isFastMana(x.name()) && c.fastAfter + 1 > BracketAnalyzer.fastLimit(c.target)) return false;   // Brackets 2026-12
        if (c.target < 5 && c.data.massLandDenial.containsKey(BracketAnalyzer.norm(x.name()))) return false;
        if (c.target < 4 && BracketAnalyzer.isExtraTurn(Optimizer.oracle(x.card().getRules()))) return false;
        if (!comboOk && c.target < 4 && completes(c, x.name()) != null) return false;
        if (c.target < 4 && named(c.pairMissing, x.name())) return false;   // 0.3.3 (both audits): nor a two-card combo only Spellbook knows
        if (c.budget != null) {
            Double p = OptimizerPrices.cached(x.name());
            // 0.3.3 (optimize audit): + a card Scryfall has no USD price for (Mox Diamond in a $1 plan) can't be promised to fit a budget
            if (p != null && (p.isNaN() || c.spent + p > c.budget + 0.001)) return false;
        }
        return true;
    }

    // ------------------------------------------------------------------ cuts

    private static void bracketCuts(Ctx c, List<OptimizerPool.Cand> pool) {
        JsonObject b = c.base.getAsJsonObject("bracket");
        int t = c.target;
        String tn = "Bracket " + t;
        // Brackets 2026-12: 1. mass land denial (only Bracket 5)
        if (BracketAnalyzer.mldLimit(t) == 0)
            for (JsonElement e : b.getAsJsonArray("massLandDenial")) if (c.deckInfo.containsKey(e.getAsString())) bracketCut(c, e.getAsString(), "mass land denial: only Bracket 5 allows it");
        // 2. Permanent Fast Mana Game Changers past the allowance (none in Bracket 3, three in Bracket 4); a land one is swapped for a basic land
        int fastOver = c.fastAfter - BracketAnalyzer.fastLimit(t);
        if (fastOver > 0) {
            List<String> fast = new ArrayList<>();
            for (JsonElement e : b.has("fastMana") ? b.getAsJsonArray("fastMana") : new JsonArray()) if (c.deckInfo.containsKey(e.getAsString()) && !c.cut.contains(e.getAsString())) fast.add(e.getAsString());
            fast.sort(Comparator.comparingDouble((String n) -> (c.deckInfo.get(n).land() ? 10 : 0) + (c.onPlan.contains(n) || c.engine.contains(n) ? 1 : 0) + Math.max(0, OptimizerPool.with(c.commanders, n))));
            for (String n : fast) {
                if (fastOver <= 0) break;
                if (bracketCut(c, n, "Permanent Fast Mana: " + tn + " allows " + (BracketAnalyzer.fastLimit(t) == 0 ? "none" : "up to " + words(BracketAnalyzer.fastLimit(t))))) fastOver--;
            }
        }
        // 3. two-card combos: Brackets 1-3 allow none (one piece of each; a Game Changer piece first when Game Changers must go too)
        if (BracketAnalyzer.comboLimit(t) == 0) {
            for (JsonElement e : b.getAsJsonArray("combos")) {
                JsonObject combo = e.getAsJsonObject();
                List<String> pieces = toList(combo.getAsJsonArray("cards"));
                boolean broken = false;
                for (String p : pieces) if (c.cut.contains(p)) broken = true;
                if (broken) continue;
                String pick = null;
                for (String n : pieces) {
                    if (!c.deckInfo.containsKey(n) || named(c.keep, n)) continue;
                    if (pick == null) { pick = n; continue; }
                    boolean gcN = c.gcAfter > BracketAnalyzer.gcLimit(t) && c.gcInDeck.contains(n), gcP = c.gcAfter > BracketAnalyzer.gcLimit(t) && c.gcInDeck.contains(pick);
                    if (gcN != gcP) { if (gcN) pick = n; continue; }
                    if (c.deckInfo.get(pick).land() && !c.deckInfo.get(n).land() || !c.onPlan.contains(n) && c.onPlan.contains(pick)) pick = n;
                }
                if (pick != null) bracketCut(c, pick, "breaks the two-card combo " + String.join(" + ", pieces) + " (" + tn + " allows no two-card combos; Bracket 4 and up do)");
            }
        }
        // 4. Game Changers past the allowance (spells before lands; a land is swapped for a basic land)
        int allowed = gcAllowed(t);
        if (c.gcAfter > allowed) {
            List<String> gcs = new ArrayList<>(c.gcInDeck);
            gcs.removeIf(n -> !c.deckInfo.containsKey(n) || c.cut.contains(n));   // a commander that is a Game Changer cannot be cut here
            gcs.sort(Comparator.comparingDouble((String n) -> (c.deckInfo.get(n).land() ? 10 : 0) + (c.onPlan.contains(n) || c.engine.contains(n) ? 1 : 0) + Math.max(0, OptimizerPool.with(c.commanders, n))));
            for (String n : gcs) {
                if (c.gcAfter <= allowed) break;
                bracketCut(c, n, "a Game Changer: " + tn + " allows " + (allowed == 0 ? "none" : "up to " + words(allowed)));
            }
        }
        // 5. extra turns: Brackets 1-3 allow one extra-turn card (two or more read as the intent to take several)
        if (BracketAnalyzer.extraLimit(t) == 1) {
            List<String> extra = new ArrayList<>();
            for (JsonElement e : b.getAsJsonArray("extraTurns")) if (c.deckInfo.containsKey(e.getAsString()) && !c.cut.contains(e.getAsString())) extra.add(e.getAsString());
            int keep = 1;
            for (JsonElement e : b.getAsJsonArray("extraTurns")) if (c.commanders.contains(e.getAsString())) keep = 0;   // the commander is the one
            extra.sort(java.util.Comparator.comparing(n -> !named(c.keep, n)));   // fb-0066: the one that stays is the one the player keeps
            for (int i = keep; i < extra.size(); i++) bracketCut(c, extra.get(i), "a second extra-turn card: " + tn + " allows one (more reads as planning to take several extra turns)");
        }
    }

    /** A cut the bracket rules ask for; a land is swapped for a basic land. Keeps the Game Changer / fast-mana counts. */
    private static boolean bracketCut(Ctx c, String name, String why) {
        if (c.cut.contains(name) || !c.deckInfo.containsKey(name) || named(c.keep, name)) return false;
        if (c.deckInfo.get(name).land()) cutLandForBasic(c, name, why); else cutCard(c, name, why);
        if (!c.cut.contains(name)) return false;
        if (c.gcInDeck.contains(name)) c.gcAfter--;
        if (c.data.isFastMana(name)) c.fastAfter--;
        return true;
    }

    /** Brackets 2026-12: a Game Changer land (Ancient Tomb, Gaea's Cradle ...) goes out for a basic land of the deck's colours. */
    private static void cutLandForBasic(Ctx c, String name, String why) {
        String basic = basicFor(c);
        PaperCard pc = FModel.getMagicDb() == null ? null : FModel.getMagicDb().getCommonCards().getCard(basic);
        RealCurve.Info bi = pc == null ? null : RealCurve.of(pc.getRules());
        if (bi == null) return;
        c.cut.add(name);
        JsonObject o = card(c, c.deckRules.get(name), c.deckInfo.get(name), "cut", why, null, null);
        o.addProperty("basic", basic);
        c.cuts.add(o);
        JsonObject a = card(c, pc.getRules(), bi, "add", "a basic land in place of " + name, null, null);
        a.addProperty("basicFor", name);
        c.adds.add(a);
        c.basics.add(basic);
    }

    /** The basic land the deck already plays most of, else one of its colours (Wastes when colourless). */
    static String basicFor(Ctx c) {
        String best = null;
        int most = 0;
        for (Map.Entry<PaperCard, Integer> e : c.deck.getMain()) {
            String n = e.getKey().getName();
            if (!BASICS.contains(n)) continue;
            if (e.getValue() > most) { most = e.getValue(); best = n; }
        }
        if (best != null) return best;
        String[] byColour = { "Plains", "Island", "Swamp", "Mountain", "Forest" };
        int[] bits = { 1, 2, 4, 8, 16 };   // forge.card.MagicColor W U B R G
        for (int i = 0; i < 5; i++) if ((c.mask & bits[i]) != 0) return byColour[i];
        return c.mask == 0 ? "Wastes" : "Plains";
    }

    static final Set<String> BASICS = Set.of("Plains", "Island", "Swamp", "Mountain", "Forest", "Wastes", "Snow-Covered Plains", "Snow-Covered Island",
            "Snow-Covered Swamp", "Snow-Covered Mountain", "Snow-Covered Forest");

    static String words(int n) {
        return switch (n) { case 0 -> "none"; case 1 -> "one"; case 2 -> "two"; case 3 -> "three"; case 4 -> "four"; case 5 -> "five"; case 6 -> "six"; default -> String.valueOf(n); };
    }

    /** 0.3.3 (optimize audit): cards outside the commander's colour identity can't be in the deck at all: they go before any legal card. */
    private static void colourCuts(Ctx c) {
        if (offColour(c, c.deck) == 0) return;
        for (String n : new ArrayList<>(c.deckInfo.keySet())) {
            if (c.cuts.size() >= MAX_SWAPS) break;
            if ((c.deckRules.get(n).getColorIdentity().getColor() & ~c.mask) != 0) bracketCut(c, n, "outside your commander's colour identity: a Commander deck can't play it");
        }
    }

    /** Copies in this deck outside the commander's colour identity (0 when there is no commander, or it picks its colour before the game: The Prismatic Piper). */
    private static int offColour(Ctx c, Deck d) {
        if (c.commanders.isEmpty()) return 0;
        int n = 0;
        for (RealCurve.Line l : RealCurve.linesOf(d)) {
            if (l.commander() && Optimizer.oracle(l.rules()).toLowerCase(Locale.ROOT).contains("choose a color before the game begins")) return 0;
            if (!l.commander() && (l.rules().getColorIdentity().getColor() & ~c.mask) != 0) n += l.count();
        }
        return n;
    }

    /**
     * 0.3.3 (optimize audit): cards the goal itself wants, never offered as "off plan": Game Changers the bracket allows;
     * and at Bracket 4-5 the pieces of a two-card combo in the deck (Basalt Monolith + Power Artifact were cut), fast mana
     * and tutors (the next plan cut the Lotus Petal and Chord of Calling this one had just added).
     */
    private static boolean wanted(Ctx c, String n) {
        if (c.target >= 3 && c.gcInDeck.contains(n)) return true;
        return comboPiece(c, n) || c.target >= 4 && (FAST_MANA.contains(n) || c.deckInfo.get(n).role().equals(RealCurve.TUTOR));
    }

    /** The part of wanted() that holds even in room()'s last resort: a card the player keeps; a working combo at Bracket 4-5. */
    private static boolean comboPiece(Ctx c, String n) { return named(c.keep, n) || c.target >= 4 && named(c.comboKeep, n); }

    private static void styleCuts(Ctx c) {
        int k = 0;
        // 0.3.3 (optimize audit): "Keep my plan" does not call a card most decks with this commander play off plan (Oath of Teferi, 97%)
        boolean popular = "auto".equals(c.base.getAsJsonObject("style").get("mode").getAsString()) && OptimizerPool.sampleDecks(c.commanders) >= 10;
        for (JsonElement e : c.base.getAsJsonArray("cuts")) {
            if (k >= 4 || c.cuts.size() >= MAX_SWAPS) break;
            JsonObject o = e.getAsJsonObject();
            String n = o.get("name").getAsString();
            if (!c.deckInfo.containsKey(n) || c.cut.contains(n) || wanted(c, n)) continue;
            if (popular && OptimizerPool.with(c.commanders, n) >= 0.5) continue;
            cutCard(c, n, o.get("reason").getAsString());
            k++;
        }
    }

    private static void cutCard(Ctx c, String name, String why) {
        if (c.cut.contains(name) || !c.deckInfo.containsKey(name)) return;
        RealCurve.Info i = c.deckInfo.get(name);
        if (i.land()) return;
        c.cut.add(name);
        String ring = ringOf(i);
        if (ring != null) c.ringCount.merge(ring, -1, Integer::sum);
        JsonObject o = card(c, c.deckRules.get(name), i, "cut", why, ring, ring == null ? null : -gain(c, ring, -1));
        c.cuts.add(o);
    }

    /** The weakest card to make room: off plan, in no ring that would drop below its target, least played with the commander. */
    private static String weakest(Ctx c) {
        String best = null;
        double bestV = 9;
        for (Map.Entry<String, RealCurve.Info> e : c.deckInfo.entrySet()) {
            String n = e.getKey();
            RealCurve.Info i = e.getValue();
            if (i.land() || c.cut.contains(n) || c.onPlan.contains(n) || c.engine.contains(n) || i.role().equals(RealCurve.WINCON) || c.gcInDeck.contains(n) || staple(n) || wanted(c, n)) continue;
            String ring = ringOf(i);
            if (ring != null && c.bands.get(ring) != null && c.ringCount.getOrDefault(ring, 0) - 1 < c.bands.get(ring)[1]) continue;
            double w = OptimizerPool.with(c.commanders, n);
            if (w > 0.3) continue;   // a card most decks with this commander run is not "the weakest"
            double v = (w >= 0 ? w : OptimizerPool.usual(n)) + 0.02 * (4 - i.effective());
            if (v < bestV) { bestV = v; best = n; }
        }
        return best;
    }

    /** R15 lab-advice: a format staple (in 70%+ of all sample decks that could run it: Sol Ring 85%, Arcane Signet 72%) is never cut to make room (the fallback cut Sol Ring in cEDH steps). */
    static boolean staple(String name) { return OptimizerPool.usual(name) >= 0.7; }

    /** A card to cut and the plain reason shown with it. */
    record Room(String name, String why) {}

    /**
     * R15 lab-advice: when weakest() finds nothing (every off-plan card props up a ring at its target, or is popular with
     * the commander), "you choose the cut" was shown for 1,250 ladder steps in R14. A transparent fallback, in order:
     *   1. the least-played OFF-PLAN card even if its ring dips below the target or most sample decks run it (it is
     *      still off plan; for precon commanders the precon dominates the sample decks, so every card reads "popular");
     *   2. (ladder only, onPlanOk) the least-played on-plan card that is not central: in under 15% of the commander's sample
     *      decks, costs 4 or more, not a finisher, Game Changer, land or the commander. The deck's engine (cards most decks
     *      with this commander run) is never offered.
     * Returns null only when nothing qualifies (the player chooses).
     */
    private static Room room(Ctx c, boolean onPlanOk) {
        String w = weakest(c);
        if (w != null) return new Room(w, offPlanWhy(c, w));
        String best = null;
        double bestV = 9;
        // (precon commanders: the precon itself dominates their sample decks, so its cards all read "popular" (> 30%);
        // among off-plan cards the least-played one is still the fairest cut)
        for (Map.Entry<String, RealCurve.Info> e : c.deckInfo.entrySet()) {
            String n = e.getKey();
            RealCurve.Info i = e.getValue();
            if (i.land() || c.cut.contains(n) || c.onPlan.contains(n) || c.engine.contains(n) || i.role().equals(RealCurve.WINCON) || c.gcInDeck.contains(n) || staple(n) || comboPiece(c, n)) continue;
            double pw = OptimizerPool.with(c.commanders, n);
            double v = (pw >= 0 ? pw : OptimizerPool.usual(n)) + 0.02 * (4 - i.effective());
            if (v < bestV) { bestV = v; best = n; }
        }
        if (best != null) {
            String ring = ringOf(c.deckInfo.get(best));
            // R15 lab-polish: "it takes your board wipes one below the target" (it read "your board wipes dips")
            return new Room(best, "makes room: the least-played off-plan card" + (ring == null ? "" : " (it takes your " + RING_LABEL.getOrDefault(ring, ring).toLowerCase(Locale.ROOT) + " one below the target)"));
        }
        if (!onPlanOk) return null;
        bestV = 9;
        for (Map.Entry<String, RealCurve.Info> e : c.deckInfo.entrySet()) {
            String n = e.getKey();
            RealCurve.Info i = e.getValue();
            if (i.land() || c.cut.contains(n) || !c.onPlan.contains(n) || c.engine.contains(n) || i.role().equals(RealCurve.WINCON) || c.gcInDeck.contains(n) || staple(n) || comboPiece(c, n) || Optimizer.costFor(i, c.costs) < 4) continue;   // R15 lab-polish: at its usual cost
            double pw = OptimizerPool.with(c.commanders, n);
            if (pw < 0 || pw >= 0.15) continue;   // unknown commander: no evidence a card is not central, so the player chooses
            double v = pw - 0.02 * Optimizer.costFor(i, c.costs);
            if (v < bestV) { bestV = v; best = n; }
        }
        if (best == null) return null;
        // not "makes room..." on purpose: the page folds those into one "the weakest off-plan cards" footnote, and this one is on plan
        return new Room(best, "the least-played card of your plan (in " + OptimizerPool.pct(Math.max(0, OptimizerPool.with(c.commanders, best)))
                + " of the sample decks with your commander, costs " + Optimizer.costFor(c.deckInfo.get(best), c.costs) + "): every off-plan card is needed");
    }

    /** 0.3.3 (optimize audit): "rarely played with your commander" only when it is (under 10% of the sample decks; it was said up to 30%). */
    private static String offPlanWhy(Ctx c, String name) {
        double w = OptimizerPool.with(c.commanders, name);
        return "makes room: off plan" + (OptimizerPool.known(c.commanders) && w >= 0 && w < 0.10 ? ", and rarely played with your commander in the sample decks" : "");
    }

    // ------------------------------------------------------------------ adds

    private static void bracketAdds(Ctx c, List<OptimizerPool.Cand> pool, int target) {
        if (target <= c.bracketNow) return;
        for (JsonObject o : stepUp(c, pool, target, true)) {
            // R14 lab: stepUp has already committed every pick; one past the swap limit must be taken back, or the
            // upgraded list grew past 100 cards (194 of 223 decks at a cEDH goal: "should have no more than 99 cards")
            if (c.adds.size() >= MAX_SWAPS) { unpick(c, o); continue; }
            c.adds.add(o);
        }
    }

    /**
     * What moving up to `target` takes: Game Changers up to the bracket's need, then (4+) fast mana and a tutor, then
     * (4+) a two-card combo that the deck is one card away from. commit = add them to the plan's state.
     */
    private static List<JsonObject> stepUp(Ctx c, List<OptimizerPool.Cand> pool, int target, boolean commit) {
        List<JsonObject> out = new ArrayList<>();
        Set<String> taken = new HashSet<>(c.picked);
        int gc = commit ? c.gcAfter : c.gcInDeck.size();
        // Brackets 2026-12: Bracket 4 starts at four Game Changers (up to six), Bracket 5 at seven
        int wantGc = target == 3 ? Math.max(1, Math.min(3, gc + 2)) : target == 4 ? Math.max(4, Math.min(6, gc)) : 7;
        int fastNow = commit ? c.fastAfter : (c.base.getAsJsonObject("bracket").has("fastMana") ? c.base.getAsJsonObject("bracket").getAsJsonArray("fastMana").size() : 0);
        List<OptimizerPool.Cand> sorted = new ArrayList<>(pool);
        sorted.sort(Comparator.comparingDouble((OptimizerPool.Cand x) -> -score(c, x)));
        int saveTarget = c.target;
        c.target = target;
        // R15 lab-advice: pass 0 takes only Game Changers with evidence for THIS deck (played with the commander, its text,
        // or a combo); pass 1 (only if pass 0 found none) falls back to the best score, so a goal can still be reached.
        // Crop Rotation (no lands theme) and Thassa's Oracle (no combo) were offered on popularity alone.
        int gcAdded = 0;
        for (int pass = 0; pass < 2 && gc < wantGc && (pass == 0 || gcAdded == 0); pass++) {
            for (OptimizerPool.Cand x : sorted) {
                if (gc >= wantGc) break;
                if (!x.gameChanger() || taken.contains(x.name()) || !allowedLoose(c, x, commit)) continue;
                if (x.info().land() && !FAST_MANA.contains(x.name())) continue;   // R14 lab: no Field of the Dead / Glacial Chasm in place of a spell
                if (c.data.isFastMana(x.name()) && fastNow >= BracketAnalyzer.fastLimit(target)) continue;   // Brackets 2026-12: none in 3, three in 4
                if (pass == 0 && !evidence(c, x, 0.05)) continue;
                out.add(addCard(c, x, "a Game Changer that fits this deck (" + (target == 3 ? "Bracket 3 allows up to three, none of them fast mana" : target == 4 ? "Bracket 4 allows up to six" : "Bracket " + target + " has no limit") + ")", commit));
                if (c.data.isFastMana(x.name())) fastNow++;
                taken.add(x.name());
                gc++;
                gcAdded++;
            }
        }
        if (target >= 4) {
            int fast = 0, tutors = 0;
            for (String n : c.deckInfo.keySet()) { if (FAST_MANA.contains(n)) fast++; if (BracketAnalyzer.isTutor(Optimizer.oracle(c.deckRules.get(n)))) tutors++; }
            int wantFast = target == 4 ? 1 : 3, wantTutors = target == 4 ? 2 : 5;
            for (OptimizerPool.Cand x : sorted) {
                if (fast >= wantFast) break;
                if (!FAST_MANA.contains(x.name()) || taken.contains(x.name()) || !allowedLoose(c, x, commit)) continue;
                boolean fastGc = c.data.isFastMana(x.name());
                if (fastGc && (fastNow >= BracketAnalyzer.fastLimit(target) || gc >= gcAllowed(target))) continue;   // Brackets 2026-12: at most three in Bracket 4
                out.add(addCard(c, x, "fast mana: faster starts are what Bracket " + target + " decks do" + (fastGc && target == 4 ? " (Bracket 4 allows up to three Permanent Fast Mana Game Changers)" : ""), commit));
                if (fastGc) { fastNow++; gc++; }
                taken.add(x.name());
                fast++;
            }
            for (OptimizerPool.Cand x : sorted) {
                if (tutors >= wantTutors) break;
                if (taken.contains(x.name()) || x.gameChanger() && gc >= wantGc || !BracketAnalyzer.isTutor(Optimizer.oracle(x.card().getRules())) || !allowedLoose(c, x, commit)) continue;
                if (!tutorHasTargets(c, Optimizer.oracle(x.card().getRules()))) continue;   // R15 lab-advice: no Steelshaper's Gift in a deck without Equipment
                if (!realTutor(c, x)) continue;   // R15 lab-polish: no Maralen of the Mornsong / Manipulate Fate / Search for Glory
                out.add(addCard(c, x, "a tutor: finds your best card or combo piece", commit));
                taken.add(x.name());
                tutors++;
            }
            boolean hasCombo = c.base.getAsJsonObject("bracket").getAsJsonArray("combos").size() > 0;
            if (!hasCombo) {
                Map<String, OptimizerPool.Cand> byName = new HashMap<>();
                for (OptimizerPool.Cand x : pool) byName.put(BracketAnalyzer.norm(x.name()), x);
                for (BracketAnalyzer.Combo combo : c.data.combos) {
                    List<OptimizerPool.Cand> missing = new ArrayList<>();
                    boolean ok = true;
                    for (String p : combo.cards()) {
                        if (inDeckAfter(c, p)) continue;
                        OptimizerPool.Cand x = byName.get(BracketAnalyzer.norm(p));
                        if (x == null) { ok = false; break; }
                        missing.add(x);
                    }
                    if (!ok || missing.size() != 1 || taken.contains(missing.get(0).name())) continue;
                    OptimizerPool.Cand x = missing.get(0);
                    if (!allowedLoose(c, x, commit)) continue;   // 0.3.3 (optimize audit): the budget and the Game Changer / fast-mana limits hold here too
                    out.add(addCard(c, x, "completes the two-card combo " + String.join(" + ", combo.cards()) + " (" + combo.what() + ")", commit));
                    taken.add(x.name());
                    break;
                }
            }
        }
        c.target = saveTarget;
        return out;
    }

    /**
     * R15 lab-advice: evidence that a card belongs in THIS deck, beyond general popularity. Data first:
     *   - the missing piece of a combo: yes;
     *   - the commander has 5+ sample decks and the card is known to the corpus: at least `share` of those decks run it;
     *   - otherwise (a commander or a card the corpus does not know, e.g. a newer printing): it shares a specific mechanic
     *     with the commander's text or the deck's creature type (not the generic "draws a card" theme, which matched almost
     *     anything: Solitary Confinement as "protection" for Aminatou), or, for an unknown commander, it is on plan.
     */
    private static boolean evidence(Ctx c, OptimizerPool.Cand x, double share) {
        Fit f = fit(c, x);
        if (f.combo()) return true;
        boolean commanderKnown = x.with() >= 0 && x.n() >= 5, cardKnown = x.usual() >= 0.002;
        if (commanderKnown && cardKnown) return x.with() >= share;
        boolean text = false;
        for (Optimizer.Theme t : c.sctx.themes()) if (!t.id().equals("draw") && t.card().matcher(x.hay()).find()) { text = true; break; }
        if (!text && c.sctx.tribe() != null && x.card().getRules().getType().getCreatureTypes().contains(c.sctx.tribe())) text = true;
        return text || !commanderKnown && f.plan();
    }

    /**
     * R15 lab-polish: a tutor suggestion must be a card whose MAIN point is tutoring (RealCurve main role: Maralen of the
     * Mornsong's symmetric search and Manipulate Fate's "exile three" are not) and one that decks like this one actually
     * play: 2%+ of the commander's sample decks, or 2%+ of the same-colour-identity decks (Search for Glory was offered to
     * an Esper deck that no sample deck plays it in). A card the corpus does not know at all (a newer printing) needs a
     * Scryfall popularity rank in the top 2,000 when that data is loaded.
     */
    static boolean realTutor(Ctx c, OptimizerPool.Cand x) {
        if (!x.info().role().equals(RealCurve.TUTOR) || Optimizer.countsItself(x.card().getRules())) return false;
        // a search that puts the card into the graveyard (Entomb, Buried Alive) only tutors for a deck that plays from there
        if (TO_GRAVEYARD.matcher(Optimizer.oracle(x.card().getRules())).find()) {
            int rec = 0;
            for (RealCurve.Info i : c.deckInfo.values()) if (i.tags().contains("recursion")) rec++;
            String st = c.style == null ? "" : c.style.id();
            if (!st.equals("reanimator") && !st.equals("aristocrats") && rec < 6) return false;
        }
        if (x.with() >= 0.02 || x.base() >= 0.02) return true;
        if (x.usual() >= 0.002) return false;   // known to the corpus, but rarely played by decks like this
        ScryfallBulk.Info bi = ScryfallBulk.card(x.name());
        return bi != null && bi.rank() > 0 && bi.rank() <= 2000;
    }

    private static final java.util.regex.Pattern TO_GRAVEYARD = java.util.regex.Pattern.compile("(?i)search your library for [^.]*(?:put|and put) (?:it|them|that card|those cards) into your graveyard");

    private static final java.util.regex.Pattern TUTOR_FOR = java.util.regex.Pattern.compile(
            "(?i)search(?:es)? your library for (?:a|an|one|two|three|up to \\w+|any number of|x)\\b([^.]*?)\\bcards?\\b");

    /**
     * R15 lab-advice: a narrow tutor ("an Equipment card", "an Aura or Equipment card", "an artifact card") is only worth
     * suggesting when the deck has at least 6 cards it can find; "a card" (any) always qualifies.
     */
    static boolean tutorHasTargets(Ctx c, String oracle) {
        java.util.regex.Matcher m = TUTOR_FOR.matcher(oracle == null ? "" : oracle);
        if (!m.find()) return true;
        String what = m.group(1).toLowerCase(Locale.ROOT);
        List<String> kinds = new ArrayList<>();
        for (String k : List.of("equipment", "aura", "artifact", "creature", "enchantment", "instant", "sorcery", "planeswalker", "legendary"))
            if (what.contains(k)) kinds.add(k);
        if (kinds.isEmpty()) return true;
        int n = 0;
        for (Map.Entry<String, CardRules> e : c.deckRules.entrySet()) {
            String type = e.getValue().getType().toString().toLowerCase(Locale.ROOT);
            for (String k : kinds) if (type.contains(k)) { n++; break; }
        }
        return n >= 6;
    }

    private static boolean allowedLoose(Ctx c, OptimizerPool.Cand x, boolean commit) {
        if (!commit) {
            if (c.deckInfo.containsKey(x.name())) return false;
            if (c.budget != null) {
                Double p = OptimizerPrices.cached(x.name());
                if (p != null && !p.isNaN() && p > c.budget + 0.001) return false;
            }
            return true;
        }
        return allowed(c, x, c.target >= 4);   // 0.3.3 (optimize audit): a Bracket 3 goal added Thassa's Oracle AND Demonic Consultation
    }

    private static void ringAdds(Ctx c, List<OptimizerPool.Cand> pool) {
        List<String> rings = new ArrayList<>(List.of("draw", "ramp", "interaction", "wipes", "protection"));
        // biggest gap (relative to the target) first
        rings.sort(Comparator.comparingDouble((String r) -> c.ringCount.getOrDefault(r, 0) / Math.max(1, c.bands.get(r)[1])));
        List<OptimizerPool.Cand> sorted = new ArrayList<>(pool);
        sorted.sort(Comparator.comparingDouble((OptimizerPool.Cand x) -> -score(c, x)));
        boolean progress = true;
        while (progress && c.adds.size() < MAX_SWAPS) {
            progress = false;
            for (String r : rings) {
                if (c.adds.size() >= MAX_SWAPS) break;
                double[] band = c.bands.get(r);
                if (c.ringCount.getOrDefault(r, 0) >= band[1]) continue;
                OptimizerPool.Cand best = null;
                for (OptimizerPool.Cand x : sorted) {
                    // R15 lab-advice: + evidence (2% of the commander's sample decks, its text or a combo): no Dawn's Truce /
                    // Courageous Resolve "protection" that no deck with this commander plays, just to fill a ring
                    if (!doesJob(x, r) || x.info().land() || score(c, x) < 0.03 || !allowed(c, x, false) || !evidence(c, x, 0.02)) continue;
                    if (!onPlan(c, x) && best == null) { best = x; continue; }   // remember the best, but prefer an on-plan one of the next few
                    if (onPlan(c, x)) { if (best == null || score(c, x) > score(c, best) - 0.08) best = x; break; }
                }
                if (best == null) continue;
                // R15 lab-polish: the deck as it is (it counted up with each add: "you have 4 card draw cards", then 5, 6, 7)
                c.adds.add(addCard(c, best, "you have " + countWords(r, c.start.getOrDefault(r, 0))
                        + "; the " + c.base.getAsJsonObject("style").get("label").getAsString() + " target is about " + fmt(band[1]), true, r));
                progress = true;
            }
        }
    }

    /** R15 lab-advice: "1 protection card", "3 board wipes" (it read "you have 1 protection cards", "2 board wipes cards"). */
    static String countWords(String ring, int n) {
        return n + " " + ringNoun(ring) + (n == 1 ? "" : "s");
    }

    /** R15 lab-polish: one card of a ring, in words ("draw source": "card draw card" read clumsily). */
    static String ringNoun(String ring) {
        return switch (ring) {
            case "draw" -> "draw source";
            case "ramp" -> "ramp piece";
            case "interaction" -> "removal / interaction card";
            case "wipes" -> "board wipe";
            case "protection" -> "protection card";
            default -> RING_LABEL.getOrDefault(ring, ring).toLowerCase(Locale.ROOT) + " card";
        };
    }

    /**
     * R15 lab-polish: the most an add may cost (effective) for the ring it fills; a card that does the job only at a
     * price no deck pays for that job is not suggested for it (Sapling Nursery, a 7-drop, was added as "protection").
     */
    static final Map<String, Integer> RING_MAX_COST = Map.of("ramp", 4, "draw", 5, "interaction", 5, "wipes", 7, "protection", 4);

    static boolean fitsCost(RealCurve.Info i, String ring) {
        Integer max = ring == null ? null : RING_MAX_COST.get(ring);
        return max == null || i.effective() <= max;
    }

    /** Adds = cuts: fill the room the cuts made with on-plan cards, or cut the weakest cards to make room. */
    private static void balance(Ctx c, List<OptimizerPool.Cand> pool) {
        List<OptimizerPool.Cand> sorted = new ArrayList<>(pool);
        sorted.sort(Comparator.comparingDouble((OptimizerPool.Cand x) -> -score(c, x)));
        while (c.adds.size() < c.cuts.size()) {
            OptimizerPool.Cand best = null;
            // a cut card's ring first (a like-for-like swap), else the best on-plan card
            String ring = null;
            int i = c.adds.size();
            if (i < c.cuts.size()) {
                JsonObject cutO = c.cuts.get(i).getAsJsonObject();
                ring = cutO.has("ring") && !cutO.get("ring").isJsonNull() ? cutO.get("ring").getAsString() : null;
            }
            for (OptimizerPool.Cand x : sorted) {
                if (x.info().land() || !allowed(c, x, false)) continue;
                if (ring != null ? doesJob(x, ring) && onPlan(c, x) : onPlan(c, x)) { best = x; break; }
            }
            if (best == null) for (OptimizerPool.Cand x : sorted) if (!x.info().land() && allowed(c, x, false) && (ring == null || doesJob(x, ring))) { best = x; break; }
            if (best == null) for (OptimizerPool.Cand x : sorted) if (!x.info().land() && allowed(c, x, false)) { best = x; break; }
            if (best == null) break;
            // 0.3.3 (optimize audit): "fits your plan" only for a card that is on plan, "replaces a ..." only for one that does that job
            boolean plan = onPlan(c, best), like = ring != null && fills(best.info(), ring);
            c.adds.add(addCard(c, best, like ? "replaces " + Optimizer.a(ringNoun(ring)) + " " + ringNoun(ring) + " you cut" + (plan ? ", and fits your plan" : "")   // R15 lab-polish: it read "a card draw card"
                    : plan ? "fits the " + c.base.getAsJsonObject("style").get("label").getAsString() + " plan" : "the best replacement we found in your colours", true, ring));
        }
        while (c.cuts.size() < c.adds.size()) {
            String w = weakest(c);
            if (w == null) {   // nothing safe to cut: drop the last add
                JsonObject last = c.adds.remove(c.adds.size() - 1).getAsJsonObject();
                unpick(c, last);
                continue;
            }
            cutCard(c, w, offPlanWhy(c, w));
        }
    }

    private static void unpick(Ctx c, JsonObject o) {
        String n = o.get("name").getAsString();
        if (o.has("basicFor")) { c.basics.remove(n); return; }   // a basic land in place of a cut Game Changer land
        c.picked.remove(n);
        if (o.has("price") && !o.get("price").isJsonNull()) c.spent -= o.get("price").getAsDouble(); else c.unknownPrices--;
        if (o.has("ring") && !o.get("ring").isJsonNull()) c.ringCount.merge(o.get("ring").getAsString(), -1, Integer::sum);
        if (o.get("gameChanger").getAsBoolean()) c.gcAfter--;
        if (c.data.isFastMana(n)) c.fastAfter--;
    }

    private static JsonObject addCard(Ctx c, OptimizerPool.Cand x, String why, boolean commit) { return addCard(c, x, why, commit, null); }

    /** forRing: the ring this card was picked for (a reactive protection spell counts as protection here), else its main ring. */
    private static JsonObject addCard(Ctx c, OptimizerPool.Cand x, String why, boolean commit, String forRing) {
        String ring = forRing != null && fills(x.info(), forRing) ? forRing : ringOf(x.info());
        int g = ring == null ? 0 : gain(c, ring, +1);
        JsonObject o = card(c, x.card().getRules(), x.info(), "add", why, ring, ring == null ? null : g);
        JsonObject syn = new JsonObject();
        Fit f = fit(c, x);
        List<String> reasons = new ArrayList<>();
        if (x.with() >= 0 && x.n() >= 5) {
            syn.addProperty("with", Math.round(100 * x.with()));
            syn.addProperty("lift", Math.round(100 * x.lift()));
            syn.addProperty("base", Math.round(100 * x.base()));
            syn.addProperty("n", x.n());
            // R15 lab-advice: a share near zero is not a reason to add the card; say "rarely" plainly instead of "in 0% of ..."
            if (x.with() < 0.05 && x.lift() <= 0.02) reasons.add("rarely played with your commander in the sample decks (" + OptimizerPool.pct(x.with()) + " of " + x.n() + ")");
            else reasons.add("in " + OptimizerPool.pct(x.with()) + " of " + x.n() + " sample decks with your commander vs. " + OptimizerPool.pct(x.base())
                    + " of same-colour decks (" + (Math.round(100 * x.lift()) > 0 ? "+" : "") + Math.round(100 * x.lift()) + ")");   // R15 lab-polish: "+0" and "0" both appeared
        }
        if (f.plan()) reasons.add("on plan for your style");
        else if (f.tag()) reasons.add("tagged for your style (Scryfall Tagger)");
        if (f.text()) reasons.add("matches your commander's text");
        if (f.combo()) reasons.add("completes a known combo with your deck");
        if (f.rank() > 0) reasons.add("popular in Commander (rank " + f.rank() + ", via Scryfall)");
        if (x.with() < 0) reasons.add("your commander is not in the sample decks");
        else if (x.n() < 5) reasons.add("only " + x.n() + " sample deck" + (x.n() == 1 ? "" : "s") + " with your commander");
        if (reasons.isEmpty()) reasons.add("a common pick in these colours");
        syn.addProperty("label", "Our estimate: " + String.join(" · ", reasons));
        syn.addProperty("fit", Math.round(100 * Math.max(0, score(c, x))));
        syn.addProperty("onPlan", f.plan());
        o.add("synergy", syn);
        if (commit) {
            c.picked.add(x.name());
            if (ring != null) c.ringCount.merge(ring, 1, Integer::sum);
            if (x.gameChanger()) c.gcAfter++;
            if (c.data.isFastMana(x.name())) c.fastAfter++;
            Double p = OptimizerPrices.cached(x.name());
            if (p != null && !p.isNaN()) c.spent += p; else c.unknownPrices++;
        }
        return o;
    }

    /** Ring points gained (+1) or lost (-1) by one card of that ring, under the goal's band. */
    private static int gain(Ctx c, String ring, int delta) {
        double[] band = c.bands.get(ring);
        if (band == null) return 0;
        int n = c.ringCount.getOrDefault(ring, 0);
        return delta > 0 ? Optimizer.anchored(n + 1, band) - Optimizer.anchored(n, band) : Optimizer.anchored(n + 1, band) - Optimizer.anchored(n, band);
    }

    private static JsonObject card(Ctx c, CardRules r, RealCurve.Info i, String action, String why, String ring, Integer gain) {
        JsonObject o = new JsonObject();
        o.addProperty("name", r.getName());
        o.addProperty("action", action);
        o.addProperty("does", OptimizerPool.does(r));
        o.addProperty("role", i.role());
        o.addProperty("roleLabel", roleLabel(i));   // R15 lab-polish: the role in words (Lightning Greaves read "Proactive" next to "-10 protection")
        o.addProperty("effective", i.effective());
        if (ring != null) {
            o.addProperty("ring", ring);
            o.addProperty("ringLabel", RING_LABEL.get(ring));
            if (gain != null) o.addProperty("gain", gain);
        } else {
            o.add("ring", com.google.gson.JsonNull.INSTANCE);
        }
        Double p = OptimizerPrices.cached(r.getName());
        if (p != null && !p.isNaN()) o.addProperty("price", round2(p)); else o.add("price", com.google.gson.JsonNull.INSTANCE);
        o.add("buy", OptimizerPrices.buy(r.getName()));   // R13: Scryfall's purchase links, as-is (the page's buyLink adds nothing yet)
        o.addProperty("why", why);
        o.addProperty("gameChanger", c.data.gameChangers.containsKey(BracketAnalyzer.norm(r.getName())));
        o.addProperty("onPlan", onPlan(c, i, r, OptimizerStyles.hay(r)));
        return o;
    }

    /** R15 lab-polish: a card's role in words, as the Real curve tab names it, with Protection / Defence for permanents that do that. */
    static String roleLabel(RealCurve.Info i) {
        return switch (i.role()) {
            case RealCurve.WINCON -> "Finisher";
            case RealCurve.WIPE -> "Board wipe";
            case RealCurve.RAMP -> "Ramp";
            case RealCurve.DRAW -> "Card draw";
            case RealCurve.TUTOR -> "Tutor";
            case RealCurve.LAND -> "Land";
            case RealCurve.REACTIVE -> i.tags().contains("counter") ? "Counterspell" : i.tags().contains("removal") ? "Removal" : i.tags().contains("protection") ? "Protection" : "Reactive";
            default -> i.tags().contains("protection") ? "Protection" : i.tags().contains("defence") ? "Defence (taxes attackers)" : i.tags().contains("recursion") ? "Recursion" : "Proactive";
        };
    }

    private static JsonArray swaps(Ctx c) {
        JsonArray out = new JsonArray();
        Set<Integer> used = new HashSet<>();
        for (JsonElement ce : c.cuts) {
            JsonObject cut = ce.getAsJsonObject();
            String ring = cut.get("ring").isJsonNull() ? null : cut.get("ring").getAsString();
            int pick = -1;
            if (cut.has("basic"))   // Brackets 2026-12: a Game Changer land goes out for its basic land
                for (int k = 0; k < c.adds.size(); k++) if (!used.contains(k) && c.adds.get(k).getAsJsonObject().has("basicFor")
                        && c.adds.get(k).getAsJsonObject().get("basicFor").getAsString().equals(cut.get("name").getAsString())) { pick = k; break; }
            for (int k = 0; pick < 0 && k < c.adds.size(); k++) {
                if (used.contains(k) || c.adds.get(k).getAsJsonObject().has("basicFor")) continue;
                JsonElement ar = c.adds.get(k).getAsJsonObject().get("ring");
                String r2 = ar == null || ar.isJsonNull() ? null : ar.getAsString();
                if (java.util.Objects.equals(ring, r2)) { pick = k; break; }
            }
            if (pick < 0) for (int k = 0; k < c.adds.size(); k++) if (!used.contains(k)) { pick = k; break; }
            if (pick < 0) break;
            used.add(pick);
            JsonObject s = new JsonObject();
            s.addProperty("out", cut.get("name").getAsString());
            s.addProperty("in", c.adds.get(pick).getAsJsonObject().get("name").getAsString());
            out.add(s);
        }
        return out;
    }

    // ------------------------------------------------------------------ lands only

    /**
     * 0.3.4 (player report fb-0106): the lands-only plan. Every swap is a land for a land, so the deck keeps its size, its number
     * of lands and its bracket: Game Changer lands are neither added nor taken out. How good a land is for this deck is how
     * often the sample decks of this commander (of these colours when it is unknown) play it, damped for small samples; at
     * most MAX_SWAPS swaps, in this order:
     *   1. special lands those decks play (15% or more) for a land outside the commander's colours, a special land hardly any of
     *      them play (under 5%), or a basic land;
     *   2. a basic land for a special land hardly any of them play that makes no colour of yours, or enters tapped for one;
     *   3. a basic land of a colour with too few lands for one of a colour with plenty.
     * A colour "has enough" when its share of the lands makes it that its share of the coloured mana symbols of your cards asks for;
     * no swap takes a colour below that. Basics stay at or above FEWEST_BASICS.
     */
    private static void landPlan(Ctx c) {
        Map<String, OptimizerPool.Cand> known = new HashMap<>();
        List<OptimizerPool.Cand> in = new ArrayList<>();
        for (OptimizerPool.Cand x : OptimizerPool.candidates(c.commanders, c.mask, Set.of(), c.data)) {
            if (!x.info().land()) continue;
            known.put(x.name(), x);
            if (!c.deckInfo.containsKey(x.name()) && !x.gameChanger() && landShare(x) >= LAND_PLAYED) in.add(x);
        }
        in.sort(Comparator.comparingDouble((OptimizerPool.Cand x) -> -landShare(x)).thenComparing(OptimizerPool.Cand::name));
        Lands l = lands(c);
        // 1. special lands that decks like this one play
        for (OptimizerPool.Cand x : in) {
            if (c.adds.size() >= MAX_SWAPS) break;
            if (!allowed(c, x, false)) continue;
            int makes = makes(x.card().getRules(), c.mask);
            String out = null;
            double worst = landShare(x) - LAND_PLAYED + 0.05;   // clearly better: 10 points or more
            for (String n : l.count.keySet()) {
                if (!l.canGo(c, n) || !l.stays(n, makes)) continue;
                double v = value(c, known, l, n);
                if (v < worst) { worst = v; out = n; }
            }
            if (out == null) continue;
            JsonObject a = addCard(c, x, landWhy(c, x), true);
            swapLand(c, l, out, x.name(), makes, a, outWhy(c, known, out, "makes room for " + x.name()));
        }
        // 2. special lands that do little here, for a basic
        for (String n : new ArrayList<>(l.count.keySet())) {
            if (c.adds.size() >= MAX_SWAPS) break;
            if (BASICS.contains(n) || !l.canGo(c, n) || value(c, known, l, n) >= LAND_RARE) continue;
            boolean off = (c.deckRules.get(n).getColorIdentity().getColor() & ~c.mask) != 0;
            int now = l.makes.get(n);
            if (!off && Integer.bitCount(now) > 1 || !off && now != 0 && !tapped(c.deckRules.get(n))) continue;
            String basic = l.wantedBasic(c);
            if (basic != null && l.stays(n, colour(basic))) basicSwap(c, l, n, basic, outWhy(c, known, n, "a basic land does more here"));
        }
        // 3. the basics follow the colours of the cards
        while (c.adds.size() < MAX_SWAPS) {
            String basic = l.wantedBasic(c), out = null;
            if (basic == null || l.sources(colour(basic)) >= l.want(colour(basic))) break;
            int spare = 0;
            for (String n : l.count.keySet()) {
                if (!BASICS.contains(n) || n.equals(basic) || !l.canGo(c, n)) continue;
                int s = l.sources(colour(n)) - l.want(colour(n));
                if (s > spare) { spare = s; out = n; }
            }
            if (out == null) break;
            basicSwap(c, l, out, basic, "more lands make " + colourWord(colour(out)) + " than your cards ask for");
        }
    }

    /** Estimates: a land is "played" by decks like this one from this share on, "hardly played" under the other. */
    static final double LAND_PLAYED = 0.15, LAND_RARE = 0.05;
    /** The fewest basic lands kept, by number of colours (0-5): nine in ten of Forge's Commander precons run at least about this many. */
    static final int[] FEWEST_BASICS = { 13, 25, 13, 9, 9, 6 };
    private static final int[] WUBRG = { 1, 2, 4, 8, 16 };   // forge.card.MagicColor
    private static final String[] BASIC_OF = { "Plains", "Island", "Swamp", "Mountain", "Forest" }, WORD_OF = { "white", "blue", "black", "red", "green" };

    /** How often decks like this one play the land: with the commander when enough of them are known, else in the same colours. */
    private static double landShare(OptimizerPool.Cand x) { return x.with() >= 0 && x.n() >= 5 ? x.inc() : x.base(); }

    /** The deck's lands while the plan changes them. */
    private static final class Lands {
        final Map<String, Integer> count = new java.util.TreeMap<>(), makes = new HashMap<>();   // name -> copies, colours it makes
        final Map<Integer, Integer> symbols = new LinkedHashMap<>();   // colour -> coloured mana symbols on the deck's cards
        int total, allSymbols, basics, fewest;

        int sources(int colour) {
            int n = 0;
            for (Map.Entry<String, Integer> e : count.entrySet()) if ((makes.get(e.getKey()) & colour) != 0) n += e.getValue();
            return n;
        }

        int want(int colour) { return allSymbols == 0 ? 0 : (int) Math.ceil((double) total * symbols.getOrDefault(colour, 0) / allSymbols); }

        /** May one copy of this land leave at all? Never a kept one, a Game Changer (the bracket stays) or one of the last basics. */
        boolean canGo(Ctx c, String n) {
            return !named(c.keep, n) && !c.gcInDeck.contains(n) && !c.picked.contains(n) && !c.basics.contains(n) && (!BASICS.contains(n) || basics > fewest);
        }

        /** With this land out and one that makes `in` instead, has every colour it made still enough? */
        boolean stays(String out, int in) {
            for (int col : WUBRG) if ((makes.get(out) & col) != 0 && (in & col) == 0 && sources(col) - 1 < want(col)) return false;
            return true;
        }

        /** The basic of the colour that is shortest of lands (the snow one when the deck plays that). */
        String wantedBasic(Ctx c) {
            String best = null;
            double least = Double.MAX_VALUE;
            for (int i = 0; i < 5; i++) {
                if ((c.mask & WUBRG[i]) == 0 || want(WUBRG[i]) == 0) continue;
                double have = (double) sources(WUBRG[i]) / want(WUBRG[i]);
                if (have < least) { least = have; best = count.containsKey("Snow-Covered " + BASIC_OF[i]) && !count.containsKey(BASIC_OF[i]) ? "Snow-Covered " + BASIC_OF[i] : BASIC_OF[i]; }
            }
            return best;
        }
    }

    private static Lands lands(Ctx c) {
        Lands l = new Lands();
        for (RealCurve.Line x : RealCurve.linesOf(c.deck)) {
            CardRules r = x.rules();
            RealCurve.Info i = RealCurve.of(r);
            if (i != null && i.land() && !x.commander()) {
                l.count.merge(i.name(), x.count(), Integer::sum);
                l.makes.put(i.name(), makes(r, c.mask));
                l.total += x.count();
                if (BASICS.contains(i.name())) l.basics += x.count();
                continue;
            }
            if (r.getManaCost() == null) continue;
            for (forge.card.mana.ManaCostShard s : r.getManaCost()) for (int col : WUBRG) if ((c.mask & col) != 0 && (s.getColorMask() & col) != 0) {
                l.symbols.merge(col, x.count(), Integer::sum);
                l.allSymbols += x.count();
            }
        }
        l.fewest = FEWEST_BASICS[Integer.bitCount(c.mask & 31)];
        return l;
    }

    private static final java.util.regex.Pattern ADDS = java.util.regex.Pattern.compile("(?i)\\badds? ([^.\\n]*)\\.(\\s*Spend this mana only)?"),
            ANY_COLOUR = java.util.regex.Pattern.compile("(?i)any (?:one )?color|any type|chosen color|color identity|combination of colors|of that color"),
            FETCHES = java.util.regex.Pattern.compile("(?i)search your library for (?:a|an|up to \\w+) ([^.\\n]*)"),
            TAPPED = java.util.regex.Pattern.compile("(?i)\\benters(?: the battlefield)? tapped\\b(?! unless)");

    /** The colours (of these) a land makes, read from its types and text: a fetch land makes what it finds; mana for some spells only is not counted. */
    static int makes(CardRules r, int mask) {
        int m = 0;
        String type = r.getType().toString(), text = Optimizer.oracle(r);
        for (int i = 0; i < 5; i++) if (type.contains(BASIC_OF[i])) m |= WUBRG[i];
        java.util.regex.Matcher a = ADDS.matcher(text);
        while (a.find()) {
            if (a.group(2) != null) continue;
            if (ANY_COLOUR.matcher(a.group(1)).find()) return mask & 31;
            for (int i = 0; i < 5; i++) if (a.group(1).contains("{" + "WUBRG".charAt(i) + "}") || a.group(1).contains("/" + "WUBRG".charAt(i) + "}") || a.group(1).contains("{" + "WUBRG".charAt(i) + "/")) m |= WUBRG[i];
        }
        java.util.regex.Matcher f = FETCHES.matcher(text);
        while (f.find()) {
            if (f.group(1).toLowerCase(Locale.ROOT).contains("basic land")) return mask & 31;
            for (int i = 0; i < 5; i++) if (f.group(1).contains(BASIC_OF[i])) m |= WUBRG[i];
        }
        return m & mask;
    }

    private static boolean tapped(CardRules r) { return TAPPED.matcher(Optimizer.oracle(r)).find(); }

    /** The colour of a basic land (0 for Wastes). */
    private static int colour(String basic) {
        for (int i = 0; i < 5; i++) if (basic.endsWith(BASIC_OF[i])) return WUBRG[i];
        return 0;
    }

    private static String colourWord(int colour) {
        for (int i = 0; i < 5; i++) if (WUBRG[i] == colour) return WORD_OF[i];
        return "colourless";
    }

    /** What a land of the deck is worth to it: -1 = it can't be played, a basic a little more than a land hardly anybody plays; a land the sample decks don't know is not judged. */
    private static double value(Ctx c, Map<String, OptimizerPool.Cand> known, Lands l, String n) {
        if ((c.deckRules.get(n).getColorIdentity().getColor() & ~c.mask) != 0) return -1;
        if (BASICS.contains(n)) return LAND_RARE - 0.001 * (l.sources(colour(n)) - l.want(colour(n)));   // the colour with the most to spare first
        OptimizerPool.Cand x = known.get(n);
        return x == null || x.usual() < 0.0005 ? 1 : landShare(x);
    }

    private static String outWhy(Ctx c, Map<String, OptimizerPool.Cand> known, String n, String why) {
        if ((c.deckRules.get(n).getColorIdentity().getColor() & ~c.mask) != 0) return "outside your commander's colour identity: a Commander deck can't play it";
        OptimizerPool.Cand x = known.get(n);
        return BASICS.contains(n) || x == null ? why : why + ": decks like yours rarely play " + n + " (" + OptimizerPool.pct(landShare(x)) + " of the sample decks)";
    }

    private static String landWhy(Ctx c, OptimizerPool.Cand x) {
        int m = makes(x.card().getRules(), c.mask);
        List<String> w = new ArrayList<>();
        for (int col : WUBRG) if ((m & col) != 0) w.add(colourWord(col));
        return "decks like yours play this land" + (w.isEmpty() ? " for what it does; it makes no colour of yours" : w.size() == Integer.bitCount(c.mask & 31) && w.size() > 1 ? "; it makes every colour of yours" : "; it makes " + String.join(" and ", w));
    }

    private static void basicSwap(Ctx c, Lands l, String out, String basic, String why) {
        PaperCard pc = FModel.getMagicDb().getCommonCards().getCard(basic);
        RealCurve.Info bi = pc == null ? null : RealCurve.of(pc.getRules());
        if (bi == null) return;
        int col = colour(basic);
        JsonObject a = card(c, pc.getRules(), bi, "add", "a basic land for " + colourWord(col) + ": " + l.sources(col) + " of your " + l.total + " lands make it, about " + l.want(col) + " would match your cards", null, null);
        c.basics.add(basic);
        swapLand(c, l, out, basic, col, a, why);
    }

    private static void swapLand(Ctx c, Lands l, String out, String in, int makes, JsonObject add, String why) {
        add.addProperty("basicFor", out);   // the pair shown side by side
        c.adds.add(add);
        JsonObject o = card(c, c.deckRules.get(out), c.deckInfo.get(out), "cut", why, null, null);
        o.addProperty("basic", in);
        c.cuts.add(o);
        c.landsOut.add(out);
        if (BASICS.contains(out)) l.basics--;
        if (l.count.merge(out, -1, Integer::sum) <= 0) l.count.remove(out);
        l.count.merge(in, 1, Integer::sum);
        l.makes.put(in, makes);
        if (BASICS.contains(in)) l.basics++;
    }

    /** How many lands the deck has against what its style asks for; the plan itself never changes that number. */
    private static String landNote(Ctx c) {
        int n = c.start.getOrDefault("lands", 0), lo = c.style.landsLo(), hi = c.style.landsHi();
        String label = c.base.getAsJsonObject("style").get("label").getAsString();
        return "Lands only: every swap is a land for a land, so your spells, the number of lands and the bracket stay. You have " + n + " land" + (n == 1 ? "" : "s") + "; " + label + " decks aim for " + lo + " to " + hi
                + (n < lo ? ": take out " + (lo - n) + " spell" + (lo - n == 1 ? "" : "s") + " for more." : n > hi ? ": " + (n - hi) + " could become " + (n - hi == 1 ? "a spell." : "spells.") : ".");
    }

    // ------------------------------------------------------------------ the ladder

    private static JsonArray ladder(Ctx c, List<OptimizerPool.Cand> pool) {
        JsonArray out = new JsonArray();
        for (int t = 2; t <= 5; t++) {
            JsonObject step = new JsonObject();
            step.addProperty("bracket", t);
            step.addProperty("name", c.data.bracketName(t));
            step.addProperty("current", t == c.bracketNow);
            JsonArray items = new JsonArray();
            double cost = 0;
            int unknown = 0;
            if (t < c.bracketNow) {
                step.addProperty("direction", "down");
                Ctx d = fork(c, t);
                bracketCuts(d, pool);
                List<OptimizerPool.Cand> sorted = new ArrayList<>(pool);
                sorted.sort(Comparator.comparingDouble((OptimizerPool.Cand x) -> -score(d, x)));
                List<JsonElement> cutList = new ArrayList<>();
                d.cuts.forEach(cutList::add);
                for (JsonElement ce : cutList) {
                    JsonObject cut = ce.getAsJsonObject();
                    items.add(cut);
                    if (cut.has("basic")) {   // Brackets 2026-12: a Game Changer land out, a basic land in
                        for (JsonElement ae : d.adds) if (ae.getAsJsonObject().has("basicFor") && ae.getAsJsonObject().get("basicFor").getAsString().equals(cut.get("name").getAsString())) { items.add(ae); break; }
                        continue;
                    }
                    String ring = cut.get("ring").isJsonNull() ? null : cut.get("ring").getAsString();
                    for (OptimizerPool.Cand x : sorted) {
                        if (x.info().land() || !allowed(d, x, false) || ring != null && !doesJob(x, ring)) continue;
                        JsonObject a = addCard(d, x, "a replacement that keeps Bracket " + t + (ring != null ? " and your " + RING_LABEL.get(ring).toLowerCase(Locale.ROOT) : ""), true);
                        items.add(a);
                        if (a.get("price").isJsonNull()) unknown++; else cost += a.get("price").getAsDouble();
                        break;
                    }
                }
                if (items.size() == 0) step.addProperty("note", "Nothing to remove: the list already fits Bracket " + t + " by these checks; Bracket " + t + " is also about how the deck plays.");
                int reads = reads(d);
                if (reads > t) step.addProperty("note", "With these changes the list still reads as Bracket " + reads + " by our checks.");
            } else if (t > c.bracketNow) {
                step.addProperty("direction", "up");
                Ctx u = fork(c, t);
                // R14 lab: every add comes with a matching cut (the weakest off-plan card), so the deck keeps its size;
                // an add with nothing safe to cut is dropped
                int yourCut = 0;
                for (JsonObject a : stepUp(u, pool, t, true)) {
                    Room w = room(u, true);   // R15 lab-advice: a transparent fallback before "you choose the cut"
                    items.add(a);
                    if (a.get("price").isJsonNull()) unknown++; else cost += a.get("price").getAsDouble();
                    if (w == null) { a.addProperty("cutYourself", true); yourCut++; continue; }   // nothing qualifies: the player picks
                    cutCard(u, w.name(), w.why());
                    items.add(u.cuts.get(u.cuts.size() - 1));
                }
                if (yourCut > 0) step.addProperty("cutYourself", yourCut);
                step.addProperty("note", (t == 3 ? "Bracket 3 (Clash): up to three Game Changers, none of them Permanent Fast Mana; no two-card combos; about seven turns."
                        : t == 4 ? "Bracket 4 (High-Power): up to six Game Changers (at most three Permanent Fast Mana); two-card combos and extra turns allowed; about five turns."
                        : "Bracket 5 (Unlimited): no limits beyond the banned list; it starts at seven Game Changers, four Permanent Fast Mana or mass land denial. cEDH decks are here, but not only them.")
                        + (yourCut > 0 ? " Every other card fits your plan, so choose " + yourCut + " card" + (yourCut == 1 ? "" : "s") + " to cut yourself to stay at 100." : ""));
                int reads = reads(u);   // 0.3.3 (optimize audit): the Bracket 5 step often lands at 4: say so
                if (reads < t) step.addProperty("note", step.get("note").getAsString() + " With only these changes the list reads as Bracket " + reads + " by our checks.");
            } else {
                step.addProperty("direction", "here");
                step.addProperty("note", "Where your deck is now (estimated).");
            }
            step.add("items", items);
            step.addProperty("cost", round2(cost));
            step.addProperty("unknown", unknown);
            out.add(step);
        }
        return out;
    }

    /** The bracket the list reads as with this step's cuts and adds. */
    private static int reads(Ctx c) {
        List<String> in = new ArrayList<>(c.picked);
        in.addAll(c.basics);
        return BracketAnalyzer.analyze(BracketAnalyzer.cardsOf(apply(c.deck, c.cut, in)), c.data).get("bracket").getAsInt();
    }

    // ------------------------------------------------------------------ the upgraded deck

    static Deck apply(Deck deck, java.util.Collection<String> out, java.util.Collection<String> in) {
        Deck d = new Deck(deck, deck.getName() + " (upgraded)");
        forge.deck.CardPool main = d.getMain();
        for (String n : out) {
            PaperCard hit = null;
            for (Map.Entry<PaperCard, Integer> e : main) if (e.getKey().getName().equals(n)) { hit = e.getKey(); break; }
            if (hit != null) main.remove(hit, 1);
        }
        for (String n : in) {
            PaperCard pc = FModel.getMagicDb().getCommonCards().getCard(n);
            if (pc != null) main.add(pc, 1);
        }
        return d;
    }

    /**
     * The list as text, in the my-decks .txt layout ("// Commander", "// Mainboard"). 0.3.3 (optimize audit): + the sideboard /
     * companion ("// Sideboard") and the set of a printing that is not the default one ("1 Sol Ring (C21)"): both were lost.
     * + the collector number when the set alone gives another version of the card ("1 Sol Ring (C21) 263").
     */
    static String text(Deck d) {
        StringBuilder sb = new StringBuilder("// Commander\n");
        if (d.has(DeckSection.Commander)) for (Map.Entry<PaperCard, Integer> e : d.get(DeckSection.Commander)) sb.append(line(e)).append('\n');
        sb.append("\n// Mainboard\n");
        List<String> lines = new ArrayList<>();
        for (Map.Entry<PaperCard, Integer> e : d.getMain()) lines.add(line(e));
        lines.sort(Comparator.comparing(s -> s.replaceFirst("^\\d+ ", "")));
        for (String l : lines) sb.append(l).append('\n');
        if (d.has(DeckSection.Sideboard) && !d.get(DeckSection.Sideboard).isEmpty()) {
            sb.append("\n// Sideboard\n");
            for (Map.Entry<PaperCard, Integer> e : d.get(DeckSection.Sideboard)) sb.append(line(e)).append('\n');
        }
        return sb.toString();
    }

    /**
     * 0.3.3 (checklist D-18): the new list with the old one's sections the game doesn't use (DeckImport.Result.unused: Attractions,
     * stickers ...), unchanged; the plan never looks at them. They come after a "// Sideboard" line, where the page's preview
     * stops counting the deck.
     */
    static String withUnused(String text, String unused) {
        if (unused.isEmpty()) return text;
        return text + (text.contains("\n// Sideboard\n") ? "" : "\n// Sideboard\n") + "\n" + unused + "\n";
    }

    private static String line(Map.Entry<PaperCard, Integer> e) {
        String name = e.getKey().getName(), set = e.getKey().getEdition(), number = e.getKey().getCollectorNumber();
        PaperCard usual = FModel.getMagicDb().getCommonCards().getCard(name);
        String plain = e.getValue() + " " + name;
        if (usual == null || set == null || !set.matches("[A-Za-z0-9]{2,6}") || samePrinting(usual, set, number)) return plain;
        // 0.3.3 (checklist B-180): the number only where it is needed, and only when the importer finds that printing by it
        if (number != null && number.matches("\\S+") && !samePrinting(DeckImport.find(name, set, false), set, number)
                && samePrinting(DeckImport.find(name, set, number, false), set, number)) return plain + " (" + set + ") " + number;
        return set.equals(usual.getEdition()) ? plain : plain + " (" + set + ")";
    }

    private static boolean samePrinting(PaperCard pc, String set, String number) {
        return pc != null && set.equals(pc.getEdition()) && java.util.Objects.equals(number, pc.getCollectorNumber());
    }

    private static JsonObject brief(JsonObject b) {
        JsonObject o = new JsonObject();
        o.add("bracket", b.get("bracket"));
        o.add("name", b.get("name"));
        o.add("label", b.get("label"));
        o.addProperty("gameChangers", b.getAsJsonArray("gameChangers").size());
        o.addProperty("fastMana", b.has("fastMana") ? b.getAsJsonArray("fastMana").size() : 0);
        o.add("turnsText", b.get("turnsText"));
        o.addProperty("combos", b.getAsJsonArray("combos").size());
        o.addProperty("tutors", b.getAsJsonArray("tutors").size());
        return o;
    }

    private static List<String> toList(JsonArray a) {
        List<String> l = new ArrayList<>();
        for (JsonElement e : a) l.add(e.getAsString());
        return l;
    }

    static double round2(double d) { return Math.round(d * 100) / 100.0; }

    private static String fmt(double d) { return d == Math.rint(d) ? String.valueOf((long) d) : String.format(Locale.ROOT, "%.1f", d); }
}
