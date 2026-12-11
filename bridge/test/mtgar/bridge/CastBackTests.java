// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.LiveTests.check;
import static mtgar.bridge.LiveTests.game;
import static mtgar.bridge.LiveTests.policy;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * R18 undo (owner: "Can't cancel... I just want to back out"): every question asked while casting a spell or activating
 * an ability offers a way back that takes the whole cast back; number questions tied to a mana cost (multikicker,
 * replicate, X) say the most you can afford.
 */
final class CastBackTests {
    private CastBackTests() {}

    /** The option id whose label equals / starts with / contains text (in that order), or -1. */
    static int find(JsonObject d, String text) {
        JsonArray opts = d.getAsJsonArray("options");
        for (JsonElement e : opts) { JsonObject o = e.getAsJsonObject(); if (ScriptPolicy.str(o, "label").equals(text)) return o.get("id").getAsInt(); }
        for (JsonElement e : opts) { JsonObject o = e.getAsJsonObject(); if (ScriptPolicy.str(o, "label").startsWith(text)) return o.get("id").getAsInt(); }
        for (JsonElement e : opts) { JsonObject o = e.getAsJsonObject(); if (ScriptPolicy.str(o, "label").contains(text)) return o.get("id").getAsInt(); }
        return -1;
    }

    /** The option that takes the cast back: "castBack":true first, else Forge's own cancel button (never "Auto"). */
    static int backOption(JsonObject d) {
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (o.has("castBack") && o.get("castBack").getAsBoolean()) return o.get("id").getAsInt();
        }
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            String l = ScriptPolicy.str(o, "label");
            if (("cancel".equals(ScriptPolicy.str(o, "button")) && !l.startsWith("Auto")) || l.equalsIgnoreCase("Cancel")) return o.get("id").getAsInt();
        }
        return -1;
    }

    static JsonObject concede() { JsonObject r = new JsonObject(); r.addProperty("concede", true); return r; }

    static String trim(String p) { p = p.replaceAll("\\s+", " ").trim(); return p.length() > 110 ? p.substring(0, 110) + "..." : p; }

    /**
     * Debug probe (only when named): casts each spell of r18-undo-probe.state, answers every question with the defaults
     * (numbers: 1) and cancels at the mana payment; prints every question asked while casting and whether it had a way back.
     */
    static void probe() throws Exception {
        String[] casts = { "Burn Trail", "Treasure Cruise", "Everflowing Chalice", "Comet Storm", "Fireball", "Burst Lightning", "Gigadrowse", "Altar's Reap",
                "Lightning Axe", "Boros Charm", "Fling", "Tooth and Nail", "Into the Roil", "Stonecoil Serpent", "Stoke the Flames", "Into the Flood Maw", "A Little Chat", "Crypt Rats", "Prodigal Pyromancer" };
        List<String> lines = new ArrayList<>();
        ScriptPolicy you = new ScriptPolicy(List.of()) {
            int next = 0;
            String now = "";
            int targets = 0;
            @Override
            protected JsonObject decide(JsonObject d) {
                String kind = str(d, "kind");
                if (kind.equals("priority")) {
                    while (next < casts.length) {
                        String want = casts[next++];
                        int id = find(d, want);
                        if (id < 0) { lines.add(want + ": not offered"); continue; }
                        now = want;
                        targets = 0;
                        lines.add(want + ": [" + str(d.getAsJsonArray("options").get(id).getAsJsonObject(), "label") + "]");
                        return choose(d, List.of(id));
                    }
                    return concede();
                }
                int back = backOption(d);
                List<String> labels = new ArrayList<>();
                for (JsonElement e : d.getAsJsonArray("options")) { if (labels.size() < 6 || back < 0) labels.add(str(e.getAsJsonObject(), "label")); }
                lines.add("   " + kind + " back=" + (back >= 0) + (d.has("affordableMax") ? " aff=" + d.get("affordableMax") : "")
                        + (d.has("castBackWhy") ? " why=" + str(d, "castBackWhy") : "") + " | " + trim(str(d, "prompt")) + " | " + labels);
                if (kind.equals("target") && ++targets > 1) {   // one real target per cast, then OK (or back)
                    for (JsonElement e : d.getAsJsonArray("options")) if ("ok".equals(str(e.getAsJsonObject(), "button"))) return choose(d, List.of(e.getAsJsonObject().get("id").getAsInt()));
                    if (targets > 3 && back >= 0) return choose(d, List.of(back));
                }
                if (kind.equals("target")) {   // a real target (not Cancel), to see the questions after it
                    for (JsonElement e : d.getAsJsonArray("options")) {
                        JsonObject o = e.getAsJsonObject();
                        if (!o.has("button") && !str(o, "label").equals("Cancel")) return choose(d, List.of(o.get("id").getAsInt()));
                    }
                }
                if (kind.equals("payMana")) {
                    if (List.of("Fling", "Altar's Reap", "Lightning Axe").contains(now) && find(d, "Auto") >= 0) return choose(d, List.of(find(d, "Auto")));
                    if (back >= 0) return choose(d, List.of(back));
                    return concede();
                }
                if (kind.equals("number") && openEnded(d)) {
                    JsonObject r = new JsonObject();
                    r.addProperty("seq", d.get("seq").getAsInt());
                    r.addProperty("number", Math.min(1, d.get("max").getAsInt()));
                    return r;
                }
                if (kind.equals("number")) { int id = find(d, "1"); if (id >= 0) return choose(d, List.of(id)); }
                return super.decide(d);
            }
        };
        game("r18-undo-probe.state", you, policy());
        for (String l : lines) System.out.println("  " + l);
    }

    // ------------------------------------------------------------------ the real tests

    /** Everything a back-out must leave exactly as it was: both players' hands, battlefields (tapped, counters), graveyards,
     *  exiles, libraries (sizes), life, mana pools, and the stack. */
    static String board(JsonObject d) {
        if (!d.has("state")) return "(no state)";
        StringBuilder sb = new StringBuilder();
        JsonObject st = d.getAsJsonObject("state");
        for (JsonElement pe : st.getAsJsonArray("players")) {
            JsonObject p = pe.getAsJsonObject();
            sb.append(ScriptPolicy.str(p, "name")).append(" life=").append(p.get("life")).append(" pool=").append(p.get("manaPool"));
            if (p.has("commanders")) sb.append(" commanders=").append(p.get("commanders"));
            for (String z : new String[] { "hand", "battlefield", "graveyard", "exile", "command" }) {
                if (!p.has(z) || !p.get(z).isJsonArray()) continue;
                List<String> names = new ArrayList<>();
                for (JsonElement ce : p.getAsJsonArray(z)) {
                    JsonObject c = ce.getAsJsonObject();
                    names.add(ScriptPolicy.str(c, "name") + (c.has("tapped") && c.get("tapped").getAsBoolean() ? "(T)" : "")
                            + (c.has("counters") ? c.get("counters").toString() : ""));
                }
                java.util.Collections.sort(names);
                sb.append(' ').append(z).append('=').append(names);
            }
            sb.append(" library=").append(p.has("librarySize") ? p.get("librarySize") : p.get("library")).append('\n');
        }
        sb.append("stack=").append(st.has("stack") ? st.getAsJsonArray("stack").size() : 0);
        return sb.toString();
    }

    static JsonObject castBackOpt(JsonObject d) {
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (o.has("castBack") && o.get("castBack").getAsBoolean()) return o;
        }
        return null;
    }

    /** One step of a back-out script: cast this, answer questions until one of kind `at` carries the back option, back out. */
    record Step(String cast, String at, String note) {}

    /**
     * Casts each step's card, backs out at the step's question (by the castBack option, or Forge's own Cancel for
     * kind "target" / "payMana"), and checks that the next priority question shows exactly the board of the one before.
     * Questions before the back-out are answered with the defaults (numbers: 1, a target: the first real one).
     * Returns the decisions where the back-out happened, by step index.
     */
    static List<JsonObject> backOutEach(String state, List<Step> steps, List<String> problems) throws Exception {
        return backOutEach(state, steps, problems, false);
    }

    static List<JsonObject> backOutEach(String state, List<Step> steps, List<String> problems, boolean commander) throws Exception {
        List<JsonObject> at = new ArrayList<>();
        for (int i = 0; i < steps.size(); i++) at.add(null);
        ScriptPolicy you = new ScriptPolicy(List.of()) {
            int i = -1;
            String before = null;
            boolean backed = false;
            @Override
            protected JsonObject decide(JsonObject d) {
                String kind = str(d, "kind");
                if (kind.equals("priority")) {
                    if (i >= 0) {
                        Step s = steps.get(i);
                        String now = board(d);
                        if (!backed) problems.add(s.cast() + ": never reached a way back at a " + s.at() + " question");
                        else if (!now.equals(before)) problems.add(s.cast() + " (" + s.note() + "): board changed by the back-out:\n  before " + before + "\n  after  " + now);
                    }
                    if (++i >= steps.size()) return concede();
                    Step s = steps.get(i);
                    int id = find(d, "Cast " + s.cast());
                    if (id < 0) id = find(d, "Activate " + s.cast());
                    if (id < 0) { problems.add(s.cast() + ": not offered at priority"); return decide(d); }
                    before = board(d);
                    backed = false;
                    return choose(d, List.of(id));
                }
                if (i < 0 || i >= steps.size() || backed) return super.decide(d);
                Step s = steps.get(i);
                if (Boolean.getBoolean("castback.debug")) System.out.println("    [" + s.cast() + "] " + kind + " | " + trim(str(d, "prompt")) + " | " + d.get("options"));
                JsonObject cb = castBackOpt(d);
                boolean forgeCancel = (s.at().equals("target") || s.at().equals("payMana") || s.at().equals("select")) && kind.equals(s.at());
                if (kind.equals(s.at()) && (cb != null || forgeCancel)) {
                    int id = cb != null ? cb.get("id").getAsInt() : backOption(d);
                    if (id < 0) { problems.add(s.cast() + ": no Cancel at the " + kind + " question"); return concede(); }
                    at.set(i, d);
                    backed = true;
                    return choose(d, List.of(id));
                }
                // answer the questions before the back-out
                if (kind.equals("number") && openEnded(d)) {
                    JsonObject r = new JsonObject();
                    r.addProperty("seq", d.get("seq").getAsInt());
                    r.addProperty("number", Math.min(1, d.get("max").getAsInt()));
                    return r;
                }
                if (kind.equals("target")) {
                    for (JsonElement e : d.getAsJsonArray("options")) {
                        JsonObject o = e.getAsJsonObject();
                        if (!o.has("button") && !str(o, "label").equals("Cancel") && str(o, "label").contains("Opponent")) return choose(d, List.of(o.get("id").getAsInt()));
                    }
                }
                if (kind.equals("payMana") && find(d, "Auto") >= 0) return choose(d, List.of(find(d, "Auto")));
                if (cb != null) {   // never back out by accident: the defaults below must not pick it
                    List<Integer> ids = new ArrayList<>();
                    int min = d.get("min").getAsInt();
                    for (JsonElement e : d.getAsJsonArray("options")) {
                        JsonObject o = e.getAsJsonObject();
                        if (ids.size() >= min) break;
                        if (!o.has("button")) ids.add(o.get("id").getAsInt());
                    }
                    if (kind.equals("confirm")) ids = List.of(find(d, "No"));
                    return choose(d, ids);
                }
                return super.decide(d);
            }
        };
        JsonObject result = commander ? MechanicsQaTests.play(state, true, null, null, you, null, 120) : game(state, you, policy());
        int last = steps.size() - 1;
        if (at.get(last) == null) problems.add("the game ended before the last step: " + result);
        return at;
    }

    /**
     * r18-undo-back.state: a back-out at every kind of casting question that had no cancel ("Can't cancel"), plus Forge's own
     * Cancel at a target and at the payment, and the X question. Each must leave the board exactly as it was.
     */
    static void backOutEverywhere() throws Exception {
        List<Step> steps = List.of(
                new Step("Everflowing Chalice", "number", "multikicker count"),
                new Step("Comet Storm", "number", "multikicker count, then X"),
                new Step("Fireball", "number", "X"),
                new Step("Gigadrowse", "number", "replicate count"),
                new Step("Burst Lightning", "choose", "optional costs (kicker)"),
                new Step("Into the Flood Maw", "choose", "optional costs (gift)"),
                new Step("Boros Charm", "choose", "modes"),
                new Step("Burn Trail", "confirm", "conspire yes / no"),
                new Step("A Little Chat", "confirm", "casualty yes / no"),
                new Step("Treasure Cruise", "choose", "delve"),
                new Step("Stoke the Flames", "convoke", "convoke"),
                new Step("Lightning Axe", "select", "discard as an additional cost (Forge's Cancel)"),
                new Step("Fling", "target", "target (Forge's Cancel)"),
                new Step("Altar's Reap", "payMana", "payment (Forge's Cancel)"),
                new Step("Crypt Rats", "number", "X of an ability"),
                new Step("Everflowing Chalice", "payMana", "again: the back-out left nothing behind"));
        List<String> problems = new ArrayList<>();
        List<JsonObject> at = backOutEach("r18-undo-back.state", steps, problems);
        for (String p : problems) System.out.println("  PROBLEM " + p);
        check(problems.isEmpty(), "every back-out left the board exactly as it was (" + problems.size() + " problems)");
        for (int i = 0; i < steps.size(); i++) {
            JsonObject d = at.get(i);
            Step s = steps.get(i);
            JsonObject cb = d == null ? null : castBackOpt(d);
            System.out.println("  " + s.cast() + " / " + s.note() + ": " + (d == null ? "-" : trim(str(d, "prompt")) + " | aff=" + d.get("affordableMax")
                    + " | " + (cb == null ? "(Forge's Cancel)" : str(cb, "backHint"))));
            if (s.at().equals("target") || s.at().equals("payMana") || s.at().equals("select")) continue;
            check(cb != null && "cancel".equals(str(cb, "button")) && str(cb, "backHint").contains(s.cast().equals("Crypt Rats") ? "Cancels activating" : "goes back to your hand"),
                    s.cast() + " (" + s.note() + "): a Cancel option marked castBack with a hint: " + cb);
        }
        // the numbers: what you can afford (16 lands: 4 Mountains, 3 Islands, 3 Forests, 3 Swamps, 3 Plains)
        check(aff(at.get(0)) == 8, "Everflowing Chalice ({0}, multikicker {2}) with 16 lands: up to 8 kicks: " + aff(at.get(0)));
        check(aff(at.get(1)) == 14, "Comet Storm ({X}{R}{R}, multikicker {1}): up to 14: " + aff(at.get(1)));
        check(aff(at.get(2)) == 15, "Fireball X ({X}{R}): up to 15: " + aff(at.get(2)));
        check(aff(at.get(3)) == 2, "Gigadrowse ({U}, replicate {U}) with 3 Islands: up to 2 copies (colours count): " + aff(at.get(3)));
        check(aff(at.get(14)) == 3, "Crypt Rats X (only black mana on X) with 3 Swamps: up to 3: " + aff(at.get(14)));
    }

    private static int aff(JsonObject d) { return d == null || !d.has("affordableMax") ? -99 : d.get("affordableMax").getAsInt(); }

    static String str(JsonObject o, String k) { return ScriptPolicy.str(o, k); }

    /**
     * r18-undo-chalice.state (the owner's report): 5 lands + a Treasure. Everflowing Chalice's multikicker question says
     * "up to 3" (affordableMax) and has a way back; backing out of it, of Fireball's X and of Lightning Bolt's target leaves
     * everything untapped and in hand. Then Chalice is cast with the most kicks: 3 charge counters, all 6 mana used.
     */
    static void chaliceMaxAndBack() throws Exception {
        List<String> problems = new ArrayList<>();
        List<JsonObject> at = backOutEach("r18-undo-chalice.state", List.of(
                new Step("Everflowing Chalice", "number", "multikicker count"),
                new Step("Fireball", "number", "X"),
                new Step("Lightning Bolt", "target", "target (Forge's Cancel)")), problems);
        for (String p : problems) System.out.println("  PROBLEM " + p);
        check(problems.isEmpty(), "Chalice / Fireball / Bolt back-outs left the board exactly as it was (" + problems.size() + " problems)");
        JsonObject kick = at.get(0);
        check(kick != null && aff(kick) == 3, "Chalice with 5 lands + a Treasure: up to 3 kicks: " + (kick == null ? null : kick.get("affordableMax")));
        check(kick != null && kick.get("min").getAsInt() == 0, "the multikicker count starts at 0 (Forge's own default)");
        check(aff(at.get(1)) == 5, "Fireball ({X}{R}) with 6 mana: X up to 5: " + aff(at.get(1)));
        JsonObject bolt = at.get(2);
        check(bolt != null && backOption(bolt) >= 0, "Lightning Bolt's target question has Forge's Cancel");
        // the most kicks, paid with Auto: every land and the Treasure
        JsonObject[] last = { null };
        ScriptPolicy you = new ScriptPolicy(List.of()) {
            int casts = 0;
            @Override
            protected JsonObject decide(JsonObject d) {
                String kind = str(d, "kind");
                if (kind.equals("priority")) {
                    if (casts++ == 0) { int id = find(d, "Cast Everflowing Chalice"); if (id >= 0) return choose(d, List.of(id)); }
                    last[0] = d;
                    return concede();
                }
                if (kind.equals("number") && openEnded(d)) {
                    JsonObject r = new JsonObject();
                    r.addProperty("seq", d.get("seq").getAsInt());
                    r.addProperty("number", d.get("affordableMax").getAsInt());
                    return r;
                }
                if (kind.equals("payMana") && find(d, "Auto") >= 0) return choose(d, List.of(find(d, "Auto")));
                return super.decide(d);
            }
        };
        game("r18-undo-chalice.state", you, policy());
        String b = last[0] == null ? "" : board(last[0]);
        System.out.println("  after 3 kicks: " + b.replace('\n', ' '));
        check(b.contains("Everflowing Chalice{\"Charge\":3}"), "Everflowing Chalice entered with 3 charge counters");
        check(!b.contains("Treasure"), "the Treasure paid for it (all 6 mana used)");
    }

    /** r18-undo-commander.state: backing out of your commander's X puts it back in the command zone, tax unchanged. */
    static void commanderBack() throws Exception {
        List<String> problems = new ArrayList<>();
        List<JsonObject> at = backOutEach("r18-undo-commander.state", List.of(
                new Step("Hydroid Krasis", "number", "X of a commander"),
                new Step("Hydroid Krasis", "payMana", "again, then Forge's Cancel at the payment")), problems, true);
        for (String p : problems) System.out.println("  PROBLEM " + p);
        check(problems.isEmpty(), "backing out of the commander left it in the command zone, tax unchanged (" + problems.size() + " problems)");
        JsonObject cb = at.get(0) == null ? null : castBackOpt(at.get(0));
        System.out.println("  hint: " + (cb == null ? null : str(cb, "backHint")) + " | aff=" + aff(at.get(0)));
        check(cb != null && str(cb, "backHint").contains("command zone"), "the Back hint says the commander goes back to the command zone");
        check(aff(at.get(0)) == 3, "Hydroid Krasis ({X}{G}{U}) with 5 lands: X up to 3: " + aff(at.get(0)));
    }
}
