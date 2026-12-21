// mtg-ar bridge tests (payability audit). GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Payability audit, step 4: shrink disagreement rows to minimal boards (delta debugging: drop the rest of the hand, each
 * battlefield card, the commander tax, the opponent's cost increaser, while the same disagreement for the same option
 * stays), then group the minimal boards by a signature (the kind + the shapes of the sources left + cost features).
 *   java ... mtgar.bridge.PayAudit buckets OUT --rows ROWS.jsonl --per 25 --threads 3
 */
final class PayAuditBuckets {
    private PayAuditBuckets() {}

    static final Map<String, PayAudit.DeckInfo> DECKS = new ConcurrentHashMap<>();

    static PayAudit.DeckInfo deck(String name) {
        return DECKS.computeIfAbsent(name, n -> {
            for (File f : PayAudit.preconFiles()) if (PayAudit.deckName(f).equals(n)) return PayAudit.deckInfo(f);
            return null;
        });
    }

    static PayAudit.BoardSpec spec(JsonObject row) {
        PayAudit.BoardSpec b = new PayAudit.BoardSpec();
        b.deck = row.get("deck").getAsString();
        PayAudit.DeckInfo d = deck(b.deck);
        b.commander = d == null || d.commanders().isEmpty() ? null : d.commanders().get(0);
        b.tax = row.get("tax").getAsInt();
        for (JsonElement e : row.getAsJsonArray("bf")) b.bf.add(e.getAsString());
        if (row.has("oppBf")) { b.oppBf.clear(); for (JsonElement e : row.getAsJsonArray("oppBf")) b.oppBf.add(e.getAsString()); }
        if (d != null) b.hand.addAll(d.spells());
        b.life = row.has("life") ? row.get("life").getAsInt() : 40;
        b.seed = row.get("seed").getAsLong();
        return b;
    }

    /** Does this board still show this disagreement for this card option? */
    static boolean still(PayAudit.BoardSpec b, String card, String option, String kind) {
        try {
            PayAudit.BoardResult r = PayAudit.evaluate(b, kind.startsWith("AUTOPAY_EXEC"), Set.of(card));
            for (JsonObject row : r.rows) if (row.get("kind").getAsString().equals(kind) && row.get("option").getAsString().equals(option)) return true;
            return false;
        } catch (Throwable t) {
            return false;
        }
    }

    static JsonObject minimize(JsonObject row) {
        String card = row.get("card").getAsString(), option = row.get("option").getAsString(), kind = row.get("kind").getAsString();
        PayAudit.BoardSpec b = spec(row);
        JsonObject out = new JsonObject();
        if (!still(b, card, option, kind)) { out.addProperty("reproduced", false); return out; }
        out.addProperty("reproduced", true);
        // the hand: only this card?
        boolean inCommand = "Command".equals(row.get("zone").getAsString());
        PayAudit.BoardSpec t = b.copy();
        t.hand.clear();
        if (!inCommand && "Hand".equals(row.get("zone").getAsString())) t.hand.add(card);
        if (!inCommand && !card.equals(b.commander)) t.commander = null;
        if (still(t, card, option, kind)) b = t;
        else {
            out.addProperty("handDependent", true);
            // find the hand cards that matter (one pass)
            List<String> keep = new ArrayList<>(b.hand);
            for (String h : new ArrayList<>(keep)) {
                if (h.equals(card)) continue;
                PayAudit.BoardSpec u = b.copy();
                u.hand.remove(h);
                if (still(u, card, option, kind)) b = u;
            }
        }
        if (b.tax > 0) { PayAudit.BoardSpec u = b.copy(); u.tax = 0; if (still(u, card, option, kind)) b = u; }
        if (b.life < 40) { PayAudit.BoardSpec u = b.copy(); u.life = 40; if (still(u, card, option, kind)) b = u; }
        if (b.oppBf.size() > 4) { PayAudit.BoardSpec u = b.copy(); u.oppBf = new ArrayList<>(u.oppBf.subList(0, 4)); if (still(u, card, option, kind)) b = u; }
        boolean changed = true;
        while (changed) {
            changed = false;
            for (int i = b.bf.size() - 1; i >= 0; i--) {
                if (b.bf.get(i).startsWith(card + "|") || b.bf.get(i).equals(card)) { if (!"Battlefield".equals(row.get("zone").getAsString())) {} else continue; }
                PayAudit.BoardSpec u = b.copy();
                u.bf.remove(i);
                if (still(u, card, option, kind)) { b = u; changed = true; }
            }
            for (int i = 0; i < b.bf.size(); i++) {
                String e = b.bf.get(i);
                if (!e.contains("|Tapped") && !e.contains("|SummonSick")) continue;
                PayAudit.BoardSpec u = b.copy();
                u.bf.set(i, e.replace("|Tapped", "").replace("|SummonSick", ""));
                if (still(u, card, option, kind)) { b = u; changed = true; }
            }
        }
        out.addProperty("deck", b.deck);
        out.addProperty("card", card);
        out.addProperty("option", option);
        out.addProperty("kind", kind);
        out.addProperty("tax", b.tax);
        out.addProperty("life", b.life);
        out.add("bf", PayAudit.GSON.toJsonTree(b.bf));
        out.add("hand", PayAudit.GSON.toJsonTree(b.hand));
        out.add("oppBf", PayAudit.GSON.toJsonTree(b.oppBf));
        out.addProperty("commander", b.commander);
        out.addProperty("signature", signature(b, row, kind));
        // the final row on the minimal board (cost, witness, reasons)
        try {
            PayAudit.BoardResult r = PayAudit.evaluate(b, kind.startsWith("AUTOPAY_EXEC"), Set.of(card));
            for (JsonObject x : r.rows) if (x.get("kind").getAsString().equals(kind) && x.get("option").getAsString().equals(option)) { out.add("row", x); break; }
        } catch (Throwable e) { /* only detail */ }
        out.addProperty("state", String.join("\n", b.lines()));
        return out;
    }

    /** Kind + coarse features of the sources left (not their names, except non-mana permanents) + cost features. */
    static String signature(PayAudit.BoardSpec b, JsonObject row, String kind) {
        TreeSet<String> parts = new TreeSet<>();
        for (String e : b.bf) {
            String name = e.replaceAll("\\|.*", "");
            if (e.contains("|Tapped")) parts.add("a tapped permanent");
            if (e.contains("|SummonSick")) parts.add("a summoning-sick creature");
            if (name.startsWith("T:")) { parts.add("token:" + name.replace("T:c_a_", "").replace("T:c_1_1_", "").replace("_sac", "")); continue; }
            Card c = PayAudit.sample(name);
            if (c == null) continue;
            if (c.getManaAbilities().isEmpty()) { parts.add("non-mana permanent: " + name); continue; }
            boolean costed = false, free = false;
            for (SpellAbility ma : c.getManaAbilities()) {
                java.util.Set<String> sh = PayAuditInventory.shapes(c, c.getCurrentState(), ma);
                for (String x : sh) {
                    if (x.startsWith("costs-mana")) costed = true;
                    if (x.startsWith("free-tap")) free = true;
                    if (x.startsWith("costs life")) parts.add("pain/life source");
                    if (x.startsWith("restricted")) parts.add("restricted-mana source");
                    if (x.startsWith("sacrifice itself")) parts.add("sacrifice-for-mana source");
                    if (x.startsWith("board-dependent")) parts.add("board-dependent amount");
                    if (x.equals("free-tap: any colour")) parts.add("any-colour source");
                    if (x.equals("free-tap: commander colour identity")) parts.add("commander-identity source");
                    if (x.startsWith("creature with")) parts.add("mana creature");
                    if (x.startsWith("makes 2+") && !x.isEmpty() && !sh.stream().anyMatch(y -> y.startsWith("costs-mana"))) parts.add("free 2+ mana source");
                }
            }
            if (costed && free) parts.add("source with a free AND a mana-costed mana ability (Baxter Building, Shadowmoor filter)");
            else if (costed) parts.add("source whose only mana ability costs mana (filter land, Signet)");
        }
        String cost = row.get("cost").getAsString();
        List<String> feat = new ArrayList<>();
        if (b.tax > 0) feat.add("tax");
        if ("Command".equals(row.get("zone").getAsString())) feat.add("commander");
        if ("Battlefield".equals(row.get("zone").getAsString())) feat.add("activated ability");
        if (row.get("x").getAsInt() > 0) feat.add("X");
        if (cost.contains("/")) feat.add("hybrid/phyrexian");
        if (b.hand.size() > 1) feat.add("hand-dependent");
        if (b.life < 40) feat.add("low-life");
        if (b.oppBf.size() > 4) feat.add("opp:" + b.oppBf.get(4));
        return kind + " | " + String.join(" ; ", parts) + " | " + String.join(",", feat);
    }
    static void run(Path out, Map<String, String> opt) throws Exception {
        Path rowsFile = Paths.get(opt.getOrDefault("--rows", out.resolve("rows.jsonl").toString()));
        int per = Integer.parseInt(opt.getOrDefault("--per", "20"));
        int threads = Math.min(4, Integer.parseInt(opt.getOrDefault("--threads", "3")));
        List<JsonObject> rows = new ArrayList<>();
        for (String l : Files.readAllLines(rowsFile, StandardCharsets.UTF_8)) if (!l.isBlank()) rows.add(JsonParser.parseString(l).getAsJsonObject());
        // sample: per kind, per deck up to `per` rows, priority decks first and more of them
        Map<String, List<JsonObject>> byKindDeck = new LinkedHashMap<>();
        Collections.shuffle(rows, new Random(7));
        for (JsonObject r : rows) {
            if (r.has("exact") && !r.get("exact").getAsBoolean() && !r.get("kind").getAsString().contains("FALSE_NEGATIVE") && !r.get("kind").getAsString().startsWith("CANTCAST")) continue;
            byKindDeck.computeIfAbsent(r.get("kind").getAsString() + "|" + r.get("deck").getAsString(), k -> new ArrayList<>()).add(r);
        }
        List<JsonObject> sample = new ArrayList<>();
        int perDeck = Integer.parseInt(opt.getOrDefault("--perdeck", "2"));
        Map<String, Integer> perKind = new HashMap<>();
        for (Map.Entry<String, List<JsonObject>> e : byKindDeck.entrySet()) {
            String deck = e.getKey().substring(e.getKey().indexOf('|') + 1);
            String kind = e.getKey().substring(0, e.getKey().indexOf('|'));
            int n = PayAudit.PRIORITY.contains(deck) ? perDeck * 3 : perDeck;
            for (int i = 0; i < Math.min(n, e.getValue().size()); i++) {
                if (perKind.getOrDefault(kind, 0) >= per && !PayAudit.PRIORITY.contains(deck)) break;
                perKind.merge(kind, 1, Integer::sum);
                sample.add(e.getValue().get(i));
            }
        }
        java.io.PrintWriter log = new java.io.PrintWriter(Files.newBufferedWriter(out.resolve("buckets-progress.log"), StandardCharsets.UTF_8), true);
        log.println("rows=" + rows.size() + " sample=" + sample.size());
        List<JsonObject> results = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger tn = new AtomicInteger(), done = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(threads, r -> { Thread t = new Thread(r, "Game-PayAuditMin-" + tn.incrementAndGet()); t.setDaemon(true); t.setPriority(Thread.MIN_PRIORITY); return t; });
        for (JsonObject r : sample) pool.execute(() -> {
            JsonObject m = minimize(r);
            m.add("original", r);
            results.add(m);
            int d = done.incrementAndGet();
            if (d % 10 == 0) log.println(java.time.LocalTime.now().withNano(0) + " minimized " + d + "/" + sample.size());
        });
        pool.shutdown();
        pool.awaitTermination(20, TimeUnit.HOURS);
        try (java.io.PrintWriter w = new java.io.PrintWriter(Files.newBufferedWriter(out.resolve("minimized.jsonl"), StandardCharsets.UTF_8))) {
            for (JsonObject m : results) w.println(PayAudit.GSON.toJson(m));
        }
        // buckets
        Map<String, List<JsonObject>> buckets = new TreeMap<>();
        for (JsonObject m : results) if (m.get("reproduced").getAsBoolean()) buckets.computeIfAbsent(m.get("signature").getAsString(), k -> new ArrayList<>()).add(m);
        JsonObject bj = new JsonObject();
        for (Map.Entry<String, List<JsonObject>> e : buckets.entrySet()) {
            JsonObject x = new JsonObject();
            x.addProperty("minimizedRows", e.getValue().size());
            TreeSet<String> decks = new TreeSet<>(), cards = new TreeSet<>();
            for (JsonObject m : e.getValue()) { decks.add(m.get("deck").getAsString()); cards.add(m.get("card").getAsString()); }
            x.add("decks", PayAudit.GSON.toJsonTree(decks));
            x.add("cards", PayAudit.GSON.toJsonTree(cards));
            x.add("example", e.getValue().get(0));
            bj.add(e.getKey(), x);
        }
        Files.writeString(out.resolve("buckets.json"), new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(bj), StandardCharsets.UTF_8);
        log.println("DONE buckets=" + buckets.size() + " minimized=" + results.size());
    }
}
