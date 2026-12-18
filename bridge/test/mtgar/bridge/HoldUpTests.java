// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.LiveTests.check;
import static mtgar.bridge.LiveTests.game;
import static mtgar.bridge.LiveTests.playerIn;
import static mtgar.bridge.LiveTests.policy;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * R26 mana (play-tester: "in U/B, auto-pay paid the generic with my Islands, so no Counterspell"). Auto-pay (SmartPay)
 * keeps instant-speed cards in hand castable without asking, keeps cards the player pinned ("holdUp") castable, says so
 * in the preview ("keepOpenText", appended to "autoPayText"), and warns before you accept when a pinned card can't stay
 * castable ("holdWarning"). Each test casts Phyrexian Rager ({2}{B}) and accepts Auto.
 */
final class HoldUpTests {
    private HoldUpTests() {}

    /** What one game showed: the payment decision, and the names of your tapped / untapped lands once the Rager was cast. */
    record Seen(JsonObject pay, List<String> tapped, List<String> untapped) {}

    /**
     * Cast Phyrexian Rager in this scenario and accept Auto. pin = a hand card to pin "keep mana open" (sent with the
     * cast, as the table does), payMode = "smart" / "forge" / null (not sent).
     */
    static Seen castRager(String scenario, String pin, String payMode) throws Exception {
        JsonObject[] pay = new JsonObject[1];
        ScriptPolicy you = new ScriptPolicy(List.of(JsonParser.parseString("{\"kind\":\"priority\",\"pick\":\"Cast Phyrexian Rager\"}").getAsJsonObject())) {
            boolean sent = false;
            @Override
            protected JsonObject decide(JsonObject d) {
                if ("payMana".equals(str(d, "kind")) && pay[0] == null) pay[0] = d;
                // with the Rager on the stack you may stop (Counterspell could target it): pass; concede once it resolved
                if ("priority".equals(str(d, "kind")) && pay[0] != null && d.getAsJsonObject("state").getAsJsonArray("stack").isEmpty()) {
                    JsonObject r = new JsonObject(); r.addProperty("concede", true); return r;
                }
                JsonObject r = super.decide(d);
                if (!sent && "priority".equals(str(d, "kind")) && r != null && !r.has("concede")) {
                    sent = true;
                    JsonObject stops = new JsonObject();
                    if (payMode != null) stops.addProperty("payMode", payMode);
                    JsonArray ids = new JsonArray();
                    if (pin != null) for (JsonElement e : playerIn(d, "You").getAsJsonArray("hand")) {
                        if (pin.equals(str(e.getAsJsonObject(), "name"))) ids.add(e.getAsJsonObject().get("id").getAsInt());
                    }
                    stops.add("holdUp", ids);
                    r.add("smartStops", stops);
                }
                return r;
            }
        };
        game(scenario, you, policy());
        check(pay[0] != null, "a payment for the Rager: " + pay[0]);
        JsonObject after = null;
        synchronized (you.received()) { for (JsonObject m : you.received()) if (m.has("state") && LiveTests.creatures(m, "You").contains("Phyrexian Rager")) after = m; }
        List<String> tapped = new ArrayList<>(), untapped = new ArrayList<>();
        if (after != null) for (JsonElement e : playerIn(after, "You").getAsJsonArray("battlefield")) {
            JsonObject c = e.getAsJsonObject();
            if (c.has("power")) continue;
            (c.has("tapped") && c.get("tapped").getAsBoolean() ? tapped : untapped).add(ScriptPolicy.str(c, "name"));
        }
        Collections.sort(tapped);
        Collections.sort(untapped);
        System.out.println("  " + scenario + " pin=" + pin + " payMode=" + payMode + ": plannedTaps=" + names(pay[0]) + " smartPay=" + pay[0].get("smartPay")
                + " text=" + pay[0].get("autoPayText") + " warning=" + pay[0].get("holdWarning") + " -> tapped=" + tapped + " untapped=" + untapped);
        check(after != null, "the Rager was cast");
        return new Seen(pay[0], tapped, untapped);
    }

    static List<String> names(JsonObject pay) {
        List<String> out = new ArrayList<>();
        if (pay != null && pay.has("plannedTaps")) for (JsonElement e : pay.getAsJsonArray("plannedTaps")) out.add(ScriptPolicy.str(e.getAsJsonObject(), "name"));
        Collections.sort(out);
        return out;
    }

    /**
     * mana-holdup-ub.state: Island x2, Swamp x3; Phyrexian Rager ({2}{B}), Counterspell ({U}{U}) and two black sorceries
     * (Sign in Blood, Gray Merchant: the old hand score protected black over blue, and the {2} went to the Islands).
     *  1. as it is (and with SmartPay's own activations forced): Auto taps the three Swamps, both Islands stay untapped;
     *  2. Counterspell pinned: the preview says "Keeps open: Island ×2 for Counterspell";
     *  3. "payMode":"forge": SmartPay steps aside (no "smartPay"): Forge's own plan, as chosen in the table settings.
     */
    static void counterspell() throws Exception {
        List<String> swamps = List.of("Swamp", "Swamp", "Swamp"), islands = List.of("Island", "Island");
        Seen a = castRager("mana-holdup-ub.state", null, null);
        check(names(a.pay()).equals(swamps), "Auto plans the three Swamps: " + names(a.pay()));
        check(a.tapped().equals(swamps) && a.untapped().equals(islands), "UU stays open for Counterspell: tapped=" + a.tapped() + " untapped=" + a.untapped());
        System.setProperty("mtgar.smartPay", "always");   // SmartPay's own activations, even if Forge's plan were the same
        try {
            Seen b = castRager("mana-holdup-ub.state", null, null);
            check(b.tapped().equals(swamps) && b.pay().has("smartPay") && b.pay().get("smartPay").getAsBoolean(),
                    "SmartPay's own plan taps the Swamps: " + b.tapped() + " smartPay=" + b.pay().get("smartPay"));
        } finally {
            System.clearProperty("mtgar.smartPay");
        }
        Seen c = castRager("mana-holdup-ub.state", "Counterspell", "smart");
        check(c.tapped().equals(swamps), "pinned: the Swamps again: " + c.tapped());
        String text = c.pay().has("keepOpenText") ? c.pay().get("keepOpenText").getAsString() : "";
        check(text.equals("Keeps open: Island ×2 for Counterspell"), "the preview names what stays open: " + text);
        check(c.pay().get("autoPayText").getAsString().endsWith(" · " + text), "and the auto-pay line carries it: " + c.pay().get("autoPayText"));
        check(!c.pay().has("holdWarning"), "no warning when it stays open: " + c.pay().get("holdWarning"));
        JsonObject k = c.pay().getAsJsonArray("keepOpen").get(0).getAsJsonObject();
        check("Counterspell".equals(ScriptPolicy.str(k, "name")) && k.has("pinned") && k.getAsJsonArray("sources").size() == 2, "keepOpen: " + k);
        Seen f = castRager("mana-holdup-ub.state", null, "forge");
        check(!f.pay().has("smartPay") && !f.pay().has("keepOpenText"), "Forge's plan when asked for: smartPay=" + f.pay().get("smartPay") + " " + f.pay().get("keepOpenText"));
    }

    /**
     * mana-holdup-wb.state: Plains, Swamp x3; Phyrexian Rager, Swords to Plowshares ({W}) and three black sorceries.
     * Auto taps the Swamps and the Plains stays open for Swords, without asking anything.
     */
    static void swords() throws Exception {
        Seen a = castRager("mana-holdup-wb.state", null, null);
        check(a.tapped().equals(List.of("Swamp", "Swamp", "Swamp")) && a.untapped().equals(List.of("Plains")),
                "W stays open for Swords to Plowshares: tapped=" + a.tapped() + " untapped=" + a.untapped());
        check(!a.pay().has("holdWarning"), "no warning: " + a.pay().get("holdWarning"));
    }

    /**
     * mana-holdup-warn.state: Island x2, Swamp; Phyrexian Rager and Counterspell (pinned). Every way to pay the Rager taps
     * an Island: the payment still offers Auto (canPay), and says plainly what it costs you before you accept.
     */
    static void warning() throws Exception {
        Seen a = castRager("mana-holdup-warn.state", "Counterspell", "smart");
        JsonObject d = a.pay();
        check(d.has("canPay") && d.get("canPay").getAsBoolean(), "the Rager can still be paid: " + d.get("canPay"));
        check(d.has("holdWarning") && "This leaves you unable to cast Counterspell".equals(d.get("holdWarning").getAsString()), "the warning: " + d.get("holdWarning"));
        check(d.has("holdBroken") && "Counterspell".equals(ScriptPolicy.str(d.getAsJsonArray("holdBroken").get(0).getAsJsonObject(), "name")), "holdBroken: " + d.get("holdBroken"));
        check(!d.has("keepOpenText"), "nothing claims to stay open: " + d.get("keepOpenText"));
        // an unpinned Counterspell that can't stay open is no warning: the plan just pays (no question, no noise)
        Seen b = castRager("mana-holdup-warn.state", null, null);
        check(!b.pay().has("holdWarning"), "no warning for a card you didn't pin: " + b.pay().get("holdWarning"));
    }
}
