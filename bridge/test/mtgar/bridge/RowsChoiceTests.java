package mtgar.bridge;

import static mtgar.bridge.BoardsQaTests.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/** 0.3.3 checklist rows: votes, orders, damage and other choices. Each entry of TESTS: name, "always" or "named" (runs only when named). */
final class RowsChoiceTests {
    private RowsChoiceTests() {}

    static final String[][] TESTS = {
        {"rowsWords", "always"}, {"rowsAutoOrder", "always"}, {"rowsVotes", "always"}, {"rowsJoinForces", "always"},
        {"rowsNamedChoices", "always"}, {"rowsThievery", "always"}, {"rowsDungeon", "always"}, {"rowsDamage", "always"},
        {"rowsSiege", "always"}, {"rowsBlockWhy", "always"}, {"rowsAttackAgain", "always"}, {"rowsOathbreaker", "always"},
        {"rowsRepeatCaps", "always"}, {"rowsOwnEndlessLoop", "always"}, {"rowsOwnLoopNotice", "always"}, {"rowsCoinFlips", "always"}, {"rowsSticker", "always"},
        {"rowsRepeatLibrary", "always"}, {"rowsRepeatStackDraws", "always"}, {"rowsNoOfferDredge", "always"}, {"rowsNoOfferUntapFirst", "always"}, {"rowsLifeFirst", "always"}, {"rowsLifeSetOff", "always"}, {"rowsLifeSaid", "always"}, {"rowsStackPack", "always"}, {"rowsConfirmText", "always"},
        {"rowsSmallWords", "always"}, {"rowsOpponentChose", "always"}, {"rowsOffers", "always"}, {"rowsPatchedScripts", "always"}, {"rowsTeamWords", "always"}, {"rowsRepeatSameCards", "always"}, {"rowsPackRejoin", "always"}, {"rowsOrderAbout", "always"}, {"rowsKeptOrder", "always"}, {"rowsManaRounds", "always"}, {"rowsEndlessCombat", "always"},
    };

    private static final List<String> WRONG = new ArrayList<>();

    /** Every check of a row says how it went, and the row goes on: one run shows all that is wrong. It still fails at the end. */
    private static void check(boolean ok, String what) {
        System.out.println((ok ? "  ok: " : "  WRONG: ") + (what.length() > 900 ? what.substring(0, 900) + "..." : what));
        if (!ok) WRONG.add(what);
    }

    static void run(String name) throws Exception {
        WRONG.clear();
        try {
            row(name);
        } catch (Exception | AssertionError e) {
            if (WRONG.isEmpty()) throw e;
            e.printStackTrace(System.out);   // often only what the first wrong check led to
        }
        if (!WRONG.isEmpty()) throw new AssertionError(WRONG.size() + " wrong: " + String.join(" ;; ", WRONG));
    }

    private static void row(String name) throws Exception {
        switch (name) {
            case "rowsWords" -> words();
            case "rowsAutoOrder" -> autoOrder();
            case "rowsVotes" -> votes();
            case "rowsJoinForces" -> joinForces();
            case "rowsNamedChoices" -> namedChoices();
            case "rowsThievery" -> thievery();
            case "rowsDungeon" -> dungeon();
            case "rowsDamage" -> damage();
            case "rowsSiege" -> siege();
            case "rowsBlockWhy" -> blockWhy();
            case "rowsAttackAgain" -> attackAgain();
            case "rowsOathbreaker" -> oathbreaker();
            case "rowsRepeatCaps" -> repeatCaps();
            case "rowsOwnEndlessLoop" -> ownEndlessLoop();
            case "rowsOwnLoopNotice" -> ownLoopNotice();
            case "rowsCoinFlips" -> coinFlips();
            case "rowsSticker" -> sticker();
            case "rowsRepeatLibrary" -> repeatLibrary();
            case "rowsRepeatStackDraws" -> repeatStackDraws();
            case "rowsNoOfferDredge" -> noOfferDredge();
            case "rowsNoOfferUntapFirst" -> noOfferUntapFirst();
            case "rowsLifeFirst" -> lifeFirst();
            case "rowsLifeSetOff" -> lifeSetOff();
            case "rowsLifeSaid" -> lifeSaid();
            case "rowsStackPack" -> stackPack();
            case "rowsConfirmText" -> confirmText();
            case "rowsSmallWords" -> smallWords();
            case "rowsOpponentChose" -> opponentChose();
            case "rowsOffers" -> offers();
            case "rowsPatchedScripts" -> patchedScripts();
            case "rowsTeamWords" -> teamWords();
            case "rowsKeptOrder" -> keptOrder();
            case "rowsManaRounds" -> manaRounds();
            case "rowsOrderAbout" -> orderAbout();
            case "rowsPackRejoin" -> packRejoin();
            case "rowsRepeatSameCards" -> repeatSameCards();
            case "rowsEndlessCombat" -> endlessCombat();
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }

    // ------------------------------------------------------------------ harness

    private static List<String> board(int players, String... lines) {
        List<String> b = new ArrayList<>(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true"));
        for (int i = 0; i < players; i++) {
            b.add("p" + i + "life=30");
            b.add("p" + i + "hand=");
            b.add("p" + i + "library=" + many(i == 0 ? "Island" : "Mountain", 12));
            b.add("p" + i + "battlefield=" + (i == 0 ? "Island" : "Mountain"));
        }
        for (String l : lines) { String k = l.substring(0, l.indexOf('=') + 1); b.removeIf(x -> x.startsWith(k)); b.add(l); }
        return b;
    }

    /** A seat that keeps every question but priority and payments, casts these cards in order on an empty stack, and gives up after a turn. */
    private static final class Seat extends Bot {
        final List<JsonObject> asked = new ArrayList<>();
        final StringBuilder log = new StringBuilder();
        int boards = 0;   // updates that carried the whole board

        Seat(int lastTurn, Function<JsonObject, JsonObject> extra, String... casts) {
            super(brain(lastTurn, extra, casts));
        }

        private static Function<JsonObject, JsonObject> brain(int lastTurn, Function<JsonObject, JsonObject> extra, String... casts) {
            int[] i = { 0 };
            return d -> {
                if (d.has("state") && turn(d) > lastTurn) return concede();
                JsonObject r = extra == null ? null : extra.apply(d);
                if (r != null) return r;
                if (is(d, "priority") && i[0] < casts.length && stackEmpty(d)) {
                    int o = opt(d, "Cast " + casts[i[0]]);
                    if (o >= 0) { i[0]++; return pick(d, o); }
                }
                return null;
            };
        }

        @Override
        public synchronized JsonObject onMessage(JsonObject m) {
            if ("update".equals(ScriptPolicy.str(m, "type")) && m.has("state")) boards++;
            if (m.has("log")) log.append(m.get("log")).append('\n');
            if ("decision".equals(ScriptPolicy.str(m, "type")) && !is(m, "priority") && !is(m, "payMana") && asked.size() < 400) asked.add(m);
            return super.onMessage(m);
        }

        /** The first question whose prompt has all of these, or null. */
        JsonObject q(String... parts) {
            for (JsonObject d : asked) {
                boolean all = true;
                for (String p : parts) if (!ScriptPolicy.str(d, "prompt").contains(p)) all = false;
                if (all) return d;
            }
            return null;
        }

        int count(String part) { int n = 0; for (JsonObject d : asked) if (ScriptPolicy.str(d, "prompt").contains(part)) n++; return n; }

        String prompts() {
            StringBuilder b = new StringBuilder();
            for (JsonObject d : asked) if (!is(d, "mulligan")) b.append("\n      ").append(ScriptPolicy.str(d, "kind")).append(": ").append(ScriptPolicy.str(d, "prompt").replace("\n", " / ")).append("  [").append(labels(d)).append(']');
            return b.toString();
        }
    }

    private static String labels(JsonObject d) {
        List<String> l = new ArrayList<>();
        for (JsonElement e : d.getAsJsonArray("options")) l.add(ScriptPolicy.str(e.getAsJsonObject(), "label"));
        return String.join(" | ", l);
    }

    private static String prompt(JsonObject d) { return d == null ? "(never asked)" : ScriptPolicy.str(d, "prompt"); }

    private static Seat idle(int lastTurn) { return new Seat(lastTurn, null); }

    private static JsonObject matching(JsonObject d, String labelRegex) {
        List<Integer> ids = new ArrayList<>();
        for (JsonElement e : d.getAsJsonArray("options")) if (ScriptPolicy.str(e.getAsJsonObject(), "label").matches(labelRegex)) ids.add(e.getAsJsonObject().get("id").getAsInt());
        return pick(d, ids.stream().mapToInt(i -> i).toArray());
    }

    private static void same(String what, String got, String want) { check(want.equals(got), what + ": " + got); }

    // ------------------------------------------------------------------ words only

    static void words() {
        // votes (D51, D53)
        Map<String, List<String>> t = new LinkedHashMap<>();
        t.put("Time", List.of("Alice", "Bob"));
        t.put("Money", List.of("Carol"));
        same("votes so far", ChoiceWords.vote("Expropriate", t, null), "Expropriate: Alice, Bob: Time. Carol: Money. Your vote?");
        same("first vote", ChoiceWords.vote("Expropriate", Map.of(), null), "Expropriate: Your vote?");
        same("somebody else's vote", ChoiceWords.vote("Expropriate", Map.of("Time", List.of("You")), "Bob"), "Expropriate: You: Time. Choose Bob's vote.");
        same("a sentence as a choice", ChoiceWords.voteName("If return gets more votes, each player returns up to two cards from their graveyard to their hand, then you exile CARDNAME."), "Return");
        same("directions", String.valueOf(ChoiceWords.directions("Alice", "Carol")), "[Left (next: Alice), Right (next: Carol)]");
        same("join forces", ChoiceWords.joinForces("Minds Aglow", 5), "Minds Aglow: how much mana do you pay? 5 paid so far.");
        same("dig until", ChoiceWords.digUntil("Oath of Druids", "creature card", true, "Battlefield", "Graveyard"),
                "Oath of Druids: reveal cards from the top of your library until you reveal a creature card? That card goes onto the battlefield, the rest into your graveyard.");
        same("myriad", ChoiceWords.copyPermanent("Caller of the Pack", "Copy this permanent? (Bob)", true), "Create a copy of Caller of the Pack attacking Bob?");
        // bare "Choose" (D74)
        String strife = "Flying\\nAs Archangel of Strife enters, each player chooses war or peace.\\nCreatures controlled by players who chose war get +3/+0.\\nCreatures controlled by players who chose peace get +0/+3.";
        same("Archangel of Strife", ChoiceWords.choose("Archangel of Strife", strife, List.of("War", "Peace"), 1),
                "Archangel of Strife: choose one. War: Creatures controlled by players who chose war get +3/+0. Peace: Creatures controlled by players who chose peace get +0/+3.");
        same("Torment of Hailfire", ChoiceWords.choose("Torment of Hailfire", "Repeat the following process X times.", List.of("You lose 3 life unless you discard a card."), 1), "Torment of Hailfire: choose one.");
        // Auto's damage split (D17): lethal amounts, can't die, damage -> split (the last entry past `blockers` is the player)
        Object[][] split = {   // lethal, can't die, worth
            { "Hill Giant into Craw Wurm and Bears", new int[] { 4, 2 }, new boolean[] { false, false }, new int[] { 150, 70 }, 2, 3, "[1, 2]" },
            { "a 5/5 Dragon and two 1/1 tokens, 5 damage", new int[] { 5, 1, 1 }, new boolean[3], new int[] { 200, 25, 25 }, 3, 5, "[5, 0, 0]" },
            { "the same, 6 damage: a token too", new int[] { 5, 1, 1 }, new boolean[3], new int[] { 200, 25, 25 }, 3, 6, "[5, 1, 0]" },
            { "the same, 4 damage: the tokens, the rest on the Dragon", new int[] { 5, 1, 1 }, new boolean[3], new int[] { 200, 25, 25 }, 3, 4, "[2, 1, 1]" },
            { "three small ones are worth more than one", new int[] { 3, 1, 1, 1 }, new boolean[4], new int[] { 60, 45, 45, 45 }, 4, 3, "[0, 1, 1, 1]" },
            { "Craw Wurm into Colossus and Elves", new int[] { 11, 1 }, new boolean[] { true, false }, new int[] { 400, 45 }, 2, 6, "[5, 1]" },
            { "the same, the other way round", new int[] { 1, 11 }, new boolean[] { false, true }, new int[] { 45, 400 }, 2, 6, "[1, 5]" },
            { "nobody can die", new int[] { 11, 11 }, new boolean[] { true, true }, new int[] { 400, 400 }, 2, 6, "[6, 0]" },
            { "enough for both, no trample", new int[] { 4, 2 }, new boolean[2], new int[] { 150, 70 }, 2, 7, "[5, 2]" },
            { "trample with enough: Forge's own split", new int[] { 4, 2, 20 }, new boolean[2], new int[] { 150, 70 }, 2, 9, "null" },
            { "trample, short: kills the best it can, none to the player", new int[] { 4, 2, 20 }, new boolean[2], new int[] { 150, 70 }, 2, 5, "[4, 1, 0]" },
            { "one blocker", new int[] { 4 }, new boolean[1], new int[] { 70 }, 1, 3, "null" },
        };
        for (Object[] s : split) same((String) s[0], java.util.Arrays.toString(ChoiceWords.splitToKill((int[]) s[1], (boolean[]) s[2], (int[]) s[3], (Integer) s[4], (Integer) s[5])), (String) s[6]);
        int[] crowd = new int[20], w20 = new int[20];
        java.util.Arrays.fill(crowd, 1); java.util.Arrays.fill(w20, 25);
        crowd[19] = 5; w20[19] = 200;
        check(ChoiceWords.splitToKill(crowd, new boolean[20], w20, 20, 5)[19] == 5, "a crowd of 20: the Dragon first");
        // coin flips (D44)
        CoinFlips f = new CoinFlips();
        f.add(new CoinFlips.Flip("Mana Clash", "you", true, false), "Your flip comes up heads");
        same("a single flip keeps its words", f.take(), "Your flip comes up heads");
        check(f.take() == null, "nothing held after it is told");
        for (int i = 0; i < 4; i++) f.add(new CoinFlips.Flip("Mana Clash", i % 2 == 0 ? "you" : "Bob", i != 1, false), "x");
        same("four flips", f.take(), "Mana Clash: you flipped 2 coins (2 heads); Bob flipped 2 coins (1 heads, 1 tails).");
        for (int i = 0; i < 8; i++) f.add(new CoinFlips.Flip("Okaun", "you", i < 5, true), "x");
        same("so far", f.soFar("Okaun", "you"), " 8 flips so far: 5 won, 3 lost.");
        same("other card: not said", f.soFar("Mana Clash", "you"), "");
        check(!f.fits(new CoinFlips.Flip("Mana Clash", "you", true, false)), "another card's flips get their own line");
        // repeats that add permanents (A135)
        check(CycleRepeat.growthOf(new int[] { 4, 5, 5, 6, 6, 7 }, 2) == 1, "one token a round");
        check(CycleRepeat.growthOf(new int[] { 4, 5, 4, 5, 4, 5 }, 2) == 0, "in and out again is no growth");
        check(CycleRepeat.capFor(1) == 200 && CycleRepeat.capFor(4) == 50 && CycleRepeat.capFor(0) == 500, "caps: " + CycleRepeat.capFor(1) + " " + CycleRepeat.capFor(4) + " " + CycleRepeat.capFor(0));
    }

    private static final String SCALES = "If one or more +1/+1 counters would be put on a creature you control, that many plus one +1/+1 counters are put on it instead.",
            SEASON = "If an effect would put one or more counters on a permanent you control, it puts twice that many of those counters on that permanent instead.",
            XORN = "If you would create one or more Treasure tokens, instead create those tokens plus an additional Treasure token.",
            PROCESSION = "If an effect would create one or more tokens under your control, it creates twice that many of those tokens instead.",
            HERON = "If you would gain life, you gain that much life plus 1 instead.",
            ARCHIVE = "If you would gain life, you gain twice that much life instead.",
            TORBRAN = "If a red source you control would deal damage to an opponent or a permanent an opponent controls, it deals that much damage plus 2 instead.",
            FURNACE = "If a source would deal damage to a permanent or player, it deals double that damage to that permanent or player instead.",
            PALM = "The next time a source would deal damage to you this turn, prevent that damage.",
            CRY = "Battle cry (Whenever this creature attacks, each other attacking creature gets +1/+0 until end of turn.)",
            MASSACRE = "When Massacre Girl enters, each other creature gets -1/-1 until end of turn. Whenever a creature dies this turn, each creature other than Massacre Girl gets -1/-1 until end of turn.",
            TITAN = "Whenever Grave Titan enters or attacks, create two 2/2 black Zombie creature tokens.",
            HERO = "Whenever Hero of Bladehold attacks, create two 1/1 white Soldier creature tokens that are tapped and attacking.";

    static void autoOrder() throws Exception {
        // first, second = what Auto applies first and second; the ids are always against it, so a pass isn't the card order
        Object[][] rows = {
            { "counters", SCALES, SEASON, false, false }, { "tokens", XORN, PROCESSION, false, false }, { "life", HERON, ARCHIVE, false, false },
            { "damage to you: doubled first", FURNACE, TORBRAN, false, false }, { "tokens before battle cry", HERO, CRY, false, false },
            { "counters that hurt: doubled first", SEASON, SCALES, false, true }, { "damage to a player you decide for", TORBRAN, FURNACE, true, false },
            { "tokens beside counters that hurt (Attempted Murder): as many as possible", XORN, PROCESSION, false, true },
            { "life beside counters that hurt", HERON, ARCHIVE, false, true },
            { "a player you decide for gets counters that hurt: more", SCALES, SEASON, true, true },
            { "Massacre Girl before Grave Titan's Zombies", MASSACRE, TITAN, false, false },
            { "-1/-1 counters on each creature before new tokens", "Put a -1/-1 counter on each creature.", TITAN, false, false },
        };
        for (Object[] r : rows) {
            String[] eff = { (String) r[2], (String) r[1] };
            String a = HeadlessGui.autoOrder(2, new int[] { 10, 20 }, eff, new String[] { "", "" }, (Boolean) r[3], (Boolean) r[4]).toString();
            same((String) r[0], a, "[1,0]");
        }
        // less is better only for a player you control (Mindslaver), not for yourself and not for a free opponent
        LiveGame.initForge();
        List<forge.game.player.RegisteredPlayer> two = new ArrayList<>();
        for (int i = 0; i < 2; i++) two.add(new forge.game.player.RegisteredPlayer(new forge.deck.Deck("p" + i)).setPlayer(forge.player.GamePlayerUtil.createAiPlayer("P" + i, i)));
        forge.game.Game g = new forge.game.Match(new forge.game.GameRules(forge.game.GameType.Constructed), two, "lessIsBetter").createGame();
        forge.game.player.Player me = g.getPlayers().get(0), bob = g.getPlayers().get(1);
        check(!ChoiceWords.lessIsBetter(me) && !ChoiceWords.lessIsBetter(bob) && !ChoiceWords.lessIsBetter(null), "nobody is controlled");
        bob.addController(1, me);
        check(ChoiceWords.lessIsBetter(bob) && !ChoiceWords.lessIsBetter(me), "you decide for Bob: less of it is better for him only");
        check(!ChoiceWords.harmfulCounters(g), "nothing resolves: no harmful counters");
        // which counters are being put is read from the resolving spell: Winding Constrictor (plus one) and Doubling Season
        for (String[] r : new String[][] { { "Battlegrowth", "Winding Constrictor" }, { "Scar", "Doubling Season" } }) {
            Seat s = new Seat(1, d -> is(d, "target") && opt(d, "Craw Wurm") >= 0 ? pick(d, opt(d, "Craw Wurm")) : null, r[0]);
            play(board(2, "p0hand=" + r[0], "p0battlefield=Winding Constrictor;Doubling Season;Craw Wurm;Forest;Swamp"), 60, new S("You", s), new S("Bob", idle(1)));
            JsonObject q = null;
            for (JsonObject d : s.asked) if (is(d, "order") && d.has("autoOrder")) q = d;
            check(q != null, r[0] + ": the order is asked:" + s.prompts());
            String f = q.getAsJsonArray("options").get(q.getAsJsonArray("autoOrder").get(0).getAsInt()).toString();
            check(f.contains("\"name\":\"" + r[1] + "\""), r[0] + ": Auto applies " + r[1] + " first: " + f);
        }
        // Mindslaver: you play Bob's turn, so the fewest +1/+1 counters on his creature, then the most -1/-1 counters
        Seat slaver = new Seat(2, d -> is(d, "priority") && turn(d) == 1 && stackEmpty(d) && opt(d, "Mindslaver") >= 0 ? pick(d, opt(d, "Mindslaver"))
                : is(d, "target") && opt(d, "Craw Wurm") >= 0 ? pick(d, opt(d, "Craw Wurm")) : is(d, "target") && opt(d, "Bob") >= 0 ? pick(d, opt(d, "Bob")) : null, "Battlegrowth", "Scar");
        play(board(2, "p0battlefield=Mindslaver;" + many("Island", 4), "p1hand=Scar;Battlegrowth", "p1battlefield=Winding Constrictor;Doubling Season;Craw Wurm;Forest;Swamp"), 90, new S("You", slaver), new S("Bob", idle(3)));
        check(autoFirst(slaver).equals(List.of("Doubling Season", "Winding Constrictor")), "Mindslaver: Auto for Bob's creature: " + autoFirst(slaver) + slaver.prompts());
        // damage dealt back (Deflecting Palm): the biggest hit first of all, then the prevention
        same("three with Deflecting Palm", HeadlessGui.autoOrder(3, new int[] { 1, 2, 3 }, new String[] { PALM, FURNACE, TORBRAN },
                new String[] { "Deflecting Palm deals that much damage to that source's controller.", "", "" }, false, false).toString(), "[2,1,0]");
        same("nothing to go by: the older card first", HeadlessGui.autoOrder(2, new int[] { 20, 10 }, new String[] { "Draw a card.", "You gain 1 life." }, new String[] { "", "" }).toString(), "[1,0]");
        // the real card: Hero of Bladehold attacks
        Seat you = new Seat(1, d -> is(d, "attack") ? matching(d, ".*Hero of Bladehold.*attacks.*") : null);
        play(board(2, "p0battlefield=Hero of Bladehold;Plains"), 60, new S("You", you), new S("Bob", idle(2)));
        JsonObject o = null;
        for (JsonObject d : you.asked) if (is(d, "order") && d.has("autoOrder")) o = d;
        check(o != null, "Hero's two triggers are ordered:" + you.prompts());
        String first = ScriptPolicy.str(o.getAsJsonArray("options").get(o.getAsJsonArray("autoOrder").get(0).getAsInt()).getAsJsonObject(), "label");
        check(first.contains("Soldier"), "Auto puts the Soldiers first: " + first);
    }

    // ------------------------------------------------------------------ votes, payments, names

    static void votes() throws Exception {
        Function<JsonObject, JsonObject> time = d -> !is(d, "priority") && opt(d, "Knowledge") >= 0 ? pick(d, opt(d, "Time")) : null;
        Function<JsonObject, JsonObject> know = d -> !is(d, "priority") && opt(d, "Knowledge") >= 0 ? pick(d, opt(d, "Knowledge")) : null;
        // Alice asks for votes: Alice and Bob time, Carol knowledge, you last
        Seat you = new Seat(1, know), alice = new Seat(1, time, "Plea for Power");
        play(board(4, "activeplayer=p1", "p1hand=Plea for Power", "p1battlefield=Island;Island;Island;Island"), 60,
                new S("You", you), new S("Alice", alice), new S("Bob", new Seat(1, time)), new S("Carol", new Seat(1, know)));
        same("the last voter sees the votes", prompt(you.q("Plea for Power")), "Plea for Power: Alice, Bob: Time. Carol: Knowledge. Your vote?");
        same("the first voter", prompt(alice.q("Plea for Power")), "Plea for Power: Your vote?");
        // Illusion of Choice: you choose everybody's vote
        Seat ill = new Seat(1, time, "Illusion of Choice", "Plea for Power");
        play(board(3, "p0hand=Illusion of Choice;Plea for Power", "p0battlefield=" + many("Island", 6)), 60, new S("You", ill), new S("Alice", idle(1)), new S("Bob", idle(1)));
        same("your own vote", prompt(ill.q("Your vote?")), "Plea for Power: Your vote?");
        same("Alice's vote", prompt(ill.q("Choose Alice's vote.")), "Plea for Power: You: Time. Choose Alice's vote.");
        check(ill.q("Choose Bob's vote.") != null, "Bob's vote is named too:" + ill.prompts());
        // a secret vote tells nothing
        Function<JsonObject, JsonObject> aid = d -> !is(d, "priority") && opt(d, "Consequences") >= 0 ? pick(d, opt(d, "Consequences")) : null;
        Seat sec = new Seat(1, aid);
        play(board(3, "activeplayer=p1", "p1hand=Truth or Consequences", "p1battlefield=" + many("Steam Vents", 4)), 60,
                new S("You", sec), new S("Alice", new Seat(1, aid, "Truth or Consequences")), new S("Bob", new Seat(1, aid)));
        same("a secret vote keeps the others secret", prompt(sec.q("Truth or Consequences")), "Truth or Consequences: Your vote?");
    }

    /** The log lines come from an engine patch: run with -Patches. */
    static void joinForces() throws Exception {
        Function<JsonObject, JsonObject> three = d -> is(d, "number") ? number(d, 3) : null;
        Function<JsonObject, JsonObject> none = d -> is(d, "number") ? number(d, 0) : null;
        Seat you = new Seat(1, none), alice = new Seat(1, three, "Minds Aglow"), bob = new Seat(1, none);
        play(board(3, "activeplayer=p1", "p1hand=Minds Aglow", "p1battlefield=" + many("Island", 4)), 60, new S("You", you), new S("Alice", alice), new S("Bob", bob));
        same("the first to pay", prompt(alice.q("Minds Aglow")), "Minds Aglow: how much mana do you pay? Nothing paid so far.");
        same("you see what is paid", prompt(you.q("Minds Aglow")), "Minds Aglow: how much mana do you pay? 3 paid so far.");
        check(you.log.toString().contains("Alice pays {3} for Minds Aglow (3 so far)"), "the log says who paid what");
        check(you.log.toString().contains("Bob pays nothing for Minds Aglow (3 so far)"), "and who paid nothing");
    }

    static void namedChoices() throws Exception {
        // Mystic Barrier: who is on each side (D63)
        Seat you = new Seat(1, null, "Mystic Barrier");
        play(board(4, "p0hand=Mystic Barrier", "p0battlefield=" + many("Plains", 5)), 60, new S("You", you), new S("Alice", idle(1)), new S("Bob", idle(1)), new S("Carol", idle(1)));
        check(you.asked.stream().anyMatch(d -> labels(d).equals("Left (next: Alice) | Right (next: Carol)")), "left and right are named:" + you.prompts());
        // Oath of Druids in your upkeep (D72)
        Seat oath = new Seat(3, null);
        play(board(2, "activeplayer=p1", "p0battlefield=Oath of Druids;Forest", "p1battlefield=Grizzly Bears;Hill Giant"), 60, new S("You", oath), new S("Bob", idle(3)));
        check(oath.q("Oath of Druids: reveal cards from the top of your library until you reveal a creature card?", "onto the battlefield") != null, "Oath says what it does:" + oath.prompts());
        check(oath.count("dig your library") == 0, "no 'dig your library'");
        // Torment of Hailfire and Archangel of Strife (D74)
        Seat tor = new Seat(1, null);
        play(board(2, "activeplayer=p1", "p0hand=Island;Island;Island", "p1hand=Torment of Hailfire", "p1battlefield=" + many("Swamp", 4)), 60, new S("You", tor),
                new S("Bob", new Seat(1, d -> is(d, "number") ? number(d, 2) : null, "Torment of Hailfire")));
        check(tor.q("Torment of Hailfire: choose one.") != null, "Torment is named:" + tor.prompts());
        Seat arc = new Seat(1, null, "Archangel of Strife");
        play(board(2, "p0hand=Archangel of Strife", "p0battlefield=" + many("Plains", 7)), 60, new S("You", arc), new S("Bob", idle(1)));
        check(arc.q("Archangel of Strife: choose one.", "War: Creatures controlled by players who chose war get +3/+0.") != null, "war and peace are explained:" + arc.prompts());
        // myriad (D92)
        Seat my = new Seat(1, d -> is(d, "attack") ? pick(d, opt(d, "attacks Alice")) : null);
        play(board(3, "p0battlefield=Broodbirth Viper;Island"), 60, new S("You", my), new S("Alice", idle(1)), new S("Bob", idle(1)));
        check(my.q("Create a copy of Broodbirth Viper attacking Bob?") != null, "myriad names the creature:" + my.prompts());
    }

    static void thievery() throws Exception {
        List<String> seen = new ArrayList<>(), engine = new ArrayList<>();
        JsonObject[] then = { null };
        Seat[] me = { null };
        // The board is judged at your next question in turn 1, which the Ornithopter in your hand gives you: a question always comes with
        // a fresh board. Updates are held back for up to 80 ms (Decider.COALESCE_MS), so the last one of turn 1 can be from before the
        // spell resolved; and once Alice and Bob give up (turns 2 and 3), the cards they own leave the game with them (rule 800.4a).
        Seat you = me[0] = new Seat(1, d -> {
            if (is(d, "priority") && stackEmpty(d) && turn(d) == 1 && seen.size() >= 2) {
                then[0] = d.getAsJsonObject("state");
                engine.clear();
                for (forge.game.card.Card c : Decider.forChannel(me[0].server).game().getCardsIn(forge.game.zone.ZoneType.Battlefield))
                    if (!c.isLand()) engine.add(c.getName() + " is " + c.getController().getName() + "'s, on " + c.getZone().getPlayer().getName() + "'s battlefield");
            }
            if (!is(d, "target")) return null;
            seen.add(labels(d));
            for (String n : new String[] { "Alpine Grizzly", "Hill Giant" }) if (opt(d, n) >= 0 && !ScriptPolicy.str(d, "prompt").contains("\n" + n)) return pick(d, opt(d, n));
            return null;
        }, "Blatant Thievery");
        play(board(3, "p0hand=Blatant Thievery;Ornithopter", "p0battlefield=" + many("Island", 7), "p1battlefield=Alpine Grizzly;Grizzly Bears", "p2battlefield=Hill Giant;Gray Ogre"), 60,
                new S("You", you), new S("Alice", idle(1)), new S("Bob", idle(1)));
        check(seen.size() >= 2 && seen.get(0).contains("Grizzly Bears") && seen.get(0).contains("Hill Giant"), "first everything is offered: " + seen);
        check(!seen.get(1).contains("Grizzly Bears") && seen.get(1).contains("Hill Giant") && seen.get(1).contains("Gray Ogre"), "after one of Alice's, only Bob's others are: " + seen.get(1));
        if (then[0] == null) {
            check(false, "BOARD NOT REACHED: you weren't asked again in turn 1 after the spell; the log: " + you.log);
            return;
        }
        List<String> table = new ArrayList<>();
        for (String who : new String[] { "You", "Alice", "Bob" }) for (JsonElement e : player(then[0], who).getAsJsonArray("battlefield"))
            if (!e.getAsJsonObject().get("types").toString().contains("Land")) table.add(who + ": " + ScriptPolicy.str(e.getAsJsonObject(), "name"));
        System.out.println("  the board you were sent: " + table + "\n  in the engine: " + engine);
        int before = WRONG.size();
        for (String n : new String[] { "Alpine Grizzly", "Hill Giant" }) check(count(then[0], "You", "battlefield", n) == 1, n + " is yours now");
        check(count(then[0], "Alice", "battlefield", "Alpine Grizzly") == 0 && count(then[0], "Bob", "battlefield", "Hill Giant") == 0, "and no longer theirs");
        check(count(then[0], "Alice", "battlefield", "Grizzly Bears") == 1 && count(then[0], "Bob", "battlefield", "Gray Ogre") == 1, "the other two stay where they were");
        if (WRONG.size() > before) System.out.println("  the log: " + you.log);
    }

    static void dungeon() throws Exception {
        Seat you = new Seat(1, null, "Nadaar, Selfless Paladin");
        play(board(2, "p0hand=Nadaar, Selfless Paladin", "p0battlefield=" + many("Plains", 3)), 60, new S("You", you), new S("Bob", idle(1)));
        JsonObject d = you.q("dungeon");
        check(d != null && d.getAsJsonArray("options").size() == 3, "three dungeons:" + you.prompts());
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            check(o.has("card") && o.has("text") && ScriptPolicy.str(o, "text").length() > 80 && ScriptPolicy.str(o.getAsJsonObject("card"), "name").equals(ScriptPolicy.str(o, "label")),
                    ScriptPolicy.str(o, "label") + " comes with its rooms: " + o);
        }
    }

    // ------------------------------------------------------------------ combat

    /** Bob attacks or blocks as told; returns your seat. */
    private static Seat fight(List<String> board, String attack, String block, Function<JsonObject, JsonObject> extra) throws Exception {
        Function<JsonObject, JsonObject> b = d -> {
            JsonObject r = extra == null ? null : extra.apply(d);
            return r != null ? r : is(d, "attack") ? matching(d, attack) : is(d, "block") ? matching(d, block) : null;
        };
        Seat you = new Seat(1, b);
        play(board, 60, new S("You", you), new S("Bob", new Seat(1, b)));
        return you;
    }

    static void damage() throws Exception {
        // Auto kills the Bears (D17); before, all 3 went to the Wurm
        Seat a = fight(board(2, "p0battlefield=Hill Giant", "p1battlefield=Craw Wurm;Grizzly Bears"), ".*Hill Giant.*", ".*blocks Hill Giant.*", null);
        check(a.q("deals 3 combat damage", "among the blockers") != null, "the split is asked:" + a.prompts());
        check(count(a.lastState, "Bob", "graveyard", "Grizzly Bears") == 1, "Auto killed Grizzly Bears");
        // the Dragon and one of the Elves, not both Elves and no Dragon
        Seat dr = fight(board(2, "p0battlefield=Craw Wurm", "p1battlefield=Shivan Dragon;Llanowar Elves;Llanowar Elves"), ".*Craw Wurm.*", ".*blocks Craw Wurm.*", null);
        check(count(dr.lastState, "Bob", "graveyard", "Shivan Dragon") == 1 && count(dr.lastState, "Bob", "graveyard", "Llanowar Elves") == 1, "Auto kills the most it can:" + dr.prompts());
        // wither kills an indestructible creature: 3 damage, Darksteel Myr (0/1) and Wall of Stone (0/8)
        Seat wi = fight(board(2, "p0battlefield=Boggart Ram-Gang", "p1battlefield=Wall of Stone;Darksteel Myr"), ".*Ram-Gang.*", ".*blocks Boggart Ram-Gang.*", null);
        check(count(wi.lastState, "Bob", "graveyard", "Darksteel Myr") == 1, "wither: Auto kills Darksteel Myr:" + wi.prompts());
        // one blocker, three attackers (D24)
        Seat p = fight(board(2, "activeplayer=p1", "p0battlefield=Palace Guard", "p1battlefield=Grizzly Bears;Hill Giant"), ".*attacks.*", ".*Palace Guard.*blocks.*", null);
        check(p.q("combat damage", "among the attackers") != null, "a blocker splits among the attackers:" + p.prompts());
        // trample over a blocker into a battle (A126)
        Seat t = fight(board(2, "p0battlefield=Colossal Dreadmaw;Invasion of Zendikar|Counters:DEFENSE=3", "p1battlefield=Grizzly Bears"), ".*Dreadmaw.*attacks.*Invasion.*", ".*blocks.*",
                d -> ScriptPolicy.str(d, "prompt").contains("protect") ? pick(d, Math.max(0, opt(d, "Bob"))) : null);
        JsonObject td = t.q("deals 6 combat damage");
        check(td != null && labels(td).contains("(defending), lethal 3"), "the battle's defense is the lethal number:" + t.prompts());
        // two attackers, one blocker: what the first assigned counts (D47; Forge's own number already does)
        Seat two = fight(board(2, "p0battlefield=Colossal Dreadmaw;Garruk's Companion", "p1battlefield=Palace Guard;Wall of Stone"), ".*attacks.*", "(?!.*Wall.*blocks Garruk.*).*blocks.*", null);
        List<String> lethal = new ArrayList<>();
        for (JsonObject d : two.asked) if (is(d, "assignDamage")) for (JsonElement e : d.getAsJsonArray("options"))
            if (ScriptPolicy.str(e.getAsJsonObject(), "label").startsWith("Palace Guard")) lethal.add(e.getAsJsonObject().get("lethal").getAsString());
        System.out.println("  D47 lethal on Palace Guard, attacker by attacker: " + lethal + two.prompts());
        check(lethal.size() == 2 && Integer.parseInt(lethal.get(0)) == 4 && Integer.parseInt(lethal.get(1)) == 0, "the second attacker needs none after the first's 4: " + lethal);
    }

    static void siege() throws Exception {
        Seat you = new Seat(1, null, "Invasion of Zendikar");
        play(board(3, "p0hand=Invasion of Zendikar", "p0battlefield=" + many("Forest", 4)), 60, new S("You", you), new S("Alice", idle(1)), new S("Bob", idle(1)));
        check(you.asked.stream().noneMatch(d -> is(d, "order")), "no order question for a Siege:" + you.prompts());
        check(you.q("protect") != null && count(you.lastState, "You", "battlefield", "Invasion of Zendikar") == 1, "its protector is still chosen");
        JsonObject s = null;
        for (JsonElement e : player(you.lastState, "You").getAsJsonArray("battlefield")) if (ScriptPolicy.str(e.getAsJsonObject(), "name").equals("Invasion of Zendikar")) s = e.getAsJsonObject();
        check(s != null && s.has("counters") && s.get("counters").toString().contains("3"), "and it has its 3 defense counters: " + (s == null ? null : s.get("counters")));
        // a real order is still asked: Hardened Scales and Corpsejack Menace
        boolean[] asked = { false };
        Seat r = new Seat(1, d -> { if (is(d, "order") && d.has("autoOrder")) asked[0] = true; return is(d, "target") && opt(d, "Grizzly Bears") >= 0 ? pick(d, opt(d, "Grizzly Bears")) : null; }, "Battlegrowth");
        play(scenarioFile("boards-replacement.state"), 60, new S("You", r), new S("Bob", idle(1)));
        check(asked[0], "two counter effects are still ordered by you:" + r.prompts());
    }

    static void blockWhy() throws Exception {
        String three = "p0battlefield=Grizzly Bears;Hill Giant;Gray Ogre";
        // Canopy Stalker must be blocked if able: one blocker is enough (A116)
        int[] n = { 0 };
        Seat one = fight(board(2, "activeplayer=p1", three, "p1battlefield=Canopy Stalker"), ".*attacks.*", ".*Gray Ogre.*blocks.*", d -> is(d, "block") && n[0]++ == 0 ? pick(d) : null);
        List<JsonObject> bs = one.asked.stream().filter(d -> is(d, "block")).toList();
        check(bs.size() == 2, "no block is refused once, one blocker is enough:" + one.prompts());
        check(prompt(bs.get(0)).contains("One of these must block Canopy Stalker if able: ") && !prompt(bs.get(0)).contains("Must block if able:"), "one of these: " + prompt(bs.get(0)));
        check(!bs.get(0).toString().contains("\"mustBlock\":true") && bs.get(0).getAsJsonArray("oneMustBlock").get(0).getAsJsonObject().getAsJsonArray("blockers").size() == 3, "no creature is marked as having to: " + bs.get(0).get("oneMustBlock"));
        check(prompt(bs.get(1)).contains("Canopy Stalker must be blocked if able"), "the refusal says why: " + prompt(bs.get(1)));
        // the only creature that can block does have to
        Seat alone = fight(board(2, "activeplayer=p1", "p0battlefield=Grizzly Bears", "p1battlefield=Canopy Stalker"), ".*attacks.*", ".*blocks.*", null);
        check(alone.q("Must block if able: Grizzly Bears.") != null, "alone, it must:" + alone.prompts());
        // "all creatures able to block it do so": each one must (as before)
        Seat lure = fight(board(2, "activeplayer=p1", three, "p1battlefield=Taunting Elf"), ".*attacks.*", ".*blocks.*", null);
        check(lure.q("Must block if able: ", "Grizzly Bears", "Hill Giant", "Gray Ogre") != null && lure.count("One of these") == 0, "Taunting Elf: all of them:" + lure.prompts());
        // the same from an aura and from a spell (hidden keywords): Lure and Compelled Duel on Craw Wurm
        Seat aura = fight(board(2, "activeplayer=p1", three, "p1battlefield=Craw Wurm|Id:700;Lure|AttachedTo:700"), ".*attacks.*", ".*blocks.*", null);
        check(aura.q("Must block if able: ", "Grizzly Bears", "Hill Giant", "Gray Ogre") != null && aura.count("One of these") == 0, "Lure: all of them:" + aura.prompts());
        Seat duel = new Seat(1, d -> is(d, "block") ? matching(d, ".*Gray Ogre.*blocks.*") : null);
        play(board(2, "activeplayer=p1", three, "p1hand=Compelled Duel", "p1battlefield=Craw Wurm;Forest;Forest"), 60, new S("You", duel), new S("Bob", new Seat(1,
                d -> is(d, "target") && opt(d, "Craw Wurm") >= 0 ? pick(d, opt(d, "Craw Wurm")) : is(d, "attack") ? matching(d, ".*attacks.*") : null, "Compelled Duel")));
        check(duel.q("One of these must block Craw Wurm if able: ") != null && duel.count("Must block if able:") == 0 && duel.count("Declare blockers") == 1, "Compelled Duel: one is enough:" + duel.prompts());
        // Odric: you choose the blocks for Bob (D31)
        Seat odric = fight(board(2, "p0battlefield=Odric, Master Tactician;Grizzly Bears;Hill Giant;Gray Ogre", "p1battlefield=Craw Wurm"), ".*attacks.*", "none", null);
        JsonObject od = odric.q("You choose how Bob's creatures block (Odric, Master Tactician). Declare blockers");
        check(od != null && "Bob".equals(ScriptPolicy.str(od, "blocksFor")), "whose blocks, and why:" + odric.prompts());
        check(lure.count("You choose how") == 0, "your own blocks don't say that");
    }

    static void attackAgain() throws Exception {
        // Propaganda's {2} declined for your only creature, which must attack: nobody has to pay a cost to attack (rule 508.1d), so
        // "no attack" stands and this combat isn't asked again. The second question is the first of Relentless Assault's extra
        // combat: no reason there. (This test took it for the same combat asked again; that is the next board.)
        List<JsonObject> asks = new ArrayList<>();
        Seat you = new Seat(1, d -> {
            if (is(d, "attack")) { asks.add(d); return asks.size() == 1 ? matching(d, ".*attacks.*") : pick(d); }
            if (is(d, "payMana") && opt(d, "Don't pay") >= 0) return pick(d, opt(d, "Don't pay"));
            if (is(d, "payMana") && asks.size() > 0 && opt(d, "Cancel") >= 0) return pick(d, opt(d, "Cancel"));
            if (is(d, "confirm") && asks.size() > 0 && opt(d, "No") >= 0) return pick(d, opt(d, "No"));
            return null;
        }, "Relentless Assault");
        play(board(2, "p0battlefield=Juggernaut;" + many("Mountain", 6), "p0hand=Relentless Assault", "p1battlefield=Propaganda"), 60, new S("You", you), new S("Bob", idle(1)));
        for (JsonObject d : asks) System.out.println("  attack: " + prompt(d));
        check(asks.size() >= 2 && !prompt(asks.get(0)).contains("Last try"), "the first question has no reason");
        check(asks.size() == 2 && you.log.toString().contains("Additional"), "one question for each of the two combats: " + asks.size());
        check(!prompt(asks.get(1)).contains("Last try"), "the extra combat's first question has no reason: " + prompt(asks.get(1)));
        // Mogg Flunkies' {2} paid, the Bears' {2} not: the player reads what happened and why that isn't allowed
        List<JsonObject> both = new ArrayList<>();
        Seat f = new Seat(1, d -> {
            if (is(d, "attack")) { both.add(d); return both.size() == 1 ? matching(d, ".*attacks.*") : pick(d); }
            if (!(is(d, "payMana") || is(d, "confirm")) || !d.toString().contains("Propaganda")) return null;
            boolean yes = prompt(d).contains("Flunkies");
            int o = yes ? Math.max(opt(d, "Auto"), opt(d, "Yes")) : Math.max(opt(d, "Cancel"), Math.max(opt(d, "Don't"), opt(d, "No")));
            return o >= 0 ? pick(d, o) : null;
        });
        play(scenarioFile("propaganda-flunkies.state"), 60, new S("You", f), new S("Bob", idle(1)));
        check(both.size() == 2 && prompt(both.get(1)).contains("Grizzly Bears's cost to attack ({2}) wasn't paid, and Mogg Flunkies can't attack alone. Pay it, or choose another attack"),
                "both facts: " + both.stream().map(RowsChoiceTests::prompt).toList());
        // two combats in a turn: neither first question carries a reason
        List<JsonObject> two = new ArrayList<>();
        Seat x = new Seat(1, d -> { if (!is(d, "attack")) return null; two.add(d); return matching(d, ".*attacks.*"); });
        play(board(2, "p0battlefield=Combat Celebrant;Grizzly Bears;Aurelia, the Warleader"), 60, new S("You", x), new S("Bob", idle(1)));
        check(two.size() >= 2, "an extra combat was declared: " + two.size());
        for (JsonObject d : two) check(!prompt(d).contains("Last try"), "no reason on a combat's first question: " + prompt(d));
    }

    // ------------------------------------------------------------------ Oathbreaker

    static void oathbreaker() throws Exception {
        Formats.Spec ob = new Formats.Spec("oathbreaker", "", 0, "random", "random");
        String base = "p0battlefield=Chandra, Torch of Defiance|IsCommander|Counters:LOYALTY=4;Mountain";
        Object[][] rows = {   // the opponent's answer to your Oathbreaker, where it goes
            { "Hero's Downfall", many("Swamp", 3), "Graveyard", "your graveyard" },
            { "Vraska's Contempt", many("Swamp", 4), "Exile", "exile" },
            { "Banishing Light", many("Plains", 3), "Exile", "exile" },
            { null, "Colossal Dreadmaw", "Graveyard", "your graveyard" },
        };
        for (Object[] r : rows) {
            Seat you = new Seat(1, d -> ScriptPolicy.str(d, "prompt").contains("command zone") ? pick(d, opt(d, "No")) : null);
            Seat bob = new Seat(1, d -> is(d, "attack") ? matching(d, ".*attacks Chandra.*") : is(d, "target") && opt(d, "Chandra") >= 0 ? pick(d, opt(d, "Chandra")) : null,
                    r[0] == null ? new String[0] : new String[] { (String) r[0] });
            List<LiveGame.Seat> seats = List.of(new LiveGame.Seat("You", "a", LiveTests.connect(you), Formats.randomDeck(ob, "You")), new LiveGame.Seat("Bob", "b", LiveTests.connect(bob), Formats.randomDeck(ob, "Bob")));
            LiveGame.play(".", seats, 7, board(2, "activeplayer=p1", base, "p1hand=" + (r[0] == null ? "" : r[0]), "p1battlefield=" + r[1]), ob.baseType(), 3, 60, Shortcuts.Options.OFF, AiStyles.Setup.NONE, ob);
            Thread.sleep(200);
            JsonObject d = you.q("command zone");
            String what = r[0] == null ? "attacked to 0" : (String) r[0];
            check(d != null && prompt(d).startsWith("Put your commander Chandra, Torch of Defiance into the command zone? It is being put into " + r[3] + "."), what + ": " + prompt(d) + you.prompts());
            check(r[2].equals(ScriptPolicy.str(d, "from")) && d.has("commanderMove") && !d.has("important"), what + ": the send-home setting can answer it: from=" + d.get("from") + " important=" + d.get("important"));
            check(count(you.lastState, "You", r[2].equals("Exile") ? "exile" : "graveyard", "Chandra, Torch of Defiance") == 1, what + ": No sends her where the question said");
        }
        // your own blink: never answered for you, and No brings her back (at once, or at the end step). Bob's Vraska's Contempt above
        // is the other case: the setting may answer it
        for (String[] r : new String[][] { { "Felidar Guardian", "comes right back to the battlefield" }, { "Flickerwisp", "comes back to the battlefield at the next end step" } }) {
            Seat you = new Seat(1, d -> prompt(d).contains("command zone") ? pick(d, opt(d, "No")) : is(d, "confirm") && opt(d, "Yes") >= 0 ? pick(d, opt(d, "Yes"))
                    : is(d, "target") && opt(d, "Chandra") >= 0 ? pick(d, opt(d, "Chandra")) : null, r[0]);
            List<LiveGame.Seat> seats = List.of(new LiveGame.Seat("You", "a", LiveTests.connect(you), Formats.randomDeck(ob, "You")), new LiveGame.Seat("Bob", "b", LiveTests.connect(idle(2)), Formats.randomDeck(ob, "Bob")));
            LiveGame.play(".", seats, 7, board(2, base + ";" + many("Plains", 4), "p0hand=" + r[0]), ob.baseType(), 2, 60, Shortcuts.Options.OFF, AiStyles.Setup.NONE, ob);
            Thread.sleep(200);
            JsonObject d = you.q("command zone");
            check(d != null && prompt(d).contains("No: It goes to exile and " + r[1] + "."), r[0] + " says she returns: " + prompt(d) + you.prompts());
            check(d.has("important") && "Exile".equals(ScriptPolicy.str(d, "from")), r[0] + ": always your own answer: " + d.get("important"));
            check(count(you.lastState, "You", "battlefield", "Chandra, Torch of Defiance") == 1, r[0] + ": she is back on the battlefield");
        }
    }

    // ------------------------------------------------------------------ loops

    /** Kiki-Jiki + Zealous Conscripts: byHand rounds by hand; the k-th offer is answered with a repeat of n[k] (0: go on by hand). offers: the questions that carried one. */
    private static Seat kiki(int[] n, int byHand, List<JsonObject> offers) throws Exception { return kiki(scenarioFile("combo-kiki.state"), n, byHand, offers); }

    private static Seat kiki(List<String> board, int[] n, int byHand, List<JsonObject> offers) throws Exception {
        String[] step = { "Kiki-Jiki", "Zealous Conscripts", "Kiki-Jiki" };
        int[] i = { 0 }, used = { 0 };
        Seat you = new Seat(1, d -> {
            if (d.has("cycleOffer")) {
                offers.add(d);
                if (used[0] >= n.length) return concede();
                if (n[used[0]] > 0) {
                    JsonObject r = new JsonObject(), c = new JsonObject();
                    r.addProperty("seq", d.get("seq").getAsInt());
                    r.add("choose", d.getAsJsonObject("cycleOffer").get("answer"));
                    c.addProperty("n", n[used[0]++]);
                    r.add("cycle", c);
                    return r;
                }
            }
            if (is(d, "attack")) return concede();
            if (i[0] >= 3 * byHand) return is(d, "priority") ? concede() : null;
            boolean mine = is(d, i[0] % 3 == 0 ? "priority" : "target");
            int o = mine ? opt(d, i[0] % 3 == 0 ? "Kiki-Jiki" : step[i[0] % 3]) : -1;
            if (o < 0) return null;
            i[0]++;
            return pick(d, o);
        });
        you.smartStops = true;
        play(board, 120, new S("You", you), new S("Bob", null));
        return you;
    }

    static void repeatCaps() throws Exception {
        // 200 for a loop that adds a permanent a round (A135); at the cap it is offered again at once (A132)
        List<JsonObject> offers = new ArrayList<>();
        long t0 = System.nanoTime();
        Seat you = kiki(new int[] { 999, 1 }, 30, offers);
        System.out.println("  200 rounds of Kiki-Jiki (game start included): " + (System.nanoTime() - t0) / 1000000 + " ms, boards sent " + you.boards);   // G-17
        check(offers.size() >= 2, "offered again right after the cap: " + offers.size());
        check(offers.get(0).getAsJsonObject("cycleOffer").get("cap").getAsInt() == 200, "Kiki-Jiki's copies: at most 200: " + offers.get(0).get("cycleOffer"));
        check(offers.get(1).getAsJsonObject("cycleOffer").get("cap").getAsInt() == 200, "the next offer keeps it: " + offers.get(1).get("cycleOffer"));
        check(you.told("Safety cap reached (200 rounds, as each adds permanents)"), "it stopped at 200");
        int tokens = 0;
        for (JsonElement e : player(offers.get(1).getAsJsonObject("state"), "You").getAsJsonArray("battlefield")) if (ScriptPolicy.str(e.getAsJsonObject(), "name").startsWith("Zealous Conscripts")) tokens++;
        check(tokens >= 200, "about 200 copies: " + tokens);
        // the "this looks like a loop" notice (A129): not for a combo already offered a repeat (27 rounds by hand past the offer)
        Seat hand = kiki(new int[] { 0 }, 28, new ArrayList<>());
        check(!hand.told("This looks like a loop"), "no loop notice while the combo's repeat is on offer: " + hand.kept.stream().filter(m -> m.toString().contains("loop")).toList());
        // a "you may" with an offer on the question itself: the notice speaks of Repeat (Chain of Smog, copied back and forth)
        Function<JsonObject, JsonObject> yes = d -> is(d, "confirm") && ScriptPolicy.str(d, "prompt").contains("copy") ? pick(d, opt(d, "Yes")) : null;
        int[] k = { 0 };
        Seat o = new Seat(1, d -> is(d, "confirm") && ScriptPolicy.str(d, "prompt").contains("copy") && ++k[0] > 27 ? pick(d, opt(d, "No")) : yes.apply(d));
        Seat me = new Seat(1, d -> is(d, "target") && opt(d, "Bob") >= 0 ? pick(d, opt(d, "Bob")) : null, "Chain of Smog");
        play(scenarioFile("el-chain.state"), 60, new S("You", me), new S("Bob", o));
        String notice = null;
        for (JsonObject m : o.kept) if (ScriptPolicy.str(m, "text").startsWith("This looks like a loop")) notice = ScriptPolicy.str(m, "text");
        boolean offered = o.asked.stream().anyMatch(d -> d.has("loopOffer"));
        check(notice != null && notice.contains("press Repeat") == offered, "the notice " + (offered ? "names Repeat" : "doesn't name a Repeat that isn't there") + ": " + notice);
    }

    private static List<String> kikiWith(String extra, int yourCards, int theirCards) throws Exception {
        List<String> sc = new ArrayList<>(scenarioFile("combo-kiki.state"));
        sc.removeIf(l -> l.startsWith("p0battlefield") || l.contains("library="));
        sc.addAll(List.of("p0battlefield=Kiki-Jiki, Mirror Breaker;Zealous Conscripts;Mountain;" + extra, "p0library=" + many("Mountain", yourCards), "p1library=" + many("Plains", theirCards)));
        return sc;
    }

    private static int zone(JsonObject state, String who, String field) {
        JsonObject p = player(state, who);
        return p == null || !p.has(field) ? -1 : p.get(field).getAsInt();
    }

    private static JsonObject triggerOrder(Seat s) {
        for (JsonObject d : s.asked) if (is(d, "order") && prompt(d).contains("simultaneous")) return d;
        return null;
    }

    /** "Bear@You#12": what each option is about, in the options' order ("-" = nothing said). */
    private static List<String> abouts(JsonObject d) {
        List<String> l = new ArrayList<>();
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonElement a = e.getAsJsonObject().get("about");
            List<String> n = new ArrayList<>();
            if (a != null) for (JsonElement c : a.getAsJsonArray()) n.add(ScriptPolicy.str(c.getAsJsonObject(), "name") + "@" + ScriptPolicy.str(c.getAsJsonObject(), "under") + "#" + c.getAsJsonObject().get("id").getAsInt());
            l.add(a == null ? "-" : String.join("+", n));
        }
        return l;
    }

    private static JsonObject orderQ(String... abouts) {
        JsonObject q = j("{'prompt':'Order your simultaneous triggers','min':" + abouts.length + ",'max':" + abouts.length + ",'options':[]}");
        for (String a : abouts) {
            JsonObject o = j("{'label':'Luminous Broodmoth: Whenever a creature dies, return it.','card':{'id':3,'name':'Luminous Broodmoth'}}");
            o.addProperty("id", q.getAsJsonArray("options").size());
            if (!a.isEmpty()) { JsonObject c = new JsonObject(); c.addProperty("id", Integer.parseInt(a.substring(a.indexOf('#') + 1))); c.addProperty("name", a.split("[#@]")[0]); if (a.contains("@")) c.addProperty("under", a.split("[#@]")[1]); JsonArray l = new JsonArray(); l.add(c); o.add("about", l); }
            q.getAsJsonArray("options").add(o);
        }
        return q;
    }

    /** H-11: triggers that read the same say which card each one moves, and are never taken for identical. */
    static void orderAbout() throws Exception {
        LiveTests.decksDir();
        // Luminous Broodmoth and two creatures
        Seat moth = new Seat(1, null, "Pyroclasm");
        play(board(2, "p0hand=Pyroclasm", "p0battlefield=Luminous Broodmoth;Grizzly Bears;Gray Ogre;Mountain;Mountain"), 60, new S("You", moth), new S("Bob", idle(1)));
        JsonObject d = triggerOrder(moth);
        check(d != null, "Broodmoth: the order is asked:" + moth.prompts());
        List<String> a = abouts(d);
        check(a.size() == 2 && a.stream().anyMatch(x -> x.startsWith("Grizzly Bears@You#")) && a.stream().anyMatch(x -> x.startsWith("Gray Ogre@You#")), "Broodmoth: each trigger names its creature: " + a);
        check(count(moth.lastState, "You", "battlefield", "Grizzly Bears") == 1 && count(moth.lastState, "You", "battlefield", "Gray Ogre") == 1, "Broodmoth: both are back");
        // two Fiend Hunters, each with a card of Bob's
        Seat hunt = new Seat(1, x -> is(x, "target") && opt(x, "Grizzly Bears") >= 0 ? pick(x, opt(x, "Grizzly Bears")) : is(x, "target") && opt(x, "Gray Ogre") >= 0 ? pick(x, opt(x, "Gray Ogre"))
                : is(x, "confirm") && opt(x, "Yes") >= 0 ? pick(x, opt(x, "Yes")) : null, "Fiend Hunter", "Fiend Hunter", "Day of Judgment");
        play(board(2, "p0hand=Fiend Hunter;Fiend Hunter;Day of Judgment", "p0battlefield=" + many("Plains", 10), "p1battlefield=Grizzly Bears;Gray Ogre"), 60, new S("You", hunt), new S("Bob", idle(1)));
        d = triggerOrder(hunt);
        check(d != null, "Fiend Hunters: the order is asked:" + hunt.prompts());
        a = abouts(d);
        check(a.size() == 2 && a.stream().anyMatch(x -> x.startsWith("Grizzly Bears@Bob#")) && a.stream().anyMatch(x -> x.startsWith("Gray Ogre@Bob#")), "Fiend Hunters: each names the card it gives back, under Bob: " + a);
        // Grave Betrayal: Bob's own two creatures come back under you at the end step (when they die, nothing comes back yet)
        Seat grave = new Seat(1, null, "Pyroclasm");
        play(board(2, "p0hand=Pyroclasm", "p0battlefield=Grave Betrayal;Mountain;Mountain", "p1battlefield=Grizzly Bears;Gray Ogre"), 60, new S("You", grave), new S("Bob", idle(1)));
        d = null;
        for (JsonObject x : grave.asked) if (is(x, "order") && !abouts(x).contains("-")) d = x;
        check(d != null, "Grave Betrayal: the order at the end step is asked, with its cards:" + grave.prompts());
        a = abouts(d);
        check(a.size() == 2 && a.stream().anyMatch(x -> x.startsWith("Grizzly Bears@You#")) && a.stream().anyMatch(x -> x.startsWith("Gray Ogre@You#")), "Grave Betrayal: Bob's cards, under you: " + a);
        // Edea: two creatures you took from Bob die together and go back to him (her script takes them from "All" zones)
        Seat edea = new Seat(1, null, "Insurrection", "Pyroclasm");
        play(board(2, "p0hand=Insurrection;Pyroclasm", "p0battlefield=Edea, Possessed Sorceress;" + many("Mountain", 10), "p1battlefield=Grizzly Bears;Gray Ogre"), 60, new S("You", edea), new S("Bob", idle(1)));
        d = triggerOrder(edea);
        check(d != null, "Edea: the order is asked:" + edea.prompts());
        a = abouts(d);
        check(a.size() == 2 && a.stream().anyMatch(x -> x.startsWith("Grizzly Bears@Bob#")) && a.stream().anyMatch(x -> x.startsWith("Gray Ogre@Bob#")), "Edea: each trigger names its creature, under Bob: " + a);
        check(count(edea.lastState, "Bob", "battlefield", "Grizzly Bears") == 1 && count(edea.lastState, "Bob", "battlefield", "Gray Ogre") == 1, "Edea: both are back with Bob");
        // a token that died doesn't come back
        Seat tok = new Seat(1, null, "Pyroclasm");
        play(board(2, "p0hand=Pyroclasm", "p0battlefield=Luminous Broodmoth;Grizzly Bears;T:g_2_2_bear;Mountain;Mountain"), 60, new S("You", tok), new S("Bob", idle(1)));
        d = triggerOrder(tok);
        check(d != null, "a token and a card: the order is asked:" + tok.prompts());
        a = abouts(d);
        check(a.size() == 2 && a.contains("-") && a.stream().anyMatch(x -> x.startsWith("Grizzly Bears@You#")), "the token's trigger says nothing: " + a);
        // persist on two creatures of one name: the creature itself
        Seat elite = new Seat(1, null, "Pyroclasm");
        play(board(2, "p0hand=Pyroclasm", "p0battlefield=Safehold Elite;Safehold Elite;Mountain;Mountain"), 60, new S("You", elite), new S("Bob", idle(1)));
        d = triggerOrder(elite);
        check(d != null, "persist: the order is asked:" + elite.prompts());
        a = abouts(d);
        for (int i = 0; i < 2; i++) same("persist: about the creature itself", a.get(i), "Safehold Elite@You#" + d.getAsJsonArray("options").get(i).getAsJsonObject().getAsJsonObject("card").get("id").getAsInt());
        check(!a.get(0).equals(a.get(1)), "persist: two different creatures: " + a);
        // two Summoner's Eggs, each with a card exiled face down that nobody may look at: it comes back, but it is never named
        Seat egg = new Seat(1, x -> {
            if (is(x, "priority")) return null;
            if (is(x, "confirm") && opt(x, "Yes") >= 0) return pick(x, opt(x, "Yes"));
            for (String n : new String[] { "Shivan Dragon", "Craw Wurm" }) if ((is(x, "choose") || is(x, "select")) && opt(x, n) >= 0) return pick(x, opt(x, n));
            return null;
        }, "Summoner's Egg", "Summoner's Egg", "Day of Judgment");
        play(board(2, "p0hand=Summoner's Egg;Summoner's Egg;Shivan Dragon;Craw Wurm;Day of Judgment", "p0battlefield=" + many("Plains", 12)), 60, new S("You", egg), new S("Bob", idle(1)));
        d = triggerOrder(egg);
        check(d != null && count(egg.lastState, "You", "battlefield", "Shivan Dragon") == 1 && count(egg.lastState, "You", "battlefield", "Craw Wurm") == 1, "Summoner's Eggs: the order is asked, and both hatch:" + egg.prompts());
        check(!d.getAsJsonArray("options").toString().contains("Shivan") && !d.getAsJsonArray("options").toString().contains("Craw Wurm"), "a face-down card is never named: " + d.get("options"));
        check(abouts(d).equals(List.of("-", "-")), "and has no about: " + abouts(d));
        // a repeat: the same cards by name when the ids are new, whatever their place; other cards: ask
        JsonObject first = orderQ("Bear#5", "Ogre#6"), reply = j("{'choose':[1,0]}");
        same("the Ogre first again, with new ids", String.valueOf(CycleRepeat.repeated("order", first, reply, orderQ("Ogre#16", "Bear#15"))), "{\"choose\":[0,1]}");
        same("the same order when nothing moved", String.valueOf(CycleRepeat.repeated("order", first, reply, orderQ("Bear#5", "Ogre#6"))), "{\"choose\":[1,0]}");
        same("two of one name: by id", String.valueOf(CycleRepeat.repeated("order", orderQ("Bear#5", "Bear#6"), reply, orderQ("Bear#6", "Bear#5"))), "{\"choose\":[0,1]}");
        same("one name under two players", String.valueOf(CycleRepeat.repeated("order", orderQ("Bear@You#5", "Bear@Bob#6"), reply, orderQ("Bear@Bob#16", "Bear@You#15"))), "{\"choose\":[0,1]}");
        same("the other player's this time: it asks", String.valueOf(CycleRepeat.repeated("order", orderQ("Bear@You#5", "Ogre@Bob#6"), reply, orderQ("Bear@You#5", "Ogre@You#6"))), "null");
        same("another card: it asks", String.valueOf(CycleRepeat.repeated("order", first, reply, orderQ("Bear#5", "Elk#7"))), "null");
        same("new ids are no new question", CycleRepeat.questionSig("order", orderQ("Bear#15", "Ogre#16")), CycleRepeat.questionSig("order", first));
        // the repeat of a trigger skips an order only when the same cards come back under the same players (the page's rule)
        java.lang.reflect.Method skip = LoopRepeat.class.getDeclaredMethod("sameOrder", String.class, JsonObject.class);
        skip.setAccessible(true);
        for (JsonObject q : List.of(orderQ("", ""), orderQ("Bear@You#5", "Bear@You#6"), orderQ("Bear@You#5", ""))) check((Boolean) skip.invoke(null, "order", q), "the same: " + abouts(q));
        for (JsonObject q : List.of(first, orderQ("Bear@You#5", "Bear@Bob#6"), orderQ("Bear@You#5", "", "Ogre@You#6"))) check(!(Boolean) skip.invoke(null, "order", q), "a real choice: " + abouts(q));
        // the packed stack leaves out only what is really equal
        JsonObject st = new JsonObject();
        st.add("stack", orderQ("Bear#5", "Ogre#6", "Ogre#6").get("options"));
        StackPack.pack(st);
        check(!st.getAsJsonArray("stack").get(1).getAsJsonObject().has("same") && st.getAsJsonArray("stack").get(2).getAsJsonObject().has("same"), "packed: " + st);
    }

    /** E-2: a repeat never draws your last cards. */
    static void repeatLibrary() throws Exception {
        check(CycleRepeat.libraryCostOf(new int[] { 12, 12, 11, 11, 8, 8, 7 }, 2) == 3, "the deepest round counts, not the average");
        check(CycleRepeat.libraryCostOf(new int[] { 12, 12, 12, 12, 12, 12, 12 }, 2) == 0, "a loop that leaves the library alone");
        check(LibraryGuard.room(3, 1) && !LibraryGuard.room(2, 1) && LibraryGuard.room(1, 0), "one more round and the next draw stay");
        // Niv-Mizzet, Parun + Curiosity, 12 cards left, Bob at 40: "until out"
        JsonObject[] offer = { null };
        int[] targets = { 0 };
        JsonObject[] after = { null };
        Seat niv = new Seat(1, d -> {
            boolean q = is(d, "target") || is(d, "confirm") && prompt(d).contains("triggered ability");
            if (!q) return null;
            if (offer[0] != null && after[0] == null) { after[0] = d; return concede(); }   // the repeat has stopped and asks you again
            JsonObject r = is(d, "target") ? pick(d, opt(d, "Bob")) : pick(d, opt(d, "Yes"));
            if (d.has("loopOffer")) {
                offer[0] = d;
                r.add("loop", d.getAsJsonObject("loopOffer").has("players") ? j("{'mode':'untilOut','order':['Bob']}") : j("{'mode':'same'}"));
            }
            return r;
        }, "Elvish Visionary");
        niv.smartStops = true;
        JsonObject res = play(board(2, "p0hand=Elvish Visionary", "p0battlefield=Niv-Mizzet, Parun|Id:700;Curiosity|AttachedTo:700;Forest;Forest", "p0library=" + many("Island", 14), "p1life=40"), 60,
                new S("You", niv), new S("Bob", idle(1)));
        check(offer[0] != null && !offer[0].getAsJsonObject("loopOffer").has("note"), "offered, without a word about the library: " + (offer[0] == null ? niv.prompts() : offer[0].get("loopOffer")));
        check(niv.told("Stopped before your library runs out"), "it stopped with a reason: " + niv.kept.stream().filter(m -> "loop".equals(ScriptPolicy.str(m, "type"))).toList());
        int left = after[0] == null ? -1 : zone(after[0].getAsJsonObject("state"), "You", "librarySize"), bob = after[0] == null ? -1 : zone(after[0].getAsJsonObject("state"), "Bob", "life");
        check(left == 2, "two cards are left (one more round and your next draw): " + left);
        check(bob > 20 && bob < 40, "Bob was hit until then: " + bob);
        // Kiki-Jiki + Zealous Conscripts + Elemental Bond, a typed 20 with 15 cards
        List<JsonObject> offers = new ArrayList<>();
        Seat bond = kiki(kikiWith("Elemental Bond", 15, 10), new int[] { 20 }, 3, offers);
        check(offers.size() == 1 && !ScriptPolicy.str(offers.get(0).getAsJsonObject("cycleOffer"), "summary").contains("library"), "one offer, without a word about the library: " + offers.size() + " " + (offers.isEmpty() ? "" : offers.get(0).get("cycleOffer")));
        JsonObject stop = null;
        for (JsonObject m : bond.kept) if ("loop".equals(ScriptPolicy.str(m, "type")) && ScriptPolicy.str(m, "reason").contains("library")) stop = m;
        check(stop != null && ScriptPolicy.str(stop, "reason").contains("(2 cards left, a round takes up to 1)") && stop.get("done").getAsInt() == 10, "stopped with 2 cards left after 10 of 20 rounds: " + stop);
        // 25 rounds by hand: with cards to spare the offer is enough; once the library is too small for one, the loop notice comes
        for (int cards : new int[] { 40, 25 }) {
            Seat hand = kiki(kikiWith("Elemental Bond", cards, 10), new int[] { 0 }, 25, new ArrayList<>());
            check(hand.told("This looks like a loop") == (cards == 25), cards + " cards: loop notice " + hand.told("This looks like a loop"));
        }
        // Altar of the Brood: Bob is milled out on purpose, your library isn't touched
        offers.clear();
        Seat mill = kiki(kikiWith("Altar of the Brood", 5, 18), new int[] { 30 }, 3, offers);
        check(mill.told("Repeated 30 times"), "the mill loop ran all 30 rounds: " + mill.kept.stream().filter(m -> "loop".equals(ScriptPolicy.str(m, "type")) && m.has("reason")).toList());
        check(offers.size() >= 2 && zone(offers.get(1).getAsJsonObject("state"), "Bob", "librarySize") == 0 && zone(offers.get(1).getAsJsonObject("state"), "You", "librarySize") == 5, "Bob has no library left, yours is whole");
        check(!offers.get(0).getAsJsonObject("cycleOffer").has("note"), "no word about a library that isn't touched");
    }

    /**
     * J-20: Niv-Mizzet, Parun + Helm of the Ghastlord, begun by Elvish Visionary's draw, so nothing lies under the loop ("draw a card", no
     * "may") points at Bob until the repeat stops, then at yourself, so only what waits on the stack still draws.
     * Gives { the offer, the first priority with an empty stack after it }, either may be null.
     */
    private static JsonObject[] nivHelm(Seat[] seat, String more, int library) throws Exception { return nivHelm(seat, more, library, "Elvish Visionary"); }

    private static JsonObject[] nivHelm(Seat[] seat, String more, int library, String spell, String... lines) throws Exception {
        JsonObject[] got = new JsonObject[2];
        int[] byHand = { 0 };
        seat[0] = new Seat(1, d -> {
            if (is(d, "target")) {
                if (got[0] == null && ++byHand[0] > 12) return concede();   // no offer came
                JsonObject r = pick(d, LoopTests.playerOpt(d, got[0] == null ? "Bob" : "You"));
                if (d.has("loopOffer") && got[0] == null) {
                    got[0] = d;
                    r.add("loop", j("{'mode':'untilOut','order':['Bob']}"));
                }
                return r;
            }
            if (is(d, "confirm") && dredge(d)) return pick(d, opt(d, "No"));
            if (got[0] != null && is(d, "priority") && stackEmpty(d)) { got[1] = d; return concede(); }
            return null;
        }, spell);
        seat[0].smartStops = true;
        List<String> all = new ArrayList<>(List.of("p0life=100", "p0hand=" + spell, "p0battlefield=Niv-Mizzet, Parun|Id:700;Helm of the Ghastlord|AttachedTo:700;Island;Plains;Forest;Forest" + more,
                "p0library=" + many("Mountain", library), "p1life=200"));
        all.addAll(List.of(lines));
        play(board(2, all.toArray(new String[0])), 60, new S("You", seat[0]), new S("Bob", idle(1)));
        return got;
    }

    private static boolean dredge(JsonObject d) { return (d.get("source") + prompt(d)).contains("Golgari Grave-Troll"); }

    private static List<JsonObject> loopEnds(Seat s) { return s.kept.stream().filter(m -> "loop".equals(ScriptPolicy.str(m, "type")) && m.has("reason")).toList(); }

    /** Two Helms, so one more draw waits each round, and a dredge card that asks at every draw: no repeat is offered. */
    static void noOfferDredge() throws Exception {
        Seat[] niv = new Seat[1];
        JsonObject[] got = nivHelm(niv, ";Helm of the Ghastlord|AttachedTo:700", 40, "Elvish Visionary", "p0graveyard=Golgari Grave-Troll");
        check(niv[0].asked.stream().filter(d -> dredge(d)).count() >= 3, "dredge was asked: " + niv[0].prompts());
        check(got[0] == null && niv[0].asked.stream().noneMatch(d -> d.has("loopOffer")) && niv[0].count("Niv-Mizzet, Parun deals 1 damage") >= 12, "12 by hand and no offer: " + niv[0].prompts());
    }

    /**
     * Kiki-Jiki + Zealous Conscripts, Smart stops off, the untap before the other trigger, so those pile up, whatever they do (Tribute to the World
     * Tree's draw is inside a condition): eight rounds by hand and no offer, then all resolves and nobody loses. With nothing that waits it is offered.
     */
    static void noOfferUntapFirst() throws Exception {
        for (String more : new String[] { "Elemental Bond", "Tribute to the World Tree", "Altar of the Brood", "Forest" }) {
            int[] i = { 0 };
            boolean[] offered = { false };
            JsonObject[] end = { null };
            Seat you = new Seat(1, d -> {
                if (d.has("cycleOffer")) { offered[0] = true; return concede(); }
                if (is(d, "attack")) return concede();
                if (i[0] >= 3 * 8) {
                    if (!is(d, "priority") || !stackEmpty(d)) return null;
                    end[0] = d;
                    return concede();
                }
                if (is(d, "order")) {
                    int n = d.getAsJsonArray("options").size(), first = Math.max(0, opt(d, "Zealous Conscripts"));
                    int[] ids = new int[n];
                    ids[0] = first;
                    for (int k = 0, at = 1; k < n; k++) if (k != first) ids[at++] = k;
                    return pick(d, ids);
                }
                int o = is(d, i[0] % 3 == 0 ? "priority" : "target") ? opt(d, i[0] % 3 == 1 ? "Zealous Conscripts" : "Kiki-Jiki") : -1;
                if (o < 0) return null;
                i[0]++;
                return pick(d, o);
            });
            play(kikiWith(more, 40, 40), 120, new S("You", you), new S("Bob", null));
            boolean free = more.equals("Forest");
            check(offered[0] == free && (free || i[0] == 24), more + ": offered " + offered[0] + " after " + i[0] + " answers: " + you.prompts());
            if (free) continue;
            int left = end[0] == null ? -1 : zone(end[0].getAsJsonObject("state"), "You", "librarySize");
            check(left == (more.startsWith("Altar") ? 40 : 32), more + ": all resolved and nobody lost: " + (end[0] == null ? you.gameOver : left + " cards left"));
        }
    }

    static void repeatStackDraws() throws Exception {
        // each round takes two cards and leaves one more trigger: 9 rounds from 38 cards, 10 things wait, 20 of the 22 cards are theirs
        LibraryGuard grows = new LibraryGuard(), steady = new LibraryGuard(), noDraw = new LibraryGuard();
        for (int i = 1; i <= 9; i++) { grows.round(40 - 2 * i, i); grows.round(40 - 2 * i, i + 1); steady.round(40 - 2 * i, 10); noDraw.round(5, i); }
        check(grows.owed(22, 10) && grows.copy().owed(22, 10) && !grows.owed(23, 10), "a growing stack: its cards stay, and one for your next draw");
        check(!steady.owed(6, 10), "a steady stack: only the next round counts");
        check(!noDraw.owed(5, 50), "a growing stack that doesn't draw");
        Seat[] niv = new Seat[1];
        JsonObject[] got = nivHelm(niv, ";Alhammarret's Archive", 40);
        check(got[0] == null && niv[0].count("Niv-Mizzet, Parun deals 1 damage") >= 12, "one more trigger waits each round: 12 by hand and no offer: " + (got[0] == null ? niv[0].prompts() : got[0].get("loopOffer")));
        // a spell at the bottom of the stack, whatever it does: no repeat is offered
        for (String draw : new String[] { "Opt", "Brainstorm", "Chaplain's Blessing" }) {
            got = nivHelm(niv, "", 40, draw);
            check(got[0] == null && niv[0].count("Niv-Mizzet, Parun deals 1 damage") >= 12, draw + " waits: 12 by hand and no offer: " + (got[0] == null ? niv[0].prompts() : got[0].get("loopOffer")));
        }
        // "repeat 20" of a loop that takes one card a round: offered again after it (one card a round was taken, not twenty)
        List<JsonObject> twice = new ArrayList<>();
        Seat again = new Seat(1, d -> {
            if (!is(d, "target")) return null;
            if (d.has("loopOffer")) twice.add(d);
            if (twice.size() == 2) return concede();
            JsonObject r = pick(d, LoopTests.playerOpt(d, "Bob"));
            if (d.has("loopOffer")) r.add("loop", j("{'mode':'count','n':20}"));
            return r;
        }, "Elvish Visionary");
        again.smartStops = true;
        play(board(2, "p0hand=Elvish Visionary", "p0battlefield=Niv-Mizzet, Parun|Id:700;Helm of the Ghastlord|AttachedTo:700;Forest;Forest", "p0library=" + many("Mountain", 60), "p1life=200"), 60, new S("You", again), new S("Bob", idle(1)));
        check(again.told("Repeated 20 times") && twice.size() == 2, "offered again after 20: " + twice.size() + " " + loopEnds(again));
        // the first rounds: with 14 cards the 4th question comes with 6 left and 4 things waiting, too late for an offer
        got = nivHelm(niv, ";Alhammarret's Archive", 14);
        check(got[0] == null && niv[0].count("Niv-Mizzet, Parun deals 1 damage") >= 7, "with 14 cards no repeat is offered: " + (got[0] == null ? niv[0].count("Niv-Mizzet, Parun deals 1 damage") + " questions" : got[0].get("loopOffer")));
        // without the Archive the stack stays as high as it was: on to the last two cards, as before
        got = nivHelm(niv, "", 14);
        check(niv[0].told("Stopped before your library runs out (2 cards left, a round takes up to 1)"), "a steady stack goes on as before: " + loopEnds(niv[0]));
        check(got[1] != null && zone(got[1].getAsJsonObject("state"), "You", "librarySize") == 2, "and both stay: " + (got[1] == null ? null : zone(got[1].getAsJsonObject("state"), "You", "librarySize")));
        // Vito + Exquisite Blood in one go; with a second Blood one more trigger waits each round, so it isn't offered. Nothing is drawn: a library of 3 cards doesn't matter
        for (String more : new String[] { "", ";Exquisite Blood" }) {
            boolean[] offered = { false };
            Seat vito = new Seat(1, d -> {
                if (!is(d, "target")) return null;
                JsonObject r = pick(d, LoopTests.playerOpt(d, LoopTests.playerOpt(d, "Bob") >= 0 ? "Bob" : "Carl"));
                if (d.has("loopOffer")) { offered[0] = true; r.add("loop", j("{'mode':'untilOut','order':['Bob','Carl']}")); }
                return r;
            }, "Chaplain's Blessing");
            vito.smartStops = true;
            JsonObject res = play(board(3, "p0hand=Chaplain's Blessing", "p0battlefield=Vito, Thorn of the Dusk Rose;Exquisite Blood;Plains" + more, "p0library=" + many("Plains", 3), "p1life=100", "p2life=100"), 90,
                    new S("You", vito), new S("Bob", idle(1)), new S("Carl", idle(1)));
            check(offered[0] == more.isEmpty(), "Vito + Exquisite Blood" + more + ": offered " + offered[0] + ": " + vito.prompts());
            check("You".equals(ScriptPolicy.str(res, "winner")), "it ran until both were out: winner " + res.get("winner"));
            check(loopEnds(vito).size() == (more.isEmpty() ? 1 : 0), "in one go: " + loopEnds(vito));
        }
    }

    /** J-23: your upkeep of turn 3 with these cards; auto: the order Auto sends, else the other way round. Gives { the order question, your main phase or null, the result }. */
    private static JsonObject[] upkeep(int life, String mine, String theirs, boolean auto) throws Exception {
        JsonObject[] got = new JsonObject[3];
        Seat you = new Seat(3, d -> {
            if (is(d, "order") && got[0] == null) {
                got[0] = d;
                JsonArray a = d.getAsJsonArray("autoOrder");
                int[] ids = new int[a.size()];
                for (int i = 0; i < ids.length; i++) ids[i] = a.get(auto ? i : ids.length - 1 - i).getAsInt();
                return pick(d, ids);
            }
            if (is(d, "priority") && turn(d) == 3 && "MAIN1".equals(ScriptPolicy.str(d.getAsJsonObject("state"), "phase"))) { got[1] = d.getAsJsonObject("state"); return concede(); }
            return null;
        });
        got[2] = play(board(2, "turn=2", "activeplayer=p1", "activephase=MAIN2", "p0life=" + life, "p0battlefield=" + mine, "p1battlefield=" + theirs), 60, new S("You", you), new S("Bob", idle(4)));
        return got;
    }

    static void lifeFirst() throws Exception {
        String up = "At the beginning of your upkeep, ", arena = up + "you draw a card and you lose 1 life.", fountain = up + "you gain 1 life.", winds = up + "draw a card for each Shrine you control.";
        String[][] rows = {   // the older one, the younger one, what goes first
            { arena, fountain, "[1,0]" }, { winds, up + "you gain 2 life for each Shrine you control.", "[1,0]" }, { fountain, arena, "[0,1]" },
            { up + "you lose 1 life.", up + "you draw a card and gain 1 life.", "[1,0]" }, { arena, winds, "[0,1]" },
            { "Whenever you gain life, draw a card.", "Whenever you gain life, target opponent loses that much life.", "[0,1]" },   // a gain sets them off, they give none
            { arena, "Whenever Sheoldred attacks, creatures you control gain lifelink until end of turn.", "[0,1]" },
            { arena, up + "your opponents gain 1 life.", "[0,1]" },   // not your gain
            { TITAN, fountain, "[0,1]" },   // nothing draws or costs life
        };
        for (String[] r : rows) same(r[0] + " / " + r[1], HeadlessGui.autoOrder(2, new int[] { 10, 20 }, new String[] { r[0], r[1] }, new String[] { "", "" }, false, false, new int[2], true).toString(), r[2]);
        same("tokens before battle cry, the gain before both", HeadlessGui.autoOrder(4, new int[] { 1, 2, 3, 4 }, new String[] { CRY, HERO, arena, fountain }, new String[] { "", "", "", "" }, false, false, new int[4], true).toString(), "[3,1,2,0]");
        same("not for replacement effects", HeadlessGui.autoOrder(2, new int[] { 10, 20 }, new String[] { arena, fountain }, new String[] { "", "" }, false, false, new int[2], false).toString(), "[0,1]");
        // the hunt's boards, played: 1 life, Phyrexian Arena (older) and Fountain of Renewal
        JsonObject[] got = upkeep(1, "Phyrexian Arena;Fountain of Renewal;Plains", "Mountain", true);
        check(got[0] != null && "lethal".equals(ScriptPolicy.str(got[0], "lifeOrder")) && got[0].has("lifeOrderYou") && got[0].get("lifeOrderYou").getAsBoolean(), "the question says the wrong order could kill you: " + got[0]);
        check(got[1] != null && zone(got[1], "You", "life") == 1, "Auto: 1 > 2 > 1, alive: " + (got[1] == null ? got[2] : zone(got[1], "You", "life")));
        // the other way round by hand: it is your choice, and it counts
        got = upkeep(1, "Phyrexian Arena;Fountain of Renewal;Plains", "Mountain", false);
        check(got[0] != null && got[1] == null && "Bob".equals(ScriptPolicy.str(got[2], "winner")), "Arena first by hand: you are out, as chosen: " + got[2].get("winner"));
        // 3 life, two Hondens, Bob has Sheoldred: 3 > 7 > 5 > 3, then 1 after the turn's own draw
        got = upkeep(3, "Honden of Seeing Winds;Honden of Cleansing Fire;Plains", "Sheoldred, the Apocalypse;Swamp", true);
        check(got[0] != null, "the two Hondens are asked");
        check(got[1] != null && zone(got[1], "You", "life") == 1, "Auto: the gain first, alive: " + (got[1] == null ? got[2] : zone(got[1], "You", "life")));
        // healthy: no mark
        got = upkeep(20, "Phyrexian Arena;Fountain of Renewal;Plains", "Mountain", true);
        check(got[0] != null && !got[0].has("lifeOrder") && !got[0].has("lifeOrderYou"), "20 life: no mark");
    }

    /** Two-Headed Giant, you and Ally with this life: the order question of your first upkeep, or null. */
    private static JsonObject teamUpkeep(int life, String mine) throws Exception {
        JsonObject[] got = { null };
        Function<JsonObject, JsonObject> toss = d -> prompt(d).contains("Which team starts?") ? pick(d, opt(d, "You") >= 0 ? opt(d, "You") : 0) : null;
        Seat you = new Seat(5, d -> {
            if (got[0] != null) return concede();
            if (is(d, "order")) got[0] = d;
            return toss.apply(d);
        });
        String[] names = { "You", "Ally", "Rival1", "Rival2" };
        Seat[] seats = { you, new Seat(5, toss), new Seat(5, toss), new Seat(5, toss) };
        List<LiveGame.Seat> ss = new ArrayList<>();
        for (int i = 0; i < 4; i++) ss.add(new LiveGame.Seat(names[i], i % 2 == 0 ? "mono-green.dck" : "mono-red.dck", LiveTests.connect(seats[i])));
        LiveGame.play(LiveTests.decksDir(), ss, 7, board(4, "turn=2", "activeplayer=p2", "activephase=MAIN2", "p0life=" + life, "p1life=" + life, "p0battlefield=" + mine),
                forge.game.GameType.Constructed, 4, 60, Shortcuts.Options.OFF, AiStyles.Setup.NONE, new Formats.Spec("constructed", "team", 0, "random", "random"));
        Thread.sleep(200);
        if (got[0] == null) System.out.println("  no order question:" + you.prompts());
        return got[0];
    }

    /** J-22: what a draw or a gain sets off counts for the mark too; J-23: no kept order and no repeat answers a marked question. */
    static void lifeSetOff() throws Exception {
        String hondens = "Honden of Seeing Winds;Honden of Cleansing Fire;Plains", gains = "Fountain of Renewal;Honden of Cleansing Fire;Plains";
        Object[][] rows = {   // life, yours, Bob's, marked
            { 3, hondens, "Sheoldred, the Apocalypse;Swamp", true }, { 20, hondens, "Sheoldred, the Apocalypse;Swamp", false }, { 3, hondens, "Swamp", false },
            { 2, hondens, "Underworld Dreams;Swamp", true }, { 3, hondens, "Underworld Dreams;Swamp", false },   // two cards, one damage each
            { 2, hondens, "Psychosis Crawler;Swamp", false },   // Bob's own draws only
            { 3, gains, "Tainted Remedy;Swamp", true }, { 4, gains, "Tainted Remedy;Swamp", false }, { 3, gains, "Swamp", false },   // 1 and 2 life, lost instead
            { 1, "Juz\u00e1m Djinn;Fountain of Renewal;Plains", "Swamp", true }, { 2, "Juz\u00e1m Djinn;Fountain of Renewal;Plains", "Swamp", false },   // damage to you
            { 1, "Plague Spitter;Fountain of Renewal;Plains", "Swamp", true }, { 2, "Plague Spitter;Fountain of Renewal;Plains", "Swamp", false },   // damage to each player
            { 1, "Phyrexian Arena;Fountain of Renewal;Platinum Angel;Plains", "Swamp", false },   // you can't lose
            { 40, "Phyrexian Arena;Fountain of Renewal;Plains", "Swamp", false },
        };
        for (Object[] r : rows) {
            JsonObject q = upkeep((Integer) r[0], (String) r[1], (String) r[2], true)[0];
            String what = r[0] + " life, " + r[1] + " / " + r[2] + ": ";
            check(q != null, what + "the order is asked");
            if (q != null) check(q.has("lifeOrder") == (Boolean) r[3] && q.has("lifeOrderYou") == (Boolean) r[3], what + "marked " + q.has("lifeOrder") + ", you " + q.has("lifeOrderYou"));
        }
        // two Blood Tyrants, "each player loses 1 life": a team with one life total pays four
        for (int life : new int[] { 4, 5 }) {
            JsonObject q = teamUpkeep(life, "Blood Tyrant;Blood Tyrant;Fountain of Renewal;Swamp");
            check(q != null, "a team at " + life + " life: the order is asked");
            if (q != null) check(q.has("lifeOrderYou") == (life == 4), "a team at " + life + " life: marked " + q.has("lifeOrderYou"));
        }
        // one activation, five times "gain 1 life" and "lose 1 life" at once: the same board each time, so your order is kept after three
        List<String> five = new ArrayList<>(List.of("Name:Grizzly Bears", "ManaCost:1 G", "Types:Creature Bear", "PT:2/2",
                "A:AB$ PutCounter | Cost$ 0 | Defined$ Self | CounterType$ P1P1 | CounterNum$ 1 | SubAbility$ DBGain1 | SpellDescription$ Put a +1/+1 counter on CARDNAME, then gain and lose life."));
        for (int i = 1; i <= 5; i++) {
            five.add("SVar:DBGain" + i + ":DB$ ImmediateTrigger | Execute$ TrigGain" + i + " | SubAbility$ DBLose" + i + " | TriggerDescription$ When you do, you gain 1 life.");
            five.add("SVar:DBLose" + i + ":DB$ ImmediateTrigger | Execute$ TrigLose" + i + " | TriggerDescription$ When you do, you lose 1 life.");
            five.add("SVar:TrigGain" + i + ":DB$ GainLife | Defined$ You | LifeAmount$ 1");
            five.add("SVar:TrigLose" + i + ":DB$ LoseLife | Defined$ You | LifeAmount$ 1" + (i < 5 ? " | SubAbility$ DBGain" + (i + 1) : ""));
        }
        five.add("Oracle:{0}: Put a +1/+1 counter on Grizzly Bears, then gain and lose life.");
        Function<JsonObject, JsonObject> auto = d -> {
            if (!is(d, "order") || !d.has("autoOrder")) return null;
            JsonArray a = d.getAsJsonArray("autoOrder");
            int[] ids = new int[a.size()];
            for (int i = 0; i < ids.length; i++) ids[i] = a.get(i).getAsInt();
            return pick(d, ids);
        };
        withScript(five, "Grizzly Bears", () -> {
            for (int life : new int[] { 30, 1 }) {
                boolean[] done = { false };
                Seat you = new Seat(1, d -> {
                    if (!is(d, "priority") || !stackEmpty(d)) return auto.apply(d);
                    int act = opt(d, "Activate Grizzly Bears");
                    if (done[0] || act < 0) return done[0] ? concede() : null;
                    done[0] = true;
                    return pick(d, act);
                });
                you.smartStops = true;
                play(board(2, "p0life=" + life, "p0battlefield=Grizzly Bears"), 60, new S("You", you), new S("Bob", idle(1)));
                int asked = 0, marked = 0;
                for (JsonObject d : you.asked) if (is(d, "order")) { asked++; if (d.has("lifeOrderYou")) marked++; }
                check(asked == (life == 1 ? 5 : 3) && marked == (life == 1 ? 5 : 0), life + " life: asked " + asked + " of 5 times, " + marked + " marked:" + you.prompts());
                check(zone(you.lastState, "You", "life") == life, life + " life: the gain first each time, alive: " + zone(you.lastState, "You", "life"));
            }
        });
        // a combo that costs one life a round: gain 1, lose 2. From 10 life the repeat stops at 2, where the loss first would kill
        withScript(List.of("Name:Grizzly Bears", "ManaCost:1 G", "Types:Creature Bear", "PT:2/2",
                "A:AB$ PutCounter | Cost$ 0 | Defined$ Self | CounterType$ P1P1 | CounterNum$ 1 | SubAbility$ DBGain | SpellDescription$ Put a +1/+1 counter on CARDNAME, then gain and lose life.",
                "SVar:DBGain:DB$ ImmediateTrigger | Execute$ TrigGain | SubAbility$ DBLose | TriggerDescription$ When you do, you gain 1 life.",
                "SVar:DBLose:DB$ ImmediateTrigger | Execute$ TrigLose | TriggerDescription$ When you do, you lose 2 life.",
                "SVar:TrigGain:DB$ GainLife | Defined$ You | LifeAmount$ 1", "SVar:TrigLose:DB$ LoseLife | Defined$ You | LifeAmount$ 2",
                "Oracle:{0}: Put a +1/+1 counter on Grizzly Bears, then gain and lose life."), "Grizzly Bears", () -> {
            for (int life : new int[] { 30, 10 }) {
                int[] hand = { 0 };
                boolean[] started = { false };
                Seat you = repeater("Grizzly Bears", hand, started, d -> d.has("lifeOrderYou") ? concede() : auto.apply(d));   // asked again: enough seen
                play(board(2, "p0life=" + life, "p0battlefield=Grizzly Bears"), 60, new S("You", you), new S("Bob", idle(1)));
                check(started[0], life + " life: the repeat is offered after " + hand[0] + " rounds by hand:" + you.prompts());
                check(you.told(life == 30 ? "Repeated 20 times" : "The wrong order could kill a player now"), life + " life: how it ended: " + loopEnds(you));
                JsonObject last = null;
                for (JsonObject d : you.asked) if (is(d, "order")) last = d;
                check(last != null && last.has("lifeOrderYou") == (life == 10), life + " life: the last order asked is marked " + (last != null && last.has("lifeOrderYou")));
                int now = zone(you.lastState, "You", "life");
                check(life == 30 ? now == 30 - hand[0] - 20 : now == 2, life + " life: stopped with " + now);
            }
        });
    }

    /** The "life" of an order question's options: how often each is there; "?" = lifeNotSure, "-" = no such field. */
    private static String lives(JsonObject q) {
        Map<String, Integer> m = new java.util.TreeMap<>();
        if (q != null) for (JsonElement e : q.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            m.merge((o.has("life") ? o.get("life").getAsString() : "-") + (o.has("lifeNotSure") ? "?" : ""), 1, Integer::sum);
        }
        return m.toString();
    }

    /** Casts this at these life totals: the order question of what it sets off. */
    private static JsonObject setOffBy(String spell, int life, int theirs, String... lines) throws Exception {
        List<String> all = new ArrayList<>(List.of("p0life=" + life, "p1life=" + theirs, "p0hand=" + spell));
        all.addAll(List.of(lines));
        JsonObject[] got = { null };
        Seat you = new Seat(1, d -> {
            if (got[0] == null && is(d, "order")) got[0] = d;
            return got[0] == null ? null : concede();
        }, spell);
        play(board(2, all.toArray(new String[0])), 60, new S("You", you), new S("Bob", idle(1)));
        if (got[0] == null) System.out.println("  " + spell + ": no order question:" + you.prompts());
        return got[0];
    }

    /** J-33 and the reading of J-22: a deadly order says per trigger who loses what, so triggers that read the same can be told apart. */
    static void lifeSaid() throws Exception {
        String wheel = "p0battlefield=" + many("Mountain", 3) + ";Spiteful Visions";
        JsonObject q = setOffBy("Wheel of Fortune", 2, 2, wheel);
        check(q != null && OrderLife.lethal(q), "Spiteful Visions and a Wheel, both at 2 life: a deadly order is asked");
        same("seven draws each", lives(q), "{Bob loses 1=7, You lose 1=7}");
        java.util.Set<String> effects = new java.util.HashSet<>();
        if (q != null) for (JsonElement e : q.getAsJsonArray("options")) effects.add(ScriptPolicy.str(e.getAsJsonObject(), "effect"));
        check(effects.size() == 1, "nothing but \"life\" tells them apart: " + effects);
        q = setOffBy("Wheel of Fortune", 30, 30, wheel);
        check(q != null && !q.has("lifeOrder"), "both at 30 life: the order is asked, and not marked");
        same("and no option carries either field", lives(q), "{-=14}");
        // Dingus Egg, "deals 2 damage to that land's controller"
        String[] eggs = { "p0battlefield=" + many("Plains", 4) + ";Dingus Egg", "p1battlefield=Mountain" };
        same("Dingus Egg and Armageddon at 2 life", lives(setOffBy("Armageddon", 2, 2, eggs)), "{Bob loses 2=1, You lose 2=4}");
        // Furnace of Rath, "it deals double that damage instead": 2 isn't what you lose
        eggs[0] += ";Furnace of Rath";
        same("the same with Furnace of Rath: no number", lives(setOffBy("Armageddon", 2, 2, eggs)), "{Bob may lose life?=1, You may lose life?=4}");
        String arena = "Phyrexian Arena;Fountain of Renewal;Plains";
        Object[][] upkeeps = {   // life, yours, Bob's, said
            { 1, arena, "Swamp", "{You gain life=1, You lose 1=1}" },
            { 20, arena, "Swamp", "{-=2}" },
            { 1, "Phyrexian Arena;Inventors' Fair;Ornithopter;Memnite;Bonesplitter", "Swamp", "{You lose 1=1, You may gain life?=1}" },   // Metalcraft, one of Forge's named conditions: "if you control three or more artifacts" is looked at again when it resolves (CR 603.4), so "may"
            { 1, arena + ";Thallid;Verdant Force", "Swamp", "{You gain life=1, You lose 1=1, no life change=2}" },   // a spore counter, a Saproling
            { 1, arena + ";Thallid;Verdant Force;Soul Warden", "Swamp", "{You gain life=1, You lose 1=1, life change not known?=1, no life change=1}" },   // the Saproling gains you life
            { 1, "Graveborn Muse;Fountain of Renewal;Plains", "Swamp", "{You gain life=1, You lose life?=1}" },   // "X is the number of Zombies you control": counted when it resolves
            { 3, "Fountain of Renewal;Honden of Cleansing Fire;Plains", "Tainted Remedy;Swamp", "{You lose 1=1, You lose life?=1}" },   // Remedy: the gain is a loss; the Honden counts Shrines
            { 3, "Honden of Seeing Winds;Honden of Cleansing Fire;Plains", "Sheoldred, the Apocalypse;Swamp", "{You gain life?=1, You may lose life?=1}" },   // the draws, as many as there are Shrines
        };
        for (Object[] r : upkeeps) same(r[0] + " life, " + r[1] + " / " + r[2], lives(upkeep((Integer) r[0], (String) r[1], (String) r[2], true)[0]), (String) r[3]);
        // the check breaks for an option (LiveTests.run fails a test with a leftover error, so this one is taken back)
        OrderLife.Life broken = OrderLife.mark(null, null);
        check(OrderLife.failed != null && broken.words().equals("life change not known") && !broken.sure(), "a broken check says that nothing is known: " + broken);
        OrderLife.failed = null;
        // a trigger the check can't read (it throws), at 20 life: not harmless, so you're in danger and choose the order
        String[] unread = { null, null };
        Seat[] me = { null };
        me[0] = new Seat(1, d -> {
            if (unread[0] == null && is(d, "priority")) {
                var game = Decider.forChannel(me[0].server).game();
                for (var p : game.getPlayers()) if (p.getName().equals("You")) {
                    var land = p.getCardsIn(forge.game.zone.ZoneType.Battlefield).get(0);
                    var bad = new forge.game.spellability.SpellAbility.EmptySa(land) {
                        @Override public forge.game.ability.ApiType getApi() { throw new IllegalStateException("can't be read, on purpose"); }
                    };
                    unread[0] = OrderLife.inDanger(List.of(new forge.game.spellability.SpellAbility.EmptySa(land)), p) + " " + (OrderLife.failed != null);
                    unread[1] = OrderLife.inDanger(List.of(bad), p) + " " + (OrderLife.failed != null);
                    OrderLife.failed = null;
                }
            }
            return unread[0] == null ? null : concede();
        });
        play(board(1, "p0life=20", "p1life=20", "p0battlefield=Plains", "p0hand=Healing Salve"), 60, new S("You", me[0]), new S("Bob", idle(1)));
        same("a trigger that reads, and does nothing", unread[0], "[] false");
        same("a trigger that can't be read", unread[1], "[You] true");
    }

    private static JsonObject options(Object[]... rows) {   // label, card id, token
        com.google.gson.JsonArray a = new com.google.gson.JsonArray();
        for (Object[] r : rows) {
            JsonObject o = new JsonObject(), c = new JsonObject();
            o.addProperty("id", a.size());
            o.addProperty("label", r[0] + " (You, #" + r[1] + ")");
            c.addProperty("id", (Integer) r[1]);
            if ((Boolean) r[2]) c.addProperty("token", true);
            o.add("card", c);
            a.add(o);
        }
        JsonObject q = new JsonObject();
        q.addProperty("prompt", "Divide 3 damage");
        q.add("options", a);
        return q;
    }

    /** G-16: a repeated answer goes to the same cards, whatever number they have now. */
    static void repeatSameCards() {
        // a round's question is the same one when only the table's words about the board differ (each row: the same question)
        String convoke = "Choose creatures to tap for convoke.\nRemaining mana cost is {3}{G}", delve = "Delve: exile up to 5 cards from your graveyard.\nEach one pays {1} of the cost; ",
                zone = "Search your library? It is shuffled afterwards.", back = "Return a card from your graveyard to your hand?";
        String[][] sameOnes = {
            { convoke, convoke + " You need at least 2 with the mana you have.", convoke + " You need at least 1 more with the mana you have." },
            { delve + "none is fine.", delve + "You need at least 3 with the mana you have.", delve.replace("5 cards", "1 card") + "none is fine." },
            { zone + " No card in your graveyard or exile fits.", zone + " 1 card in your graveyard or exile fits.", zone + " 4 cards in your graveyard or exile fit." },
            { back + " 1 card fits.", back + " 12 cards fit." }, { "Choose from exile too? 1 card there fits.", "Choose from exile too? 2 cards there fit." },
        };
        for (String[] row : sameOnes) for (String p : row) same(p, sig(p), sig(row[0]));
        String[][] others = { { convoke, "Choose artifacts to tap for improvise.\nRemaining mana cost is {3}{G}" }, { convoke, convoke + " Even all of them isn't enough with the mana you have." },
            { zone + " 1 card in exile fits.", back + " 1 card fits." }, { "Pay {2}?", "Pay {G}?" } };
        for (String[] o : others) check(!sig(o[0]).equals(sig(o[1])), "still different questions: " + o[0] + " / " + o[1]);
        Object[] bear = { "Bear", 5, false }, wall = { "Wall", 6, false }, tok7 = { "Bear", 7, true }, tok8 = { "Bear", 8, true }, tok9 = { "Bear", 9, true };
        JsonObject[] split = { j("{'amounts':{'0':2,'1':1}}"), j("{'amounts':{'1':3}}"), j("{'choose':[1]}") };
        Object[][] rows = {
            { "damage follows the cards when the order changes", options(bear, wall), split[0], options(wall, bear), "{\"amounts\":{\"1\":2,\"0\":1}}" },
            { "a card is gone: it stops", options(bear, wall), split[0], options(bear, tok7), "null" },
            { "a new token takes the old token's damage, not the original", options(bear, tok7), split[1], options(bear, tok8), "{\"amounts\":{\"1\":3}}" },
            { "the original is no stand-in for a token", options(bear, tok7), split[2], options(bear, wall), "null" },
            { "a token is no stand-in for the original", options(tok7, bear), split[2], options(tok8, wall), "null" },
            { "any token of that name will do, with the original there too", options(bear, tok7), split[2], options(bear, tok8, tok9), "{\"choose\":[1]}" },
            { "the same token first", options(bear, tok7), split[2], options(bear, tok8, tok7), "{\"choose\":[2]}" },
        };
        for (Object[] r : rows) same((String) r[0], String.valueOf(CycleRepeat.repeated("target", (JsonObject) r[1], (JsonObject) r[2], (JsonObject) r[3])), (String) r[4]);
    }

    /** G-18: Aggravated Assault + Sword of Feast and Famine, 105 combats in one turn: every one asks for an attack. */
    static void endlessCombat() throws Exception {
        int[] attacks = { 0 }, more = { 0 };
        Seat you = new Seat(1, d -> {
            if (is(d, "attack")) return ++attacks[0] > 105 ? concede() : matching(d, ".*Grizzly Bears.*attacks.*");
            if (is(d, "priority") && more[0] < attacks[0] && stackEmpty(d) && opt(d, "Aggravated Assault") >= 0) { more[0]++; return pick(d, opt(d, "Aggravated Assault")); }
            return null;
        });
        play(board(2, "p0battlefield=Grizzly Bears|Id:700;Sword of Feast and Famine|AttachedTo:700;Aggravated Assault;" + many("Mountain", 5), "p1life=5000"), 120, new S("You", you), new S("Bob", idle(1)));
        System.out.println("  attack questions in one turn: " + attacks[0] + ", Aggravated Assault " + more[0]);
        check(attacks[0] > 105, "the 101st combat and those after it still ask for an attack: " + attacks[0]);
        check(!you.told("refused 100 times"), "nothing was refused");
    }

    static void ownEndlessLoop() throws Exception {
        // your own Worldgorger Dragon + Animate Dead: every loop asks the order of your returning lands (A138)
        System.setProperty("mtgar.watchdog.loopResolutions", "200");
        System.setProperty("mtgar.watchdog.loopMs", "3000");
        try {
            List<String> sc = List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "p0life=20", "p0hand=", "p0graveyard=Worldgorger Dragon|Id:500", "p0battlefield=Swamp;Swamp;Mountain",
                    "p0library=" + many("Swamp", 8), "p0putonstack=Animate Dead->500", "p1life=20", "p1hand=", "p1battlefield=Forest", "p1library=" + many("Forest", 8));
            Seat you = new Seat(1, null);
            you.smartStops = true;
            JsonObject r = play(sc, 90, new S("You", you), new S("Bob", null));
            System.out.println("  questions: " + you.stats.kinds + (you.asked.size() > 5 ? new Seat2(you).first(4) : you.prompts()));
            check(r.has("stoppedBy") && ScriptPolicy.str(r, "stoppedBy").contains("endless loop") && r.get("draw").getAsBoolean(), "your own endless loop is a draw: " + r.get("stoppedBy"));
            // each loop has two choices: the order your permanents are exiled in (the Dragon enters) and the order they return in (it leaves)
            Map<String, Integer> orders = new LinkedHashMap<>();
            for (JsonObject d : you.asked) if (is(d, "order")) orders.merge(prompt(d), 1, Integer::sum);
            check(orders.size() == 2 && orders.keySet().stream().anyMatch(p -> p.contains("onto the battlefield")), "two different orders, one for each of the Dragon's triggers: " + orders);
            for (var e : orders.entrySet()) check(e.getValue() == 3, "asked until the same answer came three times, then kept: " + e.getValue() + " times in 200 resolutions: " + e.getKey());
            // a repeat you chose is never the watchdog's draw, however long it runs
            System.setProperty("mtgar.watchdog.loopResolutions", "20");
            System.setProperty("mtgar.watchdog.loopMs", "1");
            Seat kiki = kiki(new int[] { 999 }, 3, new ArrayList<>());
            check(kiki.told("Safety cap reached (200 rounds") && !kiki.told("endless loop"), "200 chosen rounds are no draw: " + kiki.kept.stream().filter(m -> m.has("reason") || m.toString().contains("draw")).toList());
        } finally {
            System.clearProperty("mtgar.watchdog.loopResolutions");
            System.clearProperty("mtgar.watchdog.loopMs");
        }
    }

    /** F-5 + A138: your own Worldgorger loop runs past the watchdog's notice time (1 s here): no word about an AI. */
    static void ownLoopNotice() throws Exception {
        Map<String, String> fast = Map.of("mtgar.watchdog.loopResolutions", "200", "mtgar.watchdog.loopMs", "5000", "mtgar.watchdog.noticeMs", "1000", "mtgar.watchdog.stuckMs", "4000");   // stuckMs: a look every 100 ms
        fast.forEach(System::setProperty);
        try {
            Seat you = new Seat(1, null);
            you.smartStops = true;
            JsonObject r = play(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "p0life=20", "p0hand=", "p0graveyard=Worldgorger Dragon|Id:500", "p0battlefield=Swamp;Swamp;Mountain",
                    "p0library=" + many("Swamp", 8), "p0putonstack=Animate Dead->500", "p1life=20", "p1hand=", "p1battlefield=Forest", "p1library=" + many("Forest", 8)), 90, new S("You", you), new S("Bob", null));
            check(r.has("stoppedBy") && ScriptPolicy.str(r, "stoppedBy").contains("endless loop"), "the loop ran its 5 seconds: " + r.get("stoppedBy"));
            check(!you.told("The AI has a lot to work out"), "your own loop is never called the AI's: " + you.kept.stream().filter(m -> m.toString().contains("AI")).toList());
        } finally {
            fast.keySet().forEach(System::clearProperty);
        }
    }

    private record Seat2(Seat s) {
        String first(int n) {
            StringBuilder b = new StringBuilder();
            for (JsonObject d : s.asked.subList(0, Math.min(n, s.asked.size()))) b.append("\n      ").append(ScriptPolicy.str(d, "kind")).append(": ").append(prompt(d)).append(" [").append(labels(d)).append(']');
            return b.toString();
        }
    }

    // ------------------------------------------------------------------ small ones

    /** A138: an order is kept in a loop only: never inside one effect, and a combo's repeat misses no step of it. */
    static void keptOrder() throws Exception {
        // one effect: a +1/+1 counter, then a -1/-1 counter, under Doubling Season and Winding Constrictor: two choices
        withScript(List.of("Name:Battlegrowth", "ManaCost:G", "Types:Instant",
                "A:SP$ PutCounter | ValidTgts$ Creature | CounterType$ P1P1 | CounterNum$ 1 | SubAbility$ DBMinus | SpellDescription$ Put a +1/+1 counter on target creature, then a -1/-1 counter.",
                "SVar:DBMinus:DB$ PutCounter | Defined$ Targeted | CounterType$ M1M1 | CounterNum$ 1", "Oracle:Put a +1/+1 counter on target creature, then a -1/-1 counter."), "Battlegrowth", () -> {
            Seat s = new Seat(1, d -> is(d, "target") && opt(d, "Craw Wurm") >= 0 ? pick(d, opt(d, "Craw Wurm")) : null, "Battlegrowth");
            play(board(2, "p0hand=Battlegrowth", "p0battlefield=Winding Constrictor;Doubling Season;Craw Wurm;Forest"), 60, new S("You", s), new S("Bob", idle(1)));
            List<String> first = autoFirst(s);
            check(first.size() == 2, "both orders are asked, the +1/+1 one and the -1/-1 one: " + first + s.prompts());
            check(first.equals(List.of("Winding Constrictor", "Doubling Season")), "Auto: the most +1/+1 counters, then the fewest -1/-1 counters: " + first);
        });
        // Spike Feeder + Archangel of Thune with Hardened Scales and Doubling Season: one order for each creature, each round
        for (String more : new String[] { "", ";Grizzly Bears;Gray Ogre" }) {
            int[] hand = { 0 };
            boolean[] started = { false };
            Seat you = repeater("Spike Feeder", hand, started, null);   // "gain 2 life" is the second of its two abilities
            play(board(2, "p0battlefield=Spike Feeder|Counters:P1P1=2;Archangel of Thune;Hardened Scales;Doubling Season" + more), 120, new S("You", you), new S("Bob", null));
            String what = "Spike Feeder" + more + ": ";
            check(started[0], what + "the repeat is offered after " + hand[0] + " rounds by hand:" + you.prompts());
            check(you.told("Repeated 20 times"), what + "all 20 rounds run: " + you.kept.stream().filter(m -> "loop".equals(ScriptPolicy.str(m, "type")) && m.has("reason")).toList());
            int life = zone(you.lastState, "You", "life");
            check(life == 30 + 2 * (hand[0] + 20), what + "2 life a round: " + life + " after " + hand[0] + " + 20 rounds");
        }
        // one activation, five +1/+1 counters, each from a trigger of its own: your order is asked three times and kept for the last two
        List<String> chain = new ArrayList<>(List.of("Name:Grizzly Bears", "ManaCost:1 G", "Types:Creature Bear", "PT:2/2",
                "A:AB$ PutCounter | Cost$ 0 | Defined$ Self | CounterType$ P1P1 | CounterNum$ 1 | SubAbility$ DBAgain2 | SpellDescription$ Put a +1/+1 counter on CARDNAME. When you do, do it again, five times in all."));
        for (int i = 2; i <= 5; i++) {
            chain.add("SVar:DBAgain" + i + ":DB$ ImmediateTrigger | Execute$ TrigPut" + i + " | TriggerDescription$ When you do, put a +1/+1 counter on CARDNAME.");
            chain.add("SVar:TrigPut" + i + ":DB$ PutCounter | Defined$ Self | CounterType$ P1P1 | CounterNum$ 1" + (i < 5 ? " | SubAbility$ DBAgain" + (i + 1) : ""));
        }
        chain.add("Oracle:{0}: Put a +1/+1 counter on Grizzly Bears. When you do, do it again, five times in all.");
        withScript(chain, "Grizzly Bears", () -> {
            int[] hand = { 0 };
            boolean[] started = { false };
            int[] asked = new int[8];   // orders asked in each round by hand
            Seat you = repeater("Grizzly Bears", hand, started, d -> {
                if (!is(d, "order")) return null;
                if (hand[0] < asked.length) asked[hand[0]]++;
                int season = named(d, "Doubling Season"), scales = named(d, "Hardened Scales");
                return season < 0 || scales < 0 ? null : pick(d, season, scales);   // both ids, as the table sends them; not what Auto suggests
            });
            play(board(2, "p0battlefield=Grizzly Bears;Hardened Scales;Doubling Season"), 120, new S("You", you), new S("Bob", null));
            String what = "five counters one after the other: ";
            check(started[0] && hand[0] == 3, what + "the repeat is offered after 3 rounds by hand: " + hand[0] + you.prompts());
            for (int i = 1; i <= 3; i++) check(asked[i] == 3, what + "round " + i + " asks the first three orders and keeps the last two: " + asked[i]);
            check(you.stats.kinds.getOrDefault("order", 0) == 9, what + "no order is asked in the repeat: " + you.stats.kinds);
            check(you.told("Repeated 20 times"), what + "all 20 rounds run: " + you.kept.stream().filter(m -> "loop".equals(ScriptPolicy.str(m, "type")) && m.has("reason")).toList());
            int power = -1;
            for (JsonElement e : player(you.lastState, "You").getAsJsonArray("battlefield")) if ("Grizzly Bears".equals(ScriptPolicy.str(e.getAsJsonObject(), "name"))) power = e.getAsJsonObject().get("power").getAsInt();
            check(power == 2 + 23 * 5 * 3, what + "doubled first every time, as you chose (3 counters, not 4), kept orders too: power " + power);
        });
    }

    /** A138: a round that ends in three equal mana taps gets its repeat at the round's start; mana alone never gets one. */
    static void manaRounds() throws Exception {
        withScript(List.of("Name:Grizzly Bears", "ManaCost:1 G", "Types:Creature Bear", "PT:2/2",
                "A:AB$ UntapAll | Cost$ 0 | ValidCards$ Land.YouCtrl | SpellDescription$ Untap all lands you control.",
                "A:AB$ Mana | Cost$ 0 | Produced$ G | SpellDescription$ Add {G}.", "Oracle:{0}: Untap all lands you control.\\n{0}: Add {G}."), "Grizzly Bears", () -> {
            int[] untaps = { 0 }, untapsAtOffer = { -1 };
            boolean[] atStart = { false };
            Seat you = new Seat(1, d -> {
                if (!is(d, "priority")) return null;
                int forest = opt(d, "Tap for mana: Forest"), untap = opt(d, "Activate Grizzly Bears");
                if (d.has("cycleOffer")) {
                    if (untapsAtOffer[0] >= 0) return concede();
                    untapsAtOffer[0] = untaps[0];
                    JsonObject r = new JsonObject(), c = new JsonObject();
                    r.addProperty("seq", d.get("seq").getAsInt());
                    r.add("choose", d.getAsJsonObject("cycleOffer").get("answer"));
                    atStart[0] = r.getAsJsonArray("choose").get(0).getAsInt() == untap;
                    c.addProperty("n", 20);
                    r.add("cycle", c);
                    return r;
                }
                if (!stackEmpty(d)) return null;
                if (untaps[0] >= 6) return concede();
                if (untaps[0] > 0 && forest >= 0) return pick(d, forest);
                if (untap < 0) return null;
                untaps[0]++;
                return pick(d, untap);
            });
            you.smartStops = true;
            play(board(2, "p0battlefield=Grizzly Bears;Forest;Forest;Forest"), 90, new S("You", you), new S("Bob", null));
            check(untapsAtOffer[0] == 3 && atStart[0], "untap, then three taps: offered after 3 rounds, at the untap: " + untapsAtOffer[0] + " " + atStart[0]);
            check(you.told("Repeated 20 times"), "all 20 rounds run: " + you.kept.stream().filter(m -> "loop".equals(ScriptPolicy.str(m, "type")) && m.has("reason")).toList());
            String pool = String.valueOf(player(you.lastState, "You").get("manaPool"));
            check(pool.contains("\"G\":69"), "3 mana a round, 23 rounds: " + pool);
            // the free mana ability again and again: nothing resolves
            int[] made = { 0 }, offers = { 0 };
            Seat mana = new Seat(1, d -> {
                if (!is(d, "priority")) return null;
                if (d.has("cycleOffer")) offers[0]++;
                int free = opt(d, "Tap for mana: Grizzly Bears");
                if (made[0] >= 15) return concede();
                if (!stackEmpty(d) || free < 0) return null;
                made[0]++;
                return pick(d, free);
            });
            mana.smartStops = true;
            play(board(2, "p0battlefield=Grizzly Bears;Forest"), 60, new S("You", mana), new S("Bob", null));
            check(made[0] == 15 && offers[0] == 0, "mana alone is never offered as a repeat: " + made[0] + " times, " + offers[0] + " offers");
        });
    }

    /** Plays the last activated ability of this card, takes the repeat for 20 rounds as soon as it is offered, and gives up at the next offer. */
    private static Seat repeater(String card, int[] hand, boolean[] started, Function<JsonObject, JsonObject> other) {
        Seat you = new Seat(1, d -> {
            if (!is(d, "priority")) return other == null ? null : other.apply(d);
            if (d.has("cycleOffer")) {
                if (started[0]) return concede();
                started[0] = true;
                JsonObject r = new JsonObject(), c = new JsonObject();
                r.addProperty("seq", d.get("seq").getAsInt());
                r.add("choose", d.getAsJsonObject("cycleOffer").get("answer"));
                c.addProperty("n", 20);
                r.add("cycle", c);
                return r;
            }
            if (!stackEmpty(d)) return null;
            if (hand[0] >= 6) return concede();
            int act = -1;
            for (JsonElement e : d.getAsJsonArray("options")) {
                String l = ScriptPolicy.str(e.getAsJsonObject(), "label");
                if (l.startsWith("Activate") && l.contains(card)) act = e.getAsJsonObject().get("id").getAsInt();
            }
            if (act < 0) return null;
            hand[0]++;
            return pick(d, act);
        });
        you.smartStops = true;
        return you;
    }

    /** The option about this card, or -1. */
    private static int named(JsonObject d, String card) {
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (o.has("card") && card.equals(ScriptPolicy.str(o.getAsJsonObject("card"), "name"))) return o.get("id").getAsInt();
        }
        return -1;
    }

    /** What Auto would apply first in each order this seat was asked. */
    private static List<String> autoFirst(Seat s) {
        List<String> first = new ArrayList<>();
        for (JsonObject d : s.asked) if (is(d, "order")) {
            JsonArray auto = d.getAsJsonArray("autoOrder");
            first.add(auto == null ? "-" : ScriptPolicy.str(d.getAsJsonArray("options").get(auto.get(0).getAsInt()).getAsJsonObject().getAsJsonObject("card"), "name"));
        }
        return first;
    }

    static void coinFlips() throws Exception {
        Seat you = new Seat(1, d -> is(d, "target") && opt(d, "Bob") >= 0 ? pick(d, opt(d, "Bob")) : null, "Mana Clash", "Mana Clash", "Mana Clash");
        play(board(2, "p0hand=Mana Clash;Mana Clash;Mana Clash", "p0battlefield=" + many("Mountain", 3)), 60, new S("You", you), new S("Bob", idle(1)));
        List<String> said = new ArrayList<>();
        for (JsonObject m : you.kept) if ("message".equals(ScriptPolicy.str(m, "type"))) said.add(ScriptPolicy.str(m, "text"));
        List<String> flips = said.stream().filter(s -> s.contains("flip")).toList();
        check(flips.size() == 3, "one line for each Mana Clash, whatever its flips: " + flips);
        for (String s : flips) check(s.matches("Mana Clash: you flipped \\d+ coins? \\(.*\\); Bob flipped \\d+ coins? \\(.*\\)\\."), "both players' flips: " + s);
    }

    static void sticker() throws Exception {
        Seat you = new Seat(1, null, "_____ Goblin");
        play(board(2, "p0hand=_____ Goblin", "p0battlefield=" + many("Mountain", 3)), 60, new S("You", you), new S("Bob", idle(1)));
        check(count(you.lastState, "You", "battlefield", "_____ Goblin") == 1, "the Goblin is cast");
        check(you.asked.stream().noneMatch(d -> is(d, "confirm") && prompt(d).contains("triggered ability")), "no question without a sticker:" + you.prompts());
        // another optional trigger is still asked
        Seat elf = new Seat(1, null, "Farhaven Elf");
        play(board(2, "p0hand=Farhaven Elf", "p0battlefield=" + many("Forest", 3)), 60, new S("You", elf), new S("Bob", idle(1)));
        check(elf.asked.stream().anyMatch(d -> is(d, "confirm") && prompt(d).contains("triggered ability")), "Farhaven Elf's \"you may\" still asks:" + elf.prompts());
    }

    static void stackPack() throws Exception {
        // six Zulaport Cutthroats die together: 36 triggers, many alike. Dark Ritual and a fifth Swamp: without anything to play you
        // aren't asked while they resolve, and this test saw no stack
        for (boolean packed : new boolean[] { false, true }) {
            JsonObject[] big = { null };
            Seat you = new Seat(1, d -> {
                JsonArray st = d.has("state") ? d.getAsJsonObject("state").getAsJsonArray("stack") : new JsonArray();
                if (big[0] == null || st.size() > big[0].getAsJsonObject("state").getAsJsonArray("stack").size()) big[0] = d.deepCopy();
                if (!packed || !is(d, "priority")) return null;
                JsonObject r = opt(d, "Cast Damnation") >= 0 && stackEmpty(d) ? pick(d, opt(d, "Cast Damnation")) : pick(d, 0);
                r.addProperty("packStack", true);
                return r;
            }, "Damnation");
            play(board(2, "p0hand=Damnation;Dark Ritual", "p0battlefield=" + many("Zulaport Cutthroat", 6) + ";" + many("Swamp", 5)), 90, new S("You", you), new S("Bob", idle(1)));
            JsonArray st = big[0].getAsJsonObject("state").getAsJsonArray("stack");
            int same = 0;
            for (JsonElement e : st) if (e.getAsJsonObject().has("same")) same++;
            System.out.println("  packed=" + packed + ": " + st.size() + " items, " + same + " short, " + st.toString().length() / 1000 + " KB");
            check(st.size() >= 30, "the triggers are on the stack: " + st.size());
            if (!packed) { check(same == 0, "a client that didn't ask gets the old format"); continue; }
            check(same >= 24, "identical triggers are sent short: " + same);
            JsonObject s2 = big[0].getAsJsonObject("state").deepCopy();
            StackPack.unpack(s2);
            for (JsonElement e : s2.getAsJsonArray("stack")) check(e.getAsJsonObject().has("text") && e.getAsJsonObject().has("source") && e.getAsJsonObject().has("id"), "each item can be put back in full");
        }
    }

    private static String sig(String prompt) {
        JsonObject q = new JsonObject();
        q.addProperty("prompt", prompt);
        return CycleRepeat.questionSig("confirm", q);
    }

    /** A143: an old page that takes over a seat never gets the short form, even for a question packed for the page before it. */
    static void packRejoin() throws Exception {
        int port;
        try (java.net.ServerSocket free = new java.net.ServerSocket(0)) { port = free.getLocalPort(); }
        WebSocketServer server = new WebSocketServer("127.0.0.1", port);
        Channel seat = server.seat(1, "You");
        server.start();
        WebSocketClientChannel page = null, old = null;
        try {
            String url = "ws://127.0.0.1:" + port + "/";
            page = new WebSocketClientChannel(url, 1);
            String token = ScriptPolicy.str(until(page, "welcome"), "token");
            seat.send(packedQuestion(1));
            check(!until(page, "decision").toString().contains("\"same\""), "a page that said nothing gets the stack in full");
            page.send(j("{'seq':1,'choose':[0],'smartStops':{'packStack':true}}"));
            check(LiveTests.heard(seat).has("choose"), "its answer arrives");
            seat.send(packedQuestion(2));
            check(until(page, "decision").toString().contains("\"same\":7"), "a page that asked for it gets the short form");
            page.abort();
            old = new WebSocketClientChannel(url, null, token);
            JsonObject welcome = until(old, "welcome"), again = until(old, "decision");
            check(welcome.has("rejoined") && !welcome.toString().contains("\"same\""), "the old page's welcome is in full: " + welcome);
            check(again.get("seq").getAsInt() == 2 && !again.toString().contains("\"same\"") && again.toString().split("Zulaport").length == 3, "and so is the open question: " + again);
            seat.send(packedQuestion(3));
            check(!until(old, "decision").toString().contains("\"same\""), "and everything after it");
        } finally {
            if (page != null) page.close();
            if (old != null) old.close();
            server.stop();
        }
    }

    private static JsonObject packedQuestion(int seq) {
        JsonObject d = j("{'type':'decision','kind':'priority','options':[{'id':0,'label':'Pass'}],'state':{'players':[],'stack':[{'id':7,'text':'Zulaport'},{'id':8,'text':'Zulaport'}]}}");
        d.addProperty("seq", seq);
        StackPack.pack(d.getAsJsonObject("state"));
        return d;
    }

    private static JsonObject until(Channel c, String type) {
        for (JsonObject m; (m = LiveTests.heard(c)) != null; ) if (type.equals(ScriptPolicy.str(m, "type"))) return m;
        throw new AssertionError("the connection ended before a " + type);
    }

    static void confirmText() throws Exception {
        // Dire Undercurrents: both optional triggers in the same words; what each does must tell them apart (B-65)
        Seat you = new Seat(1, null, "Baleful Strix");
        play(board(2, "p0hand=Baleful Strix", "p0battlefield=Dire Undercurrents;Underground Sea;Underground Sea"), 60, new S("You", you), new S("Bob", idle(1)));
        List<String> texts = new ArrayList<>();
        for (JsonObject d : you.asked) {
            System.out.println("  " + ScriptPolicy.str(d, "kind") + " abilityText=" + d.get("abilityText") + " prompt=" + prompt(d).replace("\n", " / "));
            if (is(d, "confirm") && prompt(d).contains("triggered ability")) texts.add(ScriptPolicy.str(d, "abilityText"));
            if (is(d, "mulligan") || prompt(d).contains("coin toss")) check(!d.has("abilityText"), "no ability text on " + ScriptPolicy.str(d, "kind"));
        }
        check(texts.size() == 2 && !texts.get(0).isEmpty() && !texts.get(0).equals(texts.get(1)), "each trigger says what it does: " + texts);
        check(texts.stream().anyMatch(t -> t.contains("draw a card")) && texts.stream().anyMatch(t -> t.contains("discard a card")), "drawing and discarding: " + texts);
    }

    // ------------------------------------------------------------------ section F

    static void smallWords() {
        // F-15: SacMessage, SacValid, Amount as in the scripts
        String[][] sac = {
            { null, "Creature", "1", "sacrifice a creature?" }, { null, "Artifact,Creature", "1", "sacrifice an artifact or creature?" },
            { null, "Land", "SacX", "sacrifice any number of lands?" }, { null, "Permanent.nonLand+!token", "1", "sacrifice a nonland nontoken permanent?" },
            { null, "Food", "2", "sacrifice 2 Foods?" }, { "other creature or artifact", "Artifact.Other,Creature.Other", "1", "sacrifice an other creature or artifact?" },
            { "any number of creatures and/or planeswalkers", "Creature.Other,Planeswalker", "DevourSacX", "sacrifice any number of creatures and/or planeswalkers?" },
            { "Zombies", "Zombie", "3", "sacrifice 3 Zombies?" }, { null, "Artifact.EnchantedBy", "1", "sacrifice a permanent?" },
            { null, "Creature.Other", "SacX", "sacrifice any number of other creatures?" },
        };
        for (String[] s : sac) same("sacrifice " + s[1], ChoiceWords.sacrifice("Card", s[0], s[1], s[2]), "Card: " + s[3]);
        // F-12
        String glory = "Tempting offer \u2014 Put a +1/+1 counter on each creature you control. Each opponent may put a +1/+1 counter on each creature they control. For each opponent who does, put a +1/+1 counter on each creature you control.";
        same("tempting offer", ChoiceWords.offered(glory, "Alice", "Do you want to put a +1/+1 counter on each creature you control? "),
                "Do you want to put a +1/+1 counter on each creature you control? (If you do, Alice gets it again too.)");
        check(ChoiceWords.offered("Each player may create a Treasure token.", "Alice", "Do you want to create a Treasure token?") == null, "no such word where the caster gets nothing more");
        // F-10: told, or not
        same("Feed the Machine", ChoiceWords.chose("Bob", "Feed the Machine", "Others", "target opponent chooses self or others."), "Feed the Machine: Bob chose \"Others\".");
        check(ChoiceWords.chose("Bob", "Prisoner's Dilemma", "Snitch", "Each opponent secretly chooses silence or snitch, then the choices are revealed.") == null, "a secret choice is never told");
        check(ChoiceWords.chose("Bob", "X", "Self", null) == null && ChoiceWords.chose("Bob", "X", "Self", "") == null, "nor one whose card isn't known");
        check(ChoiceWords.chose("Bob", "Torment of Hailfire", "You lose 3 life unless you discard a card.", "Repeat the following process X times.") == null, "nor a cost that may still not be paid");
        // F-18, F-29
        String vo = "Volcanic Offering - Select target nonbasic land the caster of this spell don't control";
        same("caster", ChoiceWords.caster(vo, "Alice", false), "Volcanic Offering - Select target nonbasic land Alice doesn't control");
        same("too few blockers", ChoiceWords.refusedBlock("Boggart Brute", 1, 2), "Boggart Brute needs 2 or more blockers, not 1");
        same("too many blockers", ChoiceWords.refusedBlock("Stalking Tiger", 2, 1), "Stalking Tiger can't be blocked by 2 creatures");
        // F-25, F-28, F-24
        same("attach", Decider.cleanText("Harold and Bob, First Numens - Select a card to attach to.", null), "Harold and Bob, First Numens: choose what it enchants or equips");
        String one = Decider.cleanText("Select order for simultaneous abilities (first = Resolve first)", null);
        same("reordering reads the same", Decider.cleanText("Reorder simultaneous abilities (first = Resolve first)", null), one);
        same("no empty first line", ScriptPolicy.str(Decider.question("choose", "\n\nChoose a face-down permanent you control to turn face up", new Decider.Options(), 0, 1), "prompt"), "Choose a face-down permanent you control to turn face up");
    }

    static void opponentChose() throws Exception {
        // Palantir of Orthanc asks an opponent; Forge's script doesn't announce the answer (F-10)
        Seat you = new Seat(1, null);
        play(board(2, "p0battlefield=Palant\u00edr of Orthanc;Island", "activephase=MAIN2"), 60, new S("You", you), new S("Bob", new Seat(1, d -> opt(d, "draw") >= 0 && !is(d, "priority") && !is(d, "mulligan") && !prompt(d).contains("play or draw") ? pick(d, opt(d, "draw")) : null)));
        check(you.told("Orthanc: Bob chose "), "you hear what Bob chose: " + you.kept.stream().map(m -> ScriptPolicy.str(m, "text")).toList());
        // Prisoner's Dilemma: chosen in secret; nothing may be told before Forge reveals all of them
        Seat s = new Seat(1, null, "Prisoner's Dilemma");
        play(board(3, "p0hand=Prisoner's Dilemma", "p0battlefield=" + many("Mountain", 5)), 60, new S("You", s), new S("Alice", idle(1)), new S("Bob", idle(1)));
        for (JsonObject m : s.kept) check(!ScriptPolicy.str(m, "text").contains(" chose \""), "a secret choice isn't told: " + m);
    }

    static void offers() throws Exception {
        // F-12: Tempt with Glory cast by Alice
        Seat you = new Seat(1, null);
        play(board(2, "activeplayer=p1", "p0battlefield=Grizzly Bears", "p1hand=Tempt with Glory", "p1battlefield=" + many("Plains", 6)), 60, new S("You", you), new S("Alice", new Seat(1, null, "Tempt with Glory")));
        check(you.q("Do you want to put a +1/+1 counter", "(If you do, Alice gets it again too.)") != null, "the offer says what Alice gets:" + you.prompts());
        // F-14: Intellectual Offering
        Seat io = new Seat(1, null, "Intellectual Offering");
        play(board(3, "p0hand=Intellectual Offering", "p0battlefield=" + many("Island", 5)), 60, new S("You", io), new S("Alice", idle(1)), new S("Bob", idle(1)));
        check(io.q("Choose an opponent to draw 3 cards with you") != null && io.q("Choose an opponent: your permanents and theirs untap") != null, "both choices say what for:" + io.prompts());
        // F-18: Volcanic Offering cast at you
        // (each target question starts with "Cancel": both must name a card)
        Function<JsonObject, JsonObject> aim = d -> !is(d, "target") ? null : opt(d, "Strip Mine") >= 0 ? pick(d, opt(d, "Strip Mine")) : opt(d, "Grizzly Bears") >= 0 ? pick(d, opt(d, "Grizzly Bears")) : null;
        Seat vo = new Seat(1, aim);
        play(board(2, "activeplayer=p1", "p0battlefield=Strip Mine;Grizzly Bears", "p1hand=Volcanic Offering", "p1battlefield=" + many("Mountain", 5)), 60, new S("You", vo), new S("Alice", new Seat(1, aim, "Volcanic Offering")));
        check(vo.q("nonbasic land Alice doesn't control") != null && vo.count("the caster of this spell") == 0, "the caster is named:" + vo.prompts());
        // F-15 and its opposite: an optional sacrifice of one named thing keeps its words
        Seat sac = new Seat(3, null);
        play(board(2, "activeplayer=p1", "p0battlefield=Yawgmoth Demon;Sol Ring;Island", "p1battlefield=Island"), 60, new S("You", sac), new S("Alice", idle(3)));
        check(sac.q("Yawgmoth Demon: sacrifice an artifact?") != null, "what is sacrificed:" + sac.prompts());
    }

    /** Runs body with the card's script read from engine/patches (the packed cards in a test run don't have it). */
    private static void withPatched(String file, String name, LiveTests.Test body) throws Exception {
        withScript(java.nio.file.Files.readAllLines(LiveTests.bridge.resolve("../engine/patches/forge-gui/res/cardsfolder/" + file)), name, body);
    }

    /** Runs the body with this script for the card of that name. */
    private static void withScript(List<String> script, String name, LiveTests.Test body) throws Exception {
        LiveGame.initForge();
        forge.card.CardRules rules = new forge.card.CardRules.Reader().readCard(script);
        java.lang.reflect.Field f = forge.item.PaperCard.class.getDeclaredField("rules");
        f.setAccessible(true);
        Map<forge.item.PaperCard, Object> was = new java.util.IdentityHashMap<>();
        for (forge.item.PaperCard c : forge.StaticData.instance().getCommonCards().getAllCards(name)) { was.put(c, f.get(c)); f.set(c, rules); }
        check(!was.isEmpty(), name + " is a known card");
        try {
            body.run();
        } finally {
            for (var e : was.entrySet()) f.set(e.getKey(), e.getValue());
        }
    }

    static void patchedScripts() throws Exception {
        LiveTests.decksDir();
        // F-13: Trade Secrets at you: two cards, then the question, twice yes, then no
        withPatched("t/trade_secrets.txt", "Trade Secrets", () -> {
            List<Integer> hand = new ArrayList<>();
            Seat you = new Seat(1, d -> {
                if (!prompt(d).contains("repeat")) return null;
                hand.add(player(d.getAsJsonObject("state"), "You").getAsJsonArray("hand").size());
                return pick(d, opt(d, hand.size() < 3 ? "Yes" : "No"));
            });
            play(board(2, "activeplayer=p1", "p0library=" + many("Island", 20), "p1library=" + many("Island", 30), "p1hand=Trade Secrets", "p1battlefield=Island;Island;Island"), 60,
                    new S("You", you), new S("Alice", new Seat(1, null, "Trade Secrets")));
            check(hand.equals(List.of(2, 4, 6)), "you decide after seeing each two cards: " + hand + you.prompts());
            check(you.count("How many times") == 0, "no number is asked first");
            // an AI holding it: not cast while you have cards to draw, cast when two cards run you out
            for (int cards : new int[] { 12, 2 }) {
                Seat s = new Seat(1, null);
                play(board(2, "activeplayer=p1", "p0library=" + many("Island", cards), "p1library=" + many("Island", 30), "p1hand=Trade Secrets", "p1battlefield=Island;Island;Island"), 60,
                        new S("You", s), new S("Alice", null));
                boolean cast = count(s.lastState, "Alice", "graveyard", "Trade Secrets") == 1;
                check(cast == (cards == 2), "the AI with your library at " + cards + ": cast " + cast);
            }
        });
        // F-19: Tempt with Immortality on the stack
        withPatched("t/tempt_with_immortality.txt", "Tempt with Immortality", () -> {
            StringBuilder stack = new StringBuilder();
            Seat you = new Seat(1, d -> { if (d.has("state")) stack.append(d.getAsJsonObject("state").get("stack")); return null; }, "Tempt with Immortality");
            play(board(2, "p0hand=Tempt with Immortality", "p0graveyard=Grizzly Bears;Hill Giant", "p1graveyard=Gray Ogre", "p0battlefield=" + many("Swamp", 5)), 60, new S("You", you), new S("Bob", idle(1)));
            check(stack.toString().contains("Tempting offer"), "the offer is on the stack with its text");
            check(!stack.toString().contains("up to zero") && !you.log.toString().contains("up to zero"), "nothing about zero cards");
            check(count(you.lastState, "You", "battlefield", "Grizzly Bears") + count(you.lastState, "You", "battlefield", "Hill Giant") >= 1, "and it still returns a creature");
        });
    }

    static void teamWords() throws Exception {
        Formats.Spec team = new Formats.Spec("constructed", "team", 0, "random", "random");
        // F-16: the toss winner chooses a team; F-29: a menace attacker and one blocker
        Function<JsonObject, JsonObject> us = d -> prompt(d).contains("Which team starts?") ? pick(d, opt(d, "You") >= 0 ? opt(d, "You") : 0) : null;
        boolean[] asked = { false }, four = { false };
        int[] n = { 0 };
        Function<JsonObject, JsonObject> all = d -> {
            if (prompt(d).contains("Which team starts?")) { asked[0] = true; check(d.getAsJsonArray("options").size() == 2, "two teams: " + labels(d)); return pick(d, 0); }
            if (prompt(d).contains("Who would you like to start")) four[0] = true;
            return is(d, "attack") ? matching(d, ".*Boggart Brute.*attacks You.*") : null;
        };
        Seat you = new Seat(1, d -> { JsonObject r = is(d, "attack") ? null : all.apply(d); return r != null ? r : is(d, "block") && n[0]++ == 0 ? matching(d, ".*blocks.*") : null; });
        String[] names = { "You", "Ally", "Rival1", "Rival2" };
        Seat[] seats = { you, new Seat(1, all), new Seat(1, all), new Seat(1, all) };
        List<LiveGame.Seat> ss = new ArrayList<>();
        for (int i = 0; i < 4; i++) ss.add(new LiveGame.Seat(names[i], i % 2 == 0 ? "mono-green.dck" : "mono-red.dck", LiveTests.connect(seats[i])));
        LiveGame.play(LiveTests.decksDir(), ss, 7, board(4, "activeplayer=p2", "p0battlefield=Grizzly Bears", "p2battlefield=Boggart Brute"), forge.game.GameType.Constructed, 2, 60, Shortcuts.Options.OFF, AiStyles.Setup.NONE, team);
        Thread.sleep(200);
        check(asked[0] && !four[0], "the toss asks for a team, not for one of four players");
        check(you.q("Boggart Brute needs 2 or more blockers, not 1") != null, "the refused block in plain words:" + you.prompts());
        // F-7: one attacker a combat (Silent Arbiter), and your ally's Juggernaut must be it: your Bears are refused with its name
        for (boolean arbiter : new boolean[] { true, false }) {
            List<String> mine = new ArrayList<>();
            Seat y = new Seat(1, d -> {
                if (!is(d, "attack")) return us.apply(d);
                mine.add(prompt(d));
                return mine.size() == 1 ? matching(d, ".*Grizzly Bears.*attacks Rival1.*") : pick(d);
            });
            Seat a = new Seat(1, d -> is(d, "attack") ? matching(d, ".*Juggernaut.*attacks Rival1.*") : us.apply(d));
            ss.clear();
            Seat[] s2 = { y, a, new Seat(1, us), new Seat(1, us) };
            for (int i = 0; i < 4; i++) ss.add(new LiveGame.Seat(names[i], i % 2 == 0 ? "mono-green.dck" : "mono-red.dck", LiveTests.connect(s2[i])));
            LiveGame.play(LiveTests.decksDir(), ss, 7, board(4, "p0battlefield=Grizzly Bears", "p1battlefield=Juggernaut", "p2battlefield=" + (arbiter ? "Silent Arbiter" : "Mountain")),
                    forge.game.GameType.Constructed, 1, 60, Shortcuts.Options.OFF, AiStyles.Setup.NONE, team);
            Thread.sleep(200);
            System.out.println("  your attack questions" + (arbiter ? " with Silent Arbiter" : "") + ": " + mine);
            if (!arbiter) { check(mine.size() == 1 && !mine.get(0).contains("Last try"), "no limit: both attack, asked once: " + mine); continue; }
            check(mine.size() == 2 && !mine.get(0).contains("Last try"), "refused once, then your 'no attack' is taken: " + mine);
            check(mine.get(1).contains("At most 1 creature can attack each combat (your team sent 2). Ally's Juggernaut must attack if able"), "the limit and your ally's creature are named: " + mine.get(1));
        }
    }
}
