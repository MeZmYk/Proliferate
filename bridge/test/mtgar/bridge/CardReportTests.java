// Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.BoardsQaTests.is;
import static mtgar.bridge.BoardsQaTests.many;
import static mtgar.bridge.BoardsQaTests.opt;
import static mtgar.bridge.BoardsQaTests.pick;
import static mtgar.bridge.BoardsQaTests.stackEmpty;
import static mtgar.bridge.BoardsQaTests.turn;
import static mtgar.bridge.LiveTests.check;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import com.google.gson.JsonObject;

import mtgar.bridge.BoardsQaTests.Bot;
import mtgar.bridge.BoardsQaTests.S;

/** Reports about single cards after 0.3.3 (Goblin Welder, Scute Swarm, Davros). Registered in LiveTests. */
final class CardReportTests {
    private CardReportTests() {}

    private static JsonObject concede() { return BoardsQaTests.concede(); }
    private static String prompt(JsonObject d) { return ScriptPolicy.str(d, "prompt").replace("\n", " / "); }
    private static List<String> labels(JsonObject d) {
        List<String> l = new ArrayList<>();
        for (var e : d.getAsJsonArray("options")) l.add(ScriptPolicy.str(e.getAsJsonObject(), "label"));
        return l;
    }

    // ------------------------------------------------------------------ fb-0195, fb-0205

    /** Uses Goblin Welder on this artifact, then picks this card; what was asked, and the last state. */
    private static Bot weld(String artifact, String card, List<String> asked, String... lines) throws Exception {
        boolean[] used = { false };
        Bot you = new Bot(d -> {
            if (is(d, "priority")) {
                if (used[0]) return stackEmpty(d) ? concede() : null;
                used[0] = true;
                int act = opt(d, "Activate Goblin Welder");
                asked.add("offered " + (act >= 0));
                return act < 0 ? concede() : pick(d, act);
            }
            if (is(d, "target")) {
                asked.add(prompt(d) + " " + labels(d));
                int o = opt(d, card) >= 0 ? opt(d, card) : opt(d, artifact);
                return o < 0 ? concede() : pick(d, o);
            }
            return null;
        });
        you.smartStops = true;
        BoardsQaTests.play(BigNumberTests.board(lines), 60, new S("You", you), new S("Bob", null));
        System.out.println("  Welder on " + artifact + " for " + card + ": " + asked);
        return you;
    }

    private static int have(Bot b, String who, String zone, String name) { return BoardsQaTests.count(b.lastState, who, zone, name); }

    /** The Welder's second target depends on the first one's controller: it was never offered, because no first target was chosen yet. */
    static void goblinWelder() throws Exception {
        String mine = "p0battlefield=Goblin Welder;Sol Ring;Mind Stone;Mountain", yard = "p0graveyard=Wurmcoil Engine;Ornithopter;Grizzly Bears";
        List<String> asked = new ArrayList<>();
        Bot b = weld("Sol Ring", "Wurmcoil Engine", asked, "p0life=20", "p0hand=", mine, yard, "p1life=20", "p1battlefield=Howling Mine", "p1graveyard=Grizzly Bears");
        check(asked.get(0).equals("offered true"), "the ability is offered: " + asked);
        check(asked.size() == 3 && asked.get(2).contains("Ornithopter") && !asked.get(2).contains("Grizzly"), "two targets, the second an artifact card in your graveyard: " + asked);
        check(have(b, "You", "battlefield", "Wurmcoil Engine") == 1 && have(b, "You", "graveyard", "Sol Ring") == 1 && have(b, "You", "battlefield", "Sol Ring") == 0, "they changed places");
        // another player's: both belong to them
        asked.clear();
        b = weld("Howling Mine", "Darksteel Ingot", asked, "p0life=20", "p0hand=", mine, "p0graveyard=", "p1life=20", "p1battlefield=Howling Mine", "p1graveyard=Darksteel Ingot");
        check(have(b, "Bob", "battlefield", "Darksteel Ingot") == 1 && have(b, "Bob", "graveyard", "Howling Mine") == 1, "Bob's two changed places: " + asked);
        // a first target whose controller has no artifact card in the graveyard: nothing happens, and the Welder can still be used
        asked.clear();
        b = weld("Howling Mine", "nothing", asked, "p0life=20", "p0hand=", mine, yard, "p1life=20", "p1battlefield=Howling Mine", "p1graveyard=Grizzly Bears");
        check(have(b, "Bob", "battlefield", "Howling Mine") == 1 && have(b, "You", "battlefield", "Goblin Welder") == 1, "nobody lost anything: " + asked);
        for (var c : BoardsQaTests.player(b.lastState, "You").getAsJsonArray("battlefield"))
            if (ScriptPolicy.str(c.getAsJsonObject(), "name").equals("Goblin Welder")) check(!c.getAsJsonObject().has("tapped") || !c.getAsJsonObject().get("tapped").getAsBoolean(), "the Welder isn't tapped: " + asked);
        // your artifacts, but only Bob has an artifact card in the graveyard: nothing to do, so not offered
        asked.clear();
        weld("Sol Ring", "Darksteel Ingot", asked, "p0life=20", "p0hand=", mine, "p0graveyard=Grizzly Bears", "p1life=20", "p1battlefield=Hill Giant", "p1graveyard=Darksteel Ingot");
        check(asked.equals(List.of("offered false")), "no player has both: not offered: " + asked);
    }

    /** What is offered at the first priority of this board. */
    private static List<String> offered(String... lines) throws Exception {
        List<String> l = new ArrayList<>();
        Bot you = new Bot(d -> {
            if (!is(d, "priority")) return null;
            if (l.isEmpty()) l.addAll(labels(d));
            return concede();
        });
        BoardsQaTests.play(BigNumberTests.board(lines), 60, new S("You", you), new S("Bob", null));
        System.out.println("  offered: " + l);
        return l;
    }

    /** The other cards whose later target depends on the one before it. */
    static void laterTarget() throws Exception {
        String hand = "p0hand=Mutiny;Breaking of the Fellowship;Searing Blaze;The Fall of Kroog", mine = "p0battlefield=Keeper of the Dead;" + many("Mountain", 5) + ";" + many("Swamp", 2), yard = "p0graveyard=Grizzly Bears;Hill Giant";
        List<String> all = List.of("Cast Mutiny", "Cast Breaking of the Fellowship", "Cast Searing Blaze", "Cast The Fall of Kroog", "Activate Keeper of the Dead");
        List<String> two = offered("p0life=20", hand, mine, yard, "p1life=20", "p1hand=", "p1battlefield=Hill Giant;Grizzly Bears;Plains");
        for (String s : all) check(two.stream().anyMatch(o -> o.startsWith(s)), s + " with two creatures and a land there: " + two);
        // one creature: Mutiny and Breaking of the Fellowship need two; no land for The Fall of Kroog
        List<String> one = offered("p0life=20", hand, mine, yard, "p1life=20", "p1hand=", "p1battlefield=Hill Giant");
        for (String s : all) check(one.stream().anyMatch(o -> o.startsWith(s)) == (s.contains("Searing") || s.contains("Keeper")), s + " with one creature and no land: " + one);
    }

    // ------------------------------------------------------------------ fb-0207

    /** Scute Swarm with seven lands, a land each turn: only the copies made this turn may not attack. */
    static void scuteSwarm() throws Exception {
        Map<Integer, List<String>> attack = new LinkedHashMap<>();   // turn -> what the table had when attackers were asked
        List<String> wrong = new ArrayList<>();
        TreeSet<Integer> before = new TreeSet<>(), now = new TreeSet<>();
        int[] last = { 0 };
        java.util.function.Consumer<JsonObject> look = m -> {
            JsonObject st = m.getAsJsonObject("state");
            int t = st.get("turn").getAsInt();
            JsonObject me = BoardsQaTests.player(st, "You");
            if (me == null || t < 1 || "CLEANUP".equals(ScriptPolicy.str(st, "phase"))) return;   // (between two turns: already the new turn's number, not yet untapped)
            if (t != last[0]) { last[0] = t; if (t % 2 == 1) before.addAll(now); }   // your turns: what was there before can attack
            for (var e : me.getAsJsonArray("battlefield")) {
                JsonObject c = e.getAsJsonObject();
                if (!ScriptPolicy.str(c, "name").startsWith("Scute Swarm")) continue;
                int id = c.get("id").getAsInt();
                now.add(id);
                if (!c.has("token")) before.add(id);   // the board starts with it: never sick
                boolean isNew = !before.contains(id);
                if (t > 1 && c.has("summoningSick") != isNew) wrong.add("turn " + t + " " + ScriptPolicy.str(st, "phase") + " " + ScriptPolicy.str(m, "type") + " " + ScriptPolicy.str(m, "event") + ": #" + id + (isNew ? " new" : " old") + " sick " + c.has("summoningSick"));
            }
        };
        Bot you = new Bot(d -> {
            int t = turn(d);
            if (t >= 6) return concede();
            if (is(d, "attack")) {
                TreeSet<Integer> can = new TreeSet<>();
                for (var o : d.getAsJsonArray("options")) can.add(o.getAsJsonObject().getAsJsonObject("card").get("id").getAsInt());
                attack.put(t, List.of(can.size() + " can attack of " + now.size()));
                if (t > 1 && !can.equals(before)) wrong.add("turn " + t + ": " + can + " can attack, " + before + " were there before");
                return null;
            }
            if (is(d, "priority") && stackEmpty(d) && opt(d, "Play Forest") >= 0) return pick(d, opt(d, "Play Forest"));
            return null;
        }) {
            @Override
            public synchronized JsonObject onMessage(JsonObject m) {   // every state the table draws, not only the ones with a question
                if (m.has("state")) look.accept(m);
                return super.onMessage(m);
            }
        };
        BoardsQaTests.play(BigNumberTests.board("p0life=20", "p0hand=" + many("Forest", 3), "p0battlefield=Scute Swarm;" + many("Forest", 7), "p1life=20", "p1hand=", "p1battlefield="), 120,
                new S("You", you), new S("Bob", null));
        System.out.println("  " + attack + " wrong " + wrong + ", at the end " + now.size() + " Scute Swarms");
        check(now.size() == 8, "a land on turns 1, 3 and 5: 1, 2, 4, 8 Scute Swarms: " + now.size());
        check(attack.containsKey(3) && attack.containsKey(5), "attackers were asked on turns 3 and 5: " + attack);
        check(wrong.isEmpty(), "only the new ones are summoning sick: " + wrong);
    }

    /**
     * fb-0207, second look (about 280 triggers): 120 Scute Swarms, a land on each of your turns: 120 older tokens and 240 new ones when
     * attackers are asked. Every state the table draws marks exactly the new ones, and exactly the older ones may attack.
     */
    static void scuteSwarmMany() throws Exception {
        List<String> wrong = new ArrayList<>(), asked = new ArrayList<>();
        TreeSet<Integer> before = new TreeSet<>(), now = new TreeSet<>();
        int[] last = { 0 }, states = { 0 };
        java.util.function.Consumer<JsonObject> look = m -> {
            JsonObject st = m.getAsJsonObject("state"), me = BoardsQaTests.player(st, "You");
            int t = st.get("turn").getAsInt();
            if (me == null || t < 1 || "CLEANUP".equals(ScriptPolicy.str(st, "phase"))) return;   // (between two turns: already the new turn's number, not yet untapped)
            if (t != last[0]) { last[0] = t; if (t % 2 == 1) before.addAll(now); }
            states[0]++;
            int marked = 0, all = 0;
            for (var e : me.getAsJsonArray("battlefield")) {
                JsonObject c = e.getAsJsonObject();
                if (!ScriptPolicy.str(c, "name").startsWith("Scute Swarm")) continue;
                int id = c.get("id").getAsInt();
                now.add(id); all++;
                if (!c.has("token")) before.add(id);   // the board starts with these: never sick
                if (c.has("summoningSick")) marked++;
                if (t > 1 && c.has("summoningSick") == before.contains(id) && wrong.size() < 5) wrong.add("turn " + t + " " + ScriptPolicy.str(st, "phase") + ": #" + id + " sick " + c.has("summoningSick"));
            }
            if (is(m, "attack")) asked.add("turn " + t + ": " + all + " there, " + marked + " new");
        };
        Bot you = new Bot(d -> {
            int t = turn(d);
            if (is(d, "attack")) {
                TreeSet<Integer> can = new TreeSet<>();
                for (var o : d.getAsJsonArray("options")) can.add(o.getAsJsonObject().getAsJsonObject("card").get("id").getAsInt());
                if (t > 1 && !can.equals(before)) wrong.add("turn " + t + ": " + can.size() + " can attack, " + before.size() + " were there before");
                return null;
            }
            if (t > 1 && is(d, "priority") && asked.size() > 1) return concede();
            if (is(d, "priority") && stackEmpty(d) && opt(d, "Play Forest") >= 0) return pick(d, opt(d, "Play Forest"));
            return null;
        }) {
            @Override
            public synchronized JsonObject onMessage(JsonObject m) {
                if (m.has("state")) look.accept(m);
                return super.onMessage(m);
            }
        };
        BoardsQaTests.play(BigNumberTests.board("p0life=20", "p0hand=" + many("Forest", 3), "p0battlefield=" + many("Scute Swarm", 120) + ";" + many("Forest", 7), "p1life=20", "p1hand=", "p1battlefield="), 600,
                new S("You", you), new S("Bob", null));
        System.out.println("  " + states[0] + " states, " + asked + " wrong " + wrong);
        check(asked.contains("turn 3: 480 there, 240 new"), "240 older and 240 new ones when attackers are asked: " + asked);
        check(wrong.isEmpty(), "only the new ones are summoning sick, and exactly the older ones can attack: " + wrong);
    }

    // ------------------------------------------------------------------ fb-0200

    /** The log lines of a game with these boards that speak of a villainous choice; each opponent (a person) picks the option with this text. */
    private static List<String> villain(String[] picks, List<String> board, String cast) throws Exception {
        List<String> log = new ArrayList<>();
        class Seat extends Bot {
            final boolean first;
            Seat(boolean first, java.util.function.Function<JsonObject, JsonObject> f) { super(f); this.first = first; }
            @Override
            public synchronized JsonObject onMessage(JsonObject m) {
                if (first && m.has("log")) for (var l : m.getAsJsonArray("log")) log.add(l.getAsString());
                return super.onMessage(m);
            }
        }
        boolean[] done = { false };
        Seat you = new Seat(true, d -> {
            if (turn(d) >= 2) return concede();
            if (cast != null && !done[0] && is(d, "priority") && opt(d, cast) >= 0) { done[0] = true; return pick(d, opt(d, cast)); }
            return is(d, "target") && opt(d, "Ann") >= 0 ? pick(d, opt(d, "Ann")) : null;
        });
        java.util.function.Function<String, Seat> foe = text -> new Seat(false, d -> {
            if (turn(d) >= 2) return concede();
            if (opt(d, text) >= 0 && !is(d, "priority")) return pick(d, opt(d, text));
            return null;
        });
        BoardsQaTests.play(board, 90, new S("Dave", you), new S("Ann", foe.apply(picks[0])), new S("Ben", foe.apply(picks[1])));
        log.forEach(l -> System.out.println("    " + l));
        return log;
    }

    /** What each opponent picked for a villainous choice stands in the log, with the names in it. */
    static void villainousLog() throws Exception {
        String lib = "p2library=" + many("Island", 20);
        List<String> log = villain(new String[] { "discards 1 card", "You draw a card" }, BigNumberTests.board("p0life=20", "p0hand=Flame Rift;Lightning Bolt", "p0battlefield=Davros, Dalek Creator;" + many("Mountain", 4),
                "p1life=20", "p1hand=Island;Grizzly Bears", "p1battlefield=", "p2life=20", "p2hand=Island;Grizzly Bears", "p2battlefield=", lib), "Cast Flame Rift");
        check(log.stream().filter(l -> l.contains("villainous choice (Davros, Dalek Creator)")).toList().equals(List.of(
                "Resolved: Ann's villainous choice (Davros, Dalek Creator): Ann discards 1 card.",
                "Resolved: Ben's villainous choice (Davros, Dalek Creator): Dave draws a card.")), "one line for each opponent: " + log);
        // the line comes before what the choice does
        int ann = log.indexOf("Resolved: Ann's villainous choice (Davros, Dalek Creator): Ann discards 1 card.");
        check(log.subList(ann, log.size()).stream().anyMatch(l -> l.startsWith("Discard: Ann")), "then the discard: " + log);
    }

    private static String words(String text, String chooser, String controller) throws Exception {
        var m = forge.game.ability.effects.VillainousChoiceEffect.class.getDeclaredMethod("inWords", String.class, String.class, String.class, String.class);
        m.setAccessible(true);
        return Decider.cleanLog("Resolve Stack: X: " + m.invoke(null, text, chooser, controller, "Sycorax Commander")).substring("Resolved: X: ".length());
    }

    /** The words of the other cards' choices, for a chooser and a controller with a name and for the only player here ("You"). */
    static void villainousWords() throws Exception {
        for (String[] w : new String[][] {
                { "That player loses 2 life and you draw two cards.", "Ann loses 2 life and Dave draws two cards.", "You lose 2 life and Dave draws two cards.", "Ann loses 2 life and you draw two cards." },
                { "You may put a Construct, Robot, or Vehicle card from your hand onto the battlefield.", "Dave may put a Construct, Robot, or Vehicle card from their hand onto the battlefield.", null, "You may put a Construct, Robot, or Vehicle card from your hand onto the battlefield." },
                { "Opponent discards their hand, then draws that many cards minus one.", "Ann discards their hand, then draws that many cards minus one.", "You discard your hand, then draw that many cards minus one.", null },
                { "CARDNAME deals damage to opponent equal to the number of cards in their hand.", "Sycorax Commander deals damage to Ann equal to the number of cards in their hand.", null, null },
                { "Destroy all Dalek creatures and each of your opponents loses life equal to the total power of Daleks that died this turn.", "Destroy all Dalek creatures and each of Dave's opponents loses life equal to the total power of Daleks that died this turn.", null, null },
                { "Targeted creature's owner loses 5 life.", "Ann loses 5 life.", "You lose 5 life.", null },
                { "You create a token that's a copy of it.", "Dave creates a token that's a copy of it.", null, "You create a token that's a copy of it." } }) {
            String[][] who = { { "Ann", "Dave" }, { "You", "Dave" }, { "Ann", "You" } };
            for (int i = 0; i < 3; i++) {
                String got = words(w[0], who[i][0], who[i][1]);
                System.out.println("  " + who[i][0] + " for " + who[i][1] + "'s card: " + got);
                if (w[i + 1] != null) check(got.equals(w[i + 1]), w[0] + " -> " + got);
            }
        }
    }

    /**
     * fb-0169: with Arcane Denial and two blue mana you're asked when somebody else casts a spell on their own turn (one opponent and
     * three), and it counters that spell. Kiora's Follower, untapped by Murkfiend Liege in their untap step, can be used in their upkeep
     * when that step is ticked in Settings, Stops.
     */
    static void arcaneDenial() throws Exception {
        for (int players : new int[] { 2, 4 }) {
            HuntStopsTests.Seat you = new HuntStopsTests.Seat("{}", d -> {
                int o = is(d, "priority") && !stackEmpty(d) ? opt(d, "Cast Arcane Denial") : is(d, "target") ? opt(d, "Hill Giant") : -1;
                return o < 0 ? null : pick(d, o);
            });
            BoardsQaTests.Bot[] seats = new BoardsQaTests.Bot[players];
            for (int i = 0; i < players; i++) seats[i] = i == 0 ? you : i == 1 ? HuntStopsTests.bot("Hill Giant") : HuntStopsTests.bot();
            HuntStopsTests.go(HuntStopsTests.board(players, "turn=2", "activeplayer=p1", "p0hand=Arcane Denial", "p0battlefield=Island;Island", "p1hand=Hill Giant", "p1battlefield=" + many("Mountain", 4)),
                    null, forge.game.GameType.Constructed, 2, seats);
            you.show("Arcane Denial, " + players + " players");
            String who = players == 2 ? "Opponent" : "Ally";
            check(you.asked("Hill Giant", "Arcane Denial can respond"), players + " players: Arcane Denial gets its moment: " + you.asks);
            check(BoardsQaTests.count(you.lastState, who, "graveyard", "Hill Giant") == 1, players + " players: and it counters Hill Giant");
        }
        for (boolean ticked : new boolean[] { false, true }) {
            int[] used = { 0 };
            HuntStopsTests.Seat you = new HuntStopsTests.Seat(ticked ? "{'theirStops':['UPKEEP']}" : "{}", d -> {
                if (is(d, "priority") && turn(d) == 2 && stackEmpty(d) && used[0] == 0 && opt(d, "Kiora's Follower") >= 0) { used[0]++; return pick(d, opt(d, "Kiora's Follower")); }
                return is(d, "target") && opt(d, "Forest") >= 0 ? pick(d, opt(d, "Forest")) : null;
            });
            HuntStopsTests.go(HuntStopsTests.board(2, "p0battlefield=Murkfiend Liege;Kiora's Follower|Tapped;Forest|Tapped;Island|Tapped", "p1hand="), null, forge.game.GameType.Constructed, 2, you, HuntStopsTests.bot());
            you.show("Kiora's Follower in their upkeep, ticked " + ticked);
            if (ticked) check(used[0] == 1, "Kiora's Follower can be used in their upkeep: " + you.asks);
        }
    }
}
