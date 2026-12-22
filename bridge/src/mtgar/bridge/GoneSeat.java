// Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import forge.game.Game;
import forge.game.GameStage;
import forge.game.LeftGameStop;
import forge.game.player.Player;

/**
 * 0.3.3 (E-1): a player conceded, left or lost the connection while the game was asking something, and the game never ended.
 * Who left gets stand-in answers, and some of Forge's effects ask again until they get a real one. The known ones get an
 * answer that ends them (BridgeController, HeadlessGui.awaitInput); this is the general rule for all others: at most LIMIT
 * stand-in answers per seat at the same point of the game (turn, step, the spell that is resolving), or after the game's end.
 * Then the effect is stopped with a LeftGameStop. MagicStack.resolveStack, BridgeController.playChosenSpellAbility or run()
 * catches it, and the others play on.
 */
final class GoneSeat {
    static final int LIMIT = 200;
    private int turn, asked;
    private Object step, resolving;

    /** The game's thread is about to ask this seat, or to answer for it. gone: this player conceded, left or lost. */
    void check(Game g, boolean gone) {
        if (g == null) return;
        // not isGameOver(): that waits for the game's lock, and the caller may hold the Decider's
        if (!gone && g.getAge() != GameStage.GameOver) return;
        int t = g.getPhaseHandler().getTurn();
        Object s = g.getPhaseHandler().getPhase(), r = g.getStack().getResolvingAbility();
        if (t != turn || s != step || r != resolving) { turn = t; step = s; resolving = r; asked = 0; }
        if (++asked > LIMIT) { asked = 0; throw new LeftGameStop("asked " + LIMIT + " times with nobody there to answer"); }
    }

    /** The LeftGameStop behind t (Forge's screen thread wraps what is thrown there), or null. */
    static LeftGameStop in(Throwable t) { return in(t, LeftGameStop.class); }

    private static <T> T in(Throwable t, Class<T> what) {
        for (int i = 0; t != null && i < 20; i++, t = t.getCause()) if (what.isInstance(t)) return what.cast(t);
        return null;
    }

    /** What the players who left still have on the stack goes with them, and the stack is open again. */
    static void clear(Game g) {
        for (Player p : g.getRegisteredPlayers()) if (p.hasLost()) g.getStack().removeInstancesControlledBy(p);
        g.getStack().unfreezeStack();
    }

    /** Plays the game (body), and on after something outside the stack had to be stopped. Returns when the game is over. */
    static void run(Game g, Runnable body) {
        for (int again = 0; ; again++) {
            try {
                if (again == 0) body.run();
                else { clear(g); g.getPhaseHandler().mainGameLoop(); }
                return;
            } catch (RuntimeException | Error e) {
                LeftGameStop stop = in(e);
                if (stop == null && in(e, VirtualMachineError.class) == null && g.isGameOver() && g.getOutcome() != null) {   // no outcome: the end itself failed
                    // the rest of an effect after the last opponent left: Destined Confrontation in Team battle looks for somebody else
                    // to choose and there is nobody. The result stands, and nobody needs that effect any more
                    System.err.println("[game] an error after the end of the game, the result stands: " + e);
                    e.printStackTrace();
                    return;
                }
                if (stop == null) throw e;
                boolean over = g.isGameOver();   // waits until whoever ended the game has written its result
                System.err.println("[game] " + stop.getMessage() + (over ? ": the game is over" : ": stopped, the others play on"));
                if (over) return;
                if (again >= 20 || g.getPhaseHandler().getPhase() == null) throw e;
            }
        }
    }
}
