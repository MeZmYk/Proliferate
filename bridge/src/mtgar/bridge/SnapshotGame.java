// mtg-ar bridge: runs one Forge AI-vs-AI game and writes JSON snapshots of the game state.
// Copyright (C) 2026 Tyler Domingue. Licensed under GPL-3.0-or-later (see bridge/LICENSE),
// because it links against Forge, which is GPL-3.0.
package mtgar.bridge;

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Random;

import com.google.common.eventbus.Subscribe;
import com.google.gson.Gson;

import forge.GuiDesktop;
import forge.deck.Deck;
import forge.deck.io.DeckSerializer;
import forge.game.Game;
import forge.game.GameOutcome;
import forge.game.GameRules;
import forge.game.GameType;
import forge.game.Match;
import forge.game.event.GameEventTurnBegan;
import forge.game.player.RegisteredPlayer;
import forge.gui.GuiBase;
import forge.model.FModel;
import forge.player.GamePlayerUtil;
import forge.util.MyRandom;

/**
 * Usage: SnapshotGame <deckDir> <deck1.dck> <deck2.dck> <seed> <outFile.jsonl>
 *
 * Writes one JSON object per line to outFile:
 *   - a "turnStart" snapshot at the start of every turn
 *   - a final "gameOver" object with the winner
 *
 * Must run with the working directory = engine/forge/forge-gui (Forge finds res/ from there).
 */
public class SnapshotGame {

    record TurnStartJson(String type, int turn, String phase, String activePlayer,
                         List<GameJson.PlayerJson> players) {}

    record GameOverJson(String type, String winner, boolean draw, int turns,
                        List<GameJson.PlayerJson> players) {}

    private static final Gson GSON = GameJson.GSON;

    public static void main(String[] args) throws Exception {
        if (args.length != 5) {
            System.err.println("Usage: SnapshotGame <deckDir> <deck1.dck> <deck2.dck> <seed> <outFile.jsonl>");
            System.exit(2);
        }
        String deckDir = args[0];
        String deck1 = args[1];
        String deck2 = args[2];
        long seed = Long.parseLong(args[3]);
        String outFile = args[4];

        // 1. Start Forge without a window, and load the card database (same as SimulateMatch).
        System.setProperty("java.awt.headless", "true");
        GuiBase.setInterface(new GuiDesktop());
        FModel.initialize(null, LiveGame::pinForgePrefs);   // 0.3.3: see LiveGame.pinForgePrefs
        MyRandom.setRandom(new Random(seed)); // fixed seed = same shuffle every run

        // 2. Two AI players, each with a deck.
        List<RegisteredPlayer> players = new ArrayList<>();
        players.add(aiPlayer(deckDir, deck1, 0));
        players.add(aiPlayer(deckDir, deck2, 1));

        // 3. Normal constructed rules, one game.
        GameRules rules = new GameRules(GameType.Constructed);
        rules.setAppliedVariants(EnumSet.of(GameType.Constructed));
        Match match = new Match(rules, players, "mtg-ar bridge");
        Game game = match.createGame();
        game.setNoGUIUser();

        try (PrintWriter out = new PrintWriter(new FileWriter(outFile))) {
            // 4. Ask Forge to tell us about game events. We only care about "a new turn began".
            game.subscribeToEvents(new TurnListener(game, out));

            // 5. Play the whole game. This call returns when the game is over.
            match.startGame(game);

            // 6. Write the result.
            GameOutcome outcome = game.getOutcome();
            String winner = outcome.isDraw() ? null : outcome.getWinningLobbyPlayer().getName();
            out.println(GSON.toJson(new GameOverJson("gameOver", winner, outcome.isDraw(),
                    game.getPhaseHandler().getTurn(), GameJson.players(game))));
            System.out.println("Bridge: game over, winner = " + winner + ". JSON written to " + outFile);
        }
        System.exit(0); // Forge leaves background threads running
    }

    /** Forge calls onTurnBegan() (via its event bus) every time a turn starts. */
    public static class TurnListener {
        private final Game game;
        private final PrintWriter out;

        TurnListener(Game game, PrintWriter out) {
            this.game = game;
            this.out = out;
        }

        @Subscribe
        public void onTurnBegan(GameEventTurnBegan event) {
            String phase = String.valueOf(game.getPhaseHandler().getPhase());
            out.println(GSON.toJson(new TurnStartJson("turnStart", event.turnNumber(), phase,
                    event.turnOwner().getName(), GameJson.players(game))));
            out.flush();
        }
    }

    static RegisteredPlayer aiPlayer(String deckDir, String deckFile, int index) {
        Deck deck = DeckSerializer.fromFile(new File(deckDir, deckFile));
        if (deck == null) {
            throw new IllegalArgumentException("Could not load deck " + deckFile + " from " + deckDir);
        }
        RegisteredPlayer rp = new RegisteredPlayer(deck);
        rp.setPlayer(GamePlayerUtil.createAiPlayer("Ai(" + (index + 1) + ")-" + deck.getName(), index));
        return rp;
    }
}
