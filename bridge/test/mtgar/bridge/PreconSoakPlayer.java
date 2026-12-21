// mtg-ar bridge tests (audit 0.2.4 precon soak). GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Audit 0.2.4 precon soak: the HUMAN seat of a 4-player Commander game, played over the real bridge protocol the way the
 * web table plays it (smart stops on with the table's defaults, auto-pay plan "smart", pacing off), by a scripted player
 * that tries to play well: a land every turn, the most expensive spell it can cast, the commander from the command zone
 * (tax included), activated abilities, responses on other turns, sensible attacks and blocks, Auto-pay most of the time and
 * paying by hand (one source at a time) some of the time, undo now and then, every other question answered sensibly or at
 * random. It also checks the game while it plays (invariants, see PreconSoak) and logs every failure as an event.
 */
final class PreconSoakPlayer {

    static final String ME = "You";
    static final Set<String> KNOWN_TYPES = Set.of("welcome", "replaced", "update", "decision", "error", "autoDecided", "concede",
            "gameOver", "sandbox", "ended", "waitingFor", "chat", "notice", "info", "reveal", "waiting", "noDecision", "card", "loop",
            "autoPassed", "watch", "pause");
    static final Set<String> KNOWN_KINDS = Set.of("priority", "payMana", "target", "attack", "block", "select", "choose", "order",
            "convoke", "libraryBottom", "libraryTop", "assignDamage", "divide", "confirm", "mulligan", "mulliganBottom", "number",
            "text", "chooseAbility");
    static final Pattern HARMFUL = Pattern.compile("(?i)\\b(destroy|exile|damage|counter target|tap target|tap up to|return target[^.]*owner'?s? hand|"
            + "-\\d+/-\\d+|sacrifice|loses? \\d+ life|discard|fight|goad|can't block|can't attack|mill)");
    static final Pattern MOJIBAKE = Pattern.compile("\u00c3[\u0080-\u00bf\u2014\u0152-\u203a]|\u00e2\u20ac|\u00c2[\u00a0-\u00bf]");

    final long seed;
    final Random rnd;
    final boolean autoEndTurn;          // the table's "End my turn automatically" (default on); off in some games for visibility
    final double handPayRate;           // share of payments paid by hand
    final double undoRate;

    // ---- results
    final List<JsonObject> events = new ArrayList<>();
    final Map<String, Integer> kinds = new java.util.TreeMap<>(), updates = new java.util.TreeMap<>(), types = new java.util.TreeMap<>();
    final Deque<String> trace = new ArrayDeque<>();     // the last messages and replies, compact (dumped for a failing game)
    int traceCap = 400;
    JsonObject gameOver;
    JsonObject lastState;
    int decisions = 0, priorities = 0, payments = 0, handPayments = 0, autoPayments = 0, undosSent = 0, undosOk = 0;
    int casts = 0, lands = 0, commanderCasts = 0, abilities = 0, attacksDeclared = 0, blocksDeclared = 0, probes = 0, probeSuccess = 0;
    int responses = 0, errors = 0, autoDecidedCount = 0, notices = 0, idlePasses = 0;
    long lastMsgAt = System.currentTimeMillis(), maxGapMs = 0, lastDecisionAt = 0;
    volatile boolean finished = false;
    boolean eliminated = false;
    int eliminatedTurn = -1;

    // ---- per-turn / per-payment state
    int turn = -1;
    int actionsThisTurn = 0, undosThisTurn = 0, responsesThisTurn = 0;
    final Map<String, Integer> labelUses = new HashMap<>();   // label -> uses this turn
    final Set<Integer> failedThisTurn = new HashSet<>();        // card ids whose cast was taken back this turn
    final Set<Integer> probedThisTurn = new HashSet<>();

    /** What the last priority choice was (for the cast / payment checks). */
    static final class Pending {
        int cardId; String label, kindOf, zone; boolean affordable; boolean maybe; String reason; int turn; boolean probe;
        boolean commander; JsonObject before; boolean seenCast; int payAsks; boolean autoChosen; String firstPayPrompt;
        Boolean firstCanPay; int handClicks; boolean handMode; boolean cancelled; String lastPayPrompt; boolean autoThenAgain;
        String cost; int cmc; int asksSince; boolean explored; boolean canPayFalseLogged;
    }
    Pending pending;            // the action in progress
    Pending lastDone;           // the last action that reached the stack / battlefield (undo candidate)
    JsonObject undoSnapshot;    // my view before the action we asked to undo
    String undoLabel;
    boolean awaitingUndo = false;

    // ---- commander tracking
    final Map<Integer, Integer> myCommanderCasts = new HashMap<>();   // commander id -> casts from the command zone we saw
    final Map<String, Integer> cmdDamage = new HashMap<>();             // "victim|commanderId" -> combat damage seen in updates

    // ---- never-castable tracking: hand card id -> [my main-phase looks with enough lands, offered affordable, name, cmc]
    final Map<Integer, int[]> handLooks = new HashMap<>();
    final Map<Integer, String> handNames = new HashMap<>();
    final Map<Integer, String> handReasons = new HashMap<>();
    final Set<Integer> everAffordable = new HashSet<>(), everCast = new HashSet<>();

    // ---- loop guards
    final Map<String, Integer> sameQuestion = new HashMap<>();
    int sameQuestionStep = -1;
    final Map<String, Set<String>> clicked = new HashMap<>();
    String lastClick;
    final Set<String> refusedClicks = new HashSet<>();
    int attackTries = 0, blockTries = 0;
    int lastSeq = -1, lastSeqRepeats = 0;
    JsonObject lastDecision;
    JsonObject lastReply;

    PreconSoakPlayer(long seed, boolean autoEndTurn) {
        this.seed = seed;
        this.rnd = new Random(seed * 31 + 17);
        this.autoEndTurn = autoEndTurn;
        this.handPayRate = 0.25;
        this.undoRate = 0.08;
    }

    // =================================================================== events

    void event(String inv, String sev, String sig, String detail) {
        JsonObject e = new JsonObject();
        e.addProperty("inv", inv);
        e.addProperty("sev", sev);
        e.addProperty("sig", sig);
        e.addProperty("detail", detail.length() > 900 ? detail.substring(0, 900) + "..." : detail);
        e.addProperty("turn", turn);
        if (lastState != null) e.addProperty("phase", str(lastState, "phase"));
        if (lastDecision != null) e.addProperty("seq", lastDecision.has("seq") ? lastDecision.get("seq").getAsInt() : -1);
        synchronized (events) { if (events.size() < 400) events.add(e); }
    }

    private void traceAdd(String s) {
        synchronized (trace) {
            trace.addLast(s.length() > 6000 ? s.substring(0, 6000) + "..." : s);
            while (trace.size() > traceCap) trace.removeFirst();
        }
    }

    // =================================================================== messages

    /** One message from the bridge; returns the reply or null. Never throws. */
    JsonObject onMessage(JsonObject raw) {
        long now = System.currentTimeMillis();
        long gap = now - lastMsgAt;
        if (gap > maxGapMs) maxGapMs = gap;
        lastMsgAt = now;
        JsonObject msg;
        try {   // what a browser would get: the message as text, parsed again
            msg = JsonParser.parseString(raw.toString()).getAsJsonObject();
        } catch (RuntimeException e) {
            event("render", "Major", "unparseable-message", "the message does not survive JSON text: " + e);
            msg = raw;
        }
        String type = str(msg, "type");
        types.merge(type, 1, Integer::sum);
        if (!KNOWN_TYPES.contains(type)) event("render", "Minor", "unknown-message-type:" + type, cut(msg.toString(), 300));
        if (msg.has("state") && msg.get("state").isJsonObject()) {
            lastState = msg.getAsJsonObject("state");
            checkState(lastState);
        }
        try {
            switch (type) {
                case "update" -> onUpdate(msg);
                case "error" -> onError(msg);
                case "autoDecided" -> {
                    autoDecidedCount++;
                    event("silent", "Major", "autoDecided:" + str(msg, "decision").replaceAll("\\d+", "#"), str(msg, "decision") + ": " + str(msg, "detail"));
                }
                case "notice" -> {
                    notices++;
                    String t = str(msg, "text");
                    if (t.contains("looks like a loop")) event("loop", "Major", "loop-notice", t);
                    else if (t.contains("too deep")) event("crash", "Blocker", "too-deep-notice", t);
                }
                case "autoPassed" -> onAutoPassed(msg);
                case "gameOver" -> { gameOver = msg; finished = true; }
                case "ended" -> { event("crash", "Blocker", "game-ended:" + cut(str(msg, "reason"), 60), str(msg, "reason")); finished = true; }
                case "concede" -> { }
                default -> { }
            }
        } catch (RuntimeException e) {
            event("harness", "Minor", "harness-exception:" + e.getClass().getSimpleName(), stack(e));
        }
        if (!"decision".equals(type)) {
            if (!"update".equals(type) && !"autoPassed".equals(type)) traceAdd("<- " + type + " " + cut(withoutState(msg), 400));
            return null;
        }
        traceAdd("<- decision " + withoutState(msg));
        JsonObject reply;
        try {
            reply = decide(msg);
        } catch (RuntimeException e) {
            event("harness", "Minor", "policy-exception:" + e.getClass().getSimpleName(), stack(e));
            reply = safeDefault(msg);
        }
        if (reply == null) reply = safeDefault(msg);
        // the web table sends its settings with every answer (decide.js: msg.smartStops = settings.stops + one-shot flags)
        if (!reply.has("concede")) reply.add("smartStops", stops());
        lastReply = reply;
        traceAdd("-> " + cut(reply.toString(), 400));
        lastDecisionAt = System.currentTimeMillis();
        return reply;
    }

    JsonObject stops() {
        JsonObject s = JsonParser.parseString("{\"enabled\":true,\"myStops\":[\"MAIN1\",\"MAIN2\"],\"theirStops\":[],\"stopWhenTargeted\":true,"
                + "\"stopWhenAttacked\":true,\"stopOnMassEffects\":true,\"stopBeforeMyTurn\":true,\"stopOnEveryOpponentSpell\":false,"
                + "\"endTurnInterrupts\":true,\"oppPace\":\"off\",\"aiPaceMs\":0,\"animSpeed\":0,\"yieldTo\":[],\"payMode\":\"smart\"}").getAsJsonObject();
        s.addProperty("autoEndTurn", autoEndTurn);
        return s;
    }

    // =================================================================== state checks (render invariants)

    private final Set<String> renderSeen = new HashSet<>();

    private void checkState(JsonObject st) {
        try {
            if (st.has("turn")) {
                int t = st.get("turn").getAsInt();
                if (t != turn) { turn = t; actionsThisTurn = 0; undosThisTurn = 0; responsesThisTurn = 0; labelUses.clear(); failedThisTurn.clear(); probedThisTurn.clear(); }
            }
            JsonObject me = player(st, ME);
            if (me != null && me.has("eliminated") && me.get("eliminated").getAsBoolean() && !eliminated) { eliminated = true; eliminatedTurn = turn; }
            for (JsonElement pe : st.getAsJsonArray("players")) {
                JsonObject p = pe.getAsJsonObject();
                for (String z : List.of("hand", "battlefield", "graveyard", "exile", "command")) {
                    if (!p.has(z) || !p.get(z).isJsonArray()) continue;
                    for (JsonElement ce : p.getAsJsonArray(z)) checkCard(ce.getAsJsonObject(), z);
                }
            }
            if (st.has("stack")) for (JsonElement se : st.getAsJsonArray("stack")) {
                JsonObject si = se.getAsJsonObject();
                String text = str(si, "text");
                if (text.contains("CARDNAME") || text.contains("{p:") || text.contains("null") && text.matches(".*\\bnull\\b.*")) once("stack-text-raw", "Minor", "render", "stack item text has engine markup: " + cut(text, 200));
            }
        } catch (RuntimeException e) {
            event("harness", "Minor", "state-check-exception:" + e.getClass().getSimpleName(), stack(e));
        }
    }

    private void checkCard(JsonObject c, String zone) {
        String name = str(c, "name");
        if (c.has("faceDown")) return;   // a face-down card has no name for players who may not look (the table draws a card back)
        if (name.isEmpty()) { once("card-no-name:" + zone, "Major", "render", "a card in " + zone + " has no name: " + cut(c.toString(), 300)); return; }
        if (name.equals("(hidden)") || c.has("faceDown")) return;
        boolean printing = c.has("set") && c.has("collectorNumber");
        boolean token = c.has("tokenSet") || c.has("imageKey");
        if (!printing && !token) once("card-no-image:" + name, "Minor", "render", "card has no printing or token image key (the table cannot fetch art): " + name + " in " + zone + " " + cut(c.toString(), 200));
        if (c.has("text") && MOJIBAKE.matcher(str(c, "text")).find()) once("mojibake:" + name, "Minor", "render", "mojibake in rules text of " + name);
    }

    private void once(String key, String sev, String inv, String detail) {
        if (renderSeen.add(key)) event(inv, sev, key.replaceAll(":.*", "") + (key.contains(":") ? ":" + key.substring(key.indexOf(':') + 1) : ""), detail);
    }

    // =================================================================== updates

    private void onUpdate(JsonObject msg) {
        String ev = str(msg, "event");
        updates.merge(ev, 1, Integer::sum);
        switch (ev) {
            case "SpellAbilityCast" -> {
                if (!ME.equals(str(msg, "player"))) return;
                int card = msg.has("card") ? msg.get("card").getAsInt() : -1;
                if (msg.has("spell") && msg.get("spell").getAsBoolean()) everCast.add(card);
                if (pending != null && pending.cardId == card) onPendingDone(msg);
            }
            case "LandPlayed" -> {
                if (!ME.equals(str(msg, "player"))) return;
                int card = msg.has("card") ? msg.get("card").getAsInt() : -1;
                everCast.add(card);
                if (pending != null && pending.cardId == card) onPendingDone(msg);
            }
            case "DamageDealt" -> {
                if (!msg.has("combat") || !msg.get("combat").getAsBoolean() || !msg.has("target") || !msg.has("source")) return;
                int src = msg.get("source").getAsInt();
                if (isCommander(src)) cmdDamage.merge(str(msg, "target") + "|" + src, msg.get("amount").getAsInt(), Integer::sum);
            }
            case "Undo" -> onUndone(msg);
            case "PlayerEliminated" -> { if (ME.equals(str(msg, "player"))) { eliminated = true; eliminatedTurn = turn; } }
            default -> { }
        }
    }

    private final Set<Integer> commanderIds = new HashSet<>();

    private boolean isCommander(int id) {
        if (commanderIds.contains(id)) return true;
        if (lastState == null) return false;
        for (JsonElement pe : lastState.getAsJsonArray("players")) {
            JsonObject p = pe.getAsJsonObject();
            if (!p.has("commanders")) continue;
            for (JsonElement ce : p.getAsJsonArray("commanders")) if (ce.getAsJsonObject().has("id")) commanderIds.add(ce.getAsJsonObject().get("id").getAsInt());
        }
        return commanderIds.contains(id);
    }

    private void onPendingDone(JsonObject msg) {
        Pending p = pending;
        p.seenCast = true;
        if (p.probe) {
            probeSuccess++;
            event("affordability", "Major", "said-unplayable-but-cast:" + (p.reason == null ? "?" : p.reason.replaceAll("\\d+", "N").replaceAll(";.*", "")),
                    "The table showed " + p.label + " as not affordable (reason \"" + p.reason + "\", maybe=" + p.maybe + ") but it was cast after paying "
                    + (p.handMode ? "by hand (" + p.handClicks + " clicks)" : "with Auto") + ". Cost " + p.cost + ". First payMana canPay=" + p.firstCanPay
                    + ". My mana sources then: " + manaSummary(p.before));
        }
        if (p.firstCanPay != null && !p.firstCanPay && !p.probe)
            event("affordability", "Major", "canPay-false-but-paid-by-hand:" + p.kindOf, "\"" + p.label + "\": the payment said canPay=false (\"Not enough mana ... Cancel takes it back\") at "
                    + cut(p.firstPayPrompt, 140) + ", but paying by hand (" + p.handClicks + " clicks) cast it. Mana before: " + manaSummary(p.before));
        if (p.commander) commanderCasts++;
        if ("land".equals(p.kindOf)) lands++; else if ("spell".equals(p.kindOf)) casts++; else abilities++;
        lastDone = p;
        pending = null;
    }

    private void onUndone(JsonObject msg) {
        if (!awaitingUndo) { event("undo", "Major", "unexpected-undo", "an Undo update we did not ask for: " + cut(withoutState(msg), 300)); return; }
        awaitingUndo = false;
        undosOk++;
        JsonObject after = msg.has("state") && msg.get("state").isJsonObject() ? msg.getAsJsonObject("state") : null;
        if (after == null || undoSnapshot == null) return;
        String diff = diffMine(undoSnapshot, after);
        if (!diff.isEmpty()) event("undo", "Major", "undo-restore-mismatch:" + diff.replaceAll("[^a-zA-Z].*", ""),
                "after undoing \"" + undoLabel + "\" (server said \"" + str(msg, "undone") + "\") my board differs from before it: " + diff);
        undoSnapshot = null;
    }

    /** Hand ids, battlefield ids with tapped, mana pool, life, command zone, graveyard: what an undo must restore. */
    private String diffMine(JsonObject before, JsonObject after) {
        JsonObject a = player(before, ME), b = player(after, ME);
        if (a == null || b == null) return "";
        List<String> out = new ArrayList<>();
        if (!ids(a, "hand").equals(ids(b, "hand"))) out.add("hand " + names(a, "hand") + " -> " + names(b, "hand"));
        Map<Integer, Boolean> ta = tapped(a), tb = tapped(b);
        if (!ta.equals(tb)) out.add("battlefield/tapped " + diffMap(ta, tb, a, b));
        String pa = a.has("manaPool") ? a.get("manaPool").toString() : "{}", pb = b.has("manaPool") ? b.get("manaPool").toString() : "{}";
        if (!pa.equals(pb)) out.add("manaPool " + pa + " -> " + pb);
        if (a.has("life") && b.has("life") && a.get("life").getAsInt() != b.get("life").getAsInt()) out.add("life " + a.get("life") + " -> " + b.get("life"));
        if (!ids(a, "command").equals(ids(b, "command"))) out.add("command " + names(a, "command") + " -> " + names(b, "command"));
        if (!ids(a, "graveyard").equals(ids(b, "graveyard"))) out.add("graveyard " + names(a, "graveyard") + " -> " + names(b, "graveyard"));
        return String.join("; ", out);
    }

    private static String diffMap(Map<Integer, Boolean> a, Map<Integer, Boolean> b, JsonObject pa, JsonObject pb) {
        List<String> d = new ArrayList<>();
        for (var e : a.entrySet()) if (!b.containsKey(e.getKey())) d.add("-" + nameOf(pa, e.getKey())); else if (!b.get(e.getKey()).equals(e.getValue())) d.add(nameOf(pa, e.getKey()) + (e.getValue() ? " untapped" : " tapped"));
        for (var e : b.entrySet()) if (!a.containsKey(e.getKey())) d.add("+" + nameOf(pb, e.getKey()));
        return String.join(", ", d);
    }

    private static String nameOf(JsonObject p, int id) {
        for (JsonElement e : p.getAsJsonArray("battlefield")) if (e.getAsJsonObject().get("id").getAsInt() == id) return str(e.getAsJsonObject(), "name") + "#" + id;
        return "#" + id;
    }

    private void onError(JsonObject msg) {
        errors++;
        String err = str(msg, "error");
        String reply = lastReply == null ? "" : lastReply.toString();
        if (err.startsWith("Forge did not accept")) return;   // a refused click: the same question comes back with lastError
        if (err.toLowerCase().contains("internal error") || err.toLowerCase().contains("had to stop")) {
            event("crash", "Blocker", "engine-error:" + cut(err.replaceAll("\\d+", "N"), 80), err);
            return;
        }
        if (err.startsWith("Can't undo")) {
            event("undo", "Major", "undo-refused-though-offered", err + " (our reply " + cut(reply, 200) + ")");
            awaitingUndo = false;
            return;
        }
        event("protocol", "Minor", "bridge-error:" + cut(err.replaceAll("\\d+", "N"), 70), err + " | our reply: " + cut(reply, 300) + " | to: "
                + (lastDecision == null ? "" : cut(withoutState(lastDecision), 500)));
    }

    private void onAutoPassed(JsonObject msg) {
        if (!(msg.has("idle") && msg.get("idle").getAsBoolean())) return;
        idlePasses++;
        // R14 "End my turn automatically": the main phase passed with nothing affordable. Hint: a hand card the board seems able to pay.
        if (lastState == null) return;
        JsonObject me = player(lastState, ME);
        if (me == null) return;
        List<String> sus = new ArrayList<>();
        int sources = 0;
        Set<String> colors = new HashSet<>();
        for (JsonElement e : me.getAsJsonArray("battlefield")) {
            JsonObject c = e.getAsJsonObject();
            if (c.has("produces") && !(c.has("tapped") && c.get("tapped").getAsBoolean())) {
                sources++;
                for (JsonElement x : c.getAsJsonArray("produces")) colors.add(x.getAsString());
            }
        }
        List<JsonObject> candidates = new ArrayList<>();
        if (me.has("hand")) for (JsonElement e : me.getAsJsonArray("hand")) candidates.add(e.getAsJsonObject());
        if (me.has("command")) for (JsonElement e : me.getAsJsonArray("command")) candidates.add(e.getAsJsonObject());
        for (JsonObject c : candidates) {
            if (isLand(c) || !c.has("cmc")) continue;
            int cmc = c.get("cmc").getAsInt() + commanderTax(me, c);
            if (cmc == 0 || cmc > sources) continue;
            boolean colorsOk = true;
            Matcher m = Pattern.compile("\\{([WUBRG])\\}").matcher(str(c, "manaCost"));
            while (m.find()) if (!colors.contains(m.group(1))) colorsOk = false;
            if (!colorsOk) continue;
            String why = str(c, "cantCast");
            if (!why.startsWith("Not enough mana") || why.contains("for X")) continue;   // an X spell counts with X = 1 (by design, R19 #9)
            sus.add(str(c, "name") + " (cmc " + cmc + ", cantCast \"" + why + "\")");
        }
        if (!sus.isEmpty()) event("affordability-hint", "Minor", "idle-pass-with-payable-looking-card",
                "turn auto-passed as \"nothing to play\" while " + sources + " untapped sources (" + colors + ") could seemingly pay: " + String.join(", ", sus));
    }

    // =================================================================== decisions

    private JsonObject decide(JsonObject d) {
        decisions++;
        lastDecision = d;
        if (pending != null && !"priority".equals(str(d, "kind"))) pending.asksSince++;
        if (!"target".equals(str(d, "kind"))) { clicked.clear(); refusedClicks.clear(); }   // one target question chain at a time
        String kind = str(d, "kind");
        kinds.merge(kind, 1, Integer::sum);
        if (!KNOWN_KINDS.contains(kind) && !kind.startsWith("input:")) event("render", "Major", "unknown-decision-kind:" + kind, cut(withoutState(d), 500));
        if (kind.startsWith("input:")) once("generic-input:" + kind, "Minor", "render", "a generic input prompt the table shows as a plain list: " + cut(withoutState(d), 400));
        // the same seq asked twice in a row = our answer was not used
        int seq = d.has("seq") ? d.get("seq").getAsInt() : -1;
        if (seq == lastSeq) {
            if (++lastSeqRepeats == 3) event("protocol", "Major", "same-seq-reasked:" + kind, "the same decision (seq " + seq + ") came back 3 times: " + cut(withoutState(d), 400));
        } else { lastSeq = seq; lastSeqRepeats = 0; }
        checkPrompt(d);
        // loop guard: the same non-priority question many times in one step
        String step = turn + "|" + (lastState == null ? "" : str(lastState, "phase"));
        String stepKey = step.hashCode() + "";
        if (sameQuestionStep != stepKey.hashCode()) { sameQuestion.clear(); sameQuestionStep = stepKey.hashCode(); }
        String qk = kind + "|" + str(d, "prompt").replaceAll("\\d+", "#") + "|" + d.getAsJsonArray("options").size();
        int rep = sameQuestion.merge(qk, 1, Integer::sum);
        if (!kind.equals("priority") && !kind.equals("payMana") && rep == 40) event("loop", "Major", "question-repeats:" + kind, "asked the same question 40 times in one step: " + cut(str(d, "prompt"), 200));
        if (!kind.equals("priority") && rep > 60) return escape(d);
        if (kind.equals("priority") && rep > 250) { event("loop", "Major", "priority-repeats", "priority asked 250 times in one step"); return passOrFirst(d); }
        if (decisions > 6000) { event("loop", "Blocker", "runaway-decisions", "more than 6000 decisions in one game"); JsonObject r = new JsonObject(); r.addProperty("concede", true); return r; }
        if (eliminated) return safeDefault(d);
        return switch (kind) {
            case "priority" -> priority(d);
            case "payMana" -> payMana(d);
            case "mulligan" -> mulligan(d);
            case "mulliganBottom" -> mulliganBottom(d);
            case "attack" -> attack(d);
            case "block" -> block(d);
            case "target" -> target(d);
            case "divide" -> ScriptPolicy.specialDefault(d);
            case "assignDamage" -> assignDamage(d);
            case "number" -> number(d);
            case "text" -> text(d);
            default -> generic(d);
        };
    }

    /** Prompt invariants: answerable, no engine markup, no mojibake. */
    private void checkPrompt(JsonObject d) {
        String kind = str(d, "kind");
        JsonArray opts = d.getAsJsonArray("options");
        int min = d.get("min").getAsInt();
        int real = 0, buttons = 0;
        for (JsonElement e : opts) { if (e.getAsJsonObject().has("button")) buttons++; else real++; }
        boolean typed = kind.equals("number") || kind.equals("text") || kind.equals("divide") || kind.equals("assignDamage");
        if (!typed && opts.isEmpty()) event("answerable", "Blocker", "no-options:" + kind, "a decision with no options at all: " + cut(withoutState(d), 400));
        if (!typed && !kind.equals("priority") && min > opts.size()) event("answerable", "Blocker", "min-over-options:" + kind, "min " + min + " > " + opts.size() + " options: " + cut(withoutState(d), 400));
        String raw = withoutState(d);
        Matcher mk = Pattern.compile("CARDNAME|\\{p:|\\[\\[").matcher(raw);
        if (mk.find()) once("prompt-markup:" + kind, "Minor", "render", "engine markup in a decision: ..." + raw.substring(Math.max(0, mk.start() - 160), Math.min(raw.length(), mk.end() + 80)));
        if (MOJIBAKE.matcher(raw).find()) once("prompt-mojibake:" + kind, "Minor", "render", "mojibake in a decision: " + cut(raw, 300));
        for (JsonElement e : opts) {
            JsonObject o = e.getAsJsonObject();
            String l = str(o, "label");
            if (l.isEmpty()) once("empty-label:" + kind, "Major", "render", "an option with no label: " + cut(o.toString(), 200));
            if (l.matches(".*\\bnull\\b.*")) once("null-label:" + kind, "Minor", "render", "an option label says null: " + l);
            if (o.has("card") && o.get("card").isJsonObject()) checkCard(o.getAsJsonObject("card"), "option");
        }
        if (real == 0 && buttons > 0 && kind.equals("target") && button(d, "ok") < 0) event("answerable", "Major", "target-no-candidates", "a target question with only buttons: " + cut(raw, 300));
    }

    private JsonObject safeDefault(JsonObject d) {
        String kind = str(d, "kind");
        JsonObject sp = ScriptPolicy.specialDefault(d);
        if (sp != null) return sp;
        if (kind.equals("priority")) return passOrFirst(d);
        if (kind.equals("attack") || kind.equals("block")) return choose(d, List.of());
        if (kind.equals("assignDamage")) { int a = labelId(d, "Auto"); return choose(d, List.of(a >= 0 ? a : 0)); }
        if (kind.equals("payMana")) { int c = button(d, "cancel"); int a = button(d, "ok"); return choose(d, List.of(a >= 0 ? a : c >= 0 ? c : 0)); }
        int ok = button(d, "ok");
        int min = d.get("min").getAsInt();
        if (ok >= 0 && min <= 1) return choose(d, List.of(ok));
        List<Integer> ids = new ArrayList<>();
        JsonArray opts = d.getAsJsonArray("options");
        for (int i = 0; i < opts.size() && ids.size() < Math.max(min, 0); i++) if (!opts.get(i).getAsJsonObject().has("button") || d.has("ordered")) ids.add(opts.get(i).getAsJsonObject().get("id").getAsInt());
        if (ids.isEmpty() && min > 0) ids.add(opts.get(0).getAsJsonObject().get("id").getAsInt());
        return choose(d, ids);
    }

    private JsonObject passOrFirst(JsonObject d) {
        int p = button(d, "pass");
        if (p < 0) p = labelId(d, "Pass");
        return choose(d, List.of(p >= 0 ? p : 0));
    }

    /** Get out of a repeating question: No / Cancel / None / OK / the default. */
    private JsonObject escape(JsonObject d) {
        for (String b : List.of("cancel", "ok", "pass")) { int id = button(d, b); if (id >= 0) return choose(d, List.of(id)); }
        int none = labelId(d, "None");
        if (none >= 0) return choose(d, List.of(none));
        return safeDefault(d);
    }

    // ------------------------------------------------------------------- mulligan

    private int mulligans = 0;

    private JsonObject mulligan(JsonObject d) {
        JsonObject me = player(d.getAsJsonObject("state"), ME);
        int lands = 0, n = 0;
        if (me != null && me.has("hand")) for (JsonElement e : me.getAsJsonArray("hand")) { n++; if (isLand(e.getAsJsonObject())) lands++; }
        boolean keep = mulligans >= 1 || (lands >= 2 && lands <= 5) || rnd.nextInt(10) == 0;
        if (!keep) mulligans++;
        int id = labelId(d, keep ? "Keep" : "Mulligan");
        return choose(d, List.of(id >= 0 ? id : 0));
    }

    /** "Return N cards to the bottom": one click per card (the table: one dialog, then the clicks); "Return 0": OK. */
    private JsonObject mulliganBottom(JsonObject d) {
        Matcher m = Pattern.compile("Return (\\d+) card").matcher(str(d, "prompt"));
        int n = m.find() ? Integer.parseInt(m.group(1)) : 1;
        int ok = button(d, "ok");
        if (n == 0 && ok >= 0) return choose(d, List.of(ok));
        List<JsonObject> cards = new ArrayList<>(), landsL = new ArrayList<>();
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (o.has("button")) continue;
            cards.add(o);
        }
        if (cards.isEmpty()) return safeDefault(d);
        return choose(d, List.of(cards.get(rnd.nextInt(cards.size())).get("id").getAsInt()));
    }

    // ------------------------------------------------------------------- priority

    private JsonObject priority(JsonObject d) {
        priorities++;
        JsonObject st = d.getAsJsonObject("state");
        boolean stackEmpty = st.getAsJsonArray("stack").isEmpty();
        boolean myTurn = ME.equals(str(st, "activePlayer"));
        String phase = str(st, "phase");
        boolean main = phase.startsWith("MAIN");
        JsonArray opts = d.getAsJsonArray("options");
        JsonObject me = player(st, ME);

        // a cast we chose and then cancelled (or Forge took back): it is not on the stack and we are asked again
        if (pending != null && !pending.seenCast) {
            if (!pending.cancelled && pending.asksSince == 0 && !"land".equals(pending.kindOf)) {
                // chosen, never paid, never cast: it went back silently? (no target, a refused cost...) - only odd for an affordable option
                if (pending.affordable && !pending.probe && stillInZone(st, pending)) {
                    event("affordability", "Minor", "offered-then-silently-back:" + pending.kindOf, "chose \"" + pending.label + "\" (affordable) and got priority back without a cast, payment or question");
                }
            }
            if (pending.firstCanPay != null && !pending.firstCanPay && pending.affordable && !pending.probe && !pending.explored)
                event("affordability", "Minor", "canPay-false-not-paid-by-hand:" + pending.kindOf, "\"" + pending.label + "\" (affordable) said canPay=false and our by-hand payment (" + pending.handClicks
                        + " clicks) did not finish it either (unconfirmed: may really be unpayable). Mana: " + manaSummary(pending.before));
            // "Cancel takes it back": the card where it was, everything tapped for it untapped, the pool as it was
            if (pending.cancelled && pending.before != null && str(pending.before, "phase").equals(str(st, "phase")) && pending.turn == turn) {
                String diff = diffMine(pending.before, st);
                if (!diff.isEmpty()) event("cancel", "Major", "cancel-restore-mismatch:" + diff.replaceAll("[^a-zA-Z].*", ""),
                        "after cancelling the payment of \"" + pending.label + "\" (" + pending.handClicks + " by-hand clicks) the board differs from before it: " + diff);
            }
            failedThisTurn.add(pending.cardId);
            pending = null;
        }
        trackHand(st, me, myTurn, main, stackEmpty, opts);
        checkCommanderTax(st, me);

        // undo now and then, right after one of our own actions
        JsonObject undo = d.has("undo") && d.get("undo").isJsonObject() ? d.getAsJsonObject("undo") : null;
        if (undo != null && undo.has("can") && undo.get("can").getAsBoolean() && lastDone != null && lastDone.before != null
                && lastDone.turn == turn && undosThisTurn < 2 && rnd.nextDouble() < undoRate) {
            undosThisTurn++;
            undosSent++;
            awaitingUndo = true;
            undoSnapshot = lastDone.before;
            undoLabel = lastDone.label;
            String what = str(undo, "label");
            lastDone = null;
            JsonObject r = new JsonObject();
            r.addProperty("seq", d.get("seq").getAsInt());
            r.addProperty("undo", true);
            // a one-step undo takes back the latest action only: compare with the board before it only if that is what it undoes
            if (!what.isEmpty() && !what.contains(undoLabelCore(undoLabel))) undoSnapshot = null;
            return r;
        }
        if (actionsThisTurn > 30) return passOrFirst(d);

        List<JsonObject> land = new ArrayList<>(), spells = new ArrayList<>(), abil = new ArrayList<>(), probesL = new ArrayList<>();
        for (JsonElement e : opts) {
            JsonObject o = e.getAsJsonObject();
            if (o.has("button")) continue;
            String k = str(o, "kindOf");
            if (k.equals("mana") || o.has("mana")) continue;
            int cid = cardId(o);
            if (failedThisTurn.contains(cid)) continue;
            boolean affordable = !o.has("affordable") || o.get("affordable").getAsBoolean();
            if (affordable) {
                if (k.equals("land")) land.add(o); else if (k.equals("spell")) spells.add(o); else abil.add(o);
            } else if (!probedThisTurn.contains(cid) && str(o, "reason").startsWith("Not enough mana") && !k.equals("land")) {
                probesL.add(o);
            }
        }
        boolean sorcery = myTurn && main && stackEmpty;
        // 1. a land
        if (sorcery && !land.isEmpty()) return act(d, pick(land, true), false);
        // 2. probe a card the table says we can't afford, but which looks payable (the Mothman report): try it by hand
        if (!probesL.isEmpty() && (sorcery || rnd.nextInt(3) == 0)) {
            probesL.sort((a, b) -> Boolean.compare(b.has("maybe") && b.get("maybe").getAsBoolean(), a.has("maybe") && a.get("maybe").getAsBoolean()));
            JsonObject o = probesL.get(0);
            double rate = o.has("maybe") && o.get("maybe").getAsBoolean() ? 0.6 : 0.2;
            if (looksPayable(me, o) && rnd.nextDouble() < rate) {
                probedThisTurn.add(cardId(o));
                probes++;
                return act(d, o, true);
            }
        }
        if (sorcery) {
            // 3. the commander from the command zone (tax included), else 4. the most expensive spell we can cast
            for (JsonObject o : spells) if ("Command".equals(str(o, "zone")) && rnd.nextInt(10) < 9) return act(d, o, false);
            if (!spells.isEmpty() && rnd.nextInt(12) > 0) {
                spells.sort((a, b) -> Integer.compare(cmcOf(b), cmcOf(a)));
                int top = cmcOf(spells.get(0));
                List<JsonObject> best = new ArrayList<>();
                for (JsonObject o : spells) if (cmcOf(o) == top) best.add(o);
                return act(d, best.get(rnd.nextInt(best.size())), false);
            }
            // 5. an activated ability (each label at most twice a turn)
            Collections.shuffle(abil, rnd);
            for (JsonObject o : abil) if (labelUses.getOrDefault(str(o, "label"), 0) < 2 && rnd.nextInt(3) > 0) return act(d, o, false);
            return passOrFirst(d);
        }
        // other moments: respond now and then with an instant-speed spell or an ability
        if (responsesThisTurn < 2 && rnd.nextInt(4) == 0) {
            List<JsonObject> any = new ArrayList<>(spells);
            for (JsonObject o : abil) if (labelUses.getOrDefault(str(o, "label"), 0) < 2) any.add(o);
            if (!any.isEmpty()) {
                responsesThisTurn++;
                responses++;
                return act(d, any.get(rnd.nextInt(any.size())), false);
            }
        }
        return passOrFirst(d);
    }

    private static String undoLabelCore(String label) {
        String l = label == null ? "" : label.replaceFirst("^(Cast|Play|Activate) ", "");
        int i = l.indexOf(" (");
        return i > 0 ? l.substring(0, i) : l;
    }

    private boolean stillInZone(JsonObject st, Pending p) {
        JsonObject me = player(st, ME);
        if (me == null) return false;
        String z = "Hand".equals(p.zone) ? "hand" : "Command".equals(p.zone) ? "command" : "Battlefield".equals(p.zone) ? "battlefield" : null;
        return z != null && ids(me, z).contains(p.cardId);
    }

    private JsonObject act(JsonObject d, JsonObject o, boolean probe) {
        Pending p = new Pending();
        p.cardId = cardId(o);
        p.label = str(o, "label");
        p.kindOf = str(o, "kindOf");
        p.zone = str(o, "zone");
        p.affordable = !o.has("affordable") || o.get("affordable").getAsBoolean();
        p.maybe = o.has("maybe") && o.get("maybe").getAsBoolean();
        p.reason = o.has("reason") ? str(o, "reason") : null;
        p.turn = turn;
        p.probe = probe;
        p.commander = "Command".equals(str(o, "zone")) && "spell".equals(p.kindOf);
        p.before = lastState == null ? null : lastState.deepCopy();
        p.cost = str(o, "cost");
        p.cmc = cmcOf(o);
        pending = p;
        actionsThisTurn++;
        labelUses.merge(p.label, 1, Integer::sum);
        return choose(d, List.of(o.get("id").getAsInt()));
    }

    /** A card the table calls unaffordable but our untapped sources could cover by mana value and colour (very rough). */
    private boolean looksPayable(JsonObject me, JsonObject o) {
        if (me == null) return false;
        int sources = 0;
        Set<String> colors = new HashSet<>();
        for (JsonElement e : me.getAsJsonArray("battlefield")) {
            JsonObject c = e.getAsJsonObject();
            if (c.has("produces") && !(c.has("tapped") && c.get("tapped").getAsBoolean())) {
                sources++;
                for (JsonElement x : c.getAsJsonArray("produces")) colors.add(x.getAsString());
            }
        }
        if (me.has("manaPool")) for (var e : me.getAsJsonObject("manaPool").entrySet()) { sources += e.getValue().getAsInt(); colors.add(e.getKey()); }
        String cost = str(o, "cost");
        int generic = 0, pips = 0;
        Matcher m = Pattern.compile("\\{([^}]+)\\}").matcher(cost);
        while (m.find()) {
            String s = m.group(1);
            if (s.matches("\\d+")) generic += Integer.parseInt(s);
            else if (s.matches("[WUBRG]")) { pips++; if (!colors.contains(s)) return false; }
            else if (s.equals("C")) pips++;
            else if (s.equals("X") || s.equals("T") || s.equals("Q")) { }
            else pips++;
        }
        return generic + pips <= sources;
    }

    /** For each card in my hand at my own main phase: did it ever become playable? (a hidden cast bug shows as never) */
    private void trackHand(JsonObject st, JsonObject me, boolean myTurn, boolean main, boolean stackEmpty, JsonArray opts) {
        if (me == null) return;
        for (JsonElement e : opts) {
            JsonObject o = e.getAsJsonObject();
            if (o.has("card") && (!o.has("affordable") || o.get("affordable").getAsBoolean()) && !o.has("button")) everAffordable.add(cardId(o));
        }
        if (!(myTurn && main && stackEmpty)) return;
        int lands = 0;
        for (JsonElement e : me.getAsJsonArray("battlefield")) if (isLand(e.getAsJsonObject())) lands++;
        if (!me.has("hand")) return;
        for (JsonElement e : me.getAsJsonArray("hand")) {
            JsonObject c = e.getAsJsonObject();
            if (isLand(c) || !c.has("cmc")) continue;
            int id = c.get("id").getAsInt();
            int cmc = c.get("cmc").getAsInt();
            handNames.put(id, str(c, "name") + "|" + cmc + "|" + str(c, "manaCost"));
            if (c.has("cantCast")) handReasons.put(id, str(c, "cantCast"));
            if (lands >= cmc + 1) handLooks.computeIfAbsent(id, k -> new int[1])[0]++;
        }
    }

    /** Commander tax: "tax" == 2 x "timesCast" for my commanders. */
    private void checkCommanderTax(JsonObject st, JsonObject me) {
        if (me == null || !me.has("commanders")) return;
        for (JsonElement e : me.getAsJsonArray("commanders")) {
            JsonObject c = e.getAsJsonObject();
            if (!c.has("timesCast") || !c.has("tax")) continue;
            int times = c.get("timesCast").getAsInt(), tax = c.get("tax").getAsInt();
            if (tax != 2 * times) once("tax-mismatch:" + str(c, "name") + times + "/" + tax, "Major", "commander", "commander " + str(c, "name") + " timesCast " + times + " but tax " + tax);
        }
    }

    // ------------------------------------------------------------------- paying

    private JsonObject payMana(JsonObject d) {
        payments++;
        boolean canPay = !d.has("canPay") || d.get("canPay").getAsBoolean();
        int auto = button(d, "ok"), cancel = button(d, "cancel");
        String prompt = str(d, "prompt");
        if (d.has("unless") || d.has("optional")) {   // a real choice: pay only sometimes
            if (canPay && auto >= 0 && rnd.nextInt(10) < 6) { autoPayments++; return choose(d, List.of(auto)); }
            if (cancel >= 0) return choose(d, List.of(cancel));
            return choose(d, List.of(auto >= 0 ? auto : 0));
        }
        Pending p = pending;
        int srcId = d.has("source") && d.get("source").isJsonObject() && d.getAsJsonObject("source").has("id") ? d.getAsJsonObject("source").get("id").getAsInt() : -1;
        boolean ours = p != null && (srcId == p.cardId || srcId < 0);
        if (!ours && p != null && p.handMode && p.firstCanPay != null) {   // a source's own cost inside our by-hand payment (a filter land's {1})
            return handClick(d, p, canPay, auto, cancel, need(p.lastPayPrompt == null ? "" : p.lastPayPrompt));
        }
        if (!ours) {   // a payment we did not start from a priority choice (a trigger's cost, an ability of a resolving spell)
            if (canPay && auto >= 0) { autoPayments++; return choose(d, List.of(auto)); }
            List<JsonObject> srcs = sources(d);
            if (!srcs.isEmpty() && rnd.nextInt(3) > 0) return choose(d, List.of(srcs.get(rnd.nextInt(srcs.size())).get("id").getAsInt()));
            return choose(d, List.of(cancel >= 0 ? cancel : auto >= 0 ? auto : 0));
        }
        p.payAsks++;
        if (untapAsked != null) {   // the source we asked to untap must not be listed as paid with any more
            if (d.has("paidWith")) for (JsonElement e : d.getAsJsonArray("paidWith")) if (e.getAsJsonObject().get("id").getAsInt() == untapAsked)
                event("autopay", "Minor", "untap-did-not-untap", "asked to untap #" + untapAsked + " during a payment, but it is still listed as paid with");
            untapAsked = null;
        }
        if (p.firstCanPay == null) {
            p.firstCanPay = canPay;
            p.firstPayPrompt = prompt;
            p.handMode = p.probe || !canPay || rnd.nextDouble() < handPayRate;
            if (p.commander) checkCommanderCost(p, d);
            if (!canPay && p.affordable && !p.probe) {
                boolean chose = p.asksSince > 1;   // kicker / buyback / offspring / convoke / delve answered first: the player's own choice
                event("affordability", chose ? "Minor" : "Major", "offered-affordable-but-canPay-false" + (chose ? "-after-choices:" : ":") + p.kindOf,
                        "\"" + p.label + "\" was offered as affordable, but its payment says canPay=false at once (" + cut(prompt, 160) + "). Mana: " + manaSummary(p.before));
            }
            if (p.handMode) handPayments++; else autoPayments++;
        } else if (p.autoChosen && prompt.equals(p.lastPayPrompt) && !p.autoThenAgain) {
            p.autoThenAgain = true;
            event("autopay", "Major", "auto-did-not-pay" + (p.handClicks > 0 ? "-after-hand-taps" : ""), "Auto was chosen with canPay=true but the same payment came back unchanged: " + cut(prompt, 200)
                    + " | by-hand clicks before: " + p.handClicks + (p.explored ? " (incl. random clicks)" : "") + " | mana now: " + manaSummary(lastState));
        } else if (p.autoChosen && !p.autoThenAgain) {
            p.autoThenAgain = true;
            event("autopay", "Major", "auto-half-paid" + (p.handClicks > 0 ? "-after-hand-taps" : ""), "Auto was chosen with canPay=true but a payment came back: was \"" + cut(p.lastPayPrompt, 120) + "\", now \"" + cut(prompt, 120) + "\""
                    + " | by-hand clicks before: " + p.handClicks + " | mana now: " + manaSummary(lastState));
        }
        p.lastPayPrompt = prompt;
        if (p.autoThenAgain && p.autoChosen && cancel >= 0 && p.payAsks > 2) {   // Auto did nothing: a player gives up and cancels
            p.cancelled = true;
            return choose(d, List.of(cancel));
        }
        if (p.payAsks > 40) {
            event("autopay", "Major", "payment-asks-forever", "the same cast asked for mana 40 times: " + cut(prompt, 200));
            p.cancelled = true;
            return choose(d, List.of(cancel >= 0 ? cancel : auto >= 0 ? auto : 0));
        }
        if (!p.handMode && canPay && auto >= 0 && p.payAsks <= 3) {
            p.autoChosen = true;
            return choose(d, List.of(auto));
        }
        return handClick(d, p, canPay, auto, cancel, null);
    }

    /** Mana the remaining cost still needs: colours (hybrid as alternatives) and generic, from "Pay Mana Cost: {1}{U}{B/G}". */
    static final class Need { final Set<String> colors = new HashSet<>(); int generic; boolean colorless; }

    static Need need(String prompt) {
        Need n = new Need();
        int at = prompt.lastIndexOf("Pay Mana Cost:");
        String s = at >= 0 ? prompt.substring(at) : prompt;
        Matcher m = Pattern.compile("\\{([^}]+)\\}").matcher(s);
        while (m.find()) {
            String x = m.group(1);
            if (x.matches("\\d+")) n.generic += Integer.parseInt(x);
            else if (x.equals("C")) n.colorless = true;
            else for (String part : x.split("/")) if (part.matches("[WUBRG]")) n.colors.add(part); else if (part.matches("\\d+")) n.generic += 0;
        }
        return n;
    }

    private Set<String> producesOf(int id) {
        Set<String> out = new HashSet<>();
        JsonObject me = player(lastState, ME);
        if (me == null) return out;
        for (JsonElement e : me.getAsJsonArray("battlefield")) {
            JsonObject c = e.getAsJsonObject();
            if (c.get("id").getAsInt() == id && c.has("produces")) for (JsonElement x : c.getAsJsonArray("produces")) out.add(x.getAsString());
        }
        return out;
    }

    private Integer untapAsked;   // the card we asked to untap during a by-hand payment (checked at the next payment)

    /**
     * One click of a by-hand payment, as a careful player pays: floating mana that fits, else a source making a colour the
     * cost still needs, else any source for the generic part; a few random clicks (marked "explored": their failures are
     * ours). avoid = colours an outer payment needs (paying a filter land's own {1}: use a source that does not make them).
     */
    private JsonObject handClick(JsonObject d, Pending p, boolean canPay, int auto, int cancel, Need avoid) {
        Need n = need(str(d, "prompt"));
        if (untapAsked != null && d.has("paidWith")) {
            for (JsonElement e : d.getAsJsonArray("paidWith")) if (e.getAsJsonObject().get("id").getAsInt() == untapAsked)
                event("autopay", "Minor", "untap-did-not-untap", "asked to untap #" + untapAsked + " during a payment, but it is still listed as paid with");
            untapAsked = null;
        }
        List<JsonObject> useful = new ArrayList<>(), generic = new ArrayList<>(), useless = new ArrayList<>(), untaps = new ArrayList<>();
        JsonObject pool = null;
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            String l = str(o, "label");
            if (o.has("button")) continue;
            if (l.startsWith("Use {")) {
                Matcher m = Pattern.compile("Use \\{([^}]+)\\}").matcher(l);
                String col = m.find() ? m.group(1) : "";
                if (n.colors.contains(col) || n.generic > 0 || n.colorless && col.equals("C")) pool = o;
                else if (o.has("useless") && o.get("useless").getAsBoolean()) once("pool-marked-useless:" + col, "Info", "autopay", "\"" + l + "\" offered but marked useless (dimmed) while paying " + cut(str(d, "prompt").replaceAll("(?s).*Pay Mana Cost:", "Pay Mana Cost:"), 60));   // 0.3.1: the table dims it
                else once("pool-cannot-pay:" + col, "Minor", "autopay", "\"" + l + "\" is offered while paying " + cut(str(d, "prompt").replaceAll("(?s).*Pay Mana Cost:", "Pay Mana Cost:"), 60)
                        + ": that mana cannot pay any of it, so clicking it does nothing");
                continue;
            }
            if (l.startsWith("Untap ")) { untaps.add(o); continue; }
            if (!o.has("card")) continue;
            Set<String> prod = producesOf(cardId(o));
            boolean makesNeeded = false;
            for (String c : prod) if (n.colors.contains(c)) makesNeeded = true;
            if (avoid != null) {   // paying a filter land's own cost: keep the colours the outer cost needs
                boolean makesOuter = false;
                for (String c : prod) if (avoid.colors.contains(c)) makesOuter = true;
                (makesOuter ? generic : useful).add(o);
            } else if (makesNeeded || prod.isEmpty()) useful.add(o);
            else if (n.generic > 0 || n.colorless && prod.contains("C")) generic.add(o);
            else if (o.has("useless") && o.get("useless").getAsBoolean()) once("source-marked-useless", "Info", "autopay", str(o, "label") + " offered but marked useless (dimmed)");   // 0.3.1: the table dims it
            else useless.add(o);
        }
        if (!useless.isEmpty() && n.generic == 0) once("useless-source-offered", "Minor", "autopay", "while paying " + cut(str(d, "prompt").replaceAll("(?s).*Pay Mana Cost:", "Pay Mana Cost:"), 60)
                + " the table offers " + str(useless.get(0), "label") + " (makes " + producesOf(cardId(useless.get(0))) + "), which cannot pay any of it; clicking it taps it for nothing useful");
        p.handClicks++;
        if (p.handClicks > 24) {
            if (canPay && auto >= 0 && !p.probe) { p.autoChosen = true; return choose(d, List.of(auto)); }
            p.cancelled = true;
            return choose(d, List.of(cancel >= 0 ? cancel : auto >= 0 ? auto : 0));
        }
        if (pool != null) return choose(d, List.of(pool.get("id").getAsInt()));
        if (!untaps.isEmpty() && rnd.nextInt(25) == 0 && !p.probe) {   // a player taking a tap back
            JsonObject u = untaps.get(rnd.nextInt(untaps.size()));
            untapAsked = cardId(u);
            p.explored = true;
            return choose(d, List.of(u.get("id").getAsInt()));
        }
        List<JsonObject> all = new ArrayList<>(useful);
        all.addAll(generic);
        all.addAll(useless);
        if (!all.isEmpty() && rnd.nextInt(12) == 0 && !p.probe) { p.explored = true; return choose(d, List.of(all.get(rnd.nextInt(all.size())).get("id").getAsInt())); }
        List<JsonObject> pickFrom = !useful.isEmpty() ? useful : generic;
        if (pickFrom.isEmpty()) {
            if (canPay && auto >= 0 && !p.probe) { p.autoChosen = true; return choose(d, List.of(auto)); }
            p.cancelled = true;
            return choose(d, List.of(cancel >= 0 ? cancel : auto >= 0 ? auto : 0));
        }
        // prefer Auto's own plan among the fitting sources, else the most specific source (fewest colours)
        Set<Integer> planned = new HashSet<>();
        if (d.has("plannedTaps")) for (JsonElement e : d.getAsJsonArray("plannedTaps")) planned.add(e.getAsJsonObject().get("id").getAsInt());
        if (rnd.nextBoolean()) for (JsonObject o : pickFrom) if (planned.contains(cardId(o))) return choose(d, List.of(o.get("id").getAsInt()));
        pickFrom.sort((a, b) -> Integer.compare(producesOf(cardId(a)).size(), producesOf(cardId(b)).size()));
        return choose(d, List.of(pickFrom.get(rnd.nextInt(Math.min(2, pickFrom.size()))).get("id").getAsInt()));
    }

    /** The commander's first payment from the command zone: its generic part includes 2 x previous casts. */
    private void checkCommanderCost(Pending p, JsonObject d) {
        JsonObject me = p.before == null ? null : player(p.before, ME);
        if (me == null || !me.has("commanders")) return;
        for (JsonElement e : me.getAsJsonArray("commanders")) {
            JsonObject c = e.getAsJsonObject();
            if (!c.has("id") || c.get("id").getAsInt() != p.cardId) continue;
            int tax = c.has("tax") ? c.get("tax").getAsInt() : 0;
            Matcher m = Pattern.compile("Pay Mana Cost: ((?:\\{[^}]+\\})+)").matcher(str(d, "prompt"));
            if (!m.find()) return;
            String due = m.group(1);
            int base = genericOf(p.cost), dueGeneric = genericOf(due);
            int baseCmc = cmcOfCost(p.cost), dueCmc = cmcOfCost(due);
            // Forge's cost line already includes the tax (and any reduction); only flag a clear miss: less than base + tax
            // with no reduction visible, or the tax counted twice
            if (dueCmc == baseCmc + tax || tax == 0 && dueCmc <= baseCmc) return;
            if (dueCmc < baseCmc + tax && p.cost.contains(String.valueOf(tax))) return;
            event("commander", "Minor", "commander-cost-vs-tax", "commander " + str(c, "name") + " (cost " + p.cost + ", tax " + tax + ", timesCast "
                    + str(c, "timesCast") + ") asked " + due + " (generic " + dueGeneric + " vs base " + base + ")");
        }
    }

    private static int genericOf(String cost) {
        int g = 0;
        Matcher m = Pattern.compile("\\{(\\d+)\\}").matcher(cost);
        while (m.find()) g += Integer.parseInt(m.group(1));
        return g;
    }

    private static int cmcOfCost(String cost) {
        int n = 0;
        Matcher m = Pattern.compile("\\{([^}]+)\\}").matcher(cost);
        while (m.find()) { String s = m.group(1); if (s.matches("\\d+")) n += Integer.parseInt(s); else if (!s.equals("X") && !s.equals("T")) n++; }
        return n;
    }

    private static List<JsonObject> sources(JsonObject d) {
        List<JsonObject> out = new ArrayList<>();
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (!o.has("button") && o.has("card")) out.add(o);
        }
        return out;
    }

    private String manaSummary(JsonObject st) {
        if (st == null) return "?";
        JsonObject me = player(st, ME);
        if (me == null) return "?";
        List<String> s = new ArrayList<>();
        for (JsonElement e : me.getAsJsonArray("battlefield")) {
            JsonObject c = e.getAsJsonObject();
            if (c.has("produces")) s.add(str(c, "name") + (c.has("tapped") && c.get("tapped").getAsBoolean() ? "(T)" : "") + c.get("produces"));
        }
        return String.join(", ", s) + (me.has("manaPool") ? " pool " + me.get("manaPool") : "");
    }

    // ------------------------------------------------------------------- combat

    private JsonObject attack(JsonObject d) {
        JsonObject st = d.getAsJsonObject("state");
        boolean retry = d.has("lastError") || str(d, "prompt").toLowerCase().contains("invalid");
        attackTries = retry ? attackTries + 1 : 0;
        Map<Integer, List<JsonObject>> byCreature = new LinkedHashMap<>();
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (o.has("button") || !o.has("card")) continue;
            byCreature.computeIfAbsent(cardId(o), k -> new ArrayList<>()).add(o);
        }
        String weakest = weakestOpponent(st);
        List<Integer> ids = new ArrayList<>();
        for (var en : byCreature.entrySet()) {
            List<JsonObject> os = en.getValue();
            JsonObject c = os.get(0).getAsJsonObject("card");
            boolean must = os.stream().anyMatch(o -> o.has("mustAttack") && o.get("mustAttack").getAsBoolean());
            int power = c.has("power") && !c.get("power").isJsonNull() ? c.get("power").getAsInt() : 0;
            boolean go = must || (attackTries == 0 && power > 0 && rnd.nextDouble() < (power >= 2 ? 0.75 : 0.35));
            if (attackTries >= 2 && !must) go = false;
            if (!go) continue;
            JsonObject pickO = null;
            if (must) for (JsonObject o : os) if (o.has("mustBest") && o.get("mustBest").getAsBoolean()) { pickO = o; break; }
            if (pickO == null && rnd.nextInt(10) < 7) for (JsonObject o : os) if (weakest != null && weakest.equals(str(o, "defender"))) { pickO = o; break; }
            if (pickO == null) pickO = os.get(rnd.nextInt(os.size()));
            ids.add(pickO.get("id").getAsInt());
        }
        if (attackTries >= 4) { if (attackTries == 4) event("combat", "Major", "attack-refused-repeatedly", "attack declarations refused 4 times: " + cut(str(d, "lastError"), 200)); ids.clear(); }
        if (!ids.isEmpty()) attacksDeclared++;
        return choose(d, ids);
    }

    private JsonObject block(JsonObject d) {
        JsonObject st = d.getAsJsonObject("state");
        boolean retry = d.has("lastError") || str(d, "prompt").contains("invalid");
        blockTries = retry ? blockTries + 1 : 0;
        JsonObject me = player(st, ME);
        int life = me != null && me.has("life") ? me.get("life").getAsInt() : 40;
        Set<Integer> usedBlockers = new HashSet<>(), blockedAttackers = new HashSet<>();
        List<Integer> ids = new ArrayList<>();
        List<JsonObject> opts = new ArrayList<>();
        for (JsonElement e : d.getAsJsonArray("options")) if (!e.getAsJsonObject().has("button")) opts.add(e.getAsJsonObject());
        for (JsonObject o : opts) if (o.has("mustBlock") && o.get("mustBlock").getAsBoolean()) {
            int b = cardId(o);
            if (usedBlockers.add(b)) { ids.add(o.get("id").getAsInt()); if (o.has("attacker")) blockedAttackers.add(o.getAsJsonObject("attacker").get("id").getAsInt()); }
        }
        if (blockTries < 2) {
            Collections.shuffle(opts, rnd);
            for (JsonObject o : opts) {
                if (!o.has("attacker") || !o.has("card")) continue;
                JsonObject a = o.getAsJsonObject("attacker"), b = o.getAsJsonObject("card");
                int aid = a.get("id").getAsInt(), bid = b.get("id").getAsInt();
                if (usedBlockers.contains(bid) || blockedAttackers.contains(aid)) continue;
                int ap = intOf(a, "power"), at = intOf(a, "toughness"), bp = intOf(b, "power"), bt = intOf(b, "toughness");
                boolean safe = bt > ap, trade = bp >= at, chump = life <= 12 && ap >= 3;
                if ((safe || trade && rnd.nextBoolean() || chump) && rnd.nextInt(10) < 8) {
                    usedBlockers.add(bid);
                    blockedAttackers.add(aid);
                    ids.add(o.get("id").getAsInt());
                }
            }
        }
        if (blockTries >= 4) { if (blockTries == 4) event("combat", "Major", "block-refused-repeatedly", "block declarations refused 4 times: " + cut(str(d, "lastError"), 200)); }
        if (!ids.isEmpty()) blocksDeclared++;
        return choose(d, ids);
    }

    private JsonObject assignDamage(JsonObject d) {
        int auto = labelId(d, "Auto");
        if (auto >= 0 && (rnd.nextInt(10) < 7 || d.has("lastError"))) return choose(d, List.of(auto));
        // by hand: lethal to each blocker in order, the rest to the last one (or the defender, with trample)
        JsonArray opts = d.getAsJsonArray("options");
        int total = d.has("total") ? d.get("total").getAsInt() : 0;
        JsonObject amounts = new JsonObject();
        int left = total;
        String lastId = null, playerId = null;
        for (JsonElement e : opts) {
            JsonObject o = e.getAsJsonObject();
            if (o.has("button")) continue;
            String id = String.valueOf(o.get("id").getAsInt());
            if (o.has("player")) { playerId = id; continue; }
            int lethal = o.has("lethal") ? o.get("lethal").getAsInt() : 1;
            int give = Math.min(lethal, left);
            amounts.addProperty(id, give);
            left -= give;
            lastId = id;
        }
        String rest = playerId != null ? playerId : lastId;
        if (rest == null) return choose(d, List.of(auto >= 0 ? auto : 0));
        amounts.addProperty(rest, (amounts.has(rest) ? amounts.get(rest).getAsInt() : 0) + left);
        JsonObject r = new JsonObject();
        r.addProperty("seq", d.get("seq").getAsInt());
        r.add("amounts", amounts);
        return r;
    }

    // ------------------------------------------------------------------- targets and the rest

    private JsonObject target(JsonObject d) {
        if (d.has("lastError") && lastClick != null) { refusedClicks.add(lastClick); lastClick = null; }
        String key = str(d, "prompt").replaceAll("(?s)\\s*(?:Parent )?Targeted:.*$", "").replaceAll("\\s*\\(\\d+ more can be targeted\\)", "")
                + "|" + (d.has("source") && d.get("source").isJsonObject() ? str(d.getAsJsonObject("source"), "name") : "");
        Set<String> mine = clicked.computeIfAbsent(key, k -> new LinkedHashSet<>());
        if (d.has("retarget") && rnd.nextInt(3) > 0) { int c = button(d, "cancel"); if (c >= 0) return choose(d, List.of(c)); }
        String text = str(d, "abilityText") + " " + str(d, "prompt");
        boolean harmful = HARMFUL.matcher(text).find();
        List<JsonObject> mineSide = new ArrayList<>(), theirs = new ArrayList<>(), all = new ArrayList<>();
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (o.has("button")) continue;
            String ent = entity(o);
            if (ent == null || mine.contains(ent) || refusedClicks.contains(ent)) continue;
            all.add(o);
            String l = str(o, "label");
            boolean own = ME.equals(str(o, "player")) || l.equals(ME) || l.contains("(" + ME + ",") || ME.equals(str(o, "controller"));
            (own ? mineSide : theirs).add(o);
        }
        int ok = button(d, "ok"), cancel = button(d, "cancel");
        int want = 1 + (rnd.nextInt(4) == 0 ? 1 : 0);
        if (!all.isEmpty() && (mine.size() < want || ok < 0)) {
            List<JsonObject> pool = rnd.nextInt(5) == 0 ? all : harmful ? (theirs.isEmpty() ? all : theirs) : (mineSide.isEmpty() ? all : mineSide);
            JsonObject o = pool.get(rnd.nextInt(pool.size()));
            String ent = entity(o);
            mine.add(ent);
            lastClick = ent;
            return choose(d, List.of(o.get("id").getAsInt()));
        }
        if (ok >= 0) return choose(d, List.of(ok));
        if (cancel >= 0) return choose(d, List.of(cancel));
        return choose(d, List.of(0));
    }

    private JsonObject number(JsonObject d) {
        boolean open = ScriptPolicy.openEnded(d);
        int min = d.get("min").getAsInt(), max = d.get("max").getAsInt();
        int afford = d.has("affordableMax") ? d.get("affordableMax").getAsInt() : -1;
        if (open) {
            int v = afford >= 0 ? Math.max(min, Math.min(afford, max)) : Math.min(max, min + rnd.nextInt(3));
            if (afford >= 0 && rnd.nextInt(5) == 0) v = Math.max(min, v - 1);
            JsonObject r = new JsonObject();
            r.addProperty("seq", d.get("seq").getAsInt());
            r.addProperty("number", v);
            return r;
        }
        List<JsonObject> nums = new ArrayList<>();
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (o.has("button")) continue;
            if (o.has("affordable") && !o.get("affordable").getAsBoolean()) continue;
            nums.add(o);
        }
        if (nums.isEmpty()) return safeDefault(d);
        JsonObject o = rnd.nextInt(3) == 0 ? nums.get(rnd.nextInt(nums.size())) : nums.get(Math.min(nums.size() - 1, 3 + rnd.nextInt(3)));
        return choose(d, List.of(o.get("id").getAsInt()));
    }

    private JsonObject text(JsonObject d) {
        JsonObject r = new JsonObject();
        r.addProperty("seq", d.get("seq").getAsInt());
        String init = str(d, "initial");
        if (d.has("numeric") && d.get("numeric").getAsBoolean()) init = init.matches("-?\\d+") ? init : "1";
        r.addProperty("text", init.isEmpty() ? "Sol Ring" : init);
        return r;
    }

    /** choose / select / confirm / order / libraryTop / libraryBottom / chooseAbility / convoke / mulliganBottom / input:* */
    private JsonObject generic(JsonObject d) {
        String kind = str(d, "kind");
        JsonArray opts = d.getAsJsonArray("options");
        int min = d.get("min").getAsInt(), max = d.get("max").getAsInt();
        List<Integer> items = new ArrayList<>();
        int none = -1, ok = -1, cancel = -1;
        for (JsonElement e : opts) {
            JsonObject o = e.getAsJsonObject();
            int id = o.get("id").getAsInt();
            if (o.has("button")) {
                String b = str(o, "button");
                if (b.equals("ok")) ok = id; else if (b.equals("cancel") || b.equals("pass")) cancel = id;
                continue;
            }
            String l = str(o, "label");
            if (l.equals("None")) { none = id; continue; }
            if (l.startsWith("--")) { once("header-row:" + kind, "Minor", "render", "a group header offered as an option: " + cut(l, 60)); continue; }
            items.add(id);
        }
        if (d.has("nameACard") && rnd.nextInt(4) == 0) {   // type a name sometimes
            JsonObject r = new JsonObject();
            r.addProperty("seq", d.get("seq").getAsInt());
            r.addProperty("text", "Sol Ring");
            return r;
        }
        if (d.has("autoOrder") && rnd.nextInt(10) < 8) {   // the table's Auto button
            List<Integer> ao = new ArrayList<>();
            for (JsonElement e : d.getAsJsonArray("autoOrder")) ao.add(e.getAsInt());
            if (ao.size() >= min) return choose(d, ao);
        }
        if (kind.equals("confirm")) {
            boolean important = d.has("important") && d.get("important").getAsBoolean();
            boolean cmdMove = d.has("commanderMove");
            boolean yes = cmdMove ? rnd.nextInt(10) < 9 : important ? rnd.nextInt(10) < 8 : rnd.nextInt(10) < 6;
            if (d.has("defaultNo") && rnd.nextBoolean()) yes = false;
            // a cost of the spell / ability we are casting ("Sacrifice Evolving Wilds?", "Pay 2 life?"): a player who chose it says yes
            if (pending != null && !pending.seenCast && str(d, "prompt").matches("(?is)^(sacrifice|pay|discard|exile|tap|remove|return|reveal|put).*\\?.*")) yes = rnd.nextInt(20) > 0;
            if (sameQuestion.getOrDefault(kind + "|" + str(d, "prompt").replaceAll("\\d+", "#") + "|" + opts.size(), 0) > 8) yes = false;
            int y = ok >= 0 ? ok : opts.get(0).getAsJsonObject().get("id").getAsInt();
            int n = cancel >= 0 ? cancel : opts.get(opts.size() - 1).getAsJsonObject().get("id").getAsInt();
            if (opts.size() == 1) return choose(d, List.of(opts.get(0).getAsJsonObject().get("id").getAsInt()));
            return choose(d, List.of(yes ? y : n));
        }
        if (kind.equals("chooseAbility")) {
            if (items.isEmpty()) return choose(d, List.of(cancel >= 0 ? cancel : 0));
            // which mana ability of a land while paying by hand: the one making a colour the cost still needs
            if (pending != null && pending.handMode && pending.lastPayPrompt != null && !pending.explored) {
                Need n = need(pending.lastPayPrompt);
                for (int id : items) for (String c : n.colors) if (str(opts.get(id).getAsJsonObject(), "label").contains("{" + c + "}")) return choose(d, List.of(id));
            }
            return choose(d, List.of(items.get(rnd.nextInt(items.size()))));
        }
        if (kind.equals("convoke")) {   // tap a creature or two sometimes, then OK
            if (!items.isEmpty() && rnd.nextInt(3) == 0 && convokeClicks++ < 3) return choose(d, List.of(items.get(rnd.nextInt(items.size()))));
            convokeClicks = 0;
            return choose(d, List.of(ok >= 0 ? ok : 0));
        }
        if (d.has("piles")) return choose(d, List.of(items.isEmpty() ? 0 : items.get(rnd.nextInt(items.size()))));
        boolean ordered = d.has("ordered") && d.get("ordered").getAsBoolean();
        if (ordered && min == max && min == opts.size()) {
            List<Integer> all = new ArrayList<>();
            for (JsonElement e : opts) all.add(e.getAsJsonObject().get("id").getAsInt());
            if (rnd.nextBoolean()) Collections.shuffle(all, rnd);
            return choose(d, all);
        }
        if (items.isEmpty()) {
            if (ok >= 0) return choose(d, List.of(ok));
            if (none >= 0) return choose(d, List.of(none));
            if (cancel >= 0) return choose(d, List.of(cancel));
            return safeDefault(d);
        }
        int realMax = Math.min(max, items.size());
        int pickMin = d.has("pickMin") ? d.get("pickMin").getAsInt() : min;
        int realMin = Math.min(Math.max(min, 0), realMax);
        // sensible: the minimum for costs (discard / sacrifice), the maximum for good things; random sometimes
        String p = str(d, "prompt").toLowerCase();
        boolean costly = p.contains("sacrifice") || p.contains("discard") || p.contains("exile") && p.contains("from your");
        int count;
        if (rnd.nextInt(4) == 0) count = realMin + rnd.nextInt(Math.max(1, realMax - realMin + 1));
        else count = costly ? realMin : realMax;
        if (count == 0 && realMin == 0 && none >= 0 && min <= 1) return choose(d, List.of(none));
        if (count == 0 && realMin == 0 && cancel >= 0 && kind.equals("select") && rnd.nextBoolean()) return choose(d, List.of(cancel));
        count = Math.max(count, Math.min(pickMin, realMax));
        if (count == 0 && min > 0) count = Math.min(1, realMax);
        List<Integer> picks = new ArrayList<>(items);
        Collections.shuffle(picks, rnd);
        picks = new ArrayList<>(picks.subList(0, Math.max(0, count)));
        if (picks.isEmpty() && ok >= 0) return choose(d, List.of(ok));
        return choose(d, picks);
    }

    private int convokeClicks = 0;

    // =================================================================== end of game

    /** Invariants checked once the game is over (commander damage, the summary, never-castable cards). */
    void finish(JsonObject result) {
        try {
            if (gameOver == null) {
                event("end", "Blocker", "no-gameOver-message", "the game ended without a gameOver message to the human seat" + (result == null ? "" : ": " + cut(result.toString(), 300)));
            } else {
                for (String f : List.of("winner", "draw", "turns", "eliminated", "survivors", "turnCapReached", "playerStats", "durationMs", "cast")) {
                    if (!gameOver.has(f)) event("end", "Major", "gameOver-missing:" + f, "gameOver lacks \"" + f + "\"");
                }
                boolean draw = gameOver.has("draw") && gameOver.get("draw").getAsBoolean();
                boolean winner = gameOver.has("winner") && !gameOver.get("winner").isJsonNull();
                boolean cap = gameOver.has("turnCapReached") && gameOver.get("turnCapReached").getAsBoolean();
                if (!winner && !cap && !draw) event("end", "Major", "no-winner-no-cap", "gameOver without a winner, draw or cap");
                if (gameOver.has("stoppedBy")) event("stall", "Blocker", "watchdog:" + cut(str(gameOver, "stoppedBy").replaceAll("\\d+", "N"), 60), "the game watchdog ended the game: " + str(gameOver, "stoppedBy"));
                if (gameOver.has("timedOut")) event("stall", "Blocker", "timed-out", "game timed out");
                // commander damage: the final state's per-player totals vs combat damage from commanders seen in DamageDealt updates
                JsonObject st = gameOver.has("state") && gameOver.get("state").isJsonObject() ? gameOver.getAsJsonObject("state") : lastState;
                if (st != null) checkCommanderDamage(st);
            }
        } catch (RuntimeException e) {
            event("harness", "Minor", "finish-exception:" + e.getClass().getSimpleName(), stack(e));
        }
    }

    private void checkCommanderDamage(JsonObject st) {
        Map<String, Integer> shown = new HashMap<>();
        for (JsonElement pe : st.getAsJsonArray("players")) {
            JsonObject p = pe.getAsJsonObject();
            if (!p.has("commanderDamage")) continue;
            for (JsonElement ce : p.getAsJsonArray("commanderDamage")) {
                JsonObject c = ce.getAsJsonObject();
                shown.put(str(p, "name") + "|" + c.get("id").getAsInt(), c.get("damage").getAsInt());
                if (c.get("damage").getAsInt() >= 21 && !(p.has("eliminated") && p.get("eliminated").getAsBoolean()))
                    event("commander", "Major", "21-commander-damage-not-lost", str(p, "name") + " has " + c.get("damage") + " from " + str(c, "commander") + " but is still in");
            }
        }
        for (var e : cmdDamage.entrySet()) {
            int s = shown.getOrDefault(e.getKey(), 0);
            if (s < e.getValue()) event("commander", "Major", "commander-damage-under-counted", e.getKey() + ": combat damage seen " + e.getValue() + ", state shows " + s);
        }
    }

    /** Cards held through 3+ of my main phases with lands to spare, never offered as affordable and never cast. */
    JsonArray neverCastable() {
        JsonArray a = new JsonArray();
        for (var e : handLooks.entrySet()) {
            int id = e.getKey();
            if (e.getValue()[0] < 3 || everAffordable.contains(id) || everCast.contains(id)) continue;
            JsonObject o = new JsonObject();
            String[] nm = handNames.getOrDefault(id, "?|?|").split("\\|", -1);
            o.addProperty("name", nm[0]);
            o.addProperty("cmc", nm.length > 1 ? nm[1] : "?");
            o.addProperty("manaCost", nm.length > 2 ? nm[2] : "");
            o.addProperty("looks", e.getValue()[0]);
            o.addProperty("reason", handReasons.getOrDefault(id, ""));
            a.add(o);
        }
        return a;
    }

    // =================================================================== helpers

    static JsonObject choose(JsonObject d, List<Integer> ids) { return ScriptPolicy.choose(d, ids); }

    static String str(JsonObject o, String k) { return ScriptPolicy.str(o, k); }

    static String cut(String s, int n) { return s == null ? "" : s.length() <= n ? s : s.substring(0, n) + "..."; }

    static String withoutState(JsonObject m) {
        JsonObject c = m.deepCopy();
        c.remove("state");
        c.remove("log");
        c.remove("smartStops");
        for (String k : List.of("source", "card")) if (c.has(k) && c.get(k).isJsonObject()) {
            JsonObject s = new JsonObject(), o = c.getAsJsonObject(k);
            if (o.has("id")) s.add("id", o.get("id"));
            if (o.has("name")) s.add("name", o.get("name"));
            c.add(k, s);
        }
        c.remove("abilityTrigger");
        if (c.has("options") && c.get("options").isJsonArray()) {   // options: label + a few flags only
            JsonArray slim = new JsonArray();
            for (JsonElement e : c.getAsJsonArray("options")) {
                JsonObject o = e.getAsJsonObject(), s = new JsonObject();
                for (String k : List.of("id", "label", "button", "affordable", "reason", "maybe", "kindOf", "zone", "cost", "defender", "mustAttack", "lethal", "castBack"))
                    if (o.has(k)) s.add(k, o.get(k));
                slim.add(s);
            }
            c.add("options", slim);
        }
        return c.toString();
    }

    static String stack(Throwable t) {
        java.io.StringWriter sw = new java.io.StringWriter();
        t.printStackTrace(new java.io.PrintWriter(sw));
        return cut(sw.toString(), 1500);
    }

    static JsonObject player(JsonObject st, String name) {
        if (st == null || !st.has("players")) return null;
        for (JsonElement e : st.getAsJsonArray("players")) if (name.equals(str(e.getAsJsonObject(), "name"))) return e.getAsJsonObject();
        return null;
    }

    static String weakestOpponent(JsonObject st) {
        String best = null;
        int bl = Integer.MAX_VALUE;
        for (JsonElement e : st.getAsJsonArray("players")) {
            JsonObject p = e.getAsJsonObject();
            if (ME.equals(str(p, "name")) || p.has("eliminated") && p.get("eliminated").getAsBoolean()) continue;
            int l = p.get("life").getAsInt();
            if (l < bl) { bl = l; best = str(p, "name"); }
        }
        return best;
    }

    static boolean isLand(JsonObject c) {
        if (!c.has("types")) return false;
        for (JsonElement t : c.getAsJsonArray("types")) if ("Land".equals(t.getAsString())) return true;
        return false;
    }

    static int commanderTax(JsonObject me, JsonObject c) {
        if (!me.has("commanders") || !c.has("id")) return 0;
        for (JsonElement e : me.getAsJsonArray("commanders")) {
            JsonObject x = e.getAsJsonObject();
            if (x.has("id") && x.get("id").getAsInt() == c.get("id").getAsInt() && x.has("tax")) return x.get("tax").getAsInt();
        }
        return 0;
    }

    static int cardId(JsonObject o) {
        return o.has("card") && o.get("card").isJsonObject() && o.getAsJsonObject("card").has("id") ? o.getAsJsonObject("card").get("id").getAsInt() : -1;
    }

    static int cmcOf(JsonObject o) {
        if (o.has("card") && o.getAsJsonObject("card").has("cmc")) return o.getAsJsonObject("card").get("cmc").getAsInt();
        return 0;
    }

    static String entity(JsonObject o) {
        if (o.has("card") && o.get("card").isJsonObject() && o.getAsJsonObject("card").has("id")) return "c:" + o.getAsJsonObject("card").get("id").getAsInt();
        if (o.has("player")) return "p:" + str(o, "player");
        return null;
    }

    static int intOf(JsonObject o, String k) { return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsInt() : 0; }

    static int button(JsonObject d, String which) {
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (which.equals(str(o, "button"))) return o.get("id").getAsInt();
        }
        return -1;
    }

    static int labelId(JsonObject d, String label) {
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (label.equalsIgnoreCase(str(o, "label"))) return o.get("id").getAsInt();
        }
        return -1;
    }

    private JsonObject pick(List<JsonObject> l, boolean preferNonBasic) {
        if (preferNonBasic && rnd.nextBoolean()) for (JsonObject o : l) {
            JsonObject c = o.getAsJsonObject("card");
            boolean basic = c != null && c.has("supertypes") && c.getAsJsonArray("supertypes").toString().contains("Basic");
            if (!basic) return o;
        }
        return l.get(rnd.nextInt(l.size()));
    }

    static Set<Integer> ids(JsonObject p, String zone) {
        Set<Integer> s = new java.util.TreeSet<>();
        if (p.has(zone) && p.get(zone).isJsonArray()) for (JsonElement e : p.getAsJsonArray(zone)) if (e.getAsJsonObject().has("id")) s.add(e.getAsJsonObject().get("id").getAsInt());
        return s;
    }

    static String names(JsonObject p, String zone) {
        List<String> s = new ArrayList<>();
        if (p.has(zone) && p.get(zone).isJsonArray()) for (JsonElement e : p.getAsJsonArray(zone)) s.add(str(e.getAsJsonObject(), "name"));
        return s.toString();
    }

    static Map<Integer, Boolean> tapped(JsonObject p) {
        Map<Integer, Boolean> m = new java.util.TreeMap<>();
        for (JsonElement e : p.getAsJsonArray("battlefield")) {
            JsonObject c = e.getAsJsonObject();
            m.put(c.get("id").getAsInt(), c.has("tapped") && c.get("tapped").getAsBoolean());
        }
        return m;
    }
}
