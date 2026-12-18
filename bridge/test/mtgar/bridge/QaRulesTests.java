// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.LiveTests.check;
import static mtgar.bridge.BoardsQaTests.is;
import static mtgar.bridge.BoardsQaTests.pick;
import static mtgar.bridge.BoardsQaTests.player;
import static mtgar.bridge.BoardsQaTests.sourceName;
import static mtgar.bridge.BoardsQaTests.stackEmpty;
import static mtgar.bridge.BoardsQaTests.turn;
import static mtgar.bridge.BoardsQaTests.phase;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import mtgar.bridge.BoardsQaTests.Bot;
import mtgar.bridge.BoardsQaTests.S;

/**
 * QA 0.2.1 (agent a7, docs/QA-PLAN-0.2.1.md section 6, M3 / M4 / M5 / M6): rules checks on small scripted boards
 * (bridge/scenarios/qa-rules-*.state; each file's first line says what it proves). Both seats are scripted bridge seats
 * ("You" = p0, "Opponent" = p1), so every attack, block, target and answer is chosen by the test, and the result (life,
 * poison, zones, counters, damage) is checked exactly. Unanswered questions get ScriptPolicy's defaults (pass, no attack,
 * no block, auto-pay, Forge's order, Auto damage assignment).
 *
 * Run (own main, from engine/forge/forge-run, classpath = build dir + Forge jar):
 *   java -cp <build>;<forge jar> mtgar.bridge.QaRulesTests <bridge dir> [names...]      (no names = all)
 * or register in LiveTests.main:  for (String t : QaRulesTests.TESTS) run(t, only, () -> QaRulesTests.run(t));
 */
final class QaRulesTests {
    private QaRulesTests() {}

    static final String[] TESTS = {
        // M3 combat keywords
        "qaRulesFirstStrike", "qaRulesDoubleStrike", "qaRulesTrample", "qaRulesTrampleDeathtouchAuto", "qaRulesTrampleDeathtouchSplit",
        "qaRulesLifelinkDeathtouch", "qaRulesMenace", "qaRulesFlyingReachVigilance", "qaRulesIndestructible", "qaRulesProtection",
        "qaRulesTrampleProtection", "qaRulesHexproof", "qaRulesWardUnpaid", "qaRulesWardPaid",
        // M4 damage replacement and prevention
        "qaRulesPariah", "qaRulesFog", "qaRulesFogLifelink", "qaRulesFurnace", "qaRulesTorbranFurnaceFirst", "qaRulesTorbranTorbranFirst",
        "qaRulesEnergyField", "qaRulesSkullcrack",
        // M5 counters, alternate wins and losses
        "qaRulesPoison10", "qaRulesInfectPlayer", "qaRulesInfectCreature", "qaRulesToxic", "qaRulesProliferate", "qaRulesCountersCancel",
        "qaRulesExperience", "qaRulesEnergy", "qaRulesThassasOracle", "qaRulesLabManiac", "qaRulesEmptyLibrary",
        // M6 zones and triggers
        "qaRulesDies", "qaRulesEtb", "qaRulesExileUntil", "qaRulesBlink", "qaRulesTokenLeaves", "qaRulesClone", "qaRulesLegendRule",
        "qaRulesSaga", "qaRulesPlaneswalker", "qaRulesMdfcLand", "qaRulesAdventure", "qaRulesFlashback", "qaRulesCascade", "qaRulesStorm",
        "qaRulesTriggerOrder", "qaRulesSacrificeRecursion", "qaRulesSplitCard",
        // M3 (more)
        "qaRulesTrampleDeathtouchTwoBlockers", "qaRulesDoubleStrikeTrample", "qaRulesProtectionBlock", "qaRulesAttackPlaneswalker",
        "qaRulesDoubleStrikeLifelink",
    };

    public static void main(String[] args) throws Exception {
        LiveTests.bridge = Path.of(args.length > 0 ? args[0] : "../../bridge");
        List<String> only = args.length > 1 ? List.of(args).subList(1, args.length) : List.of();
        if (System.getProperty("proliferate.online") == null) System.setProperty("proliferate.online", "on");
        LiveGame.initForge();
        for (String t : TESTS) LiveTests.run(t, only, () -> run(t));
        System.out.println(LiveTests.failures == 0 ? "ALL QA-RULES TESTS PASSED" : LiveTests.failures + " QA-RULES TEST(S) FAILED");
        System.exit(LiveTests.failures == 0 ? 0 : 1);
    }

    static void run(String name) throws Exception {
        switch (name) {
            case "qaRulesFirstStrike" -> firstStrike();
            case "qaRulesDoubleStrike" -> doubleStrike();
            case "qaRulesTrample" -> trample();
            case "qaRulesTrampleDeathtouchAuto" -> trampleDeathtouch(false);
            case "qaRulesTrampleDeathtouchSplit" -> trampleDeathtouch(true);
            case "qaRulesLifelinkDeathtouch" -> lifelinkDeathtouch();
            case "qaRulesMenace" -> menace();
            case "qaRulesFlyingReachVigilance" -> flying();
            case "qaRulesIndestructible" -> indestructible();
            case "qaRulesProtection" -> protection();
            case "qaRulesTrampleProtection" -> trampleProtection();
            case "qaRulesHexproof" -> hexproof();
            case "qaRulesWardUnpaid" -> wardUnpaid();
            case "qaRulesWardPaid" -> wardPaid();
            case "qaRulesPariah" -> pariah();
            case "qaRulesFog" -> fog("qa-rules-fog.state", "Craw Wurm");
            case "qaRulesFogLifelink" -> fog("qa-rules-foglifelink.state", "Vampire Nighthawk");
            case "qaRulesFurnace" -> burn("qa-rules-furnace.state", "Shock", 16);
            case "qaRulesTorbranFurnaceFirst" -> torbran("Furnace", 14);
            case "qaRulesTorbranTorbranFirst" -> torbran("Torbran", 12);
            case "qaRulesEnergyField" -> burn("qa-rules-energyfield.state", "Shock", 20);
            case "qaRulesSkullcrack" -> burn("qa-rules-skullcrack.state", "Skullcrack", 17);
            case "qaRulesPoison10" -> poison10();
            case "qaRulesInfectPlayer" -> infectPlayer();
            case "qaRulesInfectCreature" -> infectCreature();
            case "qaRulesToxic" -> toxic();
            case "qaRulesProliferate" -> proliferate();
            case "qaRulesCountersCancel" -> countersCancel();
            case "qaRulesExperience" -> experience();
            case "qaRulesEnergy" -> energy();
            case "qaRulesThassasOracle" -> altWin("qa-rules-oracle.state", "Thassa's Oracle", "You");
            case "qaRulesLabManiac" -> altWin("qa-rules-labman.state", "Opt", "You");
            case "qaRulesEmptyLibrary" -> altWin("qa-rules-emptydraw.state", "Opt", "Opponent");
            case "qaRulesDies" -> dies();
            case "qaRulesEtb" -> etb();
            case "qaRulesExileUntil" -> exileUntil();
            case "qaRulesBlink" -> blink();
            case "qaRulesTokenLeaves" -> tokenLeaves();
            case "qaRulesClone" -> cloneGiant();
            case "qaRulesLegendRule" -> legendRule();
            case "qaRulesSaga" -> saga();
            case "qaRulesPlaneswalker" -> planeswalker();
            case "qaRulesMdfcLand" -> mdfcLand();
            case "qaRulesAdventure" -> adventure();
            case "qaRulesFlashback" -> flashback();
            case "qaRulesCascade" -> cascade();
            case "qaRulesStorm" -> storm();
            case "qaRulesTriggerOrder" -> triggerOrder();
            case "qaRulesSacrificeRecursion" -> sacrificeRecursion();
            case "qaRulesSplitCard" -> splitCard();
            case "qaRulesTrampleDeathtouchTwoBlockers" -> trampleDeathtouchTwo();
            case "qaRulesDoubleStrikeTrample" -> doubleStrikeTrample();
            case "qaRulesProtectionBlock" -> protectionBlock();
            case "qaRulesAttackPlaneswalker" -> attackPlaneswalker();
            case "qaRulesDoubleStrikeLifelink" -> doubleStrikeLifelink();
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }

    // ------------------------------------------------------------------ harness

    /** One finished game: the state after turn 1's combat (snap), the state at the end, what each seat was asked. */
    static final class Run {
        JsonObject snap, end, result;
        Bot you, opp;
        final List<JsonObject> youAsked = new ArrayList<>(), oppAsked = new ArrayList<>();
    }

    static final boolean DEBUG = Boolean.getBoolean("qa.debug");

    /**
     * Plays a qa-rules board with two scripted seats. "snap" = the last state You were sent during turn 1's end of combat,
     * second main phase or end step with an empty stack (after combat; damage still marked); "end" = the state when You concede at the first
     * priority of turn endTurn (or the game-over state if the game ended first).
     */
    static Run game(String file, Function<JsonObject, JsonObject> you, Function<JsonObject, JsonObject> opp, int endTurn) throws Exception {
        Run run = new Run();
        run.you = new Bot(d -> {
            JsonObject st = d.getAsJsonObject("state");
            if (!is(d, "priority")) run.youAsked.add(strip(d));
            if (DEBUG) System.out.println("    you  t" + turn(d) + " " + phase(d) + " " + ScriptPolicy.str(d, "kind") + " src=" + sourceName(d) + " " + labels(d) + " :: " + ScriptPolicy.str(d, "prompt"));
            if (is(d, "priority") && turn(d) >= endTurn) { run.end = st; return BoardsQaTests.concede(); }
            return you == null ? null : you.apply(d);
        }) {
            @Override
            public synchronized JsonObject onMessage(JsonObject msg) {   // every message: the last state of turn 1 after combat
                if (msg.has("state")) {
                    JsonObject st = msg.getAsJsonObject("state");
                    String ph = ScriptPolicy.str(st, "phase");
                    if (st.has("turn") && st.get("turn").getAsInt() == 1 && st.getAsJsonArray("stack").isEmpty()
                            && (ph.equals("COMBAT_END") || ph.equals("MAIN2") || ph.equals("END_OF_TURN"))) run.snap = st;
                }
                return super.onMessage(msg);
            }
        };
        run.opp = new Bot(d -> {
            if (!is(d, "priority")) run.oppAsked.add(strip(d));
            if (DEBUG) System.out.println("    opp  t" + turn(d) + " " + phase(d) + " " + ScriptPolicy.str(d, "kind") + " src=" + sourceName(d) + " " + labels(d) + " :: " + ScriptPolicy.str(d, "prompt"));
            return opp == null ? null : opp.apply(d);
        });
        run.result = BoardsQaTests.play(BoardsQaTests.scenarioFile(file), 150, new S("You", run.you), new S("Opponent", run.opp));
        if (run.end == null) run.end = run.you.gameOver != null ? run.you.gameOver.getAsJsonObject("state") : run.you.lastState;
        if (run.snap == null) run.snap = run.end;
        check(!run.result.has("timedOut"), "no time-out");
        check(run.you.stats.errors == 0 || run.you.told("lethal"), "no protocol errors (You): " + run.you.kept);
        check(run.opp.stats.errors == 0 || run.opp.told("invalid"), "no protocol errors (Opponent): " + run.opp.kept);
        System.out.println("  You: life " + life(run.end, "You") + " poison " + poison(run.end, "You") + ", Opponent: life " + life(run.end, "Opponent")
                + " poison " + poison(run.end, "Opponent") + "; winner=" + run.result.get("winner"));
        return run;
    }

    static Run game(String file, Function<JsonObject, JsonObject> you, Function<JsonObject, JsonObject> opp) throws Exception {
        return game(file, you, opp, 2);
    }

    static JsonObject strip(JsonObject d) { JsonObject c = d.deepCopy(); c.remove("state"); return c; }

    /** An option label without the "(You, #131)" disambiguation the bridge adds to card names. */
    static String norm(String label) { return label.replaceAll(" \\([^()]*#\\d+\\)", ""); }

    static List<String> labels(JsonObject d) {
        List<String> l = new ArrayList<>();
        if (d.has("options")) for (JsonElement e : d.getAsJsonArray("options")) l.add(norm(ScriptPolicy.str(e.getAsJsonObject(), "label")));
        return l;
    }

    /** The id of the first option whose (normalised) label contains text, case-insensitive; -1 if none. */
    static int opt(JsonObject d, String text) {
        if (!d.has("options")) return -1;
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (norm(ScriptPolicy.str(o, "label")).toLowerCase().contains(text.toLowerCase())) return o.get("id").getAsInt();
        }
        return -1;
    }

    /** Ids of the options whose label contains every one of the given parts (in label order). */
    static int[] idsWith(JsonObject d, String... labelsWanted) {
        List<Integer> ids = new ArrayList<>();
        for (String want : labelsWanted) {
            for (JsonElement e : d.getAsJsonArray("options")) {
                JsonObject o = e.getAsJsonObject();
                if (norm(ScriptPolicy.str(o, "label")).contains(want) && !ids.contains(o.get("id").getAsInt())) { ids.add(o.get("id").getAsInt()); break; }
            }
        }
        return ids.stream().mapToInt(Integer::intValue).toArray();
    }

    /** Attack with the named creatures (labels "<name> attacks Opponent"). */
    static JsonObject attack(JsonObject d, String... names) {
        String[] l = new String[names.length];
        for (int i = 0; i < names.length; i++) l[i] = names[i] + " attacks";
        return pick(d, idsWith(d, l));
    }

    /** A main-phase "do this once" step: at an empty-stack priority on turn 1 with the option present. */
    static JsonObject once(JsonObject d, boolean[] done, String label) {
        if (!done[0] && is(d, "priority") && turn(d) == 1 && stackEmpty(d) && opt(d, label) >= 0) { done[0] = true; return pick(d, opt(d, label)); }
        return null;
    }

    static boolean hasOpt(JsonObject d, String label) { return opt(d, label) >= 0; }

    static JsonObject amounts(JsonObject d, Object... labelAmount) {
        JsonObject r = new JsonObject();
        r.addProperty("seq", d.get("seq").getAsInt());
        JsonObject a = new JsonObject();
        for (int i = 0; i < labelAmount.length; i += 2) a.addProperty(String.valueOf(opt(d, (String) labelAmount[i])), (Integer) labelAmount[i + 1]);
        r.add("amounts", a);
        return r;
    }

    static int life(JsonObject st, String who) { JsonObject p = player(st, who); return p == null ? Integer.MIN_VALUE : p.get("life").getAsInt(); }
    static int poison(JsonObject st, String who) { JsonObject p = player(st, who); return p == null || !p.has("poison") ? 0 : p.get("poison").getAsInt(); }
    static int handSize(JsonObject st, String who) { return player(st, who).get("handSize").getAsInt(); }
    static int librarySize(JsonObject st, String who) { return player(st, who).get("librarySize").getAsInt(); }

    static List<JsonObject> cards(JsonObject st, String who, String zone, String name) {
        List<JsonObject> out = new ArrayList<>();
        JsonObject p = player(st, who);
        if (p == null || !p.has(zone)) return out;
        for (JsonElement e : p.getAsJsonArray(zone)) {
            String n = ScriptPolicy.str(e.getAsJsonObject(), "name");
            if (name == null || n.equals(name) || n.equals(name + " Token") || n.startsWith(name + " //")) out.add(e.getAsJsonObject());
        }
        return out;
    }

    static int n(JsonObject st, String who, String zone, String name) { return cards(st, who, zone, name).size(); }
    static JsonObject card(JsonObject st, String who, String zone, String name) { List<JsonObject> l = cards(st, who, zone, name); return l.isEmpty() ? null : l.get(0); }
    static int damage(JsonObject c) { return c == null || !c.has("damage") ? 0 : c.get("damage").getAsInt(); }

    /** A counter on a card or player JSON by any of Forge's names ("+1/+1", "P1P1"...); 0 if none. */
    static int counter(JsonObject o, String... keys) {
        if (o == null || !o.has("counters") || !o.get("counters").isJsonObject()) return 0;
        int n = 0;
        for (var e : o.getAsJsonObject("counters").entrySet()) for (String k : keys) if (e.getKey().equalsIgnoreCase(k)) n += e.getValue().getAsInt();
        return n;
    }

    static String names(JsonObject st, String who, String zone) {
        List<String> l = new ArrayList<>();
        for (JsonObject c : cards(st, who, zone, null)) l.add(ScriptPolicy.str(c, "name") + (c.has("counters") ? c.get("counters").toString() : "") + (c.has("damage") ? "{dmg " + c.get("damage") + "}" : ""));
        return l.toString();
    }

    static JsonObject firstAsked(List<JsonObject> asked, String kind) {
        for (JsonObject d : asked) if (kind == null || is(d, kind)) return d;
        return null;
    }

    // ------------------------------------------------------------------ M3 combat keywords

    static void firstStrike() throws Exception {
        Run r = game("qa-rules-firststrike.state",
                d -> is(d, "attack") ? attack(d, "Youthful Knight") : null,
                d -> is(d, "block") ? pick(d, idsWith(d, "Grizzly Bears blocks Youthful Knight")) : null);
        System.out.println("  snap You bf " + names(r.snap, "You", "battlefield") + " Opp gy " + names(r.end, "Opponent", "graveyard"));
        check(n(r.end, "Opponent", "graveyard", "Grizzly Bears") == 1, "the Bears died");
        check(n(r.end, "You", "battlefield", "Youthful Knight") == 1, "the first striker survived");
        check(damage(card(r.snap, "You", "battlefield", "Youthful Knight")) == 0, "the Bears dealt no damage (dead before regular damage)");
    }

    static void doubleStrike() throws Exception {
        Run r = game("qa-rules-doublestrike.state",
                d -> is(d, "attack") ? attack(d, "Fencing Ace", "Boros Swiftblade") : null,
                d -> is(d, "block") ? pick(d, idsWith(d, "Llanowar Elves blocks Boros Swiftblade")) : null);
        System.out.println("  snap You bf " + names(r.snap, "You", "battlefield"));
        check(life(r.end, "Opponent") == 18, "unblocked 1/1 double strike dealt 2: " + life(r.end, "Opponent"));
        check(n(r.end, "Opponent", "graveyard", "Llanowar Elves") == 1, "the Elves died in the first-strike step");
        check(damage(card(r.snap, "You", "battlefield", "Boros Swiftblade")) == 0, "the Swiftblade took no damage");
    }

    static void trample() throws Exception {
        Run r = game("qa-rules-trample.state",
                d -> is(d, "attack") ? attack(d, "Colossal Dreadmaw") : null,
                d -> is(d, "block") ? pick(d, idsWith(d, "Llanowar Elves blocks Colossal Dreadmaw")) : null);
        JsonObject asked = firstAsked(r.youAsked, "assignDamage");
        System.out.println("  assignDamage asked: " + (asked != null));
        check(life(r.end, "Opponent") == 15, "6 trample over a 1/1 chump: 5 to the player (Auto): " + life(r.end, "Opponent"));
        check(n(r.end, "Opponent", "graveyard", "Llanowar Elves") == 1, "the Elves died");
    }

    static void trampleDeathtouch(boolean split) throws Exception {
        int[] asks = { 0 };
        Run r = game("qa-rules-trampledt.state",
                d -> {
                    if (is(d, "attack")) return attack(d, "Colossal Dreadmaw");
                    if (is(d, "assignDamage") && split && asks[0]++ == 0) return amounts(d, "Hill Giant", 1, "Opponent", 5);
                    return null;
                },
                d -> is(d, "block") ? pick(d, idsWith(d, "Hill Giant blocks Colossal Dreadmaw")) : null);
        JsonObject asked = firstAsked(r.youAsked, "assignDamage");
        System.out.println("  assignDamage: " + (asked == null ? "not asked" : labels(asked) + " " + asked.get("lethal") + " " + ScriptPolicy.str(asked, "prompt")) + " kept=" + r.you.kept);
        check(n(r.end, "Opponent", "graveyard", "Hill Giant") == 1, "the Giant died (deathtouch)");
        check(life(r.end, "You") == 26, "lifelink: 6 damage dealt, +6: " + life(r.end, "You"));
        check(life(r.end, "Opponent") == 15, (split ? "1 to the Giant (lethal with deathtouch), 5 trample" : "Auto: 1 lethal with deathtouch, 5 trample") + ": opponent " + life(r.end, "Opponent"));
    }

    static void lifelinkDeathtouch() throws Exception {
        Run r = game("qa-rules-lifelinkdt.state",
                d -> is(d, "attack") ? attack(d, "Vampire Nighthawk") : null,
                d -> is(d, "block") ? pick(d, idsWith(d, "Giant Spider blocks Vampire Nighthawk")) : null);
        check(n(r.end, "Opponent", "graveyard", "Giant Spider") == 1, "2 deathtouch damage killed the 2/4 Spider");
        check(life(r.end, "You") == 22 && life(r.end, "Opponent") == 20, "lifelink +2 from damage to a creature: " + life(r.end, "You"));
        check(damage(card(r.snap, "You", "battlefield", "Vampire Nighthawk")) == 2, "the Nighthawk survived with 2 damage: " + names(r.snap, "You", "battlefield"));
    }

    static void menace() throws Exception {
        int[] asks = { 0 };
        List<String> prompts = new ArrayList<>();
        Run r = game("qa-rules-menace.state",
                d -> is(d, "attack") ? attack(d, "Boggart Brute") : null,
                d -> {
                    if (!is(d, "block")) return null;
                    prompts.add(ScriptPolicy.str(d, "prompt"));
                    if (asks[0]++ == 0) return pick(d, idsWith(d, "Grizzly Bears blocks Boggart Brute"));
                    return pick(d, idsWith(d, "Grizzly Bears blocks Boggart Brute", "Runeclaw Bear blocks Boggart Brute"));
                });
        System.out.println("  block prompts: " + prompts);
        check(asks[0] >= 2 && prompts.get(1).contains("invalid"), "a single blocker was refused (menace)");
        check(n(r.end, "You", "graveyard", "Boggart Brute") == 1, "two blockers killed the Brute");
        check(n(r.end, "Opponent", "graveyard", "Grizzly Bears") + n(r.end, "Opponent", "graveyard", "Runeclaw Bear") == 1, "3 damage: one 2/2 died: " + names(r.end, "Opponent", "graveyard"));
        check(life(r.end, "Opponent") == 20, "no damage to the player");
    }

    static void flying() throws Exception {
        List<String> blockLabels = new ArrayList<>();
        Run r = game("qa-rules-flying.state",
                d -> is(d, "attack") ? attack(d, "Serra Angel") : null,
                d -> {
                    if (!is(d, "block")) return null;
                    blockLabels.addAll(labels(d));
                    return pick(d, idsWith(d, "Giant Spider blocks Serra Angel"));
                });
        System.out.println("  block options: " + blockLabels + " snap " + names(r.snap, "You", "battlefield"));
        check(blockLabels.stream().anyMatch(l -> l.contains("Giant Spider blocks Serra Angel")), "reach can block a flyer");
        check(blockLabels.stream().noneMatch(l -> l.contains("Grizzly Bears blocks")), "a ground creature can't block a flyer");
        JsonObject angel = card(r.snap, "You", "battlefield", "Serra Angel");
        check(angel != null && !angel.get("tapped").getAsBoolean(), "vigilance: the Angel did not tap to attack");
        check(damage(angel) == 2, "the Angel took 2 from the Spider: " + damage(angel));
        check(n(r.end, "Opponent", "graveyard", "Giant Spider") == 1, "4 damage killed the 2/4 Spider");
    }

    static void indestructible() throws Exception {
        Run r = game("qa-rules-indestructible.state",
                d -> is(d, "attack") ? attack(d, "Hill Giant") : null,
                d -> is(d, "block") ? pick(d, idsWith(d, "Darksteel Myr blocks Hill Giant")) : null);
        System.out.println("  snap Opp bf " + names(r.snap, "Opponent", "battlefield"));
        check(damage(card(r.snap, "Opponent", "battlefield", "Darksteel Myr")) == 3, "the Myr has 3 damage marked and is still there");
        check(n(r.end, "Opponent", "battlefield", "Darksteel Myr") == 1, "indestructible: not destroyed by lethal damage");
    }

    static void protection() throws Exception {
        boolean[] shock = { false };
        List<String> targets = new ArrayList<>();
        Run r = game("qa-rules-protection.state",
                d -> {
                    JsonObject a = once(d, shock, "Cast Shock");
                    if (a != null) return a;
                    if (is(d, "target") && sourceName(d).contains("Shock")) { targets.addAll(labels(d)); return pick(d, opt(d, "Opponent")); }
                    if (is(d, "attack")) return attack(d, "Hill Giant");
                    return null;
                },
                d -> is(d, "block") ? pick(d, idsWith(d, "Paladin en-Vec blocks Hill Giant")) : null);
        System.out.println("  Shock targets: " + targets + " snap: You " + names(r.snap, "You", "battlefield") + " Opp " + names(r.snap, "Opponent", "battlefield"));
        check(!targets.isEmpty() && targets.stream().noneMatch(l -> l.contains("Paladin")), "protection from red: Shock can't target the Paladin");
        check(life(r.end, "Opponent") == 18, "Shock hit the Opponent: " + life(r.end, "Opponent"));
        JsonObject paladin = card(r.snap, "Opponent", "battlefield", "Paladin en-Vec");
        check(paladin != null && damage(paladin) == 0, "the red Giant's damage to the Paladin was prevented");
        check(damage(card(r.snap, "You", "battlefield", "Hill Giant")) == 2, "the Paladin's first-strike damage hit the Giant");
    }

    static void trampleProtection() throws Exception {
        int[] asks = { 0 };
        List<String> asked = new ArrayList<>();
        Run r = game("qa-rules-trampleprot.state",
                d -> {
                    if (is(d, "attack")) return attack(d, "Charging Monstrosaur");
                    if (is(d, "assignDamage")) {
                        asked.add(labels(d) + " " + ScriptPolicy.str(d, "prompt"));
                        if (asks[0]++ == 0) return amounts(d, "Paladin en-Vec", 0, "Opponent", 5);   // illegal: lethal ignores protection
                    }
                    return null;
                },
                d -> is(d, "block") ? pick(d, idsWith(d, "Paladin en-Vec blocks Charging Monstrosaur")) : null);
        System.out.println("  assignDamage asks: " + asked + " errors: " + r.you.kept);
        check(asks[0] >= 2 && r.you.told("lethal"), "0 to the protected blocker was refused: lethal damage must be assigned first (CR 702.19c)");
        check(life(r.end, "Opponent") == 17, "2 to the Paladin (prevented), 3 tramples over: " + life(r.end, "Opponent"));
        check(n(r.end, "Opponent", "battlefield", "Paladin en-Vec") == 1, "the Paladin survived");
    }

    static void hexproof() throws Exception {
        boolean[] shock = { false };
        List<String> targets = new ArrayList<>();
        Run r = game("qa-rules-hexproof.state",
                d -> {
                    JsonObject a = once(d, shock, "Cast Shock");
                    if (a != null) return a;
                    if (is(d, "target") && sourceName(d).contains("Shock")) { targets.addAll(labels(d)); return pick(d, opt(d, "Grizzly Bears")); }
                    return null;
                }, null);
        System.out.println("  Shock targets: " + targets);
        check(targets.stream().anyMatch(l -> l.contains("Grizzly Bears")), "the Bears can be targeted");
        check(targets.stream().noneMatch(l -> l.contains("Gladecover Scout")), "hexproof: the Scout can't be targeted by an opponent");
        check(n(r.end, "Opponent", "graveyard", "Grizzly Bears") == 1, "the Bears died");
    }

    static void wardUnpaid() throws Exception {
        boolean[] shock = { false };
        Run r = game("qa-rules-wardunpaid.state",
                d -> {
                    JsonObject a = once(d, shock, "Cast Shock");
                    if (a != null) return a;
                    if (is(d, "target") && sourceName(d).contains("Shock")) return pick(d, opt(d, "Cackling Prowler"));
                    return null;
                }, null);
        List<String> asked = new ArrayList<>();
        for (JsonObject d : r.youAsked) asked.add(ScriptPolicy.str(d, "kind") + ":" + sourceName(d) + ":" + labels(d));
        System.out.println("  You were asked: " + asked + " Opp bf " + names(r.end, "Opponent", "battlefield"));
        check(n(r.end, "You", "graveyard", "Shock") == 1, "Shock went to the graveyard");
        JsonObject prowler = card(r.snap, "Opponent", "battlefield", "Cackling Prowler");
        check(prowler != null && damage(prowler) == 0, "ward countered the Shock (the tax {2} could not be paid): " + names(r.snap, "Opponent", "battlefield"));
    }

    static void wardPaid() throws Exception {
        boolean[] bolt = { false };
        Run r = game("qa-rules-wardpaid.state",
                d -> {
                    JsonObject a = once(d, bolt, "Cast Lightning Bolt");
                    if (a != null) return a;
                    if (is(d, "target") && sourceName(d).contains("Lightning Bolt")) return pick(d, opt(d, "Cackling Prowler"));
                    if (is(d, "confirm") && hasOpt(d, "Yes")) return pick(d, opt(d, "Yes"));
                    return null;
                }, null);
        List<String> asked = new ArrayList<>();
        for (JsonObject d : r.youAsked) asked.add(ScriptPolicy.str(d, "kind") + ":" + sourceName(d) + ":" + labels(d) + ":" + ScriptPolicy.str(d, "prompt"));
        System.out.println("  You were asked: " + asked);
        check(n(r.end, "Opponent", "graveyard", "Cackling Prowler") == 1, "the ward tax was paid and the Bolt killed the Prowler: " + names(r.end, "Opponent", "battlefield"));
    }

    // ------------------------------------------------------------------ M4 damage replacement and prevention

    static void pariah() throws Exception {
        Run r = game("qa-rules-pariah.state", null,
                d -> is(d, "attack") ? attack(d, "Grizzly Bears", "Hill Giant") : null);
        System.out.println("  snap You bf " + names(r.snap, "You", "battlefield"));
        check(life(r.end, "You") == 20, "all damage to you went to the enchanted creature: life " + life(r.end, "You"));
        check(damage(card(r.snap, "You", "battlefield", "Darksteel Myr")) == 5, "the Myr took the 5 damage: " + names(r.snap, "You", "battlefield"));
    }

    static void fog(String file, String attacker) throws Exception {
        boolean[] cast = { false }, attacked = { false };
        Run r = game(file,
                d -> {
                    if (!cast[0] && is(d, "priority") && turn(d) == 1 && phase(d).startsWith("COMBAT_DECLARE") && hasOpt(d, "Cast Fog")) { cast[0] = true; return pick(d, opt(d, "Cast Fog")); }
                    return null;
                },
                d -> {
                    if (!is(d, "attack")) return null;
                    attacked[0] = opt(d, attacker + " attacks") >= 0;
                    return attack(d, attacker);
                });
        check(attacked[0], attacker + " attacked");
        check(cast[0], "Fog was cast during combat");
        check(life(r.end, "You") == 20, "Fog prevented the combat damage: " + life(r.end, "You"));
        check(life(r.end, "Opponent") == 20, "no lifelink gain from prevented damage: " + life(r.end, "Opponent"));
    }

    /** Cast a burn spell at the Opponent; their life afterwards. */
    static Run burnRun(String file, String spell) throws Exception {
        boolean[] cast = { false };
        return game(file,
                d -> {
                    JsonObject a = once(d, cast, "Cast " + spell);
                    if (a != null) return a;
                    if (is(d, "target") && sourceName(d).contains(spell)) return pick(d, opt(d, "Opponent"));
                    return null;
                }, null);
    }

    static void burn(String file, String spell, int expected) throws Exception {
        Run r = burnRun(file, spell);
        check(life(r.end, "Opponent") == expected, spell + ": Opponent at " + expected + ": " + life(r.end, "Opponent"));
    }

    static void torbran(String first, int expected) throws Exception {
        boolean[] cast = { false };
        List<String> youQ = new ArrayList<>(), oppQ = new ArrayList<>();
        Function<JsonObject, JsonObject> order = d -> {
            if (!is(d, "priority") && hasOpt(d, "Furnace") && hasOpt(d, "Torbran")) {
                return d.has("ordered") ? BoardsQaTests.orderFirst(d, first) : pick(d, opt(d, first));
            }
            return null;
        };
        Run r = game("qa-rules-torbran.state",
                d -> {
                    JsonObject a = once(d, cast, "Cast Shock");
                    if (a != null) return a;
                    if (is(d, "target") && sourceName(d).contains("Shock")) return pick(d, opt(d, "Opponent"));
                    JsonObject o = order.apply(d);
                    if (o != null) youQ.add(ScriptPolicy.str(d, "prompt") + " " + labels(d));
                    return o;
                },
                d -> {
                    JsonObject o = order.apply(d);
                    if (o != null) oppQ.add(ScriptPolicy.str(d, "prompt") + " " + labels(d));
                    return o;
                });
        System.out.println("  order asked to You: " + youQ + " / to the Opponent: " + oppQ);
        check(!youQ.isEmpty() || !oppQ.isEmpty(), "somebody was asked to order the two replacement effects");
        check(life(r.end, "Opponent") == expected, first + " first: Opponent at " + expected + ": " + life(r.end, "Opponent"));
        check(!oppQ.isEmpty(), "the affected player (the Opponent) chose the order (CR 616.1)");
    }

    // ------------------------------------------------------------------ M5 counters, alternate wins and losses

    static void poison10() throws Exception {
        Run r = game("qa-rules-poison10.state", d -> is(d, "attack") ? attack(d, "Plague Stinger") : null, null);
        JsonObject opp = player(r.end, "Opponent");
        System.out.println("  Opponent: " + opp.get("lostBecause") + " poison " + opp.get("poison"));
        check("You".equals(ScriptPolicy.str(r.result, "winner")), "10 poison counters: You win: " + r.result.get("winner"));
        check(ScriptPolicy.str(opp, "lostBecause").toLowerCase().contains("poison"), "lost because of poison: " + opp.get("lostBecause"));
        check(life(r.end, "Opponent") == 20, "infect: no life lost");
    }

    static void infectPlayer() throws Exception {
        Run r = game("qa-rules-infectplayer.state", d -> is(d, "attack") ? attack(d, "Plague Stinger") : null, null);
        check(poison(r.end, "Opponent") == 1 && life(r.end, "Opponent") == 20, "infect to a player: 1 poison, no life loss: " + poison(r.end, "Opponent") + "/" + life(r.end, "Opponent"));
    }

    static void infectCreature() throws Exception {
        Run r = game("qa-rules-infectcreature.state",
                d -> is(d, "attack") ? attack(d, "Blight Mamba") : null,
                d -> is(d, "block") ? pick(d, idsWith(d, "Grizzly Bears blocks Blight Mamba")) : null);
        JsonObject bears = card(r.end, "Opponent", "battlefield", "Grizzly Bears");
        System.out.println("  Opp bf " + names(r.end, "Opponent", "battlefield") + " snap " + names(r.snap, "Opponent", "battlefield"));
        check(bears != null && counter(bears, "-1/-1", "M1M1") == 1, "infect to a creature: one -1/-1 counter");
        check(bears != null && bears.get("toughness").getAsInt() == 1 && damage(card(r.snap, "Opponent", "battlefield", "Grizzly Bears")) == 0, "a 1/1 now, no damage marked");
        check(poison(r.end, "Opponent") == 0 && life(r.end, "Opponent") == 20, "the player got nothing");
    }

    static void toxic() throws Exception {
        Run r = game("qa-rules-toxic.state", d -> is(d, "attack") ? attack(d, "Pestilent Syphoner") : null, null);
        check(life(r.end, "Opponent") == 19 && poison(r.end, "Opponent") == 1, "toxic 1: 1 damage and 1 poison: " + life(r.end, "Opponent") + "/" + poison(r.end, "Opponent"));
    }

    static void proliferate() throws Exception {
        boolean[] cast = { false };
        List<String> asked = new ArrayList<>();
        Run r = game("qa-rules-proliferate.state",
                d -> {
                    JsonObject a = once(d, cast, "Cast Steady Progress");
                    if (a != null) return a;
                    if (!is(d, "priority") && !is(d, "payMana") && hasOpt(d, "Runeclaw Bear")) {
                        asked.add(ScriptPolicy.str(d, "kind") + " " + labels(d) + " min=" + d.get("min") + " max=" + d.get("max"));
                        return pick(d, idsWith(d, "Grizzly Bears", "Opponent"));
                    }
                    return null;
                }, null);
        System.out.println("  proliferate question: " + asked + " You bf " + names(r.end, "You", "battlefield") + " Opp bf " + names(r.end, "Opponent", "battlefield"));
        check(!asked.isEmpty(), "proliferate asked which permanents / players to choose");
        check(counter(card(r.end, "You", "battlefield", "Grizzly Bears"), "+1/+1", "P1P1") == 2, "your Bears: 2 +1/+1 counters");
        check(poison(r.end, "Opponent") == 2, "the Opponent: 2 poison: " + poison(r.end, "Opponent"));
        check(counter(card(r.end, "Opponent", "battlefield", "Runeclaw Bear"), "+1/+1", "P1P1") == 1, "the unchosen Runeclaw Bear kept 1 counter");
        check(handSize(r.end, "You") == 2, "and drew a card (hand 2 on turn 3, after the draw step): " + handSize(r.end, "You"));
    }

    static void countersCancel() throws Exception {
        Run r = game("qa-rules-cancel.state", null, null);
        JsonObject bears = card(r.end, "You", "battlefield", "Grizzly Bears");
        System.out.println("  bears: " + bears.get("counters") + " " + bears.get("power") + "/" + bears.get("toughness"));
        check(counter(bears, "+1/+1", "P1P1") == 1 && counter(bears, "-1/-1", "M1M1") == 0, "+1/+1 and -1/-1 counters annihilate: one +1/+1 left");
        check(bears.get("power").getAsInt() == 3, "a 3/3");
    }

    static void experience() throws Exception {
        boolean[] cast = { false };
        Run r = game("qa-rules-experience.state",
                d -> {
                    JsonObject a = once(d, cast, "Cast Llanowar Elves");
                    if (a != null) return a;
                    if (is(d, "target") && sourceName(d).contains("Ezuri") && hasOpt(d, "Llanowar Elves")) return pick(d, opt(d, "Llanowar Elves"));
                    return null;
                }, null);
        JsonObject me = player(r.end, "You");
        System.out.println("  player counters " + me.get("counters") + " bf " + names(r.end, "You", "battlefield"));
        check(counter(me, "EXP", "EXPERIENCE") == 1, "one experience counter: " + me.get("counters"));
        check(counter(card(r.end, "You", "battlefield", "Llanowar Elves"), "+1/+1", "P1P1") == 1, "Ezuri's combat trigger: 1 +1/+1 counter on the Elves");
    }

    static void energy() throws Exception {
        boolean[] cast = { false };
        Run r = game("qa-rules-energy.state", d -> once(d, cast, "Cast Servant of the Conduit"), null);
        JsonObject me = player(r.end, "You");
        check(counter(me, "ENRGY", "ENERGY") == 2, "two energy counters: " + me.get("counters"));
    }

    static void altWin(String file, String spell, String winner) throws Exception {
        boolean[] cast = { false };
        Run r = game(file, d -> once(d, cast, "Cast " + spell), null);
        JsonObject loser = player(r.end, winner.equals("You") ? "Opponent" : "You");
        System.out.println("  loser: " + loser.get("lostBecause") + " stoppedBy=" + r.result.get("stoppedBy"));
        check(cast[0], spell + " was cast");
        check(winner.equals(ScriptPolicy.str(r.result, "winner")), winner + " won: " + r.result.get("winner"));
        check(r.end.has("turn") && r.end.get("turn").getAsInt() == 1, "at once, on turn 1: turn " + r.end.get("turn"));
    }

    // ------------------------------------------------------------------ M6 zones and triggers

    static void dies() throws Exception {
        boolean[] cast = { false };
        Run r = game("qa-rules-dies.state",
                d -> {
                    JsonObject a = once(d, cast, "Cast Shock");
                    if (a != null) return a;
                    if (is(d, "target") && sourceName(d).contains("Shock")) return pick(d, opt(d, "Doomed Traveler"));
                    return null;
                }, null);
        check(n(r.end, "You", "graveyard", "Doomed Traveler") == 1, "Doomed Traveler died");
        check(n(r.end, "You", "battlefield", "Spirit") == 1, "its dies trigger made exactly one Spirit: " + names(r.end, "You", "battlefield"));
    }

    static void etb() throws Exception {
        boolean[] cast = { false };
        Run r = game("qa-rules-etb.state", d -> once(d, cast, "Cast Elvish Visionary"), null);
        check(n(r.end, "You", "battlefield", "Elvish Visionary") == 1, "Visionary on the battlefield");
        check(handSize(r.end, "You") == 2 && librarySize(r.end, "You") == 8, "its enters trigger drew exactly one card (+1 draw step on turn 3): hand " + handSize(r.end, "You") + " library " + librarySize(r.end, "You"));
    }

    static void exileUntil() throws Exception {
        boolean[] hunter = { false }, bolt = { false };
        JsonObject[] mid = { null };
        Run r = game("qa-rules-exileuntil.state",
                d -> {
                    JsonObject a = once(d, hunter, "Cast Fiend Hunter");
                    if (a != null) return a;
                    if (is(d, "target") && sourceName(d).contains("Fiend Hunter") && hasOpt(d, "Hill Giant")) return pick(d, opt(d, "Hill Giant"));
                    if (is(d, "confirm") && sourceName(d).contains("Fiend Hunter") && hasOpt(d, "Yes")) return pick(d, opt(d, "Yes"));
                    if (hunter[0] && !bolt[0] && is(d, "priority") && stackEmpty(d) && n(d.getAsJsonObject("state"), "Opponent", "exile", "Hill Giant") == 1) {
                        mid[0] = d.getAsJsonObject("state");
                        bolt[0] = true;
                        return pick(d, opt(d, "Cast Lightning Bolt"));
                    }
                    if (is(d, "target") && sourceName(d).contains("Lightning Bolt")) return pick(d, opt(d, "Fiend Hunter"));
                    return null;
                }, null);
        check(mid[0] != null, "Fiend Hunter exiled the Giant");
        check(n(r.end, "You", "graveyard", "Fiend Hunter") == 1, "Fiend Hunter died");
        check(n(r.end, "Opponent", "battlefield", "Hill Giant") == 1 && n(r.end, "Opponent", "exile", "Hill Giant") == 0, "the Giant came back when Fiend Hunter left: " + names(r.end, "Opponent", "battlefield"));
    }

    static void blink() throws Exception {
        boolean[] cast = { false };
        Run r = game("qa-rules-blink.state",
                d -> {
                    JsonObject a = once(d, cast, "Cast Cloudshift");
                    if (a != null) return a;
                    if (is(d, "target") && sourceName(d).contains("Cloudshift")) return pick(d, opt(d, "Elvish Visionary"));
                    return null;
                }, null);
        JsonObject v = card(r.end, "You", "battlefield", "Elvish Visionary");
        System.out.println("  visionary " + v);
        check(v != null && v.get("id").getAsInt() != 601, "returned as a new object (new id)");
        check(counter(v, "+1/+1", "P1P1") == 0, "without its counters");
        check(handSize(r.end, "You") == 2, "its enters trigger drew a card (+1 draw step on turn 3): hand " + handSize(r.end, "You"));
    }

    static void tokenLeaves() throws Exception {
        boolean[] alarm = { false }, unsummon = { false };
        Run r = game("qa-rules-token.state",
                d -> {
                    JsonObject a = once(d, alarm, "Cast Raise the Alarm");
                    if (a != null) return a;
                    if (alarm[0] && !unsummon[0] && is(d, "priority") && stackEmpty(d) && n(d.getAsJsonObject("state"), "You", "battlefield", "Soldier") == 2) {
                        unsummon[0] = true;
                        return pick(d, opt(d, "Cast Unsummon"));
                    }
                    if (is(d, "target") && sourceName(d).contains("Unsummon")) return pick(d, opt(d, "Soldier"));
                    return null;
                }, null);
        check(unsummon[0], "Unsummon cast at a Soldier token");
        check(n(r.end, "You", "battlefield", "Soldier") == 1, "one Soldier left");
        check(handSize(r.end, "You") == 1 && n(r.end, "You", "hand", "Soldier") == 0, "the bounced token is not in the hand (only turn 3's draw is): hand " + names(r.end, "You", "hand"));
        check(n(r.end, "You", "graveyard", "Soldier") == 0 && n(r.end, "You", "exile", "Soldier") == 0, "and nowhere else");
    }

    static void cloneGiant() throws Exception {
        boolean[] cast = { false };
        List<String> asked = new ArrayList<>();
        Run r = game("qa-rules-clone.state",
                d -> {
                    JsonObject a = once(d, cast, "Cast Clone");
                    if (a != null) return a;
                    if (!is(d, "priority") && !is(d, "payMana") && sourceName(d).contains("Clone")) {
                        asked.add(ScriptPolicy.str(d, "kind") + " " + labels(d));
                        if (hasOpt(d, "Hill Giant")) return pick(d, opt(d, "Hill Giant"));
                        if (hasOpt(d, "Yes")) return pick(d, opt(d, "Yes"));
                    }
                    return null;
                }, null);
        JsonObject g = card(r.end, "You", "battlefield", "Hill Giant");
        System.out.println("  Clone asked: " + asked + " You bf " + names(r.end, "You", "battlefield"));
        check(g != null && g.get("power").getAsInt() == 3 && g.get("toughness").getAsInt() == 3, "Clone entered as a 3/3 Hill Giant");
    }

    static void legendRule() throws Exception {
        boolean[] cast = { false };
        boolean[] asked = { false };
        Run r = game("qa-rules-legend.state", d -> {
            JsonObject a = once(d, cast, "Cast Isamaru");
            if (a != null) return a;
            if (is(d, "select") && ScriptPolicy.str(d, "prompt").contains("legendary")) {   // keep the NEW one (not #501)
                asked[0] = true;
                for (JsonElement e : d.getAsJsonArray("options")) {
                    JsonObject o = e.getAsJsonObject();
                    if (o.has("card") && o.getAsJsonObject("card").get("id").getAsInt() != 501) return pick(d, o.get("id").getAsInt());
                }
            }
            return null;
        }, null);
        check(asked[0], "you were asked which legend to keep (CR 704.5j: the controller chooses)");
        JsonObject kept = card(r.end, "You", "battlefield", "Isamaru, Hound of Konda");
        check(n(r.end, "You", "battlefield", "Isamaru, Hound of Konda") == 1 && kept.get("id").getAsInt() != 501, "one Isamaru stays: the one you chose (the new one)");
        check(n(r.end, "You", "graveyard", "Isamaru, Hound of Konda") == 1, "the other went to the graveyard (legend rule)");
    }

    static void saga() throws Exception {
        boolean[] cast = { false };
        Run r = game("qa-rules-saga.state", d -> once(d, cast, "Cast History of Benalia"), null);
        JsonObject h = card(r.end, "You", "battlefield", "History of Benalia");
        System.out.println("  You bf " + names(r.end, "You", "battlefield"));
        check(n(r.snap, "You", "battlefield", "Knight") == 1 || r.snap == r.end, "chapter I on turn 1: one Knight token");
        // the end state is turn 3's first main phase: the lore counter added there triggered chapter II (CR 714.3b)
        check(h != null && counter(h, "LORE") == 2, "two lore counters on turn 3: " + (h == null ? null : h.get("counters")));
        check(n(r.end, "You", "battlefield", "Knight") == 2, "chapters I and II: two Knight tokens, each chapter once");
    }

    static void planeswalker() throws Exception {
        boolean[] used = { false };
        List<String> first = new ArrayList<>(), after = new ArrayList<>();
        Run r = game("qa-rules-planeswalker.state",
                d -> {
                    if (is(d, "priority") && turn(d) == 1 && stackEmpty(d) && phase(d).equals("MAIN1")) {
                        List<String> g = labels(d).stream().filter(l -> l.contains("Garruk")).toList();
                        if (!used[0]) {
                            first.addAll(g);
                            for (String l : g) if (l.contains("-1") || l.contains("Beast")) { used[0] = true; return pick(d, opt(d, l)); }
                        } else if (after.isEmpty()) after.add(g.toString());
                    }
                    return null;
                }, null);
        JsonObject garruk = card(r.end, "You", "battlefield", "Garruk Wildspeaker");
        System.out.println("  Garruk options: " + first + " after: " + after + " You bf " + names(r.end, "You", "battlefield"));
        check(used[0], "the -1 ability was offered");
        check(garruk != null && garruk.get("loyalty").getAsInt() == 2, "loyalty 3 - 1 = 2: " + (garruk == null ? null : garruk.get("loyalty")));
        check(n(r.end, "You", "battlefield", "Beast") == 1, "a 3/3 Beast");
        check(!after.isEmpty() && after.get(0).equals("[]"), "no second loyalty ability that turn: " + after);
    }

    static void mdfcLand() throws Exception {
        boolean[] played = { false };
        List<String> opts = new ArrayList<>();
        Run r = game("qa-rules-mdfc.state",
                d -> {
                    if (is(d, "priority") && opts.isEmpty()) opts.addAll(labels(d));
                    return once(d, played, "Kazandu Valley");
                }, null);
        System.out.println("  options: " + opts + " You bf " + names(r.end, "You", "battlefield"));
        check(played[0], "the land face was offered");
        check(n(r.end, "You", "battlefield", "Kazandu Valley") == 1, "Kazandu Valley is on the battlefield");
    }

    static void adventure() throws Exception {
        boolean[] stomp = { false }, giant = { false };
        List<String> opts = new ArrayList<>();
        Run r = game("qa-rules-adventure.state",
                d -> {
                    if (is(d, "priority") && opts.isEmpty()) opts.addAll(labels(d));
                    JsonObject a = once(d, stomp, "Stomp");
                    if (a != null) return a;
                    if (is(d, "target") && sourceName(d).contains("Stomp") || is(d, "target") && sourceName(d).contains("Bonecrusher")) { if (hasOpt(d, "Opponent")) return pick(d, opt(d, "Opponent")); }
                    if (stomp[0] && !giant[0] && is(d, "priority") && stackEmpty(d) && turn(d) == 1 && hasOpt(d, "Cast Bonecrusher Giant")) { giant[0] = true; return pick(d, opt(d, "Cast Bonecrusher Giant")); }
                    return null;
                }, null);
        System.out.println("  options: " + opts + " You bf " + names(r.end, "You", "battlefield") + " exile " + names(r.end, "You", "exile"));
        check(life(r.end, "Opponent") == 18, "Stomp dealt 2: " + life(r.end, "Opponent"));
        check(giant[0], "Bonecrusher Giant could be cast from exile after the adventure");
        check(n(r.end, "You", "battlefield", "Bonecrusher Giant") == 1, "the Giant is on the battlefield");
    }

    static void flashback() throws Exception {
        boolean[] cast = { false };
        List<String> opts = new ArrayList<>();
        Run r = game("qa-rules-flashback.state",
                d -> {
                    if (is(d, "priority") && opts.isEmpty()) opts.addAll(labels(d));
                    return once(d, cast, "Think Twice");
                }, null);
        System.out.println("  options: " + opts);
        check(cast[0], "flashback offered");
        check(handSize(r.end, "You") == 2, "drew a card (+1 draw step on turn 3): " + handSize(r.end, "You"));
        check(n(r.end, "You", "exile", "Think Twice") == 1 && n(r.end, "You", "graveyard", "Think Twice") == 0, "a flashback spell is exiled after resolving");
    }

    static void cascade() throws Exception {
        boolean[] cast = { false };
        List<String> asked = new ArrayList<>();
        Run r = game("qa-rules-cascade.state",
                d -> {
                    JsonObject a = once(d, cast, "Cast Bloodbraid Elf");
                    if (a != null) return a;
                    if (!is(d, "priority") && !is(d, "payMana")) asked.add(ScriptPolicy.str(d, "kind") + ":" + sourceName(d) + ":" + labels(d));
                    if (is(d, "target") && sourceName(d).contains("Lightning Bolt")) return pick(d, opt(d, "Opponent"));
                    if (is(d, "confirm") && hasOpt(d, "Yes")) return pick(d, opt(d, "Yes"));
                    if (!is(d, "priority") && hasOpt(d, "Lightning Bolt") && !hasOpt(d, "Opponent")) return pick(d, opt(d, "Lightning Bolt"));
                    return null;
                }, null);
        System.out.println("  asked: " + asked);
        check(life(r.end, "Opponent") == 17, "cascade cast Lightning Bolt for free: " + life(r.end, "Opponent"));
        check(n(r.end, "You", "battlefield", "Bloodbraid Elf") == 1, "Bloodbraid Elf resolved");
        check(librarySize(r.end, "You") == 6 && n(r.end, "You", "exile", null) == 0, "the exiled Forest went to the bottom (8 - Forest - Bolt + Forest - turn 3 draw = 6): library " + librarySize(r.end, "You") + " exile " + names(r.end, "You", "exile"));
    }

    static void storm() throws Exception {
        int[] opts = { 0 };
        boolean[] shot = { false };
        Run r = game("qa-rules-storm.state",
                d -> {
                    if (is(d, "priority") && turn(d) == 1 && stackEmpty(d) && opts[0] < 2 && hasOpt(d, "Cast Opt")) { opts[0]++; return pick(d, opt(d, "Cast Opt")); }
                    if (opts[0] == 2) { JsonObject a = once(d, shot, "Cast Grapeshot"); if (a != null) return a; }
                    if ((is(d, "target") || is(d, "choose")) && sourceName(d).contains("Grapeshot") && hasOpt(d, "Opponent")) return pick(d, opt(d, "Opponent"));
                    if (is(d, "confirm") && sourceName(d).contains("Grapeshot")) return pick(d, opt(d, "No") >= 0 ? opt(d, "No") : 1);
                    return null;
                }, null);
        check(opts[0] == 2 && shot[0], "Opt, Opt, Grapeshot cast");
        check(life(r.end, "Opponent") == 17, "storm 2: three Grapeshots, 3 damage: " + life(r.end, "Opponent"));
    }

    static void triggerOrder() throws Exception {
        boolean[] cast = { false };
        List<String> orders = new ArrayList<>();
        Run r = game("qa-rules-triggerorder.state",
                d -> {
                    JsonObject a = once(d, cast, "Cast Wrath of God");
                    if (a != null) return a;
                    if (d.has("ordered")) {
                        orders.add(labels(d).toString());
                        return BoardsQaTests.orderFirst(d, "Doomed Traveler");
                    }
                    return null;
                }, null);
        System.out.println("  ordering questions: " + orders + " You bf " + names(r.end, "You", "battlefield"));
        check(orders.size() == 1, "one ordering question for the three simultaneous triggers: " + orders.size());
        check(life(r.end, "Opponent") == 18 && life(r.end, "You") == 22, "Zulaport triggered twice: Opponent 18, You 22: " + life(r.end, "Opponent") + "/" + life(r.end, "You"));
        check(n(r.end, "You", "battlefield", "Spirit") == 1, "Doomed Traveler's trigger once: one Spirit");
    }

    static void sacrificeRecursion() throws Exception {
        boolean[] sac = { false }, raise = { false };
        Run r = game("qa-rules-sacrecursion.state",
                d -> {
                    JsonObject a = once(d, sac, "Viscera Seer");
                    if (a != null) return a;
                    if (sourceName(d).contains("Viscera Seer") && !is(d, "priority") && hasOpt(d, "Doomed Traveler")) return pick(d, opt(d, "Doomed Traveler"));
                    if (sac[0] && !raise[0] && is(d, "priority") && stackEmpty(d) && turn(d) == 1 && n(d.getAsJsonObject("state"), "You", "graveyard", "Doomed Traveler") == 1 && hasOpt(d, "Cast Raise Dead")) {
                        raise[0] = true;
                        return pick(d, opt(d, "Cast Raise Dead"));
                    }
                    if (sourceName(d).contains("Raise Dead") && !is(d, "priority") && hasOpt(d, "Doomed Traveler")) return pick(d, opt(d, "Doomed Traveler"));
                    return null;
                }, null);
        System.out.println("  You bf " + names(r.end, "You", "battlefield") + " hand " + names(r.end, "You", "hand"));
        check(sac[0] && raise[0], "sacrificed with Viscera Seer, then Raise Dead cast");
        check(n(r.end, "You", "battlefield", "Spirit") == 1, "the sacrificed Traveler's dies trigger made a Spirit");
        check(n(r.end, "You", "hand", "Doomed Traveler") == 1 && n(r.end, "You", "graveyard", "Doomed Traveler") == 0, "Raise Dead returned it to the hand");
    }

    static void splitCard() throws Exception {
        boolean[] cast = { false };
        List<String> opts = new ArrayList<>();
        int[] t = { 0 };
        Run r = game("qa-rules-split.state",
                d -> {
                    if (is(d, "priority") && opts.isEmpty()) opts.addAll(labels(d));
                    JsonObject a = once(d, cast, "Fire");
                    if (a != null) return a;
                    if (is(d, "target") && sourceName(d).contains("Fire")) {
                        t[0]++;
                        if (t[0] == 1 && hasOpt(d, "Opponent")) return pick(d, opt(d, "Opponent"));
                        if (t[0] == 2 && hasOpt(d, "Llanowar Elves")) return pick(d, opt(d, "Llanowar Elves"));
                    }
                    return null;
                }, null);
        System.out.println("  options: " + opts + " targets asked " + t[0]);
        check(cast[0], "Fire (the left half) could be cast");
        check(life(r.end, "Opponent") == 19 && n(r.end, "Opponent", "graveyard", "Llanowar Elves") == 1, "1 to the Opponent, 1 to the Elves: " + life(r.end, "Opponent"));
        check(n(r.end, "You", "graveyard", "Fire // Ice") == 1 || n(r.end, "You", "graveyard", "Fire") == 1, "the split card went to the graveyard: " + names(r.end, "You", "graveyard"));
    }

    static void trampleDeathtouchTwo() throws Exception {
        List<String> asked = new ArrayList<>();
        Run r = game("qa-rules-trampledt2.state",
                d -> {
                    if (is(d, "attack")) return attack(d, "Colossal Dreadmaw");
                    if (is(d, "assignDamage")) asked.add(labels(d).toString());
                    return null;
                },
                d -> is(d, "block") ? pick(d, idsWith(d, "Hill Giant blocks Colossal Dreadmaw", "Grizzly Bears blocks Colossal Dreadmaw")) : null);
        System.out.println("  assignDamage: " + asked + " Opp gy " + names(r.end, "Opponent", "graveyard"));
        check(n(r.end, "Opponent", "graveyard", "Hill Giant") == 1 && n(r.end, "Opponent", "graveyard", "Grizzly Bears") == 1, "both blockers died (1 deathtouch damage each)");
        check(life(r.end, "Opponent") == 16, "Auto: 1 + 1 to the blockers, 4 trample over: " + life(r.end, "Opponent"));
        check(life(r.end, "You") == 26, "lifelink 6: " + life(r.end, "You"));
    }

    static void doubleStrikeTrample() throws Exception {
        List<String> asked = new ArrayList<>();
        Run r = game("qa-rules-dstrample.state",
                d -> {
                    if (is(d, "attack")) return attack(d, "Bolrac-Clan Basher");
                    if (is(d, "assignDamage")) asked.add(labels(d) + " " + ScriptPolicy.str(d, "prompt"));
                    return null;
                },
                d -> is(d, "block") ? pick(d, idsWith(d, "Llanowar Elves blocks Bolrac-Clan Basher")) : null);
        System.out.println("  assignDamage: " + asked);
        check(n(r.end, "Opponent", "graveyard", "Llanowar Elves") == 1, "the Elves died in the first-strike step");
        check(life(r.end, "Opponent") == 15, "2 trample in the first-strike step + 3 in the regular step: " + life(r.end, "Opponent"));
        check(n(r.end, "You", "battlefield", "Bolrac-Clan Basher") == 1, "the Basher took no damage");
    }

    static void protectionBlock() throws Exception {
        List<String> blockLabels = new ArrayList<>();
        Run r = game("qa-rules-protblock.state",
                d -> is(d, "attack") ? attack(d, "Paladin en-Vec") : null,
                d -> {
                    if (!is(d, "block")) return null;
                    blockLabels.addAll(labels(d));
                    return pick(d);
                });
        System.out.println("  block options: " + blockLabels);
        check(blockLabels.stream().anyMatch(l -> l.contains("Grizzly Bears blocks Paladin en-Vec")), "the green Bears may block");
        check(blockLabels.stream().noneMatch(l -> l.contains("Hill Giant blocks")), "the red Giant can't block a creature with protection from red");
        check(life(r.end, "Opponent") == 18, "unblocked: 2 damage: " + life(r.end, "Opponent"));
    }

    static void attackPlaneswalker() throws Exception {
        List<String> attackLabels = new ArrayList<>();
        Run r = game("qa-rules-attackpw.state",
                d -> {
                    if (!is(d, "attack")) return null;
                    attackLabels.addAll(labels(d));
                    return pick(d, idsWith(d, "Hill Giant attacks Garruk"));
                }, null);
        System.out.println("  attack options: " + attackLabels + " Opp gy " + names(r.end, "Opponent", "graveyard"));
        check(attackLabels.stream().anyMatch(l -> l.contains("attacks Garruk Wildspeaker")), "the planeswalker can be attacked");
        check(n(r.end, "Opponent", "graveyard", "Garruk Wildspeaker") == 1, "3 damage took all 3 loyalty: Garruk died");
        check(life(r.end, "Opponent") == 20, "the player took no damage");
    }

    static void doubleStrikeLifelink() throws Exception {
        Run r = game("qa-rules-dslifelink.state", d -> is(d, "attack") ? attack(d, "Fencing Ace") : null, null);
        check(life(r.end, "Opponent") == 18 && life(r.end, "You") == 22, "double strike + lifelink: 2 damage, +2 life: " + life(r.end, "Opponent") + "/" + life(r.end, "You"));
    }
}
