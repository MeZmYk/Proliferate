package forge.ai;

import java.util.function.BiPredicate;

import forge.game.player.Player;

/**
 * Proliferate (smarter AI): each improvement to the AI's play asks here whether it is on for this seat. In the app all of
 * them are on. The test that plays the old AI against the new one (bridge/test AiDuel) sets {@link #test}, so both can sit
 * at one table; nothing else may set it.
 */
public final class SmartAi {
    /** (seat, piece) -> on? null = every piece is on, for everybody. */
    public static volatile BiPredicate<Player, String> test;

    /** Whom to attack. */
    public static final String TARGET = "target";
    /** Blocking: search faults that left attackers out. */
    public static final String BLOCK_FIX = "blockfix";
    /** Blocking: worthwhile trades judged by the starting life. */
    public static final String BLOCK_TRADE = "blocktrade";

    /** Exiling or bouncing everything: not while the AI has the best board and survives the next attacks (as for destroying). */
    public static final String WIPE = "wipe";

    /** Fewer creatures stay home as blockers when several opponents share the table. */
    public static final String PUSH = "push";

    /** Which spell is worth a counterspell; pickier on Hard and Hardest. */
    public static final String COUNTER = "counter";

    /** No Pact it can't pay for, and a creature that is only back for this turn comes in time to attack. */
    public static final String TIMING = "timing";

    /** Cards that exile a permanent and bring it back: played at all, and only for what gains something. */
    public static final String BLINK = "blink";

    /** Overload on removal spells (Cyclonic Rift): judged by what each side loses. */
    public static final String OVERLOAD = "overload";

    /** Which land to fetch: the colour the hand is short of. */
    public static final String FETCH = "fetch";
    /** A second steal takes something else than the first. */
    public static final String STEAL = "steal";
    /** "Creatures can't attack you unless their controller pays" comes before other spells when a big attack threatens. */
    public static final String TAX = "tax";

    /** Opening hands judged by the deck, also without Strong AI. */
    public static final String HANDS = "hands";
    /** The combos of the list are put together in its own main phases, also without Strong AI. */
    public static final String COMBOS = "combos";

    private SmartAi() { }

    public static boolean on(final Player ai, final String piece) {
        final BiPredicate<Player, String> t = test;
        return t == null || t.test(ai, piece);
    }
}
