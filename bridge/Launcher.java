// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

/**
 * One launcher that works the same on Windows, Mac and Linux. It needs only a JDK (17+) and Git.
 * Run it from the mtg-ar folder (the one that contains bridge/ and engine/):
 *
 *   java bridge/Launcher.java check     what's installed, what's missing
 *   java bridge/Launcher.java setup     one time: download Maven, get Forge (pinned commit), build it
 *   java bridge/Launcher.java test      compile the bridge and run all the Java tests
 *   java bridge/Launcher.java live  [flags]   play: e.g.  live --seat1 ws --port 7777
 *   java bridge/Launcher.java client [flags]  test client: e.g. client --url ws://localhost:7777/ --interactive true
 *   java bridge/Launcher.java decks           list the Commander precons Forge ships (use them with --deck1 "Mutant Menace")
 *   java bridge/Launcher.java check-decks     check every precon: all cards known to Forge, legal Commander deck
 *   java bridge/Launcher.java tester          deck tester web page (http://localhost:7778/tester), see tester.bat
 *   java bridge/Launcher.java app             the desktop app (http://127.0.0.1:7778/app/ in an app window), see app.bat
 *   java bridge/Launcher.java test-deck --deck elves.txt --games 20 [--opponents 3 --opp1 random:UG ...]
 *                                            the deck tester without the page (results in results/)
 *   java bridge/Launcher.java check-my-decks  check the deck lists in my-decks/ (unknown cards, legality)
 *   java bridge/Launcher.java card-list       only the list of our own card files (setup writes it too), for the card updates
 *   java bridge/Launcher.java update-cards [--check-only | --rollback | --status]
 *                                            card scripts new/changed in Forge's GitHub (Card-Forge/forge master):
 *                                            download, check against this engine, install (backup + undo)
 *
 * (Java 17 can run a single .java file directly, so there is nothing to compile for this file.)
 */
public class Launcher {
    // The exact Forge version this bridge was built and tested against.
    static final String FORGE_URL = "https://github.com/Card-Forge/forge.git";
    static final String FORGE_COMMIT = "50b6a8fa93451e515a292cabe90690a4a1dbe299";
    static final String MAVEN_VERSION = "3.9.9";
    static final String MAVEN_URL = "https://archive.apache.org/dist/maven/maven-3/" + MAVEN_VERSION
            + "/binaries/apache-maven-" + MAVEN_VERSION + "-bin.zip";
    static final boolean WINDOWS = System.getProperty("os.name").toLowerCase().contains("win");

    static Path root, bridge, forge, tools;

    public static void main(String[] args) throws Exception {
        findRoot();
        String command = args.length == 0 ? "help" : args[0];
        List<String> rest = new ArrayList<>(List.of(args).subList(Math.min(1, args.length), args.length));
        int code = switch (command) {
            case "check" -> check();
            case "setup" -> setup();
            case "patches-fingerprint" -> { System.out.println(patchesFingerprint(root)); yield 0; }   // 0.3.3: tools/package-app.ps1
            case "packed-check" -> packedCheck(cardPatches(), forge.resolve("forge-run/res"));   // 0.3.3: both packaging scripts
            case "pack-cards" -> packCards() == null ? 1 : 0;   // 0.3.3: only the packing (setup and the first start do it too)
            case "card-list" -> writeCardList() ? 0 : 1;   // 0.3.3: only the list of our own card files (setup and packing write it too)
            case "build" -> buildBridge() ? 0 : 1;
            case "test" -> test(rest);
            case "live" -> live(rest);
            case "client" -> client(rest);
            case "decks" -> forgeTool("mtgar.bridge.LiveGame", List.of("--list-decks"));
            case "check-decks" -> forgeTool("mtgar.bridge.DeckCheck", rest.isEmpty() ? List.of("--all") : rest);
            case "tester" -> forgeTool("mtgar.bridge.TesterServer", withFolders(rest,
                    "--page", root.resolve("bridge/web/tester.html").toString()));
            case "app" -> app(rest);
            case "test-deck" -> forgeTool("mtgar.bridge.DeckTester", withFolders(rest));
            case "check-my-decks" -> forgeTool("mtgar.bridge.DeckImport",
                    rest.isEmpty() ? List.of(root.resolve("my-decks").toString()) : absolute(rest));
            case "update-cards" -> updateCards(rest);
            default -> {
                System.out.println("Usage: java bridge/Launcher.java check | setup | build | test | live [flags] | client [flags]"
                        + " | decks | check-decks [deck names] | tester | app | test-deck [flags] | check-my-decks [files]"
                        + " | update-cards [--check-only | --rollback | --status]");
                yield command.equals("help") ? 0 : 2;
            }
        };
        System.exit(code);
    }

    /** The mtg-ar folder is the current folder (or its parent, if you are inside bridge/). */
    static void findRoot() {
        Path cwd = Path.of("").toAbsolutePath();
        if (Files.exists(cwd.resolve("bridge/Launcher.java"))) root = cwd;
        else if (Files.exists(cwd.resolve("Launcher.java")) && Files.isDirectory(cwd.resolve("src"))) root = cwd.getParent();
        else {
            System.out.println("Please run this from the mtg-ar folder (the one with bridge\\ and engine\\ inside).");
            System.exit(2);
        }
        bridge = root.resolve("bridge");
        forge = root.resolve("engine/forge");
        tools = root.resolve("tools");
    }

    // ------------------------------------------------------------------ check

    static int check() throws Exception {
        boolean ok = true;
        String version = System.getProperty("java.version");
        boolean javaOk = Runtime.version().feature() >= 17 && ToolProvider.getSystemJavaCompiler() != null;
        System.out.println((javaOk ? "OK      " : "PROBLEM ") + "Java " + version + " at " + System.getProperty("java.home")
                + (javaOk ? "" : "  -> install Temurin JDK 17 (a JDK, not just a JRE)"));
        ok &= javaOk;
        boolean gitOk = run(List.of("git", "--version"), root, true) == 0;
        System.out.println((gitOk ? "OK      " : "PROBLEM ") + "Git" + (gitOk ? "" : "  -> install Git for Windows"));
        ok &= gitOk;
        System.out.println((Files.exists(mavenCommand()) ? "OK      " : "later   ") + "Maven " + MAVEN_VERSION
                + (Files.exists(mavenCommand()) ? " in tools" : " (setup downloads it)"));
        String commit = Files.exists(forge.resolve(".git")) ? capture(List.of("git", "rev-parse", "HEAD"), forge) : null;
        // R15 coordinator: a Forge folder copied without its .git (source present, no history) is fine as it is
        boolean copied = commit == null && Files.exists(forge.resolve("pom.xml"));
        System.out.println((FORGE_COMMIT.equals(commit) || copied ? "OK      " : "later   ") + "Forge source "
                + (copied ? "present (a copy without git history)"
                : commit == null ? "not downloaded yet (setup does it)" : "at " + commit
                + (FORGE_COMMIT.equals(commit) ? "" : "  (expected " + FORGE_COMMIT + ")")));
        Path jar = forgeJar();
        System.out.println((jar != null ? "OK      " : "later   ") + "Forge built" + (jar != null ? ": " + root.relativize(jar) : " (setup builds it)"));
        return ok ? 0 : 1;
    }

    // ------------------------------------------------------------------ setup

    static int setup() throws Exception {
        if (check() != 0) {
            System.out.println("\nFix the PROBLEM lines above first, then run setup again.");
            return 1;
        }
        // 1. Maven (the build tool Forge uses), downloaded into tools/
        if (!Files.exists(mavenCommand())) {
            System.out.println("\n== Downloading Maven " + MAVEN_VERSION + " ...");
            Files.createDirectories(tools);
            Path zip = tools.resolve("maven.zip");
            HttpResponse<Path> r = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build()
                    .send(HttpRequest.newBuilder(URI.create(MAVEN_URL)).build(), HttpResponse.BodyHandlers.ofFile(zip));
            if (r.statusCode() != 200) throw new IOException("Maven download failed: HTTP " + r.statusCode());
            unzip(zip, tools);
            Files.delete(zip);
            mavenCommand().toFile().setExecutable(true);
        }
        // 2. Forge source code at the pinned commit (only that commit, so the download stays small)
        // R15 coordinator: only download when there is no Forge source at all. A folder copied without .git (pom.xml
        // present) used to trigger a download whose checkout then failed over the existing files.
        if (!Files.exists(forge.resolve(".git")) && !Files.exists(forge.resolve("pom.xml"))) {
            System.out.println("\n== Downloading Forge (commit " + FORGE_COMMIT.substring(0, 8) + ", a few hundred MB) ...");
            Files.createDirectories(forge);
            if (git("init", "-q") != 0 || git("remote", "add", "origin", FORGE_URL) != 0
                    || git("fetch", "--depth", "1", "origin", FORGE_COMMIT) != 0
                    || git("-c", "advice.detachedHead=false", "checkout", "-q", "FETCH_HEAD") != 0) {
                System.out.println("Downloading Forge failed (see the message above). Delete engine\\forge and try again.");
                return 1;
            }
        } else if (Files.exists(forge.resolve(".git"))) {
            String commit = capture(List.of("git", "rev-parse", "HEAD"), forge);
            if (!FORGE_COMMIT.equals(commit)) System.out.println("WARNING: engine/forge is at " + commit + ", not the tested " + FORGE_COMMIT);
        }
        // R15 release (D17): Proliferate's changes to Forge (engine/patches: AI fixes, card scripts), copied over the
        // checkout exactly as the release workflow does. Files already up to date are left alone; when something changed,
        // Forge is rebuilt and the cards are packed again.
        int[] patched = applyEnginePatches();
        if (patched == null) return 1;
        if (patched[1] > 0 || !wrongRecords(cardPatches(), forge.resolve("forge-run/res")).isEmpty()) {
            Files.deleteIfExists(forge.resolve("forge-run/PACKED_FROM.txt"));   // a card script changed, or cardsync.json is about other cards: pack again
        }
        // 3. Build Forge (first time takes several minutes: Maven downloads Forge's libraries)
        // 0.3.3 (hunt: the packages would ship a Forge jar from before the engine patches): the jar's fingerprint of the patch
        // sources (written at each build, checked by tools/package-app.ps1) must match today's; otherwise build again
        String fingerprint = patchesFingerprint(root);
        Path stored = forge.resolve("forge-gui-desktop/target/proliferate-patches.sha256");
        // second line: the jar's own SHA-256 (an older jar put back beside this file passed)
        List<String> built = Files.isRegularFile(stored) ? Files.readAllLines(stored) : List.of();
        boolean stale = built.size() < 2 || !fingerprint.equals(built.get(0).trim()) || forgeJar() == null || !sha256(forgeJar()).equals(built.get(1).trim());
        if (forgeJar() == null || patched[0] > 0 || stale) {
            System.out.println("\n== Building Forge (first time: 3-15 minutes) ...");
            List<String> mvn = new ArrayList<>();
            if (WINDOWS) mvn.addAll(List.of("cmd", "/c"));
            mvn.addAll(List.of(mavenCommand().toString(), "-B", "-q", "-pl", "forge-gui-desktop", "-am", "-DskipTests", "package"));
            if (run(mvn, forge, false) != 0 || forgeJar() == null) {
                System.out.println("The Forge build failed (see the messages above).");
                return 1;
            }
            Files.writeString(stored, fingerprint + "\n" + sha256(forgeJar()) + "\n");
        }
        System.out.println("\n== Building the bridge ...");
        if (!buildBridge()) return 1;
        // 4. Pack the card files into two zips so every start opens a handful of files instead of ~35,000
        if (packCards() == null) return 1;
        if (!writeCardList()) System.out.println("The packed cards don't match engine/patches (java bridge/Launcher.java packed-check lists them).");
        System.out.println("\nSETUP DONE. Next: java bridge/Launcher.java test");
        return 0;
    }

    /**
     * 0.3.3: a fingerprint of the Java patch sources (engine/patches/**\/*.java): SHA-256 over "relative/path\n<sha-256 of the
     * file>\n" for each file in path order. tools/package-app.ps1 computes the same and refuses a jar built without them.
     */
    static String patchesFingerprint(Path root) throws IOException {
        Path patches = root.resolve("engine/patches");
        List<Path> files;
        try (Stream<Path> s = Files.walk(patches)) {
            files = s.filter(f -> Files.isRegularFile(f) && f.toString().endsWith(".java")).sorted(
                    java.util.Comparator.comparing(f -> patches.relativize(f).toString().replace('\\', '/'))).toList();
        }
        StringBuilder all = new StringBuilder();
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            for (Path f : files) all.append(patches.relativize(f).toString().replace('\\', '/')).append('\n')
                    .append(java.util.HexFormat.of().formatHex(md.digest(Files.readAllBytes(f)))).append('\n');
            return java.util.HexFormat.of().formatHex(md.digest(all.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    /**
     * 0.3.3: do the card files a package copies (forge-run/res) hold today's engine/patches? A card script changed after the last
     * "setup" is only in engine/patches: the package would ship the old card, and nothing else notices. Lists what differs, 1 then.
     */
    static int packedCheck(Path patches, Path packed) throws IOException {
        if (!Files.isDirectory(patches)) return 0;
        int files;
        try (Stream<Path> s = Files.walk(patches)) { files = (int) s.filter(Files::isRegularFile).count(); }
        List<String> old = oldCards(patches, packed);
        for (String o : old) System.out.println("   not today's: " + o);
        System.out.println(old.isEmpty() ? "The packed card files hold all " + files + " patched files."
                : old.size() + " of " + files + " patched card files are old in " + packed + ". Run: java bridge/Launcher.java setup (it packs them again).");
        Path list = packed.resolve(CARD_LIST);
        boolean listed = Files.isRegularFile(list) && Files.readString(list).equals(cardList(patches));
        System.out.println(listed ? "The list of our own card files is there (res/" + CARD_LIST + ")."
                : "res/" + CARD_LIST + (Files.exists(list) ? " is not today's" : " is missing") + ": card updates would replace the cards Proliferate repaired. Run: java bridge/Launcher.java setup.");
        List<String> unknown = noEarlierVersion(patches);
        if (!unknown.isEmpty()) System.out.println("No earlier version of these is in " + root.relativize(cardsBefore()) + ": " + String.join(", ", unknown)
                + ". A player's older copy would pass for one changed by hand and stay. Add \"path sha\" (git's hash of the shipped text), or \"# new: path\" if no other text was ever shipped.");
        boolean record = Files.isRegularFile(packed.resolve(CARD_RECORD));
        if (!record) System.out.println("res/" + CARD_RECORD + " is missing: unzipped over an older version, that one's would stay and hold back Forge's updates. Run: java bridge/Launcher.java setup.");
        List<String> records = wrongRecords(patches, packed);
        if (!records.isEmpty()) System.out.println("res/cardsync.json names " + records.size() + " files a card update installed that are not in these cards (" + records.get(0)
                + " ...): players would not get Forge's updates of them. Run: java bridge/Launcher.java setup.");
        return old.isEmpty() && listed && unknown.isEmpty() && record && records.isEmpty() ? 0 : 1;
    }

    /**
     * 0.3.3: files cardsync.json says a card update installed, but packed holds another version or none: CardSync takes such a card for
     * one changed by hand and keeps it. Ours don't matter (CardSync goes by the list). Same bytes, as CardSync compares them.
     */
    static List<String> wrongRecords(Path patches, Path packed) throws IOException {
        List<String> wrong = new ArrayList<>();
        Path record = packed.resolve(CARD_RECORD);
        if (!Files.isRegularFile(record)) return wrong;
        java.util.Map<String, java.util.zip.ZipFile> zips = new java.util.HashMap<>();
        try {
            for (String top : List.of("cardsfolder", "tokenscripts")) {
                Path z = packed.resolve(top + "/cardsfolder.zip");
                if (Files.isRegularFile(z)) zips.put(top, new java.util.zip.ZipFile(z.toFile()));
            }
            // "path": {"sha": "...", "upstream": ...}: only what an update installed (the "kept" ones have no upstream)
            var m = java.util.regex.Pattern.compile("\"((?:cardsfolder|tokenscripts|editions)/[^\"]+)\"\\s*:\\s*\\{\\s*\"sha\"\\s*:\\s*\"([0-9a-f]{40})\"\\s*,\\s*\"upstream\"")
                    .matcher(Files.readString(record));
            while (m.find()) {
                String rel = m.group(1), top = rel.substring(0, rel.indexOf('/'));
                if (Files.isRegularFile(patches.resolve(rel))) continue;
                byte[] have = null;
                if (top.equals("editions")) have = Files.isRegularFile(packed.resolve(rel)) ? Files.readAllBytes(packed.resolve(rel)) : null;
                else {
                    java.util.zip.ZipFile zip = zips.get(top);
                    ZipEntry e = zip == null ? null : zip.getEntry(rel.substring(top.length() + 1));
                    if (e != null) try (InputStream in = zip.getInputStream(e)) { have = in.readAllBytes(); }
                }
                if (have == null || !blobSha(have).equals(m.group(2))) wrong.add(rel);
            }
        } finally {
            for (java.util.zip.ZipFile z : zips.values()) z.close();
        }
        return wrong;
    }

    /** The files of engine/patches/forge-gui/res that packed (forge-run/res) does not hold as they are today. */
    static List<String> oldCards(Path patches, Path packed) throws IOException {
        List<Path> files;
        try (Stream<Path> s = Files.walk(patches)) { files = s.filter(Files::isRegularFile).sorted().toList(); }
        List<String> old = new ArrayList<>();
        java.util.Map<String, java.util.zip.ZipFile> zips = new java.util.HashMap<>();
        try {
            for (Path f : files) {
                String rel = patches.relativize(f).toString().replace('\\', '/'), top = rel.substring(0, Math.max(0, rel.indexOf('/')));
                byte[] have = null;
                if (rel.endsWith(".txt") && (top.equals("cardsfolder") || top.equals("tokenscripts"))) {   // these two are packed (packCards)
                    Path z = packed.resolve(top + "/cardsfolder.zip");
                    if (!zips.containsKey(top)) zips.put(top, Files.isRegularFile(z) ? new java.util.zip.ZipFile(z.toFile()) : null);
                    java.util.zip.ZipFile zip = zips.get(top);
                    ZipEntry e = zip == null ? null : zip.getEntry(rel.substring(top.length() + 1));
                    if (e != null) try (InputStream in = zip.getInputStream(e)) { have = in.readAllBytes(); }
                } else if (Files.isRegularFile(packed.resolve(rel))) have = Files.readAllBytes(packed.resolve(rel));
                if (have == null || !sameText(have, Files.readAllBytes(f))) old.add(rel + (have == null ? " (missing)" : ""));
            }
        } finally {
            for (java.util.zip.ZipFile z : zips.values()) if (z != null) z.close();
        }
        return old;
    }

    // 0.3.3: the list of our own card, token and edition files, for the card updates (CardSync / OurCards in the bridge)
    static final String CARD_LIST = "proliferate-cards.json";
    /** What card updates installed here. A package has one that says "nothing" (packedRecord): unzipped over an older version it replaces that one's. */
    static final String CARD_RECORD = "cardsync.json";
    static final String FRESH = "{\"packed\": true";

    /**
     * The record of freshly packed cards: no card update installed anything. It names the cards Forge's list has that this engine can't
     * use (tools/release/cards-newer-engine.txt, "path|name|why" lines), as the last update's failures are named: the first notice
     * leaves them out, and Settings knows why. Only for the engine that list was made with ("# engine <commit>").
     */
    static String packedRecord() throws IOException {
        Path f = root.resolve("tools/release/cards-newer-engine.txt");
        List<String> lines = Files.isRegularFile(f) ? Files.readAllLines(f) : List.of(), failed = new ArrayList<>();
        if (lines.contains("# engine " + FORGE_COMMIT)) for (String line : lines) {
            String[] p = line.split("\\|", 3);
            if (line.startsWith("#") || p.length < 3) continue;
            failed.add("{\"name\": " + json(p[1]) + ", \"file\": " + json(p[0]) + ", \"error\": " + json(p[2]) + ", \"newerEngine\": true, \"isNew\": false}");
        }
        return FRESH + ", \"files\": {}, \"lastUpdate\": {\"failed\": [" + String.join(",\n", failed) + "]}}\n";
    }

    static Path cardPatches() { return root.resolve("engine/patches/forge-gui/res"); }
    /** "path sha" lines: earlier versions of those files that were shipped (Forge's original, or an older repair). */
    static Path cardsBefore() { return root.resolve("tools/release/card-files-before.txt"); }

    /** The files card updates handle: cards and tokens in any folder, editions only directly in editions/ (as CardSync). */
    static boolean cardFile(String rel) {
        return rel.endsWith(".txt") && (rel.startsWith("cardsfolder/") || rel.startsWith("tokenscripts/") || rel.startsWith("editions/") && rel.indexOf('/', 9) < 0);
    }

    /** cardsBefore() read: path -> hashes. */
    static java.util.TreeMap<String, java.util.TreeSet<String>> earlierHashes() throws IOException {
        java.util.TreeMap<String, java.util.TreeSet<String>> before = new java.util.TreeMap<>();
        if (Files.isRegularFile(cardsBefore())) for (String line : Files.readAllLines(cardsBefore())) {
            int at = line.lastIndexOf(' ');
            if (!line.startsWith("#") && at > 0) before.computeIfAbsent(line.substring(0, at), k -> new java.util.TreeSet<>()).add(line.substring(at + 1).trim());
        }
        return before;
    }

    /** The files of ours without an earlier hash in cardsBefore() and without a "# new: path" line there. */
    static List<String> noEarlierVersion(Path patches) throws IOException {
        java.util.TreeMap<String, java.util.TreeSet<String>> before = earlierHashes();
        List<String> notes = Files.isRegularFile(cardsBefore()) ? Files.readAllLines(cardsBefore()).stream().map(String::strip).toList() : List.of();
        List<String> none = new ArrayList<>();
        for (var e : ownCardFiles(patches).entrySet()) {
            String sha = blobSha(Files.readString(e.getValue()).replace("\r\n", "\n"));
            if (before.getOrDefault(e.getKey(), new java.util.TreeSet<>()).stream().allMatch(sha::equals) && !notes.contains("# new: " + e.getKey())) none.add(e.getKey());
        }
        return none;
    }

    static java.util.TreeMap<String, Path> ownCardFiles(Path patches) throws IOException {
        java.util.TreeMap<String, Path> files = new java.util.TreeMap<>();
        if (Files.isDirectory(patches)) try (Stream<Path> s = Files.walk(patches)) {
            for (Path f : (Iterable<Path>) s.filter(Files::isRegularFile)::iterator) {
                String rel = patches.relativize(f).toString().replace('\\', '/');
                if (cardFile(rel)) files.put(rel, f);
            }
        }
        return files;
    }

    /** The list's text, always the same for the same files: path, git's blob hash, earlier hashes and the text (LF line ends). */
    static String cardList(Path patches) throws IOException {
        java.util.TreeMap<String, java.util.TreeSet<String>> before = earlierHashes();
        StringBuilder sb = new StringBuilder("{\"version\": 1, \"files\": {");
        String comma = "\n";
        for (var e : ownCardFiles(patches).entrySet()) {
            String text = Files.readString(e.getValue()).replace("\r\n", "\n"), sha = blobSha(text);   // readString: fails on a file that isn't UTF-8
            java.util.TreeSet<String> old = before.getOrDefault(e.getKey(), new java.util.TreeSet<>());
            old.remove(sha);
            sb.append(comma).append(json(e.getKey())).append(": {\"sha\": \"").append(sha).append("\", \"before\": [")
                    .append(String.join(", ", old.stream().map(Launcher::json).toList())).append("], \"text\": ").append(json(text)).append('}');
            comma = ",\n";
        }
        return sb.append("\n}}\n").toString();
    }

    /** Writes the list beside the packed cards, if those are today's; else no list (packed-check then stops a package). And the record, if there is none. */
    static boolean writeCardList() throws IOException {
        Path packed = forge.resolve("forge-run/res"), list = packed.resolve(CARD_LIST);
        if (!Files.isDirectory(cardPatches()) || !Files.isDirectory(packed)) return false;
        Path record = packed.resolve(CARD_RECORD);
        String have = Files.exists(record) ? Files.readString(record) : "{}", fresh = packedRecord();
        if (!have.equals(fresh) && (have.isBlank() || have.strip().equals("{}") || have.startsWith(FRESH))) Files.writeString(record, fresh);   // never over an update's
        if (!oldCards(cardPatches(), packed).isEmpty()) {
            Files.deleteIfExists(list);
            return false;
        }
        String text = cardList(cardPatches());
        if (!Files.isRegularFile(list) || !Files.readString(list).equals(text)) {
            Path tmp = Files.writeString(list.resolveSibling(CARD_LIST + "." + ProcessHandle.current().pid() + ".tmp"), text);   // builds share this folder: never half a list
            try { Files.move(tmp, list, StandardCopyOption.REPLACE_EXISTING); } finally { Files.deleteIfExists(tmp); }   // no stray half in a package
        }
        return true;
    }

    /** Git's hash of a text file. */
    static String blobSha(String text) throws IOException { return blobSha(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)); }

    static String blobSha(byte[] b) throws IOException {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-1");
            md.update(("blob " + b.length + "\0").getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            return java.util.HexFormat.of().formatHex(md.digest(b));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    static String json(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            if (c == '"' || c == '\\') sb.append('\\').append(c);
            else if (c == '\n') sb.append("\\n");
            else if (c < ' ') sb.append(String.format("\\u%04x", (int) c));
            else sb.append(c);
        }
        return sb.append('"').toString();
    }

    /** setup is about to replace a card file: its version goes into cardsBefore() (a tracked file: commit it), once. */
    static void rememberBefore(String rel, Path old, Path now) throws IOException {
        if (!rel.startsWith("forge-gui/res/") || !cardFile(rel.substring(14)) || !Files.isRegularFile(old)
                || sameText(Files.readAllBytes(old), Files.readAllBytes(now))) return;
        String line = rel.substring(14) + " " + blobSha(new String(Files.readAllBytes(old), java.nio.charset.StandardCharsets.UTF_8).replace("\r\n", "\n"));
        String have = Files.isRegularFile(cardsBefore()) ? Files.readString(cardsBefore()) : "";
        if (have.lines().anyMatch(line::equals)) return;
        Files.createDirectories(cardsBefore().getParent());
        Files.writeString(cardsBefore(), have + (have.isEmpty() || have.endsWith("\n") ? "" : "\n") + line + "\n");
        System.out.println("   " + root.relativize(cardsBefore()) + ": added " + line + " (commit it)");
    }

    private static boolean sameText(byte[] a, byte[] b) {   // a checkout may turn LF into CRLF
        java.nio.charset.Charset c = java.nio.charset.StandardCharsets.ISO_8859_1;
        return new String(a, c).replace("\r", "").equals(new String(b, c).replace("\r", ""));
    }

    static String sha256(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[1 << 16];
            for (int n; (n = in.read(buf)) > 0; ) md.update(buf, 0, n);
            return java.util.HexFormat.of().formatHex(md.digest());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    /**
     * R15 release (D17): copies engine/patches/** (except its README.md) over engine/forge, like the release workflow's
     * "Apply Proliferate's engine patches" step. Returns {Java files changed, card scripts or other files changed}, or
     * null when a file could not be copied.
     */
    static int[] applyEnginePatches() {
        Path patches = root.resolve("engine/patches");
        int[] changed = {0, 0};
        if (!Files.isDirectory(patches)) return changed;
        try (Stream<Path> s = Files.walk(patches)) {
            for (Path p : (Iterable<Path>) s.filter(Files::isRegularFile)::iterator) {
                Path rel = patches.relativize(p);
                if (rel.getNameCount() == 1 && rel.toString().equalsIgnoreCase("README.md")) continue;
                Path to = forge.resolve(rel.toString());
                if (Files.isRegularFile(to) && java.util.Arrays.equals(Files.readAllBytes(to), Files.readAllBytes(p))) continue;
                rememberBefore(rel.toString().replace('\\', '/'), to, p);   // 0.3.3
                Files.createDirectories(to.getParent());
                Files.copy(p, to, StandardCopyOption.REPLACE_EXISTING);
                changed[rel.toString().endsWith(".java") ? 0 : 1]++;
            }
        } catch (IOException e) {
            System.out.println("Applying engine/patches failed: " + e);
            return null;
        }
        if (changed[0] + changed[1] > 0) System.out.println("\n== Applied engine/patches: " + changed[0] + " Java file(s), "
                + changed[1] + " other file(s) (Proliferate's AI fixes and card scripts)");
        return changed;
    }

    static int git(String... args) throws Exception {
        List<String> cmd = new ArrayList<>(List.of("git", "-c", "core.longpaths=true"));
        cmd.addAll(List.of(args));
        return run(cmd, forge, false);
    }

    static Path mavenCommand() {
        return tools.resolve("apache-maven-" + MAVEN_VERSION).resolve("bin").resolve(WINDOWS ? "mvn.cmd" : "mvn");
    }

    static Path forgeJar() throws IOException {
        Path target = forge.resolve("forge-gui-desktop/target");
        if (!Files.isDirectory(target)) return null;
        try (Stream<Path> s = Files.list(target)) {
            return s.filter(p -> p.getFileName().toString().endsWith("-jar-with-dependencies.jar")).findFirst().orElse(null);
        }
    }

    static void unzip(Path zip, Path into) throws IOException {
        try (ZipInputStream in = new ZipInputStream(Files.newInputStream(zip))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                Path out = into.resolve(e.getName()).normalize();
                if (!out.startsWith(into)) continue;   // ignore odd paths
                if (e.isDirectory()) Files.createDirectories(out);
                else {
                    Files.createDirectories(out.getParent());
                    Files.copy(in, out, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    // ------------------------------------------------------------------ build / test / play

    /**
     * Where the bridge is compiled to: bridge/build, or PROLIFERATE_BUILD_DIR when set (R14: parallel QA runs each get
     * their own folder, so one run's compile never swaps classes under another run's tests).
     */
    static Path buildDir() {
        String d = System.getenv("PROLIFERATE_BUILD_DIR");
        return d == null || d.isBlank() ? bridge.resolve("build") : Path.of(d).toAbsolutePath();
    }

    /** Compile bridge/src and bridge/test into bridge/build (a few seconds). */
    static boolean buildBridge() throws Exception {
        Path jar = forgeJar();
        if (jar == null) {
            System.out.println("Forge is not built yet. Run: java bridge/Launcher.java setup");
            return false;
        }
        // a test build with its own folder holds engine patches compiled ahead of the jar: a class they add is only there
        String cp = (System.getenv("PROLIFERATE_BUILD_DIR") == null ? "" : buildDir() + java.io.File.pathSeparator) + jar;
        List<String> args = new ArrayList<>(List.of("-d", buildDir().toString(), "-cp", cp,
                "-encoding", "UTF-8", "-nowarn"));
        for (String dir : List.of("src", "test")) {
            if (!Files.isDirectory(bridge.resolve(dir))) continue;
            try (Stream<Path> s = Files.walk(bridge.resolve(dir))) {
                s.filter(p -> p.toString().endsWith(".java")).forEach(p -> args.add(p.toString()));
            }
        }
        Files.createDirectories(buildDir());
        Files.createDirectories(bridge.resolve("out"));
        JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
        boolean ok = javac.run(null, null, null, args.toArray(new String[0])) == 0;
        if (!ok) System.out.println("Compiling the bridge failed (see above).");
        return ok;
    }

    static int test(List<String> names) throws Exception {
        if (!buildBridge()) return 1;
        // one Forge log per build folder, so parallel runs do not write over each other
        Path log = bridge.resolve(buildDir().equals(bridge.resolve("build")) ? "out/test-live-forge.log"
                : "out/test-live-forge-" + buildDir().getFileName() + ".log");
        List<String> cmd = javaCommand("mtgar.bridge.LiveTests");
        cmd.add(bridge.toString());
        cmd.addAll(names);
        System.out.println("Running tests (Forge's own messages go to " + root.relativize(log) + ") ...");
        ProcessBuilder pb = new ProcessBuilder(cmd).directory(forgeCwd().toFile());
        pb.redirectOutput(ProcessBuilder.Redirect.INHERIT).redirectError(log.toFile());
        return pb.start().waitFor();
    }

    static int live(List<String> flags) throws Exception {
        if (!buildBridge()) return 1;
        List<String> cmd = javaCommand("mtgar.bridge.LiveGame");
        if (!flags.contains("--decks")) cmd.addAll(List.of("--decks", root.resolve("engine/decks").toString()));
        if (!flags.contains("--page")) cmd.addAll(List.of("--page", root.resolve("bridge/web/window.html").toString()));
        for (int i = 0; i < flags.size(); i++) {
            String f = flags.get(i);
            cmd.add(f);
            // file paths are relative to where you ran the launcher, but Forge runs from its own folder
            if ((f.equals("--state") || f.equals("--decks")) && i + 1 < flags.size()) {
                cmd.add(Path.of(flags.get(++i)).toAbsolutePath().toString());
            }
        }
        return new ProcessBuilder(cmd).directory(forgeCwd().toFile()).inheritIO().start().waitFor();
    }

    /** Run one of the bridge's Java tools from Forge's folder (where res/ is). */
    static int forgeTool(String mainClass, List<String> args) throws Exception {
        if (!buildBridge()) return 1;
        List<String> cmd = javaCommand(mainClass);
        cmd.addAll(args);
        return new ProcessBuilder(cmd).directory(forgeCwd().toFile()).inheritIO().start().waitFor();
    }

    /**
     * The deck tester's folders: my-decks/ (your lists) and results/ in the mtg-ar folder. Forge runs from its own
     * folder, so every path is made absolute here.
     */
    static List<String> withFolders(List<String> flags, String... more) {
        List<String> out = absolute(flags);
        if (!flags.contains("--my-decks")) out.addAll(List.of("--my-decks", root.resolve("my-decks").toString()));
        if (!flags.contains("--results")) out.addAll(List.of("--results", root.resolve("results").toString()));
        out.addAll(List.of(more));
        return out;
    }

    /** Arguments that are existing files (relative to where you ran this) become absolute paths. */
    static List<String> absolute(List<String> args) {
        List<String> out = new ArrayList<>();
        for (String a : args) {
            boolean file = !a.startsWith("--") && Files.exists(Path.of(a));
            out.add(file ? Path.of(a).toAbsolutePath().toString() : a);
        }
        return out;
    }

    /**
     * The desktop app: the deck tester's server with the app routes (TesterServer --app true, same flags as tester),
     * then http://127.0.0.1:<port>/app/ in an Edge or Chrome "app window" (no browser bars), else the default browser.
     * --open-window false = don't open a window. Stops when the server stops (close the console window).
     */
    static int app(List<String> flags) throws Exception {
        if (!buildBridge()) return 1;
        List<String> rest = new ArrayList<>(flags);
        boolean open = true;
        for (String flag : List.of("--open-window", "--open")) {   // "--open false" is accepted too (R8: it used to be ignored)
            int i = rest.indexOf(flag);
            if (i >= 0 && i + 1 < rest.size()) {
                open = Boolean.parseBoolean(rest.get(i + 1));
                rest.remove(i + 1);
                rest.remove(i);
            }
        }
        if (rest.contains("--quiet")) open = false;   // test servers never open a window
        int pi = rest.indexOf("--prefs");   // Round 9: the settings mirror; Forge runs from its own folder, so make it absolute
        if (pi >= 0 && pi + 1 < rest.size()) rest.set(pi + 1, Path.of(rest.get(pi + 1)).toAbsolutePath().toString());
        String port = rest.contains("--port") && rest.indexOf("--port") + 1 < rest.size() ? rest.get(rest.indexOf("--port") + 1) : "7778";
        List<String> cmd = javaCommand("mtgar.bridge.TesterServer");
        cmd.addAll(withFolders(rest, "--page", root.resolve("bridge/web/tester.html").toString(), "--app", "true"));
        if (!rest.contains("--idle-exit-seconds")) cmd.addAll(List.of("--idle-exit-seconds", "150"));   // the server exits when the window has been closed a while
        Process server = new ProcessBuilder(cmd).directory(forgeCwd().toFile()).inheritIO().start();
        String url = "http://127.0.0.1:" + port + "/app/";
        if (open) {
            HttpClient http = HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(2)).build();
            boolean up = false;
            for (int t = 0; t < 120 && server.isAlive() && !up; t++) {   // wait (up to a minute) until the server answers
                try {
                    up = http.send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.discarding()).statusCode() < 500;
                } catch (IOException e) {
                    Thread.sleep(500);
                }
            }
            if (up) openAppWindow(url, prefsFile(rest));
        }
        return server.waitFor();
    }

    /** Where the app server mirrors the page's settings: --prefs, else prefs.json next to the decks folder (as TesterServer). */
    static Path prefsFile(List<String> flags) {
        int i = flags.indexOf("--prefs");
        if (i >= 0 && i + 1 < flags.size()) return Path.of(flags.get(i + 1)).toAbsolutePath();
        int d = flags.indexOf("--my-decks");
        Path decks = d >= 0 && d + 1 < flags.size() ? Path.of(flags.get(d + 1)).toAbsolutePath() : root.resolve("my-decks");
        return decks.getParent() == null ? decks.resolve("prefs.json") : decks.getParent().resolve("prefs.json");
    }

    /**
     * Open url as an app window: Edge, then Chrome (--app=url), else the default browser. Round 9: once the settings
     * mirror (prefsFile) exists, in the app's own profile (%LOCALAPPDATA%\Proliferate\window-profile), so the window is its
     * own browser process and the autoplay switch applies (same as ProliferateMain.Launcherless; see there).
     */
    static void openAppWindow(String url, Path prefsFile) {
        List<String> browsers = new ArrayList<>();
        if (WINDOWS) {
            for (String env : List.of("ProgramFiles(x86)", "ProgramFiles", "LOCALAPPDATA")) {
                String base = System.getenv(env);
                if (base == null) continue;
                browsers.add(base + "/Microsoft/Edge/Application/msedge.exe");
            }
            for (String env : List.of("ProgramFiles", "ProgramFiles(x86)", "LOCALAPPDATA")) {
                String base = System.getenv(env);
                if (base == null) continue;
                browsers.add(base + "/Google/Chrome/Application/chrome.exe");
            }
        } else {
            browsers.addAll(List.of("/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge",
                    "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome",
                    "/usr/bin/microsoft-edge", "/usr/bin/google-chrome", "/usr/bin/chromium", "/usr/bin/chromium-browser"));
        }
        for (String b : browsers) {
            if (!Files.isRegularFile(Path.of(b))) continue;
            try {
                List<String> cmd = new ArrayList<>(List.of(b, "--app=" + url, "--window-size=1440,900", "--autoplay-policy=no-user-gesture-required"));
                String local = System.getenv("LOCALAPPDATA");
                if (local != null && !local.isBlank() && prefsFile != null && Files.isRegularFile(prefsFile)
                        && System.getenv("PROLIFERATE_SHARED_PROFILE") == null) {
                    cmd.add("--user-data-dir=" + Path.of(local, "Proliferate", "window-profile"));
                    cmd.addAll(List.of("--no-first-run", "--no-default-browser-check", "--disable-sync", "--disable-background-mode",
                            "--disable-features=msEdgeWelcomePage,msImplicitSignin,SigninIntercept"));
                }
                new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
                System.out.println("Opened the app window (" + Path.of(b).getFileName() + "): " + url);
                return;
            } catch (IOException e) {
                // try the next browser
            }
        }
        try {
            if (java.awt.Desktop.isDesktopSupported() && java.awt.Desktop.getDesktop().isSupported(java.awt.Desktop.Action.BROWSE)) {
                java.awt.Desktop.getDesktop().browse(URI.create(url));
                return;
            }
        } catch (Exception | Error e) {
            // no desktop: fall through
        }
        System.out.println("Open " + url + " in your browser.");
    }

    /**
     * Card updates (bridge/src/mtgar/bridge/CardSync.java): check Forge's GitHub for new/changed card scripts, then
     * download, validate against this engine and install them (backup in engine/forge/forge-run/backups/cards-*).
     * The update runs in its own Java process (it loads Forge to validate, which keeps the card zip open), so the
     * staged files are moved into place by a second short process afterwards (or at the app's next start).
     */
    static int updateCards(List<String> flags) throws Exception {
        int code = forgeTool("mtgar.bridge.CardSync", flags);
        if (flags.contains("--check-only") || flags.contains("--status")) return code;
        List<String> cmd = javaCommand("mtgar.bridge.CardSync");
        cmd.add("--apply-pending");
        int applied = new ProcessBuilder(cmd).directory(forgeCwd().toFile()).inheritIO().start().waitFor();
        if (applied != 0) System.out.println("The new card files are staged and go in when the app next starts (close the app first).");
        return code;
    }

    static int client(List<String> flags) throws Exception {
        if (!buildBridge()) return 1;
        List<String> cmd = javaCommand("mtgar.bridge.Client");
        cmd.addAll(flags);
        return new ProcessBuilder(cmd).inheritIO().start().waitFor();
    }

    /** "java -cp bridge/build;forge.jar <mainClass>" using the same Java that runs this launcher. */
    static List<String> javaCommand(String mainClass) throws IOException {
        String java = Path.of(System.getProperty("java.home"), "bin", WINDOWS ? "java.exe" : "java").toString();
        String cp = buildDir() + File.pathSeparator + forgeJar();
        return new ArrayList<>(List.of(java, "-Xmx4096m", "-Dio.netty.tryReflectionSetAccessible=true",
                "-Dfile.encoding=UTF-8", "-cp", cp, mainClass));
    }

    // ------------------------------------------------------------------ fast startup

    /**
     * Forge reads ~35,000 small card files at every start (slow on Windows: the virus scanner checks each one).
     * Forge's own release builds solve this with res/cardsfolder/cardsfolder.zip, which Forge's CardStorageReader
     * reads instead (it reads loose .txt files too, so the zip must sit in a folder WITHOUT them). So, once, we
     * build that release-style folder: engine/forge/forge-run/ = a copy of forge-gui/res, but with the card
     * scripts and token scripts each packed into one cardsfolder.zip. Forge then runs from there.
     * Same files, same content, nothing in Forge changed. Rebuilt automatically when the Forge commit changes.
     */
    static Path packCards() throws IOException {
        Path run = forge.resolve("forge-run");
        Path marker = run.resolve("PACKED_FROM.txt");
        String commit = capture(List.of("git", "rev-parse", "HEAD"), forge);
        if (Files.exists(marker) && Files.readString(marker).startsWith(commit + "\n")) {   // already done
            try {
                writeCardList();   // 0.3.3: every time: it also follows card-files-before.txt, which GitHub's cache of this folder knows nothing of
            } catch (IOException e) {   // another build has it open: packed-check says so if it matters
                System.out.println("Could not write res/" + CARD_LIST + " (" + e.getMessage() + ").");
            }
            return run;
        }
        System.out.println("\n== One time: packing Forge's card files into zips for a fast start (a minute or two) ...");
        long start = System.currentTimeMillis();
        Path gui = forge.resolve("forge-gui"), res = gui.resolve("res");
        Files.deleteIfExists(marker);
        // 0.3.3: packed afresh, no card update is in these zips (0.3.2 shipped such a record: updates were held back). It says so
        // instead of missing: unzipped over 0.3.2 it replaces that one's.
        Files.createDirectories(run.resolve("res"));
        Files.writeString(run.resolve("res").resolve(CARD_RECORD), packedRecord());
        // a) everything in res/ except the card and token scripts (and Forge's separate Adventure game, unused here)
        int copied = 0;
        try (Stream<Path> files = Files.walk(res)) {
            for (Path f : (Iterable<Path>) files.filter(Files::isRegularFile)::iterator) {
                String rel = res.relativize(f).toString().replace('\\', '/');
                if (rel.startsWith("cardsfolder/") || rel.startsWith("tokenscripts/") || rel.startsWith("adventure/")) continue;
                Path to = run.resolve("res").resolve(rel);
                // already copied earlier: same bytes (2026-12-17: it compared sizes only, so a same-size edit of a res
                // file, e.g. one name swapped in a format's ban list, never reached forge-run)
                if (Files.exists(to) && Files.size(to) == Files.size(f) && Files.mismatch(to, f) == -1L) continue;
                Files.createDirectories(to.getParent());
                Files.copy(f, to, StandardCopyOption.REPLACE_EXISTING);
                copied++;
            }
        }
        // b) the two zips, the same way Forge's installer builds them (fast compression)
        int cards = zipTxtFiles(res.resolve("cardsfolder"), run.resolve("res/cardsfolder/cardsfolder.zip"));
        int tokens = zipTxtFiles(res.resolve("tokenscripts"), run.resolve("res/tokenscripts/cardsfolder.zip"));
        Files.writeString(marker, commit + "\n" + cards + " card scripts, " + tokens + " token scripts\n");
        writeCardList();   // 0.3.3
        System.out.printf("   packed %d card + %d token scripts, copied %d other files in %d s%n",
                cards, tokens, copied, (System.currentTimeMillis() - start) / 1000);
        return run;
    }

    /** Put every .txt file under dir into zip (paths relative to dir). Returns how many. */
    static int zipTxtFiles(Path dir, Path zip) throws IOException {
        Files.createDirectories(zip.getParent());
        Path tmp = zip.resolveSibling(zip.getFileName() + ".tmp");
        int n = 0;
        try (Stream<Path> files = Files.walk(dir);
             java.util.zip.ZipOutputStream out = new java.util.zip.ZipOutputStream(Files.newOutputStream(tmp))) {
            out.setLevel(1);
            for (Path f : (Iterable<Path>) files.filter(p -> p.toString().endsWith(".txt")).sorted()::iterator) {
                out.putNextEntry(new ZipEntry(dir.relativize(f).toString().replace('\\', '/')));
                Files.copy(f, out);
                out.closeEntry();
                n++;
            }
        }
        Files.move(tmp, zip, StandardCopyOption.REPLACE_EXISTING);
        return n;
    }

    /** The folder Forge runs from: the packed one (built on first use), or forge-gui if packing failed. */
    static Path forgeCwd() {
        try {
            return packCards();
        } catch (IOException e) {
            System.out.println("Could not pack the card files (" + e.getMessage() + "); starting the slow way.");
            return forge.resolve("forge-gui");
        }
    }

    // ------------------------------------------------------------------ helpers

    static int run(List<String> cmd, Path dir, boolean quiet) {
        try {
            ProcessBuilder pb = new ProcessBuilder(cmd).directory(dir.toFile());
            pb.environment().put("JAVA_HOME", System.getProperty("java.home"));   // Maven needs this
            if (quiet) pb.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD);
            else pb.inheritIO();
            return pb.start().waitFor();
        } catch (IOException | InterruptedException e) {
            if (!quiet) System.out.println("Could not run " + cmd.get(0) + ": " + e.getMessage());
            return -1;
        }
    }

    static String capture(List<String> cmd, Path dir) {
        try {
            Process p = new ProcessBuilder(cmd).directory(dir.toFile()).redirectErrorStream(true).start();
            try (InputStream in = p.getInputStream()) {
                String out = new String(in.readAllBytes()).trim();
                return p.waitFor() == 0 ? out : null;
            }
        } catch (IOException | InterruptedException e) {
            return null;
        }
    }
}
