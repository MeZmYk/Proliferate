// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * R22 p2p: "Games on your Wi-Fi" (LanDiscovery, docs/MULTIPLAYER.md). The host answers the LAN question only while a room
 * is open for the home network, with nothing but its display name, room code, port and seat counts; only the LAN gets
 * answers; the host leaves its own room out of its own list. Run: java bridge/Launcher.java test lanDiscovery.
 */
final class DiscoveryTests {
    private DiscoveryTests() {}

    static void check(boolean ok, String what) { LiveTests.check(ok, what); }

    static void lanDiscovery() throws Exception {
        int savedPort = LanDiscovery.port;
        try (DatagramSocket probe = new DatagramSocket(0)) { LanDiscovery.port = probe.getLocalPort(); }   // a free UDP port
        Path tmp = Files.createTempDirectory("proliferate-discovery-test");
        int wsPort = OnlineTests.freePort(), lan = OnlineTests.freePort();
        AppServer app = new AppServer(tmp.toFile(), LiveTests.bridge.resolve("web"), wsPort);
        app.prefs = null;
        app.configureOnline(lan, "127.0.0.1", "");
        OnlineHost on = app.online();
        byte[] q = LanDiscovery.query();
        try {
            // --- the question and who may ask
            check(q.length >= LanDiscovery.MIN_QUERY && LanDiscovery.isQuery(q, q.length), "the question is the magic padded to " + LanDiscovery.MIN_QUERY + " bytes");
            byte[] bare = (LanDiscovery.QUERY_MAGIC + "\n").getBytes(StandardCharsets.US_ASCII);
            check(!LanDiscovery.isQuery(bare, bare.length), "an unpadded question is not answered (no amplification)");
            byte[] junk = new byte[80];
            check(!LanDiscovery.isQuery(junk, junk.length), "junk is not a question");
            for (String ip : List.of("10.1.2.3", "192.168.1.20", "172.16.0.9", "172.31.255.1", "169.254.3.4", "127.0.0.1"))
                check(LanDiscovery.lanSource(InetAddress.getByName(ip)), ip + " is home network");
            for (String ip : List.of("8.8.8.8", "100.64.0.1", "100.101.102.103", "172.32.0.1", "1.1.1.1"))
                check(!LanDiscovery.lanSource(InetAddress.getByName(ip)), ip + " gets no answer (not the LAN)");

            // --- not hosting: silence
            check(ask(q) == null, "no room open: nobody answers");

            // --- hosting for the home network: an answer with only the public bits
            JsonObject h = on.host(OnlineTests.obj("{'name':'Hana','format':'commander','deck':{'random':true},'seats':[{'kind':'friend'},{'kind':'friend'},{'kind':'ai'}],'lan':true,'online':false}"));
            check(h.get("ok").getAsBoolean(), "hosting: " + h);
            String code = h.get("code").getAsString();
            check("on".equals(h.getAsJsonObject("lan").get("discovery").getAsString()), "the host view says discovery is on: " + h.getAsJsonObject("lan"));
            String raw = ask(q);
            check(raw != null && raw.startsWith(LanDiscovery.ANSWER_MAGIC + "\n"), "a room open for the home network answers: " + raw);
            check(raw.getBytes(StandardCharsets.UTF_8).length <= 4 * LanDiscovery.MIN_QUERY, "the answer is small (" + raw.length() + " bytes)");
            JsonObject a = JsonParser.parseString(raw.substring(raw.indexOf('\n') + 1)).getAsJsonObject();
            Set<String> keys = new TreeSet<>(a.keySet());
            check(keys.equals(new TreeSet<>(List.of("name", "code", "port", "address", "app", "protocol", "format", "open", "started"))),
                    "only name, code, port, address, app, protocol, format, open, started: " + keys);
            check("Hana".equals(a.get("name").getAsString()) && code.equals(a.get("code").getAsString()) && a.get("port").getAsInt() == lan
                    && "127.0.0.1".equals(a.get("address").getAsString()) && a.get("open").getAsInt() == 2 && !a.get("started").getAsBoolean()
                    && a.get("protocol").getAsInt() == OnlineHost.PROTOCOL, "the answer: " + a);
            check(!raw.contains("Random") && !raw.contains(on.hostView().getAsJsonArray("seats").get(0).getAsJsonObject().get("deck").getAsString()),
                    "no deck in the answer");
            // one answer per asking socket (a browse sends the question several ways)
            try (DatagramSocket s = new DatagramSocket(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0))) {
                s.send(new DatagramPacket(q, q.length, InetAddress.getLoopbackAddress(), LanDiscovery.port));
                s.send(new DatagramPacket(q, q.length, InetAddress.getLoopbackAddress(), LanDiscovery.port));
                check(receive(s, 1500) != null && receive(s, 700) == null, "the same asker gets one answer, not two");
            }
            check(ask(bare) == null && ask(junk) == null, "an unpadded question or junk gets no answer");

            // --- the guest side: browse finds it; the host's own list leaves its own room out
            Thread.sleep(1100);   // browse keeps its last result for 1 s
            List<JsonObject> found = LanDiscovery.browse(900);
            JsonObject mine = found.stream().filter(g -> code.equals(g.get("code").getAsString())).findFirst().orElse(null);
            check(mine != null && ("127.0.0.1:" + lan + "/" + code).equals(mine.get("invite").getAsString())
                    && ("http://127.0.0.1:" + lan + "/r/" + code).equals(mine.get("link").getAsString()), "browse finds the room with its invite: " + found);
            Thread.sleep(1100);
            JsonObject d = on.discover();
            boolean ownListed = false;
            for (var g : d.getAsJsonArray("games")) ownListed |= code.equals(g.getAsJsonObject().get("code").getAsString());
            check(d.get("ok").getAsBoolean() && !ownListed,
                    "GET /api/online/discover leaves the host's own room out: " + d);
            // answers from outside the LAN are not taken
            byte[] ans = raw.getBytes(StandardCharsets.UTF_8);
            check(LanDiscovery.parseAnswer(ans, ans.length, InetAddress.getByName("8.8.8.8")) == null
                    && LanDiscovery.parseAnswer(ans, ans.length, InetAddress.getByName("192.168.1.7")) != null, "answers only from the LAN count");

            // --- "Home network" off: silence (the room stays open)
            JsonObject off = on.host(OnlineTests.obj("{'name':'Hana','format':'commander','deck':{'random':true},'seats':[{'kind':'friend'},{'kind':'friend'},{'kind':'ai'}],'lan':false,'online':false}"));
            check(off.get("hosting").getAsBoolean() && code.equals(off.get("code").getAsString()) && "off".equals(off.getAsJsonObject("lan").get("discovery").getAsString()),
                    "home network off: same room, discovery off: " + off.getAsJsonObject("lan"));
            check(ask(q) == null, "home network off: nobody answers");
            JsonObject back = on.host(OnlineTests.obj("{'name':'Hana','format':'commander','deck':{'random':true},'seats':[{'kind':'friend'},{'kind':'ai'}],'lan':true,'online':false}"));
            String again = ask(q);
            check(back.get("ok").getAsBoolean() && again != null && again.contains("\"open\":1"), "back on: answers again, with the new seat count: " + again);

            // --- the room closes: silence, and the UDP port is free again
            on.stopHosting("test over");
            check(ask(q) == null, "room closed: nobody answers");
            try (DatagramSocket s = new DatagramSocket(null)) {
                s.bind(new InetSocketAddress(LanDiscovery.port));
                check(true, "the discovery port is free after the room closed");
            }
        } finally {
            on.stopHosting("test over");
            LanDiscovery.port = savedPort;
        }
    }

    /** One question from a fresh loopback socket; the answer text or null (nothing within 1.2 s). */
    static String ask(byte[] q) throws Exception {
        try (DatagramSocket s = new DatagramSocket(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0))) {
            s.send(new DatagramPacket(q, q.length, InetAddress.getLoopbackAddress(), LanDiscovery.port));
            return receive(s, 1200);
        }
    }

    static String receive(DatagramSocket s, int ms) throws Exception {
        byte[] buf = new byte[2048];
        DatagramPacket p = new DatagramPacket(buf, buf.length);
        s.setSoTimeout(ms);
        try {
            s.receive(p);
        } catch (SocketTimeoutException e) {
            return null;
        }
        return new String(p.getData(), 0, p.getLength(), StandardCharsets.UTF_8);
    }
}
