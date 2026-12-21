// mtg-ar bridge. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import forge.game.card.Card;
import forge.game.card.CardLists;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.staticability.StaticAbility;
import forge.game.staticability.StaticAbilityMode;
import forge.game.zone.ZoneType;

/**
 * 0.3.3 (a player's report: "didn't ... recognize the affinity from my Witherbloom, The Balancer that would have reduced the
 * cost down to one green"). Some permanents change a spell's cost only once it is on the stack: Witherbloom, the Balancer
 * ("Instant and sorcery spells you cast have affinity for creatures": Forge script AffectedZone$ Stack). Forge's
 * affordability test looks at the card in hand, where the keyword isn't there yet, so Heroic Intervention ({1}{G}, three
 * creatures out) counted as {1}{G} instead of {G}. Casting it was always right (the spell is on the stack while it is paid);
 * only our "can you afford it" answer was wrong, and stops and the "can't pay yet" label follow that answer.
 *
 * affinityOnStack: the generic mana that such stack-only Affinity grants would take off this spell, 0 if none.
 */
final class StackCost {
    private StackCost() {}

    static int affinityOnStack(SpellAbility sa, Player player) {
        try {
            Card card = sa.getHostCard();
            if (card == null || !sa.isSpell() || card.isInZone(ZoneType.Stack) || player == null) return 0;
            int total = 0;
            for (Card src : player.getGame().getCardsIn(java.util.List.of(ZoneType.Battlefield, ZoneType.Command))) {
                for (StaticAbility st : src.getStaticAbilities()) {
                    if (!st.checkMode(StaticAbilityMode.Continuous) || st.isSuppressed()) continue;
                    String zone = st.getParam("AffectedZone"), kw = st.getParam("AddKeyword"), affected = st.getParam("Affected");
                    if (zone == null || !zone.contains("Stack") || kw == null || affected == null) continue;
                    if (!affects(affected, card, src, player)) continue;
                    for (String k : kw.split(" & ")) {
                        if (!k.startsWith("Affinity:")) continue;
                        String type = k.substring("Affinity:".length());
                        total += CardLists.getValidCards(player.getCardsIn(ZoneType.Battlefield), type, player, src, st).size();
                    }
                }
            }
            return total;
        } catch (RuntimeException e) {
            return 0;   // only a hint for "can you afford it": never let it break a priority
        }
    }

    /**
     * Does "Affected$ Instant.wasCastByYou,Sorcery.wasCastByYou" (as it will read on the stack) cover this card in hand?
     * The type part must match; "...ByYou" / "YouCtrl" / "YouOwn" parts need the static's controller to be this player.
     */
    static boolean affects(String affected, Card card, Card src, Player player) {
        for (String part : affected.split(",")) {
            int dot = part.indexOf('.');
            String type = (dot < 0 ? part : part.substring(0, dot)).trim();
            String rest = dot < 0 ? "" : part.substring(dot + 1);
            boolean typeOk = type.equals("Card") || type.equals("Spell") || card.getType().hasStringType(type)
                    || (type.equals("Permanent") && card.isPermanent());
            if (!typeOk) continue;
            boolean mine = rest.contains("ByYou") || rest.contains("YouCtrl") || rest.contains("YouOwn");
            if (mine && src.getController() != player) continue;
            if (rest.contains("ByOpp") || rest.contains("OppCtrl")) { if (src.getController() == player) continue; }
            return true;
        }
        return false;
    }

    /**
     * 0.3.3 (GitHub issue #3): with K'rrik, Son of Yawgmoth ("For each {B} in a cost, you may pay 2 life rather than pay that
     * mana": Forge keyword PayLifeInsteadOf:B on the player) how many {B} of this spell's cost life can pay (2 life each,
     * never down to 0), 0 if none.
     */
    static int lifeInsteadOfBlack(SpellAbility sa, Player player) {
        try {
            if (player == null || !player.hasKeyword("PayLifeInsteadOf:B") || sa.getPayCosts() == null || !sa.getPayCosts().hasManaCost()) return 0;
            int blacks = 0;
            for (forge.card.mana.ManaCostShard sh : sa.getPayCosts().getTotalMana()) if (sh == forge.card.mana.ManaCostShard.BLACK) blacks++;
            int byLife = Math.max(0, (player.getLife() - 1) / 2);
            if (!player.canPayLife(2, false, sa)) return 0;
            return Math.min(blacks, byLife);
        } catch (RuntimeException e) {
            return 0;
        }
    }
}
