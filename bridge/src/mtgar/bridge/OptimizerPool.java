// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import forge.card.CardRules;
import forge.game.GameFormat;
import forge.item.PaperCard;
import forge.model.FModel;

/**
 * R12 optimizer: the CANDIDATE POOL for card suggestions, with no network. R13: synergy v2.
 *
 * Corpus ("how often is this card played with this commander"), all local and permitted:
 *   - Forge's own bundled deck-generation data, res/deckgendecks/Commander.dat (Forge's CardThemedMatrixIO: for each
 *     commander, how many of Forge's sample commander decklists with that commander run each card; the commander's
 *     most-played card's count stands for its number of sample decks), and
 *   - R13: Forge's 184 bundled Commander precons (res/quest/commanderprecons/*.dck), one deck each for its commander(s).
 * Per commander C (identity I) and card X:
 *   k, n   = decks of C running X, decks of C
 *   with   = k / n (shown only when n >= 5)
 *   base   = R13: the share of decks of commanders with the SAME colour identity I running X (pooled: sum k / sum n over
 *            those commanders), shrunk toward the card's all-commander share ("usual") when that identity has few decks:
 *            base = (K_I + 30 * usual) / (N_I + 30)
 *   inc'   = damped inclusion for small samples: (k + 10 * base) / (n + 10), so 2 of 2 decks is not "100%"
 *   lift   = inc' - base (EDHREC's definition of synergy, on our own data; never called EDHREC in the app)
 *   usual  = the card's average "with" over every commander whose colour identity could run it (the R12 baseline, now
 *            only the fallback for thin identities and for commanders missing from the corpus)
 * These are labelled "Our estimate (Forge deck data + Forge precons)" in the app. A commander missing from the corpus
 * (newer cards) has no k/n; OptimizerPlan then leans on style fit, commander text, combos and popularity (Scryfall rank).
 *
 * Candidates: Commander-legal (Forge's Commander format: card pool + banned list), inside the commander's colour
 * identity, not already in the deck, not a basic land, not made for many copies ("A deck can have any number of cards
 * named ..."), and seen in the corpus at least once.
 */
final class OptimizerPool {
    private OptimizerPool() {}

    static final double BASE_SHRINK = 30, INC_SHRINK = 10;

    /** The corpus statistics (pure Java, so the formulas can be tested on made-up numbers). */
    static final class Stats {
        final Map<String, Map<String, Integer>> k;         // commander -> card -> decks running it
        final Map<String, Integer> n;                      // commander -> decks
        final Map<String, Integer> mask;                   // commander -> colour identity (absent = unknown)
        final Map<Integer, Map<String, Integer>> kId = new HashMap<>();
        final Map<Integer, Integer> nId = new HashMap<>();
        final Map<String, Double> usual = new HashMap<>();

        /** cardMask: each card's colour identity (for "usual": the commanders that could run it). */
        Stats(Map<String, Map<String, Integer>> k, Map<String, Integer> n, Map<String, Integer> mask, Map<String, Integer> cardMask) {
            this.k = k; this.n = n; this.mask = mask;
            int[] commandersWithMask = new int[32];
            Map<String, Double> sum = new HashMap<>();
            for (Map.Entry<String, Map<String, Integer>> e : k.entrySet()) {
                int decks = Math.max(1, n.getOrDefault(e.getKey(), 1));
                Integer cm = mask.get(e.getKey());
                int m = cm == null ? 31 : cm;
                for (int s = 0; s < 32; s++) if ((s & ~m) == 0) commandersWithMask[s]++;
                for (Map.Entry<String, Integer> c : e.getValue().entrySet()) sum.merge(c.getKey(), Math.min(1.0, (double) c.getValue() / decks), Double::sum);
                if (cm == null) continue;   // an unknown identity never pollutes a baseline
                nId.merge(cm, decks, Integer::sum);
                Map<String, Integer> pool = kId.computeIfAbsent(cm, x -> new HashMap<>());
                for (Map.Entry<String, Integer> c : e.getValue().entrySet()) pool.merge(c.getKey(), Math.min(c.getValue(), decks), Integer::sum);
            }
            for (Map.Entry<String, Double> e : sum.entrySet()) {
                int cnt = commandersWithMask[cardMask.getOrDefault(e.getKey(), 0) & 31];
                usual.put(e.getKey(), Math.min(1, e.getValue() / Math.max(1, cnt)));
            }
        }

        /** Share of same-identity decks running the card, shrunk toward "usual" when the identity has few decks. */
        double base(String card, int identity) {
            int nn = nId.getOrDefault(identity, 0);
            int kk = kId.getOrDefault(identity, Map.of()).getOrDefault(card, 0);
            return (kk + BASE_SHRINK * usual.getOrDefault(card, 0.0)) / (nn + BASE_SHRINK);
        }

        int decks(String commander) { return n.getOrDefault(commander, 0); }

        int count(String commander, String card) { Map<String, Integer> m = k.get(commander); return m == null ? 0 : m.getOrDefault(card, 0); }

        /** Raw share k / n, or -1 when the commander is not in the corpus. */
        double with(String commander, String card) {
            if (!k.containsKey(commander)) return -1;
            return Math.min(1.0, (double) count(commander, card) / Math.max(1, decks(commander)));
        }

        /** Damped inclusion (k + 10 base) / (n + 10). */
        double damped(String commander, String card, double base) {
            return (count(commander, card) + INC_SHRINK * base) / (decks(commander) + INC_SHRINK);
        }

        int identityDecks(int identity) { return nId.getOrDefault(identity, 0); }
    }

    private static volatile Stats stats;
    private static volatile int precons;
    private static volatile String loadError;

    /** Loads Forge's Commander deck data and precons once (a few seconds); false if the deck data is missing. */
    static synchronized boolean load() {
        if (stats != null) return true;
        if (loadError != null) return false;
        try {
            // 2026-12-17 speed: Forge already loaded this at start (deck generation); reading the 7 MB file again,
            // unbuffered, made the first Optimize take 7-9 s. Read it here only if Forge did not.
            Map<String, List<Map.Entry<PaperCard, Integer>>> m = forge.deck.CardRelationMatrixGenerator.cardPools.get("Commander");
            if (m == null || m.isEmpty()) m = forge.deck.io.CardThemedMatrixIO.loadMatrix("Commander");
            if (m == null || m.isEmpty()) { loadError = "Forge's Commander deck data (res/deckgendecks/Commander.dat) is missing"; return false; }
            Map<String, Map<String, Integer>> bc = new HashMap<>();
            Map<String, Integer> nn = new HashMap<>(), masks = new HashMap<>(), cardMask = new HashMap<>();
            for (Map.Entry<String, List<Map.Entry<PaperCard, Integer>>> e : m.entrySet()) {
                Map<String, Integer> cards = bc.computeIfAbsent(e.getKey(), x -> new HashMap<>());
                int max = 1;
                for (Map.Entry<PaperCard, Integer> c : e.getValue()) {
                    if (c.getKey() == null) continue;
                    cards.merge(c.getKey().getName(), c.getValue(), Integer::sum);
                    max = Math.max(max, c.getValue());
                    cardMask.computeIfAbsent(c.getKey().getName(), x -> (int) c.getKey().getRules().getColorIdentity().getColor());
                }
                nn.merge(e.getKey(), max, Integer::sum);
                PaperCard cmd = FModel.getMagicDb().getCommonCards().getCard(e.getKey());
                if (cmd != null) masks.put(e.getKey(), (int) cmd.getRules().getColorIdentity().getColor());
            }
            int pc = addPrecons(bc, nn, masks, cardMask);
            precons = pc;
            stats = new Stats(bc, nn, masks, cardMask);
            return true;
        } catch (RuntimeException | LinkageError e) {
            loadError = "could not read Forge's deck data: " + e;
            return false;
        }
    }

    /** R13: Forge's bundled Commander precons as extra sample decks (one deck per precon, for each of its commanders). */
    private static int addPrecons(Map<String, Map<String, Integer>> bc, Map<String, Integer> nn, Map<String, Integer> masks, Map<String, Integer> cardMask) {
        java.io.File dir = new java.io.File(LiveGame.PRECONS);
        java.io.File[] files = dir.listFiles((d, f) -> f.toLowerCase(Locale.ROOT).endsWith(".dck"));
        if (files == null) return 0;
        int used = 0;
        for (java.io.File f : files) {
            try {
                forge.deck.Deck d = forge.deck.io.DeckSerializer.fromFile(f);
                if (d == null || !d.has(forge.deck.DeckSection.Commander)) continue;
                List<String> cmds = new ArrayList<>();
                for (Map.Entry<PaperCard, Integer> e : d.get(forge.deck.DeckSection.Commander)) cmds.add(e.getKey().getName());
                Set<String> cards = new HashSet<>();
                for (Map.Entry<PaperCard, Integer> e : d.getMain()) {
                    if (e.getKey().getRules().getType().isBasicLand()) continue;
                    cards.add(e.getKey().getName());
                    cardMask.computeIfAbsent(e.getKey().getName(), x -> (int) e.getKey().getRules().getColorIdentity().getColor());
                }
                for (String c : cmds) {
                    Map<String, Integer> m = bc.computeIfAbsent(c, x -> new HashMap<>());
                    for (String card : cards) m.merge(card, 1, Integer::sum);
                    for (String other : cmds) if (!other.equals(c)) m.merge(other, 1, Integer::sum);   // a partner is "run" with its partner
                    nn.merge(c, 1, Integer::sum);
                    if (!masks.containsKey(c)) {
                        PaperCard pc = FModel.getMagicDb().getCommonCards().getCard(c);
                        if (pc != null) masks.put(c, (int) pc.getRules().getColorIdentity().getColor());
                    }
                }
                used++;
            } catch (RuntimeException bad) {
                // a precon Forge cannot read is skipped
            }
        }
        return used;
    }

    static String loadError() { return loadError; }

    /** "Forge deck data + 184 Forge precons" (what the numbers come from). */
    static String source() { load(); return "Forge deck data" + (precons > 0 ? " + " + precons + " Forge precons" : ""); }

    /** Raw share of this commander's sample decks that run the card (0-1), or -1 when the commander is not in the corpus. */
    static double with(List<String> commanders, String card) {
        if (!load()) return -1;
        double best = -1;
        for (String c : commanders) best = Math.max(best, stats.with(c, card));
        return best;
    }

    static boolean known(List<String> commanders) {
        if (!load()) return false;
        for (String c : commanders) if (stats.k.containsKey(c)) return true;
        return false;
    }

    /** How many sample decks the corpus has for this commander. */
    static int sampleDecks(List<String> commanders) {
        if (!load()) return 0;
        int n = 0;
        for (String c : commanders) n = Math.max(n, stats.decks(c));
        return n;
    }

    static double usual(String card) {
        if (!load()) return 0;
        return stats.usual.getOrDefault(card, 0.0);
    }

    /** R13: the same-colour-identity baseline share of a card (see the class comment). */
    static double baseline(String card, int identity) {
        if (!load()) return 0;
        return stats.base(card, identity & 31);
    }

    /** R13: how many sample decks have exactly this colour identity. */
    static int identityDecks(int identity) { return load() ? stats.identityDecks(identity & 31) : 0; }

    /**
     * One candidate card. with = raw share (-1 = commander not in the corpus), n = the commander's sample decks,
     * base = same-identity share, inc = damped inclusion. lift = inc - base (0 when the commander is unknown).
     */
    record Cand(PaperCard card, RealCurve.Info info, String hay, double with, double usual, boolean gameChanger, double base, int n, double inc) {
        String name() { return card.getName(); }
        double lift() { return with < 0 ? 0 : inc - base; }
    }

    private static final Map<String, List<Cand>> CACHE = new HashMap<>();

    /**
     * Candidates for a deck: legal, in colour identity, not in the deck, seen in the corpus. Cached per commander set
     * (the deck filter is applied on every call).
     */
    static List<Cand> candidates(List<String> commanders, int identityMask, Set<String> inDeck, BracketAnalyzer.Data data) {
        if (!load()) return List.of();
        String key = String.join("|", commanders) + "#" + identityMask + "#" + (data == null ? 0 : data.gameChangers.size());
        List<Cand> all;
        synchronized (CACHE) {
            all = CACHE.get(key);
            if (all == null) {
                all = build(commanders, identityMask, data);
                if (CACHE.size() > 12) CACHE.clear();
                CACHE.put(key, all);
            }
        }
        List<Cand> out = new ArrayList<>();
        for (Cand c : all) if (!inDeck.contains(c.name())) out.add(c);
        return out;
    }

    private static List<Cand> build(List<String> commanders, int identityMask, BracketAnalyzer.Data data) {
        GameFormat f = FModel.getFormats().get("Commander");
        Stats st = stats;
        Set<String> seen = new HashSet<>(st.usual.keySet());
        for (String c : commanders) { Map<String, Integer> m = st.k.get(c); if (m != null) seen.addAll(m.keySet()); }
        // the commander with the most sample decks speaks for a partner pair
        String main = null;
        for (String c : commanders) if (st.k.containsKey(c) && (main == null || st.decks(c) > st.decks(main))) main = c;
        int id = identityMask & 31;
        List<Cand> out = new ArrayList<>();
        Set<String> cmdSet = new HashSet<>(commanders);
        for (String name : seen) {
            if (cmdSet.contains(name)) continue;
            PaperCard pc = FModel.getMagicDb().getCommonCards().getCard(name);
            if (pc == null) continue;
            CardRules r = pc.getRules();
            if (r.getType().isBasicLand() || Optimizer.manyCopies(r)) continue;   // 0.3.4 (fb-0182): never ONE Dragon's Approach
            if ((r.getColorIdentity().getColor() & ~identityMask) != 0) continue;
            if (f != null && (f.getBannedCardNames().contains(name) || !f.getFilterRules().test(pc))) continue;
            RealCurve.Info i = RealCurve.of(r);
            if (i == null) continue;
            boolean gc = data != null && data.gameChangers.containsKey(BracketAnalyzer.norm(name));
            double base = st.base(name, id);
            double w = main == null ? -1 : st.with(main, name);
            double inc = main == null ? base : st.damped(main, name, base);
            out.add(new Cand(pc, i, OptimizerStyles.hay(r), w, st.usual.getOrDefault(name, 0.0), gc, base, main == null ? 0 : st.decks(main), inc));
        }
        return out;
    }

    /** One line: what the card does (its first sentence of rules text, reminder text removed, at most ~110 chars). */
    static String does(CardRules r) {
        String t = Optimizer.oracle(r).replaceAll("\\([^)]*\\)", "").replace("\\n", "\n").trim();
        if (t.isEmpty()) return r.getType().toString();
        String[] parts = t.split("\n");
        int at = 0;
        // cost riders ("As an additional cost...", "This spell costs {1} less...") say little: skip them when there is more
        while (at < parts.length - 1 && parts[at].trim().matches("(?i)^(as an additional cost|this spell costs|you may cast this spell|kicker|flash$|enchant \\w+$).*")) at++;
        String first = parts[at].trim();
        // a keyword-only first line ("Flying, haste") reads better with the next line
        if (first.endsWith("—") && parts.length > at + 1) first = first + " " + parts[at + 1].trim().replaceFirst("^•\\s*", "");   // "Choose one —" + its first mode
        else if (first.length() < 24 && parts.length > at + 1 && !first.endsWith(".")) first = first + ". " + parts[at + 1].trim();
        if (first.toLowerCase().startsWith("as an additional cost") && first.indexOf(". ") > 0) first = first.substring(first.indexOf(". ") + 2);
        int dot = first.indexOf(". ");
        if (dot > 30) first = first.substring(0, dot + 1);
        if (first.length() > 110) first = first.substring(0, 107).replaceFirst("\\s+\\S*$", "") + "…";
        return first;
    }

    static String pct(double d) { return String.format(Locale.ROOT, "%d%%", Math.round(100 * d)); }
}
