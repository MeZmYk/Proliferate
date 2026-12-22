// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonObject;

import forge.ai.AiController;
import forge.ai.AiProps;
import forge.ai.ComputerUtilCombat;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.simulation.FlatMonteCarloPicker;
import forge.game.Game;
import forge.game.GameRules;
import forge.game.GameType;
import forge.game.Match;
import forge.game.card.Card;
import forge.game.combat.Combat;
import forge.game.player.Player;
import forge.game.player.RegisteredPlayer;

/**
 * 0.3.3 AI-3: what the personality picked in Play setup does to an AI seat, asked of games started the way the app starts them.
 *   aiStyleSeats   Default, Hard and Hardest from /api/game/start reach their own seat in Standard, Strong, Team battle,
 *                  Planechase, "AI mulligans" off and Watch AI play it; what differs between the three there
 *   aiStyleDanger  the one Standard difference changes a decision: the life left after combat at which the AI feels in danger
 */
final class AiStyleTests {
    private AiStyleTests() {}

    static final String[][] TESTS = {
        { "aiStyleSeats", "always" },
        { "aiStyleDanger", "always" },
    };

    static void run(String name) throws Exception {
        switch (name) {
            case "aiStyleSeats" -> seats();
            case "aiStyleDanger" -> danger();
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }

    private static final String[] STYLES = { "Default", "Hard", "Hardest" };
    private static final String[] AIS = { "Ashling", "Borin", "Cora" };

    private static Object field(Object o, String name) throws Exception {
        for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(o);
            } catch (NoSuchFieldException e) {
                // look further up
            }
        }
        throw new NoSuchFieldException(name);
    }

    private static void seats() throws Exception {
        String[][] modes = {
            { "Standard", "" },
            { "Strong", "'strongAi':true" },
            { "Team battle, Strong", "'strongAi':true,'variant':'team'" },
            { "Planechase, Standard", "'variant':'planechase'" },
            { "AI mulligans off, Strong", "'strongAi':true,'aiMulligans':false" },
            { "Watch, Strong", "'strongAi':true,'watch':true" },
        };
        Path decks = Files.createTempDirectory("ai-style").resolve("my-decks");
        Files.createDirectories(decks);
        Files.copy(LiveTests.bridge.resolve("../my-decks/example-mutant-menace.txt"), decks.resolve("example.txt"));
        for (String[] mode : modes) {
            boolean strong = mode[1].contains("strongAi");
            AppServer app = new AppServer(decks.toFile(), LiveTests.bridge.resolve("web"), OnlineTests.freePort());
            app.prefs = null;
            app.value.setRecords(null);
            WebSocketClientChannel table = null;
            try {
                StringBuilder opps = new StringBuilder();
                for (int i = 0; i < 3; i++) opps.append(i == 0 ? "" : ",").append("{'name':'" + AIS[i] + "','deck':{'random':true},'style':'" + STYLES[i] + "'}");
                JsonObject ok = app.start(OnlineTests.obj("{'format':'commander','you':{'deck':{'file':'example.txt'}},'opponents':[" + opps + "],'seed':5"
                        + (mode[1].isEmpty() ? "" : "," + mode[1]) + "}"));
                LiveTests.check(ok.get("ok").getAsBoolean(), mode[0] + ": started: " + ok);
                table = new WebSocketClientChannel(ok.get("ws").getAsString(), 1);
                Game g = null;
                long end = System.currentTimeMillis() + 60_000;
                while (g == null && System.currentTimeMillis() < end) {
                    JsonObject m = table.receive();
                    if (m == null) break;
                    g = (Game) field(field(field(app, "game"), "human"), "game");
                }
                LiveTests.check(g != null, mode[0] + ": the game is running");
                Map<String, Player> byName = new HashMap<>();
                for (Player p : g.getRegisteredPlayers()) byName.put(p.getName(), p);
                List<String> search = new ArrayList<>(), weights = new ArrayList<>();
                for (int i = 0; i < 3; i++) {
                    Player p = byName.get(AIS[i]);
                    LiveTests.check(p != null && p.getLobbyPlayer() instanceof LobbyPlayerAi, mode[0] + ": " + AIS[i] + " is an AI seat");
                    LiveTests.check(((LobbyPlayerAi) p.getLobbyPlayer()).getAiProfile().equals(STYLES[i]),
                            mode[0] + ": " + AIS[i] + " plays " + STYLES[i] + ": " + ((LobbyPlayerAi) p.getLobbyPlayer()).getAiProfile());
                    AiController c = ((PlayerControllerAi) p.getController()).getAi();
                    int life = c.getIntProperty(AiProps.AI_IN_DANGER_THRESHOLD);
                    LiveTests.check(life == 4 + i, mode[0] + ": " + STYLES[i] + " feels in danger below " + (4 + i) + " life: " + life);
                    LiveTests.check(c.flatMonteCarloActive() == strong, mode[0] + ": " + STYLES[i] + " looks ahead only with Strong: " + c.flatMonteCarloActive());
                    Method m = AiController.class.getDeclaredMethod("flatMonteCarloConfig");
                    m.setAccessible(true);
                    FlatMonteCarloPicker.Config f = (FlatMonteCarloPicker.Config) m.invoke(c);
                    if (f == null) continue;   // this turn's thinking time is used up
                    search.add(f.maxCandidates + "/" + f.rolloutsPerCandidate + "/" + f.extraRounds + "/" + f.maxPlayoutPlays + "/" + f.turnBudgetNanos / 1000000);
                    weights.add(f.heuristicBonus + "/" + f.holdManaWeightPercent);
                }
                System.out.println("  " + mode[0] + ", limit " + g.getAITimeout() + " s: candidates/samples/extra rounds/playout/ms a turn " + search + ", bonus/hold " + weights);
                if (strong && search.size() == 3) {
                    // not a wish but what the app's texts rest on: Strong searches the same for all three
                    LiveTests.check(search.get(0).equals(search.get(1)) && search.get(1).equals(search.get(2)), mode[0] + ": the same amount of look-ahead for all three: " + search);
                    LiveTests.check(weights.equals(List.of("80/100", "70/110", "60/120")), mode[0] + ": only the weights differ: " + weights);
                }
            } finally {
                if (table != null) table.close();
                app.stop("test: next mode");
            }
        }
    }

    private static void danger() throws Exception {
        LiveGame.initForge();
        List<RegisteredPlayer> ps = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            RegisteredPlayer rp = RegisteredPlayer.forCommander(forge.deck.io.DeckSerializer.fromFile(LiveGame.precon("Mutant Menace")));
            rp.setPlayer(AiStyles.lobbyPlayer(AIS[i], i, STYLES[i], false));
            ps.add(rp);
        }
        GameRules rules = new GameRules(GameType.Commander);
        rules.setAppliedVariants(EnumSet.of(GameType.Commander));
        Game g = new Match(rules, ps, "ai styles").createGame();
        for (int i = 0; i < 3; i++) {
            Player p = g.getPlayers().get(i), rival = g.getPlayers().get((i + 1) % 3);
            StringBuilder got = new StringBuilder();
            for (int left = 6; left >= 2; left--) {
                Card bears = Card.fromPaperCard(forge.StaticData.instance().getCommonCards().getCard("Grizzly Bears"), rival);
                Combat combat = new Combat(rival);
                combat.addAttacker(bears, p);
                p.setLife(left + 2, null);
                if (ComputerUtilCombat.lifeInDanger(p, combat)) got.append(left).append(' ');
            }
            String want = new String[] { "3 2 ", "4 3 2 ", "5 4 3 2 " }[i];
            LiveTests.check(got.toString().equals(want), STYLES[i] + " feels in danger when combat would leave it at " + want + "life: " + got);
        }
    }
}
