// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.google.common.eventbus.Subscribe;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import forge.game.Game;
import forge.game.event.GameEvent;
import forge.game.event.GameEventBlockersDeclared;
import forge.game.event.GameEventCombatEnded;
import forge.game.event.GameEventGameOutcome;
import forge.game.event.GameEventPlayerLivesChanged;
import forge.game.event.GameEventSpellResolved;
import forge.game.event.GameEventTurnBegan;
import forge.game.event.GameEventTurnPhase;
import forge.game.player.Player;

/**
 * Talks to ONE player's client. Every question Forge asks that player goes through ask():
 *
 *   bridge -> client  {"type":"decision","seq":7,"kind":"priority","prompt":"...",
 *                      "min":0,"max":1,"options":[{"id":0,"label":"Pass"},...],
 *                      "state":{...what this player can see...},"log":[...new game log lines...]}
 *   client -> bridge  {"seq":7,"choose":[3]}        (or "choose":3, or {"concede":true})
 *
 * The options always come from Forge. A reply that isn't one of them gets an "error" message
 * and the same decision is asked again. Only one decision is open at a time (synchronized).
 */
public class Decider {
    private final Channel channel;
    private Game game;
    private Player player;
    private int seq = 0;
    private int logSent = 0;
    private boolean conceded = false;
    private volatile int concededTurn = 0;   // 2026-12-18 final QA (8): the turn of the concession (0 = none)

    /** 2026-12-18 final QA (8): the turn this player conceded on, 0 if they did not (LiveGame.Watcher). */
    public int concededTurn() { return concededTurn; }
    private Runnable onConcede = () -> {};

    /**
     * Steps where this player passes priority automatically while the stack is empty (like the
     * "phase stops" in Forge's desktop app), so the client isn't asked 10 times a turn. When a spell
     * or ability is on the stack the player is always asked. A client can change the list by adding
     * "autoPass":["UPKEEP",...] to any reply ([] = stop everywhere). Phase names are Forge's PhaseType.
     */
    private Set<String> autoPass = new HashSet<>(List.of("UNTAP", "UPKEEP", "DRAW", "COMBAT_BEGIN",
            "COMBAT_FIRST_STRIKE_DAMAGE", "COMBAT_DAMAGE", "COMBAT_END", "CLEANUP"));

    public Decider(Channel channel) {
        this.channel = channel;
        BY_CHANNEL.put(channel, new java.lang.ref.WeakReference<>(this));   // R14 engine (leak): weak value, see BY_CHANNEL
    }

    // ------------------------------------------------------------------ per-seat counters (QA R2-5)

    /** The newest Decider talking over each channel (the app server reads a seat's counters through it). */
    // R14 engine (leak): the value is a WeakReference. A Decider holds its channel strongly, so a strong value kept the weak
    // key (and with it the finished Game, ~13 MB, and its seats) alive forever.
    private static final Map<Channel, java.lang.ref.WeakReference<Decider>> BY_CHANNEL =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /** The Decider of the current (or last) game played over this channel, or null. */
    static Decider forChannel(Channel channel) {
        java.lang.ref.WeakReference<Decider> r = channel == null ? null : BY_CHANNEL.get(channel);
        return r == null ? null : r.get();
    }

    /** R19 rules: the Decider seated as this player in this game (a bridge seat), or null (an AI seat). */
    static Decider forPlayer(Game game, Player p) {
        if (game == null || p == null) return null;
        synchronized (BY_CHANNEL) {
            for (java.lang.ref.WeakReference<Decider> r : BY_CHANNEL.values()) {
                Decider d = r.get();
                if (d != null && d.game == game && d.player != null && d.player.getId() == p.getId()) return d;
            }
        }
        return null;
    }

    /**
     * 0.3.3 (E-10): does another person see this game? Whoever still plays, also while their connection is lost (they come back to
     * this board), and whoever is out and still watches; not somebody who is gone for good, and never an AI.
     */
    static boolean anotherPerson(Game game, Player p) {
        if (game == null || p == null) return false;
        synchronized (BY_CHANNEL) {
            for (java.lang.ref.WeakReference<Decider> r : BY_CHANNEL.values()) {
                Decider d = r.get();
                if (d != null && d.game == game && d.player != null && d.player.getId() != p.getId() && !(d.disconnected && d.hasConceded())) return true;
            }
        }
        return false;
    }

    /** R14 engine (leak test): how many Deciders are still registered and alive. */
    static int liveCount() {
        synchronized (BY_CHANNEL) {
            int n = 0;
            for (java.lang.ref.WeakReference<Decider> r : BY_CHANNEL.values()) if (r.get() != null) n++;
            return n;
        }
    }

    /** Decisions sent to this seat this game (each seq counts once, re-asks after an error don't). */
    public volatile int decisionsAsked = 0;
    /** 0.3.3 (A138): the same without "put these in order" questions: a loop that only asks those can't be stopped by the player. */
    volatile int choicesAsked = 0;
    /** Turns this seat has begun this game. */
    public volatile int turnsTaken = 0;
    /** When this seat's game began (epoch ms; set on attach). */
    public volatile long startedAt = System.currentTimeMillis();

    /** {"decisions":n,"autoPassed":n,"turns":n} for gameOver / the app's status. */
    public JsonObject counters() {
        JsonObject o = new JsonObject();
        o.addProperty("decisions", decisionsAsked);
        o.addProperty("autoPassed", autoPassCount);
        o.addProperty("turns", turnsTaken);
        return o;
    }

    /**
     * "source" for decisions (the card the question is about: the spell being cast or resolved, the ability's host).
     * Set by HeadlessGui; null = none. Only added to the kinds in SOURCE_KINDS, and only if the question has none yet.
     */
    volatile java.util.function.Supplier<JsonObject> sourceProvider;
    /**
     * R16 prompt: what the question's spell / ability does, as fields to add next to "source" ("abilityText", and for a
     * triggered ability "abilityTrigger"; see AbilityText). Set by HeadlessGui; null = none.
     */
    volatile java.util.function.Supplier<JsonObject> abilityProvider;
    private static final Set<String> NO_SOURCE_KINDS = Set.of("priority", "attack", "block", "mulligan", "mulliganBottom");

    /** Called once the in-game player exists. */
    public void attach(Game game, Player player, Runnable onConcede) {
        this.game = game;
        this.player = player;
        this.onConcede = onConcede;
        if (outer.isEmpty()) this.startedAt = System.currentTimeMillis();
    }

    /** 0.3.3 (SG-1): this seat in a game that waits for its subgame (Shahrazad): what belongs to that game alone. */
    private record Seat(Game game, Player player, Runnable onConcede, java.util.function.Supplier<JsonObject> source,
            java.util.function.Supplier<JsonObject> ability, boolean conceded, int concededTurn, int logSent) {}
    private final java.util.ArrayDeque<Seat> outer = new java.util.ArrayDeque<>();   // the innermost first

    /** 0.3.3 (SG-1): sub is about to seat this player: remember the game it interrupts. Before the new controller and attach(). */
    void enterSubgame(Game sub) {
        if (sub.getMaingame() == null || sub.getMaingame() != game) return;
        synchronized (out) {
            flushPendingLocked(null);   // what is held back belongs to the board before
            outer.push(new Seat(game, player, onConcede, sourceProvider, abilityProvider, conceded, concededTurn, logSent));
            conceded = false;
            concededTurn = 0;
            logSent = 0;
        }
        stops.stopPassing();   // the turns are counted from 1 again
    }

    /**
     * 0.3.3 (SG-1: after Shahrazad nobody asked you anything for 17 turns, the seat still belonged to the subgame, and that was over):
     * back to the game that waited. Who conceded in the subgame lost only that one; whose connection is gone for good is out of
     * this one too, at its next priority (takeOut). Does nothing for a seat that isn't in a subgame of main.
     */
    void leaveSubgame(Game main, String text) {
        if (game == main || outer.stream().noneMatch(s -> s.game == main)) return;
        channel.takeSaid();   // a concession nobody read before the subgame ended was meant for that one
        synchronized (out) {
            try { flushPendingLocked(null); } catch (RuntimeException e) { System.err.println("[game] held-back updates of the subgame dropped: " + e); }
            do {
                Seat s = outer.pop();
                game = s.game;
                player = s.player;
                onConcede = s.onConcede;
                sourceProvider = s.source;
                abilityProvider = s.ability;
                conceded = s.conceded;
                concededTurn = s.concededTurn;
                logSent = s.logSent;
            } while (game != main);
        }
        stops.stopPassing();   // End turn pressed on the subgame's turn 9 would pass this game's turns 5 to 9
        say("subgameOver", text == null ? "The subgame is over." : text);   // the table: you are in the game again
    }

    /** 0.3.3 (SG-1): is this seat in a subgame now? Being out of that is not being out of the game. */
    boolean inSubgame() { return !outer.isEmpty(); }

    /** 0.3.3 (SG-1): the subgame's own events: only what ends Undo there (no updates are sent from a subgame, as before). */
    final class SubgameUndo {
        private final Game sub;
        SubgameUndo(Game sub) { this.sub = sub; }
        @Subscribe public void on(GameEvent e) { if (game == sub) undoBarriers(e); }
    }

    public Player player() { return player; }

    /** R18 watch: set when this seat is a watch seat (WatchMode: Forge's AI plays it, the client only watches); null = normal. */
    volatile WatchMode watch;
    /** R19 pause: this game's Pause / Play (GamePause; the host seat may pause, every seat is held); null = none. */
    volatile GamePause pause;
    /** R19 pause: time this seat held the game paused (ms); the watchdog's endless-loop timer leaves it out. */
    public volatile long pausedTotalMs = 0;

    /** "Smart stops" (see SmartStops): off until a client turns them on with "smartStops":{"enabled":true,...}. */
    public final SmartStops stops = new SmartStops();
    /** R26 loops: "This looks like a loop. Keep repeating?" (see LoopRepeat). */
    final LoopRepeat loop = new LoopRepeat(this);
    /** fb-0137: one answer for all identical triggers waiting on the stack. */
    final SameAnswer same = new SameAnswer(this);
    /** 0.3.3 (combos audit #2): combos the player drives (Kiki-Jiki, Food Chain...): "Repeat N times" (see CycleRepeat). */
    final CycleRepeat cycle = new CycleRepeat(this);
    /** R26 loops: stop a repeating loop at its next question (the table's Stop; tests). Any thread. */
    public void stopLoop() { loop.requestStop(); cycle.requestStop(); same.requestStop("You stopped it"); }

    /** 0.3.3 (endgame audit #5): the memory warning pauses a repeating loop or combo: the next question goes to the player. */
    public void stopLoopForMemory() {
        String why = "The board is getting too big for memory: answer yourself (a much bigger board ends the game as a draw)";
        loop.requestStop(why);
        cycle.requestStop(why);
        same.requestStop(why);
    }
    /** 0.3.3 (A33): while an order of replacement effects is asked: less of it is better for the player who orders (ChoiceWords.lessIsBetter), and the counters are harmful ones. */
    volatile boolean orderLessIsBetter = false, orderHarmfulCounters = false;
    /** How many priorities were passed without asking (shown to the client, for measuring). */
    public int autoPassCount = 0;
    public Game game() { return game; }
    /**
     * True once this player is out of the game: conceded, disconnected for good, or lost (QA #7: Forge can still
     * ask a player who lost, e.g. for a trigger of a card that was theirs). No decision is ever sent to them
     * after that; every question gets its default answer at once, while updates keep flowing so they can watch.
     */
    public boolean hasConceded() { return conceded || (player != null && player.hasLost()); }
    private final GoneSeat goneSeat = new GoneSeat();
    /** 0.3.3 (E-1): before every question on the game's thread: stops an effect that asks for ever with nobody there (GoneSeat). */
    void checkGone() { goneSeat.check(game, hasConceded()); }
    public synchronized boolean autoPasses(String phase) { return autoPass.contains(phase); }

    // ------------------------------------------------------------------ options

    /** A list of options being built for one decision. Each option gets the next id (0, 1, 2, ...). */
    public static class Options {
        final JsonArray json = new JsonArray();

        public int add(String label) {
            return add(label, null);
        }

        /** extra = optional details for the client (card, player, ...). Returns the option id. */
        public int add(String label, JsonObject extra) {
            JsonObject o = extra == null ? new JsonObject() : extra.deepCopy();
            int id = json.size();
            o.addProperty("id", id);
            o.addProperty("label", cleanText(label, o));
            json.add(o);
            return id;
        }

        public int size() { return json.size(); }
    }

    // ------------------------------------------------------------------ asking

    /**
     * Ask the client to choose between min and max of the options (option ids).
     * ordered = the order of the chosen ids matters (first = first); for "put ALL of these in order"
     * the caller sets min = max = number of options.
     * Returns the chosen ids. If the player concedes, returns the first 'min' ids so Forge can move on.
     */
    public List<Integer> ask(String kind, String prompt, Options options, int min, int max, boolean ordered) {
        JsonObject q = question(kind, prompt, options, min, max);
        if (ordered) q.addProperty("ordered", true);
        int n = options.size();
        JsonObject reply = askRaw(q, r -> validate(r, n, min, max));
        return reply == null ? defaults(min) : chosen(reply);
    }

    /** The common part of every decision message. */
    public static JsonObject question(String kind, String prompt, Options options, int min, int max) {
        JsonObject q = new JsonObject();
        q.addProperty("type", "decision");
        q.addProperty("kind", kind);
        q.addProperty("prompt", SmartStops.cap(cleanText(prompt, null)));
        q.addProperty("min", min);
        q.addProperty("max", max);
        q.add("options", options.json);
        return q;
    }

    /** The answer to an "amounts" decision: either a button (Auto, Skip...) or a number per option. */
    public record Amounts(int button, int[] amounts) {}

    /**
     * Ask the client to split a total among the options (e.g. combat damage among blockers, damage
     * divided among targets). Reply {"amounts":{"<option id>":n, ...}} (missing ids = 0), or
     * {"choose":[id]} to press one of the button options (like "Auto").
     * rules = Forge's extra conditions for this dialog; returns an error text or null if fine.
     * Returns null if the player conceded.
     */
    public Amounts askAmounts(String kind, String prompt, Options options, int total, List<Integer> buttons,
                              java.util.function.Function<int[], String> rules) {
        JsonObject q = question(kind, prompt, options, 1, 1);
        q.addProperty("total", total);
        int n = options.size();
        JsonObject reply = askRaw(q, r -> {
            if (r.has("choose")) {
                String err = validate(r, n, 1, 1);
                if (err != null) return err;
                return buttons.contains(chosen(r).get(0)) ? null : "Choose a button option, or send \"amounts\"";
            }
            int[] a;
            try {
                a = amounts(r, n);
            } catch (RuntimeException e) {
                return "Reply needs \"amounts\": {\"<option id>\": number, ...}";
            }
            long sum = 0;   // R15 boards-b: long, so huge amounts cannot wrap around to the right total
            for (int i = 0; i < n; i++) {
                if (a[i] < 0) return "Amounts can't be negative";
                if (a[i] > 0 && buttons.contains(i)) return "Option " + i + " is a button, not a target";
                sum += a[i];
            }
            if (sum != total) return "The amounts must add up to " + total + " (got " + sum + ")";
            return rules.apply(a);
        });
        if (reply == null) return null;
        return reply.has("choose") ? new Amounts(chosen(reply).get(0), null) : new Amounts(-1, amounts(reply, n));
    }

    private static int[] amounts(JsonObject reply, int n) {
        int[] a = new int[n];
        for (Map.Entry<String, JsonElement> e : reply.getAsJsonObject("amounts").entrySet()) {
            int id = Integer.parseInt(e.getKey());
            if (id < 0 || id >= n) throw new IllegalArgumentException("No option " + id);
            a[id] = strictInt(e.getValue());   // R15 boards-b: 4294967297 is not 1
        }
        return a;
    }

    /**
     * Send a decision and wait for a valid reply. 'check' returns an error text for a bad reply
     * (the client then gets an "error" and the same decision again). Returns null if the player
     * conceded or disconnected.
     */
    public synchronized JsonObject askRaw(JsonObject question, java.util.function.Function<JsonObject, String> check) {
        checkGone();   // 0.3.3 (E-1)
        if (!callingFlip) tellFlips();   // 0.3.3 (D44)
        if (hasConceded()) return null;  // out of the game (conceded or lost): never ask, the caller uses its default
        // 0.3.3 (E-1): nor anybody once it is over: Fact or Fiction, the opponent leaves over the piles, and you were asked for one
        // before the end screen came (getAge(): isGameOver() waits for the game's lock)
        if (game != null && game.getAge() == forge.game.GameStage.GameOver) return null;
        cancelOwedPause();   // Round 8: never delay a question; the question itself shows the opponent's action
        // The card the question is about (the spell being cast or resolved, the ability's host), unless the caller
        // already set one. {"source":{card json}}; old clients ignore it.
        java.util.function.Supplier<JsonObject> sp = sourceProvider;
        String kind = question.has("kind") ? question.get("kind").getAsString() : "";
        if (sp != null && !question.has("source") && !NO_SOURCE_KINDS.contains(kind)) {
            try {
                JsonObject src = sp.get();
                if (src != null && src.has("name")) {
                    question = question.deepCopy();
                    question.add("source", src);
                    // R16 prompt: and what it does ("Balefire Liege deals 3 damage to target player or planeswalker.")
                    java.util.function.Supplier<JsonObject> ap = abilityProvider;
                    JsonObject ab = ap == null ? null : ap.get();
                    if (ab != null) for (var e : ab.entrySet()) if (!question.has(e.getKey())) question.add(e.getKey(), e.getValue());
                }
            } catch (RuntimeException e) {
                // only a hint: never let it break the question
            }
        }
        // R26 loops (LoopRepeat): a loop the player chose to repeat is answered here, with no round trip
        if (stops.takeLoopStop()) stopLoop();
        JsonObject auto = null;
        boolean byCycle = false;
        try {
            auto = same.autoReply(kind, question, game, player);
        } catch (RuntimeException e) {
            same.requestStop("Stopped: " + e);   // only a convenience: the player is asked instead
        }
        boolean bySame = auto != null;
        try {
            if (auto == null) auto = loop.autoReply(kind, question, game, player);
        } catch (RuntimeException e) {
            loop.abort("Stopped: " + e);   // only a convenience: the player is asked instead
        }
        if (auto == null && cycle.running()) {
            try {
                auto = cycle.autoReply(kind, question, game, player);   // 0.3.3: a combo the player chose to repeat
                byCycle = auto != null;
            } catch (RuntimeException e) {
                cycle.abort("Stopped: " + e);
            }
        }
        if (auto != null) {
            String err;
            try {
                err = check.apply(auto);
            } catch (RuntimeException e) {
                err = String.valueOf(e.getMessage());
            }
            if (err == null) {
                if (!"order".equals(kind)) choicesAsked++;   // the player chose to repeat it: their loop, never the watchdog's draw
                return auto;
            }
            if (bySame) same.requestStop("The answer was refused (" + err + ")");
            else if (byCycle) cycle.abort("The combo's answer was refused (" + err + ")");
            else loop.abort("The loop's answer was refused (" + err + ")");   // never a bad answer for the player: ask them
        }
        if ("order".equals(kind)) {
            JsonObject kept = keptOrder(question, check);
            if (kept != null) {
                ordersKept++;
                answered(kind, question, kept);   // a combo's record has it like an answer by hand, or its repeat would miss a step
                return kept;
            }
        }
        seq++;
        decisionsAsked++;
        if (!"order".equals(kind)) choicesAsked++;
        try {
            question = loop.decorate(kind, question, game);   // R26 loops: "loopOffer" from the 4th repeat, "chain" on targets
        } catch (RuntimeException e) {
            // only a hint
        }
        try {
            question = same.decorate(kind, question, game);   // fb-0137: "sameOffer"
        } catch (RuntimeException e) {
            // only a hint
        }
        try {
            if (!question.has("loopOffer")) question = cycle.decorate(kind, question, game);   // 0.3.3: "cycleOffer"
        } catch (RuntimeException e) {
            // only a hint
        }
        loopHint(kind, question);   // R15 engine-leftovers
        String lastError = null;
        flushOtherSeats();  // Round 6: other bridge seats of this game see the board as it is before anyone waits
        while (true) {
            JsonObject msg = question.deepCopy();
            msg.addProperty("seq", seq);
            if (lastError != null) msg.addProperty("lastError", lastError);
            synchronized (out) {   // held-back updates go first, with the same fresh state as the decision
                addStateAndLog(msg);
                push(msg);
            }

            JsonObject reply = receiveWaiting();
            while (reply != null) {
                // A card lookup while a decision is open (stdin/in-memory clients; WebSocket answers them directly):
                // answer it and keep waiting for the decision's reply.
                if (reply.has("type") && "lookup".equals(reply.get("type").getAsString())) {
                    push(CardLookup.answer(reply));
                    reply = receiveWaiting();
                    continue;
                }
                // R10 goldfish: a Practice sandbox tool (SandboxSupport), applied here on the game thread; only at a priority
                // question (askOneOrUndo), which is then asked again with the new board. Otherwise the client gets an error.
                if (reply.has("type") && "sandbox".equals(reply.get("type").getAsString())) {
                    if (SandboxSupport.onMessage(this, game, reply, sandboxOk)) return SANDBOX_REPLY;
                    reply = receiveWaiting();
                    continue;
                }
                // QA3 N1: a reply to an OLDER decision (a double click, a reply that crossed a re-sent decision) must
                // never answer this one: ignore it quietly and keep waiting. A concede always counts.
                boolean concedes = reply.has("concede") && reply.get("concede").getAsBoolean();
                if (!concedes && reply.has("seq") && reply.get("seq").isJsonPrimitive() && seqOf(reply) != seq) {
                    System.err.println("[decider " + (player == null ? "?" : player.getName()) + "] ignored a reply for seq "
                            + seqOf(reply) + " while seq " + seq + " is open");
                    reply = receiveWaiting();
                    continue;
                }
                break;
            }
            if (reply == null || (reply.has("concede") && reply.get("concede").getAsBoolean())) {
                if (reply == null) disconnected = true;   // Round 8: nobody to pace for
                // 2026-12-18 final QA (w10): the table sends the turn it showed when you conceded ("turn"): a concession made
                // while no decision was open is read here or by takeOut()
                othersFirst();
                concede(reply == null ? "Client disconnected" : "Client conceded", reply == null ? 0 : shownTurn(reply));
                return null;
            }
            if (reply.has("autoPass") && reply.get("autoPass").isJsonArray()) {
                Set<String> phases = new HashSet<>();
                for (JsonElement e : reply.getAsJsonArray("autoPass")) phases.add(e.getAsString());
                autoPass = phases;
            }
            if (reply.has("smartStops") && reply.get("smartStops").isJsonObject()) {
                stops.apply(reply.getAsJsonObject("smartStops"), game);
                readAnimSpeed(reply.getAsJsonObject("smartStops"));
            }
            readAnimSpeed(reply);
            try {
                lastError = check.apply(reply);
            } catch (RuntimeException e) {
                lastError = "Could not read the reply: " + e.getMessage();
            }
            if (lastError == null) {
                if ("order".equals(kind)) keepOrder(question, reply);
                answered(kind, question, reply);
                return reply;
            }
            JsonObject err = new JsonObject();
            err.addProperty("type", "error");
            err.addProperty("seq", seq);
            err.addProperty("error", SmartStops.cap(lastError));
            synchronized (out) { push(err); }
        }
    }

    /**
     * R15 engine-leftovers: a person asked the same question over and over in one step (Chain of Smog's "copy the
     * spell?" between players who keep saying yes, a "you may" that keeps coming back) is told it looks like a loop and
     * how to end it: a notice at the LOOP_NOTICE_AT-th identical question (kind + prompt) of the step, then every
     * LOOP_NOTICE_EVERY more. Priority and mana payment questions are not counted. An optional loop is legal, so every
     * answer stays the person's own; the GameWatchdog only ends loops no one can stop.
     */
    static final int LOOP_NOTICE_AT = Integer.getInteger("mtgar.loopNoticeAt", 25), LOOP_NOTICE_EVERY = 100;
    private final Map<String, Integer> sameAsked = new java.util.HashMap<>();
    private String sameStep = "";
    private String loopKey = null;

    private void loopHint(String kind, JsonObject q) {
        if (game == null || kind.equals("priority") || kind.equals("payMana")) return;
        try {
            String step = game.getPhaseHandler().getTurn() + "|" + game.getPhaseHandler().getPhase();
            if (!step.equals(sameStep)) { sameStep = step; sameAsked.clear(); loopKey = null; }
            String prompt = q.has("prompt") && q.get("prompt").isJsonPrimitive() ? q.get("prompt").getAsString() : "";
            String key = kind + "|" + prompt;
            if (sameAsked.size() >= 500 && !sameAsked.containsKey(key)) return;
            int n = sameAsked.merge(key, 1, Integer::sum);
            if (n < LOOP_NOTICE_AT || (n - LOOP_NOTICE_AT) % LOOP_NOTICE_EVERY != 0) return;
            if (loopKey != null && !loopKey.equals(key)) return;   // one loop, one notice (not one per question of the loop)
            // 0.3.3 (A129: the notice never spoke of Repeat, and came for combos already offered one): not while a combo's repeat is
            // on offer elsewhere in its round; with the offer on this very question, it says so
            boolean offer = q.has("loopOffer") || q.has("cycleOffer");
            if (q.has("cycleOffer") || !offer && cycle.offered()) return;   // a combo's offer comes with each question of its round: you have seen it many times
            loopKey = key;
            String line = "";
            for (String l : prompt.split("\n")) if (!l.isBlank()) line = l.trim();   // the question itself is the last line
            if (line.length() > 90) line = line.substring(0, 87) + "...";
            note("notice", "This looks like a loop: the same question" + (line.isEmpty() ? "" : " (\"" + line + "\")") + " has come " + n
                    + " times this step. To end it, answer No, Cancel or Keep next time; to go on, "
                    + (offer ? "type how many times in the row by your buttons and press Repeat, or keep answering." : "just keep answering."));
        } catch (RuntimeException e) {
            // only a hint
        }
    }

    private void answered(String kind, JsonObject question, JsonObject reply) {
        try {
            loop.answered(kind, question, reply, game, player);   // R26 loops
            same.answered(kind, question, reply, game, player);   // fb-0137
            cycle.answered(kind, question, reply, game, player);   // 0.3.3: combos the player drives
        } catch (RuntimeException e) {
            System.err.println("[decider] loop bookkeeping failed: " + e);   // only a convenience: never break the answer
        }
    }

    /**
     * 0.3.3 (A138: your own Worldgorger Dragon + Animate Dead asked the order of your returning lands about 750 times before the
     * game could be a draw): the same things to order, in the same step, on the same board, with nothing else asked in between.
     * Once you gave the same answer in ORDERS_BY_HAND resolutions, it is a loop and your order is kept. Never within one
     * resolution (+1/+1 and then -1/-1 counters under Doubling Season are two different choices). Anything else (another card, a
     * life total, a choice of yours) asks as before.
     */
    private record KeptOrder(JsonObject question, JsonObject reply, int times, int resolved) {}
    private static final int ORDERS_BY_HAND = 3;
    /** 0.3.3 (F-5): how often a kept order was given for you: that is your loop running (GameWatchdog.longStep). */
    volatile int ordersKept = 0;
    private final Map<String, KeptOrder> orders = new java.util.HashMap<>();
    private int ordersAt = -1;
    private String ordersStep = "";

    private String orderKey(JsonObject q) {
        List<String> l = new ArrayList<>();
        for (JsonElement e : q.getAsJsonArray("options")) l.add(CycleRepeat.optSig(e.getAsJsonObject()) + e.getAsJsonObject().get("about"));   // (H-11: and the same cards moved)
        java.util.Collections.sort(l);
        return CycleRepeat.questionSig("order", q) + "|" + l + "|" + GameWatchdog.boardState(game);
    }

    private void ordersFresh() {
        String step = LoopRepeat.stepOf(game);
        if (ordersAt == choicesAsked && step.equals(ordersStep) && orders.size() < 50) return;
        ordersAt = choicesAsked;
        ordersStep = step;
        orders.clear();
    }

    private JsonObject keptOrder(JsonObject q, java.util.function.Function<JsonObject, String> check) {
        if (game == null || OrderLife.lethal(q)) return null;   // 0.3.3 (J-23): one that could kill now is asked
        try {
            ordersFresh();
            KeptOrder was = orders.get(orderKey(q));
            if (was == null || was.times < ORDERS_BY_HAND || was.resolved == cycle.resolved()) return null;
            JsonObject r = CycleRepeat.repeated("order", was.question, was.reply, q);
            return r != null && check.apply(r) == null ? r : null;
        } catch (RuntimeException e) {
            return null;   // ask
        }
    }

    private void keepOrder(JsonObject q, JsonObject reply) {
        if (game == null || !reply.has("choose")) return;
        try {
            ordersFresh();
            String key = orderKey(q);
            KeptOrder was = orders.get(key);
            JsonObject before = was == null ? null : CycleRepeat.repeated("order", was.question, was.reply, q);
            boolean same = before != null && reply.get("choose").equals(before.get("choose"));
            int now = cycle.resolved();
            orders.put(key, new KeptOrder(q, reply, !same ? 1 : was.resolved == now ? was.times : was.times + 1, now));
        } catch (RuntimeException e) {
            // it is asked again
        }
    }

    /** R14 engine: when this seat started waiting for its client (0 = not waiting): the game watchdog never counts a person's thinking time. */
    public volatile long waitingSince = 0;

    private JsonObject receiveWaiting() {
        if (disconnected) return null;   // 0.3.3 (SG-1): gone for good in a subgame: nobody answers in the main game either
        waitingSince = System.currentTimeMillis();
        try {
            return channel.receive();
        } finally {
            waitingSince = 0;
        }
    }

    /** Exactly one option, with extra fields on the decision message (e.g. why we stopped). */
    public int askOne(String kind, String prompt, Options options, JsonObject extra) {
        JsonObject q = question(kind, prompt, options, 1, 1);
        if (extra != null) for (var e : extra.entrySet()) q.add(e.getKey(), e.getValue());
        int n = options.size();
        JsonObject reply = askRaw(q, r -> validate(r, n, 1, 1));
        return reply == null ? 0 : chosen(reply).get(0);
    }

    /** Round 10: what askOneOrUndo returns when the player chose Undo instead of an option. */
    public static final int UNDO = -2;
    /** R10 goldfish: what askOneOrUndo returns when a sandbox tool changed the game (ask the priority again). */
    public static final int SANDBOX = -3;
    private static final JsonObject SANDBOX_REPLY = new JsonObject();
    private boolean sandboxOk = false;   // R10 goldfish: the open question may take a sandbox tool (priority only)

    /**
     * Round 10: like askOne, but when the decision offers an undo ("undo":{"can":true,...} in extra), the reply may be
     * {"seq":n,"undo":true} instead of a choice; then UNDO is returned. An undo reply while none is offered gets an error
     * and the same question again.
     */
    public int askOneOrUndo(String kind, String prompt, Options options, JsonObject extra) {
        JsonObject q = question(kind, prompt, options, 1, 1);
        if (extra != null) for (var e : extra.entrySet()) q.add(e.getKey(), e.getValue());
        boolean undoOffered = q.has("undo") && q.get("undo").isJsonObject() && q.getAsJsonObject("undo").has("can")
                && q.getAsJsonObject("undo").get("can").getAsBoolean();
        int n = options.size();
        sandboxOk = "priority".equals(kind);   // R10 goldfish
        JsonObject reply;
        try {
            reply = askRaw(q, r -> {
                if (wantsUndo(r)) {
                    if (undoOffered) return null;
                    String why = q.has("undo") && q.get("undo").isJsonObject() && q.getAsJsonObject("undo").has("why")
                            ? q.getAsJsonObject("undo").get("why").getAsString() : "nothing to undo";
                    return "Can't undo now: " + why;
                }
                return validate(r, n, 1, 1);
            });
        } finally {
            sandboxOk = false;
        }
        if (reply == null) return 0;
        if (reply == SANDBOX_REPLY) return SANDBOX;   // R10 goldfish: a sandbox tool changed the game
        return wantsUndo(reply) ? UNDO : chosen(reply).get(0);
    }

    private static boolean wantsUndo(JsonObject r) {
        try {
            return r.has("undo") && r.get("undo").getAsBoolean();
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * Round 10: tell the client an undo happened: {"type":"update","event":"Undo","undone":"Cast Lightning Bolt"} with the
     * restored state (the same priority question follows). 0.3.3: the other seats get the restored state too (they went on seeing
     * the spell on the stack until something else happened), as "TakenBack" without what it was: that may be a face-down card.
     */
    public void undone(String what) {
        JsonObject msg = new JsonObject();
        msg.addProperty("type", "update");
        msg.addProperty("event", "Undo");
        msg.addProperty("undone", what == null ? "" : what);
        if (game != null) msg.addProperty("turn", game.getPhaseHandler().getTurn());   // R15 final-table: as every update
        synchronized (out) {
            addLogLocked(msg);
            pending.add(msg);
            flushPendingLocked(null);
        }
        if (game != null) for (Decider d : otherSeats()) d.pushState("TakenBack");
    }

    /** Like ask(), with extra fields on the decision message (e.g. "stop": why we asked). */
    public List<Integer> ask(String kind, String prompt, Options options, int min, int max, boolean ordered, JsonObject extra) {
        JsonObject q = question(kind, prompt, options, min, max);
        if (ordered) q.addProperty("ordered", true);
        if (extra != null) for (var e : extra.entrySet()) q.add(e.getKey(), e.getValue());
        int n = options.size();
        JsonObject reply = askRaw(q, r -> validate(r, n, min, max));
        return reply == null ? defaults(min) : chosen(reply);
    }

    // ------------------------------------------------------------------ clean text (QA #29)

    private static final java.util.regex.Pattern FORGE_ID = java.util.regex.Pattern.compile("(?<=[\\p{L}\\p{N}'\u2019!?)\\]]) \\((\\d+)\\)");
    private static final java.util.regex.Pattern HASH_ID = java.util.regex.Pattern.compile("\\s*\\(#\\d+\\)");
    private static final java.util.regex.Pattern PLAYER_TAG = java.util.regex.Pattern.compile("\\{p:([^}]*)\\}");
    private static final java.util.regex.Pattern OBJ_TAG = java.util.regex.Pattern.compile(
            "\\s*\\[(?:Card|Activator|SpellAbility|Player|Zone Changer|Targeted|Source|Discarded|Cause)\\b[^\\]]*\\]");   // soak B8: + "[Discarded: X, Cause: null]"
    // QA #29 leftover: the type line may be followed by a line break ("Felidar Sovereign - Creature 4 / 6\nPay Mana Cost")
    private static final java.util.regex.Pattern TYPE_LINE = java.util.regex.Pattern.compile(
            " - (?:(?:Legendary|Artifact|Enchantment|Snow|Kindred|Tribal) )*Creature [0-9*+\\-X]+ / [0-9*+\\-X]+\\s+");
    // "Pay Mana Cost: (4)(W)(W)" -> "Pay Mana Cost: {4}{W}{W}" (Forge's parenthesised mana symbols)
    private static final java.util.regex.Pattern PAREN_MANA = java.util.regex.Pattern.compile(
            "(?<=Pay Mana Cost: )((?:\\([0-9WUBRGCXSP/]{1,4}\\))+)");
    private static final java.util.regex.Pattern REPEAT = java.util.regex.Pattern.compile("^(.{3,80}?) \\1(?=\\s|$)");

    /**
     * Forge's raw text made readable for players: no internal ids ("Land Tax (38)" -> "Land Tax", "Bears (#12)" ->
     * "Bears"), no markup ("{p:You}" -> "You", "[Card: ...]" dropped), CARDNAME/NICKNAME -> the card's name, a
     * doubled "X X - ..." collapsed and the type line dropped from payment prompts. Card names, mana symbols
     * ({1}{W}) and our own "(You, #12)" labels stay as they are (clients and tests rely on them; options also
     * carry the card id in "card"). option = the option's JSON (for its card name), or null.
     */
    public static String cleanText(String text, JsonObject option) {
        if (text == null || text.isEmpty()) return text;
        String t = text;
        if (t.contains("CARDNAME") || t.contains("NICKNAME")) {
            String name = option != null && option.has("card") && option.get("card").isJsonObject()
                    && option.getAsJsonObject("card").has("name") ? option.getAsJsonObject("card").get("name").getAsString() : "this card";
            t = t.replace("CARDNAME", name).replace("NICKNAME", name);
        }
        t = PLAYER_TAG.matcher(t).replaceAll("$1");
        t = OBJ_TAG.matcher(t).replaceAll("");
        t = HASH_ID.matcher(t).replaceAll("");
        t = FORGE_ID.matcher(t).replaceAll("");
        t = TYPE_LINE.matcher(t).replaceAll(" - ");
        java.util.regex.Matcher pm = PAREN_MANA.matcher(t);
        if (pm.find()) t = t.substring(0, pm.start()) + pm.group(1).replace('(', '{').replace(')', '}') + t.substring(pm.end());
        t = REPEAT.matcher(t).replaceFirst("$1");
        t = cleanMore(t);
        return CostWords.asPrinted(t, option != null && option.has("card") && option.get("card").isJsonObject() && option.getAsJsonObject("card").has("name")
                ? option.getAsJsonObject("card").get("name").getAsString() : null);   // 0.3.3: "Tap X untapped Knights", as on the card
    }

    // ---- QA3 #23/#29/N20/N22: one pipeline for the rest of Forge's raw text (prompts, labels, log, stack, notices)
    private static final java.util.regex.Pattern BRACKETS2 = java.util.regex.Pattern.compile("\\[\\[([^\\]]*)\\]\\]");
    private static final java.util.regex.Pattern PHASE_TAG = java.util.regex.Pattern.compile("\\s*\\[(?:Phase|Turn|Controller|Owner|Remembered|Imprinted|Chosen[A-Za-z]*)\\b[^\\]]*\\]");
    // 0.3.3 (row F-20: Coveted Jewel on the stack ended with "[AttackingPlayer: AliceDefenders: You]"): the same kind of tag
    private static final java.util.regex.Pattern ATTACK_TAG = java.util.regex.Pattern.compile("\\s*\\[AttackingPlayer: (?:\\[[^\\]]*\\]|[^\\[\\]])*\\]");
    private static final java.util.regex.Pattern TARGETING = java.util.regex.Pattern.compile("\\(Targeting: ([^)]*)\\)");
    // "Deep-Sea Kraken - Creature 6/6" / "Scrawling Crawler - Creature 3 / 2" at the end of a line: drop the type line
    private static final java.util.regex.Pattern TYPE_LINE_END = java.util.regex.Pattern.compile(
            " - (?:(?:Legendary|Artifact|Enchantment|Snow|Kindred|Tribal) )*Creature(?: [A-Z][A-Za-z'\\-]+)* [0-9*+\\-X]+ ?/ ?[0-9*+\\-X]+(?=[.)]?$)");
    // 0.3.3: also "2 +1/+1 counter(s)", where the last "1" was taken for the number, and "1 charge counter(s)"
    private static final java.util.regex.Pattern CARDS_S = java.util.regex.Pattern.compile("(?<![+\\-/])\\b(\\d+) +((?:[+\\-]\\d+/[+\\-]\\d+ |[a-z]+ )?[a-z]+)\\(s\\)");
    // 0.3.3 (Resonance Technician, Glacian, Arcanis: "Tap any number of untapped artifacts you controls you control"): said twice
    private static final java.util.regex.Pattern CONTROL_TWICE = java.util.regex.Pattern.compile("\\byou controls?( with (?:flying|mana value X))? you control\\b");
    private static final java.util.regex.Pattern ANY_S = java.util.regex.Pattern.compile("([a-z])\\(s\\)");
    // "You activated Boros Charm - Choose a mode" (Forge says "activated" for spells too) -> "Boros Charm - Choose a mode"
    private static final java.util.regex.Pattern YOU_ACTIVATED = java.util.regex.Pattern.compile("^You activated (.{1,80}?) - (?=Choose|Select)");
    private static final java.util.regex.Pattern YOU_VERB = java.util.regex.Pattern.compile(
            "\\bYou (has|is|was|does|loses|gains|draws|discards|sacrifices|reveals|puts|exiles|chooses|controls|pays|mills|"
            + "searches|shuffles|returns|creates|gets|takes|deals|adds|casts|plays|attacks|blocks|wins|keeps|looks|scries|"
            + "untaps|taps|activates|assigns|skips|flips|rolls|owns|mulligans|proliferates|investigates|surveils|fights|"
            + "becomes|loses|counters|destroys|copies|cycles|explores|connives|discovers|manifests|venture|ventures|"
            + "levels|removes|unlocks|locks|receives|names|goads|prevents|distributes|accepts|declines)\\b");   // 0.3.3 (D25, D40: "You levels up", "You removes", "You unlocks")
    private static final Map<String, String> YOU_FORMS = Map.ofEntries(
            Map.entry("has", "have"), Map.entry("is", "are"), Map.entry("was", "were"), Map.entry("does", "do"),
            Map.entry("searches", "search"), Map.entry("scries", "scry"), Map.entry("venture", "venture"));

    // ---- QA4 item 5: the remaining Forge copy ("You, you have won the coin toss", "(choose 2)", "You ability", ...)
    private static final java.util.regex.Pattern YOU_COMMA_YOU = java.util.regex.Pattern.compile("\\bYou, you\\b");
    private static final java.util.regex.Pattern PORTRAIT = java.util.regex.Pattern.compile("\\s*\\(Click on the portrait\\.?\\)");
    // our own "(choose 2)" / "(choose 1 to 3)" at the end of a prompt: the decision's min/max say it, the dialog shows it
    private static final java.util.regex.Pattern CHOOSE_N = java.util.regex.Pattern.compile("\\s*\\(choose \\d+(?: to \\d+)?\\)\\s*$");
    private static final java.util.regex.Pattern YOU_NOUN = java.util.regex.Pattern.compile(
            "\\bYou(?:'s)? (ability|abilities|spell|spells|library|hand|graveyard|battlefield|commander|life total|turn's)\\b");
    private static final java.util.regex.Pattern ORDER_TRIGGERS = java.util.regex.Pattern.compile(
            "(?:Select order for|Reorder) simultaneous abilities(?: \\(first = Resolve first\\))?");   // 0.3.3 (F-28): Forge says "Reorder" when it remembers an order
    private static final java.util.regex.Pattern CLEANUP_DISCARD = java.util.regex.Pattern.compile(
            "(?:Cleanup Phase\\s*[\u00b7:\\-\u2013]?\\s*)?Select (\\d+) cards?(?:\\(s\\))? to discard to bring your hand down to the maximum of (\\d+) cards?(?:\\(s\\))?\\.?");
    private static final java.util.regex.Pattern TARGETING_BRACKET = java.util.regex.Pattern.compile("(?<=targeting )\\[([^\\[\\]]{1,80})\\]");
    // 0.3.3 (D69, CA-22: "triggers, targeting []", "targeting [] Craw Wurm"): Forge writes one bracket per part of the spell, also
    // for a part with no target. The empty ones go, and "targeting" with them when nothing is left
    private static final java.util.regex.Pattern TARGETING_EMPTY = java.util.regex.Pattern.compile("(?<=targeting )(?:\\[\\] ?)+|(?<=\\])(?: \\[\\])+");
    private static final java.util.regex.Pattern TARGETING_NOTHING = java.util.regex.Pattern.compile(",? targeting *(?=$|[.,)])");
    private static final java.util.regex.Pattern MULLIGANED = java.util.regex.Pattern.compile("\\b(has|have) mulliganed down to (\\d+) cards?\\b");
    private static final java.util.regex.Pattern LOOK_LIBRARY = java.util.regex.Pattern.compile("^Looking at cards? in (.{1,40}?)(?:'s|\u2019s)? library");
    private static final java.util.regex.Pattern TRANSFORMED_IN = java.util.regex.Pattern.compile("^Transformed cards? in (.{1,40}?)(?:'s|\u2019s)? battlefield");

    // "Harold and Bob, First Numens - Select a card to attach to." (F-25)
    private static final java.util.regex.Pattern ATTACH_TO = java.util.regex.Pattern.compile("(?m)^(.{2,80}?) - Select a card to attach to\\.");

    private static String forgeCopy(String t) {
        if (t.contains("You, you")) t = YOU_COMMA_YOU.matcher(t).replaceAll("You");
        if (t.contains("portrait")) t = PORTRAIT.matcher(t).replaceAll("");
        if (t.contains("(choose ")) t = CHOOSE_N.matcher(t).replaceAll("");
        if (t.contains("simultaneous abilities")) t = ORDER_TRIGGERS.matcher(t).replaceAll("Order your simultaneous triggers (the first one resolves first)");
        if (t.contains("to discard to bring your hand down")) {
            java.util.regex.Matcher m = CLEANUP_DISCARD.matcher(t);
            if (m.find()) t = t.substring(0, m.start()) + "Discard " + m.group(1) + ("1".equals(m.group(1)) ? " card" : " cards")
                    + " (your maximum hand size is " + m.group(2) + ")." + t.substring(m.end());
        }
        if (t.contains(" to attach to.")) t = ATTACH_TO.matcher(t).replaceAll("$1: choose what it enchants or equips");   // 0.3.3 (F-25)
        t = t.replace("Cleanup Phase", "Cleanup");
        if (t.startsWith("Move cards to top or bottom of library")) {
            t = "Top or bottom of your library" + t.substring("Move cards to top or bottom of library".length());
            t = t.replace("put on the BOTTOM", "put on the bottom");
        }
        if (t.contains("targeting [")) {
            if (t.contains("[]")) {
                t = TARGETING_EMPTY.matcher(t).replaceAll("");
                t = TARGETING_NOTHING.matcher(t).replaceAll("");
            }
            t = TARGETING_BRACKET.matcher(t).replaceAll("$1");
        }
        if (t.contains("mulliganed down to")) {
            java.util.regex.Matcher m = MULLIGANED.matcher(t);
            if (m.find()) t = t.substring(0, m.start()) + "took a mulligan (" + m.group(2) + " cards)" + t.substring(m.end());
        }
        if (t.startsWith("Looking at cards")) {
            java.util.regex.Matcher m = LOOK_LIBRARY.matcher(t);
            if (m.find()) t = "Cards from " + possessive(m.group(1)) + " library" + t.substring(m.end());
        }
        if (t.startsWith("Transformed cards")) {
            java.util.regex.Matcher m = TRANSFORMED_IN.matcher(t);
            if (m.find()) t = "Transformed on " + possessive(m.group(1)) + " battlefield" + t.substring(m.end());
        }
        if (t.contains("You")) {
            java.util.regex.Matcher m = YOU_NOUN.matcher(t);
            StringBuffer b = new StringBuffer();   // R22 artsweep: Matcher.appendReplacement(StringBuilder) is API 34 on Android
            while (m.find()) {
                int st = m.start();
                String before = t.substring(0, st).replaceAll("\\s+$", "");
                boolean sentenceStart = before.isEmpty() || before.endsWith(".") || before.endsWith(":") || before.endsWith("!")
                        || before.endsWith("?") || before.endsWith("\u00b7") || before.endsWith("-") || before.endsWith("(");
                m.appendReplacement(b, java.util.regex.Matcher.quoteReplacement((sentenceStart ? "Your " : "your ") + m.group(1)));
            }
            m.appendTail(b);
            t = b.toString();
        }
        return t;
    }

    private static String possessive(String who) {
        who = who.trim();   // 0.3.3 (CO-10: "Transformed on Your's battlefield"): Forge writes two spaces before the name
        if (who.endsWith("'")) who = who.substring(0, who.length() - 1);   // "James' battlefield"
        return who.equalsIgnoreCase("You") || who.equalsIgnoreCase("your") ? "your" : who + "'s";
    }

    private static String cleanMore(String t) {
        t = forgeCopy(t.replace("(Targeting: [[], ", "(Targeting: ["));   // 0.3.3 (D69: "(targeting [[], Denethor])")
        if (t.indexOf('[') >= 0) {
            t = BRACKETS2.matcher(t).replaceAll("$1");
            t = PHASE_TAG.matcher(t).replaceAll("");
            t = ATTACK_TAG.matcher(t).replaceAll("");
        }
        if (t.contains("(Targeting: ")) t = TARGETING.matcher(t).replaceAll("(targeting $1)").replaceAll("\\s*\\(targeting (?:\\[\\])?\\)", "");   // 0.3.3 (D69): "(targeting )"
        t = TYPE_LINE_END.matcher(t).replaceAll("");
        if (t.contains(" you control")) t = CONTROL_TWICE.matcher(t).replaceAll("you control$1");
        if (t.contains("(s)")) {
            java.util.regex.Matcher m = CARDS_S.matcher(t);
            StringBuffer b = new StringBuffer();   // R22 artsweep: Matcher.appendReplacement(StringBuilder) is API 34 on Android
            while (m.find()) m.appendReplacement(b, java.util.regex.Matcher.quoteReplacement(m.group(1) + " " + m.group(2) + ("1".equals(m.group(1)) ? "" : "s")));
            m.appendTail(b);
            t = ANY_S.matcher(b.toString()).replaceAll("$1s");
        }
        t = YOU_ACTIVATED.matcher(t).replaceFirst("$1 - ");
        if (t.contains("You ")) {
            java.util.regex.Matcher m = YOU_VERB.matcher(t);
            StringBuffer b = new StringBuffer();   // R22 artsweep: Matcher.appendReplacement(StringBuilder) is API 34 on Android
            while (m.find()) {
                String v = m.group(1);
                String base = YOU_FORMS.getOrDefault(v, v.endsWith("ies") ? v.substring(0, v.length() - 3) + "y"
                        : v.matches(".*(ches|shes|sses|xes)") ? v.substring(0, v.length() - 2)
                        : v.endsWith("s") ? v.substring(0, v.length() - 1) : v);
                m.appendReplacement(b, java.util.regex.Matcher.quoteReplacement("You " + base));
            }
            m.appendTail(b);
            t = b.toString();
        }
        if (t.contains("You's")) t = t.replace("You's", "Your");
        t = LogWords.fix(t);   // R19 rules: joined verbs after "You", a search back into the library, "the Bob's Battlefield"
        if (t.contains("You ") && t.contains("their ")) t = youTheir(t);   // R15 final-table
        return t.replaceAll(" {2,}", " ").trim();
    }

    /**
     * R15 final-table (acceptance F7): Forge's generated texts say "their" for the player who does it, so the player read
     * "You exile the top two cards of their library" (Light Up the Stage, Chandra's +1) about their own library. In a sentence
     * whose subject is You (the player's own name in Forge), "their library / graveyard / hand" is "your ..." unless the
     * sentence names another player first (target player, an opponent, each player). Card text (never starts "You exile")
     * is not touched.
     */
    private static final java.util.regex.Pattern YOU_THEIR = java.util.regex.Pattern.compile(
            "(?<=^|[.!?:;]\\s|\\s-\\s)(You [^.!?;]*?)\\btheir (library|graveyard|hand)\\b");   // "Light Up the Stage - You exile ..."
    private static final java.util.regex.Pattern OTHER_PLAYER = java.util.regex.Pattern.compile(
            "\\b(player|players|opponent|opponents|each|another|target|they|them|owner|controller)\\b", java.util.regex.Pattern.CASE_INSENSITIVE);

    static String youTheir(String t) {
        java.util.regex.Matcher m = YOU_THEIR.matcher(t);
        StringBuffer b = new StringBuffer();   // R22 artsweep: Matcher.appendReplacement(StringBuilder) is API 34 on Android
        while (m.find()) {
            String head = m.group(1);
            String rep = OTHER_PLAYER.matcher(head).find() ? m.group() : head + "your " + m.group(2);
            m.appendReplacement(b, java.util.regex.Matcher.quoteReplacement(rep));
        }
        m.appendTail(b);
        return b.toString();
    }

    /** Forge's log captions, said the way a player would (the client shows the part before ": " as a small tag). */
    private static final Map<String, String> LOG_TAGS = Map.of(
            "Add To Stack", "Stack", "Resolve Stack", "Resolved", "Zone Change", "Moved", "Game Outcome", "Result",
            "Replacement Effect", "Replaced", "Information", "Info", "Player Control", "Control", "Match Result", "Result");
    private static final java.util.regex.Pattern ZONE_MOVE = java.util.regex.Pattern.compile(
            "\\bwas put into (Graveyard|Battlefield|Hand|Library|Exile|Command|Stack|Sideboard) from (Graveyard|Battlefield|Hand|Library|Exile|Command|Stack|Sideboard)\\b");

    /**
     * One game-log line made readable (QA3 #23): "Add To Stack: You cast Shock (Targeting: [[Ashling]])" ->
     * "Stack: You cast Shock (targeting Ashling)", "Mulligan: You has kept" -> "Mulligan: You have kept",
     * "Frost Titan was put into Graveyard from Battlefield" -> "Frost Titan went from the battlefield to the graveyard".
     * The "Tag: " prefix stays (clients show it as a tag; "Mana: ..." lines keep their tag).
     */
    private static final java.util.regex.Pattern LOG_BRACKET = java.util.regex.Pattern.compile("\\[([^\\[\\]:]{1,80})\\]");

    public static String cleanLog(String line) {
        if (line == null || line.isEmpty()) return line;
        String tag = null, msg = line;
        int c = line.indexOf(": ");
        if (c > 0 && c <= 24) {
            tag = line.substring(0, c);
            msg = line.substring(c + 2);
            tag = LOG_TAGS.getOrDefault(tag, tag);
        }
        java.util.regex.Matcher m = ZONE_MOVE.matcher(msg);
        if (m.find()) msg = m.replaceFirst("went from the " + zoneWord(m.group(2)) + " to the " + zoneWord(m.group(1)));
        msg = cleanText(LogWords.log(msg), null);   // 0.3.3: D25, D28, D39, D42, D52
        if (msg.isBlank()) return "";   // 0.3.3 (D16: an empty "Combat:" line)
        // QA4 item 5: "Brannoc cast Into the Roil targeting [Llanowar Elves]" -> plain names in the log
        boolean sandbox = msg.startsWith("[Sandbox] ");   // R10 goldfish: keep the "[Sandbox]" tag of practice tools
        if (sandbox) msg = msg.substring(10);
        if (msg.indexOf('[') >= 0) msg = LOG_BRACKET.matcher(msg).replaceAll("$1");
        if (sandbox) msg = "[Sandbox] " + msg;
        // "Mana: Paradise Druid picked {G}" -> "Paradise Druid made {G}"
        if (msg.contains(" picked {")) msg = msg.replace(" picked {", " made {");
        return tag == null ? msg : tag + ": " + msg;
    }

    private static String zoneWord(String z) {
        return z.equals("Command") ? "command zone" : z.toLowerCase();
    }

    /** Convenience: exactly one option. */
    public int askOne(String kind, String prompt, Options options) {
        return ask(kind, prompt, options, 1, 1, false).get(0);
    }

    static String validate(JsonObject reply, int n, int min, int max) {
        List<Integer> ids;
        try {
            ids = chosen(reply);
        } catch (RuntimeException e) {
            return "reply needs \"choose\": an option id or a list of ids";
        }
        Set<Integer> unique = new HashSet<>(ids);
        if (unique.size() != ids.size()) return "the same option was chosen twice";
        for (int id : ids) {
            if (id < 0 || id >= n) return "no option with id " + id;
        }
        if (ids.size() < min || ids.size() > max) {
            return "choose between " + min + " and " + max + " options (got " + ids.size() + ")";
        }
        return null;
    }

    private static int seqOf(JsonObject reply) {
        try { return reply.get("seq").getAsInt(); } catch (RuntimeException e) { return -1; }
    }

    static List<Integer> chosen(JsonObject reply) {
        JsonElement c = reply.get("choose");
        List<Integer> ids = new ArrayList<>();
        if (c.isJsonArray()) {
            for (JsonElement e : c.getAsJsonArray()) ids.add(strictInt(e));   // R15 boards-b
        } else {
            ids.add(strictInt(c));
        }
        return ids;
    }

    /**
     * R15 boards-b: a whole number in int range from a reply (a JSON number or a numeric string), else an exception (the
     * caller answers with an error). Gson's getAsInt silently wraps or truncates: 4294967297 -> 1, 10000000000 ->
     * 1410065408, 1.5 -> 1, so a typed X of 4294967297 was taken as X = 1 and a choose id of 4294967296 as option 0.
     */
    static int strictInt(JsonElement e) {
        if (e == null || !e.isJsonPrimitive() || e.getAsJsonPrimitive().isBoolean()) throw new IllegalArgumentException("not a number: " + e);
        try {
            return new java.math.BigDecimal(e.getAsString().trim()).intValueExact();
        } catch (ArithmeticException | NumberFormatException x) {
            throw new IllegalArgumentException("not a whole number between " + Integer.MIN_VALUE + " and " + Integer.MAX_VALUE + ": " + e);
        }
    }

    private static List<Integer> defaults(int min) {
        List<Integer> ids = new ArrayList<>();
        for (int i = 0; i < min; i++) ids.add(i);
        return ids;
    }

    /**
     * 0.3.3 (J-2): before anybody gets priority (PhaseHandler.beforePriority, the game's thread): a player who conceded or left while
     * somebody else was asked, or an AI was thinking, is out now, not at their own next question, turns later. Only here: in the
     * middle of an effect that goes through the players nobody may drop out, except the one it asks.
     * Several at once: who said it before whose connection was lost, then by seat (the first out can end the game, and the next one
     * would have won it). Once the game is over nobody's connection is looked at: they are not out.
     */
    static void takeOut(List<Decider> seats) {
        for (Decider d : seats) d.takeOut(false);
        for (Decider d : seats) if (!d.hasConceded()) d.takeOut(true);
    }

    static final java.util.Comparator<Decider> BY_SEAT = java.util.Comparator.comparingInt(d -> d.player == null ? Integer.MAX_VALUE : d.player.getId());

    /** Takes this player out if they conceded, or are gone for good (goneToo), and nobody has read it yet. */
    private void takeOut(boolean goneToo) {
        if (game == null || player == null || watch != null || game.getAge() == forge.game.GameStage.GameOver) return;
        JsonObject m = goneToo ? disconnected ? Channel.gone() : channel.takeConcede() : channel.takeSaid();
        if (m == null || hasConceded() || game.getAge() == forge.game.GameStage.GameOver) return;
        if (m.has("gone")) disconnected = true;
        concede(m.has("gone") ? "Client disconnected" : "Client conceded", shownTurn(m));
    }

    /**
     * 0.3.3 (J-1): this player gives up at their own question, and that ends the game. Who conceded while they were being asked is out
     * first: you conceded, your friend's connection was lost for good, and My stats filed a win for you. When the game goes on it is
     * left to takeOut(seats), at a safe moment. Calls no other seat's othersFirst(), so two seats can't call each other for ever.
     */
    private void othersFirst() {
        if (game == null || player == null || hasConceded() || game.getAge() == forge.game.GameStage.GameOver) return;
        Set<Integer> teams = new HashSet<>();
        for (Player p : game.getPlayers()) if (!p.hasLost() && !player.getSharedTeam().contains(p)) teams.add(p.getTeam());
        if (teams.size() > 1) return;   // others play on
        List<Decider> others = otherSeats();
        others.sort(BY_SEAT);
        for (Decider d : others) d.takeOut(false);
    }

    /** 0.3.3 (J-1): the app ends this game because this player left it: they (and a team that wins and loses together) have lost. */
    void outBeforeTheEnd(Game g) {
        if (game != g || player == null || watch != null || player.hasLost()) return;
        conceded = true;
        if (concededTurn == 0) concededTurn = g.getPhaseHandler().getTurn();
        for (Player p : player.getSharedTeam()) if (!p.hasLost()) p.concede();
    }

    /** The turn the table showed when this player conceded, 0 = not said. */
    private static int shownTurn(JsonObject m) {
        try { return m.has("turn") && m.get("turn").isJsonPrimitive() ? m.get("turn").getAsInt() : 0; } catch (RuntimeException e) { return 0; }
    }

    private void concede(String why, int shownTurn) {
        if (conceded) return;
        conceded = true;
        if (game != null && game.getAge() == forge.game.GameStage.GameOver) return;   // 0.3.3 (J-1): the result stands, a winner stays one
        // 2026-12-18 final QA (8): the turn it happened on; Forge applies a concession made during another player's turn
        // later, so the game-over list used to file it under the conceding player's next turn
        try { if (game != null) concededTurn = game.getPhaseHandler().getTurn(); } catch (RuntimeException e) { /* no turn yet */ }
        if (shownTurn > 0 && shownTurn <= concededTurn) concededTurn = shownTurn;   // w10: the table's turn (1..now)
        note("concede", why);
        onConcede.run();
        // 0.3.3 (E-1): nobody's Undo, and no cancelled cast, may go back to when this player was still in the game
        UndoSupport.barrier(game, "A player left the game");
        // 0.3.3 (J-18): whoever comes back after their time ran out gets this board, not the one from before
        if (disconnected) pushState("PlayerOut");
    }

    // ------------------------------------------------------------------ notifications

    private volatile boolean finished = false;   // 0.3.3 (E-1): the result went out, nothing may follow it

    /** Everything this seat sends goes through here. */
    private void push(JsonObject msg) { if (!finished) channel.send(msg); }

    /**
     * 0.3.3 (E-1): the result, the last this seat hears of the game. busy: the game's thread was left behind and still runs; what
     * it does from now on is not told (an update would take the end screen away, or land in the next game), and it may be changing
     * cards right now, so no board is built here.
     */
    void finish(JsonObject result, boolean busy) {
        synchronized (out) {
            try {
                if (!busy) flushPendingLocked(null);
                else if (result.has("state")) flushPendingLocked(result.getAsJsonObject("state"));
            } catch (RuntimeException x) { System.err.println("[game] held-back updates dropped: " + x); }
            try { channel.send(result); } finally { finished = true; }
        }
    }

    /** Tell the client something without asking (no reply expected). Held-back updates are sent first (Round 6). */
    public synchronized void send(JsonObject msg) {
        // Round 10: cards shown to this player (a reveal) are information: no undo back past it
        if (msg.has("type") && "reveal".equals(msg.get("type").getAsString())) UndoSupport.barrier(game, "Information revealed");
        synchronized (out) {
            flushPendingLocked(null);
            push(msg);
        }
    }

    /**
     * Round 6 (e): why the table passed priority without asking, for the client's log. Light: no state, and only when the
     * reason, turn or step changed since the last one (an AI turn can auto-pass dozens of times for the same reason).
     *   {"type":"autoPassed","reason":"Nothing you can do","turn":12,"phase":"MAIN1","count":37}
     * Optional message: clients that don't know it ignore it (see PROTOCOL.md).
     */
    public void autoPassed(String reason) {
        payOwedPause();   // Round 8: the game goes on without asking this seat: let the opponent's last action show first
        if (reason == null || game == null) return;
        int turn = game.getPhaseHandler().getTurn();
        String phase = String.valueOf(game.getPhaseHandler().getPhase());
        String key = turn + "|" + phase + "|" + reason;
        if (key.equals(lastAutoPassKey)) return;
        lastAutoPassKey = key;
        JsonObject msg = new JsonObject();
        msg.addProperty("type", "autoPassed");
        msg.addProperty("reason", reason);
        msg.addProperty("turn", turn);
        msg.addProperty("phase", phase);
        msg.addProperty("count", autoPassCount);
        synchronized (out) {
            if (pending.isEmpty()) push(msg);
            else pending.add(msg);  // keeps its place after the held-back updates (it gets no state)
        }
    }

    private String lastAutoPassKey;

    /**
     * R14 engine: "End my turn automatically when I have nothing to play" passed this player's turn. Once a turn, a calm
     * caption for the client: {"type":"autoPassed","reason":"Nothing to play: turn passed","idle":true,"turn":3,...}.
     */
    public void idleTurnPassed() {
        payOwedPause();   // as autoPassed(): let the opponent's last action show first
        if (game == null) return;
        int turn = game.getPhaseHandler().getTurn();
        if (turn == lastIdleTurn) return;
        lastIdleTurn = turn;
        idleTurnsPassed++;
        JsonObject msg = new JsonObject();
        msg.addProperty("type", "autoPassed");
        msg.addProperty("reason", SmartStops.IDLE_TURN_PASSED);
        msg.addProperty("idle", true);
        msg.addProperty("turn", turn);
        msg.addProperty("phase", String.valueOf(game.getPhaseHandler().getPhase()));
        msg.addProperty("count", autoPassCount);
        synchronized (out) {
            if (pending.isEmpty()) push(msg);
            else pending.add(msg);
        }
    }

    private int lastIdleTurn = -1;
    /** R14 engine: turns passed by "End my turn automatically" (tests read it). */
    public volatile int idleTurnsPassed = 0;

    /** "autoDecided" = Forge's AI answered a question for this player (a gap in the bridge). Also used for small notes. */
    public void note(String type, String text) {
        // 0.3.3 (D44): coin flips are told together
        CoinFlips.Flip f = flipping;
        if (f != null && "message".equals(type)) {
            if (!flips.fits(f)) tellFlips();
            flips.add(f, text);
            return;
        }
        tellFlips();
        say(type, text);
    }

    /** 0.3.3 (D44): the coin flip whose result Forge is telling right now (BridgeController.notifyOfValue), or null. */
    volatile CoinFlips.Flip flipping = null;
    final CoinFlips flips = new CoinFlips();
    /** While "call the flip" is asked: the earlier flips are in the question, not told yet. */
    volatile boolean callingFlip = false;

    void tellFlips() {
        String t = flips.take();
        if (t != null) say("message", t);
    }

    private void say(String type, String text) {
        JsonObject msg = new JsonObject();
        msg.addProperty("type", type);
        text = SmartStops.cap(text);  // Round 6: everything the player reads starts with a capital
        msg.addProperty("text", text);
        if (type.equals("error")) msg.addProperty("error", text);  // errors always carry "error" (see PROTOCOL.md)
        send(msg);
    }

    public void autoDecided(String what, String detail) {
        JsonObject msg = new JsonObject();
        msg.addProperty("type", "autoDecided");
        msg.addProperty("decision", what);
        msg.addProperty("detail", SmartStops.cap(detail));
        send(msg);
    }

    /** 0.3.3 (F-10): what another player chose, where Forge's script doesn't announce it and it isn't secret (ChoiceWords.chose). */
    private void tellChoice(forge.game.event.GameEventCardModeChosen e) {
        try {
            if (e.player() == null || e.player().getId() == player.getId()) return;
            String oracle = null;
            for (forge.game.card.Card c : game.getCardsInGame()) if (c.getName().equals(e.cardName())) { oracle = c.getOracleText(); break; }
            if (oracle == null) {
                var pc = forge.StaticData.instance().getCommonCards().getCard(e.cardName());
                if (pc == null) pc = forge.StaticData.instance().getVariantCards().getCard(e.cardName());   // schemes, planes
                if (pc != null) oracle = pc.getRules().getOracleText();
            }
            String t = ChoiceWords.chose(e.player().getName(), e.cardName(), cleanText(e.mode(), null), oracle);
            if (t != null) note("message", t);
        } catch (RuntimeException x) {
            // only news
        }
    }

    /** Push a fresh view when something visible happens (turn, phase, spell, combat, life). */
    @Subscribe
    public void onGameEvent(GameEvent event) {
        if (player == null || finished) return;
        if (event instanceof GameEventSpellResolved || event instanceof GameEventTurnPhase || event instanceof GameEventGameOutcome) tellFlips();   // 0.3.3 (D44)
        try {
            loop.onEvent(event, game, player);   // R26 loops: resolutions counted; a running loop stops on an opponent's spell / game end
            cycle.onEvent(event, game, player);   // 0.3.3: the same for a repeating combo
            same.onEvent(game);
        } catch (RuntimeException e) {
            // only a convenience
        }
        if (event instanceof forge.game.event.GameEventCardModeChosen e && !e.log() && !e.random()) tellChoice(e);   // 0.3.3 (F-10)
        if (watch != null) watch.gate(this, game);   // R18 watch: Pause / Leave (game thread)
        else if (pause != null) pause.gate(this, game);   // R19 pause: Pause / Play in a normal game (game thread)
        undoBarriers(event);   // Round 10: what makes an undo unfair from here on (UndoSupport)
        if (event instanceof GameEventTurnBegan tb && tb.turnOwner() != null && tb.turnOwner().getId() == player.getId()) {
            turnsTaken++;
        }
        // Simple updates (just "event" + state + log) and detailed ones for animations (see ViewJson.eventDetails).
        JsonObject details = ViewJson.eventDetails(game, event, player.getView());
        // Round 8 pacing: how long a person needs to see this opponent action (0 = none; see presentationMs). The pause
        // owed for the PREVIOUS action is paid first, so each action stays on screen before the next one shows.
        // Round 9: plus a short beat when this action is of another kind than the previous one (cast -> resolve ...).
        int present = presentationMs(event, details);
        if (event instanceof GameEventGameOutcome) cancelOwedPause();
        else if (present > 0) payOwedPause(beatBefore(presentKind));
        else if (event instanceof GameEventTurnBegan || event instanceof GameEventTurnPhase) payOwedPause();
        if (details != null || event instanceof GameEventTurnBegan || event instanceof GameEventTurnPhase
                || event instanceof GameEventSpellResolved
                || event instanceof GameEventBlockersDeclared
                || event instanceof GameEventCombatEnded || event instanceof GameEventPlayerLivesChanged
                || event instanceof GameEventGameOutcome) {
            JsonObject msg = new JsonObject();
            msg.addProperty("type", "update");
            msg.addProperty("event", event.getClass().getSimpleName().replace("GameEvent", ""));
            // R15 final-table (acceptance F3): the turn the event happened in. With one state per batch (R15 wire) an update
            // can travel without a state, or with a later one (the next turn's), so the client files it by this, not the state
            if (game != null) msg.addProperty("turn", game.getPhaseHandler().getTurn());
            if (details != null) for (var e : details.entrySet()) msg.add(e.getKey(), e.getValue());
            long pace = present > 0 ? owe(present, msg.get("event").getAsString()) : 0;
            long now = System.currentTimeMillis();
            synchronized (out) {
                addLogLocked(msg);
                pending.add(msg);
                // Round 6 (b): one game view per COALESCE_MS during a burst; at once before a pause and at game end.
                // Round 8: a paced action is sent at once, so the client shows it while the pause runs.
                if (COALESCE_MS <= 0 || pace > 0 || event instanceof GameEventGameOutcome || now - lastStateAt >= coalesceMs()) {
                    flushPendingLocked(null);
                }
            }
        } else if (COALESCE_MS > 0) {
            // Forge fires many other events (stats, zones, mana...): each is a chance to send held-back updates once
            // the window has passed, on the game thread, so a quiet spell after a burst doesn't leave the board stale
            synchronized (out) {
                if (!pending.isEmpty() && System.currentTimeMillis() - lastStateAt >= coalesceMs()) flushPendingLocked(null);
            }
        }
        if (watch != null) watch.onEvent(this, game, event);   // R18 watch: what the watched AI decided (a caption)
        if (event instanceof GameEventSpellResolved sr && !myTargeted.isEmpty()) targetedResolved(sr);   // R14 engine
        if (event instanceof forge.game.event.GameEventCardChangeZone cz) takenFromLibrary(cz);   // 0.3.3 (F-8)
        // Multiplayer: tell this seat when someone is knocked out (Forge decides; we only report it).
        if (game != null) {
            for (Player p : game.getRegisteredPlayers()) {
                if (p.hasLost() && eliminatedSent.add(p.getName())) {
                    JsonObject msg = new JsonObject();
                    msg.addProperty("type", "update");
                    msg.addProperty("event", "PlayerEliminated");
                    msg.addProperty("turn", game.getPhaseHandler().getTurn());   // R15 final-table: as every update
                    msg.addProperty("player", p.getName());
                    msg.addProperty("reason", ViewJson.lossReason(p));
                    synchronized (out) {
                        addLogLocked(msg);
                        pending.add(msg);
                        flushPendingLocked(null);
                    }
                }
            }
        }
    }

    private final java.util.Set<String> eliminatedSent = new java.util.HashSet<>();

    /**
     * R14 engine safety net (owner: Reconstruct History "returned nothing"): this seat's targeted spells and abilities,
     * by spell ability id -> {name, targets chosen}. When one resolves without effect (fizzled: no legal targets left) or
     * with no target chosen at all (every "up to one" slot skipped), the player is told: a "notice" plus a log line, so a
     * silent nothing never happens.
     */
    private final Map<Integer, Object[]> myTargeted = new java.util.concurrent.ConcurrentHashMap<>();

    /** R14 engine: called after this seat cast or activated something (targets are chosen by then). */
    public void rememberTargets(forge.game.spellability.SpellAbility sa) {
        try {
            // 0.3.3 (D78): an activated ability goes on the stack as a copy, and the one played loses its targets (MagicStack.add),
            // so nothing was ever said about an ability
            if (!sa.isSpell() && game != null) for (forge.game.spellability.SpellAbilityStackInstance si : game.getStack())
                if (si.getSpellAbility() != null && si.getSpellAbility().getOriginalAbility() == sa) { sa = si.getSpellAbility(); break; }
            int parts = 0, chosen = 0;
            for (forge.game.spellability.SpellAbility s = sa; s != null; s = s.getSubAbility()) {
                if (!s.usesTargeting()) continue;
                parts++;
                if (s.getTargets() != null) chosen += s.getTargets().size();
            }
            if (parts == 0) return;
            if (myTargeted.size() > 200) myTargeted.clear();
            String name = sa.getHostCard() == null ? "Your spell" : sa.getHostCard().getName();
            // 0.3.3 (D86, D78): a bestowed or mutating creature still enters without its target; an Equipment just isn't attached
            forge.game.card.Card on = sa.isEquip() ? sa.getTargetCard() : null;
            boolean enters = sa.isBestow() || sa.isMutate();
            myTargeted.put(sa.getId(), new Object[] { name, chosen, sa.isSpell(), on == null ? null : on.getName(), enters });
        } catch (RuntimeException e) {
            // only a hint
        }
    }

    private void targetedResolved(GameEventSpellResolved e) {
        if (e.spell() == null) return;
        Object[] t = myTargeted.remove(e.spell().getId());
        if (t == null) return;
        String name = (String) t[0];
        int chosen = (Integer) t[1];
        String what = Boolean.TRUE.equals(t[2]) ? "spell" : "ability";
        if (e.hasFizzled() && Boolean.TRUE.equals(t[4]) && onBattlefield(e.spell().getHostCard()))
            note("notice", name + ": its target is no longer legal, so it entered as a creature");
        else if (e.hasFizzled() && t[3] != null) note("notice", name + " wasn't attached: " + t[3] + " is no longer a legal target");
        else if (e.hasFizzled()) note("notice", name + ": its targets are no longer legal, so the " + what + " did nothing");
        else if (chosen == 0) note("notice", name + " resolved with no targets chosen (every \"up to\" target was skipped)");
    }

    /**
     * 0.3.3 (F-8: Bribery took a card from your library and nothing named it): said to the player whose library it was. Only
     * for a card that went onto the battlefield face up, where everyone can see it.
     */
    private void takenFromLibrary(forge.game.event.GameEventCardChangeZone e) {
        if (player == null || e.card() == null || e.from() == null || e.to() == null || e.from().player() == null || e.to().player() == null) return;
        if (e.from().zoneType() != forge.game.zone.ZoneType.Library || e.to().zoneType() != forge.game.zone.ZoneType.Battlefield) return;
        if (e.from().player().getId() != player.getId() || e.to().player().getId() == player.getId() || e.card().isFaceDown()) return;
        note("message", e.to().player().getName() + " put " + e.card().getName() + " from your library onto the battlefield");
    }

    private boolean onBattlefield(forge.game.card.CardView v) {
        forge.game.card.Card c = v == null || game == null ? null : game.findById(v.getId());
        return c != null && c.isInPlay();
    }

    /** True between Forge's "undo restore started" and "restored" events: events fired by the restore itself. */
    private boolean restoring = false;

    /**
     * Round 10 (owner: "never allow undo after hidden information was revealed or after another player acted"): on top of
     * Forge's own barriers (new step, draw, mill, randomness, scry/surveil/reveal, an opponent acting), nothing before
     * these moments can be undone: another player gets priority (the AI may have learned something from your play),
     * something on the stack resolves, or a card leaves a library (it may have been seen).
     */
    private void undoBarriers(GameEvent event) {
        if (event instanceof forge.game.event.GameEventSnapshotRestored r) { restoring = r.start(); return; }
        if (restoring || game == null) return;
        if (event instanceof forge.game.event.GameEventPlayerPriority e) {
            // only a player whose actions are NOT the ones on the undo history (another bridge seat or an AI) counts
            Player who = e.priority() == null ? null : game.getPlayer(e.priority());
            if (who != null && !game.getUndoManager().isOwner(who)) UndoSupport.barrier(game, "Another player had priority");
        } else if (event instanceof GameEventSpellResolved) {
            UndoSupport.barrier(game, "Something on the stack resolved");
        } else if (event instanceof forge.game.event.GameEventCardChangeZone e && e.from() != null
                && e.from().zoneType() == forge.game.zone.ZoneType.Library) {
            UndoSupport.barrier(game, "A card left a library");
        }
    }

    /** Adds "state" (built now) and "log" to a decision; held-back updates are sent first with the same state. Hold 'out'. */
    private void addStateAndLog(JsonObject msg) {
        if (game == null || player == null) return;
        JsonObject state = ViewJson.view(game, player);
        SandboxSupport.decorate(game, player, state);   // R10 goldfish: state.practice (practice games only)
        HouseRules.decorate(game, state);   // 2026-12-17: state.houseRules (the table's "House rules" chip)
        if (watch != null) watch.decorate(game, player, state);   // R18 watch: state.watch (+ every hand with Show all hands)
        if (pause != null) pause.decorate(state);   // R19 pause: state.pause while paused
        if (packStack) StackPack.pack(state);   // 0.3.3 (A143)
        flushPendingLocked(state);
        msg.add("state", state);
        addLogLocked(msg);
    }

    /** New game-log lines since the last message. Hold 'out' (it keeps logSent in send order). */
    private void addLogLocked(JsonObject msg) {
        if (game == null) return;
        // log was rolled back (undo): the client keeps the lines it has; only lines written after the restore are new
        if (ViewJson.logSize(game) < logSent) logSent = ViewJson.logSize(game);
        msg.add("log", ViewJson.newLog(game, logSent));
        logSent = ViewJson.logSize(game);
    }

    // ------------------------------------------------------------------ Round 6 performance

    /**
     * (b) Coalesced updates. Before, every visible event built the whole view (~37 KB on a big board) on Forge's game
     * thread and sent it. Now each event's message (event, animation details, log) is queued at once, and the view is
     * built at most once per COALESCE_MS during a burst and attached to every queued update. Always sent at once: before
     * any decision to this seat (same fresh state as the decision), before an AI-pace pause, at game end, when a player
     * is knocked out, before any other message to this seat, and before another bridge seat of the game is asked.
     * The view is still built on the game thread: Forge's Card/Player objects are not safe to read from another thread
     * (some getters fill caches), so nothing is serialised elsewhere. Message format unchanged: every update still has
     * its own event, details, log and a state (possibly a few ms newer than the event). -Dmtgar.coalesceMs=0 = old way.
     */
    static final long COALESCE_MS = Long.getLong("mtgar.coalesceMs", 80L);
    /** R26 loops: while a loop repeats for the player, one board update per LOOP_COALESCE_MS (not one per drain). */
    static final long LOOP_COALESCE_MS = 400L;
    /**
     * 0.3.3 (GitHub issue 6: 6,144 tokens): a view of a huge board takes far longer than 80 ms to build, send and draw, so a
     * burst waits VIEW_REST times as long as its last view took. Tokens that enter together show when all are there.
     */
    static final int VIEW_REST = 6;
    static final long MAX_REST_MS = 1500;   // an old board never stays longer than this while something happens
    private long lastViewMs = 0;
    private boolean batchHeld = false;   // updates wait for tokens that enter together: shown as soon as all are there
    private long coalesceMs() {
        if (game != null && game.getAction().isEnteringTogether()) { batchHeld = true; return Long.MAX_VALUE; }
        if (batchHeld) return 0;
        // 0.3.3 (G-17: 300 rounds of Kiki-Jiki took over a minute): the combo repeat too, it built the whole board 12 times a second
        long usual = loop.running() || cycle.running() || same.running() ? Math.max(COALESCE_MS, LOOP_COALESCE_MS) : COALESCE_MS;
        return COALESCE_MS <= 0 ? usual : Math.max(usual, Math.min(MAX_REST_MS, lastViewMs * VIEW_REST));
    }
    /** Guards pending, logSent, lastStateAt and the order of everything this seat sends. Never held while waiting. */
    private final Object out = new Object();
    private final List<JsonObject> pending = new ArrayList<>();
    private long lastStateAt = 0;

    /** Send the held-back messages; updates get 'state' (built now if null). Hold 'out'. */
    private void flushPendingLocked(JsonObject state) {
        if (pending.isEmpty() || game == null || player == null || finished) return;
        if (state == null) {
            long began = System.nanoTime();
            state = ViewJson.view(game, player);
            lastViewMs = (System.nanoTime() - began) / 1_000_000;
            SandboxSupport.decorate(game, player, state);   // R10 goldfish
            HouseRules.decorate(game, state);   // 2026-12-17
            if (watch != null) watch.decorate(game, player, state);   // R18 watch
            if (pause != null) pause.decorate(state);   // R19 pause
            if (packStack) StackPack.pack(state);   // 0.3.3 (A143)
        }
        lastStateAt = System.currentTimeMillis();
        batchHeld = false;
        for (int i = 0; i < pending.size(); i++) {
            JsonObject m = pending.get(i);
            // R15 wire (perf P1, boards-b P-2): the state goes on the LAST update of each run of updates only; the ones
            // before it in the same run (same state) keep their event, details and log. A message that is not an update
            // (autoPassed, notice...) ends a run, so the update before it carries the state (the table draws what it has
            // queued before any other message). Every update without a state is followed at once by one with it.
            if (isUpdate(m) && (!ONE_STATE_PER_BATCH || i == pending.size() - 1 || !isUpdate(pending.get(i + 1)))) m.add("state", state);
            push(m);
        }
        pending.clear();
    }

    /**
     * R15 wire: attach the state only to the last update of a coalesced run (default). -Dmtgar.oneStatePerBatch=false =
     * the old way, every update carries the (same) full state. Measured in docs/QA-R14/review-wire.md.
     */
    static final boolean ONE_STATE_PER_BATCH = !"false".equals(System.getProperty("mtgar.oneStatePerBatch"));

    private static boolean isUpdate(JsonObject m) {
        return m.has("type") && m.get("type").isJsonPrimitive() && "update".equals(m.get("type").getAsString());
    }

    /** Send this seat's held-back updates now (another seat of the same game is about to be asked). */
    void flushPending() {
        synchronized (out) { flushPendingLocked(null); }
    }

    /** R18 watch: send a fresh state now (game thread), as an update with this event name (e.g. "WatchSettings"). */
    void pushState(String event) {
        if (game == null || player == null) return;
        JsonObject msg = new JsonObject();
        msg.addProperty("type", "update");
        msg.addProperty("event", event);
        msg.addProperty("turn", game.getPhaseHandler().getTurn());
        synchronized (out) {
            addLogLocked(msg);
            pending.add(msg);
            flushPendingLocked(null);
        }
    }

    /**
     * R19 pause: a light message (no state) sent at once from any thread, e.g. {"type":"pause",...} from the settings
     * thread. Held-back updates are NOT flushed here (that builds a view: game thread only); they follow at the next flush.
     */
    void sendLight(JsonObject msg) {
        synchronized (out) { push(msg); }
    }

    /** R19 pause: the game was held for ms: a presentation pause owed (and the beat after it) moves later by that much. */
    void shiftPace(long heldFrom, long ms) {
        if (ms <= 0) return;
        if (owedMs > 0 && owedAt + owedMs > heldFrom) owedAt += ms;   // only what was still running when the hold began
        if (paceEndAt > heldFrom) paceEndAt += ms;
    }

    private void flushOtherSeats() {
        if (game == null) return;
        for (Decider d : otherSeats()) d.flushPending();
    }

    private List<Decider> otherSeats() {
        List<Decider> others = new ArrayList<>();
        synchronized (BY_CHANNEL) {
            for (java.lang.ref.WeakReference<Decider> r : BY_CHANNEL.values()) { Decider d = r.get(); if (d != null && d != this && d.game == game) others.add(d); }
        }
        return others;
    }

    // ------------------------------------------------------------------ Round 8/9: opponent pacing

    /**
     * Round 8 (owner: "the AI decides fast, but attacking, targeting and the stack resolving move way too fast for me to
     * process"); Round 9 longer times (owner: "their thinking can be fast, but their actual movement... it can take 5 or
     * 10 seconds. Playing a land doesn't need to take 5 or 10 seconds"). The AI still THINKS at full speed; only the
     * visible EXECUTION of opponent actions is paced, on the game thread, with a pause per action long enough to follow
     * it (Normal pace, ms; the PACE_* constants below):
     *   land played 700; spell cast 1800 (creature spell 1500); spell or ability with targets 2800 (the arrow is on
     *   screen during the pause); activated ability without targets 1500; trigger put on the stack 1300; stack item
     *   resolved 1000, or 600 after a targeted one (R19 pause; sent after the effect, so exile / destroy / the new permanent
     *   is visible; no beat before it); attackers declared
     *   3000 (+350 per attacker past the first, max 5000); blockers declared 2500 (only when something blocks, also an
     *   AI blocking YOUR attack); combat damage 1800 (once per damage step; on your own turn only when an opponent
     *   blocked); plus a 400 beat between two consecutive actions of different kinds.
     * Only for actions by another player (never your own), times the client's "Opponent pace" (SmartStops.paceFactor:
     * Fast 0.5 / Normal 1 / Relaxed 1.6), at most PACE_CAP_MS x the factor per turn (40 s at Normal).
     * No pause: smart stops off (tests, old clients), Instant animations ("animSpeed":0), Resolve all, End turn pressed this turn,
     * a card you always let resolve, mulligans and turn 0, game over, a disconnected seat. Out of the game (watching the
     * AIs finish): a short pause (SPECTATOR_FACTOR).
     *
     * How the pause runs (so it never delays a question to you): the action is sent at once (held-back updates flushed
     * first, so it is on screen), and the pause is OWED. It is paid when the game would go on without asking you: at your
     * next automatic pass of priority (autoPassed), before the next paced action, or at a new step / turn. Time the AI
     * spent thinking meanwhile counts toward it. If you are asked anything first (askRaw), the owed pause is dropped: the
     * question itself shows the action and waits for you. Several bridge seats in one game owing the same pause wait once
     * (each waits only for what is left of it; the beat is measured from the end of the previous pause the same way).
     */
    static final int PACE_LAND = 700, PACE_CAST = 1800, PACE_CREATURE = 1500, PACE_TARGETED = 2800, PACE_ABILITY = 1500,
            PACE_TRIGGER = 1300, PACE_RESOLVE = 1000, PACE_ATTACK = 3000, PACE_ATTACK_EACH = 350, PACE_ATTACK_MAX = 5000,
            PACE_BLOCK = 2500, PACE_DAMAGE = 1800, PACE_BEAT = 400;
    /**
     * R19 pause (fix #13, owner: "as soon as the damage/effect is done, the arrow disappears and the game continues"): an
     * opponent's spell or ability resolving was held 400 ms (the beat, with its finished effect already on screen and its
     * arrow still up) and then 1500 ms more: ~1.9 s after the damage before anything moved. Now no beat before a
     * resolution (the cast's own pause already separated it), 1000 ms to see the result, and 600 ms when its targets were
     * already shown with an arrow for PACE_TARGETED (the arrow told the story; the result only needs a glance).
     */
    static final int PACE_RESOLVE_SHOWN = 600;
    /** R19 pause: ids of opponents' targeted spells / abilities shown with their arrow (PACE_TARGETED), until they resolve. */
    private final Set<Integer> shownTargeted = new HashSet<>();

    /** Normal-pace pause for n attackers declared (n >= 1). */
    static int attackPauseMs(int n) {
        return Math.min(PACE_ATTACK_MAX, PACE_ATTACK + PACE_ATTACK_EACH * Math.max(0, n - 1));
    }

    /** Normal-pace pause for a spell or ability put on the stack (not a trigger). */
    static int castPauseMs(boolean targets, boolean spell, boolean creature) {
        if (targets) return PACE_TARGETED;
        if (!spell) return PACE_ABILITY;
        return creature ? PACE_CREATURE : PACE_CAST;
    }

    /** Most presentation pause per turn (ms) at this pace factor. */
    static long turnCapMs(double factor) {
        return Math.round(PACE_CAP_MS * factor);
    }

    static final long PACE_CAP_MS = Long.getLong("mtgar.paceCapMs", 40000L);
    static final double SPECTATOR_FACTOR = 0.3;
    static final boolean PACE_LOG = Boolean.getBoolean("mtgar.paceLog");
    private int paceTurn = -1;
    private long pacedThisTurn = 0;
    private long owedMs = 0, owedAt = 0;
    private String owedWhat = "";
    private String damagePacedAt = "";
    /** Round 9: kind of the paced action just seen (land, cast, ability, trigger, resolve, attack, block, damage). */
    private String presentKind = "", lastKind = "";
    private int lastKindTurn = -1;
    /** Round 9: when the last owed pause ends (or ended): the beat before an action of another kind counts from here. */
    private long paceEndAt = 0;
    /** Round 9: turn|phase where an opponent blocked: combat damage on your own turn is then paced too. */
    private String oppBlockedAt = "";
    private boolean disconnected = false;
    /** Presentation pause actually waited this game (ms), and how many pauses: for measuring (PerfHarness). */
    public volatile long pacedTotalMs = 0;
    public volatile int pauses = 0;
    /** The client's animation speed is "Instant" (optional "animSpeed":0 in a reply or its smartStops): no pause. */
    private volatile boolean instantAnimations = false;

    /** 0.3.3 (A143): this client reads a packed stack ("packStack":true in a reply or its smartStops; see StackPack). */
    private volatile boolean packStack = false;

    private void readAnimSpeed(JsonObject o) {
        if (o != null && o.has("packStack") && o.get("packStack").isJsonPrimitive()) packStack = o.get("packStack").getAsBoolean();
        if (o == null || !o.has("animSpeed") || !o.get("animSpeed").isJsonPrimitive()) return;
        try {
            instantAnimations = o.get("animSpeed").getAsDouble() <= 0;
        } catch (RuntimeException e) {
            // not a number: keep the current setting
        }
    }

    /** Multiplier for this seat's presentation pauses right now (0 = no pause). */
    private double paceFactor() {
        if (game == null || player == null || disconnected || instantAnimations || game.isGameOver()) return 0;
        var ph = game.getPhaseHandler();
        if (ph.getTurn() < 1 || ph.getPhase() == null) return 0;  // mulligans and the opening
        if (watch != null) return watch.factor();   // R18 watch: the viewer's speed (Slow / Normal / Fast), every player paced
        double f = stops.paceFactor();
        if (f <= 0) return 0;
        if (hasConceded()) return SPECTATOR_FACTOR;              // watching the AIs finish: brisk
        if (stops.passingEverything(game)) return 0;   // Resolve all, or End turn pressed this turn
        return f;
    }

    private boolean byOpponent(forge.game.player.PlayerView actor) {
        if (watch != null) return actor != null;   // R18 watch: the watched AI's own actions are shown at the same pace
        return actor != null && actor.getId() != player.getId();
    }

    /** Normal-pace pause (ms) a person needs to see this event, when another player did it; 0 = none. Sets presentKind. */
    private int presentationMs(GameEvent event, JsonObject details) {
        presentKind = "";
        try {
            if (event instanceof forge.game.event.GameEventLandPlayed e) return kind("land", byOpponent(e.player()) ? PACE_LAND : 0);
            if (event instanceof forge.game.event.GameEventSpellAbilityCast e) {
                if (e.si() == null || e.sa() == null || !byOpponent(e.si().getActivatingPlayer())) return 0;
                var host = e.sa().getHostCard();
                if (host != null && host.getName() != null && stops.yields(host.getName())) return 0;
                if (e.si().isTrigger()) return kind("trigger", repeatDamped("trigger|" + (host == null ? "" : host.getName()), PACE_TRIGGER));
                boolean targets = false;
                for (var si = e.si(); si != null && !targets; si = si.getSubInstance()) {
                    targets = !si.getTargetCards().isEmpty() || !si.getTargetPlayers().isEmpty() || !si.getTargetStackItems().isEmpty();
                }
                boolean spell = e.sa().isSpell();
                boolean creature = spell && host != null && host.getCurrentState() != null && host.getCurrentState().isCreature();
                if (targets) { if (shownTargeted.size() > 200) shownTargeted.clear(); shownTargeted.add(e.sa().getId()); }   // R19 pause
                return kind(spell ? "cast" : "ability", castPauseMs(targets, spell, creature));
            }
            if (event instanceof GameEventSpellResolved e) {
                var host = e.spell() == null ? null : e.spell().getHostCard();
                boolean shown = e.spell() != null && shownTargeted.remove(e.spell().getId());   // R19 pause
                if (host == null || !byOpponent(host.getController())) return 0;
                return kind("resolve", host.getName() != null && stops.yields(host.getName()) ? 0
                        : repeatDamped("resolve|" + host.getName(), shown ? PACE_RESOLVE_SHOWN : PACE_RESOLVE));
            }
            if (event instanceof forge.game.event.GameEventAttackersDeclared e) {
                int n = e.attackersMap().size();
                if (n == 0 || !byOpponent(e.player())) return 0;
                return kind("attack", attackPauseMs(n));
            }
            if (event instanceof GameEventBlockersDeclared e) {
                if (!byOpponent(e.defendingPlayer())) return 0;
                int blocks = 0;
                for (var m : e.blockers().values()) {
                    for (var b : m.entries()) if (b.getKey().getId() != b.getValue().getId()) blocks++;  // unblocked = itself
                }
                if (blocks == 0) return 0;
                var ph = game.getPhaseHandler();
                oppBlockedAt = ph.getTurn() + "|COMBAT";
                return kind("block", PACE_BLOCK);
            }
            if (details != null && "DamageDealt".equals(details.has("event") ? details.get("event").getAsString() : "")
                    && details.has("combat") && details.get("combat").getAsBoolean()) {
                var ph = game.getPhaseHandler();
                if (ph.getPlayerTurn() == null) return 0;
                // your own attack: only when an opponent blocked it (you know what you attacked with; the blocks are theirs)
                if (watch == null && ph.getPlayerTurn().getId() == player.getId() && !oppBlockedAt.equals(ph.getTurn() + "|COMBAT")) return 0;   // R18 watch: always shown
                String at = ph.getTurn() + "|" + ph.getPhase();
                if (at.equals(damagePacedAt)) return 0;  // once per damage step
                damagePacedAt = at;
                return kind("damage", PACE_DAMAGE);
            }
        } catch (RuntimeException e) {
            // a view Forge can't describe right now: no pause rather than a broken event
        }
        return 0;
    }

    private int kind(String k, int ms) {
        presentKind = ms > 0 ? k : "";
        if (!k.equals("trigger") && !k.equals("resolve")) repeatKey = "";   // R14 final: another kind of action breaks a run
        return ms;
    }

    /**
     * R14 final (owner: 8 identical Zurgo Stormrender triggers each resolving with a full pause was "slow and noisy"):
     * the same trigger / resolution again in a row gets a shorter pause: the first one full, the second 60%, then
     * PACE_REPEAT_MS each (the client counts them up in one caption, "triggers ×8").
     */
    private int repeatDamped(String key, int ms) {
        if (key.equals(repeatKey)) repeatN++;
        else { repeatKey = key; repeatN = 0; }
        return repeatN == 0 ? ms : repeatN == 1 ? ms * 6 / 10 : Math.min(ms, PACE_REPEAT_MS);
    }

    static final int PACE_REPEAT_MS = 350;
    private String repeatKey = "";
    private int repeatN = 0;

    /**
     * Round 9: the extra beat (scaled ms) owed before a paced action of kind k when the previous paced action this turn
     * was of another kind; 0 otherwise. Taken from the turn's budget.
     */
    private long beatBefore(String k) {
        double f = paceFactor();
        if (f <= 0 || k.isEmpty()) return 0;
        int turn = game.getPhaseHandler().getTurn();
        if (k.equals("resolve")) { lastKind = k; lastKindTurn = turn; return 0; }   // R19 pause (fix #13): no beat before a resolution
        boolean differs = lastKindTurn == turn && !lastKind.isEmpty() && !lastKind.equals(k);
        lastKind = k;
        lastKindTurn = turn;
        if (!differs) return 0;
        if (turn != paceTurn) { paceTurn = turn; pacedThisTurn = 0; }
        long ms = Math.min(Math.round(PACE_BEAT * f), turnCapMs(f) - pacedThisTurn);
        if (ms < 40) return 0;
        pacedThisTurn += ms;
        return ms;
    }

    /** Owe a pause for the action just sent (scaled, capped per turn). Returns the ms owed (0 = none). */
    private long owe(int baseMs, String what) {
        double f = paceFactor();
        if (f <= 0) return 0;
        int turn = game.getPhaseHandler().getTurn();
        if (turn != paceTurn) { paceTurn = turn; pacedThisTurn = 0; }
        long ms = Math.min(Math.round(baseMs * f), turnCapMs(f) - pacedThisTurn);
        if (ms < 40) return 0;
        pacedThisTurn += ms;
        owedMs = ms;
        owedAt = System.currentTimeMillis();
        paceEndAt = owedAt + ms;
        owedWhat = what;
        return ms;
    }

    /** A question is about to be asked (or the game ended): drop the owed pause and give it back to the turn's budget. */
    private void cancelOwedPause() {
        if (owedMs > 0 && paceTurn == (game == null ? -2 : game.getPhaseHandler().getTurn())) pacedThisTurn -= owedMs;
        owedMs = 0;
    }

    /**
     * Wait out the owed pause (game thread): what is left of it after the time since the action. Everything held back is
     * sent first, so the client shows the action during the wait. Called by autoPassed, before the next paced action and
     * at a new step / turn.
     */
    void payOwedPause() { payOwedPause(0); }

    /**
     * Round 9: same, plus beatMs after the owed pause (or after the end of the last pause when it was already paid), before
     * the next action is shown. A beat whose moment has passed (you were asked something meanwhile) is not waited.
     */
    void payOwedPause(long beatMs) {
        long ms = owedMs;
        long deadline;
        if (ms > 0) { deadline = owedAt + ms; owedMs = 0; }
        else if (beatMs > 0 && paceEndAt > 0) deadline = paceEndAt;
        else return;
        if (paceFactor() <= 0) return;  // e.g. the game just ended
        deadline += beatMs;
        paceEndAt = Math.max(paceEndAt, deadline);
        long left = deadline - System.currentTimeMillis();
        synchronized (out) { flushPendingLocked(null); }
        if (left < 20) return;
        if (left > ms + beatMs) left = ms + beatMs;   // never more than the pause and beat themselves
        if (PACE_LOG) System.err.println("[pace " + player.getName() + "] t" + game.getPhaseHandler().getTurn() + " "
                + owedWhat + (beatMs > 0 ? " +beat " + beatMs : "") + " " + left + "/" + ms + " ms");
        WatchMode w = watch;
        if (w != null) w.sleep(left);   // R18 watch: ends early when the viewer leaves
        else try { Thread.sleep(left); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        pacedTotalMs += left;
        pauses++;
    }
}
