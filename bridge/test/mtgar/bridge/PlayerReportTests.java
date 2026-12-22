// mtg-ar bridge tests. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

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
