// mtg-ar bridge tests. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.BoardsQaTests.Bot;
import static mtgar.bridge.BoardsQaTests.concede;
import static mtgar.bridge.BoardsQaTests.is;
import static mtgar.bridge.BoardsQaTests.opt;
import static mtgar.bridge.BoardsQaTests.pick;
import static mtgar.bridge.BoardsQaTests.player;
import static mtgar.bridge.BoardsQaTests.stackEmpty;
import static mtgar.bridge.LiveTests.check;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;

/**
 * Players' reports about pictures and plain words (the page's part is in web/cardpics.check.mjs). Registered in LiveTests.
 *   nestTokenPrinting   fb-0123: a Tarmogoyf token (Tarmogoyf Nest) names the real card's printing, so the page can find its picture
 *   randomDecksPaper    fb-0099: random Standard Brawl and Oathbreaker decks have no Alchemy ("A-") versions
 */
final class CardPictureTests {
    private CardPictureTests() {}

    private static String str(JsonObject d, String k) { return ScriptPolicy.str(d, k); }

    static void nestTokenPrinting() throws Exception {
        boolean[] used = { false };
        JsonObject[] token = { null };
        Bot you = new Bot(d -> {
            if (!is(d, "priority") || !stackEmpty(d)) return null;
            for (JsonElement e : player(d.getAsJsonObject("state"), "You").getAsJsonArray("battlefield")) if (str(e.getAsJsonObject(), "name").equals("Tarmogoyf")) token[0] = e.getAsJsonObject();
            if (token[0] != null) return concede();
            if (used[0]) return null;
            used[0] = true;
            for (JsonElement e : d.getAsJsonArray("options")) if (str(e.getAsJsonObject(), "label").contains("Tarmogoyf token")) return pick(d, e.getAsJsonObject().get("id").getAsInt());
            System.out.println("  options: " + d.get("options"));
            return null;
        });
        BoardsQaTests.play(BigNumberTests.board("p0life=20", "p0battlefield=Forest|Id:801;Tarmogoyf Nest|AttachedTo:801;Forest;Forest;Forest", "p1life=20", "p1battlefield="), 60,
                new BoardsQaTests.S("You", you), new BoardsQaTests.S("Opponent", null));
        System.out.println("  token: " + token[0]);
        check(token[0] != null && token[0].has("token"), "a Tarmogoyf token was made");
        check(str(token[0], "name").equals("Tarmogoyf"), "and it is called what the card is called");
        check(token[0].has("set") && !token[0].has("tokenSet"), "it names the real card's printing, not a token's");
    }

    static void randomDecksPaper() {
        String list = String.valueOf(DeckImport.parse("list", "1 Moon-Circuit Hacker\n1 Thousand-Faced Shadow (NEO)\n1 A-Satoru Umezawa\n57 Island", false).deck().getMain().toFlatList());
        System.out.println("  a list with two paper names and one A- name: " + list);
        check(!list.contains("A-Moon") && !list.contains("A-Thousand"), "a list gets the version it names: paper");
        List<String> alchemy = new ArrayList<>();
        for (String format : new String[] { "brawl", "oathbreaker", "brawl100" }) {
            Formats.Spec spec = new Formats.Spec(format, "", 0, "random", "random");
            alchemy.clear();
            for (int i = 0; i < 8; i++) for (forge.item.PaperCard pc : Formats.randomDeck(spec, "T").getAllCardsInASinglePool().toFlatList()) if (pc.getName().startsWith("A-")) alchemy.add(pc.getName());
            System.out.println("  " + format + ": 8 random decks, Alchemy versions: " + alchemy);
            if (!format.equals("brawl100")) check(alchemy.isEmpty(), format + ": paper cards only");
        }
    }
}
