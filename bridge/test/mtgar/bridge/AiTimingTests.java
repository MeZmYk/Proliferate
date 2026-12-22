// mtg-ar bridge tests. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.BoardsQaTests.concede;
import static mtgar.bridge.BoardsQaTests.many;
import static mtgar.bridge.BoardsQaTests.turn;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import com.google.common.eventbus.AllowConcurrentEvents;
import com.google.common.eventbus.Subscribe;
import com.google.gson.JsonObject;

import forge.game.Game;
import forge.game.GameType;
import forge.game.event.GameEvent;
import forge.game.event.GameEventAttackersDeclared;
import forge.game.event.GameEventSpellAbilityCast;
import forge.game.event.GameEventTurnPhase;
import forge.game.phase.PhaseType;
import forge.game.player.Player;

/**
 * 0.3.3 (checklist AI-1, AI-1b, D-168): an AI that runs out of its thinking time on a big board still acts. Four players, the
 * AI's own turn, the app's limits (2 s Standard, 3 s Strong). They depend on the PC's speed, so run them alone:
 *   ALONE=1 fix3.sh &lt;area&gt; aiTimingAttack aiTimingMain       other sizes: JAVA_TOOL_OPTIONS=-Dai.creatures=10,15,25
 *   aiTimingAttack   15 and 25 big creatures against as many small ones, 400 life: holding everybody back is never right, so it attacks
 *   aiTimingMain     seven spells in hand and mana for them: it casts at least one, Standard and Strong
 *   aiTimingWipe     how long the AI needs to decide about Wrath of God with 60 creatures on each of four sides (F-65)
 *   aiLatePlay       the time runs out while a second play is looked at: the first one, already found, isn't thrown away
 * Each line prints how long the decision took: when it is under the limit, the board says nothing about running out of time.
 */
final class AiTimingTests {
    private AiTimingTests() {}

    static final String[][] TESTS = { { "aiTimingAttack", "named" }, { "aiTimingMain", "named" }, { "aiTimingWipe", "named" }, { "aiLatePlay", "named" } };

    static void run(String name) throws Exception {
        switch (name) {
            case "aiTimingAttack" -> attack();
            case "aiTimingMain" -> mainPhase();
            case "aiTimingWipe" -> wipe();
            case "aiLatePlay" -> latePlay();
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }

    private static final String[] NAMES = { "You", "Opponent", "Third", "Fourth" };

    /** Passes until turn 3; measures the AI's turn 2 from the events of the game thread. */
    static final class Clock extends BoardsQaTests.Bot {
        private Game game;
        private long last = System.nanoTime();
        volatile long attackMs, longestMs, turnMs;
        private long turnStart;
        volatile int attackers = -1;
        final boolean wipe;
        final List<String> wipes = new ArrayList<>();
        final List<String> casts = Collections.synchronizedList(new ArrayList<>());

        Clock(boolean wipe) { super(d -> d.has("state") && (wipe || turn(d) >= 3) ? concede() : null); this.wipe = wipe; }

        @Override
        public synchronized JsonObject onMessage(JsonObject msg) {
            if (game == null && server != null) {
                Decider d = Decider.forChannel(server);
                Game g = d == null ? null : d.game();
                if (g != null) { game = g; g.subscribeToEvents(this); if (wipe) askWipe(); }
            }
            return super.onMessage(msg);
        }

        /** The game thread waits for this answer, so nothing else uses the game; there is no time limit on this thread. */
        private void askWipe() {
            Player ai = null;
            for (Player p : game.getPlayers()) if (p.getName().equals("Opponent")) ai = p;
            forge.game.spellability.SpellAbility sa = ai.getCardsIn(forge.game.zone.ZoneType.Hand).get(0).getFirstSpellAbility();
            sa.setActivatingPlayer(ai);
            for (int life : new int[] { 1000, 40, 40, 40 }) {
                ai.setLife(life, null);
                forge.ai.AiCache.clear();
                long t = System.nanoTime();
                forge.ai.AiPlayDecision d = forge.ai.ability.DestroyAllAi.doMassRemovalLogic(ai, sa).decision();
                wipes.add(life + " life: " + d + " in " + (System.nanoTime() - t) / 1_000_000 + " ms");
            }
        }

        @Subscribe
        @AllowConcurrentEvents
        public void on(GameEvent e) {
            Game g = game;
            if (g == null || g.getPhaseHandler().getTurn() != 2) { last = System.nanoTime(); return; }
            long now = System.nanoTime(), ms = (now - last) / 1_000_000;
            last = now;
            longestMs = Math.max(longestMs, ms);
            if (turnStart == 0) turnStart = now;
            turnMs = (now - turnStart) / 1_000_000;
            PhaseType phase = g.getPhaseHandler().getPhase();
            if (e instanceof GameEventTurnPhase p && p.phase() == PhaseType.COMBAT_DECLARE_ATTACKERS && attackers < 0) attackers = 0;
            if (e instanceof GameEventAttackersDeclared a) { attackers = a.attackersMap().size(); attackMs = ms; }
            Player turn = g.getPhaseHandler().getPlayerTurn();
            if (e instanceof GameEventSpellAbilityCast c && c.sa().isSpell() && turn != null && "Opponent".equals(c.si().getActivatingPlayer().getName()))
                casts.add(c.sa().getHostCard() + " " + phase + " after " + ms + " ms");
        }
    }

    private static Clock play(boolean strong, int creatures, String mine, String theirs, String hand) throws Exception {
        return play(strong, creatures, mine, theirs, hand, false);
    }

    private static Clock play(boolean strong, int creatures, String mine, String theirs, String hand, boolean wipe) throws Exception {
        List<String> b = new ArrayList<>(List.of("turn=1", "activeplayer=p0", "activephase=END_OF_TURN", "removesummoningsickness=true"));
        String lands = many("Plains", 4) + ";" + many("Island", 4) + ";" + many("Swamp", 4) + ";" + many("Mountain", 3) + ";" + many("Forest", 3);
        for (int i = 0; i < 4; i++) {
            b.add("p" + i + "life=" + (i == 1 ? 400 : 60));
            b.add("p" + i + "hand=" + (i == 1 ? hand : ""));
            b.add("p" + i + "library=" + many("Wastes", 20));
            b.add("p" + i + "battlefield=" + lands + ";" + many(i == 1 ? mine : theirs, creatures));
        }
        Clock you = new Clock(wipe);
        List<LiveGame.Seat> seats = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            Channel ch = null;
            if (i == 0) {
                QueueChannel[] pair = QueueChannel.pair();
                LiveTests.runClient(pair[1], you);
                you.server = pair[0];
                ch = pair[0];
            }
            seats.add(new LiveGame.Seat(NAMES[i], i % 2 == 0 ? "mono-green.dck" : "mono-red.dck", ch));
        }
        CompletableFuture<JsonObject> done = new CompletableFuture<>();
        Thread t = new Thread(() -> {
            try {
                done.complete(LiveGame.play(LiveTests.decksDir(), seats, 42, b, GameType.Constructed, 0, 240,
                        new Shortcuts.Options(false, false, strong ? 3 : 2, strong), AiStyles.Setup.NONE));
            } catch (Throwable e) { done.completeExceptionally(e); }
        }, "timing-game");
        t.setDaemon(true);
        t.start();
        done.get(330, TimeUnit.SECONDS);
        return you;
    }

    /** A play whose check only ends when the AI's time is up; before that it can take a card out of the AI's hand. */
    private static forge.game.spellability.SpellAbility endless(forge.game.card.Card host, Runnable first, Runnable late) {
        return new forge.game.spellability.SpellAbility(host, new forge.game.cost.Cost("1", true)) {
            private boolean started;
            @Override public boolean canPlay() {
                if (over) return false;
                if (!"Game AI Eval".equals(Thread.currentThread().getName())) return true; // the game thread only collects it
                if (!started) { started = true; first.run(); }
                while (true) {
                    try { forge.util.AITimeoutTracker.check(); }
                    catch (forge.util.AITimeoutTracker.Expired e) { late.run(); throw e; }
                    try { Thread.sleep(2); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                }
            }
            @Override public void resolve() {}
        };
    }

    /** Set after the last round of {@link #askLate}: its endless play stays on the Forest. */
    private static volatile boolean over;

    private static void latePlay() throws Exception {
        over = false;
        List<String> got = Collections.synchronizedList(new ArrayList<>());
        boolean[] asked = { false };
        BoardsQaTests.Bot you = new BoardsQaTests.Bot(d -> d.has("state") && turn(d) >= 3 ? concede() : null) {
            @Override
            public synchronized JsonObject onMessage(JsonObject msg) {
                Decider d = asked[0] || server == null ? null : Decider.forChannel(server);
                Game g = d == null ? null : d.game();
                if (g != null) {
                    asked[0] = true;
                    g.subscribeToEvents(new Object() {
                        @Subscribe
                        public void on(GameEventTurnPhase e) {
                            Player ai = g.getPhaseHandler().getPlayerTurn();
                            if (!got.isEmpty() || e.phase() != PhaseType.MAIN2 || ai == null || !"Opponent".equals(ai.getName())) return;
                            try { askLate(ai, got); } catch (Throwable x) { got.add("FAILED " + x); x.printStackTrace(System.out); }
                        }
                    });
                }
                return super.onMessage(msg);
            }
        };
        List<String> b = List.of("turn=1", "activeplayer=p0", "activephase=END_OF_TURN", "p0life=20", "p1life=20", "p0hand=", "p1hand=", "p0battlefield=Forest",
                "p1battlefield=Forest;Forest;Forest", "p0library=" + many("Wastes", 9), "p1library=" + many("Wastes", 9));
        BoardsQaTests.play(b, 60, new BoardsQaTests.S("You", you), new BoardsQaTests.S("Opponent", null));
        System.out.println("  " + got);
        LiveTests.check(got.equals(List.of("[Grizzly Bears]", "[]", "0 plays, interrupt kept", "Strong [Grizzly Bears]")),
                "the Bears found in time, nothing once the Bears are gone, an interrupt is kept, Strong casts them too: " + got);
    }

    @SuppressWarnings("unchecked")
    private static void askLate(Player ai, List<String> got) throws Exception {
        forge.ai.AiController brain = ((forge.ai.PlayerControllerAi) ai.getController()).getAi();
        java.lang.reflect.Method choose = forge.ai.AiController.class.getDeclaredMethod("chooseSpellAbilitiesToPlayFromList", List.class, boolean.class, int.class, List.class);
        choose.setAccessible(true);
        forge.game.zone.PlayerZone hand = ai.getZone(forge.game.zone.ZoneType.Hand);
        forge.game.card.Card forest = ai.getLandsInPlay().get(0);
        for (int round = 0; round < 3; round++) {
            forge.game.card.Card bears = forge.game.card.Card.fromPaperCard(forge.StaticData.instance().getCommonCards().getCard("Grizzly Bears"), ai);
            hand.add(bears);
            int now = round;
            Thread game = Thread.currentThread();
            Runnable first = () -> { if (now == 1) hand.remove(bears); };
            // the game thread is interrupted while it waits a moment longer for the plays
            Runnable late = () -> {
                if (now != 2) return;
                try { Thread.sleep(20); game.interrupt(); Thread.sleep(40); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            };
            try {
                List<forge.game.spellability.SpellAbility> all = new ArrayList<>(List.of(bears.getFirstSpellAbility(), endless(forest, first, late)));
                List<forge.game.spellability.SpellAbility> plays = (List<forge.game.spellability.SpellAbility>) choose.invoke(brain, all, false, 5, null);
                boolean interrupted = Thread.interrupted();
                got.add(round == 2 ? plays.size() + " plays, interrupt " + (interrupted ? "kept" : "lost") : plays.stream().map(p -> p.getHostCard().getName()).toList().toString());
            } finally {
                Thread.interrupted();
                if (hand.contains(bears)) hand.remove(bears);
            }
        }
        // the whole way, as in a game: Strong compares plays when an instant is in hand, with the same time that is up already
        forge.game.card.Card bears = forge.game.card.Card.fromPaperCard(forge.StaticData.instance().getCommonCards().getCard("Grizzly Bears"), ai);
        forge.game.card.Card growth = forge.game.card.Card.fromPaperCard(forge.StaticData.instance().getCommonCards().getCard("Giant Growth"), ai);
        forge.game.spellability.SpellAbility slow = endless(forest, () -> {}, () -> {});
        hand.add(bears);
        hand.add(growth);
        forest.addSpellAbility(slow);
        brain.setFlatMonteCarloOverride(true);
        try {
            if (!brain.flatMonteCarloActive()) got.add("Monte Carlo is off");
            long t = System.nanoTime();
            List<forge.game.spellability.SpellAbility> plays = brain.chooseSpellAbilityToPlay();
            System.out.println("  Strong, the whole choice: " + (System.nanoTime() - t) / 1_000_000 + " ms, limit " + ai.getGame().getAITimeout() + " s");
            got.add("Strong " + (plays == null ? "passes" : plays.stream().map(p -> p.getHostCard().getName()).toList()));
        } finally {
            brain.setFlatMonteCarloOverride(null);
            over = true;
            hand.remove(bears);
            hand.remove(growth);
        }
    }

    private static int[] sizes() {
        String[] s = System.getProperty("ai.creatures", "15,25").split(",");
        int[] n = new int[s.length];
        for (int i = 0; i < n.length; i++) n[i] = Integer.parseInt(s[i].trim());
        return n;
    }

    private static void attack() throws Exception {
        List<String> bad = new ArrayList<>();
        for (int n : sizes()) for (boolean strong : new boolean[] { false, true }) {
            Clock c = play(strong, n, "Colossal Dreadmaw", "Grizzly Bears", "");
            String what = (strong ? "Strong" : "Standard") + ", " + n + " creatures each: " + c.attackers + " attack, decided in " + c.attackMs + " ms, longest wait " + c.longestMs + " ms";
            System.out.println("  " + what);
            if (c.attackers <= 0) bad.add(what);
        }
        LiveTests.check(bad.isEmpty(), "the AI attacks with some of its Dreadmaws: " + bad);
    }

    private static void wipe() throws Exception {
        for (int n : System.getProperty("ai.creatures") == null ? new int[] { 15, 30, 60 } : sizes()) {
            Clock c = play(false, n, "Colossal Dreadmaw", "Grizzly Bears", "Wrath of God", true);
            System.out.println("  Wrath of God, " + n + " creatures each, the AI leads: " + c.wipes);
            LiveTests.check(c.wipes.size() == 4, "the AI was asked four times: " + c.wipes);
        }
    }

    private static void mainPhase() throws Exception {
        List<String> bad = new ArrayList<>();
        for (int n : sizes()) for (boolean strong : new boolean[] { false, true }) {
            Clock c = play(strong, n, "Serra Angel", "Hill Giant", "Air Elemental;Swords to Plowshares;Divination;Colossal Dreadmaw;Murder;Hill Giant;Serra Angel");
            String what = (strong ? "Strong" : "Standard") + ", " + n + " creatures each: cast " + c.casts + ", longest wait " + c.longestMs + " ms, whole turn " + c.turnMs + " ms";
            System.out.println("  " + what);
            if (c.casts.isEmpty()) bad.add(what);
        }
        LiveTests.check(bad.isEmpty(), "the AI casts at least one of its seven spells: " + bad);
    }
}
