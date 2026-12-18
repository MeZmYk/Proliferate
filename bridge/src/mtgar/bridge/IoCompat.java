// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * R21 android: InputStream.readAllBytes / readNBytes / transferTo are Java 9-11 methods that Android has only from
 * API 33 (Android 13), and core library desugaring does not add them. The app supports Android 8 (API 26), so the
 * bridge reads streams with these instead (same results on the desktop).
 */
public final class IoCompat {
    private IoCompat() {}

    /** As in.readAllBytes(). */
    public static byte[] readAll(InputStream in) throws IOException {
        return readUpTo(in, Integer.MAX_VALUE - 16);
    }

    /** As in.readNBytes(max): at most max bytes (fewer at the end of the stream). */
    public static byte[] readUpTo(InputStream in, int max) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[1 << 14];
        int total = 0;
        while (total < max) {
            int k = in.read(buf, 0, Math.min(buf.length, max - total));
            if (k < 0) break;
            out.write(buf, 0, k);
            total += k;
        }
        return out.toByteArray();
    }

    /** As in.transferTo(out): copies everything, returns the byte count. */
    public static long copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[1 << 14];
        long n = 0;
        for (int k; (k = in.read(buf)) >= 0; ) {
            out.write(buf, 0, k);
            n += k;
        }
        return n;
    }
}
