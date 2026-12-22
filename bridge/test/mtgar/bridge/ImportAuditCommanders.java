// Proliferate import audit (0.2.4). GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import forge.card.CardRules;
import forge.item.PaperCard;
import forge.model.FModel;

/**
 * Import audit, part 3: the 30 most-played commanders (Forge Commander.dat popularity, cross-checked with Scryfall's EDHREC
 * rank) plus partners, a background, a companion and cost-reducer / hybrid-cost commanders, played through the real bridge
 * (two seats: "You" scripted over the protocol, an AI opponent) with REAL mana bases: the lands that Commander.dat says
 * decks with that commander play most, in that order (not unlimited mana), so mana-payment problems surface.
 *
 *   cast    T1 main phase, the commander in the command zone, the top (CMC + 1) mana-producing lands of its real decks on the
 *           battlefield. Checks: "Cast <commander>" offered, marked affordable, and after picking it (Auto-pay) the
 *           commander is on the battlefield. A not-affordable offer is printed with its reason for a manual check.
 *   play    The commander on the battlefield (no summoning sickness), 8 real lands, 4 of its most commander-specific spells
 *           in hand. "You" tries every offered action once (casts, activations, the commander's abilities), answering
 *           every other question with the script defaults; then concedes on turn 3. Checks: no error / stall / bridge
 *           exception, every chosen action either happened or was refused with a reason.
 *
 * Scenarios are written to bridge/scenarios/importaudit-<slug>-{cast,play}.state. Results: OUT/data/commanders-results.tsv.
 * Run: cwd engine/forge/forge-run, java -cp "bridge/build-importaudit;forge jar" mtgar.bridge.ImportAuditCommanders OUT [names...]
 */
public final class ImportAuditCommanders {
    private ImportAuditCommanders() {}

    /** name(s) ("A + B" = a pair), optional companion after " | ". */
    static final List<String> LIST = List.of(
            "Edgar Markov", "Krenko, Mob Boss", "Pantlaza, Sun-Favored | Kaheera, the Orphanguard", "Y'shtola, Night's Blessed",
            "Yuriko, the Tiger's Shadow", "Lathril, Blade of the Elves", "Valgavoth, Harrower of Souls", "Vivi Ornitier",
            "Ms. Bumbleflower", "Frodo, Adventurous Hobbit + Sam, Loyal Attendant", "Sauron, the Dark Lord", "Kaalia of the Vast",
            "Bello, Bard of the Brambles", "Isshin, Two Heavens as One", "The Wise Mothman", "Cloud, Ex-SOLDIER",
            "Hakbal of the Surging Soul", "Chatterfang, Squirrel General", "Hearthhull, the Worldseed", "Miirym, Sentinel Wyrm",
            "Teval, the Balanced Scale", "The Ur-Dragon", "Ygra, Eater of All", "Nekusar, the Mindrazer", "Ulalek, Fused Atrocity",
            "Atraxa, Praetors' Voice", "Thrasios, Triton Hero + Tymna the Weaver", "Wilson, Refined Grizzly + Raised by Giants",
            "Ghalta, Primal Hunger", "Esika, God of the Tree", "K'rrik, Son of Yawgmoth", "Sephiroth, Fabled SOLDIER");

    static JsonObject dat;
    static Set<String> generic = new HashSet<>();
    static Path out;

    public static void main(String[] args) throws Exception {
        out = Path.of(args[0]);
        LiveTests.bridge = CardSweep.root().resolve("bridge");
        if (System.getProperty("proliferate.online") == null) System.setProperty("proliferate.online", "on");
        LiveGame.initForge();
        BoardNames.watchToTheEnd();   // 0.3.3: a card Forge doesn't know makes a board worthless: said at the end
        dat = JsonParser.parseString(Files.readString(out.resolve("data/commander-dat.json"), StandardCharsets.UTF_8)).getAsJsonObject();
        // spells most commanders' decks share (Sol Ring, Arcane Signet, Greaves...): not "the commander's top cards"
        Map<String, Integer> freq = new HashMap<>();
        for (Map.Entry<String, JsonElement> e : dat.entrySet())
            for (JsonElement s : e.getValue().getAsJsonObject().getAsJsonArray("spells")) freq.merge(s.getAsJsonArray().get(0).getAsString(), 1, Integer::sum);
        freq.forEach((k, v) -> { if (v > dat.size() / 8) generic.add(k); });
        List<String> only = args.length > 1 ? List.of(args).subList(1, args.length) : List.of();
        StringBuilder tsv = new StringBuilder("# commander\ttest\tresult\tdetail\n");
        int fails = 0;
        for (String entry : LIST) {
            if (!only.isEmpty() && only.stream().noneMatch(entry::contains)) continue;
            for (String test : List.of("cast", "play")) {
                String[] r;
                try { r = run(entry, test); } catch (Throwable t) { r = new String[] {"FAIL", "exception " + t}; t.printStackTrace(System.out); }
                if (r[0].equals("FAIL")) fails++;
                tsv.append(entry).append('\t').append(test).append('\t').append(r[0]).append('\t').append(r[1].replace('\t', ' ').replace('\n', ' ')).append('\n');
                System.out.println(r[0] + "  " + entry + "  [" + test + "]  " + r[1]);
                Files.writeString(out.resolve("data/commanders-results" + (only.isEmpty() ? "" : "-partial") + ".tsv"), tsv, StandardCharsets.UTF_8);
            }
        }
        System.out.println("COMMANDERS: " + fails + " FAIL");
        System.exit(0);
    }

    static String slug(String s) { return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", ""); }

    static PaperCard card(String n) { return FModel.getMagicDb().getCommonCards().getCard(n); }

    static boolean makesMana(PaperCard pc) {
        String t = String.valueOf(pc.getRules().getOracleText()).toLowerCase(Locale.ROOT);
        if (pc.getRules().getType().isBasicLand()) return true;
        return t.contains("add {") || t.contains("add one mana") || t.contains("add two mana") || t.contains("add an amount") || t.contains("add {c}");
    }

    /** The commander's real lands, most played first (pairs: both lists merged by count). */
    static List<String> lands(List<String> cmds) {
        Map<String, Integer> m = new LinkedHashMap<>();
        for (String c : cmds) {
            JsonObject o = dat.has(c) ? dat.getAsJsonObject(c) : null;
            if (o == null) continue;
            for (JsonElement e : o.getAsJsonArray("lands")) m.merge(e.getAsJsonArray().get(0).getAsString(), e.getAsJsonArray().get(1).getAsInt(), Integer::sum);
        }
        List<Map.Entry<String, Integer>> l = new ArrayList<>(m.entrySet());
        l.sort((a, b) -> b.getValue() - a.getValue());
        List<String> outL = new ArrayList<>();
        for (Map.Entry<String, Integer> e : l) { PaperCard pc = card(e.getKey()); if (pc != null && makesMana(pc)) outL.add(pc.getName()); }
        return outL;
    }

    static List<String> spells(List<String> cmds, int n) {
        List<String> outS = new ArrayList<>();
        for (String c : cmds) {
            JsonObject o = dat.has(c) ? dat.getAsJsonObject(c) : null;
            if (o == null) continue;
            for (JsonElement e : o.getAsJsonArray("spells")) {
                String s = e.getAsJsonArray().get(0).getAsString();
                PaperCard pc = card(s);
                if (pc == null || generic.contains(s) || outS.contains(pc.getName()) || cmds.contains(s)) continue;
                if (pc.getRules().getManaCost().getCMC() > 5) continue;
                outS.add(pc.getName());
                if (outS.size() >= n) return outS;
            }
        }
        return outS;
    }

    static String basicsFor(List<String> cmds, int n) {
        int mask = 0;
        for (String c : cmds) mask |= card(c).getRules().getColorIdentity().getColor();
        List<String> b = new ArrayList<>();
        if ((mask & 1) != 0) b.add("Plains");
        if ((mask & 2) != 0) b.add("Island");
        if ((mask & 4) != 0) b.add("Swamp");
        if ((mask & 8) != 0) b.add("Mountain");
        if ((mask & 16) != 0) b.add("Forest");
        if (b.isEmpty()) b.add("Wastes");
        List<String> o = new ArrayList<>();
        for (int i = 0; i < n; i++) o.add(b.get(i % b.size()));
        return String.join(";", o);
    }

    static String[] run(String entry, String test) throws Exception {
        String companion = entry.contains(" | ") ? entry.substring(entry.indexOf(" | ") + 3).trim() : null;
        String cmdPart = entry.contains(" | ") ? entry.substring(0, entry.indexOf(" | ")) : entry;
        List<String> cmds = new ArrayList<>();
        for (String c : cmdPart.split(" \\+ ")) cmds.add(card(c.trim()).getName());
        String first = cmds.get(0);
        int cmc = card(first).getRules().getManaCost().getCMC();
        List<String> lands = lands(cmds);
        StringBuilder st = new StringBuilder("# Import audit (0.2.4): ").append(entry).append(" [").append(test).append("], real lands from Forge Commander.dat\n");
        st.append("turn=1\nactiveplayer=p0\nactivephase=MAIN1\nremovesummoningsickness=true\np0life=40\n");
        List<String> bf = new ArrayList<>();
        List<String> hand = new ArrayList<>();
        int nLands = test.equals("cast") ? cmc + 1 : 8;
        if (first.equals("Ghalta, Primal Hunger") && test.equals("cast")) { nLands = 5; bf.addAll(List.of("Craterhoof Behemoth", "Colossal Dreadmaw")); }   // 5 + 6 power: Ghalta costs {G}{G}
        for (int i = 0; i < Math.min(nLands, lands.size()); i++) bf.add(lands.get(i));
        StringBuilder command = new StringBuilder();
        if (test.equals("cast")) {
            for (String c : cmds) command.append(command.length() > 0 ? ";" : "").append(c).append("|IsCommander");
        } else {
            for (String c : cmds) bf.add(c + "|IsCommander");
            hand.addAll(spells(cmds, 4));
        }
        st.append("p0hand=").append(String.join(";", hand)).append('\n');
        st.append("p0command=").append(command).append('\n');
        st.append("p0battlefield=").append(String.join(";", bf)).append('\n');
        st.append("p0library=").append(basicsFor(cmds, 15)).append('\n');
        st.append("p1life=40\np1hand=\np1command=Mister Fantastic|IsCommander\np1battlefield=Plains;Island;Swamp\np1library=Plains;Plains;Plains;Plains;Plains;Plains;Plains;Plains;Plains;Plains\n");
        String stateName = "importaudit-" + slug(cmds.get(0)) + "-" + test + ".state";
        Files.writeString(LiveTests.bridge.resolve("scenarios").resolve(stateName), st, StandardCharsets.UTF_8);

        Tryer you = new Tryer(cmds, test.equals("cast"));
        String deckFile = null;
        if (companion != null) {   // a deck file so Forge sees the companion in the sideboard at game start
            Path df = out.resolve("data/tmp/importaudit-" + slug(first) + ".txt");
            Files.createDirectories(df.getParent());
            StringBuilder d = new StringBuilder("Commander\n");
            for (String c : cmds) d.append("1 ").append(c).append('\n');
            d.append("Companion\n1 ").append(companion).append("\nDeck\n");
            String[] basics = basicsFor(cmds, 100 - cmds.size()).split(";");
            for (String b : basics) d.append("1 ").append(b).append('\n');
            Files.writeString(df, d, StandardCharsets.UTF_8);
            deckFile = df.toString();
        }
        JsonObject result = play(stateName, deckFile, you, 150);
        List<JsonObject> errs = new ArrayList<>();
        int auto = 0;
        synchronized (you.received()) {
            for (JsonObject m : you.received()) {
                String type = ScriptPolicy.str(m, "type");
                if (type.equals("error")) errs.add(m);
                if (type.equals("autoDecided")) auto++;
            }
        }
        JsonObject fin = MechanicsQaTests.lastLive(you);
        List<String> onBf = new ArrayList<>();
        if (fin != null && LiveTests.playerIn(fin, "You") != null)
            for (JsonElement e : LiveTests.playerIn(fin, "You").getAsJsonArray("battlefield")) onBf.add(ScriptPolicy.str(e.getAsJsonObject(), "name"));
        String res = result == null ? "null" : result.toString();
        if (res.length() > 300) res = res.substring(0, 300);
        StringBuilder detail = new StringBuilder();
        boolean fail = false;
        if (test.equals("cast")) {
            detail.append("lands=").append(bf).append("; offer=").append(you.firstOffer == null ? "NOT OFFERED" : you.firstOffer);
            boolean resolved = onBf.contains(first);
            detail.append("; resolved=").append(resolved);
            if (you.firstOffer == null || !you.firstOfferAffordable || !resolved) fail = true;
        } else {
            detail.append("hand=").append(hand).append("; tried=").append(you.tried);
        }
        if (companion != null) detail.append("; companionOffered=").append(you.companionSeen);
        if (!errs.isEmpty()) { detail.append("; errors=").append(errs.size()).append(' ').append(abbrev(errs.get(0).toString())); }
        if (auto > 0) detail.append("; autoDecided=").append(auto);
        if (res.contains("xception") || res.contains("timeout") || res.contains("\"error\"")) { fail = true; detail.append("; game=").append(res); }
        if (you.stuck) { fail = true; detail.append("; STUCK (same question > 25 times)"); }
        return new String[] {fail ? "FAIL" : (errs.isEmpty() ? "PASS" : "CHECK"), detail.toString()};
    }

    static String abbrev(String s) { return s.length() > 400 ? s.substring(0, 400) + "..." : s; }

    /** MechanicsQaTests.play without writing bridge/out files: "You" vs Forge's AI (Commander). */
    static JsonObject play(String state, String youDeck, ScriptPolicy you, int maxSeconds) throws Exception {
        if (you instanceof MechanicsQaTests.Recorder r) r.tossYouStart = true;
        List<LiveGame.Seat> seats = new ArrayList<>();
        if (youDeck != null) {
            forge.deck.Deck d = DeckImport.read(new java.io.File(youDeck), true).deck();
            seats.add(new LiveGame.Seat("You", d.getName(), LiveTests.connect(you), d));
        } else seats.add(new LiveGame.Seat("You", LiveTests.MUTANT_MENACE, LiveTests.connect(you)));
        seats.add(new LiveGame.Seat("Opponent", LiveTests.FANTASTIC_FOUR, null));
        List<String> scenario = Files.readAllLines(LiveTests.bridge.resolve("scenarios").resolve(state));
        JsonObject r = LiveGame.play(LiveTests.decksDir(), seats, 42, scenario, forge.game.GameType.Commander, 0, maxSeconds);
        Thread.sleep(300);
        return r;
    }

    /** Tries each offered action once on its own turn 1 (cast test: only the commander), then concedes on turn 3. */
    static final class Tryer extends MechanicsQaTests.Recorder {
        final List<String> cmds;
        final boolean castOnly;
        final List<String> tried = new ArrayList<>();
        final Set<String> done = new HashSet<>();
        String firstOffer;
        boolean firstOfferAffordable, companionSeen, stuck;
        String lastPrompt;
        int same;

        Tryer(List<String> cmds, boolean castOnly) { super(new ArrayList<>()); this.cmds = cmds; this.castOnly = castOnly; }

        @Override
        protected JsonObject decide(JsonObject msg) {
            JsonObject st = msg.has("state") ? msg.getAsJsonObject("state") : null;
            int turn = st == null ? 0 : EngineQaTests.turn(msg);
            String prompt = ScriptPolicy.str(msg, "prompt");
            if (prompt.equals(lastPrompt)) { if (++same > 25) stuck = true; } else { same = 0; lastPrompt = prompt; }
            if (turn >= 3 || stuck || decisionsAnswered > 400) {
                JsonObject r = new JsonObject();
                r.addProperty("concede", true);
                return r;
            }
            if ("priority".equals(ScriptPolicy.str(msg, "kind")) && st != null && "You".equals(ScriptPolicy.str(st, "activePlayer")) && turn == 1) {
                JsonArray opts = msg.getAsJsonArray("options");
                for (int i = 0; i < opts.size(); i++) {
                    JsonObject o = opts.get(i).getAsJsonObject();
                    String label = ScriptPolicy.str(o, "label");
                    if (label.toLowerCase(Locale.ROOT).contains("companion") || (label.contains("Kaheera"))) companionSeen = true;
                    if (castOnly && firstOffer == null && label.startsWith("Cast " + cmds.get(0))) {
                        firstOfferAffordable = CastableTests.affordable(o);
                        firstOffer = label + (firstOfferAffordable ? " [affordable]" : " [NOT affordable: " + ScriptPolicy.str(o, "reason") + "]");
                    }
                }
                for (int i = 0; i < opts.size(); i++) {
                    JsonObject o = opts.get(i).getAsJsonObject();
                    String label = ScriptPolicy.str(o, "label");
                    String key = label.replaceAll("#\\d+", "").replaceAll("\\(\\d+\\)", "");
                    if (i == 0 || o.has("button") || label.startsWith("Pass") || label.startsWith("End") || done.contains(key)) continue;
                    if (castOnly && !label.startsWith("Cast " + cmds.get(0))) continue;
                    if (!castOnly && (label.startsWith("Play ") || label.startsWith("Tap for mana"))) continue;   // keep the land drop / mana out of the way
                    if (!CastableTests.affordable(o) && !castOnly) { done.add(key); tried.add(label + " (offered, not affordable: " + ScriptPolicy.str(o, "reason") + ")"); continue; }
                    done.add(key);
                    tried.add(label);
                    if (tried.size() > 14) break;
                    JsonObject r = new JsonObject();
                    r.addProperty("seq", msg.get("seq").getAsInt());
                    JsonArray c = new JsonArray();
                    c.add(o.get("id").getAsInt());
                    r.add("choose", c);
                    return r;
                }
            }
            // the table honours "pickMin" (HeadlessGui: with Cancel offered min drops to 1, pickMin says how many an OK needs);
            // ScriptPolicy's default answer does not, so answer such a question the way the table lets a player answer it
            if ("select".equals(ScriptPolicy.str(msg, "kind")) && msg.has("pickMin")) {
                int need = msg.get("pickMin").getAsInt();
                JsonArray opts = msg.getAsJsonArray("options");
                JsonArray c = new JsonArray();
                for (int i = 0; i < opts.size() && c.size() < need; i++) if (!opts.get(i).getAsJsonObject().has("button")) c.add(opts.get(i).getAsJsonObject().get("id").getAsInt());
                JsonObject r = new JsonObject();
                r.addProperty("seq", msg.get("seq").getAsInt());
                r.add("choose", c);
                return r;
            }
            return super.decide(msg);
        }
    }
}
