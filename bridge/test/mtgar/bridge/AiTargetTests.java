// mtg-ar bridge tests. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.BoardsQaTests.concede;
import static mtgar.bridge.BoardsQaTests.many;
import static mtgar.bridge.BoardsQaTests.turn;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import com.google.common.eventbus.AllowConcurrentEvents;
import com.google.common.eventbus.Subscribe;
import com.google.gson.JsonObject;

import forge.ai.AiAttackController;
import forge.ai.AiCache;
import forge.ai.ComputerUtil;
import forge.game.Game;
import forge.game.GameType;
import forge.game.event.GameEvent;
import forge.game.event.GameEventAttackersDeclared;
import forge.game.player.Player;

/**
 * 0.3.3 (checklist AI-4, a player: "even if I have a way lower board and there's a bot with a huge board, they will focus most
 * likely me"): whom an AI attacks in a four-player game. You have a small board, Third a clearly bigger one, Fourth one in between.
 *   aiWhoToAttack   (named) the scores behind the choice at 40 to 1 life, then real attacks: 20 games each at 21, 19 and 10 life
 */
final class AiTargetTests {
    private AiTargetTests() {}

    static final String[][] TESTS = { { "aiWhoToAttack", "named" } };

    static void run(String name) throws Exception {
        if (!"aiWhoToAttack".equals(name)) throw new IllegalArgumentException("no such test " + name);
        whoToAttack();
    }

    private static final String[] NAMES = { "You", "Opponent", "Third", "Fourth" };
    private static final int[] LIVES = { 40, 30, 21, 19, 15, 10, 5, 1 };

    /** Passes until turn 3, writes down whom Opponent attacks on turn 2; with `scores` it first asks the AI's own code. */
    private static final class Seat extends BoardsQaTests.Bot {
        private final boolean scores;
        private Game game;
        final Map<String, Integer> attacked = new TreeMap<>();
        final List<String> table = new ArrayList<>();
        final Map<Integer, Map<String, Integer>> picks = new TreeMap<>();
        volatile String failed;

        Seat(boolean scores) { super(d -> d.has("state") && turn(d) >= 3 ? concede() : null); this.scores = scores; }

        @Override
        public synchronized JsonObject onMessage(JsonObject msg) {
            if (game == null && server != null && "decision".equals(ScriptPolicy.str(msg, "type"))) {
                Decider d = Decider.forChannel(server);
                Game g = d == null ? null : d.game();
                if (g != null) {
                    game = g;
                    g.subscribeToEvents(this);
                    // the game thread waits for this answer, so nothing else reads or changes the game now
                    if (scores) try { score(); } catch (RuntimeException e) { failed = String.valueOf(e); }
                }
            }
            return super.onMessage(msg);
        }

        private void score() {
            Player you = null, ai = null;
            for (Player p : game.getPlayers()) { if (p.getName().equals("You")) you = p; if (p.getName().equals("Opponent")) ai = p; }
            int before = you.getLife();
            for (int life : LIVES) {
                you.setLife(life, null);
                AiCache.clear();
                StringBuilder b = new StringBuilder("you at " + life + " life:");
                for (Player p : ai.getOpponents()) {
                    int limit = Math.min(20, p.getStartingLife()), low = p.getLife() < limit ? (limit - p.getLife()) * (limit - p.getLife()) : 0;
                    b.append(" ").append(p.getName()).append(" ").append(ComputerUtil.evaluateBoardPosition(ai, p)).append(low > 0 ? "+" + low : "");
                }
                Map<String, Integer> who = new TreeMap<>();
                for (int i = 0; i < 20; i++) who.merge(AiAttackController.choosePreferredDefenderPlayer(ai, true).getName(), 1, Integer::sum);
                picks.put(life, who);
                table.add(b + ", chosen out of 20: " + who);
            }
            you.setLife(before, null);
            AiCache.clear();
        }

        @Subscribe
        @AllowConcurrentEvents
        public void on(GameEvent e) {
            if (e instanceof GameEventAttackersDeclared a && game != null && game.getPhaseHandler().getTurn() == 2)
                a.attackersMap().asMap().forEach((who, with) -> attacked.merge(who.toString(), with.size(), Integer::sum));
        }
    }

    private static final String AI_OPEN = "Hill Giant;Hill Giant;Hill Giant;Serra Angel;Air Elemental", AI_SAFE = AI_OPEN + ";" + many("Wall of Stone", 6);

    private static Seat play(long seed, int life, boolean strong, boolean scores, String ai) throws Exception {
        List<String> b = new ArrayList<>(List.of("turn=1", "activeplayer=p0", "activephase=" + (scores ? "MAIN1" : "END_OF_TURN"), "removesummoningsickness=true"));
        String[] boards = { many("Island", 4) + ";Grizzly Bears", many("Plains", 6) + ";" + ai,
                many("Forest", 8) + ";" + many("Colossal Dreadmaw", 4) + ";Serra Angel;Craw Wurm", many("Swamp", 6) + ";Hill Giant;Hill Giant;Air Elemental" };
        for (int i = 0; i < 4; i++) {
            b.add("p" + i + "life=" + (i == 0 ? life : 40));
            b.add("p" + i + "hand=" + (i == 1 ? "" : many("Wastes", 3)));
            b.add("p" + i + "library=" + many("Wastes", 30));
            b.add("p" + i + "battlefield=" + boards[i]);
        }
        Seat you = new Seat(scores);
        List<LiveGame.Seat> seats = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            Channel ch = null;
            if (i == 0) {
                QueueChannel[] pair = QueueChannel.pair();
                LiveTests.runClient(pair[1], you);
                you.server = pair[0];
                ch = pair[0];
            }
            seats.add(new LiveGame.Seat(NAMES[i], i % 2 == 0 ? LiveTests.MUTANT_MENACE : LiveTests.FANTASTIC_FOUR, ch));
        }
        CompletableFuture<JsonObject> done = new CompletableFuture<>();
        Thread t = new Thread(() -> {
            try {
                done.complete(LiveGame.play(".", seats, seed, b, GameType.Commander, 0, 60, new Shortcuts.Options(false, false, strong ? 3 : 2, strong), AiStyles.Setup.NONE));
            } catch (Throwable e) { done.completeExceptionally(e); }
        }, "target-game");
        t.setDaemon(true);
        t.start();
        done.get(120, TimeUnit.SECONDS);
        return you;
    }

    private static void whoToAttack() throws Exception {
        for (String ai : new String[] { AI_OPEN, AI_SAFE }) {
            Seat s = play(1, 40, false, true, ai);
            System.out.println("  scores, the AI has " + ai);
            for (String l : s.table) System.out.println("    " + l);
            LiveTests.check(s.failed == null && s.table.size() == LIVES.length, "the scores were read: " + s.failed);
        }
        for (boolean strong : new boolean[] { false, true }) for (int life : strong ? new int[] { 21, 19 } : new int[] { 21, 19, 10 }) {
            int games = strong ? 10 : 20, none = 0;
            Map<String, Integer> gamesPer = new TreeMap<>();
            for (int seed = 1; seed <= games; seed++) {
                Seat s = play(seed, life, strong, false, AI_OPEN);
                if (s.attacked.isEmpty()) none++;
                for (String who : s.attacked.keySet()) gamesPer.merge(who, 1, Integer::sum);
            }
            System.out.println("  " + (strong ? "Strong" : "Standard") + ", you at " + life + " life, " + games + " games: attacked " + gamesPer + ", nobody " + none);
        }
    }
}
