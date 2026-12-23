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
 *   orderSaysTargets    fb-0097: the order question marks the triggers that ask for a target, and the last to resolve asks first
 *   lastAsksFirst       fb-0097: of two triggers with targets, the one that resolves last is asked first
 *   duplicateQuestion   fb-0180: Flesh Duplicate's copy question mentions "sacrifice" only in vanishing's reminder text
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

    static void orderSaysTargets() throws Exception {
        boolean[] cast = { false };
        JsonObject[] order = { null };
        List<String> asked = new ArrayList<>();
        Bot you = new Bot(d -> {
            if (d.has("ordered")) { order[0] = d; return null; }
            if (order[0] != null && is(d, "target")) asked.add(str(d.getAsJsonObject("source"), "name") + ": " + str(d, "prompt").replace("\n", " / "));
            if (!is(d, "priority") || !stackEmpty(d)) return null;
            if (!cast[0]) { cast[0] = true; return pick(d, opt(d, "Cast Felidar Guardian")); }
            return concede();
        });
        BoardsQaTests.play(BigNumberTests.board("p0life=20", "p0hand=Felidar Guardian", "p0battlefield=Panharmonicon;Soul Warden;Wall of Omens;Impact Tremors;" + BoardsQaTests.many("Plains", 5), "p1life=20", "p1battlefield="), 60,
                new BoardsQaTests.S("You", you), new BoardsQaTests.S("Opponent", null));
        check(order[0] != null, "the order question came");
        System.out.println("  order: " + order[0].get("options") + "\n  asked: " + asked);
        int marked = 0;
        for (JsonElement e : order[0].getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            boolean guardian = o.has("card") && str(o.getAsJsonObject("card"), "name").equals("Felidar Guardian");
            check(o.has("asksTarget") == guardian, "only Felidar Guardian's triggers ask for a target: " + str(o, "label"));
            if (guardian) marked++;
        }
        check(marked == 2 && asked.size() == 2, "both of its triggers ask, after the order: " + marked + " marked, " + asked.size() + " asked");
    }

    /** Which trigger's target is asked first: two different ones, put in a known order. */
    static void lastAsksFirst() throws Exception {
        boolean[] cast = { false };
        String[] first = { null };
        List<String> asked = new ArrayList<>();
        Bot you = new Bot(d -> {
            if (d.has("ordered")) { first[0] = "Banisher Priest"; return BoardsQaTests.orderFirst(d, first[0]); }
            if (first[0] != null && is(d, "target")) asked.add(str(d.getAsJsonObject("source"), "name"));
            if (!is(d, "priority") || !stackEmpty(d)) return null;
            if (!cast[0]) { cast[0] = true; return pick(d, opt(d, "Cast Living Death")); }
            return concede();
        });
        BoardsQaTests.play(BigNumberTests.board("p0life=20", "p0hand=Living Death", "p0graveyard=Banisher Priest;Flametongue Kavu", "p0battlefield=" + BoardsQaTests.many("Swamp", 5), "p1life=20", "p1battlefield=",
                "p1graveyard=Grizzly Bears;Hill Giant"), 60, new BoardsQaTests.S("You", you), new BoardsQaTests.S("Opponent", null));
        System.out.println("  resolves first: " + first[0] + ", targets asked: " + asked);
        check(first[0] != null, "the order question came");
        check(asked.equals(List.of("Flametongue Kavu", "Banisher Priest")), "the one that resolves last asks for its target first: " + asked);
    }

    static void duplicateQuestion() throws Exception {
        boolean[] cast = { false };
        List<String> asked = new ArrayList<>();
        Bot you = new Bot(d -> {
            if (cast[0] && !is(d, "priority") && !is(d, "payMana")) {
                asked.add(str(d, "kind") + " | " + str(d, "prompt").replace("\n", " / ") + " | source " + (d.has("source") ? str(d.getAsJsonObject("source"), "name") : "-"));
                if (is(d, "confirm")) return pick(d, opt(d, "Yes") >= 0 ? opt(d, "Yes") : 0);
                if (opt(d, "Hill Giant") >= 0) return pick(d, opt(d, "Hill Giant"));
            }
            if (!is(d, "priority") || !stackEmpty(d)) return null;
            if (!cast[0]) { cast[0] = true; return pick(d, opt(d, "Cast Flesh Duplicate")); }
            for (JsonElement e : player(d.getAsJsonObject("state"), "You").getAsJsonArray("battlefield")) if (str(e.getAsJsonObject(), "name").equals("Hill Giant")) asked.add("card " + e);
            return concede();
        });
        BoardsQaTests.play(BigNumberTests.board("p0life=20", "p0hand=Flesh Duplicate", "p0battlefield=Island;Island", "p1life=20", "p1battlefield=Hill Giant"), 60,
                new BoardsQaTests.S("You", you), new BoardsQaTests.S("Opponent", null));
        for (String a : asked) System.out.println("  " + a);
        check(asked.stream().anyMatch(a -> a.contains("Hill Giant") && a.startsWith("card ")), "it became a Hill Giant");
        check(asked.stream().filter(a -> !a.startsWith("card ")).noneMatch(a -> a.replaceAll("\\([^()]*\\)", "").toLowerCase().contains("sacrific")), "nothing is sacrificed: the word is only in the reminder text");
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
