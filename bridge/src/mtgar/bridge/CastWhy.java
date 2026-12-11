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
            for (BridgeController.Playable p : playable) {
                SpellAbility sa = p.sa();
                if (sa.isManaAbility() || sa.getHostCard() == null) continue;
                int id = sa.getHostCard().getId();
                offered.merge(id, p.affordable(), Boolean::logicalOr);
                if (!p.affordable() && (sa.isSpell() || sa.isLandAbility())) unaffordable.putIfAbsent(id, sa);
            }
            int[] avail = { Integer.MIN_VALUE };   // mana this player could make (Forge's estimate), computed when needed
            for (Card c : cardsToExplain(player)) {
                seen.add(c.getId());
                Boolean any = offered.get(c.getId());
                if (Boolean.TRUE.equals(any)) continue;   // playable now: nothing to explain
                String r;
                if (any != null) {   // offered, but Forge thinks it can't be paid for
                    SpellAbility sa = unaffordable.get(c.getId());
                    r = sa == null ? "Not enough mana" : manaReason(sa, player, avail);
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
        if (!ComputerUtilAbility.isFullyTargetable(spell)) return "No legal targets";
        if (spell.getPayCosts() != null && spell.getPayCosts().hasManaCost()
                && !ComputerUtilMana.canPayManaCost(spell, player, 0, false)) return manaReason(spell, player, avail);
        return condition(card, "Can't be cast right now");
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
    private static String manaReason(SpellAbility sa, Player player, int[] avail) {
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
                int need = total.getCMC() + total.countX() - Math.max(0, avail[0]) - player.getManaPool().totalMana();
                return "Not enough mana for X of 1 or more (needs " + Math.max(1, need) + " more)";
            }
            if (unpayable > 0) return "Not enough mana (needs " + Math.max(more, unpayable) + " more; no untapped source of yours makes "
                    + BridgeController.andList(missing).replace(" and ", " or ") + ")";
            // Forge's estimate counts every source (a Powerstone too), so the real shortfall is at least that: a few tries up
            for (int n = Math.max(1, more), tries = 0; n <= generic && tries < 6; n++, tries++) {
                forge.game.mana.ManaCostBeingPaid less = new forge.game.mana.ManaCostBeingPaid(cost);
                less.decreaseGenericMana(n);
                if (ComputerUtilMana.canPayManaCost(less, sa, player, false)) return "Not enough mana (needs " + n + " more)";
            }
            if (generic == 0 && more > 0) return "Not enough mana (needs " + more + " more)";
            if (generic > 0 && more > generic) return "Not enough mana (needs " + more + " more)";
            return "Not enough mana of the right colours";
        } catch (RuntimeException e) {
            return "Not enough mana";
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
     */
    static boolean realPlay(SpellAbility sa, Player player, boolean affordable, int avail) {
        if (sa.isManaAbility()) return false;
        if (sa.getPayCosts() == null || !sa.getPayCosts().hasManaCost()) return affordable;
        Card host = sa.getHostCard();
        if (host != null && sa.isSpell() && (host.hasKeyword(forge.game.keyword.Keyword.CONVOKE) || host.hasKeyword(forge.game.keyword.Keyword.DELVE)
                || host.hasKeyword(forge.game.keyword.Keyword.IMPROVISE))) return true;
        forge.card.mana.ManaCost mc = sa.getPayCosts().getTotalMana();
        int xs = mc == null ? 0 : mc.countX();
        avail += player.getManaPool().totalMana();   // floating mana pays too
        if (affordable && xs == 0) return true;
        if (mc == null) return affordable;
        int xMin = host != null && host.isArtifact() && !host.isCreature() ? 0 : 1;
        if (affordable) return mc.getCMC() + xs * xMin <= avail;   // Forge counts X as 0: is X = 1 within reach?
        if (missingColours(sa, player, new java.util.ArrayList<>()) > 0) return false;
        return mc.getCMC() + xs * xMin <= avail;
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
