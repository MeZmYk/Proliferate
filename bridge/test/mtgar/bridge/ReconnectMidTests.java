// Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import com.google.gson.*;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.net.http.WebSocket;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * Your own page loses its connection in the middle of a game with a friend. The next try gets stuck on the way, a later one has the
 * seat again, the open question is answered, and then the stuck try wakes up. The game has to go on.
 * The page here recovers as the real one does (table.js): it asks again after 10 quiet seconds, and takes a new connection after 45.
 *   reconnectStuckTry  N times (-Dreconnect.times, 12), each up to -Dreconnect.waitSec (180) seconds after the answer, with the time
 *                      of each question of both players. "Goes on" = eight more questions for you after the stuck try woke up, or the game is over.
 *   friendOverLimit    an answer of the friend over the host's message limit, in 6 games: the game waits; asked again, it goes on
 * Alone: java -cp ... mtgar.bridge.ReconnectMidTests <bridge folder>
 */
public class ReconnectMidTests {
    static final String[][] TESTS = {{"reconnectStuckTry", "named"}, {"friendOverLimit", "named"}};
    static final int TIMES = Integer.getInteger("reconnect.times", 12), WAIT = Integer.getInteger("reconnect.waitSec", 180);
    static long t0; static String at() { return String.format(Locale.ROOT, "%.1f", (System.currentTimeMillis() - t0) / 1000.0); }
    static String s(JsonObject m, String k) { return m.has(k) && m.get(k).isJsonPrimitive() ? m.get(k).getAsString() : ""; }
    static boolean until(java.util.function.BooleanSupplier b, long ms) throws InterruptedException { long e = System.currentTimeMillis() + ms; while (System.currentTimeMillis() < e) { if (b.getAsBoolean()) return true; Thread.sleep(10); } return b.getAsBoolean(); }

    /** The friend's connection at the host: strikes = its messages dropped by the limit. */
    static OnlineHost.Session friendAt(OnlineHost on) throws Exception {
        var f = OnlineHost.class.getDeclaredField("room"); f.setAccessible(true); OnlineHost.Session last = null;
        OnlineHost.Room r = (OnlineHost.Room) f.get(on); if (r == null) return null;
        synchronized (r.sessions) { for (OnlineHost.Session x : r.sessions) if ("game".equals(x.kind)) last = x; } return last;
    }

    static void run(String name) throws Exception {
        if (name.equals("friendOverLimit")) {
            int ok = 0; for (int i = 1; i <= 6; i++) { String r = one("limit", i); System.out.println("  limit " + i + ": " + r); System.out.flush(); if (r.startsWith("ok")) ok++; }
            System.out.println("  RESULT friendOverLimit: " + ok + " of 6 waited, and went on when asked again"); if (ok < 6) throw new AssertionError(ok + " of 6"); return;
        }
        int stuck = 0, slow = 0, untested = 0; probe(); beat();
        for (int i = 1; i <= TIMES; i++) for (String when : new String[] {"answered", "open"}) {
            String r; try { r = one(when, i); } catch (Exception e) { r = "UNTESTED " + e; }
            if (r.startsWith("STUCK")) stuck++; else if (r.startsWith("SLOW")) slow++; else if (r.startsWith("UNTESTED")) untested++;
            System.out.println("  " + when + " " + i + ": " + r); System.out.flush();
        }
        probing = false;
        System.out.println("  RESULT " + 2 * TIMES + " times: " + stuck + " stuck, " + slow + " went on after more than 30 s, " + untested + " not tested; plain connections beside it: " + probes + ", " + late + " took over 1 s or failed" + lateAt + "; one that stays open: " + beats + " times there and back, " + lateBeats + " took over 1 s" + beatsAt);
        if (stuck > 0) throw new AssertionError(stuck + " of " + 2 * TIMES + " games did not go on within " + WAIT + " s");
        if (untested * 2 > TIMES) throw new AssertionError("too few games got as far as the lost connection: " + untested + " did not");
    }

    /** A plain connection to this computer every 200 ms, without the app: is it the machine that gets stuck? */
    static volatile boolean probing = true; static volatile int probes = 0, late = 0; static final StringBuffer lateAt = new StringBuffer();
    static void probe() throws IOException {
        ServerSocket ss = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        Line.go(() -> { while (probing) try (Socket a = ss.accept()) { a.getOutputStream().write(1); } catch (IOException e) { } });
        Line.go(() -> { while (probing) { long t = System.currentTimeMillis(); boolean ok = false; try (Socket c = new Socket()) { c.connect(ss.getLocalSocketAddress(), 20000); c.setSoTimeout(20000); ok = c.getInputStream().read() == 1; } catch (IOException e) { }
            long d = System.currentTimeMillis() - t; probes++; if (!ok || d > 1000) { late++; lateAt.append(" [" + java.time.LocalTime.now().withNano(0) + " " + d + " ms" + (ok ? "" : " failed") + "]"); } try { Thread.sleep(200); } catch (InterruptedException e) { return; } } });
    }

    static volatile int beats = 0, lateBeats = 0; static final StringBuffer beatsAt = new StringBuffer();
    static void beat() throws IOException {
        ServerSocket ss = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        Line.go(() -> { while (probing) try { Socket a = ss.accept(); a.setTcpNoDelay(true); Line.go(() -> { try { int b; while ((b = a.getInputStream().read()) >= 0) a.getOutputStream().write(b); } catch (IOException e) { } }); } catch (IOException e) { } });
        Line.go(() -> { while (probing) try (Socket c = new Socket("127.0.0.1", ss.getLocalPort())) { c.setTcpNoDelay(true); while (probing) { long t = System.currentTimeMillis(); c.getOutputStream().write(1); if (c.getInputStream().read() < 0) break; long d = System.currentTimeMillis() - t; beats++; if (d > 1000) { lateBeats++; beatsAt.append(" [" + java.time.LocalTime.now().withNano(0) + " " + d + " ms]"); } Thread.sleep(200); } } catch (IOException e) { lateBeats++; beatsAt.append(" [" + java.time.LocalTime.now().withNano(0) + " " + e.getMessage() + "]"); } catch (InterruptedException e) { return; } });
    }

    static String one(String when, int round) throws Exception {
        t0 = System.currentTimeMillis(); String clock = java.time.LocalTime.now().withNano(0).toString();
        Path tmp = Files.createTempDirectory("reconnect-mid"); Files.createDirectories(tmp.resolve("my-decks"));
        int ws = OnlineTests.freePort(), lan = OnlineTests.freePort();
        AppServer app = new AppServer(tmp.resolve("my-decks").toFile(), LiveTests.bridge.resolve("web"), ws); app.prefs = null; app.value.setRecords(tmp.resolve("rec.json"));
        app.configureOnline(lan, "127.0.0.1", ""); OnlineHost on = app.online(); Line line = null; Page p = null; OnlineTests.Table g = null;
        try {
            String code = s(on.host(OnlineTests.obj("{'name':'Hana','format':'commander','deck':{'random':true},'seats':[{'kind':'friend'}],'lan':true,'online':false}")), "code"), url = "ws://127.0.0.1:" + lan + "/r/" + code;
            OnlineTests.Ws lobby = OnlineTests.Ws.open(url); lobby.send(OnlineTests.obj("{'type':'hello','room':'" + code + "','name':'Gus','v':1,'app':'1.2.3'}")); lobby.nextOfType("lobby", 20000);
            lobby.send(OnlineTests.obj("{'type':'deck','random':true}")); lobby.nextOfType("deckOk", 30000); lobby.send(OnlineTests.obj("{'type':'ready','ready':true}")); Thread.sleep(500);
            JsonObject st = on.start(new JsonObject()), s1 = lobby.nextOfType("start", 20000); if (s1 == null) return "UNTESTED did not start " + st;
            line = new Line(URI.create(s(st, "ws")).getPort()); g = new OnlineTests.Table("Gus", 11 + round); g.ws = OnlineTests.Ws.open(url); g.run(); g.ws.send("{\"type\":\"join\",\"token\":\"" + s(s1, "token") + "\"}");
            p = new Page("Hana", "ws://127.0.0.1:" + line.ss.getLocalPort() + "/", null, UUID.randomUUID().toString(), 7 + round, 1500); final Page q = p; final OnlineTests.Table f = g; q.watchdog(); q.ev.execute(q::connect);
            if (!until(() -> q.decisions >= 3, 60000)) return "UNTESTED never asked three times " + q.log;
            if (when.equals("limit")) {
                if (!until(() -> f.decisions >= 2, 60000)) return "UNTESTED the friend was never asked twice";
                OnlineHost.Session x = friendAt(on); int before = x.strikes; synchronized (x.gameMessages) { x.gameMessages.tokens = -30; x.gameMessages.last = System.nanoTime(); }
                if (!until(() -> x.strikes > before, 60000)) return "UNTESTED no answer came in the half second without budget";
                Thread.sleep(500); int a = f.decisions; Thread.sleep(12000); if (f.decisions != a || q.over) return "WENT ON by itself: " + (f.decisions - a) + " more questions" + (q.over ? ", game over" : "");
                long t = System.currentTimeMillis(); f.ws.send("{\"type\":\"resend\"}"); boolean again = until(() -> f.decisions > a, 20000); long ms = System.currentTimeMillis() - t;
                boolean more = again && until(() -> f.decisions >= a + 5 || q.over || f.gameOver, 60000);
                return (more ? "ok" : "STUCK") + ": " + (x.strikes - before) + " dropped, nothing for 12 s, asked again: " + (again ? "the question came after " + ms + " ms, then " + (f.decisions - a) + " questions" : "no question") + (q.over ? ", game over" : "");
            }
            q.stall = true; if (!until(() -> q.open != null, 60000)) return "UNTESTED no open question " + (q.over ? "(game over) " : "") + q.log;
            final OnlineHost.Session fs = friendAt(on); int c0 = q.welcomes; line.holdNext = 1; for (var c : line.conns) c.cut();
            if (!until(() -> q.welcomes > c0, 120000)) return "STUCK never seated again " + q.log;
            if (!until(() -> q.open != null, 60000)) return "STUCK seated again, but not asked again " + q.log;
            Thread.sleep(400); int d0 = q.asked.size(); if (line.held.isEmpty()) return "UNTESTED nothing got stuck " + q.log;
            final Line ln = line; Runnable wake = () -> { q.log("-- the stuck try wakes up"); for (var c : ln.held) c.let(-1); };
            List<String> friend = Collections.synchronizedList(new ArrayList<>()); final boolean[] end = new boolean[1];
            Line.go(() -> { int last = f.decisions, w = f.waitingFor; while (!end[0]) { if (f.decisions != last) { last = f.decisions; friend.add(at() + " q" + last); } if (f.waitingFor != w) { w = f.waitingFor; friend.add(at() + " waits"); } if (f.ws.closeCode >= 0 && (friend.isEmpty() || !friend.get(friend.size() - 1).contains("CLOSED"))) friend.add(at() + " CLOSED " + f.ws.closeCode); try { Thread.sleep(20); } catch (InterruptedException e) { return; } } });
            // the friend's page asks again after 10 quiet seconds too: the host drops answers over its limit (300 at once, 60 a second)
            final int[] asks = new int[1];
            Line.go(() -> { int last = -1; long since = System.currentTimeMillis(); while (!end[0]) { int n = f.decisions + f.waitingFor; long t = System.currentTimeMillis(); if (n != last) { last = n; since = t; } else if (t - since >= 10000) { since = t; asks[0]++; friend.add(at() + " quiet for 10 s, asks again"); try { f.ws.send("{\"type\":\"resend\"}"); } catch (RuntimeException e) { friend.add(at() + " " + e); } } try { Thread.sleep(200); } catch (InterruptedException e) { return; } } });
            long a0 = System.currentTimeMillis();
            if (when.equals("open")) { wake.run(); Thread.sleep(1500); q.log("-- answers"); a0 = System.currentTimeMillis(); q.go(); } else { q.log("-- answers"); q.go(); Thread.sleep(new int[] {0, 20, 60, 150, 350, 700}[round % 6]); if (q.over) return "UNTESTED over before the stuck try woke up"; wake.run(); }
            final int d1 = when.equals("open") ? d0 : q.asked.size();   // counted from the wake-up: what came before it proves nothing
            boolean on2 = until(() -> q.asked.size() >= d1 + 8 || q.over, WAIT * 1000L); long took = System.currentTimeMillis() - a0; end[0] = true;
            String all = " after " + took + " ms, " + (q.asked.size() - d1) + " more questions" + (q.over ? ", game over" : "") + (fs != null && fs.strikes > 0 ? ", messages of the friend dropped by the limit: " + fs.strikes : "") + (asks[0] > 0 ? ", the friend asked again " + asks[0] + " times" : "") + (q.resends > 0 ? ", asked again " + q.resends + " times" : "") + (q.renewed > 0 ? ", new connection " + q.renewed + " times" : "") + (q.replaced ? ", \"open in another window\"" : "") + (q.error.isEmpty() ? "" : ", error " + q.error) + ", began " + clock + "\n      you: " + q.log + "\n      friend since your answer: " + friend;
            if (!on2) { StringBuilder b = new StringBuilder(); Thread.getAllStackTraces().forEach((t, tr) -> { if (tr.length > 0 && (t.getName().toLowerCase(Locale.ROOT).contains("game") || Arrays.stream(tr).anyMatch(x -> x.getClassName().startsWith("mtgar.bridge.Decider")))) { b.append("\n      thread ").append(t.getName()); for (int i = 0; i < Math.min(tr.length, 14); i++) b.append("\n        at ").append(tr[i]); } }); return "STUCK" + all + b; }
            return (took > 30000 ? "SLOW" : "ok") + all;
        } finally { if (g != null) g.ended = true; if (p != null) { p.ended = true; p.ev.shutdownNow(); } on.stopHosting("test over"); app.stop("test over"); if (line != null) { line.ss.close(); for (var c : line.conns) c.cut(); } }
    }

    public static void main(String[] a) throws Exception { System.setProperty("proliferate.online", "on"); LiveTests.bridge = Path.of(a[0]); LiveGame.initForge(); int rc = 0; try { run("reconnectStuckTry"); System.out.println("PASS reconnectStuckTry"); } catch (Throwable e) { rc = 1; System.out.println("FAIL reconnectStuckTry: " + e); } System.out.flush(); Runtime.getRuntime().halt(rc); }

    static class Line { final ServerSocket ss; final int to; volatile int holdNext = 0, takenNext = 0; final List<Conn> conns = new CopyOnWriteArrayList<>(), held = new CopyOnWriteArrayList<>();
        class Dir { final Socket x, y; final Deque<byte[]> q = new ArrayDeque<>(); int pass; boolean free, end; Dir(Socket x, Socket y, int pass, boolean free) { this.x = x; this.y = y; this.pass = pass; this.free = free; }
            void pump() { byte[] buf = new byte[65536]; boolean shaken = false; try { InputStream i = x.getInputStream(); OutputStream o = y.getOutputStream(); int n; while ((n = i.read(buf)) >= 0) { byte[] c = Arrays.copyOf(buf, n); synchronized (this) { if (shaken && !free && pass <= 0) { q.add(c); continue; } if (shaken) pass--; o.write(c); o.flush(); } shaken = true; } } catch (IOException e) { } synchronized (this) { if (!free) { end = true; return; } } close(y); }
            synchronized void let(int n) { try { OutputStream o = y.getOutputStream(); while (!q.isEmpty() && n != 0) { o.write(q.poll()); o.flush(); if (n > 0) n--; } } catch (IOException e) { } if (n < 0) { free = true; if (end) close(y); } } }
        /** hold = nothing of the client gets through after the handshake; taken = its first message (the join) does, but no answer comes back */
        class Conn { final Socket a, b; final Dir up, down; Conn(Socket a) throws IOException { this.a = a; b = new Socket("127.0.0.1", to); a.setTcpNoDelay(true); b.setTcpNoDelay(true); boolean h, t; synchronized (Line.this) { h = holdNext > 0; if (h) holdNext--; t = !h && takenNext > 0; if (t) takenNext--; } up = new Dir(a, b, t ? 1 : 0, !h && !t); down = new Dir(b, a, 0, !t); if (h || t) held.add(this); go(up::pump); go(down::pump); }
            /** lets the first n messages of the client through (the join, then the page's goodbye); -1 = everything, and the line is normal from then on */
            void let(int n) { up.let(n); if (n < 0) down.let(-1); }
            void cut() { close(a); close(b); } }
        Line(int to) throws IOException { this.to = to; ss = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")); go(() -> { while (!ss.isClosed()) try { conns.add(new Conn(ss.accept())); } catch (IOException e) { } }); }
        static void go(Runnable r) { Thread t = new Thread(r, "line"); t.setDaemon(true); t.start(); } static void close(Socket s) { try { s.close(); } catch (IOException e) { } } }
    static class Page { final String name, url, key; volatile String token; final boolean remote; final RandomPolicy pol; final ScheduledExecutorService ev = Executors.newSingleThreadScheduledExecutor(r -> { Thread t = new Thread(r, "page"); t.setDaemon(true); return t; }); final long openMs, joinMs; WebSocket sock; int no = 0; ScheduledFuture<?> watch; int tries = 0, retry = 0; final List<Long> ghosts = new ArrayList<>(); boolean reconn = false;
        volatile boolean replaced, stall, over, ended; volatile int decisions, welcomes, ownGhosts; volatile JsonObject open; volatile long lastWelcome; final List<String> log = Collections.synchronizedList(new ArrayList<>()); final Map<Long,Integer> asked = new ConcurrentHashMap<>(), said = new ConcurrentHashMap<>(); volatile String error = "";
        Page(String name, String url, String token, long seed, long joinMs) { this(name, url, token, null, seed, joinMs); } Page(String name, String url, String token, String key, long seed, long joinMs) { this.key = key; remote = key == null; this.name = name; this.url = url; this.token = token; pol = new RandomPolicy(seed); this.joinMs = joinMs; openMs = remote ? 15000 : 8000; }
        void log(String s) { log.add(at() + " " + s); }
        volatile long lastMsg = System.currentTimeMillis(), lastAns = 0, lastResend = 0; volatile int resends = 0, renewed = 0; boolean watching = false;
        void watchdog() { if (watching) return; watching = true; ev.scheduleWithFixedDelay(() -> { long n = System.currentTimeMillis(); if (stall || open != null || over || ended || replaced || sock == null || welcomes == 0) return; long quiet = n - lastMsg;
            if (quiet > 45000 && lastResend > lastMsg) { renewed++; log("nothing for 45 s, takes a new connection"); lastMsg = n - 20000; connect(); } else if (quiet >= 10000 && n - lastAns >= 10000 && n - lastResend >= 10000) { resends++; lastResend = n; log("quiet for 10 s, asks again"); raw(sock, "{\"type\":\"resend\"}"); } }, 2000, 2000, TimeUnit.MILLISECONDS); }
        boolean ownGhost() { long n = System.currentTimeMillis(); ghosts.removeIf(t -> n - t >= 180000); if (!remote || ghosts.isEmpty()) return false; ghosts.remove(0); ownGhosts++; return true; }
        void connect() { if (replaced || ended) return; WebSocket old = sock; sock = null; final int my = ++no; if (old != null) bye(old); if (watch != null) watch.cancel(false); final WebSocket[] me = new WebSocket[1]; StringBuilder part = new StringBuilder(); final boolean[] gone = new boolean[1];
            watch = ev.schedule(() -> { if (my == no && me[0] == null) { tries++; log("try " + my + " never opened, given up"); gone[0] = true; no++; closed(0); } }, pause(openMs), TimeUnit.MILLISECONDS);
            HttpClient.newHttpClient().newWebSocketBuilder().buildAsync(URI.create(url), new WebSocket.Listener() {
                public CompletionStage<?> onText(WebSocket w, CharSequence d, boolean last) { part.append(d); if (last) { String t = part.toString(); part.setLength(0); ev.execute(() -> { if (my == no) message(w, t); }); } w.request(1); return null; }
                public CompletionStage<?> onClose(WebSocket w, int c, String r) { ev.execute(() -> { if (my == no) closed(c); }); return null; } public void onError(WebSocket w, Throwable e) { ev.execute(() -> { if (my == no) closed(1006); }); } })
              .whenComplete((w, e) -> ev.execute(() -> { if (my != no) { if (w != null) bye(w); return; } if (e != null) { closed(1006); return; } me[0] = w; sock = w; raw(w, token != null ? "{\"type\":\"join\",\"token\":\"" + token + "\"}" : "{\"type\":\"join\",\"key\":\"" + key + "\"}"); log("try " + my + " open, join sent");
                  if (watch != null) watch.cancel(false); watch = ev.schedule(() -> { if (my == no) { tries++; ghosts.add(System.currentTimeMillis()); log("try " + my + " silent, given up (ghost)"); no++; sock = null; bye(w); closed(0); } }, pause(joinMs), TimeUnit.MILLISECONDS); })); }
        long pause(long ms) { return Math.min(30000, ms * (1L << Math.max(0, tries - 2))); }
        CompletableFuture<?> chain = CompletableFuture.completedFuture(null); void raw(WebSocket w, String t) { chain = chain.thenCompose(v -> w.sendText(t, true)).exceptionally(x -> null); } void bye(WebSocket w) { chain = chain.thenCompose(v -> w.sendClose(1000, "")).exceptionally(x -> null); }
        void closed(int code) { if (watch != null) watch.cancel(false); if (code == 4000 && !ownGhost()) { replaced = true; log("closed 4000: \"open in another window\""); return; } if (code == 4001) { ended = true; return; } if (ended) return; log("closed " + code + ", tries again"); long d = welcomes == 0 ? 350 : Math.min(15000, 1000L << retry); if (welcomes > 0) retry = Math.min(retry + 1, 6); if (reconn) return; reconn = true; ev.schedule(() -> { reconn = false; connect(); }, d, TimeUnit.MILLISECONDS); }
        void message(WebSocket w, String t) { lastMsg = System.currentTimeMillis(); if (watch != null) watch.cancel(false); tries = 0; JsonObject m = JsonParser.parseString(t).getAsJsonObject(); String ty = s(m, "type");
            if (ty.equals("replaced")) { if (ownGhost()) { log("replaced by my own ghost, takes the seat back"); connect(); } else { replaced = true; log("\"open in another window\""); } return; }
            if (ty.equals("welcome")) { welcomes++; if (m.has("token")) token = s(m, "token"); lastWelcome = System.currentTimeMillis(); log("welcome" + (m.has("rejoined") ? " (rejoined)" : "")); } if (ty.equals("error")) { error = s(m, "error"); log("error " + error); } if (ty.equals("ended")) ended = true; if (ty.equals("gameOver")) over = true;
            if (ty.equals("decision")) { long q = m.has("seq") ? m.get("seq").getAsLong() : -1; asked.merge(q, 1, Integer::sum); decisions++; log("q" + q); if (asked.get(q) > 1) log("question " + q + " again"); open = m; if (stall) return; } answer(m, ty); }
        void answer(JsonObject m, String ty) { JsonObject r = pol.onMessage(m); if (r == null || r.has("concede")) return; if (ty.equals("decision")) { said.merge(m.get("seq").getAsLong(), 1, Integer::sum); open = null; lastAns = System.currentTimeMillis(); } WebSocket w = sock; if (w != null) raw(w, r.toString()); }
        void go() { stall = false; ev.execute(() -> { JsonObject m = open; if (m != null) answer(m, "decision"); }); } }
}
