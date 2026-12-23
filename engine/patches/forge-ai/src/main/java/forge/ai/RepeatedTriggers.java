package forge.ai;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.phase.PhaseHandler;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.spellability.SpellAbilityStackInstance;
import forge.game.zone.ZoneType;

/**
 * Proliferate (fb-0162: "one stack of 390 Scute Swarm triggers"): an AI that passed on a trigger passes on the next one of the
 * same pile without thinking everything through again, as long as nothing it decides by has changed.
 *
 * It thinks in full for the first three of a pile, for the 8th, 16th, 32nd... (the board may have grown by then), for the last
 * one, and whenever its hand, permanents, mana or graveyard, anyone's life or the step is no longer what it was. A trigger with
 * targets is always thought about. Nothing here chooses a play: the worst it can do is pass once more on what was passed before.
 * When one such thought takes longer than {@link #SLOW_NANOS} (hundreds of creatures: up to the 5 second limit each), it thinks for
 * the first and the last of the pile only.
 *
 * fb-0183 (The Unbeatable Squirrel Girl doubles her Squirrels; Impact Tremors and Soul Warden see each one enter): two kinds of
 * trigger that take turns on the stack are two piles, each counted on its own, and in a pile of {@link #LONG} or more a life total
 * counts as changed only when it reaches another band ({@link #band}): every single point from 10 down, wider steps above.
 */
final class RepeatedTriggers {
    /** How many decisions were saved, in all games (for tests). */
    static final AtomicLong SAVED = new AtomicLong();

    private static final long SLOW_NANOS = 500_000_000L;
    /** From this many triggers of one kind on the stack, life that goes up or down with each of them is no news. */
    private static final int LONG = 16;

    private final Player player;
    private final Game game;
    /** One kind of trigger passed on: how many of it came by, and whether many of them waited when the first one did. */
    private static final class Pile {
        private int seen;
        private boolean big;
        private long situation;   // when it was last passed on, with every life total as it was
    }

    private final Map<String, Pile> piles = new HashMap<>();   // empty: the last decision was about something else, or not a pass
    private long roughly;     // the situation at the last decision, with life in bands
    private int stackSize;
    private long began;       // when the open decision began
    private boolean slow;     // the last full thought about these piles took long

    RepeatedTriggers(final Player player, final Game game) {
        this.player = player;
        this.game = game;
    }

    /** Is this the pass from before once more? (Asked once per priority, before the AI thinks.) */
    boolean passAgain() {
        began = System.nanoTime();
        final int size = game.getStack().size();
        final String top = size < 2 || piles.isEmpty() ? null : key(game.getStack().peek());
        if (top == null || size != stackSize - 1) {
            piles.clear();
            return false;
        }
        if (situation(true) != roughly) {
            piles.values().forEach(p -> p.seen = 0); // something changed: count again from here
            return false;
        }
        final Pile pile = piles.get(top);
        if (pile == null || pile.seen == 0) {
            return false; // the first of another kind, or the first since something changed
        }
        if (!pile.big && situation(false) != pile.situation) {
            pile.seen = 0;
            return false;
        }
        final int number = pile.seen + 1;
        if (!slow && (number <= 3 || number >= 8 && Integer.bitCount(number) == 1) || count(top, 2) < 2) {
            return false;
        }
        SAVED.incrementAndGet();
        remember(top);
        return true;
    }

    /** What came of a full thought: a pass on a trigger is remembered for the next one of its pile. */
    void decided(final boolean passed) {
        final String top = passed && !game.getStack().isEmpty() ? key(game.getStack().peek()) : null;
        if (top == null) {
            piles.clear();
            return;
        }
        slow = System.nanoTime() - began > SLOW_NANOS;
        remember(top);
    }

    private void remember(final String top) {
        Pile pile = piles.get(top);
        if (pile == null) {
            pile = new Pile();
            pile.big = count(top, LONG) >= LONG;
            piles.put(top, pile);
        }
        pile.seen++;
        stackSize = game.getStack().size();
        pile.situation = situation(false);
        roughly = situation(true);
    }

    /** How many of this pile are on the stack (counted up to max). */
    private int count(final String pile, final int max) {
        int n = 0;
        for (final SpellAbilityStackInstance item : game.getStack()) {
            if (pile.equals(key(item)) && ++n >= max) {
                break;
            }
        }
        return n;
    }

    /** Life as an answer hangs on it: every point up to 10, then steps of 5 up to 20, of 10 up to 50, and each doubling after that. */
    private static int band(final int life) {
        return life <= 10 ? life : life <= 20 ? 100 + (life - 1) / 5 : life <= 50 ? 200 + (life - 1) / 10 : 300 + Integer.numberOfLeadingZeros(life);
    }

    /** Which pile this stack item belongs to; null for a spell, an activated ability or anything with targets. */
    private static String key(final SpellAbilityStackInstance item) {
        final SpellAbility sa = item == null ? null : item.getSpellAbility();
        if (sa == null || !sa.isTrigger() || sa.getHostCard() == null || sa.getActivatingPlayer() == null) {
            return null;
        }
        for (SpellAbility part = sa; part != null; part = part.getSubAbility()) {
            if (part.usesTargeting()) {
                return null;
            }
        }
        // the number Forge puts behind a card's name differs for each source: not part of what it does
        return sa.getActivatingPlayer().getId() + "|" + sa.getHostCard().getName() + "|"
                + String.valueOf(item.getStackDescription()).replaceAll(" \\(\\d+\\)", "");
    }

    /** Everything this AI's answer hangs on, except what the pile itself makes for somebody else. */
    private long situation(final boolean bands) {
        final PhaseHandler ph = game.getPhaseHandler();
        long h = 31L * ph.getTurn() + ph.getPhase().ordinal();
        for (final Player p : game.getPlayers()) {
            h = h * 31 + p.getId();
            h = h * 31 + (bands ? band(p.getLife()) : p.getLife());
            h = h * 31 + p.getPoisonCounters();
        }
        h = h * 31 + player.getManaPool().totalMana();
        h = h * 31 + player.getCardsIn(ZoneType.Library).size();
        for (final ZoneType zone : new ZoneType[] { ZoneType.Hand, ZoneType.Graveyard, ZoneType.Command }) {
            for (final Card c : player.getCardsIn(zone)) {
                h = h * 31 + c.getId();
            }
            h = h * 31 + 7;
        }
        for (final Card c : player.getCardsIn(ZoneType.Battlefield)) {
            h = h * 31 + c.getId();
            h = h * 31 + (c.isTapped() ? 1 : 0);
            if (c.isCreature()) {
                h = h * 31 + c.getNetPower();
                h = h * 31 + c.getNetToughness();
                h = h * 31 + c.getDamage();
            }
        }
        return h;
    }
}
