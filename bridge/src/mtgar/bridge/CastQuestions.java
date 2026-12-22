// mtg-ar bridge. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import forge.ai.ComputerUtilMana;
import forge.ai.PlayerControllerAi;
import forge.card.MagicColor;
import forge.card.mana.ManaCost;
import forge.card.mana.ManaCostParser;
import forge.game.GameObject;
import forge.game.ability.AbilityUtils;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollectionView;
import forge.game.cost.Cost;
import forge.game.cost.CostPart;
import forge.game.keyword.Keyword;
import forge.game.keyword.KeywordInterface;
import forge.game.mana.ManaCostBeingPaid;
import forge.game.player.Player;
import forge.game.player.PlayerActionConfirmMode;
import forge.game.spellability.AbilitySub;
import forge.game.spellability.SpellAbility;
import forge.game.staticability.StaticAbility;
import forge.game.staticability.StaticAbilityMode;
import forge.game.trigger.WrappedAbility;
import forge.game.zone.ZoneType;

/**
 * 0.3.3 (checklist rows CA-*, CO-*, A28-A43): the words and small facts of the questions asked while casting: what a mode, a
 * splice, a gift or an escalate costs, whose share of divided damage a number is, which card fits "search your graveyard?".
 * Everything here only reads the game; on any doubt it returns null and the question stays as it was.
 */
final class CastQuestions {
    private CastQuestions() {}

    // ------------------------------------------------------------------ modes: Spree, Tiered, Escalate

    /** The keyword that gives a card's modes their own prices, or null. */
    private static Keyword pricedModes(Card c) {
        return c.hasKeyword(Keyword.SPREE) ? Keyword.SPREE : c.hasKeyword(Keyword.TIERED) ? Keyword.TIERED : null;
    }

    static boolean hasPricedModes(Card c) { return c != null && pricedModes(c) != null; }

    /**
     * CA-6 (Vincent's Limit Break asked "3/2.", "5/2.", "7/2.": no name, no price): a tier's own name in front of its text;
     * Spree modes have no name. text = the mode's text as it stands in the label.
     */
    static String modeLabel(String label, String text, String tier, String price) {
        String l = label;
        if (tier != null && !tier.isBlank() && !text.isEmpty() && !l.contains(tier + ": ")) {
            int at = l.lastIndexOf(text);
            if (at >= 0) l = l.substring(0, at) + tier.trim() + ": " + l.substring(at);
        }
        return l + " (+" + price + ")";
    }

    /**
     * CA-6b (Collective Brutality, Collective Defiance never said each further mode costs more): " Each mode after the first
     * also costs: discard a card." for the mode question of a card with escalate, else "".
     */
    static String escalateNote(Card host) {
        try {
            if (host == null) return "";
            for (KeywordInterface k : host.getKeywords(Keyword.ESCALATE)) {
                String cost = new Cost(k.getOriginal().split(":")[1], false).toSimpleString();
                return ". Each mode after the first also costs: " + lowerFirst(cost) + ".";
            }
        } catch (RuntimeException e) {
            // no note
        }
        return "";
    }

    /** The mana one more mode adds (its ModeCost, or escalate's mana after the first), or null when it adds none we can read. */
    private static ManaCost modeMana(Card host, SpellAbility mode, int chosenBefore) {
        if (mode.hasParam("ModeCost")) return new ManaCost(new ManaCostParser(mode.getParam("ModeCost")));
        if (chosenBefore > 0)
            for (KeywordInterface k : host.getKeywords(Keyword.ESCALATE)) {
                String c = k.getOriginal().split(":")[1];
                if (c.matches("[0-9WUBRGCS/P ]+")) return new ManaCost(new ManaCostParser(c));
            }
        return null;
    }

    /**
     * A43 (a Spree mode you can't pay for looked like the others; the payment then could only be cancelled): is it certain
     * that this mode, on top of the spell and the modes already chosen, can't be paid? Only when Forge's test and our exact
     * one both say no, and the card has no other way to be paid (convoke, delve, a helper...).
     */
    static boolean modeSurelyTooDear(SpellAbility sa, SpellAbility mode, List<? extends SpellAbility> chosen, Player p, ChainPay.Board[] board) {
        try {
            Card host = sa.getHostCard();
            if (host == null || !sa.isSpell() || sa.getPayCosts() == null) return false;
            ManaCost own = modeMana(host, mode, chosen.size());
            if (own == null || own.isZero()) return false;
            List<ManaCost> extra = new ArrayList<>();
            extra.add(own);
            for (int i = 0; i < chosen.size(); i++) { ManaCost m = modeMana(host, chosen.get(i), i); if (m != null) extra.add(m); }
            return surelyTooDear(sa, extra, p, board);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * 0.3.3 (ST-20 C1: Three Steps Ahead with one Island up was asked about at every spell): a Spree or Tiered spell always costs
     * one of its modes too. Is it certain that not even the cheapest can be paid?
     */
    static boolean everyModeSurelyTooDear(SpellAbility sa, Player p, ChainPay.Board[] board) {
        List<? extends SpellAbility> modes = mustPayForAMode(sa);
        for (SpellAbility m : modes) if (!modeSurelyTooDear(sa, m, List.of(), p, board)) return false;
        return !modes.isEmpty();
    }

    /** The modes of a spell that must take at least one of them and pay for it; empty for every other spell. */
    private static List<? extends SpellAbility> mustPayForAMode(SpellAbility sa) {
        if (sa == null || !sa.isSpell() || sa.getApi() != forge.game.ability.ApiType.Charm || !hasPricedModes(sa.getHostCard())
                || sa.hasParam("Optional") || "0".equals(sa.getParam("MinCharmNum"))) return List.of();
        List<? extends SpellAbility> modes = sa.getAdditionalAbilityList("Choices");
        return modes == null ? List.of() : modes;
    }

    /** What such a spell costs with each of its modes; empty for every other spell. */
    static List<ManaCostBeingPaid> withEachMode(SpellAbility sa, Player p) {
        List<ManaCostBeingPaid> out = new ArrayList<>();
        for (SpellAbility m : mustPayForAMode(sa)) {
            ManaCost own = modeMana(sa.getHostCard(), m, 0);
            out.add(costWith(sa, own == null ? List.of() : List.of(own), p));
        }
        return out;
    }

    /**
     * What the spell costs with these mana costs on top. They are added before the discounts and before "costs at least three",
     * as Forge does: Three Steps Ahead's {U} alone has nothing Sapphire Medallion could make cheaper, {U} and {2} have.
     */
    private static ManaCostBeingPaid costWith(SpellAbility sa, List<ManaCost> extra, Player p) {
        Cost all = sa.getPayCosts().copy();
        for (ManaCost m : extra) all.add(new Cost(m, false), false, sa);
        int x = sa.getXManaCostPaid() == null ? 0 : sa.getXManaCostPaid();
        ManaCostBeingPaid c = ComputerUtilMana.calculateManaCost(all, sa, p, true, StackCost.xInMana(sa) ? x : 0, false);   // 0.3.3: "sacrifice X creatures" costs no mana
        StackCost.adjust(c, sa, p);
        return c;
    }

    /** Is it certain that the spell plus these mana costs can't be paid? (both tests, no other way to pay) */
    static boolean surelyTooDear(SpellAbility sa, List<ManaCost> extra, Player p, ChainPay.Board[] board) {
        try {
            Card host = sa.getHostCard();
            for (Keyword k : new Keyword[] { Keyword.CONVOKE, Keyword.IMPROVISE, Keyword.DELVE, Keyword.ASSIST })
                if (host.hasKeyword(k)) return false;
            if (sa.isEmerge() || sa.isOffering() || StackCost.otherWaysOnStack(sa, p)) return false;
            boolean[] no = { false };
            p.runWithController(() -> {
                ManaCostBeingPaid c = costWith(sa, extra, p);
                if (c.isPaid() || ComputerUtilMana.canPayManaCost(new ManaCostBeingPaid(c), sa, p, false)) return;
                if (board[0] == null) board[0] = ChainPay.board(p);
                no[0] = ChainPay.check(board[0], sa, p, c).verdict() == ChainPay.Verdict.NO;
            }, new PlayerControllerAi(p.getGame(), p, p.getOriginalLobbyPlayer()));
            return no[0];
        } catch (RuntimeException e) {
            return false;
        }
    }

    // ------------------------------------------------------------------ gift, splice

    /** CA-11b ("Promise Gift - Gift something"): "Promise Gift – an opponent gets a tapped Fish", or null. */
    static String giftLabel(SpellAbility sa) {
        try {
            SpellAbility gift = sa == null ? null : sa.getAdditionalAbility("GiftAbility");
            if (gift == null && sa != null && sa.getHostCard() != null && sa.getHostCard().getFirstSpellAbility() != null)
                gift = sa.getHostCard().getFirstSpellAbility().getAdditionalAbility("GiftAbility");
            String what = gift == null ? null : gift.getParam("GiftDescription");
            return what == null || what.isBlank() ? null : giftWords(what);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** CA-4: the discard a card in the graveyard always needs to be cast (retrace, jump-start), or null. */
    static forge.game.spellability.OptionalCostValue graveyardDiscard(SpellAbility sa, List<forge.game.spellability.OptionalCostValue> costs) {
        if (sa.getAlternativeCost() != null || sa.getMayPlay() != null || sa.getHostCard() == null || !sa.getHostCard().isInZone(ZoneType.Graveyard)) return null;
        for (forge.game.spellability.OptionalCostValue v : costs)
            if (v.getType() == forge.game.spellability.OptionalCost.Retrace || v.getType() == forge.game.spellability.OptionalCost.Jumpstart) return v;
        return null;
    }

    static String giftWords(String what) {
        String w = what.trim();
        if (!w.matches("(?i)an? .*")) w = "a " + w;
        return "Promise Gift \u2013 an opponent " + (w.equalsIgnoreCase("an extra turn") ? "takes " : "gets ") + w;
    }

    /** CA-11c: the splice cost of a card in hand ("{1}{R}"), or null. */
    static Cost spliceCost(Card c) {
        try {
            for (KeywordInterface k : c.getKeywords(Keyword.SPLICE))
                if (k instanceof forge.game.keyword.KeywordWithCostAndType s) return s.getCost();
        } catch (RuntimeException e) {
            // no cost to show
        }
        return null;
    }

    // ------------------------------------------------------------------ one question instead of two (CA-13)

    /**
     * CA-13 (Staggershock's rebound: "Use triggered ability of Staggershock?", then "Do you want to play Staggershock?"): is
     * this "you may" trigger's only effect an offer that itself can be declined? An optional cast of one named card, or a
     * card you may choose from your own hand (Isochron Scepter's imprint: the choice has a Cancel). Declining the offer then
     * does what declining the trigger did.
     */
    static boolean onlyAnOffer(WrappedAbility w) {
        try {
            SpellAbility sa = w.getWrappedAbility();
            if (sa == null || sa.usesTargeting() || sa.hasParam("Cost") || sa.hasParam("Controller") || sa.hasParam("UnlessCost")) return false;
            for (SpellAbility s = sa.getSubAbility(); s != null; s = s.getSubAbility()) if (s.getApi() != ApiType.Cleanup) return false;
            if (sa.getApi() == ApiType.Play) return sa.hasParam("Optional") && sa.hasParam("Defined") && !sa.hasParam("Valid") && !sa.hasParam("Amount");
            return sa.getApi() == ApiType.ChangeZone && "Hand".equals(sa.getParam("Origin")) && sa.hasParam("ChangeType")
                    && !sa.hasParam("Mandatory") && !sa.hasParam("Optional") && !sa.hasParam("Defined") && !sa.hasParam("DefinedPlayer")
                    && !sa.hasParam("Chooser") && !sa.hasParam("AtRandom") && "1".equals(sa.getParamOrDefault("ChangeNum", "1"))
                    && sa.getActivatingPlayer() == w.getActivatingPlayer();
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * CA-13, miracle: the first question is a real one (revealing the card shows it to everybody), so it stays, but it says
     * what it is: "Reveal Thunderous Wrath? You may then cast it for its miracle cost, {R}." Null for any other trigger.
     */
    static String miracleQuestion(WrappedAbility w) {
        try {
            SpellAbility sa = w.getWrappedAbility();
            Card c = w.getHostCard();
            if (sa == null || c == null || sa.getApi() != ApiType.Reveal || !"Self".equals(sa.getParam("RevealDefined"))
                    || !String.valueOf(w.getTrigger()).contains("Miracle")) return null;
            String cost = null;
            for (KeywordInterface k : c.getKeywords(Keyword.MIRACLE)) {
                String[] part = k.getOriginal().split(":");
                if (part.length == 2) cost = new Cost(part[1], false).toSimpleString();   // a third part makes it cheaper: no price then
                break;
            }
            return "Reveal " + c.getName() + "? You may then cast it for its miracle cost" + (cost == null ? "." : ", " + cost + ".");
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ new targets for divided damage (CA-14, CA-15)

    /** One of a spell's targets before new ones are chosen, with its share of divided damage or counters (null when undivided). */
    record Old(GameObject target, Integer share) {
        String name() { return target instanceof Card c ? c.getName() : String.valueOf(target); }
    }

    static List<Old> oldTargets(SpellAbility sa) {
        List<Old> out = new ArrayList<>();
        if (sa.getTargets() != null) for (GameObject o : sa.getTargets()) out.add(new Old(o, sa.isDividedAsYouChoose() ? sa.getDividedValue(o) : null));
        return out;
    }

    static String withShares(List<Old> old) {
        List<String> s = new ArrayList<>();
        for (Old o : old) s.add(o.name() + (o.share() == null || old.size() < 2 ? "" : " (" + o.share() + ")"));
        return String.join(", ", s);
    }

    /** CA-14 ("1", "1", "None"): the different shares left, each saying whose it was: 2 -> "2 (Grizzly Bears' share)". */
    static Map<Integer, String> shareLabels(List<Integer> left, List<Old> old) {
        Map<Integer, String> out = new LinkedHashMap<>();
        for (Integer v : left) {
            if (v == null || out.containsKey(v)) continue;
            List<String> of = new ArrayList<>();
            for (Old o : old) if (v.equals(o.share()) && !of.contains(o.name())) of.add(o.name());
            out.put(v, v + (of.isEmpty() ? "" : " (the share of " + String.join(" or ", of) + ")"));
        }
        return out;
    }

    /**
     * CA-15 (with one new target picked, the only button threw it away): the ways to finish by leaving the remaining targets
     * as they are. Each is the old targets that stay: those not picked again, still legal, as many as are missing, and (divided)
     * with exactly the shares that are left. Empty when there are more than four ways (the player clicks the ones to keep).
     */
    static List<List<Old>> keepRest(List<Old> old, List<? extends GameObject> picked, List<Integer> sharesLeft, java.util.function.Predicate<GameObject> legal) {
        List<List<Old>> out = new ArrayList<>();
        int need = old.size() - picked.size();
        if (picked.isEmpty() || need <= 0) return out;
        List<Old> free = new ArrayList<>();
        for (Old o : old) if (!picked.contains(o.target()) && legal.test(o.target())) free.add(o);
        if (free.size() < need || free.size() > 12) return out;
        for (int mask = 0; mask < 1 << free.size(); mask++) {
            if (Integer.bitCount(mask) != need) continue;
            List<Old> way = new ArrayList<>();
            for (int i = 0; i < free.size(); i++) if ((mask >> i & 1) != 0) way.add(free.get(i));
            if (sharesLeft != null) {
                List<Integer> left = new ArrayList<>(sharesLeft);
                boolean fits = true;
                for (Old o : way) if (o.share() == null || !left.remove(o.share())) { fits = false; break; }
                if (!fits) continue;
            }
            out.add(way);
            if (out.size() > 4) return new ArrayList<>();
        }
        return out;
    }

    static String keepLabel(List<Old> way) {
        List<String> n = new ArrayList<>();
        for (Old o : way) n.add(o.name());
        return "Done: keep " + BridgeController.andList(n);
    }

    // ------------------------------------------------------------------ "Search your graveyard?" (CA-18, D35)

    /** answer = false: nothing there fits, so there is nothing to ask; text = the question in plain words. */
    record ZoneQuestion(boolean ask, String text) {}

    /**
     * CA-18 / D35 (Overlord of the Balemurk "Search your graveyard?", also with nothing to return; Invasion of Ikoria "0 cards
     * match your searching type in Alternate Zones"): the graveyard and exile are open to all, so the question says how many
     * cards fit, and isn't asked when none does. Null = Forge's own question (a library or a hand is involved, or another
     * player's cards). Forge's "Cancel Search?" comes in the same mode, and its Yes means stop: that one stays as it is.
     */
    static ZoneQuestion zoneQuestion(SpellAbility sa, PlayerActionConfirmMode mode, String message, Player me) {
        try {
            if (sa == null || sa.getApi() != ApiType.ChangeZone || sa.getActivatingPlayer() != me || sa.hasParam("Chooser")
                    || sa.hasParam("DefinedPlayer") || sa.usesTargeting() || !sa.hasParam("ChangeType") || sa.getParam("ChangeType").startsWith("EACH")) return null;
            if (mode == PlayerActionConfirmMode.ChangeZoneFromAltSource && sa.hasParam("OriginAlternative")) {
                List<ZoneType> alt = ZoneType.listValueOf(sa.getParam("OriginAlternative"));
                for (ZoneType z : alt) if (z != ZoneType.Graveyard && z != ZoneType.Exile) return null;
                if (message.contains("Alternate Zones")) {
                    int n = fitting(sa, me.getCardsIn(alt)).size();
                    List<String> where = new ArrayList<>();
                    for (ZoneType z : alt) where.add(z == ZoneType.Exile ? "exile" : "your " + z.name().toLowerCase(Locale.ROOT));
                    String in = String.join(" or ", where);
                    return new ZoneQuestion(true, "Search your library? It is shuffled afterwards. "
                            + (n == 0 ? "No card in " + in + " fits." : n == 1 ? "1 card in " + in + " fits." : n + " cards in " + in + " fit."));
                }
                for (ZoneType z : alt) {
                    if (!message.toLowerCase(Locale.ROOT).contains(z.name().toLowerCase(Locale.ROOT))) continue;
                    int n = fitting(sa, me.getCardsIn(z)).size();
                    String where = z == ZoneType.Exile ? "exile" : "your " + z.name().toLowerCase(Locale.ROOT);
                    return new ZoneQuestion(n > 0, "Choose from " + where + " too? " + (n == 1 ? "1 card there fits." : n + " cards there fit."));
                }
                return null;
            }
            if (mode != PlayerActionConfirmMode.ChangeZoneGeneral || cancelSearch(message) || !sa.hasParam("Origin") || sa.hasParam("OriginAlternative")
                    || sa.hasParam("OptionalPrompt") || sa.hasParam("Defined") || sa.hasParam("ChooseFromDefined")) return null;
            List<ZoneType> from = ZoneType.listValueOf(sa.getParam("Origin"));
            for (ZoneType z : from) if (z != ZoneType.Graveyard && z != ZoneType.Exile) return null;
            List<Card> fit = fitting(sa, me.getGame().getCardsIn(from));
            if (fit.isEmpty()) return new ZoneQuestion(false, message);
            boolean mine = true;
            for (Card c : fit) mine &= c.getOwner() == me;
            List<String> where = new ArrayList<>();
            for (ZoneType z : from) where.add(z == ZoneType.Exile ? "exile" : (mine ? "your " : "a ") + z.name().toLowerCase(Locale.ROOT));
            String num = sa.getParamOrDefault("ChangeNum", "1");
            String text = zoneWords("1".equals(num), String.join(" or ", where), sa.getParamOrDefault("Destination", ""), fit.size());
            return text == null ? null : new ZoneQuestion(true, text);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Is this Forge's "Cancel Search? Up to N more card(s) can be selected." (any N, Forge's own words)? */
    static boolean cancelSearch(String message) {
        String[] around = forge.util.Localizer.getInstance().getMessage("lblCancelSearchUpToSelectNumCards", "#").split("#", 2);
        return message != null && around.length == 2 && message.startsWith(around[0]) && message.endsWith(around[1]);
    }

    private static List<Card> fitting(SpellAbility sa, CardCollectionView in) {
        return new ArrayList<>(AbilityUtils.filterListByType(in, sa.getParam("ChangeType"), sa));
    }

    /** "Return a card from your graveyard to your hand? 2 cards fit." Null for a destination it has no words for. */
    static String zoneWords(boolean one, String from, String destination, int fit) {
        String what = one ? "a card" : "cards";
        String q = switch (destination) {
            case "Hand" -> "Return " + what + " from " + from + " to " + (one ? "its owner's hand" : "their owners' hands") + "?";
            case "Battlefield" -> "Put " + what + " from " + from + " onto the battlefield?";
            case "Library" -> "Put " + what + " from " + from + " into a library?";
            case "Exile" -> "Exile " + what + " from " + from + "?";
            default -> null;
        };
        if (q == null) return null;
        if (from.startsWith("your ")) q = q.replace("its owner's hand", "your hand").replace("their owners' hands", "your hand").replace("into a library", "into your library");
        return q + " " + (fit == 1 ? "1 card fits." : fit + " cards fit.");
    }

    // ------------------------------------------------------------------ labels: which payment is which (CA-24, CO-20)

    /**
     * CO-20 (Fist of Suns and Jodah: the same payment twice in the same words): marks each of several equal ways to cast one card
     * with the card that grants it ("grantedBy"), when there are as many such cards as ways. casts: the ability of each option,
     * from option first on; its own cost is compared, as the cost sent also has a commander's tax in it.
     */
    static void grantors(Decider.Options options, int first, List<SpellAbility> casts, Player p) {
        try {
            Map<String, List<JsonObject>> same = new LinkedHashMap<>();
            Map<JsonObject, SpellAbility> castOf = new java.util.IdentityHashMap<>();
            if (options.json.size() != first + casts.size()) return;
            for (int i = 0; i < casts.size(); i++) {
                JsonObject o = options.json.get(first + i).getAsJsonObject();
                castOf.put(o, casts.get(i));
                if (!"spell".equals(str(o, "kindOf")) || !o.has("cost") || !o.has("card")) continue;
                same.computeIfAbsent(o.get("card").getAsJsonObject().get("id") + "|" + o.get("cost").getAsString() + "|" + str(o, "ability"), k -> new ArrayList<>()).add(o);
            }
            for (List<JsonObject> group : same.values()) {
                if (group.size() < 2) continue;
                List<String> by = new ArrayList<>();
                String cost = castOf.get(group.get(0)).getPayCosts().toSimpleString();
                for (Card c : p.getGame().getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES))
                    for (StaticAbility st : c.getStaticAbilities())
                        if (st.checkMode(StaticAbilityMode.AlternativeCost) && st.hasParam("Cost") && st.checkConditions()
                                && cost.equals(new Cost(st.getParam("Cost"), false).toSimpleString())) by.add(c.getName());
                if (by.size() != group.size()) continue;
                for (int i = 0; i < by.size(); i++) group.get(i).addProperty("grantedBy", by.get(i));
            }
        } catch (RuntimeException e) {
            // only a label
        }
    }

    private static String str(JsonObject o, String k) { return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : ""; }

    /** CA-24 / CO-20: labels that are still equal get the price ("{0}" = free), else the card that grants the payment. */
    static void priceLabels(JsonArray options, String unpayable) {
        Map<String, List<JsonObject>> same = new LinkedHashMap<>();
        for (JsonElement e : options) {
            JsonObject o = e.getAsJsonObject();
            same.computeIfAbsent(o.get("label").getAsString().replace(unpayable, ""), k -> new ArrayList<>()).add(o);
        }
        for (Map.Entry<String, List<JsonObject>> g : same.entrySet()) {
            if (g.getValue().size() < 2) continue;
            Set<String> costs = new HashSet<>();
            for (JsonObject o : g.getValue()) costs.add(str(o, "cost"));
            for (JsonObject o : g.getValue()) {
                String cost = str(o, "cost");
                String tell = costs.size() > 1 && !cost.isEmpty() ? (cost.equals("{0}") ? "free" : cost) : str(o, "grantedBy");
                if (tell.isEmpty()) continue;
                boolean cant = o.get("label").getAsString().endsWith(unpayable);
                o.addProperty("label", g.getKey() + " (" + tell + ")" + (cant ? unpayable : ""));
            }
        }
    }

    // ------------------------------------------------------------------ keyword reminders in prompts (CA-25)

    private static final Pattern FUSE = Pattern.compile("Fuse \\(You may cast one or both halves of this card from your hand\\.\\)");
    private static final Pattern WEB = Pattern.compile("As an additional cost to cast this spell, return an? Creature\\.tapped you control to its owner's hand\\.");

    /**
     * CA-25 (Turn // Burn fused asked for each target under "Fuse (You may cast one or both halves ...)"): the text of the half
     * being targeted instead of the keyword's reminder; emerge and web-slinging say how the card is cast.
     */
    static String withoutReminder(SpellAbility part, String ask) {
        if (ask == null) return ask;
        try {
            String a = ask;
            if (part != null && FUSE.matcher(a).find()) {
                // Forge's buildFusedAbility keeps each half's own text in StackDescription; its SpellDescription is the reminder or blank
                String text = part.getParamOrDefault("StackDescription", part.getParam("SpellDescription"));
                String half = part.getHostCard() == null ? "this card" : part.getHostCard().getName();
                if (text != null && !text.isBlank()) a = FUSE.matcher(a).replaceFirst(Matcher.quoteReplacement(text.replace("CARDNAME", half).trim()));
            }
            a = a.replace("- (Emerge)", "- Cast with emerge");
            a = a.replace("(Web-Slinging)", "- Cast with web-slinging");
            return WEB.matcher(a).replaceAll("Cast with web-slinging: return a tapped creature you control to its owner's hand.");
        } catch (RuntimeException e) {
            return ask;
        }
    }

    // ------------------------------------------------------------------ the colour a commander brings (CO-24)

    /**
     * CO-24 (Clara Oswald, The Prismatic Piper: "Choose a color" with no hint): the colours of the deck's cards that the
     * commanders' own colours don't cover, most cards first: " Your deck also needs black (12 cards)." or "".
     */
    static String missingColours(Card chooser, Player p) {
        try {
            forge.deck.Deck deck = p.getRegisteredPlayer() == null ? null : p.getRegisteredPlayer().getDeck();
            if (deck == null) return "";
            int have = 0;
            for (forge.item.PaperCard c : deck.getCommanders()) if (!c.getName().equals(chooser.getName())) have |= c.getRules().getColorIdentity().getColor();
            int[] n = new int[MagicColor.WUBRG.length];
            for (Map.Entry<forge.item.PaperCard, Integer> e : deck.getMain()) {
                int id = e.getKey().getRules().getColorIdentity().getColor() & ~have;
                for (int i = 0; i < n.length; i++) if ((id & MagicColor.WUBRG[i]) != 0) n[i] += e.getValue();
            }
            return coloursNote(n);
        } catch (RuntimeException e) {
            return "";
        }
    }

    /** n = cards per colour in WUBRG order. */
    static String coloursNote(int[] n) {
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < n.length; i++) if (n[i] > 0) order.add(i);
        if (order.isEmpty()) return "";
        order.sort((a, b) -> Integer.compare(n[b], n[a]));
        List<String> s = new ArrayList<>();
        for (int i : order) s.add(MagicColor.toLongString(MagicColor.WUBRG[i]) + " (" + n[i] + (n[i] == 1 ? " card)" : " cards)"));
        return " Your deck also needs " + BridgeController.andList(s) + ".";
    }

    // ------------------------------------------------------------------ costs in words

    /** B93 (Shadowgrange Archfiend's madness costs {2}{B} and 8 life; only its printed cost showed): "{2}{B}, Pay 8 life". */
    static String costText(String cost) {
        try {
            return new Cost(cost, false).toSimpleString();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * B82 (Yawgmoth: after paying 1 life the sacrifice has no Cancel, and nothing said so): Forge makes the rest of a cost
     * mandatory once life is paid. True only when a part that comes after this one asks you to choose something.
     */
    static boolean choiceAfter(CostPart life, List<CostPart> parts) {
        boolean after = false;
        for (CostPart c : parts) {
            if (!after && (c == life || (c.getClass() == life.getClass() && c.getAmount().equals(life.getAmount())))) { after = true; continue; }
            if (!after || c.payCostFromSource()) continue;
            if (c instanceof forge.game.cost.CostSacrifice || c instanceof forge.game.cost.CostTapType || c instanceof forge.game.cost.CostReturn
                    || c instanceof forge.game.cost.CostExile || c instanceof forge.game.cost.CostReveal || c instanceof forge.game.cost.CostPutCounter
                    || (c instanceof forge.game.cost.CostDiscard && !"Hand".equals(c.getType()) && !"Random".equals(c.getType()) && !"LastDrawn".equals(c.getType())))
                if (!"All".equals(c.getAmount()) && !"All".equals(c.getType()) && !"OriginalHost".equals(c.getType())) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ the goal of a cost and each card's part (A29)

    /**
     * A29 (nothing added up the total while picking): the goal of a cost that needs a total, for the table's running sum:
     * "goalKind" ("manaValue", "power", "manaSymbols", "types"), "goal", "goalExact" (exactly that much, not more), and a
     * "value" on every card option ("types" instead: its card types, which count once each). tally = Forge's own marker.
     */
    static void goal(SpellAbility sa, String tally, int goal, List<?> choices, JsonArray options, JsonObject decision) {
        if (tally == null || tally.isEmpty() || goal <= 0) return;
        String colour = tally.startsWith("ManaSymbols_") ? tally.substring("ManaSymbols_".length()) : null;
        String kind = colour != null ? "manaSymbols" : switch (tally) { case "CMC" -> "manaValue"; case "Power" -> "power"; case "Types" -> "types"; default -> null; };
        if (kind == null) return;
        for (int i = 0; i < choices.size() && i < options.size(); i++) {
            if (!(choices.get(i) instanceof Card c)) return;
            JsonObject o = options.get(i).getAsJsonObject();
            switch (kind) {
                case "manaValue" -> o.addProperty("value", c.getCMC());
                case "power" -> o.addProperty("value", forge.game.card.CardLists.getTotalPower(List.of(c), sa));
                case "manaSymbols" -> o.addProperty("value", forge.game.card.CardLists.getTotalChroma(List.of(c), MagicColor.fromName(colour)));
                default -> {
                    JsonArray t = new JsonArray();
                    for (forge.card.CardType.CoreType x : c.getType().getCoreTypes()) t.add(x.name());
                    o.add("types", t);
                }
            }
        }
        decision.addProperty("goalKind", kind);
        decision.addProperty("goal", goal);
        if (colour != null) decision.addProperty("goalColor", colour.toLowerCase(Locale.ROOT));
        if ("manaValue".equals(kind) && exact(sa)) decision.addProperty("goalExact", true);
    }

    private static boolean exact(SpellAbility sa) {
        try {
            if (sa != null && sa.getPayCosts() != null)
                for (CostPart c : sa.getPayCosts().getCostParts()) if (String.valueOf(c.getType()).contains("withTotalCMCEQ")) return true;
        } catch (RuntimeException e) {
            // "or more"
        }
        return false;
    }

    // ------------------------------------------------------------------ an offer that can't be cast (CA-2b)

    /**
     * CA-2b (discover offered "Cast" for a Counterspell with nothing to counter): no way of casting this card for free has a
     * legal target now. False on any doubt. Run with an AI controller in place (nothing may be asked).
     */
    static boolean noTargetFor(Card c, Player p) {
        try {
            if (c.isLand()) return false;
            boolean[] none = { false };
            p.runWithController(() -> {
                List<SpellAbility> ways = AbilityUtils.getBasicSpellsFromPlayEffect(c, p);
                if (ways.isEmpty()) return;
                for (SpellAbility s : ways) {
                    if (s.isLandAbility()) return;
                    if (s.getActivatingPlayer() == null) s.setActivatingPlayer(p);
                    if (CastWhy.targetable(s) && !CastWhy.noLegalMode(s)) return;
                }
                none[0] = true;
            }, new PlayerControllerAi(p.getGame(), p, p.getOriginalLobbyPlayer()));
            return none[0];
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** A44: the {least, most} of a list question; Forge's -1 is "no limit" (most) or "none is fine" (least). */
    static int[] range(int min, int max, int size) {
        return max < 0 ? new int[] { 0, size } : new int[] { Math.max(min, 0), max };
    }

    static String lowerFirst(String s) {
        return s == null || s.isEmpty() || s.startsWith("{") ? s : s.substring(0, 1).toLowerCase(Locale.ROOT) + s.substring(1);
    }
}
