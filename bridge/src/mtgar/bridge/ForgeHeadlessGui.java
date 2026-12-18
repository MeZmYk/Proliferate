// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.function.Consumer;

import org.jupnp.UpnpServiceConfiguration;

import forge.gamemodes.match.HostedMatch;
import forge.gui.FThreads;
import forge.gui.download.GuiDownloadService;
import forge.gui.interfaces.IGuiBase;
import forge.gui.interfaces.IGuiGame;
import forge.item.PaperCard;
import forge.localinstance.skin.FSkinProp;
import forge.localinstance.skin.ISkinImage;
import forge.sound.IAudioClip;
import forge.sound.IAudioMusic;
import forge.util.BuildInfo;
import forge.util.FSerializableFunction;
import forge.util.ImageFetcher;

/**
 * R21 arch: Forge's IGuiBase without java.awt / javax.swing, for the Android app (docs/ANDROID-PLAN.md) and for
 * checking that path on the PC (-Dproliferate.forgeGui=headless, see Platform). The desktop app keeps GuiDesktop.
 *
 * What the bridge needs from Forge's GUI layer is small: Forge's "UI thread" (FThreads.invokeInEdt*: HeadlessGui
 * flushes it before reading a prompt, so it must behave like Swing's event thread: one thread, in order, and
 * invokeInEdtAndWait runs inline when already on it), the assets folder, and harmless answers to the dialogs Forge
 * shows outside a match (the bridge's own questions go through HeadlessGui, an IGuiGame, not through here).
 *
 *   isRunningOnDesktop() false: Forge's profile and cache folders become ASSETS/data and ASSETS/cache (or the
 *                       forge.ios.userDir / forge.ios.cacheDir system properties when both are set:
 *                       ForgeProfileProperties.getDefaultDirs). On Android user.home is empty, so the desktop branch
 *                       would throw there.
 *   isLibgdxPort()      false, like GuiDesktop: Forge's mobile UI shortcuts (PlayerControllerHuman, InputPayMana,
 *                       InputConfirm...) change prompts the bridge relies on.
 *   GuiBase.setIsAndroid is NOT set by the bridge: it would turn off the full card load (FModel) and change the AI's
 *                       Monte-Carlo settings (HostedMatch). The phone plays the same game as the PC.
 * Dialogs answer like GuiDesktop does when headless: an option dialog is "dismissed" (-1, never the default: that
 * could approve a destructive confirmation), an input dialog returns its initial input, a file dialog is cancelled.
 */
public final class ForgeHeadlessGui implements IGuiBase {
    private final String assetsDir;
    /** Forge's "UI thread" (Swing's event thread on the desktop). */
    private final ExecutorService edt;
    private volatile Thread edtThread;

    /** assetsDir = the folder that holds res/ ("" = the working folder; otherwise it ends with a separator). */
    public ForgeHeadlessGui(String assetsDir) {
        String d = assetsDir == null ? "" : assetsDir;
        if (!d.isEmpty() && !d.endsWith("/") && !d.endsWith(File.separator)) d = d + "/";
        this.assetsDir = d;
        this.edt = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "forge-ui");
            t.setDaemon(true);
            edtThread = t;
            return t;
        });
    }

    @Override public boolean isRunningOnDesktop() { return false; }
    @Override public boolean isLibgdxPort() { return false; }
    @Override public String getCurrentVersion() { return BuildInfo.getVersionString(); }
    @Override public String getUserAgent() { return "Forge/" + getCurrentVersion() + " (proliferate-headless)"; }
    @Override public String getAssetsDir() { return assetsDir; }

    // ------------------------------------------------------------------ Forge's UI thread

    @Override
    public void invokeInEdtNow(Runnable proc) {
        proc.run();
    }

    @Override
    public void invokeInEdtLater(Runnable proc) {
        edt.execute(proc);
    }

    @Override
    public void invokeInEdtAndWait(Runnable proc) {
        if (isGuiThread()) {
            proc.run();
            return;
        }
        FutureTask<Void> task = new FutureTask<>(proc, null);
        edt.execute(task);
        try {
            task.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        } catch (ExecutionException e) {
            Throwable c = e.getCause();
            if (c instanceof RuntimeException) throw (RuntimeException) c;
            if (c instanceof Error) throw (Error) c;
            throw new RuntimeException(c);
        }
    }

    @Override
    public boolean isGuiThread() {
        return Thread.currentThread() == edtThread;
    }

    @Override
    public void runBackgroundTask(String message, Runnable task) {
        FThreads.invokeInBackgroundThread(task);
    }

    // ------------------------------------------------------------------ pictures, skins, sound: none here

    private static final ImageFetcher NO_IMAGES = new ImageFetcher() {
        @Override
        protected Runnable getDownloadTask(String[] toArray, String destPath, Runnable notifyObservers) {
            return () -> { };   // card pictures come from the web app's own image cache, never from Forge
        }
    };

    @Override public ImageFetcher getImageFetcher() { return NO_IMAGES; }
    @Override public ISkinImage getSkinIcon(FSkinProp skinProp) { return null; }
    @Override public ISkinImage getUnskinnedIcon(String path) { return null; }
    @Override public ISkinImage getCardArt(PaperCard card, boolean backFace) { return null; }
    @Override public ISkinImage createLayeredImage(PaperCard card, FSkinProp background, String overlayFilename, float opacity) { return null; }
    @Override public void clearImageCache() { }
    @Override public String encodeSymbols(String str, boolean formatReminderText) { return str; }
    @Override public int getAvatarCount() { return 0; }
    @Override public int getSleevesCount() { return 0; }
    @Override public float getScreenScale() { return 1f; }
    @Override public void preventSystemSleep(boolean preventSleep) { }

    private static final class Silent implements IAudioClip, IAudioMusic {
        @Override public void play(float value) { }
        @Override public boolean isDone() { return true; }
        @Override public void stop() { }
        @Override public void loop() { }
        @Override public void dispose() { }
        @Override public void play(Runnable onComplete) { if (onComplete != null) onComplete.run(); }
        @Override public void pause() { }
        @Override public void resume() { }
        @Override public void setVolume(float value) { }
        @Override public boolean isPlaying() { return false; }
    }

    @Override public boolean isSupportedAudioFormat(File file) { return false; }
    @Override public IAudioClip createAudioClip(String filename) { return new Silent(); }
    @Override public IAudioMusic createAudioMusic(String filename) { return new Silent(); }
    @Override public void startAltSoundSystem(String filename, boolean isSynchronized) { }

    // ------------------------------------------------------------------ dialogs: the answers GuiDesktop gives headless

    private static void suppressed(String title, String message, String outcome) {
        System.err.printf("[headless] %s: %s (%s)%n", title, message, outcome);
    }

    @Override
    public void showCardList(String title, String message, List<PaperCard> list) {
        suppressed(title, message, "card list not shown");
    }

    @Override
    public boolean showBoxedProduct(String title, String message, List<PaperCard> list) {
        suppressed(title, message, "boxed product not shown");
        return true;
    }

    @Override
    public void showBugReportDialog(String title, String text, boolean showExitAppBtn) {
        suppressed(title, text, "bug report");
    }

    @Override
    public void showImageDialog(ISkinImage image, String message, String title) {
        suppressed(title, message, "dismissed");
    }

    @Override
    public int showOptionDialog(String message, String title, FSkinProp icon, List<String> options, int defaultOption) {
        suppressed(title, message, "dismissed, no option chosen");
        return -1;   // like FOptionPane closed without a choice (GuiDesktop headless): never silently "Yes"
    }

    @Override
    public String showInputDialog(String message, String title, FSkinProp icon, String initialInput, List<String> inputOptions, boolean isNumeric) {
        String fallback = initialInput != null ? initialInput
                : inputOptions != null && !inputOptions.isEmpty() ? inputOptions.get(0)
                : isNumeric ? "0" : "";
        suppressed(title, message, "using initial input: " + fallback);
        return fallback;
    }

    @Override
    public String showFileDialog(String title, String defaultDir) {
        suppressed(title, "file chooser", "cancelled");
        return null;
    }

    @Override
    public File getSaveFile(File defaultFile) {
        return defaultFile;
    }

    @Override
    public <T> List<T> order(String title, String top, int remainingObjectsMin, int remainingObjectsMax, List<T> sourceChoices, List<T> destChoices) {
        List<T> out = new ArrayList<>();
        if (destChoices != null) out.addAll(destChoices);
        if (sourceChoices != null) out.addAll(sourceChoices);
        return out;   // the order Forge gave
    }

    @Override
    public <T> List<T> getChoices(String message, int min, int max, Collection<T> choices, Collection<T> selected, FSerializableFunction<T, String> display) {
        List<T> out = new ArrayList<>();
        if (selected != null) out.addAll(selected);
        if (choices != null) for (T c : choices) {
            if (out.size() >= Math.max(0, min)) break;
            if (!out.contains(c)) out.add(c);
        }
        return out;   // the fewest Forge accepts
    }

    @Override
    public PaperCard chooseCard(String title, String message, List<PaperCard> list) {
        return null;
    }

    @Override public void showSpellShop() { }
    @Override public void showBazaar() { }

    @Override
    public void download(GuiDownloadService service, Consumer<Boolean> callback) {
        if (callback != null) callback.accept(false);   // no Forge downloads: card data ships with the app
    }

    @Override public void copyToClipboard(String text) { }
    @Override public void browseToUrl(String url) { }

    // ------------------------------------------------------------------ Forge's own match screens and network play: unused

    @Override
    public IGuiGame getNewGuiGame() {
        throw new UnsupportedOperationException("Forge's match screen is not used by the bridge (HeadlessGui is the game's GUI)");
    }

    @Override
    public HostedMatch hostMatch() {
        return new HostedMatch();
    }

    @Override public UpnpServiceConfiguration getUpnpPlatformService() { return null; }
    @Override public boolean hasNetGame() { return false; }
}
