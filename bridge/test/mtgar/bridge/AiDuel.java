// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.*;

import com.google.common.eventbus.Subscribe;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import forge.ai.ComputerUtilCard;
import forge.ai.SmartAi;
import forge.deck.Deck;
import forge.game.Game;
import forge.game.GameEntityView;
import forge.game.GameType;
import forge.game.card.Card;
import forge.game.event.*;
import forge.game.player.Player;
import forge.game.player.PlayerView;
import forge.game.zone.ZoneType;

/**
 * The old AI against the new one, at one four-player Commander table (precons only). ONE game at a time per process.
 *
 *   java -cp build;forge.jar mtgar.bridge.AiDuel <out.jsonl> <firstTable> <tables> <minutes> <pieces|none|all> [handicap life]
 *
 * Table t = four random precons and a seed, both from t alone. It is played twice, with the same seats and seed: in game a two
 * seats have the pieces under test ("new"), in game b the other two. So each deck and each seat is new once and old once.
 * pieces: a comma list of SmartAi names; every other piece is off for everybody, unless named in -Dduel.base (on for all).
 * none = both sides are the same AI: a and b must come out move for move the same (proves the test itself is fair).
 * handicap: the "new" seats start with that much less life (a check that the test sees a known disadvantage).
 * -Dduel.decks=folder: the .dck files of that folder (four or more) instead of the precons, for a piece that no precon has the
 * cards for: bridge/test/combo-decks for "plan".
 * Games already in the file are skipped, so a run can be stopped and taken up again. Read with tools/ai-duel.py.
 */
public class AiDuel {
    static final String[] NAMES = { "P1", "P2", "P3", "P4" };
    static final int[][] SPLITS = { { 0, 1 }, { 0, 2 }, { 0, 3 } };   // new seats in game a; game b = the other two

    static volatile Set<String> newSeats = Set.of(), pieces = Set.of(), base = Set.of();
    static volatile int handicap;
    static volatile Watch watch;

    public static void main(String[] args) throws Exception {
        Path out = Path.of(args[0]);
        int first = Integer.parseInt(args[1]), tables = Integer.parseInt(args[2]);
        long end = System.currentTimeMillis() + (long) (Double.parseDouble(args[3]) * 60_000);
        pieces = "none".equals(args[4]) ? Set.of() : new HashSet<>(List.of(args[4].split(",")));
        handicap = args.length > 5 ? Integer.parseInt(args[5]) : 0;
        String b = System.getProperty("duel.base", "");
        if (!b.isEmpty()) base = new HashSet<>(List.of(b.split(",")));
        boolean everybody = Boolean.getBoolean("duel.everybody");   // all four seats new (for speed and style, not for wins)
        int maxRounds = Integer.getInteger("duel.maxRounds", 40), maxSeconds = Integer.getInteger("duel.maxSeconds", 400);
        Set<String> done = new HashSet<>();
        if (Files.exists(out)) for (String l : Files.readAllLines(out)) if (l.startsWith("{")) {
            JsonObject o = JsonParser.parseString(l).getAsJsonObject();
            done.add(o.get("t").getAsInt() + o.get("g").getAsString());
        }
        LiveGame.initForge();
        SmartAi.test = (p, piece) -> {
            Watch w = watch;
            if (w != null) w.see(p.getGame());
            return base.contains(piece) || (newSeats.contains(p.getName()) && (pieces.contains(piece) || pieces.contains("all")));
        };
        List<String> precons = new ArrayList<>(DECKS.isEmpty() ? LiveGame.preconNames() : folder());
        if (precons.size() < 4) throw new IllegalArgumentException("four decks or more, not " + precons);
        Collections.sort(precons);
        try (PrintWriter w = new PrintWriter(Files.newBufferedWriter(out, StandardOpenOption.CREATE, StandardOpenOption.APPEND), true)) {
            for (int t = first; t < first + tables; t++) for (String g : everybody ? new String[] { "a" } : new String[] { "a", "b" }) {
                if (done.contains(t + g)) continue;
                if (System.currentTimeMillis() > end) { System.out.println("TIME UP at table " + t); System.exit(0); }
                while (freeMb() < Integer.getInteger("duel.freeMb", 4000)) {   // other work on this PC goes first
                    if (System.currentTimeMillis() > end) { System.out.println("TIME UP waiting for memory"); System.exit(0); }
                    System.gc();
                    Thread.sleep(15_000);
                }
                if (Files.exists(Path.of(args[0]).resolveSibling("STOP"))) { System.out.println("STOPPED at table " + t); System.exit(0); }
                w.println(one(t, g, everybody, precons, maxRounds, maxSeconds));
            }
        }
        System.out.println("ALL DONE");
        System.exit(0);
    }

    static final String DECKS = System.getProperty("duel.decks", "");

    static List<String> folder() {
        List<String> names = new ArrayList<>();
        String[] files = new java.io.File(DECKS).list((d, f) -> f.endsWith(".dck"));
        if (files != null) for (String f : files) names.add(f.substring(0, f.length() - 4));
        return names;
    }

    /** -Dduel.style=Hard: that AI style for all four seats. */
    static AiStyles.Setup setup() {
        String style = System.getProperty("duel.style", "");
        if (style.isEmpty()) return AiStyles.Setup.NONE;
        Map<String, String> all = new HashMap<>();
        for (String n : NAMES) all.put(n, style);
        return new AiStyles.Setup(all, 0, true);
    }

    static long freeMb() {
        return ((com.sun.management.OperatingSystemMXBean) java.lang.management.ManagementFactory.getOperatingSystemMXBean()).getFreeMemorySize() >> 20;
    }

    static JsonObject one(int t, String g, boolean everybody, List<String> precons, int maxRounds, int maxSeconds) {
        Random rnd = new Random(900_001L + 7919L * t);
        List<String> decks = new ArrayList<>();
        while (decks.size() < 4) { String d = precons.get(rnd.nextInt(precons.size())); if (!decks.contains(d)) decks.add(d); }
        int[] split = SPLITS[Math.floorMod(t, 3)];
        Set<String> seats = new TreeSet<>();
        for (int i = 0; i < 4; i++) if (everybody || (i == split[0] || i == split[1]) == "a".equals(g)) seats.add(NAMES[i]);
        newSeats = seats;
        JsonObject o = new JsonObject();
        o.addProperty("t", t);
        o.addProperty("g", g);
        o.addProperty("new", String.join(",", seats));
        o.addProperty("decks", String.join(" | ", decks));
        Watch w = watch = new Watch();
        long t0 = System.nanoTime();
        try {
            List<LiveGame.Seat> s = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                Deck d = forge.deck.io.DeckSerializer.fromFile(DECKS.isEmpty() ? LiveGame.precon(decks.get(i)) : new java.io.File(DECKS, decks.get(i) + ".dck"));
                s.add(LiveGame.Seat.ai(NAMES[i], d));
            }
            JsonObject r = LiveGame.play(null, s, 50_000L + t, null, GameType.Commander, maxRounds * 4, maxSeconds, Shortcuts.Options.OFF, setup());
            o.add("winner", r.get("winner"));
            o.add("turns", r.get("turns"));
            if (r.has("timedOut")) o.addProperty("timedOut", true);
            if (r.get("turnCapReached").getAsBoolean()) o.addProperty("cap", true);
            if (r.has("stoppedBy")) o.add("stoppedBy", r.get("stoppedBy"));
            JsonArray out = new JsonArray();
            for (JsonElement e : r.getAsJsonArray("eliminated")) {
                JsonObject el = e.getAsJsonObject();
                out.add(el.get("player").getAsString() + ":" + el.get("turn").getAsInt() + ":" + el.get("reason").getAsString());
            }
            o.add("out", out);
        } catch (Throwable e) {
            o.addProperty("error", String.valueOf(e));
        }
        o.addProperty("ms", (System.nanoTime() - t0) / 1_000_000);
        o.add("seats", w.json());
        watch = null;
        newSeats = Set.of();
        System.out.println(t + g + " winner " + o.get("winner") + " turns " + o.get("turns") + " " + o.get("ms") + " ms" + (o.has("error") ? " " + o.get("error") : ""));
        return o;
    }

    /** What each seat did in combat, from the game's own events. */
    public static final class Watch {
        private Game game;
        private final Map<String, long[]> n = new TreeMap<>();
        private long turnStart;
        private String turnOf;
        // attacks (declared), creatures sent, attacks at a player, ... at the player with the strongest board, ... at the weakest,
        // damage dealt to players in combat, damage taken in combat, own creatures lost in combat turns, turns, ms of own turns
        static final String[] WHAT = { "attacks", "sent", "atPlayer", "atStrongest", "atWeakest", "dealt", "taken", "blocks", "turns", "turnMs", "split" };

        synchronized void see(Game g) {
            if (game != null || g == null) return;
            game = g;
            for (Player p : g.getRegisteredPlayers()) {
                n.put(p.getName(), new long[WHAT.length]);
                if (handicap > 0 && newSeats.contains(p.getName())) p.setLife(Math.max(1, p.getLife() - handicap), null);
            }
            g.subscribeToEvents(this);
        }

        private Player of(PlayerView v) {
            if (v != null) for (Player p : game.getRegisteredPlayers()) if (p.getId() == v.getId()) return p;
            return null;
        }

        @Subscribe public void turn(GameEventTurnBegan e) {
            long now = System.nanoTime();
            if (turnOf != null) n.get(turnOf)[9] += (now - turnStart) / 1000;
            Player p = of(e.turnOwner());
            turnOf = p == null ? null : p.getName();
            turnStart = now;
            if (p != null) n.get(turnOf)[8]++;
        }

        @Subscribe public void attack(GameEventAttackersDeclared e) {
            Player a = of(e.player());
            if (a == null || e.attackersMap().isEmpty()) return;
            long[] c = n.get(a.getName());
            c[0]++;
            c[1] += e.attackersMap().size();
            if (e.attackersMap().keySet().size() > 1) c[10]++;
            List<Player> opps = new ArrayList<>(a.getOpponents());
            if (opps.size() < 2) return;
            Player strong = null, weak = null;
            int hi = Integer.MIN_VALUE, lo = Integer.MAX_VALUE;
            for (Player o : opps) {
                int v = board(o);
                if (v > hi) { hi = v; strong = o; }
                if (v < lo) { lo = v; weak = o; }
            }
            for (GameEntityView d : e.attackersMap().keySet()) if (d instanceof PlayerView pv) {
                Player at = of(pv);
                c[2]++;
                if (at == strong) c[3]++;
                if (at == weak) c[4]++;
            }
        }

        @Subscribe public void block(GameEventBlockersDeclared e) {
            Player d = of(e.defendingPlayer());
            if (d == null) return;
            int k = 0;
            for (var m : e.blockers().values()) k += m.values().size();
            n.get(d.getName())[7] += k;
        }

        @Subscribe public void damage(GameEventPlayerDamaged e) {
            if (!e.combat()) return;
            Player t = of(e.target());
            if (t != null) n.get(t.getName())[6] += e.amount();
            Card s = e.source() == null ? null : game.findByView(e.source());
            if (s != null && s.getController() != null && n.containsKey(s.getController().getName())) n.get(s.getController().getName())[5] += e.amount();
        }

        static int board(Player p) {
            int v = 0;
            for (Card c : p.getCardsIn(ZoneType.Battlefield)) {
                if (c.isCreature()) v += ComputerUtilCard.evaluateCreature(c) / 2;
                else if (!c.isLand()) v += 25 + c.getCMC() * 15;
            }
            return v;
        }

        JsonObject json() {
            JsonObject o = new JsonObject();
            for (var e : n.entrySet()) {
                JsonObject s = new JsonObject();
                for (int i = 0; i < WHAT.length; i++) s.addProperty(WHAT[i], i == 9 ? e.getValue()[i] / 1000 : e.getValue()[i]);
                o.add(e.getKey(), s);
            }
            return o;
        }
    }
}
