// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import forge.game.Game;
import forge.game.event.GameEvent;
import forge.game.event.GameEventGameOutcome;
import forge.game.event.GameEventSpellResolved;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;

/**
 * R26 loops (owner: Vito, Thorn of the Dusk Rose + Exquisite Blood, "Chosen: Ashling, Ashling, Ashling ..." clicked dozens
 * of times while the AI runs the same loop at once). One per Decider (one seat); every method runs on the game thread
 * inside Decider.askRaw / onGameEvent, except requestStop (any thread).
 *
 * 1. Detect. A "loop question" is a target / confirm / choose question with one pick, from a named source, that is not
 *    marked important (an offer to cast, a commander move), not a reveal, not a retarget. Its signature is kind + source
 *    name + prompt with every number blanked. The streak of one priority window counts each signature, but a repeat only
 *    counts when something on the stack RESOLVED since the last one (the chain grew back): five simultaneous triggers of
 *    the same card are not a loop. Anything else the player answers (casting, attacking, a payment, another question)
 *    ends the streak; passing priority with one of your own triggers on top does not (smart stops off). A new turn or
 *    step ends it too.
 * 2. Offer. From the OFFER_AT-th counted repeat with the same answer each time (any opponent for a player target), the
 *    question carries "loopOffer" ({source, kind, count, cap, answer, answerLabel, players}) until the player declines. The reply may carry "loop":
 *    {"mode":"untilOut","order":[names]} (target the first player of the order still targetable, then the next),
 *    {"mode":"count","n":10}, {"mode":"same"} (the same answer until something changes) or {"mode":"decline"}.
 * 3. Run. While a plan runs the loop's questions are answered here, with no round trip: no message, no wait. Priority
 *    with one of your own triggers on top is passed. It stops (a {"type":"loop","running":false,"reason":...} message,
 *    then the question is asked as usual) on: Stop (requestStop, from {"type":"settings","smartStops":{"loopStop":true}}),
 *    any other question, an opponent casting a spell or activating an ability, nobody of the order left to target, the
 *    count reached, the safety cap (CAP answers), your library running low (LibraryGuard), the game ending. While it runs, {"type":"loop","running":true,...}
 *    reports progress at most every PROGRESS_MS (and when the target changes), and board updates are batched
 *    (Decider.coalesceMs).
 */
final class LoopRepeat {
    static final int OFFER_AT = Integer.getInteger("mtgar.loopOfferAt", 4);
    static final int CAP = Integer.getInteger("mtgar.loopCap", 500);
    static final long PROGRESS_MS = 250;
    private static final Set<String> KINDS = Set.of("target", "confirm", "choose");

    private final Decider decider;

    LoopRepeat(Decider decider) { this.decider = decider; }

    // ---------------------------------------------------------------- detection
    private static final class Entry {
        String kind, source;
        int count;
        int lastTick = -1;
        LibraryGuard library = new LibraryGuard();   // 0.3.3 (E-2)
        int board = -1, growth = 0;   // 0.3.3 (A135): permanents at the last counted repeat, and how many the last one added
        JsonObject answer;      // {"player":name} | {"card":id,"name":name} | {"label":text}
        boolean mixed;          // answered differently (a player target: never mixed)
    }

    private String step = "";
    private final Map<String, Entry> streak = new LinkedHashMap<>();
    private boolean declined = false;
    private int resolvedTick = 0;   // stack resolutions so far this game

    // ---------------------------------------------------------------- the running plan
    private static final class Plan {
        String mode, primary, source, lastTarget;
        List<String> order = new ArrayList<>();
        int limit, done, cap = CAP;
        LibraryGuard library = new LibraryGuard();   // 0.3.3 (E-2)
        long lastProgress;
        final Map<String, JsonObject> answers = new LinkedHashMap<>();
    }

    private Plan plan;
    private volatile boolean stopRequested = false;

    /** Stop the running plan at its next question (the Stop button; any thread). */
    void requestStop() { requestStop(null); }

    /** 0.3.3 (endgame audit #5): stop with a reason other than "You stopped it" (the memory warning). */
    void requestStop(String why) { if (plan != null) { stopWhy = why; stopRequested = true; } }

    private volatile String stopWhy = null;

    boolean running() { return plan != null; }

    /** End the running plan now, with this reason (game thread). */
    void abort(String reason) { end(reason); }

    /** Number of auto answers of the loop's main question in the plan running now (tests). */
    int done() { Plan p = plan; return p == null ? 0 : p.done; }

    // ---------------------------------------------------------------- hooks
    void onEvent(GameEvent event, Game game, Player me) {
        if (event instanceof GameEventSpellResolved) resolvedTick++;
        if (plan == null) return;
        if (event instanceof GameEventGameOutcome) { end("The game is over"); return; }
        if (event instanceof forge.game.event.GameEventSpellAbilityCast e && e.si() != null && !e.si().isTrigger() && e.sa() != null) {
            forge.game.player.PlayerView who = e.si().getActivatingPlayer();
            if (who != null && me != null && who.getId() != me.getId()) {
                var host = e.sa() == null ? null : e.sa().getHostCard();
                end(who.getName() + (e.sa() != null && e.sa().isSpell() ? " cast " : " activated ") + (host == null ? "something" : host.getName()));
            }
        }
    }

    /**
     * Before a question is sent: the reply to give for the player while a plan runs, or null (ask the player; the plan,
     * if any, has ended with a reason).
     */
    JsonObject autoReply(String kind, JsonObject q, Game game, Player me) {
        Plan p = plan;
        if (p == null) return null;
        if (stopRequested) { declined = true; String w = stopWhy; stopWhy = null; end(w != null ? w : "You stopped it"); return null; }
        if (game == null || game.isGameOver()) { end("The game is over"); return null; }
        if (!step.equals(stepOf(game))) { end("A new step began"); return null; }
        if ("priority".equals(kind)) {
            SpellAbility top = game.getStack().isEmpty() ? null : game.getStack().peekAbility();
            if (top != null && top.isTrigger() && top.getActivatingPlayer() != null && me != null
                    && top.getActivatingPlayer().getId() == me.getId()) {
                int pass = optionWhere(q, o -> "pass".equals(str(o, "button")));
                if (pass >= 0) return choose(pass);
            }
            end(top == null ? "The chain ended" : "Something else is on the stack");
            return null;
        }
        if (sameOrder(kind, q)) return keepOrder(q);   // 0.3.3 (combos audit #3)
        if (lookAlikes(kind, q)) {   // 0.3.3 (H-11): the same text, other cards: as the player ordered them in this step, else ask
            JsonObject r = orderQ == null ? null : CycleRepeat.repeated("order", orderQ, orderReply, q);
            if (r == null) end("A new order needs your answer");
            return r;
        }
        String sig = signature(kind, q);
        JsonObject want = sig == null ? null : p.answers.get(sig);
        if (want == null) { end("A new question needs your answer"); return null; }
        boolean main = sig.equals(p.primary);
        if (main && p.done >= p.limit) {
            boolean cap = !"count".equals(p.mode) || p.limit >= p.cap;
            if (!cap) declined = false;   // offer again ("Repeat 10 more")
            end(cap ? "Safety cap reached (" + p.cap + " times" + (p.cap < CAP ? ", as each adds permanents" : "") + ")" : "Repeated " + p.done + " times");
            return null;
        }
        // 0.3.3 (E-2): never your last cards (see LibraryGuard)
        int cards = LibraryGuard.size(me);
        int waiting = LibraryGuard.waiting(game, me);
        if (main) p.library.round(cards, waiting); else p.library.seen(cards);
        if (main ? !LibraryGuard.room(cards, p.library.cost()) : p.library.lastCard(cards)) { end(LibraryGuard.stopped(cards, p.library.cost())); return null; }
        if (main && LibraryGuard.beneath(game) > 0) { end(LibraryGuard.BENEATH); return null; }
        if (main && !mayDecline() && p.library.owed(cards, waiting)) {   // 0.3.3 (J-20)
            end("Stopped before your library runs out (" + cards + " cards left, what waits on the stack can still take " + waiting * p.library.cost() + ")"
                    + (want.has("player") && optionWhere(q, o -> !o.has("button") && (o.has("card") || o.has("player") && me != null && me.getOpponents().stream().noneMatch(x -> x.getName().equals(str(o, "player"))))) >= 0 ? ". Aim the next ones at something other than an opponent." : ""));
            return null;
        }
        int id;
        String target = null;
        if (want.has("player") && !p.order.isEmpty()) {
            id = -1;
            for (String name : p.order) {
                id = optionWhere(q, o -> name.equals(str(o, "player")) && !o.has("button"));
                if (id >= 0) { target = name; break; }
            }
            if (id < 0) { end("Nobody in your order can be targeted any more"); return null; }
        } else {
            id = matching(q, want);
            if (id < 0) { end("The same answer is not possible any more"); return null; }
            if (want.has("player")) target = str(want, "player");
        }
        if (main) p.done++;
        long now = System.currentTimeMillis();
        String was = p.lastTarget;
        if (target != null) p.lastTarget = target;
        if (main && (now - p.lastProgress >= PROGRESS_MS || (target != null && was != null && !target.equals(was)))) {
            p.lastProgress = now;
            JsonObject m = progress(p, true, null);
            if (target != null && was != null && !target.equals(was)) m.addProperty("switched", was + " can't be targeted any more: now " + target);
            decider.send(m);
        }
        return choose(id);
    }

    /** Before a question is sent to the player (no plan answered it): count it, and add "loopOffer" / "chain". */
    JsonObject decorate(String kind, JsonObject q, Game game) {
        if (game == null) return q;
        String now = stepOf(game);
        if (!now.equals(step)) { step = now; reset(); orderQ = orderReply = null; }
        if ("target".equals(kind)) { q = q.deepCopy(); q.addProperty("chain", resolvedTick); }
        int cards = LibraryGuard.size(decider.player());
        for (Entry x : streak.values()) x.library.seen(cards);   // 0.3.3 (E-2)
        String sig = signature(kind, q);
        if (sig == null) return q;
        Entry e = streak.get(sig);
        if (e == null) {
            if (streak.size() >= 50) return q;
            e = new Entry();
            e.kind = kind;
            e.source = sourceName(q);
            streak.put(sig, e);
        }
        if (e.lastTick != resolvedTick) {
            e.count++;
            e.lastTick = resolvedTick;
            int now2 = CycleRepeat.permanents(game);
            e.growth = e.board < 0 ? 0 : Math.max(0, now2 - e.board);
            e.board = now2;
            e.library.round(cards, LibraryGuard.waiting(game, decider.player()));
        }
        if (!LibraryGuard.room(cards, e.library.cost())) return q;   // 0.3.3 (E-2): too few cards for a repeat
        if (!mayDecline() && e.library.owed(cards, LibraryGuard.waiting(game, decider.player()))) return q;   // 0.3.3 (J-20): what waits on the stack needs them
        if (declined || e.count < OFFER_AT || e.mixed || e.answer == null) return q;
        if (LibraryGuard.beneath(game) > 0) return q;
        int answerId = e.answer.has("player") ? -1 : matching(q, e.answer);
        if (!e.answer.has("player") && answerId < 0) return q;
        JsonObject offer = new JsonObject();
        offer.addProperty("source", e.source);
        offer.addProperty("kind", kind);
        offer.addProperty("count", e.count);
        offer.addProperty("cap", CycleRepeat.capFor(e.growth) < CAP ? CycleRepeat.capFor(e.growth) : CAP);   // 0.3.3 (A135)
        if (e.answer.has("player")) {
            JsonArray players = new JsonArray();
            String first = str(e.answer, "player");
            if (optionWhere(q, o -> first.equals(str(o, "player"))) >= 0) players.add(first);
            for (JsonElement x : q.getAsJsonArray("options")) {
                JsonObject o = x.getAsJsonObject();
                if (o.has("player") && !o.has("button") && !first.equals(str(o, "player"))) players.add(str(o, "player"));
            }
            if (players.isEmpty()) return q;
            offer.add("players", players);
            offer.addProperty("answer", optionWhere(q, o -> players.get(0).getAsString().equals(str(o, "player"))));
            offer.addProperty("answerLabel", players.get(0).getAsString());
        } else {
            offer.addProperty("answer", answerId);
            offer.addProperty("answerLabel", str(q.getAsJsonArray("options").get(answerId).getAsJsonObject(), "label"));
        }
        q = q == null ? null : q.deepCopy();
        q.add("loopOffer", offer);
        return q;
    }

    /** After the player's valid reply to q: remember the answer, start / decline a plan. */
    void answered(String kind, JsonObject q, JsonObject reply, Game game, Player me) {
        if (game != null && lookAlikes(kind, q) && !sameOrder(kind, q)) { orderQ = q; orderReply = reply; }   // 0.3.3 (H-11)
        if (game == null || lookAlikes(kind, q)) return;   // 0.3.3 (combos audit #3): ordering look-alike triggers is no new question
        JsonObject loop = reply.has("loop") && reply.get("loop").isJsonObject() ? reply.getAsJsonObject("loop") : null;
        String sig = signature(kind, q);
        JsonObject ans = sig == null ? null : answerOf(q, reply);
        if (sig == null || ans == null) {
            if (!neutral(kind, q, reply, game, me)) reset();
            return;
        }
        Entry e = streak.get(sig);
        if (e != null) {
            if (e.answer == null) e.answer = ans;
            else if (!sameAnswer(e.answer, ans)) { if (e.answer.has("player") && ans.has("player")) e.answer = ans; else e.mixed = true; }
        }
        if (loop == null) return;
        String mode = str(loop, "mode");
        if ("decline".equals(mode)) { declined = true; return; }
        if (!Set.of("untilOut", "count", "same").contains(mode) || e == null) return;
        Plan p = new Plan();
        p.mode = mode;
        p.primary = sig;
        p.source = e.source;
        p.cap = Math.min(CAP, e.growth > 0 ? CycleRepeat.capFor(e.growth) : CAP);   // 0.3.3 (A135)
        p.limit = "count".equals(mode) ? Math.max(1, Math.min(p.cap, intOf(loop.get("n"), 10))) : p.cap;
        p.done = 1;   // this answer is the first
        p.library = e.library.copy();
        for (Map.Entry<String, Entry> x : streak.entrySet()) {
            Entry o = x.getValue();
            if (!o.mixed && o.answer != null && !x.getKey().equals(sig)) p.answers.put(x.getKey(), o.answer);
        }
        p.answers.put(sig, ans);
        if (ans.has("player")) {
            p.lastTarget = str(ans, "player");
            if ("untilOut".equals(mode) && loop.has("order") && loop.get("order").isJsonArray()) {
                for (JsonElement x : loop.getAsJsonArray("order")) if (x.isJsonPrimitive() && !p.order.contains(x.getAsString())) p.order.add(x.getAsString());
            }
            if (p.order.isEmpty()) p.order.add(p.lastTarget);
            else if (!p.order.get(0).equals(p.lastTarget)) { p.order.remove(p.lastTarget); p.order.add(0, p.lastTarget); }
        }
        stopRequested = false;
        plan = p;
        p.lastProgress = System.currentTimeMillis();
        decider.send(progress(p, true, null));
    }

    // ---------------------------------------------------------------- helpers
    private void reset() { streak.clear(); declined = false; }

    /** 0.3.3 (J-20): the loop asks "you may" each round (Curiosity): what waits on the stack can still be turned down. */
    private boolean mayDecline() { return streak.keySet().stream().anyMatch(k -> k.startsWith("confirm|")); }

    private void end(String reason) {
        Plan p = plan;
        if (p == null) return;
        plan = null;
        for (Entry e : streak.values()) e.library = p.library.copy();   // 0.3.3 (J-20): else the next offer took all rounds of this repeat for one
        stopRequested = false;
        // the streak stays: the next loop question offers again at once (not after Stop: it declines, see autoReply);
        // any other answer ends the streak as usual
        decider.send(progress(p, false, reason));
    }

    private static JsonObject progress(Plan p, boolean running, String reason) {
        JsonObject m = new JsonObject();
        m.addProperty("type", "loop");
        m.addProperty("running", running);
        m.addProperty("source", p.source);
        m.addProperty("mode", p.mode);
        m.addProperty("done", p.done);
        m.addProperty("limit", p.limit);
        if (p.lastTarget != null) m.addProperty("target", p.lastTarget);
        if (reason != null) m.addProperty("reason", reason);
        return m;
    }

    /** Passing priority with your own trigger on top keeps the streak (smart stops off ask it each time). */
    private static boolean neutral(String kind, JsonObject q, JsonObject reply, Game game, Player me) {
        if (!"priority".equals(kind)) return false;
        JsonObject o = chosenOption(q, reply);
        if (o == null || !"pass".equals(str(o, "button"))) return false;
        SpellAbility top = game.getStack().isEmpty() ? null : game.getStack().peekAbility();
        return top != null && top.getActivatingPlayer() != null && me != null && top.getActivatingPlayer().getId() == me.getId();
    }

    static String stepOf(Game game) {
        try {
            return game.getPhaseHandler().getTurn() + "|" + game.getPhaseHandler().getPhase();
        } catch (RuntimeException e) {
            return "";
        }
    }

    /** The loop signature of a question, or null when it can never be part of a loop plan. */
    static String signature(String kind, JsonObject q) {
        if (q == null || !KINDS.contains(kind)) return null;
        if (bool(q, "important") || bool(q, "reveal") || bool(q, "retarget") || bool(q, "commanderMove") || q.has("offer")) return null;
        if (q.has("max") && q.get("max").isJsonPrimitive() && q.get("max").getAsInt() > 1) return null;
        String src = sourceName(q);
        if (src.isEmpty()) return null;
        // 0.3.3 (combos audit #3: Bloodchief + Mindcrank's "Triggered by: <the milled card>" made every question look new)
        String prompt = CycleRepeat.steady(str(q, "prompt")).replaceAll("\\d+", "#").replaceAll("\\s+", " ").trim();
        return kind + "|" + src + "|" + prompt;
    }

    /**
     * 0.3.3 (combos audit #3: Bloodchief Ascension + Mindcrank got the offer only near the end, because the "order your
     * triggers" question between loops reset the count): ordering several triggers that read the same can't matter, so it
     * never ends a streak or a running plan (the plan answers it in the order given).
     */
    private static boolean sameOrder(String kind, JsonObject q) {
        if (!lookAlikes(kind, q)) return false;
        JsonArray o = q.getAsJsonArray("options");
        java.util.Set<String> back = new java.util.HashSet<>();   // 0.3.3 (H-11): what they bring back must be the same too
        for (JsonElement e : o) back.add(OrderAbout.key(e.getAsJsonObject().get("about")));
        back.remove("");
        return back.size() < 2;
    }

    private JsonObject orderQ, orderReply;   // the player's last order of look-alikes that bring back different cards, in this step

    /** Triggers to order that all read the same (they may still bring back different cards). */
    private static boolean lookAlikes(String kind, JsonObject q) {
        if (!"order".equals(kind) || q == null || !q.has("options")) return false;
        JsonArray o = q.getAsJsonArray("options");
        if (o.size() < 2 || !q.has("min") || q.get("min").getAsInt() != o.size()) return false;
        String l = str(o.get(0).getAsJsonObject(), "label");
        for (JsonElement e : o) if (e.getAsJsonObject().has("button") || !l.equals(str(e.getAsJsonObject(), "label"))) return false;
        return l.contains(":");
    }

    private static JsonObject keepOrder(JsonObject q) {
        JsonObject r = new JsonObject();
        JsonArray a = new JsonArray();
        for (int i = 0; i < q.getAsJsonArray("options").size(); i++) a.add(i);
        r.add("choose", a);
        return r;
    }

    private static String sourceName(JsonObject q) {
        return q.has("source") && q.get("source").isJsonObject() ? str(q.getAsJsonObject("source"), "name") : "";
    }

    private static JsonObject chosenOption(JsonObject q, JsonObject reply) {
        try {
            JsonElement c = reply.get("choose");
            if (c == null) return null;
            if (c.isJsonArray()) { if (c.getAsJsonArray().size() != 1) return null; c = c.getAsJsonArray().get(0); }
            int id = c.getAsInt();
            JsonArray opts = q.getAsJsonArray("options");
            return id >= 0 && id < opts.size() ? opts.get(id).getAsJsonObject() : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** What the player answered, in a form that finds the same answer in the next question. */
    private static JsonObject answerOf(JsonObject q, JsonObject reply) {
        JsonObject o = chosenOption(q, reply);
        if (o == null) return null;
        JsonObject a = new JsonObject();
        if (o.has("player") && !o.has("button")) a.addProperty("player", str(o, "player"));
        else if (o.has("card") && o.get("card").isJsonObject() && !o.has("button")) {
            JsonObject c = o.getAsJsonObject("card");
            if (c.has("id")) a.add("card", c.get("id"));
            a.addProperty("name", str(c, "name"));
        } else a.addProperty("label", str(o, "label"));
        return a;
    }

    private static boolean sameAnswer(JsonObject a, JsonObject b) { return a.equals(b); }

    /** The option of q that gives the same answer, or -1. */
    private static int matching(JsonObject q, JsonObject want) {
        if (want.has("player")) { String n = str(want, "player"); return optionWhere(q, o -> n.equals(str(o, "player")) && !o.has("button")); }
        if (want.has("card") || want.has("name")) {
            int byId = want.has("card") ? optionWhere(q, o -> o.has("card") && o.get("card").isJsonObject()
                    && want.get("card").equals(o.getAsJsonObject("card").get("id"))) : -1;
            if (byId >= 0) return byId;
            String n = str(want, "name");
            return optionWhere(q, o -> o.has("card") && o.get("card").isJsonObject() && n.equals(str(o.getAsJsonObject("card"), "name")));
        }
        String l = str(want, "label");
        return optionWhere(q, o -> l.equals(str(o, "label")));
    }

    private static int optionWhere(JsonObject q, java.util.function.Predicate<JsonObject> test) {
        if (q == null || !q.has("options")) return -1;
        for (JsonElement x : q.getAsJsonArray("options")) {
            JsonObject o = x.getAsJsonObject();
            if (test.test(o)) return o.get("id").getAsInt();
        }
        return -1;
    }

    private static JsonObject choose(int id) {
        JsonObject r = new JsonObject();
        JsonArray a = new JsonArray();
        a.add(id);
        r.add("choose", a);
        r.addProperty("auto", "loop");
        return r;
    }

    private static int intOf(JsonElement e, int dflt) {
        try {
            return e == null ? dflt : Decider.strictInt(e);
        } catch (RuntimeException x) {
            return dflt;
        }
    }

    private static boolean bool(JsonObject o, String k) {
        try {
            return o.has(k) && o.get(k).isJsonPrimitive() && o.get(k).getAsBoolean();
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static String str(JsonObject o, String k) {
        return o != null && o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : "";
    }
}
