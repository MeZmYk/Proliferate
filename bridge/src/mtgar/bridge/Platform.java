// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.Locale;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

import forge.gui.interfaces.IGuiBase;

/**
 * R21 arch: the seams between the desktop app and other hosts (the Android app, docs/ANDROID-PLAN.md). Only what a
 * host must be able to replace lives here; the desktop behaviour is the default and does not change.
 *
 *   forgeGui   Forge's IGuiBase. Desktop: forge.GuiDesktop (Swing classes, headless). Android has no Swing, so the
 *              Android app calls setForgeGui(() -> new ForgeHeadlessGui(assetsDir)) before LiveGame.initForge().
 *              On the PC, -Dproliferate.forgeGui=headless runs the bridge (and its tests) on ForgeHeadlessGui, to
 *              check the Android path without a phone (with -Dproliferate.forgeAssets=DIR/ as Forge's assets folder,
 *              default "" = the working folder like GuiDesktop, and -Dforge.ios.userDir / -Dforge.ios.cacheDir for
 *              Forge's profile and cache folders, see ForgeHeadlessGui).
 */
public final class Platform {
    private Platform() {}

    /** True inside Android's runtime (ART reports java.vm.name "Dalvik" and an Android java.vendor). */
    public static final boolean ANDROID = isAndroidVm(System.getProperty("java.vm.name", ""), System.getProperty("java.vendor", ""));

    /** 2026-12-20 Mac app: macOS (Proliferate.app, tools/package-mac.sh). */
    public static final boolean MAC = !ANDROID && System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("mac");

    /** Windows (the zip and the Microsoft Store build). */
    public static final boolean WINDOWS = !ANDROID && System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");

    /** "windows", "mac" or "linux" (GET /api/status "os": the web app words a few hints for the right system). */
    public static String os() {
        return WINDOWS ? "windows" : MAC ? "mac" : ANDROID ? "android" : "linux";
    }

    /**
     * 2026-12-20 Mac app: opens a folder in Finder or a link in the default browser with the system's own command (open
     * on the Mac, xdg-open on Linux), so the server never starts AWT (on the Mac that would put a second icon in the Dock).
     * Windows callers keep explorer.exe / url.dll. Returns false when there is no such command.
     */
    static boolean openWithSystem(String fileOrUrl) {
        try {
            new ProcessBuilder(MAC ? "open" : "xdg-open", fileOrUrl).redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            return true;
        } catch (java.io.IOException | RuntimeException e) {
            return false;
        }
    }

    static boolean isAndroidVm(String vmName, String vendor) {
        return "dalvik".equalsIgnoreCase(vmName.trim()) || vendor.toLowerCase(Locale.ROOT).contains("android");
    }

    private static volatile Supplier<IGuiBase> forgeGui;

    /**
     * R21 android: a path under Forge's res/ folder. Desktop: "res/" + sub, relative to Forge's working folder (as
     * before). Android cannot change its working folder ("/"), so the host sets -Dproliferate.forgeAssets=DIR/ (the folder
     * that holds res/, ending with a separator) before the bridge's classes load; the PC can test that the same way.
     */
    public static String forgeRes(String sub) {
        return System.getProperty("proliferate.forgeAssets", "") + "res/" + sub;
    }

    /** R21 android: Forge's working folder (the folder that holds res/), absolute. */
    static java.nio.file.Path forgeRun() {
        return java.nio.file.Path.of(System.getProperty("proliferate.forgeAssets", "")).toAbsolutePath();
    }

    /** R21 android: "android" or "desktop" (GET /api/status "platform": the web app hides desktop-only items). */
    public static String name() {
        return ANDROID ? "android" : "desktop";
    }

    /** R21 android: most Test vs AI games one run may ask for on a phone (heap and speed, docs/ANDROID-PLAN.md 3.9). */
    public static final int ANDROID_MAX_GAMES = 50;

    private static volatile IntConsumer exit = System::exit;

    /** R21 android: what "Quit" does (default System.exit; the Android app closes its Activity instead, plan A7). */
    public static void setExit(IntConsumer e) {
        exit = e == null ? System::exit : e;
    }

    /** Ends the app (AppServer's /api/app/quit): System.exit on the desktop, the host's hook elsewhere. */
    static void exit(int code) {
        exit.accept(code);
    }

    private static volatile java.util.function.Consumer<Boolean> multicastLock;

    /**
     * R22 p2p: the Android app's Wi-Fi MulticastLock (Android drops multicast/broadcast packets on Wi-Fi without one).
     * LanDiscovery calls multicast(true) when it starts answering or browsing and multicast(false) when it stops; the
     * host counts them (Android's lock is reference-counted). Desktop: no hook, nothing to do.
     */
    public static void setMulticastLock(java.util.function.Consumer<Boolean> lock) {
        multicastLock = lock;
    }

    static void multicast(boolean on) {
        java.util.function.Consumer<Boolean> l = multicastLock;
        if (l == null) return;
        try { l.accept(on); } catch (RuntimeException e) { System.err.println("multicast lock: " + e); }
    }

    /** A host that is not the desktop app sets Forge's IGuiBase here, before LiveGame.initForge() (null = default). */
    public static void setForgeGui(Supplier<IGuiBase> gui) {
        forgeGui = gui;
    }

    /**
     * Forge's IGuiBase for this process: the host's (setForgeGui), else ForgeHeadlessGui when
     * -Dproliferate.forgeGui=headless, else desktop.get() (LiveGame passes GuiDesktop::new: unchanged desktop behaviour).
     */
    static IGuiBase forgeGui(Supplier<IGuiBase> desktop) {
        Supplier<IGuiBase> host = forgeGui;
        if (host != null) return host.get();
        if ("headless".equals(System.getProperty("proliferate.forgeGui"))) {
            return new ForgeHeadlessGui(System.getProperty("proliferate.forgeAssets", ""));
        }
        return desktop.get();
    }
}
