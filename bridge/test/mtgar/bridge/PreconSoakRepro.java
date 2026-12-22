// mtg-ar bridge tests (audit 0.2.4 precon soak). GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import forge.deck.Deck;
import forge.game.GameType;

/**
 * Audit 0.2.4 precon soak: fixed boards (Forge GameState scenarios) that replay the soak's failure buckets exactly, one game
 * thread at a time. Each scenario names the option to choose at the first priority and a script of payment answers
 * ("auto", "cancel", "click:<land name>"); every decision, the option's affordable / reason / maybe, each payment's prompt and
 * canPay, and whether the spell or ability reached the stack are written as one JSON line per scenario.
 *
 *   java -cp ... mtgar.bridge.PreconSoakRepro <outFile> <scenarioDir>      (run from engine/forge/forge-run)
 *
 * A scenario file is a .state file whose header comments carry:  # choose: <option label prefix>   # pay: auto,click:Island,...
 */
public class PreconSoakRepro {

    public static void main(String[] args) throws Exception {
        Path out = Path.of(args[0]);
        LiveGame.initForge();
        BoardNames.watchToTheEnd();   // 0.3.3: a card Forge doesn't know makes a board worthless: said at the end
        List<String> lines = new ArrayList<>();
        try (var s = Files.list(Path.of(args[1]))) {
            for (Path p : (Iterable<Path>) s.sorted()::iterator) {
                if (!p.toString().endsWith(".state")) continue;
                JsonObject r;
                try {
                    r = run(p);
                } catch (Throwable t) {
                    r = new JsonObject();
                    r.addProperty("scenario", p.getFileName().toString());
                    r.addProperty("exception", PreconSoakPlayer.stack(t));
                }
                System.out.println(r);
                lines.add(r.toString());
            }
        }
        Files.write(out, lines);
        System.exit(0);
    }

    static JsonObject run(Path file) throws Exception {
        List<String> scen = Files.readAllLines(file);
        String chooseLabel = header(scen, "choose");
        String target = header(scen, "target");
        Deque<String> pay = new java.util.ArrayDeque<>(List.of(header(scen, "pay").split("\\s*,\\s*")));
        JsonObject rec = new JsonObject();
        rec.addProperty("scenario", file.getFileName().toString());
        JsonArray steps = new JsonArray();
        rec.add("steps", steps);
        boolean[] acted = { false }, done = { false };
        ScriptPolicy policy = new ScriptPolicy(List.of()) {
            @Override
            protected JsonObject decide(JsonObject d) {
                String kind = str(d, "kind");
                JsonObject step = new JsonObject();
                step.addProperty("kind", kind);
                step.addProperty("prompt", PreconSoakPlayer.cut(str(d, "prompt"), 200));
                steps.add(step);
                if (done[0] || steps.size() > 40) { JsonObject c = new JsonObject(); c.addProperty("concede", true); return c; }
                switch (kind) {
                    case "priority" -> {
                        if (!acted[0]) {
                            for (JsonElement e : d.getAsJsonArray("options")) {
                                JsonObject o = e.getAsJsonObject();
                                if (!str(o, "label").startsWith(chooseLabel)) continue;
                                JsonObject seen = new JsonObject();
                                for (String k : List.of("label", "affordable", "reason", "maybe", "cost")) if (o.has(k)) seen.add(k, o.get(k));
                                rec.add("option", seen);
                                rec.add("handCantCast", cantCast(d, o));
                                acted[0] = true;
                                step.addProperty("chose", str(o, "label"));
                                return choose(d, List.of(o.get("id").getAsInt()));
                            }
                            rec.addProperty("optionMissing", chooseLabel);
                        }
                        // the action is over (on the stack, resolved, or taken back): record the board and stop
                        done[0] = true;
                        rec.add("after", PreconSoakPlayer.player(d.getAsJsonObject("state"), "You"));
                        rec.add("stackAfter", d.getAsJsonObject("state").get("stack"));
                        JsonObject c = new JsonObject();
                        c.addProperty("concede", true);
                        return c;
                    }
                    case "payMana" -> {
                        step.addProperty("canPay", !d.has("canPay") || d.get("canPay").getAsBoolean());
                        if (d.has("plannedTaps")) step.add("plannedTaps", d.get("plannedTaps"));
                        String a = pay.isEmpty() ? "cancel" : pay.poll();
                        step.addProperty("answer", a);
                        if (a.startsWith("click:")) {
                            for (JsonElement e : d.getAsJsonArray("options")) {
                                JsonObject o = e.getAsJsonObject();
                                if (str(o, "label").startsWith(a.substring(6) + " (")) return choose(d, List.of(o.get("id").getAsInt()));
                            }
                            step.addProperty("clickMissing", a);
                        }
                        String b = a.equals("auto") ? "ok" : "cancel";
                        for (JsonElement e : d.getAsJsonArray("options")) {
                            JsonObject o = e.getAsJsonObject();
                            if (b.equals(str(o, "button"))) return choose(d, List.of(o.get("id").getAsInt()));
                        }
                        return choose(d, List.of(0));
                    }
                    case "target" -> {
                        for (JsonElement e : d.getAsJsonArray("options")) {
                            JsonObject o = e.getAsJsonObject();
                            if (!o.has("button") && (target.isEmpty() || str(o, "label").startsWith(target))) return choose(d, List.of(o.get("id").getAsInt()));
                        }
                        return super.decide(d);
                    }
                    case "number" -> {
                        JsonObject r = new JsonObject();
                        r.addProperty("seq", d.get("seq").getAsInt());
                        if (openEnded(d)) { r.addProperty("number", 0); return r; }
                        return choose(d, List.of(d.getAsJsonArray("options").get(0).getAsJsonObject().get("id").getAsInt()));
                    }
                    case "chooseAbility" -> {
                        String want = header(scen, "ability");
                        for (JsonElement e : d.getAsJsonArray("options")) {
                            JsonObject o = e.getAsJsonObject();
                            if (!want.isEmpty() && str(o, "label").contains(want)) return choose(d, List.of(o.get("id").getAsInt()));
                        }
                        return choose(d, List.of(0));
                    }
                    default -> { return super.decide(d); }
                }
            }
        };
        QueueChannel[] pair = QueueChannel.pair();
        Thread ct = new Thread(() -> {
            JsonObject msg;
            while ((msg = pair[1].receive()) != null) {
                JsonObject reply = policy.onMessage(msg);
                if (reply != null) pair[1].send(reply);
                if ("gameOver".equals(ScriptPolicy.str(msg, "type"))) break;
            }
        }, "repro-client");
        ct.setDaemon(true);
        ct.start();
        Deck me = forge.deck.io.DeckSerializer.fromFile(LiveGame.precon("Mutant Menace"));
        Deck opp = forge.deck.io.DeckSerializer.fromFile(LiveGame.precon("The Fantastic Four"));
        List<LiveGame.Seat> seats = List.of(new LiveGame.Seat("You", me.getName(), pair[0], me), new LiveGame.Seat("Opponent", opp.getName(), null, opp));
        LiveGame.play(null, seats, 7, scen, GameType.Commander, 3, 120);
        return rec;
    }

    static JsonElement cantCast(JsonObject d, JsonObject option) {
        int id = PreconSoakPlayer.cardId(option);
        JsonObject you = PreconSoakPlayer.player(d.getAsJsonObject("state"), "You");
        if (you == null) return null;
        for (String z : List.of("hand", "command")) if (you.has(z)) for (JsonElement e : you.getAsJsonArray(z)) {
            JsonObject c = e.getAsJsonObject();
            if (c.get("id").getAsInt() == id && c.has("cantCast")) return c.get("cantCast");
        }
        return null;
    }

    static String header(List<String> scen, String key) {
        for (String l : scen) if (l.startsWith("# " + key + ":")) return l.substring(key.length() + 3).trim();
        return "";
    }
}
