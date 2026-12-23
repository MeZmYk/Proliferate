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
