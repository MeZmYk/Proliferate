// Proliferate for Android. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package app.proliferate;

import android.content.Context;
import android.content.res.AssetManager;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Properties;
import java.util.function.IntConsumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * First start and after each update (docs/ANDROID-PLAN.md 3.5): the APK's assets/forge-res.zip and assets/web.zip go to
 * files/forge/res and files/web. Each is unpacked into a ".new" folder first and then renamed over the old one, so a
 * half-unpacked folder is never used; files/.content (a copy of assets/content.properties) is written last. Forge's
 * profile and cache (files/forge/data, files/forge/cache) and the player's files (files/user) are never touched.
 */
final class Unpacker {
    private Unpacker() {}

    private static String bundled(Context c) throws IOException {
        try (InputStream in = c.getAssets().open("content.properties")) {
            Properties p = new Properties();
            p.load(new java.io.InputStreamReader(in, StandardCharsets.UTF_8));
            return p.getProperty("id", "") + "|" + p.getProperty("version", "");
        }
    }

    private static File marker(Context c) {
        return new File(c.getFilesDir(), ".content");
    }

    static boolean needed(Context c) {
        try {
            File m = marker(c);
            if (!m.isFile() || !new File(c.getFilesDir(), "forge/res").isDirectory() || !new File(c.getFilesDir(), "web/app").isDirectory()) return true;
            String have = new String(readAll(new java.io.FileInputStream(m)), StandardCharsets.UTF_8).trim();
            return !have.equals(bundled(c));
        } catch (IOException e) {
            return true;
        }
    }

    static void unpack(Context c, IntConsumer percent) throws IOException {
        long t0 = System.currentTimeMillis();
        File files = c.getFilesDir();
        AssetManager am = c.getAssets();
        String id = bundled(c);
        marker(c).delete();
        long total = size(am, "forge-res.zip") + size(am, "web.zip");
        long[] done = { 0 };
        int[] last = { -1 };
        IntConsumer progress = n -> {
            done[0] += n;
            int pct = total <= 0 ? 0 : (int) Math.min(99, done[0] * 100 / total);
            if (pct != last[0]) { last[0] = pct; percent.accept(pct); }
        };
        int forgeFiles = unzipSwap(am, "forge-res.zip", new File(files, "forge"), "res", progress);
        int webFiles = unzipSwap(am, "web.zip", files, "web", progress);
        try (OutputStream o = new FileOutputStream(marker(c))) { o.write(id.getBytes(StandardCharsets.UTF_8)); }
        percent.accept(100);
        Log.i(Engine.TAG, "Unpacked " + forgeFiles + " Forge files and " + webFiles + " web files in "
                + (System.currentTimeMillis() - t0) + " ms");
    }

    /** Copies the APK's decks-seed/ into decks/ once (the first start), like the PC app's first start. */
    static void seedDecks(Context c, File decks) {
        if (decks.isDirectory()) return;
        decks.mkdirs();
        try {
            String[] names = c.getAssets().list("decks-seed");
            if (names == null) return;
            for (String n : names) {
                try (InputStream in = c.getAssets().open("decks-seed/" + n); OutputStream o = new FileOutputStream(new File(decks, n))) {
                    copy(in, o, null);
                }
            }
        } catch (IOException e) {
            Log.w(Engine.TAG, "starter decks not copied", e);
        }
    }

    private static long size(AssetManager am, String name) {
        try (android.content.res.AssetFileDescriptor fd = am.openFd(name)) {
            return fd.getLength();   // stored uncompressed in the APK (aapt does not compress .zip)
        } catch (IOException e) {
            return 0;
        }
    }

    /** Unzips assets/zipName into parent/dir.new, then replaces parent/dir with it. */
    private static int unzipSwap(AssetManager am, String zipName, File parent, String dir, IntConsumer progress) throws IOException {
        File target = new File(parent, dir);
        File fresh = new File(parent, dir + ".new");
        File old = new File(parent, dir + ".old");
        deleteTree(fresh);
        deleteTree(old);
        if (!fresh.mkdirs()) throw new IOException("cannot create " + fresh);
        String root = fresh.getCanonicalPath() + File.separator;
        int count = 0;
        byte[] buf = new byte[1 << 16];
        try (CountingInput raw = new CountingInput(am.open(zipName, AssetManager.ACCESS_STREAMING), progress);
             ZipInputStream zin = new ZipInputStream(new BufferedInputStream(raw, 1 << 16))) {
            for (ZipEntry e; (e = zin.getNextEntry()) != null; ) {
                File f = new File(fresh, e.getName());
                if (!f.getCanonicalPath().startsWith(root)) continue;   // no paths outside the folder
                if (e.isDirectory()) {
                    f.mkdirs();
                    continue;
                }
                File p = f.getParentFile();
                if (p != null && !p.isDirectory() && !p.mkdirs()) throw new IOException("cannot create " + p);
                try (OutputStream o = new FileOutputStream(f)) {
                    for (int k; (k = zin.read(buf)) > 0; ) o.write(buf, 0, k);
                }
                count++;
            }
        }
        if (target.exists() && !target.renameTo(old)) throw new IOException("cannot move " + target);
        if (!fresh.renameTo(target)) throw new IOException("cannot move " + fresh);
        deleteTree(old);
        return count;
    }

    static void deleteTree(File f) {
        if (!f.exists()) return;
        File[] kids = f.isDirectory() ? f.listFiles() : null;
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }

    static byte[] readAll(InputStream in) throws IOException {
        try (InputStream i = in) {
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            copy(i, o, null);
            return o.toByteArray();
        }
    }

    private static void copy(InputStream in, OutputStream out, IntConsumer progress) throws IOException {
        byte[] buf = new byte[1 << 15];
        for (int k; (k = in.read(buf)) > 0; ) {
            out.write(buf, 0, k);
            if (progress != null) progress.accept(k);
        }
    }

    /** Counts the compressed bytes read (the progress bar). */
    private static final class CountingInput extends java.io.FilterInputStream {
        private final IntConsumer progress;

        CountingInput(InputStream in, IntConsumer progress) {
            super(in);
            this.progress = progress;
        }

        @Override public int read() throws IOException {
            int b = super.read();
            if (b >= 0) progress.accept(1);
            return b;
        }

        @Override public int read(byte[] b, int off, int len) throws IOException {
            int k = super.read(b, off, len);
            if (k > 0) progress.accept(k);
            return k;
        }
    }
}
