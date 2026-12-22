// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.File;
import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import forge.card.CardRules;
import forge.deck.Deck;
import forge.deck.DeckSection;
import forge.game.GameType;
import forge.item.PaperCard;
import forge.model.FModel;

/**
 * R14 AREA G: the automated CARD-INTERACTION SWEEP. Every question Forge can ask the human seat goes through the bridge's
 * translation (BridgeController / HeadlessGui / Decider); this plays one small scenario game per card with a scripted human
 * over the real protocol and checks automatically that every question was asked and every answer was used.
 *
 * Per card: a 3-player game (You + two passive bridge seats, Alice and Bob), You hold the card with plenty of mana of every
 * colour, every player has creatures (tokens and non-tokens, with and without counters), artifacts, an enchantment, a
 * planeswalker, basic and nonbasic lands, cards of every type in graveyard and exile, cards in hand and a known library;
 * Alice has a spell on the stack (Divination) so counterspells have something to counter. The human casts the card (in
 * response if it can), lets it resolve, activates its abilities (up to 3), attacks with it (creatures), then concedes.
 * Each card is run with three answer policies: maximal, minimal, random (seeded). See CardSweepPolicy.
 *
 * Invariants checked per run (results.jsonl, one line per card x policy):
 *   1 no exception / stall / timeout / protocol error / loop, the game goes on (the human gets priority again)
 *   2 no silent answers: the bridge never answered for the human (its "autoDecided" messages: HeadlessGui's fall-through
 *     default, manipulateCardList "anywhere", the input OK pressed after 3 s without options)
 *   3 choice fidelity: the targets clicked are exactly the targets Forge recorded on the spell and every sub-ability, and
 *     targeted cards/players were changed by zone-change / destroy / damage / counters / tap / draw / life / pump effects
 *   4 text vs questions (review): Oracle text says "you may", "target", "up to", "choose one", X, "search your library",
 *     "look at the top", "scry", "surveil", "divide", "vote", "pile", "name a card", "choose a creature type / color", but no
 *     decision of that family was asked while the card was cast and resolved
 *   5 branch difference (review, in the report): a "you may" card ends in the same board for maximal and minimal
 *   6 the card left the stack (cast and resolved), no question left open, the log mentions the card
 *
 * Run it (Windows PowerShell; from the Proliferate folder; set your own build folder when other runs are active):
 *   $env:PROLIFERATE_BUILD_DIR="E:\Proliferate\bridge\build-qa-sweep"
 *   java bridge/Launcher.java test cardSweep                    smoke set (Reconstruct History, Chandra, ...), all policies
 *   $env:CARDSWEEP_ARGS='--card "Reconstruct History" --policy maximal --seed 1'; java bridge/Launcher.java test cardSweep
 *   $env:CARDSWEEP_ARGS='--top 3000 --threads 2 --out results/card-sweep'; java bridge/Launcher.java test cardSweep
 *   (or directly, after a build: java -Xmx2g -cp "<build>;<forge jar>" mtgar.bridge.CardSweep [flags], cwd engine/forge/forge-run)
 * Flags: --card NAME (repeatable; ';' separates several) --cards-file FILE --top N --from N --policy maximal|minimal|random|all
 *        --seed N --threads N --players 2|3 --timeout SECONDS --out DIR (default bridge/out/card-sweep) --list-only
 *        --report (summary.md + summary.json from results.jsonl) --fixtures DIR (one table fixture per decision shape)
 * Resumable: (card, policy, seed) already in DIR/results.jsonl are skipped.
 */
public final class CardSweep {
    private CardSweep() {}

    static final List<String> POLICIES = List.of("maximal", "minimal", "random");
    static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    static final Gson PRETTY = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();

    // ------------------------------------------------------------------ options

    static final class Options {
        List<String> cards = new ArrayList<>();
        int top = 0, from = 0, threads = 2, players = 3, timeout = 150;
        long seed = 1;
        List<String> policies = POLICIES;
        Path out;
        boolean listOnly, report;
        boolean triggersOnly;   // R15 sweep: only cards the trigger phase provokes (+ aftermath back halves)
        Path fixtures;
    }

    static Path root() {
        Path p = Path.of("").toAbsolutePath();
        for (Path q = p; q != null; q = q.getParent()) {
            if (Files.isDirectory(q.resolve("bridge")) && Files.isDirectory(q.resolve("engine"))) return q;
        }
        return p;
    }

    static Options parse(List<String> args) {
        Options o = new Options();
        for (int i = 0; i < args.size(); i++) {
            String a = args.get(i);
            String v = i + 1 < args.size() ? args.get(i + 1) : "";
            switch (a) {
                case "--card" -> { for (String c : v.split(";")) if (!c.isBlank()) o.cards.add(c.trim()); i++; }
                case "--cards-file" -> { try { for (String c : Files.readAllLines(Path.of(v))) if (!c.isBlank() && !c.startsWith("#")) o.cards.add(c.split("\t")[c.contains("\t") ? 1 : 0].trim()); } catch (IOException e) { throw new RuntimeException(e); } i++; }
                case "--top" -> { o.top = Integer.parseInt(v); i++; }
                case "--from" -> { o.from = Integer.parseInt(v); i++; }
                case "--threads" -> { o.threads = Integer.parseInt(v); i++; }
                case "--players" -> { o.players = Integer.parseInt(v); i++; }
                case "--timeout" -> { o.timeout = Integer.parseInt(v); i++; }
                case "--seed" -> { o.seed = Long.parseLong(v); i++; }
                case "--policy" -> { o.policies = v.equals("all") ? POLICIES : List.of(v.split(",")); i++; }
                case "--out" -> { o.out = Path.of(v).toAbsolutePath(); i++; }
                case "--list-only" -> o.listOnly = true;
                case "--triggers-only" -> o.triggersOnly = true;
                case "--report" -> o.report = true;
                case "--fixtures" -> { o.fixtures = Path.of(v).toAbsolutePath(); i++; }
                default -> System.out.println("  (ignored flag " + a + ")");
            }
        }
        if (o.out == null) o.out = root().resolve("bridge/out/card-sweep");
        return o;
    }

    /** Split a command line the way a shell would (double or single quotes keep spaces). */
    static List<String> split(String s) {
        List<String> out = new ArrayList<>();
        Matcher m = Pattern.compile("\"([^\"]*)\"|'([^']*)'|(\\S+)").matcher(s);
        while (m.find()) out.add(m.group(1) != null ? m.group(1) : m.group(2) != null ? m.group(2) : m.group(3));
        return out;
    }

    public static void main(String[] args) throws Exception {
        BoardNames.watchToTheEnd();   // 0.3.3: a card Forge doesn't know makes a board worthless: said at the end
        int fails = run(parse(List.of(args)));
        System.exit(fails == 0 ? 0 : 1);
    }

    /** LiveTests "cardSweep": the smoke set, or the flags in CARDSWEEP_ARGS (then it only fails on crashes). */
    static void smoke() throws Exception {
        String env = System.getenv("CARDSWEEP_ARGS");
        if (env != null && !env.isBlank()) {
            Options o = parse(split(env));
            int fails = run(o);
            System.out.println("  card sweep: " + fails + " run(s) with a hard failure (invariants 1/2/3/6); see " + o.out);
            return;
        }
        Options o = new Options();
        o.out = root().resolve("bridge/out/card-sweep-smoke");
        o.cards = new ArrayList<>(SMOKE);
        o.threads = 1;
        Files.createDirectories(o.out);
        Files.deleteIfExists(o.out.resolve("results.jsonl"));   // the smoke set always runs fresh
        int fails = run(o);
        if (fails != 0) throw new AssertionError(fails + " smoke run(s) failed a hard invariant: see " + o.out.resolve("summary.md"));
    }

    /**
     * Cards the owner hit (KNOWN-FAIL regressions: Reconstruct History, Chandra, Torch of Defiance, Jeska's Will, Find // Finality
     * both halves), plus one of each common question family and of each multi-face kind (split + fuse, adventure, MDFC).
     */
    static final List<String> SMOKE = List.of("Reconstruct History", "Chandra, Torch of Defiance", "Jeska's Will", "Find // Finality",
            "Lightning Bolt", "Counterspell", "Cultivate", "Fact or Fiction", "Brainstorm", "Ponder", "Boros Charm", "Forked Bolt",
            "Mulldrifter", "Turn // Burn", "Bonecrusher Giant", "Valki, God of Lies",
            // R15 sweep regressions: G-9/G-11 (refused target click), G-12 (pay 0 life), G-1 residue (static alternative cost)
            "Grasp of Fate", "Rampaging Yao Guai", "Toxic Deluge", "Flare of Fortitude",
            // R15 sweep: P20 (a trigger's stack-target question carries its source), P19 (no mojibake: "Promise Gift - ...")
            "Dualcaster Mage", "Dawn's Truce");

    // ------------------------------------------------------------------ the sweep

    static int run(Options o) throws Exception {
        LiveGame.initForge();
        // G-8: look the scenario's tokens up once, on one thread, before games run in parallel (Forge's TokenDb is not thread-safe)
        for (String t : List.of("w_1_1_soldier", "c_a_treasure_sac", "r_1_1_goblin", "g_1_1_saproling")) {
            try { forge.StaticData.instance().getAllTokens().getToken(t, forge.card.CardEdition.UNKNOWN_CODE); } catch (RuntimeException e) { /* only a warm-up */ }
        }
        Files.createDirectories(o.out);
        if (o.report) { CardSweepReport.write(o.out); if (o.fixtures != null) CardSweepReport.fixtures(o.out, o.fixtures); return 0; }
        List<String[]> list = o.cards.isEmpty() ? rankedCards(o.out) : named(o.cards);
        if (o.listOnly) { System.out.println("  " + list.size() + " cards ranked: " + o.out.resolve("cardlist.tsv")); return 0; }
        int end = o.top > 0 ? Math.min(list.size(), o.top) : list.size();
        List<String[]> todo = new ArrayList<>(list.subList(Math.min(o.from, end), end));
        if (o.triggersOnly) {   // R15 sweep: the trigger phase's cards only
            List<String[]> keep = new ArrayList<>();
            for (String[] c : todo) {
                Matcher m = HALF.matcher(c[1]);
                String n = m.matches() ? m.group(1) : c[1];
                int h = m.matches() ? Integer.parseInt(m.group(2)) - 1 : -1;
                if (!triggerFamilies(n, h).isEmpty() || (h == 1 && isAftermath(n))) keep.add(c);
            }
            todo.retainAll(keep);
        }
        Path results = o.out.resolve("results.jsonl");
        Set<String> doneKeys = new HashSet<>();
        if (Files.exists(results)) for (String line : Files.readAllLines(results, StandardCharsets.UTF_8)) {
            try {
                JsonObject r = JsonParser.parseString(line).getAsJsonObject();
                doneKeys.add(r.get("card").getAsString() + "|" + r.get("policy").getAsString() + "|" + r.get("seed").getAsLong());
            } catch (RuntimeException e) { /* a torn last line after an interruption */ }
        }
        Map<String, JsonObject> shapes = CardSweepReport.loadShapes(o.out);
        AtomicInteger fails = new AtomicInteger(), doneCards = new AtomicInteger();
        long start = System.currentTimeMillis();
        System.out.println("  card sweep: " + todo.size() + " cards x " + o.policies + " seed " + o.seed + ", " + o.threads + " thread(s), out " + o.out
                + " (" + doneKeys.size() + " runs already done)");
        ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, o.threads));
        Object lock = new Object();
        for (String[] card : todo) {
            pool.submit(() -> {
                for (String policy : o.policies) {
                    String key = card[1] + "|" + policy + "|" + o.seed;
                    if (doneKeys.contains(key)) continue;
                    JsonObject r;
                    try {
                        r = runOne(card[1], Integer.parseInt(card[0]), policy, o, shapes, lock);
                        // G-8: Forge's token database fills a cache without a lock; two games creating tokens at the same
                        // moment can throw ConcurrentModificationException. Not about the card: run it once more.
                        if (r.get("problems").toString().contains("ConcurrentModificationException")) {
                            r = runOne(card[1], Integer.parseInt(card[0]), policy, o, shapes, lock);
                            r.addProperty("retriedAfterTokenDbRace", true);
                        }
                    } catch (Throwable t) {
                        r = crashResult(card[1], Integer.parseInt(card[0]), policy, o.seed, t);
                    }
                    if (r.get("hardFail").getAsBoolean()) fails.incrementAndGet();
                    synchronized (lock) {
                        try {
                            Files.writeString(results, GSON.toJson(r) + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                            if (r.has("log")) Files.writeString(o.out.resolve("decisions.jsonl"), GSON.toJson(r.get("logEntry")) + "\n", StandardCharsets.UTF_8,
                                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                        } catch (IOException e) { System.out.println("  could not write results: " + e); }
                    }
                }
                int n = doneCards.incrementAndGet();
                if (n % 10 == 0 || n == todo.size()) {
                    synchronized (lock) { CardSweepReport.saveShapes(o.out, shapes); }
                    long s = (System.currentTimeMillis() - start) / 1000;
                    Runtime rt = Runtime.getRuntime();
                    System.out.println("  " + n + "/" + todo.size() + " cards, " + s + " s, " + fails.get() + " hard-failing run(s) so far, heap "
                            + (rt.totalMemory() - rt.freeMemory()) / 1048576 + " MB");
                }
                return null;
            });
        }
        pool.shutdown();
        pool.awaitTermination(30, TimeUnit.DAYS);
        CardSweepReport.saveShapes(o.out, shapes);
        CardSweepReport.write(o.out);
        if (o.fixtures != null) CardSweepReport.fixtures(o.out, o.fixtures);
        return fails.get();
    }

    static List<String[]> named(List<String> names) {
        List<String[]> out = new ArrayList<>();
        int i = 1;
        for (String n : names) {
            Matcher hm = HALF.matcher(n);
            if (hm.matches()) { out.add(new String[] { String.valueOf(i++), canonical(hm.group(1)) + "#" + hm.group(2) }); continue; }
            for (String c : cases(canonical(n))) out.add(new String[] { String.valueOf(i++), c });
        }
        return out;
    }

    /** "Find // Finality#2" = cast the card's 2nd cast option (its 2nd half / face). */
    static final Pattern HALF = Pattern.compile("(.+)#(\\d)");

    /**
     * Sweep cases of one card: split / aftermath / adventure / omen / MDFC / prepare cards are cast EACH way separately
     * (Name#1, Name#2; fuse cards also Name#3 = fused), the rest once by name.
     */
    static List<String> cases(String name) {
        PaperCard pc = FModel.getMagicDb().getCommonCards().getCard(name);
        if (pc == null) return List.of(name);
        forge.card.CardSplitType t = pc.getRules().getSplitType();
        if (t == null || !Set.of("Split", "Adventure", "Omen", "Vengeance", "Modal", "Prepare").contains(t.name())) return List.of(name);
        List<String> out = new ArrayList<>(List.of(name + "#1", name + "#2"));
        String text = String.valueOf(pc.getRules().getOracleText());
        if (t.name().equals("Split") && text.contains("Fuse")) out.add(name + "#3");
        return out;
    }

    /** R15 sweep: the card's Oracle text (lower case) contains this phrase. */
    static boolean oracleHas(String name, String phrase) {
        PaperCard pc = FModel.getMagicDb().getCommonCards().getCard(name);
        return pc != null && String.valueOf(pc.getRules().getOracleText()).toLowerCase(Locale.ROOT).contains(phrase);
    }

    static String canonical(String n) {
        PaperCard pc = FModel.getMagicDb().getCommonCards().getCard(n);
        return pc == null ? n : pc.getName();
    }

    static JsonObject crashResult(String card, int rank, String policy, long seed, Throwable t) {
        JsonObject r = base(card, rank, policy, seed);
        r.addProperty("status", "FAIL");
        r.addProperty("hardFail", true);
        JsonObject inv = new JsonObject();
        inv.addProperty("1", "FAIL");
        r.add("inv", inv);
        JsonArray p = new JsonArray();
        java.io.StringWriter sw = new java.io.StringWriter();
        t.printStackTrace(new java.io.PrintWriter(sw));
        String trace = sw.toString();
        p.add("1|exception:" + t.getClass().getSimpleName() + "|" + cutTrace(trace));
        r.add("problems", p);
        return r;
    }

    static String cutTrace(String trace) {
        String[] lines = trace.split("\\R");
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < Math.min(lines.length, 8); i++) b.append(lines[i].trim()).append(" / ");
        return b.toString();
    }

    static JsonObject base(String card, int rank, String policy, long seed) {
        JsonObject r = new JsonObject();
        r.addProperty("card", card);
        r.addProperty("rank", rank);
        r.addProperty("policy", policy);
        r.addProperty("seed", seed);
        r.addProperty("repro", "CARDSWEEP_ARGS='--card \"" + card + "\" --policy " + policy + " --seed " + seed + "' java bridge/Launcher.java test cardSweep");
        return r;
    }

    // ------------------------------------------------------------------ one scenario

    static JsonObject runOne(String card, int rank, String policy, Options o, Map<String, JsonObject> shapes, Object lock) throws Exception {
        long t0 = System.currentTimeMillis();
        AtomicBoolean done = new AtomicBoolean(false);
        String caseName = card;
        int half = -1;
        Matcher hm = HALF.matcher(card);
        if (hm.matches()) { card = hm.group(1); half = Integer.parseInt(hm.group(2)) - 1; }
        CardSweepPolicy you = new CardSweepPolicy(policy, card, o.seed, done);
        you.half = half;
        you.aftermathYard = half == 1 && isAftermath(card);   // R15 sweep: the back half is cast from the graveyard
        QueueChannel[] pair = QueueChannel.pair();
        you.serverChannel = pair[0];
        runClient(pair[1], you);
        List<String> names = o.players >= 3 ? List.of("You", "Alice", "Bob") : List.of("You", "Alice");
        List<LiveGame.Seat> seats = new ArrayList<>();
        seats.add(new LiveGame.Seat("You", "mono-green.dck", pair[0]));
        List<Passive> passives = new ArrayList<>();
        for (int i = 1; i < names.size(); i++) {
            Passive p = new Passive(done);
            passives.add(p);
            QueueChannel[] pp = QueueChannel.pair();
            runClient(pp[1], p);
            seats.add(new LiveGame.Seat(names.get(i), "mono-green.dck", pp[0]));
        }
        List<String> scenario = scenario(card, o.players, you.aftermathYard);
        JsonObject result = null;
        Throwable crash = null;
        try {
            result = LiveGame.play(root().resolve("engine/decks").toString(), seats, o.seed, scenario, GameType.Constructed, 14, o.timeout);
        } catch (Throwable t) {
            crash = t;
        }
        Thread.sleep(150);   // let the client threads read the last messages
        you.serverChannel = null;
        JsonObject r = evaluate(card, rank, policy, o.seed, you, passives, result, crash);
        r.addProperty("card", caseName);
        r.addProperty("repro", CardSweepPolicy.str(base(caseName, rank, policy, o.seed), "repro"));
        if (you.castOptions != null) r.add("castOptions", you.castOptions);
        r.addProperty("ms", System.currentTimeMillis() - t0);
        synchronized (lock) {
            for (Map.Entry<String, JsonObject> e : you.shapes.entrySet()) {
                JsonObject s = shapes.get(e.getKey());
                if (s == null) {
                    s = new JsonObject();
                    s.addProperty("shape", e.getKey());
                    s.addProperty("card", card);
                    s.addProperty("count", 0);
                    JsonObject ex = e.getValue().deepCopy();
                    ex.remove("log");
                    s.add("example", ex);
                    shapes.put(e.getKey(), s);
                }
                s.addProperty("count", s.get("count").getAsInt() + 1);
            }
        }
        return r;
    }

    /** Background "client" thread: read a message, let the policy answer, repeat until game over (as LiveTests.runClient). */
    static void runClient(Channel client, ScriptPolicy policy) {
        Thread t = new Thread(() -> {
            JsonObject msg;
            while ((msg = client.receive()) != null) {
                JsonObject reply = policy.onMessage(msg);
                if (reply != null) client.send(reply);
                if ("gameOver".equals(ScriptPolicy.str(msg, "type"))) break;
            }
        }, "sweep-client");
        t.setDaemon(true);
        t.start();
    }

    /** The other seats: pass everything, answer Forge's defaults, concede once the human is done. */
    static final class Passive extends ScriptPolicy {
        final AtomicBoolean done;
        final List<String> autoDecided = new ArrayList<>();
        final Map<String, Integer> asked = new HashMap<>();   // R15 sweep
        int attackTry = 0;
        Passive(AtomicBoolean done) { super(new ArrayList<>()); this.done = done; }

        @Override
        public synchronized JsonObject onMessage(JsonObject msg) {
            String type = str(msg, "type");
            if ("autoDecided".equals(type)) autoDecided.add(str(msg, "decision") + ": " + str(msg, "detail"));
            if (!"decision".equals(type)) return null;
            decisionsAnswered++;
            String pk = str(msg, "kind") + "|" + str(msg, "prompt").replace("\n", " ");   // R15 sweep: what a passive seat was asked most
            if (asked.size() < 200 || asked.containsKey(pk)) asked.merge(pk.length() > 140 ? pk.substring(0, 140) : pk, 1, Integer::sum);
            if (done.get() || decisionsAnswered > 1500) {
                JsonObject r = new JsonObject();
                r.addProperty("concede", true);
                return r;
            }
            if ("attack".equals(str(msg, "kind"))) {   // goaded creatures must attack (another defender each time it is refused)
                attackTry = str(msg, "prompt").contains("invalid") ? attackTry + 1 : 0;
                return choose(msg, mustAttack(msg, List.of(), attackTry));
            }
            // R15 sweep: a passive seat stops saying yes to the same question (Chain of Smog "copy the spell?" between two
            // passive seats looped ~500 times until Forge's nested resolution overflowed the stack)
            if ("confirm".equals(str(msg, "kind")) && asked.getOrDefault(pk.length() > 140 ? pk.substring(0, 140) : pk, 0) > 3
                    && msg.getAsJsonArray("options").size() > 1) return choose(msg, List.of(msg.getAsJsonArray("options").size() - 1));
            return decide(msg);
        }
    }

    /** One "mustAttack" option per creature that must attack (G-10), leaving out creatures already in 'taken'. */
    static List<Integer> mustAttack(JsonObject d, List<Integer> taken) { return mustAttack(d, taken, 0); }

    /** Same; attempt n picks each creature's (n mod k)-th defender, so a refused attack tries another defender. */
    static List<Integer> mustAttack(JsonObject d, List<Integer> taken, int attempt) {
        Set<Integer> cards = new HashSet<>();
        JsonArray opts = d.getAsJsonArray("options");
        for (int id : taken) cards.add(opts.get(id).getAsJsonObject().getAsJsonObject("card").get("id").getAsInt());
        Map<Integer, List<Integer>> per = new LinkedHashMap<>();
        for (JsonElement e : opts) {
            JsonObject o = e.getAsJsonObject();
            if (!o.has("mustAttack") || !o.has("card")) continue;
            int cid = o.getAsJsonObject("card").get("id").getAsInt();
            if (!cards.contains(cid)) per.computeIfAbsent(cid, k -> new ArrayList<>()).add(o.get("id").getAsInt());
        }
        List<Integer> out = new ArrayList<>();
        for (List<Integer> l : per.values()) out.add(l.get(attempt % l.size()));
        return out;
    }

    // ------------------------------------------------------------------ the scenario

    /** Hand cards next to the card under test (to discard, to look at); none of them shares the test card's name. */
    static final List<String> FODDER = List.of("Lightning Bolt", "Forest", "Grizzly Bears", "Divination");

    static String sub(String name, String card, String alt) {
        return CardSweepPolicy.firstFace(name).equalsIgnoreCase(CardSweepPolicy.firstFace(card)) ? alt : name;
    }

    static String zone(String card, String alt, String... names) {
        List<String> out = new ArrayList<>();
        for (String n : names) {
            String[] parts = n.split("\\|", 2);
            String s = sub(parts[0], card, alt);
            out.add(parts.length > 1 && s.equals(parts[0]) ? s + "|" + parts[1] : s);
        }
        return String.join(";", out);
    }

    static List<String> scenario(String card, int players) { return scenario(card, players, false); }

    /** R15 sweep: an aftermath card (Dusk // Dawn) whose back half is tested starts in your graveyard, not in your hand. */
    static boolean isAftermath(String name) {
        PaperCard pc = FModel.getMagicDb().getCommonCards().getCard(name);
        return pc != null && String.valueOf(pc.getRules().getOracleText()).contains("Aftermath");
    }

    static List<String> scenario(String card, int players, boolean inGraveyard) {
        List<String> s = new ArrayList<>();
        s.add("turn=1");
        s.add("activeplayer=p0");
        s.add("activephase=MAIN1");
        s.add("removesummoningsickness=true");
        String c = card.replace(";", ",");
        // p0 = You: the card, fodder, five of each basic land plus nonbasics and mana rocks, a board, every type in the yard
        s.add("p0life=100");
        s.add("p0hand=" + (inGraveyard ? "" : c + ";") + zone(card, "Opt", FODDER.toArray(new String[0])));
        s.add("p0battlefield=" + zone(card, "Gray Ogre",
                "Plains", "Plains", "Plains", "Plains", "Plains", "Island", "Island", "Island", "Island", "Island",
                "Swamp", "Swamp", "Swamp", "Swamp", "Swamp", "Mountain", "Mountain", "Mountain", "Mountain", "Mountain",
                "Forest", "Forest", "Forest", "Forest", "Forest", "Wastes", "Breeding Pool", "Watery Grave", "Command Tower",
                "Sol Ring", "Arcane Signet", "Bonesplitter", "Glorious Anthem", "Grizzly Bears", "Serra Angel|Counters:P1P1=1",
                "Llanowar Elves", "Prodigal Sorcerer", "T:w_1_1_soldier", "T:c_a_treasure_sac", "Chandra Nalaar|Counters:LOYALTY=6"));
        s.add("p0graveyard=" + (inGraveyard ? c + ";" : "") + zone(card, "Opt", "Mind Stone", "Pacifism", "Lightning Bolt", "Divination", "Grizzly Bears",
                "Chandra Nalaar", "Forest", "Ornithopter", "Shock", "Lava Spike", "Hill Giant", "Rampant Growth"));
        s.add("p0exile=" + zone(card, "Opt", "Shock", "Hill Giant", "Rampant Growth", "Pacifism"));
        s.add("p0library=" + zone(card, "Opt", "Forest", "Grizzly Bears", "Lightning Bolt", "Divination", "Sol Ring", "Pacifism",
                "Island", "Serra Angel", "Swamp", "Counterspell", "Chandra Nalaar", "Plains", "Llanowar Elves", "Mountain",
                "Rampant Growth", "Mind Stone", "Hill Giant", "Shock", "Forest", "Island", "Swamp", "Mountain", "Plains", "Forest",
                "Craw Wurm", "Giant Growth", "Wastes", "Ornithopter", "Forest", "Island", "Swamp", "Mountain", "Plains",
                "Forest", "Island", "Swamp", "Mountain", "Plains", "Forest", "Island"));
        s.add("p0command=" + zone(card, "Kenrith, the Returned King", "Kenrith, the Returned King|IsCommander"));
        // p1 = Alice: Divination on the stack (something to counter), a board, cards in hand
        s.add("p1life=100");
        s.add("p1hand=" + zone(card, "Opt", "Shock", "Island", "Hill Giant", "Opt"));
        s.add("p1battlefield=" + zone(card, "Gray Ogre", "Mountain", "Mountain", "Island", "Forest", "Plains", "Swamp", "Steam Vents",
                "Mind Stone", "Bonesplitter", "Fervor", "Hill Giant", "Llanowar Elves|Counters:P1P1=2", "Serra Angel",
                "T:r_1_1_goblin", "Ajani Goldmane|Counters:LOYALTY=4", "Craw Wurm|Tapped"));
        s.add("p1graveyard=" + zone(card, "Opt", "Sol Ring", "Pacifism", "Shock", "Divination", "Hill Giant", "Ajani Goldmane", "Island", "Ornithopter"));
        s.add("p1exile=" + zone(card, "Opt", "Lightning Bolt", "Grizzly Bears", "Giant Growth"));
        s.add("p1library=" + zone(card, "Opt", "Island", "Hill Giant", "Shock", "Opt", "Mountain", "Forest", "Divination", "Plains", "Swamp",
                "Island", "Mountain", "Forest", "Plains", "Swamp", "Island", "Mountain", "Forest", "Plains", "Swamp", "Island"));
        s.add("p1putonstack=" + sub("Divination", card, "Inspiration"));
        if (players >= 3) {
            s.add("p2life=100");
            s.add("p2hand=" + zone(card, "Opt", "Lightning Bolt", "Forest", "Grizzly Bears", "Counterspell"));
            s.add("p2battlefield=" + zone(card, "Gray Ogre", "Forest", "Forest", "Island", "Swamp", "Plains", "Mountain", "Overgrown Tomb",
                    "Sol Ring", "Ornithopter", "Bad Moon", "Grizzly Bears", "Craw Wurm", "T:g_1_1_saproling",
                    "Jace Beleren|Counters:LOYALTY=3", "Prodigal Sorcerer|Counters:P1P1=1"));
            s.add("p2graveyard=" + zone(card, "Opt", "Mind Stone", "Pacifism", "Counterspell", "Rampant Growth", "Craw Wurm", "Jace Beleren", "Forest"));
            s.add("p2exile=" + zone(card, "Opt", "Shock", "Llanowar Elves", "Divination"));
            s.add("p2library=" + zone(card, "Opt", "Forest", "Grizzly Bears", "Counterspell", "Swamp", "Island", "Plains", "Mountain", "Forest",
                    "Swamp", "Island", "Plains", "Mountain", "Forest", "Swamp", "Island", "Plains", "Mountain", "Forest", "Swamp", "Island"));
        }
        return s;
    }

    // ------------------------------------------------------------------ evaluation

    static JsonObject evaluate(String card, int rank, String policy, long seed, CardSweepPolicy you, List<Passive> passives,
                               JsonObject result, Throwable crash) {
        JsonObject r = base(card, rank, policy, seed);
        List<String> problems = new ArrayList<>(you.problems);
        boolean notCast = !you.castChosen;
        r.addProperty("cast", you.castSeen);
        r.addProperty("castLabel", you.castLabel);
        r.addProperty("decisions", you.decisions);
        r.addProperty("targetPicks", you.targetPicks);
        // ---- 1: crash / stall / protocol
        if (crash != null) {
            java.io.StringWriter sw = new java.io.StringWriter();
            crash.printStackTrace(new java.io.PrintWriter(sw));
            problems.add("1|exception:" + crash.getClass().getSimpleName() + "|" + cutTrace(sw.toString()));
        }
        if (result != null && result.has("timedOut")) problems.add("1|timeout|the scenario game did not finish in time (stalled?) after " + you.decisions + " decisions");
        for (String e : you.errors) {
            if (e.contains("did not accept")) continue;   // our minimal policy chose too few; it then chooses more
            problems.add("1|protocol-error:" + normal(e) + "|" + e);
        }
        boolean youWon = result != null && result.has("winner") && !result.get("winner").isJsonNull() && "You".equals(result.get("winner").getAsString());
        if (youWon) r.addProperty("note", "the human won the game (e.g. an alternate win condition)");
        if (you.castSeen && !you.concededByUs && crash == null && !youWon) {
            problems.add("1|no-priority-after|the human was never asked again after the card (game ended without the human conceding)");
        }
        // ---- 2: silent answers (the bridge answered for the human)
        for (String a : you.autoDecided) problems.add("2|autoDecided:" + a.split(":", 2)[0] + "|" + a);
        // ---- 4: text vs questions (review)
        JsonObject fam = new JsonObject();
        if (you.castSeen) for (Map.Entry<String, Boolean> e : families(card, you).entrySet()) {
            fam.addProperty(e.getKey(), e.getValue() ? "asked" : "missing");
            if (!e.getValue()) problems.add("4|missing:" + e.getKey() + "|Oracle text has " + e.getKey() + " but no such question was asked (asked: " + you.castWindowKinds + ")");
        }
        r.add("families", fam);
        // ---- 8 (R15 sweep, review): the trigger phase (death, another creature entering / dying, casting, upkeep, end step)
        if (you.castSeen && you.trigFamilies != null && !you.trigFamilies.isEmpty()) {
            JsonObject tf = new JsonObject();
            for (Map.Entry<String, String> e : you.trigFamilies.entrySet()) {
                String f = e.getKey();
                boolean prov = you.provoked.contains(f);
                int seen = you.trigSeen.getOrDefault(f, 0);
                List<String> asked = you.trigAsked.getOrDefault(f, List.of());
                tf.addProperty(f, !prov ? "not provoked" : seen > 0 ? "fired x" + seen + (asked.isEmpty() ? "" : " asked " + asked) : "not seen");
                boolean conditional = e.getValue().matches("(?s)[^,]*, (if|unless) .*") || e.getValue().contains("for the first time") || e.getValue().contains("only once")
                        || e.getValue().contains("this turn");   // a Saga chapter / spell-granted trigger that is not on yet
                if (prov && seen == 0 && conditional) tf.addProperty(f, "not seen (conditional: " + e.getValue() + ")");
                if (prov && seen == 0 && !conditional) problems.add("8|trigger-not-seen:" + f + "|provoked, but no trigger of the card went on the stack: " + e.getValue());
                if (prov && seen > 0 && e.getValue().contains("you may") && asked.stream().noneMatch(a -> a.endsWith("*")))
                    problems.add("8|trigger-may-not-asked:" + f + "|\"you may\" trigger fired, but no optional question came from the card (asked: " + asked + "): " + e.getValue());
            }
            r.add("triggers", tf);
        }
        // ---- 6: the card left the stack, nothing left open, the log mentions it
        if (you.castSeen) {
            String z = you.testZone(you.endState());
            if (z.equals("stack")) problems.add("6|still-on-stack|the card is still on the stack at the end");
            boolean mentioned = false;
            List<String> faces = new ArrayList<>(List.of(card.split(" // ")));
            PaperCard fpc = FModel.getMagicDb().getCommonCards().getCard(card);
            if (fpc != null && fpc.getRules().getOtherPart() != null) faces.add(fpc.getRules().getOtherPart().getName());   // Stomp, Tibalt...
            for (String face : faces) {
                String f = face.toLowerCase(Locale.ROOT);
                for (String l : you.logLines) if (l.toLowerCase(Locale.ROOT).contains(f)) { mentioned = true; break; }
            }
            if (!mentioned) problems.add("6|not-in-log|the game log never mentions " + card);
            if (!you.resolvedSeen && !z.equals("stack")) r.addProperty("note", "cast but no resolve event (countered or replaced?)");
        } else if (you.castChosen && !you.castSeen) {
            problems.add("0|cast-not-completed|the cast was chosen but never reached the stack (cancelled / could not pay) zone=" + you.testZone(you.endState()));
        }
        // ---- results
        JsonObject inv = new JsonObject();
        for (String i : List.of("1", "2", "3", "4", "6", "7")) inv.addProperty(i, notCast && !i.equals("1") && !i.equals("2") ? "NA" : "PASS");
        if (you.castSeen && you.trigFamilies != null && !you.trigFamilies.isEmpty()) inv.addProperty("8", "PASS");   // R15 sweep
        for (String p : problems) {
            String i = p.substring(0, p.indexOf('|'));
            if (inv.has(i)) inv.addProperty(i, i.equals("4") || i.equals("8") ? "REVIEW" : "FAIL");
        }
        r.add("inv", inv);
        boolean hard = false;
        for (String i : List.of("1", "2", "3", "6", "7")) if ("FAIL".equals(inv.get(i).getAsString())) hard = true;
        boolean review = "REVIEW".equals(inv.get("4").getAsString()) || (inv.has("8") && "REVIEW".equals(inv.get("8").getAsString()));
        r.addProperty("status", notCast ? (hard ? "FAIL" : "NOT_CAST") : hard ? "FAIL" : review ? "REVIEW" : "PASS");
        r.addProperty("hardFail", hard);
        JsonArray pa = new JsonArray();
        for (String p : problems) pa.add(p.length() > 600 ? p.substring(0, 600) + "..." : p);
        r.add("problems", pa);
        JsonArray fid = new JsonArray();
        synchronized (you.fidelity) { for (JsonObject f : you.fidelity) fid.add(f); }
        r.add("fidelity", fid);
        r.addProperty("activated", you.activated.size());
        if (you.refusedWithReason > 0) r.addProperty("refusedWithReason", you.refusedWithReason);   // R15 sweep (G-9)
        r.addProperty("board", board(you.endState()));
        if (!you.notices.isEmpty()) r.addProperty("notices", String.join(" / ", you.notices.subList(0, Math.min(3, you.notices.size()))));
        int oppAuto = 0;
        for (Passive p : passives) oppAuto += p.autoDecided.size();
        if (oppAuto > 0) r.addProperty("opponentAutoDecided", oppAuto);
        for (Passive p : passives) for (Map.Entry<String, Integer> e : p.asked.entrySet())   // R15 sweep: a passive seat asked the same thing many times
            if (e.getValue() >= 25 && !e.getKey().startsWith("priority|")) r.addProperty("passiveRepeated", e.getValue() + "x " + e.getKey());
        if (!problems.isEmpty()) {   // the decision log, for the runs someone needs to read
            JsonObject le = new JsonObject();
            le.addProperty("card", card);
            le.addProperty("policy", policy);
            le.addProperty("seed", seed);
            JsonArray l = new JsonArray();
            for (JsonObject e : you.log) l.add(e);
            le.add("decisions", l);
            r.add("logEntry", le);
            r.addProperty("log", true);
        }
        return r;
    }

    /** A message with its numbers and quoted names taken out, so the same problem groups together. */
    static String normal(String s) {
        String t = s.replaceAll("\\d+", "N").replaceAll("\"[^\"]*\"", "Q");
        return t.length() > 60 ? t.substring(0, 60) : t;
    }

    /** End-of-game board as text (each player's life and zones by name, counters on permanents): invariant 5 compares these. */
    static String board(JsonObject state) {
        if (state == null) return "";
        StringBuilder b = new StringBuilder();
        for (JsonElement p : state.getAsJsonArray("players")) {
            JsonObject pl = p.getAsJsonObject();
            b.append(CardSweepPolicy.str(pl, "name")).append(':').append(pl.has("life") ? pl.get("life").getAsInt() : 0);
            for (String z : List.of("hand", "battlefield", "graveyard", "exile")) {
                if (!pl.has(z) || !pl.get(z).isJsonArray()) { if (z.equals("hand") && pl.has("handSize")) b.append("|hand#").append(pl.get("handSize").getAsInt()); continue; }
                List<String> names = new ArrayList<>();
                for (JsonElement c : pl.getAsJsonArray(z)) {
                    JsonObject cj = c.getAsJsonObject();
                    String n = CardSweepPolicy.str(cj, "name");
                    if (cj.has("counters")) n += cj.get("counters").toString();
                    if (cj.has("tapped") && cj.get("tapped").getAsBoolean()) n += "(T)";
                    names.add(n);
                }
                java.util.Collections.sort(names);
                b.append('|').append(z).append('=').append(String.join(",", names));
            }
            b.append(" || ");
        }
        return b.toString();
    }

    // ------------------------------------------------------------------ R15 sweep: trigger families for the trigger phase

    static final Map<String, Pattern> TRIGGERS = new LinkedHashMap<>();
    static {
        String who = "(?:~ or another|another|a|one or more(?: other)?) (?:nontoken )?(?:creature|creatures)(?: you control)?";
        TRIGGERS.put("UPKEEP", Pattern.compile("at the beginning of (?:your|each|each player's) upkeep[^.]*\\."));
        TRIGGERS.put("END_STEP", Pattern.compile("at the beginning of (?:your|each|each player's) end step[^.]*\\."));
        TRIGGERS.put("ANOTHER_ENTERS", Pattern.compile("whenever " + who + " (?:enters|enter)[^.]*\\."));
        TRIGGERS.put("CAST", Pattern.compile("whenever you cast (?:a|an) (?:spell|creature spell|noncreature spell|instant or sorcery spell|instant spell|sorcery spell)[^.]*\\."));
        TRIGGERS.put("ANOTHER_DIES", Pattern.compile("whenever " + who + " (?:dies|die|is put into a graveyard from the battlefield)[^.]*\\."));
        TRIGGERS.put("DIES", Pattern.compile("when(?:ever)? (?:~|this creature) (?:dies|is put into a graveyard from the battlefield)[^.]*\\."));
        TRIGGERS.put("COMBAT", Pattern.compile("at the beginning of combat on your turn[^.]*\\."));
        TRIGGERS.put("LANDFALL", Pattern.compile("(?:landfall \\S+ )?whenever a land (?:you control )?enters(?: the battlefield)?(?: under your control)?[^.]*\\."));
    }

    /** family -> the Oracle sentence, for a permanent (or the front face of an MDFC / adventure creature) whose text has it. */
    static Map<String, String> triggerFamilies(String name, int half) {
        Map<String, String> out = new LinkedHashMap<>();
        try {
            PaperCard pc = FModel.getMagicDb().getCommonCards().getCard(name);
            if (pc == null || half > 0) return out;
            CardRules rules = pc.getRules();
            forge.card.ICardFace face = rules.getMainPart();
            if (face == null || face.getType().isInstant() || face.getType().isSorcery()) return out;
            String text = String.valueOf(face.getOracleText()).replace("\\n", "\n").toLowerCase(Locale.ROOT);
            text = REMINDER.matcher(text).replaceAll("");
            text = text.replaceAll("\"[^\"]*\"", "").replaceAll("(?m)^.*emblem.*$", "");   // granted abilities and emblems are not the card's triggers
            String n = face.getName().toLowerCase(Locale.ROOT);
            text = text.replace(n, "~").replace("this creature", "~").replace("this enchantment", "~").replace("this artifact", "~");
            if (n.contains(",")) text = text.replace(n.substring(0, n.indexOf(',')), "~");
            for (Map.Entry<String, Pattern> e : TRIGGERS.entrySet()) {
                Matcher m = e.getValue().matcher(text);
                while (m.find()) {
                    String when = m.group().contains(",") ? m.group().substring(0, m.group().indexOf(',')) : m.group();
                    if (when.contains("opponent")) continue;   // an opponent's creature / spell: the scenario does not provoke it
                    out.putIfAbsent(e.getKey(), m.group());
                }
            }
        } catch (RuntimeException e) {
            // only a scenario extension
        }
        return out;
    }

    // ------------------------------------------------------------------ invariant 4: what the Oracle text says should be asked

    static final Pattern REMINDER = Pattern.compile("\\([^)]*\\)");
    static final Pattern OTHERS_MAY = Pattern.compile("(?i)\\b(target opponent|that player|each opponent|each player|any player|an opponent|its controller|its owner|their controller|defending player|that creature's controller|target player)\\s+may\\b[^.]*\\.");
    static final Pattern PERMISSION = Pattern.compile("(?i)you may (play|cast)[^.]*?(this turn|until|for as long|as long as|from your graveyard|from exile|from the top)");
    static final Pattern TARGET = Pattern.compile("(?i)\\btarget\\b");
    static final Pattern NOT_TARGET = Pattern.compile("(?i)(can't be the target|becomes the target|the target of|targets? (?:you|a permanent you control) (?:control)?|change the targets?|new targets?|with a single target|that targets)");

    /** family -> was a question of that family asked between the cast and the empty stack after it. */
    static Map<String, Boolean> families(String card, CardSweepPolicy you) {
        Map<String, Boolean> out = new LinkedHashMap<>();
        PaperCard pc = FModel.getMagicDb().getCommonCards().getCard(card);
        if (pc == null) return out;
        CardRules rules = pc.getRules();
        String text = relevantText(rules, you).toLowerCase(Locale.ROOT);
        text = REMINDER.matcher(text).replaceAll("");
        text = OTHERS_MAY.matcher(text).replaceAll("");
        List<JsonObject> w = you.windowDecisions;
        boolean any = !w.isEmpty();
        boolean optional = false, ranged = false, target = false, choose = false, number = false, divide = false, libraryish = false,
                ordered = false, confirm = false;
        for (JsonObject d : w) {
            String k = CardSweepPolicy.str(d, "kind");
            int min = d.get("min").getAsInt(), max = d.get("max").getAsInt();
            boolean ok = d.get("hasOk").getAsBoolean(), none = d.get("hasNone").getAsBoolean() || (k.equals("select") && d.get("hasCancel").getAsBoolean());
            if (k.equals("confirm")) confirm = true;
            if (k.equals("confirm") || min == 0 || none || (k.equals("target") && ok) || (k.equals("select") && ok)) optional = true;
            if (min < max || (k.equals("target") && ok) || none) ranged = true;
            if (k.equals("target") || (k.equals("choose") && CardSweepPolicy.str(d, "prompt").toLowerCase(Locale.ROOT).contains("target"))) target = true;
            if (k.equals("choose") || k.equals("select") || k.equals("chooseAbility")) choose = true;
            if (k.equals("number")) number = true;
            if (k.equals("divide")) divide = true;
            if (k.equals("libraryTop") || k.equals("libraryBottom") || k.equals("choose") || k.equals("select") || k.equals("confirm") || k.equals("order")) libraryish = true;
            if (k.equals("order") || k.equals("libraryTop") || k.equals("libraryBottom")) ordered = true;
        }
        boolean targetOptional = false;
        for (JsonObject d : w) {
            String k = CardSweepPolicy.str(d, "kind");
            if ((k.equals("target") && d.get("hasOk").getAsBoolean()) || (k.equals("choose") && (d.get("hasNone").getAsBoolean() || d.get("hasOk").getAsBoolean()))) targetOptional = true;
        }
        boolean autoTargeted = false;
        synchronized (you.fidelity) { for (JsonObject f : you.fidelity) if (f.has("autoTargeted") || !CardSweepPolicy.str(f, "recorded").isEmpty()) autoTargeted = true; }
        boolean modal = text.matches("(?s).*choose (one|two|three|four|one or more|one or both|any number)\\b.*");
        if (modal) {   // a modal spell: only the chosen modes ran, so only the mode question itself is checked
            out.put("MODES", choose);
            return out;
        }
        if (text.contains("you may") && !PERMISSION.matcher(text).replaceAll("").equals("") && PERMISSION.matcher(text).replaceAll("").contains("you may")) out.put("MAY", optional);
        String noNot = NOT_TARGET.matcher(text).replaceAll("");
        if (TARGET.matcher(noNot).find()) out.put("TARGET", target || autoTargeted);
        if (text.contains("up to ") || text.contains("any number of")) out.put("UP_TO", ranged || target);
        // "up to N target(s)": a target question where choosing none is visibly possible, even with a single legal target
        if (text.matches("(?s).*up to (one|two|three|four|five|x|\\w+) (other )?target.*")) out.put("UP_TO_TARGET", targetOptional);
        if (text.matches("(?s).*choose (one|two|three|four|one or more|one or both|any number)\\b.*")) out.put("MODES", choose);
        if (rules.getManaCost() != null && rules.getManaCost().countX() > 0 && you.castLabel.startsWith("Cast")) out.put("X", number);
        if (text.contains("search your library")) out.put("SEARCH", choose || libraryish);
        if (text.contains("look at the top")) out.put("LOOK_TOP", libraryish || choose);
        if (text.matches("(?s).*\\bscry \\d.*")) out.put("SCRY", libraryish);
        if (text.matches("(?s).*\\bsurveil \\d.*")) out.put("SURVEIL", libraryish);
        if ((text.contains("divide") || text.contains("distribute")) && you.targetPicks >= 2) {
            // Forge splits it itself when there is nothing to choose (2 damage among 2 targets = 1 each): only ask when N > targets
            Matcher dm = Pattern.compile("(\\d+) (?:damage|\\+1/\\+1 counters?|counters?)[^.]*divided|divide (\\d+)|distribute (\\d+)").matcher(text);
            int n = -1;
            if (dm.find()) for (int g = 1; g <= 3; g++) if (dm.group(g) != null) n = Integer.parseInt(dm.group(g));
            if (n < 0 || n > you.targetPicks) out.put("DIVIDE", divide);
        }
        if (text.contains("vote")) out.put("VOTE", choose);
        if (text.contains("pile")) out.put("PILE", choose);
        if (text.contains("choose a card name") || text.contains("name a card")) out.put("NAME", choose || any);
        if (text.matches("(?s).*choose a (creature type|color|colour|basic land type|card type|land type)\\b.*")) out.put("CHOOSE_TYPE", choose || confirm);
        if (text.contains("in any order")) out.put("ORDER", ordered || choose);
        return out;
    }

    /** The parts of the Oracle text this scenario exercised: a spell's whole text; a permanent's ETB / cast / attack triggers
     *  and the activated abilities we actually activated (their text as Forge showed it on the priority option). */
    static String relevantText(CardRules rules, CardSweepPolicy you) {
        String oracle = rules.getOracleText() == null ? "" : rules.getOracleText().replace("\\n", "\n");
        boolean spell = rules.getType().isInstant() || rules.getType().isSorcery();
        if (you.half >= 0 && rules.getOtherPart() != null) {   // one half / face of a split, adventure, MDFC... card
            forge.card.ICardFace main = rules.getMainPart(), other = rules.getOtherPart();
            String a = main.getOracleText() == null ? "" : main.getOracleText(), b = other.getOracleText() == null ? "" : other.getOracleText();
            forge.card.ICardFace face = you.half == 0 ? main : other;
            oracle = (you.half == 0 ? a : you.half == 1 ? b : a + "\n" + b).replace("\\n", "\n");
            spell = face.getType().isInstant() || face.getType().isSorcery();
        }
        if (spell) return oracle;
        StringBuilder b = new StringBuilder();
        for (String line : oracle.split("\n")) {
            String l = line.trim();
            String low = l.toLowerCase(Locale.ROOT);
            boolean etb = low.startsWith("when ") && low.contains("enters") && !low.contains("another") && !low.contains("whenever");
            boolean castTrig = low.startsWith("when you cast");
            boolean attack = you.attackDone && low.contains("attacks") && (low.startsWith("whenever cardname") || low.contains("this creature attacks")
                    || low.startsWith("whenever " + CardSweepPolicy.firstFace(you.testName).toLowerCase(Locale.ROOT)));
            if (etb || castTrig || attack) b.append(l).append('\n');
        }
        for (String label : you.activated) {
            int i = label.indexOf(": ");
            b.append(i < 0 ? label : label.substring(i + 2)).append('\n');
        }
        return b.toString();
    }

    // ------------------------------------------------------------------ the card list

    /**
     * Cards people actually play, most played first: the owner's own decks (my-decks/, read only), then by how many of
     * Forge's bundled Commander sample decks (res/deckgendecks/Commander.dat) run the card plus 3 x the Forge precons that
     * contain it. Nonland cards Forge knows. Written to OUT/cardlist.tsv (rank, name, score, sample decks, precons, mine).
     */
    static List<String[]> rankedCards(Path out) throws IOException {
        Map<String, Integer> sample = new HashMap<>(), precon = new HashMap<>(), mine = new HashMap<>();
        Map<String, List<Map.Entry<PaperCard, Integer>>> m = forge.deck.io.CardThemedMatrixIO.loadMatrix("Commander");
        if (m != null) for (List<Map.Entry<PaperCard, Integer>> list : m.values()) for (Map.Entry<PaperCard, Integer> e : list) {
            if (e.getKey() != null) sample.merge(e.getKey().getName(), e.getValue(), Integer::sum);
        }
        File[] decks = new File(LiveGame.PRECONS).listFiles((d, f) -> f.toLowerCase(Locale.ROOT).endsWith(".dck"));
        if (decks != null) for (File f : decks) {
            try {
                Deck d = forge.deck.io.DeckSerializer.fromFile(f);
                Set<String> names = new HashSet<>();
                for (DeckSection s : List.of(DeckSection.Main, DeckSection.Commander)) if (d.has(s)) for (Map.Entry<PaperCard, Integer> e : d.get(s)) names.add(e.getKey().getName());
                for (String n : names) precon.merge(n, 1, Integer::sum);
            } catch (RuntimeException e) { /* a precon Forge can't read: skip */ }
        }
        File[] my = root().resolve("my-decks").toFile().listFiles((d, f) -> f.toLowerCase(Locale.ROOT).endsWith(".txt") || f.toLowerCase(Locale.ROOT).endsWith(".dck"));
        if (my != null) for (File f : my) {
            try {
                DeckImport.Result r = DeckImport.read(f, true);
                Deck d = r.parsed() != null ? r.parsed() : r.deck();
                if (d == null) continue;
                Set<String> names = new HashSet<>();
                for (DeckSection s : List.of(DeckSection.Main, DeckSection.Commander)) if (d.has(s)) for (Map.Entry<PaperCard, Integer> e : d.get(s)) names.add(e.getKey().getName());
                for (String n : names) mine.merge(n, 1, Integer::sum);
            } catch (RuntimeException e) { /* not a deck list */ }
        }
        Set<String> all = new LinkedHashSet<>();
        all.addAll(mine.keySet());
        all.addAll(precon.keySet());
        all.addAll(sample.keySet());
        Map<String, Long> score = new HashMap<>();
        for (String n : all) {
            PaperCard pc = FModel.getMagicDb().getCommonCards().getCard(n);
            if (pc == null || pc.getRules().getType().isLand()) continue;
            score.put(pc.getName(), (mine.containsKey(n) ? 1_000_000L : 0L) + sample.getOrDefault(n, 0) + 3L * precon.getOrDefault(n, 0));
        }
        List<String> names = new ArrayList<>(score.keySet());
        names.sort((a, b) -> Long.compare(score.get(b), score.get(a)) != 0 ? Long.compare(score.get(b), score.get(a)) : a.compareTo(b));
        List<String[]> out2 = new ArrayList<>();
        StringBuilder tsv = new StringBuilder("# rank\tname\tscore\tsampleDecks\tprecons\tmyDecks\n");
        int rank = 1;
        for (String n : names) {
            for (String c : cases(n)) out2.add(new String[] { String.valueOf(rank), c });
            tsv.append(rank).append('\t').append(n).append('\t').append(score.get(n)).append('\t').append(sample.getOrDefault(n, 0)).append('\t')
                    .append(precon.getOrDefault(n, 0)).append('\t').append(mine.getOrDefault(n, 0)).append('\n');
            rank++;
        }
        Files.writeString(out.resolve("cardlist.tsv"), tsv, StandardCharsets.UTF_8);
        return out2;
    }

    static Map<String, Integer> countBy(List<String> xs) {
        Map<String, Integer> m = new TreeMap<>();
        for (String x : xs) m.merge(x, 1, Integer::sum);
        return m;
    }

    static void writeJson(Path p, Object o) throws IOException {
        try (Writer w = Files.newBufferedWriter(p, StandardCharsets.UTF_8)) { PRETTY.toJson(o, w); }
    }
}
