// mtg-ar bridge tests (payability audit). GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import forge.card.MagicColor;
import forge.card.mana.ManaAtom;
import forge.card.mana.ManaCost;
import forge.card.mana.ManaCostShard;
import forge.game.ability.AbilityUtils;
import forge.game.card.Card;
import forge.game.cost.Cost;
import forge.game.cost.CostPart;
import forge.game.cost.CostPartMana;
import forge.game.cost.CostPayLife;
import forge.game.cost.CostSacrifice;
import forge.game.cost.CostTap;
import forge.game.cost.CostUntap;
import forge.game.mana.ManaCostBeingPaid;
import forge.game.player.Player;
import forge.game.spellability.AbilityManaPart;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Payability audit: an independent referee for "can this cost be paid from this board". It does NOT use Forge's AI mana
 * planner (ComputerUtilMana) nor any bridge payment code (CastWhy, SmartPay, AutoPay, ManaUntap). It reads each mana
 * ability straight from the engine (its Cost parts and its AbilityManaPart: produced colours, amount, restrictions) and
 * searches every activation order exhaustively: an ability whose own cost needs mana (filter lands, Signets, Shadowmoor
 * filters, Cabal Coffers...) can be paid from mana made by earlier activations, exactly as a player may activate mana
 * abilities in any order before paying (CR 601.2g). The final payment is an exact bipartite matching of mana units to
 * cost shards (hybrid, {2/W}, {C}, snow, Phyrexian-by-life, per-mana spend restrictions checked with the engine's own
 * AbilityManaPart.meetsSpellAndShardRestrictions).
 *
 * Unit encoding: bits 0-5 colour mask the unit may be (W U B R G C, as ManaAtom), bit 6 snow, bits 8.. source option + 1
 * for restricted mana (0 = unrestricted, so equal plain units merge in the search state).
 */
final class PayAuditOracle {
    static final int SNOW = 1 << 6;
    static final int WUBRG = 31, C = ManaAtom.COLORLESS;   // 32

    /** One way to use a mana source (one ability; a card's options share its tap). */
    static final class Option {
        Card card; SpellAbility sa; int group;
        List<ManaCostShard> manaCost = new ArrayList<>();   // the ability's own mana cost (expanded, generic as GENERIC shards)
        int life;                                            // life paid
        int[] produces;                                      // units
        boolean repeatable;                                  // no tap / no sacrifice-self (Ashnod's Altar...): modelled once
        boolean restricted;
        List<AbilityManaPart> parts = new ArrayList<>();
        String label;
        String shape;
        int index;
        int oneColour;   // 0.3.1: "N mana of any ONE color" (Gilded Lotus, Zaxara, Coveted Jewel): the colours one of which is made N times
        @Override public String toString() { return label; }
    }

    /** A board's mana sources, as the oracle sees them. */
    static final class Board {
        final List<Option> options = new ArrayList<>();
        final List<String> unmodelled = new ArrayList<>();   // sources/effects the model does not cover (oracle is a lower bound)
        boolean boosters;                                    // mana doublers / "tapped for mana" triggers present
        int life;
    }

    /** One step of a witness: activate option, pay its cost with these units, choose these outputs. */
    record Step(Option o, int[] paid, int[] made) {}

    static final class Result {
        boolean payable, undecided;
        List<Step> witness;
        int nodes;
    }

    // ------------------------------------------------------------------ reading the board

    static Board read(Player p, Card exclude) {
        Board b = new Board();
        b.life = p.getLife();
        int group = 0;
        for (Card c : p.getCardsIn(ZoneType.Battlefield)) {
            if (c == exclude) { group++; continue; }
            boolean any = false;
            for (SpellAbility ma : c.getManaAbilities()) {
                ma.setActivatingPlayer(p);
                Option o = option(p, c, ma, group, b);
                if (o != null && o.oneColour != 0) {   // one alternative per colour, same group (they exclude each other)
                    for (int bit = 1; bit <= o.oneColour; bit <<= 1) {
                        if ((o.oneColour & bit) == 0) continue;
                        Option k = new Option();
                        k.card = o.card; k.sa = o.sa; k.group = o.group; k.manaCost = o.manaCost; k.life = o.life;
                        k.repeatable = o.repeatable; k.restricted = o.restricted; k.parts = o.parts; k.shape = o.shape;
                        k.produces = new int[o.produces.length];
                        for (int i = 0; i < k.produces.length; i++) k.produces[i] = bit | (o.produces[i] & SNOW);
                        k.label = o.label + " as " + maskName(bit);
                        k.index = b.options.size(); b.options.add(k); any = true;
                    }
                } else if (o != null) { o.index = b.options.size(); b.options.add(o); any = true; }
            }
            if (any || !c.getManaAbilities().isEmpty()) group++;
        }
        // boosters the model does not apply: replacement "produce mana" (Mana Reflection, Nyxbloom Ancient), mana triggers
        for (Card c : p.getGame().getCardsIn(ZoneType.Battlefield)) {
            for (forge.game.replacement.ReplacementEffect re : c.getReplacementEffects())
                if (re.getMode() == forge.game.replacement.ReplacementType.ProduceMana) { b.boosters = true; b.unmodelled.add("replace:" + c.getName()); }
            for (forge.game.trigger.Trigger t : c.getTriggers())
                if (t.getMode() == forge.game.trigger.TriggerType.TapsForMana || t.getMode() == forge.game.trigger.TriggerType.ManaAdded) {
                    b.boosters = true; b.unmodelled.add("trigger:" + c.getName());
                }
        }
        return b;
    }

    /** The oracle's model of one mana ability, or null when it can't be activated at all on this board. */
    static Option option(Player p, Card c, SpellAbility ma, int group, Board b) {
        try {
            if (!ma.canPlay()) return null;
        } catch (RuntimeException e) { return null; }
        Option o = new Option();
        o.card = c; o.sa = ma; o.group = group;
        Cost cost = ma.getPayCosts();
        boolean tapOrSelf = false;
        if (cost != null) for (CostPart part : cost.getCostParts()) {
            if (part instanceof CostPartMana pm) {
                ManaCost mc = pm.getMana();
                if (mc.countX() > 0) { b.unmodelled.add("xcost:" + c.getName()); return null; }
                for (ManaCostShard s : mc) o.manaCost.add(s);
                for (int i = 0; i < mc.getGenericCost(); i++) o.manaCost.add(ManaCostShard.GENERIC);
            } else if (part instanceof CostTap || part instanceof CostUntap) {
                if (!part.canPay(ma, p, false)) return null;
                tapOrSelf = true;
            } else if (part instanceof CostPayLife pl) {
                Integer n = pl.convertAmount();
                o.life = n == null ? 1 : n;
                if (!part.canPay(ma, p, false)) return null;
            } else if (part instanceof CostSacrifice cs && cs.payCostFromSource()) {
                tapOrSelf = true;
            } else {
                if (!part.canPay(ma, p, false)) return null;
                if (!(part instanceof forge.game.cost.CostRemoveCounter && part.payCostFromSource())) {
                    b.unmodelled.add("cost:" + part.getClass().getSimpleName() + ":" + c.getName());
                }
            }
        }
        o.repeatable = !tapOrSelf;
        List<Integer> units = new ArrayList<>();
        StringBuilder lab = new StringBuilder(c.getName()).append(':');
        for (SpellAbility s = ma; s != null; s = s.getSubAbility()) {
            // pain lands / Talismans / Ancient Tomb: "deals N damage to you" counts as life (never tap yourself to 0)
            if (s.getApi() == forge.game.ability.ApiType.DealDamage || s.getApi() == forge.game.ability.ApiType.LoseLife) {
                try { o.life += Math.max(1, AbilityUtils.calculateAmount(c, s.hasParam("NumDmg") ? s.getParam("NumDmg") : s.getParamOrDefault("LifeAmount", "1"), s)); }
                catch (RuntimeException e) { o.life += 1; }
            }
            AbilityManaPart mp = s.getManaPart();
            if (mp == null) continue;
            o.parts.add(mp);
            if (s.getApi() == forge.game.ability.ApiType.ManaReflected) {
                // Exotic Orchard, Reflecting Pool, Fellwar Stone: the colours the engine says it could reflect now
                int mask = 0;
                try {
                    for (String col : forge.game.card.CardUtil.getReflectableManaColors(s)) {
                        if (col.equalsIgnoreCase("colorless") || col.equals("C")) mask |= C;
                        else { byte m = MagicColor.fromName(col); mask |= m == 0 ? 0 : m; }
                    }
                } catch (RuntimeException e) { mask = 0; }
                if (mask != 0) { units.add(mask | (c.isSnow() ? SNOW : 0)); lab.append(" reflected ").append(maskName(mask)); }
                continue;
            }
            if (mp.isSpecialMana()) { b.unmodelled.add("special:" + c.getName()); return null; }
            int amount = s.hasParam("Amount") ? AbilityUtils.calculateAmount(c, s.getParam("Amount"), s) : 1;
            boolean restr = (mp.getManaRestrictions() != null && !mp.getManaRestrictions().isEmpty())
                    || (mp.getExtraManaRestriction() != null && !mp.getExtraManaRestriction().isEmpty());
            if (restr) o.restricted = true;
            int snow = c.isSnow() ? SNOW : 0;
            if (mp.isAnyMana() || mp.isComboMana()) {
                int mask = mp.isAnyMana() ? WUBRG : maskOf(mp.getComboColors(s));
                if (mask == 0) return null;
                for (int i = 0; i < amount; i++) units.add(mask | snow);
                if (amount > 1 && mp.isAnyMana() && !mp.isComboMana()) o.oneColour = mask;   // all of one colour
                lab.append(" ").append(amount).append("x").append(maskName(mask));
            } else {
                String prod = mp.mana(s);
                if (prod == null || prod.isBlank()) continue;
                for (int i = 0; i < amount; i++) for (String t : prod.trim().split(" ")) {
                    if (t.isEmpty()) continue;
                    if (t.chars().allMatch(Character::isDigit)) { for (int k = 0; k < Integer.parseInt(t); k++) units.add(C | snow); }
                    else { byte m = MagicColor.fromName(t); units.add((m == 0 ? C : m) | snow); }
                }
                lab.append(" ").append(prod.trim()).append(amount > 1 ? "x" + amount : "");
            }
        }
        if (units.isEmpty() && ma.getApi() == forge.game.ability.ApiType.ManaReflected) {
            // Exotic Orchard, Reflecting Pool, Fellwar Stone: the engine says which colours it could make now
            int mask = 0;
            for (String col : new String[] { "W", "U", "B", "R", "G", "C" }) {
                try { if (ma.canProduce(col)) mask |= col.equals("C") ? C : MagicColor.fromName(col); } catch (RuntimeException e) { /* skip */ }
            }
            if (mask != 0) { units.add(mask | (c.isSnow() ? SNOW : 0)); lab.append(" reflected ").append(maskName(mask)); }
        }
        if (units.isEmpty()) return null;   // e.g. Cabal Coffers with no Swamps: produces nothing
        o.produces = units.stream().mapToInt(Integer::intValue).toArray();
        if (!o.manaCost.isEmpty()) lab.append(" [cost ").append(shardsText(o.manaCost)).append("]");
        if (o.life > 0) lab.append(" [life ").append(o.life).append("]");
        o.label = lab.toString();
        return o;
    }

    static int maskOf(String colors) {
        int m = 0;
        if (colors == null) return 0;
        for (String t : colors.trim().split(" ")) {
            if (t.isEmpty()) continue;
            byte b = MagicColor.fromName(t);
            m |= b == 0 ? C : b;
        }
        return m;
    }

    static String maskName(int m) {
        StringBuilder sb = new StringBuilder();
        String[] n = { "W", "U", "B", "R", "G", "C" };
        for (int i = 0; i < 6; i++) if ((m & (1 << i)) != 0) sb.append(n[i]);
        if ((m & 63) == WUBRG) return "Any";
        return sb.toString();
    }

    static String shardsText(List<ManaCostShard> s) {
        StringBuilder sb = new StringBuilder();
        for (ManaCostShard x : s) sb.append(x == ManaCostShard.GENERIC ? "{1}" : x.toString());
        return sb.toString();
    }

    // ------------------------------------------------------------------ a cost to pay

    /** The demand side: shards of a cost (generic expanded), for the spell / ability `target` paid by `payer`. */
    static final class Demand {
        final List<ManaCostShard> shards = new ArrayList<>();
        SpellAbility target;
        String xColor;   // X restricted to a colour ("Spend only black mana on X")
        int xCount;      // how many of the generic shards are X
        int phyrexianLife;
    }

    static Demand demand(ManaCostBeingPaid cost, SpellAbility target) {
        Demand d = new Demand();
        d.target = target;
        for (ManaCostShard s : cost.getDistinctShards()) {
            int n = cost.getUnpaidShards(s);
            if (s == ManaCostShard.GENERIC) continue;
            if (s == ManaCostShard.X) continue;
            for (int i = 0; i < n; i++) d.shards.add(s);
        }
        for (int i = 0; i < cost.getGenericManaAmount(); i++) d.shards.add(ManaCostShard.GENERIC);
        return d;
    }

    static Demand withX(Demand base, int x, String xColor) {
        Demand d = new Demand();
        d.target = base.target;
        d.shards.addAll(base.shards);
        d.xColor = xColor;
        d.xCount = x;
        for (int i = 0; i < x; i++) d.shards.add(ManaCostShard.X);   // X marker: generic, or xColor only
        return d;
    }

    static Demand lessGeneric(Demand base, int n) {
        Demand d = new Demand();
        d.target = base.target; d.xColor = base.xColor; d.xCount = base.xCount;
        int removed = 0;
        for (ManaCostShard s : base.shards) {
            if (s == ManaCostShard.GENERIC && removed < n) { removed++; continue; }
            d.shards.add(s);
        }
        return d;
    }

    static int genericCount(Demand d) {
        int n = 0;
        for (ManaCostShard s : d.shards) if (s == ManaCostShard.GENERIC) n++;
        return n;
    }

    // ------------------------------------------------------------------ the search

    private final Board board;
    private final Demand demand;
    private final Map<Integer, Option> producerOf = new HashMap<>();
    private final Set<String> seen = new HashSet<>();
    private int nodes;
    private final int maxNodes;
    private boolean undecided;

    private PayAuditOracle(Board board, Demand demand, int maxNodes) {
        this.board = board; this.demand = demand; this.maxNodes = maxNodes;
        for (Option o : board.options) producerOf.put(o.index + 1, o);
    }

    static Result solve(Board board, Demand demand) { return solve(board, demand, 200_000); }

    static Result solve(Board board, Demand demand, int maxNodes) {
        PayAuditOracle s = new PayAuditOracle(board, demand, maxNodes);
        Result r = new Result();
        List<Step> path = new ArrayList<>();
        // free plain sources (only tap / sacrifice itself / life, the card's only usable option): use them all first
        long used = 0;
        int[] pool = new int[0];
        int lifeLeft = board.life;
        Map<Integer, List<Option>> byGroup = new HashMap<>();
        for (Option o : board.options) byGroup.computeIfAbsent(o.group, k -> new ArrayList<>()).add(o);
        for (Map.Entry<Integer, List<Option>> e : byGroup.entrySet()) {
            List<Option> os = e.getValue();
            if (os.size() == 1 && os.get(0).manaCost.isEmpty() && !os.get(0).repeatable && os.get(0).life < lifeLeft) {
                Option o = os.get(0);
                pool = s.add(pool, o.produces, o);
                used |= 1L << e.getKey();
                lifeLeft -= o.life;
                path.add(new Step(o, new int[0], o.produces));
            }
        }
        boolean ok = s.dfs(pool, used, 0L, lifeLeft, path, byGroup);
        r.payable = ok;
        r.undecided = !ok && s.undecided;
        r.witness = ok ? path : null;
        r.nodes = s.nodes;
        return r;
    }

    private int[] add(int[] pool, int[] units, Option o) {
        int[] out = Arrays.copyOf(pool, pool.length + units.length);
        for (int i = 0; i < units.length; i++) out[pool.length + i] = units[i] | (o.restricted ? (o.index + 1) << 8 : 0);
        Arrays.sort(out);
        return out;
    }

    private boolean dfs(int[] pool, long usedGroups, long usedRepeat, int life, List<Step> path, Map<Integer, List<Option>> byGroup) {
        if (++nodes > maxNodes) { undecided = true; return false; }
        if (pays(pool, demand, life)) return true;
        String key = usedGroups + "/" + usedRepeat + "/" + Arrays.toString(pool);
        if (!seen.add(key)) return false;
        for (Option o : board.options) {
            if (o.repeatable) { if ((usedRepeat & (1L << o.index)) != 0) continue; }
            else if ((usedGroups & (1L << o.group)) != 0) continue;
            if (o.life > 0 && o.life >= life) continue;
            // ways to pay its mana cost from the pool
            Demand ad = new Demand();
            ad.target = o.sa;
            ad.shards.addAll(o.manaCost);
            for (int[] rest : payWays(pool, ad)) {
                int[] paid = minus(pool, rest);
                int[] next = add(rest, o.produces, o);
                path.add(new Step(o, paid, o.produces));
                long ug = o.repeatable ? usedGroups : usedGroups | (1L << o.group);
                long ur = o.repeatable ? usedRepeat | (1L << o.index) : usedRepeat;
                if (dfs(next, ug, ur, life - o.life, path, byGroup)) return true;
                path.remove(path.size() - 1);
                if (undecided) return false;
            }
        }
        return false;
    }

    private static int[] minus(int[] pool, int[] rest) {
        List<Integer> out = new ArrayList<>();
        int j = 0;
        for (int u : pool) { if (j < rest.length && rest[j] == u) j++; else out.add(u); }
        return out.stream().mapToInt(Integer::intValue).toArray();
    }

    /** Distinct pools left after paying this demand (an ability's own mana cost) from the pool. */
    private List<int[]> payWays(int[] pool, Demand d) {
        List<int[]> out = new ArrayList<>();
        if (d.shards.isEmpty()) { out.add(pool); return out; }
        Set<String> dedupe = new HashSet<>();
        List<ManaCostShard> sh = new ArrayList<>(d.shards);
        sh.sort((a, b) -> Integer.compare(width(a), width(b)));   // hardest first
        payRec(pool, sh, 0, d.target, out, dedupe);
        return out;
    }

    private void payRec(int[] pool, List<ManaCostShard> sh, int i, SpellAbility target, List<int[]> out, Set<String> dedupe) {
        if (i == sh.size()) { if (dedupe.add(Arrays.toString(pool))) out.add(pool); return; }
        Set<Integer> tried = new HashSet<>();
        for (int k = 0; k < pool.length; k++) {
            int u = pool[k];
            if (!tried.add(u)) continue;
            if (!fits(u, sh.get(i), target, null)) continue;
            int[] rest = new int[pool.length - 1];
            System.arraycopy(pool, 0, rest, 0, k);
            System.arraycopy(pool, k + 1, rest, k, pool.length - k - 1);
            payRec(rest, sh, i + 1, target, out, dedupe);
        }
    }

    private static int width(ManaCostShard s) {
        if (s == ManaCostShard.GENERIC || s == ManaCostShard.X) return 9;
        int n = 0;
        for (byte b : ManaAtom.MANATYPES) if (s.canBePaidWithManaOfColor(b)) n++;
        return n;
    }

    /** Can this unit pay this shard of target's cost? */
    boolean fits(int u, ManaCostShard s, SpellAbility target, String xColor) {
        int mask = u & 63;
        if (s == ManaCostShard.X) {
            if (xColor != null) { int xm = maskOf(xColor.replace(",", " ")); if ((mask & xm) == 0) return false; }
        } else if (s.isSnow() && s != ManaCostShard.GENERIC) {
            if ((u & SNOW) == 0) return false;
        } else if (s != ManaCostShard.GENERIC) {
            boolean any = false;
            // {2/B} as its colour (its "2 generic" way is the other branch of pays()): only black pays it here (resweep fix:
            // canBePaidWithManaOfColor accepts any colour for {2/B}, so a {C} was counted as paying it)
            for (byte b : ManaAtom.MANATYPES) if ((mask & b) != 0 && (s.isOr2Generic() ? s.isColor(b) : s.canBePaidWithManaOfColor(b))) { any = true; break; }
            if (!any) return false;
        }
        int prod = u >> 8;
        if (prod != 0) {
            Option o = producerOf.get(prod);
            if (o != null) for (AbilityManaPart mp : o.parts) {
                byte col = firstColor(mask, s);
                try {
                    if (!mp.meetsManaRestrictions(target)) return false;
                    if (!mp.meetsManaShardRestrictions(s == ManaCostShard.X ? ManaCostShard.GENERIC : s, col)) return false;
                } catch (RuntimeException e) { return false; }
            }
        }
        return true;
    }

    private static byte firstColor(int mask, ManaCostShard s) {
        for (byte b : ManaAtom.MANATYPES) if ((mask & b) != 0 && (s == ManaCostShard.GENERIC || s == ManaCostShard.X || s.canBePaidWithManaOfColor(b))) return b;
        return (byte) C;
    }

    /** Exact: can the pool pay the whole demand (bipartite matching; {2/W} both ways; Phyrexian by life). */
    boolean pays(int[] pool, Demand d, int life) {
        List<ManaCostShard> must = new ArrayList<>();
        List<ManaCostShard> twoGen = new ArrayList<>();
        int phy = 0;
        for (ManaCostShard s : d.shards) {
            if (s.isOr2Generic()) twoGen.add(s);
            else if (s.isPhyrexian()) { must.add(s); phy++; }
            else must.add(s);
        }
        int units = pool.length;
        if (units < must.size() - phy) return false;   // even paying every Phyrexian shard with life: not enough mana
        // try each way of paying the {2/W} shards: as colour or as 2 generic
        int t = twoGen.size();
        for (int m = 0; m < (1 << t); m++) {
            List<ManaCostShard> dem = new ArrayList<>(must);
            for (int i = 0; i < t; i++) {
                if ((m & (1 << i)) != 0) dem.add(twoGen.get(i));
                else { dem.add(ManaCostShard.GENERIC); dem.add(ManaCostShard.GENERIC); }
            }
            // Phyrexian shards: each may be paid with 2 life instead
            List<ManaCostShard> phys = new ArrayList<>();
            List<ManaCostShard> rest = new ArrayList<>();
            for (ManaCostShard s : dem) (s.isPhyrexian() ? phys : rest).add(s);
            int maxLife = Math.max(0, (life - 1) / 2);
            for (int byLife = 0; byLife <= Math.min(phys.size(), maxLife); byLife++) {
                List<ManaCostShard> need = new ArrayList<>(rest);
                need.addAll(phys.subList(byLife, phys.size()));
                if (need.size() > units) continue;
                if (match(pool, need, d)) return true;
            }
        }
        return false;
    }

    private boolean match(int[] pool, List<ManaCostShard> need, Demand d) {
        int n = need.size();
        int[] unitOf = new int[n];
        int[] shardOf = new int[pool.length];
        Arrays.fill(unitOf, -1);
        Arrays.fill(shardOf, -1);
        for (int i = 0; i < n; i++) {
            boolean[] seenU = new boolean[pool.length];
            if (!augment(i, pool, need, d, unitOf, shardOf, seenU)) return false;
        }
        return true;
    }

    private boolean augment(int i, int[] pool, List<ManaCostShard> need, Demand d, int[] unitOf, int[] shardOf, boolean[] seenU) {
        for (int k = 0; k < pool.length; k++) {
            if (seenU[k] || !fits(pool[k], need.get(i), d.target, d.xColor)) continue;
            seenU[k] = true;
            if (shardOf[k] < 0 || augment(shardOf[k], pool, need, d, unitOf, shardOf, seenU)) {
                shardOf[k] = i; unitOf[i] = k;
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ helpers for the audit

    /** Largest X (0..cap) the oracle can pay, -1 when not even X = 0. */
    static int maxX(Board b, Demand base, String xColor, int perX, int cap) {
        int best = -1;
        for (int x = 0; x <= cap; x++) {
            Result r = solve(b, withX(base, x * perX, xColor), 50_000);
            if (r.payable) best = x; else break;
        }
        return best;
    }

    /**
     * The true "needs N more": the fewest extra mana (each of any colour or colourless, as if from more untapped
     * any-colour sources) that makes the cost payable; -1 when 12 more would not do it.
     */
    static int shortfall(Board b, Demand d) { return shortfall(b, d, 63); }

    /** Same, with the extra mana of this mask only (32 = colourless only: the upper end of "needs N more"). */
    static int shortfall(Board b, Demand d, int extraMask) {
        for (int n = 1; n <= 12; n++) {
            Board more = new Board();
            more.options.addAll(b.options);
            more.life = b.life;
            Option extra = new Option();
            extra.card = null; extra.group = 62; extra.index = more.options.size();
            extra.produces = new int[n];
            java.util.Arrays.fill(extra.produces, extraMask);
            extra.label = "extra";
            more.options.add(extra);
            if (solve(more, d, 50_000).payable) return n;
        }
        return -1;
    }

    static String witnessText(List<Step> w) {
        if (w == null) return null;
        StringBuilder sb = new StringBuilder();
        for (Step s : w) {
            if (sb.length() > 0) sb.append(" -> ");
            sb.append(s.o().card.getName());
            if (s.paid().length > 0) {
                sb.append(" paying ");
                for (int u : s.paid()) sb.append(maskName(u & 63));
            }
            sb.append(" makes ");
            for (int u : s.made()) sb.append(maskName(u & 63)).append(' ');
            sb.setLength(sb.length() - 1);
        }
        return sb.toString();
    }

    /** Uses a source whose own cost is paid with mana from another source (a chain). */
    static boolean usesChain(List<Step> w) {
        if (w == null) return false;
        for (Step s : w) if (!s.o().manaCost.isEmpty()) return true;
        return false;
    }
}
