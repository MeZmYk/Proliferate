// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.function.Function;

import com.google.gson.JsonObject;

import forge.card.mana.ManaAtom;
import forge.card.MagicColor;
import forge.game.Game;
import forge.game.GameEntityView;
import forge.game.card.Card;
import forge.game.card.CardView;
import forge.game.card.CounterEnumType;
import forge.game.player.Player;
import forge.game.player.PlayerView;
import forge.game.spellability.SpellAbility;
import forge.game.spellability.SpellAbilityView;
import forge.game.spellability.StackItemView;
import forge.game.zone.ZoneType;
import forge.gamemodes.match.input.Input;
import forge.gamemodes.match.input.InputConfirm;
import forge.gamemodes.match.input.InputConfirmMulligan;
import forge.gamemodes.match.input.InputLondonMulligan;
import forge.gamemodes.match.input.InputPayMana;
import forge.gamemodes.match.input.InputSelectEntitiesFromList;
import forge.gamemodes.match.input.InputSelectTargets;
import forge.gui.FThreads;
import forge.gui.interfaces.IGuiGame;

/**
 * A "screen" for Forge's human controller that has no screen: every question Forge would show
 * the human becomes a JSON decision for our client (via Decider).
 *
 * Forge asks the human two kinds of questions:
 *  1. Dialogs ("choose one of these", "yes or no?", "order these") -> handled in dialog() below.
 *  2. "Inputs": click-based prompts (pick targets, tap lands for mana, choose cards to discard,
 *     mulligan...). Forge waits for them in awaitInput(); we answer them there one click at a
 *     time: each decision lists the clicks Forge would accept (cards, players, OK/Cancel buttons).
 *
 * IGuiGame has ~100 methods, almost all screen refreshes we can ignore, so instead of writing them
 * all we use a Java "dynamic proxy": one handler method that sees every call by name.
 */
public final class HeadlessGui implements InvocationHandler {

    private final BridgeController controller;
    private final Decider decider;

    // What Forge last showed on the prompt bar and buttons (set from Forge's UI thread).
    private volatile String prompt = "";
    private volatile String button1 = "", button2 = "";
    private volatile boolean button1On = false, button2On = false;

    private HeadlessGui(BridgeController controller, Decider decider) {
        this.controller = controller;
        this.decider = decider;
    }

    public static IGuiGame create(BridgeController controller, Decider decider) {
        HeadlessGui gui = new HeadlessGui(controller, decider);
        decider.sourceProvider = gui::currentSource;
        decider.abilityProvider = gui::currentAbility;   // R16 prompt
        return (IGuiGame) Proxy.newProxyInstance(IGuiGame.class.getClassLoader(),
                new Class<?>[] { IGuiGame.class }, gui);
    }

    // ------------------------------------------------------------------ revealed cards and "source" (QA round 2)

    /** Cards Forge is revealing to this player right now (between showRevealedCards and hideRevealedCards). */
    private volatile List<CardView> revealed = null;

    /** The revealed cards as card JSON (Forge has made them visible to us for the reveal). */
    private com.google.gson.JsonArray revealedJson(List<CardView> views) {
        com.google.gson.JsonArray a = new com.google.gson.JsonArray();
        for (CardView cv : views) {
            Card c = game().findById(cv.getId());
            if (c != null) a.add(ViewJson.card(c, me()));
            else {
                JsonObject j = new JsonObject();
                j.addProperty("id", cv.getId());
                j.addProperty("name", cv.getName());
                a.add(j);
            }
        }
        return a;
    }

    /**
     * The card a question is about, as card JSON, or null: the spell/ability of the open click prompt (targets, paying,
     * choosing cards), else the one Forge's controller is working on (casting, choosing a mode/card/number, yes/no),
     * else the one resolving on the stack.
     */
    JsonObject currentSource() {
        SpellAbility sa = currentSa();
        Card host = sa == null ? null : sa.getHostCard();
        if (host == null) return null;
        Card now = game().findById(host.getId());
        Card c = now != null ? now : host;
        return ViewJson.card(c, me(), castingByMe(sa, c));   // R15 live-owner: see castingByMe
    }

    /**
     * R15 live-owner (owner's deck: Velomachus Lorehold cast Lorehold Command from the top of the library): a spell this
     * player is casting from a hidden zone (library, cast "without paying" from among cards they looked at) is still in
     * that zone while Forge asks for its modes, X and targets, so the question showed "(hidden)" as its card and
     * "(hidden card): ..." on every mode, and the table could not read "Choose two". The caster knows the card.
     */
    private boolean castingByMe(SpellAbility sa, Card c) {
        try {
            return sa != null && c != null && sa.getHostCard() != null && sa.getHostCard().getId() == c.getId()
                    && sa.getActivatingPlayer() != null && me().equals(sa.getActivatingPlayer().getView());
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * R16 prompt: what the spell / ability of currentSource does, {"abilityText":"Balefire Liege deals 3 damage to target
     * player or planeswalker.", "abilityTrigger":"Whenever you cast a red spell, Balefire Liege deals ..."} (the second only
     * for a triggered ability), or null. Never for a card this player may not see. See AbilityText.
     */
    JsonObject currentAbility() {
        SpellAbility sa = currentSa();
        Card host = sa == null ? null : sa.getHostCard();
        if (host == null) return null;
        Card now = game().findById(host.getId());
        Card c = now != null ? now : host;
        if (!castingByMe(sa, c) && !CardView.get(c).canBeShownTo(me())) return null;
        String text = AbilityText.of(sa);
        if (text == null) return null;
        JsonObject j = new JsonObject();
        j.addProperty("abilityText", text);
        String trig = AbilityText.triggerOf(sa);
        if (trig != null && !trig.equals(text)) j.addProperty("abilityTrigger", trig);
        return j;
    }

    /** The spell/ability the open question is about (see currentSource), or null. */
    private SpellAbility currentSa() {
        SpellAbility sa = null;
        Input input = controller.getInputQueue().getInput();
        if (input != null) {
            Object f = field(input, "sa");
            if (!(f instanceof SpellAbility)) f = field(input, "saPaidFor");
            if (f instanceof SpellAbility s) sa = s;
        }
        if (sa == null) sa = controller.currentSource();
        if (sa == null && game().getStack().isResolving()) sa = game().getStack().getResolvingAbility();
        return sa;
    }

    /** An explicit source card (Forge passed it to the dialog) as {"source":{card}}, or null. */
    private JsonObject sourceOf(Object cardView) {
        if (!(cardView instanceof CardView cv)) return null;
        Card c = game().findById(cv.getId());
        if (c == null) return null;
        JsonObject j = new JsonObject();
        j.add("source", ViewJson.card(c, me()));
        return j;
    }

    /**
     * Forge's reveal dialog ("Alice reveals ...", "Looking at cards in Bob's library"): no answer is needed, so the
     * client just gets {"type":"reveal","text":"...","cards":[card json...],"source":{card}?} to show the cards.
     */
    private void sendReveal(String message, List<?> items) {
        if (decider.hasConceded()) return;
        List<CardView> views = new ArrayList<>();
        if (items != null) for (Object o : items) if (o instanceof CardView cv) views.add(cv);
        if (views.isEmpty()) return;
        JsonObject msg = new JsonObject();
        msg.addProperty("type", "reveal");
        String text = Decider.cleanText(message, null);
        try {   // R19 rules (#14): "Face-down card leaves the Brannoc's Battlefield: ..." -> "Brannoc's face-down card (X) went to ..."
            List<String> names = new ArrayList<>();
            String owner = null;
            boolean mine = false;
            for (CardView cv : views) {
                if (cv.getName() != null && !cv.getName().isBlank()) names.add(cv.getName());
                if (cv.getOwner() != null) { owner = cv.getOwner().getName(); mine = cv.getOwner() == me(); }
            }
            text = LogWords.revealNotice(text, names, owner, mine);
        } catch (RuntimeException e) {
            // only words
        }
        msg.addProperty("text", text);
        msg.add("cards", revealedJson(views));
        JsonObject src = currentSource();
        if (src != null && src.has("name")) msg.add("source", src);
        decider.send(msg);
    }

    private static JsonObject merge(JsonObject a, JsonObject b) {
        if (a == null) return b;
        if (b == null) return a;
        JsonObject m = a.deepCopy();
        for (var e : b.entrySet()) m.add(e.getKey(), e.getValue());
        return m;
    }

    private PlayerView me() { return controller.getPlayer().getView(); }
    private Game game() { return controller.getGame(); }

    /** 0.3.3 (E-1): questions opened after the game's end. A few are normal; more is an effect that would ask for ever. */
    private static final int ASKED_AFTER_END = 500;
    private int askedAfterEnd = 0;

    /** Ends the game's thread: the game is over and its last effect keeps asking. LiveGame takes it as the game's normal end. */
    static final class GameOverStop extends RuntimeException {
        GameOverStop() { super("the game is over", null, false, false); }
    }

    // ------------------------------------------------------------------ the one entry point

    @Override
    public Object invoke(Object proxy, Method m, Object[] a) throws Throwable {
        String name = m.getName();
        switch (name) {
            // --- things we record or pass on, no answer needed
            case "showPromptMessage":
                if (a.length == 3) prompt = String.valueOf(a[1]);
                else return GuiDefaults.call(proxy, m, a);
                return null;
            case "updateButtons":
                if (a.length == 6) {
                    button1 = String.valueOf(a[1]); button2 = String.valueOf(a[2]);
                    button1On = (Boolean) a[3]; button2On = (Boolean) a[4];
                    return null;
                }
                return GuiDefaults.call(proxy, m, a);
            case "message":
            case "showErrorDialog":
                if (a.length == 2) { decider.note("message", Decider.cleanText(String.valueOf(a[0]), null)); return null; }
                return GuiDefaults.call(proxy, m, a);
            case "awaitInput":
                awaitInput((CountDownLatch) a[0]);
                return null;
            case "showRevealedCards": {   // QA R2-4: remember what is being revealed, for the prompt that follows
                List<CardView> list = new ArrayList<>();
                if (a[0] instanceof Iterable<?> it) for (Object o : it) if (o instanceof CardView cv) list.add(cv);
                revealed = list;
                return null;
            }
            case "hideRevealedCards":
                revealed = null;
                return null;
            case "reveal":   // (message, items): Forge's "look at these" dialog. Tell the client (no answer needed).
                if (a.length == 2) { sendReveal(str(a[0]), (List<?>) a[1]); return null; }
                return null;
            // --- simple facts about this "screen"
            case "getGameView": return game().getView();
            case "isUiSetToSkipPhase": case "isSelecting": case "isGamePaused": case "isNetGame":
                return false;
            case "getDayTime": return null;
            case "toString": return "HeadlessGui(" + controller.getPlayer().getName() + ")";
            case "hashCode": return System.identityHashCode(proxy);
            case "equals": return proxy == a[0];
            default:
                break;
        }
        if (m.isDefault()) {
            return GuiDefaults.call(proxy, m, a);   // Forge's default implementation (R22 artsweep: also on Android, GuiDefaults)
        }
        if (m.getReturnType() == void.class) {
            return null;   // a screen refresh: nothing to do without a screen
        }
        return dialog(name, a, m.getReturnType());
    }

    // ------------------------------------------------------------------ dialogs

    @SuppressWarnings({ "unchecked", "rawtypes" })
    private Object dialog(String name, Object[] a, Class<?> returnType) {
        switch (name) {
            case "getChoices": {   // (message, min, max, choices, selected, display)
                List choices = withoutHeaders((List) a[3]);   // R14 sweep (G-6): Forge's group headers are not choices
                if (choices.isEmpty()) return new ArrayList<>();
                List<Integer> ids = decider.ask("choose", str(a[0]), options(choices, (Function) a[5]), (Integer) a[1], (Integer) a[2], false);
                return pick(choices, ids);
            }
            case "one": {          // (message, choices, display)
                List choices = (List) a[1];
                if (controller.castBack.pending() && !choices.isEmpty()) return choices.get(0);   // R18 undo: backed out: Forge's answer is ignored
                int affordable = controller.numberAffordableMax;
                if (affordable >= 0 && !choices.isEmpty() && choices.get(0) instanceof Integer) {   // chooseNumber (X costs)
                    Decider.Options o = new Decider.Options();
                    for (Object c : choices) o.add(String.valueOf(c), unaffordable((Integer) c, affordable));
                    return choices.get(decider.askOne("number", str(a[0]), o, manaHint(affordable)));
                }
                // Round 10: "choose a pile" (Fact or Fiction...): two options, one per pile, with their cards (Piles)
                if (Piles.isPileChoice(choices)) return Piles.ask(decider, str(a[0]), choices, game(), me());
                // R15 boards-c (G-5): "name a card" (Pithing Needle, Meddling Mage...): not one option per card face Forge knows
                if (choices.size() > NAME_LIST_MAX && choices.get(0) instanceof forge.game.card.CardFaceView) return nameACard(str(a[0]), choices);
                choices = withoutHeaders(choices);   // R14 sweep (G-6)
                if (controller.castBack.here() || controller.castBack.modes()) {   // R18 undo: a spell's modes: the way back, or why not
                    Decider.Options mo = options(choices, (Function) a[2]);
                    int back = controller.castBack.here() ? mo.add("Cancel", controller.castBack.option(null)) : -1;
                    int id = decider.askOne("choose", str(a[0]), mo, back >= 0 ? null : backWhy(null, false));
                    if (id == back) { controller.castBack.request(); return choices.get(0); }
                    return choices.get(id);
                }
                return choices.get(decider.askOne("choose", str(a[0]), options(choices, (Function) a[2])));
            }
            case "oneOrNone": {    // (message, choices)
                if (controller.castBack.pending()) return null;   // R18 undo
                List choices = withoutHeaders((List) a[1]);   // R14 sweep (G-6)
                Decider.Options o = options(choices, null);
                // QA R2-8: targets on the stack (Counterspell): "Cancel" as a cancel button, not a "None" row
                boolean stackItems = choices.stream().anyMatch(c -> c instanceof StackItemView);
                int none = stackItems ? o.add("Cancel", button("cancel")) : o.add("None");
                int id = decider.askOne("choose", str(a[0]), o);
                return id == none ? null : choices.get(id);
            }
            case "many": {         // (title, topCaption, min, max, source, dest, card): "choose some of these"
                // Same mapping as Forge's AbstractGuiGame.many: min/max chosen = how many may stay behind
                List source = (List) a[4];
                int min = (Integer) a[2], max = (Integer) a[3];
                JsonObject src = sourceOf(a[6]);
                if (controller.castBack.pending()) return new ArrayList<>();   // R18 undo
                if (max == 1) {
                    if (source.isEmpty()) return new ArrayList<>();
                    Decider.Options mo = options(source, null);
                    int back = controller.castBack.here() ? mo.add("Cancel", controller.castBack.option(null)) : -1;   // R18 undo (one kicker)
                    List<Integer> ids = decider.ask("choose", str(a[0]), mo, Math.min(Math.max(min, 0), source.size()),
                            Math.min(1, source.size()), false, src);
                    if (back >= 0 && ids.contains(back)) { controller.castBack.request(); return new ArrayList<>(); }
                    return pick(source, ids);
                }
                int remainMax = min >= 0 ? source.size() - min : -1;
                int remainMin = max >= 0 ? source.size() - max : -1;
                return orderOrPick("choose", str(a[0]) + " " + str(a[1]), remainMin, remainMax, source, (List) a[5], false, src);
            }
            case "order": {        // (title, top, remainMin, remainMax, source, dest, card, sideboarding, remember)
                List result = orderOrPick("order", str(a[0]) + " (first = " + str(a[1]) + ")",
                        (Integer) a[2], (Integer) a[3], (List) a[4], (List) a[5], true, sourceOf(a[6]));
                return new IGuiGame.OrderResult<>(result, false);
            }
            case "confirm": {      // (card, question, defaultIsYes, buttonLabels)
                List<String> labels = (List<String>) a[3];
                Decider.Options o = new Decider.Options();
                for (String l : labels) o.add(l);
                // Dec 10: say which card the question is about ("Do you want to pay 2 life?" -> Sacred Foundry), so the
                // client can show it. Only "card" is added; old clients ignore it.
                JsonObject about = a[0] == null ? null : extraOf(a[0]);
                if (about != null && !about.has("card")) about = null;
                // R14 engine: "Do you want to play/cast/put <that card>?" about a card other than the source: always asked
                if (about != null && OFFER_ASK.matcher(str(a[1])).find()) about.addProperty("important", true);
                return decider.askOne("confirm", str(a[1]), o, defaultNo(merge(about, sourceOf(a[0])), a[2])) == 0;   // R15 boards-a: defaultNo
            }
            case "showConfirmDialog": {   // (message, title, yes, no, defaultYes)
                Decider.Options o = new Decider.Options();
                o.add(str(a[2]));
                o.add(str(a[3]));
                return decider.askOne("confirm", str(a[0]), o, defaultNo(null, a[4])) == 0;   // R15 boards-a: defaultNo
            }
            case "showOptionDialog": {    // (message, title, icon, options, default)
                List<String> labels = (List<String>) a[3];
                Decider.Options o = new Decider.Options();
                for (String l : labels) o.add(l);
                return decider.askOne("choose", str(a[0]), o);
            }
            case "showInputDialog": {     // (message, title, icon, initial, inputOptions, isNumeric)
                List<String> labels = (List<String>) a[4];
                if (labels == null || labels.isEmpty()) {       // free text: reply {"text":"..."}
                    boolean numeric = (Boolean) a[5];
                    JsonObject q = Decider.question("text", str(a[0]), new Decider.Options(), 0, 0);
                    q.addProperty("initial", str(a[3]));
                    q.addProperty("numeric", numeric);
                    JsonObject r = decider.askRaw(q, reply -> {
                        if (!reply.has("text")) return "reply needs \"text\": \"...\"";
                        if (numeric && !reply.get("text").getAsString().trim().matches("-?\\d+")) return "type a whole number";
                        return null;
                    });
                    return r == null ? a[3] : r.get("text").getAsString().trim();
                }
                Decider.Options o = new Decider.Options();
                for (String l : labels) o.add(l);
                return labels.get(decider.askOne("choose", str(a[0]), o));
            }
            case "getInteger": {          // (message, min, max, sortDesc|cutoff)
                int min = (Integer) a[1], max = (Integer) a[2];
                int affordable = controller.numberAffordableMax;   // QA #16: -1 = not a mana amount
                // QA3 N4: X of a spell being cast may be cancelled (Forge then takes the cast back): a "Cancel" button
                // option, always the last one; null is Forge's "cancelled" answer (see BridgeController.announceRequirements)
                boolean cancellable = controller.announceCancellable;
                if (max - min <= 40) {     // short range: one option per number
                    Decider.Options o = new Decider.Options();
                    for (int i = min; i <= max; i++) o.add(String.valueOf(i), unaffordable(i, affordable));
                    int cancel = cancellable ? o.add("Cancel", controller.castBack.option(button("cancel"))) : -1;   // R18 undo: castBack
                    int id = decider.askOne("number", str(a[0]), o, backWhy(manaHint(affordable), cancellable));
                    return id == cancel ? null : min + id;
                }
                // long range (e.g. "any number"): reply {"number": n} (or {"choose":[id]} for the Cancel button)
                Decider.Options o = new Decider.Options();
                int cancel = cancellable ? o.add("Cancel", controller.castBack.option(button("cancel"))) : -1;   // R18 undo: castBack
                JsonObject q = Decider.question("number", str(a[0]), o, min, max);
                JsonObject hint = backWhy(manaHint(affordable), cancellable);
                if (hint != null) for (var e : hint.entrySet()) q.add(e.getKey(), e.getValue());
                JsonObject r = decider.askRaw(q, reply -> {
                    if (cancel >= 0 && reply.has("choose")) {
                        var c = reply.get("choose");
                        int id = c.isJsonArray() ? (c.getAsJsonArray().size() == 1 ? c.getAsJsonArray().get(0).getAsInt() : -1) : c.getAsInt();
                        return id == cancel ? null : "Choose " + cancel + " (Cancel), or send \"number\": n";
                    }
                    if (!reply.has("number")) return "Reply needs \"number\": n (between " + min + " and " + max + ")";
                    int n;
                    try { n = Decider.strictInt(reply.get("number")); }   // R15 boards-b: no silent wrap (4294967297 -> 1)
                    catch (IllegalArgumentException e) { return "The number must be a whole number between " + min + " and " + max; }
                    return n < min || n > max ? "The number must be between " + min + " and " + max : null;
                });
                if (r == null) return min;
                return cancel >= 0 && r.has("choose") ? null : Integer.valueOf(Decider.strictInt(r.get("number")));
            }
            case "chooseSingleEntityForEffect": {   // (title, options, delayedReveal, isOptional)
                List choices = withoutHeaders((List) a[1]);   // R14 sweep (G-6): "--PERMANENTS:--" (Deflecting Palm)
                Decider.Options o = options(choices, null);
                int none = (Boolean) a[3] ? o.add("None") : -1;
                int id = decider.askOne("choose", str(a[0]), o, sourceChoice(choices, o));   // R17 choices
                return id == none ? null : choices.get(id);
            }
            case "chooseEntitiesForEffect": {       // (title, options, min, max, delayedReveal)
                List choices = withoutHeaders((List) a[1]);   // R14 sweep (G-6)
                List<Integer> ids = decider.ask("choose", str(a[0]), options(choices, null), (Integer) a[2], (Integer) a[3], false);
                return pick(choices, ids);
            }
            case "getAbilityToPlay": {   // (card, abilities, triggerEvent)
                List choices = (List) a[1];
                // Same rule as Forge's desktop screen: with only one ability, don't ask.
                if (choices.isEmpty()) return null;
                if (choices.size() == 1) return choices.get(0);
                Decider.Options o = options(choices, null);
                int cancel = o.add("Cancel");
                int id = decider.askOne("chooseAbility", "Which ability of " + labelOf(a[0], null) + "?", o, sourceOf(a[0]));
                return id == cancel ? null : choices.get(id);
            }
            case "assignCombatDamage":     // (attacker, blockers, damage, defender, overrideOrder, maySkip)
                return assignCombatDamage((CardView) a[0], (List<CardView>) a[1], (Integer) a[2],
                        (GameEntityView) a[3], (Boolean) a[4], (Boolean) a[5]);
            case "assignGenericAmount":    // (source, target -> max, amount, atLeastOne, label): e.g. divided damage
                return assignGenericAmount((CardView) a[0], (Map<Object, Integer>) a[1], (Integer) a[2], (Boolean) a[3], str(a[4]));
            case "insertInList": {         // (title, newItem, oldItems): same as Forge's AbstractGuiGame.insertInList
                List old = (List) a[2];
                Decider.Options o = new Decider.Options();
                o.add("At the start");
                for (Object x : old) o.add("After " + labelOf(x, null), extraOf(x));
                int id = decider.askOne("choose", str(a[0]) + ": where does " + labelOf(a[1], null) + " go?", o);
                List result = new ArrayList(old);
                result.add(id, a[1]);
                return result;
            }
            case "manipulateCardList":     // (title, cards, manipulable, toTop, toBottom, toAnywhere): scry etc.
                return manipulateCardList(str(a[0]), (Iterable<CardView>) a[1], (Iterable<CardView>) a[2],
                        (Boolean) a[3], (Boolean) a[4], (Boolean) a[5]);
            default:
                decider.autoDecided("gui:" + name, "Not handled by the bridge; returned a default");
                return defaultValue(returnType);
        }
    }

    /**
     * R14 sweep (G-6): Forge's list dialogs put group headers among the choices ("--CARDS ON BATTLEFIELD:--" strings in
     * stack-target lists, "--PERMANENTS:--" pseudo-cards with a negative id in "choose a source"). They were offered as
     * options; choosing one changed nothing and the same question came back (a loop for scripts, a dead click for players).
     * They are left out (Piles' pile markers are handled before this).
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    static List withoutHeaders(List choices) {
        if (choices == null) return choices;
        List out = null;
        for (int i = 0; i < choices.size(); i++) {
            Object c = choices.get(i);
            String name = c instanceof CardView cv && cv.getId() < 0 ? cv.getName() : c instanceof String s ? s : null;
            boolean header = name != null && name.startsWith("--") && name.trim().endsWith("--");
            if (header && out == null) out = new ArrayList(choices.subList(0, i));
            else if (!header && out != null) out.add(c);
        }
        return out == null ? choices : out;
    }

    // ------------------------------------------------------------------ choosing / ordering helpers

    /** Ask for between min and max of the choices; returns the chosen ids (in the client's order). */
    @SuppressWarnings("rawtypes")
    private List<Integer> chooseSome(String kind, String prompt, List choices, Function<Object, String> display,
                                     int min, int max, boolean ordered) {
        if (choices.isEmpty()) return new ArrayList<>();
        return decider.ask(kind, prompt, options(choices, display), Math.min(min, choices.size()),
                Math.min(max, choices.size()), ordered);
    }

    /**
     * Forge's "dual list" dialog: move some items from source to the chosen list and put them in order.
     * remainMin/remainMax = how many may stay unchosen (-1 = any; 0/0 = choose and order them all).
     * dest = items Forge already put in the chosen list (they can be taken out again).
     * Returns the chosen list, in order.
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    private List orderOrPick(String kind, String prompt, int remainMin, int remainMax, List source, List dest, boolean ordered,
                             JsonObject extra) {
        List all = new ArrayList(source);
        if (dest != null) all.addAll(dest);
        int n = all.size();
        int min = remainMax < 0 ? 0 : Math.max(0, n - remainMax);
        int max = remainMax < 0 ? n : Math.min(n, n - Math.max(remainMin, 0));
        if (n == 0 || max == 0) return new ArrayList();
        if (min == n && n == 1) return all;   // one item that must be chosen: nothing to ask
        Decider.Options opts = options(all, null);
        if ("order".equals(kind)) extra = merge(extra, describeOrderItems(opts, all));   // R17 choices (+ "autoOrder")
        // R18 undo: optional costs / delve while casting: the way back (a "Cancel" castBack option)
        int back = "choose".equals(kind) && !ordered && controller.castBack.here() ? opts.add("Cancel", controller.castBack.option(null)) : -1;
        List<Integer> ids = decider.ask(kind, prompt, opts, min, back >= 0 ? Math.max(max, 1) : max, ordered, extra);
        if (back >= 0 && ids.contains(back)) { controller.castBack.request(); return new ArrayList(); }
        return pick(all, ids);
    }

    /** R18 undo: "backWhy" (plain words) on a cast-family question (a number, a mode) that has no way back. */
    private JsonObject backWhy(JsonObject extra, boolean hasBack) {
        if (hasBack) return extra;
        String why = controller.castBack.whyNoBack(game(), currentSa());
        if (why == null) return extra;
        JsonObject x = extra == null ? new JsonObject() : extra;
        x.addProperty("backWhy", why);
        return x;
    }

    /**
     * R17 choices (owner, Deflecting Palm: "It's only going to be a source that's going to be dealing me damage, so I'm not
     * sure why it was showing me lands"): Forge's "choose a source" (ChooseSource: Deflecting Palm, Circle of Protection,
     * Healing Salve's kin) lists every permanent, every stack item and the command zone. Every one stays choosable; each
     * option gets "rank" (0 = attacking you or your planeswalker / blocking your creature, 1 = other attackers and blockers
     * and opponents' spells on the stack, 2 = other creatures and planeswalkers and your own stack items, 3 = everything else:
     * lands, other permanents, this very spell, the command zone) and "likely" (a few words: "attacking you"), and the
     * decision gets "sourceChoice": true, so the table can let the player click the likely ones on the board.
     * Null (nothing added) for any other question.
     */
    @SuppressWarnings("rawtypes")
    private JsonObject sourceChoice(List choices, Decider.Options o) {
        try {
            SpellAbility sa = currentSa();
            boolean api = sa != null && sa.getApi() == forge.game.ability.ApiType.ChooseSource;
            if (!api) return null;
            Player me = controller.getPlayer();
            forge.game.combat.Combat combat = game().getCombat();
            Card asking = sa.getHostCard();
            for (int i = 0; i < choices.size() && i < o.json.size(); i++) {
                Card c = choices.get(i) instanceof CardView cv ? game().findById(cv.getId()) : choices.get(i) instanceof Card cc ? cc : null;
                if (c == null) continue;
                int rank = 3;
                String likely = null;
                if (combat != null && combat.isAttacking(c)) {
                    forge.game.GameEntity def = combat.getDefenderByAttacker(c);
                    boolean atMe = me.equals(def) || (def instanceof Card dc && me.equals(dc.getController()));
                    rank = atMe ? 0 : 1;
                    likely = me.equals(def) ? "attacking you" : atMe ? "attacking your " + ((Card) def).getName() : "attacking";
                } else if (combat != null && combat.isBlocking(c)) {
                    boolean mine = combat.getAttackersBlockedBy(c).anyMatch(x -> me.equals(x.getController()));
                    rank = mine ? 0 : 1;
                    likely = mine ? "blocking your creature" : "blocking";
                } else if (c.isInZone(ZoneType.Stack)) {
                    boolean self = asking != null && asking.getId() == c.getId();
                    boolean theirs = !me.equals(c.getController());
                    rank = self ? 3 : theirs ? 1 : 2;
                    likely = self ? "this spell" : theirs ? "an opponent's spell or ability on the stack" : "your spell or ability on the stack";
                } else if (c.isInZone(ZoneType.Battlefield) && (c.isCreature() || c.isPlaneswalker())) {
                    rank = 2;
                    likely = me.equals(c.getController()) ? (c.isCreature() ? "your creature" : "your planeswalker")
                            : c.isCreature() ? "creature" : "planeswalker";
                }
                JsonObject opt = o.json.get(i).getAsJsonObject();
                opt.addProperty("rank", rank);
                if (likely != null) opt.addProperty("likely", likely);
            }
            JsonObject j = new JsonObject();
            j.addProperty("sourceChoice", true);
            return j;
        } catch (RuntimeException e) {
            return null;   // only a hint: never let it break the question
        }
    }

    /**
     * R17 choices (owner: "It should just show what is going to happen"): the items of an "order" question (replacement
     * effects, simultaneous triggers) only had Forge's label ("Deflecting Palm's Effect - The next time ..."), so the table
     * showed text boxes. Each item now gets "card" (the card it comes from; for an effect object such as "Deflecting Palm's
     * Effect", the card that made it) and "effect" (its text without the card's name), plus "itemKind" ("replacement" or
     * "trigger"). Labels are unchanged (saved orders key on them).
     */
    @SuppressWarnings("rawtypes")
    private JsonObject describeOrderItems(Decider.Options o, List items) {
        int n = Math.min(items.size(), o.json.size());
        int[] cardId = new int[n];
        String[] eff = new String[n], oracle = new String[n];
        boolean all = n >= 2;
        for (int i = 0; i < n; i++) {
            cardId[i] = Integer.MAX_VALUE; eff[i] = ""; oracle[i] = "";
            try {
                Object x = items.get(i);
                CardView host;
                String text, kindOf;
                if (x instanceof forge.game.replacement.ReplacementEffectView rv) { host = rv.getHostCard(); text = rv.getDescription(); kindOf = "replacement"; }
                else if (x instanceof SpellAbilityView sv) { host = sv.getHostCard(); text = String.valueOf(sv); kindOf = "trigger"; }
                else { all = false; continue; }
                JsonObject opt = o.json.get(i).getAsJsonObject();
                Card c = host == null ? null : game().findById(host.getId());
                if (c != null && c.getEffectSource() != null && c.isInZone(ZoneType.Command)) c = c.getEffectSource();
                if (c != null && !opt.has("card")) opt.add("card", ViewJson.card(c, me()));
                String t = Decider.cleanText(text == null ? "" : text, null).trim();
                int k = t.indexOf(" - ");
                // a replacement effect's text is always "<host> - <description>" (ReplacementEffect.toString); a trigger's
                // starts with its card's name when Forge adds it
                String head = k > 0 && k < 80 ? t.substring(0, k) : null;
                if (head != null && ("replacement".equals(kindOf) || (host != null && head.equals(host.getName())) || (c != null && head.equals(c.getName()))))
                    t = t.substring(k + 3).trim();
                if (c != null && t.startsWith(c.getName() + ": ")) t = t.substring(c.getName().length() + 2).trim();
                if (!t.isEmpty()) opt.addProperty("effect", t);
                opt.addProperty("itemKind", kindOf);
                eff[i] = t;
                if (c != null) { cardId[i] = c.getId(); oracle[i] = String.valueOf(c.getOracleText()); }
            } catch (RuntimeException e) {
                all = false;   // only a hint
            }
        }
        if (!all) return null;
        JsonObject j = new JsonObject();
        j.add("autoOrder", autoOrder(n, cardId, eff, oracle));
        // 0.3.3 (hunt batch 2 #23: at 1 life the table put Phyrexian Arena ahead of Fountain of Renewal without asking):
        // "lifeOrder":"lethal" when the triggers' life changes could kill a player in the wrong order
        List<SpellAbility> triggers = controller.ordering();
        String life = triggers.size() == n ? OrderLife.of(triggers, controller.getPlayer()) : null;
        if (life != null) j.addProperty("lifeOrder", life);
        return j;
    }

    /**
     * R17 choices (coordinator): the order the table's Auto button sends, always the same for the same items (Forge's own
     * list order changes between runs) and good for the player who chooses (the affected player, rule 616.1):
     *  - a damage increase (Fiendish Duo, Furnace of Rath) before a full prevention that deals the prevented damage back
     *    (Deflecting Palm): more is dealt back;
     *  - otherwise a full prevention first: the smaller hit;
     *  - otherwise, and within each group, by source card id (creation order), then by text.
     * Option ids, first = applies / resolves first.
     */
    static com.google.gson.JsonArray autoOrder(int n, int[] cardId, String[] eff, String[] oracle) {
        boolean[] prev = new boolean[n], up = new boolean[n], back = new boolean[n];
        boolean anyPrevBack = false, anyPrev = false, anyUp = false;
        for (int i = 0; i < n; i++) {
            String t = eff[i] == null ? "" : eff[i].toLowerCase();
            prev[i] = t.contains("prevent that damage") || t.contains("prevent all damage") || t.contains("prevent all of that damage")
                    || t.contains("prevent all of the damage");
            up[i] = !t.contains("prevent") && t.contains("damage") && (t.contains("double") || t.contains("twice") || t.contains("triple")
                    || t.contains("plus 1") || t.contains("plus 2") || t.contains("that much damage plus"));
            back[i] = oracle[i] != null && oracle[i].toLowerCase().contains("deals that much damage");
            anyPrev |= prev[i]; anyUp |= up[i]; anyPrevBack |= prev[i] && back[i];
        }
        // 0.3.3 (triggers audit: Doubling Season before Hardened Scales put 3 counters instead of 4): counters added first
        // ("that many plus one"), then multiplied ("twice that many")
        boolean[] cAdd = new boolean[n];
        boolean anyCAdd = false, anyCMul = false;
        for (int i = 0; i < n; i++) {
            String t = eff[i] == null ? "" : eff[i].toLowerCase();
            boolean counters = t.contains("counter");
            cAdd[i] = counters && (t.contains("plus one") || t.contains("plus 1") || t.contains("one more") || t.contains("an additional"));
            anyCAdd |= cAdd[i];
            anyCMul |= counters && (t.contains("twice") || t.contains("double") || t.contains("three times"));
        }
        final boolean upFirst = anyPrevBack && anyUp;
        final boolean prevFirst = !upFirst && anyPrev;
        final boolean addFirst = !upFirst && !prevFirst && anyCAdd && anyCMul;
        List<Integer> ids = new ArrayList<>();
        for (int i = 0; i < n; i++) ids.add(i);
        ids.sort((a, b) -> {
            int ga = upFirst ? (up[a] ? 0 : 1) : prevFirst ? (prev[a] ? 0 : 1) : addFirst ? (cAdd[a] ? 0 : 1) : 0;
            int gb = upFirst ? (up[b] ? 0 : 1) : prevFirst ? (prev[b] ? 0 : 1) : addFirst ? (cAdd[b] ? 0 : 1) : 0;
            if (ga != gb) return Integer.compare(ga, gb);
            if (cardId[a] != cardId[b]) return Integer.compare(cardId[a], cardId[b]);
            int c = String.valueOf(eff[a]).compareTo(String.valueOf(eff[b]));
            return c != 0 ? c : Integer.compare(a, b);
        });
        com.google.gson.JsonArray arr = new com.google.gson.JsonArray();
        for (int i : ids) arr.add(i);
        return arr;
    }

    /**
     * Scry-style "move these cards to the top or bottom of the library" (Forge's manipulateCardList).
     * cards = the whole library in order; manipulable = the cards we may move.
     */
    private List<CardView> manipulateCardList(String title, Iterable<CardView> cards, Iterable<CardView> manipulable,
                                              boolean toTop, boolean toBottom, boolean toAnywhere) {
        List<CardView> library = new ArrayList<>();
        cards.forEach(library::add);
        List<CardView> movable = new ArrayList<>();
        manipulable.forEach(movable::add);
        if (toAnywhere || (!toTop && !toBottom)) {
            decider.autoDecided("manipulateCardList", title + ": 'anywhere in the library' is not asked yet; kept the order");
            return library;
        }
        List<CardView> bottom = new ArrayList<>();
        List<CardView> top = new ArrayList<>(movable);
        if (toTop && toBottom) {   // 1) which go to the bottom (in the order chosen)
            bottom = pick(movable, chooseSome("libraryBottom", title + ": choose the cards to put on the BOTTOM"
                    + " (in order; the rest stay on top)", movable, null, 0, movable.size(), true));
            top.removeAll(bottom);
        } else if (toBottom) {
            bottom = new ArrayList<>(movable);
            top.clear();
        }
        if (top.size() > 1) {      // 2) order the ones staying on top
            top = pick(top, chooseSome("libraryTop", title + ": put these in order (first = top card)", top, null,
                    top.size(), top.size(), true));
        }
        if (bottom.size() > 1 && !(toTop && toBottom)) {
            bottom = pick(bottom, chooseSome("libraryBottom", title + ": put these in order (first = highest)", bottom, null,
                    bottom.size(), bottom.size(), true));
        }
        List<CardView> result = new ArrayList<>(top);
        for (CardView c : library) if (!movable.contains(c)) result.add(c);
        result.addAll(bottom);
        return result;
    }

    // ------------------------------------------------------------------ dividing amounts

    /**
     * Combat damage: an attacker blocked by several creatures (or a trampler) splits its damage.
     * The rules below are copied from Forge's own damage screen (forge-gui-desktop VAssignCombatDamage),
     * which is where Forge checks them, so the client can only send splits Forge's screen would allow.
     */
    private Map<CardView, Integer> assignCombatDamage(CardView attacker, List<CardView> blockers, int damage,
                                                      GameEntityView defender, boolean overrideOrder, boolean maySkip) {
        boolean deathtouch = attacker.getCurrentState().hasDeathtouch();
        boolean infect = attacker.getCurrentState().hasInfect();
        boolean trample = defender != null && attacker.getCurrentState().hasTrample();
        boolean divide = attacker.getCurrentState().hasDivideDamage();
        boolean defenderGetsDamage = trample || (divide && overrideOrder);

        List<CardView> targets = new ArrayList<>(blockers);   // null = the defending player/planeswalker
        if (defenderGetsDamage) targets.add(null);
        int[] lethal = new int[targets.size()];
        Decider.Options o = new Decider.Options();
        for (int i = 0; i < targets.size(); i++) {
            CardView t = targets.get(i);
            lethal[i] = damageToKill(t, defender, deathtouch, infect);
            JsonObject extra = t == null ? new JsonObject() : extraOf(t);
            if (t == null) extra.addProperty("defender", String.valueOf(defender));
            extra.addProperty("lethal", lethal[i]);
            o.add((t == null ? defender + " (defending)" : labelOf(t, null)) + ", lethal " + lethal[i], extra);
        }
        int auto = o.add("Auto", button("ok"));
        int skip = maySkip ? o.add("Assign another attacker's damage first", button("cancel")) : -1;
        List<Integer> buttons = maySkip ? List.of(auto, skip) : List.of(auto);
        int n = targets.size();

        String rule = divide && overrideOrder ? "any way you like"
                : !overrideOrder ? "in order: each one needs lethal damage before the next gets any"
                : defenderGetsDamage ? "the defender only gets damage after every blocker has lethal"
                : "any way you like among the blockers";
        String prompt = labelOf(attacker, null) + " deals " + damage + " combat damage: split it (" + rule + ")";
        Decider.Amounts answer = decider.askAmounts("assignDamage", prompt, o, damage, buttons, amounts -> {
            if (divide && overrideOrder) return null;              // free split
            for (int i = 0; i < n; i++) {
                if (amounts[i] == 0) continue;
                // Modern rules (overrideOrder): blockers can be split freely, but the defender (trample)
                // only gets damage once every blocker has lethal. Old rules: strictly in blocker order.
                boolean mustWait = !overrideOrder || targets.get(i) == null;
                for (int j = 0; j < i && mustWait; j++) {
                    if (amounts[j] < lethal[j]) {
                        return "Assign lethal damage (" + lethal[j] + ") to " + name(targets.get(j), defender)
                                + " before giving any to " + name(targets.get(i), defender);
                    }
                }
            }
            return null;
        });
        if (answer != null && answer.button() == skip && skip >= 0) return null;   // Forge asks again later
        int[] amounts = answer == null || answer.button() == auto ? autoDamage(lethal, damage) : answer.amounts();
        Map<CardView, Integer> result = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) result.put(targets.get(i), amounts[i]);
        return result;
    }

    private String name(CardView c, GameEntityView defender) {
        return c == null ? String.valueOf(defender) : labelOf(c, null);
    }

    /** Forge's "Auto" button: lethal damage to each in order, anything left over to the last one. */
    private static int[] autoDamage(int[] lethal, int damage) {
        int[] a = new int[lethal.length];
        int left = damage;
        for (int i = 0; i < a.length && left > 0; i++) {
            a[i] = Math.min(lethal[i], left);
            left -= a[i];
        }
        if (left > 0) a[a.length - 1] += left;
        return a;
    }

    /** How much damage kills this target (same as Forge's damage screen). null = the defender. */
    private int damageToKill(CardView card, GameEntityView defender, boolean deathtouch, boolean infect) {
        if (card == null) {
            if (defender instanceof PlayerView p) {
                return infect ? game().getView().getPoisonCountersToLose() - p.getCounters(CounterEnumType.POISON) : p.getLife();
            }
            if (defender instanceof CardView pw) return Integer.parseInt(pw.getCurrentState().getLoyalty());
            return 0;
        }
        if (card.getCurrentState().isPlaneswalker()) return Integer.parseInt(card.getCurrentState().getLoyalty());
        int lethal = Math.max(0, card.getLethalDamage());
        return deathtouch ? Math.min(lethal, 1) : lethal;
    }

    /**
     * "Divide N among these" (damage of Forked Bolt, counters, prevention shields...). Each target
     * has a maximum from Forge; atLeastOne = every target must get at least 1 (Forge's rule for that effect).
     */
    private Map<Object, Integer> assignGenericAmount(CardView source, Map<Object, Integer> targets, int amount,
                                                     boolean atLeastOne, String label) {
        List<Object> list = new ArrayList<>(targets.keySet());
        int[] max = new int[list.size()];
        Decider.Options o = new Decider.Options();
        for (int i = 0; i < list.size(); i++) {
            max[i] = targets.get(list.get(i));
            JsonObject extra = extraOf(list.get(i));
            extra.addProperty("max", max[i]);
            extra.addProperty("min", atLeastOne ? 1 : 0);
            o.add(labelOf(list.get(i), null), extra);
        }
        String prompt = labelOf(source, null) + ": divide " + amount + " " + label + (atLeastOne ? " (at least 1 each)" : "");
        Decider.Amounts answer = decider.askAmounts("divide", prompt, o, amount, List.of(), a -> {
            for (int i = 0; i < a.length; i++) {
                if (a[i] > max[i]) return labelOf(list.get(i), null) + " can get at most " + max[i];
                if (atLeastOne && a[i] < 1) return labelOf(list.get(i), null) + " must get at least 1";
            }
            return null;
        });
        Map<Object, Integer> result = new LinkedHashMap<>();
        if (answer == null) {     // conceded: any valid split so Forge can finish
            int left = amount;
            for (int i = 0; i < list.size(); i++) {
                int give = i == list.size() - 1 ? left : Math.min(max[i], atLeastOne ? 1 : 0);
                result.put(list.get(i), give);
                left -= give;
            }
            return result;
        }
        for (int i = 0; i < list.size(); i++) result.put(list.get(i), answer.amounts()[i]);
        return result;
    }

    private Decider.Options options(List<?> choices, Function<Object, String> display) {
        Decider.Options o = new Decider.Options();
        for (Object c : choices) {
            if ("[FINISH TARGETING]".equals(c)) o.add("Done choosing targets", button("ok"));   // Forge's raw marker (#29)
            else o.add(labelOf(c, display), extraOf(c));
        }
        addGroups(o, choices);
        return o;
    }

    /**
     * QA #30: identical cards (same name, outside the battlefield: library searches, hand, graveyard, exile) get the
     * same "group" key ("g:Mountain") so a client can show them as one tile ("Mountain x12") and pick any of them.
     * Cards on the battlefield are never grouped (tapped, counters, damage... make them different). Only groups of
     * two or more get a key; options[i] belongs to choices[i] (buttons added afterwards have no key).
     */
    private void addGroups(Decider.Options o, List<?> choices) {
        Map<String, Integer> count = new LinkedHashMap<>();
        String[] keys = new String[choices.size()];
        for (int i = 0; i < choices.size(); i++) {
            Card c = choices.get(i) instanceof Card card ? card
                    : choices.get(i) instanceof CardView cv ? game().findById(cv.getId()) : null;
            if (c == null || c.isInZone(ZoneType.Battlefield) || c.isInZone(ZoneType.Stack)) continue;
            CardView view = c.getView();
            if (view != null && !view.canBeShownTo(me())) continue;
            keys[i] = "g:" + c.getName();
            count.merge(keys[i], 1, Integer::sum);
        }
        for (int i = 0; i < keys.length && i < o.json.size(); i++) {
            if (keys[i] != null && count.get(keys[i]) > 1) {
                JsonObject opt = o.json.get(i).getAsJsonObject();
                opt.addProperty("group", keys[i]);
                opt.addProperty("groupSize", count.get(keys[i]));
            }
        }
    }

    private String labelOf(Object o, Function<Object, String> display) {
        return spreeCost(labelOf0(o, display));
    }

    /**
     * 0.3.3 (triggers audit, batch 1 #11: 21 Spree cards): a Spree mode says what it adds to the cost ("... (+{1})"), from
     * the mode's ModeCost, while that spell's modes are being chosen.
     */
    private String spreeCost(String label) {
        try {
            if (label == null || label.contains("(+{")) return label;
            Card host = null;
            SpellAbility sa = currentSa();
            if (sa != null && sa.getHostCard() != null && sa.getHostCard().hasKeyword(forge.game.keyword.Keyword.SPREE)) host = sa.getHostCard();
            if (host == null) {   // the label starts with the spell's name ("Caught in the Crossfire: ...")
                for (Card c : game().getCardsIn(List.of(ZoneType.Stack, ZoneType.Hand)))
                    if (c.hasKeyword(forge.game.keyword.Keyword.SPREE) && label.startsWith(c.getName() + ":")) { host = c; break; }
            }
            if (host == null) return label;
            for (SpellAbility root : host.getSpells()) {
                java.util.List<forge.game.spellability.AbilitySub> modes = root.getAdditionalAbilityList("Choices");
                if (modes == null) continue;
                for (forge.game.spellability.AbilitySub m : modes) {
                    if (!m.hasParam("ModeCost")) continue;
                    String desc = m.getParamOrDefault("SpellDescription", String.valueOf(m.getDescription())).replace("CARDNAME", host.getName()).trim();
                    String key = desc.length() > 40 ? desc.substring(0, 40) : desc;
                    if (!key.isEmpty() && label.contains(key)) {
                        forge.card.mana.ManaCost mc = new forge.card.mana.ManaCost(new forge.card.mana.ManaCostParser(m.getParam("ModeCost")));
                        return label + " (+" + mc.getSimpleString() + ")";
                    }
                }
            }
        } catch (RuntimeException e) {
            // only a label
        }
        return label;
    }

    private String labelOf0(Object o, Function<Object, String> display) {
        if (display != null) return knownHost(o, display.apply(o));
        if (o instanceof CardView cv) {
            String name = cv.canBeShownTo(me()) ? cv.getName() : "(hidden card)";
            return name + " (#" + cv.getId() + ")";
        }
        if (o instanceof PlayerView pv) return pv.getName();
        if (o instanceof SpellAbilityView sv && sv.getHostCard() != null) {   // e.g. a trigger: "Soul Warden: Whenever ..."
            return knownHost(o, labelOf(sv.getHostCard(), null) + ": " + sv);
        }
        return String.valueOf(o);
    }

    /** R15 live-owner: "(hidden card): mode text" for a spell this player is casting reads with the card's name. */
    private String knownHost(Object o, String label) {
        if (label == null || !label.startsWith("(hidden card)") || !(o instanceof SpellAbilityView sv) || sv.getHostCard() == null) return label;
        try {
            Card hc = game().findById(sv.getHostCard().getId());
            SpellAbility sa = currentSa();
            if (hc != null && sa != null && sa.getHostCard() != null && sa.getHostCard().getId() == hc.getId()
                    && sa.getActivatingPlayer() != null && me().equals(sa.getActivatingPlayer().getView()))
                return hc.getName() + label.substring("(hidden card)".length()).replaceFirst("^ \\(#\\d+\\)", "");
        } catch (RuntimeException e) {
            // only a label
        }
        return label;
    }

    /** R14 engine: "Do you want to play Lightning Bolt?" and other optional moves of one specific card. */
    private static final java.util.regex.Pattern OFFER_ASK = java.util.regex.Pattern.compile(
            "(?i)\\b(?:do you want to|would you like to) (play|cast|put)\\b");
    private static final java.util.regex.Pattern IF_NOT = java.util.regex.Pattern.compile("(?i)\\bif you don'?t\\b[^.]*\\.");

    /**
     * R14 engine: an optional "play / cast / put this card" question about one specific card (Chandra, Torch of Defiance's
     * +1, cascade, discover, "exile the top card, you may cast it"). Decision fields, so the client SHOWS the card and
     * never answers the question for the player (see docs/PROTOCOL.md):
     *   "important": true, "card": {card json}, "offer": {"verb":"cast"|"play"|"put","name":"Lightning Bolt","zone":"Exile",
     *   "free":true|false, "cost":"{R}" (absent when free or no mana cost), "ifNot":"If you don't, Chandra ... opponent."}
     * Null when the confirm is not such a question (the source's own "pay 2 life?" and the like).
     */
    private JsonObject offerOf(InputConfirm ic) {
        try {
            Object cv = field(ic, "card");
            SpellAbility sa = field(ic, "sa") instanceof SpellAbility s ? s : null;
            String msg = str(field(ic, "message"));
            Card c = cv instanceof CardView v ? game().findById(v.getId()) : null;
            boolean playApi = sa != null && sa.getApi() == forge.game.ability.ApiType.Play;
            java.util.regex.Matcher ask = OFFER_ASK.matcher(msg);
            boolean asks = ask.find();
            if (c == null || !(playApi || asks)) return null;
            if (!playApi && sa != null && sa.getHostCard() == c) return null;   // about its own source, not another card
            JsonObject j = new JsonObject();
            j.addProperty("important", true);
            j.add("card", ViewJson.card(c, me()));
            JsonObject offer = new JsonObject();
            String verb = playApi ? (c.isLand() ? "play" : "cast") : ask.group(1).toLowerCase();
            if (verb.equals("play") && !c.isLand()) verb = "cast";
            offer.addProperty("verb", verb);
            offer.addProperty("name", c.getName());
            if (c.getZone() != null) offer.addProperty("zone", c.getZone().getZoneType().name());
            boolean free = sa != null && (sa.hasParam("WithoutManaCost") || sa.isKeyword(forge.game.keyword.Keyword.CASCADE));
            offer.addProperty("free", free);
            forge.card.mana.ManaCost cost = c.getManaCost();
            // 0.3.3 (zones audit): a miracle / madness offer is cast for its own cost (Terminus' miracle is {W}, not {4}{W}{W})
            String play = sa != null && sa.hasParam("PlayCost") && !"ManaCost".equals(sa.getParam("PlayCost").trim()) ? sa.getParam("PlayCost").trim() : null;
            if (play != null) {
                if (play.matches("[0-9WUBRGCSX/P ]+")) {
                    forge.card.mana.ManaCost pc = new forge.card.mana.ManaCost(new forge.card.mana.ManaCostParser(play));
                    if (pc.isZero() || pc.isNoCost()) { free = true; offer.addProperty("free", true); } else offer.addProperty("cost", pc.getSimpleString());
                }
            } else if (!free && !c.isLand() && cost != null && !cost.isNoCost()) offer.addProperty("cost", cost.getSimpleString());
            SpellAbility root = sa == null ? null : sa.getRootAbility();
            String desc = root == null ? "" : str(root.getDescription());
            java.util.regex.Matcher not = IF_NOT.matcher(desc);
            if (not.find()) offer.addProperty("ifNot", Decider.cleanText(not.group().trim(), null));
            else if (root != null && root.isKeyword(forge.game.keyword.Keyword.CASCADE)) offer.addProperty("ifNot", "If you don't, it goes to the bottom of your library.");
            j.add("offer", offer);
            if (sa != null && sa.getHostCard() != null && sa.getHostCard() != c) j.add("source", ViewJson.card(sa.getHostCard(), me()));
            return j;
        } catch (RuntimeException e) {
            return null;   // only a hint: never let it break the question
        }
    }

    private JsonObject extraOf(Object o) {
        JsonObject j = new JsonObject();
        if (o instanceof CardView cv) {
            Card c = game().findById(cv.getId());
            if (c != null) j.add("card", ViewJson.card(c, me()));
            // QA R2-8: a card on the stack (a spell target): the stack item's id, so the table can point at it there
            if (c != null && c.isInZone(ZoneType.Stack)) {
                for (forge.game.spellability.SpellAbilityStackInstance si : game().getStack()) {
                    if (si.isSpell() && si.getSourceCard() != null && si.getSourceCard().getId() == c.getId()) {
                        j.addProperty("stackId", si.getId());
                        break;
                    }
                }
            }
        } else if (o instanceof StackItemView sv) {
            // QA R2-8: an item on the stack (Counterspell's target): its stack id ("id" in state.stack) + source card
            j.addProperty("stackId", sv.getId());
            j.addProperty("stackItem", true);
            Card src = sv.getSourceCard() == null ? null : game().findById(sv.getSourceCard().getId());
            if (src != null) j.add("card", ViewJson.card(src, me()));
            if (sv.getActivatingPlayer() != null) j.addProperty("controller", sv.getActivatingPlayer().getName());
        } else if (o instanceof PlayerView pv) {
            j.addProperty("player", pv.getName());
        } else if (o instanceof GameEntityView gv) {
            j.addProperty("entity", gv.getName());
        }
        return j;
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    private static List pick(List choices, List<Integer> ids) {
        List result = new ArrayList();
        for (int id : ids) result.add(choices.get(id));
        return result;
    }

    private static String str(Object o) { return o == null ? "" : String.valueOf(o); }

    /** QA #16: a number option above what the player's mana can pay gets "affordable":false (still choosable). */
    private static JsonObject unaffordable(int value, int affordableMax) {
        if (affordableMax < 0 || value <= affordableMax) return null;
        JsonObject j = new JsonObject();
        j.addProperty("affordable", false);
        return j;
    }

    /** Decision fields for a mana amount: "affordableMax" (largest value the available mana can pay; an estimate). */
    private static JsonObject manaHint(int affordableMax) {
        if (affordableMax < 0) return null;
        JsonObject j = new JsonObject();
        j.addProperty("affordableMax", affordableMax);
        return j;
    }

    private static Object defaultValue(Class<?> t) {
        if (t == boolean.class || t == Boolean.class) return false;
        if (t == int.class || t == Integer.class) return 0;
        if (List.class.isAssignableFrom(t)) return new ArrayList<>();
        return null;
    }

    // ------------------------------------------------------------------ inputs (click prompts)

    /**
     * Forge's game thread waits here until the current input is finished. We answer it one click
     * at a time: list the clicks Forge would accept, let the client choose one, click it, repeat.
     */
    private void awaitInput(CountDownLatch done) {
        int idle = 0;
        while (done.getCount() > 0 && !game().isGameOver()) {
            flushUiThread();   // let Forge finish updating prompt/buttons first
            if (done.getCount() == 0) break;
            Input input = controller.getInputQueue().getInput();
            if (input == null) { sleep(10); continue; }
            // R15 engine-leftovers (G-13): put back the Offering / Emerge sacrifice that Forge's auto-pay preview cleared
            if (input instanceof InputPayMana rp && field(rp, "saPaidFor") instanceof SpellAbility rsa) {
                Player act = rsa.getActivatingPlayer();
                (act != null && act.getController() instanceof BridgeController bc ? bc : controller).restoreCostSacrifice(rsa);
            }

            // Mothman report: a filter's own cost opened by ChainPay's Auto is paid from its plan, not asked
            if (input instanceof InputPayMana cpi && ChainPay.runFrame(cpi, () -> controller.getInputQueue().getInput() == cpi, HeadlessGui::flushUiThread)) continue;
            if (input instanceof InputSelectEntitiesFromList<?> list) {   // discard, sacrifice, choose cards...
                selectMany(list);
                if (decider.hasConceded()) break;
                continue;
            }
            Decider.Options options = new Decider.Options();
            List<Runnable> clicks = new ArrayList<>();
            if (input instanceof InputPayMana up) untap.seen(up);   // R17 mana: the cost before any click of this payment
            describe(input, options, clicks);
            // R18 undo: convoke / improvise while casting (Forge: no cancel there): the way back
            if (options.size() > 0 && controller.castBack.here() && kindOf(input).equals("convoke")) {
                options.add("Cancel", controller.castBack.option(null));
                Input backFrom = input;
                clicks.add(() -> { controller.castBack.request(); backFrom.selectButtonCancel(); });
            }
            if (options.size() == 0) {   // Forge is still busy (e.g. paying mana in the background)
                if (++idle > 300) {
                    decider.autoDecided("input:" + input.getClass().getSimpleName(), "No clickable options; pressed OK");
                    input.selectButtonOK();
                }
                sleep(10);
                continue;
            }
            idle = 0;
            JsonObject extra = null;
            List<CardView> shown = revealed;
            // R14 engine: "You may cast that card" (Chandra +1, cascade...): carry the card, never a reveal acknowledgement
            JsonObject offer = input instanceof InputConfirm ic && !(input instanceof InputConfirmMulligan) ? offerOf(ic) : null;
            if (offer == null && input instanceof InputConfirm && shown != null && !shown.isEmpty()) {
                // QA R2-4: "Looking at cards in Bob's hand" (Forge's reveal prompt): carry the cards, and say what the
                // second button really does (Forge labels it "End Turn": OK, then pass priority until the end of turn)
                extra = new JsonObject();
                extra.addProperty("reveal", true);
                extra.add("cards", revealedJson(shown));
                for (var e : options.json) {
                    JsonObject opt = e.getAsJsonObject();
                    if (opt.has("button") && "cancel".equals(opt.get("button").getAsString())) {
                        opt.addProperty("label", "OK, and pass until end of turn");
                        opt.addProperty("button", "pass");
                    }
                }
            }
            if (offer != null) extra = offer;
            // R15 live-practice: surveil 1 asks "Put Island on the top of library or graveyard?" about YOUR library's top card
            // (Forge shows it to you for the question); only the source (Consider) was sent, so the card itself never showed
            if (offer == null && input instanceof InputConfirm sc && !(input instanceof InputConfirmMulligan)) {
                Object scv = field(sc, "card");
                Card seen = scv instanceof CardView v ? game().findById(v.getId()) : null;
                if (seen != null && seen.isInZone(ZoneType.Library) && seen.getOwner() != null && seen.getOwner().getView() == me()) {
                    if (extra == null) extra = new JsonObject();
                    if (!extra.has("card")) extra.add("card", ViewJson.card(seen, me()));
                }
            }
            // R14 engine (Reconstruct History report): with no target chosen yet, Forge's OK button means "choose NO target
            // for this part" ("up to one target ..."). Mark it, so a client never offers it as "confirm my selection".
            if (input instanceof InputSelectTargets && field(input, "sa") instanceof SpellAbility tsa
                    && (tsa.getTargets() == null || tsa.getTargets().isEmpty())) {
                for (var e : options.json) {
                    JsonObject opt = e.getAsJsonObject();
                    if (opt.has("button") && "ok".equals(opt.get("button").getAsString())) {
                        opt.addProperty("skip", true);
                        opt.addProperty("hint", "Choose no target for this part");
                    }
                }
            }
            if (input instanceof InputPayMana) {
                // QA3 #17/N11: Forge turns its "Auto" button on only when its payment planner finds a way to pay the rest
                // of the cost from your untapped sources and pool. Without it the payment can (almost certainly) not
                // succeed: say so, and point at Cancel, which takes the spell back (Forge keeps it unless the payment
                // is mandatory).
                boolean auto = button1On && !button1.isEmpty();
                // Soak B4 (0.2.4 audit): after taps by hand (Island for the {1} that Viridescent Bog's own {1} needed)
                // Forge's Auto button can stay on for a rest nothing can pay; pressing it did nothing (or gave the paid
                // mana back to the pool) and the same payment came back. Once something was paid here, re-check the rest
                // exactly (ChainPay): when it surely can't be paid, or Forge's Auto already did nothing here, no Auto.
                if (auto && input instanceof InputPayMana hp && (autoDidNothing.contains(hp)
                        || (untap.paidSince(hp) && ChainPay.forPromptUnchecked(hp).verdict() == ChainPay.Verdict.NO))) {
                    auto = false;
                    dropButton(options, clicks, "ok");
                }
                if (extra == null) extra = new JsonObject();
                extra.addProperty("canPay", auto);
                ManaUntap.describe(paidWith, extra);   // R17 mana: what was tapped for this payment, and what can untap
                cancelWarning(paidWith, options);      // soak B5: what Cancel can't give back
                if (auto) {   // Round 10: auto-pay preview ("plannedTaps"); SmartPay's plan when it is better (see SmartPay)
                    InputPayMana pay = (InputPayMana) input;
                    List<Card> forgePlan = AutoPay.forgePlan(pay);
                    // R26 mana: the seat's "Auto-pay plan" (smart / Forge's) and the hand cards pinned "keep mana open"
                    SmartPay.Payment payment = SmartPay.prepare(pay, decider.stops.holdUp(), decider.stops.smartPay());
                    List<SmartPay.Pick> smart = payment == null ? null : payment.plan;
                    boolean firstIsAuto = options.size() > 0 && options.json.get(0).getAsJsonObject().has("button")
                            && "ok".equals(options.json.get(0).getAsJsonObject().get("button").getAsString());
                    List<Card> used = forgePlan;
                    if (firstIsAuto && (SmartPay.better(smart, forgePlan) || SmartPay.savesHold(payment, forgePlan))) {
                        used = SmartPay.cards(smart);
                        AutoPay.describe(used, me(), extra, pay);
                        extra.addProperty("smartPay", true);
                        clicks.set(0, () -> SmartPay.execute(pay, smart, () -> controller.getInputQueue().getInput() == pay, HeadlessGui::flushUiThread));
                    } else {
                        AutoPay.describe(AutoPay.previewPlan(pay, forgePlan), me(), extra, pay);   // 0.3.1: not a stale plan
                    }
                    SmartPay.report(payment, used, forgePlan, extra);   // R26 mana: "Keeps open: ...", "holdWarning"
                }
                // Player report (0.2.3, The Wise Mothman): Forge's planner won't chain mana abilities that cost mana, so it
                // offered no Auto (and "Not enough mana") for a cost that Island -> Darkwater Catacombs -> Overflowing Basin
                // pays. When ChainPay finds a real payment: say it can be paid, and offer Auto, which pays it step by step.
                if (!auto && input instanceof InputPayMana cp) {
                    ChainPay.Result cr = ChainPay.forPrompt(cp);
                    if (cr.verdict() == ChainPay.Verdict.YES) {
                        extra.addProperty("canPay", true);
                        extra.addProperty("chainPay", true);
                        AutoPay.describe(ChainPay.cards(cr.order()), me(), extra, cp);
                        extra.addProperty("autoPayText", ChainPay.autoPayText(cr.order()));
                        options.add("Auto", button("ok"));
                        clicks.add(() -> ChainPay.execute(cp, () -> controller.getInputQueue().getInput() == cp, HeadlessGui::flushUiThread));
                        auto = true;
                    }
                }
                // 0.3.3 (payment audit #5: City of Brass at 1 life, Ancient Tomb at 2 life): Auto never pays with sources whose
                // damage or life cost would kill you; tapping them yourself stays possible
                // 0.3.3 (hunt batch 1 #3: K'rrik or Phyrexian mana, Auto paid life down to 0 and the table pressed it by itself):
                // the life Auto pays for the cost itself is said ("autoLife", in the chip's text), counted in the lethal check
                // with pain-land damage, and such a payment is never pressed for the player ("autoPaysLife")
                int autoLife = auto && input instanceof InputPayMana ip ? autoLife(ip, extra) : 0;
                String lethal = auto && input instanceof InputPayMana lp ? lethalAuto(extra, lp, autoLife) : null;
                if (lethal != null) {
                    auto = false;
                    dropButton(options, clicks, "ok");
                    extra.addProperty("canPay", false);
                    extra.remove("plannedTaps");
                }
                if (auto) watchAuto((InputPayMana) input, options, clicks);   // soak B4: an Auto that pays nothing isn't offered again
                if (!auto) {
                    boolean cancel = false;
                    for (var e : options.json) {
                        JsonObject opt = e.getAsJsonObject();
                        if (opt.has("button") && "cancel".equals(opt.get("button").getAsString())) { opt.addProperty("recommended", true); cancel = true; }
                    }
                    if (lethal != null) extra.addProperty("reason", lethal);
                    else extra.addProperty("reason", "Not enough mana" + (cancel ? ": Forge finds no way to pay this with your untapped mana. Cancel takes it back." : "."));
                }
            }
            // R15 boards-a: Forge's own default for this yes/no question is No ("defaultNo":true; the client focuses No)
            if (input instanceof InputConfirm && !(input instanceof InputConfirmMulligan)) extra = defaultNo(extra, field(input, "defaultYes"));
            String ask = prompt;
            if (input instanceof InputPayMana) {
                ask = unlessPrompt(input, options, extra, ask);   // R15 boards-c
                // 0.3.3: Forge's hint says to click your life total; here it is an option
                if (ask != null) ask = ask.replace("Click on your life total to pay life", "Choose \"Pay 2 life\" to pay life");
            }
            else if (input instanceof InputSelectTargets && controller.retargetFrom != null) {   // R15 boards-c: new targets
                String now = controller.retargetFrom;
                for (var e : options.json) {
                    JsonObject opt = e.getAsJsonObject();
                    if (opt.has("button") && "cancel".equals(opt.get("button").getAsString()))
                        opt.addProperty("label", now.isEmpty() ? "Keep the current targets" : "Keep the current target: " + now);
                }
                if (extra == null) extra = new JsonObject();
                extra.addProperty("retarget", true);
                if (!now.isEmpty()) extra.addProperty("currentTargets", now);
                ask = "Choose new targets for " + controller.retargetSpell + (now.isEmpty() ? "" : " (now: " + now + ")")
                        + ", or keep the current ones.\n" + ask;
            } else if (offer == null && input instanceof InputConfirm cz && !(input instanceof InputConfirmMulligan)) {   // R15 boards-c
                JsonObject cm = new JsonObject();
                String moved = commanderMovePrompt(cz, cm, ask);
                if (moved != ask) { ask = moved; extra = merge(extra, cm); }
            }
            ask = plainerPrompt(input, ask);   // 0.3.3 (staples audit #8)
            if (refusedIn == input && refusal != null) {   // R15 sweep (G-9): why Forge refused the last click
                if (extra == null) extra = new JsonObject();
                extra.addProperty("lastError", refusal);
            }
            refusedIn = null;
            refusal = null;
            // 0.3.3 (staples audit #8: a wheel into Smothering Tithe asked "Pay {2}?" seven times with no mana at all): another
            // player's "unless you pay" that offers nothing to pay with (no source, no floating mana) is declined for you, with
            // a note. Anything that could pay, and your own "you may pay", is still asked.
            if (extra != null && extra.has("unless") && input instanceof InputPayMana) {
                int cancel = -1;
                boolean source = false;
                for (int i = 0; i < options.json.size(); i++) {
                    JsonObject o = options.json.get(i).getAsJsonObject();
                    if (o.has("button")) { if ("cancel".equals(o.get("button").getAsString())) cancel = i; }
                    else source = true;
                }
                if (!source && cancel >= 0) {
                    decider.note("notice", "No mana to pay for " + str(extra.has("unlessCard") ? extra.get("unlessCard").getAsString() : "it")
                            + (extra.has("payFor") ? " (" + extra.get("payFor").getAsString() + ")" : "") + ": not paid.");
                    clicks.get(cancel).run();
                    continue;
                }
            }
            int choice = decider.askOne(kindOf(input), ask, options, extra);   // R15 boards-c: ask (was prompt)
            if (decider.hasConceded()) break;
            clickRefused = false;
            clicks.get(choice).run();
            if (input instanceof InputSelectTargets ist) afterTargetClick(ist);   // R15 sweep (G-9)
        }
        // R15 engine-leftovers: a player who conceded (or disconnected, or lost) with this input open leaves it CANCELLED.
        // It used to stay open: Forge's target selection (TargetSelection.chooseTargets: "not cancelled and not done = ask
        // again") then opened the next target prompt at once, forever, until the Java stack overflowed and the game ended
        // for everyone with "internal error". Any concede at a target prompt in a game of 3+ players did it (Chain of
        // Smog's copy retarget in the R15 sweep; test concedeAtTargetPod).
        // 0.3.3 (E-1: in Team battle, conceding while Lightning Bolt asked for its target froze the game, no end screen): there the
        // concession ends the game itself, so the prompt stayed open and the same loop ran with the game already over. So also
        // when the game is over, however it ended (the cost questions that ask again loop the same way). Not at priority or
        // the mulligan: Cancel means "undo" and "another hand" there, and an open one ends with the game.
        // Forge releases the latch of an open input when the game ends (InputQueue.onGameOver), and of every input opened after
        // that (setInput): it comes back here neither answered nor cancelled. So a released latch says nothing; an input that was
        // answered has left the queue.
        boolean over = game().isGameOver();
        if (over && ++askedAfterEnd > ASKED_AFTER_END) throw new GameOverStop();   // an effect that asks until it is answered
        if (over || (done.getCount() > 0 && decider.hasConceded())) {
            try {
                Input open = controller.getInputQueue().getInput();
                if (over && open != null && field(open, "cdlDone") != done) open = null;   // this one was answered; an outer one has its own turn here
                boolean otherCancel = over && (open instanceof forge.gamemodes.match.input.InputPassPriority || open instanceof InputConfirmMulligan
                        || open instanceof InputLondonMulligan);
                if (open != null && !otherCancel) open.selectButtonCancel();
            } catch (RuntimeException e) {
                System.err.println("[bridge] could not cancel the open input of a player who left: " + e);
            }
        }
    }

    /**
     * R15 boards-c: costs paid while a spell or ability RESOLVES are always optional, and Forge asks them as a bare payMana.
     * (1) For ANOTHER player's spell or ability ("... unless that player pays": Rhystic Study, Smothering Tithe, Mystic
     * Remora, Mana Leak, ward) Forge's prompt was only "Rhystic Study - \n\nPay Mana Cost: {1}" (the effect text is empty):
     * the player could not tell whose card asks or what declining means. Marked "unless":true with "payFor" (whose card),
     * "unlessCard" and "unlessText" (its rules sentence). (2) Your own "you may pay" (Mentor of the Meek, cumulative upkeep,
     * echo): marked "optional":true. Both: Cancel is relabelled "Don't pay" (still button "cancel"), and a client must never
     * auto-pay them (a client with auto-pay could otherwise answer a "you may" for the player). Casting costs are unchanged.
     */
    private String unlessPrompt(Input input, Decider.Options options, JsonObject extra, String prompt) {
        try {
            if (!(field(input, "saPaidFor") instanceof SpellAbility psa) || psa.getActivatingPlayer() == null) return prompt;
            if (!Boolean.TRUE.equals(field(input, "effect"))) return prompt;   // paying to cast / activate: not optional
            Player payer = controller.getPlayer();
            boolean other = !psa.getActivatingPlayer().equals(payer);
            for (var e : options.json) {
                JsonObject opt = e.getAsJsonObject();
                if (opt.has("button") && "cancel".equals(opt.get("button").getAsString())) opt.addProperty("label", "Don't pay");
            }
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("Pay Mana Cost: ?(.+)").matcher(str(prompt));
            String cost = m.find() ? m.group(1).trim() : "the cost";
            if (!other) {
                extra.addProperty("optional", true);
                // 0.3.3 (staples audit #8): Pact of Negation's upkeep payment is not "optional" in any useful sense
                Card h = psa.getHostCard();
                String oracle = h == null ? "" : String.valueOf(h.getOracleText());
                if (oracle.toLowerCase(java.util.Locale.ROOT).contains("lose the game"))
                    return "Pay " + cost + ", or you lose the game (" + (h == null ? "" : h.getName()) + ").\n" + prompt;
                return "You may pay " + cost + " (optional: Don't pay to decline).\n" + prompt;
            }
            Card host = psa.getHostCard();
            String whose = psa.getActivatingPlayer().getName();
            String name = host == null ? "an ability" : host.getName();
            String text = psa.getTrigger() != null ? psa.getTrigger().toString() : psa.getRootAbility().getDescription();
            if ((text == null || text.isBlank()) && host != null) text = host.getOracleText();
            text = text == null ? "" : text.trim();
            extra.addProperty("unless", true);
            extra.addProperty("optional", true);
            extra.addProperty("payFor", whose);
            extra.addProperty("unlessCard", name);
            if (!text.isEmpty()) extra.addProperty("unlessText", text);
            boolean tax = text.toLowerCase(java.util.Locale.ROOT).matches("(?s).*(unless|may pay|doesn't|does not).*");
            return "Pay " + cost + " for " + whose + "'s " + name + "?" + (tax ? " If you don't pay, its effect happens." : " (optional)")
                    + (text.isEmpty() ? "" : "\n" + text);
        } catch (RuntimeException e) {
            return prompt;   // only a clearer question: never let it break the payment
        }
    }

    /**
     * R15 boards-c: Forge's "put your commander into the command zone?" question was its rules text ("Kellan: If a commander
     * is in a graveyard or in exile and that card was put into that zone since the last time state-based actions were
     * checked, its owner may put it into the command zone."), without where the card is or what No means. Worse, after an
     * adventure / foretell / plot from the command zone (Kellan // Tail the Suspect) "No" is what keeps it castable from
     * exile, but a table set to "always send my commander home" answered Yes for the player. Now: a plain question, the
     * card, "commanderMove":true, "from" (Graveyard / Exile), and "important":true (never answered for the player) when it
     * may still be cast from exile. Returns the new prompt, or the same String object when it is not this question.
     */
    private String commanderMovePrompt(InputConfirm ic, JsonObject extra, String prompt) {
        try {
            String msg = str(field(ic, "message"));
            if (!msg.contains("may put it into the command zone")) return prompt;
            Card c = field(ic, "sa") instanceof SpellAbility sa ? sa.getHostCard() : null;
            if (c != null && !c.isCommander()) {   // R33 rules: hand / library is a replacement asked by the "Commander Effect" card
                String into = tuckPrompt(c, msg, extra);
                return into != null ? into : prompt;
            }
            if (c == null || c.getZone() == null) return prompt;
            ZoneType z = c.getZone().getZoneType();
            String where = z == ZoneType.Graveyard ? "your graveyard" : z == ZoneType.Exile ? "exile" : "your " + z.name().toLowerCase(java.util.Locale.ROOT);
            boolean castable = z == ZoneType.Exile && (c.isOnAdventure() || c.isForetold() || c.isPlotted() || !c.mayPlay(c.getOwner()).isEmpty());
            String how = c.isOnAdventure() ? " on an adventure" : c.isForetold() ? " (foretold)" : c.isPlotted() ? " (plotted)" : "";
            extra.addProperty("commanderMove", true);
            extra.addProperty("from", z.name());
            extra.add("card", ViewJson.card(c, me()));
            // 0.3.3 (channel review: an opponent's Grave Betrayal or Necroskitter returns it under THEIR control, and the question
            // said it "comes back": No gave them your commander): then nothing here is a reason to keep it; the setting sends it
            // home as before, and whoever is asked is told who would get it
            String taker = z == ZoneType.Graveyard ? takenBy(c) : null;
            String back = z == ZoneType.Exile ? comesBack(c) : z == ZoneType.Graveyard && taker == null ? returnsFromGraveyard(c) : null;   // R33 rules: Norin the Wary, flicker-until-end-step...; 0.3.3: persist, undying, escape
            String ifNot = castable ? "It stays in exile" + how + ", and you may still cast it from there (no commander tax)."
                    : taker != null ? "It stays in your graveyard, and " + taker + " can return it to the battlefield under their control."
                    : back != null ? "It stays in " + (z == ZoneType.Graveyard ? "your graveyard" : "exile") + " and " + back + " (no commander tax)."
                    : "It stays in " + where + ".";
            extra.addProperty("ifNot", ifNot);
            if (castable || back != null) extra.addProperty("important", true);
            return "Put your commander " + c.getName() + " into the command zone? It is in " + where + how + " now. No: " + ifNot;
        } catch (RuntimeException e) {
            return prompt;   // only a clearer question
        }
    }

    /**
     * R33 rules: "If a commander would be put into its owner's hand or library, its owner may put it into the command zone
     * instead" is asked with the rules helper card ("Commander Effect") as its source, so the question read "Put your
     * commander Commander Effect into the command zone? It is in your command now". Find the commander the question is
     * about (its name is in Forge's text) and where it is going (the resolving spell's destination: Unsummon -> hand,
     * Chaos Warp -> library). Returns the new prompt, or null when no commander matches.
     */
    private String tuckPrompt(Card helper, String msg, JsonObject extra) {
        PlayerView mv = me();
        if (mv == null || helper.getGame() == null) return null;
        Player me = null;
        for (Player p : helper.getGame().getPlayers()) if (p.getId() == mv.getId()) me = p;
        if (me == null) return null;
        Card c = null;
        for (Card k : me.getCommanders()) if (msg.contains(k.getName()) && (c == null || k.getName().length() > c.getName().length())) c = k;
        String dest = null;
        SpellAbility top = null;
        try {
            top = helper.getGame().getStack().peekAbility();
            if (top != null && top.hasParam("Destination")) dest = top.getParam("Destination");
        } catch (RuntimeException e) {
            // unknown destination: say "hand or library"
        }
        // Forge's text names no card ("Apply replacement effect of Commander Effect?"): the commander the resolving spell
        // targets, else the only commander of yours outside the command zone
        if (c == null && top != null) {
            try {
                for (Card t : top.getTargets().getTargetCards()) for (Card k : me.getCommanders()) if (k.getId() == t.getId()) c = k;
            } catch (RuntimeException e) {
                // no targets
            }
        }
        List<Card> several = new ArrayList<>();
        if (c == null) {
            for (Card k : me.getCommanders()) {
                if (k.getZone() != null && k.getZone().getZoneType() == ZoneType.Command) continue;
                several.add(k);
            }
            if (several.size() == 1) c = several.get(0);
        }
        if (c == null && several.size() > 1) {
            // 0.3.3 (zones audit): two partners bounced together: name them both, and never answer it for the player
            String names = String.join(" or ", several.stream().map(Card::getName).toList());
            String to2 = "Hand".equalsIgnoreCase(dest) ? "your hand" : "Library".equalsIgnoreCase(dest) ? "your library" : "your hand or library";
            extra.addProperty("commanderMove", true);
            extra.addProperty("from", "Library".equalsIgnoreCase(dest) ? "Library" : "Hand".equalsIgnoreCase(dest) ? "Hand" : "Battlefield");
            extra.addProperty("important", true);
            extra.addProperty("ifNot", "It goes to " + to2 + ".");
            return "One of your commanders (" + names + ") is being put into " + to2 + ". Put it into the command zone instead? No: It goes to " + to2 + ".";
        }
        if (c == null) return null;
        String to = "Hand".equalsIgnoreCase(dest) ? "your hand" : "Library".equalsIgnoreCase(dest) ? "your library" : "your hand or library";
        extra.addProperty("commanderMove", true);
        extra.addProperty("from", "Library".equalsIgnoreCase(dest) ? "Library" : "Hand".equalsIgnoreCase(dest) ? "Hand" : "Battlefield");
        extra.add("card", ViewJson.card(c, mv));
        extra.addProperty("ifNot", "It goes to " + to + ".");
        // 0.3.3 (audit: Unsummon on your own commander sent it home without asking): from your hand you recast it with no
        // commander tax, so this is always your call
        if (!"Library".equalsIgnoreCase(dest)) extra.addProperty("important", true);
        return "Your commander " + c.getName() + " is being put into " + to + ". Put it into the command zone instead? No: It goes to " + to + ".";
    }

    /**
     * R33 rules: will this exiled card come back on its own? A delayed trigger that remembers it (Norin the Wary,
     * Otherworldly Journey, Flicker of Fate-style "return at the next end step") or a permanent that exiled it and is
     * still on the battlefield ("until ~ leaves the battlefield": Banisher Priest, Oblivion Ring). Sending a commander to
     * the command zone then loses that free return, so the question must never be answered for the player.
     * Returns a few words ("comes back to the battlefield at the next end step") or null.
     */
    /**
     * 0.3.3 (zones audit): a commander in the graveyard that comes back by its own keyword or text: persist / undying
     * (returns to the battlefield, if it qualifies), escape (may be cast from the graveyard), or its own "when it dies,
     * return it" trigger (The Scarab God). Sending it home loses that, so the question is never answered for the player.
     * Returns a few words or null.
     *
     * 0.3.3 (hunt batch 2 #24: Marchesa, Squee, Hogaak, Brokkos, Jarad and Dorothea were still sent home without asking): also
     * what the scripts do: castable from the graveyard (Forge's own permission, also another card's), disturb, an ability or
     * trigger of the card that works from the graveyard and returns it, and a trigger that saw it die and returns it (its own,
     * or one another card gave it). A graveyard ability that does something else (exiles it for a token) doesn't count.
     */
    static String returnsFromGraveyard(Card c) {
        try {
            if (c.hasKeyword(forge.game.keyword.Keyword.PERSIST) || c.hasKeyword(forge.game.keyword.Keyword.UNDYING))
                return "may come back to the battlefield (" + (c.hasKeyword(forge.game.keyword.Keyword.PERSIST) ? "persist" : "undying") + ")";
            if (c.hasKeyword(forge.game.keyword.Keyword.ESCAPE)) return "you may still cast it from there with escape";
            String text = c.getOracleText() == null ? "" : c.getOracleText().toLowerCase(java.util.Locale.ROOT);
            if (text.matches("(?s).*when [^.]* dies,[^.]*return it.*")) return "comes back by its own ability";
            if (!c.mayPlay(c.getOwner()).isEmpty()) return "you may still cast it from there";
            if (c.hasKeyword(forge.game.keyword.Keyword.DISTURB)) return "you may still cast it from there with disturb";
            for (SpellAbility sa : c.getNonManaAbilities()) {
                if (sa.getRestrictions() == null || sa.getRestrictions().getZone() != ZoneType.Graveyard) continue;
                String to = returnedTo(sa, c, false, c.getOwner());
                if (to != null) return "has an ability that returns it from there to " + to;
            }
            for (forge.game.trigger.Trigger t : c.getTriggers()) {
                if (t.getActiveZone() == null || !t.getActiveZone().contains(ZoneType.Graveyard)) continue;
                String to = returnedTo(t.ensureAbility(), c, false, c.getOwner());
                if (to != null) return "has a trigger that returns it from there to " + to;
            }
            for (String to : deathReturns(c)) if (!to.startsWith(TAKEN)) return "comes back to " + to + " by a triggered ability";
        } catch (RuntimeException e) {
            // only a reason to ask
        }
        return null;
    }

    /** 0.3.3: marks a return that puts the card under another player's control; the player's name follows. */
    private static final String TAKEN = "\0";

    /** 0.3.3 (channel review): the player who gets this card if it stays in the graveyard (Grave Betrayal, Necroskitter), or null. */
    static String takenBy(Card c) {
        try {
            for (String to : deathReturns(c)) if (to.startsWith(TAKEN)) return to.substring(TAKEN.length());
        } catch (RuntimeException e) {
            // only a warning
        }
        return null;
    }

    /**
     * 0.3.3 (hunt batch 2 #24): where the triggers that saw this card die return it ("the battlefield" / "your hand" / TAKEN + name). A
     * trigger is still waiting in Forge's trigger handler when a spell killed the card, and already in line for the stack when
     * state-based actions did (damage), because Forge asks the commander question one round later then.
     */
    private static List<String> deathReturns(Card c) {
        List<String> out = new ArrayList<>();
        Game g = c.getGame();
        if (g == null) return out;
        if (field(g.getTriggerHandler(), "waitingTriggers") instanceof Collection<?> waiting) {
            for (Object o : new ArrayList<>(waiting)) {
                if (!(o instanceof forge.game.trigger.TriggerWaiting w) || w.getTriggers() == null) continue;
                if (!(w.getParams().get(forge.game.ability.AbilityKey.Card) instanceof Card dead) || dead.getId() != c.getId()) continue;
                for (forge.game.trigger.Trigger t : w.getTriggers()) {
                    String to = returnedTo(t.ensureAbility(), c, true, t.getHostCard() == null ? null : t.getHostCard().getController());
                    if (to != null) out.add(to);
                }
            }
        }
        if (field(g.getStack(), "simultaneousStackEntryList") instanceof Collection<?> next) {
            for (Object o : new ArrayList<>(next)) {
                if (!(o instanceof SpellAbility sa) || !(sa.getTriggeringObject(forge.game.ability.AbilityKey.Card) instanceof Card dead) || dead.getId() != c.getId()) continue;
                String to = returnedTo(sa, c, true, sa.getActivatingPlayer() != null ? sa.getActivatingPlayer() : sa.getHostCard() == null ? null : sa.getHostCard().getController());
                if (to != null) out.add(to);
            }
        }
        return out;
    }

    /**
     * Does this ability put card c from the graveyard onto the battlefield or into a hand, itself or by the delayed trigger it sets
     * up? died: it triggered on c dying ("return that card"), else it is c's own and works from the graveyard ("return ~").
     */
    private static String returnedTo(SpellAbility ability, Card c, boolean died, Player by) {
        for (SpellAbility x = ability; x != null; x = x.getSubAbility()) {
            if (x.getApi() == forge.game.ability.ApiType.DelayedTrigger && died && x.getParamOrDefault("RememberObjects", "").startsWith("Triggered")) {
                for (SpellAbility y = x.getAdditionalAbility("Execute"); y != null; y = y.getSubAbility())
                    if (y.getParamOrDefault("Defined", "").startsWith("DelayTriggerRemembered") && fromGraveyard(y, c, by) != null) return fromGraveyard(y, c, by);
                continue;
            }
            String to = fromGraveyard(x, c, by);
            if (to == null) continue;
            String who = x.getParamOrDefault("Defined", x.getParamOrDefault("ThisDefinedAndTgts", x.usesTargeting() || x.hasParam("ChangeType") ? "" : "Self"));
            boolean self = who.equals("Self") && x.getHostCard() != null && x.getHostCard().getId() == c.getId();
            if (self || (died && who.startsWith("Triggered") && who.contains("Card"))) return to;
        }
        return null;
    }

    /** by: whose ability it is (they get the card when it says GainControl). */
    private static String fromGraveyard(SpellAbility x, Card c, Player by) {
        if (x.getApi() != forge.game.ability.ApiType.ChangeZone || !x.getParamOrDefault("Origin", "").contains("Graveyard")) return null;
        String d = x.getParamOrDefault("Destination", "");
        if (d.equals("Battlefield") && x.hasParam("GainControl")) {
            String g = x.getParam("GainControl");
            Player to = by;
            if (!g.equals("True") && !g.equals("You")) {
                try {
                    List<Player> p = forge.game.ability.AbilityUtils.getDefinedPlayers(x.getHostCard(), g, x);
                    if (!p.isEmpty()) to = p.get(0);
                } catch (RuntimeException e) { /* whose ability it is */ }
            }
            if (to == null || !to.equals(c.getOwner())) return TAKEN + (to == null ? "another player" : to.getName());
        }
        return d.equals("Battlefield") ? "the battlefield" : d.equals("Hand") ? "your hand" : null;
    }

    private static String comesBack(Card c) {
        try {
            Game g = c.getGame();
            if (g == null) return null;
            Object list = field(g.getTriggerHandler(), "delayedTriggers");
            if (list instanceof Collection<?> trigs) {
                for (Object t : new ArrayList<>(trigs)) {
                    if (!(t instanceof forge.game.trigger.Trigger tr)) continue;
                    for (Object o : tr.getTriggerRemembered()) {
                        if (o instanceof Card r && r.getId() == c.getId() && returnsToBattlefield(tr)) {
                            String ph = tr.getMode() == forge.game.trigger.TriggerType.Phase ? String.valueOf(tr.getParam("Phase")).toLowerCase(java.util.Locale.ROOT) : "";
                            boolean yours = "You".equals(tr.getParam("ValidPlayer"));
                            return "comes back to the battlefield " + (ph.equals("end of turn") ? "at the next end step"
                                    : ph.equals("endcombat") ? "at end of combat"
                                    : ph.equals("upkeep") ? (yours ? "at your next upkeep" : "at the next upkeep")
                                    : ph.equals("cleanup") ? "at the end of the turn"
                                    : "later");
                        }
                    }
                }
            }
            Card by = c.getExiledWith();   // Oblivion Ring, Banisher Priest; never Rest in Peace (it exiles, nothing returns)
            if (by != null && by.getId() != c.getId() && by.isInPlay()
                    && String.valueOf(by.getOracleText()).toLowerCase(java.util.Locale.ROOT).contains("leaves the battlefield"))
                return "may come back if " + by.getName() + " leaves the battlefield";
        } catch (RuntimeException e) {
            // only a clearer question
        }
        return null;
    }

    /** R33 rules: does this delayed trigger put a card onto the battlefield (not "sacrifice it", "exile it at end step")? */
    private static boolean returnsToBattlefield(forge.game.trigger.Trigger tr) {
        try {
            SpellAbility sa = tr.getOverridingAbility();
            for (SpellAbility x = sa; x != null; x = x.getSubAbility())
                if (x.getApi() == forge.game.ability.ApiType.ChangeZone && "Battlefield".equals(x.getParam("Destination"))) return true;
            if (sa != null) return false;
            String ex = tr.getParam("Execute");
            String sv = ex == null || tr.getHostCard() == null ? "" : String.valueOf(tr.getHostCard().getSVar(ex));
            return sv.contains("ChangeZone") && sv.contains("Destination$ Battlefield");
        } catch (RuntimeException e) {
            return true;   // unsure: asking is the safe side
        }
    }

    /** R15 boards-c (G-5): most names offered at once by a "name a card" question. */
    static final int NAME_LIST_MAX = 60;

    /**
     * R15 boards-c (G-5): "name a card" sent EVERY card face Forge knows (~30,000 options, a multi-megabyte decision).
     * Now: a normal "choose" decision (old clients keep working) whose options are the nameable cards the player can SEE
     * (battlefield, graveyards, exile, stack, command zones, own hand; never an opponent's hidden cards), marked
     * "nameACard":true with "searchable": how many names it accepts. The client may instead reply {"text":"<name>"}: an
     * exact name (any case) is taken; otherwise the question comes again listing the closest names (up to 60) with a
     * "lastError". Forge still checks the named card against the card's rule (e.g. "nonland card name").
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    private Object nameACard(String message, List choices) {
        Map<String, Object> byName = new LinkedHashMap<>();
        for (Object c : choices) byName.putIfAbsent(((forge.game.card.CardFaceView) c).getName().toLowerCase(java.util.Locale.ROOT), c);
        java.util.TreeMap<String, Object> seen = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        try {
            List<Card> visible = new ArrayList<>();
            for (ZoneType z : new ZoneType[] { ZoneType.Battlefield, ZoneType.Graveyard, ZoneType.Exile, ZoneType.Stack, ZoneType.Command })
                for (Card c : game().getCardsIn(z)) visible.add(c);
            for (Card c : controller.getPlayer().getCardsIn(ZoneType.Hand)) visible.add(c);
            for (Card c : visible) {
                if (c.isFaceDown()) continue;
                for (forge.card.CardStateName st : c.getStates()) {
                    String n = c.getState(st).getName();
                    Object face = n == null ? null : byName.get(n.toLowerCase(java.util.Locale.ROOT));
                    if (face != null) seen.putIfAbsent(n, face);
                }
            }
        } catch (RuntimeException e) {
            // only suggestions: fall back to the first names below
        }
        List list = new ArrayList(seen.values());
        if (list.isEmpty()) list = new ArrayList(choices.subList(0, Math.min(NAME_LIST_MAX, choices.size())));
        String error = null;
        while (true) {
            Decider.Options o = new Decider.Options();
            for (Object c : list) o.add(((forge.game.card.CardFaceView) c).getName());
            JsonObject q = Decider.question("choose", message, o, 1, 1);
            q.addProperty("nameACard", true);
            q.addProperty("searchable", byName.size());
            q.addProperty("hint", "Choose a card shown here, or type any card name");
            if (error != null) q.addProperty("lastError", error);
            int n = o.size();
            JsonObject r = decider.askRaw(q, reply -> {
                if (reply.has("text")) {
                    if (!reply.get("text").isJsonPrimitive() || reply.get("text").getAsString().isBlank()) return "type a card name";
                    return null;
                }
                try {
                    var c = reply.get("choose");
                    int id = c.isJsonArray() ? (c.getAsJsonArray().size() == 1 ? c.getAsJsonArray().get(0).getAsInt() : -1) : c.getAsInt();
                    return id >= 0 && id < n ? null : "choose one of the " + n + " options, or reply {\"text\":\"<card name>\"}";
                } catch (RuntimeException e) {
                    return "reply needs \"choose\": [option id], or \"text\": \"<card name>\"";
                }
            });
            if (r == null) return list.get(0);   // conceded: Forge needs some answer
            if (!r.has("text")) {
                var c = r.get("choose");
                return list.get(c.isJsonArray() ? c.getAsJsonArray().get(0).getAsInt() : c.getAsInt());
            }
            String typed = r.get("text").getAsString().trim();
            String key = typed.toLowerCase(java.util.Locale.ROOT);
            Object exact = byName.get(key);
            if (exact != null) return exact;
            List starts = new ArrayList(), contains = new ArrayList();
            for (Map.Entry<String, Object> e : byName.entrySet()) {
                if (e.getKey().startsWith(key)) starts.add(e.getValue());
                else if (e.getKey().contains(key)) contains.add(e.getValue());
                if (starts.size() >= NAME_LIST_MAX) break;
            }
            starts.addAll(contains);
            if (starts.isEmpty()) {
                error = "No card is named \"" + typed + "\". Check the spelling, or choose a card shown here.";
            } else {
                list = new ArrayList(starts.subList(0, Math.min(NAME_LIST_MAX, starts.size())));
                error = "No card is named exactly \"" + typed + "\". Closest names" + (starts.size() > NAME_LIST_MAX ? " (first " + NAME_LIST_MAX + ")" : "") + ":";
            }
        }
    }

    // R15 sweep (G-9): the reason Forge refused the last target click, for the next question about the same input
    private volatile boolean clickRefused;
    private Input refusedIn;
    private String refusal;
    // R17 mana: a source tapped for the open payment can be clicked again to untap it (see ManaUntap)
    private final ManaUntap untap = new ManaUntap();
    private List<ManaUntap.Source> paidWith = List.of();
    // Soak B4 (0.2.4 audit): payments where Forge's Auto was pressed and paid nothing; it is not offered there again
    private final Set<InputPayMana> autoDidNothing = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    /**
     * R15 sweep (G-9, Rampaging Yao Guai / Grasp of Fate): Forge answers a refused target click by REPLACING its prompt with
     * the reason ("Rampaging Yao Guai - Cannot target this card (mana value limit exceeded)"), so the next question lost its
     * instruction ("Select any number of target artifacts...", "Targeted: ...", "(N more can be targeted)"). Show Forge's
     * own instruction again and send the reason as the question's "lastError" (+ an "error" note with the reason).
     */
    private void afterTargetClick(InputSelectTargets ist) {
        try {
            flushUiThread();
            String now = prompt;
            String reason = refusalReason(now);
            boolean current = controller.getInputQueue().getInput() == ist;
            if (reason != null && current) {
                ist.showMessage();   // Forge's own prompt text and buttons for this target step
                flushUiThread();
                refusedIn = ist;
                refusal = reason;
            }
            if (reason != null || clickRefused) {
                decider.note("error", "Forge did not accept that target" + (reason != null ? ": " + reason : ""));
            }
        } catch (RuntimeException e) {
            // only a nicer prompt: never let it break the question
        } finally {
            clickRefused = false;
        }
    }

    /** The reason part of Forge's refused-target message (InputSelectTargets.onCardSelected / onPlayerSelected), or null. */
    static String refusalReason(String prompt) {
        if (prompt == null) return null;
        for (String marker : new String[] { " - Cannot target this ", " - Cannot enchant this ", " - The selected card is not " }) {
            int at = prompt.indexOf(marker);
            if (at >= 0) return prompt.substring(at + 3).trim();
        }
        return null;
    }

    /**
     * "Choose N cards/players" (discard, sacrifice, ...) as ONE decision: the client sends all its
     * picks at once; we click them in Forge and press OK. Forge refuses OK if the picks are not
     * enough, and then we ask again.
     */
    private void selectMany(InputSelectEntitiesFromList<?> list) {
        for (Object o : new ArrayList<>(list.getSelected())) click(list, o);   // start from nothing selected
        flushUiThread();
        List<Object> choices = new ArrayList<>(list.getValidChoices());
        int min = Math.min((Integer) field(list, "min"), choices.size());
        int max = Math.min((Integer) field(list, "max"), choices.size());
        boolean canCancel = button2On && !button2.isEmpty();

        Decider.Options options = new Decider.Options();
        for (Object c : choices) {
            JsonObject extra = new JsonObject();
            if (c instanceof Card card) extra.add("card", ViewJson.card(card, me()));
            if (c instanceof Player p) extra.addProperty("player", p.getName());
            options.add(c instanceof Card card ? ViewJson.label(card, me()) : ((Player) c).getName(), extra);
        }
        addGroups(options, choices);
        // 0.3.3 (undo audit #6: Z at a sacrifice or discard cost while casting said "Answer this question first"): Cancel there
        // takes the cast back, so it is marked as the way back (castBack) Undo uses
        boolean castCost = controller.castBack.active() && !controller.castBack.pending();
        int cancel = canCancel ? options.add(button2, castCost ? controller.castBack.option(button("cancel")) : button("cancel")) : -1;
        String range = min == max ? String.valueOf(min) : min + " to " + max;
        // QA #9: "max" is the real limit (Land Tax: up to 3). The Cancel button is chosen on its own, so it never
        // counts towards the limit (it used to be max + 1, which let "All" pick 4).
        // R15 live-modes (Thrilling Discovery "you may discard two cards"): with Cancel offered, min drops to 1 so Cancel
        // alone is a valid reply; the dialog then allowed OK with ONE card and Forge refused it ("choose 2"). "pickMin"
        // tells the client how many cards an OK really needs.
        JsonObject pickExtra = new JsonObject();
        // 0.3.3 (staples audit #8: Bolas's Citadel "Sacrifice ten nonland permanents" offered 1 to 10, then refused fewer
        // than ten): Forge's "(N left)" is how many this answer really needs
        java.util.regex.Matcher left = java.util.regex.Pattern.compile("\\((\\d+) left\\)").matcher(String.valueOf(prompt));
        if (left.find()) {
            int need = Integer.parseInt(left.group(1));
            if (need > min && need <= max) { min = need; range = min == max ? String.valueOf(min) : min + " to " + max; }
        }
        if (canCancel && min > 1) pickExtra.addProperty("pickMin", min);
        List<Integer> ids = decider.ask("select", plainerPrompt(list, prompt) + " (choose " + range + ")", options,   // 0.3.3: plainer words
                canCancel ? Math.min(min, 1) : min, canCancel ? Math.max(max, 1) : max, false, pickExtra);
        if (decider.hasConceded()) return;
        if (ids.contains(cancel) && ids.size() > 1) {   // Cancel plus cards: treat as cards only
            ids = new ArrayList<>(ids);
            ids.remove(Integer.valueOf(cancel));
        }
        if (ids.contains(cancel)) {
            list.selectButtonCancel();
            return;
        }
        for (int id : ids) click(list, choices.get(id));
        flushUiThread();
        if (controller.getInputQueue().getInput() == list) list.selectButtonOK();   // Forge checks the count
        flushUiThread();
        if (controller.getInputQueue().getInput() == list && list.getSelected().size() > 0) {
            decider.note("error", "Forge did not accept that selection (choose " + range + ")");
        }
    }

    private static void click(InputSelectEntitiesFromList<?> list, Object o) {
        if (o instanceof Card c) list.selectCard(c, null, null);
        if (o instanceof Player p) list.selectPlayer(p, null);
    }

    /** Fill in every click Forge would accept for this input. */
    private void describe(Input input, Decider.Options options, List<Runnable> clicks) {
        Player me = controller.getPlayer();

        // The two buttons (labels come from Forge: "OK", "Cancel", "Auto", "Keep", "Mulligan", ...)
        if (button1On && !button1.isEmpty()) {
            options.add(button1, button("ok"));
            clicks.add(input::selectButtonOK);
        }
        if (button2On && !button2.isEmpty()) {
            // 0.3.3 (undo audit #6): a cost's yes/no while casting: No takes the cast back (castBack, for Undo / Z)
            options.add(button2, input instanceof InputConfirm && controller.castBack.here() ? controller.castBack.option(button("cancel")) : button("cancel"));
            clicks.add(input::selectButtonCancel);
        }

        // Cards and players that can be clicked
        Set<Card> cards = new LinkedHashSet<>();
        List<Player> players = new ArrayList<>();
        if (input instanceof InputSelectEntitiesFromList<?> list) {          // discard, sacrifice, choose cards...
            for (Object o : list.getValidChoices()) {
                if (o instanceof Card c) cards.add(c);
                if (o instanceof Player p) players.add(p);
            }
        } else if (input instanceof InputLondonMulligan) {                    // put cards on the bottom
            cards.addAll(me.getCardsIn(ZoneType.Hand));
        } else {
            // Any visible card Forge says a click would do something with (targets, mana sources, ...)
            Set<Card> visible = new LinkedHashSet<>(me.getCardsIn(ZoneType.Hand));
            visible.addAll(game().getCardsIn(List.of(ZoneType.Battlefield, ZoneType.Stack, ZoneType.Graveyard,
                    ZoneType.Exile, ZoneType.Command)));
            for (Card c : visible) {
                if (input.getActivateAction(c) != null) cards.add(c);
            }
            if (input instanceof InputSelectTargets) {
                SpellAbility sa = (SpellAbility) field(input, "sa");      // the spell being targeted
                for (Player p : game().getPlayers()) {
                    if (sa != null && sa.canTarget(p)) players.add(p);   // Forge's own target check
                }
            }
        }
        Collection<?> selected = input instanceof InputSelectEntitiesFromList<?> l ? l.getSelected() : List.of();
        // R15 live-practice: convoke / improvise keep the creatures already chosen to tap in Forge's "chosenCards" (they are
        // tapped only at the end); the next question listed them like the others, and choosing one again untaps it
        java.util.Set<?> convoked = field(input, "chosenCards") instanceof Map<?, ?> m ? m.keySet() : java.util.Set.of();
        for (Card c : cards) {
            JsonObject extra = new JsonObject();
            extra.add("card", ViewJson.card(c, me()));
            if (convoked.contains(c)) extra.addProperty("selected", true);
            if (input instanceof InputPayMana up && useless(up, c)) {   // soak B6: none of its mana pays anything still owed
                extra.addProperty("useless", true);
                extra.addProperty("hint", "Its mana can't pay anything still owed");
            }
            options.add((selected.contains(c) ? "(selected) " : "") + ViewJson.label(c, me()), extra);
            clicks.add(() -> {
                if (!input.selectCard(c, null, null)) {
                    if (input instanceof InputSelectTargets) clickRefused = true;   // R15 sweep (G-9): reported with the reason
                    else decider.note("error", "Forge did not accept that card");
                }
            });
        }
        for (Player p : players) {
            JsonObject extra = new JsonObject();
            extra.addProperty("player", p.getName());
            options.add((selected.contains(p) ? "(selected) " : "") + p.getName(), extra);
            clicks.add(() -> input.selectPlayer(p, null));
        }

        // 0.3.3 (GitHub issue #3: "Phyrexian mana can't be paid with life", K'rrik's "pay 2 life rather than {B}" did nothing):
        // Forge's own screen pays the life when you click your life total, a click our table never offered. Listed whenever
        // Forge would take it (Forge's own checks: phyrexian mana still owed, or K'rrik's {B}, and the life can be paid).
        if (input instanceof forge.gamemodes.match.input.InputPayManaOfCostPayment) {
            Player self = field(input, "player") instanceof Player pl ? pl : null;   // the payer (InputPayMana.player)
            String life = lifeForManaLabel(input, self);
            if (life != null) {
                JsonObject extra = new JsonObject();
                extra.addProperty("payLife", 2);
                options.add(life, extra);
                clicks.add(() -> input.selectPlayer(self, null));
            }
        }

        // Mana already floating in the pool can be spent too
        if (input instanceof InputPayMana pay) {
            for (byte color : ManaAtom.MANATYPES) {
                if (me.getManaPool().getAmountOfColor(color) > 0) {
                    JsonObject extra = null;
                    // soak B6: "Use {U} from mana pool" while only {G}{G} is owed did nothing when clicked
                    if (field(pay, "manaCost") instanceof forge.game.mana.ManaCostBeingPaid owed && !owed.isAnyPartPayableWith(color, me.getManaPool())) {
                        extra = new JsonObject();
                        extra.addProperty("useless", true);
                        extra.addProperty("hint", "That mana can't pay anything still owed");
                    } else if (field(pay, "saPaidFor") instanceof SpellAbility paidFor) {
                        // 0.3.3 (new-cards audit #9: Secluded Courtyard's mana for the wrong creature type was offered, and each
                        // click did nothing): mana whose own restriction doesn't allow this spell can't pay it
                        boolean any = false, allowed = false;
                        for (forge.game.mana.Mana m : me.getManaPool()) {
                            if ((m.isColorless() ? ManaAtom.COLORLESS : (m.getColor() & 0xFF)) != (color & 0xFF)) continue;
                            any = true;
                            try { if (m.meetsManaRestrictions(paidFor)) { allowed = true; break; } } catch (RuntimeException e) { allowed = true; break; }
                        }
                        if (any && !allowed) {
                            extra = new JsonObject();
                            extra.addProperty("useless", true);
                            extra.addProperty("hint", "That mana can only be spent on certain spells, not this one");
                        }
                    }
                    options.add("Use {" + MagicColor.toShortString(color) + "} from mana pool", extra);
                    clicks.add(() -> pay.useManaFromPool(color));
                }
            }
            // R17 mana (owner: "a click taps the mana and a click untaps it"): a source tapped for THIS payment, clicked
            // again, untaps and its mana comes off the cost ("untap":true; listed after every other option). Sources that
            // can't be untapped (a sacrificed Treasure...) are only listed in "paidWith", with the reason.
            paidWith = untap.sources(pay);
            for (ManaUntap.Source s : paidWith) {
                if (s.why() != null) continue;
                JsonObject extra = new JsonObject();
                extra.add("card", ViewJson.card(s.card(), me()));
                extra.addProperty("untap", true);
                options.add("Untap " + ViewJson.label(s.card(), me()), extra);
                clicks.add(() -> {
                    String why = untap.untap(pay, s, game());
                    if (why != null) decider.note("error", why);
                });
            }
        } else {
            paidWith = List.of();
        }
    }

    /**
     * Soak B6 (0.2.4 audit): a source Forge lists for a payment (it has a playable mana ability) none of whose mana
     * abilities can pay a pip still owed (Temple of the False God's {C}{C} for a {W}{W} rest): clicking it does nothing.
     * Forge's own test (InputPayMana.getUsefulManaAbilities: the colours the rest can use, and each ability's
     * isManaAbilityFor). Not useless when unsure.
     */
    @SuppressWarnings("deprecation")
    private static boolean useless(InputPayMana pay, Card c) {
        try {
            if (!(field(pay, "manaCost") instanceof forge.game.mana.ManaCostBeingPaid cost) || cost.isPaid()) return false;
            if (InputPayMana.getAllManaAbilities(c, (Player) field(pay, "player")).isEmpty()) return false;   // not a mana source click
            return pay.getUsefulManaAbilities(c).isEmpty();
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * Soak B5 (0.2.4 audit): Cancel during a payment takes the spell back and untaps what can be untapped, but not a source
     * whose mana ability can't be reversed (a sacrificed Treasure, a pain land or Talisman that dealt damage, a counter
     * removed): its mana stays in the pool. Say so on the Cancel option ("warning") before the player presses it.
     */
    static void cancelWarning(List<ManaUntap.Source> paid, Decider.Options options) {
        List<String> stuck = new ArrayList<>();
        for (ManaUntap.Source s : paid)   // ("already spent on something else": Forge's rollback may still untap it)
            if (s.why() != null && !s.why().contains("already spent") && !stuck.contains(s.card().getName())) stuck.add(s.card().getName());
        if (stuck.isEmpty()) return;
        String w = "Cancel can't undo " + BridgeController.andList(stuck) + ": that mana stays in your mana pool"
                + " (lost at the end of the step if unused).";
        for (var e : options.json) {
            JsonObject o = e.getAsJsonObject();
            if (o.has("button") && "cancel".equals(o.get("button").getAsString())) o.addProperty("warning", w);
        }
    }

    /** Soak B4: remove the button option ("ok" / "cancel") and its click; option ids stay 0..n-1. */
    private static void dropButton(Decider.Options options, List<Runnable> clicks, String which) {
        for (int i = 0; i < options.json.size(); i++) {
            JsonObject o = options.json.get(i).getAsJsonObject();
            if (o.has("button") && which.equals(o.get("button").getAsString())) {
                options.json.remove(i);
                clicks.remove(i);
                break;
            }
        }
        for (int i = 0; i < options.json.size(); i++) options.json.get(i).getAsJsonObject().addProperty("id", i);
    }

    /**
     * Soak B4: wrap the payment's Auto click (Forge's, SmartPay's or ChainPay's). When it leaves the payment open with the
     * cost unchanged, it is remembered (not offered again for this payment); when Forge's failed Auto gave the mana already
     * paid back to the pool but kept the pips paid, the cost is put back (ManaUntap.repairFailedAuto: no mana paid twice).
     */
    private void watchAuto(InputPayMana pay, Decider.Options options, List<Runnable> clicks) {
        for (int i = 0; i < options.json.size(); i++) {
            JsonObject o = options.json.get(i).getAsJsonObject();
            if (!o.has("button") || !"ok".equals(o.get("button").getAsString())) continue;
            Runnable click = clicks.get(i);
            clicks.set(i, () -> {
                String before = String.valueOf(AutoPay.field(pay, "manaCost"));
                click.run();
                flushUiThread();
                if (controller.getInputQueue().getInput() != pay || !(AutoPay.field(pay, "manaCost") instanceof forge.game.mana.ManaCostBeingPaid cost) || cost.isPaid()) return;
                boolean repaired = untap.repairFailedAuto(pay);
                if (repaired || before.equals(cost.toString())) autoDidNothing.add(pay);
            });
            return;
        }
    }

    private static JsonObject button(String which) {
        JsonObject j = new JsonObject();
        j.addProperty("button", which);
        return j;
    }

    private static String kindOf(Input input) {
        if (input instanceof InputPayMana) return "payMana";
        if (input instanceof InputSelectTargets) return "target";
        if (input instanceof InputConfirmMulligan) return "mulligan";
        if (input instanceof InputLondonMulligan) return "mulliganBottom";
        if (input instanceof InputSelectEntitiesFromList) return "select";
        if (input instanceof InputConfirm) return "confirm";
        // Convoke / Improvise: tap creatures/artifacts to help pay, one click at a time, then OK
        if (input.getClass().getSimpleName().equals("InputSelectCardsForConvokeOrImprovise")) return "convoke";
        return "input:" + input.getClass().getSimpleName();
    }

    /** Wait until Forge's UI thread has run everything queued so far (prompt/button updates). */
    private static void flushUiThread() {
        FThreads.invokeInEdtAndWait(() -> { });
        FThreads.invokeInEdtAndWait(() -> { });
    }

    /**
     * R15 boards-a: a yes/no question whose Forge default is No (defaultIsYes / defaultYes false) carries "defaultNo":true,
     * so the client can make No (the second option) the focused button. extra may be null; returns it (or a new object).
     */
    static JsonObject defaultNo(JsonObject extra, Object defaultYes) {
        if (!Boolean.FALSE.equals(defaultYes)) return extra;
        JsonObject e = extra == null ? new JsonObject() : extra;
        e.addProperty("defaultNo", true);
        return e;
    }

    /** Read a private field Forge doesn't expose (kept to one place so it's easy to fix if Forge changes). */
    /**
     * 0.3.3: the "Pay 2 life" option of a mana payment, or null when Forge would not take a click on your life total
     * (InputPayManaOfCostPayment.onPlayerSelected: phyrexian mana still owed, or "PayLifeInsteadOf:B" (K'rrik) with {B} owed,
     * and 2 more life can be paid).
     */
    static String lifeForManaLabel(Object input, Player me) {
        try {
            if (!(field(input, "manaCost") instanceof forge.game.mana.ManaCostBeingPaid owed) || me == null) return null;
            int already = field(input, "phyLifeToLose") instanceof Integer n ? n : 0;
            boolean effect = Boolean.TRUE.equals(field(input, "effect"));
            SpellAbility sa = field(input, "saPaidFor") instanceof SpellAbility x ? x : null;
            if (!me.canPayLife(already + 2, effect, sa)) return null;
            if (owed.containsPhyrexianMana()) return "Pay 2 life (for phyrexian mana)";
            if (me.hasKeyword("PayLifeInsteadOf:B") && owed.hasAnyKind(forge.card.mana.ManaAtom.BLACK)) return "Pay 2 life instead of {B}";
            return null;
        } catch (RuntimeException e) {
            return null;   // only an extra way to pay
        }
    }

    /**
     * 0.3.3 (payment audit #5): the reason Auto must not pay this ("Auto would tap City of Brass: 1 damage to you at 1
     * life. Tap other sources yourself, or Cancel."), or null. Pain per planned source: the most damage to you / life
     * paid by any of its mana abilities (Ancient Tomb's DealDamage, Mana Confluence's PayLife) plus "whenever it becomes
     * tapped" damage to you (City of Brass).
     */
    /**
     * 0.3.3 (hunt batch 1 #3): the life Auto would pay for the cost itself (Phyrexian pips, K'rrik's {B}) by ChainPay's plan;
     * marks the payment "autoPaysLife" (never pressed for the player) and adds it to the chip's text. 0 when none.
     */
    private int autoLife(InputPayMana pay, JsonObject extra) {
        try {
            if (!(field(pay, "manaCost") instanceof forge.game.mana.ManaCostBeingPaid owed) || !(field(pay, "player") instanceof Player me)) return 0;
            if (!ChainPay.lifePays(owed, me)) return 0;
            ChainPay.Result r = ChainPay.forPromptUnchecked(pay);
            int life = r.plan() == null ? -1 : 2 * r.plan().life;
            if (life == 0) return 0;   // the lands pay every pip (K'rrik with two Swamps): no life, no extra click
            extra.addProperty("autoPaysLife", true);
            if (life > 0) extra.addProperty("autoLife", life);
            String text = extra.has("autoPayText") ? extra.get("autoPayText").getAsString() : null;
            if (text != null && text.trim().endsWith(":")) text = null;   // "Auto-pay will tap: " with nothing to tap
            String lifeText = life > 0 ? "pay " + life + " life" : life < 0 ? "may pay life" : null;
            if (lifeText != null) extra.addProperty("autoPayText", text == null ? "Auto-pay will " + lifeText : text + ", and " + lifeText);
            return Math.max(life, 0);
        } catch (RuntimeException e) {
            return 0;
        }
    }

    private String lethalAuto(JsonObject extra, InputPayMana pay, int autoLife) {
        try {
            if (!(field(pay, "player") instanceof Player me) || !me.canLoseLife()) return null;
            int total = 0;
            List<String> names = new ArrayList<>();
            int costLife = autoLife > 0 && me.canPayLife(autoLife, false, null) ? autoLife : 0;
            total += costLife;
            if (extra.has("plannedTaps")) for (var e : extra.getAsJsonArray("plannedTaps")) {
                JsonObject t = e.getAsJsonObject();
                if (!t.has("id")) continue;
                Card c = game().findById(t.get("id").getAsInt());
                int p = c == null ? 0 : pain(c);
                if (p > 0) { total += p; if (!names.contains(c.getName())) names.add(c.getName()); }
            }
            if (total == 0 || total < me.getLife()) return null;
            String what = (names.isEmpty() ? "" : "tap " + String.join(", ", names)) + (names.isEmpty() || costLife == 0 ? "" : " and ")
                    + (costLife > 0 ? "pay " + costLife + " life for the cost" : "");
            return "Auto would " + what + ": " + total + " damage or life to you at " + me.getLife() + " life is lethal. Pay your own way, or Cancel.";
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static int pain(Card c) {
        int best = 0;
        for (SpellAbility ma : c.getManaAbilities()) {
            int d = 0;
            try {
                if (ma.getPayCosts() != null)
                    for (forge.game.cost.CostPart part : ma.getPayCosts().getCostParts())
                        if (part instanceof forge.game.cost.CostPayLife pl && pl.convertAmount() != null) d += pl.convertAmount();
            } catch (RuntimeException e) { /* unknown amount */ }
            for (SpellAbility s = ma; s != null; s = s.getSubAbility()) d += selfHarm(s, c);
            best = Math.max(best, d);
        }
        for (forge.game.trigger.Trigger t : c.getTriggers()) {
            if (t.getMode() != forge.game.trigger.TriggerType.Taps && t.getMode() != forge.game.trigger.TriggerType.TapsForMana) continue;
            try {
                for (SpellAbility s = t.ensureAbility(); s != null; s = s.getSubAbility()) best += selfHarm(s, c);
            } catch (RuntimeException e) { /* no ability */ }
        }
        return best;
    }

    private static int selfHarm(SpellAbility s, Card c) {
        try {
            if (s.getApi() == forge.game.ability.ApiType.DealDamage && "You".equals(s.getParamOrDefault("Defined", "")))
                return forge.game.ability.AbilityUtils.calculateAmount(c, s.getParamOrDefault("NumDmg", "0"), s);
            if (s.getApi() == forge.game.ability.ApiType.LoseLife && "You".equals(s.getParamOrDefault("Defined", "")))
                return forge.game.ability.AbilityUtils.calculateAmount(c, s.getParamOrDefault("LifeAmount", "0"), s);
        } catch (RuntimeException e) { /* unknown amount */ }
        return 0;
    }

    /**
     * 0.3.3 (staples audit #8): questions that don't say what they mean, by card. Sylvan Library: "Do you want to let that
     * player draw 2 cards?" (it means "draw two extra cards?"), "Choose a card" (it wants two), "Do you want to pay 4 life?"
     * twice (No puts that card back on top).
     */
    private String plainerPrompt(Input input, String ask) {
        try {
            if (ask == null) return ask;
            Object sa = null;
            for (String f : new String[] { "sa", "saPaidFor" }) {   // a payment input keeps its spell in saPaidFor
                try { sa = field(input, f); } catch (RuntimeException e) { sa = null; }
                if (sa != null) break;
            }
            if (sa instanceof SpellAbility s && s.getHostCard() != null) return plainer(s.getHostCard().getName(), ask);
            // no source on this input (Mox Diamond's replacement discard): the source the controller is working for, else the
            // prompt's first line (Forge often starts with the card's name)
            SpellAbility cur = controller.currentSource();
            if (cur != null && cur.getHostCard() != null) {
                String r = plainer(cur.getHostCard().getName(), ask);
                if (!r.equals(ask)) return r;
            }
            return plainer(ask.split("\n")[0].replaceAll("\\s*\\(\\d+\\)\\s*$", "").trim(), ask);   // "Mox Diamond (121)"
        } catch (RuntimeException e) {
            return ask;   // the plain question
        }
    }

    /** The rewording for this card's question (also used by BridgeController's confirmAction / chooseCardsForEffect). */
    static String plainer(String host, String ask) {
        if (host == null || ask == null) return ask;
        String a = ask.trim();
        if (host.equals("Sylvan Library")) {
            if (a.startsWith("Do you want to let that player draw 2 card") || a.startsWith("Do you want to draw 2 card"))
                return "Sylvan Library: draw two extra cards? (Then choose two cards drawn this turn: for each, pay 4 life to keep it or put it back on top of your library.)";
            if (a.endsWith("Choose a card")) return "Sylvan Library: choose two cards in your hand drawn this turn (for each: pay 4 life to keep it, or it goes back on top).";
            if (a.equals("Do you want to pay 4 life?")) return "Sylvan Library: pay 4 life to keep one of the chosen cards? (No: it goes back on top of your library.)";
        }
        // 0.3.3 (new-cards audit #8): "behold ... and exile it" cards (Champions of the Perfect) asked for "cards to reveal"
        if (ask.contains("to reveal")) {
            try {
                var pc = forge.model.FModel.getMagicDb().getCommonCards().getCard(host);
                String oracle = pc == null ? "" : String.valueOf(pc.getRules().getOracleText()).toLowerCase(java.util.Locale.ROOT);
                if (oracle.contains("behold") && oracle.contains("exile")) return ask.replace("to reveal", "to behold (it will be exiled)");
            } catch (RuntimeException e) { /* as asked */ }
        }
        // Reanimate's payment said "You lose 0 life" (the target's mana value is counted on resolution)
        if (host.equals("Reanimate") && ask.matches("(?s).*You loses? 0 life.*")) return ask.replaceAll("You loses? 0 life", "You lose life equal to its mana value");
        // Mox Diamond: "Discard 1 card" never said that choosing none puts the Mox into the graveyard
        if (host.equals("Mox Diamond") && (a.endsWith("Discard 1 card") || a.endsWith("Discard 1 card(s)")))
            return "Mox Diamond: discard a land card to put Mox Diamond onto the battlefield (choose none: Mox Diamond goes to your graveyard instead).";
        return ask;
    }

    private static Object field(Object o, String name) {
        for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(o);
            } catch (NoSuchFieldException e) {
                // try the superclass
            } catch (IllegalAccessException e) {
                return null;
            }
        }
        return null;
    }

    private static void sleep(int ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
