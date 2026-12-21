// Proliferate release signing. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later. Needs only a JDK 17+ (run as a single file: java ReleaseTool.java ...).
//
//   java tools/release/ReleaseTool.java keygen [--dir <folder outside the repository>] [--force]
//        Makes the Ed25519 release key pair. Default folder: %USERPROFILE%\.proliferate-release\
//        proliferate-release-private.key  PRIVATE: back it up (USB stick / password manager); never commit or share it.
//        proliferate-release-public.txt   public: paste the printed "publicKey=..." line into release.properties.
//   java tools/release/ReleaseTool.java sign --zip <zip> --version 0.3.0 --repo account/name --out <latest.json>
//        [--notes <notes.md>] [--key-file <private key>]   (or the key itself in env PROLIFERATE_SIGNING_KEY, for CI)
//        [--public-key <base64>]   (checks the signature against it; default: publicKey from release.properties)
//        Writes latest.json: version, date, notes, url, size, sha256, signature.
//   java tools/release/ReleaseTool.java verify --manifest <latest.json> --zip <zip> [--public-key <base64>]
//
// The signature covers "proliferate-release-v1\n<version>\n<sha256 hex lowercase>" (UTF-8). The app checks the same
// text (bridge/src/mtgar/bridge/Release.java signedMessage): keep the two equal.

import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.LocalDate;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ReleaseTool {
    static final String PRIVATE_FILE = "proliferate-release-private.key", PUBLIC_FILE = "proliferate-release-public.txt";

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            System.out.println("usage: ReleaseTool keygen | sign | verify  (see the comment at the top of ReleaseTool.java)");
            System.exit(2);
        }
        Map<String, String> o = new HashMap<>();
        for (int i = 1; i < args.length; i++) {
            if (!args[i].startsWith("--")) continue;
            boolean flag = i + 1 >= args.length || args[i + 1].startsWith("--");
            o.put(args[i].substring(2), flag ? "true" : args[++i]);
        }
        int code = switch (args[0]) {
            case "keygen" -> keygen(o);
            case "sign" -> sign(o);
            case "verify" -> verify(o);
            default -> { System.out.println("unknown command " + args[0]); yield 2; }
        };
        System.exit(code);
    }

    // ------------------------------------------------------------------ keygen

    static int keygen(Map<String, String> o) throws Exception {
        Path dir = Path.of(o.getOrDefault("dir", Path.of(System.getProperty("user.home"), ".proliferate-release").toString())).toAbsolutePath().normalize();
        Path repo = findRepo();
        if (repo != null && dir.startsWith(repo)) {
            System.out.println("REFUSED: " + dir + " is inside the project folder " + repo + ". The private key must live OUTSIDE it,");
            System.out.println("so it can never be uploaded to GitHub. Use the default (" + Path.of(System.getProperty("user.home"), ".proliferate-release") + ").");
            return 1;
        }
        Path priv = dir.resolve(PRIVATE_FILE), pub = dir.resolve(PUBLIC_FILE);
        if (Files.exists(priv) && !o.containsKey("force")) {
            System.out.println("A key already exists: " + priv);
            System.out.println("Keep using it (players' apps trust only that key). To replace it anyway add --force; then every");
            System.out.println("installed app must be updated by hand once, because it will not trust releases signed with the new key.");
            System.out.println("Its public key: publicKey=" + Files.readString(pub).trim());
            return 1;
        }
        KeyPair kp = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        String privB64 = Base64.getEncoder().encodeToString(kp.getPrivate().getEncoded());
        String pubB64 = Base64.getEncoder().encodeToString(kp.getPublic().getEncoded());
        Files.createDirectories(dir);
        Files.writeString(priv, privB64 + "\n");
        Files.writeString(pub, pubB64 + "\n");
        priv.toFile().setReadable(false, false);
        priv.toFile().setReadable(true, true);
        System.out.println("Made a new release signing key in " + dir);
        System.out.println();
        System.out.println("  PRIVATE key: " + priv);
        System.out.println("     -> back this file up somewhere safe (a USB stick, your password manager). Never put it in the");
        System.out.println("        project folder, never upload it, never send it to anyone. If CI signs releases, add its");
        System.out.println("        contents as the GitHub secret PROLIFERATE_SIGNING_KEY (docs/GITHUB-SETUP.md).");
        System.out.println();
        System.out.println("  Public key (safe to share). Paste this line into release.properties, replacing the publicKey= line:");
        System.out.println();
        System.out.println("publicKey=" + pubB64);
        System.out.println();
        return 0;
    }

    // ------------------------------------------------------------------ sign

    static int sign(Map<String, String> o) throws Exception {
        for (String need : new String[] {"zip", "version", "repo", "out"}) {
            if (!o.containsKey(need)) {
                System.out.println("sign needs --" + need);
                return 2;
            }
        }
        Path zip = Path.of(o.get("zip"));
        String version = o.get("version").replaceFirst("^[vV]", ""), repo = o.get("repo");
        if (!version.matches("\\d{1,6}(\\.\\d{1,6}){0,3}(-[0-9A-Za-z.-]{1,40})?")) {
            System.out.println("not a version: " + version);
            return 2;
        }
        if (!repo.matches("[A-Za-z0-9][A-Za-z0-9-]{0,38}/[A-Za-z0-9._-]{1,100}") || repo.startsWith("OWNER/")) {
            System.out.println("set the real repository (account/name), not " + repo);
            return 2;
        }
        String keyText = System.getenv("PROLIFERATE_SIGNING_KEY");
        if (keyText == null || keyText.isBlank()) {
            Path kf = Path.of(o.getOrDefault("key-file", Path.of(System.getProperty("user.home"), ".proliferate-release", PRIVATE_FILE).toString()));
            if (!Files.exists(kf)) {
                System.out.println("No private key: " + kf + " (run keygen first, or set PROLIFERATE_SIGNING_KEY).");
                return 1;
            }
            keyText = Files.readString(kf);
        }
        PrivateKey key = KeyFactory.getInstance("Ed25519").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(keyText.trim())));
        String sha = sha256(zip);
        long size = Files.size(zip);
        Signature s = Signature.getInstance("Ed25519");
        s.initSign(key);
        s.update(message(version, sha));
        String sig = Base64.getEncoder().encodeToString(s.sign());

        String pub = o.containsKey("public-key") ? o.get("public-key") : publicKeyFromProperties();
        if (pub != null && !pub.isBlank()) {
            if (!check(pub, version, sha, sig)) {
                System.out.println("REFUSED: this private key does not match the publicKey in release.properties.");
                System.out.println("Apps built with that public key would reject this release. Use the matching private key.");
                return 1;
            }
            System.out.println("Signature checked against the public key in the app: OK");
        } else {
            System.out.println("WARNING: release.properties has no publicKey, so apps cannot check (or install) updates yet.");
        }
        String notes = o.containsKey("notes") && Files.exists(Path.of(o.get("notes"))) ? Files.readString(Path.of(o.get("notes"))) : "";
        String name = zip.getFileName().toString();
        String url = "https://github.com/" + repo + "/releases/download/v" + version + "/" + name;
        // 2026-12-20 Mac app: --mac <Proliferate-x.y.z-mac.dmg> adds "mac": {url, size, sha256, signature} (signed the same
        // way: version + the .dmg's SHA-256). The Windows updater reads only the top-level entry; install.sh and the
        // website read this one.
        String macEntry = "";
        if (o.containsKey("mac")) {
            Path dmg = Path.of(o.get("mac"));
            String macSha = sha256(dmg);
            Signature ms = Signature.getInstance("Ed25519");
            ms.initSign(key);
            ms.update(message(version, macSha));
            macEntry = "  \"mac\": {\"url\": " + q("https://github.com/" + repo + "/releases/download/v" + version + "/" + dmg.getFileName())
                    + ", \"size\": " + Files.size(dmg) + ", \"sha256\": " + q(macSha)
                    + ", \"signature\": " + q(Base64.getEncoder().encodeToString(ms.sign())) + "},\n";
        }
        String json = "{\n"
                + "  \"name\": \"Proliferate\",\n"
                + "  \"version\": " + q(version) + ",\n"
                + "  \"date\": " + q(o.getOrDefault("date", LocalDate.now().toString())) + ",\n"
                + "  \"notes\": " + q(notes) + ",\n"
                + "  \"url\": " + q(url) + ",\n"
                + "  \"size\": " + size + ",\n"
                + "  \"sha256\": " + q(sha) + ",\n"
                + "  \"signature\": " + q(sig) + (macEntry.isEmpty() ? "" : ",") + "\n"
                + macEntry.replaceFirst(",\n$", "\n")   // last: readers that take the first "sha256"/"signature" get the zip's
                + "}\n";
        Path out = Path.of(o.get("out"));
        if (out.toAbsolutePath().getParent() != null) Files.createDirectories(out.toAbsolutePath().getParent());
        Files.writeString(out, json);
        System.out.println("Wrote " + out + "  (version " + version + ", " + size + " bytes, sha256 " + sha + ")");
        System.out.println("Download link inside it: " + url);
        System.out.println("Upload BOTH " + name + " and latest.json to the GitHub release tagged v" + version + ".");
        return 0;
    }

    // ------------------------------------------------------------------ verify

    static int verify(Map<String, String> o) throws Exception {
        String m = Files.readString(Path.of(o.get("manifest")));
        String version = field(m, "version"), sha = field(m, "sha256"), sig = field(m, "signature");
        String pub = o.containsKey("public-key") ? o.get("public-key") : publicKeyFromProperties();
        String real = o.containsKey("zip") ? sha256(Path.of(o.get("zip"))) : sha;
        boolean ok = pub != null && sha != null && sha.equalsIgnoreCase(real) && check(pub, version, sha, sig);
        System.out.println(ok ? "OK: " + version + " is signed by the release key and matches the zip." : "BAD: signature or SHA-256 does not match.");
        return ok ? 0 : 1;
    }

    // ------------------------------------------------------------------ helpers

    static byte[] message(String version, String sha) {
        return ("proliferate-release-v1\n" + version + "\n" + sha.toLowerCase()).getBytes(StandardCharsets.UTF_8);
    }

    static boolean check(String pubB64, String version, String sha, String sig) {
        try {
            PublicKey k = KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(pubB64.trim())));
            Signature s = Signature.getInstance("Ed25519");
            s.initVerify(k);
            s.update(message(version, sha));
            return s.verify(Base64.getDecoder().decode(sig));
        } catch (Exception e) {
            return false;
        }
    }

    static String sha256(Path f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = Files.newInputStream(f)) {
            byte[] b = new byte[1 << 16];
            for (int n; (n = in.read(b)) > 0; ) md.update(b, 0, n);
        }
        StringBuilder sb = new StringBuilder();
        for (byte x : md.digest()) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    static String q(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> { }
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        return sb.append('"').toString();
    }

    static String field(String json, String name) {
        Matcher m = Pattern.compile("\"" + name + "\"\\s*:\\s*\"([^\"]*)\"").matcher(json);
        return m.find() ? m.group(1) : null;
    }

    /** The project folder (has version.txt and bridge/), searched from the working folder upwards. */
    static Path findRepo() {
        for (Path d = Path.of("").toAbsolutePath(); d != null; d = d.getParent()) {
            if (Files.exists(d.resolve("version.txt")) && Files.isDirectory(d.resolve("bridge"))) return d;
        }
        return null;
    }

    static String publicKeyFromProperties() {
        Path repo = findRepo();
        if (repo == null || !Files.exists(repo.resolve("release.properties"))) return null;
        try (Reader r = new StringReader(Files.readString(repo.resolve("release.properties")))) {
            Properties p = new Properties();
            p.load(r);
            return p.getProperty("publicKey", "").trim();
        } catch (Exception e) {
            return null;
        }
    }
}
