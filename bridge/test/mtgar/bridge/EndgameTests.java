// mtg-ar bridge tests. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.BoardsQaTests.Bot;
import static mtgar.bridge.BoardsQaTests.S;
import static mtgar.bridge.BoardsQaTests.concede;
import static mtgar.bridge.BoardsQaTests.count;
import static mtgar.bridge.BoardsQaTests.is;
import static mtgar.bridge.BoardsQaTests.many;
import static mtgar.bridge.BoardsQaTests.opt;
import static mtgar.bridge.BoardsQaTests.phase;
import static mtgar.bridge.BoardsQaTests.pick;
import static mtgar.bridge.BoardsQaTests.play;
import static mtgar.bridge.BoardsQaTests.player;
import static mtgar.bridge.BoardsQaTests.stackEmpty;
import static mtgar.bridge.BoardsQaTests.turn;
import static mtgar.bridge.LiveTests.check;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * 0.3.3 (E:\Proliferate-qa-out\reports\ai-endgame.md): how games end.
 *   endgameScute        56 Scute Swarms + Soul Warden, one land: all 56 triggers resolve and the turn goes on (was a silent draw)
 *   endgameNested       two waiting triggers that each set off 50+ Scute Swarms: the second wave is not counted on top of the first
 *   endgameBigPile      33 Zulaport Cutthroats die to a Wrath: all 1,089 triggers resolve (Forge ended the game at 1,000)
 *   endgameLoop         Polyraptor + Marauding Raptor, a real endless loop: a draw soon, with the reason, filed as a draw
 *   endgameLoopGrows    the same with Soul Warden, so the stack grows each round: still a draw, before the board gets big
 *   endgameLoopNobody   the same loop with only AI players (deck tests)
 *   endgameTogether     you and the last opponent die to one Earthquake: a draw in the record too; out on an earlier turn stays a loss
 *   endgameHow          Thassa's Oracle and Divine Intervention are named, an empty library reads right, a drain after combat is not "combat damage"
 *   endgameSoloWaits    away from a solo game: no time limit, the seat keeps its question; with friends: 3 minutes as before
 *   endgameAiOwnLands   the AI doesn't kill itself with its own lands (two Cities of Brass at 2 life), but still uses them when it can
 *   endgameAiArena      the AI doesn't cast Phyrexian Arena at 1 life, and does at 20
 *   endgamePileTimes    (named) how long bigger piles take: -Dendgame.piles=45,60,70
 */
final class EndgameTests {
    private EndgameTests() {}

    static final String[][] TESTS = {
        {"endgameScute", "always"}, {"endgameNested", "always"}, {"endgameBigPile", "always"}, {"endgameLoop", "always"},
        {"endgameLoopGrows", "always"}, {"endgameLoopNobody", "always"}, {"endgameTogether", "always"}, {"endgameHow", "always"},
        {"endgameSoloWaits", "always"}, {"endgameAiOwnLands", "always"}, {"endgameAiArena", "always"}, {"endgamePileTimes", "named"},
    };

    static void run(String name) throws Exception {
        switch (name) {
            case "endgameScute" -> scute();
            case "endgameNested" -> nested();
            case "endgameBigPile" -> bigPile(33);
            case "endgameLoop" -> loop(false);
            case "endgameLoopGrows" -> loop(true);
            case "endgameLoopNobody" -> loopNobody();
            case "endgameTogether" -> together();
            case "endgameHow" -> how();
            case "endgameSoloWaits" -> soloWaits();
            case "endgameAiOwnLands" -> aiOwnLands();
            case "endgameAiArena" -> aiArena();
            case "endgamePileTimes" -> { for (String n : System.getProperty("endgame.piles", "45,60,70").split(",")) bigPile(Integer.parseInt(n)); }
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }

    // ------------------------------------------------------------------ helpers

    static List<String> board(String... lines) {
        List<String> s = new ArrayList<>(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "p0library=" + many("Forest", 20),
                "p1library=" + many("Mountain", 20)));
        s.addAll(List.of(lines));
        return s;
    }

    /** Plays the option once at the first empty-stack priority, then concedes at the next turn (so the game goes on to there). */
    static Bot once(String option, boolean[] done) {
        Bot b = new Bot(d -> {
            if (!done[0] && is(d, "priority") && stackEmpty(d) && opt(d, option) >= 0) { done[0] = true; return pick(d, opt(d, option)); }
            if (done[0] && turn(d) >= 2 && is(d, "priority")) return concede();
            return null;
        });
        b.smartStops = true;
        b.measureEvery = 50;
        return b;
    }

    static JsonObject record(JsonObject result, String... names) {
        return ValuePack.buildRecord(List.of(names), Arrays.stream(names).map(n -> "Deck").toList(), JsonParser.parseString("{\"file\":\"A.txt\"}"),
                true, result, 1, null, false, 0);
    }

    static String str(JsonObject o, String k) { return ScriptPolicy.str(o, k); }

    /** The game went on past the pile of triggers to the concession on a later turn. */
    static void wentOn(JsonObject r) {
        check(!r.get("draw").getAsBoolean() && !r.has("stoppedBy") && !r.has("timedOut") && !r.has("drawReason"), "not a draw: " + r.get("drawReason") + " " + r.get("stoppedBy"));
        check(r.get("turns").getAsInt() >= 2 && "Opponent".equals(str(r, "winner")), "the game went on until you conceded: turn " + r.get("turns"));
    }

    // ------------------------------------------------------------------ finite piles of triggers

    static void scute() throws Exception {
        boolean[] played = { false };
        Bot you = once("Play Forest", played);
        JsonObject r = play(board("p0life=20", "p0hand=Forest", "p0battlefield=Soul Warden;" + many("Forest", 7) + ";" + many("Scute Swarm", 56),
                "p1life=20", "p1battlefield=Mountain"), 240, new S("You", you), new S("Opponent", null));
        JsonObject end = you.gameOver.getAsJsonObject("state");
        int swarms = count(end, "You", "battlefield", "Scute Swarm"), life = player(end, "You").get("life").getAsInt();
        System.out.println("  swarms=" + swarms + " life=" + life);
        check(played[0], "the land was played");
        wentOn(r);
        check(swarms == 112 && life == 76, "all 56 triggers made a copy and Soul Warden saw each: " + swarms + " swarms, life " + life);
    }

    /** Farhaven Elf's trigger happens twice (Panharmonicon); each land it finds sets off every Scute Swarm while the other one waits. */
    static void nested() throws Exception {
        boolean[] cast = { false };
        Bot inner = once("Cast Farhaven Elf", cast);
        Bot you = new Bot(d -> {
            if (is(d, "confirm") && opt(d, "Yes") >= 0) return pick(d, opt(d, "Yes"));
            if (!is(d, "priority") && opt(d, "Forest") >= 0 && !is(d, "payMana")) return pick(d, opt(d, "Forest"));
            return inner.brain.apply(d);
        });
        you.smartStops = true;
        you.measureEvery = 50;
        int n = 52;
        JsonObject r = play(board("p0life=20", "p0hand=Farhaven Elf", "p0battlefield=Panharmonicon;Soul Warden;" + many("Forest", 7) + ";" + many("Scute Swarm", n),
                "p1life=20", "p1battlefield=Mountain"), 400, new S("You", you), new S("Opponent", null));
        int swarms = count(you.gameOver.getAsJsonObject("state"), "You", "battlefield", "Scute Swarm");
        System.out.println("  swarms=" + swarms + " " + you.stats.kinds);
        check(cast[0], "Farhaven Elf was cast");
        wentOn(r);
        check(swarms == n * 4, "both lands set off every swarm: " + swarms);
    }

    /** n Zulaport Cutthroats die together: n x n drain triggers in one pile. */
    static void bigPile(int n) throws Exception {
        boolean[] cast = { false };
        Bot you = once("Cast Wrath of God", cast);
        long t0 = System.currentTimeMillis();
        JsonObject r = play(board("p0life=20", "p0hand=Wrath of God", "p0battlefield=" + many("Plains", 4) + ";" + many("Zulaport Cutthroat", n),
                "p1life=100000", "p1battlefield=Mountain"), 600, new S("You", you), new S("Opponent", null));
        JsonObject end = you.gameOver.getAsJsonObject("state");
        int opp = player(end, "Opponent").get("life").getAsInt(), life = player(end, "You").get("life").getAsInt();
        Runtime rt = Runtime.getRuntime();
        System.out.println("  " + n * n + " triggers: " + (System.currentTimeMillis() - t0) / 1000.0 + " s, opponent at " + opp + ", heap in use "
                + (rt.totalMemory() - rt.freeMemory()) / 1048576 + " MB; " + you.stats);
        check(cast[0], "Wrath of God was cast");
        wentOn(r);
        check(opp == 100000 - n * n && life == 20 + n * n, "every trigger resolved: opponent " + opp + ", you " + life);
    }

    // ------------------------------------------------------------------ real endless loops

    static void loop(boolean grows) throws Exception {
        boolean[] cast = { false };
        Bot you = once("Cast Polyraptor", cast);
        long t0 = System.currentTimeMillis();
        JsonObject r = play(board("p0life=20", "p0hand=Polyraptor", "p0battlefield=Marauding Raptor;" + (grows ? "Soul Warden;Essence Warden;" : "") + many("Forest", 8),
                "p1life=20", "p1battlefield=Mountain"), 240, new S("You", you), new S("Opponent", null));
        int raptors = count(you.gameOver.getAsJsonObject("state"), "You", "battlefield", "Polyraptor");
        JsonObject rec = record(r, "You", "Opponent");
        System.out.println("  raptors=" + raptors + " in " + (System.currentTimeMillis() - t0) + " ms, " + r.get("drawReason") + ", record " + rec.get("result") + " / " + rec.get("how"));
        check(cast[0], "Polyraptor was cast");
        check(r.get("draw").getAsBoolean() && r.get("winner").isJsonNull() && !r.has("timedOut"), "an endless loop is a draw: " + r.get("winner"));
        check(raptors > 20 && raptors <= 110, "stopped after about 50 rounds: " + raptors);
        check(str(r, "drawReason").contains("endless loop") && str(you.gameOver, "drawReason").contains("endless loop"), "the end screen is told why: " + r.get("drawReason"));
        check(r.getAsJsonArray("eliminated").isEmpty(), "nobody was knocked out: " + r.get("eliminated"));
        check("draw".equals(str(rec, "result")) && str(rec, "how").contains("endless loop"), "filed as a draw: " + rec.get("result") + " " + rec.get("how"));
    }

    static void loopNobody() throws Exception {
        List<LiveGame.Seat> seats = List.of(new LiveGame.Seat("A", "mono-green.dck", null), new LiveGame.Seat("B", "mono-red.dck", null));
        long t0 = System.currentTimeMillis();
        JsonObject r = LiveGame.play(LiveTests.decksDir(), seats, 42, board("p0life=20", "p0battlefield=Marauding Raptor;Forest", "p0putonstack=Polyraptor",
                "p1life=20", "p1battlefield=Mountain"), forge.game.GameType.Constructed, 0, 120);
        System.out.println("  draw=" + r.get("draw") + " " + r.get("drawReason") + " in " + (System.currentTimeMillis() - t0) + " ms");
        check(r.get("draw").getAsBoolean() && !r.has("timedOut") && str(r, "drawReason").contains("endless loop"), "a draw without anyone watching: " + r.get("drawReason"));
        check(r.get("turns").getAsInt() == 1, "on the turn it started: " + r.get("turns"));
    }

    // ------------------------------------------------------------------ records and the end screen

    static void together() throws Exception {
        for (String[] opps : new String[][] {{"Opponent"}, {"Alice", "Bob"}}) {
            JsonObject r = BoardsQaTests.quake(2, opps);
            List<String> names = new ArrayList<>(List.of("You"));
            names.addAll(List.of(opps));
            JsonObject rec = record(r, names.toArray(new String[0]));
            System.out.println("  " + r.get("eliminated") + " -> " + rec.get("result") + " / " + rec.get("how"));
            check(r.get("draw").getAsBoolean() && str(r, "drawReason").contains("same moment"), "a draw, and why: " + r.get("drawReason"));
            check("draw".equals(str(rec, "result")) && str(rec, "how").startsWith("Draw: everyone left"), "filed as a draw: " + rec);
        }
        // out first, the others die together later (even on the same turn): still your loss
        JsonObject later = JsonParser.parseString("{\"winner\":null,\"draw\":true,\"turns\":9,\"drawReason\":\"Everyone still in the game lost at the same moment.\",\"eliminated\":["
                + "{\"player\":\"You\",\"reason\":\"LifeReachedZero\",\"how\":\"combat damage\",\"turn\":9},"
                + "{\"player\":\"Alice\",\"reason\":\"LifeReachedZero\",\"how\":\"noncombat damage or life loss\",\"turn\":9,\"drew\":true},"
                + "{\"player\":\"Bob\",\"reason\":\"LifeReachedZero\",\"how\":\"noncombat damage or life loss\",\"turn\":9,\"drew\":true}]}").getAsJsonObject();
        check("loss".equals(str(record(later, "You", "Alice", "Bob"), "result")), "out before the draw = a loss");
        // left a game that the AIs were still playing: no made-up winner in the record
        JsonObject left = JsonParser.parseString("{\"winner\":\"Alice\",\"draw\":false,\"turns\":9,\"eliminated\":[{\"player\":\"You\",\"how\":\"conceded\",\"turn\":4}]}").getAsJsonObject();
        JsonObject rec = ValuePack.buildRecord(List.of("You", "Alice", "Bob"), List.of("a", "b", "c"), null, true, left, 1, null, true, 0);
        check("loss".equals(str(rec, "result")) && !rec.has("winner"), "left while others played on: a loss without a winner: " + rec);
        rec = ValuePack.buildRecord(List.of("You", "Alice", "Bob"), List.of("a", "b", "c"), null, true, left, 1, null, false, 0);
        check("Alice".equals(str(rec, "winner")), "played to the end: the winner is named: " + rec);
    }

    static String howOf(JsonObject r, String who) {
        for (JsonElement e : r.getAsJsonArray("eliminated")) if (who.equals(str(e.getAsJsonObject(), "player"))) return str(e.getAsJsonObject(), "how");
        return "";
    }

    static void how() throws Exception {
        // Thassa's Oracle, seen from both sides
        List<String> oracle = board("p0life=20", "p0hand=Thassa's Oracle", "p0battlefield=" + many("Island", 3), "p1life=20", "p1battlefield=Mountain");
        oracle.removeIf(l -> l.startsWith("p0library"));
        oracle.add("p0library=Island");
        boolean[] cast = { false };
        JsonObject r = play(oracle, 120, new S("You", once("Cast Thassa", cast)), new S("Opponent", null));
        JsonObject win = record(r, "You", "Opponent"), loss = record(r, "Opponent", "You");
        System.out.println("  oracle: " + r.get("wonBy") + " " + r.get("eliminated") + " win: " + win.get("how") + " loss: " + loss.get("how"));
        check("You".equals(str(r, "winner")) && "Thassa's Oracle".equals(str(r, "wonBy")), "the card that won is named: " + r.get("wonBy"));
        check("Won with Thassa's Oracle".equals(str(win, "how")), "winner's record: " + win.get("how"));
        check("loss".equals(str(loss, "result")) && str(loss, "how").startsWith("Lost to Thassa's Oracle"), "loser's record: " + loss.get("how"));

        // an empty library
        List<String> empty = board("p0life=20", "p0hand=Divination", "p0battlefield=" + many("Island", 3), "p1life=20", "p1battlefield=Mountain");
        empty.removeIf(l -> l.startsWith("p0library"));
        empty.add("p0library=Island");
        r = play(empty, 120, new S("You", once("Cast Divination", new boolean[1])), new S("Opponent", null));
        loss = record(r, "You", "Opponent");
        win = record(r, "Opponent", "You");
        System.out.println("  decked: " + loss.get("how") + " / " + win.get("how"));
        check(str(loss, "how").startsWith("Lost by drawing from an empty library (turn 1)"), "decked, in words: " + loss.get("how"));
        check("Won: the last rival drew from an empty library".equals(str(win, "how")), "and for the winner: " + win.get("how"));

        // a card that makes the game a draw is named, and it is not called an endless loop
        List<String> divine = board("p0life=20", "p0battlefield=Divine Intervention|Counters:INTERVENTION=1", "p1life=20", "p1battlefield=Mountain");
        divine.set(0, "turn=2");
        divine.set(1, "activeplayer=p1");
        r = play(divine, 60, new S("You", new Bot(d -> turn(d) >= 4 ? concede() : null)), new S("Opponent", null));
        System.out.println("  divine: " + r.get("drawReason"));
        check(r.get("draw").getAsBoolean() && "Divine Intervention made the game a draw.".equals(str(r, "drawReason"))
                && "draw".equals(str(record(r, "You", "Opponent"), "result")), "the card that drew the game: " + r.get("drawReason"));

        // 2 combat damage, then a drain for the rest: the drain did it. And plain combat damage still says so.
        for (int life : new int[] { 4, 2 }) {
            List<String> gary = board("p0life=" + life, "p0battlefield=Forest", "p1life=20", "p1hand=Gray Merchant of Asphodel", "p1battlefield=Grizzly Bears;" + many("Swamp", 5));
            gary.set(0, "turn=2");
            gary.set(1, "activeplayer=p1");
            Bot opp = new Bot(d -> is(d, "priority") && phase(d).equals("MAIN2") && opt(d, "Cast Gray") >= 0 ? pick(d, opt(d, "Cast Gray")) : null) {
                @Override
                public synchronized JsonObject onMessage(JsonObject m) {
                    if ("decision".equals(str(m, "type")) && is(m, "attack")) return pick(m, 0);   // Grizzly Bears attacks
                    return super.onMessage(m);
                }
            };
            r = play(gary, 60, new S("You", new Bot(d -> null)), new S("Opponent", opp));
            System.out.println("  at " + life + " life: " + r.get("eliminated"));
            check(r.get("turns").getAsInt() == 2, "on that turn: " + r.get("turns"));
            check((life == 4 ? "noncombat damage or life loss" : "combat damage").equals(howOf(r, "You")), "how you lost at " + life + ": " + howOf(r, "You"));
        }
    }

    // ------------------------------------------------------------------ away from the table

    static long graceMs(AppServer app) throws Exception {
        java.lang.reflect.Field g = AppServer.class.getDeclaredField("game");
        g.setAccessible(true);
        Object session = g.get(app);
        java.lang.reflect.Field w = session.getClass().getDeclaredField("ws");
        w.setAccessible(true);
        java.lang.reflect.Field ms = WebSocketServer.class.getDeclaredField("graceMillis");
        ms.setAccessible(true);
        return ms.getLong(w.get(session));
    }

    static void soloWaits() throws Exception {
        Path tmp = Files.createTempDirectory("endgame-away");
        Path decks = tmp.resolve("my-decks");
        Files.createDirectories(decks);
        Files.copy(LiveTests.bridge.resolve("../my-decks/example-mutant-menace.txt"), decks.resolve("example.txt"));
        AppServer app = new AppServer(decks.toFile(), LiveTests.bridge.resolve("web"), OnlineTests.freePort());
        app.prefs = null;
        app.value.setRecords(null);
        WebSocketClientChannel table = null;
        try {
            JsonObject ok = app.start(OnlineTests.obj("{'format':'commander','you':{'deck':{'file':'example.txt'}},'opponents':[{'name':'Ashling','deck':{'random':true}}],'seed':5}"));
            check(ok.get("ok").getAsBoolean(), "a solo game started: " + ok);
            table = new WebSocketClientChannel(str(ok, "ws"), 1);
            String token = null;
            JsonObject open = null, m;
            while (open == null && (m = LiveTests.heard(table)) != null) {
                if ("welcome".equals(str(m, "type"))) token = str(m, "token");
                if ("decision".equals(str(m, "type"))) open = m;
            }
            check(open != null && token != null, "the first question arrived");
            table.abort();   // left the table
            check(graceMs(app) > 365L * 24 * 3600 * 1000, "a solo game has no time limit (it was 5 minutes): " + graceMs(app) + " ms");
            // move the moment you left a month back: the seat must still be waiting
            java.lang.reflect.Field g = AppServer.class.getDeclaredField("game");
            g.setAccessible(true);
            java.lang.reflect.Field w = g.get(app).getClass().getDeclaredField("ws");
            w.setAccessible(true);
            Thread.sleep(700);
            check(leftAgo((WebSocketServer) w.get(g.get(app)), 30L * 24 * 3600 * 1000), "the seat is waiting for you to come back");
            Thread.sleep(1500);
            JsonObject st = app.status();
            check(st.get("running").getAsBoolean() && !st.getAsJsonObject("you").get("out").getAsBoolean(), "still your game after a month away: " + st.get("you"));
            table = new WebSocketClientChannel(str(ok, "ws"), null, token);
            JsonObject back = null;
            while (back == null && (m = LiveTests.heard(table)) != null) if ("decision".equals(str(m, "type"))) back = m;
            check(back != null && back.get("seq").equals(open.get("seq")), "the same question is waiting when you come back");
            table.close();
            app.stop("test: next game");

            // with a friend in the game the 3 minutes stay
            forge.deck.Deck d = forge.deck.io.DeckSerializer.fromFile(LiveGame.precon(LiveGame.preconNames().get(0)));
            JsonObject on = app.startOnline(List.of("Hana", "Gus"), List.of(d, d), Arrays.asList(null, "friend-token"), true, false, 2);
            check(on.get("ok").getAsBoolean(), "a game with a friend started: " + on);
            check(graceMs(app) == OnlineHost.GRACE_SECONDS * 1000, "a game with friends keeps its limit: " + graceMs(app) + " ms");
        } finally {
            if (table != null) table.close();
            app.stop("test over");
        }
    }

    /** Sets "disconnected at" of every seat that is away back by ms; false when none is away. */
    static boolean leftAgo(WebSocketServer s, long ms) throws Exception {
        for (java.lang.reflect.Field f : WebSocketServer.class.getDeclaredFields()) {
            f.setAccessible(true);
            Object v = f.get(s);
            Iterable<?> seats = v instanceof java.util.Map<?, ?> map ? map.values() : v instanceof Iterable<?> it ? it : null;
            if (seats == null) continue;
            for (Object seat : seats) {
                java.lang.reflect.Field at;
                try { at = seat.getClass().getDeclaredField("disconnectedAt"); } catch (NoSuchFieldException e) { continue; }
                at.setAccessible(true);
                if (at.getLong(seat) == 0) continue;
                at.setLong(seat, at.getLong(seat) - ms);
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ the AI and its own life

    /** One AI turn; returns the names of the spells it cast. */
    static String aiCasts(boolean mustLive, String... lines) throws Exception {
        List<String> s = board("p0life=30", "p0battlefield=Island");
        s.set(0, "turn=2");
        s.set(1, "activeplayer=p1");
        s.addAll(List.of(lines));
        Bot you = new Bot(d -> turn(d) >= 3 && is(d, "priority") ? concede() : null);
        JsonObject r = play(s, 120, new S("You", you), new S("Opponent", null));
        if (mustLive) check("Opponent".equals(str(r, "winner")), "the AI is alive after its turn: " + r.get("eliminated"));
        return r.getAsJsonObject("cast").toString();
    }

    static void aiOwnLands() throws Exception {
        String c = aiCasts(true, "p1life=2", "p1hand=Hill Giant;Mind Stone", "p1battlefield=Ancient Tomb;City of Brass;City of Brass");
        check(!c.contains("Mind Stone"), "2 life, two Cities of Brass and Ancient Tomb: nothing to cast safely: " + c);
        c = aiCasts(true, "p1life=2", "p1hand=Mind Stone", "p1battlefield=City of Brass;City of Brass;Mountain");
        check(c.contains("Mind Stone"), "2 life with a Mountain beside the Cities: cast with one City at most: " + c);
        c = aiCasts(true, "p1life=3", "p1hand=Mind Stone", "p1battlefield=City of Brass;City of Brass");
        check(c.contains("Mind Stone"), "3 life: two Cities are fine: " + c);
        c = aiCasts(true, "p1life=3", "p1hand=Manalith", "p1battlefield=Ancient Tomb;City of Brass");
        check(!c.contains("Manalith"), "3 life: Ancient Tomb's 2 and City of Brass's 1 would kill it: " + c);
        c = aiCasts(true, "p1life=12", "p1hand=Manalith", "p1battlefield=Ancient Tomb;City of Brass");
        check(c.contains("Manalith"), "12 life: it can: " + c);
    }

    static void aiArena() throws Exception {
        String swamps = "p1battlefield=" + many("Swamp", 6);
        String c = aiCasts(true, "p1life=1", "p1hand=Phyrexian Arena", swamps);
        check(!c.contains("Phyrexian Arena"), "at 1 life Phyrexian Arena would kill it: " + c);
        c = aiCasts(true, "p1life=20", "p1hand=Phyrexian Arena", swamps);
        check(c.contains("Phyrexian Arena"), "at 20 life it is cast: " + c);
        c = aiCasts(true, "p1life=1", "p1hand=Glint-Sleeve Siphoner", swamps);
        check(c.contains("Glint-Sleeve Siphoner"), "a loss of life it can choose not to pay for doesn't stop it: " + c);
    }
}
