// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CompletableFuture;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import forge.GuiDesktop;
import forge.ai.LobbyPlayerAi;
import forge.deck.Deck;
import forge.deck.io.DeckSerializer;
import forge.game.Game;
import forge.game.GameRules;
import forge.game.GameState;
import forge.game.GameType;
import forge.game.Match;
import forge.game.player.Player;
import forge.game.player.RegisteredPlayer;
import forge.gui.GuiBase;
import forge.model.FModel;
import forge.player.GamePlayerUtil;
import forge.util.MyRandom;
import forge.util.ThreadUtil;

/**
 * Plays one game where seat 1 follows a scripted list of JSON moves and seat 2 is Forge's AI.
 *
 * Usage: ScriptedGame <deckDir> <deck1.dck> <deck2.dck> <seed> <scenario.state> <moves.jsonl|-> <out.jsonl>
 *   scenario.state  Forge GameState text (the puzzle format): exact hands/libraries/turn to start from,
 *                   applied after mulligans, so the demo is the same every run.
 *   moves.jsonl     one JSON move per line ("-" = read from stdin)
 *   out.jsonl       our JSON output, one object per line
 * Run with working directory = engine/forge/forge-gui.
 */
public class ScriptedGame {

    public static void main(String[] args) throws Exception {
        if (args.length != 7) {
            System.err.println("Usage: ScriptedGame <deckDir> <deck1.dck> <deck2.dck> <seed> <scenario.state> <moves.jsonl|-> <out.jsonl>");
            System.exit(2);
        }
        String deckDir = args[0];
        long seed = Long.parseLong(args[3]);
        List<String> scenario = Files.readAllLines(Path.of(args[4])).stream()
                .filter(line -> !line.trim().startsWith("#")).toList();   // our comments, not Forge's

        System.setProperty("java.awt.headless", "true");
        GuiBase.setInterface(new GuiDesktop());
        FModel.initialize(null, LiveGame::pinForgePrefs);   // 0.3.3: see LiveGame.pinForgePrefs
        MyRandom.setRandom(new Random(seed));

        try (PrintWriter out = new PrintWriter(new FileWriter(args[6]))) {
            List<JsonObject> script = readMoves(args[5], out);

            // Seat 1: our scripted controller. Seat 2: normal Forge AI.
            ScriptedLobbyPlayer us = new ScriptedLobbyPlayer("Bridge", script, out);
            List<RegisteredPlayer> players = new ArrayList<>();
            players.add(new RegisteredPlayer(loadDeck(deckDir, args[1])).setPlayer(us));
            players.add(new RegisteredPlayer(loadDeck(deckDir, args[2]))
                    .setPlayer(GamePlayerUtil.createAiPlayer("Opponent AI", 1)));

            GameRules rules = new GameRules(GameType.Constructed);
            rules.setAppliedVariants(EnumSet.of(GameType.Constructed));
            Match match = new Match(rules, players, "mtg-ar scripted game");
            Game game = match.createGame();
            game.setNoGUIUser();

            // After mulligans, replace hands/libraries/turn with our fixed scenario (how Forge puzzles start).
            GameState state = new GameState();
            state.parse(scenario);
            // Run the game on one of Forge's "Game" threads, like the real app does. GameState only
            // applies itself synchronously when called from such a thread (from main it would race the game).
            CompletableFuture<Void> done = new CompletableFuture<>();
            ThreadUtil.invokeInGameThread(() -> {
                try {
                    match.startGame(game, () -> {
                        state.applyToGame(game);
                        us.controller.emit(new StartJson("start", GameJson.state(game)));
                    });
                    done.complete(null);
                } catch (Throwable t) {
                    done.completeExceptionally(t);
                }
            });
            done.get();   // wait for the game to finish

            // If our demo stopped the game, nobody really won, so only report a winner for a real ending.
            if (!us.controller.isFinished()) {
                out.println(GameJson.GSON.toJson(new EndJson("gameOver",
                        game.getOutcome().isDraw() ? null : game.getOutcome().getWinningLobbyPlayer().getName(),
                        game.getOutcome().isDraw())));
            }
        }
        System.out.println("Bridge: scripted game finished. JSON written to " + args[6]);
        System.exit(0);
    }

    record StartJson(String type, GameJson.StateJson state) {}

    record EndJson(String type, String winner, boolean draw) {}

    record ErrorJson(String type, String error, String line) {}

    /** One JSON object per line. Blank lines and lines starting with # are skipped; bad JSON -> error line. */
    static List<JsonObject> readMoves(String file, PrintWriter out) throws Exception {
        List<JsonObject> moves = new ArrayList<>();
        try (BufferedReader in = "-".equals(file)
                ? new BufferedReader(new InputStreamReader(System.in))
                : new BufferedReader(new FileReader(file))) {
            String line;
            while ((line = in.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                try {
                    moves.add(JsonParser.parseString(line).getAsJsonObject());
                } catch (RuntimeException e) {
                    out.println(GameJson.GSON.toJson(new ErrorJson("error", "bad JSON move", line)));
                }
            }
        }
        return moves;
    }

    static Deck loadDeck(String deckDir, String deckFile) {
        Deck deck = DeckSerializer.fromFile(new File(deckDir, deckFile));
        if (deck == null) throw new IllegalArgumentException("Could not load deck " + deckFile);
        return deck;
    }

    /** A lobby (pre-game) player whose in-game player is driven by ScriptedController. */
    static class ScriptedLobbyPlayer extends LobbyPlayerAi {
        private final List<JsonObject> script;
        private final PrintWriter out;
        ScriptedController controller;

        ScriptedLobbyPlayer(String name, List<JsonObject> script, PrintWriter out) {
            super(name, null);
            setAiProfile("Default");   // the AI fallback needs a profile
            this.script = script;
            this.out = out;
        }

        @Override
        public Player createIngamePlayer(Game game, int id) {
            Player player = new Player(getName(), game, id);
            controller = new ScriptedController(game, player, this, script, out);
            player.setFirstController(controller);
            game.subscribeToEvents(controller);   // so it hears "combat ended"
            return player;
        }
    }
}
