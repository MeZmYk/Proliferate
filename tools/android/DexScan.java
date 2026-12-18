import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import java.util.zip.*;

/**
 * Reads every classes*.dex in an APK (the code a phone really runs, after D8's desugaring) and checks each method and
 * field reference to a platform class against api-versions.xml. With "users", also lists which app classes call each
 * problem reference (by scanning their code for the method index).
 * usage: java DexScan.java api-versions.xml minSdk app.apk
 */
public class DexScan {
    static Map<String, Integer> clsSince = new HashMap<>();
    static Map<String, Integer> memSince = new HashMap<>();
    static Map<String, List<String>> supers = new HashMap<>();

    public static void main(String[] a) throws Exception {
        loadApi(Path.of(a[0]));
        int minSdk = Integer.parseInt(a[1]);
        TreeMap<String, TreeSet<String>> out = new TreeMap<>();
        try (ZipFile z = new ZipFile(a[2])) {
            List<byte[]> dexes = new ArrayList<>();
            for (ZipEntry e : Collections.list(z.entries()))
                if (e.getName().matches("classes\\d*\\.dex")) dexes.add(z.getInputStream(e).readAllBytes());
            Set<String> defined = new HashSet<>();
            for (byte[] d : dexes) defined.addAll(new Dex(d).definedClasses());
            for (byte[] d : dexes) new Dex(d).check(defined, minSdk, out);
        }
        for (var en : out.entrySet()) {
            var u = en.getValue();
            System.out.println(en.getKey() + "   <- " + u.size() + ": " + String.join(", ", u.stream().limit(8).toList()) + (u.size() > 8 ? ", ..." : ""));
        }
        System.out.println("problems: " + out.size());
    }

    static class Dex {
        ByteBuffer b;
        String[] strings; String[] types; String[] protoSig; int[][] methods; int[][] fields;

        Dex(byte[] d) {
            b = ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN);
            int sN = b.getInt(0x38), sO = b.getInt(0x3C), tN = b.getInt(0x40), tO = b.getInt(0x44);
            int pN = b.getInt(0x48), pO = b.getInt(0x4C), fN = b.getInt(0x50), fO = b.getInt(0x54);
            int mN = b.getInt(0x58), mO = b.getInt(0x5C);
            strings = new String[sN];
            for (int i = 0; i < sN; i++) strings[i] = str(b.getInt(sO + 4 * i));
            types = new String[tN];
            for (int i = 0; i < tN; i++) types[i] = strings[b.getInt(tO + 4 * i)];
            protoSig = new String[pN];
            for (int i = 0; i < pN; i++) {
                int base = pO + 12 * i;
                int ret = b.getInt(base + 4), par = b.getInt(base + 8);
                StringBuilder sb = new StringBuilder("(");
                if (par != 0) {
                    int n = b.getInt(par);
                    for (int k = 0; k < n; k++) sb.append(types[b.getShort(par + 4 + 2 * k) & 0xffff]);
                }
                protoSig[i] = sb.append(")").append(types[ret]).toString();
            }
            methods = new int[mN][];
            for (int i = 0; i < mN; i++) {
                int base = mO + 8 * i;
                methods[i] = new int[]{b.getShort(base) & 0xffff, b.getShort(base + 2) & 0xffff, b.getInt(base + 4)};
            }
            fields = new int[fN][];
            for (int i = 0; i < fN; i++) {
                int base = fO + 8 * i;
                fields[i] = new int[]{b.getShort(base) & 0xffff, b.getShort(base + 2) & 0xffff, b.getInt(base + 4)};
            }
        }

        Set<String> definedClasses() {
            Set<String> s = new HashSet<>();
            int cN = b.getInt(0x60), cO = b.getInt(0x64);
            for (int i = 0; i < cN; i++) s.add(types[b.getInt(cO + 32 * i)]);
            return s;
        }

        String str(int off) {
            int p = off;
            while ((b.get(p) & 0x80) != 0) p++;
            p++;
            int end = p;
            while (b.get(end) != 0) end++;
            byte[] raw = new byte[end - p];
            b.get(p, raw);
            return new String(raw, java.nio.charset.StandardCharsets.UTF_8);
        }

        void check(Set<String> defined, int minSdk, Map<String, TreeSet<String>> out) {
            Map<Integer, String> badMethods = new HashMap<>();
            for (int i = 0; i < methods.length; i++) {
                String owner = types[methods[i][0]];
                if (!owner.startsWith("L") || defined.contains(owner)) continue;
                String o = owner.substring(1, owner.length() - 1);
                if (!platform(o)) continue;
                String key = strings[methods[i][2]] + protoSig[methods[i][1]];
                String p = problem(o, key, minSdk);
                if (p != null) badMethods.put(i, p);
            }
            for (int i = 0; i < fields.length; i++) {
                String owner = types[fields[i][0]];
                if (!owner.startsWith("L") || defined.contains(owner)) continue;
                String o = owner.substring(1, owner.length() - 1);
                if (!platform(o)) continue;
                String p = problem(o, strings[fields[i][2]], minSdk);
                if (p != null) out.computeIfAbsent(p, x -> new TreeSet<>());
            }
            for (String t : types) {
                if (!t.startsWith("L") || defined.contains(t)) continue;
                String o = t.substring(1, t.length() - 1);
                if (platform(o) && !clsSince.containsKey(o)) out.computeIfAbsent("MISSING class " + o.replace('/', '.'), x -> new TreeSet<>());
            }
            // who calls: walk every class's code for invoke-* instructions naming a bad method
            int cN = b.getInt(0x60), cO = b.getInt(0x64);
            for (int i = 0; i < cN; i++) {
                int base = cO + 32 * i;
                String cls = types[b.getInt(base)];
                int data = b.getInt(base + 24);
                if (data == 0) continue;
                int[] pos = {data};
                long sf = uleb(pos), inf = uleb(pos), dm = uleb(pos), vm = uleb(pos);
                for (long k = 0; k < sf + inf; k++) { uleb(pos); uleb(pos); }
                for (long k = 0; k < dm + vm; k++) {
                    uleb(pos); uleb(pos);
                    long code = uleb(pos);
                    if (code != 0) scanCode((int) code, badMethods, cls, out);
                }
            }
            for (var p : badMethods.values()) out.computeIfAbsent(p, x -> new TreeSet<>());
        }

        void scanCode(int off, Map<Integer, String> bad, String cls, Map<String, TreeSet<String>> out) {
            int insns = b.getInt(off + 12);
            int start = off + 16;
            int i = 0;
            while (i < insns) {
                int op = b.getShort(start + 2 * i) & 0xffff;
                int opc = op & 0xff;
                int len = width(opc, op, start + 2 * i);
                if ((opc >= 0x6e && opc <= 0x72) || (opc >= 0x74 && opc <= 0x78)) {
                    int m = b.getShort(start + 2 * i + 2) & 0xffff;
                    String p = bad.get(m);
                    if (p != null) out.computeIfAbsent(p, x -> new TreeSet<>()).add(cls.substring(1, cls.length() - 1).replace('/', '.'));
                }
                i += len;
            }
        }

        int width(int opc, int op, int at) {
            if (opc == 0x00) {
                if (op == 0x0100) { int sz = b.getShort(at + 2) & 0xffff; return 4 + sz * 2; }
                if (op == 0x0200) { int sz = b.getShort(at + 2) & 0xffff; return 2 + sz * 4; }
                if (op == 0x0300) { int w = b.getShort(at + 2) & 0xffff; int sz = b.getInt(at + 4); return 4 + (sz * w + 1) / 2; }
                return 1;
            }
            return W[opc];
        }

        long uleb(int[] pos) {
            long r = 0; int s = 0, c;
            do { c = b.get(pos[0]++) & 0xff; r |= (long) (c & 0x7f) << s; s += 7; } while ((c & 0x80) != 0);
            return r;
        }
    }

    // instruction widths in 16-bit units, by opcode (Dalvik formats)
    static final int[] W = new int[256];
    static {
        Arrays.fill(W, 1);
        int[][] two = {{0x02}, {0x05}, {0x08}, {0x13}, {0x15}, {0x16}, {0x19}, {0x1a}, {0x1c}, {0x1f}, {0x20}, {0x22}, {0x23}, {0x29}, {0x2d, 0x3d}, {0x44, 0x6d}, {0x90, 0xaf}, {0xd0, 0xe2}, {0xfe}, {0xff}};
        for (int[] r : two) for (int o = r[0]; o <= (r.length > 1 ? r[1] : r[0]); o++) W[o] = 2;
        int[][] three = {{0x03}, {0x06}, {0x09}, {0x14}, {0x17}, {0x1b}, {0x24, 0x26}, {0x2a}, {0x2b}, {0x2c}, {0x6e, 0x72}, {0x74, 0x78}, {0xfc}, {0xfd}};
        for (int[] r : three) for (int o = r[0]; o <= (r.length > 1 ? r[1] : r[0]); o++) W[o] = 3;
        W[0x18] = 5; W[0x2a] = 3; W[0xfa] = 4; W[0xfb] = 4;
        W[0x28] = 1; W[0x29] = 2;
    }

    static String problem(String o, String key, int minSdk) {
        if (!clsSince.containsKey(o)) return "MISSING class " + o.replace('/', '.');
        Integer s = lookup(o, key, new HashSet<>());
        if (s == null) {
            if (o.equals("java/lang/StringBuilder") || o.equals("java/lang/StringBuffer")) return null;   // AbstractStringBuilder is not in the API list
            return "MISSING " + o.replace('/', '.') + "#" + key;
        }
        if (s > minSdk) return "NEWER api" + s + " " + o.replace('/', '.') + "#" + key;
        return null;
    }

    static boolean platform(String owner) {
        return owner.startsWith("java/") || owner.startsWith("javax/") || owner.startsWith("sun/") || owner.startsWith("com/sun/")
                || owner.startsWith("jdk/") || owner.startsWith("org/w3c/") || owner.startsWith("org/xml/");
    }

    static Integer lookup(String owner, String key, Set<String> seen) {
        if (!seen.add(owner)) return null;
        Integer s = memSince.get(owner + "#" + key);
        if (s != null) return Math.max(s, clsSince.getOrDefault(owner, 1));
        for (String sup : supers.getOrDefault(owner, List.of())) {
            Integer r = lookup(sup, key, seen);
            if (r != null) return r;
        }
        if (!owner.equals("java/lang/Object")) {
            Integer r = memSince.get("java/lang/Object#" + key);
            if (r != null) return r;
        }
        return null;
    }

    static void loadApi(Path p) throws IOException {
        Pattern cls = Pattern.compile("<class name=\"([^\"]+)\"(?:[^>]*?since=\"(\\d+)\")?");
        Pattern mem = Pattern.compile("<(method|field) name=\"([^\"]+)\"(?:[^>]*?since=\"(\\d+)\")?");
        Pattern sup = Pattern.compile("<(extends|implements) name=\"([^\"]+)\"");
        String cur = null; int curSince = 1;
        for (String line : Files.readAllLines(p)) {
            line = line.trim();
            Matcher m;
            if (line.startsWith("<class ")) {
                m = cls.matcher(line); m.find();
                cur = m.group(1); curSince = m.group(2) == null ? 1 : Integer.parseInt(m.group(2));
                if (line.contains("removed=")) { cur = null; continue; }
                clsSince.put(cur, curSince);
            } else if (cur != null && (line.startsWith("<method ") || line.startsWith("<field "))) {
                if (line.contains("removed=")) continue;
                m = mem.matcher(line);
                if (m.find()) memSince.put(cur + "#" + m.group(2).replace("&lt;", "<").replace("&gt;", ">"),
                        m.group(3) == null ? curSince : Integer.parseInt(m.group(3)));
            } else if (cur != null && (line.startsWith("<extends ") || line.startsWith("<implements "))) {
                if (line.contains("removed=")) continue;
                m = sup.matcher(line);
                if (m.find()) supers.computeIfAbsent(cur, x -> new ArrayList<>()).add(m.group(2));
            }
        }
    }
}
