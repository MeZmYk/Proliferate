// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

/**
 * R21 memory: budgets that depend on the Java heap (Runtime.maxMemory()), so a phone (largeHeap ~512 MB, 256-384 MB on
 * low-end phones) can play a long 4-player Commander game while the PC (-Xmx2-4 GB) keeps today's behaviour exactly.
 * "Small heap" = maxMemory() below mtgar.smallHeapMb (default 1024 MB).
 */
final class Memory {
    private Memory() {}

    static final long MB = 1L << 20;

    static long maxHeap() { return Runtime.getRuntime().maxMemory(); }

    /** Below this the phone budgets apply (the PC launcher runs -Xmx2560-4096m; the tests -Xmx4096m). */
    static long smallHeapBytes() { return Long.getLong("mtgar.smallHeapMb", 1024) * MB; }

    static boolean smallHeap() { return maxHeap() < smallHeapBytes(); }

    /** Forge's own undo budget (UndoManager.MAX_RETAINED_BYTES): a seventh of the heap, at most 1 GB. */
    static long undoBudgetBytes() { return Math.min(1L << 30, maxHeap() / 7); }

    /** Parallel games for a batch (Test vs AI, Deck Lab): 1 on a small heap, else what was asked. */
    static int gameThreads(int wanted) {
        return smallHeap() ? 1 : Math.max(1, wanted);
    }

    /**
     * Heap one game needs on top of what is live, per seat (measured, docs/QA-R14/r21-memory.md: a 45-turn 4-player pod
     * with undo peaked ~110 MB above the idle heap; a 4-AI game ~70 MB).
     */
    static final long PER_SEAT = Long.getLong("mtgar.memPerSeatMb", 30) * MB;

    /**
     * True when a game with this many seats fits: always on a big heap (the PC); on a small heap the live heap (after a
     * GC when it looks high) plus PER_SEAT per seat must stay under 90 % of the heap.
     */
    static boolean roomForGame(int seats) {
        if (!smallHeap()) return true;
        long max = maxHeap(), need = Math.max(2, seats) * PER_SEAT, limit = max * 9 / 10;
        if (usedNow() + need < limit) return true;
        System.gc();
        return usedNow() + need < limit;
    }

    /** Most seats a game can have on this heap (live heap measured now); Integer.MAX_VALUE on the PC. */
    static int maxSeats() {
        if (!smallHeap()) return Integer.MAX_VALUE;
        System.gc();
        long room = maxHeap() * 9 / 10 - usedNow();
        return (int) Math.max(0, Math.min(8, room / PER_SEAT));
    }

    static String lowMemoryNote(int done, int planned) {
        return "Stopped after " + done + " of " + planned + " games: this device is low on memory for another game"
                + " (" + (maxHeap() / MB) + " MB for the app). Fewer opponents need less memory.";
    }

    /**
     * Undo history allowed on a small heap before undo pauses (UndoSupport): an eighth of the heap (62 MB at 512 MB, 48 MB
     * at 400 MB), or -Dmtgar.undoCapMb. On the PC: no cap of ours (Forge's own budget applies).
     */
    static long undoCapBytes() {
        if (!smallHeap()) return Long.MAX_VALUE;
        long mb = Long.getLong("mtgar.undoCapMb", 0);
        return mb > 0 ? mb * MB : maxHeap() / 8;
    }

    /** Heap in use right now (no GC). */
    static long usedNow() {
        Runtime rt = Runtime.getRuntime();
        return rt.totalMemory() - rt.freeMemory();
    }

    /**
     * Stale cast-time snapshots are dropped at each turn start: on small heaps (phones), or always with
     * -Dmtgar.trimLki=true; -Dmtgar.trimLki=false switches it off. The PC keeps Forge's behaviour unchanged.
     */
    static boolean trimLki() {
        String p = System.getProperty("mtgar.trimLki");
        return p == null || p.isBlank() ? smallHeap() : Boolean.parseBoolean(p);
    }

    /**
     * R21 memory: the biggest part of a long game's heap. When a spell is cast, Forge stores on the card's "cast" ability
     * (Card.castSA) a list of last-known-information (LKI) copies of every card on the battlefield and in graveyards at
     * that moment (MagicStack.addAndUnfreeze). The ability stays on the card for the rest of the game, and each LKI copy
     * still reaches the card object it was copied from (castSA -> cardState -> permanentAbility -> hostCard), whose own
     * cast ability holds the board of ITS cast, and so on: the boards of all earlier casts stay alive in a chain. Heap dumps
     * of a 4-player pod at turn 40: ~90 of ~160 MB of game objects hang off these lists, and Forge's undo recorder mirrors
     * the whole game graph, so undo paid for them a second time.
     *
     * Who reads a cast ability's list: the spell while it resolves (on the stack), and the permanent's enter-the-battlefield
     * checks right after ("Count$LastStateBattlefieldWithFallback", "Count$Presence_": AbilityUtils, used by 17 scripts, 15
     * instants/sorceries and 2 creatures' ETB). Nothing reads it once those have resolved. So at the start of each turn
     * (the stack is empty, nothing is resolving) every cast ability's list is emptied, exactly as Forge itself does for
     * the cast ability of every LKI copy (CardCopyService.getLKICopy: castSA last state = CardCollection.EMPTY), and an
     * emptied list makes "WithFallback" use the current board, as Forge does for a card that was not cast. Turn starts are
     * undo barriers, so this never interacts with an undo. Runs on the game thread (Forge posts events synchronously).
     * The same is done for two other stale holders of such lists found in the dumps: the ability that exiled a card
     * (Card.exiledSA; Forge only asks it whether it was a Warp) and replacement effects' abilities (ReplacementHandler sets
     * their lists afresh every time it applies one).
     * Only on small heaps (phones) unless -Dmtgar.trimLki=true: the PC keeps Forge's behaviour.
     */
    static final class LkiTrim {
        private static final boolean DEBUG = Boolean.getBoolean("mtgar.memory.debug");
        private static final int MAX_STEPS = 256;   // per starting card: the chain of earlier copies
        private final forge.game.Game game;
        int trimmed;   // tests / logging

        LkiTrim(forge.game.Game game) { this.game = game; }

        @com.google.common.eventbus.Subscribe
        public void onTurn(forge.game.event.GameEventTurnBegan e) {
            try {
                if (!game.getStack().isEmpty()) return;
                java.util.Set<forge.game.card.Card> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
                for (forge.game.card.Card c : game.getCardsInGame()) trim(c, seen);
                for (forge.game.card.Card c : game.getLastStateBattlefield()) trim(c, seen);
                for (forge.game.card.Card c : game.getLastStateGraveyard()) trim(c, seen);
                for (forge.game.player.Player p : game.getRegisteredPlayers()) {
                    for (forge.game.card.Card c : p.getCommanders()) trim(c, seen);
                    for (forge.game.card.Card c : p.getSpellsCastSinceBegOfYourLastTurn()) trim(c, seen);   // LKI copies of spells cast
                }
                if (DEBUG) System.err.println("[memory] turn " + e.turnNumber() + ": cast snapshots emptied so far " + trimmed + " (" + seen.size() + " cards walked)");
            } catch (RuntimeException ex) {
                // only memory: never let this disturb the game
            }
        }

        private void empty(forge.game.spellability.SpellAbility sa) {
            var bf = sa.getLastStateBattlefield();
            var gy = sa.getLastStateGraveyard();
            if ((bf == null || bf.isEmpty()) && (gy == null || gy.isEmpty())) return;
            sa.setLastStateBattlefield(forge.game.card.CardCollection.EMPTY);
            sa.setLastStateGraveyard(forge.game.card.CardCollection.EMPTY);
            trimmed++;
        }

        private static void queue(java.util.ArrayDeque<forge.game.card.Card> work, java.util.Set<forge.game.card.Card> seen, forge.game.card.Card c) {
            if (c != null && !seen.contains(c)) work.add(c);
        }

        /** Empties c's stale ability lists, then follows the abilities to the card objects they were made from. */
        private void trim(forge.game.card.Card start, java.util.Set<forge.game.card.Card> seen) {
            java.util.ArrayDeque<forge.game.card.Card> work = new java.util.ArrayDeque<>();
            work.add(start);
            int steps = 0;
            while (!work.isEmpty() && steps++ < MAX_STEPS) {
                forge.game.card.Card c = work.poll();
                if (c == null || !seen.add(c)) continue;
                // the cast ability (the board when the card was cast), and the cards it was made from
                forge.game.spellability.SpellAbility sa = c.getCastSA();
                if (sa != null) {
                    empty(sa);
                    queue(work, seen, sa.getHostCard());
                    forge.game.card.CardState st = sa.getCardState();
                    queue(work, seen, st == null ? null : st.getCard());
                }
                // the ability that exiled the card (Forge only asks it "was it warp?", Card.java isWarped)
                forge.game.spellability.SpellAbility ex = c.getExiledSA();
                if (ex != null) {
                    empty(ex);
                    queue(work, seen, ex.getHostCard());
                }
                // replacement effects: ReplacementHandler sets their ability's lists afresh every time it applies one
                for (forge.game.replacement.ReplacementEffect re : c.getReplacementEffects()) {
                    forge.game.spellability.SpellAbility ov = re.getOverridingAbility();
                    if (ov != null) empty(ov);
                }
            }
        }
    }
}
