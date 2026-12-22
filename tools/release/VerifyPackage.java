// Proliferate: check a FINISHED package (Windows zip, Store .msix, or an unpacked folder) for the engine patches.
// Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
//
// 0.3.3 (release review: the packages would have shipped a Forge jar built before engine/patches): run on the finished files,
// never on the dev folder:
//     java tools/release/VerifyPackage.java dist/Proliferate-0.3.3-windows.zip
//     java tools/release/VerifyPackage.java dist/Proliferate.msix
// tools/package-app.ps1 -Zip, package-store.ps1, package-mac.sh and release/make-release.ps1 run it themselves and stop when it fails.
// --friends / --store: the build this package should be (a .msix is always the Store's; default: the public one).
// Checks:
//   1. every class compiled from engine/patches/**/*.java, inner classes included, is in the packaged forge.jar with the same
//      bytecode (compared with `javap -c -p`, constant-pool numbers ignored, so debug info and compiler details don't matter) and texts;
//   2. every card script in engine/patches/forge-gui/res/cardsfolder is in the packaged cardsfolder.zip with the same text,
//      and engine/patches/forge-gui/res/formats/** is in the package's res/formats with the same text.
//   3. app/bridge.jar: version.txt and the release notes are this checkout's, online=off (on with --friends), store=on only for the Store.
// Prints one line per item and "PACKAGE OK" / "PACKAGE NOT OK"; exit code 0 / 1.

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.spi.ToolProvider;
import java.util.stream.*;
import java.util.zip.*;

public class VerifyPackage {
    public static void main(String[] args) throws Exception {
        List<String> files = Arrays.stream(args).filter(a -> !a.startsWith("--")).toList();
        boolean friends = List.of(args).contains("--friends");
        if (files.size() != 1) { System.out.println("usage: java tools/release/VerifyPackage.java <package.zip|.msix|folder> [--friends | --store]"); System.exit(2); }
        boolean msix = files.get(0).toLowerCase().endsWith(".msix"), store = msix || List.of(args).contains("--store");
        Path root = checkout(Paths.get("").toAbsolutePath());
        if (root == null) { System.out.println("run from inside the Proliferate checkout (engine/patches not found)"); System.exit(2); }
        Path patches = root.resolve("engine/patches");
        Path tmp = Files.createTempDirectory("verify-package");
        Path pkg = Paths.get(files.get(0)).toAbsolutePath();
        int bad = 0;

        // the package's files: forge.jar, cardsfolder.zip, res/formats/** (by path suffix, so any layout works)
        Map<String, byte[]> wanted = new HashMap<>();
        Path bridge = tmp.resolve("bridge.jar"), jar = tmp.resolve("forge.jar"), cards = tmp.resolve("cardsfolder.zip");
        Map<String, byte[]> formats = new TreeMap<>();
        if (Files.isDirectory(pkg)) {
            try (Stream<Path> s = Files.walk(pkg)) {
                for (Path p : s.filter(Files::isRegularFile).toList()) take(pkg.relativize(p).toString().replace('\\', '/'), () -> Files.readAllBytes(p), bridge, jar, cards, formats);
            }
        } else {
            try (ZipFile z = new ZipFile(pkg.toFile())) {
                for (ZipEntry e : Collections.list(z.entries())) if (!e.isDirectory()) take(msix ? percent(e.getName()) : e.getName(), () -> z.getInputStream(e).readAllBytes(), bridge, jar, cards, formats);
            }
        }
        if (!Files.exists(jar)) { System.out.println("MISSING  forge.jar in the package"); System.out.println("PACKAGE NOT OK"); System.exit(1); }

        bad += bridgeJar(bridge, root, friends, store);
        int different = 0;

        // 1. classes: compile the patch sources against the packaged jar, compare each class file's code
        List<Path> sources;
        try (Stream<Path> s = Files.walk(patches)) { sources = s.filter(p -> p.toString().endsWith(".java")).sorted().toList(); }
        Path out = Files.createDirectories(tmp.resolve("classes"));
        // -g as Maven builds them: without it javac drops the stores of constant locals, and a good class looked different
        List<String> jc = new ArrayList<>(List.of("-g", "-nowarn", "-encoding", "UTF-8", "-cp", jar.toString(), "-d", out.toString()));
        for (Path p : sources) jc.add(p.toString());
        int rc = javax.tools.ToolProvider.getSystemJavaCompiler().run(null, null, System.err, jc.toArray(String[]::new));
        if (rc != 0) { System.out.println("FAILED   the patch sources don't compile against the packaged forge.jar"); System.out.println("PACKAGE NOT OK"); System.exit(1); }
        List<Path> compiled;
        try (Stream<Path> s = Files.walk(out)) { compiled = s.filter(p -> p.toString().endsWith(".class")).sorted().toList(); }
        int classes = 0;
        try (ZipFile fj = new ZipFile(jar.toFile())) {
            for (Path c : compiled) {
                String entry = out.relativize(c).toString().replace('\\', '/');
                ZipEntry e = fj.getEntry(entry);
                classes++;
                if (e == null) { System.out.println("MISSING  " + entry); bad++; continue; }
                Path packed = tmp.resolve("packed").resolve(entry);
                Files.createDirectories(packed.getParent());
                Files.write(packed, fj.getInputStream(e).readAllBytes());
                String a = code(c), b = code(packed);
                if (a.equals(b)) System.out.println("OK       " + entry);
                else { System.out.println("DIFFERENT " + entry + " (the packaged class is not built from today's patch)"); bad++; different++; }
            }
        }

        // 2. card scripts and formats: same text (line endings ignored)
        int scripts = 0;
        Map<String, byte[]> zipped = new HashMap<>();
        if (Files.exists(cards)) try (ZipFile cz = new ZipFile(cards.toFile())) {
            for (ZipEntry e : Collections.list(cz.entries())) if (!e.isDirectory()) zipped.put(e.getName(), cz.getInputStream(e).readAllBytes());
        }
        Path cardDir = patches.resolve("forge-gui/res/cardsfolder"), fmtDir = patches.resolve("forge-gui/res/formats");
        if (Files.isDirectory(cardDir)) try (Stream<Path> s = Files.walk(cardDir)) {
            for (Path p : s.filter(f -> f.toString().endsWith(".txt")).sorted().toList()) {
                String rel = cardDir.relativize(p).toString().replace('\\', '/');
                scripts++;
                byte[] got = zipped.get(rel);
                if (got == null) { System.out.println("MISSING  card script " + rel + " (not in the packaged cardsfolder.zip)"); bad++; }
                else if (!text(got).equals(text(Files.readAllBytes(p)))) { System.out.println("DIFFERENT card script " + rel); bad++; }
                else System.out.println("OK       card script " + rel);
            }
        }
        if (Files.isDirectory(fmtDir)) try (Stream<Path> s = Files.walk(fmtDir)) {
            for (Path p : s.filter(Files::isRegularFile).sorted().toList()) {
                String rel = fmtDir.relativize(p).toString().replace('\\', '/');
                scripts++;
                byte[] got = formats.get(rel);
                if (got == null) { System.out.println("MISSING  res/formats/" + rel); bad++; }
                else if (!text(got).equals(text(Files.readAllBytes(p)))) { System.out.println("DIFFERENT res/formats/" + rel); bad++; }
                else System.out.println("OK       res/formats/" + rel);
            }
        }
        System.out.println(classes + " patched classes, " + scripts + " scripts / format files checked in " + pkg.getFileName() + ": " + bad + " problem(s)");
        if (different > 0) System.out.println("If you are sure the engine jar is built from today's engine/patches: classes compiled without -g, or from sources with other line\n"
                + "endings, also look different here. Build it the usual way (java bridge/Launcher.java setup), then package again.");
        System.out.println(bad == 0 ? "PACKAGE OK" : "PACKAGE NOT OK");
        System.exit(bad == 0 ? 0 : 1);
    }

    interface Bytes { byte[] get() throws IOException; }

    /** Keep what the checks need: the forge.jar, the cardsfolder.zip and res/formats/** of the package. */
    static void take(String name, Bytes bytes, Path bridge, Path jar, Path cards, Map<String, byte[]> formats) throws IOException {
        String n = name.replace('\\', '/');
        if (n.endsWith("/forge.jar") || n.equals("forge.jar")) Files.write(jar, bytes.get());   // Proliferate\app\forge.jar in a package
        else if (n.endsWith("/bridge.jar") || n.equals("bridge.jar")) Files.write(bridge, bytes.get());
        else if (n.endsWith("res/cardsfolder/cardsfolder.zip")) Files.write(cards, bytes.get());
        else {
            int i = n.indexOf("forge-run/res/formats/");
            if (i >= 0) formats.put(n.substring(i + "forge-run/res/formats/".length()), bytes.get());
        }
    }

    static Path checkout(Path p) {
        while (p != null && !Files.isDirectory(p.resolve("engine/patches"))) p = p.getParent();
        return p;
    }

    /** A .msix writes odd letters in its file names as %20 and so on. */
    static String percent(String name) {
        try {
            return java.net.URLDecoder.decode(name.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return name;
        }
    }

    /** bridge.jar's version, notes and build flavour; the number of problems. */
    static int bridgeJar(Path jar, Path root, boolean friends, boolean store) throws IOException {
        if (!Files.exists(jar)) { System.out.println("MISSING  bridge.jar in the package"); return 1; }
        int bad = 0;
        String version = Files.readString(root.resolve("version.txt")).trim();
        try (ZipFile z = new ZipFile(jar.toFile())) {
            bad += same("bridge.jar version", version, entry(z, "version.txt"));
            Path notes = root.resolve("docs/release-notes/" + version + ".md");
            if (Files.exists(notes)) bad += same("bridge.jar release notes", text(Files.readAllBytes(notes)), entry(z, "release-notes.md"));
            else { System.out.println("MISSING  docs/release-notes/" + version + ".md (players would see no \"What's new\")"); bad++; }
            Properties p = new Properties();
            String rel = entry(z, "release.properties");
            if (rel != null) p.load(new StringReader(rel));
            bad += same("bridge.jar online=", friends ? "on" : "off", p.getProperty("online", "(none)").trim());
            bad += same("bridge.jar store=", store ? "on" : "off", p.getProperty("store", "(none)").trim());
            Properties mine = new Properties();
            mine.load(new StringReader(Files.readString(root.resolve("release.properties"))));
            for (String k : List.of("repo", "publicKey")) bad += same("bridge.jar " + k + "=", mine.getProperty(k, "").trim(), p.getProperty(k, "(none)").trim());
        }
        return bad;
    }

    static String entry(ZipFile z, String name) throws IOException {
        ZipEntry e = z.getEntry("mtgar/bridge/" + name);
        return e == null ? null : text(z.getInputStream(e).readAllBytes()).replace("\uFEFF", "");
    }

    static int same(String what, String want, String got) {
        want = want.replace("\uFEFF", "").strip();
        if (want.equals(got)) { System.out.println("OK       " + what + (want.length() < 80 && !want.contains("\n") ? " " + want : "")); return 0; }
        System.out.println("DIFFERENT " + what + (want.length() < 80 && !want.contains("\n") ? ": should be \"" + want + "\", is " + (got == null ? "missing" : "\"" + got + "\"")
                : got == null ? ": missing" : ": not this checkout's text"));
        return 1;
    }

    /** The class's code as javap shows it, without constant-pool numbers (they depend on the compiler, not the source). */
    static String code(Path cls) {
        ToolProvider javap = ToolProvider.findFirst("javap").orElseThrow();
        StringWriter sw = new StringWriter();
        javap.run(new PrintWriter(sw), new PrintWriter(new StringWriter()), "-c", "-p", cls.toString());
        String code = sw.toString().lines().filter(l -> !l.startsWith("Compiled from") && !l.startsWith("Classfile"))
                .map(l -> l.replaceAll("#\\d+(,\\d+)?", "#").replaceAll("\\s+", " ").trim()).collect(Collectors.joining("\n"));
        // -c does not show the text of joined strings ("Choose " + n + " or more"), so an old prompt passed: all of the class's strings too
        StringWriter all = new StringWriter();
        javap.run(new PrintWriter(all), new PrintWriter(new StringWriter()), "-v", "-p", cls.toString());
        java.util.regex.Pattern text = java.util.regex.Pattern.compile("^\\s*#\\d+ = String\\s+#\\d+\\s*(.*)$");
        return code + "\n" + all.toString().lines().map(text::matcher).filter(java.util.regex.Matcher::matches).map(m -> m.group(1)).sorted().collect(Collectors.joining("\n"));
    }

    static String text(byte[] b) { return new String(b, StandardCharsets.UTF_8).replace("\r\n", "\n").strip(); }
}
