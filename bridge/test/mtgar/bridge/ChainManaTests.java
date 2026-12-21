// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.LiveTests.check;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Player report (0.2.3, first game): "I have the mana to pay for the Mothman, but it says I'm 1 short. Island gets me 1 to
 * pay for the U/B land. Blue again pays for the U/G land. 1 of any color from the Bobblehead." The Wise Mothman
 * ({1}{B}{G}{U}) with Island, Darkwater Catacombs ({1},{T}: Add {U}{B}), Overflowing Basin ({1},{T}: Add {G}{U}) and an
 * any-colour source is payable only by chaining the filter lands; Forge's payability test refuses to chain mana abilities
 * that cost mana, so the game said "Not enough mana (needs 1 more)" and offered no Auto. ChainPay (bridge) fixes the human
 * seat. Scenarios: bridge/scenarios/castable-mothman-*.state and castable-chain-*.state.
 */
final class ChainManaTests {
    private ChainManaTests() {}

    static final String MOTH = "The Wise Mothman";
    /** Smart stops on (as the table plays by default) or off (every priority is asked). */
    static boolean SMART_STOPS = true;
    /** "End my turn automatically when I have nothing to play". */
    static boolean AUTO_END = false;

    /** What one run saw. */
    static final class Run {
        JsonObject firstPriority, option, firstPay;
        String cmdWhy;
        Integer affordableMax;
        final List<String> notes = new ArrayList<>();
        final List<JsonObject> received = new ArrayList<>();
        final List<JsonObject> pays = new ArrayList<>();
        boolean done;
        String autoPassed;
    }

    /**
     * Play a scenario: at the first main-phase priority of turn 1 look at the option whose label starts with want, then
     * (play = true) choose it and pay: mode "auto" presses Auto at every payment question; "manual" picks the sources in
     * this order (each once). x = the X to choose. done = the predicate held on some later state.
     */
    static Run run(String state, boolean commander, String want, boolean play, String mode, int x, Predicate<JsonObject> done,
                   String... order) throws Exception {
        Run out = new Run();
        List<String> used = new ArrayList<>();
        MechanicsQaTests.Recorder you = new MechanicsQaTests.Recorder(new ArrayList<>()) {
            int casts = 0;
            @Override
            public synchronized JsonObject onMessage(JsonObject msg) {
                if ("autoPassed".equals(ScriptPolicy.str(msg, "type")) || msg.has("idle")) out.autoPassed = String.valueOf(msg);
                JsonObject r = super.onMessage(msg);
                if (r != null && !r.has("concede") && "decision".equals(ScriptPolicy.str(msg, "type"))) {
                    JsonObject stops = new JsonObject();
                    stops.addProperty("enabled", SMART_STOPS);
                    stops.addProperty("oppPace", "off");
                    stops.addProperty("autoEndTurn", AUTO_END);
                    r.add("smartStops", stops);
                }
                return r;
            }
            @Override
            protected JsonObject decide(JsonObject d) {
                String kind = str(d, "kind");
                if (kind.equals("priority")) {
                    String where = d.has("state") ? EngineQaTests.turn(d) + " " + str(d.getAsJsonObject("state"), "phase") : "?";
                    out.notes.add("priority T" + where + " stop=" + str(d, "stop"));
                    boolean main1 = d.has("state") && EngineQaTests.turn(d) == 1 && "MAIN1".equals(str(d.getAsJsonObject("state"), "phase"));
                    if (casts > 0 || (d.has("state") && EngineQaTests.turn(d) > 1)) return concede();
                    if (!main1) return super.decide(d);
                    if (out.firstPriority == null) {
                        out.firstPriority = d;
                        out.option = option(d, want);
                        JsonObject me = LiveTests.playerIn(d, "You");
                        if (me != null && me.has("commanders")) for (JsonElement e : me.getAsJsonArray("commanders"))
                            if (e.getAsJsonObject().has("cantCast")) out.cmdWhy = e.getAsJsonObject().get("cantCast").getAsString();
                        if (out.cmdWhy == null && me != null && me.has("hand")) for (JsonElement e : me.getAsJsonArray("hand"))
                            if (want.endsWith(" " + str(e.getAsJsonObject(), "name"))) out.cmdWhy = CastableTests.cantCast(e.getAsJsonObject());
                    }
                    if (!play || out.option == null) return concede();
                    casts++;
                    return choose(d, List.of(out.option.get("id").getAsInt()));
                }
                if (kind.equals("number")) {
                    if (d.has("affordableMax")) out.affordableMax = d.get("affordableMax").getAsInt();
                    JsonObject r = new JsonObject();
                    r.addProperty("seq", d.get("seq").getAsInt());
                    if (openEnded(d)) { r.addProperty("number", x); return r; }
                    for (JsonElement e : d.getAsJsonArray("options"))
                        if (String.valueOf(x).equals(str(e.getAsJsonObject(), "label"))) return choose(d, List.of(e.getAsJsonObject().get("id").getAsInt()));
                    return super.decide(d);
                }
                if (kind.equals("payMana")) {
                    if (out.firstPay == null) out.firstPay = d;
                    out.pays.add(d);
                    StringBuilder opts = new StringBuilder();
                    for (JsonElement e : d.getAsJsonArray("options")) opts.append(str(e.getAsJsonObject(), "label")).append(" | ");
                    out.notes.add("payMana [" + str(d, "prompt").replaceAll("\\s+", " ") + "] options: " + opts
                            + (d.has("plannedTaps") ? " planned=" + d.get("plannedTaps") : "") + " canPay=" + d.get("canPay"));
                    if (mode.equals("auto")) { JsonObject r = pick(d, "Auto"); return r != null ? r : concede(); }
                    for (String name : order) {
                        if (used.contains(name)) continue;
                        JsonObject r = pick(d, name);
                        if (r != null) { used.add(name); out.notes.add("  -> " + name); return r; }
                    }
                    out.notes.add("  -> nothing left to pick: concede");
                    return concede();
                }
                out.notes.add(kind + " [" + str(d, "prompt").replaceAll("\\s+", " ") + "]");
                if (kind.equals("target")) for (JsonElement e : d.getAsJsonArray("options"))   // a creature, not a button
                    if (e.getAsJsonObject().has("card")) return choose(d, List.of(e.getAsJsonObject().get("id").getAsInt()));
                return super.decide(d);
            }
            JsonObject pick(JsonObject d, String name) {
                for (JsonElement e : d.getAsJsonArray("options")) {
                    JsonObject o = e.getAsJsonObject();
                    if (o.has("untap") != name.startsWith("Untap ")) continue;
                    String l = str(o, "label");
                    if (l.equals(name) || l.startsWith(name + " ") || l.startsWith(name + "(")) return choose(d, List.of(o.get("id").getAsInt()));
                }
                return null;
            }
            JsonObject concede() { JsonObject r = new JsonObject(); r.addProperty("concede", true); return r; }
        };
        MechanicsQaTests.play(state, commander, null, null, you, null, 120);
        synchronized (you.received()) { out.received.addAll(you.received()); }
        out.done = done != null && LiveTests.has(you, m -> m.has("state") && done.test(m));
        return out;
    }

    /** The priority option whose label starts with this text (null if none). */
    static JsonObject option(JsonObject d, String want) {
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (ScriptPolicy.str(o, "label").startsWith(want)) return o;
        }
        return null;
    }

    static Boolean maybe(JsonObject o) { return o == null || !o.has("maybe") ? null : o.get("maybe").getAsBoolean(); }

    static String describe(Run r) {
        return "option=" + (r.option == null ? null : ScriptPolicy.str(r.option, "label") + " affordable=" + CastableTests.affordable(r.option)
                + " maybe=" + maybe(r.option) + " reason=" + ScriptPolicy.str(r.option, "reason")) + " cantCast=" + r.cmdWhy
                + " affordableMax=" + r.affordableMax + " done=" + r.done;
    }

    static Predicate<JsonObject> creature(String name) { return m -> LiveTests.creatures(m, "You").contains(name); }

    static boolean tapped(JsonObject m, String name) {
        JsonObject p = LiveTests.playerIn(m, "You");
        if (p == null) return false;
        for (JsonElement e : p.getAsJsonArray("battlefield")) {
            JsonObject c = e.getAsJsonObject();
            if (name.equals(ScriptPolicy.str(c, "name")) && c.has("tapped") && c.get("tapped").getAsBoolean()) return true;
        }
        return false;
    }

    static void print(Run r) {
        System.out.println("  " + describe(r));
        for (String n : r.notes) if (n.startsWith("payMana") || n.startsWith("  ->")) System.out.println("    " + (n.length() > 400 ? n.substring(0, 400) + "..." : n));
    }

    // ------------------------------------------------------------------ tests

    /** The player's exact board (Island, Darkwater Catacombs, Overflowing Basin, Strength Bobblehead; Mothman, tax 0). */
    static void mothmanReport() throws Exception {
        Run r = run("castable-mothman-bobble-commander.state", true, "Cast " + MOTH, true, "auto", 0, creature(MOTH));
        print(r);
        check(r.option != null && CastableTests.affordable(r.option), "The Wise Mothman is offered and affordable (it glows)");
        check(r.option != null && maybe(r.option) == null && ScriptPolicy.str(r.option, "reason").isEmpty(), "no \"?\" and no reason on it");
        check(r.cmdWhy == null, "the commander carries no cantCast: " + r.cmdWhy);
        check(r.firstPay != null && r.firstPay.has("canPay") && r.firstPay.get("canPay").getAsBoolean(), "the payment says it can be paid");
        check(r.firstPay != null && option(r.firstPay, "Auto") != null, "the payment offers Auto");
        check(r.firstPay != null && r.firstPay.has("plannedTaps") && r.firstPay.getAsJsonArray("plannedTaps").size() == 4, "Auto's preview names the 4 sources");
        check(r.done, "Auto cast The Wise Mothman");
        // the Bobblehead's own {3},{T} ability is paid by the chain (Island -> Darkwater -> Basin): no "?" on it either
        JsonObject bob = r.firstPriority == null ? null : option(r.firstPriority, "Activate Strength Bobblehead");
        System.out.println("  Bobblehead ability: " + (bob == null ? null : "affordable=" + CastableTests.affordable(bob) + " maybe=" + maybe(bob)));
    }

    /** The same with the other any-colour lands of the precon, and with a basic Swamp or Forest in its place. */
    static void mothmanVariants() throws Exception {
        for (String v : new String[] { "tower", "orchard", "path", "swamp", "forest" }) {
            Run r = run("castable-mothman-" + v + "-commander.state", true, "Cast " + MOTH, true, "auto", 0, creature(MOTH));
            System.out.println("  " + v + ": " + describe(r));
            check(r.option != null && CastableTests.affordable(r.option) && r.cmdWhy == null, v + ": affordable, no reason");
            check(r.done, v + ": Auto cast The Wise Mothman");
        }
    }

    /** By hand, the way the player described: Darkwater Catacombs (its {1} from Island), then Overflowing Basin (Bobblehead). */
    static void mothmanByHand() throws Exception {
        Run r = run("castable-mothman-bobble-commander.state", true, "Cast " + MOTH, true, "manual", 0, creature(MOTH),
                "Darkwater Catacombs", "Island", "Overflowing Basin", "Strength Bobblehead");
        print(r);
        check(r.done, "paid by hand: The Wise Mothman is on the battlefield");
    }

    /**
     * Undo of a chained payment (R17 "click again to untap"): Overflowing Basin paid by Darkwater Catacombs paid by Island,
     * then "Untap Overflowing Basin": the whole chain goes back (all three untapped, no mana left floating, full cost).
     */
    static void undoChain() throws Exception {
        Run r = run("castable-mothman-bobble-commander.state", true, "Cast " + MOTH, true, "manual", 0, null,
                "Overflowing Basin", "Darkwater Catacombs", "Island", "Untap Overflowing Basin");
        print(r);
        JsonObject last = r.pays.isEmpty() ? null : r.pays.get(r.pays.size() - 1);
        String prompt = last == null ? "" : ScriptPolicy.str(last, "prompt");
        String pool = last == null ? null : LiveTests.manaPool(last, "You");
        System.out.println("  after the untap: " + prompt.replaceAll("\\s+", " ") + " pool=" + pool + " tapped Island=" + tapped(last, "Island")
                + " Darkwater=" + tapped(last, "Darkwater Catacombs") + " Basin=" + tapped(last, "Overflowing Basin"));
        check(last != null && prompt.contains("{1}{U}{B}{G}"), "the full cost is back");
        check(last != null && !tapped(last, "Island") && !tapped(last, "Darkwater Catacombs") && !tapped(last, "Overflowing Basin"), "Island, Darkwater and Basin untapped");
        check(pool != null && pool.isEmpty(), "no mana left floating: " + pool);
    }

    /** "End my turn automatically when I have nothing to play" no longer skips the main phase with Mothman castable. */
    static void mothmanAutoEndTurn() throws Exception {
        boolean old = AUTO_END;
        AUTO_END = true;
        try {
            Run r = run("castable-mothman-bobble-commander.state", true, "Cast " + MOTH, false, "auto", 0, null);
            System.out.println("  " + describe(r) + " notes=" + r.notes);
            check(r.firstPriority != null, "turn 1's main phase was asked (not passed as \"nothing to play\")");
        } finally {
            AUTO_END = old;
        }
    }

    /** Island -> Izzet Signet -> Rakdos Signet: R B R pays Anje Falkenrath ({1}{B}{R}). */
    static void signets() throws Exception {
        Run r = run("castable-chain-signets.state", false, "Cast Anje Falkenrath", true, "auto", 0, creature("Anje Falkenrath"));
        print(r);
        check(r.option != null && CastableTests.affordable(r.option) && r.cmdWhy == null, "Anje Falkenrath is affordable through two Signets");
        check(r.done, "Auto cast Anje Falkenrath");
    }

    /** An activated ability ({3},{T} of Strength Bobblehead) paid by the chain; the Bobblehead taps for the ability itself. */
    static void ability() throws Exception {
        Run r = run("castable-chain-ability.state", false, "Activate Strength Bobblehead", true, "auto", 0,
                m -> tapped(m, "Strength Bobblehead") && tapped(m, "Darkwater Catacombs") && tapped(m, "Overflowing Basin") && tapped(m, "Island"));
        print(r);
        check(r.option != null && CastableTests.affordable(r.option) && maybe(r.option) == null, "the ability is affordable (no \"?\")");
        check(r.done, "Auto paid {3} with Island, Darkwater Catacombs and Overflowing Basin");
    }

    /** X: Stonecoil Serpent with the four sources: "up to 4", and X = 4 is paid by Auto. */
    static void xSpell() throws Exception {
        Run r = run("castable-chain-xspell.state", false, "Cast Stonecoil Serpent", true, "auto", 4, creature("Stonecoil Serpent"));
        print(r);
        check(r.affordableMax != null && r.affordableMax == 4, "X up to 4: " + r.affordableMax);
        check(r.done, "Auto paid X = 4");
    }

    /** What really can't be paid is still said plainly (and has no "?"); no made-up cycle between two filter lands. */
    static void notPayable() throws Exception {
        Run c = run("castable-chain-cycle.state", false, "Cast Sign in Blood", false, "auto", 0, null);
        System.out.println("  cycle: " + describe(c));
        check(c.option != null && !CastableTests.affordable(c.option) && Boolean.FALSE.equals(maybe(c.option)), "two filter lands alone can't start: not affordable, no \"?\"");
        check("Not enough mana (needs 2 more)".equals(c.cmdWhy), "said plainly: " + c.cmdWhy);
        Run s = run("castable-chain-short.state", false, "Cast Sign in Blood", false, "auto", 0, null);
        System.out.println("  short: " + describe(s));
        check(s.option != null && !CastableTests.affordable(s.option) && Boolean.FALSE.equals(maybe(s.option)), "the chain's B G U has one B: Sign in Blood not affordable, no \"?\"");
        check("Not enough mana of the right colours".equals(s.cmdWhy), "the colour reason: " + s.cmdWhy);
        JsonObject anje = s.firstPriority == null ? null : option(s.firstPriority, "Cast Anje Falkenrath");
        check(anje != null && "Not enough mana (needs 1 more; no untapped source of yours makes red)".equals(ScriptPolicy.str(anje, "reason")),
                "Anje: no red source: " + (anje == null ? null : ScriptPolicy.str(anje, "reason")));
    }

    /** One filter land (Sunken Ruins' {U/B}, paid by Island) was already fine: still affordable. */
    static void hybridFilter() throws Exception {
        Run r = run("castable-chain-hybridfilter.state", false, "Cast Sign in Blood", false, "auto", 0, null);
        System.out.println("  " + describe(r));
        check(r.option != null && CastableTests.affordable(r.option), "Sign in Blood is affordable with Island + Sunken Ruins");
    }

    /** The wording when the game can't be sure (CastWhy.unsure). */
    static void unsureWording() {
        check("Might not be enough mana (looks 1 short)".equals(CastWhy.unsure("Not enough mana (needs 1 more)")), "needs 1 more -> looks 1 short");
        check("Might not be enough mana (looks 2 short; no untapped source of yours makes red)".equals(
                CastWhy.unsure("Not enough mana (needs 2 more; no untapped source of yours makes red)")), "with the colour note");
        check("Might not be enough mana of the right colours".equals(CastWhy.unsure("Not enough mana of the right colours")), "the colour case");
        check("No legal targets".equals(CastWhy.unsure("No legal targets")), "other reasons unchanged");
    }

    /** The AI seat (Opponent) holds the board of castable-mothman-ai-commander.state: does it cast The Wise Mothman? */
    static boolean aiCasts(String state) throws Exception { return aiCasts(state, true, MOTH, null); }

    /** Does the AI seat (Opponent) put this card onto the battlefield before turn 2? log (optional) gets Forge's game log. */
    static boolean aiCasts(String state, boolean commander, String name, List<String> log) throws Exception {
        MechanicsQaTests.Recorder you = new MechanicsQaTests.Recorder(new ArrayList<>()) {
            @Override
            protected JsonObject decide(JsonObject d) {
                if ("priority".equals(str(d, "kind")) && d.has("state") && EngineQaTests.turn(d) >= 2) {
                    JsonObject r = new JsonObject(); r.addProperty("concede", true); return r;
                }
                return super.decide(d);
            }
        };
        MechanicsQaTests.play(state, commander, null, null, you, null, 120);
        if (log != null) synchronized (you.received()) {
            for (JsonObject m : you.received()) if (m.has("log") && m.get("log").isJsonArray())
                for (JsonElement e : m.getAsJsonArray("log")) log.add(e.isJsonPrimitive() ? e.getAsString() : e.toString());
        }
        return LiveTests.has(you, m -> m.has("state") && LiveTests.creatures(m, "Opponent").contains(name));
    }

    // ------------------------------------------------------------------ 0.2.4: AI seats, tax, multikicker, colour prompts, keep-open

    /** Forge's log lines that mean a payment was started and not finished. */
    static boolean halfPaid(List<String> log) {
        for (String l : log) if (l.contains("could not be put on the stack")) return true;
        return false;
    }

    /**
     * AI seats (Forge patch in ComputerUtilMana, "chained filters"): the AI casts The Wise Mothman on the player's board and
     * every variant, and Anje Falkenrath through two Signets, and each payment completes (no spell sent back to hand).
     */
    static void aiCasts() throws Exception {
        for (String v : new String[] { "", "-tower", "-orchard", "-path", "-swamp", "-forest" }) {
            List<String> log = new ArrayList<>();
            boolean cast = aiCasts("castable-mothman-ai" + v + "-commander.state", true, MOTH, log);
            System.out.println("  ai" + v + ": cast=" + cast + " " + manaLines(log));
            check(cast && !halfPaid(log), "AI" + v + ": casts The Wise Mothman and the payment completes");
        }
        List<String> log = new ArrayList<>();
        boolean anje = aiCasts("castable-chain-signets-ai.state", false, "Anje Falkenrath", log);
        System.out.println("  signets: cast=" + anje + " " + manaLines(log));
        check(anje && !halfPaid(log), "AI casts Anje Falkenrath through Island -> Izzet Signet -> Rakdos Signet, payment complete");
        List<String> tax = new ArrayList<>();
        boolean kheru = aiCasts("castable-chain-tax-ai.state", false, "Kheru Lich Lord", tax);
        System.out.println("  tax: cast=" + kheru + " " + manaLines(tax));
        check(kheru && !halfPaid(tax), "AI pays {3}{B}{G}{U} (Mothman with {2} tax) with both filter lands");
        // PayAudit 0.2.4 P2 (a free {T}: Add {C} beside a costed multi-mana ability) and P5 (Phyrexian pips by life)
        String[][] audit = { { "castable-chain-quarry-ai.state", "Yotian Soldier" }, { "castable-chain-baxter-ai.state", "Steel Hellkite" },
                { "castable-chain-phyrexian-ai.state", "Thundering Tanadon" } };
        for (String[] a : audit) {
            List<String> l = new ArrayList<>();
            boolean c = aiCasts(a[0], false, a[1], l);
            System.out.println("  " + a[0] + ": cast=" + c + " " + manaLines(l));
            check(c && !halfPaid(l), a[0] + ": AI casts " + a[1] + " and the payment completes");
        }
    }

    /** What really can't be paid: the AI doesn't start the payment (no spell sent back to hand, nothing tapped). */
    static void aiNotPayable() throws Exception {
        for (String st : new String[] { "castable-chain-cycle-ai.state", "castable-chain-short-ai.state" }) {
            List<String> log = new ArrayList<>();
            aiCasts(st, false, "Anje Falkenrath", log);
            boolean cast = false, mana = false;
            for (String l : log) {
                if (l.contains("cast Anje Falkenrath") || l.contains("cast Sign in Blood")) cast = true;
                if (l.startsWith("Mana:")) mana = true;
            }
            System.out.println("  " + st + ": cast=" + cast + " tapped=" + mana + " halfPaid=" + halfPaid(log));
            check(!cast && !mana && !halfPaid(log), st + ": the AI starts no payment it can't finish");
        }
    }

    static String manaLines(List<String> log) {
        List<String> out = new ArrayList<>();
        for (String l : log) if (l.startsWith("Mana:") || l.contains("could not be put")) out.add(l.replaceAll(" - .*", ""));
        return out.toString();
    }

    /** PayAudit 0.2.4 P2 / P5 boards for the human seat: affordable, and Auto pays (Forge's patched planner or ChainPay). */
    static void auditBoards() throws Exception {
        Run q = run("castable-chain-quarry.state", false, "Cast Unstable Molecule Suit", true, "auto", 0, m -> onBattlefield(m, "Unstable Molecule Suit"));
        print(q);
        check(q.option != null && CastableTests.affordable(q.option) && q.done, "P2 Crystal Quarry: {3} affordable and paid by Auto");
        Run p = run("castable-chain-phyrexian.state", false, "Cast Act of Aggression", true, "auto", 0,
                m -> LiveTests.creatures(m, "You").contains("Grizzly Bears"));
        print(p);
        check(p.option != null && CastableTests.affordable(p.option) && p.firstPay != null && option(p.firstPay, "Auto") != null,
                "P5 Act of Aggression: affordable, Auto offered");
        check(p.done, "P5: Auto paid (life for the Phyrexian pips) and the Bears changed sides");
    }

    /** Commander tax stand-in: Kheru Lich Lord ({3}{B}{G}{U} = Mothman cast a second time) is affordable and Auto pays it. */
    static void tax() throws Exception {
        Run r = run("castable-chain-tax.state", false, "Cast Kheru Lich Lord", true, "auto", 0, creature("Kheru Lich Lord"));
        print(r);
        check(r.option != null && CastableTests.affordable(r.option) && r.cmdWhy == null, "{3}{B}{G}{U} with both filter lands: affordable");
        check(r.done, "Auto cast Kheru Lich Lord");
    }

    static boolean onBattlefield(JsonObject m, String name) {
        JsonObject p = LiveTests.playerIn(m, "You");
        if (p == null) return false;
        for (JsonElement e : p.getAsJsonArray("battlefield")) if (name.equals(ScriptPolicy.str(e.getAsJsonObject(), "name"))) return true;
        return false;
    }

    /** Multikicker (CastBack.affordableTimes) on a chained board: Everflowing Chalice offers up to 2 kicks and Auto pays them. */
    static void multikicker() throws Exception {
        Run r = run("castable-chain-multikicker.state", false, "Cast Everflowing Chalice", true, "auto", 2, m -> onBattlefield(m, "Everflowing Chalice"));
        print(r);
        check(r.affordableMax != null && r.affordableMax == 2, "multikicker: up to 2 with both filter lands: " + r.affordableMax);
        check(r.done, "Auto paid {4} for two kicks");
    }

    /** Auto never stops to ask "Select Mana to Produce" when an any-colour source pays a filter's {1}. */
    static void noColourPrompt() throws Exception {
        for (String v : new String[] { "bobble", "tower", "orchard", "path" }) {
            Run r = run("castable-mothman-" + v + "-commander.state", true, "Cast " + MOTH, true, "auto", 0, creature(MOTH));
            List<String> asked = new ArrayList<>();
            for (String n : r.notes) if (n.contains("Select Mana to Produce")) asked.add(n);
            System.out.println("  " + v + ": done=" + r.done + " colour questions=" + asked);
            check(r.done && asked.isEmpty(), v + ": Auto cast it without asking for a colour");
        }
    }

    /**
     * SmartPay keep-open with a filter land on the board (castable-chain-holdup.state): the "This leaves you unable to cast
     * Counterspell" warning matches what is really left (with a filter land left, ChainPay is asked before warning).
     */
    static void holdUp() throws Exception {
        HoldUpTests.Seen a = HoldUpTests.castRager("castable-chain-holdup.state", "Counterspell", "smart");
        List<String> u = a.untapped();
        long islands = u.stream().filter("Island"::equals).count();
        boolean castable = islands >= 2 || (islands >= 1 && u.contains("Darkwater Catacombs") && u.size() >= 3);
        boolean warned = a.pay().has("holdWarning");
        System.out.println("  untapped=" + u + " Counterspell castable=" + castable + " warning=" + a.pay().get("holdWarning"));
        check(warned == !castable, "the warning matches what is left: castable=" + castable + " warning=" + a.pay().get("holdWarning"));
    }

    /**
     * AI-only Commander pods with Mutant Menace (The Wise Mothman; Darkwater Catacombs, Overflowing Basin, Signets) as P1 and
     * three random precons (seeded): no stall, error, odd ending or exception; prints whether Mothman was cast. Slow: only
     * when named. env CHAIN_PODS (games, default 4), CHAIN_POD_THREADS (default 2), CHAIN_POD_MAXTURNS (default 120).
     * Forge prints "cost was not paid" for a payment it started and could not finish: count those lines in the output.
     */
    static void aiMutantMenacePods() throws Exception {
        int games = Integer.parseInt(System.getenv().getOrDefault("CHAIN_PODS", "4"));
        int threads = Integer.parseInt(System.getenv().getOrDefault("CHAIN_POD_THREADS", "2"));
        int maxTurns = Integer.parseInt(System.getenv().getOrDefault("CHAIN_POD_MAXTURNS", "120"));
        List<String> precons = LiveGame.preconNames();
        String mm = null;
        for (String n : precons) if (n.startsWith("Mutant Menace")) mm = n;
        check(mm != null, "the Mutant Menace precon is there");
        final String menace = mm;
        List<String> problems = java.util.Collections.synchronizedList(new ArrayList<>());
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
        List<java.util.concurrent.Future<?>> fs = new ArrayList<>();
        for (int g = 0; g < games; g++) {
            final int game = g;
            fs.add(pool.submit(() -> {
                java.util.Random rnd = new java.util.Random(7100 + game);
                List<String> decks = new ArrayList<>(List.of(menace));
                while (decks.size() < 4) { String d = precons.get(rnd.nextInt(precons.size())); if (!decks.contains(d)) decks.add(d); }
                QueueChannel[] pair = QueueChannel.pair();
                WatchMode w = WatchMode.register(pair[0]);
                w.apply(com.google.gson.JsonParser.parseString("{\"watch\":{\"speed\":\"instant\",\"showHands\":false}}").getAsJsonObject());
                List<JsonObject> errors = java.util.Collections.synchronizedList(new ArrayList<>());
                long[] gap = { 0, 0, System.currentTimeMillis() };
                int[] lastTurn = { 0 };
                Thread client = new Thread(() -> {
                    while (true) {
                        JsonObject m = pair[1].receive();
                        if (m == null) return;
                        long now = System.currentTimeMillis();
                        if (now - gap[2] > gap[0]) { gap[0] = now - gap[2]; gap[1] = lastTurn[0]; }
                        gap[2] = now;
                        if (m.has("state") && m.get("state").isJsonObject() && m.getAsJsonObject("state").has("turn"))
                            lastTurn[0] = m.getAsJsonObject("state").get("turn").getAsInt();
                        String type = ScriptPolicy.str(m, "type");
                        if ("error".equals(type) || "autoDecided".equals(type) || ("notice".equals(type) && m.toString().contains("long time"))) errors.add(m);
                        if ("gameOver".equals(type)) return;
                    }
                }, "chain-pod-client-" + game);
                client.setDaemon(true);
                client.start();
                List<LiveGame.Seat> seats = new ArrayList<>();
                String[] names = { "P1", "P2", "P3", "P4" };
                for (int i = 0; i < 4; i++) seats.add(new LiveGame.Seat(names[i], decks.get(i), i == 0 ? pair[0] : null));
                long t0 = System.currentTimeMillis();
                JsonObject r;
                try {
                    r = LiveGame.play(LiveTests.decksDir(), seats, 7100 + game, null, forge.game.GameType.Commander, maxTurns, 0);
                } catch (Exception e) {
                    problems.add("game " + game + " " + decks + ": exception " + e);
                    e.printStackTrace(System.out);
                    return;
                }
                try { client.join(10000); } catch (InterruptedException ignored) { }
                JsonObject cast = r.has("cast") ? r.getAsJsonObject("cast") : new JsonObject();
                String p1 = cast.has("P1") ? cast.get("P1").toString() : "[]";
                System.out.println("  game " + game + " seed " + (7100 + game) + " " + decks + ": winner=" + ScriptPolicy.str(r, "winner")
                        + " turns=" + r.get("turns") + " minutes=" + (System.currentTimeMillis() - t0) / 60000.0 + " maxGapS=" + gap[0] / 1000.0
                        + " errors=" + errors.size() + " P1 cast Mothman=" + p1.contains(MOTH) + " P1 spells=" + p1);
                if (gap[0] > 60_000) problems.add("game " + game + ": stall " + gap[0] / 1000 + " s at turn " + gap[1]);
                if (r.has("timedOut") || r.has("stoppedBy")) problems.add("game " + game + ": ended oddly " + r.get("stoppedBy") + " " + r.get("timedOut"));
                if (!errors.isEmpty()) problems.add("game " + game + ": " + errors.size() + " error/notice messages, first " + errors.get(0));
            }));
        }
        for (var f : fs) f.get();
        pool.shutdown();
        System.out.println("  POD PROBLEMS (" + problems.size() + "): " + problems);
        check(problems.isEmpty(), "no stall, odd ending, exception or error: " + problems);
    }

    /**
     * Probe: env CHAIN_PROBE = scenario, CHAIN_MODE = look|auto|manual|ai, CHAIN_WANT = option label start,
     * CHAIN_ORDER = comma list for manual, CHAIN_X = the X to choose (default 1), CHAIN_STOPS = 0 for no smart stops, MTGAR_CHAINPAY=false for Forge's check only.
     */
    static void probe() throws Exception {
        String state = System.getenv().getOrDefault("CHAIN_PROBE", "castable-mothman-bobble-commander.state");
        String mode = System.getenv().getOrDefault("CHAIN_MODE", "auto");
        SMART_STOPS = !"0".equals(System.getenv("CHAIN_STOPS"));
        if (mode.equals("ai")) {
            String name = System.getenv().getOrDefault("CHAIN_WANT", MOTH);
            List<String> log = new ArrayList<>();
            System.out.println("  AI casts " + name + ": " + aiCasts(state, state.contains("commander"), name, log));
            for (String l : log) System.out.println("    log " + l);
            check(true, "probe");
            return;
        }
        String want = System.getenv().getOrDefault("CHAIN_WANT", "Cast " + MOTH);
        String[] order = System.getenv().getOrDefault("CHAIN_ORDER", "Darkwater Catacombs,Island,Overflowing Basin,Strength Bobblehead").split(",");
        int x = Integer.parseInt(System.getenv().getOrDefault("CHAIN_X", "1"));
        Run r = run(state, state.contains("commander"), want, !mode.equals("look"), mode, x, null, order);
        JsonObject last = null;
        synchronized (r.received) { for (JsonObject m : r.received) if (m.has("state")) last = m; }
        if (last != null) System.out.println("    last battlefield: " + MechanicsQaTests.names(LiveTests.playerIn(last, "You").getAsJsonArray("battlefield"))
                + " pool=" + LiveTests.manaPool(last, "You"));
        synchronized (r.received) {
            for (JsonObject m : r.received) if (m.has("log") && m.get("log").isJsonArray())
                for (JsonElement e : m.getAsJsonArray("log")) System.out.println("    log " + (e.isJsonPrimitive() ? e.getAsString() : e.toString()));
        }
        System.out.println("  " + state + " " + mode + ": " + describe(r));
        for (String n : r.notes) System.out.println("    " + n);
        if (r.firstPriority != null) for (String o : options(r.firstPriority)) System.out.println("    option: " + o);
        check(true, "probe");
    }

    /** Every non-mana priority option: "label | affordable | maybe | reason", and each hand card's cantCast. */
    static List<String> options(JsonObject d) {
        List<String> out = new ArrayList<>();
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (o.has("mana") || !o.has("card")) continue;
            out.add(ScriptPolicy.str(o, "label") + " | affordable=" + CastableTests.affordable(o) + " | maybe=" + maybe(o)
                    + " | reason=" + ScriptPolicy.str(o, "reason"));
        }
        JsonObject me = LiveTests.playerIn(d, "You");
        if (me != null && me.has("hand")) for (JsonElement e : me.getAsJsonArray("hand"))
            out.add("hand " + ScriptPolicy.str(e.getAsJsonObject(), "name") + " cantCast=" + CastableTests.cantCast(e.getAsJsonObject()));
        return out;
    }
}
