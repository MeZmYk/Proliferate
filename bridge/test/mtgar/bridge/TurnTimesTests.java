// Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import com.google.gson.*;
import forge.deck.Deck;
import forge.game.GameType;
import java.util.*;

/**
 * How long do the AIs' turns take in a pod of four? It measures only: run it on two versions with the same seeds and compare.
 *   turnTimes   -Dtimes.first (0), -Dtimes.games (6), -Dtimes.gameSeconds (600), -Dtimes.turns (80). The player is a script that answers
 *               at once; its own time is taken out. Printed for each game: AI turns, average, longest, the same for turns 1-20, 21-40 and
 *               41 on, and the longest silence between two messages.
 */
public class TurnTimesTests {
    static final String[][] TESTS = {{"turnTimes0", "named"}, {"turnTimes2", "named"}, {"turnTimes4", "named"}};
    static final int SECONDS = Integer.getInteger("times.gameSeconds", 600), FIRST = Integer.getInteger("times.first", 0), GAMES = Integer.getInteger("times.games", 6), TURNS = Integer.getInteger("times.turns", 80);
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

    /** AI turns in seconds, by how late in the game they are. */
    static final List<double[]> ALL = new ArrayList<>();
    static String line(List<double[]> l) {
        StringBuilder b = new StringBuilder(part(l, 0, 9999, "all"));
        return b.append(part(l, 1, 20, "turns 1-20")).append(part(l, 21, 40, "21-40")).append(part(l, 41, 9999, "41 on")).toString();
    }
    static String part(List<double[]> l, int from, int to, String what) {
        double sum = 0, max = 0; int n = 0, at = 0, over = 0;
        for (double[] x : l) if (x[0] >= from && x[0] <= to) { n++; sum += x[1]; if (x[1] > max) { max = x[1]; at = (int) x[0]; } if (x[1] > 30) over++; }
        return n == 0 ? " | " + what + ": none" : String.format(Locale.ROOT, " | %s: %d AI turns, average %.2f s, longest %.1f s (turn %d), over 30 s: %d", what, n, sum / n, max, at, over);
    }

    static void run(String name) throws Exception {
        int broken = 0; double gap = 0;
        int first = name.matches("turnTimes\\d+") ? Integer.parseInt(name.substring(9)) : FIRST;
        for (int g = first; g < first + GAMES; g++) {
            int d = g % DECKS.length; long seed = 7000 + g; Player you = new Player(); long t0 = System.currentTimeMillis(); String how;
            try { how = game(you, d, 4, seed, SECONDS); } catch (Exception e) { broken++; how = "BROKEN " + e; }
            synchronized (you) {
                System.out.println("  GAME seed " + seed + ", " + DECKS[d] + " (" + (System.currentTimeMillis() - t0) / 1000 + " s, " + how + ")" + line(you.ai)
                    + String.format(Locale.ROOT, " | longest silence %.1f s (turn %d)", you.gap / 1e9, you.gapTurn));
                ALL.addAll(you.ai); gap = Math.max(gap, you.gap / 1e9);
            }
            System.out.flush();
        }
        System.out.println("  RESULT " + GAMES + " games, broken " + broken + line(ALL) + String.format(Locale.ROOT, " | longest silence %.1f s", gap)); System.out.flush();
        if (broken > 0 || ALL.size() < 10) throw new AssertionError("too little was played to compare: " + ALL.size() + " AI turns, broken " + broken);
    }

    static String game(Player you, int deck, int players, long seed, int seconds) throws Exception {
        QueueChannel[] line = QueueChannel.pair();
        Thread t = new Thread(() -> { JsonObject m; while ((m = line[1].receive()) != null) { JsonObject r = you.onMessage(JsonParser.parseString(m.toString()).getAsJsonObject()); if (r != null) line[1].send(r); } }, "times-player");
        t.setDaemon(true); t.start();
        List<LiveGame.Seat> seats = new ArrayList<>(); Deck mine = load(deck); seats.add(new LiveGame.Seat("You", mine.getName(), line[0], mine));
        for (int i = 1; i < players; i++) { Deck o = load((deck + i + (int) (seed / 100)) % DECKS.length); seats.add(new LiveGame.Seat(OTHERS[i - 1], o.getName(), null, o)); }
        JsonObject r = LiveGame.play(null, seats, seed, null, GameType.Commander, TURNS, seconds, new Shortcuts.Options(false, false, 2, false), AiStyles.Setup.NONE, null);
        Thread.sleep(200);
        return "ended at turn " + r.get("turns") + (r.has("timedOut") ? ", stopped by the clock" : "") + (r.has("error") ? ", error " + r.get("error") : "");
    }
    static Deck load(int i) { return forge.deck.io.DeckSerializer.fromFile(LiveGame.precon(DECKS[i])); }

    /** Lands, then the commander, then any spell; instants wait for the last window before your own turn; attacks the player with the least life. */
    static final class Player extends ScriptPolicy {
        final Count c = new Count(); final Set<Integer> turns = new HashSet<>(); int turn = -1, actions, payments;
        final List<double[]> ai = new ArrayList<>(); int at = -1, gapTurn; long since, last, mine, gap; String who = "";
        Player() { super(List.of()); }
        synchronized Count finish() { c.games = 1; c.turns = turns.size(); return c; }

        @Override public synchronized JsonObject onMessage(JsonObject m) {
            long now = System.nanoTime(); JsonObject s = m.has("state") && m.get("state").isJsonObject() ? m.getAsJsonObject("state") : null;
            int t = m.has("turn") && m.get("turn").isJsonPrimitive() ? m.get("turn").getAsInt() : s != null && s.has("turn") ? s.get("turn").getAsInt() : at;
            if (last > 0 && now - last > gap) { gap = now - last; gapTurn = at; }
            if (t != at) { if (at > 0 && !who.isEmpty() && !who.equals("You")) ai.add(new double[]{at, (now - since - mine) / 1e9}); at = t; since = now; mine = 0; who = ""; }
            if (s != null) for (String k : new String[]{"activePlayer", "turnPlayer", "active"}) if (!str(s, k).isEmpty()) { who = str(s, k); break; }
            JsonObject r = super.onMessage(m); received().clear(); last = System.nanoTime(); mine += last - now;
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
        try { run("turnTimes"); System.out.println("PASS turnTimes"); } catch (Throwable e) { rc = 1; System.out.println("FAIL turnTimes: " + e); }
        System.out.flush(); Runtime.getRuntime().halt(rc);
    }
}
