// mtg-ar bridge tests. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.BoardsQaTests.Bot;
import static mtgar.bridge.BoardsQaTests.concede;
import static mtgar.bridge.BoardsQaTests.is;
import static mtgar.bridge.BoardsQaTests.many;
import static mtgar.bridge.BoardsQaTests.number;
import static mtgar.bridge.BoardsQaTests.opt;
import static mtgar.bridge.BoardsQaTests.pick;
import static mtgar.bridge.BoardsQaTests.turn;
import static mtgar.bridge.LiveTests.check;

import com.google.gson.JsonObject;
import forge.card.CardDb;
import forge.card.CardEdition;
import forge.card.CardRules;
import forge.item.PaperCard;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;

/**
 * Bugs players reported after 0.3.3, one test per report. Registered in LiveTests.
 *   missingSetFile     fb-0098: "The card update failed. java.util.NoSuchElementException" and no cards at all. A card's second
 *                      name is printed only in one set; without that set's file every other card must still load
 *   sacOutletOffered   fb-0151: Krark-Clan Ironworks could not be used by hand with automatic mana payment on (the table hides
 *                      mana abilities then): the server marks the ones that sacrifice another permanent ("outlet")
 *   discardBelowZero   fb-0168: the scheme Your Nightmares Are Delicious with two cards in hand asked to discard -3 cards, and no
 *                      answer was accepted. Also Breakthrough with an X bigger than the hand
 *   sameTriggers       fb-0162: 390 Scute Swarm triggers took minutes, because every AI thought through its whole hand and board
 *                      again for each of them
 *   holdFloatsMana     fb-0163 / GitHub 12, fb-0105: Hold with only lands to tap was used up without a stop, so a Mountain gave no
 *                      mana before Rakdos Carnarium's trigger returned it
 *   holdWhileCasting   fb-0173 / GitHub 13: Molten Duplication, Dualcaster Mage in answer, Mages without end, with Hold pressed while
 *                      casting. (The server did this before too; the grey button is checked in web/stopshint.check.mjs)
 *   firebendNotice     fb-0184 / GitHub 15: firebending mana with nothing to spend it on is said once; with a use, the game stops
 *   stackKeywords      fb-0170: with a card that gives spells cascade or replicate (Slivers), the whole table was worked out again
 *                      twice for every card an AI could cast; blitz from Henzie is still found
 */
final class PlayerReportTests {
    private PlayerReportTests() {}

    /** A card database of these cards, with only these set files, loaded the way the app's own is. */
    private static CardDb load(Path sets, String... cards) throws Exception {
        TreeMap<String, CardRules> rules = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (String c : cards) {
            CardRules r = CardRules.fromScript(java.util.List.of(c.split("\n")));
            rules.put(r.getName(), r);
        }
        CardDb db = new CardDb(rules, new CardEdition.Collection(new CardEdition.Reader(sets.toFile())), Set.of());
        db.setCardArtPreference(true, false);
        db.initialize(false, false, false);
        return db;
    }

    static void missingSetFile() throws Exception {
        String venom = "Name:Agent Venom\nVariant:UniversesWithin:FlavorName:Rhilex the Accursed\nManaCost:2 B\n"
                + "Types:Legendary Creature Symbiote Soldier Hero\nPT:2/3\nK:Flash\nK:Menace\nOracle:Flash\\nMenace";
        String shock = "Name:Shock\nManaCost:R\nTypes:Instant\nA:SP$ DealDamage | ValidTgts$ Any | NumDmg$ 2\nOracle:Shock deals 2 damage to any target.";
        Path sets = Files.createTempDirectory("fb0098-sets");
        Path spider = sets.resolve("Spider.txt"), omen = sets.resolve("Omenpaths.txt");
        try {
            Files.writeString(spider, "[metadata]\nCode=SPM\nDate=2025-09-26\nName=Marvel's Spider-Man\nType=Expansion\n\n[cards]\n49 R Agent Venom @A\n50 C Shock @B\n");
            Files.writeString(omen, "[metadata]\nCode=OM1\nDate=2025-09-23\nName=Through the Omenpaths\nType=Expansion\n\n[cards]\n66 R Rhilex the Accursed @C\n");
            PaperCard second = load(sets, venom, shock).getUniqueByName("Rhilex the Accursed");
            check(second != null && "OM1".equals(second.getEdition()), "with every set file the second name is its own printing, got " + second);

            Files.delete(omen);   // the set file that never arrived
            CardDb db = load(sets, venom, shock);
            check(db.getCard("Shock") != null, "the other cards still load");
            PaperCard main = db.getCard("Agent Venom");
            check(main != null && "SPM".equals(main.getEdition()), "the card itself still loads under its own name, got " + main);
            db.getUniqueByName("Rhilex the Accursed");   // asking for the missing name is no error either
            db.getCard("Rhilex the Accursed");
        } finally {
            Files.deleteIfExists(omen);
            Files.deleteIfExists(spider);
            Files.deleteIfExists(sets);
        }
    }

    static void discardBelowZero() throws Exception {
        for (int hand : new int[] { 2, 7 }) {   // two cards: nothing to discard; seven: two
            List<String> asked = new ArrayList<>();
            boolean[] set = { false };
            Bot[] me = { null };
            me[0] = new Bot(d -> {
                if (!set[0] && is(d, "priority")) {   // the game thread waits for this answer: the scheme goes on top of the AI's scheme deck
                    set[0] = true;
                    forge.game.player.Player ai = Decider.forChannel(me[0].server).game().getPlayers().get(1);
                    forge.game.card.Card scheme = forge.game.card.Card.fromPaperCard(forge.StaticData.instance().getVariantCards().getCard("Your Nightmares Are Delicious"), ai);
                    ai.getZone(forge.game.zone.ZoneType.SchemeDeck).add(scheme, 0);
                }
                if (is(d, "select") && ScriptPolicy.str(d, "prompt").toLowerCase().contains("discard")) {
                    asked.add(d.get("min").getAsInt() + "-" + d.get("max").getAsInt());
                    return d.get("max").getAsInt() < 0 ? concede() : pick(d, 0, 1);
                }
                return turn(d) >= 3 && is(d, "priority") ? concede() : null;
            });
            QueueChannel[] pair = QueueChannel.pair();
            LiveTests.runClient(pair[1], me[0]);
            me[0].server = pair[0];
            JsonObject r = LiveGame.play(LiveTests.decksDir(), List.of(new LiveGame.Seat("You", "mono-green.dck", pair[0]), new LiveGame.Seat("Archenemy", "mono-red.dck", null)), 42,
                    BigNumberTests.board("p0life=40", "p0hand=" + many("Giant Growth", hand), "p0battlefield=Forest;Grizzly Bears", "p1life=40", "p1hand=", "p1battlefield="),
                    forge.game.GameType.Constructed, 0, 60, Shortcuts.Options.OFF, AiStyles.Setup.NONE, new Formats.Spec("constructed", "archenemy", 1, "random", "random"));
            JsonObject end = me[0].gameOver == null ? me[0].lastState : me[0].gameOver.getAsJsonObject("state");
            System.out.println("  " + hand + " in hand: asked " + asked + ", last turn " + end.get("turn"));
            check(set[0] && !r.has("timedOut"), hand + " cards: the game goes on: " + r);
            check(asked.equals(hand == 2 ? List.of() : List.of("2-2")), hand + " cards in hand: asked " + asked);
            check(end.get("turn").getAsInt() >= 3, hand + " cards: past the archenemy's turn, turn " + end.get("turn"));
        }
        // Breakthrough for X = 6: four cards drawn, six to keep: nothing to discard
        List<String> asked = new ArrayList<>();
        boolean[] cast = { false };
        Bot you = new Bot(d -> {
            if (is(d, "number")) return number(d, 6);
            if (is(d, "select") && ScriptPolicy.str(d, "prompt").toLowerCase().contains("discard")) { asked.add(d.get("min").getAsInt() + "-" + d.get("max").getAsInt()); return concede(); }
            if (!is(d, "priority")) return null;
            if (!cast[0] && opt(d, "Cast Breakthrough") >= 0) { cast[0] = true; return pick(d, opt(d, "Cast Breakthrough")); }
            return turn(d) >= 2 ? concede() : null;
        });
        JsonObject r = BoardsQaTests.play(BigNumberTests.board("p0life=20", "p0hand=Breakthrough", "p0battlefield=" + many("Island", 7), "p1life=20", "p1battlefield="), 60,
                new BoardsQaTests.S("You", you), new BoardsQaTests.S("Opponent", null));
        check(cast[0] && asked.isEmpty() && !r.has("timedOut"), "Breakthrough for six: cast " + cast[0] + ", asked " + asked + ", " + r);
    }

    /** Decisions the AIs did not have to think through (forge.ai.RepeatedTriggers, not public). */
    static long saved() { return counter("SAVED"); }

    static long counter(String name) {
        try {
            var f = Class.forName("forge.ai.RepeatedTriggers").getDeclaredField(name);
            f.setAccessible(true);
            return ((java.util.concurrent.atomic.AtomicLong) f.get(null)).get();
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    /** One land with n of these landfall creatures and three AIs that have cards and mana: how long the stack takes, and in which code (sampled). */
    private static java.util.Map<String, Integer> pile(String card, int n, long[] ms) throws Exception {
        java.util.Map<String, Integer> where = new java.util.TreeMap<>();
        long[] t = { 0, 0 };
        boolean[] done = { false };
        int[] after = { 0 };
        Bot[] me = { null };
        long before = saved();
        Bot you = new Bot(d -> {
            if (!is(d, "priority")) return null;
            int land = opt(d, "Play Forest");
            if (land >= 0 && t[0] == 0) { t[0] = System.nanoTime(); return pick(d, land); }
            if (t[0] != 0 && BoardsQaTests.stackEmpty(d)) { if (t[1] == 0) t[1] = System.nanoTime();
                done[0] = true;
                for (var c : Decider.forChannel(me[0].server).game().getPlayers().get(0).getCardsIn(forge.game.zone.ZoneType.Battlefield)) if (c.getName().equals(card)) after[0]++;
                 return concede(); }
            return null;
        });
        me[0] = you;
        you.smartStops = true;
        Thread sampler = new Thread(() -> {
            while (!done[0]) {
                try { Thread.sleep(20); } catch (InterruptedException e) { return; }
                if (t[0] == 0) continue;
                for (var e : Thread.getAllStackTraces().entrySet()) {
                    boolean loop = false;
                    String at = null;
                    for (StackTraceElement f : e.getValue()) {
                        String m = f.getClassName().replaceAll(".*\\.", "") + "." + f.getMethodName();
                        if (m.equals("PhaseHandler.mainLoopStep")) loop = true;
                        else if (m.equals("AiController.chooseSpellAbilityToPlay") || m.equals("MagicStack.resolveStack") || m.equals("PhaseHandler.checkStateBasedEffects")
                                || m.equals("Game.stashGameState") || m.equals("Game.copyLastState") || m.equals("Game.fireEvent") && at == null || m.equals("BridgeController.chooseSpellAbilityToPlay")) at = m;
                    }
                    if (loop) where.merge(at == null ? "other" : at, 1, Integer::sum);
                }
            }
        });
        sampler.setDaemon(true);
        sampler.start();
        String foe = "Hill Giant;Grizzly Bears;Serra Angel;Mind Stone;Llanowar Elves;" + many("Plains", 3) + ";" + many("Swamp", 3) + ";" + many("Island", 2);
        String hand = "Murder;Swords to Plowshares;Counterspell;Serra Angel;Divination";
        BoardsQaTests.play(BigNumberTests.board("p0life=40", "p0hand=Forest;Giant Growth", "p0battlefield=" + many("Forest", 6) + ";" + many(card, n),
                "p1life=40", "p2life=40", "p3life=40", "p1hand=" + hand, "p2hand=" + hand, "p3hand=" + hand, "p1battlefield=" + foe, "p2battlefield=" + foe, "p3battlefield=" + foe,
                "p2library=" + many("Island", 20), "p3library=" + many("Island", 20)), 600,
                new BoardsQaTests.S("You", you), new BoardsQaTests.S("Ann", null), new BoardsQaTests.S("Ben", null), new BoardsQaTests.S("Cat", null));
        done[0] = true;
        ms[0] = (t[1] - t[0]) / 1_000_000;
        ms[1] = after[0];
        System.out.println("  " + n + " " + card + " triggers: " + ms[0] + " ms, " + where + ", on the board after: " + after[0] + ", decisions saved: " + (saved() - before));
        ms[2] = saved() - before;
        check(t[1] != 0, n + " triggers resolve");
        return where;
    }

    static void sameTriggersBig() throws Exception { pile("Scute Swarm", 390, new long[3]); }

    static void sameTriggers() throws Exception {
        long[] r = { 0, 0, 0 };   // milliseconds, copies on the board after, decisions saved
        pile("Scute Swarm", 40, r);
        check(r[1] >= 77 && r[1] <= 80, "every trigger still makes its token (each AI has one Murder it may use on a Swarm): " + r[1]);
        // each of the three AIs thinks for number 1, 16 and the last: 37 of 40 saved, a few less when one of them acts,
        // up to 38 on a busy computer (a slow thought isn't repeated)
        check(r[2] >= 85 && r[2] <= 3 * 38, "the AIs don't think everything through again for each trigger: " + r[2] + " decisions saved");
        pile("Tunneling Geopede", 10, r);   // each one costs them a life: they think every time
        check(r[2] == 0, "when life changes, no decision is skipped: " + r[2]);
    }

    /** A Bot with smart stops whose answer may press Hold (Bot writes its own settings into every answer). */
    private static Bot holder(java.util.function.Function<JsonObject, JsonObject> brain) {
        boolean[] hold = { false };
        Bot b = new Bot(d -> {
            JsonObject r = brain.apply(d);
            hold[0] = r != null && r.has("smartStops");
            return r;
        }) {
            @Override
            public synchronized JsonObject onMessage(JsonObject msg) {
                hold[0] = false;
                JsonObject r = super.onMessage(msg);
                if (r != null && hold[0]) held(r);
                return r;
            }
        };
        b.smartStops = true;
        return b;
    }

    private static JsonObject held(JsonObject r) {
        JsonObject s = new JsonObject();
        s.addProperty("enabled", true);
        s.addProperty("oppPace", "off");
        s.addProperty("autoEndTurn", false);
        s.addProperty("hold", true);
        r.add("smartStops", s);
        return r;
    }

    static void firebendNotice() throws Exception {
        for (String name : new String[] { "Fire Lord Azula", "Azula, Cunning Usurper", "Azula, On the Hunt", "Azula, Ruthless Firebender", "Fire Lord Zuko" }) for (String hand : new String[] { "Lightning Bolt;Lightning Bolt", "Divination" }) {
            List<String> stops = new ArrayList<>(), told = new ArrayList<>();
            Bot you = new Bot(d -> {
                if (turn(d) >= 2) return is(d, "priority") ? concede() : null;
                if (is(d, "attack") && opt(d, name) >= 0) return pick(d, opt(d, name));
                if (is(d, "priority") && ScriptPolicy.str(d, "stop").contains("mana floating")) stops.add(ScriptPolicy.str(d, "stop"));
                return opt(d, "Cancel") >= 0 && is(d, "select") ? pick(d, opt(d, "Cancel")) : null;   // (Ruthless Firebender may discard one card: two Bolts, so one is left)
            }) {
                @Override
                public synchronized JsonObject onMessage(JsonObject msg) {
                    if (ScriptPolicy.str(msg, "text").startsWith("Firebending gave you")) told.add(ScriptPolicy.str(msg, "text"));
                    return super.onMessage(msg);
                }
            };
            you.smartStops = true;
            BoardsQaTests.play(BigNumberTests.board("p0life=20", "p0hand=" + hand, "p0battlefield=" + name, "p1life=40", "p1battlefield="), 40, new BoardsQaTests.S("You", you), new BoardsQaTests.S("Opponent", null));
            System.out.println("  " + name + ", " + hand + ": stops " + stops + ", told " + told);
            // her Clue is something to spend it on: a stop either way
            boolean use = hand.startsWith("Lightning Bolt") || name.equals("Azula, On the Hunt");
            check(stops.size() == (use ? 1 : 0) && told.size() == (use ? 0 : 1), name + " with " + hand + ": a stop when the mana is useful, else one notice: " + stops + " " + told);
        }
    }

    /** Is the full look for other ways to cast a spell needed on this board? And which ways Lightning Bolt / Hill Giant then has. */
    private static String castWays(String permanent, String inHand) throws Exception {
        String[] got = { null };
        Bot[] me = { null };
        me[0] = new Bot(d -> {
            if (!is(d, "priority")) return null;
            if (got[0] == null) {   // the game thread waits for this answer
                forge.game.Game g = Decider.forChannel(me[0].server).game();
                forge.game.player.Player p = g.getPlayers().get(0);
                List<String> ways = new ArrayList<>();
                for (forge.game.card.Card c : p.getCardsIn(forge.game.zone.ZoneType.Hand)) if (c.getName().equals(inHand))
                    for (forge.game.spellability.SpellAbility sa : c.getAllPossibleAbilities(p, false)) if (sa.isSpell()) ways.add(sa.getPayCosts().toSimpleString() + (sa.getAlternativeCost() == null ? "" : " " + sa.getAlternativeCost()));
                got[0] = g.getAction().hasStaticAbilityAffectingZone(forge.game.zone.ZoneType.Stack, forge.game.staticability.StaticAbilityLayer.ABILITIES) + " " + ways;
            }
            return concede();
        });
        BoardsQaTests.play(BigNumberTests.board("p0life=20", "p0hand=" + inHand, "p0battlefield=" + permanent + ";" + many("Mountain", 8), "p1life=20", "p1battlefield="), 40,
                new BoardsQaTests.S("You", me[0]), new BoardsQaTests.S("Opponent", null));
        System.out.println("  " + permanent + ", " + inHand + " in hand: full look " + got[0]);
        return got[0];
    }

    static void stackKeywords() throws Exception {
        // none of the listed keywords makes another way to cast the card it is on
        Bot[] me = { null };
        List<String> bad = new ArrayList<>(), seen = new ArrayList<>();
        me[0] = new Bot(d -> {
            if (!is(d, "priority")) return null;
            if (seen.isEmpty()) {
                forge.game.player.Player p = Decider.forChannel(me[0].server).game().getPlayers().get(0);
                forge.game.card.Card c = p.getCardsIn(forge.game.zone.ZoneType.Hand).get(0);
                List<String> all = new ArrayList<>(forge.game.GameAction.NO_NEW_CAST);
                all.add("Blitz");   // the control: this one does
                for (String k : all) {
                    String full = switch (k) { case "Affinity" -> "Affinity:Artifact"; case "Replicate" -> "Replicate:1"; case "Casualty" -> "Casualty:1"; case "Ripple" -> "Ripple:4"; case "Blitz" -> "Blitz:1 R"; default -> k; };
                    try {
                        forge.game.keyword.KeywordInterface inst = forge.game.keyword.Keyword.getInstance(full);
                        inst.createTraits(c, false);
                        seen.add(k);
                        for (forge.game.spellability.SpellAbility sa : inst.getAbilities()) if (sa.isSpell()) bad.add(k);
                    } catch (RuntimeException e) { bad.add(k + " " + e); }
                }
            }
            return concede();
        });
        BoardsQaTests.play(BigNumberTests.board("p0life=20", "p0hand=Hill Giant", "p0battlefield=Mountain;Mountain;Mountain;Mountain", "p1life=20", "p1battlefield="), 40,
                new BoardsQaTests.S("You", me[0]), new BoardsQaTests.S("Opponent", null));
        System.out.println("  " + seen.size() + " keywords, another way to cast: " + bad);
        check(seen.size() == forge.game.GameAction.NO_NEW_CAST.size() + 1 && bad.equals(List.of("Blitz")), "only the control makes another way: " + bad);

        check(castWays("The First Sliver", "Metallic Sliver").startsWith("false ["), "The First Sliver's cascade: no full look");
        check(castWays("Hatchery Sliver", "Metallic Sliver").startsWith("false ["), "Hatchery Sliver's replicate: no full look");
        String henzie = castWays("Henzie \"Toolbox\" Torre", "Craw Wurm");
        check(henzie.startsWith("true [") && henzie.contains("Blitz"), "Henzie gives blitz: still looked at, and found: " + henzie);
    }

    /** fb-0170, a measurement: four normal AIs with the Sliver precon; every choice of an AI that takes over a second, and the code it was in. */
    static void aiSlowProbe() throws Exception {
        boolean[] done = { false };
        List<String> slow = java.util.Collections.synchronizedList(new ArrayList<>());
        long[] sums = { 0, 0, 0 };   // choices seen, their milliseconds, the longest
        Thread sampler = new Thread(() -> {
            java.util.Map<String, Integer> in = new java.util.HashMap<>();
            long began = 0;
            while (!done[0]) {
                try { Thread.sleep(25); } catch (InterruptedException e) { return; }
                StackTraceElement[] game = null, eval = null;
                for (var e : Thread.getAllStackTraces().entrySet()) {
                    boolean choosing = false;
                    for (StackTraceElement f : e.getValue()) if (f.getMethodName().equals("chooseSpellAbilityToPlay") && f.getClassName().endsWith("AiController")) choosing = true;
                    if (choosing) game = e.getValue();
                    if (e.getKey().getName().equals("Game AI Eval") && e.getValue().length > 3) eval = e.getValue();
                }
                if (game == null) {
                    if (began != 0) {
                        long ms = (System.nanoTime() - began) / 1_000_000;
                        sums[0]++; sums[1] += ms; sums[2] = Math.max(sums[2], ms);
                        if (ms > 1000) {
                            int all = in.values().stream().mapToInt(Integer::intValue).max().orElse(1);
                            slow.add(ms + " ms: " + in.entrySet().stream().filter(x -> x.getValue() * 4 >= all).sorted((x, y) -> y.getValue() - x.getValue()).limit(26).map(x -> x.getKey() + " " + 100 * x.getValue() / all + "%").toList());
                        }
                    }
                    began = 0;
                    in.clear();
                    continue;
                }
                if (began == 0) began = System.nanoTime();
                java.util.Set<String> once = new java.util.HashSet<>();
                for (StackTraceElement f : eval != null ? eval : game) if (f.getClassName().startsWith("forge.") && once.add(f.getClassName().replaceAll(".*\\.", "") + "." + f.getMethodName())) in.merge(f.getClassName().replaceAll(".*\\.", "") + "." + f.getMethodName(), 1, Integer::sum);
            }
        });
        sampler.setDaemon(true);
        sampler.start();
        List<LiveGame.Seat> seats = new ArrayList<>();
        for (String n : new String[] { "Ann", "Ben", "Cat", "Dan" }) seats.add(new LiveGame.Seat(n, "Sliver Swarm [CMM] [2023].dck", null));
        long t0 = System.currentTimeMillis();
        JsonObject r = LiveGame.play(LiveTests.decksDir(), seats, 11, null, forge.game.GameType.Commander, 32, 240);
        done[0] = true;
        System.out.println("  SLIVERS " + (System.currentTimeMillis() - t0) + " ms, turns " + r.get("turns") + ", stopped by " + r.get("stoppedBy") + "; choices " + sums[0] + ", together " + sums[1] + " ms, longest " + sums[2] + " ms; over a second: " + slow.size());
        for (String s : slow.stream().sorted((a, b) -> Integer.parseInt(b.split(" ")[0]) - Integer.parseInt(a.split(" ")[0])).limit(12).toList()) System.out.println("  SLOW " + s);
    }

    static void holdFloatsMana() throws Exception {
        List<String> seen = new ArrayList<>();
        Bot you = holder(d -> {
            if (turn(d) >= 2) return is(d, "priority") ? concede() : null;
            if (!is(d, "priority")) return null;
            int land = opt(d, "Play Rakdos Carnarium"), tap = opt(d, "Tap for mana: Mountain"), loot = opt(d, "Cast Faithless Looting");
            boolean trigger = !BoardsQaTests.stackEmpty(d);
            if (land >= 0) { seen.add("play"); return held(pick(d, land)); }   // Hold, then the land
            if (trigger && !seen.contains("tap")) { seen.add("stop " + d.has("held")); if (tap >= 0) { seen.add("tap"); return pick(d, tap); } }
            else if (trigger) seen.add("again " + d.has("held"));   // (the second Mountain: one mana ability is not the end of the hold)
            else if (loot >= 0 && !seen.contains("loot")) { seen.add("loot"); return pick(d, loot); }
            return null;
        });
        BoardsQaTests.play(BigNumberTests.board("p0life=20", "p0hand=Rakdos Carnarium;Faithless Looting", "p0battlefield=Mountain;Mountain", "p1life=20", "p1battlefield="), 60,
                new BoardsQaTests.S("You", you), new BoardsQaTests.S("Opponent", null));
        System.out.println("  " + seen);
        check(seen.equals(List.of("play", "stop true", "tap", "again true", "loot")), "Hold, the bounce land, the Mountain's mana, Faithless Looting: " + seen);
    }

    static void holdWhileCasting() throws Exception {
        List<String> seen = new ArrayList<>();
        int[] copies = { 0 };
        Bot you = holder(d -> {
            if (turn(d) >= 2) return is(d, "priority") ? concede() : null;
            if (is(d, "target")) {
                boolean first = !seen.contains("target");
                if (first) seen.add("target");
                JsonObject r = pick(d, first || copies[0] >= 10 && opt(d, "Grizzly Bears") >= 0 ? opt(d, "Grizzly Bears") : opt(d, "Dualcaster Mage") >= 0 ? opt(d, "Dualcaster Mage") : opt(d, "Molten Duplication"));
                if (!first && opt(d, "Dualcaster Mage") >= 0) copies[0]++;
                return first ? held(r) : r;
            }
            if (!is(d, "priority")) return null;
            int cast = opt(d, "Cast Molten Duplication"), mage = opt(d, "Cast Dualcaster Mage");
            if (cast >= 0 && !seen.contains("cast")) { seen.add("cast"); return pick(d, cast); }
            if (!BoardsQaTests.stackEmpty(d) && mage >= 0) { seen.add(ScriptPolicy.str(d, "stop")); return pick(d, mage); }
            return null;
        });
        BoardsQaTests.play(BigNumberTests.board("p0life=20", "p0hand=Molten Duplication;Dualcaster Mage", "p0battlefield=Grizzly Bears;" + many("Mountain", 5), "p1life=20", "p1battlefield="), 60,
                new BoardsQaTests.S("You", you), new BoardsQaTests.S("Opponent", null));
        long mages = 0;
        for (var c : BoardsQaTests.player(you.lastState, "You").getAsJsonArray("battlefield")) if ("Dualcaster Mage".equals(ScriptPolicy.str(c.getAsJsonObject(), "name"))) mages++;
        System.out.println("  " + seen + ", Dualcaster Mages: " + mages);
        check(seen.size() == 3 && seen.get(2).equals("You're holding priority") && seen.get(1).equals("target") && copies[0] >= 10, "a stop with Molten Duplication on the stack, then the combo: " + seen + ", " + copies[0] + " copies");
    }

    static void sacOutletOffered() throws Exception {
        for (boolean smart : new boolean[] { true, false }) {   // smart stops on, and the plain priority list
            JsonObject extra = new JsonObject();
            extra.addProperty("enabled", smart);
            MechanicsQaTests.Recorder you = Reliability033Tests.seat(extra, "{'kind':'priority','if':{'phase':'MAIN1'},'pick':'Tap for mana: Krark-Clan Ironworks'}",
                    "{'kind':'select','pick':'Ornithopter'}");
            MechanicsQaTests.play("kci-outlet.state", false, null, null, you, MechanicsQaTests.rec(), 30);
            JsonObject outlet = null, rock = null;
            boolean gone = false;
            synchronized (you.received()) {
                for (JsonObject m : you.received()) {
                    if ("priority".equals(ScriptPolicy.str(m, "kind"))) {
                        if (outlet == null) outlet = Reliability033Tests.option(m, "Tap for mana: Krark-Clan Ironworks");
                        if (rock == null) rock = Reliability033Tests.option(m, "Tap for mana: Sol Ring");
                    }
                    if (LiveTests.graveyard(m, "You").contains("Ornithopter")) gone = true;
                }
            }
            check(outlet != null && outlet.has("outlet") && outlet.get("outlet").getAsBoolean(), "smart stops " + smart + ": Ironworks is marked as a sacrifice outlet: " + outlet);
            check(rock != null && !rock.has("outlet"), "smart stops " + smart + ": Sol Ring is plain mana: " + rock);
            check(gone, "smart stops " + smart + ": the Ornithopter was sacrificed");
        }
    }
}
