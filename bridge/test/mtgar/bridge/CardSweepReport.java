// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * R14 card sweep: the summary of OUT/results.jsonl (summary.md + summary.json: pass rate per invariant, failure classes
 * grouped by signature = invariant + controller method / symptom, ranked by players affected), the decision shapes seen
 * (shapes.json), and one table fixture per shape (sweep-*.json + sweep-index.json, separate from the table's own index).
 */
final class CardSweepReport {
    private CardSweepReport() {}

    static Map<String, JsonObject> loadShapes(Path out) {
        Map<String, JsonObject> m = new LinkedHashMap<>();
        Path p = out.resolve("shapes.json");
        if (!Files.exists(p)) return m;
        try {
            for (JsonElement e : JsonParser.parseString(Files.readString(p, StandardCharsets.UTF_8)).getAsJsonArray()) {
                JsonObject s = e.getAsJsonObject();
                m.put(s.get("shape").getAsString(), s);
            }
        } catch (IOException | RuntimeException e) {
            System.out.println("  could not read " + p + ": " + e);
        }
        return m;
    }

    static void saveShapes(Path out, Map<String, JsonObject> shapes) {
        try {
            JsonArray a = new JsonArray();
            for (JsonObject s : shapes.values()) a.add(s);
            CardSweep.writeJson(out.resolve("shapes.json"), a);
        } catch (IOException e) {
            System.out.println("  could not save shapes: " + e);
        }
    }

    /** Popularity of each card (cardlist.tsv score: Forge sample decks + 3 x precons; the owner's decks first). */
    static Map<String, Long> popularity(Path out) {
        Map<String, Long> m = new HashMap<>();
        try {
            Path p = out.resolve("cardlist.tsv");
            if (!Files.exists(p)) return m;
            for (String l : Files.readAllLines(p, StandardCharsets.UTF_8)) {
                if (l.startsWith("#")) continue;
                String[] f = l.split("\t");
                if (f.length >= 4) m.put(f[1], Math.max(1, Long.parseLong(f[3]) + 3 * Long.parseLong(f[4]) + (f.length > 5 && !f[5].equals("0") ? 500 : 0)));
            }
        } catch (IOException | RuntimeException e) { /* no popularity: count cards */ }
        return m;
    }

    static List<JsonObject> results(Path out) throws IOException {
        List<JsonObject> rs = new ArrayList<>();
        Path p = out.resolve("results.jsonl");
        if (!Files.exists(p)) return rs;
        Map<String, JsonObject> last = new LinkedHashMap<>();   // a re-run of the same card x policy x seed replaces the old line
        for (String line : Files.readAllLines(p, StandardCharsets.UTF_8)) {
            try {
                JsonObject r = JsonParser.parseString(line).getAsJsonObject();
                last.put(r.get("card").getAsString() + "|" + r.get("policy").getAsString() + "|" + r.get("seed").getAsLong(), r);
            } catch (RuntimeException e) { /* torn line */ }
        }
        rs.addAll(last.values());
        return rs;
    }

    static void write(Path out) throws IOException {
        List<JsonObject> rs = results(out);
        Map<String, Long> pop = popularity(out);
        Map<String, List<JsonObject>> byCard = new LinkedHashMap<>();
        for (JsonObject r : rs) byCard.computeIfAbsent(r.get("card").getAsString(), k -> new ArrayList<>()).add(r);
        // ---- invariant 5: "you may" cards whose maximal and minimal runs end the same
        for (Map.Entry<String, List<JsonObject>> e : byCard.entrySet()) {
            JsonObject max = null, min = null;
            for (JsonObject r : e.getValue()) {
                if (r.get("policy").getAsString().equals("maximal")) max = r;
                if (r.get("policy").getAsString().equals("minimal")) min = r;
            }
            if (max == null || min == null || !max.get("cast").getAsBoolean() || !min.get("cast").getAsBoolean()) continue;
            boolean may = max.has("families") && max.getAsJsonObject("families").has("MAY");
            if (!may) continue;
            boolean same = CardSweepPolicy.str(max, "board").equals(CardSweepPolicy.str(min, "board"));
            max.addProperty("inv5", same ? "REVIEW" : "PASS");
            if (same) max.getAsJsonArray("problems").add("5|branch-identical|maximal and minimal runs of a \"you may\" card ended with the same board");
        }
        // ---- counts
        Map<String, int[]> inv = new TreeMap<>();   // invariant -> PASS, FAIL, REVIEW, NA (runs)
        Map<String, Integer> status = new TreeMap<>();
        Set<String> cardsCast = new LinkedHashSet<>(), cardsHardFail = new LinkedHashSet<>(), cardsReview = new LinkedHashSet<>(), cardsNotCast = new LinkedHashSet<>();
        Map<String, Set<String>> cardFailInv = new TreeMap<>();
        for (JsonObject r : rs) {
            String card = r.get("card").getAsString();
            status.merge(r.get("status").getAsString(), 1, Integer::sum);
            if (r.get("cast") != null && r.get("cast").getAsBoolean()) cardsCast.add(card);
            JsonObject iv = r.getAsJsonObject("inv");
            if (iv != null) for (String k : iv.keySet()) {
                int[] c = inv.computeIfAbsent(k, x -> new int[4]);
                String v = iv.get(k).getAsString();
                c[v.equals("PASS") ? 0 : v.equals("FAIL") ? 1 : v.equals("REVIEW") ? 2 : 3]++;
                if (!v.equals("PASS") && !v.equals("NA")) cardFailInv.computeIfAbsent(k, x -> new LinkedHashSet<>()).add(card);
            }
            if (r.has("inv5")) {
                int[] c = inv.computeIfAbsent("5", x -> new int[4]);
                c[r.get("inv5").getAsString().equals("PASS") ? 0 : 2]++;
                if (!r.get("inv5").getAsString().equals("PASS")) cardFailInv.computeIfAbsent("5", x -> new LinkedHashSet<>()).add(card);
            }
            if (r.get("hardFail").getAsBoolean()) cardsHardFail.add(card);
            if ("REVIEW".equals(r.get("status").getAsString())) cardsReview.add(card);
        }
        for (Map.Entry<String, List<JsonObject>> e : byCard.entrySet()) {
            boolean anyCast = false;
            for (JsonObject r : e.getValue()) if (r.get("cast") != null && r.get("cast").getAsBoolean()) anyCast = true;
            if (!anyCast && !cardsHardFail.contains(e.getKey())) cardsNotCast.add(e.getKey());
        }
        // ---- failure classes: invariant + signature
        Map<String, Set<String>> classCards = new LinkedHashMap<>();
        Map<String, String> classExample = new HashMap<>(), classRepro = new HashMap<>();
        Map<String, Integer> classRuns = new HashMap<>();
        for (JsonObject r : rs) {
            Set<String> seen = new java.util.HashSet<>();
            for (JsonElement p : r.getAsJsonArray("problems")) {
                String s = p.getAsString();
                String[] f = s.split("\\|", 3);
                if (f.length < 2) continue;
                String cls = f[0] + "|" + f[1];
                if (!seen.add(cls)) continue;
                classCards.computeIfAbsent(cls, k -> new LinkedHashSet<>()).add(r.get("card").getAsString());
                classRuns.merge(cls, 1, Integer::sum);
                classExample.putIfAbsent(cls, r.get("card").getAsString() + " [" + r.get("policy").getAsString() + "]: " + (f.length > 2 ? f[2] : ""));
                classRepro.putIfAbsent(cls, CardSweepPolicy.str(r, "repro"));
            }
        }
        List<String> classes = new ArrayList<>(classCards.keySet());
        Comparator<String> byImpact = Comparator.comparingLong(c -> -impact(classCards.get(c), pop));
        classes.sort(Comparator.comparing((String c) -> c.startsWith("4|") || c.startsWith("5|") || c.startsWith("0|") ? 1 : 0).thenComparing(byImpact));

        StringBuilder md = new StringBuilder();
        md.append("# Card sweep summary\n\n");
        md.append("Runs: ").append(rs.size()).append(" (").append(byCard.size()).append(" cards). Cards cast by the human at least once: ")
                .append(cardsCast.size()).append(". Not castable in the scenario (inconclusive): ").append(cardsNotCast.size())
                .append(". Cards with a hard failure (invariants 1/2/3/6/7): ").append(cardsHardFail.size())
                .append(". Cards with only review flags (4/5): ").append(cardsReview.stream().filter(c -> !cardsHardFail.contains(c)).count()).append(".\n\n");
        md.append("Run status: ").append(status).append("\n\n");
        md.append("| Invariant | runs PASS | FAIL | REVIEW | n/a | cards flagged |\n|---|---|---|---|---|---|\n");
        for (Map.Entry<String, int[]> e : inv.entrySet()) {
            int[] c = e.getValue();
            md.append("| ").append(e.getKey()).append(" | ").append(c[0]).append(" | ").append(c[1]).append(" | ").append(c[2]).append(" | ").append(c[3])
                    .append(" | ").append(cardFailInv.getOrDefault(e.getKey(), Set.of()).size()).append(" |\n");
        }
        md.append("\n## Failure classes (signature = invariant | method/symptom), by players affected\n\n");
        md.append("| Class | cards | runs | impact | representative cards | example | repro |\n|---|---|---|---|---|---|---|\n");
        for (String c : classes) {
            List<String> cards = new ArrayList<>(classCards.get(c));
            cards.sort(Comparator.comparingLong(x -> -pop.getOrDefault(x.replaceAll("#\\d$", ""), 1L)));
            md.append("| `").append(c).append("` | ").append(cards.size()).append(" | ").append(classRuns.get(c)).append(" | ").append(impact(classCards.get(c), pop))
                    .append(" | ").append(String.join("; ", cards.subList(0, Math.min(6, cards.size())))).append(" | ")
                    .append(esc(cut(classExample.get(c), 220))).append(" | `").append(esc(classRepro.get(c))).append("` |\n");
        }
        md.append("\n## Not cast in the scenario (first 60, by popularity)\n\n");
        List<String> nc = new ArrayList<>(cardsNotCast);
        nc.sort(Comparator.comparingLong(x -> -pop.getOrDefault(x, 1L)));
        md.append(String.join("; ", nc.subList(0, Math.min(60, nc.size())))).append("\n");
        Files.writeString(out.resolve("summary.md"), md, StandardCharsets.UTF_8);

        JsonObject sj = new JsonObject();
        sj.addProperty("runs", rs.size());
        sj.addProperty("cards", byCard.size());
        sj.addProperty("cardsCast", cardsCast.size());
        sj.addProperty("cardsNotCast", cardsNotCast.size());
        sj.addProperty("cardsHardFail", cardsHardFail.size());
        JsonObject ij = new JsonObject();
        for (Map.Entry<String, int[]> e : inv.entrySet()) {
            JsonObject x = new JsonObject();
            x.addProperty("pass", e.getValue()[0]); x.addProperty("fail", e.getValue()[1]); x.addProperty("review", e.getValue()[2]); x.addProperty("na", e.getValue()[3]);
            ij.add(e.getKey(), x);
        }
        sj.add("invariants", ij);
        JsonArray ca = new JsonArray();
        for (String c : classes) {
            JsonObject x = new JsonObject();
            x.addProperty("class", c);
            x.addProperty("cards", classCards.get(c).size());
            x.addProperty("runs", classRuns.get(c));
            x.addProperty("impact", impact(classCards.get(c), pop));
            JsonArray cl = new JsonArray();
            for (String n : classCards.get(c)) cl.add(n);
            x.add("cardList", cl);
            x.addProperty("example", classExample.get(c));
            x.addProperty("repro", classRepro.get(c));
            ca.add(x);
        }
        sj.add("classes", ca);
        JsonArray hf = new JsonArray();
        for (String c : cardsHardFail) hf.add(c);
        sj.add("hardFailCards", hf);
        CardSweep.writeJson(out.resolve("summary.json"), sj);
        System.out.println("  summary: " + out.resolve("summary.md"));
    }

    static long impact(Set<String> cards, Map<String, Long> pop) {
        long s = 0;
        for (String c : cards) s += pop.getOrDefault(c.replaceAll("#\\d$", ""), 1L);
        return s;
    }

    static String cut(String s, int n) { return s == null ? "" : s.length() <= n ? s : s.substring(0, n) + "..."; }

    static String esc(String s) { return s == null ? "" : s.replace("|", "\\|").replace("\n", " "); }

    /** One table fixture per decision shape: sweep-<n>-<kind>.json + sweep-index.json (the table's own index is untouched). */
    static void fixtures(Path out, Path dir) throws IOException {
        Map<String, JsonObject> shapes = loadShapes(out);
        Files.createDirectories(dir);
        JsonArray index = new JsonArray();
        // R15 sweep: keep the names of the fixtures already listed (table reviewers refer to "sweep-11"); new shapes get the
        // next numbers, and listed fixtures whose shape is no longer seen stay as they are
        Map<String, String> named = new java.util.LinkedHashMap<>();
        Map<String, JsonObject> oldEntries = new java.util.LinkedHashMap<>();
        Path idx = dir.resolve("sweep-index.json");
        int n = 1;
        if (Files.exists(idx)) {
            for (JsonElement e : JsonParser.parseString(Files.readString(idx, StandardCharsets.UTF_8)).getAsJsonArray()) {
                JsonObject o = e.getAsJsonObject();
                named.put(o.get("shape").getAsString(), o.get("name").getAsString());
                oldEntries.put(o.get("name").getAsString(), o);
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("sweep-(\\d+)-").matcher(o.get("name").getAsString());
                if (m.find()) n = Math.max(n, Integer.parseInt(m.group(1)) + 1);
            }
        }
        List<JsonObject> list = new ArrayList<>(shapes.values());
        list.sort(Comparator.comparing((JsonObject s) -> s.get("shape").getAsString()));
        Map<String, JsonObject> entries = new java.util.TreeMap<>();
        for (JsonObject s : list) {
            JsonObject ex = s.getAsJsonObject("example");
            String kind = CardSweepPolicy.str(ex, "kind").replaceAll("[^A-Za-z0-9]", "");
            String name = named.containsKey(s.get("shape").getAsString()) ? named.get(s.get("shape").getAsString()) : String.format("sweep-%02d-%s", n++, kind);
            CardSweep.writeJson(dir.resolve(name + ".json"), ex);
            JsonObject i = new JsonObject();
            i.addProperty("name", name);
            i.addProperty("shape", s.get("shape").getAsString());
            i.addProperty("card", CardSweepPolicy.str(s, "card"));
            i.addProperty("seen", s.get("count").getAsInt());
            i.addProperty("prompt", CardSweepPolicy.str(ex, "prompt"));
            entries.put(name, i);
        }
        for (Map.Entry<String, JsonObject> e : oldEntries.entrySet()) entries.putIfAbsent(e.getKey(), e.getValue());   // R15 sweep
        for (JsonObject i : entries.values()) index.add(i);
        CardSweep.writeJson(dir.resolve("sweep-index.json"), index);
        System.out.println("  " + list.size() + " decision-shape fixtures in " + dir);
    }
}
