package mtgar.bridge;

import static mtgar.bridge.BoardsQaTests.Bot;
import static mtgar.bridge.BoardsQaTests.S;
import static mtgar.bridge.BoardsQaTests.concede;
import static mtgar.bridge.BoardsQaTests.is;
import static mtgar.bridge.BoardsQaTests.many;
import static mtgar.bridge.BoardsQaTests.number;
import static mtgar.bridge.BoardsQaTests.opt;
import static mtgar.bridge.BoardsQaTests.pick;
import static mtgar.bridge.BoardsQaTests.play;
import static mtgar.bridge.BoardsQaTests.player;
import static mtgar.bridge.BoardsQaTests.stackEmpty;
import static mtgar.bridge.BoardsQaTests.turn;
import static mtgar.bridge.LiveTests.check;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import forge.game.ability.AbilityUtils;
import forge.util.Aggregates;
import forge.util.BigNum;

/**
 * 0.3.3 (A-139 to A-142, docs/hunt-2026-12-21/combos.md section 8): numbers in huge combo turns stop at 1,000,000,000 (forge.util.BigNum)
 * instead of wrapping past 2,147,483,647 to a negative number.
 *   bignumAttack      A-139: two unblocked 1.2-billion attackers kill an opponent at 100 life
 *   bignumDouble      A-140: Kalonian Hydra doubles 1.2 billion counters and the game goes on
 *   bignumGrowth      A-141: a creature at the limit survives Giant Growth
 *   bignumBeacon      A-142: Beacon of Immortality at a huge life total reads and leaves a positive number
 *   bignumLifelink    two huge lifelinkers: life stops at the limit, "whenever you gain life" still triggers there
 *   bignumInfect      two huge infect attackers: poison doesn't wrap, and a billion counters don't hang the game
 *   bignumDrain       Chandra's Ignition with a huge lifelinker against three opponents: the life gained is the sum of all three hits
 *   bignumExact       damage equal to a life total at the limit is lethal
 *   bignumPayLife     Hatred: all life but 1 paid from a life total at the limit is exactly that much power
 *   bignumBlock       a huge blocker and a huge attacker trade; the smaller second attacker's damage adds up on the blocker
 *   bignumLethal      500 million life, 600 million coming: called lethal, and the block screen doesn't say damage can't kill you
 *   bignumSweepSmall  the AI's damage to everything (Time Bomb, Chandra, Flamecaller) at everyday amounts: what it does, amount by amount
 *   bignumBomb        an AI at a billion life with a Time Bomb of 900 million counters decides at once, and wins with it
 *   bignumAllyBomb    Archenemy, your ally is an AI at a billion life with a Time Bomb: not when it would kill you, yes when it wins
 *   bignumFlamecaller an AI's Chandra, Flamecaller at 1.2 billion loyalty (X up to all of it) decides at once
 *   bignumLethalMany  a billion-size Hill Giant and double striker together: the sum is lethal; three huge first strikers kill a trampler
 *                     before it hits: not lethal, with small ones it is
 *   bignumXChoice     Chandra, Flamecaller's X in the AI's search: the same X as trying every one (loyalty 2 to 12), and at once at a billion
 *   bignumFlamecallerSearch  the AI with its search on, Chandra, Flamecaller at 1.2 billion loyalty, and you with one 1/1
 *   bignumOrdinary    an ordinary combat (first strike, trample over a blocker, lifelink, counters, pump): exact totals
 *   bignumMath        the limit's own arithmetic, and that nothing changes below it
 *   bignumSeed        (named) one seeded game AI against AI: prints a fingerprint to compare with and without the patches
 */
final class BigNumberTests {
    private BigNumberTests() {}

    static final int LIMIT = 1_000_000_000;

    static final String[][] TESTS = {
        {"bignumAttack", "always"}, {"bignumDouble", "always"}, {"bignumGrowth", "always"}, {"bignumBeacon", "always"},
        {"bignumLifelink", "always"}, {"bignumInfect", "always"}, {"bignumDrain", "always"}, {"bignumExact", "always"},
        {"bignumPayLife", "always"}, {"bignumBlock", "always"}, {"bignumLethal", "always"}, {"bignumSweepSmall", "always"}, {"bignumBomb", "always"}, {"bignumFlamecaller", "always"}, {"bignumAllyBomb", "always"}, {"bignumLethalMany", "always"}, {"bignumXChoice", "always"}, {"bignumFlamecallerSearch", "always"},
        {"bignumOrdinary", "always"}, {"bignumMath", "always"}, {"bignumSeed", "named"},
    };

    static void run(String name) throws Exception {
        switch (name) {
            case "bignumAttack" -> attack();
            case "bignumDouble" -> doubling();
            case "bignumGrowth" -> growth();
            case "bignumBeacon" -> beacon();
            case "bignumLifelink" -> lifelink();
            case "bignumInfect" -> infect();
            case "bignumDrain" -> drain();
            case "bignumExact" -> exact();
            case "bignumPayLife" -> payLife();
            case "bignumBlock" -> block();
            case "bignumLethal" -> lethal();
            case "bignumSweepSmall" -> sweepSmall();
            case "bignumBomb" -> bomb();
            case "bignumFlamecaller" -> flamecaller();
            case "bignumAllyBomb" -> allyBomb();
            case "bignumLethalMany" -> lethalMany();
            case "bignumXChoice" -> xChoice();
            case "bignumFlamecallerSearch" -> flamecallerSearch();
            case "bignumOrdinary" -> ordinary();
            case "bignumMath" -> math();
            case "bignumSeed" -> seed();
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }

    // ------------------------------------------------------------------ helpers

    static List<String> board(String... lines) {
        List<String> s = new ArrayList<>(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true",
                "p0library=" + many("Forest", 20), "p1library=" + many("Island", 20)));
        s.addAll(List.of(lines));
        return s;
    }

    static final String P = "|Counters:P1P1=";

    /** Casts the named spells once each (targets by name), attacks with everything on turn 1, concedes on turn 2. */
    static final class You {
        final List<String> cast = new ArrayList<>();
        final List<String> said = new ArrayList<>();     // every question and stack entry, as the player reads it
        int attacks, errors;
        final Bot bot;

        You(String[] spells, String[] targets, boolean attack, Function<JsonObject, JsonObject> more) {
            bot = new Bot(d -> {
                if (more != null) { JsonObject r = more.apply(d); if (r != null) return r; }
                if (turn(d) >= 2) return is(d, "priority") ? concede() : null;
                if (is(d, "priority") && stackEmpty(d))
                    for (String s : spells) if (!cast.contains(s) && opt(d, "Cast " + s) >= 0) { cast.add(s); return pick(d, opt(d, "Cast " + s)); }
                if (is(d, "target")) for (String t : targets) if (opt(d, t) >= 0) return pick(d, opt(d, t));
                if (attack && is(d, "attack")) {
                    attacks++;
                    List<Integer> ids = new ArrayList<>();
                    for (JsonElement e : d.getAsJsonArray("options")) if (!e.getAsJsonObject().has("button")) ids.add(e.getAsJsonObject().get("id").getAsInt());
                    return pick(d, ids.stream().mapToInt(Integer::intValue).toArray());
                }
                return null;
            }) {
                @Override
                public synchronized JsonObject onMessage(JsonObject msg) {
                    if (msg.has("kind")) { JsonObject q = msg.deepCopy(); q.remove("state"); said.add(q.toString()); }
                    if (msg.has("state") && msg.getAsJsonObject("state").has("stack"))
                        for (JsonElement e : msg.getAsJsonObject("state").getAsJsonArray("stack")) if (!said.contains(e.toString())) said.add(e.toString());
                    return super.onMessage(msg);
                }
            };
        }

        JsonObject end() { return bot.gameOver == null ? bot.lastState : bot.gameOver.getAsJsonObject("state"); }
        long life(String who) { return player(end(), who).get("life").getAsLong(); }
    }

    static JsonObject card(JsonObject state, String who, String name) {
        JsonObject p = player(state, who);
        if (p != null) for (JsonElement e : p.getAsJsonArray("battlefield")) if (name.equals(ScriptPolicy.str(e.getAsJsonObject(), "name"))) return e.getAsJsonObject();
        return null;
    }

    static boolean won(JsonObject r) { return "You".equals(ScriptPolicy.str(r, "winner")); }

    static void wentOn(JsonObject r) {
        check(!r.has("timedOut") && !r.has("stoppedBy") && !r.has("error") && r.get("turns").getAsInt() >= 2 && "Opponent".equals(ScriptPolicy.str(r, "winner")),
                "the game went on until you conceded on turn 2: " + r);
    }

    // ------------------------------------------------------------------ the four rows

    static void attack() throws Exception {
        You you = new You(new String[0], new String[0], true, null);
        JsonObject r = play(board("p0life=20", "p0battlefield=Grizzly Bears" + P + "1200000000;Runeclaw Bear" + P + "1200000000;Forest",
                "p1life=100", "p1battlefield=Island"), 120, new S("You", you.bot), new S("Opponent", null));
        System.out.println("  opponent life " + you.life("Opponent"));
        check(you.attacks == 1, "attacked once: " + you.attacks);
        check(won(r) && r.get("turns").getAsInt() == 1 && you.life("Opponent") == 100 - LIMIT, "the opponent is dead: life " + you.life("Opponent") + " " + r);
    }

    static void doubling() throws Exception {
        JsonObject[] seen = { null };
        You you = new You(new String[0], new String[0], true, d -> {
            if (turn(d) >= 2 && seen[0] == null) seen[0] = d.getAsJsonObject("state").deepCopy();
            return null;
        });
        JsonObject r = play(board("p0life=20", "p0battlefield=Kalonian Hydra" + P + "1200000000;Runeclaw Bear" + P + "3;Forest",
                "p1life=100", "p1battlefield=Platinum Angel;Island"), 120, new S("You", you.bot), new S("Opponent", null));
        check(seen[0] != null, "the game got past the attack: " + r);
        JsonObject hydra = card(seen[0], "You", "Kalonian Hydra"), bear = card(seen[0], "You", "Runeclaw Bear");
        System.out.println("  hydra " + hydra + "\n  bear " + bear);
        check(hydra.get("power").getAsInt() == LIMIT && hydra.get("toughness").getAsInt() == LIMIT, "the Hydra stops at the limit: " + hydra);
        check(bear.get("power").getAsInt() == 2 + 6, "the small one is doubled as ever: " + bear);
        wentOn(r);
    }

    static void growth() throws Exception {
        JsonObject[] seen = { null };
        You you = new You(new String[] { "Giant Growth" }, new String[] { "Grizzly Bears" }, false, d -> {
            if (is(d, "priority") && stackEmpty(d) && opt(d, "Cast Giant Growth") < 0) seen[0] = d.getAsJsonObject("state").deepCopy();
            return null;
        });
        JsonObject r = play(board("p0life=20", "p0hand=Giant Growth", "p0battlefield=Grizzly Bears" + P + "2147483645;Forest",
                "p1life=100", "p1battlefield=Island"), 120, new S("You", you.bot), new S("Opponent", null));
        check(you.cast.size() == 1 && seen[0] != null, "Giant Growth was cast");
        JsonObject bear = card(seen[0], "You", "Grizzly Bears");
        System.out.println("  bear " + bear);
        check(bear != null && bear.get("power").getAsInt() == LIMIT && bear.get("toughness").getAsInt() == LIMIT, "the Bears live, at the limit: " + bear);
        check(card(you.end(), "You", "Grizzly Bears") != null, "and are there at the end");
        wentOn(r);
    }

    static void beacon() throws Exception {
        You you = new You(new String[] { "Beacon of Immortality" }, new String[] { "You" }, false, null);
        JsonObject r = play(board("p0life=1500000000", "p0hand=Beacon of Immortality", "p0battlefield=" + many("Plains", 6),
                "p1life=100", "p1battlefield=Island"), 120, new S("You", you.bot), new S("Opponent", null));
        String text = "";
        for (String s : you.said) { int i = s.indexOf("life total becomes "); if (i >= 0) text = s.substring(i, Math.min(s.length(), i + 40)); }
        System.out.println("  text: " + text + ", life " + you.life("You"));
        check(you.cast.size() == 1, "Beacon was cast");
        check(text.contains("becomes " + LIMIT), "the text names the limit: " + text);
        check(you.life("You") == LIMIT, "life " + you.life("You"));
        wentOn(r);
    }

    // ------------------------------------------------------------------ the family

    static void lifelink() throws Exception {
        // your first question after combat comes on turn 3 (there is nothing to play before): Meekstone keeps the Angel tapped, or she would have hit you by then
        JsonObject[] seen = { null };
        You you = new You(new String[0], new String[0], true, d -> {
            if (turn(d) >= 2 && seen[0] == null) seen[0] = d.getAsJsonObject("state").deepCopy();
            return null;
        });
        JsonObject r = play(board("p0life=" + LIMIT, "p0battlefield=Child of Night" + P + "1200000000;Mesa Unicorn" + P + "1200000000;Ajani's Pridemate;Forest",
                "p1life=100", "p1battlefield=Platinum Angel|Tapped;Meekstone;Island"), 120, new S("You", you.bot), new S("Opponent", null));
        check(seen[0] != null, "turn 2 came: " + r);
        JsonObject mate = card(seen[0], "You", "Ajani's Pridemate");
        int mine = player(seen[0], "You").get("life").getAsInt(), theirs = player(seen[0], "Opponent").get("life").getAsInt();
        System.out.println("  life " + mine + ", opponent " + theirs + ", pridemate " + mate);
        check(mine == LIMIT, "your life stays at the limit: " + mine);
        check(theirs <= 100 - LIMIT && theirs >= -LIMIT, "the opponent's life is far below zero: " + theirs);
        check(mate.get("power").getAsInt() == 4, "gaining life at the limit still triggers, once per lifelinker: " + mate);
        wentOn(r);
    }

    static void infect() throws Exception {
        You you = new You(new String[0], new String[0], true, null);
        JsonObject r = play(board("p0life=20", "p0battlefield=Glistener Elf" + P + "1200000000;Blight Mamba" + P + "1200000000;Forest",
                "p1life=100", "p1battlefield=Island"), 60, new S("You", you.bot), new S("Opponent", null));
        System.out.println("  opponent " + player(you.end(), "Opponent"));
        check(won(r) && !r.has("timedOut") && !r.has("stoppedBy") && r.get("turns").getAsInt() == 1, "the poison kills, at once: " + r);
        check(you.life("Opponent") == 100, "infect deals no life loss: " + you.life("Opponent"));
    }

    static void drain() throws Exception {
        You you = new You(new String[] { "Chandra's Ignition" }, new String[] { "Child of Night" }, false, null);
        List<String> s = board("p0life=20", "p0hand=Chandra's Ignition", "p0battlefield=" + many("Mountain", 5) + ";Child of Night" + P + "1200000000",
                "p1life=100", "p1battlefield=Island");
        for (int i = 2; i <= 3; i++) { s.add("p" + i + "life=100"); s.add("p" + i + "battlefield=Island"); s.add("p" + i + "library=" + many("Island", 20)); }
        JsonObject r = play(s, 180, new S("You", you.bot), new S("Opponent", null), new S("Third", null), new S("Fourth", null));
        System.out.println("  you " + you.life("You") + " " + r);
        check(you.cast.size() == 1 && won(r), "Chandra's Ignition killed the table: " + r);
        check(you.life("You") == LIMIT, "lifelink for three times a huge hit stops at the limit: " + you.life("You"));
    }

    static void exact() throws Exception {
        You you = new You(new String[0], new String[0], true, null);
        JsonObject r = play(board("p0life=20", "p0battlefield=Grizzly Bears" + P + (LIMIT - 2) + ";Forest", "p1life=" + LIMIT, "p1battlefield=Island"),
                120, new S("You", you.bot), new S("Opponent", null));
        System.out.println("  opponent life " + you.life("Opponent"));
        check(won(r) && r.get("turns").getAsInt() == 1 && you.life("Opponent") == 0, "a hit for the whole total is lethal: " + you.life("Opponent"));
    }

    static void payLife() throws Exception {
        int[] asked = { 0 };
        JsonObject[] seen = { null };
        You you = new You(new String[] { "Hatred" }, new String[] { "Grizzly Bears" }, true, d -> {
            if (is(d, "number")) { asked[0]++; return number(d, LIMIT - 1); }
            if (asked[0] > 0 && stackEmpty(d) && turn(d) == 1) seen[0] = d.getAsJsonObject("state").deepCopy();
            return null;
        });
        JsonObject r = play(board("p0life=" + LIMIT, "p0hand=Hatred", "p0battlefield=Grizzly Bears;" + many("Swamp", 5),
                "p1life=100", "p1battlefield=Island"), 120, new S("You", you.bot), new S("Opponent", null));
        check(asked[0] > 0 && seen[0] != null, "Hatred asked for X: " + asked[0]);
        System.out.println("  after Hatred: life " + player(seen[0], "You").get("life") + ", " + card(seen[0], "You", "Grizzly Bears"));
        check(player(seen[0], "You").get("life").getAsInt() == 1, "paid all but 1: " + player(seen[0], "You").get("life"));
        check(card(seen[0], "You", "Grizzly Bears").get("power").getAsInt() == LIMIT, "2 + 999,999,999 stops at the limit");
        check(won(r) && you.life("Opponent") == 100 - LIMIT, "and hits for it: " + you.life("Opponent"));
    }

    static void block() throws Exception {
        // Palace Guard may block any number of creatures
        JsonObject[] seen = { null };
        You you = new You(new String[0], new String[0], true, d -> {
            if (turn(d) >= 2 && seen[0] == null) seen[0] = d.getAsJsonObject("state").deepCopy();
            return null;
        });
        JsonObject r = play(board("p0life=20", "p0battlefield=Grizzly Bears" + P + "1200000000;Runeclaw Bear" + P + "1200000000;Forest",
                "p1life=100", "p1battlefield=Palace Guard" + P + "1200000000;Island"), 120, new S("You", you.bot), new S("Opponent", null));
        System.out.println("  guard " + card(seen[0] == null ? you.end() : seen[0], "Opponent", "Palace Guard") + ", opponent life " + you.life("Opponent") + " " + r);
        check(!r.has("timedOut"), "the AI's damage planning ends (it tried every amount from 1 to a billion)");
        // either it blocked both (and 2.4 billion damage killed it) or it let one through (and the opponent is dead)
        check(card(you.end(), "Opponent", "Palace Guard") == null || you.life("Opponent") <= 0, "2.4 billion damage is never nothing");
    }

    /** The opponent's Hill Giant attacks you: [the stop after blocks, "cantLoseLife" and "lethalDamage" at the block question]. */
    static String attacked(String life, String giant) throws Exception {
        String[] got = { "", "" };
        Bot you = new Bot(d -> {
            String stop = d.toString().contains("Blocks are set") ? ScriptPolicy.str(d, "stop") : null;
            if (stop != null && got[0].isEmpty()) got[0] = stop;
            if (is(d, "block")) { JsonObject me = player(d.getAsJsonObject("state"), "You"); got[1] = "cantLoseLife=" + me.get("cantLoseLife") + " lethalDamage=" + me.get("lethalDamage"); }
            return turn(d) >= 3 && is(d, "priority") ? concede() : null;
        });
        you.smartStops = true;
        Bot opp = new Bot(d -> is(d, "attack") && opt(d, "Hill Giant") >= 0 ? pick(d, opt(d, "Hill Giant")) : null);
        play(board("p0life=" + life, "p0hand=Lightning Bolt", "p0battlefield=Mountain;Grizzly Bears", "p1life=20", "p1battlefield=Hill Giant" + giant + ";Mountain"),
                120, new S("You", you), new S("Opponent", opp));
        System.out.println("  at " + life + " life: \"" + got[0] + "\" " + got[1]);
        return got[0] + " " + got[1];
    }

    static void lethal() throws Exception {
        String big = attacked("500000000", P + "600000000"), small = attacked("3", ""), safe = attacked("20", "");
        String plain = "cantLoseLife=null lethalDamage=null";
        check(big.contains("600000003 unblocked damage at you is lethal") && big.endsWith(plain), "600,000,003 at 500 million life is lethal: " + big);
        check(small.contains("3 unblocked damage at you is lethal") && small.endsWith(plain), "3 at 3 life: " + small);
        check(safe.contains("Blocks are set (you are attacked)") && safe.endsWith(plain), "3 at 20 life is not: " + safe);
    }

    /** The opponent (AI) has this on turn 2; you pass and concede on turn 3. */
    static JsonObject sweep(You you, int seconds, String life, String theirLife, String theirs) throws Exception {
        return sweep(you, seconds, life, theirLife, "Hill Giant;Grizzly Bears;Craw Wurm|Tapped;Forest", theirs);
    }

    static JsonObject sweep(You you, int seconds, String life, String theirLife, String yours, String theirs) throws Exception {
        long t0 = System.currentTimeMillis();
        JsonObject r = play(board("p0life=" + life, "p0battlefield=" + yours, "p1life=" + theirLife, "p1battlefield=" + theirs),
                seconds, new S("You", you.bot), new S("Opponent", null));
        List<String> mine = new ArrayList<>(), left = new ArrayList<>();
        for (JsonElement e : player(you.end(), "You").getAsJsonArray("battlefield")) mine.add(ScriptPolicy.str(e.getAsJsonObject(), "name"));
        for (JsonElement e : player(you.end(), "Opponent").getAsJsonArray("battlefield"))
            left.add(ScriptPolicy.str(e.getAsJsonObject(), "name") + (e.getAsJsonObject().has("counters") ? e.getAsJsonObject().get("counters") : ""));
        r.addProperty("ms", System.currentTimeMillis() - t0);
        r.addProperty("after", "lives " + you.life("You") + "/" + you.life("Opponent") + ", yours " + mine + ", theirs " + left);
        return r;
    }

    static You passer() {
        return new You(new String[0], new String[0], false, d -> turn(d) == 2 || is(d, "attack") ? null : turn(d) >= 3 && is(d, "priority") ? concede() : null);
    }

    static final String ROCKS = ";Mountain;Mountain;Mountain;Island";

    static void sweepSmall() throws Exception {
        for (String bomb : new String[] { "3", "19", "20", "150", "1000", "1500", "9000" }) for (String[] lives : new String[][] { { "20", "20" }, { "20", "1200" }, { "1400", "5000" } }) {
            JsonObject r = sweep(passer(), 60, lives[0], lives[1], "Time Bomb|Counters:TIME=" + bomb + ROCKS);
            System.out.println("  SWEEP Time Bomb " + bomb + " at " + String.join("/", lives) + ": " + r.get("after").getAsString());
            check(!r.has("timedOut"), "ends: " + r);
        }
        for (String loyalty : new String[] { "1", "3", "7", "200", "1500" }) {
            JsonObject r = sweep(passer(), 60, "20", "20", "Chandra, Flamecaller|Counters:LOYALTY=" + loyalty + ROCKS);
            System.out.println("  SWEEP Flamecaller " + loyalty + ": " + r.get("after").getAsString());
            check(!r.has("timedOut"), "ends: " + r);
        }
    }

    static void bomb() throws Exception {
        // (life stops at a billion as well: a bomb of a billion would kill the AI too, and it rightly keeps that one)
        JsonObject r = sweep(passer(), 90, "100", "1000000000", "Time Bomb|Counters:TIME=900000000" + ROCKS);
        System.out.println("  Time Bomb: " + r);
        check(!r.has("timedOut") && r.get("ms").getAsLong() < 45_000, "the AI's decision ends: " + r);
        check("Opponent".equals(ScriptPolicy.str(r, "winner")) && r.get("turns").getAsInt() <= 2, "it blows the bomb up by its first turn and wins: " + r);
    }

    static void flamecaller() throws Exception {
        JsonObject r = sweep(passer(), 90, "20", "20", "Chandra, Flamecaller|Counters:LOYALTY=1200000000" + ROCKS);
        System.out.println("  Flamecaller: " + r);
        check(!r.has("timedOut") && r.get("ms").getAsLong() < 45_000, "the AI's decision ends: " + r);
        // the time alone proves nothing: on 0.3.2 the AI's time limit ends the search too, and then it does nothing with Chandra
        String after = r.get("after").getAsString();
        check(after.contains("yours [Forest],"), "the AI uses Chandra, your three creatures die: " + after);
        check(after.contains("Chandra, Flamecaller{\"Loyalty\":999999996}"), "for the 4 it takes, not more: " + after);
    }

    /** You, Ally (an AI, a billion life, Time Bomb) and Friend against Rival. What is left after Ally's turn: "bomb there, you 5000" or who won. */
    private static String allyBomb(String counters, int you, int rival) throws Exception {
        String[] names = { "You", "Ally", "Friend", "Rival" };
        Bot me = null;
        List<LiveGame.Seat> seats = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            Channel ch = null;
            if (i != 1) {
                Bot b = new Bot(d -> d.has("state") && turn(d) > 2 ? concede() : null);
                if (i == 0) me = b;
                QueueChannel[] pair = QueueChannel.pair();
                LiveTests.runClient(pair[1], b);
                b.server = pair[0];
                ch = pair[0];
            }
            seats.add(new LiveGame.Seat(names[i], i % 2 == 0 ? "mono-green.dck" : "mono-red.dck", ch));
        }
        JsonObject r = LiveGame.play(LiveTests.decksDir(), seats, 7, List.of("turn=1", "activeplayer=p1", "activephase=MAIN1", "removesummoningsickness=true",
                "p0life=" + you, "p1life=1000000000", "p2life=1000000000", "p3life=" + rival, "p1battlefield=Time Bomb|Counters:TIME=" + counters + ";Mountain;Mountain",
                "p0battlefield=Forest", "p2battlefield=Forest", "p3battlefield=Forest", "p0library=" + many("Forest", 20), "p1library=" + many("Mountain", 20),
                "p2library=" + many("Forest", 20), "p3library=" + many("Mountain", 20)),
                forge.game.GameType.Constructed, 0, 60, Shortcuts.Options.OFF, AiStyles.Setup.NONE, new Formats.Spec("constructed", "archenemy", 3, "random", "random"));
        Thread.sleep(200);
        JsonObject end = me.gameOver == null ? me.lastState : me.gameOver.getAsJsonObject("state");
        String left = "bomb " + (card(end, "Ally", "Time Bomb") == null ? "used" : "there") + ", you " + player(end, "You").get("life").getAsLong() + ", rival " + player(end, "Rival").get("life").getAsLong();
        System.out.println("  Time Bomb " + counters + ", you " + you + ", rival " + rival + ": " + left + (r.has("timedOut") ? " TIMED OUT" : ""));
        check(!r.has("timedOut"), "ends: " + r);
        return left;
    }

    static void allyBomb() throws Exception {
        String kills = allyBomb("900000000", 5000, 6000), wins = allyBomb("4500", 5000, 4000);
        check(kills.equals("bomb there, you 5000, rival 6000"), "whatever kills the rival kills you first: " + kills);
        check(wins.startsWith("bomb used") && wins.endsWith("rival -500"), "4,500 kills the rival and nobody else: " + wins);
    }

    /** The opponent attacks with everything, you block with all your `block` creatures (null: none): the words of the stop after blocks. */
    private static String allAttack(String life, String yours, String theirs, String block) throws Exception {
        String[] got = { "" };
        int[] asked = { 0, 0 };
        Bot you = new Bot(d -> {
            String stop = d.toString().contains("Blocks are set") ? ScriptPolicy.str(d, "stop") : null;
            if (stop != null && got[0].isEmpty()) got[0] = stop;
            if (block != null && is(d, "block")) { int[] ids = options(d, block); asked[1] = ids.length; return pick(d, ids); }
            return turn(d) >= 3 && is(d, "priority") ? concede() : null;
        });
        you.smartStops = true;
        Bot opp = new Bot(d -> { if (!is(d, "attack")) return null; int[] ids = options(d, ""); asked[0] = ids.length; return pick(d, ids); });
        play(board("p0life=" + life, "p0hand=Lightning Bolt", "p0battlefield=Mountain;" + yours, "p1life=20", "p1battlefield=" + theirs), 120, new S("You", you), new S("Opponent", opp));
        System.out.println("  at " + life + " life, " + asked[0] + " attackers, " + asked[1] + " blocks: \"" + got[0] + "\"");
        return got[0];
    }

    private static int[] options(JsonObject d, String name) {
        List<Integer> ids = new ArrayList<>();
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (!o.has("button") && ScriptPolicy.str(o, "label").contains(name)) ids.add(o.get("id").getAsInt());
        }
        return ids.stream().mapToInt(Integer::intValue).toArray();
    }

    static void lethalMany() throws Exception {
        // three hits of a billion (one power stops at the limit, so two of them still fit): 3 billion wraps to below zero
        String hits = allAttack("500000000", "Grizzly Bears|Tapped", "Hill Giant" + P + "1200000000;Boros Swiftblade" + P + "1200000000", null);
        check(hits.contains(LIMIT + " unblocked damage at you is lethal"), "a double striker and another, a billion each: " + hits);
        // the Dreadmaw (106/106, trample) sends 103 past three 2/1 first strikers, unless they kill it first
        String maw = "Colossal Dreadmaw" + P + "100", knight = "Youthful Knight|Counters:P1P0=1200000000";
        String small = allAttack("50", many("Youthful Knight", 3), maw, "Youthful Knight"), big = allAttack("50", many(knight, 3), maw, "Youthful Knight");
        check(small.contains("103 damage at you is lethal"), "small first strikers don't stop it: " + small);
        check(big.contains("Blocks are set") && !big.contains("lethal"), "three billion-power first strikers do: " + big);
    }

    static void xChoice() throws Exception {
        List<String> bad = new ArrayList<>(), said = new ArrayList<>();
        Channel[] server = { null };
        Bot you = new Bot(d -> {
            if (!is(d, "priority")) return null;
            if (said.isEmpty()) try { searchX(Decider.forChannel(server[0]).game(), said, bad); } catch (Exception e) { said.add("error"); bad.add(String.valueOf(e)); }
            return concede();
        });
        QueueChannel[] pair = QueueChannel.pair();
        LiveTests.runClient(pair[1], you);
        server[0] = pair[0];
        LiveGame.play(LiveTests.decksDir(), List.of(new LiveGame.Seat("You", "mono-green.dck", pair[0]), new LiveGame.Seat("Opponent", "mono-red.dck", null)), 42,
                // (Giant Growth: without a card to play you are first asked on turn 3, after the AI's turn, and Chandra has used herself up)
                board("p0life=20", "p0hand=Giant Growth", "p0battlefield=Llanowar Elves;Grizzly Bears;Hill Giant;Craw Wurm;Colossal Dreadmaw;Forest", "p1life=20",
                        "p1battlefield=Chandra, Flamecaller|Counters:LOYALTY=4;Raging Goblin;Hill Giant;Mountain"), forge.game.GameType.Constructed, 0, 120);
        System.out.println("  X by loyalty: " + said);
        check(said.size() == 12 && bad.isEmpty(), "the search's X: " + bad);
    }

    /** Your turn, the game waits for you: asks the AI's search for Chandra's X, and tries every X itself. */
    private static void searchX(forge.game.Game game, List<String> said, List<String> bad) throws Exception {
        forge.game.player.Player ai = null;
        for (forge.game.player.Player p : game.getPlayers()) if (p.getName().equals("Opponent")) ai = p;
        forge.game.card.Card chandra = null;
        for (forge.game.card.Card c : ai.getCardsIn(forge.game.zone.ZoneType.Battlefield)) if (c.getName().equals("Chandra, Flamecaller")) chandra = c;
        forge.game.spellability.SpellAbility minus = null;
        for (forge.game.spellability.SpellAbility s : chandra.getSpellAbilities()) if (s.getApi() == forge.game.ability.ApiType.DamageAll) minus = s;
        forge.game.card.CounterType loyalty = forge.game.card.CounterEnumType.LOYALTY;
        for (int n : new int[] { 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, LIMIT }) {
            chandra.setCounters(loyalty, n);
            int[] got = { -1 };
            forge.game.player.Player who = ai;
            forge.game.spellability.SpellAbility sa = minus;
            Thread t = new Thread(() -> { var plan = forge.ai.simulation.XChoice.loyaltyPlan(who, sa); got[0] = plan == null ? 0 : plan.x; });
            t.setDaemon(true);
            t.start();
            t.join(15_000);
            int bestX = 0, bestNet = 0;
            for (int x = 1; x <= Math.min(n - 1, 50); x++) {
                int theirs = 0, mine = 0;
                for (forge.game.card.Card c : game.getCardsIn(forge.game.zone.ZoneType.Battlefield))
                    if (c.isCreature() && c.getNetToughness() - c.getDamage() <= x)
                        if (c.getController() == ai) mine += forge.ai.ComputerUtilCard.evaluateCreature(c); else theirs += forge.ai.ComputerUtilCard.evaluateCreature(c);
                if (mine * 2 <= theirs && theirs - mine > bestNet) { bestNet = theirs - mine; bestX = x; }
            }
            said.add(n + ":" + (got[0] < 0 ? "no answer in 15 s" : got[0]));
            if (got[0] != bestX) bad.add("loyalty " + n + ": X = " + got[0] + ", trying every X gives " + bestX);
        }
        chandra.setCounters(loyalty, 4);
    }

    static void flamecallerSearch() throws Exception {
        // A guard only: it passes on 0.3.2 too, where the AI's time limit ends the search. What the AI should do here isn't known yet, so the
        // board is printed and not checked.
        // the strong AI (Play setup): its search is off otherwise. One 1/1 is too little for DamageAllAi, so the search looks for an X itself
        long t0 = System.currentTimeMillis();
        You you = passer();
        QueueChannel[] pair = QueueChannel.pair();
        LiveTests.runClient(pair[1], you.bot);
        you.bot.server = pair[0];
        JsonObject r = LiveGame.play(LiveTests.decksDir(), List.of(new LiveGame.Seat("You", "mono-green.dck", pair[0]), new LiveGame.Seat("Opponent", "mono-red.dck", null)), 42,
                board("p0life=20", "p0battlefield=Llanowar Elves;Forest", "p1life=20", "p1battlefield=Chandra, Flamecaller|Counters:LOYALTY=1200000000" + ROCKS),
                forge.game.GameType.Constructed, 0, 90, new Shortcuts.Options(false, false, 3, true));
        long ms = System.currentTimeMillis() - t0;
        System.out.println("  Flamecaller, the search: " + ms + " ms " + r);
        for (String who : new String[] { "You", "Opponent" }) {
            List<String> there = new ArrayList<>();
            for (JsonElement e : player(you.end(), who).getAsJsonArray("battlefield"))
                there.add(ScriptPolicy.str(e.getAsJsonObject(), "name") + (e.getAsJsonObject().has("counters") ? e.getAsJsonObject().get("counters") : ""));
            System.out.println("    the search, afterwards, " + who + ": " + there);
        }
        check(!r.has("timedOut") && ms < 45_000, "the AI's decision ends: " + ms + " ms " + r);
    }

    // ------------------------------------------------------------------ nothing else changes

    static void ordinary() throws Exception {
        JsonObject[] seen = { null };
        You you = new You(new String[] { "Giant Growth" }, new String[] { "Grizzly Bears" }, true, d -> {
            if (turn(d) >= 2 && seen[0] == null) seen[0] = d.getAsJsonObject("state").deepCopy();
            return null;
        });
        // unblocked: Bears 5/5 (Growth), Child of Night 2 lifelink, Glistener Elf 1 infect, Kalonian Hydra 4 -> 8 trample, Boros Swiftblade 1+1 double strike
        JsonObject r = play(board("p0life=20", "p0hand=Giant Growth",
                "p0battlefield=Grizzly Bears;Child of Night;Glistener Elf;Kalonian Hydra" + P + "4;Boros Swiftblade;Ajani's Pridemate;Forest",
                "p1life=100", "p1battlefield=Island"), 120, new S("You", you.bot), new S("Opponent", null));
        JsonObject opp = player(seen[0], "Opponent");
        System.out.println("  you " + you.life("You") + ", opponent " + opp.get("life") + " " + opp.get("counters") + ", hydra " + card(seen[0], "You", "Kalonian Hydra"));
        check(you.life("You") == 22, "lifelink 2: " + you.life("You"));
        check(opp.get("life").getAsInt() == 100 - 5 - 2 - 8 - 2 - 2, "100 - 5 - 2 - 8 - 2 - 2 = 81: " + opp.get("life"));
        check(card(seen[0], "You", "Kalonian Hydra").get("power").getAsInt() == 8, "the Hydra is 8/8");
        check(card(seen[0], "You", "Ajani's Pridemate").get("power").getAsInt() == 3, "Pridemate grew once");
        wentOn(r);
    }

    static void math() throws Exception {
        check(BigNum.LIMIT == LIMIT && BigNum.LIMIT + BigNum.LIMIT > 0, "two numbers at the limit still add up in an int");
        int[] some = { 0, 1, 2, 7, 21, 40, 999, 30_000 };
        for (int a : some) for (int b : some) for (int sa : new int[] { a, -a }) for (int sb : new int[] { b, -b })
            check(BigNum.add(sa, sb) == sa + sb && BigNum.subtract(sa, sb) == sa - sb && BigNum.multiply(sa, sb) == sa * sb, "plain numbers: " + sa + ", " + sb);
        check(BigNum.add(LIMIT, LIMIT) == LIMIT && BigNum.subtract(-LIMIT, LIMIT) == -LIMIT && BigNum.multiply(LIMIT, 3) == LIMIT
                && BigNum.multiply(-LIMIT, LIMIT) == -LIMIT && BigNum.subtract(LIMIT, LIMIT) == 0 && BigNum.add(Integer.MAX_VALUE, Integer.MAX_VALUE) == LIMIT, "the limit, both ways");
        String[] ops = { "Twice", "Thrice", "Times.4", "Plus.2000000000", "Pow.9", "NMinus.5", "Minus.-2000000000", "Negative", null };
        for (int n : new int[] { 1, 5, 40 }) {
            int[] want = { n * 2, n * 3, n * 4, LIMIT, (int) Math.min(LIMIT, Math.pow(n, 9)), 5 - n, LIMIT, -n, n };
            for (int i = 0; i < ops.length; i++) check(AbilityUtils.doXMath(n, ops[i], null, null) == want[i], n + " " + ops[i] + " = " + want[i] + ": " + AbilityUtils.doXMath(n, ops[i], null, null));
        }
        for (int i = 0; i < 5; i++) check(AbilityUtils.doXMath(900_000_000, ops[i], null, null) == LIMIT, "900,000,000 " + ops[i] + " stops at the limit");
        check(AbilityUtils.doXMath(LIMIT, "HalfUp", null, null) == LIMIT / 2, "half of the limit");
        check(Aggregates.sum(List.of(LIMIT, LIMIT, LIMIT)) == LIMIT && Aggregates.sum(List.of(3, 4, -9)) == -2, "sums over a list");
    }

    static void seed() throws Exception {
        for (long seed : new long[] { 7, 11, 23 }) {
            List<LiveGame.Seat> seats = new ArrayList<>();
            seats.add(new LiveGame.Seat("A", "mono-green.dck", null));
            seats.add(new LiveGame.Seat("B", "mono-red.dck", null));
            JsonObject r = LiveGame.play(LiveTests.decksDir(), seats, seed, null);
            System.out.println("  SEED " + seed + ": " + r);
        }
    }
}
