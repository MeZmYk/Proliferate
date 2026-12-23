// mtg-ar bridge tests. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.BoardsQaTests.many;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import com.google.common.eventbus.Subscribe;

import forge.ai.SmartAi;
import forge.ai.SmartPlan;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.card.CardFactory;
import forge.game.event.GameEventTurnBegan;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.item.PaperCard;

/**
 * fb-0149, fb-0109: a combo deck's own cards that say "not for the AI" (engine/patches SmartPlan, switch "plan"). Every board is played
 * twice: by the AI without the switch, which must leave the card in its hand, and by the AI with it.
 *   aiPlanGroup     the group, by name: exactly these cards of all that carry the mark
 *   aiPlanSearch    Vampiric Tutor, Diabolic Intent, Merchant Scroll, Demonic Collusion: for the card that is missing, and when not
 *   aiPlanMana      Culling the Weak, Infernal Plunge, Channel the Suns: only for a spell of the same turn, and it is cast
 *   aiPlanIntoPlay  Through the Breach, Trash for Treasure, Phyrexian Delver, Proclamation of Rebirth
 *   aiPlanLeftOut   the cards the AI would misuse stay in its hand
 *   aiPlanTime      (named) prints the AI's time for its own turns, without and with the switch
 */
final class AiPlanTests {
    private AiPlanTests() {}

    static final String[][] TESTS = { { "aiPlanGroup", "always" }, { "aiPlanSearch", "always" }, { "aiPlanMana", "always" }, { "aiPlanIntoPlay", "always" },
        { "aiPlanLeftOut", "always" }, { "aiPlanTime", "named" } };

    static void run(String name) throws Exception {
        try {
            switch (name) {
                case "aiPlanGroup" -> group();
                case "aiPlanSearch" -> search();
                case "aiPlanMana" -> mana();
                case "aiPlanIntoPlay" -> intoPlay();
                case "aiPlanLeftOut" -> leftOut();
                case "aiPlanTime" -> time();
                default -> throw new IllegalArgumentException("no such test " + name);
            }
        } finally { SmartAi.test = null; }
    }

    /** Without the switch: every other piece stays on, so only this one makes the difference. */
    private static void plan(boolean on) { SmartAi.test = on ? null : (p, piece) -> !SmartAi.PLAN.equals(piece); }

    /** The new AI's game; the old AI must not have cast the card on the same board. */
    private static AiChoiceTests.Seat play(AiChoiceTests.Findings f, String card, int until, String... lines) throws Exception {
        plan(false);
        AiChoiceTests.Seat old = AiChoiceTests.board(2, until, null, lines);
        f.check(old.cast("Opponent", card).isEmpty(), "before: " + card + " stays in its hand");
        plan(true);
        return AiChoiceTests.board(2, until, null, lines);
    }

    private static void never(AiChoiceTests.Findings f, String card, String why, int until, String... lines) throws Exception {
        plan(true);
        List<String> cast = AiChoiceTests.board(2, until, null, lines).cast("Opponent", card);
        f.check(cast.isEmpty(), card + " is kept: " + why + " " + cast);
    }

    /** Whether the card is in the AI's hand or already cast: your own view doesn't show its hand. */
    private static boolean holds(AiChoiceTests.Seat s, String card) {
        for (Player p : s.game.getRegisteredPlayers()) if (p.getName().equals("Opponent"))
            return p.getCardsIn(forge.game.zone.ZoneType.Library).stream().noneMatch(c -> c.getName().equals(card));
        return false;
    }

    private static String lands(String name, int n, String... more) { return "p1battlefield=" + many(name, n) + (more.length == 0 ? "" : ";" + String.join(";", more)); }
    private static String library(String... last) { return "p1library=" + many("Wastes", 10) + ";" + String.join(";", last) + ";" + many("Wastes", 4); }

    private static void group() throws Exception {
        TreeSet<String> found = new TreeSet<>();
        int[] marked = { 0 };
        String[] failed = { "not asked" };
        AiChoiceTests.ask = g -> {
            try {
                Player ai = g.getPlayers().stream().filter(p -> p.getName().equals("Opponent")).findFirst().orElseThrow();
                for (PaperCard pc : forge.model.FModel.getMagicDb().getCommonCards().getUniqueCards()) {
                    if (!pc.getRules().getAiHints().getRemAIDecks()) continue;
                    marked[0]++;
                    Card c = CardFactory.getCard(pc, ai, g);
                    for (SpellAbility sa : c.getSpellAbilities()) if (SmartPlan.inGroup(sa)) found.add(c.getName());
                }
                failed[0] = null;
            } catch (RuntimeException e) { e.printStackTrace(); failed[0] = String.valueOf(e); }
        };
        try { AiChoiceTests.board(2, 1, null); } finally { AiChoiceTests.ask = null; }
        LiveTests.check(failed[0] == null, "the cards were read: " + failed[0]);
        System.out.println("  " + marked[0] + " marked cards, freed: " + found);
        TreeSet<String> want = new TreeSet<>(List.of("Vampiric Tutor", "Diabolic Intent", "Merchant Scroll", "Demonic Collusion", "Culling the Weak", "Infernal Plunge",
                "Channel the Suns", "Through the Breach", "Trash for Treasure", "Phyrexian Delver", "Proclamation of Rebirth"));
        LiveTests.check(found.equals(want), "exactly these are freed, not " + found);
    }

    private static void search() throws Exception {
        AiChoiceTests.Findings f = new AiChoiceTests.Findings();
        String vamp = "Vampiric Tutor", grave = "p1graveyard=Griselbrand", three = lands("Swamp", 3);
        AiChoiceTests.Seat a = play(f, vamp, 3, "p1hand=" + vamp, three, grave, library("Hill Giant", "Reanimate", "Colossal Dreadmaw"));
        f.check(a.cast("Opponent", vamp).stream().anyMatch(l -> l.contains("turn 1 END_OF_TURN")), vamp + " right before its own turn: " + a.cast("Opponent", vamp));
        f.check(a.has("CAST Opponent Reanimate") && a.on("Opponent", "Griselbrand") == 1, "it found Reanimate, and Griselbrand is in play on its first turn");
        AiChoiceTests.Seat b = play(f, vamp, 3, "p1hand=" + vamp + ";Reanimate", three, library("Entomb", "Griselbrand"));
        f.check(b.has("CAST Opponent Entomb") && b.on("Opponent", "Griselbrand") == 1, "with Reanimate in hand it finds Entomb, and Griselbrand is in play: " + b.log);
        never(f, vamp, "2 life of its last 9", 3, "p1life=9", "p1hand=" + vamp, three, grave, library("Reanimate"));
        never(f, vamp, "there are plays in its hand and nothing is missing", 2, "p1hand=" + vamp + ";Grizzly Bears;Hill Giant", "p1battlefield=Swamp;Forest;Mountain", library("Serra Angel"));
        never(f, vamp, "Necropotence skips the draw", 3, "p1hand=" + vamp, lands("Swamp", 3, "Necropotence"), grave, library("Reanimate"));
        never(f, vamp, "Aven Mindcensor: only the top four, which it can't know", 3, "p1hand=" + vamp, three, grave, "p0battlefield=Aven Mindcensor", library("Reanimate"));

        String intent = "Diabolic Intent";
        AiChoiceTests.Seat c = play(f, intent, 3, "p1hand=" + intent, lands("Swamp", 3, "Rograkh, Son of Rohgahh", "Serra Angel"), grave, library("Reanimate", "Hill Giant"));
        f.check(!c.cast("Opponent", intent).isEmpty() && c.on("Opponent", "Serra Angel") == 1 && c.on("Opponent", "Rograkh") == 0, intent + " gives up Rograkh, not Serra Angel: " + c.log);
        f.check(c.on("Opponent", "Griselbrand") == 1, "and Griselbrand is in play");
        never(f, intent, "only a Serra Angel to give up", 3, "p1hand=" + intent, lands("Swamp", 3, "Serra Angel"), grave, library("Reanimate"));
        never(f, intent, "only a Blood Artist to give up", 3, "p1hand=" + intent, lands("Swamp", 3, "Blood Artist"), grave, library("Reanimate"));

        String scroll = "Merchant Scroll";
        AiChoiceTests.Seat d = play(f, scroll, 3, "p1hand=" + scroll, lands("Island", 4), library("Counterspell", "Serra Angel"));
        f.check(!d.cast("Opponent", scroll).isEmpty() && holds(d, "Counterspell"), scroll + " with nothing else to do: " + d.log);
        never(f, scroll, "no blue instant in its deck", 3, "p1hand=" + scroll, lands("Island", 4), library("Serra Angel"));
        String five = "Demonic Collusion";
        AiChoiceTests.Seat e = play(f, five, 3, "p1hand=" + five + ";Darksteel Colossus;Darksteel Colossus", lands("Swamp", 6), grave, library("Reanimate"));
        f.check(!e.cast("Opponent", five).isEmpty() && e.on("Opponent", "Griselbrand") == 1, five + " for Reanimate: " + e.log);
        f.check(BoardsQaTests.count(e.seen, "Opponent", "graveyard", "Darksteel Colossus") == 0, "and it doesn't throw its hand away for the buyback");
        f.done();
    }

    private static void mana() throws Exception {
        AiChoiceTests.Findings f = new AiChoiceTests.Findings();
        String cull = "Culling the Weak", rog = "Rograkh, Son of Rohgahh";
        AiChoiceTests.Seat a = play(f, cull, 3, "p1hand=" + cull + ";Griselbrand", lands("Swamp", 5, rog));
        f.check(!a.cast("Opponent", cull).isEmpty() && a.on("Opponent", "Griselbrand") == 1, "five Swamps and Rograkh: " + cull + ", then Griselbrand the same turn: " + a.log);
        AiChoiceTests.Seat b = play(f, cull, 3, "p1hand=" + cull + ";Griselbrand;Typhoid Rats", lands("Swamp", 5, rog));
        f.check(b.on("Opponent", "Griselbrand") == 1, "with a cheap creature in hand as well the mana still goes to Griselbrand: " + b.log);
        never(f, cull, "nothing to cast with it", 3, "p1hand=" + cull, lands("Swamp", 5, rog));
        never(f, cull, "Griselbrand still can't be paid for", 3, "p1hand=" + cull + ";Griselbrand", lands("Swamp", 3, rog));
        never(f, cull, "it can pay for the Dreadmaw anyway", 3, "p1hand=" + cull + ";Colossal Dreadmaw", "p1battlefield=Swamp;" + many("Forest", 6) + ";" + rog);
        never(f, cull, "only a Serra Angel to give up", 3, "p1hand=" + cull + ";Griselbrand", lands("Swamp", 5, "Serra Angel"));
        AiChoiceTests.Seat c = play(f, "Infernal Plunge", 3, "p1hand=Infernal Plunge;Fire Elemental", lands("Mountain", 3, rog));
        f.check(!c.cast("Opponent", "Infernal Plunge").isEmpty() && c.on("Opponent", "Fire Elemental") == 1, "Infernal Plunge, then Fire Elemental: " + c.log);
        never(f, "Infernal Plunge", "a green creature can't be paid with red mana", 3, "p1hand=Infernal Plunge;Colossal Dreadmaw", lands("Mountain", 4, rog));
        AiChoiceTests.Seat d = play(f, "Channel the Suns", 3, "p1hand=Channel the Suns;Niv-Mizzet Reborn", lands("Forest", 4));
        f.check(!d.cast("Opponent", "Channel the Suns").isEmpty() && d.on("Opponent", "Niv-Mizzet Reborn") == 1, "Channel the Suns, then the five-coloured Niv-Mizzet: " + d.log);
        never(f, "Channel the Suns", "nothing to cast with it", 3, "p1hand=Channel the Suns", lands("Forest", 6));
        f.done();
    }

    private static void intoPlay() throws Exception {
        AiChoiceTests.Findings f = new AiChoiceTests.Findings();
        String breach = "Through the Breach";
        AiChoiceTests.Seat a = play(f, breach, 3, "p1hand=" + breach + ";Griselbrand", lands("Mountain", 5), "p0battlefield=Forest;Grizzly Bears");
        f.check(!a.cast("Opponent", breach).isEmpty() && a.has("ATTACK Opponent -> You: [Griselbrand"), breach + " in its own turn: Griselbrand attacks: " + a.log);
        never(f, breach, "only a Grizzly Bears to put into play", 3, "p1hand=" + breach + ";Grizzly Bears", lands("Mountain", 5));
        never(f, breach, "a Serra Angel would block Griselbrand", 3, "p1hand=" + breach + ";Griselbrand", lands("Mountain", 5), "p0battlefield=Forest;Serra Angel");
        String trash = "Trash for Treasure";
        AiChoiceTests.Seat b = play(f, trash, 3, "p1hand=" + trash, lands("Mountain", 3, "Ornithopter"), "p1graveyard=Wurmcoil Engine");
        f.check(b.on("Opponent", "Wurmcoil Engine") == 1, trash + ": Ornithopter for Wurmcoil Engine: " + b.log);
        never(f, trash, "Sol Ring is worth keeping", 3, "p1hand=" + trash, lands("Mountain", 3, "Sol Ring"), "p1graveyard=Wurmcoil Engine");
        never(f, trash, "nothing big in the graveyard", 3, "p1hand=" + trash, lands("Mountain", 3, "Ornithopter"), "p1graveyard=Mind Stone");
        String delver = "Phyrexian Delver";
        AiChoiceTests.Seat c = play(f, delver, 3, "p1hand=" + delver, lands("Swamp", 5), "p1graveyard=Colossal Dreadmaw");
        f.check(c.on("Opponent", "Colossal Dreadmaw") == 1, delver + " brings back the Dreadmaw: " + c.log);
        never(f, delver, "eight of its 12 life for Griselbrand", 3, "p1life=12", "p1hand=" + delver, lands("Swamp", 5), "p1graveyard=Griselbrand");
        String rebirth = "Proclamation of Rebirth";
        AiChoiceTests.Seat d = play(f, rebirth, 3, "p1hand=" + rebirth, lands("Plains", 3), "p1graveyard=Llanowar Elves;Typhoid Rats;Savannah Lions");
        f.check(d.on("Opponent", "Typhoid Rats") == 1 && d.on("Opponent", "Savannah Lions") == 1, rebirth + " brings back three: " + d.log);
        never(f, rebirth, "nothing in its graveyard costs one", 3, "p1hand=" + rebirth, lands("Plains", 3), "p1graveyard=Colossal Dreadmaw");
        f.done();
    }

    private static void leftOut() throws Exception {
        AiChoiceTests.Findings f = new AiChoiceTests.Findings();
        String wide = "p1battlefield=" + many("Swamp", 4) + ";" + many("Island", 3) + ";" + many("Forest", 2), grave = "p1graveyard=Griselbrand", deck = library("Reanimate", "Colossal Dreadmaw", "Counterspell");
        Map<String, String> out = new java.util.LinkedHashMap<>();
        out.put("Summoner's Pact", "it could lose the game at its next upkeep");
        out.put("Flash", "the creature would be gone at once");
        out.put("Doomsday", "half its life and its library");
        out.put("Insidious Dreams", "it would discard its hand");
        out.put("Scheming Symmetry", "a rival searches too");
        out.put("Ad Nauseam", "life without end");
        out.put("Lion's Eye Diamond", "it would discard its hand");
        out.put("Weird Harvest", "everybody searches");
        for (var o : out.entrySet()) never(f, o.getKey(), o.getValue(), 3, "p1hand=" + o.getKey() + ";Darksteel Colossus", wide, grave, deck);
        f.done();
    }

    /** What the AI's own turns take, from one turn's beginning to the next one's. */
    static final class Clock {
        final List<Long> own = new ArrayList<>();
        private long start;
        private boolean ai;
        @Subscribe public void turn(GameEventTurnBegan e) {
            long now = System.nanoTime();
            if (ai) own.add((now - start) / 1_000_000);
            ai = e.turnOwner() != null && "Opponent".equals(e.turnOwner().getName());
            start = now;
        }
    }

    private static void time() throws Exception {
        String[] board = { "p1life=40", "p1hand=Vampiric Tutor;Diabolic Intent;Culling the Weak;Merchant Scroll;Griselbrand;Through the Breach;Phyrexian Delver",
            "p1battlefield=" + many("Swamp", 3) + ";Island;Mountain;Rograkh, Son of Rohgahh;Hill Giant", "p1graveyard=Colossal Dreadmaw",
            "p1library=" + many("Swamp;Island;Mountain;Reanimate;Entomb;Dark Ritual;Counterspell;Hill Giant", 8), "p0battlefield=" + many("Forest", 5) + ";" + many("Hill Giant", 5) + ";Serra Angel" };
        List<List<Long>> all = List.of(new ArrayList<>(), new ArrayList<>());
        for (int round = 0; round < 9; round++) for (int side = 0; side < 2; side++) {
            plan(side == 1);
            Clock clock = new Clock();
            AiChoiceTests.ask = (Game g) -> g.subscribeToEvents(clock);
            try { AiChoiceTests.board(2, 9, null, board); } finally { AiChoiceTests.ask = null; }
            if (round > 0) all.get(side).addAll(clock.own); // the first round only warms up
        }
        for (int side = 0; side < 2; side++) {
            List<Long> t = new ArrayList<>(all.get(side));
            java.util.Collections.sort(t);
            System.out.println("  TIME " + (side == 0 ? "without" : "with   ") + " the switch: " + t.size() + " turns of the AI, middle " + t.get(t.size() / 2) + " ms, mean "
                    + Math.round(t.stream().mapToLong(x -> x).average().orElse(0)) + " ms, slowest " + t.get(t.size() - 1) + " ms");
        }
    }
}
