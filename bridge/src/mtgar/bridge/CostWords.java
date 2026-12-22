package mtgar.bridge;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 0.3.3 (run 5: Aryel, Ruthless Technomancer, Resonance Technician): Forge writes every cost of X things as "Tap any number of
 * untapped Knights you control", "You may sacrifice any number of artifacts", "Remove any number of ki counters". About 40
 * cards say X there, and their effect speaks of X, so the text named an X that stood nowhere. Here the card's own words are
 * used, when it prints exactly that cost: the same verb and the same things, with one count. Cards that do say "any number
 * of" keep it, or get it where Forge says X (Hierophant Bio-Titan). Without a printed text of that name (face down, an
 * ability another card was given) Forge's words stay.
 * Called by Decider.cleanText, so the option, its cost, the question and the log all say the same.
 */
final class CostWords {
    private CostWords() { }

    private static final String COUNT = "(X|any number of|one or more) (untapped )?([^:,.(?\\n]{1,60}?)(?= you control| from |[:,(?\\n]|\\.(?!\\w)|$)";   // not the "Card" of "Card.YouCtrl"
    private static final Pattern FORGE = Pattern.compile("\\b(?:([Yy]ou may sacrifice)|([Tt]ap|[Ss]acrifice|[Ee]xile|[Rr]emove)) " + COUNT);
    private static final Pattern PRINTED = Pattern.compile("\\b(may )?(tap|sacrifice|exile|remove) " + COUNT, Pattern.CASE_INSENSITIVE);
    /** "Aryel, Knight of Windgrace - {B}, ..." (questions, the stack), "Alice activated Aryel, Knight of Windgrace - ..." (the log). */
    private static final Pattern NAME = Pattern.compile("(?:^|\\n)(?:[^\\n]{0,60}? (?:activated|cast|triggered) )?([^\\n]{2,80}?) +- ");
    private static final Map<String, String> TEXTS = new ConcurrentHashMap<>();   // name -> printed text, "" for no such card

    /** name: the card the text is about, or null to read it from the text. */
    static String asPrinted(String text, String name) {
        if (!text.contains("any number of ") && !text.contains("one or more ") && !text.contains(" X ")) return text;
        try {
            Matcher f = FORGE.matcher(text);
            if (!f.find()) return text;
            String printed = "";
            if (name != null) printed = textOf(name);
            else for (Matcher n = NAME.matcher(text); printed.isEmpty() && n.find(); ) printed = textOf(n.group(1).trim());
            if (printed.isEmpty()) return text;
            StringBuffer b = new StringBuffer();   // R22 artsweep: Matcher.appendReplacement(StringBuilder) is API 34 on Android
            do {
                f.appendReplacement(b, Matcher.quoteReplacement(cost(f, printed)));
            } while (f.find());
            return f.appendTail(b).toString();
        } catch (RuntimeException e) {
            return text;   // only words
        }
    }

    private static String cost(Matcher f, String printed) {
        String verb = f.group(1) != null ? "sacrifice" : f.group(2), count = null, things = null;
        boolean may = false;
        for (Matcher p = PRINTED.matcher(printed); p.find(); ) {
            if (!p.group(2).equalsIgnoreCase(verb) || (p.group(4) == null) != (f.group(4) == null) || !one(p.group(5)).equals(one(f.group(5)))) continue;
            if (count != null && !count.equalsIgnoreCase(p.group(3))) return f.group();   // said with two counts: which one is the cost?
            count = p.group(3);
            things = p.group(5);
            may = p.group(1) != null;
        }
        if (count == null || count.equalsIgnoreCase(f.group(3))) return f.group();
        String start = f.group(1) == null ? f.group(2) : may ? f.group(1) : f.group(1).startsWith("Y") ? "Sacrifice" : "sacrifice";
        return start + " " + count + " " + (f.group(4) == null ? "" : f.group(4)) + things;
    }

    /** To compare: "Knights" and "Knight", "Myr" and "Myrs". */
    private static String one(String things) {
        String t = things.trim().toLowerCase(java.util.Locale.ROOT);
        return t.endsWith("s") ? t.substring(0, t.length() - 1) : t;
    }

    static String textOf(String name) {
        return TEXTS.computeIfAbsent(name, n -> {
            forge.card.CardRules r = forge.StaticData.instance().getCommonCards().getRules(n, false);
            if (r == null) return "";
            StringBuilder b = new StringBuilder();
            for (forge.card.ICardFace face : new forge.card.ICardFace[] { r.getMainPart(), r.getOtherPart() })
                if (face != null && face.getOracleText() != null) b.append(face.getOracleText().replace("\\n", "\n")).append('\n');
            return b.toString();
        });
    }
}
