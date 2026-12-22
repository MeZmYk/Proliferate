package mtgar.bridge;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * 0.3.3: "gain control of target creature" when all it could take is yours already (Simic Manipulator, which is its own target): offered,
 * but no reason to stop. Each entry of TESTS: name, "always" or "named".
 */
final class OwnStealTests {
    private OwnStealTests() {}

    static final String[][] TESTS = { {"ownStealQuiet", "always"}, {"ownStealStops", "always"}, {"ownStealAttacked", "always"}, {"ownStealOffered", "always"}, {"ownStealConfirm", "always"},
        {"ownStealNoMana", "always"}, {"costControlTwice", "always"}, {"costPrintedX", "always"} };

    static void run(String name) throws Exception {
        switch (name) {
            case "ownStealQuiet" -> quiet();
            case "ownStealStops" -> stops();
            case "ownStealAttacked" -> attacked();
            case "ownStealOffered" -> offered();
            case "ownStealConfirm" -> confirm();
            case "ownStealNoMana" -> noMana();
            case "costControlTwice" -> controlTwice();
            case "costPrintedX" -> printedX();
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }

    private static final String MANIPULATOR = "Simic Manipulator|Counters:P1P1=2", ACTIVATE = "Activate Simic Manipulator", LAST = "Last chance before your turn";

    /** Your turn 1, the opponent's turn 2; everybody gives up at the start of your turn 3. Nothing in hand unless named. */
    private static HuntStopsTests.Seat play(String title, String settings, Function<JsonObject, JsonObject> brain, String mine, String theirs, String... more) throws Exception {   // more: your hand, another line of the board
        List<String> board = new ArrayList<>(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true", "p0life=30", "p1life=30", "p0hand=" + (more.length > 0 ? more[0] : ""), "p1hand=",
                "p0library=" + BoardsQaTests.many("Island", 12), "p1library=" + BoardsQaTests.many("Forest", 12), "p0battlefield=" + mine, "p1battlefield=" + theirs));
        if (more.length > 1) board.add(more[1]);
        HuntStopsTests.Seat you = new HuntStopsTests.Seat(settings, d -> d.has("state") && BoardsQaTests.turn(d) >= 3 ? BoardsQaTests.concede() : brain.apply(d));
        BoardsQaTests.Bot opp = new BoardsQaTests.Bot(d -> d.has("state") && BoardsQaTests.turn(d) >= 3 ? BoardsQaTests.concede()
                : BoardsQaTests.is(d, "attack") && BoardsQaTests.opt(d, "Hill Giant") >= 0 ? BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Hill Giant")) : null);
        BoardsQaTests.play(board, 60,
                new BoardsQaTests.S("You", you), new BoardsQaTests.S("Opponent", opp));
        you.show(title);
        LiveTests.check(you.lastState != null && you.lastState.get("turn").getAsInt() >= 2, title + ": the game went past your turn");
        return you;
    }

    /** Nothing to take but what is yours: neither your turn nor the opponent's end step waits. Each row fails without the change. */
    static void quiet() throws Exception {
        String[][] rows = {   // title, yours, the opponent's
            { "alone", MANIPULATOR, "Forest" },
            { "with your own Grizzly Bears", MANIPULATOR + ";Grizzly Bears", "Forest" },
            { "the opponent's Craw Wurm is too big for two counters", MANIPULATOR, "Forest;Craw Wurm" },
        };
        List<String> bad = new ArrayList<>();
        for (String[] w : rows) {
            HuntStopsTests.Seat you = play(w[0], "{'autoEndTurn':true}", d -> null, w[1], w[2]);
            if (you.asked("T1 ") || you.asked("T2 ")) bad.add(w[0] + ": " + you.asks);
        }
        LiveTests.check(bad.isEmpty(), "no question about a theft of your own creature: " + bad);
    }

    /** Something to gain: asked in your main phase and at the last chance before your turn, as before the change. */
    static void stops() throws Exception {
        String[][] rows = {
            { "the opponent's Grizzly Bears", MANIPULATOR, "Forest;Grizzly Bears" },
            { "your Grizzly Bears, controlled by the opponent", MANIPULATOR, "Forest;Grizzly Bears|Owner:P0" },
            { "the opponent's Grizzly Bears, controlled by you", MANIPULATOR + ";Grizzly Bears|Owner:P1", "Forest" },
            { "your own Phantasmal Bear, which reacts to being a target", MANIPULATOR + ";Phantasmal Bear", "Forest" },
        };
        List<String> bad = new ArrayList<>();
        for (String[] w : rows) {
            HuntStopsTests.Seat you = play(w[0], "{'autoEndTurn':true}", d -> null, w[1], w[2]);
            if (!you.asked("T1 MAIN1") || !you.asked("T2 END_OF_TURN", LAST)) bad.add(w[0] + ": " + you.asks);
        }
        // your creature, taken back only until end of turn: with the Manipulator you keep it, so main phase 2 asks
        String[][] back = {
            { "taken back from Control Magic", MANIPULATOR + ";Grizzly Bears|Id:5;Mountain;Mountain;Mountain", "Forest;Control Magic|AttachedTo:5" },
            { "taken back from an opponent who controls it for good", MANIPULATOR + ";Mountain;Mountain;Mountain", "Forest;Grizzly Bears|Owner:P0" },
        };
        for (String[] w : back) {
            boolean[] yours = { false };
            Function<JsonObject, JsonObject> cast = HuntStopsTests.casts("Act of Treason>Grizzly Bears");
            HuntStopsTests.Seat you = play(w[0], "{'autoEndTurn':true}", d -> {
                if (d.has("state") && BoardsQaTests.turn(d) == 1 && BoardsQaTests.phase(d).equals("MAIN2")) yours[0] = BoardsQaTests.count(d.getAsJsonObject("state"), "You", "battlefield", "Grizzly Bears") == 1;
                return cast.apply(d);
            }, w[1], w[2], "Act of Treason");
            if (!you.asked("T1 MAIN2") || !yours[0]) bad.add(w[0] + ": yours in main phase 2: " + yours[0] + ", " + you.asks);
        }
        LiveTests.check(bad.isEmpty(), "asked in your main phase and at the last chance: " + bad);
    }

    /** Hill Giant attacks you: asked as before, though the Manipulator could only take itself. */
    static void attacked() throws Exception {
        HuntStopsTests.Seat you = play("Hill Giant attacks", "{'autoEndTurn':true}", d -> null, MANIPULATOR, "Forest;Hill Giant");
        LiveTests.check(you.asked("T2 COMBAT_DECLARE_ATTACKERS"), "the attack still asks: " + you.asks);
    }

    /** Stopped for another reason: the ability is there as payable and works on your own creature; X goes from 1 to the counters there are. */
    static void offered() throws Exception {
        List<String> values = new ArrayList<>();
        boolean[] used = { false };
        HuntStopsTests.Seat you = play("offered and used", "{'autoEndTurn':false}", d -> {
            if (BoardsQaTests.is(d, "priority") && !used[0]) for (JsonElement e : d.getAsJsonArray("options")) {
                JsonObject o = e.getAsJsonObject();
                if (!ScriptPolicy.str(o, "label").startsWith(ACTIVATE) || o.has("affordable") && !o.get("affordable").getAsBoolean()) continue;
                used[0] = true;
                return BoardsQaTests.pick(d, o.get("id").getAsInt());
            }
            if (BoardsQaTests.is(d, "number")) {
                for (JsonElement e : d.getAsJsonArray("options")) if (!e.getAsJsonObject().has("button")) values.add(ScriptPolicy.str(e.getAsJsonObject(), "label"));
                return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "2"));
            }
            return BoardsQaTests.opt(d, "Grizzly Bears") >= 0 && !BoardsQaTests.is(d, "attack") && !BoardsQaTests.is(d, "priority") ? BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Grizzly Bears")) : null;
        }, MANIPULATOR + ";Grizzly Bears", "Forest");
        LiveTests.check(used[0], "the ability is offered as payable");
        LiveTests.check(values.equals(List.of("1", "2")), "two counters: X is 1 or 2, no more: " + values);
        JsonObject m = null;
        for (JsonElement e : BoardsQaTests.player(you.lastState, "You").getAsJsonArray("battlefield")) if (ScriptPolicy.str(e.getAsJsonObject(), "name").equals("Simic Manipulator")) m = e.getAsJsonObject();
        LiveTests.check(m != null && !String.valueOf(m.get("counters")).contains("2"), "the two counters are gone: " + (m == null ? "no Manipulator" : m.get("counters")));
    }

    /**
     * X that isn't mana (counters, Knights to tap, artifacts to sacrifice) with only the mana for the rest: your main phase asks and the
     * ability is payable. Before, X more mana was asked for, and the turn was passed. Last: the same with one land too few.
     */
    static void noMana() throws Exception {
        String three = "Simic Manipulator|Counters:P1P1=3", bears = "Forest;Grizzly Bears;Hill Giant";
        String[][] rows = {   // title, yours, the option, payable?, your graveyard
            { "Simic Manipulator, no land", three, "Simic Manipulator", "yes", "" }, { "Simic Manipulator, one Island", three + ";Island", "Simic Manipulator", "yes", "" },
            { "Aryel, {B} and two Knights", "Aryel, Knight of Windgrace;White Knight;White Knight;Swamp", "Aryel, Knight of Windgrace", "yes", "" },
            { "Aryel, no Swamp", "Aryel, Knight of Windgrace;White Knight;White Knight", "Aryel, Knight of Windgrace", "no", "" },
            { "Ruthless Technomancer, {2}{B} and two artifacts", "Ruthless Technomancer;Ornithopter;Ornithopter;Swamp;Swamp;Swamp", "Ruthless Technomancer", "yes", "Grizzly Bears" },
        };
        List<String> bad = new ArrayList<>();
        for (String[] w : rows) {
            boolean[] payable = { false };
            HuntStopsTests.Seat you = play(w[0], "{'autoEndTurn':true}", d -> {
                if (!BoardsQaTests.is(d, "priority") || BoardsQaTests.turn(d) != 1 || !BoardsQaTests.phase(d).equals("MAIN1")) return null;
                for (JsonElement e : d.getAsJsonArray("options")) {
                    JsonObject o = e.getAsJsonObject();
                    String l = ScriptPolicy.str(o, "label");
                    if (l.startsWith("Activate " + w[2]) && l.matches("(?s).*(power X|counters removed this way).*") && !(o.has("affordable") && !o.get("affordable").getAsBoolean())) payable[0] = true;
                }
                return null;
            }, w[1], bears, w[4].isEmpty() ? new String[0] : new String[] { "", "p0graveyard=" + w[4] });
            if (payable[0] != w[3].equals("yes") || payable[0] && !you.asked("T1 MAIN1")) bad.add(w[0] + ": payable " + payable[0] + ", " + you.asks);
        }
        // and played to the end: X = 2 takes the Bears
        boolean[] used = { false };
        HuntStopsTests.Seat you = play("Simic Manipulator takes the Bears", "{'autoEndTurn':true}", d -> {
            if (BoardsQaTests.is(d, "priority") && !used[0] && BoardsQaTests.opt(d, ACTIVATE) >= 0) {
                used[0] = true;
                return BoardsQaTests.pick(d, BoardsQaTests.opt(d, ACTIVATE));
            }
            if (BoardsQaTests.is(d, "number")) return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "2"));
            return BoardsQaTests.is(d, "target") || BoardsQaTests.is(d, "choose") ? BoardsQaTests.opt(d, "Grizzly Bears") >= 0 ? BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Grizzly Bears")) : null : null;
        }, three, bears);
        if (BoardsQaTests.count(you.lastState, "You", "battlefield", "Grizzly Bears") != 1) bad.add("Grizzly Bears are not yours: " + you.asks);
        LiveTests.check(bad.isEmpty(), "X that isn't mana costs no mana: " + bad);
    }

    /** The tap and return costs whose own words already end in "you control" (every one in the card files). */
    static void controlTwice() {
        String[][] rows = {   // card, its cost, what the text must have
            { "Resonance Technician, Glacian", "T tapXType<X/Artifact/artifacts you control>", "untapped artifacts you control" },
            { "The Archimandrite", "tapXType<3/Advisor.YouCtrl;Monk.YouCtrl;Artificer.YouCtrl/Advisors, Artificers, and/or Monks you control>", "Monks you control" },
            { "a creature with flying", "tapXType<1/Creature.withFlying+Other/creature you control with flying>", "creature you control with flying" },
            { "Arcanis, the Omnipotent Avatar", "Return<1/Creature.cmcEQX/creature you control with mana value X>", "creature you control with mana value X" },
            { "Waterspout Djinn", "Return<1/Island.untapped+YouCtrl/untapped Island you control>", "untapped Island you control" },
            { "Zareth San, the Trickster", "Return<1/Rogue.unblocked+attacking+YouCtrl/unblocked attacking Rogue you control>", "unblocked attacking Rogue you control" },
        };
        List<String> bad = new ArrayList<>();
        for (String[] w : rows) {
            String raw = new forge.game.cost.Cost(w[1], true).toString(), t = Decider.cleanText(raw, null);
            System.out.println("    " + w[0] + ": " + raw + " -> " + t);
            if (!t.contains(w[2]) || t.contains("you controls") || t.split("you control", -1).length != 2) bad.add(w[0] + ": " + t);
        }
        String two = "Tap an untapped creature you control: Creatures you control gain haste.";   // said of two things: both stay
        if (!two.equals(Decider.cleanText(two, null))) bad.add(Decider.cleanText(two, null));
        LiveTests.check(bad.isEmpty(), "\"you control\" is said once: " + bad);
    }

    /** The cards whose cost of X things Forge writes with another count, or whose card says "any number of": the cost, what it must say. */
    private static final String[][] COUNTS = {
            { "Apothecary White", "tapXType<X/Food>", "X" },
            { "Arcbound Javelineer", "SubCounter<X/P1P1>", "X" },
            { "Arcee, Sharpshooter", "SubCounter<X/P1P1/NICKNAME>", "one or more" },
            { "Aryel, Knight of Windgrace", "tapXType<X/Knight>", "X" },
            { "Auntie Blyte, Bad Influence", "SubCounter<X/P1P1/NICKNAME>", "X" },
            { "Black Mana Battery", "SubCounter<X/CHARGE>", "stays" },
            { "Blademane Baku", "SubCounter<X/KI>", "X" },
            { "Blue Mana Battery", "SubCounter<X/CHARGE>", "stays" },
            { "Bottomless Vault", "SubCounter<X/STORAGE>", "stays" },
            { "Brain in a Jar", "SubCounter<X/CHARGE>", "X" },
            { "Campsite Cuisine", "Sac<X/Food>", "X" },
            { "Chamber Sentry", "SubCounter<X/P1P1>", "X" },
            { "Chatterfang, Squirrel General", "Sac<X/Squirrel>", "X" },
            { "Copper-Leaf Angel", "Sac<X/Land>", "X" },
            { "Corpseweft", "ExileFromGrave<X/Creature>", "one or more" },
            { "Hierophant Bio-Titan", "RemoveAnyCounter<X/P1P1/Creature>", "any number of" },
            { "Corpse Cobble", "Sac<X/Creature/creature>", "stays" },
            { "Cruel Sadist", "SubCounter<X/P1P1>", "X" },
            { "Dargo, the Shipwrecker", "Sac<X/Artifact;Creature/any number of artifacts and/or creatures>", "stays" },
            { "Devastating Summons", "Sac<X/Land>", "X" },
            { "Devouring Greed", "Sac<X/Spirit>", "stays" },
            { "Devouring Rage", "Sac<X/Spirit>", "stays" },
            { "Dwarven Hold", "SubCounter<X/STORAGE>", "stays" },
            { "Extus, Oriq Overlord", "Sac<X/Creature/any number of creatures>", "stays" },
            { "Firecat Blitz", "Sac<X/Mountain>", "X" },
            { "Flash of Insight", "ExileFromGrave<X/Card.Blue+Other/blue cards>", "X" },
            { "Fountain of Cho", "SubCounter<X/STORAGE>", "stays" },
            { "Geistflame Reservoir", "SubCounter<X/CHARGE>", "stays" },
            { "Glacian, Powerstone Engineer", "tapXType<X/Artifact/artifacts you control>", "X" },
            { "Gorex, the Tombshell", "ExileFromGrave<X/Creature/creature cards>", "stays" },
            { "Green Mana Battery", "SubCounter<X/CHARGE>", "stays" },
            { "Grim Hireling", "Sac<X/Treasure>", "X" },
            { "Harvest Pyre", "ExileFromGrave<X/Card>", "X" },
            { "Hazel of the Rootbloom", "tapXType<X/Card.token/token>", "X" },
            { "Hollow Trees", "SubCounter<X/STORAGE>", "stays" },
            { "Icatian Store", "SubCounter<X/STORAGE>", "stays" },
            { "Immoral Bargain", "Sac<X/Creature>", "X" },
            { "Infused Arrows", "SubCounter<X/CHARGE>", "X" },
            { "Insatiable Frugivore", "Sac<X/Food>", "X" },
            { "Krav, the Unredeemed", "Sac<X/Creature/creatures>", "X" },
            { "Kyren Toy", "SubCounter<X/CHARGE>", "X" },
            { "Lonis, Cryptozoologist", "Sac<X/Clue>", "X" },
            { "Ludevic, Necrogenius", "ExileFromGrave<X/Creature/creature cards>", "X" },
            { "Mage-Ring Network", "SubCounter<X/STORAGE>", "stays" },
            { "Marath, Will of the Wild", "SubCounter<X/P1P1/NICKNAME>", "X" },
            { "Mercadian Bazaar", "SubCounter<X/STORAGE>", "stays" },
            { "Mercadian Lift", "SubCounter<X/WINCH>", "X" },
            { "Merchant's Dockhand", "tapXType<X/Artifact>", "X" },
            { "Myr Battlesphere", "tapXType<X/Myr>", "X" },
            { "Necropolis Fiend", "ExileFromGrave<X/Card>", "X" },
            { "Nethergoyf", "ExileFromGrave<X/Card.Other+withTypesGE4/other cards from your graveyard with four or more card types among them>", "stays" },
            { "Night Dealings", "SubCounter<X/THEFT>", "X" },
            { "Nyssa of Traken", "Sac<X/Artifact>", "stays" },
            { "Ore-Rich Stalactite", "ExileFromGrave<X/Instant.Red+Other;Sorcery.Red+Other/red instant and/or sorcery cards>", "stays" },
            { "Painbringer", "ExileFromGrave<X/Card.YouCtrl>", "stays" },
            { "Petalmane Baku", "SubCounter<X/KI>", "X" },
            { "Quillmane Baku", "SubCounter<X/KI>", "X" },
            { "Radiant Lotus", "Sac<X/Artifact>", "one or more" },
            { "Red Mana Battery", "SubCounter<X/CHARGE>", "stays" },
            { "Resonance Technician", "tapXType<X/Artifact/artifacts you control>", "X" },
            { "Rottenmouth Viper", "Sac<X/Permanent.nonLand/nonland permanent>", "stays" },
            { "Rushwood Grove", "SubCounter<X/STORAGE>", "stays" },
            { "Ruthless Technomancer", "Sac<X/Artifact>", "X" },
            { "Sand Silos", "SubCounter<X/STORAGE>", "stays" },
            { "Saprazzan Cove", "SubCounter<X/STORAGE>", "stays" },
            { "Secluded Starforge", "tapXType<X/Artifact>", "X" },
            { "Sephiroth, Fabled SOLDIER", "Sac<X/Creature.Other/another creature>", "stays" },
            { "Simic Manipulator", "SubCounter<X/P1P1>", "one or more" },
            { "Skeletal Scrying", "ExileFromGrave<X/Card>", "X" },
            { "Skullmane Baku", "SubCounter<X/KI>", "X" },
            { "Subterranean Hangar", "SubCounter<X/STORAGE>", "stays" },
            { "Summons of Saruman", "ExileFromGrave<X/Card>", "X" },
            { "Talon of Pain", "SubCounter<X/CHARGE>", "X" },
            { "Tetravus", "SubCounter<X/P1P1>", "stays" },
            { "Tetravus", "Exile<X/Creature.IsRemembered/Tetravite>", "stays" },
            { "The Astonishing Ant-Man", "SubCounter<X/P1P1>", "stays" },
            { "Torgaar, Famine Incarnate", "Sac<X/Creature>", "stays" },
            { "Vicious Betrayal", "Sac<X/Creature>", "stays" },
            { "Waxmane Baku", "SubCounter<X/KI>", "X" },
            { "White Mana Battery", "SubCounter<X/CHARGE>", "stays" },
            { "Yotia Declares War", "tapXType<X/Artifact>", "stays" },
    };

    /** Costs say X where the card says X, "any number of" where the card says that: option, cost field, question and log alike. */
    static void printedX() {
        List<String> bad = new ArrayList<>();
        java.util.regex.Pattern said = java.util.regex.Pattern.compile("(?i)(tap|sacrifice|exile|remove) (X|one or more|any number of) .*?(?= you control| from |$)");
        for (String[] w : COUNTS) {
            JsonObject card = new JsonObject(), option = new JsonObject(), bears = new JsonObject(), other = new JsonObject();
            card.addProperty("name", w[0]);
            option.add("card", card);
            bears.addProperty("name", "Grizzly Bears");
            other.add("card", bears);
            String raw = new forge.game.cost.Cost(w[1], true).toString(), given = Decider.cleanText(raw, other);   // given to another card: Forge's words
            String cost = Decider.cleanText(raw, option), label = Decider.cleanText("Activate " + w[0] + " (Alice, #12): " + raw + ": Draw a card.", option);
            String named = raw.replace("NICKNAME", w[0]).replace("CARDNAME", w[0]);
            String question = Decider.cleanText(w[0] + "  - " + named + ": Draw a card.\n\nSelect.", null), log = Decider.cleanLog("Add To Stack: Alice activated " + w[0] + " - " + named + ": Draw a card.");
            System.out.println("    " + w[0] + ": " + given + " -> " + cost);
            if (w[2].equals("stays")) {
                if (!cost.replace(w[0], "Grizzly Bears").equals(given)) bad.add(w[0] + ", must stay: " + cost);
            } else {   // the very words of the card
                java.util.regex.Matcher m = said.matcher(cost);
                if (!m.find() || !m.group(2).equals(w[2]) || cost.equals(given.replace("Grizzly Bears", w[0]))) bad.add(w[0] + ": " + cost);
                else if (!CostWords.textOf(w[0]).toLowerCase(java.util.Locale.ROOT).contains(m.group().toLowerCase(java.util.Locale.ROOT))) bad.add(w[0] + ", not on the card: " + m.group());
            }
            for (String t : new String[] { label, question, log }) if (!t.contains(cost)) bad.add(w[0] + ", other words: " + t);
        }
        String none = "Tap any number of untapped Knights you control: Draw a card.";   // no card named
        if (!none.equals(Decider.cleanText(none, null))) bad.add(Decider.cleanText(none, null));
        LiveTests.check(bad.isEmpty(), "a cost says X as the card does: " + bad);
    }

    /** The question before the counters go names the X you chose ("Remove X +1/+1 counter from Simic Manipulator?" before). */
    static void confirm() throws Exception {
        String[][] words = {
            { "Remove 1 +1/+1 counter(s) from A?", "Remove 1 +1/+1 counter from A?" }, { "Remove 2 +1/+1 counter(s) from A?", "Remove 2 +1/+1 counters from A?" },
            { "Remove 11 -1/-1 counter(s) from A?", "Remove 11 -1/-1 counters from A?" }, { "Remove 1 charge counter(s) from A?", "Remove 1 charge counter from A?" },
            { "Remove 3 charge counter(s) from A?", "Remove 3 charge counters from A?" }, { "Discard 1 card(s)", "Discard 1 card" }, { "Discard 2 card(s)", "Discard 2 cards" },
            { "Choose card(s)", "Choose cards" },
        };
        List<String> bad = new ArrayList<>();
        for (String[] w : words) if (!w[1].equals(Decider.cleanText(w[0], null))) bad.add(w[0] + " -> " + Decider.cleanText(w[0], null));
        for (int x = 1; x <= 2; x++) {
            String n = String.valueOf(x), want = "Remove " + (x == 1 ? "1 +1/+1 counter" : "2 +1/+1 counters") + " from Simic Manipulator?";
            boolean[] used = { false };
            List<String> asked = new ArrayList<>();
            play("X = " + n, "{'autoEndTurn':false}", d -> {
                String q = ScriptPolicy.str(d, "prompt");
                if (q.contains("Remove ") && q.contains("counter") && q.contains(" from ") && !BoardsQaTests.is(d, "priority")) asked.add(q);
                if (BoardsQaTests.is(d, "priority") && !used[0] && BoardsQaTests.opt(d, ACTIVATE) >= 0) {
                    used[0] = true;
                    return BoardsQaTests.pick(d, BoardsQaTests.opt(d, ACTIVATE));
                }
                if (BoardsQaTests.is(d, "number")) return BoardsQaTests.pick(d, BoardsQaTests.opt(d, n));
                return BoardsQaTests.is(d, "target") && BoardsQaTests.opt(d, "Ornithopter") >= 0 ? BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Ornithopter")) : null;
            }, MANIPULATOR + ";Ornithopter", "Forest");
            System.out.println("    asked: " + asked);
            if (asked.stream().noneMatch(q -> q.contains(want))) bad.add("X = " + n + ": " + asked);
        }
        LiveTests.check(bad.isEmpty(), "the question names the number, with the right plural: " + bad);
    }
}
