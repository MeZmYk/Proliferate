package forge.ai.ability;

import forge.ai.*;
import forge.ai.simulation.LegalityGuard;
import forge.game.ability.AbilityUtils;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardLists;
import forge.game.keyword.Keyword;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.player.PlayerCollection;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

import java.util.function.Predicate;
import java.util.function.Supplier;

public class  DamageAllAi extends SpellAbilityAi {
    /** Proliferate 0.3.3: every amount of damage up to this is tried, as in Forge; a billion of them would never end. */
    private static final int EVERY_AMOUNT = 1000;

    @Override
    protected AiAbilityDecision checkApiLogic(Player ai, SpellAbility sa) {
        // AI needs to be expanded, since this function can be pretty complex
        // based on what the expected targets could be
        final Card source = sa.getHostCard();

        // wait until stack is empty (prevents duplicate kills)
        if (!ai.getGame().getStack().isEmpty()) {
            return new AiAbilityDecision(0, AiPlayDecision.StackNotEmpty);
        }

        int x = -1;
        final String damage = sa.getParam("NumDmg");
        int dmg = AbilityUtils.calculateAmount(source, damage, sa);
        if (damage.equals("X") && sa.getSVar(damage).equals("Count$Converge")) {
        	dmg = ComputerUtilMana.getConvergeCount(sa, ai);
        }
        if (damage.equals("X") && sa.getSVar(damage).equals("Count$xPaid")) {
            x = ComputerUtilCost.setMaxXValue(sa, ai, sa.isTrigger());
        }
        if (x == -1) {
            if (determineOppToKill(ai, sa, source, dmg, dmg) != null) { // Proliferate: only the damage it really deals
                // we already know we can kill a player, so go for it
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }
            // look for other value in this (damaging creatures or
            // creatures + player, e.g. Pestilence, etc.)
             if (evaluateDamageAll(ai, sa, source, dmg) > 0) {
                 return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
             }
             return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        } else {
            int best = -1, best_x = -1;
            Player bestOpp = determineOppToKill(ai, sa, source, 1, x);
            if (bestOpp != null) {
                // we can finish off a player, so go for it

                // TODO: improve this by possibly damaging more creatures
                // on the battlefield belonging to other opponents at the same
                // time, if viable
                best_x = leastLethalX(ai, sa, source, bestOpp, x);
            }
            if (best_x < 1) {
                // see if it's possible to get value from killing off creatures
                for (int i = 0; i <= x; i = i < EVERY_AMOUNT || i == x ? i + 1 : i > x / 2 ? x : i * 2) {
                    final int value = evaluateDamageAll(ai, sa, source, i);
                    if (value > best) {
                        best = value;
                        best_x = i;
                    }
                }
            }

            if (best_x > 0) {
                if (sa.getSVar(damage).equals("Count$xPaid")) {
                    sa.setXManaCostPaid(best_x);
                }
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }
    }

    /**
     * Proliferate: the least X that kills them, found by halving: a team with one life total takes it once for each of them (their whole
     * life could kill the AI too), but not for one whose damage is prevented. X is part of the spell's mana value, and Obosh doubles odd
     * ones only: so what was found is checked with that mana value, then one more, then all of it. -1: none of them does it.
     */
    private static int leastLethalX(final Player ai, final SpellAbility sa, final Card source, final Player opp, final int x) {
        int least = 1;
        for (int enough = x; least < enough;) {
            final int mid = least + (enough - least) / 2;
            if (diesWithTeam(opp, mid, source)) {
                enough = mid;
            } else {
                least = mid + 1;
            }
        }
        final boolean hitsOwn = "Player".equals(sa.getParam("ValidPlayers"));
        for (final int tryX : new int[] { least, Math.min(least + 1, x), x }) {
            if (withX(sa, source, tryX, () -> diesWithTeam(opp, tryX, source) && !(hitsOwn && killsOwnTeam(ai, tryX, source)))) {
                return tryX;
            }
        }
        return -1;
    }

    /** Proliferate: asks this with the mana value the spell has when X is paid. In hand X counts as 0. */
    private static <T> T withX(final SpellAbility sa, final Card source, final int x, final Supplier<T> question) {
        if (!sa.isSpell() || !"Count$xPaid".equals(sa.getSVar(sa.getParam("NumDmg")))) {
            return question.get();
        }
        try {
            source.setLKICMC(source.getCMC() + x * source.getManaCost().countX());
            return question.get();
        } finally {
            source.setLKICMC(-1);
        }
    }

    /**
     * Proliferate: with a fixed amount, least and x are both that amount. Less was tried there too: at 7 life for its team the AI cast
     * Flame Rift (4 to each player), because 2 to each would have killed the rivals only.
     */
    private Player determineOppToKill(Player ai, SpellAbility sa, Card source, int least, int x) {
        // Attempt to determine which opponent can be finished off such that the most players
        // are killed at the same time, given X damage tops
        final String validP = sa.getParamOrDefault("ValidPlayers", "");
        int aiLife = ai.getLife();
        Player bestOpp = null; // default opponent, if all else fails

        int top = x, safe = x;
        if (x > EVERY_AMOUNT && validP.equals("Player")) {
            top = mostWithout(x, dmg -> aiLife <= ComputerUtilCombat.predictDamageTo(ai, dmg, source, false)
                    || ai.getYourTeam().anyMatch(p -> (p == ai || LegalityGuard.isHuman(p)) && diesWithTeam(p, dmg, source)));
            safe = mostWithout(top, dmg -> ai.getYourTeam().anyMatch(p -> diesWithTeam(p, dmg, source)));
        }
        // above EVERY_AMOUNT only two amounts count, because whoever dies to less dies to them too: the most that nobody on the AI's
        // team dies to, and the most that neither the AI nor a human teammate dies to (an AI ally may, when it wins the game: killsOwnTeam)
        for (int dmg = least; dmg <= top; dmg = dmg < EVERY_AMOUNT || dmg == top ? dmg + 1 : dmg < safe ? safe : top) {
            // Don't kill yourself in the process
            if (validP.equals("Player") && (aiLife <= ComputerUtilCombat.predictDamageTo(ai, dmg, source, false) || diesWithTeam(ai, dmg, source))) {
                break;
            }
            if (validP.equals("Player") && killsOwnTeam(ai, dmg, source)) {
                continue; // only an ally: more may win the game
            }
            for (Player opp : ai.getOpponents()) {
                if ((validP.equals("Player") || validP.contains("Opponent"))
                        && diesWithTeam(opp, dmg, source)) {
                    bestOpp = opp;
                }
            }
        }

        return bestOpp;
    }

    /** Proliferate: the highest amount up to x for which this is false, found by halving (more damage in, more damage dealt); EVERY_AMOUNT when it is lower. */
    private static int mostWithout(final int x, final Predicate<Integer> dies) {
        if (!dies.test(x)) {
            return x;
        }
        int most = EVERY_AMOUNT;
        for (int tooMuch = x; tooMuch - most > 1;) {
            final int mid = most + (tooMuch - most) / 2;
            if (dies.test(mid)) {
                tooMuch = mid;
            } else {
                most = mid;
            }
        }
        return most;
    }

    private int evaluateDamageAll(Player ai, SpellAbility sa, final Card source, int dmg) {
        return withX(sa, source, dmg, () -> evaluateDamage(ai, sa, source, dmg)); // Proliferate: Obosh doubles odd mana values
    }

    private int evaluateDamage(Player ai, SpellAbility sa, final Card source, int dmg) {
        final Player opp = ai.getWeakestOpponent();
        final CardCollection humanList = getKillableCreatures(sa, opp, dmg);
        CardCollection computerList = getKillableCreaturesOfTeam(sa, ai, dmg);

        if (sa.usesTargeting() && sa.canTarget(opp)) {
            sa.resetTargets();
            sa.getTargets().add(opp);
            computerList.clear();
        }

        final String validP = sa.getParamOrDefault("ValidPlayers", "");
        // TODO: if damage is dependent on mana paid, maybe have X be human's max life
        // Don't kill yourself
        if (validP.equals("Player") && killsOwnTeam(ai, dmg, source)) {
            return -1;
        }

        int minGain = 200; // The minimum gain in destroyed creatures
        if (sa.getPayCosts().isReusuableResource()) {
            if (computerList.isEmpty()) {
                minGain = 10; // nothing to lose
                // no creatures to lose and player can be damaged
                // so do it if it's helping!
                // ----------------------------
                // needs future improvement on pestilence :
                // what if we lose creatures but can win by repeated activations?
                // that tactic only works if there are creatures left to keep pestilence in play
                // and can kill the player in a reasonable amount of time (no more than 2-3 turns?)
                if (validP.equals("Player")) {
                    if (ComputerUtilCombat.predictDamageTo(opp, dmg, source, false) > 0) {
                        // When using Pestilence to hurt players, do it at
                        // the end of the opponent's turn only
                        if (!"DmgAllCreaturesAndPlayers".equals(sa.getParam("AILogic"))
                                || (ai.getGame().getPhaseHandler().is(PhaseType.END_OF_TURN)
                                && !ai.getGame().getPhaseHandler().isPlayerTurn(ai)))
                        // Need further improvement : if able to kill immediately with repeated activations, do not wait
                        // for phases! Will also need to implement considering repeated activations for killed creatures!
                        // || (ai.sa.getPayCosts(). ??? )
                        {
                            // would take zero damage, and hurt opponent, do it!
                            if (ComputerUtilCombat.predictDamageTo(ai, dmg, source, false) < 1) {
                                return 1;
                            }
                            // enemy is expected to die faster than AI from damage if repeated
                            if (ai.getLife() > ComputerUtilCombat.predictDamageTo(ai, dmg, source, false)
                                    * ((opp.getLife() + ComputerUtilCombat.predictDamageTo(opp, dmg, source, false) - 1)
                                    / ComputerUtilCombat.predictDamageTo(opp, dmg, source, false))) {
                                // enemy below 10 life, go for it!
                                if ((opp.getLife() < 10)
                                        && (ComputerUtilCombat.predictDamageTo(opp, dmg, source, false) >= 1)) {
                                    return 1;
                                }
                                // At least half enemy remaining life can be removed in one go
                                // worth doing even if enemy still has high health - one more copy of spell to win!
                                if (opp.getLife() <= 2 * ComputerUtilCombat.predictDamageTo(opp, dmg, source, false)) {
                                    return 1;
                                }
                            }
                        }
                    }
                }
            } else {
                minGain = 100; // safety for errors in evaluate creature
            }
        } else if (sa.getSubAbility() != null && ai.getGame().getPhaseHandler().is(PhaseType.MAIN1) && computerList.isEmpty()
                && opp.getCreaturesInPlay().size() > 1 && !ai.getCreaturesInPlay().isEmpty()) {
            minGain = 126; // prepare for attack
        }

        return ComputerUtilCard.evaluateCreatureList(humanList) - ComputerUtilCard.evaluateCreatureList(computerList)
                - minGain;
    }

    @Override
    public AiAbilityDecision chkDrawback(Player ai, SpellAbility sa) {
        final Card source = sa.getHostCard();
        final String validP = sa.getParamOrDefault("ValidPlayers", "");

        final String damage = sa.getParam("NumDmg");
        int dmg;
        if (damage.equals("X") && sa.getSVar(damage).equals("Count$xPaid")) {
            dmg = ComputerUtilCost.setMaxXValue(sa, ai, sa.isTrigger());
        } else {
            dmg = AbilityUtils.calculateAmount(source, damage, sa);
        }

        // Evaluate creatures getting killed
        Player enemy = ai.getWeakestOpponent();
        final CardCollection humanList = getKillableCreatures(sa, enemy, dmg);
        CardCollection computerList = getKillableCreaturesOfTeam(sa, ai, dmg);

        if (sa.usesTargeting() && sa.canTarget(enemy)) {
            sa.resetTargets();
            sa.getTargets().add(enemy);
            computerList.clear();
        }
        // Don't get yourself killed
        if (validP.equals("Player") && killsOwnTeam(ai, dmg, source)) {
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }

        // if we can kill human, do it
        if ((validP.equals("Player") || validP.equals("Opponent") || validP.contains("Targeted"))
                && (enemy.getLife() <= ComputerUtilCombat.predictDamageTo(enemy, dmg, source, false)
                || !validP.contains("Targeted") && diesWithTeam(enemy, dmg, source))) {
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        }

        if (!computerList.isEmpty() && ComputerUtilCard.evaluateCreatureList(computerList) > ComputerUtilCard
                .evaluateCreatureList(humanList)) {
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }

        return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
    }

    /**
     * Proliferate: whether this much damage to every player kills the AI or an ally. Two-Headed Giant has one life total for the
     * team, and each of them takes the damage: 4 to each player is 8 for the team. Without teams: the AI alone.
     * Not when the AI itself survives and no opponent does (Archenemy, each hero has their own life): then the team wins, a dead ally too.
     * That is for AI allies: a human teammate is never killed, whatever it wins.
     */
    private static boolean killsOwnTeam(final Player ai, final int dmg, final Card source) {
        final PlayerCollection dead = ai.getYourTeam().filter(p -> diesWithTeam(p, dmg, source));
        return !dead.isEmpty() && (dead.contains(ai) || dead.anyMatch(LegalityGuard::isHuman)
                || !ai.getOpponents().allMatch(p -> diesWithTeam(p, dmg, source)));
    }

    /** Proliferate: whether this player dies when they and everyone who shares their life total take this much damage each. */
    private static boolean diesWithTeam(final Player p, final int dmg, final Card source) {
        long taken = 0;
        for (final Player shares : p.getSharedTeam()) {
            taken += ComputerUtilCombat.predictDamageTo(shares, dmg, source, false);
        }
        return p.getLife() <= taken;
    }

    /** Proliferate: the creatures the AI's side would lose, its allies' too (Team battle). Without teams: the AI's own. */
    private CardCollection getKillableCreaturesOfTeam(final SpellAbility sa, final Player ai, final int dmg) {
        final CardCollection list = new CardCollection();
        for (final Player p : ai.getYourTeam()) {
            list.addAll(getKillableCreatures(sa, p, dmg));
        }
        return list;
    }

    /**
     * <p>
     * getKillableCreatures.
     * </p>
     *
     * @param sa
     *            a {@link forge.game.spellability.SpellAbility} object.
     * @param player
     *            a {@link forge.game.player.Player} object.
     * @param dmg
     *            a int.
     * @return a {@link forge.game.card.CardCollection} object.
     */
    private CardCollection getKillableCreatures(final SpellAbility sa, final Player player, final int dmg) {
        final Card source = sa.getHostCard();
        String validC = sa.getParamOrDefault("ValidCards", "");

        // TODO: X may be something different than X paid
        CardCollection list =
                CardLists.getValidCards(player.getCardsIn(ZoneType.Battlefield), validC, source.getController(), source, sa);

        final Predicate<Card> filterKillable = c -> ComputerUtilCombat.predictDamageTo(c, dmg, source, false) >= ComputerUtilCombat.getDamageToKill(c, false);

        list = CardLists.getNotKeyword(list, Keyword.INDESTRUCTIBLE);
        list = CardLists.filter(list, filterKillable);

        return list;
    }

    @Override
    protected AiAbilityDecision doTriggerNoCost(Player ai, SpellAbility sa, boolean mandatory) {
        final Card source = sa.getHostCard();
        final String validP = sa.getParamOrDefault("ValidPlayers", "");

        final String damage = sa.getParam("NumDmg");
        int dmg;

        if (damage.equals("X") && sa.getSVar(damage).equals("Count$xPaid") && sa.getPayCosts().hasXInAnyCostPart()) {
            dmg = ComputerUtilCost.setMaxXValue(sa, ai, true);
        } else {
            dmg = AbilityUtils.calculateAmount(source, damage, sa);
        }

        // Evaluate creatures getting killed
        Player enemy = ai.getWeakestOpponent();
        final CardCollection humanList = getKillableCreatures(sa, enemy, dmg);
        CardCollection computerList = getKillableCreaturesOfTeam(sa, ai, dmg);

        if (sa.usesTargeting() && sa.canTarget(enemy)) {
            sa.resetTargets();
            sa.getTargets().add(enemy);
            computerList.clear();
        }

        // If it's not mandatory check a few things
        if (mandatory) {
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        }
        // Don't get yourself killed
        if (validP.equals("Player") && killsOwnTeam(ai, dmg, source)) {
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }

        // if we can kill human, do it
        if ((validP.equals("Player") || validP.contains("Opponent") || validP.contains("Targeted"))
                && (enemy.getLife() <= ComputerUtilCombat.predictDamageTo(enemy, dmg, source, false)
                || !validP.contains("Targeted") && diesWithTeam(enemy, dmg, source))) {
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        }

        if (!computerList.isEmpty() && ComputerUtilCard.evaluateCreatureList(computerList) + 50 >= ComputerUtilCard
                .evaluateCreatureList(humanList)) {
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }

        return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
    }
}
