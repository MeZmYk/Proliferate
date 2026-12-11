// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.PrintWriter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.google.common.collect.Multimap;
import com.google.common.eventbus.Subscribe;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import forge.LobbyPlayer;
import forge.ai.ComputerUtilAbility;
import forge.ai.ComputerUtilMana;
import forge.ai.PlayerControllerAi;
import forge.game.Game;
import forge.game.GameEndReason;
import forge.game.card.Card;
import forge.game.card.CardView;
import forge.game.combat.Combat;
import forge.game.combat.CombatUtil;
import forge.game.event.GameEventBlockersDeclared;
import forge.game.event.GameEventCombatEnded;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Plays one seat from a list of scripted JSON moves. Every decision we don't handle
 * (mulligans, blocks, targets, mana payment, ...) falls through to Forge's AI, because we extend it.
 *
 * Moves (one JSON object each):
 *   {"action":"playLand","card":"Forest"}
 *   {"action":"cast","card":"Llanowar Elves"}
 *   {"action":"attack","attackers":["Llanowar Elves"]}
 *   {"action":"pass"}        = "I'm done for this turn" (no more actions, no attack)
 *
 * When playLand / cast / pass are used: only while it's OUR main phase and the stack is empty.
 * When attack is used: in our next declare-attackers step.
 * When the script runs out: we always pass and never attack (simplest; the AI does not take over).
 * Rules legality is always Forge's: we only pick among the abilities Forge says are playable,
 * and only attackers that CombatUtil.canAttack() allows. Anything else -> a JSON "error" line.
 */
public class ScriptedController extends PlayerControllerAi {

    private final Deque<JsonObject> moves;
    private final PrintWriter out;

    private int passedOnTurn = -1;          // turn on which we said "pass"
    private int attackAskedOnTurn = -1;     // turn on which Forge asked us for attackers
    private JsonObject waitingToReport;     // a move we made; reported once the stack is empty again
    private PendingAttack pendingAttack;    // an attack we declared; reported when combat ends
    private boolean finished;

    /** What we remember about an attack so we can report its effect when combat ends. */
    private record PendingAttack(Player defender, int lifeBefore, Map<Integer, String> creaturesBefore,
                                 List<String> attackers, List<String> blockers) {}

    public ScriptedController(Game game, Player player, LobbyPlayer lobbyPlayer,
                              List<JsonObject> script, PrintWriter out) {
        super(game, player, lobbyPlayer);
        this.moves = new ArrayDeque<>(script);
        this.out = out;
    }

    // ------------------------------------------------------------------ priority

    /** Forge asks: "you have priority, what do you play?" Returning null means "pass priority". */
    @Override
    public List<SpellAbility> chooseSpellAbilityToPlay() {
        Game game = getGame();
        int turn = game.getPhaseHandler().getTurn();
        boolean stackEmpty = game.getStack().isEmpty();

        if (waitingToReport != null && stackEmpty) {   // our last spell resolved (or land landed)
            emit(moveResult(waitingToReport, true, null));
            waitingToReport = null;
        }
        if (moves.isEmpty() && waitingToReport == null && pendingAttack == null) {
            endDemo("script finished");
            return null;
        }

        PhaseType phase = game.getPhaseHandler().getPhase();
        boolean ourMainPhase = game.getPhaseHandler().isPlayerTurn(player) && phase.isMain() && stackEmpty;
        if (!ourMainPhase || passedOnTurn == turn) {
            return null;
        }

        while (!moves.isEmpty()) {
            JsonObject move = moves.peek();
            String action = text(move, "action");
            if ("attack".equals(action)) {
                return null;                       // pass until the declare-attackers step
            }
            moves.poll();
            if ("pass".equals(action)) {
                passedOnTurn = turn;
                emit(moveResult(move, true, null));
                return null;
            }
            if ("playLand".equals(action) || "cast".equals(action)) {
                SpellAbility sa = findLegal(action, text(move, "card"));
                if (sa != null) {
                    waitingToReport = move;
                    return List.of(sa);            // Forge plays it (the AI part pays the mana)
                }
                emit(moveResult(move, false, "not a legal move right now"));
                continue;                          // try the next scripted move
            }
            emit(moveResult(move, false, "unknown action"));
        }
        return null;
    }

    /** Find a playable land / spell with this name in our hand, using only Forge's own legality checks. */
    private SpellAbility findLegal(String action, String cardName) {
        for (Card card : player.getCardsIn(ZoneType.Hand)) {
            if (!card.getName().equalsIgnoreCase(String.valueOf(cardName))) {
                continue;
            }
            for (SpellAbility sa : legalAbilities(card)) {
                if ("playLand".equals(action) ? sa.isLandAbility() : sa.isSpell()) {
                    return sa;
                }
            }
        }
        return null;
    }

    /**
     * Abilities of a card that Forge says we can play right now and can afford.
     * Same check Forge's own forge.ai.AvailableActions uses to highlight playable cards.
     */
    private List<SpellAbility> legalAbilities(Card card) {
        List<SpellAbility> result = new ArrayList<>();
        for (SpellAbility sa : card.getAllPossibleAbilities(player, true)) {  // true = drop unplayable
            boolean affordable = sa.getPayCosts() == null || !sa.getPayCosts().hasManaCost()
                    || ComputerUtilMana.canPayManaCost(sa, player, 0, false);
            if (!sa.isManaAbility() && affordable && ComputerUtilAbility.isFullyTargetable(sa)) {
                result.add(sa);
            }
        }
        return result;
    }

    /** Every playLand / cast move that would be legal right now (sent along with errors). */
    private List<JsonObject> legalMoves() {
        Set<String> seen = new LinkedHashSet<>();
        for (Card card : player.getCardsIn(ZoneType.Hand)) {
            for (SpellAbility sa : legalAbilities(card)) {
                if (sa.isLandAbility()) seen.add("playLand|" + card.getName());
                else if (sa.isSpell()) seen.add("cast|" + card.getName());
            }
        }
        List<JsonObject> result = new ArrayList<>();
        for (String s : seen) {
            JsonObject m = new JsonObject();
            m.addProperty("action", s.split("\\|")[0]);
            m.addProperty("card", s.split("\\|")[1]);
            result.add(m);
        }
        return result;
    }

    // ------------------------------------------------------------------ combat

    /** Forge asks: "which creatures attack?" Adding nothing to combat = no attack. */
    @Override
    public void declareAttackers(Player attacker, Combat combat) {
        int turn = getGame().getPhaseHandler().getTurn();
        if (attackAskedOnTurn == turn) {
            // Forge asks again only if our declaration broke a rule (e.g. a "must attack" creature).
            super.declareAttackers(attacker, combat);   // let the AI produce a legal one
            return;
        }
        attackAskedOnTurn = turn;

        JsonObject move = moves.peek();
        if (passedOnTurn == turn || move == null || !"attack".equals(text(move, "action"))) {
            return;
        }
        moves.poll();

        Player defender = player.getSingleOpponent();
        List<String> problems = new ArrayList<>();
        JsonElement names = move.get("attackers");
        if (names == null || !names.isJsonArray()) {
            emit(moveResult(move, false, "attack needs \"attackers\": [names]"));
            return;
        }
        for (JsonElement name : names.getAsJsonArray()) {
            Card card = findAttacker(name.getAsString(), combat, defender);
            if (card == null) {
                problems.add(name.getAsString() + " can't attack");
            } else {
                combat.addAttacker(card, defender);
            }
        }
        if (!combat.getAttackers().isEmpty()) {
            List<String> attacking = new ArrayList<>();
            for (Card c : combat.getAttackers()) attacking.add(c.getName());
            pendingAttack = new PendingAttack(defender, defender.getLife(), creaturesOnBattlefield(),
                    attacking, new ArrayList<>());
        }
        // ok = at least one creature is attacking; "error" lists any names that couldn't attack
        emit(moveResult(move, !combat.getAttackers().isEmpty(),
                problems.isEmpty() ? null : String.join("; ", problems)));
    }

    private Card findAttacker(String name, Combat combat, Player defender) {
        for (Card card : player.getCreaturesInPlay()) {
            if (card.getName().equalsIgnoreCase(name) && !combat.isAttacking(card)
                    && CombatUtil.canAttack(card, defender)) {     // Forge decides (summoning sickness, tapped, ...)
                return card;
            }
        }
        return null;
    }

    /** Remember who blocked (a blocker that dies would be gone by the time combat ends). */
    @Subscribe
    public void onBlockersDeclared(GameEventBlockersDeclared event) {
        if (pendingAttack == null) return;
        // Forge's map is: defender -> attacker -> blockers (an unblocked attacker maps to itself)
        for (Multimap<CardView, CardView> byAttacker : event.blockers().values()) {
            for (Map.Entry<CardView, CardView> e : byAttacker.entries()) {
                if (!e.getValue().equals(e.getKey())) {
                    pendingAttack.blockers().add(e.getValue().getName());
                }
            }
        }
    }

    /** Forge's event bus calls this when a combat finishes. Report what our attack did. */
    @Subscribe
    public void onCombatEnded(GameEventCombatEnded event) {
        if (pendingAttack == null) {
            return;
        }
        List<String> died = new ArrayList<>();
        Map<Integer, String> stillThere = creaturesOnBattlefield();
        for (Map.Entry<Integer, String> c : pendingAttack.creaturesBefore().entrySet()) {
            if (!stillThere.containsKey(c.getKey())) {
                died.add(c.getValue());
            }
        }
        int lifeAfter = pendingAttack.defender().getLife();
        emit(new AttackResultJson("attackResult", pendingAttack.attackers(), pendingAttack.blockers(),
                pendingAttack.defender().getName(), pendingAttack.lifeBefore(), lifeAfter,
                lifeAfter - pendingAttack.lifeBefore(), died, GameJson.state(getGame())));
        pendingAttack = null;
    }

    /** card id -> "Name (owner)" for every creature on the battlefield. */
    private Map<Integer, String> creaturesOnBattlefield() {
        Map<Integer, String> result = new HashMap<>();
        for (Card c : getGame().getCardsIn(ZoneType.Battlefield)) {
            if (c.isCreature()) {
                result.put(c.getId(), c.getName() + " (" + c.getOwner().getName() + ")");
            }
        }
        return result;
    }

    // ------------------------------------------------------------------ output

    record MoveResultJson(String type, JsonObject move, boolean ok, String error,
                          List<JsonObject> legalMoves, GameJson.StateJson state) {}

    record AttackResultJson(String type, List<String> attackers, List<String> blockers,
                            String defender, int defenderLifeBefore, int defenderLifeAfter,
                            int lifeChange, List<String> creaturesDied, GameJson.StateJson state) {}

    record DemoEndJson(String type, String reason, GameJson.StateJson state) {}

    private MoveResultJson moveResult(JsonObject move, boolean ok, String error) {
        return new MoveResultJson(ok ? "move" : "error", move, ok, error,
                ok ? null : legalMoves(), GameJson.state(getGame()));
    }

    public void emit(Object json) {
        out.println(GameJson.GSON.toJson(json));
        out.flush();
    }

    /**
     * Stop the game once the script is done, so the demo stays short. We print a "demoEnd" line
     * instead of a winner (Forge's stopped-game outcome would wrongly mark both players as winners).
     */
    public void endDemo(String reason) {
        if (finished) return;
        finished = true;
        emit(new DemoEndJson("demoEnd", reason, GameJson.state(getGame())));
        getGame().setGameOver(GameEndReason.Draw);
    }

    public boolean isFinished() {
        return finished;
    }

    private static String text(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() ? null : e.getAsString();
    }
}
