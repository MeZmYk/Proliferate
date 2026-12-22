package forge.ai.simulation;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.google.common.collect.Lists;

import forge.ai.ComputerUtilCombat;
import forge.ai.ComputerUtilMana;
import forge.ai.LobbyPlayerAi;
import forge.game.card.CardLists;

import forge.game.GameEntity;
import forge.game.ability.AbilityUtils;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCopyService;
import forge.game.card.CounterEnumType;
import forge.game.player.GameLossReason;
import forge.game.player.Player;
import forge.game.player.PlayerCollection;
import forge.game.spellability.SpellAbility;
import forge.game.spellability.TargetRestrictions;
import forge.game.trigger.Trigger;
import forge.game.zone.ZoneType;

/**
 * Plays that are not legal, or that cannot do anything, whatever the rollouts think of them.
 * <ul>
 *   <li><b>Cast restrictions</b>: a spell or ability the game would not let the AI play right now
 *       ({@code SpellAbility.checkRestrictions}: Grand Abolisher, Teferi, Hero of Dominaria's static, Rule of Law ...).
 *       The heuristics check this, but extra candidates added by discovery (an extra counterspell, a flashback, a
 *       rollout variant) must not get around it: the AI cast Negate on the opponent's turn against Grand Abolisher.</li>
 *   <li><b>Mandatory targeted "enters" effects with nothing to aim at</b>: Journey to Nowhere, Oblivion Ring, Banisher
 *       Priest, Necromancy, Animate Dead-like permanents. A permanent whose enters trigger must target and has no legal
 *       target (or whose hostile trigger could only hit the AI's own permanents) is a wasted card: the rollouts liked
 *       it, because the permanent is a body for the mana.</li>
 * </ul>
 * Reads the real game state only; every question falls back to "no objection" on an unexpected state.
 */
public final class LegalityGuard {
    private LegalityGuard() {
    }

    /** Why the play is not legal or has no use, or null. */
    public static String problem(final Player ai, final SpellAbility sa) {
        if (ai == null || sa == null) {
            return null;
        }
        try {
            sa.setActivatingPlayer(ai);
            if (!sa.checkRestrictions(ai)) {
                return "cast-restricted";
            }
            final Card host = sa.getHostCard();
            if (host != null && sa.isSpell() && host.isPermanent() && !host.isLand() && !sa.isMutate()
                    && host.isInZone(ZoneType.Hand) && etbWithoutTarget(ai, host)) {
                return "etb-no-target";
            }
            if (host != null && sa.isSpell() && host.isPermanent() && host.isInZone(ZoneType.Hand)
                    && sacrificesItselfOnEntering(ai, host)) {
                return "etb-self-sacrifice";
            }
            if (host != null && sa.isSpell() && host.isInZone(ZoneType.Hand) && redundantCopy(ai, host)) {
                return "redundant-copy";
            }
            if (xIsZero(ai, sa)) {
                return "x-zero";
            }
            if (killsOwnSide(ai, sa)) {
                return "kills-own-side";
            }
            return null;
        } catch (final RuntimeException e) {
            return null; // a refinement only: never let it break a turn
        }
    }

    /**
     * The permanent has a mandatory, aimed enters trigger and nothing the AI would want to aim it at: no legal target
     * at all, or (for a hostile effect) only permanents the AI controls itself.
     */
    public static boolean etbWithoutTarget(final Player ai, final Card card) {
        for (final Trigger t : card.getTriggers()) {
            final Map<String, String> params = t.getMapParams();
            if (!"ChangesZone".equals(params.get("Mode")) || !"Battlefield".equals(params.get("Destination"))
                    || params.get("ValidCard") == null || !params.get("ValidCard").contains("Self")
                    || params.get("Execute") == null) {
                continue;
            }
            final String script = card.getSVar(params.get("Execute"));
            if (script == null || !script.contains("ValidTgts$") || script.contains("TargetMin$ 0")
                    || script.contains("Optional") || params.containsKey("OptionalDecider")) {
                continue;
            }
            final SpellAbility ability = t.ensureAbility();
            if (ability == null || !ability.usesTargeting()) {
                continue;
            }
            ability.setActivatingPlayer(ai);
            final TargetRestrictions tr = ability.getTargetRestrictions();
            if (tr == null) {
                continue;
            }
            final List<GameEntity> candidates = tr.getAllCandidates(ability);
            if (candidates.isEmpty()) {
                // Proliferate: a creature that would only tap others (Tempest Caller) loses nothing without a target. A card that is
                // cast for what its trigger removes (Oblivion Ring, Banisher Priest) still waits for one.
                if (ability.getApi() == ApiType.TapAll && ability.getSubAbility() == null && card.isCreature()) {
                    continue;
                }
                // the permanent is still in the hand here, but it is on the battlefield when its trigger is aimed:
                // it can be its own target (Merfolk Skydiver: +1/+1 counter on target creature you control)
                if (!isHostile(ability) && card.isValid(tr.getValidTgts(), ai, card, ability)) {
                    continue;
                }
                return true;
            }
            if (isHostile(ability)) {
                boolean enemy = false;
                for (final GameEntity e : candidates) {
                    if (e instanceof Player) {
                        enemy |= ai.isOpponentOf((Player) e);
                    } else if (e instanceof Card) {
                        enemy |= ai.isOpponentOf(((Card) e).getController());
                    }
                }
                if (!enemy) {
                    return true;
                }
            }
        }
        return false;
    }

    /** A removal effect on the battlefield: it helps the AI only when it hits something an opponent controls. */
    private static boolean isHostile(final SpellAbility ability) {
        final ApiType api = ability.getApi();
        if (api == ApiType.Destroy || api == ApiType.DealDamage || api == ApiType.Sacrifice || api == ApiType.Tap
                || api == ApiType.Fight || api == ApiType.Counter) {
            return true;
        }
        if (api == ApiType.ChangeZone || api == ApiType.ChangeZoneAll) {
            return "Battlefield".equals(ability.getParam("Origin")) && !ability.hasParam("GainControl");
        }
        return false;
    }

    // ------------------------------------------------------------------------------------------ each player

    /**
     * Proliferate: whether what this does to each player (damage, life loss, poison, draws from too small a library) makes the AI or one of its
     * team lose. Taking an opponent along is no reason to do it: that is a draw at best. Only when the AI itself survives and no opponent
     * does (Archenemy, where each hero has their own life), its team wins, the dead ally too. That is for AI allies: a human teammate is never
     * killed, whatever it wins. The AI's own classes look at one part of a card
     * and at the AI's own life; this adds up the whole card, for a team with one life total too. For a permanent, its own enter trigger counts.
     */
    public static boolean killsOwnSide(final Player ai, final SpellAbility sa) {
        final Card host = sa.getHostCard();
        if (host == null) {
            return false;
        }
        final Integer x = sa.getRootAbility().getXManaCostPaid();
        final boolean paysX = sa.isSpell() && x != null && x > 0 && host.getManaCost().countX() > 0 && !host.isInZone(ZoneType.Stack);
        SpellAbility looksAt = sa;
        try {
            if (paysX) { // Obosh asks for the mana value, and X counts as 0 in hand
                host.setLKICMC(host.getCMC() + x * host.getManaCost().countX());
            }
            if (eachPlayerKills(ai, sa)) {
                return true;
            }
            if (sa.isSpell() && host.isPermanent()) {
                for (final Trigger t : host.getTriggers()) {
                    if ("ChangesZone".equals(t.getParam("Mode")) && "Battlefield".equals(t.getParam("Destination"))
                            && "Card.Self".equals(t.getParam("ValidCard")) && !t.hasParam("OptionalDecider") && t.requirementsCheck(ai.getGame())) {
                        final SpellAbility effect = t.ensureAbility().copy(ai);
                        looksAt = effect;
                        if (x != null) { // Exocrine: "it deals X damage to each player" when it enters
                            effect.setXManaCostPaid(x);
                        }
                        if (eachPlayerKills(ai, effect)) {
                            return true;
                        }
                    }
                }
            }
            return false;
        } catch (final RuntimeException e) {
            return hurtsEachPlayer(looksAt); // it can't be worked out: then it isn't played
        } finally {
            if (paysX) {
                host.setLKICMC(-1);
            }
        }
    }

    private static boolean hurtsEachPlayer(final SpellAbility first) {
        for (SpellAbility part = first; part != null; part = part.getSubAbility()) {
            final ApiType api = part.getApi();
            final String who = api == ApiType.DamageAll ? part.getParam("ValidPlayers") : api == ApiType.RepeatEach ? part.getParam("RepeatPlayers")
                    : api == ApiType.DealDamage || api == ApiType.LoseLife || api == ApiType.Poison ? part.getParam("Defined") : null;
            if (who != null && (who.equals("Player") || who.startsWith("Player.") && !who.startsWith("Player.Opponent"))) {
                return true;
            }
        }
        return false;
    }

    /** A part that may not happen. Damage, life loss and draws count all the same (the AI can't tell), life gained doesn't. */
    private static boolean isUncertain(final SpellAbility part) {
        return part.hasParam("UnlessCost") || part.hasParam("OptionalDecider")
                || part.getMapParams().keySet().stream().anyMatch(k -> k.startsWith("Condition"));
    }

    private static boolean eachPlayerKills(final Player ai, final SpellAbility first) {
        final Card host = first.getHostCard();
        final Map<Player, Long> lost = new HashMap<>(), drawn = new HashMap<>(), poisoned = new HashMap<>();
        boolean certain = true; // all of the harm is sure to happen
        boolean refilled = false; // Timetwister: the library is a new one when the cards are drawn
        for (SpellAbility part = first; part != null; part = part.getSubAbility()) {
            final ApiType api = part.getApi();
            if (api == null) {
                continue;
            }
            refilled |= (api == ApiType.ChangeZone || api == ApiType.ChangeZoneAll) && "Library".equals(part.getParam("Destination"));
            // the kicker wasn't paid, or nobody has to draw: that is known
            if ("Kicked".equals(part.getParam("Condition")) && !first.getRootAbility().isKicked() || "OptionalDraw".equals(part.getParam("AILogic"))
                    || api == ApiType.Draw && part.hasParam("Upto")) { // Truce: "may draw up to two cards"
                continue;
            }
            if (api != ApiType.GainLife) {
                certain &= !isUncertain(part);
            }
            if (api == ApiType.DamageAll || api == ApiType.DealDamage) {
                final int n = AbilityUtils.calculateAmount(host, part.getParam("NumDmg"), part);
                for (final Player p : eachPlayer(ai, part, part.getParam(api == ApiType.DamageAll ? "ValidPlayers" : "Defined"))) {
                    lost.merge(p, (long) ComputerUtilCombat.predictDamageTo(p, n, host, false), Long::sum);
                }
            } else if (api == ApiType.LoseLife) {
                final int n = AbilityUtils.calculateAmount(host, part.getParam("LifeAmount"), part);
                for (final Player p : eachPlayer(ai, part, part.getParam("Defined"))) {
                    lost.merge(p, p.canLoseLife() ? (long) n : 0L, Long::sum);
                }
            } else if (api == ApiType.Poison) { // Ichor Rats
                final int n = AbilityUtils.calculateAmount(host, part.getParamOrDefault("Num", "1"), part);
                for (final Player p : eachPlayer(ai, part, part.getParam("Defined"))) {
                    poisoned.merge(p, p.canReceiveCounters(CounterEnumType.POISON) ? (long) n : 0L, Long::sum);
                }
            } else if (api == ApiType.RepeatEach) { // "each player loses 1 life for each creature they control"
                for (SpellAbility each = part.getAdditionalAbility("RepeatSubAbility"); each != null; each = each.getSubAbility()) {
                    certain &= !isUncertain(each);
                }
                for (final Player p : eachPlayer(ai, part, part.getParam("RepeatPlayers"))) {
                    lost.merge(p, repeatedLoss(p, part.getAdditionalAbility("RepeatSubAbility"), host), Long::sum);
                }
            } else if (api == ApiType.GainLife && !part.usesTargeting() && !isUncertain(part)) {
                final long n = AbilityUtils.calculateAmount(host, part.getParam("LifeAmount"), part);
                final String who = part.getParamOrDefault("Defined", "You");
                for (final Player p : "You".equals(who) ? new PlayerCollection(ai) : eachPlayer(ai, part, who)) {
                    lost.merge(p, p.canGainLife() ? -n : 0L, Long::sum);
                }
            } else if (api == ApiType.Draw && !refilled) {
                final int n = AbilityUtils.calculateAmount(host, part.getParamOrDefault("NumCards", "1"), part);
                for (final Player p : eachPlayer(ai, part, part.getParam("Defined"))) {
                    drawn.merge(p, (long) n, Long::sum);
                }
            }
        }
        final PlayerCollection dead = ai.getYourTeam().filter(p -> loses(p, lost, drawn, poisoned));
        if (dead.isEmpty()) {
            return false;
        }
        final boolean wins = certain && !dead.contains(ai) && !dead.anyMatch(LegalityGuard::isHuman) && ai.getOpponents().allMatch(p -> loses(p, lost, drawn, poisoned));
        return !wins;
    }

    /** A person's seat, also while somebody else controls their turn. */
    public static boolean isHuman(final Player p) {
        return !(p.getOriginalLobbyPlayer() instanceof LobbyPlayerAi);
    }

    /** Whether this player loses by it: they, or somebody who shares their life total and with it wins and losses. */
    private static boolean loses(final Player p, final Map<Player, Long> lost, final Map<Player, Long> drawn, final Map<Player, Long> poisoned) {
        long taken = 0;
        long poison = 0;
        for (final Player shares : p.getSharedTeam()) {
            taken += lost.getOrDefault(shares, 0L);
            poison += poisoned.getOrDefault(shares, 0L);
        }
        if (poison > 0 && p.getPoisonCounters() + poison >= p.getGame().getRules().getPoisonCountersToLose() && !p.cantLoseCheck(GameLossReason.Poisoned)) {
            return true;
        }
        if (taken > 0 && taken >= p.getLife() && !p.cantLoseForZeroOrLessLife()) {
            return true;
        }
        return p.getSharedTeam().anyMatch(shares -> drawn.getOrDefault(shares, 0L) > shares.getCardsIn(ZoneType.Library).size() && shares.canDraw()
                && !shares.cantLoseCheck(GameLossReason.Milled) && !shares.isCardInPlay("Laboratory Maniac") && !shares.isCardInPlay("Jace, Wielder of Mysteries"));
    }

    /** What this player loses when it is their turn in a RepeatEach. They are remembered by a copy: the card in the game isn't touched. */
    private static long repeatedLoss(final Player p, final SpellAbility first, final Card host) {
        final Card copy = CardCopyService.getLKICopy(host);
        copy.removeRemembered(Lists.newArrayList(copy.getRemembered()));
        copy.addRemembered(p);
        long lost = 0;
        for (SpellAbility part = first; part != null; part = part.getSubAbility()) {
            final String who = part.getParam("Defined");
            if (!"Remembered".equals(who) && !"Player.IsRemembered".equals(who)) {
                continue;
            }
            if (part.getApi() == ApiType.DealDamage) {
                lost += ComputerUtilCombat.predictDamageTo(p, AbilityUtils.calculateAmount(copy, part.getParam("NumDmg"), part), host, false);
            } else if (part.getApi() == ApiType.LoseLife && p.canLoseLife()) {
                lost += AbilityUtils.calculateAmount(copy, part.getParam("LifeAmount"), part);
            }
        }
        return lost;
    }

    /** The players of "each player ..." ("Player", "Player.attackedBySource"); nobody when it is aimed or meant for one side only. */
    private static Iterable<Player> eachPlayer(final Player ai, final SpellAbility part, final String who) {
        if (who == null || !who.equals("Player") && !who.startsWith("Player.")) {
            return new PlayerCollection();
        }
        return ai.getGame().getPlayers().filter(p -> p.isValid(who.split(","), ai, part.getHostCard(), part));
    }

    // ------------------------------------------------------------------------------------------ sacrifice unless

    private static final Pattern UNLESS_COST = Pattern.compile("UnlessCost\\$\\s*(Return|Sac)<(\\d+)/([^/>]+)");

    /**
     * Faerie Impostor and its kind: "when it enters, sacrifice it unless you return (sacrifice) another creature you
     * control". With no other permanent the AI could pay with, the permanent is cast only to be sacrificed.
     */
    static boolean sacrificesItselfOnEntering(final Player ai, final Card card) {
        for (final Trigger t : card.getTriggers()) {
            final Map<String, String> params = t.getMapParams();
            if (!"ChangesZone".equals(params.get("Mode")) || !"Battlefield".equals(params.get("Destination"))
                    || params.get("ValidCard") == null || !params.get("ValidCard").contains("Self")
                    || params.get("Execute") == null) {
                continue;
            }
            final String script = card.getSVar(params.get("Execute"));
            if (script == null || !script.contains("DB$ Sacrifice") || script.contains("Defined$ ")
                    && !script.contains("Defined$ Self")) {
                continue;
            }
            final Matcher m = UNLESS_COST.matcher(script);
            if (!m.find() || script.contains("UnlessPayer$ Opponent")) {
                continue;
            }
            final int need = Integer.parseInt(m.group(2));
            final int have = CardLists.getValidCards(ai.getCardsIn(ZoneType.Battlefield), m.group(3), ai, card, null).size();
            if (have < need) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------------------------------ X of nothing

    /**
     * A spell whose cost has an X that the AI's mana cannot make one (a Hydra that enters with X counters, a clone that
     * copies X creatures, a token maker with X tokens): X of nothing is a card thrown away. Chalice of the Void is the
     * exception (X of zero is a real choice there), and so is a card that says so with {@code AIXZeroOk}.
     */
    static boolean xIsZero(final Player ai, final SpellAbility sa) {
        final Card host = sa.getHostCard();
        if (host == null || !sa.isSpell() || !host.isInZone(ZoneType.Hand) || !sa.costHasManaX()
                || XChoice.isChalice(sa) || host.hasSVar("AIXZeroOk")
                || "ChaliceOfTheVoid".equals(host.getSVar("AICurseEffect"))) {
            return false;
        }
        final SpellAbility root = sa.getRootAbility();
        final Integer before = root.getXManaCostPaid();
        try {
            return ComputerUtilMana.determineLeftoverMana(root, ai, false) < 1;
        } finally {
            root.setXManaCostPaid(before);
        }
    }

    // ------------------------------------------------------------------------------------------ dormant lands

    private static final Pattern PRESENT_COMPARE = Pattern.compile("GE(\\d+)");

    /**
     * A land whose mana abilities all need more lands than the AI will have after this land drop (Temple of the False
     * God: "activate only if you control five or more lands"). Played first, it is a land that makes no mana for turns.
     */
    public static boolean isDormantLand(final Player ai, final Card land) {
        try {
            if (land == null || !land.isLand() || land.getManaAbilities().isEmpty()) {
                return false;
            }
            final int lands = CardLists.filter(ai.getCardsIn(ZoneType.Battlefield), Card::isLand).size() + 1;
            for (final SpellAbility m : land.getManaAbilities()) {
                final String present = m.getParamOrDefault("IsPresent", "");
                final Matcher n = PRESENT_COMPARE.matcher(m.getParamOrDefault("PresentCompare", ""));
                if (!present.startsWith("Land") || !n.matches() || Integer.parseInt(n.group(1)) <= lands) {
                    return false;
                }
            }
            return true;
        } catch (final RuntimeException e) {
            return false;
        }
    }

    // ------------------------------------------------------------------------------------------ defeating a battle

    /**
     * Attacking a battle of the AI's own that it can defeat now, when what it turns into is a legendary permanent that
     * the AI already controls (Invasion of Ikoria while Zilortha, Apex of Ikoria is in play; Fiora, Kaladesh, Segovia,
     * Theros, Ulgrotha): the second one only goes to the legend rule. Fine when the legend in play does nothing (it can
     * neither attack nor block: Pacifism, a stun counter), and when the attack cannot take the last defense counter.
     * A Planeswalker back (Invasion of New Phyrexia) is left to the usual rules: a new one with more loyalty is a plan.
     *
     * @param damage the combat damage the AI can attack the battle with
     */
    public static boolean redundantDefeat(final Player ai, final Card battle, final int damage) {
        try {
            if (battle == null || !battle.isBattle() || damage < battle.getCounters(CounterEnumType.DEFENSE)) {
                return false;
            }
            final forge.game.card.CardState back = battle.getAlternateState();
            if (back == null || !back.getType().isLegendary() || back.getType().isPlaneswalker()) {
                return false;
            }
            for (final Card c : ai.getCardsIn(ZoneType.Battlefield)) {
                if (c != battle && back.getName().equals(c.getName()) && !doesNothing(c)) {
                    return true;
                }
            }
            return false;
        } catch (final RuntimeException e) {
            return false;
        }
    }

    /** A creature that can neither attack nor block for the time being. */
    private static boolean doesNothing(final Card c) {
        return c.isCreature() && (c.getCounters(CounterEnumType.STUN) > 0
                || c.hasKeyword("CARDNAME can't attack or block."));
    }

    // ------------------------------------------------------------------------------------------ a second copy

    private static final String[] STACKING = { "AddPower", "AddToughness", "SetPower", "SetToughness", "AddHiddenKeyword",
            "AddCost", "RaiseCost", "Amount", "AddType", "RemoveType", "SetColor", "AddColor" };

    /**
     * A second copy of a permanent whose whole job is a static grant that does not add up (Resonating Lute: "lands you
     * control have ..."): the lands already have the ability, and a second one gives them nothing more. Equipment,
     * Auras, creatures and cards with an enters or other trigger have uses of their own and are left alone.
     */
    static boolean redundantCopy(final Player ai, final Card host) {
        try {
            if (host.isCreature() || host.isEquipment() || host.isAura() || host.isLand() || host.isPlaneswalker()
                    || host.isSaga() || host.getType().hasSubtype("Vehicle") || !host.getTriggers().isEmpty()
                    || host.getStaticAbilities().isEmpty()) {
                return false;
            }
            boolean copy = false;
            for (final Card c : ai.getCardsIn(ZoneType.Battlefield)) {
                copy |= c != host && c.getName().equals(host.getName());
            }
            if (!copy) {
                return false;
            }
            for (final forge.game.staticability.StaticAbility st : host.getStaticAbilities()) {
                if (!"Continuous".equals(st.getParam("Mode")) || st.getParam("Affected") == null
                        || !(st.hasParam("AddAbility") || st.hasParam("AddKeyword") || st.hasParam("AddTrigger"))) {
                    return false;
                }
                final String affected = st.getParam("Affected");
                if (affected.contains("Self") || affected.contains("Equipped") || affected.contains("Enchanted")) {
                    return false;
                }
                for (final String key : STACKING) {
                    if (st.hasParam(key)) {
                        return false;
                    }
                }
            }
            return true;
        } catch (final RuntimeException e) {
            return false;
        }
    }
}
