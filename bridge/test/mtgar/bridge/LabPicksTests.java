// mtg-ar bridge tests. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import forge.deck.Deck;
import forge.deck.DeckSection;
import forge.item.PaperCard;
import forge.model.FModel;

/** 0.3.4, player reports about the Deck Lab's picks: fb-0182 (Scion of the Ur-Dragon), fb-0106 (lands only), fb-0124 (one bracket for the table). Each entry of TESTS: name, "always" or "named". */
final class LabPicksTests {
    private LabPicksTests() {}

    static final String[][] TESTS = { { "labCopies", "always" }, { "labReanimation", "always" }, { "labLands", "always" }, { "tableBracket", "always" } };

    static void run(String name) throws Exception {
        switch (name) {
            case "labCopies" -> copies();
            case "labReanimation" -> reanimation();
            case "labLands" -> lands();
            case "tableBracket" -> tableBracket();
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }

    static final String[] DRAGONS = { "Bladewing the Risen", "Moltensteel Dragon", "Skithiryx, the Blight Dragon", "Teneb, the Harvester", "Numot, the Devastator", "Utvara Hellkite",
        "Balefire Dragon", "Steel Hellkite", "Scourge of Valkas", "Dragonlord Dromoka", "Dragonlord Silumgar", "Dragonlord Ojutai", "Dragonlord Atarka", "Dragonlord Kolaghan",
        "Atarka, World Render", "Silumgar, the Drifting Death", "Savage Ventmaw", "Karrthus, Tyrant of Jund", "Thunderbreak Regent", "Glorybringer", "Intet, the Dreamer", "Oros, the Avenger" };
    static final String[] REANIMATION = { "Animate Dead", "Necromancy", "Dance of the Dead", "Reanimate", "Exhume", "Victimize", "Living Death", "Dread Return", "Zombify", "Rise from the Grave",
        "Unburial Rites", "Diabolic Servitude", "Beacon of Unrest" };
    static final String[] REST = { "Sol Ring", "Arcane Signet", "Cultivate", "Kodama's Reach", "Farseek", "Chromatic Lantern", "Commander's Sphere", "Fellwar Stone", "Dragonspeaker Shaman",
        "Phyrexian Arena", "Fact or Fiction", "Painful Truths", "Swords to Plowshares", "Path to Exile", "Counterspell", "Terminate", "Vindicate", "Anguished Unmaking", "Mortify",
        "Crux of Fate", "Damnation", "Command Tower", "Exotic Orchard", "Path of Ancestry", "Haven of the Spirit Dragon" };
    static final String[] FIVE = { "Plains", "Island", "Swamp", "Mountain", "Forest" };

    static PaperCard card(String name) {
        PaperCard pc = FModel.getMagicDb().getCommonCards().getCard(name);
        LiveTests.check(pc != null, "the card database has " + name);
        return pc;
    }

    /** A 100-card Commander deck of these cards, filled up with the basics in turn. */
    static Deck deck(String commander, String[] basics, String[]... parts) {
        if (CurveStats.appDir == null) CurveStats.appDir = LiveTests.bridge.resolve("web").resolve("app");
        Deck d = new Deck(commander);
        d.getOrCreate(DeckSection.Commander).add(card(commander));
        for (String[] p : parts) for (String n : p) d.getMain().add(card(n));
        for (int i = 0; d.getMain().countAll() < 99; i++) d.getMain().add(card(basics[i % basics.length]));
        return d;
    }

    static Deck scion() { return deck("Scion of the Ur-Dragon", FIVE, DRAGONS, REANIMATION, REST); }

    static List<String> names(JsonObject plan, String what) {
        List<String> out = new ArrayList<>();
        for (JsonElement e : plan.getAsJsonArray(what)) out.add(ScriptPolicy.str(e.getAsJsonObject(), "name"));
        return out;
    }

    /** The plan's cards of one kind ("add" / "cut"), and every ladder step's. */
    static Set<String> all(JsonObject plan, String action) {
        Set<String> out = new LinkedHashSet<>(names(plan, action + "s"));
        for (JsonElement s : plan.getAsJsonArray("ladder")) for (JsonElement i : s.getAsJsonObject().getAsJsonArray("items"))
            if (action.equals(ScriptPolicy.str(i.getAsJsonObject(), "action"))) out.add(ScriptPolicy.str(i.getAsJsonObject(), "name"));
        return out;
    }

    /** "A deck can have any number of cards named ..." and the like: made for many copies, so one copy is never suggested. */
    static void copies() throws Exception {
        List<String> bad = new ArrayList<>();
        for (String style : new String[] { null, "tribal", "reanimator", "burn" }) for (int bracket : new int[] { 2, 3, 4 }) {
            Set<String> adds = all(OptimizerPlan.plan(scion(), OptimizerTests.data(), style, bracket, null), "add");
            System.out.println("  Scion, style " + style + ", bracket " + bracket + ": in " + adds);
            for (String n : adds) if (Optimizer.oracle(card(n).getRules()).contains("A deck can have ")) bad.add(style + "/" + bracket + ": " + n);
        }
        LiveTests.check(bad.isEmpty(), "no single copy of a card made for many: " + bad);
        // the whole group is out of the candidates, for every colour
        List<String> group = new ArrayList<>();
        for (OptimizerPool.Cand x : OptimizerPool.candidates(List.of("Scion of the Ur-Dragon"), 31, Set.of(), OptimizerTests.data()))
            if (Optimizer.oracle(x.card().getRules()).contains("A deck can have ")) group.add(x.name());
        LiveTests.check(group.isEmpty(), "never a candidate: " + group);
    }

    /** A commander that puts cards into your graveyard: the cards that bring them back are its engine, never a cut. */
    static void reanimation() throws Exception {
        List<String> bad = new ArrayList<>();
        for (String style : new String[] { null, "tribal", "goodstuff", "control" }) for (int bracket : new int[] { 2, 3, 4 }) {
            Set<String> cuts = all(OptimizerPlan.plan(scion(), OptimizerTests.data(), style, bracket, null), "cut");
            System.out.println("  Scion, style " + style + ", bracket " + bracket + ": out " + cuts);
            for (String n : REANIMATION) if (cuts.contains(n)) bad.add(style + "/" + bracket + ": " + n);
        }
        LiveTests.check(bad.isEmpty(), "Scion keeps its reanimation: " + bad);
        // the rule reads the commander's text: who fills your graveyard, and who does not
        for (String n : new String[] { "Scion of the Ur-Dragon", "Sidisi, Brood Tyrant", "Gisa and Geralf", "Syr Konrad, the Grim", "Grenzo, Dungeon Warden" })
            LiveTests.check(Optimizer.fillsGraveyard(Optimizer.oracle(card(n).getRules())), n + " fills your graveyard");
        for (String n : new String[] { "Pantlaza, Sun-Favored", "Asmira, Holy Avenger", "Bruvac the Grandiloquent", "Phenax, God of Deception", "Firesong and Sunspeaker" })
            LiveTests.check(!Optimizer.fillsGraveyard(Optimizer.oracle(card(n).getRules())), n + " does not");
        for (String n : REANIMATION) LiveTests.check(Optimizer.bringsBack(card(n).getRules()), n + " brings cards back");
        for (String n : new String[] { "Regrowth", "Scavenging Ooze", "Crucible of Worlds", "Bloodghast", "Counterspell" })
            LiveTests.check(!Optimizer.bringsBack(card(n).getRules()), n + " is no reanimation");
    }

    /** "Lands only": every swap is a land for a land; spells, deck size, number of lands and bracket stay, whatever bracket was asked for. */
    static void lands() throws Exception {
        int[][] makes = { { 1, 31 }, { 5, 31 }, { 31, 31 }, { 31, 31 }, { 0, 31 }, { 0, 31 }, { 6, 31 }, { 8, 9 } };
        String[] of = { "Plains", "Godless Shrine", "Command Tower", "Evolving Wilds", "Cavern of Souls", "Ancient Tomb", "Polluted Delta", "Wooded Foothills" };
        for (int i = 0; i < of.length; i++) LiveTests.check(OptimizerPlan.makes(card(of[i]).getRules(), makes[i][1]) == makes[i][0], of[i] + " makes " + OptimizerPlan.makes(card(of[i]).getRules(), makes[i][1]));
        check("Scion", scion(), 4, List.of());
        String[] boros = { "Lightning Helix", "Boros Charm", "Lightning Bolt", "Chaos Warp", "Swords to Plowshares", "Sol Ring", "Arcane Signet", "Comet Storm", "Blasphemous Act", "Fiery Confluence",
            "Sunforger", "Electrostatic Field", "Guttersnipe", "Fireblast", "Fireball", "Banefire", "Star of Extinction", "Chain Reaction", "Young Pyromancer", "Solphim, Mayhem Dominus" };
        // Ancient Tomb is a Game Changer: it stays, so the bracket does; the Island can't be played; Plains outnumber what the red cards ask for
        Deck d = deck("Firesong and Sunspeaker", new String[] { "Plains" }, boros, new String[] { "Ancient Tomb", "Island", "Mountain", "Mountain", "Mountain" });
        JsonObject p = check("Boros", d, 2, List.of());
        LiveTests.check(names(p, "cuts").contains("Island") && !names(p, "cuts").contains("Ancient Tomb"), "Island goes, Ancient Tomb stays: " + names(p, "cuts"));
        LiveTests.check(names(p, "cuts").contains("Plains") && !names(p, "cuts").contains("Mountain"), "Plains go: " + names(p, "cuts"));
        Deck red = deck("Firesong and Sunspeaker", new String[] { "Plains" }, boros, new String[] { "Mountain", "Mountain", "Mountain" });
        LiveTests.check(!names(check("Boros, a land kept", red, 3, List.of("Plains")), "cuts").contains("Plains"), "a kept land stays");
        // planned again and again it comes to rest (nothing goes in and out), adds basics too, and keeps enough of them
        Deck now = red;
        Set<String> in = new LinkedHashSet<>(), out = new LinkedHashSet<>();
        int rounds = 0;
        for (; rounds < 15; rounds++) {
            JsonObject r = check("Boros again " + rounds, now, 3, List.of());
            if (names(r, "adds").isEmpty()) break;
            in.addAll(names(r, "adds"));
            out.addAll(names(r, "cuts"));
            now = DeckImport.parse("again", ScriptPolicy.str(r, "text"), true).parsed();
        }
        LiveTests.check(rounds < 15, "the plan comes to rest");
        LiveTests.check(in.contains("Mountain") && in.contains("Command Tower"), "basic and special lands come in: " + in);
        LiveTests.check(java.util.Collections.disjoint(in, out), "nothing goes in and out again: " + in + " / " + out);
        long basics = lines(OptimizerPlan.text(now)).stream().filter(n -> n.equals("Plains") || n.equals("Mountain")).count();
        LiveTests.check(basics >= OptimizerPlan.FEWEST_BASICS[2], basics + " basics left");
        for (String precon : new String[] { "Token Triumph", "Veloci-Ramp-Tor", "Mirror Mastery" }) check(precon, forge.deck.io.DeckSerializer.fromFile(LiveGame.precon(precon)), 3, List.of());
        // the way the page asks for it, and the plan without it is the plan as before
        LiveTests.check(!OptimizerPlan.plan(red, OptimizerTests.data(), null, 3, null).getAsJsonObject("goal").has("lands"), "off unless asked for");
    }

    private static JsonObject check(String what, Deck deck, int bracket, List<String> keep) throws Exception {
        if (CurveStats.appDir == null) CurveStats.appDir = LiveTests.bridge.resolve("web").resolve("app");
        JsonObject p = OptimizerPlan.plan(deck, OptimizerTests.data(), null, bracket, null, keep, true);
        List<String> out = names(p, "cuts"), in = names(p, "adds");
        System.out.println("  " + what + ": " + p.getAsJsonArray("swaps") + " | " + p.get("note"));
        for (JsonElement e : p.getAsJsonArray("cuts")) System.out.println("    - " + ScriptPolicy.str(e.getAsJsonObject(), "name") + ": " + ScriptPolicy.str(e.getAsJsonObject(), "why"));
        for (JsonElement e : p.getAsJsonArray("adds")) System.out.println("    + " + ScriptPolicy.str(e.getAsJsonObject(), "name") + ": " + ScriptPolicy.str(e.getAsJsonObject(), "why"));
        LiveTests.check(out.size() == in.size() && out.size() <= OptimizerPlan.MAX_SWAPS && p.getAsJsonArray("swaps").size() == in.size(), what + ": as many in as out");
        for (String n : out) LiveTests.check(card(n).getRules().getType().isLand(), what + ": only lands go: " + n);
        for (String n : in) LiveTests.check(card(n).getRules().getType().isLand(), what + ": only lands come: " + n);
        List<String> expect = lines(OptimizerPlan.text(deck));
        for (String n : out) LiveTests.check(expect.remove(n), what + ": " + n + " was in the deck");
        expect.addAll(in);
        java.util.Collections.sort(expect);
        LiveTests.check(expect.equals(lines(ScriptPolicy.str(p, "text"))), what + ": the new list is the old one with these swaps, nothing else");
        JsonObject was = p.getAsJsonObject("before").getAsJsonObject("bracket"), now = p.getAsJsonObject("after").getAsJsonObject("bracket");
        LiveTests.check(was.get("bracket").equals(now.get("bracket")) && was.get("gameChangers").equals(now.get("gameChangers")), what + ": the bracket stays: " + was + " -> " + now);
        return p;
    }

    /** One bracket for the table (Play setup sends it with every random rival): three different precons that really read as that bracket. */
    static void tableBracket() throws Exception {
        AppServer app = new AppServer(java.nio.file.Files.createTempDirectory("labpicks").toFile(), LiveTests.bridge.resolve("web"));
        for (int bracket : new int[] { 2, 3 }) for (int game = 1; game <= 5; game++) {
            List<JsonElement> seats = new ArrayList<>(List.of(new com.google.gson.JsonPrimitive("precon:Veloci-Ramp-Tor")));
            for (int i = 0; i < 3; i++) {
                JsonObject s = new JsonObject();
                s.addProperty("random", true);
                s.addProperty("bracket", bracket);
                seats.add(s);
            }
            Set<String> taken = new java.util.HashSet<>();
            app.reservePrecons(seats, taken);
            java.util.Random random = new java.util.Random(game);
            Set<String> dealt = new LinkedHashSet<>();
            for (int i = 1; i < 4; i++) {
                Deck d = app.resolveDeck(seats.get(i), true, random, "Rival " + i, taken);
                dealt.add(d.getName());
                int b = BracketAnalyzer.analyze(BracketAnalyzer.cardsOf(d), OptimizerTests.data()).get("bracket").getAsInt();
                LiveTests.check(b == bracket, d.getName() + " is Bracket " + b + ", asked for " + bracket);
            }
            System.out.println("  Bracket " + bracket + ": " + dealt);
            LiveTests.check(dealt.size() == 3, "three different decks: " + dealt);
        }
    }

    /** A saved list, one entry per copy. */
    private static List<String> lines(String text) {
        List<String> out = new ArrayList<>();
        for (String l : text.split("\n")) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("^(\\d+) (.+?)(?: \\([A-Za-z0-9]{2,6}\\)(?: \\S+)?)?$").matcher(l.trim());
            if (m.matches()) for (int i = 0; i < Integer.parseInt(m.group(1)); i++) out.add(m.group(2));
        }
        java.util.Collections.sort(out);
        return out;
    }
}
