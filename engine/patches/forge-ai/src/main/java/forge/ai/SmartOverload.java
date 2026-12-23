package forge.ai;

import forge.game.ability.AbilityUtils;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.combat.Combat;
import forge.game.keyword.Keyword;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.AlternativeCost;
import forge.game.spellability.SpellAbility;

/**
 * Proliferate (smarter AI): overload. "Each" instead of "target" reaches the AI as the single-target spell without a target, and
 * the answer to that was always no: Cyclonic Rift was never overloaded (noticed by RageOfAbyss). This weighs what each side would
 * lose, for the overloads that remove permanents: destroy, damage, exile and return to hand. By effect, no card names.
 */
public final class SmartOverload {
    private SmartOverload() { }

    /** True or false for a removal spell with overload; null when this is something else and the usual check decides. */
    static Boolean decide(final Player ai, final SpellAbility sa) {
        if (!sa.isSpell() || !SmartAi.on(ai, SmartAi.OVERLOAD)) {
            return null;
        }
        if (sa.isAlternativeCost(AlternativeCost.Overload)) {
            return removes(sa) ? worthIt(ai, sa) && goodMoment(ai, sa) : null;
        }
        // the cheap version waits when the big one is worth it and can be paid
        if (sa.getHostCard() != null && sa.getHostCard().hasKeyword(Keyword.OVERLOAD) && sa.usesTargeting()) {
            for (final SpellAbility other : sa.getHostCard().getSpellAbilities()) {
                if (other.isAlternativeCost(AlternativeCost.Overload) && removes(other)) {
                    other.setActivatingPlayer(ai);
                    if (worthIt(ai, other) && ComputerUtilCost.canPayCost(other, ai, false)) {
                        return false;
                    }
                }
            }
        }
        return null;
    }

    private static boolean removes(final SpellAbility sa) {
        return sa.getApi() == ApiType.Destroy || (sa.getApi() == ApiType.DealDamage && damage(sa) > 0)
                || (sa.getApi() == ApiType.ChangeZone && "Battlefield".equals(sa.getParam("Origin")));
    }

    private static int damage(final SpellAbility sa) {
        final String amount = sa.getParamOrDefault("NumDmg", "");
        return amount.matches("\\d{1,3}") ? Integer.parseInt(amount) : 0; // not X: that needs its own choice of X
    }

    private static boolean worthIt(final Player ai, final SpellAbility sa) {
        int theirs = 0, ours = 0, hit = 0;
        final CardCollection own = new CardCollection(), rival = new CardCollection();
        for (final Card c : AbilityUtils.getDefinedCards(sa.getHostCard(), sa.getParam("Defined"), sa)) {
            if (!c.isInPlay() || !goes(sa, c)) {
                continue;
            }
            if (c.getController().isOpponentOf(ai)) {
                theirs += worth(sa, c);
                hit++;
                rival.add(c);
            } else {
                ours += worth(sa, c);
                own.add(c);
            }
        }
        // one permanent is what the cheap version is for
        return hit >= 2 && theirs >= ours + 60 * sa.getPayCosts().getTotalMana().getCMC()
                && (own.isEmpty() || !forge.ai.ability.DestroyAllAi.leadsSafely(ai, ai.getOpponents(), own, rival, l -> l.stream().mapToInt(c -> worth(sa, c)).sum()));
    }

    private static boolean goes(final SpellAbility sa, final Card c) {
        if (sa.getApi() == ApiType.Destroy) {
            return !c.hasKeyword(Keyword.INDESTRUCTIBLE) && c.getShieldCount() == 0;
        }
        return sa.getApi() != ApiType.DealDamage || (c.isCreature() && !c.hasKeyword(Keyword.INDESTRUCTIBLE)
                && ComputerUtilCombat.getEnoughDamageToKill(c, damage(sa), sa.getHostCard(), false) <= damage(sa));
    }

    /** Creatures on evaluateCreature's scale, the rest near it; back to hand costs a turn, not the card. */
    private static int worth(final SpellAbility sa, final Card c) {
        final int value = c.isCreature() ? ComputerUtilCard.evaluateCreature(c) : c.isToken() ? 40 : 80 + 25 * c.getCMC();
        return "Hand".equals(sa.getParam("Destination")) && !c.isToken() ? value * 2 / 3 : value;
    }

    private static boolean goodMoment(final Player ai, final SpellAbility sa) {
        final PhaseHandler ph = ai.getGame().getPhaseHandler();
        if (!sa.getHostCard().isInstant()) {
            return true; // the first chance in its own turn: fewer blockers for its attack
        }
        if (!ai.getGame().getStack().isEmpty()) {
            return false;
        }
        final Combat combat = ai.getGame().getCombat();
        if (combat != null && ph.is(PhaseType.COMBAT_DECLARE_BLOCKERS) && ph.getPlayerTurn().isOpponentOf(ai)
                && ComputerUtilCombat.lifeInDanger(ai, combat)) {
            return true;
        }
        // the end of the turn before its own: their hands are full and they have no turn to play it all again first
        return ph.is(PhaseType.END_OF_TURN) && ph.getNextTurn() == ai;
    }
}
