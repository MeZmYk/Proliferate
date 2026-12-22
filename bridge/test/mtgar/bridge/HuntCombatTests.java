package mtgar.bridge;

import static mtgar.bridge.BoardsQaTests.*;
import static mtgar.bridge.LiveTests.check;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * 0.3.3 hunt batches 1 and 2: attacker piles, damage doublers, Sieges. Each entry of TESTS: name, "always" or "named" (runs only when named).
 *   damageForecast   batch 2 #15: what the block screen and the stop after blocks are told about each attacker's damage is what Forge then
 *                    deals (doublers, triplers, +2, prevention, Fog, Pariah's Shield, trample, double strike), and the forecast uses nothing up
 *   damageNotLethal  batch 2 #15, the other way: prevented damage, infect and a life total that can't change are never called lethal
 *   siegeProtector   batch 2 #21: an attack on a Siege you protect stops you like one on you; one on your own Siege doesn't
 */
final class HuntCombatTests {
    private HuntCombatTests() {}

    static final String[][] TESTS = {
        { "damageForecast", "always" },
        { "damageNotLethal", "always" },
        { "siegeProtector", "always" },
    };

    static void run(String name) throws Exception {
        switch (name) {
            case "damageForecast" -> damageForecast();
            case "damageNotLethal" -> damageNotLethal();
            case "siegeProtector" -> siegeProtector();
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }

    /** What you saw in one attack: your stops, the attackers as sent while they attacked, your life after combat. */
    private static final class Seen {
        final List<String> stops = new ArrayList<>();
        final List<JsonObject> attackers = new ArrayList<>();   // of the last state before damage
        boolean cantLoseLife, blockAsked, siegeGone;           // siegeGone: 6 damage defeated the 3-defense Siege
        String attackOptions = "never asked";
        int life = Integer.MIN_VALUE;
        String hits(int i) { return i < attackers.size() ? String.valueOf(attackers.get(i).get("hits")) : "no attacker"; }
        String stopWith(String text) { for (String s : stops) if (s.contains(text)) return s; return null; }
    }

    private static List<String> lines(int active, String[] battlefields, int life, String... extra) {
        List<String> l = new ArrayList<>(List.of("turn=2", "activeplayer=p" + active, "activephase=MAIN1", "removesummoningsickness=true"));
        for (int i = 0; i < battlefields.length; i++) {
            l.add("p" + i + "life=" + (i == 0 ? life : 40));
            l.add("p" + i + "hand=" + (i == 0 ? "Fog" : ""));
            l.add("p" + i + "battlefield=" + battlefields[i] + (i == 0 ? ";Forest" : ";Wastes"));
            l.add("p" + i + "library=" + LIB);
        }
        l.addAll(List.of(extra));
        return l;
    }

    private static String labels(JsonObject d) {
        StringBuilder b = new StringBuilder();
        for (JsonElement e : d.getAsJsonArray("options")) b.append(ScriptPolicy.str(e.getAsJsonObject(), "label")).append(" | ");
        return b.toString();
    }

    private static JsonObject matching(JsonObject d, String labelRegex) {
        List<Integer> ids = new ArrayList<>();
        for (JsonElement e : d.getAsJsonArray("options")) if (ScriptPolicy.str(e.getAsJsonObject(), "label").matches(labelRegex)) ids.add(e.getAsJsonObject().get("id").getAsInt());
        return pick(d, ids.stream().mapToInt(i -> i).toArray());
    }

    /** The player before you attacks as `attack` says (an option label regex); you block as `block` says and pass with Fog in hand. */
    private static Seen attack(List<String> sc, String attack, String block, boolean castFog) throws Exception {
        Seen seen = new Seen();
        boolean three = sc.stream().anyMatch(s -> s.startsWith("p2life"));
        Bot you = new Bot(d -> {
            if (d.has("state") && turn(d) > 2) return concede();
            if (ScriptPolicy.str(d, "prompt").contains("protect")) return pick(d, Math.max(0, opt(d, "Bob")));
            if (is(d, "block")) { seen.blockAsked = true; return block == null ? null : matching(d, block); }
            if (is(d, "priority")) {
                if (d.has("stop")) seen.stops.add(phase(d) + ": " + ScriptPolicy.str(d, "stop"));
                if (castFog && phase(d).equals("COMBAT_DECLARE_BLOCKERS") && opt(d, "Cast Fog") >= 0) return pick(d, opt(d, "Cast Fog"));
            }
            return null;
        }) {
            @Override
            public synchronized JsonObject onMessage(JsonObject m) {
                if (m.has("state")) {
                    JsonObject s = m.getAsJsonObject("state");
                    String ph = ScriptPolicy.str(s, "phase");
                    if (s.has("combat") && (ph.equals("COMBAT_DECLARE_ATTACKERS") || ph.equals("COMBAT_DECLARE_BLOCKERS"))) {
                        seen.attackers.clear();
                        for (JsonElement e : s.getAsJsonArray("combat")) seen.attackers.add(e.getAsJsonObject());
                        JsonObject me = player(s, "You");
                        seen.cantLoseLife |= me.has("cantLoseLife");
                    }
                    if (s.get("turn").getAsInt() == 2) seen.siegeGone = count(s, "You", "battlefield", "Invasion of Zendikar") + count(s, "Bob", "battlefield", "Invasion of Zendikar") == 0;   // later you concede and your cards leave
                    if (player(s, "You") != null) seen.life = player(s, "You").get("life").getAsInt();
                }
                return super.onMessage(m);
            }
        };
        you.smartStops = true;
        Bot other = new Bot(d -> { if (!is(d, "attack")) return null; seen.attackOptions = labels(d); return matching(d, attack); });
        if (three) play(sc, 60, new S("You", you), new S("Bob", new Bot(d -> null)), new S("Cara", other));
        else play(sc, 60, new S("You", you), new S("Bob", other));
        return seen;
    }

    private static final String ALL_AT_YOU = ".*attacks You";

    static void damageForecast() throws Exception {
        // what they attack with and have, what you have, the hits sent for the first attacker, the damage really dealt to you
        Object[][] cases = {
            { "Craw Wurm;Gratuitous Violence", "Plains", "[[6,12,12]]", 12 },
            { "Craw Wurm;Gratuitous Violence;Gratuitous Violence", "Plains", "[[6,24,24]]", 24 },
            { "Hill Giant;Fiery Emancipation", "Plains", "[[3,9,9]]", 9 },
            { "Craw Wurm", "Furnace of Rath", "[[6,12,12]]", 12 },
            { "Hill Giant;Torbran, Thane of Red Fell", "Plains", "[[3,5,5]]", 5 },
            { "Craw Wurm;Torbran, Thane of Red Fell", "Plains", "null", 6 },              // not red
            { "Boros Swiftblade;Gratuitous Violence", "Plains", "[[1,2,2]]", 4 },          // double strike: two hits
            { "Craw Wurm", "Gratuitous Violence", "null", 6 },                              // only its controller's creatures
            { "Craw Wurm", "Urza's Armor", "[[6,5,5]]", 5 },
            { "Craw Wurm;Gratuitous Violence", "Gisela, Blade of Goldnight|Tapped", "null", 6 },   // doubled and halved
            { "Craw Wurm", "Hulking Goblin|Id:801;Pariah's Shield|AttachedTo:801", "[[6,0,0]]", 0 },
            { "Doran, the Siege Tower", "Plains", "null", 5 },
        };
        for (Object[] c : cases) {
            Seen s = attack(lines(1, new String[] { (String) c[1], (String) c[0] }, 60), "(Craw Wurm|Hill Giant|Boros Swiftblade|Doran).*attacks You", null, false);
            String what = c[0] + " vs " + c[1];
            check(s.attackers.size() == 1, what + ": one attacker seen (" + s.attackers.size() + ")");
            check(c[2].equals(s.hits(0)), what + ": hits sent " + s.hits(0) + ", expected " + c[2]);
            if (((String) c[0]).startsWith("Doran")) check(s.attackers.get(0).has("hitPower") && s.attackers.get(0).get("hitPower").getAsInt() == 5, what + ": it assigns its toughness");
            check(s.life == 60 - (int) c[3], what + ": Forge dealt " + (60 - s.life) + ", expected " + c[3]);
        }
        // +2 and x2: you choose the order; the least of it (3 x 2 + 2) is what is said
        Seen both = attack(lines(1, new String[] { "Furnace of Rath", "Hill Giant;Torbran, Thane of Red Fell" }, 60), "Hill Giant.*attacks You", null, false);
        check("[[3,8,8]]".equals(both.hits(0)), "Torbran and Furnace of Rath: " + both.hits(0));
        check(both.life == 52 || both.life == 50, "8 or 10 were dealt: " + (60 - both.life));
        // trample: the excess is what is doubled
        Seen t = attack(lines(1, new String[] { "Wall of Omens", "Colossal Dreadmaw;Gratuitous Violence" }, 60), ALL_AT_YOU, ".*blocks Colossal Dreadmaw.*", false);
        check(t.blockAsked && "[[1,2,2],[2,4,4],[3,6,6],[4,8,8],[5,10,10],[6,12,12]]".equals(t.hits(0)), "trampler: every amount " + t.hits(0));
        check(t.life == 56, "blocked by a 0/4: 2 excess, doubled: 4 dealt, not " + (60 - t.life));
        // the report's own board: lethal is said after blocks, and Fog still saves you
        Seen r = attack(lines(1, new String[] { "Plains", "Craw Wurm;Gratuitous Violence" }, 10), "Craw Wurm.*attacks You", null, true);
        check(r.stopWith("12 unblocked damage at you is lethal") != null, "10 life, 12 coming: said as lethal: " + r.stops);
        check(r.life == 10, "Fog prevented it: " + r.life);
        // a shield is only read: after all those forecasts it still prevents its 1 damage
        Seen b = attack(lines(1, new String[] { "Plains", "Craw Wurm" }, 60, "p0precast=Bandage->human"), "Craw Wurm.*attacks You", null, false);
        check("[[6,6,5]]".equals(b.hits(0)), "Bandage's shield: the plain amount, 5 of it sure: " + b.hits(0));
        check(b.life == 55, "and the shield was still there: 5 dealt, not " + (60 - b.life));
    }

    static void damageNotLethal() throws Exception {
        // what they have, what you have, your life, more lines, your life after combat
        Object[][] cases = {
            { "Craw Wurm", "Urza's Armor", 6, null, 1 },
            { "Craw Wurm", "Plains", 6, "p0precast=Fog", 6 },
            { "Craw Wurm", "Plains", 6, "p0precast=Bandage->human", 1 },
            { "Glistener Elf", "Plains", 1, null, 1 },
            { "Craw Wurm", "Platinum Emperion|Tapped", 5, null, 5 },
        };
        for (Object[] c : cases) {
            List<String> sc = lines(1, new String[] { (String) c[1], (String) c[0] }, (int) c[2]);
            if (c[3] != null) sc.add((String) c[3]);
            Seen s = attack(sc, ALL_AT_YOU, null, false);
            String what = c[0] + " vs " + c[1] + (c[3] == null ? "" : ", " + c[3]) + " at " + c[2];
            check(s.stopWith("Blocks are set (you are attacked)") != null, what + ": you are asked after blocks: " + s.stops);
            check(s.stopWith("lethal") == null, what + ": not called lethal: " + s.stops);
            check(s.life == (int) c[4], what + ": life after combat " + s.life);
            if (((String) c[1]).startsWith("Platinum")) check(s.cantLoseLife, what + ": the block screen is told your life can't change");
        }
        // and plain lethal damage is still lethal, also when a "you may prevent 1" can't save you
        for (String mine : new String[] { "Plains", "Battletide Alchemist|Tapped" }) {
            Seen s = attack(lines(1, new String[] { mine, "Craw Wurm" }, 5), ALL_AT_YOU, null, false);
            check(s.stopWith("unblocked damage at you is lethal") != null, "Craw Wurm at 5 life with " + mine + ": lethal: " + s.stops);
        }
    }

    static void siegeProtector() throws Exception {
        String siege = "Invasion of Zendikar|Counters:DEFENSE=3";
        // the opponent's Siege, protected by you
        Seen s = attack(lines(1, new String[] { "Plains", "Craw Wurm;" + siege }, 20), "Craw Wurm.*attacks Invasion.*", null, false);
        check(s.siegeGone, "Craw Wurm attacked and defeated the Siege: " + s.attackOptions);
        check(s.stopWith("COMBAT_DECLARE_ATTACKERS: Bob attacks you with 1 creature") != null, "the attack on the Siege you protect stops you: " + s.stops);
        check(s.stopWith("Blocks are set (you are attacked)") != null, "and so do the blocks: " + s.stops);
        // your Siege, protected by Bob, attacked by Cara
        Seen m = attack(lines(2, new String[] { siege, "Plains", "Craw Wurm" }, 20), "Craw Wurm.*attacks Invasion.*", null, false);
        check(m.siegeGone, "Craw Wurm attacked and defeated your Siege: " + m.attackOptions);
        check(m.stopWith("attack") == null, "nobody attacks you: no stop: " + m.stops);
        // a mixed attack counts both; you are still asked when Cara attacks you
        Seen x = attack(lines(1, new String[] { "Plains", "Craw Wurm;Hill Giant;" + siege }, 20), "(Craw Wurm.*attacks Invasion.*|Hill Giant.*attacks You)", null, false);
        check(x.stopWith("Bob attacks you with 2 creatures") != null, "the Siege and you: 2 creatures: " + x.stops);
        Seen y = attack(lines(2, new String[] { siege, "Plains", "Craw Wurm" }, 20), ALL_AT_YOU, null, false);
        check(!y.siegeGone, "the Siege was not attacked this time");
        check(y.stopWith("Cara attacks you with 1 creature") != null, "an attack on you still stops you: " + y.stops);
    }
}
