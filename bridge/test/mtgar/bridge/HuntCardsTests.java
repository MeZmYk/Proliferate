package mtgar.bridge;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.zone.ZoneType;

/**
 * 0.3.3 hunt batches 1 and 2: engine patches, free casts, commanders that come back. Each entry of TESTS: name, "always" or "named" (runs only when named).
 *
 *   huntAllyWrath         batch 1 #13: a Team battle AI with Wrath of God doesn't wipe its ally's four Dreadmaws for three Bears; it
 *                         still wipes two big rival boards when its own team has nothing
 *   huntWipeNoTeams       the same AI without teams: wipes four Dreadmaws, keeps Wrath with its own four out against a Bear, still
 *                         wipes in a free-for-all; there "your team" is the AI alone and its cards are the same list in the same order
 *   huntAllyMassMove      the same for the ally's mass exile (Final Judgment) and mass bounce (Devastation Tide), and unchanged without teams
 *   huntDiscover          batch 2 #19: "Cast" on a discovered card that can't be cast (Counterspell, Thrill of Possibility with no
 *                         hand) puts it into your hand; a Lightning Bolt is cast as before, and "Hand" still works
 *   huntFreeCastCancel    batch 2 #20: Cancel while aiming a cascaded Lightning Bolt offers the cast again and says it goes to the
 *                         bottom of the library; Yes casts it, No loses it, always cancelling ends
 *   huntFreeCastOthers    the same for madness, suspend, rebound, a modal spell and a spell exiled afterwards (Torrential Gearhulk)
 *   huntFreeCastKicker    a cascaded or discovered Tear Asunder with only creatures to hit and the kicker declined: no "the cast was
 *                         taken back", what happens to the card is said, and the second try (kicked) works
 *   huntCommanderReturns  batch 2 #24: commanders that return by themselves or work from the graveyard are always your call
 *   huntCommanderStays    answering No keeps that way back working
 *   huntCommanderBoth     your own effect and an opponent's could both return it (Feign Death, undying, Grave Betrayal, Necroskitter): asked
 *   huntCommanderReminder reminder text about other creatures (Mikaeus, Rhys, Eirdu) is no way back; The Scarab God's own words are
 *   huntCommanderSaved    other cards that return your commander: Kaya's Ghostform (also from exile), Necrogen Communion, Oathkeeper (a
 *                         Samurai only), Saffi, Graceful Reprieve, Adarkar Valkyrie; and God-Eternal Oketra, Syrix
 *   huntDisturbAura       a card whose disturb side is an Aura (Dorothea) is offered from the graveyard and can be cast on a creature;
 *                         with no creature to enchant it isn't offered
 */
final class HuntCardsTests {
    private HuntCardsTests() {}

    static final String[][] TESTS = {
        { "huntAllyWrath", "always" },
        { "huntWipeNoTeams", "always" },
        { "huntDiscover", "always" },
        { "huntFreeCastCancel", "always" },
        { "huntFreeCastOthers", "always" },
        { "huntCommanderReturns", "always" },
        { "huntCommanderStays", "always" }, { "huntCommanderTaken", "always" }, { "huntCommanderBoth", "always" }, { "huntCommanderReminder", "always" }, { "huntCommanderSaved", "always" },
        { "huntDisturbAura", "always" },
        { "huntAllyMassMove", "always" },
        { "huntFreeCastKicker", "always" },
    };

    static void run(String name) throws Exception {
        switch (name) {
            case "huntAllyWrath" -> allyWrath();
            case "huntWipeNoTeams" -> wipeNoTeams();
            case "huntDiscover" -> discover();
            case "huntFreeCastCancel" -> freeCastCancel();
            case "huntFreeCastOthers" -> freeCastOthers();
            case "huntCommanderReturns" -> commanderReturns();
            case "huntCommanderStays" -> commanderStays();
            case "huntCommanderTaken" -> commanderTaken();
            case "huntCommanderBoth" -> commanderBoth();
            case "huntCommanderReminder" -> commanderReminder();
            case "huntCommanderSaved" -> commanderSaved();
            case "huntDisturbAura" -> disturbAura();
            case "huntAllyMassMove" -> allyMassMove();
            case "huntFreeCastKicker" -> freeCastKicker();
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }

    // ------------------------------------------------------------------ helpers

    private static final Formats.Spec TEAM = new Formats.Spec("constructed", "team", 0, "random", "random");

    /** A board: life 30, empty hands, eight Forests per library, p0's first main phase, each line replacing its default. */
    private static List<String> board(int players, String... lines) {
        List<String> b = new ArrayList<>(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true"));
        for (int i = 0; i < players; i++) {
            b.add("p" + i + "life=30");
            b.add("p" + i + "hand=");
            b.add("p" + i + "library=" + BoardsQaTests.many("Forest", 8));
        }
        for (String l : lines) { String k = l.substring(0, l.indexOf('=') + 1); b.removeIf(x -> x.startsWith(k)); b.add(l); }
        return b;
    }

    /** Play a board; a null seat is an AI. */
    private static JsonObject game(List<String> board, boolean commander, boolean team, int sec, ScriptPolicy... seats) throws Exception {
        String[] names = team ? new String[] { "You", "Ally", "Rival1", "Rival2" } : seats.length == 2 ? new String[] { "You", "Opponent" }
                : new String[] { "You", "Opponent", "Third", "Fourth" };
        List<LiveGame.Seat> ss = new ArrayList<>();
        for (int i = 0; i < seats.length; i++) {
            if (seats[i] instanceof MechanicsQaTests.Recorder r) r.tossYouStart = i == 0;
            Channel ch = seats[i] == null ? null : LiveTests.connect(seats[i]);
            if (seats[i] instanceof BoardsQaTests.Bot b) b.server = ch;
            if (commander) ss.add(new LiveGame.Seat(names[i], i % 2 == 0 ? LiveTests.MUTANT_MENACE : LiveTests.FANTASTIC_FOUR, ch));
            else {
                String deck = i % 2 == 0 ? "mono-green.dck" : "mono-red.dck";
                forge.deck.Deck d = forge.deck.io.DeckSerializer.fromFile(LiveGame.deckFile(LiveTests.decksDir(), deck));
                ss.add(new LiveGame.Seat(names[i], d.getName(), ch, d));
            }
        }
        forge.game.GameType type = commander ? forge.game.GameType.Commander : forge.game.GameType.Constructed;
        // LiveGame's own limit (sec) can't end a game whose test client died (the waiting seat holds the lock it needs), so the
        // whole game gets a hard limit here: the test fails instead of holding the queue forever
        java.util.concurrent.CompletableFuture<JsonObject> done = new java.util.concurrent.CompletableFuture<>();
        Thread t = new Thread(() -> {
            try {
                done.complete(team ? LiveGame.play(".", ss, 7, board, type, 0, sec, Shortcuts.Options.OFF, AiStyles.Setup.NONE, TEAM)
                        : LiveGame.play(LiveTests.decksDir(), ss, 42, board, type, 0, sec));
            } catch (Throwable e) {
                done.completeExceptionally(e);
            }
        }, "hunt-game");
        t.setDaemon(true);
        t.start();
        JsonObject r;
        try { r = done.get(sec + 75, java.util.concurrent.TimeUnit.SECONDS); }
        catch (java.util.concurrent.TimeoutException e) { throw new AssertionError("the game hung (a test client died?)"); }
        Thread.sleep(300);
        LiveTests.check(!(r.has("timedOut") && !r.get("timedOut").isJsonNull() && r.get("timedOut").getAsBoolean()), "the game didn't hang");
        return r;
    }

    /** A brain that concedes when it throws: an exception would kill the client thread and leave the game (and the test queue) waiting forever. */
    private static java.util.function.Function<JsonObject, JsonObject> safe(java.util.function.Function<JsonObject, JsonObject> brain) {
        return d -> {
            try { return brain.apply(d); }
            catch (RuntimeException e) { System.out.println("  the test's bot failed: " + e); return BoardsQaTests.concede(); }
        };
    }

    /** What this seat saw last before it left the game (a player who concedes takes their cards along). */
    private static int count(ScriptPolicy p, String who, String zone, String card) {
        return BoardsQaTests.count(MechanicsQaTests.lastLive(p).getAsJsonObject("state"), who, zone, card);
    }

    /** The yes/no questions whose prompt or offer contains text. */
    private static List<JsonObject> confirms(ScriptPolicy p, String text) {
        List<JsonObject> out = new ArrayList<>();
        for (JsonObject d : MechanicsQaTests.qs(p))
            if ("confirm".equals(ScriptPolicy.str(d, "kind")) && (ScriptPolicy.str(d, "prompt") + (d.has("offer") ? d.get("offer") : "")).contains(text)) out.add(d);
        return out;
    }

    // ------------------------------------------------------------------ batch 1 #13: the AI ally's board wipe

    /** Passes everything until turn `until`, then concedes; seen = the state at the last question before that. */
    private static class Watcher extends BoardsQaTests.Bot {
        volatile JsonObject seen;
        volatile String wrong, compared;

        Watcher(int until) {
            super(d -> d.has("state") && BoardsQaTests.turn(d) >= until ? BoardsQaTests.concede() : null);
        }

        @Override
        public synchronized JsonObject onMessage(JsonObject msg) {
            if ("decision".equals(ScriptPolicy.str(msg, "type")) && msg.has("state")) {
                seen = msg.getAsJsonObject("state");
                try { if (compared == null && "priority".equals(ScriptPolicy.str(msg, "kind"))) compareTeams(); }
                catch (RuntimeException e) { wrong = String.valueOf(e); }
            }
            return super.onMessage(msg);
        }

        /** The two lists doMassRemovalLogic could count: a player's own permanents, and those of getYourTeam(). */
        private void compareTeams() {
            Decider d = Decider.forChannel(server);
            Game g = d == null ? null : d.game();
            if (g == null) return;
            StringBuilder b = new StringBuilder();
            for (Player p : g.getPlayers()) {
                List<Card> own = new ArrayList<>(), team = new ArrayList<>();
                for (Card k : p.getCardsIn(ZoneType.Battlefield)) own.add(k);
                for (Card k : p.getYourTeam().getCardsIn(ZoneType.Battlefield)) team.add(k);
                b.append(p.getName()).append(": ").append(own.size()).append("/").append(team.size()).append(" ");
                if (p.getYourTeam().size() != 1 || !own.equals(team)) wrong = p.getName() + ": " + own + " / " + team;
            }
            compared = b.toString();
        }

        boolean used(String who, String card) { return BoardsQaTests.count(seen, who, "graveyard", card) > 0; }
        boolean wrathCast(String who) { return BoardsQaTests.count(seen, who, "graveyard", "Wrath of God") > 0; }
        int dreadmaws(String who) { return BoardsQaTests.count(seen, who, "battlefield", "Colossal Dreadmaw"); }
    }

    private static final String WRATH = "p1hand=Wrath of God", PLAINS = BoardsQaTests.many("Plains", 4);

    private static String maws(int n) { return BoardsQaTests.many("Colossal Dreadmaw", n); }

    private static void allyWrath() throws Exception {
        Watcher you = new Watcher(6);
        game(board(4, "p0battlefield=" + maws(4), WRATH, "p1battlefield=" + PLAINS, "p2battlefield=Grizzly Bears;Grizzly Bears", "p3battlefield=Grizzly Bears"),
                false, true, 90, you, null, null, null);
        System.out.println("  ally with Wrath: your Dreadmaws " + you.dreadmaws("You") + ", cast " + you.wrathCast("Ally") + ", lists " + you.compared);
        LiveTests.check(!you.wrathCast("Ally") && you.dreadmaws("You") == 4, "the ally keeps Wrath of God while you have four Dreadmaws: left " + you.dreadmaws("You"));
        LiveTests.check(you.wrong != null, "with teams the ally's list has your creatures too: " + you.compared);
        // the opposite: nothing on your side, two big rival boards
        Watcher you2 = new Watcher(6);
        game(board(4, "p0battlefield=Forest", WRATH, "p1battlefield=" + PLAINS, "p2battlefield=" + maws(3), "p3battlefield=" + maws(3)), false, true, 90, you2, null, null, null);
        LiveTests.check(you2.wrathCast("Ally"), "the ally still wipes the rivals' six Dreadmaws when your team has no creatures");
    }

    private static void allyMassMove() throws Exception {
        List<String> bad = new ArrayList<>();
        for (String[] c : new String[][] { { "Final Judgment", "Plains", "6" }, { "Devastation Tide", "Island", "5" } }) {
            String hand = "p1hand=" + c[0], lands = BoardsQaTests.many(c[1], Integer.parseInt(c[2]));
            Watcher keep = new Watcher(10);   // the AI also rolls a die (80%) each time: several turns
            game(board(4, "p0battlefield=" + maws(4), hand, "p1battlefield=" + lands, "p2battlefield=Grizzly Bears;Grizzly Bears", "p3battlefield=Grizzly Bears"),
                    false, true, 90, keep, null, null, null);
            if (keep.used("Ally", c[0]) || keep.dreadmaws("You") != 4) bad.add("the ally used " + c[0] + " on your four Dreadmaws (left " + keep.dreadmaws("You") + ")");
            Watcher wipe = new Watcher(10);
            game(board(4, "p0battlefield=Forest", hand, "p1battlefield=" + lands, "p2battlefield=" + maws(3), "p3battlefield=" + maws(3)), false, true, 90, wipe, null, null, null);
            if (!wipe.used("Ally", c[0])) bad.add("the ally no longer uses " + c[0] + " on six rival Dreadmaws");
            // without teams: used on your board, kept with its own board out, used in a free-for-all
            Watcher one = new Watcher(8), own = new Watcher(3), ffa = new Watcher(10);
            game(board(2, "activeplayer=p1", "p0battlefield=" + maws(4), hand, "p1battlefield=" + lands), false, false, 60, one, null);
            if (!one.used("Opponent", c[0])) bad.add("1v1: " + c[0] + " isn't used on four Dreadmaws");
            game(board(2, "activeplayer=p1", "p0battlefield=Grizzly Bears", hand, "p1battlefield=" + lands + ";" + maws(4)), false, false, 60, own, null);
            if (own.used("Opponent", c[0])) bad.add("1v1: " + c[0] + " is used on the AI's own four Dreadmaws");
            game(board(4, "activeplayer=p1", "p0battlefield=" + maws(4), hand, "p1battlefield=" + lands, "p2battlefield=" + maws(2), "p3battlefield=" + maws(2)), false, false, 90, ffa, null, null, null);
            if (!ffa.used("Opponent", c[0])) bad.add("free-for-all: " + c[0] + " isn't used on three boards");
            for (Watcher w : new Watcher[] { one, own, ffa }) if (w.compared == null || w.wrong != null) bad.add("without teams the lists differ: " + w.compared + " " + w.wrong);
            System.out.println("  " + c[0] + ": your board kept " + (keep.dreadmaws("You") == 4) + ", rivals " + wipe.used("Ally", c[0]) + ", 1v1 " + one.used("Opponent", c[0]) + "/" + own.used("Opponent", c[0]) + ", free-for-all " + ffa.used("Opponent", c[0]));
        }
        LiveTests.check(bad.isEmpty(), String.join("; ", bad));
    }

    private static void wipeNoTeams() throws Exception {
        // 1. four Dreadmaws against the AI's empty board: wiped
        Watcher a = new Watcher(4);
        game(board(2, "activeplayer=p1", "p0battlefield=" + maws(4), WRATH, "p1battlefield=" + PLAINS), false, false, 60, a, null);
        LiveTests.check(a.wrathCast("Opponent") && a.dreadmaws("You") == 0, "1v1: the AI wipes your four Dreadmaws");
        // 2. the AI has the four Dreadmaws, you a Grizzly Bears: kept
        Watcher b = new Watcher(3);
        game(board(2, "activeplayer=p1", "p0battlefield=Grizzly Bears", WRATH, "p1battlefield=" + PLAINS + ";" + maws(4)), false, false, 60, b, null);
        LiveTests.check(!b.wrathCast("Opponent") && b.dreadmaws("Opponent") == 4, "1v1: the AI doesn't wipe its own four Dreadmaws for one Bear");
        // 3. free-for-all, four players, as in huntAllyWrath but without teams: wiped
        Watcher c = new Watcher(6);
        game(board(4, "activeplayer=p1", "p0battlefield=" + maws(4), WRATH, "p1battlefield=" + PLAINS, "p2battlefield=" + maws(2), "p3battlefield=" + maws(2)),
                false, false, 90, c, null, null, null);
        LiveTests.check(c.wrathCast("Opponent"), "free-for-all: the AI still wipes the three other boards");
        for (Watcher w : new Watcher[] { a, b, c }) {
            System.out.println("  own / team cards without teams: " + w.compared);
            LiveTests.check(w.compared != null && w.wrong == null, "without teams the AI's list is its own cards, the same in the same order: " + w.compared + " " + w.wrong);
        }
    }

    // ------------------------------------------------------------------ batch 2 #19: discover

    private static MechanicsQaTests.Recorder appraiser(String found, String hand, String answer, String... then) throws Exception {
        List<String> in = new ArrayList<>(List.of("{'kind':'priority','pick':'Cast Geological'}", "{'kind':'confirm','pick':'" + answer + "'}"));
        in.addAll(List.of(then));
        in.add("{'concede':true,'if':{'turn':3}}");
        MechanicsQaTests.Recorder you = Reliability033Tests.seat(null, in.toArray(new String[0]));
        game(board(2, "p0hand=Geological Appraiser" + hand, "p0battlefield=" + BoardsQaTests.many("Mountain", 4), "p0library=Forest;" + found + ";Island;Swamp;Plains;Plains;Plains"),
                false, false, 60, you, MechanicsQaTests.rec());
        if (you.intentsLeft() > 1) MechanicsQaTests.dump("You", you);
        List<String> asked = new ArrayList<>();
        for (JsonObject d : MechanicsQaTests.qs(you)) asked.add(ScriptPolicy.str(d, "kind"));
        System.out.println("  " + found + " / " + answer + ": hand " + count(you, "You", "hand", found) + ", exile " + count(you, "You", "exile", found)
                + ", graveyard " + count(you, "You", "graveyard", found) + ", questions " + asked);
        return you;
    }

    private static void discover() throws Exception {
        MechanicsQaTests.Recorder no = appraiser("Counterspell", "", "Cast");
        LiveTests.check(count(no, "You", "hand", "Counterspell") == 1 && count(no, "You", "exile", "Counterspell") == 0, "Counterspell with an empty stack goes to your hand");
        MechanicsQaTests.Recorder cost = appraiser("Thrill of Possibility", "", "Cast");
        LiveTests.check(count(cost, "You", "hand", "Thrill of Possibility") == 1, "Thrill of Possibility with nothing to discard goes to your hand");
        MechanicsQaTests.Recorder bolt = appraiser("Lightning Bolt", "", "Cast", "{'kind':'target','pick':'Opponent'}");
        LiveTests.check(count(bolt, "You", "graveyard", "Lightning Bolt") == 1 && count(bolt, "You", "hand", "Lightning Bolt") == 0
                && LiveTests.life(MechanicsQaTests.lastLive(bolt), "Opponent") == 27, "a Lightning Bolt is cast as before (30 to 27)");
        MechanicsQaTests.Recorder hand = appraiser("Lightning Bolt", "", "Hand");
        LiveTests.check(count(hand, "You", "hand", "Lightning Bolt") == 1 && LiveTests.life(MechanicsQaTests.lastLive(hand), "Opponent") == 30, "\"Hand\" still puts it into your hand");
        // a permanent spell (no target, no cost): cast, on the battlefield, not in hand
        MechanicsQaTests.Recorder bears = appraiser("Grizzly Bears", "", "Cast");
        LiveTests.check(count(bears, "You", "battlefield", "Grizzly Bears") == 1 && count(bears, "You", "hand", "Grizzly Bears") == 0, "Grizzly Bears is cast as before");
    }

    // ------------------------------------------------------------------ batch 2 #20: Cancel on a free cast

    /** The question asked after a free cast was cancelled. */
    private static List<JsonObject> again(ScriptPolicy p) {
        List<JsonObject> out = new ArrayList<>();
        for (JsonObject d : MechanicsQaTests.qs(p)) if (d.has("offer") && d.getAsJsonObject("offer").has("again")) out.add(d);
        return out;
    }

    private static String ifNot(JsonObject d) { return ScriptPolicy.str(d.getAsJsonObject("offer"), "ifNot"); }

    private static MechanicsQaTests.Recorder free(List<String> board, int until, String... intents) throws Exception {
        List<String> in = new ArrayList<>(List.of(intents));
        in.add("{'concede':true,'if':{'turn':" + until + "}}");
        MechanicsQaTests.Recorder you = Reliability033Tests.seat(null, in.toArray(new String[0]));
        game(board, false, false, 90, you, MechanicsQaTests.rec());
        if (you.intentsLeft() > 1 || again(you).isEmpty()) MechanicsQaTests.dump("You", you);
        MechanicsQaTests.board(MechanicsQaTests.lastLive(you));
        for (JsonObject d : again(you)) System.out.println("  again: " + ScriptPolicy.str(d, "prompt") + " | " + d.get("offer"));
        return you;
    }

    private static final String TARGET = "{'kind':'target','pick':'Opponent'}", CANCEL = "{'kind':'target','pick':'Cancel'}",
            YES = "{'kind':'confirm','pick':'Yes'}", NO = "{'kind':'confirm','pick':'No'}";

    private static List<String> cascade(String found) {
        return board(2, "p0hand=Bloodbraid Elf", "p0battlefield=Mountain;Mountain;Forest;Forest", "p0library=Forest;Forest;" + found + ";Mountain;Mountain;Mountain;Mountain;Mountain");
    }

    private static int life(ScriptPolicy p) { return LiveTests.life(MechanicsQaTests.lastLive(p), "Opponent"); }

    private static void freeCastCancel() throws Exception {
        String elf = "{'kind':'priority','pick':'Cast Bloodbraid Elf'}";
        // Cancel, then cast it after all
        MechanicsQaTests.Recorder yes = free(cascade("Lightning Bolt"), 3, elf, YES, CANCEL, YES, TARGET);
        LiveTests.check(again(yes).size() == 1, "Cancel at the target offers the cast again, once: " + again(yes).size());
        JsonObject q = again(yes).get(0);
        LiveTests.check(ifNot(q).contains("bottom of your library") && q.has("important") && "Lightning Bolt".equals(ScriptPolicy.str(q.getAsJsonObject("card"), "name")),
                "it shows the card, is never answered for you and says where it goes: " + ifNot(q));
        LiveTests.check(life(yes) == 27 && count(yes, "You", "graveyard", "Lightning Bolt") == 1, "and the second try deals 3: " + life(yes));
        // Cancel, then No: as today, to the bottom of the library
        MechanicsQaTests.Recorder no = free(cascade("Lightning Bolt"), 3, elf, YES, CANCEL, NO);
        LiveTests.check(again(no).size() == 1 && life(no) == 30 && count(no, "You", "graveyard", "Lightning Bolt") == 0 && count(no, "You", "exile", "Lightning Bolt") == 0
                && count(no, "You", "hand", "Lightning Bolt") == 0, "No: it is gone to the library, asked once");
        // a normal cast and a declined offer ask nothing more
        MechanicsQaTests.Recorder plain = Reliability033Tests.seat(null, elf, YES, TARGET, "{'concede':true,'if':{'turn':3}}");
        game(cascade("Lightning Bolt"), false, false, 60, plain, MechanicsQaTests.rec());
        LiveTests.check(again(plain).isEmpty() && life(plain) == 27, "a cast that works asks nothing more");
        MechanicsQaTests.Recorder never = Reliability033Tests.seat(null, elf, NO, "{'concede':true,'if':{'turn':3}}");
        game(cascade("Lightning Bolt"), false, false, 60, never, MechanicsQaTests.rec());
        LiveTests.check(again(never).isEmpty() && life(never) == 30, "neither does declining it");
        // nothing to aim at: nothing was asked, so nothing is offered again
        MechanicsQaTests.Recorder counter = Reliability033Tests.seat(null, elf, YES, "{'concede':true,'if':{'turn':3}}");
        game(cascade("Naturalize"), false, false, 60, counter, MechanicsQaTests.rec());
        LiveTests.check(again(counter).isEmpty(), "a spell without any target isn't offered again and again");
        // always Yes, always Cancel: it ends
        int[] n = { 0 };
        BoardsQaTests.Bot loop = new BoardsQaTests.Bot(safe(d -> {
            if (!d.has("state") || ScriptPolicy.str(d, "prompt").contains("coin toss")) return null;
            if (BoardsQaTests.turn(d) > 1) return BoardsQaTests.concede();
            if (BoardsQaTests.is(d, "priority")) { int o = BoardsQaTests.opt(d, "Cast Bloodbraid Elf"); return o < 0 ? null : BoardsQaTests.pick(d, o); }
            if (BoardsQaTests.is(d, "target")) { n[0]++; return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Cancel")); }
            return BoardsQaTests.is(d, "confirm") ? BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Yes")) : null;
        }));
        game(cascade("Lightning Bolt"), false, false, 60, loop, MechanicsQaTests.rec());
        System.out.println("  always cancelling: " + n[0] + " target questions");
        LiveTests.check(n[0] > 1 && n[0] <= 10, "always cancelling and saying Yes ends: " + n[0]);
    }

    private static void freeCastOthers() throws Exception {
        String voice = "{'kind':'priority','pick':'Cast Tormenting Voice'}", temper = "{'pick':'Fiery Temper'}";
        List<String> mad = board(2, "p0hand=Tormenting Voice;Fiery Temper", "p0battlefield=" + BoardsQaTests.many("Mountain", 3));
        MechanicsQaTests.Recorder m = free(mad, 3, voice, temper, YES, CANCEL, YES, TARGET);
        LiveTests.check(again(m).size() == 1 && ifNot(again(m).get(0)).contains("your graveyard"), "madness: offered again, else your graveyard");
        LiveTests.check(life(m) == 27, "madness: paid and cast on the second try: " + life(m));
        // Cancel at the payment is the same loss
        MechanicsQaTests.Recorder pay = free(mad, 3, voice, "{'kind':'payMana','pick':'Auto'}", temper, YES, TARGET, "{'kind':'payMana','pick':'Cancel'}", YES, TARGET);
        LiveTests.check(again(pay).size() == 1 && life(pay) == 27, "madness: Cancel at the payment offers it again too: " + life(pay));
        MechanicsQaTests.Recorder sus = free(board(2, "p0hand=Rift Bolt", "p0battlefield=Mountain"), 5, "{'kind':'priority','pick':'Suspend'}", YES, CANCEL, YES, TARGET);
        LiveTests.check(again(sus).size() == 1 && ifNot(again(sus).get(0)).contains("stays in exile") && life(sus) == 27, "suspend: offered again, else it stays in exile: " + life(sus));
        MechanicsQaTests.Recorder reb = free(board(2, "p0hand=Staggershock", "p0battlefield=" + BoardsQaTests.many("Mountain", 3)), 5,
                "{'kind':'priority','pick':'Cast Staggershock'}", TARGET, "{'kind':'confirm','pick':'Yes','if':{'turn':3}}", CANCEL, YES, TARGET);   // 0.3.3 (CA-13): rebound asks once, the offer itself
        LiveTests.check(again(reb).size() == 1 && ifNot(again(reb).get(0)).contains("stays in exile") && life(reb) == 26, "rebound: offered again, else it stays in exile: " + life(reb));
        // a modal spell: the mode is asked afresh
        MechanicsQaTests.Recorder charm = free(cascade("Boros Charm"), 3, "{'kind':'priority','pick':'Cast Bloodbraid Elf'}", YES,
                "{'pick':'4 damage'}", CANCEL, YES, "{'pick':'4 damage'}", TARGET);
        LiveTests.check(again(charm).size() == 1 && life(charm) == 26, "Boros Charm: mode and target asked again: " + life(charm));
        // "if that spell would be put into your graveyard, exile it instead" still holds for the second try
        List<String> hulk = board(2, "p0hand=Torrential Gearhulk", "p0battlefield=" + BoardsQaTests.many("Island", 6), "p0graveyard=Lightning Bolt");
        String castHulk = "{'kind':'priority','pick':'Cast Torrential Gearhulk'}";   // its only target is picked for you
        MechanicsQaTests.Recorder gear = free(hulk, 3, castHulk, YES, CANCEL, YES, TARGET);
        LiveTests.check(again(gear).size() == 1 && ifNot(again(gear).get(0)).contains("stays in your graveyard") && life(gear) == 27, "Torrential Gearhulk: offered again: " + life(gear));
        LiveTests.check(count(gear, "You", "exile", "Lightning Bolt") == 1 && count(gear, "You", "graveyard", "Lightning Bolt") == 0, "and the Bolt is exiled after the second try");
        MechanicsQaTests.Recorder gearNo = free(hulk, 3, castHulk, YES, CANCEL, NO);
        LiveTests.check(count(gearNo, "You", "graveyard", "Lightning Bolt") == 1 && life(gearNo) == 30, "No: the Bolt stays in the graveyard");
    }

    /** The notice about Tear Asunder having nothing to target, or "". */
    private static String nothing(ScriptPolicy p) {
        String out = "";
        for (JsonObject m : p.received()) if ("notice".equals(ScriptPolicy.str(m, "type")) && ScriptPolicy.str(m, "text").contains("nothing to target")) out = ScriptPolicy.str(m, "text");
        return out;
    }

    private static void freeCastKicker() throws Exception {
        String elf = "{'kind':'priority','pick':'Cast Bloodbraid Elf'}", plain = "{'kind':'choose','pick':[]}", kick = "{'kind':'choose','pick':['Kicker']}";
        List<String> cas = board(2, "p0hand=Bloodbraid Elf", "p0battlefield=Mountain;Mountain;Forest;Forest;Swamp;Swamp", "p1battlefield=Hill Giant",
                "p0library=Forest;Tear Asunder;Mountain;Mountain;Mountain;Mountain;Mountain");
        List<String> payElf = List.of("{'kind':'payMana','pick':'Mountain'}", "{'kind':'payMana','pick':'Mountain'}", "{'kind':'payMana','pick':'Forest'}", "{'kind':'payMana','pick':'Forest'}");
        List<String> in = new ArrayList<>(List.of(elf));
        in.addAll(payElf);
        in.addAll(List.of(YES, plain, YES, kick, "{'kind':'target','pick':'Hill Giant'}"));
        MechanicsQaTests.Recorder k = free(cas, 3, in.toArray(new String[0]));
        System.out.println("  notice: " + nothing(k));
        LiveTests.check(!nothing(k).isEmpty() && !nothing(k).contains("taken back"), "the notice doesn't claim the cast was taken back: " + nothing(k));
        LiveTests.check(again(k).size() == 1 && count(k, "Opponent", "exile", "Hill Giant") == 1, "offered again, and kicked it exiles Hill Giant");
        in = new ArrayList<>(List.of(elf));
        in.addAll(payElf);
        in.addAll(List.of(YES, plain, NO));
        MechanicsQaTests.Recorder n = free(cas, 3, in.toArray(new String[0]));
        LiveTests.check(again(n).size() == 1 && ifNot(again(n).get(0)).contains("bottom of your library") && count(n, "You", "exile", "Tear Asunder") == 0
                && count(n, "You", "hand", "Tear Asunder") == 0, "No: to the bottom of the library, as said");
        // no mana for the kicker is still asked by Forge; discover: your hand
        MechanicsQaTests.Recorder d = free(board(2, "p0hand=Geological Appraiser", "p0battlefield=" + BoardsQaTests.many("Mountain", 4) + ";Swamp;Swamp", "p1battlefield=Hill Giant",
                "p0library=Forest;Tear Asunder;Island;Swamp;Plains;Plains"), 3, "{'kind':'priority','pick':'Cast Geological'}", "{'kind':'payMana','pick':'Mountain'}", "{'kind':'payMana','pick':'Mountain'}",
                "{'kind':'payMana','pick':'Mountain'}", "{'kind':'payMana','pick':'Mountain'}", "{'kind':'confirm','pick':'Cast'}", plain, NO);
        LiveTests.check(again(d).size() == 1 && ifNot(again(d).get(0)).contains("your hand") && count(d, "You", "hand", "Tear Asunder") == 1 && !nothing(d).contains("taken back"),
                "discover: to your hand, as said: " + nothing(d));
        // cast from your hand the notice is as before, and true: the cast is taken back
        MechanicsQaTests.Recorder h = Reliability033Tests.seat(null, "{'kind':'priority','pick':'Cast Tear Asunder'}", plain, "{'concede':true,'if':{'turn':3}}");
        game(board(2, "p0hand=Tear Asunder", "p0battlefield=Forest;Forest;Swamp;Swamp", "p1battlefield=Hill Giant"), false, false, 60, h, MechanicsQaTests.rec());
        LiveTests.check(nothing(h).contains("the cast was taken back") && count(h, "You", "hand", "Tear Asunder") == 1, "from your hand: taken back, still in hand: " + nothing(h));
    }

    // ------------------------------------------------------------------ batch 2 #24: commanders that come back

    /** Your commander is hit by the opponent's removal on their turn; the answer to "into the command zone?" is Yes or No. */
    private static MechanicsQaTests.Recorder dies(String commander, String removal, boolean home, int until, String... lines) throws Exception {
        List<String> l = new ArrayList<>(List.of("activeplayer=p1", "p0battlefield=" + commander + "|IsCommander;Grizzly Bears;Swamp;Swamp;Forest;Forest;Island;Plains;Mountain",
                "p1hand=" + removal, "p1battlefield=Swamp;Swamp;Swamp;Mountain;Mountain"));
        l.addAll(List.of(lines));
        String name = commander.replaceAll("[|'].*", "");   // up to an apostrophe: the intents are written with single quotes
        List<String> in = new ArrayList<>();
        if (!home && commander.startsWith("Squee, Goblin")) in.add(YES);   // the upkeep trigger; "into your hand" is asked with the same words, so No
        in.add("{'concede':true,'if':{'turn':" + until + "}}");
        MechanicsQaTests.Recorder you = Reliability033Tests.seat(null, in.toArray(new String[0]));
        if (!home) you.noTo = "into the command zone";
        List<String> b = board(2, l.toArray(new String[0]));
        game(b, true, false, 60, you, MechanicsQaTests.rec("{'kind':'priority','pick':'Cast " + removal + "'}", "{'kind':'target','pick':'" + name + "'}"));
        LiveTests.check(home || you.saidNo > 0, commander + ": asked, and answered No");
        return you;
    }

    /** Null = asked and never answered for you; else what was wrong. */
    private static String asked(ScriptPolicy you, String words) {
        JsonObject d = Reliability033Tests.decisionWith(you, "into the command zone");
        String no = d == null ? "" : ScriptPolicy.str(d, "ifNot");
        System.out.println("    important=" + (d != null && d.has("important")) + " ifNot=" + no);
        return d == null ? "not asked" : !d.has("important") ? "not marked important (" + no + ")" : words != null && !no.contains(words) ? "says: " + no : null;
    }

    private static void commanderReturns() throws Exception {
        String[][] cases = {
            { "Marchesa, the Black Rose|Counters:P1P1=1", "Murder", "comes back to the battlefield" },
            { "Marchesa, the Black Rose|Counters:P1P1=1", "Flame Slash", "comes back to the battlefield" },   // dies to damage: the trigger is already waiting elsewhere
            { "Squee, Goblin Nabob", "Murder", "your hand" },
            { "Squee, the Immortal", "Murder", "cast it from there" },
            { "Hogaak, Arisen Necropolis", "Murder", "cast it from there" },
            { "Brokkos, Apex of Forever", "Murder", "cast it from there" },
            { "Jarad, Golgari Lich Lord", "Murder", "your hand" },
            { "Dorothea, Vengeful Victim", "Murder", "disturb" },
            { "Hellcat, Undying Vigilante", "Murder", "comes back to the battlefield" },
            { "Akuta, Born of Ash", "Murder", null },        // black: Murder can kill it, Doom Blade could not
            { "Slimefoot and Squee", "Murder", "battlefield" },
            { "Rona, Sheoldred's Faithful", "Murder", "cast it from there" },
        };
        List<String> bad = new ArrayList<>();
        for (String[] c : cases) {
            System.out.println("  " + c[0] + " / " + c[1]);
            MechanicsQaTests.Recorder you = dies(c[0], c[1], true, 2);
            String wrong = asked(you, c[2]);
            String name = c[0].replaceAll("\\|.*", "");
            if (wrong == null && count(you, "You", "command", name) != 1) wrong = "Yes didn't put it into the command zone";   // the other choice stays open
            if (wrong != null) bad.add(name + " (" + c[1] + "): " + wrong);
        }
        // no way back: the question is answered by the setting as before
        for (String plain : new String[] { "Isamaru, Hound of Konda", "Marchesa, the Black Rose", "Lathril, Blade of the Elves" }) {
            System.out.println("  no way back: " + plain);
            JsonObject d = Reliability033Tests.decisionWith(dies(plain, "Murder", true, 2), "into the command zone");
            if (d == null || d.has("important")) bad.add(plain + " has no way back but is marked: " + (d == null ? "not asked" : ScriptPolicy.str(d, "ifNot")));
        }
        LiveTests.check(bad.isEmpty(), String.join("; ", bad));
    }

    private static void commanderStays() throws Exception {
        List<String> bad = new ArrayList<>();
        MechanicsQaTests.Recorder m = dies("Marchesa, the Black Rose|Counters:P1P1=1", "Murder", false, 2);
        if (count(m, "You", "battlefield", "Marchesa, the Black Rose") != 1) bad.add("Marchesa isn't back on the battlefield at the end step");
        MechanicsQaTests.Recorder s = dies("Squee, Goblin Nabob", "Murder", false, 4);
        if (count(s, "You", "hand", "Squee, Goblin Nabob") != 1) bad.add("Squee, Goblin Nabob isn't in hand after your upkeep");
        // offered from the graveyard on your turn
        for (String[] c : new String[][] { { "Squee, the Immortal", "Squee" }, { "Hogaak, Arisen Necropolis", "Hogaak" }, { "Brokkos, Apex of Forever", "Brokkos" },
                { "Jarad, Golgari Lich Lord", "Return" }, { "Dorothea, Vengeful Victim", "Dorothea" } }) {
            MechanicsQaTests.Recorder y = dies(c[0], "Murder", false, 4);
            boolean offered = false;
            for (JsonObject d : y.received()) {
                if (!"priority".equals(ScriptPolicy.str(d, "kind")) || BoardsQaTests.turn(d) != 2 || BoardsQaTests.count(d.getAsJsonObject("state"), "You", "graveyard", c[0]) != 1) continue;
                for (JsonElement e : d.getAsJsonArray("options")) if (ScriptPolicy.str(e.getAsJsonObject(), "label").contains(c[1])) { if (!offered) System.out.println("  offered: " + ScriptPolicy.str(e.getAsJsonObject(), "label")); offered = true; }
            }
            if (!offered) bad.add(c[0] + " isn't offered from the graveyard on your turn");
        }
        LiveTests.check(bad.isEmpty(), String.join("; ", bad));
    }

    /** An opponent's trigger would return your commander under THEIR control: never a reason to keep it, and the question says who gets it. */
    private static void commanderTaken() throws Exception {
        String swamps = "p1battlefield=Swamp;Swamp;Swamp;Mountain;Mountain;";
        String[][] cases = {
            { "Isamaru, Hound of Konda", "Murder", swamps + "Grave Betrayal", "taken" },
            { "Kalonian Tusker|Counters:M1M1=1", "Murder", swamps + "Necroskitter", "taken" },
            { "Squee, the Immortal", "Murder", swamps + "Grave Betrayal", "taken" },          // castable from there, but they get it first
            { "Isamaru, Hound of Konda", "Murder", swamps + "Hill Giant", "home" },
            { "Marchesa, the Black Rose|Counters:P1P1=1", "Murder", swamps + "Hill Giant", "back" },
        };
        List<String> bad = new ArrayList<>();
        for (String[] c : cases) {
            MechanicsQaTests.Recorder you = dies(c[0], c[1], true, 2, c[2]);
            JsonObject d = Reliability033Tests.decisionWith(you, "into the command zone");
            String no = d == null ? "not asked" : ScriptPolicy.str(d, "ifNot"), what = c[0].replaceAll("\\|.*", "") + " / " + c[2].replaceAll(".*;", "");
            System.out.println("  " + what + ": important=" + (d != null && d.has("important")) + " ifNot=" + no);
            boolean ok = d != null && switch (c[3]) {
                case "taken" -> !d.has("important") && no.contains("Opponent can return it to the battlefield under their control") && !no.matches("(?s).*(comes? back|returns it|cast it).*");
                case "back" -> d.has("important") && no.contains("comes back to the battlefield");
                default -> !d.has("important") && no.equals("It stays in your graveyard.");
            };
            if (!ok) bad.add(what + ": " + no);
        }
        // answering No really gives it to them: the warning is true
        MechanicsQaTests.Recorder n = dies("Isamaru, Hound of Konda", "Murder", false, 2, swamps + "Grave Betrayal");
        if (count(n, "Opponent", "battlefield", "Isamaru, Hound of Konda") != 1) bad.add("after No, Grave Betrayal returns Isamaru to the opponent");
        LiveTests.check(bad.isEmpty(), String.join("; ", bad));
    }

    /**
     * Your commander is hit by the opponent's removal; first = what you do in response. home: the answer to "into the command zone?". A
     * question without "important" is the one that "Always send my commander home" answers.
     */
    private static MechanicsQaTests.Recorder saved(String field, String target, String removal, boolean home, List<String> first, String... lines) throws Exception {
        List<String> in = new ArrayList<>(first);
        in.add("{'concede':true,'if':{'turn':2}}");
        MechanicsQaTests.Recorder you = Reliability033Tests.seat(null, in.toArray(new String[0]));
        if (!home) you.noTo = "into the command zone";   // not the next yes/no: Saffi asks "Sacrifice Saffi Eriksdotter?" first
        List<String> l = new ArrayList<>(List.of("activeplayer=p1", "p0battlefield=" + field + ";Grizzly Bears;Swamp;Swamp;Forest;Island;Plains;Plains;Mountain", "p1hand=" + removal));
        l.addAll(List.of(lines));
        game(board(2, l.toArray(new String[0])), true, false, 60, you, MechanicsQaTests.rec("{'kind':'priority','pick':'Cast " + removal + "'}", "{'kind':'target','pick':'" + target + "'}"));
        LiveTests.check(home || you.saidNo > 0, target + ": asked, and answered No");
        return you;
    }

    /** In response to the removal: cast or activate this, aimed at the commander. */
    private static List<String> respond(String pick, String target) {
        return List.of("{'kind':'priority','pick':'" + pick + "','if':{'stack':'nonEmpty'}}", "{'kind':'target','pick':'" + target + "'}");
    }

    /** One board, asked with Yes and then played to the end step with No: what is wrong, or nothing. words null: the setting may answer it. */
    private static void board(List<String> bad, String what, String field, String card, String removal, List<String> first, String words, String afterNo, String... lines) {
        try { played(bad, what, field, card, removal, first, words, afterNo, lines); }
        catch (Exception | AssertionError e) { System.out.println("  " + what + ": " + e); bad.add(what + ": " + e); }   // the other boards are still played
    }

    private static void played(List<String> bad, String what, String field, String card, String removal, List<String> first, String words, String afterNo, String... lines) throws Exception {
        String target = card.replaceAll("'.*", "");
        MechanicsQaTests.Recorder yes = saved(field, target, removal, true, first, lines);
        JsonObject d = Reliability033Tests.decisionWith(yes, "into the command zone");
        String no = d == null ? "not asked" : ScriptPolicy.str(d, "ifNot");
        boolean important = d != null && d.has("important");
        System.out.println("  " + what + ": important=" + important + " ifNot=" + no);
        if (d == null || important != (words != null) || !(words == null ? no.equals("It stays in your graveyard.") : no.contains(words))) bad.add(what + ": important=" + important + " " + no);
        else if (count(yes, "You", "command", card) != 1) bad.add(what + ": Yes didn't put it into the command zone");
        if (afterNo == null) return;
        MechanicsQaTests.Recorder n = saved(field, target, removal, false, first, lines);
        String[] where = afterNo.split(" ");   // "You battlefield"
        if (count(n, where[0], where[1], card) != 1) { bad.add(what + ": after No it isn't here: " + afterNo); MechanicsQaTests.dump("You", n); }
    }

    private static void commanderBoth() throws Exception {
        String swamps = "p1battlefield=Swamp;Swamp;Swamp;Mountain;Mountain;", dog = "Isamaru, Hound of Konda", both = "An effect can bring it back to you, but Opponent can also return it under their control.";
        String betrayal = swamps + "Grave Betrayal", feign = "p0hand=Feign Death";
        List<String> bad = new ArrayList<>(), none = List.of();
        board(bad, "Grave Betrayal, Feign Death", dog + "|IsCommander", dog, "Murder", respond("Cast Feign Death", dog), both, "You battlefield", betrayal, feign);
        board(bad, "Grave Betrayal, undying from Mikaeus", dog + "|IsCommander;Mikaeus, the Unhallowed", dog, "Murder", none, both, "You battlefield", betrayal);
        board(bad, "Necroskitter, Feign Death", "Kalonian Tusker|IsCommander|Counters:M1M1=1", "Kalonian Tusker", "Murder", respond("Cast Feign Death", "Kalonian Tusker"), both, "You battlefield", swamps + "Necroskitter", feign);
        // alone: nothing of yours returns it, so the setting may send it home, and No gives it away
        MechanicsQaTests.Recorder alone = saved(dog + "|IsCommander", dog, "Murder", true, none, betrayal);
        JsonObject d = Reliability033Tests.decisionWith(alone, "into the command zone");
        String no = d == null ? "not asked" : ScriptPolicy.str(d, "ifNot");
        System.out.println("  Grave Betrayal alone: " + no);
        if (d == null || d.has("important") || !no.contains("Opponent can return it to the battlefield under their control")) bad.add("Grave Betrayal alone: " + no);
        if (count(saved(dog + "|IsCommander", dog, "Murder", false, none, betrayal), "Opponent", "battlefield", dog) != 1) bad.add("Grave Betrayal alone: after No the opponent gets it");
        LiveTests.check(bad.isEmpty(), String.join("; ", bad));
    }

    private static void commanderReminder() throws Exception {
        List<String> bad = new ArrayList<>(), none = List.of();
        for (String name : new String[] { "Mikaeus, the Unhallowed", "Rhys, the Evermore", "Eirdu, Carrier of Dawn" })
            board(bad, name + " alone", name + "|IsCommander", name, "Murder", none, null, name.startsWith("Mikaeus") ? "You graveyard" : null, "p1battlefield=Swamp;Swamp;Swamp");
        board(bad, "The Scarab God", "The Scarab God|IsCommander", "The Scarab God", "Murder", none, "comes back by its own ability", null, "p1battlefield=Swamp;Swamp;Swamp");
        board(bad, "Hancock, his own undying", "Hancock, Ghoulish Mayor|IsCommander", "Hancock, Ghoulish Mayor", "Murder", none, "(undying)", "You battlefield", "p1battlefield=Swamp;Swamp;Swamp");
        // his second death: the +1/+1 counter is there, so nothing brings him back; persist the same with its -1/-1 counter
        String hancock = "Hancock, Ghoulish Mayor", elendra = "Glen Elendra Archmage", red = "p1battlefield=Mountain;Mountain;Mountain", black = "p1battlefield=Swamp;Swamp;Swamp";
        board(bad, "Hancock with a +1/+1 counter", hancock + "|IsCommander|Counters:P1P1=1", hancock, "Murder", none, null, "You graveyard", black);
        board(bad, "Hancock with a +1/+1 counter, dies to damage", hancock + "|IsCommander|Counters:P1P1=1", hancock, "Flame Slash", none, null, "You graveyard", red);
        board(bad, "Hancock, dies to damage", hancock + "|IsCommander", hancock, "Flame Slash", none, "(undying)", "You battlefield", red);
        board(bad, "Glen Elendra with a -1/-1 counter", elendra + "|IsCommander|Counters:M1M1=1", elendra, "Murder", none, null, "You graveyard", black);
        board(bad, "Glen Elendra, dies to damage", elendra + "|IsCommander", elendra, "Flame Slash", none, "(persist)", "You battlefield", red);
        LiveTests.check(bad.isEmpty(), String.join("; ", bad));
    }

    private static void commanderSaved() throws Exception {
        String dog = "Isamaru, Hound of Konda", samurai = "Isshin, Two Heavens as One", back = "comes back to the battlefield by a triggered ability", you = "You battlefield";
        String field = "p1battlefield=Swamp;Swamp;Swamp;Mountain;Plains", worn = "|IsCommander|Id:801;", on = "|AttachedTo:801";
        List<String> bad = new ArrayList<>(), none = List.of();
        board(bad, "Kaya's Ghostform", dog + worn + "Kaya's Ghostform" + on, dog, "Murder", none, back, you, field);
        board(bad, "Kaya's Ghostform, exiled", dog + worn + "Kaya's Ghostform" + on, dog, "Swords to Plowshares", none, back, you, field);
        board(bad, "Necrogen Communion", dog + worn + "Necrogen Communion" + on, dog, "Murder", none, back, you, field);
        board(bad, "Oathkeeper on a Samurai", samurai + worn + "Oathkeeper, Takeno's Daisho" + on, samurai, "Murder", none, back, you, field);
        board(bad, "Oathkeeper on a Hound", dog + worn + "Oathkeeper, Takeno's Daisho" + on, dog, "Murder", none, null, "You graveyard", field);
        board(bad, "Saffi Eriksdotter", dog + "|IsCommander;Saffi Eriksdotter", dog, "Murder", respond("Saffi", dog), back, you, field);
        board(bad, "Graceful Reprieve", dog + "|IsCommander", dog, "Murder", respond("Cast Graceful Reprieve", dog), back, you, field, "p0hand=Graceful Reprieve");
        board(bad, "Graceful Reprieve, dies to damage", dog + "|IsCommander", dog, "Flame Slash", respond("Cast Graceful Reprieve", dog), back, you, field, "p0hand=Graceful Reprieve");
        board(bad, "Adarkar Valkyrie", dog + "|IsCommander;Adarkar Valkyrie", dog, "Murder", respond("Adarkar", dog), back, you, field);
        board(bad, "God-Eternal Oketra", "God-Eternal Oketra|IsCommander", "God-Eternal Oketra", "Murder", none, "can come back to your library, third from the top", null, field);
        // a price or a "you may": it can come back, it doesn't simply come back; a certain return next to it is still named as certain
        String can = "can come back to the battlefield by a triggered ability";
        board(bad, "Nim Deathmantle, no mana for it", dog + "|IsCommander;Nim Deathmantle", dog, "Murder", none, can, "You graveyard", field, "p0battlefield=" + dog + "|IsCommander;Nim Deathmantle");   // no lands
        board(bad, "Athreos", dog + "|IsCommander;Athreos, God of Passage", dog, "Murder", none, "can come back to your hand", null, field);
        board(bad, "undying from Mikaeus", dog + "|IsCommander;Mikaeus, the Unhallowed", dog, "Murder", none, back, you, field);
        board(bad, "Nim Deathmantle and Mikaeus", dog + "|IsCommander;Nim Deathmantle;Mikaeus, the Unhallowed", dog, "Murder", none, back, null, field);
        board(bad, "Syrix", "Syrix, Carrier of the Flame|IsCommander", "Syrix, Carrier of the Flame", "Murder", none, "lets you cast it from there", null, field);
        LiveTests.check(bad.isEmpty(), String.join("; ", bad));
    }

    private static void disturbAura() throws Exception {
        for (boolean creature : new boolean[] { true, false }) {
            MechanicsQaTests.Recorder you = Reliability033Tests.seat(null, "{'kind':'priority','pick':'Cast Dorothea'}", "{'kind':'target','pick':'Grizzly Bears'}", "{'concede':true,'if':{'turn':3}}");
            if (!creature) you = Reliability033Tests.seat(null, "{'concede':true,'if':{'turn':3}}");
            game(board(2, "p0battlefield=" + (creature ? "Grizzly Bears;" : "") + "Plains;Plains;Island;Island", "p0graveyard=Dorothea, Vengeful Victim"),
                    false, false, 60, you, MechanicsQaTests.rec());
            boolean offered = false;
            for (JsonObject d : you.received()) if ("priority".equals(ScriptPolicy.str(d, "kind")))
                for (JsonElement e : d.getAsJsonArray("options")) if (ScriptPolicy.str(e.getAsJsonObject(), "label").contains("Dorothea")) offered = true;
            String field = MechanicsQaTests.names(LiveTests.playerIn(MechanicsQaTests.lastLive(you), "You").getAsJsonArray("battlefield"));
            System.out.println("  creature " + creature + ": offered " + offered + ", battlefield " + field);
            LiveTests.check(offered == creature, creature ? "Dorothea is offered with disturb from the graveyard" : "nothing to enchant: not offered");
            if (field.contains("Dorothea's Retribution") != creature) MechanicsQaTests.dump("You", you);
            LiveTests.check(field.contains("Dorothea's Retribution") == creature, "and it is cast on the Bears: " + field);
        }
    }
}
