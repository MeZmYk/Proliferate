// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * R16 upnp: "Let friends join over the internet" (Upnp.java, OnlineHost, docs/MULTIPLAYER.md "Internet play without a
 * relay (UPnP)"). Everything runs against a mock router on loopback (MockIgd: UPnP SOAP on 8243, NAT-PMP on UDP 8244,
 * and, like a real router, it really forwards the TCP ports it maps, on 127.0.0.1:8245-8249). The gateway URL is injected,
 * so no multicast and nothing reaches the real router. Run: java bridge/Launcher.java test upnpRouter upnpListenerLimits
 * upnpEndToEnd. The mock also runs on its own for screenshots: java ... mtgar.bridge.UpnpTests --mock (GET /mock/set?...).
 */
final class UpnpTests {
    private UpnpTests() {}

    static final int FRIENDS = 8242, HTTP = 8243, PMP = 8244, GAME_WS = 8241;
    static final String DESC = "http://127.0.0.1:" + HTTP + "/desc.xml";

    static void check(boolean ok, String what) { LiveTests.check(ok, what); }

    // ------------------------------------------------------------------ the mock router

    static final class MockIgd {
        final HttpServer http;
        final DatagramSocket pmp;
        volatile String externalIp = "203.0.113.7", service = "urn:schemas-upnp-org:service:WANIPConnection:1";
        final Set<Integer> taken = ConcurrentHashMap.newKeySet();
        volatile boolean rejectLease, down, forward, doctypeAttack, conflictOwn;
        volatile int addError, delayMs;
        final List<String> actions = Collections.synchronizedList(new ArrayList<>());
        /** external port -> {client, internal port, lease} (ours plus "stale" ones a test puts in). */
        final Map<Integer, String[]> mappings = new ConcurrentHashMap<>();
        final Map<Integer, ServerSocket> forwards = new ConcurrentHashMap<>();
        volatile boolean stopped;

        MockIgd(int httpPort, int pmpPort) throws IOException {
            http = HttpServer.create(new InetSocketAddress("127.0.0.1", httpPort), 16);
            http.createContext("/", this::handle);
            http.setExecutor(java.util.concurrent.Executors.newFixedThreadPool(4, r -> { Thread t = new Thread(r, "mock-igd"); t.setDaemon(true); return t; }));
            http.start();
            pmp = new DatagramSocket(new InetSocketAddress("127.0.0.1", pmpPort));
            Thread t = new Thread(this::pmpLoop, "mock-natpmp");
            t.setDaemon(true);
            t.start();
        }

        void reset() {
            externalIp = "203.0.113.7"; service = "urn:schemas-upnp-org:service:WANIPConnection:1";
            taken.clear(); rejectLease = down = doctypeAttack = conflictOwn = false; addError = 0; delayMs = 0;
            actions.clear();
            for (Integer p : new ArrayList<>(mappings.keySet())) unmap(p);
        }

        void stop() {
            stopped = true;
            http.stop(0);
            pmp.close();
            for (Integer p : new ArrayList<>(forwards.keySet())) unmap(p);
        }

        int count(String action) { synchronized (actions) { return (int) actions.stream().filter(a -> a.startsWith(action)).count(); } }

        String description() {
            String doctype = doctypeAttack ? "<!DOCTYPE root [<!ENTITY x SYSTEM \"file:///C:/Windows/win.ini\">]>" : "";
            return "<?xml version=\"1.0\"?>" + doctype + "<root xmlns=\"urn:schemas-upnp-org:device-1-0\"><specVersion><major>1</major><minor>0</minor></specVersion>"
                    + "<device><deviceType>urn:schemas-upnp-org:device:InternetGatewayDevice:1</deviceType><friendlyName>Mock Router" + (doctypeAttack ? " &x;" : "") + "</friendlyName>"
                    + "<serviceList><service><serviceType>urn:schemas-upnp-org:service:Layer3Forwarding:1</serviceType><controlURL>/ctl/L3F</controlURL></service></serviceList>"
                    + "<deviceList><device><deviceType>urn:schemas-upnp-org:device:WANDevice:1</deviceType>"
                    + "<serviceList><service><serviceType>urn:schemas-upnp-org:service:WANCommonInterfaceConfig:1</serviceType><controlURL>/ctl/CmnIfCfg</controlURL></service></serviceList>"
                    + "<deviceList><device><deviceType>urn:schemas-upnp-org:device:WANConnectionDevice:1</deviceType>"
                    + "<serviceList><service><serviceType>" + service + "</serviceType><serviceId>urn:upnp-org:serviceId:WANIPConn1</serviceId>"
                    + "<controlURL>ctl/IPConn</controlURL><eventSubURL>/evt/IPConn</eventSubURL><SCPDURL>/WANIPCn.xml</SCPDURL></service></serviceList>"
                    + "</device></deviceList></device></deviceList></device></root>";
        }

        void handle(HttpExchange ex) throws IOException {
            try {
                String path = ex.getRequestURI().getPath();
                if (delayMs > 0) try { Thread.sleep(delayMs); } catch (InterruptedException ignored) { /* go on */ }
                if (path.equals("/mock/set")) { set(ex.getRequestURI().getQuery()); reply(ex, 200, "text/plain", "ok"); return; }
                if (path.equals("/mock/state")) { reply(ex, 200, "text/plain", "actions=" + actions + " mappings=" + mappings.keySet()); return; }
                if (path.equals("/mock/quit")) { reply(ex, 200, "text/plain", "bye"); new Thread(() -> { stop(); System.exit(0); }).start(); return; }
                if (down) { reply(ex, 404, "text/plain", "no"); return; }
                if (path.equals("/desc.xml")) { reply(ex, 200, "text/xml", description()); return; }
                if (!path.equals("/ctl/IPConn") || !ex.getRequestMethod().equals("POST")) { reply(ex, 404, "text/plain", "no"); return; }
                String soapAction = String.valueOf(ex.getRequestHeaders().getFirst("SOAPAction")).replace("\"", "");
                String svc = soapAction.contains("#") ? soapAction.substring(0, soapAction.indexOf('#')) : "";
                String action = soapAction.substring(soapAction.indexOf('#') + 1);
                String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                Map<String, String> a = new java.util.HashMap<>();
                Matcher m = Pattern.compile("<(New\\w+)>([^<]*)</\\1>").matcher(body);
                while (m.find()) a.put(m.group(1), m.group(2));
                if (!svc.equals(service) || !body.contains("xmlns:u=\"" + service + "\"")) { fault(ex, 401, "Invalid Action"); return; }
                switch (action) {
                    case "GetExternalIPAddress" -> { actions.add(action); ok(ex, action, "<NewExternalIPAddress>" + externalIp + "</NewExternalIPAddress>"); }
                    case "GetStatusInfo" -> { actions.add(action); ok(ex, action, "<NewConnectionStatus>Connected</NewConnectionStatus><NewLastConnectionError>ERROR_NONE</NewLastConnectionError><NewUptime>1000</NewUptime>"); }
                    case "GetSpecificPortMappingEntry" -> {
                        int p = Integer.parseInt(a.get("NewExternalPort"));
                        actions.add(action + " " + p);
                        String[] e = mappings.get(p);
                        if (e == null) { fault(ex, 714, "NoSuchEntryInArray"); return; }
                        ok(ex, action, "<NewInternalPort>" + e[1] + "</NewInternalPort><NewInternalClient>" + e[0] + "</NewInternalClient><NewEnabled>1</NewEnabled>"
                                + "<NewPortMappingDescription>x</NewPortMappingDescription><NewLeaseDuration>" + e[2] + "</NewLeaseDuration>");
                    }
                    case "AddPortMapping" -> {
                        int p = Integer.parseInt(a.get("NewExternalPort"));
                        String lease = a.get("NewLeaseDuration");
                        actions.add(action + " " + p + " lease " + lease + " to " + a.get("NewInternalClient") + ":" + a.get("NewInternalPort") + " " + a.get("NewProtocol")
                                + " '" + a.get("NewPortMappingDescription") + "'");
                        if (addError > 0) { fault(ex, addError, addError == 606 ? "Action not authorized" : "Action Failed"); return; }
                        if (rejectLease && !"0".equals(lease)) { fault(ex, 725, "OnlyPermanentLeasesSupported"); return; }
                        String[] cur = mappings.get(p);
                        boolean same = cur != null && cur[0].equals(a.get("NewInternalClient")) && cur[1].equals(a.get("NewInternalPort"));
                        // conflictOwn: routers that refuse even our own old mapping
                        if (taken.contains(p) || cur != null && (!same || conflictOwn)) { fault(ex, 718, "ConflictInMappingEntry"); return; }
                        mappings.put(p, new String[]{a.get("NewInternalClient"), a.get("NewInternalPort"), lease});
                        if (forward && cur == null) startForward(p, a.get("NewInternalClient"), Integer.parseInt(a.get("NewInternalPort")));
                        ok(ex, action, "");
                    }
                    case "DeletePortMapping" -> {
                        int p = Integer.parseInt(a.get("NewExternalPort"));
                        actions.add(action + " " + p);
                        if (mappings.get(p) == null) { fault(ex, 714, "NoSuchEntryInArray"); return; }
                        unmap(p);
                        ok(ex, action, "");
                    }
                    default -> fault(ex, 401, "Invalid Action");
                }
            } catch (RuntimeException e) {
                reply(ex, 500, "text/plain", e.toString());
            }
        }

        void set(String q) {
            if (q == null) return;
            for (String kv : q.split("&")) {
                String[] p = kv.split("=", 2);
                String v = p.length > 1 ? java.net.URLDecoder.decode(p[1], StandardCharsets.UTF_8) : "";
                switch (p[0]) {
                    case "reset" -> reset();
                    case "ext" -> externalIp = v;
                    case "taken" -> { taken.clear(); for (String t : v.split(",")) if (!t.isBlank()) taken.add(Integer.parseInt(t.trim())); }
                    case "lease" -> rejectLease = Boolean.parseBoolean(v);
                    case "error" -> addError = Integer.parseInt(v);
                    case "down" -> down = Boolean.parseBoolean(v);
                    case "delay" -> delayMs = Integer.parseInt(v);
                    case "forward" -> forward = Boolean.parseBoolean(v);
                    default -> { }
                }
            }
        }

        void unmap(int p) {
            mappings.remove(p);
            ServerSocket s = forwards.remove(p);
            if (s != null) try { s.close(); } catch (IOException ignored) { /* closed */ }
        }

        /** Like a router's port forward: 127.0.0.1:ext -> client:internal (existing connections stay, as with conntrack). */
        void startForward(int ext, String client, int internal) {
            try {
                ServerSocket ss = new ServerSocket();
                ss.bind(new InetSocketAddress("127.0.0.1", ext));
                forwards.put(ext, ss);
                Thread t = new Thread(() -> {
                    while (!ss.isClosed()) {
                        try {
                            Socket in = ss.accept();
                            Socket out = new Socket(client, internal);
                            pipe(in, out);
                            pipe(out, in);
                        } catch (IOException e) {
                            if (ss.isClosed()) return;
                        }
                    }
                }, "mock-forward-" + ext);
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                throw new IllegalStateException("mock router: can't forward " + ext + ": " + e);
            }
        }

        static void pipe(Socket from, Socket to) {
            Thread t = new Thread(() -> {
                try (InputStream i = from.getInputStream(); OutputStream o = to.getOutputStream()) {
                    i.transferTo(o);
                } catch (IOException ignored) {
                    // one side closed
                } finally {
                    try { to.shutdownOutput(); } catch (IOException ignored) { /* closed */ }
                    try { from.close(); to.close(); } catch (IOException ignored) { /* closed */ }
                }
            }, "mock-pipe");
            t.setDaemon(true);
            t.start();
        }

        void ok(HttpExchange ex, String action, String fields) throws IOException {
            reply(ex, 200, "text/xml; charset=\"utf-8\"", "<?xml version=\"1.0\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" "
                    + "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body><u:" + action + "Response xmlns:u=\"" + service + "\">" + fields
                    + "</u:" + action + "Response></s:Body></s:Envelope>");
        }

        void fault(HttpExchange ex, int code, String desc) throws IOException {
            reply(ex, 500, "text/xml; charset=\"utf-8\"", "<?xml version=\"1.0\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" "
                    + "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body><s:Fault><faultcode>s:Client</faultcode><faultstring>UPnPError</faultstring>"
                    + "<detail><UPnPError xmlns=\"urn:schemas-upnp-org:control-1-0\"><errorCode>" + code + "</errorCode><errorDescription>" + desc
                    + "</errorDescription></UPnPError></detail></s:Fault></s:Body></s:Envelope>");
        }

        static void reply(HttpExchange ex, int status, String type, String body) throws IOException {
            byte[] b = body.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", type);
            ex.sendResponseHeaders(status, b.length);
            try (OutputStream o = ex.getResponseBody()) { o.write(b); }
        }

        void pmpLoop() {
            byte[] buf = new byte[64];
            while (!stopped) {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                try { pmp.receive(p); } catch (IOException e) { return; }
                byte[] r;
                if (p.getLength() >= 2 && buf[0] == 0 && buf[1] == 0) {
                    actions.add("PMP-EXTERNAL");
                    r = new byte[12];
                    r[1] = (byte) 128;
                    String[] ip = externalIp.split("\\.");
                    for (int i = 0; i < 4; i++) r[8 + i] = (byte) Integer.parseInt(ip[i]);
                } else if (p.getLength() >= 12 && buf[0] == 0 && buf[1] == 2) {
                    int internal = ((buf[4] & 255) << 8) | (buf[5] & 255), sug = ((buf[6] & 255) << 8) | (buf[7] & 255);
                    long life = ((buf[8] & 255L) << 24) | ((buf[9] & 255) << 16) | ((buf[10] & 255) << 8) | (buf[11] & 255);
                    actions.add("PMP-MAP " + internal + " " + sug + " " + life);
                    int ext = sug == 0 ? 0 : taken.contains(sug) ? sug + 1 : sug;   // a NAT-PMP router picks another port itself
                    r = new byte[16];
                    r[1] = (byte) 130;
                    if (addError > 0) r[3] = 2;
                    r[8] = (byte) (internal >> 8); r[9] = (byte) internal;
                    r[10] = (byte) (ext >> 8); r[11] = (byte) ext;
                    r[12] = (byte) (life >>> 24); r[13] = (byte) (life >> 16); r[14] = (byte) (life >> 8); r[15] = (byte) life;
                    if (life == 0) mappings.remove(sug); else mappings.put(ext, new String[]{"pmp", String.valueOf(internal), String.valueOf(life)});
                } else {
                    continue;
                }
                try { pmp.send(new DatagramPacket(r, r.length, p.getSocketAddress())); } catch (IOException e) { return; }
            }
        }
    }

    /** The mock router on its own (screenshots): java -cp ... mtgar.bridge.UpnpTests --mock. Quit: GET /mock/quit. */
    public static void main(String[] args) throws Exception {
        MockIgd m = new MockIgd(HTTP, PMP);
        m.forward = false;
        System.out.println("mock router on http://127.0.0.1:" + HTTP + "/desc.xml (NAT-PMP udp " + PMP + ")");
        Thread.currentThread().join();
    }

    static Upnp client() {
        Upnp u = new Upnp();
        u.gatewayOverride = DESC;
        u.ssdpWaitMs = 0;
        u.natPmp = false;
        return u;
    }

    // ------------------------------------------------------------------ the router client against the mock

    /**
     * Success, port conflict -> another port, lease refused -> lease 0, our own stale mapping, carrier-grade and private
     * addresses (no mapping asked), router errors 606 / 501, WANIPConnection:2 and WANPPPConnection:1, cleanup (close and
     * closeAll = the shutdown hook), a hostile description (DOCTYPE/entity), SSDP answers pointing elsewhere, NAT-PMP, and
     * "no router" when nothing answers.
     */
    static void router() throws Exception {
        MockIgd m = new MockIgd(HTTP, PMP);
        try {
            // --- success
            Upnp u = client();
            Upnp.Result r = u.open(FRIENDS);
            check("ready".equals(r.outcome) && "203.0.113.7".equals(r.externalIp) && r.externalPort == FRIENDS, "success: " + r.outcome + " " + r.externalIp + ":" + r.externalPort + " " + r.detail);
            check(m.count("AddPortMapping " + FRIENDS + " lease 3600 to 127.0.0.1:" + FRIENDS + " TCP 'Proliferate friends'") == 1, "AddPortMapping with a 1-hour lease, TCP, to this PC: " + m.actions);
            check(r.mapping.lease == 3600 && r.mapping.renewal != null, "the lease is renewed while open");
            u.close(r.mapping);
            check(m.count("DeletePortMapping " + FRIENDS) == 1 && m.mappings.isEmpty(), "cleanup: DeletePortMapping on close: " + m.actions);
            u.close(r.mapping);
            check(m.count("DeletePortMapping") == 1, "closing twice deletes once");

            // --- port conflict -> alternate port
            m.reset();
            m.taken.add(FRIENDS);
            r = client().open(FRIENDS);
            check("ready".equals(r.outcome) && r.externalPort == FRIENDS + 1, "port taken: the next port is used: " + r.externalPort + " " + m.actions);
            m.taken.addAll(List.of(FRIENDS + 1, FRIENDS + 2, FRIENDS + 3, FRIENDS + 4));
            Upnp.Result r2 = client().open(FRIENDS);   // FRIENDS+1 is ours now from the last open; the random high port is left
            check("ready".equals(r2.outcome) && r2.externalPort >= 20000, "all near ports taken: a random high port: " + r2.externalPort);
            Upnp.closeAll();
            check(m.mappings.isEmpty(), "closeAll (the shutdown hook) removes every mapping: " + m.mappings.keySet());

            // --- lease refused -> lease 0
            m.reset();
            m.rejectLease = true;
            r = client().open(FRIENDS);
            check("ready".equals(r.outcome) && r.mapping.lease == 0 && r.mapping.renewal == null, "lease refused (725): permanent mapping instead: " + m.actions);
            check(m.count("AddPortMapping " + FRIENDS + " lease 0") == 1, "the retry asked lease 0");
            client().close(r.mapping);
            check(m.mappings.isEmpty(), "and the permanent one is deleted on close");

            // --- a stale mapping of ours (a crash) is replaced; somebody else's is never touched
            m.reset();
            m.mappings.put(FRIENDS, new String[]{"127.0.0.1", String.valueOf(FRIENDS), "0"});
            // FRIENDS is "ours" (same client and port): AddPortMapping succeeds as an update without a delete
            r = client().open(FRIENDS);
            check("ready".equals(r.outcome) && r.externalPort == FRIENDS && m.count("DeletePortMapping") == 0, "our own old mapping is simply renewed: " + m.actions);
            client().close(r.mapping);
            m.reset();
            m.conflictOwn = true;   // a router that answers 718 even for our own old mapping
            m.mappings.put(FRIENDS, new String[]{"127.0.0.1", String.valueOf(FRIENDS), "0"});
            r = client().open(FRIENDS);
            check("ready".equals(r.outcome) && r.externalPort == FRIENDS && m.count("GetSpecificPortMappingEntry " + FRIENDS) == 1 && m.count("DeletePortMapping " + FRIENDS) == 1,
                    "a router that refuses our own crash-left mapping: it is checked, deleted and made again: " + m.actions);
            client().close(r.mapping);
            m.reset();
            m.mappings.put(FRIENDS, new String[]{"192.168.1.77", "3000", "0"});
            r = client().open(FRIENDS);
            check("ready".equals(r.outcome) && r.externalPort == FRIENDS + 1 && m.mappings.get(FRIENDS)[0].equals("192.168.1.77") && m.count("DeletePortMapping") == 0,
                    "somebody else's mapping on the port is left alone (another port is used): " + m.actions);
            client().close(r.mapping);

            // --- shared addresses: no mapping asked
            m.reset();
            m.externalIp = "100.72.10.20";
            r = client().open(FRIENDS);
            check("shared".equals(r.outcome) && m.count("AddPortMapping") == 0, "carrier-grade NAT (100.64.0.0/10): shared, no mapping asked: " + r.outcome);
            m.externalIp = "192.168.0.10";
            r = client().open(FRIENDS);
            check("shared".equals(r.outcome) && m.count("AddPortMapping") == 0, "a private public address (router behind a router): shared: " + r.outcome);
            m.externalIp = "10.1.2.3";
            check("shared".equals(client().open(FRIENDS).outcome), "10.x: shared");
            m.externalIp = "172.20.0.1";
            check("shared".equals(client().open(FRIENDS).outcome), "172.16/12: shared");
            m.externalIp = "0.0.0.0";
            check("refused".equals(client().open(FRIENDS).outcome), "no public address (0.0.0.0): the router can't help");
            check(!Upnp.shared("100.63.255.1") && !Upnp.shared("100.128.0.1") && !Upnp.shared("172.32.0.1") && !Upnp.shared("8.8.8.8") && Upnp.shared("169.254.3.4"),
                    "address classes: only private / shared ranges count as shared");

            // --- router errors
            m.reset();
            m.addError = 606;
            r = client().open(FRIENDS);
            check("refused".equals(r.outcome) && m.count("AddPortMapping") == 1, "router error 606 (not authorized): refused, no retries: " + r.detail);
            m.addError = 501;
            check("refused".equals(client().open(FRIENDS).outcome), "router error 501 (action failed): refused");
            m.addError = 0;
            m.down = true;
            r = client().open(FRIENDS);
            check("noRouter".equals(r.outcome), "description unreachable and no NAT-PMP: no router: " + r.detail);
            m.down = false;

            // --- other services
            for (String svc : List.of("urn:schemas-upnp-org:service:WANIPConnection:2", "urn:schemas-upnp-org:service:WANPPPConnection:1")) {
                m.reset();
                m.service = svc;
                r = client().open(FRIENDS);
                check("ready".equals(r.outcome), svc + ": " + r.outcome + " " + r.detail);
                client().close(r.mapping);
                check(m.mappings.isEmpty(), svc + ": deleted");
            }

            // --- a hostile description: DOCTYPE with an external entity is refused (no file read, no crash)
            m.reset();
            m.doctypeAttack = true;
            r = client().open(FRIENDS);
            check("noRouter".equals(r.outcome) && m.count("AddPortMapping") == 0, "a description with a DOCTYPE/external entity is not read: " + r.outcome + " " + r.detail);
            m.doctypeAttack = false;

            // --- SSDP answers: only an http LOCATION on the device that answered, on the home network
            InetAddress lan = InetAddress.getByName("192.168.1.1");
            check("http://192.168.1.1:5000/rootDesc.xml".equals(Upnp.parseSsdpLocation("HTTP/1.1 200 OK\r\nCACHE-CONTROL: max-age=120\r\nlocation: http://192.168.1.1:5000/rootDesc.xml\r\nST: urn:x\r\n\r\n", lan)),
                    "SSDP: LOCATION of the answering router is used");
            check(Upnp.parseSsdpLocation("HTTP/1.1 200 OK\r\nLOCATION: http://192.168.1.50:5000/rootDesc.xml\r\n\r\n", lan) == null, "SSDP: a LOCATION on another machine is ignored");
            check(Upnp.parseSsdpLocation("HTTP/1.1 200 OK\r\nLOCATION: http://93.184.216.34/x.xml\r\n\r\n", InetAddress.getByName("93.184.216.34")) == null, "SSDP: a public address is ignored");
            check(Upnp.parseSsdpLocation("HTTP/1.1 200 OK\r\nLOCATION: file:///C:/x.xml\r\n\r\n", lan) == null, "SSDP: non-http LOCATION ignored");
            check(Upnp.parseSsdpLocation("NOTIFY * HTTP/1.1\r\nLOCATION: http://192.168.1.1/x\r\n\r\n", lan) == null, "SSDP: only search answers");

            // --- NAT-PMP when there is no UPnP router
            m.reset();
            Upnp p = new Upnp();
            p.gatewayOverride = null;
            p.ssdpWaitMs = 0;
            p.natPmpOverride = List.of(new InetSocketAddress("127.0.0.1", PMP));
            r = p.open(FRIENDS);
            check("ready".equals(r.outcome) && "NAT-PMP".equals(r.mapping.method) && r.externalPort == FRIENDS && r.mapping.lease == 3600,
                    "NAT-PMP: mapped " + r.outcome + " " + r.externalPort + " " + m.actions);
            p.close(r.mapping);
            check(m.count("PMP-MAP " + FRIENDS + " 0 0") == 1, "NAT-PMP: deleted with lifetime 0: " + m.actions);
            m.taken.add(FRIENDS);
            r = p.open(FRIENDS);
            check("ready".equals(r.outcome) && r.externalPort == FRIENDS + 1, "NAT-PMP: the router's own choice of port is used: " + r.externalPort);
            p.close(r.mapping);
            m.externalIp = "100.100.1.1";
            check("shared".equals(p.open(FRIENDS).outcome), "NAT-PMP: carrier-grade address: shared");
            m.externalIp = "203.0.113.7";
            m.addError = 2;
            check("refused".equals(p.open(FRIENDS).outcome), "NAT-PMP: not authorized: refused");
            p.natPmpOverride = List.of(new InetSocketAddress("127.0.0.1", 8249));   // nothing there
            long t0 = System.currentTimeMillis();
            r = p.open(FRIENDS);
            check("noRouter".equals(r.outcome) && System.currentTimeMillis() - t0 < 3000, "nobody answers: no router, in under 3 s (" + (System.currentTimeMillis() - t0) + " ms)");
            System.out.println("  mock router: " + m.actions.size() + " actions in the last case set");
        } finally {
            Upnp.closeAll();
            m.stop();
        }
    }

    // ------------------------------------------------------------------ the friends' listener, exposed

    /**
     * The friends' port as seen from the internet: idle and half-sent requests are cut (slowloris), an open socket that
     * never says hello is cut, the code-guess block and the limits are per address with no exception for non-LAN ones,
     * friends from outside are labelled "internet", and the per-address bookkeeping is swept.
     */
    static void listenerLimits() throws Exception {
        Path tmp = Files.createTempDirectory("proliferate-upnp-test");
        AppServer app = new AppServer(tmp.toFile(), LiveTests.bridge.resolve("web"), GAME_WS);
        app.prefs = null;
        app.configureOnline(FRIENDS, "127.0.0.1", "");
        OnlineHost on = app.online();
        int hs = OnlineHost.HANDSHAKE_SECONDS, fm = OnlineHost.FIRST_MESSAGE_SECONDS;
        OnlineHost.HANDSHAKE_SECONDS = 2;
        OnlineHost.FIRST_MESSAGE_SECONDS = 3;
        try {
            JsonObject h = on.host(OnlineTests.obj("{'name':'Hana','format':'commander','deck':{'random':true},'seats':[{'kind':'friend'}],'lan':true,'online':false}"));
            check(h.get("ok").getAsBoolean(), "hosting: " + h);
            String code = h.get("code").getAsString();
            // slowloris: half a request, then nothing
            try (Socket s = new Socket("127.0.0.1", FRIENDS)) {
                s.getOutputStream().write("GET /app/table/table.js HTTP/1.1\r\nHost: x\r\n".getBytes(StandardCharsets.US_ASCII));
                s.getOutputStream().flush();
                s.setSoTimeout(6000);
                long t0 = System.currentTimeMillis();
                int b;
                try { b = s.getInputStream().read(); } catch (IOException e) { b = -1; }
                long ms = System.currentTimeMillis() - t0;
                check(b == -1 && ms < 5000, "a half-sent request is cut after the handshake time (" + ms + " ms)");
            }
            // a silent connection
            try (Socket s = new Socket("127.0.0.1", FRIENDS)) {
                s.setSoTimeout(6000);
                int b;
                try { b = s.getInputStream().read(); } catch (IOException e) { b = -1; }
                check(b == -1, "a connection that sends nothing is cut");
            }
            // an open WebSocket that never says hello
            OnlineTests.Ws w = OnlineTests.Ws.open("ws://127.0.0.1:" + FRIENDS + "/r/" + code);
            check(w.waitClosed(7000), "a friends' socket that never says hello or join is closed (code " + w.closeCode + ")");
            OnlineTests.Ws ok = OnlineTests.Ws.open("ws://127.0.0.1:" + FRIENDS + "/r/" + code);
            ok.send(OnlineTests.obj("{'type':'hello','room':'" + code + "','name':'Gus','v':1}"));
            check(ok.nextOfType("lobby", 5000) != null, "a friend who says hello stays");
            Thread.sleep(4000);
            check(ok.closeCode < 0, "and is not cut by the first-message timer");
            ok.abort();
            // a full real request still works
            check(OnlineTests.httpStatus("http://127.0.0.1:" + FRIENDS + "/app/table/table.js", "GET") == 200, "normal requests are served");
            // code guesses: the same block for an internet address as for a home one
            String stranger = "198.51.100.23";
            check(!on.blocked(stranger) && on.allowAttempt(stranger), "a new internet address may try");
            for (int i = 0; i < 10; i++) on.wrongCode(stranger);
            check(on.blocked(stranger) && !on.allowAttempt(stranger) && !on.allowConnection(stranger), "10 wrong codes block an internet address (sockets and files) like any other");
            check(!on.blocked("198.51.100.24"), "only that address");
            // the label of a friend's connection
            check("internet".equals(OnlineHost.viaFor("198.51.100.23")) && "home".equals(OnlineHost.viaFor("192.168.1.20")) && "home".equals(OnlineHost.viaFor("127.0.0.1"))
                    && "home".equals(OnlineHost.viaFor("100.101.102.103")) && "home".equals(OnlineHost.viaFor("10.0.0.5")), "friends from outside are labelled internet");
            // bookkeeping for thousands of scanner addresses is swept
            for (int i = 0; i < 3000; i++) on.allowAttempt("198.18." + (i / 250) + "." + (i % 250));
            int before = on.limitEntries();
            on.sweepAt(System.currentTimeMillis());
            int fresh = on.limitEntries();
            on.sweepAt(System.currentTimeMillis() + 61_000);   // a minute later
            int after = on.limitEntries();
            check(before >= 3000 && fresh == before && after <= 2, "per-address entries: " + before + ", kept while fresh (" + fresh + "), swept a minute later (" + after + ")");
            check(on.blocked(stranger), "the 10-minute block outlives the sweep");
        } finally {
            OnlineHost.HANDSHAKE_SECONDS = hs;
            OnlineHost.FIRST_MESSAGE_SECONDS = fm;
            on.stopHosting("test over");
            app.stop("test over");
        }
    }

    // ------------------------------------------------------------------ end to end

    /** host:port/CODE like lobby.js guestTarget; the TEST-NET public address of the mock is reached on loopback. */
    static String inviteUrl(String invite) {
        Matcher m = Pattern.compile("^([0-9.]+):(\\d{1,5})/([A-Z2-9]{6})$").matcher(invite);
        if (!m.matches()) throw new AssertionError("not an invite: " + invite);
        return "ws://127.0.0.1:" + m.group(2) + "/r/" + m.group(3);
    }

    /**
     * Host a 3-seat Commander room with only "Let friends join over the internet" on, against the mock router: the
     * friends' port opens, the router maps it (the friends' port number is taken there, so another external port is used),
     * the host gets an internet invite, two friends join BY THAT INVITE (through the mock router's real forward), pick
     * decks, play until turn 6, then: switch off (mapping deleted), on again (mapped again), close the room (deleted, the
     * forward is gone).
     */
    static void endToEnd() throws Exception {
        MockIgd m = new MockIgd(HTTP, PMP);
        m.forward = true;
        m.taken.addAll(List.of(FRIENDS, HTTP, PMP));   // like a router where the friends' port is used: 8245 it is
        Path tmp = Files.createTempDirectory("proliferate-upnp-e2e");
        AppServer app = new AppServer(tmp.toFile(), LiveTests.bridge.resolve("web"), GAME_WS);
        app.prefs = null;
        app.configureOnline(FRIENDS, "127.0.0.1", "");
        OnlineHost on = app.online();
        on.upnp.gatewayOverride = DESC;
        on.upnp.ssdpWaitMs = 0;
        on.upnp.natPmp = false;
        WebSocketClientChannel hostTable = null;
        try {
            JsonObject h = on.host(OnlineTests.obj("{'name':'Hana','format':'commander','deck':{'random':true},'seats':[{'kind':'friend'},{'kind':'friend'}],"
                    + "'lan':false,'online':false,'internet':true}"));
            check(h.get("ok").getAsBoolean() && h.getAsJsonObject("lan").get("listening").getAsBoolean(), "internet only: the friends' port opened: " + h.getAsJsonObject("lan"));
            String code = h.get("code").getAsString();
            OnlineTests.waitFor(() -> !"opening".equals(on.hostView().getAsJsonObject("internet").get("status").getAsString()), 15000, "the router answered");
            JsonObject net = on.hostView().getAsJsonObject("internet");
            check("ready".equals(net.get("status").getAsString()) && ("203.0.113.7:8245/" + code).equals(net.get("invite").getAsString())
                    && ("http://203.0.113.7:8245/r/" + code).equals(net.get("link").getAsString()), "the internet invite: " + net);
            check(m.count("AddPortMapping 8245 lease 3600 to 127.0.0.1:" + FRIENDS) == 1, "mapped 8245 -> the friends' port: " + m.actions);
            String url = inviteUrl(net.get("invite").getAsString());
            String httpBase = url.replace("ws://", "http://").replaceAll("/r/.*$", "");
            check(OnlineTests.httpStatus(httpBase + "/r/" + code, "GET") == 200 && OnlineTests.httpStatus(httpBase + "/api/decks", "GET") == 404
                    && OnlineTests.httpStatus(httpBase + "/app/views/settings.js", "GET") == 404, "through the router: the join page yes, the app's API and other files no");
            OnlineTests.Ws gus = OnlineTests.Ws.open(url), gil = OnlineTests.Ws.open(url);
            gus.send(OnlineTests.obj("{'type':'hello','room':'" + code + "','name':'Gus','v':1}"));
            gil.send(OnlineTests.obj("{'type':'hello','room':'" + code + "','name':'Gil','v':1}"));
            check(gus.nextOfType("lobby", 8000) != null && gil.nextOfType("lobby", 8000) != null, "both friends are in the lobby through the invite");
            gus.send(OnlineTests.obj("{'type':'deck','random':true}"));
            gil.send(OnlineTests.obj("{'type':'deck','random':true}"));
            boolean gusOk = gus.nextOfType("deckOk", 20000) != null, gilOk = gil.nextOfType("deckOk", 20000) != null;
            check(gusOk && gilOk, "decks accepted (Gus " + gusOk + " " + gus.skipped + ", Gil " + gilOk + " " + gil.skipped + ")");
            gus.send(OnlineTests.obj("{'type':'ready','ready':true}"));
            gil.send(OnlineTests.obj("{'type':'ready','ready':true}"));
            OnlineTests.waitFor(() -> {
                int ready = 0;
                for (var s : on.hostView().getAsJsonArray("seats")) if ("friend".equals(ScriptPolicy.str(s.getAsJsonObject(), "kind")) && s.getAsJsonObject().get("ready").getAsBoolean()) ready++;
                return ready == 2;
            }, 10000, "both ready");
            JsonObject st = on.start(new JsonObject());
            check(st.has("ws") && st.getAsJsonArray("players").size() == 3, "a 3-seat game started: " + st.get("players"));
            JsonObject s1 = gus.nextOfType("start", 5000), s2 = gil.nextOfType("start", 5000);
            RandomPolicy hostPolicy = new RandomPolicy(5);
            hostTable = new WebSocketClientChannel(st.get("ws").getAsString(), 1);
            WebSocketClientChannel ht = hostTable;
            Thread hostThread = new Thread(() -> {
                JsonObject msg;
                while ((msg = ht.receive()) != null) {
                    JsonObject rep = hostPolicy.onMessage(msg);
                    if (rep != null && !rep.has("concede")) ht.send(rep);
                }
            }, "host-table");
            hostThread.setDaemon(true);
            hostThread.start();
            OnlineTests.Table tGus = new OnlineTests.Table("Gus", 21), tGil = new OnlineTests.Table("Gil", 22);
            tGus.ws = OnlineTests.Ws.open(url);
            tGil.ws = OnlineTests.Ws.open(url);
            tGus.run();
            tGil.run();
            tGus.ws.send("{\"type\":\"join\",\"token\":\"" + s1.get("token").getAsString() + "\"}");
            tGil.ws.send("{\"type\":\"join\",\"token\":\"" + s2.get("token").getAsString() + "\"}");
            OnlineTests.waitFor(() -> tGus.lastWelcome != null && tGil.lastWelcome != null, 30000, "both friends' tables welcomed through the router");
            java.util.function.IntSupplier turn = () -> {
                int t = 0;
                synchronized (hostPolicy.received()) {
                    for (JsonObject msg : hostPolicy.received()) {
                        if (msg.has("state") && msg.get("state").isJsonObject() && msg.getAsJsonObject("state").has("turn")) t = Math.max(t, msg.getAsJsonObject("state").get("turn").getAsInt());
                    }
                }
                return t;
            };
            long t0 = System.currentTimeMillis();
            OnlineTests.waitFor(() -> turn.getAsInt() >= 6 || tGus.gameOver, 480000, () -> "the game reaches turn 6 (turn " + turn.getAsInt() + ", Gus " + tGus.decisions + ", Gil " + tGil.decisions + ")");
            check(turn.getAsInt() >= 4, "the game reached turn " + turn.getAsInt() + " (game over early: " + tGus.gameOver + ")");
            check(tGus.decisions >= 3 && tGil.decisions >= 3, "both internet friends decided (" + tGus.decisions + ", " + tGil.decisions + ")");
            check(tGus.leak == null && tGil.leak == null, "no friend saw another hand: " + tGus.leak + " / " + tGil.leak);
            System.out.println("  internet game: turn " + turn.getAsInt() + " in " + (System.currentTimeMillis() - t0) / 1000 + " s; Gus " + tGus.decisions + ", Gil " + tGil.decisions + " decisions");
            app.stop("The host ended the game.");
            OnlineTests.waitFor(() -> tGus.ended && tGil.ended, 15000, "friends' tables told the game ended");
            // switch off, on again, close the room
            on.internet(false);
            OnlineTests.waitFor(() -> m.mappings.isEmpty(), 8000, () -> "switch off: the mapping is deleted: " + m.actions);
            check("off".equals(on.hostView().getAsJsonObject("internet").get("status").getAsString()), "switch off: status off, no invite");
            on.internet(true);
            OnlineTests.waitFor(() -> "ready".equals(on.hostView().getAsJsonObject("internet").get("status").getAsString()), 15000, "switch on again: ready");
            check(m.mappings.containsKey(8245), "mapped again");
            on.stopHosting("test over");
            OnlineTests.waitFor(() -> m.mappings.isEmpty(), 8000, () -> "room closed: the mapping is deleted: " + m.actions);
            boolean refused;
            try (Socket s = new Socket()) { s.connect(new InetSocketAddress("127.0.0.1", 8245), 2000); refused = false; } catch (IOException e) { refused = true; }
            check(refused, "the router no longer forwards the port");
            check(OnlineTests.Ws.tryOpen("ws://127.0.0.1:" + FRIENDS + "/r/" + code) == null, "and the friends' port is closed");
        } finally {
            on.stopHosting("test over");
            app.stop("test over");
            Thread.sleep(500);
            Upnp.closeAll();
            m.stop();
        }
    }

}
