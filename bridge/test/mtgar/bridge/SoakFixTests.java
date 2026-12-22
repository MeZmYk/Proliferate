// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.LiveTests.check;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Fixes for the 0.2.4 precon soak (reports/audit-0.2.4/soak/REPORT.md, sections 5-7). Boards: bridge/scenarios/soakfix-*.state
 * (r1..r7 are the soak's own fixed boards, reports/audit-0.2.4/soak/repro).
 *
 * B1/B2/B11 "Not enough mana" for a payable cost (or the reverse): the soak's boards replayed on the current tree.
 * B4 Auto stayed on after taps by hand and did nothing (HeadlessGui + ManaUntap.paidSince / repairFailedAuto).
 * B5 Cancel after taps by hand: what comes back, said truly (CastBack.GIVES_BACK, the Cancel "warning").
 * B6 sources / pool mana that can't pay anything still owed are marked "useless".
 * B7 the table shows Forge's "message" notes; B8 no CARDNAME / "[Discarded: ...]" markup; B12 a modal spell with no
 * legal mode is not offered.
 */
final class SoakFixTests {
    private SoakFixTests() {}

    /** What one run saw. */
    static final class Run {
        JsonObject firstPriority, option, lastState;
        final List<JsonObject> pays = new ArrayList<>();
        final List<JsonObject> decisions = new ArrayList<>();
        final List<String> notes = new ArrayList<>();
        final List<JsonObject> received = new ArrayList<>();
        int priorities;
    }

    /**
     * Play a soakfix scenario (Commander, 2 seats): at turn 1's first main-phase priority choose the option whose label starts
     * with want (null: choose nothing). Every later question that is not a priority is answered with the first unused step
     * whose text starts an option's label ("Auto", "Cancel", "Island", "Untap Island", "White"); else the default answer
     * ("Which ability of Talisman of Unity?": always the default, its first ability, {T}: Add {C}).
     * The next priority after the cast concedes.
     */
    static Run run(String state, String want, String... steps) throws Exception {
        Run out = new Run();
        List<String> used = new ArrayList<>();
        MechanicsQaTests.Recorder you = new MechanicsQaTests.Recorder(new ArrayList<>()) {
            boolean chosen;
            @Override
            public synchronized JsonObject onMessage(JsonObject msg) {
                if (msg.has("state")) out.lastState = msg;
                JsonObject r = super.onMessage(msg);
                if (r != null && !r.has("concede") && "decision".equals(ScriptPolicy.str(msg, "type"))) {
                    JsonObject stops = new JsonObject();
                    stops.addProperty("enabled", true);
                    stops.addProperty("oppPace", "off");
                    stops.addProperty("autoEndTurn", false);
                    r.add("smartStops", stops);
                }
                return r;
            }
            @Override
            protected JsonObject decide(JsonObject d) {
                String kind = str(d, "kind");
                if (kind.equals("mulligan")) return super.decide(d);
                out.decisions.add(d);
                if (kind.equals("priority")) {
                    out.priorities++;
                    boolean main1 = d.has("state") && EngineQaTests.turn(d) == 1 && "MAIN1".equals(str(d.getAsJsonObject("state"), "phase"));
                    if (chosen || (d.has("state") && EngineQaTests.turn(d) > 1)) return concede();
                    if (!main1) return super.decide(d);
                    if (out.firstPriority == null) {
                        out.firstPriority = d;
                        out.option = want == null ? null : ChainManaTests.option(d, want);
                    }
                    if (out.option == null) return concede();
                    chosen = true;
                    return choose(d, List.of(out.option.get("id").getAsInt()));
                }
                if (kind.equals("number")) {   // X = 0
                    JsonObject zero = pick(d, "0");
                    if (zero != null) return choose(d, List.of(zero.get("id").getAsInt()));
                    JsonObject r = new JsonObject();
                    r.addProperty("seq", d.get("seq").getAsInt());
                    r.addProperty("number", 0);
                    return r;
                }
                if (kind.equals("payMana")) out.pays.add(d);
                StringBuilder opts = new StringBuilder();
                for (JsonElement e : d.getAsJsonArray("options")) opts.append(str(e.getAsJsonObject(), "label")).append(" | ");
                out.notes.add(kind + " [" + str(d, "prompt").replaceAll("\\s+", " ") + "] " + opts + (d.has("canPay") ? " canPay=" + d.get("canPay") : ""));
                for (String s : steps) {
                    if (used.contains(s) || kind.equals("chooseAbility")) continue;   // "Which ability?": Forge's first (default)
                    JsonObject o = pick(d, s);
                    if (o == null) continue;
                    used.add(s);
                    out.notes.add("  -> " + s);
                    return choose(d, List.of(o.get("id").getAsInt()));
                }
                if (kind.equals("payMana")) { out.notes.add("  -> no step left: concede"); return concede(); }
                return super.decide(d);
            }
            JsonObject concede() { JsonObject r = new JsonObject(); r.addProperty("concede", true); return r; }
        };
        MechanicsQaTests.play(state, true, null, null, you, null, 120);
        synchronized (you.received()) { out.received.addAll(you.received()); }
        return out;
    }

    /** The option whose label is name or starts with "name " / "name(" ("Untap X" only matches untap options). */
    static JsonObject pick(JsonObject d, String name) {
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (o.has("untap") != name.startsWith("Untap ")) continue;
            String l = ScriptPolicy.str(o, "label");
            if (l.equals(name) || l.startsWith(name + " ") || l.startsWith(name + "(")) return o;
        }
        return null;
    }

    static JsonObject button(JsonObject d, String which) {
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (which.equals(ScriptPolicy.str(o, "button"))) return o;
        }
        return null;
    }

    static boolean canPay(JsonObject pay) { return pay != null && pay.has("canPay") && pay.get("canPay").getAsBoolean(); }

    static void print(Run r) {
        System.out.println("  option=" + (r.option == null ? null : ScriptPolicy.str(r.option, "label") + " affordable=" + CastableTests.affordable(r.option)
                + " reason=" + ScriptPolicy.str(r.option, "reason")));
        for (String n : r.notes) System.out.println("    " + (n.length() > 400 ? n.substring(0, 400) + "..." : n));
        JsonObject me = r.lastState == null ? null : LiveTests.playerIn(r.lastState, "You");
        if (me != null) System.out.println("    last: " + MechanicsQaTests.names(me.getAsJsonArray("battlefield")) + " pool=" + LiveTests.manaPool(r.lastState, "You")
                + " life=" + me.get("life") + " hand=" + MechanicsQaTests.names(me.getAsJsonArray("hand")));
    }

    static JsonObject me(Run r) { return r.lastState == null ? null : LiveTests.playerIn(r.lastState, "You"); }

    static boolean onBattlefield(Run r, String name) {
        JsonObject me = me(r);
        if (me == null) return false;
        for (JsonElement e : me.getAsJsonArray("battlefield")) if (name.equals(ScriptPolicy.str(e.getAsJsonObject(), "name"))) return true;
        return false;
    }

    static boolean inZone(Run r, String zone, String name) {
        JsonObject me = me(r);
        if (me == null || !me.has(zone)) return false;
        for (JsonElement e : me.getAsJsonArray(zone)) if (name.equals(ScriptPolicy.str(e.getAsJsonObject(), "name"))) return true;
        return false;
    }

    /** No card of mine on the battlefield is tapped (names listed in except may be). */
    static List<String> tappedMine(Run r) {
        List<String> out = new ArrayList<>();
        JsonObject me = me(r);
        if (me == null) return out;
        for (JsonElement e : me.getAsJsonArray("battlefield")) {
            JsonObject c = e.getAsJsonObject();
            if (c.has("tapped") && c.get("tapped").getAsBoolean()) out.add(ScriptPolicy.str(c, "name"));
        }
        return out;
    }

    // ------------------------------------------------------------------ B1 / B2 / B11: the soak's boards on this tree

    /** One fixed board: the option is offered (affordable as expected), the first payment can pay, Auto finishes it. */
    static void board(String state, String want, boolean affordable, Predicate<Run> done, String what) throws Exception {
        Run r = run(state, want, "Auto", "Grizzly Bears");
        System.out.println("  " + state + ":");
        print(r);
        check(r.option != null && CastableTests.affordable(r.option) == affordable, what + ": offered, affordable=" + affordable);
        check(!r.pays.isEmpty() && canPay(r.pays.get(0)) && button(r.pays.get(0), "ok") != null, what + ": the payment says it can pay and offers Auto");
        check(r.pays.size() == 1 && done.test(r), what + ": Auto paid it in one go");
    }

    static void b1Boards() throws Exception {
        board("soakfix-r2-bobblehead-filter-activation.state", "Activate Strength Bobblehead", true,
                r -> tappedMine(r).containsAll(List.of("Strength Bobblehead", "Overflowing Basin", "Forest", "Island")), "B2 Strength Bobblehead {3},{T} via Overflowing Basin");
        // Biomass Mutation is X: "not affordable for X of 1 or more" is by design (B3); X = 0 is paid by Auto
        board("soakfix-r3-biomass-hybrid-bobblehead.state", "Cast Biomass Mutation", false,
                r -> inZone(r, "graveyard", "Biomass Mutation"), "B1 Biomass Mutation {G/U}{G/U} (X=0) with Bobblehead + Temple of Malady");
        board("soakfix-r4-find-hybrid-filter.state", "Cast Find", true, r -> inZone(r, "graveyard", "Find // Finality"), "B1 Find {B/G}{B/G} via Viridescent Bog");
        board("soakfix-r5-mothman-owner-report.state", "Cast The Wise Mothman", true, r -> onBattlefield(r, "The Wise Mothman"), "B1 The Wise Mothman (owner's report, Forest)");
        board("soakfix-r6-currency-converter-rugged-prairie.state", "Cast Currency Converter", true, r -> onBattlefield(r, "Currency Converter"), "B1 Currency Converter with Rugged Prairie");
        board("soakfix-r7-knight-bounce-filter.state", "Cast Knight of the White Orchid", true, r -> onBattlefield(r, "Knight of the White Orchid"), "B1 Knight of the White Orchid via Selesnya Sanctuary + Sungrass Prairie");
        board("soakfix-mistmeadow-caravan.state", "Cast Mistmeadow Vanisher", true, r -> onBattlefield(r, "Mistmeadow Vanisher"), "B11 Mistmeadow Vanisher with Cultivator's Caravan + Sol Ring");
    }

    /** B11: with only Mountain and Sol Ring untapped, {2}{W/U} is not offered as affordable and the payment says so. */
    static void b11NotPayable() throws Exception {
        Run r = run("soakfix-mistmeadow-mountain.state", "Cast Mistmeadow Vanisher", "Cancel");
        print(r);
        check(r.option != null && !CastableTests.affordable(r.option) && ScriptPolicy.str(r.option, "reason").startsWith("Not enough mana"),
                "Mistmeadow Vanisher is marked not affordable: " + (r.option == null ? null : ScriptPolicy.str(r.option, "reason")));
        check(!r.pays.isEmpty() && !canPay(r.pays.get(0)) && button(r.pays.get(0), "ok") == null, "its payment says it can't pay, no Auto");
    }

    // ------------------------------------------------------------------ one colour (0.3.1 soak)

    /**
     * 0.3.1 soak (Harold and Bob, First Numens' Forest: "{T}: Add three mana of any one color"): ChainPay took the three mana
     * as three independent colours, so {B}{G} glowed, Auto tapped the Forest for {B}{B}{B} and stalled on {G} (the tap could
     * not be undone). Gilded Lotus alone: Winding Constrictor {B}{G} is not payable; Leatherback Baloth {G}{G}{G} is, and Auto casts it.
     */
    static void oneColourMana() throws Exception {
        ChainManaTests.Run r = ChainManaTests.run("soakfix-onecolour-lotus-short.state", false, "Cast Winding Constrictor", false, "auto", 0, null);
        System.out.println("  " + ChainManaTests.describe(r));
        check(r.option != null && !CastableTests.affordable(r.option), "{B}{G} with only Gilded Lotus is not affordable");
        ChainManaTests.Run g = ChainManaTests.run("soakfix-onecolour-lotus-ggg.state", false, "Cast Leatherback Baloth", true, "auto", 0,
                ChainManaTests.creature("Leatherback Baloth"));
        System.out.println("  " + ChainManaTests.describe(g));
        check(g.option != null && CastableTests.affordable(g.option), "{G}{G}{G} with Gilded Lotus is affordable");
        check(g.done, "Auto casts Leatherback Baloth with Gilded Lotus's three green");
    }

    /**
     * 0.3.1 browser check: after Strength Bobblehead (free) was tapped by hand for Divination, "Auto-pay will tap" still named
     * it (Forge refreshes its plan only after a source that costs mana). The preview is planned again: no tapped card in it.
     */
    static void previewRefresh() throws Exception {
        Run r = run("soakfix-preview-refresh.state", "Cast Divination", "Strength Bobblehead", "Cancel");
        print(r);
        JsonObject after = r.pays.size() >= 2 ? r.pays.get(1) : null;
        String text = after == null ? "" : ScriptPolicy.str(after, "autoPayText");
        System.out.println("  after the hand tap: " + text);
        check(after != null && canPay(after) && !text.isEmpty(), "after the hand tap Auto still has a preview");
        check(!text.contains("Strength Bobblehead"), "the preview no longer names the tapped Bobblehead: " + text);
    }

    // ------------------------------------------------------------------ B4

    /**
     * r1: Contagion Clasp {2} with Island and Viridescent Bog ({1},{T}: {B}{G}). Island clicked first pays {1}; the {1} left
     * can't be paid (the Bog needs {1} itself). The payment then says canPay:false, offers no Auto, recommends Cancel; Cancel
     * gives the Island back.
     */
    static void b4NoAutoAfterHandTap() throws Exception {
        Run r = run("soakfix-r1-autopay-after-hand-tap.state", "Cast Contagion Clasp", "Island", "Auto", "Cancel");
        print(r);
        check(r.pays.size() >= 2 && canPay(r.pays.get(0)), "the first payment ({2}) can pay");
        JsonObject second = r.pays.size() >= 2 ? r.pays.get(1) : null;
        check(second != null && !canPay(second), "after Island by hand: canPay false");
        check(second != null && button(second, "ok") == null, "after Island by hand: no Auto that would do nothing");
        JsonObject cancel = second == null ? null : button(second, "cancel");
        check(cancel != null && cancel.has("recommended") && ScriptPolicy.str(second, "reason").contains("Cancel takes it back"),
                "Cancel recommended, with the reason: " + (second == null ? null : ScriptPolicy.str(second, "reason")));
        check(r.pays.size() == 2, "the payment was not asked again (" + r.pays.size() + " payment questions)");
        check(!onBattlefield(r, "Contagion Clasp") && inZone(r, "hand", "Contagion Clasp") && tappedMine(r).isEmpty()
                && LiveTests.manaPool(r.lastState, "You").isEmpty(), "Cancel: Contagion Clasp back in hand, Island untapped, no mana floating");
    }

    /**
     * Run with -Dmtgar.chainPay=false (only when named): without the exact re-check, Forge's Auto is offered after Island by
     * hand and fails. Its refund put the Island's {U} back in the pool with the {1} still paid, so the {U} paid again and
     * Contagion Clasp was cast for one mana. Now the cost goes back to {2} (ManaUntap.repairFailedAuto), Auto isn't offered
     * again, and the {U} pays only one of the two.
     */
    static void b4FailedAutoRepair() throws Exception {
        check(!ChainPay.ENABLED, "run this one with -Dmtgar.chainPay=false");
        Run r = run("soakfix-r1-autopay-after-hand-tap.state", "Cast Contagion Clasp", "Island", "Auto", "Use {U} from mana pool", "Cancel");
        print(r);
        check(r.pays.size() >= 3 && button(r.pays.get(2), "ok") == null, "after Forge's Auto did nothing it is not offered again");
        check(r.pays.size() >= 3 && ScriptPolicy.str(r.pays.get(2), "prompt").contains("{2}"), "the failed Auto put the cost back to {2} (the Island's mana floats)");
        check(!onBattlefield(r, "Contagion Clasp"), "the Island's mana did not pay twice (Contagion Clasp not cast for one mana)");
        check(inZone(r, "hand", "Contagion Clasp") && tappedMine(r).isEmpty() && LiveTests.manaPool(r.lastState, "You").isEmpty(),
                "Cancel: Clasp in hand, Island untapped, no mana floating");
    }

    /** The re-check never takes a working Auto away: Plains by hand for Knight of the White Orchid, then Auto pays the rest. */
    static void b4AutoStillAfterHandTap() throws Exception {
        Run r = run("soakfix-cancel-sources.state", "Cast Knight of the White Orchid", "Plains", "Auto");
        print(r);
        JsonObject second = r.pays.size() >= 2 ? r.pays.get(1) : null;
        check(second != null && canPay(second) && button(second, "ok") != null, "after Plains by hand: canPay true, Auto offered");
        check(onBattlefield(r, "Knight of the White Orchid"), "Auto paid the rest: Knight of the White Orchid cast");
        // the chain by hand (owner's report) still works
        Run m = run("soakfix-r5-mothman-owner-report.state", "Cast The Wise Mothman", "Darkwater Catacombs", "Island", "Overflowing Basin", "Forest");
        print(m);
        check(onBattlefield(m, "The Wise Mothman"), "The Wise Mothman paid by hand through both filter lands");
    }

    // ------------------------------------------------------------------ B5

    /**
     * Cancel after taps by hand: a bounce land, a filter land with the Plains that paid its {1}, a Talisman's {C} and Opal
     * Palace's {C} all untap and no mana floats; a sacrificed Treasure can't come back (its mana floats) and the Cancel option
     * says so before it is pressed. The Back hint no longer promises "Nothing is paid".
     */
    static void b5CancelGivesBack() throws Exception {
        String[][] cases = {
                { "Selesnya Sanctuary" }, { "Sungrass Prairie", "Plains" }, { "Talisman of Unity" }, { "Opal Palace", "Plains" } };
        for (String[] c : cases) {
            List<String> steps = new ArrayList<>(List.of(c));
            steps.add("Cancel");
            Run r = run("soakfix-cancel-sources.state", "Cast Knight of the White Orchid", steps.toArray(new String[0]));
            System.out.println("  " + String.join(" + ", c) + ", Cancel:");
            print(r);
            JsonObject last = r.pays.isEmpty() ? null : r.pays.get(r.pays.size() - 1);
            check(last != null && button(last, "cancel") != null && !button(last, "cancel").has("warning"), c[0] + ": no Cancel warning (it all untaps)");
            check(inZone(r, "hand", "Knight of the White Orchid") && tappedMine(r).isEmpty() && LiveTests.manaPool(r.lastState, "You").isEmpty(),
                    c[0] + ": after Cancel the Knight is in hand, nothing tapped, no mana floating: tapped=" + tappedMine(r) + " pool=" + LiveTests.manaPool(r.lastState, "You"));
        }
        Run t = run("soakfix-cancel-sources.state", "Cast Knight of the White Orchid", "Treasure", "Cancel");
        System.out.println("  Treasure, Cancel:");
        print(t);
        JsonObject last = t.pays.isEmpty() ? null : t.pays.get(t.pays.size() - 1);
        JsonObject cancel = last == null ? null : button(last, "cancel");
        // 0.3.3 (E-8): Cancel goes back to the moment before the cast, so the Treasure comes back too and needs no warning
        check(cancel != null && !cancel.has("warning"), "no Cancel warning for a Treasure: " + cancel);
        check(inZone(t, "hand", "Knight of the White Orchid") && onBattlefield(t, "Treasure Token") && LiveTests.manaPool(t.lastState, "You").isEmpty(), "Cancel: Knight back in hand, the Treasure back, no mana floating");
        String hint = CastBack.hintFor(null, null);
        check(!hint.contains("Nothing is paid") && hint.contains("unless you have seen hidden cards"), "the Back hint says what can't be undone: " + hint);
    }

    // ------------------------------------------------------------------ B6

    /** {W}{W} owed with {C} floating (Talisman of Unity's {C} by hand): "Use {C} from mana pool" is marked useless. */
    static void b6Useless() throws Exception {
        Run r = run("soakfix-cancel-sources.state", "Cast Knight of the White Orchid", "Talisman of Unity", "Cancel");
        print(r);
        JsonObject second = r.pays.size() >= 2 ? r.pays.get(1) : null;
        JsonObject pool = second == null ? null : pick(second, "Use {C} from mana pool");
        check(pool != null && pool.has("useless") && pool.get("useless").getAsBoolean(), "\"Use {C} from mana pool\" is marked useless while {W}{W} is owed");
        JsonObject plains = second == null ? null : pick(second, "Plains");
        check(plains != null && !plains.has("useless"), "a Plains is not marked useless");
        // Temple of the False God-like: Mind Stone ({T}: Add {C}) for a {W}{W} rest
        Run m = run("soakfix-useless-mindstone.state", "Cast Knight of the White Orchid", "Cancel");
        print(m);
        JsonObject pay = m.pays.isEmpty() ? null : m.pays.get(0);
        JsonObject stone = pay == null ? null : pick(pay, "Mind Stone");
        check(stone != null && stone.has("useless"), "Mind Stone ({C}) is marked useless for {W}{W}");
        JsonObject plains2 = pay == null ? null : pick(pay, "Plains");
        check(plains2 != null && !plains2.has("useless"), "Plains is not");
    }

    // ------------------------------------------------------------------ B7 / B8 (text)

    /** B7: the table's message switch handles "message" (log + feed). B6/B5: the pay dock reads "useless" and "warning". */
    static void b7TableSource() throws Exception {
        String table = Files.readString(LiveTests.bridge.resolve("web/app/table/table.js"));
        String decide = Files.readString(LiveTests.bridge.resolve("web/app/table/decide.js"));
        check(table.contains("case 'message': if (m.text) { addLog("), "table.js handles {\"type\":\"message\"} (log + feed)");
        check(decide.contains("!o.useless") && decide.contains("x.useless"), "decide.js dims useless sources and hides useless pool buttons");
        check(decide.contains("cancel?.warning") && decide.contains("c.warning"), "decide.js shows the Cancel warning");
    }

    /** B8: CARDNAME in a priority option's cost; Forge's "[Discarded: X, Cause: null]" tag. */
    static void b8Markup() throws Exception {
        String t = Decider.cleanText("Whenever you cycle or discard a card, you may pay {1}. If you do, draw a card. [Discarded: Big Game Hunter, Cause: null]", null);
        check(!t.contains("[") && !t.contains("Cause"), "the [Discarded: ..., Cause: ...] tag is dropped: " + t);
        JsonObject o = new JsonObject();
        JsonObject card = new JsonObject();
        card.addProperty("name", "Mind Stone");
        o.add("card", card);
        check(Decider.cleanText("{1}, {T}, Sacrifice CARDNAME", o).equals("{1}, {T}, Sacrifice Mind Stone"), "cleanText: CARDNAME -> the card's name");
        Run r = run("soakfix-useless-mindstone.state", null);
        JsonObject sac = null;
        if (r.firstPriority != null) for (JsonElement e : r.firstPriority.getAsJsonArray("options")) {
            JsonObject x = e.getAsJsonObject();
            if (ScriptPolicy.str(x, "label").startsWith("Activate Mind Stone")) sac = x;
        }
        String cost = sac == null ? null : ScriptPolicy.str(sac, "cost");
        System.out.println("  Mind Stone's ability cost: " + cost);
        check(cost != null && !cost.contains("CARDNAME") && cost.contains("Sacrifice Mind Stone"), "the priority option's cost names Mind Stone: " + cost);
    }

    // ------------------------------------------------------------------ B12

    /** Decisive Denial with no legal mode is not offered (and says why); with a fight possible it is. */
    static void b12NoLegalMode() throws Exception {
        for (String v : new String[] { "none", "mine" }) {
            Run r = run("soakfix-denial-" + v + ".state", "Cast Decisive Denial");
            String why = null;
            JsonObject me = r.firstPriority == null ? null : LiveTests.playerIn(r.firstPriority, "You");
            if (me != null) for (JsonElement e : me.getAsJsonArray("hand"))
                if ("Decisive Denial".equals(ScriptPolicy.str(e.getAsJsonObject(), "name"))) why = CastableTests.cantCast(e.getAsJsonObject());
            System.out.println("  " + v + ": option=" + (r.option != null) + " cantCast=" + why);
            check(r.firstPriority != null && r.option == null, v + ": Decisive Denial is not offered (no mode has its targets)");
            check(why != null && why.startsWith("No legal targets"), v + ": the card says why: " + why);
        }
        Run r = run("soakfix-denial-both.state", "Cast Decisive Denial", "Grizzly Bears", "Hill Giant", "Auto");
        print(r);
        check(r.option != null, "with a creature on each side Decisive Denial is offered");
    }
}
