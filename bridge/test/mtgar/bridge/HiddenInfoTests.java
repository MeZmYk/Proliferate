package mtgar.bridge;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * 0.3.3: what only one seat knows. Every message a seat gets in a real game is kept and read by the page's own code
 * (bridge/test/web/replay.mjs, started with Node): its log, its notes, the away card and the "Report a bug" text, as the
 * button builds it, at every question and after the game. Each entry of TESTS: name, "always" or "named".
 *   hiddenReport        L-6: the report names none of the others' hidden cards and holds no chat; as the host (with the saved log) and as a friend
 *   hiddenReportRoom    L-6: the same in a real room, with real chat, during the game and after it
 *   hiddenManifested    HID-1: your creature, put on your library and manifested by a rival, isn't "now controlled by" them, for anybody
 *   hiddenTaken         HID-1: your face-down creature is taken and comes back: only who could look at it reads its name
 *   hiddenReportTaken   L-6: that board's reports: nobody's names it, although the logs of its owner and of who borrowed it do
 */
final class HiddenInfoTests {
    private HiddenInfoTests() {}

    static final String[][] TESTS = {
        { "hiddenReport", "always" }, { "hiddenReportRoom", "always" }, { "hiddenManifested", "always" }, { "hiddenTaken", "always" }, { "hiddenReportTaken", "always" },
    };

    static void run(String name) throws Exception {
        switch (name) {
            case "hiddenReport" -> report();
            case "hiddenReportRoom" -> room();
            case "hiddenManifested" -> manifested();
            case "hiddenTaken" -> taken(false);
            case "hiddenReportTaken" -> taken(true);
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }

    private static void check(boolean ok, String what) { LiveTests.check(ok, what); }
    private static void reached(boolean ok, String what) { RowsViewTests.reached(ok, what); }
    private static String str(JsonObject o, String k) { return ScriptPolicy.str(o, k); }

    // ------------------------------------------------------------------ what a seat was sent, and what its page makes of it

    /** A seat's connection that keeps every message, as sent. look runs on the game's thread, before the message goes out. */
    private static final class Tape implements Channel {
        private final Channel inner;
        final List<JsonObject> got = new ArrayList<>();
        java.util.function.Consumer<JsonObject> look = m -> { };
        volatile forge.game.Game game;

        Tape(ScriptPolicy seat) { inner = LiveTests.connect(seat); }

        @Override public void send(JsonObject m) {
            if (m.has("state")) game = ViewJson.lastViewedGame();
            synchronized (got) { got.add(m.deepCopy()); }
            look.accept(m);
            inner.send(m);
        }
        @Override public JsonObject receive() { return inner.receive(); }

        void add(JsonObject m) { synchronized (got) { got.add(m); } }
        List<JsonObject> all() { synchronized (got) { return new ArrayList<>(got); } }
        /** Is this card on who's side of a state of this seat, face down, with (or without) its name? */
        boolean saw(String who, String zone, java.util.function.Predicate<JsonObject> card) {
            for (JsonObject m : all()) if (m.has("state")) for (JsonObject c : cards(m.getAsJsonObject("state"), who, zone)) if (card.test(c)) return true;
            return false;
        }
    }

    private static List<JsonObject> cards(JsonObject state, String who, String zone) {
        List<JsonObject> out = new ArrayList<>();
        JsonObject p = BoardsQaTests.player(state, who);
        if (p != null && p.has(zone)) for (JsonElement e : p.getAsJsonArray(zone)) if (e.isJsonObject()) out.add(e.getAsJsonObject());
        return out;
    }

    private static boolean down(JsonObject c, String name) { return c.has("faceDown") && name.equals(str(c, "name")); }

    /** The page's side of it: {reports: [{after, text}], feed, log, away}. away: null, "true" or "\"lost\"" (replay.mjs). */
    private static JsonObject page(String who, List<JsonObject> messages, boolean remote, String away) throws Exception {
        Path dir = Files.createTempDirectory("hidden-info");
        try {
            JsonObject in = new JsonObject();
            in.addProperty("remote", remote);
            if (away != null) in.add("away", JsonParser.parseString(away));
            JsonArray a = new JsonArray();
            messages.forEach(a::add);
            in.add("messages", a);
            Path from = dir.resolve("messages.json"), to = dir.resolve("page.json"), said = dir.resolve("said.txt");
            Files.writeString(from, in.toString());
            Process p;
            try {
                p = new ProcessBuilder("node", LiveTests.bridge.resolve("test").resolve("web").resolve("replay.mjs").toString(), from.toString(), to.toString())
                        .redirectErrorStream(true).redirectOutput(said.toFile()).start();
            } catch (java.io.IOException e) {
                throw new AssertionError("BOARD NOT REACHED: this test needs Node (node on the PATH) to run the page's code: " + e.getMessage());
            }
            if (!p.waitFor(120, TimeUnit.SECONDS)) { p.destroy(); throw new AssertionError("replay.mjs did not end in 120 s"); }
            reached(p.exitValue() == 0, "replay.mjs: " + Files.readString(said));
            JsonObject r = JsonParser.parseString(Files.readString(to)).getAsJsonObject();
            System.out.println("  " + who + ": " + Files.readString(said).trim());
            return r;
        } finally {
            try (var w = Files.walk(dir)) { w.sorted(java.util.Comparator.reverseOrder()).forEach(f -> f.toFile().delete()); }
        }
    }

    private static List<String> reports(JsonObject page) {
        List<String> out = new ArrayList<>();
        for (JsonElement e : page.getAsJsonArray("reports")) out.add(str(e.getAsJsonObject(), "text"));
        return out;
    }

    /** The reports that list a hand of your own, from this turn on (0 = also the opening hand, before the board is laid out). */
    private static List<String> withHand(JsonObject page, int turn) {
        List<String> out = new ArrayList<>();
        for (JsonElement e : page.getAsJsonArray("reports")) {
            JsonObject r = e.getAsJsonObject();
            if ((r.has("turn") ? r.get("turn").getAsInt() : 0) >= turn && str(r, "text").lines().anyMatch(l -> l.startsWith("    hand: ") && !l.equals("    hand: -"))) out.add(str(r, "text"));
        }
        return out;
    }

    /** Lines of the notes, the log and the away card with this text. */
    private static List<String> lines(JsonObject page, String text) {
        List<String> out = new ArrayList<>();
        for (String k : new String[] { "feed", "log", "away" }) for (JsonElement e : page.getAsJsonArray(k)) if (e.getAsString().contains(text)) out.add(k + ": " + e.getAsString());
        return out;
    }

    /** No report has one of these texts; a report during the game and one after it were there to look at. */
    private static void clean(String who, JsonObject page, boolean after, Collection<String> hidden) { clean(who, page, after, hidden, List.of()); }

    /** down: what lay face down. Everybody is shown it when a game of two ends (Game.onPlayerLost), so only the reports during the game are searched for it. */
    private static void clean(String who, JsonObject page, boolean after, Collection<String> hidden, Collection<String> down) {
        List<String> all = reports(page), bad = new ArrayList<>();
        for (JsonElement e : page.getAsJsonArray("reports")) if (!e.getAsJsonObject().get("after").getAsBoolean())
            for (String l : str(e.getAsJsonObject(), "text").split("\n")) for (String h : down) if (l.contains(h) && !bad.contains(h + ": " + l)) bad.add(h + ": " + l);
        for (String t : all) for (String l : t.split("\n")) for (String h : hidden) if (l.contains(h) && !bad.contains(h + ": " + l)) bad.add(h + ": " + l);
        long over = 0;
        for (JsonElement e : page.getAsJsonArray("reports")) if (e.getAsJsonObject().get("after").getAsBoolean()) over++;
        reached(all.size() > over && (!after || over > 0), who + " had " + (all.size() - over) + " reports during the game and " + over + " after it");
        System.out.println("  " + who + ": " + all.size() + " reports (" + over + " after the game, " + withHand(page, 0).size() + " with a hand) searched for " + hidden + (down.isEmpty() ? "" : ", during the game for " + down));
        check(bad.isEmpty(), who + "'s report has what only one player may know: " + bad + "\n" + all.get(all.size() - 1));
    }

    /** As OnlineHost.addChat sends it. */
    private static JsonObject chat(String from, String text) {
        JsonObject c = new JsonObject();
        c.addProperty("type", "chat");
        c.addProperty("from", from);
        c.addProperty("text", text);
        c.addProperty("at", System.currentTimeMillis());
        return c;
    }

    private static JsonObject saved(String text, boolean after) {
        JsonObject o = new JsonObject();
        o.addProperty("type", "serverLog");
        o.addProperty("text", text);
        o.addProperty("after", after);
        return o;
    }

    // ------------------------------------------------------------------ L-6

    /**
     * You look at Bob's hand (Glasses of Urza) and at the top of his library (Orcish Spy). Both sides have a hand, a face-down
     * creature and a foretold card. Your page is the host's (it also reads the saved log), Bob's a friend's.
     */
    private static void report() throws Exception {
        List<String> two = List.of("You", "Bob"), bobs = List.of("Craterhoof Behemoth", "Rancor", "Air Elemental", "Serra Angel", "Phantom Warrior"),
                down = List.of("Icefeather Aven", "Saw It Coming", "Ainok Tracker", "Behold the Multiverse"), yours = List.of("Colossal Dreadmaw", "Shivan Dragon");
        String theirs = "Air Elemental;Serra Angel;Phantom Warrior;";
        Tape you = new Tape(new RowsLogTests.Seat(1, "Activate Glasses of Urza > Bob", "Activate Orcish Spy > Bob")), bob = new Tape(new RowsLogTests.Seat(9));
        boolean[] done = { false };
        you.look = m -> {
            if (done[0] || !"decision".equals(str(m, "type")) || BoardsQaTests.turn(m) < 2) return;
            done[0] = true;
            for (Tape t : List.of(you, bob)) { t.add(chat("Bob", "zxqv, I keep Rancor and Colossal Dreadmaw")); t.add(chat("You", "hello there")); }
            try { you.add(saved(RowsLogTests.savedLog(you.game, two, "playing", null, "Bob", 0), false)); } catch (Exception e) { throw new IllegalStateException(e); }
        };
        JsonObject r = RowsLogTests.play(RowsLogTests.board(2, "p0hand=Colossal Dreadmaw", "p0battlefield=Glasses of Urza;Orcish Spy;Forest;Ainok Tracker|FaceDown", "p0exile=Behold the Multiverse|Foretold",
                "p0library=" + "Shivan Dragon;".repeat(9) + "Shivan Dragon", "p1hand=Craterhoof Behemoth;Rancor", "p1battlefield=Mountain;Icefeather Aven|FaceDown", "p1exile=Saw It Coming|Foretold",
                "p1library=" + theirs.repeat(3) + "Air Elemental"), null, you, bob);
        you.add(saved(RowsLogTests.savedLog(you.game, two, "over", r, "Bob", 0), true));
        String raw = you.all().stream().filter(m -> !"serverLog".equals(str(m, "type")) && !"chat".equals(str(m, "type"))).toList().toString();   // what the game showed you, not our own additions
        reached(done[0], "you were asked in turn 2");
        reached(raw.contains("Craterhoof Behemoth") && raw.contains("Serra Angel"), "you looked at Bob's hand and at the top of his library");
        reached(you.saw("Bob", "battlefield", c -> c.has("faceDown")) && you.saw("You", "battlefield", c -> down(c, "Ainok Tracker")), "both sides have a face-down creature");
        reached(you.saw("Bob", "exile", c -> c.has("faceDown")) && you.saw("You", "exile", c -> c.has("faceDown")), "both sides have a foretold card");
        List<String> chat = List.of("zxqv", "hello there");
        for (int guest = 0; guest < 2; guest++) {
            JsonObject p = page(guest == 0 ? "the host" : "a friend", (guest == 0 ? you : bob).all(), guest == 1, null);
            List<String> hidden = new ArrayList<>(chat);
            hidden.addAll(guest == 0 ? bobs : yours);
            clean(guest == 0 ? "the host" : "the friend", p, true, hidden, down);   // (your own side's face-down cards too)
            String own = guest == 0 ? "Colossal Dreadmaw" : "Craterhoof Behemoth";
            List<String> dealt = withHand(p, 1);   // (the first questions, the coin toss and the opening hand, come before this board)
            reached(!dealt.isEmpty(), (guest == 0 ? "the host" : "the friend") + " had a report with a hand on this board");
            check(dealt.get(0).lines().anyMatch(l -> l.startsWith("    hand: ") && l.contains(own)), "your own hand is in your report (the dialog says so): " + dealt.get(0));
        }
    }

    /** A real room: Hana hosts, Gus joins over the home network, both play precons and write in the chat; then Hana concedes. */
    private static void room() throws Exception {
        Path decks = Files.createDirectories(Files.createTempDirectory("hidden-info-room").resolve("my-decks"));
        int ws = OnlineTests.freePort(), lan = OnlineTests.freePort();
        AppServer app = new AppServer(decks.toFile(), LiveTests.bridge.resolve("web"), ws);
        app.prefs = null;
        app.configureOnline(lan, "127.0.0.1", null);
        OnlineHost on = app.online();
        List<JsonObject> hana = new ArrayList<>(), gus = new ArrayList<>();
        Set<String> hidden = new TreeSet<>();
        boolean[] end = { false };
        WebSocketClientChannel table = null;
        try {
            JsonObject h = on.host(OnlineTests.obj("{'name':'Hana','format':'commander','deck':{'random':true},'seats':[{'kind':'friend'}],'lan':true,'online':false}"));
            check(h.get("ok").getAsBoolean(), "hosting started: " + h);
            String code = str(h, "code"), url = "ws://127.0.0.1:" + lan + "/r/" + code;
            OnlineTests.Ws lobby = OnlineTests.Ws.open(url);
            lobby.send(OnlineTests.obj("{'type':'hello','room':'" + code + "','name':'Gus','v':" + OnlineHost.PROTOCOL + "}"));
            check(lobby.nextOfType("lobby", 5000) != null, "Gus is in the lobby");
            lobby.send(OnlineTests.obj("{'type':'deck','random':true}"));
            check(lobby.nextOfType("deckOk", 15000) != null, "Gus has a deck");
            lobby.send(OnlineTests.obj("{'type':'ready','ready':true}"));
            OnlineTests.waitFor(() -> { JsonObject s = OnlineTests.hostSeat(on, "Gus"); return s != null && s.has("ready") && s.get("ready").getAsBoolean(); }, 8000, "Gus is ready");
            JsonObject st = on.start(new JsonObject()), go = lobby.nextOfType("start", 5000);
            check(st.has("ws") && go != null, "the game started: " + st);
            WebSocketClientChannel ht = table = new WebSocketClientChannel(str(st, "ws"), 1);
            RandomPolicy hp = new RandomPolicy(7), gp = new RandomPolicy(11);
            Thread t = new Thread(() -> {
                JsonObject m;
                while ((m = ht.receive()) != null) {
                    synchronized (hana) { hana.add(m.deepCopy()); }
                    boolean asked = "decision".equals(str(m, "type"));
                    if (asked && end[0]) { ht.send(BoardsQaTests.concede()); continue; }
                    JsonObject a = hp.onMessage(m);
                    if (a != null && !a.has("concede")) ht.send(a);
                }
            }, "hidden-room-host");
            t.setDaemon(true);
            t.start();
            OnlineTests.Ws g = OnlineTests.Ws.open(url);
            g.send("{\"type\":\"join\",\"token\":\"" + str(go, "token") + "\"}");
            int asked = 0;
            boolean over = false, written = false;
            long until = System.currentTimeMillis() + 180_000;
            while (!over && System.currentTimeMillis() < until) {
                String text = g.next(500);
                if (text == null) continue;
                JsonObject m = JsonParser.parseString(text).getAsJsonObject();
                gus.add(m.deepCopy());
                over = "gameOver".equals(str(m, "type"));
                if (!"decision".equals(str(m, "type"))) continue;
                if (++asked == 12) {   // the game waits for Gus now: both write, and Hana's hand is what it is
                    g.send("{\"type\":\"chat\",\"text\":\"zxqv from Gus\"}");
                    on.hostChat("zxqv from Hana");
                    for (int n = 0; n < 2; ) {
                        JsonObject c = g.nextOfType("chat", 5000);
                        if (c == null) break;
                        gus.add(c);
                        n++;
                    }
                    written = true;
                    synchronized (hana) { hidden.addAll(hand(hana, "Hana")); }
                    end[0] = true;
                }
                JsonObject a = gp.onMessage(m);
                if (a != null && !a.has("concede")) g.send(a);
            }
            reached(written && over, "Gus was asked 12 times (" + asked + ") and the game ended after Hana conceded: " + over);
        } finally {
            on.stopHosting("test over");
            app.stop("test over");
        }
        // what everybody saw at some time (or both have) is no secret; the rest of Hana's hand is
        Set<String> open = new TreeSet<>(hand(gus, "Gus"));
        StringBuilder log = new StringBuilder();
        for (JsonObject m : gus) {
            if (m.has("log")) log.append(m.get("log"));
            if (!m.has("state")) continue;
            JsonObject s = m.getAsJsonObject("state");
            for (String who : new String[] { "Hana", "Gus" }) {
                for (String z : new String[] { "battlefield", "graveyard", "exile", "command", "phasedOut", "commanders" }) for (JsonObject c : cards(s, who, z)) open.add(str(c, "name"));
                if (who.equals("Gus")) for (JsonObject c : cards(s, who, "hand")) open.add(str(c, "name"));
            }
            if (s.has("stack")) for (JsonElement e : s.getAsJsonArray("stack")) if (e.getAsJsonObject().has("source")) open.add(str(e.getAsJsonObject().getAsJsonObject("source"), "name"));
        }
        hidden.removeIf(n -> n.isEmpty() || open.contains(n) || log.indexOf(n) >= 0 || List.of("Plains", "Island", "Swamp", "Mountain", "Forest", "Wastes").contains(n));
        reached(hidden.size() >= 2, "Hana holds cards that Gus never saw: " + hidden);
        long heard = gus.stream().filter(m -> "chat".equals(str(m, "type")) && str(m, "text").startsWith("zxqv from")).count();
        reached(heard == 2, "both lines of the chat came to Gus's table: " + heard);
        List<String> look = new ArrayList<>(hidden);
        look.add("zxqv");
        clean("Gus, a friend in the room", page("Gus", gus, true, null), true, look);
        synchronized (hana) { clean("Hana, the host", page("Hana", hana, false, null), false, List.of("zxqv")); }
    }

    private static Set<String> hand(List<JsonObject> messages, String who) {
        for (int i = messages.size() - 1; i >= 0; i--) if (messages.get(i).has("state")) {
            Set<String> out = new TreeSet<>();
            for (JsonObject c : cards(messages.get(i).getAsJsonObject("state"), who, "hand")) out.add(str(c, "name"));
            return out;
        }
        return Set.of();
    }

    // ------------------------------------------------------------------ HID-1

    /** Rival1 puts your Grizzly Bears on top of your library (Griptide); in your upkeep their Thieving Amalgam manifests it. The number stays the same. */
    private static void manifested() throws Exception {
        Tape[] s = tapes(3, null, "Cast Griptide > Grizzly Bears");
        RowsLogTests.play(RowsLogTests.board(4, "activeplayer=p2", "p0hand=Shock", "p0battlefield=Forest;Mountain;Grizzly Bears", "p2hand=Griptide", "p2battlefield=Island;Island;Island;Island;Thieving Amalgam"), null, s);
        int id = -1;
        for (JsonObject m : s[0].all()) if (id < 0 && m.has("state")) for (JsonObject c : cards(m.getAsJsonObject("state"), "You", "battlefield")) if ("Grizzly Bears".equals(str(c, "name"))) id = c.get("id").getAsInt();
        int bears = id;
        reached(bears >= 0 && s[0].saw("Rival1", "battlefield", c -> c.get("id").getAsInt() == bears && c.has("faceDown") && !"Grizzly Bears".equals(str(c, "name"))), "your Bears lie face down on Rival1's side, without a name for you");
        List<String> asked = new ArrayList<>();
        for (JsonObject m : since(s[0].all(), bears)) if ("decision".equals(str(m, "type"))) asked.add(str(m, "kind") + ", turn " + BoardsQaTests.turn(m) + (cards(m.getAsJsonObject("state"), "You", "battlefield").stream().anyMatch(c -> c.get("id").getAsInt() == bears) ? ", with the Bears" : ""));
        System.out.println("  you were asked: " + asked);
        reached(!asked.isEmpty() && asked.get(0).endsWith("with the Bears"), "you were asked while you still had them (Shock): " + asked);
        for (int i = 0; i < 4; i++) for (String away : new String[] { null, "true", "\"lost\"" }) {
            JsonObject p = page(NAMES[i] + ", away " + away, since(s[i].all(), bears), i > 0, away);
            List<String> bad = lines(p, "ow controlled by");
            for (String t : reports(p)) if (t.contains("ow controlled by")) bad.add("report: " + t);
            check(bad.isEmpty(), NAMES[i] + " (away " + away + ") is told whose the manifested card is: " + bad);
            if (i == 0) check(!lines(p, "Grizzly Bears left the battlefield").isEmpty() || !lines(p, "Gone: Grizzly Bears").isEmpty(), "you read that it left: " + p.get("feed"));
        }
    }

    private static final String[] NAMES = { "You", "Ally", "Rival1", "Rival2" };

    /** Four seats that end the game after a turn; only Rival1 (it is their turn) does something. */
    private static Tape[] tapes(int lastTurn, java.util.function.Function<JsonObject, JsonObject> first, String... script) {
        Tape[] s = new Tape[4];
        for (int i = 0; i < 4; i++) s[i] = new Tape(i == 2 ? new RowsLogTests.Seat(lastTurn, first, script) : new RowsLogTests.Seat(lastTurn));
        return s;
    }

    /** From the first state on that has this card on your side: the coin toss and the opening hands come before the board (away: the first question is the one you answer). */
    private static List<JsonObject> since(List<JsonObject> l, int id) {
        for (int i = 0; i < l.size(); i++) if (l.get(i).has("state") && cards(l.get(i).getAsJsonObject("state"), "You", "battlefield").stream().anyMatch(c -> c.get("id").getAsInt() == id)) return l.subList(i, l.size());
        return List.of();
    }

    private static List<JsonObject> before(List<JsonObject> l, int turn) {
        List<JsonObject> out = new ArrayList<>();
        for (JsonObject m : l) { out.add(m); if (m.has("state") && BoardsQaTests.turn(m) >= turn) break; }   // up to and with that turn's first board
        return out;
    }

    /**
     * Rival1 takes your face-down Ainok Tracker for a turn (Act of Treason), casts Invigorated Rampage on it and gives it back. Ally only watches.
     * A spell with modes: the engine's log line has no target there, so the page adds it, with the name for who may read it. (Giant Growth's
     * line comes from the engine, the same for everybody: "targeting Face-down card".)
     */
    private static void taken(boolean reports) throws Exception {
        String name = "Ainok Tracker", spell = "cast Invigorated Rampage targeting ";
        Tape[] s = tapes(2, d -> {
            if (BoardsQaTests.is(d, "target")) for (JsonElement e : d.getAsJsonArray("options")) {
                JsonObject o = e.getAsJsonObject();
                if (o.has("card") && o.getAsJsonObject("card").has("faceDown")) return BoardsQaTests.pick(d, o.get("id").getAsInt());
            }
            return null;
        }, "Cast Act of Treason", "Cast Invigorated Rampage > +4/+0");
        RowsLogTests.play(RowsLogTests.board(4, "activeplayer=p2", "p0battlefield=Forest;Mountain;" + name + "|FaceDown", "p2hand=Act of Treason;Invigorated Rampage", "p0hand=Shock", "p2battlefield=Mountain;Mountain;Mountain;Mountain;Mountain;Mountain"), null, s);
        reached(s[2].saw("Rival1", "battlefield", c -> down(c, name)), "Rival1 has it and may look at it");
        reached(s[0].saw("Rival1", "battlefield", c -> c.has("faceDown") && !name.equals(str(c, "name"))), "you may not, meanwhile");
        reached(s[0].all().stream().anyMatch(m -> "decision".equals(str(m, "type")) && cards(m.getAsJsonObject("state"), "Rival1", "battlefield").stream().anyMatch(c -> c.has("faceDown"))), "you were asked something while Rival1 had it");
        List<JsonObject> last = s[2].all();
        JsonObject state = null;
        for (JsonObject m : before(last, 3)) if (m.has("state")) state = m.getAsJsonObject("state");   // the first board of turn 3; then you concede: your cards are shown to all and leave
        reached(state != null && cards(state, "You", "battlefield").stream().anyMatch(c -> c.has("faceDown") && !name.equals(str(c, "name"))), "it went back to you, and Rival1 may not look any more");
        for (int i = 0; i < 4; i++) {
            List<JsonObject> all = reports ? s[i].all() : before(s[i].all(), 3);
            JsonObject p = page(NAMES[i], all, i > 0, null);
            if (i == 2) reached(!lines(p, spell + name).isEmpty(), "Rival1's log says what the spell targets: " + lines(p, "Invigorated Rampage"));
            if (reports) {
                boolean later = false;   // a report during the game, after it went back: then only the line's mark tells what it was
                for (JsonElement e : p.getAsJsonArray("reports")) { JsonObject r = e.getAsJsonObject(); later |= !r.get("after").getAsBoolean() && r.has("turn") && r.get("turn").getAsInt() >= 3 && str(r, "text").contains(spell); }
                if (i == 2) reached(later, "that line is in a report Rival1 made during the game, after it went back");
                if (i == 0) reached(!lines(p, name).isEmpty(), "your own log names it");
                System.out.println("  " + NAMES[i] + "'s own notes and log: " + lines(p, name));
                clean(NAMES[i], p, false, List.of(name));
            } else if (i == 0) {
                check(!lines(p, name + " is now controlled by Rival1").isEmpty(), "you know what was taken from you: " + p.get("feed"));
            } else if (i != 2) check(lines(p, name).isEmpty() && !all.toString().contains(name), NAMES[i] + " never reads what it is: " + lines(p, name));
        }
    }
}
