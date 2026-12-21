// mtg-ar bridge tests (audit 0.2.4 precon soak). GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.File;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import forge.deck.Deck;
import forge.game.GameType;

/**
 * Audit 0.2.4: complete 4-player Commander games where the HUMAN seat (PreconSoakPlayer, over the real bridge protocol)
 * plays a given deck against three Forge AI seats with random precons. One JSON line per game (games.jsonl), one per
 * invariant failure (events.jsonl, with the game's seed), a progress log, and the last messages of every game that failed
 * an invariant (traces/). Run from engine/forge/forge-run:
 *
 *   java -Xmx5g -cp build-preconsoak;forge.jar mtgar.bridge.PreconSoak <outDir> <threads> <seedBase> <plan...>
 *     plan:  first <games>            example-mutant-menace.txt and the Mutant Menace precon, <games> each
 *            all <perDeck> [from] [to] every Commander precon (sorted) as the human deck, <perDeck> games each
 *            deck <spec> <games>      one deck: a precon name or a path to a text list
 *            replay <spec> <seed>     one game, one thread, full trace (traces/replay-<seed>.jsonl)
 *   -Dpreconsoak.maxTurns=60  (game turns; 4 seats = 15 rounds)   -Dpreconsoak.deadlineMin=30
 */
public class PreconSoak {

    static final int MAX_TURNS = Integer.getInteger("preconsoak.maxTurns", 60);
    static final long DEADLINE_MS = Long.getLong("preconsoak.deadlineMin", 30) * 60_000L;
    static final long SILENCE_MS = Long.getLong("preconsoak.silenceSec", 300) * 1000L;

    record Job(int index, String spec, long seed) { }

    static Path out;
    static PrintWriter games, events, progress;
    static final AtomicInteger done = new AtomicInteger();
    static int total;
    static String myDecksDir;

    public static void main(String[] args) throws Exception {
        out = Path.of(args[0]);
        int threads = Math.min(4, Integer.parseInt(args[1]));
        long seedBase = Long.parseLong(args[2]);
        Files.createDirectories(out.resolve("traces"));
        myDecksDir = System.getProperty("preconsoak.myDecks", "E:/Proliferate/my-decks");
        LiveGame.initForge();
        List<String> precons = new ArrayList<>(LiveGame.preconNames());
        java.util.Collections.sort(precons);
        List<Job> jobs = new ArrayList<>();
        String mode = args[3];
        boolean replay = mode.equals("replay");
        switch (mode) {
            case "first" -> {
                int n = Integer.parseInt(args[4]);
                for (int g = 0; g < n; g++) {
                    jobs.add(new Job(jobs.size(), "file:" + myDecksDir + "/example-mutant-menace.txt", seedBase + 2L * g));
                    jobs.add(new Job(jobs.size(), "precon:Mutant Menace", seedBase + 2L * g + 1));
                }
            }
            case "all" -> {
                int per = Integer.parseInt(args[4]);
                int from = args.length > 5 ? Integer.parseInt(args[5]) : 0, to = args.length > 6 ? Integer.parseInt(args[6]) : precons.size();
                // round-robin over decks so a partial run still covers every precon once before any twice
                for (int g = 0; g < per; g++)
                    for (int i = from; i < Math.min(to, precons.size()); i++) jobs.add(new Job(jobs.size(), "precon:" + precons.get(i), seedBase + 1000L * g + i));
            }
            case "deck" -> {
                int n = Integer.parseInt(args[5]);
                for (int g = 0; g < n; g++) jobs.add(new Job(jobs.size(), args[4], seedBase + g));
            }
            case "replay" -> jobs.add(new Job(0, args[4], Long.parseLong(args[5])));
            default -> throw new IllegalArgumentException("plan: first | all | deck | replay");
        }
        total = jobs.size();
        games = new PrintWriter(Files.newBufferedWriter(out.resolve("games.jsonl"), java.nio.charset.StandardCharsets.UTF_8,
                java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND), true);
        events = new PrintWriter(Files.newBufferedWriter(out.resolve("events.jsonl"), java.nio.charset.StandardCharsets.UTF_8,
                java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND), true);
        progress = new PrintWriter(Files.newBufferedWriter(out.resolve("progress.log"), java.nio.charset.StandardCharsets.UTF_8,
                java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND), true);
        log("start: " + String.join(" ", args) + " jobs=" + total + " threads=" + threads + " precons=" + precons.size() + " maxTurns=" + MAX_TURNS);
        ExecutorService pool = Executors.newFixedThreadPool(replay ? 1 : threads, r -> {
            Thread t = new Thread(r, "preconsoak-worker");
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);   // the owner's PC stays usable
            return t;
        });
        long t0 = System.currentTimeMillis();
        for (Job j : jobs) pool.submit(() -> {
            JsonObject rec;
            try {
                rec = play(j, precons, replay);
            } catch (Throwable t) {
                rec = new JsonObject();
                rec.addProperty("game", j.index());
                rec.addProperty("deck", j.spec());
                rec.addProperty("seed", j.seed());
                rec.addProperty("harnessException", PreconSoakPlayer.stack(t));
            }
            synchronized (games) { games.println(rec); }
            int n = done.incrementAndGet();
            log(String.format("game %d/%d %s seed=%d turns=%s winner=%s ms=%s events=%s%s", n, total, j.spec(), j.seed(),
                    rec.get("turns"), rec.get("winner"), rec.get("ms"), rec.get("eventCount"), rec.has("exception") ? " EXCEPTION" : ""));
        });
        pool.shutdown();
        pool.awaitTermination(7, TimeUnit.DAYS);
        log("done: " + total + " games in " + (System.currentTimeMillis() - t0) / 1000 + " s");
        games.close(); events.close(); progress.close();
        System.exit(0);
    }

    static synchronized void log(String s) {
        String line = LocalTime.now().withNano(0) + " " + s;
        System.out.println(line);
        if (progress != null) progress.println(line);
    }

    static Deck loadDeck(String spec) throws Exception {
        if (spec.startsWith("precon:")) return forge.deck.io.DeckSerializer.fromFile(LiveGame.precon(spec.substring(7)));
        File f = new File(spec.startsWith("file:") ? spec.substring(5) : spec);
        DeckImport.Result r = DeckImport.read(f, true);
        if (!r.ok()) throw new IllegalStateException("deck " + f + ": " + r.problems());
        return r.deck();
    }

    static JsonObject play(Job j, List<String> precons, boolean replay) throws Exception {
        Random r = new Random(j.seed());
        JsonObject rec = new JsonObject();
        rec.addProperty("game", j.index());
        rec.addProperty("deck", j.spec());
        rec.addProperty("seed", j.seed());
        boolean autoEnd = j.index() % 4 != 3;   // the table default is on; off in a quarter of the games so every main phase is seen
        rec.addProperty("autoEndTurn", autoEnd);
        Deck mine = loadDeck(j.spec());
        String myName = mine.getName();
        List<String> opp = new ArrayList<>();
        while (opp.size() < 3) {
            String p = precons.get(r.nextInt(precons.size()));
            if (!opp.contains(p) && !("precon:" + p).equals(j.spec())) opp.add(p);
        }
        rec.add("opponents", new Gson().toJsonTree(opp));
        PreconSoakPlayer human = new PreconSoakPlayer(j.seed(), autoEnd);
        if (replay) human.traceCap = 100000;
        QueueChannel[] pair = QueueChannel.pair();
        Channel server = pair[0], client = pair[1];
        Thread ct = new Thread(() -> {
            JsonObject msg;
            while ((msg = client.receive()) != null) {
                JsonObject reply = human.onMessage(msg);
                if (reply != null) client.send(reply);
                if ("gameOver".equals(ScriptPolicy.str(msg, "type"))) break;
            }
        }, "preconsoak-human-" + j.index());
        ct.setDaemon(true);
        ct.start();
        List<LiveGame.Seat> seats = new ArrayList<>();
        seats.add(new LiveGame.Seat("You", myName, server, mine));
        String[] names = { "Alice", "Bob", "Carol" };
        for (int i = 0; i < 3; i++) {
            Deck d = forge.deck.io.DeckSerializer.fromFile(LiveGame.precon(opp.get(i)));
            seats.add(new LiveGame.Seat(names[i], d.getName(), null, d));
        }
        // supervisor: a game past its deadline, or silent to the human for SILENCE_MS, is a stall: logged, then ended
        long t0 = System.currentTimeMillis();
        final boolean[] over = { false };
        Thread sup = new Thread(() -> {
            boolean warnedSilence = false;
            while (!over[0]) {
                try { Thread.sleep(5000); } catch (InterruptedException e) { return; }
                long now = System.currentTimeMillis();
                if (!warnedSilence && now - human.lastMsgAt > SILENCE_MS && !human.finished) {
                    warnedSilence = true;
                    human.event("stall", "Blocker", "silent-" + SILENCE_MS / 1000 + "s", "no message to the human seat for " + (now - human.lastMsgAt) / 1000
                            + " s (last decision answered " + (now - human.lastDecisionAt) / 1000 + " s ago)" + threadDump());
                }
                if (now - t0 > DEADLINE_MS && !human.finished) {
                    human.event("stall", "Blocker", "deadline", "game still running after " + DEADLINE_MS / 60000 + " min (turn " + human.turn + ")" + threadDump());
                    Decider dec = Decider.forChannel(server);
                    if (dec != null && dec.game() != null) dec.game().setGameOver(forge.game.GameEndReason.Draw);
                    return;
                }
            }
        }, "preconsoak-sup-" + j.index());
        sup.setDaemon(true);
        sup.start();
        JsonObject res = null;
        try {
            res = LiveGame.play(null, seats, j.seed(), null, GameType.Commander, MAX_TURNS, 0,
                    new Shortcuts.Options(false, false, 2, false), AiStyles.Setup.NONE, null);
        } catch (Throwable t) {
            Throwable c = t instanceof java.util.concurrent.ExecutionException && t.getCause() != null ? t.getCause() : t;
            rec.addProperty("exception", PreconSoakPlayer.stack(c));
            human.event("crash", "Blocker", "engine-exception:" + c.getClass().getSimpleName() + ":" + PreconSoakPlayer.cut(String.valueOf(c.getMessage()).replaceAll("\\d+", "N"), 60),
                    PreconSoakPlayer.stack(c));
        }
        over[0] = true;
        // let the client read gameOver
        for (int i = 0; i < 100 && !human.finished && res != null; i++) Thread.sleep(50);
        human.finish(res);
        rec.addProperty("ms", System.currentTimeMillis() - t0);
        if (res != null) {
            rec.addProperty("turns", res.get("turns").getAsInt());
            rec.add("winner", res.get("winner"));
            rec.addProperty("capReached", res.has("turnCapReached") && res.get("turnCapReached").getAsBoolean());
            if (res.has("stoppedBy")) rec.add("stoppedBy", res.get("stoppedBy"));
            if (res.has("eliminated")) rec.add("eliminated", res.get("eliminated"));
        }
        rec.addProperty("humanOut", human.eliminated);
        rec.addProperty("humanOutTurn", human.eliminatedTurn);
        JsonObject c = new JsonObject();
        c.addProperty("decisions", human.decisions);
        c.addProperty("priorities", human.priorities);
        c.addProperty("lands", human.lands);
        c.addProperty("casts", human.casts);
        c.addProperty("commanderCasts", human.commanderCasts);
        c.addProperty("abilities", human.abilities);
        c.addProperty("responses", human.responses);
        c.addProperty("payments", human.payments);
        c.addProperty("autoPayments", human.autoPayments);
        c.addProperty("handPayments", human.handPayments);
        c.addProperty("undosSent", human.undosSent);
        c.addProperty("undosOk", human.undosOk);
        c.addProperty("attacks", human.attacksDeclared);
        c.addProperty("blocks", human.blocksDeclared);
        c.addProperty("probes", human.probes);
        c.addProperty("probeSuccess", human.probeSuccess);
        c.addProperty("errors", human.errors);
        c.addProperty("autoDecided", human.autoDecidedCount);
        c.addProperty("notices", human.notices);
        c.addProperty("idlePasses", human.idlePasses);
        c.addProperty("maxGapMs", human.maxGapMs);
        rec.add("counts", c);
        rec.add("kinds", new Gson().toJsonTree(human.kinds));
        rec.add("updates", new Gson().toJsonTree(human.updates));
        rec.add("types", new Gson().toJsonTree(human.types));
        rec.add("neverCastable", human.neverCastable());
        JsonArray evs = new JsonArray();
        synchronized (human.events) { for (JsonObject e : human.events) evs.add(e); }
        rec.addProperty("eventCount", evs.size());
        rec.add("events", evs);
        synchronized (events) {
            for (var e : evs) {
                JsonObject x = e.getAsJsonObject().deepCopy();
                x.addProperty("game", j.index());
                x.addProperty("deck", j.spec());
                x.addProperty("seed", j.seed());
                events.println(x);
            }
        }
        boolean failed = false;
        for (var e : evs) if (!"harness".equals(e.getAsJsonObject().get("inv").getAsString()) && !"affordability-hint".equals(e.getAsJsonObject().get("inv").getAsString())) failed = true;
        if (failed || replay || rec.has("exception")) {
            String name = (replay ? "replay-" : "g") + j.index() + "-" + j.seed() + ".txt";
            StringBuilder sb = new StringBuilder();
            sb.append(rec.toString()).append('\n');
            synchronized (human.trace) { for (String s : human.trace) sb.append(s).append('\n'); }
            Files.writeString(out.resolve("traces").resolve(name), sb, java.nio.charset.StandardCharsets.UTF_8);
        }
        return rec;
    }

    /** The game engine threads' stacks (for a stall report). */
    static String threadDump() {
        StringBuilder sb = new StringBuilder();
        for (var e : Thread.getAllStackTraces().entrySet()) {
            String n = e.getKey().getName();
            if (!n.startsWith("Game-live")) continue;
            sb.append("\n[").append(n).append("] ");
            StackTraceElement[] st = e.getValue();
            for (int i = 0; i < Math.min(14, st.length); i++) sb.append(st[i]).append(" < ");
        }
        return sb.toString();
    }
}
