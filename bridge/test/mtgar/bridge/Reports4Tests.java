package mtgar.bridge;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * 0.3.3, player reports of Dec 22 2026 (fb-0078 Strionic Resonator, fb-0079 The Mycosynth Gardens). Each entry of TESTS: name,
 * "always" or "named". Uses only helpers that 0.3.2 has too, so the same file runs against the public version.
 */
final class Reports4Tests {
    private Reports4Tests() {}

    static final String[][] TESTS = {
        {"resonatorOwnTurn", "always"}, {"resonatorTheirTurn", "always"}, {"resonatorNewTarget", "always"}, {"resonatorGraveyard", "always"},
        {"resonatorByHand", "always"}, {"resonatorZellix", "always"}, {"gardensReport", "always"}, {"gardensX", "always"}, {"gardensNoMana", "always"}, {"xTargetFamily", "always"},
        {"xTargetOtherCosts", "always"}, {"xTargetSorin", "always"}, {"xTargetCopiers", "always"}, {"xTargetPlayed", "always"},
    };

    static void run(String name) throws Exception {
        switch (name) {
            case "resonatorOwnTurn" -> ownTurn();
            case "resonatorTheirTurn" -> theirTurn();
            case "resonatorNewTarget" -> newTarget();
            case "resonatorGraveyard" -> graveyard();
            case "resonatorByHand" -> byHand();
            case "resonatorZellix" -> zellix();
            case "gardensReport" -> gardensReport();
            case "gardensX" -> gardensX();
            case "gardensNoMana" -> gardensNoMana();
            case "xTargetFamily" -> family();
            case "xTargetOtherCosts" -> otherCosts();
            case "xTargetSorin" -> sorin();
            case "xTargetCopiers" -> copiers();
            case "xTargetPlayed" -> played();
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }

    // ------------------------------------------------------------------ harness

    /**
     * Plays `plan` in order: each entry is the start of an option's words, chosen at the first priority that offers it as payable.
     * `aims` answers target questions, one entry each time one fits; `x` answers X (null: the default). Writes down every question.
     */
    private static final class Seat extends BoardsQaTests.Bot {
        final List<String> log = new ArrayList<>();
        final JsonObject stops;
        JsonObject xAsked;
        int untapped = -1, hand = -1;   // your untapped lands and your hand in the last state before your next turn (untap, draw)
        String paid = "nothing";   // the mana cost asked last

        Seat(String stops, List<String> plan, List<String> aims, Integer x, int endTurn) {
            super(brain(new ArrayList<>(plan), new ArrayList<>(aims), x, endTurn));
            this.stops = stops == null ? null : BoardsQaTests.j(stops);
        }

        private static Function<JsonObject, JsonObject> brain(List<String> plan, List<String> aims, Integer x, int endTurn) {
            return d -> {
                if (d.has("state") && BoardsQaTests.turn(d) >= endTurn) return BoardsQaTests.concede();
                if (BoardsQaTests.is(d, "priority") && !plan.isEmpty()) {
                    JsonObject o = option(d, plan.get(0));
                    if (o != null && !(o.has("affordable") && !o.get("affordable").getAsBoolean())) {
                        plan.remove(0);
                        return BoardsQaTests.pick(d, o.get("id").getAsInt());
                    }
                }
                if (BoardsQaTests.is(d, "number") && x != null) {
                    JsonObject o = null;
                    for (JsonElement e : d.getAsJsonArray("options")) if (ScriptPolicy.str(e.getAsJsonObject(), "label").equals(String.valueOf(x))) o = e.getAsJsonObject();
                    return o != null ? BoardsQaTests.pick(d, o.get("id").getAsInt()) : number(d, x);
                }
                if (BoardsQaTests.is(d, "target") || BoardsQaTests.is(d, "choose") || BoardsQaTests.is(d, "select"))
                    for (int i = 0; i < aims.size(); i++) if (BoardsQaTests.opt(d, aims.get(i)) >= 0) return BoardsQaTests.pick(d, BoardsQaTests.opt(d, aims.remove(i)));
                return needed(d);
            };
        }

        /**
         * "Choose N" (tap, sacrifice, discard, exile for a cost): the first N cards. With Cancel offered "min" is 1 and "pickMin" says how
         * many it needs; the default picks one, which is refused and asked again until the time limit. null: the default answer.
         */
        private static JsonObject needed(JsonObject d) {
            int need = d.has("pickMin") ? d.get("pickMin").getAsInt() : d.has("min") ? d.get("min").getAsInt() : 0;
            if (need < 2 || d.has("ordered") || !BoardsQaTests.is(d, "select") && !BoardsQaTests.is(d, "choose")) return null;
            List<Integer> ids = new ArrayList<>();
            for (JsonElement e : d.getAsJsonArray("options")) if (ids.size() < need && !e.getAsJsonObject().has("button")) ids.add(e.getAsJsonObject().get("id").getAsInt());
            return ids.size() < need ? null : BoardsQaTests.pick(d, ids.stream().mapToInt(Integer::intValue).toArray());
        }

        private String lastAsked = "";
        private int sameAgain = 0;

        /** The same question with the same options over and over: the answer doesn't fit. */
        private void notStuck(JsonObject d) {
            String q = ScriptPolicy.str(d, "kind") + " | " + ScriptPolicy.str(d, "prompt") + " | " + d.get("options");
            boolean at = !BoardsQaTests.is(d, "priority") && q.equals(lastAsked);   // passing priority may well look the same twice
            sameAgain = at ? sameAgain + 1 : 0;
            lastAsked = q;
            if (sameAgain >= 20) throw new AssertionError("asked the same question 20 times in a row: " + ScriptPolicy.str(d, "prompt") + " " + ScriptPolicy.str(d, "lastError"));
        }

        volatile Throwable broken;   // the first error in this seat: play() fails the test with it

        /** An error here used to kill the client thread, and the game waited for this seat until the time limit: now the seat gives up at once. */
        @Override
        public synchronized JsonObject onMessage(JsonObject msg) {
            if (broken == null) try {
                return answer(msg);
            } catch (RuntimeException | Error e) {
                broken = e;
            }
            return "decision".equals(ScriptPolicy.str(msg, "type")) ? BoardsQaTests.concede() : null;
        }

        private JsonObject answer(JsonObject msg) {
            if (msg.has("state") && msg.getAsJsonObject("state").has("turn") && BoardsQaTests.turn(msg) <= 2) {
                untapped = LiveTests.untappedLands(msg, "You");
                JsonObject me = BoardsQaTests.player(msg.getAsJsonObject("state"), "You");
                if (me != null && me.has("hand")) hand = me.getAsJsonArray("hand").size();   // a Seat that plays the opponent doesn't see it
            }
            boolean decision = "decision".equals(ScriptPolicy.str(msg, "type"));
            if (decision) notStuck(msg);
            if (decision && BoardsQaTests.is(msg, "number") && xAsked == null) xAsked = msg;
            JsonObject r = super.onMessage(msg);
            if (decision) {
                String said = "";
                if (r != null && r.has("choose") && r.get("choose").isJsonArray()) for (JsonElement id : r.getAsJsonArray("choose"))
                    for (JsonElement e : msg.getAsJsonArray("options")) if (e.getAsJsonObject().get("id").getAsInt() == id.getAsInt()) said += ScriptPolicy.str(e.getAsJsonObject(), "label") + "; ";
                String s = ScriptPolicy.str(msg, "prompt").replace('\n', ' ');
                if (s.contains("Pay Mana Cost:")) paid = s.substring(s.indexOf("Pay Mana Cost:") + 14).trim();
                log.add("T" + BoardsQaTests.turn(msg) + " " + BoardsQaTests.phase(msg) + " " + ScriptPolicy.str(msg, "kind") + " | " + s.substring(0, Math.min(150, s.length())) + " -> " + said + (r != null && r.has("number") ? r.get("number") : ""));
            }
            if (stops != null && r != null && !r.has("concede")) r.add("smartStops", stops.deepCopy());
            return r;
        }

        Seat show(String title) {
            System.out.println("  " + title);
            for (String l : log) System.out.println("    " + l);
            for (JsonObject k : kept) if (k.toString().contains("othing to target")) System.out.println("    " + k);
            return this;
        }

        int count(String player, String zone, String card) { return BoardsQaTests.count(lastState, player, zone, card); }
        int life() { return BoardsQaTests.player(lastState, "You").get("life").getAsInt(); }
        boolean did(String part) { for (String l : log) if (l.contains(part)) return true; return false; }
    }

    private static JsonObject number(JsonObject d, int n) {
        JsonObject r = new JsonObject();
        r.addProperty("seq", d.get("seq").getAsInt());
        r.addProperty("number", n);
        return r;
    }

    private static JsonObject option(JsonObject d, String start) {
        String[] w = start.split(" & ");   // "Activate League Guildmage & {X}": starts with the first, has the second
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            String l = ScriptPolicy.str(o, "label");
            if (l.startsWith(w[0]) && (w.length == 1 || (l + ScriptPolicy.str(o, "cost")).contains(w[1]))) return o;
        }
        return null;
    }

    private static final String SMART = "{'enabled':true,'oppPace':'off'}", FULL = "{'enabled':false}";

    private static List<String> board(String... lines) {
        List<String> b = new ArrayList<>(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true", "p0life=30", "p1life=30", "p0hand=", "p1hand=",
                "p0library=" + BoardsQaTests.many("Island", 12), "p1library=" + BoardsQaTests.many("Forest", 12), "p1battlefield=" + BoardsQaTests.many("Forest", 4)));
        for (String l : lines) { String k = l.substring(0, l.indexOf('=') + 1); b.removeIf(x -> x.startsWith(k)); b.add(l); }
        return b;
    }

    private static Seat play(Seat you, BoardsQaTests.Bot opp, String... lines) throws Exception {
        BoardsQaTests.play(board(lines), 60, new BoardsQaTests.S("You", you), new BoardsQaTests.S("Opponent", opp != null ? opp : new BoardsQaTests.Bot(d -> null)));
        if (you.broken != null) throw new AssertionError("the test's own seat (You) broke: " + you.broken, you.broken);
        if (opp instanceof Seat o && o.broken != null) throw new AssertionError("the test's own seat (Opponent) broke: " + o.broken, o.broken);
        return you;
    }

    // ------------------------------------------------------------------ fb-0078 Strionic Resonator

    private static final String RES = "Activate Strionic Resonator";

    /** Your turn: Grizzly Bears trigger Soul Warden, {2} open: the option is there and payable, and the trigger resolves twice. */
    static void ownTurn() throws Exception {
        Seat you = play(new Seat(SMART, List.of("Cast Grizzly Bears", RES), List.of("Soul Warden"), null, 2), null,
                "p0hand=Grizzly Bears", "p0battlefield=Soul Warden;Strionic Resonator;Forest;Forest;Forest;Forest").show("your own turn");
        LiveTests.check(you.did(RES), "the ability is offered and chosen");
        LiveTests.check(you.life() == 32, "Soul Warden's trigger resolved twice (30 + 2): " + you.life());
        LiveTests.check(you.untapped == 0, "and {2} was paid: untapped lands " + you.untapped);
    }

    /** The opponent's turn: their creature triggers your Soul Warden. */
    static void theirTurn() throws Exception {
        BoardsQaTests.Bot opp = new Seat(null, List.of("Cast Grizzly Bears"), List.of(), null, 9);
        Seat you = play(new Seat(SMART, List.of(RES), List.of("Soul Warden"), null, 2), opp,
                "activeplayer=p1", "p1hand=Grizzly Bears", "p0battlefield=Soul Warden;Strionic Resonator;Forest;Forest").show("the opponent's turn");
        LiveTests.check(you.did(RES), "the ability is offered and chosen");
        LiveTests.check(you.life() == 32, "Soul Warden's trigger resolved twice (30 + 2): " + you.life());
    }

    /** A trigger with a target: Flametongue Kavu shoots Hill Giant, the copy gets a new target, Centaur Courser. */
    static void newTarget() throws Exception {
        Seat you = play(new Seat(SMART, List.of("Cast Flametongue Kavu", RES), List.of("Hill Giant", "Flametongue Kavu", "Centaur Courser"), null, 2), null,
                "p0hand=Flametongue Kavu", "p0battlefield=Strionic Resonator;" + BoardsQaTests.many("Mountain", 6), "p1battlefield=Hill Giant;Centaur Courser").show("a trigger with a target");
        LiveTests.check(you.did(RES), "the ability is offered and chosen");
        LiveTests.check(you.count("Opponent", "graveyard", "Hill Giant") == 1 && you.count("Opponent", "graveyard", "Centaur Courser") == 1, "both creatures died: the trigger and its copy with a new target");
    }

    /** A trigger from the graveyard: Bridge from Below makes a Zombie, the copy a second one. */
    static void graveyard() throws Exception {
        Seat you = play(new Seat(SMART, List.of("Activate Viscera Seer", RES), List.of("Grizzly Bears", "Bridge from Below"), null, 2), null,
                "p0graveyard=Bridge from Below", "p0battlefield=Viscera Seer;Grizzly Bears;Strionic Resonator;Forest;Forest").show("a trigger from the graveyard");
        LiveTests.check(you.did(RES), "the ability is offered and chosen");
        int zombies = 0;
        for (JsonElement e : BoardsQaTests.player(you.lastState, "You").getAsJsonArray("battlefield")) if (ScriptPolicy.str(e.getAsJsonObject(), "name").startsWith("Zombie")) zombies++;
        LiveTests.check(zombies == 2, "two Zombies: " + zombies);
    }

    /** By hand: with stops off (Full control) every priority asks; the ability is in the list while the trigger is on the stack, and works. */
    static void byHand() throws Exception {
        Seat you = play(new Seat(FULL, List.of("Cast Grizzly Bears", RES), List.of("Soul Warden"), null, 2), null,
                "p0hand=Grizzly Bears", "p0battlefield=Soul Warden;Strionic Resonator;Forest;Forest;Forest;Forest").show("Full control");
        LiveTests.check(you.did(RES) && you.life() == 32, "offered, chosen, the trigger resolved twice: life " + you.life());
    }

    /**
     * Zellix, Sanity Flayer: "Whenever a player mills one or more creature cards, you create a 1/1 black Horror" (one trigger for the
     * whole mill): you copy it, for two Horrors. Every other card of the library is a creature, so any two or three milled have one.
     */
    static void zellix() throws Exception {
        String mill = "Activate Zellix", half = BoardsQaTests.many("Grizzly Bears;Forest", 8), lands = BoardsQaTests.many("Forest", 16);
        String mine = "Zellix, Sanity Flayer;Strionic Resonator;";
        Object[][] rows = {   // title, who is milled, their library, your lands, who mills (your turn: Zellix; theirs: Millstone), copied?, Horrors
            { "your turn, the opponent mills", "Opponent", half, 3, true, true, 2 }, { "your turn, you mill", "You", half, 3, true, true, 2 },
            { "no creature among the three", "Opponent", lands, 3, true, false, 0 },
            { "the opponent's turn, their Millstone on you", "You", half, 2, false, true, 2 }, { "their Millstone on themselves", "Opponent", half, 2, false, true, 2 },
            { "only one land left for the Resonator", "Opponent", half, 2, true, false, 1 },
        };
        List<String> bad = new ArrayList<>();
        for (Object[] w : rows) {
            String title = (String) w[0], who = (String) w[1];
            boolean yours = (Boolean) w[4], copied = (Boolean) w[5];
            int horrors = 0, stops = 0, want = (Integer) w[6], milled = yours ? 3 : 2;
            List<String> plan = yours ? List.of(mill, RES) : List.of(RES), aims = yours ? List.of(who, "Zellix") : List.of("Zellix");
            Seat you = new Seat(SMART, plan, aims, null, 2), opp = yours ? null : new Seat(null, List.of("Activate Millstone"), List.of(who), null, 9);
            you.keep = d -> BoardsQaTests.is(d, "priority") && !BoardsQaTests.stackEmpty(d);
            play(you, opp, yours ? "activeplayer=p0" : "activeplayer=p1", "p0battlefield=" + mine + BoardsQaTests.many("Island", (Integer) w[3]),
                    "p1battlefield=Forest;Forest" + (yours ? "" : ";Millstone"), (who.equals("You") ? "p0" : "p1") + "library=" + w[2]).show(title);
            for (JsonElement e : BoardsQaTests.player(you.lastState, "You").getAsJsonArray("battlefield")) if (ScriptPolicy.str(e.getAsJsonObject(), "name").startsWith("Horror")) horrors++;
            for (JsonObject d : you.decisionsKept) for (JsonElement e : d.getAsJsonObject("state").getAsJsonArray("stack"))
                if (ScriptPolicy.str(e.getAsJsonObject(), "text").contains("black Horror")) { stops++; break; }
            int grave = you.count(who, "graveyard", null), bears = you.count(who, "graveyard", "Grizzly Bears");
            System.out.println("    milled " + grave + " (" + bears + " creatures), stops with the trigger on the stack " + stops + ", copied " + you.did(RES) + ", Horrors " + horrors + ", untapped lands " + you.untapped);
            if (grave != milled || (bears == 0) != (want == 0)) bad.add(title + ": BOARD NOT REACHED, milled " + grave + ", creatures " + bears);
            else if (want > 0 && horrors == 0) bad.add(title + ": BOARD NOT REACHED, creatures milled but no trigger");
            else if (horrors != want || you.did(RES) != copied || copied && stops == 0 || !copied && stops > 0)
                bad.add(title + ": Horrors " + horrors + " instead of " + want + ", copied " + you.did(RES) + ", stops " + stops);
        }
        LiveTests.check(bad.isEmpty(), "Zellix's trigger is copied when it can be: " + bad);
    }

    // ------------------------------------------------------------------ fb-0079 The Mycosynth Gardens

    private static final String GARDENS = "Activate The Mycosynth Gardens";

    private static String values(Seat you) {
        if (you.xAsked == null) return "not asked";
        List<String> v = new ArrayList<>();
        for (JsonElement e : you.xAsked.getAsJsonArray("options")) if (!e.getAsJsonObject().has("button")) v.add(ScriptPolicy.str(e.getAsJsonObject(), "label"));
        return v.isEmpty() ? "any number" : v.toString();
    }

    /**
     * The player's game: cards of the Counter Intelligence precon, no artifact with mana value 0 out (0.3.2 looked for targets with
     * X = 0 only, and never offered the ability). Sol Ring 1, Arcane Signet 2, Cloud Key 3: those X are offered, 3 copies Cloud Key.
     */
    static void gardensReport() throws Exception {
        Seat you = play(new Seat(SMART, List.of(GARDENS), List.of("Cloud Key"), 3, 2), null,
                "p0battlefield=The Mycosynth Gardens;Sol Ring;Arcane Signet;Cloud Key|ChosenType:Artifact;Island;Island;Plains;Mountain").show("Counter Intelligence");
        LiveTests.check(you.did(GARDENS), "the copy ability is offered and chosen");
        LiveTests.check(you.count("You", "battlefield", "Cloud Key") == 2 && you.count("You", "battlefield", "The Mycosynth Gardens") == 0, "The Mycosynth Gardens is a second Cloud Key");
        LiveTests.check(values(you).equals("[1, 2, 3]"), "X is asked with the values that have a target: " + values(you));
    }

    /** Artifacts of mana value 0, 1 and 3: each value works, 2 isn't offered; an X without a target (an old page types 2) costs nothing. */
    static void gardensX() throws Exception {
        String out = "p0battlefield=The Mycosynth Gardens;Ornithopter;Elixir of Immortality;Crystal Ball;Island;Island;Island";
        String[][] rows = { { "0", "Ornithopter" }, { "1", "Elixir of Immortality" }, { "3", "Crystal Ball" } };
        for (String[] w : rows) {
            Seat you = play(new Seat(SMART, List.of(GARDENS), List.of(w[1]), Integer.valueOf(w[0]), 2), null, out).show("X = " + w[0]);
            LiveTests.check(you.count("You", "battlefield", w[1]) == 2, "X = " + w[0] + " makes a second " + w[1]);
            LiveTests.check(you.untapped == 3 - Integer.parseInt(w[0]), "and costs {" + w[0] + "}: untapped lands " + you.untapped);
            LiveTests.check(values(you).equals("[0, 1, 3]"), "X is asked with 0, 1 and 3: " + values(you));
        }
        // the answer 2 is refused with a word and asked again; the second answer is Cancel: nothing is tapped
        int[] asked = { 0 }, left = { -1 };
        BoardsQaTests.Bot b = new BoardsQaTests.Bot(d -> {
            if (BoardsQaTests.turn(d) >= 2) return BoardsQaTests.concede();
            if (BoardsQaTests.is(d, "priority") && asked[0] == 0 && option(d, GARDENS) != null) return BoardsQaTests.pick(d, option(d, GARDENS).get("id").getAsInt());
            if (BoardsQaTests.is(d, "number")) return asked[0]++ == 0 ? number(d, 2) : BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Cancel"));
            if (BoardsQaTests.is(d, "priority") && asked[0] > 0) { left[0] = LiveTests.untappedLands(d, "You"); return BoardsQaTests.concede(); }
            return null;
        });
        b.smartStops = true;
        BoardsQaTests.play(board(out), 60, new BoardsQaTests.S("You", b), new BoardsQaTests.S("Opponent", new BoardsQaTests.Bot(d -> null)));
        LiveTests.check(asked[0] == 2 && left[0] == 3, "X = 2 is refused and asked again, Cancel leaves all three Islands untapped: asked " + asked[0] + ", untapped " + left[0]);
    }

    /** Only a Crystal Ball (3): not offered with two Islands (the Gardens can't pay for itself), and the turn doesn't wait for it; with three it is. */
    static void gardensNoMana() throws Exception {
        for (int lands : new int[] { 2, 3 }) {
            Seat you = play(new Seat("{'enabled':true,'oppPace':'off','autoEndTurn':true}", List.of(GARDENS), List.of("Crystal Ball"), 3, 2), null,
                    "p0battlefield=The Mycosynth Gardens;Crystal Ball|Tapped;" + BoardsQaTests.many("Island", lands)).show(lands + " Islands");
            LiveTests.check(you.did(GARDENS) == (lands == 3), "with " + lands + " Islands: " + (lands == 3 ? "offered" : "not offered as payable"));
            LiveTests.check(you.did("T1 MAIN1 priority") == (lands == 3), "with " + lands + " Islands your turn " + (lands == 3 ? "asks" : "doesn't wait for it") + ": " + you.log);
            LiveTests.check(you.count("You", "battlefield", "Crystal Ball") == (lands == 3 ? 2 : 1), "Crystal Balls: " + you.count("You", "battlefield", "Crystal Ball"));
        }
    }

    /**
     * The other cards whose target depends on the X you pay. Nothing on the board has the value 0, so 0.3.2 offered none of them. Must be
     * offered as payable with 15 lands. "?" = printed only (it needs more than this board: something exiled with it, a spell on the stack).
     */
    static void family() throws Exception {
        String[] permanents = { "Gorilla Shaman", "Hearth Kami", "Deepfire Elemental", "Linessa, Zephyr Mage", "Entrancing Lyre", "Minamo Sightbender", "Ent-Draught Basin", "Plaguebearer",
            "Sequence Engine", "Geth, Lord of the Vault", "Jet Collector", "Lazav, the Multifarious", "Likeness Looter", "Lazotep Quarry", "Tameshi, Reality Architect", "Rydia, Summoner of Mist",
            "?Myra the Magnificent", "?League Guildmage", "?Bronzebeak Foragers", "?Gelatinous Cube", "?Shelob, Dread Weaver" };
        String[] spells = { "Detonate", "Disembowel", "Dominate", "Entrancing Melody", "Killing Glare", "Kaervek's Purge", "Lullmage's Domination", "Repeal", "Stolen by the Fae", "Molder", "Gang Up",
            "Blue Sun's Twilight", "Finale of Eternity", "Postmortem Lunge", "Dance of the Manse", "Agadeem's Awakening", "March of Otherworldly Light", "March of Burgeoning Life", "?Finale of Promise" };
        String lands = "Plains;Plains;Plains;Island;Island;Island;Swamp;Swamp;Swamp;Mountain;Mountain;Mountain;Forest;Forest;Forest";
        List<String> yes = new ArrayList<>(), no = new ArrayList<>();
        for (boolean spell : new boolean[] { false, true }) for (String w : spell ? spells : permanents) {
            String card = w.startsWith("?") ? w.substring(1) : w, start = (spell ? "Cast " : "Activate ") + card;
            boolean[] offered = { false };
            List<String> seen = new ArrayList<>();   // every option of this card, to tell a missing one from one that can't be paid
            BoardsQaTests.Bot b = new BoardsQaTests.Bot(d -> {
                if (!BoardsQaTests.is(d, "priority")) return null;
                seen.add(BoardsQaTests.phase(d));
                for (JsonElement e : d.getAsJsonArray("options")) {
                    JsonObject o = e.getAsJsonObject();
                    if (ScriptPolicy.str(o, "label").contains(card)) seen.add(ScriptPolicy.str(o, "label") + " | cost " + o.get("cost") + " | affordable " + o.get("affordable") + " " + ScriptPolicy.str(o, "why"));
                    if (ScriptPolicy.str(o, "label").startsWith(start) && (spell || ScriptPolicy.str(o, "cost").contains("{X}")) && !(o.has("affordable") && !o.get("affordable").getAsBoolean())) offered[0] = true;
                }
                return BoardsQaTests.concede();
            });
            b.smartStops = true;   // the list the table gets: only that one has "cost" (the plain list doesn't)
            BoardsQaTests.play(board("p0hand=" + (spell ? card : ""), "p0battlefield=" + lands + (spell ? "" : ";" + card), "p0graveyard=Grizzly Bears;Mind Stone;Divination;Opt;History of Benalia",
                    "p1graveyard=Grizzly Bears;Mind Stone", "p1battlefield=Forest;Grizzly Bears;Mind Stone;Howling Mine"), 40, new BoardsQaTests.S("You", b), new BoardsQaTests.S("Opponent", new BoardsQaTests.Bot(d -> null)));
            if (!offered[0] || w.equals("Gorilla Shaman") || w.equals("Entrancing Lyre")) System.out.println("    " + w + ": " + seen);
            (offered[0] ? yes : no).add(w);
        }
        System.out.println("  offered (" + yes.size() + "): " + yes);
        System.out.println("  not offered (" + no.size() + "): " + no);
        no.removeIf(w -> w.startsWith("?"));
        LiveTests.check(no.isEmpty(), "every one with a target is offered; missing: " + no);
    }

    /** X paid with something other than mana (loyalty, counters, tapping, sacrificing): offered when some X has a target and can be paid, else not. */
    static void otherCosts() throws Exception {
        String[][] rows = {   // card, its place, more of yours, offered?
            { "Sorin, Vengeful Bloodlord", "|Counters:LOYALTY=4", "", "yes" }, { "Sorin, Vengeful Bloodlord", "|Counters:LOYALTY=1", "", "no" },
            { "Tamiyo, Compleated Sage", "|Counters:LOYALTY=4", "", "yes" }, { "Simic Manipulator", "|Counters:P1P1=3", "", "yes" }, { "Simic Manipulator", "|Counters:P1P1=1", "", "yes" },   // a 1/2 then: its own target
            { "Simic Manipulator", "", "", "no" },   // no counter to remove
            { "Aryel, Knight of Windgrace", "", ";White Knight;White Knight", "yes" }, { "Ruthless Technomancer", "", ";Ornithopter;Ornithopter", "yes" },
            { "Ruthless Technomancer", "", "", "no" },   // no artifact
            // only Treasures ("=": no Swamps): {2}{B} takes three, the Bears two more
            { "Ruthless Technomancer", "", "=T:c_a_treasure_sac;T:c_a_treasure_sac;T:c_a_treasure_sac", "no" },
            { "Ruthless Technomancer", "", "=T:c_a_treasure_sac;T:c_a_treasure_sac;T:c_a_treasure_sac;T:c_a_treasure_sac;T:c_a_treasure_sac", "yes" },
        };
        List<String> bad = new ArrayList<>();
        // Smart stops on and off: two different lists. The costs of Aryel and Technomancer say X as printed ("Tap X untapped Knights"),
        // Manipulator's says "one or more"; the targets of all three depend on X.
        for (boolean smart : new boolean[] { true, false }) for (String[] w : rows) {
            boolean[] offered = { false };
            List<String> seen = new ArrayList<>();
            BoardsQaTests.Bot b = new BoardsQaTests.Bot(d -> {
                if (!BoardsQaTests.is(d, "priority")) return null;
                for (JsonElement e : d.getAsJsonArray("options")) {
                    JsonObject o = e.getAsJsonObject();
                    String l = ScriptPolicy.str(o, "label");
                    if (l.contains(w[0])) seen.add(l + " | cost " + o.get("cost") + " | affordable " + o.get("affordable") + " " + ScriptPolicy.str(o, "why"));
                    if (l.startsWith("Activate " + w[0]) && l.matches("(?s).*(-X|power X|counters removed this way).*") && !(o.has("affordable") && !o.get("affordable").getAsBoolean())) offered[0] = true;
                }
                return BoardsQaTests.concede();
            });
            b.smartStops = smart;
            BoardsQaTests.play(board("p0battlefield=" + (w[2].startsWith("=") ? w[2].substring(1) + ";" + w[0] + w[1] : "Swamp;Swamp;Swamp;Swamp;" + w[0] + w[1] + w[2]), "p0graveyard=Grizzly Bears", "p1battlefield=Forest;Grizzly Bears"), 40,
                    new BoardsQaTests.S("You", b), new BoardsQaTests.S("Opponent", new BoardsQaTests.Bot(d -> null)));
            String row = (smart ? "smart stops on: " : "smart stops off: ") + w[0] + w[1] + w[2];
            System.out.println("  " + row + ": " + (offered[0] ? "offered" : "not offered") + ", should be " + w[3] + "\n      " + seen);
            if (offered[0] != w[3].equals("yes")) bad.add(row);
        }
        LiveTests.check(bad.isEmpty(), "wrong: " + bad);
    }

    private static String tapped(Seat you, String player, String card) {
        String out = "";
        for (JsonElement e : BoardsQaTests.player(you.lastState, player).getAsJsonArray("battlefield")) {
            JsonObject c = e.getAsJsonObject();
            if (ScriptPolicy.str(c, "name").equals(card)) out += c.get("tapped").getAsBoolean() ? "tapped" : "untapped";
        }
        return out;
    }

    private static void result(Seat you, String title, String result) {
        String aim = "no target asked";
        for (String l : you.log) if (l.contains(" target | ")) aim = l.substring(l.lastIndexOf("-> ") + 3);
        System.out.println("    = " + title + ": X asked with " + values(you) + ", target " + aim + " asked to pay " + you.paid + ", untapped lands left " + you.untapped + ", " + result);
    }

    /** The family as a player plays it: press the ability, choose X, choose the target, pay, and the target is really affected. */
    static void played() throws Exception {
        List<String> bad = new ArrayList<>();   // a wrong card doesn't stop the others
        Seat you = null;
        int stone, ball;
        for (String stops : new String[] { SMART, FULL }) {   // Settings > Stops > Smart stops: on (the default) and off
            you = play(new Seat(stops, List.of("Activate Gorilla Shaman"), List.of("Mind Stone"), 2, 2), null,
                    "p0battlefield=Gorilla Shaman;" + BoardsQaTests.many("Mountain", 6), "p1battlefield=Forest;Mind Stone;Crystal Ball").show("Gorilla Shaman {X}{X}{1}, stops " + stops);
            stone = you.count("Opponent", "graveyard", "Mind Stone");
            ball = you.count("Opponent", "battlefield", "Crystal Ball");
            result(you, "Gorilla Shaman", "Mind Stone in the graveyard " + stone + ", Crystal Ball still out " + ball);
            ok(bad, stone == 1 && ball == 1 && you.paid.equals("{5}") && values(you).equals("[2, 3]"), "Gorilla Shaman, X = 2: Mind Stone destroyed for five mana, X asked with 2 and 3");
        }

        you = play(new Seat(SMART, List.of("Activate Hearth Kami"), List.of("Mind Stone"), 2, 2), null,
                "p0battlefield=Hearth Kami;Mountain;Mountain;Mountain", "p1battlefield=Forest;Mind Stone;Crystal Ball").show("Hearth Kami {X}, sacrifice it");
        stone = you.count("Opponent", "graveyard", "Mind Stone");
        int kami = you.count("You", "graveyard", "Hearth Kami");
        result(you, "Hearth Kami", "Mind Stone in the graveyard " + stone + ", Hearth Kami in yours " + kami);
        ok(bad, stone == 1 && kami == 1 && you.paid.equals("{2}") && values(you).equals("[2, 3]"), "Hearth Kami, X = 2: itself sacrificed, Mind Stone destroyed for two mana, X asked with 2 and 3");

        // power 2 and 3: with X = 2 only the Bears can be chosen; they are still tapped after their controller's untap step
        you = play(new Seat(SMART, List.of("Activate Entrancing Lyre"), List.of("Hill Giant", "Grizzly Bears"), 2, 2), null,
                "p0battlefield=Entrancing Lyre;Island;Island;Island", "p1battlefield=Forest;Grizzly Bears;Hill Giant").show("Entrancing Lyre {X}, {T}");
        String bears = tapped(you, "Opponent", "Grizzly Bears"), giant = tapped(you, "Opponent", "Hill Giant");
        result(you, "Entrancing Lyre", "in turn " + you.lastState.get("turn") + " Grizzly Bears " + bears + ", Hill Giant " + giant);
        ok(bad, bears.equals("tapped") && giant.equals("untapped") && you.paid.equals("{2}"), "Entrancing Lyre, X = 2: Grizzly Bears tapped for two mana, Hill Giant (power 3) not");

        you = play(new Seat(SMART, List.of("Activate Geth, Lord of the Vault"), List.of("Grizzly Bears"), 2, 2), null,
                "p0battlefield=Geth, Lord of the Vault;" + BoardsQaTests.many("Swamp", 6), "p1graveyard=Grizzly Bears;Hill Giant").show("Geth, Lord of the Vault {X}{B}");
        int mine = you.count("You", "battlefield", "Grizzly Bears"), milled = you.count("Opponent", "graveyard", "Forest");
        result(you, "Geth", "Grizzly Bears on your side " + mine + " (" + tapped(you, "You", "Grizzly Bears") + "), Forests milled " + milled);
        ok(bad, mine == 1 && milled == 2 && you.paid.equals("{2}{B}") && values(you).equals("[2, 4]"), "Geth, X = 2: the opponent's Grizzly Bears are yours for three mana, two cards milled, X asked with 2 and 4");

        // X that isn't mana: Knights to tap, artifacts to sacrifice, counters to remove
        you = play(new Seat(SMART, List.of("Activate Aryel, Knight of Windgrace & power X"), List.of("Grizzly Bears"), 2, 2), null,
                "p0battlefield=Aryel, Knight of Windgrace;White Knight;White Knight;Swamp;Swamp", "p1battlefield=Forest;Grizzly Bears;Hill Giant").show("Aryel {B}, {T}, tap X Knights");
        int bear = you.count("Opponent", "graveyard", "Grizzly Bears");
        result(you, "Aryel", "Grizzly Bears in the graveyard " + bear);
        ok(bad, bear == 1 && you.paid.equals("{B}"), "Aryel, X = 2: Grizzly Bears destroyed for {B} and two Knights");

        you = play(new Seat(SMART, List.of("Activate Ruthless Technomancer"), List.of("Grizzly Bears"), 2, 2), null,
                "p0battlefield=Ruthless Technomancer;Ornithopter;Ornithopter;Swamp;Swamp;Swamp;Swamp", "p0graveyard=Grizzly Bears").show("Ruthless Technomancer {2}{B}, sacrifice X artifacts");
        int back = you.count("You", "battlefield", "Grizzly Bears"), gone = you.count("You", "graveyard", "Ornithopter");
        result(you, "Ruthless Technomancer", "Grizzly Bears back " + back + ", Ornithopters sacrificed " + gone);
        ok(bad, back == 1 && gone == 2 && you.paid.equals("{2}{B}"), "Ruthless Technomancer, X = 2: Grizzly Bears back for {2}{B} and two artifacts");

        you = play(new Seat(SMART, List.of("Activate Simic Manipulator"), List.of("Grizzly Bears"), 2, 2), null,
                "p0battlefield=Simic Manipulator|Counters:P1P1=3;Island", "p1battlefield=Forest;Grizzly Bears;Hill Giant").show("Simic Manipulator {T}, remove X counters");
        int stolen = you.count("You", "battlefield", "Grizzly Bears");
        result(you, "Simic Manipulator", "Grizzly Bears on your side " + stolen);
        ok(bad, stolen == 1, "Simic Manipulator, X = 2: Grizzly Bears are yours");
        wrongX(bad);
        LiveTests.check(bad.isEmpty(), "wrong: " + bad);
    }

    private static void ok(List<String> bad, boolean right, String what) {
        if (right) return;
        System.out.println("    WRONG: " + what);
        bad.add(what);
    }

    /** An X without a target: "equals X" refuses it in words and asks again; "X or less" takes the ability back with a word. Nothing is paid either way. */
    private static void wrongX(List<String> bad) throws Exception {
        String[] said = { "" };
        int[] asked = { 0 }, left = { -1 };
        BoardsQaTests.Bot b = new BoardsQaTests.Bot(d -> {
            if (BoardsQaTests.turn(d) >= 2) return BoardsQaTests.concede();
            if (BoardsQaTests.is(d, "priority") && asked[0] == 0 && option(d, "Activate Gorilla Shaman") != null) return BoardsQaTests.pick(d, option(d, "Activate Gorilla Shaman").get("id").getAsInt());
            if (BoardsQaTests.is(d, "number")) {
                if (asked[0]++ == 0) return number(d, 1);
                said[0] = ScriptPolicy.str(d, "lastError");
                return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Cancel"));
            }
            if (BoardsQaTests.is(d, "priority") && asked[0] > 0) { left[0] = LiveTests.untappedLands(d, "You"); return BoardsQaTests.concede(); }
            return null;
        });
        b.smartStops = true;
        BoardsQaTests.play(board("p0battlefield=Gorilla Shaman;" + BoardsQaTests.many("Mountain", 6), "p1battlefield=Forest;Mind Stone"), 60, new BoardsQaTests.S("You", b), new BoardsQaTests.S("Opponent", new BoardsQaTests.Bot(d -> null)));
        System.out.println("    = Gorilla Shaman, X = 1: asked " + asked[0] + " times, said \"" + said[0] + "\", untapped lands " + left[0]);
        ok(bad, asked[0] == 2 && said[0].contains("Nothing to target with that X") && left[0] == 6, "Gorilla Shaman, X = 1 has no target: refused in words, asked again, nothing paid");

        Seat you = play(new Seat(SMART, List.of("Activate Entrancing Lyre"), List.of("Hill Giant"), 1, 2), null,
                "p0battlefield=Entrancing Lyre;Island;Island;Island", "p1battlefield=Forest;Hill Giant").show("Entrancing Lyre, X = 1");
        String word = "";
        for (JsonObject k : you.kept) if (ScriptPolicy.str(k, "text").contains("nothing to target with X = 1")) word = ScriptPolicy.str(k, "text");
        result(you, "Entrancing Lyre, X = 1", "said \"" + word + "\", Lyre " + tapped(you, "You", "Entrancing Lyre") + ", Hill Giant " + tapped(you, "Opponent", "Hill Giant"));
        ok(bad, !word.isEmpty() && you.untapped == 3 && tapped(you, "You", "Entrancing Lyre").equals("untapped") && tapped(you, "Opponent", "Hill Giant").equals("untapped"), "Entrancing Lyre, X = 1 with only a Hill Giant: taken back with a word, nothing paid");
    }

    /** Sorin's -X with Grizzly Bears and Hill Giant in your graveyard: X is 2 or 4, 2 brings the Bears back and costs 2 loyalty. */
    static void sorin() throws Exception {
        Seat you = play(new Seat(SMART, List.of("Activate Sorin, Vengeful Bloodlord & X"), List.of("Grizzly Bears"), 2, 2) , null,
                "p0battlefield=Swamp;Sorin, Vengeful Bloodlord|Counters:LOYALTY=5", "p0graveyard=Grizzly Bears;Hill Giant").show("Sorin");
        System.out.println("    X: " + values(you));
        LiveTests.check(you.count("You", "battlefield", "Grizzly Bears") == 1, "Grizzly Bears are back");
        LiveTests.check(values(you).equals("[2, 4]"), "X is asked with 2 and 4: " + values(you));
    }

    /** "Copy target instant or sorcery spell you control with mana value X": you are asked with Divination on the stack, and draw four. */
    static void copiers() throws Exception {
        List<String> bad = new ArrayList<>();
        String[][] rows = { { "League Guildmage", "Island;Island;Island;Mountain;Mountain;Mountain;Mountain" }, { "Resonance Technician", "Island;Island;Island;Ornithopter;Ornithopter;Ornithopter" } };
        for (String[] w : rows) {
            Seat you = play(new Seat(SMART, List.of("Cast Divination", "Activate " + w[0] + " & X"), List.of("Divination"), 3, 2), null, "p0hand=Divination", "p0battlefield=" + w[0] + ";" + w[1]).show(w[0]);
            ok(bad, you.did("Activate " + w[0]), w[0] + ": you are asked with your Divination on the stack");
            ok(bad, you.hand == 4, w[0] + ": Divination and its copy draw four: " + you.hand);
        }
        LiveTests.check(bad.isEmpty(), "wrong: " + bad);
    }
}
