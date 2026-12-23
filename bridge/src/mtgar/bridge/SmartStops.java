// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import forge.game.Game;
import forge.game.GameEntity;
import forge.game.card.Card;
import forge.game.combat.Combat;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.spellability.TargetChoices;

/**
 * "Smart stops": when should a player be asked for priority?
 *
 * NeoForge and Forge's desktop screen decide this from "can I afford something?" (a scan that misses
 * abilities and passes your turn away) plus fixed phase stops (which stop you for every spell anyone
 * casts). We decide it from "does this moment matter to me?", and once we stop we ALWAYS show
 * everything Forge says you could do, affordable or not, so nothing is ever skipped silently.
 *
 * On your own turn we stop when you have any non-mana action (affordable or not). On opponents' turns we
 * stop only when you could really respond: an action Forge thinks you can afford, or any activated
 * ability of a permanent or your commander (where Forge's affordability scan is least reliable).
 * Stop if:
 *   - your own main phases (MAIN1, MAIN2) and any extra steps you chose for your own turn
 *   - something on top of the stack targets you, your permanents or your spells/abilities
 *   - an opponent's spell/ability on the stack hits everyone ("each creature", "all permanents"...)
 *   - you (or one of your planeswalkers/battles) are being attacked, in the declare-attackers step
 *   - the end step of the player right before you (last instant-speed window before your turn)
 *   - any extra steps you chose for opponents' turns
 *   - "hold priority" is on (you want to respond to your own spell, or combo)
 * Pass otherwise. Your own spell/ability on top of the stack passes (let it resolve) unless you hold.
 * "End turn" passes everything until your next turn, except things that target you, hit everyone or attack you
 * (if endTurnInterrupts is on).
 * 0.3.3 (a player's report: a Wrath of God resolved while he held Heroic Intervention and the mana for it): something that
 * targets you or your things, hits everyone (by the ability's type: DestroyAll, SacrificeAll, ChangeZoneAll, a -X/-X to
 * all...) or could end the game for you ALWAYS stops when you hold anything you could cast or activate right now,
 * affordable or not, also during End turn and Resolve all: our "can you afford it" answer can be wrong, and that moment
 * must never be skipped because of it.
 *
 * Settings come from the client: any reply may carry "smartStops": {...} (see apply()).
 */
public final class SmartStops {

    /** R14 engine: auto-advance reasons (the client shows them as a calm caption). */
    public static final String IDLE_TURN_PASSED = "Nothing to play: turn passed";
    public static final String IDLE_BEFORE_COMBAT = "Nothing to play: on to attacks";

    /** Why we stopped (shown by the client), or null = pass without asking. */
    public record Verdict(boolean ask, String reason) {
        static Verdict pass(String why) { return new Verdict(false, cap(why)); }
        static Verdict stop(String why) { return new Verdict(true, cap(why)); }
    }

    /** Round 6: every reason/notice the player sees starts with a capital letter (card names are left alone). */
    static String cap(String s) {
        return s == null || s.isEmpty() || !Character.isLowerCase(s.charAt(0)) ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private boolean enabled = false;                  // off = the old fixed phase stops (tests, window.html)
    private Set<String> myStops = new HashSet<>(List.of("MAIN1", "MAIN2"));
    private Set<String> theirStops = new HashSet<>();
    private boolean stopWhenTargeted = true;
    private boolean stopWhenAttacked = true;
    private boolean stopOnMassEffects = true;
    private boolean stopBeforeMyTurn = true;          // end step of the player before you
    private boolean stopOnEveryOpponentSpell = false; // "full control" for opponents' spells
    private boolean endTurnInterrupts = true;
    static final String HOLDING = "You're holding priority";
    private boolean hold = false;                     // hold priority (one stop, then it clears)
    private int holdTurn = -1;                        // 0.3.3 (A82): the turn Hold was armed in (-1: at the next look)
    private boolean resolveAll = false;               // pass until the stack is empty (one-shot)
    private Set<String> yieldTo = new HashSet<>();    // card names whose spells/abilities always resolve without a stop
                                                      // (unless they target you)
    private Set<String> yieldBefore = null;           // 0.3.3 (A72): names the table still had from earlier games
    private int endTurnUntil = -1;                    // "end turn": pass until a turn after this one begins
    private int aiPaceMs = 0;                         // pause after each opponent spell, so a person can see it
    // R14 engine: "End my turn automatically when I have nothing to play" (default on). On your own turn, with an empty
    // stack, the default main-phase stops (MAIN1/MAIN2) pass when nothing you could do is affordable (see decide()).
    private boolean autoEndTurn = true;

    // Round 8 "Opponent pace" (Round 9: Fast 0.5): multiplier for the presentation pauses after opponent actions (see Decider pacing).
    // -1 = not sent (old clients): Normal (1.0) unless their aiPaceMs is 0 ("None"), which turns the pauses off.
    private double oppPace = -1;
    private String oppPaceName = null;
    // R26 mana: the auto-pay plan ("payMode": "smart" = SmartPay, keeps instant-speed cards castable; "forge" = Forge's own
    // planner) and "holdUp": ids of hand cards the player pinned "keep mana open for this" (see SmartPay)
    private String payMode = "smart";
    private Set<Integer> holdUp = Set.of();
    static final java.util.Map<String, Double> PACES = java.util.Map.of("off", 0.0, "fast", 0.5, "normal", 1.0, "relaxed", 1.6);

    /** Milliseconds to pause the game after an opponent casts a spell (0 = no pause). Round 8: only read through paceFactor. */
    public synchronized int aiPaceMs() { return enabled ? aiPaceMs : 0; }

    /** Round 8: multiplier for opponent-action pauses (0 = none). Needs smart stops on (tests and old clients: none). */
    public synchronized double paceFactor() {
        if (!enabled) return 0;
        if (oppPace >= 0) return oppPace;
        return aiPaceMs > 0 ? 1.0 : 0;
    }

    /**
     * Round 8: the player asked to skip ahead in THIS turn (no presentation pauses): Resolve all is running, or End turn
     * was pressed during the current turn. End turn pressed on your own turn keeps passing through the opponents' turns
     * that follow, but those turns are still paced (it is the usual way to finish your turn, not "don't show me").
     */
    /** 0.3.3: "Stop passing": End turn and Resolve all end now; the next moment that is one of your stops asks you. */
    public synchronized void stopPassing() {
        endTurnUntil = -1;
        resolveAll = false;
    }

    public synchronized boolean passingEverything(Game game) {
        if (!enabled) return false;
        if (resolveAll) return true;
        return endTurnUntil >= 0 && game != null && game.getPhaseHandler().getTurn() == endTurnUntil;
    }

    private volatile boolean loopStop = false;

    /** R26 loops: true once after the client asked to stop a repeating loop ({"loopStop":true}); clears it. */
    public boolean takeLoopStop() { boolean s = loopStop; loopStop = false; return s; }

    /** Round 8: the player always lets this card's spells and abilities resolve. */
    public synchronized boolean yields(String cardName) { return yieldTo.contains(cardName); }

    public boolean enabled() { return enabled; }

    /** 0.3.3 (undo audit #3): Hold is armed (the next stop is yours). */
    public synchronized boolean holding() { return hold; }

    /** 0.3.3 (undo audit #3, H2): a held cast was cancelled: arm Hold again for the recast. */
    public synchronized void rearmHold() { hold = true; holdTurn = -1; }

    /** fb-0196: a combo's repeat ended before the stop it had set Hold for (CycleRepeat). */
    synchronized void dropHold() { hold = false; }

    /** Read settings sent by the client: {"enabled":true,"myStops":["MAIN1"],"hold":true,"endTurn":true,...}. */
    public synchronized void apply(JsonObject s, Game game) {
        if (s.has("enabled")) enabled = s.get("enabled").getAsBoolean();
        if (s.has("myStops")) myStops = strings(s.get("myStops"));
        if (s.has("theirStops")) theirStops = strings(s.get("theirStops"));
        if (s.has("stopWhenTargeted")) stopWhenTargeted = s.get("stopWhenTargeted").getAsBoolean();
        if (s.has("stopWhenAttacked")) stopWhenAttacked = s.get("stopWhenAttacked").getAsBoolean();
        if (s.has("stopOnMassEffects")) stopOnMassEffects = s.get("stopOnMassEffects").getAsBoolean();
        if (s.has("stopBeforeMyTurn")) stopBeforeMyTurn = s.get("stopBeforeMyTurn").getAsBoolean();
        if (s.has("stopOnEveryOpponentSpell")) stopOnEveryOpponentSpell = s.get("stopOnEveryOpponentSpell").getAsBoolean();
        if (s.has("endTurnInterrupts")) endTurnInterrupts = s.get("endTurnInterrupts").getAsBoolean();
        if (s.has("hold")) { hold = s.get("hold").getAsBoolean(); holdTurn = -1; }
        if (s.has("resolveAll")) {
            resolveAll = s.get("resolveAll").getAsBoolean();
            resolveAllKey = resolveAll && repeatCount >= 2 ? repeatKey : null;   // 0.3.3 (combos audit #6): pressed at a repeating trigger
            resolveAllItems = null;   // 0.3.3 (hunt batch 2 #22): what is on the stack now (without a game: at the next look)
            if (resolveAll && game != null) resolveAllCovers(game);
        }
        if (s.has("yieldTo")) {
            // 0.3.3 (A72, settled: "always let X resolve" lasts for this game only): the table keeps the list in its settings, so
            // what it sends first in a game (this object lives for one game) comes from earlier ones and doesn't count; a name
            // that was taken off and put on again does
            Set<String> sent = strings(s.get("yieldTo"));
            if (yieldBefore == null) yieldBefore = new HashSet<>(sent);
            yieldBefore.retainAll(sent);
            sent.removeAll(yieldBefore);
            yieldTo = sent;
        }
        if (s.has("autoEndTurn")) autoEndTurn = s.get("autoEndTurn").getAsBoolean();   // R14 engine
        // R26 loops: the table's Stop for a loop repeating for the player (one-shot; LiveGame's settings sink delivers it while
        // the game runs on its own; Decider.askRaw reads it before the next question)
        if (s.has("loopStop") && s.get("loopStop").isJsonPrimitive() && s.get("loopStop").getAsBoolean()) loopStop = true;
        if (s.has("aiPaceMs")) aiPaceMs = Math.max(0, Math.min(3000, s.get("aiPaceMs").getAsInt()));
        if (s.has("oppPace") && s.get("oppPace").isJsonPrimitive()) {   // "fast" | "normal" | "relaxed" | "off" | a number
            try {
                String v = s.get("oppPace").getAsString().trim().toLowerCase();
                if (PACES.containsKey(v)) { oppPace = PACES.get(v); oppPaceName = v; }
                else { oppPace = Math.max(0, Math.min(3, Double.parseDouble(v))); oppPaceName = null; }
            } catch (RuntimeException e) {
                // unknown value: keep the current pace
            }
        }
        if (s.has("endTurn") && game != null) {
            endTurnUntil = s.get("endTurn").getAsBoolean() ? game.getPhaseHandler().getTurn() : -1;
        }
        if (s.has("payMode") && s.get("payMode").isJsonPrimitive()) {   // R26 mana; "pick" is the client's (it never auto-accepts)
            String m = s.get("payMode").getAsString().trim().toLowerCase();
            payMode = "forge".equals(m) ? "forge" : "smart";
        }
        if (s.has("holdUp") && s.get("holdUp").isJsonArray()) {   // R26 mana: hand card ids pinned "keep mana open"
            Set<Integer> ids = new HashSet<>();
            for (JsonElement x : s.getAsJsonArray("holdUp")) {
                try { ids.add(x.getAsInt()); } catch (RuntimeException e) { /* not an id: ignored */ }
            }
            holdUp = Set.copyOf(ids);
        }
    }

    /** R26 mana: true = SmartPay may replace Forge's auto-pay plan (the default); false = always Forge's plan. */
    public synchronized boolean smartPay() { return !"forge".equals(payMode); }

    /** R26 mana: the hand cards (ids) the player asked to keep mana open for. */
    public synchronized Set<Integer> holdUp() { return holdUp; }

    private static Set<String> strings(JsonElement e) {
        Set<String> out = new HashSet<>();
        for (JsonElement x : e.getAsJsonArray()) out.add(x.getAsString());
        return out;
    }

    /** Current settings, echoed to the client in every priority decision. */
    public synchronized JsonObject toJson(Game game) {
        JsonObject o = new JsonObject();
        o.addProperty("enabled", enabled);
        o.add("myStops", toArray(myStops));
        o.add("theirStops", toArray(theirStops));
        o.addProperty("stopWhenTargeted", stopWhenTargeted);
        o.addProperty("stopWhenAttacked", stopWhenAttacked);
        o.addProperty("stopOnMassEffects", stopOnMassEffects);
        o.addProperty("stopBeforeMyTurn", stopBeforeMyTurn);
        o.addProperty("stopOnEveryOpponentSpell", stopOnEveryOpponentSpell);
        o.addProperty("endTurnInterrupts", endTurnInterrupts);
        o.addProperty("hold", hold);
        o.addProperty("resolveAll", resolveAll);
        o.add("yieldTo", toArray(yieldTo));
        o.addProperty("autoEndTurn", autoEndTurn);   // R14 engine
        o.addProperty("aiPaceMs", aiPaceMs);
        if (oppPaceName != null) o.addProperty("oppPace", oppPaceName);
        else if (oppPace >= 0) o.addProperty("oppPace", oppPace);
        o.addProperty("endTurn", endTurnActive(game));
        return o;
    }

    private static com.google.gson.JsonArray toArray(Set<String> s) {
        com.google.gson.JsonArray a = new com.google.gson.JsonArray();
        s.stream().sorted().forEach(a::add);
        return a;
    }

    /**
     * QA #18: true when this player pressed "End turn" during their own current turn, so the declare-attackers
     * question is skipped (no attack). Only with smart stops on; a new turn clears End turn as usual.
     */
    public synchronized boolean endTurnSkipsAttack(Game game, Player player) {
        if (!enabled || endTurnUntil < 0 || game == null) return false;
        PhaseHandler ph = game.getPhaseHandler();
        return ph.isPlayerTurn(player) && ph.getTurn() == endTurnUntil;
    }

    private boolean endTurnActive(Game game) {
        return endTurnUntil >= 0;
    }

    /**
     * Decide for this priority. hasActions = Forge lists at least one non-mana thing you could do
     * (affordable or not). With nothing to do there is never a reason to ask.
     */
    public synchronized Verdict decide(Game game, Player player, boolean hasActions, boolean worthResponding) {
        return decide(game, player, hasActions, worthResponding, null);
    }

    /**
     * R11: otherZone = why a card you may play from exile / a graveyard / a library top makes this empty-stack moment
     * worth a stop (mana floating that could pay for it, or it expires at the end of this turn), or null. It never
     * overrides End turn, Resolve all or a stack item; it only turns "Not one of your stops" / "Nothing that involves
     * you" into a stop.
     */
    public synchronized Verdict decide(Game game, Player player, boolean hasActions, boolean worthResponding, String otherZone) {
        return decide(game, player, hasActions, worthResponding, otherZone, null);
    }

    /**
     * R14 engine: what this player could still do on their own turn, for "End my turn automatically when I have nothing
     * to play". idle = no affordable non-mana spell, land drop or ability from any zone and no mana floating;
     * canAttack = a creature of theirs could still attack this turn. null = unknown (never auto-advance).
     */
    public record Idle(boolean idle, boolean canAttack) {}

    /** R14 engine: true when the default main-phase stop should pass because there is nothing to play. */
    private boolean skipIdleMain(String phase, Idle idle) {
        return autoEndTurn && idle != null && idle.idle() && ("MAIN1".equals(phase) || "MAIN2".equals(phase));
    }

    public synchronized boolean autoEndTurn() { return enabled && autoEndTurn; }

    public synchronized Verdict decide(Game game, Player player, boolean hasActions, boolean worthResponding, String otherZone, Idle idle) {
        return decide(game, player, hasActions, worthResponding, otherZone, idle, hasActions, null);
    }

    public synchronized Verdict decide(Game game, Player player, boolean hasActions, boolean worthResponding, String otherZone, Idle idle,
                                       boolean couldPay) {
        return decide(game, player, hasActions, worthResponding, otherZone, idle, couldPay, null);
    }

    /**
     * couldPay (0.3.3): some action could be paid now, or we aren't sure (false only when every one surely can't): a
     * threat (targeted, a wipe, "every opponent spell") stops only then, so a player who is truly tapped out isn't asked
     * at every wipe, and a player holding a free spell (Fierce Guardianship) always is.
     */
    public synchronized Verdict decide(Game game, Player player, boolean hasActions, boolean worthResponding, String otherZone, Idle idle,
                                       boolean couldPay, String answerTop) {
        return decide(game, player, hasActions, worthResponding, otherZone, idle, couldPay, answerTop, Held.NONE);
    }

    /**
     * 0.3.3: what the player holds for one special moment: trick = an affordable instant or flash card (A56, A69), attack = an
     * affordable pump or ability that can still help an attacking creature of theirs (A57), mine = their hand and what they
     * can play, as one text (D221: did anything change for them?), ally = their teammates' creatures (",12,15,") when they can
     * pay for something of sorcery speed, reached = those of them that such a play would help ("creatures your team
     * controls", "all creatures"; not Overrun, which is for your own). Names, or null.
     */
    public record Held(String trick, String attack, String mine, String ally, String reached) {
        static final Held NONE = new Held(null, null, null, null, null);
    }

    private Held held = Held.NONE;

    public synchronized Verdict decide(Game game, Player player, boolean hasActions, boolean worthResponding, String otherZone, Idle idle,
                                       boolean couldPay, String answerTop, Held held) {
        this.held = held;
        Verdict v = decideNow(game, player, hasActions, worthResponding, otherZone, idle, couldPay, answerTop);
        // 0.3.3 (combos audit #6: an AI's Vito + Exquisite Blood loop stopped you at every trigger): count the stops for the same
        // opponent trigger in a row in this step (repeatedStop: the table then offers Resolve all with one item on the stack)
        SpellAbility top = game.getStack().isEmpty() ? null : game.getStack().peekAbility();
        String step = game.getPhaseHandler().getTurn() + "|" + game.getPhaseHandler().getPhase();
        if (!step.equals(repeatStep)) { repeatStep = step; repeatKey = null; repeatCount = 0; }
        String key = repeatKeyOf(top, player);
        if (v.ask() && key != null) {
            if (key.equals(repeatKey)) repeatCount++;
            else { repeatKey = key; repeatCount = 1; }
        }
        return v;
    }

    // 0.3.3 (hunt batch 2 #22): the stack items (ids) Resolve all was pressed for, with the triggers and copies that came from them;
    // the items that are new since; and whether a new one was on the stack at the last look
    private Set<Integer> resolveAllItems = null;
    private final Set<Integer> resolveAllNew = new HashSet<>();
    private boolean resolveAllNewSeen = false;

    /**
     * 0.3.3 (hunt batch 2 #22: Resolve all pressed at Memnite let the opponent's next spell, Omniscience, resolve too: on their
     * turn they cast again before you ever see an empty stack): is the top item one that Resolve all was pressed for? A trigger
     * or copy that appears while no new spell or ability is (or just was) on the stack comes from those items; you get
     * priority before anything resolves, so nothing new is missed.
     */
    private boolean resolveAllCovers(Game game) {
        java.util.ArrayDeque<forge.game.spellability.SpellAbilityStackInstance> bottomUp = new java.util.ArrayDeque<>();
        for (forge.game.spellability.SpellAbilityStackInstance si : game.getStack()) bottomUp.addFirst(si);
        boolean first = resolveAllItems == null, foreign = !first && resolveAllNewSeen;
        if (first) {
            resolveAllItems = new HashSet<>();
            resolveAllNew.clear();
            SpellAbility at = bottomUp.isEmpty() ? null : bottomUp.peekLast().getSpellAbility();
            resolveAllAt = at == null || at.isSpell() || at.getHostCard() == null ? -1 : at.getHostCard().getId();
        }
        resolveAllNewSeen = false;
        for (forge.game.spellability.SpellAbilityStackInstance si : bottomUp) {
            int id = si.getId();
            SpellAbility sa = si.getSpellAbility();
            if (!resolveAllItems.contains(id) && !resolveAllNew.contains(id)) {
                if (first || (!foreign && (sa.isTrigger() || sa.isCopied()))) resolveAllItems.add(id);
                else resolveAllNew.add(id);
            }
            if (resolveAllNew.contains(id)) { foreign = true; resolveAllNewSeen = true; }
        }
        return !bottomUp.isEmpty() && resolveAllItems.contains(bottomUp.peekLast().getId());
    }

    private int resolveAllAt = -1;   // 0.3.3 (ST-7): the card whose ability Resolve all was pressed at

    private String repeatStep = null, repeatKey = null, resolveAllKey = null;
    private int repeatCount = 0;

    /** An opponent's trigger, by its card and its words (numbers left out): "the same trigger again" in a drain loop. */
    private static String repeatKeyOf(SpellAbility top, Player player) {
        if (top == null || !top.isTrigger() || top.getHostCard() == null || top.getActivatingPlayer() == null || top.getActivatingPlayer() == player) return null;
        String d;
        try { d = top.getStackDescription(); } catch (RuntimeException e) { d = null; }
        return top.getHostCard().getId() + "|" + String.valueOf(d).replaceAll("\\d+", "#");
    }

    /** How many times in a row (this step) you were stopped for the opponent's trigger now on top; 0 if it is another. */
    public synchronized int repeatedStop(Game game, Player player) {
        SpellAbility top = game == null || game.getStack().isEmpty() ? null : game.getStack().peekAbility();
        String key = repeatKeyOf(top, player);
        return key != null && key.equals(repeatKey) ? repeatCount : 0;
    }

    private Verdict decideNow(Game game, Player player, boolean hasActions, boolean worthResponding, String otherZone, Idle idle,
                              boolean couldPay, String answerTop) {
        SpellAbility top = game.getStack().isEmpty() ? null : game.getStack().peekAbility();
        PhaseHandler ph = game.getPhaseHandler();
        String phase = String.valueOf(ph.getPhase());
        boolean myTurn = ph.isPlayerTurn(player);
        // 0.3.3 (priority audit #5: End turn pressed on turn 2 still ran on turn 4; a Mac player "couldn't get out of
        // auto-pass"): End turn ends when your next turn begins and Resolve all when the stack is empty, BEFORE the
        // "nothing you can do" pass below (it returned first, so with nothing to do neither was ever cleared)
        if (endTurnUntil >= 0 && myTurn && ph.getTurn() != endTurnUntil) endTurnUntil = -1;
        if (resolveAll && top == null) resolveAll = false;
        // 0.3.3 (A82, PC-22: an unused Hold stopped you turns later at an empty moment): it is for this turn, and it is used up
        // by the first moment you could have held, also when there was nothing you could do then
        if (hold) {
            if (holdTurn < 0) holdTurn = ph.getTurn();
            else if (holdTurn != ph.getTurn()) hold = false;
        }
        if (top != null && !ally(top.getActivatingPlayer(), player)) mainAsked = null;   // 0.3.3 (D221): not only your ally acted
        if (!hasActions) { hold = false; noteIfTargeted(top, player); return Verdict.pass("Nothing you can do"); }

        // "End turn": runs until your next turn begins
        if (endTurnUntil >= 0) {
            if (myTurn && ph.getTurn() != endTurnUntil) endTurnUntil = -1;   // your new turn: it's over
            else {
                if (endTurnInterrupts) {
                    String why = couldPay ? answered(threat(player, top), top, answerTop) : null;   // 0.3.3: affordable or not (see the class comment)
                    if (why == null && worthResponding) why = targetedOrAttacked(game, player, top);
                    // 0.3.3 (priority audit #6): "every opponent spell", your answer to the top item, and the steps you ticked
                    // for opponents' turns interrupt End turn too
                    // 0.3.3 (ST-8: End turn asked about Soul Warden's trigger although it is on the "always let resolve" list)
                    if (why == null && top != null && top.getActivatingPlayer() != player && !ally(top.getActivatingPlayer(), player) && couldPay && !yielded(top)) {
                        // 0.3.3 (channel review: with "every opponent spell" on, your Counterspell wasn't named): your answer first, as below
                        if (answerTop != null) why = whose(top) + " is on the stack: your " + answerTop + " can respond to it";
                        else if (stopOnEveryOpponentSpell && top.isSpell()) why = top.getActivatingPlayer().getName() + " put " + topName(top) + " on the stack";
                    }
                    // (0.3.3, channel review: couldPay, not the affordability answer the normal path no longer trusts here)
                    if (why == null && top == null && !myTurn && couldPay && theirStops.contains(phase))
                        why = stepName(phase) + " (" + ph.getPlayerTurn().getName() + "'s turn)";
                    // 0.3.3 (A69, settled): End turn keeps the last window before your turn for an instant or flash card you can pay
                    if (why == null && top == null && !myTurn && held.trick() != null && stopBeforeMyTurn && ph.getPhase() == PhaseType.END_OF_TURN && nextOpponentTurnIsMine(game, player))
                        why = "Last chance before your turn: you can still cast " + held.trick();
                    if (why != null) { endTurnUntil = -1; return Verdict.stop(why + " (End turn was cancelled)"); }
                }
                noteIfTargeted(top, player);
                return Verdict.pass("End turn");
            }
        }

        if (hold) {
            hold = false;
            return Verdict.stop(HOLDING);
        }

        // "Resolve all": pass until the stack is empty (still stops if something targets you, when it can matter)
        if (resolveAll) {
            if (top == null) resolveAll = false;
            else if (!resolveAllCovers(game) && (resolveAllKey == null || !resolveAllKey.equals(repeatKeyOf(top, player)))) {
                // 0.3.3 (hunt batch 2 #22): a new spell or ability: the usual rules decide; what is left of the stack below it
                // keeps resolving when they pass
                boolean left = false;
                for (forge.game.spellability.SpellAbilityStackInstance si : game.getStack()) if (resolveAllItems.contains(si.getId())) left = true;
                resolveAll = false;
                Verdict v = decideNow(game, player, hasActions, worthResponding, otherZone, idle, couldPay, answerTop);
                if (v.ask()) return Verdict.stop(v.reason() + " (Resolve all was cancelled)");
                resolveAll = left;
                return v;
            } else {
                String why = couldPay ? answered(threat(player, top), top, answerTop) : null;   // 0.3.3: affordable or not (see the class comment)
                // 0.3.3 (ST-7: ten Pestilence activations, ten questions): pressed at an ability, Resolve all covers that card's
                // other abilities already on the stack; one that targets you still stops
                if (why != null && !top.isSpell() && top.getHostCard() != null && top.getHostCard().getId() == resolveAllAt && targetsMine(top, player) == null) why = null;
                // 0.3.3 (combos audit #6): Resolve all pressed at an opponent's repeating trigger lets that same trigger through
                // each time it comes back (a drain loop); anything else that targets you still stops you
                if (why != null && resolveAllKey != null && resolveAllKey.equals(repeatKeyOf(top, player))) {
                    noteIfTargeted(top, player);
                    return Verdict.pass("Resolve all: " + topName(top) + " again");
                }
                if (why == null) { noteIfTargeted(top, player); return Verdict.pass("Resolve all"); }
                resolveAll = false;
                return Verdict.stop(why + " (Resolve all was cancelled)");
            }
        }

        if (top != null) {
            Player caster = top.getActivatingPlayer();
            boolean ally = ally(caster, player);   // 0.3.3 (hunt batch 1 #12): "every opponent spell" is about opponents
            if (caster == player) {
                // 0.3.3 (batch 1 #9): your own trigger on top and an affordable Strionic Resonator-style answer: you are asked
                if (answerTop != null) return Verdict.stop("Your " + topName(top) + " is on the stack: your " + answerTop + " can respond to it");
                // 0.3.3 (staples audit #5): the last moment to use a card your own trigger is about to remove (Urza's Saga's
                // chapter III: tap it for the second Construct), or floating mana in your combat (BridgeController.otherZoneStop)
                if (otherZone != null) return Verdict.stop(otherZone);
                return Verdict.pass("Your own " + (top.isSpell() ? "spell" : "ability") + " resolves");
            }
            boolean yielded = yielded(top);
            // 0.3.3: targeted or hit by everything: stop before (and whatever) the affordability answer says
            String targeted = stopWhenTargeted && couldPay ? targetsMine(top, player) : null;
            if (targeted != null) return Verdict.stop(answered(whose(top) + " targets " + targeted, top, answerTop));
            // 0.3.3 (priority audit #7): "always let X resolve" never waves a wipe through
            // 0.3.3 (ST-7: "always" could not quiet Pestilence's ability): a spell that is a wipe still stops; an ability doesn't
            String mass = stopOnMassEffects && couldPay && !(yielded && !top.isSpell()) ? massReason(top, player) : null;
            if (mass != null) return Verdict.stop(answered(whose(top) + " " + mass, top, answerTop));
            if (yielded) return Verdict.pass("You always let " + top.getHostCard().getName() + " resolve");
            // 0.3.3 (priority audit): your affordable Counterspell (or any spell / ability) can target it
            if (answerTop != null) return Verdict.stop(whose(top) + " is on the stack: your " + answerTop + " can respond to it");
            // 0.3.3 (channel review): "every opponent spell" means every one, whatever the affordability answer says
            if (stopOnEveryOpponentSpell && !ally && top.isSpell() && couldPay) return Verdict.stop(caster.getName() + " put " + topName(top) + " on the stack");
            if (!worthResponding) { noteIfTargeted(top, player); return Verdict.pass("Nothing you can afford right now"); }
            String why = interrupt(game, player, top);
            if (why != null) return Verdict.stop(why);
            // QA3 N7: on YOUR turn an opponent's trigger or spell that neither targets you/your things nor hits everyone
            // (e.g. a suspended Deep-Sea Kraken losing a time counter each time you cast a spell) never stops you.
            // "Every opponent spell" (full control) still stops for real spells, not for their triggers.
            if (myTurn) {
                if (stopOnEveryOpponentSpell && !ally && top.isSpell()) return Verdict.stop(caster.getName() + " put " + topName(top) + " on the stack");
                noteIfTargeted(top, player);
                return Verdict.pass((ally ? "Your ally's " : "An opponent's ") + (top.isSpell() ? "spell" : "trigger") + " on your turn that doesn't involve you");
            }
            if (stopOnEveryOpponentSpell && !ally) return Verdict.stop(caster.getName() + " put " + topName(top) + " on the stack");
            return Verdict.pass("Doesn't involve you");
        }

        // Empty stack
        if (myTurn) {
            // R14 engine: nothing affordable to do -> the default main-phase stops pass (attacks are still asked by
            // declareAttackers; extra steps the player ticked, holds, stack items and real decisions still stop).
            if (otherZone == null && skipIdleMain(phase, idle)) {
                boolean beforeCombat = "MAIN1".equals(phase) && idle.canAttack();
                return Verdict.pass(beforeCombat ? IDLE_BEFORE_COMBAT : IDLE_TURN_PASSED);
            }
            if (myStops.contains(phase)) {
                // 0.3.3 (D221: Team battle asked your main phase again after every spell of your ally): once, until something
                // changes for you (your hand, what you can play, or anyone else's spell or ability)
                String now = ph.getTurn() + "|" + phase + "|" + held.mine();
                if (held.mine() != null && player.getSharedTeam().size() > 1 && now.equals(mainAsked)) {
                    // (channel review: Overrun in hand, and your ally's new creatures never brought the phase back): once more
                    // for anything, then again after each new creature that a play of yours would reach (Dwarven Lightsmith)
                    String look = allyAgain ? held.reached() : held.ally();
                    boolean more = false;
                    if (look != null && allySeen != null) for (String id : look.split(",")) more |= !id.isEmpty() && !allySeen.contains("," + id + ",");
                    if (!more) return Verdict.pass("Your ally acted: nothing changed for you");
                    allySeen = held.ally();
                    allyAgain = true;
                    return Verdict.stop(stepName(phase) + " again: your ally has new creatures");
                }
                mainAsked = now;
                allySeen = held.ally();
                allyAgain = false;
                // 0.3.3 (B97): a land that can only be played now is worth more than the step's name
                if (otherZone != null && otherZone.startsWith("Last chance")) return Verdict.stop(otherZone);
                return Verdict.stop(stepName(phase) + " (" + LogWords.turnOf(player) + ")");   // 0.3.3 (G-15)
            }
            // 0.3.3 (priority audit): your attack was blocked and you hold a response (a pump, a sacrifice...)
            if (worthResponding && "COMBAT_DECLARE_BLOCKERS".equals(phase)) {
                String blocked = attackedReason(game, player, phase);
                if (blocked != null) return Verdict.stop(blocked);
            }
            // 0.3.3 (A57, B24: Kessig Wolf Run, Najeela and a pump for lethal were skipped straight to damage): nobody blocked, and
            // something affordable can still help an attacker
            if (stopWhenAttacked && held.attack() != null && "COMBAT_DECLARE_BLOCKERS".equals(phase)) return Verdict.stop("Your attack isn't blocked: you can still use " + held.attack());
            String strikes = betweenStrikes(game, player, phase);
            if (strikes != null) return Verdict.stop(strikes);
            if (otherZone != null) return Verdict.stop(otherZone);
            return Verdict.pass("Not one of your stops");
        }
        // 0.3.3 (formats audit #9): a step the player ticked for opponents' turns stops even when the affordability answer says
        // nothing can be paid (it can be wrong, as with Heroic Intervention): the player asked for it
        if (theirStops.contains(phase)) return Verdict.stop(stepName(phase) + " (" + ph.getPlayerTurn().getName() + "'s turn)");
        if (!worthResponding) return Verdict.pass("Nothing you can afford right now");
        String attacked = attackedReason(game, player, phase);
        if (attacked != null) return Verdict.stop(attacked);
        String strikes = betweenStrikes(game, player, phase);
        if (strikes != null) return Verdict.stop(strikes);
        if (stopBeforeMyTurn && ph.getPhase() == PhaseType.END_OF_TURN
                && nextOpponentTurnIsMine(game, player)) {
            return Verdict.stop("Last chance before your turn (" + ph.getPlayerTurn().getName() + "'s end step)");
        }
        if (theirStops.contains(phase)) return Verdict.stop(stepName(phase) + " (" + ph.getPlayerTurn().getName() + "'s turn)");
        if (otherZone != null) return Verdict.stop(otherZone);
        return Verdict.pass("Nothing that involves you");
    }

    /** What interrupts "End turn": only being targeted or attacked (what the setting promises). */
    private String mainAsked = null;   // 0.3.3 (D221): turn, phase and what you had when your main phase was last asked
    private String allySeen = null;    // 0.3.3 (D221): your teammates' creatures then
    private boolean allyAgain = false; // 0.3.3 (D221): asked once more for those already

    /** 0.3.3: on your "Always let ... resolve" list. */
    private boolean yielded(SpellAbility top) { return top.getHostCard() != null && yieldTo.contains(top.getHostCard().getName()); }

    /**
     * 0.3.3 (A56, D32, settled): between first-strike and regular damage, when you hold an affordable instant and a creature of
     * yours is still in that combat with regular damage to come. The step exists only when something strikes first.
     */
    private String betweenStrikes(Game game, Player player, String phase) {
        if (!stopWhenAttacked || held.trick() == null || !"COMBAT_FIRST_STRIKE_DAMAGE".equals(phase) || game.getCombat() == null) return null;
        Combat combat = game.getCombat();
        for (Card a : combat.getAttackers()) {
            boolean mine = a.getController() == player, regular = strikesNow(a);
            for (Card b : combat.getBlockers(a)) { mine |= b.getController() == player; regular |= strikesNow(b); }
            if (mine && regular) return "First-strike damage is dealt, regular damage is next: you can still cast " + held.trick();
        }
        return null;
    }

    private static boolean strikesNow(Card c) { return !c.hasFirstStrike() || c.hasDoubleStrike(); }

    private String targetedOrAttacked(Game game, Player player, SpellAbility top) {
        if (top != null && top.getActivatingPlayer() != player && stopWhenTargeted) {
            String t = targetsMine(top, player);
            if (t != null) return whose(top) + " targets " + t;
        }
        if (top == null) return attackedReason(game, player, String.valueOf(game.getPhaseHandler().getPhase()));
        return null;
    }

    // ---- notices: things you should know about even when we don't stop (you're tapped out, End turn is running)
    private final java.util.Set<Integer> noticed = new java.util.HashSet<>();
    private String pendingNotice;

    /** If an opponent's stack item targets you or your things, remember a notice (once per stack item). */
    private void noteIfTargeted(SpellAbility top, Player player) {
        if (top == null || top.getActivatingPlayer() == player) return;
        String t = targetsMine(top, player);
        if (t == null) return;
        int key = System.identityHashCode(top);
        if (!noticed.add(key)) return;
        if (noticed.size() > 500) noticed.clear();
        pendingNotice = whose(top) + " targets " + t;
    }

    /** The notice to show (or null), cleared once read. */
    public synchronized String takeNotice() { String n = pendingNotice; pendingNotice = null; return cap(n); }

    /** Reasons that matter: targeted, mass effect, attacked. */
    private String interrupt(Game game, Player player, SpellAbility top) {
        if (top != null && top.getActivatingPlayer() != player) {
            if (stopWhenTargeted) {
                String t = targetsMine(top, player);
                if (t != null) return whose(top) + " targets " + t;
            }
            String mass = stopOnMassEffects ? massReason(top, player) : null;
            if (mass != null) return whose(top) + " " + mass;
        }
        if (top == null) return attackedReason(game, player, String.valueOf(game.getPhaseHandler().getPhase()));
        return null;
    }

    /**
     * The end step before your turn. 0.3.3 (hunt batch 1 #11: never in Team battle, where the player after the active one is
     * the active player's own teammate): Forge's own answer, which knows shared team turns and extra turns.
     */
    private static boolean nextOpponentTurnIsMine(Game game, Player player) {
        PhaseHandler ph = game.getPhaseHandler();
        Player next = ph.getNextTurn();
        // 0.3.3 (A83: the player before you skips their turn, so no "last chance"): whoever's turn will be skipped is passed over
        java.util.Map<Player, Integer> used = new java.util.HashMap<>();
        boolean skipped = false;
        for (int i = 0; i < 12 && next != null && next.isInGame() && skips(game, next) > used.getOrDefault(next, 0); i++) {
            used.merge(next, 1, Integer::sum);
            skipped = true;
            Player after = game.getNextPlayerAfter(next);
            for (int k = 0; k < 8 && after != null && after != next && after.sharesTeamWith(next); k++) after = game.getNextPlayerAfter(after);
            next = after;
        }
        if (skipped) return next != null && next.sharesTeamWith(player);
        if (next != null && next.isInGame()) return ph.isPlayerNextTurn(player);
        // the player waiting for the turn after an extra turn has just lost: it goes to the next one still in the game
        next = game.getNextPlayerAfter(ph.getPlayerTurn());
        for (int i = 0; i < 8 && next != null && ph.isPlayerTurn(next); i++) next = game.getNextPlayerAfter(next);
        return next != null && next.sharesTeamWith(player);
    }

    /**
     * 0.3.3 (hunt batch 1 #12: your ally's Rancor on its own creature cancelled End turn, and Counterspell stopped you for each
     * creature it cast): another player on your team. Their spells and abilities stop you only when they target you or yours,
     * or are a wipe that reaches you.
     */
    static boolean ally(Player by, Player me) {
        return by != null && me != null && by != me && me.sameTeam(by);
    }

    /**
     * 0.3.3 (hunt batch 2 #21: an attack on a Siege you protect skipped your instants, one on your own Siege stopped you): who
     * is attacked: the player, a planeswalker's controller, a battle's protector (CR 310.8).
     */
    static Player attackedPlayer(GameEntity d) {
        if (d instanceof Player p) return p;
        if (!(d instanceof Card c)) return null;
        return c.isBattle() && c.getProtectingPlayer() != null ? c.getProtectingPlayer() : c.getController();
    }

    /** 0.3.3 (formats audit, Team battle): you, or a teammate who shares your life total and fate. */
    static boolean mineOrTeam(GameEntity d, Player player) {
        Player owner = attackedPlayer(d);
        return owner != null && (owner == player || owner.sharesTeamWith(player));
    }

    /**
     * Being attacked (declare attackers) and, 0.3.3 (priority audit: no window after blocks, so no Fog after seeing the
     * blocks, no trick on a blocker, no ninjutsu), the declare blockers step: you or a teammate are attacked, or your own
     * attack was blocked. "Lethal" when the unblocked damage at you is at least your life.
     */
    private String attackedReason(Game game, Player player, String phase) {
        if (!stopWhenAttacked) return null;
        boolean attackers = "COMBAT_DECLARE_ATTACKERS".equals(phase), blockers = "COMBAT_DECLARE_BLOCKERS".equals(phase);
        if (!attackers && !blockers) return null;
        Combat combat = game.getCombat();
        if (combat == null) return null;
        int n = 0, ally = 0;
        for (GameEntity d : combat.getDefenders()) {
            if (!mineOrTeam(d, player)) continue;
            boolean me = attackedPlayer(d) == player;
            for (Card a : combat.getAttackersOf(d)) if (me) n++; else ally++;
        }
        String who = game.getPhaseHandler().getPlayerTurn().getName();
        if (attackers) {
            if (n > 0) return who + " attacks you with " + n + (n == 1 ? " creature" : " creatures");
            if (ally > 0) return who + " attacks your teammate with " + ally + (ally == 1 ? " creature" : " creatures");
            return null;
        }
        // declare blockers
        if (n > 0 || ally > 0) {
            // 0.3.3 (ST-6b, D211): the block screen's own count: double strike, doublers and prevention, a trampler's excess, poison,
            // commander damage, a teammate who shares your life; Worship and the like are never lethal (see Lethal)
            String lethal;
            try { lethal = Lethal.of(game, combat, player, false).text(player); } catch (RuntimeException e) { lethal = ""; }
            return "Blocks are set" + (!lethal.isEmpty() ? lethal : n > 0 ? " (you are attacked)" : " (your teammate is attacked)");
        }
        if (game.getPhaseHandler().isPlayerTurn(player)) {
            for (GameEntity d : combat.getDefenders()) for (Card a : combat.getAttackersOf(d))
                if (a.getController() == player && combat.isBlocked(a)) return "Your attack is blocked";
        }
        return null;
    }

    /**
     * 0.3.3: an opponent's stack item that targets you or your things, hits everyone or could end the game for you (the
     * reason, said as a stop), or null. Used where the affordability answer must not decide (End turn, Resolve all).
     */
    private String threat(Player player, SpellAbility top) {
        if (top == null || top.getActivatingPlayer() == player) return null;
        String t = stopWhenTargeted ? targetsMine(top, player) : null;
        if (t != null) return whose(top) + " targets " + t;
        String mass = stopOnMassEffects && !(yielded(top) && !top.isSpell()) ? massReason(top, player) : null;   // 0.3.3 (ST-7)
        return mass == null ? null : whose(top) + " " + mass;
    }

    /**
     * 0.3.3 (channel review: Living Death with Tormod's Crypt up said what it does and no longer that the Crypt can answer it):
     * for everything that returns cards from graveyards or targets one there (Reanimate on a creature in YOUR graveyard), your
     * answer is named too: exiling them afterwards is too late.
     */
    private static String answered(String why, SpellAbility top, String answerTop) {
        if (why == null || answerTop == null) return why;
        boolean yard = !returnedWithoutTargets(top).isEmpty();
        for (SpellAbility s = top; s != null && !yard; s = s.getSubAbility())
            if (s.getTargets() != null) for (Card c : s.getTargets().getTargetCards()) yard |= c.isInZone(forge.game.zone.ZoneType.Graveyard);
        return yard ? why + ": your " + answerTop + " can respond to it" : why;
    }

    /** Name of the first thing of yours the stack object (or its sub-abilities) targets, or null. */
    static String targetsMine(SpellAbility sa, Player me) {
        boolean ally = sa != null && ally(sa.getActivatingPlayer(), me);   // 0.3.3 (hunt batch 1 #12): their own side is theirs to target
        for (SpellAbility s = sa; s != null; s = s.getSubAbility()) {
            TargetChoices tc = s.getTargets();
            if (tc == null) continue;
            for (Player p : tc.getTargetPlayers()) { if (p == me) return "you"; if (!ally && p.sharesTeamWith(me)) return "your teammate"; }   // 0.3.3: Team battle
            for (Card c : tc.getTargetCards()) { if (c.getController() == me) return "your " + c.getName(); if (!ally && c.getController() != null && c.getController().sharesTeamWith(me)) return "your teammate's " + c.getName(); }
            for (SpellAbility t : tc.getTargetSpells()) if (t.getActivatingPlayer() == me) return "your " + topName(t);
        }
        return null;
    }

    /** Board-wide verbs (Dec 10: was any "each player"/"each opponent" anywhere on the card, which fired on
     *  "each opponent loses 1 life" triggers and on other abilities of the same card). */
    private static final java.util.regex.Pattern MASS = java.util.regex.Pattern.compile(
            "(destroy|exile|return|sacrifice)s? (all|each)\\b|(all|each) (other )?(creatures?|permanents?|nonland permanents?|artifacts?|enchantments?|planeswalkers?|lands?)\\b.{0,40}(get -|gets -|are destroyed|is destroyed|damage)|deals? \\S+ damage to each (creature|player|opponent)|each (player|opponent) sacrifices|each (player|opponent) discards|all creatures get -|each creature gets -",
            java.util.regex.Pattern.CASE_INSENSITIVE);

    /**
     * 0.3.3: "affects everyone" / "could end the game for you" for an opponent's stack item, or null. By the ability's type
     * first (sturdier than its wording): DestroyAll, DamageAll, SacrificeAll, Balance, ChangeZoneAll from the battlefield
     * (Terminus, Farewell, Evacuation), PumpAll with a minus (Toxic Deluge), Sacrifice by each player; "you win the game"
     * and life loss for you that is at least your life. Charms, Repeat, RepeatEach and Branch keep their effects in extra
     * sub-abilities (Cataclysm, Tragic Arrogance): those are walked too. Then the old wording check.
     */
    static String massReason(SpellAbility sa, Player me) {
        // 0.3.3 (staples audit #8): an opponent's Animate Dead (its trigger returns one card from a graveyard) walked into the
        // Aura's own "when it leaves, sacrifice" SacrificeAll and was announced as "affects everyone"
        if (sa != null && sa.getApi() == forge.game.ability.ApiType.ChangeZone && sa.getParamOrDefault("Origin", "").contains("Graveyard")
                && sa.getParamOrDefault("Destination", "").contains("Battlefield") && !sa.hasParam("ChangeType")) return null;
        boolean ally = sa != null && ally(sa.getActivatingPlayer(), me);   // 0.3.3 (hunt batch 1 #12): only what reaches your own things
        java.util.ArrayDeque<SpellAbility> todo = new java.util.ArrayDeque<>();
        java.util.Set<SpellAbility> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        todo.add(sa);
        boolean reanimate = false;   // 0.3.3: a return from the graveyard is not "affects everyone" (Animate Dead, Replenish)
        int repeats = 1;             // 0.3.3: Torment of Hailfire's "repeat X times"
        boolean eachInTurn = false;  // 0.3.3 (A79): a RepeatEach that comes to you (Pox)
        boolean mayRefuse = false;      // 0.3.3 (A79): a sacrifice here is optional
        boolean randomPlayer = false;   // 0.3.3 (F-1): a player chosen at random, and you may be the one
        String massReturn = null;    // 0.3.3 (channel review: Living Death, Living End)
        boolean missesYou = false;   // 0.3.3 (ST-9): an effect here says what it hits, and nothing of yours is among it
        String statics = weakens(sa, me);
        if (statics != null) return statics;
        while (!todo.isEmpty()) {
            SpellAbility s = todo.poll();
            if (s == null || !seen.add(s) || seen.size() > 60) continue;
            if (s.getSubAbility() != null) todo.add(s.getSubAbility());
            try {
                for (SpellAbility x : s.getAdditionalAbilities().values()) todo.add(x);
                for (java.util.List<? extends SpellAbility> l : s.getAdditionalAbilityLists().values()) todo.addAll(l);
            } catch (RuntimeException e) {
                // older scripts: the chain is enough
            }
            forge.game.ability.ApiType api = s.getApi();
            if (api == null) continue;
            switch (api) {
                case DestroyAll, DamageAll, SacrificeAll, Balance -> { if (canHit(s, me)) return "affects everyone"; missesYou = true; }
                case ChangeZoneAll -> {
                    String from = s.getParamOrDefault("Origin", "");
                    if (from.contains("Battlefield")) { if (canHit(s, me)) return "affects everyone"; missesYou = true; }
                    if (from.contains("Graveyard") && (s.getParamOrDefault("Destination", "").contains("Battlefield") || returnsFromExile(s))) {
                        reanimate = true;
                        // 0.3.3 (A61: Rise of the Dark Realms gave no stop): every graveyard at once, not only its caster's own
                        String type = s.getParamOrDefault("ChangeType", "");
                        if (!ally && s.getActivatingPlayer() != me && !type.contains("You") && !type.contains("Remembered") && !s.usesTargeting() && !s.hasParam("Defined")
                                && !matching(me.getGame().getCardsIn(forge.game.zone.ZoneType.Graveyard), type, s).isEmpty())
                            massReturn = "returns " + (type.startsWith("Creature") ? "creatures" : "cards") + " from all graveyards";
                    }
                }
                case ChangeZone -> {
                    if (s.getParamOrDefault("Origin", "").contains("Graveyard") && s.getParamOrDefault("Destination", "").contains("Battlefield")) reanimate = true;
                }
                // 0.3.3 (priority audit #8): more ways a single spell changes the game for everyone
                case PutCounterAll -> {
                    if (s.getParamOrDefault("CounterType", "").startsWith("M1M1")) { if (canHit(s, me)) return "affects everyone"; missesYou = true; }
                }
                case AddTurn -> { if (!ally && s.getActivatingPlayer() != me) return "gives an extra turn"; }
                case AddPhase -> { if (!ally && s.getActivatingPlayer() != me) return "gives an extra combat or phase"; }
                case GainControl -> {
                    if (s.hasParam("AllValid") && !ally && s.getActivatingPlayer() != me && canHit(s, me)) return "takes control of " + (s.getParam("AllValid").startsWith("Creature") ? "creatures" : "permanents");
                    // 0.3.3 (F-1): one is picked while it resolves, and it can be yours (Seize the Spotlight)
                    if (s.hasParam("Choices") && !ally && s.getActivatingPlayer() != me && !matching(me.getCardsIn(forge.game.zone.ZoneType.Battlefield), s.getParam("Choices"), s).isEmpty())
                        return "may take one of your " + (s.getParam("Choices").startsWith("Creature") ? "creatures" : "permanents");
                }
                // 0.3.3 (F-1: Trap the Trespassers, Truth or Consequences and Seize the Spotlight gave no stop): a vote about
                // permanents, yours among them; big or unknown damage to a player picked at random
                case Vote -> {
                    String about = s.getParamOrDefault("VoteCard", "");
                    if (!about.isEmpty() && s.getParamOrDefault("Zone", "Battlefield").contains("Battlefield")
                            && !matching(me.getCardsIn(forge.game.zone.ZoneType.Battlefield), about, s).isEmpty()) return "starts a vote about your permanents";
                }
                case ChoosePlayer -> randomPlayer |= s.hasParam("Random") && (eachPlayer(s.getParamOrDefault("Choices", "Player"), ally) || definedIsMe(s, s.getParamOrDefault("Choices", "Player"), me, false));
                case DealDamage -> {
                    if (randomPlayer && s.getParamOrDefault("Defined", "").matches("ChosenPlayer|Player\\.Chosen")) {
                        int n = 0;
                        try { n = forge.game.ability.AbilityUtils.calculateAmount(s.getHostCard(), s.getParamOrDefault("NumDmg", "0"), s); } catch (RuntimeException e) { /* not known yet */ }
                        if (n <= 0 ? sa.isSpell() : n >= 3 && 2L * n >= me.getLife()) return "may deal " + (n > 0 ? n + " " : "") + "damage to you";
                    }
                }
                // 0.3.3 (A74: Scrambleverse gave no stop): permanents of yours get new controllers
                case GainControlVariant -> { if (canHit(s, me)) return "changes who controls " + (s.getParamOrDefault("AllValid", "").startsWith("Creature") ? "creatures" : "permanents"); }
                case Repeat -> {
                    try { repeats = Math.max(repeats, forge.game.ability.AbilityUtils.calculateAmount(s.getHostCard(), s.getParamOrDefault("MaxRepeat", "1"), s)); }
                    catch (RuntimeException e) { /* unknown: once */ }
                }
                case PumpAll -> {
                    if (s.getParamOrDefault("NumAtt", "").startsWith("-") || s.getParamOrDefault("NumDef", "").startsWith("-")) {
                        if (canHit(s, me)) return "affects everyone";
                        missesYou = true;
                    }
                    // 0.3.3 (A60: Triumph of the Hordes, +1/+1 and infect, gave no stop): infect or double strike for a whole team
                    String kw = s.getParamOrDefault("KW", "");
                    if (!ally && s.getActivatingPlayer() != null && s.getActivatingPlayer() != me && (kw.contains("Infect") || kw.contains("Double Strike"))
                            && !matching(s.getActivatingPlayer().getCreaturesInPlay(), s.getParamOrDefault("ValidCards", ""), s).isEmpty())
                        return "gives their whole team " + (kw.contains("Infect") ? "infect" : "double strike");
                    // 0.3.3 (priority audit #8): an opponent's big team pump (Craterhoof Behemoth, Overrun): +2 or more for each
                    if (!ally && s.getActivatingPlayer() != me && s.getParamOrDefault("NumAtt", "").startsWith("+")) {
                        try {
                            int n = forge.game.ability.AbilityUtils.calculateAmount(s.getHostCard(), s.getParam("NumAtt").substring(1), s);
                            if (n >= 2) return "pumps their whole team (+" + n + ")";
                        } catch (RuntimeException e) { /* unknown */ }
                    }
                }
                case RepeatEach -> eachInTurn |= s.hasParam("RepeatPlayers") && (eachPlayer(s.getParam("RepeatPlayers"), ally) || definedIsMe(s, s.getParam("RepeatPlayers"), me, false));
                case Sacrifice -> {
                    // 0.3.3 (A79: Braids, Arisen Nightmare "makes you sacrifice" at each of her controller's end steps): one you
                    // may refuse, and are asked about anyway, isn't a stop; what refusing costs you is looked at below
                    if ("True".equals(s.getParam("Optional"))) { missesYou = mayRefuse = true; break; }
                    String who = s.getParamOrDefault("Defined", "");
                    if (eachPlayer(who, ally)) { if (sacrifices(s, me) != null) return "affects everyone"; missesYou = true; }
                    else if (definedIsMe(s, who, me, eachInTurn)) { String what = sacrifices(s, me); if (what != null) return what; }
                }
                case WinsGame -> { if (!ally && s.getActivatingPlayer() != me) return "could win the game"; }   // 0.3.3: "could" (Approach, Thassa's Oracle)
                case LoseLife -> {
                    if (eachPlayer(s.getParamOrDefault("Defined", ""), ally) || (repeats > 1 && !ally && s.getActivatingPlayer() != me)
                            || definedIsMe(s, s.getParamOrDefault("Defined", ""), me, eachInTurn)) {
                        try {
                            int n = repeats * forge.game.ability.AbilityUtils.calculateAmount(s.getHostCard(), s.getParamOrDefault("LifeAmount", "0"), s);
                            if (n >= me.getLife() && me.canLoseLife()) return "could end the game for you (lose " + n + " life)";
                            // 0.3.3 (A62, settled: Exsanguinate from 20 to 3 gave no stop): half your life or more; a drain of 1 or 2 never
                            if (!mayRefuse && n >= 3 && 2L * n >= me.getLife() && me.canLoseLife()) return "makes you lose " + n + " of your " + me.getLife() + " life";
                        } catch (RuntimeException e) {
                            // unknown amount: not a stop by itself
                        }
                    }
                }
                default -> { }
            }
        }
        if (massReturn != null) return massReturn;
        return !reanimate && !missesYou && isMassEffect(sa, me, ally) ? "affects everyone" : null;
    }

    /**
     * 0.3.3 (table audit: Braids' "TriggeredPlayer" sacrifices stopped the player on the opponent's own upkeep): "each
     * player" / "each opponent" only, not one defined player (TriggeredPlayer, Remembered, Targeted...)
     */
    static boolean eachPlayer(String defined) {
        return defined.equals("Player") || defined.equals("Opponent") || defined.equals("Player.Opponent") || defined.equals("Player.nonYou")
                || defined.equals("Player.OpponentOf You") || defined.equals("OppNonTeammate")
                || defined.equals("Player.Other");   // 0.3.3 (ST-10: Grave Pact, Savra, Syphon Flesh, "each other player", gave no stop)
    }

    /**
     * 0.3.3 (A79: an Eldrazi's annihilator aimed at you resolved with no stop): the exact "each player" list above dropped every
     * effect on ONE player, also when that player is you: annihilator (TriggeredDefendingPlayer), Nefarox, Lucille, a drain of
     * the defending player, Tectonic Hellion, Pox (each player in turn). Forge says who the script means; Braids on the
     * opponent's own upkeep means them, so it stays quiet. Not yet known (chosen or remembered later): no.
     */
    private static boolean definedIsMe(SpellAbility s, String defined, Player me, boolean eachInTurn) {
        if (defined.isEmpty() || defined.equals("You") || defined.equals("Self")) return false;
        if (eachInTurn && (defined.equals("Remembered") || defined.equals("Player.IsRemembered"))) return true;
        try {
            return forge.game.ability.AbilityUtils.getDefinedPlayers(s.getHostCard(), defined, s).contains(me);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** "makes you sacrifice 2 permanents" for a Sacrifice that is yours to do, or null when you have nothing it could take. */
    private static String sacrifices(SpellAbility s, Player me) {
        String valid = s.getParamOrDefault("SacValid", "Self"), what = "";
        if (valid.equals("Self")) return null;   // its own card
        String type = valid.split("[.+,]")[0].toLowerCase(java.util.Locale.ROOT);
        if (type.matches("permanent|creature|artifact|enchantment|land|planeswalker") && !valid.contains(",")) what = type;
        try {
            if (forge.game.card.CardLists.getValidCards(me.getCardsIn(forge.game.zone.ZoneType.Battlefield), valid.split(","), s.getActivatingPlayer(), s.getHostCard(), s).isEmpty()
                    && !valid.contains("Remembered") && !valid.contains("Chosen")) return null;
            int n = forge.game.ability.AbilityUtils.calculateAmount(s.getHostCard(), s.getParamOrDefault("Amount", "1"), s);
            if (n > 0 && !what.isEmpty()) return "makes you sacrifice " + (n == 1 ? (what.matches("[aeiou].*") ? "an " : "a ") + what : n + " " + what + "s");
        } catch (RuntimeException e) {
            // the amount or the filter isn't known yet
        }
        return "makes you sacrifice";
    }

    /** As above; for your ally's effect "each opponent" isn't you (0.3.3, hunt batch 1 #12). */
    private static boolean eachPlayer(String defined, boolean ally) {
        return ally ? defined.equals("Player") || defined.equals("Player.nonYou") || defined.equals("Player.Other") : eachPlayer(defined);
    }

    /**
     * Does a board-wide effect reach you or anything of yours? 0.3.3 (ST-9, A80: Ghostway, Yukora and Hellion Eruption, which hit
     * their caster's own side, and a Maelstrom Pulse on another player's card "affect everyone"): Forge's own filter over your
     * permanents, for every caster (it was only used for your ally's effects). What isn't known yet (a card or type chosen, or
     * remembered, while it resolves) is left out of the filter, so on doubt it still stops you.
     */
    private static boolean canHit(SpellAbility s, Player me) {
        String valid = s.getParamOrDefault("ValidCards", s.getParamOrDefault("ChangeType", s.getParamOrDefault("AllValid", s.getParamOrDefault("Valid", ""))));
        try {
            boolean players = s.hasParam("ValidPlayers");
            if (players && (eachPlayer(s.getParam("ValidPlayers"), ally(s.getActivatingPlayer(), me)) || definedIsMe(s, s.getParam("ValidPlayers"), me, false))) return true;
            if (valid.isEmpty()) return !players;
            // aimed at one player's side ("destroy all creatures target player controls"): you would be told "targets you"
            if (s.usesTargeting() && s.getTargets() != null && s.getTargets().getTargetPlayers().iterator().hasNext()) {
                boolean atMe = false;
                for (Player p : s.getTargets().getTargetPlayers()) atMe |= p == me;
                if (!atMe) return false;
            }
            if (s.hasParam("Controller") && !forge.game.ability.AbilityUtils.getDefinedPlayers(s.getHostCard(), s.getParam("Controller"), s).contains(me)) return false;
            return !matching(me.getCardsIn(forge.game.zone.ZoneType.Battlefield), valid, s).isEmpty();
        } catch (RuntimeException e) {
            return true;   // can't tell: a stop, as before
        }
    }

    private static final java.util.regex.Pattern LATER = java.util.regex.Pattern.compile("(?i)chosen|remember|imprint|namedcard|replaced|choosing");
    private static final java.util.regex.Pattern COMPARED = java.util.regex.Pattern.compile("(?:LE|LT|GE|GT|EQ|NE)([A-Z]\\w*)$");

    /** The cards a script's filter means, without the parts only known while it resolves (then more cards match, never fewer). */
    private static forge.game.card.CardCollectionView matching(forge.game.card.CardCollectionView from, String valid, SpellAbility s) {
        if (valid.isEmpty()) return from;
        forge.game.card.CardCollection out = new forge.game.card.CardCollection();
        for (String one : valid.split(",")) {
            int dot = one.indexOf('.');
            String type = dot < 0 ? one : one.substring(0, dot);
            if (LATER.matcher(type).find()) return from;   // "Remembered": nobody knows yet
            StringBuilder known = new StringBuilder();
            if (dot > 0) for (String q : one.substring(dot + 1).split("\\+")) {
                if (LATER.matcher(q).find()) continue;
                java.util.regex.Matcher m = COMPARED.matcher(q);
                if (m.find()) {
                    String x = s.getSVar(m.group(1)).isEmpty() ? s.getHostCard().getSVar(m.group(1)) : s.getSVar(m.group(1));
                    if (!x.startsWith("Count$") || LATER.matcher(x).find()) continue;
                }
                known.append(known.length() == 0 ? "." : "+").append(q);
            }
            out.addAll(forge.game.ability.AbilityUtils.filterListByType(from, type + known, s));
        }
        return out;
    }

    /**
     * 0.3.3 (channel review: with no creatures of your own Living Death and Living End gave no stop): graveyard cards exiled
     * and remembered, and a later part puts them onto the battlefield.
     */
    private static boolean returnsFromExile(SpellAbility s) {
        if (!s.hasParam("RememberChanged") || !s.getParamOrDefault("Destination", "").contains("Exile")) return false;
        for (SpellAbility r = s.getSubAbility(); r != null; r = r.getSubAbility())
            if ((r.getApi() == forge.game.ability.ApiType.ChangeZone || r.getApi() == forge.game.ability.ApiType.ChangeZoneAll)
                    && r.getParamOrDefault("Origin", "").contains("Exile") && r.getParamOrDefault("Destination", "").contains("Battlefield")) return true;
        return false;
    }

    /** 0.3.3 (A65): the graveyard cards an item brings back without targeting them (Rise of the Dark Realms, Replenish). */
    static java.util.List<Card> returnedWithoutTargets(SpellAbility top) {
        java.util.List<Card> out = new java.util.ArrayList<>();
        for (SpellAbility s = top; s != null; s = s.getSubAbility()) {
            if (s.getApi() != forge.game.ability.ApiType.ChangeZoneAll || !s.getParamOrDefault("Origin", "").contains("Graveyard")
                    || !(s.getParamOrDefault("Destination", "").contains("Battlefield") || returnsFromExile(s)) || s.getActivatingPlayer() == null) continue;
            for (Card c : matching(s.getActivatingPlayer().getGame().getCardsIn(forge.game.zone.ZoneType.Graveyard), s.getParamOrDefault("ChangeType", ""), s)) out.add(c);
        }
        return out;
    }

    /**
     * 0.3.3 (A75: Elesh Norn, Grand Cenobite killed a board with no stop): an opponent's permanent spell whose own static gives
     * your creatures -N/-N once it is on the battlefield.
     */
    private static String weakens(SpellAbility sa, Player me) {
        try {
            Card h = sa == null || !sa.isSpell() ? null : sa.getHostCard();
            if (h == null || !h.isPermanent() || h.isFaceDown() || sa.getActivatingPlayer() == null || sa.getActivatingPlayer() == me) return null;
            for (forge.game.staticability.StaticAbility st : h.getStaticAbilities()) {
                if (!st.checkMode(forge.game.staticability.StaticAbilityMode.Continuous) || !st.hasParam("Affected")) continue;
                if (!st.getParamOrDefault("AddPower", "").startsWith("-") && !st.getParamOrDefault("AddToughness", "").startsWith("-")) continue;
                for (Card c : me.getCreaturesInPlay()) if (c.isValid(st.getParam("Affected").split(","), sa.getActivatingPlayer(), h, st)) return "makes your creatures smaller";
            }
        } catch (RuntimeException e) {
            // no such static we can read
        }
        return null;
    }

    /** 0.3.3 (A83): how many of this player's coming turns are skipped (Meditate, Eater of Days); a "may skip" isn't sure. */
    private static int skips(Game game, Player p) {
        int n = 0;
        try {
            for (Player t : p.getSharedTeam()) {
                java.util.Map<forge.game.ability.AbilityKey, Object> params = forge.game.ability.AbilityKey.mapFromAffected(t);
                params.put(forge.game.ability.AbilityKey.ExtraTurn, false);
                for (forge.game.replacement.ReplacementLayer l : forge.game.replacement.ReplacementLayer.values())
                    for (forge.game.replacement.ReplacementEffect re : game.getReplacementHandler().getReplacementList(forge.game.replacement.ReplacementType.BeginTurn, params, l))
                        if (!re.hasParam("Optional")) n++;
            }
        } catch (RuntimeException e) {
            // as if none
        }
        return n;
    }

    /** Heuristic: THIS stack item hits everyone's board (wipes, "each player sacrifices", "damage to each creature"). */
    private static boolean isMassEffect(SpellAbility sa, Player me, boolean ally) {
        StringBuilder t = new StringBuilder(sa.getStackDescription() == null ? "" : sa.getStackDescription());
        for (SpellAbility s = sa; s != null; s = s.getSubAbility()) t.append(' ').append(s.getDescription());
        String text = t.toString();
        java.util.regex.Matcher m = MASS.matcher(text);
        boolean found = false;
        while (!found && m.find()) {
            // 0.3.3 (hunt batch 1 #12): from your ally, "each opponent" and "you control" are not you
            String near = text.substring(m.start(), Math.min(text.length(), m.end() + 40)).toLowerCase();
            found = !ally || !(near.contains("opponent") || (near.contains("you control") && !near.contains("don't control")));
            // 0.3.3 (F-6: "Custodi Squire affects everyone" when it returns cards from its owner's graveyard): cards coming back
            // to their caster's own hand, or out of their own graveyard, are nobody else's
            int dot = text.indexOf('.', m.start());
            String sentence = text.substring(m.start(), dot < 0 ? text.length() : dot).toLowerCase();
            if (sentence.startsWith("return") && (sentence.contains("to your hand") || sentence.contains("from your graveyard"))) found = false;
        }
        if (!found) return false;
        String low = text.toLowerCase();
        // 0.3.3 (staples audit #8): Demonic Consultation exiles from its caster's own library, not "everyone"
        if (low.contains("of your library") && !low.contains("battlefield") && !low.contains("each player") && !low.contains("each opponent")) return false;
        // only if you have something it can hit
        if (low.contains("creature") && !low.contains("player") && me.getCreaturesInPlay().isEmpty()) return false;
        return true;
    }

    private static String topName(SpellAbility sa) {
        return sa.getHostCard() == null ? "ability" : sa.getHostCard().getName() + (sa.isSpell() ? "" : " ability");
    }

    /**
     * R19 finish: whose stack item, read naturally: "Corvina's Lightning Bolt"; an ability, or a name that starts with
     * "The", names the card first: "The Eldest Reborn (Corvina's) affects everyone" (was "Corvina's The Eldest Reborn
     * ability affects everyone").
     */
    private static String whose(SpellAbility sa) {
        String who = sa.getActivatingPlayer() == null ? "" : sa.getActivatingPlayer().getName();
        if (sa.getHostCard() == null) return who.isEmpty() ? "An ability" : who + "'s ability";
        String name = sa.getHostCard().getName();
        if (who.isEmpty()) return topName(sa);
        return sa.isSpell() && !name.startsWith("The ") ? who + "'s " + name : name + " (" + who + "'s)";
    }

    static String stepName(String phase) {
        return switch (phase) {
            case "MAIN1" -> "Main phase 1";
            case "MAIN2" -> "Main phase 2";
            case "UPKEEP" -> "Upkeep";
            case "DRAW" -> "Draw step";
            case "COMBAT_BEGIN" -> "Beginning of combat";
            case "COMBAT_DECLARE_ATTACKERS" -> "Declare attackers";
            case "COMBAT_DECLARE_BLOCKERS" -> "Declare blockers";
            case "COMBAT_DAMAGE", "COMBAT_FIRST_STRIKE_DAMAGE" -> "Combat damage";
            case "COMBAT_END" -> "End of combat";
            case "END_OF_TURN" -> "End step";
            default -> phase;
        };
    }
}
