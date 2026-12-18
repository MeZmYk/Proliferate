// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * R22 p2p: "Games on your Wi-Fi" (docs/MULTIPLAYER.md "Finding games on your Wi-Fi"). While a room is open for the home
 * network, the host answers a small UDP question on the local network with its display name, room code and friends' port,
 * so a PC or a phone on the same Wi-Fi lists the game and joins with one tap. No outside service, nothing stored.
 *
 *  - Question (UDP to 239.255.77.81:PORT, the broadcast addresses and 255.255.255.255, TTL 1): QUERY_MAGIC padded to at
 *    least MIN_QUERY bytes (so an answer is never much bigger than the question).
 *  - Answer (unicast to the asker): ANSWER_MAGIC + "\n" + {"name","code","port","app","protocol","format","open","started"}
 *    (+ "address" when the friends' port listens on one address only). Nothing else: no deck, no other players' names.
 *  - Only while hosting: OnlineHost starts the Responder when the home-network listener opens and stops it when the room
 *    closes or "Home network" is switched off. Only the LAN: askers from other than private / link-local / loopback IPv4
 *    addresses get no answer; one answer per asking socket every 2 s, at most 120 answers a minute per address and 600
 *    in all.
 *  - Several Proliferates on one computer (tests, a PC hosting while another copy browses) share the port
 *    (SO_REUSEADDR); multicast and broadcast questions reach every one of them.
 *  - Android needs a Wi-Fi MulticastLock to receive multicast/broadcast: Platform.multicast(true/false) around a
 *    Responder's life and a browse (the app holds the lock only then).
 */
final class LanDiscovery {
    private LanDiscovery() {}

    /** The UDP port (all Proliferates use the same one; -Dproliferate.discoveryPort for tests). */
    static volatile int port = Integer.getInteger("proliferate.discoveryPort", 7781);
    static final String GROUP = "239.255.77.81";
    static final String QUERY_MAGIC = "proliferate-find/1", ANSWER_MAGIC = "proliferate-room/1";
    static final int MIN_QUERY = 64, MAX_PACKET = 1024;
    /** Answers a minute per asking address and in all (a browsing device asks every 3 s from each of its networks). */
    static final int PER_IP_MINUTE = 120, ALL_MINUTE = 600;

    /** The question as sent: the magic, a newline, padding to MIN_QUERY bytes. */
    static byte[] query() {
        StringBuilder sb = new StringBuilder(QUERY_MAGIC).append('\n');
        while (sb.length() < MIN_QUERY) sb.append(' ');
        return sb.toString().getBytes(StandardCharsets.US_ASCII);
    }

    /** True for a valid question: magic at the start and at least MIN_QUERY bytes. */
    static boolean isQuery(byte[] b, int len) {
        if (len < MIN_QUERY || len > MAX_PACKET) return false;
        byte[] m = QUERY_MAGIC.getBytes(StandardCharsets.US_ASCII);
        if (len < m.length) return false;
        for (int i = 0; i < m.length; i++) if (b[i] != m[i]) return false;
        return true;
    }

    /** Home network only: private (10/8, 172.16/12, 192.168/16), link-local (169.254/16) or loopback IPv4. */
    static boolean lanSource(InetAddress a) {
        return a instanceof Inet4Address && (a.isSiteLocalAddress() || a.isLinkLocalAddress() || a.isLoopbackAddress());
    }

    // ------------------------------------------------------------------ host side

    /**
     * Answers questions while it is open. announce() = the answer's JSON, or null = say nothing now (e.g. the room just
     * closed). close() stops it at once and frees the port.
     */
    static final class Responder {
        private final Supplier<JsonObject> announce;
        private final MulticastSocket sock;
        private final Thread thread;
        private volatile boolean open = true;
        private final Map<String, Deque<Long>> perIp = new ConcurrentHashMap<>();
        private final Deque<Long> all = new ArrayDeque<>();
        volatile int answered;

        Responder(Supplier<JsonObject> announce) throws IOException {
            if (!Release.onlineEnabled()) throw new IOException("online play is off in this build");   // 2026-12-17 public build
            this.announce = announce;
            MulticastSocket s = new MulticastSocket(null);
            try {
                s.setReuseAddress(true);
                s.bind(new InetSocketAddress(port));
                s.setSoTimeout(1000);
                int joined = 0;
                for (NetworkInterface ni : interfaces()) {
                    try {
                        s.joinGroup(new InetSocketAddress(InetAddress.getByName(GROUP), 0), ni);
                        joined++;
                    } catch (IOException | RuntimeException e) {
                        // that interface takes no multicast: broadcast still reaches us
                    }
                }
                if (joined == 0) {
                    try { s.joinGroup(new InetSocketAddress(InetAddress.getByName(GROUP), 0), null); } catch (IOException | RuntimeException e) { /* broadcast only */ }
                }
            } catch (IOException | RuntimeException e) {
                s.close();
                throw e;
            }
            sock = s;
            Platform.multicast(true);
            thread = new Thread(this::run, "lan-discovery");
            thread.setDaemon(true);
            thread.start();
        }

        private void run() {
            byte[] buf = new byte[MAX_PACKET + 1];
            try {
                while (open) {
                    DatagramPacket p = new DatagramPacket(buf, buf.length);
                    try {
                        sock.receive(p);
                    } catch (SocketTimeoutException e) {
                        continue;
                    }
                    if (!open || !isQuery(p.getData(), p.getLength()) || !lanSource(p.getAddress())) continue;
                    // one browse sends its question several ways (multicast, broadcasts): one answer per asking socket
                    if (!fresh(p.getAddress().getHostAddress() + ":" + p.getPort()) || !allow(p.getAddress().getHostAddress())) continue;
                    JsonObject a = announce.get();
                    if (a == null) continue;
                    byte[] out = (ANSWER_MAGIC + "\n" + a).getBytes(StandardCharsets.UTF_8);
                    if (out.length > MAX_PACKET) continue;
                    try {
                        sock.send(new DatagramPacket(out, out.length, p.getSocketAddress()));
                        answered++;
                    } catch (IOException e) {
                        // that asker is gone
                    }
                }
            } catch (IOException | RuntimeException e) {
                if (open) System.err.println("Online: Wi-Fi discovery stopped (" + e + ")");
            }
        }

        private final Map<String, Long> lastAsker = new ConcurrentHashMap<>();

        /** False when this asking socket (ip:port) got an answer in the last 2 s. */
        private boolean fresh(String asker) {
            long now = System.currentTimeMillis();
            if (lastAsker.size() > 2000) lastAsker.clear();
            Long t = lastAsker.get(asker);
            if (t != null && now - t < 2000) return false;
            lastAsker.put(asker, now);
            return true;
        }

        private boolean allow(String ip) {
            long now = System.currentTimeMillis();
            if (perIp.size() > 1000) perIp.clear();
            Deque<Long> d = perIp.computeIfAbsent(ip, k -> new ArrayDeque<>());
            synchronized (all) {
                while (!all.isEmpty() && now - all.peekFirst() > 60_000) all.removeFirst();
                while (!d.isEmpty() && now - d.peekFirst() > 60_000) d.removeFirst();
                if (d.size() >= PER_IP_MINUTE || all.size() >= ALL_MINUTE) return false;
                d.addLast(now);
                all.addLast(now);
                return true;
            }
        }

        boolean isOpen() { return open; }

        void close() {
            if (!open) return;
            open = false;
            sock.close();
            Platform.multicast(false);
        }
    }

    // ------------------------------------------------------------------ guest side

    /** The cached last browse (a page polling every few seconds from two tabs asks the network at most once a second). */
    private static List<JsonObject> lastFound = List.of();
    private static long lastAt;

    /**
     * Asks the local network for open rooms and collects the answers for waitMs. Each result: the answer's fields plus
     * "address" (who answered, unless the answer names its own), "invite" (address:port/CODE) and "link".
     */
    static synchronized List<JsonObject> browse(int waitMs) {
        if (!Release.onlineEnabled()) return List.of();   // 2026-12-17 public build: never asks the network
        long now = System.currentTimeMillis();
        if (now - lastAt < 1000) return lastFound;
        Map<String, JsonObject> found = new LinkedHashMap<>();
        List<DatagramSocket> socks = new ArrayList<>();
        Platform.multicast(true);
        try {
            byte[] q = query();
            InetAddress group = InetAddress.getByName(GROUP);
            for (NetworkInterface ni : interfaces()) {
                for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                    if (!(ia.getAddress() instanceof Inet4Address) || !lanSource(ia.getAddress())) continue;
                    try {
                        MulticastSocket s = new MulticastSocket(new InetSocketAddress(ia.getAddress(), 0));
                        socks.add(s);
                        s.setTimeToLive(1);
                        s.setBroadcast(true);
                        try { s.setNetworkInterface(ni); } catch (IOException | RuntimeException e) { /* the default route */ }
                        sendQuietly(s, q, group);
                        if (ia.getBroadcast() != null) sendQuietly(s, q, ia.getBroadcast());
                        sendQuietly(s, q, InetAddress.getByName("255.255.255.255"));
                    } catch (IOException | RuntimeException e) {
                        // that address can't send: the others may
                    }
                }
            }
            // this computer too (another Proliferate here, or no network at all)
            try {
                DatagramSocket s = new DatagramSocket(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
                socks.add(s);
                sendQuietly(s, q, InetAddress.getLoopbackAddress());
            } catch (IOException | RuntimeException e) {
                // no loopback
            }
            long end = System.currentTimeMillis() + Math.max(100, waitMs);
            List<Thread> readers = new ArrayList<>();
            for (DatagramSocket s : socks) {
                Thread t = new Thread(() -> collect(s, end, found), "lan-discovery-browse");
                t.setDaemon(true);
                t.start();
                readers.add(t);
            }
            for (Thread t : readers) {
                try { t.join(Math.max(200, waitMs + 500)); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
            }
        } catch (IOException | RuntimeException e) {
            // nothing found
        } finally {
            for (DatagramSocket s : socks) s.close();
            Platform.multicast(false);
        }
        List<JsonObject> out;
        synchronized (found) { out = new ArrayList<>(found.values()); }
        lastFound = out;
        lastAt = System.currentTimeMillis();
        return out;
    }

    private static void sendQuietly(DatagramSocket s, byte[] q, InetAddress to) {
        try {
            s.send(new DatagramPacket(q, q.length, to, port));
        } catch (IOException | RuntimeException e) {
            // not on this interface
        }
    }

    private static void collect(DatagramSocket s, long end, Map<String, JsonObject> found) {
        byte[] buf = new byte[MAX_PACKET + 1];
        while (true) {
            long left = end - System.currentTimeMillis();
            if (left <= 0) return;
            DatagramPacket p = new DatagramPacket(buf, buf.length);
            try {
                s.setSoTimeout((int) Math.max(1, left));
                s.receive(p);
            } catch (IOException e) {
                return;   // timeout or closed
            }
            JsonObject a = parseAnswer(p.getData(), p.getLength(), p.getAddress());
            if (a == null) continue;
            String key = a.get("code").getAsString() + "@" + a.get("port").getAsInt();
            synchronized (found) {
                JsonObject old = found.get(key);
                // the same room seen through several addresses: keep a network address over this computer's loopback
                if (old == null || (old.get("address").getAsString().startsWith("127.") && !a.get("address").getAsString().startsWith("127."))) found.put(key, a);
            }
        }
    }

    /** One answer -> the result object, or null when it is not a valid answer from the home network. */
    static JsonObject parseAnswer(byte[] b, int len, InetAddress from) {
        if (len > MAX_PACKET || !lanSource(from)) return null;
        String s = new String(b, 0, len, StandardCharsets.UTF_8);
        if (!s.startsWith(ANSWER_MAGIC + "\n")) return null;
        try {
            JsonElement e = JsonParser.parseString(s.substring(ANSWER_MAGIC.length() + 1));
            if (!e.isJsonObject()) return null;
            JsonObject in = e.getAsJsonObject();
            String code = str(in, "code").toUpperCase();
            int p = in.has("port") && in.get("port").isJsonPrimitive() ? in.get("port").getAsInt() : -1;
            if (!code.matches("[A-HJ-NP-Z2-9]{6}") || p < 1 || p > 65535) return null;
            String addr = from.getHostAddress();
            String named = str(in, "address");
            if (named.matches("\\d{1,3}(\\.\\d{1,3}){3}")) {
                InetAddress n = InetAddress.getByName(named);
                if (lanSource(n) && !n.isAnyLocalAddress()) addr = named;
            }
            JsonObject o = new JsonObject();
            o.addProperty("name", OnlineHost.cleanName(str(in, "name"), "Host"));
            o.addProperty("code", code);
            o.addProperty("port", p);
            o.addProperty("address", addr);
            o.addProperty("invite", addr + ":" + p + "/" + code);
            o.addProperty("link", "http://" + addr + ":" + p + "/r/" + code);
            o.addProperty("app", OnlineHost.cleanVersion(str(in, "app")));
            o.addProperty("protocol", in.has("protocol") && in.get("protocol").isJsonPrimitive() ? in.get("protocol").getAsInt() : 1);
            o.addProperty("format", "constructed".equals(str(in, "format")) ? "constructed" : "commander");
            o.addProperty("open", in.has("open") && in.get("open").isJsonPrimitive() ? Math.max(0, Math.min(5, in.get("open").getAsInt())) : 0);
            o.addProperty("started", in.has("started") && in.get("started").isJsonPrimitive() && in.get("started").getAsBoolean());
            return o;
        } catch (RuntimeException | IOException e) {
            return null;
        }
    }

    private static String str(JsonObject o, String k) {
        return o != null && o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : "";
    }

    /** Up, non-loopback interfaces with a home-network IPv4 address (mobile data left out, as for the invite). */
    static List<NetworkInterface> interfaces() {
        List<NetworkInterface> out = new ArrayList<>();
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                try {
                    if (!ni.isUp() || ni.isLoopback() || OnlineHost.isCellular(ni.getName())) continue;
                    for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                        if (a instanceof Inet4Address && lanSource(a)) { out.add(ni); break; }
                    }
                } catch (IOException | RuntimeException e) {
                    // skip that one
                }
            }
        } catch (IOException | RuntimeException e) {
            // none
        }
        return out;
    }
}
