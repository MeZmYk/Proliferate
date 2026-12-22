// mtg-ar bridge. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.Arrays;

/**
 * 0.3.3: a new version unzipped over the running app: Windows lets its two jars be overwritten without a word, and from then
 * on every class that Java has not read yet is missing (saving a deck got no answer, nothing was saved). This looks at the
 * jars when the page asks for its notices, and tells the player. Everything it needs is used once at the start: it could not
 * be read any more afterwards (so: no lambdas, no other classes of ours but Notices).
 */
final class FilesReplaced {
    private FilesReplaced() {}

    static final String ID = "files-replaced", TITLE = "Proliferate's files were replaced while it was open",
            TEXT = "Close every Proliferate window, wait half a minute, then open it again. What you change until then may not be saved.";
    static final long EVERY = 5000;
    private static final int TAIL = 65_536;   // a jar's list of contents is at its end: another version's differs

    private static File[] files = {};
    private static long[] size, time;
    private static byte[][] tail;
    private static long next;
    private static boolean replaced;

    /** From now on, for the packaged Windows app (root = AppUpdate.packagedRoot(); null = a run from the project, the Mac app, a phone: never). */
    static synchronized void watch(File root) {
        replaced = false;
        files = new File[0];
        if (root == null) return;
        File[] jars = {new File(root, "app/bridge.jar"), new File(root, "app/forge.jar")};
        size = new long[jars.length];
        time = new long[jars.length];
        tail = new byte[jars.length][];
        try {
            for (int i = 0; i < jars.length; i++) {
                size[i] = jars[i].length();
                time[i] = jars[i].lastModified();
                tail[i] = end(jars[i]);
            }
        } catch (IOException e) {
            return;   // can't be told: no notice
        }
        files = jars;
        Notices.put(ID, "bad", TITLE, TEXT);   // once now and written out as for the page, so that all of it is loaded
        DeckTester.GSON.toJson(Notices.json());
        Notices.clear(ID);
        next = 0;
        look();
    }

    /** True once a jar has other contents than at the start; then the notice is up too. Two looks at file sizes, at most every 5 seconds. */
    static synchronized boolean look() {
        long now = System.nanoTime() / 1_000_000;
        if (replaced || files.length == 0 || next != 0 && now < next) return replaced;
        next = now + EVERY;
        for (int i = 0; i < files.length; i++) {
            long s = files[i].length(), t = files[i].lastModified();
            if (t == 0 || s == size[i] && t == time[i]) continue;   // 0: not there or not readable, so not known
            try {
                if (s == size[i] && Arrays.equals(end(files[i]), tail[i])) {   // the same file with another time
                    time[i] = t;
                    continue;
                }
            } catch (IOException e) {
                continue;
            }
            replaced = true;
            Notices.put(ID, "bad", TITLE, TEXT);
            System.out.println("The app's own files were replaced while it was running: " + files[i].getName());
            return true;
        }
        return false;
    }

    private static byte[] end(File f) throws IOException {
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            byte[] b = new byte[(int) Math.min(TAIL, r.length())];
            r.seek(r.length() - b.length);
            r.readFully(b);
            return b;
        }
    }

    /** The same without the 5 seconds: a request has just failed, and its answer needs to know. */
    static synchronized boolean lookNow() {
        next = 0;
        return look();
    }
}
