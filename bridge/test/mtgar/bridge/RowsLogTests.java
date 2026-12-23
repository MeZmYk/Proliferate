package mtgar.bridge;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/** 0.3.3 checklist rows: log wording and game results. Each entry of TESTS: name, "always" or "named" (runs only when named). */
final class RowsLogTests {
    private RowsLogTests() {}

    static final String[][] TESTS = {
        {"rowsLogWording", "always"}, {"rowsLogMessages", "always"}, {"rowsLogNotices", "always"}, {"rowsLogRecords", "always"},
        {"rowsLogDeckFiles", "always"}, {"rowsLogSpells", "always"}, {"rowsLogFizzles", "always"}, {"rowsLogDamage", "always"},
        {"rowsLogTeam", "always"}, {"rowsLogArchenemy", "always"}, {"rowsLogArchenemyLeft", "always"}, {"rowsLogSaved", "always"}, {"rowsLogTimes", "always"}, {"rowsLogDeckLists", "always"}, {"rowsLogSecretCasts", "always"}, {"rowsLogTaken", "always"}, {"rowsLogOffer", "always"},
        {"rowsLogTeamCombat", "always"}, {"rowsLogLongStep", "always"}, {"rowsLogControlled", "always"}, {"rowsLogNames", "always"}, {"rowsLogAiGames", "named"}, {"rowsLogReplay", "named"},
    };

    static void run(String name) throws Exception {
        switch (name) {
            case "rowsLogWording" -> wording();
            case "rowsLogMessages" -> messages();
            case "rowsLogNotices" -> notices();
            case "rowsLogRecords" -> records();
            case "rowsLogDeckFiles" -> deckFiles();
            case "rowsLogSpells" -> spells();
            case "rowsLogFizzles" -> fizzles();
            case "rowsLogDamage" -> damage();
            case "rowsLogTeam" -> team();
            case "rowsLogArchenemy" -> archenemy();
            case "rowsLogArchenemyLeft" -> archenemyLeft();
            case "rowsLogSaved" -> saved();
            case "rowsLogTimes" -> times();
            case "rowsLogDeckLists" -> deckLists();
            case "rowsLogSecretCasts" -> secretCasts();
            case "rowsLogTaken" -> taken();
            case "rowsLogOffer" -> offer();
            case "rowsLogTeamCombat" -> teamCombat();
            case "rowsLogLongStep" -> longStep();
            case "rowsLogControlled" -> controlledTurn();
            case "rowsLogNames" -> names();
            case "rowsLogAiGames" -> aiGames();
            case "rowsLogReplay" -> replay();
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }

    private static void check(boolean ok, String what) { LiveTests.check(ok, what); }

    private static final List<String> WRONG = java.util.Collections.synchronizedList(new ArrayList<>());

    /** A check that lets the test go on: every one is printed, and allSeen() fails the test at its end when one was wrong. */
    private static void see(boolean ok, String what) {
        System.out.println((ok ? "  ok     " : "  WRONG  ") + what);
        if (!ok) WRONG.add(what);
    }

    private static void allSeen() {
        List<String> bad = new ArrayList<>(WRONG);
        WRONG.clear();
        check(bad.isEmpty(), bad.size() + " wrong: " + String.join(" | ", bad));
    }

    /** Every {row, given, wanted}; all the wrong ones are listed, not only the first. */
    private static void table(String[][] rows, java.util.function.Function<String, String> f) {
        List<String> bad = new ArrayList<>();
        for (String[] r : rows) {
            String got = f.apply(r[1]);
            if (!r[2].equals(got)) bad.add("\n    " + r[0] + ": " + r[1] + "\n      got    " + got + "\n      wanted " + r[2]);
        }
        System.out.println("  " + (rows.length - bad.size()) + " of " + rows.length + " lines right");
        check(bad.isEmpty(), bad.size() + " wrong: " + String.join("", bad));
    }

    // ------------------------------------------------------------------ wording

    /** Raw lines as the engine writes them (GameLogEntry.toString) and what the player reads. */
    static void wording() throws Exception {
        LiveGame.initForge();
        table(new String[][] {
            { "D16", "Combat: ", "" },
            { "D25", "Resolve Stack: You unlocks Bottomless Pool's Door", "Resolved: You unlock the Bottomless Pool door" },
            { "D25", "Resolve Stack: Alice unlocks Shattered Realms' Door", "Resolved: Alice unlocks the Shattered Realms door" },
            { "D28", "Replacement Effect: Prevent the next 4 damage that would be dealt to you this turn. \nShields remain: 4", "Replaced: Prevent the next 4 damage that would be dealt to you this turn." },
            { "D39", "Resolve Stack: The Eldest Reborn - Each opponent sacrifices a creature. [Added once: The Eldest Reborn]", "Resolved: The Eldest Reborn - Each opponent sacrifices a creature." },
            { "D39", "Resolve Stack: I — Scry 2. [Added once: Medomai's Prophecy]", "Resolved: Medomai's Prophecy - I — Scry 2." },
            { "D40", "Resolve Stack: Kargan Dragonlord - You levels up Kargan Dragonlord.", "Resolved: Kargan Dragonlord - You level up Kargan Dragonlord." },
            { "D40", "Damage: You removes two rad counters.", "Damage: You remove two rad counters." },
            { "D40", "Damage: Alice removes a rad counter.", "Damage: Alice removes a rad counter." },
            { "F-21", "Resolve Stack: Disrupt Decorum - You goads Grizzly Bears.", "Resolved: Disrupt Decorum - You goad Grizzly Bears." },
            { "CA-23", "Resolve Stack: Cabal Therapy - You names a card.", "Resolved: Cabal Therapy - You name a card." },
            { "D42", "Damage: Opponent receives 2 poison counter from You", "Damage: Opponent receives 2 poison counters from You" },
            { "D42", "Damage: You receives 1 poison counter from Bob", "Damage: You receive 1 poison counter from Bob" },
            { "D52", "Resolve Stack: You voted for If return gets more votes, each player returns up to two cards from their graveyard to their hand, then you exile Sail into the West. \r\nBob voted for If embark gets more votes or the vote is tied, each player may discard their hand and draw seven cards. ",
                "Resolved: You voted for Return\r\nBob voted for Embark" },
            { "D52", "Resolve Stack: Alice voted for Time\r\nYou voted for Money", "Resolved: Alice voted for Time\r\nYou voted for Money" },
            { "D64", "Resolve Stack: Wishclaw Talisman - You searches their library for a card, puts it into their hand, then shuffles. You chooses a player. You gains control of Wishclaw Talisman (282).",
                "Resolved: Wishclaw Talisman - You search your library for a card, put it into your hand, then shuffle. You choose a player. That player gains control of Wishclaw Talisman." },
            { "D64", "Resolve Stack: Act of Treason - You gains control of Hill Giant.", "Resolved: Act of Treason - You gain control of Hill Giant." },
            { "D69", "Add To Stack: You triggered The Wise Mothman targeting []", "Stack: You triggered The Wise Mothman" },
            { "D69", "Add To Stack: Rival2 triggered Jean-Luc Picard, Luminary targeting [] []", "Stack: Rival2 triggered Jean-Luc Picard, Luminary" },
            { "CA-22", "Add To Stack: You cast Tear Asunder targeting [] [Craw Wurm (12)]", "Stack: You cast Tear Asunder targeting Craw Wurm" },
            { "CA-22", "Add To Stack: You cast Into the Flood Maw targeting [Sol Ring (3)] []", "Stack: You cast Into the Flood Maw targeting Sol Ring" },
            { "CA-22", "Add To Stack: Bob cast Shock targeting [Llanowar Elves]", "Stack: Bob cast Shock targeting Llanowar Elves" },
            { "D69", "Resolve Stack: Up to one target creature becomes a copy of another. (Targeting: [[], Denethor, Stone Seer])", "Resolved: Up to one target creature becomes a copy of another. (targeting Denethor, Stone Seer)" },
            { "D69", "Resolve Stack: When you unlock this door, return up to one target creature to its owner's hand. (Targeting: [])", "Resolved: When you unlock this door, return up to one target creature to its owner's hand." },
            { "same", "Resolve Stack: Shock deals 2 damage. (Targeting: [[Ashling]])", "Resolved: Shock deals 2 damage. (targeting Ashling)" },
            { "D70", "Resolve Stack: Fractured Identity - Exile Grizzly Bears (5). You creates a token that's a copy of .", "Resolved: Fractured Identity - Exile Grizzly Bears. Each player other than its controller creates a token that's a copy of it." },
            { "D70", "Resolve Stack: Nemesis Trap - Exile Soul of New Phyrexia. Alice creates a token that's a copy of . Exile them at the beginning of the next end step.",
                "Resolved: Nemesis Trap - Exile Soul of New Phyrexia. Alice creates a token that's a copy of that creature. Exile them at the beginning of the next end step." },
            { "D70", "Resolve Stack: Rite of Replication - You creates a token that's a copy of Hill Giant.", "Resolved: Rite of Replication - You create a token that's a copy of Hill Giant." },
            { "D71", "Resolve Stack: Oran-Rief, the Vastwood - Put a +1/+1 counter on each valid permanent.", "Resolved: Oran-Rief, the Vastwood - Put a +1/+1 counter on each green creature that entered this turn." },
            { "D71", "Resolve Stack: Shalai, Voice of Plenty - Put a +1/+1 counter on each valid permanent.", "Resolved: Shalai, Voice of Plenty - Put a +1/+1 counter on each creature you control." },
            { "D71", "Resolve Stack: No Such Card - Untap all valid cards.", "Resolved: No Such Card - Untap all affected cards." },
            { "D93", "Resolve Stack: Twisted Image - Twisted Image's power and toughness are switched. You draws a card.", "Resolved: Twisted Image - Switch target creature's power and toughness until end of turn. You draw a card." },
            { "D93", "Resolve Stack: Aquamoeba - Aquamoeba's power and toughness are switched.", "Resolved: Aquamoeba - Aquamoeba's power and toughness are switched." },
            { "D166", "Resolve Stack: Reanimate - Return Shivan Dragon from the graveyard to the battlefield under your control. You loses 0 life.", "Resolved: Reanimate - Return Shivan Dragon from the graveyard to the battlefield under your control. You lose life equal to its mana value." },
            { "CO-13", "Resolve Stack: Reanimate - Return Serra Angel from the graveyard to the battlefield under your control. Alice loses 0 life.", "Resolved: Reanimate - Return Serra Angel from the graveyard to the battlefield under your control. Alice loses life equal to its mana value." },
            { "CO-13", "Resolve Stack: Profane Command - Bob loses 0 life.", "Resolved: Profane Command - Bob loses 0 life." },   // X = 0 was chosen: it is true
            { "CO-12", "Add To Stack: You's Reanimate targets your Krenko, Mob Boss", "Stack: Your Reanimate targets your Krenko, Mob Boss" },
            // lines that were right stay as they are
            { "same", "Combat: Bob assigned Hill Giant to attack You.", "Combat: Bob assigned Hill Giant to attack You." },
            { "same", "Life: Life: You 20 > 14", "Life: Life: You 20 > 14" },
            { "same", "Damage: Hill Giant deals 3 combat damage to You.", "Damage: Hill Giant deals 3 combat damage to You." },
            { "same", "Resolve Stack: Exsanguinate - Alice, Bob and Carol each lose life equal to the life lost this way. (X=3)", "Resolved: Exsanguinate - Alice, Bob and Carol each lose life equal to the life lost this way. (X=3)" },
        }, Decider::cleanLog);
    }

    static void messages() throws Exception {
        LiveGame.initForge();
        table(new String[][] {
            { "D52", "Bob vote Time\r\nCurrent Votes:{Time=[Alice, Bob]}", "Bob votes for Time. Votes so far: Time (Alice, Bob)" },
            { "D52", "Carol vote Money \r\nCurrent Votes:{Time=[Alice, Bob], Money =[Carol]}", "Carol votes for Money. Votes so far: Time (Alice, Bob), Money (Carol)" },
            { "D52", "Bob vote If embark gets more votes or the vote is tied, each player may discard their hand and draw seven cards. \r\nCurrent Votes:{If return gets more votes, each player returns up to two cards from their graveyard to their hand, then you exile Sail into the West. =[You, Alice], If embark gets more votes or the vote is tied, each player may discard their hand and draw seven cards. =[Bob]}",
                "Bob votes for Embark. Votes so far: Return (You, Alice), Embark (Bob)" },
            { "D52", "Alice vote Runeclaw Bear (31)\r\nCurrent Votes:{Runeclaw Bear (31)=[You, Alice]}", "Alice votes for Runeclaw Bear. Votes so far: Runeclaw Bear (You, Alice)" },
            { "D66", "Undercity effect's value is No valid cards", "Undercity found nothing" },
            { "NC-3", "Casey Jones, Jury-Rig Justiciar effect's value is No valid cards", "Casey Jones, Jury-Rig Justiciar found nothing" },
            { "D67", "Sail into the West effect's value for Alice is Alice has kept a hand of 0 cards", "Sail into the West: Alice discards their hand" },
            { "D68", "Fact or Fiction effect's value for Alice is Alice chooses Pile 1", "Fact or Fiction: Alice chooses pile 1" },
            { "D68", "Choose Your Demise effect's value for Brannoc is Brannoc chooses Pile 1:\nPlains\nForest", "Choose Your Demise: Brannoc chooses pile 1 (Plains, Forest)" },
            { "D68", "Choose Your Demise effect's value for Ashling is Ashling chooses Pile 2:", "Choose Your Demise: Ashling chooses pile 2" },
            { "D68", "Mages' Contest effect's value for Bob is topped bid with 3 life", "Mages' Contest: topped bid with 3 life (Bob)" },
            { "same", "Bob chose red", "Bob chose red" },
            { "same", "Attack declaration invalid", "Attack declaration invalid" },
        }, s -> Decider.cleanText(LogWords.message(s), null));
    }

    static void notices() throws Exception {
        LiveGame.initForge();
        table(new String[][] {   // two spaces before the name: Forge's prefix ends in one and the suffix starts with one
            { "CO-10", "Transformed cards in  Bob's battlefield", "Turned face down on Bob's battlefield" },
            { "CO-10", "Transformed cards in  Your battlefield", "Turned face down on your battlefield" },
            { "CO-10", "Transformed cards in  James' battlefield", "Turned face down on James's battlefield" },
        }, s -> LogWords.faceDownNotice(Decider.cleanText(s, null), true));
        check("Transformed on Bob's battlefield".equals(LogWords.faceDownNotice(Decider.cleanText("Transformed cards in  Bob's battlefield", null), false)), "a real transform keeps its word");
        String q = "\n\nDo you want to keep your hand?";
        check(("Your team goes first." + q).equals(LogWords.teamFirst("Ally is going first.\nYou, you are going 4th." + q, true, "You and Ally")), "D216: the ally's team is yours");
        check(("Rival1 and Rival2 go first.\nYour team goes second." + q).equals(LogWords.teamFirst("Rival1 is going first.\nYou are going 2nd." + q, false, "Rival1 and Rival2")), "D216: the other team starts");
        check(q.equals(LogWords.teamFirst(q, true, "x")), "a question without the order stays");
        // D76: Forge's halved turn; a line without words
        check(LogWords.logLine(null, entry("COMBAT", "")) == null, "D16: no line for an empty entry");
        check("Combat: You assigned Hill Giant to attack Bob.".equals(LogWords.logLine(null, entry("COMBAT", "You assigned Hill Giant to attack Bob."))), "other entries as before");
    }

    private static forge.game.GameLogEntry entry(String type, String text) {
        return new forge.game.GameLogEntry(forge.game.GameLogEntryType.valueOf(type), text, null);
    }

    // ------------------------------------------------------------------ results

    private static JsonObject o(String s) { return JsonParser.parseString(s.replace('\'', '"')).getAsJsonObject(); }
    private static String str(JsonObject o, String k) { return ScriptPolicy.str(o, k); }

    private static JsonObject record(String result, boolean stopped) {
        return ValuePack.buildRecord(List.of("You", "Ally", "Rival1", "Rival2"), List.of("A", "B", "C", "D"), o("{'file':'A.txt'}"), false, o(result), 1, null, stopped, 0);
    }

    @SuppressWarnings("unchecked")
    static void records() {
        String teams = "'teams':{'You':0,'Ally':0,'Rival1':1,'Rival2':1}";
        JsonObject win = record("{'winner':'Ally','winners':['You','Ally'],'draw':false,'turns':9,'eliminated':[{'player':'You','how':'combat damage','turn':1},{'player':'Rival1','how':'combat damage','turn':9}]," + teams + "}", false);
        check("win".equals(str(win, "result")) && str(win, "how").startsWith("Won"), "D210: out first, the team won: " + win);
        check(win.getAsJsonArray("opponents").size() == 2 && !win.get("opponents").toString().contains("Ally") && win.get("allies").toString().contains("Ally"), "D224: the ally isn't an opponent: " + win);
        JsonObject left = record("{'winner':'Ally','winners':['Ally'],'draw':false,'turns':9,'eliminated':[{'player':'You','how':'conceded','turn':1}]," + teams + "}", false);
        check("loss".equals(str(left, "result")) && str(left, "how").startsWith("Conceded"), "D210: conceding stays a loss: " + left);
        JsonObject deck = record("{'winner':'Rival2','winners':['Rival1','Rival2'],'draw':false,'turns':3,'eliminated':[{'player':'You','how':'decked','teammate':'Ally','turn':3},{'player':'Ally','how':'decked','turn':3}]," + teams + "}", false);
        check("Lost: Ally drew from an empty library (turn 3)".equals(str(deck, "how")), "D218: " + str(deck, "how"));
        JsonObject own = record("{'winner':'Rival2','winners':['Rival1','Rival2'],'draw':false,'turns':3,'eliminated':[{'player':'You','how':'decked','turn':3}]}", false);
        check("Lost by drawing from an empty library (turn 3)".equals(str(own, "how")), "your own library: as before: " + str(own, "how"));
        check(own.getAsJsonArray("opponents").size() == 3 && !own.has("allies"), "without teams everyone else is an opponent");
        // F-27: Commander, one rival, 20 life
        String plain = "{'winner':'You','draw':false,'turns':5,'startingLife':%d}";
        java.util.function.Function<Object[], JsonObject> rec = a -> ValuePack.buildRecord((List<String>) a[0], (List<String>) a[0], null, (Boolean) a[1], o(String.format(plain, (Integer) a[2])), 1, null, false, 0);
        check("Duel Commander".equals(str(rec.apply(new Object[] { List.of("You", "Bob"), true, 20 }), "formatLabel")), "F-27: one rival at 20 life");
        check(!rec.apply(new Object[] { List.of("You", "Bob"), true, 40 }).has("formatLabel") && !rec.apply(new Object[] { List.of("You", "Bob", "Al"), true, 20 }).has("formatLabel")
                && !rec.apply(new Object[] { List.of("You", "Bob"), false, 20 }).has("formatLabel"), "F-27: 40 life, two rivals or Constructed is not a duel");
        check(AppServer.winners(o("{'winner':'Ally','winners':['You','Ally']}")).equals(List.of("You", "Ally")), "D219: the whole team");
        check(AppServer.winners(o("{'winner':'Bob'}")).equals(List.of("Bob")) && AppServer.winners(o("{'winner':null,'winners':[]}")).isEmpty(), "one winner / nobody");
    }

    /** CO-12: "You" is how the table speaks to you, so nobody online can be called that; names that only contain it stay. */
    static void names() {
        for (String n : new String[] { "You", " you ", "YOU" }) check("Host".equals(OnlineHost.cleanName(n, "Host")), "CO-12: " + n);
        for (String n : new String[] { "Young", "You two", "Bob" }) check(n.equals(OnlineHost.cleanName(n, "Host")), "CO-12: " + n + " stays");
    }

    static void deckFiles() throws Exception {
        Path root = Files.createTempDirectory("rows-log-decks");
        try {
            Path decks = Files.createDirectories(root.resolve("my-decks"));
            AppServer app = new AppServer(decks.toFile(), LiveTests.bridge.resolve("web"), 7969);
            app.value.setRecords(root.resolve("records.json"));
            String list = "Commander\n1 Ghalta, Primal Hunger\n\nDeck\n99 Forest\n";
            Files.writeString(decks.resolve("Atraxa.txt"), list, StandardCharsets.UTF_8);
            for (String winner : new String[] { "You", "You", "Bob" })
                app.value.recordGame(List.of("You", "Bob"), List.of("Atraxa", "B"), o("{'file':'Atraxa.txt'}"), true, o("{'winner':'" + winner + "','draw':false,'turns':5}"), 1, null, false, false, 0);
            check(games(app, "Atraxa.txt") == 3, "three games on file");
            // D115: deleted, and a new deck with the same name
            JsonObject del = app.deleteDeck(o("{'file':'Atraxa.txt'}"));
            check(del.get("ok").getAsBoolean() && games(app, "Atraxa.txt") == 3, "D115: deleting keeps the record: the deck can come back");
            Files.move(decks.resolve(".trash").resolve(str(del, "trashed")), decks.resolve("Atraxa.txt"));
            check(games(app, "Atraxa.txt") == 3, "D115: brought back by hand, as the delete question suggests: still three games");
            check(app.saveDeck(o("{'name':'Atraxa','overwrite':true,'text':'1 Forest'}")).get("ok").getAsBoolean() && games(app, "Atraxa.txt") == 3, "saving changes to a deck keeps its games");
            del = app.deleteDeck(o("{'file':'Atraxa.txt'}"));
            check(app.saveDeck(o("{'name':'Atraxa','text':'1 Forest'}")).get("ok").getAsBoolean() && games(app, "Atraxa.txt") == 0, "D115: a new deck with that name starts at 0");
            String parked = AppServer.deletedName(str(del, "trashed"));
            check(parked.matches("Atraxa \\(deleted \\d{4}-\\d\\d-\\d\\d \\d\\d\\.\\d\\d\\.\\d\\d(-\\d+)?\\)\\.txt") && games(app, parked) == 3, "the old games are kept as " + parked);
            app.value.recordGame(List.of("You", "Bob"), List.of("Atraxa", "B"), o("{'file':'Atraxa.txt'}"), true, o("{'winner':'You','draw':false,'turns':5}"), 1, null, false, false, 0);
            check(games(app, "Atraxa.txt") == 1, "D115: the new deck has only its own game");
            // D127: Undo while the name is taken; it works again after a rename
            JsonObject no = app.restoreDeck(o("{'trashed':'" + str(del, "trashed") + "'}"));
            check(!no.get("ok").getAsBoolean() && str(no, "error").startsWith("a deck called \"Atraxa\" exists again") && !str(no, "error").contains(".txt"), "D127: " + str(no, "error"));
            JsonObject ren = app.renameDeck(o("{'from':'Atraxa.txt','to':'Atraxa new'}"));
            check(ren.get("ok").getAsBoolean() && games(app, "Atraxa new.txt") == 1, "the new deck's game follows its rename");
            JsonObject back = app.restoreDeck(o("{'trashed':'" + str(del, "trashed") + "'}"));
            check(back.get("ok").getAsBoolean() && games(app, "Atraxa.txt") == 3 && games(app, parked) == 0, "Undo brings the deck and its three games back: " + back);
            JsonObject taken = app.renameDeck(o("{'from':'Atraxa new.txt','to':'Atraxa'}"));
            check(!taken.get("ok").getAsBoolean() && !str(taken, "error").contains(".txt"), "D127: rename says the name without .txt: " + str(taken, "error"));
            // D115: deleted, a new one made and deleted, then Undo of the first: each has its own games again
            JsonObject first = app.deleteDeck(o("{'file':'Atraxa.txt'}"));
            check(app.saveDeck(o("{'name':'Atraxa','text':'1 Forest'}")).get("ok").getAsBoolean(), "a second Atraxa");
            app.value.recordGame(List.of("You", "Bob"), List.of("Atraxa", "B"), o("{'file':'Atraxa.txt'}"), true, o("{'winner':'You','draw':false,'turns':5}"), 1, null, false, false, 0);
            JsonObject second = app.deleteDeck(o("{'file':'Atraxa.txt'}"));
            check(app.restoreDeck(o("{'trashed':'" + str(first, "trashed") + "'}")).get("ok").getAsBoolean() && games(app, "Atraxa.txt") == 3
                    && games(app, AppServer.deletedName(str(second, "trashed"))) == 1, "D115: the first deck's three games, the second's one kept apart");
            // another deck renamed to a deleted deck's name keeps only its own; a deck renamed out of its .trash name gets its games back
            JsonObject third = app.deleteDeck(o("{'file':'Atraxa.txt'}"));
            check(app.renameDeck(o("{'from':'Atraxa new.txt','to':'Atraxa'}")).get("ok").getAsBoolean() && games(app, "Atraxa.txt") == 1, "D115: renamed to a deleted deck's name: " + games(app, "Atraxa.txt"));
            check(app.renameDeck(o("{'from':'Atraxa.txt','to':'Atraxa new'}")).get("ok").getAsBoolean() && games(app, "Atraxa new.txt") == 1, "and away again");
            String byHand = str(third, "trashed");
            Files.move(decks.resolve(".trash").resolve(byHand), decks.resolve(byHand));
            check(app.renameDeck(o("{'from':'" + byHand + "','to':'Atraxa'}")).get("ok").getAsBoolean() && games(app, "Atraxa.txt") == 3, "D115: taken out of .trash and renamed: " + games(app, "Atraxa.txt"));
            // D130: the running game's deck spec follows a rename
            check("New.txt".equals(str(AppServer.movedSpec(o("{'file':'Old.txt','name':'x'}"), "Old.txt", "New.txt").getAsJsonObject(), "file")), "D130: a deck object");
            check("New.txt".equals(AppServer.movedSpec(new com.google.gson.JsonPrimitive("Old"), "Old.txt", "New.txt").getAsString()), "D130: a plain name");
            check(AppServer.movedSpec(o("{'file':'Other.txt'}"), "Old.txt", "New.txt") == null && AppServer.movedSpec(o("{'precon':'Old'}"), "Old.txt", "New.txt") == null
                    && AppServer.movedSpec(null, "Old.txt", "New.txt") == null, "D130: another deck stays");
        } finally {
            try (var w = Files.walk(root)) { w.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete()); }
        }
    }

    private static int games(AppServer app, String file) {
        return app.value.records.list("file:" + file, 0).get("total").getAsInt();
    }

    // ------------------------------------------------------------------ real games

    /** Follows a script (at an empty stack: "option label > target label"; "@Card@..." = in response to that card) and keeps the log, messages and damage events. */
    static final class Seat extends BoardsQaTests.Bot {
        final List<String> log = new ArrayList<>(), told = new ArrayList<>(), asked = new ArrayList<>(), stops = new ArrayList<>();
        final List<JsonObject> hits = new ArrayList<>();

        Seat(int lastTurn, String... script) { this(lastTurn, null, script); }

        Seat(int lastTurn, java.util.function.Function<JsonObject, JsonObject> first, String... script) {
            super(brain(lastTurn, first, script));
        }

        private static java.util.function.Function<JsonObject, JsonObject> brain(int lastTurn, java.util.function.Function<JsonObject, JsonObject> first, String... script) {
            int[] at = { 0 };
            String[] aim = { null };
            return d -> {
                JsonObject r = first == null ? null : first.apply(d);
                if (r != null) return r;
                if (BoardsQaTests.is(d, "priority")) {
                    if (BoardsQaTests.turn(d) > lastTurn) return BoardsQaTests.concede();
                    if (at[0] >= script.length) return null;
                    String[] in = script[at[0]].split("@");   // "", the card to answer, the option
                    String[] s = in[in.length - 1].split(" > ");
                    int i = BoardsQaTests.opt(d, s[0]);
                    com.google.gson.JsonArray stack = d.getAsJsonObject("state").getAsJsonArray("stack");
                    JsonObject st = d.getAsJsonObject("state");
                    if (in.length == 1 && !ScriptPolicy.str(st, "you").equals(ScriptPolicy.str(st, "activePlayer"))) return null;   // your own turn
                    if (i < 0 || (in.length > 1 ? stack.isEmpty() || !stack.toString().contains(in[1]) : !stack.isEmpty())) return null;
                    at[0]++;
                    aim[0] = s.length > 1 ? s[1] : null;
                    return BoardsQaTests.pick(d, i);
                }
                if (aim[0] != null && !BoardsQaTests.is(d, "payMana") && !BoardsQaTests.is(d, "attack") && BoardsQaTests.opt(d, aim[0]) >= 0) {
                    int i = BoardsQaTests.opt(d, aim[0]);
                    for (JsonElement e : d.getAsJsonArray("options"))   // a player ("Ally") before the cards they control ("Hill Giant (Ally, #5)")
                        if (ScriptPolicy.str(e.getAsJsonObject(), "label").equals(aim[0])) i = e.getAsJsonObject().get("id").getAsInt();
                    if (BoardsQaTests.is(d, "target")) aim[0] = null;
                    return BoardsQaTests.pick(d, i);
                }
                return null;
            };
        }

        @Override
        public synchronized JsonObject onMessage(JsonObject m) {
            if (m.has("log") && m.get("log").isJsonArray()) for (JsonElement e : m.getAsJsonArray("log")) log.add(e.isJsonPrimitive() ? e.getAsString() : e.toString());
            String type = ScriptPolicy.str(m, "type");
            if (type.equals("message") || type.equals("notice") || type.equals("reveal")) told.add(ScriptPolicy.str(m, "text"));
            if (type.equals("decision")) asked.add(ScriptPolicy.str(m, "kind") + ": " + ScriptPolicy.str(m, "prompt"));
            if (type.equals("decision") && m.has("stop")) stops.add(ScriptPolicy.str(m.getAsJsonObject("state"), "turn") + " " + ScriptPolicy.str(m, "stop"));
            if ("DamageDealt".equals(ScriptPolicy.str(m, "event"))) { JsonObject h = m.deepCopy(); h.remove("state"); h.remove("log"); hits.add(h); }
            return super.onMessage(m);
        }

        boolean logged(String text) { return log.stream().anyMatch(l -> l.contains(text)); }
        boolean heard(String text) { return told.stream().anyMatch(l -> l.contains(text)); }

        void show(String title) {
            System.out.println("  " + title + ":");
            for (String l : log) if (!l.startsWith("Phase:") && !l.startsWith("Mana:")) System.out.println("    " + l.replace("\n", " / "));
            for (String t : told) System.out.println("    told: " + t);
        }
    }

    static List<String> board(int players, String... lines) {
        List<String> b = new ArrayList<>(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true"));
        for (int i = 0; i < players; i++) {
            b.add("p" + i + "life=30");
            b.add("p" + i + "library=" + BoardsQaTests.many(i == 0 ? "Forest" : "Mountain", 12));
            b.add("p" + i + "battlefield=" + (i == 0 ? "Forest" : "Mountain"));
        }
        for (String l : lines) { String k = l.substring(0, l.indexOf('=') + 1); b.removeIf(x -> x.startsWith(k)); b.add(l); }
        return b;
    }

    private static JsonObject go(List<String> board, Formats.Spec spec, ScriptPolicy... seats) throws Exception {
        Channel[] ch = new Channel[seats.length];
        for (int i = 0; i < seats.length; i++) ch[i] = seats[i] == null ? null : LiveTests.connect(seats[i]);
        return play(board, spec, ch);
    }

    static JsonObject play(List<String> board, Formats.Spec spec, Channel... seats) throws Exception {
        String[] names = seats.length == 2 ? new String[] { "You", "Bob" } : new String[] { "You", "Ally", "Rival1", "Rival2" };
        List<LiveGame.Seat> ss = new ArrayList<>();
        for (int i = 0; i < seats.length; i++) ss.add(new LiveGame.Seat(names[i], i % 2 == 0 ? "mono-green.dck" : "mono-red.dck", seats[i]));
        JsonObject r = LiveGame.play(LiveTests.decksDir(), ss, 7, board, forge.game.GameType.Constructed, 8, 60, Shortcuts.Options.OFF, AiStyles.Setup.NONE, spec);
        Thread.sleep(200);
        JsonObject shown = r.deepCopy();
        for (String k : new String[] { "stats", "playerStats", "cast", "attackers" }) shown.remove(k);
        System.out.println("  result: " + shown);
        return r;
    }

    /** The cards of the rows, cast for real: the lines the player reads. */
    static void spells() throws Exception {
        String lands = BoardsQaTests.many("City of Brass", 14);
        Seat you = new Seat(3, "Cast Twisted Image > Craw Wurm", "Cast Reanimate > Serra Angel", "Cast Fractured Identity > Sol Ring", "Kargan Dragonlord", "Cast Bottomless Pool", "Unlock", "Activate Wishclaw > Forest");
        Seat bob = new Seat(9);
        JsonObject r = go(board(2, "p0life=60", "p0hand=Twisted Image;Reanimate;Fractured Identity;Bottomless Pool", "p0graveyard=Serra Angel",
                "p0battlefield=Craw Wurm;Kargan Dragonlord;Wishclaw Talisman|Counters:WISH=3;" + lands, "p1battlefield=Sol Ring;Mountain"), null, you, bob);
        you.show("seven cards");
        check(you.logged("Twisted Image - Switch target creature's power and toughness until end of turn"), "D93");
        check(you.logged("You lose life equal to its mana value") && !you.logged("lose 0 life"), "D166, CO-13: Reanimate");
        check(you.logged("Life: You") && you.logged("Each player other than its controller creates a token that's a copy of it"), "D70: Fractured Identity");
        check(you.logged("You level up Kargan Dragonlord"), "D40: level up");
        check(you.logged("You unlock the Bottomless Pool door") && you.logged("You unlock the Locker Room door"), "D25: which door");
        String wish = you.log.stream().filter(l -> l.startsWith("Resolved: Wishclaw Talisman")).findFirst().orElse("no line");
        check(wish.contains("You search your library") && wish.contains("That player gains control of Wishclaw Talisman"), "D64: " + wish);
        check(you.log.stream().noneMatch(l -> l.matches("\\w+: *")), "D16: no empty lines");
        check(you.log.contains("Result: Turn " + r.get("turns").getAsInt()), "D76: the game's own turn: " + r.get("turns"));
    }

    static void fizzles() throws Exception {
        Seat you = new Seat(2, "Bestow > Grizzly Bears", "Activate Swiftfoot Boots > Hill Giant", "Cast Giant Growth > Llanowar Elves");
        Seat bob = new Seat(9, "@Boon Satyr@Cast Lightning Bolt > Grizzly Bears", "@Swiftfoot Boots@Cast Lightning Bolt > Hill Giant", "@Giant Growth@Cast Lightning Bolt > Llanowar Elves");
        go(board(2, "p0hand=Boon Satyr;Giant Growth", "p0battlefield=Grizzly Bears;Hill Giant;Llanowar Elves;Swiftfoot Boots;" + BoardsQaTests.many("Forest", 9),
                "p1hand=Lightning Bolt;Lightning Bolt;Lightning Bolt", "p1battlefield=Mountain;Mountain;Mountain"), null, you, bob);
        you.show("three targets shot in response");
        check(you.logged("Boon Satyr entered as a creature") && !you.logged("Boon Satyr ability fizzles"), "D87: the log says it entered");
        check(you.heard("Boon Satyr: its target is no longer legal, so it entered as a creature") && !you.told.toString().contains("Boon Satyr: its targets are no longer legal"), "D86: " + you.told);
        check(you.logged("Swiftfoot Boots wasn't attached: Hill Giant was no longer a legal target") && you.heard("Swiftfoot Boots wasn't attached: Hill Giant"), "D78: " + you.told);
        check(you.logged("Giant Growth did nothing") && you.heard("Giant Growth: its targets are no longer legal, so the spell did nothing"), "a spell that did nothing still says so");
    }

    static void damage() throws Exception {
        Seat you = new Seat(1, d -> {
            if (!BoardsQaTests.is(d, "attack")) return null;
            List<Integer> ids = new ArrayList<>();
            for (JsonElement e : d.getAsJsonArray("options")) {
                String l = ScriptPolicy.str(e.getAsJsonObject(), "label");
                if (l.matches("Hill Giant.*Chandra.*") || l.matches("Craw Wurm.*Invasion.*") || l.matches("Grizzly Bears.*attacks Bob.*")) ids.add(e.getAsJsonObject().get("id").getAsInt());
            }
            return BoardsQaTests.pick(d, ids.stream().mapToInt(i -> i).toArray());
        }, "Cast Shock > Chandra");
        go(board(2, "p0hand=Shock", "p0battlefield=Hill Giant;Craw Wurm;Grizzly Bears;Mountain;Invasion of Zendikar|Counters:DEFENSE=8",
                "p1battlefield=Chandra, Torch of Defiance|Counters:LOYALTY=8;Mountain"), null, you, new Seat(9));
        you.show("a planeswalker, a Siege and a player attacked");
        for (JsonObject h : you.hits) System.out.println("    hit: " + h);
        check(you.logged("Hill Giant deals 3 damage to Chandra, Torch of Defiance") && you.logged("Shock deals 2 damage to Chandra"), "D15: the planeswalker's damage is in the log");
        check(you.logged("Craw Wurm deals 6 damage to Invasion of Zendikar"), "D15: and the battle's");
        check(hit(you, "Hill Giant", "Chandra, Torch of Defiance", 3, true) == 1 && hit(you, "Shock", "Chandra, Torch of Defiance", 2, false) == 1 && hit(you, "Craw Wurm", "Invasion of Zendikar", 6, true) == 1, "D15: one event each");
        check(you.log.stream().filter(l -> l.contains("Grizzly Bears deals")).count() == 1, "the player's damage once, as before");
        check(you.log.stream().noneMatch(l -> l.matches("\\w+: *")), "D16: no empty Combat line");
    }

    private static int hit(Seat s, String source, String target, int n, boolean combat) {
        int c = 0;
        for (JsonObject h : s.hits) if (source.equals(str(h, "sourceName")) && target.equals(str(h, "targetName")) && h.get("amount").getAsInt() == n && h.get("combat").getAsBoolean() == combat) c++;
        return c;
    }

    private static final Formats.Spec TEAM = new Formats.Spec("constructed", "team", 0, "random", "random");

    private static JsonObject out(JsonObject r, String who) {
        for (JsonElement e : r.getAsJsonArray("eliminated")) if (who.equals(str(e.getAsJsonObject(), "player"))) return e.getAsJsonObject();
        return new JsonObject();
    }

    private static java.util.function.Function<JsonObject, JsonObject> attack(String... defenders) {
        return d -> {
            if (!BoardsQaTests.is(d, "attack")) return null;
            List<Integer> ids = new ArrayList<>();
            java.util.Set<Integer> used = new java.util.HashSet<>();
            for (JsonElement e : d.getAsJsonArray("options")) {
                JsonObject o = e.getAsJsonObject();
                if (!o.has("card")) continue;
                int c = o.getAsJsonObject("card").get("id").getAsInt();
                if (!used.contains(c) && str(o, "defender").equals(defenders[used.size() % defenders.length])) { used.add(c); ids.add(o.get("id").getAsInt()); }
            }
            return BoardsQaTests.pick(d, ids.stream().mapToInt(i -> i).toArray());
        };
    }

    static void team() throws Exception {
        // D217: both heads hit, and only the ally hit
        for (String[] at : new String[][] { { "You", "Ally" }, { "Ally" } }) {
            Seat you = new Seat(4);
            JsonObject r = go(board(4, "activeplayer=p2", "p0life=6", "p1life=6", "p2battlefield=Hill Giant;Hill Giant;Mountain"), TEAM, you, new Seat(9), new Seat(9, attack(at)), new Seat(9));
            check("combat damage".equals(str(out(r, "You"), "how")) && "combat damage".equals(str(out(r, "Ally"), "how")), "D217: combat damage for both (" + String.join(", ", at) + " attacked): " + r.get("eliminated"));
        }
        // the opposite: a drain is not combat damage
        JsonObject drain = go(board(4, "activeplayer=p2", "p0life=2", "p1life=2", "p2hand=Blood Tithe", "p2battlefield=" + BoardsQaTests.many("Swamp", 5)), TEAM, new Seat(4), new Seat(9), new Seat(9, "Cast Blood Tithe"), new Seat(9));
        check("noncombat damage or life loss".equals(str(out(drain, "You"), "how")), "a drain stays noncombat: " + drain.get("eliminated"));
        // D218: the ally's library is empty
        Seat you = new Seat(6);
        JsonObject r = go(board(4, "p1library="), TEAM, you, null, new Seat(9), new Seat(9));
        check("Ally".equals(str(out(r, "You"), "teammate")) && !out(r, "Ally").isEmpty() && !out(r, "Ally").has("teammate"), "D218: it was the ally's library: " + r.get("eliminated"));
        // D216: one of the two games above started with the ally or a rival; every mulligan question speaks of teams
        List<String> mull = you.asked.stream().filter(a -> a.startsWith("mulligan")).toList();
        System.out.println("  mulligan questions: " + mull);
        check(!mull.isEmpty() && mull.stream().noneMatch(m -> m.contains("4th") || m.contains("is going first")), "D216: " + mull);
        // D219: a team win names both; D210's rule in a team game
        JsonObject win = go(board(4, "p2life=3", "p3life=3", "p0hand=Lightning Bolt", "p0battlefield=Mountain"), TEAM, new Seat(3, "Cast Lightning Bolt > Rival2"), new Seat(9), new Seat(9), new Seat(9));
        check(AppServer.winners(win).equals(List.of("You", "Ally")), "D219: both won: " + win.get("winner") + " " + win.get("winners"));
    }

    static void archenemy() throws Exception {
        WRONG.clear();
        // Ally is the Archenemy: it kills you on turn 1 (or you concede first), your team mate kills it later
        Formats.Spec ae = new Formats.Spec("constructed", "archenemy", 1, "random", "random");
        for (boolean concede : new boolean[] { false, true }) {
            Seat you = concede ? new Seat(0) : new Seat(99);
            JsonObject r = go(board(4, concede ? "activeplayer=p0" : "activeplayer=p1", "p0life=2", "p1life=3", "p1battlefield=Hill Giant;Plains", "p2hand=Lightning Bolt", "p2battlefield=Mountain",
                    "p0hand=Llanowar Elves"), ae,   // something to cast: a player who can do nothing isn't asked, so could never concede
                    you, new Seat(99, attack("You")), new Seat(99, "Cast Lightning Bolt > Ally"), new Seat(99));
            JsonObject rec = ValuePack.buildRecord(List.of("You", "Ally", "Rival1", "Rival2"), List.of("A", "B", "C", "D"), o("{'file':'A.txt'}"), false, r, 1, null, false, 0);
            you.show("Archenemy" + (concede ? ", you concede" : ""));
            System.out.println("  record: " + rec);
            System.out.println("  you were asked: " + you.asked);
            see((concede ? "conceded" : "combat damage").equals(str(out(r, "You"), "how")), "how you went out: " + out(r, "You"));
            // the rule: CR 104.2c, everyone on the winning team wins, also a player who had lost before. Who conceded: a loss (D210)
            boolean listed = AppServer.winners(r).contains("You");
            if (concede) see(!listed && "loss".equals(str(rec, "result")), "D210: who conceded doesn't win with the team: " + r.get("winners"));
            else see(listed && "win".equals(str(rec, "result")) && rec.getAsJsonArray("opponents").size() == 1, "D210: the team won, so you did: " + r.get("winners") + " " + rec);
        }
        allSeen();
    }

    /** D210: you died, and you leave while the others play on: a loss, and nobody has won (Forge calls everyone still in a winner). */
    static void archenemyLeft() throws Exception {
        WRONG.clear();
        Formats.Spec ae = new Formats.Spec("constructed", "archenemy", 1, "random", "random");
        left(ae, false);
        left(ae, true);
        left(null, true);   // a plain game has no "winners" list
        JsonObject early = record("{'winner':null,'draw':false,'turns':5,'eliminated':[]}", true);
        see("loss".equals(str(early, "result")) && "Conceded".equals(str(early, "how")), "D210: conceded and left at once: " + early);
        see("draw".equals(str(record("{'winner':null,'draw':true,'turns':5,'eliminated':[]}", false), "result")), "a real draw stays one");
        allSeen();
    }

    /** The saved log's result line: of a finished game also after its session was stopped, and never of a game without a result. */
    static void saved() throws Exception {
        Channel inner = LiveTests.connect(new Seat(3, "Cast Lightning Bolt > Bob"));
        forge.game.Game[] seen = { null };
        Channel you = new Channel() {
            @Override public void send(JsonObject m) { if (m.has("state")) seen[0] = ViewJson.lastViewedGame(); inner.send(m); }
            @Override public JsonObject receive() { return inner.receive(); }
        };
        JsonObject r = play(board(2, "p1life=3", "p0hand=Lightning Bolt", "p0battlefield=Mountain"), null, you, LiveTests.connect(new Seat(9)));
        forge.game.Game g = seen[0];
        check("You".equals(str(r, "winner")) && g != null && g.isGameOver(), "a finished game: " + r.get("winner"));
        for (String status : new String[] { "over", "stopped" }) {
            String line = resultLine(g, status, r);
            check(line.equals("Result: You won on turn " + r.get("turns").getAsInt()), "status " + status + ": " + line);
        }
        String none = resultLine(g, "playing", null);   // the next game has begun, or this one failed
        check(none.startsWith("Result: the game was still going"), "no result yet: " + none);
        JsonObject left = r.deepCopy();
        left.add("winner", com.google.gson.JsonNull.INSTANCE);
        check(resultLine(g, "stopped", left).startsWith("Result: no winner (the game ended early)"), "a game you left: " + resultLine(g, "stopped", left));
        // E-1: stopped because it got stuck after Bob left (LiveGame sets "stuck" then): Forge's own result is a draw
        JsonObject stuck = left.deepCopy();
        stuck.addProperty("draw", true);
        stuck.addProperty("turns", 7);
        stuck.add("eliminated", JsonParser.parseString("[{'player':'Bob','reason':'Conceded','how':'conceded','turn':6}]"));
        for (Boolean flag : new Boolean[] { null, false }) {   // your own endless loop: no "stuck", or false
            if (flag != null) stuck.addProperty("stuck", flag);
            check(resultLine(g, "over", stuck).startsWith("Result: a draw after 7 turns"), "a real draw stays one (stuck " + flag + "): " + resultLine(g, "over", stuck));
        }
        stuck.addProperty("stuck", true);
        String all = savedLog(g, List.of("You", "Bob"), "over", stuck, null, 0);
        check(all.lines().anyMatch("Result: no winner, the game got stuck after a player left or was out and was stopped on turn 7"::equals), "a stuck game: " + resultLine(g, "over", stuck));
        check(!all.contains("a draw") && all.contains("- Bob on turn 6: Conceded"), "no draw anywhere, and Bob stays listed as conceded: " + all);
    }

    /** fb-0069: the file the Save log button gives has the clock time on every line of the play-by-play, and is otherwise the same. */
    static void times() throws Exception {
        long before = System.currentTimeMillis() / 1000 * 1000;
        String[] text = new String[2];
        Probe p = new Probe(new Seat(3, "Cast Lightning Bolt > Bob"), g -> g.getPhaseHandler().getTurn() >= 3, g -> {
            Thread.sleep(2100);   // (lines written later than the ones before)
            text[0] = savedLog(g, List.of("You", "Bob"), "playing", null, null, 0);
        });
        play(board(2, "p1life=9", "p0hand=Lightning Bolt", "p0battlefield=Mountain;Command Tower"), null, p, LiveTests.connect(new Seat(9)));
        p.done();
        check(text[0].contains("PLAY-BY-PLAY (") && !text[0].contains("] Land:") && !text[0].contains("this computer's clock"), "without times: as before");
        String plain = savedLog(p.game, List.of("You", "Bob"), "playing", null, null, 0), timed = savedLog(p.game, List.of("You", "Bob"), "playing", null, null, -1);
        long after = System.currentTimeMillis();
        List<String> a = plain.substring(plain.indexOf("PLAY-BY-PLAY (")).lines().skip(1).toList(), b = timed.substring(timed.indexOf("PLAY-BY-PLAY (")).lines().skip(1).toList();
        b.stream().limit(12).forEach(l -> System.out.println("  " + l));
        check(b.stream().map(l -> l.replaceFirst("^\\[\\d\\d:\\d\\d:\\d\\d\\] ", "")).toList().equals(a), "the same lines in the same order");
        java.util.regex.Pattern clock = java.util.regex.Pattern.compile("^\\[(\\d\\d:\\d\\d:\\d\\d)\\] ");
        List<java.time.LocalTime> seen = new ArrayList<>();
        for (String l : b) {
            if (l.isEmpty() || l.equals("-- Combat --")) continue;
            java.util.regex.Matcher m = clock.matcher(l);
            check(m.find(), "a time on: " + l);
            seen.add(java.time.LocalTime.parse(m.group(1)));
        }
        java.util.function.LongFunction<java.time.LocalTime> local = ms -> java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalTime().withNano(0);
        java.time.LocalTime from = local.apply(before), to = local.apply(after);
        check(seen.size() > 5 && b.stream().anyMatch(l -> l.contains("--- Turn 3 (")) && b.stream().anyMatch(l -> l.contains("Lightning Bolt")), "the whole game is in it: " + seen.size());
        if (from.isAfter(to)) return;   // over midnight
        for (int i = 0; i < seen.size(); i++) check(!seen.get(i).isBefore(i == 0 ? from : seen.get(i - 1)) && !seen.get(i).isAfter(to), "when it was written, not when it was saved: " + seen);
        check(java.time.Duration.between(seen.get(0), seen.get(seen.size() - 1)).toMillis() >= 2000, "the two seconds between the lines: " + seen);
    }

    /** The saved log's result line for a session with this status and result. */
    private static String resultLine(forge.game.Game g, String status, JsonObject result) throws Exception {
        String all = savedLog(g, List.of("You", "Bob"), status, result, null, 0);
        return all.lines().filter(l -> l.startsWith("Result: ")).findFirst().orElse("");
    }

    /**
     * AppServer.gameLogText for a session of these players (GameSession is private: by reflection). Each one's deck is "<name>
     * deck" with a commander and a card of its own (DECK). kind: "watch" = Forge's AI plays every seat, else the names of the
     * friends at the table; null = you against AIs. seat > 0: only the DECK LISTS part, as the player in that seat gets it.
     * seat -1: the file with clock times (?times=1).
     */
    static String savedLog(forge.game.Game g, List<String> names, String status, JsonObject result, String kind, int seat) throws Exception {
        Path root = Files.createTempDirectory("rows-log-saved");
        try {
            AppServer app = new AppServer(Files.createDirectories(root.resolve("my-decks")).toFile(), LiveTests.bridge.resolve("web"), 7969);
            java.lang.reflect.Method text = method("gameLogText");
            Class<?> type = text.getParameterTypes()[0];
            java.lang.reflect.Constructor<?> make = java.util.Arrays.stream(type.getDeclaredConstructors()).filter(c -> c.getParameterCount() == 8 && !c.isSynthetic()).findFirst().orElseThrow();
            make.setAccessible(true);
            List<forge.deck.Deck> decks = new ArrayList<>();
            List<String> deckNames = new ArrayList<>();
            for (int i = 0; i < names.size(); i++) {
                forge.deck.Deck d = new forge.deck.Deck(names.get(i) + " deck");
                d.getOrCreate(forge.deck.DeckSection.Commander).add(forge.model.FModel.getMagicDb().getCommonCards().getCard(DECK[i][0]));
                d.getMain().add(forge.model.FModel.getMagicDb().getCommonCards().getCard(DECK[i][1]));
                decks.add(d);
                deckNames.add(d.getName());
            }
            boolean watch = "watch".equals(kind);
            List<String> tokens = new ArrayList<>();
            for (String n : names) tokens.add(kind != null && kind.contains(n) ? "token-" + n : null);
            Object s = make.newInstance(app, names, decks, forge.game.GameType.Constructed, 1L, false, 0, kind == null || watch ? null : tokens);
            for (Object[] f : new Object[][] { { "status", status }, { "lastResult", result }, { "watch", watch } }) {
                java.lang.reflect.Field field = type.getDeclaredField((String) f[0]);
                field.setAccessible(true);
                field.set(s, f[1]);
            }
            if (seat < 0) return (String) method("logText").invoke(app, s, g, true);
            return (String) (seat > 0 ? method("deckLists").invoke(app, s, g, deckNames, seat) : text.invoke(app, s, g));
        } finally {
            try (var w = Files.walk(root)) { w.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete()); }
        }
    }

    private static final String[][] DECK = { { "Krenko, Mob Boss", "Goblin Guide" }, { "Omnath, Locus of Mana", "Llanowar Elves" }, { "Talrand, Sky Summoner", "Ponder" }, { "Sheoldred, Whispering One", "Duress" } };

    private static java.lang.reflect.Method method(String name) {
        java.lang.reflect.Method m = java.util.Arrays.stream(AppServer.class.getDeclaredMethods()).filter(x -> x.getName().equals(name)).findFirst().orElseThrow(() -> new IllegalStateException("AppServer has no " + name));
        m.setAccessible(true);
        return m;
    }

    /** A saved log has your own deck list, an AI's only once the game is over, and another person's never. */
    static void deckLists() throws Exception {
        List<String> two = List.of("You", "Bob"), four = List.of("You", "Ally", "Rival1", "Rival2");
        // the host and a guest: what each gets during the game and after it; the same table against an AI, watched, and broken off
        String[] during = new String[5];
        Probe p = new Probe(new Seat(3, "Cast Lightning Bolt > Bob"), g -> true, g -> {
            during[0] = savedLog(g, two, "playing", null, "Bob", 0);
            during[1] = savedLog(g, two, "playing", null, "Bob", 1);
            during[2] = savedLog(g, two, "playing", null, null, 0);
            during[3] = savedLog(g, two, "playing", null, "watch", 0);
            during[4] = savedLog(g, two, "failed", null, null, 0);
        });
        JsonObject r = play(board(2, "p1life=3", "p0hand=Lightning Bolt", "p0battlefield=Mountain"), null, p, LiveTests.connect(new Seat(9)));
        p.done();
        check(p.game.isGameOver(), "the game is over: " + r.get("winner"));
        lists("the host, during the game", during[0], two, "Bob", 0);
        lists("the guest, during the game", during[1], two, "You Bob", 1);
        check(during[0].contains("2. Bob (a friend) - deck: Bob deck - commander: Omnath, Locus of Mana"), "a friend's deck name (the lobby shows it) and commander stay: " + during[0]);
        lists("the host, after the game", savedLog(p.game, two, "over", r, "Bob", 0), two, "Bob", 0);
        lists("the host, after leaving the table", savedLog(p.game, two, "stopped", r, "Bob", 0), two, "Bob", 0);
        lists("the guest, after the game", savedLog(p.game, two, "over", r, "Bob", 1), two, "You Bob", 1);
        lists("against an AI, during the game", during[2], two, "", 0);
        check(!during[2].contains("Bob deck") && during[2].contains("2. Bob (AI) - deck: named when the game is over - commander: Omnath, Locus of Mana"), "an AI's deck name waits too: " + during[2]);
        String after = savedLog(p.game, two, "over", r, null, 0);
        lists("against an AI, after the game", after, two, "", 0, 1);
        check(after.contains("2. Bob (AI) - deck: Bob deck") && after.contains("== Bob: Bob deck =="), "and is there after the game: " + after);
        lists("a watched game, while it runs", during[3], two, "");
        lists("a watched game, after it", savedLog(p.game, two, "over", r, "watch", 0), two, "", 0, 1);
        lists("a game that broke off", during[4], two, "", 0, 1);
        // you are out and the others play on: still during the game. Ally is a friend, the rivals are AIs
        String[] out = new String[2];
        Probe q = new Probe(new Seat(4), g -> g.getRegisteredPlayers().get(0).hasLost(), g -> {
            out[0] = savedLog(g, four, "playing", null, "Ally", 0);
            out[1] = savedLog(g, four, "playing", null, "Ally", 1);
        });
        r = play(board(4), null, LiveTests.connect(new Seat(0)), q, LiveTests.connect(new Seat(5)), LiveTests.connect(new Seat(9)));
        q.done();
        lists("the host, out while the others play on", out[0], four, "Ally", 0);
        lists("the guest, still playing", out[1], four, "You Ally", 1);
        lists("the host, after that game", savedLog(q.game, four, "over", r, "Ally", 0), four, "Ally", 0, 2, 3);
        lists("the guest, after that game", savedLog(q.game, four, "over", r, "Ally", 1), four, "You Ally", 1, 2, 3);
        // Team battle: you see your ally's hand, but not their deck
        String[] team = new String[1];
        Probe t = new Probe(new Seat(1), g -> true, g -> team[0] = savedLog(g, four, "playing", null, null, 0));
        play(board(4), TEAM, t, LiveTests.connect(new Seat(9)), LiveTests.connect(new Seat(9)), LiveTests.connect(new Seat(9)));
        t.done();
        lists("Team battle, during the game", team[0], four, "", 0);
    }

    /** The DECK LISTS part has the lists of exactly these seats; the others (people: their names) have the line that says why not. */
    private static void lists(String what, String log, List<String> names, String people, Integer... shown) {
        String part = log.substring(log.indexOf("DECK LISTS"));
        int end = part.indexOf("PLAY-BY-PLAY");
        if (end >= 0) part = part.substring(0, end);
        for (int i = 0; i < names.size(); i++) {
            String n = names.get(i);
            int at = part.indexOf("== " + n);
            check(at >= 0, what + ": " + n + " is in it: " + part);
            int next = part.indexOf("\n== ", at);
            String one = part.substring(at, next < 0 ? part.length() : next);
            boolean in = List.of(shown).contains(i);
            boolean list = one.contains("1 " + DECK[i][0]) && one.contains("1 " + DECK[i][1]) && !one.contains("Left out") && !one.contains("Not in this log");
            boolean none = !log.contains(DECK[i][1]) && !one.contains("1 " + DECK[i][0]) && one.contains(people.contains(n) ? "Not in this log: another player's list." : "Left out until the game is over.");
            check(in ? list : none, what + ": " + n + "'s list is " + (in ? "in it" : "not in it") + ": " + one);
        }
    }

    /** A cast of the AI that came to nothing: the log names the card only if everyone could see it where it was. */
    static void secretCasts() throws Exception {
        WRONG.clear();
        Throwable[] err = { null };
        Thread th = new Thread(() -> { try { secretCastsOnGameThread(); } catch (Throwable e) { err[0] = e; } }, "Game-RowsLog");   // GameState applies at once there
        th.start();
        th.join();
        if (err[0] instanceof Exception e) throw e;
        if (err[0] instanceof Error e) throw e;
        allSeen();
    }

    private static void secretCastsOnGameThread() {
        String hand = "the hand", down = "exile, face down", up = "exile, face up", grave = "the graveyard";
        for (String from : new String[] { hand, down, up, grave }) {
            boolean named = from.equals(up) || from.equals(grave);
            // 1. the AI sees that there is no legal target; 2. it gives up after the card was moved to the stack; 3. the stack refuses the spell
            for (int how = 1; how <= 3; how++) {
                if (how == 3 && from.equals(down)) continue;   // the AI's own way there is 2
                Cast c = new Cast(from, "Library of Leng;Swamp;Swamp;Swamp");
                int way = how;
                c.player.runWithController(() -> {
                    if (way == 1) see(!forge.ai.ComputerUtil.handlePlayingSpellAbility(c.player, c.sa, null), "not cast");
                    if (way == 2) see(!forge.ai.ComputerUtil.handlePlayingSpellAbility(c.player, c.sa, sa -> { }), "not cast");
                    if (way == 3) { c.sa.setHostCard(c.game.getAction().moveToStack(c.card, c.sa)); c.game.getStack().add(c.sa); }
                }, new forge.ai.PlayerControllerAi(c.game, c.player, c.player.getOriginalLobbyPlayer()));
                List<String> log = c.log();
                String what = "Murder from " + from + ", way " + way + ": " + log;
                System.out.println("  " + what);
                String line = way == 1 ? "AI did not cast, no legal targets" : "could not be put on the stack";
                see(log.stream().anyMatch(l -> l.contains(line) && l.contains(named ? "Murder" : "A spell")), what);
                if (way == 3) see(log.stream().anyMatch(l -> l.contains("Couldn't add to stack") && l.contains(named ? "Murder" : "A spell")), what);
                if (!named) see(log.stream().noneMatch(l -> l.contains("Murder") || l.contains("Destroy target creature")), what);
                forge.game.card.Card now = c.game.getCardState(c.card);
                see(now.isInZone(from.equals(hand) ? forge.game.zone.ZoneType.Hand : from.equals(grave) ? forge.game.zone.ZoneType.Graveyard : forge.game.zone.ZoneType.Exile), what + ": it is back in " + now.getZone());
                see(now.isFaceDown() == from.equals(down), what + ": face down " + now.isFaceDown());
                if (from.equals(down)) see("(hidden)".equals(str(ViewJson.card(now, c.game.getPlayers().get(1).getView()), "name"))
                        && ViewJson.card(now, c.player.getView()).toString().contains("Murder"), what + ": only its player can look at it");
            }
        }
        // the player here is "You", so the log says "You discard", not "discards".
        // Library of Leng: a discarded card put on top of the library is not shown to anyone; into the graveyard it is
        for (boolean top : new boolean[] { true, false }) {
            Cast c = new Cast(hand, "Library of Leng;Swamp");
            c.player.runWithController(() -> c.player.discard(c.card, c.sa, true, forge.game.ability.AbilityKey.newMap()), new forge.ai.PlayerControllerAi(c.game, c.player, c.player.getOriginalLobbyPlayer()) {
                @Override
                public boolean confirmReplacementEffect(forge.game.replacement.ReplacementEffect re, forge.game.spellability.SpellAbility sa, forge.game.GameEntity affected, String question) { return top; }
            });
            List<String> log = c.log();
            System.out.println("  discarded, on top of the library " + top + ": " + log);
            see(c.game.getCardState(c.card).isInZone(top ? forge.game.zone.ZoneType.Library : forge.game.zone.ZoneType.Graveyard), "where it went: " + c.game.getCardState(c.card).getZone());
            see(log.stream().anyMatch(l -> l.contains(top ? "You discard a card" : "You discard Murder")) && (!top || log.stream().noneMatch(l -> l.contains("Murder"))), "the discard line: " + log);
        }
    }

    /** A board with Murder in one place, and its spell. */
    private static final class Cast {
        final forge.game.Game game;
        final forge.game.player.Player player;
        final forge.game.card.Card card;
        final forge.game.spellability.SpellAbility sa;
        private final int before;

        Cast(String from, String battlefield) {
            PayAudit.BoardSpec b = new PayAudit.BoardSpec();
            b.hand.add("Murder");
            b.bf.addAll(List.of(battlefield.split(";")));
            game = PayAudit.build(b);
            player = game.getPlayers().get(0);
            forge.game.card.Card c = player.getCardsIn(forge.game.zone.ZoneType.Hand).get(0);
            if (!from.equals("the hand")) c = game.getAction().moveTo(from.equals("the graveyard") ? forge.game.zone.ZoneType.Graveyard : forge.game.zone.ZoneType.Exile, c, null, forge.game.ability.AbilityKey.newMap());
            card = c;
            sa = c.getFirstSpellAbility();
            sa.setActivatingPlayer(player);
            if (from.equals("exile, face down")) {
                c.turnFaceDown(true);
                c.addMayLookFaceDownExile(player);
            }
            before = game.getGameLog().getAllEntries().size();
        }

        List<String> log() {
            List<String> out = new ArrayList<>();
            List<forge.game.GameLogEntry> all = game.getGameLog().getAllEntries();
            for (forge.game.GameLogEntry e : all.subList(before, all.size())) out.add(String.valueOf(LogWords.logLine(game, e)));
            return out;
        }
    }

    private interface OnGame { void see(forge.game.Game g) throws Exception; }

    /** A seat that looks at the running game once, on the game's own thread, when "when" is true for the first time. */
    private static final class Probe implements Channel {
        private final Channel inner;
        private final java.util.function.Predicate<forge.game.Game> when;
        private final OnGame look;
        private boolean looked;
        private Exception failed;
        volatile forge.game.Game game;

        Probe(Seat seat, java.util.function.Predicate<forge.game.Game> when, OnGame look) { this.inner = LiveTests.connect(seat); this.when = when; this.look = look; }

        @Override public void send(JsonObject m) {
            if (m.has("state")) {
                forge.game.Game g = game = ViewJson.lastViewedGame();
                if (!looked && g != null && !g.isGameOver() && when.test(g)) {
                    looked = true;
                    try { look.see(g); } catch (Exception e) { failed = e; }
                }
            }
            inner.send(m);
        }
        @Override public JsonObject receive() { return inner.receive(); }

        void done() throws Exception {
            if (failed != null) throw failed;
            check(looked, "the log was saved during the game");
        }
    }

    private static void left(Formats.Spec spec, boolean concede) throws Exception {
        Channel inner = LiveTests.connect(new Seat(99));
        boolean[] left = { false };
        Channel leaving = new Channel() {   // as AppServer.StoppableChannel does it, on the game's own thread
            @Override public void send(JsonObject m) {
                forge.game.Game g = m.has("state") ? ViewJson.lastViewedGame() : null;
                if (g != null && !g.isGameOver() && g.getPhaseHandler().getTurn() >= 2) { left[0] = true; g.setGameOver(forge.game.GameEndReason.Draw); }
                inner.send(m);
            }
            @Override public JsonObject receive() { return inner.receive(); }
        };
        JsonObject r = play(board(4, concede ? "activeplayer=p0" : "activeplayer=p1", "p0life=2", "p0hand=Llanowar Elves", "p1battlefield=Hill Giant;Plains"), spec,   // the Elves: see archenemy()
                LiveTests.connect(new Seat(concede ? 0 : 99)), LiveTests.connect(new Seat(99, attack("You"))), leaving, LiveTests.connect(new Seat(99)));
        see((concede ? "conceded" : "combat damage").equals(str(out(r, "You"), "how")), "how you went out: " + out(r, "You"));
        see(left[0] && !str(out(r, "You"), "how").isEmpty() && out(r, "Ally").isEmpty() && out(r, "Rival1").isEmpty(), "only you were out when the game was stopped: " + r.get("eliminated"));
        JsonObject rec = ValuePack.buildRecord(List.of("You", "Ally", "Rival1", "Rival2"), List.of("A", "B", "C", "D"), o("{'file':'A.txt'}"), false, r, 1, null, true, 0);
        System.out.println("  record: " + rec);
        see(r.get("winner").isJsonNull() && !r.get("draw").getAsBoolean() && AppServer.winners(r).isEmpty(), "D210: nobody has won, and it is no draw: " + r.get("winner") + " " + r.get("winners") + " " + r.get("draw"));
        see("loss".equals(str(rec, "result")) && !rec.has("winner"), "D210: a loss, with no winner named: " + rec);
        see(str(rec, "how").startsWith(concede ? "Conceded" : "Lost to combat damage"), "D210: and why: " + str(rec, "how"));
    }

    /** F-8: Bribery names the card for everyone; Praetor's Grasp (face down into exile) names nothing. */
    static void taken() throws Exception {
        for (String card : new String[] { "Bribery", "Praetor's Grasp" }) {
            Seat you = new Seat(2), bob = new Seat(9, "Cast " + card + " > Craw Wurm");
            go(board(2, "p0library=Craw Wurm;" + BoardsQaTests.many("Forest", 12), "p1hand=" + card, "p1battlefield=" + BoardsQaTests.many("Island", 5) + ";" + BoardsQaTests.many("Swamp", 5)), null, you, bob);
            you.show(card);
            check(you.logged("Bob cast " + card), card + " was cast");
            if (card.equals("Bribery")) {
                check(you.logged("Bob put Craw Wurm from your library onto the battlefield") && you.heard("Bob put Craw Wurm from your library onto the battlefield"), "F-8: the log and a message name it: " + you.told);
                check(bob.logged("put Craw Wurm from") && !bob.heard("your library onto"), "only you get the message");
            } else check(!you.logged("Craw Wurm") && !you.told.toString().contains("Craw Wurm"), "a card you may not see is not named: " + you.told);
        }
        // onto the battlefield, but face down: Thieving Amalgam manifests the top card of your library in your upkeep
        Seat you = new Seat(2), bob = new Seat(9);
        go(board(2, "activeplayer=p1", "p0library=" + BoardsQaTests.many("Craw Wurm", 12), "p1battlefield=Thieving Amalgam;Swamp"), null, you, bob);
        you.show("Thieving Amalgam");
        for (Seat s : List.of(you, bob)) {
            List<String> seen = s.log.stream().takeWhile(l -> !l.startsWith("Turn: Turn 3")).toList();   // cards of a player who leaves are shown
            check(seen.stream().anyMatch(l -> l.contains("put a face-down card from ") && l.contains("library onto the battlefield")), "F-8: a face-down card is mentioned: " + s.log);
            check(seen.stream().noneMatch(l -> l.contains("Craw Wurm")), "F-8: and never named");
        }
        check(!you.heard("library onto the battlefield") && !you.heard("Craw Wurm"), "F-8: no message names it either: " + you.told);
    }

    /** F-9: who accepted a tempting offer. */
    static void offer() throws Exception {
        Seat you = new Seat(1, "Cast Tempt with Vengeance");
        go(board(4, "p0hand=Tempt with Vengeance", "p0battlefield=" + BoardsQaTests.many("Mountain", 4)), null, you, answer("Yes"), answer("No"), answer("Yes"));
        you.show("Tempt with Vengeance");
        check(you.logged("Tempt with Vengeance: Ally accepts") && you.logged("Tempt with Vengeance: Rival1 declines") && you.logged("Tempt with Vengeance: Rival2 accepts"), "F-9");
    }

    private static Seat answer(String label) {
        return new Seat(9, d -> BoardsQaTests.is(d, "confirm") && BoardsQaTests.opt(d, label) >= 0 ? BoardsQaTests.pick(d, BoardsQaTests.opt(d, label)) : null);
    }

    /** F-17: each player's creatures under their own name; F-32: no lines for steps that were skipped. */
    static void teamCombat() throws Exception {
        Seat you = new Seat(1, attack("Rival1"));
        Seat rival2 = new Seat(9, d -> BoardsQaTests.is(d, "block") && BoardsQaTests.opt(d, "Grizzly Bears") >= 0 ? BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Grizzly Bears")) : null);
        go(board(4, "p0battlefield=Hill Giant;Forest", "p1battlefield=Craw Wurm;Mountain", "p3battlefield=Grizzly Bears;Mountain"), TEAM, you, new Seat(9, attack("Rival1")), new Seat(9), rival2);
        you.show("Team battle combat");
        for (String l : you.log) if (l.startsWith("Phase:")) System.out.println("    " + l);
        check(you.logged("You assigned Hill Giant to attack") && you.logged("Ally assigned Craw Wurm to attack"), "F-17: attackers");
        check(you.logged("Rival2 assigned Grizzly Bears to block") && !you.logged("Rival1 assigned Grizzly Bears"), "F-17: blockers");
        int turn2 = you.log.indexOf("Turn: Turn 2 (Rival1)");
        check(turn2 > 0, "turn 2 began");
        String damage = "(?i)Phase:.*damage.*";
        check(you.log.subList(0, turn2).stream().anyMatch(l -> l.matches(damage)), "F-32: the damage step of a real attack is listed");
        check(you.log.subList(turn2, you.log.size()).stream().noneMatch(l -> l.matches(damage)), "F-32: not one without an attack");
    }

    /** G-15: Mindslaver: the reasons for Bob's turn name Bob, those of your own turn stay "your turn". */
    static void controlledTurn() throws Exception {
        Seat you = new Seat(3, "Mindslaver > Bob");
        go(board(2, "p0battlefield=Mindslaver;Grizzly Bears;" + BoardsQaTests.many("Forest", 6), "p0hand=Giant Growth",
                "p1battlefield=Hill Giant;" + BoardsQaTests.many("Mountain", 3), "p1hand=Lightning Bolt"), null, you, new Seat(9));
        System.out.println("  stops: " + you.stops);
        List<String> bobs = you.stops.stream().filter(s -> s.startsWith("2 ")).toList();
        check(bobs.stream().anyMatch(s -> s.contains("(Bob's turn, controlled by you)")) && bobs.contains("2 Declare attackers (Bob's turn, controlled by you): Bob has creatures that can attack")
                && bobs.stream().noneMatch(s -> s.contains("(your turn)")), "G-15: " + bobs);
        check(you.stops.contains("1 Declare attackers (your turn): you have creatures that can attack") && you.stops.stream().noneMatch(s -> !s.startsWith("2 ") && s.contains("controlled by")), "your own turn: " + you.stops);
    }

    /** F-5: something small keeps happening, but the step goes on and on. */
    static void longStep() throws Exception {
        String[] said = new String[7];
        List<String> whose = new ArrayList<>();
        GameWatchdog[] dog = { null };
        Seat[] me = { null };
        me[0] = new Seat(2, d -> {
            if (dog[0] != null || !BoardsQaTests.is(d, "priority")) return null;
            forge.game.Game g = Decider.forChannel(me[0].server).game();
            Decider seat = Decider.forChannel(me[0].server);
            GameWatchdog w = dog[0] = new GameWatchdog(g, List.of(seat));   // with your seat, as in a real game
            long t = System.currentTimeMillis();
            var phase = new forge.game.event.GameEventTurnPhase(g.getPhaseHandler().getPlayerTurn(), g.getPhaseHandler().getPhase(), "");
            var small = new forge.game.event.GameEventCardStatsChanged((java.util.Collection<forge.game.card.Card>) List.<forge.game.card.Card>of());
            w.onGameEvent(phase);
            w.onGameEvent(small);
            said[0] = w.longStep(t + 60_000);
            w.onGameEvent(small);
            seat.pacedTotalMs += 30_000;   // 30 s of it were pauses for you to follow the game, 20 s a pause you asked for
            seat.pausedTotalMs += 20_000;
            said[4] = w.longStep(t + 165_000);   // 115 s of thinking
            said[1] = w.longStep(t + 185_000);   // 135 s
            said[2] = w.longStep(t + 300_000);
            seat.pacedTotalMs -= 30_000;
            seat.pausedTotalMs -= 20_000;
            GameWatchdog fresh = new GameWatchdog(g, List.of(seat));
            fresh.onGameEvent(phase);
            said[3] = fresh.longStep(t + 119_000);
            // whose time it is: a kept order is your own loop; the same few boards are a loop; else an AI must be thinking
            GameWatchdog own = new GameWatchdog(g, List.of(seat));
            own.onGameEvent(phase);
            seat.ordersKept++;
            whose.add(own.longStep(t + 130_000));   // null: a kept order since the last look
            whose.add(own.longStep(t + 240_000));   // null: 110 s after it
            whose.add(own.longStep(t + 251_000));   // said: 121 s after it
            seat.ordersKept--;
            GameWatchdog loop = new GameWatchdog(g, List.of(seat));
            loop.onGameEvent(phase);
            for (int i = 0; i < 120; i++) loop.onGameEvent(new forge.game.event.GameEventSpellResolved(null, false, ""));
            whose.add(loop.longStep(t + 130_000));   // null
            GameWatchdog real = new GameWatchdog(g, List.of(seat));
            real.onGameEvent(phase);
            java.util.concurrent.CountDownLatch in = new java.util.concurrent.CountDownLatch(1), done = new java.util.concurrent.CountDownLatch(1);
            Iterable<forge.game.card.Card> slow = () -> {
                in.countDown();
                try { done.await(20, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException e) { /* the test is over */ }
                return java.util.Collections.<forge.game.card.Card>emptyIterator();
            };
            Thread ai = new Thread(() -> forge.ai.ComputerUtilCard.getBestLandAI(slow));   // an AI player at a choice that takes long
            ai.setDaemon(true);
            ai.start();
            try {
                in.await(20, java.util.concurrent.TimeUnit.SECONDS);
                real.gameThread = Thread.currentThread();   // not in the AI
                whose.add(real.longStep(t + 130_000));   // null
                real.gameThread = ai;
                whose.add(real.longStep(t + 132_000));   // said at the next look
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            } finally {
                done.countDown();
            }
            return null;
        });
        BoardsQaTests.play(board(2), 60, new BoardsQaTests.S("You", me[0]), new BoardsQaTests.S("Bob", new Seat(9)));
        System.out.println("  " + String.join(" | ", said[0] + "", said[1] + "", said[2] + "", said[3] + "", said[4] + ""));
        check(dog[0] != null && said[0] == null && said[3] == null, "nothing in the first two minutes of a step");
        check(said[4] == null, "F-5: pauses don't count as thinking: " + said[4]);
        check(said[1] != null && said[1].contains("13") && said[1].contains(" s so far"), "F-5: said after two minutes: " + said[1]);
        check(said[2] == null, "once a turn");
        System.out.println("  " + whose);
        check(whose.size() == 6 && whose.get(0) == null && whose.get(1) == null, "your own loop with kept orders is not the AI's thinking: " + whose);
        check(whose.get(2) != null && whose.get(2).contains("(121 s so far"), "two minutes after its last kept order it is said again: " + whose.get(2));
        check(whose.get(3) == null, "the same board 120 times is a loop, not thinking: " + whose.get(3));
        check(whose.get(4) == null && whose.get(5) != null && whose.get(5).contains("The AI has a lot to work out"), "said as soon as a look finds an AI thinking: " + whose.get(4) + " | " + whose.get(5));
    }

    // ------------------------------------------------------------------ nothing damaged (only when named)

    /** Two seeded four-player precon games: prints every log line this file's rules changed, for reading. */
    static void aiGames() throws Exception {
        for (int seed = 3; seed <= 4; seed++) {
            forge.game.Game[] made = { null };
            Seat you = new Seat(24);
            List<String> decks = LiveGame.preconNames();
            List<LiveGame.Seat> ss = new ArrayList<>();
            String[] names = { "You", "Alice", "Bob", "Carol" };
            for (int i = 0; i < 4; i++) ss.add(new LiveGame.Seat(names[i], decks.get((seed * 37 + i * 11) % decks.size()), i == 0 ? LiveTests.connect(you) : null));
            JsonObject r = LiveGame.play(LiveTests.decksDir(), ss, seed, null, forge.game.GameType.Commander, 30, 240);
            Thread.sleep(300);
            check(you.log.size() > 50, "the game was logged: " + you.log.size() + " lines, " + r.get("turns") + " turns");
            java.util.Set<String> seen = new java.util.LinkedHashSet<>(you.log);
            seen.addAll(you.told);
            for (String l : seen) if (l.matches("(?s).*(affected|did nothing|found nothing|equal to|votes? for|door|copy of|wasn't attached|poison|receive|remove|That player|Switch |targeting).*")) System.out.println("    " + l);
            check(you.log.stream().noneMatch(l -> l.contains("[]") || l.contains(" valid ") || l.contains("effect's value") || l.matches("\\w+: *") || l.matches("(?s).*\\bYou (levels|removes|receives|unlocks)\\b.*")), "none of the old wordings");
        }
    }

    /** ROWS_LOG_LINES = a text file of log lines from earlier games: prints every one the cleaning now changes. */
    static void replay() throws Exception {
        LiveGame.initForge();
        int n = 0, changed = 0;
        for (String l : Files.readAllLines(Path.of(System.getenv("ROWS_LOG_LINES")), StandardCharsets.UTF_8)) {
            String now = Decider.cleanLog(l);
            n++;
            if (now.equals(l.trim())) continue;
            changed++;
            System.out.println("    - " + l + "\n    + " + now);
        }
        System.out.println("  " + changed + " of " + n + " lines changed");
        check(n > 1000, "a real corpus: " + n + " lines");
    }
}
