// mtg-ar bridge tests. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;

/**
 * 0.3.3 measurement (channel review: "count the questions per round, 0.3.2 against now"): four-player Commander games,
 * fixed seeds, our seat on Mutant Menace with default smart stops playing a land each turn and otherwise passing (its
 * mana stays open), three AI precons. Prints the
 * questions our seat got. Debug probe, only when named (stopCount).
 */
final class StopCount {
    private StopCount() {}

    static void stopCount() throws Exception {
        int games = Integer.parseInt(System.getenv().getOrDefault("STOPCOUNT_GAMES", "4"));
        int maxTurns = Integer.parseInt(System.getenv().getOrDefault("STOPCOUNT_TURNS", "32"));
        List<String> precons = LiveGame.preconNames();
        String mm = null;
        for (String n : precons) if (n.startsWith("Mutant Menace")) mm = n;
        int totalPriority = 0, totalDecisions = 0, totalTurns = 0;
        for (int g = 0; g < games; g++) {
            java.util.Random rnd = new java.util.Random(9100 + g);
            List<String> decks = new ArrayList<>(List.of(mm));
            while (decks.size() < 4) { String d = precons.get(rnd.nextInt(precons.size())); if (!decks.contains(d)) decks.add(d); }
            // plays a land each turn and keeps its mana open (instants and abilities in hand count): the case where the
            // new stops (threats, after blocks, answers to the top item) can ask the most
            String[] lands = new String[40];
            java.util.Arrays.fill(lands, "{'kind':'priority','pick':'Play','if':{'phase':'MAIN1'}}");
            MechanicsQaTests.Recorder you = CastableTests.smart(lands);
            List<LiveGame.Seat> seats = new ArrayList<>();
            String[] names = { "You", "P2", "P3", "P4" };
            for (int i = 0; i < 4; i++) seats.add(new LiveGame.Seat(names[i], decks.get(i), i == 0 ? LiveTests.connect(you) : null));
            JsonObject r = LiveGame.play(LiveTests.decksDir(), seats, 9100 + g, null, forge.game.GameType.Commander, maxTurns, 0);
            int prio = 0, dec = 0;
            synchronized (you.received()) {
                for (JsonObject m : you.received()) {
                    if (!"decision".equals(ScriptPolicy.str(m, "type"))) continue;
                    dec++;
                    if ("priority".equals(ScriptPolicy.str(m, "kind"))) prio++;
                }
            }
            int turns = r.has("turns") ? r.get("turns").getAsInt() : 0;
            totalPriority += prio; totalDecisions += dec; totalTurns += turns;
            System.out.println("  STOPCOUNT game " + g + " decks=" + decks + " turns=" + turns + " priorityQuestions=" + prio + " allQuestions=" + dec);
        }
        double rounds = totalTurns / 4.0;
        System.out.printf("  STOPCOUNT TOTAL turns=%d rounds=%.1f priority=%d (%.2f per round) all=%d (%.2f per round)%n",
                totalTurns, rounds, totalPriority, totalPriority / rounds, totalDecisions, totalDecisions / rounds);
    }
}
