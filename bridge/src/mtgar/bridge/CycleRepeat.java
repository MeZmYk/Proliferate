// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import forge.game.Game;
import forge.game.event.GameEvent;
import forge.game.event.GameEventGameOutcome;
import forge.game.event.GameEventSpellResolved;
import forge.game.player.Player;

/**
 * 0.3.3 (combos audit #2: "activated and cast combos are never offered a repeat"; 10 of 12 combos took 3 to 8 answers per
 * loop and any activation reset LoopRepeat's streak). Combos the player drives: Kiki-Jiki + Zealous Conscripts, Gravecrawler
 * + Phyrexian Altar, Isochron Scepter + Dramatic Reversal, Basalt Monolith + Rings of Brighthearth, Food Chain, Heliod +
 * Walking Ballista, Mikaeus + Triskelion. One per Decider (one seat), on the game thread, beside LoopRepeat (which keeps
 * the single-question trigger loops).
 *
 * 1. Record. Every answer of this player in one step is a Step: the question (kind + prompt, numbers and card ids blanked)
 *    and the answer (the chosen options' labels, ids blanked, or the reply itself for a number). The list ends with the
 *    step, an opponent's spell or ability, or 400 answers.
 * 2. Detect. After each answer: the shortest L (1..40) for which the last 3L answers are the same L answers three times,
 *    with at least one of your own activated abilities in it, or a spell cast from the very same card each round (Sprout
 *    Swarm bought back; three Lightning Bolts are three cards and no combo), and something resolving in each round. A
 *    repeating question with neither is LoopRepeat's (not offered here).
 * 3. Offer. When the next question is the first of the cycle, it carries "cycleOffer" ({source, steps, rounds, cap,
 *    answer, summary}). The reply {"choose":[answer], "cycle":{"n":N}} starts it (the player types N); {"cycle":{"decline":
 *    true}} stops offering until the step ends.
 * 4. Run. Each question of the cycle is answered here with the recorded answer (the same card when it's still there, else
 *    the one option with that label; tokens of one name are interchangeable). It stops, and the question goes to the
 *    player, on: Stop (Decider.stopLoop, also the memory warning), any question that isn't the next one of the cycle (a
 *    new choice, a different prompt), an answer that is no longer possible or not clear, an opponent's spell or ability,
 *    a new step, N rounds done, the game ending, before your library runs out (LibraryGuard), and before a round that could cost your last life (the recorded rounds
 *    cost life, or a step pays life you don't have). Progress and the end are {"type":"loop"} messages, so the dock's
 *    counter and Stop work as for LoopRepeat. Any three rounds by hand after that are offered again (not after "No thanks").
 *
 * Reminders (fb-0197): a question asked only to remind you of something you could do while your own spell or ability waits
 * ("reminder": "Mana is floating: you can still play Opt from exile") comes in some rounds and not in others. Passed, it is
 * no part of a round: not recorded, and passed for you while a repeat runs. If you did act there, it is a step like any other.
 */
final class CycleRepeat {
    static final int ROUNDS = 3, MAX_LEN = 40, MAX_STEPS = 400;
    static final int CAP = Integer.getInteger("mtgar.cycleCap", 500);
    /** 0.3.3 (A135: Kiki-Jiki to 400 copies ran out of memory and the game was a draw): most permanents one repeat may add. */
    static final int GROW_CAP = Integer.getInteger("mtgar.growCap", 200);

    /** The most rounds one repeat may run when each adds this many permanents. */
    static int capFor(int growth) { return growth <= 0 ? CAP : Math.max(1, Math.min(CAP, GROW_CAP / growth)); }

    static int permanents(Game game) {
        try { return game == null ? 0 : game.getCardsIn(forge.game.zone.ZoneType.Battlefield).size(); } catch (RuntimeException e) { return 0; }
    }

    static final long PROGRESS_MS = 250;

    private final Decider decider;

    CycleRepeat(Decider decider) { this.decider = decider; }

    /** One answer: the question's and the answer's signatures, the reply to replay, the chosen cards' ids. */
    /** labels: the answer's options as compared (optSig); raw: as shown (summaries, "Pay 2 life"). */
    /** about (H-11): the cards each chosen trigger brings back (null = none said). */
    /** moment (fb-0197): what a priority was asked over (see moment()), null with an empty stack; held: Hold stopped there. */
    /** alone (fb-0100): the one thing on the stack, a trigger of yours, or -1 (see alone()). */
    /** tokens (G-16): which of the chosen cards were tokens; split: for "amounts", what each named option got (else null). */
    private record Step(String q, String a, JsonObject reply, List<Integer> ids, List<String> labels, List<String> raw, List<Boolean> tokens, List<JsonElement> split, List<JsonElement> about,
                        boolean act, int tick, int life, int board, int cards, String moment, boolean held, int alone) {
        Step(String q, String a, boolean act, int tick, int life) {
            this(q, a, new JsonObject(), List.of(), List.of(), List.of(), List.of(), null, List.of(), act, tick, life, 0, 0, null, false, -1);
        }
    }

    private final List<Step> steps = new ArrayList<>();
    private final List<String> passed = new ArrayList<>();   // fb-0197: what waited at the reminders passed since the last recorded answer
    private String step = "";
    private boolean declined = false;
    private int resolvedTick = 0;
    private int cycleLen = 0;      // > 0: the last 3 * cycleLen answers repeat (an offer is due at the cycle's first question)

    private static final class Plan {
        List<Step> cycle;
        int pos, rounds, limit, lifeCost, cap = CAP, growth;
        String source;
        LibraryGuard library = new LibraryGuard();   // 0.3.3 (E-2)
        long lastProgress;
        final List<String> passed = new ArrayList<>();   // the same as CycleRepeat.passed, for the round running now
        int alone = -1;   // what waited alone at the start of the round running now (see alone())
        boolean armed;   // Hold was set for the next answer (it was given at Hold's stop)
    }

    private Plan plan;
    private volatile boolean stopRequested = false;

    void requestStop() { requestStop(null); }

    void requestStop(String why) { if (plan != null) { stopWhy = why; stopRequested = true; } }

    private volatile String stopWhy = null;

    boolean running() { return plan != null; }

    void abort(String reason) { end(reason); }

    /** 0.3.3 (A129): this combo has been offered a repeat and the player hasn't turned it down (they know about it). */
    boolean offered() { return !declined && plan == null && cycleLen > 0 && !heldBack; }

    private boolean heldBack = true;   // no offer yet, or too few cards in the library for one: the loop notice still has to come

    /** How many spells and abilities have resolved so far. */
    int resolved() { return resolvedTick; }

    /** Rounds done by the plan running now (tests). */
    int rounds() { Plan p = plan; return p == null ? 0 : p.rounds; }

    // ---------------------------------------------------------------- hooks
    void onEvent(GameEvent event, Game game, Player me) {
        if (event instanceof GameEventSpellResolved) resolvedTick++;
        if (event instanceof GameEventGameOutcome) { end("The game is over"); return; }
        if (event instanceof forge.game.event.GameEventSpellAbilityCast e && e.si() != null && !e.si().isTrigger()) {
            forge.game.player.PlayerView who = e.si().getActivatingPlayer();
            if (who != null && me != null && who.getId() != me.getId()) {
                reset();   // an opponent acted: the recorded rounds are no longer one uninterrupted combo
                var host = e.sa() == null ? null : e.sa().getHostCard();
                end(who.getName() + (e.sa() != null && e.sa().isSpell() ? " cast " : " activated ") + (host == null ? "something" : host.getName()));
            }
        }
    }

    /** While a plan runs: the reply for the player, or null (ask them; the plan has ended with a reason). */
    JsonObject autoReply(String kind, JsonObject q, Game game, Player me) {
        Plan p = plan;
        if (p == null) return null;
        // fb-0197: after your own Stop, three more rounds by hand are offered again; after the memory warning (it comes once) they aren't
        if (stopRequested) { String w = stopWhy; stopWhy = null; if (w != null) declined = true; end(w != null ? w : "You stopped it"); return null; }
        if (game == null || game.isGameOver()) { end("The game is over"); return null; }
        if (!step.equals(LoopRepeat.stepOf(game))) { end("A new step began"); return null; }
        Step want = p.cycle.get(p.pos);
        if (q.has("held")) p.armed = false;
        JsonObject skip = passReminder(p, want, kind, q, game);
        if (skip != null) return skip;
        if (!want.q.equals(questionSig(kind, q))) { end("A different question came: " + shortPrompt(q)); return null; }
        if (p.pos == 0) {
            if (p.rounds >= p.limit) { end(p.rounds >= p.cap ? "Safety cap reached (" + p.cap + " rounds" + (p.growth > 0 ? ", as each adds permanents" : "") + ")" : "Repeated " + p.rounds + " times"); return null; }
            int life = me == null ? Integer.MAX_VALUE : me.getLife();
            if (p.lifeCost > 0 && life <= p.lifeCost) { end("Another round could cost your last life (" + p.lifeCost + " a round, you have " + life + ")"); return null; }
        }
        // 0.3.3 (E-2: Kiki-Jiki + Zealous Conscripts + Elemental Bond drew the whole library): never your last cards
        int cards = LibraryGuard.size(me);
        if (p.pos == 0) p.library.round(cards); else p.library.seen(cards);
        if (p.pos == 0 ? !LibraryGuard.room(cards, p.library.cost()) : p.library.lastCard(cards)) { end(LibraryGuard.stopped(cards, p.library.cost())); return null; }
        int alone = alone(game, me);
        if (p.pos == 0 && LibraryGuard.beneath(game) > 0 && !newTrigger(p.alone, alone)) { end(LibraryGuard.BENEATH); return null; }   // none waited at the offer (and none may at the next one, see decorate)
        if (p.pos == 0) p.alone = alone;
        String lifePay = lifePayment(want.raw);   // 0.3.3 (review): the shown label ("Pay 2 life"), not the blanked one
        if (lifePay != null && me != null && me.getLife() <= Integer.parseInt(lifePay)) { end("Paying " + lifePay + " life now could cost your last life"); return null; }
        if (OrderLife.lethal(q)) { end("The wrong order could kill a player now, so this one is yours"); return null; }   // 0.3.3 (J-23)
        JsonObject r = replay(want, q);
        if (r == null) { end("The same answer isn't possible (or isn't clear) any more: " + String.join(", ", want.raw)); return null; }
        p.pos++;
        if (p.pos == p.cycle.size()) { p.pos = 0; p.rounds++; }
        p.passed.clear();
        arm(p);
        long now = System.currentTimeMillis();
        if (now - p.lastProgress >= PROGRESS_MS) { p.lastProgress = now; decider.send(progress(p, true, null)); }
        return r;
    }

    /** fb-0197: the pass for a priority that is no part of the round: a reminder, or Hold's stop before the one it was set for. Else null. */
    private JsonObject passReminder(Plan p, Step want, String kind, JsonObject q, Game game) {
        String here = "priority".equals(kind) ? moment(game, p.passed) : null;
        if (here == null || here.equals(want.moment) || !q.has("reminder") && !(q.has("held") && want.held)) return null;
        int pass = passId(q);
        if (pass < 0) return null;
        p.passed.add(top(game));
        arm(p);
        JsonObject r = new JsonObject();
        JsonArray a = new JsonArray();
        a.add(pass);
        r.add("choose", a);
        return r;
    }

    /** The next answer was given at Hold's stop (Shrieking Drake tapped for mana under its own trigger): without Hold nothing asks there. */
    private void arm(Plan p) {
        if (!p.cycle.get(p.pos).held || !decider.stops.enabled()) return;
        decider.stops.rearmHold();
        p.armed = true;
    }

    /** "spell" / "ability" / "trigger" and the card on top of the stack, or null when it is empty. */
    private static String top(Game game) {
        var top = game.getStack().isEmpty() ? null : game.getStack().peekAbility();
        return top == null ? null : (top.isTrigger() ? "trigger " : top.isSpell() ? "spell " : "ability ") + (top.getHostCard() == null ? "" : top.getHostCard().getName());
    }

    /** The same, and how many reminders over such a one were passed just before (two alike can follow each other). */
    private static String moment(Game game, List<String> passed) {
        String top = top(game);
        return top == null ? null : top + "|" + java.util.Collections.frequency(passed, top);
    }

    /**
     * fb-0100 (Karmic Guide, Sister Hospitaller and a Viscera Seer: every round is played under the trigger that brings the other one
     * back, so it was never offered a repeat: "other spells or abilities are waiting"): the id of the only thing on the stack when it is
     * a trigger of yours, else -1. A round may begin under it when it is another one than at the last round's start (newTrigger): that
     * one was used up, so nothing piles up behind the repeat.
     */
    private static int alone(Game game, Player me) {
        if (me == null || game.getStack().size() != 1 || game.getStack().isResolving()) return -1;
        var only = game.getStack().peek();
        return only.isTrigger() && me.equals(only.getActivatingPlayer()) ? only.getId() : -1;
    }

    private static boolean newTrigger(int before, int now) { return before >= 0 && now >= 0 && before != now; }

    private static int passId(JsonObject q) {
        if (q.has("options")) for (JsonElement e : q.getAsJsonArray("options")) if ("pass".equals(str(e.getAsJsonObject(), "button"))) return e.getAsJsonObject().get("id").getAsInt();
        return -1;
    }

    /** Before a question goes to the player: "cycleOffer" when the next round of a repeating combo starts here. */
    JsonObject decorate(String kind, JsonObject q, Game game) {
        if (game == null || q == null) return q;
        String now = LoopRepeat.stepOf(game);
        if (!now.equals(step)) { step = now; reset(); }
        if (declined || cycleLen == 0 || plan != null || steps.size() < ROUNDS * cycleLen) return q;
        List<Step> cycle = steps.subList(steps.size() - cycleLen, steps.size());
        Step first = cycle.get(0);
        if (!first.q.equals(questionSig(kind, q))) return q;
        JsonObject r = replay(first, q);
        if (r == null || !r.has("choose")) return q;
        int cards = LibraryGuard.size(decider.player());
        if (!LibraryGuard.room(cards, libraryCost(cards))) { heldBack = true; return q; }   // 0.3.3 (E-2): too few cards for a repeat
        if (LibraryGuard.beneath(game) > 0 && !newTrigger(first.alone, alone(game, decider.player()))) return q;   // (maybe at another question of the round)
        heldBack = false;
        JsonObject offer = new JsonObject();
        offer.addProperty("source", sourceOf(cycle));
        offer.addProperty("steps", cycleLen);
        offer.addProperty("rounds", roundsSoFar());
        offer.addProperty("cap", capFor(growth()));   // 0.3.3 (A135)
        offer.add("answer", r.get("choose"));
        offer.addProperty("summary", summary(cycle));
        int cost = lifeCost();
        if (cost > 0) offer.addProperty("lifeCost", cost);
        q = q.deepCopy();
        q.add("cycleOffer", offer);
        return q;
    }

    /** After the player's valid reply: record it, start or decline a repeat. */
    void answered(String kind, JsonObject q, JsonObject reply, Game game, Player me) {
        if (game == null || q == null || reply == null) return;
        JsonObject c = reply.has("cycle") && reply.get("cycle").isJsonObject() ? reply.getAsJsonObject("cycle") : null;
        if (c != null && c.has("decline")) declined = true;
        Step s = stepOf(kind, q, reply, me, permanents(game), "priority".equals(kind) ? moment(game, passed) : null, alone(game, me));
        if (s != null && q.has("reminder") && s.moment != null && s.ids.size() == 1 && reply.getAsJsonArray("choose").get(0).getAsInt() == passId(q)) {
            passed.add(top(game));   // fb-0197: a reminder passed is no part of the round
            return;
        }
        passed.clear();
        int libraryCost = libraryCost(LibraryGuard.size(me));   // before this answer joins the record
        if (s == null) { reset(); return; }
        if (record(s, c != null && c.has("n"))) return;
        // the offered cycle starts with the answer just given: the plan goes on from its second answer
        List<Step> rec = steps.subList(steps.size() - 1 - cycleLen, steps.size() - 1);
        Plan p = new Plan();
        p.cycle = new ArrayList<>(rec);
        p.pos = 1 % p.cycle.size();
        p.rounds = p.pos == 0 ? 1 : 0;
        p.growth = growth();
        p.cap = capFor(p.growth);   // 0.3.3 (A135)
        p.limit = Math.max(1, Math.min(p.cap, intOf(c.get("n"), 10)));
        p.source = sourceOf(p.cycle);
        p.alone = s.alone;
        p.lifeCost = lifeCost();
        p.library.atLeast(libraryCost);
        p.library.round(LibraryGuard.size(me));   // this answer began a round
        p.lastProgress = System.currentTimeMillis();
        stopRequested = false;
        plan = p;
        arm(p);
        decider.send(progress(p, true, null));
    }

    /**
     * Add one answer to the record and look for a cycle. accept: the reply accepted the offer. Returns true when no plan
     * starts here (a plain answer). 0.3.3 (review): the rounds rebuilt after "Repeated N times" (and their carried life
     * cost) only stand for that offer: an answer by hand instead drops them, so a different combo (or the same one played
     * on by hand) is judged on its own real rounds.
     */
    private boolean record(Step s, boolean accept) {
        if (rebuilt > 0 && !accept) {
            steps.subList(0, Math.min(rebuilt, steps.size())).clear();
            rebuilt = 0;
            carriedLifeCost = -1;
            carriedGrowth = -1;
            carriedLibraryCost = -1;
            cycleLen = 0;
        }
        if (steps.size() >= MAX_STEPS) { steps.remove(0); if (rebuilt > 0) rebuilt--; }
        steps.add(s);
        int lenBefore = cycleLen;
        cycleLen = detect();
        if (accept && lenBefore > 0 && cycleLen == 0 && plan == null) {
            // the reply was the first answer of the next round: the cycle is the one offered, now shifted by one answer
            cycleLen = lenBefore;
        }
        return !accept || plan != null || cycleLen == 0;
    }

    private int rebuilt = 0;   // how many steps at the front of `steps` are rebuilt rounds (see end())

    /** Tests: a fresh record of these answers (q, a, act, life), each one a resolved step; returns lifeCost() after them. */
    static int lifeCostAfter(int carried, int rebuiltSteps, int cycle, String[][] answers, int[] lives) {
        CycleRepeat r = new CycleRepeat(null);
        for (int i = 0; i < rebuiltSteps; i++) r.steps.add(new Step("q" + (i % cycle), "a" + (i % cycle), i % cycle == 0, i, 20));
        r.rebuilt = rebuiltSteps;
        r.cycleLen = rebuiltSteps > 0 ? cycle : 0;
        r.carriedLifeCost = carried;
        for (int i = 0; i < answers.length; i++) {
            r.resolvedTick = 1000 + i;
            r.record(new Step(answers[i][0], answers[i][1], "act".equals(answers[i][2]), r.resolvedTick, lives[i]), false);
        }
        return r.lifeCost();
    }

    // ---------------------------------------------------------------- detection
    private int detect() {
        int n = steps.size();
        for (int len = 1; len <= MAX_LEN && ROUNDS * len <= n; len++) {
            boolean same = true;
            for (int i = n - (ROUNDS - 1) * len; i < n && same; i++) {
                Step a = steps.get(i), b = steps.get(i - len);
                if (!a.q.equals(b.q) || !a.a.equals(b.a)) same = false;
            }
            if (!same) continue;
            boolean act = false;
            for (int i = n - len; i < n; i++) if (steps.get(i).act || recast(i, len)) act = true;
            // 0.3.3 (A138: Spike Feeder's combo with three or more creatures was never offered): no activation in these answers
            // (LoopRepeat's), but a round can end in the same order given three times or more, so a longer round may still fit
            if (!act) continue;
            boolean resolved = true;   // something in each round (not just mana tapped again and again)
            for (int r = 0; r < ROUNDS - 1; r++)
                if (steps.get(n - 1 - r * len).tick <= steps.get(n - 1 - (r + 1) * len).tick) resolved = false;
            // 0.3.3 (A138: a round ending in three equal mana taps was offered one answer late, in the middle of a round): a longer round may fit
            if (resolved) return len;
        }
        return 0;
    }

    /** fb-0131, fb-0138 (Sprout Swarm with buyback, all convoked, was never offered): this answer casts the card it cast in the rounds before, so it came back. */
    private boolean recast(int i, int len) {
        Step s = steps.get(i);
        if (!castsCard(s)) return false;
        for (int r = 1; r < ROUNDS; r++) if (!s.ids.equals(steps.get(i - r * len).ids)) return false;
        return true;
    }

    private static boolean castsCard(Step s) {
        return s.q.startsWith("priority|") && s.ids.size() == 1 && s.ids.get(0) >= 0 && s.raw.get(0).startsWith("Cast ");
    }

    private int roundsSoFar() {
        int n = steps.size(), r = 1;
        while ((r + 1) * cycleLen <= n) {
            boolean same = true;
            for (int i = n - (r + 1) * cycleLen; i < n - r * cycleLen && same; i++) {
                Step a = steps.get(i), b = steps.get(i + cycleLen);
                if (!a.q.equals(b.q) || !a.a.equals(b.a)) same = false;
            }
            if (!same) break;
            r++;
        }
        return r;
    }

    /**
     * The most life a round of the recorded cycle took at its lowest point, from the round's start (0 when none was lost).
     * 0.3.3 (review): the lowest point, not the net change (lose 3 then gain 2 is a 3-life round at 3 life); rounds rebuilt
     * after "Repeated N times" carry the plan's own figure (their copied life values are from rounds long ago).
     */
    private int lifeCost() {
        if (carriedLifeCost >= 0) return carriedLifeCost;
        int[] lives = new int[steps.size()];
        for (int i = 0; i < lives.length; i++) lives[i] = steps.get(i).life;
        return lifeCostOf(lives, cycleLen);
    }

    /** Life at each answer, the round's length: the deepest dip of the last rounds from their start (tests use it too). */
    static int lifeCostOf(int[] lives, int len) {
        int n = lives.length, worst = 0;
        if (len <= 0) return 0;
        for (int start = n - ROUNDS * len; start + len <= n; start += len) {
            if (start < 0) continue;
            int from = lives[start], low = from;
            for (int i = start; i <= start + len && i < n; i++) low = Math.min(low, lives[i]);
            worst = Math.max(worst, from - low);
        }
        return worst;
    }

    private int carriedLifeCost = -1;   // >= 0: the rebuilt rounds' life cost (see lifeCost)
    private int carriedGrowth = -1;     // the same for growth()

    /** 0.3.3 (A135): how many permanents each of the last two rounds added at least (0 = the board doesn't grow every round). */
    private int growth() {
        if (carriedGrowth >= 0) return carriedGrowth;
        int[] board = new int[steps.size()];
        for (int i = 0; i < board.length; i++) board[i] = steps.get(i).board;
        return growthOf(board, cycleLen);
    }

    private int carriedLibraryCost = -1;

    /** 0.3.3 (E-2): the most cards your library lost in one of the recorded rounds, the last one up to now (`cards` left). */
    private int libraryCost(int cards) {
        if (carriedLibraryCost >= 0) return carriedLibraryCost;
        int[] at = new int[steps.size() + 1];
        for (int i = 0; i < steps.size(); i++) at[i] = steps.get(i).cards;
        at[steps.size()] = cards;
        return libraryCostOf(at, cycleLen);
    }

    /** The library at each answer and, last, now; the round's length: the deepest loss of the last rounds, from their start. */
    static int libraryCostOf(int[] at, int len) {
        int n = at.length - 1, worst = 0;
        if (len <= 0) return 0;
        for (int start = Math.max(0, n - ROUNDS * len); start + len <= n; start += len)
            for (int i = start; i <= start + len; i++) worst = Math.max(worst, at[start] - at[i]);
        return worst;
    }

    static int growthOf(int[] board, int len) {
        int n = board.length;
        if (len <= 0 || n < ROUNDS * len) return 0;
        int a = board[n - 2 * len] - board[n - 3 * len], b = board[n - len] - board[n - 2 * len];
        return a > 0 && b > 0 ? Math.max(a, b) : 0;
    }

    private void reset() { heldBack = true; steps.clear(); passed.clear(); cycleLen = 0; declined = false; carriedLifeCost = -1; carriedGrowth = -1; carriedLibraryCost = -1; rebuilt = 0; }

    private void end(String reason) {
        Plan p = plan;
        if (p == null) return;
        plan = null;
        if (p.armed) decider.stops.dropHold();
        stopRequested = false;
        steps.clear();
        passed.clear();
        cycleLen = 0;
        rebuilt = 0;
        // N rounds done at a round's start: the same combo is offered again at once ("Repeat 10 more"); after any other stop
        // the player answers by hand and three new rounds are needed
        // 0.3.3 (A132: after 500 rounds the combo wasn't offered again until three more were played by hand): at the cap too
        carriedLifeCost = -1;
        carriedGrowth = -1;
        carriedLibraryCost = -1;
        if (p.pos == 0 && p.rounds >= p.limit) {
            for (int r = 0; r < ROUNDS; r++) steps.addAll(p.cycle);
            cycleLen = p.cycle.size();
            rebuilt = steps.size();
            carriedLifeCost = p.lifeCost;   // 0.3.3 (review): the next "Repeat" keeps the real figure
            carriedGrowth = p.growth;
            carriedLibraryCost = p.library.cost();
        }
        decider.send(progress(p, false, reason));
    }

    private static JsonObject progress(Plan p, boolean running, String reason) {
        JsonObject m = new JsonObject();
        m.addProperty("type", "loop");
        m.addProperty("running", running);
        m.addProperty("source", p.source);
        m.addProperty("mode", "count");
        m.addProperty("done", p.rounds);
        m.addProperty("limit", p.limit);
        m.addProperty("combo", true);
        if (reason != null) m.addProperty("reason", reason);
        return m;
    }

    // ---------------------------------------------------------------- steps
    private Step stepOf(String kind, JsonObject q, JsonObject reply, Player me, int board, String moment, int alone) {
        String qs = questionSig(kind, q);
        if (qs == null) return null;
        JsonObject r = reply.deepCopy();
        r.remove("seq");
        r.remove("cycle");
        r.remove("loop");
        r.remove("smartStops");
        List<Integer> ids = new ArrayList<>();
        List<String> labels = new ArrayList<>(), raw = new ArrayList<>();
        List<Boolean> tokens = new ArrayList<>();
        List<JsonElement> split = null, about = new ArrayList<>();
        boolean act = false;
        if (r.has("choose") && r.get("choose").isJsonArray()) {
            JsonArray opts = q.has("options") ? q.getAsJsonArray("options") : new JsonArray();
            for (JsonElement x : r.getAsJsonArray("choose")) {
                if (!x.isJsonPrimitive()) return null;
                int id = x.getAsInt();
                JsonObject o = option(opts, id);
                if (o == null) return null;
                labels.add(optSig(o, opts));
                about.add(o.get("about"));
                raw.add(str(o, "label"));
                ids.add(cardId(o));
                tokens.add(isToken(o));
                // an activated ability (not only casting the same spell again: three Lightning Bolts are no combo)
                String l = str(o, "label");
                if ("priority".equals(kind) && !o.has("button") && (l.startsWith("Activate") || l.startsWith("Tap for mana"))) act = true;
            }
        } else if (r.has("undo") || r.has("concede")) return null;
        else if (r.has("amounts") && r.get("amounts").isJsonObject()) {
            // 0.3.3 (G-16: "divide damage" was repeated by option number, so with another board the damage went to other cards):
            // who got how much, by card like any other choice
            split = new ArrayList<>();
            JsonArray opts = q.has("options") ? q.getAsJsonArray("options") : new JsonArray();
            for (java.util.Map.Entry<String, JsonElement> e : r.getAsJsonObject("amounts").entrySet()) {
                if (e.getValue().getAsInt() == 0) continue;
                JsonObject o = option(opts, Integer.parseInt(e.getKey()));
                if (o == null) return null;
                labels.add(optSig(o, opts));
                about.add(o.get("about"));
                raw.add(str(o, "label"));
                ids.add(cardId(o));
                tokens.add(isToken(o));
                split.add(e.getValue());
            }
        }
        // 0.3.3 (review): a typed number (5, then 6, then 7) is compared exactly, never blanked to "#"
        String a = answerSig(labels, r) + (split == null ? "" : " " + split);
        return new Step(qs, a, r, ids, labels, raw, tokens, split, about, act, resolvedTick, me == null ? 0 : me.getLife(), board, LibraryGuard.size(me), moment, q.has("held"), alone);
    }

    private static JsonObject option(JsonArray opts, int id) {
        for (JsonElement e : opts) if (e.getAsJsonObject().has("id") && e.getAsJsonObject().get("id").getAsInt() == id) return e.getAsJsonObject();
        return null;
    }

    private static int cardId(JsonObject o) {
        return o.has("card") && o.get("card").isJsonObject() && o.getAsJsonObject("card").has("id") ? o.getAsJsonObject("card").get("id").getAsInt() : -1;
    }

    private static boolean isToken(JsonObject o) {
        return o.has("card") && o.get("card").isJsonObject() && o.getAsJsonObject("card").has("token") && o.getAsJsonObject("card").get("token").getAsBoolean();
    }

    /** Tests: this answer to one question, repeated on another question of the same kind (null: it would stop and ask). */
    static JsonObject repeated(String kind, JsonObject q, JsonObject reply, JsonObject next) {
        Step s = new CycleRepeat(null).stepOf(kind, q, reply, null, 0, null, -1);
        return s == null ? null : replay(s, next);
    }

    /** The recorded reply for this question, its option ids mapped to the same cards (null: not possible or not clear). */
    private static JsonObject replay(Step s, JsonObject q) {
        JsonObject r = s.reply.deepCopy();
        if (!r.has("choose") && s.split == null) return r;
        JsonArray opts = q.has("options") ? q.getAsJsonArray("options") : new JsonArray();
        JsonArray pick = new JsonArray();
        JsonObject amounts = new JsonObject();
        List<Integer> used = new ArrayList<>();
        for (int i = 0; i < s.labels.size(); i++) {
            String want = s.labels.get(i);
            int wantCard = s.ids.get(i);
            Integer chosen = null;
            int best = 0;
            // of look-alikes from one card: the one that brings back the same cards, else the one in the same place
            JsonElement cards = s.about.get(i);
            int place = s.split == null ? s.reply.getAsJsonArray("choose").get(i).getAsInt() : -1;
            List<JsonObject> same = new ArrayList<>();
            for (JsonElement e : opts) {
                JsonObject o = e.getAsJsonObject();
                int id = o.get("id").getAsInt();
                // 0.3.3 (G-16): a token's part is never taken by the original card of that name (or the other way round)
                if (used.contains(id) || !want.equals(optSig(o, opts)) || s.tokens.get(i) != isToken(o)) continue;
                same.add(o);
                int card = cardId(o);
                int fit = (card >= 0 && card == wantCard ? 4 : 0) + (cards != null && cards.equals(o.get("about")) ? 2 : 0) + (id == place ? 1 : 0);
                if (fit >= 4 && fit > best) { chosen = id; best = fit; }
            }
            // tokens of one name are interchangeable; other same-name cards are not
            if (chosen == null && (same.size() == 1 || same.size() > 1 && s.tokens.get(i))) chosen = same.get(0).get("id").getAsInt();
            if (chosen == null) return null;
            used.add(chosen);
            pick.add(chosen);
            if (s.split != null) amounts.add(String.valueOf(chosen), s.split.get(i));
        }
        if (s.split != null) r.add("amounts", amounts);
        else r.add("choose", pick);
        return r;
    }

    /** kind + prompt with numbers, card ids and the "Triggered by" line blanked; null for questions never recorded. */
    static String questionSig(String kind, JsonObject q) {
        if (kind == null || q == null || "mulligan".equals(kind) || "confirm".equals(kind) && str(q, "prompt").contains("coin toss")) return null;
        String prompt = "priority".equals(kind) ? "" : str(q, "prompt");
        return kind + "|" + norm(steady(prompt));
    }

    /**
     * 0.3.3 (A106 + A129: a repeated convoke spell stopped with "A different question came"): the question without what the table
     * adds about the board right now, which comes and goes from round to round: the helpers a payment needs, how many cards fit
     * (and "1 card" / "2 cards"). "Even all of them isn't enough" stays: that round can't be paid, so the repeat stops.
     */
    static String steady(String prompt) {
        return prompt.replaceAll("(?m)^Triggered by: .*$", "")
                .replace("Reorder replacement effects", "Select order for replacement effects")   // Forge's words once you have ordered them before
                .replaceAll("[ ;]*(?:\\bnone is fine|\\bYou need at least \\d+(?: more)? with the mana you have)\\.", "")
                .replaceAll(" (?:No|\\d+) cards?(?: there| in [^.?!]{1,40})? fits?\\.", "")
                .replaceAll("\\b1 card\\b", "1 cards");
    }

    /** "Zealous Conscripts (You, #145)" -> "Zealous Conscripts (You, #)"; numbers -> # ; spaces folded. */
    /** The answer as compared: the chosen options' signatures, or the reply itself exactly (a typed number). */
    static String answerSig(List<String> labels, JsonObject reply) {
        return labels.isEmpty() ? String.valueOf(reply) : String.join(" + ", labels);
    }

    /**
     * 0.3.3 (review): how an option is compared: a player by their exact name ("Opponent 1" and "Opponent 2", AppServer's
     * default names, are different answers; norm() would make both "Opponent #"), anything else by its normalised label.
     */
    static String optSig(JsonObject o) {
        if (o.has("player") && !o.has("button") && o.get("player").isJsonPrimitive()) return "player:" + o.get("player").getAsString();
        // a creature already tapped for convoke stays in the list, and a second click on it takes it back: never the same answer
        return norm(str(o, "label")) + (o.has("selected") ? " (selected)" : "");
    }

    /**
     * 0.3.3 (H-11): the same, and for an option that another one of its question looks like, what it brings back
     * (Luminous Broodmoth's "Grizzly Bears" trigger and its "Gray Ogre" one). Names, never ids: those can change every round.
     */
    static String optSig(JsonObject o, JsonArray opts) {
        String sig = optSig(o);
        String back = OrderAbout.key(o.get("about"));
        if (back.isEmpty()) return sig;
        int same = 0;
        for (JsonElement e : opts) if (sig.equals(optSig(e.getAsJsonObject()))) same++;
        return same < 2 ? sig : sig + " about " + back;
    }

    static String norm(String s) {
        return String.valueOf(s).replaceAll("#\\d+", "#").replaceAll("\\d+", "#").replaceAll("\\s+", " ").trim();
    }

    static String lifePayment(List<String> labels) {
        for (String l : labels) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?i)pay (\\d+) life").matcher(l);
            if (m.find()) return m.group(1);
        }
        return null;
    }

    /** The card the combo is named after: the first activated ability's card (Kiki-Jiki, Isochron Scepter), else the spell's when nothing is activated, else a mana source's. */
    private String sourceOf(List<Step> cycle) {
        String mana = null;
        boolean active = cycle.stream().anyMatch(s -> s.act);
        for (Step s : cycle) if (!s.raw.isEmpty() && (s.act || !active && castsCard(s))) {
            String l = s.raw.get(0);
            boolean tap = l.startsWith("Tap for mana: ");
            l = l.replaceFirst("^(Activate|Cast|Play|Tap for mana:) ", "");
            int cut = l.indexOf(" (");
            l = cut > 0 ? l.substring(0, cut) : l;
            if (!tap) return l;
            if (mana == null) mana = l;
        }
        return mana != null ? mana : "Combo";
    }

    private static String summary(List<Step> cycle) {
        List<String> parts = new ArrayList<>();
        for (Step s : cycle) {
            if (s.raw.isEmpty()) continue;
            String l = s.raw.get(0).replaceFirst("^Tap for mana: ", "Tap ");
            int cut = l.indexOf(':');
            if (cut > 0) l = l.substring(0, cut);
            l = l.replaceAll(" \\([^)]*, #\\d+\\)", "").trim();
            if (l.equalsIgnoreCase("Pass") || l.isEmpty()) continue;
            parts.add(l.length() > 40 ? l.substring(0, 37) + "..." : l);
            if (parts.size() == 4) { parts.add("..."); break; }
        }
        return String.join(" → ", parts);
    }

    private static String shortPrompt(JsonObject q) {
        String p = str(q, "prompt");
        String line = "";
        for (String l : p.split("\n")) if (!l.isBlank()) line = l.trim();
        return line.length() > 80 ? line.substring(0, 77) + "..." : line;
    }

    private static int intOf(JsonElement e, int dflt) {
        try { return e == null ? dflt : e.getAsInt(); } catch (RuntimeException x) { return dflt; }
    }

    private static String str(JsonObject o, String k) {
        return o != null && o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : "";
    }
}
