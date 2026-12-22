// mtg-ar bridge. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 0.3.3 (checklist D44: Mana Clash and Zndrsplt sent one message per coin flip, 8 flips = 8 lines): the results of one card's
 * flips are held until something else is said, asked or resolved, then told in one line. A single flip keeps Forge's own words.
 * One per Decider (seat).
 */
final class CoinFlips {
    /** One result about to be told: whose, good = heads / won, call = somebody called it (won / lost, not heads / tails). */
    record Flip(String card, String who, boolean good, boolean call) {}

    private String card = "", first = null;
    private int total = 0;
    private boolean call = false;
    private final Map<String, int[]> byPlayer = new LinkedHashMap<>();   // good, bad

    /** Another card's flips (or another kind) can't share the line. */
    synchronized boolean fits(Flip f) { return total == 0 || card.equals(f.card()) && call == f.call(); }

    synchronized void add(Flip f, String text) {
        if (total++ == 0) { card = f.card(); call = f.call(); first = text; }
        byPlayer.computeIfAbsent(f.who(), k -> new int[2])[f.good() ? 0 : 1]++;
    }

    /** What to tell now, or null when nothing is held; the record starts again. */
    synchronized String take() {
        if (total == 0) return null;
        String t = total == 1 ? first : card + ": " + tally() + ".";
        total = 0;
        byPlayer.clear();
        return t;
    }

    /** "3 flips so far: 3 won." for the next "call the flip" of the same card, or "". */
    synchronized String soFar(String card, String who) {
        int[] n = total == 0 || !this.card.equals(card) || !call ? null : byPlayer.get(who);
        return n == null ? "" : " " + (n[0] + n[1]) + (n[0] + n[1] == 1 ? " flip" : " flips") + " so far: " + counts(n) + ".";
    }

    private String tally() {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, int[]> e : byPlayer.entrySet()) {
            int[] n = e.getValue();
            b.append(b.length() == 0 ? "" : "; ").append(e.getKey()).append(" flipped ").append(n[0] + n[1])
                    .append(n[0] + n[1] == 1 ? " coin" : " coins").append(" (").append(counts(n)).append(")");
        }
        return b.toString();
    }

    private String counts(int[] n) {
        String good = call ? "won" : "heads", bad = call ? "lost" : "tails";
        return n[1] == 0 ? n[0] + " " + good : n[0] == 0 ? n[1] + " " + bad : n[0] + " " + good + ", " + n[1] + " " + bad;
    }
}
