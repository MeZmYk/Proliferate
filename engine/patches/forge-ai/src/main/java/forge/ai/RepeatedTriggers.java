package forge.ai;

import java.util.HashMap;
import java.util.IdentityHashMap;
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
 * It thinks in full for the first of a pile, for the 16th, 64th, 256th... (the board may have grown by then), for the last
 * one, and whenever its hand, permanents, mana or graveyard, anyone's life or the step is no longer what it was. A trigger with
 * targets is always thought about. Nothing here chooses a play: the worst it can do is pass once more on what was passed before.
 * When one such thought takes longer than {@link #SLOW_NANOS} (hundreds of creatures: up to the 5 second limit each), it thinks for
 * the first and the last of the pile only.
 *
 * fb-0183 (The Unbeatable Squirrel Girl doubles her Squirrels; Impact Tremors and Soul Warden see each one enter): two kinds of
 * trigger that take turns on the stack are two piles, each counted on its own, and in a pile of {@link #LONG} or more a life total
 * counts as changed only when it reaches another band ({@link #band}): every single point from 10 down, wider steps above.
 *
 * fb-0203, fb-0206 (Scute Swarm beside Soul Warden or Impact Tremors): each token sets off one more trigger, so the stack doesn't get
 * shorter by one each time. What counts is that nothing waits on it that the AI hasn't thought about: every spell, ability and
 * trigger with targets is the same one as before, and of no kind of trigger there are more than when it last thought in full.
 */
final class RepeatedTriggers {
    /** How many decisions were saved, in all games (for tests). */
    static final AtomicLong SAVED = new AtomicLong();
    /** How many decisions about a trigger without targets were thought through in full, in all games (for tests). */
    static final AtomicLong THOUGHT = new AtomicLong();

    private static final long SLOW_NANOS = 500_000_000L;
    /** From this many triggers without targets on the stack, life that goes up or down with each of them is no news. */
    private static final int LONG = 16;

    private final Player player;
    private final Game game;
    /** One kind of trigger passed on: how many of it came by, and whether many triggers waited when the first one did. */
    private static final class Pile {
        private int seen;
        private boolean big;
        private long situation;   // when it was last passed on, with every life total as it was
    }

    private final Map<String, Pile> piles = new HashMap<>();   // empty: the last decision was about something else, or not a pass
    private long roughly;     // the situation at the last decision, with life in bands
    private final Map<String, Integer> known = new HashMap<>();   // of each kind: the most that waited when it thought in full
    private final Map<SpellAbilityStackInstance, String> keys = new IdentityHashMap<>();   // key() of each stack item, worked out once
    private SpellAbilityStackInstance passedOn;   // the item of the last decision
    private long others;      // the stack items that are no such trigger, at the last decision
    private long began;       // when the open decision began
    private boolean slow;     // the last full thought about these piles took long

    RepeatedTriggers(final Player player, final Game game) {
        this.player = player;
        this.game = game;
    }

    /** Is this the pass from before once more? (Asked once per priority, before the AI thinks.) */
    boolean passAgain() {
        began = System.nanoTime();
        final SpellAbilityStackInstance item = game.getStack().peek();
        final String top = game.getStack().size() < 2 || piles.isEmpty() ? null : keyOf(item);
        // the same item once more: somebody did something in between that doesn't use the stack
        if (top == null || item == passedOn || others() != others) {
            forget();
            return false;
        }
        if (situation(true) != roughly || moreThanKnown()) {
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
        if (!slow && isCheckpoint(number) || isLast(item)) {
            return false;
        }
        SAVED.incrementAndGet();
        remember(item, top);
        return true;
    }

    /** 16, 64, 256...: by then the pile may have changed the board enough to look again. */
    private static boolean isCheckpoint(final int number) {
        return number >= 16 && Integer.bitCount(number) == 1 && Integer.numberOfTrailingZeros(number) % 2 == 0;
    }

    /** What came of a full thought: a pass on a trigger is remembered for the next one of its pile. */
    void decided(final boolean passed) {
        final SpellAbilityStackInstance item = passed && !game.getStack().isEmpty() ? game.getStack().peek() : null;
        final String top = item == null ? null : keyOf(item);
        if (top == null) {
            forget();
            return;
        }
        THOUGHT.incrementAndGet();
        slow = System.nanoTime() - began > SLOW_NANOS;
        kinds().forEach((kind, n) -> known.merge(kind, n, Math::max));
        remember(item, top);
    }

    private void forget() {
        piles.clear();
        known.clear();
        keys.clear();
        passedOn = null;
    }

    private void remember(final SpellAbilityStackInstance item, final String top) {
        Pile pile = piles.get(top);
        if (pile == null) {
            pile = new Pile();
            pile.big = kinds().values().stream().mapToInt(Integer::intValue).sum() >= LONG;
            piles.put(top, pile);
        }
        pile.seen++;
        passedOn = item;
        others = others();
        pile.situation = situation(false);
        roughly = situation(true);
    }

    /** How many triggers without targets wait on the stack, by kind. */
    private Map<String, Integer> kinds() {
        final Map<String, Integer> n = new HashMap<>();
        for (final SpellAbilityStackInstance item : game.getStack()) {
            final String kind = keyOf(item);
            if (kind != null) {
                n.merge(kind, 1, Integer::sum);
            }
        }
        return n;
    }

    /** Does a kind of trigger wait that this AI hasn't thought about, or more of one than when it did? */
    private boolean moreThanKnown() {
        return kinds().entrySet().stream().anyMatch(e -> e.getValue() > known.getOrDefault(e.getKey(), 0));
    }

    /** Everything else on the stack: spells, activated abilities and triggers with targets. */
    private long others() {
        long h = 7;
        for (final SpellAbilityStackInstance item : game.getStack()) {
            if (keyOf(item) == null) {
                h = h * 31 + item.getId();
            }
        }
        return h;
    }

    /** Does nothing wait below this one that the AI passed on before? */
    private boolean isLast(final SpellAbilityStackInstance top) {
        for (final SpellAbilityStackInstance item : game.getStack()) {
            if (item != top && piles.containsKey(keyOf(item))) {
                return false;
            }
        }
        return true;
    }

    private String keyOf(final SpellAbilityStackInstance item) {
        if (!keys.containsKey(item)) {
            keys.put(item, key(item));
        }
        return keys.get(item);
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
