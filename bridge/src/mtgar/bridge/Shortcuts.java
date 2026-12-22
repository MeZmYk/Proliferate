// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.List;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.zone.ZoneType;

/**
 * Deck tester speed-ups that end hopeless games sooner. Forge still plays every game and decides every rule;
 * these only look at the table when a turn begins and then either stop the game (early end) or have a player
 * concede (Forge's own concede, as when a person clicks Concede). Each rule is deliberately simple:
 *
 * EARLY END ("likely win"), from round 4 on: one player P is clearly winning if, against EVERY other player O
 * still in the game: P's life >= 2 x O's life, P's creature power on the battlefield >= O's life (one unblocked
 * attack would kill O), and P's creature power >= 2 x O's creature power. If that is true at the start of every turn
 * for one full round (each player still in got a turn and it still held), the game stops and P gets a
 * "likely win (early end)" - reported separately from real wins.
 *
 * CONCEDE ("no outs"), from round 3 on: at the start of their own turn, a player concedes if they control no
 * creatures, hold at most 1 card, have no commander waiting in the command zone (it could be cast again), and
 * some opponent's creature power on the battlefield >= their life.
 */
public class Shortcuts {
    /**
     * Which speed-ups are on. aiThinkSeconds > 0 sets Forge's own AI time limit per decision (Forge default 5).
     * strongAi = this Forge build's lookahead AI ("Flat Monte Carlo", max strength), as a normal desktop match uses it.
     */
    public record Options(boolean earlyEnd, boolean concede, int aiThinkSeconds, boolean strongAi) {
        public Options(boolean earlyEnd, boolean concede, int aiThinkSeconds) { this(earlyEnd, concede, aiThinkSeconds, false); }
        public static final Options OFF = new Options(false, false, 0, false);
    }

    private final Game game;
    private final Options options;
    private final int players;
    String likelyWinner;                 // set when the game was stopped early
    final List<String> conceded = new ArrayList<>();
    private String leader;               // who looked clearly winning at the last turn start
    private int streak;                  // for how many turn starts in a row

    Shortcuts(Game game, Options options) {
        this.game = game;
        this.options = options;
        this.players = game.getRegisteredPlayers().size();
    }

    @com.google.common.eventbus.Subscribe
    public void onGameEvent(forge.game.event.GameEvent event) {
        if (!(event instanceof forge.game.event.GameEventTurnBegan t) || game.isGameOver()) return;
        int round = (t.turnNumber() + players - 1) / players;
        java.util.function.Consumer<String> log = DeckTester.testLog;   // tests only
        if (log != null) log.accept("turn " + t.turnNumber());
        if (TRACE) trace(t.turnNumber(), round);
        if (options.concede() && round >= 3) {
            Player p = game.getPlayer(t.turnOwner());
            if (p != null && !p.hasLost() && noOuts(p)) {
                conceded.add(p.getName());
                p.concede();                                   // what Forge does when a person clicks Concede
                game.getAction().checkGameOverCondition();
                if (game.isGameOver()) return;
            }
        }
        if (options.earlyEnd() && round >= 4) {
            Player p = clearlyWinning();
            String name = p == null ? null : p.getName();
            streak = name != null && name.equals(leader) ? streak + 1 : (name == null ? 0 : 1);
            leader = name;
            if (name != null && streak >= alive().size()) {    // held for one full round
                likelyWinner = name;
                game.setGameOver(forge.game.GameEndReason.Draw);   // stop, as the turn cap does; we record the likely winner
            }
        }
    }

    /** Diagnostics only (java -Dmtgar.trace=true): one line per turn start with life and creature power. */
    static final boolean TRACE = Boolean.getBoolean("mtgar.trace");
    private final long startMs = System.currentTimeMillis();

    private void trace(int turn, int round) {
        StringBuilder b = new StringBuilder("[trace] " + Thread.currentThread().getName() + " turn " + turn + " round " + round
                + " at " + (System.currentTimeMillis() - startMs) / 1000 + " s:");
        for (Player p : alive()) b.append(' ').append(p.getName()).append(" life ").append(p.getLife()).append(" power ").append(power(p)).append(';');
        System.out.println(b);
    }

    private List<Player> alive() {
        List<Player> out = new ArrayList<>();
        for (Player p : game.getRegisteredPlayers()) if (!p.hasLost()) out.add(p);
        return out;
    }

    /** Total power of a player's creatures on the battlefield (negative power counts as 0). */
    static int power(Player p) {
        int sum = 0;
        for (Card c : p.getCardsIn(ZoneType.Battlefield)) if (c.isCreature()) sum = forge.util.BigNum.add(sum, Math.max(0, c.getNetPower()));
        return sum;
    }

    /** The early-end rule (see the class comment); null if nobody is clearly winning. */
    Player clearlyWinning() {
        List<Player> alive = alive();
        if (alive.size() < 2) return null;
        Player best = alive.get(0);
        for (Player p : alive) if (p.getLife() > best.getLife()) best = p;
        int bestPower = power(best);
        for (Player o : alive) {
            if (o == best) continue;
            if (best.getLife() < 2 * o.getLife() || bestPower < o.getLife() || bestPower < 2 * power(o)) return null;
        }
        return best;
    }

    /** The concede rule (see the class comment). */
    boolean noOuts(Player p) {
        for (Card c : p.getCardsIn(ZoneType.Battlefield)) if (c.isCreature()) return false;
        if (p.getCardsIn(ZoneType.Hand).size() > 1) return false;
        for (Card c : p.getCardsIn(ZoneType.Command)) if (c.isCommander()) return false;   // can recast it
        for (Player o : alive()) if (o != p && power(o) >= p.getLife()) return true;
        return false;
    }
}
