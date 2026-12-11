// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.LiveTests.check;
import static mtgar.bridge.LiveTests.game;
import static mtgar.bridge.LiveTests.manaPool;
import static mtgar.bridge.LiveTests.playerIn;
import static mtgar.bridge.LiveTests.policy;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * R17 mana (owner: "a click should tap the mana and a click should untap the mana"): while paying, a source tapped for
 * the payment is offered again as "Untap <card>" ("untap":true); choosing it untaps the source, takes its mana off the
 * cost, and the payment asks again. A sacrificed Treasure is listed in "paidWith" with canUntap false and a reason.
 */
final class ManaUntapTests {
    private ManaUntapTests() {}

    /**
     * r17-mana-untap.state. Grizzly Bears ({1}{G}): tap Mountain, untap it; Sol Ring (one {C} floats), untap it; Tropical
     * Island, untap it; Mystic Gate (its own {W/U} paid with Plains), untap it (Plains untaps too); then Treasure (can't be
     * untapped: sacrificed) + Forest pay. Then Endless One with X=2: tap Mountain, untap it, Auto.
     */
    static void untapMidPayment() throws Exception {
        String[] steps = { "Mountain", "Untap Mountain", "Sol Ring", "Untap Sol Ring", "Tropical Island", "Untap Tropical Island",
                "Mystic Gate", "Untap Mystic Gate", "Treasure", "Forest",
                "Mountain", "Untap Mountain", "Auto" };
        List<JsonObject> pays = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        ScriptPolicy you = new ScriptPolicy(List.of()) {
            int step = 0, casts = 0;
            @Override
            protected JsonObject decide(JsonObject d) {
                String kind = str(d, "kind");
                if (kind.equals("priority")) {
                    String want = casts == 0 ? "Cast Grizzly Bears" : casts == 1 ? "Cast Endless One" : null;
                    if (want == null || step > steps.length) { JsonObject r = new JsonObject(); r.addProperty("concede", true); return r; }
                    JsonArray ids = TablePackTests.ids(d, want);
                    if (ids.isEmpty()) { JsonObject r = new JsonObject(); r.addProperty("concede", true); return r; }
                    casts++;
                    JsonObject r = new JsonObject();
                    r.addProperty("seq", d.get("seq").getAsInt());
                    r.add("choose", ids);
                    return r;
                }
                if (kind.equals("number")) {   // Endless One's X
                    JsonObject r = new JsonObject();
                    r.addProperty("seq", d.get("seq").getAsInt());
                    if (openEnded(d)) { r.addProperty("number", 2); return r; }
                    return choose(d, List.of(pick(d, "2", false)));
                }
                if (kind.equals("payMana")) {
                    if (str(d, "prompt").contains("W/U")) notes.add("nested: " + trim(str(d, "prompt")));
                    if (str(d, "prompt").contains("W/U")) return choose(d, List.of(pick(d, "Plains", false)));   // Mystic Gate's own cost
                    pays.add(d);
                    if (step >= steps.length) return choose(d, List.of(pick(d, "Auto", false)));
                    String s = steps[step++];
                    int id = s.startsWith("Untap ") ? pick(d, s, true) : pick(d, s, false);
                    notes.add(s + " -> option " + id);
                    if (id < 0) { JsonObject r = new JsonObject(); r.addProperty("concede", true); return r; }
                    return choose(d, List.of(id));
                }
                notes.add(kind + ": " + trim(str(d, "prompt")));
                if (kind.equals("chooseAbility") && str(d, "prompt").contains("Mystic Gate")) {   // the filter ability, not {T}: Add {C}
                    for (JsonElement e : d.getAsJsonArray("options")) {
                        JsonObject o = e.getAsJsonObject();
                        notes.add("  ability option: " + str(o, "label"));
                        if (str(o, "label").contains("W/U") || str(o, "label").contains("{W}{W}")) return choose(d, List.of(o.get("id").getAsInt()));
                    }
                }
                return super.decide(d);   // Mystic Gate's colour choice and anything else: the defaults
            }
        };
        game("r17-mana-untap.state", you, policy());
        System.out.println("  " + notes);
        check(pays.size() >= 13, "13 payment questions: " + pays.size());
        if (pays.size() < 13) return;
        JsonObject d0 = pays.get(0), d1 = pays.get(1), d2 = pays.get(2), d3 = pays.get(3), d4 = pays.get(4);
        System.out.println("  first=" + trim(str(d0, "prompt")) + " | after Mountain=" + trim(str(d1, "prompt"))
                + " | after untap=" + trim(str(d2, "prompt")));
        // the land: tapped, then untapped again with the cost back to {1}{G}
        check(str(d0, "prompt").contains("{1}{G}") && !d0.has("paidWith"), "the first question: {1}{G}, nothing tapped: " + d0.get("paidWith"));
        check(!str(d1, "prompt").contains("{1}{G}") && tapped(d1, "Mountain"), "Mountain tapped and paid the {1}: " + str(d1, "prompt"));
        check(paid(d1, "Mountain", true) && untapOption(d1, "Mountain"), "the Mountain can be untapped: " + d1.get("paidWith"));
        check(str(d2, "prompt").contains("{1}{G}") && !tapped(d2, "Mountain") && !d2.has("paidWith"), "Untap Mountain: untapped, the cost {1}{G} again: "
                + str(d2, "prompt") + " paidWith=" + d2.get("paidWith"));
        check(!untapOption(d2, "Mountain"), "no Untap option for a source that isn't tapped");
        // Sol Ring: {C}{C}, one paid, one floating; untapping takes both back
        check(tapped(d3, "Sol Ring") && "C".equals(manaPool(d3, "You")), "Sol Ring paid {1}, one {C} floats: pool=" + manaPool(d3, "You"));
        check(str(d4, "prompt").contains("{1}{G}") && !tapped(d4, "Sol Ring") && manaPool(d4, "You").isEmpty(), "Untap Sol Ring: untapped, pool empty, cost {1}{G}: pool="
                + manaPool(d4, "You"));
        // the dual
        JsonObject d5 = pays.get(5), d6 = pays.get(6);
        check(tapped(d5, "Tropical Island") && paid(d5, "Tropical Island", true), "Tropical Island tapped for the payment");
        check(str(d6, "prompt").contains("{1}{G}") && !tapped(d6, "Tropical Island"), "Untap Tropical Island: back to {1}{G}: " + str(d6, "prompt"));
        // the filter land (its own {W/U} came from Plains): untapping it untaps the Plains too
        JsonObject d7 = pays.get(7), d8 = pays.get(8);
        System.out.println("  gate: prompt=" + trim(str(d7, "prompt")) + " paidWith=" + d7.get("paidWith") + " pool=" + manaPool(d7, "You") + " tapped=" + tappedNames(d7));
        check(tapped(d7, "Mystic Gate") && tapped(d7, "Plains") && paid(d7, "Mystic Gate", true), "Mystic Gate tapped (Plains paid its {W/U})");
        check(str(d8, "prompt").contains("{1}{G}") && !tapped(d8, "Mystic Gate") && !tapped(d8, "Plains") && manaPool(d8, "You").isEmpty(),
                "Untap Mystic Gate: Gate and Plains untapped, pool empty, cost {1}{G}: " + str(d8, "prompt") + " pool=" + manaPool(d8, "You"));
        // the Treasure: sacrificed, so it can't be untapped, and says why
        JsonObject d9 = pays.get(9);
        JsonObject tr = paidEntry(d9, "Treasure");
        System.out.println("  treasure=" + tr + " paidWith=" + d9.get("paidWith") + " prompt=" + trim(str(d9, "prompt")));
        check(tr != null && !tr.get("canUntap").getAsBoolean() && str(tr, "why").contains("sacrificing"), "Treasure: can't untap, because it was sacrificed: " + tr);
        check(!untapOption(d9, "Treasure"), "no Untap option for the Treasure");
        boolean bears = LiveTests.has(you, m -> m.has("state") && LiveTests.creatures(m, "You").contains("Grizzly Bears"));
        check(bears, "Grizzly Bears was cast (Treasure + Forest)");
        // the X spell: {2}; Mountain pays one, untapping it gives {2} back
        JsonObject e0 = pays.get(10), e1 = pays.get(11), e2 = pays.get(12);
        System.out.println("  X: " + trim(str(e0, "prompt")) + " | " + trim(str(e1, "prompt")) + " | " + trim(str(e2, "prompt")));
        check(str(e0, "prompt").contains("{2}") && str(e1, "prompt").contains("{1}") && !str(e1, "prompt").contains("{2}"), "X=2: {2}, then {1} after the Mountain");
        check(str(e2, "prompt").contains("{2}") && !tapped(e2, "Mountain"), "Untap Mountain on an X spell: {2} again, Mountain untapped");
        check(LiveTests.has(you, m -> m.has("state") && LiveTests.creatures(m, "You").contains("Endless One")), "Endless One was cast with Auto");
    }

    /** The option id whose label is (or starts with) this text; untap = only "Untap ..." options, else never them. */
    private static int pick(JsonObject d, String text, boolean untap) {
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            String l = ScriptPolicy.str(o, "label");
            boolean isUntap = o.has("untap");
            if (isUntap != untap) continue;
            if (l.equalsIgnoreCase(text) || l.startsWith(text + " ") || l.startsWith(text + "(")) return o.get("id").getAsInt();
        }
        return -1;
    }

    private static boolean untapOption(JsonObject d, String name) { return pick(d, "Untap " + name, true) >= 0; }

    private static JsonObject paidEntry(JsonObject d, String name) {
        if (!d.has("paidWith")) return null;
        for (JsonElement e : d.getAsJsonArray("paidWith")) if (ScriptPolicy.str(e.getAsJsonObject(), "name").startsWith(name)) return e.getAsJsonObject();
        return null;
    }

    private static boolean paid(JsonObject d, String name, boolean canUntap) {
        JsonObject e = paidEntry(d, name);
        return e != null && e.get("canUntap").getAsBoolean() == canUntap;
    }

    private static List<String> tappedNames(JsonObject d) {
        List<String> out = new ArrayList<>();
        JsonObject p = playerIn(d, "You");
        if (p != null) for (JsonElement e : p.getAsJsonArray("battlefield")) {
            JsonObject c = e.getAsJsonObject();
            if (c.has("tapped") && c.get("tapped").getAsBoolean()) out.add(ScriptPolicy.str(c, "name"));
        }
        return out;
    }

    private static boolean tapped(JsonObject d, String name) {
        JsonObject p = playerIn(d, "You");
        if (p == null) return false;
        for (JsonElement e : p.getAsJsonArray("battlefield")) {
            JsonObject c = e.getAsJsonObject();
            if (name.equals(ScriptPolicy.str(c, "name")) && c.has("tapped") && c.get("tapped").getAsBoolean()) return true;
        }
        return false;
    }

    private static String str(JsonObject o, String k) { return ScriptPolicy.str(o, k); }

    private static String trim(String prompt) { String p = prompt.replaceAll("\\s+", " ").trim(); return p.length() > 90 ? p.substring(p.length() - 90) : p; }
}
