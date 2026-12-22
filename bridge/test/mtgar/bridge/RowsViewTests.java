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
 */
final class RowsViewTests {
    private RowsViewTests() {}

    static final String[][] TESTS = {
        { "rowsMarks", "always" },
        { "rowsPhasedOut", "always" },
    };

    static void run(String name) throws Exception {
        switch (name) {
            case "rowsMarks" -> marks();
            case "rowsPhasedOut" -> phasedOut();
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }

    // ------------------------------------------------------------------ harness

    /** What a test does with the board, at your first priority question (the game thread waits for your answer meanwhile). */
    interface Look { void at(Game game, Player you, Player bob) throws Exception; }

    /** A board of two (you, Bob), both scripted. look runs once at your first priority question, then you concede. */
    static void board(boolean commander, Look look, String... extra) throws Exception {
        List<String> l = new ArrayList<>(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true"));
        for (int i = 0; i < 2; i++) {
            l.add("p" + i + "life=40");
            for (String[] d : new String[][] { { "hand", "" }, { "library", LIB }, { "battlefield", "Wastes" } }) {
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
        check(looked[0], "you were asked at least once");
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
}
