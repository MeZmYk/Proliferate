// Proliferate import audit (0.2.4). GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonObject;

/**
 * Import audit: replay one bucket's scenario and print every question "You" got and the answer sent (MechanicsQaTests.dump).
 * Args: STATE (in bridge/scenarios) then intents in ScriptPolicy JSON (single quotes allowed). Commander game vs Forge's AI.
 * Run: cwd engine/forge/forge-run, java -cp "bridge/build-importaudit;forge jar" mtgar.bridge.ImportAuditProbe importaudit-x.state "{'kind':'priority','pick':'...'}"
 */
public final class ImportAuditProbe {
    private ImportAuditProbe() {}

    public static void main(String[] args) throws Exception {
        LiveTests.bridge = CardSweep.root().resolve("bridge");
        if (System.getProperty("proliferate.online") == null) System.setProperty("proliferate.online", "on");
        LiveGame.initForge();
        List<String> intents = new ArrayList<>(List.of(args).subList(1, args.length));
        MechanicsQaTests.Recorder you = MechanicsQaTests.rec(intents.toArray(new String[0]));
        JsonObject r = ImportAuditCommanders.play(args[0], null, you, 90);
        MechanicsQaTests.dump("You", you);
        int errors = 0;
        synchronized (you.received()) { for (JsonObject m : you.received()) if ("error".equals(ScriptPolicy.str(m, "type"))) errors++; }
        System.out.println("RESULT " + r + "\nERRORS " + errors + " intents left " + you.intentsLeft());
        System.exit(0);
    }
}
