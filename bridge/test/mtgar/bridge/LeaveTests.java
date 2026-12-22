// Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import com.google.gson.JsonObject;

import forge.game.player.Player;
import forge.game.spellability.SpellAbility;

/**
 * 0.3.3 (E-1): a player concedes or loses the connection while the game asks something, and the others play on (or the game is
 * over). Each game has its own time limit: a game thread that hangs is a failure after LIMIT_MS, never a hanging test.
 *   leaveOptional   "Cancel choosing?" (Slaughter the Strong, Destined Confrontation cast by an opponent, Battle for Bretagard)
 *   leaveKinds      a second payment (City of Brass), one of each, a mode, a clone, a mulligan-free sample with 4, 2 and teams
 *   leaveDice       the die-roll questions of Night Shift of the Living Dead
 *   leaveMulligan   the starting player leaves at the mulligan with four players
 *   leaveToss       ... or at "who starts?"
 *   leavePlayOn     another person really plays on after you left, and a new game starts normally afterwards
 *   leaveTurnOrder  Order of Succession; Odric's "you choose the blocks": loops through the turn order without a question
 *   leaveUnknown    an effect nobody knows that asks for ever: stopped by the general limit, the others play on
 *   leaveSecret     ... while it asks about a face-down exiled card, or for a player you control: both are put right again
 *   leaveBack       a lost connection: back in time = the same question; back later = no question, the board of a player who is out
 *                   (the same once the game is over); you conceded before the friend's time ran out: back, the friend has won.
 *                   Whoever is back after the end gets the result once per visit, and none once a rematch has begun
 *   leaveBackEdge   ... and back just as the time runs out: always exactly one of the two
 *   leaveStuck      ... and one that asks nothing: the watchdog stops the game, without a word about an AI and not as your draw
 *   leaveOther      the other person leaves: who stays is asked nothing more once the game is over
 *   leaveCompanion  leaving at the very first question, before a card is dealt
 *   leaveRematch    nothing a friend said in the last game counts in the rematch, and one who is gone doesn't hold it up
 *   leaveMeanwhile  you concede, leave or stop the game while another person is asked: out at once, not at your own next question
 *   subgameBack     Shahrazad: after the subgame, lost, won, drawn or conceded, you are asked in the main game again (SG-1)
 *   leaveBusy       the game is over but its thread stays busy: the result comes anyway
 *   concedeOnAiTurn you concede while an AI thinks (main phase, attack, end step), against one and three, and in the whole app
 *   concedeMidStackFour  ... with your own spell, or one aimed at you, on the stack; the others play on
 *   diceDecline     nobody leaves: "Pay 1 life?" answered No (one card, two cards), and 1 life with two Night Shifts
 */
final class LeaveTests {
    private LeaveTests() {}

    /** Measuring leaveStuck: LEAVE_WAITS = 1 (as it is), 2 (its times doubled) or real (the app's own 120 and 180 s). */
    private static final String WAITS = System.getenv("LEAVE_WAITS") == null ? "1" : System.getenv("LEAVE_WAITS");
    private static final boolean REAL_WAITS = "real".equals(WAITS);
    private static final int WAIT_X = REAL_WAITS ? 1 : Integer.parseInt(WAITS);
    private static final long LIMIT_MS = REAL_WAITS ? 400000 : 20000, MAX_MS = REAL_WAITS ? 400000 : 90000;
    private static final Formats.Spec TEAM = new Formats.Spec("constructed", "team", 0, "random", "random");

    /** One game. seats: 4, 2, or 0 = Team battle. */
    private static final class Case {
        final String what;
        final int seats;
        List<String> board;
        Formats.Spec spec = Formats.Spec.CONSTRUCTED;
        final List<String> stops = java.util.Collections.synchronizedList(new ArrayList<>());   // the bridge's "[game] ..." lines: what was stopped
        final StringBuilder pace = new StringBuilder();        // when each turn began
        Function<JsonObject, JsonObject> play = d -> null;     // your answers before you leave (null = the default answer)
        Function<JsonObject, Boolean> leaveAt = d -> false;
        String way = "concede";                                // concede, gone, cancel (concede with a Cancel right behind it), or stop (as the app does when you start another game)
        Runnable stop = () -> { };
        Runnable leave;                                        // leave now, while another person is asked (from that person's answers)
        volatile long leftAt;
        volatile int leftTurn;                                 // the turn you left on (0: before the first one)
        Function<JsonObject, JsonObject> rival;                // the second player's answers, null = the AI
        Function<Channel, Channel> wrap = c -> c, rivalWrap = c -> c;
        int maxTurns = 5;                                      // enough to see that the others play on
        long seed = 7;

        String at;
        int askedAfter, asked;
        final List<String> questions = new ArrayList<>();
        final List<String> notices = java.util.Collections.synchronizedList(new ArrayList<>());
        volatile List<String> during;                          // the notices up to the end of a long effect (null: look at the whole game)
        String expect = null;                                  // part of the question you must have left at (null: any but the toss and the opening hand)
        forge.deck.Deck deck;                                  // yours, null = mono-green.dck
        final java.util.concurrent.atomic.AtomicLong moves = new java.util.concurrent.atomic.AtomicLong();   // steps, priorities, resolutions so far
        JsonObject result;
        Runnable onResult = () -> { };
        boolean rematch = false;                               // right after the result: another game on the same connection
        JsonObject second;
        volatile forge.game.Game game;
        Throwable error;
        boolean hung;
        long ms;

        Case(String what, int seats, String... lines) {
            this.what = (seats == 0 ? "Team battle, " : seats == 4 ? "four players, " : "two players, ") + what;
            this.seats = seats;
            board = new ArrayList<>(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true"));
            for (int i = 0; i < (seats == 2 ? 2 : 4); i++) {
                board.add("p" + i + "life=30");
                board.add("p" + i + "hand=");
                board.add("p" + i + "battlefield=" + (i == 0 ? "Forest" : "Hill Giant"));
                board.add("p" + i + "library=Forest;Forest;Forest;Forest;Forest;Forest;Forest;Forest");
            }
            for (String l : lines) {
                String k = l.substring(0, l.indexOf('=') + 1);
                board.removeIf(x -> x.startsWith(k));
                board.add(l);
            }
        }

        Case run() throws Exception {
            QueueChannel[] pair = QueueChannel.pair();
            try { return run(pair); }
            finally { pair[0].close(); }   // your player goes home: it waited ten more minutes for a message, and held this case and its game
        }

        private Case run(QueueChannel[] pair) throws Exception {
            BoardsQaTests.Bot you = new BoardsQaTests.Bot(d -> play.apply(d));
            Channel[] mine = { null };
            Runnable leaving = () -> {
                leftAt = System.currentTimeMillis();
                Decider d = Decider.forChannel(mine[0]);
                leftTurn = d == null || d.game() == null ? 0 : d.game().getPhaseHandler().getTurn();
            };
            leave = () -> {
                at = "while somebody else is asked";
                leaving.run();
                if (way.equals("stop")) stop.run();
                else if (way.equals("gone")) for (int i = 0; i < 1000; i++) pair[1].close();
                else pair[1].send(BoardsQaTests.concede());
            };
            Thread client = new Thread(() -> {
                JsonObject m;
                while ((m = pair[1].receive()) != null) {
                    if ("notice".equals(ScriptPolicy.str(m, "type"))) notices.add(ScriptPolicy.str(m, "text"));
                    if (!"decision".equals(ScriptPolicy.str(m, "type"))) { if (at == null) you.onMessage(m); continue; }
                    if (at != null) { askedAfter++; continue; }
                    asked++;
                    questions.add(ScriptPolicy.str(m, "kind") + ": " + ScriptPolicy.str(m, "prompt").replace("\n", " "));
                    if (leaveAt.apply(m)) {
                        at = questions.get(questions.size() - 1);
                        leaving.run();
                        if (way.equals("stop")) stop.run();
                        else if (way.equals("gone")) for (int i = 0; i < 1000; i++) pair[1].close();
                        else pair[1].send(BoardsQaTests.concede());
                        if (way.equals("cancel")) pair[1].send(BoardsQaTests.pick(m, Math.max(0, BoardsQaTests.opt(m, "Cancel"))));
                        continue;
                    }
                    JsonObject r = you.onMessage(m);
                    if (r != null) pair[1].send(r);
                }
            }, "leave-you");
            client.setDaemon(true);
            client.start();
            String[] names = { "You", seats == 0 ? "Ally" : "Ashling", seats == 0 ? "Rival1" : "Brannoc", seats == 0 ? "Rival2" : "Corvina" };
            List<LiveGame.Seat> ss = new ArrayList<>();
            for (int i = 0; i < (seats == 2 ? 2 : 4); i++) {
                forge.deck.Deck d = forge.deck.io.DeckSerializer.fromFile(LiveGame.deckFile(LiveTests.decksDir(), i % 2 == 0 ? "mono-green.dck" : "mono-red.dck"));
                Channel ch = i == 0 ? mine[0] = wrap.apply(pair[0]) : i == (seats == 0 ? 2 : 1) && rival != null ? rivalWrap.apply(LiveTests.connect(new BoardsQaTests.Bot(rival))) : null;
                if (deck != null && (i == 0 || spec != Formats.Spec.CONSTRUCTED)) d = deck;
                ss.add(new LiveGame.Seat(names[i], d.getName(), ch, d));
            }
            java.io.PrintStream err = System.err;
            System.setErr(new java.io.PrintStream(err, true) {
                @Override public void println(String s) { if (s != null && s.startsWith("[game]")) stops.add(s); super.println(s); }
            });
            java.util.Set<Long> before = new java.util.HashSet<>();
            for (Thread t : Thread.getAllStackTraces().keySet()) before.add(t.getId());
            Thread g = new Thread(() -> {
                try {
                    result = LiveGame.play(".", ss, seed, board, spec.baseType(), maxTurns, 0, Shortcuts.Options.OFF, AiStyles.Setup.NONE, seats == 0 ? TEAM : spec);
                } catch (Throwable e) { error = e; }
            }, "leave-game");
            g.setDaemon(true);
            long t0 = System.currentTimeMillis();
            g.start();
            // hangs = no step, priority or resolution for LIMIT_MS (an AI may be slow on a busy PC, but it moves on), or MAX_MS in all
            forge.game.Game watched = null;
            long last = -1, since = t0;
            int turn = -1;
            while (g.isAlive() && System.currentTimeMillis() - since < LIMIT_MS && System.currentTimeMillis() - t0 < MAX_MS) {
                g.join(100);
                Decider d = Decider.forChannel(mine[0]);
                if (watched == null && d != null && d.game() != null) (watched = game = d.game()).subscribeToEvents(new Object() {
                    @com.google.common.eventbus.Subscribe public void on(forge.game.event.GameEventPlayerPriority e) { moves.incrementAndGet(); }
                    @com.google.common.eventbus.Subscribe public void on(forge.game.event.GameEventTurnPhase e) { moves.incrementAndGet(); }
                    @com.google.common.eventbus.Subscribe public void on(forge.game.event.GameEventSpellResolved e) { moves.incrementAndGet(); }
                });
                int now = watched == null ? -1 : watched.getPhaseHandler().getTurn();
                if (now != turn) pace.append(pace.length() == 0 ? "" : ", ").append(turn = now).append(" at ").append((System.currentTimeMillis() - t0) / 100 / 10.0).append(" s");
                if (moves.get() != last) { last = moves.get(); since = System.currentTimeMillis(); }
            }
            boolean moving = g.isAlive() && System.currentTimeMillis() - since < LIMIT_MS;
            ms = System.currentTimeMillis() - t0;
            onResult.run();
            if (rematch && result != null) {
                String left = at;
                at = null;
                Thread g2 = new Thread(() -> {
                    try { second = LiveGame.play(".", ss, seed, board, spec.baseType(), maxTurns, 0, Shortcuts.Options.OFF, AiStyles.Setup.NONE, spec); }
                    catch (Throwable e) { error = e; }
                }, "leave-rematch");
                g2.setDaemon(true);
                g2.start();
                g2.join(30000);
                at = left;
            }
            Thread.sleep(150);
            for (Map.Entry<Thread, StackTraceElement[]> e : Thread.getAllStackTraces().entrySet()) {
                Thread t = e.getKey();
                if (before.contains(t.getId()) || !t.getName().startsWith("Game-live") || !t.isAlive()) continue;
                hung = true;
                System.out.println("  " + what + ": THE GAME'S THREAD STILL RUNS (" + t.getState() + ")");
                for (int i = 0; i < Math.min(14, e.getValue().length); i++) System.out.println("      " + e.getValue()[i]);
                t.stop();   // it would take a processor core from the games after it
            }
            hung |= g.isAlive();
            System.setErr(err);
            if (hung) System.out.println("      turn " + (watched == null ? "?" : watched.getPhaseHandler().getTurn()) + ", " + moves + " moves, " + (moving ? "STILL MOVING after " + MAX_MS / 1000 + " s" : "no move for " + LIMIT_MS / 1000 + " s"));
            System.out.println("  " + what + " [" + way + "]: left at [" + at + "], " + (hung ? "HUNG" : error != null ? "FAILED " + error : "winner " + result.get("winner") + ", turn " + result.get("turns") + " (left on " + leftTurn + "), out " + result.get("eliminated"))
                    + ", asked after leaving " + askedAfter + ", " + ms + " ms" + (seats == 4 ? "; turns: " + pace : "") + (stops.isEmpty() ? "" : "; " + stops));
            return this;
        }

        /** Both notices about an AI: "An AI player is taking a long time", "The AI has a lot to work out" (F-5). */
        static boolean blamed(List<String> said) { return said.toString().contains("AI player") || said.toString().contains("The AI has a lot"); }

        /** What is wrong after a player left, or null. */
        String wrong() {
            if (at == null) return what + ": never got to the question, asked " + questions;
            if (expect != null ? !at.toLowerCase().contains(expect.toLowerCase()) : toss(at) || at.startsWith("mulligan"))
                return what + ": left at another question: " + at;
            if (hung) return what + ": the game never ends";
            if (error != null) return what + ": " + error;
            if (way.equals("stop")) return null;   // the app shows and files nothing for a game you left: it only has to end
            if (!result.get("eliminated").toString().contains("\"player\":\"You\",\"reason\":\"Conceded\"")) return what + ": you are not listed as conceded: " + result.get("eliminated");
            String w = result.get("winner").isJsonNull() ? "nobody" : result.get("winner").getAsString();
            if (w.equals("You") || w.equals("Ally")) return what + ": you left, and the winner is " + w;
            if (askedAfter > 0) return what + ": you were asked " + askedAfter + " more questions after leaving";
            if (result.has("stoppedBy")) return what + ": stopped by the watchdog: " + result.get("stoppedBy");
            if (blamed(during != null ? during : notices)) return what + ": an AI player was blamed: " + (during != null ? during : notices);
            int turn = result.get("turns").getAsInt();
            if (seats == 4 && turn < Math.max(3, leftTurn + 1)) return what + ": you left on turn " + leftTurn + " and the others did not play on (turn " + turn + ")";
            if (seats != 4 && turn > Math.max(1, leftTurn)) return what + ": you left on turn " + leftTurn + " and the game went on to turn " + turn;
            if (seats == 0 && !w.startsWith("Rival") || seats == 2 && !w.equals("Ashling")) return what + ": the winner is " + w;
            return null;
        }
    }

    private static void all(List<Case> cases) throws Exception {
        List<String> bad = new ArrayList<>();
        int hung = 0;
        for (Case c : cases) {
            if (hung >= 3) { bad.add("stopped after three games that never ended"); break; }
            String w = c.run().wrong();
            if (c.hung) hung++;
            if (w != null) bad.add(w);
        }
        LiveTests.check(bad.isEmpty(), String.join("\n    ", bad));
    }

    private static JsonObject cast(JsonObject d, String option) {
        int id = BoardsQaTests.is(d, "priority") ? BoardsQaTests.opt(d, option) : -1;
        return id < 0 ? null : BoardsQaTests.pick(d, id);
    }

    /** Leave at the nth question that is not one of the usual ones (priority, mana, attack, block). */
    private static Function<JsonObject, Boolean> nth(int n) {
        int[] seen = { 0 };
        return d -> !toss(ScriptPolicy.str(d, "prompt")) && !List.of("priority", "payMana", "attack", "block", "mulligan").contains(ScriptPolicy.str(d, "kind")) && ++seen[0] == n;
    }

    /** "You have won the coin toss": play or draw (two players), "Who would you like to start this game?" (more). */
    private static boolean toss(String question) { return question.contains("coin toss") || question.contains("start this game"); }

    private static Case casting(String card, String option, int seats, int n, String... lines) {
        List<String> l = new ArrayList<>(List.of(lines));
        l.add("p0hand=" + card);
        Case c = new Case(card + ", question " + n, seats, l.toArray(new String[0]));
        c.play = d -> cast(d, option);
        c.leaveAt = nth(n);
        if (List.of("Slaughter the Strong", "Izzet Charm", "Selective Adaptation", "Demonic Tutor", "Clone").contains(card)) c.expect = card;
        else if (card.equals("Adorable Kitten")) c.expect = n == 1 ? "roll to modify" : lines[0].indexOf("Night Shift") == lines[0].lastIndexOf("Night Shift") ? "pay 1 life" : "modify die result";
        else if (card.equals("Order of Succession")) c.expect = n == 1 ? "choose a direction" : card;
        return c;
    }

    static void leaveOptional() throws Exception {
        List<Case> cs = new ArrayList<>();
        String bears = "Grizzly Bears;Grizzly Bears;Grizzly Bears";
        for (int seats : new int[] { 4, 2, 0 }) for (int n : new int[] { 1, 2 })
            cs.add(casting("Slaughter the Strong", "Cast Slaughter the Strong", seats, n, "p0battlefield=Plains;Plains;Plains;" + bears));
        Case gone = casting("Slaughter the Strong", "Cast Slaughter the Strong", 4, 1, "p0battlefield=Plains;Plains;Plains;" + bears);
        gone.way = "gone";
        cs.add(gone);
        for (int seats : new int[] { 4, 2, 0 }) {   // an opponent's spell asks you
            String opp = seats == 0 ? "p2" : "p1";
            Case c = new Case("an opponent's Destined Confrontation", seats, "activeplayer=" + opp, "p0battlefield=" + bears, opp + "hand=Destined Confrontation", opp + "battlefield=Hill Giant;Plains;Plains;Plains;Plains");
            c.rival = d -> cast(d, "Cast Destined Confrontation");
            c.expect = "Destined Confrontation";
            c.leaveAt = nth(1);
            cs.add(c);
        }
        for (int seats : new int[] { 4, 2 }) {
            Case c = new Case("Battle for Bretagard, chapter 3", seats, "activephase=UPKEEP", "p0battlefield=Battle for Bretagard|Counters:LORE=2;T:w_1_1_human_warrior;Forest");
            c.leaveAt = nth(1);
            cs.add(c);
        }
        all(cs);
    }

    static void leaveKinds() throws Exception {
        List<Case> cs = new ArrayList<>();
        for (int seats : new int[] { 4, 2, 0 }) {
            for (String way : new String[] { "concede", "cancel" }) {
                Case city = new Case("City of Brass tapped, the second payment", seats, "p0hand=Grizzly Bears", "p0battlefield=City of Brass;Forest");
                int[] pays = { 0 };
                city.play = d -> BoardsQaTests.is(d, "payMana") && BoardsQaTests.opt(d, "City of Brass") >= 0 ? BoardsQaTests.pick(d, BoardsQaTests.opt(d, "City of Brass")) : cast(d, "Cast Grizzly Bears");
                city.leaveAt = d -> BoardsQaTests.is(d, "payMana") && ++pays[0] == 2;
                city.way = way;
                city.expect = "Pay Mana Cost";
                cs.add(city);
            }
            cs.add(casting("Izzet Charm", "Cast Izzet Charm", seats, 1, "p0battlefield=Island;Mountain"));
            cs.add(casting("Clone", "Cast Clone", seats, 2, "p0battlefield=Island;Island;Island;Island;Grizzly Bears"));
            cs.add(casting("Selective Adaptation", "Cast Selective Adaptation", seats, 1, "p0battlefield=Forest;Forest;Forest;Forest;Forest;Forest",
                    "p0library=Serra Angel;Typhoid Rats;White Knight;Raging Goblin;Giant Spider;Forest;Forest;Forest;Forest"));
        }
        Case tutor = casting("Demonic Tutor", "Cast Demonic Tutor", 4, 1, "p0battlefield=Swamp;Swamp");
        tutor.way = "gone";
        cs.add(tutor);
        all(cs);
    }

    static void leaveDice() throws Exception {
        List<Case> cs = new ArrayList<>();
        for (int seats : new int[] { 4, 2, 0 }) for (int n : new int[] { 1, 2 })
            cs.add(casting("Adorable Kitten", "Cast Adorable Kitten", seats, n, "p0battlefield=Plains;Night Shift of the Living Dead"));
        cs.add(casting("Adorable Kitten", "Cast Adorable Kitten", 4, 2, "p0battlefield=Plains;Night Shift of the Living Dead;Night Shift of the Living Dead"));
        for (Case c : cs) c.play = d -> { JsonObject r = cast(d, "Cast Adorable Kitten"); return r != null || !BoardsQaTests.is(d, "choose") ? r : BoardsQaTests.pick(d, 0); };
        all(cs);
    }

    private static boolean payLife(String question) { return question.toLowerCase().contains("pay 1 life"); }

    /** Nobody leaves. {game, how often "Pay 1 life?" was asked} */
    private static Case dice(String what, int nightShifts, int life, int yes) throws Exception {
        Case c = new Case(what, 2, "p0hand=Adorable Kitten", "p0life=" + life, "p0battlefield=Plains" + ";Night Shift of the Living Dead".repeat(nightShifts));
        int[] pays = { 0 };
        boolean[] did = { false };
        c.play = d -> {
            JsonObject r = did[0] ? null : cast(d, "Cast Adorable Kitten");
            if (r != null) { did[0] = true; return r; }
            if (payLife(ScriptPolicy.str(d, "prompt"))) return BoardsQaTests.pick(d, pays[0]++ < yes ? 0 : 1);
            return List.of("choose", "select").contains(ScriptPolicy.str(d, "kind")) ? BoardsQaTests.pick(d, 0) : null;
        };
        // the die is done with once you are asked for something after the Kitten resolved: then you leave, so the game ends
        c.leaveAt = d -> did[0] && BoardsQaTests.is(d, "priority") && BoardsQaTests.stackEmpty(d) && c.questions.stream().anyMatch(LeaveTests::payLife) || c.asked > 60;
        c.run();
        System.out.println("      asked: " + c.questions);
        return c;
    }

    static void diceDecline() throws Exception {
        List<String> bad = new ArrayList<>();
        Object[][] rows = { { "Night Shift, No", 1, 20, 0, 1 }, { "two Night Shifts, No", 2, 20, 0, 2 }, { "two Night Shifts, Yes then No", 2, 20, 1, 2 }, { "two Night Shifts at 1 life, Yes", 2, 1, 9, 1 } };
        for (Object[] r : rows) {
            Case c = dice((String) r[0], (Integer) r[1], (Integer) r[2], (Integer) r[3]);
            long pays = c.questions.stream().filter(LeaveTests::payLife).count();
            if (c.hung) bad.add(c.what + ": the game never ends");
            else if (c.error != null) bad.add(c.what + ": " + c.error);
            else if (c.asked > 60) bad.add(c.what + ": asked for ever");
            else if (pays < (Integer) r[4] || pays > 2) bad.add(c.what + ": the payment was asked " + pays + " times");
        }
        LiveTests.check(bad.isEmpty(), String.join("\n    ", bad));
    }

    /** The app's own switch on your seat: "stop" = you left the table and started another game. */
    private static void stoppable(Case c) {
        c.way = "stop";
        c.wrap = inner -> {
            Channel app = appSeat(inner, null);
            c.stop = () -> stopNow(app);
            return app;
        };
    }

    /** A seat as the app makes it; host: whose app it is, null = this one's. */
    private static Channel appSeat(Channel inner, Channel host) {
        try {
            Class<?> k = Class.forName("mtgar.bridge.AppServer$StoppableChannel");
            java.lang.reflect.Constructor<?> make = k.getDeclaredConstructor(Channel.class);
            make.setAccessible(true);
            Object app = make.newInstance(inner);
            java.lang.reflect.Field h = k.getDeclaredField("host");
            h.setAccessible(true);
            h.set(app, host);
            return (Channel) app;
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    private static void stopNow(Channel app) {
        try {
            java.lang.reflect.Method now = app.getClass().getDeclaredMethod("stopNow");
            now.setAccessible(true);
            now.invoke(app);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    /** A new two-player game starts, everybody has 20 life, and it ends as it should. Null = fine. */
    private static String newGame() throws Exception {
        Case next = new Case("a new game afterwards", 2);
        next.board = null;
        String[] life = { "" };
        next.leaveAt = d -> {
            if (!BoardsQaTests.is(d, "priority")) return false;
            for (var p : d.getAsJsonObject("state").getAsJsonArray("players")) life[0] += p.getAsJsonObject().get("life").getAsInt() + " ";
            return true;
        };
        String w = next.run().wrong();
        return w != null ? w : life[0].equals("20 20 ") ? null : "the new game starts with life " + life[0];
    }

    /**
     * Four players, a game from the very start, and you go first: leave at the toss ("who starts?") or at "keep your hand?".
     * Seeds are tried until you win the toss; the games before that one leave at the mulligan and must end well too.
     */
    private static void start(boolean atToss, String way, List<String> bad) throws Exception {
        boolean toss = false;
        for (int seed = 1; seed <= 24 && !toss; seed++) {
            Case c = new Case((atToss ? "who starts?" : "keep your hand?") + " (seed " + seed + ")", 4);
            c.board = null;
            c.seed = seed;
            c.maxTurns = 4;
            c.expect = "";
            c.way = way;
            if (way.equals("stop")) stoppable(c);
            boolean[] won = { false };
            int[] later = { 0 };
            c.rival = d -> { if (c.at != null && BoardsQaTests.is(d, "priority")) later[0]++; return null; };   // a second person at the table
            c.leaveAt = d -> {
                boolean t = toss(ScriptPolicy.str(d, "prompt"));
                won[0] |= t;
                return BoardsQaTests.is(d, "mulligan") || t && atToss;
            };
            c.play = d -> BoardsQaTests.opt(d, "You") < 0 ? null : BoardsQaTests.pick(d, BoardsQaTests.opt(d, "You"));   // you start
            c.run();
            toss = won[0];
            String w = c.wrong();
            if (w == null && later[0] == 0 && !way.equals("stop")) w = c.what + ": the other person was never asked again after you left";
            if (w == null && toss && atToss && !toss(c.at)) w = c.what + ": left at another question: " + c.at;
            if (w == null && toss && !atToss && !c.at.contains("You are going first")) w = c.what + ": you were not the starting player: " + c.at;
            if (w != null) { bad.add(w + " [" + way + (toss ? ", you go first]" : "]")); return; }
        }
        if (!toss) bad.add("no game in 24 let you win the toss");
    }

    static void leaveMulligan() throws Exception {
        List<String> bad = new ArrayList<>();
        for (String way : new String[] { "concede", "gone", "stop" }) start(false, way, bad);
        String w = newGame();
        if (w != null) bad.add(w);
        LiveTests.check(bad.isEmpty(), String.join("\n    ", bad));
    }

    static void leaveToss() throws Exception {
        List<String> bad = new ArrayList<>();
        for (String way : new String[] { "concede", "gone", "stop" }) start(true, way, bad);
        LiveTests.check(bad.isEmpty(), String.join("\n    ", bad));
    }

    /** After you left, another person at the table is asked, casts a spell and it resolves; then a new game starts normally. */
    static void leavePlayOn() throws Exception {
        List<String> bad = new ArrayList<>();
        List<Case> cs = new ArrayList<>();
        cs.add(casting("Slaughter the Strong", "Cast Slaughter the Strong", 4, 1, "p0battlefield=Plains;Plains;Plains;Grizzly Bears;Grizzly Bears;Grizzly Bears"));
        cs.add(casting("Adorable Kitten", "Cast Adorable Kitten", 4, 2, "p0battlefield=Plains;Night Shift of the Living Dead"));
        for (Case c : cs) {
            if (c.what.contains("Kitten")) c.play = d -> { JsonObject r = cast(d, "Cast Adorable Kitten"); return r != null || !BoardsQaTests.is(d, "choose") ? r : BoardsQaTests.pick(d, 0); };
            c.board.removeIf(l -> l.startsWith("p1hand=") || l.startsWith("p1battlefield="));
            c.board.add("p1hand=Grizzly Bears");
            c.board.add("p1battlefield=Forest;Forest");
            boolean[] did = { false, false };
            c.rival = d -> {
                if (did[0] && BoardsQaTests.is(d, "priority") && BoardsQaTests.stackEmpty(d) && d.toString().contains("Grizzly Bears")) did[1] = true;
                JsonObject r = c.at == null || did[0] ? null : cast(d, "Cast Grizzly Bears");
                if (r != null) did[0] = true;
                return r;
            };
            c.run();
            String w = c.wrong();
            if (w != null) bad.add(w);
            else if (!did[0]) bad.add(c.what + ": the other person could not cast a spell after you left");
            else if (!did[1]) bad.add(c.what + ": the other person was not asked again after casting");
            else if (!c.result.get("cast").toString().contains("Grizzly Bears")) bad.add(c.what + ": the other person's spell is not in the result: " + c.result.get("cast"));

            w = newGame();
            if (w != null) bad.add(w);
        }
        LiveTests.check(bad.isEmpty(), String.join("\n    ", bad));
    }

    /**
     * Another person is asked and casts a spell; you concede, lose the connection or stop the game (the app's End game) at that
     * moment. You are out before they are asked again. With two players and in Team battle that is the end, and never you or your ally
     * the winner; with four the others play on.
     */
    static void leaveMeanwhile() throws Exception {
        List<String> bad = new ArrayList<>();
        for (int seats : new int[] { 4, 2, 0 }) for (String way : new String[] { "concede", "gone", "stop" }) {
            String p = seats == 0 ? "p2" : "p1";
            Case c = new Case("the other person casts a spell", seats, "activeplayer=" + p, p + "hand=Grizzly Bears", p + "battlefield=Forest;Forest");
            if (way.equals("stop")) stoppable(c);
            else c.way = way;
            List<String> later = java.util.Collections.synchronizedList(new ArrayList<>());
            // the payment of the spell they are casting still comes: nobody is taken out in the middle of a cast. Nothing else may
            List<String> paying = java.util.Collections.synchronizedList(new ArrayList<>());
            c.rival = d -> {
                if (c.at != null) {
                    if (later.isEmpty() && BoardsQaTests.is(d, "payMana")) { paying.add(ScriptPolicy.str(d, "prompt").replace("\n", " ")); return null; }
                    boolean out = false;
                    for (var x : d.getAsJsonObject("state").getAsJsonArray("players")) {
                        JsonObject o = x.getAsJsonObject();
                        if ("You".equals(ScriptPolicy.str(o, "name"))) out = o.has("eliminated") && o.get("eliminated").getAsBoolean();
                    }
                    later.add((out ? "you are out" : "YOU ARE STILL IN") + " at " + ScriptPolicy.str(d, "kind"));
                    return null;
                }
                JsonObject r = cast(d, "Cast Grizzly Bears");
                if (r != null) c.leave.run();
                return r;
            };
            c.run();
            System.out.println("      the other person's payment: " + paying + ", next questions: " + new ArrayList<>(later).subList(0, Math.min(3, later.size())));
            String w = c.wrong(), who = c.what + " [" + way + "]";
            if (w != null) { bad.add(w); continue; }
            String won = ScriptPolicy.str(c.result, "winner");
            if (paying.size() > 2) bad.add(who + ": one spell for two mana was paid " + paying.size() + " times: " + paying);
            if (later.toString().contains("STILL IN")) bad.add(who + ": you were still in the game when they were asked again: " + later);
            if (seats == 4 && !way.equals("stop") && later.isEmpty()) bad.add(who + ": the other person was not asked again");
            if (seats != 4 && !later.isEmpty()) bad.add(who + ": they were asked more than the payment, and the game should have been over: " + later);
            if (!c.result.get("eliminated").toString().contains("\"player\":\"You\",\"reason\":\"Conceded\"")) bad.add(who + ": you are not listed as out: " + c.result.get("eliminated"));
            boolean nobody = way.equals("stop") && c.result.get("winner").isJsonNull();   // right too: a game you stop has no winner (459df92)
            if (!nobody && (seats == 2 && !"Ashling".equals(won) || seats == 0 && !String.valueOf(won).startsWith("Rival") || "You".equals(won))) bad.add(who + ": the winner is " + won);
        }
        for (boolean paying : new boolean[] { false, true }) {
            String h = hostStops(paying);
            if (h != null) bad.add(h);
        }
        for (int seats : new int[] { 2, 0, 4 }) for (String how : new String[] { "gone", "removed", "gone later", "removed later" }) {
            String h = bothLeave(seats, how, true);
            if (h != null) bad.add(h);
        }
        for (String how : new String[] { "gone", "removed" }) {
            String h = bothLeave(2, how, false);
            if (h != null) bad.add(h);
        }
        LiveTests.check(bad.isEmpty(), String.join("\n    ", bad));
    }

    /**
     * You host for a friend. The friend is asked, you concede and end the game right away, as the app does (GameSession.stop): your seat,
     * then the friend's. The friend has won and My stats files a loss; the friend's seat conceded for them, and it was filed as your win.
     */
    private static String hostStops(boolean paying) throws Exception {
        Case c = new Case("you host, concede and end the game while your friend " + (paying ? "pays for a spell" : "is asked"), 2,
                "activeplayer=p1", "p1hand=Grizzly Bears", "p1battlefield=Forest;Forest");
        c.way = "stop";
        Channel[] seat = { null, null };
        boolean[] conceded = { false };
        int[] more = { 0 };
        c.wrap = inner -> seat[0] = appSeat(inner, null);
        c.rivalWrap = inner -> seat[1] = appSeat(inner, seat[0]);
        c.rival = d -> {
            if (c.at != null) { more[0]++; return null; }
            JsonObject r = cast(d, "Cast Grizzly Bears");
            if (paying ? !BoardsQaTests.is(d, "payMana") : r == null) return r;
            c.way = "concede";
            c.leave.run();
            c.way = "stop";
            conceded[0] = seat[0].takeConcede() != null;   // GameSession.humanOut
            stopNow(seat[0]);
            stopNow(seat[1]);
            return r;   // too late: the seat is stopped
        };
        c.run();
        if (c.at == null || c.hung || c.error != null) return c.what + ": " + (c.at == null ? "never got there" : c.hung ? "the game never ends" : c.error);
        if (!conceded[0]) return c.what + ": your concession was not found";
        if (more[0] > 0) return c.what + ": your friend was asked " + more[0] + " more questions after the stop";
        if (System.currentTimeMillis() - c.leftAt > 5000) return c.what + ": the end came late, " + c.ms + " ms";
        JsonObject rec = ValuePack.buildRecord(List.of("You", "Ashling"), List.of("a", "b"), null, false, c.result, 7, null, true, 0);
        System.out.println("      My stats: " + rec.get("result") + ", " + rec.get("how"));
        if (!c.result.get("winner").isJsonNull() && !"Ashling".equals(ScriptPolicy.str(c.result, "winner"))) return c.what + ": the winner is " + c.result.get("winner");
        if (c.result.get("eliminated").toString().contains("Ashling")) return c.what + ": your friend is listed as out: " + c.result.get("eliminated");
        if (!"loss".equals(ScriptPolicy.str(rec, "result")) || !ScriptPolicy.str(rec, "how").startsWith("Conceded")) return c.what + ": My stats files " + rec.get("result") + ", " + rec.get("how");
        return null;
    }

    /**
     * You concede while another person is asked, and then they are out too: their connection is lost for good (gone) or you remove them
     * (removed), at that question or later: only once they have answered, so both of you wait to be taken out. You were first: they, or the rivals, have
     * won, and My stats files your loss. It was filed as your win. you = false: nobody conceded, and they are out: you win, as always.
     */
    private static String bothLeave(int seats, String how, boolean you) throws Exception {
        String p = seats == 0 ? "p2" : "p1", other = seats == 0 ? "Rival1" : "Ashling";
        Case c = new Case((you ? "you concede, then the other person is " : "nobody conceded, the other person is ") + how, seats,
                "activeplayer=" + p, p + "hand=Grizzly Bears", p + "battlefield=Forest;Forest");
        java.util.concurrent.atomic.AtomicBoolean out = new java.util.concurrent.atomic.AtomicBoolean(), next = new java.util.concurrent.atomic.AtomicBoolean();
        boolean lost = how.startsWith("gone"), late = how.endsWith("later");
        int[] timeIsUp = { 0 };
        c.rivalWrap = inner -> new Channel() {   // as WebSocketServer's seat answers then, every time it is asked
            @Override public void send(JsonObject m) { inner.send(m); }
            @Override public JsonObject receive() { JsonObject m = inner.receive(); return !out.get() ? m : lost ? null : BoardsQaTests.concede(); }
            @Override public JsonObject takeConcede() {
                if (!out.get() && !next.get()) return inner.takeConcede();
                timeIsUp[0]++;   // the real seat notes it then, and tells them they are out when they come back
                return lost ? Channel.gone() : BoardsQaTests.concede();
            }
            @Override public JsonObject takeSaid() { return lost || !out.get() && !next.get() ? inner.takeSaid() : BoardsQaTests.concede(); }
        };
        boolean[] did = { false };
        c.rival = d -> {
            if (did[0] && late && BoardsQaTests.is(d, "payMana")) next.set(true);
            JsonObject r = did[0] ? null : cast(d, "Cast Grizzly Bears");
            if (r == null) return null;
            did[0] = true;
            if (you) c.leave.run();
            if (!late) out.set(true);
            return r;
        };
        c.run();
        if (!did[0] || c.hung || c.error != null) return c.what + ": " + (!did[0] ? "never got there" : c.hung ? "the game never ends" : c.error);
        if (late && !next.get()) return c.what + ": the payment was never asked";
        if (seats != 4 && timeIsUp[0] > 0) return c.what + ": they have won, and their seat was told that their time is up";
        if (seats == 4) {
            String w = c.wrong();
            return w != null ? w : c.result.get("eliminated").toString().contains("\"player\":\"" + other + "\",\"reason\":\"Conceded\"") ? null : c.what + ": they are not listed as out: " + c.result.get("eliminated");
        }
        JsonObject rec = ValuePack.buildRecord(List.of("You", other), List.of("a", "b"), null, false, c.result, 7, null, false, 0);
        System.out.println("      My stats: " + rec.get("result") + ", " + rec.get("how"));
        String won = ScriptPolicy.str(c.result, "winner"), listed = c.result.get("eliminated").toString();
        if (you ? !won.startsWith(seats == 0 ? "Rival" : "Ashling") : !won.equals("You")) return c.what + ": the winner is " + won;
        if (listed.contains(you ? other : "\"You\"") || c.result.getAsJsonArray("eliminated").size() != (seats == 0 ? 2 : 1)) return c.what + ": listed as out: " + listed;
        if (!(you ? "loss" : "win").equals(ScriptPolicy.str(rec, "result")) || you && !ScriptPolicy.str(rec, "how").startsWith("Conceded")) return c.what + ": My stats files " + rec.get("result") + ", " + rec.get("how");
        return null;
    }

    // ------------------------------------------------------------------ conceding on an AI's turn, and with something on the stack

    /** An AI that gets to its main phase, its attack or its end step, lets you concede there, thinks on for THINK_MS and then plays as always. */
    private static final class Thinker extends forge.ai.PlayerControllerAi {
        static final int THINK_MS = 700;
        final String when;
        final Runnable concede;
        volatile Thread thread;   // the game's thread (null: it never got there)
        volatile long ended;
        volatile String at;

        Thinker(Player p, String when, Runnable concede) {
            super(p.getGame(), p, p.getLobbyPlayer());
            this.when = when;
            this.concede = concede;
        }

        private synchronized void think() {
            if (thread != null) return;
            thread = Thread.currentThread();
            var ph = getGame().getPhaseHandler();
            at = getPlayer().getName() + "'s " + ph.getPhase() + ", turn " + ph.getTurn();
            concede.run();
            try { Thread.sleep(THINK_MS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            ended = System.currentTimeMillis();
        }

        @Override public List<SpellAbility> chooseSpellAbilityToPlay() {
            var ph = getGame().getPhaseHandler();
            if (ph.getPlayerTurn() == getPlayer() && (when.equals("main phase") ? ph.getPhase() == forge.game.phase.PhaseType.MAIN1 : when.equals("end step") && ph.getPhase() == forge.game.phase.PhaseType.END_OF_TURN)) think();
            return super.chooseSpellAbilityToPlay();
        }

        @Override public void declareAttackers(Player attacker, forge.game.combat.Combat combat) {
            if (when.equals("attack")) think();
            super.declareAttackers(attacker, combat);
        }
    }

    /**
     * How long the page may wait once the AI has made up its mind. A concession is read before anybody next gets priority, so the AI's own
     * decision (Forge stops one after 5 s) comes first; after it nothing is left to do but to end the game, which took 0.1 to 0.6 s in the
     * runs before. 2 s leaves room for a busy PC and is still less than anybody waits before they press again.
     */
    private static final int OUT_MS = 2000;

    /** What the page got, and when. */
    private static final class PageLog {
        final List<String> types = java.util.Collections.synchronizedList(new ArrayList<>());
        volatile long out, over;   // the first message that says you are out; the result
        volatile JsonObject result;

        void add(JsonObject m) {
            String t = ScriptPolicy.str(m, "type");
            types.add(t);
            JsonObject me = m.has("state") ? seatOf(m.getAsJsonObject("state"), "You") : null;
            if (out == 0 && ("concede".equals(t) || "gameOver".equals(t) || me != null && me.has("eliminated") && me.get("eliminated").getAsBoolean())) out = System.currentTimeMillis();
            if ("gameOver".equals(t)) { over = System.currentTimeMillis(); result = m; }
        }

        long results() { synchronized (types) { return types.stream().filter("gameOver"::equals).count(); } }
    }

    /**
     * You against one AI and against three, over a real connection and the app's own seat; you concede while an AI thinks about its main
     * phase, its attack, or at its end step. Then the same in the whole app (AppServer), where My stats must get exactly one loss.
     */
    static void concedeOnAiTurn() throws Exception {
        List<String> bad = new ArrayList<>();
        for (int seats : new int[] { 2, 4 }) for (String when : new String[] { "main phase", "attack", "end step" }) {
            String w = concedeWhileAiThinks(seats, when);
            if (w != null) { bad.add(w); System.out.println("      WRONG: " + w); }
        }
        for (String[] a : new String[][] { { "2", "main phase", "" }, { "2", "end step", "" }, { "4", "main phase", "leave" }, { "4", "main phase", "leave at once" } }) {
            String w = concedeInTheApp(Integer.parseInt(a[0]), a[1], a[2]);
            if (w != null) { bad.add(w); System.out.println("      WRONG: " + w); }
        }
        LiveTests.check(bad.isEmpty(), String.join("\n    ", bad));
    }

    private static String concedeWhileAiThinks(int seats, String when) throws Exception {
        Case c = new Case("an AI thinks about its " + when, seats, "activeplayer=p1", "p1hand=Goblin Piker", "p1battlefield=Hill Giant;Mountain;Mountain");
        PageLog log = new PageLog();
        int[] port = { 0 };
        WebSocketServer server = server(60000, port);
        Channel ws = server.seat(1, "You");
        server.start();
        WebSocketClientChannel page = new WebSocketClientChannel("ws://127.0.0.1:" + port[0] + "/", 1);
        LiveTests.seatsIn(server);
        List<Thread> relay = new ArrayList<>();
        Channel[] seat = { null };
        Thinker[] ai = { null };
        try {
            c.wrap = inner -> {   // the game talks to the real connection, and its page to the test's player
                relay.add(new Thread(() -> { for (JsonObject m; (m = page.receive()) != null; ) { log.add(m); inner.send(m); } }, "concede-page-in"));
                relay.add(new Thread(() -> { for (JsonObject m; (m = inner.receive()) != null; ) page.send(m); }, "concede-page-out"));
                for (Thread t : relay) { t.setDaemon(true); t.start(); }
                return seat[0] = appSeat(ws, null);
            };
            c.play = d -> {
                if (ai[0] == null) {   // the first question: the game's thread waits for you
                    for (Player p : Decider.forChannel(seat[0]).game().getPlayers())
                        if (p.getName().equals("Ashling")) p.dangerouslySetController(ai[0] = new Thinker(p, when, () -> c.leave.run()));
                }
                return null;
            };
            c.run();
            for (int i = 0; i < 100 && log.over == 0; i++) Thread.sleep(20);
            String who = c.what;
            if (ai[0] == null || ai[0].thread == null) return who + ": BOARD NOT REACHED, asked " + c.questions;
            System.out.println("      reached: " + ai[0].at + ", it thought on for " + Thinker.THINK_MS + " ms; then the page knew you are out after " + (log.out == 0 ? "NEVER" : log.out - ai[0].ended + " ms")
                    + ", the result came after " + (log.over == 0 ? "NEVER" : log.over - ai[0].ended + " ms") + ", " + log.results() + " time(s)");
            String w = c.wrong();
            if (w != null) return w;
            if (log.out == 0 || log.out - ai[0].ended > OUT_MS) return who + ": the page isn't told within " + OUT_MS + " ms after the AI's decision that you are out";
            if (log.results() != 1) return who + ": the page got the result " + log.results() + " times: " + log.types;
            if (seats == 2 && log.over - ai[0].ended > OUT_MS) return who + ": the result takes longer than " + OUT_MS + " ms after the AI's decision";
            ai[0].thread.join(3000);
            if (ai[0].thread.isAlive()) return who + ": the game's thread doesn't end";
            JsonObject rec = ValuePack.buildRecord(seats == 2 ? List.of("You", "Ashling") : List.of("You", "Ashling", "Brannoc", "Corvina"), seats == 2 ? List.of("a", "b") : List.of("a", "b", "c", "d"), null, false, c.result, 7, null, false, 0);
            if (!"loss".equals(ScriptPolicy.str(rec, "result")) || !ScriptPolicy.str(rec, "how").startsWith("Conceded")) return who + ": My stats: " + rec.get("result") + ", " + rec.get("how");
            return null;
        } finally {
            page.abort();
            for (Thread t : relay) t.interrupt();
            server.stop();
        }
    }

    /** then: "" = you wait for the result; "leave" = you are out and leave the table; "leave at once" = you leave while the AI still thinks. */
    private static String concedeInTheApp(int seats, String when, String then) throws Exception {
        String who = "the app, " + (seats == 2 ? "one AI, " : "three AIs, ") + when + (then.isEmpty() ? "" : ", you " + then);
        java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("concede"), decks = dir.resolve("my-decks");
        java.nio.file.Files.createDirectories(decks);
        java.nio.file.Files.writeString(decks.resolve("Red.txt"), "Deck\n40 Mountain\n4 Raging Goblin\n4 Goblin Piker\n4 Gray Ogre\n4 Hill Giant\n4 Lightning Bolt\n");
        AppServer app = new AppServer(decks.toFile(), LiveTests.bridge.resolve("web"), OnlineTests.freePort());
        app.prefs = null;
        app.value.setRecords(dir.resolve("records.json"));
        WebSocketClientChannel table = null;
        Thread reader = null;
        try {
            StringBuilder rivals = new StringBuilder();
            for (String n : seats == 2 ? List.of("Ashling") : List.of("Ashling", "Brannoc", "Corvina")) rivals.append(rivals.length() == 0 ? "" : ",").append("{'name':'").append(n).append("','deck':{'file':'Red.txt'}}");
            JsonObject ok = app.start(OnlineTests.obj("{'format':'constructed','you':{'deck':{'file':'Red.txt'}},'opponents':[" + rivals + "],'seed':5}"));
            if (!ok.get("ok").getAsBoolean()) return who + ": BOARD NOT REACHED, the game doesn't start: " + ok;
            WebSocketClientChannel page = table = new WebSocketClientChannel(ok.get("ws").getAsString(), 1);
            PageLog log = new PageLog();
            java.util.concurrent.atomic.AtomicReference<Thinker> first = new java.util.concurrent.atomic.AtomicReference<>();   // the AI that got there first
            java.util.concurrent.atomic.AtomicInteger later = new java.util.concurrent.atomic.AtomicInteger();
            boolean[] set = { false };
            String[] broke = { null };
            BoardsQaTests.Bot you = new BoardsQaTests.Bot(d -> null);
            reader = new Thread(() -> {
                try {
                    for (JsonObject m; (m = page.receive()) != null; ) {
                        log.add(m);
                        boolean asked = "decision".equals(ScriptPolicy.str(m, "type"));
                        if (first.get() != null) { if (asked) later.incrementAndGet(); continue; }
                        forge.game.Game g = asked && !set[0] ? RematchDeckTests.gameOf(app) : null;
                        if (g != null) {
                            set[0] = true;
                            for (Player p : g.getPlayers()) {
                                if (!(p.getController() instanceof forge.ai.PlayerControllerAi)) continue;
                                Thinker[] me = { null };
                                p.dangerouslySetController(me[0] = new Thinker(p, when, () -> { if (first.compareAndSet(null, me[0])) page.send(BoardsQaTests.concede()); }));
                            }
                        }
                        JsonObject r = you.onMessage(m);
                        if (r != null) page.send(r);
                    }
                } catch (Exception e) { broke[0] = String.valueOf(e); }
            }, "concede-app-page");
            reader.setDaemon(true);
            reader.start();
            for (int i = 0; i < 1000 && first.get() == null && broke[0] == null; i++) Thread.sleep(20);
            Thinker ai = first.get();
            if (ai == null) return who + ": BOARD NOT REACHED, " + (broke[0] != null ? broke[0] : "no AI got to its " + when + ", the page got " + log.types.size() + " messages");
            if (then.equals("leave at once")) Thread.sleep(200);   // the concession is there, the AI still thinks
            else for (int i = 0; i < 400 && (seats == 2 ? log.over : log.out) == 0; i++) Thread.sleep(20);
            boolean stillThinking = ai.ended == 0;
            if (then.equals("leave at once") && !stillThinking) return who + ": BOARD NOT REACHED, the AI had finished before you left";
            long told = seats == 2 ? log.over : log.out;
            if (!then.isEmpty()) app.stop("You left the game");
            java.util.function.IntSupplier filed = () -> app.value.records.list("", 0).get("total").getAsInt();
            for (int i = 0; i < 500 && filed.getAsInt() == 0; i++) Thread.sleep(20);
            if (then.isEmpty()) app.stop("You left the game");   // leaving the end screen must not file it again
            ai.thread.join(5000);
            Thread.sleep(300);
            JsonObject list = app.value.records.list("", 0);
            JsonObject rec = filed.getAsInt() == 0 ? new JsonObject() : list.getAsJsonArray("records").get(0).getAsJsonObject();
            System.out.println("  " + who + ": reached " + ai.at + (then.equals("leave at once") ? "" : ", the page was told after " + (told == 0 ? "NEVER" : told - ai.ended + " ms")) + ", results " + log.results()
                    + ", My stats: " + filed.getAsInt() + " game(s), " + rec.get("result") + ", " + rec.get("how") + ", asked after conceding " + later);
            if (!then.equals("leave at once") && (told == 0 || told - ai.ended > OUT_MS)) return who + ": the page isn't told within " + OUT_MS + " ms after the AI's decision";
            if (then.isEmpty() && log.results() != 1) return who + ": the page got the result " + log.results() + " times";
            if (later.get() > 0) return who + ": you were asked " + later + " more questions";
            if (filed.getAsInt() != 1) return who + ": My stats got " + filed.getAsInt() + " games, not one: " + list;
            if (!"loss".equals(ScriptPolicy.str(rec, "result")) || !ScriptPolicy.str(rec, "how").startsWith("Conceded")) return who + ": My stats: " + rec.get("result") + ", " + rec.get("how");
            if (ai.thread.isAlive()) return who + ": the game's thread still runs 5 s later";
            return null;
        } finally {
            if (table != null) table.abort();
            if (reader != null) reader.interrupt();
            app.stop("test over");
        }
    }

    /** The option that is this player (a label may say more than the name), or -1. */
    private static int seat(JsonObject d, String name) {
        for (var e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (name.equals(ScriptPolicy.str(o, "player")) || name.equals(ScriptPolicy.str(o, "label"))) return o.get("id").getAsInt();
        }
        return -1;
    }

    /**
     * Four players, two of them people. You concede with your own Lightning Bolt on the stack (asked yourself, or while the other person is),
     * with theirs aimed at you, with their Doom Blade aimed at your creature, and with their Fecundity asking whether you want to draw: your
     * spell goes with you, theirs loses its target, and Ashling picks who decides instead of you (CR 800.4a, 800.4g; getNewChooser).
     */
    static void concedeMidStackFour() throws Exception {
        List<String> bad = new ArrayList<>();
        for (String what : new String[] { "your own Bolt, you are asked", "your own Bolt, she is asked", "her Bolt at you", "her Doom Blade at your creature", "her Fecundity asks you" }) {
            String w = midStack(what);
            if (w != null) { bad.add(w); System.out.println("      WRONG: " + w); }
        }
        LiveTests.check(bad.isEmpty(), String.join("\n    ", bad));
    }

    private static String midStack(String what) throws Exception {
        boolean own = what.startsWith("your own"), hers = what.endsWith("she is asked"), blade = what.contains("Doom Blade"), fecundity = what.contains("Fecundity");
        String spell = blade ? "Doom Blade" : "Lightning Bolt", waits = fecundity ? "Fecundity" : spell;
        Case c = new Case(what, 4, "activeplayer=" + (own ? "p0" : "p1"),
                "p0hand=" + (own ? "Lightning Bolt;Lightning Bolt" : "Lightning Bolt"), "p0battlefield=Mountain;Mountain;Grizzly Bears",   // the second Bolt: you are asked again
                "p1hand=" + (own ? "Shock" : spell), "p1battlefield=" + (blade ? "Swamp;Swamp" : "Mountain") + (fecundity ? ";Fecundity" : ""));
        Channel[] seat = { null };
        c.wrap = inner -> seat[0] = inner;
        List<String> resolved = java.util.Collections.synchronizedList(new ArrayList<>()), hurt = java.util.Collections.synchronizedList(new ArrayList<>()), later = java.util.Collections.synchronizedList(new ArrayList<>()), chooser = java.util.Collections.synchronizedList(new ArrayList<>());
        boolean[] cast = { false }, listening = { false };
        String[] target = { null };
        Function<JsonObject, String> stack = d -> d.getAsJsonObject("state").getAsJsonArray("stack").toString();
        Function<JsonObject, JsonObject> caster = d -> {
            JsonObject r = cast[0] ? null : cast(d, "Cast " + spell);
            if (r != null) { cast[0] = true; return r; }
            if (!cast[0] || target[0] != null || !BoardsQaTests.is(d, "target")) return null;
            String at = own ? "Brannoc" : blade || fecundity ? "Grizzly Bears" : "You";
            int id = at.equals("Grizzly Bears") ? BoardsQaTests.opt(d, at) : seat(d, at);
            if (id < 0) return null;
            target[0] = at;
            return BoardsQaTests.pick(d, id);
        };
        c.play = d -> {
            if (!listening[0]) {
                listening[0] = true;
                Decider.forChannel(seat[0]).game().subscribeToEvents(new Object() {
                    @com.google.common.eventbus.Subscribe public void on(forge.game.event.GameEventSpellResolved e) {
                        if (c.at != null) resolved.add((e.spell() == null || e.spell().getHostCard() == null ? String.valueOf(e.stackDescription()) : e.spell().getHostCard().getName()) + (e.hasFizzled() ? ": did nothing" : ": RESOLVED"));
                    }
                    @com.google.common.eventbus.Subscribe public void on(forge.game.event.GameEventPlayerDamaged e) {
                        if (c.at != null && e.source() != null && e.source().getName().equals("Lightning Bolt")) hurt.add(e.target().getName() + " " + e.amount());
                    }
                });
            }
            return own ? caster.apply(d) : null;
        };
        Function<JsonObject, Boolean> reached = d -> target[0] != null && BoardsQaTests.is(d, "priority") && stack.apply(d).contains(waits);
        c.leaveAt = d -> !hers && reached.apply(d);
        c.rival = d -> {
            if (c.at == null) {
                if (hers && reached.apply(d)) { c.leave.run(); return null; }
                return own ? null : caster.apply(d);
            }
            if (fecundity && chooser.isEmpty() && seat(d, "Brannoc") >= 0 && seat(d, "Corvina") >= 0 && !BoardsQaTests.is(d, "attack")) {
                for (var e : d.getAsJsonArray("options")) chooser.add(ScriptPolicy.str(e.getAsJsonObject(), "label"));
                return BoardsQaTests.pick(d, seat(d, "Brannoc"));
            }
            if (BoardsQaTests.is(d, "priority")) later.add(stack.apply(d));
            return null;
        };
        c.run();
        if (c.at == null) return c.what + ": BOARD NOT REACHED, cast " + cast[0] + ", target " + target[0] + ", asked " + c.questions;
        System.out.println("      reached: " + spell + " at " + target[0] + ", " + waits + " on the stack; after you conceded: resolved " + new ArrayList<>(resolved).subList(0, Math.min(4, resolved.size())) + ", hurt by a Bolt " + hurt
                + ", Ashling was asked " + later.size() + " times" + (fecundity ? ", she picks who decides from " + (chooser.isEmpty() ? "NOTHING: getNewChooser NOT REACHED" : chooser) : ""));
        String w = c.wrong();
        if (w != null) return w;
        if (c.result.get("turns").getAsInt() < c.leftTurn + 2) return c.what + ": the others didn't play a full turn after you left: turn " + c.result.get("turns");
        if (later.isEmpty()) return c.what + ": Ashling was never asked again";
        if (!hurt.isEmpty()) return c.what + ": the Bolt still did damage: " + hurt;
        long did = resolved.stream().filter(r -> r.startsWith(waits)).count();
        if (own) {
            if (did > 0) return c.what + ": your Bolt left with you, and yet: " + resolved;
            for (String s : later) if (s.contains("Lightning Bolt")) return c.what + ": your Bolt is still on the stack at her next question: " + s;
            return null;
        }
        if (fecundity) {
            if (chooser.isEmpty()) return c.what + ": BOARD NOT REACHED, nobody was asked who decides instead of you; resolved " + resolved;
            if (chooser.size() != 2) return c.what + ": she picks from " + chooser + ", not from Brannoc and Corvina";
            return did == 1 ? null : c.what + ": Fecundity's ability should be done once: " + resolved;
        }
        if (did != 1 || !resolved.contains(waits + ": did nothing")) return c.what + ": it lost its target and should do nothing, once: " + resolved;
        for (Player p : c.game.getRegisteredPlayers())
            if (p.getName().equals("Ashling")) for (var card : p.getCardsIn(forge.game.zone.ZoneType.Graveyard)) if (card.getName().equals(spell)) return null;
        return c.what + ": her " + spell + " isn't in her graveyard";
    }

    static void leaveTurnOrder() throws Exception {
        List<Case> cs = new ArrayList<>();
        String two = "battlefield=Hill Giant;Grizzly Bears";
        for (int n : new int[] { 1, 2 })
            cs.add(casting("Order of Succession", "Cast Order of Succession", 4, n, "p0battlefield=Island;Island;Island;Island;Grizzly Bears", "p1" + two, "p2" + two, "p3" + two));
        Case odric = new Case("Odric, Master Tactician: your opponent's blocks", 4, "p0battlefield=Odric, Master Tactician;Grizzly Bears;Grizzly Bears;Grizzly Bears;Forest");
        odric.play = d -> {
            if (!BoardsQaTests.is(d, "attack")) return null;
            List<Integer> ids = new ArrayList<>();
            for (var e : d.getAsJsonArray("options")) if ("Ashling".equals(ScriptPolicy.str(e.getAsJsonObject(), "defender"))) ids.add(e.getAsJsonObject().get("id").getAsInt());
            return BoardsQaTests.pick(d, ids.stream().mapToInt(i -> i).toArray());
        };
        odric.leaveAt = d -> BoardsQaTests.is(d, "block");
        cs.add(odric);
        all(cs);
    }

    /** The stand-in for a card nobody has looked at: put on the stack on the game's own thread, at your first priority question. */
    private static void onStack(Case c, java.util.function.BiConsumer<SpellAbility, Player> effect) {
        boolean[] put = { false }, open = { false };
        c.wrap = inner -> new Channel() {
            @Override public void send(JsonObject m) { if (BoardsQaTests.is(m, "priority")) open[0] = true; inner.send(m); }
            @Override public JsonObject receive() {
                JsonObject r = inner.receive();
                if (!put[0] && open[0] && r != null && r.has("choose")) {
                    put[0] = true;
                    Player p = Decider.forChannel(this).player();
                    p.getGame().getStack().add(new SpellAbility.EmptySa(p.getCardsIn(forge.game.zone.ZoneType.Battlefield).get(0), p) {
                        @Override public void resolve() { effect.accept(this, p); }
                    });
                }
                return r;
            }
        };
    }

    private static void ask(SpellAbility sa, Player p, String question) {
        p.getController().chooseBinary(sa, question, forge.game.player.PlayerController.BinaryChoiceType.HeadsOrTails);
    }

    static void leaveUnknown() throws Exception {
        List<Case> cs = new ArrayList<>(); List<int[]> asked = new ArrayList<>();
        for (int seats : new int[] { 4, 2, 0 }) for (String way : new String[] { "concede", "gone" }) {
            Case c = new Case("an effect that asks for ever", seats);
            c.way = way;
            c.expect = "for ever?";
            int[] times = { 0 };
            asked.add(times);
            onStack(c, (sa, p) -> { while (true) { times[0]++; ask(sa, p, "Heads or tails, for ever?"); } });
            c.leaveAt = d -> ScriptPolicy.str(d, "prompt").contains("for ever?");
            cs.add(c);
        }
        all(cs);
        for (int i = 0; i < cs.size(); i++) {
            Case c = cs.get(i);
            System.out.println("      " + c.what + " [" + c.way + "]: the effect asked " + asked.get(i)[0] + " times, then: " + c.stops);
            LiveTests.check(asked.get(i)[0] >= 50 && asked.get(i)[0] <= GoneSeat.LIMIT + 2, c.what + ": it asked on and was stopped by the limit: " + asked.get(i)[0] + " times");
            LiveTests.check(c.stops.toString().contains(c.seats == 4 ? "stopped resolving" : "the game is over"), c.what + ": the general limit stopped it: " + c.stops);
            if (c.seats != 4) continue;   // in the others the game is over
            List<String> log = new ArrayList<>();
            for (forge.game.GameLogEntry e : c.game.getGameLog().getAllEntries()) log.add(String.valueOf(LogWords.logLine(c.game, e)));
            LiveTests.check(log.stream().filter(l -> l.contains("Forest's ability was stopped partway: a player it kept asking had left the game.")).count() == 1, c.what + ": the log says it was stopped: " + log);
        }
    }

    // ------------------------------------------------------------------ J-18: back before and after the time is up (free ports)

    private static WebSocketServer server(int graceMs, int[] port) throws Exception {
        try (java.net.ServerSocket free = new java.net.ServerSocket(0)) { port[0] = free.getLocalPort(); }
        WebSocketServer s = new WebSocketServer("127.0.0.1", port[0]);
        java.lang.reflect.Field f = WebSocketServer.class.getDeclaredField("graceMillis");
        f.setAccessible(true);
        f.setLong(s, graceMs);
        return s;
    }

    /** The next message, or null when none came in time. */
    private static JsonObject next(Channel c, int ms) throws Exception {
        JsonObject[] got = { null };
        Thread t = new Thread(() -> got[0] = c.receive(), "leave-next");
        t.setDaemon(true);
        t.start();
        t.join(ms);
        if (t.isAlive()) { t.interrupt(); t.join(1000); }
        return got[0];
    }

    /** Everything up to a message of this type (which must come). */
    private static List<JsonObject> upTo(Channel c, String type) throws Exception {
        List<JsonObject> all = new ArrayList<>();
        while (true) {
            JsonObject m = next(c, 20000);
            LiveTests.check(m != null, "a \"" + type + "\" comes, got only " + all.stream().map(x -> ScriptPolicy.str(x, "type")).toList());
            all.add(m);
            if (type.equals(ScriptPolicy.str(m, "type"))) return all;
        }
    }

    private static List<JsonObject> ofType(List<JsonObject> all, String type) { return all.stream().filter(m -> type.equals(ScriptPolicy.str(m, "type"))).toList(); }

    private static JsonObject seatOf(JsonObject state, String name) {
        for (var p : state.getAsJsonArray("players")) if (name.equals(ScriptPolicy.str(p.getAsJsonObject(), "name"))) return p.getAsJsonObject();
        return null;
    }

    static void leaveBack() throws Exception {
        for (int when = 0; when < 3; when++) {   // in time; after the time is up; after the time is up and the game has ended without you
            boolean late = when > 0, ended = when == 2;
            int[] port = { 0 };
            WebSocketServer server = server(late ? 1000 : 60000, port);
            Channel seat = server.seat(1, "You");
            server.start();
            String url = "ws://127.0.0.1:" + port[0] + "/", what = ended ? "back after the game has ended without you: " : late ? "back after the time is up: " : "back in time: ";
            WebSocketClientChannel page = null, again = null;
            JsonObject[] result = { null };
            Throwable[] error = { null };
            try {
                page = new WebSocketClientChannel(url, 1);
                String token = ScriptPolicy.str(upTo(page, "welcome").get(0), "token");
                // Ashling's Craw Wurm costs more than anyone can pay in these few turns: nobody but her may read it
                Case c = new Case("a lost connection", 4, "p0hand=Lightning Bolt", "p0battlefield=Mountain", "p1hand=Craw Wurm");
                String[] names = { "You", "Ashling", "Brannoc", "Corvina" };
                List<LiveGame.Seat> ss = new ArrayList<>();
                for (int i = 0; i < 4; i++) {
                    forge.deck.Deck d = forge.deck.io.DeckSerializer.fromFile(LiveGame.deckFile(LiveTests.decksDir(), i % 2 == 0 ? "mono-green.dck" : "mono-red.dck"));
                    ss.add(new LiveGame.Seat(names[i], d.getName(), i == 0 ? seat : null, d));
                }
                Thread g = new Thread(() -> {
                    try { result[0] = LiveGame.play(".", ss, 7, c.board, forge.game.GameType.Constructed, 5, 0, Shortcuts.Options.OFF, AiStyles.Setup.NONE, Formats.Spec.CONSTRUCTED); }
                    catch (Throwable e) { error[0] = e; }
                }, "leave-back-game");
                g.setDaemon(true);
                g.start();
                BoardsQaTests.Bot you = new BoardsQaTests.Bot(d -> null);
                JsonObject open = null;
                while (open == null) {
                    JsonObject m = next(page, 30000);
                    LiveTests.check(m != null, what + "your first priority comes, " + error[0]);
                    if (BoardsQaTests.is(m, "priority") && BoardsQaTests.opt(m, "Cast Lightning Bolt") >= 0) { open = m; break; }
                    JsonObject r = you.onMessage(m);
                    if (r != null) page.send(r);
                }
                page.abort();
                if (ended) {
                    g.join(60000);
                    LiveTests.check(result[0] != null && error[0] == null, what + "it has ended, " + error[0]);
                } else Thread.sleep(late ? 3000 : 300);
                again = new WebSocketClientChannel(url, null, token);
                if (!late) {
                    List<JsonObject> got = upTo(again, "decision");
                    JsonObject same = got.get(got.size() - 1);
                    LiveTests.check(got.get(0).has("rejoined") && got.get(0).has("state"), what + "welcome with the board");
                    LiveTests.check(same.get("seq").equals(open.get("seq")) && same.get("options").equals(open.get("options")), what + "the same question as before: " + same.get("seq") + " / " + open.get("seq"));
                    LiveTests.check(ofType(got, "info").isEmpty(), what + "nobody says you are out: " + ofType(got, "info"));
                    again.send(BoardsQaTests.concede());
                } else {
                    again.send(BoardsQaTests.pick(open, BoardsQaTests.opt(open, "Cast Lightning Bolt")));   // the page still had the old question
                    again.send(BoardsQaTests.j("{'type':'resend'}"));
                    List<JsonObject> got = upTo(again, "noDecision");
                    System.out.println("  " + what + got.stream().map(m -> ScriptPolicy.str(m, "type")).toList());
                    LiveTests.check(ofType(got, "decision").isEmpty(), what + "no question");
                    LiveTests.check(ofType(got, "info").size() == 1 && ScriptPolicy.str(ofType(got, "info").get(0), "text").contains("out of this game"), what + "you are told once: " + ofType(got, "info"));
                    LiveTests.check(got.get(0).has("rejoined") && got.get(0).has("state"), what + "the game has made the new board long ago");
                    for (JsonObject m : got) {
                        if (!m.has("state")) continue;
                        JsonObject s = m.getAsJsonObject("state"), me = seatOf(s, "You");
                        LiveTests.check(me.has("eliminated") && me.get("eliminated").getAsBoolean(), what + "each board shows you as out: " + me);
                        for (String n : List.of("Ashling", "Brannoc", "Corvina")) LiveTests.check(!seatOf(s, n).has("hand"), what + "nobody's hand is shown: " + n);
                        LiveTests.check(!m.toString().contains("Craw Wurm"), what + "nor a card in it");
                    }
                    if (ended) LiveTests.check(ofType(got, "gameOver").size() == 1, what + "the result comes with the welcome: " + ofType(got, "gameOver").size());
                    g.join(60000);
                    again.send(BoardsQaTests.j("{'type':'resend'}"));
                    List<JsonObject> all = new ArrayList<>(got);
                    all.addAll(upTo(again, "noDecision"));
                    LiveTests.check(ofType(all, "gameOver").size() == 1, what + "the result comes exactly once: " + ofType(all, "gameOver").size());
                    LiveTests.check(ofType(all, "gameOver").get(0).get("eliminated").toString().contains("\"player\":\"You\""), what + "it lists you as out");
                    LiveTests.check(ofType(all, "gameOver").get(0).get("durationMs").equals(result[0].get("durationMs")), what + "with the length of the game as it was at the end");
                    LiveTests.check(ofType(all, "info").size() == 1, what + "and you are told why only once");
                }
                g.join(60000);
                LiveTests.check(result[0] != null && error[0] == null, what + "the others played on to the end, " + error[0]);
                LiveTests.check(result[0].get("eliminated").toString().contains("\"player\":\"You\",\"reason\":\"Conceded\"") && !String.valueOf(result[0].get("cast")).contains("Lightning Bolt"),
                        what + "you are out, and the old answer cast nothing: " + result[0].get("eliminated") + result[0].get("cast"));
            } finally {
                if (page != null) page.abort();
                if (again != null) again.abort();
                server.stop();
            }
        }
        leaveBackWon();
    }

    /** Two people: Ashling's connection is lost at her own question, you concede, and then her time runs out. She has won, and that is what she finds. */
    private static void leaveBackWon() throws Exception {
        final String what = "you conceded before her time was up: ";
        int[] port = { 0 };
        WebSocketServer server = server(3000, port);
        Channel yours = server.seat(1, "You"), hers = server.seat(2, "Ashling");
        server.start();
        String url = "ws://127.0.0.1:" + port[0] + "/";
        WebSocketClientChannel you = null, page = null, again = null;
        Thread answering = null;
        JsonObject[] result = { null };
        Throwable[] error = { null };
        try {
            you = new WebSocketClientChannel(url, 1);
            page = new WebSocketClientChannel(url, 2);
            String token = ScriptPolicy.str(upTo(page, "welcome").get(0), "token");
            Case c = new Case("a lost connection", 2, "activeplayer=p1", "p1hand=Lightning Bolt", "p1battlefield=Mountain");
            List<LiveGame.Seat> ss = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                forge.deck.Deck d = forge.deck.io.DeckSerializer.fromFile(LiveGame.deckFile(LiveTests.decksDir(), i == 0 ? "mono-green.dck" : "mono-red.dck"));
                ss.add(new LiveGame.Seat(i == 0 ? "You" : "Ashling", d.getName(), i == 0 ? yours : hers, d));
            }
            Thread g = new Thread(() -> {
                try { result[0] = LiveGame.play(".", ss, 7, c.board, forge.game.GameType.Constructed, 5, 0, Shortcuts.Options.OFF, AiStyles.Setup.NONE, Formats.Spec.CONSTRUCTED); }
                catch (Throwable e) { error[0] = e; }
            }, "leave-back-won-game");
            g.setDaemon(true);
            g.start();
            WebSocketClientChannel mine = you;
            BoardsQaTests.Bot me = new BoardsQaTests.Bot(d -> null), she = new BoardsQaTests.Bot(d -> null);
            Thread answers = new Thread(() -> {   // you, until the end
                JsonObject m;
                while ((m = mine.receive()) != null) {
                    JsonObject r = me.onMessage(m);
                    if (r != null) mine.send(r);
                }
            }, "leave-back-won-you");
            answering = answers;
            answers.setDaemon(true);
            answers.start();
            while (true) {
                JsonObject m = next(page, 30000);
                LiveTests.check(m != null, what + "her first priority comes, " + error[0]);
                if (BoardsQaTests.is(m, "priority") && BoardsQaTests.opt(m, "Cast Lightning Bolt") >= 0) break;
                JsonObject r = she.onMessage(m);
                if (r != null) page.send(r);
            }
            page.abort();
            Thread.sleep(300);
            LiveTests.check(g.isAlive(), what + "her question is still open");
            you.send(BoardsQaTests.concede());
            g.join(30000);
            LiveTests.check(result[0] != null && error[0] == null, what + "the game ends, " + error[0]);
            String listed = result[0].get("eliminated").toString();
            LiveTests.check("Ashling".equals(ScriptPolicy.str(result[0], "winner")) && listed.contains("\"player\":\"You\"") && !listed.contains("Ashling"), what + "she has won: " + result[0].get("winner") + listed);

            again = new WebSocketClientChannel(url, null, token);
            again.send(BoardsQaTests.j("{'type':'resend'}"));
            List<JsonObject> got = upTo(again, "noDecision");
            System.out.println("  " + what + got.stream().map(m -> ScriptPolicy.str(m, "type")).toList());
            LiveTests.check(ofType(got, "info").isEmpty(), what + "nobody says she is out: " + ofType(got, "info"));
            LiveTests.check(ofType(got, "decision").isEmpty(), what + "no question");
            LiveTests.check(got.get(0).has("rejoined") && got.get(0).has("state"), what + "welcome with the board");
            JsonObject s = got.get(0).getAsJsonObject("state");
            LiveTests.check(!seatOf(s, "Ashling").has("eliminated") && seatOf(s, "You").has("eliminated"), what + "the last board: you are out, she isn't: " + s.get("players"));
            LiveTests.check(ofType(got, "gameOver").size() == 1, what + "the result, once: " + ofType(got, "gameOver").size());
            JsonObject over = ofType(got, "gameOver").get(0), board = over.getAsJsonObject("state");
            LiveTests.check("Ashling".equals(ScriptPolicy.str(over, "winner")) && "Ashling".equals(ScriptPolicy.str(board, "you")) && !seatOf(board, "You").has("hand"),
                    what + "it is hers: she has won, on her own view of the board");

            LiveTests.check(over.get("durationMs").equals(result[0].get("durationMs")), what + "the length of the game as it was at the end: " + over.get("durationMs") + " / " + result[0].get("durationMs"));

            // the rematch: she is there, loses the connection at her question and is back: that question, not the old result
            result[0] = null;
            Thread g2 = new Thread(() -> {
                try { result[0] = LiveGame.play(".", ss, 8, c.board, forge.game.GameType.Constructed, 5, 0, Shortcuts.Options.OFF, AiStyles.Setup.NONE, Formats.Spec.CONSTRUCTED); }
                catch (Throwable e) { error[0] = e; }
            }, "leave-back-won-rematch");
            g2.setDaemon(true);
            g2.start();
            LiveTests.check(ofType(upTo(again, "decision"), "gameOver").isEmpty(), what + "the rematch begins without the old result, " + error[0]);
            again.abort();
            again = new WebSocketClientChannel(url, null, token);
            got = upTo(again, "decision");
            again.send(BoardsQaTests.j("{'type':'resend'}"));
            got.addAll(upTo(again, "decision"));   // (whatever was sent after the first one)
            LiveTests.check(got.get(0).has("rejoined") && ofType(got, "gameOver").isEmpty(), what + "back in the rematch: no old result: " + got.stream().map(m -> ScriptPolicy.str(m, "type")).toList());
            again.send(BoardsQaTests.concede());
            g2.join(30000);
            LiveTests.check(result[0] != null && error[0] == null && "You".equals(ScriptPolicy.str(result[0], "winner")), what + "the rematch ends by her concession, " + error[0]);
        } finally {
            for (WebSocketClientChannel w : new WebSocketClientChannel[] { you, page, again }) if (w != null) w.abort();
            if (answering != null) answering.interrupt();   // (abort() doesn't wake it)
            server.stop();
        }
    }

    /** One person at a table of two: answers every question, except that stopAt keeps one open. */
    private static final class Person {
        final WebSocketClientChannel page;
        final List<JsonObject> got = java.util.Collections.synchronizedList(new ArrayList<>());
        final BoardsQaTests.Bot bot = new BoardsQaTests.Bot(d -> null);
        volatile java.util.function.Predicate<JsonObject> stopAt;
        volatile JsonObject open;
        private final Thread reader;

        Person(String url, Integer seat, String token, java.util.function.Predicate<JsonObject> stopAt) {
            page = new WebSocketClientChannel(url, seat, token);
            this.stopAt = stopAt;
            Thread t = new Thread(() -> {
                JsonObject m;
                while ((m = page.receive()) != null) {
                    got.add(m);
                    if ("decision".equals(ScriptPolicy.str(m, "type")) && this.stopAt.test(m)) { open = m; continue; }
                    JsonObject r = bot.onMessage(m);
                    if (r != null) page.send(r);
                }
            }, "leave-rematch-page");
            reader = t;
            t.setDaemon(true);
            t.start();
        }

        List<JsonObject> of(String type) { synchronized (got) { return ofType(new ArrayList<>(got), type); } }

        void home() { page.abort(); reader.interrupt(); }   // (abort() alone doesn't wake its thread)

        void go() {   // answers the open question, and all that follow
            JsonObject d = open;
            open = null;
            stopAt = m -> false;
            JsonObject r = bot.onMessage(d);
            if (r != null) page.send(r);
        }
    }

    private static void until(java.util.function.BooleanSupplier ok, int ms, java.util.function.Supplier<String> what) throws Exception {
        for (long end = System.currentTimeMillis() + ms; !ok.getAsBoolean(); Thread.sleep(20)) LiveTests.check(System.currentTimeMillis() < end, what.get());
    }

    /**
     * Two people, a game and its rematch on the same seats. The first game is ended (as a draw, from outside) while You are asked,
     * so nobody reads any more what Ashling says. Then, before the rematch:
     */
    private enum Before { NOTHING, CONCEDED, CONCEDED_AT_THE_END, OLD_ANSWER, GONE, GONE_AND_READ, BACK, REMOVED, REMOVED_AND_READ }

    static void leaveRematch() throws Exception {
        List<String> wrong = new ArrayList<>();   // every case is tried: which ones fail is the point
        for (Before b : Before.values()) {
            try { leaveRematch(b); }
            catch (Exception | AssertionError e) { wrong.add(b + ": " + e.getMessage()); System.out.println("  WRONG " + b + ": " + e.getMessage()); }
        }
        try { leaveRematchLateBoard(); }
        catch (Exception | AssertionError e) { wrong.add("LATE_BOARD: " + e.getMessage()); System.out.println("  WRONG LATE_BOARD: " + e.getMessage()); }
        LiveTests.check(wrong.isEmpty(), "nothing of the last game counts in the rematch: " + wrong);
    }

    private static final int GONE_GRACE = 6000;

    /** Without a game: the result went out while the old game's thread was still busy, and that sends one more board. */
    private static void leaveRematchLateBoard() throws Exception {
        int[] port = { 0 };
        WebSocketServer server = server(60000, port);
        Channel seat = server.seat(1, "You");
        server.start();
        WebSocketClientChannel page = null;
        try {
            page = new WebSocketClientChannel("ws://127.0.0.1:" + port[0] + "/", 1);
            upTo(page, "welcome");
            String board = "'state':{'you':'You','stack':[],'players':[{'name':'You'}]}";
            seat.send(BoardsQaTests.j("{'type':'gameOver','winner':'You'," + board + "}"));
            seat.send(BoardsQaTests.j("{'type':'update'," + board + "}"));
            upTo(page, "update");
            page.send(BoardsQaTests.concede());
            page.send(BoardsQaTests.j("{'type':'resend'}"));
            upTo(page, "noDecision");   // the server has read both
            seat.onSettings(s -> { });
            page.send(BoardsQaTests.concede());   // and one before the new game has shown anything
            page.send(BoardsQaTests.j("{'type':'resend'}"));
            upTo(page, "noDecision");
            seat.send(BoardsQaTests.j("{'type':'decision','kind':'priority','seq':1,'options':[{'id':0,'label':'Pass'}]," + board + "}"));
            upTo(page, "decision");
            page.send(BoardsQaTests.j("{'seq':1,'choose':[0]}"));
            JsonObject read = next(seat, 5000);
            LiveTests.check(read != null && read.has("choose"), "a late board of the last game: the new game reads the new answer, not " + read);
            System.out.println("  LATE_BOARD: the new game reads " + read);
        } finally {
            if (page != null) page.abort();
            server.stop();
        }
    }

    private static void leaveRematch(Before b) throws Exception {
        boolean away = b == Before.GONE || b == Before.GONE_AND_READ, removed = b == Before.REMOVED || b == Before.REMOVED_AND_READ, out = away || removed;
        int[] port = { 0 };
        WebSocketServer server = server(b == Before.GONE ? GONE_GRACE : away ? 1500 : 60000, port);
        Channel yours = server.seat(1, "You"), hers = server.seat(2, "Ashling", "her-token");
        server.start();
        String url = "ws://127.0.0.1:" + port[0] + "/", what = b + ", ";
        Person you = null, she = null, back = null;
        JsonObject[] result = { null };
        Throwable[] error = { null };
        try {
            java.util.function.Predicate<JsonObject> main = m -> BoardsQaTests.is(m, "priority") && BoardsQaTests.opt(m, "Cast Lightning Bolt") >= 0;
            boolean atHers = b == Before.GONE_AND_READ || b == Before.REMOVED_AND_READ;
            you = new Person(url, 1, null, atHers ? m -> false : main);
            she = new Person(url, null, "her-token", atHers ? main : m -> false);
            LiveTests.seatsIn(server);
            Case c = new Case("a rematch", 2, atHers ? "activeplayer=p1" : "activeplayer=p0", "p0hand=Lightning Bolt", "p0battlefield=Mountain", "p1hand=Lightning Bolt", "p1battlefield=Mountain");
            List<LiveGame.Seat> ss = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                forge.deck.Deck d = forge.deck.io.DeckSerializer.fromFile(LiveGame.deckFile(LiveTests.decksDir(), i == 0 ? "mono-green.dck" : "mono-red.dck"));
                ss.add(new LiveGame.Seat(i == 0 ? "You" : "Ashling", d.getName(), i == 0 ? yours : hers, d));
            }
            Thread g = rematchGame(ss, 7, c.board, result, error);
            Person asked = atHers ? she : you, first = you, second = she;
            until(() -> asked.open != null, 30000, () -> what + "the question comes, " + error[0]);
            if (b == Before.CONCEDED) she.page.send(BoardsQaTests.concede());
            long gone = System.currentTimeMillis();
            if (away || b == Before.BACK) she.page.abort();
            if (removed) LiveTests.check(server.forfeit("her-token", null), what + "removed");
            Thread.sleep(300);
            if (!atHers) {   // over while you are asked: what she did stays unread
                Decider.forChannel(yours).game().setGameOver(forge.game.GameEndReason.Draw);
                you.go();
            }
            g.join(30000);
            LiveTests.check(!g.isAlive() && result[0] != null && error[0] == null, what + "the first game ends, " + error[0]);
            if (!atHers) LiveTests.check(!result[0].get("eliminated").toString().contains("Ashling"), what + "she wasn't out in the first game: " + result[0].get("eliminated"));
            until(() -> !first.of("gameOver").isEmpty(), 5000, () -> what + "your result comes");
            if (!out && b != Before.BACK) until(() -> !second.of("gameOver").isEmpty(), 5000, () -> what + "her result comes");
            if (b == Before.CONCEDED_AT_THE_END) she.page.send(BoardsQaTests.concede());
            if (b == Before.OLD_ANSWER) for (int i = 1; i < 4; i++) she.page.send(BoardsQaTests.j("{'seq':" + i + ",'choose':[0]}"));
            Thread.sleep(300);
            if (b == Before.GONE) Thread.sleep(Math.max(0, gone + GONE_GRACE * 2 / 3 - System.currentTimeMillis()));   // most of her time is over

            // the rematch, from the opening hands on: her first question stays open until the test answers it
            she.stopAt = m -> true;
            int before = she.of("decision").size();
            if (b == Before.BACK) back = new Person(url, null, "her-token", m -> true);
            Person her = back != null ? back : she;
            if (back != null) until(() -> !her.of("gameOver").isEmpty(), 5000, () -> what + "back, and the result is there");
            result[0] = null;
            long t0 = System.currentTimeMillis();
            Thread g2 = rematchGame(ss, 8, null, result, error);
            if (out) {
                g2.join(20000);
                LiveTests.check(!g2.isAlive(), what + "the rematch waits for a player who is gone");
                LiveTests.check(error[0] == null && "You".equals(ScriptPolicy.str(result[0], "winner")), what + "you win it: " + result[0] + ", " + error[0]);
                long since = System.currentTimeMillis() - gone;
                if (b == Before.GONE) LiveTests.check(since >= GONE_GRACE && since < GONE_GRACE * 3 / 2, what + "only the rest of her " + GONE_GRACE + " ms is waited for, not all of it again: " + since + " ms after she was gone");
                System.out.println("  " + b + ": " + since + " ms after she was gone, over after " + (System.currentTimeMillis() - t0) + " ms, " + result[0].get("eliminated"));
                return;
            }
            until(() -> her.open != null || !g2.isAlive(), 30000, () -> what + "her first question comes, " + error[0]);
            Thread.sleep(700);
            String kinds = her.of("decision").stream().map(m -> ScriptPolicy.str(m, "kind")).toList().toString();
            LiveTests.check(g2.isAlive(), what + "she is out of the rematch at once: " + result[0]);
            LiveTests.check(her.of("decision").size() == (back != null ? 1 : before + 1), what + "her first question waits for her own answer: " + kinds);
            LiveTests.check("mulligan".equals(ScriptPolicy.str(her.open, "kind")) || "confirm".equals(ScriptPolicy.str(her.open, "kind")), what + "it is one of the opening: " + her.open.get("kind"));
            JsonObject opening = her.open;
            her.stopAt = m -> BoardsQaTests.is(m, "priority");
            her.open = null;
            her.page.send(her.bot.onMessage(opening));
            until(() -> her.open != null || !g2.isAlive(), 30000, () -> what + "she plays on, " + error[0]);
            LiveTests.check(g2.isAlive() && !seatOf(her.open.getAsJsonObject("state"), "Ashling").has("eliminated"), what + "still in at her first priority: " + result[0]);
            System.out.println("  " + b + ": in the rematch, asked " + ScriptPolicy.str(opening, "kind") + ", then priority on turn " + her.open.getAsJsonObject("state").get("turn"));
            her.page.send(BoardsQaTests.concede());   // and in this game a concession counts
            g2.join(30000);
            LiveTests.check(!g2.isAlive() && error[0] == null && "You".equals(ScriptPolicy.str(result[0], "winner")), what + "her concession in the rematch counts: " + result[0] + ", " + error[0]);
        } finally {
            for (Person p : new Person[] { you, she, back }) if (p != null) p.home();
            server.stop();
        }
    }

    private static Thread rematchGame(List<LiveGame.Seat> ss, long seed, List<String> board, JsonObject[] result, Throwable[] error) {
        Thread g = new Thread(() -> {
            try { result[0] = LiveGame.play(".", ss, seed, board, forge.game.GameType.Constructed, 5, 0, Shortcuts.Options.OFF, AiStyles.Setup.NONE, Formats.Spec.CONSTRUCTED); }
            catch (Throwable e) { error[0] = e; }
        }, "leave-rematch-game");
        g.setDaemon(true);
        g.start();
        return g;
    }

    /** Without a game: a question, the connection is lost, and the player is back at (about) the moment the time runs out. */
    static void leaveBackEdge() throws Exception {
        final int grace = 400;
        int[] port = { 0 };
        WebSocketServer server = server(grace, port);
        Channel seat = server.seat(1, "You");
        server.start();
        String url = "ws://127.0.0.1:" + port[0] + "/";
        WebSocketClientChannel page = new WebSocketClientChannel(url, 1);
        int kept = 0, out = 0;
        try {
            String token = ScriptPolicy.str(upTo(page, "welcome").get(0), "token");
            for (int i = 0; i < 24; i++) {
                // the first is surely in time, the second surely late, the others around the moment (the server looks every 100 ms)
                int away = i == 0 ? 0 : i == 1 ? grace + 800 : grace - 40 + i * 8;
                String at = "round " + i + ", away " + away + " ms: ";
                seat.send(BoardsQaTests.j("{'type':'decision','kind':'priority','seq':" + (i + 1) + ",'options':[{'id':0,'label':'Pass'}],'state':{'you':'You','round':" + i + ",'stack':[],'players':[{'name':'You'}]}}"));
                upTo(page, "decision");
                JsonObject[] answer = { null };
                Thread game = new Thread(() -> answer[0] = seat.receive(), "leave-edge-game");
                game.setDaemon(true);
                game.start();
                page.abort();
                Thread.sleep(away);
                page = new WebSocketClientChannel(url, null, token);
                page.send(BoardsQaTests.j("{'seq':" + (i + 1) + ",'choose':[0]}"));   // sent either way
                page.send(BoardsQaTests.j("{'type':'resend'}"));
                game.join(15000);
                LiveTests.check(!game.isAlive(), at + "the game goes on");
                if (answer[0] != null) {
                    kept++;
                    List<JsonObject> got = upTo(page, "decision");
                    LiveTests.check(answer[0].has("choose") && got.get(got.size() - 1).get("seq").getAsInt() == i + 1 && ofType(got, "info").isEmpty() && got.get(0).has("state"), at + "in the game, with the question: " + answer[0] + got);
                    continue;
                }
                out++;
                List<JsonObject> got = upTo(page, "noDecision");
                LiveTests.check(ofType(got, "decision").isEmpty() && ofType(got, "info").size() == 1 && !got.get(0).has("state"), at + "out, no question and no old board: " + got);
                // the old answer isn't waiting for the next game: the next thing the game reads is what came after it
                page.send(BoardsQaTests.j("{'type':'newGame'}"));
                JsonObject read = null;
                for (int n = 0; n < 4 && read == null; n++) read = next(seat, 5000);   // (null: a lost connection of an earlier round is read first)
                LiveTests.check(read != null && "newGame".equals(ScriptPolicy.str(read, "type")), at + "the old answer doesn't reach the game: " + read);
                // the game's new board, and another visit: that board, and no second "you're out"
                seat.send(BoardsQaTests.j("{'type':'update','state':{'you':'You','round':" + i + ",'stack':[],'players':[{'name':'You','eliminated':true}]}}"));
                upTo(page, "update");
                page.abort();
                page = new WebSocketClientChannel(url, null, token);
                page.send(BoardsQaTests.j("{'type':'resend'}"));
                got = upTo(page, "noDecision");
                LiveTests.check(got.get(0).toString().contains("eliminated") && ofType(got, "info").isEmpty(), at + "the second time: the board, nothing said again: " + got);
            }
            // back after the end: the result on every visit, until the next game begins (which has no board yet), or its first board comes
            JsonObject end = BoardsQaTests.j("{'type':'gameOver','winner':'You','state':{'you':'You','stack':[],'players':[{'name':'You'}]}}");
            seat.send(end);
            for (int visit = 0; visit < 4; visit++) {
                if (visit == 2) seat.onSettings(s -> { });   // what LiveGame.play does first
                if (visit == 3) { seat.send(end); seat.send(BoardsQaTests.j("{'type':'update','state':{'you':'You','stack':[],'players':[{'name':'You'}]}}")); }
                page.abort();
                page = new WebSocketClientChannel(url, null, token);
                page.send(BoardsQaTests.j("{'type':'resend'}"));
                List<JsonObject> got = upTo(page, "noDecision");
                LiveTests.check("welcome".equals(ScriptPolicy.str(got.get(0), "type")) && got.get(0).has("state") == (visit != 2) && ofType(got, "info").isEmpty()
                        && ofType(got, "gameOver").size() == (visit < 2 ? 1 : 0), "after the end, visit " + visit + ": " + got);
            }
            // the time runs out, and they are only back when the next game has begun: that one they aren't out of
            seat.send(BoardsQaTests.j("{'type':'decision','kind':'priority','seq':99,'options':[{'id':0,'label':'Pass'}],'state':{'you':'You','stack':[],'players':[{'name':'You'}]}}"));
            page.abort();
            LiveTests.check(next(seat, 15000) == null, "the time ran out");
            seat.onSettings(s -> { });
            page = new WebSocketClientChannel(url, null, token);
            page.send(BoardsQaTests.j("{'type':'resend'}"));
            List<JsonObject> fresh = upTo(page, "noDecision");
            LiveTests.check(fresh.size() == 2 && fresh.get(0).has("rejoined") && !fresh.get(0).has("state"), "back between the rematch and its first board: nothing of the last game: " + fresh);
        } finally {
            page.abort();
            server.stop();
        }
        System.out.println("  back around the limit: " + kept + " in time, " + out + " too late");
        LiveTests.check(kept > 0 && out > 0, "both happened: " + kept + ", " + out);
    }

    /** How many stand-in answers this seat has had at this point of the game. */
    private static int standIns(Player p) {
        try {
            java.lang.reflect.Field seat = Decider.class.getDeclaredField("goneSeat"), asked = GoneSeat.class.getDeclaredField("asked");
            seat.setAccessible(true);
            asked.setAccessible(true);
            return asked.getInt(seat.get(Decider.forPlayer(p.getGame(), p)));
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    /**
     * The limit stops "You may play the exiled card" while the face-down card is face up for the question: it is face down again.
     * The same with you deciding for Ashling (Word of Command): nobody controls her afterwards.
     */
    static void leaveSecret() throws Exception {
        for (boolean control : new boolean[] { false, true }) {
            Case c = new Case(control ? "you decide for another player" : "a question about a face-down exiled card", 4, "p1hand=Grizzly Bears");
            c.expect = "once?";
            c.leaveAt = d -> ScriptPolicy.str(d, "prompt").contains("once?");
            String[] seen = { "never stopped at that question" };
            boolean[] put = { false };
            onStack(c, (sa, p) -> {
                forge.game.Game g = p.getGame();
                Player ashling = g.getPlayers().stream().filter(x -> x.getName().equals("Ashling")).findFirst().get();
                forge.game.card.Card bears = ashling.getCardsIn(forge.game.zone.ZoneType.Hand).get(0), host = sa.getHostCard();
                ask(sa, p, "Heads or tails, once?");
                bears = g.getAction().exile(bears, null, null);
                bears.turnFaceDown(true);
                host.addRemembered(bears);
                SpellAbility play = forge.game.ability.AbilityFactory.getAbility("DB$ Play | Defined$ Remembered | Optional$ True | WithoutManaCost$ True"
                        + (control ? " | Controller$ Opponent | ControlledByPlayer$ You" : ""), host);
                play.setActivatingPlayer(p);
                for (int i = 0, stops = 0; i < 1000 && stops < 8; i++) {
                    int before = standIns(p);
                    try { play.resolve(); }
                    catch (RuntimeException | Error e) {
                        forge.game.LeftGameStop stop = GoneSeat.in(e);
                        if (stop == null) throw e;
                        stops++;
                        // the effect's first answer picks the card, then it is turned up and the question comes: stopped at the first one, shift the count
                        if (before >= GoneSeat.LIMIT) { ask(sa, p, "one more"); continue; }
                        put[0] = bears.isFaceDown() && !forge.game.SecretExile.isOpen(bears) && ashling.getControllingPlayer() == null && ashling.getPaidForSA() == null;
                        seen[0] = "face down " + bears.isFaceDown() + ", still open " + forge.game.SecretExile.isOpen(bears) + ", controlled by " + ashling.getControllingPlayer() + " (round " + i + ")";
                        break;
                    }
                }
                host.removeRemembered(bears);
            });
            String w = c.run().wrong();
            System.out.println("      " + c.what + ": " + seen[0]);
            LiveTests.check(put[0], c.what + ": after the stop: " + seen[0]);
            LiveTests.check(w == null, String.valueOf(w));
        }
    }

    /** Fact or Fiction: your opponent, a person, leaves over the piles: you are asked nothing more, the end screen comes. */
    static void leaveOther() throws Exception {
        Case c = new Case("an opponent's Fact or Fiction, you make the piles", 2, "activeplayer=p1", "p1hand=Fact or Fiction", "p1battlefield=Island;Island;Island;Island");
        List<String> later = java.util.Collections.synchronizedList(new ArrayList<>());
        c.rival = d -> { if (c.at != null) later.add(ScriptPolicy.str(d, "kind") + ": " + ScriptPolicy.str(d, "prompt")); return cast(d, "Cast Fact or Fiction"); };
        c.leaveAt = nth(1);
        c.expect = "piles";
        all(List.of(c));
        LiveTests.check(later.isEmpty(), "the one who stays is asked nothing after the end: " + later);
    }

    /** Leave at "choose a companion", before anything is dealt, with four and with two players: no internal error for the others. */
    static void leaveCompanion() throws Exception {
        List<Case> cs = new ArrayList<>();
        for (int seats : new int[] { 4, 2 }) for (String way : new String[] { "concede", "gone" }) {
            Case c = new Case("the companion question", seats);
            c.board = null;
            c.way = way;
            c.expect = "companion";
            c.deck = new forge.deck.Deck("companion");
            c.deck.getMain().add("Forest", 30);
            c.deck.getMain().add("Grizzly Bears", 30);
            c.deck.getOrCreate(forge.deck.DeckSection.Sideboard).add("Lurrus of the Dream-Den", 1);
            c.leaveAt = d -> true;   // the first question of all
            cs.add(c);
            c = new Case("The Prismatic Piper's colour", seats);
            c.board = null;
            c.way = way;
            c.expect = "color";
            c.spec = Formats.Spec.COMMANDER;
            c.deck = new forge.deck.Deck("piper");
            c.deck.getMain().add("Forest", 99);
            c.deck.getOrCreate(forge.deck.DeckSection.Commander).add("The Prismatic Piper", 1);
            c.leaveAt = d -> true;
            cs.add(c);
        }
        all(cs);
    }

    /**
     * Beside the watchdog, with its own pauses: how long a pause and a look at the game's thread really take, how many looks there
     * are before the notice about an AI may come (it needs 10), and when a notice comes.
     */
    private static void lookLikeTheWatchdog(Case c, Thread game) {
        long notice = Long.getLong("mtgar.watchdog.noticeMs"), stuck = Long.getLong("mtgar.watchdog.stuckMs"), pause = Math.min(2000, stuck / 10 / 4);
        Thread t = new Thread(() -> {
            long t0 = System.nanoTime(), sleepMax = 0, sleepSum = 0, lookMax = 0, lookSum = 0;
            int all = 0, inTime = 0, seen = c.notices.size();
            while (c.result == null && c.error == null && (System.nanoTime() - t0) / 1_000_000 < stuck * 2) {
                long a = System.nanoTime();
                try { Thread.sleep(pause); } catch (InterruptedException e) { return; }
                long b = System.nanoTime();
                game.getStackTrace();
                long d = System.nanoTime(), at = (d - t0) / 1_000_000;
                all++;
                sleepSum += b - a; sleepMax = Math.max(sleepMax, b - a); lookSum += d - b; lookMax = Math.max(lookMax, d - b);
                if (at > Math.min(notice, stuck) / 2 && at <= notice) inTime++;
                for (; seen < c.notices.size(); seen++) System.out.println("  MEASURED notice after " + at + " ms, looks so far " + inTime + ": " + c.notices.get(seen));
            }
            System.out.printf(java.util.Locale.ROOT, "  MEASURED waits %s: notice %d ms, stuck %d ms; a pause of %d ms took %.1f on average, %.1f at most; a look %.2f on average, %.2f at most; looks before the notice: %d (10 needed)%n",
                    WAITS, notice, stuck, pause, sleepSum / 1e6 / Math.max(1, all), sleepMax / 1e6, lookSum / 1e6 / Math.max(1, all), lookMax / 1e6, inTime);
        }, "measure-leave");
        t.setDaemon(true);
        t.start();
    }

    /** A loop that asks nothing and that nobody knows, while others play on: stopped, and nobody blames an AI or calls it your draw. */
    static void leaveStuck() throws Exception {
        LiveTests.check(!GameWatchdog.inAi(new Throwable().getStackTrace()) && GameWatchdog.inAi(new StackTraceElement[] {
                new StackTraceElement("java.util.HashMap", "get", null, 1), new StackTraceElement("forge.ai.AiController", "chooseSpellAbilityToPlay", null, 1) }), "an AI's thinking is told from a loop");
        System.setProperty("mtgar.watchdog.stuckMs", REAL_WAITS ? "180000" : "" + 4000 * WAIT_X);
        System.setProperty("mtgar.watchdog.noticeMs", REAL_WAITS ? "120000" : "" + 3000 * WAIT_X);
        try {
            for (int i = 0; i < 3; i++) {
                boolean honest = i > 0, slept = i == 2;
                Case c = new Case(slept ? "the PC sleeps for 20 minutes during a long effect" : honest ? "a long effect that ends by itself" : "a loop without a question", 4);
                c.expect = "once?";
                boolean[] enough = { false };
                if (honest && REAL_WAITS) break;
                onStack(c, (sa, p) -> {
                    ask(sa, p, "Heads or tails, once?");
                    if (!honest) lookLikeTheWatchdog(c, Thread.currentThread());
                    long t0 = System.currentTimeMillis(), last = t0;
                    for (int n = 0; !enough[0] && System.currentTimeMillis() - t0 < (REAL_WAITS ? 380000 : (honest ? 9000 : 15000) * WAIT_X); ) {
                        if (!honest || System.currentTimeMillis() - last < 1000) continue;
                        last = System.currentTimeMillis();   // an honest one shows what it does
                        p.getGame().fireEvent(new forge.game.event.GameEventAddLog(forge.game.GameLogEntryType.INFORMATION, "still working"));
                        if (++n == 3 && slept) GameWatchdog.testAhead += 20 * 60_000;
                    }
                    if (!honest) return;
                    try { Thread.sleep(300); } catch (InterruptedException e) { return; }   // the last notice is still on its way
                    c.during = List.copyOf(c.notices);   // after this an AI may really think longer than this test's 3 s
                });
                c.leaveAt = d -> ScriptPolicy.str(d, "prompt").contains("once?");
                if (honest) {
                    String w = c.run().wrong();
                    LiveTests.check(w == null, String.valueOf(w));   // also: an event every second and nobody's AI is thinking, so none is blamed
                    LiveTests.check(c.during != null, c.what + ": the effect ended by itself");
                    LiveTests.check(GameWatchdog.testAhead > 0 == slept, "the clock jumped");
                    continue;
                }
                Thread free = new Thread(() -> { try { while (c.result == null && c.error == null) Thread.sleep(50); } catch (InterruptedException e) { return; } enough[0] = true; });
                free.setDaemon(true);
                free.start();
                c.run();
                LiveTests.check(c.at != null && c.result != null && c.ms < (REAL_WAITS ? 370000 : 14000 * WAIT_X), "stopped before it ended by itself (" + c.ms + " ms), " + c.error);
                LiveTests.check(c.result.has("stuck") && c.result.get("winner").isJsonNull() && c.result.get("eliminated").toString().contains("\"player\":\"You\",\"reason\":\"Conceded\""), "you conceded, nobody won: " + c.result.get("eliminated") + c.result.get("stoppedBy"));
                LiveTests.check(!c.notices.toString().contains("AI"), "no AI player is blamed: " + c.notices);
                JsonObject rec = ValuePack.buildRecord(List.of("You", "Ashling", "Brannoc", "Corvina"), List.of("a", "b", "c", "d"), null, false, c.result, 7, null, false, 0);
                LiveTests.check("loss".equals(ScriptPolicy.str(rec, "result")) && ScriptPolicy.str(rec, "how").startsWith("Conceded"), "My stats: " + rec.get("result") + " " + rec.get("how"));
            }
        } finally {
            GameWatchdog.testAhead = 0;
            System.clearProperty("mtgar.watchdog.stuckMs");
            System.clearProperty("mtgar.watchdog.noticeMs");
        }
    }

    /**
     * The game is over, but the effect you left at works on and on, and shows what it does. The result comes anyway, and it is the
     * last this game says: nothing follows it, and nothing gets into the rematch.
     */
    static void leaveBusy() throws Exception {
        Case c = new Case("the thread stays busy after the end", 2);
        c.expect = "once?";
        var before = new java.util.concurrent.atomic.AtomicInteger();   // the steps the effect did before the result
        var later = new java.util.concurrent.atomic.AtomicInteger();    // and after it
        c.leaveAt = d -> {
            if (c.result == null) return ScriptPolicy.str(d, "prompt").contains("once?");
            if (!BoardsQaTests.is(d, "priority")) return false;
            // the rematch alone can be over before the effect does its next step: it waits for some of them
            try { for (long t0 = System.currentTimeMillis(); later.get() < 10 && System.currentTimeMillis() - t0 < 8000; ) Thread.sleep(20); } catch (InterruptedException e) { return true; }
            return true;
        };
        c.rematch = true;
        List<String> after = java.util.Collections.synchronizedList(new ArrayList<>());
        java.util.concurrent.atomic.AtomicBoolean over = new java.util.concurrent.atomic.AtomicBoolean();
        java.util.concurrent.atomic.AtomicReference<Thread> old = new java.util.concurrent.atomic.AtomicReference<>();   // the old game's thread
        onStack(c, (sa, p) -> {
            old.compareAndSet(null, Thread.currentThread());
            Decider mine = Decider.forPlayer(p.getGame(), p);
            ask(sa, p, "Heads or tails, once?");
            long t0 = System.currentTimeMillis();
            while (c.second == null && c.error == null && System.currentTimeMillis() - t0 < 17000) {
                p.getGame().fireEvent(new forge.game.event.GameEventCombatEnded(List.of(), List.of()));
                mine.note("notice", "still here");
                mine.pushState("StillHere");
                (over.get() ? later : before).incrementAndGet();
                try { Thread.sleep(50); } catch (InterruptedException e) { return; }
            }
        });
        Function<Channel, Channel> stacked = c.wrap;
        c.wrap = inner -> stacked.apply(new Channel() {
            @Override public void send(JsonObject m) {
                // the rematch has fights of its own: what comes from the old game is known by its thread
                if (over.get()) after.add((Thread.currentThread() == old.get() ? "OLD GAME: " : "") + ScriptPolicy.str(m, "type") + " " + ScriptPolicy.str(m, "event") + " " + ScriptPolicy.str(m, "text"));
                if ("gameOver".equals(ScriptPolicy.str(m, "type"))) over.set(true);
                inner.send(m);
            }
            @Override public JsonObject receive() { return inner.receive(); }
        });
        long[] took = { 0 };
        c.onResult = () -> took[0] = System.currentTimeMillis() - c.leftAt;
        c.run();
        System.out.println("      result " + took[0] + " ms after you left; steps before the result " + before + ", after it " + later + "; sent after it (the rematch): " + after);
        LiveTests.check(c.result != null && c.error == null && took[0] > 0 && took[0] < 9000, "the result came without waiting for the thread (" + took[0] + " ms), " + c.error);
        LiveTests.check("Ashling".equals(ScriptPolicy.str(c.result, "winner")) && !c.result.has("timedOut"), "and it is the right one: " + c.result.get("winner"));
        LiveTests.check(before.get() > 0 && later.get() >= 10, "the effect worked on after the result, during the rematch: " + before + ", " + later);
        LiveTests.check(c.second != null && "Ashling".equals(ScriptPolicy.str(c.second, "winner")), "the rematch was played and ended when you left it: " + c.second);
        for (String m : after) LiveTests.check(!m.startsWith("OLD GAME") && !m.contains("still here") && !m.contains("StillHere"), "nothing of the old game follows its result: " + m);

        // an error after the end: the result stands; not when the memory or the stack ran out, and not when there is no result yet
        forge.game.Game g = c.game;
        GoneSeat.run(g, () -> { throw new IllegalStateException("test: the rest of an effect"); });
        LiveTests.check(!stands(g, new RuntimeException(new StackOverflowError("test"))), "a stack overflow is never taken for that");
        forge.game.Game open = g.getMatch().createGame();
        open.setAge(forge.game.GameStage.GameOver);
        LiveTests.check(!stands(open, new IllegalStateException("test: the end itself failed")), "without a result there is nothing that stands");
    }

    private static boolean stands(forge.game.Game g, RuntimeException e) {
        try { GoneSeat.run(g, () -> { throw e; }); } catch (RuntimeException x) { return false; }
        return true;
    }

    /**
     * SG-1: Shahrazad's game inside the game. When it ended nobody asked you anything for turns, the seat still belonged to it. After it
     * you are asked on your own turn in the main game, play a land, take it back, play it again, attack, and conceding ends the game.
     */
    static void subgameBack() throws Exception {
        List<String> bad = new ArrayList<>();
        for (String what : new String[] { "she runs out of cards in the subgame", "End turn pressed in the subgame", "you concede the subgame",
                "The Countdown Is at One, a draw", "a subgame in the subgame", "two people", "two people, she concedes the subgame",
                "four players, you concede the subgame", "your connection is gone in the subgame" }) {
            String w = subgame(what);
            if (w != null) { bad.add(w); System.out.println("      WRONG: " + w); }
        }
        LiveTests.check(bad.isEmpty(), String.join("\n    ", bad));
    }

    private static String subgame(String what) throws Exception {
        boolean endTurn = what.startsWith("End turn"), quit = what.contains("you concede"), draw = what.contains("draw"), nested = what.startsWith("a subgame"),
                people = what.startsWith("two people"), sheQuits = what.contains("she concedes"), four = what.startsWith("four"), gone = what.contains("gone");
        String spell = draw ? "The Countdown Is at One" : "Shahrazad", mine = "Forest", cards = ";Forest;Forest;Forest;Forest";
        if (draw) mine = "Mountain;Flame Rift";
        if (nested) mine = "Plains;Shahrazad";
        String lib = String.join(";", java.util.Collections.nCopies(draw || nested ? 12 : 20, mine));
        Case c = new Case(what, four ? 4 : 2, "p0hand=" + spell + ";Swamp", "p0battlefield=" + (draw ? "Mountain;Mountain;Mountain;Mountain;Mountain" : "Plains;Plains") + ";Grizzly Bears",
                "p1battlefield=Forest", "p0library=" + lib, "p1library=Forest;Forest;Forest;Forest;Forest" + cards + (nested ? cards : "") + (draw ? ";" + lib.replace("Flame Rift", "Mountain") : ""));
        Channel[] seat = { null, null };
        c.wrap = inner -> seat[0] = inner;
        c.rivalWrap = inner -> seat[1] = inner;
        List<Integer> depths = java.util.Collections.synchronizedList(new ArrayList<>());   // how deep in subgames each question was
        List<String> back = new ArrayList<>();
        int[] rivalBack = { 0 }, life = { 0, 0 };
        boolean[] did = new boolean[6];   // the land, taken back, the land again, attacked, conceded the subgame; the rival conceded it
        Function<Integer, Integer> deep = i -> {
            int n = 0;
            for (forge.game.Game g = Decider.forChannel(seat[i]).game(); g != null && g.getMaingame() != null; g = g.getMaingame()) n++;
            return n;
        };
        java.util.function.BooleanSupplier main = () -> depths.contains(1) && deep.apply(0) == 0;
        c.play = d -> {
            int n = deep.apply(0);
            depths.add(n);
            if (n > 0) {
                if (quit && !did[4] && BoardsQaTests.is(d, "priority")) { did[4] = true; return BoardsQaTests.concede(); }
                JsonObject r = nested && n == 1 && !depths.contains(2) ? cast(d, "Cast Shahrazad") : draw ? cast(d, "Cast Flame Rift") : null;
                if (r == null && (draw || nested)) r = cast(d, "Play ");
                if (r == null && endTurn && BoardsQaTests.is(d, "priority")) {
                    r = BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Pass"));
                    r.add("smartStops", BoardsQaTests.j("{'enabled':true,'endTurn':true}"));
                }
                return r;
            }
            if (!main.getAsBoolean()) return cast(d, "Cast " + spell);
            if (back.isEmpty()) {
                life[0] = BoardsQaTests.player(d.getAsJsonObject("state"), "You").get("life").getAsInt();
                life[1] = BoardsQaTests.player(d.getAsJsonObject("state"), "Ashling").get("life").getAsInt();
            }
            back.add(ScriptPolicy.str(d, "kind") + " on turn " + BoardsQaTests.turn(d) + " of " + ScriptPolicy.str(d.getAsJsonObject("state"), "activePlayer"));
            if (did[0] && !did[1] && d.has("undo") && d.getAsJsonObject("undo").get("can").getAsBoolean()) {
                did[1] = true;
                JsonObject r = new JsonObject();
                r.addProperty("seq", d.get("seq").getAsInt());
                r.addProperty("undo", true);
                return r;
            }
            JsonObject r = cast(d, "Play Swamp");
            if (r != null) { if (did[0]) did[2] = did[1]; did[0] = true; return r; }
            if (BoardsQaTests.is(d, "attack") && BoardsQaTests.opt(d, "Grizzly Bears") >= 0 && did[0]) { did[3] = true; return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Grizzly Bears")); }
            return null;
        };
        if (people) c.rival = d -> {
            int n = deep.apply(1);
            if (n > 0 && sheQuits && !did[5] && BoardsQaTests.is(d, "priority")) { did[5] = true; return BoardsQaTests.concede(); }
            if (n == 0 && depths.contains(1)) rivalBack[0]++;
            return null;
        };
        // two people: you stay until she has been asked in the main game too
        c.leaveAt = d -> gone ? deep.apply(0) == 1 && BoardsQaTests.is(d, "priority") : main.getAsBoolean() && did[3] && BoardsQaTests.is(d, "priority") && (!people || rivalBack[0] > 0);
        if (gone) { c.way = "gone"; Function<JsonObject, Boolean> at = c.leaveAt; c.leaveAt = d -> { boolean now = at.apply(d); if (now) depths.add(1); return now; }; }
        c.maxTurns = 9;
        c.run();
        System.out.println("      how deep the questions were: " + depths + "; back in the main game: " + back + "; life You " + life[0] + ", Ashling " + life[1]
                + (people ? "; she was asked " + rivalBack[0] + " times after it" : ""));
        if (!depths.contains(1) || nested && !depths.contains(2)) return what + ": BOARD NOT REACHED, no subgame began (" + depths + ")";
        String w = c.wrong();
        if (gone) return w;
        if (back.isEmpty()) return what + ": never asked again in the main game (result " + c.result + ")";
        if (!back.get(0).endsWith("on turn 1 of You")) return what + ": first asked later than on your own turn: " + back;
        if (!did[0] || !did[1] || !did[2] || !did[3]) return what + ": land, undo, land again, attack: " + java.util.Arrays.toString(did) + ", " + back;
        int you = quit ? 15 : 30, she = quit || draw ? 30 : 15;   // half of 30 for who didn't win (The Countdown takes none)
        if (!four && !people && !nested && (life[0] != you || life[1] != she)) return what + ": life after the subgame: You " + life[0] + ", Ashling " + life[1] + ", not " + you + " and " + she;
        return w;
    }
}
