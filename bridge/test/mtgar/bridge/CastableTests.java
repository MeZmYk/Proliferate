// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.LiveTests.check;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * R16 castable (owner report: "Jaya's Immolating Inferno isn't glowing; I have 4 Mountains, a dual and 6 Treasures"):
 * which hand cards are offered / affordable (Treasures and other any-colour sources count), the X maximum, auto-pay order
 * (lands before Treasures), and the plain-English reason a hand card can't be cast ("cantCast" in the state).
 * Scenarios: bridge/scenarios/castable-*.state. Report: docs/QA-R14/r16-castable.md.
 */
final class CastableTests {
    private CastableTests() {}

    static final String JAYA = "Jaya's Immolating Inferno";

    /** A Recorder that plays with smart stops on (as the table does). */
    static MechanicsQaTests.Recorder smart(String... intents) {
        List<JsonObject> list = new ArrayList<>();
        for (String s : intents) list.add(com.google.gson.JsonParser.parseString(s.replace('\'', '"')).getAsJsonObject());
        return new MechanicsQaTests.Recorder(list) {
            @Override
            public synchronized JsonObject onMessage(JsonObject msg) {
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
        };
    }

    /** Every decision "You" was sent (priority included), in order. */
    static List<JsonObject> decisions(ScriptPolicy p) {
        List<JsonObject> out = new ArrayList<>();
        synchronized (p.received()) { for (JsonObject m : p.received()) if ("decision".equals(ScriptPolicy.str(m, "type"))) out.add(m); }
        return out;
    }

    /** The first priority question of this turn and step (null if none). */
    static JsonObject priority(ScriptPolicy p, int turn, String phase) {
        for (JsonObject d : decisions(p))
            if ("priority".equals(ScriptPolicy.str(d, "kind")) && d.has("state") && EngineQaTests.turn(d) == turn
                    && phase.equals(ScriptPolicy.str(d.getAsJsonObject("state"), "phase"))) return d;
        return null;
    }

    /** The hand card of "You" with this name in a message's state (null if none). */
    static JsonObject handCard(JsonObject m, String name) {
        JsonObject me = LiveTests.playerIn(m, "You");
        if (me == null || !me.has("hand")) return null;
        for (JsonElement e : me.getAsJsonArray("hand")) if (name.equals(ScriptPolicy.str(e.getAsJsonObject(), "name"))) return e.getAsJsonObject();
        return null;
    }

    static String cantCast(JsonObject card) { return card == null || !card.has("cantCast") ? null : card.get("cantCast").getAsString(); }

    /** The priority option that casts this card (null if none). */
    static JsonObject castOption(JsonObject d, String name) {
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (ScriptPolicy.str(o, "label").startsWith("Cast " + name)) return o;
        }
        return null;
    }

    static boolean affordable(JsonObject o) { return o != null && !(o.has("affordable") && !o.get("affordable").getAsBoolean()); }

    static Integer affordableMax(ScriptPolicy p) {
        Integer est = null;
        for (JsonObject d : decisions(p)) if ("number".equals(ScriptPolicy.str(d, "kind")) && d.has("affordableMax")) est = d.get("affordableMax").getAsInt();
        return est;
    }

    /**
     * (a) The owner's board on HIS main phase, with a legendary creature (Krenko): Jaya's Immolating Inferno is offered
     * and affordable (it glows), the X question says up to 9 (4 Mountains + Sacred Foundry + 6 Treasures = 11, minus RR),
     * and X = 3 is paid with the five lands: every Treasure stays.
     */
    static void jayaWithLegend() throws Exception {
        MechanicsQaTests.Recorder you = smart(
                "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Jaya'}", "{'kind':'number','number':3}",
                "{'kind':'target','pick':'Opponent'}", "{'concede':true,'if':{'turn':2}}");
        MechanicsQaTests.play("castable-jaya.state", false, null, null, you, null, 120);
        JsonObject first = priority(you, 1, "MAIN1");
        check(first != null, "You had priority in your main phase");
        JsonObject o = first == null ? null : castOption(first, JAYA);
        System.out.println("  option: " + (o == null ? null : ScriptPolicy.str(o, "label") + " affordable=" + affordable(o)) + "; cantCast=" + (first == null ? null : cantCast(handCard(first, JAYA))));
        check(o != null && affordable(o), "Jaya's Immolating Inferno is offered and affordable (it glows)");
        check(first != null && cantCast(handCard(first, JAYA)) == null, "no cantCast reason on a castable card");
        Integer est = affordableMax(you);
        check(est != null && est == 9, "X up to 9 is affordable (11 mana - RR): " + est);
        JsonObject fin = MechanicsQaTests.last(you);
        int treasures = PlayZoneTests.zoneCount(fin, "You", "battlefield", "Treasure Token");
        System.out.println("  after X=3: Treasures left " + treasures + ", Opponent life " + LiveTests.life(fin, "Opponent"));
        check(LiveTests.life(fin, "Opponent") == 17, "Jaya's dealt 3 to the Opponent");
        check(treasures == 6, "auto-pay used the lands and kept all 6 Treasures: " + treasures);
    }

    /** (b) No legendary creature or planeswalker: not offered, and the hand card says why. */
    static void jayaWithoutLegend() throws Exception {
        MechanicsQaTests.Recorder you = smart("{'concede':true,'kind':'priority','if':{'turn':1,'phase':'MAIN1'}}");
        MechanicsQaTests.play("castable-jaya-nolegend.state", false, null, null, you, null, 120);
        JsonObject first = priority(you, 1, "MAIN1");
        check(first != null, "You had priority in your main phase (a land to play)");
        String why = first == null ? null : cantCast(handCard(first, JAYA));
        System.out.println("  Jaya's offered: " + (first != null && castOption(first, JAYA) != null) + "; cantCast=" + why);
        check(first != null && castOption(first, JAYA) == null, "Jaya's Immolating Inferno is not offered");
        check("Legendary sorcery: you need a legendary creature or planeswalker".equals(why), "the reason names the legendary rule: " + why);
        check(first != null && cantCast(handCard(first, "Mountain")) == null, "the playable Mountain has no reason");
    }

    /**
     * (c) The opponent's turn, Krenko out: the sorcery says "sorcery speed" in the states "You" gets during that turn
     * (no question needed), Lightning Bolt (castable) has no reason; on your own next turn Jaya's is offered.
     */
    static void jayaOpponentsTurn() throws Exception {
        MechanicsQaTests.Recorder you = smart(
                "{'kind':'priority','if':{'turn':3,'phase':'MAIN1'},'pick':'Pass'}", "{'concede':true,'if':{'turn':3}}");
        MechanicsQaTests.play("castable-jaya-oppturn.state", false, null, null, you, null, 120);
        String during = null, bolt = "unset";
        synchronized (you.received()) {
            for (JsonObject m : you.received()) {
                if (!m.has("state") || EngineQaTests.turn(m) != 2) continue;
                String w = cantCast(handCard(m, JAYA));
                if (w != null) { during = w; bolt = cantCast(handCard(m, "Lightning Bolt")); }
            }
        }
        System.out.println("  opponent's turn: Jaya's cantCast=" + during + "; Lightning Bolt cantCast=" + bolt);
        check(during != null && during.startsWith("Sorcery speed"), "Jaya's says sorcery speed on the opponent's turn: " + during);
        check(bolt == null, "Lightning Bolt (an instant) has no reason: " + bolt);
        JsonObject mine = priority(you, 3, "MAIN1");
        JsonObject o = mine == null ? null : castOption(mine, JAYA);
        check(o != null && affordable(o), "on your own main phase Jaya's is offered and affordable");
    }

    /**
     * Treasures, Birds of Paradise and a Gold token count toward "affordable": 1 Mountain + 4 Treasures + Birds + Gold = 7.
     * Lava Axe (5) and Shivan Dragon ({4}{R}{R}) are affordable only through them; Bogardan Hellkite (8) is offered with
     * "Not enough mana (needs 1 more)"; Jaya's X up to 5, and X = 5 is paid (every source used).
     */
    static void treasureAffordable() throws Exception {
        MechanicsQaTests.Recorder you = smart(
                "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Jaya'}", "{'kind':'number','number':5}",
                "{'kind':'target','pick':'Opponent'}", "{'concede':true,'if':{'turn':2}}");
        MechanicsQaTests.play("castable-treasure.state", false, null, null, you, null, 120);
        JsonObject first = priority(you, 1, "MAIN1");
        check(first != null, "You had priority in your main phase");
        if (first == null) return;
        JsonObject axe = castOption(first, "Lava Axe"), dragon = castOption(first, "Shivan Dragon"), kite = castOption(first, "Bogardan Hellkite");
        System.out.println("  Lava Axe " + affordable(axe) + ", Shivan Dragon " + affordable(dragon) + ", Bogardan Hellkite " + affordable(kite)
                + " reason=" + (kite == null ? null : ScriptPolicy.str(kite, "reason")) + " cantCast=" + cantCast(handCard(first, "Bogardan Hellkite")));
        check(affordable(axe), "Lava Axe is affordable through Treasures / Birds / Gold");
        check(affordable(dragon), "Shivan Dragon ({4}{R}{R}) is affordable through them");
        check(kite != null && !affordable(kite), "Bogardan Hellkite (8) is offered but not affordable");
        check(kite != null && "Not enough mana (needs 1 more)".equals(ScriptPolicy.str(kite, "reason")), "its reason says how much is missing");
        check("Not enough mana (needs 1 more)".equals(cantCast(handCard(first, "Bogardan Hellkite"))), "the hand card says the same");
        Integer est = affordableMax(you);
        check(est != null && est == 5, "Jaya's X up to 5 (7 mana - RR): " + est);
        check(LiveTests.life(MechanicsQaTests.last(you), "Opponent") == 15, "X = 5 was paid and dealt 5");
    }

    /**
     * The commander in the command zone: Mountain + Arcane Signet + Treasure (3 usable) and 3 Powerstones (their mana can't
     * cast a nonartifact spell): Krenko ({2}{R}{R}) is offered as not affordable, "needs 1 more"; with a second Treasure it
     * is affordable (it glows).
     */
    static void commanderAffordable() throws Exception {
        MechanicsQaTests.Recorder you = smart("{'concede':true,'kind':'priority','if':{'turn':1,'phase':'MAIN1'}}");
        MechanicsQaTests.play("castable-commander.state", true, null, null, you, null, 120);
        JsonObject first = priority(you, 1, "MAIN1");
        check(first != null, "You had priority in your main phase");
        JsonObject k = first == null ? null : castOption(first, "Krenko, Mob Boss");
        String cmdWhy = null;
        if (first != null) for (JsonElement e : LiveTests.playerIn(first, "You").getAsJsonArray("commanders"))
            if (e.getAsJsonObject().has("cantCast")) cmdWhy = e.getAsJsonObject().get("cantCast").getAsString();
        System.out.println("  Krenko affordable=" + affordable(k) + " reason=" + (k == null ? null : ScriptPolicy.str(k, "reason")) + " commanders.cantCast=" + cmdWhy);
        check(k != null && !affordable(k), "Krenko is offered but not affordable (Powerstone mana can't cast it)");
        check(k != null && "Not enough mana (needs 1 more)".equals(ScriptPolicy.str(k, "reason")), "needs 1 more");
        check("Not enough mana (needs 1 more)".equals(cmdWhy), "the commander entry carries the reason too: " + cmdWhy);

        MechanicsQaTests.Recorder you2 = smart("{'concede':true,'kind':'priority','if':{'turn':1,'phase':'MAIN1'}}");
        MechanicsQaTests.play("castable-commander2.state", true, null, null, you2, null, 120);
        JsonObject first2 = priority(you2, 1, "MAIN1");
        JsonObject k2 = first2 == null ? null : castOption(first2, "Krenko, Mob Boss");
        System.out.println("  with 2 Treasures: Krenko affordable=" + affordable(k2));
        check(k2 != null && affordable(k2), "with a second Treasure Krenko is affordable from the command zone");
    }

    /**
     * More reasons: Flame Slash with no creature anywhere: "No legal targets"; Aleatory quotes its own condition; after the
     * land drop the other Mountain: "You already played a land this turn"; the opponent's Gaddock Teeg: Lava Axe "Gaddock
     * Teeg stops you casting this right now". Playable cards carry no reason.
     */
    static void reasons() throws Exception {
        MechanicsQaTests.Recorder you = smart(
                "{'kind':'priority','if':{'stack':'empty'},'pick':'Play Mountain'}", "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Shock'}",
                "{'kind':'target','pick':'Opponent'}", "{'concede':true,'kind':'priority','if':{'turn':3}}");
        MechanicsQaTests.play("castable-reasons.state", false, null, null, you, null, 120);
        JsonObject first = priority(you, 1, "MAIN1");
        check(first != null, "You had priority in your main phase");
        if (first == null) return;
        String slash = cantCast(handCard(first, "Flame Slash"));
        System.out.println("  first priority: Flame Slash=" + slash + " Shock=" + cantCast(handCard(first, "Shock")) + " Bolt=" + cantCast(handCard(first, "Lightning Bolt")));
        check("No legal targets".equals(slash), "Flame Slash: no legal targets: " + slash);
        String ale = cantCast(handCard(first, "Aleatory"));
        System.out.println("  Aleatory=" + ale);
        check(ale != null && ale.startsWith("Only when its condition is met: \"Cast Aleatory only during combat after blockers are declared.\""), "Aleatory quotes its own condition: " + ale);
        check(cantCast(handCard(first, "Shock")) == null && cantCast(handCard(first, "Lightning Bolt")) == null, "Shock and Bolt are castable: no reason");
        String land = null;
        synchronized (you.received()) {
            for (JsonObject m : you.received()) {
                if (!m.has("state") || EngineQaTests.turn(m) != 1) continue;
                if (LiveTests.hand(m, "You").stream().filter("Mountain"::equals).count() == 1 && land == null) land = cantCast(handCard(m, "Mountain"));
            }
        }
        System.out.println("  after the land drop: Mountain=" + land);
        check("You already played a land this turn".equals(land), "the second Mountain: already played a land: " + land);

        // a "can't be cast" effect names its card (states are coalesced, so this is checked at the first priority)
        MechanicsQaTests.Recorder you2 = smart("{'concede':true,'kind':'priority','if':{'turn':1,'phase':'MAIN1'}}");
        MechanicsQaTests.play("castable-stopper.state", false, null, null, you2, null, 120);
        JsonObject p2 = priority(you2, 1, "MAIN1");
        String axe = p2 == null ? null : cantCast(handCard(p2, "Lava Axe"));
        System.out.println("  Gaddock Teeg: Lava Axe=" + axe + " Shock=" + (p2 == null ? null : cantCast(handCard(p2, "Shock"))));
        check("Gaddock Teeg stops you casting this right now".equals(axe), "Lava Axe names Gaddock Teeg: " + axe);
        check(p2 != null && cantCast(handCard(p2, "Shock")) == null, "Shock stays castable");
    }

    /** Probe: dump what "You" was asked in a scenario (env CASTABLE_PROBE = state file). */
    static void probe() throws Exception {
        String state = System.getenv().getOrDefault("CASTABLE_PROBE", "castable-jaya.state");
        MechanicsQaTests.Recorder you = smart(
                "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Jaya'}", "{'kind':'number','number':3}",
                "{'kind':'target','pick':'Opponent'}", "{'concede':true,'if':{'turn':3}}");
        MechanicsQaTests.play(state, state.contains("commander"), null, null, you, null, 120);
        MechanicsQaTests.dump("You", you);
        synchronized (you.received()) {
            String lastWhy = null;
            for (JsonObject m : you.received()) {
                if (!m.has("state")) continue;
                JsonObject me = LiveTests.playerIn(m, "You");
                if (me == null || !me.has("hand")) continue;
                StringBuilder sb = new StringBuilder();
                for (JsonElement e : me.getAsJsonArray("hand")) { JsonObject c = e.getAsJsonObject(); if (c.has("cantCast")) sb.append(ScriptPolicy.str(c, "name")).append("=").append(ScriptPolicy.str(c, "cantCast")).append("; "); }
                String w = "T" + m.getAsJsonObject("state").get("turn") + " " + ScriptPolicy.str(m.getAsJsonObject("state"), "phase") + " " + sb;
                if (!w.equals(lastWhy)) System.out.println("  cantCast " + w);
                lastWhy = w;
            }
        }
        check(true, "probe");
    }
}
