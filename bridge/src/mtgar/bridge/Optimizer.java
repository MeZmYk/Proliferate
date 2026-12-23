// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import forge.card.CardRules;
import forge.deck.Deck;

/**
 * R11 optimizer, phase 1 (no network): the Deck Lab "Optimize" tab. R12: every score is relative to a PLAY STYLE
 * (OptimizerStyles): body "style" = a style id, or absent / "auto" = the deck's own plan. The answer adds "style",
 * "current" (the inferred style), "styles" (3-6 that suit the commander), "bracket" (full BracketAnalyzer answer), "onPlan".
 *   POST /api/curve/optimize  {"text","commanders","name","format","style"} | {"file"} | {"precon"}  (same body as /api/curve)
 *   -> {"ok","estimated":true,"deck","rings":[{"id","label","score","word","count","target","detail","cards":[..],"also":[..]}],
 *       "cuts":[{"name","reason"}],"needs":[".."],"intro":{"commanders","bracket","archetype","gameChangers","roles","text"},
 *       "themes":[..]}
 *
 * SCORE FORMULA (all estimated, documented here and in docs/APP-API.md):
 *   Role rings (card draw, ramp, removal/interaction) count cards by their PRIMARY RealCurve role, exactly as the precon
 *   baseline (bridge/web/app/data/real-curve-baseline.json, 184 bundled precons) counts them: draw = draw + tutor,
 *   interaction = wipe + reactive cards that remove or counter (R15 lab-advice: combat tricks, Fogs and protection
 *   spells no longer count as interaction; protection has its own ring), ramp = ramp. The count is mapped piecewise-linearly through anchors
 *     0 -> 0%,  p25 -> 50%,  median -> 70%,  p75 -> 90%,  p75 + (p75 - p25) -> 100%
 *   so a deck at the precon median reads "OK" and a top-quarter deck reads "Strong".
 *   Board wipes and Protection count role or tag ("wipe", "protection"). R14 lab: "good stuff" now uses the real precon
 *   quartiles from real-curve-baseline.json (184 precons: wipes 2/3/4, protection 0/1/2, p25 raised to 0.5 by floorP25);
 *   the old estimated anchors (wipes 1/2/3, protection 2/4/6) stay as the fallback when the baseline has no such entry.
 *   Lands: 36-38 lands = 100%, minus 12 points per land below 36 and 10 per land above 38 (MYTHICAL: 35-42, typical 37).
 *   Curve: 60% from the average effective cost (lower is better: precon p75 4.06 -> 50, median 3.79 -> 70, p25 3.55 -> 90,
 *   3.3 or less -> 100, 5.0 -> 0) + 40% from proactive plays by turn 2 (anchors from the baseline's proactiveBy2).
 *   Synergy (ESTIMATED): themes read from the commander's rules text (a fixed list of mechanics below); the share of
 *   nonland cards that touch at least one theme, scaled so 60% of the deck = 100. No themes found -> no score.
 *   Words: under 50 "Low", 50-74 "OK", 75+ "Strong".
 */
final class Optimizer {
    private Optimizer() {}

    /** One mechanic: if the commander's text matches cmd, cards whose type line or text matches card share the theme. */
    record Theme(String id, String label, String archetype, Pattern cmd, Pattern card) {}

    static final List<Theme> THEMES = List.of(
            new Theme("spells", "instants and sorceries", "Spellslinger", p("\\binstant\\b|\\bsorcery\\b|noncreature spell"), p("\\binstant\\b|\\bsorcery\\b|noncreature spell|copy target")),
            new Theme("artifacts", "artifacts", "Artifacts", p("\\bartifacts?\\b"), p("\\bartifacts?\\b")),
            new Theme("enchantments", "enchantments", "Enchantress", p("\\benchantments?\\b"), p("\\benchantments?\\b|\\baura\\b")),
            new Theme("tokens", "tokens", "Go-wide tokens", p("\\btokens?\\b"), p("create[^.]*\\btoken|populate")),
            new Theme("counters", "+1/+1 counters", "+1/+1 counters", p("\\+1/\\+1 counter"), p("\\+1/\\+1 counter|proliferate")),
            new Theme("graveyard", "the graveyard", "Graveyard", p("graveyard"), p("graveyard|\\bmill|flashback|unearth|escape")),
            new Theme("sacrifice", "sacrifice", "Aristocrats", p("sacrifice|\\bdies\\b"), p("sacrifice|\\bdies\\b")),
            new Theme("lifegain", "life gain", "Lifegain", p("gains? [^.]*life|lifelink"), p("gains? [^.]*life|lifelink")),
            new Theme("damage", "direct damage", "Burn", p("deals? [^.]*damage to (?:any target|each (?:opponent|player)|target (?:creature or )?(?:player|opponent|planeswalker))"), p("deals? [^.]*damage|double damage")),
            new Theme("combat", "attacking", "Aggro / combat", p("whenever [^.]*attacks|combat damage to a player"), p("\\bhaste\\b|double strike|extra combat|attacks|combat damage")),
            new Theme("lands", "lands", "Landfall / lands", p("landfall|lands? (?:you control )?enters?|play an additional land"), p("landfall|search your library for [^.]*land|play an additional land|lands? you control")),
            new Theme("draw", "drawing cards", "Card-draw value", p("whenever you draw|draws? (?:a|your second) card"), p("\\bdraws? ")));

    private static Pattern p(String re) { return Pattern.compile(re, Pattern.CASE_INSENSITIVE); }

    // ------------------------------------------------------------------ route (R11 optimizer, from ValuePack)

    static JsonObject api(HttpCall ex, String method, File myDecks, BracketAnalyzer.Data data) throws Exception {
        if (!method.equals("POST")) return AppServer.error("POST a deck");
        String text = new String(IoCompat.readAll(ex.getRequestBody()), StandardCharsets.UTF_8);   // R21 android: IoCompat (Android 8-12)
        JsonObject req = text.isBlank() ? new JsonObject() : JsonParser.parseString(text).getAsJsonObject();
        if (!LiveGame.forgeReady()) {
            JsonObject o = AppServer.error("the card database is still loading; try again in a few seconds");
            o.addProperty("loading", true);
            return o;
        }
        boolean commander = !req.has("format") || !"constructed".equalsIgnoreCase(req.get("format").getAsString());
        Deck deck;
        JsonArray leftOut = new JsonArray();
        if (req.has("file")) {
            String n = req.get("file").getAsString();
            if (n.contains("/") || n.contains("\\") || n.contains("..")) return AppServer.error("bad file name");
            File f = new File(myDecks, n);
            if (!f.isFile()) return AppServer.error("no deck file my-decks/" + n);
            DeckImport.Result r = DeckImport.read(f, commander);
            deck = r.deck() != null ? r.deck() : r.parsed();
            leftOut = leftOut(r);
            if (DeckImport.notADeck(r) != null) return AppServer.error(DeckImport.notADeck(r));
            if (deck != null) deck.setName(n.replaceFirst("(?i)\\.(txt|dck|dec)$", ""));
        } else if (req.has("precon")) {
            File pf = LiveGame.precon(req.get("precon").getAsString());
            deck = forge.deck.io.DeckSerializer.fromFile(pf);
            if (deck != null) deck.setName(pf.getName().replaceFirst("\\.dck$", ""));
        } else if (req.has("text")) {
            if (!req.has("name")) req.addProperty("name", "Deck");
            DeckImport.Result r = TesterServer.parsePasted(req, commander);
            deck = r.deck() != null ? r.deck() : r.parsed();
            leftOut = leftOut(r);
            if (DeckImport.notADeck(r) != null) return AppServer.error(DeckImport.notADeck(r));
        } else {
            return AppServer.error("send \"text\", \"file\" or \"precon\"");
        }
        if (deck == null) return AppServer.error("could not read that deck");
        JsonObject out = optimize(deck, data, req.has("style") && !req.get("style").isJsonNull() ? req.get("style").getAsString() : null);
        out.add("leftOut", leftOut);
        return out;
    }

    /** 0.3.3 (lab audit): the lines the game did not recognise, as typed: no number of the answer counts them, so the page says so. */
    static JsonArray leftOut(DeckImport.Result r) {
        JsonArray out = new JsonArray();
        for (JsonElement e : r.lines()) if (!e.getAsJsonObject().get("ok").getAsBoolean()) out.add(e.getAsJsonObject().get("typed").getAsString());
        return out;
    }

    // ------------------------------------------------------------------ the analysis

    static String oracle(CardRules r) {
        StringBuilder sb = new StringBuilder();
        try {
            if (r.getMainPart() != null && r.getMainPart().getOracleText() != null) sb.append(r.getMainPart().getOracleText());
            if (r.getOtherPart() != null && r.getOtherPart().getOracleText() != null) sb.append('\n').append(r.getOtherPart().getOracleText());
        } catch (RuntimeException ignored) { /* no text */ }
        // R15 lab-advice: Forge's oracle text keeps line breaks as a literal backslash-n, so "\nWhen X enters" had no word
        // boundary before "When": every style / theme pattern starting with \b missed first-of-line words (Blink found 4 of
        // Aminatou's ETB creatures, the "draws a card" theme missed "Draw a card")
        return sb.toString().replace("\\n", "\n");
    }

    static JsonObject optimize(Deck deck, BracketAnalyzer.Data data) { return optimize(deck, data, null); }

    /**
     * R12 optimizer: styleId = one of OptimizerStyles.STYLES, or null / "auto" = "Keep my plan" (the style the deck
     * already plays, inferred from its cards and commander). Every band, cut and need is relative to that style.
     */
    static JsonObject optimize(Deck deck, BracketAnalyzer.Data data, String styleId) { return optimize(deck, data, styleId, null); }

    /** 0.3.3 (optimize audit): alsoId = the second style of a blended plan, so "after" is scored on the same plan as "before". */
    static JsonObject optimize(Deck deck, BracketAnalyzer.Data data, String styleId, String alsoId) {
        List<RealCurve.Line> lines = RealCurve.linesOf(deck);
        JsonObject base = CurveStats.baseline();
        JsonObject st = base == null || !base.has("static") ? null : base.getAsJsonObject("static");
        JsonObject rc = RealCurve.analyze(lines, base);
        JsonObject sum = rc.getAsJsonObject("summary");

        // commander themes (phase 1, still used by "good stuff") and the style (R12)
        List<String> commanders = new ArrayList<>();
        StringBuilder cmdText = new StringBuilder();
        for (RealCurve.Line l : lines) if (l.commander()) { commanders.add(l.rules().getName()); cmdText.append(oracle(l.rules())).append('\n'); }
        List<Theme> themes = new ArrayList<>();
        for (Theme t : THEMES) if (t.cmd().matcher(cmdText).find()) themes.add(t);
        OptimizerStyles.Ctx ctx = new OptimizerStyles.Ctx(OptimizerStyles.tribe(lines), OptimizerStyles.comboPieces(data), themes);
        List<OptimizerStyles.Fit> ranked = OptimizerStyles.rank(lines, ctx);
        OptimizerStyles.Fit current = ranked.get(0);
        OptimizerStyles.Style chosen = OptimizerStyles.byId(styleId);
        OptimizerStyles.Style style = chosen != null ? chosen : current.style();
        boolean good = style.id().equals(OptimizerStyles.GOOD);
        // "Keep my plan" can be a blend: a second style that fits almost as well (Firesong: Spellslinger + Burn) is on plan too
        OptimizerStyles.Style style2 = chosen == null || good ? null : OptimizerStyles.byId(alsoId);
        if (chosen == null && ranked.size() > 1 && !good) {
            OptimizerStyles.Fit f2 = ranked.get(1);
            if (!f2.style().id().equals(OptimizerStyles.GOOD) && f2.fit() >= 1.0 && f2.fit() >= current.fit() - 0.3) style2 = f2.style();
        }
        String styleName = style.id().equals(OptimizerStyles.TRIBAL) && ctx.tribe() != null ? ctx.tribe() + " tribal" : style.label();

        String planName = style2 == null ? styleName : styleName + " + " + style2.label();   // 0.3.3: the blend counts both, so it names both

        // per-card buckets (main deck, commanders out)
        Map<String, List<String>> counted = new LinkedHashMap<>(), also = new LinkedHashMap<>();
        for (String k : List.of("draw", "ramp", "interaction", "wipes", "protection", "lands", "curve", "synergy")) { counted.put(k, new ArrayList<>()); also.put(k, new ArrayList<>()); }
        Map<String, Integer> n = new LinkedHashMap<>();
        Map<String, Integer> themeHits = new LinkedHashMap<>();
        List<RealCurve.Info> nonland = new ArrayList<>();
        Map<String, Boolean> onPlan = new LinkedHashMap<>();
        // R15 lab-advice: the commander's ENGINE = permanents that share a mechanic named in the commander's own text (the
        // phase-1 themes) and pay it off. They are never suggested as cuts, whatever style is chosen (Princess Irulan's
        // Psychosis Crawler, Fate Unraveler and Queza were cut as "off plan" for Control)
        Set<String> engine = new LinkedHashSet<>();
        Map<String, Integer> copies = new LinkedHashMap<>();
        boolean fills = fillsGraveyard(cmdText.toString());
        CostCtx kc = costCtx(lines);   // R15 lab-polish: miracle set-up, creature / artifact counts for alternative costs
        int nonlandCount = 0, synergyCount = 0;
        for (RealCurve.Line l : lines) {
            if (l.commander()) continue;
            RealCurve.Info i = RealCurve.of(l.rules());
            if (i == null) continue;
            int c = l.count();
            String role = i.role();
            if (i.land()) { add(counted, n, "lands", i.name(), c); continue; }
            nonland.add(i);
            copies.merge(i.name(), c, Integer::sum);
            nonlandCount += c;
            String hay = OptimizerStyles.hay(l.rules());
            for (Theme t : themes) if (t.card().matcher(hay).find()) themeHits.merge(t.id(), c, Integer::sum);
            boolean plan = OptimizerStyles.onPlan(style, ctx, i, l.rules(), hay) || style2 != null && OptimizerStyles.onPlan(style2, ctx, i, l.rules(), hay);
            onPlan.put(i.name(), plan);
            // only the PAYOFF permanents (proactive, not a draw / ramp / removal card the rings already count): the themes are
            // broad ("instant", "draws a card"), and protecting every matching spell left nothing to cut
            if (i.permanent() && RealCurve.group(role).equals(RealCurve.PROACTIVE))
                for (Theme t : themes) if (t.card().matcher(hay).find()) { engine.add(i.name()); break; }
            if (fills && bringsBack(l.rules())) engine.add(i.name());   // 0.3.4 (fb-0182): reanimation for a commander that fills your graveyard
            if (i.permanent() && multiplied(l.rules(), lines) >= ENOUGH_TO_MULTIPLY) engine.add(i.name());   // 0.3.3 (fb-0066): Doubling Season with enough to double
            if (role.equals(RealCurve.DRAW) || role.equals(RealCurve.TUTOR)) add(counted, n, "draw", i.name(), c);
            else if (i.tags().contains("draw") || i.tags().contains("tutor")) also.get("draw").add(i.name());
            if (role.equals(RealCurve.RAMP)) add(counted, n, "ramp", i.name(), c);
            else if (i.tags().contains("ramp")) also.get("ramp").add(i.name());
            if (i.interaction()) add(counted, n, "interaction", i.name(), c);   // R15 lab-advice: removal / counters / wipes, not combat tricks or Fogs
            else if (i.tags().contains("removal") || i.tags().contains("counter")) also.get("interaction").add(i.name());
            if (role.equals(RealCurve.WIPE) || i.tags().contains("wipe")) add(counted, n, "wipes", i.name(), c);
            if (i.tags().contains("protection")) add(counted, n, "protection", i.name(), c);
            // early plays: cheap proactive cards, and (R12) cheap cards that are the style's plan (a 1-mana burn spell in a burn deck)
            if (i.effective() <= 2 && (RealCurve.group(role).equals(RealCurve.PROACTIVE) || plan && !role.equals(RealCurve.RAMP))) add(counted, n, "curve", i.name(), c);
            if (plan) { synergyCount += c; add(counted, n, "synergy", i.name(), c); }
        }

        // bands: the style's (Proliferate's estimates), or the precon quartiles for "good stuff"
        double[] qd = good ? q(st, "draw", 4, 5, 7) : style.draw(), qr = good ? q(st, "ramp", 7, 8, 10) : style.ramp(),
                qi = good ? q(st, "interaction", 7, 8, 10) : style.interaction(),
                qw = good ? floorP25(q(st, "wipes", 1, 2, 3)) : style.wipes(), qpr = good ? floorP25(q(st, "protection", 2, 4, 6)) : style.protection();   // R14 lab: real precon quartiles
        double[] qp2 = q(st, "proactiveBy2", 4, 6, 8);
        String src = good ? "precons" : styleName + " target";
        JsonArray rings = new JsonArray();
        rings.add(ring("draw", "Card draw", anchored(get(n, "draw"), qd), get(n, "draw"), qd, "card draw + tutors (main role); " + src + " " + range(qd), counted, also));
        rings.add(ring("ramp", "Ramp", anchored(get(n, "ramp"), qr), get(n, "ramp"), qr, "ramp pieces (main role); " + src + " " + range(qr), counted, also));
        int lands = get(n, "lands");
        int lo = style.landsLo(), hi = style.landsHi();
        int landScore = (int) Math.max(0, Math.min(100, 100 - (lands < lo ? 12 * (lo - lands) : lands > hi ? 10 * (lands - hi) : 0)));
        rings.add(ring("lands", "Lands", landScore, lands, new double[] { lo, (lo + hi) / 2.0, hi }, "lands (" + (good ? "typical" : styleName + " target") + " " + lo + "–" + hi + ")", counted, also));
        rings.add(ring("interaction", "Removal / interaction", anchored(get(n, "interaction"), qi), get(n, "interaction"), qi, "removal, counters, burn and wipes (main role); " + src + " " + range(qi), counted, also));
        rings.add(ring("wipes", "Board wipes", anchored(get(n, "wipes"), qw), get(n, "wipes"), qw, "board wipes; " + src + " " + range(qw), counted, also));
        rings.add(ring("protection", "Protection", anchored(get(n, "protection"), qpr), get(n, "protection"), qpr, "cards that protect your things; " + src + " " + range(qpr), counted, also));
        double ae = sum.get("avgEffective").getAsDouble();
        int early = get(n, "curve");
        double shift = style.curveTarget() - 3.79;   // a style that wants a lower curve reads the same cost as worse
        int curveScore = (int) Math.round(0.6 * avgScore(ae - shift) + 0.4 * anchored(early, qp2));
        rings.add(ring("curve", "Curve", curveScore, early, qp2, String.format(Locale.ROOT, "average effective cost %.2f (%s %.1f); %d early play%s at 2 mana or less (typical %s)",
                ae, good ? "precon median" : styleName + " aims for about", style.curveTarget(), early, early == 1 ? "" : "s", range(qp2)), counted, also));   // R15 lab-polish: "1 early play"
        JsonObject sy;
        if (good && themes.isEmpty()) {
            sy = ring("synergy", "Synergy", -1, 0, null, "no themes found in the commander's text", counted, also);
            sy.addProperty("score", (String) null);
            sy.addProperty("word", "n/a");
        } else {
            double share = nonlandCount == 0 ? 0 : (double) synergyCount / nonlandCount;
            int sc = (int) Math.round(Math.min(100, 100 * share / style.share()));
            sy = ring("synergy", "Synergy", sc, synergyCount, null, Math.round(100 * share) + "% of nonland cards are on plan for " + planName
                    + (good ? " (" + labels(themes) + ")" : "") + "; " + Math.round(100 * style.share()) + "% reads 100", counted, also);
        }
        sy.addProperty("estimated", true);
        rings.add(sy);

        // cards to cut (suggestions), relative to the style: on-plan cards are never cut for being "too many"
        JsonArray cuts = new JsonArray();
        Set<String> cutNames = new LinkedHashSet<>();
        for (RealCurve.Info i : sorted(nonland, true)) {   // far above the curve
            boolean plan = Boolean.TRUE.equals(onPlan.get(i.name())) || engine.contains(i.name());
            int limit = plan ? (int) Math.max(8, ae + 4) : (int) Math.max(7, ae + 3);
            // R15 lab-polish: judged at the cost it is usually cast for (a miracle with set-up, suspend, emerge...), and never
            // cut for its cost when that cost is not the point (cascade, storm, convoke with many creatures...)
            int cost = costFor(i, kc);
            if (cost >= limit && !i.role().equals(RealCurve.WINCON) && !i.role().equals(RealCurve.WIPE)) {
                cut(cuts, cutNames, i.name(), "miracle".equals(i.alt())
                        ? "costs " + i.effective() + " to cast normally, far above your average of " + String.format(Locale.ROOT, "%.1f", ae)
                          + "; its miracle cost (" + i.altCost() + ") needs ways to set up the top of your library, and this deck has few"
                        : "plays like " + a(cost) + " " + cost + "-drop, far above your average of " + String.format(Locale.ROOT, "%.1f", ae));
            }
        }
        java.util.function.Predicate<RealCurve.Info> offPlan = i -> !Boolean.TRUE.equals(onPlan.get(i.name())) && !engine.contains(i.name());
        // a role is "too many" only by its OFF-PLAN cards: the plan's own burn / counters / ramp never count against it
        // R15 lab-polish: "12 off-plan draw and tutor cards" (it read "12 off-plan card draw cards")
        cutOverload(cuts, cutNames, nonland, copies, kc, "off-plan interaction cards", qi, src, i -> i.interaction() && offPlan.test(i), i -> i.role().equals(RealCurve.REACTIVE));
        cutOverload(cuts, cutNames, nonland, copies, kc, "off-plan ramp pieces", qr, src, i -> i.role().equals(RealCurve.RAMP) && offPlan.test(i), i -> true);
        cutOverload(cuts, cutNames, nonland, copies, kc, "off-plan draw and tutor cards", qd, src, i -> (i.role().equals(RealCurve.DRAW) || i.role().equals(RealCurve.TUTOR)) && offPlan.test(i), i -> i.role().equals(RealCurve.DRAW));
        if (!good || !themes.isEmpty()) {
            for (RealCurve.Info i : sorted(nonland, true)) {   // off-plan: pricey proactive cards that are not the style's plan
                int cost = costFor(i, kc);   // R15 lab-polish: alternative costs; pillow-fort / attack taxes ("defence") protect you
                if (RealCurve.group(i.role()).equals(RealCurve.PROACTIVE) && !i.role().equals(RealCurve.WINCON) && cost >= 5
                        && offPlan.test(i) && !i.tags().contains("protection") && !i.tags().contains("defence") && !i.tags().contains("draw")) {
                    cut(cuts, cutNames, i.name(), "costs " + cost + ("miracle".equals(i.alt()) ? " (its miracle cost, " + i.altCost() + ", needs ways to set up the top of your library)" : "")
                            + " and is not part of the " + planName + " plan" + (good ? " (" + labels(themes) + ")" : ""));
                }
            }
        }
        while (cuts.size() > 8) cuts.remove(cuts.size() - 1);

        // what the deck needs, for this style
        JsonArray needs = new JsonArray();
        String nsrc = good ? "precon median" : src;
        need(needs, get(n, "draw"), qd[1], "card draw / tutor", nsrc);
        need(needs, get(n, "ramp"), qr[1], "ramp", nsrc);
        need(needs, get(n, "interaction"), qi[1], "removal / interaction", nsrc);
        need(needs, get(n, "wipes"), qw[1], "board wipe", nsrc);
        need(needs, get(n, "protection"), qpr[1], "protection", nsrc);
        if (lands < lo) needs.add("+" + (lo - lands) + " land" + (lo - lands == 1 ? "" : "s") + " to reach " + lo + " (" + src + " " + lo + "–" + hi + ")");
        if (lands > hi + 2) needs.add("-" + (lands - hi) + " lands: " + lands + " is more than " + (good ? "most decks run" : styleName + " needs") + " (" + lo + "–" + hi + ")");
        if (early < qp2[0]) needs.add("+" + (int) Math.ceil(qp2[1] - early) + " cheap plays (2 mana or less) that advance the plan (typical " + fmt(qp2[1]) + ")");
        if (ae > style.curveTarget() + 0.3) needs.add("Lower the curve: average effective cost " + String.format(Locale.ROOT, "%.2f", ae) + " (" + styleName + " aims for about " + String.format(Locale.ROOT, "%.1f", style.curveTarget()) + ")");

        // deck intro card (rule zero): the plan is the deck's OWN style, whatever the user is exploring
        JsonObject bracket = BracketAnalyzer.analyze(BracketAnalyzer.cardsOf(deck), data);
        String arche = current.style().id().equals(OptimizerStyles.GOOD) ? archetype(themes, themeHits, n, qr, qi)
                : current.style().id().equals(OptimizerStyles.TRIBAL) && ctx.tribe() != null ? "Tribal (" + ctx.tribe() + ")" : current.style().label();
        JsonObject intro = new JsonObject();
        JsonArray cmds = new JsonArray();
        commanders.forEach(cmds::add);
        intro.add("commanders", cmds);
        intro.addProperty("bracket", bracket.get("label").getAsString());
        intro.addProperty("bracketNumber", bracket.get("bracket").getAsInt());
        intro.addProperty("archetype", arche);
        intro.add("gameChangers", bracket.getAsJsonArray("gameChangers"));
        String roles = get(n, "ramp") + " ramp, " + get(n, "draw") + " card draw, " + get(n, "interaction") + " interaction ("
                + get(n, "wipes") + " wipe" + (get(n, "wipes") == 1 ? "" : "s") + "), " + get(n, "protection") + " protection, " + lands + " land" + (lands == 1 ? "" : "s");   // R15 lab-polish: "1 wipe"
        intro.addProperty("roles", roles);
        List<String> gcs = new ArrayList<>();
        for (JsonElement e : bracket.getAsJsonArray("gameChangers")) gcs.add(e.getAsString());
        String txt = "Deck: " + deck.getName() + "\nCommander: " + (commanders.isEmpty() ? "none" : String.join(" + ", commanders))
                + "\n" + bracket.get("label").getAsString() + "\nPlan (estimated): " + arche
                + "\nGame Changers: " + (gcs.isEmpty() ? "none" : gcs.size() + " (" + String.join(", ", gcs) + ")")
                + "\nRoles: " + roles + "\nAverage effective cost: " + String.format(Locale.ROOT, "%.2f", ae)
                + (bracket.getAsJsonArray("combos").size() > 0 ? "\nKnown combos: " + bracket.getAsJsonArray("combos").size() : "");
        intro.addProperty("text", txt);

        JsonObject out = new JsonObject();
        out.addProperty("ok", true);
        out.addProperty("estimated", true);
        out.addProperty("deck", deck.getName());
        JsonObject so = new JsonObject();
        so.addProperty("id", style.id());
        so.addProperty("label", planName);
        if (style2 != null) so.addProperty("also", style2.id());
        so.addProperty("blurb", style.blurb());
        so.addProperty("mode", chosen == null ? "auto" : "chosen");
        so.addProperty("bands", good ? "184 bundled precons (quartiles)" : "Proliferate's estimate for " + styleName + " decks");
        out.add("style", so);
        out.add("current", current.json(true));
        JsonArray suits = new JsonArray();
        for (OptimizerStyles.Fit f : OptimizerStyles.suits(ranked)) suits.add(f.json(f == current));
        out.add("styles", suits);
        if (ctx.tribe() != null) out.addProperty("tribe", ctx.tribe());
        out.add("rings", rings);
        out.add("cuts", cuts);
        out.add("needs", needs);
        out.add("intro", intro);
        out.add("bracket", bracket);
        JsonArray plan = new JsonArray();
        onPlan.forEach((k, v) -> { if (v) plan.add(k); });
        out.add("onPlan", plan);
        JsonArray eng = new JsonArray();
        engine.forEach(eng::add);
        out.add("engine", eng);   // R15 lab-advice: protected from cuts (see above)
        JsonArray th = new JsonArray();
        for (Theme t : themes) {
            JsonObject j = new JsonObject();
            j.addProperty("id", t.id());
            j.addProperty("label", t.label());
            j.addProperty("cards", themeHits.getOrDefault(t.id(), 0));
            th.add(j);
        }
        out.add("themes", th);
        out.add("summary", sum);
        return out;
    }

    // ------------------------------------------------------------------ helpers

    private static void add(Map<String, List<String>> counted, Map<String, Integer> n, String k, String name, int c) {
        counted.get(k).add(name);
        n.merge(k, c, Integer::sum);
    }

    private static int get(Map<String, Integer> n, String k) { return n.getOrDefault(k, 0); }

    private static double[] q(JsonObject st, String key, double a, double b, double c) {
        if (st != null && st.has(key) && st.get(key).isJsonObject()) {
            JsonObject o = st.getAsJsonObject(key);
            return new double[] { o.get("p25").getAsDouble(), o.get("median").getAsDouble(), o.get("p75").getAsDouble() };
        }
        return new double[] { a, b, c };
    }

    /**
     * R14 lab: a band whose p25 is 0 (precons: protection 0 / 1 / 2) would score a deck with none at all as 50 ("OK");
     * p25 is raised to 0.5 so none = 0 and one card = the median's 70.
     */
    static double[] floorP25(double[] q) { return q[0] >= 0.5 ? q : new double[] { 0.5, Math.max(q[1], 0.5), Math.max(q[2], 0.5) }; }

    /** 0 -> 0, p25 -> 50, median -> 70, p75 -> 90, p75 + (p75 - p25) -> 100 (see the class comment). */
    static int anchored(double count, double[] qs) {
        double[] x = { 0, qs[0], qs[1], qs[2], qs[2] + Math.max(1, qs[2] - qs[0]) };
        double[] y = { 0, 50, 70, 90, 100 };
        if (count >= x[4]) return 100;
        // R15 lab-advice: from the top, so tied quartiles give the higher mark (precon wipes 3 / 3 / 4: a deck with the
        // median 3 read 50 "OK", the p25 mark, instead of 70)
        for (int i = x.length - 2; i >= 1; i--) {
            if (count >= x[i]) {
                double span = x[i + 1] - x[i];
                return (int) Math.round(span <= 0 ? y[i] : y[i] + (y[i + 1] - y[i]) * (count - x[i]) / span);
            }
        }
        return (int) Math.round(x[1] <= 0 ? y[1] : y[1] * count / x[1]);
    }

    /** Average effective cost: 3.3 -> 100, 3.55 -> 90, 3.79 -> 70, 4.06 -> 50, 5.0 -> 0 (precon quartiles). */
    static double avgScore(double ae) {
        double[] x = { 3.3, 3.55, 3.79, 4.06, 5.0 }, y = { 100, 90, 70, 50, 0 };
        if (ae <= x[0]) return 100;
        if (ae >= x[4]) return 0;
        for (int i = 1; i < x.length; i++) if (ae <= x[i]) return y[i - 1] + (y[i] - y[i - 1]) * (ae - x[i - 1]) / (x[i] - x[i - 1]);
        return 0;
    }

    static String word(int score) { return score < 50 ? "Low" : score < 75 ? "OK" : "Strong"; }

    private static JsonObject ring(String id, String label, int score, int count, double[] qs, String detail,
                                   Map<String, List<String>> counted, Map<String, List<String>> also) {
        JsonObject o = new JsonObject();
        o.addProperty("id", id);
        o.addProperty("label", label);
        o.addProperty("score", score);
        o.addProperty("word", word(score));
        o.addProperty("count", count);
        if (qs != null) o.addProperty("typical", fmt(qs[1]));
        o.addProperty("detail", detail);
        JsonArray c = new JsonArray();
        new LinkedHashSet<>(counted.get(id)).forEach(c::add);
        o.add("cards", c);
        JsonArray a = new JsonArray();
        new LinkedHashSet<>(also.get(id)).forEach(a::add);
        o.add("also", a);
        return o;
    }

    private static String range(double[] qs) { return "middle half " + fmt(qs[0]) + "–" + fmt(qs[2]) + ", median " + fmt(qs[1]); }

    private static String fmt(double d) { return d == Math.rint(d) ? String.valueOf((long) d) : String.format(Locale.ROOT, "%.1f", d); }

    private static String labels(List<Theme> ts) {
        List<String> l = new ArrayList<>();
        for (Theme t : ts) l.add(t.label());
        return String.join(", ", l);
    }

    private static List<RealCurve.Info> sorted(List<RealCurve.Info> in, boolean expensiveFirst) {
        List<RealCurve.Info> l = new ArrayList<>(in);
        l.sort((a, b) -> expensiveFirst ? b.effective() - a.effective() : a.effective() - b.effective());
        return l;
    }

    private static void cut(JsonArray cuts, Set<String> names, String name, String reason) {
        if (!names.add(name)) return;
        JsonObject o = new JsonObject();
        o.addProperty("name", name);
        o.addProperty("reason", reason);
        o.addProperty("suggestion", true);
        cuts.add(o);
    }

    /** A role whose OFF-PLAN cards alone are well above the style's high mark (high + 3): the most expensive of them are cut candidates (R12). */
    private static void cutOverload(JsonArray cuts, Set<String> names, List<RealCurve.Info> nonland, Map<String, Integer> copies, CostCtx kc, String what, double[] qs,
                                    String src, java.util.function.Predicate<RealCurve.Info> counts, java.util.function.Predicate<RealCurve.Info> cuttable) {
        int count = 0;
        for (RealCurve.Info i : nonland) if (counts.test(i)) count += copies.getOrDefault(i.name(), 1);
        int extra = (int) Math.floor(count - (qs[2] + 3));
        if (extra <= 0) return;
        int k = 0;
        for (RealCurve.Info i : sorted(nonland, true)) {
            if (k >= Math.min(extra, 3)) break;
            if (!counts.test(i) || !cuttable.test(i) || names.contains(i.name()) || costFor(i, kc) < 0) continue;   // R15 lab-polish: not for its cost when the cost is not the point
            cut(cuts, names, i.name(), count + " " + what + " (" + src + ": " + fmt(qs[0]) + "–" + fmt(qs[2]) + "); one of the most expensive at " + costFor(i, kc));
            k++;
        }
    }

    /**
     * R15 lab-polish: "a" or "an" before a number as it is said ("an 8-drop", "an 11", "an 18", "a 7"): "an" for 8, 11, 18
     * and every number said "eighty..." / "eight hundred...".
     */
    static String a(long n) {
        String d = String.valueOf(Math.abs(n));
        return d.startsWith("8") || d.equals("11") || d.equals("18") || d.length() == 5 && (d.startsWith("11") || d.startsWith("18")) ? "an" : "a";
    }

    /** R15 lab-polish: "a" or "an" before a word ("an Equipment", "a one-drop", "a unique", "an hour"). */
    static String a(String word) {
        if (word == null || word.isEmpty()) return "a";
        if (Character.isDigit(word.charAt(0))) {
            int e = 0;
            while (e < word.length() && Character.isDigit(word.charAt(e))) e++;
            return a(Long.parseLong(word.substring(0, Math.min(e, 15))));
        }
        String w = word.toLowerCase(Locale.ROOT);
        if (w.matches("^(?:one|once|uni|use|usu|uti|eu|ewe|ur[aio]).*")) return "a";
        if (w.matches("^(?:hour|honest|honou?r|heir).*")) return "an";
        return "aeiou".indexOf(w.charAt(0)) >= 0 ? "an" : "a";
    }

    /**
     * 0.3.4 (player report fb-0182: Scion of the Ur-Dragon's reanimation was cut). A commander whose own text puts cards into
     * your graveyard (searches them there, mills you, puts "the rest" there) makes the cards that bring creatures and other
     * permanents back part of its engine: never a cut for being off plan or for their cost, whatever the style. Permanents
     * that die ("is put into your graveyard from the battlefield") and cards that mill only opponents are not meant.
     */
    static final Pattern FILLS_GRAVEYARD = Pattern.compile("(?<!\\bis )(?<!\\bare )(?<!\\bwas )(?<!\\bwere )(?<!\\bbe )(?<!\\bbeen )\\bputs? [^.\\n]*\\binto your graveyard\\b(?! from\\b)"
            + "|(?:(?:^|[.,:;\\u2014\\u2022]\\s*|\\byou (?:may )?|\\bthen |\\band )mill|\\beach player mills)\\b", Pattern.CASE_INSENSITIVE | Pattern.MULTILINE);

    static boolean fillsGraveyard(String commanderText) { return FILLS_GRAVEYARD.matcher(commanderText.replaceAll("\\([^)]*\\)", "")).find(); }

    /** Returns creature (or other nonland) cards from a graveyard to the battlefield, or lets you cast them from yours. */
    private static final Pattern BRINGS_BACK = p("\\b(?:creature|permanent|nonland|artifact|enchantment|planeswalker)\\b[^.\\n]*\\bcards?\\b[\\s\\S]{0,160}\\bgraveyards?\\b[\\s\\S]{0,200}\\b(?:to|onto) the battlefield"
            + "|\\bcast [^.\\n]*\\b(?:creature|permanent|artifact|enchantment)\\b[^.\\n]*\\bfrom your graveyard");

    static boolean bringsBack(CardRules card) { return BRINGS_BACK.matcher(oracle(card).replaceAll("\\([^)]*\\)", "")).find(); }

    /**
     * 0.3.4 (fb-0182: ONE Dragon's Approach was suggested as card draw). Cards the rules let a deck run many copies of
     * (Dragon's Approach, Relentless Rats, Shadowborn Apostle, Nazgul ...) are made for exactly that: one copy does little.
     */
    private static final Pattern MANY_COPIES = p("\\ba deck can have (?:any number of|up to \\w+) cards named\\b");

    static boolean manyCopies(CardRules card) { return MANY_COPIES.matcher(oracle(card)).find(); }

    /** Finds or counts cards with its own name (Squadron Hawk, Take Inventory): in a one-of-each deck it is no card draw or tutor. */
    static boolean countsItself(CardRules card) { return oracle(card).toLowerCase(Locale.ROOT).contains("cards named " + card.getName().toLowerCase(Locale.ROOT))
            || oracle(card).toLowerCase(Locale.ROOT).contains("card named " + card.getName().toLowerCase(Locale.ROOT)); }

    /**
     * 0.3.3 (player report fb-0066: Doubling Season was a cut for a Dinosaur deck every time). A card that adds to the tokens or
     * counters you make (Doubling Season, Parallel Lives, Hardened Scales) names no creature type, so for a Tribal deck it read
     * as an expensive off-plan card, whatever the deck makes. With this many other cards (commander included) that make what it
     * multiplies it is part of the deck's engine: never a cut for being off plan or for its cost. With fewer it is judged as
     * before. Halving what opponents make (Halving Season) is no part of it. The number is Proliferate's estimate: 8 of 99 is about one in the first 13 cards you see.
     */
    static final int ENOUGH_TO_MULTIPLY = 8;
    private static final Pattern MORE_TOKENS = p("one or more tokens\\b(?![^.\\n]*\\bhalf\\b)[^.\\n]*\\binstead"), MORE_COUNTERS = p("one or more counters\\b(?![^.\\n]*\\bhalf\\b)[^.\\n]*\\binstead"),
            MORE_PLUS = p("one or more \\+1/\\+1 counters\\b[^.\\n]*\\binstead"),
            MAKES_TOKENS = p("(?<!controller )(?<!opponent )\\bcreates? [^.\\n]*\\btokens?\\b"),
            MAKES_PLUS = p("\\b(?:puts?|enters? (?:the battlefield )?with) [^.\\n]*\\+1/\\+1 counters?\\b|\\bproliferate\\b"),
            MAKES_COUNTERS = p("\\b(?:puts?|enters? (?:the battlefield )?with) [^.\\n]*(?<!-1/-1 )(?<!stun )\\bcounters?\\b|\\bproliferate\\b");

    /** How many other cards of the deck make what this card multiplies (tokens, +1/+1 counters, any counters); 0 when it multiplies nothing. */
    static int multiplied(CardRules card, List<RealCurve.Line> lines) {
        String o = oracle(card);
        boolean tokens = MORE_TOKENS.matcher(o).find(), any = MORE_COUNTERS.matcher(o).find(), plus = MORE_PLUS.matcher(o).find();
        if (!tokens && !any && !plus) return 0;
        int n = 0;
        for (RealCurve.Line l : lines) {
            String t = oracle(l.rules());
            if (MORE_TOKENS.matcher(t).find() || MORE_COUNTERS.matcher(t).find() || MORE_PLUS.matcher(t).find()) continue;   // two doublers alone double nothing
            if (tokens && MAKES_TOKENS.matcher(t).find() || plus && MAKES_PLUS.matcher(t).find()
                    || any && (MAKES_COUNTERS.matcher(t).find() || l.rules().getType().isPlaneswalker())) n += l.count();
        }
        return n;
    }

    /** R15 lab-polish: what the deck offers for costs the effective cost does not model. */
    record CostCtx(boolean topSetup, int creatures, int artifacts) {}

    /** Puts or arranges cards on top of your library: what makes a miracle castable on purpose (Aminatou, Brainstorm, Sensei's Top). */
    static final Pattern TOP_SETUP = p("on top of (?:your|its owner's|their owner's) library|look at the top \\w+ cards? of your library[^.]*(?:in any order|on top)|rearrange|\\bscry \\d");

    static CostCtx costCtx(List<RealCurve.Line> lines) {
        boolean cmd = false;
        int setup = 0, creatures = 0, artifacts = 0;
        for (RealCurve.Line l : lines) {
            CardRules r = l.rules();
            if (r.getType().isLand()) continue;
            if (TOP_SETUP.matcher(oracle(r)).find()) { if (l.commander()) cmd = true; else setup += l.count(); }
            if (r.getType().isCreature()) creatures += l.count();
            if (r.getType().isArtifact()) artifacts += l.count();
        }
        return new CostCtx(cmd || setup >= 3, creatures, artifacts);
    }

    /**
     * R15 lab-polish: the cost a card is judged at for a cut, or -1 when it is never cut for its cost because the
     * alternative is the usual way to cast it (all estimates):
     *   miracle                          the miracle cost when the commander or 3+ cards set up the top of the library, else the effective cost
     *   suspend, emerge, evoke, ninjutsu, free   the alternative cost (it is cheaper: RealCurve only records it then)
     *   convoke                          -1 with 20+ creatures, else the effective cost; improvise -1 with 15+ artifacts
     *   cascade, storm, affinity, delve, "costs less for each"   -1 (the printed cost is not what the card costs or does)
     */
    static int costFor(RealCurve.Info i, CostCtx k) {
        if (i.alt() == null) return i.effective();
        return switch (i.alt()) {
            case "miracle" -> k != null && k.topSetup() ? Math.min(i.effective(), i.altCost()) : i.effective();
            case "suspend", "emerge", "evoke", "ninjutsu", "free" -> Math.min(i.effective(), Math.max(0, i.altCost()));
            case "convoke" -> k != null && k.creatures() >= 20 ? -1 : i.effective();
            case "improvise" -> k != null && k.artifacts() >= 15 ? -1 : i.effective();
            default -> -1;
        };
    }

    private static void need(JsonArray needs, int have, double target, String what, String typical) {
        int d = (int) Math.ceil(target - have);
        if (d > 0) needs.add("+" + d + " " + (d > 1 && what.equals("board wipe") ? "board wipes" : what) + " to reach the " + typical + " (" + fmt(target) + "; you have " + have + ")");   // R15 lab-advice: "+2 board wipes"
    }

    private static String archetype(List<Theme> themes, Map<String, Integer> hits, Map<String, Integer> n, double[] qr, double[] qi) {
        Theme best = null;
        for (Theme t : themes) if (best == null || hits.getOrDefault(t.id(), 0) > hits.getOrDefault(best.id(), 0)) best = t;
        if (best != null && hits.getOrDefault(best.id(), 0) >= 8) return best.archetype() + " (" + best.label() + ")";
        if (get(n, "interaction") > qi[2] + 2) return "Control";
        if (get(n, "ramp") > qr[2] + 2) return "Ramp / big spells";
        return "Midrange / good stuff";
    }
}
