// mtg-ar bridge. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import forge.ai.ComputerUtilMana;
import forge.game.card.Card;
import forge.game.card.CardLists;
import forge.game.mana.ManaCostBeingPaid;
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
                    // 0.3.3 (review): "the first historic spell each turn" (Peri Brown) grants nothing after that spell
                    if (!st.checkMode(StaticAbilityMode.Continuous) || st.isSuppressed() || !st.checkConditions()) continue;
                    String zone = st.getParam("AffectedZone"), kw = st.getParam("AddKeyword"), affected = st.getParam("Affected");
                    if (zone == null || !zone.contains("Stack") || kw == null || affected == null) continue;
                    // 0.3.3 (review: Ironheart, Bonecrusher Giant castable as Stomp: the turn ended by itself): the face that is cast
                    Card face = sa.getAlternateHost(card);   // null: the card as it is
                    if (!affects(affected, face == null ? card : face, card, src, player)) continue;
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
     * 0.3.3 (review: Chief Engineer, an artifact and untapped creatures: the turn ended by itself): is there enough to convoke,
     * improvise, delve, emerge or assist with, as granted on the stack, for this spell? Counts only (colours are not looked
     * at): one mana for each such creature, artifact, card or friend's mana, on top of `mana` of your own. price: its cost.
     * A permanent whose own mana is in `mana` (board) can't be tapped again, and only convoke can pay a coloured symbol. An
     * emerge grant (Herigast) isn't counted here: it is an option of its own, checked exactly (emerge).
     */
    static boolean helpOnStack(SpellAbility sa, Player p, Price price, int mana, ChainPay.Board board) {
        boolean convoke = false, improvise = false, delve = false, assist = false;
        for (String g : grantsOnStack(sa, p)) {
            String k = g.substring(0, g.indexOf('\u0000'));
            convoke |= k.equals("Convoke");
            improvise |= k.equals("Improvise");
            delve |= k.equals("Delve");
            assist |= k.equals("Assist");
        }
        int any = 0, generic = (delve ? p.getCardsIn(ZoneType.Graveyard).size() : 0) + (assist ? friendsMana(p) : 0);
        if (convoke || improvise)
            for (Card c : p.getCardsIn(ZoneType.Battlefield)) {
                boolean creature = convoke && c.isCreature();
                if (!creature && !(improvise && c.isArtifact()) || !forge.game.card.CardPredicates.CAN_TAP.test(c)) continue;
                if (CastBack.genericFrom(board.byCard.get(c), sa) > 0) continue;
                if (creature) any++; else generic++;
            }
        if (any + generic == 0 || price == null) return any + generic > 0;
        int need = 0;
        for (forge.card.mana.ManaCostShard s : price.cost().getUnpaidShards())
            if (!s.isPhyrexian() && s != forge.card.mana.ManaCostShard.X && !(s.isBlack() && p.hasKeyword("PayLifeInsteadOf:B"))) need++;
        // 0.3.3 (review: Inspiring Statuary, six artifacts, Spectral Procession: the turn ended by itself): {2/W} may be paid as
        // {2}, and improvise pays both of them (CR 702.126a: the generic mana in the total cost)
        int gen = price.cost().getGenericManaAmount(), two = 0;
        for (forge.card.mana.ManaCostShard s : price.cost().getUnpaidShards()) if (s.isOr2Generic()) two++;
        int g = Math.min(generic, gen);
        return need - g - Math.min(two, (generic - g) / 2) <= mana + any;
    }

    /**
     * Does "Affected$ Instant.wasCastByYou,Sorcery.wasCastByYou" (as it will read on the stack) cover this card in hand?
     * The type part must match; "...ByYou" / "YouCtrl" / "YouOwn" parts need the static's controller to be this player.
     * card: the face that is cast; real: the card itself (its zone).
     */
    static boolean affects(String affected, Card card, Card real, Card src, Player player) {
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
            // 0.3.3 (review): "Card.Artifact+YouCtrl+wasCast" (Chief Engineer) counted for every card, not only artifacts
            if (rest.contains("wasCastFromExile") && !real.isInZone(ZoneType.Exile)) continue;
            String is = java.util.Arrays.stream(rest.split("\\+")).filter(w -> !w.isEmpty() && !w.contains("Cast") && !w.contains("Ctrl") && !w.contains("Own")
                    && !w.contains("MayPlaySource")).collect(java.util.stream.Collectors.joining("+"));
            if (!is.isEmpty() && !card.isValid("Card." + is, player, src, null)) continue;
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ the cost as it will be once cast

    /**
     * The mana this spell or ability will cost with X = x: Forge's own test cost (tax, reducers, increasers, convoke and
     * waterbend helpers), plus what Forge only counts once the spell is on the stack (adjust). Call with an AI controller in
     * place (no prompts). For an emerge or offering spell Forge's pick stays marked: call release when done.
     */
    static ManaCostBeingPaid cost(SpellAbility sa, Player p, int x) {
        Integer was = sa.getXManaCostPaid();
        try {
            // 0.3.3 (PC-7b: "you can afford up to 0" with Waterbend {X}): how much can be tapped for is X itself, read from here
            if (x > 0) sa.setXManaCostPaid(x);
            ManaCostBeingPaid c = ComputerUtilMana.calculateManaCost(sa.getPayCosts(), sa, p, true, x > 0 && !xInMana(sa) ? 0 : x, false);
            adjust(c, sa, p);
            java.util.Map<SpellAbility, Price> seen = SEEN.get();
            if (seen != null && x == 0) seen.put(sa, new Price(c, 0));
            else if (seen != null && x == 1) seen.putIfAbsent(sa, new Price(c, 1));
            return c;
        } finally {
            if (x > 0) sa.setXManaCostPaid(was);
        }
    }

    /**
     * 0.3.3 (run 5: Simic Manipulator with three counters, one Island and an opponent's Grizzly Bears: your main phase was passed):
     * is X paid with mana at all? Forge's test adds X mana also when X is counters to remove or Knights to tap, so those
     * abilities looked too expensive and weren't even offered. A raised cost can bring the {X} (see xCost).
     */
    static boolean xInMana(SpellAbility sa) {
        forge.game.cost.Cost cost = sa.getPayCosts();
        if (cost == null || cost.getTotalMana() != null && cost.getTotalMana().countX() > 0) return true;
        forge.card.mana.ManaCost raised = forge.game.cost.CostAdjustment.adjust(cost, sa, false).getTotalMana();
        return raised != null && raised.countX() > 0;
    }

    // ------------------------------------------------------------------ the price an option shows (costNow)

    /** A cost worked out for X = x (0 or 1). */
    record Price(ManaCostBeingPaid cost, int x) {}

    /** Set while a priority's options are scanned: every cost worked out for them, so none is worked out again to show it. */
    static final ThreadLocal<java.util.Map<SpellAbility, Price>> SEEN = new ThreadLocal<>();

    /**
     * 0.3.3 (player report, Eluge: the card in hand kept its printed price though her discount paid it): the mana this option
     * costs now, "{0}" for nothing, or null: the same as shown (the mana already on the option), or not certain (it depends on
     * targets, on X, or on what you tap, sacrifice or exile for it). later: the board's cost changes that depend on a later
     * choice, read once per question and only when a price differs.
     */
    static String priceNow(Price price, SpellAbility sa, String shown, Player p, java.util.List<StaticAbility>[] later) {
        try {
            if (price == null || sa.getPayCosts() == null || !sa.getPayCosts().hasManaCost()) return null;
            Card host = sa.getHostCard();
            if (host == null || sa.isEmerge() || sa.isOffering() || sa.isHarmonize() || sa.hasParam("TapCreaturesForMana")
                    || (sa.getMaxWaterbend() != null && sa.getMaxWaterbend() > 0)) return null;
            for (forge.game.keyword.Keyword k : new forge.game.keyword.Keyword[] { forge.game.keyword.Keyword.CONVOKE, forge.game.keyword.Keyword.IMPROVISE,
                    forge.game.keyword.Keyword.DELVE, forge.game.keyword.Keyword.ASSIST }) if (sa.isSpell() && host.hasKeyword(k)) return null;
            forge.card.mana.ManaCost printed = sa.getPayCosts().getTotalMana();
            int xs = printed.countX(), generic = price.cost().getGenericManaAmount() - price.x() * xs;
            // 0.3.3 (review: Torgaar, Dargo, Gorex): "costs {2} less for each creature sacrificed this way" is chosen while casting
            if (xs == 0 && "Count$xPaid".equals(sa.getSVar("X"))) return null;
            if (xs > 0) {
                // the X itself may take a reduction ({X}{R} with a Ruby Medallion): only certain while other generic mana is left
                if (generic <= 0 || price.cost().getConvertedManaCost() - price.x() * xs <= 1 || sa.getXColor() != null
                        || sa.getPayCosts().getCostMana().getXMin() > 0
                        || host.hasKeyword("Spend only colored mana on X. No more than one mana of each color may be spent this way.")) return null;
            }
            java.util.List<String> left = new java.util.ArrayList<>();
            for (forge.card.mana.ManaCostShard s : price.cost().getUnpaidShards())
                if (s != forge.card.mana.ManaCostShard.GENERIC && s != forge.card.mana.ManaCostShard.X && s != forge.card.mana.ManaCostShard.COLORED_X) left.add(s.toString());
            StringBuilder now = new StringBuilder("{X}".repeat(xs));
            if (generic > 0) now.append('{').append(generic).append('}');
            for (forge.card.mana.ManaCostShard s : printed) if (left.remove(s.toString())) now.append(s);   // in the printed order
            for (String s : left) now.append(s);
            String out = now.isEmpty() ? "{0}" : now.toString();
            if (symbols(out).equals(symbols(shown))) return null;
            if (later[0] == null) later[0] = decidedLater(p.getGame().getCardsIn(java.util.List.of(ZoneType.Battlefield, ZoneType.Stack, ZoneType.Command)));
            for (java.util.List<StaticAbility> l : java.util.List.of(later[0], decidedLater(java.util.List.of(host))))
                for (StaticAbility st : l) if (mayChange(st, sa, p, xs > 0)) return null;
            for (String k : new String[] { "ReduceCost", "RaiseCost" })
                if (sa.hasParam(k) && (sa.getParam(k) + sa.getSVar(sa.getParam(k))).contains("Target")) return null;
            return out;
        } catch (RuntimeException e) {
            return null;   // only a label
        }
    }

    /**
     * Could this play take less mana than its cost says now, by something else than mana (convoke, improvise, delve, emerge,
     * offering, waterbend, harmonize) or by a discount that isn't fixed yet (targets, what you sacrifice, a count, a condition)?
     * For ChainPay's upper limit, which is only right for a cost that can't get smaller. A fixed discount (Ruby Medallion) is in
     * the cost already. Assist isn't here: ChainPay counts it itself. True on any doubt.
     */
    static boolean mayCostLess(SpellAbility sa, Player p) {
        Card c = sa.getHostCard();
        if (c != null && sa.isSpell()) for (forge.game.keyword.Keyword k : new forge.game.keyword.Keyword[] { forge.game.keyword.Keyword.CONVOKE,
                forge.game.keyword.Keyword.IMPROVISE, forge.game.keyword.Keyword.DELVE }) if (c.hasKeyword(k)) return true;
        return mayCostLessBesides(sa, p);
    }

    /** The same, its own convoke, improvise and delve left out (ChainPay counts what they can add). */
    static boolean mayCostLessBesides(SpellAbility sa, Player p) {
        try {
            Card host = sa.getHostCard();
            if (host == null || sa.isEmerge() || sa.isOffering() || sa.isHarmonize() || sa.hasParam("TapCreaturesForMana") || sa.hasParam("ReduceCost")
                    || (sa.getMaxWaterbend() != null && sa.getMaxWaterbend() > 0) || otherWaysOnStack(sa, p)) return true;
            if (sa.getPayCosts().getTotalMana().countX() == 0 && "Count$xPaid".equals(sa.getSVar("X"))) return true;   // Torgaar, as in priceNow
            java.util.List<Card> from = new java.util.ArrayList<>();
            for (Card c : p.getGame().getCardsIn(java.util.List.of(ZoneType.Battlefield, ZoneType.Stack, ZoneType.Command))) from.add(c);
            from.add(host);
            Card face = sa.getAlternateHost(host);
            if (face != null) from.add(face);
            for (Card c : from)
                for (StaticAbility st : c.getStaticAbilities()) {
                    boolean less = st.checkMode(StaticAbilityMode.ReduceCost);
                    if (!less && !st.checkMode(StaticAbilityMode.SetCost)) continue;
                    if (!st.matchesValidParam("Activator", p) || (!st.matchesValidParam("ValidCard", host) && (face == null || !st.matchesValidParam("ValidCard", face)))) continue;
                    if (!less) { if (!st.hasParam("RaiseTo")) return true; continue; }   // Trinisphere only makes it more
                    if (st.hasParam("UpTo") || byModes(st) || byTarget(st) || !st.getParamOrDefault("Amount", "").matches("\\d+")) return true;
                    for (String k : st.getMapParams().keySet())
                        if (k.startsWith("IsPresent") || k.startsWith("Present") || k.startsWith("CheckSVar") || k.startsWith("Condition") || k.equals("Relative")) return true;
                }
            return false;
        } catch (RuntimeException e) {
            return true;
        }
    }

    /** The mana symbols a cost text starts with, sorted, without {0}. */
    private static java.util.List<String> symbols(String cost) {
        java.util.List<String> out = new java.util.ArrayList<>();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\G\\{([^}]+)\\}").matcher(cost);
        while (m.find()) if (!m.group(1).equals("0") && !m.group(1).equals("T") && !m.group(1).equals("Q")) out.add(m.group(1));
        java.util.Collections.sort(out);
        return out;
    }

    /** These cards' cost changes that depend on targets, modes, a number you choose, or (Trinisphere) on the X. */
    private static java.util.List<StaticAbility> decidedLater(Iterable<Card> cards) {
        java.util.List<StaticAbility> out = new java.util.ArrayList<>();
        for (Card c : cards)
            for (StaticAbility st : c.getStaticAbilities()) {
                boolean set = st.checkMode(StaticAbilityMode.SetCost);
                if (!set && !st.checkMode(StaticAbilityMode.ReduceCost) && !st.checkMode(StaticAbilityMode.RaiseCost)) continue;
                if (set || st.hasParam("UpTo") || byModes(st) || byTarget(st)) out.add(st);
            }
        return out;
    }

    private static boolean byModes(StaticAbility st) { return st.getParamOrDefault("Amount", "").matches("Strive|Escalate|Spree|Tiered"); }

    /** ValidTarget$, or an amount or condition read from the targets. */
    private static boolean byTarget(StaticAbility st) {
        for (java.util.Map.Entry<String, String> e : st.getMapParams().entrySet())
            if (!e.getKey().equals("Description") && (e.getKey().contains("Target") || (e.getValue() + st.getSVar(e.getValue())).contains("Target"))) return true;
        return false;
    }

    /** Could this cost change (from decidedLater) still apply to, or stop applying to, this play? */
    private static boolean mayChange(StaticAbility st, SpellAbility sa, Player p, boolean x) {
        String type = st.getParamOrDefault("Type", "");
        if (type.equals("Spell") && !sa.isSpell() || type.equals("Ability") && sa.isSpell()) return false;
        if (!st.matchesValidParam("ValidCard", sa.getHostCard()) || !st.matchesValidParam("Activator", p)) return false;
        if (st.checkMode(StaticAbilityMode.SetCost) && x || st.hasParam("UpTo") || byModes(st)) return true;
        if (!byTarget(st)) return false;
        for (SpellAbility s = sa; s != null; s = s.getSubAbility()) if (s.usesTargeting() || s.getApi() == forge.game.ability.ApiType.Charm) return true;
        return false;
    }

    /** The most different targets looked at for one play (withTarget). */
    private static final int TARGET_LOOK = 60;

    /**
     * fb-0101 (Cloud, Planet's Champion, tapped out: "equip abilities you activate that target Cloud cost {2} less" was never offered
     * as payable, and the turn ended by itself): the cost is looked at before a target is chosen, so what only some targets make
     * cheaper counted in full. For a play that can't be paid as it stands: is there a legal target with which it can? NO also when
     * no target changes its cost. The targets are tried on the ability itself, and what it had is put back. Call with an AI
     * controller in place, X as in CastBack.payableAt.
     */
    static ChainPay.Verdict withTarget(SpellAbility sa, Player p, int x, ChainPay.Board[] board) {
        java.util.Map<SpellAbility, Price> seen = SEEN.get();
        SEEN.remove();   // these prices are not what the option costs
        try {
            Card host = sa.getHostCard();
            boolean charm = sa.getApi() == forge.game.ability.ApiType.Charm;
            if (host == null || !charm && !aims(sa)) return ChainPay.Verdict.NO;
            java.util.List<Card> from = new java.util.ArrayList<>();
            for (Card c : p.getGame().getCardsIn(java.util.List.of(ZoneType.Battlefield, ZoneType.Stack, ZoneType.Command))) from.add(c);
            if (!from.contains(host)) from.add(host);
            Card face = sa.getAlternateHost(host);
            if (face != null) from.add(face);
            java.util.List<StaticAbility> cheaper = new java.util.ArrayList<>();   // "... if it targets a tapped creature"
            boolean counts = sa.hasParam("ReduceCost") && readsTarget(sa, sa.getParam("ReduceCost"), 0);   // "where X is the power of the creature it targets"
            for (Card c : from)
                for (StaticAbility st : c.getStaticAbilities()) {
                    if (!(st.checkMode(StaticAbilityMode.ReduceCost) || st.checkMode(StaticAbilityMode.RaiseCost) && st.hasParam("UnlessValidTarget"))) continue;
                    String type = st.getParamOrDefault("Type", "");
                    if (type.equals("Spell") && !sa.isSpell() || type.equals("Ability") && sa.isSpell() || !st.matchesValidParam("Activator", p)
                            || !st.matchesValidParam("ValidSpell", sa) || !st.matchesValidParam("ValidCard", host) && (face == null || !st.matchesValidParam("ValidCard", face))) continue;
                    if (st.hasParam("ValidTarget")) cheaper.add(st);
                    else counts |= readsTarget(st, st.getParamOrDefault("Amount", ""), 0);
                }
            if (cheaper.isEmpty() && !counts) return ChainPay.Verdict.NO;
            if (!charm) return withTarget(sa, sa, cheaper, counts, p, x, board);
            // a charm's modes are only part of it once they are chosen: each is put there for the look
            if (sa.getSubAbility() != null || sa.getAdditionalAbilityList("Choices") == null || !CastQuestions.withEachMode(sa, p).isEmpty()) return ChainPay.Verdict.NO;
            ChainPay.Verdict best = ChainPay.Verdict.NO;
            for (forge.game.spellability.AbilitySub mode : sa.getAdditionalAbilityList("Choices")) {
                if (!aims(mode)) continue;
                SpellAbility parent = mode.getParent();
                try {
                    sa.setSubAbility(mode);
                    if (!forge.ai.ComputerUtilAbility.isFullyTargetable(sa)) continue;
                    ChainPay.Verdict v = withTarget(sa, mode, cheaper, counts, p, x, board);
                    if (v == ChainPay.Verdict.YES) return v;
                    if (v == ChainPay.Verdict.UNKNOWN) best = v;
                } finally {
                    sa.setSubAbility(null);
                    mode.setParent(parent);
                }
            }
            return best;
        } catch (RuntimeException e) {
            return ChainPay.Verdict.NO;   // Forge's answer stands
        } finally {
            if (seen != null) SEEN.set(seen);
        }
    }

    private static ChainPay.Verdict withTarget(SpellAbility sa, SpellAbility first, java.util.List<StaticAbility> cheaper, boolean counts, Player p, int x, ChainPay.Board[] board) {
        ChainPay.Verdict best = ChainPay.Verdict.NO;
        int looked = 0;
        for (SpellAbility s = first; s != null; s = s.getSubAbility()) {
            if (!s.usesTargeting()) continue;
            java.util.List<forge.game.GameObject> all = new java.util.ArrayList<>(s.getTargetRestrictions().getAllCandidates(s));
            if (s.getTargetRestrictions().getZone().contains(ZoneType.Stack))
                for (forge.game.spellability.SpellAbilityStackInstance si : p.getGame().getStack()) if (s.canTargetSpellAbility(si.getSpellAbility())) all.add(si.getSpellAbility());
            java.util.Set<String> alike = new java.util.HashSet<>();   // a thousand Treasures are one look
            forge.game.spellability.TargetChoices was = s.getTargets();
            try {
                for (forge.game.GameObject o : all) {
                    if (s.getApi() == forge.game.ability.ApiType.Attach && o.equals(s.getHostCard().getEntityAttachedTo())) continue;   // it is there already: nothing to wait for
                    boolean may = counts;
                    for (StaticAbility st : cheaper)
                        may = may || o.isValid(st.getParam("ValidTarget").split(","), st.getHostCard().getController(), st.getHostCard(), s);
                    if (!may || o instanceof Card c && !alike.add(c.getName() + "|" + c.getController() + "|" + c.getNetPower() + "|" + c.getNetToughness() + "|" + c.isTapped() + "|" + c.getColor() + "|" + c.getCounters())) continue;
                    if (++looked > TARGET_LOOK) return ChainPay.Verdict.UNKNOWN;
                    s.resetTargets();
                    s.getTargets().add(o);
                    Boolean paid = CastBack.payableAt(p, sa, x, board);
                    if (Boolean.TRUE.equals(paid)) return ChainPay.Verdict.YES;
                    if (paid == null) best = ChainPay.Verdict.UNKNOWN;
                }
                if (counts && s.getMaxTargets() > 1) {   // "{1} less for each creature it targets": as many as it may take
                    s.resetTargets();
                    for (forge.game.GameObject o : all) if (s.getTargets().size() < s.getMaxTargets() && s.canTarget(o)) s.getTargets().add(o);
                    if (Boolean.TRUE.equals(CastBack.payableAt(p, sa, x, board))) return ChainPay.Verdict.YES;
                }
            } finally {
                s.setTargets(was);
            }
        }
        return best;
    }

    private static boolean aims(SpellAbility sa) {
        for (SpellAbility s = sa; s != null; s = s.getSubAbility()) if (s.usesTargeting()) return true;
        return false;
    }

    /** Is this number of a script read from the targets, itself or through the numbers it names ("Count$Compare Y GE8.3.0")? */
    private static boolean readsTarget(forge.game.CardTraitBase of, String number, int depth) {
        if (number.contains("Targeted")) return true;
        if (depth < 4)
            for (String w : number.split("\\W+")) {
                String more = w.isEmpty() ? "" : of.getSVar(w);
                if (!more.isEmpty() && readsTarget(of, more, depth + 1)) return true;
            }
        return false;
    }

    /**
     * The mana cost with the X you are asked for. 0.3.3 (PC-7b: Foggy Swamp Visions and Waterbender's Restoration asked for X
     * without "you can afford up to N"): their Waterbend {X} is an additional cost, which Forge adds only when paying, after
     * it has asked for X.
     */
    static forge.card.mana.ManaCost xCost(SpellAbility sa) {
        forge.game.cost.Cost cost = sa.getPayCosts();
        forge.card.mana.ManaCost mana = cost == null ? null : cost.getTotalMana();
        if (cost == null || !sa.isSpell() || (mana != null && mana.countX() > 0)) return mana;
        forge.card.mana.ManaCost raised = forge.game.cost.CostAdjustment.adjust(cost, sa, false).getTotalMana();
        return raised != null && raised.countX() > 0 ? raised : mana;
    }

    /** Generic mana that comes off this spell but isn't in Forge's test cost: affinity on the stack, a tax paid in life, harmonize. */
    static int off(SpellAbility sa, Player p) { return affinityOnStack(sa, p) + taxInLife(sa, p) + harmonizeHelp(sa, p); }

    static void adjust(ManaCostBeingPaid c, SpellAbility sa, Player p) {
        int off = off(sa, p);
        if (off <= 0) return;
        c.decreaseGenericMana(Math.min(off, c.getGenericManaAmount()));
        raiseTo(c, sa, p);
    }

    /**
     * 0.3.3 (PC-10f: with Witherbloom and Trinisphere, Heroic Intervention glowed for one Forest but costs {2}{G}): "each
     * spell that would cost less than three mana costs three" comes after every reduction, so it is applied again here.
     */
    static void raiseTo(ManaCostBeingPaid c, SpellAbility sa, Player p) {
        for (Card src : p.getGame().getCardsIn(java.util.List.of(ZoneType.Battlefield, ZoneType.Command))) {
            for (StaticAbility st : src.getStaticAbilities()) {
                if (!st.checkMode(StaticAbilityMode.SetCost) || !st.hasParam("RaiseTo") || !st.checkConditions()) continue;
                if ("Spell".equals(st.getParam("Type")) && !sa.isSpell()) continue;
                if (!st.matchesValidParam("ValidCard", sa.getHostCard()) || !st.matchesValidParam("ValidSpell", sa)
                        || !st.matchesValidParam("Activator", p)) continue;
                int more = Integer.parseInt(st.getParam("Amount")) - c.getConvertedManaCost();
                if (more > 0) c.increaseGenericMana(more);
            }
        }
    }

    /**
     * 0.3.3 (CO-4: Liesa, Shroud of Dusk looked unaffordable and showed her tax as mana): "Rather than pay {2} for each
     * previous time you've cast this spell from the command zone, pay 2 life that many times". That rule of hers works only
     * on the stack, so Forge's test still counted the {2}s. The life she costs instead of her tax now; 0 for any other card.
     */
    static int taxInLife(SpellAbility sa, Player p) {
        try {
            Card card = sa.getHostCard();
            if (card == null || !sa.isSpell() || !card.isCommander() || !card.isInZone(ZoneType.Command)) return 0;
            for (StaticAbility st : card.getStaticAbilities()) {
                if (!st.checkMode(StaticAbilityMode.ReduceCost) || !"Stack".equals(st.getParam("EffectZone"))
                        || !st.getParamOrDefault("ValidCard", "").contains("wasCastFromCommand") || st.hasParam("Color")) continue;
                return Math.max(0, forge.game.ability.AbilityUtils.calculateAmount(card, st.getParam("Amount"), st));
            }
        } catch (RuntimeException e) {
            // only a hint
        }
        return 0;
    }

    /**
     * 0.3.3 (new-cards audit #4): harmonize may tap one creature for its power off the generic cost. Creatures that make mana
     * are left out (they can't do both), and nothing is counted once a creature was chosen for this cast.
     */
    static int harmonizeHelp(SpellAbility sa, Player p) {
        try {
            if (!sa.isHarmonize() || sa.getPayCosts() == null) return 0;
            for (forge.game.cost.CostPart part : sa.getPayCosts().getCostParts())
                if (String.valueOf(part.getType()).contains("powerEQ")) return 0;
            int best = 0;
            for (Card c : p.getCreaturesInPlay())
                if (forge.game.card.CardPredicates.CAN_TAP.test(c) && c.getManaAbilities().isEmpty()) best = Math.max(best, c.getNetPower());
            return best;
        } catch (RuntimeException e) {
            return 0;   // only a hint
        }
    }

    // ------------------------------------------------------------------ emerge

    /** Takes back the marks Forge's test leaves on an emerge / offering pick ("used to pay": it would make no mana). */
    static void release(SpellAbility sa) {
        try {
            if (sa.isEmerge() && sa.getSacrificedAsEmerge() != null) { sa.getSacrificedAsEmerge().setUsedToPay(false); sa.resetSacrificedAsEmerge(); }
            if (sa.isOffering() && sa.getSacrificedAsOffering() != null) { sa.getSacrificedAsOffering().setUsedToPay(false); sa.resetSacrificedAsOffering(); }
        } catch (RuntimeException e) {
            // only marks of a test
        }
    }

    /**
     * What is worth trying as this emerge cost's sacrifice. 0.3.3 (CA-19, review: a full search for each creature on a wide
     * board): only its mana value comes off the cost, so of the creatures that make no mana the biggest is enough, and also of
     * those that are only tapped for the same other card (Springleaf Drum). A creature with mana of its own is tried by itself.
     */
    private static java.util.List<Card> emergeFodder(SpellAbility sa, Player p, ChainPay.Board board) {
        java.util.Map<String, Card> best = new java.util.LinkedHashMap<>();
        if (!(sa.getKeyword() instanceof forge.game.keyword.Emerge em)) return java.util.List.of();
        for (Card c : CardLists.getValidCards(p.getCardsIn(ZoneType.Battlefield), em.getValidType(), p, sa.getHostCard(), sa))
            if (c.canBeSacrificedBy(sa, false)) best.merge(manaKind(board, c), c, (a, b) -> b.getCMC() > a.getCMC() ? b : a);
        return new java.util.ArrayList<>(best.values());
    }

    /** Creatures with the same word here lose the same mana when sacrificed. */
    private static String manaKind(ChainPay.Board board, Card c) {
        // 0.3.3 (CA-19, review): Urza taps other cards for mana, so he isn't one of the creatures that make none
        for (java.util.List<ChainPay.Opt> l : board.byCard.values()) for (ChainPay.Opt o : l) if (ChainPay.tapsFor(o, c)) return c.getName() + "/" + c.getCMC();
        java.util.List<ChainPay.Opt> opts = board.byCard.get(c);
        if (opts == null || opts.isEmpty()) return "";
        java.util.TreeSet<Integer> by = new java.util.TreeSet<>();
        for (ChainPay.Opt o : opts) {
            if (!o.tapsAnother || o.ability == null || o.ability.getHostCard() == null) return c.getName() + "/" + c.getCMC();
            by.add(o.ability.getHostCard().getId());
        }
        return "taps for " + by;
    }

    /** The emerge cost when this card is the one sacrificed. */
    private static ManaCostBeingPaid emergeCost(SpellAbility sa, Player p, Card pick) {
        ManaCostBeingPaid[] out = { null };
        p.runWithController(() -> out[0] = cost(sa, p, 0), new forge.ai.PlayerControllerAi(p.getGame(), p, p.getOriginalLobbyPlayer()) {
            @Override
            public forge.game.card.CardCollectionView choosePermanentsToSacrifice(SpellAbility s, int min, int max, forge.game.card.CardCollectionView valid, String message) {
                return new forge.game.card.CardCollection(pick);
            }
        });
        release(sa);
        return out[0];
    }

    /**
     * 0.3.3 (CA-19: Elder Deep-Fiend with two Islands and Craw Wurm: "looks 6 short", though emerging it costs {U}{U}): Forge's
     * test lets its AI pick the sacrifice, or none. Here every creature is tried: YES when one makes the cost payable without
     * that creature's own mana, NO when none does. UNKNOWN when it takes mana made with that creature before the cast (review:
     * tap three artifacts for Urza, then sacrifice him: the turn ended by itself): Forge won't tap it once it is chosen.
     */
    static ChainPay.Result emerge(ChainPay.Board board, SpellAbility sa, Player p) {
        ChainPay.Verdict v = ChainPay.Verdict.NO;
        for (Card c : emergeFodder(sa, p, board)) {
            ChainPay.Verdict one = ChainPay.check(ChainPay.without(board, c), sa, p, emergeCost(sa, p, c)).verdict();
            if (one == ChainPay.Verdict.YES) return new ChainPay.Result(one, java.util.List.of());
            if (one == ChainPay.Verdict.UNKNOWN) v = one;
            if (v != ChainPay.Verdict.NO) continue;
            ChainPay.Board first = ChainPay.tappedFirst(board, c);
            if (first != null && ChainPay.check(first, sa, p, emergeCost(sa, p, c)).verdict() != ChainPay.Verdict.NO) v = ChainPay.Verdict.UNKNOWN;
        }
        return new ChainPay.Result(v, java.util.List.of());
    }

    /** The fewest extra mana that would pay this emerge cost, over everything that could be sacrificed; -1: can't tell. */
    static int emergeShort(SpellAbility sa, Player p, ChainPay.Board board) {
        java.util.Map<SpellAbility, Integer> known = SHORT.get();
        if (known != null && known.containsKey(sa)) return known.get(sa);
        int best = -1;
        for (Card c : emergeFodder(sa, p, board)) {
            int n = CastWhy.shortfall(sa, p, emergeCost(sa, p, c), new ChainPay.Board[] { ChainPay.without(board, c) });
            if (n > 0 && (best < 0 || n < best)) best = n;
        }
        if (known != null) known.put(sa, best);
        return best;
    }

    /** The emerge shortfalls worked out in the scan that is running (CastWhy.record); null outside it. */
    static final ThreadLocal<java.util.Map<SpellAbility, Integer>> SHORT = new ThreadLocal<>();

    // ------------------------------------------------------------------ assist

    /**
     * 0.3.3 (CA-10: Huddle Up with two Islands and a friend with lands: your turn passed): the most mana another person at the
     * table could pay for an Assist spell. An AI player helps only its own team, and not every time (Forge's attemptToAssist):
     * in Team battle an AI ally counts (0.3.3, CA-10), an AI rival never does. The answer it leads to is "maybe" at best.
     */
    static int friendsMana(Player p) {
        int best = 0;
        try {
            for (Player q : p.getGame().getPlayers())
                if (q != p && (!q.getController().isAI() || p.getAllies().contains(q))) best = Math.max(best, ComputerUtilMana.getAvailableManaEstimate(q, true));
        } catch (RuntimeException e) {
            // only a hint
        }
        return best;
    }
}
