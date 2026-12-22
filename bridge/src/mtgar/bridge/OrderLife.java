// 0.3.3 (hunt batch 2 #23). Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
package mtgar.bridge;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import forge.game.ability.AbilityUtils;
import forge.game.ability.ApiType;
import forge.game.player.Player;
import forge.game.spellability.AbilitySub;
import forge.game.spellability.SpellAbility;

/**
 * 0.3.3 (hunt batch 2 #23: at 1 life the table put Phyrexian Arena ahead of Fountain of Renewal, "order can't matter", and
 * you died): what simultaneous triggers do to life totals, for the "lifeOrder" field of their order question. The table
 * orders life / draw triggers by itself only when the field is absent.
 */
final class OrderLife {
    private OrderLife() {}

    /** One trigger's life changes: how much each player loses (at most) and who gains. */
    private record Change(Map<Player, Integer> loses, List<Player> gains) {}

    /**
     * "lethal" = what the triggers take could bring you to 0 before the rest resolves, or one of them could kill a player
     * another one gives life to; null otherwise (or for a trigger whose effect can't be read before it resolves: nothing is
     * claimed about it). Loss and gain at a healthy life total don't ask: Phyrexian Arena with Fountain of Renewal would ask
     * at every upkeep; the table then puts the gain first.
     */
    static String of(List<SpellAbility> triggers, Player me) {
        List<Change> all = new ArrayList<>();
        for (SpellAbility sa : triggers) {
            Change c = new Change(new HashMap<>(), new ArrayList<>());
            try {
                walk(sa, me, c, 0);
            } catch (RuntimeException e) {
                // only a hint: what was read so far counts
            }
            all.add(c);
        }
        Map<Player, Integer> total = new HashMap<>();
        for (Change c : all) c.loses().forEach((p, n) -> total.merge(p, n, Integer::sum));
        for (var e : total.entrySet()) {
            Player p = e.getKey();
            if (!p.canLoseLife()) continue;
            boolean mine = p.equals(me), kills = e.getValue() >= p.getLife(), mixed = false;
            for (Change a : all) for (Change b : all) mixed |= a != b && a.loses().containsKey(p) && b.gains().contains(p);
            if (kills && (mine || mixed)) return "lethal";
        }
        return null;
    }

    private static void walk(SpellAbility sa, Player me, Change c, int depth) {
        if (sa == null || depth > 20) return;
        if (sa.getApi() == ApiType.LoseLife) {
            int n = amount(sa);
            // a target is chosen later: "target player loses 1 life" is meant for someone else
            if (n > 0 && !sa.usesTargeting()) for (Player p : players(sa)) c.loses().merge(p, n, Integer::sum);
        } else if (sa.getApi() == ApiType.GainLife) {
            // whatever the amount says now: "life equal to the life lost this way" is 0 until it resolves
            if (sa.usesTargeting()) c.gains().add(me); else c.gains().addAll(players(sa));
        }
        for (SpellAbility a : sa.getAdditionalAbilities().values()) walk(a, me, c, depth + 1);
        for (List<AbilitySub> l : sa.getAdditionalAbilityLists().values()) for (AbilitySub a : l) walk(a, me, c, depth + 1);
        walk(sa.getSubAbility(), me, c, depth + 1);
    }

    private static java.util.Collection<Player> players(SpellAbility sa) {
        return AbilityUtils.getDefinedPlayers(sa.getHostCard(), sa.getParamOrDefault("Defined", "You"), sa);
    }

    private static int amount(SpellAbility sa) {
        return AbilityUtils.calculateAmount(sa.getHostCard(), sa.getParam("LifeAmount"), sa);
    }
}
