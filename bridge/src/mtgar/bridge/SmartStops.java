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
    private boolean hold = false;                     // hold priority (one stop, then it clears)
    private boolean resolveAll = false;               // pass until the stack is empty (one-shot)
    private Set<String> yieldTo = new HashSet<>();    // card names whose spells/abilities always resolve without a stop
                                                      // (unless they target you)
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
    public synchronized void rearmHold() { hold = true; }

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
        if (s.has("hold")) hold = s.get("hold").getAsBoolean();
        if (s.has("resolveAll")) {
            resolveAll = s.get("resolveAll").getAsBoolean();
            resolveAllKey = resolveAll && repeatCount >= 2 ? repeatKey : null;   // 0.3.3 (combos audit #6): pressed at a repeating trigger
            resolveAllItems = null;   // 0.3.3 (hunt batch 2 #22): what is on the stack now (without a game: at the next look)
            if (resolveAll && game != null) resolveAllCovers(game);
        }
        if (s.has("yieldTo")) yieldTo = strings(s.get("yieldTo"));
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
        if (first) { resolveAllItems = new HashSet<>(); resolveAllNew.clear(); }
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
        if (!hasActions) { noteIfTargeted(top, player); return Verdict.pass("Nothing you can do"); }

        // "End turn": runs until your next turn begins
        if (endTurnUntil >= 0) {
            if (myTurn && ph.getTurn() != endTurnUntil) endTurnUntil = -1;   // your new turn: it's over
            else {
                if (endTurnInterrupts) {
                    String why = couldPay ? threat(player, top) : null;   // 0.3.3: affordable or not (see the class comment)
                    if (why == null && worthResponding) why = targetedOrAttacked(game, player, top);
                    // 0.3.3 (priority audit #6): "every opponent spell", your answer to the top item, and the steps you ticked
                    // for opponents' turns interrupt End turn too
                    if (why == null && top != null && top.getActivatingPlayer() != player && !ally(top.getActivatingPlayer(), player) && couldPay) {
                        if (stopOnEveryOpponentSpell && top.isSpell()) why = top.getActivatingPlayer().getName() + " put " + topName(top) + " on the stack";
                        else if (answerTop != null) why = whose(top) + " is on the stack: your " + answerTop + " can respond to it";
                    }
                    // (0.3.3, channel review: couldPay, not the affordability answer the normal path no longer trusts here)
                    if (why == null && top == null && !myTurn && couldPay && theirStops.contains(phase))
                        why = stepName(phase) + " (" + ph.getPlayerTurn().getName() + "'s turn)";
                    if (why != null) { endTurnUntil = -1; return Verdict.stop(why + " (End turn was cancelled)"); }
                }
                noteIfTargeted(top, player);
                return Verdict.pass("End turn");
            }
        }

        if (hold) {
            hold = false;
            return Verdict.stop("You're holding priority");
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
                String why = couldPay ? threat(player, top) : null;   // 0.3.3: affordable or not (see the class comment)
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
            boolean yielded = top.getHostCard() != null && yieldTo.contains(top.getHostCard().getName());
            // 0.3.3: targeted or hit by everything: stop before (and whatever) the affordability answer says
            String targeted = stopWhenTargeted && couldPay ? targetsMine(top, player) : null;
            if (targeted != null) return Verdict.stop(whose(top) + " targets " + targeted);
            // 0.3.3 (priority audit #7): "always let X resolve" never waves a wipe through
            String mass = stopOnMassEffects && couldPay ? massReason(top, player) : null;
            if (mass != null) return Verdict.stop(whose(top) + " " + mass);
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
            if (myStops.contains(phase)) return Verdict.stop(stepName(phase) + " (your turn)");
            // 0.3.3 (priority audit): your attack was blocked and you hold a response (a pump, a sacrifice...)
            if (worthResponding && "COMBAT_DECLARE_BLOCKERS".equals(phase)) {
                String blocked = attackedReason(game, player, phase);
                if (blocked != null) return Verdict.stop(blocked);
            }
            if (otherZone != null) return Verdict.stop(otherZone);
            return Verdict.pass("Not one of your stops");
        }
        // 0.3.3 (formats audit #9): a step the player ticked for opponents' turns stops even when the affordability answer says
        // nothing can be paid (it can be wrong, as with Heroic Intervention): the player asked for it
        if (theirStops.contains(phase)) return Verdict.stop(stepName(phase) + " (" + ph.getPlayerTurn().getName() + "'s turn)");
        if (!worthResponding) return Verdict.pass("Nothing you can afford right now");
        String attacked = attackedReason(game, player, phase);
        if (attacked != null) return Verdict.stop(attacked);
        if (stopBeforeMyTurn && ph.getPhase() == PhaseType.END_OF_TURN
                && nextOpponentTurnIsMine(game, player)) {
            return Verdict.stop("Last chance before your turn (" + ph.getPlayerTurn().getName() + "'s end step)");
        }
        if (theirStops.contains(phase)) return Verdict.stop(stepName(phase) + " (" + ph.getPlayerTurn().getName() + "'s turn)");
        if (otherZone != null) return Verdict.stop(otherZone);
        return Verdict.pass("Nothing that involves you");
    }

    /** What interrupts "End turn": only being targeted or attacked (what the setting promises). */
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
        int n = 0, ally = 0, unblockedAtMe = 0;
        CombatDamage damage = blockers ? new CombatDamage(game) : null;
        for (GameEntity d : combat.getDefenders()) {
            if (!mineOrTeam(d, player)) continue;
            boolean me = attackedPlayer(d) == player;
            for (Card a : combat.getAttackersOf(d)) {
                if (me) n++; else ally++;
                // 0.3.3 (table audit): a double striker deals its damage twice
                // 0.3.3 (hunt batch 2 #15: Gratuitous Violence, 10 life, Craw Wurm: "you are attacked", then 12): doubled,
                // prevented... as Forge will deal it; infect gives poison, not life loss
                if (blockers && d == player && !combat.isBlocked(a) && !a.isInfectDamage(player))
                    unblockedAtMe += damage.hit(a, player, a.getNetCombatDamage()).sure() * (a.hasDoubleStrike() ? 2 : 1);
            }
        }
        String who = game.getPhaseHandler().getPlayerTurn().getName();
        if (attackers) {
            if (n > 0) return who + " attacks you with " + n + (n == 1 ? " creature" : " creatures");
            if (ally > 0) return who + " attacks your teammate with " + ally + (ally == 1 ? " creature" : " creatures");
            return null;
        }
        // declare blockers
        if (n > 0 || ally > 0) {
            boolean lethal = unblockedAtMe > 0 && unblockedAtMe >= player.getLife() && player.canLoseLife();
            return "Blocks are set" + (lethal ? ": " + unblockedAtMe + " unblocked damage at you is lethal" : n > 0 ? " (you are attacked)" : " (your teammate is attacked)");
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
        String mass = stopOnMassEffects ? massReason(top, player) : null;
        return mass == null ? null : whose(top) + " " + mass;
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
                case DestroyAll, DamageAll, SacrificeAll, Balance -> { if (canHit(s, me, ally)) return "affects everyone"; }
                case ChangeZoneAll -> {
                    String from = s.getParamOrDefault("Origin", "");
                    if (from.contains("Battlefield") && canHit(s, me, ally)) return "affects everyone";
                    if (from.contains("Graveyard") && s.getParamOrDefault("Destination", "").contains("Battlefield")) reanimate = true;
                }
                case ChangeZone -> {
                    if (s.getParamOrDefault("Origin", "").contains("Graveyard") && s.getParamOrDefault("Destination", "").contains("Battlefield")) reanimate = true;
                }
                // 0.3.3 (priority audit #8): more ways a single spell changes the game for everyone
                case PutCounterAll -> {
                    if (s.getParamOrDefault("CounterType", "").startsWith("M1M1") && canHit(s, me, ally)) return "affects everyone";
                }
                case AddTurn -> { if (!ally && s.getActivatingPlayer() != me) return "gives an extra turn"; }
                case AddPhase -> { if (!ally && s.getActivatingPlayer() != me) return "gives an extra combat or phase"; }
                case GainControl -> {
                    if (s.hasParam("AllValid") && !ally && s.getActivatingPlayer() != me) return "takes control of " + (s.getParam("AllValid").startsWith("Creature") ? "creatures" : "permanents");
                }
                case Repeat -> {
                    try { repeats = Math.max(repeats, forge.game.ability.AbilityUtils.calculateAmount(s.getHostCard(), s.getParamOrDefault("MaxRepeat", "1"), s)); }
                    catch (RuntimeException e) { /* unknown: once */ }
                }
                case PumpAll -> {
                    if ((s.getParamOrDefault("NumAtt", "").startsWith("-") || s.getParamOrDefault("NumDef", "").startsWith("-")) && canHit(s, me, ally))
                        return "affects everyone";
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
                    String who = s.getParamOrDefault("Defined", "");
                    if (eachPlayer(who, ally)) return "affects everyone";
                    if (definedIsMe(s, who, me, eachInTurn)) { String what = sacrifices(s, me); if (what != null) return what; }
                }
                case WinsGame -> { if (!ally && s.getActivatingPlayer() != me) return "could win the game"; }   // 0.3.3: "could" (Approach, Thassa's Oracle)
                case LoseLife -> {
                    if (eachPlayer(s.getParamOrDefault("Defined", ""), ally) || (repeats > 1 && !ally && s.getActivatingPlayer() != me)
                            || definedIsMe(s, s.getParamOrDefault("Defined", ""), me, eachInTurn)) {
                        try {
                            int n = repeats * forge.game.ability.AbilityUtils.calculateAmount(s.getHostCard(), s.getParamOrDefault("LifeAmount", "0"), s);
                            if (n >= me.getLife() && me.canLoseLife()) return "could end the game for you (lose " + n + " life)";
                        } catch (RuntimeException e) {
                            // unknown amount: not a stop by itself
                        }
                    }
                }
                default -> { }
            }
        }
        return !reanimate && isMassEffect(sa, me, ally) ? "affects everyone" : null;
    }

    /**
     * 0.3.3 (table audit: Braids' "TriggeredPlayer" sacrifices stopped the player on the opponent's own upkeep): "each
     * player" / "each opponent" only, not one defined player (TriggeredPlayer, Remembered, Targeted...)
     */
    static boolean eachPlayer(String defined) {
        return defined.equals("Player") || defined.equals("Opponent") || defined.equals("Player.Opponent") || defined.equals("Player.nonYou")
                || defined.equals("Player.OpponentOf You") || defined.equals("OppNonTeammate");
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

    /** A board-wide effect limited to creatures (ValidCards / ChangeType / Valid) only matters if you have creatures. */
    private static boolean canHit(SpellAbility s, Player me, boolean ally) {
        String valid = s.getParamOrDefault("ValidCards", s.getParamOrDefault("ChangeType", s.getParamOrDefault("Valid", "")));
        if (valid.startsWith("Creature") && !valid.contains(",") && me.getCreaturesInPlay().isEmpty()) return false;
        // 0.3.3 (hunt batch 1 #12): your ally's wipe of "permanents your opponents control" isn't one for you
        if (ally && !(valid.isEmpty() && !s.hasParam("ValidPlayers"))) {
            try {
                Player by = s.getActivatingPlayer();
                if (by == null) return true;
                if (s.hasParam("ValidPlayers") && me.isValid(s.getParam("ValidPlayers").split(","), by, s.getHostCard(), s)) return true;
                for (Card c : me.getCardsIn(forge.game.zone.ZoneType.Battlefield)) if (!valid.isEmpty() && c.isValid(valid.split(","), by, s.getHostCard(), s)) return true;
                return false;
            } catch (RuntimeException e) {
                return true;   // can't tell: a stop, as before
            }
        }
        return true;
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
