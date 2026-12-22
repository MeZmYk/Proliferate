// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import forge.ai.ComputerUtilAbility;
import forge.ai.ComputerUtilMana;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.card.CardLists;
import forge.game.cost.CostPayment;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.staticability.StaticAbility;
import forge.game.staticability.StaticAbilityCantBeCast;
import forge.game.staticability.StaticAbilityMode;
import forge.game.zone.ZoneType;

/**
 * R16 castable (owner report: "Jaya's Immolating Inferno isn't glowing and I can't even click it"): a short plain-English
 * reason for each card in your hand (and your commander in the command zone) that you can't play right now, worked out
 * from Forge's own checks each time you get priority: "Legendary sorcery: you need a legendary creature or planeswalker",
 * "Sorcery speed: only in your main phase, with an empty stack", "Not enough mana (needs 2 more)", "No legal targets",
 * "You already played a land this turn", "Rule of Law stops you casting this right now"...
 *
 * BridgeController.record runs on the game thread at every priority of a bridge seat (it already scans what is playable
 * there); ViewJson.view adds the reasons to that seat's own hand / command-zone cards as "cantCast" while it is still the
 * same turn and step (a reason from an older step is left out: the table then falls back to its own timing guess).
 * Only a hint: any failure leaves the card without a reason, never breaks the view or the priority question.
 */
final class CastWhy {
    private CastWhy() {}

    /**
     * The reasons from this player's last priority (card id -> reason; seen = every card looked at, playable ones too),
     * with the turn and step they were made in.
     */
    private record Snapshot(int turn, String phase, Map<Integer, String> why, java.util.Set<Integer> seen) {}

    private static final Map<Player, Snapshot> LAST = Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * Work out the reasons for this priority. Call with the AI controller in place (no prompts) and the list
     * BridgeController.playableAbilities just made. Returns card id -> reason (also kept for ViewJson.view).
     */
    static Map<Integer, String> record(Game game, Player player, List<BridgeController.Playable> playable) {
        Map<Integer, String> why = new HashMap<>();
        java.util.Set<Integer> seen = new java.util.HashSet<>();
        try {
            Map<Integer, Boolean> offered = new HashMap<>();   // card id -> any non-mana option affordable
            Map<Integer, SpellAbility> unaffordable = new HashMap<>();
            Map<Integer, ChainPay.Verdict> chainOf = new HashMap<>();   // ChainPay's verdict for that option
            for (BridgeController.Playable p : playable) {
                SpellAbility sa = p.sa();
                if (sa.isManaAbility() || sa.getHostCard() == null) continue;
                int id = sa.getHostCard().getId();
                offered.merge(id, p.affordable(), Boolean::logicalOr);
                if (!p.affordable() && (sa.isSpell() || sa.isLandAbility())) { unaffordable.putIfAbsent(id, sa); chainOf.putIfAbsent(id, p.chain()); }
            }
            int[] avail = { Integer.MIN_VALUE };   // mana this player could make (Forge's estimate), computed when needed
            for (Card c : cardsToExplain(player)) {
                seen.add(c.getId());
                Boolean any = offered.get(c.getId());
                if (Boolean.TRUE.equals(any)) continue;   // playable now: nothing to explain
                String r;
                if (any != null) {   // offered, but Forge thinks it can't be paid for
                    SpellAbility sa = unaffordable.get(c.getId());
                    List<SpellAbility> kicked = sa == null ? List.of() : kickedOnly(sa, player);
                    r = sa == null ? "Not enough mana" : manaReason(kicked.isEmpty() ? sa : kicked.get(0), player, avail, chainOf.get(c.getId()));
                    if (!kicked.isEmpty() && kicked.get(0).isKicked()) r = r.replaceFirst("^(Not enough mana|Might not be enough mana)", "$1 to kick it") + "; without the kicker it has no target";
                } else {
                    r = diagnose(game, player, c, avail, true);
                }
                if (r != null) why.put(c.getId(), r);
            }
        } catch (RuntimeException e) {
            // only a hint
        }
        Object phase = game.getPhaseHandler().getPhase();
        LAST.put(player, new Snapshot(game.getPhaseHandler().getTurn(), String.valueOf(phase), why, seen));
        return why;
    }

    /** Your hand, and your commanders waiting in the command zone. */
    private static List<Card> cardsToExplain(Player player) {
        List<Card> out = new java.util.ArrayList<>(player.getCardsIn(ZoneType.Hand));
        for (Card c : player.getCardsIn(ZoneType.Command)) if (c.isCommander() && c.getOwner() == player) out.add(c);
        return out;
    }

    /**
     * Why this card (not offered at all) can't be played now; null when it can't be told. full = false: only the quick
     * checks that need no mana or target scan (split second, legendary, timing, land drops, "can't be cast" effects), for
     * ViewJson between priorities.
     */
    private static String diagnose(Game game, Player player, Card card, int[] avail, boolean full) {
        // the card's own spells (Forge's getAllPossibleAbilities drops the ones it can't cast at all, which are the very ones
        // to explain); a modal double-faced card's back face too
        List<SpellAbility> all = new java.util.ArrayList<>(card.getSpellAbilities());
        if (card.isModal() && card.hasState(forge.card.CardStateName.Backside))
            all.addAll(card.getState(forge.card.CardStateName.Backside).getSpellAbilities());
        SpellAbility spell = null, land = null;
        for (SpellAbility sa : all) {
            if (sa.isLandAbility() && land == null) land = sa;
            else if (sa.isSpell() && spell == null) spell = sa;
        }
        if (spell == null && land == null) return null;
        if (full) { if (spell != null) spell.setActivatingPlayer(player); if (land != null) land.setActivatingPlayer(player); }
        if (spell == null || (card.isLand() && land != null)) return landReason(game, player, card, land);
        if (game.getStack().isSplitSecondOnStack()) return "Split second: nothing can be cast until that spell resolves";
        // CR 205.4e: a legendary instant or sorcery needs a legendary creature or planeswalker
        if ((card.isSorcery() || card.isInstant()) && card.getType().isLegendary() && CardLists.getValidCardCount(
                player.getCardsIn(ZoneType.Battlefield), "Creature.Legendary,Planeswalker.Legendary", player, card, spell) <= 0)
            return "Legendary " + (card.isSorcery() ? "sorcery" : "instant") + ": you need a legendary creature or planeswalker";
        if (!spell.canCastTiming(card, player) && !forge.game.staticability.StaticAbilityCastWithFlash.anyWithFlashNeedsInfo(spell, card, player))
            return game.getPhaseHandler().isPlayerTurn(player) ? "Sorcery speed: only in your main phase, with an empty stack"
                    : "Sorcery speed: only in your own main phase, with an empty stack";
        if (spell.getPayCosts() != null && spell.getPayCosts().hasManaCost() && spell.getPayCosts().getCostMana().getMana().isNoCost())
            return "It has no mana cost, so it can't be cast normally";
        String stopper = stoppedBy(game, player, card, spell);   // Rule of Law, Silence, Drannith Magistrate...
        if (stopper != null) return stopper;
        if (!full) return null;
        if (!spell.getRestrictions().canPlay(card, spell)) return condition(card, "Its casting condition isn't met right now");
        if (!CostPayment.canPayAdditionalCosts(spell.getPayCosts(), spell, false)) {
            String add = sentence(card, "(?i)additional cost");
            return add != null ? "You can't pay its additional cost: \"" + add + "\"" : "You can't pay its additional cost right now";
        }
        if (!targetable(spell)) return "No legal targets";
        if (noLegalMode(spell)) return "No legal targets for any of its modes";   // soak B12
        if (spell.getPayCosts() != null && spell.getPayCosts().hasManaCost() && !ComputerUtilMana.canPayManaCost(spell, player, 0, false)
                && ChainPay.check(spell, player).verdict() != ChainPay.Verdict.YES) return manaReason(spell, player, avail);
        return condition(card, "Can't be cast right now");
    }

    /**
     * Soak B12 (0.2.4 audit, Decisive Denial): a modal spell / ability ("Choose one -") none of whose modes has its targets
     * (no creature of yours to fight with, no spell to counter). Forge's playable test looks only at the modal spell itself
     * (it has no targets), so it was offered as playable; choosing it found no mode to choose and silently gave priority
     * back. Forge's own mode filter (CharmEffect.makePossibleOptions, CR 603.3c) plus each mode's whole target chain. Only
     * for "choose one or more" modals (no "up to" / minimum-0 ones); false when unsure.
     */
    /**
     * 0.3.3 (audit: March of Otherworldly Light, Repeal, Entrancing Melody, Spell Blast were never offered; ~55 scripts):
     * Forge's target check runs with X still 0, so "target ... with mana value X (or less)" found nothing to target. When
     * the cost has an X and a target rule compares with X, X decides the targets: the cast is offered and the targets are
     * checked once X is chosen.
     */
    static final java.util.regex.Pattern X_TARGET = java.util.regex.Pattern.compile("[A-Za-z]+(?:LE|EQ|GE|LT|GT)X(?![A-Za-z])");

    /** "Count$Kicked.A.B" and the like: A when kicked / gift promised / teamwork paid, B when not. */
    static final java.util.regex.Pattern FLAG_COUNT = java.util.regex.Pattern.compile("^Count\\$(Kicked|PromisedGift|Teamwork)[^.]*\\.(\\d+)\\.(\\d+)");

    /**
     * 0.3.3 (hunt batch 1 #7: Tear Asunder with only a creature to exile, Bloodchief's Thirst, Long River's Pull: never
     * offered, because Forge counts the targets with the kicker / gift not chosen): for a spell whose target counts depend on
     * its kicker, gift or teamwork, null when none does; else whether the version with (on) or without it has every target it
     * needs. Read from the scripts' numbers: nothing on the spell is changed.
     */
    static Boolean flagBranchTargetable(SpellAbility sa, boolean on) {
        boolean depends = false;
        try {
            Card host = sa.getHostCard();
            for (SpellAbility s = sa; s != null; s = s.getSubAbility()) {
                if (!s.usesTargeting()) continue;
                String min = s.getParamOrDefault("TargetMin", "1");
                int need;
                java.util.regex.Matcher m = host == null || !host.hasSVar(min) ? null : FLAG_COUNT.matcher(host.getSVar(min));
                if (m != null && m.find()) {
                    depends = true;
                    need = Integer.parseInt(on ? m.group(2) : m.group(3));
                } else {
                    try { need = Integer.parseInt(min); } catch (NumberFormatException e) { need = 1; }
                }
                if (need <= 0) continue;
                if (s.getActivatingPlayer() == null && sa.getActivatingPlayer() != null) s.setActivatingPlayer(sa.getActivatingPlayer());
                if (s.getTargetRestrictions() == null || !s.getTargetRestrictions().hasCandidates(s)) return depends ? Boolean.FALSE : null;
            }
        } catch (RuntimeException e) {
            return null;
        }
        return depends ? Boolean.TRUE : null;
    }

    /**
     * 0.3.3 (channel review of hunt #7: Tear Asunder with two lands looked castable, though only the kicked version had a target
     * and the kicker couldn't be paid): when only the kicked / gifted version has its targets, that spell with each such
     * cost added (copies: the real one is untouched); empty when the plain version is fine.
     */
    static List<SpellAbility> kickedOnly(SpellAbility sa, Player player) {
        List<SpellAbility> out = new java.util.ArrayList<>();
        try {
            if (!sa.isSpell() || sa.getOptionalCosts().iterator().hasNext() || !Boolean.FALSE.equals(flagBranchTargetable(sa, false)) || !Boolean.TRUE.equals(flagBranchTargetable(sa, true))) return out;
            for (forge.game.spellability.OptionalCostValue v : forge.game.GameActionUtil.getOptionalCostValues(sa)) {
                switch (v.getType()) {
                    case Kicker1, Kicker2, PromiseGift, Teamwork -> {
                        if (!v.getCost().canPay(sa, player, false)) continue;   // its mana part always counts as payable here
                        SpellAbility k = forge.game.GameActionUtil.addOptionalCosts(sa, List.of(v));
                        k.setActivatingPlayer(player);
                        out.add(k);
                    }
                    default -> { }
                }
            }
        } catch (RuntimeException e) {
            out.clear();
        }
        return out;
    }

    static boolean targetable(SpellAbility sa) {
        if (ComputerUtilAbility.isFullyTargetable(sa)) return true;
        if (sa.isDisturb() && disturbTargetable(sa)) return true;
        // 0.3.3 (hunt batch 1 #7): either the kicked / gifted version or the plain one has its targets
        if (Boolean.TRUE.equals(flagBranchTargetable(sa, true)) || Boolean.TRUE.equals(flagBranchTargetable(sa, false))) return true;
        try {
            if (sa.getPayCosts() == null || !sa.getPayCosts().hasManaCost() || sa.getPayCosts().getTotalMana().countX() == 0) return false;
            for (SpellAbility s = sa; s != null; s = s.getSubAbility()) {
                if (s.usesTargeting() && X_TARGET.matcher(s.getParamOrDefault("ValidTgts", "")).find()) return true;
            }
        } catch (RuntimeException e) {
            // Forge's answer stands
        }
        return false;
    }

    /**
     * 0.3.3 (found with hunt batch 2 #24: Dorothea in the graveyard was never offered with disturb): a card disturbed as an Aura
     * was asked for targets while it still showed its creature side, which can't enchant anything. Asked again with the side
     * that is cast (Forge's own look-ahead copy of the card); the ability gets its real card back at once.
     */
    private static boolean disturbTargetable(SpellAbility sa) {
        Card real = sa.getHostCard();
        try {
            Card back = sa.getAlternateHost(real);
            if (back == null) return false;
            sa.setHostCard(back);
            return ComputerUtilAbility.isFullyTargetable(sa);
        } catch (RuntimeException e) {
            return false;
        } finally {
            sa.setHostCard(real);
        }
    }

    static boolean noLegalMode(SpellAbility sa) {
        try {
            if (sa == null || sa.getApi() != forge.game.ability.ApiType.Charm || sa.hasParam("MinCharmNum") || sa.hasParam("Optional")) return false;
            for (forge.game.spellability.AbilitySub m : forge.game.ability.effects.CharmEffect.makePossibleOptions(sa)) {
                if (m.getActivatingPlayer() == null && sa.getActivatingPlayer() != null) m.setActivatingPlayer(sa.getActivatingPlayer());
                if (ComputerUtilAbility.isFullyTargetable(m)) return false;
            }
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * The card's own casting condition, quoted ("Cast this spell only during combat."), when Forge says no and none of
     * the reasons above fits; otherwise the fallback.
     */
    private static String condition(Card card, String fallback) {
        String s = sentence(card, "(?i)(\\bonly (if|during|before|after|when|as|while|on)\\b|can't be cast|can be cast only|cast this spell only|activate only)");
        return s != null ? "Only when its condition is met: \"" + s + "\"" : fallback;
    }

    /** The first sentence of the card's rules text that matches (reminder text in parentheses left out), or null. */
    private static String sentence(Card card, String regex) {
        try {
            String text = card.getView() == null || card.getView().getText() == null ? "" : card.getView().getText();
            text = text.replaceAll("\\([^)]*\\)", " ");
            java.util.regex.Pattern p = java.util.regex.Pattern.compile(regex);
            for (String part : text.split("(?<=[.!])\\s*|\\n+")) {
                String t = part.trim();
                if (!t.isEmpty() && p.matcher(t).find()) return t.length() > 110 ? t.substring(0, 107) + "..." : t;
            }
        } catch (RuntimeException e) {
            // only a hint
        }
        return null;
    }

    private static String landReason(Game game, Player player, Card card, SpellAbility land) {
        if (!game.getPhaseHandler().isPlayerTurn(player)) return "Lands: only on your own turn";
        if (!player.canCastSorcery() && (land == null || !land.withFlash(card, player))) return "Lands: only in your main phase, with an empty stack";
        if (!player.getMaxLandPlaysInfinite() && player.getLandsPlayedThisTurn() >= player.getMaxLandPlays())
            return "You already played a land this turn";
        if (land != null && StaticAbilityCantBeCast.cantPlayLandAbility(land, card, player)) return "Something stops you playing lands right now";
        return null;
    }

    /** "Rule of Law stops you casting this right now" (a "can't be cast" static ability), or null. */
    private static String stoppedBy(Game game, Player player, Card card, SpellAbility spell) {
        String[] why = { null };
        BridgeController.castFromHere(card, spell, () -> { why[0] = stoppedByNow(game, player, card, spell); return true; });   // 0.3.3 (hunt batch 1 #6)
        return why[0];
    }

    private static String stoppedByNow(Game game, Player player, Card card, SpellAbility spell) {
        if (spell.checkRestrictions(card, player)) return null;
        for (Card ca : game.getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES)) {
            for (StaticAbility st : ca.getStaticAbilities()) {
                if (!st.checkConditions(StaticAbilityMode.CantBeCast)) continue;
                if (StaticAbilityCantBeCast.applyCantBeCastAbility(st, spell, card, player))
                    return (ca == card ? "Its own rules stop" : ca.getName() + " stops") + " you casting this right now";
            }
        }
        return "Something stops you casting this right now";
    }

    /**
     * "Not enough mana (needs 2 more)" (X counted as 0; commander tax and cost changes included), or the colour case.
     * The shortfall is the fewest generic mana that, taken off the cost, makes Forge's own affordability test pass (so
     * Treasures and other any-colour sources count, and mana that can't pay for this spell, like a Powerstone's, does not);
     * if no amount of generic mana is the problem: "Not enough mana of the right colours".
     */
    private static String manaReason(SpellAbility sa, Player player, int[] avail) { return manaReason(sa, player, avail, null); }

    private static String manaReason(SpellAbility sa, Player player, int[] avail, ChainPay.Verdict known) {
        String r = manaReasonInner(sa, player, avail);
        // Player report (0.2.3, The Wise Mothman): Forge's test can be wrong (it would not chain filter lands). Say it as a
        // fact only when ChainPay checked every source and found no payment; otherwise say it might not be enough.
        try {
            ChainPay.Verdict v = known != null ? known : ChainPay.check(sa, player).verdict();
            if (r.startsWith("Not enough mana") && v == ChainPay.Verdict.UNKNOWN)   // YES here: an X spell at X = 1 (said as is)
                return unsure(r);
        } catch (RuntimeException e) {
            return unsure(r);
        }
        return r;
    }

    /** "Not enough mana (needs 1 more)" -> "Might not be enough mana (looks 1 short)": the wording when it isn't certain. */
    static String unsure(String r) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^Not enough mana \\(needs (\\d+) more(.*)\\)$").matcher(r);
        if (m.matches()) return "Might not be enough mana (looks " + m.group(1) + " short" + m.group(2) + ")";
        if (r.startsWith("Not enough mana")) return "Might not be enough mana" + r.substring("Not enough mana".length());
        return r;
    }

    private static String manaReasonInner(SpellAbility sa, Player player, int[] avail) {
        ChainPay.Board[] board = { null };
        try {
            forge.game.mana.ManaCostBeingPaid cost = ComputerUtilMana.calculateManaCost(sa.getPayCosts(), sa, player, true, 0, false);
            int generic = cost.getGenericManaAmount();
            if (avail[0] == Integer.MIN_VALUE) avail[0] = ComputerUtilMana.getAvailableManaEstimate(player, true);
            int more = cost.getConvertedManaCost() - Math.max(0, avail[0]);
            // R19 rules (#9, the owner's Starstorm "needs 1 more" with only a Plains): a colour none of your untapped sources
            // makes is the real blocker; say it, with the shortfall counting those shards (they can't be paid at all now)
            List<String> missing = new java.util.ArrayList<>();
            int unpayable = missingColours(sa, player, missing);
            // R19 rules (#9): an X spell payable only with X = 0 (BridgeController.playableAbilities marks it not affordable)
            forge.card.mana.ManaCost total = sa.getPayCosts().getTotalMana();
            if (unpayable == 0 && total != null && total.countX() > 0 && ComputerUtilMana.canPayManaCost(sa, player, 0, false)) {
                // payability audit 0.2.4 (N1): the fewest extra mana that pays X = 1 with the real cost, not the estimate
                int n = shortfall(sa, player, ComputerUtilMana.calculateManaCost(sa.getPayCosts(), sa, player, true, 1, false), board);
                int need = total.getCMC() + total.countX() - Math.max(0, avail[0]) - player.getManaPool().totalMana();
                return "Not enough mana for X of 1 or more (needs " + (n > 0 ? n : Math.max(1, need)) + " more)";
            }
            // payability audit 0.2.4 (N1): Forge's estimate counts lands of the wrong colour and mana that can't pay this
            // (Plaza of Heroes, Powerstones), so "needs N more" was too small; it is now the fewest extra mana (of any colour)
            // that makes the real cost payable (ChainPay's exact check with that much extra mana)
            if (unpayable > 0) {
                int n = shortfall(sa, player, cost, board);
                return "Not enough mana (needs " + (n > 0 ? n : Math.max(more, unpayable)) + " more; no untapped source of yours makes "
                        + BridgeController.andList(missing).replace(" and ", " or ") + ")";
            }
            // the fewest extra mana of any kind (colourless counts) that makes it payable: then any extra mana does it. With
            // extra mana in the pool (not generic taken off the cost): one more mana can start a chain of filter lands
            int any = shortfall(sa, player, cost, board, forge.card.mana.ManaAtom.COLORLESS);
            if (any > 0) return "Not enough mana (needs " + any + " more)";
            if (any < 0) {   // ChainPay can't tell: Forge's test with generic mana taken off the cost
                int lo = 1, hi = generic;
                java.util.function.IntPredicate less = n -> {
                    forge.game.mana.ManaCostBeingPaid c = new forge.game.mana.ManaCostBeingPaid(cost);
                    c.decreaseGenericMana(n);
                    return ChainPay.payable(sa, player, c, board);
                };
                if (hi >= 1 && less.test(hi)) {
                    while (lo < hi) { int mid = (lo + hi) / 2; if (less.test(mid)) hi = mid; else lo = mid + 1; }
                    return "Not enough mana (needs " + lo + " more)";
                }
            }
            if ((generic == 0 && more > 0) || (generic > 0 && more > generic)) {
                int n = shortfall(sa, player, cost, board);
                return "Not enough mana (needs " + (n > 0 ? n : more) + " more)";
            }
            return "Not enough mana of the right colours";
        } catch (RuntimeException e) {
            return "Not enough mana";
        }
    }

    /**
     * Payability audit 0.2.4 (N1): the fewest extra mana units of any colour that make this cost payable (ChainPay's exact
     * check with that many extra any-colour mana in the pool), or -1 when it can't be told (ChainPay off, or not even the
     * whole cost in extra mana is enough by its check).
     */
    static int shortfall(SpellAbility sa, Player player, forge.game.mana.ManaCostBeingPaid cost, ChainPay.Board[] board) {
        return shortfall(sa, player, cost, board, forge.card.mana.ManaAtom.ALL_MANA_COLORS | forge.card.mana.ManaAtom.COLORLESS);
    }

    /** As shortfall, with extra mana of these types only (ManaAtom bits; COLORLESS: mana that pays generic costs only). */
    static int shortfall(SpellAbility sa, Player player, forge.game.mana.ManaCostBeingPaid cost, ChainPay.Board[] board, int mask) {
        try {
            if (!ChainPay.ENABLED || cost == null) return -1;
            if (board[0] == null) board[0] = ChainPay.board(player);
            ChainPay.Board b = board[0];
            java.util.function.IntPredicate with = n -> {
                List<ChainPay.Unit> extra = new java.util.ArrayList<>();
                for (int i = 0; i < n; i++)
                    extra.add(new ChainPay.Unit(mask, false, null, null, null));
                b.pool.addAll(extra);
                try {
                    return ChainPay.check(b, sa, player, new forge.game.mana.ManaCostBeingPaid(cost)).verdict() == ChainPay.Verdict.YES;
                } finally {
                    b.pool.removeAll(extra);
                }
            };
            int hi = Math.max(1, cost.getConvertedManaCost());
            if (!with.test(hi)) return -1;
            int lo = 1;
            while (lo < hi) { int mid = (lo + hi) / 2; if (with.test(mid)) hi = mid; else lo = mid + 1; }
            return lo;
        } catch (RuntimeException e) {
            return -1;
        }
    }

    /**
     * R19 rules (#9): how many coloured shards of this ability's mana cost no untapped mana source of the player (nor the
     * mana pool) can pay, adding the colour names to out ("red", "white or blue" for hybrid). Generic, X, snow, {2/W} and
     * Phyrexian shards never count (they can be paid otherwise); a "spend mana as though it were mana of any type" play
     * permission (Gonti) counts nothing. Only a hint: 0 on any doubt.
     */
    static int missingColours(SpellAbility sa, Player player, List<String> out) {
        try {
            if (sa.getPayCosts() == null || !sa.getPayCosts().hasManaCost()) return 0;
            StaticAbility may = sa.getMayPlay();
            if (may != null && (may.hasParam("MayPlayIgnoreColor") || may.hasParam("MayPlayIgnoreType"))) return 0;
            forge.card.mana.ManaCost mc = sa.getPayCosts().getTotalMana();
            java.util.Set<String> have = forge.ai.ComputerUtilCost.getAvailableManaColors(player, (List<Card>) null);
            byte mask = 0;
            for (String c : have) mask |= forge.card.MagicColor.fromName(c);
            for (byte b : forge.card.MagicColor.WUBRG) if (player.getManaPool().getAmountOfColor(b) > 0) mask |= b;
            boolean colorless = have.contains(forge.card.MagicColor.Constant.COLORLESS);
            int n = 0;
            for (forge.card.mana.ManaCostShard s : mc) {
                if (s.isGeneric() || s.isPhyrexian()) continue;
                boolean ok = (s.isColorless() && colorless);
                for (byte b : forge.card.MagicColor.WUBRG) if (s.isColor(b) && (mask & b) != 0) ok = true;
                if (ok) continue;
                n++;
                List<String> names = new java.util.ArrayList<>();
                for (byte b : forge.card.MagicColor.WUBRG) if (s.isColor(b)) names.add(forge.card.MagicColor.toLongString(b).toLowerCase());
                if (s.isColorless()) names.add("colorless mana");
                String name = String.join(" or ", names);
                if (!name.isEmpty() && !out.contains(name)) out.add(name);
            }
            return n;
        } catch (RuntimeException e) {
            out.clear();
            return 0;
        }
    }

    /**
     * R19 rules (#9, owner report: main phase 1 waited with one Plains and nothing castable): is this option something the
     * player could really do now, for "End my turn automatically"? Forge's affordable flag counts; when it says no, the
     * available-mana estimate (colours ignored, for "mana of any type", cost reductions and the like) only counts when the
     * colours are there too (Banefire's {R} with only a Plains is not a play). An X spell counts with X = 1 (Banefire for 0
     * is not a play), except a noncreature artifact (Chalice of the Void at 0 is). Convoke / delve / improvise always count.
     * avail = Forge's estimate of the mana the player can make (colours ignored).
     * Payability audit 0.2.4: when it can be told, the answer is exact for the real cost (CastBack.payableAt: commander tax,
     * reducers, Sphere / Thalia, how many sources of each colour, chained filters); the estimate is only the fallback.
     */
    static boolean realPlay(SpellAbility sa, Player player, boolean affordable, int avail) {
        if (!affordable) {   // 0.3.3 (channel review of hunt #7): only the kicked version has a target: that is the cost to reach
            List<SpellAbility> kicked = kickedOnly(sa, player);
            for (SpellAbility k : kicked) if (realPlay(k, player, false, avail)) return true;
            if (!kicked.isEmpty()) return false;
        }
        if (sa.isManaAbility()) return false;
        if (sa.getPayCosts() == null || !sa.getPayCosts().hasManaCost()) return affordable;
        Card host = sa.getHostCard();
        if (host != null && sa.isSpell() && (host.hasKeyword(forge.game.keyword.Keyword.CONVOKE) || host.hasKeyword(forge.game.keyword.Keyword.DELVE)
                || host.hasKeyword(forge.game.keyword.Keyword.IMPROVISE))
                && ChainPay.canHelpPay(host, player)) return true;   // 0.3.3 (hunt batch 1 #10): only with something to convoke, delve or improvise with
        forge.card.mana.ManaCost mc = sa.getPayCosts().getTotalMana();
        int xs = mc == null ? 0 : mc.countX();
        avail += player.getManaPool().totalMana();   // floating mana pays too
        if (affordable && xs == 0) return true;
        if (mc == null) return affordable;
        // 0.3.3 (staples audit #7): a search at X = 0 is a real play (Green Sun's Zenith for Dryad Arbor), like a noncreature artifact
        int xMin = host != null && host.isArtifact() && !host.isCreature()
                || sa.getApi() == forge.game.ability.ApiType.ChangeZone && sa.getParamOrDefault("Origin", "").contains("Library") ? 0 : 1;
        // payability audit 0.2.4 (R1, R3, R4, F): the real cost (commander tax, reducers, Sphere / Thalia, X = 1) checked
        // exactly (Forge's test, then ChainPay, then the generic mana the sources can really spend) when that can be told;
        // the printed mana value against the estimate only when it can't
        Boolean exact = exactPlay(sa, player, xs > 0 ? xMin : 0);
        if (exact != null) return exact;
        // an X spell Forge can pay at X = 0 but not at X = 1, and ChainPay can't tell: like any other spell Forge says no to
        // and ChainPay can't confirm, it doesn't glow (it stays clickable; BridgeController's maybe / "?" comes from the
        // affordable = false path below)
        if (affordable && xs > 0 && xMin > 0) return false;
        int cmc = realManaValue(sa, player, xs > 0 ? xMin : 0, mc.getCMC() + xs * xMin);
        if (affordable) return cmc <= avail;   // Forge counts X as 0: is X = 1 within reach?
        if (missingColours(sa, player, new java.util.ArrayList<>()) > 0) return false;
        return cmc <= avail;
    }

    /** CastBack.payableAt with X = x, under an AI controller when the player's isn't one (it never prompts). */
    private static Boolean exactPlay(SpellAbility sa, Player player, int x) {
        try {
            Object[] out = { null };
            Runnable r = () -> out[0] = CastBack.payableAt(player, sa, x, new ChainPay.Board[] { null });
            if (player.getController() != null && player.getController().isAI()) r.run();
            else player.runWithController(r, new forge.ai.PlayerControllerAi(player.getGame(), player, player.getOriginalLobbyPlayer()));
            return (Boolean) out[0];
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** The mana value of the cost as it would really be paid (tax, reducers, increasers; X = x); fallback on any doubt. */
    private static int realManaValue(SpellAbility sa, Player player, int x, int fallback) {
        try {
            int[] out = { fallback };
            Runnable r = () -> out[0] = ComputerUtilMana.calculateManaCost(sa.getPayCosts(), sa, player, true, x, false).getConvertedManaCost();
            if (player.getController() != null && player.getController().isAI()) r.run();
            else player.runWithController(r, new forge.ai.PlayerControllerAi(player.getGame(), player, player.getOriginalLobbyPlayer()));
            return out[0];
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    /** ViewJson: add "cantCast" to the viewer's own hand and command-zone cards (pj = the viewer's player object). */
    static void decorate(Game game, Player viewer, JsonObject pj) {
        try {
            Snapshot s = LAST.get(viewer);
            if (s != null && (s.turn() != game.getPhaseHandler().getTurn()
                    || !s.phase().equals(String.valueOf(game.getPhaseHandler().getPhase())))) s = null;   // from an older step
            // Forge's full answer from this step's priority; for a card it did not look at (no priority yet this step, or
            // drawn since): the quick checks only (an opponent's turn: "Sorcery speed: ...", the legendary rule, land drops)
            Map<Integer, String> why = new HashMap<>();
            for (Card c : cardsToExplain(viewer)) {
                if (s != null && s.seen().contains(c.getId())) { String r = s.why().get(c.getId()); if (r != null) why.put(c.getId(), r); continue; }
                String r = diagnose(game, viewer, c, null, false);
                if (r != null) why.put(c.getId(), r);
            }
            if (why.isEmpty()) return;
            for (String zone : new String[] { "hand", "command" }) {
                JsonArray a = pj.has(zone) && pj.get(zone).isJsonArray() ? pj.getAsJsonArray(zone) : null;
                if (a == null) continue;
                for (JsonElement e : a) {
                    JsonObject c = e.getAsJsonObject();
                    String r = c.has("id") ? why.get(c.get("id").getAsInt()) : null;
                    if (r != null) c.addProperty("cantCast", r);
                }
            }
            JsonArray cm = pj.has("commanders") && pj.get("commanders").isJsonArray() ? pj.getAsJsonArray("commanders") : null;
            if (cm != null) for (JsonElement e : cm) {
                JsonObject c = e.getAsJsonObject();
                String r = c.has("id") ? why.get(c.get("id").getAsInt()) : null;
                if (r != null) c.addProperty("cantCast", r);
            }
        } catch (RuntimeException e) {
            // only a hint: never break the view
        }
    }
}
