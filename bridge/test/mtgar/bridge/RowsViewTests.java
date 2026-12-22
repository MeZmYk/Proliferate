package mtgar.bridge;

import static mtgar.bridge.BoardsQaTests.LIB;
import static mtgar.bridge.BoardsQaTests.concede;
import static mtgar.bridge.BoardsQaTests.is;
import static mtgar.bridge.BoardsQaTests.player;
import static mtgar.bridge.LiveTests.check;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import forge.game.Game;
import forge.game.GameType;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.zone.ZoneType;

/**
 * 0.3.3 checklist rows: what the table is told about cards and commanders. Each entry of TESTS: name, "always" or "named" (runs only when named).
 *   rowsMarks       D9 to D12, D14, D29, D41, B15: class level, solved, saddled, exerted, an enduring story, a Siege's protector; nothing on other cards
 *   rowsPhasedOut   D13, D88, CO-17: phased-out permanents are listed apart, with what is attached; a face-down one stays secret
 *   rowsSecretCommander   E-10: a commander manifested or drawn from a library isn't pointed out to others; one turned face down in plain sight is
 *   rowsExiledFaceDown    E-10: Gonti, Bomat Courier, hideaway, Necropotence, Scroll Rack don't tell others that the card is the commander
 *   rowsFaceDownMove      FC8: no state another player gets while a card is exiled, manifested or cloaked face down names it; face up it is there at once
 *   rowsScriptFaceDown    FC8: Scroll Rack, Apple of Eden, Become Anonymous, Jeskai Infiltrator exile face down (reads the patched card scripts)
 *   rowsPlayHidden        FC7: asked to play a card that is face down in exile: the others can't read it meanwhile, nor after No or a cancelled cast
 *   rowsCommanderCast     the box in an ordinary game: cast from the command zone, killed, put back, with the tax
 *   rowsSecretEnds        E-10: exiled face up is public; a manifested commander that leaves the battlefield is shown
 *   rowsSavedLog          E-10: "Save log" during a game doesn't name a hidden commander that hit you; after the end it may
 *   rowsTaxLife           CO-4: Liesa's commander tax is life ("taxLife"); nobody else's is
 *   rowsRooms             G-4: a Room's locked door and its cost; nothing when both are open
 *   rowsCommanderBox      CO-8a, CO-14 to CO-16: one name for a commander in its box and the damage list; whose battlefield, as what
 *   rowsMutatedCommander  CO-3: a mutated commander is on the battlefield, and the plain question when it dies
 *   rowsMutatedReturns    who returns a mutated commander: Grave Betrayal takes the whole pile, Valkyrie's Call only the creature under it
 *   rowsCompanion         CO-5, CO-11, CO-18: the commander counts for the companion's rule; the log names a revealed companion
 *   rowsCompanionCheck    CO-7: the deck check's line about an illegal companion
 *   rowsChosenColour      CO-6: the colour chosen for Clara Oswald is in the commander's identity
 *   rowsTopCard           B90: another player's revealed library top, and nothing more
 *   rowsShields           D27: prevention shields, a life total that can't change, protection from everything
 *   rowsCardText          D37, D38: Forge's markup in keywords and rules text
 *   rowsAttackedLeft      D36: the attacked planeswalker left
 *   rowsBlockDamage       hitBlocker / hitAttacker on block options are what Forge then deals
 *   rowsBlockWork         the same on a big board: one limit for the whole block question, counted in steps
 *   rowsDirection         F-11: Mystic Barrier's direction and your nearest opponent that way
 *   rowsEffectPictures    F-31: image key and kind of the Monarch and emblems
 *   rowsWatchWhy          F-26: Watch AI on fetch lands and exiling to play
 *   rowsPlanarDie         F-30: "Roll the planar die (free)"
 */
final class RowsViewTests {
    private RowsViewTests() {}

    static final String[][] TESTS = {
        { "rowsMarks", "always" },
        { "rowsPhasedOut", "always" },
        { "rowsCommanderBox", "always" },
        { "rowsCommanderCast", "always" },
        { "rowsMutatedCommander", "always" },
        { "rowsMutatedReturns", "always" },
        { "rowsCompanion", "always" },
        { "rowsCompanionCheck", "always" },
        { "rowsChosenColour", "always" },
        { "rowsTopCard", "always" },
        { "rowsShields", "always" },
        { "rowsCardText", "always" },
        { "rowsAttackedLeft", "always" },
        { "rowsBlockDamage", "always" },
        { "rowsBlockWork", "always" },
        { "rowsDirection", "always" },
        { "rowsEffectPictures", "always" },
        { "rowsWatchWhy", "always" },
        { "rowsPlanarDie", "always" },
        { "rowsSecretCommander", "always" },
        { "rowsExiledFaceDown", "always" },
        { "rowsFaceDownMove", "always" },
        { "rowsExiledThenLeft", "always" },
        { "rowsScriptFaceDown", "always" },
        { "rowsPlayHidden", "always" },
        { "rowsSecretEnds", "always" },
        { "rowsSavedLog", "always" },
        { "rowsTaxLife", "always" },
        { "rowsRooms", "always" },
    };

    static void run(String name) throws Exception {
        switch (name) {
            case "rowsMarks" -> marks();
            case "rowsPhasedOut" -> phasedOut();
            case "rowsCommanderBox" -> commanderBox();
            case "rowsCommanderCast" -> castBox();
            case "rowsMutatedCommander" -> mutated();
            case "rowsMutatedReturns" -> mutatedReturns();
            case "rowsCompanion" -> companion();
            case "rowsCompanionCheck" -> companionCheck();
            case "rowsChosenColour" -> chosenColour();
            case "rowsTopCard" -> topCard();
            case "rowsShields" -> shields();
            case "rowsCardText" -> cardText();
            case "rowsAttackedLeft" -> attackedLeft();
            case "rowsBlockDamage" -> blockDamage();
            case "rowsBlockWork" -> blockWork();
            case "rowsDirection" -> direction();
            case "rowsEffectPictures" -> effectPictures();
            case "rowsWatchWhy" -> watchWhy();
            case "rowsPlanarDie" -> planarDie();
            case "rowsSecretCommander" -> secretCommander();
            case "rowsExiledFaceDown" -> exiledFaceDown();
            case "rowsFaceDownMove" -> faceDownMove();
            case "rowsExiledThenLeft" -> exiledThenLeft();
            case "rowsScriptFaceDown" -> RowsEngineTests.patched(RowsViewTests::scriptFaceDown, "s/scroll_rack", "a/apple_of_eden_isu_relic",
                    "b/become_anonymous", "j/jeskai_infiltrator");
            case "rowsPlayHidden" -> playHidden();
            case "rowsSecretEnds" -> secretEnds();
            case "rowsSavedLog" -> savedLog();
            case "rowsTaxLife" -> taxLife();
            case "rowsRooms" -> rooms();
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }

    // ------------------------------------------------------------------ harness

    /** What a test does with the board, at your first priority question (the game thread waits for your answer meanwhile). */
    interface Look { void at(Game game, Player you, Player bob) throws Exception; }

    /** The board a test wants to look at never came up: that proves nothing, so it fails and says so. */
    static void reached(boolean ok, String what) { if (!ok) throw new AssertionError("BOARD NOT REACHED: " + what); }

    interface Body { void run() throws Exception; }

    /** Several boards in one test: each is run and printed, and the test fails at the end if one of them did. */
    static final class Boards {
        private final List<String> wrong = new ArrayList<>();

        void at(String name, Body body) {
            try {
                body.run();
                System.out.println("  ok: " + name);
            } catch (Throwable t) {
                System.out.println("  WRONG: " + name + ": " + t.getMessage());
                wrong.add(name + ": " + (t instanceof AssertionError ? t.getMessage() : String.valueOf(t)));
            }
        }

        void end() { check(wrong.isEmpty(), wrong.size() + " wrong: " + String.join(" || ", wrong)); }
    }

    /** A board of two (you, Bob), both scripted. look runs once at your first priority question, then you concede. */
    static void board(boolean commander, Look look, String... extra) throws Exception {
        List<String> l = new ArrayList<>(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true"));
        for (int i = 0; i < 2; i++) {
            l.add("p" + i + "life=40");
            for (String[] d : new String[][] { { "hand", i == 0 ? "Ornithopter" : "" }, { "library", LIB }, { "battlefield", "Wastes" } }) {
                String key = "p" + i + d[0] + "=";
                if (List.of(extra).stream().noneMatch(e -> e.startsWith(key))) l.add(key + d[1]);
            }
        }
        l.addAll(List.of(extra));
        Throwable[] failed = { null };
        boolean[] looked = { false };
        BoardsQaTests.Bot[] me = { null };
        me[0] = new BoardsQaTests.Bot(d -> {
            if (!is(d, "priority")) return null;
            if (looked[0]) return concede();
            looked[0] = true;
            try {
                reached(BoardsQaTests.turn(d) == 1, "you were first asked in turn " + BoardsQaTests.turn(d) + ", not on the board as it was set up (you need something to play: Ornithopter)");
                Decider dec = Decider.forChannel(me[0].server);
                Player you = dec.player();
                look.at(dec.game(), you, you.getOpponents().get(0));
            } catch (Throwable t) {
                failed[0] = t;
            }
            return concede();
        });
        play(commander, l, 60, me[0], new BoardsQaTests.Bot(d -> null));
        if (failed[0] != null) throw new AssertionError(failed[0].getMessage(), failed[0]);
        reached(looked[0], "you were never asked");
    }

    /** You and Bob, both scripted; Commander or Constructed rules. */
    static JsonObject play(boolean commander, List<String> scenario, int seconds, BoardsQaTests.Bot you, BoardsQaTests.Bot bob) throws Exception {
        List<LiveGame.Seat> seats = new ArrayList<>();
        BoardsQaTests.Bot[] bots = { you, bob };
        for (int i = 0; i < 2; i++) {
            QueueChannel[] pair = QueueChannel.pair();
            bots[i].server = pair[0];
            LiveTests.runClient(pair[1], bots[i]);
            seats.add(new LiveGame.Seat(i == 0 ? "You" : "Bob", commander ? LiveTests.MUTANT_MENACE : i == 0 ? "mono-green.dck" : "mono-red.dck", pair[0]));
        }
        JsonObject r = LiveGame.play(LiveTests.decksDir(), seats, 42, scenario, commander ? GameType.Commander : GameType.Constructed, 0, seconds);
        check(!r.has("timedOut"), "no time-out");
        return r;
    }

    static JsonObject find(JsonArray cards, String name) {
        if (cards != null) for (JsonElement e : cards) if (name.equals(ScriptPolicy.str(e.getAsJsonObject(), "name"))) return e.getAsJsonObject();
        return null;
    }

    static JsonObject seen(Game g, Player viewer, String owner, String zone, String name) {
        return find(player(ViewJson.view(g, viewer), owner).getAsJsonArray(zone), name);
    }

    static Card inPlay(Player p, String name) {
        for (Card c : p.getCardsIn(ZoneType.Battlefield, false)) if (c.getName().equals(name)) return c;
        throw new AssertionError(name + " is not on " + p.getName() + "'s battlefield");
    }

    private static boolean yes(JsonObject c, String key) { return c.has(key) && c.get(key).getAsBoolean(); }

    // ------------------------------------------------------------------ marks

    static void marks() throws Exception {
        board(false, (g, you, bob) -> {
            JsonObject cls = seen(g, you, "Bob", "battlefield", "Ranger Class");
            check(cls.has("classLevel") && cls.get("classLevel").getAsInt() == 2, "you see Bob's Class at level 2: " + cls.get("classLevel"));
            inPlay(bob, "Ranger Class").setClassLevel(3);
            check(seen(g, you, "Bob", "battlefield", "Ranger Class").get("classLevel").getAsInt() == 3, "then at level 3");
            check(yes(seen(g, you, "Bob", "battlefield", "Case of the Burning Masks"), "solved"), "the solved Case is marked");
            check(!seen(g, you, "You", "battlefield", "Case of the Burning Masks").has("solved"), "the unsolved one isn't");
            check(!seen(g, you, "Bob", "battlefield", "Alacrian Jaguar").has("saddled"), "the Mount isn't saddled yet");
            inPlay(bob, "Alacrian Jaguar").setSaddled(true);
            check(yes(seen(g, you, "Bob", "battlefield", "Alacrian Jaguar"), "saddled"), "the saddled Mount is marked");
            inPlay(bob, "Alacrian Jaguar").resetSaddled();
            check(!seen(g, you, "Bob", "battlefield", "Alacrian Jaguar").has("saddled"), "and not once the turn is over");
            check(!seen(g, you, "Bob", "battlefield", "Glorybringer").has("exerted"), "not exerted yet");
            inPlay(bob, "Glorybringer").exert();
            check(yes(seen(g, you, "Bob", "battlefield", "Glorybringer"), "exerted"), "exerted: it won't untap");
            check(!inPlay(bob, "Glorybringer").canUntap(bob, true), "as Forge says");
            inPlay(bob, "Glorybringer").removeExertedBy(bob);
            check(!seen(g, you, "Bob", "battlefield", "Glorybringer").has("exerted"), "the mark goes with the untap step");
            for (String k : new String[] { "suspected", "renowned", "monstrous" }) check(yes(seen(g, you, "Bob", "battlefield", "Hill Giant"), k), k);
            JsonObject siege = seen(g, you, "Bob", "battlefield", "Invasion of Zendikar");
            check(siege.has("chosen") && "You".equals(ScriptPolicy.str(siege.getAsJsonObject("chosen"), "player")), "you protect Bob's Siege: " + siege.get("chosen"));
            check(!story(g, you, "Bob"), "no enduring story yet");
            bob.setEnduringStory(true, null);
            check(story(g, you, "Bob"), "Bob has an enduring story");
            check(!story(g, you, "You"), "you don't");
            JsonObject bear = seen(g, you, "You", "battlefield", "Grizzly Bears");
            for (String k : new String[] { "classLevel", "solved", "saddled", "exerted", "suspected", "renowned", "monstrous", "chosen" })
                check(!bear.has(k), "a plain creature has no " + k);
        }, "p0battlefield=Grizzly Bears;Case of the Burning Masks;Bifur, Melodic Rider",
           "p1battlefield=Ranger Class|ClassLevel:2;Case of the Burning Masks|Solved;Alacrian Jaguar;Glorybringer;"
           + "Hill Giant|Suspected|Renowned|Monstrous;Invasion of Zendikar|Counters:DEFENSE=3;Balin, Loremaster");
    }

    private static boolean story(Game g, Player viewer, String who) {
        return yes(player(ViewJson.view(g, viewer), who).getAsJsonObject("status"), "enduringStory");
    }

    // ------------------------------------------------------------------ phased out

    static void phasedOut() throws Exception {
        board(true, (g, you, bob) -> {
            Card fd = null;
            for (Card c : bob.getCardsIn(ZoneType.Battlefield)) if (c.isFaceDown()) fd = c;
            for (Card c : new Card[] { inPlay(bob, "Hill Giant"), fd, inPlay(bob, "Krenko, Mob Boss") }) c.phase(false);
            JsonObject b = player(ViewJson.view(g, you), "Bob");
            JsonObject giant = find(b.getAsJsonArray("phasedOut"), "Hill Giant");
            check(giant != null, "Bob's phased-out Hill Giant is listed: " + b.get("phasedOut"));
            check(find(b.getAsJsonArray("battlefield"), "Hill Giant") == null, "and never on the battlefield");
            check(giant.has("attachments") && giant.getAsJsonArray("attachments").size() == 1, "with the Bonesplitter on it: " + giant.get("attachments"));
            check(find(b.getAsJsonArray("phasedOut"), "Bonesplitter").get("attachedTo").getAsInt() == giant.get("id").getAsInt(), "which phased out with it");
            check(find(b.getAsJsonArray("battlefield"), "Gray Ogre") != null, "the rest is on the battlefield");
            check(!player(ViewJson.view(g, you), "You").has("phasedOut"), "nothing of yours is phased out: no list");
            // hidden information: a face-down permanent stays one while it is phased out
            check(!ViewJson.view(g, you).toString().contains("Ainok Tracker"), "you can't tell what Bob's face-down card is");
            boolean faceDown = false;
            for (JsonElement e : b.getAsJsonArray("phasedOut")) {
                JsonObject c = e.getAsJsonObject();
                if (!yes(c, "faceDown")) continue;
                faceDown = true;
                for (String k : new String[] { "set", "collectorNumber", "text", "manaCost" }) check(!c.has(k), "no " + k + " on it");
            }
            check(faceDown, "you see that there is one");
            check(seen(g, bob, "Bob", "phasedOut", "Ainok Tracker") != null, "Bob sees his own");
            // CO-17: the commander's box
            JsonObject cmd = commander(g, you, "Bob");
            check("Phased out".equals(ScriptPolicy.str(cmd, "zoneLabel")) && "Battlefield".equals(ScriptPolicy.str(cmd, "zone")), "Bob's commander: " + cmd);
            inPlay(bob, "Krenko, Mob Boss").phase(false);
            check("Battlefield".equals(ScriptPolicy.str(commander(g, you, "Bob"), "zoneLabel")), "phased in again: " + commander(g, you, "Bob"));
            check(find(player(ViewJson.view(g, you), "Bob").getAsJsonArray("battlefield"), "Krenko, Mob Boss") != null, "and back on the battlefield");
        }, "p1battlefield=Gray Ogre;Hill Giant|Id:801;Bonesplitter|AttachedTo:801;Ainok Tracker|FaceDown;"
           + "Krenko, Mob Boss|IsCommander");
    }

    static JsonObject commander(Game g, Player viewer, String owner) {
        return player(ViewJson.view(g, viewer), owner).getAsJsonArray("commanders").get(0).getAsJsonObject();
    }

    // ------------------------------------------------------------------ a commander nobody can place

    /** E-10: what Bob (and a watching seat) is told when your commander is manifested from your library, turned face down in plain sight, drawn. */
    static void secretCommander() throws Exception {
        List<String> wrong = new ArrayList<>();
        Boards all = new Boards();
        all.at("manifested from your library", () -> board(true, (g, you, bob) -> {
            you.setCommanderReplacementSuppressed(true);   // no question about the command zone: nobody would answer it here
            Card krenko = you.getCommanders().get(0);
            reached(you.getCardsIn(ZoneType.Library).get(0).getId() == krenko.getId(), "Krenko isn't on top of your library: " + krenko.getZone());
            bob.addCommanderDamage(krenko, 3);
            JsonObject before = ViewJson.view(g, bob);
            check("Library".equals(ScriptPolicy.str(commander(g, bob, "You"), "zoneLabel")), "Bob knows he was put there: " + commander(g, bob, "You"));
            var sa = forge.game.ability.AbilityFactory.getAbility("DB$ Manifest", inPlay(you, "Grizzly Bears"));
            sa.setActivatingPlayer(you);
            sa.resolve();
            Card fd = null;
            for (Card c : you.getCardsIn(ZoneType.Battlefield)) if (c.isFaceDown()) fd = c;
            reached(fd != null && fd.getId() == krenko.getId() && fd.isCommander() && fd.isManifested(), "Krenko isn't manifested: " + fd);
            bob.addCommanderDamage(krenko, 2);   // it even hits Bob
            for (boolean watcher : new boolean[] { false, true }) {
                String who = watcher ? "a watcher" : "Bob";
                JsonObject after = ViewJson.view(g, bob);
                if (watcher) {   // the seat of a watched AI with "Show all hands": hands are added, nothing else
                    WatchMode w = WatchMode.register(QueueChannel.pair()[0]);
                    w.showHands = true;
                    w.decorate(g, bob, after);
                    after.remove("watch");
                    for (String k : new String[] { "hand", "handRevealed" }) player(after, "You").remove(k);
                }
                JsonObject p = player(after, "You"), was = player(before, "You");
                JsonArray field = p.getAsJsonArray("battlefield");
                JsonObject card = null;
                for (int i = field.size() - 1; i >= 0; i--) if (yes(field.get(i).getAsJsonObject(), "faceDown")) card = field.remove(i).getAsJsonObject();
                check(card != null, who + " sees a face-down creature");
                for (String k : new String[] { "commander", "colorIdentity" }) if (card.has(k)) wrong.add(who + ": the manifested card has \"" + k + "\":" + card.get(k));
                p.addProperty("librarySize", p.get("librarySize").getAsInt() + 1);
                if (!was.get("commanders").equals(p.get("commanders"))) wrong.add(who + ": commanders was " + was.get("commanders") + ", now " + p.get("commanders"));
                JsonElement d0 = player(before, "Bob").get("commanderDamage"), d1 = player(after, "Bob").get("commanderDamage");
                if (!d0.equals(d1)) wrong.add(who + ": commanderDamage was " + d0 + ", now " + d1);
                if (after.toString().contains("\"id\":" + krenko.getId() + ",")) wrong.add(who + ": the card's id is elsewhere in the state too");
                if (!before.equals(after)) wrong.add(who + ": the whole state changed");
            }
            JsonObject mine = commander(g, you, "You");
            check(ScriptPolicy.str(mine, "zoneLabel").startsWith("Battlefield") && mine.get("id").getAsInt() == krenko.getId(), "you may look at it: " + mine);
            check(yes(seen(g, you, "You", "battlefield", "Krenko, Mob Boss"), "commander"), "and see him marked");
            fd.turnFaceUp(false, null);
            check("Battlefield".equals(ScriptPolicy.str(commander(g, bob, "You"), "zoneLabel")), "turned up, Bob sees him: " + commander(g, bob, "You"));
            check(player(ViewJson.view(g, bob), "Bob").getAsJsonArray("commanderDamage").get(0).getAsJsonObject().get("damage").getAsInt() == 5, "and all his damage");
        }, "p0library=Krenko, Mob Boss|IsCommander;" + LIB, "p0battlefield=Grizzly Bears;Wastes"));
        all.at("turned face down in plain sight, bounced, drawn", () -> board(true, (g, you, bob) -> {
            you.setCommanderReplacementSuppressed(true);
            // turned face down in plain sight (Ixidron): Bob knows
            Card krenko = inPlay(you, "Krenko, Mob Boss");
            check(yes(seen(g, bob, "You", "battlefield", "Krenko, Mob Boss"), "commander"), "Bob sees Krenko");
            krenko.turnFaceDown(true);
            JsonObject box = commander(g, bob, "You"), card = null;
            check(ScriptPolicy.str(box, "zoneLabel").startsWith("Battlefield") && box.get("id").getAsInt() == krenko.getId(), "Bob still knows where he is: " + box);
            for (JsonElement e : player(ViewJson.view(g, bob), "You").getAsJsonArray("battlefield")) if (yes(e.getAsJsonObject(), "faceDown")) card = e.getAsJsonObject();
            check(card != null && yes(card, "commander"), "and which card: " + card);
            krenko.turnFaceUp(false, null);
            // returned to your hand: public
            Card now = g.getAction().moveToHand(krenko, null);
            check("Hand".equals(ScriptPolicy.str(commander(g, bob, "You"), "zoneLabel")), "bounced, Bob knows: " + commander(g, bob, "You"));
            // put into your library from play, then drawn: Bob keeps reading "Library"
            now = g.getAction().moveToPlay(now, null, null);
            now = g.getAction().moveToLibrary(now, 0, null);
            JsonObject lib = commander(g, bob, "You");
            check("Library".equals(ScriptPolicy.str(lib, "zoneLabel")), "put into your library: " + lib);
            you.drawCards(1);
            check(you.getCardsIn(ZoneType.Hand).anyMatch(c -> c.getId() == krenko.getId()), "you drew him");
            if (!lib.equals(commander(g, bob, "You"))) wrong.add("Bob, when you draw him: was " + lib + ", now " + commander(g, bob, "You"));
            check("Hand".equals(ScriptPolicy.str(commander(g, you, "You"), "zoneLabel")), "you see him in your hand: " + commander(g, you, "You"));
        }, "p0battlefield=Krenko, Mob Boss|IsCommander;Wastes"));
        all.at("what Bob and a watcher could tell", () -> check(wrong.isEmpty(), wrong.size() + " leak(s): " + String.join(" || ", wrong)));
        all.end();
    }

    /**
     * E-10: a commander exiled face down straight from a library or hand, by real cards, seen from Bob's seat in every message he
     * gets: his box for it never moves. You read "Exile" while you may look at it.
     */
    static void exiledFaceDown() throws Exception {
        String k = "Krenko, Mob Boss|IsCommander";
        Object[][] cases = {   // card, whose commander, more lines, what you click (each once, with an empty stack), Bob's label, your labels (all of them seen)
            { "Gonti", "Bob", List.of("p0hand=Gonti, Lord of Luxury", "p0battlefield=Swamp;Swamp;Swamp;Swamp", "p1library=" + k + ";" + LIB), List.of("Cast Gonti"), "Library", List.of("Exile") },
            { "Bomat Courier", "You", List.of("p0battlefield=Bomat Courier;Wastes", "p0library=" + k + ";" + LIB), List.of(), "Library", List.of("Library") },
            { "Mosswort Bridge", "You", List.of("p0hand=Mosswort Bridge", "p0library=" + k + ";" + LIB), List.of("Mosswort Bridge"), "Library", List.of("Exile") },
            { "Necropotence", "You", List.of("p0battlefield=Necropotence;Wastes", "p0library=" + k + ";" + LIB), List.of("Necropotence"), "Library", List.of("Hand") },
            { "Scroll Rack", "You", List.of("p0hand=" + k, "p0battlefield=Scroll Rack;Wastes;Wastes"), List.of("Scroll Rack"), "Hand", List.of("Library") },
        };
        List<String> wrong = new ArrayList<>();
        for (Object[] c : cases) {
            String card = (String) c[0], whose = (String) c[1];
            List<String> l = new ArrayList<>(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true", "p0life=40", "p1life=40"));
            for (Object o : (List<?>) c[2]) l.add((String) o);
            for (String d : new String[] { "p0hand=", "p1hand=", "p0library=" + LIB, "p1library=" + LIB, "p1battlefield=Wastes" })
                if (l.stream().noneMatch(x -> x.startsWith(d.substring(0, d.indexOf('=') + 1)))) l.add(d);
            java.util.Set<String> yours = new java.util.TreeSet<>(), bobs = new java.util.TreeSet<>();
            java.util.Deque<String> clicks = new java.util.ArrayDeque<>();
            for (Object o : (List<?>) c[3]) clicks.add((String) o);
            boolean[] exiled = { false };
            BoardsQaTests.Bot[] me = { null };
            me[0] = new BoardsQaTests.Bot(d -> {
                if (d.has("commanderMove")) return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "No"));   // it stays where it is
                if (BoardsQaTests.turn(d) > 2) return concede();
                if (is(d, "priority")) {
                    int o = clicks.isEmpty() || !BoardsQaTests.stackEmpty(d) ? -1 : BoardsQaTests.opt(d, clicks.peek());
                    if (o < 0) return null;
                    clicks.poll();
                    return BoardsQaTests.pick(d, o);
                }
                if (is(d, "attack")) return BoardsQaTests.opt(d, "Bomat Courier") < 0 ? null : BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Bomat Courier"));
                int o = BoardsQaTests.opt(d, "Krenko");
                return o < 0 ? null : BoardsQaTests.pick(d, o);   // the card to exile
            }) {
                @Override public synchronized JsonObject onMessage(JsonObject m) {
                    JsonObject s = m.getAsJsonObject("state");
                    if (s != null && player(s, whose) != null && player(s, whose).has("commanders")) yours.add(box(s, whose, false));
                    return super.onMessage(m);
                }
            };
            BoardsQaTests.Bot bob = new BoardsQaTests.Bot(d -> d.has("commanderMove") ? BoardsQaTests.pick(d, BoardsQaTests.opt(d, "No")) : null) {
                @Override public synchronized JsonObject onMessage(JsonObject m) {
                    JsonObject s = m.getAsJsonObject("state");
                    JsonObject p = s == null ? null : player(s, whose);
                    // up to the end of the game: then every face-down card is turned up for everybody (CR 708.9)
                    if (p != null && p.has("commanders") && !s.get("players").toString().contains("\"eliminated\"") && p.get("commanders").toString().contains("Krenko")) {   // not yet while the deck's own commander is there
                        bobs.add(box(s, whose, true));
                        for (JsonElement e : p.getAsJsonArray("exile")) if (yes(e.getAsJsonObject(), "faceDown")) {
                            exiled[0] = true;
                            if (e.getAsJsonObject().has("commander")) bobs.add("marked in exile");
                        }
                    }
                    return super.onMessage(m);
                }
            };
            play(true, l, 90, me[0], bob);
            System.out.println("  " + card + ": Bob read " + bobs + ", you " + yours + ", left to click " + clicks);
            if (!clicks.isEmpty()) wrong.add("BOARD NOT REACHED: " + card + ": never offered: " + clicks);
            if (!exiled[0] && !card.equals("Scroll Rack")) wrong.add("BOARD NOT REACHED: " + card + ": Bob never saw a face-down card in exile");   // Forge's script exiles those face up
            if (!bobs.equals(java.util.Set.of((String) c[4]))) wrong.add(card + ": Bob read " + bobs + ", expected only " + c[4]);
            if (!yours.containsAll((List<?>) c[5])) wrong.add(card + ": you read " + yours + ", expected also " + c[5]);
        }
        check(wrong.isEmpty(), String.join("; ", wrong));
    }

    /**
     * E-10: your Gonti exiled Bob's commander face down; then you leave, or Bob does, and the others play on. Only a leaving player's
     * own cards are revealed (CR 708.9), and Bob's leave the game with him (CR 800.4a).
     */
    static void exiledThenLeft() throws Exception {
        List<String> wrong = new ArrayList<>();
        for (String leaver : new String[] { "You", "Bob" }) {
            java.util.Map<String, List<String>> read = new java.util.TreeMap<>();
            boolean[] exiled = { false };
            List<LiveGame.Seat> seats = new ArrayList<>();
            for (String name : new String[] { "You", "Bob", "Carol" }) {
                List<String> mine = new ArrayList<>();
                read.put(name, mine);
                BoardsQaTests.Bot b = new BoardsQaTests.Bot(d -> {
                    if (d.has("commanderMove")) return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "No"));
                    boolean free = is(d, "priority") && BoardsQaTests.stackEmpty(d);
                    if (free && (exiled[0] && name.equals(leaver) || BoardsQaTests.turn(d) > 4 && !name.equals("Carol"))) return concede();
                    if (!name.equals("You")) return null;
                    int o = free ? BoardsQaTests.opt(d, "Cast Gonti") : is(d, "select") ? BoardsQaTests.opt(d, "Krenko") : -1;
                    if (o >= 0 && is(d, "select")) exiled[0] = true;
                    return o < 0 ? null : BoardsQaTests.pick(d, o);
                }) {
                    @Override public synchronized JsonObject onMessage(JsonObject m) {
                        JsonObject s = m.getAsJsonObject("state"), p = s == null ? null : player(s, "Bob");
                        int in = 0;
                        if (p != null) for (String who : new String[] { "You", "Bob", "Carol" }) if (player(s, who) != null && !player(s, who).has("eliminated")) in++;
                        if (in > 1 && !p.has("eliminated") && p.has("commanders") && p.get("commanders").toString().contains("Krenko")) {
                            String now = box(s, "Bob", true);
                            for (JsonElement e : p.getAsJsonArray("exile")) {
                                JsonObject c = e.getAsJsonObject();
                                if (yes(c, "faceDown")) now += ", a face-down card in exile";
                                if (c.has("commander") || "Krenko, Mob Boss".equals(ScriptPolicy.str(c, "name"))) now += " that is named";
                            }
                            if (in < 3) now += ", you have left";
                            if (!mine.contains(now)) mine.add(now);
                        }
                        return super.onMessage(m);
                    }
                };
                QueueChannel[] pair = QueueChannel.pair();
                b.server = pair[0];
                LiveTests.runClient(pair[1], b);
                seats.add(new LiveGame.Seat(name, LiveTests.MUTANT_MENACE, pair[0]));
            }
            List<String> l = new ArrayList<>(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true",
                    "p0hand=Gonti, Lord of Luxury;Ornithopter", "p1hand=Ornithopter", "p2hand=Ornithopter",
                    "p0library=" + LIB, "p1library=Krenko, Mob Boss|IsCommander;" + LIB, "p2library=" + LIB,
                    "p0battlefield=Swamp;Swamp;Swamp;Swamp", "p1battlefield=Wastes", "p2battlefield=Wastes"));
            for (int i = 0; i < 3; i++) l.add("p" + i + "life=40");
            JsonObject r = LiveGame.play(LiveTests.decksDir(), seats, 42, l, GameType.Commander, 0, 60);
            Thread.sleep(200);
            System.out.println("  " + leaver + " left first: " + read);
            String hidden = "Library, a face-down card in exile";
            if (r.has("timedOut")) wrong.add(leaver + " left first: time-out");
            if (!exiled[0] || !read.get("Carol").contains(hidden)) wrong.add("BOARD NOT REACHED: " + leaver + " left first: Krenko was never seen face down in exile");
            for (String who : new String[] { "Bob", "Carol" }) {
                for (String at : read.get(who)) if (!List.of("Library", hidden, hidden + ", you have left").contains(at)) wrong.add(leaver + " left first: " + who + " read " + at);
                if (leaver.equals("You") && !read.get(who).contains(hidden + ", you have left")) wrong.add("BOARD NOT REACHED: " + who + " got no board after you left");
            }
        }
        check(wrong.isEmpty(), String.join("; ", wrong));
    }

    /**
     * Bob, who reads everything he gets. Every zone change and turned card sends him a board at once, as a held-back update whose
     * 80 ms are over would. named = the kinds of messages that had the secret card's name in them.
     */
    static final class Spy extends BoardsQaTests.Bot {
        final String secret;
        final java.util.Set<String> named = new java.util.TreeSet<>();
        volatile boolean ended, early, resolving, faceDown, youRead;   // youRead = you can read it in exile at the end
        volatile boolean open;   // the secret card lay face up in an exile
        volatile int pushed, asked, masked;   // masked = the most face-down cards on your battlefield at once

        Spy(String secret) {
            super(d -> null);
            this.secret = secret;
        }

        @Override public synchronized JsonObject onMessage(JsonObject m) {
            String event = ScriptPolicy.str(m, "event");
            if ("TestEnd".equals(event)) ended = true;
            if (!ended) {
                JsonObject s = m.getAsJsonObject("state");
                if ("Test".equals(event)) pushed++;
                if (s != null && s.toString().contains("\"faceDown\":true")) faceDown = true;
                for (String who : s == null ? new String[0] : new String[] { "You", "Bob" }) {
                    JsonObject p = player(s, who);
                    if (p == null) continue;
                    if (p.has("exile") && find(p.getAsJsonArray("exile"), secret) != null) open = true;
                    int n = 0;
                    if (who.equals("You") && p.has("battlefield")) for (JsonElement e : p.getAsJsonArray("battlefield")) if (yes(e.getAsJsonObject(), "faceDown")) n++;
                    masked = Math.max(masked, n);
                }
                JsonObject read = m.deepCopy();
                if (s != null) player(read.getAsJsonObject("state"), "Bob").remove("hand");   // his own hand he may read
                if (read.toString().contains(secret)) {
                    named.add(event == null || event.isEmpty() ? ScriptPolicy.str(m, "type") : event);
                    if (s != null && !s.getAsJsonArray("stack").isEmpty()) resolving = true;
                }
                if ("TestAsk".equals(event) && asked++ == 0) early = !named.isEmpty();
            }
            return super.onMessage(m);
        }
    }

    /** Sends Bob the board at each of these events. */
    static final class Pusher {
        final Decider to;
        Pusher(Decider to) { this.to = to; }

        @com.google.common.eventbus.Subscribe
        public void on(forge.game.event.GameEvent e) {
            if (e instanceof forge.game.event.GameEventZone || e instanceof forge.game.event.GameEventCardChangeZone
                    || e instanceof forge.game.event.GameEventCardStatsChanged) to.pushState("Test");
        }
    }

    /**
     * You click these in order (each with an empty stack; "attack" = with the secret card or a Grizzly Bears, "masked" = nothing, wait
     * until you have a face-down card on the battlefield), pick the secret card when asked for one,
     * and answer the question about it with say ("Yes", "No", "cancel"; null = there is none). Returns what Bob could read.
     */
    private static Spy spied(String secret, String say, List<String> clicks, String... lines) throws Exception {
        List<String> l = new ArrayList<>(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true", "p0life=40", "p1life=40"));
        l.addAll(List.of(lines));
        for (String d : new String[] { "p0hand=", "p1hand=", "p0library=" + LIB, "p1library=" + LIB, "p0battlefield=Wastes", "p1battlefield=Wastes" })
            if (l.stream().noneMatch(x -> x.startsWith(d.substring(0, d.indexOf('=') + 1)))) l.add(d);
        java.util.Deque<String> todo = new java.util.ArrayDeque<>(clicks);
        Spy bob = new Spy(secret);
        BoardsQaTests.Bot[] me = { null };
        Decider[] his = { null };
        me[0] = new BoardsQaTests.Bot(d -> {
            if (his[0] == null) {
                Decider mine = Decider.forChannel(me[0].server);
                his[0] = Decider.forPlayer(mine.game(), mine.player().getOpponents().get(0));
                mine.game().subscribeToEvents(new Pusher(his[0]));
            }
            if (is(d, "priority")) {
                boolean empty = BoardsQaTests.stackEmpty(d);
                if ("masked".equals(todo.peek()) && bob.masked > 0) todo.poll();
                if (todo.isEmpty() && empty || BoardsQaTests.turn(d) > 1) {
                    for (String who : new String[] { "You", "Bob" }) if (find(player(d.getAsJsonObject("state"), who).getAsJsonArray("exile"), secret) != null) bob.youRead = true;
                    his[0].pushState("TestEnd");
                    return concede();
                }
                int o = empty && !List.of("attack", "masked").contains(todo.peek()) ? option(d, todo.peek()) : -1;
                if (o < 0) return null;
                todo.poll();
                return BoardsQaTests.pick(d, o);
            }
            if (is(d, "attack")) {
                if (!"attack".equals(todo.peek())) return null;
                todo.poll();
                int o = option(d, secret);
                return BoardsQaTests.pick(d, o < 0 ? option(d, "Grizzly Bears") : o);
            }
            JsonObject q = new JsonObject();
            for (java.util.Map.Entry<String, JsonElement> e : d.entrySet()) if (!e.getKey().equals("state") && !e.getKey().equals("log")) q.add(e.getKey(), e.getValue());
            if (!q.toString().contains(secret)) return null;
            if (say == null || !todo.isEmpty()) {
                int o = option(d, secret);
                return o < 0 ? null : BoardsQaTests.pick(d, o);
            }
            if (bob.asked > 0 && !say.equals("cancel")) return null;
            his[0].pushState("TestAsk");   // his board while you think about it
            for (int i = 0; i < 100 && bob.asked == 0; i++) try { Thread.sleep(20); } catch (InterruptedException e) { break; }
            int o = say.equals("cancel") ? CastBackTests.backOption(d) : BoardsQaTests.opt(d, say);
            return o < 0 ? null : BoardsQaTests.pick(d, o);
        });
        play(false, l, 90, me[0], bob);
        System.out.println("  " + clicks + ", " + secret + ", answer " + say + ": named to Bob in " + bob.named + ", face down seen " + bob.faceDown + ", boards " + bob.pushed + ", asked " + bob.asked + ", left " + todo);
        reached(todo.isEmpty(), secret + ": never offered: " + todo);
        reached(bob.pushed > 0 && bob.ended, secret + ": Bob was sent no boards in between");
        reached(say == null || bob.asked > 0, secret + ": you were never asked about it");
        return bob;
    }

    /** The first option that has this text anywhere (its label or its card), or -1. */
    private static int option(JsonObject d, String text) {
        // first by what the option itself says: another card's rules text can have the same words
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject().deepCopy();
            o.remove("card");
            if (o.toString().toLowerCase().contains(text.toLowerCase())) return o.get("id").getAsInt();
        }
        for (JsonElement e : d.getAsJsonArray("options")) if (e.toString().toLowerCase().contains(text.toLowerCase())) return e.getAsJsonObject().get("id").getAsInt();
        return -1;
    }

    /** FC8: whatever is sent in the middle of the move, a card exiled, manifested or cloaked face down isn't named in it. */
    static void faceDownMove() throws Exception {
        String dragon = "Shivan Dragon", top = "p0library=" + dragon + ";" + LIB;
        Object[][] cases = {   // the secret card, what you click, the board
            { dragon, "Cast Gonti", "p0hand=Gonti, Lord of Luxury", "p0battlefield=Swamp;Swamp;Swamp;Swamp", "p1library=" + dragon + ";" + LIB },
            { dragon, "Necropotence", "p0battlefield=Necropotence;Wastes", top },
            { dragon, "Mosswort Bridge", "p0hand=Mosswort Bridge", top },
            { "Behold the Multiverse", "Foretell", "p0hand=Behold the Multiverse", "p0battlefield=Island;Island" },
            { dragon, "Soul Summons", "p0hand=Soul Summons", "p0battlefield=Plains;Plains", top },
            { dragon, "Cryptic Coat", "p0hand=Cryptic Coat", "p0battlefield=Island;Island;Island", top },
        };
        List<String> wrong = new ArrayList<>();
        for (Object[] c : cases) {
            String[] lines = java.util.Arrays.copyOfRange(c, 2, c.length, String[].class);
            try {
                Spy bob = spied((String) c[0], null, List.of((String) c[1]), lines);
                if (!bob.named.isEmpty()) wrong.add(c[1] + ": Bob could read " + c[0] + " in " + bob.named);
                if (!bob.faceDown) wrong.add("BOARD NOT REACHED: " + c[1] + ": Bob never saw a face-down card");
            } catch (AssertionError e) {
                wrong.add(c[1] + ": " + e.getMessage());
            }
        }
        check(wrong.isEmpty(), String.join("; ", wrong));
        Spy bob = spied(dragon, null, List.of("Light Up the Stage"), "p0hand=Light Up the Stage", "p0battlefield=Mountain;Mountain;Mountain", top);
        check(bob.resolving && bob.named.contains("Test"), "exiled face up it is there at once, while the spell still resolves: " + bob.named);
    }

    /**
     * FC8: four cards whose scripts forgot "face down". Needs engine/patches' scripts in place of the packed ones: in the merged tree
     * run the body through RowsEngineTests.patched(..., "s/scroll_rack", "a/apple_of_eden_isu_relic", "b/become_anonymous",
     * "j/jeskai_infiltrator").
     */
    static void scriptFaceDown() throws Exception {
        String dragon = "Shivan Dragon";
        Spy rack = spied(dragon, null, List.of("Scroll Rack"), "p0hand=" + dragon, "p0battlefield=Scroll Rack;Wastes;Wastes");
        check(rack.faceDown && rack.named.isEmpty(), "Scroll Rack: Bob sees a face-down card and can't read it: " + rack.faceDown + " " + rack.named);
        Spy apple = spied(dragon, null, List.of("Apple of Eden"), "p1hand=" + dragon, "p0battlefield=Apple of Eden, Isu Relic");
        check(apple.faceDown && apple.named.isEmpty(), "Apple of Eden: Bob isn't shown his own face-down card: " + apple.faceDown + " " + apple.named);
        check(apple.youRead, "you can read the card you may play");
        // the creature's name was public on the battlefield, but it is in the face-down pile too, and comes back with it
        Spy anonymous = spied("Grizzly Bears", null, List.of("Cast Become Anonymous"), "p0hand=Become Anonymous", "p0battlefield=Island;Island;Island;Island;Grizzly Bears");
        check(!anonymous.open, "Become Anonymous: the creature never lies face up in exile");
        check(anonymous.masked == 3, "Become Anonymous: it and two cards are cloaked: " + anonymous.masked);
        Spy monk = spied("Jeskai Infiltrator", null, List.of("attack", "masked"), "p0battlefield=Jeskai Infiltrator;Wastes");
        check(!monk.open, "Jeskai Infiltrator: it never lies face up in exile");
        check(monk.masked == 2, "Jeskai Infiltrator: it and one card are manifested: " + monk.masked);
    }

    /** FC7: "Do you want to play it?" about a card under Rabble Rousing or a hideaway land, and the modes of one cast with Gonti. */
    static void playHidden() throws Exception {
        String dragon = "Shivan Dragon", under = "p0exile=" + dragon + "|ExiledWith:801|FaceDown";
        String[] rabble = { "p0battlefield=Rabble Rousing|Id:801;" + BoardsQaTests.many("Grizzly Bears", 10), under };
        String[] bridge = { "p0battlefield=Mosswort Bridge|Id:801;Forest;Colossal Dreadmaw;Colossal Dreadmaw", under };
        Boards all = new Boards();
        for (Object[] c : new Object[][] { { "Rabble Rousing", "attack", rabble }, { "Mosswort Bridge", "You may play the exiled card", bridge } }) {
            all.at(c[0] + ", No", () -> {
                Spy bob = spied(dragon, "No", List.of((String) c[1]), (String[]) c[2]);
                reached(bob.faceDown, "Bob saw no face-down card");
                check(bob.named.isEmpty(), "after No nobody has read it: " + bob.named);
            });
            all.at(c[0] + ", Yes", () -> {
                Spy bob = spied(dragon, "Yes", List.of((String) c[1]), (String[]) c[2]);
                check(!bob.early, "not while you are asked");
                check(!bob.named.isEmpty(), "after Yes everybody sees it");
            });
        }
        all.at("Cryptic Command with Gonti, cancelled at its modes", () -> {
            Spy modes = spied("Cryptic Command", "cancel", List.of("Cast Gonti", "Cryptic Command"), "p0hand=Gonti, Lord of Luxury",
                    "p0battlefield=" + BoardsQaTests.many("Swamp", 8), "p1library=Cryptic Command;" + LIB);
            check(modes.named.isEmpty(), "a cast cancelled at its modes: nobody has read it: " + modes.named);
        });
        // the same for a commander: its box and its mark don't change for Bob while you are asked
        all.at("a commander in exile, asked about", () -> board(true, (g, you, bob) -> {
            Card krenko = you.getCommanders().get(0);
            you.setCommanderReplacementSuppressed(true);
            Card c = g.getAction().exile(krenko, null, null);
            c.turnFaceDown(true);
            String before = places(g, bob);
            check(!before.contains("Exile"), "Bob isn't told where it is: " + before);
            Card asked = forge.game.SecretExile.open(c, you);
            c.forceTurnFaceUp();
            check(places(g, bob).equals(before), "nothing changes for Bob: " + places(g, bob) + " / " + before);
            check(find(player(ViewJson.view(g, you), "You").getAsJsonArray("exile"), "Krenko, Mob Boss") != null, "you can read it");
            forge.game.SecretExile.close(asked);
            check(c.isFaceDown() && places(g, bob).equals(before), "nor after No: " + places(g, bob));
            c.forceTurnFaceUp();
            check(places(g, bob).contains("Krenko, Mob Boss\",\"types"), "turned face up for good he reads it: " + places(g, bob));
        }, "p0hand=Krenko, Mob Boss|IsCommander;Ornithopter"));
        all.end();
    }

    /** Your exile and commander boxes as this viewer gets them. */
    private static String places(Game g, Player viewer) {
        JsonObject you = player(ViewJson.view(g, viewer), "You");
        return you.get("exile") + " " + you.get("commanders");
    }

    /** E-10: the COMMANDER DAMAGE part of "Save log": Bob's manifested commander hit you for 2. */
    static void savedLog() throws Exception {
        board(true, (g, you, bob) -> {
            Card krenko = bob.getCommanders().get(0), mine = you.getCommanders().get(0);
            bob.addCommanderDamage(mine, 21);
            ViewJson.view(g, you);
            var sa = forge.game.ability.AbilityFactory.getAbility("DB$ Manifest", inPlay(bob, "Wastes"));
            sa.setActivatingPlayer(bob);
            sa.resolve();
            you.addCommanderDamage(krenko, 2);
            reached(bob.getCardsIn(ZoneType.Battlefield).anyMatch(c -> c.isFaceDown() && c.getId() == krenko.getId()), "Krenko isn't Bob's manifested card: " + krenko.getZone());
            String yours = "- Bob took 21 from Isamaru, Hound of Konda (your commander): lethal", his = "- You took 2 from Krenko, Mob Boss (Bob's commander)";
            List<String> during = CommanderTrack.savedDamage(g, "You", false, false), after = CommanderTrack.savedDamage(g, "You", false, true);
            check(during.equals(List.of(yours)), "during the game only what you know: " + during);
            check(after.size() == 2 && after.containsAll(List.of(yours, his)), "after the end all of it: " + after);
            for (Card c : bob.getCardsIn(ZoneType.Battlefield)) if (c.isFaceDown()) c.turnFaceUp(false, null);
            during = CommanderTrack.savedDamage(g, "You", false, false);
            check(during.size() == 2 && during.contains(his), "and during the game once he is face up: " + during);
        }, "p0battlefield=Isamaru, Hound of Konda|IsCommander;Wastes", "p1library=Krenko, Mob Boss|IsCommander;" + LIB);
    }

    /** CO-4: "taxLife" beside "tax" for Liesa, Shroud of Dusk, once she was cast; never for another commander. */
    static void taxLife() throws Exception {
        board(true, (g, you, bob) -> {
            Card liesa = you.getCommanders().get(0), krenko = bob.getCommanders().get(0);
            check(!commander(g, you, "You").has("taxLife"), "never cast: no tax: " + commander(g, you, "You"));
            for (int n = 1; n <= 2; n++) {
                you.incCommanderCast(liesa);
                bob.incCommanderCast(krenko);
                for (Player viewer : new Player[] { you, bob }) {
                    JsonObject box = commander(g, viewer, "You"), other = commander(g, viewer, "Bob");
                    check(box.has("taxLife") && box.get("taxLife").getAsInt() == 2 * n && box.get("tax").getAsInt() == 2 * n, "cast " + n + " times: " + box);
                    check(!other.has("taxLife") && other.get("tax").getAsInt() == 2 * n, "Krenko's tax is mana: " + other);
                }
            }
        }, "p0command=Liesa, Shroud of Dusk|IsCommander", "p1command=Krenko, Mob Boss|IsCommander");
    }

    /** A commander's place in this state, with its id when that is told. */
    private static String box(JsonObject state, String whose, boolean withId) {
        JsonObject b = player(state, whose).getAsJsonArray("commanders").get(0).getAsJsonObject();
        return ScriptPolicy.str(b, "zoneLabel") + (withId && b.has("id") ? " with its id" : "");
    }

    /** E-10, the opposite: exiled face up from your hand it is public; and a manifested commander that leaves the battlefield is shown. */
    static void secretEnds() throws Exception {
        Boards all = new Boards();
        all.at("exiled face up from your hand; face down, then turned up", () -> board(true, (g, you, bob) -> {
            you.setCommanderReplacementSuppressed(true);
            Card krenko = you.getCommanders().get(0);
            check("Hand".equals(box(ViewJson.view(g, bob), "You", true)), "in your hand: " + commander(g, bob, "You"));
            Card c = g.getAction().exile(g.getCardState(krenko), null, null);
            check("Exile with its id".equals(box(ViewJson.view(g, bob), "You", true)), "exiled face up from your hand, Bob sees it: " + commander(g, bob, "You"));
            c = g.getAction().moveToHand(c, null);
            check("Hand".equals(box(ViewJson.view(g, bob), "You", true)), "and back to your hand: " + commander(g, bob, "You"));
            // exiled face down, then turned up where it is
            c = g.getAction().exile(c, null, null);
            c.turnFaceDown(true);
            check("Hand".equals(box(ViewJson.view(g, bob), "You", true)), "exiled face down: " + commander(g, bob, "You"));
            c.turnFaceUp(false, null);
            check("Exile with its id".equals(box(ViewJson.view(g, bob), "You", true)), "turned face up there: " + commander(g, bob, "You"));
        }, "p0hand=Krenko, Mob Boss|IsCommander;Ornithopter"));
        for (String to : new String[] { "Hand", "Library", "Exile", "Graveyard" }) all.at("manifested, then to your " + to.toLowerCase(), () -> board(true, (g, you, bob) -> {
            you.setCommanderReplacementSuppressed(true);
            Card krenko = you.getCommanders().get(0);
            reached(you.getCardsIn(ZoneType.Library).get(0).getId() == krenko.getId(), "Krenko isn't on top of your library: " + krenko.getZone());
            check("Library".equals(box(ViewJson.view(g, bob), "You", true)), "on top of your library: " + commander(g, bob, "You"));
            var sa = forge.game.ability.AbilityFactory.getAbility("DB$ Manifest", inPlay(you, "Wastes"));
            sa.setActivatingPlayer(you);
            sa.resolve();
            reached(you.getCardsIn(ZoneType.Battlefield).anyMatch(k -> k.isFaceDown() && k.getId() == krenko.getId()), "Krenko isn't manifested: " + krenko.getZone());
            bob.addCommanderDamage(krenko, 2);
            check("Library".equals(box(ViewJson.view(g, bob), "You", true)), "manifested, Bob can't tell: " + commander(g, bob, "You"));
            check(player(ViewJson.view(g, bob), "Bob").getAsJsonArray("commanderDamage").isEmpty(), "nor whose damage it was");
            g.getAction().moveTo(ZoneType.valueOf(to), g.getCardState(krenko), null, null);
            String now = box(ViewJson.view(g, bob), "You", true), want = to + (to.equals("Exile") || to.equals("Graveyard") ? " with its id" : "");
            check(want.equals(now), "it left the battlefield, so Bob saw it: " + now + ", expected " + want);
            check(player(ViewJson.view(g, bob), "Bob").getAsJsonArray("commanderDamage").size() == 1, "and the damage counts for it now");
        }, "p0library=Krenko, Mob Boss|IsCommander;" + LIB));
        all.end();
    }

    // ------------------------------------------------------------------ commanders

    static void commanderBox() throws Exception {
        board(true, (g, you, bob) -> {
            Card akroma = you.getCommanders().get(0), kytheon = bob.getCommanders().get(0);
            check("Battlefield".equals(ScriptPolicy.str(commander(g, bob, "You"), "zoneLabel")), "Bob saw Akroma face up");
            inPlay(you, "Akroma, Angel of Fury").turnFaceDown(true);   // like Ixidron, in plain sight
            bob.addCommanderDamage(akroma, 2);
            you.addCommanderDamage(kytheon, 3);
            JsonObject box = commander(g, bob, "You");
            check("Akroma, Angel of Fury".equals(ScriptPolicy.str(box, "name")), "CO-8a: a face-down commander has a name: " + box);
            check("Battlefield, face down".equals(ScriptPolicy.str(box, "zoneLabel")), "and the box says it is face down: " + box);
            check("Akroma, Angel of Fury".equals(damageName(g, bob, "Bob")), "also in the damage list: " + damageName(g, bob, "Bob"));
            box = commander(g, you, "Bob");
            check("Kytheon, Hero of Akros".equals(ScriptPolicy.str(box, "name")), "CO-14: one name for a flipped commander: " + box);
            check(ScriptPolicy.str(box, "name").equals(damageName(g, you, "You")), "the same as in the damage list: " + damageName(g, you, "You"));
            check("Battlefield, as Gideon, Battle-Forged".equals(ScriptPolicy.str(box, "zoneLabel")), "with what it is now: " + box);
            check(box.get("id").getAsInt() == kytheon.getId() && "Battlefield".equals(ScriptPolicy.str(box, "zone")), "id and zone as before: " + box);
        }, "p0battlefield=Akroma, Angel of Fury|IsCommander;Wastes", "p1battlefield=Kytheon, Hero of Akros|IsCommander|Transformed|Counters:LOYALTY=3");
        board(true, (g, you, bob) -> {
            check("Battlefield".equals(ScriptPolicy.str(commander(g, you, "You"), "zoneLabel")), "a plain commander in play: " + commander(g, you, "You"));
            check("Command zone".equals(ScriptPolicy.str(commander(g, you, "Bob"), "zoneLabel")), "one in the command zone: " + commander(g, you, "Bob"));
            Card sak = inPlay(you, "Sakashima of a Thousand Faces"), bears = inPlay(you, "Grizzly Bears");
            sak.addCloneState(forge.game.card.CardFactory.getCloneStates(bears, sak, new forge.game.spellability.SpellAbility.EmptySa(sak)), g.getNextTimestamp());
            JsonObject box = commander(g, bob, "You");
            check("Sakashima of a Thousand Faces".equals(ScriptPolicy.str(box, "name")) && "Battlefield, as Grizzly Bears".equals(ScriptPolicy.str(box, "zoneLabel")),
                    "CO-15: a commander that copied Bears: " + box);
            sak.setController(bob, g.getNextTimestamp());
            g.getAction().controllerChangeZoneCorrection(sak);
            check("Battlefield (Bob's), as Grizzly Bears".equals(ScriptPolicy.str(commander(g, you, "You"), "zoneLabel")), "CO-16: stolen: " + commander(g, you, "You"));
            check("Battlefield (yours), as Grizzly Bears".equals(ScriptPolicy.str(commander(g, bob, "You"), "zoneLabel")), "Bob reads: " + commander(g, bob, "You"));
        }, "p0battlefield=Sakashima of a Thousand Faces|IsCommander;Grizzly Bears;Wastes", "p1command=Krenko, Mob Boss|IsCommander");
    }

    private static String damageName(Game g, Player viewer, String who) {
        return ScriptPolicy.str(player(ViewJson.view(g, viewer), who).getAsJsonArray("commanderDamage").get(0).getAsJsonObject(), "commander");
    }

    /** The box at the table, for you and for Bob, while you cast Krenko from the command zone, he dies and goes back there. */
    static void castBox() throws Exception {
        List<List<String>> read = List.of(new ArrayList<>(), new ArrayList<>());
        java.util.Deque<String> clicks = new java.util.ArrayDeque<>(List.of("Cast Krenko", "Cast Murder"));
        BoardsQaTests.Bot[] bots = new BoardsQaTests.Bot[2];
        for (int i = 0; i < 2; i++) {
            List<String> mine = read.get(i);
            boolean you = i == 0;
            bots[i] = new BoardsQaTests.Bot(d -> {
                if (!you) return null;
                if (d.has("commanderMove")) return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Yes"));
                if (is(d, "target")) return BoardsQaTests.pick(d, option(d, "Krenko"));
                if (!is(d, "priority") || !BoardsQaTests.stackEmpty(d)) return null;
                if (clicks.isEmpty()) return concede();
                int o = BoardsQaTests.opt(d, clicks.peek());
                if (o < 0) return BoardsQaTests.turn(d) > 1 ? concede() : null;
                clicks.poll();
                return BoardsQaTests.pick(d, o);
            }) {
                @Override public synchronized JsonObject onMessage(JsonObject m) {
                    JsonObject p = player(m.getAsJsonObject("state"), "You");
                    JsonArray all = p == null || p.has("eliminated") ? null : p.getAsJsonArray("commanders");
                    JsonObject b = all == null || all.isEmpty() ? null : all.get(0).getAsJsonObject();
                    if (b != null && ScriptPolicy.str(b, "name").startsWith("Krenko")) {
                        String now = ScriptPolicy.str(b, "zoneLabel") + ", cast " + b.get("timesCast") + ", tax " + b.get("tax");
                        if (mine.isEmpty() || !mine.get(mine.size() - 1).equals(now)) mine.add(now);
                    }
                    return super.onMessage(m);
                }
            };
        }
        play(true, List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true", "p0life=40", "p1life=40",
                "p0command=Krenko, Mob Boss|IsCommander", "p0hand=Murder", "p1hand=", "p0library=" + LIB, "p1library=" + LIB,
                "p0battlefield=Mountain;Mountain;Mountain;Mountain;Swamp;Swamp;Swamp", "p1battlefield=Wastes"), 60, bots[0], bots[1]);
        System.out.println("  you read " + read.get(0) + "\n  Bob read " + read.get(1));
        reached(clicks.isEmpty(), "Krenko was not cast and murdered: left " + clicks);
        for (List<String> r : read) {
            int field = r.indexOf("Battlefield, cast 1, tax 2");
            check(r.get(0).equals("Command zone, cast 0, tax 0") && field > 0 && r.lastIndexOf("Command zone, cast 1, tax 2") > field,
                    "command zone, battlefield with the tax, command zone again: " + r);
        }
        // Bob is asked nothing while Krenko is on the stack, so he may get no board then; rowsCounteredShown covers what he reads there
    }

    /** CO-3a, CO-3b: Brokkos mutates onto Grizzly Bears, then you Murder him. */
    static void mutated() throws Exception {
        List<String> labels = new ArrayList<>();
        JsonObject asked = mutatedDies("Brokkos, Apex of Forever", "", "", labels);
        check("Battlefield".equals(labels.get(0)), "CO-3a: the box while he is on the battlefield: " + labels);
        check(asked != null, "CO-3b: you were asked about the command zone");
        String prompt = ScriptPolicy.str(asked, "prompt");
        check(asked.has("commanderMove") && prompt.startsWith("Put your commander Brokkos, Apex of Forever into the command zone? It is in your graveyard now."),
                "in plain words: " + prompt);
    }

    /** The commander mutated onto Grizzly Bears, and Forge reports the Bears as the creature that died. */
    static void mutatedReturns() throws Exception {
        String[][] cases = {   // commander, your card, Bob's card, what No means; none of it is a reason to keep it, so not "important"
            { "Brokkos, Apex of Forever", "", ";Grave Betrayal", "It stays in your graveyard, and Bob can return it to the battlefield under their control." },
            { "Otrimi, the Ever-Playful", ";Valkyrie's Call", "", "It stays in your graveyard." },   // only the Bears come back
        };
        List<String> bad = new ArrayList<>();
        for (String[] c : cases) {
            JsonObject asked = mutatedDies(c[0], c[1], c[2], new ArrayList<>());
            String no = asked == null ? "not asked" : ScriptPolicy.str(asked, "ifNot");
            boolean important = asked != null && asked.has("important");
            System.out.println("  " + c[0] + c[1] + c[2] + ": important=" + important + " ifNot=" + no);
            if (important || !no.equals(c[3])) bad.add(c[0] + c[1] + c[2] + ": important=" + important + " " + no);
        }
        check(bad.isEmpty(), "a mutated commander that dies: " + bad);
    }

    /** Your commander mutates onto Grizzly Bears, then you Murder it: the question about the command zone, or null. mine, theirs: ";card" more. */
    private static JsonObject mutatedDies(String commander, String mine, String theirs, List<String> labels) throws Exception {
        String shortName = commander.replaceAll(",.*", "");
        JsonObject[] asked = { null };
        boolean[] mutated = { false }, killed = { false };
        BoardsQaTests.Bot you = new BoardsQaTests.Bot(d -> {
            if (asked[0] != null) return concede();
            if (is(d, "priority") && !mutated[0] && BoardsQaTests.opt(d, "Mutate") >= 0) { mutated[0] = true; return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Mutate")); }
            if (is(d, "target")) {   // its Cancel is option 0: never that one
                int o = Math.max(BoardsQaTests.opt(d, "Grizzly Bears"), BoardsQaTests.opt(d, shortName));
                return o < 0 ? null : BoardsQaTests.pick(d, o);
            }
            if (is(d, "priority") && mutated[0] && BoardsQaTests.stackEmpty(d)) {
                labels.add(ScriptPolicy.str(player(d.getAsJsonObject("state"), "You").getAsJsonArray("commanders").get(0).getAsJsonObject(), "zoneLabel"));
                if (!killed[0] && BoardsQaTests.opt(d, "Cast Murder") >= 0) { killed[0] = true; return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Cast Murder")); }
                return concede();
            }
            if (killed[0] && is(d, "confirm") && ScriptPolicy.str(d, "prompt").contains("command zone")) { asked[0] = d; return concede(); }
            return null;
        });
        play(true, List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true", "p0life=40", "p1life=40",
                "p0command=" + commander + "|IsCommander", "p0hand=Murder", "p0library=" + LIB, "p1library=" + LIB, "p1hand=",
                "p0battlefield=Grizzly Bears;Forest;Forest;Forest;Forest;Forest;Forest;Island;Island;Island;Swamp;Swamp;Swamp" + mine, "p1battlefield=Wastes" + theirs),
                60, you, new BoardsQaTests.Bot(d -> null));
        System.out.println("  boxes " + labels + ", asked " + (asked[0] == null ? null : ScriptPolicy.str(asked[0], "prompt")));
        reached(mutated[0] && killed[0], shortName + " didn't mutate or wasn't murdered: " + mutated[0] + ", " + killed[0]);
        return asked[0];
    }

    /** CO-5, CO-11, CO-18: which companions a game offers, what the log says, the words of its ability. */
    static void companion() throws Exception {
        String[][] cases = {   // commander, companion, the rest of the deck, offered?
            { "Teysa Karlov", "Lurrus of the Dream-Den", "50 Plains\n49 Swamp", "no" },
            { "Rakdos, Lord of Riots", "Obosh, the Preypiercer", "50 Mountain\n49 Swamp", "no" },
            { "Trostani, Selesnya's Voice", "Kaheera, the Orphanguard", "50 Plains\n49 Forest", "no" },
            { "Progenitus", "Jegantha, the Wellspring", "50 Plains\n49 Forest", "no" },
            { "Isamaru, Hound of Konda", "Lurrus of the Dream-Den", "99 Plains", "yes" },
            { "Zurgo Bellstriker", "Obosh, the Preypiercer", "99 Mountain", "yes" },
            { "Arahbo, Roar of the World", "Kaheera, the Orphanguard", "50 Plains\n49 Forest", "yes" },
            { "Isamaru, Hound of Konda", "Jegantha, the Wellspring", "99 Plains", "yes" },
            { "Isamaru, Hound of Konda", "Lurrus of the Dream-Den", "98 Plains\n1 Serra Angel", "no" },
        };
        List<String> wrong = new ArrayList<>();
        for (String[] c : cases) {
            forge.deck.Deck deck = DeckImport.parse("c", "Commander\n1 " + c[0] + "\n\nCompanion\n1 " + c[1] + "\n\nDeck\n" + c[2], true).deck();
            boolean[] offered = { false };
            String[] ability = { "" }, price = { "" };
            StringBuilder told = new StringBuilder();
            BoardsQaTests.Bot[] b = { null, null };
            b[0] = new BoardsQaTests.Bot(d -> {
                if (is(d, "priority")) {   // never clicked here: without {3} the same question would only come back
                    for (JsonElement e : d.getAsJsonArray("options")) {
                        JsonObject o = e.getAsJsonObject();
                        if (o.has("card") && c[1].equals(ScriptPolicy.str(o.getAsJsonObject("card"), "name"))) {
                            price[0] = (o.has("affordable") && !o.get("affordable").getAsBoolean() ? "shown as not payable: " : "looks payable: ") + ScriptPolicy.str(o, "label");
                            return concede();
                        }
                    }
                    return BoardsQaTests.turn(d) > 2 ? concede() : null;
                }
                if (!offered[0]) for (JsonElement e : d.getAsJsonArray("options")) if (!e.getAsJsonObject().has("button") && ScriptPolicy.str(e.getAsJsonObject(), "label").contains(c[1])) {
                    offered[0] = true;
                    return BoardsQaTests.pick(d, e.getAsJsonObject().get("id").getAsInt());
                }
                if (!is(d, "mulligan") || !d.has("state")) return null;
                Decider dec = Decider.forChannel(b[0].server);
                for (Card k : dec.player().getCardsIn(ZoneType.Command)) if (k.getName().equals(c[1])) {
                    dec.game().getAction().checkStaticAbilities(false);
                    for (forge.game.spellability.SpellAbility sa : k.getSpellAbilities()) ability[0] += sa.getDescription() + " ";
                }
                return null;
            });
            b[1] = new BoardsQaTests.Bot(d -> is(d, "priority") || is(d, "mulligan") && BoardsQaTests.turn(d) > 0 ? concede() : null) {
                @Override public synchronized JsonObject onMessage(JsonObject m) {
                    if (m.has("log")) told.append(m.get("log"));
                    return super.onMessage(m);
                }
            };
            List<LiveGame.Seat> seats = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                QueueChannel[] pair = QueueChannel.pair();
                b[i].server = pair[0];
                LiveTests.runClient(pair[1], b[i]);
                seats.add(i == 0 ? new LiveGame.Seat("You", "c", pair[0], deck) : new LiveGame.Seat("Bob", LiveTests.MUTANT_MENACE, pair[0]));
            }
            LiveGame.play(LiveTests.decksDir(), seats, 42, null, GameType.Commander, 2, 60);
            Thread.sleep(200);
            System.out.println("  " + c[1] + " with " + c[0] + ": offered " + offered[0] + "; its {3} in turn 1: " + price[0] + "; deck check " + CompanionCheck.problems(deck));
            if (c[3].equals("yes") && price[0].isEmpty()) wrong.add("BOARD NOT REACHED: " + c[1] + "'s {3} was never listed");
            if (price[0].startsWith("looks payable")) wrong.add("CO-11: turn 1, at most one land: " + price[0]);
            String what = c[1] + " with " + c[0] + (c[2].contains("Serra") ? " and Serra Angel" : "");
            if (offered[0] != c[3].equals("yes")) wrong.add("CO-5: " + what + (offered[0] ? " was offered" : " was not offered"));
            boolean said = told.toString().contains("You revealed " + c[1] + " as a companion");
            if (said != offered[0]) wrong.add("CO-18: " + what + ": Bob's log " + (said ? "says it" : "doesn't say it"));
            if (offered[0] && !ability[0].contains("into your hand")) wrong.add("CO-11: " + ability[0]);
            if (CompanionCheck.problems(deck).isEmpty() != c[3].equals("yes")) wrong.add("CO-7: " + what + ": " + CompanionCheck.problems(deck));
        }
        payForCompanion(wrong);
        check(wrong.isEmpty(), String.join("; ", wrong));
    }

    /**
     * CO-11: {3} puts the companion into your hand, once, in your own main phase with an empty stack (CR 116.2g). You play a Plains
     * each turn and click it once, when it first looks payable; then you play on for two turns of yours to see that it doesn't come back.
     */
    private static void payForCompanion(List<String> wrong) throws Exception {
        String lurrus = "Lurrus of the Dream-Den";
        forge.deck.Deck deck = DeckImport.parse("c", "Commander\n1 Isamaru, Hound of Konda\n\nCompanion\n1 " + lurrus + "\n\nDeck\n99 Plains", true).deck();
        List<String> early = new ArrayList<>(), again = new ArrayList<>();
        int[] clicked = { 0, 0 }, tapped = { -1 }, later = { 0 };   // clicked: turn, Plains in play
        boolean[] inHand = { false };
        BoardsQaTests.Bot[] b = { null, null };
        b[0] = new BoardsQaTests.Bot(d -> {
            if (!d.has("state")) return null;
            if (!is(d, "priority")) {
                if (is(d, "mulligan") || is(d, "payMana")) return null;
                for (JsonElement e : d.getAsJsonArray("options")) {   // "choose a companion", before the game
                    JsonObject o = e.getAsJsonObject();
                    if (clicked[0] == 0 && !o.has("button") && ScriptPolicy.str(o, "label").contains(lurrus)) return BoardsQaTests.pick(d, o.get("id").getAsInt());
                }
                return null;
            }
            JsonObject s = d.getAsJsonObject("state"), you = player(s, "You");
            final int turn = BoardsQaTests.turn(d);
            int plains = 0, offer = -1, land = -1;
            for (JsonElement e : you.getAsJsonArray("battlefield")) if ("Plains".equals(ScriptPolicy.str(e.getAsJsonObject(), "name"))) plains++;
            for (JsonElement e : d.getAsJsonArray("options")) {
                JsonObject o = e.getAsJsonObject();
                String label = ScriptPolicy.str(o, "label");
                if (label.startsWith("Play Plains")) land = o.get("id").getAsInt();
                if (!label.contains("Companion - Put")) continue;
                if (!o.has("affordable") || o.get("affordable").getAsBoolean()) offer = o.get("id").getAsInt();
                if (clicked[0] > 0) again.add("turn " + turn + ": " + label);
            }
            String when = "turn " + turn + " of " + ScriptPolicy.str(s, "activePlayer") + ", " + BoardsQaTests.phase(d) + ", " + plains + " Plains";
            boolean now = "You".equals(ScriptPolicy.str(s, "activePlayer")) && BoardsQaTests.phase(d).toUpperCase().startsWith("MAIN") && BoardsQaTests.stackEmpty(d);
            if (offer >= 0 && (!now || plains < 3)) early.add(when);
            if (clicked[0] > 0) {
                if (turn > clicked[0] && now) later[0] = turn - clicked[0];
                if (later[0] >= 4 || turn > clicked[0] + 5) return concede();
            } else if (land < 0 && offer >= 0 && now && plains >= 3) {
                clicked[0] = turn;
                clicked[1] = plains;
                // read from the game as this turn ends: with nothing left to pay for you may not be asked again
                Decider dec = Decider.forChannel(b[0].server);
                Game g = dec.game();
                Player me = dec.player();
                g.subscribeToEvents(new Object() {
                    @com.google.common.eventbus.Subscribe
                    public void on(forge.game.event.GameEventTurnPhase e) {
                        if (e.phase() != forge.game.phase.PhaseType.END_OF_TURN || g.getPhaseHandler().getTurn() != turn) return;
                        tapped[0] = (int) me.getCardsIn(ZoneType.Battlefield).stream().filter(c -> c.getName().equals("Plains") && c.isTapped()).count();
                        inHand[0] = me.getCardsIn(ZoneType.Hand).anyMatch(c -> c.getName().equals(lurrus));
                    }
                });
                return BoardsQaTests.pick(d, offer);
            } else if (turn > 12) return concede();
            return land >= 0 ? BoardsQaTests.pick(d, land) : null;
        });
        b[1] = new BoardsQaTests.Bot(d -> null);   // passes
        List<LiveGame.Seat> seats = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            QueueChannel[] pair = QueueChannel.pair();
            b[i].server = pair[0];
            LiveTests.runClient(pair[1], b[i]);
            seats.add(i == 0 ? new LiveGame.Seat("You", "c", pair[0], deck) : new LiveGame.Seat("Bob", LiveTests.MUTANT_MENACE, pair[0]));
        }
        LiveGame.play(LiveTests.decksDir(), seats, 42, null, GameType.Commander, 16, 60);
        Thread.sleep(200);
        System.out.println("  " + lurrus + ", {3} paid: clicked in turn " + clicked[0] + " with " + clicked[1] + " Plains; then " + tapped[0] + " tapped, in hand " + inHand[0]
                + "; watched " + later[0] + " turns more; offered at the wrong time " + early + ", offered again " + again);
        if (clicked[0] == 0) wrong.add("BOARD NOT REACHED: " + lurrus + " never looked payable in your main phase with three Plains");
        else {
            if (clicked[1] != 3) wrong.add("CO-11: {3} was first offered with " + clicked[1] + " Plains, not 3");
            if (!inHand[0]) wrong.add("CO-11: {3} paid, but " + lurrus + " isn't in your hand");
            if (tapped[0] < 0) wrong.add("BOARD NOT REACHED: the turn you paid in never came to its end step");
            else if (tapped[0] != 3) wrong.add("CO-11: " + tapped[0] + " Plains tapped for {3}");
            if (later[0] < 4) wrong.add("BOARD NOT REACHED: you weren't asked in the main phases of your next two turns");
        }
        if (!early.isEmpty()) wrong.add("CO-11: offered when it can't be used: " + early);
        if (!again.isEmpty()) wrong.add("CO-11: offered again after it was used: " + again);
    }

    /** CO-7: what the deck check can say about a companion. */
    static void companionCheck() throws Exception {
        LiveGame.initForge();
        String[][] cases = {   // commander, companion, deck, the line (null = nothing to say)
            { "Isamaru, Hound of Konda", "Lurrus of the Dream-Den", "98 Plains\n1 Serra Angel", "Lurrus of the Dream-Den can't be your companion: Serra Angel doesn't fit its rule." },
            { "Teysa Karlov", "Lurrus of the Dream-Den", "99 Plains", "Lurrus of the Dream-Den can't be your companion: Teysa Karlov doesn't fit its rule." },
            { "Isamaru, Hound of Konda", "Lurrus of the Dream-Den", "98 Plains\n1 Wrath of God", null },   // not a permanent
            { "Isamaru, Hound of Konda", "Yorion, Sky Nomad", "99 Plains", "Yorion, Sky Nomad can't be your companion: it needs a deck of at least 120 cards." },
            { "Isamaru, Hound of Konda", "Jegantha, the Wellspring", "98 Plains\n1 Counterspell", "Jegantha, the Wellspring can't be your companion: Counterspell doesn't fit its rule." },
            { "Isamaru, Hound of Konda", "Jegantha, the Wellspring", "98 Plains\n1 Serra Avenger", "Jegantha, the Wellspring can't be your companion: Serra Avenger doesn't fit its rule." },
            { "Isamaru, Hound of Konda", "Jegantha, the Wellspring", "98 Plains\n1 Sol Ring", null },
            { "Krenko, Mob Boss", "Lutri, the Spellchaser", "99 Mountain", "Lutri, the Spellchaser is banned as a companion in Commander." },
            { "Isamaru, Hound of Konda", "Umori, the Collector", "98 Plains\n1 Grizzly Bears", null },
            { "Isamaru, Hound of Konda", "Umori, the Collector", "98 Plains\n1 Sol Ring", "Umori, the Collector can't be your companion: your nonland cards don't all share a card type." },
            { "Isamaru, Hound of Konda", "Keruga, the Macrosage", "99 Plains", "Keruga, the Macrosage can't be your companion: Isamaru, Hound of Konda doesn't fit its rule." },
            { "Isamaru, Hound of Konda", "Zirda, the Dawnwaker", "98 Plains\n1 Grizzly Bears", "Zirda, the Dawnwaker can't be your companion: Isamaru, Hound of Konda doesn't fit its rule." },
            { "Krenko, Mob Boss", "Zirda, the Dawnwaker", "98 Mountain\n1 Sol Ring", null },
            { "Arahbo, Roar of the World", "Kaheera, the Orphanguard", "98 Forest\n1 Woodland Changeling", null },   // every creature type (CR 702.73a)
            { "Arahbo, Roar of the World", "Kaheera, the Orphanguard", "98 Forest\n1 Grizzly Bears", "Kaheera, the Orphanguard can't be your companion: Grizzly Bears doesn't fit its rule." },
            { "Isamaru, Hound of Konda", "Serra Angel", "99 Plains", null },   // no companion at all
        };
        List<String> wrong = new ArrayList<>();
        for (String[] c : cases) {
            List<CompanionCheck.Problem> p = CompanionCheck.problems(
                    DeckImport.parse("c", "Commander\n1 " + c[0] + "\n\nCompanion\n1 " + c[1] + "\n\nDeck\n" + c[2], true).deck());
            boolean ok = c[3] == null ? p.isEmpty() : p.size() == 1 && p.get(0).text().equals(c[3]);
            String line = c[1] + ", " + c[0] + ", " + c[2].replace("\n", ", ") + ": " + p;
            System.out.println("  " + (ok ? "ok: " : "WRONG: ") + line);
            if (!ok) wrong.add(line);
        }
        check(wrong.isEmpty(), String.join("; ", wrong));
    }

    /** CO-6: Clara Oswald's chosen colour is in her identity, so Command Tower makes it. */
    static void chosenColour() throws Exception {
        board(true, (g, you, bob) -> {
            check(you.getCommanderColorID().hasGreen(), "green was chosen for Clara: " + you.getCommanderColorID());
            String makes = String.valueOf(seen(g, you, "You", "battlefield", "Command Tower").get("produces"));
            check(makes.contains("\"G\"") && makes.contains("\"U\"") && !makes.contains("\"B\""), "Command Tower makes green and the Doctor's colours, not black: " + makes);
            Card clara = you.getCommanders().stream().filter(c -> c.getName().equals("Clara Oswald")).findFirst().orElseThrow();
            g.getAction().moveTo(ZoneType.Battlefield, g.getCardState(clara), null, forge.game.ability.AbilityKey.newMap());
            check(you.getCommanderColorID().hasGreen(), "also once she is on the battlefield");
            check(!bob.getCommanderColorID().hasGreen(), "Krenko's identity is as printed: " + bob.getCommanderColorID());
        }, "p0command=Clara Oswald|IsCommander|ChosenColor:green;The Tenth Doctor|IsCommander", "p0battlefield=Command Tower;Wastes",
           "p1command=Krenko, Mob Boss|IsCommander");
    }

    // ------------------------------------------------------------------ the table's other facts

    /** B90: a library top that is revealed to you, and only then. */
    static void topCard() throws Exception {
        board(false, (g, you, bob) -> {
            JsonObject b = player(ViewJson.view(g, you), "Bob");
            String top = bob.getCardsIn(ZoneType.Library).get(0).getName();
            check(b.has("topCard") && top.equals(ScriptPolicy.str(b.getAsJsonObject("topCard"), "name")), "Goblin Spy: you see Bob's top card " + top + ": " + b.get("topCard"));
            String other = top.equals("Serra Angel") ? "Air Elemental" : "Serra Angel";
            check(!ViewJson.view(g, you).toString().contains(other), "and nothing below it");
            check(!player(ViewJson.view(g, bob), "You").has("topCard"), "Bob doesn't see yours");
            check(!player(ViewJson.view(g, bob), "Bob").has("topCard"), "his own is \"nextDraw\"");
            g.getAction().moveToGraveyard(inPlay(bob, "Goblin Spy"), null);
            g.getAction().checkStaticAbilities();
            check(!player(ViewJson.view(g, you), "Bob").has("topCard") && !ViewJson.view(g, you).toString().contains(top), "without the Spy it is hidden again");
        }, "p1battlefield=Goblin Spy", "p1library=Serra Angel;Air Elemental");
    }

    /** D27: prevention shields, "your life total can't change", protection from everything. */
    static void shields() throws Exception {
        Boards all = new Boards();
        all.at("Bandage and Mending Hands", () -> board(false, (g, you, bob) -> {
            JsonObject me = player(ViewJson.view(g, bob), "You");
            check(me.has("preventNext") && me.get("preventNext").getAsInt() == 1, "Bandage on you: the next 1 damage: " + me.get("preventNext"));
            for (String k : new String[] { "lifeCant", "keywords" }) check(!me.has(k), "no " + k + " yet: " + me.get(k));
            check(!player(ViewJson.view(g, you), "Bob").has("preventNext"), "Bob has no shield");
            JsonObject bears = seen(g, bob, "You", "battlefield", "Grizzly Bears");
            check(bears.has("preventNext") && bears.get("preventNext").getAsInt() == 4, "Mending Hands on the Bears: 4: " + bears.get("preventNext"));
            check(!seen(g, bob, "You", "battlefield", "Hill Giant").has("preventNext"), "nothing on the Giant");
        }, "p0battlefield=Grizzly Bears|Id:801;Hill Giant;Wastes", "p0hand=Ornithopter", "p0precast=Bandage->human;Mending Hands->801"));
        all.at("Teferi's Protection", () -> board(false, (g, you, bob) -> {
            forge.game.spellability.SpellAbility spell = you.getCardsIn(ZoneType.Hand).stream().filter(c -> c.getName().equals("Teferi's Protection")).findFirst().orElseThrow().getFirstSpellAbility();
            spell.setActivatingPlayer(you);
            forge.game.ability.AbilityUtils.resolve(spell);   // all its parts (a set-up's "precast" only does the first)
            reached(!you.getKeywords().isEmpty() && inPlayPhased(you, "Grizzly Bears"), "Teferi's Protection did only a part: " + you.getKeywords());
            JsonObject me = player(ViewJson.view(g, bob), "You");
            check("[\"lose\",\"gain\"]".equals(String.valueOf(me.get("lifeCant"))), "your life total can't change: " + me.get("lifeCant"));
            check(String.valueOf(me.get("keywords")).contains("\"Protection from everything\""), "protection from everything: " + me.get("keywords"));
            check(me.has("phasedOut") && me.getAsJsonArray("battlefield").isEmpty(), "and your board is phased out: " + me.get("phasedOut"));
            JsonObject b = player(ViewJson.view(g, you), "Bob");
            check(!b.has("lifeCant") && !b.has("keywords") && !b.has("phasedOut"), "Bob has none of it");
        }, "p0battlefield=Grizzly Bears;Wastes", "p0hand=Ornithopter;Teferi's Protection"));
        all.end();
    }

    private static boolean inPlayPhased(Player p, String name) {
        for (Card c : p.getCardsIn(ZoneType.Battlefield, false)) if (c.getName().equals(name)) return c.isPhasedOut();
        return false;
    }

    /** D37, D38: Forge's own markup in keywords and rules text. */
    static void cardText() throws Exception {
        board(false, (g, you, bob) -> {
            JsonObject k = seen(g, you, "You", "battlefield", "White Knight");
            check(k.get("keywords").toString().contains("\"Protection from black\""), "White Knight: " + k.get("keywords"));
            JsonObject s = seen(g, you, "You", "battlefield", "The Seriema");
            String text = ScriptPolicy.str(s, "text");
            check(!text.contains(",,,") && text.contains("Flying\nOther tapped legendary creatures"), "The Seriema: " + text);
            check(!ScriptPolicy.str(seen(g, you, "You", "battlefield", "Kargan Dragonlord"), "text").contains(",,,"), "Kargan Dragonlord");
            Card animate = you.getCardsIn(ZoneType.Graveyard).get(0);   // in play it would need a card in a graveyard to enchant (CR 704.5m)
            check("Enchant creature put onto the battlefield with Animate Dead".equals(CardMarks.keyword("Enchant creature put onto the battlefield with CARDNAME", animate)), "Animate Dead");
            check("Flying".equals(CardMarks.keyword("Flying", animate)), "an ordinary keyword stays");
        }, "p0battlefield=White Knight;The Seriema;Kargan Dragonlord;Grizzly Bears;Wastes", "p0graveyard=Animate Dead");
    }

    /** D36: Chandra leaves while Hill Giant attacks her. */
    static void attackedLeft() throws Exception {
        String[] before = { null }, after = { null };
        BoardsQaTests.Bot[] me = { null };
        me[0] = new BoardsQaTests.Bot(d -> {
            if (after[0] != null) return concede();
            if (is(d, "attack")) return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "attacks Chandra"));
            if (!is(d, "priority") || !BoardsQaTests.phase(d).equals("COMBAT_DECLARE_ATTACKERS")) return null;
            Decider dec = Decider.forChannel(me[0].server);
            before[0] = ViewJson.view(dec.game(), dec.player()).get("combat").toString();
            dec.game().getAction().moveToGraveyard(inPlay(dec.player().getOpponents().get(0), "Chandra Nalaar"), null);
            after[0] = ViewJson.view(dec.game(), dec.player()).get("combat").toString();
            return concede();
        });
        play(false, List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true", "p0life=20", "p1life=20", "p0hand=Shock",
                "p1hand=", "p0battlefield=Hill Giant;Mountain", "p1battlefield=Chandra Nalaar|Counters:LOYALTY=6", "p0library=" + LIB, "p1library=" + LIB),
                60, me[0], new BoardsQaTests.Bot(d -> null));
        check(before[0] != null && before[0].contains("Chandra Nalaar") && before[0].contains("attackingId"), "attacking Chandra: " + before[0]);
        check(after[0].contains("Hill Giant") && !after[0].contains("Nothing>") && !after[0].contains("attackingId") && after[0].contains("\"attacking\":\"nothing\""),
                "Chandra is gone, the Giant still attacks: " + after[0]);
    }

    /** The block screen's "who dies": what each side's damage to the other comes to is what Forge then deals. */
    static void blockDamage() throws Exception {
        Object[][] cases = {   // Bob's, yours, attacker, blocker, hitBlocker, hitAttacker, dealt to the blocker, to the attacker, one more line
            { "Hill Giant", "Craw Wurm", "Hill Giant", "Craw Wurm", null, null, 3, 6, null },
            { "Craw Wurm;Gratuitous Violence", "Wall of Omens", "Craw Wurm", "Wall of Omens", "[6,12,12]", null, 12, 0, null },
            { "Craw Wurm", "Hill Giant;Gratuitous Violence", "Craw Wurm", "Hill Giant", null, "[3,6,6]", 6, 6, null },
            { "Craw Wurm;Furnace of Rath", "Hill Giant", "Craw Wurm", "Hill Giant", "[6,12,12]", "[3,6,6]", 12, 6, null },
            { "Walking Corpse", "White Knight", "Walking Corpse", "White Knight", "[2,0,0]", null, 0, 2, null },
            { "Craw Wurm", "Cho-Manno, Revolutionary", "Craw Wurm", "Cho-Manno, Revolutionary", "[6,0,0]", null, 0, 2, null },
            { "Hill Giant;Torbran, Thane of Red Fell", "Wall of Omens", "Hill Giant", "Wall of Omens", "[3,5,5]", null, 5, 0, null },
            { "Craw Wurm", "Wall of Omens;Doran, the Siege Tower|Tapped", "Craw Wurm", "Wall of Omens", "[4,4,4]", "[4,4,4]", 4, 4, null },
            { "Craw Wurm", "Wall of Omens|Id:801", "Craw Wurm", "Wall of Omens", "[6,6,5]", null, 5, 0, "p0precast=Bandage->801" },
            // double strike and trample (Fireshrieker): 4 of the first 6 kill the Wall, doubled; the second hit is all yours
            { "Colossal Dreadmaw|Id:801;Fireshrieker|AttachedTo:801;Gratuitous Violence", "Wall of Omens", "Colossal Dreadmaw", "Wall of Omens", "[6,12,12]", null, 8, 0, null },
        };
        List<String> wrong = new ArrayList<>();
        for (Object[] c : cases) {
            JsonObject[] option = { null };
            int[] dealt = { 0, 0 };
            BoardsQaTests.Bot you = new BoardsQaTests.Bot(d -> {
                if (BoardsQaTests.turn(d) > 2 || option[0] != null && is(d, "priority") && !BoardsQaTests.phase(d).startsWith("COMBAT")) return concede();
                int o = is(d, "block") ? BoardsQaTests.opt(d, c[3] + " (") : -1;
                if (o < 0) return null;
                option[0] = d.getAsJsonArray("options").get(o).getAsJsonObject();
                if (option[0].has("hitBlocker") || option[0].has("hitAttacker"))
                    System.out.println("  example: option=" + option[0] + " combat=" + d.getAsJsonObject("state").get("combat"));
                return BoardsQaTests.pick(d, o);
            }) {
                @Override public synchronized JsonObject onMessage(JsonObject m) {
                    if ("DamageDealt".equals(ScriptPolicy.str(m, "event"))) for (int i = 0; i < 2; i++)
                        if (c[3 - i].equals(ScriptPolicy.str(m, "targetName"))) dealt[i] += m.get("amount").getAsInt();
                    return super.onMessage(m);
                }
            };
            List<String> sc = new ArrayList<>(List.of("turn=2", "activeplayer=p1", "activephase=MAIN1", "removesummoningsickness=true", "p0life=60", "p1life=60",
                    "p0hand=", "p1hand=", "p0library=" + LIB, "p1library=" + LIB, "p0battlefield=" + c[1] + ";Wastes", "p1battlefield=" + c[0] + ";Wastes"));
            if (c[8] != null) sc.add((String) c[8]);
            BoardsQaTests.Bot bob = new BoardsQaTests.Bot(d -> is(d, "attack") ? BoardsQaTests.pick(d, BoardsQaTests.opt(d, c[2] + " (")) : null);
            play(false, sc, 60, you, bob);
            String what = c[2] + " (" + c[0] + ") blocked by " + c[3] + " (" + c[1] + ")";
            if (option[0] == null) { wrong.add(what + ": never blocked"); continue; }
            if (!String.valueOf(c[4]).equals(String.valueOf(option[0].get("hitBlocker")))) wrong.add(what + ": hitBlocker " + option[0].get("hitBlocker") + ", expected " + c[4]);
            if (!String.valueOf(c[5]).equals(String.valueOf(option[0].get("hitAttacker")))) wrong.add(what + ": hitAttacker " + option[0].get("hitAttacker") + ", expected " + c[5]);
            if (dealt[0] != (int) c[6] || dealt[1] != (int) c[7]) wrong.add(what + ": Forge dealt " + dealt[0] + " and " + dealt[1] + ", expected " + c[6] + " and " + c[7]);
        }
        check(wrong.isEmpty(), String.join("; ", wrong));
    }

    /** 25 creatures on each side: with eight doublers the work for all 625 pairs stays under one limit; with one, every pair is told. */
    static void blockWork() throws Exception {
        for (int doublers : new int[] { 8, 1 }) board(false, (g, you, bob) -> {
            CombatDamage damage = new CombatDamage(g);
            List<JsonObject> options = new ArrayList<>();
            for (Card b : you.getCreaturesInPlay()) for (Card a : bob.getCreaturesInPlay()) {
                JsonObject o = new JsonObject();
                damage.addToBlock(o, a, b);
                options.add(o);
            }
            check(options.size() == 625, "625 pairs: " + options.size());
            int told = 0;
            for (JsonObject o : options) if (o.has("hitBlocker")) told++;
            System.out.println("  " + doublers + " doubler(s): " + damage.work() + " steps, " + told + " of 625 pairs told");
            int full = 2 << doublers;
            check(("[2," + full + "," + full + "]").equals(String.valueOf(options.get(0).get("hitBlocker"))), "the first pair is right: " + options.get(0));
            check(damage.work() <= CombatDamage.MAX_BLOCK_WORK + 1, "one limit for all pairs: " + damage.work());
            if (doublers == 1) check(told == 625, "a normal board is told in full: " + told);
            else {
                check(told < 625 && options.get(624).size() == 0, "past the limit nothing is sent: " + told);
                boolean over = false;
                for (JsonObject o : options) {
                    if (!o.has("hitBlocker")) over = true;
                    else check(!over && ("[2," + full + "," + full + "]").equals(o.get("hitBlocker").toString()), "never a half-worked-out number: " + o);
                }
            }
        }, "p0battlefield=" + BoardsQaTests.many("Grizzly Bears", 25), "p1battlefield=" + BoardsQaTests.many("Grizzly Bears", 25) + ";" + BoardsQaTests.many("Gratuitous Violence", doublers));
    }

    /** F-11: Mystic Barrier's direction, with whom you may attack. */
    static void direction() throws Exception {
        String[] seenLeft = { null }, seenRight = { null }, before = { null };
        Throwable[] failed = { null };
        BoardsQaTests.Bot[] me = { null };
        me[0] = new BoardsQaTests.Bot(d -> {
            if (!is(d, "priority") || seenLeft[0] != null) return seenLeft[0] == null ? null : concede();
            try {
                Decider dec = Decider.forChannel(me[0].server);
                Card barrier = inPlay(dec.player(), "Mystic Barrier");
                before[0] = String.valueOf(seen(dec.game(), dec.player(), "You", "battlefield", "Mystic Barrier").get("chosen"));
                barrier.setChosenDirection(forge.game.Direction.Right);
                seenRight[0] = String.valueOf(seen(dec.game(), dec.player(), "You", "battlefield", "Mystic Barrier").get("chosen"));
                barrier.setChosenDirection(forge.game.Direction.Left);
                seenLeft[0] = String.valueOf(seen(dec.game(), dec.player(), "You", "battlefield", "Mystic Barrier").get("chosen"));
            } catch (Throwable t) {
                failed[0] = t;
                seenLeft[0] = "failed";
            }
            return concede();
        });
        List<String> l = new ArrayList<>(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true", "p0battlefield=Mystic Barrier;Wastes",
                "p1battlefield=Wastes", "p2battlefield=Wastes", "p0hand=Ornithopter", "p1hand=", "p2hand="));
        for (int i = 0; i < 3; i++) { l.add("p" + i + "life=40"); l.add("p" + i + "library=" + LIB); }
        BoardsQaTests.Bot other = new BoardsQaTests.Bot(d -> is(d, "priority") ? concede() : null);
        BoardsQaTests.play(l, 60, new BoardsQaTests.S("You", me[0]), new BoardsQaTests.S("Bob", other), new BoardsQaTests.S("Cara", new BoardsQaTests.Bot(d -> null)));
        if (failed[0] != null) throw new AssertionError(failed[0].getMessage(), failed[0]);
        System.out.println("  example: chosen=" + seenLeft[0]);
        check("null".equals(before[0]), "nothing before the choice: " + before[0]);
        check("{\"direction\":\"left\",\"nextPlayer\":\"Bob\"}".equals(seenLeft[0]), "left: Bob, the next in turn order: " + seenLeft[0]);
        check("{\"direction\":\"right\",\"nextPlayer\":\"Cara\"}".equals(seenRight[0]), "right: Cara: " + seenRight[0]);
    }

    /** F-31: the Monarch and an emblem say which picture they have. */
    static void effectPictures() throws Exception {
        board(false, (g, you, bob) -> {
            g.getAction().becomeMonarch(bob, "CN2");
            Card host = inPlay(bob, "Grizzly Bears");
            var emblem = forge.game.ability.AbilityFactory.getAbility("DB$ Effect | Name$ Emblem — Elspeth, Knight-Errant | StaticAbilities$ S | Duration$ Permanent", host);
            emblem.setSVar("S", "Mode$ Continuous | Affected$ Creature.YouCtrl | AddPower$ 1 | Description$ Creatures you control get +1/+0.");
            emblem.setActivatingPlayer(bob);
            emblem.resolve();
            JsonObject monarch = null, em = null;
            for (Card c : bob.getCardsIn(ZoneType.Command)) {
                JsonObject j = ViewJson.card(c, you.getView());
                if (c.getName().equals("The Monarch")) monarch = j;
                if (c.isEmblem()) em = j;
            }
            System.out.println("  example: monarch=" + monarch + " emblem=" + em);
            check(monarch != null && ScriptPolicy.str(monarch, "imageKey").contains("monarch") && "effect".equals(ScriptPolicy.str(monarch, "imageKind")), "The Monarch: " + monarch);
            check(em != null && ScriptPolicy.str(em, "imageKey").contains("emblem") && "emblem".equals(ScriptPolicy.str(em, "imageKind")), "the emblem: " + em);
            check(!seen(g, you, "Bob", "battlefield", "Grizzly Bears").has("imageKind"), "a card with a printing keeps set and number only");
        }, "p1battlefield=Grizzly Bears");
    }

    /** F-26: what Watch AI says about fetch lands and exiling to play. */
    static void watchWhy() throws Exception {
        board(false, (g, you, bob) -> {
            Object[][] cases = {
                { "Evolving Wilds", "Fetches a land" }, { "Rampant Growth", "Ramp: puts a land onto the battlefield" },
                { "Impulse", "Digs for cards" }, { "Light Up the Stage", "Exiles cards it may play" }, { "Prosper, Tome-Bound", "Exiles a card it may play" },
            };
            for (Object[] c : cases) {
                Card card = null;
                for (Card k : you.getCardsIn(List.of(ZoneType.Battlefield, ZoneType.Hand))) if (k.getName().equals(c[0])) card = k;
                forge.game.spellability.SpellAbility sa = null;
                for (var s : card.getSpellAbilities()) if (s.getApi() != null && !s.isManaAbility() && s.getApi() != forge.game.ability.ApiType.PermanentCreature) sa = s;
                if (sa == null) for (var t : card.getTriggers()) if (t.ensureAbility() != null && t.ensureAbility().getApi() == forge.game.ability.ApiType.Dig) sa = t.ensureAbility();
                check(sa != null && String.valueOf(WatchMode.why(sa)).startsWith((String) c[1]), c[0] + ": " + (sa == null ? "no ability" : WatchMode.why(sa)));
            }
        }, "p0battlefield=Evolving Wilds;Prosper, Tome-Bound;Wastes", "p0hand=Rampant Growth;Impulse;Light Up the Stage;Ornithopter");
    }

    /** F-30: the planar die's label, with what the next roll costs. */
    static void planarDie() throws Exception {
        List<String> labels = new ArrayList<>();
        BoardsQaTests.Bot you = new BoardsQaTests.Bot(d -> {
            if (!is(d, "priority")) return null;
            for (JsonElement e : d.getAsJsonArray("options")) {
                JsonObject o = e.getAsJsonObject();
                if (!o.has("card") || !"Planar Dice".equals(ScriptPolicy.str(o.getAsJsonObject("card"), "name"))) continue;
                labels.add(ScriptPolicy.str(o, "label"));
                return labels.size() > 1 ? concede() : BoardsQaTests.pick(d, o.get("id").getAsInt());
            }
            return BoardsQaTests.turn(d) > 4 ? concede() : null;
        });
        Formats.Spec pc = new Formats.Spec("constructed", "planechase", 0, "random", "random");
        LiveGame.play(LiveTests.decksDir(), List.of(new LiveGame.Seat("You", "mono-green.dck", LiveTests.connect(you)), new LiveGame.Seat("Alice", "mono-red.dck", null)),
                7, null, pc.baseType(), 6, 90, Shortcuts.Options.OFF, AiStyles.Setup.NONE, pc);
        check(labels.size() == 2, "offered twice: " + labels);
        check(labels.get(0).equals("Roll the planar die (free)"), "the first roll: " + labels);
        check(labels.get(1).startsWith("Roll the planar die ({1})") || labels.get(1).equals("Roll the planar die (free)"), "the next one, this turn or the next: " + labels);
    }

    // ------------------------------------------------------------------ rooms

    /** G-4: a Room says which door is locked and what it costs, and nothing once both are open. */
    static void rooms() throws Exception {
        board(false, (g, you, bob) -> {
            Card room = null;
            for (Card c : bob.getCardsIn(ZoneType.Battlefield)) if (c.isRoom()) room = c;
            check(room != null, "Bob has a Room");
            JsonObject c = byId(g, you, room.getId());
            check(!c.has("otherFace"), "one door open: no \"other side\": " + c.get("otherFace"));
            check(c.has("lockedDoors") && c.getAsJsonArray("lockedDoors").size() == 1, "one locked door: " + c);
            JsonObject door = c.getAsJsonArray("lockedDoors").get(0).getAsJsonObject();
            check("Locker Room".equals(ScriptPolicy.str(door, "name")) && "{4}{U}".equals(ScriptPolicy.str(door, "manaCost")), "with its cost: " + door);
            room.unlockRoom(bob, forge.card.CardStateName.RightSplit);
            c = byId(g, you, room.getId());
            check(!c.has("lockedDoors") && !c.has("otherFace"), "both open: nothing to add: " + c);
            JsonObject held = player(ViewJson.view(g, you), "You").getAsJsonArray("hand").get(0).getAsJsonObject();
            check(held.has("otherFace") || ScriptPolicy.str(held, "name").contains("//"), "in your hand both halves are still told: " + held);
            check(!held.has("lockedDoors"), "and no doors there");
        }, "p0hand=Bottomless Pool // Locker Room;Ornithopter", "p1battlefield=Bottomless Pool // Locker Room|UnlockedRoom:LeftSplit");
    }

    private static JsonObject byId(Game g, Player viewer, int id) {
        for (JsonElement p : ViewJson.view(g, viewer).getAsJsonArray("players"))
            for (JsonElement e : p.getAsJsonObject().getAsJsonArray("battlefield")) if (e.getAsJsonObject().get("id").getAsInt() == id) return e.getAsJsonObject();
        throw new AssertionError("no card " + id + " in play");
    }
}
