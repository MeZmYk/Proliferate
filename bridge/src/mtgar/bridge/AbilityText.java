// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import forge.game.card.Card;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.WrappedAbility;

/**
 * R16 prompt (owner: "the panel says 'Choose a target - Balefire Liege: select target player or planeswalker' and does not
 * tell me what I actually need to do"): the rules text of the spell / ability a question is about, with the card's name,
 * as the decision's "abilityText": "Balefire Liege deals 3 damage to target player or planeswalker." Forge's own target
 * prompt only carries the restriction ("Select target player or planeswalker").
 *
 * Order: the ability's own SpellDescription (a chosen mode of a charm has its own), else, for a triggered ability, the
 * trigger's text without its "Whenever ..., " condition, else the nearest parent's / the root's description. CARDNAME is
 * the card's name; X is filled in when it was announced (Jaya's Immolating Inferno with X=4: "deals 4 damage"). Null when
 * there is nothing (or the host is face down: its text is hidden information).
 */
final class AbilityText {
    private AbilityText() {}

    private static final int MAX = 320;
    // "Whenever you cast a red spell, " / "At the beginning of your upkeep, " / "When CARDNAME enters, if you ..., "
    private static final Pattern CONDITION = Pattern.compile("^(?:When|Whenever|At)\\b[^,.]{2,160},\\s+(?:if\\b[^,.]{2,120},\\s+)?(?=\\S)");
    private static final Pattern X_WORD = Pattern.compile("(?<![A-Za-z{])X(?![A-Za-z}])");
    private static final Pattern X_DEFINED = Pattern.compile("\\bX (?:is|equals|can't|can not|cannot)\\b|\\bwhere X\\b");

    /** The text for sa, or null. Never throws. */
    static String of(SpellAbility sa) {
        try {
            return text(sa);
        } catch (RuntimeException e) {
            return null;   // only a hint: never break a question
        }
    }

    /** The full trigger text ("Whenever you cast a red spell, Balefire Liege deals ..."), or null: for a tooltip. */
    static String triggerOf(SpellAbility sa) {
        try {
            SpellAbility node = sa instanceof WrappedAbility w ? w.getWrappedAbility() : sa;
            if (node == null || !node.isTrigger() || hidden(node)) return null;
            Trigger t = node.getTrigger();
            String s = t.replaceAbilityText(t.toString(true), sa, true);
            return finish(s, node);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static boolean hidden(SpellAbility sa) {
        Card host = sa.getHostCard();
        return host == null || host.isFaceDown();
    }

    private static String text(SpellAbility sa) {
        if (sa == null) return null;
        SpellAbility node = sa instanceof WrappedAbility w && w.getWrappedAbility() != null ? w.getWrappedAbility() : sa;
        if (hidden(node)) return null;
        String s = own(node);
        if (s.isEmpty() && node.isTrigger()) {
            Trigger t = node.getTrigger();
            s = t.replaceAbilityText(t.toString(true), sa, true);
            if (s.contains("ABILITY")) s = "";
            Matcher m = CONDITION.matcher(s);
            if (m.find() && s.length() - m.end() >= 8) s = s.substring(m.end());
        }
        // a sub-ability without its own words (Decimate's second target): the nearest parent's, then the root's
        for (SpellAbility p = node.getParent(); s.isEmpty() && p != null; p = p.getParent()) s = own(p);
        if (s.isEmpty()) s = nz(node.getRootAbility().getDescription());
        // a permanent spell (Rancor's "Enchant creature" target): Forge's description is just the name; say what it does
        Card host = node.getHostCard();
        if (node.getRootAbility().isSpell() && host.isPermanent() && (s.isEmpty() || s.trim().equalsIgnoreCase(host.getName()))) s = oracle(host);
        return finish(s, node);
    }

    /** The card's Oracle text in one line, without reminder text: "Enchant creature. Enchanted creature gets +2/+0 ..." */
    private static String oracle(Card c) {
        StringBuilder b = new StringBuilder();
        for (String line : nz(c.getOracleText()).replace("\\n", "\n").split("\n")) {
            String l = line.replaceAll("\\([^()]*\\)", "").replaceAll("\\s+", " ").trim();
            if (l.isEmpty()) continue;
            if (b.length() > 0) b.append(' ');
            b.append(l).append(l.matches(".*[.!?:\u2014]$") ? "" : ".");
        }
        return b.toString();
    }

    private static String own(SpellAbility sa) {
        if (sa.hasParam("SpellDescription")) return nz(sa.getParam("SpellDescription")).trim();
        return "";
    }

    private static String finish(String s, SpellAbility node) {
        if (s == null) return null;
        Card host = node.getHostCard();
        String name = host.getDisplayName();
        s = s.replace("CARDNAME", name).replace("NICKNAME", name);
        if (node.getOriginalHost() != null) s = s.replace("ORIGINALHOST", node.getOriginalHost().getDisplayName());
        s = Decider.cleanText(s, null);
        if (s == null) return null;
        s = s.replace("\\n", " ").replaceAll("\\s+", " ").trim();
        // X announced (Fireball, Jaya's Immolating Inferno, an {X} ability): say the number, unless the text defines X itself
        Integer x = node.getRootAbility().getXManaCostPaid();
        if (x != null && X_WORD.matcher(s).find() && !X_DEFINED.matcher(s).find()) s = X_WORD.matcher(s).replaceAll(String.valueOf(x));
        if (s.isEmpty() || s.contains("CARDNAME") || s.contains("ABILITY")) return null;
        if (Character.isLowerCase(s.charAt(0))) s = Character.toUpperCase(s.charAt(0)) + s.substring(1);
        if (s.length() > MAX) s = s.substring(0, MAX - 1).replaceAll("\\s+\\S*$", "") + "\u2026";
        return s;
    }

    private static String nz(String s) { return s == null ? "" : s; }
}
