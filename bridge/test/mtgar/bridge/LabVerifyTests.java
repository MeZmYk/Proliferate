// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * R15 lab-verify: regressions from the live Deck Lab review (docs/QA-R14/review-lab-verify.md).
 *   labResultsPrune  the results folder keeps the newest Report.KEEP_REPORTS automatic reports; renamed folders and
 *                    folders the user added anything to are never deleted
 */
final class LabVerifyTests {
    private LabVerifyTests() {}

    static void resultsPrune() throws Exception {
        Path root = Files.createTempDirectory("lab-verify-results");
        int keep = 5;
        for (int i = 0; i < 9; i++) report(root, String.format("2026-12-0%d_10-00-00_Deck-%d", i + 1, i));
        Path renamed = report(root, "my keeper run");                       // renamed by the user
        Path notes = report(root, "2026-01-01_00-00-00_Old-with-notes");   // oldest, but the user added a file
        Files.writeString(notes.resolve("notes.txt"), "keep me");
        Path sub = report(root, "2026-01-02_00-00-00_Old-with-folder");
        Files.createDirectory(sub.resolve("screens"));
        Path current = root.resolve("2026-12-01_10-00-00_Deck-0");          // the oldest automatic one, passed as current
        int removed = Report.prune(root.toFile(), keep, current.toFile());
        check(removed == 3, "removed " + removed + " (want 3: 9 automatic, keep 5, never the current one)");
        for (int i = 4; i < 9; i++) check(Files.isDirectory(root.resolve(String.format("2026-12-0%d_10-00-00_Deck-%d", i + 1, i))), "newest kept " + i);
        for (int i = 1; i < 4; i++) check(!Files.exists(root.resolve(String.format("2026-12-0%d_10-00-00_Deck-%d", i + 1, i))), "oldest deleted " + i);
        check(Files.isDirectory(current), "the current report is never deleted");
        check(Files.isRegularFile(renamed.resolve("report.html")), "a renamed folder is the user's");
        check(Files.isRegularFile(notes.resolve("notes.txt")) && Files.isRegularFile(notes.resolve("summary.json")), "a folder with the user's notes stays whole");
        check(Files.isDirectory(sub.resolve("screens")), "a folder with a subfolder stays");
        check(Report.prune(root.toFile(), keep, null) == 1 && !Files.exists(current), "next run: the leftover old one goes");
        check(Report.prune(root.toFile(), keep, null) == 0, "nothing more to do");
        File missing = root.resolve("nope").toFile();
        check(Report.prune(missing, keep, null) == 0, "a missing folder is fine");
    }

    private static Path report(Path root, String name) throws Exception {
        Path d = Files.createDirectory(root.resolve(name));
        for (String f : Report.REPORT_FILES) Files.writeString(d.resolve(f), "x");
        return d;
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
