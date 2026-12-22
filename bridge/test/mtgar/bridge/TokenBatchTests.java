// mtg-ar bridge tests. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.BoardsQaTests.Bot;
import static mtgar.bridge.BoardsQaTests.S;
import static mtgar.bridge.BoardsQaTests.concede;
import static mtgar.bridge.BoardsQaTests.count;
import static mtgar.bridge.BoardsQaTests.is;
import static mtgar.bridge.BoardsQaTests.many;
import static mtgar.bridge.BoardsQaTests.opt;
import static mtgar.bridge.BoardsQaTests.pick;
import static mtgar.bridge.BoardsQaTests.play;
import static mtgar.bridge.BoardsQaTests.player;
import static mtgar.bridge.BoardsQaTests.stackEmpty;
import static mtgar.bridge.BoardsQaTests.turn;
import static mtgar.bridge.LiveTests.check;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import forge.game.Game;

/**
 * 0.3.3 (GitHub issue 6): 11 copies of Mondrak, Glory Dominus and "create three 1/1 tokens" = 6,144 tokens, made one at a time.
 *   tokensTogether 96 tokens with an anthem, Soul Warden and Impact Tremors (each counts every token once), 768 in reasonable time
 *   tokensSeen     triggers and replacement effects are right for tokens entering together: Elemental Bond sees the power an
 *                  anthem gives, Authority of the Consuls taps each one, Hero of Bladehold's tokens all attack
 *   tokensMore     Kira Nerys looks at the board for each token; "one or more tokens enter" once next to "a creature enters" once
 *                  each; one effect for both players; an AI making them; the game ends by their triggers, and a new one works;
 *                  the state sent right after the batch has every token; with three opponents: copies that only Bello makes
 *                  creatures all attack, and each of Hero of Bladehold's tokens is 2/2 when you are asked whom it attacks
 *   tokensPause    Pause pressed while tokens enter: the table stops with all of them there, as big as they are
 *   tokensHelm     the player's own board: Helm of the Host copies Mondrak each combat, 1, 3, 11 (new copies double only later
 *                  tokens), and Elspeth, Sun's Champion makes her three
 *   tokensSacrifice Mondrak's "sacrifice two others" is offered exactly when it can be paid, with Angel of Jubilation, Sigarda or
 *                  neither, and the quick count says the same as asking card by card
 *   tokensAttackView 21 creatures attack: the view of the combat has them all, and the game keeps none of the older views
 *   tokensDamageCards Butcher Orgg and Cunning Giant ask about their combat damage and do it, and ask nothing without a creature
 *                  to deal it to (Combat asks for their ability first, so that thousands of attackers don't take minutes)
 *   tokensStillWorking a step that takes long on a big board, with no AI thinking: you are told that the game is working, and again later, no
 *                  AI is blamed, and the game goes on
 *   tokensReport   (named) his numbers: Elspeth with 7 Mondraks, Elspeth Tirel once, and his 11 from two combats = 6,144 Soldiers,
 *                  with two players and in Commander with four
 *   tokensReport11 (named) only his 11 Mondraks with two players, for the old code: TOKENS_LIMIT_S stops the game, the tokens so far are printed
 *   tokensBig      (named) the player's board: TOKENS_BIG Mondraks (11), then an anthem, haste, attacking with everything, a wipe
 *                  (TOKENS_WIPE=0 leaves the wipe out)
 *   tokensWarden   (named) Soul Warden with many tokens: TOKENS_WARDEN = numbers of Mondraks
 *   tokensGrowth   (named) seconds per token as the number of Mondraks grows: env TOKENS_RUNS;
 *                  with a sample of where the game thread is
 */
final class TokenBatchTests {
    private TokenBatchTests() {}

    static final String[][] TESTS = {
        {"tokensTogether", "always"}, {"tokensSeen", "always"}, {"tokensMore", "always"}, {"tokensPause", "always"}, {"tokensHelm", "always"}, {"tokensSacrifice", "always"}, {"tokensAttackView", "always"}, {"tokensDamageCards", "always"}, {"tokensStillWorking", "always"}, {"tokensReport", "named"}, {"tokensReport11", "named"}, {"tokensBig", "named"}, {"tokensWarden", "named"}, {"tokensGrowth", "named"},
    };

    static void run(String name) throws Exception {
        switch (name) {
            case "tokensTogether" -> together();
            case "tokensSeen" -> seen();
            case "tokensMore" -> more();
            case "tokensPause" -> pause();
            case "tokensHelm" -> helm(false, false);
            case "tokensSacrifice" -> sacrifice();
            case "tokensAttackView" -> attackView();
            case "tokensDamageCards" -> damageCards();
            case "tokensStillWorking" -> stillWorking();
            case "tokensReport" -> report();
            case "tokensReport11" -> helm(true, false);
            case "tokensBig" -> big();
            case "tokensWarden" -> warden();
            case "tokensGrowth" -> growth();
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }

    static String env(String name, String def) {
        String v = System.getenv(name);
        return v == null || v.isEmpty() ? def : v;
    }

    // ------------------------------------------------------------------ measuring

    /** Samples the game thread: how often each method is on the stack (in), and on top of it (self). */
    static final class Sampler implements AutoCloseable {
        final Map<String, Integer> in = new HashMap<>(), self = new HashMap<>();
        volatile boolean stop;
        volatile Thread target;
        int samples;
        final Thread t = new Thread(() -> {
            while (!stop) {
                Thread g = target;
                if (g != null) {
                    StackTraceElement[] st = g.getStackTrace();
                    boolean making = false;
                    for (StackTraceElement e : st) if (e.getClassName().startsWith("forge.game.Game") || e.getClassName().startsWith("mtgar.")) { making = true; break; }
                    if (making && st.length > 0 && !st[0].getMethodName().equals("park") && !st[0].getMethodName().equals("wait")) {
                        samples++;
                        self.merge(name(st[0]), 1, Integer::sum);
                        Set<String> seen = new HashSet<>();
                        for (StackTraceElement e : st) if ((e.getClassName().startsWith("forge.") || e.getClassName().startsWith("mtgar.")) && seen.add(name(e))) in.merge(name(e), 1, Integer::sum);
                    }
                }
                try { Thread.sleep(10); } catch (InterruptedException e) { return; }
            }
        }, "token-sampler");

        Sampler() { t.setDaemon(true); t.start(); }

        static String name(StackTraceElement e) {
            String c = e.getClassName();
            return c.substring(c.lastIndexOf('.') + 1) + "." + e.getMethodName() + ":" + e.getLineNumber();
        }

        void print(int most) {
            System.out.println("    " + samples + " samples; on the stack:");
            top(in, most);
            System.out.println("    on top:");
            top(self, 15);
        }

        private void top(Map<String, Integer> m, int n) {
            m.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(n)
                    .forEach(e -> System.out.printf("      %5.1f%%  %s%n", 100.0 * e.getValue() / Math.max(1, samples), e.getKey()));
        }

        @Override public void close() { stop = true; t.interrupt(); }
    }

    /** Hears every permanent that enters, on the game thread. */
    public static final class Entered {
        final List<Long> at = new ArrayList<>();
        final Sampler sampler;
        int inView = -1, kept = -1, keptAtEnd = -1;
        private int first;

        @com.google.common.eventbus.Subscribe
        public void on(forge.game.event.GameEventAttackersDeclared e) {
            Game g = game();
            forge.game.combat.CombatView v = g == null ? null : g.getView().getCombat();
            if (v == null) return;
            inView = v.getNumAttackers();
            first = v.getId() + 200;   // each view has the next lower id
            kept = views(g);
        }

        @com.google.common.eventbus.Subscribe
        public void on(forge.game.event.GameEventGameFinished e) {
            Game g = game();
            if (g != null && inView >= 0) keptAtEnd = views(g);
        }

        private static Game game() {
            Bot b = latest == null ? null : latest.bot;
            Decider dec = b == null || b.server == null ? null : Decider.forChannel(b.server);
            return dec == null ? null : dec.game();
        }

        /** How many views of the combat the game's tracker still holds. */
        private int views(Game g) {
            int n = 0;
            for (int id = first; id > first - 2000; id--) if (id < 0 && g.getTracker().hasObj(forge.trackable.TrackableTypes.CombatViewType, id)) n++;
            return n;
        }

        Entered(Sampler sampler) { this.sampler = sampler; }

        @com.google.common.eventbus.Subscribe
        public void on(forge.game.event.GameEventCardChangeZone e) {
            if (e.to() == null || e.to().zoneType() != forge.game.zone.ZoneType.Battlefield || !e.card().isToken()) return;
            if (sampler != null && sampler.target == null) sampler.target = Thread.currentThread();
            at.add(System.nanoTime());
        }
    }

    static List<String> board(int mondraks, String more, String hand, String... lines) {
        List<String> s = new ArrayList<>(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true",
                "p0life=20", "p1life=1000000", "p0hand=" + hand, "p0library=" + many("Plains", 30), "p1library=" + many("Island", 30),
                "p0battlefield=Mirror Gallery;" + many("Mondrak, Glory Dominus", mondraks) + ";" + many("Plains", 20) + more, "p1battlefield=Island"));
        s.addAll(List.of(lines));
        return s;
    }

    /** What one game showed: the tokens made, how long that took, and the last board. */
    static final class Run {
        Entered entered;
        JsonObject after;      // the state when the last spell of the list had resolved
        long castAt, doneAt;
        Bot bot;
        JsonObject over;       // the result
        int fullWhileResolving = -1;   // most Soldiers in an update sent before the spell had left the stack
        final Map<String, Long> ms = new java.util.LinkedHashMap<>();   // per spell: from the click to the next empty stack
        double secondsPerToken(int from, int to) { return (entered.at.get(to - 1) - entered.at.get(from)) / 1e9 / (to - from - 1); }
    }

    /**
     * You cast the spells one after the other on turn 1 (each when the one before has resolved); attack: null = none, "" = with
     * everything, else with the creatures of that name, and what is left of the list is cast after combat; then you concede.
     * A spell that starts with "after:" waits for the attack; "use:" is part of an ability's label.
     */
    static Run cast(List<String> board, int maxSeconds, Sampler sampler, String attack, String... spells) throws Exception {
        Run r = new Run();
        r.entered = new Entered(sampler);
        latest = r;
        int[] next = { 0 };
        long[] clicked = { 0 }, struck = { 0 };
        boolean[] attacked = { false };
        String[] waiting = { null };
        r.bot = new Bot(d -> {
            if (r.entered != null && r.castAt == 0 && r.bot.server != null) {
                Decider dec = Decider.forChannel(r.bot.server);
                Game g = dec == null ? null : dec.game();
                if (g != null) { r.castAt = System.nanoTime(); g.subscribeToEvents(r.entered); }
            }
            if (attack != null && is(d, "attack") && turn(d) == 1 && !attacked[0]) {
                attacked[0] = true;
                List<Integer> ids = new ArrayList<>();
                for (JsonElement e : d.getAsJsonArray("options")) if (!e.getAsJsonObject().has("button") && ScriptPolicy.str(e.getAsJsonObject(), "label").contains(attack)) ids.add(e.getAsJsonObject().get("id").getAsInt());
                if (waiting[0] != null) r.ms.put(waiting[0], (System.nanoTime() - clicked[0]) / 1_000_000);
                waiting[0] = "attack with " + ids.size();
                clicked[0] = struck[0] = System.nanoTime();
                return pick(d, ids.stream().mapToInt(Integer::intValue).toArray());
            }
            if (struck[0] != 0 && List.of("COMBAT_DAMAGE", "COMBAT_END", "MAIN2").contains(BoardsQaTests.phase(d))) {   // "attack with" ends before the damage
                r.ms.put("from the attack until the damage is dealt", (System.nanoTime() - struck[0]) / 1_000_000);
                System.out.println("  from the attack until the damage is dealt: " + r.ms.get("from the attack until the damage is dealt") + " ms");   // at once: the game may be stopped later
                struck[0] = 0;
            }
            if (is(d, "priority") && stackEmpty(d)) {
                long now = System.nanoTime();
                if (waiting[0] != null) {
                    r.ms.put(waiting[0], (now - clicked[0]) / 1_000_000);
                    if (waiting[0].startsWith("attack with")) System.out.println("  " + waiting[0] + ": " + r.ms.get(waiting[0]) + " ms to the next question");
                    waiting[0] = null;
                }
                r.after = d.getAsJsonObject("state");
                if (next[0] == 1 && !env("TOKENS_DUMP", "").isEmpty()) {   // the message itself, for measuring the page
                    try { java.nio.file.Files.writeString(java.nio.file.Path.of(env("TOKENS_DUMP", "")), d.toString()); } catch (java.io.IOException e) { System.out.println("  " + e); }
                }
                String spell = next[0] < spells.length ? spells[next[0]] : null;
                boolean later = spell != null && spell.startsWith("after:");
                if (later) spell = spell.substring(6);
                if (turn(d) == 1 && spell != null && (!later || attacked[0]) && opt(d, click(spell)) >= 0) {
                    waiting[0] = spell;
                    clicked[0] = now;
                    next[0]++;
                    return pick(d, opt(d, click(spell)));
                }
                if (attacked[0] && spell == null && "MAIN2".equals(BoardsQaTests.phase(d))) return concede();
                if (attack == null) return concede();
            }
            if (turn(d) > 1) return concede();
            return null;
        }) {
            @Override public synchronized JsonObject onMessage(JsonObject m) {
                if ("update".equals(str(m, "type")) && m.has("state") && !m.getAsJsonObject("state").getAsJsonArray("stack").isEmpty()) {
                    r.fullWhileResolving = Math.max(r.fullWhileResolving, count(m.getAsJsonObject("state"), "You", "battlefield", "Soldier"));
                }
                return super.onMessage(m);
            }
        };
        r.bot.measureEvery = 50;
        JsonObject result = play(board, maxSeconds, new S("You", r.bot), new S("Opponent", null));
        r.over = result;
        check(!result.has("timedOut"), "no time-out");
        check(!result.has("stoppedBy"), "the game was not stopped: " + result.get("stoppedBy"));
        check(r.bot.stats.errors == 0, "no errors: " + r.bot.kept);
        return r;
    }

    private static String click(String spell) { return spell.startsWith("use:") ? spell.substring(4) : "Cast " + spell; }

    static final String THREE = "Create three 1/1 white Soldier";

    /** One Mondrak with Helm of the Host. big: Elspeth waits for the second combat (11 Mondraks), else she is used after the first (3). pod: Commander, 4 players, 40 life. */
    static void helm(boolean big, boolean pod) throws Exception {
        int second = pod ? 5 : 3;   // your second turn
        int[] after = { -1, -1, -1, -1, -1, -1 };   // Mondraks after your combat, by turn
        int[] soldiers = { -1 };
        long[] at = { 0, 0, 0 };
        long[] nextMs = { -1 };   // the question after: how long you wait at each one with that board
        Entered[] entered = { null };
        try (Sampler sampler = new Sampler()) {
            Bot[] me = { null };
            me[0] = new Bot(d -> {
                if (entered[0] == null) {
                    Decider dec = Decider.forChannel(me[0].server);
                    if (dec != null && dec.game() != null) { entered[0] = new Entered(sampler); dec.game().subscribeToEvents(entered[0]); }
                }
                if (at[2] != 0) { if (nextMs[0] < 0) nextMs[0] = (System.nanoTime() - at[2]) / 1_000_000; return concede(); }
                if (turn(d) > second) return concede();
                if (!is(d, "priority") || !stackEmpty(d) || !"MAIN2".equals(BoardsQaTests.phase(d)) || turn(d) != 1 && turn(d) != second) return null;
                if (after[turn(d)] < 0) after[turn(d)] = count(d.getAsJsonObject("state"), "You", "battlefield", "Mondrak, Glory Dominus");
                if (at[0] == 0 && turn(d) == (big ? second : 1) && opt(d, THREE) >= 0) { at[0] = System.nanoTime(); return pick(d, opt(d, THREE)); }
                if (at[0] != 0 && soldiers[0] < 0) { at[1] = System.nanoTime(); soldiers[0] = count(d.getAsJsonObject("state"), "You", "battlefield", "Soldier"); if (big) { at[2] = System.nanoTime(); return null; } }
                return turn(d) == second ? concede() : null;
            });
            me[0].measureEvery = 50;
            List<String> b = new ArrayList<>(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true",
                    "p0battlefield=Mondrak, Glory Dominus|Id:801;Helm of the Host|AttachedTo:801;Elspeth, Sun's Champion|Counters:LOYALTY=4;" + many("Plains", 5)));
            for (int i = 0; i < (pod ? 4 : 2); i++) {
                b.addAll(List.of("p" + i + "life=" + (pod ? 40 : 20), "p" + i + "hand=", "p" + i + "library=" + many(i == 0 ? "Plains" : "Island", 30)));
                if (i > 0) b.add("p" + i + "battlefield=Island");
            }
            JsonObject over = pod ? pod(b, 300, me[0]) : play(b, big ? Integer.parseInt(env("TOKENS_LIMIT_S", "300")) : 90, new S("You", me[0]), new S("Opponent", null));
            System.out.println("  Mondraks after combat: turn 1 " + after[1] + ", turn " + second + " " + after[second] + "; Elspeth +1: " + soldiers[0] + " Soldiers in " + (at[1] == 0 ? "?" : (at[1] - at[0]) / 1_000_000) + " ms, the next question after " + nextMs[0] + " ms; "
                    + (entered[0] == null ? 0 : entered[0].at.size()) + " tokens entered; " + me[0].stats + "; " + heap());
            if (at[0] != 0 && soldiers[0] < 0) System.out.println("  STOPPED " + (System.nanoTime() - at[0]) / 1_000_000_000L + " s after the click");
            if (big) sampler.print(70);
            check(!over.has("timedOut") && !over.has("stoppedBy"), "the game ran to its end");
            check(after[1] == 3 && after[second] == 11, "Mondraks: 1, then 3, then 11: " + after[1] + ", " + after[second]);
            check(soldiers[0] == (big ? 3 << 11 : 3 << 3), "Elspeth's Soldiers: " + soldiers[0]);
            if (big) check(nextMs[0] >= 0 && nextMs[0] < NEXT_MS, "the next question in less than " + NEXT_MS + " ms: " + nextMs[0]);
            if (big) check(at[1] - at[0] < BIG_MS * 1_000_000L, "6,144 Soldiers in less than " + BIG_MS + " ms");
        }
    }

    /** Commander with three AI opponents, their own commanders in the command zone. */
    private static JsonObject pod(List<String> board, int maxSeconds, Bot you) throws Exception {
        List<LiveGame.Seat> seats = new ArrayList<>();
        Channel ch = LiveTests.connect(you);
        you.server = ch;
        for (int i = 0; i < 4; i++) seats.add(new LiveGame.Seat(LiveTests.POD_NAMES.get(i), i % 2 == 0 ? LiveTests.MUTANT_MENACE : LiveTests.FANTASTIC_FOUR, i == 0 ? ch : null));
        return LiveGame.play(LiveTests.decksDir(), seats, 42, board, forge.game.GameType.Commander, 0, maxSeconds);
    }

    /** Limits for 384 and for 6,144 Soldiers. Provisional: to be set from the measured times of the new and the old code. */
    static final long SMALL_MS = 20_000, BIG_MS = 120_000, NEXT_MS = 10_000;

    static void report() throws Exception {
        int n = Integer.parseInt(env("TOKENS_REPORT", "7"));
        Run r = cast(board(n, ";Elspeth, Sun's Champion|Counters:LOYALTY=4", ""), 200, null, null, "use:" + THREE);
        System.out.println("  Elspeth, Sun's Champion +1 with " + n + " Mondraks: " + r.entered.at.size() + " tokens, " + r.ms + " ms");
        check(count(r.after, "You", "battlefield", "Soldier") == 3 << n, "all there: " + count(r.after, "You", "battlefield", "Soldier"));
        check(r.ms.get("use:" + THREE) < SMALL_MS, "in less than " + SMALL_MS + " ms: " + r.ms);
        r = cast(board(n, ";Elspeth Tirel|Counters:LOYALTY=4", ""), 200, null, null, "use:" + THREE);
        System.out.println("  Elspeth Tirel -2 with " + n + " Mondraks: " + r.entered.at.size() + " tokens, " + r.ms + " ms");
        check(count(r.after, "You", "battlefield", "Soldier") == 3 << n, "all there: " + count(r.after, "You", "battlefield", "Soldier"));
        check(r.ms.get("use:" + THREE) < SMALL_MS, "in less than " + SMALL_MS + " ms: " + r.ms);
        helm(true, false);
        helm(true, true);
    }

    static void sacrifice() throws Exception {
        String three = ";Champion of Stray Souls;T:w_1_1_soldier;T:w_1_1_soldier;T:w_1_1_soldier";   // Mirror Gallery is there too, an artifact
        sacrifice("neither", three, 5, 4, true);
        sacrifice("Sigarda stops only opponents", three + ";Sigarda, Host of Herons", 6, 5, true);
        sacrifice("Angel of Jubilation, one artifact", three + ";Angel of Jubilation", 1, 0, false);
        sacrifice("Angel of Jubilation, two artifacts", three + ";Angel of Jubilation;Sol Ring", 2, 0, true);
        sacrifice("nobody else", "", 1, -1, false);
    }

    /** others: what Mondrak could sacrifice; creatures: what Champion of Stray Souls (X creatures) could, -1 = isn't there; offered: Mondrak's ability. */
    private static void sacrifice(String what, String more, int others, int creatures, boolean offered) throws Exception {
        int[] got = { -1, -1 };
        boolean[] seen = { false };
        List<String> wrong = new ArrayList<>();
        Bot[] me = { null };
        me[0] = new Bot(d -> {
            if (!is(d, "priority") || !"MAIN1".equals(BoardsQaTests.phase(d))) return null;
            seen[0] = opt(d, "indestructible counter") >= 0;
            Decider dec = Decider.forChannel(me[0].server);
            forge.game.player.Player p = dec.player();
            for (forge.game.card.Card c : p.getCardsIn(forge.game.zone.ZoneType.Battlefield)) for (forge.game.spellability.SpellAbility sa : c.getSpellAbilities()) {
                if (sa.getPayCosts() == null) continue;
                for (forge.game.cost.CostPart part : sa.getPayCosts().getCostParts()) {
                    if (!(part instanceof forge.game.cost.CostSacrifice) || part.payCostFromSource()) continue;
                    sa.setActivatingPlayer(p);
                    int one = 0;   // card by card, as Forge asks
                    for (forge.game.card.Card x : forge.game.card.CardLists.getValidCards(p.getCardsIn(forge.game.zone.ZoneType.Battlefield), part.getType().split(";"), p, c, sa)) if (x.canBeSacrificedBy(sa, false)) one++;
                    int quick = part.getMaxAmountX(sa, p, false);
                    boolean x = part.getAmount().equals("X");
                    if (quick != one) wrong.add(c + ": " + quick + " instead of " + one);
                    if (!x && part.canPay(sa, p, false) != one >= Integer.parseInt(part.getAmount())) wrong.add(c + ": can pay " + part.canPay(sa, p, false) + " with " + one);
                    if (c.getName().startsWith("Mondrak")) got[0] = quick;
                    if (c.getName().startsWith("Champion")) got[1] = quick;
                }
            }
            return concede();
        });
        play(board(1, more, ""), 60, new S("You", me[0]), new S("Opponent", null));
        check(wrong.isEmpty(), what + ": the same as card by card: " + wrong);
        check(got[0] == others && got[1] == creatures, what + ": can sacrifice " + others + " and " + creatures + ": " + got[0] + " and " + got[1]);
        check(seen[0] == offered, what + ": Mondrak's ability is " + (offered ? "" : "not ") + "offered: " + seen[0]);
    }

    static Run latest;   // also when the game was stopped at its time limit

    private static JsonObject you(Run r) { return player(r.after, "You"); }
    private static int life(Run r, String who) { return player(r.after, who).get("life").getAsInt(); }

    /** How many of your Soldiers are like this ("power=2", "tapped=true"); every one is looked at. */
    private static int soldiers(Run r, String field, String value) {
        int n = 0;
        for (JsonElement e : you(r).getAsJsonArray("battlefield")) {
            JsonObject c = e.getAsJsonObject();
            if (ScriptPolicy.str(c, "name").startsWith("Soldier") && c.has(field) && c.get(field).toString().contains(value)) n++;
        }
        return n;
    }

    static void together() throws Exception {
        Run r = cast(board(5, ";Intangible Virtue;Soul Warden;Impact Tremors", "Captain's Call"), 180, null, null, "Captain's Call");
        check(r.entered.at.size() == 96, "3 x 2^5 = 96 tokens: " + r.entered.at.size());
        check(soldiers(r, "power", "2") == 96 && soldiers(r, "keywords", "Vigilance") == 96, "each is 2/2 with vigilance: "
                + soldiers(r, "power", "2") + ", " + soldiers(r, "keywords", "Vigilance"));
        check(life(r, "You") == 20 + 96, "Soul Warden saw each one: " + life(r, "You"));
        check(life(r, "Opponent") == 1_000_000 - 96, "Impact Tremors saw each one: " + life(r, "Opponent"));
        System.out.println("  96 tokens with 192 triggers: " + r.ms);

        r = cast(board(8, ";Intangible Virtue", "Captain's Call"), 180, null, null, "Captain's Call");
        System.out.println("  768 tokens: " + r.ms + " " + r.bot.stats);
        check(soldiers(r, "power", "2") == 768, "768 tokens, each 2/2: " + soldiers(r, "power", "2"));
        // one by one this took minutes (see tokensGrowth); the limit is far above what it needs, for a busy computer
        check(r.ms.get("Captain's Call") < 45_000, "768 tokens in under 45 s: " + r.ms);
    }

    static void seen() throws Exception {
        // 24 tokens, 3/3 with two anthems: Elemental Bond (power 3 or greater) draws for each
        Run r = cast(board(3, ";Intangible Virtue;Intangible Virtue;Elemental Bond", "Captain's Call"), 120, null, null, "Captain's Call");
        check(soldiers(r, "power", "3") == 24, "24 tokens, each 3/3: " + soldiers(r, "power", "3"));
        check(you(r).get("librarySize").getAsInt() == 30 - 24, "a card for each one: " + you(r).get("librarySize"));

        // a replacement effect applies to each token (these still enter one by one)
        List<String> b = board(3, "", "Captain's Call");
        b.removeIf(l -> l.startsWith("p1battlefield")); b.add("p1battlefield=Island;Authority of the Consuls");
        r = cast(b, 120, null, null, "Captain's Call");
        check(soldiers(r, "tapped", "true") == 24, "Authority of the Consuls: each of the 24 enters tapped: " + soldiers(r, "tapped", "true"));
        check(life(r, "Opponent") == 1_000_000 + 24, "and gains 1 life for each: " + life(r, "Opponent"));

        // "tapped and attacking": 2 x 2^3 = 16
        r = cast(board(3, ";Hero of Bladehold", ""), 120, null, "Hero of Bladehold");
        check(r.entered.at.size() == 16 && soldiers(r, "tapped", "true") == 16, "Hero of Bladehold: 16 tokens, all tapped: " + r.entered.at.size() + ", " + soldiers(r, "tapped", "true"));
        int hit = 1_000_000 - life(r, "Opponent");
        check(hit == 3 + 16 || hit == 3 + 32, "all of them dealt damage (1 each, 2 if battle cry came last): " + hit);
    }

    static void more() throws Exception {
        // Kira Nerys: "if a creature you control would enter while you control an attacking creature": 2 x 2^2 tokens
        Run r = cast(board(2, ";Kira Nerys, Firebrand", "Raise the Alarm"), 120, null, "Kira Nerys", "after:Raise the Alarm");
        check(r.entered.at.size() == 8 && soldiers(r, "tapped", "true") == 8, "Kira Nerys: 8 tokens, all tapped and attacking: " + r.entered.at.size() + ", " + soldiers(r, "tapped", "true"));
        check(1_000_000 - life(r, "Opponent") == 4 + 8 * 2, "Kira and 8 attacking 2/2s: " + (1_000_000 - life(r, "Opponent")));

        // Kambal: "one or more tokens you control enter": once; Soul Warden: 24 times. And the state right after the batch
        r = cast(board(3, ";Kambal, Profiteering Mayor;Soul Warden", "Captain's Call"), 120, null, null, "Captain's Call");
        check(life(r, "Opponent") == 1_000_000 - 1, "Kambal triggers once for all 24: " + life(r, "Opponent"));
        check(life(r, "You") == 20 + 24 + 1, "Soul Warden once for each: " + life(r, "You"));
        check(r.fullWhileResolving == 24, "the table is shown all 24 before the spell is done: " + r.fullWhileResolving);

        // The War Games, chapter I: each player creates three; you have three Mondraks, the opponent two
        List<String> b = board(3, "", "The War Games");
        b.removeIf(l -> l.startsWith("p1battlefield")); b.add("p1battlefield=Island;Mondrak, Glory Dominus;Mondrak, Glory Dominus");
        r = cast(b, 120, null, null, "The War Games");
        check(count(r.after, "You", "battlefield", "Warrior") == 24 && count(r.after, "Opponent", "battlefield", "Warrior") == 12, "24 for you, 12 for the opponent: "
                + count(r.after, "You", "battlefield", "Warrior") + ", " + count(r.after, "Opponent", "battlefield", "Warrior"));

        // an AI player's upkeep: Bitterblossom x 2^4
        b = board(0, "", "");
        b.removeIf(l -> l.startsWith("p1battlefield") || l.startsWith("p0battlefield"));
        b.add("p0battlefield=Mirror Gallery;Plains"); b.add("p1battlefield=Island;Bitterblossom;" + many("Mondrak, Glory Dominus", 4));
        JsonObject[] seen = { null };
        Bot bot = new Bot(d -> {
            if (turn(d) < 2 || !is(d, "priority") || !stackEmpty(d) || BoardsQaTests.phase(d).equals("UPKEEP") && count(d.getAsJsonObject("state"), "Opponent", "battlefield", "Faerie Rogue") == 0) return null;
            seen[0] = d.getAsJsonObject("state");
            return concede();
        });
        play(b, 120, new S("You", bot), new S("Opponent", null));
        check(seen[0] != null && count(seen[0], "Opponent", "battlefield", "Faerie Rogue") == 16, "the AI's 16 Faeries: " + (seen[0] == null ? "no state" : count(seen[0], "Opponent", "battlefield", "Faerie Rogue")));

        // three opponents. Myriad on a Gilded Lotus that is a creature only because of Bello, two copies for each other opponent
        JsonObject s = attackThree("Bello, Bard of the Brambles;Gilded Lotus|Id:801;Blade of Selves|AttachedTo:801;Mondrak, Glory Dominus", "Gilded Lotus", null);
        check(life(s, "Alice") == 16 && life(s, "Bob") == 12 && life(s, "Carol") == 12, "every copy attacks (CR 508.4), 16/12/12: "
                + life(s, "Alice") + "/" + life(s, "Bob") + "/" + life(s, "Carol"));
        check(player(s, "You").getAsJsonArray("hand").size() == 5, "Bello's card for each hit, 5: " + player(s, "You").getAsJsonArray("hand").size());
        // Hero of Bladehold: which player does each token attack
        List<String> powers = new ArrayList<>();
        attackThree("Hero of Bladehold;Intangible Virtue;Mondrak, Glory Dominus", "Hero of Bladehold", powers);
        check(powers.size() == 4 && powers.stream().allMatch(x -> x.replace("2", "").isEmpty()), "asked for each of the 4, all shown as 2/2 so far: " + powers);

        // their triggers end the game while more are waiting; the next game in the same app is as usual
        b = board(3, ";Impact Tremors", "Captain's Call");
        b.removeIf(l -> l.startsWith("p1life")); b.add("p1life=10");
        r = cast(b, 120, null, null, "Captain's Call");
        check("You".equals(ScriptPolicy.str(r.over, "winner")), "24 Impact Tremors triggers win against 10 life: " + r.over.get("winner"));
        r = cast(board(3, ";Intangible Virtue", "Captain's Call"), 120, null, null, "Captain's Call");
        check(soldiers(r, "power", "2") == 24, "a new game afterwards: 24 tokens, each 2/2: " + soldiers(r, "power", "2"));
    }

    /** Presses Pause when the sixth token enters, on the game thread. */
    public static final class PauseAtSixth {
        final GamePause p;
        volatile boolean pressed, midway;
        int n;

        PauseAtSixth(GamePause p) { this.p = p; }

        @com.google.common.eventbus.Subscribe
        public void on(forge.game.event.GameEventCardChangeZone e) {
            if (e.to() == null || e.to().zoneType() != forge.game.zone.ZoneType.Battlefield || !e.card().isToken() || ++n != 6) return;
            midway = p.host().game().getAction().isEnteringTogether();
            pressed = p.request(p.host(), true);
            Thread play = new Thread(() -> {   // Play again after two seconds, whatever happened
                try { Thread.sleep(2000); } catch (InterruptedException x) { return; }
                p.request(p.host(), false);
            }, "token-play");
            play.setDaemon(true);
            play.start();
        }
    }

    static void pause() throws Exception {
        PauseAtSixth[] at = { null };
        List<JsonObject> held = new ArrayList<>();
        boolean[] cast = { false };
        int[] after = { -1 };
        Bot[] me = { null };
        me[0] = new Bot(d -> {
            if (at[0] == null) {
                GamePause p = GamePause.of(me[0].server);
                if (p != null && p.host() != null && p.host().game() != null) { at[0] = new PauseAtSixth(p); p.host().game().subscribeToEvents(at[0]); }
            }
            if (!is(d, "priority") || !stackEmpty(d)) return null;
            if (!cast[0] && opt(d, "Cast Captain's Call") >= 0) { cast[0] = true; return pick(d, opt(d, "Cast Captain's Call")); }
            after[0] = count(d.getAsJsonObject("state"), "You", "battlefield", "Soldier");
            return concede();
        }) {
            @Override public synchronized JsonObject onMessage(JsonObject m) {
                if ("Paused".equals(str(m, "event")) && m.has("state")) held.add(m.getAsJsonObject("state"));
                return super.onMessage(m);
            }
        };
        play(board(3, ";Intangible Virtue", "Captain's Call"), 60, new S("You", me[0]), new S("Opponent", null));
        check(at[0] != null && at[0].pressed && at[0].midway, "Pause was pressed while the tokens were entering together");
        check(held.size() == 1, "the table stopped once: " + held.size());
        int all = 0, big = 0;
        for (JsonElement e : player(held.get(0), "You").getAsJsonArray("battlefield")) {
            JsonObject c = e.getAsJsonObject();
            if (!ScriptPolicy.str(c, "name").startsWith("Soldier")) continue;
            all++;
            if (c.get("power").getAsInt() == 2) big++;
        }
        check(all == 24 && big == 24, "stopped with all 24, each 2/2: " + all + ", " + big);
        check(after[0] == 24, "and Play goes on: " + after[0]);
    }

    /** You attack Alice with this creature on turn 1, three opponents; the board after combat. powers: your Soldiers' power, at each question for a token. */
    private static JsonObject attackThree(String mine, String attacker, List<String> powers) throws Exception {
        JsonObject[] after = { null };
        boolean[] attacked = { false };
        Bot bot = new Bot(d -> {
            if (is(d, "attack") && !attacked[0]) {
                for (JsonElement e : d.getAsJsonArray("options")) {
                    String label = ScriptPolicy.str(e.getAsJsonObject(), "label");
                    if (label.contains(attacker) && label.contains("Alice")) { attacked[0] = true; return pick(d, e.getAsJsonObject().get("id").getAsInt()); }
                }
            }
            if (attacked[0] && turn(d) == 1 && powers != null && !is(d, "priority") && !is(d, "order") && ScriptPolicy.str(d, "prompt").contains("Soldier")) {
                StringBuilder b = new StringBuilder();
                for (JsonElement e : player(d.getAsJsonObject("state"), "You").getAsJsonArray("battlefield"))
                    if (ScriptPolicy.str(e.getAsJsonObject(), "name").startsWith("Soldier")) b.append(e.getAsJsonObject().get("power").getAsInt());
                powers.add(b.toString());
            }
            if (is(d, "confirm") && opt(d, "Yes") >= 0) return pick(d, opt(d, "Yes"));
            if (is(d, "priority") && stackEmpty(d) && (turn(d) > 1 || attacked[0] && "MAIN2".equals(BoardsQaTests.phase(d)))) {
                if (after[0] == null) after[0] = d.getAsJsonObject("state");
                return concede();
            }
            return null;
        });
        List<String> b = new ArrayList<>(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true",
                "p0battlefield=" + mine, "p0hand=", "p0library=" + many("Wastes", 10)));
        for (int i = 0; i < 4; i++) b.add("p" + i + "life=20");
        for (int i = 1; i < 4; i++) b.addAll(List.of("p" + i + "hand=", "p" + i + "library=" + many("Wastes", 10)));
        play(b, 60, new S("You", bot), new S("Alice", null), new S("Bob", null), new S("Carol", null));
        check(attacked[0] && after[0] != null, "you attacked and combat ended");
        return after[0];
    }

    private static int life(JsonObject state, String who) { return player(state, who).get("life").getAsInt(); }

    static String heap() { return MemoryTests.mb(MemoryTests.liveNow()) + " MB live"; }

    static void attackView() throws Exception {
        Run r = cast(board(1, ";" + many("Grizzly Bears", 20), "Plains"), 60, null, "");
        System.out.println("  attackers in the view: " + r.entered.inView + "; views the game still holds: " + r.entered.kept + ", at the end " + r.entered.keptAtEnd + "; " + r.ms);
        check(r.entered.inView == 21, "the view has every attacker: " + r.entered.inView);
        check(r.entered.kept == 0, "no older view of the combat is kept: " + r.entered.kept);
        check(r.entered.keptAtEnd == 0, "nor when the game is over: " + r.entered.keptAtEnd);
        check(1_000_000 - life(r, "Opponent") == 20 * 2 + 4, "the attack hit: " + life(r, "Opponent"));
    }

    /** Holds up the game's own thread when attackers are declared, as thousands of them do. */
    public static final class Slow {
        @com.google.common.eventbus.Subscribe
        public void on(forge.game.event.GameEventAttackersDeclared e) {
            try { Thread.sleep(23_000); } catch (InterruptedException x) { Thread.currentThread().interrupt(); }
        }
    }

    static void stillWorking() throws Exception {
        Map<String, String> fast = Map.of("mtgar.watchdog.bigMs", "2000", "mtgar.watchdog.bigBoard", "20", "mtgar.watchdog.noticeMs", "5000", "mtgar.watchdog.endMs", "60000");
        fast.forEach(System::setProperty);
        try {
            List<String> said = java.util.Collections.synchronizedList(new ArrayList<>());
            boolean[] did = { false, false };   // attacked, asked again after it
            Bot[] me = { null };
            me[0] = new Bot(d -> {
                if (is(d, "attack") && !did[0]) {
                    did[0] = true;
                    Decider.forChannel(me[0].server).game().subscribeToEvents(new Slow());
                    return pick(d, opt(d, "Mondrak"));
                }
                if (did[0]) { did[1] = true; return concede(); }
                return null;
            }) {
                @Override public synchronized JsonObject onMessage(JsonObject m) {
                    String type = ScriptPolicy.str(m, "type");
                    if (did[0] && !did[1] && ("info".equals(type) || "notice".equals(type))) said.add(type + ": " + ScriptPolicy.str(m, "text"));
                    return super.onMessage(m);
                }
            };
            JsonObject r = play(board(1, "", "Plains"), 0, new S("You", me[0]), new S("Opponent", null));   // 0: the watchdog runs, as in the app
            System.out.println("  said: " + said);
            check(did[1] && !r.has("stoppedBy"), "the game went on after it: " + r.get("stoppedBy"));
            check(said.stream().filter(s -> s.startsWith("info: ") && s.contains("still working")).count() == 2, "told that the game is working, and once more 8 s later: " + said);
            check(said.stream().noneMatch(s -> s.contains("AI")), "no AI is blamed: " + said);
        } finally {
            fast.keySet().forEach(System::clearProperty);
        }
    }

    static void damageCards() throws Exception {
        damageCard("Butcher Orgg", true, 1, 4);    // Auto: 2 for the Bears, the rest for the player
        damageCard("Butcher Orgg", false, 0, 6);
        damageCard("Cunning Giant", true, 1, 0);   // all of it for the Bears
        damageCard("Cunning Giant", false, 0, 4);
    }

    /** One attacker, nobody can block. questions: about its combat damage; toPlayer: the damage the opponent takes. */
    private static void damageCard(String attacker, boolean bears, int questions, int toPlayer) throws Exception {
        int[] asked = { 0 };
        JsonObject[] after = { null };
        Bot me = new Bot(d -> {
            if (is(d, "attack") && turn(d) == 1) return pick(d, opt(d, attacker));
            if (is(d, "confirm") && ScriptPolicy.str(d, "prompt").contains("combat damage")) { asked[0]++; return pick(d, Math.max(0, opt(d, "Yes"))); }
            if (is(d, "assignDamage")) return pick(d, opt(d, "Auto"));
            // the first question after that combat, usually on a later turn: nobody has a spell, and your attacker is tapped until
            // turn 3, so the opponent's life and the Bears can't change before it
            if (turn(d) > 1 || "MAIN2".equals(BoardsQaTests.phase(d))) { after[0] = d.getAsJsonObject("state"); return concede(); }
            return null;
        });
        play(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true", "p0life=20", "p1life=20", "p0hand=", "p1hand=",
                "p0library=" + many("Plains", 30), "p1library=" + many("Island", 30), "p0battlefield=Plains;" + attacker,
                "p1battlefield=Island" + (bears ? ";Grizzly Bears|Tapped" : "")), 60, new S("You", me), new S("Opponent", null));
        String what = attacker + (bears ? " with" : " without") + " a creature to deal damage to";
        check(after[0] != null, what + ": there was a question after the attack");
        check(after[0].get("turn").getAsInt() <= 3, what + ": asked before the next attack: turn " + after[0].get("turn"));
        check(asked[0] == questions, what + ": questions: " + asked[0]);
        check(life(after[0], "Opponent") == 20 - toPlayer, what + ": the opponent's life: " + life(after[0], "Opponent"));
        check(count(after[0], "Opponent", "battlefield", "Grizzly Bears") == 0, what + ": the Bears are gone");
    }

    static void big() throws Exception {
        int n = Integer.parseInt(env("TOKENS_BIG", "11"));
        try (Sampler sampler = new Sampler()) {
            System.out.println("  before: " + heap());
            boolean wipe = !"0".equals(env("TOKENS_WIPE", "1"));
            List<String> spells = new ArrayList<>(List.of("Captain's Call", "Intangible Virtue", "Fervor"));
            if (wipe) spells.add("after:Wrath of God");
            Run r = cast(board(n, ";Mountain", "Captain's Call;Intangible Virtue;Fervor;Wrath of God"), 560, sampler, "", spells.toArray(new String[0]));
            System.out.println("  " + n + " Mondraks, " + r.entered.at.size() + " tokens, ms from the click to the next free moment: " + r.ms);
            System.out.println("  " + r.bot.stats + "; " + heap());
            sampler.print(90);
            check(r.entered.at.size() == 3 << n, "tokens: " + r.entered.at.size());
            if (wipe) check(count(r.after, "You", "battlefield", "Soldier") == 0, "the wipe took them all: " + count(r.after, "You", "battlefield", "Soldier"));
            check(1_000_000 - life(r, "Opponent") >= 2 * (3 << n), "the attack hit: " + life(r, "Opponent"));
        }
    }

    static void warden() throws Exception {
        long last = 0;
        for (String s : env("TOKENS_WARDEN", "6,7,8,9").split(",")) {
            int n = Integer.parseInt(s.trim());
            if (last * 6 > 300_000) { System.out.println("  " + n + " left out: the run before took " + last / 1000 + " s"); break; }
            try (Sampler sampler = new Sampler()) {
                Run r = cast(board(n, ";Soul Warden", "Captain's Call"), 400, sampler, null, "Captain's Call");
                last = r.ms.get("Captain's Call");
                System.out.println("  Soul Warden, " + r.entered.at.size() + " tokens: " + r.ms + " ms, life " + life(r, "You") + "; " + r.bot.stats + "; " + heap());
                if (n >= 8) sampler.print(60);
                System.out.flush();
                check(life(r, "You") == 20 + (3 << n), "a life for each: " + life(r, "You"));
            }
        }
    }

    /** TOKENS_RUNS = "label:cards on your battlefield:Mondraks" entries, split by '|'. */
    static void growth() throws Exception {
        for (String run : env("TOKENS_RUNS", "plain::5,6,7,8,9|virtue:Intangible Virtue:5,6,7,8,9").split("\\|")) {
            String[] f = run.split(":");
            long last = 0;
            for (String s : f[2].split(",")) {
                int n = Integer.parseInt(s.trim()), tokens = 3 << n;
                if (last * 5 > Long.parseLong(env("TOKENS_BUDGET_S", "200")) * 1000) { System.out.println("  " + f[0] + " " + n + " left out: the run before took " + last / 1000 + " s"); break; }
                last = measure(f[0], n, tokens, f[1].isEmpty() ? "" : ";" + f[1]);
            }
        }
    }

    private static long measure(String label, int n, int tokens, String more) throws Exception {
        try (Sampler sampler = new Sampler()) {
            long t0 = System.nanoTime();
            int limit = Integer.parseInt(env("TOKENS_LIMIT_S", "400"));
            Run r;
            try {
                r = cast(board(n, more, "Captain's Call"), limit, sampler, null, "Captain's Call");
            } catch (Throwable e) {
                List<Long> at = List.copyOf(latest.entered.at);
                System.out.println("  === " + label + ", " + n + " Mondraks: stopped after " + (System.nanoTime() - t0) / 1_000_000_000L + " s with " + at.size() + " of " + tokens + " tokens"
                        + (at.size() < 2 ? "" : ", the last one after " + (at.get(at.size() - 1) - at.get(0)) / 1_000_000 + " ms"));
                sampler.print(70);
                throw e;
            }
            int made = r.entered.at.size();
            System.out.println("  === " + label + ", " + n + " Mondraks: " + made + " tokens, click to done " + r.ms + " ms; the tokens alone "
                    + (r.entered.at.get(made - 1) - r.entered.at.get(0)) / 1_000_000 + " ms");
            StringBuilder b = new StringBuilder("    ms per token along the way:");
            int step = Math.max(12, made / 8);
            for (int i = 0; i + step <= made; i += step) b.append(String.format(" %.1f", 1000 * r.secondsPerToken(i, i + step)));
            System.out.println(b);
            System.out.println("    " + r.bot.stats);
            if (tokens >= 768) sampler.print(70);
            System.out.flush();
            check(made == tokens, tokens + " tokens: " + made);
            check(count(r.after, "You", "battlefield", "Soldier") == tokens, "all on the battlefield: " + count(r.after, "You", "battlefield", "Soldier"));
            return (System.nanoTime() - t0) / 1_000_000;
        }
    }
}
