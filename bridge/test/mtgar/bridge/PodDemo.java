// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Demo: one real 4-player Commander game. Seat 1 "You" (Mutant Menace) plays through the bridge with
 * GreedyPolicy; seats 2-4 are Forge's AI with The Fantastic Four, Science! and Avengers Assemble.
 * Writes bridge/out/pod-demo-summary.md (short, readable) and bridge/out/pod-demo-log.txt (full game log).
 *
 * Run (working directory engine/forge/forge-gui): PodDemo <bridge dir> [seed] [maxTurns]
 */
public class PodDemo {
    public static void main(String[] args) throws Exception {
        Path bridge = Path.of(args[0]);
        long seed = args.length > 1 ? Long.parseLong(args[1]) : 7;
        int maxTurns = args.length > 2 ? Integer.parseInt(args[2]) : 120;
        LiveGame.initForge();
        LiveTests.bridge = bridge;

        GreedyPolicy you = new GreedyPolicy("You");
        List<LiveGame.Seat> seats = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            seats.add(new LiveGame.Seat(LiveTests.POD_NAMES.get(i), LiveTests.POD_DECKS.get(i), i == 0 ? LiveTests.connect(you) : null));
        }
        long start = System.currentTimeMillis();
        JsonObject result = LiveGame.play(LiveTests.decksDir(), seats, seed, null, forge.game.GameType.Commander, maxTurns);
        Thread.sleep(300);
        double seconds = (System.currentTimeMillis() - start) / 1000.0;

        // Walk everything seat 1 received: the public game log, eliminations, and the last state.
        List<String> log = new ArrayList<>();
        Map<String, String> howOut = new LinkedHashMap<>();
        Map<String, Integer> casts = new LinkedHashMap<>();
        List<String> commanderCasts = new ArrayList<>();
        JsonObject last = null;
        List<String> commanderNames = new ArrayList<>();
        synchronized (you.received()) {
            for (JsonObject m : you.received()) {
                if (m.has("state")) {
                    last = m.getAsJsonObject("state");
                    if (commanderNames.isEmpty()) {
                        for (JsonElement p : last.getAsJsonArray("players")) {
                            if (p.getAsJsonObject().has("commanders")) {
                                for (JsonElement c : p.getAsJsonObject().getAsJsonArray("commanders")) {
                                    commanderNames.add(ScriptPolicy.str(c.getAsJsonObject(), "name"));
                                }
                            }
                        }
                    }
                }
                if (m.has("log")) {
                    for (JsonElement e : m.getAsJsonArray("log")) {
                        String line = e.getAsString();
                        log.add(line);
                        java.util.regex.Matcher cast = java.util.regex.Pattern.compile("^Add To Stack: (.+?) cast (.+)$").matcher(line);
                        if (cast.find()) {
                            casts.merge(cast.group(1), 1, Integer::sum);
                            if (commanderNames.contains(cast.group(2).trim())) {
                                commanderCasts.add("turn " + last.get("turn") + ": " + cast.group(1) + " cast " + cast.group(2).trim());
                            }
                        }
                    }
                }
                if ("PlayerEliminated".equals(ScriptPolicy.str(m, "event"))) {
                    String who = ScriptPolicy.str(m, "player");
                    List<String> hits = new ArrayList<>();   // the last damage/life lines about that player
                    for (int i = log.size() - 1; i >= 0 && hits.size() < 4; i--) {
                        String l = log.get(i);
                        if (l.contains(who) && (l.startsWith("Damage:") || l.startsWith("Life:"))) hits.add(0, l);
                    }
                    howOut.put(who, "turn " + m.getAsJsonObject("state").get("turn") + ", " + ScriptPolicy.str(m, "reason")
                            + (hits.isEmpty() ? "" : " - last hits: " + String.join(" | ", hits)));
                }
            }
        }

        StringBuilder sb = new StringBuilder();
        sb.append("# 4-player Commander demo (seed ").append(seed).append(")\n\n");
        sb.append("Seats: You = Mutant Menace (bridge, simple aggressive script), Alice = The Fantastic Four (Forge AI), ")
          .append("Bob = Science! (Forge AI), Carol = Avengers Assemble (Forge AI). 40 life, free-for-all.\n\n");
        String winner = result.get("winner").isJsonNull() ? null : result.get("winner").getAsString();
        sb.append("- Result: ").append(winner != null ? "**" + winner + " won**" : "no winner (turn cap " + maxTurns + " reached; survivors "
                + result.get("survivors") + ")").append(" after ").append(result.get("turns")).append(" turns (")
          .append(String.format("%.0f", seconds)).append(" s).\n");
        sb.append("- Eliminations, in order:\n");
        if (howOut.isEmpty()) sb.append("  - none\n");
        for (Map.Entry<String, String> e : howOut.entrySet()) sb.append("  - ").append(e.getKey()).append(": ").append(e.getValue()).append("\n");
        sb.append("- Commanders cast: ").append(commanderCasts.isEmpty() ? "none" : String.join("; ", commanderCasts)).append("\n");
        sb.append("- Spells cast per player: ").append(casts).append("\n");
        if (last != null) {
            sb.append("- Final table:\n");
            for (JsonElement e : last.getAsJsonArray("players")) {
                JsonObject p = e.getAsJsonObject();
                List<String> cd = new ArrayList<>();
                for (JsonElement d : p.getAsJsonArray("commanderDamage")) {
                    cd.add(ScriptPolicy.str(d.getAsJsonObject(), "commander") + " " + d.getAsJsonObject().get("damage"));
                }
                sb.append("  - ").append(ScriptPolicy.str(p, "name")).append(": life ").append(p.get("life"))
                  .append(p.has("eliminated") ? " (out: " + ScriptPolicy.str(p, "lostBecause") + ")" : "")
                  .append(", permanents ").append(p.getAsJsonArray("battlefield").size())
                  .append(", commander damage taken: ").append(cd.isEmpty() ? "none" : String.join(", ", cd)).append("\n");
            }
        }
        sb.append("- Bridge decisions answered by seat 1: ").append(you.decisionsAnswered).append("\n");
        int auto = 0;
        synchronized (you.received()) {
            for (JsonObject m : you.received()) if ("autoDecided".equals(ScriptPolicy.str(m, "type"))) auto++;
        }
        sb.append("- autoDecided notes: ").append(auto).append("\n\nFull public game log: bridge/out/pod-demo-log.txt\n");
        Files.writeString(bridge.resolve("out/pod-demo-summary.md"), sb);
        Files.writeString(bridge.resolve("out/pod-demo-log.txt"), String.join("\n", log) + "\n");
        System.out.println(sb);
        System.exit(0);
    }
}
