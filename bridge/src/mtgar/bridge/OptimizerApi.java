// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import forge.deck.Deck;

/**
 * R12 optimizer routes (from ValuePack, one hook marked `R12 optimizer`); the deck body is the same as /api/curve/optimize:
 * {"text","commanders","name","format"} | {"file"} | {"precon"}.
 *   GET  /api/curve/optimize/styles  -> {"ok","styles":[{"id","label","blurb"}]}
 *   POST /api/curve/optimize/plan    deck + {"style"?, "bracket"?: 2-5, "budget"?: dollars, "lands"?: true (swap lands only,
 *                                    at the deck's own bracket)} -> OptimizerPlan.plan (no network)
 *   POST /api/curve/optimize/prices  deck + {"style"?, "online": true, "names"?: [..]} -> fetches missing Scryfall prices
 *                                    for the deck and the best candidates (or only "names", at most 150: the plan's
 *                                    unpriced suggestions), 24 h cache -> {"ok","fetched","requests","asked","offline"?,"error"?}
 *                                    R13: refused without "online": true (the "Online deck insights" switch).
 *   POST /api/curve/optimize/insights deck + {"online": bool} -> OptimizerOnline.insights: value (Scryfall prices),
 *                                    Commander Spellbook combos + bracket tag (cached 7 days per deck version), our
 *                                    bracket, bulk-data status. online false = no network at all (cached data only).
 */
final class OptimizerApi {
    private OptimizerApi() {}

    static JsonObject api(HttpCall ex, String path, String method, File myDecks, BracketAnalyzer.Data data, Path dataDir) throws Exception {
        OptimizerPrices.setDir(dataDir);
        OptimizerOnline.setDir(dataDir);   // R13 insights: spellbook-cache.json, scryfall-*.json.gz next to records.json
        ScryfallBulk.setDir(dataDir);
        if (path.equals("/api/curve/optimize/styles")) {
            JsonObject o = new JsonObject();
            o.addProperty("ok", true);
            o.add("styles", OptimizerStyles.catalog());
            return o;
        }
        if (!method.equals("POST")) return AppServer.error("POST a deck");
        String text = new String(IoCompat.readAll(ex.getRequestBody()), StandardCharsets.UTF_8);   // R21 android: IoCompat (Android 8-12)
        JsonObject req = text.isBlank() ? new JsonObject() : JsonParser.parseString(text).getAsJsonObject();
        if (!LiveGame.forgeReady()) {
            JsonObject o = AppServer.error("the card database is still loading; try again in a few seconds");
            o.addProperty("loading", true);
            return o;
        }
        Deck deck;
        String unused;
        try {
            Input in = readDeck(req, myDecks);
            deck = in.deck();
            unused = in.unused();
        } catch (IllegalArgumentException bad) {
            return AppServer.error(bad.getMessage());
        }
        String style = str(req, "style");
        if ("auto".equalsIgnoreCase(style)) style = null;
        switch (path) {
            case "/api/curve/optimize/plan": {
                Integer bracket;
                Double budget;
                try {   // R14 lab: a plain message for a bracket / budget that is not a number (was "For input string: ...")
                    bracket = req.has("bracket") && !req.get("bracket").isJsonNull() ? req.get("bracket").getAsInt() : null;
                } catch (RuntimeException bad) { return AppServer.error("bracket must be a number from 2 to 5"); }
                try {
                    budget = req.has("budget") && !req.get("budget").isJsonNull() ? req.get("budget").getAsDouble() : null;
                } catch (RuntimeException bad) { return AppServer.error("budget must be a number of dollars (or null for no limit)"); }
                if (budget != null && (budget.isNaN() || budget.isInfinite())) return AppServer.error("budget out of range");
                if (budget != null && (budget < 0 || budget > 100000)) return AppServer.error("budget out of range");
                JsonObject plan = OptimizerPlan.plan(deck, data, style, bracket, budget, names(req, "keep"),
                        req.has("lands") && req.get("lands").isJsonPrimitive() && req.get("lands").getAsBoolean());   // 0.3.4 (fb-0106): lands only
                if (plan.has("text")) plan.addProperty("text", OptimizerPlan.withUnused(plan.get("text").getAsString(), unused));
                return plan;
            }
            case "/api/curve/optimize/prices": {
                if (!OptimizerOnline.allowed(req)) {   // R13: the "Online deck insights" switch is off: no request at all
                    JsonObject o = AppServer.error("Online deck insights are off (Settings), so no prices were fetched.");
                    o.addProperty("off", true);
                    return o;
                }
                if (req.has("names") && req.get("names").isJsonArray()) {
                    java.util.List<String> names = new java.util.ArrayList<>();
                    for (com.google.gson.JsonElement e : req.getAsJsonArray("names")) if (names.size() < 150 && e.isJsonPrimitive()) names.add(e.getAsString());
                    return OptimizerPrices.fetchMissing(names);
                }
                return OptimizerPrices.fetchMissing(OptimizerPlan.priceNames(deck, data, style));
            }
            case "/api/curve/optimize/insights":   // R13 insights
                return OptimizerOnline.insights(deck, data, OptimizerOnline.allowed(req));
            default:
                return AppServer.error("unknown optimizer route " + path);
        }
    }

    /** The deck to study, and its sections the game doesn't use as text (DeckImport.Result.unused). */
    record Input(Deck deck, String unused) {}

    static Input readDeck(JsonObject req, File myDecks) throws Exception {
        boolean commander = !req.has("format") || !"constructed".equalsIgnoreCase(req.get("format").getAsString());
        Deck deck;
        String unused = "";
        if (req.has("file")) {
            String n = req.get("file").getAsString();
            if (n.contains("/") || n.contains("\\") || n.contains("..")) throw new IllegalArgumentException("bad file name");
            File f = new File(myDecks, n);
            if (!f.isFile()) throw new IllegalArgumentException("no deck file my-decks/" + n);
            DeckImport.Result r = DeckImport.read(f, commander);
            deck = r.deck() != null ? r.deck() : r.parsed();
            if (DeckImport.notADeck(r) != null) throw new IllegalArgumentException(DeckImport.notADeck(r));
            unused = r.unused();
            if (deck != null && n.toLowerCase().endsWith(".dck")) DeckImport.onePicture(deck, DeckImport.readText(f.toPath()));
            if (deck != null) deck.setName(n.replaceFirst("(?i)\\.(txt|dck|dec)$", ""));
        } else if (req.has("precon")) {
            File pf = LiveGame.precon(req.get("precon").getAsString());
            deck = forge.deck.io.DeckSerializer.fromFile(pf);
            if (deck != null) deck.setName(pf.getName().replaceFirst("\\.dck$", ""));
            if (deck != null) unused = DeckImport.unusedText(deck);
            if (deck != null) DeckImport.onePicture(deck, DeckImport.readText(pf.toPath()));
        } else if (req.has("text")) {
            if (!req.has("name")) req.addProperty("name", "Deck");
            DeckImport.Result r = TesterServer.parsePasted(req, commander);
            deck = r.deck() != null ? r.deck() : r.parsed();
            if (DeckImport.notADeck(r) != null) throw new IllegalArgumentException(DeckImport.notADeck(r));
            unused = r.unused();
        } else {
            throw new IllegalArgumentException("send \"text\", \"file\" or \"precon\"");
        }
        if (deck == null) throw new IllegalArgumentException("could not read that deck");
        return new Input(deck, unused);
    }

    /** 0.3.3 (fb-0066): a list of card names ("keep"), empty when absent. */
    private static java.util.List<String> names(JsonObject o, String k) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (o.has(k) && o.get(k).isJsonArray())
            for (com.google.gson.JsonElement e : o.getAsJsonArray(k)) if (out.size() < 150 && e.isJsonPrimitive()) out.add(e.getAsString());
        return out;
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : null;
    }
}
