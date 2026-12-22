// mtg-ar bridge. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.staticability.StaticAbility;
import forge.game.staticability.StaticAbilityMode;
import forge.game.zone.ZoneType;

/**
 * 0.3.3 (row E-6: an opponent's Standard Bearer out, Lightning Bolt still offered players and other creatures; clicking one said
 * "Cannot target this player (Hexproof? ...)" or took the cast back with "Invalid target specification"): "that player must
 * choose at least one Flagbearer on the battlefield if able". Forge has the rule, but tells its target question only about
 * cards, only when something else was filtered out, and only for spells with one targeting part. Here: the cards the open
 * target step has to choose from. Read only; no rule = null, and the question stays as it was.
 */
final class MustTarget {
    private MustTarget() {}

    /**
     * The Flagbearers one of which must be chosen in this step, or null: the rule doesn't apply to this spell or ability (your
     * own Flagbearer, a trigger, a copy), one is already chosen, this part can't target any, or a later part still can.
     */
    static List<Card> forced(SpellAbility part, Player chooser) {
        try {
            if (part == null || chooser == null || !part.usesTargeting() || part.hasParam("TargetingPlayer")) return null;
            SpellAbility root = part.getRootAbility();
            Card host = root.getHostCard();
            if (host == null || root.isCopied() || host.getController() != chooser) return null;
            Game game = host.getGame();
            for (Card c : game.getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES))
                for (StaticAbility st : c.getStaticAbilities()) {
                    if (!st.checkConditions(StaticAbilityMode.MustTarget) || !st.matchesValidParam("ValidSA", root)) continue;
                    String type = st.getParam("ValidTarget");
                    ZoneType zone = ZoneType.smartValueOf(st.getParam("ValidZone"));
                    if (chosen(root, type, zone)) continue;
                    List<Card> here = able(part, type, zone);
                    if (here.isEmpty()) continue;
                    boolean later = false;
                    for (SpellAbility s = part.getSubAbility(); s != null && !later; s = s.getSubAbility())
                        later = s.usesTargeting() && !s.hasParam("TargetingPlayer") && !able(s, type, zone).isEmpty();
                    if (!later) return here;
                }
        } catch (RuntimeException e) {
            // Forge's own check still runs once the targets are chosen
        }
        return null;
    }

    private static boolean chosen(SpellAbility root, String type, ZoneType zone) {
        for (SpellAbility s = root; s != null; s = s.getSubAbility())
            if (s.usesTargeting() && s.getTargets() != null)
                for (Card t : s.getTargets().getTargetCards()) if (t.getType().hasStringType(type) && t.isInZone(zone)) return true;
        return false;
    }

    private static List<Card> able(SpellAbility part, String type, ZoneType zone) {
        List<Card> out = new ArrayList<>();
        if (!part.getTargetRestrictions().getZone().contains(zone)) return out;
        for (Card c : part.getHostCard().getGame().getCardsIn(zone)) if (c.getType().hasStringType(type) && part.canTarget(c)) out.add(c);
        return out;
    }

    /** "Standard Bearer must be chosen as a target if able." */
    static String text(List<Card> forced) {
        List<String> names = new ArrayList<>();
        for (Card c : forced) if (!names.contains(c.getName())) names.add(c.getName());
        return String.join(" or ", names) + " must be chosen as a target if able.";
    }

    /** Why Forge refused the finished targets ("Invalid target specification"), for the spell or ability being cast; or null. */
    static String refused(SpellAbility sa, Player chooser) {
        try {
            if (sa == null) return null;
            for (SpellAbility s = sa.getRootAbility(); s != null; s = s.getSubAbility()) {
                List<Card> f = forced(s, chooser);
                if (f != null) return text(f) + " The cast was taken back.";
            }
        } catch (RuntimeException e) {
            // Forge's words
        }
        return null;
    }

    /**
     * Leaves only the forced cards (and the buttons that don't finish) among a target question's options. False = nothing
     * changed (none of the forced cards is on offer: never leave a question without its targets).
     */
    static boolean onlyThese(List<Card> forced, JsonArray options, List<Runnable> clicks) {
        List<Integer> ids = new ArrayList<>();
        for (Card c : forced) ids.add(c.getId());
        boolean any = false;
        for (int i = 0; i < options.size(); i++) any |= isOne(options.get(i).getAsJsonObject(), ids);
        if (!any) return false;
        for (int i = options.size() - 1; i >= 0; i--) {
            JsonObject o = options.get(i).getAsJsonObject();
            if (isOne(o, ids) || (o.has("button") && "cancel".equals(o.get("button").getAsString()))) continue;
            options.remove(i);
            clicks.remove(i);
        }
        for (int i = 0; i < options.size(); i++) options.get(i).getAsJsonObject().addProperty("id", i);
        return true;
    }

    private static boolean isOne(JsonObject o, List<Integer> ids) {
        return o.has("card") && o.getAsJsonObject("card").has("id") && ids.contains(o.getAsJsonObject("card").get("id").getAsInt());
    }
}
