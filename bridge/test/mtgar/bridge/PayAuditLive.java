// mtg-ar bridge tests (payability audit). GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Payability audit, ground truth through the real product: play a payaudit-*.state scenario through the live bridge (the
 * same path the table uses), read what the human is told at the first main-phase priority (the cast option's
 * "affordable", the card's "cantCast"), then cast it and pay: "auto" presses Auto at every payment question, "manual"
 * taps the sources in the given order (nested payments of a source's own cost included), as a player would.
 * Usage (cwd engine/forge/forge-gui): PayAuditLive SCENARIO CARD MODE [Source,Source,...]
 * Prints one line: affordable / cantCast / whether the spell resolved (it is on the battlefield or its effect ran).
 */
public final class PayAuditLive {
    private PayAuditLive() {}

    public static void main(String[] a) throws Exception {
        System.setProperty("java.awt.headless", "true");
        PayAudit.init();
        BoardNames.watchToTheEnd();   // 0.3.3: a card Forge doesn't know makes a board worthless: said at the end
        LiveTests.bridge = java.nio.file.Path.of(System.getProperty("payaudit.live", "E:/Proliferate/bridge/build-payaudit/live/bridge"));
        LiveTests.currentTest = "payaudit";
        String state = a[0], card = a[1], mode = a[2];
        String[] order = a.length > 3 ? a[3].split(",") : new String[0];
        boolean commander = true;
        List<String> notes = new ArrayList<>();
        JsonObject[] seen = { null, null };
        String[] why = { null };
        boolean[] cast = { false };
        List<String> used = new ArrayList<>();
        MechanicsQaTests.Recorder you = new MechanicsQaTests.Recorder(new ArrayList<>()) {
            int casts = 0;
            @Override
            public synchronized JsonObject onMessage(JsonObject msg) {
                JsonObject r = super.onMessage(msg);
                if (r != null && !r.has("concede") && "decision".equals(ScriptPolicy.str(msg, "type"))) {
                    JsonObject stops = new JsonObject();
                    stops.addProperty("enabled", false);
                    stops.addProperty("oppPace", "off");
                    stops.addProperty("autoEndTurn", false);
                    r.add("smartStops", stops);
                }
                return r;
            }
            @Override
            protected JsonObject decide(JsonObject d) {
                String kind = str(d, "kind");
                if (kind.equals("priority")) {
                    boolean main1 = d.has("state") && "MAIN1".equals(str(d.getAsJsonObject("state"), "phase"));
                    if (casts > 0) { cast[0] = true; return concede(); }
                    if (!main1) return seen[0] == null ? super.decide(d) : concede();
                    if (seen[0] == null) {
                        seen[0] = d;
                        seen[1] = CastableTests.castOption(d, card);
                        JsonObject me = LiveTests.playerIn(d, "You");
                        if (me != null && me.has("commanders")) for (JsonElement e : me.getAsJsonArray("commanders")) {
                            JsonObject c = e.getAsJsonObject();
                            if (card.equals(str(c, "name")) && c.has("cantCast")) why[0] = c.get("cantCast").getAsString();
                        }
                        if (why[0] == null) why[0] = CastableTests.cantCast(CastableTests.handCard(d, card));
                    }
                    if (mode.equals("look") || seen[1] == null) return concede();
                    casts++;
                    return choose(d, List.of(seen[1].get("id").getAsInt()));
                }
                if (kind.equals("payMana")) {
                    StringBuilder opts = new StringBuilder();
                    for (JsonElement e : d.getAsJsonArray("options")) opts.append(str(e.getAsJsonObject(), "label")).append(" | ");
                    notes.add("payMana [" + str(d, "prompt").replaceAll("\\s+", " ") + "] options: " + opts
                            + (d.has("autoPayText") ? " " + str(d, "autoPayText") : "") + (d.has("canPay") ? " canPay=" + d.get("canPay") : ""));
                    if (mode.equals("auto")) {
                        JsonObject r = pick(d, "Auto");
                        if (r != null) return r;
                        notes.add("  -> no Auto option");
                        return concede();
                    }
                    for (String name : order) {
                        if (used.contains(name)) continue;
                        JsonObject r = pick(d, name);
                        if (r != null) { used.add(name); notes.add("  -> " + name); return r; }
                    }
                    notes.add("  -> nothing left to pick");
                    return concede();
                }
                StringBuilder opts = new StringBuilder();
                if (d.has("options")) for (JsonElement e : d.getAsJsonArray("options")) opts.append(str(e.getAsJsonObject(), "label")).append(" | ");
                notes.add(kind + " [" + str(d, "prompt").replaceAll("\\s+", " ") + "] " + opts);
                String pref = System.getProperty("payaudit.ability");
                if (kind.equals("chooseAbility") && pref != null && d.has("options")) {
                    for (JsonElement e : d.getAsJsonArray("options")) {
                        JsonObject o = e.getAsJsonObject();
                        if (str(o, "label").contains(pref)) { notes.add("  -> " + str(o, "label")); return choose(d, List.of(o.get("id").getAsInt())); }
                    }
                }
                return super.decide(d);
            }
            JsonObject pick(JsonObject d, String name) {
                for (JsonElement e : d.getAsJsonArray("options")) {
                    JsonObject o = e.getAsJsonObject();
                    if (o.has("untap")) continue;
                    String l = str(o, "label");
                    if (l.equals(name) || l.startsWith(name + " ") || l.startsWith(name + "(")) return choose(d, List.of(o.get("id").getAsInt()));
                }
                return null;
            }
            JsonObject concede() { JsonObject r = new JsonObject(); r.addProperty("concede", true); return r; }
        };
        MechanicsQaTests.play(state, commander, null, null, you, null, 120);
        JsonObject o = seen[1];
        System.out.println("PAYAUDIT-LIVE " + state + " " + card + " " + mode + ": option=" + (o == null ? null : ScriptPolicy.str(o, "label"))
                + " affordable=" + (o == null ? null : CastableTests.affordable(o)) + " cantCast=" + why[0] + " castResolvedOrPaid=" + cast[0]);
        for (String n : notes) System.out.println("    " + n);
        System.exit(0);
    }
}
