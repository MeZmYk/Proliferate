// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.File;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import forge.deck.Deck;
import forge.game.GameType;

/**
 * R14 engine soak: many games through the app's real path, seat 1 a bridge seat (GreedyPolicy or RandomPolicy, smart
 * stops on, pacing off), the other seats Forge's AI, across every format and variant, all bundled precons and my-decks.
 * Every exception, timeout, client error and "autoDecided" (a question the bridge left to Forge's AI) is logged.
 *
 *   java -Xmx3g -cp build;forge.jar mtgar.bridge.SoakHarness <outFile> <games> <threads> <seedBase> [myDecksDir] [startIndex]
 *
 * (run from engine/forge/forge-run). One JSON line per game in outFile, a SUMMARY line at the end.
 */
public class SoakHarness {

    static final String[][] SPECS = {
        { "commander", "" }, { "commander", "" }, { "constructed", "" }, { "brawl", "" }, { "brawl100", "" },
        { "oathbreaker", "" }, { "commander", "planechase" }, { "commander", "archenemy" }, { "commander", "team" },
        { "practice", "" }, { "commander", "" }, { "constructed", "planechase" },
    };

    public static void main(String[] args) throws Exception {
        Path out = Path.of(args[0]);
        int games = Integer.parseInt(args[1]);
        int threads = Integer.parseInt(args[2]);
        long seedBase = Long.parseLong(args[3]);
        File myDecks = args.length > 4 ? new File(args[4]) : null;
        int start = args.length > 5 ? Integer.parseInt(args[5]) : 0;
        LiveGame.initForge();
        List<String> precons = new ArrayList<>(LiveGame.preconNames());
        List<File> mine = new ArrayList<>();
        if (myDecks != null && myDecks.isDirectory()) {
            for (File f : myDecks.listFiles()) if (f.getName().endsWith(".txt") && !f.getName().startsWith("README") && !f.getName().startsWith("TEST")) mine.add(f);
        }
        Collections.sort(mine);
        System.out.println("precons=" + precons.size() + " myDecks=" + mine.size());
        PrintWriter w = new PrintWriter(Files.newBufferedWriter(out), true);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        AtomicInteger failures = new AtomicInteger(), timeouts = new AtomicInteger(), done = new AtomicInteger();
        java.util.Set<String> usedPrecons = java.util.concurrent.ConcurrentHashMap.newKeySet();
        for (int g = start; g < start + games; g++) {
            final int i = g;
            pool.submit(() -> {
                JsonObject rec = one(i, seedBase + i, precons, mine, usedPrecons);
                if (rec.has("exception")) failures.incrementAndGet();
                if (rec.has("timedOut")) timeouts.incrementAndGet();
                synchronized (w) { w.println(rec); }
                System.out.println("game " + done.incrementAndGet() + "/" + games + " " + rec.get("spec") + " " + rec.get("summary"));
            });
        }
        pool.shutdown();
        pool.awaitTermination(24, TimeUnit.HOURS);
        JsonObject sum = new JsonObject();
        sum.addProperty("games", games);
        sum.addProperty("exceptions", failures.get());
        sum.addProperty("timeouts", timeouts.get());
        sum.addProperty("preconsUsed", usedPrecons.size());
        w.println("SUMMARY " + sum);
        System.out.println("SUMMARY " + sum);
        w.close();
        System.exit(0);
    }

    /** R15 boards-a: the most times the soak bot picks the same priority option in one turn (-Dsoak.repeatCap). */
    static final int REPEAT_CAP = Integer.getInteger("soak.repeatCap", 12);

    static final AtomicInteger NEXT = new AtomicInteger(Integer.getInteger("soak.firstPrecon", 0));

    static JsonObject one(int i, long seed, List<String> precons, List<File> mine, java.util.Set<String> used) {
        Random r = new Random(seed);
        String[] sp = SPECS[i % SPECS.length];
        boolean practice = sp[0].equals("practice");
        boolean team = sp[1].equals("team");
        int players = practice ? 2 : team ? 4 : 2 + r.nextInt(3);
        JsonObject rec = new JsonObject();
        rec.addProperty("game", i);
        rec.addProperty("seed", seed);
        rec.addProperty("spec", sp[0] + (sp[1].isEmpty() ? "" : "+" + sp[1]));
        rec.addProperty("players", players);
        boolean random = (i % 3) == 2;
        rec.addProperty("policy", random ? "random" : "greedy");
        ScriptPolicy policy = random ? new RandomPolicy(seed) : new GreedyPolicy("You");
        List<String> clientErrors = Collections.synchronizedList(new ArrayList<>());
        List<String> autoDecided = Collections.synchronizedList(new ArrayList<>());
        int[] decisions = { 0 }, capped = { 0 };
        ScriptPolicy wrapped = new ScriptPolicy(new ArrayList<>()) {
            boolean first = true;
            int repTurn = -1;   // R15 boards-a: the bot never repeats one priority play more than REPEAT_CAP times a turn
            final java.util.Map<String, Integer> reps = new java.util.HashMap<>();
            @Override
            public synchronized JsonObject onMessage(JsonObject msg) {
                String type = str(msg, "type");
                if (type.equals("error")) clientErrors.add(str(msg, "error"));
                if (type.equals("autoDecided")) autoDecided.add(str(msg, "decision") + ": " + str(msg, "detail"));
                if (!type.equals("decision")) return null;
                decisions[0]++;
                JsonObject reply = capRepeats(msg, policy.onMessage(msg));
                if (reply != null && first && !reply.has("concede")) {
                    first = false;
                    reply.add("smartStops", JsonParser.parseString("{\"enabled\":true,\"oppPace\":\"off\"}").getAsJsonObject());
                }
                return reply;
            }

            /**
             * R15 boards-a: a bot that can always afford one activation (a free or self-paying ability) used to repeat it
             * until ScriptPolicy's 3,000-answer safety net conceded (R14 soak, firesong decks). A person can repeat it
             * too, so the server is right; only the bot is capped: the same priority option more than REPEAT_CAP times in
             * one turn is answered with Pass instead.
             */
            private JsonObject capRepeats(JsonObject msg, JsonObject reply) {
                try {
                    if (reply == null || !"priority".equals(str(msg, "kind")) || !reply.has("choose") || !msg.has("state")) return reply;
                    int turn = msg.getAsJsonObject("state").get("turn").getAsInt();
                    if (turn != repTurn) { repTurn = turn; reps.clear(); }
                    int id = reply.getAsJsonArray("choose").get(0).getAsInt();
                    String label = null;
                    Integer pass = null;
                    for (var e : msg.getAsJsonArray("options")) {
                        JsonObject o = e.getAsJsonObject();
                        if (o.get("id").getAsInt() == id) label = str(o, "label");
                        if ("Pass".equals(str(o, "label"))) pass = o.get("id").getAsInt();
                    }
                    if (label == null || pass == null || label.equals("Pass")) return reply;
                    if (reps.merge(label, 1, Integer::sum) <= REPEAT_CAP) return reply;
                    capped[0]++;
                    JsonObject r = new JsonObject();
                    r.addProperty("seq", msg.get("seq").getAsInt());
                    com.google.gson.JsonArray a = new com.google.gson.JsonArray();
                    a.add(pass);
                    r.add("choose", a);
                    return r;
                } catch (RuntimeException e) {
                    return reply;
                }
            }
        };
        long t0 = System.currentTimeMillis();
        try {
            Formats.Spec spec = practice ? null : new Formats.Spec(sp[0], sp[1], 0, "random", "random");
            List<LiveGame.Seat> seats = new ArrayList<>();
            String[] names = { "You", "Alice", "Bob", "Carol" };
            List<String> deckNames = new ArrayList<>();
            for (int s = 0; s < players; s++) {
                Deck deck;
                if (practice && s == 1) deck = SandboxSupport.dummyDeck(true);
                else if (spec != null && spec.generatesDecks()) deck = Formats.randomDeck(spec, names[s]);
                else if (s == 0 && !mine.isEmpty() && i % 4 == 1) {
                    File f = mine.get((i / 4) % mine.size());
                    DeckImport.Result res = DeckImport.read(f, spec == null || spec.commanderDecks());
                    deck = res.ok() ? res.deck() : null;
                    if (deck == null) throw new IllegalStateException("my-deck " + f.getName() + ": " + res.problems());
                } else {
                    String name = precons.get(Math.floorMod(NEXT.getAndIncrement(), precons.size()));
                    used.add(name);
                    deck = forge.deck.io.DeckSerializer.fromFile(LiveGame.precon(name));
                }
                deckNames.add(deck.getName());
                Channel ch = s == 0 ? LiveTests.connect(wrapped) : null;
                seats.add(new LiveGame.Seat(names[s], deck.getName(), ch, deck));
            }
            rec.add("decks", new com.google.gson.Gson().toJsonTree(deckNames));
            GameType base = spec == null ? GameType.Commander : spec.baseType();
            JsonObject res = LiveGame.play(null, seats, seed, null, base, 30, 300, new Shortcuts.Options(false, false, 2, false),
                    AiStyles.Setup.NONE, spec);
            rec.addProperty("turns", res.get("turns").getAsInt());
            rec.add("winner", res.get("winner"));
            if (res.has("timedOut")) rec.addProperty("timedOut", true);
            rec.addProperty("summary", "turns=" + res.get("turns") + " winner=" + res.get("winner") + (res.has("timedOut") ? " TIMEOUT" : ""));
        } catch (Throwable t) {
            Throwable c = t instanceof java.util.concurrent.ExecutionException && t.getCause() != null ? t.getCause() : t;
            java.io.StringWriter sw = new java.io.StringWriter();
            c.printStackTrace(new PrintWriter(sw));
            String st = sw.toString();
            rec.addProperty("exception", st.length() > 4000 ? st.substring(0, 4000) : st);
            rec.addProperty("summary", "EXCEPTION " + c);
        }
        rec.addProperty("ms", System.currentTimeMillis() - t0);
        rec.addProperty("decisions", decisions[0]);
        if (capped[0] > 0) rec.addProperty("repeatsCapped", capped[0]);   // R15 boards-a
        if (!clientErrors.isEmpty()) rec.add("clientErrors", new com.google.gson.Gson().toJsonTree(clientErrors.subList(0, Math.min(10, clientErrors.size()))));
        if (!autoDecided.isEmpty()) rec.add("autoDecided", new com.google.gson.Gson().toJsonTree(autoDecided.subList(0, Math.min(10, autoDecided.size()))));
        return rec;
    }
}
