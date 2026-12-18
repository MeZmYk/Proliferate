// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;

import forge.game.GameView;
import forge.game.card.CardView;
import forge.game.event.GameEvent;
import forge.game.player.PlayerView;
import forge.gamemodes.match.input.InputConfirm;
import forge.gui.GuiBase;
import forge.gui.interfaces.IGuiGame;
import forge.util.Localizer;
import forge.util.collect.FCollectionView;

/**
 * R22 artsweep: runs one of IGuiGame's default methods for HeadlessGui's dynamic proxy.
 *
 * Desktop: InvocationHandler.invokeDefault (Java 16), exactly as before. Android has no invokeDefault at all (not in any
 * API level), so on the phone the FIRST default method Forge called on a player's screen (setGameView, updatePhase,
 * updateStack, handleGameEvents, ... at the very start of every game) threw NoSuchMethodError on the game thread: no
 * game could run on a real phone. The PC harness never saw it (HotSpot has the method).
 *
 * Android (or -Dmtgar.guiDefaults=portable on the PC): the bodies of IGuiGame's default methods written out here, calling
 * the proxy's other methods exactly as Forge's defaults do (they come back into HeadlessGui.invoke). The void defaults
 * that do nothing are listed in NO_OPS. PlatformTests checks that every default method of IGuiGame is known here, so a
 * Forge update that adds one fails a test instead of a game.
 */
final class GuiDefaults {
    private GuiDefaults() {}

    /** True = the written-out bodies below (Android; on the PC with -Dmtgar.guiDefaults=portable, to test them). */
    static final boolean PORTABLE = Platform.ANDROID || "portable".equals(System.getProperty("mtgar.guiDefaults"));

    /** IGuiGame's default methods whose body is empty ({}): nothing to do. */
    static final Set<String> NO_OPS = Set.of("updateDrawOffer", "showCoinFlip", "showFlipOntoBattlefield", "endFlipOntoBattlefield",
            "updatePhase", "updateTurn", "updatePlayerControl", "enableOverlay", "disableOverlay", "showManaPool", "hideManaPool",
            "updateStack", "onSnapshotRestored", "notifyStackAddition", "notifyStackRemoval", "handleLandPlayed", "updateZones",
            "updateCards", "refreshCardDetails", "refreshField", "updateManaPool", "updateLives", "updateShards",
            "updateDependencies", "openZones", "showRevealedCards", "hideRevealedCards", "refreshYieldUi", "applyDelta");

    /** The default methods written out in portable() (name/number of parameters). */
    static final Set<String> WRITTEN = Set.of("isLibgdxPort/0", "setGameView/2", "showPromptMessage/2", "updateButtons/4",
            "updateButtons/7", "handleGameEvents/1", "updateCard/1", "updateCardsNetSafe/1", "message/1", "showErrorDialog/1",
            "showConfirmDialog/2", "showConfirmDialog/4", "confirm/2", "getChoices/4", "one/2", "many/5", "many/6", "order/4",
            "order/8", "canPickStackTargets/0", "awaitInput/1");

    static String key(Method m) {
        return m.getName() + "/" + m.getParameterCount();
    }

    /** True when portable() knows this default method (PlatformTests: every default of IGuiGame). */
    static boolean knows(Method m) {
        return WRITTEN.contains(key(m)) || (NO_OPS.contains(m.getName()) && m.getReturnType() == void.class);
    }

    /** HeadlessGui.invoke for a default method of IGuiGame. */
    static Object call(Object proxy, Method m, Object[] a) throws Throwable {
        if (!PORTABLE) return Jdk.invokeDefault(proxy, m, a);
        return portable((IGuiGame) proxy, m, a == null ? new Object[0] : a);
    }

    /** Kept in its own class: ART never links a call it cannot resolve unless it runs it (it does not on Android). */
    private static final class Jdk {
        static Object invokeDefault(Object proxy, Method m, Object[] a) throws Throwable {
            return InvocationHandler.invokeDefault(proxy, m, a);
        }
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    static Object portable(IGuiGame g, Method m, Object[] a) throws Throwable {
        switch (key(m)) {
            case "isLibgdxPort/0": return GuiBase.getInterface().isLibgdxPort();
            case "setGameView/2": g.setGameView((GameView) a[0]); return null;
            case "showPromptMessage/2": g.showPromptMessage((PlayerView) a[0], (String) a[1], null); return null;
            case "updateButtons/4":
                g.updateButtons((PlayerView) a[0], Localizer.getInstance().getMessage("lblOK"), Localizer.getInstance().getMessage("lblCancel"),
                        (Boolean) a[1], (Boolean) a[2], (Boolean) a[3]);
                return null;
            case "updateButtons/7":
                g.updateButtons((PlayerView) a[0], (String) a[1], (String) a[2], (Boolean) a[3], (Boolean) a[4], (Boolean) a[5]);
                return null;
            case "handleGameEvents/1":
                for (GameEvent e : (List<GameEvent>) a[0]) g.handleGameEvent(e);
                return null;
            case "updateCard/1": g.updateCards(Collections.singleton((CardView) a[0])); return null;
            case "updateCardsNetSafe/1": {
                FCollectionView<CardView> cards = (FCollectionView<CardView>) a[0];
                g.updateCards(g.isNetGame() ? cards.threadSafeIterable() : cards);
                return null;
            }
            case "message/1": g.message((String) a[0], "Forge"); return null;
            case "showErrorDialog/1": g.showErrorDialog((String) a[0], "Error"); return null;
            case "showConfirmDialog/2":
                return g.showConfirmDialog((String) a[0], (String) a[1], InputConfirm.defaultOptions.get(0), InputConfirm.defaultOptions.get(1), true);
            case "showConfirmDialog/4":
                return g.showConfirmDialog((String) a[0], (String) a[1], (String) a[2], (String) a[3], true);
            case "confirm/2": return g.confirm((CardView) a[0], (String) a[1], true, InputConfirm.defaultOptions);
            case "getChoices/4": return g.getChoices((String) a[0], (Integer) a[1], (Integer) a[2], (List) a[3], null, null);
            case "one/2": return g.one((String) a[0], (List) a[1], null);
            case "many/5": return g.many((String) a[0], (String) a[1], (Integer) a[2], (Integer) a[2], (List) a[3], null, (CardView) a[4]);
            case "many/6": return g.many((String) a[0], (String) a[1], (Integer) a[2], (Integer) a[3], (List) a[4], null, (CardView) a[5]);
            case "order/4": return g.order((String) a[0], (String) a[1], 0, 0, (List) a[2], null, (CardView) a[3], false, false).ordered();
            case "order/8":
                return g.order((String) a[0], (String) a[1], (Integer) a[2], (Integer) a[3], (List) a[4], (List) a[5], (CardView) a[6],
                        (Boolean) a[7], false).ordered();
            case "canPickStackTargets/0": return false;
            case "awaitInput/1": ((CountDownLatch) a[0]).await(); return null;
            default:
                break;
        }
        if (NO_OPS.contains(m.getName()) && m.getReturnType() == void.class) return null;
        // a default method Forge added later (PlatformTests catches this on the PC): the neutral answer, said once
        if (WARNED.add(key(m))) System.err.println("GuiDefaults: unknown IGuiGame default " + m + ", answering neutral");
        Class<?> r = m.getReturnType();
        if (r == boolean.class) return false;
        if (r == int.class) return 0;
        if (r == long.class) return 0L;
        if (r == double.class) return 0d;
        if (r == float.class) return 0f;
        if (r == short.class) return (short) 0;
        if (r == byte.class) return (byte) 0;
        if (r == char.class) return (char) 0;
        return null;
    }

    private static final Set<String> WARNED = java.util.concurrent.ConcurrentHashMap.newKeySet();
}
