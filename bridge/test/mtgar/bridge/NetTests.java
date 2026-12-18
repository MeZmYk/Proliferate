// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.sun.net.httpserver.HttpServer;

/**
 * R21 android: the Net facade (java.net.http on the desktop, HttpURLConnection + Netty on Android) gives the same
 * answers from both implementations; IoCompat reads like readAllBytes / readNBytes / transferTo; BridgeController's
 * Android stack check finds the same frames as StackWalker. WebSockets through PortableNet are covered by running the
 * online tests with -Dproliferate.net=portable (docs/QA-R14/r21-android.md). Run: java bridge/Launcher.java test netFacade
 */
final class NetTests {
    private NetTests() {}

    static void check(boolean ok, String what) { LiveTests.check(ok, what); }

    static void facade() throws Exception {
        HttpServer srv = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 16);
        srv.createContext("/", ex -> {
            byte[] in = ex.getRequestBody().readAllBytes();
            String path = ex.getRequestURI().getPath();
            int code = path.equals("/missing") ? 404 : path.equals("/redirect") ? 302 : 200;
            if (code == 302) ex.getResponseHeaders().set("Location", "/hello");
            ex.getResponseHeaders().set("X-Test", "yes");
            byte[] out = (ex.getRequestMethod() + " " + path + " " + new String(in, StandardCharsets.UTF_8) + " ua="
                    + ex.getRequestHeaders().getFirst("User-Agent")).getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(code, out.length);
            ex.getResponseBody().write(out);
            ex.close();
        });
        srv.start();
        String base = "http://127.0.0.1:" + srv.getAddress().getPort();
        try {
            for (Net.Client c : List.of(new JdkNet(Duration.ofSeconds(5), true, false), new PortableNet(Duration.ofSeconds(5), true))) {
                String who = c.getClass().getSimpleName();
                Net.Response r = c.send(Net.Request.get(base + "/hello").header("User-Agent", "t1").timeout(Duration.ofSeconds(5)));
                check(r.statusCode() == 200, who + ": GET 200");
                check(r.header("x-test").orElse("").equals("yes"), who + ": header by any case");
                check(r.string().equals("GET /hello  ua=t1"), who + ": GET body");
                r = c.send(Net.Request.get(base + "/post").post("{\"a\":1}").header("Content-Type", "application/json"));
                check(r.statusCode() == 200 && r.string().startsWith("POST /post {\"a\":1} ua="), who + ": POST body sent");
                r = c.send(Net.Request.get(base + "/missing"));
                check(r.statusCode() == 404 && r.string().startsWith("GET /missing"), who + ": 404 keeps its body");
                r = c.send(Net.Request.get(base + "/redirect"));
                check(r.statusCode() == 200 && r.string().startsWith("GET /hello"), who + ": redirects followed when asked");
                check(new String(c.send(Net.Request.get(base + "/hello")).bytes(3), StandardCharsets.UTF_8).equals("GET"), who + ": bytes(max)");
            }
            Net.Response r = new PortableNet(Duration.ofSeconds(5), false).send(Net.Request.get(base + "/redirect"));
            check(r.statusCode() == 302, "PortableNet: no redirects when not asked");
            r.close();
            // nothing listens on a just-closed port: a ConnectException ("offline" in OptimizerOnline / OptimizerPrices)
            int dead;
            try (ServerSocket s = new ServerSocket(0)) { dead = s.getLocalPort(); }
            for (Net.Client c : List.of(new JdkNet(Duration.ofSeconds(2), true, false), new PortableNet(Duration.ofSeconds(2), true))) {
                try {
                    c.send(Net.Request.get("http://127.0.0.1:" + dead + "/"));
                    check(false, c.getClass().getSimpleName() + ": a dead port fails");
                } catch (java.net.ConnectException expected) {
                    check(true, "dead port: ConnectException");
                }
            }
            // a WebSocket to a plain HTTP page fails the future (no listener call), as with the JDK client
            List<String> calls = new CopyOnWriteArrayList<>();
            Net.WsListener l = new Net.WsListener() {
                @Override public void onText(Net.WebSocket w, String t) { calls.add("text"); }
                @Override public void onClose(Net.WebSocket w, int code, String reason) { calls.add("close"); }
                @Override public void onError(Net.WebSocket w, Throwable e) { calls.add("error"); }
            };
            for (Net.Client c : List.of(new JdkNet(Duration.ofSeconds(2), false, false), new PortableNet(Duration.ofSeconds(2), false))) {
                CountDownLatch failed = new CountDownLatch(1);
                c.webSocket(URI.create("ws://127.0.0.1:" + srv.getAddress().getPort() + "/"), Duration.ofSeconds(3), l)
                        .whenComplete((w, e) -> { if (e != null) failed.countDown(); });
                check(failed.await(5, TimeUnit.SECONDS), c.getClass().getSimpleName() + ": no WebSocket on a plain page");
            }
            Thread.sleep(200);
            check(calls.isEmpty(), "a WebSocket that never opened calls no listener: " + calls);
        } finally {
            srv.stop(0);
        }

        // IoCompat = readAllBytes / readNBytes / transferTo
        byte[] data = new byte[100_000];
        for (int i = 0; i < data.length; i++) data[i] = (byte) (i * 31);
        check(java.util.Arrays.equals(IoCompat.readAll(new ByteArrayInputStream(data)), data), "IoCompat.readAll");
        check(IoCompat.readUpTo(new ByteArrayInputStream(data), 5000).length == 5000, "IoCompat.readUpTo caps");
        check(IoCompat.readUpTo(new ByteArrayInputStream(new byte[7]), 5000).length == 7, "IoCompat.readUpTo short stream");
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        check(IoCompat.copy(new ByteArrayInputStream(data), o) == data.length && java.util.Arrays.equals(o.toByteArray(), data), "IoCompat.copy");

        // BridgeController.stackHas (Android) sees the caller's frames as StackWalker does
        check(probe(), "stackHas finds NetTests among the caller's frames");
        check(!BridgeController.stackHas("no.such.Class", 8), "stackHas: absent class");
    }

    private static boolean probe() {
        boolean walker = StackWalker.getInstance().walk(f -> f.limit(3).anyMatch(x -> x.getClassName().equals(NetTests.class.getName())));
        return walker && BridgeController.stackHas(NetTests.class.getName(), 3);
    }
}
