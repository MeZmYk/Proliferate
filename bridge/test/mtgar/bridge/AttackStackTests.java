// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.BoardsQaTests.is;
import static mtgar.bridge.BoardsQaTests.pick;
import static mtgar.bridge.LiveTests.check;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * R18 attack (owner reports A and B).
 * A: a stack of identical tokens: the table sends N of M members (one option per member); Forge attacks / blocks with exactly N.
 * B: goad. "All -> Corvina" did not pick the creatures Corvina had goaded (Forge offers no "Toxrill attacks Corvina" option while
 *    another player can be attacked). The server marks why a creature must attack ("mustWhy") and its best defenders
 *    ("mustBest"); the table's "All -> X" (mirrored in allTo below) then sends those creatures to a legal player. Forge must
 *    accept that declaration the first time, and its own refusal of an incomplete one must name the creatures.
 */
final class AttackStackTests {
    private AttackStackTests() {}

    // ------------------------------------------------------------------ helpers (mirror decide.js renderAttack)

    static List<JsonObject> options(JsonObject d) {
        List<JsonObject> out = new ArrayList<>();
        for (JsonElement e : d.getAsJsonArray("options")) out.add(e.getAsJsonObject());
        return out;
    }
    static int cardId(JsonObject o) { return o.getAsJsonObject("card").get("id").getAsInt(); }
    static String cardName(JsonObject o) { return ScriptPolicy.str(o.getAsJsonObject("card"), "name"); }
    static boolean must(JsonObject o) { return o.has("mustAttack") && o.get("mustAttack").getAsBoolean(); }
    /** decide.js: a must-attack option counts as "best" unless the server says otherwise. */
    static boolean best(JsonObject o) { return !o.has("mustBest") || o.get("mustBest").getAsBoolean(); }
    static JsonObject option(JsonObject d, int card, String defender) {
        for (JsonObject o : options(d)) if (cardId(o) == card && defender.equals(ScriptPolicy.str(o, "defender"))) return o;
        return null;
    }
    static JsonObject bestOption(JsonObject d, int card, String prefer) {
        JsonObject p = option(d, card, prefer);   // decide.js bestOpt
        if (p != null && best(p)) return p;
        for (JsonObject o : options(d)) if (cardId(o) == card && must(o) && o.has("mustBest") && o.get("mustBest").getAsBoolean()) return o;
        for (JsonObject o : options(d)) if (cardId(o) == card && best(o)) return o;
        return null;
    }

    /** The table's "All -> x": every creature that can attack x does (a must-attack one only where it satisfies its
     *  requirement); a must-attack creature that can't is sent to its first best defender instead. Option ids. */
    static int[] allTo(JsonObject d, String x) {
        Map<Integer, Integer> atk = new LinkedHashMap<>();
        Set<Integer> cards = new LinkedHashSet<>();
        for (JsonObject o : options(d)) cards.add(cardId(o));
        for (int c : cards) {
            JsonObject o = option(d, c, x);
            boolean m = options(d).stream().anyMatch(q -> cardId(q) == c && must(q));
            JsonObject b = m ? bestOption(d, c, x) : null;
            if (o != null && (!m || best(o) || b == null)) atk.put(c, o.get("id").getAsInt());
            else if (b != null) atk.put(c, b.get("id").getAsInt());
        }
        return atk.values().stream().mapToInt(Integer::intValue).toArray();
    }

    static String labels(JsonObject d) {
        StringBuilder b = new StringBuilder();
        for (JsonObject o : options(d)) b.append(o.get("id")).append(':').append(ScriptPolicy.str(o, "label")).append(must(o) ? "[must " + ScriptPolicy.str(o, "mustWhy") + (best(o) ? " best" : "") + "]" : "").append("; ");
        return b.toString();
    }

    /** Defender name per attacking card id, from a state's "combat". */
    static Map<Integer, String> combat(JsonObject st) {
        Map<Integer, String> out = new LinkedHashMap<>();
        if (st == null || !st.has("combat")) return out;
        for (JsonElement e : st.getAsJsonArray("combat")) {
            JsonObject a = e.getAsJsonObject();
            out.put(a.get("id").getAsInt(), ScriptPolicy.str(a, "attacking"));
        }
        return out;
    }

    /** One scripted game: the attack / block questions it saw and the first state after our declaration that shows it. */
    static final class Run {
        final List<JsonObject> attackQs = new ArrayList<>(), blockQs = new ArrayList<>();
        // what happened after our declaration (updates carry the events; a state is not sent with every update):
        // attack: the first AttackersDeclared ("attacks"); block: the blockers that dealt combat damage to the attacker
        final Map<Integer, String> attacks = new LinkedHashMap<>();
        final Set<Integer> blockersHit = new java.util.HashSet<>();
        volatile boolean done;
        volatile int blockedAttacker = -1;
    }

    interface Answer { JsonObject apply(JsonObject d, int n); }

    static boolean anyBlocked(JsonObject st) {
        if (st == null || !st.has("combat")) return false;
        for (JsonElement e : st.getAsJsonArray("combat")) if (e.getAsJsonObject().getAsJsonArray("blockedBy").size() > 0) return true;
        return false;
    }

    static Run play(String scenario, String[] seats, Answer attack, Answer block) throws Exception {
        List<String> sc = BoardsQaTests.scenarioFile(scenario);
        Run run = new Run();
        BoardsQaTests.Bot you = new BoardsQaTests.Bot(d -> {
            if (is(d, "attack") && attack != null && !run.done) {
                run.attackQs.add(d);
                if (run.attackQs.size() == 1) System.out.println("  attack question (turn " + BoardsQaTests.turn(d) + "): " + labels(d));
                if (run.attackQs.size() > 4) return BoardsQaTests.concede();   // never loop on a refusal
                return attack.apply(d, run.attackQs.size());
            }
            if (is(d, "block") && block != null && !run.done) {
                run.blockQs.add(d);
                if (run.blockQs.size() > 4) return BoardsQaTests.concede();
                JsonObject reply = block.apply(d, run.blockQs.size());
                if (reply.has("choose") && reply.getAsJsonArray("choose").size() > 0) {
                    int first = reply.getAsJsonArray("choose").get(0).getAsInt();
                    for (JsonObject o : options(d)) if (o.get("id").getAsInt() == first && o.has("attacker")) run.blockedAttacker = o.getAsJsonObject("attacker").get("id").getAsInt();
                }
                return reply;
            }
            if (run.done || BoardsQaTests.turn(d) > 4) return BoardsQaTests.concede();
            return null;
        }) {
            @Override
            public synchronized JsonObject onMessage(JsonObject msg) {   // every update, not only decisions
                String ev = ScriptPolicy.str(msg, "event");
                if (!run.done && attack != null && !run.attackQs.isEmpty() && "AttackersDeclared".equals(ev) && msg.has("attacks")) {
                    for (JsonElement e : msg.getAsJsonArray("attacks")) {
                        JsonObject a = e.getAsJsonObject();
                        run.attacks.put(a.get("attacker").getAsInt(), ScriptPolicy.str(a, "defender"));
                    }
                    run.done = true;
                }
                if (!run.done && block != null && !run.blockQs.isEmpty()) {
                    if ("DamageDealt".equals(ev) && msg.has("targetId") && msg.get("targetId").getAsInt() == run.blockedAttacker && msg.has("source")) run.blockersHit.add(msg.get("source").getAsInt());
                    if ("CombatEnded".equals(ev)) run.done = true;
                }
                return super.onMessage(msg);
            }
        };
        BoardsQaTests.S[] s = new BoardsQaTests.S[seats.length];
        for (int i = 0; i < seats.length; i++) s[i] = new BoardsQaTests.S(seats[i], i == 0 ? you : null);
        BoardsQaTests.play(sc, 90, s);
        String dump = System.getenv("R18_DUMP");   // a folder: the first question as a table fixture (standalone.html?fixture=)
        if (dump != null) {
            for (List<JsonObject> qs : List.of(run.attackQs, run.blockQs)) {
                if (qs.isEmpty()) continue;
                com.google.gson.JsonArray arr = new com.google.gson.JsonArray();
                arr.add(qs.get(0));
                java.nio.file.Files.writeString(java.nio.file.Path.of(dump, scenario.replace(".state", "") + "-" + ScriptPolicy.str(qs.get(0), "kind") + ".json"), arr.toString());
            }
        }
        return run;
    }

    static final String[] POD = { "You", "Corvina", "Brannoc", "Ashling" };

    /** Card ids of one attack question by name ("Slug*" = the free Slugs, "Slug!" = the goaded one). */
    static final class Ids {
        int toxrill = -1, bears = -1, giant = -1, goadedSlug = -1;
        final List<Integer> slugs = new ArrayList<>();
        Ids(JsonObject d) {
            for (JsonObject o : options(d)) {
                int id = cardId(o);
                String n = cardName(o);
                JsonObject c = o.getAsJsonObject("card");
                if (n.startsWith("Toxrill")) toxrill = id;
                else if (n.equals("Grizzly Bears")) bears = id;
                else if (n.equals("Hill Giant")) giant = id;
                else if (n.startsWith("Slug")) {
                    if (c.has("goadedBy") && c.getAsJsonArray("goadedBy").size() > 0) goadedSlug = id;
                    else if (!slugs.contains(id)) slugs.add(id);
                }
            }
        }
    }

    // ------------------------------------------------------------------ B: goad

    /** An attack question of r18-goad: what the server says about each goaded creature. */
    static void goadOptionChecks(JsonObject d) {
        Ids k = new Ids(d);
        check(k.toxrill > 0 && k.goadedSlug > 0 && k.giant > 0 && k.bears > 0 && k.slugs.size() == 4, "the board: Toxrill, a goaded Slug, 4 free Slugs, Hill Giant, Grizzly Bears");
        check(option(d, k.toxrill, "Corvina") == null, "no \"Toxrill attacks Corvina\" option (goaded by Corvina, others can be attacked)");
        check(option(d, k.goadedSlug, "Corvina") == null, "no option for the goaded Slug to attack Corvina");
        check(option(d, k.giant, "Brannoc") == null, "no option for Hill Giant (goaded by Brannoc) to attack Brannoc");
        JsonObject tb = option(d, k.toxrill, "Brannoc"), ta = option(d, k.toxrill, "Ashling");
        check(tb != null && ta != null, "Toxrill can attack Brannoc and Ashling");
        if (tb != null && ta != null) {
            check(must(tb), "Toxrill is marked mustAttack");
            check("Goaded by Corvina".equals(ScriptPolicy.str(tb, "mustWhy")), "mustWhy says who goaded it: " + tb.get("mustWhy"));
            check(tb.has("mustBest") && tb.get("mustBest").getAsBoolean() && best(ta), "attacking Brannoc or Ashling satisfies the goad (mustBest)");
        }
        JsonObject g = option(d, k.giant, "Corvina");
        check(g != null && "Goaded by Brannoc".equals(ScriptPolicy.str(g, "mustWhy")), "Hill Giant: Goaded by Brannoc: " + (g == null ? null : g.get("mustWhy")));
        JsonObject b = option(d, k.bears, "Corvina");
        check(b != null && !must(b) && !b.has("mustWhy"), "Grizzly Bears is free (no mustAttack / mustWhy)");
    }

    /** "All -> Corvina": accepted the first time; the goaded ones go elsewhere, everything else at Corvina. */
    static void goadAllToGoader() throws Exception {
        Run r = play("r18-goad.state", POD, (d, n) -> pick(d, allTo(d, "Corvina")), null);
        check(!r.attackQs.isEmpty(), "the attack question came");
        if (r.attackQs.isEmpty()) return;
        JsonObject d = r.attackQs.get(0);
        goadOptionChecks(d);
        Ids k = new Ids(d);
        System.out.println("  All -> Corvina sends " + allTo(d, "Corvina").length + " creatures");
        check(r.attackQs.size() == 1, "Forge accepted the declaration the first time (attack questions: " + r.attackQs.size() + ")"
                + (r.attackQs.size() > 1 ? " prompt: " + ScriptPolicy.str(r.attackQs.get(1), "prompt") : ""));
        Map<Integer, String> c = r.attacks;
        System.out.println("  combat: " + c);
        check(c.size() == 8, "all 8 creatures attack: " + c);
        check(c.containsKey(k.toxrill) && !"Corvina".equals(c.get(k.toxrill)), "Toxrill attacks someone other than Corvina: " + c.get(k.toxrill));
        check(c.containsKey(k.goadedSlug) && !"Corvina".equals(c.get(k.goadedSlug)), "the goaded Slug attacks someone other than Corvina: " + c.get(k.goadedSlug));
        check("Corvina".equals(c.get(k.giant)), "Hill Giant (goaded by Brannoc) attacks Corvina: " + c.get(k.giant));
        check("Corvina".equals(c.get(k.bears)), "Grizzly Bears attacks Corvina: " + c.get(k.bears));
        for (int id : k.slugs) check("Corvina".equals(c.get(id)), "free Slug " + id + " attacks Corvina: " + c.get(id));
    }

    /** "All -> Brannoc": Hill Giant (goaded by Brannoc) goes elsewhere, Toxrill and the goaded Slug go to Brannoc. */
    static void goadAllToOther() throws Exception {
        Run r = play("r18-goad.state", POD, (d, n) -> pick(d, allTo(d, "Brannoc")), null);
        check(r.attackQs.size() == 1, "accepted the first time: " + r.attackQs.size());
        if (r.attackQs.isEmpty()) return;
        Ids k = new Ids(r.attackQs.get(0));
        Map<Integer, String> c = r.attacks;
        System.out.println("  combat: " + c);
        check(c.size() == 8, "all 8 creatures attack: " + c);
        check("Brannoc".equals(c.get(k.toxrill)) && "Brannoc".equals(c.get(k.goadedSlug)), "Toxrill and the goaded Slug attack Brannoc: " + c);
        check(c.containsKey(k.giant) && !"Brannoc".equals(c.get(k.giant)), "Hill Giant attacks someone other than Brannoc: " + c.get(k.giant));
    }

    /** Leaving the goaded creatures home is refused (and the refusal names them); the table's pre-assignment is accepted. */
    static void goadRefusedThenPreassigned() throws Exception {
        Run r = play("r18-goad.state", POD, (d, n) -> {
            Ids k = new Ids(d);
            if (n == 1) return pick(d, option(d, k.bears, "Corvina").get("id").getAsInt());   // Bears only
            List<Integer> ids = new ArrayList<>();   // decide.js: must-attack creatures pre-assigned (aimed at Corvina first)
            for (int c : new LinkedHashSet<>(options(d).stream().filter(AttackStackTests::must).map(AttackStackTests::cardId).toList())) {
                JsonObject b = bestOption(d, c, "Corvina");
                if (b != null) ids.add(b.get("id").getAsInt());
            }
            return pick(d, ids.stream().mapToInt(Integer::intValue).toArray());
        }, null);
        check(r.attackQs.size() == 2, "refused once, then accepted: " + r.attackQs.size() + " attack questions");
        if (r.attackQs.size() < 2) return;
        String p = ScriptPolicy.str(r.attackQs.get(1), "prompt");
        System.out.println("  refusal: " + p);
        check(p.contains("Last try was invalid") && p.contains("Must attack if able") && p.contains("Toxrill"), "the refusal names the must-attack creatures: " + p);
        goadOptionChecks(r.attackQs.get(1));
        Ids k = new Ids(r.attackQs.get(1));
        Map<Integer, String> c = r.attacks;
        System.out.println("  combat: " + c);
        check(c.size() == 3 && c.containsKey(k.toxrill) && c.containsKey(k.goadedSlug) && c.containsKey(k.giant), "exactly the three goaded creatures attack: " + c);
        check("Corvina".equals(c.get(k.giant)), "Hill Giant pre-assigned to Corvina (the aimed player): " + c.get(k.giant));
    }

    /** Goaded by the only opponent: the creature must attack that player, and "All -> Corvina" includes it. */
    static void goadOnlyOpponent() throws Exception {
        Run r = play("r18-goad-duel.state", new String[] { "You", "Corvina" }, (d, n) -> pick(d, allTo(d, "Corvina")), null);
        check(!r.attackQs.isEmpty(), "the attack question came");
        if (r.attackQs.isEmpty()) return;
        Ids k = new Ids(r.attackQs.get(0));
        JsonObject t = option(r.attackQs.get(0), k.toxrill, "Corvina");
        check(t != null && must(t) && t.get("mustBest").getAsBoolean(), "Toxrill may (and must) attack Corvina, its only opponent: " + t);
        check(t != null && "Goaded by Corvina".equals(ScriptPolicy.str(t, "mustWhy")), "mustWhy: " + (t == null ? null : t.get("mustWhy")));
        check(r.attackQs.size() == 1, "accepted the first time: " + r.attackQs.size());
        Map<Integer, String> c = r.attacks;
        System.out.println("  combat: " + c);
        check(c.size() == 2 && "Corvina".equals(c.get(k.toxrill)) && "Corvina".equals(c.get(k.bears)), "Toxrill and Grizzly Bears attack Corvina: " + c);
    }

    // ------------------------------------------------------------------ A: N of M stacked tokens

    static List<JsonObject> slugOptions(JsonObject d, String defender) {
        List<JsonObject> out = new ArrayList<>();
        for (JsonObject o : options(d)) if (cardName(o).startsWith("Slug") && (defender == null || defender.equals(ScriptPolicy.str(o, "defender")))) out.add(o);
        return out;
    }

    /** Three of five Slug tokens (one stack on the table) attack Brannoc: exactly three attack, the rest stay home. */
    static void stackAttackThreeOfFive() throws Exception {
        Run r = play("r18-stack.state", new String[] { "You", "Corvina", "Brannoc" }, (d, n) -> {
            List<JsonObject> s = slugOptions(d, "Brannoc");
            return pick(d, s.get(0).get("id").getAsInt(), s.get(1).get("id").getAsInt(), s.get(2).get("id").getAsInt());
        }, null);
        check(r.attackQs.size() == 1, "accepted the first time: " + r.attackQs.size());
        if (r.attackQs.isEmpty()) return;
        check(slugOptions(r.attackQs.get(0), "Brannoc").size() == 5, "one option per Slug token for Brannoc (5)");
        Ids k = new Ids(r.attackQs.get(0));
        Map<Integer, String> c = r.attacks;
        System.out.println("  combat: " + c);
        check(c.size() == 3 && c.values().stream().allMatch("Brannoc"::equals), "exactly 3 attack, all at Brannoc: " + c);
        check(!c.containsKey(k.bears), "Grizzly Bears stays home");
    }

    /** Three of five Slug tokens block Craw Wurm: exactly three blockers. */
    static void stackBlockThreeOfFive() throws Exception {
        Run r = play("r18-stack-block.state", new String[] { "You", "Corvina" }, null, (d, n) -> {
            List<JsonObject> s = new ArrayList<>();
            for (JsonObject o : options(d)) if (cardName(o).startsWith("Slug") && o.has("attacker") && ScriptPolicy.str(o.getAsJsonObject("attacker"), "name").equals("Craw Wurm")) s.add(o);
            if (s.size() < 3) return BoardsQaTests.concede();
            System.out.println("  block question: " + s.size() + " Slug options against Craw Wurm");
            return pick(d, s.get(0).get("id").getAsInt(), s.get(1).get("id").getAsInt(), s.get(2).get("id").getAsInt());
        });
        check(r.blockQs.size() == 1, "the block question came once (accepted): " + r.blockQs.size());
        int blockers = r.blockersHit.size();   // Slugs that dealt combat damage to Craw Wurm
        System.out.println("  Craw Wurm blocked by " + blockers);
        check(blockers == 3, "Craw Wurm is blocked by exactly 3 Slugs: " + blockers);
    }
}
