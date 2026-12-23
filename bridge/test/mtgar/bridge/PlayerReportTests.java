// mtg-ar bridge tests. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.BoardsQaTests.Bot;
import static mtgar.bridge.BoardsQaTests.concede;
import static mtgar.bridge.BoardsQaTests.is;
import static mtgar.bridge.BoardsQaTests.many;
import static mtgar.bridge.BoardsQaTests.opt;
import static mtgar.bridge.BoardsQaTests.pick;
import static mtgar.bridge.LiveTests.check;

import com.google.gson.JsonObject;
import forge.card.CardDb;
import forge.card.CardEdition;
import forge.card.CardRules;
import forge.item.PaperCard;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeMap;

/**
 * Bugs players reported after 0.3.3, one test per report. Registered in LiveTests.
 *   missingSetFile     fb-0098: "The card update failed. java.util.NoSuchElementException" and no cards at all. A card's second
 *                      name is printed only in one set; without that set's file every other card must still load
 *   sacOutletOffered   fb-0151: Krark-Clan Ironworks could not be used by hand with automatic mana payment on (the table hides
 *                      mana abilities then): the server marks the ones that sacrifice another permanent ("outlet")
 *   sameTriggers       fb-0162: 390 Scute Swarm triggers took minutes, because every AI thought through its whole hand and board
 *                      again for each of them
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

    /** Decisions the AIs did not have to think through (forge.ai.RepeatedTriggers, not public). */
    private static long saved() throws Exception {
        var f = Class.forName("forge.ai.RepeatedTriggers").getDeclaredField("SAVED");
        f.setAccessible(true);
        return ((java.util.concurrent.atomic.AtomicLong) f.get(null)).get();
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
        // each of the three AIs thinks for number 1, 2, 3, 8, 16, 32 and the last: 33 of 40 saved, a few less when one of them acts,
        // up to 38 on a busy computer (a slow thought isn't repeated)
        check(r[2] >= 85 && r[2] <= 3 * 38, "the AIs don't think everything through again for each trigger: " + r[2] + " decisions saved");
        pile("Tunneling Geopede", 10, r);   // each one costs them a life: they think every time
        check(r[2] == 0, "when life changes, no decision is skipped: " + r[2]);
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
