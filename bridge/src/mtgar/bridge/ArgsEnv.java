// mtg-ar bridge. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 0.3.3 (lifecycle audit, BLOCKER): the app never opened for a Windows user named e.g. "Paweł" (or with a Cyrillic or
 * Japanese name) on an English Windows. Java 17's java.exe reads its command-line arguments in the ANSI code page, so the
 * Documents / data paths handed to the server arrived as "Pawe?" and the server stopped ("InvalidPathException: Illegal
 * char <?>"). Environment variables arrive intact (checked by the audit). So the launcher moves every argument, and every
 * -Dname=value value, that is not plain ASCII into an environment variable and passes "@env:NAME" instead; the child
 * (TesterServer, Updater) puts the real values back first thing. Plain ASCII arguments stay as they were.
 * The class path is never moved: the JVM itself reads it before our code runs ("could not open `env:...'"), so an install
 * in a folder like C:\\Users\\José\\Downloads, which the code page does hold and 0.3.2 started, would stop opening.
 */
final class ArgsEnv {
    private ArgsEnv() {}

    static final String MARK = "@env:";

    static boolean ascii(String s) {
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) > 0x7E) return false;
        return true;
    }

    /**
     * True when java.exe itself can run from this path / read it as its class path: Java 17's launcher finds its own
     * folder and its -cp in the ANSI code page ("could not find java.dll" from C:\\Users\\Paweł on an English Windows).
     */
    static boolean javaCanRead(java.nio.file.Path p) {
        String s = p.toString();
        if (ascii(s)) return true;
        try {
            return java.nio.charset.Charset.forName(System.getProperty("sun.jnu.encoding", "US-ASCII")).newEncoder().canEncode(s);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** The command with non-ASCII values replaced by "@env:PROLIFERATE_ARG_n", their values put in env. */
    static List<String> wrap(List<String> cmd, Map<String, String> env) {
        List<String> out = new ArrayList<>(cmd.size());
        int n = 0;
        for (int i = 0; i < cmd.size(); i++) {
            String a = cmd.get(i);
            if (i == 0 || ascii(a) || classPath(cmd.get(i - 1))) { out.add(a); continue; }   // the program itself: CreateProcessW takes it as Unicode
            String name = "PROLIFERATE_ARG_" + (n++);
            int eq = a.indexOf('=');
            if (a.startsWith("-D") && eq > 2) {
                env.put(name, a.substring(eq + 1));
                out.add(a.substring(0, eq + 1) + MARK + name);
            } else {
                env.put(name, a);
                out.add(MARK + name);
            }
        }
        return out;
    }

    private static boolean classPath(String option) {
        return option.equals("-cp") || option.equals("-classpath") || option.equals("--class-path");
    }

    /** The arguments with every "@env:NAME" replaced by that variable's value; also fixes such system properties. */
    static String[] unwrap(String[] args) {
        String[] out = args.clone();
        for (int i = 0; i < out.length; i++) out[i] = value(out[i]);
        for (String k : System.getProperties().stringPropertyNames()) {
            String v = System.getProperty(k);
            if (v != null && v.startsWith(MARK)) System.setProperty(k, value(v));
        }
        return out;
    }

    private static String value(String a) {
        if (a == null || !a.startsWith(MARK)) return a;
        String v = System.getenv(a.substring(MARK.length()));
        return v != null ? v : a;
    }

    /** Diagnostics (and ReleaseTests.argsEnvUnicode): prints each argument after unwrap, one per line, in UTF-8. */
    public static void main(String[] args) throws Exception {
        java.io.PrintStream out = new java.io.PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.out), true, "UTF-8");
        for (String a : unwrap(args)) out.println(a);
        out.println("prop=" + System.getProperty("proliferate.test.path"));
    }
}
