// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import forge.deck.Deck;
import forge.deck.DeckFormat;
import forge.deck.DeckSection;
import forge.game.Game;
import forge.game.GameRules;
import forge.game.GameType;
import forge.game.Match;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.player.RegisteredPlayer;
import forge.game.zone.ZoneType;
import forge.player.GamePlayerUtil;

import static mtgar.bridge.LiveTests.check;

/**
 * 2026-12-17: the "Allow banned cards" house rule (HouseRules), the public / friends build switch (Release.onlineEnabled:
 * online play off), the updater keeping the build's flavour, and Lutri as a companion in Commander (engine patch).
 * LiveTests runs everything else with -Dproliferate.online=on; the online-off tests set "off" for their own duration.
 */
final class HouseRulesTests {
    private HouseRulesTests() {}

    static final String DECK = "Commander\n1 The Wise Mothman\n\nDeck\n1 Mana Crypt\n98 Forest\n";

    // ------------------------------------------------------------------ house rules: the checks

    /** Banned list relaxed only with the flag, only on that thread; colour identity and card pools still enforced. */
    static void checks() throws Exception {
        JsonObject strict = TesterServer.check(req(DECK, false));
        check(strict.get("ok").getAsBoolean(), "the list reads fine: " + strict.get("problems"));
        check(strict.get("legality") != null && !strict.get("legality").isJsonNull() && strict.get("legality").getAsString().contains("Mana Crypt"),
                "without house rules Mana Crypt makes it illegal: " + strict.get("legality"));
        check(strict.getAsJsonArray("banned").toString().equals("[\"Mana Crypt\"]"), "banned: [Mana Crypt]: " + strict.get("banned"));
        JsonObject hr = TesterServer.check(req(DECK, true));
        check(hr.get("legality") == null || hr.get("legality").isJsonNull(), "with house rules the deck is legal: " + hr.get("legality"));
        check("Contains 1 banned card (allowed by house rules): Mana Crypt".equals(hr.get("bannedWarning").getAsString()),
                "the warning names it: " + hr.get("bannedWarning"));
        // colour identity is still enforced
        String offColour = DECK.replace("98 Forest", "97 Forest\n1 Lightning Bolt");
        JsonObject ci = TesterServer.check(req(offColour, true));
        check(ci.get("legality") != null && !ci.get("legality").isJsonNull(), "house rules keep colour identity: " + ci.get("legality"));
        Deck d = DeckImport.parse("t", DECK, true, List.of("The Wise Mothman")).deck();
        check(DeckFormat.Commander.getDeckConformanceProblem(d) == null, "Forge's own Commander check ignores the banned list (why HouseRules.problem exists)");
        check(Formats.legality("commander", d, true) == null && Formats.legality("commander", d) != null
                && Formats.legality("commander", d).contains("Mana Crypt"), "Formats.legality: banned only without house rules: " + Formats.legality("commander", d));
        // the format's card pool still counts: Black Lotus is not in Brawl's (nor Standard's) pool, house rules or not
        forge.item.PaperCard lotus = forge.model.FModel.getMagicDb().getCommonCards().getCard("Black Lotus");
        check(lotus != null && !HouseRules.noBan("Brawl").test(lotus) && !HouseRules.noBan("Standard").test(lotus), "pools still enforced");
        forge.item.PaperCard crypt = forge.model.FModel.getMagicDb().getCommonCards().getCard("Mana Crypt");
        check(HouseRules.noBan("Commander").test(crypt) && HouseRules.bannedNames("commander").contains("Mana Crypt")
                && HouseRules.bannedNames("constructed").isEmpty(), "Commander pool without bans has Mana Crypt; Constructed has no list");
        check(HouseRules.bannedNames("oathbreaker").contains("Sol Ring") && HouseRules.banned("oathbreaker", d).equals(List.of("Mana Crypt")),
                "Oathbreaker's own list (Sol Ring, Mana Crypt)");
        // Lutri is NOT on the Commander banned list (banned as a companion only: engine patch)
        check(!HouseRules.bannedNames("commander").contains("Lutri, the Spellchaser"), "Lutri stays legal in Commander's deck checks");
        // Deck Lab: the bracket answer names the banned cards and says not legal
        JsonObject a = ValuePack.withBanned(BracketAnalyzer.analyze(BracketAnalyzer.cardsOf(d), BracketAnalyzer.load(
                LiveTests.bridge.resolve("web/app/data/commander-brackets.json"), "bundled")), d);
        check(a.has("bracket") && !a.get("legal").getAsBoolean() && a.getAsJsonArray("banned").toString().equals("[\"Mana Crypt\"]")
                && a.getAsJsonArray("checklist").size() > 0, "bracket answer: legal false, banned [Mana Crypt], checklist kept: " + a.get("banned"));
        // the optimizer never suggests banned cards (OptimizerPool filters the Commander banned list itself)
        if (OptimizerPool.load()) {
            java.util.Set<String> bannedNames = HouseRules.bannedNames("commander");
            List<OptimizerPool.Cand> cands = OptimizerPool.candidates(List.of("The Wise Mothman"), 31, java.util.Set.of(), null);
            check(!cands.isEmpty(), "the optimizer has candidates");
            for (OptimizerPool.Cand c : cands) check(!bannedNames.contains(c.card().getName()), "the optimizer never suggests " + c.card().getName());
        }
    }

    /** Records: a house-rules game is tagged and kept out of the win-loss tallies (still listed). */
    /** R35 review: AI rivals' precons with a card banned since printing play a basic land instead; the cached deck is untouched. */
    static void rivalPrecons() throws Exception {
        LiveGame.initForge();
        for (String name : new String[] { "Mystic Intellect", "Political Puppets" }) {
            java.io.File f = LiveGame.precon(name);
            Deck d = forge.deck.io.DeckSerializer.fromFile(f);
            List<String> before = HouseRules.banned("commander", d);
            check(!before.isEmpty(), name + " has a banned card to test with: " + before);
            int total = d.getMain().countAll();
            Deck legal = HouseRules.legalForRival("commander", d);
            check(HouseRules.banned("commander", legal).isEmpty(), name + ": no banned card left in the rival's copy");
            check(legal.getMain().countAll() == total, name + ": same number of cards (" + legal.getMain().countAll() + " vs " + total + ")");
            check(HouseRules.banned("commander", d).equals(before), name + ": the original deck is unchanged");
        }
    }

    static void records() throws Exception {
        Path tmp = Files.createTempDirectory("hr-records");
        RecordsStore store = new RecordsStore(tmp.resolve("records.json"));
        JsonObject result = OnlineTests.obj("{'winner':'You','turns':7,'eliminated':[{'player':'Ashling','how':'combat damage','turn':7}]}");
        JsonObject spec = OnlineTests.obj("{'file':'house.txt'}");
        List<String> names = List.of("You", "Ashling"), decks = List.of("house", "Some precon");
        store.add(ValuePack.buildRecord(names, decks, spec, true, result, 1, AiStyles.Setup.NONE, false, 0));
        JsonObject hrRec = ValuePack.buildRecord(names, decks, spec, true, result, 2, AiStyles.Setup.NONE.withHouseRules(true), false, 0);
        check(hrRec.get("houseRules").getAsBoolean(), "the record is tagged houseRules: " + hrRec);
        store.add(hrRec);
        JsonObject byResult = ValuePack.buildRecord(names, decks, spec, true, OnlineTests.obj("{'winner':'You','houseRules':true}"), 3, AiStyles.Setup.NONE, false, 0);
        check(byResult.has("houseRules"), "a result with houseRules tags the record too");
        JsonObject sum = store.summary();
        JsonObject t = sum.getAsJsonObject("decks").getAsJsonObject("file:house.txt");
        check(t.get("wins").getAsInt() == 1 && t.get("games").getAsInt() == 1 && t.get("houseRules").getAsInt() == 1,
                "the tally counts the normal game only (+ houseRules 1): " + t);
        JsonObject list = store.list("file:house.txt", 10);
        check(list.get("total").getAsInt() == 2 && list.getAsJsonObject("summary").get("games").getAsInt() == 1,
                "both games are listed, the summary counts one: " + list.getAsJsonObject("summary"));
    }

    // ------------------------------------------------------------------ house rules: a real game through the app server

    /** /api/game/start refuses your banned deck without the flag; with it the game runs, logs and shows the chip. */
    static void game() throws Exception {
        Path tmp = Files.createTempDirectory("hr-game");
        Path decks = tmp.resolve("my-decks");
        Files.createDirectories(decks);
        Files.writeString(decks.resolve("house.txt"), DECK);
        Files.writeString(decks.resolve("rival.txt"), DECK);
        Files.copy(LiveTests.bridge.resolve("../my-decks/example-mutant-menace.txt"), decks.resolve("legal.txt"));
        int wsPort = OnlineTests.freePort();
        AppServer app = new AppServer(decks.toFile(), LiveTests.bridge.resolve("web"), wsPort);
        app.prefs = null;
        app.value.setRecords(null);
        WebSocketClientChannel table = null;
        try {
            JsonObject no = app.start(OnlineTests.obj("{'format':'commander','you':{'deck':{'file':'house.txt'}},'opponents':[{'name':'Ashling','deck':{'random':true}}],'seed':5}"));
            check(!no.get("ok").getAsBoolean() && no.get("error").getAsString().contains("1 banned card: Mana Crypt")
                    && no.get("error").getAsString().contains("House rules"), "refused without house rules: " + no);
            JsonObject rival = app.start(OnlineTests.obj("{'format':'commander','houseRules':true,'you':{'deck':{'file':'legal.txt'}},'opponents':[{'name':'Ashling','deck':{'file':'rival.txt'}}],'seed':5}"));
            check(!rival.get("ok").getAsBoolean() && rival.get("error").getAsString().contains("Ashling's deck contains"),
                    "an AI rival's own list with banned cards is refused even with house rules: " + rival);
            JsonObject ok = app.start(OnlineTests.obj("{'format':'commander','houseRules':true,'you':{'deck':{'file':'house.txt'}},'opponents':[{'name':'Ashling','deck':{'random':true}}],'seed':5}"));
            check(ok.get("ok").getAsBoolean() && ok.get("houseRules").getAsBoolean()
                    && ok.get("bannedWarning").getAsString().contains("allowed by house rules"), "started with house rules: " + ok);
            table = new WebSocketClientChannel(ok.get("ws").getAsString(), 1);
            boolean chip = false, logged = false;
            long end = System.currentTimeMillis() + 90_000;
            while (System.currentTimeMillis() < end && !(chip && logged)) {
                JsonObject m = LiveTests.heard(table);
                if (m == null) break;
                if (m.has("state") && m.get("state").isJsonObject() && m.getAsJsonObject("state").has("houseRules")) chip = true;
                if (m.toString().contains("House rules: banned cards are allowed in this game")) logged = true;
            }
            check(chip, "the seat's state has houseRules (the table's chip)");
            check(logged, "the game log says so at the start");
            check(app.status().get("houseRules").getAsBoolean(), "/api/game/status says houseRules");
        } finally {
            if (table != null) table.close();
            app.stop("test over");
        }
    }

    // ------------------------------------------------------------------ online play off (the public build)

    /** With online off: /api/online answers 404 "disabled", nothing listens, join page = Coming soon, AI games work. */
    static void onlineOff() throws Exception {
        String before = System.getProperty("proliferate.online");
        System.setProperty("proliferate.online", "off");
        WebSocketClientChannel table = null;
        try {
            check(!Release.onlineEnabled() && "public".equals(Release.flavour()) && !Release.onlineInBuild(),
                    "online off; the project's release.properties says online=off (public build)");
            Path tmp = Files.createTempDirectory("online-off");
            Path decks = tmp.resolve("my-decks");
            Files.createDirectories(decks);
            Files.copy(LiveTests.bridge.resolve("../my-decks/example-mutant-menace.txt"), decks.resolve("example.txt"));
            int port = OnlineTests.freePort(), wsPort = OnlineTests.freePort(), lan = OnlineTests.freePort();
            TesterServer t = TesterServer.forHost(decks.toFile(), tmp.resolve("results").toFile(), LiveTests.bridge.resolve("web/tester.html").toFile(), wsPort, null, null);
            java.lang.reflect.Field appF = TesterServer.class.getDeclaredField("app");
            appF.setAccessible(true);
            AppServer app = (AppServer) appF.get(t);
            app.configureOnline(lan, "0.0.0.0", "ws://127.0.0.1:9");   // the friends' port on every network card, a relay set
            t.start(port);
            HttpClient http = HttpClient.newHttpClient();
            String base = "http://127.0.0.1:" + port;
            JsonObject status = JsonParser.parseString(get(http, base + "/api/status").body()).getAsJsonObject();
            check(!status.get("online").getAsBoolean() && "public".equals(status.get("flavour").getAsString()), "/api/status: online false: " + status);
            for (String[] r : new String[][] {{"GET", "/api/online/info"}, {"POST", "/api/online/host"}, {"GET", "/api/online/lobby"},
                    {"GET", "/api/online/discover"}, {"POST", "/api/online/internet"}, {"POST", "/api/online/start"}}) {
                HttpResponse<String> res = r[0].equals("GET") ? get(http, base + r[1]) : post(http, base + r[1],
                        "{\"name\":\"H\",\"format\":\"commander\",\"deck\":{\"random\":true},\"seats\":[{\"kind\":\"friend\"}],\"lan\":true,\"internet\":true,\"online\":true,\"relay\":\"ws://127.0.0.1:9\"}");
                check(res.statusCode() == 404 && res.body().contains("\"disabled\": true"), r[1] + " answers 404 disabled: " + res.statusCode() + " " + res.body());
            }
            // nothing was made, so nothing listens: no OnlineHost, the friends' port (game port + 1) is free, no discovery/UPnP
            java.lang.reflect.Field onF = AppServer.class.getDeclaredField("online");
            onF.setAccessible(true);
            check(onF.get(app) == null, "no OnlineHost was created");
            boolean threw = false;
            try { app.online(); } catch (IllegalStateException e) { threw = true; }
            check(threw, "AppServer.online() refuses in the public build");
            try (java.net.ServerSocket s = new java.net.ServerSocket()) {
                s.setReuseAddress(false);
                s.bind(new java.net.InetSocketAddress("0.0.0.0", lan));   // fails if anything listens on it
            }
            check(true, "the friends' port " + lan + " is free (no home-network / internet listener)");
            check(LanDiscovery.browse(300).isEmpty(), "no Wi-Fi discovery requests");
            boolean noResponder = false;
            try { new LanDiscovery.Responder(JsonObject::new).close(); } catch (java.io.IOException e) { noResponder = e.getMessage().contains("off"); }
            check(noResponder, "no Wi-Fi discovery answers");
            Upnp.Result u = new Upnp().open(lan);
            check("refused".equals(u.outcome) && u.detail.contains("off"), "no router (UPnP / NAT-PMP) requests: " + u.outcome + " " + u.detail);
            // the UI: the join page is Coming soon (no Join form); the app's Play with friends view shows it too
            HttpResponse<String> join = get(http, base + "/app/join.html");
            check(join.statusCode() == 200 && join.body().contains("Coming soon") && join.body().contains("free update")
                    && !join.body().contains("id=\"go\"") && !join.body().contains("connectLobby"), "join.html is the Coming soon page");
            String view = get(http, base + "/app/views/online.js").body(), feat = get(http, base + "/app/common/features.js").body();
            check(view.contains("onlineEnabled()") && view.contains("comingSoonHtml()") && feat.contains("Coming soon")
                    && feat.contains("free update"), "Play with friends renders Coming soon when /api/status says online false");
            // a local game against the AI over the local WebSocket still works
            HttpResponse<String> st = post(http, base + "/api/game/start", "{\"format\":\"commander\",\"you\":{\"deck\":{\"file\":\"example.txt\"}},\"opponents\":[{\"name\":\"Ashling\",\"deck\":{\"random\":true}}],\"seed\":3}");
            JsonObject started = JsonParser.parseString(st.body()).getAsJsonObject();
            check(started.get("ok").getAsBoolean() && started.get("ws").getAsString().contains(":" + wsPort), "a local AI game starts: " + st.body());
            table = new WebSocketClientChannel(started.get("ws").getAsString(), 1);
            boolean gotState = false;
            long end = System.currentTimeMillis() + 90_000;
            while (System.currentTimeMillis() < end && !gotState) {
                JsonObject m = LiveTests.heard(table);
                if (m == null) break;
                gotState = m.has("state") || m.has("decision") || "decision".equals(ScriptPolicy.str(m, "type"));
            }
            check(gotState, "the table gets the game over the local WebSocket");
            post(http, base + "/api/game/stop", "{}");
        } finally {
            if (table != null) table.close();
            if (before == null) System.clearProperty("proliferate.online");
            else System.setProperty("proliferate.online", before);
        }
    }

    // ------------------------------------------------------------------ the updater keeps the build's flavour

    /** The zip's updater (Windows), also when the tests run on a Mac (2026-12-20: the Mac reads only the "mac" entry). */
    static void updaterFlavour() throws Exception {
        String was = System.getProperty("proliferate.updatePlatform");
        System.setProperty("proliferate.updatePlatform", "zip");
        try {
            updaterFlavourZip();
        } finally {
            if (was == null) System.clearProperty("proliferate.updatePlatform");
            else System.setProperty("proliferate.updatePlatform", was);
        }
    }

    static void updaterFlavourZip() throws Exception {
        String sha = "a".repeat(64), sha2 = "b".repeat(64);
        String both = "{\"version\":\"0.4.0\",\"url\":\"https://example.org/P-0.4.0-windows.zip\",\"size\":10,\"sha256\":\"" + sha + "\",\"signature\":\"c2ln\","
                + "\"friends\":{\"url\":\"https://example.org/P-0.4.0-windows-friends.zip\",\"size\":11,\"sha256\":\"" + sha2 + "\",\"signature\":\"ZnJp\"}}";
        AppUpdate.Manifest pub = AppUpdate.parseManifest(both, false);
        check(pub.url().endsWith("-windows.zip") && pub.size() == 10 && pub.sha256().equals(sha) && !pub.friends(), "the public build takes the public zip");
        AppUpdate.Manifest fr = AppUpdate.parseManifest(both, true);
        check(fr.url().endsWith("-windows-friends.zip") && fr.size() == 11 && fr.sha256().equals(sha2) && fr.signature().equals("ZnJp") && fr.friends(),
                "the friends build takes the friends zip");
        AppUpdate.Manifest again = AppUpdate.parseManifest(fr.json().toString(), true);
        check(again.url().equals(fr.url()) && again.friends(), "the stored friends entry reads back (update-state.json)");
        boolean refused = false;
        try { AppUpdate.parseManifest(fr.json().toString(), false); } catch (java.io.IOException e) { refused = true; }
        check(refused, "a stored friends entry is never used by the public build");
        String publicOnly = "{\"version\":\"0.4.0\",\"url\":\"https://example.org/P.zip\",\"size\":10,\"sha256\":\"" + sha + "\",\"signature\":\"c2ln\"}";
        boolean noFriends = false;
        try { AppUpdate.parseManifest(publicOnly, true); } catch (AppUpdate.NoFriendsBuild e) { noFriends = true; }
        check(noFriends, "a release without a friends build is never installed over the friends build");
        check(!AppUpdate.messageFor("friendsManual").isEmpty(), "Settings explains it");
        check(AppUpdate.parseManifest(publicOnly).url().endsWith("P.zip") || !AppUpdate.friendsBuild(), "the project build is the public one");
    }

    // ------------------------------------------------------------------ Lutri, the Spellchaser as a companion

    /**
     * engine/patches Player.java: in Commander Lutri may not be a companion (Wizards); in a Constructed game the same
     * deck still gets it as its companion (so the test can tell the two apart).
     */
    static void lutriNotCompanion() throws Exception {
        LiveGame.initForge();
        check(lutriCompanion(GameType.Commander) == Boolean.FALSE, "Commander: Lutri is not offered as a companion");
        check(lutriCompanion(GameType.Constructed) == Boolean.TRUE, "Constructed: the same deck gets Lutri as its companion");
    }

    /** Plays the start of a 2-AI game with Lutri in each sideboard; true = a Lutri companion is in a command zone. */
    private static Boolean lutriCompanion(GameType type) throws Exception {
        List<RegisteredPlayer> players = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            Deck d = new Deck("Lutri test " + i);
            d.getMain().add("Island", 49);
            d.getMain().add("Mountain", 50);
            if (type == GameType.Commander) d.getOrCreate(DeckSection.Commander).add("Niv-Mizzet, Parun", 1);
            d.getOrCreate(DeckSection.Sideboard).add("Lutri, the Spellchaser", 1);
            RegisteredPlayer rp = type == GameType.Commander ? RegisteredPlayer.forCommander(d) : new RegisteredPlayer(d);
            rp.setPlayer(GamePlayerUtil.createAiPlayer("AI " + i, i));
            players.add(rp);
        }
        GameRules rules = new GameRules(type);
        rules.setAppliedVariants(EnumSet.of(type));
        Match match = new Match(rules, players, "lutri test");
        Game game = match.createGame();
        CompletableFuture<Boolean> seen = new CompletableFuture<>();
        Thread th = new Thread(null, () -> {
            try {
                match.startGame(game, () -> {
                    boolean any = false;
                    for (Player p : game.getPlayers()) {
                        for (Card c : p.getCardsIn(ZoneType.Command)) if (c.getName().contains("Lutri")) any = true;
                    }
                    seen.complete(any);
                    game.setGameOver(forge.game.GameEndReason.Draw);
                });
            } catch (Throwable e) {
                seen.completeExceptionally(e);
            }
            if (!seen.isDone()) seen.complete(null);
        }, "Game-lutri-test", 32L << 20);
        th.setDaemon(true);
        th.start();
        return seen.get(120, TimeUnit.SECONDS);
    }

    // ------------------------------------------------------------------ helpers

    /** A /api/check request for a Commander list led by The Wise Mothman. */
    private static JsonObject req(String text, boolean houseRules) {
        JsonObject o = new JsonObject();
        o.addProperty("text", text);
        o.addProperty("format", "commander");
        com.google.gson.JsonArray c = new com.google.gson.JsonArray();
        c.add("The Wise Mothman");
        o.add("commanders", c);
        if (houseRules) o.addProperty("houseRules", true);
        return o;
    }

    private static HttpResponse<String> get(HttpClient http, String url) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url)).timeout(java.time.Duration.ofSeconds(60)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<String> post(HttpClient http, String url, String body) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url)).timeout(java.time.Duration.ofSeconds(60))
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build(), HttpResponse.BodyHandlers.ofString());
    }

    @SuppressWarnings("unused")
    private static final Map<String, String> NONE = Map.of();
}
