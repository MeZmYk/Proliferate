// mtg-ar bridge. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import forge.card.MagicColor;
import forge.card.mana.ManaAtom;
import forge.card.mana.ManaCostShard;
import forge.game.card.Card;
import forge.game.card.CardLists;
import forge.game.cost.CostPart;
import forge.game.cost.CostSacrifice;
import forge.game.mana.Mana;
import forge.game.mana.ManaCostBeingPaid;
import forge.game.mana.ManaPool;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.gamemodes.match.input.InputPayMana;

/** 0.3.3 checklist: what the payment questions say, and small choices they answer for the player. */
final class PayHelp {
    private PayHelp() {}

    /**
     * 0.3.3 (PC-10e): the life and poison counters that tapping for this plan costs, put behind what it taps: "Auto-pay will tap:
     * Forest ×3, and lose 3 life". Before what it sacrifices and what it keeps open, which end the line.
     */
    static String withHurt(String text, int life, int poison) { return withHurt(text, life, false, poison); }

    /** The life Auto pays for the cost itself (below 0: not known), behind what it taps (null: nothing). It said "Auto-pay will may pay life". */
    static String withLife(String text, int life) {
        String say = life > 0 ? "pay " + life + " life" : "may pay life";
        return text != null ? text + ", and " + say : (life > 0 ? "Auto-pay will " : "Auto-pay ") + say;
    }

    /** upTo: it can be less, because an effect in play may prevent or lower it. */
    static String withHurt(String text, int life, boolean upTo, int poison) {
        String say = (life > 0 ? ", and lose " + (upTo ? "up to " : "") + life + " life" : "") + (poison > 0 ? ", and get " + poison + " poison counter" + (poison == 1 ? "" : "s") : "");
        int at = text.length();
        for (String end : new String[] { ", and sacrifice (or exile)", " \u00b7 " }) { int i = text.indexOf(end); if (i >= 0) at = Math.min(at, i); }
        return text.substring(0, at) + say + text.substring(at);
    }

    // ------------------------------------------------------------------ life

    /** PC-13: K'rrik's life for a plain {B} was called "phyrexian mana". */
    static String lifePaid(String prompt) {
        return prompt == null ? null : prompt.replaceAll("\\((\\d+) life paid for phyrexian mana\\)", "($1 life paid)");
    }

    /** PC-14: the Phyrexian symbol the next 2 life pays (ManaCostBeingPaid.payPhyrexian takes the first), e.g. "{B/P}". */
    static String nextPhyrexian(ManaCostBeingPaid cost) {
        for (ManaCostShard s : cost.getUnpaidShards()) if (s.isPhyrexian()) return s.toString();
        return null;
    }

    /** The symbols 2 life each could pay: Phyrexian ones, and with K'rrik the black ones. */
    static int lifePips(ManaCostBeingPaid cost, boolean krrik) {
        int n = 0;
        for (ManaCostShard s : cost.getUnpaidShards()) if (s.isPhyrexian() || (krrik && s.isOfKind(ManaAtom.BLACK))) n++;
        return n;
    }

    /**
     * PC-12, A90: with K'rrik (or Phyrexian symbols) the lands tapped first pay the black symbols, and the generic rest can't be
     * paid with life. What to do about it, or null when that isn't the reason.
     *   start / now: the cost when the payment opened and now; lifePaid: life paid so far; more: mana the player can still make, -1 when it can't be told
     *   canUntap: a source tapped for this payment can be untapped; life: the player's life total
     */
    static String payLifeFirst(ManaCostBeingPaid start, ManaCostBeingPaid now, boolean krrik, int lifePaid, int more, boolean canUntap, int life) {
        if (more < 0) return null;   // 0.3.3 (reading: "life can't pay the rest. Cancel" beside an Altar that could)
        int byMana = lifePips(start, krrik) - lifePips(now, krrik) - lifePaid / 2;
        if (byMana <= 0) return null;
        int rest = 0;
        for (ManaCostShard s : now.getUnpaidShards()) {
            if (s.isPhyrexian() || (krrik && s.isOfKind(ManaAtom.BLACK))) continue;
            if (s != ManaCostShard.GENERIC) return null;   // a colour is missing: freeing that mana may not help
            rest++;
        }
        int need = rest - more;
        if (need <= 0 || need > byMana || life <= lifePaid + 2 * (need + lifePips(now, krrik))) return null;
        return "The mana you tapped paid symbols that life could pay, and life can't pay the rest. "
                + (canUntap ? "Untap those sources" : "Cancel") + ", choose \"Pay 2 life\" first, then tap for what is left.";
    }

    /** Could floating mana and life (2 for each of these symbols, and you live) cover everything still owed? Colours are not looked at. */
    static boolean restWithoutCards(int owed, int lifePips, int floating, int life) {
        return owed > 0 && floating + Math.min(lifePips, Math.max(0, (life - 1) / 2)) >= owed;
    }

    // ------------------------------------------------------------------ colours that don't matter

    /** The offered colour with the most symbols on these cards; the first offered one when none has any. */
    static byte mostUseful(byte offered, Collection<Card> cards) {
        byte best = 0;
        int most = -1;
        for (byte c : MagicColor.WUBRG) {
            if ((offered & c) == 0) continue;
            int n = 0;
            for (Card card : cards) if (card.getManaCost() != null) for (ManaCostShard s : card.getManaCost()) if (s.isColor(c)) n++;
            if (n > most) { most = n; best = c; }
        }
        return best;
    }

    /**
     * D116 (Command Tower asked for a colour for every {1}, with no Cancel): this mana goes into a cost that only has generic
     * mana left, for a spell that doesn't look at the colours spent: any colour will do. 0 = ask.
     */
    static byte anyColourWillDo(Player p, SpellAbility ma, byte offered) {
        try {
            if (ma == null || !ma.isManaAbility() || Integer.bitCount(offered & 0xFF) < 2) return 0;
            SpellAbility paid = p.getPaidForSA();
            if (paid == null || paid == ma || paid.getManaCostBeingPaid() == null || paid.tracksManaSpent()) return 0;
            Card host = paid.getHostCard();
            if (host == null || host.hasSVar("ManaNeededToAvoidNegativeEffect")) return 0;
            int generic = 0;
            for (ManaCostShard s : paid.getManaCostBeingPaid().getUnpaidShards()) {
                if (s != ManaCostShard.GENERIC) return 0;
                generic++;
            }
            if (ma.getManaPart() == null || ma.totalAmountOfManaGenerated(paid, true) > generic || !ma.getManaPart().meetsManaRestrictions(paid)) return 0;   // some of it would float
            // the log shows the colour to everyone: your hand must not decide it, only what they can see
            List<Card> cards = new ArrayList<>(p.getCardsIn(ZoneType.Battlefield));
            // 0.3.3 (D116: the log hinted at a foretold card's colour): only a spell shows its card; a face-down one has no symbols
            if (paid.isSpell() && !cards.contains(host)) cards.add(host);
            return mostUseful(offered, cards);
        } catch (RuntimeException e) {
            return 0;
        }
    }

    /**
     * E-8: the colours Forge will ask about once this mana ability is used (ManaEffect: one mana of any colour or of several),
     * narrowed to what the payment needs as InputPayMana.activateManaAbility does. 0: it won't ask, or not a plain question.
     */
    static byte coloursToAsk(SpellAbility ma, InputPayMana pay) {
        try {
            var m = ma.getManaPart();
            boolean reflected = ma.getApi() == forge.game.ability.ApiType.ManaReflected;   // Exotic Orchard
            if (m == null || (!reflected && ma.getApi() != forge.game.ability.ApiType.Mana) || ma.hasParam("Optional") || ma.hasParam("Chooser") || ma.usesTargeting()) return 0;
            int mask = 0;
            if (reflected) {
                for (String s : forge.game.card.CardUtil.getReflectableManaColors(ma)) mask |= ChainPay.atom(s);
                if (m.isComboMana() || (mask & ManaAtom.COLORLESS) != 0) return 0;
            } else if (m.isComboMana()) {
                if (ma.hasParam("Each") || m.getOrigProduced().contains("Different")
                        || (ma.hasParam("Amount") && forge.game.ability.AbilityUtils.calculateAmount(ma.getHostCard(), ma.getParam("Amount"), ma) != 1)) return 0;
                for (String s : m.getComboColors(ma).trim().split("\\s+")) mask |= ChainPay.atom(s);
            } else if (m.isAnyMana()) {
                mask = MagicColor.ALL_COLORS;
            } else return 0;
            mask &= MagicColor.ALL_COLORS;
            if (pay == null) return (byte) mask;
            if (!(AutoPay.field(pay, "manaCost") instanceof ManaCostBeingPaid cost) || !(AutoPay.field(pay, "player") instanceof Player p)) return 0;
            int can = 0, needed = 0;
            for (byte c : ManaAtom.MANATYPES) {
                if (cost.isAnyPartPayableWith(c, p.getManaPool())) can |= c;
                if (cost.needsColor(c, p.getManaPool())) needed |= c;
            }
            return (byte) (mask & (needed == 0 ? can : needed));
        } catch (RuntimeException e) {
            return 0;   // Forge asks as before
        }
    }

    // ------------------------------------------------------------------ "in any combination of colours"

    /** What such a source is to make: plan (no question needed), or null and the most of each colour that can still pay. */
    record Split(int amount, java.util.Map<Byte, Integer> plan, java.util.Map<Byte, Integer> most) {}

    /** One way to divide it: what it leaves to pay (coloured symbols, generic mana) and what floats. */
    private record Way(java.util.Map<Byte, Integer> made, ManaCostBeingPaid rest, List<String> coloured, int left, List<String> floats) {
        /** No worse in anything: nothing more to pay, no other colour needed for it, nothing more left over. */
        boolean covers(Way w) { return left <= w.left && within(coloured, w.coloured) && within(floats, w.floats); }
        private static boolean within(List<String> a, List<String> b) {
            List<String> rest = new ArrayList<>(b);
            for (String s : a) if (!rest.remove(s)) return false;
            return true;
        }
    }

    /**
     * 0.3.4 (fb-0178, Vivi Ornitier: "Add X mana in any combination of {U} and/or {R}"): the ways to divide two or more mana for this
     * payment. Those after which the rest can't be paid are left out, and those that are only worse than another ({U} owed
     * instead of {1}). One way left, or all come to the same: that is the plan. A spell that counts the colours spent on it
     * (adamant) makes every way different. Null: not such a source, or one that costs mana (a filter land: as Forge does).
     */
    static Split split(SpellAbility ma, InputPayMana pay) {
        try {
            var m = ma.getManaPart();
            Card host = ma.getHostCard();
            if (m == null || ma.getApi() != forge.game.ability.ApiType.Mana || !m.isComboMana() || !ma.hasParam("Amount") || ma.hasParam("Each") || ma.hasParam("Optional")
                    || ma.hasParam("Chooser") || ma.usesTargeting() || m.getOrigProduced().contains("Different") || ma.getPayCosts() == null || !ma.getPayCosts().getTotalMana().isZero()) return null;
            int amount = forge.game.ability.AbilityUtils.calculateAmount(host, ma.getParam("Amount"), ma), mask = 0;
            for (String s : m.getComboColors(ma).trim().split("\\s+")) mask |= ChainPay.atom(s);
            if (amount < 2 || Integer.bitCount(mask) < 2 || (mask & ~MagicColor.ALL_COLORS) != 0) return null;
            if (!(AutoPay.field(pay, "manaCost") instanceof ManaCostBeingPaid cost) || !(AutoPay.field(pay, "player") instanceof Player p)
                    || !(AutoPay.field(pay, "saPaidFor") instanceof SpellAbility paid) || !m.meetsManaRestrictions(paid)) return null;
            List<Byte> colours = new ArrayList<>();
            for (byte c : MagicColor.WUBRG) if ((mask & c) != 0) colours.add(c);
            java.util.Map<Byte, Integer> most = new java.util.LinkedHashMap<>();
            List<int[]> all = new ArrayList<>();
            if (!divide(new int[colours.size()], 0, amount, all)) {   // too many to look at: just ask
                for (byte c : colours) most.put(c, amount);
                return new Split(amount, null, most);
            }
            boolean counts = paid.tracksManaSpent();
            ChainPay.Board others = ChainPay.board(p, host);
            java.util.Map<String, Boolean> payable = new java.util.HashMap<>();
            List<Way> ways = new ArrayList<>(), can = new ArrayList<>();
            for (int[] a : all) {
                Way w = way(a, colours, cost, p);
                ways.add(w);
                if (w.rest().isPaid() || payable.computeIfAbsent(w.rest().toString(), k ->
                        ChainPay.check(others, paid, p, new ManaCostBeingPaid(w.rest())).verdict() != ChainPay.Verdict.NO)) can.add(w);
            }
            if (can.isEmpty()) can = ways;   // more mana is still to come from somewhere: all of them
            List<Way> best = new ArrayList<>();
            for (Way w : can) {
                if (!counts && best.stream().anyMatch(b -> b.covers(w))) continue;
                if (!counts) best.removeIf(w::covers);
                best.add(w);
            }
            if (best.size() == 1) return new Split(amount, best.get(0).made(), null);
            for (byte c : colours) most.put(c, can.stream().mapToInt(w -> w.made().getOrDefault(c, 0)).max().orElse(0));
            most.values().removeIf(n -> n == 0);
            return new Split(amount, null, most);
        } catch (RuntimeException e) {
            return null;   // as Forge does
        }
    }

    /** Every way to divide `left` among a[i..], at most 500. False: there are more. */
    private static boolean divide(int[] a, int i, int left, List<int[]> out) {
        if (i == a.length - 1) {
            a[i] = left;
            out.add(a.clone());
            return out.size() <= 500;
        }
        for (int n = left; n >= 0; n--) {
            a[i] = n;
            if (!divide(a, i + 1, left - n, out)) return false;
        }
        return true;
    }

    private static Way way(int[] a, List<Byte> colours, ManaCostBeingPaid cost, Player p) {
        ManaCostBeingPaid rest = new ManaCostBeingPaid(cost);
        java.util.Map<Byte, Integer> made = new java.util.LinkedHashMap<>();
        List<String> floats = new ArrayList<>(), coloured = new ArrayList<>();
        for (int i = 0; i < a.length; i++) {
            if (a[i] == 0) continue;
            String c = MagicColor.toShortString(colours.get(i));
            made.put(colours.get(i), a[i]);
            for (int n = 0; n < a[i]; n++) if (rest.isPaid() || !rest.ai_payMana(c, p.getManaPool())) floats.add(c);
        }
        List<ManaCostShard> owed = rest.getUnpaidShards();
        for (ManaCostShard s : owed) if (s != ManaCostShard.GENERIC) coloured.add(s.toString());
        return new Way(made, rest, coloured, owed.size(), floats);
    }

    // ------------------------------------------------------------------ floating mana

    /**
     * A47: "Use {G} from mana pool" spent the first {G} it found, so mana you can use for anything could go before mana that only
     * pays certain spells. The restricted one that may pay this, or null (Forge's own choice is fine).
     */
    static Mana restrictedFirst(ManaPool pool, byte color, SpellAbility sa) {
        Mana found = null;
        boolean free = false;
        for (Mana m : pool) {
            if (m.getColor() != color || !m.meetsManaRestrictions(sa) || !sa.allowsPayingWithShard(m.getSourceCard(), color)) continue;
            if (m.isRestricted()) { if (found == null) found = m; } else free = true;
        }
        return free ? found : null;
    }

    /** The payment's "Use {X} from mana pool" click. */
    static void usePool(InputPayMana pay, byte color) {
        if (AutoPay.field(pay, "manaCost") instanceof ManaCostBeingPaid cost && AutoPay.field(pay, "saPaidFor") instanceof SpellAbility sa
                && AutoPay.field(pay, "player") instanceof Player p) {
            Mana m = restrictedFirst(p.getManaPool(), color, sa);
            if (m != null && p.getManaPool().tryPayCostWithMana(sa, cost, m, false)) {
                sa.getPayingMana().add(m);
                pay.showMessage();
                return;
            }
        }
        pay.useManaFromPool(color);
    }

    // ------------------------------------------------------------------ sources

    /** A88: an Aura on this land (Utopia Sprawl) adds mana that pays something still owed, though the land's own can't. */
    static boolean auraPays(Card land, ManaCostBeingPaid cost, ManaPool pool) {
        for (int mask : ChainPay.auraExtras(land))
            for (byte c : ManaAtom.MANATYPES) if ((mask & c) != 0 && cost.isAnyPartPayableWith(c, pool)) return true;
        return false;
    }

    /** A88: after a click on an enchanted land, the Aura's floating mana goes into the cost too, like the land's own. */
    static void payAuraMana(InputPayMana pay, List<Integer> extras, java.util.function.BooleanSupplier still, Runnable flush) {
        for (int mask : extras) {
            flush.run();
            if (!still.getAsBoolean() || !(AutoPay.field(pay, "manaCost") instanceof ManaCostBeingPaid cost) || cost.isPaid()
                    || !(AutoPay.field(pay, "player") instanceof Player p)) return;
            for (byte c : ManaAtom.MANATYPES)
                if ((mask & c) != 0 && p.getManaPool().getAmountOfColor(c) > 0 && cost.isAnyPartPayableWith(c, p.getManaPool())) { usePool(pay, c); break; }
        }
        flush.run();
    }

    /**
     * PC-18: tapping your only Treasure for Deadly Dispute left nothing to sacrifice, and the spell failed without a word. Why
     * this source can't pay (its mana sacrifices it, and the cost needs it), or null.
     */
    static String neededForCost(SpellAbility sa, Card c, Player p) {
        try {
            if (sa == null || sa.getPayCosts() == null || c.getManaAbilities().isEmpty()) return null;
            for (SpellAbility ma : c.getManaAbilities()) {
                boolean self = false;
                if (ma.getPayCosts() != null) for (CostPart part : ma.getPayCosts().getCostParts()) if (part instanceof CostSacrifice && part.payCostFromSource()) self = true;
                if (!self) return null;   // it has another way to make mana
            }
            var paid = sa.getPaidList("Sacrificed", true);
            if (paid != null && !paid.isEmpty()) return null;
            for (CostPart part : sa.getPayCosts().getCostParts()) {
                if (!(part instanceof CostSacrifice sac) || part.payCostFromSource() || "All".equals(part.getAmount())) continue;
                List<Card> can = CardLists.getValidCards(p.getCardsIn(ZoneType.Battlefield), sac.getType().split(";"), p, sa.getHostCard(), sa);
                if (can.contains(c) && can.size() <= sac.getAbilityAmount(sa))
                    return sa.getHostCard().getName() + " needs it: nothing else is left to sacrifice for its cost";
            }
        } catch (RuntimeException e) { /* only a hint */ }
        return null;
    }

    // ------------------------------------------------------------------ delve, convoke, improvise

    /** The most mana this player can still make (pool included), without these cards; -1 when it can't be told. */
    static int canMake(Player p, Collection<?> without) {
        try {
            ChainPay.Board b = ChainPay.board(p);
            if (!b.complete) return -1;
            int n = b.pool.size();
            for (var e : b.byCard.entrySet()) {
                if (without.contains(e.getKey())) continue;
                int best = 0;
                for (ChainPay.Opt o : e.getValue()) best = Math.max(best, o.out.size() - o.cost.size());
                n += best;
            }
            return n;
        } catch (RuntimeException e) {
            return -1;
        }
    }

    /** A106: how many of these must help at least: the mana owed, less what life can pay and what the player can make. */
    static int atLeast(int owed, int lifePips, int canMake) {
        return canMake < 0 ? 0 : Math.max(0, owed - lifePips - canMake);
    }

    static String needText(int n, int most) {
        return n <= 0 ? "" : n > most ? " Even all of them isn't enough with the mana you have." : " You need at least " + n + " with the mana you have.";
    }
}
