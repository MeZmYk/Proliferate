// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.LiveTests.check;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * QA 0.2.1 (agent a8, docs/QA-PLAN-0.2.1.md M8 / M10): mana and payment through the human seat's bridge (castable options,
 * auto-pay, alternative / optional costs, X, cost changers, commander tax) and the most-played Commander cards, each on a
 * scripted board (bridge/scenarios/qa-cards-*.state). "You" is always a scripted bridge seat (the human seat's protocol:
 * "Cast X" options with their "affordable" flag, payMana with Auto, targets, modes, numbers); "Opponent" is a scripted
 * bridge seat too, so every choice it makes (Rhystic Study pay-or-not, Path's land search...) is deterministic.
 *
 * Run (own main, from engine/forge/forge-run, classpath = build dir + Forge jar):
 *   java -cp <build>;<forge jar> mtgar.bridge.QaCardsTests <bridge dir> [names...]      (no names = every test)
 * or register in LiveTests.main: for (String t : QaCardsTests.TESTS) run(t, only, () -> QaCardsTests.run(t));
 * QA_DUMP=1 prints every question / answer / priority option list.
 */
final class QaCardsTests {
    private QaCardsTests() {}

    static final String[] TESTS = {
        // M8 mana and payment
        "qaManaIdentity", "qaManaRocks", "qaManaFilterLand", "qaManaPainLand", "qaManaThalia", "qaManaCommanderTax",
        "qaManaForceOfWill", "qaManaFierceGuardianship", "qaManaFreeNoCommander", "qaManaDeflectingSwat",
        "qaManaRiftNormal", "qaManaRiftOverload", "qaManaKeepBlueOpen", "qaManaFloatEmpties", "qaManaConvokeDelveImprovise",
        "qaManaKickerX", "qaManaTalismanPain",
        // M10 cards
        "qaCardsHandSizeTower", "qaCardsHandSizeVessel", "qaCardsHandSizeNone", "qaCardsRemoval", "qaCardsWrath",
        "qaCardsToxicDeluge", "qaCardsFarewell", "qaCardsBlasphemous", "qaCardsBlasphemousShort", "qaCardsTutors",
        "qaCardsRamp", "qaCardsEquipment", "qaCardsMother", "qaCardsHeroic", "qaCardsTeferi", "qaCardsTaxers",
        "qaCardsRecursion", "qaCardsOneRing", "qaCardsFellwar",
        "qaCardsProbe",
    };

    public static void main(String[] args) throws Exception {
        LiveTests.bridge = Path.of(args.length > 0 ? args[0] : "../../bridge");
        List<String> only = args.length > 1 ? List.of(args).subList(1, args.length) : List.of();
        LiveGame.initForge();
        for (String t : TESTS) if (!t.equals("qaCardsProbe") || only.contains(t)) LiveTests.run(t, only, () -> run(t));
        System.out.println(LiveTests.failures == 0 ? "ALL QA-CARDS TESTS PASSED" : LiveTests.failures + " QA-CARDS TEST(S) FAILED");
        System.exit(LiveTests.failures == 0 ? 0 : 1);
    }

    static void run(String name) throws Exception {
        switch (name) {
            case "qaManaIdentity" -> identity();
            case "qaManaRocks" -> rocks();
            case "qaManaFilterLand" -> filterLand();
            case "qaManaPainLand" -> painLand();
            case "qaManaThalia" -> thalia();
            case "qaManaCommanderTax" -> commanderTax();
            case "qaManaForceOfWill" -> forceOfWill();
            case "qaManaFierceGuardianship" -> fierce();
            case "qaManaFreeNoCommander" -> freeNoCommander();
            case "qaManaDeflectingSwat" -> swat();
            case "qaManaRiftNormal" -> rift(false);
            case "qaManaRiftOverload" -> rift(true);
            case "qaManaKeepBlueOpen" -> keepBlueOpen();
            case "qaManaFloatEmpties" -> floatEmpties();
            case "qaManaConvokeDelveImprovise" -> convokeDelveImprovise();
            case "qaManaKickerX" -> kickerX();
            case "qaManaTalismanPain" -> talismanPain();
            case "qaCardsHandSizeTower" -> handSize("tower", 10);
            case "qaCardsHandSizeVessel" -> handSize("vessel", 10);
            case "qaCardsHandSizeNone" -> handSize("none", 7);
            case "qaCardsRemoval" -> removal();
            case "qaCardsWrath" -> wrath();
            case "qaCardsToxicDeluge" -> toxicDeluge();
            case "qaCardsFarewell" -> farewell();
            case "qaCardsBlasphemous" -> blasphemous(5);
            case "qaCardsBlasphemousShort" -> blasphemous(4);
            case "qaCardsTutors" -> tutors();
            case "qaCardsRamp" -> ramp();
            case "qaCardsEquipment" -> equipment();
            case "qaCardsMother" -> mother();
            case "qaCardsHeroic" -> heroic();
            case "qaCardsTeferi" -> teferi();
            case "qaCardsTaxers" -> taxers();
            case "qaCardsRecursion" -> recursion();
            case "qaCardsOneRing" -> oneRing();
            case "qaCardsFellwar" -> fellwar();
            case "qaCardsProbe" -> probe();
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }

    // ------------------------------------------------------------------ harness

    /**
     * A scripted seat: a brain answers first (null = the ScriptPolicy intents / safe defaults); it concedes at the first
     * decision of turn endTurn (so a test never waits on an intent that can't be met).
     */
    static final class Seat extends MechanicsQaTests.Recorder {
        Function<JsonObject, JsonObject> brain = d -> null;
        int endTurn = 3;
        Seat(String... intents) { super(parse(intents)); }
        static List<JsonObject> parse(String... intents) {
            List<JsonObject> l = new ArrayList<>();
            for (String s : intents) l.add(JsonParser.parseString(s.replace('`', '"')).getAsJsonObject());
            return l;
        }
        Seat end(int t) { endTurn = t; return this; }
        Seat brain(Function<JsonObject, JsonObject> b) { brain = b; return this; }
        int asked = 0;
        @Override
        protected JsonObject decide(JsonObject d) {
            if (++asked > 600) {   // a question answered the same way over and over: stop
                System.out.println("  !! 600 decisions: conceding; last: " + MechanicsQaTests.line(d, null).split("\n")[0]);
                JsonObject r = new JsonObject();
                r.addProperty("concede", true);
                return r;
            }
            if (d.has("state") && d.get("state").isJsonObject() && d.getAsJsonObject("state").has("turn") && turn(d) >= endTurn) {
                JsonObject r = new JsonObject();
                r.addProperty("concede", true);
                return r;
            }
            JsonObject r = brain.apply(d);
            return r != null ? r : super.decide(d);
        }
    }

    /** Intent shorthands (backticks become double quotes). */
    static String cast(String card) { return "{`kind`:`priority`,`pick`:`Cast " + card + "`,`if`:{`stack`:`empty`}}"; }
    static String castOn(int turn, String card, boolean stackEmpty) {
        return "{`kind`:`priority`,`pick`:`Cast " + card + "`,`if`:{`turn`:" + turn + ",`stack`:`" + (stackEmpty ? "empty" : "nonEmpty") + "`}}";
    }
    static String prio(String label) { return "{`kind`:`priority`,`pick`:`" + label + "`}"; }
    static String target(String label) { return "{`kind`:`target`,`pick`:`" + label + "`}"; }
    static String any(String label) { return "{`pick`:`" + label + "`}"; }
    static String kind(String kind, String label) { return "{`kind`:`" + kind + "`,`pick`:`" + label + "`}"; }

    /** Answer an X / number question with n (typed, or the option labelled n). */
    static JsonObject x(JsonObject d, int n) {
        if (!is(d, "number")) return null;
        if (ScriptPolicy.openEnded(d)) return BoardsQaTests.number(d, n);
        return choose(d, String.valueOf(n)).getAsJsonArray("choose").isEmpty() ? null : exact(d, String.valueOf(n));
    }

    static JsonObject exact(JsonObject d, String label) {
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (label.equals(ScriptPolicy.str(o, "label"))) return BoardsQaTests.pick(d, o.get("id").getAsInt());
        }
        return null;
    }

    /** At priority with something on the stack: cast `card` through its alternative-cost option ("... instead pay: ..."). */
    static JsonObject altCast(JsonObject d, String card) {
        if (!is(d, "priority") || stackSize(d) != 1) return null;
        JsonObject o = castOpt(d, card, "instead pay");
        return o == null ? null : BoardsQaTests.pick(d, o.get("id").getAsInt());
    }

    static boolean DUMP = System.getenv("QA_DUMP") != null;

    /**
     * Play a scenario (bridge/scenarios/<file>) with both seats scripted; lines like "p0battlefield=..." replace the
     * scenario's line with the same key. Commander games use the Commander rules (precon decks underneath the scenario).
     */
    static JsonObject play(String file, boolean commander, Seat you, Seat opp, String... replace) throws Exception {
        List<String> sc = new ArrayList<>(Files.readAllLines(LiveTests.bridge.resolve("scenarios").resolve(file)));
        for (String r : replace) {
            String key = r.substring(0, r.indexOf('=') + 1);
            sc.removeIf(l -> l.startsWith(key));
            sc.add(r);
        }
        you.tossYouStart = true;
        opp.tossYouStart = false;
        List<LiveGame.Seat> seats = new ArrayList<>();
        seats.add(new LiveGame.Seat("You", commander ? LiveTests.MUTANT_MENACE : "mono-green.dck", LiveTests.connect(you)));
        seats.add(new LiveGame.Seat("Opponent", commander ? LiveTests.FANTASTIC_FOUR : "mono-red.dck", LiveTests.connect(opp)));
        JsonObject r = LiveGame.play(LiveTests.decksDir(), seats, 42, sc,
                commander ? forge.game.GameType.Commander : forge.game.GameType.Constructed, 0, 120);
        Thread.sleep(300);
        System.out.println("  result: winner=" + r.get("winner") + " turns=" + r.get("turns") + " timedOut=" + r.get("timedOut")
                + " stoppedBy=" + r.get("stoppedBy") + " intentsLeft you=" + you.intentsLeft() + " opp=" + opp.intentsLeft());
        if (DUMP) {
            MechanicsQaTests.dump("You", you);
            MechanicsQaTests.dump("Opponent", opp);
            priorities(you);
        }
        MechanicsQaTests.board(MechanicsQaTests.last(you));
        check(!r.has("timedOut"), "the game did not time out");
        check(!r.has("stoppedBy"), "the watchdog did not stop the game: " + r.get("stoppedBy"));
        check(errors(you).isEmpty(), "no protocol errors for You: " + errors(you));
        check(errors(opp).isEmpty(), "no protocol errors for Opponent: " + errors(opp));
        return r;
    }

    static List<String> errors(ScriptPolicy p) {
        List<String> out = new ArrayList<>();
        synchronized (p.received()) {
            for (JsonObject m : p.received()) if ("error".equals(ScriptPolicy.str(m, "type"))) out.add(m.toString());
        }
        return out;
    }

    /** Print every distinct priority option list a seat got (labels + affordable flag). */
    static void priorities(ScriptPolicy p) {
        String lastLine = null;
        for (JsonObject d : CastableTests.decisions(p)) {
            if (!is(d, "priority")) continue;
            StringBuilder sb = new StringBuilder();
            for (JsonElement e : d.getAsJsonArray("options")) {
                JsonObject o = e.getAsJsonObject();
                String l = ScriptPolicy.str(o, "label");
                if (l.startsWith("Tap for mana") || l.startsWith("Pass")) continue;
                sb.append(l);
                if (o.has("affordable") && !o.get("affordable").getAsBoolean()) sb.append(" [NOT affordable: ").append(ScriptPolicy.str(o, "reason")).append("]");
                sb.append(" | ");
            }
            String line = "T" + turn(d) + " " + phase(d) + " stack=" + d.getAsJsonObject("state").getAsJsonArray("stack").size() + ": " + sb;
            if (!line.equals(lastLine)) System.out.println("    prio " + line);
            lastLine = line;
        }
    }

    static boolean is(JsonObject d, String kind) { return kind.equals(ScriptPolicy.str(d, "kind")); }
    static int turn(JsonObject d) { return d.getAsJsonObject("state").get("turn").getAsInt(); }
    static String phase(JsonObject d) { return ScriptPolicy.str(d.getAsJsonObject("state"), "phase"); }
    static int stackSize(JsonObject d) { return d.getAsJsonObject("state").getAsJsonArray("stack").size(); }

    /** The last message with a state the seat got (the gameOver one included). */
    static JsonObject fin(ScriptPolicy p) { return MechanicsQaTests.last(p); }

    static JsonArray zone(JsonObject msg, String who, String zone) {
        JsonObject p = LiveTests.playerIn(msg, who);
        return p == null || !p.has(zone) || !p.get(zone).isJsonArray() ? new JsonArray() : p.getAsJsonArray(zone);
    }

    static List<String> names(JsonObject msg, String who, String zone) {
        List<String> out = new ArrayList<>();
        for (JsonElement e : zone(msg, who, zone)) out.add(ScriptPolicy.str(e.getAsJsonObject(), "name"));
        return out;
    }

    static int count(JsonObject msg, String who, String zone, String name) {
        int n = 0;
        for (String s : names(msg, who, zone)) if (s.equals(name) || s.equals(name + " Token")) n++;
        return n;
    }

    static int tapped(JsonObject msg, String who, String name, boolean isTapped) {
        int n = 0;
        for (JsonElement e : zone(msg, who, "battlefield")) {
            JsonObject c = e.getAsJsonObject();
            if (!name.equals(ScriptPolicy.str(c, "name"))) continue;
            if ((c.has("tapped") && c.get("tapped").getAsBoolean()) == isTapped) n++;
        }
        return n;
    }

    static JsonObject card(JsonObject msg, String who, String zone, String name) {
        for (JsonElement e : zone(msg, who, zone)) if (name.equals(ScriptPolicy.str(e.getAsJsonObject(), "name"))) return e.getAsJsonObject();
        return null;
    }

    static int life(JsonObject msg, String who) { return LiveTests.playerIn(msg, who).get("life").getAsInt(); }
    static int handSize(JsonObject msg, String who) { return LiveTests.playerIn(msg, who).get("handSize").getAsInt(); }

    static int creatures(JsonObject msg, String who) {
        int n = 0;
        for (JsonElement e : zone(msg, who, "battlefield")) {
            JsonObject c = e.getAsJsonObject();
            if (c.has("types") && c.getAsJsonArray("types").toString().contains("\"Creature\"")) n++;
        }
        return n;
    }

    /** The first priority decision the seat got matching turn (0 = any) / phase (null = any) / stack size (-1 = any). */
    static JsonObject prioAt(ScriptPolicy p, int turn, String phase, int stack) {
        for (JsonObject d : CastableTests.decisions(p)) {
            if (!is(d, "priority") || !d.has("state")) continue;
            if (turn > 0 && turn(d) != turn) continue;
            if (phase != null && !phase.equals(phase(d))) continue;
            if (stack >= 0 && stackSize(d) != stack) continue;
            return d;
        }
        return null;
    }

    /** The first priority decision after which `card` is no longer in the seat's hand and the stack is empty. */
    static JsonObject prioAfter(ScriptPolicy p, String card) {
        boolean gone = false;
        for (JsonObject d : CastableTests.decisions(p)) {
            if (!d.has("state")) continue;
            if (!gone && !LiveTests.hand(d, "You").contains(card) && turn(d) >= 1) gone = true;
            if (gone && is(d, "priority") && stackSize(d) == 0) return d;
        }
        return null;
    }

    /** The priority option whose label starts with "Cast <name>" and contains `part` (null if none). */
    static JsonObject castOpt(JsonObject d, String name, String part) {
        if (d == null) return null;
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            String l = ScriptPolicy.str(o, "label");
            if (l.startsWith("Cast " + name) && (part == null || l.contains(part))) return o;
        }
        return null;
    }

    static JsonObject castOpt(JsonObject d, String name) { return castOpt(d, name, null); }

    static boolean affordable(JsonObject o) { return CastableTests.affordable(o); }

    static String desc(JsonObject o) {
        return o == null ? "not offered" : ScriptPolicy.str(o, "label") + (affordable(o) ? " (affordable)" : " (NOT affordable: " + ScriptPolicy.str(o, "reason") + ")");
    }

    /** Non-priority decisions of a kind (null = any) whose source card name contains src (null = any). */
    static List<JsonObject> qs(ScriptPolicy p, String kind, String src) {
        List<JsonObject> out = new ArrayList<>();
        for (JsonObject d : CastableTests.decisions(p)) {
            if (is(d, "priority")) continue;
            if (kind != null && !is(d, kind)) continue;
            if (src != null && !MechanicsQaTests.src(d).contains(src)) continue;
            out.add(d);
        }
        return out;
    }

    static List<String> labels(JsonObject d) { return d == null ? List.of() : MechanicsQaTests.labels(d); }

    static boolean anyLabel(JsonObject d, String part) {
        for (String l : labels(d)) if (l.contains(part)) return true;
        return false;
    }

    static JsonObject choose(JsonObject d, String... parts) {
        List<Integer> ids = new ArrayList<>();
        for (String part : parts) {
            for (JsonElement e : d.getAsJsonArray("options")) {
                JsonObject o = e.getAsJsonObject();
                if (ScriptPolicy.str(o, "label").toLowerCase().contains(part.toLowerCase()) && !ids.contains(o.get("id").getAsInt())) { ids.add(o.get("id").getAsInt()); break; }
            }
        }
        JsonObject r = new JsonObject();
        r.addProperty("seq", d.get("seq").getAsInt());
        JsonArray a = new JsonArray();
        for (int id : ids) a.add(id);
        r.add("choose", a);
        return r;
    }

    static JsonObject button(JsonObject d, String which) {
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (which.equals(ScriptPolicy.str(o, "button"))) {
                JsonObject r = new JsonObject();
                r.addProperty("seq", d.get("seq").getAsInt());
                JsonArray a = new JsonArray();
                a.add(o.get("id").getAsInt());
                r.add("choose", a);
                return r;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ M8 mana and payment

    /**
     * Commander colour identity (CR 903.4, 106.7): Niv-Mizzet, Parun (UR) in the command zone. Command Tower ("any color in
     * your commander's color identity"), Arcane Signet and Commander's Sphere make U or R; Exotic Orchard makes what the
     * opponent's lands could (G). Niv-Mizzet {U}{U}{U}{R}{R}{R} is castable from the command zone only through them;
     * Swords to Plowshares {W} is not castable; Rampant Growth {1}{G} is (Orchard). Casting Niv-Mizzet resolves.
     */
    static void identity() throws Exception {
        Seat you = new Seat(cast("Niv-Mizzet")).end(2), opp = new Seat().end(2);
        play("qa-cards-identity.state", true, you, opp);
        JsonObject first = prioAt(you, 1, "MAIN1", 0);
        check(first != null, "You had priority in main phase 1");
        for (String c : new String[] { "Command Tower", "Arcane Signet", "Commander's Sphere", "Exotic Orchard" }) {
            JsonObject cj = card(first, "You", "battlefield", c);
            System.out.println("  " + c + " produces " + (cj == null ? null : cj.get("produces")));
        }
        JsonObject niv = castOpt(first, "Niv-Mizzet"), swords = castOpt(first, "Swords to Plowshares"), growth = castOpt(first, "Rampant Growth");
        System.out.println("  Niv-Mizzet: " + desc(niv) + "\n  Swords: " + desc(swords) + "\n  Rampant Growth: " + desc(growth));
        check(niv != null && affordable(niv), "Niv-Mizzet is castable from the command zone through Tower / Signet / Sphere");
        check(swords == null || !affordable(swords), "Swords to Plowshares (W) is not affordable: no source makes white");
        check(growth != null && affordable(growth), "Rampant Growth is affordable through Exotic Orchard (G)");
        JsonObject end = fin(you);
        check(count(end, "You", "battlefield", "Niv-Mizzet, Parun") == 1, "Niv-Mizzet resolved onto the battlefield");
        check(tapped(end, "You", "Exotic Orchard", false) == 1, "Exotic Orchard (can't make U/R) stayed untapped");
    }

    /**
     * Mana rocks: Sol Ring ({T}: {C}{C}) + 5 Islands cast Mind Stone, Talisman of Dominance, Fellwar Stone, Thought Vessel
     * and Opt in one main phase (needs the rocks' mana as they come down: 7 + 4 - 9 = nothing wasted beyond 2).
     * Fellwar Stone makes B (the opponent has Swamps). Next turn: Mind Stone {1}, {T}, sacrifice: draw a card.
     */
    static void rocks() throws Exception {
        Seat you = new Seat(cast("Mind Stone"), cast("Talisman of Dominance"), cast("Fellwar Stone"), cast("Thought Vessel"), cast("Opt"),
                "{`kind`:`priority`,`pick`:`Draw a card`,`if`:{`turn`:3,`stack`:`empty`}}").end(4);
        Seat opp = new Seat().end(4);
        play("qa-cards-rocks.state", false, you, opp);
        JsonObject t2 = prioAt(opp, 2, null, -1);
        check(t2 != null, "Opponent had priority in turn 2");
        List<String> bf = names(t2, "You", "battlefield");
        System.out.println("  turn 2: You bf=" + bf + " gy=" + names(t2, "You", "graveyard") + " life=" + life(t2, "You"));
        for (String c : new String[] { "Mind Stone", "Talisman of Dominance", "Fellwar Stone", "Thought Vessel" }) {
            check(bf.contains(c), c + " was cast and resolved");
            JsonObject cj = card(t2, "You", "battlefield", c);
            System.out.println("  " + c + " produces " + (cj == null ? null : cj.get("produces")));
        }
        check(names(t2, "You", "graveyard").contains("Opt"), "Opt was cast too (the rocks' mana was used)");
        JsonObject fell = card(t2, "You", "battlefield", "Fellwar Stone");
        // display only (ViewJson.produces): reported, not asserted here; qaCardsFellwar checks that it really pays {B}
        System.out.println("  NOTE Fellwar Stone 'produces' shown to the client: " + (fell == null ? null : fell.get("produces")));
        JsonObject end = fin(you);
        check(names(end, "You", "graveyard").contains("Mind Stone"), "Mind Stone was sacrificed on turn 3");
        // hand: Opt drew 1 (turn 1), turn-3 draw, Mind Stone draw = 3
        check(handSize(end, "You") == 3, "hand: Opt's card + turn 3's draw + Mind Stone's draw = 3: " + handSize(end, "You"));
        check(life(end, "You") >= 39, "at most 1 damage from Talisman: life " + life(end, "You"));
    }

    /** Filter land: Mystic Gate ({1},{T}: {U}{U}) + Plains pay Lord of Atlantis {U}{U}: offered as affordable and paid. */
    static void filterLand() throws Exception {
        Seat you = new Seat(cast("Lord of Atlantis")).end(2), opp = new Seat().end(2);
        play("qa-cards-filter.state", false, you, opp);
        JsonObject lord = castOpt(prioAt(you, 1, "MAIN1", 0), "Lord of Atlantis");
        System.out.println("  Lord of Atlantis: " + desc(lord));
        check(lord != null && affordable(lord), "Lord of Atlantis is offered as affordable (Plains -> Mystic Gate -> UU)");
        check(count(fin(you), "You", "battlefield", "Lord of Atlantis") == 1, "Lord of Atlantis was paid and resolved");
    }

    /** Pain land: Adarkar Wastes + Plains, Swords to Plowshares {W}: auto-pay taps the Plains, no damage. */
    static void painLand() throws Exception {
        Seat you = new Seat(cast("Swords to Plowshares"), target("Hill Giant")).end(2), opp = new Seat().end(2);
        play("qa-cards-pain.state", false, you, opp);
        JsonObject end = fin(you);
        check(names(end, "Opponent", "exile").contains("Hill Giant"), "Swords exiled Hill Giant");
        check(life(end, "Opponent") == 43, "its controller gained 3 (its power): " + life(end, "Opponent"));
        check(life(end, "You") == 40, "auto-pay used the Plains, not the pain land: You at " + life(end, "You"));
        check(tapped(end, "You", "Adarkar Wastes", false) == 1, "Adarkar Wastes is still untapped");
    }

    /**
     * Cost increaser: the opponent's Thalia (noncreature spells cost {1} more). Mountain + 2 Islands: Lightning Bolt costs
     * {1}{R} (offered, affordable), Shock too; Bolt kills Thalia; Opt is back to {U} and is paid by the last Island.
     */
    static void thalia() throws Exception {
        Seat you = new Seat(cast("Lightning Bolt"), target("Thalia"), cast("Opt")).end(2), opp = new Seat().end(2);
        play("qa-cards-thalia.state", false, you, opp);
        JsonObject first = prioAt(you, 1, "MAIN1", 0);
        System.out.println("  Bolt: " + desc(castOpt(first, "Lightning Bolt")) + "; Opt: " + desc(castOpt(first, "Opt")));
        check(affordable(castOpt(first, "Lightning Bolt")), "Lightning Bolt ({1}{R} with Thalia) is affordable");
        JsonObject after = prioAfter(you, "Lightning Bolt");
        System.out.println("  after Bolt: Opt " + desc(castOpt(after, "Opt")) + "; Shock " + desc(castOpt(after, "Shock")));
        check(after != null && affordable(castOpt(after, "Opt")), "after Thalia died, Opt ({U}) is affordable with one Island");
        check(after != null && !affordable(castOpt(after, "Shock")), "Shock is not (no red source left)");
        List<JsonObject> pays = qs(you, "payMana", "Lightning Bolt");
        check(!pays.isEmpty() && pays.get(0).toString().contains("{1}{R}"), "Bolt's cost included Thalia's {1}: "
                + (pays.isEmpty() ? null : ScriptPolicy.str(pays.get(0), "prompt")));
        JsonObject end = fin(you);
        check(names(end, "Opponent", "graveyard").contains("Thalia, Guardian of Thraben"), "Thalia died");
        check(names(end, "You", "graveyard").contains("Opt"), "Opt resolved");
    }

    /**
     * Commander tax (CR 903.8): Isamaru ({W}) from the command zone, Swords to Plowshares on it (its controller, You, gains
     * 2), the command-zone choice, then Isamaru again for {2}{W}: exactly 5 of the 6 Plains tapped, tax shown as 2 then 4.
     */
    static void commanderTax() throws Exception {
        Seat you = new Seat(cast("Isamaru"), cast("Swords to Plowshares"), target("Isamaru"), cast("Isamaru")).end(2);
        you.brain(d -> !is(d, "priority") && d.has("commanderMove") && anyLabel(d, "Command") ? choose(d, "Command") : null);
        Seat opp = new Seat().end(2);
        play("qa-cards-cmdtax.state", true, you, opp);
        JsonObject first = prioAt(you, 1, "MAIN1", 0);
        System.out.println("  first cast: " + desc(castOpt(first, "Isamaru")));
        for (JsonObject d : qs(you, null, null)) if (!is(d, "payMana")) System.out.println("  asked: " + MechanicsQaTests.line(d, null).split("\n")[0]);
        JsonObject end = fin(you);
        check(life(end, "You") == 42, "Swords on your own Isamaru: you gained 2: " + life(end, "You"));
        check(count(end, "You", "battlefield", "Isamaru, Hound of Konda") == 1, "Isamaru was recast from the command zone");
        int t = tapped(end, "You", "Plains", true);
        check(t == 5, "exactly 5 Plains tapped (1 + Swords 1 + {2}{W} with tax): " + t);
        List<JsonObject> pays = qs(you, "payMana", "Isamaru");
        System.out.println("  Isamaru payments: " + pays.stream().map(d -> ScriptPolicy.str(d, "prompt").replace('\n', ' ')).toList());
        check(pays.size() >= 2 && pays.get(pays.size() - 1).toString().contains("{2}{W}"), "the second cast cost {2}{W}");
        JsonObject cmd = null;
        for (JsonElement e : zone(end, "You", "commanders")) cmd = e.getAsJsonObject();
        System.out.println("  commanders entry: " + cmd);
        check(cmd != null && cmd.get("timesCast").getAsInt() == 2 && cmd.get("tax").getAsInt() == 4, "cast twice, next tax {4}: " + cmd);
    }

    /** Force of Will's alternative cost: no lands, exile Opt (blue) and pay 1 life to counter the opponent's Lava Axe. */
    static void forceOfWill() throws Exception {
        Seat you = new Seat().end(2);
        you.brain(d -> {
            JsonObject r = altCast(d, "Force of Will");
            if (r != null) return r;
            return !is(d, "priority") && MechanicsQaTests.src(d).contains("Force of Will") && anyLabel(d, "Opt") ? choose(d, "Opt") : null;
        });
        Seat opp = new Seat(cast("Lava Axe"), target("You")).end(2);
        play("qa-cards-fow.state", false, you, opp);
        JsonObject resp = prioAt(you, 1, null, 1);
        check(resp != null, "You got priority with Lava Axe on the stack");
        System.out.println("  options: " + labels(resp));
        for (JsonElement e : resp.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (ScriptPolicy.str(o, "label").startsWith("Cast Force of Will")) System.out.println("  " + desc(o));
        }
        JsonObject fow = castOpt(resp, "Force of Will", "instead pay");
        check(fow != null, "Force of Will's alternative cost is offered with no lands");
        boolean anyAff = false;
        for (JsonElement e : resp.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (ScriptPolicy.str(o, "label").startsWith("Cast Force of Will") && affordable(o)) anyAff = true;
        }
        check(anyAff, "a Force of Will option is affordable (alternative cost)");
        JsonObject end = fin(you);
        check(names(end, "Opponent", "graveyard").contains("Lava Axe"), "Lava Axe was countered");
        check(life(end, "You") == 39, "You paid 1 life (and took no 5): " + life(end, "You"));
        check(names(end, "You", "exile").contains("Opt"), "Opt was exiled");
        check(names(end, "You", "graveyard").contains("Force of Will"), "Force of Will resolved");
    }

    /** Fierce Guardianship with your commander on the battlefield: free, counters Lava Axe. */
    static void fierce() throws Exception {
        Seat you = new Seat().end(2).brain(d -> altCast(d, "Fierce Guardianship"));
        Seat opp = new Seat(cast("Lava Axe"), target("You")).end(2);
        play("qa-cards-free.state", true, you, opp);
        JsonObject resp = prioAt(you, 1, null, 1);
        System.out.println("  Fierce Guardianship: " + desc(castOpt(resp, "Fierce Guardianship", "instead pay")));
        check(affordable(castOpt(resp, "Fierce Guardianship", "instead pay")), "Fierce Guardianship's {0} option is affordable (you control a commander)");
        check(castOpt(resp, "Fierce Guardianship", "instead pay").get("label").getAsString().contains("{0}"), "the option says {0}");
        JsonObject end = fin(you);
        check(names(end, "Opponent", "graveyard").contains("Lava Axe"), "Lava Axe was countered");
        check(life(end, "You") == 40, "You took no damage: " + life(end, "You"));
    }

    /** Fierce Guardianship / Deflecting Swat with the commander in the command zone and no lands: not castable. */
    static void freeNoCommander() throws Exception {
        Seat you = new Seat().end(2), opp = new Seat(cast("Lava Axe"), target("You")).end(2);
        play("qa-cards-free-nocmd.state", true, you, opp);
        JsonObject resp = prioAt(you, 1, null, 1);   // null = the bridge passed for You: nothing castable
        System.out.println("  priority with Lava Axe on the stack: " + (resp == null ? "not asked (nothing castable)" : labels(resp)));
        check(resp == null || castOpt(resp, "Fierce Guardianship", "instead pay") == null, "no free Fierce Guardianship without a commander on the battlefield");
        check(resp == null || !affordable(castOpt(resp, "Fierce Guardianship")), "Fierce Guardianship is not affordable");
        check(resp == null || castOpt(resp, "Deflecting Swat", "instead pay") == null, "no free Deflecting Swat either");
        check(life(fin(you), "You") == 35, "Lava Axe resolved: " + life(fin(you), "You"));
    }

    /** Deflecting Swat for free (commander on the battlefield): Lava Axe's target becomes the opponent. */
    static void swat() throws Exception {
        Seat you = new Seat().end(2);
        you.brain(d -> {
            if (is(d, "priority")) return altCast(d, "Deflecting Swat");
            String p = ScriptPolicy.str(d, "prompt").toLowerCase();
            if (MechanicsQaTests.src(d).contains("Deflecting Swat") || p.contains("new target") || p.contains("change the target")) {
                if (anyLabel(d, "Lava Axe")) return choose(d, "Lava Axe");
                for (String l : labels(d)) if (l.equals("Opponent")) return choose(d, "Opponent");
            }
            return null;
        });
        Seat opp = new Seat(cast("Lava Axe"), target("You")).end(2);
        play("qa-cards-free.state", true, you, opp);
        JsonObject resp = prioAt(you, 1, null, 1);
        System.out.println("  Deflecting Swat: " + desc(castOpt(resp, "Deflecting Swat", "instead pay")));
        check(affordable(castOpt(resp, "Deflecting Swat", "instead pay")), "Deflecting Swat's {0} option is affordable");
        for (JsonObject d : qs(you, null, null)) System.out.println("  asked: " + MechanicsQaTests.line(d, null).split("\n")[0]);
        JsonObject end = fin(you);
        check(life(end, "You") == 40 && life(end, "Opponent") == 35, "Lava Axe hit the opponent instead: You " + life(end, "You") + ", Opponent " + life(end, "Opponent"));
    }

    /** Cyclonic Rift: normal ({1}{U}, one target) or overloaded ({6}{U}, every nonland permanent you don't control). */
    static void rift(boolean overload) throws Exception {
        Seat you = overload ? new Seat(prio("Overload")).end(2) : new Seat(prio("Cast Cyclonic Rift (You"), target("Sol Ring")).end(2);
        Seat opp = new Seat().end(2);
        play("qa-cards-rift.state", false, you, opp);
        JsonObject first = prioAt(you, 1, "MAIN1", 0);
        System.out.println("  normal: " + desc(castOpt(first, "Cyclonic Rift", "Return target")) + "\n  overload: " + desc(castOpt(first, "Cyclonic Rift", "Overload")));
        check(affordable(castOpt(first, "Cyclonic Rift", "Return target")) && affordable(castOpt(first, "Cyclonic Rift", "Overload")),
                "both Cyclonic Rift options are offered and affordable with 7 Islands");
        JsonObject end = fin(you);
        List<String> oppBf = names(end, "Opponent", "battlefield");
        check(count(end, "You", "battlefield", "Ornithopter") == 1, "your own Ornithopter stayed");
        check(oppBf.contains("Forest"), "lands stay");
        if (overload) {
            check(!oppBf.contains("Hill Giant") && !oppBf.contains("Sol Ring"), "overload: Hill Giant and Sol Ring went back: " + oppBf);
            check(tapped(end, "You", "Island", true) == 7, "{6}{U} paid: 7 Islands tapped");
        } else {
            check(!oppBf.contains("Sol Ring") && oppBf.contains("Hill Giant"), "normal: only Sol Ring went back: " + oppBf);
            check(tapped(end, "You", "Island", true) == 2, "{1}{U} paid: 2 Islands tapped");
        }
    }

    /**
     * Auto-pay keeps blue open (R26) + Counterspell + Negate: 3 Islands + 3 Swamps; Night's Whisper {1}{B} is paid with 2
     * Swamps; on the opponent's turn Grizzly Bears: Negate is not castable (noncreature only), Counterspell counters it;
     * then Divination ({2}{U}, draw two): Negate ({1}{U}: Island + Swamp) counters it.
     */
    static void keepBlueOpen() throws Exception {
        Seat you = new Seat(cast("Night's Whisper"), castOn(2, "Counterspell", false)).end(3);
        you.brain(d -> is(d, "priority") && turn(d) == 2 && stackSize(d) == 1 && d.getAsJsonObject("state").getAsJsonArray("stack").get(0).toString().contains("Divination")
                ? (castOpt(d, "Negate") == null ? null : BoardsQaTests.pick(d, castOpt(d, "Negate").get("id").getAsInt())) : null);
        Seat opp = new Seat(castOn(2, "Grizzly Bears", true), castOn(2, "Divination", true)).end(3);
        play("qa-cards-counter.state", false, you, opp);
        JsonObject after = prioAfter(you, "Night's Whisper");
        check(after != null, "You had priority after Night's Whisper resolved");
        System.out.println("  after Night's Whisper: Islands untapped " + tapped(after, "You", "Island", false) + ", Swamps untapped " + tapped(after, "You", "Swamp", false));
        check(tapped(after, "You", "Island", false) == 3, "auto-pay left all 3 Islands untapped (Counterspell + Negate in hand)");
        JsonObject bears = null, divination = null;
        for (JsonObject d : CastableTests.decisions(you)) {
            if (!is(d, "priority") || turn(d) != 2 || stackSize(d) != 1) continue;
            String top = d.getAsJsonObject("state").getAsJsonArray("stack").get(0).toString();
            if (bears == null && top.contains("Grizzly Bears")) bears = d;
            if (divination == null && top.contains("Divination")) divination = d;
        }
        check(bears != null, "You got priority with Grizzly Bears on the stack");
        System.out.println("  vs Bears: Counterspell " + desc(castOpt(bears, "Counterspell")) + "; Negate " + desc(castOpt(bears, "Negate")));
        check(affordable(castOpt(bears, "Counterspell")), "Counterspell is affordable");
        check(!affordable(castOpt(bears, "Negate")), "Negate is not castable against a creature spell");
        check(divination != null, "You got priority with Divination on the stack");
        System.out.println("  vs Divination: Negate " + desc(castOpt(divination, "Negate")));
        check(affordable(castOpt(divination, "Negate")), "Negate is affordable against Divination (Island + Swamp)");
        JsonObject end = fin(you);
        List<String> gy = names(end, "Opponent", "graveyard");
        check(gy.contains("Grizzly Bears") && gy.contains("Divination"), "both spells were countered: " + gy);
        check(handSize(end, "Opponent") == 1, "Divination drew nothing (hand 1): " + handSize(end, "Opponent"));
        check(life(end, "You") == 38, "Night's Whisper: lose 2: " + life(end, "You"));
    }

    /** Floating mana empties between steps (CR 500.4) and there is no mana burn: Sol Ring tapped in main 1, then pass. */
    static void floatEmpties() throws Exception {
        Seat you = new Seat("{`kind`:`priority`,`pick`:`Tap for mana: Sol Ring`,`if`:{`turn`:1,`phase`:`MAIN1`}}").end(2);
        Seat opp = new Seat().end(2);
        play("qa-cards-float.state", false, you, opp);
        boolean floated = false, emptiedLater = false;
        String trace = "";
        List<JsonObject> msgs = new ArrayList<>();
        synchronized (you.received()) { msgs.addAll(you.received()); }
        synchronized (opp.received()) { msgs.addAll(opp.received()); }   // the opponent sees the pool too (later steps)
        {
            for (JsonObject m : msgs) {
                if (!m.has("state") || !m.get("state").isJsonObject() || !m.getAsJsonObject("state").has("turn")) continue;
                JsonObject me = LiveTests.playerIn(m, "You");
                String pool = me.get("manaPool").toString();
                String ph = phase(m);
                if (pool.contains("\"C\":2") && ph.equals("MAIN1")) floated = true;
                if (floated && !ph.equals("MAIN1") && pool.equals("{}")) emptiedLater = true;
                if (floated && !ph.equals("MAIN1") && !pool.equals("{}")) trace += " " + ph + pool;
            }
        }
        check(floated, "Sol Ring's {C}{C} showed in the pool in main phase 1");
        check(emptiedLater && trace.isEmpty(), "the pool was empty after main phase 1" + trace);
        check(life(fin(you), "You") == 40, "no mana burn: " + life(fin(you), "You"));
    }

    /**
     * Convoke (Stoke the Flames: tap 2 red Goblins + 2 lands), delve (Treasure Cruise: exile 7, pay {U}) and improvise
     * (Reverse Engineer: tap 3 artifacts, pay {U}{U}): offered as affordable when only the creatures / graveyard /
     * artifacts make it so, and paid that way.
     */
    static void convokeDelveImprovise() throws Exception {
        Seat you = new Seat(cast("Stoke the Flames"), target("Opponent"), cast("Treasure Cruise"), cast("Reverse Engineer")).end(2);
        you.brain(d -> {
            String k = ScriptPolicy.str(d, "kind"), src = MechanicsQaTests.src(d);
            if (k.equals("convoke") && src.contains("Stoke")) {   // one creature per question: the two Goblins, then OK
                for (JsonElement e : d.getAsJsonArray("options")) { JsonObject o = e.getAsJsonObject(); if (ScriptPolicy.str(o, "label").startsWith("Raging Goblin") && !o.has("selected")) return BoardsQaTests.pick(d, o.get("id").getAsInt()); }
                return button(d, "ok");
            }
            if (k.equals("convoke") && src.contains("Reverse")) {
                for (JsonElement e : d.getAsJsonArray("options")) { JsonObject o = e.getAsJsonObject(); if (ScriptPolicy.str(o, "label").startsWith("Ornithopter") && !o.has("selected")) return BoardsQaTests.pick(d, o.get("id").getAsInt()); }
                return button(d, "ok");
            }
            if (k.equals("choose") && src.contains("Treasure Cruise")) {
                List<Integer> ids = new ArrayList<>();
                for (JsonElement e : d.getAsJsonArray("options")) { JsonObject o = e.getAsJsonObject(); if (!o.has("button") && ids.size() < 7) ids.add(o.get("id").getAsInt()); }
                return BoardsQaTests.pick(d, ids.stream().mapToInt(Integer::intValue).toArray());
            }
            return null;
        });
        Seat opp = new Seat().end(2);
        play("qa-cards-convoke.state", false, you, opp);
        JsonObject first = prioAt(you, 1, "MAIN1", 0);
        for (String c : new String[] { "Stoke the Flames", "Treasure Cruise", "Reverse Engineer" }) System.out.println("  " + c + ": " + desc(castOpt(first, c)));
        check(affordable(castOpt(first, "Stoke the Flames")), "Stoke the Flames ({2}{R}{R}, 2 Mountains + 2 red creatures) is affordable through convoke");
        check(affordable(castOpt(first, "Treasure Cruise")), "Treasure Cruise ({7}{U}, 7 cards in the graveyard) is affordable through delve");
        check(affordable(castOpt(first, "Reverse Engineer")), "Reverse Engineer ({3}{U}{U}, 3 artifacts) is affordable through improvise");
        for (JsonObject d : qs(you, null, null)) System.out.println("  asked: " + MechanicsQaTests.line(d, null).split("\n")[0]);
        JsonObject end = fin(you);
        List<String> gy = names(end, "You", "graveyard");
        check(life(end, "Opponent") == 36, "Stoke the Flames dealt 4: " + life(end, "Opponent"));
        check(gy.contains("Stoke the Flames") && gy.contains("Treasure Cruise") && gy.contains("Reverse Engineer"), "all three resolved: " + gy);
        check(handSize(end, "You") == 6, "drew 3 + 3: hand " + handSize(end, "You"));
    }

    /** Kicker (Burst Lightning kicked: 4 damage) and an X spell (Blaze, X up to the mana left). */
    static void kickerX() throws Exception {
        Seat you = new Seat(cast("Burst Lightning"), kind("choose", "Kicker"), target("Opponent"), cast("Blaze"), target("Opponent")).end(2);
        you.brain(d -> x(d, 3));
        Seat opp = new Seat().end(2);
        play("qa-cards-kicker.state", false, you, opp);
        for (JsonObject d : qs(you, null, null)) System.out.println("  asked: " + MechanicsQaTests.line(d, null).split("\n")[0]);
        JsonObject end = fin(you);
        check(life(end, "Opponent") == 33, "kicked Burst Lightning 4 + Blaze X=3: Opponent at 33: " + life(end, "Opponent"));
        check(tapped(end, "You", "Mountain", true) == 9, "5 (kicked) + 4 (X=3) Mountains tapped: " + tapped(end, "You", "Mountain", true));
    }

    /**
     * Auto-pay and a rock that deals damage for coloured mana (Talisman: {T}: {U} or {B}, 1 damage to you; {T}: {C} free).
     * Island, Island, Talisman; Thought Vessel {2} then Opt {U} (an instant, so SmartPay holds it): the painless way is
     * Talisman's {C} + an Island for the Vessel, the other Island for Opt. Expected life 40.
     */
    static void talismanPain() throws Exception {
        Seat you = new Seat(cast("Thought Vessel"), cast("Opt")).end(2);
        play("qa-cards-talisman.state", false, you, oppIdle());
        for (JsonObject d : qs(you, "payMana", null)) System.out.println("  pay: " + MechanicsQaTests.line(d, null).split("\n")[0]);
        JsonObject end = fin(you);
        check(names(end, "You", "graveyard").contains("Opt") && count(end, "You", "battlefield", "Thought Vessel") == 1, "both were cast");
        check(life(end, "You") == 40, "no damage from Talisman when a painless payment existed: life " + life(end, "You"));
    }

    // ------------------------------------------------------------------ M10 cards

    /** Reliquary Tower / Thought Vessel: no maximum hand size at cleanup; neither: discard down to 7. */
    static void handSize(String v, int expected) throws Exception {
        Seat you = new Seat().end(2), opp = new Seat().end(2);
        play("qa-cards-handsize-" + v + ".state", false, you, opp);
        List<JsonObject> discards = qs(you, "select", null);
        JsonObject t2 = prioAt(opp, 2, null, -1);
        check(t2 != null, "the opponent had priority in turn 2");
        System.out.println("  hand at turn 2: " + handSize(t2, "You") + "; discard questions: " + discards.size());
        check(handSize(t2, "You") == expected, v + ": hand " + expected + " after cleanup: " + handSize(t2, "You"));
        check(expected == 10 ? discards.isEmpty() : discards.size() == 1, "discard asked only without a no-maximum card");
    }

    /**
     * Path to Exile (Hill Giant exiled; its controller may search for a basic land, tapped), Beast Within (Sol Ring
     * destroyed, a 3/3 Beast for its controller), Generous Gift (Serra Angel destroyed, a 3/3 Elephant), Chaos Warp
     * (Grizzly Bears shuffled into the library; the top card is revealed and put onto the battlefield if a permanent).
     * 10 lands pay exactly W + {2}{G} + {2}{W} + {2}{R}: auto-pay must keep the second Plains for Generous Gift.
     */
    static void removal() throws Exception {
        Seat you = new Seat(cast("Path to Exile"), target("Hill Giant"), cast("Beast Within"), target("Sol Ring"),
                cast("Generous Gift"), target("Serra Angel"), cast("Chaos Warp"), target("Grizzly Bears")).end(2);
        Seat opp = new Seat().end(2);
        play("qa-cards-removal.state", false, you, opp);
        for (JsonObject d : qs(opp, null, null)) System.out.println("  opp asked: " + MechanicsQaTests.line(d, null).split("\n")[0]);
        JsonObject end = fin(you);
        List<String> bf = names(end, "Opponent", "battlefield");
        System.out.println("  opponent bf=" + bf + " gy=" + names(end, "Opponent", "graveyard") + " exile=" + names(end, "Opponent", "exile") + " library=" + LiveTests.playerIn(end, "Opponent").get("librarySize"));
        check(names(end, "Opponent", "exile").contains("Hill Giant"), "Path exiled Hill Giant");
        check(names(end, "Opponent", "graveyard").contains("Sol Ring"), "Beast Within destroyed Sol Ring");
        check(count(end, "Opponent", "battlefield", "Beast") == 1, "the opponent got a Beast token: " + bf);
        check(names(end, "Opponent", "graveyard").contains("Serra Angel"), "Generous Gift destroyed Serra Angel");
        check(count(end, "Opponent", "battlefield", "Elephant") == 1, "the opponent got an Elephant token: " + bf);
        check(!names(end, "Opponent", "graveyard").contains("Grizzly Bears"), "Chaos Warp: Grizzly Bears was not destroyed");
        int forests = count(end, "Opponent", "battlefield", "Forest"), bears = count(end, "Opponent", "battlefield", "Grizzly Bears");
        boolean pathLand = !qs(opp, null, "Path to Exile").isEmpty();
        System.out.println("  forests=" + forests + " bears=" + bears + " path asked opp=" + pathLand);
        // 1 Forest + Path's basic (Forest, if taken) + Chaos Warp's revealed card (a Forest, or the Bears themselves)
        check(forests + bears == 3, "Path's basic and Chaos Warp's revealed permanent both entered (1 + 1 + 1): forests " + forests + " bears " + bears);
        check(names(end, "You", "graveyard").containsAll(List.of("Path to Exile", "Beast Within", "Generous Gift", "Chaos Warp")), "all four resolved");
    }

    static Seat oppIdle() { return new Seat().end(2); }

    /** Wrath of God: every creature dies; the aura on one goes too; Sol Ring stays. */
    static void wrath() throws Exception {
        Seat you = new Seat(cast("Wrath of God")).end(2);
        play("qa-cards-wipes.state", false, you, oppIdle());
        JsonObject end = fin(you);
        check(creatures(end, "You") == 0 && creatures(end, "Opponent") == 0, "no creatures left");
        check(names(end, "Opponent", "graveyard").containsAll(List.of("Hill Giant", "Serra Angel", "Llanowar Elves", "Pacifism")), "they and Pacifism are in the graveyard");
        check(names(end, "Opponent", "battlefield").contains("Sol Ring"), "Sol Ring stays");
    }

    /** Toxic Deluge with X = 3: you lose 3; every creature gets -3/-3: all die except Serra Angel (4/4). */
    static void toxicDeluge() throws Exception {
        Seat you = new Seat(cast("Toxic Deluge")).end(2).brain(d -> x(d, 3));
        play("qa-cards-wipes.state", false, you, oppIdle());
        for (JsonObject d : qs(you, null, null)) System.out.println("  asked: " + MechanicsQaTests.line(d, null).split("\n")[0]);
        JsonObject end = fin(you);
        check(life(end, "You") == 37, "paid 3 life: " + life(end, "You"));
        check(creatures(end, "You") == 0, "Grizzly Bears died");
        check(names(end, "Opponent", "battlefield").contains("Serra Angel") && creatures(end, "Opponent") == 1, "only Serra Angel survived: " + names(end, "Opponent", "battlefield"));
    }

    /** Farewell, modes "creatures" + "graveyards": creatures exiled, graveyards exiled; Sol Ring (artifact) stays. */
    static void farewell() throws Exception {
        Seat you = new Seat(cast("Farewell")).end(2);
        you.brain(d -> {   // modes come one question at a time: creatures, graveyards, then OK
            if (is(d, "priority") || !MechanicsQaTests.src(d).contains("Farewell")) return null;
            if (anyLabel(d, "all creatures")) return choose(d, "all creatures");
            if (anyLabel(d, "graveyards")) return choose(d, "graveyards");
            return anyLabel(d, "None") ? exact(d, "None") : button(d, "ok");
        });
        play("qa-cards-wipes.state", false, you, oppIdle());
        for (JsonObject d : qs(you, null, null)) System.out.println("  asked: " + MechanicsQaTests.line(d, null).split("\n")[0]);
        JsonObject end = fin(you);
        check(creatures(end, "You") == 0 && creatures(end, "Opponent") == 0, "no creatures left");
        check(names(end, "Opponent", "exile").containsAll(List.of("Hill Giant", "Serra Angel", "Llanowar Elves", "Opt", "Divination")), "creatures and the opponent's graveyard exiled: " + names(end, "Opponent", "exile"));
        check(names(end, "You", "exile").containsAll(List.of("Grizzly Bears", "Lightning Bolt", "Shock")), "your creature and graveyard exiled: " + names(end, "You", "exile"));
        check(names(end, "Opponent", "battlefield").contains("Sol Ring"), "artifacts not chosen: Sol Ring stays");
        check(!names(end, "Opponent", "exile").contains("Pacifism"), "enchantments not chosen: Pacifism was not exiled (it went to the graveyard after)");
    }

    /** Blasphemous Act: 4 creatures make it {4}{R}: castable with 5 Mountains (all die), not with 4 ("needs 1 more"). */
    static void blasphemous(int mountains) throws Exception {
        Seat you = new Seat(cast("Blasphemous Act")).end(2);
        String lands = String.join(";", java.util.Collections.nCopies(mountains, "Mountain"));
        play("qa-cards-blasphemous.state", false, you, oppIdle(), "p0battlefield=" + lands + ";Grizzly Bears");
        JsonObject o = castOpt(prioAt(you, 1, "MAIN1", 0), "Blasphemous Act");
        System.out.println("  " + mountains + " Mountains: " + desc(o));
        JsonObject end = fin(you);
        if (mountains == 5) {
            check(affordable(o), "affordable: {8}{R} minus 4");
            check(creatures(end, "You") == 0 && creatures(end, "Opponent") == 0, "13 damage to each creature: none left");
        } else {
            check(o == null || !affordable(o), "4 Mountains: not affordable (the bridge does not even stop for it)");
            check(creatures(end, "Opponent") == 3, "nothing happened");
        }
    }

    /** Demonic Tutor (Sol Ring to hand) and Vampiric Tutor (Skullclamp on top, lose 2; drawn on turn 3). */
    static void tutors() throws Exception {
        Seat you = new Seat(cast("Demonic Tutor"), any("Sol Ring"), cast("Vampiric Tutor"), any("Skullclamp")).end(4);
        Seat opp = new Seat().end(4);
        play("qa-cards-tutor.state", false, you, opp);
        for (JsonObject d : qs(you, null, null)) System.out.println("  asked: " + MechanicsQaTests.line(d, null).split("\n")[0]);
        JsonObject t1 = null;   // the first state You saw in turn 2 (after both tutors resolved)
        synchronized (you.received()) { for (JsonObject m : you.received()) if (t1 == null && m.has("state") && m.get("state").isJsonObject() && m.getAsJsonObject("state").has("turn") && turn(m) == 2) t1 = m; }
        check(t1 != null && LiveTests.hand(t1, "You").contains("Sol Ring"), "Demonic Tutor put Sol Ring in hand");
        check(t1 != null && !LiveTests.hand(t1, "You").contains("Skullclamp"), "Vampiric Tutor did not put Skullclamp in hand");
        JsonObject end = fin(you);
        check(life(end, "You") == 38, "Vampiric Tutor: lose 2: " + life(end, "You"));
        check(LiveTests.hand(end, "You").contains("Skullclamp"), "Skullclamp was on top: drawn on turn 3: " + LiveTests.hand(end, "You"));
    }

    /** Rampant Growth, Cultivate, Kodama's Reach, Farseek (not a Forest; Breeding Pool allowed). */
    static void ramp() throws Exception {
        Seat you = new Seat(cast("Rampant Growth"), cast("Cultivate"), cast("Kodama's Reach"), cast("Farseek")).end(2);
        you.brain(d -> is(d, "select") && d.get("max").getAsInt() == 2 ? choose(d, "Plains", "Island") : null);   // up to two basics
        Seat opp = new Seat().end(2);
        play("qa-cards-ramp.state", false, you, opp);
        for (JsonObject d : qs(you, null, null)) if (!is(d, "payMana")) System.out.println("  asked: " + MechanicsQaTests.line(d, null).split("\n")[0]);
        JsonObject end = fin(you);
        JsonArray bf = zone(end, "You", "battlefield");
        int lands = 0, tappedNew = 0;
        for (JsonElement e : bf) { JsonObject c = e.getAsJsonObject(); if (c.getAsJsonArray("types").toString().contains("Land")) lands++; }
        List<String> hand = LiveTests.hand(end, "You");
        System.out.println("  lands on bf " + lands + "; hand " + hand);
        check(lands == 14, "10 Forests + 1 + 1 + 1 + 1 = 14 lands: " + lands);
        check(hand.size() == 2, "Cultivate and Kodama's Reach each put a basic in hand: " + hand);
        List<JsonObject> far = qs(you, null, "Farseek");
        JsonObject search = null;
        for (JsonObject d : far) if (!is(d, "payMana") && !is(d, "target")) search = d;
        System.out.println("  Farseek offered: " + labels(search));
        check(search != null && !anyLabel(search, "Forest") && anyLabel(search, "Breeding Pool") && anyLabel(search, "Mountain"), "Farseek: Plains/Island/Swamp/Mountain cards (Breeding Pool yes, Forest no)");
        List<JsonObject> rg = qs(you, null, "Rampant Growth");
        for (JsonObject d : rg) if (!is(d, "payMana")) check(!anyLabel(d, "Breeding Pool"), "Rampant Growth: basic lands only");
        // the four fetched lands entered tapped: 10 Forests were tapped for the spells (3+3+2+2), so every land is tapped
        int untapped = 0;
        for (JsonElement e : bf) { JsonObject c = e.getAsJsonObject(); if (c.getAsJsonArray("types").toString().contains("Land") && !c.get("tapped").getAsBoolean()) untapped++; }
        check(untapped == 0, "the fetched lands entered tapped: untapped lands " + untapped);
    }

    /**
     * Lightning Greaves (equip {0}) on Grizzly Bears and Swiftfoot Boots (equip {1}) on Centaur Courser, both cast this
     * turn: they attack (haste) for 5; Skullclamp on Llanowar Elves (2/0): it dies, draw 2. On its turn the opponent's
     * Lightning Bolt can target neither (shroud / hexproof).
     */
    static void equipment() throws Exception {
        Seat you = new Seat(cast("Grizzly Bears"), cast("Centaur Courser"), prio("Lightning Greaves"), target("Grizzly Bears"),
                prio("Swiftfoot Boots"), target("Centaur Courser"), prio("Skullclamp"), target("Llanowar Elves"),
                "{`kind`:`attack`,`pick`:[`Grizzly Bears`,`Centaur Courser`]}").end(3);
        Seat opp = new Seat(castOn(2, "Lightning Bolt", true), target("You")).end(3);
        play("qa-cards-equip.state", false, you, opp);
        for (JsonObject d : qs(you, null, null)) if (!is(d, "payMana")) System.out.println("  asked: " + MechanicsQaTests.line(d, null).split("\n")[0]);
        List<JsonObject> bolt = qs(opp, "target", "Lightning Bolt");
        System.out.println("  Bolt targets: " + (bolt.isEmpty() ? null : labels(bolt.get(0))));
        check(!bolt.isEmpty() && !anyLabel(bolt.get(0), "Grizzly Bears") && !anyLabel(bolt.get(0), "Centaur Courser"), "Bolt can't target the equipped creatures");
        JsonObject end = fin(you);
        check(life(end, "Opponent") == 35, "both attacked the turn they were cast (haste): " + life(end, "Opponent"));
        check(names(end, "You", "graveyard").contains("Llanowar Elves"), "Skullclamp: Llanowar Elves died");
        JsonObject t2 = prioAt(opp, 2, null, -1);
        check(t2 != null && handSize(t2, "You") == 2, "Skullclamp drew 2: " + (t2 == null ? null : handSize(t2, "You")));
        check(life(end, "You") == 37, "the opponent's Bolt went to You instead: " + life(end, "You"));
    }

    /** Mother of Runes: in response to Lightning Bolt on Grizzly Bears, protection from red: the Bolt fizzles. */
    static void mother() throws Exception {
        Seat you = new Seat("{`kind`:`priority`,`pick`:`Mother of Runes`,`if`:{`stack`:`nonEmpty`}}", target("Grizzly Bears")).end(2);
        you.brain(d -> !is(d, "priority") && !is(d, "target") && MechanicsQaTests.src(d).contains("Mother") && anyLabel(d, "red") ? choose(d, "red") : null);
        Seat opp = new Seat(cast("Lightning Bolt"), target("Grizzly Bears")).end(2);
        play("qa-cards-mother.state", false, you, opp);
        for (JsonObject d : qs(you, null, null)) System.out.println("  asked: " + MechanicsQaTests.line(d, null).split("\n")[0]);
        JsonObject end = fin(you);
        check(count(end, "You", "battlefield", "Grizzly Bears") == 1, "Grizzly Bears survived");
        check(names(end, "Opponent", "graveyard").contains("Lightning Bolt"), "the Bolt was cast (and fizzled)");
        check((you.received().toString() + opp.received().toString()).contains("Lightning Bolt: its targets are no longer legal"), "the table was told the Bolt did nothing");
    }

    /** Heroic Intervention in response to the opponent's Wrath of God: your creatures survive, theirs die. */
    static void heroic() throws Exception {
        Seat you = new Seat(castOn(1, "Heroic Intervention", false)).end(2);
        Seat opp = new Seat(cast("Wrath of God")).end(2);
        play("qa-cards-heroic.state", false, you, opp);
        JsonObject end = fin(you);
        check(creatures(end, "You") == 2, "Grizzly Bears and Centaur Courser survived: " + names(end, "You", "battlefield"));
        check(names(end, "Opponent", "graveyard").contains("Hill Giant"), "Hill Giant died");
    }

    /**
     * Teferi's Protection in response to Lava Axe: life unchanged, protection from everything (the Axe fizzles), your
     * permanents phase out until your next untap; Teferi's Protection exiles itself.
     */
    static void teferi() throws Exception {
        Seat you = new Seat(castOn(1, "Teferi's Protection", false)).end(3);
        Seat opp = new Seat(cast("Lava Axe"), target("You")).end(3);
        play("qa-cards-teferi.state", false, you, opp);
        JsonObject during = null;   // any turn-1 state (either seat) after Teferi's Protection resolved
        List<JsonObject> msgs = new ArrayList<>();
        synchronized (you.received()) { msgs.addAll(you.received()); }
        synchronized (opp.received()) { msgs.addAll(opp.received()); }
        for (JsonObject d : msgs)
            if (during == null && d.has("state") && d.get("state").isJsonObject() && d.getAsJsonObject("state").has("turn") && turn(d) == 1
                    && names(d, "You", "exile").contains("Teferi's Protection")) during = d;
        check(during != null, "a state after Teferi's Protection resolved");
        System.out.println("  during: You bf=" + names(during, "You", "battlefield") + " life=" + life(during, "You"));
        check(names(during, "You", "battlefield").isEmpty(), "your permanents phased out");
        JsonObject end = fin(you);
        check(life(end, "You") == 40, "no damage: " + life(end, "You"));
        check(count(end, "You", "battlefield", "Grizzly Bears") == 1 && count(end, "You", "battlefield", "Plains") == 3, "they phased back in on your turn: " + names(end, "You", "battlefield"));
        check(names(end, "You", "exile").contains("Teferi's Protection"), "Teferi's Protection exiled itself");
    }

    /**
     * Rhystic Study, Esper Sentinel, Mystic Remora, Smothering Tithe (yours). The opponent (5 Islands) casts Divination:
     * pays Rhystic's {1}, declines Sentinel's {1} and Remora's {4}, can't pay Tithe's {2} for its 2 draws; then Opt (1 Island
     * left: pays nothing; Sentinel only triggers on the first noncreature spell). You draw 1 + 1 + 1 + 1 = 4 and get 3 Treasures.
     */
    static void taxers() throws Exception {
        Seat you = new Seat().end(2);
        Seat opp = new Seat(cast("Divination"), cast("Opt")).end(2);
        opp.brain(d -> {
            if (!is(d, "payMana") || ScriptPolicy.str(d, "prompt").startsWith("Divination") || ScriptPolicy.str(d, "prompt").startsWith("Opt")) return null;
            if (MechanicsQaTests.src(d).contains("Rhystic")) return button(d, "ok");   // Auto: pay {1}
            return button(d, "cancel");                                               // don't pay
        });
        play("qa-cards-taxers.state", false, you, opp);
        for (JsonObject d : qs(opp, null, null)) System.out.println("  opp asked: " + MechanicsQaTests.line(d, null).split("\n")[0]);
        for (JsonObject d : qs(you, null, null)) System.out.println("  you asked: " + MechanicsQaTests.line(d, null).split("\n")[0]);
        JsonObject t1end = null;
        for (JsonObject d : CastableTests.decisions(opp)) if (d.has("state") && turn(d) == 1) t1end = d;
        for (JsonObject d : CastableTests.decisions(you)) if (d.has("state") && turn(d) == 1) t1end = d;
        JsonObject end = fin(you);
        System.out.println("  You hand " + handSize(end, "You") + ", Treasures " + count(end, "You", "battlefield", "Treasure") + ", Opponent hand " + handSize(end, "Opponent"));
        check(names(end, "Opponent", "graveyard").containsAll(List.of("Divination", "Opt")), "both spells resolved");
        check(count(end, "You", "battlefield", "Treasure") == 3, "Smothering Tithe: 3 Treasures (Divination's 2 + Opt's 1 unpaid draws): " + count(end, "You", "battlefield", "Treasure"));
        check(handSize(end, "You") == 4, "You drew 4 (Sentinel, Remora, Rhystic on Opt, Remora on Opt): " + handSize(end, "You"));
    }

    /** Eternal Witness (Lightning Bolt back), Reanimate (the opponent's Serra Angel, lose 5), Animate Dead (Shivan Dragon 4/5). */
    static void recursion() throws Exception {
        Seat you = new Seat(cast("Eternal Witness"), any("Lightning Bolt"), cast("Reanimate"), target("Serra Angel"), cast("Animate Dead"), any("Shivan Dragon")).end(2);
        play("qa-cards-recursion.state", false, you, oppIdle());
        for (JsonObject d : qs(you, null, null)) if (!is(d, "payMana")) System.out.println("  asked: " + MechanicsQaTests.line(d, null).split("\n")[0]);
        JsonObject end = fin(you);
        check(LiveTests.hand(end, "You").contains("Lightning Bolt"), "Eternal Witness returned Lightning Bolt");
        check(count(end, "You", "battlefield", "Serra Angel") == 1, "Reanimate: Serra Angel under your control");
        check(life(end, "You") == 35, "Reanimate: lose 5 (its mana value): " + life(end, "You"));
        JsonObject shivan = card(end, "You", "battlefield", "Shivan Dragon");
        check(shivan != null && shivan.get("power").getAsInt() == 4, "Animate Dead: Shivan Dragon 4/5: " + (shivan == null ? null : shivan.get("power")));
    }

    /** The One Ring: cast (protection from everything until your next turn), tap: burden counter, draw 1; upkeep: lose 1. */
    static void oneRing() throws Exception {
        Seat you = new Seat(cast("The One Ring"), prio("Activate The One Ring")).end(4);
        Seat opp = new Seat(castOn(2, "Lava Axe", true), "{`kind`:`target`,`pick`:`You`}").end(4);
        play("qa-cards-ring.state", false, you, opp);
        for (JsonObject d : qs(you, null, null)) if (!is(d, "payMana")) System.out.println("  asked: " + MechanicsQaTests.line(d, null).split("\n")[0]);
        List<JsonObject> axe = qs(opp, "target", "Lava Axe");
        System.out.println("  Lava Axe targets: " + (axe.isEmpty() ? "(no target question)" : labels(axe.get(0))));
        check(axe.isEmpty() || !labels(axe.get(0)).contains("You"), "the opponent can't target You (protection from everything)");
        JsonObject end = fin(you);
        JsonObject ring = card(end, "You", "battlefield", "The One Ring");
        System.out.println("  ring=" + ring + " life=" + life(end, "You") + " hand=" + LiveTests.hand(end, "You"));
        check(ring != null && ring.has("counters") && ring.get("counters").toString().contains("1"), "a burden counter");
        check(life(end, "You") == 39, "upkeep of turn 3: lose 1 per burden counter: " + life(end, "You"));
        check(handSize(end, "You") == 2, "drew 1 from the Ring + turn 3's draw: " + handSize(end, "You"));
    }

    /** Fellwar Stone, the only source, with an opponent who has only Swamps: Duress {B} is affordable and resolves. */
    static void fellwar() throws Exception {
        Seat you = new Seat(cast("Duress"), target("Opponent")).end(2);
        play("qa-cards-fellwar.state", false, you, oppIdle());
        JsonObject first = prioAt(you, 1, "MAIN1", 0);
        System.out.println("  Duress: " + desc(castOpt(first, "Duress")) + "; Fellwar produces " + card(first, "You", "battlefield", "Fellwar Stone").get("produces"));
        check(affordable(castOpt(first, "Duress")), "Duress is affordable through Fellwar Stone");
        JsonObject stone = card(first, "You", "battlefield", "Fellwar Stone");
        check(stone != null && String.valueOf(stone.get("produces")).equals("[\"B\"]"), "Fellwar Stone shows the {B} it can make (ViewJson.produces)");
        JsonObject end = fin(you);
        check(names(end, "You", "graveyard").contains("Duress") && tapped(end, "You", "Fellwar Stone", true) == 1, "Duress resolved, paid by Fellwar Stone");
    }

    // ------------------------------------------------------------------ probe

    /** QA_PROBE = a JSON file {"state":..,"commander":bool,"you":[intents],"opp":[intents]}: dump everything. */
    static void probe() throws Exception {
        JsonObject spec = JsonParser.parseString(Files.readString(Path.of(System.getenv("QA_PROBE")))).getAsJsonObject();
        List<String> yi = new ArrayList<>(), oi = new ArrayList<>();
        for (JsonElement e : spec.getAsJsonArray("you")) yi.add(e.toString());
        if (spec.has("opp")) for (JsonElement e : spec.getAsJsonArray("opp")) oi.add(e.toString());
        Seat you = new Seat(yi.toArray(new String[0])).end(spec.has("end") ? spec.get("end").getAsInt() : 3);
        Seat opp = new Seat(oi.toArray(new String[0])).end(spec.has("end") ? spec.get("end").getAsInt() : 3);
        DUMP = true;
        play(spec.get("state").getAsString(), spec.has("commander") && spec.get("commander").getAsBoolean(), you, opp);
    }
}
