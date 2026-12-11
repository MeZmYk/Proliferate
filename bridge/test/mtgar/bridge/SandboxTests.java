// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.LiveTests.check;
import static mtgar.bridge.LiveTests.connect;
import static mtgar.bridge.LiveTests.decksDir;
import static mtgar.bridge.LiveTests.hand;
import static mtgar.bridge.LiveTests.isDecision;
import static mtgar.bridge.LiveTests.playerIn;
import static mtgar.bridge.LiveTests.save;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import forge.game.GameType;

/**
 * R10 goldfish (run from LiveTests): the Practice table's dummy (never acts, 999 life, keeps its hand), the damage /
 * turn counts in state.practice, every sandbox tool (SandboxSupport) and that normal games never take them.
 */
final class SandboxTests {
    private SandboxTests() {}

    private static JsonObject j(String s) { return JsonParser.parseString(s.replace('\'', '"')).getAsJsonObject(); }

    /** You (bridge seat) against the practice dummy; returns the result. */
    private static JsonObject practiceGame(ScriptPolicy you, String yourDeck, boolean commander, int maxTurns, long seed) throws Exception {
        List<LiveGame.Seat> seats = new ArrayList<>();
        seats.add(new LiveGame.Seat("You", yourDeck, connect(you)));
        seats.add(new LiveGame.Seat(SandboxSupport.DUMMY_NAME, SandboxSupport.DUMMY_DECK, null, SandboxSupport.dummyDeck(commander)));
        JsonObject result = LiveGame.play(decksDir(), seats, seed, null, commander ? GameType.Commander : GameType.Constructed, maxTurns);
        Thread.sleep(300);
        save(you, "seat1");
        return result;
    }

    /** The newest message whose state has state.practice (the gameOver state is the plain view; its result has "practice"). */
    private static JsonObject lastPractice(List<JsonObject> st) {
        for (int i = st.size() - 1; i >= 0; i--) if (st.get(i).getAsJsonObject("state").has("practice")) return st.get(i);
        return null;
    }

    private static List<JsonObject> states(ScriptPolicy p) {
        List<JsonObject> out = new ArrayList<>();
        synchronized (p.received()) {
            for (JsonObject m : p.received()) if (m.has("state")) out.add(m);
        }
        return out;
    }

    // ------------------------------------------------------------------ the dummy

    /**
     * Mono-green (an aggressive script: lands, creatures, attack with everything) against the dummy for 12 turns. The
     * dummy never casts, never plays a land, never blocks, keeps every card it draws (no maximum hand size), starts at
     * 999 life; state.practice counts your turns and the damage per turn, adding up to the life the dummy lost.
     */
    static void practiceDummy() throws Exception {
        GreedyPolicy you = new GreedyPolicy("You");
        JsonObject result = practiceGame(you, "mono-green.dck", false, 12, 42);
        System.out.println("  result: turns=" + result.get("turns") + " practice=" + result.get("practice"));
        check(result.has("practiceGame") && result.has("practice"), "the result is marked as a practice game: " + result.keySet());
        check(!result.has("practiceReset"), "no reset");
        JsonArray cast = result.getAsJsonObject("cast").has(SandboxSupport.DUMMY_NAME) ? result.getAsJsonObject("cast").getAsJsonArray(SandboxSupport.DUMMY_NAME) : new JsonArray();
        check(cast.isEmpty(), "the dummy cast nothing: " + cast);
        List<JsonObject> st = states(you);
        JsonObject last = lastPractice(st);
        check(last != null, "states carry state.practice");
        check(LiveTests.has(you, m -> isDecision(m, "priority") && m.getAsJsonObject("state").has("practice")), "decisions carry state.practice");
        JsonObject dummy = playerIn(last, SandboxSupport.DUMMY_NAME);
        check(dummy.getAsJsonArray("battlefield").isEmpty(), "the dummy played no land or permanent: " + dummy.getAsJsonArray("battlefield"));
        int dummyLife = dummy.get("life").getAsInt();
        check(dummy.get("handSize").getAsInt() >= 7 + 5, "the dummy kept its hand and every draw (no discards): " + dummy.get("handSize"));
        check(dummy.getAsJsonArray("graveyard").isEmpty(), "the dummy discarded nothing: " + dummy.getAsJsonArray("graveyard"));
        JsonObject pr = last.getAsJsonObject("state").getAsJsonObject("practice");
        check(pr != null, "every state has state.practice");
        int total = pr.get("damageTotal").getAsInt(), sum = 0;
        for (JsonElement e : pr.getAsJsonArray("perTurn")) sum += e.getAsJsonObject().get("damage").getAsInt();
        System.out.println("  dummy life " + dummyLife + ", practice " + pr);
        check(pr.get("turn").getAsInt() >= 6, "6+ of your turns in 12 game turns: " + pr.get("turn"));
        check(total == sum && total == SandboxSupport.DUMMY_LIFE - dummyLife, "damage per turn adds up to the life the dummy lost: " + total + " / " + sum + " / " + dummyLife);
        check(total > 0, "the creatures hit the dummy");
        int landsTotal = 0;
        for (JsonElement e : pr.getAsJsonArray("perTurn")) landsTotal += e.getAsJsonObject().get("lands").getAsInt();
        check(landsTotal >= 4, "lands played per turn are counted: " + pr.getAsJsonArray("perTurn"));
        // the dummy never blocks: no "block" combat line in the log
        boolean blocked = false;
        for (JsonObject m : st) {
            if (!m.has("log")) continue;
            for (JsonElement l : m.getAsJsonArray("log")) if (l.getAsString().contains("assigned") && l.getAsString().contains("to block")) blocked = true;
        }
        check(!blocked, "the dummy never blocked");
        check(!LiveTests.has(you, m -> isDecision(m, "block")), "never asked to block (the dummy never attacks)");
    }

    /** Commander: your precon against a dummy with no commander (99 Wastes) works; the dummy starts at 999. */
    static void practiceCommander() throws Exception {
        GreedyPolicy you = new GreedyPolicy("You");
        JsonObject result = practiceGame(you, "Mutant Menace", true, 8, 7);
        List<JsonObject> st = states(you);
        JsonObject last = lastPractice(st);
        JsonObject dummy = playerIn(last, SandboxSupport.DUMMY_NAME);
        JsonObject pr = last.getAsJsonObject("state").getAsJsonObject("practice");
        System.out.println("  commander practice: dummy life " + dummy.get("life") + ", practice " + pr);
        check(dummy.getAsJsonArray("command").isEmpty() && dummy.getAsJsonArray("battlefield").isEmpty(), "the dummy has no commander and no board");
        check(dummy.get("life").getAsInt() == SandboxSupport.DUMMY_LIFE - pr.get("damageTotal").getAsInt(), "999 life minus the counted damage");
        check(playerIn(st.get(0), "You").get("life").getAsInt() == 40, "you start at 40 (Commander)");
        check(result.has("practice"), "practice summary in the result");
    }

    // ------------------------------------------------------------------ sandbox tools

    /**
     * A script that sends the given sandbox messages one by one at your first-main-phase priority questions (each one is
     * answered by a new priority question), and plain picks ({"pick":...}) in between; everything else as ScriptPolicy.
     */
    static class SandboxScript extends ScriptPolicy {
        final Deque<JsonObject> steps;
        final List<JsonObject> sandboxReplies = Collections.synchronizedList(new ArrayList<>());
        JsonObject lastDecision;
        JsonObject lastSent;

        SandboxScript(List<JsonObject> steps) {
            super(List.of());
            this.steps = new ArrayDeque<>(steps);
        }

        @Override
        public synchronized JsonObject onMessage(JsonObject msg) {
            JsonObject r = super.onMessage(msg);
            if ("sandbox".equals(str(msg, "type"))) {
                sandboxReplies.add(msg);
                // an error leaves the same decision open: answer it as the defaults would
                if (!msg.get("ok").getAsBoolean() && lastDecision != null) return defaultFor(lastDecision);
            }
            return r;
        }

        JsonObject defaultFor(JsonObject d) {
            JsonObject special = specialDefault(d);
            return special != null ? special : choose(d, List.of(0));
        }

        @Override
        protected JsonObject decide(JsonObject d) {
            lastDecision = d;
            JsonObject state = d.getAsJsonObject("state");
            boolean myMain = "priority".equals(str(d, "kind")) && "You".equals(str(state, "activePlayer"))
                    && "MAIN1".equals(str(state, "phase")) && state.getAsJsonArray("stack").isEmpty();
            JsonObject next = steps.peek();
            if (next != null && next.has("pick")) {   // a plain choice in the script
                String want = next.get("pick").getAsString();
                if (!next.has("kind") || str(next, "kind").equals(str(d, "kind"))) {
                    for (JsonElement e : d.getAsJsonArray("options")) {
                        JsonObject o = e.getAsJsonObject();
                        if (str(o, "label").contains(want) && (!o.has("affordable") || o.get("affordable").getAsBoolean())) {
                            steps.poll();
                            return choose(d, List.of(o.get("id").getAsInt()));
                        }
                    }
                }
            } else if (next != null && myMain && (!next.has("atTurn") || state.get("turn").getAsInt() >= next.get("atTurn").getAsInt())) {
                steps.poll();
                lastSent = next;
                return next;   // {"type":"sandbox",...}: the server applies it and asks this priority again
            }
            if ("priority".equals(str(d, "kind"))) return choose(d, List.of(0));   // Pass
            return super.decide(d);
        }
    }

    /**
     * Every sandbox tool once (You go first with mono-green against the dummy): add a card to each zone (yours and the
     * dummy's), draw 2, set both lives, add {R} and cast Lightning Bolt with it at the dummy (3 damage counted, setting life
     * is not), untap all, peek at the library top, mulligan to 5, an extra turn and a skipped dummy turn (turns 1-3 are
     * all yours), an unknown tool (an error, the game goes on), and Reset (the game ends with practiceReset). Each action
     * is in the log as "[Sandbox] ..." and is an undo barrier.
     */
    static void sandboxTools() throws Exception {
        SandboxScript you = new SandboxScript(List.of(
                j("{'type':'sandbox','op':'addCard','name':'grizly bears','zone':'battlefield'}"),
                j("{'type':'sandbox','op':'addCard','name':'Lightning Bolt','zone':'hand'}"),
                j("{'type':'sandbox','op':'addCard','name':'Llanowar Elves','zone':'hand','player':'Dummy'}"),
                j("{'type':'sandbox','op':'addCard','name':'Shock','zone':'graveyard'}"),
                j("{'type':'sandbox','op':'addCard','name':'Giant Growth','zone':'exile','count':2}"),
                j("{'type':'sandbox','op':'draw','count':2}"),
                j("{'type':'sandbox','op':'setLife','player':'Dummy','life':50}"),
                j("{'type':'sandbox','op':'setLife','player':'You','life':33}"),
                j("{'type':'sandbox','op':'addMana','color':'R','amount':1}"),
                j("{'pick':'Cast Lightning Bolt','kind':'priority'}"),
                j("{'pick':'Dummy','kind':'target'}"),
                j("{'type':'sandbox','op':'untapAll'}"),
                j("{'type':'sandbox','op':'peek','on':true}"),
                j("{'type':'sandbox','op':'mulligan','count':5}"),
                j("{'type':'sandbox','op':'nonsense'}"),
                j("{'type':'sandbox','op':'extraTurn'}"),
                j("{'type':'sandbox','op':'skipDummyTurn'}"),
                j("{'type':'sandbox','op':'reset','atTurn':6}")));   // R14 engine: 6, so turns T..T+2 are seen whoever went first
        JsonObject result = practiceGame(you, "mono-green.dck", false, 0, 42);
        System.out.println("  sandbox replies: " + you.sandboxReplies);
        check(you.steps.isEmpty(), "every step was used, left: " + you.steps);
        check(result.has("practiceReset"), "Reset ended the game with practiceReset: " + result.keySet());
        int oks = 0, errors = 0;
        synchronized (you.sandboxReplies) {
            for (JsonObject r : you.sandboxReplies) { if (r.get("ok").getAsBoolean()) oks++; else errors++; }
        }
        check(oks == 15 && errors == 1, "15 tools applied, the unknown one refused: ok=" + oks + " errors=" + errors);

        List<JsonObject> st = states(you);
        boolean bearsReady = false, boltInHand = false, elvesDummy = false, shockGy = false, growthExile = false, peek = false;
        boolean lives = false, logged = false, barrier = false;
        int maxDamage = 0, handAfterMull = -1;
        java.util.Set<Integer> myTurns = new java.util.TreeSet<>();
        for (JsonObject m : st) {
            JsonObject s = m.getAsJsonObject("state");
            JsonObject me = playerIn(m, "You"), dummy = playerIn(m, SandboxSupport.DUMMY_NAME);
            for (JsonElement e : me.getAsJsonArray("battlefield")) {
                JsonObject c = e.getAsJsonObject();
                if ("Grizzly Bears".equals(str(c, "name")) && (!c.has("summoningSick") || !c.get("summoningSick").getAsBoolean())) bearsReady = true;
            }
            if (hand(m, "You").contains("Lightning Bolt")) boltInHand = true;
            if (dummy.get("handSize").getAsInt() >= 8) elvesDummy = true;
            for (JsonElement e : me.getAsJsonArray("graveyard")) if ("Shock".equals(str(e.getAsJsonObject(), "name"))) shockGy = true;
            int growths = 0;
            for (JsonElement e : me.getAsJsonArray("exile")) if ("Giant Growth".equals(str(e.getAsJsonObject(), "name"))) growths++;
            if (growths == 2) growthExile = true;
            if (me.get("life").getAsInt() == 33 && dummy.get("life").getAsInt() <= 50) lives = true;
            JsonObject pr = s.getAsJsonObject("practice");
            if (pr != null) {
                maxDamage = Math.max(maxDamage, pr.get("damageTotal").getAsInt());
                if (pr.get("peek").getAsBoolean() && pr.has("libraryTop")) peek = true;
            }
            if ("You".equals(str(s, "activePlayer"))) myTurns.add(s.get("turn").getAsInt());
            if (m.has("log")) for (JsonElement l : m.getAsJsonArray("log")) if (l.getAsString().contains("[Sandbox] ")) logged = true;
        }
        // the priority right after each applied tool offers no undo (a sandbox change is an undo barrier)
        boolean afterTool = false;
        barrier = true;
        int checked = 0;
        synchronized (you.received()) {
            for (JsonObject m : you.received()) {
                if ("sandbox".equals(str(m, "type")) && m.get("ok").getAsBoolean()) afterTool = true;
                else if (afterTool && isDecision(m, "priority")) {
                    afterTool = false;
                    checked++;
                    if (!m.has("undo") || m.getAsJsonObject("undo").get("can").getAsBoolean()) barrier = false;
                }
            }
        }
        barrier = barrier && checked >= 10;
        // the hand right after the mulligan: the decision that followed the mulligan message
        boolean afterMull = false;
        synchronized (you.received()) {
            for (JsonObject m : you.received()) {
                if ("sandbox".equals(str(m, "type")) && "mulligan".equals(str(m, "op"))) afterMull = true;
                else if (afterMull && isDecision(m, "priority")) { handAfterMull = hand(m, "You").size(); break; }
            }
        }
        System.out.println("  your turns seen: " + myTurns + ", damage counted " + maxDamage + ", hand after mulligan " + handAfterMull);
        check(bearsReady, "Grizzly Bears (a typo) onto the battlefield, ready to attack");
        check(boltInHand, "Lightning Bolt added to your hand");
        check(elvesDummy, "a card added to the dummy's hand (8 cards)");
        check(shockGy && growthExile, "Shock in the graveyard, 2 Giant Growth in exile");
        check(lives, "life set for you (33) and the dummy (50)");
        check(maxDamage == 3, "the Bolt's 3 damage counted, the life setting not: " + maxDamage);
        check(peek, "peek shows the library top in state.practice.libraryTop");
        check(handAfterMull == 5, "mulligan to 5: " + handAfterMull);
        // R14 engine: the coin toss decides who goes first (the dummy sometimes does), so the extra turn lands on turn 3 or 4:
        // T = the turn the extraTurn tool was applied; T, T+1 (extra) and T+2 (dummy turn skipped) are yours, T-1 is not
        int extraAt = -1;
        synchronized (you.received()) {
            int lastTurn = -1;
            for (JsonObject m : you.received()) {
                if (m.has("state") && m.get("state").isJsonObject() && m.getAsJsonObject("state").has("turn")) lastTurn = m.getAsJsonObject("state").get("turn").getAsInt();
                if ("sandbox".equals(str(m, "type")) && "extraTurn".equals(str(m, "op")) && m.get("ok").getAsBoolean()) extraAt = lastTurn;
            }
        }
        final int t0 = extraAt;
        System.out.println("  extra turn applied on turn " + t0);
        check(t0 > 1 && myTurns.containsAll(List.of(t0, t0 + 1, t0 + 2)) && !myTurns.contains(t0 - 1), "extra turn + skipped dummy turn on turn " + t0 + ": turns " + t0 + "-" + (t0 + 2) + " are yours: " + myTurns);
        check(logged, "sandbox actions are in the log as [Sandbox] ...");
        check(barrier, "a sandbox action is an undo barrier");
    }

    /**
     * R15 live-practice: a planeswalker, a Saga and colourless mana from the sandbox. Chandra, Torch of Defiance used to
     * arrive with no loyalty and die at once (the tool still said "Put ... onto the battlefield"); History of Benalia had
     * no lore counter and chapter I never triggered; floating {C} never showed in state.players[].manaPool (ViewJson read MagicColor.COLORLESS = 0).
     */
    static void sandboxPermanents() throws Exception {
        SandboxScript you = new SandboxScript(List.of(
                j("{'type':'sandbox','op':'addCard','name':'Chandra, Torch of Defiance','zone':'battlefield'}"),
                j("{'type':'sandbox','op':'addCard','name':'History of Benalia','zone':'battlefield'}"),
                j("{'type':'sandbox','op':'addMana','color':'C','amount':2}"),
                j("{'type':'sandbox','op':'reset'}")));
        JsonObject result = practiceGame(you, "mono-green.dck", false, 0, 42);
        check(you.steps.isEmpty(), "every step was used, left: " + you.steps);
        int loyalty = -1, lore = -1, colourless = 0;
        boolean chapterOne = false;
        for (JsonObject m : states(you)) {
            JsonObject me = playerIn(m, "You");
            if (me == null) continue;
            for (JsonElement e : me.getAsJsonArray("battlefield")) {
                JsonObject c = e.getAsJsonObject();
                if ("Chandra, Torch of Defiance".equals(str(c, "name")) && c.has("loyalty")) loyalty = Math.max(loyalty, c.get("loyalty").getAsInt());
                if ("History of Benalia".equals(str(c, "name")) && c.has("counters") && c.getAsJsonObject("counters").has("Lore"))
                    lore = Math.max(lore, c.getAsJsonObject("counters").get("Lore").getAsInt());
            }
            JsonElement stack = m.getAsJsonObject("state").get("stack");
            if (stack != null && stack.toString().contains("History of Benalia")) chapterOne = true;
            JsonObject pool = me.getAsJsonObject("manaPool");
            if (pool != null && pool.has("C")) colourless = Math.max(colourless, pool.get("C").getAsInt());
        }
        System.out.println("  Chandra loyalty " + loyalty + ", Benalia lore " + lore + ", floating C " + colourless);
        check(loyalty == 4, "Chandra, Torch of Defiance stays on the battlefield with 4 loyalty: " + loyalty);
        check(lore == 1, "History of Benalia gets its first lore counter: " + lore);
        check(chapterOne, "chapter I of History of Benalia goes on the stack");
        check(colourless == 2, "two floating {C} show in the mana pool: " + colourless);
    }

    /** A normal game never takes sandbox tools: an error, no state.practice, and the game goes on. */
    static void sandboxNotInNormalGames() throws Exception {
        SandboxScript you = new SandboxScript(List.of(j("{'type':'sandbox','op':'draw','count':3}")));
        ScriptPolicy opp = null;
        List<LiveGame.Seat> seats = new ArrayList<>();
        seats.add(new LiveGame.Seat("You", "mono-green.dck", connect(you)));
        seats.add(new LiveGame.Seat("Opponent", "mono-red.dck", null));
        JsonObject result = LiveGame.play(decksDir(), seats, 42, null, GameType.Constructed, 4);
        Thread.sleep(300);
        save(you, "seat1");
        System.out.println("  replies " + you.sandboxReplies + " opp " + opp);
        check(!result.has("practice") && !result.has("practiceGame"), "not a practice game");
        check(you.sandboxReplies.size() == 1 && !you.sandboxReplies.get(0).get("ok").getAsBoolean()
                && str(you.sandboxReplies.get(0), "error").contains("Practice"), "refused with an error: " + you.sandboxReplies);
        check(!LiveTests.has(you, m -> m.has("state") && m.getAsJsonObject("state").has("practice")), "no state.practice in a normal game");
        check(result.get("turns").getAsInt() >= 4, "the game went on: " + result.get("turns"));
    }

    private static String str(JsonObject o, String k) { return ScriptPolicy.str(o, k); }
}
