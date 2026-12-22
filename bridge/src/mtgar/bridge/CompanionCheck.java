// mtg-ar bridge. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import forge.card.CardType;
import forge.card.mana.ManaCostShard;
import forge.deck.Deck;
import forge.deck.DeckSection;
import forge.game.keyword.Companion;
import forge.game.keyword.Keyword;
import forge.item.PaperCard;

/**
 * 0.3.3 (CO-7: Lurrus under "Companion" and one Serra Angel in the deck: the deck check said nothing, and the game started
 * without the companion): why a Commander deck's companion can't be used, for the deck check. The same rules as Forge's
 * Player.assignCompanion, which looks at the deck and the commanders (CR 702.139b) and leaves an illegal companion out silently.
 */
final class CompanionCheck {
    private CompanionCheck() {}

    /** card = the companion; cards = it, and the first card that breaks its rule (if one does). */
    record Problem(String companion, String text, List<String> cards) {}

    /** Tests turn this on (LiveTests.main): a fault here must fail there, not look like "nothing to say". */
    static boolean rethrow;

    /** One line for each card with companion in the sideboard that can't be this deck's companion. Empty when all is well. */
    static List<Problem> problems(Deck d) {
        List<Problem> out = new ArrayList<>();
        if (d == null || !d.has(DeckSection.Sideboard)) return out;
        List<PaperCard> deck = new ArrayList<>(d.getCommanders());
        deck.addAll(d.getMain().toFlatList());
        for (PaperCard pc : new java.util.LinkedHashSet<>(d.get(DeckSection.Sideboard).toFlatList())) {
            try {
                for (String k : pc.getRules().getMainPart().getKeywords()) {   // from the script: no game, no card
                    if (!k.startsWith("Companion:") || !(Keyword.getInstance(k) instanceof Companion rule)) continue;
                    String name = pc.getName(), start = name + " can't be your companion: ";
                    if (name.equals("Lutri, the Spellchaser")) { out.add(new Problem(name, name + " is banned as a companion in Commander.", List.of(name))); continue; }
                    if ("DeckSizePlus20".equals(rule.getSpecialRules())) {
                        if (deck.size() < 120) out.add(new Problem(name, start + "it needs a deck of at least 120 cards.", List.of(name)));
                        continue;
                    }
                    if ("SharesCardType".equals(rule.getSpecialRules())) {
                        if (!shareType(deck)) out.add(new Problem(name, start + "your nonland cards don't all share a card type.", List.of(name)));
                        continue;
                    }
                    String bad = firstBad(deck, rule);
                    if (bad != null) out.add(new Problem(name, start + bad + " doesn't fit its rule.", List.of(name, bad)));
                }
            } catch (RuntimeException e) {
                if (rethrow) throw e;
                System.err.println("companion check, " + pc.getName() + ": " + e);   // the deck check goes on without this line
            }
        }
        return out;
    }

    private static String firstBad(List<PaperCard> deck, Companion rule) {
        Set<String> names = new HashSet<>();
        for (PaperCard pc : deck) {
            String special = rule.getSpecialRules();
            boolean ok = special == null ? fits(pc, rule.getDeckRestriction())
                    : switch (special) {
                        case "UniqueNames" -> pc.getRules().getType().isLand() || names.add(pc.getName());
                        case "UniqueManaSymbols" -> uniqueSymbols(pc);
                        default -> true;   // a rule this check doesn't know
                    };
            if (!ok) return pc.getName();
        }
        return null;
    }

    /**
     * Does the card fit one part of a rule such as "Permanent.cmcLE2,Instant,Sorcery"? Answered from the card's rules: Forge's own
     * isValid needs a game for everything after the dot and threw without one, so Lurrus, Obosh, Gyruda, Keruga and Kaheera were
     * never checked. Rules count a split card's halves together, a two-faced card by its front, X as 0. A part unknown here fits.
     */
    private static boolean fits(PaperCard pc, String restriction) {
        CardType type = pc.getRules().getType();
        for (String part : restriction.split(",")) {
            int dot = part.indexOf('.');
            boolean is = switch (dot < 0 ? part : part.substring(0, dot)) {
                case "Permanent" -> type.isPermanent();
                case "Creature" -> creature(pc);
                case "Instant" -> type.isInstant();
                case "Sorcery" -> type.isSorcery();
                case "Land" -> type.isLand();
                default -> true;   // "Card"
            };
            if (is && (dot < 0 || has(pc, type, part.substring(dot + 1)))) return true;
        }
        return false;
    }

    private static boolean has(PaperCard pc, CardType type, String property) {
        int mv = pc.getRules().getManaCost().getCMC();
        if (property.matches("cmc(LE|GE)\\d+")) return property.charAt(3) == 'L' ? mv <= Integer.parseInt(property.substring(5)) : mv >= Integer.parseInt(property.substring(5));
        if (property.matches("cmcM2[01]")) return mv % 2 == property.charAt(5) - '0';
        if (property.equals("nonCreature")) return !creature(pc);
        List<String> keywords = new ArrayList<>();
        for (String k : pc.getRules().getMainPart().getKeywords()) keywords.add(k);
        if (property.equals("hasAbility Activated")) return activated(pc, keywords);
        if (!CardType.isACreatureType(property) || type.hasSubtype(property) || keywords.contains("Changeling")) return true;
        return defines(pc, "AddAllCreatureTypes$ True");   // Mistform Ultimus
    }

    /** Grist, the Hunger Tide is a creature in the deck too. (For Umori the game goes by the printed types: shareType.) */
    private static boolean creature(PaperCard pc) { return pc.getRules().getType().isCreature() || defines(pc, "AddType$ Creature"); }

    private static boolean defines(PaperCard pc, String what) {
        for (String s : pc.getRules().getMainPart().getStaticAbilities()) if (s.contains("CharacteristicDefining$ True") && s.contains(what)) return true;
        return false;
    }

    /** Has it an activated ability? Yes when in doubt: then nothing is said. */
    private static boolean activated(PaperCard pc, List<String> keywords) {
        for (String a : pc.getRules().getMainPart().getAbilities()) if (a.startsWith("AB$")) return true;
        for (String t : List.of("Plains", "Island", "Swamp", "Mountain", "Forest")) if (pc.getRules().getType().hasSubtype(t)) return true;   // CR 305.6
        String text = pc.getRules().getMainPart().getOracleText();
        if (text != null && text.contains(":")) return true;
        for (String k : keywords) for (String a : ACTIVATED) if (k.startsWith(a)) return true;
        return false;
    }

    /** Keywords that are activated abilities (CR 702), for cards without reminder text. */
    private static final List<String> ACTIVATED = List.of("Equip", "Cycling", "TypeCycling", "Crew", "Outlast", "Level up", "Unearth", "Reinforce", "Fortify", "Scavenge",
            "Embalm", "Eternalize", "Ninjutsu", "Commander ninjutsu", "Transfigure", "Transmute", "Saddle", "Reconfigure", "Encore", "Station", "Craft");

    private static boolean uniqueSymbols(PaperCard pc) {
        if (pc.getRules().getSplitType() == forge.card.CardSplitType.Split)   // both halves together, as the game counts them: Fire // Ice has {1} twice
            return unique(pc.getRules().getMainPart().getManaCost(), pc.getRules().getOtherPart().getManaCost());
        return unique(pc.getRules().getMainPart().getManaCost());
    }

    private static boolean unique(forge.card.mana.ManaCost... costs) {
        Set<Object> seen = new HashSet<>();   // coloured symbols, and the generic numbers
        for (forge.card.mana.ManaCost cost : costs) {
            for (ManaCostShard s : cost) if (!seen.add(s)) return false;
            if ((cost.getGenericCost() > 0 || cost.getCMC() == 0) && !seen.add(cost.getGenericCost())) return false;
        }
        return true;
    }

    private static boolean shareType(List<PaperCard> deck) {
        Set<CardType.CoreType> types = java.util.EnumSet.allOf(CardType.CoreType.class);
        for (PaperCard pc : deck) if (!pc.getRules().getType().isLand()) {
            Set<CardType.CoreType> its = new HashSet<>();
            for (CardType.CoreType t : pc.getRules().getType().getCoreTypes()) its.add(t);
            types.retainAll(its);
        }
        return !types.isEmpty();
    }
}
