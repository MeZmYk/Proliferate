// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.LiveTests.check;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Function;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * QA 0.2.1 (agent a6, docs/QA-PLAN-0.2.1.md M2 / M7 / M9): Commander and multiplayer rules on scripted boards
 * (bridge/scenarios/qa-cmd-*.state), every seat a scripted bridge seat unless noted, Forge's real Commander rules.
 *
 *   commander damage 21 (CR 903.10a / 704.6c), partners counted separately, Backgrounds + commander tax per commander,
 *   colour identity (CR 903.4, deck check), a clone of a commander is no commander (903.3), a stolen commander (damage
 *   still counts; its owner chooses the command zone, 903.9a), tuck with "No", a player leaving (800.4a) and the turn order
 *   after it, the monarch (724), the initiative (725), goad (701.15, Forge AI), "each opponent", extra turns (500.7).
 *   qaCmdAiPods (only when named): 4-player AI-vs-AI Commander games with random precons, stall / odd-ending report (M9).
 *
 * Run (own main, from engine/forge/forge-run, classpath = build dir + Forge jar):
 *   java -cp <build>;<forge jar> mtgar.bridge.QaCmdTests <bridge dir> [names...]      (no names = every test but qaCmdAiPods)
 * or register in LiveTests.main: for (String t : QaCmdTests.TESTS) run(t, only, () -> QaCmdTests.run(t));
 */
final class QaCmdTests {
    private QaCmdTests() {}

    static final String[] TESTS = {
        "qaCmdDamage21", "qaCmdPartners21", "qaCmdBackground", "qaCmdColourIdentity", "qaCmdClone", "qaCmdStolen", "qaCmdTuckNo",
        "qaCmdEliminated", "qaCmdMonarch", "qaCmdInitiative", "qaCmdGoad", "qaCmdEachOpponent", "qaCmdExtraTurns",
        "qaCmdRecastDamage", "qaCmdHandNoTax", "qaCmdMonarchOwnTurn",
    };

    public static void main(String[] args) throws Exception {
        LiveTests.bridge = Path.of(args.length > 0 ? args[0] : "../../bridge");
        List<String> only = args.length > 1 ? List.of(args).subList(1, args.length) : List.of();
        LiveGame.initForge();
        for (String t : TESTS) LiveTests.run(t, only, () -> run(t));
        if (only.contains("qaCmdAiPods")) LiveTests.run("qaCmdAiPods", only, QaCmdTests::aiPods);
        System.out.println(LiveTests.failures == 0 ? "ALL QA-CMD TESTS PASSED" : LiveTests.failures + " QA-CMD TEST(S) FAILED");
        System.exit(LiveTests.failures == 0 ? 0 : 1);
    }

    static void run(String name) throws Exception {
        switch (name) {
            case "qaCmdDamage21" -> damage21();
            case "qaCmdPartners21" -> partners21();
            case "qaCmdBackground" -> background();
            case "qaCmdColourIdentity" -> colourIdentity();
            case "qaCmdClone" -> cloneCommander();
            case "qaCmdStolen" -> stolen();
            case "qaCmdTuckNo" -> tuckNo();
            case "qaCmdEliminated" -> eliminated();
            case "qaCmdMonarch" -> monarch();
            case "qaCmdInitiative" -> initiative();
            case "qaCmdGoad" -> goad();
            case "qaCmdEachOpponent" -> eachOpponent();
            case "qaCmdExtraTurns" -> extraTurns();
            case "qaCmdRecastDamage" -> recastDamage();
            case "qaCmdHandNoTax" -> handNoTax();
            case "qaCmdMonarchOwnTurn" -> monarchOwnTurn();
            case "qaCmdAiPods" -> aiPods();
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }

    // ------------------------------------------------------------------ harness

    /** A scripted seat: intents (ScriptPolicy) plus an optional brain that answers first (null = intents / defaults). */
    static final class Seat extends ScriptPolicy {
        final String me;
        final Function<JsonObject, JsonObject> brain;
        final List<JsonObject[]> answered = Collections.synchronizedList(new ArrayList<>());

        Seat(String me, Function<JsonObject, JsonObject> brain, String... intents) {
            super(parse(intents));
            this.me = me;
            this.brain = brain == null ? d -> null : brain;
        }

        static List<JsonObject> parse(String... intents) {
            List<JsonObject> l = new ArrayList<>();
            for (String s : intents) l.add(JsonParser.parseString(s.replace('\'', '"')).getAsJsonObject());
            return l;
        }

        @Override
        protected JsonObject decide(JsonObject d) {
            JsonObject r = brain.apply(d);
            if (r == null) r = super.decide(d);
            answered.add(new JsonObject[] { d, r });
            return r;
        }
    }

    record P(String name, Seat seat) {}

    static JsonObject play(String state, int maxTurns, int maxSeconds, P... seats) throws Exception {
        List<LiveGame.Seat> list = new ArrayList<>();
        for (P p : seats) list.add(new LiveGame.Seat(p.name(), LiveTests.MUTANT_MENACE, p.seat() == null ? null : LiveTests.connect(p.seat())));
        List<String> scenario = Files.readAllLines(LiveTests.bridge.resolve("scenarios").resolve(state));
        long t0 = System.currentTimeMillis();
        JsonObject r = LiveGame.play(LiveTests.decksDir(), list, 42, scenario, forge.game.GameType.Commander, maxTurns, maxSeconds);
        Thread.sleep(400);
        for (P p : seats) if (p.seat() != null) LiveTests.save(p.seat(), p.name());
        System.out.println("  result: winner=" + r.get("winner") + " draw=" + r.get("draw") + " turns=" + r.get("turns")
                + " stoppedBy=" + r.get("stoppedBy") + " timedOut=" + r.get("timedOut") + " eliminated=" + r.get("eliminated")
                + " in " + (System.currentTimeMillis() - t0) + " ms");
        check(!r.has("timedOut"), "the game did not time out");
        check(!r.has("stoppedBy"), "the watchdog did not stop the game: " + r.get("stoppedBy"));
        return r;
    }

    static String str(JsonObject o, String k) { return ScriptPolicy.str(o, k); }
    static boolean is(JsonObject d, String kind) { return kind.equals(str(d, "kind")); }
    static int turn(JsonObject d) { return d.getAsJsonObject("state").get("turn").getAsInt(); }
    static boolean stackEmpty(JsonObject d) { return d.getAsJsonObject("state").getAsJsonArray("stack").isEmpty(); }

    /** Every state the seat saw, in order (decisions and updates that carry one, and the final gameOver). */
    static List<JsonObject> states(ScriptPolicy p) {
        List<JsonObject> out = new ArrayList<>();
        synchronized (p.received()) {
            for (JsonObject m : p.received()) if (m.has("state") && m.get("state").isJsonObject()) out.add(m.getAsJsonObject("state"));
        }
        return out;
    }

    /**
     * The first state of turn t any of the seats saw (seats in order). A seat that has nothing left to do in a turn gets no
     * more states in it (auto-advance), so "the board at the end of turn t" is the first state of turn t + 1.
     */
    static JsonObject firstOfTurn(int t, ScriptPolicy... seats) {
        for (ScriptPolicy p : seats) for (JsonObject s : states(p)) if (s.has("turn") && s.get("turn").getAsInt() == t) return s;
        return null;
    }

    static JsonObject lastState(ScriptPolicy p) {
        List<JsonObject> s = states(p);
        return s.isEmpty() ? null : s.get(s.size() - 1);
    }

    static JsonObject pl(JsonObject state, String name) {
        if (state == null) return null;
        for (JsonElement e : state.getAsJsonArray("players")) if (name.equals(str(e.getAsJsonObject(), "name"))) return e.getAsJsonObject();
        return null;
    }

    static int life(JsonObject state, String who) { return pl(state, who).get("life").getAsInt(); }
    static boolean out(JsonObject state, String who) { JsonObject p = pl(state, who); return p.has("eliminated") && p.get("eliminated").getAsBoolean(); }

    static int count(JsonObject state, String who, String zone, String name) {
        JsonObject p = pl(state, who);
        if (p == null || !p.has(zone) || !p.get(zone).isJsonArray()) return -1;
        int n = 0;
        for (JsonElement e : p.getAsJsonArray(zone)) if (name.equals(str(e.getAsJsonObject(), "name"))) n++;
        return n;
    }

    static JsonObject card(JsonObject state, String who, String zone, String name) {
        JsonObject p = pl(state, who);
        if (p == null || !p.has(zone)) return null;
        for (JsonElement e : p.getAsJsonArray(zone)) if (name.equals(str(e.getAsJsonObject(), "name"))) return e.getAsJsonObject();
        return null;
    }

    /** Combat damage the player took from the commander with this name (0 if none). */
    static int cmdDamage(JsonObject state, String victim, String commander) {
        int n = 0;
        for (JsonElement e : pl(state, victim).getAsJsonArray("commanderDamage"))
            if (commander.equals(str(e.getAsJsonObject(), "commander"))) n += e.getAsJsonObject().get("damage").getAsInt();
        return n;
    }

    static JsonObject commanderEntry(JsonObject state, String who, String name) {
        JsonObject p = pl(state, who);
        if (p == null || !p.has("commanders")) return null;
        for (JsonElement e : p.getAsJsonArray("commanders")) if (name.equals(str(e.getAsJsonObject(), "name"))) return e.getAsJsonObject();
        return null;
    }

    /** All decisions this seat got of a kind (null = any non-priority kind). */
    static List<JsonObject> decisions(Seat s, String kind) {
        List<JsonObject> out = new ArrayList<>();
        synchronized (s.answered) {
            for (JsonObject[] a : s.answered) if (kind == null ? !is(a[0], "priority") : is(a[0], kind)) out.add(a[0]);
        }
        return out;
    }

    static List<JsonObject> commanderMoves(Seat s) {
        List<JsonObject> out = new ArrayList<>();
        for (JsonObject d : decisions(s, null)) if (d.has("commanderMove")) out.add(d);
        return out;
    }

    static int opt(JsonObject d, String... parts) {
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            String l = str(o, "label").toLowerCase();
            boolean all = true;
            for (String p : parts) if (!l.contains(p.toLowerCase())) all = false;
            if (all) return o.get("id").getAsInt();
        }
        return -1;
    }

    static JsonObject pick(JsonObject d, int... ids) {
        JsonObject r = new JsonObject();
        r.addProperty("seq", d.get("seq").getAsInt());
        JsonArray a = new JsonArray();
        for (int id : ids) a.add(id);
        r.add("choose", a);
        return r;
    }

    /** Brain: on an attack question in turn t, attack `defender` with the named creatures (one option per card). */
    static JsonObject attack(JsonObject d, int t, String defender, String... cards) {
        if (!is(d, "attack") || turn(d) != t) return null;
        List<Integer> ids = new ArrayList<>();
        for (String c : cards) {
            for (JsonElement e : d.getAsJsonArray("options")) {
                JsonObject o = e.getAsJsonObject();
                if (!o.has("card")) continue;
                if (c.equals(str(o.getAsJsonObject("card"), "name")) && defender.equals(str(o, "defender"))) { ids.add(o.get("id").getAsInt()); break; }
            }
        }
        check(ids.size() == cards.length, "attack options for " + List.of(cards) + " -> " + defender + " offered: " + labels(d));
        return pick(d, ids.stream().mapToInt(Integer::intValue).toArray());
    }

    static String labels(JsonObject d) {
        List<String> l = new ArrayList<>();
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            l.add(str(o, "label") + (o.has("defender") ? "->" + str(o, "defender") : ""));
        }
        return l.toString();
    }

    /** Active player per turn number, from every state the seat saw. */
    static Map<Integer, String> activeByTurn(ScriptPolicy p) {
        Map<Integer, String> m = new LinkedHashMap<>();
        for (JsonObject s : states(p)) if (s.has("turn") && !str(s, "activePlayer").isEmpty()) m.putIfAbsent(s.get("turn").getAsInt(), str(s, "activePlayer"));
        return m;
    }

    /** Every {"attacker","name","defender"} of AttackersDeclared events the seat saw. */
    static List<JsonObject> attacksSeen(ScriptPolicy p) {
        List<JsonObject> out = new ArrayList<>();
        synchronized (p.received()) { for (JsonObject m : p.received()) findAttacks(m, out); }
        return out;
    }

    private static void findAttacks(JsonElement e, List<JsonObject> out) {
        if (e == null) return;
        if (e.isJsonArray()) for (JsonElement x : e.getAsJsonArray()) findAttacks(x, out);
        else if (e.isJsonObject()) {
            JsonObject o = e.getAsJsonObject();
            if ("AttackersDeclared".equals(str(o, "event")) && o.has("attacks")) {
                for (JsonElement a : o.getAsJsonArray("attacks")) out.add(a.getAsJsonObject());
                return;
            }
            for (Map.Entry<String, JsonElement> en : o.entrySet()) if (!en.getKey().equals("state")) findAttacks(en.getValue(), out);
        }
    }

    static void board(JsonObject s) { if (s != null) MechanicsQaTests.board(wrap(s)); }
    static JsonObject wrap(JsonObject state) { JsonObject m = new JsonObject(); m.add("state", state); return m; }

    static void noProtocolErrors(Seat s) {
        synchronized (s.received()) {
            for (JsonObject m : s.received()) check(!"error".equals(str(m, "type")), s.me + ": protocol error " + m);
        }
    }

    static final String MAIN1 = "{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'";

    // ------------------------------------------------------------------ M2: commander damage

    /** CR 903.10a / 704.6c: 21 combat damage from one commander -> that player loses, at 19 life; the game goes on. */
    static void damage21() throws Exception {
        Seat you = new Seat("You", d -> attack(d, 1, "Alice", "Ghalta, Primal Hunger"));
        Seat alice = new Seat("Alice", null), bob = new Seat("Bob", null);
        JsonObject r = play("qa-cmd-damage21.state", 3, 240, new P("You", you), new P("Alice", alice), new P("Bob", bob));
        JsonObject fin = lastState(you);
        board(fin);
        check(out(fin, "Alice"), "Alice is out of the game");
        check(pl(fin, "Alice").toString().contains("Commander"), "Alice lost to commander damage: " + pl(fin, "Alice").get("lostBecause"));
        check(life(fin, "Alice") == 19, "Alice still had 19 life: " + life(fin, "Alice"));
        check(cmdDamage(fin, "Alice", "Ghalta, Primal Hunger") == 21, "21 commander damage recorded");
        check(!out(fin, "Bob") && !out(fin, "You"), "the game went on with You and Bob");
        check(activeByTurn(you).getOrDefault(2, "").equals("Bob"), "turn 2 is Bob's (Alice is gone): " + activeByTurn(you));
        noProtocolErrors(you);
    }

    /** CR 903.10a: partners are tracked separately: 11 + 10 is not 21; 11 more from Tymna (22) is. */
    static void partners21() throws Exception {
        Seat you = new Seat("You", d -> {
            JsonObject a = attack(d, 1, "Alice", "Tymna the Weaver", "Thrasios, Triton Hero");
            return a != null ? a : attack(d, 4, "Alice", "Tymna the Weaver");
        });
        Seat alice = new Seat("Alice", null), bob = new Seat("Bob", null);
        play("qa-cmd-partners21.state", 5, 300, new P("You", you), new P("Alice", alice), new P("Bob", bob));
        JsonObject afterT1 = null;
        for (JsonObject s : states(you)) if (s.get("turn").getAsInt() == 2 && !out(s, "Alice")) { afterT1 = s; break; }
        check(afterT1 != null, "a state on turn 2 with Alice still in");
        board(afterT1);
        check(life(afterT1, "Alice") == 19, "after 21 split damage Alice has 19: " + life(afterT1, "Alice"));
        check(cmdDamage(afterT1, "Alice", "Tymna the Weaver") == 11 && cmdDamage(afterT1, "Alice", "Thrasios, Triton Hero") == 10,
                "11 from Tymna and 10 from Thrasios, tracked separately: " + pl(afterT1, "Alice").get("commanderDamage"));
        JsonObject fin = lastState(you);
        board(fin);
        check(out(fin, "Alice") && pl(fin, "Alice").toString().contains("Commander"),
                "Tymna's second hit (22 from one partner) knocks Alice out: " + pl(fin, "Alice").get("lostBecause") + " life " + life(fin, "Alice"));
        check(cmdDamage(fin, "Alice", "Tymna the Weaver") == 22, "22 from Tymna");
        noProtocolErrors(you);
    }

    // ------------------------------------------------------------------ M2: Backgrounds, tax, colour identity

    /** Wilson + Raised by Giants: both castable from the command zone, Wilson 10/10, tax counted per commander. */
    static void background() throws Exception {
        Seat you = new Seat("You", null,
                MAIN1 + "Cast Raised by Giants'}", MAIN1 + "Cast Wilson'}", MAIN1 + "Cast Beast Within'}", "{'kind':'target','pick':'Wilson'}",
                "{'kind':'confirm','pick':'Yes'}", MAIN1 + "Cast Wilson'}", MAIN1 + "Cast Beast Within'}", "{'kind':'target','pick':'Wilson'}",
                "{'kind':'confirm','pick':'Yes'}", MAIN1 + "Cast Wilson'}");
        Seat opp = new Seat("Opponent", null);
        play("qa-cmd-background.state", 2, 240, new P("You", you), new P("Opponent", opp));
        JsonObject fin = firstOfTurn(2, opp, you);
        board(fin);
        check(you.intentsLeft() == 0, "every scripted step happened (left " + you.intentsLeft() + ")");
        JsonObject w = card(fin, "You", "battlefield", "Wilson, Refined Grizzly");
        check(w != null && w.get("power").getAsInt() == 10 && w.get("toughness").getAsInt() == 10, "Wilson is 10/10 with Raised by Giants: " + w);
        check(count(fin, "You", "battlefield", "Raised by Giants") == 1, "the Background is on the battlefield");
        JsonObject we = commanderEntry(fin, "You", "Wilson, Refined Grizzly"), be = commanderEntry(fin, "You", "Raised by Giants");
        check(we != null && we.get("timesCast").getAsInt() == 3, "Wilson cast 3 times from the command zone: " + we);
        check(be != null && be.get("timesCast").getAsInt() == 1, "the Background cast once (its own tax): " + be);
        List<String> wilsonCosts = new ArrayList<>();
        for (JsonObject d : decisions(you, "payMana")) if (str(d, "prompt").contains("Wilson")) wilsonCosts.add(str(d, "prompt"));
        System.out.println("  Wilson payments: " + wilsonCosts);
        boolean two = false, four = false;
        for (String p : wilsonCosts) { if (p.contains("{3}{G}")) two = true; if (p.contains("{5}{G}")) four = true; }
        check(two && four, "recasts cost {3}{G} then {5}{G} (tax {2} per earlier cast): " + wilsonCosts);
        check(commanderMoves(you).size() == 2, "two command-zone questions: " + commanderMoves(you).size());
        noProtocolErrors(you);
    }

    /** CR 903.4 / 903.5c: colour identity of commander(s) bounds the deck; hybrid and costs in rules text count. */
    static void colourIdentity() throws Exception {
        String red = "Commander\n1 Krenko, Mob Boss\n\nDeck\n1 Sol Ring\n";
        legal("mono-red + Sol Ring", red + "97 Mountain\n1 Lightning Bolt\n", true);
        legal("Krenko + Counterspell (blue)", red + "97 Mountain\n1 Counterspell\n", false);
        legal("Krenko + Boros Reckoner (R/W hybrid counts as white)", red + "97 Mountain\n1 Boros Reckoner\n", false);
        legal("Krenko + Ancient Grudge (flashback {G} in the rules text)", red + "97 Mountain\n1 Ancient Grudge\n", false);
        legal("Krenko + Rakdos Signet ({B} in its mana ability)", red + "97 Mountain\n1 Rakdos Signet\n", false);
        String partners = "Commander\n1 Tymna the Weaver\n1 Thrasios, Triton Hero\n\nDeck\n";
        legal("Tymna + Thrasios with W, U, G, B cards", partners + "1 Swords to Plowshares\n1 Counterspell\n1 Cultivate\n1 Murder\n94 Plains\n", true);
        legal("Tymna + Thrasios + Lightning Bolt (red)", partners + "1 Swords to Plowshares\n1 Lightning Bolt\n96 Plains\n", false);
        legal("Tymna + Krenko (Krenko has no partner)", "Commander\n1 Tymna the Weaver\n1 Krenko, Mob Boss\n\nDeck\n98 Plains\n", false);
        String bg = "Commander\n1 Wilson, Refined Grizzly\n1 Raised by Giants\n\nDeck\n";
        legal("Wilson + Raised by Giants (Choose a Background)", bg + "1 Llanowar Elves\n97 Forest\n", true);
        legal("Krenko + Raised by Giants (no Choose a Background)", "Commander\n1 Krenko, Mob Boss\n1 Raised by Giants\n\nDeck\n98 Mountain\n", false);
        legal("Wilson + Raised by Giants + Lightning Bolt (red)", bg + "1 Lightning Bolt\n97 Forest\n", false);
        legal("Tymna + Raised by Giants (Partner is not Choose a Background)", "Commander\n1 Tymna the Weaver\n1 Raised by Giants\n\nDeck\n98 Plains\n", false);
    }

    static void legal(String what, String text, boolean expected) {
        List<String> cmd = new ArrayList<>();
        boolean inCmd = false;
        for (String l : text.split("\n")) {
            if (l.equals("Commander")) { inCmd = true; continue; }
            if (l.isBlank() || l.equals("Deck")) { inCmd = false; continue; }
            if (inCmd) cmd.add(l.replaceFirst("^\\d+\\s+", ""));
        }
        DeckImport.Result r = DeckImport.parse("qa", text, true, cmd);
        boolean ok = r.ok() && r.legality() == null;
        System.out.println("  " + (ok == expected ? "ok  " : "BAD ") + what + ": " + (ok ? "legal" : "not legal (" + r.problems() + " / " + r.legality() + ")"));
        check(ok == expected, what + ": expected " + (expected ? "legal" : "not legal") + ", got " + r.problems() + " / " + r.legality());
    }

    // ------------------------------------------------------------------ M2: clone, stolen, tuck

    /** CR 903.3: a copy of a commander is not a commander: no commander damage, no command-zone question. */
    static void cloneCommander() throws Exception {
        Seat you = new Seat("You", d -> {
            if (turn(d) != 1) return null;
            if (is(d, "attack")) return attack(d, 1, "Opponent", "Ghalta, Primal Hunger");
            if (is(d, "target") && str(d, "prompt").toLowerCase().contains("beast within")) {
                int g = -1;
                for (JsonElement e : d.getAsJsonArray("options")) {
                    JsonObject o = e.getAsJsonObject();
                    if (str(o, "label").contains("Ghalta") && str(o, "label").contains("You")) g = o.get("id").getAsInt();
                }
                return g >= 0 ? pick(d, g) : null;
            }
            if (!is(d, "priority") && !is(d, "payMana") && !is(d, "target")) {
                int g = opt(d, "Ghalta");
                if (g >= 0) return pick(d, g);
            }
            return null;
        }, MAIN1 + "Cast Clone'}", "{'kind':'priority','if':{'turn':1,'phase':'MAIN2','stack':'empty'},'pick':'Cast Beast Within'}");
        Seat opp = new Seat("Opponent", null);
        play("qa-cmd-clone.state", 2, 240, new P("You", you), new P("Opponent", opp));
        JsonObject fin = firstOfTurn(2, opp, you);
        board(fin);
        check(you.intentsLeft() == 0, "every scripted step happened (left " + you.intentsLeft() + ")");
        check(life(fin, "Opponent") == 28, "the copy dealt 12: Opponent at " + life(fin, "Opponent"));
        check(cmdDamage(fin, "Opponent", "Ghalta, Primal Hunger") == 0, "no commander damage from a copy: " + pl(fin, "Opponent").get("commanderDamage"));
        check(commanderMoves(you).isEmpty() && commanderMoves(opp).isEmpty(), "no command-zone question for the dying copy");
        check(count(fin, "You", "graveyard", "Clone") == 1, "the Clone is in your graveyard");
        check(count(fin, "Opponent", "battlefield", "Ghalta, Primal Hunger") == 1, "the real Ghalta is untouched");
        noProtocolErrors(you);
    }

    /** A stolen commander still deals commander damage (CR 903.10a); its owner gets the command-zone choice (903.9a). */
    static void stolen() throws Exception {
        Seat you = new Seat("You", d -> attack(d, 1, "Alice", "Ghalta, Primal Hunger"),
                "{'kind':'priority','if':{'turn':1,'phase':'MAIN2','stack':'empty'},'pick':'Cast Beast Within'}", "{'kind':'target','pick':'Ghalta'}");
        Seat alice = new Seat("Alice", null);
        Seat bob = new Seat("Bob", null, "{'kind':'confirm','pick':'Yes'}");
        play("qa-cmd-stolen.state", 2, 240, new P("You", you), new P("Alice", alice), new P("Bob", bob));
        JsonObject fin = lastState(you);
        board(fin);
        check(you.intentsLeft() == 0, "every scripted step happened (left " + you.intentsLeft() + ")");
        check(out(fin, "Alice") && pl(fin, "Alice").toString().contains("Commander"), "Alice lost to 21 damage from Bob's stolen commander: "
                + pl(fin, "Alice").get("lostBecause") + " life " + life(fin, "Alice") + " cmd " + pl(fin, "Alice").get("commanderDamage"));
        check(commanderMoves(you).isEmpty(), "the controller (You) is not asked: " + commanderMoves(you));
        check(commanderMoves(bob).size() == 1, "the owner (Bob) is asked once: " + commanderMoves(bob).size());
        JsonObject g = commanderEntry(fin, "Bob", "Ghalta, Primal Hunger");
        check(g != null && "Command".equals(str(g, "zone")), "Ghalta went to Bob's command zone: " + g);
        noProtocolErrors(you);
        noProtocolErrors(bob);
    }

    /** CR 903.9b: a commander being put into a library: "No" -> it really goes into the library. */
    static void tuckNo() throws Exception {
        Seat you = new Seat("You", null, MAIN1 + "Cast Chaos Warp'}", "{'kind':'target','pick':'Krenko'}", "{'kind':'confirm','pick':'No'}");
        Seat opp = new Seat("Opponent", null);
        play("rules-tuck.state", 2, 240, new P("You", you), new P("Opponent", opp));
        JsonObject fin = firstOfTurn(2, opp, you);
        board(fin);
        check(you.intentsLeft() == 0, "every scripted step happened");
        check(commanderMoves(you).size() == 1, "one command-zone question");
        JsonObject k = commanderEntry(fin, "You", "Krenko, Mob Boss");
        check(k != null && "Library".equals(str(k, "zone")), "Krenko is in the library: " + k);
        // Chaos Warp then reveals the top card and puts it onto the battlefield if it is a permanent (a Mountain here)
        check(pl(fin, "You").get("librarySize").getAsInt() == 10 && count(fin, "You", "battlefield", "Mountain") == 5,
                "library 10 + Krenko - the revealed Mountain = 10, 5 Mountains: " + pl(fin, "You").get("librarySize"));
    }

    // ------------------------------------------------------------------ M7: multiplayer

    /** CR 800.4a: what a leaving player owns leaves; control effects from them end; the next turn skips them. */
    static void eliminated() throws Exception {
        Seat you = new Seat("You", null, MAIN1 + "Cast Lightning Bolt'}", "{'kind':'target','pick':'Alice'}");
        Seat alice = new Seat("Alice", null), bob = new Seat("Bob", null);
        JsonObject r = play("qa-cmd-eliminated.state", 3, 240, new P("You", you), new P("Alice", alice), new P("Bob", bob));
        JsonObject before = null;
        for (JsonObject d : decisions(you, "priority")) if (before == null && turn(d) == 1) before = d.getAsJsonObject("state");
        board(before);
        check(count(before, "Alice", "battlefield", "Serra Angel") == 1 && count(before, "You", "battlefield", "Grizzly Bears") == 1,
                "setup: Alice controls your Angel, you control her Bears");
        JsonObject a0 = card(before, "Alice", "battlefield", "Serra Angel");
        check(a0.get("power").getAsInt() == 5, "setup: Alice's Crusade pumps the white Angel to 5/5: " + a0.get("power"));
        check(r.getAsJsonArray("eliminated").toString().contains("\"player\":\"Alice\"") && r.getAsJsonArray("eliminated").toString().contains("\"turn\":1"),
                "Alice was knocked out on turn 1: " + r.get("eliminated"));
        JsonObject fin = firstOfTurn(2, bob, you);
        check(fin != null && out(fin, "Alice"), "a turn-2 state with Alice out");
        board(fin);
        check(count(fin, "You", "battlefield", "Serra Angel") == 1, "the Angel came back to you");
        check(card(fin, "You", "battlefield", "Serra Angel").get("power").getAsInt() == 4, "Crusade is gone: Angel 4/4");
        check(count(fin, "You", "battlefield", "Grizzly Bears") == 0, "Alice's Bears left the game with her");
        check(count(fin, "You", "graveyard", "Control Magic") == 1, "your Control Magic went to your graveyard");
        int aliceStuff = pl(fin, "Alice").getAsJsonArray("battlefield").size();
        check(aliceStuff == 0, "nothing left on Alice's battlefield: " + aliceStuff);
        check(!fin.getAsJsonArray("turnOrder").toString().contains("Alice"), "Alice is not in the turn order: " + fin.get("turnOrder"));
        check("Bob".equals(activeByTurn(you).get(2)), "turn 2 is Bob's: " + activeByTurn(you));
        noProtocolErrors(you);
    }

    /** CR 724: become the monarch, end-step draw, combat damage steals it, a leaving monarch passes it to the active player. */
    static void monarch() throws Exception {
        Seat you = new Seat("You", null, MAIN1 + "Cast Palace Jailer'}", "{'kind':'target','pick':'Grizzly Bears'}");
        Seat alice = new Seat("Alice", d -> attack(d, 2, "You", "Hill Giant"));
        Seat bob = new Seat("Bob", null, "{'kind':'priority','if':{'turn':3,'stack':'empty'},'pick':'Cast Lightning Bolt'}", "{'kind':'target','pick':'Alice'}");
        play("qa-cmd-monarch.state", 4, 300, new P("You", you), new P("Alice", alice), new P("Bob", bob));
        List<JsonObject> st = states(you);
        Map<Integer, String> monarchEnd = new LinkedHashMap<>();
        JsonObject firstT2 = null, firstT3 = null;
        for (JsonObject s : st) {
            int t = s.get("turn").getAsInt();
            monarchEnd.put(t, str(s, "monarch"));
            if (t == 2 && firstT2 == null) firstT2 = s;
            if (t == 3 && firstT3 == null) firstT3 = s;
        }
        System.out.println("  monarch at the end of each turn: " + monarchEnd);
        check(you.intentsLeft() == 0 && bob.intentsLeft() == 0, "every scripted step happened");
        check("You".equals(monarchEnd.get(1)), "T1: you are the monarch");
        check(firstT2 != null && pl(firstT2, "You").get("handSize").getAsInt() == 1, "you drew at your end step as the monarch: hand "
                + (firstT2 == null ? null : pl(firstT2, "You").get("handSize")));
        check("Alice".equals(monarchEnd.get(2)), "T2: Alice's combat damage made her the monarch");
        JsonObject endT2 = null;
        for (JsonObject s : st) if (s.get("turn").getAsInt() == 2) endT2 = s;
        check(count(endT2, "Alice", "battlefield", "Grizzly Bears") == 1, "Palace Jailer's Bears came back when an opponent became the monarch");
        check(firstT3 != null && pl(firstT3, "Alice").get("handSize").getAsInt() == 2, "Alice drew in her draw step and as the monarch: hand "
                + (firstT3 == null ? null : pl(firstT3, "Alice").get("handSize")));
        JsonObject fin = lastState(you);
        check(out(fin, "Alice"), "Alice is out");
        check("Bob".equals(monarchEnd.get(3)), "T3: the monarch left; the active player Bob is the monarch (CR 724.4): " + monarchEnd.get(3));
        noProtocolErrors(you);
        noProtocolErrors(alice);
    }

    /** CR 725: take the initiative, steal it with combat damage, a leaving holder passes it to the active player. */
    static void initiative() throws Exception {
        Seat you = new Seat("You", null, MAIN1 + "Cast White Plume Adventurer'}");
        Seat alice = new Seat("Alice", d -> attack(d, 2, "You", "Hill Giant"));
        Seat bob = new Seat("Bob", null, "{'kind':'priority','if':{'turn':3,'stack':'empty'},'pick':'Cast Lightning Bolt'}", "{'kind':'target','pick':'Alice'}");
        play("qa-cmd-initiative.state", 4, 300, new P("You", you), new P("Alice", alice), new P("Bob", bob));
        Map<Integer, String> holder = new LinkedHashMap<>();
        for (JsonObject s : states(you)) holder.put(s.get("turn").getAsInt(), str(s, "initiative"));
        System.out.println("  initiative at the end of each turn: " + holder);
        check(you.intentsLeft() == 0 && bob.intentsLeft() == 0, "every scripted step happened");
        check("You".equals(holder.get(1)), "T1: you took the initiative");
        check("Alice".equals(holder.get(2)), "T2: Alice's combat damage took the initiative");
        check("Bob".equals(holder.get(3)), "T3: the holder left; the active player Bob takes it: " + holder.get(3));
        JsonObject fin = lastState(you);
        check(out(fin, "Alice"), "Alice is out");
        noProtocolErrors(you);
        noProtocolErrors(alice);
        noProtocolErrors(bob);
    }

    /** CR 701.15b: a goaded creature (Forge AI) attacks, and attacks a player other than the goader when it can. */
    static void goad() throws Exception {
        Seat you = new Seat("You", null, MAIN1 + "Cast Disrupt Decorum'}");
        Seat bob = new Seat("Bob", null);
        play("qa-cmd-goad.state", 4, 300, new P("You", you), new P("Alice", null), new P("Bob", bob));
        List<JsonObject> attacks = attacksSeen(you);
        System.out.println("  attacks seen: " + attacks);
        check(you.intentsLeft() == 0, "Disrupt Decorum was cast");
        // CR 701.15a: goaded "until your next turn": marked from the resolution (turn 1) through Bob's turn 3, gone on turn 4
        boolean goaded = false, endedOnT4 = false;
        List<JsonObject> seen = new ArrayList<>(states(you));
        seen.addAll(states(bob));
        for (JsonObject s : seen) {
            JsonObject g = card(s, "Alice", "battlefield", "Hill Giant");
            if (g == null) continue;
            int t = s.get("turn").getAsInt();
            boolean mark = g.has("goadedBy") && g.get("goadedBy").toString().contains("You");
            if (t >= 1 && t <= 3 && mark) goaded = true;
            if (t == 4 && !mark) endedOnT4 = true;
        }
        check(goaded, "the Hill Giant shows goadedBy You after Disrupt Decorum");
        check(endedOnT4, "the goad ended when your next turn began (turn 4)");
        JsonObject hit = null;
        for (JsonObject a : attacks) if ("Hill Giant".equals(str(a, "name"))) hit = a;
        check(hit != null, "the goaded Hill Giant attacked on Alice's turn");
        check("Bob".equals(str(hit, "defender")), "it attacked Bob, not the goader: " + hit);
        JsonObject fin = lastState(you);
        check(life(fin, "Bob") == 37 && life(fin, "You") == 40, "Bob took 3, you none: Bob " + life(fin, "Bob") + " You " + life(fin, "You"));
    }

    /** "Each opponent" counts only the opponents still in the game; life gained = life actually lost (below 0 too). */
    static void eachOpponent() throws Exception {
        Seat you = new Seat("You", d -> {
            if (is(d, "number") || (str(d, "prompt").toLowerCase().contains("x") && is(d, "choose") && opt(d, "3") >= 0)) {
                boolean open = true;
                for (JsonElement e : d.getAsJsonArray("options")) if (!e.getAsJsonObject().has("button")) open = false;
                if (open) { JsonObject r = new JsonObject(); r.addProperty("seq", d.get("seq").getAsInt()); r.addProperty("number", 3); return r; }
                for (JsonElement e : d.getAsJsonArray("options")) if ("3".equals(str(e.getAsJsonObject(), "label").trim())) return pick(d, e.getAsJsonObject().get("id").getAsInt());
            }
            return null;
        }, MAIN1 + "Cast Lightning Bolt'}", "{'kind':'target','pick':'Carol'}", MAIN1 + "Cast Exsanguinate'}");
        Seat alice = new Seat("Alice", null), bob = new Seat("Bob", null), carol = new Seat("Carol", null);
        play("qa-cmd-eachopp.state", 2, 240, new P("You", you), new P("Alice", alice), new P("Bob", bob), new P("Carol", carol));
        JsonObject fin = firstOfTurn(2, bob, you);
        board(fin);
        check(you.intentsLeft() == 0, "both spells were cast");
        check(out(fin, "Carol") && out(fin, "Alice") && !out(fin, "Bob"), "Carol (Bolt) and Alice (Exsanguinate) are out, Bob is in");
        check(life(fin, "Bob") == 37, "Bob lost 3: " + life(fin, "Bob"));
        check(life(fin, "Carol") == 0, "Carol was not hit again after leaving: " + life(fin, "Carol"));
        check(life(fin, "You") == 46, "you gained 6 (3 from Alice even below 0, 3 from Bob, none from Carol): " + life(fin, "You"));
    }

    /** CR 500.7: the most recently created extra turn first, then the normal order. */
    static void extraTurns() throws Exception {
        Seat you = new Seat("You", null, MAIN1 + "Cast Time Warp'}", "{'kind':'target','pick':'You'}", MAIN1 + "Cast Time Warp'}", "{'kind':'target','pick':'Bob'}");
        Seat alice = new Seat("Alice", null), bob = new Seat("Bob", null);
        play("qa-cmd-extraturns.state", 5, 300, new P("You", you), new P("Alice", alice), new P("Bob", bob));
        Map<Integer, String> order = activeByTurn(you);
        System.out.println("  turns: " + order);
        check(you.intentsLeft() == 0, "both Time Warps were cast");
        check("Bob".equals(order.get(2)) && "You".equals(order.get(3)) && "Alice".equals(order.get(4)) && "Bob".equals(order.get(5)),
                "T2 Bob (newest extra turn), T3 You, T4 Alice, T5 Bob: " + order);
    }

    /** CR 903.10a: damage from "the same commander" keeps adding up after it changed zones and was recast. */
    static void recastDamage() throws Exception {
        Seat you = new Seat("You", d -> {
            JsonObject a = attack(d, 1, "Alice", "Ghalta, Primal Hunger");
            return a != null ? a : attack(d, 4, "Alice", "Ghalta, Primal Hunger");
        }, "{'kind':'priority','if':{'turn':1,'phase':'MAIN2','stack':'empty'},'pick':'Cast Beast Within'}", "{'kind':'target','pick':'Ghalta'}",
                "{'kind':'confirm','pick':'Yes'}", "{'kind':'priority','if':{'turn':1,'phase':'MAIN2','stack':'empty'},'pick':'Cast Ghalta'}");
        Seat alice = new Seat("Alice", null), bob = new Seat("Bob", null);
        JsonObject r = play("qa-cmd-recast-damage.state", 5, 300, new P("You", you), new P("Alice", alice), new P("Bob", bob));
        check(you.intentsLeft() == 0, "every scripted step happened (left " + you.intentsLeft() + ")");
        JsonObject t2 = firstOfTurn(2, alice, you);
        board(t2);
        JsonObject g = commanderEntry(t2, "You", "Ghalta, Primal Hunger");
        check(g != null && "Battlefield".equals(str(g, "zone")) && g.get("timesCast").getAsInt() == 1, "Ghalta was recast from the command zone: " + g);
        check(cmdDamage(t2, "Alice", "Ghalta, Primal Hunger") == 12, "12 commander damage after turn 1: " + pl(t2, "Alice").get("commanderDamage"));
        JsonObject fin = lastState(you);
        board(fin);
        check(out(fin, "Alice") && pl(fin, "Alice").toString().contains("Commander"), "the recast Ghalta's 12 more (24) knock Alice out: "
                + pl(fin, "Alice").get("lostBecause") + " life " + life(fin, "Alice") + " " + pl(fin, "Alice").get("commanderDamage") + " " + r.get("eliminated"));
    }

    /** CR 903.8: commander tax applies only to casts from the command zone: bounced to hand (No), cast from hand for {2}{R}. */
    static void handNoTax() throws Exception {
        Seat you = new Seat("You", null, MAIN1 + "Cast Unsummon'}", "{'kind':'target','pick':'Krenko'}", "{'kind':'confirm','pick':'No'}",
                MAIN1 + "Cast Krenko'}");
        Seat opp = new Seat("Opponent", null);
        play("rules-bounce.state", 2, 240, new P("You", you), new P("Opponent", opp));
        check(you.intentsLeft() == 0, "every scripted step happened (left " + you.intentsLeft() + ")");
        String cost = null;
        for (JsonObject d : decisions(you, "payMana")) if (str(d, "prompt").startsWith("Krenko")) cost = str(d, "prompt");
        check(cost != null && cost.contains("{2}{R}") && !cost.contains("{4}{R}"), "Krenko from hand costs {2}{R}: " + cost);
        JsonObject fin = firstOfTurn(2, opp, you);
        JsonObject k = commanderEntry(fin, "You", "Krenko, Mob Boss");
        check(k != null && "Battlefield".equals(str(k, "zone")) && k.get("timesCast").getAsInt() == 0, "on the battlefield, no tax counted: " + k);
    }

    /** CR 724.4 + 800.4: the monarch leaves during their own turn: the next player in turn order is the monarch, turns go on. */
    static void monarchOwnTurn() throws Exception {
        Seat you = new Seat("You", null);
        // (the Jailer's exile trigger has one legal target, the Bears: Forge may pick it without asking)
        Seat alice = new Seat("Alice", null, "{'kind':'priority','if':{'turn':2,'stack':'empty','phase':'MAIN1'},'pick':'Cast Palace Jailer'}",
                "{'kind':'target','pick':'Grizzly Bears'}");
        Seat bob = new Seat("Bob", null, "{'kind':'priority','if':{'turn':2,'phase':'END_OF_TURN'},'pick':'Cast Lightning Bolt'}", "{'kind':'target','pick':'Alice'}");
        play("qa-cmd-monarch-own-turn.state", 4, 300, new P("You", you), new P("Alice", alice), new P("Bob", bob));
        check(alice.intentsLeft() <= 1 && bob.intentsLeft() == 0, "Jailer cast and Bolt cast (left " + alice.intentsLeft() + "/" + bob.intentsLeft() + ")");
        Map<Integer, String> monarch = new LinkedHashMap<>();
        for (JsonObject s : states(bob)) monarch.put(s.get("turn").getAsInt(), str(s, "monarch"));
        System.out.println("  monarch (Bob's view) at the end of each turn: " + monarch + " turns: " + activeByTurn(you));
        boolean aliceWasMonarch = false;
        for (JsonObject s : states(bob)) if (s.get("turn").getAsInt() == 2 && "Alice".equals(str(s, "monarch"))) aliceWasMonarch = true;
        check(aliceWasMonarch, "Alice became the monarch on her turn");
        JsonObject t3 = firstOfTurn(3, bob, you);
        check(t3 != null && out(t3, "Alice"), "Alice is out by turn 3");
        check("Bob".equals(str(t3, "monarch")), "the next player in turn order (Bob) is the monarch: " + str(t3, "monarch"));
        Map<Integer, String> order = activeByTurn(you);
        order.putAll(activeByTurn(bob));
        check("Bob".equals(order.get(3)) && "You".equals(order.get(4)), "turn 3 Bob, turn 4 You: " + order);
        check(count(t3, "You", "battlefield", "Grizzly Bears") == 1, "Palace Jailer's exile ended when an opponent (Bob) became the monarch");
    }

    // ------------------------------------------------------------------ M9: AI vs AI pods (only when named)

    /**
     * QA_PODS games (default 10), QA_POD_THREADS at a time (default 3): 4 random precons, Forge AI in every seat; seat 1 is a
     * "Watch the AI" seat so every game event reaches a client. Reports per game: turns, winner, how it ended, the longest
     * gap between two messages (a stall), errors, and whether every seat cast its commander. Fails on a stall over 60 s,
     * a timeout, a watchdog stop or an error message.
     */
    static void aiPods() throws Exception {
        int games = Integer.parseInt(System.getenv().getOrDefault("QA_PODS", "10"));
        int threads = Integer.parseInt(System.getenv().getOrDefault("QA_POD_THREADS", "3"));
        int maxTurns = Integer.parseInt(System.getenv().getOrDefault("QA_POD_MAXTURNS", "200"));
        System.setProperty("mtgar.manaStats", "true");
        List<String> precons = LiveGame.preconNames();
        System.out.println("  precons: " + precons.size());
        List<String> problems = Collections.synchronizedList(new ArrayList<>());
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
        List<java.util.concurrent.Future<?>> fs = new ArrayList<>();
        String onlyGames = System.getenv("QA_POD_ONLY");   // e.g. "0,6,9": rerun some games of the same seeds
        for (int g = 0; g < games; g++) {
            final int game = g;
            if (onlyGames != null && !List.of(onlyGames.split(",")).contains(String.valueOf(g))) continue;
            fs.add(pool.submit(() -> {
                Random rnd = new Random(1000 + game);
                List<String> decks = new ArrayList<>();
                while (decks.size() < 4) { String d = precons.get(rnd.nextInt(precons.size())); if (!decks.contains(d)) decks.add(d); }
                QueueChannel[] pair = QueueChannel.pair();
                WatchMode w = WatchMode.register(pair[0]);
                w.apply(JsonParser.parseString("{\"watch\":{\"speed\":\"instant\",\"showHands\":false}}").getAsJsonObject());
                List<JsonObject> errors = Collections.synchronizedList(new ArrayList<>());
                long[] gap = { 0, 0, System.currentTimeMillis() };   // max gap, its turn, last message time
                int[] lastTurn = { 0 };
                Thread client = new Thread(() -> {
                    while (true) {
                        JsonObject m = pair[1].receive();
                        if (m == null) return;
                        long now = System.currentTimeMillis();
                        if (now - gap[2] > gap[0]) { gap[0] = now - gap[2]; gap[1] = lastTurn[0]; }
                        gap[2] = now;
                        if (m.has("state") && m.get("state").isJsonObject() && m.getAsJsonObject("state").has("turn"))
                            lastTurn[0] = m.getAsJsonObject("state").get("turn").getAsInt();
                        String type = str(m, "type");
                        if ("error".equals(type) || "autoDecided".equals(type) || ("notice".equals(type) && m.toString().contains("long time"))) errors.add(m);
                        if ("gameOver".equals(type)) return;
                    }
                }, "qa-pod-client-" + game);
                client.setDaemon(true);
                client.start();
                List<LiveGame.Seat> seats = new ArrayList<>();
                String[] names = { "P1", "P2", "P3", "P4" };
                for (int i = 0; i < 4; i++) seats.add(new LiveGame.Seat(names[i], decks.get(i), i == 0 ? pair[0] : null));
                long t0 = System.currentTimeMillis();
                JsonObject r;
                try {
                    r = LiveGame.play(LiveTests.decksDir(), seats, 5000 + game, null, forge.game.GameType.Commander, maxTurns, 0);
                } catch (Exception e) {
                    problems.add("game " + game + " " + decks + ": exception " + e);
                    e.printStackTrace(System.out);
                    return;
                }
                try { client.join(10000); } catch (InterruptedException ignored) { }
                long ms = System.currentTimeMillis() - t0;
                List<String> noCmd = new ArrayList<>();
                JsonObject stats = r.has("stats") ? r.getAsJsonObject("stats") : new JsonObject();
                JsonObject cast = r.has("cast") ? r.getAsJsonObject("cast") : new JsonObject();
                for (int i = 0; i < 4; i++) {
                    String n = names[i];
                    if (stats.has(n) && stats.getAsJsonObject(n).has("commanderCast")) continue;
                    List<String> cmdNames = new ArrayList<>();
                    try {
                        forge.deck.Deck dk = forge.deck.io.DeckSerializer.fromFile(LiveGame.precon(decks.get(i)));
                        for (forge.item.PaperCard pc : dk.getCommanders()) cmdNames.add(pc.getName());
                    } catch (RuntimeException e) { cmdNames.add("? " + e); }
                    int own = 0, ready = 0, maxSources = 0;
                    String colours = "";
                    if (stats.has(n) && stats.getAsJsonObject(n).has("turns")) for (JsonElement t : stats.getAsJsonObject(n).getAsJsonArray("turns")) {
                        own++;
                        if (t.getAsJsonObject().has("cmdOut") && t.getAsJsonObject().get("cmdOut").getAsBoolean()) ready++;
                        if (t.getAsJsonObject().has("sources")) maxSources = Math.max(maxSources, t.getAsJsonObject().get("sources").getAsInt());
                        if (t.getAsJsonObject().has("colors")) colours = str(t.getAsJsonObject(), "colors");
                    }
                    boolean inCast = false;
                    if (cast.has(n)) for (String c : cmdNames) if (cast.get(n).toString().contains("\"" + c + "\"")) inCast = true;
                    noCmd.add(n + "(" + decks.get(i) + " " + cmdNames + ", own turns " + own + ", turns with it on the battlefield " + ready + ", most mana sources " + maxSources + ", last colours " + colours
                            + (inCast ? ", BUT it is in the cast list" : "") + ")");
                }
                String line = "game " + game + " seed " + (5000 + game) + " " + decks + ": winner=" + str(r, "winner") + " draw=" + r.get("draw")
                        + " turns=" + r.get("turns") + " capReached=" + r.get("turnCapReached") + " stoppedBy=" + r.get("stoppedBy")
                        + " timedOut=" + r.get("timedOut") + " eliminated=" + r.get("eliminated") + " minutes=" + ms / 60000.0
                        + " maxGapS=" + gap[0] / 1000.0 + " (turn " + gap[1] + ") errors=" + errors.size()
                        + " neverCastCommander=" + noCmd;
                System.out.println("  " + line);
                if (gap[0] > 60_000) problems.add("game " + game + ": stall " + gap[0] / 1000 + " s at turn " + gap[1]);
                if (r.has("timedOut") || r.has("stoppedBy")) problems.add("game " + game + ": ended oddly " + r.get("stoppedBy") + " " + r.get("timedOut"));
                if (r.has("turnCapReached") && r.get("turnCapReached").getAsBoolean()) problems.add("game " + game + ": turn cap " + maxTurns + " reached");
                if (!errors.isEmpty()) problems.add("game " + game + ": " + errors.size() + " error/notice messages, first " + errors.get(0));
                if (!noCmd.isEmpty()) problems.add("game " + game + ": never cast its commander: " + noCmd);
            }));
        }
        for (var f : fs) f.get();
        pool.shutdown();
        System.out.println("  POD PROBLEMS (" + problems.size() + "):");
        for (String p : problems) System.out.println("    " + p);
        check(problems.stream().noneMatch(p -> p.contains("stall") || p.contains("oddly") || p.contains("exception") || p.contains("error")),
                "no stall, odd ending, exception or error: " + problems);
    }
}
