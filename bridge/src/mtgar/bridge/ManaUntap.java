// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import forge.card.mana.ManaCostShard;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.cost.CostPart;
import forge.game.cost.CostPayLife;
import forge.game.cost.CostSacrifice;
import forge.game.mana.Mana;
import forge.game.mana.ManaCostBeingPaid;
import forge.game.mana.ManaPool;
import forge.game.mana.ManaRefundService;
import forge.game.player.Player;
import forge.game.spellability.AbilityManaPart;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.gamemodes.match.input.InputPayMana;

/**
 * R17 mana (owner: "a click should tap the mana and a click should untap the mana"). While a cost is being paid, a source
 * you tapped for THIS payment can be clicked again: it untaps and its mana comes off the cost (CR 605.3b / 733: an
 * undoable mana ability is reversed the way Forge's own undo does it: SpellAbility.undo() + ManaRefundService).
 *
 * Forge pays each tap straight into the cost (ManaPool.payManaFromAbility: the mana leaves the pool, the cost's shards
 * go down, the mana is recorded in saPaidFor.getPayingMana()). It has no "unpay one source", so this class keeps a
 * snapshot of the cost as the bridge first saw the payment (before any click), and to untap one source:
 *   1. every mana paid since the snapshot goes back to the pool, the cost is reset to the snapshot;
 *   2. the mana of the OTHER sources is paid again in the same order (Forge's own tryPayCostWithMana), phyrexian life too;
 *   3. the source's own mana is then in the pool: SpellAbility.undo() takes it out and untaps the source (refundPaidCost);
 *      ManaRefundService(ability) gives back what that ability itself cost (a filter land's {W/U}).
 * Sources whose ability Forge marks as not undoable (a Treasure that was sacrificed, life paid, an ability that triggered
 * something) are listed with the reason ("paidWith" on the decision) and never offered as an untap.
 */
final class ManaUntap {
    /** A payment as first seen: a copy of its unpaid cost, and how much was already paid then. */
    private record Snap(ManaCostBeingPaid cost0, int paid0, int abilities0, int life0) {}

    /** One snapshot per payment input (weak keys, identity: Forge's inputs don't override equals). A filter land's own
     *  {W/U} is a second payment opened inside the first, so the outer one must keep its snapshot meanwhile. */
    private final Map<InputPayMana, Snap> snaps = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /** Call at every payMana question, before describing it: takes the snapshot the first time this input is seen. */
    void seen(InputPayMana pay) {
        if (snaps.containsKey(pay)) return;
        Snap snap = null;
        try {
            SpellAbility sa = (SpellAbility) field(pay, "saPaidFor");
            snap = new Snap(new ManaCostBeingPaid((ManaCostBeingPaid) field(pay, "manaCost")), sa.getPayingMana().size(),
                    sa.getPayingManaAbilities().size(), field(pay, "phyLifeToLose") instanceof Integer i ? i : 0);
        } catch (RuntimeException e) {
            snap = null;   // no untapping for this payment
        }
        snaps.put(pay, snap);
    }

    /** A copy of the cost as it was when this payment opened, or null. */
    ManaCostBeingPaid costAtStart(InputPayMana pay) {
        Snap snap = snaps.get(pay);
        return snap == null ? null : new ManaCostBeingPaid(snap.cost0());
    }

    /** One source tapped for this payment: its newest mana ability, and why it can't be untapped (null = it can). */
    record Source(Card card, SpellAbility ability, String why) {}

    /** The sources tapped for this payment since the snapshot, oldest first (one per card: its newest activation). */
    List<Source> sources(InputPayMana pay) {
        List<Source> out = new ArrayList<>();
        Snap snap = snaps.get(pay);
        if (snap == null) return out;
        int abilities0 = snap.abilities0();
        SpellAbility sa = (SpellAbility) field(pay, "saPaidFor");
        if (sa == null) return out;
        List<SpellAbility> abs = sa.getPayingManaAbilities();
        Map<Card, SpellAbility> newest = new LinkedHashMap<>();
        for (int i = abilities0; i < abs.size(); i++) {
            SpellAbility am = abs.get(i);
            Card host = am.getHostCard();
            if (host == null) continue;
            newest.remove(host);
            newest.put(host, am);
        }
        Player player = (Player) field(pay, "player");
        List<Mana> paying = sa.getPayingMana();
        List<Mana> tail = paying.size() >= snap.paid0() ? paying.subList(snap.paid0(), paying.size()) : List.of();
        for (Map.Entry<Card, SpellAbility> e : newest.entrySet()) {
            String why = why(e.getValue(), e.getKey());
            // (commanderPodRandom) every mana this activation made must still be here: paid into this cost since the
            // snapshot, or floating. Mana it made that went elsewhere (a filter land's own cost, another payment) can't
            // be taken back, and SpellAbility.undo() would refuse.
            if (why == null && player != null && !accounted(e.getValue(), tail, player.getManaPool()))
                why = "Can't untap " + e.getKey().getName() + ": its mana was already spent on something else.";
            out.add(new Source(e.getKey(), e.getValue(), why));
        }
        return out;
    }

    /** 0.3.3 (E-8): a source that can't be untapped alone says that Cancel takes it back with the whole cast. */
    static List<Source> cancelInstead(List<Source> sources) {
        List<Source> out = new ArrayList<>();
        for (Source s : sources) out.add(s.why() == null ? s : new Source(s.card(), s.ability(), s.why() + " Cancel takes back the whole cast, this included."));
        return out;
    }

    /** Is every mana of this activation's last production either in tail or in the pool? (matched by its mana part) */
    private static boolean accounted(SpellAbility am, List<Mana> tail, ManaPool pool) {
        List<Mana> here = new ArrayList<>(tail);
        for (Mana m : pool) here.add(m);
        for (AbilityManaPart mp : am.getAllManaParts()) {
            for (Mana made : mp.getLastManaProduced()) {
                int found = -1;
                for (int i = 0; i < here.size() && found < 0; i++) if (here.get(i).getManaAbility() == mp && here.get(i).getColor() == made.getColor()) found = i;
                if (found < 0) return false;
                here.remove(found);   // by index (Mana.equals treats mana from different lands as equal)
            }
        }
        return true;
    }

    /** "paidWith":[{"id","name","canUntap", "why"?}] for the client (nothing when no source was tapped yet). */
    static void describe(List<Source> sources, JsonObject extra) {
        if (sources.isEmpty()) return;
        JsonArray arr = new JsonArray();
        for (Source s : sources) {
            JsonObject j = new JsonObject();
            j.addProperty("id", s.card().getId());
            j.addProperty("name", s.card().getName());
            j.addProperty("canUntap", s.why() == null);
            if (s.why() != null) j.addProperty("why", s.why());
            arr.add(j);
        }
        extra.add("paidWith", arr);
    }

    /** Why this mana ability can't be reversed (null = it can). Plain words for the player. */
    static String why(SpellAbility am, Card host) {
        String n = host.getName();
        boolean sac = false, life = false;
        for (CostPart p : am.getPayCosts().getCostParts()) {
            if (p instanceof CostSacrifice) sac = true;
            if (p instanceof CostPayLife) life = true;
        }
        // a token reads "Treasure Token": "sacrificing a Treasure"
        if (sac) return "Can't untap: that mana came from sacrificing " + (host.isToken() ? "a " + n.replaceFirst(" Token$", "") : n) + ".";
        if (!host.isInZone(ZoneType.Battlefield)) return "Can't untap: " + n + " has left the battlefield.";
        if (life) return "Can't untap " + n + ": you paid life for that mana.";
        if (!am.getPayCosts().isUndoable()) return "Can't untap " + n + ": its mana ability had a cost that can't be taken back.";
        if (!am.isUndoable()) return "Can't untap " + n + ": tapping it for mana did something else too (an ability triggered, or it was random).";
        return null;
    }

    /**
     * Untap this source and take its mana off the cost. Game thread (the payment input is open). Returns null when done,
     * else the reason (nothing changed).
     */
    String untap(InputPayMana pay, Source src, Game game) {
        Snap snap = snaps.get(pay);
        if (snap == null) return "Can't untap that now.";
        if (src.why() != null) return src.why();
        int paid0 = snap.paid0(), life0 = snap.life0();
        if (Boolean.TRUE.equals(field(pay, "locked"))) return "Forge is still paying: try again.";
        SpellAbility sa = (SpellAbility) field(pay, "saPaidFor");
        ManaCostBeingPaid cost = (ManaCostBeingPaid) field(pay, "manaCost");
        Player player = (Player) field(pay, "player");
        if (sa == null || cost == null || player == null) return "Can't untap that now.";
        SpellAbility am = src.ability();
        List<Mana> paying = sa.getPayingMana();
        if (paying.size() < paid0) return "Can't untap that now.";
        ManaPool pool = player.getManaPool();

        // the mana this activation made (a multiset: Sol Ring = {C} x2), matched by its mana ability part
        Set<AbilityManaPart> parts = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        List<Mana> made = new ArrayList<>();
        for (AbilityManaPart mp : am.getAllManaParts()) { parts.add(mp); made.addAll(mp.getLastManaProduced()); }

        // 1. everything paid since the snapshot back to the pool; the cost back to the snapshot
        List<Mana> tail = new ArrayList<>(paying.subList(paid0, paying.size()));
        paying.subList(paid0, paying.size()).clear();
        pool.addMana(tail);
        copyInto(cost, new ManaCostBeingPaid(snap.cost0()));
        // 2. pay again with the other sources' mana (and the source's surplus that was spent: none, it is taken back)
        List<Mana> mine = new ArrayList<>(made);
        // 0.3.3 (PC-4: untapping a land after paying life charged you twice): the life first, or the other lands' mana takes the
        // symbols the life paid and the life, still charged, pays nothing
        int life = field(pay, "phyLifeToLose") instanceof Integer i ? i : 0;
        for (int k = life0; k < life; k += 2) {
            if (!cost.payPhyrexian()) cost.decreaseShard(ManaCostShard.BLACK, 1);
        }
        for (Mana m : tail) {
            Mana own = null;
            for (Mana x : mine) if (x.getManaAbility() == m.getManaAbility() && x.getColor() == m.getColor() && parts.contains(m.getManaAbility())) { own = x; break; }
            if (own != null) { mine.remove(own); continue; }   // this source's mana: stays in the pool for undo()
            if (pool.tryPayCostWithMana(sa, cost, m, false)) paying.add(m);
        }
        // 3. reverse the mana ability itself: its mana leaves the pool, the source untaps
        String result = null;
        List<Card> wereTapped = new ArrayList<>();
        for (Card c : player.getCardsIn(ZoneType.Battlefield)) if (c.isTapped()) wereTapped.add(c);
        if (am.undo()) {
            game.getStack().clearUndoStack(am);
            new ManaRefundService(am).refundManaPaid();   // what the ability itself cost (a filter land's mana), recursively
            List<SpellAbility> abs = sa.getPayingManaAbilities();
            int idx = abs.lastIndexOf(am);
            if (idx >= 0) abs.remove(idx);
            wereTapped.removeIf(Card::isTapped);
            dropTapTriggers(game, wereTapped);
        } else {
            result = "Couldn't untap " + src.card().getName() + ": its mana went back to your pool.";
            System.err.println("[bridge] untap " + src.card() + ": undo refused; made=" + made + " pool=" + pool.totalMana() + " tail=" + tail.size());
        }
        // Forge's auto-pay plan and buttons are worked out again for the new cost
        setField(pay, "autoPayManaSourcesKnown", false);
        setField(pay, "autoPayManaSources", null);
        try { pay.showMessage(); } catch (RuntimeException e) { System.err.println("[bridge] untap: refresh failed: " + e); }
        return result;
    }

    /**
     * 0.3.3 (E-8: City of Brass tapped and untapped while paying still dealt its damage): what the taps just reversed triggered is
     * still waiting for the payment to end; a trigger of an undone action doesn't happen (CR 733.1).
     */
    private static void dropTapTriggers(Game game, List<Card> untapped) {
        if (untapped.isEmpty() || !(field(game.getTriggerHandler(), "waitingTriggers") instanceof List<?> waiting)) return;
        try {
            waiting.removeIf(w -> (field(w, "mode") == forge.game.trigger.TriggerType.Taps || field(w, "mode") == forge.game.trigger.TriggerType.TapsForMana)
                    && field(w, "params") instanceof Map<?, ?> p && p.get(forge.game.ability.AbilityKey.Card) instanceof Card c && untapped.contains(c));
        } catch (RuntimeException e) {
            System.err.println("[bridge] untap: a waiting trigger could not be dropped: " + e);
        }
    }

    /**
     * Soak B4 (0.2.4 audit): has anything been paid into this cost since the bridge first saw the payment (a source tapped
     * by hand, mana used from the pool, life for a Phyrexian pip)? False when no snapshot was taken.
     */
    boolean paidSince(InputPayMana pay) {
        Snap snap = snaps.get(pay);
        if (snap == null) return false;
        try {
            SpellAbility sa = (SpellAbility) field(pay, "saPaidFor");
            Object mc = field(pay, "manaCost");
            if (sa == null || !(mc instanceof ManaCostBeingPaid cost)) return false;
            return sa.getPayingMana().size() > snap.paid0() || sa.getPayingManaAbilities().size() > snap.abilities0()
                    || !cost.toString().equals(snap.cost0().toString());
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * Soak B4 (0.2.4 audit): Forge's Auto (ComputerUtilMana.payManaCost) that fails gives back EVERY mana recorded as paid
     * for the spell (sa.getPayingMana(), the mana tapped by hand before Auto included) to the pool, but leaves the cost's
     * paid pips paid: the same mana could then pay again (Contagion Clasp {2} cast with one Island: Island by hand, Auto
     * fails, "Use {U} from mana pool" pays the rest). Called after Auto when the payment is still open: if that refund
     * happened, the cost goes back to what it was when the payment opened, so the mana in the pool and the cost agree
     * again (the tapped sources stay tapped, their mana floats and can pay, "Untap" still works). True if it repaired.
     */
    boolean repairFailedAuto(InputPayMana pay) {
        Snap snap = snaps.get(pay);
        if (snap == null) return false;
        try {
            SpellAbility sa = (SpellAbility) field(pay, "saPaidFor");
            Object mc = field(pay, "manaCost");
            if (sa == null || !(mc instanceof ManaCostBeingPaid cost) || cost.isPaid()) return false;
            // pips paid with no mana recorded for them: the refund happened (only when nothing was paid before the snapshot,
            // so every mana paid since is now in the pool)
            if (!sa.getPayingMana().isEmpty() || snap.paid0() != 0 || cost.toString().equals(snap.cost0().toString())) return false;
            int life = field(pay, "phyLifeToLose") instanceof Integer i ? i : 0;
            if (life != snap.life0()) return false;
            copyInto(cost, new ManaCostBeingPaid(snap.cost0()));
            setField(pay, "autoPayManaSourcesKnown", false);
            setField(pay, "autoPayManaSources", null);
            try { pay.showMessage(); } catch (RuntimeException e) { System.err.println("[bridge] auto repair: refresh failed: " + e); }
            return true;
        } catch (RuntimeException e) {
            System.err.println("[bridge] auto repair: " + e);
            return false;
        }
    }

    /** Copy every instance field of from into to (the unpaid-shards map in place: it is final). */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void copyInto(ManaCostBeingPaid to, ManaCostBeingPaid from) {
        for (Field f : ManaCostBeingPaid.class.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) continue;
            try {
                f.setAccessible(true);
                Object v = f.get(from);
                if (Modifier.isFinal(f.getModifiers())) {
                    if (f.get(to) instanceof Map m && v instanceof Map src) { m.clear(); m.putAll(src); }
                } else {
                    f.set(to, v);
                }
            } catch (ReflectiveOperationException | RuntimeException e) {
                throw new IllegalStateException("untap: could not reset the cost (" + f.getName() + ")", e);
            }
        }
    }

    private static Object field(Object o, String name) { return AutoPay.field(o, name); }

    private static void setField(Object o, String name, Object value) {
        for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                f.set(o, value);
                return;
            } catch (NoSuchFieldException e) {
                // try the superclass
            } catch (IllegalAccessException | RuntimeException e) {
                return;
            }
        }
    }
}
