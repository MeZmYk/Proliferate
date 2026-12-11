// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.LiveTests.check;
import static mtgar.bridge.LiveTests.game;
import static mtgar.bridge.LiveTests.has;
import static mtgar.bridge.LiveTests.hand;
import static mtgar.bridge.LiveTests.isDecision;
import static mtgar.bridge.LiveTests.manaPool;
import static mtgar.bridge.LiveTests.playerIn;
import static mtgar.bridge.LiveTests.policy;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Round 10 table pack (run from LiveTests): player status markers in the state, Undo for misclicks (Forge's
 * UndoManager through UndoSupport), the auto-pay preview ("plannedTaps"), and "choose a pile" as two options.
 */
final class TablePackTests {
    private TablePackTests() {}

    // ------------------------------------------------------------------ status markers

    /**
     * table-status.state: speed 3, the Ring tempted twice, energy 3, experience 2, rad 1, tickets 4 and the city's blessing;
     * You cast Regal Behemoth (you become the monarch) and Explore the Underdark (you take the initiative and venture into
     * the Undercity); the Opponent made it night (Into the Night).
     */
    static void statusMarkers() throws Exception {
        ScriptPolicy you = policy("{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Regal Behemoth'}",
                "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Explore the Underdark'}",
                "{'concede':true,'if':{'turn':2}}");
        game("table-status.state", you, policy());
        JsonObject first = null;   // the last priority question of turn 1: both spells resolved by then
        synchronized (you.received()) {
            for (JsonObject m : you.received()) if (isDecision(m, "priority") && m.getAsJsonObject("state").get("turn").getAsInt() == 1) first = m;
        }
        check(first != null, "a state arrived");
        JsonObject me = playerIn(first, "You").getAsJsonObject("status");
        JsonObject opp = playerIn(first, "Opponent").getAsJsonObject("status");
        System.out.println("  status You=" + me + " Opponent=" + opp + " dayNight=" + first.getAsJsonObject("state").get("dayNight"));
        check(me != null && me.has("monarch") && me.get("monarch").getAsBoolean(), "You are the monarch: " + me);
        check(me.has("speed") && me.get("speed").getAsInt() == 3 && !me.has("maxSpeed"), "speed 3, not max: " + me);
        check(me.has("ring") && me.getAsJsonObject("ring").get("level").getAsInt() == 2, "the Ring level 2: " + me);
        check(me.has("energy") && me.get("energy").getAsInt() == 3, "energy 3: " + me);
        check(me.has("experience") && me.get("experience").getAsInt() == 2, "experience 2: " + me);
        check(me.has("rad") && me.has("tickets") && me.get("tickets").getAsInt() == 4, "rad and tickets: " + me);
        check(me.has("blessing"), "the city's blessing: " + me);
        check(me.has("initiative"), "You have the initiative: " + me);
        check(me.has("dungeon") && me.getAsJsonObject("dungeon").get("name").getAsString().contains("Undercity"), "You are in the Undercity: " + me);
        check(opp != null && !opp.has("initiative") && !opp.has("monarch"), "the Opponent has neither: " + opp);
        JsonObject st = first.getAsJsonObject("state");
        check(st.has("dayNight") && "night".equals(st.get("dayNight").getAsString()), "it is night: " + st.get("dayNight"));
        check("You".equals(st.get("monarch").getAsString()) && "You".equals(st.get("initiative").getAsString()), "game-wide monarch / initiative names");
        check(has(you, m -> m.has("state") && playerIn(m, "Opponent").has("status")), "every state has status");
    }

    // ------------------------------------------------------------------ undo + auto-pay preview

    /**
     * table-undo.state (Forest x3, Mountain; Grizzly Bears and Fog in hand). With smart stops on:
     *  1. the first priority offers no undo yet (and says why); an undo reply there is refused with an error;
     *  2. tap a Forest for mana -> the next priority offers "Tap Forest for mana" -> undo: the Forest is untapped, the pool empty;
     *  3. cast Grizzly Bears (hold priority): the payment carries plannedTaps (two sources) and autoPayText; Auto;
     *  4. with the Bears on the stack: undo "Cast Grizzly Bears" -> the Bears are back in hand, every land untapped.
     */
    static void undoAndAutoPayPreview() throws Exception {
        List<String> notes = new ArrayList<>();
        JsonObject[] payMana = new JsonObject[1];
        ScriptPolicy you = new ScriptPolicy(List.of()) {
            int step = 0;
            boolean triedBadUndo = false;
            @Override
            protected JsonObject decide(JsonObject d) {
                String kind = str(d, "kind");
                JsonObject r = new JsonObject();
                r.addProperty("seq", d.get("seq").getAsInt());
                JsonObject stops = new JsonObject();
                stops.addProperty("enabled", true);
                stops.addProperty("oppPace", "off");
                r.add("smartStops", stops);
                if (kind.equals("payMana")) { payMana[0] = d; r.add("choose", ids(d, "Auto")); return r; }
                if (!kind.equals("priority") || step > 5) {
                    if (kind.equals("priority")) { r.addProperty("concede", true); return r; }
                    return choose(d, List.of(0));
                }
                JsonObject undo = d.getAsJsonObject("undo");
                switch (step) {
                    case 0 -> {
                        if (!triedBadUndo) {   // nothing to undo yet: the server must refuse and ask again
                            triedBadUndo = true;
                            notes.add("first undo=" + undo);
                            r.addProperty("undo", true);
                            return r;
                        }
                        step = 1;
                        r.add("choose", ids(d, "Tap for mana: Forest"));
                        return r;
                    }
                    case 1 -> {
                        notes.add("after tap undo=" + undo + " pool=" + manaPool(d, "You"));
                        step = 2;
                        r.addProperty("undo", true);
                        return r;
                    }
                    case 2 -> {
                        notes.add("after undo pool=" + manaPool(d, "You") + " undo=" + undo + " untapped=" + LiveTests.untappedLands(d, "You"));
                        step = 3;
                        stops.addProperty("hold", true);
                        r.add("choose", ids(d, "Cast Grizzly Bears"));
                        return r;
                    }
                    case 3 -> {
                        notes.add("bears on stack=" + d.getAsJsonObject("state").getAsJsonArray("stack").size() + " undo=" + undo);
                        step = 4;
                        r.addProperty("undo", true);
                        return r;
                    }
                    default -> {
                        notes.add("after cast undo hand=" + hand(d, "You") + " untapped=" + LiveTests.untappedLands(d, "You")
                                + " stack=" + d.getAsJsonObject("state").getAsJsonArray("stack").size());
                        step = 6;
                        r.addProperty("concede", true);
                        return r;
                    }
                }
            }
        };
        game("table-undo.state", you, policy());
        for (String n : notes) System.out.println("  " + n);
        check(notes.size() >= 5, "all undo steps ran: " + notes);
        check(notes.get(0).contains("\"can\":false") && notes.get(0).contains("why"), "no undo at the first prompt, with a reason: " + notes.get(0));
        check(has(you, m -> "error".equals(ScriptPolicy.str(m, "type")) && ScriptPolicy.str(m, "error").startsWith("Can't undo now")), "an undo that is not offered is refused");
        check(notes.get(1).contains("\"can\":true") && notes.get(1).contains("Tap Forest for mana") && notes.get(1).contains("pool=G"), "undo offered after tapping a Forest: " + notes.get(1));
        check(has(you, m -> "update".equals(ScriptPolicy.str(m, "type")) && "Undo".equals(ScriptPolicy.str(m, "event"))
                && ScriptPolicy.str(m, "undone").equals("Tap Forest for mana")), "an Undo update says what was undone");
        check(notes.get(2).contains("pool= ") || notes.get(2).matches(".*pool=\\s.*") || notes.get(2).startsWith("after undo pool= "), "the floating G is gone after the undo: " + notes.get(2));
        check(notes.get(2).contains("untapped=4"), "all four lands untapped after the undo: " + notes.get(2));
        check(payMana[0] != null && payMana[0].has("plannedTaps") && payMana[0].getAsJsonArray("plannedTaps").size() == 2,
                "the payment says which two sources Auto taps: " + (payMana[0] == null ? null : payMana[0].get("plannedTaps")));
        check(payMana[0].has("autoPayText") && payMana[0].get("autoPayText").getAsString().startsWith("Auto-pay will tap: "), "autoPayText: " + payMana[0].get("autoPayText"));
        check(notes.get(3).contains("bears on stack=1") && notes.get(3).contains("Cast Grizzly Bears"), "undo offered with the Bears on the stack: " + notes.get(3));
        check(notes.get(4).contains("Grizzly Bears") && notes.get(4).contains("untapped=4") && notes.get(4).contains("stack=0"), "the cast was taken back: " + notes.get(4));
    }

    /** Undo is never offered after the opponent had priority (the turn moved on / something resolved). */
    static void undoBarrier() throws Exception {
        List<String> notes = new ArrayList<>();
        ScriptPolicy you = new ScriptPolicy(List.of()) {
            int step = 0;
            @Override
            protected JsonObject decide(JsonObject d) {
                JsonObject r = new JsonObject();
                r.addProperty("seq", d.get("seq").getAsInt());
                JsonObject stops = new JsonObject();
                stops.addProperty("enabled", true);
                stops.addProperty("oppPace", "off");
                r.add("smartStops", stops);
                String kind = str(d, "kind");
                if (kind.equals("payMana")) { r.add("choose", ids(d, "Auto")); return r; }
                if (!kind.equals("priority")) return choose(d, List.of(0));
                if (step == 0) { step = 1; stops.addProperty("hold", true); r.add("choose", ids(d, "Cast Grizzly Bears")); return r; }
                if (step == 1) { step = 2; r.add("choose", ids(d, "Pass")); return r; }   // the opponent gets priority, the Bears resolve
                notes.add("turn=" + d.getAsJsonObject("state").get("turn") + " undo=" + d.getAsJsonObject("undo"));
                r.addProperty("concede", true);
                return r;
            }
        };
        game("mana.state", you, policy());
        for (String n : notes) System.out.println("  " + n);
        check(!notes.isEmpty() && notes.get(0).contains("\"can\":false"), "no undo once the opponent had priority and the Bears resolved: " + notes);
    }

    /**
     * table-autopay.state: paying {1}{G} for Grizzly Bears with City of Brass, Llanowar Elves, Karplusan Forest, Forest and
     * Plains. The preview (plannedTaps) never names City of Brass (flexible, painful) or the Elves (a creature), Auto taps
     * exactly what it showed, and the Bears are cast.
     */
    static void autoPaySmart() throws Exception {
        autoPayOnce(false);
        System.setProperty("mtgar.smartPay", "always");   // SmartPay's plan even when it equals Forge's: its own activations
        try {
            autoPayOnce(true);
        } finally {
            System.clearProperty("mtgar.smartPay");
        }
    }

    static void autoPayOnce(boolean smart) throws Exception {
        JsonObject[] pay = new JsonObject[1];
        ScriptPolicy you = new ScriptPolicy(List.of(com.google.gson.JsonParser.parseString("{\"kind\":\"priority\",\"pick\":\"Cast Grizzly Bears\"}").getAsJsonObject())) {
            @Override
            protected JsonObject decide(JsonObject d) {
                if ("payMana".equals(str(d, "kind")) && pay[0] == null) pay[0] = d;
                if ("priority".equals(str(d, "kind")) && pay[0] != null) { JsonObject r = new JsonObject(); r.addProperty("concede", true); return r; }
                return super.decide(d);
            }
        };
        game("table-autopay.state", you, policy());
        check(pay[0] != null && pay[0].has("plannedTaps"), "a payment with a preview: " + pay[0]);
        List<String> names = new ArrayList<>();
        for (JsonElement e : pay[0].getAsJsonArray("plannedTaps")) names.add(ScriptPolicy.str(e.getAsJsonObject(), "name"));
        System.out.println("  plannedTaps=" + names + " smartPay=" + pay[0].get("smartPay") + " text=" + pay[0].get("autoPayText"));
        check(names.size() == 2 && !names.contains("City of Brass") && !names.contains("Llanowar Elves"), "never the flexible City of Brass or the Elves: " + names);
        JsonObject after = null;
        synchronized (you.received()) { for (JsonObject m : you.received()) if (m.has("state") && LiveTests.creatures(m, "You").contains("Grizzly Bears")) after = m; }
        check(after != null, "the Bears were cast");
        List<String> tapped = new ArrayList<>();
        for (JsonElement e : playerIn(after, "You").getAsJsonArray("battlefield")) {
            JsonObject c = e.getAsJsonObject();
            if (c.has("tapped") && c.get("tapped").getAsBoolean()) tapped.add(ScriptPolicy.str(c, "name"));
        }
        java.util.Collections.sort(tapped);
        List<String> want = new ArrayList<>(names);
        java.util.Collections.sort(want);
        check(tapped.equals(want), "Auto tapped exactly the previewed sources: tapped=" + tapped + " preview=" + want);
        if (smart) check(pay[0].has("smartPay") && pay[0].get("smartPay").getAsBoolean(), "SmartPay's plan was used: " + pay[0].get("smartPay"));
    }

    // ------------------------------------------------------------------ choose a pile

    /** table-piles.state: Fact or Fiction; You choose between two piles; the decision has two options with their cards. */
    static void choosePile() throws Exception {
        JsonObject[] seen = new JsonObject[1];
        ScriptPolicy you = new ScriptPolicy(List.of(com.google.gson.JsonParser.parseString("{\"kind\":\"priority\",\"pick\":\"Cast Fact or Fiction\"}").getAsJsonObject())) {
            @Override
            protected JsonObject decide(JsonObject d) {
                if (d.has("piles") && seen[0] == null) seen[0] = d;
                if ("priority".equals(str(d, "kind")) && seen[0] != null) {
                    JsonObject r = new JsonObject();
                    r.addProperty("concede", true);
                    return r;
                }
                return super.decide(d);
            }
        };
        game("table-piles.state", you, policy());
        check(seen[0] != null, "a pile decision arrived");
        JsonObject d = seen[0];
        System.out.println("  piles: " + d.getAsJsonArray("options"));
        JsonArray options = d.getAsJsonArray("options");
        check(options.size() == 2, "exactly two options (one per pile): " + options.size());
        int cards = 0;
        for (JsonElement e : d.getAsJsonArray("piles")) {
            JsonObject p = e.getAsJsonObject();
            cards += p.get("count").getAsInt();
        }
        check(cards == 5, "the two piles hold the five revealed cards: " + cards);
        check(options.get(0).getAsJsonObject().get("label").getAsString().startsWith("Pile 1 ("), "readable label: " + options.get(0));
        check(!LiveTests.has(you, m -> "error".equals(ScriptPolicy.str(m, "type"))), "no errors");
    }

    // ------------------------------------------------------------------ helpers

    static JsonArray ids(JsonObject d, String labelPart) {
        JsonArray a = new JsonArray();
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (ScriptPolicy.str(o, "label").startsWith(labelPart) || ScriptPolicy.str(o, "label").equals(labelPart)) { a.add(o.get("id").getAsInt()); return a; }
        }
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (ScriptPolicy.str(o, "label").contains(labelPart)) { a.add(o.get("id").getAsInt()); return a; }
        }
        a.add(0);
        return a;
    }
}
