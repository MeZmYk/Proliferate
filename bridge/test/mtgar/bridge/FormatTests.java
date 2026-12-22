// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import forge.deck.Deck;
import forge.deck.io.DeckSerializer;
import forge.game.GameType;

/**
 * R10 formats (Formats.java), run from LiveTests: "formatDecks", "formatBrawl", "formatOathbreaker", "formatPlanechase",
 * "formatArchenemy", "formatTeam". Real Forge games with a few turns each: deck checks and Forge's deck generators,
 * Brawl life (25 in 1v1, 30 multiplayer), Oathbreaker's command zone (Oathbreaker + Signature spell), Planechase (a plane
 * in play, the planar die rolled by a bridge seat and by the AI), Archenemy (40 life, schemes set in motion), and Team
 * battle (Two-Headed Giant: shared life, the ally on our team, our side attacking).
 */
final class FormatTests {
    private FormatTests() {}

    static Formats.Spec spec(String format, String variant, int archenemySeat) {
        return new Formats.Spec(format, variant, archenemySeat, "random", "random");
    }

    static Deck precon(String name) {
        Deck d = DeckSerializer.fromFile(LiveGame.precon(name));
        d.setName(name);
        return d;
    }

    /** Deck checks and generated decks: Standard Brawl (60), Brawl (100), Oathbreaker; the catalog of planar/scheme decks. */
    static void decks() throws Exception {
        Formats.Spec brawl = spec("brawl", "", 0), brawl100 = spec("brawl100", "", 0), oath = spec("oathbreaker", "", 0);
        Deck sb = Formats.randomDeck(brawl, "T");
        LiveTests.check(sb.getMain().countAll() + sb.getCommanders().size() == 60, "Standard Brawl deck has 60 cards: " + sb.getMain().countAll());
        LiveTests.check(Formats.legality("brawl", sb) == null, "generated Standard Brawl deck is legal: " + Formats.legality("brawl", sb));
        Deck b100 = Formats.randomDeck(brawl100, "T");
        LiveTests.check(b100.getMain().countAll() + b100.getCommanders().size() == 100, "Brawl deck has 100 cards");
        LiveTests.check(Formats.legality("brawl100", b100) == null, "Brawl (100) deck legal (Forge DeckFormat.Brawl)");
        LiveTests.check(Formats.legality("brawl", b100) != null, "a 100-card deck is not Standard Brawl: " + Formats.legality("brawl", b100));
        Deck ob = Formats.randomDeck(oath, "T");
        LiveTests.check(ob.getOathbreaker() != null && ob.getSignatureSpell() != null, "Oathbreaker deck has an Oathbreaker and a Signature Spell: " + ob.getCommanders());
        LiveTests.check(Formats.legality("oathbreaker", ob) == null, "Oathbreaker deck legal (Forge DeckFormat.Oathbreaker)");
        // a Commander precon is not a Brawl or Oathbreaker deck
        Deck mm = precon("Mutant Menace");
        LiveTests.check(Formats.legality("brawl", mm) != null && Formats.legality("oathbreaker", mm) != null,
                "a Commander precon is neither Standard Brawl nor Oathbreaker: " + Formats.legality("brawl", mm) + " / " + Formats.legality("oathbreaker", mm));
        // pasted lists through the Lab's check: a duplicate in Standard Brawl, Sol Ring banned in Oathbreaker
        StringBuilder text = new StringBuilder("Commander\n1 " + sb.getCommanders().get(0).getName() + "\nDeck\n");
        for (var e : sb.getMain()) text.append(e.getValue()).append(' ').append(e.getKey().getName()).append('\n');
        JsonObject req = new JsonObject();
        req.addProperty("text", text.toString());
        req.addProperty("format", "brawl");
        JsonObject ok = TesterServer.check(req);
        LiveTests.check(ok.get("legality").isJsonNull() && ok.get("formatLegal").getAsBoolean() && ok.get("formatNote").getAsString().startsWith("Legal"),
                "Lab check: the Standard Brawl list is legal: " + ok.get("legality") + " / " + ok.get("formatNote"));
        String nonBasic = null;
        for (var e : sb.getMain()) if (!e.getKey().getRules().getType().isBasicLand()) { nonBasic = e.getKey().getName(); break; }
        req.addProperty("text", text + "1 " + nonBasic + "\n");
        JsonObject dup = TesterServer.check(req);
        LiveTests.check(!dup.get("legality").isJsonNull() && dup.get("formatNote").getAsString().startsWith("Not legal"), "Lab check: 61 cards / a second copy is not legal: " + dup.get("legality"));
        // Oathbreaker's own banned list (Forge's res/formats/Casual/Oathbreaker.txt): Sol Ring is banned
        StringBuilder ot = new StringBuilder("Commander\n");
        for (var pc : ob.getCommanders()) ot.append("1 ").append(pc.getName()).append('\n');
        ot.append("Deck\n1 Sol Ring\n");
        int skipped = 0;
        for (var e : ob.getMain()) for (int i = 0; i < e.getValue(); i++) {
            if (skipped == 0 && !e.getKey().getRules().getType().isBasicLand()) { skipped++; continue; }   // keep 58
            ot.append("1 ").append(e.getKey().getName()).append('\n');
        }
        JsonObject oreq = new JsonObject();
        oreq.addProperty("text", ot.toString());
        oreq.addProperty("format", "oathbreaker");
        JsonObject sol = TesterServer.check(oreq);
        LiveTests.check(!sol.get("legality").isJsonNull() && sol.get("legality").getAsString().contains("Sol Ring"), "Sol Ring is banned in Oathbreaker: " + sol.get("legality"));
        JsonObject cat = Formats.catalog();
        LiveTests.check(cat.getAsJsonArray("formats").size() == 5 && cat.getAsJsonArray("variants").size() == 4, "catalog: 5 formats, 4 variants");
        LiveTests.check(cat.getAsJsonArray("planarDecks").size() >= 3 && cat.getAsJsonArray("schemeDecks").size() >= 3,
                "catalog: Forge's planar and scheme decks: " + cat.getAsJsonArray("planarDecks").size() + " / " + cat.getAsJsonArray("schemeDecks").size());
        LiveTests.check(spec("brawl", "team", 0).problem(4) != null && spec("commander", "team", 0).problem(3) != null
                && spec("commander", "team", 0).problem(4) == null, "Team battle needs 4 players and Commander/Constructed decks");
    }

    /** An all-AI game in a format, capped at maxTurns: the result plus the starting life Forge used. */
    static JsonObject aiGame(Formats.Spec spec, List<Deck> decks, long seed, int maxTurns) throws Exception {
        List<LiveGame.Seat> seats = new ArrayList<>();
        for (int i = 0; i < decks.size(); i++) seats.add(LiveGame.Seat.ai("AI " + (i + 1), decks.get(i)));
        return LiveGame.play(".", seats, seed, null, spec.baseType(), maxTurns, 240, Shortcuts.Options.OFF, AiStyles.Setup.NONE, spec);
    }

    static void brawl() throws Exception {
        Formats.Spec sb = spec("brawl", "", 0);
        JsonObject duel = aiGame(sb, List.of(Formats.randomDeck(sb, "A"), Formats.randomDeck(sb, "B")), 11, 6);
        System.out.println("  standard brawl 1v1: " + summary(duel));
        LiveTests.check(duel.get("startingLife").getAsInt() == 25, "Brawl 1v1 starts at 25 life: " + duel.get("startingLife"));
        LiveTests.check(duel.get("turns").getAsInt() >= 4, "several turns played: " + duel.get("turns"));
        LiveTests.check("brawl".equals(duel.get("format").getAsString()) && duel.get("formatLabel").getAsString().equals("Standard Brawl"), "result names the format");
        Formats.Spec b100 = spec("brawl100", "", 0);
        List<Deck> four = new ArrayList<>();
        for (int i = 0; i < 4; i++) four.add(Formats.randomDeck(b100, "P" + i));
        JsonObject pod = aiGame(b100, four, 12, 4);
        System.out.println("  brawl 100 pod: " + summary(pod));
        LiveTests.check(pod.get("startingLife").getAsInt() == 30, "multiplayer Brawl starts at 30 life: " + pod.get("startingLife"));
    }

    /** A bridge seat plays Oathbreaker against the AI: both commanders in the command zone with their roles, 20 life. */
    static void oathbreaker() throws Exception {
        Formats.Spec ob = spec("oathbreaker", "", 0);
        Deck mine = Formats.randomDeck(ob, "You");
        GreedyPolicy you = new GreedyPolicy("You");
        List<LiveGame.Seat> seats = List.of(new LiveGame.Seat("You", mine.getName(), LiveTests.connect(you), mine),
                LiveGame.Seat.ai("Rival", Formats.randomDeck(ob, "Rival")));
        JsonObject r = LiveGame.play(".", seats, 21, null, ob.baseType(), 6, 240, Shortcuts.Options.OFF, AiStyles.Setup.NONE, ob);
        Thread.sleep(300);
        LiveTests.save(you, "seat1");
        System.out.println("  oathbreaker: " + summary(r));
        LiveTests.check(r.get("startingLife").getAsInt() == 20, "Oathbreaker starts at 20 life");
        JsonObject state = lastState(you);
        JsonObject me = player(state, "You");
        JsonArray cmd = me.getAsJsonArray("commanders");
        boolean oathRole = false, sigRole = false;
        for (JsonElement e : cmd) {
            String role = ScriptPolicy.str(e.getAsJsonObject(), "role");
            oathRole |= role.equals("Oathbreaker");
            sigRole |= role.equals("Signature spell") && e.getAsJsonObject().has("roleNote");
        }
        LiveTests.check(cmd.size() == 2 && oathRole && sigRole, "command zone: the Oathbreaker and the Signature spell with its rule: " + cmd);
        LiveTests.check(state.getAsJsonObject("variant").get("format").getAsString().equals("oathbreaker"), "variant block says oathbreaker");
    }

    /**
     * Planechase (Commander decks): a plane is in play from the start; the bridge seat rolls the planar die on its turns
     * (free first roll, then {1}), the AI rolls too; planar die results and planeswalks come as events and log lines.
     */
    static void planechase() throws Exception {
        Formats.Spec pc = spec("commander", "planechase", 0);
        RollerPolicy you = new RollerPolicy("You");
        List<LiveGame.Seat> seats = List.of(new LiveGame.Seat("You", "Mutant Menace", LiveTests.connect(you), precon("Mutant Menace")),
                LiveGame.Seat.ai("Alice", precon("The Fantastic Four")));
        JsonObject r = LiveGame.play(".", seats, 31, null, pc.baseType(), 10, 300, Shortcuts.Options.OFF, AiStyles.Setup.NONE, pc);
        Thread.sleep(300);
        LiveTests.save(you, "seat1");
        System.out.println("  planechase: " + summary(r) + ", rolls by us: " + you.rolls);
        LiveTests.check(LiveTests.has(you, m -> m.has("state") && m.getAsJsonObject("state").has("variant")
                && m.getAsJsonObject("state").getAsJsonObject("variant").getAsJsonArray("planes").size() >= 1), "a plane is shown in the variant block");
        LiveTests.check(you.rolls >= 1, "we rolled the planar die: " + you.rolls);
        LiveTests.check(LiveTests.has(you, m -> "PlanarDie".equals(ScriptPolicy.str(m, "event"))), "PlanarDie event sent");
        LiveTests.check(LiveTests.has(you, m -> m.has("log") && m.get("log").toString().contains("the planar die:")), "planar die in the log");
        // R15 boards-a: "paidSecondRoll || rolls < 2" failed when the seat was mana-screwed (one filter land: a free roll each
        // turn, the {1} roll never affordable). The rule itself: after n rolls this turn, the next roll is priced {n}.
        System.out.println("  second roll priced {1} seen: " + you.diePriceSeen + ", paid: " + you.paidSecondRoll + ", wrong prices: " + you.wrongDiePrice);
        LiveTests.check(you.wrongDiePrice == 0, "after n rolls this turn the next roll costs {n} (dieCost): " + you.wrongDiePrice + " wrong");
        // planeswalk: by a die roll or by a plane's own trigger; with 10 turns and a few rolls it almost always happens,
        // but the die is random, so only report it
        boolean walked = LiveTests.has(you, m -> "Planeswalk".equals(ScriptPolicy.str(m, "event")));
        boolean chaos = LiveTests.has(you, m -> "PlanarDie".equals(ScriptPolicy.str(m, "event")) && "Chaos".equals(ScriptPolicy.str(m, "result")));
        System.out.println("  planeswalk seen: " + walked + ", chaos seen: " + chaos);
        LiveTests.check(r.get("formatLabel").getAsString().equals("Commander · Planechase"), "result label: " + r.get("formatLabel"));
        LiveTests.check(you.planesSeen.size() >= 1, "planes seen: " + you.planesSeen);
        LiveTests.check(r.getAsJsonObject("planarRolls").get("You").getAsInt() == you.rolls, "result counts our rolls: " + r.get("planarRolls"));
        // the AI rolls by Forge's own AI (RollPlanarDiceAi: each plane's AI hints and the AI profile); 4 AIs, 12 turns
        // (Formats.planarAi: Forge's AI can't see the die effect at this commit, so the bridge asks RollPlanarDiceAi itself)
        // R15 boards-a: Forge's code for Planechase Anthology is PCA ("set:OPCA" silently fell back to the random generator)
        Formats.Spec opca = new Formats.Spec("constructed", "planechase", 0, "set:PCA", "random");
        List<LiveGame.Seat> ais = List.of(new LiveGame.Seat("A", "mono-green.dck", null), new LiveGame.Seat("B", "mono-red.dck", null));
        JsonObject ai = LiveGame.play(LiveTests.decksDir(), ais, 1, null, opca.baseType(), 16, 240, Shortcuts.Options.OFF, AiStyles.Setup.NONE, opca);
        System.out.println("  AI planechase: " + summary(ai) + ", AI rolls " + ai.get("planarRolls"));
        LiveTests.check(ai.getAsJsonObject("planarRolls").size() > 0, "the AI rolled the planar die (Forge's RollPlanarDiceAi): " + ai.get("planarRolls"));
    }

    /** Archenemy: the AI Archenemy (40 life, 60 with Commander decks per Forge) sets schemes in motion; we see them. */
    static void archenemy() throws Exception {
        Formats.Spec ae = spec("constructed", "archenemy", 1);
        ScriptPolicy you = new GreedyPolicy("You");
        List<LiveGame.Seat> seats = List.of(new LiveGame.Seat("You", "mono-green.dck", LiveTests.connect(you)),
                new LiveGame.Seat("Boss", "mono-red.dck", null), new LiveGame.Seat("Bob", "mono-green.dck", null));
        JsonObject r = LiveGame.play(LiveTests.decksDir(), seats, 41, null, ae.baseType(), 6, 300, Shortcuts.Options.OFF, AiStyles.Setup.NONE, ae);
        Thread.sleep(300);
        LiveTests.save(you, "seat1");
        System.out.println("  archenemy: " + summary(r));
        LiveTests.check(LiveTests.has(you, m -> m.has("state") && "Boss".equals(ScriptPolicy.str(variant(m), "archenemy"))), "the variant block names the Archenemy");
        LiveTests.check(LiveTests.has(you, m -> m.has("state") && player(m.getAsJsonObject("state"), "Boss").get("life").getAsInt() == 40
                && m.getAsJsonObject("state").get("turn").getAsInt() <= 1), "the Archenemy starts at 40 life");
        LiveTests.check(LiveTests.has(you, m -> "SchemeSetInMotion".equals(ScriptPolicy.str(m, "event")) && "Boss".equals(ScriptPolicy.str(m, "player"))),
                "a scheme was set in motion (event)");
        LiveTests.check(LiveTests.has(you, m -> m.has("log") && m.get("log").toString().contains("a scheme in motion")), "scheme in the log");
        LiveTests.check(LiveTests.has(you, m -> m.has("state") && variant(m).has("allies") && variant(m).getAsJsonArray("allies").toString().contains("Bob")),
                "Bob is on our team against the Archenemy");
        LiveTests.check(r.has("teams") && r.getAsJsonObject("teams").get("Boss").getAsInt() != r.getAsJsonObject("teams").get("You").getAsInt(), "result teams: " + r.get("teams"));
    }

    /** Team battle (Two-Headed Giant, Constructed decks): 30 shared life, the ally on our team, our side attacks. */
    static void team() throws Exception {
        Formats.Spec tm = spec("constructed", "team", 0);
        GreedyPolicy you = new RollerPolicy("You");
        List<LiveGame.Seat> seats = List.of(new LiveGame.Seat("You", "mono-green.dck", LiveTests.connect(you)),
                new LiveGame.Seat("Ally", "mono-green.dck", null), new LiveGame.Seat("Rival 1", "mono-red.dck", null),
                new LiveGame.Seat("Rival 2", "mono-red.dck", null));
        JsonObject r = LiveGame.play(LiveTests.decksDir(), seats, 51, null, tm.baseType(), 8, 300, Shortcuts.Options.OFF, AiStyles.Setup.NONE, tm);
        Thread.sleep(300);
        LiveTests.save(you, "seat1");
        System.out.println("  team: " + summary(r));
        JsonObject s = lastState(you);
        JsonObject v = s.getAsJsonObject("variant");
        LiveTests.check(v.get("sharedLife").getAsBoolean() && v.getAsJsonArray("allies").toString().equals("[\"Ally\"]"), "Ally is our teammate: " + v.get("allies"));
        LiveTests.check(v.getAsJsonArray("teams").size() == 2, "two teams: " + v.get("teams"));
        LiveTests.check(player(s, "You").get("life").getAsInt() == player(s, "Ally").get("life").getAsInt(), "our life is shared with the ally");
        LiveTests.check(LiveTests.has(you, m -> m.has("state") && m.getAsJsonObject("state").get("turn").getAsInt() == 1
                && player(m.getAsJsonObject("state"), "Rival 1").get("life").getAsInt() == 30), "a team starts at 30 life");
        LiveTests.check(LiveTests.has(you, m -> "AttackersDeclared".equals(ScriptPolicy.str(m, "event")) && m.get("attacks").toString().contains("Rival")
                && (m.get("attacks").toString().contains("\"defender\":\"Rival 1\"") || m.get("attacks").toString().contains("\"defender\":\"Rival 2\""))),
                "our side attacked the rival team");
        LiveTests.check(!LiveTests.has(you, m -> LiveTests.isDecision(m, "attack")
                && m.get("options").toString().contains("\"defender\":\"Ally\"")), "Forge never offered us the ally as an attack target");
        // the AI ally attacks too (Forge's AI in Two-Headed Giant): an all-AI team game, 20 turns
        List<LiveGame.Seat> ais = List.of(new LiveGame.Seat("You", "mono-green.dck", null), new LiveGame.Seat("Ally", "mono-red.dck", null),
                new LiveGame.Seat("Rival 1", "mono-green.dck", null), new LiveGame.Seat("Rival 2", "mono-red.dck", null));
        // (Forge's AI decides when attacking is worth it, and AI games are not fully repeatable: up to 4 games)
        JsonObject ai = null;
        for (long seed = 1; seed <= 4; seed++) {
            ai = LiveGame.play(LiveTests.decksDir(), ais, seed, null, tm.baseType(), 20, 300, Shortcuts.Options.OFF, AiStyles.Setup.NONE, tm);
            System.out.println("  AI team game " + seed + ": " + summary(ai) + ", attackers " + ai.get("attackers"));
            if (ai.getAsJsonObject("attackers").has("Ally")) break;
        }
        LiveTests.check(ai.getAsJsonObject("attackers").has("Ally"), "the AI ally attacked: " + ai.get("attackers"));
    }

    private static boolean attackerOf(JsonObject m, String who) { return false; }

    static JsonObject variant(JsonObject m) {
        JsonObject s = m.getAsJsonObject("state");
        return s != null && s.has("variant") ? s.getAsJsonObject("variant") : new JsonObject();
    }

    static JsonObject lastState(ScriptPolicy p) {
        JsonObject last = null;
        synchronized (p.received()) {
            for (JsonObject m : p.received()) if (m.has("state")) last = m.getAsJsonObject("state");
        }
        return last;
    }

    static JsonObject player(JsonObject state, String name) {
        for (JsonElement e : state.getAsJsonArray("players")) if (name.equals(ScriptPolicy.str(e.getAsJsonObject(), "name"))) return e.getAsJsonObject();
        return null;
    }

    static String summary(JsonObject r) {
        return "turns " + r.get("turns") + ", winner " + r.get("winner") + ", winners " + r.get("winners") + ", life " + r.get("startingLife");
    }

    /** GreedyPolicy that also rolls the planar die (up to twice a turn) and never attacks a teammate. */
    static class RollerPolicy extends GreedyPolicy {
        int rolls = 0;
        boolean paidSecondRoll = false;
        boolean diePriceSeen = false;   // R15 boards-a: a priority after our roll this turn showed dieCost = rolls so far
        int wrongDiePrice = 0;
        final java.util.Set<String> planesSeen = new java.util.LinkedHashSet<>();
        private final String me;
        private int rollTurn = -1, rollsThisTurn = 0;

        RollerPolicy(String me) {
            super(me);
            this.me = me;
        }

        @Override
        protected JsonObject decide(JsonObject d) {
            JsonObject state = d.getAsJsonObject("state");
            JsonObject v = state != null && state.has("variant") ? state.getAsJsonObject("variant") : null;
            if (v != null && v.has("planes")) for (JsonElement p : v.getAsJsonArray("planes")) planesSeen.add(ScriptPolicy.str(p.getAsJsonObject(), "name"));
            String kind = str(d, "kind");
            if (kind.equals("priority") && v != null && v.has("planechase") && state.getAsJsonArray("stack").isEmpty()) {
                int turn = state.get("turn").getAsInt();
                if (turn != rollTurn) { rollTurn = turn; rollsThisTurn = 0; }
                if (rollsThisTurn > 0) {   // R15 boards-a
                    if (v.get("dieCost").getAsInt() == rollsThisTurn) diePriceSeen = true;
                    else wrongDiePrice++;
                }
                for (JsonElement e : d.getAsJsonArray("options")) {
                    JsonObject o = e.getAsJsonObject();
                    if (rollsThisTurn < 2 && o.get("id").getAsInt() == BoardsQaTests.planarDie(d) && (!o.has("affordable") || o.get("affordable").getAsBoolean())) {
                        if (rollsThisTurn == 1 && v.get("dieCost").getAsInt() == 1) paidSecondRoll = true;
                        rollsThisTurn++;
                        rolls++;
                        return choose(d, List.of(o.get("id").getAsInt()));
                    }
                }
            }
            if (kind.equals("attack") && v != null && v.has("allies")) {   // the first rival Forge offers (never a teammate)
                String target = null;
                List<Integer> ids = new ArrayList<>();
                for (JsonElement e : d.getAsJsonArray("options")) {
                    JsonObject o = e.getAsJsonObject();
                    String def = str(o, "defender");
                    if (v.getAsJsonArray("allies").toString().contains("\"" + def + "\"") || def.equals(me)) continue;
                    if (target == null && !def.isEmpty()) target = def;
                    if (def.equals(target)) ids.add(o.get("id").getAsInt());
                }
                return choose(d, ids);
            }
            return super.decide(d);
        }
    }
}
