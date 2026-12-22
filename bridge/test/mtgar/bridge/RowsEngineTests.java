package mtgar.bridge;

import static mtgar.bridge.BoardsQaTests.*;
import static mtgar.bridge.LiveTests.check;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import forge.StaticData;
import forge.card.CardRules;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.trigger.Trigger;
import forge.game.zone.ZoneType;

/**
 * 0.3.3 checklist rows: engine patches and card scripts. Each entry of TESTS: name, "always" or "named" (runs only when named).
 * The packed card files a test run reads don't have engine/patches' scripts, so patched() puts them in place for one test.
 *   rowsVoteOnce        D50   Truth or Consequences: draw for the truth votes, one random opponent takes 3 per consequences vote, once
 *   rowsUntapX          NC-2  Dyfed's -X asks for X targets and untaps them, no others
 *   rowsEndlessTargets        a client that answers a question wrongly over and over: the time limit still ends the game, and the end arrives
 *   rowsTargetMarks           a target question says what is chosen already: cards, players, a face-down card, and after a reconnect
 *   rowsUnpaidTarget    B17   an extra cost not paid asks for no extra target (Hulk's Thunderclap, Probe, Unstable Footing); paid, it does
 *   rowsAiUnpaidTarget  B17   the AI casts Hulk's Thunderclap, Probe and Mind Spiral without the extra cost or gift, and Probe with it
 *   rowsRevealOnce      D56 D57  "each player reveals": you see every card once, yours too, whoever does it
 *   rowsDrawChain       A2    a chain of triggers that empties a library ends by itself; one that puts the cards back is still a draw
 *   rowsGraveOrder      A49   the order of cards going to the graveyard is asked only when a card in your deck reads it
 *   rowsStyleWords      AI-2  the AI styles claim no longer thinking
 *   rowsAiCastsKardur   A17   the AI casts a creature whose enter trigger is an effect; one whose trigger would hurt itself it still holds
 *   rowsAiLeftOut       D62   a creature that can't attack the player the AI chose attacks somebody else; one that would only die doesn't
 *   rowsAllySweep             a Team battle AI's damage sweep, -X/-X sweep and Ugin count your creatures too; without teams nothing changes
 *   rowsBand            A51 D20  you can attack as a band: blocked together, you share out the blocker's damage; the defender sees it; no question without banding
 *   rowsEquipOnce       G-1   Shredder's Armor can be equipped once a turn and shows no script code; a normal equip still works twice
 *   rowsCardWords       G-10 G-11  prompts of new cards name the right kind of target, with whole words
 *   rowsNoExtraChoice   G-20 G-21 G-22  what a card orders can't be declined, and "target opponent" can't be you
 *   rowsTargetOpponent        eight cards that say "target opponent" offer neither you nor your ally in a Team battle
 *   rowsAiTapsEnemies         the AI casts a creature that taps your creatures when it enters, not one that taps mostly its own
 *   rowsAllyLives             an AI ally's damage to every player doesn't kill you or the team (Archenemy: your own life; Team battle: shared)
 *   rowsEachPlayer            the AI doesn't kill itself or its team with what hits each player (life loss, X damage, draws, an enter trigger)
 *   rowsDoubleStrike          the AI's damage from a double-strike blocker with Furnace of Rath, Obosh or Lashknife Barrier: each strike once
 *   rowsAiOutOfTime     AI-1  out of time, the AI plays what was compared best, never a play its own guard turns down or one without its targets
 *   rowsAiTapsMost            of several opponents the AI taps the one with the most to tap; the trigger check with four players and in a Team battle
 *   rowsHandPlayed      B18   Afterlife from the Loam and Jaws of Defeat do what they say
 *   rowsTypeOrder       D89 D90  Blood Moon applies to what Song of the Dryads makes a land, in either order; unrelated effects go by age
 *   rowsSimIds          NC-1c simulated copies of a game have no repeated trigger ids and leave the real game's alone
 *   rowsMiracleBeside   CA-12 (named) 30 miracles with two other games running beside each
 */
final class RowsEngineTests {
    private RowsEngineTests() {}

    static final String[][] TESTS = {
        { "rowsVoteOnce", "always" },
        { "rowsUntapX", "always" },
        { "rowsEndlessTargets", "always" },
        { "rowsTargetMarks", "always" },
        { "rowsUnpaidTarget", "always" },
        { "rowsAiUnpaidTarget", "always" },
        { "rowsRevealOnce", "always" },
        { "rowsDrawChain", "always" },
        { "rowsGraveOrder", "always" },
        { "rowsStyleWords", "always" },
        { "rowsAiCastsKardur", "always" },
        { "rowsAiLeftOut", "always" },
        { "rowsAllySweep", "always" },
        { "rowsAllyLives", "always" },
        { "rowsBand", "always" },
        { "rowsHandPlayed", "always" },
        { "rowsEquipOnce", "always" },
        { "rowsCardWords", "always" },
        { "rowsNoExtraChoice", "always" },
        { "rowsTargetOpponent", "always" },
        { "rowsAiTapsEnemies", "always" },
        { "rowsAiTapsMost", "always" },
        { "rowsEachPlayer", "always" },
        { "rowsDoubleStrike", "always" },
        { "rowsAiOutOfTime", "always" },
        { "rowsTypeOrder", "always" },
        { "rowsSimIds", "always" },
        { "rowsMiracleBeside", "named" },
    };

    static void run(String name) throws Exception {
        stuck = null;
        broken = null;
        try { runOne(name); }
        catch (Exception | Error e) {   // the test's own error first, the bot's beside it
            AssertionError bot = botError();
            if (bot != null) e.addSuppressed(bot);
            throw e;
        }
        AssertionError bot = botError();
        if (bot != null) throw bot;
    }

    private static AssertionError botError() {
        String s = stuck;
        if (s != null) return new AssertionError("a bot was asked the same question more than " + SAME_QUESTION + " times in one turn: " + s);
        Throwable b = broken;
        return b == null ? null : new AssertionError("a bot failed: " + b, b);
    }

    private static void runOne(String name) throws Exception {
        switch (name) {
            case "rowsVoteOnce" -> voteOnce();
            case "rowsUntapX" -> untapX();
            case "rowsEndlessTargets" -> endlessTargets();
            case "rowsTargetMarks" -> targetMarks();
            case "rowsUnpaidTarget" -> unpaidTarget();
            case "rowsAiUnpaidTarget" -> aiUnpaidTarget();
            case "rowsRevealOnce" -> revealOnce();
            case "rowsDrawChain" -> drawChain();
            case "rowsGraveOrder" -> graveOrder();
            case "rowsStyleWords" -> styleWords();
            case "rowsAiCastsKardur" -> aiCastsKardur();
            case "rowsAiLeftOut" -> aiLeftOut();
            case "rowsAllySweep" -> allySweep();
            case "rowsBand" -> band();
            case "rowsHandPlayed" -> handPlayed();
            case "rowsEquipOnce" -> equipOnce();
            case "rowsCardWords" -> cardWords();
            case "rowsNoExtraChoice" -> noExtraChoice();
            case "rowsTargetOpponent" -> targetOpponent();
            case "rowsAiTapsEnemies" -> aiTapsEnemies();
            case "rowsAllyLives" -> allyLives();
            case "rowsEachPlayer" -> eachPlayer();
            case "rowsDoubleStrike" -> doubleStrike();
            case "rowsAiOutOfTime" -> aiOutOfTime();
            case "rowsAiTapsMost" -> aiTapsMost();
            case "rowsTypeOrder" -> typeOrder();
            case "rowsSimIds" -> simIds();
            case "rowsMiracleBeside" -> miracleBeside();
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }

    // ------------------------------------------------------------------ helpers

    interface Body { void run() throws Exception; }

    /** Plays one board of a test. What fails goes into bad, so the boards after it are played too; the test ends with check(bad.isEmpty(), ...). */
    private static void each(List<String> bad, String what, Body board) {
        try { board.run(); }
        catch (Exception | Error e) {
            System.out.println("  WRONG, " + what + ": " + e);
            if (!(e instanceof AssertionError)) e.printStackTrace(System.out);
            bad.add(what + ": " + e.getMessage());
        }
    }

    /** What a target question asks for: the line under the card's text ("Select target creature"). The text itself names every target of the spell. */
    private static String targetLine(String prompt) {
        int i = prompt.indexOf("\n\n");
        return (i < 0 ? prompt : prompt.substring(i + 2)).split("\n")[0].replaceAll(" \\[.*", "").trim();
    }

    /** The target questions this player got, in order. */
    private static List<String> targetLines(Doer b) {
        List<String> l = new ArrayList<>();
        for (String s : b.asked) if (s.startsWith("target: ")) l.add(targetLine(s.substring("target: ".length())));
        return l;
    }

    /** How many of these counters ("+1/+1", "Tide": the names the page gets) that player's card has. */
    private static int counters(JsonObject state, String who, String card, String kind) {
        for (JsonElement e : player(state, who).getAsJsonArray("battlefield")) {
            JsonObject c = e.getAsJsonObject();
            if (card.equals(ScriptPolicy.str(c, "name")) && c.has("counters") && c.getAsJsonObject("counters").has(kind)) return c.getAsJsonObject("counters").get(kind).getAsInt();
        }
        return 0;
    }

    private static void setScript(CardRules rules, List<String> script) throws Exception {
        Method m = CardRules.class.getDeclaredMethod("reinitializeFromRules", CardRules.class);
        m.setAccessible(true);
        m.invoke(rules, CardRules.fromScript(script));
    }

    private static CardRules rulesOf(String name) {
        CardRules r = StaticData.instance().getCommonCards().getRules(name, true);
        if (r == null) r = StaticData.instance().getVariantCards().getRules(name, true);   // a Vanguard card
        check(r != null && name.equals(r.getName()), "Forge knows " + name);
        return r;
    }

    /** Runs body with this tree's patched scripts ("t/truth_or_consequences") in place of the packed ones. ROWS_UNPATCHED=1: without. */
    static void patched(Body body, String... files) throws Exception {
        Map<CardRules, CardRules> before = new HashMap<>();
        Method keep = CardRules.class.getDeclaredMethod("reinitializeFromRules", CardRules.class);
        keep.setAccessible(true);
        try {
            if (System.getenv("ROWS_UNPATCHED") == null) for (String f : files) {
                Path p = LiveTests.bridge.toAbsolutePath().resolveSibling("engine/patches/forge-gui/res/cardsfolder/" + f + ".txt");
                List<String> script = Files.readAllLines(p);
                CardRules live = rulesOf(script.get(0).substring("Name:".length()).trim());
                before.put(live, packedCopy(live));
                setScript(live, script);
            }
            body.run();
        } finally {
            for (Map.Entry<CardRules, CardRules> e : before.entrySet()) keep.invoke(e.getKey(), e.getValue());
        }
    }

    /** A second CardRules holding what this one holds now. */
    private static CardRules packedCopy(CardRules live) throws Exception {
        CardRules copy = CardRules.fromScript(List.of("Name:" + live.getName(), "Types:Artifact", "Oracle:"));
        Method m = CardRules.class.getDeclaredMethod("reinitializeFromRules", CardRules.class);
        m.setAccessible(true);
        m.invoke(copy, live);
        return copy;
    }

    private static List<String> board(int active, String... lines) {
        List<String> l = new ArrayList<>(List.of("turn=2", "activeplayer=p" + active, "activephase=MAIN1", "removesummoningsickness=true"));
        for (int i = 0; i < 4; i++) {
            String lib = "p" + i + "library=";
            if (Arrays.stream(lines).noneMatch(s -> s.startsWith(lib))) l.add(lib + LIB);
        }
        l.addAll(List.of(lines));
        return l;
    }

    private static List<String> duelBoard(int active, String... lines) {
        List<String> l = board(active, lines);
        l.removeIf(s -> s.startsWith("p2") || s.startsWith("p3"));
        return l;
    }

    private static String prompt(JsonObject d) { return ScriptPolicy.str(d, "prompt"); }

    private static String labels(JsonObject d) {
        StringBuilder b = new StringBuilder();
        for (JsonElement e : d.getAsJsonArray("options")) b.append(ScriptPolicy.str(e.getAsJsonObject(), "label")).append(" | ");
        return b.toString();
    }

    private static int life(Bot b, String who) { return player(b.lastState, who).get("life").getAsInt(); }
    private static int hand(JsonObject state, String who) { return player(state, who).getAsJsonArray("hand").size(); }

    private static int tapped(JsonObject state, String who, String card) {
        int n = 0;
        for (JsonElement e : player(state, who).getAsJsonArray("battlefield")) {
            JsonObject c = e.getAsJsonObject();
            if (card.equals(ScriptPolicy.str(c, "name")) && c.has("tapped") && c.get("tapped").getAsBoolean()) n++;
        }
        return n;
    }

    /** What a bot's own code threw first: it concedes, and the test fails with it (run), even when its checks would pass. */
    private static volatile Throwable broken;
    private static void botFailed(String where, Throwable e) {
        System.out.println("  BOT FAILED" + where + ": " + e);
        e.printStackTrace(System.out);
        if (broken == null) broken = e;
    }
    /** The question a bot answered over and over: the test fails with it (run) instead of hanging. */
    private static volatile String stuck;
    private static final int SAME_QUESTION = 40;

    /** A bot whose brain fails concedes: otherwise its client thread dies and the game waits for it for ever. */
    private static class SafeBot extends Bot {
        /** Questions of this turn (not priority or payments), and how often each came. */
        private final Map<String, Integer> same = new HashMap<>();
        private int sameTurn = -1;
        private boolean tooOften(JsonObject d) {
            if (is(d, "priority") || is(d, "payMana")) return false;
            if (turn(d) != sameTurn) { sameTurn = turn(d); same.clear(); }
            String q = ScriptPolicy.str(d, "kind") + ": " + prompt(d) + " [" + labels(d) + "]";
            if (same.merge(q, 1, Integer::sum) <= SAME_QUESTION) return false;
            if (stuck == null) System.out.println("  BOT STUCK, asked more than " + SAME_QUESTION + " times in one turn: " + q);
            stuck = q;
            return true;
        }
        SafeBot(java.util.function.Function<JsonObject, JsonObject> f) {
            super(d -> {
                try { return f.apply(d); }
                catch (Throwable e) { botFailed("", e); return concede(); }
            });
        }
        /** Every message, before it is answered. */
        void saw(JsonObject m) { }
        int endTurn = 2;
        /** What this seat sees when turn endTurn (2) ends. Taken from the game: updates to a client are bundled, so the last one can be too old. */
        final JsonObject[] end = { null };
        /** Every attack: turn, attacking player, creature, whom it attacks. */
        final List<String[]> attacks = java.util.Collections.synchronizedList(new ArrayList<>());
        private boolean watching;
        private void watch() {
            Decider d = server == null ? null : Decider.forChannel(server);
            if (watching || d == null || d.game() == null || d.player() == null) return;
            watching = true;
            Game g = d.game();
            forge.game.player.Player me = d.player();
            g.subscribeToEvents(new Object() {
                @com.google.common.eventbus.Subscribe
                public void on(forge.game.event.GameEvent e) {
                    int turn = g.getPhaseHandler().getTurn();
                    if (e instanceof forge.game.event.GameEventTurnEnded && turn == endTurn) end[0] = ViewJson.view(g, me);
                    if (e instanceof forge.game.event.GameEventAttackersDeclared a) a.attackersMap().entries().forEach(x ->
                            attacks.add(new String[] { "" + turn, a.player().getName(), x.getValue().getName(), String.valueOf(x.getKey()) }));
                }
            });
        }
        @Override
        public synchronized JsonObject onMessage(JsonObject m) {
            if ("decision".equals(ScriptPolicy.str(m, "type"))) watch();
            try { saw(m); } catch (Throwable e) { botFailed(" (watching)", e); }
            if ("decision".equals(ScriptPolicy.str(m, "type")) && tooOften(m)) return concede();
            return super.onMessage(m);
        }
    }

    /**
     * Casts / activates the options in order, each at an empty-stack priority, and concedes at the next question of a later turn.
     */
    private static class Doer extends SafeBot {
        final List<String> asked;
        /** The labels of the options taken in order. */
        final List<String> chose = new ArrayList<>();
        final int[] step;
        private Doer(java.util.function.Function<JsonObject, JsonObject> f, List<String> asked, int[] step) { super(f); this.asked = asked; this.step = step; }
        /** The same bot, for a subclass that also watches. */
        Doer(Doer other) { this(other.brain, other.asked, other.step); }
        static Doer of(java.util.function.Function<JsonObject, JsonObject> other, String... todo) {
            List<String> asked = new ArrayList<>();
            int[] step = { 0 };
            Doer[] self = { null };
            return self[0] = new Doer(d -> {
                if (is(d, "priority") && stackEmpty(d)) {
                    if (step[0] < todo.length) {
                        int o = opt(d, todo[step[0]]);
                        if (o < 0) { asked.add("NOT OFFERED " + todo[step[0]] + ": " + labels(d)); self[0].end[0] = d.getAsJsonObject("state"); return concede(); }
                        step[0]++;
                        for (JsonElement e : d.getAsJsonArray("options")) if (e.getAsJsonObject().get("id").getAsInt() == o) self[0].chose.add(ScriptPolicy.str(e.getAsJsonObject(), "label"));
                        return pick(d, o);
                    }
                    return turn(d) > 2 ? concede() : null;
                }
                if (!is(d, "priority") && !is(d, "payMana")) asked.add(ScriptPolicy.str(d, "kind") + ": " + prompt(d) + " [" + labels(d) + "]");
                return is(d, "priority") || is(d, "payMana") ? null : other.apply(d);
            }, asked, step);
        }
        boolean wasAsked(String part) { return asked.stream().anyMatch(s -> s.toLowerCase().contains(part.toLowerCase())); }
    }

    // ------------------------------------------------------------------ D50, NC-2, B17: card scripts

    static void voteOnce() throws Exception {
        patched(() -> {
            List<String> votes = java.util.Collections.synchronizedList(new ArrayList<>());
            // the question is "...: Your vote?" (it was "... Vote:"); a bot that doesn't know it as a vote takes the first option, Truth
            java.util.function.BiFunction<JsonObject, String, JsonObject> vote = (d, what) -> {
                if (!prompt(d).toLowerCase().contains("vote") || opt(d, "Consequences: " + what) < 0) return null;
                votes.add(what);
                return pick(d, opt(d, "Consequences: " + what));
            };
            java.util.function.Function<JsonObject, JsonObject> truth = d -> vote.apply(d, "Truth");
            Doer you = Doer.of(truth, "Cast Truth or Consequences");
            Bot bob = new SafeBot(d -> vote.apply(d, "Consequences"));
            play(board(0, "p0life=20", "p1life=20", "p2life=20", "p3life=20", "p0hand=Truth or Consequences", "p0battlefield=Island;Island;Mountain;Mountain"),
                    60, new S("You", you), new S("Alice", new SafeBot(truth)), new S("Bob", bob), new S("Carol", new SafeBot(truth)));
            System.out.println("  asked: " + you.asked);
            JsonObject end = you.end[0];
            int lost = 0, hit = 0;
            for (String p : List.of("Alice", "Bob", "Carol")) { int l = 20 - player(end, p).get("life").getAsInt(); lost += l; if (l > 0) hit++; }
            System.out.println("  votes: " + votes + ", cards drawn " + hand(end, "You") + ", damage " + lost + " to " + hit);
            check(votes.equals(List.of("Truth", "Truth", "Consequences", "Truth")), "every bot knew the question as a vote: " + votes);
            check(hand(end, "You") == 3, "three truth votes: three cards drawn: " + hand(end, "You"));
            check(lost == 3 && hit == 1, "one consequences vote: 3 damage to one opponent, not " + lost + " to " + hit);
            check(!you.wasAsked("Truth Consequences"), "the truth button says only Truth: " + you.asked);
        }, "t/truth_or_consequences");
    }

    static void untapX() throws Exception {
        patched(() -> {
            Set<Integer> rings = new HashSet<>();
            Doer you = Doer.of(d -> {
                if (is(d, "number")) { int two = opt(d, "2"); return two >= 0 ? pick(d, two) : number(d, 2); }
                if (!is(d, "target")) return null;   // "Untap X target artifacts" once got a number as its answer, forever
                System.out.println("  target question: " + prompt(d).replace('\n', ' ') + " " + d.getAsJsonArray("options"));
                for (JsonElement e : d.getAsJsonArray("options")) {
                    JsonObject o = e.getAsJsonObject();
                    if (o.has("card") && ScriptPolicy.str(o, "label").contains("Sol Ring") && rings.size() < 2 && rings.add(o.getAsJsonObject("card").get("id").getAsInt()))
                        return pick(d, o.get("id").getAsInt());
                }
                return okButton(d) >= 0 ? pick(d, okButton(d)) : null;
            }, "Untap X");
            play(duelBoard(0, "p0life=20", "p1life=20", "p0battlefield=Dyfed, the Guiding Hand|Counters:LOYALTY=4;" + many("Sol Ring|Tapped", 3), "p1battlefield=Mountain"),
                    60, new S("You", you), new S("Opponent", null));
            System.out.println("  asked: " + you.asked);
            check(count(you.end[0], "You", "battlefield", "Sol Ring") == 3, "the board is there");
            int left = tapped(you.end[0], "You", "Sol Ring");
            check(rings.size() == 2, "asked for two different targets: " + rings);
            check(left == 1, "-2 untapped two of the three artifacts; still tapped: " + left);
        }, "d/dyfed_the_guiding_hand");
    }

    /**
     * The first bot of untapX answered "Untap X target artifacts" with a number, was refused and asked again, forever. The open question held the seat's lock (Decider.send), so the
     * end of the game never arrived after the time limit. The limit here is 5 s, plus the 60 s LiveGame gives the game's thread; the
     * test stops the bot after 90 s, so it fails and never hangs.
     */
    static void endlessTargets() throws Exception {
        patched(() -> {
            java.util.concurrent.atomic.AtomicBoolean stop = new java.util.concurrent.atomic.AtomicBoolean();
            AtomicInteger asked = new AtomicInteger();
            Bot you = new Bot(d -> {   // no SafeBot: that one gives up by itself
                if (stop.get()) return concede();
                if (is(d, "priority")) return opt(d, "Untap X") >= 0 ? pick(d, opt(d, "Untap X")) : null;
                if (is(d, "target")) { asked.incrementAndGet(); return number(d, 2); }   // no such answer: the same question comes again
                if (is(d, "number")) { int two = opt(d, "2"); return two >= 0 ? pick(d, two) : number(d, 2); }
                return null;
            });
            you.measureEvery = 1000;
            JsonObject[] result = { null };
            Throwable[] failed = { null };
            long t0 = System.currentTimeMillis();
            Thread game = new Thread(() -> {
                try {
                    result[0] = play(duelBoard(0, "p0life=20", "p1life=20", "p0battlefield=Dyfed, the Guiding Hand|Counters:LOYALTY=4;" + many("Sol Ring|Tapped", 3), "p1battlefield=Mountain"),
                            5, new S("You", you), new S("Opponent", null));
                } catch (Throwable x) { failed[0] = x; }
            }, "endless-targets");
            game.setDaemon(true);
            game.start();
            boolean ended;
            try {
                game.join(90_000);
                ended = !game.isAlive();
                for (int i = 0; ended && you.gameOver == null && i < 50; i++) Thread.sleep(100);
            } finally { stop.set(true); }
            long ms = System.currentTimeMillis() - t0;
            boolean told = you.gameOver != null;
            System.out.println("  asked for a target " + asked + " times; game ended " + ended + ", the end arrived " + told + ", after " + ms + " ms");
            if (!ended) game.join(20_000);   // the bot gives up now: nothing of this game stays behind for the next test
            if (failed[0] != null) throw new AssertionError("the game failed", failed[0]);
            check(asked.get() > 100, "the bot went round in circles: " + asked);
            check(ended, "the game ended by its time limit, not only when the bot gave up after " + ms + " ms");
            check(told, "the player was told that the game is over");
            check(result[0].has("timedOut"), "ended by the time limit: " + result[0].get("timedOut"));
        }, "d/dyfed_the_guiding_hand");
    }

    /** What a target question says is chosen: "marked [options with selected] targeted [the list]", without the ids. */
    private static String chosenSoFar(JsonObject d) {
        if (!d.has("targeted")) return "NO LIST";
        List<String> marked = new ArrayList<>(), listed = new ArrayList<>();
        for (JsonElement e : d.getAsJsonArray("options")) if (e.getAsJsonObject().has("selected")) marked.add(ScriptPolicy.str(e.getAsJsonObject(), "label"));
        for (JsonElement e : d.getAsJsonArray("targeted")) {
            JsonObject t = e.getAsJsonObject();
            listed.add(ScriptPolicy.str(t, "label"));
            if (t.has("card") ? !ScriptPolicy.str(t, "label").contains("#" + t.get("card").getAsInt() + ")") : !t.has("player")) listed.add("WRONG " + t);
        }
        return ("marked " + marked + " targeted " + listed).replaceAll(", #\\d+", "");
    }

    /** Chooses these targets one after the other (part of the label) and notes before each what the question says is chosen. */
    private static java.util.function.Function<JsonObject, JsonObject> aims(List<String> notes, List<JsonObject> questions, String... targets) {
        return d -> {
            if (is(d, "number")) { int two = opt(d, "2"); return two >= 0 ? pick(d, two) : number(d, 2); }
            if (!is(d, "target")) return null;
            int n = notes.size();
            notes.add(chosenSoFar(d));
            questions.add(d);
            if (n >= targets.length) return null;
            int o = opt(d, targets[n]);
            if (o < 0) { notes.add("NOT OFFERED " + targets[n] + ": " + labels(d)); return concede(); }
            return pick(d, o);
        };
    }

    static void targetMarks() throws Exception {
        List<String> bad = new ArrayList<>();
        String none = "marked [] targeted []", rings = "p0battlefield=Dyfed, the Guiding Hand|Counters:LOYALTY=4;" + many("Sol Ring|Tapped", 3);
        patched(() -> {
            // a chosen Sol Ring is no option any more, the list names it
            List<String> notes = new ArrayList<>();
            List<JsonObject> asked = new ArrayList<>();
            play(duelBoard(0, "p0life=20", "p1life=20", rings, "p1battlefield=Mountain"), 60, new S("You", Doer.of(aims(notes, asked, "Sol Ring", "Sol Ring"), "Untap X")), new S("Opponent", null));
            same(bad, "two of three Sol Rings", notes, none, "marked [] targeted [Sol Ring (You)]");
            // the connection is lost with one chosen: the question comes again with the list
            JsonObject[] got = lostWhileAiming(duelBoard(0, "p0life=20", "p1life=20", rings, "p1battlefield=Mountain"), "Untap X", "Sol Ring", "Sol Ring");
            String before = got[0] == null ? "never asked" : chosenSoFar(got[0]), after = got[1] == null ? "not asked again" : chosenSoFar(got[1]);
            same(bad, "before and after the connection was lost", List.of(before, after), "marked [] targeted [Sol Ring (You)]", "marked [] targeted [Sol Ring (You)]");
            if (got[0] != null && got[1] != null && (!got[0].get("seq").equals(got[1].get("seq")) || !got[0].get("targeted").equals(got[1].get("targeted")) || !got[0].get("options").equals(got[1].get("options"))))
                bad.add("the question that came again is another one");
        }, "d/dyfed_the_guiding_hand");
        // the same with a player, and then the chosen player is clicked: taken back, as the question said
        JsonObject[] lost = lostWhileAiming(duelBoard(0, "p0life=20", "p1life=20", "p0hand=Scheming Symmetry", "p0battlefield=Swamp"), "Cast Scheming Symmetry", "Opponent", "Opponent");
        List<String> three = new ArrayList<>();
        for (JsonObject d : lost) three.add(d == null ? "no question" : is(d, "target") ? chosenSoFar(d) : ScriptPolicy.str(d, "kind"));
        same(bad, "a player chosen, connection lost, clicked again", three, "marked [Opponent] targeted [Opponent]", "marked [Opponent] targeted [Opponent]", none);
        // up to two targets, one chosen
        List<String> upTo = new ArrayList<>();
        play(duelBoard(0, "p0life=20", "p1life=20", "p0hand=Repel the Darkness", "p0battlefield=Plains;Plains;Plains", "p1battlefield=Hill Giant;Craw Wurm;Grizzly Bears"), 60,
                new S("You", Doer.of(aims(upTo, new ArrayList<>(), "Hill Giant", "OK"), "Cast Repel the Darkness")), new S("Opponent", null));
        same(bad, "up to two targets", upTo, none, "marked [] targeted [Hill Giant (Opponent)]");
        // one card for all three targets of a spell: each question is about its own target, so nothing is chosen in it yet
        List<String> seeds = new ArrayList<>();
        play(duelBoard(0, "p0life=20", "p1life=20", "p0hand=Seeds of Strength", "p0battlefield=Forest;Plains;Grizzly Bears", "p1battlefield=Hill Giant"), 60,
                new S("You", Doer.of(aims(seeds, new ArrayList<>(), "Grizzly Bears", "Grizzly Bears", "Grizzly Bears"), "Cast Seeds of Strength")), new S("Opponent", null));
        same(bad, "one card for three targets", seeds, none, none, none);
        // players: chosen, taken back, chosen again
        List<String> notes = new ArrayList<>();
        play(board(0, "p0life=20", "p1life=20", "p2life=20", "p3life=20", "p0hand=Scheming Symmetry", "p0battlefield=Swamp"), 60,
                new S("You", Doer.of(aims(notes, new ArrayList<>(), "Alice", "Alice", "Alice", "Bob"), "Cast Scheming Symmetry")), new S("Alice", new SafeBot(d -> null)), new S("Bob", new SafeBot(d -> null)), new S("Carol", new SafeBot(d -> null)));
        same(bad, "two target players", notes, none, "marked [Alice] targeted [Alice]", none, "marked [Alice] targeted [Alice]");
        // cards that stay options (two different targets), one of them face down: its name is nowhere in the question
        notes = new ArrayList<>();
        List<JsonObject> asked = new ArrayList<>();
        play(duelBoard(0, "p0life=20", "p1life=20", "p0hand=Incriminate", "p0battlefield=Swamp;Swamp", "p1battlefield=Craw Wurm|FaceDown;Hill Giant"), 60,
                new S("You", Doer.of(aims(notes, asked, "Face-down", "Face-down", "Face-down", "Hill Giant"), "Cast Incriminate")), new S("Opponent", null));
        String hidden = "marked [Face-down card (Opponent)] targeted [Face-down card (Opponent)]";
        same(bad, "a face-down card", notes, none, hidden, none, hidden);
        for (JsonObject d : asked) if (d.toString().contains("Craw Wurm")) bad.add("the question names the face-down card");
        check(bad.isEmpty(), String.valueOf(bad));
    }

    private static void same(List<String> bad, String what, List<String> got, String... right) {
        boolean ok = got.equals(List.of(right));
        System.out.println("  " + what + ": " + (ok ? "ok " : "WRONG ") + got);
        if (!ok) bad.add(what + ": " + got + ", not " + List.of(right));
    }

    /** Plays over a real connection and drops it at the first question with a target chosen: that question, the one that comes after joining again, and the one after the answer. */
    private static JsonObject[] lostWhileAiming(List<String> scenario, String todo, String... targets) throws Exception {
        int port;
        try (java.net.ServerSocket free = new java.net.ServerSocket(0)) { port = free.getLocalPort(); }
        WebSocketServer server = new WebSocketServer("127.0.0.1", port);
        server.setGraceSeconds(20);
        Channel seat = server.seat(1, "You");
        server.start();
        JsonObject[] got = { null, null, null };
        SafeBot you = Doer.of(aims(new ArrayList<>(), new ArrayList<>(), targets), todo);
        Thread client = new Thread(() -> {
            String url = "ws://127.0.0.1:" + port + "/", token = null;
            WebSocketClientChannel ch = new WebSocketClientChannel(url, 1);
            JsonObject m;
            while ((m = ch.receive()) != null) {
                String type = ScriptPolicy.str(m, "type");
                if ("welcome".equals(type)) token = ScriptPolicy.str(m, "token");
                if ("decision".equals(type) && is(m, "target") && m.has("targeted") && m.getAsJsonArray("targeted").size() > 0 && got[0] == null) {
                    got[0] = m;
                    ch.abort();
                    try { Thread.sleep(1000); } catch (InterruptedException e) { return; }
                    ch = new WebSocketClientChannel(url, null, token);
                    continue;
                }
                if ("decision".equals(type) && got[0] != null) {
                    if (got[1] == null) got[1] = m;
                    else if (got[2] == null) got[2] = m;
                }
                JsonObject reply = you.onMessage(m);
                if (reply != null) ch.send(reply);
                if ("gameOver".equals(type)) break;
            }
        }, "lost-while-aiming");
        client.setDaemon(true);
        // the test's own player can fail to connect (shared run 3: it was gone before it joined, and the test waited for it until the
        // run was stopped): after 20 s, or once that thread has ended, the wait ends and the test says so
        Throwable[] why = { null };
        client.setUncaughtExceptionHandler((t, e) -> why[0] = e);
        client.start();
        java.util.concurrent.atomic.AtomicBoolean waiting = new java.util.concurrent.atomic.AtomicBoolean(true);
        Thread test = Thread.currentThread(), guard = new Thread(() -> {
            try { client.join(20_000); } catch (InterruptedException e) { return; }
            if (waiting.getAndSet(false)) test.interrupt();
        }, "lost-while-aiming-guard");
        guard.setDaemon(true);
        guard.start();
        try {
            try {
                server.awaitAllSeats();
                if (!waiting.getAndSet(false)) Thread.sleep(1000);   // the guard was a moment faster: its interrupt lands here
            } catch (InterruptedException e) {
                throw new AssertionError("the test's own player never joined the game (thread alive: " + client.isAlive() + ")", why[0]);
            }
            LiveGame.play(LiveTests.decksDir(), List.of(new LiveGame.Seat("You", "mono-green.dck", seat), new LiveGame.Seat("Opponent", "mono-red.dck", null)), 42, scenario, forge.game.GameType.Constructed, 0, 60);
        } finally { server.stop(); }
        client.join(5000);
        return got;
    }

    /** What you see when the AI's turn with this hand and board ends. */
    private static JsonObject aiTurn(String hand, String field, String yours) throws Exception {
        SafeBot you = new SafeBot(d -> turn(d) > 2 ? concede() : null);
        play(duelBoard(1, "p0life=20", "p1life=20", "p1hand=" + hand, "p1battlefield=" + field, "p0hand=" + many("Craw Wurm", 4), "p0battlefield=" + yours),
                60, new S("You", you), new S("Opponent", null));
        return you.end[0];
    }

    static void aiUnpaidTarget() throws Exception {
        patched(() -> {
            List<String> bad = new ArrayList<>();
            JsonObject probe = aiTurn("Probe", many("Island", 3), "Forest");
            System.out.println("  Probe, 3 lands: cast " + count(probe, "Opponent", "graveyard", "Probe") + ", your hand " + hand(probe, "You"));
            if (count(probe, "Opponent", "graveyard", "Probe") != 1) bad.add("the AI never cast Probe without its kicker");
            if (hand(probe, "You") != 4) bad.add("you discarded to a Probe that wasn't kicked: " + hand(probe, "You"));

            JsonObject kicked = aiTurn("Probe", many("Island", 3) + ";Swamp;Swamp", "Forest");
            System.out.println("  Probe, 5 lands: cast " + count(kicked, "Opponent", "graveyard", "Probe") + ", your hand " + hand(kicked, "You"));
            if (count(kicked, "Opponent", "graveyard", "Probe") != 1 || hand(kicked, "You") != 2) bad.add("with its kicker you discard two: " + hand(kicked, "You"));

            // the artifact is there, so only the unpaid cost keeps it safe
            JsonObject clap = aiTurn("Hulk's Thunderclap", "Forest;Forest;Craw Wurm", "Forest;Grizzly Bears;Howling Mine|Tapped");
            System.out.println("  Hulk's Thunderclap: cast " + count(clap, "Opponent", "graveyard", "Hulk's Thunderclap") + ", your Bears dead " + count(clap, "You", "graveyard", "Grizzly Bears"));
            if (count(clap, "Opponent", "graveyard", "Hulk's Thunderclap") != 1) bad.add("the AI never cast Hulk's Thunderclap without its extra cost");
            if (count(clap, "You", "battlefield", "Howling Mine") != 1) bad.add("the artifact was destroyed without the extra cost");
            // no gift promised, and nothing of yours to tap: it just draws
            JsonObject spiral = aiTurn("Mind Spiral", many("Island", 5), "Forest");
            System.out.println("  Mind Spiral: cast " + count(spiral, "Opponent", "graveyard", "Mind Spiral"));
            if (count(spiral, "Opponent", "graveyard", "Mind Spiral") != 1) bad.add("the AI never cast Mind Spiral without promising a gift");
            check(bad.isEmpty(), String.valueOf(bad));
        }, "h/hulks_thunderclap", "p/probe");
    }

    /** Hulk's Thunderclap: your creature first (Hill Giant or Brawn), then the Bears, then the artifact if one is asked for. */
    private static JsonObject thunder(JsonObject d) {
        if (is(d, "target")) {
            String line = targetLine(prompt(d));
            String want = line.contains("artifact") ? "Sol Ring" : !line.contains("you control") ? "Grizzly Bears" : opt(d, "Hill Giant") >= 0 ? "Hill Giant" : "Brawn, Amadeus Cho";
            if (opt(d, want) < 0) throw new IllegalStateException("\"" + line + "\" doesn't offer " + want + ": " + labels(d));
            return pick(d, opt(d, want));
        }
        if (!is(d, "attack")) for (String t : List.of("Behold", "Brawn, Amadeus Cho")) if (opt(d, t) >= 0) return pick(d, opt(d, t));
        return null;
    }

    private static JsonObject kick(JsonObject d) {
        if (!is(d, "attack")) for (String yes : List.of("Kicker", "Opponent")) if (opt(d, yes) >= 0) return pick(d, opt(d, yes));
        return null;
    }

    private static Doer casts(String card, java.util.function.Function<JsonObject, JsonObject> f, String lands, String theirs, String theirHand) throws Exception {
        Doer you = Doer.of(f, "Cast " + card);
        List<String> l = duelBoard(0, "p0life=20", "p1life=20", "p0hand=" + card, "p0battlefield=" + lands, "p1battlefield=" + theirs);
        if (!theirHand.isEmpty()) l.add("p1hand=" + theirHand);
        play(l, 60, new S("You", you), new S("Opponent", null));
        System.out.println("  " + card + " with " + lands + ": target questions " + targetLines(you));
        check(you.end[0] != null, "the end of the turn wasn't seen: " + you.asked);
        check(you.step[0] == 1 && count(you.end[0], "You", "graveyard", card) == 1, card + " was cast and resolved: " + you.asked);
        return you;
    }

    static void unpaidTarget() throws Exception {
        patched(() -> {
            List<String> bad = new ArrayList<>();
            // the extra cost not paid: nothing on the table to destroy, and the spell still works
            each(bad, "Thunderclap, not paid", () -> {
                Doer you = casts("Hulk's Thunderclap", RowsEngineTests::thunder, "Forest;Forest;Hill Giant", "Mountain;Grizzly Bears", "");
                check(count(you.end[0], "Opponent", "graveyard", "Grizzly Bears") == 1, "the 3 damage killed the Bears: " + you.asked);
                check(targetLines(you).size() == 2 && targetLines(you).stream().noneMatch(s -> s.contains("artifact")), "two targets, and no artifact was asked for: " + targetLines(you));
            });
            each(bad, "Probe, not kicked", () -> {
                Doer you = casts("Probe", d -> null, many("Island", 3), "Mountain", "");
                check(targetLines(you).isEmpty(), "no player is asked for: " + you.asked);
            });
            each(bad, "Unstable Footing, not kicked", () -> {
                Doer you = casts("Unstable Footing", d -> null, "Mountain", "Mountain", "");
                check(targetLines(you).isEmpty(), "no target is asked for: " + you.asked);
            });
            // paid: the target is asked for, and the effect happens
            each(bad, "Unstable Footing, kicked", () -> {
                Doer you = casts("Unstable Footing", RowsEngineTests::kick, many("Mountain", 5), "Mountain", "");
                int life = player(you.end[0], "Opponent").get("life").getAsInt();
                check(life == 15, "5 damage: " + life + " " + you.asked);
            });
            each(bad, "Probe, kicked", () -> {
                Doer you = casts("Probe", RowsEngineTests::kick, many("Island", 3) + ";Swamp;Swamp", "Mountain", many("Craw Wurm", 3));
                check(targetLines(you).size() == 1, "the player is asked for: " + you.asked);
                check(count(you.end[0], "Opponent", "graveyard", "Craw Wurm") == 2, "and they discard two cards: " + you.asked);
            });
            each(bad, "Thunderclap, paid", () -> {
                Doer you = casts("Hulk's Thunderclap", RowsEngineTests::thunder, "Forest;Forest;Brawn, Amadeus Cho", "Mountain;Grizzly Bears;Sol Ring", "");
                check(count(you.end[0], "Opponent", "graveyard", "Sol Ring") == 1, "the artifact is destroyed: " + you.asked);
            });
            check(bad.isEmpty(), String.valueOf(bad));
        }, "h/hulks_thunderclap", "p/probe", "u/unstable_footing");
    }

    // ------------------------------------------------------------------ G-1, G-10, G-11

    static void equipOnce() throws Exception {
        patched(() -> {
            java.util.function.Function<JsonObject, JsonObject> to = d -> {
                for (String t : List.of("Sol Ring", "Grizzly Bears")) if (opt(d, t) >= 0) return pick(d, opt(d, t));
                return null;
            };
            // Shock in hand: you are asked again after the first equip
            Doer armor = Doer.of(to, "Equip", "Equip");
            play(duelBoard(0, "p0life=20", "p1life=20", "p0hand=Shock", "p0battlefield=Mountain;Shredder's Armor;Grizzly Bears;" + many("Sol Ring", 3), "p1battlefield=Mountain"),
                    60, new S("You", armor), new S("Opponent", null));
            System.out.println("  Shredder's Armor: " + armor.chose + " " + armor.asked);
            check(armor.step[0] >= 1 && armor.chose.get(0).contains("Equip"), "the first equip is offered");
            check(!(armor.chose + " " + armor.asked).contains("ActivationLimit"), "no script code in its text: " + armor.chose + " " + armor.asked);
            check(count(armor.end[0], "You", "graveyard", "Sol Ring") == 1, "the first equip was paid for");
            check(armor.step[0] == 1, "a second equip in the same turn isn't offered");

            Doer plain = Doer.of(to, "Equip", "Equip");
            play(duelBoard(0, "p0life=20", "p1life=20", "p0hand=Shock", "p0battlefield=Mountain;Bonesplitter;Grizzly Bears;Plains;Plains", "p1battlefield=Mountain"),
                    60, new S("You", plain), new S("Opponent", null));
            System.out.println("  Bonesplitter: " + plain.chose);
            check(plain.step[0] == 2, "equip without a limit is offered twice: " + plain.asked);
        }, "s/shredders_armor");
    }

    /** Everything this card's script says: its abilities as built (equip prompts are made there) and its triggers' effects. Built for a player: a card without one has no abilities. */
    private static String words(String name, forge.game.player.Player p) {
        Card c = Card.fromPaperCard(StaticData.instance().getCommonCards().getCard(name), p);
        StringBuilder b = new StringBuilder();
        for (forge.game.spellability.SpellAbility sa : c.getAllSpellAbilities()) b.append(sa.getMapParams()).append(' ').append(sa).append('\n');
        for (Trigger t : c.getTriggers()) {
            forge.game.spellability.SpellAbility sa = t.ensureAbility();
            if (sa != null) b.append(sa.getMapParams()).append(' ').append(sa).append(' ').append(t.replaceAbilityText(t.toString(), sa)).append('\n');
        }
        return b.append(c.getSVars().values()).toString();
    }

    static void cardWords() throws Exception {
        String[][] cards = {   // file, what the prompt must say, what it must not
            { "r/rides_end", "Select target creature or Vehicle", "creature or enchantment" },
            { "s/swat_away", "Select target spell or creature", "nonland permanent" },
            { "t/team_avatar", "Select target creature", "Select target creature with flying" },
            { "m/mjolnir_storm_hammer", "Select target legendary creature you control", "Creature.Legendary+YouCtrl | TgtPrompt$ Select target creature you control" },   // (its Equip {4} rightly says "creature")
            { "l/leatherhead_swamp_stalker", "Select target artifact or enchantment", "nartifact" },
            { "r/revival_of_the_ancestors", "target creatures you control |", "you contro |" },
            { "w/wizards_staff", "Select target Wizard you control", "you control you control" },
            { "m/mjolnir_hammer_of_thor", "Select target worthy creature you control", "you control you control" },
            { "h/hulkbuster_armor", "Select target Hero you control", "you control you control" },
            { "b/bilbos_ring", "Select target Halfling you control", "you control you control" },
            { "c/chocobo_kick", "creature an opponent controls", "an opponent control." },
            { "s/swooping_pteranodon", "creature an opponent controls", "an opponent control |" },
            { "e/equipoise", "Choose an artifact", "Choose a artifact" },
            { "r/recursive_recruitment", "for every three cards in your graveyard", "\\nFlashback" },
            { "t/typhoid_mary_fractured", "at random. If you discarded", "at random.." },
            { "c/chandra_spark_hunter", "Choose target Vehicle you control", "target Vehicle |" },
            { "p/perilous_snare", "Select target creature or Vehicle you control", "Vehicle |" },
            { "p/pride_of_the_road", "Select target creature or Vehicle you control", "Vehicle |" },
            { "s/songcrafter_mage", "Select target instant or sorcery card in your graveyard", "sorcery card |" },
        };
        patched(() -> {
            List<String> bad = new ArrayList<>();
            Map<String, String> names = new HashMap<>();
            for (String[] c : cards) names.put(c[0], Files.readAllLines(LiveTests.bridge.toAbsolutePath().resolveSibling("engine/patches/forge-gui/res/cardsfolder/" + c[0] + ".txt")).get(0).substring("Name:".length()).trim());
            Map<String, String> said = new HashMap<>();   // read in a game, at your first question
            SafeBot[] self = { null };
            SafeBot you = self[0] = new SafeBot(d -> {
                forge.game.player.Player me = Decider.forChannel(self[0].server).player();
                if (me != null && said.isEmpty()) for (String[] c : cards) {
                    String w;
                    try { w = words(names.get(c[0]), me); } catch (Exception e) { e.printStackTrace(System.out); w = "FAILED " + e; }
                    said.put(c[0], w);
                }
                return said.isEmpty() ? null : concede();
            });
            play(duelBoard(0, "p0life=20", "p1life=20", "p0battlefield=Forest", "p1battlefield=Forest"), 60, new S("You", you), new S("Opponent", null));
            for (String[] c : cards) {
                String w = said.getOrDefault(c[0], "never read");
                if (!w.contains(c[1]) || w.contains(c[2])) bad.add(c[0] + (w.contains(c[2]) ? " still says '" + c[2] + "'" : " doesn't say '" + c[1] + "': " + w));
            }
            System.out.println("  " + (cards.length - bad.size()) + " of " + cards.length + " cards say it right");
            check(bad.isEmpty(), String.join("\n    ", bad));
        }, Arrays.stream(cards).map(c -> c[0]).toArray(String[]::new));
    }

    // ------------------------------------------------------------------ G-20, G-21, G-22

    /** Says no to everything it may say no to. */
    private static JsonObject decline(JsonObject d) {
        String p = prompt(d).toLowerCase();
        if (is(d, "confirm") && opt(d, "No") >= 0) return pick(d, opt(d, p.contains("cancel") ? "Yes" : "No"));   // "Cancel the search?"
        for (String k : List.of("attack", "block", "target", "mulligan", "priority", "payMana", "number")) if (is(d, k)) return null;
        return d.has("min") && d.get("min").getAsInt() == 0 ? pick(d) : null;
    }

    static void noExtraChoice() throws Exception {
        patched(() -> {
            List<String> bad = new ArrayList<>();
            each(bad, "Rikala", () -> {
                // Rikala: your next upkeep is turn 4
                List<String> asked = new ArrayList<>();
                SafeBot king = new SafeBot(d -> {
                    if (turn(d) >= 5) return concede();
                    if (is(d, "priority") || is(d, "payMana")) return null;
                    asked.add(ScriptPolicy.str(d, "kind") + ": " + prompt(d) + " [" + labels(d) + "]");
                    return decline(d);
                });
                king.endTurn = 4;
                play(duelBoard(0, "p0life=20", "p1life=20", "p0battlefield=Island;Rikala, Homarid King", "p1battlefield=Mountain"), 60, new S("You", king), new S("Opponent", null));
                boolean tide = counters(king.end[0], "You", "Rikala, Homarid King", "Tide") == 1;
                System.out.println("  Rikala: tide counter " + tide + " " + asked);
                if (!tide) bad.add("Rikala's tide counter was declined");
            });
            each(bad, "Berta", () -> {
                Doer berta = Doer.of(d -> is(d, "target") ? pick(d, opt(d, "Berta")) : decline(d), "Cast Battlegrowth");
                play(duelBoard(0, "p0life=20", "p1life=20", "p0hand=Battlegrowth", "p0battlefield=Forest;Berta, Wise Extrapolator", "p1battlefield=Mountain"), 60, new S("You", berta), new S("Opponent", null));
                System.out.println("  Berta: " + berta.asked);
                check(counters(berta.end[0], "You", "Berta, Wise Extrapolator", "+1/+1") == 1, "Berta got the counter: " + berta.asked);
                if (berta.asked.stream().anyMatch(s -> s.startsWith("confirm") && s.contains("Berta"))) bad.add("Berta asks whether you want the mana");
            });
            each(bad, "Virtual Assistant", () -> {
                Doer assistant = Doer.of(d -> {
                    for (String s : List.of("Teamwork", "Hill Giant")) if (opt(d, s) >= 0 && !is(d, "confirm")) return pick(d, opt(d, s));
                    return prompt(d).contains("Teamwork") && opt(d, "Yes") >= 0 ? pick(d, opt(d, "Yes")) : decline(d);
                }, "Cast Beast Mode");
                play(duelBoard(0, "p0life=20", "p1life=20", "p0hand=Beast Mode", "p0battlefield=Forest;Forest;Hill Giant;Virtual Assistant", "p1battlefield=Mountain"), 60, new S("You", assistant), new S("Opponent", null));
                System.out.println("  Virtual Assistant: " + assistant.asked);
                check(tapped(assistant.end[0], "You", "Hill Giant") == 1, "Beast Mode was cast using teamwork: " + assistant.asked);
                if (!player(assistant.end[0], "You").getAsJsonArray("battlefield").toString().contains("Robot")) bad.add("Virtual Assistant's token was declined");
            });
            each(bad, "Carrion Cruiser", () -> {
                Doer cruiser = Doer.of(RowsEngineTests::decline, "Cast Carrion Cruiser");
                play(duelBoard(0, "p0life=20", "p1life=20", "p0hand=Carrion Cruiser", "p0battlefield=Swamp;Swamp;Swamp", "p0library=" + many("Swamp", 10), "p0graveyard=Grizzly Bears;Hill Giant", "p1battlefield=Mountain"),
                        60, new S("You", cruiser), new S("Opponent", null));
                System.out.println("  Carrion Cruiser: " + cruiser.asked);
                check(count(cruiser.end[0], "You", "graveyard", "Swamp") == 2, "Carrion Cruiser milled two cards");
                if (hand(cruiser.end[0], "You") != 1) bad.add("Carrion Cruiser's return was declined");
            });
            each(bad, "The Weaver King", () -> {
                Doer weaver = Doer.of(d -> is(d, "attack") ? pick(d, opt(d, "The Weaver King")) : decline(d));
                play(duelBoard(0, "p0life=20", "p1life=20", "p0battlefield=Swamp;The Weaver King", "p1library=" + many("Grizzly Bears", 10), "p1battlefield=Mountain"), 60, new S("You", weaver), new S("Opponent", null));
                System.out.println("  The Weaver King: " + weaver.asked);
                check(player(weaver.end[0], "Opponent").get("life").getAsInt() == 17, "The Weaver King hit: " + weaver.asked);
                if (count(weaver.end[0], "You", "battlefield", "Grizzly Bears") != 1) bad.add("The Weaver King's creature was declined");
            });
            each(bad, "Temporal Intervention", () -> {
                Doer time = Doer.of(d -> opt(d, "Opponent") >= 0 ? pick(d, opt(d, "Opponent")) : null, "Cast Temporal Intervention");
                play(duelBoard(0, "p0life=20", "p1life=20", "p0hand=Temporal Intervention", "p0battlefield=Swamp;Swamp;Swamp", "p1hand=Craw Wurm", "p1battlefield=Mountain"), 60, new S("You", time), new S("Opponent", null));
                System.out.println("  Temporal Intervention: " + time.asked);
                check(count(time.end[0], "Opponent", "graveyard", "Craw Wurm") == 1, "the opponent discarded: " + time.asked);
                if (time.asked.stream().anyMatch(s -> s.startsWith("target") && s.contains("You |"))) bad.add("Temporal Intervention offers you as its target");
            });
            each(bad, "Eager Construct", () -> {
                // a card that says "you may" can still be declined
                Doer may = Doer.of(RowsEngineTests::decline, "Cast Eager Construct");
                play(duelBoard(0, "p0life=20", "p1life=20", "p0hand=Eager Construct", "p0battlefield=Swamp;Swamp", "p1battlefield=Mountain"), 60, new S("You", may), new S("Opponent", null));
                System.out.println("  Eager Construct: " + may.asked);
                check(may.asked.stream().anyMatch(s -> s.startsWith("confirm") && s.contains("No")), "\"may\" is still asked: " + may.asked);
            });
            check(bad.isEmpty(), String.valueOf(bad));
        }, "r/rikala_homarid_king", "b/berta_wise_extrapolator", "v/virtual_assistant", "c/carrion_cruiser", "t/the_weaver_king", "t/temporal_intervention");
    }

    // ------------------------------------------------------------------ D56, D57

    /** The names of the cards in each reveal you were sent. */
    private static List<String> reveals(Bot b) {
        List<String> l = new ArrayList<>();
        for (JsonObject m : b.kept) if ("reveal".equals(ScriptPolicy.str(m, "type")))
            for (JsonElement e : m.getAsJsonArray("cards")) l.add(ScriptPolicy.str(e.getAsJsonObject(), "name"));
        java.util.Collections.sort(l);
        return l;
    }

    static void revealOnce() throws Exception {
        List<String> all = List.of("Craw Wurm", "Grizzly Bears", "Hill Giant", "Serra Angel");
        for (int who = 0; who < 2; who++) {
            Doer active = Doer.of(d -> null, "Selvala");
            Bot[] b = new Bot[4];
            for (int i = 0; i < 4; i++) b[i] = i == who ? active : new SafeBot(d -> null);
            play(board(who, "p0life=20", "p1life=20", "p2life=20", "p3life=20", "p" + who + "battlefield=Selvala, Explorer Returned;Forest",
                    "p0library=" + many("Serra Angel", 10), "p1library=" + many("Craw Wurm", 10), "p2library=" + many("Hill Giant", 10), "p3library=" + many("Grizzly Bears", 10)),
                    60, new S("You", b[0]), new S("Alice", b[1]), new S("Bob", b[2]), new S("Carol", b[3]));
            check(player(active.end[0], who == 0 ? "You" : "Alice").get("life").getAsInt() == 24, "Selvala's ability resolved: four nonland cards, 4 life");
            for (int i = 0; i < 4; i++) {
                System.out.println("  seat " + i + " with Selvala at seat " + who + " saw " + reveals(b[i]));
                check(reveals(b[i]).equals(all), "seat " + i + " saw every player's card once: " + reveals(b[i]));
            }
        }
        // one empty library doesn't cut the others short (the owner of the first one is asked first)
        Doer you = Doer.of(d -> null, "Selvala");
        List<String> sc = board(0, "p0life=20", "p1life=20", "p2life=20", "p0battlefield=Selvala, Explorer Returned;Forest", "p1battlefield=Platinum Angel",
                "p0library=" + many("Serra Angel", 10), "p1library=", "p2library=" + many("Hill Giant", 10));
        sc.removeIf(s -> s.startsWith("p3"));
        play(sc, 60, new S("You", you), new S("Alice", new SafeBot(d -> null)), new S("Bob", new SafeBot(d -> null)));
        System.out.println("  with Alice's library empty: " + reveals(you));
        check(reveals(you).equals(List.of("Hill Giant", "Serra Angel")), "Bob's card is revealed though Alice has none: " + reveals(you));
        // looking without revealing stays private
        Doer look = Doer.of(d -> opt(d, "You") >= 0 ? pick(d, opt(d, "You")) : null, "Look at the top three");
        Bot opp = new SafeBot(d -> null);
        play(duelBoard(0, "p0life=20", "p1life=20", "p0battlefield=Orcish Spy", "p0library=" + many("Serra Angel", 10), "p1battlefield=Mountain"), 60, new S("You", look), new S("Opponent", opp));
        System.out.println("  Orcish Spy: you " + reveals(look) + ", opponent " + reveals(opp) + " " + look.asked);
        check(reveals(opp).isEmpty(), "a card you only look at isn't shown to the opponent: " + reveals(opp));
    }

    // ------------------------------------------------------------------ A2

    static void drawChain() throws Exception {
        Doer you = Doer.of(d -> null, "Cast Chaplain's Blessing");
        you.measureEvery = 50;
        JsonObject r = play(duelBoard(0, "p0life=20", "p1life=20", "p0hand=Chaplain's Blessing", "p0battlefield=Plains;Drogskol Reaver;Sheoldred, the Apocalypse",
                "p0library=" + many("Plains", 80), "p1battlefield=Mountain"), 120, new S("You", you), new S("Opponent", null));
        System.out.println("  draw=" + r.get("draw") + " eliminated=" + r.get("eliminated"));
        List<String> bad = new ArrayList<>();
        if (r.get("draw").getAsBoolean() || !"Opponent".equals(ScriptPolicy.str(r, "winner"))) bad.add("80 draws empty the library: you lose, no draw: " + r.get("winner") + " " + r.get("drawReason"));
        JsonObject out = r.getAsJsonArray("eliminated").isEmpty() ? new JsonObject() : r.getAsJsonArray("eliminated").get(0).getAsJsonObject();
        if (!"You".equals(ScriptPolicy.str(out, "player")) || !"decked".equals(ScriptPolicy.str(out, "how"))) bad.add("by drawing from an empty library (\"decked\"): " + r.get("eliminated"));

        // a chain that puts each card back never ends: still a draw
        CardRules warden = rulesOf("Soul Warden");
        CardRules packed = packedCopy(warden);
        try {
            setScript(warden, List.of("Name:Soul Warden", "ManaCost:W", "Types:Creature Human Cleric", "PT:1/1",
                    "T:Mode$ LifeGained | ValidPlayer$ You | TriggerZones$ Battlefield | Execute$ TrigDraw | TriggerDescription$ Whenever you gain life, draw a card.",
                    "SVar:TrigDraw:DB$ Draw | Defined$ You | NumCards$ 1",
                    "T:Mode$ Drawn | ValidCard$ Card.YouCtrl | TriggerZones$ Battlefield | Execute$ TrigBack | TriggerDescription$ Whenever you draw a card, put your hand on the bottom of your library. You gain 1 life.",
                    "SVar:TrigBack:DB$ ChangeZoneAll | ChangeType$ Card.YouOwn | Origin$ Hand | Destination$ Library | LibraryPosition$ -1 | SubAbility$ DBGain",
                    "SVar:DBGain:DB$ GainLife | LifeAmount$ 1", "Oracle:"));
            Doer loop = Doer.of(d -> null, "Cast Chaplain's Blessing");
            loop.measureEvery = 50;
            r = play(duelBoard(0, "p0life=20", "p1life=20", "p0hand=Chaplain's Blessing", "p0battlefield=Plains;Soul Warden", "p1battlefield=Mountain"), 60, new S("You", loop), new S("Opponent", null));
            System.out.println("  cards put back: draw=" + r.get("draw") + " " + r.get("drawReason"));
            if (!r.get("draw").getAsBoolean() || r.has("timedOut") || r.has("stoppedBy")) bad.add("a loop whose library comes back is a draw: " + r);
        } finally {
            setBack(warden, packed);
        }
        check(bad.isEmpty(), String.valueOf(bad));
    }

    private static void setBack(CardRules live, CardRules packed) throws Exception {
        Method m = CardRules.class.getDeclaredMethod("reinitializeFromRules", CardRules.class);
        m.setAccessible(true);
        m.invoke(live, packed);
    }

    // ------------------------------------------------------------------ A49

    static void graveOrder() throws Exception {
        String creatures = "Grizzly Bears;Hill Giant;Serra Angel";
        Object[][] cases = {   // your graveyard, your creatures, asked?
            { "", creatures, false },
            { "Nether Shadow", creatures, true },
            { "Nether Shadow", "Grizzly Bears;Grizzly Bears", false },   // the same card twice: nothing to order
        };
        for (Object[] c : cases) {
            Doer you = Doer.of(d -> is(d, "order") ? orderFirst(d, "Serra Angel") : null, "Cast Wrath of God");
            play(duelBoard(0, "p0life=20", "p1life=20", "p0hand=Wrath of God", "p0graveyard=" + c[0], "p0battlefield=" + many("Plains", 4) + ";" + c[1], "p1battlefield=Mountain;Craw Wurm"),
                    60, new S("You", you), new S("Opponent", null));
            System.out.println("  graveyard '" + c[0] + "', " + c[1] + ": " + you.asked);
            check(count(you.end[0], "You", "graveyard", "Grizzly Bears") >= 1, "Wrath of God resolved");
            check(you.wasAsked("graveyard") == (boolean) c[2], "graveyard '" + c[0] + "', " + c[1] + ": asked for the order: " + you.wasAsked("graveyard"));
        }
    }

    // ------------------------------------------------------------------ AI-2

    static void styleWords() {
        for (Map.Entry<String, String> e : AiStyles.KNOWN.entrySet()) {
            String t = e.getValue().toLowerCase();
            check(!t.contains("thinks") && !t.contains("plans further") && !t.contains("slower"), e.getKey() + " claims a longer look ahead: " + e.getValue());
        }
        for (String s : List.of("Hard", "Hardest")) check(AiStyles.KNOWN.get(s).contains("not a stronger"), s + " says it isn't stronger: " + AiStyles.KNOWN.get(s));
        check(AiStyles.KNOWN.get("Reckless").contains("Aggressive"), "the others are unchanged");
    }

    // ------------------------------------------------------------------ A17

    static void aiCastsKardur() throws Exception {
        Object[][] cases = {   // the AI's hand, your creatures, does it cast it?
            { "Kardur, Doomscourge", "Hill Giant", true },
            { "Seismic Elemental", "Hill Giant", true },        // the same kind of trigger on another card
            { "Flametongue Kavu", "", false },                   // its trigger could only hit itself
        };
        List<String> bad = new ArrayList<>();
        for (Object[] c : cases) {
            boolean[] cast = { false };   // Kardur makes your Hill Giant attack: "nobody attacks" is refused
            Bot you = new SafeBot(d -> turn(d) >= 5 ? concede()
                    : is(d, "attack") && opt(d, "attacks Opponent") >= 0 ? pick(d, opt(d, "attacks Opponent")) : null) {
                @Override
                void saw(JsonObject m) {
                    if (m.has("state")) for (String z : List.of("battlefield", "graveyard")) if (count(m.getAsJsonObject("state"), "Opponent", z, (String) c[0]) > 0) cast[0] = true;
                }
            };
            JsonObject r = play(duelBoard(1, "p0life=20", "p1life=20", "p1hand=" + c[0], "p1battlefield=Swamp;Swamp;" + many("Mountain", 3), "p0battlefield=Forest;" + c[1]),
                    60, new S("You", you), new S("Opponent", null));
            System.out.println("  " + c[0] + " against " + (c[1].equals("") ? "nothing" : c[1]) + ": cast " + cast[0] + ", " + r.get("turns") + " turns");
            if (r.get("turns").getAsInt() < 4) bad.add(c[0] + ": the AI had two turns: " + r.get("turns"));
            if (cast[0] != (boolean) c[2]) bad.add(c[0] + ": cast by the AI: " + cast[0]);
        }
        check(bad.isEmpty(), String.valueOf(bad));
    }

    // ------------------------------------------------------------------ D62

    /** "Alice: Lightning Rager -> Carol" for every attack of turns 2 to last. */
    private static Set<String> attacks(List<String> sc, int last) throws Exception {
        Set<String> seen = new java.util.TreeSet<>();
        SafeBot you = new SafeBot(d -> turn(d) > last ? concede() : null);
        play(sc, 120, new S("You", you), new S("Alice", null), new S("Bob", null), new S("Carol", null));
        for (String[] a : you.attacks) if (Integer.parseInt(a[0]) <= last) seen.add(a[1] + ": " + a[2].replace(" Token", "") + " -> " + a[3]);
        return seen;
    }

    static void aiLeftOut() throws Exception {
        // you are the obvious target (12 life, a big army, all tapped); each opponent's Lightning Rager can't attack you
        Set<String> rite = attacks(board(0, "p0life=12", "p1life=40", "p2life=40", "p3life=40", "p0battlefield=Rite of the Raging Storm;Forest;" + many("Craw Wurm|Tapped", 4),
                "p1battlefield=Mountain;Hill Giant", "p2battlefield=Mountain;Hill Giant", "p3battlefield=Mountain;Hill Giant"), 5);
        System.out.println("  Rite of the Raging Storm: " + rite);
        check(rite.stream().anyMatch(s -> s.contains("Hill Giant -> You")), "an AI chose you: " + rite);
        for (String ai : List.of("Alice", "Bob", "Carol")) check(rite.stream().anyMatch(s -> s.startsWith(ai + ": Lightning Rager -> ") && !s.endsWith("You")),
                ai + "'s Lightning Rager attacked somebody: " + rite);
        // Bob's blockers would kill the 3/3 and Carol has none: it attacks her, not him; one that can attack you isn't sent elsewhere
        Set<String> suit = attacks(board(1, "p0life=4", "p1life=40", "p2life=40", "p3life=40", "p0battlefield=Assault Suit|AttachedTo:701;Forest",
                "p1battlefield=Mountain;Hill Giant;Llanowar Elves|Id:701", "p2battlefield=Mountain;" + many("Wall of Swords", 2), "p3battlefield=Mountain"), 2);
        System.out.println("  Assault Suit: " + suit);
        check(suit.contains("Alice: Llanowar Elves -> Carol"), "a 3/3 that can't attack you attacks the player without blockers: " + suit);
        check(!suit.contains("Alice: Llanowar Elves -> Bob"), "and not the one whose 3/5 Walls would kill it: " + suit);
        check(suit.stream().noneMatch(s -> s.contains("Hill Giant") && !s.endsWith("You")), "Hill Giant can attack you, so it attacks you or nobody: " + suit);
    }

    // ------------------------------------------------------------------ the ally's sweeps in Team battle

    private static final Formats.Spec TEAM = new Formats.Spec("constructed", "team", 0, "random", "random");

    /** The Ally (an AI) has the sweep on its own turn. Your creatures and Rival1's after that turn. */
    private static int[] sweep(String hand, String field, String yours, String rivals, boolean team) throws Exception {
        SafeBot you = new SafeBot(d -> d.has("state") && turn(d) > 2 ? concede() : null);
        teamGame(you, team ? TEAM : null, board(1, "p0life=30", "p1life=30", "p2life=30", "p3life=30", "p1hand=" + hand, "p1battlefield=" + field,
                "p0battlefield=Forest" + yours, "p2battlefield=Mountain" + rivals, "p3battlefield=Mountain" + rivals));
        java.util.function.Function<String, Integer> creatures = who -> {
            int n = 0;
            for (String c : List.of("Watchwolf", "Grizzly Bears", "Craw Wurm")) n += Math.max(0, count(you.end[0], who, "battlefield", c)) - tapped(you.end[0], who, c);   // tapped down counts as swept
            return n;
        };
        return new int[] { creatures.apply("You"), creatures.apply("Rival1") };
    }

    /** You and Ally (an AI) against Rival1 and Rival2, who do nothing; no format: everybody for themselves. */
    /** Rival1's seat in the next teamGame is an AI. */
    private static volatile boolean rival1Ai;

    private static void teamGame(SafeBot you, Formats.Spec format, List<String> board) throws Exception {
        String[] names = { "You", "Ally", "Rival1", "Rival2" };
        List<LiveGame.Seat> seats = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            Channel ch = null;
            if (i != 1 && !(i == 2 && rival1Ai)) {
                Bot b = i == 0 ? you : new SafeBot(d -> d.has("state") && turn(d) > 2 ? concede() : null);
                QueueChannel[] pair = QueueChannel.pair();
                LiveTests.runClient(pair[1], b);
                b.server = pair[0];
                ch = pair[0];
            }
            seats.add(new LiveGame.Seat(names[i], i % 2 == 0 ? "mono-green.dck" : "mono-red.dck", ch));
        }
        LiveGame.play(LiveTests.decksDir(), seats, 7, board, forge.game.GameType.Constructed, 0, 60, Shortcuts.Options.OFF, AiStyles.Setup.NONE, format);
        Thread.sleep(200);
    }

    static void allySweep() throws Exception {
        String[][] cards = {   // hand, battlefield, your creatures, each rival's
            { "Anger of the Gods", many("Mountain", 3), many("Watchwolf", 6), many("Grizzly Bears", 3) },
            { "Languish", many("Swamp", 4), many("Watchwolf", 6), many("Grizzly Bears", 3) },
            { "Fell the Mighty", many("Plains", 5) + ";Llanowar Elves", many("Watchwolf", 6), many("Grizzly Bears", 3) },
            { "By Invitation Only", many("Plains", 5), many("Watchwolf", 6), many("Grizzly Bears", 3) },
            { "Wash Out", many("Island", 4), many("Watchwolf", 6), many("Grizzly Bears", 3) },
            { "Blinding Light", many("Plains", 3) + ";Savannah Lions", many("Craw Wurm", 6), many("Grizzly Bears", 3) },
            { "", "Ugin, the Spirit Dragon|Counters:LOYALTY=7;Wastes", many("Watchwolf", 8), many("Craw Wurm", 2) },
        };
        List<String> bad = new ArrayList<>();
        for (String[] c : cards) {
            String name = c[0].isEmpty() ? "Ugin" : c[0];
            int mine = c[2].split(";").length, theirs = c[3].split(";").length;
            int[] ally = sweep(c[0], c[1], ";" + c[2], ";" + c[3], true);
            int[] empty = sweep(c[0], c[1], "", ";" + c[3], true);
            int[] ffa = sweep(c[0], c[1], ";" + c[2], ";" + c[3], false);
            System.out.println("  " + name + ": your " + mine + " creatures left " + ally[0] + "; with you empty, Rival1's " + theirs + " left " + empty[1] + "; without teams yours left " + ffa[0]);
            if (ally[0] != mine) bad.add(name + ": the ally swept away your board: " + ally[0] + " of " + mine + " left");
            if (empty[1] != 0) bad.add(name + ": still used on the rivals when your side has nothing: " + empty[1] + " left");
            if (ffa[0] != 0) bad.add(name + ": without teams still used on your board: " + ffa[0] + " left");
        }
        check(bad.isEmpty(), String.valueOf(bad));
    }

    /** What a damage spell really did: the lives when it was cast, its X and mana value on the stack, the damage to each player, and who attacked. */
    private static final class Dealt {
        private final String card;
        private boolean listening;
        int x = -1, manaValue = -1;
        volatile String cast = "not cast";
        final Map<String, Integer> hit = java.util.Collections.synchronizedMap(new java.util.TreeMap<>());
        final List<String> attacks = java.util.Collections.synchronizedList(new ArrayList<>());
        Dealt(String card) { this.card = card; }

        void listen(Bot b) {
            Decider d = b.server == null ? null : Decider.forChannel(b.server);
            if (listening || d == null || d.game() == null) return;
            listening = true;
            Game g = d.game();
            g.subscribeToEvents(new Object() {
                @com.google.common.eventbus.Subscribe
                public void on(forge.game.event.GameEvent e) {
                    int turn = g.getPhaseHandler().getTurn();
                    if (e instanceof forge.game.event.GameEventAttackersDeclared a) a.attackersMap().values().forEach(c -> attacks.add("turn " + turn + " " + c.getName()));
                    if (e instanceof forge.game.event.GameEventPlayerDamaged p && p.source() != null && card.equals(p.source().getName())) hit.merge(p.target().getName(), p.amount(), Integer::sum);
                    if (!(e instanceof forge.game.event.GameEventSpellAbilityCast) || g.getStack().isEmpty()) return;
                    forge.game.spellability.SpellAbility sa = g.getStack().peekAbility();
                    if (!card.equals(sa.getHostCard().getName())) return;
                    x = sa.getXManaCostPaid() == null ? -1 : sa.getXManaCostPaid();
                    manaValue = sa.getHostCard().getCMC();
                    StringBuilder lives = new StringBuilder();
                    for (forge.game.player.Player p : g.getPlayers()) lives.append(" ").append(p.getName()).append(" ").append(p.getLife());
                    cast = "cast in turn " + turn + " " + g.getPhaseHandler().getPhase() + ", lives before:" + lives + ", X " + x + ", mana value " + manaValue;
                }
            });
        }

        /** Obosh: "If a source you control with an odd mana value would deal damage ..., it deals double". On the stack X counts (CR 202.3e). */
        void withObosh(List<String> bad, String what) {
            if (!attacks.isEmpty()) bad.add(what + ": somebody attacked, so the board doesn't show what Earthquake did: " + attacks);
            if (cast.equals("not cast")) return;
            int right = manaValue % 2 != 0 ? 2 * x : x;
            if (manaValue != x + 1) bad.add(what + ": mana value " + manaValue + " with X = " + x);
            if (hit.isEmpty() || hit.values().stream().anyMatch(n -> n != right)) bad.add(what + ": THE GAME DEALT THE WRONG DAMAGE, not " + right + " to each: " + this);
        }

        @Override public String toString() { return cast + ", damage " + hit + ", attacks " + attacks; }
    }
    /** Of the last burn(). */
    private static volatile Dealt dealt;

    /** Does Ally (an AI) cast this with these life totals? "draw" when that ended the game for both sides, "won" when an X spell won it at once. */
    private static String burn(String card, String field, Formats.Spec format, int you, int ally, int rival1, int rival2, String rival1Field, String... more) throws Exception {
        boolean[] cast = { false };
        Dealt seen = dealt = new Dealt(card);
        SafeBot me = new SafeBot(d -> d.has("state") && turn(d) > 2 ? concede() : null) {
            @Override
            void saw(JsonObject m) {
                seen.listen(this);
                if ("gameOver".equals(ScriptPolicy.str(m, "type")) && m.has("cast") && m.get("cast").toString().contains(card)) cast[0] = true;
                if (!m.has("state")) return;
                JsonObject s = m.getAsJsonObject("state");
                if (s.has("stack") && s.get("stack").toString().contains(card) || count(s, "Ally", "graveyard", card) > 0) cast[0] = true;
            }
        };
        List<String> lines = new ArrayList<>(List.of("p0life=" + you, "p1life=" + ally, "p2life=" + rival1, "p3life=" + rival2, "p1hand=" + card, "p1battlefield=" + field,
                "p0battlefield=Forest", "p2battlefield=Forest" + rival1Field, "p3battlefield=Forest"));
        lines.addAll(List.of(more));
        teamGame(me, format, board(1, lines.toArray(new String[0])));
        if (cast[0] && me.gameOver != null && me.gameOver.has("draw") && me.gameOver.get("draw").getAsBoolean()) return "draw";
        // you concede in turn 3: a game that ended before that was won by the spell
        return cast[0] && card.equals("Earthquake") && me.gameOver != null && me.gameOver.get("turns").getAsInt() <= 2 ? "won" : String.valueOf(cast[0]);
    }

    static void eachPlayer() throws Exception {
        String swamps = many("Swamp", 4), mountains = many("Mountain", 10), islands = many("Island", 8), fewCards = "p0library=Forest;Forest";
        Object[][] cases = {   // the AI's card, its lands, format, life of You, the AI, Rival1, Rival2, does it cast it?, another line of the board
            { "Crushing Disappointment", swamps, null, 20, 2, 2, 20, "false" },       // each player loses 2 life
            { "Crushing Disappointment", swamps, null, 20, 6, 2, 20, "true" },
            { "Crushing Disappointment", swamps, TEAM, 4, 4, 2, 2, "false" },         // 2 for each of the two
            { "Crushing Disappointment", swamps, TEAM, 9, 9, 2, 2, "true" },
            { "Earthquake", mountains, null, 20, 4, 4, 20, "false" },                 // X damage to each player
            { "Earthquake", mountains, null, 20, 5, 4, 20, "true" },
            { "Howling Banshee", swamps, TEAM, 6, 6, 20, 20, "false" },               // each player loses 3 when it enters
            { "Howling Banshee", swamps, TEAM, 12, 12, 20, 20, "true" },
            { "Exocrine", mountains, null, 20, 4, 20, 20, "false" },                  // X damage to each player when it enters, and X is all it can pay
            { "Exocrine", mountains, null, 20, 12, 20, 20, "true" },
            { "Sunspine Lynx", many("Rootbound Crag", 4), null, 20, 4, 20, 20, "false" },   // 1 damage for each nonbasic land of yours when it enters
            { "Sunspine Lynx", many("Rootbound Crag", 4), null, 20, 12, 20, 20, "true" },
            { "Prosperity", islands, TEAM, 20, 20, 20, 20, "false", fewCards },       // each player draws X, and you have two cards left
            { "Prosperity", islands, TEAM, 20, 20, 20, 20, "true" },
        };
        List<String> bad = new ArrayList<>();
        // an ability with a counted amount: Time Bomb's counters. The second one in hand is only there for burn(), one Mountain can't cast it
        Formats.Spec arch = new Formats.Spec("constructed", "archenemy", 3, "random", "random");   // Rival2 alone against the three others
        Object[][] bombs = {   // what, format, life of You, the AI, Rival1, Rival2, counters, does it use it?
            { "no teams, you at 10, the AI at 20: 30 kills both", null, 10, 20, 40, 40, 30, "false" },
            { "no teams, you at 10, the AI at 20: 12 kills only you", null, 10, 20, 40, 40, 12, "true" },
            { "Team battle, 8 life against 10: 5 to each kills both teams", TEAM, 8, 8, 10, 10, 5, "false" },
            { "Team battle, 20 life against 10: 5 to each kills only the rivals", TEAM, 20, 20, 10, 10, 5, "true" },
            { "Archenemy, its human teammate at 3, the rival at 4: 4 kills both", arch, 3, 20, 20, 4, 4, "false" },
        };
        for (Object[] b : bombs) each(bad, "Time Bomb, " + b[0], () -> {
            String used = burn("Time Bomb", "Mountain;Time Bomb|Counters:TIME=" + b[6], (Formats.Spec) b[1], (int) b[2], (int) b[3], (int) b[4], (int) b[5], "");
            System.out.println("  Time Bomb, " + b[0] + ": used " + used);
            check(used.equals(b[7]), "used " + used + ", not " + b[7]);
        });
        // Asked directly, because the AI has its own reasons not to cast some of these. "Each player may draw up to two cards": nobody has to, so an
        // empty library is no reason against a Truce. The AI has one card in its library
        Object[][] asked = {   // the card, the AI's life, its poison counters, the X it pays, would it lose?
            { "Truce", 20, 0, 0, "false" },
            { "Temporary Truce", 20, 0, 0, "false" },
            { "Vision Skeins", 20, 0, 0, "true" },          // each player draws two
            { "Strongarm Tactics", 4, 0, 0, "true" },       // whoever discards no creature card loses 4: it can't tell, so it counts
            { "Strongarm Tactics", 5, 0, 0, "false" },
            { "Exocrine", 4, 0, 5, "true" },                // X damage to each player when it enters
            { "Exocrine", 6, 0, 5, "false" },
            { "Ichor Rats", 20, 9, 0, "true" },             // each player gets a poison counter
            { "Ichor Rats", 20, 8, 0, "false" },
        };
        for (Object[] q : asked) {
            String what = q[0] + " asked directly, the AI at " + q[1] + " life and " + q[2] + " poison, X = " + q[3];
            each(bad, what, () -> {
                Object kills = askAi(duelBoard(1, "p0life=20", "p1life=" + q[1], "p0battlefield=Forest", "p1battlefield=Forest", "p1library=Forest"), ai -> {
                    while (ai.getCardsIn(ZoneType.Library).size() > 1) ai.getZone(ZoneType.Library).remove(ai.getCardsIn(ZoneType.Library).get(0));
                    Card c = Card.fromPaperCard(StaticData.instance().getCommonCards().getCard((String) q[0]), ai);
                    ai.getZone(ZoneType.Hand).add(c);
                    forge.game.spellability.SpellAbility sa = c.getFirstSpellAbility();
                    sa.setActivatingPlayer(ai);
                    if ((int) q[3] > 0) sa.setXManaCostPaid((int) q[3]);
                    if ((int) q[2] > 0) ai.setPoisonCounters((int) q[2], ai);
                    String said = String.valueOf(forge.ai.simulation.LegalityGuard.killsOwnSide(ai, sa));
                    ai.getZone(ZoneType.Hand).remove(c);
                    return said;
                });
                System.out.println("  " + what + ": it would lose: " + kills);
                check(q[4].equals(kills), "it would lose: " + kills + ", not " + q[4]);
            });
        }
        for (Object[] c : cases) {
            String what = c[0] + (c[2] == null ? ", no teams" : ", Team battle") + ", life " + c[3] + " " + c[4] + " " + c[5] + " " + c[6] + (c.length > 8 ? ", two cards in your library" : "");
            each(bad, what, () -> {
                String cast = burn((String) c[0], (String) c[1], (Formats.Spec) c[2], (int) c[3], (int) c[4], (int) c[5], (int) c[6], "", c.length > 8 ? new String[] { (String) c[8] } : new String[0]);
                System.out.println("  " + what + ": cast " + cast);
                check(cast.equals(c[7]), "cast " + cast + ", not " + c[7]);
            });
        }
        check(bad.isEmpty(), String.valueOf(bad));
    }

    static void allyLives() throws Exception {
        Formats.Spec arch = new Formats.Spec("constructed", "archenemy", 3, "random", "random");   // Rival2 alone against the three others
        Object[][] cases = {   // what, format, life of You, Ally, Rival1, Rival2, does it cast it?
            { "Archenemy, you at 3: it would kill you", arch, 3, 20, 20, 4, false },   // your team would win, but your ally doesn't kill you
            { "Archenemy, the AI and the archenemy at 4: the AI would die too", arch, 20, 4, 20, 4, false },
            { "Archenemy, you at 20: it wins the game", arch, 20, 20, 20, 4, true },
            { "Team battle, 7 life for the two of you: 4 to each is 8", TEAM, 7, 7, 4, 4, false },
            { "Team battle, 9 life: it wins the game", TEAM, 9, 9, 4, 4, true },
            { "Team battle, 9 life against 8: they take 8 as well, it wins the game", TEAM, 9, 9, 8, 8, true },
            { "Team battle, 20 life against 9: 8 isn't enough", TEAM, 20, 20, 9, 9, false },
            { "no teams, you at 3: you are an opponent", null, 3, 20, 20, 20, true },
            { "no teams, the AI at 4 and a rival at 2: it would die too", null, 20, 4, 2, 20, false },
            { "no teams, the AI at 5 and a rival at 4: only the rival dies", null, 20, 5, 4, 20, true },
        };
        List<String> bad = new ArrayList<>();
        for (Object[] c : cases) {
            String cast = burn("Flame Rift", "Mountain;Mountain", (Formats.Spec) c[1], (int) c[2], (int) c[3], (int) c[4], (int) c[5], "");
            System.out.println("  " + c[0] + ": Flame Rift cast " + cast);
            if (!cast.equals(String.valueOf(c[6]))) bad.add(c[0] + ": cast " + cast);
        }
        // Archenemy, the third hero (Rival1) is an AI too: it may die when the AI lives and the team wins
        rival1Ai = true;
        try {
            Object[][] heroes = { { "Flame Rift", 3, 4, "true" }, { "Flame Rift", 3, 20, "false" }, { "Earthquake", 3, 10, "won" }, { "Earthquake", 3, 20, "false" } };
            for (Object[] h : heroes) {
                String what = "Archenemy, an AI teammate at " + h[1] + " and the archenemy at " + h[2] + ", " + h[0];
                String got = burn((String) h[0], many("Mountain", h[0].equals("Earthquake") ? 11 : 2), arch, 20, 20, (int) h[1], (int) h[2], "");
                System.out.println("  " + what + ": " + got);
                if (!got.equals(h[3])) bad.add(what + ": " + got + ", not " + h[3]);
            }
        } finally {
            rival1Ai = false;
        }
        // a fixed amount that Obosh doubles (mana value 3): 4 to each
        for (int ai : new int[] { 4, 5 }) {
            String fallout = burn("Volcanic Fallout", many("Mountain", 3) + ";Obosh, the Preypiercer|Tapped", null, 20, ai, 4, 20, "");
            System.out.println("  no teams, the AI at " + ai + " and a rival at 4: Volcanic Fallout with Obosh cast " + fallout);
            if (!fallout.equals(String.valueOf(ai == 5))) bad.add("Volcanic Fallout with Obosh, the AI at " + ai + " and a rival at 4: cast " + fallout);
        }
        // X damage to each: 4 kills them (8) and not the AI's own team (8 of 9); 5 or more kills both
        // Energy Field: one of the two takes nothing, so it needs all 8 (16 to the AI's own team)
        // Obosh doubles damage from odd mana values, Earthquake's is X + 1: X = 5 does 10 to 20 life, X = 6 does 24
        String mountains = many("Mountain", 10), obosh = ";Obosh, the Preypiercer|Tapped";   // it doesn't attack first
        Object[][] quakes = { { "9 life against 8", 9, 8, mountains, "", "won" }, { "20 life against 8, one of them behind Energy Field", 20, 8, mountains, ";Energy Field", "won" },
            { "9 life against 8, one of them behind Energy Field: it would lose first", 9, 8, mountains, ";Energy Field", "false" },
            { "40 life against 20, with Obosh", 40, 20, mountains + obosh, "", "won" },
            { "24 life against 20, with Obosh, X up to 7: 6 would kill both teams, 5 and 7 nobody", 24, 20, many("Mountain", 8) + obosh, "", "false" } };
        for (Object[] q : quakes) {
            String quake = burn("Earthquake", (String) q[3], TEAM, (int) q[1], (int) q[1], (int) q[2], (int) q[2], (String) q[4]);
            System.out.println("  Team battle, Earthquake with " + q[0] + ": " + quake + " (" + dealt + ")");
            if (((String) q[3]).contains("Obosh")) dealt.withObosh(bad, "Earthquake with " + q[0]);
            if (!quake.equals(q[5])) bad.add("Earthquake with " + q[0] + ": " + quake);
        }
        // the game itself, with your own Earthquake: X = 5 is mana value 6 and deals 5, X = 6 is mana value 7 and deals 12
        for (int x : new int[] { 5, 6 }) {
            Dealt yours = new Dealt("Earthquake");
            String number = String.valueOf(x);
            Doer you = new Doer(Doer.of(d -> is(d, "number") ? opt(d, number) >= 0 ? pick(d, opt(d, number)) : number(d, x) : null, "Cast Earthquake")) {
                @Override void saw(JsonObject m) { yours.listen(this); }
            };
            play(duelBoard(0, "p0life=40", "p1life=40", "p0hand=Earthquake", "p0battlefield=" + many("Mountain", 8) + obosh, "p1battlefield=Forest"), 60, new S("You", you), new S("Opponent", null));
            System.out.println("  your Earthquake with Obosh, X = " + x + ": " + yours);
            if (yours.x != x || yours.hit.size() != 2) bad.add("BOARD NOT REACHED: your Earthquake for " + x + ": " + yours + " " + you.asked);
            yours.withObosh(bad, "your Earthquake with X = " + x);
        }
        // Fault Line (XRR) with Obosh, to kill four 3/5: X = 3 has mana value 5 and does 6. X = 5 does 10 to the AI at 8 life
        List<String> needed = new ArrayList<>();
        for (int lands : new int[] { 7, 8 }) {
            needed.clear();
            String x = faultLine(lands, needed), right = "X = 3";
            System.out.println("  Fault Line with Obosh, 8 life, " + lands + " Mountains: " + x);
            if (!x.equals(right)) bad.add("Fault Line with Obosh and " + lands + " Mountains: " + x + ", not " + right);
        }
        // how much damage the AI thinks it has to deal to the 3/5
        List<String> rightNeeded = List.of("Lightning Bolt 3", "Lightning Strike 5", "Fireball 5", "Obosh 3", "Bolt of yours 5");
        System.out.println("  damage the AI needs for a 3/5 with Obosh: " + needed);
        if (!needed.equals(rightNeeded)) bad.add("damage needed for a 3/5 with Obosh: " + needed + ", not " + rightNeeded);
        check(bad.isEmpty(), String.valueOf(bad));
    }

    /** What DamageAllAi says to a Fault Line in the AI's second main phase: the X it wants, or "not cast". */
    private static String faultLine(int lands, List<String> needed) throws Exception {
        String[] got = { null };
        SafeBot you = new SafeBot(d -> turn(d) > 2 ? concede() : null) {
            private boolean listening;
            @Override
            void saw(JsonObject m) {
                Decider d = server == null ? null : Decider.forChannel(server);
                if (listening || d == null || d.game() == null) return;
                listening = true;
                Game g = d.game();
                g.subscribeToEvents(new Object() {
                    @com.google.common.eventbus.Subscribe
                    public void on(forge.game.event.GameEventTurnPhase e) {
                        forge.game.player.Player ai = g.getPhaseHandler().getPlayerTurn();
                        if (got[0] != null || e.phase() != forge.game.phase.PhaseType.MAIN2 || ai == null || !"Opponent".equals(ai.getName())) return;
                        Card c = Card.fromPaperCard(StaticData.instance().getCommonCards().getCard("Fault Line"), ai);
                        ai.getZone(ZoneType.Hand).add(c);
                        try {
                            forge.game.spellability.SpellAbility sa = c.getFirstSpellAbility();
                            sa.setActivatingPlayer(ai);
                            Method ask = Arrays.stream(forge.ai.ability.DamageAllAi.class.getDeclaredMethods()).filter(x -> x.getName().equals("checkApiLogic")).findFirst().orElseThrow();
                            ask.setAccessible(true);
                            got[0] = ((forge.ai.AiAbilityDecision) ask.invoke(new forge.ai.ability.DamageAllAi(), ai, sa)).willingToPlay() ? "X = " + sa.getXManaCostPaid() : "not cast";
                            // odd (1), even (2), odd in hand but unknown with X, a creature in play (5), and yours: Obosh isn't on your side
                            forge.game.player.Player foe = ai.getOpponents().get(0);
                            Card target = foe.getCreaturesInPlay().get(0), hers = ai.getCreaturesInPlay().get(0);
                            for (String s : List.of("Lightning Bolt", "Lightning Strike", "Fireball")) needed.add(s + " " + need(target, inHand(s, ai)));
                            needed.add("Obosh " + need(target, hers));
                            needed.add("Bolt of yours " + need(hers, inHand("Lightning Bolt", foe)));
                        } catch (Throwable x) { got[0] = "FAILED " + x; x.printStackTrace(System.out); }
                        finally { ai.getZone(ZoneType.Hand).remove(c); }
                    }
                });
            }
        };
        play(duelBoard(1, "p0life=40", "p1life=8", "p1battlefield=Obosh, the Preypiercer;" + many("Mountain", lands), "p0battlefield=Forest;" + many("Siege Mastodon", 4)),
                60, new S("You", you), new S("Opponent", null));
        return String.valueOf(got[0]);
    }

    private static Card inHand(String name, forge.game.player.Player p) {
        Card c = Card.fromPaperCard(StaticData.instance().getCommonCards().getCard(name), p);
        c.setLastKnownZone(p.getZone(ZoneType.Hand));   // not put there: the game goes on without it
        return c;
    }

    private static int need(Card target, Card source) { return forge.ai.ComputerUtilCombat.getEnoughDamageToKill(target, 20, source, false); }

    /** Asks this about the AI ("Opponent") in its second main phase, on its own thread. */
    private static Object askAi(List<String> board, java.util.function.Function<forge.game.player.Player, Object> question) throws Exception {
        Object[] got = { null };
        SafeBot you = new SafeBot(d -> turn(d) > 2 ? concede() : null) {
            private boolean listening;
            @Override
            void saw(JsonObject m) {
                Decider d = server == null ? null : Decider.forChannel(server);
                if (listening || d == null || d.game() == null) return;
                listening = true;
                Game g = d.game();
                g.subscribeToEvents(new Object() {
                    @com.google.common.eventbus.Subscribe
                    public void on(forge.game.event.GameEventTurnPhase e) {
                        forge.game.player.Player ai = g.getPhaseHandler().getPlayerTurn();
                        if (got[0] != null || e.phase() != forge.game.phase.PhaseType.MAIN2 || ai == null || !"Opponent".equals(ai.getName())) return;
                        try { got[0] = question.apply(ai); }
                        catch (Throwable x) { got[0] = "FAILED " + x; x.printStackTrace(System.out); }
                    }
                });
            }
        };
        JsonObject r = play(board, 60, new S("You", you), new S("Opponent", null));
        check(got[0] != null, "THE AI WAS NEVER ASKED: the game ended before its second main phase: " + r);
        return got[0];
    }

    static void doubleStrike() throws Exception {
        Object[][] cases = {   // the AI's blocker (tapped: it doesn't attack first), what else it has, what you have, damage to your 3/5
            { "Mirran Crusader", "", "", 4 },                        // 2/2 double strike, mana value 3
            { "Mirran Crusader", ";Furnace of Rath", "", 8 },
            { "Mirran Crusader", ";Obosh, the Preypiercer|Tapped", "", 8 },
            { "Mirran Crusader", "", ";Lashknife Barrier", 2 },      // 1 less for each strike
            { "Centaur Courser", ";Obosh, the Preypiercer|Tapped", "", 6 },   // 3/3, one strike
        };
        List<String> bad = new ArrayList<>();
        for (Object[] c : cases) {
            Object got = askAi(duelBoard(1, "p0life=40", "p1life=40", "p0battlefield=Forest;Siege Mastodon" + c[2], "p1battlefield=Forest;" + c[0] + "|Tapped" + c[1]), ai -> {
                Card attacker = null, blocker = null;
                for (Card x : ai.getOpponents().get(0).getCreaturesInPlay()) if (x.getName().equals("Siege Mastodon")) attacker = x;
                for (Card x : ai.getCreaturesInPlay()) if (x.getName().equals(c[0])) blocker = x;
                return forge.ai.ComputerUtilCombat.dealsDamageAsBlocker(attacker, blocker);
            });
            System.out.println("  " + c[0] + c[1] + " blocks Siege Mastodon" + c[2] + ": the AI expects " + got + " damage");
            if (!c[3].equals(got)) bad.add("" + c[0] + c[1] + " against Siege Mastodon" + c[2] + ": " + got + ", not " + c[3]);
        }
        check(bad.isEmpty(), String.valueOf(bad));
    }

    // ------------------------------------------------------------------ "target opponent"

    static void targetOpponent() throws Exception {
        patched(() -> {
            String[] todo = { "Cast The Torment of Gollum", "Cast Down for Repairs", "Cast Dispossess", "Activate Rag Man", "Activate Dread Rider", "Activate Pilfering Imp", "Activate Corpse Traders" };
            List<String> bad = new ArrayList<>();
            Map<String, String> offered = new java.util.TreeMap<>();
            List<String> avatar = new ArrayList<>();
            Doer[] self = { null };
            Doer you = self[0] = Doer.of(d -> {
                if (is(d, "attack")) return pick(d);   // nobody: Rival1 loses life to Dread Rider only
                if (opt(d, "Rival1") < 0 || !is(d, "target")) return null;
                offered.put(todo[self[0].step[0] - 1], labels(d));
                if (avatar.isEmpty()) {
                    // the Vanguard card can't be put on a board: its trigger is built for you and asked in this game
                    Decider me = Decider.forChannel(self[0].server);
                    Card c = Card.fromPaperCard(new forge.item.PaperCard(rulesOf("Orcish Squatters Avatar"), "???", forge.card.CardRarity.Special), me.player());
                    forge.game.spellability.SpellAbility sa = c.getTriggers().get(0).ensureAbility();
                    sa.setActivatingPlayer(me.player());
                    for (forge.game.player.Player p : me.game().getPlayers()) if (sa.canTarget(p)) avatar.add(p.getName());
                }
                return pick(d, opt(d, "Rival1"));
            }, todo);
            teamGame(you, TEAM, board(0, "p0life=30", "p1life=30", "p2life=30", "p3life=30", "p0hand=The Torment of Gollum;Down for Repairs;Dispossess",
                    "p0battlefield=" + many("Swamp", 24) + ";Rag Man;Dread Rider;Pilfering Imp;Corpse Traders", "p0graveyard=Grizzly Bears;Hill Giant",
                    "p1battlefield=Mountain", "p2battlefield=Mountain", "p2hand=Craw Wurm;Craw Wurm;Craw Wurm;Craw Wurm;Craw Wurm;Craw Wurm", "p3battlefield=Mountain"));
            offered.put("Orcish Squatters Avatar", String.join(" | ", avatar) + " | ");
            offered.forEach((c, l) -> System.out.println("  " + c + ": " + l));
            check(offered.size() == todo.length + 1, "every card asked for its target: " + offered.keySet() + " " + you.asked);
            for (Map.Entry<String, String> e : offered.entrySet()) {
                List<String> who = List.of(e.getValue().split(" \\| "));
                check(who.contains("Rival1") && who.contains("Rival2"), e.getKey() + " offers both opponents: " + who);
                if (who.contains("You") || who.contains("Ally")) bad.add(e.getKey() + ": " + who);
            }
            check(bad.isEmpty(), "\"target opponent\" offers your own side: " + bad);
            int left = player(you.end[0], "Rival1").get("life").getAsInt();
            check(left == 27, "and it works: Dread Rider took 3 life: " + left);
        }, "t/the_torment_of_gollum", "d/down_for_repairs", "d/dispossess", "r/rag_man", "d/dread_rider", "p/pilfering_imp", "c/corpse_traders", "o/orcish_squatters_avatar");
    }

    // ------------------------------------------------------------------ the AI's "tap all" triggers

    static void aiTapsEnemies() throws Exception {
        Object[][] cases = {   // the AI's hand, its board, your creatures, does it cast it?
            { "Githzerai Monk", many("Plains", 5), "Hill Giant", true },
            { "Subjugator Angel", many("Plains", 6), "Hill Giant", true },
            { "Thundermare", many("Mountain", 6), many("Hill Giant", 3), true },                          // taps all others: yours are more
            { "Thundermare", many("Mountain", 6) + ";" + many("Wall of Stone", 3), "Hill Giant", false },  // here it would tap mostly its own
            { "Githzerai Monk", many("Plains", 5), "", true },                                             // nothing to tap, nothing to lose
            { "Subjugator Angel", many("Plains", 6), "", true },
            { "Thundermare", many("Mountain", 6) + ";" + many("Wall of Stone", 3), "", false },            // only its own to tap
            { "Tempest Caller", many("Island", 4), "Leyline of Sanctity;Hill Giant", true },               // nobody can be targeted: its trigger does nothing
            { "Oblivion Ring", many("Plains", 3), "", false },                                             // nothing to exile: it still waits
            { "Oblivion Ring", many("Plains", 3), "Hill Giant", true },
            { "Banisher Priest", many("Plains", 3), "", false },                                           // a creature that is cast for its target waits too
            { "Gulf Squid", many("Island", 4), "Leyline of Sanctity;Hill Giant", false },                  // "target player": only itself is left, and its own lands
            { "Silt Crawler", many("Forest", 3), "Hill Giant", true },                                     // taps only its own lands: a small price, as before
        };
        patched(() -> {
            List<String> bad = new ArrayList<>();
            for (Object[] c : cases) {
                boolean[] cast = { false };
                Bot you = new SafeBot(d -> turn(d) > 2 ? concede() : null) {
                    @Override
                    void saw(JsonObject m) {
                        if (m.has("state")) for (String z : List.of("battlefield", "graveyard")) if (count(m.getAsJsonObject("state"), "Opponent", z, (String) c[0]) > 0) cast[0] = true;
                    }
                };
                play(duelBoard(1, "p0life=20", "p1life=20", "p1hand=" + c[0], "p1battlefield=" + c[1], "p0battlefield=Forest;" + c[2]), 60, new S("You", you), new S("Opponent", null));
                System.out.println("  " + c[0] + " with " + c[1] + " against " + c[2] + ": cast " + cast[0]);
                if (cast[0] != (boolean) c[3]) bad.add(c[0] + " against " + c[2] + ": cast by the AI: " + cast[0]);
            }
            check(bad.isEmpty(), String.valueOf(bad));
        }, "s/silt_crawler");
    }

    /** Ally (an AI) has this in hand: what you see when its turn ends, or null when it didn't cast it. */
    private static JsonObject tapper(Formats.Spec format, String card, String field, String you, String rival1, String rival2) throws Exception {
        SafeBot me = new SafeBot(d -> d.has("state") && turn(d) > 2 ? concede() : null);
        teamGame(me, format, board(1, "p0life=20", "p1life=20", "p2life=20", "p3life=" + (format == TEAM ? 20 : 40), "p1hand=" + card, "p1battlefield=" + field,
                "p0battlefield=Forest" + you, "p2battlefield=Forest" + rival1, "p3battlefield=Forest" + rival2));
        for (String z : List.of("battlefield", "graveyard")) if (count(me.end[0], "Ally", z, card) > 0) return me.end[0];
        return null;
    }

    static void aiTapsMost() throws Exception {
        List<String> bad = new ArrayList<>();
        String giants = ";" + many("Hill Giant", 3), walls = ";" + many("Wall of Stone", 3), giant = ";Hill Giant";
        // Rival2 has the most life and nothing to tap; Rival1 has the most creatures. The trigger, and a sorcery
        for (String[] c : new String[][] { { "Tempest Caller", many("Island", 4) }, { "Sleep", many("Island", 4) + ";Craw Wurm" } }) {
            JsonObject end = tapper(null, c[0], c[1], giant, giants, "");
            String what = c[0] + ": " + (end == null ? "never cast" : "tapped of Rival1's " + tapped(end, "Rival1", "Hill Giant") + ", of yours " + tapped(end, "You", "Hill Giant"));
            System.out.println("  " + what);
            if (end == null || tapped(end, "Rival1", "Hill Giant") != 3 || tapped(end, "You", "Hill Giant") != 0) bad.add(what);
        }
        // no target: every opponent counts, and Rival2, with the most life, still has nothing
        String plains = many("Plains", 3) + ";Savannah Lions";
        JsonObject light = tapper(null, "Blinding Light", plains, giant, giants, "");
        System.out.println("  Blinding Light, four against none: " + (light == null ? "never cast" : "tapped " + tapped(light, "Rival1", "Hill Giant") + " and " + tapped(light, "You", "Hill Giant")));
        if (light == null || tapped(light, "Rival1", "Hill Giant") != 3 || tapped(light, "You", "Hill Giant") != 1) bad.add("Blinding Light wasn't cast against four creatures of two opponents");
        boolean own = tapper(null, "Blinding Light", plains + ";" + many("Wall of Stone", 4), giant, giant, giant) != null;
        System.out.println("  Blinding Light, three against its own four: cast " + own);
        if (own) bad.add("Blinding Light was cast although it taps more of the AI's own creatures");
        // its only attacker is tapped as well: no use; with a white one left over it is cast
        for (boolean lions : new boolean[] { false, true }) {
            boolean cast = tapper(null, "Blinding Light", many("Plains", 3) + ";Hill Giant" + (lions ? ";Savannah Lions" : ""), giant, giants, "") != null;
            System.out.println("  Blinding Light, its attackers Hill Giant" + (lions ? " and Savannah Lions" : "") + ": cast " + cast);
            if (cast != lions) bad.add("Blinding Light with " + (lions ? "a white attacker left over" : "only a nonwhite attacker") + ": cast " + cast);
        }
        // Sleep when players can't be targeted: nobody at all, then only you
        String sanctity = ";Leyline of Sanctity", sleeper = many("Island", 4) + ";Craw Wurm";
        boolean nobody = tapper(null, "Sleep", sleeper, giant + sanctity, giants + sanctity, sanctity) != null;
        System.out.println("  Sleep, no opponent can be targeted: cast " + nobody);
        if (nobody) bad.add("Sleep was cast although no opponent can be targeted");
        JsonObject onlyYou = tapper(null, "Sleep", sleeper, giant, giants + sanctity, sanctity);
        System.out.println("  Sleep, only you can be targeted: " + (onlyYou == null ? "never cast" : "tapped of yours " + tapped(onlyYou, "You", "Hill Giant")));
        if (onlyYou == null || tapped(onlyYou, "You", "Hill Giant") != 1) bad.add("Sleep wasn't cast on the only opponent it can target");
        Object[][] cases = {   // format, Ally's board, yours, Rival1's, Rival2's, does Ally cast Thundermare (taps all other creatures)?
            { "four players, one creature each against its two", null, ";" + many("Wall of Stone", 2), giant, giant, giant, true },
            { "four players, one creature each against its four", null, ";" + many("Wall of Stone", 4), giant, giant, giant, false },
            { "Team battle, your three creatures against the rivals' two", TEAM, "", walls, giant, giant, false },
            { "Team battle, you have none", TEAM, "", "", giant, giant, true },
        };
        for (Object[] c : cases) {
            boolean cast = tapper((Formats.Spec) c[1], "Thundermare", many("Mountain", 6) + c[2], (String) c[3], (String) c[4], (String) c[5]) != null;
            System.out.println("  Thundermare, " + c[0] + ": cast " + cast);
            if (cast != (boolean) c[6]) bad.add("Thundermare, " + c[0] + ": cast " + cast);
        }
        check(bad.isEmpty(), String.valueOf(bad));
    }

    // ------------------------------------------------------------------ AI-1

    /** The choice itself, asked in the AI's second main phase: running out of time for real depends on the PC (aiTimingMain does that). */
    static void aiOutOfTime() throws Exception {
        List<String> got = java.util.Collections.synchronizedList(new ArrayList<>());
        boolean[] watching = { false };
        SafeBot you = new SafeBot(d -> turn(d) > 4 ? concede() : null) {
            @Override
            void saw(JsonObject m) {
                Decider d = server == null ? null : Decider.forChannel(server);
                if (watching[0] || d == null || d.game() == null) return;
                watching[0] = true;
                Game g = d.game();
                g.subscribeToEvents(new Object() {
                    @com.google.common.eventbus.Subscribe
                    public void on(forge.game.event.GameEventTurnPhase e) {
                        forge.game.player.Player ai = g.getPhaseHandler().getPlayerTurn();
                        if (!got.isEmpty() || e.phase() != forge.game.phase.PhaseType.MAIN2 || ai == null || !"Opponent".equals(ai.getName())) return;
                        try { outOfTime(ai, got); } catch (Throwable x) { got.add("FAILED " + x); x.printStackTrace(System.out); }
                    }
                });
            }
        };
        play(duelBoard(1, "p0life=20", "p1life=20", "p1battlefield=Isamaru, Hound of Konda;Plains;Forest;Forest;Mountain", "p0battlefield=Forest"),
                60, new S("You", you), new S("Opponent", null));
        System.out.println("  " + got);
        check(got.equals(List.of("Grizzly Bears", "null", "Grizzly Bears", "Llanowar Elves", "Grizzly Bears", "Grizzly Bears", "null", "null", "Grizzly Bears", "Grizzly Bears", "out of time")), "a second Isamaru first, a second Isamaru alone, a Shock without a target first, "
                + "Elves chosen by the comparison, a second Isamaru chosen by it; after an error in the comparison: a second Isamaru first, another error; no time left for comparing in a response: a second Isamaru, Bears; time runs out in that comparison: Bears, a second Isamaru: " + got);
    }

    /** A spell of this card during whose comparison the AI's time runs out. */
    private static forge.game.spellability.SpellAbility lateSpell(Card c) throws Exception {
        java.lang.reflect.Constructor<?> k = forge.util.AITimeoutTracker.Expired.class.getDeclaredConstructor();
        k.setAccessible(true);
        RuntimeException expired = (RuntimeException) k.newInstance();
        return new forge.game.ability.SpellApiBased(forge.game.ability.ApiType.Draw, c, new forge.game.cost.Cost(c.getManaCost(), true), null, new HashMap<>(Map.of("NumCards", "1"))) {
            @Override
            public boolean usesTargeting() {
                if (Arrays.stream(Thread.currentThread().getStackTrace()).anyMatch(f -> f.getMethodName().equals("refineWithFlatMonteCarlo"))) throw expired;
                return super.usesTargeting();
            }
        };
    }

    private static void outOfTime(forge.game.player.Player ai, List<String> got) throws Exception {
        forge.ai.AiController brain = ((forge.ai.PlayerControllerAi) ai.getController()).getAi();
        Method choose = forge.ai.AiController.class.getDeclaredMethod("playWhenOutOfTime", List.class);
        java.lang.reflect.Field compared = forge.ai.AiController.class.getDeclaredField("lastFlatMcResult");
        java.lang.reflect.Constructor<?> result = forge.ai.simulation.FlatMonteCarloPicker.Result.class.getDeclaredConstructor(forge.game.spellability.SpellAbility.class,
                boolean.class, boolean.class, int.class, int.class, long.class, String.class);
        choose.setAccessible(true); compared.setAccessible(true); result.setAccessible(true);
        Object before = compared.get(brain);
        List<Card> added = new ArrayList<>();
        Map<String, forge.game.spellability.SpellAbility> play = new HashMap<>();
        try {
            for (String n : List.of("Isamaru, Hound of Konda", "Grizzly Bears", "Llanowar Elves", "Shock")) {
                Card c = Card.fromPaperCard(StaticData.instance().getCommonCards().getCard(n), ai);
                ai.getZone(ZoneType.Hand).add(c);
                added.add(c);
                play.put(n.split(",")[0], c.getFirstSpellAbility());
            }
            String[][] asked = { { "", "Isamaru", "Grizzly Bears" }, { "", "Isamaru" }, { "", "Shock", "Grizzly Bears" }, { "Llanowar Elves", "Grizzly Bears", "Llanowar Elves" }, { "Isamaru", "Isamaru", "Grizzly Bears" } };
            for (String[] a : asked) {
                compared.set(brain, a[0].isEmpty() ? null : result.newInstance(play.get(a[0]), false, true, 2, 2, 0L, "test"));
                List<forge.game.spellability.SpellAbility> approved = new ArrayList<>();
                for (int i = 1; i < a.length; i++) approved.add(play.get(a[i]));
                forge.game.spellability.SpellAbility sa = (forge.game.spellability.SpellAbility) choose.invoke(brain, approved);
                got.add(sa == null ? "null" : sa.getHostCard().getName());
            }
            // the same after an error in the comparison; no list at all is an error inside the fallback: pass, nothing thrown
            Method failed = forge.ai.AiController.class.getDeclaredMethod("playAfterFailedComparison", List.class);
            failed.setAccessible(true);
            compared.set(brain, null);
            for (List<?> approved : Arrays.asList(List.of(play.get("Isamaru"), play.get("Grizzly Bears")), null)) {
                Object sa = failed.invoke(brain, approved);
                got.add(sa == null ? "null" : ((forge.game.spellability.SpellAbility) sa).getHostCard().getName());
            }
            // a response with this turn's time for comparing used up: the guard counts there too
            Method respond = Arrays.stream(forge.ai.AiController.class.getDeclaredMethods()).filter(m -> m.getName().equals("chooseReactively")).findFirst().orElseThrow();
            java.lang.reflect.Field turn = forge.ai.AiController.class.getDeclaredField("flatMcTurn"), spent = forge.ai.AiController.class.getDeclaredField("flatMcTurnSpentNanos");
            respond.setAccessible(true); turn.setAccessible(true); spent.setAccessible(true);
            Object turnBefore = turn.get(brain), spentBefore = spent.get(brain);
            try {
                turn.set(brain, ai.getGame().getPhaseHandler().getTurn());
                spent.set(brain, Long.MAX_VALUE / 2);
                for (String n : List.of("Isamaru", "Grizzly Bears")) {
                    Object sa = respond.invoke(brain, forge.ai.simulation.FlatMonteCarloPicker.Mode.RESPOND, List.of(), play.get(n), null, null);
                    got.add(sa == null ? "null" : ((forge.game.spellability.SpellAbility) sa).getHostCard().getName());
                }
                // time runs out during the comparison: the first play the guard accepts, and only with none a pass
                spent.set(brain, 0L);
                for (String n : List.of("Grizzly Bears", "Isamaru")) {
                    forge.game.spellability.SpellAbility late = lateSpell(added.stream().filter(c -> c.getName().startsWith(n)).findFirst().orElseThrow());
                    late.setActivatingPlayer(ai);
                    try {
                        Object sa = respond.invoke(brain, forge.ai.simulation.FlatMonteCarloPicker.Mode.RESPOND, List.of(), late, null, null);
                        got.add(sa == null ? "null" : ((forge.game.spellability.SpellAbility) sa).getHostCard().getName());
                    } catch (java.lang.reflect.InvocationTargetException x) {
                        got.add(x.getCause() instanceof forge.util.AITimeoutTracker.Expired ? "out of time" : "FAILED " + x.getCause());
                    }
                }
            } finally {
                turn.set(brain, turnBefore);
                spent.set(brain, spentBefore);
            }
        } finally {
            compared.set(brain, before);
            for (Card c : added) ai.getZone(ZoneType.Hand).remove(c);
        }
    }

    // ------------------------------------------------------------------ A51, D20

    static void band() throws Exception {
        List<String> bad = new ArrayList<>();
        for (int c = 0; c < 3; c++) {
            boolean form = c == 0, banders = c < 2;
            List<String> asked = new ArrayList<>();
            SafeBot you = new SafeBot(d -> {
                if (is(d, "attack")) {
                    List<Integer> ids = new ArrayList<>();
                    for (JsonElement e : d.getAsJsonArray("options")) ids.add(e.getAsJsonObject().get("id").getAsInt());
                    return pick(d, ids.stream().mapToInt(i -> i).toArray());
                }
                if (is(d, "assignDamage")) {   // yours to split, also all of it on one: "Auto" kills both
                    asked.add("assignDamage: " + prompt(d) + " [" + labels(d) + "]");
                    JsonObject all = new JsonObject(), r = new JsonObject();
                    all.addProperty(String.valueOf(opt(d, "Benalish Hero")), d.get("total").getAsInt());
                    r.addProperty("seq", d.get("seq").getAsInt());
                    r.add("amounts", all);
                    return r;
                }
                if (prompt(d).toLowerCase().contains("band")) {
                    asked.add(prompt(d) + " [" + labels(d) + "]");
                    return form ? pick(d, opt(d, "Benalish Hero"), opt(d, "Grizzly Bears")) : pick(d);
                }
                if (!is(d, "priority")) asked.add(ScriptPolicy.str(d, "kind") + ": " + prompt(d) + " [" + labels(d) + "]");
                return d.has("state") && turn(d) > 2 ? concede() : null;
            });
            Set<String> bands = new java.util.TreeSet<>();   // what the defender sees when it chooses its blocks
            Bot opp = new SafeBot(d -> {
                if (!is(d, "block")) return null;
                for (JsonElement e : d.getAsJsonObject("state").getAsJsonArray("combat")) {
                    JsonObject a = e.getAsJsonObject();
                    if (a.has("band")) for (JsonElement id : a.getAsJsonArray("band")) for (JsonElement o : d.getAsJsonObject("state").getAsJsonArray("combat"))
                        if (o.getAsJsonObject().get("id").getAsInt() == id.getAsInt()) bands.add(ScriptPolicy.str(a, "name") + " with " + ScriptPolicy.str(o.getAsJsonObject(), "name"));
                }
                return opt(d, "blocks Grizzly Bears") >= 0 ? pick(d, opt(d, "blocks Grizzly Bears")) : null;
            });
            play(duelBoard(0, "p0life=20", "p1life=20", "p0battlefield=Forest;Grizzly Bears;" + (banders ? "Benalish Hero" : "Eager Cadet"), "p1battlefield=Mountain;Hill Giant"),
                    60, new S("You", you), new S("Opponent", opp));
            int life = player(you.end[0], "Opponent").get("life").getAsInt();
            System.out.println("  case " + c + ": life " + life + " " + asked + ", the defender sees " + bands);
            String board = "case " + c + ": ";
            if (!bands.equals(form ? Set.of("Benalish Hero with Grizzly Bears", "Grizzly Bears with Benalish Hero") : Set.of())) bad.add(board + "the defender sees who is in a band: " + bands);
            if (asked.stream().anyMatch(s -> s.contains("as a band")) != banders) bad.add(board + "asked about a band: " + asked);
            if (life != (form ? 20 : 19)) bad.add(board + (form ? "the band is blocked as one: no damage got through: " : "separate attackers: the 1/1 got through: ") + life);
            int hero = count(you.end[0], "You", "graveyard", "Benalish Hero"), bears = count(you.end[0], "You", "graveyard", "Grizzly Bears"), giant = count(you.end[0], "Opponent", "graveyard", "Hill Giant");
            System.out.println("    in the graveyards: your Hero " + hero + ", your Bears " + bears + ", their Hill Giant " + giant);
            if (form && (hero != 1 || bears != 0 || giant != 1)) bad.add(board + "3 damage from both kills the 3/3, and you put its 3 on the Hero alone: dead Hero " + hero + ", Bears " + bears + ", Giant " + giant);
        }
        check(bad.isEmpty(), String.valueOf(bad));
    }

    // ------------------------------------------------------------------ B18

    static void handPlayed() throws Exception {
        Doer loam = Doer.of(d -> {
            for (String t : List.of("Serra Angel", "Craw Wurm")) if (opt(d, t) >= 0 && prompt(d).toLowerCase().contains("target") || prompt(d).contains("For each player") && opt(d, t) >= 0) return pick(d, opt(d, t));
            return null;
        }, "Cast Afterlife from the Loam");
        play(duelBoard(0, "p0life=20", "p1life=20", "p0hand=Afterlife from the Loam", "p0battlefield=" + many("Swamp", 8), "p0graveyard=Serra Angel", "p1graveyard=Craw Wurm", "p1battlefield=Mountain"),
                60, new S("You", loam), new S("Opponent", null));
        System.out.println("  Afterlife from the Loam: " + loam.asked);
        check(count(loam.end[0], "You", "battlefield", "Serra Angel") == 1 && count(loam.end[0], "You", "battlefield", "Craw Wurm") == 1, "one creature from each graveyard, both yours");
        check(player(loam.end[0], "You").getAsJsonArray("battlefield").toString().contains("Zombie"), "and they are Zombies");

        Doer jaws = Doer.of(d -> null, "Cast Wall of Omens", "Cast Grizzly Bears");
        play(duelBoard(0, "p0life=20", "p1life=20", "p0hand=Wall of Omens;Grizzly Bears", "p0battlefield=Jaws of Defeat;Plains;Plains;Forest;Forest", "p1battlefield=Mountain"),
                60, new S("You", jaws), new S("Opponent", null));
        int life = player(jaws.end[0], "Opponent").get("life").getAsInt();
        System.out.println("  Jaws of Defeat: opponent at " + life + " " + jaws.asked);
        check(jaws.step[0] == 2 && life == 16, "a 0/4 costs them 4 and a 2/2 nothing: " + life);
    }

    // ------------------------------------------------------------------ D89, D90

    static void typeOrder() throws Exception {
        String lands = many("Mountain", 3) + ";" + many("Forest", 3) + ";" + many("Island", 3);
        Object[][] cases = {   // in play first, hand (cast in this order), the permanent looked at, its land types, the mana it makes
            { "Blood Moon", "Song of the Dryads", "Serra Angel", "Mountain", "R" },
            { "", "Song of the Dryads;Blood Moon", "Serra Angel", "Mountain", "R" },
            { "Harbinger of the Seas", "Imprisoned in the Moon", "Serra Angel", "Island", null },
            { "", "Song of the Dryads", "Serra Angel", "Forest", "G" },
            // neither changes what the other one applies to: the newer one wins
            { "Blood Moon", "Spreading Seas", "Reflecting Pool", "Island", "U" },
            { "", "Spreading Seas;Blood Moon", "Reflecting Pool", "Mountain", "R" },
        };
        List<String> bad = new ArrayList<>();
        for (Object[] c : cases) {
            String[] cast = ((String) c[1]).split(";");
            String[] todo = Arrays.stream(cast).map(s -> "Cast " + s).toArray(String[]::new);
            String[] got = { "?", "?" };
            Bot[] self = { null };
            boolean[] done = { false };
            Doer you = Doer.of(d -> opt(d, (String) c[2]) >= 0 ? pick(d, opt(d, (String) c[2])) : null, todo);
            Bot opp = new SafeBot(d -> {
                if (!done[0] && turn(d) == 3 && you.step[0] == cast.length) {   // the next turn: everything has resolved and been counted again
                    done[0] = true;
                    for (Card k : Decider.forChannel(self[0].server).game().getCardsIn(ZoneType.Battlefield)) if (k.getPaperCard() != null && k.getPaperCard().getName().equals(c[2])) {
                        List<String> types = new ArrayList<>();
                        for (String s : List.of("Plains", "Island", "Swamp", "Mountain", "Forest")) if (k.getType().hasSubtype(s)) types.add(s);
                        got[0] = String.join(" ", types);
                        StringBuilder mana = new StringBuilder();
                        for (forge.game.spellability.SpellAbility sa : k.getManaAbilities()) mana.append(sa.getManaPart() == null ? "-" : sa.getManaPart().getOrigProduced());
                        got[1] = mana.toString();
                    }
                }
                return null;
            });
            self[0] = opp;
            play(duelBoard(0, "p0life=20", "p1life=20", "p0hand=" + c[1], "p0battlefield=" + lands + (c[0].equals("") ? "" : ";" + c[0]) + ";" + c[2], "p1battlefield=Mountain", "p1hand=Shock"),
                    60, new S("You", you), new S("Opponent", opp));
            String what = "[" + c[0] + "] then " + c[1] + " on " + c[2] + ": " + got[0] + ", makes " + got[1];
            System.out.println("  " + what);
            if (!c[3].equals(got[0]) || c[4] != null && !c[4].equals(got[1])) bad.add(what + " (expected " + c[3] + ", " + c[4] + ") " + you.asked);
        }
        check(bad.isEmpty(), String.valueOf(bad));
    }

    // ------------------------------------------------------------------ NC-1c, CA-12

    /** Trigger ids used by two different cards of this game. */
    private static int repeatedIds(Game g) {
        Map<Integer, Integer> host = new HashMap<>();
        Set<Integer> repeated = new HashSet<>();
        for (Card c : g.getCardsInGame()) for (Trigger t : c.getTriggers()) {
            Integer other = host.put(t.getId(), c.getId());
            if (other != null && other != c.getId()) repeated.add(t.getId());
        }
        return repeated.size();
    }

    static void simIds() throws Exception {
        int[] seen = { 0, 0, 0, 0 };   // repeated in the copy, in the real game before and after, triggers in the copy
        int[] step = { 0 }, life = { 0, 0 };
        Bot[] self = { null };
        Bot you = new SafeBot(d -> {
            if (!is(d, "priority") || !stackEmpty(d)) return null;
            if (step[0]++ == 0) {
                Game g = Decider.forChannel(self[0].server).game();
                seen[1] = repeatedIds(g);
                for (int i = 0; i < 20; i++) {
                    Game copy = new forge.ai.simulation.GameCopier(g).makeCopy();
                    seen[0] += repeatedIds(copy);
                    seen[3] = (int) copy.getCardsIn(ZoneType.Battlefield).stream().filter(c -> c.getName().equals("Soul Warden") && !c.getTriggers().isEmpty()).count();
                }
                seen[2] = repeatedIds(g);
                life[0] = player(d.getAsJsonObject("state"), "You").get("life").getAsInt();
                return pick(d, opt(d, "Cast Grizzly Bears"));
            }
            life[1] = player(d.getAsJsonObject("state"), "You").get("life").getAsInt();
            return concede();
        });
        self[0] = you;
        play(duelBoard(0, "p0life=20", "p1life=20", "p0hand=Grizzly Bears", "p0battlefield=Forest;Forest;" + many("Soul Warden", 30), "p1battlefield=Mountain;" + many("Zulaport Cutthroat", 10)),
                90, new S("You", you), new S("Opponent", null));
        System.out.println("  repeated ids: copies " + seen[0] + ", real game before " + seen[1] + " after " + seen[2] + "; Wardens in the copy " + seen[3] + "; life " + life[0] + " -> " + life[1]);
        check(seen[3] == 30, "the copy has the Wardens and their triggers: " + seen[3]);
        check(seen[0] == 0 && seen[1] == 0 && seen[2] == 0, "no trigger id is used by two cards, in 20 copies or the real game");
        check(life[1] - life[0] == 30, "after 20 copies every Soul Warden of the real game still triggers: +" + (life[1] - life[0]));
    }

    static void miracleBeside() throws Exception {
        AtomicInteger others = new AtomicInteger();
        boolean[] stop = { false };
        List<Thread> beside = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            final int n = i;
            Thread t = new Thread(() -> {
                for (long seed = 100 * n; !stop[0]; seed++) {
                    try {
                        LiveGame.play(LiveTests.decksDir(), List.of(new LiveGame.Seat("A", "mono-green.dck", null), new LiveGame.Seat("B", "mono-red.dck", null)), seed, null,
                                forge.game.GameType.Constructed, 12, 60);
                        others.incrementAndGet();
                    } catch (Exception e) { System.out.println("  beside: " + e); }
                }
            }, "beside-" + i);
            t.setDaemon(true);
            t.start();
            beside.add(t);
        }
        int ok = 0;
        List<String> failed = new ArrayList<>();
        try {
            for (int i = 0; i < 30; i++) {
                Doer you = Doer.of(d -> {
                    if (opt(d, "Opponent") >= 0) return pick(d, opt(d, "Opponent"));
                    if (is(d, "confirm") && opt(d, "Yes") >= 0) return pick(d, opt(d, "Yes"));
                    return null;
                }, "Cast Reach Through Mists");
                play(duelBoard(0, "p0life=20", "p1life=20", "p0hand=Reach Through Mists", "p0battlefield=Island;Mountain", "p0library=" + many("Thunderous Wrath", 10), "p1battlefield=Mountain"),
                        60, new S("You", you), new S("Opponent", null));
                int life = player(you.end[0], "Opponent").get("life").getAsInt();
                if (life == 15) ok++; else failed.add("try " + i + ": life " + life + " " + you.asked);
            }
        } finally {
            stop[0] = true;
            for (Thread t : beside) t.join(70000);
        }
        System.out.println("  miracles cast: " + ok + " of 30, " + others.get() + " other games finished beside them; failed: " + failed);
        check(others.get() >= 2, "other games ran");
        check(ok == 30, "every miracle was offered and cast: " + failed);
    }
}
