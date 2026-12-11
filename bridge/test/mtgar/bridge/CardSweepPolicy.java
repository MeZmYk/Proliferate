// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import forge.game.Game;
import forge.game.GameEntity;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.event.GameEvent;
import forge.game.event.GameEventSpellAbilityCast;
import forge.game.event.GameEventSpellResolved;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.spellability.SpellAbilityStackInstance;

/**
 * R14 card sweep (see CardSweep): the scripted HUMAN seat. It answers every decision by a seeded policy
 *   maximal = yes to every optional choice, as many targets/cards as allowed, the first options;
 *   minimal = no, the minimum, skip what is optional;
 *   random  = seeded random but always a valid answer,
 * logs every decision and reply, and drives the scenario: cast the card under test, let it resolve, activate its abilities,
 * attack with it, then concede. It also watches Forge's own game (through the seat's Decider, test only) to check that the
 * targets the human clicked are the targets Forge recorded on the spell and all its sub-abilities, and that targeted cards
 * and players were actually affected (invariant 3).
 */
final class CardSweepPolicy extends ScriptPolicy {

    final String policy;              // maximal | minimal | random
    final String testName;
    final Random rnd;
    final AtomicBoolean done;         // shared with the passive seats: once set they concede at their next question
    final long startedAt = System.currentTimeMillis();

    // ---- results
    final List<JsonObject> log = new ArrayList<>();          // compact decision log
    final List<String> autoDecided = new ArrayList<>();      // bridge "autoDecided" messages (invariant 2)
    final List<String> errors = new ArrayList<>();           // bridge "error" messages (protocol errors)
    final List<String> notices = new ArrayList<>();
    final List<String> problems = new ArrayList<>();         // invariant failures found while running: "inv|signature|detail"
    final Map<String, JsonObject> shapes = new LinkedHashMap<>();   // decision shape -> first example (full message)
    final Set<String> logLines = new LinkedHashSet<>();
    JsonObject lastState;             // state of the last message that had one
    JsonObject gameOver;
    int testId = -1;
    boolean castChosen, castSeen, resolvedSeen, castCancelled, concededByUs, notCastReason;
    String castLabel = "";
    int castTurn = -1;
    final List<String> activated = new ArrayList<>();
    final Set<String> skipped = new java.util.HashSet<>();
    final List<String> castWindowKinds = new ArrayList<>();   // decision kinds asked between the cast and the empty stack after it
    final List<JsonObject> windowDecisions = new ArrayList<>();
    boolean inWindow = false;
    boolean attackDone = false, attackOffered = false;
    int attackTries = 0;
    int decisions = 0;
    final Map<String, Integer> repeats = new HashMap<>();
    final Map<String, Integer> asked = new HashMap<>();     // prompt key -> times asked (escalation after a refused answer)
    final Map<String, Set<String>> clicked = new HashMap<>(); // target prompt -> entities clicked (toggled on)
    final List<String> pendingClicks = Collections.synchronizedList(new ArrayList<>());   // clicks not yet seen on a cast
    final List<JsonObject> fidelity = Collections.synchronizedList(new ArrayList<>());     // per cast of the test card's SAs
    int targetDecisions = 0, targetPicks = 0;
    boolean okFlagged = false, headerFlagged = false;
    int refusedWithReason = 0;   // R15 sweep (G-9): target questions that came back with Forge's refusal as "lastError"
    // R15 sweep: the trigger phase (death, another creature entering / dying, casting a spell, upkeep, end step)
    Map<String, String> trigFamilies;                                   // family -> the Oracle sentence (null = not computed yet)
    String extStage = "";                                               // "", wait, enter, cast, anotherDies, dies, done
    final Set<String> provoked = new LinkedHashSet<>();                 // families the trigger phase provoked
    final Set<String> trigContext = new LinkedHashSet<>();              // what the last provoking action was for
    final Map<String, Integer> trigSeen = new LinkedHashMap<>();        // family -> triggers of the test card seen on the stack
    final Map<String, List<String>> trigAsked = new LinkedHashMap<>();  // family -> kinds asked by the test card ("*" = optional)
    final Set<Integer> trigStackIds = new java.util.HashSet<>();
    String wantTarget;      // the entity the target handler picks next (Bolt on our own Bears, Chandra -X on the test card)
    Integer wantNumber;     // the X the number handler picks next (Chandra -X)
    boolean boltedTest;     // the trigger phase's Lightning Bolt hit the test card (3 damage marked)
    /** Aftermath back half: the card starts in the graveyard and is cast from there (its only cast option). */
    boolean aftermathYard;
    String lastClick;
    final Set<String> refused = new java.util.HashSet<>();
    volatile boolean zeroX = false;
    volatile boolean declined = false;   // X = 0 was chosen: damage / counters of 0 change nothing
    JsonArray castOptions;
    /** Which way to cast the card (0-based among its cast options: split half, adventure, face), -1 = by policy. */
    int half = -1;

    CardSweepPolicy(String policy, String testName, long seed, AtomicBoolean done) {
        super(new ArrayList<>());
        this.policy = policy;
        this.testName = testName;
        this.rnd = new Random(seed * 7919L + policy.hashCode() * 31L + testName.hashCode());
        this.done = done;
    }

    /** The server-side channel of this seat (to reach Forge's game through its Decider; test only). */
    Channel serverChannel;
    private volatile boolean subscribed = false;

    // ------------------------------------------------------------------ messages

    @Override
    public synchronized JsonObject onMessage(JsonObject msg) {
        String type = str(msg, "type");
        subscribeOnce();
        if (msg.has("state") && msg.get("state").isJsonObject()) lastState = msg.getAsJsonObject("state");
        try { trackTriggers(msg); } catch (RuntimeException e) { problems.add("1|policy-exception|trackTriggers " + e); }   // R15 sweep
        if (msg.has("log") && msg.get("log").isJsonArray()) for (JsonElement e : msg.getAsJsonArray("log")) {
            if (logLines.size() < 4000) logLines.add(e.isJsonPrimitive() ? e.getAsString() : e.toString());
        }
        switch (type) {
            case "autoDecided" -> autoDecided.add(str(msg, "decision") + ": " + str(msg, "detail"));
            case "error" -> errors.add(str(msg, "error"));
            case "notice" -> notices.add(str(msg, "text"));
            case "gameOver" -> gameOver = msg;
            default -> { }
        }
        if (!"decision".equals(type)) return null;
        decisions++;
        decisionsAnswered++;
        recordShape(msg);
        checkClarity(msg);   // R15 sweep (P19, P20)
        JsonObject reply;
        try {
            reply = decideSweep(msg);
        } catch (RuntimeException e) {
            problems.add("1|policy-exception|" + e);
            reply = concede();
        }
        JsonObject entry = new JsonObject();
        entry.addProperty("n", decisions);
        entry.addProperty("kind", str(msg, "kind"));
        entry.addProperty("prompt", cut(str(msg, "prompt"), 120));
        entry.addProperty("min", msg.get("min").getAsInt());
        entry.addProperty("max", msg.get("max").getAsInt());
        entry.addProperty("options", msg.getAsJsonArray("options").size());
        if (msg.has("source") && msg.get("source").isJsonObject()) entry.addProperty("source", str(msg.getAsJsonObject("source"), "name"));
        if (msg.has("lastError")) entry.addProperty("lastError", cut(str(msg, "lastError"), 120));
        if (msg.has("lastError") && "target".equals(str(msg, "kind"))) refusedWithReason++;   // R15 sweep (G-9)
        JsonObject r = reply.deepCopy();
        if (r.has("choose")) {   // the labels of what was chosen, for a person reading the log
            JsonArray labels = new JsonArray();
            for (JsonElement e : r.getAsJsonArray("choose")) {
                int id = e.getAsInt();
                if (id >= 0 && id < msg.getAsJsonArray("options").size()) labels.add(cut(str(msg.getAsJsonArray("options").get(id).getAsJsonObject(), "label"), 60));
            }
            r.add("labels", labels);
        }
        r.remove("seq");
        entry.add("reply", r);
        if (log.size() < 400) log.add(entry);
        if (inWindow) {
            if (!"priority".equals(str(msg, "kind")) && !"payMana".equals(str(msg, "kind"))) {
                castWindowKinds.add(str(msg, "kind"));
                JsonObject w = new JsonObject();
                w.addProperty("kind", str(msg, "kind"));
                w.addProperty("min", msg.get("min").getAsInt());
                w.addProperty("max", msg.get("max").getAsInt());
                w.addProperty("prompt", str(msg, "prompt"));
                w.addProperty("hasOk", hasButton(msg, "ok"));
                w.addProperty("hasNone", option(msg, "None") >= 0);
                w.addProperty("hasCancel", hasButton(msg, "cancel"));
                w.addProperty("options", msg.getAsJsonArray("options").size());
                windowDecisions.add(w);
            }
        }
        creditDecision(msg);   // R15 sweep
        return reply;
    }

    // ------------------------------------------------------------------ R15 sweep: the trigger phase

    /** Count each new trigger of the test card on the stack for the family it belongs to (see creditFamilies). */
    private void trackTriggers(JsonObject msg) {
        if (testId < 0 || !castSeen || !msg.has("state") || !msg.get("state").isJsonObject()) return;
        if (trigFamilies == null) trigFamilies = CardSweep.triggerFamilies(testName, half);
        if (trigFamilies.isEmpty()) return;
        JsonObject st = msg.getAsJsonObject("state");
        if (!st.has("stack")) return;
        for (JsonElement e : st.getAsJsonArray("stack")) {
            JsonObject si = e.getAsJsonObject();
            if (si.has("spell") && si.get("spell").getAsBoolean()) continue;
            if (!si.has("source") || !si.get("source").isJsonObject() || !si.getAsJsonObject("source").has("id")
                    || si.getAsJsonObject("source").get("id").getAsInt() != testId) continue;
            if (!si.has("id") || !trigStackIds.add(si.get("id").getAsInt())) continue;
            for (String f : creditFamilies(st)) trigSeen.merge(f, 1, Integer::sum);
        }
    }

    /** The families a trigger / question of the test card belongs to now: the phase's (upkeep, end step), else what the trigger phase just provoked. */
    private List<String> creditFamilies(JsonObject st) {
        List<String> out = new ArrayList<>();
        if (trigFamilies == null || st == null) return out;
        String ph = str(st, "phase");
        if (ph.equals("COMBAT_BEGIN") && trigFamilies.containsKey("COMBAT")) out.add("COMBAT");
        else if (ph.equals("UPKEEP") && trigFamilies.containsKey("UPKEEP")) out.add("UPKEEP");
        else if (ph.equals("END_OF_TURN") && trigFamilies.containsKey("END_STEP")) out.add("END_STEP");
        else out.addAll(trigContext);
        return out;
    }

    private void creditDecision(JsonObject d) {
        if (trigFamilies == null || trigFamilies.isEmpty() || !castSeen || !d.has("source") || !d.get("source").isJsonObject()) return;
        JsonObject src = d.getAsJsonObject("source");
        if (!src.has("id") || src.get("id").getAsInt() != testId) return;
        String k = str(d, "kind");
        if (k.equals("priority")) return;
        if (k.equals("payMana") && !(str(d, "prompt").contains("optional") && hasButton(d, "cancel"))) return;   // "you may pay {4}": an optional payment
        boolean optional = k.equals("confirm") || k.equals("payMana") || d.get("min").getAsInt() == 0 || hasButton(d, "ok") && k.equals("target")
                || option(d, "None") >= 0 || (k.equals("select") && hasButton(d, "cancel"));
        for (String f : creditFamilies(d.has("state") && d.get("state").isJsonObject() ? d.getAsJsonObject("state") : lastState)) {
            List<String> l = trigAsked.computeIfAbsent(f, x -> new ArrayList<>());
            if (l.size() < 6) l.add(k + (optional ? "*" : ""));
        }
    }

    /**
     * After the main flow (cast, abilities, attack): provoke the card's triggers with the scenario's own cards. Upkeep / end
     * step: stay until our next turn. Another creature enters / you cast a creature spell: cast Grizzly Bears from hand. You
     * cast an instant / sorcery / noncreature spell: Divination. Another creature dies: Lightning Bolt on our own Grizzly
     * Bears. The card dies: Chandra Nalaar's -X with X = its toughness (up to 6). Then concede.
     */
    private JsonObject extended(JsonObject d, JsonObject state, String zone, int turn) {
        if (trigFamilies == null) trigFamilies = CardSweep.triggerFamilies(testName, half);
        if (trigFamilies.isEmpty() || !castSeen) return concede();
        JsonArray opts = d.getAsJsonArray("options");
        boolean myMain = "You".equals(str(state, "activePlayer")) && str(state, "phase").startsWith("MAIN");
        int players = state.getAsJsonArray("players").size();
        boolean out = zone.equals("battlefield");
        for (int guard = 0; guard < 10; guard++) {
            switch (extStage) {
                case "" -> extStage = trigFamilies.containsKey("UPKEEP") || trigFamilies.containsKey("END_STEP") || trigFamilies.containsKey("COMBAT") ? "wait" : "land";
                case "wait" -> {
                    if (!out) { extStage = "land"; continue; }
                    boolean combatSeen = !trigFamilies.containsKey("COMBAT") || str(state, "phase").equals("MAIN2") || turn >= castTurn + 2 * players;
                    if (turn < castTurn + players || !myMain || !combatSeen) return chooseIds(d, List.of(0));
                    if (trigFamilies.containsKey("UPKEEP")) provoked.add("UPKEEP");
                    if (trigFamilies.containsKey("END_STEP")) provoked.add("END_STEP");
                    if (trigFamilies.containsKey("COMBAT")) provoked.add("COMBAT");
                    extStage = "land";
                }
                case "land" -> {   // landfall: play the Forest from hand (no land was played by the scenario's human)
                    if (!trigFamilies.containsKey("LANDFALL") || !out) { extStage = "enter"; continue; }
                    if (!myMain) return chooseIds(d, List.of(0));
                    extStage = "enter";
                    int id = -1;
                    for (JsonElement e : opts) {
                        JsonObject o = e.getAsJsonObject();
                        if (str(o, "label").startsWith("Play Forest") && o.has("card") && "Forest".equals(str(o.getAsJsonObject("card"), "name"))) { id = o.get("id").getAsInt(); break; }
                    }
                    if (id < 0) { problems.add("0|trigger-not-provoked:LANDFALL|no Play Forest option"); continue; }
                    trigContext.clear();
                    trigContext.add("LANDFALL");
                    provoked.add("LANDFALL");
                    return chooseIds(d, List.of(id));
                }
                case "enter" -> {
                    boolean ent = trigFamilies.containsKey("ANOTHER_ENTERS"), cast = trigFamilies.containsKey("CAST");
                    if (!(ent || cast) || !out) { extStage = "cast"; continue; }
                    if (!myMain) return chooseIds(d, List.of(0));
                    extStage = "cast";
                    int id = castOption(opts, "Grizzly Bears");
                    if (id < 0) continue;
                    trigContext.clear();
                    if (ent) { provoked.add("ANOTHER_ENTERS"); trigContext.add("ANOTHER_ENTERS"); }
                    if (cast) { provoked.add("CAST"); trigContext.add("CAST"); }
                    return chooseIds(d, List.of(id));
                }
                case "cast" -> {
                    if (!trigFamilies.containsKey("CAST") || !out || trigSeen.containsKey("CAST")) { extStage = "anotherDies"; continue; }
                    if (!myMain) return chooseIds(d, List.of(0));
                    extStage = "anotherDies";
                    int id = castOption(opts, "Divination");
                    if (id < 0) continue;
                    trigContext.clear();
                    trigContext.add("CAST");
                    provoked.add("CAST");
                    return chooseIds(d, List.of(id));
                }
                case "anotherDies" -> {
                    extStage = "dies";
                    if (!trigFamilies.containsKey("ANOTHER_DIES") || !out) continue;
                    String bears = ownCreature(state, "Grizzly Bears");
                    int id = castOption(opts, "Lightning Bolt");
                    if (bears == null || id < 0) continue;
                    trigContext.clear();
                    trigContext.add("ANOTHER_DIES");
                    provoked.add("ANOTHER_DIES");
                    wantTarget = bears;
                    return chooseIds(d, List.of(id));
                }
                case "dies" -> {
                    if (!trigFamilies.containsKey("DIES") || !out) { extStage = "done"; continue; }
                    if (!myMain) return chooseIds(d, List.of(0));
                    extStage = "done";
                    int tough = toughness(state);
                    int id = -1;
                    for (JsonElement e : opts) {
                        JsonObject o = e.getAsJsonObject();
                        String text = str(o, "label") + " " + str(o, "ability");
                        if (str(o, "label").startsWith("Activate ") && o.has("card") && "Chandra Nalaar".equals(str(o.getAsJsonObject("card"), "name"))
                                && text.contains("X damage to target creature")) { id = o.get("id").getAsInt(); break; }
                    }
                    int bolt = castOption(opts, "Lightning Bolt");
                    if (tough > 6 && tough <= 9 && id >= 0 && bolt >= 0) {   // too tough for Chandra alone: Bolt it first (3 damage), then -X
                        extStage = "dies";
                        boltedTest = true;
                        trigContext.clear();
                        trigContext.add("DIES");
                        wantTarget = "c:" + testId;
                        return chooseIds(d, List.of(bolt));
                    }
                    if (boltedTest) tough -= 3;
                    if (tough < 1 || tough > 6 || id < 0) { problems.add("0|trigger-not-provoked:DIES|toughness " + tough + (id < 0 ? ", no Chandra Nalaar -X option" : "")); continue; }
                    trigContext.clear();
                    trigContext.add("DIES");
                    provoked.add("DIES");
                    wantTarget = "c:" + testId;
                    wantNumber = tough;
                    return chooseIds(d, List.of(id));
                }
                default -> { return concede(); }
            }
        }
        return concede();
    }

    /** The priority option that casts the named card from hand (affordable), or -1. */
    private static int castOption(JsonArray opts, String name) {
        for (JsonElement e : opts) {
            JsonObject o = e.getAsJsonObject();
            if (!str(o, "label").startsWith("Cast " + name) || !o.has("card") || !name.equals(str(o.getAsJsonObject("card"), "name"))) continue;
            if (o.has("affordable") && !o.get("affordable").getAsBoolean()) continue;
            return o.get("id").getAsInt();
        }
        return -1;
    }

    /** "c:<id>" of a creature with this name that You control, other than the test card, or null. */
    private String ownCreature(JsonObject state, String name) {
        JsonObject you = playerOf(state, "You");
        if (you == null || !you.has("battlefield")) return null;
        for (JsonElement c : you.getAsJsonArray("battlefield")) {
            JsonObject cj = c.getAsJsonObject();
            if (name.equals(str(cj, "name")) && cj.has("id") && cj.get("id").getAsInt() != testId) return "c:" + cj.get("id").getAsInt();
        }
        return null;
    }

    private int toughness(JsonObject state) {
        for (JsonElement p : state.getAsJsonArray("players")) {
            JsonObject pl = p.getAsJsonObject();
            if (!pl.has("battlefield")) continue;
            for (JsonElement c : pl.getAsJsonArray("battlefield")) {
                JsonObject cj = c.getAsJsonObject();
                if (cj.has("id") && cj.get("id").getAsInt() == testId) return cj.has("toughness") ? cj.get("toughness").getAsInt() : -1;
            }
        }
        return -1;
    }

    private static String cut(String s, int n) { return s.length() <= n ? s : s.substring(0, n) + "..."; }

    private boolean mojibakeFlagged, stackSourceFlagged;

    /**
     * Invariant 7 (R15 sweep): P19, no UTF-8 text read as Latin-1 / cp1252 anywhere in a decision (e.g. "Plains" + U+00C3 U+2014 + "2" for "Plains x2"); P20, a question that lists spells on the stack (Dualcaster Mage) says which card asks ("source").
     */
    private void checkClarity(JsonObject d) {
        String raw = d.toString();
        int at = -1;   // U+00C3 + a second byte char (the times sign...), U+00E2 U+20AC (dashes, quotes, bullets), U+00C2 + nbsp / degree
        java.util.regex.Matcher mm = java.util.regex.Pattern.compile("\u00c3[\u0080-\u00bf\u2014\u0152-\u203a]|\u00e2\u20ac|\u00c2[\u00a0-\u00bf]").matcher(raw);
        if (mm.find()) at = mm.start();
        if (at >= 0 && !mojibakeFlagged) {
            mojibakeFlagged = true;
            problems.add("7|mojibake|decision text has UTF-8 read as cp1252: ..." + raw.substring(Math.max(0, at - 40), Math.min(raw.length(), at + 30)));
        }
        boolean stackList = false;
        for (JsonElement e : d.getAsJsonArray("options")) if (e.getAsJsonObject().has("stackId")) stackList = true;
        if (stackList && !d.has("source") && !"priority".equals(str(d, "kind")) && !stackSourceFlagged) {
            stackSourceFlagged = true;
            problems.add("7|stack-target-no-source|a question listing spells on the stack does not say which card asks: " + cut(str(d, "prompt"), 100));
        }
    }

    JsonObject boardState;   // the state when the human conceded (a player who concedes leaves the game, and their cards go)

    JsonObject endState() { return boardState != null ? boardState : lastState; }

    private JsonObject concede() {
        if (!concededByUs) boardState = lastState;
        concededByUs = true;
        done.set(true);
        JsonObject r = new JsonObject();
        r.addProperty("concede", true);
        return r;
    }

    // ------------------------------------------------------------------ the policy

    private JsonObject decideSweep(JsonObject d) {
        String kind = str(d, "kind");
        // loop / runaway guards (invariant 1: a stuck question)
        String key = kind + "|" + str(d, "prompt") + "|" + d.getAsJsonArray("options").size();
        int rep = repeats.merge(key, 1, Integer::sum);
        if (!"priority".equals(kind) && rep > 30) {
            problems.add("1|loop:" + kind + "|asked the same question " + rep + " times: " + cut(str(d, "prompt"), 100));
            return concede();
        }
        if (decisions > 700) {
            problems.add("1|runaway|more than 700 decisions in one scenario");
            return concede();
        }
        if (System.currentTimeMillis() - startedAt > 240_000) {
            problems.add("1|slow|scenario still running after 240 s");
            return concede();
        }
        if (d.has("state") && testId < 0) findTestCard(d.getAsJsonObject("state"));
        // invariant 7 (R15 sweep, G-12): "Do you want to pay 0 life?" is not a question (No only takes the spell back)
        if ("confirm".equals(kind) && str(d, "prompt").matches("(?s).*\\bpay 0 (life|energy)\\b.*") && !zeroPayFlagged) {
            zeroPayFlagged = true;
            problems.add("7|zero-payment-asked|asked to confirm paying nothing: " + cut(str(d, "prompt"), 100));
        }
        return switch (kind) {
            case "priority" -> priority(d);
            case "payMana" -> payMana(d);
            case "mulligan" -> chooseIds(d, List.of(Math.max(0, option(d, "Keep"))));
            case "attack" -> attack(d);
            case "block" -> chooseIds(d, List.of());
            case "target" -> target(d);
            case "divide" -> divide(d);
            case "assignDamage" -> chooseIds(d, List.of(Math.max(0, buttonId(d, "ok"))));
            case "number" -> number(d);
            case "text" -> text(d);
            default -> generic(d);
        };
    }

    private void findTestCard(JsonObject state) {
        JsonObject you = playerOf(state, "You");
        if (you == null || !you.has("hand")) return;
        if (!state.has("turn") || state.get("turn").getAsInt() < 1) return;   // mulligans: the deck's own opening hand
        String first = firstFace(testName);
        for (JsonElement e : you.getAsJsonArray("hand")) {
            JsonObject c = e.getAsJsonObject();
            String n = str(c, "name");
            if (n.equalsIgnoreCase(testName) || n.equalsIgnoreCase(first) || firstFace(n).equalsIgnoreCase(first)) { testId = c.get("id").getAsInt(); return; }
        }
        if (aftermathYard && you.has("graveyard") && you.get("graveyard").isJsonArray()) {   // R15 sweep: aftermath back half
            for (JsonElement e : you.getAsJsonArray("graveyard")) {
                JsonObject c = e.getAsJsonObject();
                if (firstFace(str(c, "name")).equalsIgnoreCase(first)) { testId = c.get("id").getAsInt(); return; }
            }
        }
        // a name Forge spells differently: the first non-fodder card of the scenario hand (never the deck's opening hand)
        if (!state.has("turn") || state.get("turn").getAsInt() < 1 || you.getAsJsonArray("hand").size() != CardSweep.FODDER.size() + 1) return;
        for (JsonElement e : you.getAsJsonArray("hand")) {
            JsonObject c = e.getAsJsonObject();
            if (!CardSweep.FODDER.contains(str(c, "name"))) { testId = c.get("id").getAsInt(); return; }
        }
    }

    static String firstFace(String n) {
        int i = n.indexOf(" // ");
        return i < 0 ? n : n.substring(0, i);
    }

    static JsonObject playerOf(JsonObject state, String name) {
        if (state == null || !state.has("players")) return null;
        for (JsonElement e : state.getAsJsonArray("players")) if (name.equals(str(e.getAsJsonObject(), "name"))) return e.getAsJsonObject();
        return null;
    }

    /** Where the test card is now ("hand", "battlefield", "graveyard", "exile", "stack", "command", "" = unknown). */
    String testZone(JsonObject state) {
        if (state == null || testId < 0) return "";
        for (JsonElement s : state.getAsJsonArray("stack")) {
            JsonObject si = s.getAsJsonObject();
            if (si.has("source") && si.getAsJsonObject("source").has("id") && si.getAsJsonObject("source").get("id").getAsInt() == testId
                    && si.has("spell") && si.get("spell").getAsBoolean()) return "stack";
        }
        for (JsonElement p : state.getAsJsonArray("players")) {
            JsonObject pl = p.getAsJsonObject();
            for (String z : List.of("hand", "battlefield", "graveyard", "exile", "command")) {
                if (!pl.has(z) || !pl.get(z).isJsonArray()) continue;
                for (JsonElement c : pl.getAsJsonArray(z)) if (c.getAsJsonObject().has("id") && c.getAsJsonObject().get("id").getAsInt() == testId) return z;
            }
        }
        return "";
    }

    private boolean isTestOption(JsonObject o) {
        if (!o.has("card") || !o.get("card").isJsonObject()) return false;
        JsonObject c = o.getAsJsonObject("card");
        if (c.has("id") && c.get("id").getAsInt() == testId) return true;
        return false;
    }

    private JsonObject priority(JsonObject d) {
        JsonObject state = d.getAsJsonObject("state");
        boolean stackEmpty = state.getAsJsonArray("stack").isEmpty();
        int turn = state.get("turn").getAsInt();
        String zone = testZone(state);
        JsonArray opts = d.getAsJsonArray("options");
        if (inWindow && stackEmpty && (resolvedSeen || !zone.equals("stack"))) inWindow = false;   // the cast (and its ETB) is over
        if (stackEmpty) pendingClicks.clear();   // R15 sweep: clicks of an activation that was taken back (declined cost) are not a later trigger's
        if (turn > 7 && (stackEmpty || turn > 9)) {   // never concede over a scenario spell on the stack (Forge NPE, see report)
            if (!castChosen) problems.add("0|not-cast|never offered as a playable spell by turn 7 (zone " + zone + ")");
            return concede();
        }
        // 1. cast / play the card under test
        if (!castChosen) {
            // one half / face per case: choose at sorcery speed, where every way to cast the card is listed in Forge's order
            boolean sorceryTime = stackEmpty && "You".equals(str(state, "activePlayer")) && str(state, "phase").startsWith("MAIN");
            if (half >= 0 && !sorceryTime && turn <= 5) return chooseIds(d, List.of(0));
            List<Integer> casts = new ArrayList<>();
            for (JsonElement e : opts) {
                JsonObject o = e.getAsJsonObject();
                String label = str(o, "label");
                if (isTestOption(o) && (label.startsWith("Cast ") || label.startsWith("Play "))) casts.add(o.get("id").getAsInt());
            }
            if (!casts.isEmpty()) {
                castOptions = new JsonArray();
                Set<String> labels = new java.util.HashSet<>();
                for (int id : casts) {
                    JsonObject o = opts.get(id).getAsJsonObject();
                    JsonObject c = new JsonObject();
                    c.addProperty("label", str(o, "label"));
                    c.addProperty("ability", cut(str(o, "ability"), 140));
                    castOptions.add(c);
                    // two ways to cast the card (split halves, adventure, MDFC faces, alternative costs) must not read alike
                    if (!labels.add(str(o, "label"))) problems.add("7|same-label-cast-options|two different ways to cast the card share the label \""
                            + str(o, "label") + "\" (which half / face / cost is not said)");
                }
                if (half >= 0) {   // a split / adventure / MDFC sweep case: cast exactly this way (or report it missing)
                    int half = aftermathYard ? 0 : this.half;   // R15 sweep: an aftermath back half is the graveyard's only cast
                    if (half >= casts.size()) {
                        problems.add("0|half-not-offered|cast option #" + (half + 1) + " of " + testName + " was not offered (only " + casts.size() + ")");
                        castChosen = true;
                        return concede();
                    }
                    casts = List.of(casts.get(half));
                }
                int pick = switch (policy) {
                    case "minimal" -> casts.get(casts.size() - 1);
                    case "random" -> casts.get(rnd.nextInt(casts.size()));
                    default -> casts.get(0);
                };
                castChosen = true;
                castTurn = turn;
                castLabel = str(opts.get(pick).getAsJsonObject(), "label");
                inWindow = true;
                return chooseIds(d, List.of(pick));
            }
            return chooseIds(d, List.of(0));   // pass until it can be cast (sorcery with a spell on the stack, ...)
        }
        if (castChosen && castLabel.startsWith("Play ") && zone.equals("battlefield")) { castSeen = true; resolvedSeen = true; inWindow = false; }
        if (castChosen && zone.equals("hand") && !castSeen && stackEmpty && !castCancelled) {   // the cast was taken back
            castCancelled = true;
        }
        if (!stackEmpty) return chooseIds(d, List.of(0));   // let things resolve
        if (!stackEmpty) return chooseIds(d, List.of(0));
        // 2. activate the card's abilities (once each, at most 3) while it is on the battlefield
        if (zone.equals("battlefield") && activated.size() < 3) {
            for (JsonElement e : opts) {
                JsonObject o = e.getAsJsonObject();
                String label = str(o, "label");
                if (isTestOption(o) && label.startsWith("Activate ") && !o.has("mana") && !activated.contains(label) && !skipped.contains(label)
                        && !(o.has("affordable") && !o.get("affordable").getAsBoolean())) {
                    if (policy.equals("random") && !skipped.contains(label) && rnd.nextInt(4) == 0) { skipped.add(label); continue; }   // random skips some
                    activated.add(label);
                    inWindow = true;
                    return chooseIds(d, List.of(o.get("id").getAsInt()));
                }
            }
        }
        // 3. attack with it on our next turn (maximal / random), so attack triggers are tested
        boolean creatureOut = zone.equals("battlefield") && isCreature(state);
        if (creatureOut && !attackDone && !policy.equals("minimal") && turn <= castTurn + 2) return chooseIds(d, List.of(0));
        return extended(d, state, zone, turn);   // R15 sweep: the trigger phase (then concede)
    }

    private boolean isCreature(JsonObject state) {
        for (JsonElement p : state.getAsJsonArray("players")) {
            JsonObject pl = p.getAsJsonObject();
            if (!pl.has("battlefield")) continue;
            for (JsonElement c : pl.getAsJsonArray("battlefield")) {
                JsonObject cj = c.getAsJsonObject();
                if (cj.has("id") && cj.get("id").getAsInt() == testId) return cj.has("power");
            }
        }
        return false;
    }

    private JsonObject attack(JsonObject d) {
        List<Integer> ids = new ArrayList<>();
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (isTestOption(o)) { attackOffered = true; if (ids.isEmpty()) ids.add(o.get("id").getAsInt()); }
        }
        if (attackOffered) attackDone = true;
        if (policy.equals("minimal") || (policy.equals("random") && rnd.nextBoolean())) ids.clear();
        if (!ids.isEmpty()) inWindow = true;
        attackTries = str(d, "prompt").contains("invalid") ? attackTries + 1 : 0;
        ids.addAll(CardSweep.mustAttack(d, ids, attackTries));   // creatures that must attack (goad...): a legal attack, like a player would
        return chooseIds(d, ids);
    }

    private JsonObject payMana(JsonObject d) {
        boolean canPay = !d.has("canPay") || d.get("canPay").getAsBoolean();
        int ok = buttonId(d, "ok"), cancel = buttonId(d, "cancel");
        if (canPay && ok >= 0) return chooseIds(d, List.of(ok));
        // nothing auto-payable: spend floating mana if offered, else cancel
        int pool = -1;
        for (JsonElement e : d.getAsJsonArray("options")) if (str(e.getAsJsonObject(), "label").startsWith("Use {")) { pool = e.getAsJsonObject().get("id").getAsInt(); break; }
        int key = asked.merge("pay|" + str(d, "prompt"), 1, Integer::sum);
        if (pool >= 0 && key < 10) return chooseIds(d, List.of(pool));
        if (cancel >= 0) return chooseIds(d, List.of(cancel));
        return chooseIds(d, List.of(0));
    }

    /** Target prompts are one click at a time: remember what was clicked per prompt, never toggle it off by accident. */
    private boolean refusalFlagged, zeroPayFlagged;   // R15 sweep (G-9, G-12)

    private JsonObject target(JsonObject d) {
        targetDecisions++;
        // invariant 7 (R15 sweep, G-9): after a refused click the question keeps Forge's instruction; the reason is "lastError"
        if (HeadlessGui.refusalReason(str(d, "prompt")) != null && !refusalFlagged) {
            refusalFlagged = true;
            problems.add("7|refusal-replaced-prompt|after a refused target click the prompt is only Forge's error: " + cut(str(d, "prompt"), 100));
        }
        // Forge refused the last click ("Cannot target this card (mana value limit exceeded)"): it is not a target
        if ((str(d, "prompt").contains("Cannot target") || d.has("lastError")) && lastClick != null) {
            pendingClicks.remove(lastClick);
            for (Set<String> m : clicked.values()) m.remove(lastClick);
            refused.add(lastClick);
            lastClick = null;
        }
        String key = str(d, "prompt").replaceAll("(?s)\\s*(?:Parent )?Targeted:.*$", "").replaceAll("\\s*\\(\\d+ more can be targeted\\)", "")
                + "|" + (d.has("source") ? str(d.getAsJsonObject("source"), "name") : "");
        Set<String> mine = clicked.computeIfAbsent(key, k -> new LinkedHashSet<>());
        List<JsonObject> items = new ArrayList<>();
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (o.has("button")) continue;
            String ent = entity(o);
            if (ent != null && !mine.contains(ent) && !refused.contains(ent)) items.add(o);
        }
        if (wantTarget != null) {   // R15 sweep: the trigger phase aims at one entity (our own Bears, the test card)
            String w = wantTarget;
            wantTarget = null;
            for (JsonObject o : items) if (w.equals(entity(o))) { mine.add(w); lastClick = w; return chooseIds(d, List.of(o.get("id").getAsInt())); }
        }
        int ok = buttonId(d, "ok"), cancel = buttonId(d, "cancel");
        boolean fromTest = !d.has("source") || (d.getAsJsonObject("source").has("id") && d.getAsJsonObject("source").get("id").getAsInt() == testId)
                || (!d.getAsJsonObject("source").has("id") && testName.equalsIgnoreCase(str(d.getAsJsonObject("source"), "name")));   // R15 sweep: a token copy (offspring) has the name but not the id
        // invariant 7 (prompt clarity, the Reconstruct History report): with nothing chosen yet, Forge's OK means "no target
        // for this part"; the decision must say so ("skip":true on the OK option), or a player reads it as "confirm"
        if (mine.isEmpty() && ok >= 0 && !d.getAsJsonArray("options").get(ok).getAsJsonObject().has("skip") && !okFlagged) {
            okFlagged = true;
            problems.add("7|ok-not-marked-skip|a target question with no target chosen yet offers OK without \"skip\" (it means: no target for this part): "
                    + cut(str(d, "prompt"), 100));
        }
        JsonObject pick = null;
        switch (policy) {
            case "maximal" -> { if (!items.isEmpty() && mine.size() < 8) pick = items.get(0); }
            case "minimal" -> { if (ok < 0 && !items.isEmpty()) pick = items.get(0); }
            default -> { if (!items.isEmpty() && mine.size() < 6 && !(ok >= 0 && rnd.nextInt(10) < 4)) pick = items.get(rnd.nextInt(items.size())); }
        }
        if (pick != null) {
            String ent = entity(pick);
            mine.add(ent);
            lastClick = ent;
            targetPicks++;
            if (fromTest) pendingClicks.add(ent);
            return chooseIds(d, List.of(pick.get("id").getAsInt()));
        }
        if (ok >= 0) return chooseIds(d, List.of(ok));
        if (cancel >= 0) return chooseIds(d, List.of(cancel));
        return chooseIds(d, List.of(0));
    }

    /** "c:<card id>" for a card (or a spell on the stack: its card), "p:<name>" for a player. */
    static String entity(JsonObject o) {
        if (o.has("card") && o.get("card").isJsonObject() && o.getAsJsonObject("card").has("id")) return "c:" + o.getAsJsonObject("card").get("id").getAsInt();
        if (o.has("player")) return "p:" + str(o, "player");
        return null;
    }

    private JsonObject divide(JsonObject d) {
        JsonArray options = d.getAsJsonArray("options");
        int total = d.get("total").getAsInt();
        int n = options.size();
        int[] min = new int[n], max = new int[n], a = new int[n];
        int left = total;
        for (int i = 0; i < n; i++) {
            JsonObject o = options.get(i).getAsJsonObject();
            min[i] = o.has("min") ? o.get("min").getAsInt() : 0;
            max[i] = o.has("max") ? o.get("max").getAsInt() : total;
            a[i] = min[i];
            left -= a[i];
        }
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < n; i++) order.add(i);
        if (policy.equals("minimal")) Collections.reverse(order);
        if (policy.equals("random")) Collections.shuffle(order, rnd);
        for (int i : order) {
            int give = Math.min(max[i] - a[i], left);
            if (policy.equals("random") && left > 0) give = Math.min(give, 1 + rnd.nextInt(Math.max(1, left)));
            a[i] += give;
            left -= give;
        }
        for (int i = 0; i < n && left > 0; i++) { int g = Math.min(max[i] - a[i], left); a[i] += g; left -= g; }
        JsonObject r = new JsonObject();
        r.addProperty("seq", d.get("seq").getAsInt());
        JsonObject amounts = new JsonObject();
        for (int i = 0; i < n; i++) amounts.addProperty(String.valueOf(i), a[i]);
        r.add("amounts", amounts);
        return r;
    }

    private JsonObject number(JsonObject d) {
        JsonArray opts = d.getAsJsonArray("options");
        if (wantNumber != null) {   // R15 sweep: Chandra Nalaar's -X in the trigger phase
            int want = wantNumber;
            wantNumber = null;
            if (openEnded(d)) {
                JsonObject r = new JsonObject();
                r.addProperty("seq", d.get("seq").getAsInt());
                r.addProperty("number", want);
                return r;
            }
            for (JsonElement e : opts) if (String.valueOf(want).equals(str(e.getAsJsonObject(), "label"))) return chooseIds(d, List.of(e.getAsJsonObject().get("id").getAsInt()));
        }
        int affordable = d.has("affordableMax") ? d.get("affordableMax").getAsInt() : Integer.MAX_VALUE;
        if (openEnded(d)) {
            int min = d.get("min").getAsInt(), max = d.get("max").getAsInt();
            int hi = Math.min(max, Math.min(affordable, min + 6));
            int v = switch (policy) { case "minimal" -> min; case "random" -> min + rnd.nextInt(Math.max(1, hi - min + 1)); default -> hi; };
            JsonObject r = new JsonObject();
            r.addProperty("seq", d.get("seq").getAsInt());
            r.addProperty("number", Math.max(min, v));
            if (Math.max(min, v) == 0) zeroX = true;
            return r;
        }
        List<Integer> nums = new ArrayList<>();
        for (JsonElement e : opts) {
            JsonObject o = e.getAsJsonObject();
            if (o.has("button")) continue;
            if (o.has("affordable") && !o.get("affordable").getAsBoolean() && !policy.equals("random")) continue;
            nums.add(o.get("id").getAsInt());
        }
        if (nums.isEmpty()) for (JsonElement e : opts) if (!e.getAsJsonObject().has("button")) { nums.add(e.getAsJsonObject().get("id").getAsInt()); break; }
        if (nums.isEmpty()) return chooseIds(d, List.of(0));
        // cap the maximal X so a huge X (draw X, mill X) does not run the scenario into the ground
        int maxIdx = Math.min(nums.size() - 1, 8);
        int pick = switch (policy) { case "minimal" -> nums.get(0); case "random" -> nums.get(rnd.nextInt(maxIdx + 1)); default -> nums.get(maxIdx); };
        if ("0".equals(str(opts.get(pick).getAsJsonObject(), "label"))) zeroX = true;
        return chooseIds(d, List.of(pick));
    }

    private JsonObject text(JsonObject d) {
        JsonObject r = new JsonObject();
        r.addProperty("seq", d.get("seq").getAsInt());
        String init = str(d, "initial");
        if (d.has("numeric") && d.get("numeric").getAsBoolean()) init = init.matches("-?\\d+") ? init : "1";
        r.addProperty("text", init.isEmpty() ? "Island" : init);
        return r;
    }

    /** choose / select / confirm / order / libraryTop / libraryBottom / chooseAbility / convoke / input:* ... */
    private JsonObject generic(JsonObject d) {
        String kind = str(d, "kind");
        JsonArray opts = d.getAsJsonArray("options");
        int min = d.get("min").getAsInt(), max = d.get("max").getAsInt();
        List<Integer> items = new ArrayList<>();
        int none = -1, ok = -1, cancel = -1;
        for (JsonElement e : opts) {
            JsonObject o = e.getAsJsonObject();
            String label = str(o, "label");
            int id = o.get("id").getAsInt();
            if (o.has("button")) {
                String b = str(o, "button");
                if (b.equals("ok")) ok = id; else if (b.equals("cancel") || b.equals("pass")) cancel = id;
                continue;
            }
            if (label.equals("None")) { none = id; continue; }
            if (label.startsWith("--")) {   // Forge's group headers ("--CARDS IN STACK:--", "--PERMANENTS:-- (#-1)"): not a choice
                if (!headerFlagged) {
                    headerFlagged = true;
                    problems.add("7|header-row-selectable|a list question offers Forge's group header \"" + cut(label, 40)
                            + "\" as a selectable option (choosing it changes nothing and the question comes back)");
                }
                continue;
            }
            items.add(id);
        }
        String pkey = kind + "|" + str(d, "prompt");
        int times = asked.merge(pkey, 1, Integer::sum);
        boolean targetList = kind.equals("choose") && str(d, "prompt").toLowerCase().contains("target");
        if (targetList) {   // Forge's list-style targeting (spells on the stack): one pick per question, then "Done choosing targets"
            Set<String> mine = clicked.computeIfAbsent("list|" + str(d, "prompt"), k -> new LinkedHashSet<>());
            List<Integer> fresh = new ArrayList<>();
            for (int id : items) {
                String ent = entity(opts.get(id).getAsJsonObject());
                if (ent == null || !mine.contains(ent)) fresh.add(id);
            }
            boolean pickNow = !fresh.isEmpty() && (policy.equals("maximal") || mine.isEmpty() || (policy.equals("random") && rnd.nextBoolean()));
            if (castChosen && !castSeen && mine.isEmpty() && !fresh.isEmpty()) pickNow = true;   // a cancel here would take the cast back
            if (pickNow) {
                int id = policy.equals("random") ? fresh.get(rnd.nextInt(fresh.size())) : fresh.get(0);
                String ent = entity(opts.get(id).getAsJsonObject());
                if (ent != null) { mine.add(ent); pendingClicks.add(ent); targetPicks++; }
                return chooseIds(d, List.of(id));
            }
            if (ok >= 0) return chooseIds(d, List.of(ok));
            if (none >= 0) return chooseIds(d, List.of(none));
            if (cancel >= 0) return chooseIds(d, List.of(cancel));
        }
        if (kind.equals("confirm") || kind.equals("chooseAbility") || (kind.startsWith("input:") && items.isEmpty())) {
            if (opts.size() == 1) return chooseIds(d, List.of(0));
            // a cost question while the card is being cast ("pay 5 life?"): No would take the cast back; the card must be tested
            if (kind.equals("confirm") && castChosen && !castSeen && inWindow) return chooseIds(d, List.of(0));
            int pick = switch (policy) {
                case "minimal" -> kind.equals("chooseAbility") ? (items.isEmpty() ? 0 : items.get(items.size() - 1)) : opts.size() - 1;
                case "random" -> rnd.nextInt(kind.equals("chooseAbility") && !items.isEmpty() ? items.size() : opts.size());
                default -> 0;
            };
            if (kind.equals("chooseAbility") && policy.equals("random") && !items.isEmpty()) pick = items.get(pick);
            if (kind.equals("confirm") && times > 8 && opts.size() > 1) pick = opts.size() - 1;   // R15 sweep: a player stops repeating (Ad Nauseam)
            boolean fromTestSrc = d.has("source") && d.get("source").isJsonObject() && d.getAsJsonObject("source").has("id")
                    && d.getAsJsonObject("source").get("id").getAsInt() == testId;   // R15 sweep: a trigger's "you may" outside the cast window
            if (kind.equals("confirm") && pick != 0 && (inWindow || fromTestSrc)) declined = true;   // "you may ...": No, so the effect may not happen
            return chooseIds(d, List.of(pick));
        }
        if (kind.equals("convoke")) return chooseIds(d, List.of(ok >= 0 ? ok : 0));
        if (d.has("ordered") && min == max && min == opts.size()) {
            List<Integer> all = new ArrayList<>();
            for (int i = 0; i < opts.size(); i++) all.add(i);
            if (policy.equals("minimal")) Collections.reverse(all);
            if (policy.equals("random")) Collections.shuffle(all, rnd);
            return chooseIds(d, all);
        }
        if (items.isEmpty()) {
            if (ok >= 0) return chooseIds(d, List.of(ok));
            if (none >= 0 && min <= 1) return chooseIds(d, List.of(none));
            if (cancel >= 0 && min <= 1) return chooseIds(d, List.of(cancel));
            List<Integer> first = new ArrayList<>();
            for (int i = 0; i < Math.max(min, 0) && i < opts.size(); i++) first.add(i);
            return chooseIds(d, first);
        }
        int realMax = Math.min(max, items.size());
        int realMin = Math.min(min, realMax);
        int count;
        switch (policy) {
            case "minimal" -> {
                // "you may put ... on a creature you control": Forge's Cancel is the "no" while the spell resolves
                if (kind.equals("select") && cancel >= 0 && castSeen && times <= 2) return chooseIds(d, List.of(cancel));
                if (realMin == 0 || (min <= 1 && none >= 0)) {
                    if (none >= 0 && times <= 2) return chooseIds(d, List.of(none));
                    if (realMin == 0 && times <= 2) return chooseIds(d, List.of());
                }
                count = Math.max(realMin, Math.min(realMax, times - 1));   // escalate if Forge refused the answer
            }
            case "random" -> {
                if (none >= 0 && rnd.nextInt(5) == 0 && times <= 2 && min <= 1) return chooseIds(d, List.of(none));
                count = realMin + rnd.nextInt(Math.max(1, realMax - realMin + 1));
                if (times > 3) count = Math.max(count, Math.min(realMax, times - 2));
            }
            default -> count = realMax;
        }
        count = Math.max(Math.min(count, realMax), 0);
        if (count == 0 && min > 0) count = Math.min(1, realMax);
        List<Integer> picks = new ArrayList<>(items);
        if (policy.equals("random")) Collections.shuffle(picks, rnd);
        if (policy.equals("minimal")) Collections.reverse(picks);
        picks = new ArrayList<>(picks.subList(0, count));
        if (d.has("ordered") && !policy.equals("random")) Collections.sort(picks);
        return chooseIds(d, picks);
    }

    private JsonObject chooseIds(JsonObject d, List<Integer> ids) {
        if (done.get() && !concededByUs) return concede();
        return choose(d, ids);
    }

    static int buttonId(JsonObject d, String which) {
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (which.equals(str(o, "button"))) return o.get("id").getAsInt();
        }
        return -1;
    }

    static boolean hasButton(JsonObject d, String which) { return buttonId(d, which) >= 0; }

    static int option(JsonObject d, String label) {
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (label.equalsIgnoreCase(str(o, "label"))) return o.get("id").getAsInt();
        }
        return -1;
    }

    // ------------------------------------------------------------------ decision shapes (table fixtures)

    /** kind + the decision's extra fields + the keys its options carry + its buttons: one example per shape. */
    static String shapeOf(JsonObject d) {
        Set<String> top = new java.util.TreeSet<>(d.keySet());
        top.removeAll(Set.of("type", "seq", "state", "log", "prompt", "options", "min", "max", "kind", "lastError", "autoPassed", "smartStops", "undo", "stop"));
        Set<String> optKeys = new java.util.TreeSet<>(), buttons = new java.util.TreeSet<>();
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            optKeys.addAll(o.keySet());
            if (o.has("button")) buttons.add(str(o, "button"));
        }
        optKeys.removeAll(Set.of("id", "label"));
        int min = d.get("min").getAsInt(), max = d.get("max").getAsInt();
        String card = min == max ? (min == 1 ? "one" : "exactly") : (min == 0 ? "upto" : "range");
        return str(d, "kind") + "|" + card + "|" + String.join(",", top) + "|" + String.join(",", optKeys) + "|" + String.join(",", buttons);
    }

    private void recordShape(JsonObject d) {
        String s = shapeOf(d);
        if (!shapes.containsKey(s)) shapes.put(s, d.deepCopy());
    }

    // ------------------------------------------------------------------ invariant 3: watch Forge's own game (test only)

    private void subscribeOnce() {
        if (subscribed || serverChannel == null) return;
        Decider dec = Decider.forChannel(serverChannel);
        if (dec == null || dec.game() == null) return;
        subscribed = true;
        dec.game().subscribeToEvents(new Watch(dec.game()));
    }

    /** What one cast/activation/trigger of the test card targeted, and the targets' state before and after it resolved. */
    final class Cast {
        final int saId;
        final String what;
        final Set<String> recorded = new LinkedHashSet<>();
        final Map<String, String> apiOf = new LinkedHashMap<>();
        final Map<String, String> before = new LinkedHashMap<>();
        final List<String> chosen;
        Cast(int saId, String what, List<String> chosen) { this.saId = saId; this.what = what; this.chosen = chosen; }
    }

    private volatile int controllerId = -1;
    int testControllerId() { return controllerId; }

    private final Map<Integer, Cast> casts = new java.util.concurrent.ConcurrentHashMap<>();

    final class Watch {
        final Game game;
        Watch(Game game) { this.game = game; }

        @com.google.common.eventbus.Subscribe
        public void onEvent(GameEvent ev) {
            try {
                if (ev instanceof GameEventSpellAbilityCast c) onCast(c);
                else if (ev instanceof GameEventSpellResolved r) onResolved(r);
            } catch (RuntimeException e) {
                problems.add("3|watch-exception|" + e);
            }
        }

        private void onCast(GameEventSpellAbilityCast c) {
            if (c.si() == null) return;
            SpellAbility sa = null;
            for (SpellAbilityStackInstance si : game.getStack()) if (si.getId() == c.si().getId()) { sa = si.getSpellAbility(); break; }
            if (sa == null || sa.getHostCard() == null || sa.getHostCard().getId() != testId) return;
            if (sa.isSpell()) castSeen = true;
            List<String> chosen;
            synchronized (pendingClicks) { chosen = new ArrayList<>(pendingClicks); pendingClicks.clear(); }
            Cast k = new Cast(sa.getId(), sa.isSpell() ? "spell" : sa.isTrigger() ? "trigger" : "ability", chosen);
            for (SpellAbility s = sa; s != null; s = s.getSubAbility()) {
                if (s.getTargets() == null) continue;
                String api = s.getApi() == null ? "?" : s.getApi().name();
                for (GameEntity t : s.getTargets().getTargetEntities()) {
                    String ent = t instanceof Card cd ? "c:" + cd.getId() : t instanceof Player p ? "p:" + p.getName() : "e:" + t.getId();
                    k.recorded.add(ent);
                    k.apiOf.putIfAbsent(ent, api);
                    k.before.put(ent, fingerprint(t));
                }
                for (SpellAbility ts : s.getTargets().getTargetSpells()) {
                    if (ts.getHostCard() == null) continue;
                    String ent = "c:" + ts.getHostCard().getId();
                    k.recorded.add(ent);
                    k.apiOf.putIfAbsent(ent, api);
                    k.before.put(ent, fingerprint(ts.getHostCard()));
                }
            }
            casts.put(sa.getId(), k);
            declined = false;
            controllerId = sa.getActivatingPlayer() == null ? -1 : sa.getActivatingPlayer().getId();
            // choice fidelity: what the human clicked for this card's targets == what Forge recorded on the spell and its sub-abilities
            Set<String> ch = new LinkedHashSet<>(chosen);
            JsonObject f = new JsonObject();
            f.addProperty("what", k.what);
            f.addProperty("chosen", String.join(" ", ch));
            f.addProperty("recorded", String.join(" ", k.recorded));
            Set<String> dropped = new LinkedHashSet<>(ch);
            dropped.removeAll(k.recorded);
            Set<String> extra = new LinkedHashSet<>(k.recorded);
            extra.removeAll(ch);
            if (!dropped.isEmpty()) problems.add("3|target-dropped:" + k.what + "|clicked " + dropped + " but Forge recorded " + k.recorded);
            if (!extra.isEmpty() && !ch.isEmpty()) problems.add("3|target-extra:" + k.what + "|Forge recorded " + extra + " that were not clicked (clicked " + ch + ")");
            if (!extra.isEmpty() && ch.isEmpty()) f.addProperty("autoTargeted", String.join(" ", extra));   // Forge's own single-candidate auto-target
            fidelity.add(f);
        }

        private void onResolved(GameEventSpellResolved r) {
            if (r.spell() == null) return;
            if (r.spell().getHostCard() != null && r.spell().getHostCard().getId() == testId) resolvedSeen = true;
            Cast k = casts.remove(r.spell().getId());
            if (k == null) return;
            if (r.hasFizzled()) { problems.add("4|fizzled:" + k.what + "|Forge says the " + k.what + " fizzled (targets " + k.recorded + ")"); return; }
            for (String ent : k.recorded) {
                String api = k.apiOf.getOrDefault(ent, "?");
                if (!CHECKED_APIS.contains(api)) continue;
                String was = k.before.getOrDefault(ent, "");
                if (zeroX || declined) continue;
                if (api.equals("GainControl") && was.contains("|ctl" + testControllerId() + "|")) continue;   // already yours
                if (api.equals("ChangeZone") && was.startsWith("Battlefield|") && entityOf(ent) instanceof Card fc
                        && fc.isInZone(forge.game.zone.ZoneType.Battlefield)) continue;   // flicker: it came back (a new object)
                if ((api.equals("Untap") && was.contains("|tfalse|")) || (api.equals("Tap") && was.contains("|ttrue|"))) continue;   // already so
                if (api.equals("LoseLife") && ent.equals("p:You")) continue;   // R15 sweep: a drain aimed at yourself (Blood Artist: lose 1, gain 1)
                if (api.equals("ChangeZone") && ent.startsWith("p:")) continue;   // R15 sweep: a player who searches / chooses (Intuition, "target player may put Frodo...")
                if (api.equals("GainControl") && ent.startsWith("p:")) continue;   // R15 sweep: the targeted PLAYER gains control (Humble Defector)
                if (api.equals("Counter") && CardSweep.oracleHas(testName, "unless its controller pays")) continue;   // R15 sweep: the passive seat paid (Spell Pierce, Flusterstorm)
                GameEntity e = entityOf(ent);
                String after = e == null ? "gone" : fingerprint(e);
                if (after.equals(k.before.get(ent))) {
                    // R15 sweep: a Pump can change what the fingerprint does not show (colour, "can't block", haste on a hasty
                    // creature: Crimson Wisps, Renegade Tactics): review, not a fidelity failure (the targets were already compared)
                    problems.add((api.equals("Pump") ? "4" : "3") + "|target-unaffected:" + api + "|" + ent + " (" + (e == null ? "?" : e.getName()) + ") targeted by the " + k.what
                            + " (" + api + ") is unchanged after it resolved: " + after);
                }
            }
        }

        private GameEntity entityOf(String ent) {
            if (ent.startsWith("c:")) return game.findById(Integer.parseInt(ent.substring(2)));
            if (ent.startsWith("p:")) for (Player p : game.getRegisteredPlayers()) if (p.getName().equals(ent.substring(2))) return p;
            return null;
        }
    }

    /** Effects whose targets must visibly change when the spell resolves (zone, damage, counters, tapped, life...). */
    static final Set<String> CHECKED_APIS = Set.of(ApiType.ChangeZone.name(), ApiType.Destroy.name(), ApiType.DealDamage.name(),
            ApiType.PutCounter.name(), ApiType.Tap.name(), ApiType.Untap.name(), ApiType.Draw.name(), ApiType.LoseLife.name(),
            ApiType.GainLife.name(), ApiType.Mill.name(), ApiType.Sacrifice.name(), ApiType.Discard.name(), ApiType.Pump.name(),
            ApiType.GainControl.name(), ApiType.Counter.name());

    static String fingerprint(GameEntity e) {
        if (e instanceof Card c) {
            return (c.getZone() == null ? "none" : c.getZone().getZoneType().name()) + "|t" + c.isTapped() + "|d" + c.getDamage()
                    + "|" + c.getCounters() + "|" + c.getNetPower() + "/" + c.getNetToughness() + "|ctl" + (c.getController() == null ? -1 : c.getController().getId())
                    + "|kw" + c.getKeywords().size() + "|att" + (c.getAttachedTo() == null ? -1 : c.getAttachedTo().getId());
        }
        if (e instanceof Player p) {
            return "life" + p.getLife() + "|poison" + p.getPoisonCounters() + "|hand" + p.getCardsIn(forge.game.zone.ZoneType.Hand).size()
                    + "|lib" + p.getCardsIn(forge.game.zone.ZoneType.Library).size() + "|gy" + p.getCardsIn(forge.game.zone.ZoneType.Graveyard).size()
                    + "|bf" + p.getCardsIn(forge.game.zone.ZoneType.Battlefield).size();   // R15 sweep: a sacrificed token leaves no card in the graveyard (Liliana of the Veil)
        }
        return String.valueOf(e);
    }
}
