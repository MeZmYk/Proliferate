// 0.3.3 (hunt batch 2 #23). Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
package mtgar.bridge;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import forge.game.Game;
import forge.game.ability.AbilityKey;
import forge.game.ability.AbilityUtils;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.replacement.ReplacementEffect;
import forge.game.replacement.ReplacementLayer;
import forge.game.replacement.ReplacementType;
import forge.game.spellability.AbilitySub;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;

/**
 * 0.3.3 (hunt batch 2 #23: at 1 life the table put Phyrexian Arena ahead of Fountain of Renewal, "order can't matter", and
 * you died): what simultaneous triggers do to life totals, for the "lifeOrder" field of their order question. The table
 * orders life / draw triggers by itself only when the field is absent.
 */
final class OrderLife {
    private OrderLife() {}

    /** The last error inside this check. In a game it costs nobody the question; the tests fail on it (LiveTests.run). */
    static volatile RuntimeException failed;

    /**
     * One trigger's life changes: how much each player loses (at most) and who gains; mine: the cards you draw, the life you gain.
     * The rest is for the player's eyes (mark), where a guess may not stand: said, gained: who loses and gains; exact: are both
     * numbers of mine certain; events: what it does that something in play could answer; told[0]: false when it does more to life
     * totals, or may, than said and gained say. Only filled with eyes: the check for danger must not fail over the words.
     */
    private record Change(Map<Player, Integer> loses, List<Player> gains, int[] mine, Map<Player, Said> said, Map<Player, Boolean> gained,
                          boolean[] exact, List<Event> events, boolean[] told, boolean eyes) {
        Change(boolean eyes) { this(new HashMap<>(), new ArrayList<>(), new int[2], new HashMap<>(), new HashMap<>(), new boolean[] { true, true }, new ArrayList<>(), new boolean[] { true }, eyes); }

        void say(Player p, int n, boolean known, boolean sure) {
            if (p.canLoseLife()) said.computeIfAbsent(p, x -> new Said()).add(n, known && n > 0, sure);
        }
    }

    /** This player draws, gains or loses this much. */
    private record Event(TriggerType type, Player who, int amount) {}

    /** What mark says a player loses. known: the number is certain; sure: it surely happens (no "you may", no "unless"). */
    private static final class Said {
        int n;
        boolean known = true, sure, any;

        void add(int more, boolean k, boolean s) {
            known &= k && (!any || s == sure);
            sure |= s;
            any = true;
            n += more;
        }

        String words(String who) {
            boolean you = who.equals("You");   // the name of a seat, not the reader's place
            return who + (sure ? you ? " lose " : " loses " : " may lose ") + (known ? n : "life");
        }
    }

    /** What an option of a deadly order says about life; sure = false: that isn't all, or not certain. */
    record Life(String words, boolean sure) {}

    static final Life NOT_KNOWN = new Life("life change not known", false);

    private static final int UNKNOWN = 5;   // a loss whose amount can't be read yet counts as this much: marked only when that could kill

    /**
     * "lethal" = what the triggers take could bring you to 0 before the rest resolves, or one of them could kill a player
     * another one gives life to; null otherwise (or for a trigger whose effect can't be read before it resolves: nothing is
     * claimed about it). Loss and gain at a healthy life total don't ask: Phyrexian Arena with Fountain of Renewal would ask
     * at every upkeep; the table then puts the gain first.
     */
    static String of(List<SpellAbility> triggers, Player me) { return inDanger(triggers, me).isEmpty() ? null : "lethal"; }

    /** 0.3.3 (J-23): does this order question say that the wrong order could kill a player? Then no earlier order answers it. */
    static boolean lethal(com.google.gson.JsonObject q) { return q != null && q.has("lifeOrder") && "lethal".equals(q.get("lifeOrder").getAsString()); }

    /** The players a wrong order could kill. */
    static java.util.Set<Player> inDanger(List<SpellAbility> triggers, Player me) {
        java.util.Set<Player> out = new java.util.HashSet<>();
        List<Change> all = new ArrayList<>();
        RuntimeException before = failed;
        for (SpellAbility sa : triggers) {
            Change c = new Change(false);
            try {
                walk(sa, me, c, 0, true);
                setsOff(sa, me, c);
            } catch (RuntimeException e) {
                failed = new RuntimeException(e);   // what was read so far counts; a new one, as Java can throw the same object twice
            }
            all.add(c);
        }
        if (failed != before) out.add(me);   // 0.3.3: a trigger that can't be read, or a card that answers one (taken), isn't harmless: the player chooses the order
        Map<Player, Integer> total = new HashMap<>();
        for (Change c : all) c.loses().forEach((p, n) -> total.merge(p, n, Integer::sum));
        for (Player p : me.getGame().getPlayers()) {
            // 0.3.3 (reading): a team with one life total pays for all its members; who can't lose (Platinum Angel) isn't in danger
            var team = p.getSharedTeam();
            int loses = 0;
            for (Player t : team) loses += total.getOrDefault(t, 0);
            if (loses < Math.max(1, p.getLife()) || !p.canLoseLife() || team.anyMatch(t -> t.cantLoseCheck(forge.game.player.GameLossReason.LifeReachedZero))) continue;
            boolean mixed = false;
            for (Change a : all) for (Change b : all) mixed |= a != b && team.anyMatch(a.loses()::containsKey) && team.anyMatch(b.gains()::contains);
            if (p.equals(me) || mixed) out.add(p);
        }
        return out;
    }

    /**
     * 0.3.3 (reading, J-33: Spiteful Visions after a Wheel, both players at 2 life: fourteen triggers that read the same, though
     * their order decides who dies first): what this trigger does to life totals, for the "life" field of its option: "Alice loses
     * 1, Bob gains life", "no life change". Not sure ("lifeNotSure") when an amount is only counted when it resolves, something
     * in play may change or answer it, it needn't happen, a target is chosen later, or this check can't read the effect. Never
     * Forge's own words for what set the trigger off: they can name a card the player doesn't know.
     */
    static Life mark(SpellAbility sa, Player me) {
        Change c = new Change(true);
        try {
            walk(sa, me, c, 0, sa.getTrigger() == null || sa.getTrigger().getMapParams().keySet().stream().noneMatch(k -> k.matches("OptionalDecider|IsPresent.*|CheckSVar.*|LifeTotal.*|Condition.*"
                    + "|Metalcraft|Delirium|Threshold|Hellbent|Bloodthirst|FatefulHour|Monarch|Revolt|Blessing|EnduringStory|DayTime")));   // an "if" is looked at again when it resolves
            setsOff(sa, me, c);
            for (Event e : c.events()) if (c.told()[0] && answered(e, me)) c.told()[0] = false;
        } catch (RuntimeException e) {
            failed = e;
            return NOT_KNOWN;
        }
        boolean sure = c.told()[0];
        List<String> out = new ArrayList<>();
        for (Player p : me.getGame().getPlayers()) {
            Said s = c.said().get(p);
            if (s != null) { out.add(s.words(p.getName())); sure &= s.known && s.sure; }
            if (!c.gained().containsKey(p) || !p.canGainLife()) continue;
            if (!p.equals(me) && insteadOfGain(p, 1, sa) != null) { sure = false; continue; }
            out.add(p.getName() + (!c.gained().get(p) ? " may gain life" : p.getName().equals("You") ? " gain life" : " gains life"));
            sure &= c.gained().get(p);
        }
        return out.isEmpty() ? sure ? new Life("no life change", true) : NOT_KNOWN : new Life(String.join(", ", out), sure);
    }

    /** sure: nothing on the way here is optional, conditional or one of several choices. */
    private static void walk(SpellAbility sa, Player me, Change c, int depth, boolean sure) {
        if (sa == null) return;
        if (depth > 20) { c.told()[0] = false; return; }
        SpellAbility own = sa instanceof forge.game.trigger.WrappedAbility w ? w.getWrappedAbility() : sa;
        if (own.getMapParams().keySet().stream().anyMatch(OrderLife::open)) sure = false;
        if (c.eyes() && (own.hasParam("UnlessCost") || !readable(own, me))) c.told()[0] = false;
        if (sa.getApi() == ApiType.LoseLife) {
            int n = amount(sa);
            // a target is chosen later: "target player loses 1 life" is meant for someone else
            if (n > 0 && !sa.usesTargeting()) for (Player p : players(sa)) c.loses().merge(p, n, Integer::sum);
            if (c.eyes() && !sa.usesTargeting()) for (Player p : players(sa)) { c.say(p, n, fixed(sa) && !changed(sa, p, n), sure); c.events().add(new Event(TriggerType.LifeLost, p, Math.max(1, n))); }
        } else if (sa.getApi() == ApiType.GainLife) {
            // whatever the amount says now: "life equal to the life lost this way" is 0 until it resolves
            if (sa.usesTargeting()) c.gains().add(me); else c.gains().addAll(players(sa));
            int n = amount(sa);
            if (sa.usesTargeting() || players(sa).contains(me)) { c.mine()[1] += n > 0 ? n : UNKNOWN; c.exact()[1] &= n > 0 && fixed(sa) && sure && !sa.usesTargeting(); }
            if (c.eyes() && !sa.usesTargeting()) for (Player p : players(sa)) { c.gained().merge(p, sure, Boolean::logicalOr); c.events().add(new Event(TriggerType.LifeGained, p, Math.max(1, n))); }
            // "gains life" has no number: two that differ in it would look the same
            c.told()[0] &= sa.getParamOrDefault("LifeAmount", "1").matches("\\d+");
        } else if (damage(sa) && !sa.usesTargeting()) {
            int n = amount(sa);
            if (n > 0) for (Player p : players(sa)) c.loses().merge(p, n, Integer::sum);
            if (c.eyes() && !poison(sa)) for (Player p : players(sa)) {
                boolean same = !changed(sa, p, n);
                c.say(p, n, fixed(sa) && same, sure && same);
                c.events().add(new Event(TriggerType.LifeLost, p, Math.max(1, n)));
            }
        } else if (sa.getApi() == ApiType.Draw && !sa.usesTargeting() && players(sa).contains(me)) {
            c.mine()[0] += Math.max(1, amount(sa));
            c.exact()[0] &= fixed(sa) && sure;
        }
        if (c.eyes() && sa.getApi() == ApiType.Draw && !sa.usesTargeting()) for (Player p : players(sa)) c.events().add(new Event(TriggerType.Drawn, p, fixed(sa) ? Math.max(1, amount(sa)) : 40));
        for (SpellAbility a : sa.getAdditionalAbilities().values()) walk(a, me, c, depth + 1, false);
        for (List<AbilitySub> l : sa.getAdditionalAbilityLists().values()) for (AbilitySub a : l) walk(a, me, c, depth + 1, false);
        walk(sa.getSubAbility(), me, c, depth + 1, sure);
    }

    /** A script parameter that says the effect needn't happen. */
    private static boolean open(String param) { return param.startsWith("Condition") || param.startsWith("Unless") || param.startsWith("Optional"); }

    /**
     * Does mark know all that this one effect does to life totals? Its own part is read by walk; false when who it hits is chosen or
     * known later, when it is an effect that isn't on this list, or when a card in play may answer what it does with life.
     */
    private static boolean readable(SpellAbility sa, Player me) {
        ApiType api = sa.getApi();
        if (api == null) return false;
        switch (api) {
            case LoseLife, GainLife: return !sa.usesTargeting() && !players(sa).isEmpty();
            case DealDamage, DamageAll:
                // to creatures (they may die), or to players and their creatures; "deals damage" is answered too, and lifelink gains
                return damage(sa) && !sa.usesTargeting() && !players(sa).isEmpty() && !sa.hasParam("ValidCards")
                        && !sa.getHostCard().hasKeyword(forge.game.keyword.Keyword.LIFELINK) && !sa.hasParam("DamageSource") && !listens(me, "Damage.*|DealtDamage.*|ExcessDamage.*");
            case Draw: return !sa.usesTargeting() && !players(sa).isEmpty() && !replaced(me, ReplacementType.Draw, ReplacementType.DrawCards);
            case Cleanup, Mana, Animate: return true;
            case Pump, PumpAll: return sa.getParamOrDefault("NumDef", "0").matches("\\+?\\d+") || !listens(me, LEAVES);
            case PutCounter, PutCounterAll: return !listens(me, "Counter.*") && (!sa.getParamOrDefault("CounterType", "").matches("(?i).*M1.*|Any.*|") || !listens(me, LEAVES));
            case Tap, TapAll, Untap, UntapAll: return !listens(me, "Tap.*|Untap.*");
            case Scry: return !listens(me, "Scry");
            case Mill, Surveil: return !listens(me, "Milled.*|Surveil|" + LEAVES);
            case Token: return !listens(me, "Token.*|" + LEAVES) && plainToken(sa);
            default: return false;
        }
    }

    private static final String LEAVES = "ChangesZone.*|Destroyed|Sacrificed.*|Exiled";

    /** Something in play triggers on one of these events (whoever's it is), and does something to life totals. */
    private static boolean listens(Player me, String modes) {
        for (Card host : me.getGame().getCardsIn(List.of(ZoneType.Battlefield, ZoneType.Command, ZoneType.Graveyard))) for (Trigger t : host.getTriggers())
            if (t.getMode().name().matches(modes) && !"True".equals(t.getParam("CombatDamage")) && !t.isSuppressed() && t.zonesCheck(host.getZone()) && touchesLife(t.ensureAbility(), 0)) return true;
        return false;
    }

    /** Is there an effect here that may change a life total? */
    private static boolean touchesLife(SpellAbility sa, int depth) {
        if (sa == null) return false;
        if (depth > 20 || sa.getApi() == null || sa.getApi().name().matches(".*(Life|Damage|Fight).*")) return true;
        for (SpellAbility a : sa.getAdditionalAbilities().values()) if (touchesLife(a, depth + 1)) return true;
        for (List<AbilitySub> l : sa.getAdditionalAbilityLists().values()) for (AbilitySub a : l) if (touchesLife(a, depth + 1)) return true;
        return touchesLife(sa.getSubAbility(), depth + 1);
    }

    private static boolean replaced(Player me, ReplacementType... types) {
        for (Card c : me.getGame().getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES)) for (ReplacementEffect re : c.getReplacementEffects())
            if (List.of(types).contains(re.getMode()) && re.zonesCheck(me.getGame().getZoneOf(c)) && re.requirementsCheck(me.getGame())) return true;
        return false;
    }

    /** The token has no trigger of its own ("when this enters, you gain 1 life"). */
    private static boolean plainToken(SpellAbility sa) {
        if (!sa.hasParam("TokenScript")) return false;
        for (String s : sa.getParam("TokenScript").split(",")) {
            var token = forge.StaticData.instance().getAllTokens().getToken(s.trim());
            if (token == null || token.getRules().getMainPart().getTriggers().iterator().hasNext()) return false;
        }
        return true;
    }

    /** Does a trigger answer this draw, gain or loss with a life change that setsOff doesn't count (it counts what you lose to yours)? */
    private static boolean answered(Event e, Player me) {
        for (Card host : me.getGame().getCardsIn(List.of(ZoneType.Battlefield, ZoneType.Command, ZoneType.Graveyard))) for (Trigger t : host.getTriggers()) {
            boolean all = e.type() == TriggerType.LifeLost && t.getMode() == TriggerType.LifeLostAll;
            if (t.getMode() != e.type() && !all || t.isSuppressed() || !t.zonesCheck(host.getZone()) || !touchesLife(t.ensureAbility(), 0)) continue;
            if (all) return true;
            boolean hears = false;
            Map<AbilityKey, Object> m = null;
            for (int i = 1; i <= (e.type() == TriggerType.Drawn ? Math.min(e.amount(), 40) : 1) && !hears; i++) {
                m = event(e.who(), standIn(e.who()), e.type() == TriggerType.Drawn ? e.who().getNumDrawnThisTurn() + i : 1, e.amount());
                hears = t.requirementsCheck(me.getGame()) && t.performTest(m);
            }
            if (!hears) continue;
            if (!e.who().equals(me) || host.isInZone(ZoneType.Graveyard)) return true;
            SpellAbility sa = t.ensureAbility().copy(host, host.getController(), true);
            sa.setTriggeringObjects(t.buildTriggeringObjects(m));
            for (SpellAbility x = sa; x != null; x = x.getSubAbility()) {
                boolean counted = (x.getApi() == ApiType.LoseLife || damage(x)) && !x.usesTargeting() && List.copyOf(players(x)).equals(List.of(me)) && !x.getHostCard().hasKeyword(forge.game.keyword.Keyword.LIFELINK);
                if (!counted && (x.getApi() == null || x.getApi().name().matches(".*(Life|Damage|Fight).*") || !x.getAdditionalAbilities().isEmpty() || !x.getAdditionalAbilityLists().isEmpty())) return true;
            }
        }
        return false;
    }

    /** Is the amount a number, or what the event itself was ("that much")? Everything else is counted when it resolves. */
    private static boolean fixed(SpellAbility sa) {
        String n = sa.getParamOrDefault(amountKey(sa), "1");
        return n.matches("\\d+") || sa.getSVar(n).matches("(TriggerCount|Number)\\$.*");
    }

    /** Damage of a source with infect is poison counters, not life. */
    private static boolean poison(SpellAbility sa) { return sa.getHostCard().hasKeyword(forge.game.keyword.Keyword.INFECT); }

    /** Does something in play prevent, double or otherwise change this loss of life (Furnace of Rath, Worship, a shield)? */
    private static boolean changed(SpellAbility sa, Player p, int n) {
        boolean damage = damage(sa);
        Map<AbilityKey, Object> hit = AbilityKey.mapFromAffected(p), loss = AbilityKey.mapFromAffected(p);
        hit.put(AbilityKey.DamageSource, sa.getHostCard());
        hit.put(AbilityKey.Cause, sa);
        hit.put(AbilityKey.IsCombat, false);
        hit.put(AbilityKey.DamageAmount, n);
        loss.put(AbilityKey.IsDamage, damage);
        loss.put(AbilityKey.Amount, n);
        for (Card c : p.getGame().getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES)) for (ReplacementEffect re : c.getReplacementEffects()) {
            boolean here = damage && re.getMode() == ReplacementType.DamageDone;
            if (!here && re.getMode() != ReplacementType.LifeReduced || !re.zonesCheck(p.getGame().getZoneOf(c)) || !re.requirementsCheck(p.getGame())) continue;
            if (re.canReplace(here ? hit : loss)) return true;
        }
        return false;
    }

    /** Damage to players that are known (or targeted): "to you", "to each player" (Plague Spitter). */
    private static boolean damage(SpellAbility sa) {
        return sa.getApi() == ApiType.DealDamage && (sa.hasParam("Defined") || sa.usesTargeting()) || sa.getApi() == ApiType.DamageAll && sa.hasParam("ValidPlayers");
    }

    private static java.util.Collection<Player> players(SpellAbility sa) {
        if (sa.getApi() == ApiType.DamageAll) {
            List<Player> l = new ArrayList<>();
            for (Player p : sa.getHostCard().getGame().getPlayers())
                if (p.isValid(sa.getParam("ValidPlayers").split(","), sa.getHostCard().getController(), sa.getHostCard(), sa)) l.add(p);
            return l;
        }
        return AbilityUtils.getDefinedPlayers(sa.getHostCard(), sa.getParamOrDefault("Defined", "You"), sa);
    }

    private static int amount(SpellAbility sa) {
        return AbilityUtils.calculateAmount(sa.getHostCard(), sa.getParamOrDefault(amountKey(sa), "1"), sa);
    }

    private static String amountKey(SpellAbility sa) {
        return sa.getApi() == ApiType.DealDamage || sa.getApi() == ApiType.DamageAll ? "NumDmg" : sa.getApi() == ApiType.Draw ? "NumCards" : "LifeAmount";
    }

    /** What happens instead of this gain: LoseLife (Tainted Remedy), Draw (Lich), Cleanup for "nothing" (prevented); null = you gain it. */
    private static ApiType insteadOfGain(Player p, int gain, SpellAbility sa) {
        Map<AbilityKey, Object> m = AbilityKey.mapFromAffected(p);
        m.put(AbilityKey.LifeGained, gain);
        m.put(AbilityKey.SourceSA, sa);
        for (ReplacementEffect re : p.getGame().getReplacementHandler().getReplacementList(ReplacementType.GainLife, m, ReplacementLayer.Other)) {
            ApiType to = re.ensureAbility() == null ? null : re.ensureAbility().getApi();
            if (to == ApiType.LoseLife || to == ApiType.Draw) return to;
            if (re.hasParam("Prevent")) return ApiType.Cleanup;
        }
        return null;
    }

    /** The card drawn isn't known: one of the player's on the battlefield in its place, never the hidden one if there is any. */
    private static Card standIn(Player p) {
        for (Card c : p.getCardsIn(ZoneType.Battlefield)) if (p.equals(c.getOwner())) return c;
        return p.getCardsIn(ZoneType.Library).getFirst();
    }

    private static Map<AbilityKey, Object> event(Player p, Card card, int number, int amount) {
        Map<AbilityKey, Object> m = AbilityKey.mapFromPlayer(p);
        m.put(AbilityKey.Card, card);
        m.put(AbilityKey.Number, number);
        m.put(AbilityKey.LifeAmount, amount);
        m.put(AbilityKey.FirstTime, true);
        return m;
    }

    /**
     * 0.3.3 (J-22: 3 life, Honden of Seeing Winds and Honden of Cleansing Fire, an opponent's Sheoldred: the draw first killed you
     * and nothing said so): what your draws, gains and losses in this trigger set off on the battlefield, as life you lose.
     */
    private static void setsOff(SpellAbility sa, Player me, Change c) {
        Game game = me.getGame();
        int draws = c.mine()[0], gain = me.canGainLife() ? c.mine()[1] : 0;
        if (gain > 0) {   // Tainted Remedy: you lose it; Lich's Mastery's kin: you draw instead
            ApiType to = insteadOfGain(me, gain, sa);
            if (to == ApiType.LoseLife) {
                c.loses().merge(me, gain, Integer::sum);
                c.say(me, gain, c.exact()[1], c.gained().getOrDefault(me, false));
                c.events().add(new Event(TriggerType.LifeLost, me, gain));
            }
            if (to == ApiType.Draw) { draws += gain; c.exact()[0] &= c.exact()[1]; c.events().add(new Event(TriggerType.Drawn, me, gain)); }
            if (to != null) { gain = 0; c.events().removeIf(e -> e.type() == TriggerType.LifeGained && e.who().equals(me)); }
        }
        if (gain == 0) c.gained().remove(me);
        if (gain == 0) c.gains().removeIf(me::equals);   // it saves nobody
        Card card = standIn(me);
        int lost = 0, i = 1;
        boolean[] exact = { c.eyes() };
        for (; i <= Math.min(draws, 40) && lost < me.getLife(); i++) lost += taken(me, TriggerType.Drawn, card, me.getNumDrawnThisTurn() + i, 1, exact);
        if (lost > 0) exact[0] &= c.exact()[0] && i > draws;   // not all of them were looked at
        int drawn = lost;
        if (gain > 0) lost += taken(me, TriggerType.LifeGained, card, 1, gain, exact);
        if (lost > drawn) exact[0] &= c.exact()[1];
        int all = lost + c.loses().getOrDefault(me, 0);
        int before = lost;
        if (all > 0) lost += taken(me, TriggerType.LifeLost, card, 1, all, exact);
        if (lost > before) exact[0] &= !c.said().containsKey(me) || c.said().get(me).known && c.said().get(me).sure;
        if (before > 0) c.events().add(new Event(TriggerType.LifeLost, me, before));
        if (lost > before) c.told()[0] = false;   // what that loss sets off in its turn isn't looked at
        if (lost > 0) c.loses().merge(me, lost, Integer::sum);
        if (lost > 0) c.say(me, lost, exact[0], exact[0]);   // not exact: the draw or the gain may not come, or the target may be another
        if (!exact[0]) c.told()[0] = false;
    }

    /** The life you lose to what triggers on this event of yours. number: which card of the turn it is; amount: the life gained or lost. exact turns false when the sum isn't certain. */
    private static int taken(Player me, TriggerType event, Card card, int number, int amount, boolean[] exact) {
        int sum = 0;
        for (Card host : me.getGame().getCardsIn(List.of(ZoneType.Battlefield, ZoneType.Command))) for (Trigger t : host.getTriggers()) {
            if (t.getMode() != event) continue;
            try {
                Map<AbilityKey, Object> m = event(me, card, number, amount);
                if (t.isSuppressed() || !t.zonesCheck(host.getZone()) || !t.requirementsCheck(me.getGame()) || !t.performTest(m) || t.ensureAbility() == null) continue;
                SpellAbility sa = t.ensureAbility().copy(host, host.getController(), true);   // as the engine copies to look only: no new id, no view
                sa.setTriggeringObjects(t.buildTriggeringObjects(m));
                for (SpellAbility x = sa; x != null; x = x.getSubAbility()) {
                    if (x.getApi() != ApiType.LoseLife && !damage(x)) continue;
                    if (x.usesTargeting() ? me.equals(host.getController()) : !players(x).contains(me)) continue;
                    int n = amount(x);
                    sum += n > 0 ? n : UNKNOWN;
                    exact[0] = exact[0] && n > 0 && fixed(x) && !x.usesTargeting() && !poison(x) && !changed(x, me, n) && !t.hasParam("OptionalDecider") && x.getMapParams().keySet().stream().noneMatch(OrderLife::open);
                }
            } catch (RuntimeException e) {
                exact[0] = false;
                failed = new RuntimeException(e);   // what was read so far counts; a new one, as Java can throw the same object twice
            }
        }
        return sum;
    }
}
