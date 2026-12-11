// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import com.google.gson.JsonObject;

/** A test player that picks random LEGAL options (from the list Forge offered) - finds hangs and crashes. */
public class RandomPolicy extends ScriptPolicy {
    private final Random random;

    public RandomPolicy(long seed) {
        super(List.of());
        random = new Random(seed);
    }

    @Override
    protected JsonObject decide(JsonObject d) {
        if (decisionsAnswered > 4000) {   // safety net
            JsonObject r = new JsonObject();
            r.addProperty("concede", true);
            return r;
        }
        String kind = str(d, "kind");
        if (kind.equals("assignDamage")) {   // press one of the buttons (Auto, or Skip if offered)
            List<Integer> buttons = new ArrayList<>();
            for (int i = 0; i < d.getAsJsonArray("options").size(); i++) {
                if (d.getAsJsonArray("options").get(i).getAsJsonObject().has("button")) buttons.add(i);
            }
            return choose(d, List.of(buttons.get(random.nextInt(buttons.size()))));
        }
        if (kind.equals("number") && openEnded(d)) {   // e.g. X: a small random number
            int min = d.get("min").getAsInt();
            JsonObject r = new JsonObject();
            r.addProperty("seq", d.get("seq").getAsInt());
            r.addProperty("number", min + random.nextInt((int) Math.min(5L, (long) d.get("max").getAsInt() - min + 1)));
            return r;
        }
        JsonObject special = specialDefault(d);   // divide, text: a valid default
        if (special != null) return special;
        var options = d.getAsJsonArray("options");
        int n = options.size();
        List<Integer> ids = new ArrayList<>();
        for (int i = 0; i < n; i++) ids.add(i);
        Collections.shuffle(ids, random);
        if (d.has("ordered") && d.get("min").getAsInt() == n) return choose(d, ids);
        // Mostly avoid "Cancel"/"Mulligan" so the game moves forward (but sometimes press them: that must work too).
        if (random.nextInt(10) > 0) {
            ids.removeIf(i -> {
                String label = str(options.get(i).getAsJsonObject(), "label");
                return label.equals("Cancel") || label.equals("Mulligan");
            });
        }
        int min = d.get("min").getAsInt();
        int max = Math.min(d.get("max").getAsInt(), ids.size());
        if (max < min) return choose(d, defaultIds(min));
        int k = min + random.nextInt(max - min + 1);
        return choose(d, ids.subList(0, k));
    }

    private static List<Integer> defaultIds(int min) {
        List<Integer> l = new ArrayList<>();
        for (int i = 0; i < min; i++) l.add(i);
        return l;
    }
}
