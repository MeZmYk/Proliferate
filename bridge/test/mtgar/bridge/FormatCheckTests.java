// mtg-ar bridge tests. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * fb-0024 ("Can you add modes for Standard, Modern, and Pioneer?", "have you think in adding Pauper"): /api/check with
 * "legalIn" checks a Constructed deck for that format (LegalIn.java). Registered in LiveTests.
 *   formatCheckCards      legal and illegal decks per format, banned cards apart from cards never in the format, Pauper commons
 *   formatCheckCounts     5 copies (sideboard counted), cards with their own limit, 59 / 60 cards, sideboards of 14, 15 and 16
 *   formatCheckAnyCards   without "legalIn", or in Commander, the answer is the one from before
 */
final class FormatCheckTests {
    private FormatCheckTests() {}

    static JsonObject check(String format, String legalIn, String text) {
        JsonObject q = new JsonObject();
        q.addProperty("text", text);
        q.addProperty("format", format);
        if (legalIn != null) q.addProperty("legalIn", legalIn);
        return TesterServer.check(q);
    }

    /** "kind: text" of every issue of a list that reads fine. */
    static List<String> issues(String legalIn, String text) {
        JsonObject r = check("constructed", legalIn, text);
        LiveTests.check(r.get("ok").getAsBoolean(), "the list reads: " + r.get("problems"));
        List<String> out = new ArrayList<>();
        for (JsonElement e : r.getAsJsonArray("issues")) out.add(e.getAsJsonObject().get("kind").getAsString() + ": " + e.getAsJsonObject().get("text").getAsString());
        LiveTests.check(legalIn == null || out.isEmpty() == r.get("legality").isJsonNull(), "legality and issues agree: " + r.get("legality") + " / " + out);
        LiveTests.check(legalIn == null ? !r.has("legalIn") : r.has("legalIn") && r.get("legalIn").getAsString().equalsIgnoreCase(legalIn), "the answer names the format: " + r.get("legalIn"));
        return out;
    }

    static void legal(String legalIn, String text) {
        List<String> got = issues(legalIn, text);
        LiveTests.check(got.isEmpty(), text.replace("\n", ", ") + " is legal in " + legalIn + ": " + got);
    }

    /** Exactly one broken rule, of this kind, naming all of these. */
    static void broken(String legalIn, String text, String kind, String... says) {
        List<String> got = issues(legalIn, text);
        LiveTests.check(got.size() == 1 && got.get(0).startsWith(kind + ": "), text.replace("\n", ", ") + " in " + legalIn + " breaks one rule (" + kind + "): " + got);
        for (String s : says) LiveTests.check(got.get(0).contains(s), "it says \"" + s + "\": " + got);
    }

    static void cards() throws Exception {
        legal("legacy", "4 Brainstorm\n4 Force of Will\n52 Island\n");
        legal("modern", "4 Lightning Bolt\n4 Tarmogoyf\n52 Mountain\n");
        legal("pioneer", "4 Thoughtseize\n56 Swamp\n");
        legal("standard", "4 Llanowar Elves\n56 Forest\n");   // Foundations
        legal("pauper", "4 Lightning Bolt\n4 Counterspell\n26 Mountain\n26 Island\n");

        broken("modern", "4 Brainstorm\n4 Force of Will\n52 Island\n", "legality", "Not legal in Modern", "Brainstorm", "Force of Will");
        broken("pioneer", "4 Lightning Bolt\n56 Mountain\n", "legality", "Not legal in Pioneer", "Lightning Bolt");
        broken("standard", "4 Dark Ritual\n56 Swamp\n", "legality", "Not legal in Standard", "Dark Ritual");
        broken("pauper", "4 Tarmogoyf\n56 Forest\n", "legality", "Not legal in Pauper", "never printed as a common", "Tarmogoyf");

        broken("modern", "4 Mental Misstep\n56 Island\n", "banned", "Banned in Modern: Mental Misstep");
        broken("pioneer", "4 Oko, Thief of Crowns\n30 Island\n26 Forest\n", "banned", "Banned in Pioneer: Oko, Thief of Crowns");
        broken("standard", "4 Up the Beanstalk\n56 Forest\n", "banned", "Banned in Standard: Up the Beanstalk");
        broken("pauper", "4 Hymn to Tourach\n56 Swamp\n", "banned", "Banned in Pauper: Hymn to Tourach");
        broken("legacy", "4 Deathrite Shaman\n56 Swamp\n", "banned", "Banned in Legacy: Deathrite Shaman");
        broken("modern", "60 Island\n\nSideboard\n1 Mental Misstep\n", "banned", "Mental Misstep");
        // the printing named in the list does not matter, the card does
        legal("modern", "4 Lightning Bolt (LEA) 161\n56 Mountain\n");
        List<String> two = issues("modern", "4 Mental Misstep\n4 Brainstorm\n40 Island\n");
        LiveTests.check(two.size() == 3, "every broken rule is listed (size, banned, not legal): " + two);
    }

    static void counts() throws Exception {
        broken("modern", "5 Lightning Bolt\n55 Mountain\n", "copies", "Lightning Bolt (5, at most 4)");
        broken("modern", "4 Lightning Bolt\n56 Mountain\n\nSideboard\n1 Lightning Bolt\n", "copies", "Lightning Bolt (5, at most 4)");
        broken("modern", "3 Lightning Bolt (M10) 146\n2 Lightning Bolt (M11) 149\n55 Mountain\n", "copies", "Lightning Bolt (5, at most 4)");
        legal("modern", "40 Relentless Rats\n20 Swamp\n");
        legal("pioneer", "7 Seven Dwarves\n53 Mountain\n");
        broken("pioneer", "8 Seven Dwarves\n52 Mountain\n", "copies", "Seven Dwarves (8, at most 7)");

        broken("modern", "4 Lightning Bolt\n55 Mountain\n", "size", "at least 60", "has 59");
        broken("modern", "4 Lightning Bolt\n55 Mountain\n\nSideboard\n4 Shock\n", "size", "has 59");
        legal("modern", "4 Lightning Bolt\n56 Mountain\n");
        legal("modern", "4 Lightning Bolt\n76 Mountain\n");

        for (int side : new int[] { 14, 15 }) legal("modern", "4 Lightning Bolt\n56 Mountain\n\nSideboard\n4 Shock\n" + (side - 4) + " Mountain\n");
        broken("modern", "4 Lightning Bolt\n56 Mountain\n\nSideboard\n4 Shock\n12 Mountain\n", "sideboard", "at most 15", "has 16");
        legal("modern", "4 Lightning Bolt\n56 Mountain\n\n4 Shock\n11 Mountain\n");   // MTGO's blank line
        // a saved deck with Forge's own sections, sideboard included
        legal("modern", "[metadata]\nName=Red\n[Main]\n4 Lightning Bolt\n56 Mountain\n[Sideboard]\n4 Shock\n11 Mountain\n");
    }

    static void anyCards() throws Exception {
        String old = "4 Mental Misstep\n4 Black Lotus\n52 Island\n";
        LiveTests.check(issues("legacy", old).size() == 1, "Legacy objects to it");
        LiveTests.check(issues(null, old).isEmpty(), "any cards: nothing to say: " + issues(null, old));
        JsonObject blank = check("constructed", "", old), unknown = check("constructed", "extended", old);
        LiveTests.check(!blank.has("legalIn") && blank.get("legality").isJsonNull() && !unknown.has("legalIn"), "an empty or unknown format is any cards: " + blank.get("legality"));
        JsonObject plain = check("constructed", null, "5 Lightning Bolt\n55 Mountain\n");
        LiveTests.check(plain.get("legality").getAsString().contains("must not contain more than 4"), "Forge's own words stay without a format: " + plain.get("legality"));
        String cmd = "1 Krenko, Mob Boss *CMDR*\n99 Mountain\n";
        LiveTests.check(check("commander", "modern", cmd).equals(check("commander", null, cmd)), "a Commander check does not look at it");
    }
}
