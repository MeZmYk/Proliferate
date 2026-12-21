// Proliferate import audit (0.2.4). GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import forge.card.CardRules;
import forge.item.PaperCard;
import forge.model.FModel;

/**
 * Import audit, part 2 (card support coverage). Not a product test: a measurement tool.
 *
 * Reads the Scryfall oracle index the app itself keeps (Documents\Proliferate\scryfall-cards.json.gz, copied to the report
 * folder as data/scryfall-cards-index.json.gz: one row per Oracle card with its EDHREC rank as published by Scryfall) and
 * asks, for every ranked card, what the import path does with that exact name:
 *   exact   - Forge's card database has the name (DeckImport.find without fuzzy, what a pasted list gets first)
 *   key     - only the punctuation / accent-insensitive key matches (CardLookup; the import resolves it while fewer than 30
 *             names in the list are unknown, see DeckImport.parse "unknown < 30")
 *   missing - no Forge card: the import shows the line as not recognized and the deck cannot start until it is removed
 * For found cards it also records Forge's AI hints (AI:RemoveDeck:All / Random: the AI never casts / never picks them;
 * this matters for the Deck Lab tester, where Forge's AI pilots the player's own deck) and CardRules.isUnsupported().
 *
 * Also writes the Forge Commander.dat data per commander (most-played lands and spells with that commander), used to build
 * realistic mana bases for ImportAuditCommanders.
 *
 * Run: cwd engine/forge/forge-run, java -cp "bridge/build-importaudit;forge jar" mtgar.bridge.ImportAuditCoverage REPORT_DIR
 */
public final class ImportAuditCoverage {
    private ImportAuditCoverage() {}

    /** --names IN OUT: each IN line "tag<TAB>name" -> OUT "tag<TAB>name<TAB>status<TAB>forgeName" (status as in coverage.tsv). */
    static void names(Path in, Path outFile) throws Exception {
        LiveGame.initForge();
        var db = FModel.getMagicDb().getCommonCards();
        Map<String, String> byKey = new HashMap<>();
        for (PaperCard pc : db.getUniqueCards()) {
            CardRules r = pc.getRules();
            byKey.putIfAbsent(CardLookup.key(r.getName()), r.getName());
            byKey.putIfAbsent(CardLookup.key(r.getMainPart().getName()), r.getName());
            if (r.getOtherPart() != null) byKey.putIfAbsent(CardLookup.key(r.getOtherPart().getName()), r.getName());
        }
        StringBuilder sb = new StringBuilder();
        for (String line : Files.readAllLines(in, StandardCharsets.UTF_8)) {
            String[] p = line.split("\t", 2);
            if (p.length < 2) continue;
            String name = p[1].trim();
            PaperCard pc = DeckImport.find(name, null, false);
            String status = pc != null ? "exact" : null;
            if (pc == null) {
                String k = byKey.get(CardLookup.key(name));
                if (k == null && name.contains(" // ")) k = byKey.get(CardLookup.key(name.substring(0, name.indexOf(" // "))));
                if (k != null) { status = "key"; pc = db.getCard(k); } else status = "missing";
            }
            sb.append(p[0]).append('\t').append(name).append('\t').append(status).append('\t').append(pc == null ? "" : pc.getName()).append('\n');
        }
        Files.writeString(outFile, sb, StandardCharsets.UTF_8);
    }

    public static void main(String[] args) throws Exception {
        if (args[0].equals("--names")) { names(Path.of(args[1]), Path.of(args[2])); System.exit(0); }
        Path out = Path.of(args[0]);
        Files.createDirectories(out.resolve("data"));
        LiveGame.initForge();
        var db = FModel.getMagicDb().getCommonCards();

        // Forge keys (same normalisation as CardLookup.key), every face name and the full name
        Map<String, String> byKey = new HashMap<>();
        for (PaperCard pc : db.getUniqueCards()) {
            CardRules r = pc.getRules();
            byKey.putIfAbsent(CardLookup.key(r.getName()), r.getName());
            byKey.putIfAbsent(CardLookup.key(r.getMainPart().getName()), r.getName());
            if (r.getOtherPart() != null) byKey.putIfAbsent(CardLookup.key(r.getOtherPart().getName()), r.getName());
        }
        int forgeUnique = db.getUniqueCards().size();

        JsonObject idx;
        try (var in = new BufferedReader(new InputStreamReader(new GZIPInputStream(Files.newInputStream(out.resolve("data/scryfall-cards-index.json.gz"))), StandardCharsets.UTF_8))) {
            idx = JsonParser.parseReader(in).getAsJsonObject();
        }
        List<Object[]> rows = new ArrayList<>();   // rank, name
        int unranked = 0, alchemyNames = 0;
        StringBuilder unrankedMissing = new StringBuilder();
        for (JsonElement e : idx.getAsJsonArray("cards")) {
            JsonArray r = e.getAsJsonArray();
            String name = r.get(0).getAsString();
            int rank = r.get(2).getAsInt();
            if (name.startsWith("A-")) alchemyNames++;
            if (rank <= 0) {
                unranked++;
                if (DeckImport.find(name, null, false) == null && byKey.get(CardLookup.key(name)) == null
                        && !(name.contains(" // ") && byKey.get(CardLookup.key(name.substring(0, name.indexOf(" // ")))) != null))
                    unrankedMissing.append(name).append('\n');
                continue;
            }
            rows.add(new Object[] {rank, name, r.get(3).getAsInt() == 1});
        }
        rows.sort((a, b) -> Integer.compare((int) a[0], (int) b[0]));

        StringBuilder tsv = new StringBuilder("# rank\tname\tstatus\tforgeName\taiRemoveAll\taiRemoveRandom\tunsupported\tcanBeCommander\tgameChanger\n");
        int[] cut = {100, 500, 1000, 2000, 5000, 10000, 20000, Integer.MAX_VALUE};
        int[][] cnt = new int[cut.length][5];   // total, missing, key-only, aiRemoveAll, aiRemoveRandom
        for (Object[] row : rows) {
            int rank = (int) row[0];
            String name = (String) row[1];
            String status, forgeName = "";
            PaperCard pc = DeckImport.find(name, null, false);
            if (pc != null) status = "exact";
            else {
                String k = byKey.get(CardLookup.key(name));
                if (k == null && name.contains(" // ")) k = byKey.get(CardLookup.key(name.substring(0, name.indexOf(" // "))));
                if (k != null) { status = "key"; pc = db.getCard(k); }
                else status = "missing";
            }
            boolean rem = false, remR = false, uns = false, cmd = false;
            if (pc != null) {
                CardRules r = pc.getRules();
                forgeName = pc.getName();
                rem = r.getAiHints().getRemAIDecks();
                remR = r.getAiHints().getRemRandomDecks();
                uns = r.isUnsupported();
                cmd = r.canBeCommander();
            }
            tsv.append(rank).append('\t').append(name).append('\t').append(status).append('\t').append(forgeName).append('\t')
                    .append(rem ? 1 : 0).append('\t').append(remR ? 1 : 0).append('\t').append(uns ? 1 : 0).append('\t').append(cmd ? 1 : 0)
                    .append('\t').append((boolean) row[2] ? 1 : 0).append('\n');
            for (int i = 0; i < cut.length; i++) {
                if (rank > cut[i]) continue;
                cnt[i][0]++;
                if (status.equals("missing")) cnt[i][1]++;
                if (status.equals("key")) cnt[i][2]++;
                if (rem) cnt[i][3]++;
                if (remR) cnt[i][4]++;
            }
        }
        Files.writeString(out.resolve("data/coverage.tsv"), tsv, StandardCharsets.UTF_8);
        Files.writeString(out.resolve("data/unranked-missing.txt"), unrankedMissing, StandardCharsets.UTF_8);
        StringBuilder sum = new StringBuilder();
        sum.append("Scryfall oracle index: ").append(idx.getAsJsonArray("cards").size()).append(" rows, ").append(rows.size()).append(" ranked, ")
                .append(unranked).append(" unranked, ").append(alchemyNames).append(" A- (Alchemy) names; index built at ")
                .append(new java.util.Date(idx.get("at").getAsLong())).append('\n');
        sum.append("Forge unique cards: ").append(forgeUnique).append('\n');
        sum.append("top N by EDHREC rank\ttotal\tmissing\tkeyOnly\taiRemoveAll\taiRemoveRandom\n");
        for (int i = 0; i < cut.length; i++)
            sum.append(cut[i] == Integer.MAX_VALUE ? "all" : String.valueOf(cut[i])).append('\t').append(cnt[i][0]).append('\t').append(cnt[i][1]).append('\t')
                    .append(cnt[i][2]).append('\t').append(cnt[i][3]).append('\t').append(cnt[i][4]).append('\n');
        Files.writeString(out.resolve("data/coverage-summary.txt"), sum, StandardCharsets.UTF_8);
        System.out.print(sum);

        // Forge Commander.dat: per commander, the most-played lands / spells (the matrix value is a co-occurrence count)
        Map<String, List<Map.Entry<PaperCard, Integer>>> m = forge.deck.io.CardThemedMatrixIO.loadMatrix("Commander");
        JsonObject cmds = new JsonObject();
        if (m != null) {
            for (Map.Entry<String, List<Map.Entry<PaperCard, Integer>>> e : m.entrySet()) {
                JsonObject o = new JsonObject();
                JsonArray lands = new JsonArray(), spells = new JsonArray();
                int max = 0;
                List<Map.Entry<PaperCard, Integer>> list = new ArrayList<>(e.getValue());
                list.removeIf(x -> x.getKey() == null);
                list.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
                for (Map.Entry<PaperCard, Integer> c : list) {
                    max = Math.max(max, c.getValue());
                    JsonArray pair = new JsonArray();
                    pair.add(c.getKey().getName());
                    pair.add(c.getValue());
                    if (c.getKey().getRules().getType().isLand()) { if (lands.size() < 60) lands.add(pair); }
                    else if (spells.size() < 60) spells.add(pair);
                }
                o.addProperty("maxCount", max);
                o.addProperty("entries", list.size());
                o.add("lands", lands);
                o.add("spells", spells);
                cmds.add(e.getKey(), o);
            }
        }
        Files.writeString(out.resolve("data/commander-dat.json"), new com.google.gson.GsonBuilder().disableHtmlEscaping().create().toJson(cmds), StandardCharsets.UTF_8);
        System.out.println("Commander.dat commanders: " + cmds.size());
        System.exit(0);
    }
}
