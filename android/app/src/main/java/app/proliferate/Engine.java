// Proliferate for Android. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package app.proliferate;

import android.app.ActivityManager;
import android.content.Context;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.security.SecureRandom;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.IntConsumer;

import mtgar.bridge.ForgeHeadlessGui;
import mtgar.bridge.Platform;
import mtgar.bridge.TesterServer;

/**
 * The bridge + Forge inside the app process (docs/ANDROID-PLAN.md 3.2): unpack the bundled content, point the bridge at
 * the app's private folders, start the app server on 127.0.0.1 (AndroidHttpFront) and load the cards in the background.
 * One per process; MainActivity waits for READY, then loads the web app.
 *
 * Folders (context.getFilesDir() = files/):
 *   files/forge/res     Forge's resources (unpacked from assets/forge-res.zip)   files/forge/data, cache: Forge's profile
 *   files/web           the web app (assets/web.zip)                                files/user/decks, results, prefs.json,
 *   files/data          Release.dataDir (update state, logs)                         records.json: the player's own (backed up)
 */
final class Engine {
    static final String TAG = "Proliferate";

    enum State { STARTING, UNPACKING, READY, FAILED }

    interface Listener {
        void onEngineState(State state, String detail);
    }

    private static Engine instance;

    static synchronized Engine get(Context c) {
        if (instance == null) instance = new Engine(c.getApplicationContext());
        return instance;
    }

    private final Context ctx;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private volatile State state = State.STARTING;
    private volatile String detail = "";
    private volatile int port = -1;
    /** The launch secret: the WebView sends it as a cookie; the front refuses /api/ calls without it (plan 3.2). */
    final String secret;
    private volatile TesterServer server;
    private volatile AndroidHttpFront front;
    private volatile IntConsumer exitHook;
    private boolean started;

    private Engine(Context ctx) {
        this.ctx = ctx;
        byte[] b = new byte[24];
        new SecureRandom().nextBytes(b);
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format("%02x", x & 0xff));
        this.secret = s.toString();
    }

    State state() { return state; }

    String detail() { return detail; }

    int port() { return port; }

    String appUrl() { return "http://127.0.0.1:" + port + "/app/"; }

    void addListener(Listener l) {
        listeners.add(l);
        State s = state;
        String d = detail;
        main.post(() -> l.onEngineState(s, d));
    }

    void removeListener(Listener l) { listeners.remove(l); }

    /** What Quit does (the Activity closes itself); null = nothing. */
    void setExitHook(IntConsumer hook) { exitHook = hook; }

    private void set(State s, String d) {
        state = s;
        detail = d == null ? "" : d;
        String dd = detail;
        main.post(() -> { for (Listener l : listeners) l.onEngineState(s, dd); });
    }

    synchronized void start() {
        if (started) return;
        started = true;
        // Forge's card loading and its games recurse deeply: a big stack, as the desktop's game threads (LiveGame)
        Thread t = new Thread(null, this::run, "proliferate-engine", 64L << 20);
        t.setDaemon(true);
        t.start();
    }

    private void run() {
        long t0 = System.currentTimeMillis();
        try {
            logMemory();
            File files = ctx.getFilesDir();
            File forge = new File(files, "forge");
            File user = new File(files, "user");
            File data = new File(files, "data");
            // 1. the bridge's folders, before any bridge class reads them (Release.dataDir, Platform.forgeRes, LiveGame)
            System.setProperty("proliferate.data", data.getAbsolutePath());
            System.setProperty("proliferate.forgeAssets", forge.getAbsolutePath() + File.separator);
            System.setProperty("java.io.tmpdir", ctx.getCacheDir().getAbsolutePath());
            data.mkdirs();
            // 2. the card database and the web app (first start and after an update)
            if (Unpacker.needed(ctx)) {
                set(State.UNPACKING, "0");
                Unpacker.unpack(ctx, pct -> set(State.UNPACKING, String.valueOf(pct)));
            }
            Unpacker.seedDecks(ctx, new File(user, "decks"));
            // 3. Forge without Swing; Quit closes the window (plan A1, A7)
            Platform.setForgeGui(() -> new ForgeHeadlessGui(forge.getAbsolutePath() + File.separator));
            Platform.setExit(code -> {
                IntConsumer h = exitHook;
                if (h != null) main.post(() -> h.accept(code));
            });
            // R22 p2p: "Games on your Wi-Fi" (LanDiscovery) receives multicast/broadcast questions only with a Wi-Fi
            // MulticastLock; held only while a room is open for the home network or a Join screen looks for games
            WifiManager wifi = (WifiManager) ctx.getSystemService(Context.WIFI_SERVICE);
            if (wifi != null) {
                WifiManager.MulticastLock lock = wifi.createMulticastLock("proliferate-discovery");
                lock.setReferenceCounted(true);
                Platform.setMulticastLock(on -> {
                    synchronized (lock) {
                        if (on) lock.acquire();
                        else if (lock.isHeld()) lock.release();
                    }
                });
            }
            // 4. the app server: the same routes as the PC app, on 127.0.0.1 (fixed port: localStorage is per origin)
            int p = freePort(7778, 7790, 7799);
            int ws = freePortAfter(p + 1);
            TesterServer s = TesterServer.forHost(new File(user, "decks"), new File(user, "results"),
                    new File(files, "web/tester.html"), ws, new File(user, "prefs.json"), new File(user, "records.json"));
            AndroidHttpFront f = new AndroidHttpFront(s, secret);
            f.start(p);
            server = s;
            front = f;
            port = p;
            Log.i(TAG, "App server on 127.0.0.1:" + p + " (game socket " + ws + ") after " + (System.currentTimeMillis() - t0) + " ms");
            set(State.READY, appUrl());
            // 5. the cards (the web app shows its "Loading cards" state until /api/status says ready)
            long t1 = System.currentTimeMillis();
            TesterServer.loadForge(true);
            Log.i(TAG, "Cards loaded in " + (System.currentTimeMillis() - t1) + " ms");
            logMemory();
        } catch (Throwable e) {
            Log.e(TAG, "Engine start failed", e);
            if (port < 0) set(State.FAILED, String.valueOf(e));
        }
    }

    /** Ends a running game (the process may be killed soon after; records are written at game end). */
    void stopGame() {
        TesterServer s = server;
        if (s != null) {
            try { s.shutdown(); } catch (RuntimeException e) { Log.w(TAG, "stop failed", e); }
        }
    }

    void logMemory() {
        ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
        Runtime rt = Runtime.getRuntime();
        Log.i(TAG, "Memory: memoryClass " + (am == null ? -1 : am.getMemoryClass()) + " MB, largeMemoryClass "
                + (am == null ? -1 : am.getLargeMemoryClass()) + " MB, maxMemory " + rt.maxMemory() / (1 << 20)
                + " MB, used " + (rt.totalMemory() - rt.freeMemory()) / (1 << 20) + " MB");
    }

    private static int freePort(int preferred, int from, int to) throws IOException {
        if (free(preferred)) return preferred;
        for (int p = from; p <= to; p++) if (free(p)) return p;
        throw new IOException("no free local port for the app server (7778, 7790-7799)");
    }

    private static int freePortAfter(int p) throws IOException {
        for (int q = p; q < p + 20; q++) if (free(q)) return q;
        throw new IOException("no free local port for the game");
    }

    private static boolean free(int port) {
        try (ServerSocket s = new ServerSocket(port, 1, InetAddress.getByName("127.0.0.1"))) {
            s.setReuseAddress(true);
            return true;
        } catch (IOException e) {
            return false;
        }
    }
}
