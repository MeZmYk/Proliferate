// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.nio.file.Files;
import java.nio.file.Path;

import com.google.gson.JsonObject;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.zone.ZoneType;

import static mtgar.bridge.LiveTests.check;

/** 0.3.3: an AI rival plays one of your saved decks (Play setup, My decks), and a rematch plays it as it is then. */
final class RematchDeckTests {
    private RematchDeckTests() {}

    static final String PAIR = "Commander\n1 Tymna the Weaver\n1 Thrasios, Triton Hero\n\nDeck\n98 Forest\n\nSideboard\n1 Duress\n";
    static final String EDITED = "Commander\n1 Krenko, Mob Boss\n\nDeck\n99 Mountain\n";
    static final String BANNED = "Commander\n1 Krenko, Mob Boss\n\nDeck\n98 Mountain\n1 Mana Crypt\n";
    static final String SHORT = "Commander\n1 Krenko, Mob Boss\n\nDeck\n97 Mountain\n";
    static final String SHORTER = "Commander\n1 Krenko, Mob Boss\n\nDeck\n96 Mountain\n";
    static final String HEADLESS = "Deck\n100 Mountain\n";

    static void rivalFile() throws Exception {
        Path decks = Files.createTempDirectory("rematch").resolve("my-decks");
        Files.createDirectories(decks);
        Path rival = decks.resolve("Rival.txt"), mine = decks.resolve("Mine.txt");
        Files.writeString(rival, PAIR);
        Files.writeString(mine, EDITED);
        AppServer app = new AppServer(decks.toFile(), LiveTests.bridge.resolve("web"), OnlineTests.freePort());
        app.prefs = null;
        app.value.setRecords(null);
        WebSocketClientChannel table = null;
        try {
            JsonObject ok = app.start(OnlineTests.obj("{'format':'commander','you':{'deck':{'file':'Mine.txt'}},'opponents':[{'name':'Ashling','deck':{'file':'Rival.txt'}}],'seed':5}"));
            check(ok.get("ok").getAsBoolean(), "a rival with a deck of yours starts: " + ok);
            table = new WebSocketClientChannel(ok.get("ws").getAsString(), 1);
            play(app, table, null, "Tymna the Weaver", 98, "Forest", "the first game, partners");
            check(cards(app, "Ashling", ZoneType.Sideboard, "Duress") == 1, "its sideboard came along");

            play(app, table, again(table), "Thrasios, Triton Hero", 98, "Forest", "a file nobody touched");

            write(rival, EDITED);
            write(mine, PAIR);
            play(app, table, again(table), "Krenko, Mob Boss", 99, "Mountain", "edited since: as it is now");
            check(cards(app, "You", ZoneType.Command, "Tymna the Weaver") == 1, "your own deck, edited since: as it is now too");

            // only the printing of a card changed
            String before = edition(app, "Krenko, Mob Boss");
            write(rival, EDITED.replace("Krenko, Mob Boss", "Krenko, Mob Boss (" + ("M13".equals(before) ? "DDT" : "M13") + ")"));
            play(app, table, again(table), "Krenko, Mob Boss", 99, "Mountain", "another printing");
            check(!before.equals(edition(app, "Krenko, Mob Boss")), "the new printing is on the table, not " + before);

            // your own deck: the same clear words
            write(mine, SHORT);
            refused(app, again(table), "Your deck was changed and is not legal now", "Play setup");
            write(mine, BANNED);
            refused(app, again(table), "Your deck contains", "Mana Crypt", "in Play setup");
            write(mine, HEADLESS);
            refused(app, again(table), "Your deck has no commander any more", "Deck Lab");
            // deleted or renamed during the game: you play on with the deck you just had
            Files.delete(mine);
            play(app, table, again(table), "Krenko, Mob Boss", 99, "Mountain", "your own deck was deleted");
            check(cards(app, "You", ZoneType.Command, "Tymna the Weaver") == 1, "deleted: your deck as you just had it");
            Files.writeString(mine, EDITED);
            Files.move(mine, decks.resolve("Mine renamed.txt"));
            play(app, table, again(table), "Krenko, Mob Boss", 99, "Mountain", "your own deck was renamed");
            check(cards(app, "You", ZoneType.Command, "Tymna the Weaver") == 1, "renamed: your deck as you just had it");
            write(mine, "\n\n\n");
            play(app, table, again(table), "Krenko, Mob Boss", 99, "Mountain", "your own deck's file has only empty lines");
            check(cards(app, "You", ZoneType.Command, "Tymna the Weaver") == 1, "only empty lines: your deck as you just had it");
            if (System.getProperty("os.name").startsWith("Windows")) {   // locked by another program: only Windows refuses to read it then
                write(mine, EDITED);
                try (java.io.RandomAccessFile lock = new java.io.RandomAccessFile(mine.toFile(), "rw"); java.nio.channels.FileLock held = lock.getChannel().lock()) {
                    play(app, table, again(table), "Krenko, Mob Boss", 99, "Mountain", "your own deck can't be read right now");
                }
                check(cards(app, "You", ZoneType.Command, "Tymna the Weaver") == 1, "locked: your deck as you just had it");
            }
            write(mine, PAIR);

            write(rival, BANNED);
            refused(app, again(table), "Ashling's deck contains", "Mana Crypt");
            write(rival, HEADLESS);
            refused(app, again(table), "Ashling's deck has no commander any more", "Deck Lab");
            write(rival, SHORT);
            refused(app, again(table), "Ashling's deck was changed and is not legal now", "Play setup");
            Files.delete(rival);
            refused(app, again(table), "Ashling's deck \"Rival\" is not in your decks any more", "renamed or deleted");
            Files.writeString(rival, PAIR);
            play(app, table, again(table), "Tymna the Weaver", 98, "Forest", "back again: Rematch works after the refusals");

            app.stop("next");
            table.close();
            table = null;
            write(rival, SHORT);   // "Play it anyway" in Play setup: a rematch with the same deck asks nothing
            ok = app.start(OnlineTests.obj("{'format':'commander','you':{'deck':{'file':'Mine.txt'}},'opponents':[{'name':'Ashling','deck':{'file':'Rival.txt'}}],'seed':6}"));
            check(ok.get("ok").getAsBoolean(), "a deck that is too small starts: " + ok);
            table = new WebSocketClientChannel(ok.get("ws").getAsString(), 1);
            play(app, table, null, "Krenko, Mob Boss", 97, "Mountain", "too small, played anyway");
            play(app, table, again(table), "Krenko, Mob Boss", 97, "Mountain", "too small and unchanged: the rematch plays");
            write(rival, SHORTER);
            refused(app, again(table), "Ashling's deck was changed and is not legal now", "Play setup");

            // a rematch that names the decks: the next plain rematch reads those files
            Files.writeString(decks.resolve("Other.txt"), PAIR);
            table.send(OnlineTests.obj("{'type':'newGame','decks':[null,{'file':'Other.txt'}]}"));
            JsonObject m = table.receive();
            while (m != null && "waiting".equals(ScriptPolicy.str(m, "type"))) m = table.receive();
            play(app, table, m, "Tymna the Weaver", 98, "Forest", "another deck named in the rematch");
            play(app, table, again(table), "Tymna the Weaver", 98, "Forest", "and the plain rematch after it keeps that deck");

            app.stop("next");
            table.close();
            table = null;
            Files.delete(rival);
            JsonObject no = app.start(OnlineTests.obj("{'format':'commander','you':{'deck':{'file':'Mine.txt'}},'opponents':[{'name':'Ashling','deck':{'file':'Rival.txt'}}],'seed':5}"));
            check(!no.get("ok").getAsBoolean() && no.get("error").getAsString().contains("Ashling's deck \"Rival\" is not in your decks any more"), "gone at the start: no game, in words: " + no);
        } finally {
            if (table != null) table.close();
            app.stop("test over");
        }
    }

    /** The hand dealt in a game you concede at once (sorted), after "first" (null = the next message). */
    private static java.util.List<String> dealt(WebSocketClientChannel table, JsonObject first) {
        LiveTests.untilGameOver(table, first);
        java.util.List<String> hand = new java.util.ArrayList<>(LiveTests.hand(LiveTests.lastHandDecision, "You"));
        java.util.Collections.sort(hand);
        return hand;
    }

    /** No two of these hands are alike; "most" = the most cards any two of them share. */
    private static void different(java.util.List<java.util.List<String>> hands, String what) {
        int most = 0, pairs = 0, shared = 0;
        for (int i = 0; i < hands.size(); i++) {
            check(hands.get(i).size() == 7, what + ": seven cards: " + hands.get(i));
            for (int k = 0; k < i; k++) {
                java.util.List<String> both = new java.util.ArrayList<>(hands.get(i));
                int n = 0;
                for (String c : hands.get(k)) if (both.remove(c)) n++;
                most = Math.max(most, n); shared += n; pairs++;
            }
        }
        System.out.println("  " + what + ": " + hands.size() + " hands, two of them share " + String.format(java.util.Locale.ROOT, "%.2f", shared / (double) pairs) + " cards on average, at most " + most + "; the first: " + hands.get(0));
        check(most < 6, what + ": no two hands are (nearly) the same: " + hands);
    }

    /** PP, Discord Dec 23: "my starting hand of cards is always the same every time I play". Only a typed seed deals a hand again. */
    static void openingHands() throws Exception {
        LiveGame.initForge();
        Path decks = Files.createTempDirectory("hands").resolve("my-decks");
        Files.createDirectories(decks);
        Files.copy(LiveGame.precon(DeckTester.preconsWith("WUBRG").get(0)).toPath(), decks.resolve("Mine.dck"));
        AppServer app = new AppServer(decks.toFile(), LiveTests.bridge.resolve("web"), OnlineTests.freePort());
        app.prefs = null;
        app.value.setRecords(null);
        WebSocketClientChannel table = null;
        try {
            String setup = "{'format':'commander','you':{'deck':{'file':'Mine.dck'}},'opponents':[{'name':'Ashling','deck':{'random':true}}]";
            java.util.List<java.util.List<String>> starts = new java.util.ArrayList<>(), rematches = new java.util.ArrayList<>(), practice = new java.util.ArrayList<>(), seeded = new java.util.ArrayList<>();
            for (int i = 0; i < 24; i++) {   // the page sends 'seed':null for an empty Seed field, Home's quick start too
                JsonObject ok = app.start(OnlineTests.obj(setup + (i % 2 == 0 ? ",'seed':null}" : "}")));
                check(ok.get("ok").getAsBoolean(), "starts: " + ok);
                table = new WebSocketClientChannel(ok.get("ws").getAsString(), 1);
                starts.add(dealt(table, null));
                if (i == 23) for (int r = 0; r < 20; r++) rematches.add(dealt(table, again(table)));
                app.stop("next");
                table.close();
                table = null;
            }
            for (int i = 0; i < 10; i++) {
                JsonObject ok = app.start(OnlineTests.obj("{'format':'commander','practice':true,'you':{'deck':{'file':'Mine.dck'}},'opponents':[],'seed':null}"));
                check(ok.get("ok").getAsBoolean(), "Practice starts: " + ok);
                table = new WebSocketClientChannel(ok.get("ws").getAsString(), 1);
                practice.add(dealt(table, null));
                if (i == 9) for (int r = 0; r < 10; r++) practice.add(dealt(table, again(table)));
                app.stop("next");
                table.close();
                table = null;
            }
            for (int i = 0; i < 2; i++) {   // a number in the Seed field: the same hand, and the same ones in its rematches
                JsonObject ok = app.start(OnlineTests.obj(setup + ",'seed':5}"));
                table = new WebSocketClientChannel(ok.get("ws").getAsString(), 1);
                seeded.add(dealt(table, null));
                seeded.add(dealt(table, again(table)));
                app.stop("next");
                table.close();
                table = null;
            }
            different(starts, "new games");
            different(rematches, "rematches");
            different(practice, "Practice");
            check(seeded.get(0).equals(seeded.get(2)) && seeded.get(1).equals(seeded.get(3)) && !seeded.get(0).equals(seeded.get(1)), "seed 5 deals the same hands again, its rematch another one: " + seeded);
        } finally {
            if (table != null) table.close();
            app.stop("test over");
        }
    }

    /** A rival plays your saved copy of a precon (under another name): a random rival never gets that same precon. */
    static void copyOfPrecon() throws Exception {
        LiveGame.initForge();
        java.util.List<String> pool = DeckTester.preconsWith("WUBRG");
        check(pool.size() >= 2, "precons with all five colours: " + pool.size());
        Path decks = Files.createTempDirectory("copy").resolve("my-decks");
        Files.createDirectories(decks);
        String copied = pool.get(0);
        Files.copy(LiveGame.precon(copied).toPath(), decks.resolve("My Copy.dck"));
        Files.writeString(decks.resolve("Mine.txt"), EDITED);
        AppServer app = new AppServer(decks.toFile(), LiveTests.bridge.resolve("web"), OnlineTests.freePort());
        app.prefs = null;
        app.value.setRecords(null);
        try {
            noRepeat(app, "commander", "'My Copy.dck'", "'Mine.txt'", 2, 1);
            noRepeat(app, "constructed", "'My Copy.dck'", "'Mine.txt'", 2, 1);
            noRepeat(app, "constructed", "'Mine.txt'", "'My Copy.dck'", 0, 1);
        } finally {
            app.stop("test over");
        }
    }

    /** Twelve games: the random rival (seat 2) never plays the precon that the seat {@code copied} copies. */
    private static void noRepeat(AppServer app, String format, String rival, String you, int copied, int dealtSeat) throws Exception {
            for (int seed = 1; seed <= 12; seed++) {
                JsonObject ok = app.start(OnlineTests.obj("{'format':'" + format + "','you':{'deck':{'file':" + you + "}},'opponents':[{'name':'Ashling','deck':{'random':'WUBRG'}},{'name':'Brannoc','deck':{'file':" + rival + "}}],'seed':" + seed + "}"));
                check(ok.get("ok").getAsBoolean(), "starts: " + ok);
                java.lang.reflect.Field f = AppServer.class.getDeclaredField("game");
                f.setAccessible(true);
                java.lang.reflect.Field d = f.get(app).getClass().getDeclaredField("decks");
                d.setAccessible(true);
                java.util.List<?> dealt = (java.util.List<?>) d.get(f.get(app));
                String random = names((forge.deck.Deck) dealt.get(dealtSeat)), copy = names((forge.deck.Deck) dealt.get(copied));
                check(!random.equals(copy), format + ", seat " + (copied + 1) + " copies, seed " + seed + ": the random rival is another precon");
            }
    }

    private static String names(forge.deck.Deck d) {
        java.util.Set<String> n = new java.util.TreeSet<>();
        for (forge.item.PaperCard c : d.getMain().toFlatList()) n.add(c.getName());
        for (forge.item.PaperCard c : d.getCommanders()) n.add(c.getName());
        return n.toString();
    }

    private static void write(Path f, String text) throws Exception {
        long before = Files.exists(f) ? Files.getLastModifiedTime(f).toMillis() : 0;
        Files.writeString(f, text);
        Files.setLastModifiedTime(f, java.nio.file.attribute.FileTime.fromMillis(Math.max(before + 2000, System.currentTimeMillis())));
    }

    /** Asks for a rematch; the first message that is not "waiting". */
    private static JsonObject again(WebSocketClientChannel table) {
        table.send(OnlineTests.obj("{'type':'newGame'}"));
        for (JsonObject m; (m = table.receive()) != null; ) if (!"waiting".equals(ScriptPolicy.str(m, "type"))) return m;
        return null;
    }

    private static void refused(AppServer app, JsonObject m, String... words) {
        check(m != null && "error".equals(ScriptPolicy.str(m, "type")), "refused: " + m);
        for (String w : words) check(m.get("error").getAsString().contains(w), "says \"" + w + "\": " + m);
        check("over".equals(app.status().get("status").getAsString()), "and the server keeps waiting: " + app.status().get("status"));
    }

    /** Plays until the game is over (you concede with the hand dealt) and looks at the cards the rival really has. */
    private static void play(AppServer app, WebSocketClientChannel table, JsonObject first, String commander, int lands, String land, String what) throws Exception {
        check(first == null || !"error".equals(ScriptPolicy.str(first, "type")), what + ": a game starts: " + first);
        LiveTests.untilGameOver(table, first);
        check(cards(app, "Ashling", ZoneType.Command, commander) == 1, what + ": led by " + commander);
        int n = 0;
        for (ZoneType z : new ZoneType[] {ZoneType.Library, ZoneType.Hand, ZoneType.Battlefield, ZoneType.Graveyard, ZoneType.Exile}) n += cards(app, "Ashling", z, land);
        check(n == lands, what + ": " + lands + " " + land + ", found " + n);
    }

    /** The set of Ashling's commander, as it lies on the table. */
    private static String edition(AppServer app, String name) throws Exception {
        for (Player p : gameOf(app).getRegisteredPlayers()) if (p.getName().equals("Ashling")) for (Card c : p.getCardsIn(ZoneType.Command)) if (c.getName().equals(name)) return c.getPaperCard().getEdition();
        return "";
    }

    private static int cards(AppServer app, String player, ZoneType zone, String name) throws Exception {
        int n = 0;
        for (Player p : gameOf(app).getRegisteredPlayers()) if (p.getName().equals(player)) for (Card c : p.getCardsIn(zone)) if (c.getName().equals(name)) n++;
        return n;
    }

    static Game gameOf(AppServer app) throws Exception {
        java.lang.reflect.Field f = AppServer.class.getDeclaredField("game");
        f.setAccessible(true);
        Object session = f.get(app);
        java.lang.reflect.Field h = session.getClass().getDeclaredField("human");
        h.setAccessible(true);
        Object human = h.get(session);
        java.lang.reflect.Field gf = human.getClass().getDeclaredField("game");
        gf.setAccessible(true);
        return (Game) gf.get(human);
    }
}
