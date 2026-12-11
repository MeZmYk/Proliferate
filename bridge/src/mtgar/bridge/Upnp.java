// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.IOException;
import java.io.StringReader;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

/**
 * R16 upnp: "Let friends join over the internet" without touching router settings (docs/MULTIPLAYER.md, "Internet play
 * without a relay (UPnP)"). Asks the home router to forward the friends' TCP port to this PC, the way game consoles do:
 *  - UPnP IGD: SSDP M-SEARCH on the LAN (239.255.255.250:1900), the router's device description, then SOAP calls to its
 *    WANIPConnection:2 / WANIPConnection:1 / WANPPPConnection:1 service: GetExternalIPAddress, AddPortMapping (lease
 *    1 hour, renewed every 30 minutes; lease 0 for routers that only take permanent ones), DeletePortMapping.
 *  - NAT-PMP (RFC 6886, UDP 5351 to the gateway) when no UPnP router answers. PCP is not implemented (a PCP-only router
 *    answers NAT-PMP with "unsupported version", which reads as "no router answered").
 * No new dependencies (JDK HttpClient, DatagramSocket, the JDK's XML parser with external entities off). Nothing goes
 * past the LAN: the only peer is the router itself (privacy: the router tells us the public address; no outside service).
 *
 * Outcomes ({@link Result#outcome}): "ready" (mapped; externalIp:externalPort), "refused" (the router said no),
 * "shared" (the router's own public address is private or 100.64.0.0/10: the internet provider shares it, so a mapping
 * would not help), "noRouter" (no UPnP or NAT-PMP router answered).
 *
 * The mapping is removed when the room closes, hosting for the internet is switched off, or the process exits normally
 * (shutdown hook, see {@link #closeAll()}); the 1-hour lease covers crashes and a killed process.
 */
final class Upnp {
    static final String[] SERVICES = {
            "urn:schemas-upnp-org:service:WANIPConnection:2",
            "urn:schemas-upnp-org:service:WANIPConnection:1",
            "urn:schemas-upnp-org:service:WANPPPConnection:1"};
    static final String[] SEARCH_TARGETS = {
            "urn:schemas-upnp-org:device:InternetGatewayDevice:1",
            "urn:schemas-upnp-org:device:InternetGatewayDevice:2",
            "urn:schemas-upnp-org:service:WANIPConnection:1",
            "urn:schemas-upnp-org:service:WANPPPConnection:1"};
    /** The lease asked for, in seconds; renewed at half of it while the room is open. */
    static final int LEASE = 3600;
    static final String DESCRIPTION = "Proliferate friends";
    static final int MAX_BODY = 256 * 1024;

    /** A router's port-forwarding service. localIp = this PC's address on the router's side (the mapping's target). */
    record Gateway(String controlUrl, String serviceType, String localIp, String name) {}

    /** A UPnP error answer (SOAP fault with errorCode), e.g. 718 ConflictInMappingEntry, 725 OnlyPermanentLeasesSupported. */
    static final class UpnpError extends IOException {
        final int code;
        UpnpError(int code, String text) { super("UPnP error " + code + (text == null || text.isEmpty() ? "" : " " + text)); this.code = code; }
    }

    /** One open port on the router. */
    static final class Mapping {
        final String method;               // "UPnP" or "NAT-PMP"
        final Gateway gw;                  // UPnP
        final InetSocketAddress pmp;       // NAT-PMP gateway
        final int externalPort, internalPort;
        final String internalClient;
        volatile int lease;                // seconds; 0 = permanent (deleted on close)
        volatile boolean closed;
        ScheduledFuture<?> renewal;

        Mapping(String method, Gateway gw, InetSocketAddress pmp, int externalPort, int internalPort, String internalClient, int lease) {
            this.method = method; this.gw = gw; this.pmp = pmp; this.externalPort = externalPort; this.internalPort = internalPort;
            this.internalClient = internalClient; this.lease = lease;
        }
    }

    /** What opening the port gave. */
    static final class Result {
        String outcome;        // ready | refused | shared | noRouter
        String externalIp;     // ready / shared
        int externalPort;      // ready
        Mapping mapping;       // ready
        String detail = "";    // for the log only (never shown as the on-screen text)
        static Result of(String outcome, String detail) { Result r = new Result(); r.outcome = outcome; r.detail = detail; return r; }
    }

    // ------------------------------------------------------------------ configuration (tests point these at a mock)

    /** A device description URL to use instead of SSDP discovery (tests; env PROLIFERATE_UPNP_GATEWAY, loopback only). */
    volatile String gatewayOverride;
    /** Where NAT-PMP is asked; null = guessed from this PC's addresses (x.y.z.1 / x.y.z.254) and the SSDP answers. */
    volatile List<InetSocketAddress> natPmpOverride;
    volatile int ssdpWaitMs = 2500;
    volatile boolean natPmp = true;
    /** Read-only probe mode: never sends AddPortMapping/DeletePortMapping (see main --probe). */
    volatile boolean readOnly = false;

    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(3)).followRedirects(HttpClient.Redirect.NEVER).build();
    private final Random random = new Random();

    Upnp() {
        String env = System.getenv("PROLIFERATE_UPNP_GATEWAY");
        if (env != null && env.matches("http://(127\\.0\\.0\\.1|localhost):\\d{1,5}/[A-Za-z0-9._/\\-]*")) gatewayOverride = env;
    }

    // ------------------------------------------------------------------ open / close

    /** Ask the router to forward internalPort to this PC. Takes 0.1 to ~6 s; call it off the UI/HTTP thread. */
    Result open(int internalPort) {
        List<InetAddress> ssdpPeers = new ArrayList<>();
        Gateway gw = null;
        String why = "";
        try {
            if (gatewayOverride != null) gw = gatewayFrom(gatewayOverride);
            else if (ssdpWaitMs > 0) gw = discover(ssdpPeers);   // tests set 0: no multicast on the real LAN
        } catch (IOException | RuntimeException e) {
            why = "description: " + e.getMessage();
        }
        if (gw != null) return openUpnp(gw, internalPort);
        if (natPmp) {
            Result r = openNatPmp(internalPort, ssdpPeers);
            if (r != null) return r;
        }
        return Result.of("noRouter", why.isEmpty() ? "no UPnP or NAT-PMP router answered" : why);
    }

    private Result openUpnp(Gateway gw, int internalPort) {
        String ext;
        try {
            ext = externalIp(gw);
        } catch (IOException e) {
            return Result.of("refused", "GetExternalIPAddress: " + e.getMessage());
        }
        if (ext == null || ext.isBlank() || !ipv4(ext) || ext.equals("0.0.0.0")) return Result.of("refused", "the router has no public address (" + ext + ")");
        if (shared(ext)) { Result r = Result.of("shared", "the router's public address is private or shared"); r.externalIp = ext; return r; }
        if (readOnly) return Result.of("refused", "read-only probe: no mapping asked");
        int lease = LEASE;
        String last = "";
        for (int port : candidatePorts(internalPort)) {
            for (int attempt = 0; attempt < 3; attempt++) {   // lease fallback and one stale-mapping retry per port
                try {
                    addMapping(gw, port, internalPort, lease);
                    Mapping m = new Mapping("UPnP", gw, null, port, internalPort, gw.localIp(), lease);
                    track(m);
                    Result r = Result.of("ready", "UPnP " + gw.serviceType() + " lease " + lease);
                    r.externalIp = ext; r.externalPort = port; r.mapping = m;
                    return r;
                } catch (UpnpError e) {
                    last = e.getMessage();
                    if ((e.code == 725 || e.code == 402) && lease != 0) { lease = 0; continue; }   // only permanent leases (402: some old routers)
                    if (e.code == 718 && ownStaleMapping(gw, port, internalPort) && attempt == 0) {   // ours, left by a crash
                        try { deleteMapping(gw, port); } catch (IOException ignored) { /* the add below says */ }
                        continue;
                    }
                    if (e.code == 718 || e.code == 724) break;   // taken (724: the router wants equal ports): next port, else "refused" below
                    return Result.of("refused", "AddPortMapping: " + e.getMessage());
                } catch (IOException e) {
                    return Result.of("refused", "AddPortMapping: " + e.getMessage());
                }
            }
        }
        return Result.of("refused", "every port was taken (" + last + ")");
    }

    /** The friends' port first, then a few others (the invite carries the port, so any works). */
    List<Integer> candidatePorts(int internalPort) {
        Set<Integer> s = new LinkedHashSet<>();
        s.add(internalPort);
        for (int i = 1; i <= 4; i++) if (internalPort + i <= 65535) s.add(internalPort + i);
        s.add(20000 + random.nextInt(40000));
        return new ArrayList<>(s);
    }

    private boolean ownStaleMapping(Gateway gw, int port, int internalPort) {
        try {
            Map<String, String> e = soap(gw, "GetSpecificPortMappingEntry", "NewRemoteHost", "", "NewExternalPort", String.valueOf(port), "NewProtocol", "TCP");
            return gw.localIp().equals(e.get("NewInternalClient")) && String.valueOf(internalPort).equals(e.get("NewInternalPort"));
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    /**
     * Remove the mapping (synchronous, short timeouts). Safe to call twice: a mapping stays in ACTIVE until its removal
     * finished, so the shutdown hook still removes one whose removal thread was cut short by the app quitting.
     */
    void close(Mapping m) {
        if (m == null || m.closed && !ACTIVE.contains(m)) return;
        m.closed = true;
        if (m.renewal != null) m.renewal.cancel(false);
        try {
            if (m.gw != null) deleteMapping(m.gw, m.externalPort);
            else natPmpMap(m.pmp, m.internalPort, 0, 0);
            System.err.println("Internet: the router no longer forwards port " + m.externalPort);
        } catch (IOException | RuntimeException e) {
            System.err.println("Internet: could not remove the port forward (" + e.getMessage() + "); the router drops it when its lease ends");
        } finally {
            ACTIVE.remove(m);
        }
    }

    // ------------------------------------------------------------------ renewal and the shutdown hook

    private static final Set<Mapping> ACTIVE = ConcurrentHashMap.newKeySet();
    private static volatile boolean hooked;
    private static final ScheduledExecutorService TIMER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "internet-port-renew");
        t.setDaemon(true);
        return t;
    });

    private void track(Mapping m) {
        ACTIVE.add(m);
        synchronized (Upnp.class) {
            if (!hooked) {
                hooked = true;
                Runtime.getRuntime().addShutdownHook(new Thread(Upnp::closeAllStatic, "internet-port-cleanup"));
            }
        }
        if (m.lease > 0) {
            long every = Math.max(30, m.lease / 2);
            m.renewal = TIMER.scheduleAtFixedRate(() -> renew(m), every, every, TimeUnit.SECONDS);
        }
    }

    private void renew(Mapping m) {
        if (m.closed) return;
        try {
            if (m.gw != null) addMapping(m.gw, m.externalPort, m.internalPort, m.lease);
            else natPmpMap(m.pmp, m.internalPort, m.externalPort, m.lease);
        } catch (IOException | RuntimeException e) {
            System.err.println("Internet: renewing the port forward failed (" + e.getMessage() + "); trying again later");
        }
    }

    /** Removes every mapping this process made (the shutdown hook; tests). */
    static void closeAll() { closeAllStatic(); }

    private static void closeAllStatic() {
        Upnp u = new Upnp();
        for (Mapping m : new ArrayList<>(ACTIVE)) u.close(m);
    }

    // ------------------------------------------------------------------ addresses

    static boolean ipv4(String ip) {
        return ip != null && ip.matches("(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})")
                && java.util.Arrays.stream(ip.split("\\.")).allMatch(p -> Integer.parseInt(p) <= 255);
    }

    /**
     * True when a router's "public" address can't be reached from the internet: RFC 1918 private (10/8, 172.16/12,
     * 192.168/16: another router in front), 100.64.0.0/10 (carrier-grade NAT: the provider shares it), link-local,
     * loopback, 0/8.
     */
    static boolean shared(String ip) {
        if (!ipv4(ip)) return true;
        String[] p = ip.split("\\.");
        int a = Integer.parseInt(p[0]), b = Integer.parseInt(p[1]);
        return a == 10 || a == 127 || a == 0 || (a == 172 && b >= 16 && b <= 31) || (a == 192 && b == 168)
                || (a == 100 && b >= 64 && b <= 127) || (a == 169 && b == 254);
    }

    /** The address of this PC that the route to host uses (no packet is sent). */
    static String localAddressToward(String host, int port) throws IOException {
        try (DatagramSocket s = new DatagramSocket()) {
            s.connect(new InetSocketAddress(host, port));
            InetAddress a = s.getLocalAddress();
            if (a == null || a.isAnyLocalAddress()) throw new IOException("no route to the router");
            return a.getHostAddress();
        }
    }

    // ------------------------------------------------------------------ SSDP discovery

    /** Search the LAN; the first router with a port-forwarding service. Fills peers with every address that answered. */
    Gateway discover(List<InetAddress> peers) {
        Map<String, InetAddress> locations = ssdpSearch(ssdpWaitMs);
        peers.addAll(locations.values());
        for (String loc : locations.keySet()) {
            try {
                Gateway g = gatewayFrom(loc);
                if (g != null) return g;
            } catch (IOException | RuntimeException e) {
                // not a router (a TV, a NAS...): next
            }
        }
        return null;
    }

    /** M-SEARCH from every home-network address of this PC (and the default one); LOCATION -> who answered. */
    static Map<String, InetAddress> ssdpSearch(int waitMs) {
        Map<String, InetAddress> out = new LinkedHashMap<>();
        List<DatagramSocket> sockets = new ArrayList<>();
        try {
            List<String> locals = new ArrayList<>(OnlineHost.lanAddresses());
            locals.add(null);   // the default interface
            for (String l : locals) {
                try {
                    DatagramSocket s = l == null ? new DatagramSocket() : new DatagramSocket(new InetSocketAddress(l, 0));
                    s.setSoTimeout(100);
                    sockets.add(s);
                    for (String st : SEARCH_TARGETS) {
                        byte[] msg = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: " + st + "\r\n\r\n")
                                .getBytes(StandardCharsets.US_ASCII);
                        s.send(new DatagramPacket(msg, msg.length, InetAddress.getByName("239.255.255.250"), 1900));
                    }
                } catch (IOException e) {
                    // that interface can't send: skip it
                }
            }
            long end = System.currentTimeMillis() + waitMs;
            byte[] buf = new byte[2048];
            while (System.currentTimeMillis() < end) {
                for (DatagramSocket s : sockets) {
                    DatagramPacket p = new DatagramPacket(buf, buf.length);
                    try {
                        s.receive(p);
                    } catch (SocketTimeoutException e) {
                        continue;
                    } catch (IOException e) {
                        continue;
                    }
                    String loc = parseSsdpLocation(new String(p.getData(), 0, p.getLength(), StandardCharsets.US_ASCII), p.getAddress());
                    if (loc != null) out.putIfAbsent(loc, p.getAddress());
                }
                if (!out.isEmpty() && System.currentTimeMillis() > end - waitMs / 2) break;   // answers came: don't wait the full time
            }
        } finally {
            sockets.forEach(DatagramSocket::close);
        }
        return out;
    }

    /**
     * The LOCATION of an SSDP answer, only when it is an http:// URL on the very device that answered (a device can't
     * send us to another machine, and nothing outside the LAN is ever contacted). Null otherwise.
     */
    static String parseSsdpLocation(String answer, InetAddress from) {
        if (answer == null || !answer.startsWith("HTTP/1.1 200") && !answer.startsWith("HTTP/1.0 200")) return null;
        for (String line : answer.split("\r?\n")) {
            int c = line.indexOf(':');
            if (c <= 0 || !line.substring(0, c).trim().equalsIgnoreCase("LOCATION")) continue;
            String loc = line.substring(c + 1).trim();
            try {
                URI u = URI.create(loc);
                if (!"http".equalsIgnoreCase(u.getScheme()) || u.getHost() == null || loc.length() > 300) return null;
                InetAddress h = InetAddress.getByName(u.getHost());   // a literal address in practice
                if (!(h instanceof Inet4Address) || !h.equals(from)) return null;
                if (!(h.isSiteLocalAddress() || h.isLinkLocalAddress() || h.isLoopbackAddress())) return null;
                return loc;
            } catch (IOException | RuntimeException e) {
                return null;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ device description

    /** Fetch and read a device description; null when it has no port-forwarding service. */
    Gateway gatewayFrom(String location) throws IOException {
        URI loc = URI.create(location);
        String xml = get(loc);
        return parseDescription(xml, loc);
    }

    /** The best service of a description (WANIPConnection:2, then :1, then WANPPPConnection:1). */
    static Gateway parseDescription(String xml, URI location) throws IOException {
        Document d = parseXml(xml);
        String base = null;
        NodeList ub = d.getElementsByTagNameNS("*", "URLBase");
        if (ub.getLength() > 0 && !ub.item(0).getTextContent().isBlank()) base = ub.item(0).getTextContent().trim();
        String name = "";
        NodeList fn = d.getElementsByTagNameNS("*", "friendlyName");
        if (fn.getLength() > 0) name = fn.item(0).getTextContent().trim();
        NodeList services = d.getElementsByTagNameNS("*", "service");
        for (String want : SERVICES) {
            for (int i = 0; i < services.getLength(); i++) {
                Element s = (Element) services.item(i);
                String type = child(s, "serviceType"), ctl = child(s, "controlURL");
                if (!want.equalsIgnoreCase(type) || ctl.isEmpty()) continue;
                URI b = base != null ? URI.create(base) : location;
                URI control = b.resolve(ctl.startsWith("/") || ctl.startsWith("http") ? ctl : "/" + ctl);
                if (!"http".equalsIgnoreCase(control.getScheme()) || control.getHost() == null) continue;
                // the control URL must stay on the device that gave the description (no requests elsewhere)
                if (!control.getHost().equalsIgnoreCase(location.getHost())) continue;
                int port = control.getPort() > 0 ? control.getPort() : 80;
                return new Gateway(control.toString(), type, localAddressToward(control.getHost(), port), name);
            }
        }
        return null;
    }

    private static String child(Element e, String local) {
        for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element c && local.equals(c.getLocalName() != null ? c.getLocalName() : c.getNodeName())) return c.getTextContent().trim();
        }
        return "";
    }

    /** The JDK parser, hardened: no DOCTYPE (so no external entities, no entity expansion bombs), no external access. */
    static Document parseXml(String xml) throws IOException {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(true);
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setFeature("http://xml.org/sax/features/external-general-entities", false);
            f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            f.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            f.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            f.setXIncludeAware(false);
            f.setExpandEntityReferences(false);
            DocumentBuilder b = f.newDocumentBuilder();
            b.setErrorHandler(null);
            return b.parse(new InputSource(new StringReader(xml)));
        } catch (Exception e) {
            throw new IOException("unreadable XML (" + e.getClass().getSimpleName() + ")");
        }
    }

    private String get(URI u) throws IOException {
        try {
            HttpResponse<byte[]> r = http.send(HttpRequest.newBuilder(u).timeout(Duration.ofSeconds(4)).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
            if (r.statusCode() != 200) throw new IOException("HTTP " + r.statusCode());
            if (r.body().length > MAX_BODY) throw new IOException("description too big");
            return new String(r.body(), StandardCharsets.UTF_8);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted");
        }
    }

    // ------------------------------------------------------------------ SOAP actions

    String externalIp(Gateway g) throws IOException { return soap(g, "GetExternalIPAddress").get("NewExternalIPAddress"); }

    Map<String, String> statusInfo(Gateway g) throws IOException { return soap(g, "GetStatusInfo"); }

    void addMapping(Gateway g, int externalPort, int internalPort, int lease) throws IOException {
        if (readOnly) throw new IOException("read-only");
        soap(g, "AddPortMapping", "NewRemoteHost", "", "NewExternalPort", String.valueOf(externalPort), "NewProtocol", "TCP",
                "NewInternalPort", String.valueOf(internalPort), "NewInternalClient", g.localIp(), "NewEnabled", "1",
                "NewPortMappingDescription", DESCRIPTION, "NewLeaseDuration", String.valueOf(lease));
    }

    void deleteMapping(Gateway g, int externalPort) throws IOException {
        if (readOnly) throw new IOException("read-only");
        soap(g, "DeletePortMapping", "NewRemoteHost", "", "NewExternalPort", String.valueOf(externalPort), "NewProtocol", "TCP");
    }

    /** One SOAP call; args are name, value pairs (in the order the spec lists them). The answer's fields by name. */
    Map<String, String> soap(Gateway g, String action, String... args) throws IOException {
        StringBuilder body = new StringBuilder("<?xml version=\"1.0\"?>\r\n<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" "
                + "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body><u:" + action + " xmlns:u=\"" + g.serviceType() + "\">");
        for (int i = 0; i + 1 < args.length; i += 2) body.append('<').append(args[i]).append('>').append(xmlEscape(args[i + 1])).append("</").append(args[i]).append('>');
        body.append("</u:").append(action).append("></s:Body></s:Envelope>\r\n");
        HttpResponse<byte[]> r;
        try {
            r = http.send(HttpRequest.newBuilder(URI.create(g.controlUrl())).timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "text/xml; charset=\"utf-8\"")
                    .header("SOAPAction", "\"" + g.serviceType() + "#" + action + "\"")
                    .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8)).build(), HttpResponse.BodyHandlers.ofByteArray());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted");
        }
        if (r.body().length > MAX_BODY) throw new IOException("answer too big");
        String text = new String(r.body(), StandardCharsets.UTF_8);
        if (r.statusCode() != 200) {
            int code = -1;
            String desc = "";
            try {
                Document d = parseXml(text);
                NodeList c = d.getElementsByTagNameNS("*", "errorCode");
                if (c.getLength() > 0) code = Integer.parseInt(c.item(0).getTextContent().trim());
                NodeList t = d.getElementsByTagNameNS("*", "errorDescription");
                if (t.getLength() > 0) desc = t.item(0).getTextContent().trim();
            } catch (IOException | RuntimeException e) {
                // no SOAP fault: plain HTTP error
            }
            if (code > 0) throw new UpnpError(code, desc.length() > 80 ? desc.substring(0, 80) : desc);
            throw new IOException(action + ": HTTP " + r.statusCode());
        }
        Map<String, String> out = new LinkedHashMap<>();
        Document d = parseXml(text);
        NodeList resp = d.getElementsByTagNameNS("*", action + "Response");
        if (resp.getLength() == 0) throw new IOException(action + ": no answer element");
        for (Node n = resp.item(0).getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e) out.put(e.getLocalName() != null ? e.getLocalName() : e.getNodeName(), e.getTextContent().trim());
        }
        return out;
    }

    static String xmlEscape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    // ------------------------------------------------------------------ NAT-PMP (RFC 6886)

    private Result openNatPmp(int internalPort, List<InetAddress> ssdpPeers) {
        // with an injected gateway (tests, screenshots) only that host is asked: never the real router
        List<InetSocketAddress> cands = natPmpOverride != null ? natPmpOverride
                : gatewayOverride != null ? List.of(new InetSocketAddress(URI.create(gatewayOverride).getHost(), 5351)) : natPmpGuesses(ssdpPeers);
        for (InetSocketAddress gw : cands) {
            String ext;
            try {
                ext = natPmpExternal(gw);
            } catch (IOException e) {
                continue;   // not a NAT-PMP gateway
            }
            if (shared(ext)) { Result r = Result.of("shared", "NAT-PMP: the router's public address is private or shared"); r.externalIp = ext; return r; }
            if (readOnly) return Result.of("refused", "read-only probe: no mapping asked");
            try {
                int[] got = natPmpMap(gw, internalPort, internalPort, LEASE);
                Mapping m = new Mapping("NAT-PMP", null, gw, got[0], internalPort, "", got[1]);
                track(m);
                Result r = Result.of("ready", "NAT-PMP lease " + got[1]);
                r.externalIp = ext; r.externalPort = got[0]; r.mapping = m;
                return r;
            } catch (IOException e) {
                return Result.of("refused", "NAT-PMP: " + e.getMessage());
            }
        }
        return null;
    }

    /** x.y.z.1 and x.y.z.254 of each home-network address, and whoever answered SSDP (private addresses only). */
    static List<InetSocketAddress> natPmpGuesses(List<InetAddress> ssdpPeers) {
        Set<String> s = new LinkedHashSet<>();
        for (InetAddress a : ssdpPeers) if (a instanceof Inet4Address && a.isSiteLocalAddress()) s.add(a.getHostAddress());
        for (String l : OnlineHost.lanAddresses()) {
            String net = l.substring(0, l.lastIndexOf('.') + 1);
            s.add(net + "1");
            s.add(net + "254");
        }
        List<InetSocketAddress> out = new ArrayList<>();
        for (String a : s) if (out.size() < 6) out.add(new InetSocketAddress(a, 5351));
        return out;
    }

    /** Opcode 0: the gateway's public address. */
    static String natPmpExternal(InetSocketAddress gw) throws IOException {
        byte[] r = natPmpAsk(gw, new byte[]{0, 0}, 12, 128);
        return (r[8] & 255) + "." + (r[9] & 255) + "." + (r[10] & 255) + "." + (r[11] & 255);
    }

    /** Opcode 2 (TCP): returns {external port, lifetime}. lifetime 0 + suggested 0 = delete. */
    static int[] natPmpMap(InetSocketAddress gw, int internal, int suggested, int lifetime) throws IOException {
        byte[] q = new byte[12];
        q[1] = 2;
        q[4] = (byte) (internal >> 8); q[5] = (byte) internal;
        q[6] = (byte) (suggested >> 8); q[7] = (byte) suggested;
        q[8] = (byte) (lifetime >>> 24); q[9] = (byte) (lifetime >> 16); q[10] = (byte) (lifetime >> 8); q[11] = (byte) lifetime;
        byte[] r = natPmpAsk(gw, q, 16, 130);
        int ext = ((r[10] & 255) << 8) | (r[11] & 255);
        int life = (int) (((r[12] & 255L) << 24) | ((r[13] & 255) << 16) | ((r[14] & 255) << 8) | (r[15] & 255));
        return new int[]{ext, life};
    }

    /** Send, wait 250 ms, then 500, then 1000 (RFC 6886 starts at 250 ms; three tries keep it under 2 s). */
    private static byte[] natPmpAsk(InetSocketAddress gw, byte[] q, int len, int op) throws IOException {
        try (DatagramSocket s = new DatagramSocket()) {
            s.connect(gw);
            int wait = 250;
            for (int i = 0; i < 3; i++, wait *= 2) {
                s.send(new DatagramPacket(q, q.length));
                s.setSoTimeout(wait);
                byte[] buf = new byte[64];
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                try {
                    s.receive(p);
                } catch (SocketTimeoutException e) {
                    continue;
                }
                if (p.getLength() < len || buf[0] != 0 || (buf[1] & 255) != op) throw new IOException("not a NAT-PMP answer");
                int result = ((buf[2] & 255) << 8) | (buf[3] & 255);
                if (result != 0) throw new IOException("NAT-PMP result " + result + (result == 2 ? " (not authorized)" : ""));
                return buf;
            }
            throw new IOException("no NAT-PMP answer");
        } catch (java.net.PortUnreachableException e) {
            throw new IOException("no NAT-PMP answer");
        }
    }

    // ------------------------------------------------------------------ read-only probe of a real router

    /**
     * java ... mtgar.bridge.Upnp --probe: SSDP, the description, GetExternalIPAddress and GetStatusInfo only (no mapping is
     * asked, ever). Prints the router's name and services and the class of its public address (the address itself is
     * masked: it is private information).
     */
    public static void main(String[] args) throws Exception {
        if (args.length == 0 || !args[0].equals("--probe")) { System.out.println("Usage: Upnp --probe   (read-only)"); return; }
        Upnp u = new Upnp();
        u.readOnly = true;
        long t0 = System.currentTimeMillis();
        Map<String, InetAddress> locs = ssdpSearch(3000);
        System.out.println("SSDP: " + locs.size() + " answer(s) in " + (System.currentTimeMillis() - t0) + " ms");
        for (Map.Entry<String, InetAddress> e : locs.entrySet()) {
            System.out.println("  from " + e.getValue().getHostAddress() + ": " + e.getKey());
            try {
                Gateway g = u.gatewayFrom(e.getKey());
                if (g == null) { System.out.println("    no port-forwarding service"); continue; }
                System.out.println("    router: " + g.name() + " | service " + g.serviceType() + " | this PC " + g.localIp());
                String ext = u.externalIp(g);
                String cls = ext == null || !ipv4(ext) ? "none" : shared(ext) ? (ext.startsWith("100.") ? "shared (100.64.0.0/10, carrier-grade NAT)" : "private (another router in front)") : "public";
                System.out.println("    GetExternalIPAddress: " + (ext != null && ipv4(ext) ? ext.replaceAll("\\.\\d+\\.\\d+$", ".x.x") : ext) + " -> " + cls);
                System.out.println("    GetStatusInfo: " + u.statusInfo(g));
            } catch (IOException | RuntimeException ex) {
                System.out.println("    " + ex.getMessage());
            }
        }
        // NAT-PMP opcode 0 only (the public address; read-only, no mapping)
        for (InetSocketAddress gw : natPmpGuesses(new ArrayList<>(locs.values()))) {
            try {
                String ext = natPmpExternal(gw);
                System.out.println("NAT-PMP " + gw.getAddress().getHostAddress() + ": public address " + ext.replaceAll("[.][0-9]+[.][0-9]+$", ".x.x")
                        + " -> " + (shared(ext) ? "private or shared" : "public"));
            } catch (IOException ex) {
                System.out.println("NAT-PMP " + gw.getAddress().getHostAddress() + ": " + ex.getMessage());
            }
        }
    }

}
