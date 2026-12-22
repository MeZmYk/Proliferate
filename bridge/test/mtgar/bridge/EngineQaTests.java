// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.LiveTests.check;
import static mtgar.bridge.LiveTests.game;
import static mtgar.bridge.LiveTests.isDecision;
import static mtgar.bridge.LiveTests.policy;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import com.google.gson.JsonObject;

/**
 * R14 engine audit: "End my turn automatically when I have nothing to play" (SmartStops.Idle / BridgeController.idleOnMyTurn)
 * and other engine regressions found in the R14 pre-release audit.
 */
final class EngineQaTests {
    private EngineQaTests() {}

    /** A script policy with smart stops on; autoEndTurn = null leaves the setting at its default (on). */
    static ScriptPolicy smart(Boolean autoEndTurn, String... intents) {
        ScriptPolicy base = policy(intents);
        return new ScriptPolicy(new ArrayList<>()) {
            @Override
            public synchronized JsonObject onMessage(JsonObject msg) {
                received().add(msg);
                if (!"decision".equals(str(msg, "type"))) return null;
                JsonObject r = base.onMessage(msg);
                if (r != null && !r.has("concede")) {
                    JsonObject stops = new JsonObject();
                    stops.addProperty("enabled", true);
                    stops.addProperty("oppPace", "off");
                    if (autoEndTurn != null) stops.addProperty("autoEndTurn", autoEndTurn);
                    r.add("smartStops", stops);
                }
                return r;
            }
            @Override
            public int intentsLeft() { return base.intentsLeft(); }
        };
    }

    static int turn(JsonObject m) { return m.getAsJsonObject("state").get("turn").getAsInt(); }
    static String phase(JsonObject m) { return m.getAsJsonObject("state").get("phase").getAsString(); }

    /** Priority questions of turn t asked in a main phase with an empty stack (after the land drop was offered). */
    static List<String> mainStops(ScriptPolicy p, int t) {
        List<String> out = new ArrayList<>();
        synchronized (p.received()) {
            for (JsonObject m : p.received()) {
                if (!isDecision(m, "priority") || !m.has("state") || turn(m) != t) continue;
                if (!m.getAsJsonObject("state").getAsJsonArray("stack").isEmpty()) continue;
                String ph = phase(m);
                if (ph.equals("MAIN1") || ph.equals("MAIN2")) out.add(ph + (PlayZoneTests.option(m, "Play Forest") != null ? "+land" : ""));
            }
        }
        return out;
    }

    static boolean idleCaption(ScriptPolicy p, int t) {
        synchronized (p.received()) {
            for (JsonObject m : p.received()) {
                if ("autoPassed".equals(ScriptPolicy.str(m, "type")) && m.has("idle") && m.get("idle").getAsBoolean()
                        && m.get("turn").getAsInt() == t) return true;
            }
        }
        return false;
    }

    static boolean asked(ScriptPolicy p, String kind, int t) {
        synchronized (p.received()) {
            for (JsonObject m : p.received()) if (isDecision(m, kind) && m.has("state") && turn(m) == t) return true;
        }
        return false;
    }

    static int lands(ScriptPolicy p, int t) {
        JsonObject fin = PlayZoneTests.lastOfTurn(p, t);
        return fin == null ? -1 : PlayZoneTests.zoneCount(fin, "You", "battlefield", "Forest");
    }

    /** Turn 1, land only: after the Forest the turn passes by itself, with one calm caption. */
    static void landOnly() throws Exception {
        ScriptPolicy you = smart(null, "{'kind':'priority','pick':'Play Forest'}", "{'concede':true,'if':{'turn':3}}");
        game("autoadvance-land-only.state", you, policy("{'concede':true,'if':{'turn':4}}"));
        List<String> stops = mainStops(you, 1);
        System.out.println("  turn 1 main stops=" + stops + " caption=" + idleCaption(you, 1));
        check(stops.equals(List.of("MAIN1+land")), "only the land drop was asked on turn 1: " + stops);
        check(idleCaption(you, 1), "a calm 'Nothing to play: turn passed' caption was sent");
        check(asked(you, "priority", 3), "the game went on to your next turn");
    }

    /** A land plus an unaffordable hand: after the land drop nothing is affordable, so the turn passes. */
    static void unaffordable() throws Exception {
        ScriptPolicy you = smart(null, "{'kind':'priority','pick':'Play Forest'}", "{'concede':true,'if':{'turn':3}}");
        game("autoadvance-unaffordable.state", you, policy("{'concede':true,'if':{'turn':4}}"));
        List<String> stops = mainStops(you, 1);
        System.out.println("  turn 1 main stops=" + stops);
        check(stops.equals(List.of("MAIN1+land")), "only the land drop was asked: " + stops);
        check(idleCaption(you, 1), "caption sent");
    }

    /** An affordable instant (Fog) keeps the main-phase stops. */
    static void affordableInstant() throws Exception {
        ScriptPolicy you = smart(null, "{'kind':'priority','pick':'Play Forest'}", "{'concede':true,'if':{'turn':3}}");
        game("autoadvance-instant.state", you, policy("{'concede':true,'if':{'turn':4}}"));
        List<String> stops = mainStops(you, 1);
        System.out.println("  turn 1 main stops=" + stops);
        check(stops.size() >= 2 && stops.contains("MAIN2"), "main phase stops kept with Fog affordable: " + stops);
        check(!idleCaption(you, 1), "no auto-advance caption");
    }

    /** A creature that can attack: the main phase passes, the attack question is still asked. */
    static void attacker() throws Exception {
        ScriptPolicy you = smart(null, "{'kind':'priority','pick':'Play Forest'}", "{'concede':true,'if':{'turn':3}}");
        game("autoadvance-attacker.state", you, policy("{'concede':true,'if':{'turn':4}}"));
        List<String> stops = mainStops(you, 1);
        System.out.println("  turn 1 main stops=" + stops + " attack asked=" + asked(you, "attack", 1));
        check(asked(you, "attack", 1), "declare attackers was still asked");
        check(stops.equals(List.of("MAIN1+land")), "no idle main-phase stops: " + stops);
    }

    /** Every decision (not priority) the seat got, with its kind, prompt and card, for the may-cast tests. */
    static List<JsonObject> questions(ScriptPolicy p) {
        List<JsonObject> out = new ArrayList<>();
        synchronized (p.received()) {
            for (JsonObject m : p.received()) {
                if (!"decision".equals(ScriptPolicy.str(m, "type")) || isDecision(m, "priority")) continue;
                out.add(m);
            }
        }
        return out;
    }

    static String brief(JsonObject d) {
        JsonObject b = new JsonObject();
        for (String k : new String[] { "kind", "prompt", "important", "offer", "reveal" }) if (d.has(k)) b.add(k, d.get(k));
        if (d.has("card")) b.addProperty("card", ScriptPolicy.str(d.getAsJsonObject("card"), "name"));
        com.google.gson.JsonArray labels = new com.google.gson.JsonArray();
        for (var e : d.getAsJsonArray("options")) labels.add(ScriptPolicy.str(e.getAsJsonObject(), "label"));
        b.add("options", labels);
        for (String k : new String[] { "min", "max", "lastError" }) if (d.has(k)) b.add(k, d.get(k));
        String s = b.toString();
        return s.length() > 600 ? s.substring(0, 600) + "..." : s;
    }

    /** Setting off: today's behaviour (main phase 1 again after the land, and main phase 2). */
    static void settingOff() throws Exception {
        ScriptPolicy you = smart(false, "{'kind':'priority','pick':'Play Forest'}", "{'concede':true,'if':{'turn':3}}");
        game("autoadvance-land-only.state", you, policy("{'concede':true,'if':{'turn':4}}"));
        List<String> stops = mainStops(you, 1);
        System.out.println("  turn 1 main stops (setting off)=" + stops);
        check(stops.contains("MAIN2") && stops.size() >= 3, "with the setting off the main phases stop as before: " + stops);
        check(!idleCaption(you, 1), "no caption with the setting off");
    }

    /** The last message that carries a state. */
    static JsonObject lastState(ScriptPolicy p) {
        JsonObject out = null;
        synchronized (p.received()) { for (JsonObject m : p.received()) if (m.has("state") && m.get("state").isJsonObject()) out = m; }
        return out;
    }

    /** The first confirm decision marked important (a may-cast offer), or null. */
    static JsonObject offer(ScriptPolicy p) {
        for (JsonObject d : questions(p)) if (isDecision(d, "confirm") && d.has("important") && d.get("important").getAsBoolean()) return d;
        return null;
    }

    static void mayCast(String state, String activate, boolean yes, String ifNotWord, boolean free, int oppLife) throws Exception {
        List<String> intents = new ArrayList<>(List.of("{'kind':'priority','pick':'" + activate + "'}",
                "{'kind':'confirm','pick':'" + (yes ? "Yes" : "No") + "'}"));
        if (yes) intents.add("{'kind':'target','pick':'Opponent'}");
        intents.add("{'concede':true,'if':{'turn':3}}");
        ScriptPolicy you = smart(null, intents.toArray(new String[0]));
        game(state, you, policy("{'concede':true,'if':{'turn':4}}"));
        JsonObject d = offer(you);
        check(d != null, "the may-cast question was asked and marked important");
        System.out.println("  offer=" + d.get("offer") + " card=" + ScriptPolicy.str(d.getAsJsonObject("card"), "name"));
        check("Lightning Bolt".equals(ScriptPolicy.str(d.getAsJsonObject("card"), "name")), "it carries the card (Lightning Bolt)");
        JsonObject o = d.getAsJsonObject("offer");
        check("cast".equals(ScriptPolicy.str(o, "verb")) && "Exile".equals(ScriptPolicy.str(o, "zone")), "verb cast, zone Exile: " + o);
        check(o.get("free").getAsBoolean() == free, "free=" + free + ": " + o);
        check(free ? !o.has("cost") : "{R}".equals(ScriptPolicy.str(o, "cost")), "cost shown when it must be paid: " + o);
        check(ScriptPolicy.str(o, "ifNot").contains(ifNotWord), "says what happens if you decline: " + o.get("ifNot"));
        JsonObject fin = lastState(you);
        int life = LiveTests.life(fin, "Opponent");
        System.out.println("  answer=" + (yes ? "Yes" : "No") + " Opponent life=" + life);
        check(life == oppLife, "Opponent life " + oppLife + " after answering " + (yes ? "Yes" : "No") + ": " + life);
    }

    static void chandraCast() throws Exception { mayCast("maycast-chandra.state", "Exile the top card", true, "2 damage", false, 17); }
    static void chandraDecline() throws Exception { mayCast("maycast-chandra.state", "Exile the top card", false, "2 damage", false, 18); }
    static void cascadeCast() throws Exception { mayCast("maycast-cascade.state", "Cast Bloodbraid Elf", true, "bottom", true, 17); }
    static void cascadeDecline() throws Exception { mayCast("maycast-cascade.state", "Cast Bloodbraid Elf", false, "bottom", true, 20); }

    /** Probe: print every question of a may-cast scenario (debug helper; not registered). */
    static void probe(String state, String... intents) throws Exception {
        ScriptPolicy you = smart(null, intents);
        game(state, you, policy("{'concede':true,'if':{'turn':4}}"));
        for (JsonObject d : questions(you)) System.out.println("  Q " + brief(d));
    }

    static void probeChandra() throws Exception {
        probe("maycast-chandra.state", "{'kind':'priority','pick':'Exile the top card'}", "{'concede':true,'if':{'turn':3}}");
    }

    static void probeReconstruct() throws Exception {
        probe("reconstruct-history.state", "{'kind':'priority','pick':'Cast Reconstruct History'}",
                "{'kind':'target','pick':'Lightning Bolt'}", "{'kind':'target','pick':'Divination'}",
                "{'kind':'target','pick':'Chandra Nalaar'}", "{'concede':true,'if':{'turn':3}}");
    }

    /** Owner report: Reconstruct History returned none of the chosen cards. Picks are label words, null = skip that slot (OK). */
    static void reconstruct(String[] picks, String[] expectHand) throws Exception {
        List<String> intents = new ArrayList<>(List.of("{'kind':'priority','pick':'Cast Reconstruct History'}"));
        for (String p : picks) intents.add("{'kind':'target','pick':'" + (p == null ? "OK" : p) + "'}");
        intents.add("{'concede':true,'if':{'turn':3}}");
        ScriptPolicy you = smart(null, intents.toArray(new String[0]));
        game("reconstruct-history.state", you, policy("{'concede':true,'if':{'turn':4}}"));
        JsonObject fin = lastState(you);
        List<String> hand = new ArrayList<>();
        for (var e : LiveTests.playerIn(fin, "You").getAsJsonArray("hand")) hand.add(ScriptPolicy.str(e.getAsJsonObject(), "name"));
        System.out.println("  picks=" + java.util.Arrays.toString(picks) + " hand=" + hand);
        for (String n : expectHand) check(hand.contains(n), n + " returned to hand: " + hand);
        check(PlayZoneTests.zoneCount(fin, "You", "exile", "Reconstruct History") == 1, "Reconstruct History is exiled");
        check(you.intentsLeft() <= 1, "every target question was asked (left " + you.intentsLeft() + ")");
        boolean skipMarked = false, notice = false;
        for (JsonObject d : questions(you)) if (isDecision(d, "target"))
            for (var e : d.getAsJsonArray("options")) if (e.getAsJsonObject().has("skip")) skipMarked = true;
        synchronized (you.received()) { for (JsonObject m : you.received()) if ("notice".equals(ScriptPolicy.str(m, "type")) && ScriptPolicy.str(m, "text").contains("no targets chosen")) notice = true; }
        check(skipMarked, "the OK button of an empty \"up to one\" target question is marked skip:true");
        check(notice == (expectHand.length == 0), "a notice says nothing was chosen exactly when every slot was skipped (notice=" + notice + ")");
    }

    static void reconstructNone() throws Exception {
        reconstruct(new String[] { null, null, null, null, null }, new String[0]);
    }

    static void reconstructThree() throws Exception {
        reconstruct(new String[] { null, null, "Lightning Bolt", "Divination", "Chandra Nalaar" }, new String[] { "Lightning Bolt", "Divination", "Chandra Nalaar" });
    }

    static void reconstructAll() throws Exception {
        reconstruct(new String[] { "Sol Ring", "Pacifism", "Shock", "Lava Spike", "Chandra Nalaar" },
                new String[] { "Sol Ring", "Pacifism", "Shock", "Lava Spike", "Chandra Nalaar" });
    }

    static void probeMulti() throws Exception {
        probe("multi-target.state", "{'kind':'priority','pick':'Cast Decimate'}", "{'kind':'target','pick':'Sol Ring'}",
                "{'kind':'target','pick':'Grizzly Bears'}", "{'kind':'target','pick':'Glorious Anthem'}", "{'kind':'target','pick':'Plains (Opponent'}",
                "{'kind':'priority','pick':'Cast Forked Bolt'}",
                "{'kind':'priority','pick':'Cast Lorehold Command'}",
                "{'concede':true,'if':{'turn':3}}");
    }

    static List<String> names(JsonObject fin, String player, String zone) {
        List<String> out = new ArrayList<>();
        for (var e : LiveTests.playerIn(fin, player).getAsJsonArray(zone)) out.add(ScriptPolicy.str(e.getAsJsonObject(), "name"));
        return out;
    }

    /** Multi-target class: Decimate (4 groups), Forked Bolt (divided among two), Lorehold Command (two modes, two targets). */
    static void multiTarget() throws Exception {
        ScriptPolicy you = smart(null, "{'kind':'priority','pick':'Cast Decimate'}", "{'kind':'target','pick':'Sol Ring'}",
                "{'kind':'target','pick':'Grizzly Bears'}", "{'kind':'target','pick':'Glorious Anthem'}", "{'kind':'target','pick':'Plains (Opponent'}",
                "{'kind':'priority','pick':'Cast Forked Bolt'}", "{'kind':'target','pick':'Opponent'}", "{'kind':'target','pick':'Hill Giant'}",
                "{'kind':'priority','pick':'Cast Lorehold Command'}", "{'kind':'choose','pick':'deals 3 damage'}", "{'kind':'choose','pick':'Sacrifice a permanent'}",
                "{'kind':'target','pick':'Opponent'}", "{'kind':'target','pick':'You'}",
                "{'concede':true,'if':{'turn':3}}");
        game("multi-target.state", you, policy("{'concede':true,'if':{'turn':4}}"));
        for (JsonObject d : questions(you)) if (!isDecision(d, "payMana")) System.out.println("  Q " + brief(d));
        JsonObject fin = lastState(you);
        List<String> opp = names(fin, "Opponent", "battlefield");
        int oppLife = LiveTests.life(fin, "Opponent"), myLife = LiveTests.life(fin, "You");
        System.out.println("  opponent battlefield=" + opp + " oppLife=" + oppLife + " myLife=" + myLife + " left=" + you.intentsLeft());
        for (String n : List.of("Sol Ring", "Grizzly Bears", "Glorious Anthem", "Plains")) check(!opp.contains(n), "Decimate destroyed " + n);
        check(!opp.contains("Hill Giant") || oppLife < 19, "Forked Bolt hit both its targets");
        check(oppLife == 20 - 1 - 3, "Opponent took 1 (Forked Bolt) + 3 (Lorehold Command): " + oppLife);
        check(myLife == 23, "You gained 3 (Lorehold Command): " + myLife);
        check(you.intentsLeft() <= 1, "every scripted step happened (left " + you.intentsLeft() + ")");
    }

    /** A scenario game with a time cap (so a broken guard fails the test instead of hanging the suite). */
    static JsonObject cappedGame(String state, ScriptPolicy you, int maxSeconds) throws Exception {
        List<LiveGame.Seat> seats = new ArrayList<>();
        seats.add(new LiveGame.Seat("You", "mono-green.dck", LiveTests.connect(you)));
        seats.add(new LiveGame.Seat("Opponent", "mono-red.dck", null));
        List<String> scenario = java.nio.file.Files.readAllLines(LiveTests.bridge.resolve("scenarios").resolve(state));
        JsonObject r = LiveGame.play(LiveTests.decksDir(), seats, 42, scenario, forge.game.GameType.Constructed, 0, maxSeconds);
        Thread.sleep(300);
        return r;
    }

    /** Mandatory endless loop (AI Worldgorger Dragon + Animate Dead): the watchdog ends it as a draw, with a notice. */
    static void mandatoryLoopDraw() throws Exception {
        System.setProperty("mtgar.watchdog.loopResolutions", "200");
        System.setProperty("mtgar.watchdog.loopMs", "3000");
        try {
            ScriptPolicy you = smart(null);
            long t0 = System.currentTimeMillis();
            JsonObject r = cappedGame("loop-worldgorger.state", you, 240);
            System.out.println("  result: stoppedBy=" + r.get("stoppedBy") + " draw=" + r.get("draw") + " timedOut=" + r.get("timedOut") + " in " + (System.currentTimeMillis() - t0) + " ms");
            check(r.has("stoppedBy") && ScriptPolicy.str(r, "stoppedBy").contains("endless loop"), "the watchdog stopped the loop: " + r.get("stoppedBy"));
            check(r.get("draw").getAsBoolean(), "the game is a draw");
            check(!r.has("timedOut"), "it ended by the loop rule, not the test time cap");
            boolean told = false;
            synchronized (you.received()) { for (JsonObject m : you.received()) if ("notice".equals(ScriptPolicy.str(m, "type")) && ScriptPolicy.str(m, "text").contains("endless loop")) told = true; }
            check(told, "the player was told why");
        } finally {
            System.clearProperty("mtgar.watchdog.loopResolutions");
            System.clearProperty("mtgar.watchdog.loopMs");
        }
    }

    /** Known issue: a face-down card you may look at and cast (Gonti) had no name in its option label. */
    static void gontiLabel() throws Exception {
        ScriptPolicy you = PlayZoneTests.smart("{'kind':'priority','pick':'Cast Gonti'}", "{'concede':true,'if':{'turn':3}}");
        game("playzones-gonti.state", you, policy("{'concede':true,'if':{'turn':3}}"));
        String label = null;
        for (JsonObject d : PlayZoneTests.priorities(you)) {
            JsonObject o = PlayZoneTests.option(d, "from Opponent exile");
            if (o != null) { label = ScriptPolicy.str(o, "label"); break; }
        }
        System.out.println("  label=" + label);
        check(label != null && label.contains("Lightning Bolt"), "the face-down card you may cast is named in its label: " + label);
    }

    /**
     * Human-seat fuzz: a random LEGAL player that, before about a third of its answers, also sends a hostile message
     * (wrong ids, out-of-range numbers, stale or missing seq, wrong types, duplicates, undo spam, sandbox tools in a normal
     * game, replies to no question, unknown types). The server must answer each with an error (or ignore it), never take it
     * as an answer, and finish every game. Some games concede in the middle of a decision.
     */
    static void hostileFuzz() throws Exception {
        int games = Integer.getInteger("fuzz.games", 4);
        int totalHostile = 0, totalErrors = 0;
        for (int g = 0; g < games; g++) {
            Random rnd = new Random(1000 + g);
            RandomPolicy legal = new RandomPolicy(2000 + g);
            QueueChannel[] pair = QueueChannel.pair();
            int[] hostile = { 0 }, errors = { 0 }, decisions = { 0 };
            boolean concedeMid = g % 2 == 1;
            Thread client = new Thread(() -> {
                JsonObject msg;
                while ((msg = pair[1].receive()) != null) {
                    String type = ScriptPolicy.str(msg, "type");
                    if (type.equals("error")) errors[0]++;
                    if (type.equals("gameOver")) break;
                    if (!type.equals("decision")) continue;
                    decisions[0]++;
                    int seq = msg.get("seq").getAsInt();
                    int n = msg.getAsJsonArray("options").size();
                    if (concedeMid && decisions[0] == 120) { pair[1].send(j("{\"seq\":" + seq + ",\"concede\":true}")); continue; }
                    if (rnd.nextInt(3) == 0) {
                        String[] bad = {
                            "{\"seq\":" + seq + ",\"choose\":[" + (n + 5) + "]}", "{\"seq\":" + seq + ",\"choose\":[-1]}",
                            "{\"seq\":" + seq + ",\"choose\":\"abc\"}", "{\"seq\":" + seq + ",\"number\":-999999}",
                            "{\"seq\":" + seq + ",\"number\":2147483647}", "{\"seq\":" + (seq - 1) + ",\"choose\":[0]}",
                            "{\"seq\":" + seq + "}", "{\"seq\":" + seq + ",\"undo\":true}", "{\"seq\":" + seq + ",\"undo\":true}",
                            "{\"type\":\"sandbox\",\"op\":\"draw\",\"count\":5}", "{\"seq\":" + seq + ",\"choose\":[0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0]}",
                            "{\"type\":\"whatever\"}", "{\"seq\":" + seq + ",\"amounts\":{\"0\":-5}}", "{\"seq\":" + seq + ",\"text\":null}",
                            "{\"seq\":" + (seq + 50) + ",\"choose\":[0]}", "{\"seq\":\"x\",\"choose\":[0]}",
                        };
                        pair[1].send(j(bad[rnd.nextInt(bad.length)]));
                        hostile[0]++;
                    }
                    JsonObject r = legal.onMessage(msg);
                    if (r != null) {
                        pair[1].send(r);
                        if (rnd.nextInt(10) == 0) pair[1].send(r.deepCopy());   // rapid duplicate
                    }
                }
            }, "fuzz-client");
            client.setDaemon(true);
            client.start();
            List<LiveGame.Seat> seats = new ArrayList<>();
            seats.add(new LiveGame.Seat("You", "mono-green.dck", pair[0]));
            seats.add(new LiveGame.Seat("Opponent", "mono-red.dck", null));
            long t0 = System.currentTimeMillis();
            JsonObject r = LiveGame.play(LiveTests.decksDir(), seats, 77 + g, null, forge.game.GameType.Constructed, 16, 300);
            Thread.sleep(300);
            System.out.println("  fuzz game " + g + ": turns=" + r.get("turns") + " winner=" + r.get("winner") + " decisions=" + decisions[0]
                    + " hostile=" + hostile[0] + " errors=" + errors[0] + (r.has("timedOut") ? " TIMEOUT" : "") + " " + (System.currentTimeMillis() - t0) + " ms");
            check(!r.has("timedOut"), "fuzz game " + g + " finished (no hang)");
            totalHostile += hostile[0];
            totalErrors += errors[0];
        }
        check(totalHostile > 20, "hostile messages were sent: " + totalHostile);
        check(totalErrors > 0, "the server answered hostile messages with errors: " + totalErrors);
    }

    static JsonObject j(String s) { return com.google.gson.JsonParser.parseString(s).getAsJsonObject(); }

    /** Soak repro: firesong-v5-mana vs the practice dummy (seed 1021), GreedyPolicy; prints the last decisions. */
    static void probeGreedyLoop() throws Exception {
        GreedyPolicy g = new GreedyPolicy("You");
        ScriptPolicy you = new ScriptPolicy(new ArrayList<>()) {
            boolean first = true;
            @Override
            public synchronized JsonObject onMessage(JsonObject msg) {
                received().add(msg);
                if (!"decision".equals(str(msg, "type"))) return null;
                JsonObject r = g.onMessage(msg);
                if (r != null && first && !r.has("concede")) { first = false; r.add("smartStops", j("{\"enabled\":true,\"oppPace\":\"off\"}")); }
                return r;
            }
        };
        forge.deck.Deck mine = DeckImport.read(new java.io.File(LiveTests.bridge.resolveSibling("my-decks").resolve("firesong-v5-mana.txt").toString()), true).deck();
        List<LiveGame.Seat> seats = new ArrayList<>();
        seats.add(new LiveGame.Seat("You", mine.getName(), LiveTests.connect(you), mine));
        seats.add(new LiveGame.Seat(SandboxSupport.DUMMY_NAME, SandboxSupport.DUMMY_DECK, null, SandboxSupport.dummyDeck(true)));
        JsonObject r = LiveGame.play(null, seats, 1021, null, forge.game.GameType.Commander, 30, 200, new Shortcuts.Options(false, false, 2, false));
        Thread.sleep(300);
        LiveTests.save(you, "greedyloop");
        List<JsonObject> qs = new ArrayList<>();
        synchronized (you.received()) { for (JsonObject m : you.received()) if ("decision".equals(ScriptPolicy.str(m, "type"))) qs.add(m); }
        System.out.println("  result=" + r + " decisions=" + qs.size());
        for (int i = Math.max(0, qs.size() - 12); i < qs.size(); i++) System.out.println("  Q " + brief(qs.get(i)));
    }

    /** Concede in the middle of each kind of open input (paying mana, choosing targets, selecting cards): the game must end. */
    static void concedeMidInput() throws Exception {
        String[][] cases = {
            { "playzones-gonti.state", "{'kind':'priority','pick':'Cast Gonti'}", "{'concede':true,'kind':'payMana'}" },
            { "playzones-gonti.state", "{'kind':'priority','pick':'Cast Gonti'}", "{'concede':true,'kind':'select'}" },
            { "multi-target.state", "{'kind':'priority','pick':'Cast Decimate'}", "{'concede':true,'kind':'target'}" },
            { "maycast-chandra.state", "{'kind':'priority','pick':'Exile the top card'}", "{'concede':true,'kind':'confirm'}" },
        };
        for (String[] c : cases) {
            ScriptPolicy you = smart(null, c[1], c[2]);
            long t0 = System.currentTimeMillis();
            JsonObject r = cappedGame(c[0], you, 90);
            System.out.println("  " + c[0] + " concede at " + c[2] + ": winner=" + r.get("winner") + " timedOut=" + r.get("timedOut") + " " + (System.currentTimeMillis() - t0) + " ms left=" + you.intentsLeft());
            check(you.intentsLeft() == 0, "the concede happened at the open input");
            check(!r.has("timedOut"), "the game ended after conceding mid-input (no spin)");
            check("Opponent".equals(ScriptPolicy.str(r, "winner")), "the opponent won");
        }
    }

    /** Owner report: Find // Finality. picks = label words per target question ("OK" = done / skip). */
    static void find(String[] picks, String[] expectHand, String[] notInHand) throws Exception {
        List<String> intents = new ArrayList<>(List.of("{'kind':'priority','pick':'Cast Find'}"));
        for (String p : picks) intents.add("{'kind':'target','pick':'" + p + "'}");
        intents.add("{'concede':true,'if':{'turn':3}}");
        ScriptPolicy you = smart(null, intents.toArray(new String[0]));
        game("find-finality.state", you, policy("{'concede':true,'if':{'turn':4}}"));
        for (JsonObject d : questions(you)) if (isDecision(d, "target")) System.out.println("  Q " + brief(d));
        JsonObject fin = lastState(you);
        List<String> hand = names(fin, "You", "hand");
        System.out.println("  picks=" + java.util.Arrays.toString(picks) + " hand=" + hand);
        for (String n : expectHand) check(hand.contains(n), n + " returned to hand: " + hand);
        for (String n : notInHand) check(!hand.contains(n), n + " stayed in the graveyard: " + hand);
        check(PlayZoneTests.zoneCount(fin, "You", "graveyard", "Find // Finality") + PlayZoneTests.zoneCount(fin, "You", "graveyard", "Find") == 1
                || names(fin, "You", "graveyard").toString().contains("Find"), "Find went to the graveyard: " + names(fin, "You", "graveyard"));
        check(you.intentsLeft() <= 1, "every target question was asked (left " + you.intentsLeft() + ")");
    }

    static void findTwo() throws Exception { find(new String[] { "Grizzly Bears", "Hill Giant" }, new String[] { "Grizzly Bears", "Hill Giant" }, new String[] { "Llanowar Elves" }); }
    static void findOne() throws Exception { find(new String[] { "Llanowar Elves", "OK" }, new String[] { "Llanowar Elves" }, new String[] { "Grizzly Bears", "Hill Giant" }); }

    /** Leak check: after several finished games in one JVM, no finished game's Decider (and so its Game) stays alive. */
    static void finishedGamesAreFreed() throws Exception {
        // what earlier tests left behind is named, and not taken for a leak: only the five games played here count
        System.gc();
        Thread.sleep(200);
        java.util.Set<Object> before = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        int left = 0;
        for (java.lang.ref.WeakReference<Decider> r : deciders()) { before.add(r); if (r.get() != null) left++; }
        for (int i = 0; i < 5; i++) {
            ScriptPolicy you = smart(null, "{'kind':'priority','pick':'Play Forest'}", "{'concede':true,'if':{'turn':3}}");
            game("autoadvance-land-only.state", you, policy("{'concede':true,'if':{'turn':4}}"));
        }
        int live = Integer.MAX_VALUE;
        for (int i = 0; i < 10 && live > 1; i++) {
            System.gc();
            Thread.sleep(200);
            live = 0;
            for (java.lang.ref.WeakReference<Decider> r : deciders()) if (!before.contains(r) && r.get() != null) live++;
        }
        System.out.println("  live Deciders of these 5 games (2 per game) after GC: " + live + "; left by earlier tests: " + left + " before, " + (Decider.liveCount() - live) + " now");
        check(live <= 2, "finished games are freed (live Deciders " + live + ", and " + left + " of earlier tests)");
    }

    /** Every seat's Decider the bridge knows (Decider.BY_CHANNEL). */
    @SuppressWarnings("unchecked")
    private static List<java.lang.ref.WeakReference<Decider>> deciders() throws Exception {
        java.lang.reflect.Field f = Decider.class.getDeclaredField("BY_CHANNEL");
        f.setAccessible(true);
        var all = (java.util.Map<Channel, java.lang.ref.WeakReference<Decider>>) f.get(null);
        synchronized (all) { return new ArrayList<>(all.values()); }
    }

    static void probeFind() throws Exception {
        probe("find-finality.state", "{'kind':'priority','pick':'Cast Find'}", "{'concede':true,'if':{'turn':3}}");
    }

    static void probeCascade() throws Exception {
        probe("maycast-cascade.state", "{'kind':'priority','pick':'Cast Bloodbraid Elf'}", "{'concede':true,'if':{'turn':3}}");
    }
}
