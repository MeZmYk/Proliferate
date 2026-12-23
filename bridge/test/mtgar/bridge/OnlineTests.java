// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import forge.game.GameType;

/**
 * Play with friends (docs/MULTIPLAYER.md): hidden information per seat in a game with several human seats, the
 * guest gate of OnlineHost (room code + seat token, no files, size and rate limits) and the relay (tools/relay).
 * Run from LiveTests (java bridge/Launcher.java test onlineHiddenInfo onlineGate onlineRelay).
 */
final class OnlineTests {
    private OnlineTests() {}

    static void check(boolean ok, String what) { LiveTests.check(ok, what); }

    // ------------------------------------------------------------------ hidden information

    /** Hidden cards per seat (names that must never reach the other human seat). */
    static final String[] A_HIDDEN = {"Colossal Dreadmaw", "Divination", "Serra Angel", "Ainok Tracker", "Saw It Coming", "Abzan Guide"};
    static final String[] B_HIDDEN = {"Hill Giant", "Shock", "Air Elemental", "Icefeather Aven"};

    /**
     * Three seats: A and B are two human (bridge) seats, C is Forge's AI. A holds Colossal Dreadmaw + Divination,
     * a library of Serra Angels, a face-down Ainok Tracker (morph) on the battlefield and a face-down Lightning Bolt in
     * exile; B holds Hill Giant + Shock, a library of Air Elementals and a face-down Icefeather Aven. Both just pass for
     * three turns. Every message each seat received is checked: none of the other human's hidden names (or their printings)
     * appear anywhere in it, while each seat does see its own hand and its own face-down cards.
     */
    static void hiddenInfo() throws Exception {
        List<String> scenario = List.of(
                "turn=1", "activeplayer=p2", "activephase=MAIN1",
                "p0life=20", "p0hand=Colossal Dreadmaw;Divination;Abzan Guide",
                "p0battlefield=Forest;Island;Forest;Ainok Tracker|FaceDown",
                "p0exile=Saw It Coming|Foretold",
                "p0library=Serra Angel;Serra Angel;Serra Angel;Serra Angel;Serra Angel;Serra Angel;Serra Angel;Serra Angel",
                "p1life=20", "p1hand=Hill Giant;Shock",
                "p1battlefield=Mountain;Icefeather Aven|FaceDown",
                "p1library=Air Elemental;Air Elemental;Air Elemental;Air Elemental;Air Elemental;Air Elemental;Air Elemental;Air Elemental",
                "p2life=20", "p2hand=Mountain;Mountain", "p2battlefield=Mountain",
                "p2library=Mountain;Mountain;Mountain;Mountain;Mountain;Mountain;Mountain;Mountain");
        // Ann tries to cast Abzan Guide (she can't pay its {3}{W}{B}{G}, so it goes back): the payment is Ann's alone
        ScriptPolicy a = LiveTests.policy("{'kind':'priority','if':{'stack':'empty','phase':'MAIN1'},'pick':'Cast Abzan Guide'}"),
                b = new ScriptPolicy(new ArrayList<>());
        List<LiveGame.Seat> seats = new ArrayList<>();
        seats.add(new LiveGame.Seat("Ann", "mono-green.dck", LiveTests.connect(a)));
        seats.add(new LiveGame.Seat("Ben", "mono-red.dck", LiveTests.connect(b)));
        seats.add(new LiveGame.Seat("Cora", "mono-red.dck", null));
        JsonObject result = LiveGame.play(LiveTests.decksDir(), seats, 42, scenario, GameType.Constructed, 3);
        Thread.sleep(300);
        LiveTests.save(a, "ann");
        LiveTests.save(b, "ben");
        String annAll = all(a), benAll = all(b);
        check(annAll.length() > 1000 && benAll.length() > 1000, "both human seats got messages (" + annAll.length() + ", " + benAll.length() + " chars)");
        for (String n : A_HIDDEN) check(!benAll.contains(n), "Ben never sees Ann's hidden card " + n);
        for (String n : B_HIDDEN) check(!annAll.contains(n), "Ann never sees Ben's hidden card " + n);
        // own hand: listed for its owner
        check(LiveTests.has(a, m -> inHand(m, "Ann", "Colossal Dreadmaw")), "Ann sees her own hand");
        check(LiveTests.has(b, m -> inHand(m, "Ben", "Hill Giant")), "Ben sees his own hand");
        check(!LiveTests.has(b, m -> m.has("state") && LiveTests.playerIn(m, "Ann") != null && LiveTests.playerIn(m, "Ann").has("hand")),
                "no state sent to Ben ever lists Ann's hand");
        check(LiveTests.has(b, m -> m.has("state") && LiveTests.playerIn(m, "Ann") != null && !LiveTests.playerIn(m, "Ann").has("hand")
                && LiveTests.playerIn(m, "Ann").get("handSize").getAsInt() >= 2), "Ben sees only Ann's hand size");
        // own face-down cards: the controller sees what they are (faceDown:true), the others see a face-down card only
        check(LiveTests.has(a, m -> faceDownNamed(m, "Ann", "battlefield", "Ainok Tracker")), "Ann sees her own face-down Ainok Tracker");
        check(LiveTests.has(a, m -> faceDownNamed(m, "Ann", "exile", "Saw It Coming")), "Ann sees her own foretold (face-down exiled) Saw It Coming");
        check(LiveTests.has(b, m -> hasFaceDown(m, "Ann", "exile")), "Ben sees that Ann has a face-down exiled card");
        check(LiveTests.has(b, m -> faceDownNamed(m, "Ben", "battlefield", "Icefeather Aven")), "Ben sees his own face-down Icefeather Aven");
        check(LiveTests.has(b, m -> hasFaceDown(m, "Ann", "battlefield")), "Ben sees that Ann has a face-down permanent");
        check(!benAll.contains("\"set\":\"KTK\"") || !benAll.contains("Ainok"), "no printing of Ann's morph for Ben");
        // fb-0160: "pt" (a creature that isn't in play) is on your own hand's cards and never on a card that is hidden or face down
        check(annAll.contains("\"pt\":\"6/6\""), "Ann's own Colossal Dreadmaw in hand has its power and toughness");
        check(!benAll.contains("\"pt\":\"6/6\""), "and Ben is never sent them");
        for (ScriptPolicy s : List.of(a, b)) check(!LiveTests.has(s, OnlineTests::hiddenSaysMore), "no hidden or face-down card carries \"pt\", \"text\" or \"manaCost\"");
        System.out.println("  hidden info: Ann " + a.received().size() + " messages, Ben " + b.received().size() + " messages, result " + result.get("turns"));
    }

    /** Is there a hidden or face-down card anywhere in this message that says more than that? */
    private static boolean hiddenSaysMore(JsonElement e) {
        if (e.isJsonArray()) { for (JsonElement x : e.getAsJsonArray()) if (hiddenSaysMore(x)) return true; return false; }
        if (!e.isJsonObject()) return false;
        JsonObject o = e.getAsJsonObject();
        if ((o.has("faceDown") || "(hidden)".equals(ScriptPolicy.str(o, "name"))) && (o.has("pt") || o.has("text") || o.has("manaCost"))) return true;
        for (var x : o.entrySet()) if (hiddenSaysMore(x.getValue())) return true;
        return false;
    }

    static boolean inHand(JsonObject m, String player, String name) {
        JsonObject p = m.has("state") ? LiveTests.playerIn(m, player) : null;
        if (p == null || !p.has("hand")) return false;
        for (var e : p.getAsJsonArray("hand")) if (name.equals(ScriptPolicy.str(e.getAsJsonObject(), "name"))) return true;
        return false;
    }

    // ------------------------------------------------------------------ test WebSocket client (JDK only)

    /** A WebSocket client that queues every text message (and the close code) for the test to read. */
    static final class Ws implements WebSocket.Listener {
        final LinkedBlockingQueue<String> in = new LinkedBlockingQueue<>();
        final StringBuilder part = new StringBuilder();
        volatile int closeCode = -1;
        volatile String closeReason;
        WebSocket ws;
        CompletableFuture<?> chain = CompletableFuture.completedFuture(null);
        static final HttpClient HTTP = HttpClient.newHttpClient();

        static Ws open(String url, String... headers) {
            Ws w = new Ws();
            WebSocket.Builder b = HTTP.newWebSocketBuilder();
            for (int i = 0; i + 1 < headers.length; i += 2) b.header(headers[i], headers[i + 1]);   // R15 live-friends
            w.ws = b.buildAsync(URI.create(url), w).orTimeout(10, TimeUnit.SECONDS).join();
            return w;
        }

        /** Null if the handshake fails (e.g. 404). */
        static Ws tryOpen(String url) {
            try { return open(url); } catch (RuntimeException e) { return null; }
        }

        synchronized void send(String text) { WebSocket w = ws; chain = chain.thenCompose(v -> w.sendText(text, true)); chain.join(); }
        void send(JsonObject o) { send(o.toString()); }

        String next(long ms) throws InterruptedException { return in.poll(ms, TimeUnit.MILLISECONDS); }

        /** The next message with this "type" (others are skipped), or null. */
        /** 0.3.2: the messages nextOfType skipped while waiting (newest last, at most 6), so a failed wait says what came instead. */
        final java.util.ArrayDeque<String> skipped = new java.util.ArrayDeque<>();

        JsonObject nextOfType(String type, long ms) throws InterruptedException {
            long end = System.currentTimeMillis() + ms;
            while (System.currentTimeMillis() < end) {
                String t = next(Math.max(1, end - System.currentTimeMillis()));
                if (t == null) return null;
                JsonObject o = JsonParser.parseString(t).getAsJsonObject();
                if (type.equals(ScriptPolicy.str(o, "type"))) return o;
                synchronized (skipped) { skipped.addLast(t.length() > 300 ? t.substring(0, 300) : t); while (skipped.size() > 6) skipped.removeFirst(); }
            }
            return null;
        }

        boolean waitClosed(long ms) throws InterruptedException {
            long end = System.currentTimeMillis() + ms;
            while (closeCode < 0 && System.currentTimeMillis() < end) Thread.sleep(20);
            return closeCode >= 0;
        }

        void abort() { ws.abort(); }

        @Override public CompletionStage<?> onText(WebSocket w, CharSequence data, boolean last) {
            part.append(data);
            if (last) { in.add(part.toString()); part.setLength(0); }
            w.request(1);
            return null;
        }
        @Override public CompletionStage<?> onClose(WebSocket w, int code, String reason) { closeCode = code; closeReason = reason; return null; }
        @Override public void onError(WebSocket w, Throwable error) { if (closeCode < 0) closeCode = 1006; }
    }

    static int freePort() throws Exception {
        try (java.net.ServerSocket s = new java.net.ServerSocket(0)) { return s.getLocalPort(); }
    }

    static JsonObject obj(String json) { return JsonParser.parseString(json.replace('\'', '"')).getAsJsonObject(); }

    // ------------------------------------------------------------------ relay pairing

    /** Start tools/relay/Relay.java on a free port (a child Java process, as the owner would run it). */
    static Process startRelay(int port, String... extra) throws Exception {
        Path relay = LiveTests.bridge.resolveSibling("tools").resolve("relay").resolve("Relay.java");
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        List<String> cmd = new ArrayList<>(List.of(java, "-Xmx128m", relay.toString(), "--port", String.valueOf(port), "--bind", "127.0.0.1"));
        cmd.addAll(List.of(extra));   // R15 live-friends: limits for the budget test
        Process p = new ProcessBuilder(cmd)
                .redirectErrorStream(true).redirectOutput(LiveTests.bridge.resolve("out").resolve("relay-test.log").toFile()).start();
        for (int i = 0; i < 100; i++) {   // the single-file launcher compiles it first (a second or two)
            try (java.net.Socket s = new java.net.Socket("127.0.0.1", port)) { return p; } catch (java.io.IOException e) { Thread.sleep(150); }
        }
        p.destroy();
        throw new AssertionError("the relay did not start");
    }

    /**
     * tools/relay: a host registers a room, a guest with the code is paired with it and text passes both ways; a wrong
     * code is refused; another host can't take the room; an oversized guest message closes that guest (the host hears
     * "C<id>"); when the host's link drops its guests are closed with 1012 and the host takes the room back with its key.
     */
    static void relay() throws Exception {
        int port = freePort();
        Process p = startRelay(port);
        try {
            String base = "ws://127.0.0.1:" + port;
            Ws host = Ws.open(base + "/host");
            host.send("HABC234:" + "k".repeat(24));
            check("KABC234".equals(host.next(5000)), "the relay registered the room");
            check(Ws.tryOpen(base + "/g/ZZZ999") == null, "a wrong room code is refused");
            Ws thief = Ws.open(base + "/host");
            thief.send("HABC234:" + "x".repeat(24));
            String th = thief.next(5000);
            check("Etaken".equals(th), "another host can't take the room: " + th + " close " + thief.closeCode + " " + thief.closeReason);
            Ws guest = Ws.open(base + "/g/abc234");   // codes are not case sensitive
            String open = host.next(5000);
            check(open != null && open.matches("O\\d+"), "the host hears a guest connect: " + open);
            String id = open.substring(1);
            guest.send("{\"type\":\"hello\",\"x\":\"a:b\"}");
            check(("M" + id + ":{\"type\":\"hello\",\"x\":\"a:b\"}").equals(host.next(5000)), "guest -> host passes unchanged");
            host.send("M" + id + ":{\"type\":\"lobby\"}");
            check("{\"type\":\"lobby\"}".equals(guest.next(5000)), "host -> guest passes unchanged");
            String big = "x".repeat(200_000);   // a big game state host -> guest is fine
            host.send("M" + id + ":" + big);
            check(big.equals(guest.next(5000)), "a 200 KB message reaches the guest");
            long t0 = System.nanoTime();
            for (int i = 0; i < 20; i++) { guest.send("ping" + i); check(("M" + id + ":ping" + i).equals(host.next(5000)), "round trip " + i); }
            System.out.println("  relay: 20 guest->host messages in " + (System.nanoTime() - t0) / 1_000_000 + " ms (localhost)");
            Ws guest2 = Ws.open(base + "/g/ABC234");
            String open2 = host.next(5000);
            guest2.send("y".repeat(70_000));   // over the 64 KB guest cap
            check(guest2.waitClosed(5000) && guest2.closeCode == 1009, "an oversized guest message closes that guest (1009): " + guest2.closeCode);
            check(("C" + open2.substring(1)).equals(host.next(5000)), "the host hears that guest leave");
            host.send("C" + id + ":4001:ended");
            check(guest.waitClosed(5000) && guest.closeCode == 4001, "the host closes a guest with its own code (4001): " + guest.closeCode);
            Ws guest3 = Ws.open(base + "/g/ABC234");
            check(host.next(5000).startsWith("O"), "a third guest connects");
            host.abort();
            check(guest3.waitClosed(5000) && guest3.closeCode == 1012, "the host's link dropped: guests are told to reconnect (1012): " + guest3.closeCode);
            Ws back = Ws.open(base + "/host");
            back.send("HABC234:" + "k".repeat(24));
            check("KABC234".equals(back.next(5000)), "the host takes its room back with its key");
            check(Ws.tryOpen(base + "/g/ABC234") != null, "friends can connect again");
        } finally {
            p.destroy();
            p.waitFor(5, TimeUnit.SECONDS);
        }
    }

    /**
     * R15 live-friends: the relay's traffic budget and address rules (docs/MULTIPLAYER-GO-LIVE.md M5, S4, S5).
     * "java Relay.java --self-test" passes (it also proves this Java can run the relay from source); at most
     * --rooms-per-ip rooms per host address; behind a proxy the LAST X-Forwarded-For entry counts (a forged first entry
     * does not dodge the limit, and a different real address is not blocked by it); a room that passes its byte budget
     * is closed with "Elimit" and its code stays refused; a guest flooding messages is closed (1008).
     */
    static void relayLimits() throws Exception {
        Path relayFile = LiveTests.bridge.resolveSibling("tools").resolve("relay").resolve("Relay.java");
        String javaExe = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        Process self = new ProcessBuilder(javaExe, "-Xmx128m", relayFile.toString(), "--self-test").redirectErrorStream(true).start();
        String selfOut = new String(self.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        check(self.waitFor(60, TimeUnit.SECONDS) && self.exitValue() == 0 && selfOut.contains("relay self-test OK"), "java Relay.java --self-test passes:\n" + selfOut);
        int port = freePort();
        Process p = startRelay(port, "--room-mb", "1", "--rooms-per-ip", "2", "--trust-proxy", "true");
        try {
            String base = "ws://127.0.0.1:" + port;
            String key = "k".repeat(24);
            Ws a = Ws.open(base + "/host");
            a.send("HLIM001:" + key);
            check("KLIM001".equals(a.next(5000)), "room 1 from this address");
            Ws b = Ws.open(base + "/host");
            b.send("HLIM002:" + key);
            check("KLIM002".equals(b.next(5000)), "room 2 from this address");
            Ws c = Ws.open(base + "/host");
            c.send("HLIM003:" + key);
            check("Etoomany".equals(c.next(5000)), "a third room from the same address is refused (Etoomany)");
            Ws forged = Ws.open(base + "/host", "X-Forwarded-For", "10.9.9.9, 127.0.0.1");
            forged.send("HLIM004:" + key);
            check("Etoomany".equals(forged.next(5000)), "a forged FIRST X-Forwarded-For entry does not dodge the limit");
            Ws other = Ws.open(base + "/host", "X-Forwarded-For", "127.0.0.1, 10.9.9.9");
            other.send("HLIM005:" + key);
            check("KLIM005".equals(other.next(5000)), "the LAST X-Forwarded-For entry (the proxy's) is the address: another address may host");
            // a room over its byte budget (1 MB here) closes with Elimit; its code stays refused
            Ws guest = Ws.open(base + "/g/LIM001");
            String open = a.next(5000);
            check(open != null && open.startsWith("O"), "a guest joins room 1");
            String id = open.substring(1), chunk = "x".repeat(200_000);
            String last = null;
            for (int i = 0; i < 8 && last == null; i++) {
                try { a.send("M" + id + ":" + chunk); } catch (RuntimeException e) { break; }
                last = a.next(300);
            }
            if (last == null) last = a.next(5000);
            check("Elimit".equals(last), "the host hears Elimit once the room passed its budget: " + last);
            check(a.waitClosed(5000) && guest.waitClosed(5000), "the room's host and guest are closed (" + a.closeCode + ", " + guest.closeCode + ")");
            Ws again = Ws.open(base + "/host");
            again.send("HLIM001:" + key);
            check("Elimit".equals(again.next(5000)), "the same host can't reopen a room that used up its budget");
            // a guest that floods messages is closed (40 a second, bursts of 120)
            Ws flood = Ws.open(base + "/g/LIM002");
            String open2 = b.next(5000);
            int sent = 0;
            try { for (; sent < 400 && flood.closeCode < 0; sent++) flood.send("ping"); } catch (RuntimeException e) { /* closed under us */ }
            // 1008 is the relay's close; 1006 (no close frame) when this test client was still sending as the relay
            // dropped it: CI runners hit that race. Either way the guest is gone, and the host must hear it (below).
            check(flood.waitClosed(5000) && (flood.closeCode == 1008 || flood.closeCode == 1006),
                    "a flooding guest is closed (1008, or 1006 mid-send) after " + sent + " messages: " + flood.closeCode);
            String gone = null;
            for (int i = 0; i < 500 && gone == null; i++) { String t = b.next(2000); if (t == null) break; if (t.equals("C" + open2.substring(1))) gone = t; }
            check(gone != null, "the host hears the flooding guest leave");
        } finally {
            p.destroy();
            p.waitFor(5, TimeUnit.SECONDS);
        }
    }

    // ------------------------------------------------------------------ host + friends, end to end

    static int httpStatus(String url, String method) throws Exception {
        var req = java.net.http.HttpRequest.newBuilder(URI.create(url)).timeout(java.time.Duration.ofSeconds(20))   // R15 live-friends: never hang
                .method(method, java.net.http.HttpRequest.BodyPublishers.noBody()).build();
        return Ws.HTTP.send(req, java.net.http.HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    /** A friend's table: answers its own decisions with a RandomPolicy; checks what it sees. */
    static final class Table {
        final String name;
        final RandomPolicy policy;
        volatile Ws ws;
        volatile int decisions = 0, waitingFor = 0, chats = 0;
        volatile String leak = null, welcomeSeen = null;
        volatile boolean ended = false, gameOver = false;
        /** R15 live-friends: stall = stay connected but stop answering (M4); the last error / end reason seen. */
        volatile boolean stall = false;
        volatile String lastError = null, endedReason = null;
        volatile JsonObject lastWaiting;   // R15 live-friends: the newest waitingFor this table got
        volatile boolean sawDisconnected;
        volatile JsonObject lastWelcome;
        Thread thread;

        Table(String name, long seed) { this.name = name; this.policy = new RandomPolicy(seed); }

        void run() {
            thread = new Thread(() -> {
                while (!ended) {
                    Ws w = ws;
                    String t;
                    try { t = w.next(200); } catch (InterruptedException e) { return; }
                    if (t == null) { if (w.closeCode == 4001) ended = true; continue; }
                    JsonObject m = JsonParser.parseString(t).getAsJsonObject();
                    String type = ScriptPolicy.str(m, "type");
                    if (type.equals("welcome")) { lastWelcome = m; welcomeSeen = t; }
                    if (type.equals("waitingFor")) { waitingFor++; lastWaiting = m; if (m.has("disconnected")) sawDisconnected = true; }
                    if (type.equals("chat")) chats++;
                    if (type.equals("ended")) { endedReason = ScriptPolicy.str(m, "reason"); ended = true; }
                    if (type.equals("gameOver")) gameOver = true;
                    if (type.equals("error")) lastError = t;
                    JsonObject st = m.has("state") && m.get("state").isJsonObject() ? m.getAsJsonObject("state") : null;
                    if (st != null) {
                        if (!name.equals(ScriptPolicy.str(st, "you"))) leak = "state for " + ScriptPolicy.str(st, "you");
                        for (var p : st.getAsJsonArray("players")) {
                            JsonObject pj = p.getAsJsonObject();
                            if (!name.equals(ScriptPolicy.str(pj, "name")) && pj.has("hand")) leak = "saw the hand of " + ScriptPolicy.str(pj, "name");
                        }
                    }
                    if (stall && type.equals("decision")) { decisions++; continue; }   // R15 live-friends: an idle friend
                    JsonObject reply = policy.onMessage(m);
                    if (type.equals("decision")) decisions++;
                    if (reply != null && !reply.has("concede")) { try { w.send(reply); } catch (RuntimeException e) { /* reconnecting */ } }
                }
            }, "table-" + name);
            thread.setDaemon(true);
            thread.start();
        }
    }

    static void waitFor(java.util.function.BooleanSupplier ok, long ms, String what) throws InterruptedException {
        waitFor(ok, ms, () -> what);
    }

    /** R15 live-friends: the message is built when it times out (so it can show what was seen meanwhile). */
    static void waitFor(java.util.function.BooleanSupplier ok, long ms, java.util.function.Supplier<String> what) throws InterruptedException {
        long end = System.currentTimeMillis() + ms;
        while (!ok.getAsBoolean()) {
            if (System.currentTimeMillis() > end) throw new AssertionError("timed out: " + what.get());
            Thread.sleep(50);
        }
    }

    /** R15 live-friends: the host's view of a friend's seat by name (null = not in the room). */
    static JsonObject hostSeat(OnlineHost on, String name) {
        for (var s : on.hostView().getAsJsonArray("seats")) if (name.equals(ScriptPolicy.str(s.getAsJsonObject(), "name"))) return s.getAsJsonObject();
        return null;
    }

    /**
     * R15 live-friends: a friend drops and comes back with its token. The new connection opens first, then the old one
     * is cut (as a reloaded page or a Wi-Fi blip does). Waits up to 30 s for the welcome (10 s was too short on a loaded
     * PC: engine.md R14) and says what the table saw if none comes. A rejoin after the game ended is still welcomed (the
     * session waits for the host's rematch), so a game that ends meanwhile is fine.
     */
    static void rejoin(Table t, String url, String token, String who) throws Exception {
        t.lastWelcome = null;
        t.lastError = null;
        Ws old = t.ws;
        t.ws = Ws.open(url);
        old.abort();
        Thread.sleep(500);
        long t0 = System.currentTimeMillis();
        t.ws.send("{\"type\":\"join\",\"token\":\"" + token + "\"}");
        waitFor(() -> t.lastWelcome != null, 30000, () -> who + " rejoined (game over: " + t.gameOver + ", last error: " + t.lastError
                + ", close code " + t.ws.closeCode + " " + t.ws.closeReason + ")");
        System.out.println("  " + who + " rejoined in " + (System.currentTimeMillis() - t0) + " ms" + (t.gameOver ? " (after the game ended)" : ""));
    }

    /** R15 live-friends: after a rejoin, the other table no longer shows "Waiting for <who> to reconnect". */
    static void noStaleReconnect(Table other, Table back) throws InterruptedException {
        int seat = back.lastWelcome.get("seat").getAsInt();
        waitFor(() -> { JsonObject w = other.lastWaiting; return w == null || w.get("seat").getAsInt() != seat || !w.has("disconnected"); },
                5000, () -> "the other table still shows a reconnect countdown for seat " + seat + ": " + other.lastWaiting);
    }

    /**
     * The whole "Play with friends" path in one process, on free ports: an AppServer with OnlineHost (home-network listener
     * on 127.0.0.1 and a real relay child process). Checks the guest gate (no code / wrong code / plain join / no files /
     * no /api), deck checks in the lobby, then a 4-seat Commander game: the host's table (seat 1), Gus over the home network
     * (seat 2), Gil through the relay (seat 3) and an AI. Each table answers only its own decisions and never sees another
     * hand; Gus and Gil each drop their connection mid-game and rejoin with their token; chat reaches the tables; stopping
     * the game ends both friends' tables with 4001.
     */
    static void hostAndGuests() throws Exception {
        Path tmp = Files.createTempDirectory("proliferate-online-test");
        Path decks = tmp.resolve("my-decks");
        Files.createDirectories(decks);
        int wsPort = freePort(), lan = freePort(), relayPort = freePort();
        Process relay = startRelay(relayPort);
        AppServer app = new AppServer(decks.toFile(), LiveTests.bridge.resolve("web"), wsPort);
        app.prefs = null;
        app.configureOnline(lan, "127.0.0.1", "ws://127.0.0.1:" + relayPort);
        OnlineHost on = app.online();
        WebSocketClientChannel hostTable = null;
        try {
            JsonObject h = on.host(obj("{'name':'Hana','format':'commander','deck':{'random':true},'seats':[{'kind':'friend'},{'kind':'friend'},{'kind':'ai'}],'lan':true,'online':true}"));
            check(h.get("ok").getAsBoolean() && h.get("hosting").getAsBoolean(), "hosting started: " + h);
            String code = h.get("code").getAsString();
            check(code.matches("[A-Z2-9]{6}"), "a 6-letter room code: " + code);
            // R15 live-friends: 45 s (was 15): on a loaded PC the first link attempts can fail and the link's backoff
            // (2, 4, 8 s...) put the 3rd attempt at 14 s; the message says what the host saw
            waitFor(() -> "ready".equals(on.hostView().getAsJsonObject("online").get("status").getAsString()), 45000,
                    () -> "relay ready: " + on.hostView().getAsJsonObject("online"));
            String lanBase = "ws://127.0.0.1:" + lan, http = "http://127.0.0.1:" + lan;

            // --- the gate
            // R15 live-friends: the host's own screen gets its version, the idle limit and any Tailscale address (S8)
            JsonObject inf = on.info();
            check(inf.has("appVersion") && inf.get("protocol").getAsInt() == OnlineHost.PROTOCOL && inf.has("idleWarnSeconds") && inf.get("tailscale").isJsonArray(),
                    "info has appVersion, protocol, idleWarnSeconds, tailscale: " + inf);
            check(OnlineHost.isTailscale("100.101.102.103") && OnlineHost.isTailscale("100.64.0.1") && OnlineHost.isTailscale("100.127.255.254")
                    && !OnlineHost.isTailscale("100.63.0.1") && !OnlineHost.isTailscale("100.128.0.1") && !OnlineHost.isTailscale("192.168.1.20")
                    && !OnlineHost.isTailscale("bad"), "Tailscale addresses are 100.64.0.0/10 only");
            check(Ws.tryOpen(lanBase + "/") == null, "no room code: no WebSocket");
            check(Ws.tryOpen(lanBase + "/r/WRONG2") == null, "wrong room code: no WebSocket");
            check(httpStatus(http + "/api/decks", "GET") == 404 && httpStatus(http + "/api/app/quit", "POST") == 405
                    && httpStatus(http + "/api/deckfile?name=x.txt", "GET") == 404, "no /api on the friends' port");
            // the old table (bridge/web/play) and the test window: on the game's own port only, which is bound to this computer
            for (String old : new String[] { "/play", "/play/", "/play/play.js", "/window", "/" })
                check(httpStatus(http + old, "GET") == 404, "a friend can't load " + old);
            check("127.0.0.1".equals(AppServer.WS_HOST), "the game's own port is for this computer only: " + AppServer.WS_HOST);
            check(httpStatus(http + "/app/views/settings.js", "GET") == 404 && httpStatus(http + "/app/%2e%2e/%2e%2e/LICENSE", "GET") == 404
                    && httpStatus(http + "/app/table/fixtures/index.json", "GET") == 404, "only the table's static files");
            check(httpStatus(http + "/app/table/table.js", "GET") == 200 && httpStatus(http + "/r/" + code, "GET") == 200
                    && httpStatus(http + "/r/WRONG3", "GET") == 404, "the plain-browser join page and table files are served");
            check(httpStatus(http + "/pic?set=M21&name=Forest", "GET") == 204, "no local pictures for friends (Scryfall instead)");
            // R15 live-friends: a plain browser loads the table as ~40 separate file requests (no keep-alive). The old limit
            // of 30 connections a minute per address counted them, so the table failed to load at the start (an empty screen)
            // and the friend's own game socket was refused for a minute. Files now have their own, larger budget.
            String[] files = {"table/table.js", "table/decide.js", "table/dialogs.js", "table/cards.js", "common/ui.js", "common/api.js", "app.css", "online.css"};
            int okFiles = 0;
            for (int i = 0; i < 48; i++) if (httpStatus(http + "/app/" + files[i % files.length], "GET") == 200) okFiles++;
            check(okFiles == 48, "48 file requests in a row from one address are all served (" + okFiles + ")");
            Ws afterFiles = Ws.tryOpen(lanBase + "/r/" + code);
            check(afterFiles != null, "and that address can still open its game socket");
            afterFiles.abort();
            Ws probe = Ws.open(lanBase + "/r/" + code);
            probe.send("{\"type\":\"join\"}");
            JsonObject err = probe.nextOfType("error", 5000);
            check(err != null, "a plain join (no token) is refused");
            probe.send("{\"type\":\"join\",\"token\":\"guessed-token\"}");
            check(probe.nextOfType("error", 5000) != null, "a made-up token is refused");
            probe.send("{\"type\":\"hello\",\"room\":\"QQQQQQ\",\"name\":\"x\"}");
            check(probe.nextOfType("refused", 5000) != null && probe.waitClosed(5000), "a hello with the wrong room code is refused and closed");
            // R15 live-friends (M3): another protocol version gets a clear "update" message, both ways
            Ws oldApp = Ws.open(lanBase + "/r/" + code);
            oldApp.send(obj("{'type':'hello','room':'" + code + "','name':'Old','v':0,'app':'0.0.1'}"));
            JsonObject refOld = oldApp.nextOfType("refused", 5000);
            check(refOld != null && ScriptPolicy.str(refOld, "text").contains("older than your host") && ScriptPolicy.str(refOld, "text").contains("0.0.1")
                    && oldApp.waitClosed(5000), "an older friend is told to update: " + refOld);
            Ws newApp = Ws.open(lanBase + "/r/" + code);
            newApp.send(obj("{'type':'hello','room':'" + code + "','name':'New','v':" + (OnlineHost.PROTOCOL + 1) + ",'app':'9.9.9'}"));
            JsonObject refNew = newApp.nextOfType("refused", 5000);
            check(refNew != null && ScriptPolicy.str(refNew, "text").contains("Ask your host to update"), "a newer friend is told the host must update: " + refNew);
            check(hostSeat(on, "Old") == null && hostSeat(on, "New") == null, "refused friends take no seat");

            // --- lobby: Gus (home network) and Gil (relay)
            Ws gus = Ws.open(lanBase + "/r/" + code);
            gus.send(obj("{'type':'hello','room':'" + code.toLowerCase() + "','name':'Gus','v':1,'app':'1.2.3'}"));
            JsonObject lob = gus.nextOfType("lobby", 5000);
            check(lob != null && "Gus".equals(ScriptPolicy.str(lob, "name")) && lob.has("key") && !lob.toString().contains("token"), "Gus is in the lobby (no seat tokens in it): " + lob);
            check(lob.get("protocol").getAsInt() == OnlineHost.PROTOCOL && lob.has("app"), "the lobby tells the friend the host's protocol and app version");
            check("1.2.3".equals(ScriptPolicy.str(hostSeat(on, "Gus"), "app")), "the host sees Gus's app version");
            gus.send(obj("{'type':'deck','name':'Bad','text':'1 Notacard Xyzzy\\n'}"));
            check(gus.nextOfType("deckError", 8000) != null, "a deck with an unknown card is refused");
            JsonObject huge = new JsonObject();
            huge.addProperty("type", "deck");
            huge.addProperty("text", "1 Forest\n".repeat(4000));
            gus.send(huge);
            check(gus.nextOfType("deckError", 8000) != null, "a too-long deck list is refused");
            gus.send(obj("{'type':'ready','ready':true}"));
            check(gus.nextOfType("deckError", 5000) != null, "ready needs a deck first");
            String precon = LiveGame.preconNames().get(0);
            JsonObject pd = new JsonObject();
            pd.addProperty("type", "deck");
            pd.addProperty("precon", precon);
            gus.send(pd);
            JsonObject okDeck = gus.nextOfType("deckOk", 15000);
            check(okDeck != null && okDeck.has("commander"), "Gus's precon was accepted, with its commander: " + okDeck);
            gus.send(obj("{'type':'ready','ready':true}"));
            Ws gil = Ws.open("ws://127.0.0.1:" + relayPort + "/g/" + code);
            gil.send(obj("{'type':'hello','room':'" + code + "','name':'Gus'}"));
            JsonObject lob2 = gil.nextOfType("lobby", 8000);
            check(lob2 != null && "Gus (2)".equals(ScriptPolicy.str(lob2, "name")), "a second Gus gets a unique name: " + lob2);
            String gilName = "Gus (2)";
            gil.send(obj("{'type':'deck','random':true}"));
            check(gil.nextOfType("deckOk", 15000) != null, "Gil's random precon was accepted");
            gil.send(obj("{'type':'ready','ready':true}"));
            gil.send(obj("{'type':'chat','text':'One sec'}"));
            check(gus.nextOfType("chat", 5000) != null, "lobby chat reaches the other friend");
            Ws extra = Ws.open(lanBase + "/r/" + code);
            extra.send(obj("{'type':'hello','room':'" + code + "','name':'Late'}"));
            check(extra.nextOfType("refused", 5000) != null, "a third friend is refused: the room is full");
            waitFor(() -> {
                int ready = 0;
                for (var s : on.hostView().getAsJsonArray("seats")) if ("friend".equals(ScriptPolicy.str(s.getAsJsonObject(), "kind")) && s.getAsJsonObject().get("ready").getAsBoolean()) ready++;
                return ready == 2;
            }, 8000, "both friends ready");

            // --- the game
            JsonObject st = on.start(new JsonObject());
            check(st.has("ws"), "the game started: " + st);
            JsonObject s1 = gus.nextOfType("start", 5000), s2 = gil.nextOfType("start", 5000);
            check(s1 != null && s2 != null && s1.get("seat").getAsInt() == 2 && s2.get("seat").getAsInt() == 3, "each friend got its seat and token");
            check(!s1.get("token").getAsString().equals(s2.get("token").getAsString()), "different seat tokens");
            RandomPolicy hostPolicy = new RandomPolicy(7);
            hostTable = new WebSocketClientChannel(st.get("ws").getAsString(), 1);
            WebSocketClientChannel ht = hostTable;
            Thread hostThread = new Thread(() -> {
                JsonObject m;
                while ((m = ht.receive()) != null) {
                    JsonObject r = hostPolicy.onMessage(m);
                    if (r != null && !r.has("concede")) ht.send(r);
                }
            }, "host-table");
            hostThread.setDaemon(true);
            hostThread.start();
            Table tGus = new Table("Gus", 11), tGil = new Table(gilName, 12);
            String gusUrl = lanBase + "/r/" + code, gilUrl = "ws://127.0.0.1:" + relayPort + "/g/" + code;
            tGus.ws = Ws.open(gusUrl);
            tGil.ws = Ws.open(gilUrl);
            tGus.run();
            tGil.run();
            tGus.ws.send("{\"type\":\"join\",\"token\":\"" + s1.get("token").getAsString() + "\"}");
            tGil.ws.send("{\"type\":\"join\",\"token\":\"" + s2.get("token").getAsString() + "\"}");
            waitFor(() -> tGus.lastWelcome != null && tGil.lastWelcome != null, 20000, "both friends' tables welcomed");
            check(tGus.lastWelcome.get("seat").getAsInt() == 2 && !tGus.lastWelcome.has("rejoined"), "Gus: seat 2, a first join: " + tGus.welcomeSeen);
            check(tGil.lastWelcome.get("seat").getAsInt() == 3 && "Gus (2)".equals(ScriptPolicy.str(tGil.lastWelcome, "name")), "Gil: seat 3 through the relay");
            waitFor(() -> tGus.decisions >= 3 && tGil.decisions >= 3 || tGus.gameOver, 120000, "both friends decide");
            tGus.ws.send("{\"type\":\"newGame\"}");   // only the host starts games: dropped
            tGus.ws.send("{\"type\":\"chat\",\"text\":\"Good game\"}");
            // Gus drops (no goodbye) and comes back with his token (R15 live-friends: rejoin() waits 30 s, explains a timeout)
            if (!tGus.gameOver) {
                int before = tGus.decisions;
                // R15 live-friends: Gus drops while the game waits for him, so Gil's table shows the reconnect countdown...
                tGus.stall = true;
                boolean open = true;
                try { waitFor(() -> { JsonObject g = hostSeat(on, "Gus"); return g != null && g.has("deciding") || tGus.gameOver; }, 60000, "a decision open for Gus"); }
                catch (AssertionError e) { open = false; }
                rejoin(tGus, gusUrl, s1.get("token").getAsString(), "Gus");
                check(tGus.lastWelcome.has("rejoined") && tGus.lastWelcome.has("state"), "Gus's rejoin: welcome + rejoined + state");
                // ...which the rejoin replaces (it used to stay at "to reconnect (0:00)" until Gus answered)
                if (open && !tGus.gameOver) check(tGil.sawDisconnected, "Gil's table was shown the reconnect countdown while Gus was away");
                noStaleReconnect(tGil, tGus);
                System.out.println("  while Gus was away Gil saw the countdown: " + tGil.sawDisconnected + "; after the rejoin: " + tGil.lastWaiting);
                tGus.stall = false;
                tGus.ws.send("{\"type\":\"resend\"}");   // the stalled table dropped the re-sent decision: ask again
                waitFor(() -> tGus.decisions > before + 2 || tGus.gameOver, 120000, "Gus plays on after the rejoin");
            }
            // Gil (relay) drops and comes back
            if (!tGil.gameOver) {
                int before = tGil.decisions;
                rejoin(tGil, gilUrl, s2.get("token").getAsString(), "Gil (relay)");
                check(tGil.lastWelcome.has("rejoined"), "Gil's rejoin through the relay: rejoined");
                noStaleReconnect(tGus, tGil);
                waitFor(() -> tGil.decisions > before + 2 || tGil.gameOver, 120000, "Gil plays on after the rejoin");
            }
            check(tGus.leak == null && tGil.leak == null, "no friend ever saw another seat's hand or view: " + tGus.leak + " / " + tGil.leak);
            check(tGus.waitingFor + tGil.waitingFor > 0, "friends were told whose decision the game waits for (" + tGus.waitingFor + ", " + tGil.waitingFor + ")");
            check(tGil.chats > 0, "chat from a table reaches the other friend's table");
            check(app.status().get("players").toString().contains("\"friend\":true"), "the host's status lists the friends' seats");
            System.out.println("  friends: Gus " + tGus.decisions + " decisions, Gil " + tGil.decisions + ", host " + hostPolicy.received().size()
                    + " messages, waitingFor " + tGus.waitingFor + "/" + tGil.waitingFor);
            // R15 live-friends (M4): Gil stays connected but stops answering. The host sees how long the game has waited for
            // him, removes him mid-game: his table is told why, his lobby too, his token can't come back, his seat concedes
            // and the game goes on.
            if (!tGil.gameOver && !tGus.gameOver) {
                tGil.stall = true;
                waitFor(() -> { JsonObject g = hostSeat(on, gilName); return g == null || g.has("deciding") && g.get("deciding").getAsInt() >= 1 || tGil.gameOver; },
                        120000, "the host sees how long the game waits for Gil");
                JsonObject gseat = hostSeat(on, gilName);
                if (!tGil.gameOver && gseat != null) {
                    int gusBefore = tGus.decisions;
                    JsonObject k = on.kick(ScriptPolicy.str(gseat, "id"));
                    check(k.get("ok").getAsBoolean() && hostSeat(on, gilName) == null, "the host removed Gil mid-game: " + k);
                    waitFor(() -> tGil.ended, 10000, () -> "Gil's table was told it was removed (close " + tGil.ws.closeCode + ")");
                    check(tGil.endedReason == null || tGil.endedReason.contains("removed"), "Gil's table says the host removed him: " + tGil.endedReason);
                    JsonObject kicked = gil.nextOfType("kicked", 5000);
                    check(kicked != null && ScriptPolicy.str(kicked, "text").contains("conceded"), "Gil's lobby page is told his seat conceded: " + kicked);
                    Ws back = Ws.open(gilUrl);
                    back.send("{\"type\":\"join\",\"token\":\"" + s2.get("token").getAsString() + "\"}");
                    check(back.nextOfType("error", 5000) != null && back.nextOfType("welcome", 1000) == null, "Gil's token can't rejoin the game");
                    waitFor(() -> tGus.decisions > gusBefore || tGus.gameOver, 120000, "the game goes on without Gil (his seat conceded)");
                    System.out.println("  Gil was removed mid-game; Gus played on (" + gusBefore + " -> " + tGus.decisions + " decisions)");
                }
            }
            app.stop("The host ended the game.");
            waitFor(() -> tGus.ended && tGil.ended, 15000, "both friends' tables were told the game ended");
            check(tGus.ws.waitClosed(5000) && tGus.ws.closeCode == 4001 && tGil.ws.waitClosed(5000) && tGil.ws.closeCode == 4001,
                    "the game's end closes friends' tables with 4001 (" + tGus.ws.closeCode + ", " + tGil.ws.closeCode + ")");
            on.stopHosting("test over");
            check(Ws.tryOpen(lanBase + "/r/" + code) == null, "hosting off: the friends' port is closed");
        } finally {
            on.stopHosting("test over");
            app.stop("test over");
            relay.destroy();
            relay.waitFor(5, TimeUnit.SECONDS);
        }
    }

    static String all(ScriptPolicy p) {
        StringBuilder sb = new StringBuilder();
        synchronized (p.received()) { for (JsonObject m : p.received()) sb.append(m).append('\n'); }
        return sb.toString();
    }

    /** A card of the player's zone that is face down and shows the real name to this seat. */
    static boolean faceDownNamed(JsonObject m, String player, String zone, String name) {
        JsonObject p = m.has("state") ? LiveTests.playerIn(m, player) : null;
        if (p == null || !p.has(zone)) return false;
        for (var e : p.getAsJsonArray(zone)) {
            JsonObject c = e.getAsJsonObject();
            if (c.has("faceDown") && name.equals(ScriptPolicy.str(c, "name"))) return true;
        }
        return false;
    }

    static boolean hasFaceDown(JsonObject m, String player, String zone) {
        JsonObject p = m.has("state") ? LiveTests.playerIn(m, player) : null;
        if (p == null || !p.has(zone)) return false;
        for (var e : p.getAsJsonArray(zone)) if (e.getAsJsonObject().has("faceDown")) return true;
        return false;
    }
}
