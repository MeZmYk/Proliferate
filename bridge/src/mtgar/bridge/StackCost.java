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

    /**
     * The keywords that statics applying only on the stack (AffectedZone$ Stack: Witherbloom's affinity, Chief Engineer's
     * convoke, Archway of Innovation's improvise...) would give this spell in hand once it is cast; empty if none. 0.3.3:
     * 92 such scripts; 30 change how a spell can be paid (Affinity 9, Convoke 14, Improvise 4, Delve, Emerge, Assist).
     */
    static java.util.List<String> grantsOnStack(SpellAbility sa, Player player) {
        java.util.List<String> out = new java.util.ArrayList<>();
        try {
            Card card = sa.getHostCard();
            if (card == null || !sa.isSpell() || card.isInZone(ZoneType.Stack) || player == null) return out;
            for (Card src : player.getGame().getCardsIn(java.util.List.of(ZoneType.Battlefield, ZoneType.Command))) {
                for (StaticAbility st : src.getStaticAbilities()) {
                    if (!st.checkMode(StaticAbilityMode.Continuous) || st.isSuppressed()) continue;
                    String zone = st.getParam("AffectedZone"), kw = st.getParam("AddKeyword"), affected = st.getParam("Affected");
                    if (zone == null || !zone.contains("Stack") || kw == null || affected == null) continue;
                    if (!affects(affected, card, src, player)) continue;
                    for (String k : kw.split(" & ")) out.add(k.trim() + "\u0000" + src.getId());
                }
            }
        } catch (RuntimeException e) {
            // only a hint
        }
        return out;
    }

    static int affinityOnStack(SpellAbility sa, Player player) {
        try {
            int total = 0;
            for (String g : grantsOnStack(sa, player)) {
                String k = g.substring(0, g.indexOf('\u0000'));
                if (!k.startsWith("Affinity:")) continue;
                Card src = player.getGame().findById(Integer.parseInt(g.substring(g.indexOf('\u0000') + 1)));
                String type = k.substring("Affinity:".length());
                total += CardLists.getValidCards(player.getCardsIn(ZoneType.Battlefield), type, player, src, null).size();
            }
            return total;
        } catch (RuntimeException e) {
            return 0;   // only a hint for "can you afford it": never let it break a priority
        }
    }

    /** Convoke, improvise, delve, emerge or assist granted on the stack: other ways to pay we don't count, so "maybe". */
    static boolean otherWaysOnStack(SpellAbility sa, Player player) {
        for (String g : grantsOnStack(sa, player)) {
            String k = g.substring(0, g.indexOf('\u0000'));
            if (k.equals("Convoke") || k.equals("Improvise") || k.equals("Delve") || k.startsWith("Emerge") || k.equals("Assist")) return true;
        }
        return false;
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
