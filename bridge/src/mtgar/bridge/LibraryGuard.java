// mtg-ar bridge. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import forge.game.player.Player;
import forge.game.zone.ZoneType;

/**
 * 0.3.3 (E-2: Niv-Mizzet, Parun + Curiosity, "repeat until out" with 12 cards left drew the whole library and lost the game; the
 * combo repeat did the same with Kiki-Jiki + Zealous Conscripts + Elemental Bond): how many cards YOUR library loses in a round
 * (drawn, milled or exiled, all the same), the most seen in any round, measured on while the repeat runs. A repeat goes on
 * only while the next round still leaves enough for one more round and your next draw. An opponent's library is never looked
 * at: running them out on purpose works as before.
 */
final class LibraryGuard {
    static final String BENEATH = "Other spells or abilities are waiting on the stack";

    private int start = -1, low = -1;   // the library at the round's start, and its lowest since
    private int cost = 0;               // the most cards one round has taken

    static int size(Player me) {
        try { return me == null ? Integer.MAX_VALUE : me.getCardsIn(ZoneType.Library).size(); } catch (RuntimeException e) { return Integer.MAX_VALUE; }
    }

    private int stack = 0, grew = 0;    // 0.3.3 (J-20): the stack when the last round that took cards began, and how often it was higher than before

    int cost() { return cost; }

    /** Another question of the same round: the lowest point counts. */
    void seen(int cards) { if (start >= 0) low = Math.min(low, cards); }

    /** A round begins with this many cards. */
    void round(int cards) {
        if (start >= 0) cost = Math.max(cost, start - Math.min(low, cards));
        start = low = cards;
    }

    /** What earlier rounds are known to have taken. */
    void atLeast(int cards) { cost = Math.max(cost, cards); }

    /**
     * 0.3.3 (J-20: Niv-Mizzet, Parun + Helm of the Ghastlord + Alhammarret's Archive stopped with 4 cards left while 18 triggers
     * waited, and each still drew two): a round of a loop that leaves more on the stack than it uses up, and draws.
     */
    void round(int cards, int waiting) {
        if (start < 0) stack = waiting;
        else if (cards < start) {
            if (waiting > stack) grew++; else if (waiting < stack && grew < 2) grew = 0;   // twice: it grows, also while it is played out
            stack = waiting;
        }
        round(cards);
    }

    /** What waits on the stack, counted in single draws' worth: a spell of yours that draws three (Brainstorm) counts as three. */
    static int waiting(forge.game.Game game, Player me) {
        int n = game.getStack().size();
        try {
            for (forge.game.spellability.SpellAbilityStackInstance si : game.getStack()) {
                if (si.isTrigger() || me == null || !me.equals(si.getActivatingPlayer())) continue;
                int draws = 0;
                for (forge.game.spellability.SpellAbility sa = si.getSpellAbility(); sa != null; sa = sa.getSubAbility())
                    if (sa.getApi() == forge.game.ability.ApiType.Draw)
                        draws += forge.game.ability.AbilityUtils.calculateAmount(sa.getHostCard(), sa.getParamOrDefault("NumCards", "1"), sa);
                n += Math.max(0, draws - 1);
            }
        } catch (RuntimeException e) {
            // what was counted so far
        }
        return n;
    }

    /** Would one more round leave too few cards for all that waits on such a stack, and your next draw? */
    boolean owed(int cards, int waiting) { return grew >= 2 && cards <= (waiting + 1L) * cost; }

    /** May another round run with this many cards? */
    static boolean room(int cards, int cost) { return cost <= 0 || cards >= 2L * cost + 1; }

    /** In the middle of a round that takes more than any before it: the last card is never drawn for the player. */
    boolean lastCard(int cards) { return start > cards && cards <= 1; }

    static String stopped(int cards, int cost) {
        return "Stopped before your library runs out (" + cards + (cards == 1 ? " card" : " cards") + " left, a round takes up to " + Math.max(1, cost) + ")";
    }

    /**
     * 0.3.3 (Kiki-Jiki + Zealous Conscripts + Tribute to the World Tree with the untap first, Niv-Mizzet + two Helms of the Ghastlord: the
     * draws piled up on the stack behind a repeat, and the game was lost): how much waits on the stack beside what is resolving
     * now, whoever's it is and whatever it does. Nothing is repeated over it.
     */
    static int beneath(forge.game.Game game) { return game.getStack().size() - (game.getStack().isResolving() ? 1 : 0); }

    LibraryGuard copy() {
        LibraryGuard g = new LibraryGuard();
        g.start = start; g.low = low; g.cost = cost; g.stack = stack; g.grew = grew;
        return g;
    }
}
