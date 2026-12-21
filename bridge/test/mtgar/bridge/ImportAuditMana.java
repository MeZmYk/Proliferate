// Proliferate import audit (0.2.4). GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Import audit, part 3b: cost and mana shapes that player-built decks use and the 184 precons rarely do. Each scenario
 * (bridge/scenarios/importaudit-mana-*.state) puts one card in hand on a small, exact board; the check is the bridge's
 * own answer at the first priority (offered, affordable / reason) and, after "You" casts it with Auto-pay, that it resolved.
 *   snow     Arcum's Astrolabe ({S}) with a Snow-Covered Island (+ a plain Island)
 *   phyrex   Dismember ({1}{B/P}{B/P}) with one Wastes: pay 4 life
 *   twobrid  Spectral Procession ({2/W}x3) with three Plains
 *   convoke  Conclave Tribunal ({3}{W}, convoke) with one Plains and three Soldier tokens
 *   delve    Treasure Cruise ({7}{U}) with two Islands and seven cards in the graveyard
 *   painland Lightning Helix ({R}{W}) from Mana Confluence + City of Brass (life)
 *   mdfcland Shatterskull Smashing // Shatterskull, the Hammer Pass and Brightclimb Pathway: the land faces can be played
 * Run: cwd engine/forge/forge-run, java -cp "bridge/build-importaudit;forge jar" mtgar.bridge.ImportAuditMana OUT
 */
public final class ImportAuditMana {
    private ImportAuditMana() {}

    record M(String id, String card, String bf, String hand, String gy, String oppBf, String[] intents, String expect) {}

    static final String OPP = "Grizzly Bears;Plains;Island;Swamp";

    public static void main(String[] args) throws Exception {
        Path out = Path.of(args[0]);
        LiveTests.bridge = CardSweep.root().resolve("bridge");
        if (System.getProperty("proliferate.online") == null) System.setProperty("proliferate.online", "on");
        LiveGame.initForge();
        List<M> ms = List.of(
                new M("snow", "Arcum's Astrolabe", "Snow-Covered Island;Island", "Arcum's Astrolabe", "", "Plains",
                        new String[] {"{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Arcum'}"}, "battlefield"),
                new M("phyrex", "Dismember", "Wastes", "Dismember", "", OPP,
                        new String[] {"{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Dismember'}", "{'kind':'target','pick':'Grizzly Bears'}"}, "graveyard"),
                new M("twobrid", "Spectral Procession", "Plains;Plains;Plains", "Spectral Procession", "", "Plains",
                        new String[] {"{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Spectral'}"}, "graveyard"),
                new M("convoke", "Conclave Tribunal", "Plains;T:w_1_1_soldier;T:w_1_1_soldier;T:w_1_1_soldier", "Conclave Tribunal", "", OPP,
                        new String[] {"{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Conclave'}", "{'kind':'target','pick':'Grizzly Bears'}"}, "battlefield"),
                new M("delve", "Treasure Cruise", "Island;Island", "Treasure Cruise", "Forest;Forest;Forest;Forest;Forest;Forest;Forest", "Plains",
                        new String[] {"{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Treasure'}"}, "graveyard"),
                new M("painland", "Lightning Helix", "Mana Confluence;City of Brass", "Lightning Helix", "", OPP,
                        new String[] {"{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Lightning'}", "{'kind':'target','pick':'Opponent'}"}, "graveyard"),
                new M("mdfcland", "Shatterskull Smashing // Shatterskull, the Hammer Pass", "", "Shatterskull Smashing;Brightclimb Pathway", "", "Plains",
                        new String[] {"{'kind':'priority','if':{'stack':'empty'},'pick':'Play Shatterskull, the Hammer Pass'}"}, "land"));
        StringBuilder tsv = new StringBuilder("# id\tcard\tresult\tdetail\n");
        for (M m : ms) {
            String st = "# Import audit (0.2.4) mana shape: " + m.id() + "\nturn=1\nactiveplayer=p0\nactivephase=MAIN1\nremovesummoningsickness=true\np0life=40\n"
                    + "p0hand=" + m.hand() + "\np0command=Krenko, Mob Boss|IsCommander\np0battlefield=" + m.bf() + "\np0graveyard=" + m.gy()
                    + "\np0library=Island;Island;Island;Island;Island;Island;Island;Island;Island;Island\np1life=40\np1hand=\np1command=Mister Fantastic|IsCommander\np1battlefield=" + m.oppBf()
                    + "\np1library=Plains;Plains;Plains;Plains;Plains;Plains;Plains;Plains;Plains;Plains\n";
            String name = "importaudit-mana-" + m.id() + ".state";
            Files.writeString(LiveTests.bridge.resolve("scenarios").resolve(name), st, StandardCharsets.UTF_8);
            List<String> intents = new ArrayList<>(List.of(m.intents()));
            intents.add("{'concede':true,'if':{'turn':2}}");
            MechanicsQaTests.Recorder you = CastableTests.smart(intents.toArray(new String[0]));
            JsonObject res = ImportAuditCommanders.play(name, null, you, 90);
            JsonObject first = CastableTests.priority(you, 1, "MAIN1");
            StringBuilder offers = new StringBuilder();
            if (first != null) for (JsonElement e : first.getAsJsonArray("options")) {
                JsonObject o = e.getAsJsonObject();
                String l = ScriptPolicy.str(o, "label");
                if (l.startsWith("Cast ") || l.startsWith("Play ")) offers.append(l.replaceAll(" \\(You, #\\d+\\)", "")).append(CastableTests.affordable(o) ? " [ok]" : " [NOT affordable: " + ScriptPolicy.str(o, "reason") + "]").append("; ");
            }
            JsonObject fin = MechanicsQaTests.lastLive(you);
            String front = m.card().split(" // ")[0];
            boolean done;
            if (m.expect().equals("land")) done = fin != null && PlayZoneTests.zoneCount(fin, "You", "battlefield", "Shatterskull, the Hammer Pass") + PlayZoneTests.zoneCount(fin, "You", "battlefield", "Shatterskull Smashing") > 0;
            else done = fin != null && PlayZoneTests.zoneCount(fin, "You", m.expect(), front) > 0;
            int errs = 0;
            synchronized (you.received()) { for (JsonObject x : you.received()) if ("error".equals(ScriptPolicy.str(x, "type"))) errs++; }
            String life = fin == null ? "?" : String.valueOf(LiveTests.life(fin, "You"));
            String detail = "offers: " + offers + "resolved/played=" + done + ", your life " + life + ", errors " + errs + ", intents left " + you.intentsLeft();
            boolean pass = done && errs == 0;
            System.out.println((pass ? "PASS" : "FAIL") + "  " + m.id() + "  " + detail);
            tsv.append(m.id()).append('\t').append(m.card()).append('\t').append(pass ? "PASS" : "FAIL").append('\t').append(detail).append('\n');
        }
        Files.writeString(out.resolve("data/mana-results.tsv"), tsv, StandardCharsets.UTF_8);
        System.exit(0);
    }
}
