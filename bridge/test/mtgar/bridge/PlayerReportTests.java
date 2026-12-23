// mtg-ar bridge tests. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.BoardsQaTests.Bot;
import static mtgar.bridge.BoardsQaTests.concede;
import static mtgar.bridge.BoardsQaTests.is;
import static mtgar.bridge.BoardsQaTests.many;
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
 *   holdFloatsMana     fb-0163 / GitHub 12, fb-0105: Hold with only lands to tap was used up without a stop, so a Mountain gave no
 *                      mana before Rakdos Carnarium's trigger returned it
 *   holdWhileCasting   fb-0173 / GitHub 13: Molten Duplication, Dualcaster Mage in answer, Mages without end, with Hold pressed while
 *                      casting. (The server did this before too; the grey button is checked in web/stopshint.check.mjs)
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
