// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * JSON lines over stdin/stdout: one JSON object per line in each direction.
 * Forge prints lots of log text to stdout, so we grab the real stdout for our protocol
 * and point System.out at stderr, keeping the protocol stream clean.
 */
public class StdioChannel implements Channel {
    private final PrintStream out;
    private final BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));

    public StdioChannel() {
        out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        System.setOut(System.err);   // Forge's chatter goes to stderr from now on
    }

    @Override
    public synchronized void send(JsonObject message) {
        out.println(message.toString());
        out.flush();
    }

    @Override
    public JsonObject receive() {
        try {
            String line;
            while ((line = in.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                try {
                    return JsonParser.parseString(line).getAsJsonObject();
                } catch (RuntimeException e) {
                    JsonObject err = new JsonObject();
                    err.addProperty("type", "error");
                    err.addProperty("error", "not a JSON object: " + line);
                    send(err);
                }
            }
        } catch (IOException e) {
            // fall through: treat as disconnected
        }
        return null;
    }
}
