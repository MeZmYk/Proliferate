// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayDeque;
import java.util.Deque;

import com.google.gson.JsonObject;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.undo.UndoManager;

/**
 * Round 10: Undo for misclicks, on top of Forge's own undo (forge.game.undo.UndoManager, the one Forge's desktop
 * screen uses for its "Undo" button). How Forge does it: right before a human gets a priority prompt it takes a
 * checkpoint (a snapshot of the whole game); "undo" restores the previous checkpoint, i.e. the moment before your last
 * action at priority (a land tapped for mana, a land played, a spell cast or an ability activated, with everything its
 * payment did). Forge clears the history (a "barrier") whenever going back would be unfair: a new step or turn began,
 * a card was drawn or milled, something random happened (shuffle, coin flip), hidden cards were shown (scry, surveil,
 * reveals), another player acted. The bridge adds its own barriers in Decider (another player got priority, something
 * on the stack resolved, a card left a library, a reveal was sent), so an undo can never take back anything another
 * player has seen you do or anything you learned.
 *
 * The bridge's priority question replaces Forge's own prompt (BridgeController.chooseSpellAbilityToPlay), so this
 * class calls the checkpoint itself before asking, describes what an undo would take back ("undo" on the decision),
 * and performs it on the game thread when the client replies {"undo":true} (then the same priority is asked again).
 * -Dmtgar.undo=false switches it off (no snapshots are taken at all).
 */
final class UndoSupport {
    static final boolean ENABLED = !"false".equalsIgnoreCase(System.getProperty("mtgar.undo", "true"));

    private final Game game;
    private final Player player;

    /** One undoable action: what the player chose at a priority prompt; noop = a cast that was cancelled (nothing changed). */
    private record Step(String label, boolean noop, int cardId, Object[] saved) {}   // cardId: 0.3.3 (undo audit #6), the card it was done with (-1: none); saved: the journals before it

    /**
     * 0.3.3 (undo audit #6: Practice totals and the game's cast list counted an undone and recast spell twice): counters
     * kept outside Forge's game state (LiveGame's cast list, Practice's per-turn numbers, the curve tracker) are saved when
     * the player acts at a priority prompt and put back when that action is undone. Game thread only.
     */
    interface Journal {
        Object save();
        void restore(Object saved);
    }

    private static final java.util.Map<Game, java.util.List<Journal>> JOURNALS = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /**
     * 0.3.3 (channel review: a memory leak): the journals hold their game, so this weak-keyed map never clears itself. LiveGame
     * opens it only for a game with a bridge seat (nobody can undo in an all-AI test game) and closes it on every way out of
     * play(): a normal end, a time-out, a cancelled test, an engine failure.
     */
    static void openJournals(Game g) {
        if (g != null && ENABLED) JOURNALS.put(g, new java.util.concurrent.CopyOnWriteArrayList<>());
    }

    static void closeJournals(Game g) { if (g != null) JOURNALS.remove(g); }

    /** Games with open journals now (tests). */
    static int openJournalGames() { return JOURNALS.size(); }

    static void journal(Game g, Journal j) {
        java.util.List<Journal> js = g == null || j == null ? null : JOURNALS.get(g);
        if (js != null) js.add(j);
    }

    private static Object[] saveJournals(Game g) {
        java.util.List<Journal> js = g == null ? null : JOURNALS.get(g);
        if (js == null || js.isEmpty()) return null;
        Object[] out = new Object[js.size()];
        for (int i = 0; i < out.length; i++) {
            try { out[i] = js.get(i).save(); } catch (RuntimeException e) { out[i] = null; }
        }
        return out;
    }

    private static void restoreJournals(Game g, Object[] saved) {
        java.util.List<Journal> js = g == null || saved == null ? null : JOURNALS.get(g);
        if (js == null) return;
        for (int i = 0; i < Math.min(saved.length, js.size()); i++) {
            if (saved[i] == null) continue;
            try { js.get(i).restore(saved[i]); } catch (RuntimeException e) { System.err.println("[undo] a counter could not be put back: " + e); }
        }
    }

    /** Newest first; always as long as Forge's undo depth (trimmed at each checkpoint). */
    private final Deque<Step> steps = new ArrayDeque<>();
    private String pendingLabel = null;
    private int pendingCard = -1;
    private Object[] pendingSaved = null;
    private boolean pendingNoop = false;

    UndoSupport(Game game, Player player) {
        this.game = game;
        this.player = player;
        if (!ENABLED && game != null) game.getUndoManager().setMode(UndoManager.Mode.OFF);
    }

    private UndoManager um() { return game.getUndoManager(); }

    /**
     * Game thread, right before this player is asked a priority question: Forge's checkpoint (cheap after the first
     * one: only what changed is recorded), then the action chosen at the previous prompt becomes an undo step.
     */
    void checkpoint() {
        if (!ENABLED || game == null) return;
        try {
            UndoManager um = um();
            // R15 boards-b (perf): a snapshot costs time in proportion to what is in the game, and every stack resolution is a
            // barrier, so a combo loop takes a FULL snapshot before every priority question: Kiki-Jiki + Zealous Conscripts
            // to 300 tokens took 536 s with undo vs 38 s without (about 1.5 s per click at the end). After two snapshots in a
            // row slower than SLOW_MS, undo pauses while the battlefield is at least that big ("The board is too big for
            // undo"), and comes back once it is a quarter smaller and the stack is empty.
            int inPlay = game.getCardsIn(forge.game.zone.ZoneType.Battlefield).size();
            // (resumes only with an empty stack: 300 end-step triggers on the stack made a snapshot take 3-4 s)
            if (pausedAt > 0 && inPlay < pausedAt * 3 / 4 && game.getStack().isEmpty()) { pausedAt = 0; slowInARow = 0; pausedForMemory = false; }
            if (pausedAt > 0) {
                um.barrier(pausedForMemory ? LOW_MEMORY : TOO_BIG);
                steps.clear();
                pendingLabel = null;
                pendingNoop = false;
                return;
            }
            long t0 = System.nanoTime();
            String before = um.whyNot();
            um.checkpoint(game, player);
            keepTrueReason(before, um.whyNot());
            long ms = (System.nanoTime() - t0) / 1_000_000;
            slowInARow = ms > SLOW_MS ? slowInARow + 1 : 0;
            if (ms > 100 && Boolean.getBoolean("mtgar.undo.timing")) System.err.println("[undo] checkpoint " + ms + " ms, " + inPlay + " cards in play");
            if (slowInARow >= 2) {
                pausedAt = inPlay;
                System.err.println("[undo] paused: snapshots took " + ms + " ms with " + inPlay + " cards on the battlefield");
            }
            // R21 memory: on a small heap (a phone) the undo copy of a long game must leave room for the game itself. Over
            // Memory.undoCapBytes() undo pauses like a too-big board (it comes back when the board is a quarter smaller),
            // and its copy is freed at once. The PC (a big heap) never gets here.
            long held = Memory.smallHeap() ? retained(um) : 0;
            if (held > Memory.undoCapBytes()) {
                pausedAt = Math.max(1, inPlay);
                freeHistory(um);
                um.barrier(LOW_MEMORY);
                steps.clear();
                pendingLabel = null;
                pendingNoop = false;
                System.err.println("[undo] paused: the undo history (" + (held >> 20) + " MB) is over this device's budget ("
                        + (Memory.undoCapBytes() >> 20) + " MB), " + inPlay + " cards on the battlefield");
                return;
            }
            if (pendingLabel != null) steps.push(new Step(pendingLabel, pendingNoop, pendingCard, pendingSaved));
            pendingLabel = null;
            pendingNoop = false;
            int depth = um.depth();
            while (steps.size() > depth) steps.removeLast();   // a barrier (or the size cap) dropped the oldest steps
        } catch (RuntimeException e) {
            System.err.println("[undo] checkpoint failed: " + e);
            steps.clear();
        }
    }

    /**
     * R15 table-polish (LO-13): Forge's checkpoint sets "randomness used" when any random draw happened since the last
     * prompt, and that overwrote the reason the bridge had already recorded. With AI opponents the draws are nearly
     * always the AI deciding while it held priority over your spell, so Undo said "Something random happened" when the
     * true reason was "another player had priority". Keep the earlier, more precise reason for the message (the refusal
     * itself is unchanged); it is forgotten as soon as something becomes undoable again.
     */
    private String trueReason = null;

    private void keepTrueReason(String before, String after) {
        boolean randomNow = after != null && after.startsWith("randomness");
        if (!randomNow) { trueReason = null; return; }
        if (before != null && !before.startsWith("randomness")) trueReason = before;
        // before also "randomness": nothing became undoable in between, keep the reason found earlier (if any)
    }

    /** R21 memory: the reason shown while undo is paused for memory (friendly(): "Not enough memory for undo right now"). */
    static final String LOW_MEMORY = "Low memory: undo paused on this device";
    private boolean pausedForMemory = false;

    /** R21 memory: Forge's estimate of the heap its undo history pins (UndoManager.retainedBytes, private); 0 = unknown. */
    private static long retained(UndoManager um) {
        try {
            java.lang.reflect.Method m = RETAINED;
            return m == null ? 0 : (Long) m.invoke(um);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return 0;
        }
    }

    private static final java.lang.reflect.Method RETAINED = retainedMethod();

    private static java.lang.reflect.Method retainedMethod() {
        try {
            java.lang.reflect.Method m = UndoManager.class.getDeclaredMethod("retainedBytes");
            m.setAccessible(true);
            return m;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;   // Forge changed: no memory cap (Forge's own heap checks still apply)
        }
    }

    /** R21 memory: game thread: frees the whole history and the recorder's copy of the game, keeps the undo mode. */
    private void freeHistory(UndoManager um) {
        UndoManager.Mode mode = um.mode();
        um.setMode(UndoManager.Mode.OFF);
        um.checkpoint(game, player);   // with the mode OFF this only empties the recorder (Forge: resetRecorder)
        um.setMode(mode);
        pausedForMemory = true;
    }

    /** R15 boards-b (perf): see checkpoint(). */
    static final long SLOW_MS = Long.getLong("mtgar.undo.slowMs", 400);
    static final String TOO_BIG = "Board too big for undo";
    private int slowInARow = 0;
    private int pausedAt = 0;   // battlefield size when undo paused (0 = not paused)

    /** The player chose this at the priority prompt (it becomes undoable at the next checkpoint, if no barrier comes). */
    void chose(SpellAbility sa) {
        pendingLabel = sa == null ? "Pass priority" : describe(sa);
        pendingCard = sa == null || sa.getHostCard() == null ? -1 : sa.getHostCard().getId();
        pendingSaved = sa == null ? null : saveJournals(game);
        pendingNoop = false;
        landPlayed = sa != null && sa.isLandAbility() && sa.getHostCard() != null ? sa.getHostCard().getName() : null;
        before = sa == null || sa.isLandAbility() ? null : fingerprint();
    }

    private String landPlayed = null;   // 0.3.3 (undo audit #1): the land just played (until the next choice)
    private String before = null;       // 0.3.3 (undo audit #2): the board before this cast

    /** 0.3.3 (undo audit #1): the name of the land the player's last choice played, or null. */
    String landJustPlayed() { return ENABLED && landPlayed != null && pendingLabel != null && !pendingNoop ? landPlayed : null; }

    /**
     * 0.3.3 (undo audit #2): what a cancelled cast can leave behind: discarded, sacrificed or exiled cards, tapped sources,
     * life, counters, floating mana. Hand and library contents only by card id (nothing hidden is recorded or shown).
     */
    private String fingerprint() {
        try {
            StringBuilder sb = new StringBuilder();
            for (Player p : game.getPlayers()) {
                sb.append(p.getLife()).append(p.getCounters()).append('p').append(p.getManaPool().totalMana());
                for (forge.game.zone.ZoneType z : new forge.game.zone.ZoneType[] { forge.game.zone.ZoneType.Hand, forge.game.zone.ZoneType.Battlefield,
                        forge.game.zone.ZoneType.Graveyard, forge.game.zone.ZoneType.Exile, forge.game.zone.ZoneType.Command }) {
                    sb.append(z);
                    for (Card c : p.getCardsIn(z)) sb.append(c.getId()).append(c.isTapped() ? "T" : "").append(c.getCounters().isEmpty() ? "" : c.getCounters().toString()).append(',');
                }
            }
            return sb.toString();
        } catch (RuntimeException e) {
            return null;   // unknown: as before, a cancelled cast counts as no change
        }
    }

    /**
     * Forge played (true) or cancelled (false: Cancel while targeting / paying) the action. 0.3.3 (undo audit #2): a cancel
     * that left something behind (Insolent Neonate's discard, a sacrificed Treasure, a pain land's life) is a real step Z
     * takes back ("... (cancelled)"); only a cancel that changed nothing is skipped. Forge's checkpoint from before the cast
     * is what Z restores; draws, mills and random results stay barriers as before.
     */
    void played(SpellAbility sa, boolean ok) {
        if (!ok && pendingLabel != null) {
            String now = fingerprint();
            pendingNoop = before == null || now == null || before.equals(now);
            if (!pendingNoop) pendingLabel = pendingLabel + " (cancelled)";
        }
    }

    /** "Cast Lightning Bolt", "Tap Forest for mana", "Play Forest", "Activate Sol Ring". */
    static String describe(SpellAbility sa) {
        Card c = sa.getHostCard();
        String name = c == null ? "it" : c.getName();
        if (sa.isManaAbility()) return "Tap " + name + " for mana";
        if (sa.isLandAbility()) return "Play " + name;
        if (sa.isSpell()) return "Cast " + name;
        return "Activate " + name;
    }

    /** True when an undo would really change something now. Call after checkpoint(). */
    boolean canUndo() {
        if (!ENABLED || game == null) return false;
        try {
            if (!um().canUndo(player)) return false;
        } catch (RuntimeException e) {
            return false;
        }
        for (Step s : steps) if (!s.noop()) return true;
        return false;
    }

    /**
     * For the decision: {"can":true,"label":"Tap Forest for mana","steps":2} (label = what one undo takes back, steps =
     * how many undos in a row are possible) or {"can":false,"why":"A card was drawn (hidden information)"}.
     */
    JsonObject info() {
        JsonObject o = new JsonObject();
        boolean can = canUndo();
        o.addProperty("can", can);
        if (can) {
            int n = 0;
            String label = null;
            int card = -1;
            for (Step s : steps) if (!s.noop()) { if (label == null) { label = s.label(); card = s.cardId(); } n++; }
            o.addProperty("label", label);
            // 0.3.3 (undo audit #6: with two Forests tapped, clicking the first untapped the last one): which card it was
            if (card >= 0) o.addProperty("cardId", card);
            o.addProperty("steps", n);
        } else {
            o.addProperty("why", whyNot());
        }
        return o;
    }

    /** Why Undo is off right now, in a player's words (Forge's barrier reason translated). */
    String whyNot() {
        if (!ENABLED || game == null) return "Undo is switched off on this server";
        String r;
        try {
            r = um().whyNot();
        } catch (RuntimeException e) {
            r = null;
        }
        if (!steps.isEmpty() && r == null) return "Nothing to take back: your last cast was cancelled";
        if (r != null && r.startsWith("randomness") && trueReason != null) r = trueReason;   // R15 table-polish (LO-13)
        // 0.3.3 (B-70: Gruul Turf, a Temple, any land with Courser of Kruphix out: Undo refused without a useful reason)
        if (r != null && r.toLowerCase().contains("resolved") && landPlayed != null)
            return "A trigger resolved after you played " + landPlayed + ", so the land can't be taken back";
        return friendly(r);
    }

    static String friendly(String r) {
        if (r == null || r.isBlank()) return "Nothing to undo yet: you have not done anything since you got priority";
        String t = r.toLowerCase();
        if (t.startsWith("phase begin")) return "A new step began; undo only works within the step";
        if (t.startsWith("turn ended")) return "The turn ended";
        if (t.contains("another player had priority") || t.contains("opponent acted") || t.contains("another player")) return "An opponent has acted since";   // R15 table-polish (LO-13): plain words
        if (t.contains("opponent declared")) return "An opponent declared attackers or blockers";
        if (t.contains("card drawn")) return "A card was drawn (hidden information)";
        if (t.contains("milled")) return "Cards were milled (hidden information)";
        if (t.contains("left a library")) return "A card left a library (hidden information)";
        if (t.contains("random")) return "Something random happened (shuffle, coin flip, die roll)";
        if (t.contains("information revealed") || t.contains("reveal") || t.contains("scry") || t.contains("surveil")) return "You saw hidden cards since then";
        if (t.contains("resolved")) return "Something on the stack resolved";
        if (t.contains("low memory")) return "Not enough memory for undo right now";
        if (t.contains("too big for undo")) return "Undo is paused: the board is so big that it would slow every action down";   // R15 boards-b
        if (t.contains("undo is off")) return "Undo is switched off";
        if (t.contains("taken back")) return "An action was taken back by the game";
        return r;
    }

    /**
     * Game thread: undo the newest real action (a cancelled cast in between is skipped). Returns what was undone, or null
     * if Forge refused (nothing changed).
     */
    String undo() {
        if (!canUndo()) return null;
        UndoManager um = um();
        String undone = null;
        try {
            while (!steps.isEmpty() && um.canUndo(player)) {
                Step s = steps.pop();
                if (!um.undo(game)) { steps.clear(); return undone; }
                restoreJournals(game, s.saved());   // newest first: the oldest step undone sets them last
                if (!s.noop()) { undone = s.label(); break; }
            }
        } catch (RuntimeException e) {
            System.err.println("[undo] failed: " + e);
            steps.clear();
            return undone;
        }
        pendingLabel = null;
        pendingNoop = false;
        return undone;
    }

    /**
     * R14 engine (perf: a finished game kept 250-300 MB of undo snapshots alive until the next game): the game is over,
     * free its whole undo history and the recorder's registry now. Safe to call from any thread once the game thread
     * has finished.
     */
    static void release(Game game) {
        if (game == null) return;
        JOURNALS.remove(game);
        try {
            UndoManager um = game.getUndoManager();
            um.setMode(UndoManager.Mode.OFF);
            java.lang.reflect.Method drop = UndoManager.class.getDeclaredMethod("dropHistory", String.class);
            drop.setAccessible(true);
            drop.invoke(um, "Game over");
        } catch (ReflectiveOperationException | RuntimeException e) {
            // Forge changed: the history is still cleared by setMode(OFF); the registry goes with the game
        }
    }

    /** A barrier from the bridge (Decider): nothing before this moment can be undone any more. */
    static void barrier(Game game, String why) {
        if (!ENABLED || game == null) return;
        try {
            game.getUndoManager().barrier(why);
        } catch (RuntimeException e) {
            // never let undo bookkeeping break the game
        }
    }
}
