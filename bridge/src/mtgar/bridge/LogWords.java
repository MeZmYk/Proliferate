// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * R19 rules (#11, #14): plain English for the sentences Forge generates (stack descriptions, the game log, reveal
 * notices), on top of Decider.cleanText's fixes. The owner's Enlightened Tutor log read "You search your library for an
 * artifact or enchantment card, reveals it, puts it, then shuffles": verbs after the first kept Forge's third person, and
 * a card searched for and put back into the library had no destination and the wrong order (the card goes on top AFTER
 * the shuffle). The Revealed panel read "Face-down card leaves the Brannoc's Battlefield: Brannoc's graveyard".
 *
 * Fixed here, for every effect of the same shape (not one card):
 *   - "You search ..., reveals it, puts it into their hand, then shuffles" -> "You search ..., reveal it, put it into ...,
 *     then shuffle" (every verb joined to a "You" sentence by ", ", ", then ", " and "...);
 *   - "..., reveals it, puts it, then shuffles" (Forge's text for a search back into the library) -> "..., reveals it,
 *     then shuffles and puts it on top of their library" (bottom / Nth from the top when the card's script says so);
 *   - "the Brannoc's Battlefield" -> "Brannoc's battlefield" (Forge's zone names inside a sentence);
 *   - the face-down reveal: "Brannoc's face-down card (Fell the Mighty) went to their graveyard".
 * Only words change; anything that does not match is returned as it was.
 */
final class LogWords {
    private LogWords() {}

    /** Third-person verbs Forge writes after "You" (Decider.YOU_VERB's list, plus a few joined verbs). */
    private static final String VERBS = "has|does|loses|gains|draws|discards|sacrifices|reveals|puts|exiles|chooses|pays|mills|"
            + "searches|shuffles|returns|creates|gets|takes|deals|adds|casts|plays|attacks|wins|looks|scries|untaps|taps|"
            + "activates|skips|flips|rolls|proliferates|investigates|surveils|fights|becomes|counters|destroys|copies|cycles|"
            + "explores|connives|discovers|manifests|ventures|attaches|separates|seeks|learns|amasses|transforms|loots";
    // a sentence whose subject is You: at the start, after a sentence end, or after "Card name - "
    private static final Pattern YOU_SENTENCE = Pattern.compile("(?:(?<=^)|(?<=[.!?:;]\\s)|(?<=\\s-\\s))You [^.!?;]*");
    private static final Pattern JOINED_VERB = Pattern.compile("(, then |, and then |, and |, | and then | and | then )(" + VERBS + ")\\b");
    private static final Map<String, String> BASE = Map.of("has", "have", "does", "do", "searches", "search", "scries", "scry",
            "copies", "copy");

    /** Forge's search back into a library: "reveals it, puts it, then shuffles" (no destination, wrong order). */
    private static final Pattern SEARCH_TO_LIBRARY = Pattern.compile(
            "(reveals? (?:it|them), )?(puts?) (it|them), then (shuffles?)(?=[.;]|$)");
    private static final Pattern NAME_PREFIX = Pattern.compile("^(?:[A-Z][A-Za-z ]{0,22}: )?(.{2,80}?) - ");
    // "the Brannoc's Battlefield" (Forge's Zone.toString in a sentence); Hand / Exile / Stack only before ":" (card names
    // end in "'s Hand", "'s Exile": Sythis, Harvest's Hand; Zuko's Exile)
    private static final Pattern THE_ZONE = Pattern.compile("\\bthe ([A-Z][^.:;,]{0,40}?)'s (Battlefield|Graveyard|Library|(?:Hand|Exile|Stack)(?=:))");
    private static final Pattern POSS_ZONE = Pattern.compile("(?<=(?:[a-z]'s|\\b[Yy]our) )(Battlefield|Graveyard|Library)\\b");

    /** Applied by Decider.cleanMore to every text after its own "You" fixes. */
    static String fix(String t) {
        if (t == null || t.isEmpty()) return t;
        try {
            if (t.contains(", then shuffle")) t = searchToLibrary(t);
            if (t.contains("You ")) t = joinedVerbs(t);
            if (t.contains("'s ")) {
                t = replaceEach(THE_ZONE.matcher(t), m -> Matcher.quoteReplacement(m.group(1) + "'s " + m.group(2).toLowerCase()));
                t = replaceEach(POSS_ZONE.matcher(t), m -> m.group(1).toLowerCase());
            }
            // "the top 3 cards of Your library": a capital "Your" inside a sentence
            if (t.contains("Your ")) t = MID_YOUR.matcher(t).replaceAll("your");
            // Ponder: "You may have that player shuffle their library" (that player = you)
            t = t.replace("You may have that player shuffle their library", "You may shuffle your library");
            return t;
        } catch (RuntimeException e) {
            return t;   // only words: never break a text
        }
    }

    /** R22 artsweep: Matcher.replaceAll(Function) (API 34 on Android: NoSuchMethodError on Android 8-13), same result. */
    static String replaceEach(Matcher m, java.util.function.Function<Matcher, String> f) {
        StringBuffer b = new StringBuffer();
        while (m.find()) m.appendReplacement(b, f.apply(m));
        m.appendTail(b);
        return b.toString();
    }

    private static final Pattern CARDS_REVEALS = Pattern.compile("\\b(cards?) reveals? (it|them)\\b");
    private static final Pattern MID_YOUR = Pattern.compile("(?<=\\b(?:of|to|into|from|in|on|onto|at|under|with) )Your\\b");

    private static String joinedVerbs(String t) {
        Matcher s = YOU_SENTENCE.matcher(t);
        StringBuffer out = new StringBuffer();   // R22 artsweep: Matcher.appendReplacement(StringBuilder) is API 34 on Android
        while (s.find()) {
            Matcher v = JOINED_VERB.matcher(s.group());
            StringBuffer b = new StringBuffer();   // R22 artsweep: Matcher.appendReplacement(StringBuilder) is API 34 on Android
            while (v.find()) v.appendReplacement(b, Matcher.quoteReplacement(v.group(1) + base(v.group(2))));
            v.appendTail(b);
            String y = CARDS_REVEALS.matcher(b.toString()).replaceAll("$1 and reveal $2");   // Intuition: "three cards reveals them"
            s.appendReplacement(out, Matcher.quoteReplacement(yourZones(y)));
        }
        s.appendTail(out);
        return out.toString();
    }

    // Decider.youTheir changes only the first "their library" of a sentence ("You search your library ..., put it into
    // their hand"): every "their library / graveyard / hand" of a "You" sentence is yours, until another player is named
    private static final Pattern THEIR_ZONE = Pattern.compile("\\btheir (library|graveyard|hand)\\b");
    private static final Pattern OTHER_PLAYER = Pattern.compile(
            "\\b(player|players|opponent|opponents|each|another|target|they|them|owner|owner's|controller|controller's)\\b",
            Pattern.CASE_INSENSITIVE);

    private static String yourZones(String sentence) {
        Matcher m = THEIR_ZONE.matcher(sentence);
        StringBuffer b = new StringBuffer();   // R22 artsweep: Matcher.appendReplacement(StringBuilder) is API 34 on Android
        while (m.find()) {
            boolean other = OTHER_PLAYER.matcher(sentence.substring(0, m.start())).find();
            m.appendReplacement(b, Matcher.quoteReplacement(other ? m.group() : "your " + m.group(1)));
        }
        m.appendTail(b);
        return b.toString();
    }

    static String base(String v) {
        String b = BASE.get(v);
        if (b != null) return b;
        if (v.endsWith("ies")) return v.substring(0, v.length() - 3) + "y";
        if (v.matches(".*(ches|shes|sses|xes)")) return v.substring(0, v.length() - 2);
        return v.endsWith("s") ? v.substring(0, v.length() - 1) : v;
    }

    private static String searchToLibrary(String t) {
        Matcher m = SEARCH_TO_LIBRARY.matcher(t);
        if (!m.find()) return t;
        Matcher n = NAME_PREFIX.matcher(t);
        String where = n.find() ? libraryPlace(n.group(1)) : "on top of their library";
        String reveal = m.group(1) == null ? "" : m.group(1);
        return t.substring(0, m.start()) + reveal + "then " + m.group(4) + " and " + m.group(2) + " " + m.group(3) + " " + where
                + t.substring(m.end());
    }

    private static final Map<String, String> PLACES = new ConcurrentHashMap<>();
    private static final Pattern LIB_POS = Pattern.compile("LibraryPosition\\$\\s*(-?\\d+)");

    /**
     * Where this card's library search puts the card back: "on top of their library" (Forge's default, LibraryPosition 0:
     * Enlightened / Mystical / Worldly / Vampiric Tutor...), "on the bottom of their library" (-1), "third from the top of
     * their library" (2: Long-Term Plans). From the card's script; the default when the name isn't a card.
     */
    static String libraryPlace(String cardName) {
        return PLACES.computeIfAbsent(cardName, LogWords::placeOf);
    }

    private static String placeOf(String cardName) {
        try {
            forge.card.CardRules r = forge.StaticData.instance().getCommonCards().getRules(cardName, true);
            if (r != null) for (forge.card.ICardFace f : r.getAllFaces()) {
                if (f == null) continue;
                List<String> lines = new java.util.ArrayList<>();
                f.getAbilities().forEach(lines::add);
                f.getTriggers().forEach(lines::add);
                f.getVariables().forEach(e -> lines.add(e.getValue()));
                for (String l : lines) {
                    if (!l.contains("Origin$ Library") || !l.contains("Destination$ Library") || l.contains("Defined$")
                            || l.contains("ChangeZoneAll")) continue;
                    Matcher p = LIB_POS.matcher(l);
                    int pos = p.find() ? Integer.parseInt(p.group(1)) : 0;
                    if (pos == 0) return "on top of their library";
                    if (pos < 0) return "on the bottom of their library";
                    String[] nth = { "", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth" };
                    return (pos < nth.length ? nth[pos] : (pos + 1) + "th") + " from the top of their library";
                }
            }
        } catch (RuntimeException e) {
            // not a card name: the usual place
        }
        return "on top of their library";
    }

    // ---- the face-down reveal (CR 708.9: a face-down permanent or spell leaving is revealed)
    private static final Pattern FACE_DOWN_LEAVES = Pattern.compile(
            "(?i)^Face-down card leaves (?:the )?(?:.{1,40}?'s |your |their )?(battlefield|stack):\\s*(?:.{1,40}?'s |your |their )?"
            + "(graveyard|exile|hand|library|command zone|command)\\.?\\s*$");

    /**
     * "Face-down card leaves the Brannoc's Battlefield: Brannoc's graveyard" (Forge's reveal notice) -> "Brannoc's face-down
     * card (Fell the Mighty) went to their graveyard"; the seat's own card: "Your face-down card (...) went to your
     * graveyard". names = the revealed cards, owner = their owner's name (null: unknown), mine = this seat owns them. Any
     * other text is returned unchanged.
     */
    static String revealNotice(String text, List<String> names, String owner, boolean mine) {
        if (text == null) return null;
        try {
            Matcher m = FACE_DOWN_LEAVES.matcher(text.trim());
            if (!m.matches()) return text;
            boolean spell = m.group(1).equalsIgnoreCase("stack");
            String zone = m.group(2).toLowerCase();
            String what = (mine ? "Your" : owner == null || owner.isBlank() ? "A" : owner + "'s") + " face-down " + (spell ? "spell" : "card")
                    + (names == null || names.isEmpty() ? "" : " (" + String.join(", ", names) + ")");
            String their = mine ? "your" : "their";
            String to = switch (zone) {
                case "graveyard" -> "went to " + their + " graveyard";
                case "exile" -> "was exiled";
                case "hand" -> "returned to " + their + " hand";
                case "library" -> "went into " + their + " library";
                default -> "went to the command zone";
            };
            return what + " " + to;
        } catch (RuntimeException e) {
            return text;
        }
    }
}
