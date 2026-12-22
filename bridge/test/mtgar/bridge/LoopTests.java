// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.BoardsQaTests.Bot;
import static mtgar.bridge.BoardsQaTests.S;
import static mtgar.bridge.BoardsQaTests.is;
import static mtgar.bridge.BoardsQaTests.j;
import static mtgar.bridge.BoardsQaTests.opt;
import static mtgar.bridge.BoardsQaTests.pick;
import static mtgar.bridge.BoardsQaTests.play;
import static mtgar.bridge.BoardsQaTests.player;
import static mtgar.bridge.BoardsQaTests.scenarioFile;
import static mtgar.bridge.BoardsQaTests.sourceName;
import static mtgar.bridge.BoardsQaTests.stackEmpty;
import static mtgar.bridge.BoardsQaTests.turn;
import static mtgar.bridge.LiveTests.check;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * R26 loops (LoopRepeat): "This looks like a loop. Keep repeating?" through the real protocol. The owner's game: Vito, Thorn
 * of the Dusk Rose + Exquisite Blood vs three opponents (Ashling, Brannoc, Corvina), every Vito trigger a "target opponent"
 * question. The offer comes at the 4th repeat; accepting it finishes the game with no more questions; "Repeat N times",
 * Stop and the safety cap stop it; separate triggers in one turn and simultaneous triggers of one card never get the offer.
 */
final class LoopTests {
    private LoopTests() {}

    /** {name, "always" | "named"}: "named" runs only when named (long). */
    static final String[][] TESTS = {
        {"loopVitoOffer", "always"}, {"loopVitoNoStops", "always"}, {"loopVitoCount", "always"}, {"loopVitoStop", "always"},
        {"loopNoNagSeparate", "always"}, {"loopNoNagSimultaneous", "always"}, {"loopVitoCap", "always"},
        {"loopBloodchief", "always"}, {"loopAiDrain", "always"},
    };

    static void run(String name) throws Exception {
        switch (name) {
            case "loopVitoOffer" -> vitoOffer(true);
            case "loopVitoNoStops" -> vitoOffer(false);
            case "loopVitoCount" -> vitoCount();
            case "loopVitoStop" -> vitoStop();
            case "loopVitoCap" -> vitoCap();
            case "loopNoNagSeparate" -> noNagSeparate();
            case "loopNoNagSimultaneous" -> noNagSimultaneous();
            case "loopBloodchief" -> bloodchief();
            case "loopAiDrain" -> aiDrain();
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }

    static final String[] OPPS = { "Ashling", "Brannoc", "Corvina" };
    static final String VITO = "Vito, Thorn of the Dusk Rose";

    static List<String> scenario(String file, int oppLife) throws Exception {
        List<String> sc = new ArrayList<>(scenarioFile(file));
        if (oppLife > 0) {
            sc.removeIf(l -> l.matches("p[123]life=.*"));
            for (int i = 1; i <= 3; i++) sc.add("p" + i + "life=" + oppLife);
        }
        return sc;
    }

    static JsonObject game(List<String> sc, Bot you, int maxSeconds) throws Exception {
        return play(sc, maxSeconds, new S("You", you), new S(OPPS[0], null), new S(OPPS[1], null), new S(OPPS[2], null));
    }

    /** The option id of this player in a target question, or -1. */
    static int playerOpt(JsonObject d, String name) {
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (name.equals(ScriptPolicy.str(o, "player")) && !o.has("button")) return o.get("id").getAsInt();
        }
        return -1;
    }

    /** The first opponent (in seat order) this target question can target. */
    static JsonObject firstOpp(JsonObject d) {
        for (String n : OPPS) if (playerOpt(d, n) >= 0) return pick(d, playerOpt(d, n));
        return null;
    }

    static boolean vito(JsonObject d) { return is(d, "target") && sourceName(d).equals(VITO); }

    /** Cast Chaplain's Blessing (once per call of the predicate's caller) at an empty-stack priority. */
    static JsonObject castBlessing(JsonObject d) {
        return is(d, "priority") && stackEmpty(d) && opt(d, "Cast Chaplain") >= 0 ? pick(d, opt(d, "Cast Chaplain")) : null;
    }

    /** The "loop" messages the bot got, in order. */
    static List<JsonObject> loops(Bot b) {
        List<JsonObject> out = new ArrayList<>();
        synchronized (b) { for (JsonObject m : b.kept) if ("loop".equals(ScriptPolicy.str(m, "type"))) out.add(m); }
        return out;
    }

    static String lives(JsonObject state) {
        if (state == null) return "?";
        StringBuilder b = new StringBuilder();
        for (String n : new String[] { "You", OPPS[0], OPPS[1], OPPS[2] }) {
            JsonObject p = player(state, n);
            b.append(n).append('=').append(p == null ? "-" : p.get("life")).append(' ');
        }
        return b.toString().trim();
    }

    static JsonObject lastStop(Bot b) {
        JsonObject last = null;
        for (JsonObject m : loops(b)) if (!m.get("running").getAsBoolean()) last = m;
        return last;
    }

    static void checkWon(JsonObject r, Bot you) {
        check("You".equals(ScriptPolicy.str(r, "winner")), "You won (every opponent drained): winner=" + r.get("winner") + " draw=" + r.get("draw"));
        check(!r.has("stoppedBy"), "the watchdog left the loop alone: " + r.get("stoppedBy"));
        check(!r.has("timedOut"), "no time-out");
        check(you.gameOver != null, "You got gameOver");
        for (String n : OPPS) {
            JsonObject p = player(you.gameOver.getAsJsonObject("state"), n);
            check(p == null || p.get("life").getAsInt() <= 0 || (p.has("lost") && p.get("lost").getAsBoolean()), n + " is out: " + (p == null ? null : p.get("life")));
        }
        check(you.stats.errors == 0, "no protocol errors: " + you.stats.errors);
    }

    // ------------------------------------------------------------------ the offer, accepted: the game finishes by itself

    /**
     * 40 life each, 5 per drain: 24 Vito triggers. Questions 1-3 are answered by hand (Ashling); the 4th carries "loopOffer"
     * (source Vito, count 4, players Ashling first); the reply "untilOut" with the order Ashling, Brannoc, Corvina answers it
     * and every later one: no further decision of any kind reaches the player, Ashling then Brannoc then Corvina are drained,
     * and the plan reports 21 answers (4th to 24th) and ends with "The game is over". smart = the app's smart stops (off: the
     * player is asked priority with each trigger on the stack, and the plan passes it).
     */
    static void vitoOffer(boolean smart) throws Exception {
        List<JsonObject> targets = new ArrayList<>();
        int[] after = { 0 };
        boolean[] cast = { false }, accepted = { false };
        List<String> afterKinds = new ArrayList<>();
        List<String> logLines = new ArrayList<>();
        java.util.function.Function<JsonObject, JsonObject> brain = d -> {
            if (accepted[0]) { after[0]++; afterKinds.add(ScriptPolicy.str(d, "kind") + ":" + sourceName(d)); }
            if (!cast[0] && castBlessing(d) != null) { cast[0] = true; return castBlessing(d); }
            if (vito(d)) {
                targets.add(d);
                JsonObject r = pick(d, playerOpt(d, "Ashling"));
                if (d.has("loopOffer") && !accepted[0]) { accepted[0] = true; r.add("loop", j("{'mode':'untilOut','order':['Ashling','Brannoc','Corvina']}")); }
                return r;
            }
            return null;
        };
        Bot you = new Bot(brain) {
            @Override
            public synchronized JsonObject onMessage(JsonObject msg) {   // the game log, to show the drains in order
                if (msg.has("log") && msg.get("log").isJsonArray())
                    for (JsonElement e : msg.getAsJsonArray("log")) logLines.add(e.isJsonObject() ? ScriptPolicy.str(e.getAsJsonObject(), "text") : e.toString());
                return super.onMessage(msg);
            }
        };
        you.smartStops = smart;
        JsonObject r = game(scenario("loop-vito.state", 40), you, 180);
        if (Boolean.getBoolean("mtgar.loops.log")) for (String l : logLines) System.out.println("    log: " + l);
        System.out.println("  " + you.stats);
        System.out.println("  Vito questions asked: " + targets.size() + "; decisions after accepting: " + after[0] + " " + afterKinds);
        for (JsonObject m : loops(you)) if (!m.get("running").getAsBoolean() || m.has("switched")) System.out.println("  loop: " + m);
        System.out.println("  life at the questions: " + lives(targets.isEmpty() ? null : targets.get(0).getAsJsonObject("state")) + " ... "
                + lives(targets.isEmpty() ? null : targets.get(targets.size() - 1).getAsJsonObject("state")) + "; at the end: "
                + lives(you.gameOver == null ? null : you.gameOver.getAsJsonObject("state")));
        check(cast[0], "Chaplain's Blessing was cast");
        check(targets.size() == 4, "4 Vito questions reached the player (the 4th with the offer): " + targets.size());
        for (int i = 0; i < Math.min(3, targets.size()); i++) check(!targets.get(i).has("loopOffer"), "no offer on question " + (i + 1));
        JsonObject offer = targets.size() >= 4 ? targets.get(3).getAsJsonObject("loopOffer") : null;
        check(offer != null, "the 4th Vito question offers to repeat");
        if (offer != null) {
            check(VITO.equals(ScriptPolicy.str(offer, "source")), "offer source: " + offer);
            check(offer.get("count").getAsInt() == 4, "offer count 4: " + offer);
            check("Ashling".equals(offer.getAsJsonArray("players").get(0).getAsString()) && offer.getAsJsonArray("players").size() == 3,
                    "offer players: Ashling first, then the other two: " + offer.get("players"));
            check(offer.get("answer").getAsInt() == playerOpt(targets.get(3), "Ashling"), "offer answer is Ashling's option: " + offer);
        }
        for (int i = 1; i < targets.size(); i++)
            check(targets.get(i).get("chain").getAsInt() > targets.get(i - 1).get("chain").getAsInt(), "a new chain number for each trigger (the table's Chosen chip restarts): " + targets.get(i).get("chain"));
        check(after[0] == 0, "no decision after accepting: " + after[0] + " " + afterKinds);
        List<String> switched = new ArrayList<>();
        for (JsonObject m : loops(you)) if (m.has("switched")) switched.add(ScriptPolicy.str(m, "switched"));
        // Forge picks the target itself when only one opponent is left (no question): the switch to Corvina may not be reported
        check(!switched.isEmpty() && switched.get(0).equals("Ashling can't be targeted any more: now Brannoc")
                && (switched.size() == 1 || switched.get(1).equals("Brannoc can't be targeted any more: now Corvina")), "switched in the chosen order: " + switched);
        int lastA = -1, firstB = -1, lastB = -1, firstC = -1;
        java.util.regex.Pattern loss = java.util.regex.Pattern.compile("Life: (\\w+) (\\d+) > (-?\\d+)");
        for (int i = 0; i < logLines.size(); i++) {
            java.util.regex.Matcher m = loss.matcher(logLines.get(i));
            if (!m.find() || Integer.parseInt(m.group(3)) >= Integer.parseInt(m.group(2))) continue;   // a drain (not the set-up)
            if (m.group(1).equals("Ashling")) lastA = i;
            if (m.group(1).equals("Brannoc")) { if (firstB < 0) firstB = i; lastB = i; }
            if (m.group(1).equals("Corvina") && firstC < 0) firstC = i;
        }
        check(lastA >= 0 && lastA < firstB && lastB < firstC, "drained Ashling, then Brannoc, then Corvina (game log): " + lastA + " " + firstB + "-" + lastB + " " + firstC);
        JsonObject end = lastStop(you);
        check(end != null && "The game is over".equals(ScriptPolicy.str(end, "reason")), "the plan ended with the game: " + end);
        // 24 triggers: 3 by hand, the plan answers the 4th to the 16th (Ashling's last 5, Brannoc's 8); Corvina's 8 need no
        // question (Forge targets the only opponent left by itself)
        check(end != null && end.get("done").getAsInt() == 13, "13 answers in the plan: " + end);
        checkWon(r, you);
    }

    // ------------------------------------------------------------------ "Repeat 5 times", then the offer again, then "Keep choosing"

    static void vitoCount() throws Exception {
        List<JsonObject> targets = new ArrayList<>();
        boolean[] cast = { false };
        int[] offers = { 0 };
        Bot you = new Bot(d -> {
            if (!cast[0] && castBlessing(d) != null) { cast[0] = true; return castBlessing(d); }
            if (vito(d)) {
                targets.add(d);
                JsonObject r = firstOpp(d);
                if (d.has("loopOffer")) {
                    offers[0]++;
                    r.add("loop", offers[0] == 1 ? j("{'mode':'count','n':5}") : j("{'mode':'decline'}"));
                }
                return r;
            }
            return null;
        });
        you.smartStops = true;
        JsonObject r = game(scenario("loop-vito.state", 40), you, 180);
        System.out.println("  " + you.stats + "\n  Vito questions asked: " + targets.size() + ", offers: " + offers[0]);
        for (JsonObject m : loops(you)) if (!m.get("running").getAsBoolean()) System.out.println("  loop: " + m);
        // 16 Vito questions (Ashling's 8, Brannoc's 8; Corvina, the only one left, needs none): 1-4 asked (offer on 4: "5
        // times" = 4th..8th), the 9th asked with the offer again (declined), 10-16 asked
        check(targets.size() == 12, "12 of the 16 Vito questions asked (4 answered by the plan): " + targets.size());
        check(offers[0] == 2, "offered twice (4th, then after the 5 repeats), never after Keep choosing: " + offers[0]);
        check(targets.size() > 4 && targets.get(4).has("loopOffer"), "the question right after the 5 repeats offers again");
        for (int i = 5; i < targets.size(); i++) check(!targets.get(i).has("loopOffer"), "no offer after Keep choosing (question " + i + ")");
        JsonObject end = lastStop(you);
        check(end != null && "Repeated 5 times".equals(ScriptPolicy.str(end, "reason")) && end.get("done").getAsInt() == 5, "the plan stopped after 5: " + end);
        checkWon(r, you);
    }

    // ------------------------------------------------------------------ Stop (the table's settings message), then by hand

    static void vitoStop() throws Exception {
        List<JsonObject> targets = new ArrayList<>();
        boolean[] cast = { false }, accepted = { false }, stopped = { false };
        java.util.function.Function<JsonObject, JsonObject> f = d -> {
            if (!cast[0] && castBlessing(d) != null) { cast[0] = true; return castBlessing(d); }
            if (vito(d)) {
                targets.add(d);
                JsonObject r = firstOpp(d);
                if (d.has("loopOffer") && !accepted[0]) { accepted[0] = true; r.add("loop", j("{'mode':'untilOut','order':['Ashling','Brannoc','Corvina']}")); }
                return r;
            }
            return null;
        };
        Bot you = new Bot(f) {
            @Override
            public synchronized JsonObject onMessage(JsonObject msg) {
                // the table's Stop: {"type":"settings","smartStops":{"loopStop":true}} reaches SmartStops.apply (LiveGame's sink)
                if ("loop".equals(ScriptPolicy.str(msg, "type")) && msg.get("running").getAsBoolean() && msg.get("done").getAsInt() >= 2 && !stopped[0]) {
                    stopped[0] = true;
                    Decider dd = Decider.forChannel(server);
                    if (dd != null) dd.stops.apply(j("{'loopStop':true}"), null);
                }
                return super.onMessage(msg);
            }
        };
        you.smartStops = true;
        you.measureEvery = 25;
        JsonObject r = game(scenario("loop-vito.state", 400), you, 300);
        System.out.println("  " + you.stats + "\n  Vito questions asked: " + targets.size());
        JsonObject first = null;
        for (JsonObject m : loops(you)) if (!m.get("running").getAsBoolean()) { if (first == null) first = m; System.out.println("  loop: " + m); }
        check(stopped[0], "Stop was pressed during the run");
        check(first != null && "You stopped it".equals(ScriptPolicy.str(first, "reason")), "the plan ended with Stop: " + first);
        int done = first == null ? -1 : first.get("done").getAsInt();
        check(done >= 2 && done < 157, "it stopped before the loop was over (by Stop, not the cap or the end): " + done);
        // 160 Vito questions (Corvina's 80 need none): 4 asked, then `done - 1` answered by the plan, the rest asked by hand
        // again, with no offer (declined)
        check(targets.size() == 160 - (done - 1), "every question after Stop came to the player: " + targets.size() + " (done " + done + ")");
        for (int i = 4; i < targets.size(); i++) if (targets.get(i).has("loopOffer")) { check(false, "no offer again after Stop (question " + (i + 1) + ")"); break; }
        checkWon(r, you);
    }

    // ------------------------------------------------------------------ the safety cap (500), then the offer again

    static void vitoCap() throws Exception {
        List<JsonObject> targets = new ArrayList<>();
        boolean[] cast = { false };
        int[] offers = { 0 };
        Bot you = new Bot(d -> {
            if (!cast[0] && castBlessing(d) != null) { cast[0] = true; return castBlessing(d); }
            if (vito(d)) {
                targets.add(d);
                JsonObject r = firstOpp(d);
                if (d.has("loopOffer")) { offers[0]++; r.add("loop", j("{'mode':'untilOut','order':['Ashling','Brannoc','Corvina']}")); }
                return r;
            }
            return null;
        });
        you.smartStops = true;
        you.measureEvery = 50;
        long t0 = System.currentTimeMillis();
        JsonObject r = game(scenario("loop-vito.state", 2000), you, 600);
        System.out.println("  " + you.stats + "\n  Vito questions asked: " + targets.size() + ", offers: " + offers[0] + " in " + (System.currentTimeMillis() - t0) + " ms");
        List<JsonObject> ends = new ArrayList<>();
        for (JsonObject m : loops(you)) if (!m.get("running").getAsBoolean()) { ends.add(m); System.out.println("  loop: " + m); }
        check(ends.size() == 2, "two runs: " + ends.size());
        check(!ends.isEmpty() && ScriptPolicy.str(ends.get(0), "reason").startsWith("Safety cap reached") && ends.get(0).get("done").getAsInt() == LoopRepeat.CAP,
                "the first run stopped at the cap: " + (ends.isEmpty() ? null : ends.get(0)));
        check(offers[0] == 2 && targets.size() == 5, "asked 4 times, then once more at the cap (offered again): " + targets.size() + " / " + offers[0]);
        check(ends.size() == 2 && "The game is over".equals(ScriptPolicy.str(ends.get(1), "reason")) && ends.get(1).get("done").getAsInt() == 800 - 3 - LoopRepeat.CAP,
                "the second run finished the game: " + (ends.size() < 2 ? null : ends.get(1)));
        checkWon(r, you);
    }

    // ------------------------------------------------------------------ not loops: never offered

    /** Four Chaplain's Blessings cast one after the other with Vito out: four Vito triggers in one turn, no offer. */
    static void noNagSeparate() throws Exception {
        List<JsonObject> targets = new ArrayList<>();
        int[] casts = { 0 };
        Bot you = new Bot(d -> {
            if (turn(d) >= 2) return BoardsQaTests.concede();
            JsonObject c = castBlessing(d);
            if (c != null) { casts[0]++; return c; }
            if (vito(d)) { targets.add(d); return pick(d, playerOpt(d, "Ashling")); }
            return null;
        });
        you.smartStops = true;
        game(scenario("loop-vito-separate.state", 0), you, 120);
        System.out.println("  casts: " + casts[0] + ", Vito questions: " + targets.size());
        check(casts[0] == 4, "four Blessings cast: " + casts[0]);
        check(targets.size() == 4, "four Vito questions: " + targets.size());
        for (JsonObject t : targets) check(!t.has("loopOffer"), "no loop offer for separate triggers");
        check(loops(you).isEmpty(), "no loop messages");
        check(you.stats.errors == 0, "no protocol errors");
    }

    /** Five Defiant Bloodlords, one Blessing: five simultaneous "target opponent" triggers of one card, no offer. */
    static void noNagSimultaneous() throws Exception {
        List<JsonObject> targets = new ArrayList<>();
        boolean[] cast = { false };
        Bot you = new Bot(d -> {
            if (turn(d) >= 2) return BoardsQaTests.concede();
            if (!cast[0] && castBlessing(d) != null) { cast[0] = true; return castBlessing(d); }
            if (is(d, "target") && sourceName(d).equals("Defiant Bloodlord")) { targets.add(d); return pick(d, playerOpt(d, "Ashling")); }
            return null;
        });
        you.smartStops = true;
        game(scenario("loop-bloodlords.state", 0), you, 120);
        System.out.println("  Bloodlord questions: " + targets.size());
        check(cast[0], "the Blessing was cast");
        check(targets.size() == 5, "five Bloodlord target questions: " + targets.size());
        for (JsonObject t : targets) check(!t.has("loopOffer"), "no loop offer for simultaneous triggers");
        check(you.stats.errors == 0, "no protocol errors");
    }

    /**
     * 0.3.3 (combos audit #3): Bloodchief Ascension + Mindcrank in 1v1 with a real library. Every "lose 2 life?" answer is the
     * same loop, but each one mills two cards, so one more Bloodchief trigger waits on the stack each round: no repeat is offered over it.
     */
    static void bloodchief() throws Exception {
        List<JsonObject> asked = new ArrayList<>();
        List<String> kinds = new ArrayList<>();
        boolean[] cast = { false };
        java.util.function.Function<JsonObject, JsonObject> brain = d -> {
            if (!cast[0] && is(d, "priority") && stackEmpty(d) && opt(d, "Cast Shock") >= 0) { cast[0] = true; return pick(d, opt(d, "Cast Shock")); }
            if (cast[0]) kinds.add(ScriptPolicy.str(d, "kind"));
            if (is(d, "target") && cast[0] && asked.isEmpty()) { int o = playerOpt(d, "Opponent"); if (o >= 0) return pick(d, o); }
            if (ScriptPolicy.str(d, "prompt").contains("Bloodchief")) {
                asked.add(d);
                int yes = opt(d, "Yes");
                return yes >= 0 ? pick(d, yes) : null;
            }
            return null;
        };
        Bot you = new Bot(brain);
        JsonObject r = play(scenarioFile("loop-bloodchief.state"), 120, new S("You", you), new S("Opponent", null));
        int first = -1;
        for (int i = 0; i < asked.size(); i++) if (asked.get(i).has("loopOffer")) { first = i + 1; break; }
        System.out.println("  Bloodchief questions: " + asked.size() + ", first offer at " + first + "; winner " + r.get("winner")
                + "; question kinds after Shock: " + new java.util.LinkedHashSet<>(kinds));
        check(cast[0], "Shock was cast");
        check(asked.size() >= 6, "the loop ran (6+ Bloodchief questions): " + asked.size());
        check(first < 0, "more triggers wait each round, so no repeat is offered: " + first + " of " + asked.size());
    }

    /**
     * 0.3.3 (combos audit #6): the AI's Vito + Exquisite Blood drain you 2 at a time from 40 (about 20 Vito triggers, each
     * targeting you). The 2nd stop for the same trigger says so ("repeatStop"); Resolve all pressed there lets every later
     * one through, so you are not stopped again (Resolve all used to be cancelled at each one).
     */
    static void aiDrain() throws Exception {
        boolean[] cast = { false }, pressed = { false };
        int[] before = { 0 }, after = { 0 };
        java.util.function.Function<JsonObject, JsonObject> brain = d -> {
            if (!cast[0] && is(d, "priority") && stackEmpty(d) && opt(d, "Cast Sign in Blood") >= 0) { cast[0] = true; return pick(d, opt(d, "Cast Sign in Blood")); }
            if (is(d, "target") && cast[0] && before[0] == 0) { int o = playerOpt(d, "You"); if (o >= 0) return pick(d, o); }
            if (is(d, "priority") && ScriptPolicy.str(d, "stop").contains("Vito")) {
                if (pressed[0]) { after[0]++; return null; }
                before[0]++;
                if (d.has("repeatStop")) {
                    pressed[0] = true;
                    JsonObject r = pick(d, opt(d, "Pass"));
                    r.add("smartStops", j("{'enabled':true,'oppPace':'off','resolveAll':true}"));
                    return r;
                }
            }
            return null;
        };
        Bot you = new Bot(brain) {
            @Override
            public synchronized JsonObject onMessage(JsonObject msg) {
                JsonObject r = super.onMessage(msg);
                if (r != null && !r.has("smartStops") && !r.has("concede")) r.add("smartStops", j("{'enabled':true,'oppPace':'off'}"));
                return r;
            }
        };
        JsonObject r = play(scenarioFile("loop-ai-drain.state"), 120, new S("You", you), new S("Opponent", null));
        System.out.println("  Vito stops before Resolve all: " + before[0] + ", after: " + after[0] + "; winner " + r.get("winner"));
        check(cast[0], "Sign in Blood was cast");
        check(pressed[0] && before[0] <= 3, "the same trigger stopping you again is said by the 2nd or 3rd stop: " + before[0]);
        check(after[0] == 0, "Resolve all lets the rest of the loop through: " + after[0] + " more stops");
        check("Opponent".equals(ScriptPolicy.str(r, "winner")), "the loop ran to its end (you lost): " + r.get("winner"));
    }
}
