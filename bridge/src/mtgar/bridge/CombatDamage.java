// mtg-ar bridge. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.apache.commons.lang3.StringUtils;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import forge.game.Game;
import forge.game.GameEntity;
import forge.game.GameObject;
import forge.game.ability.AbilityKey;
import forge.game.ability.AbilityUtils;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.keyword.Keyword;
import forge.game.player.Player;
import forge.game.replacement.ReplacementEffect;
import forge.game.replacement.ReplacementLayer;
import forge.game.replacement.ReplacementType;
import forge.game.spellability.SpellAbility;

/**
 * 0.3.3 (hunt batch 2 #15: 10 life, Gratuitous Violence, Craw Wurm attacks: "6 damage to you", then 12 and dead with Fog in
 * hand): what combat damage from an attacker really does to a player, from the same replacement effects Forge applies when it
 * is dealt (its DamageDone effects with their own zone, requirement, source and target checks), not from a list of card names:
 * doublers, triplers, "plus 2", "prevent 1 of that damage", Fog, protection, Pariah.
 *
 * Only a forecast: every effect is read, none is run. Amounts are worked out on a private copy of the effect's ability, so no
 * shield is used up, no question is asked and nothing triggers.
 *
 * A Hit has the damage to show and the damage that is sure. They are the same when every effect that applies is understood.
 * Where it can't be told (a "you may", a "next 3 damage" shield shared between attackers, a "next time" effect), `shown` is
 * the plain amount, as before, and `sure` the least that can arrive: only `sure` may be called lethal. When several effects
 * apply, the damaged player chooses their order (CR 616.1): the least they can make of it counts.
 */
final class CombatDamage {
    record Hit(int shown, int sure) {}
    /** Damage left on one path, and whether every effect on it was understood. */
    private record Left(int n, boolean exact) {}

    /** One damage replacement effect in force, with a private copy of its ability (made when first needed). */
    private static final class Rep {
        final ReplacementEffect re;
        private SpellAbility copy;
        Rep(ReplacementEffect re) { this.re = re; }
        SpellAbility ability(Map<AbilityKey, Object> params) {
            SpellAbility sa = re.getOverridingAbility();
            if (sa == null) return null;
            if (copy == null) copy = sa.copy(sa.getHostCard(), true);   // last-known-information copy: no new id, no view update
            copy.setReplacingObjects(AbilityKey.newMap());               // its own map (the copy shares the original's)
            re.setReplacingObjects(params, copy);
            return copy;
        }
    }

    private static final int MAX_STEPS = 4000;   // several effects apply in any order; more than this is "can't be told"
    private static final int MAX_TABLE = 40;     // tramplers: the damage for every amount up to this

    private final List<Rep> reps = new ArrayList<>();
    private boolean unreadable = false;
    private int steps;
    private int work;                         // effects looked at so far, over all calls
    private int limit = Integer.MAX_VALUE;    // of `work`: only the block screen has one (addToBlock)

    CombatDamage(Game game) {
        try {
            game.forEachCardInGame(c -> {
                for (ReplacementEffect re : c.getReplacementEffects()) {
                    if (re.getMode() == ReplacementType.DamageDone && re.getLayer() == ReplacementLayer.Other
                            && re.zonesCheck(game.getZoneOf(c)) && re.requirementsCheck(game)) reps.add(new Rep(re));
                }
                return true;
            });
        } catch (RuntimeException e) {
            unreadable = true;
        }
    }

    /** What n combat damage assigned by this attacker to this player (or creature: addToBlock) comes to. */
    Hit hit(Card attacker, GameEntity target, int n) {
        if (n <= 0) return new Hit(0, 0);
        if (unreadable) return new Hit(n, 0);
        if (reps.isEmpty()) return new Hit(n, n);
        try {
            steps = 0;
            Left l = left(attacker, target, n, !attacker.canDamagePrevented(true), new java.util.BitSet(), new HashMap<>());
            return l.exact ? new Hit(l.n, l.n) : new Hit(n, l.n);
        } catch (RuntimeException e) {
            return new Hit(n, 0);
        }
    }

    private Left left(Card attacker, GameEntity target, int n, boolean cantPrevent, java.util.BitSet used, Map<List<Object>, Left> memo) {
        if (n <= 0) return new Left(0, true);
        List<Object> key = List.of(n, used.clone());
        Left known = memo.get(key);
        if (known != null) return known;
        int min = Integer.MAX_VALUE;
        boolean exact = true;
        for (int i = 0; i < reps.size(); i++) {
            if (used.get(i)) continue;
            if (++work > limit) throw new IllegalStateException("too many damage effects for one block question");
            Map<AbilityKey, Object> params = AbilityKey.mapFromAffected(target);
            params.put(AbilityKey.DamageSource, attacker);
            params.put(AbilityKey.DamageAmount, n);
            params.put(AbilityKey.IsCombat, true);
            params.put(AbilityKey.NoPreventDamage, cantPrevent);
            if (!reps.get(i).re.canReplace(params)) {
                if (blockDecides(reps.get(i).re, attacker, target)) { min = 0; exact = false; }
                continue;
            }
            if (++steps > MAX_STEPS) throw new IllegalStateException("too many damage effects to forecast");
            Left step = step(reps.get(i), params, target, n, cantPrevent);
            if (reps.get(i).re.hasParam("Optional") && step.n != n) step = new Left(step.n, false);   // "you may": either way
            used.set(i);
            Left rest = left(attacker, target, step.n, cantPrevent, used, memo);
            min = Math.min(min, rest.n);
            exact &= step.exact && rest.exact;
            if (!step.exact && step.n > n) min = Math.min(min, left(attacker, target, n, cantPrevent, used, memo).n);   // it may not double: "the next time", "you may"
            used.clear(i);
        }
        Left l = min == Integer.MAX_VALUE ? new Left(n, true) : new Left(min, exact);
        memo.put(key, l);
        return l;
    }

    /**
     * 0.3.3 (hunt BL10: Veteran Bodyguard takes the damage of unblocked creatures, and the block screen said LETHAL): while you
     * choose blocks Forge calls no attacker blocked or unblocked yet, so such an effect applies to none: it can't be told.
     */
    private static boolean blockDecides(ReplacementEffect re, Card attacker, GameEntity target) {
        if (!re.getParamOrDefault("ValidSource", "").contains("blocked") || !re.matchesValidParam("ValidTarget", target)) return false;
        forge.game.combat.Combat combat = attacker.getGame().getCombat();
        forge.game.combat.AttackingBand band = combat == null ? null : combat.getBandOfAttacker(attacker);
        return band != null && band.isBlocked() == null;
    }

    /** What one effect leaves of n damage to the target, as ReplacementHandler.executeReplacement and the effect would do it. */
    private static Left step(Rep rep, Map<AbilityKey, Object> params, GameEntity target, int n, boolean cantPrevent) {
        ReplacementEffect re = rep.re;
        boolean prevent = "True".equals(re.getParam("Prevent"));
        if ((prevent || re.hasParam("PreventionEffect")) && cantPrevent) return new Left(n, true);
        if (prevent) return new Left(0, true);
        SpellAbility sa = rep.ability(params);
        if (sa == null) return new Left(0, !re.hasParam("ReplaceWith") && !re.hasParam("ReplacementResult"));
        Card host = sa.getHostCard();
        ApiType api = sa.getApi();
        boolean plain = sa.getSubAbility() == null;   // a further part may use the effect up ("the next time")
        if (api == ApiType.ReplaceEffect) {
            String what = sa.getParam("VarName"), value = sa.getParam("VarValue");
            if ("DamageAmount".equals(what)) return new Left(Math.max(0, AbilityUtils.calculateAmount(host, value, sa)), plain);
            if ("Affected".equals(what)) {            // dealt to something else instead (Pariah)
                List<? extends GameObject> to = AbilityUtils.getDefinedObjects(host, value, sa);
                return to.isEmpty() || to.get(0) == target ? new Left(n, true) : new Left(0, plain);
            }
            return new Left(0, false);
        }
        if (api == ApiType.ReplaceDamage) {
            String amount = sa.getParamOrDefault("Amount", "1");
            int less = Math.max(0, AbilityUtils.calculateAmount(host, amount, sa));
            boolean shield = "NextN".equals(re.getParam("PreventionEffect"))
                    || !StringUtils.isNumeric(amount) && (host.getSVar(amount).startsWith("Number$") || sa.getSVar(amount).startsWith("Number$"));
            return new Left(Math.max(0, n - less), plain && !shield);
        }
        if (api == ApiType.ReplaceSplitDamage)        // part of it goes elsewhere: a shield, used up as it goes
            return new Left(Math.max(0, n - Math.max(0, AbilityUtils.calculateAmount(host, sa.getParamOrDefault("VarName", "1"), sa))), false);
        // something else happens instead of the damage; from an effect without a card it is mostly "the next time" (Circle of Protection)
        return new Left(0, !host.isImmutable());
    }

    /**
     * For the block screen, on an attacker of the viewer: "hitPower" when it assigns something else than its power (Doran, "assigns
     * no combat damage"), and "hits" when an effect changes its damage: [[assigned, shown, sure], ...], the full amount and, for a
     * trampler, every smaller one (the excess over its blockers).
     */
    void addTo(JsonObject json, Card attacker, Player target) {
        int full = Math.max(0, attacker.getNetCombatDamage());
        if (full != Math.max(0, attacker.getNetPower())) json.addProperty("hitPower", full);
        if (full == 0 || reps.isEmpty() && !unreadable) return;
        JsonArray hits = new JsonArray();
        boolean changed = false;
        for (int n = attacker.hasKeyword(Keyword.TRAMPLE) ? 1 : full; n <= full; n = n == MAX_TABLE && n < full ? full : n + 1) {
            Hit h = hit(attacker, target, n);
            changed |= h.shown != n || h.sure != n;
            JsonArray row = new JsonArray();
            row.add(n);
            row.add(h.shown);
            row.add(h.sure);
            hits.add(row);
        }
        if (changed) json.add("hits", hits);
    }

    /**
     * 0.3.3 (block screen, "who dies": it ignored doublers, protection and prevention): on a block option (one attacker, one
     * blocker), what the full combat damage of each comes to when dealt to the other, as [assigned, shown, sure] (see hits):
     * "hitBlocker" from the attacker, "hitAttacker" from the blocker. Only when that isn't simply its power.
     * One object serves one block question, with one limit for all its pairs: past it nothing more is sent, and the table counts
     * power as before (a big board with several damage effects would otherwise hold up the question).
     */
    void addToBlock(JsonObject option, Card attacker, Card blocker) {
        limit = MAX_BLOCK_WORK;
        JsonArray one = pair(attacker, blocker), two = pair(blocker, attacker);
        if (work > limit) return;   // reached in this pair or an earlier one: this pair isn't worked out
        if (one != null) option.add("hitBlocker", one);
        if (two != null) option.add("hitAttacker", two);
    }

    static final int MAX_BLOCK_WORK = 50_000;

    /** Effects looked at so far (tests). */
    int work() { return work; }

    private JsonArray pair(Card from, Card to) {
        if (work > limit) return null;
        int n = Math.max(0, from.getNetCombatDamage());
        Hit h = hit(from, to, n);
        if (h.shown == n && h.sure == n && n == Math.max(0, from.getNetPower())) return null;
        JsonArray row = new JsonArray();
        row.add(n);
        row.add(h.shown);
        row.add(h.sure);
        return row;
    }
}
