// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.LiveTests.check;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * R15 boards-a: re-verification of the R14 engine audit's safety nets (planar die AI hook, GameWatchdog, auto-advance).
 * See docs/QA-R14/review-boards-a.md. (BoardsQaTests.java belongs to reviewer boards-b.)
 */
final class BoardsAQaTests {
    private BoardsAQaTests() {}

    /** GreedyPolicy that never rolls the planar die and records the planes it saw (first one first). */
    static class PlaneWatcher extends GreedyPolicy {
        final Set<String> planes = new LinkedHashSet<>();

        PlaneWatcher(String me) { super(me); }

        @Override
        protected JsonObject decide(JsonObject d) {
            JsonObject state = d.getAsJsonObject("state");
            JsonObject v = state != null && state.has("variant") ? state.getAsJsonObject("variant") : null;
            if (v != null && v.has("planes")) for (JsonElement p : v.getAsJsonArray("planes")) planes.add(ScriptPolicy.str(p.getAsJsonObject(), "name"));
            return super.decide(d);
        }
    }

    // ------------------------------------------------------------------ auto-advance: never skip a real play

    /** One auto-advance case: your turn 3, main phase 1, the given board / hand / graveyard; what should happen. */
    record Case(String name, String battlefield, String hand, String graveyard, boolean expectStop, String expectKind) {}

    static final Case[] AUTO_ADVANCE = {
        // control: nothing affordable (Craw Wurm, 2 lands): the turn passes by itself
        new Case("control-nothing", "Forest;Forest", "Craw Wurm", "", false, null),
        new Case("affinity", "Ornithopter|SummonSick;Ornithopter|SummonSick;Ornithopter|SummonSick;Ornithopter|SummonSick", "Frogmite", "", true, null),
        new Case("costs-less-ghalta", "Forest;Forest;Craw Wurm;Hill Giant;Grizzly Bears", "Ghalta, Primal Hunger", "", true, null),
        new Case("spell-reduction", "Mountain;Mountain;Goblin Electromancer|SummonSick", "Slagstorm", "", true, null),
        new Case("channel", "Forest;Forest;Forest", "Shinen of Life's Roar", "", true, null),
        new Case("cycling", "Mountain", "Desert Cerodon", "", true, null),
        new Case("land-from-graveyard", "Crucible of Worlds;Forest", "Craw Wurm", "Forest", true, null),
        new Case("foretell", "Island;Island", "Saw It Coming", "", true, null),
        new Case("plot", "Forest;Forest", "Beastbond Outcaster", "", true, null),
        new Case("morph", "Plains;Plains;Plains", "Exalted Angel", "", true, null),
        new Case("treasure", "Forest;T:c_a_treasure_sac", "Grizzly Bears", "", true, null),
        new Case("clue", "Forest;Forest;T:c_a_clue_draw", "Craw Wurm", "", true, null),
        new Case("equip", "Mountain;Bonesplitter;Grizzly Bears|SummonSick", "Craw Wurm", "", true, null),
        new Case("planeswalker", "Ajani Goldmane|Counters:LOYALTY=4", "Craw Wurm", "", true, null),
        new Case("vehicle-crew", "Smuggler's Copter;Grizzly Bears|SummonSick", "", "", true, null),
        new Case("sacrifice-mana", "Ashnod's Altar;Grizzly Bears|SummonSick", "Bonesplitter", "", true, null),
        new Case("phyrexian-mana", "Grizzly Bears|SummonSick", "Mutagenic Growth", "", true, null),
        new Case("suspend", "Island", "Ancestral Vision", "", true, null),
        new Case("haste-attacker", "Mountain;Raging Goblin|SummonSick", "Craw Wurm", "", false, "attack"),
        new Case("discard-to-hand-size", "Forest", "Craw Wurm;Craw Wurm;Craw Wurm;Craw Wurm;Craw Wurm;Craw Wurm;Craw Wurm;Craw Wurm;Craw Wurm", "", false, "discard"),
    };

    static List<String> autoAdvanceState(Case c) {
        List<String> l = new ArrayList<>(List.of("turn=3", "activeplayer=p0", "activephase=MAIN1", "p0life=20",
                "p0hand=" + c.hand(), "p0battlefield=" + c.battlefield(), "p0graveyard=" + c.graveyard(),
                "p0library=Forest;Forest;Forest;Forest;Forest;Forest;Forest;Forest",
                "p1life=20", "p1hand=", "p1battlefield=Mountain", "p1library=Mountain;Mountain;Mountain;Mountain;Mountain;Mountain;Mountain;Mountain"));
        return l;
    }

    /** Run one case; returns a one-line verdict ("" when it behaved as expected). */
    static String autoAdvanceCase(Case c) throws Exception {
        ScriptPolicy you = EngineQaTests.smart(null, "{'concede':true,'if':{'turn':5}}");
        List<LiveGame.Seat> seats = new ArrayList<>();
        seats.add(new LiveGame.Seat("You", "mono-green.dck", LiveTests.connect(you)));
        seats.add(new LiveGame.Seat("Opponent", "mono-red.dck", null));
        JsonObject r = LiveGame.play(LiveTests.decksDir(), seats, 42, autoAdvanceState(c), forge.game.GameType.Constructed, 4, 90);
        Thread.sleep(200);
        List<String> stops = new ArrayList<>();
        List<String> options = new ArrayList<>();
        boolean idle = EngineQaTests.idleCaption(you, 3), attack = false, discard = false;
        synchronized (you.received()) {
            for (JsonObject m : you.received()) {
                if (!"decision".equals(ScriptPolicy.str(m, "type")) || !m.has("state") || EngineQaTests.turn(m) != 3) continue;
                String kind = ScriptPolicy.str(m, "kind");
                if (kind.equals("attack")) attack = true;
                if (ScriptPolicy.str(m, "prompt").toLowerCase().contains("discard")) discard = true;
                if (!kind.equals("priority") || !m.getAsJsonObject("state").getAsJsonArray("stack").isEmpty()) continue;
                String ph = EngineQaTests.phase(m);
                if (!ph.equals("MAIN1") && !ph.equals("MAIN2")) continue;
                stops.add(ph);
                if (options.isEmpty()) for (JsonElement e : m.getAsJsonArray("options")) {
                    JsonObject o = e.getAsJsonObject();
                    if (o.has("mana") || "Pass".equals(ScriptPolicy.str(o, "label"))) continue;
                    options.add(ScriptPolicy.str(o, "label") + (o.has("affordable") ? " [unaffordable]" : ""));
                }
            }
        }
        System.out.println("  " + c.name() + ": main stops=" + stops + " idleCaption=" + idle + " attackAsked=" + attack + " discardAsked=" + discard
                + " options=" + options + (r.has("timedOut") ? " TIMEOUT" : ""));
        if (c.expectStop() && (stops.isEmpty() || idle)) return c.name() + ": the turn auto-advanced although something was playable";
        if (!c.expectStop() && c.expectKind() == null && (!stops.isEmpty() || !idle)) return c.name() + ": expected the turn to pass by itself (control case)";
        if ("attack".equals(c.expectKind()) && !attack) return c.name() + ": the attack question was not asked";
        if ("discard".equals(c.expectKind()) && !discard) return c.name() + ": the discard to hand size was not asked";
        return "";
    }

    /** R15 boards-a: auto-advance ("nothing to play: turn passed") never skips a play the player could make. */
    static void autoAdvanceNeverSkips() throws Exception {
        String only = System.getProperty("autoadvance.case", "");
        List<String> bad = new ArrayList<>();
        for (Case c : AUTO_ADVANCE) {
            if (!only.isEmpty() && !only.equals(c.name())) continue;
            String v;
            try {
                v = autoAdvanceCase(c);
            } catch (Exception e) {
                v = c.name() + ": " + e;
                System.out.println("  " + v);
            }
            if (!v.isEmpty()) bad.add(v);
        }
        check(bad.isEmpty(), "auto-advance cases that went wrong: " + bad);
    }

    // ------------------------------------------------------------------ GameWatchdog: no false "endless loop" draws

    /**
     * A long but FINITE mandatory chain in one step with no person deciding: the AI's Wrath of God kills 5 Zulaport
     * Cutthroats and 45 other creatures = 250 "each opponent loses 1 life" triggers. With the loop limits shortened
     * (150 resolutions, 0.5 s) the R14 watchdog called this an endless loop and drew the game; the chain must be allowed to
     * finish (you end at 1000 - 250 = 750 life) and the game go on. The real limits are 3000 / 60 s, but the same shape
     * (a token army dying with several death triggers, Scute Swarm landfall chains...) reaches them in big Commander games.
     */
    static void watchdogFiniteChain() throws Exception {
        System.setProperty("mtgar.watchdog.loopResolutions", "150");
        System.setProperty("mtgar.watchdog.loopMs", "500");
        try {
            StringBuilder bf = new StringBuilder("Swamp;Swamp;Swamp;Swamp");
            for (int i = 0; i < 5; i++) bf.append(";Zulaport Cutthroat");
            for (int i = 0; i < 45; i++) bf.append(";Grizzly Bears");
            List<String> state = List.of("turn=1", "activeplayer=p1", "activephase=MAIN1", "p0life=1000", "p0hand=", "p0battlefield=Forest",
                    "p0library=Forest;Forest;Forest;Forest;Forest;Forest;Forest;Forest", "p1life=20", "p1hand=", "p1battlefield=" + bf,
                    "p1library=Swamp;Swamp;Swamp;Swamp;Swamp;Swamp;Swamp;Swamp", "p1putonstack=Wrath of God");
            ScriptPolicy you = EngineQaTests.smart(null, "{'concede':true,'if':{'turn':2}}");
            List<LiveGame.Seat> seats = new ArrayList<>();
            seats.add(new LiveGame.Seat("You", "mono-green.dck", LiveTests.connect(you)));
            seats.add(new LiveGame.Seat("Opponent", "mono-red.dck", null));
            long t0 = System.currentTimeMillis();
            JsonObject r = LiveGame.play(LiveTests.decksDir(), seats, 42, state, forge.game.GameType.Constructed, 0, 180);
            Thread.sleep(300);
            JsonObject fin = EngineQaTests.lastState(you);
            int life = LiveTests.life(fin, "You");
            System.out.println("  finite chain: stoppedBy=" + r.get("stoppedBy") + " winner=" + r.get("winner") + " your life=" + life
                    + " in " + (System.currentTimeMillis() - t0) + " ms");
            check(!r.has("stoppedBy"), "the watchdog did not stop a finite chain: " + r.get("stoppedBy"));
            check(life == 750, "all 250 triggers resolved (you at 750): " + life);
            check("Opponent".equals(ScriptPolicy.str(r, "winner")), "the game went on to your concession: " + r.get("winner"));
        } finally {
            System.clearProperty("mtgar.watchdog.loopResolutions");
            System.clearProperty("mtgar.watchdog.loopMs");
        }
    }

    /**
     * R14 deferred item: Forge's default answer for a yes/no question. "defaultNo":true only where Forge's default is No
     * (Untap.java: "Untap X?" while X controls a creature; chooseBinary with a No default); a may-cast offer and the coin
     * toss (Forge default Yes) never carry it.
     */
    static void confirmDefaultNo() throws Exception {
        check(HeadlessGui.defaultNo(null, Boolean.FALSE).get("defaultNo").getAsBoolean(), "default No is marked");
        check(HeadlessGui.defaultNo(null, Boolean.TRUE) == null, "default Yes adds nothing");
        check(HeadlessGui.defaultNo(null, null) == null, "unknown default adds nothing");
        ScriptPolicy you = EngineQaTests.smart(null, "{'kind':'priority','pick':'Exile the top card'}", "{'kind':'confirm','pick':'No'}",
                "{'concede':true,'if':{'turn':3}}");
        LiveTests.game("maycast-chandra.state", you, LiveTests.policy("{'concede':true,'if':{'turn':4}}"));
        int confirms = 0;
        for (JsonObject d : EngineQaTests.questions(you)) {
            if (!LiveTests.isDecision(d, "confirm")) continue;
            confirms++;
            check(!d.has("defaultNo"), "a default-Yes confirm carries no defaultNo: " + EngineQaTests.brief(d));
        }
        System.out.println("  confirms checked: " + confirms);
        check(confirms >= 1, "the may-cast confirm was asked");
    }

    /**
     * GameWatchdog stall timer vs a slow person: with the stall limits shortened (notice 2 s, draw 5 s) a human who thinks
     * 9 s over one decision (a practice game left idle, a friend who is slow) must NOT get a stall notice or a draw; only
     * time with nobody deciding counts. App path (maxSeconds 0 = the watchdog thread runs).
     */
    static void watchdogSlowHuman() throws Exception {
        System.setProperty("mtgar.watchdog.noticeMs", "2000");
        System.setProperty("mtgar.watchdog.endMs", "5000");
        try {
            ScriptPolicy base = EngineQaTests.smart(false, "{'concede':true,'if':{'turn':3}}");
            boolean[] slept = { false };
            ScriptPolicy you = new ScriptPolicy(new ArrayList<>()) {
                @Override
                public JsonObject onMessage(JsonObject msg) {
                    synchronized (this) { received().add(msg); }
                    if ("decision".equals(str(msg, "type")) && "priority".equals(str(msg, "kind")) && !slept[0]) {
                        slept[0] = true;
                        try { Thread.sleep(9000); } catch (InterruptedException e) { return null; }
                    }
                    return base.onMessage(msg);
                }
            };
            List<LiveGame.Seat> seats = new ArrayList<>();
            seats.add(new LiveGame.Seat("You", "mono-green.dck", LiveTests.connect(you)));
            seats.add(new LiveGame.Seat("Opponent", "mono-red.dck", null));
            long t0 = System.currentTimeMillis();
            JsonObject r = LiveGame.play(LiveTests.decksDir(), seats, 42,
                    java.nio.file.Files.readAllLines(LiveTests.bridge.resolve("scenarios").resolve("autoadvance-land-only.state")),
                    forge.game.GameType.Constructed, 0, 0);
            Thread.sleep(300);
            boolean notice = false;
            synchronized (you) { for (JsonObject m : you.received()) if (ScriptPolicy.str(m, "text").contains("taking a long time") || ScriptPolicy.str(m, "text").contains("still working") || ScriptPolicy.str(m, "text").contains("stopped responding")) notice = true; }
            System.out.println("  slow human: slept=" + slept[0] + " stoppedBy=" + r.get("stoppedBy") + " winner=" + r.get("winner") + " stallNotice=" + notice
                    + " in " + (System.currentTimeMillis() - t0) + " ms");
            check(slept[0], "the human did think 9 s");
            check(!r.has("stoppedBy"), "the watchdog never ended the game for a slow person: " + r.get("stoppedBy"));
            check(!notice, "no 'AI is taking a long time' notice while the person was thinking");
            check("Opponent".equals(ScriptPolicy.str(r, "winner")), "the game ended by the concession: " + r.get("winner"));
        } finally {
            System.clearProperty("mtgar.watchdog.noticeMs");
            System.clearProperty("mtgar.watchdog.endMs");
        }
    }

    /** formatPlanechase N times in a row (-Drepeat.n, default 15): the R15 flake check; only when named. */
    static void planechaseRepeat() throws Exception {
        int n = Integer.getInteger("repeat.n", 15);
        for (int i = 0; i < n; i++) {
            System.out.println("  -- formatPlanechase run " + (i + 1) + "/" + n);
            FormatTests.planechase();
        }
    }

    /**
     * Each player's "Planar Dice" effect can be activated by anyone (Forge: Activator$ Player), so a 3-player Planechase
     * game listed the one roll three times ("Activate Planar Dice (Alice, #..)"). Only your own is listed now.
     */
    static void planarDieListedOnce() throws Exception {
        int[] most = { 0 }, seen = { 0 };
        PlaneWatcher you = new PlaneWatcher("You") {
            @Override
            protected JsonObject decide(JsonObject d) {
                if ("priority".equals(str(d, "kind"))) {
                    int n = 0;
                    for (JsonElement e : d.getAsJsonArray("options")) if (e.getAsJsonObject().has("card") && "Planar Dice".equals(str(e.getAsJsonObject().getAsJsonObject("card"), "name"))) n++;
                    most[0] = Math.max(most[0], n);
                    if (n > 0) seen[0]++;
                }
                return super.decide(d);
            }
        };
        Formats.Spec pc = new Formats.Spec("constructed", "planechase", 0, "random", "random");
        List<LiveGame.Seat> seats = List.of(new LiveGame.Seat("You", "mono-green.dck", LiveTests.connect(you)),
                new LiveGame.Seat("Alice", "mono-red.dck", null), new LiveGame.Seat("Bob", "mono-green.dck", null));
        LiveGame.play(LiveTests.decksDir(), seats, 7, null, pc.baseType(), 6, 180, Shortcuts.Options.OFF, AiStyles.Setup.NONE, pc);
        Thread.sleep(200);
        System.out.println("  priorities offering the planar die: " + seen[0] + ", most Planar Dice options in one: " + most[0]);
        check(seen[0] > 0, "the planar die was offered");
        check(most[0] == 1, "the planar die is listed once (not once per player): " + most[0]);
    }

    /** Probe (only when named): N games, a non-rolling bridge seat vs one AI on Planechase Anthology planes. */
    static void probePlanechaseAi() throws Exception {
        int n = Integer.getInteger("probe.games", 12);
        Formats.Spec opca = new Formats.Spec("constructed", "planechase", 0, System.getProperty("probe.planes", "random"), "random");
        for (int g = 0; g < n; g++) {
            PlaneWatcher you = new PlaneWatcher("You");
            List<LiveGame.Seat> seats = List.of(new LiveGame.Seat("You", "mono-green.dck", LiveTests.connect(you)),
                    new LiveGame.Seat("B", "mono-red.dck", null));
            JsonObject r = LiveGame.play(LiveTests.decksDir(), seats, 100 + g, null, opca.baseType(), 12, 240, Shortcuts.Options.OFF, AiStyles.Setup.NONE, opca);
            Thread.sleep(200);
            System.out.println("  game " + g + ": turns " + r.get("turns") + " rolls " + r.get("planarRolls") + " planes " + you.planes);
        }
    }
}
