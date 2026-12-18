// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * R21 arch (docs/ANDROID-PLAN.md): the seams for the Android app. Platform's VM detection, and ForgeHeadlessGui (Forge's
 * IGuiBase without Swing) behaving like Swing's event thread, which HeadlessGui.flushUiThread relies on. The whole
 * game path on ForgeHeadlessGui is checked by running the game tests with -Dproliferate.forgeGui=headless (see the
 * R21 arch report). Run: java bridge/Launcher.java test platformSeams
 */
final class PlatformTests {
    private PlatformTests() {}

    static void check(boolean ok, String what) { LiveTests.check(ok, what); }

    static void seams() throws Exception {
        // VM detection: ART says "Dalvik" / "The Android Project"; HotSpot never does
        check(Platform.isAndroidVm("Dalvik", "The Android Project"), "ART is Android");
        check(Platform.isAndroidVm("Java HotSpot(TM) 64-Bit Server VM", "The Android Project"), "Android vendor is Android");
        check(!Platform.isAndroidVm("OpenJDK 64-Bit Server VM", "Eclipse Adoptium"), "HotSpot is not Android");
        check(!Platform.ANDROID, "this test JVM is not Android");

        // the desktop default is untouched: no host set, no system property -> the supplier passed in
        if (System.getProperty("proliferate.forgeGui") == null) {
            check(Platform.forgeGui(() -> null) == null, "no host: the desktop supplier is used");
        }

        ForgeHeadlessGui gui = new ForgeHeadlessGui("some/dir");
        check(gui.getAssetsDir().equals("some/dir/"), "assets dir gets its trailing slash: " + gui.getAssetsDir());
        check(new ForgeHeadlessGui("").getAssetsDir().isEmpty(), "\"\" stays the working folder");
        check(!gui.isRunningOnDesktop() && !gui.isLibgdxPort(), "profile under assets, desktop prompts (not libgdx)");
        check(!gui.isGuiThread(), "the test thread is not Forge's UI thread");

        // invokeInEdtAndWait runs on the one UI thread and waits; nested calls run inline (like Swing's invokeAndWait)
        List<String> seen = Collections.synchronizedList(new ArrayList<>());
        gui.invokeInEdtAndWait(() -> {
            seen.add("outer:" + gui.isGuiThread());
            gui.invokeInEdtAndWait(() -> seen.add("inner:" + gui.isGuiThread()));
        });
        check(seen.equals(List.of("outer:true", "inner:true")), "nested invokeInEdtAndWait runs inline: " + seen);

        // invokeInEdtLater keeps order; a following invokeInEdtAndWait sees all of it done (HeadlessGui.flushUiThread)
        List<Integer> order = Collections.synchronizedList(new ArrayList<>());
        for (int i = 0; i < 50; i++) {
            int n = i;
            gui.invokeInEdtLater(() -> order.add(n));
        }
        gui.invokeInEdtAndWait(() -> { });
        boolean inOrder = order.size() == 50;
        for (int i = 0; inOrder && i < 50; i++) inOrder = order.get(i) == i;
        check(inOrder, "invokeInEdtLater runs in order before a later invokeInEdtAndWait returns: " + order.size());

        // an exception inside invokeInEdtAndWait reaches the caller, and the UI thread keeps working
        boolean thrown = false;
        try {
            gui.invokeInEdtAndWait(() -> { throw new IllegalStateException("boom"); });
        } catch (IllegalStateException e) {
            thrown = "boom".equals(e.getMessage());
        }
        check(thrown, "exception passed to the caller");
        CountDownLatch alive = new CountDownLatch(1);
        gui.invokeInEdtLater(alive::countDown);
        check(alive.await(5, TimeUnit.SECONDS), "UI thread still runs after an exception");

        // dialogs answer like GuiDesktop headless: never a silent "Yes"
        check(gui.showOptionDialog("Overwrite?", "t", null, List.of("Yes", "No"), 0) == -1, "option dialog dismissed (-1)");
        check("7".equals(gui.showInputDialog("n?", "t", null, "7", null, true)), "input dialog keeps its initial input");
        check("0".equals(gui.showInputDialog("n?", "t", null, null, null, true)), "numeric input without a default -> 0");
        check(gui.showFileDialog("t", ".") == null, "file dialog cancelled");
        check(gui.getChoices("pick", 1, 3, List.of("a", "b", "c"), null, null).equals(List.of("a")), "fewest choices Forge accepts");
        check(gui.createAudioClip("x.wav").isDone(), "no sound");
    }

    /**
     * R22 artsweep: GuiDefaults (IGuiGame's default methods without InvocationHandler.invokeDefault, which Android lacks).
     * 1. every default method of IGuiGame is written out or a known no-op (a Forge update adding one fails here);
     * 2. each one makes exactly the same calls on the screen, with the same arguments, and returns the same answer, as
     *    Forge's own default body (run through the JDK's invokeDefault). Needs Forge loaded (GuiBase). Runs on both paths.
     */
    static void guiDefaults() throws Exception {
        LiveGame.initForge();
        List<java.lang.reflect.Method> defaults = new ArrayList<>();
        for (java.lang.reflect.Method m : forge.gui.interfaces.IGuiGame.class.getMethods()) if (m.isDefault()) defaults.add(m);
        check(defaults.size() >= 40, "IGuiGame has its default methods: " + defaults.size());
        for (java.lang.reflect.Method m : defaults) check(GuiDefaults.knows(m), "GuiDefaults knows IGuiGame default " + m);
        int compared = 0;
        for (java.lang.reflect.Method m : defaults) {
            Object[] args = new Object[m.getParameterCount()];
            for (int i = 0; i < args.length; i++) args[i] = sample(m.getParameterTypes()[i]);
            List<String> jdk = new ArrayList<>(), port = new ArrayList<>();
            Object rj = outcome(m, screen(jdk, false), args), rp = outcome(m, screen(port, true), args);
            check(jdk.equals(port), m.getName() + "/" + args.length + ": same calls: JDK " + jdk + " vs portable " + port);
            check(java.util.Objects.equals(rj, rp), m.getName() + "/" + args.length + ": same answer: " + rj + " vs " + rp);
            compared++;
        }
        check(compared == defaults.size(), "compared every default: " + compared);
    }

    private static Object outcome(java.lang.reflect.Method m, Object screen, Object[] args) throws Exception {
        try {
            return m.invoke(screen, args);
        } catch (java.lang.reflect.InvocationTargetException e) {
            return "threw " + e.getCause().getClass().getName();   // e.g. handleGameEvents with a non-event sample: both must throw
        }
    }

    /** A screen that records every call to an abstract method and answers with a fixed value. */
    private static forge.gui.interfaces.IGuiGame screen(List<String> calls, boolean portable) {
        return (forge.gui.interfaces.IGuiGame) java.lang.reflect.Proxy.newProxyInstance(forge.gui.interfaces.IGuiGame.class.getClassLoader(),
                new Class<?>[] { forge.gui.interfaces.IGuiGame.class }, (proxy, m, a) -> {
                    if (m.getDeclaringClass() == Object.class) return m.getName().equals("hashCode") ? 1 : m.getName().equals("equals") ? false : "screen";
                    if (m.isDefault()) {
                        return portable ? GuiDefaults.portable((forge.gui.interfaces.IGuiGame) proxy, m, a == null ? new Object[0] : a)
                                : java.lang.reflect.InvocationHandler.invokeDefault(proxy, m, a);
                    }
                    calls.add(m.getName() + java.util.Arrays.deepToString(a == null ? new Object[0] : a));
                    Class<?> r = m.getReturnType();
                    if (r == boolean.class || r == Boolean.class) return true;
                    if (r == int.class || r == Integer.class) return 3;
                    if (r == List.class) return List.of("answer");
                    if (r == forge.gui.interfaces.IGuiGame.OrderResult.class) return new forge.gui.interfaces.IGuiGame.OrderResult<>(List.of("first", "second"), false);
                    if (r == Object.class) return "one";
                    return null;
                });
    }

    private static Object sample(Class<?> t) {
        if (t == String.class) return "text";
        if (t == int.class || t == Integer.class) return 2;
        if (t == long.class) return 5L;
        if (t == boolean.class || t == Boolean.class) return true;
        if (t == List.class || t == Iterable.class || t == java.util.Collection.class) return new ArrayList<>(List.of("x", "y"));
        if (t == java.util.Map.class) return new java.util.HashMap<>();
        if (t == CountDownLatch.class) return new CountDownLatch(0);
        if (t == forge.util.collect.FCollectionView.class) return new forge.util.collect.FCollection<>(List.of("c1", "c2"));
        return null;
    }
}
