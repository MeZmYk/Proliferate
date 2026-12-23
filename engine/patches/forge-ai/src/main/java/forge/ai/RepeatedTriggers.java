package forge.ai;

import java.util.Iterator;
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
 */
final class RepeatedTriggers {
    /** How many decisions were saved, in all games (for tests). */
    static final AtomicLong SAVED = new AtomicLong();

    private static final long SLOW_NANOS = 500_000_000L;

    private final Player player;
    private final Game game;
    private String pile;      // the trigger last passed on; null: it was something else, or not a pass
    private long situation;
    private int stackSize;
    private int seen;         // how many of this pile came by in a row
    private long began;       // when the open decision began
    private boolean slow;     // the last full thought about this pile took long

    RepeatedTriggers(final Player player, final Game game) {
        this.player = player;
        this.game = game;
    }

    /** Is this the pass from before once more? (Asked once per priority, before the AI thinks.) */
    boolean passAgain() {
        began = System.nanoTime();
        final int size = game.getStack().size();
        final String top = size < 2 ? null : key(game.getStack().peek());
        if (top == null || !top.equals(pile) || size != stackSize - 1 || situation() != situation) {
            seen = 0;
            return false;
        }
        final Iterator<SpellAbilityStackInstance> below = game.getStack().iterator();
        below.next();
        final boolean last = !top.equals(key(below.next()));
        final int number = seen + 1;
        if (last || !slow && (number <= 3 || number >= 8 && Integer.bitCount(number) == 1)) {
            return false;
        }
        SAVED.incrementAndGet();
        remember();
        return true;
    }

    /** What came of a full thought: a pass on a trigger is remembered for the next one of its pile. */
    void decided(final boolean passed) {
        pile = passed && !game.getStack().isEmpty() ? key(game.getStack().peek()) : null;
        if (pile == null) {
            seen = 0;
            return;
        }
        slow = System.nanoTime() - began > SLOW_NANOS;
        remember();
    }

    private void remember() {
        seen++;
        stackSize = game.getStack().size();
        situation = situation();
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
    private long situation() {
        final PhaseHandler ph = game.getPhaseHandler();
        long h = 31L * ph.getTurn() + ph.getPhase().ordinal();
        for (final Player p : game.getPlayers()) {
            h = h * 31 + p.getId();
            h = h * 31 + p.getLife();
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
