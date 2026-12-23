// mtg-ar bridge tests. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.BoardsQaTests.is;
import static mtgar.bridge.BoardsQaTests.opt;
import static mtgar.bridge.BoardsQaTests.pick;
import static mtgar.bridge.BoardsQaTests.scenarioFile;
import static mtgar.bridge.LiveTests.check;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonObject;

/** fb-0137: "I had to click no for 300 prompts": one answer for all identical triggers on the stack (SameAnswer.java). */
final class SameAnswerTests {
    private SameAnswerTests() {}

    /** You cast Prosperity (X = 6) with a card out that asks once for every card the opponent draws; answer the first question for all. */
    private static final class Seat {
        final List<JsonObject> asked = new ArrayList<>();
        final BoardsQaTests.Bot bot;
        private boolean cast;
        boolean tapFirst;   // a land is tapped for the first payment before it is answered
        int library, hand;

        Seat(String card, String answer, boolean stopAfterFirst) {
            bot = new BoardsQaTests.Bot(d -> {
                if (BoardsQaTests.turn(d) >= 2) return BoardsQaTests.concede();
                JsonObject me = BoardsQaTests.player(d.getAsJsonObject("state"), "You");
                library = me.get("librarySize").getAsInt();
                if (!cast && is(d, "priority") && opt(d, "Cast Prosperity") >= 0) { cast = true; return pick(d, opt(d, "Cast Prosperity")); }
                if (is(d, "number") || d.has("numeric")) return BoardsQaTests.number(d, 6);
                if (tapFirst && asked.isEmpty() && card.equals(BoardsQaTests.sourceName(d)) && opt(d, "Island") >= 0) { tapFirst = false; return pick(d, opt(d, "Island")); }
                if (card.equals(BoardsQaTests.sourceName(d)) && opt(d, answer) >= 0) {
                    asked.add(d);
                    JsonObject r = pick(d, opt(d, answer));
                    if (d.has("sameOffer") && asked.size() == 1) r.addProperty("same", true);
                    if (stopAfterFirst && asked.size() == 1) {
                        JsonObject s = new JsonObject();
                        s.addProperty("loopStop", true);
                        r.add("smartStops", s);
                    }
                    return r;
                }
                return null;
            });
        }

        void play(String file, int libraryCards) throws Exception {
            List<String> sc = new ArrayList<>(scenarioFile(file));
            if (libraryCards > 0) {
                sc.removeIf(l -> l.startsWith("p0library="));
                sc.add("p0library=" + String.join(";", java.util.Collections.nCopies(libraryCards, "Island")));
            }
            if (sc.stream().anyMatch(l -> l.startsWith("p2life"))) BoardsQaTests.play(sc, 90, new BoardsQaTests.S("You", bot), new BoardsQaTests.S("Rival", null), new BoardsQaTests.S("Third", null));
            else BoardsQaTests.play(sc, 90, new BoardsQaTests.S("You", bot), new BoardsQaTests.S("Rival", null));
            System.out.println("  asked " + asked.size() + ", library " + library + (asked.isEmpty() ? "" : ", offer " + asked.get(0).get("sameOffer") + ", prompt " + asked.get(0).get("prompt")));
            check(cast, "Prosperity was cast");
            check(bot.stats.errors == 0, "no protocol errors: " + bot.kept);
        }

        JsonObject offer() {
            check(!asked.isEmpty() && asked.get(0).has("sameOffer"), "the first of six identical triggers offers one answer for all");
            JsonObject o = asked.get(0).getAsJsonObject("sameOffer");
            check(o.get("count").getAsInt() == 6, "all six are counted: " + o);
            return o;
        }
    }

    /** Mind's Eye: "you may pay {1}" six times: one "Don't pay", and paying is never offered for all. */
    static void sameNoToAll() throws Exception {
        Seat s = new Seat("Mind's Eye", "Don't pay", false);
        s.play("same-minds-eye.state", 0);
        check(s.offer().getAsJsonArray("options").size() == 1, "only Don't pay goes for all: " + s.offer());
        check(s.asked.size() == 1, "asked once, not " + s.asked.size() + " times");
        check(s.library == 14, "nothing was drawn or paid but Prosperity's six: " + s.library);
        check(s.bot.told("\"done\":6"), "the table was told that all six are done");
    }

    /** Consecrated Sphinx: "you may draw two cards" six times: one Yes. */
    static void sameYesToAll() throws Exception {
        Seat s = new Seat("Consecrated Sphinx", "Yes", false);
        s.play("same-sphinx.state", 60);
        check(s.offer().getAsJsonArray("options").size() == 2, "Yes and No both go for all: " + s.offer());
        check(s.asked.size() == 1, "asked once, not " + s.asked.size() + " times");
        check(s.library == 60 - 6 - 12, "six times two cards were drawn: " + s.library);
    }

    /** Stop hands the next question back. */
    static void sameStop() throws Exception {
        Seat s = new Seat("Consecrated Sphinx", "No", true);
        s.play("same-sphinx.state", 60);
        s.offer();
        check(s.asked.size() == 5 || s.asked.size() == 6, "after Stop each one is asked again: " + s.asked.size());
        check(s.asked.get(1).getAsJsonObject("sameOffer").get("count").getAsInt() <= 5, "and the offer counts what is left");
    }

    /** An opponent's Smothering Tithe while two players draw six cards each: only your six are yours to answer. */
    static void sameOwnTax() throws Exception {
        Seat s = new Seat("Smothering Tithe", "Don't pay", false);
        s.play("same-tithe.state", 0);
        s.offer();
        check(s.asked.size() == 1, "asked once, not " + s.asked.size() + " times");
        check(s.bot.told("\"done\":6"), "the table was told that all six are done");
    }

    /**
     * The same tax, drawn in the other order: the third player's six triggers still wait below yours, and a land was tapped for
     * the first one before "Don't pay". Only your six are counted, and none of them is asked again.
     */
    static void sameOwnTaxBelow() throws Exception {
        Seat s = new Seat("Smothering Tithe", "Don't pay", false);
        s.tapFirst = true;
        s.play("same-tithe-below.state", 0);
        check(!s.tapFirst, "a land was tapped for the first payment");
        s.offer();
        check(s.asked.size() == 1, "asked once, not " + s.asked.size() + " times");
        check(s.bot.told("\"done\":6"), "the table was told that all six are done");
    }

    /** A Yes for all never draws the last cards: with 11 left after Prosperity it stops and asks. */
    static void sameFewCards() throws Exception {
        Seat s = new Seat("Consecrated Sphinx", "Yes", false);
        s.play("same-sphinx.state", 6 + 7);
        s.offer();
        check(s.asked.size() > 1, "the player is asked again before the library runs out");
        check(s.bot.told("before your library runs out"), "and told why");
    }
}
