// Copyright (C) 2026 Smiles
import com.sun.source.tree.*;
import com.sun.source.util.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Stream;
import javax.tools.*;

/**
 * Makes today's tests compile against older app code, to see which of them fail there (mac.yml, job old-tests).
 *   java tools/ci/OldCode.java <folder with a copy of today's tests> <class path of the older app> [<out folder>]
 * What the older code doesn't know is taken out, smallest piece first: a method that uses it throws "NEEDS NEW CODE: ..." instead. A test
 * whose output has these words says nothing about the older code; the job lists it by name. The copy is changed, never the tests themselves.
 */
public class OldCode {
    record Cut(long from, long to, String text) { }

    static final String MARK = "NEEDS NEW CODE";

    public static void main(String[] a) throws Exception {
        Path dir = Path.of(a[0]).toAbsolutePath().normalize();
        Path out = a.length > 2 ? Path.of(a[2]) : Files.createTempDirectory("old-code");
        Files.createDirectories(out);
        JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
        Set<String> throwing = new HashSet<>();   // methods that throw already: if one still doesn't compile (its head), it goes
        for (int round = 1; round <= 60; round++) {
            List<Path> files;
            try (Stream<Path> s = Files.walk(dir)) { files = s.filter(p -> p.toString().endsWith(".java")).sorted().toList(); }
            DiagnosticCollector<JavaFileObject> said = new DiagnosticCollector<>();
            StandardJavaFileManager fm = javac.getStandardFileManager(said, null, StandardCharsets.UTF_8);
            JavacTask task = (JavacTask) javac.getTask(null, fm, said, List.of("-proc:none", "-nowarn", "-encoding", "UTF-8", "-Xmaxerrs", "100000",
                    "-XDshould-stop.ifError=FLOW", "-cp", a[1], "-d", out.toString()), null, fm.getJavaFileObjectsFromPaths(files));
            Map<String, CompilationUnitTree> units = new HashMap<>();
            for (CompilationUnitTree u : task.parse()) units.put(u.getSourceFile().toUri().toString(), u);
            task.analyze();
            List<Diagnostic<? extends JavaFileObject>> errors = new ArrayList<>();
            for (var d : said.getDiagnostics()) if (d.getKind() == Diagnostic.Kind.ERROR) errors.add(d);
            System.out.println("round " + round + ": " + errors.size() + " errors in " + files.size() + " files");
            if (errors.isEmpty()) {
                System.out.println("COMPILES against the older code");
                return;
            }
            SourcePositions pos = Trees.instance(task).getSourcePositions();
            Map<Path, List<Cut>> cuts = new TreeMap<>();
            Set<String> now = new HashSet<>();
            for (var d : errors) {
                if (d.getSource() == null || d.getPosition() == Diagnostic.NOPOS) throw new IllegalStateException("no place for: " + d);
                CompilationUnitTree u = units.get(d.getSource().toUri().toString());
                cuts.computeIfAbsent(Path.of(d.getSource().toUri()), k -> new ArrayList<>()).add(cut(u, pos, d, throwing, now));
            }
            for (var e : cuts.entrySet()) apply(e.getKey(), e.getValue());
            throwing.addAll(now);
        }
        System.out.println("still doesn't compile");
        System.exit(1);
    }

    /** The smallest piece around an error that can go. */
    static Cut cut(CompilationUnitTree u, SourcePositions pos, Diagnostic<?> d, Set<String> throwing, Set<String> now) {
        long at = d.getPosition();
        String file = Path.of(u.getSourceFile().toUri()).getFileName().toString(), why = d.getMessage(Locale.ENGLISH).lines().map(String::strip).limit(3).reduce((x, y) -> x + "; " + y).orElse("?");
        List<Tree> path = new ArrayList<>();   // outermost first
        new TreeScanner<Void, Void>() {
            @Override public Void scan(Tree t, Void v) {
                if (t == null) return null;
                long s = pos.getStartPosition(u, t), e = pos.getEndPosition(u, t);
                if (t != u && (s < 0 || e < 0 || at < s || at >= e)) return null;
                path.add(t);
                return super.scan(t, v);
            }
        }.scan(u, null);
        for (Tree t : path) if (t instanceof ImportTree) return whole(u, pos, t, "");
        String said = file.replace(".java", "");
        Tree member = null, owner = null;
        MethodTree method = null;
        for (int i = 0; i < path.size() && method == null; i++) {
            Tree t = path.get(i);
            if (t instanceof ClassTree c) {
                owner = t;
                member = t;
                said += i > 1 ? "." + c.getSimpleName() : "";
            } else if (owner != null && i > 0 && path.get(i - 1) == owner) {
                member = t;
                if (t instanceof MethodTree m) method = m;
            }
        }
        if (method == null) {
            if (member == null) throw new IllegalStateException("outside every class: " + d);
            System.out.println("  out: " + said + (member instanceof VariableTree v ? "." + v.getName() : "") + ": " + why);
            return whole(u, pos, member, "");
        }
        String name = said + "." + method.getName();
        if (name.equals("LiveTests.main")) {   // the list of tests: only the line of the test that is gone
            for (int i = path.size() - 1; i >= 0; i--) {
                if (!(path.get(i) instanceof ExpressionStatementTree s)) continue;
                if (s.getExpression() instanceof MethodInvocationTree call && call.getMethodSelect().toString().equals("run") && call.getArguments().get(0) instanceof LiteralTree test) {
                    System.out.println("  test: " + test.getValue() + ": " + why);
                    return whole(u, pos, s, "run(\"" + test.getValue() + "\", only, () -> { throw new AssertionError(" + quoted(why) + "); });");
                }
                System.out.println("  line of the list out: " + why);
                return whole(u, pos, s, ";");
            }
        }
        String key = name + "@" + method.getParameters();
        if (method.getBody() == null || throwing.contains(key)) {
            System.out.println("  method out: " + name + ": " + why);
            return whole(u, pos, method, "");
        }
        if (now.add(key)) System.out.println("  method: " + name + ": " + why);
        return whole(u, pos, method.getBody(), "{ System.out.println(" + quoted(name) + "); throw new AssertionError(" + quoted(why) + "); }");
    }

    static Cut whole(CompilationUnitTree u, SourcePositions pos, Tree t, String text) {
        return new Cut(pos.getStartPosition(u, t), pos.getEndPosition(u, t), text);
    }

    static String quoted(String s) {
        return '"' + (MARK + ": " + s).replace("\\", "\\\\").replace("\"", "\\\"").replaceAll("[^\\x20-\\x7e]", "?") + '"';
    }

    static void apply(Path file, List<Cut> cuts) throws Exception {
        String s = Files.readString(file);
        cuts.sort(Comparator.comparingLong(Cut::from).thenComparing(Comparator.comparingLong(Cut::to).reversed()));
        StringBuilder b = new StringBuilder();
        long done = 0;
        for (Cut c : cuts) {
            if (c.from() < done) continue;   // inside a piece that goes already
            b.append(s, (int) done, (int) c.from()).append(c.text());
            done = c.to();
        }
        Files.writeString(file, b.append(s.substring((int) done)).toString());
    }
}
