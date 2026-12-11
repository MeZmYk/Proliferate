// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * A tiny command-line client for the bridge's WebSocket server (a stand-in for the Quest app).
 *
 *   Client --url ws://localhost:7777/ [--seat 1] [--script moves.jsonl] [--interactive true]
 *
 * --script      plays the intents in the file (see ScriptPolicy for the format), defaults otherwise.
 * --interactive shows each decision and lets you type the option number(s), e.g. "2" or "0,3",
 *               "c" to concede, or just Enter for the default answer.
 * --token       rejoin a seat after a disconnect (the token is printed when you first join).
 * If the connection drops, the client tries to rejoin automatically for about a minute.
 * Prints one short line per message; exit code 0 when the game ended normally.
 */
public class Client {
    public static void main(String[] args) throws Exception {
        Map<String, String> opt = new HashMap<>();
        for (int i = 0; i + 1 < args.length; i += 2) opt.put(args[i].replaceFirst("^--", ""), args[i + 1]);
        String url = opt.getOrDefault("url", "ws://localhost:7777/");
        Integer seat = opt.containsKey("seat") ? Integer.valueOf(opt.get("seat")) : null;
        boolean interactive = Boolean.parseBoolean(opt.getOrDefault("interactive", "false"));

        List<JsonObject> intents = new ArrayList<>();
        if (opt.containsKey("script")) {
            for (String line : Files.readAllLines(Path.of(opt.get("script")))) {
                if (!line.isBlank() && !line.trim().startsWith("#")) intents.add(JsonParser.parseString(line).getAsJsonObject());
            }
        }
        ScriptPolicy policy = new ScriptPolicy(intents);
        BufferedReader keyboard = new BufferedReader(new InputStreamReader(System.in));

        System.out.println("Connecting to " + url + " ...");
        String token = opt.get("token");
        WebSocketClientChannel channel = new WebSocketClientChannel(url, seat, token);
        JsonObject msg;
        boolean finished = false;
        while (true) {
            msg = channel.receive();
            if (msg == null) {   // connection lost: try to rejoin our seat with the token
                if (token == null) break;
                channel = rejoin(url, token);
                if (channel == null) break;
                continue;
            }
            if ("welcome".equals(ScriptPolicy.str(msg, "type"))) token = ScriptPolicy.str(msg, "token");
            JsonObject reply = policy.onMessage(msg);   // what the script/defaults would answer
            String type = ScriptPolicy.str(msg, "type");
            switch (type) {
                case "welcome" -> System.out.println((msg.has("rejoined") ? "Rejoined" : "Joined") + " as seat " + msg.get("seat")
                        + " (" + ScriptPolicy.str(msg, "name") + "); rejoin token: " + ScriptPolicy.str(msg, "token"));
                case "update" -> printLog(msg);
                case "decision" -> {
                    printLog(msg);
                    if (interactive) {
                        printBoard(msg);
                        reply = askKeyboard(msg, reply, keyboard);
                    } else {
                        System.out.println("  [" + ScriptPolicy.str(msg, "kind") + "] " + oneLine(ScriptPolicy.str(msg, "prompt"))
                                + " -> " + describe(msg, reply));
                    }
                }
                case "gameOver" -> {
                    System.out.println("GAME OVER: winner=" + ScriptPolicy.str(msg, "winner") + " turns=" + msg.get("turns"));
                    finished = true;
                }
                default -> System.out.println("  (" + type + ") " + msg);
            }
            if (reply != null) channel.send(reply);
            if (finished) break;
        }
        channel.close();
        System.exit(finished ? 0 : 1);
    }

    /** Try to reconnect every 2 seconds for about a minute. Returns null if the bridge stays unreachable. */
    private static WebSocketClientChannel rejoin(String url, String token) throws InterruptedException {
        for (int i = 0; i < 30; i++) {
            System.out.println("Connection lost, rejoining ...");
            try {
                return new WebSocketClientChannel(url, null, token);
            } catch (RuntimeException e) {
                Thread.sleep(2000);
            }
        }
        return null;
    }

    private static JsonObject askKeyboard(JsonObject d, JsonObject suggested, BufferedReader keyboard) throws Exception {
        JsonArray options = d.getAsJsonArray("options");
        System.out.println(">> " + ScriptPolicy.str(d, "prompt") + "   (choose " + d.get("min") + " to " + d.get("max") + ")");
        for (JsonElement e : options) {
            JsonObject o = e.getAsJsonObject();
            System.out.println("   " + o.get("id") + ": " + ScriptPolicy.str(o, "label"));
        }
        System.out.print("   your choice [Enter = " + describe(d, suggested) + "]: ");
        String line = keyboard.readLine();
        if (line == null || line.isBlank()) return suggested;
        JsonObject r = new JsonObject();
        if (line.trim().equalsIgnoreCase("c")) {
            r.addProperty("concede", true);
            return r;
        }
        JsonArray ids = new JsonArray();
        for (String part : line.split("[ ,]+")) if (!part.isBlank()) ids.add(Integer.parseInt(part.trim()));
        r.addProperty("seq", d.get("seq").getAsInt());
        r.add("choose", ids);
        return r;   // if it's not allowed, the bridge answers with an "error" and asks again
    }

    private static String describe(JsonObject d, JsonObject reply) {
        if (reply == null) return "?";
        if (reply.has("concede")) return "concede";
        List<String> labels = new ArrayList<>();
        for (JsonElement id : reply.getAsJsonArray("choose")) {
            labels.add(ScriptPolicy.str(d.getAsJsonArray("options").get(id.getAsInt()).getAsJsonObject(), "label"));
        }
        return labels.isEmpty() ? "(none)" : String.join(" + ", labels);
    }

    private static void printLog(JsonObject msg) {
        if (!msg.has("log")) return;
        for (JsonElement e : msg.getAsJsonArray("log")) System.out.println("  log: " + e.getAsString());
    }

    private static void printBoard(JsonObject d) {
        JsonObject s = d.getAsJsonObject("state");
        System.out.println("---- turn " + s.get("turn") + ", " + ScriptPolicy.str(s, "phase") + ", active: " + ScriptPolicy.str(s, "activePlayer"));
        for (JsonElement pe : s.getAsJsonArray("players")) {
            JsonObject p = pe.getAsJsonObject();
            System.out.println("  " + ScriptPolicy.str(p, "name") + ": life " + p.get("life") + ", hand " + p.get("handSize")
                    + ", library " + p.get("librarySize"));
            System.out.println("    battlefield: " + names(p.getAsJsonArray("battlefield")));
            if (p.has("hand")) System.out.println("    hand: " + names(p.getAsJsonArray("hand")));
        }
        if (!s.getAsJsonArray("stack").isEmpty()) System.out.println("  stack: " + s.getAsJsonArray("stack"));
    }

    private static String names(JsonArray cards) {
        List<String> out = new ArrayList<>();
        for (JsonElement e : cards) {
            JsonObject c = e.getAsJsonObject();
            String n = ScriptPolicy.str(c, "name");
            if (c.has("power")) n += " " + c.get("power") + "/" + c.get("toughness");
            if (c.has("tapped") && c.get("tapped").getAsBoolean()) n += " (tapped)";
            out.add(n);
        }
        return String.join(", ", out);
    }

    private static String oneLine(String s) {
        s = s.replace('\n', ' ');
        return s.length() > 70 ? s.substring(0, 70) + "..." : s;
    }
}
