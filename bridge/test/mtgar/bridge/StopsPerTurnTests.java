// Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import com.google.gson.*;
import forge.deck.Deck;
import forge.game.GameType;
import java.util.*;

/**
 * How often is a player asked in an ordinary game? It measures and never says "too often": run it on two versions and compare.
 *   stopsPerTurn   six Commander precons, each one game against an AI and three in a pod of four (-Dstops.seconds, 1500, for all games
 *                  together; what doesn't fit is named). The player plays a land, casts what is offered, attacks, and answers by the
 *                  same rules in every version. Same seeds, but the games drift apart: compare averages for each turn of your own.
 * Printed after each game and at the end: your own turns, all questions, the times you got priority on your own turn (and how many of
 * those with nothing payable) and on other players' turns, each with its reason. Names of cards and players are replaced (X, OPP).
 * Alone: java -cp ... mtgar.bridge.StopsPerTurnTests
 */
public class StopsPerTurnTests {
    static final String[][] TESTS = {{"stopsPerTurn", "named"}};
    static final int SECONDS = Integer.getInteger("stops.seconds", 1500), ONE_GAME = Integer.getInteger("stops.gameSeconds", 90);
    static final String[] DECKS = {"Draconic Destruction [SCD] [2022]", "First Flight [SCD] [2022]", "Grave Danger [SCD] [2022]", "Chaos Incarnate [SCD] [2022]",
        "Elven Empire [KHC] [2021]", "Exquisite Invention [C18] [2018]"};
    static final String[] OTHERS = {"Alice", "Bob", "Carol"};
    static final String SETTINGS = "{\"enabled\":true,\"myStops\":[\"MAIN1\",\"MAIN2\"],\"theirStops\":[],\"stopWhenTargeted\":true,\"stopWhenAttacked\":true,\"stopOnMassEffects\":true,"
        + "\"stopBeforeMyTurn\":true,\"stopOnEveryOpponentSpell\":false,\"endTurnInterrupts\":true,\"oppPace\":\"off\",\"aiPaceMs\":0,\"yieldTo\":[],\"payMode\":\"smart\",\"autoEndTurn\":true}";

    /** What was counted, in one game or in several. */
    static final class Count {
        int games, turns, questions, own, ownNothing, others, undo;
        final Map<String, Integer> kinds = new TreeMap<>(), reasons = new HashMap<>();
        void add(Count c) {
            games += c.games; turns += c.turns; questions += c.questions; own += c.own; ownNothing += c.ownNothing; others += c.others; undo += c.undo;
            c.kinds.forEach((k, v) -> kinds.merge(k, v, Integer::sum)); c.reasons.forEach((k, v) -> reasons.merge(k, v, Integer::sum));
        }
        String per(int n) { return turns == 0 ? "-" : String.format(Locale.ROOT, "%.2f", n / (double) turns); }
        @Override public String toString() {
            return games + " games, " + turns + " own turns; for each own turn: " + per(questions) + " questions, " + per(own) + " stops on your own turn (" + per(ownNothing)
                + " with nothing payable, " + per(undo) + " only to take a play back), " + per(others) + " on other players' turns";
        }
        void top(int n) {
            reasons.entrySet().stream().sorted((x, y) -> y.getValue() != x.getValue().intValue() ? y.getValue() - x.getValue() : x.getKey().compareTo(y.getKey())).limit(n)
                .forEach(e -> System.out.println("    " + e.getValue() + " (" + per(e.getValue()) + ")  " + e.getKey()));
        }
    }

    static void run(String name) throws Exception {
        long end = System.currentTimeMillis() + SECONDS * 1000L;
        Count duel = new Count(), pod = new Count(); int broken = 0; List<String> left = new ArrayList<>();
        for (int round = 0; round < 4; round++) for (int d = 0; d < DECKS.length; d++) {
            int players = round == 0 ? 2 : 4; long seed = 100 * (round + 1) + d; String what = DECKS[d] + (players == 2 ? ", one AI" : ", pod of four") + ", seed " + seed;
            long rest = (end - System.currentTimeMillis()) / 1000;
            if (rest < 15) { left.add(what); continue; }
            Player you = new Player(); long t0 = System.currentTimeMillis(); String how;
            try { how = game(you, d, players, seed, (int) Math.min(ONE_GAME, rest)); } catch (Exception e) { broken++; how = "BROKEN " + e; }
            Count c = you.finish(); (players == 2 ? duel : pod).add(c);
            System.out.println("  " + what + " (" + (System.currentTimeMillis() - t0) / 1000 + " s, " + how + "): " + c); c.top(5); System.out.flush();
        }
        Count all = new Count(); all.add(duel); all.add(pod);
        System.out.println("  Kinds of questions: " + all.kinds); System.out.println("  The ten most frequent reasons (and for each own turn):"); all.top(10);
        if (!left.isEmpty()) System.out.println("  Not played, no time left: " + left.size() + " " + left);
        System.out.println("  RESULT " + all + " | one AI: " + duel.per(duel.questions) + " questions, " + duel.per(duel.own) + " + " + duel.per(duel.others) + " stops (" + duel.games + " games)"
            + " | pod: " + pod.per(pod.questions) + " questions, " + pod.per(pod.own) + " + " + pod.per(pod.others) + " stops (" + pod.games + " games) | broken " + broken + ", not played " + left.size());
        System.out.flush();
        if (all.games - broken < 3 || all.turns < 15) throw new AssertionError("too little was played to compare: " + all);
    }

    static String game(Player you, int deck, int players, long seed, int seconds) throws Exception {
        QueueChannel[] line = QueueChannel.pair();
        Thread t = new Thread(() -> { JsonObject m; while ((m = line[1].receive()) != null) { JsonObject r = you.onMessage(JsonParser.parseString(m.toString()).getAsJsonObject()); if (r != null) line[1].send(r); } }, "stops-player");
        t.setDaemon(true); t.start();
        List<LiveGame.Seat> seats = new ArrayList<>(); Deck mine = load(deck); seats.add(new LiveGame.Seat("You", mine.getName(), line[0], mine));
        for (int i = 1; i < players; i++) { Deck o = load((deck + i + (int) (seed / 100)) % DECKS.length); seats.add(new LiveGame.Seat(OTHERS[i - 1], o.getName(), null, o)); }
        JsonObject r = LiveGame.play(null, seats, seed, null, GameType.Commander, players == 2 ? 20 : 32, seconds, new Shortcuts.Options(false, false, 2, false), AiStyles.Setup.NONE, null);
        Thread.sleep(200);
        return "ended at turn " + r.get("turns") + (r.has("timedOut") ? ", stopped by the clock" : "") + (r.has("error") ? ", error " + r.get("error") : "");
    }
    static Deck load(int i) { return forge.deck.io.DeckSerializer.fromFile(LiveGame.precon(DECKS[i])); }

    /** Lands, then the commander, then any spell; instants wait for the last window before your own turn; attacks the player with the least life. */
    static final class Player extends ScriptPolicy {
        final Count c = new Count(); final Set<Integer> turns = new HashSet<>(); int turn = -1, actions, payments;
        Player() { super(List.of()); }
        synchronized Count finish() { c.games = 1; c.turns = turns.size(); return c; }

        @Override public synchronized JsonObject onMessage(JsonObject m) {
            JsonObject r = super.onMessage(m); received().clear();
            if (r != null && !r.has("concede")) r.add("smartStops", JsonParser.parseString(SETTINGS));
            return r;
        }

        @Override protected JsonObject decide(JsonObject d) {
            String kind = str(d, "kind"); JsonObject st = d.has("state") ? d.getAsJsonObject("state") : new JsonObject(); JsonArray options = d.getAsJsonArray("options");
            if (kind.equals("mulligan") || str(d, "prompt").contains("coin toss")) return super.decide(d);
            boolean mine = "You".equals(str(st, "activePlayer")) || "You".equals(str(st, "turnPlayer")) || "You".equals(str(st, "active")), empty = !st.has("stack") || st.getAsJsonArray("stack").isEmpty();
            int now = st.has("turn") ? st.get("turn").getAsInt() : 0; if (now != turn) { turn = now; actions = 0; } if (mine && now > 0) turns.add(now);
            c.questions++; c.kinds.merge(kind, 1, Integer::sum);
            if (kind.equals("payMana")) {   // the same payment asked again and again: give it up
                if (++payments > 3) { payments = 0; for (JsonElement e : options) if (str(e.getAsJsonObject(), "label").matches("Cancel|Don't pay")) return pick(d, e.getAsJsonObject()); }
                return super.decide(d);
            }
            payments = 0;
            if (kind.equals("priority")) return priority(d, st, options, mine, empty);
            if (kind.equals("target")) for (JsonElement e : options) { JsonObject o = e.getAsJsonObject(); String l = str(o, "label"); if (!o.has("button") && !l.equals("You") && !l.contains("(You,")) return pick(d, o); }
            if (kind.equals("attack") && st.has("players")) {
                String victim = null; int low = Integer.MAX_VALUE; List<Integer> ids = new ArrayList<>();
                for (JsonElement e : st.getAsJsonArray("players")) { JsonObject p = e.getAsJsonObject(); if (!"You".equals(str(p, "name")) && !p.has("eliminated") && p.get("life").getAsInt() < low) { low = p.get("life").getAsInt(); victim = str(p, "name"); } }
                for (JsonElement e : options) if (victim != null && victim.equals(str(e.getAsJsonObject(), "defender"))) ids.add(e.getAsJsonObject().get("id").getAsInt());
                return choose(d, ids);
            }
            return super.decide(d);
        }

        JsonObject priority(JsonObject d, JsonObject st, JsonArray options, boolean mine, boolean empty) {
            List<JsonObject> can = new ArrayList<>();
            for (JsonElement e : options) { JsonObject o = e.getAsJsonObject(); if (!o.has("button") && (o.has("card") || o.has("kindOf")) && !"mana".equals(str(o, "kindOf")) && !(o.has("affordable") && !o.get("affordable").getAsBoolean())) can.add(o); }
            String stop = str(d, "stop"), why = plain(stop, d); boolean undo = stop.contains("take it back");
            if (mine) { c.own++; if (undo) c.undo++; else if (can.isEmpty()) c.ownNothing++; } else c.others++;
            c.reasons.merge((mine ? "own turn: " : "other turn: ") + (why.isEmpty() ? "(no reason given)" : why) + (can.isEmpty() ? " [nothing payable]" : ""), 1, Integer::sum);
            if (mine && empty && actions < 8) for (int pass = 0; pass < 3; pass++) for (JsonObject o : can) {
                String l = str(o, "label"); boolean land = "land".equals(str(o, "kindOf")) || l.startsWith("Play ");
                if (pass == 0 ? land : l.startsWith("Cast ") && !waits(o) && (pass == 2 || "Command".equals(str(o, "zone")))) { actions++; return pick(d, o); }
            }
            if (!mine && empty && stop.startsWith("Last chance") && actions < 2) for (JsonObject o : can) if (str(o, "label").startsWith("Cast ")) { actions++; return pick(d, o); }
            return super.decide(d);
        }

        JsonObject pick(JsonObject d, JsonObject o) { return choose(d, List.of(o.get("id").getAsInt())); }
        static boolean waits(JsonObject o) {
            JsonObject k = o.has("card") && o.get("card").isJsonObject() ? o.getAsJsonObject("card") : null;
            return k != null && (k.has("types") && k.get("types").toString().contains("Instant") || str(k, "text").matches("(?s)(.*\\n)?Flash\\b.*"));
        }

        /** The reason without names and numbers. */
        static String plain(String s, JsonObject d) {
            Set<String> names = new TreeSet<>((a, b) -> a.length() != b.length() ? b.length() - a.length() : a.compareTo(b)); names(d, names);
            for (String o : OTHERS) { names.remove(o); s = s.replaceAll("\\b" + o + "\\b", "OPP"); }
            for (String n : names) if (n.length() > 2 && !n.equals("You")) s = s.replace(n, "X");
            return s.replaceAll("\\d+", "#").replaceAll("X(, X)*,? (and|or) X\\b", "X").replaceAll("\\s+", " ").trim();
        }
        static void names(JsonElement e, Set<String> out) {
            if (e.isJsonArray()) for (JsonElement x : e.getAsJsonArray()) names(x, out);
            else if (e.isJsonObject()) for (Map.Entry<String, JsonElement> x : e.getAsJsonObject().entrySet()) { if (x.getKey().equals("name") && x.getValue().isJsonPrimitive()) out.add(x.getValue().getAsString()); else names(x.getValue(), out); }
        }
    }

    public static void main(String[] a) throws Exception {
        LiveGame.initForge(); int rc = 0;
        try { run("stopsPerTurn"); System.out.println("PASS stopsPerTurn"); } catch (Throwable e) { rc = 1; System.out.println("FAIL stopsPerTurn: " + e); }
        System.out.flush(); Runtime.getRuntime().halt(rc);
    }
}
