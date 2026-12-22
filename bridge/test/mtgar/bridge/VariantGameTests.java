// Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import forge.deck.Deck;
import forge.item.PaperCard;
import forge.model.FModel;

/**
 * One whole game, to its natural end, of everything the Play page can start: its five formats, each with its variants (Planechase,
 * Archenemy, Team battle), and its Duel, house rules and Practice choices. You are a scripted seat that answers at random; Forge's AI
 * plays the others. The game runs as in the app, with the watchdog.
 *
 * A game fails on: an exception, a stop by the watchdog, a game that stands still, the same question 50 times on the same board, a
 * wrong starting life or command zone, an attack on a teammate, and an end with neither a winner nor a reason for a draw.
 * Two more ends are no pass either, and say so: "UNFINISHED" (the time was up: -Dvariant.seconds, 360) and "SPECIAL PART NOT SEEN"
 * (the game was fine, but what makes the variant special never happened, e.g. nobody cast a Signature spell).
 *
 * Alone: java -cp ... mtgar.bridge.VariantGameTests &lt;bridge folder&gt; [names]     (-Dvariant.seed=n: another seed)
 */
public final class VariantGameTests {
    private VariantGameTests() {}

    static final String[][] TESTS = {
        { "variantCommander", "named" }, { "variantCommanderDuel", "named" }, { "variantCommanderHouseRules", "named" },
        { "variantCommanderPlanechase", "named" }, { "variantCommanderArchenemyYou", "named" }, { "variantCommanderArchenemyRival", "named" },
        { "variantCommanderTeam", "named" },
        { "variantConstructed", "named" }, { "variantConstructedPlanechase", "named" }, { "variantConstructedArchenemy", "named" },
        { "variantConstructedTeam", "named" },
        { "variantBrawl", "named" }, { "variantBrawlPlanechase", "named" }, { "variantBrawlArchenemy", "named" },
        { "variantBrawl100", "named" }, { "variantBrawl100Planechase", "named" }, { "variantBrawl100Archenemy", "named" },
        { "variantOathbreaker", "named" }, { "variantOathbreakerPlanechase", "named" }, { "variantOathbreakerArchenemy", "named" },
        { "variantPractice", "named" },
    };

    private static final int SECONDS = Integer.getInteger("variant.seconds", 360), REPEATS = 50;
    private static final String[] NAMES = { "You", "Ashling", "Brannoc", "Corvina" };
    private static final String[] PRECONS = { "Mutant Menace", "Riders of Rohan", "The Host of Mordor", "The Fantastic Four" };

    /** Neither a pass nor a fault of the game: the message begins with the reason. */
    static final class NotProven extends AssertionError {
        NotProven(String why) { super(why); }
    }

    static void run(String name) throws Exception {
        switch (name) {
            //                                          format, variant, players, the Archenemy's seat, everyone's life, the Archenemy's life
            case "variantCommander" -> play(name, "commander", "", 4, 0, 40, 0);
            case "variantCommanderDuel" -> play(name, "commander", "", 2, 0, 20, 0);
            case "variantCommanderHouseRules" -> play(name, "commander", "", 2, 0, 40, 0);
            case "variantCommanderPlanechase" -> play(name, "commander", "planechase", 3, 0, 40, 0);
            case "variantCommanderArchenemyYou" -> play(name, "commander", "archenemy", 4, 0, 40, 60);
            case "variantCommanderArchenemyRival" -> play(name, "commander", "archenemy", 3, 1, 40, 60);
            case "variantCommanderTeam" -> play(name, "commander", "team", 4, 0, 60, 0);
            case "variantConstructed" -> play(name, "constructed", "", 2, 0, 20, 0);
            case "variantConstructedPlanechase" -> play(name, "constructed", "planechase", 2, 0, 20, 0);
            case "variantConstructedArchenemy" -> play(name, "constructed", "archenemy", 3, 1, 20, 40);
            case "variantConstructedTeam" -> play(name, "constructed", "team", 4, 0, 30, 0);
            case "variantBrawl" -> play(name, "brawl", "", 2, 0, 25, 0);
            case "variantBrawlPlanechase" -> play(name, "brawl", "planechase", 2, 0, 25, 0);
            case "variantBrawlArchenemy" -> play(name, "brawl", "archenemy", 3, 2, 30, 50);
            case "variantBrawl100" -> play(name, "brawl100", "", 4, 0, 30, 0);
            case "variantBrawl100Planechase" -> play(name, "brawl100", "planechase", 2, 0, 25, 0);
            case "variantBrawl100Archenemy" -> play(name, "brawl100", "archenemy", 2, 0, 25, 45);
            case "variantOathbreaker" -> play(name, "oathbreaker", "", 2, 0, 20, 0);
            case "variantOathbreakerPlanechase" -> play(name, "oathbreaker", "planechase", 2, 0, 20, 0);
            case "variantOathbreakerArchenemy" -> play(name, "oathbreaker", "archenemy", 3, 1, 20, 40);
            case "variantPractice" -> play(name, "constructed", "", 2, 0, 20, 0);
            default -> throw new IllegalArgumentException(name);
        }
    }

    // ------------------------------------------------------------------ one game

    private static void play(String name, String format, String variant, int count, int archenemy, int life, int archenemyLife) throws Exception {
        long seed = Long.getLong("variant.seed", 5);
        Formats.Spec spec = new Formats.Spec(format, variant, archenemy, "random", "random");
        String problem = spec.problem(count);
        LiveTests.check(problem == null, "the Play page can start this: " + problem);
        boolean practice = name.equals("variantPractice"), house = name.equals("variantCommanderHouseRules"), duel = name.equals("variantCommanderDuel");
        LiveGame.initForge();
        forge.util.MyRandom.setRandom(new Random(seed));   // the generated decks

        List<Deck> decks = new ArrayList<>();
        for (int i = 0; i < count; i++) decks.add(practice && i == 1 ? SandboxSupport.dummyDeck(false)
                : spec.generatesDecks() ? Formats.randomDeck(spec, NAMES[i])
                : format.equals("constructed") ? constructed(i)
                : FormatTests.precon(PRECONS[i]));
        Set<String> banned = house ? addBanned(decks.get(0)) : Set.of();
        Seat you = new Seat(seed, banned);
        List<LiveGame.Seat> seats = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Deck d = decks.get(i);
            seats.add(i == 0 ? new LiveGame.Seat("You", d.getName(), LiveTests.connect(you), d) : LiveGame.Seat.ai(practice ? SandboxSupport.DUMMY_NAME : NAMES[i], d));
        }
        AiStyles.Setup setup = new AiStyles.Setup(Map.of(), duel ? 20 : 0, true, house);

        JsonObject[] result = { null };
        Throwable[] error = { null };
        Thread game = new Thread(() -> {
            try { result[0] = LiveGame.play(".", seats, seed, null, spec.baseType(), 0, 0, Shortcuts.Options.OFF, setup, spec); }
            catch (Throwable e) { error[0] = e; }
        }, "variant-game");
        game.setDaemon(true);
        long start = System.currentTimeMillis();
        game.start();
        while (game.isAlive() && you.fault == null && System.currentTimeMillis() - start < SECONDS * 1000L) game.join(200);
        boolean cut = game.isAlive();
        long quiet = System.currentTimeMillis() - you.lastMessage;
        String stacks = cut ? stacks() : "";
        if (cut) {   // the time is up, or a question that never ends: Forge stops at its next check
            forge.game.Game g = ViewJson.lastViewedGame();
            if (g != null) g.setGameOver(forge.game.GameEndReason.Draw);
            game.join(60000);
        }
        Thread.sleep(300);

        JsonObject r = result[0];
        System.out.println("  " + name + ": " + spec.label() + ", " + count + " players, seed " + seed + ", " + (System.currentTimeMillis() - start) / 1000 + " s, turn " + you.turn
                + ", questions " + you.questions + ", most often the same one " + you.most + ", refused answers " + you.refused + ", longest silence " + you.longest / 1000 + " s"
                + (r == null ? "" : ", winner " + r.get("winner") + (r.has("winners") ? " " + r.get("winners") : "") + (r.has("drawReason") ? ", draw: " + r.get("drawReason") : "") + ", out " + r.get("eliminated")));
        System.out.println("    life at the start " + you.lives + ", command zone at the start " + you.commanders + ", planes " + you.planes + ", schemes " + you.schemes);

        // faults of the game
        if (error[0] != null) throw new AssertionError("the game broke off on turn " + you.turn + ": " + error[0], error[0]);
        if (you.fault != null) throw new AssertionError(you.fault + " (turn " + you.turn + ")", you.broken);
        if (cut && game.isAlive()) throw new AssertionError("HANG: the game doesn't end a minute after it was told to stop, turn " + you.turn + stacks);
        if (cut && quiet > 60000) throw new AssertionError("HANG: nothing had come for " + quiet / 1000 + " s when the time was up, turn " + you.turn + stacks);
        start(you, spec, seats, archenemy, life, archenemyLife, practice, decks);
        LiveTests.check(!you.askedToAttack, "a teammate is never offered as the one to attack");
        LiveTests.check(you.friendlyFire == null, "nobody attacks a teammate: " + you.friendlyFire);
        LiveTests.check(!you.unevenTeam, "teammates share one life total at every moment");
        LiveTests.check(cut || you.over, "the end of the game reaches your seat");
        LiveTests.check(r != null, "there is a result");
        if (r.has("stoppedBy")) throw new AssertionError("the watchdog stopped the game on turn " + r.get("turns") + ": " + r.get("stoppedBy"));
        if (cut) throw new NotProven("UNFINISHED: turn " + you.turn + " after " + SECONDS + " s, still in: " + r.get("survivors"));
        ending(r, spec);
        String missing = special(you, r, spec, count, practice, house, banned, decks);
        if (missing != null) throw new NotProven("SPECIAL PART NOT SEEN: " + missing + " (the game itself was fine: " + r.get("turns") + " turns)");
    }

    /** The life totals and the command zone every seat began with. */
    private static void start(Seat you, Formats.Spec spec, List<LiveGame.Seat> seats, int archenemy, int life, int archenemyLife, boolean practice, List<Deck> decks) {
        LiveTests.check(you.lives.size() == seats.size(), "your seat sees every player at the start: " + you.lives);
        for (int i = 0; i < seats.size(); i++) {
            String who = seats.get(i).name();
            int want = practice && i == 1 ? 999 : spec.archenemy() && i == archenemy ? archenemyLife : life;
            LiveTests.check(you.lives.get(who) == want, who + " starts at " + want + " life, not " + you.lives.get(who));
            List<String> zone = you.commanders.getOrDefault(who, List.of());
            int size = decks.get(i).getCommanders().size();
            LiveTests.check(zone.size() == (spec.commanderDecks() ? size : 0) && (!spec.commanderDecks() || size > 0), who + "'s command zone holds their " + size + " commander cards: " + zone);
            if (spec.oathbreaker()) LiveTests.check(zone.size() == 2 && zone.toString().contains("(Oathbreaker)") && zone.toString().contains("(Signature spell)"),
                    who + " has an Oathbreaker and a Signature spell: " + zone);
        }
        if (spec.team()) LiveTests.check(you.allies.equals(Set.of(NAMES[1])), "in Team battle your ally is " + NAMES[1] + ": " + you.allies);
        if (spec.archenemy()) LiveTests.check(NAMES[archenemy].equals(you.archenemy), "the table names the Archenemy: " + you.archenemy);
        if (spec.planechase()) LiveTests.check(!you.planes.isEmpty(), "a plane is in play");
    }

    /** A winner (in a team game all winners from one team), or a draw with its reason. */
    private static void ending(JsonObject r, Formats.Spec spec) {
        boolean winner = r.has("winner") && !r.get("winner").isJsonNull() || r.has("winners") && r.getAsJsonArray("winners").size() > 0;
        LiveTests.check(winner || r.has("drawReason"), "the game has a winner, or a draw with a reason: " + r.get("winner") + ", draw " + r.get("draw") + ", still in " + r.get("survivors"));
        if (!winner || !r.has("teams") || !r.has("winners")) return;
        Set<Integer> teams = new HashSet<>();
        for (JsonElement e : r.getAsJsonArray("winners")) teams.add(r.getAsJsonObject("teams").get(e.getAsString()).getAsInt());
        LiveTests.check(teams.size() == 1, "one team wins: " + r.get("winners") + " of " + r.get("teams"));
    }

    /** What makes this kind of game special, if it never happened; null when it did. */
    private static String special(Seat you, JsonObject r, Formats.Spec spec, int count, boolean practice, boolean house, Set<String> banned, List<Deck> decks) {
        Map<String, Set<String>> cast = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> e : r.getAsJsonObject("cast").entrySet())
            for (JsonElement c : e.getValue().getAsJsonArray()) cast.computeIfAbsent(e.getKey(), k -> new LinkedHashSet<>()).add(c.getAsString());
        if (practice) {
            LiveTests.check(!cast.containsKey(SandboxSupport.DUMMY_NAME), "the dummy never casts anything: " + cast.get(SandboxSupport.DUMMY_NAME));
            return r.has("practice") ? null : "the summary of a Practice game";
        }
        if (house) {
            LiveTests.check(you.houseRules && r.has("houseRules"), "the table and the result say that house rules are on");
            Set<String> yours = new LinkedHashSet<>(cast.getOrDefault("You", Set.of()));
            yours.retainAll(banned);
            System.out.println("    banned cards you cast: " + yours);
            return yours.isEmpty() ? "you never cast one of your " + banned.size() + " banned cards" : null;
        }
        if (spec.planechase()) {
            System.out.println("    planar die rolls " + r.get("planarRolls"));
            return you.dice == 0 ? "nobody rolled the planar die" : you.planes.size() < 2 ? "nobody planeswalked (" + you.dice + " rolls)" : null;
        }
        if (spec.archenemy()) return you.schemes.isEmpty() ? "no scheme was set in motion" : null;
        if (spec.team()) return you.attacks == 0 ? "nobody attacked, so nothing shows that teammates are left alone" : null;
        if (!spec.commanderDecks()) return cast.isEmpty() ? "nobody cast a spell" : null;
        for (Map.Entry<String, List<String>> e : you.commanders.entrySet()) {
            for (String c : e.getValue()) {
                if (spec.oathbreaker() && !c.endsWith(" (Signature spell)")) continue;
                String card = c.replaceAll(" \\((Oathbreaker|Signature spell)\\)$", "");
                if (cast.getOrDefault(e.getKey(), Set.of()).contains(card)) return null;
            }
        }
        return spec.oathbreaker() ? "nobody cast their Signature spell" : "nobody cast their commander";
    }

    /** House rules: some of your spells give way to banned cards that fit the deck's colors. */
    private static Set<String> addBanned(Deck deck) {
        Set<String> list = HouseRules.bannedNames("commander"), in = new LinkedHashSet<>();
        for (String n : List.of("Black Lotus", "Mox Emerald", "Mox Jet", "Mox Sapphire", "Mana Crypt", "Jeweled Lotus", "Sundering Titan", "Time Vault", "Ancestral Recall",
                "Time Walk", "Channel", "Fastbond", "Primeval Titan", "Sylvan Primordial", "Recurring Nightmare", "Gifts Ungiven", "Tinker", "Tolarian Academy")) {
            PaperCard c = list.contains(n) ? FModel.getMagicDb().getCommonCards().getCard(n) : null;
            if (c == null || c.getRules().getType().isLand()) continue;
            PaperCard out = null;
            for (PaperCard p : deck.getMain().toFlatList()) if (!p.getRules().getType().isLand() && !in.contains(p.getName())) { out = p; break; }
            if (out == null) break;
            deck.getMain().remove(out, 1);
            deck.getMain().add(c, 1);
            in.add(n);
        }
        LiveTests.check(in.size() >= 5, "enough banned cards for this test: " + in);
        LiveTests.check(Formats.legality("commander", deck, false) != null, "without house rules this deck is refused");
        LiveTests.check(Formats.legality("commander", deck, true) == null, "with house rules it may be played: " + Formats.legality("commander", deck, true));
        return in;
    }

    /** The project's own 60-card decks, one green and one red. */
    private static Deck constructed(int seat) throws Exception {
        return DeckImport.readDck(LiveGame.deckFile(LiveTests.decksDir(), seat % 2 == 0 ? "mono-green.dck" : "mono-red.dck"));
    }

    private static String stacks() {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<Thread, StackTraceElement[]> e : Thread.getAllStackTraces().entrySet()) {
            StackTraceElement[] at = e.getValue();
            if (at.length == 0 || Arrays.stream(at).noneMatch(x -> x.getClassName().startsWith("forge.") || x.getClassName().startsWith("mtgar.bridge.Decider"))) continue;
            b.append("\n    thread ").append(e.getKey().getName()).append(' ').append(e.getKey().getState());
            for (int i = 0; i < Math.min(at.length, 25); i++) b.append("\n      at ").append(at[i]);
        }
        return b.toString();
    }

    // ------------------------------------------------------------------ your seat

    /**
     * Answers at random, as RandomPolicy does, with a few preferences so that the special part of a variant comes up: roll the planar
     * die, cast from the command zone, cast a banned card, play a land. It also watches what the game sends. A question that comes back
     * unchanged gets the plain default answer after a while, so only a question nobody can get out of reaches the limit.
     */
    private static final class Seat extends RandomPolicy {
        private final Random random;
        private final Set<String> banned;
        private final ScriptPolicy plain = new ScriptPolicy(List.of());
        private final Map<String, Integer> same = new TreeMap<>();
        private String place = "";
        private int wanted, wantedTurn = -1;

        final Map<String, Integer> lives = new LinkedHashMap<>();
        final Map<String, List<String>> commanders = new LinkedHashMap<>();
        final Set<String> planes = new LinkedHashSet<>(), schemes = new LinkedHashSet<>(), allies = new LinkedHashSet<>();
        final Map<Integer, String> owner = new java.util.HashMap<>();
        volatile String fault, friendlyFire, archenemy;
        volatile Throwable broken;
        volatile boolean over, askedToAttack, unevenTeam, houseRules;
        volatile int turn, questions, most, refused, dice, attacks;
        volatile long lastMessage = System.currentTimeMillis(), longest;

        Seat(long seed, Set<String> banned) {
            super(seed);
            random = new Random(seed + 1);
            this.banned = banned;
        }

        @Override
        public synchronized JsonObject onMessage(JsonObject m) {
            long now = System.currentTimeMillis();
            longest = Math.max(longest, now - lastMessage);
            lastMessage = now;
            try {
                watch(m);
                JsonObject r = fault != null ? null : super.onMessage(m);
                received().clear();   // a whole game's messages would fill the memory
                if (r != null && !r.has("concede")) r.add("smartStops", com.google.gson.JsonParser.parseString("{\"enabled\":true,\"oppPace\":\"off\",\"autoEndTurn\":true}"));
                return r;
            } catch (RuntimeException e) {
                broken = e;
                fault = "a message your seat can't read or answer: " + e;
                return null;
            }
        }

        private void watch(JsonObject m) {
            String type = str(m, "type");
            if (type.equals("gameOver")) over = true;
            if (type.equals("error")) {
                refused++;
                if (refused <= 5) System.out.println("    error message: " + (str(m, "error").isEmpty() ? str(m, "text") : str(m, "error")));
            }
            JsonObject s = m.has("state") && m.get("state").isJsonObject() ? m.getAsJsonObject("state") : null;
            if (s != null && s.has("players")) state(s);
            switch (str(m, "event")) {
                case "PlanarDie" -> dice++;
                case "SchemeSetInMotion" -> schemes.add(str(m, "name"));
                case "AttackersDeclared" -> {
                    for (JsonElement e : m.getAsJsonArray("attacks")) {
                        attacks++;
                        JsonObject a = e.getAsJsonObject();
                        String from = owner.get(a.get("attacker").getAsInt()), at = str(a, "defender");
                        if (!a.has("defenderId") && from != null && team(from).contains(at)) friendlyFire = from + "'s " + str(a, "name") + " attacks " + at + " on turn " + turn;
                    }
                }
                default -> { }
            }
        }

        private Map<String, Set<String>> teams = Map.of();
        private Set<String> team(String who) { return teams.getOrDefault(who, Set.of(who)); }

        private void state(JsonObject s) {
            if (s.has("turn")) turn = s.get("turn").getAsInt();
            if (s.has("houseRules")) houseRules = true;
            boolean first = lives.isEmpty(), sharing = false;
            Map<String, Integer> now = new LinkedHashMap<>();
            for (JsonElement e : s.getAsJsonArray("players")) {
                JsonObject p = e.getAsJsonObject();
                String who = str(p, "name");
                now.put(who, p.get("life").getAsInt());
                if (first) lives.put(who, p.get("life").getAsInt());
                if (turn <= 1 && p.has("commanders") && p.getAsJsonArray("commanders").size() > commanders.getOrDefault(who, List.of()).size()) {
                    List<String> l = new ArrayList<>();
                    for (JsonElement c : p.getAsJsonArray("commanders")) l.add(str(c.getAsJsonObject(), "name") + (str(c.getAsJsonObject(), "role").isEmpty() ? "" : " (" + str(c.getAsJsonObject(), "role") + ")"));
                    commanders.put(who, l);
                }
                if (p.has("battlefield")) for (JsonElement c : p.getAsJsonArray("battlefield")) owner.put(c.getAsJsonObject().get("id").getAsInt(), who);
            }
            JsonObject v = s.has("variant") ? s.getAsJsonObject("variant") : null;
            if (v == null) return;
            if (v.has("planes")) for (JsonElement p : v.getAsJsonArray("planes")) planes.add(str(p.getAsJsonObject(), "name"));
            if (v.has("allies")) for (JsonElement a : v.getAsJsonArray("allies")) allies.add(a.getAsString());
            if (!str(v, "archenemy").isEmpty()) archenemy = str(v, "archenemy");
            sharing = v.has("sharedLife");
            if (v.has("teams")) {
                Map<String, Set<String>> t = new LinkedHashMap<>();
                for (JsonElement e : v.getAsJsonArray("teams")) {
                    Set<String> l = new LinkedHashSet<>(), totals = new LinkedHashSet<>();
                    for (JsonElement p : e.getAsJsonObject().getAsJsonArray("players")) { l.add(p.getAsString()); totals.add(String.valueOf(now.get(p.getAsString()))); }
                    for (String p : l) { Set<String> others = new LinkedHashSet<>(l); others.remove(p); t.put(p, others); }
                    if (sharing && totals.size() > 1) unevenTeam = true;
                }
                teams = t;
            }
        }

        @Override
        protected JsonObject decide(JsonObject d) {
            questions++;
            decisionsAnswered = 1;   // the random player gives up after 4,000 answers: this game goes to its end
            String kind = str(d, "kind"), prompt = str(d, "prompt");
            JsonObject s = d.getAsJsonObject("state");
            JsonArray options = d.getAsJsonArray("options");
            int times = count(kind, prompt, d, s);
            if (times >= REPEATS) {
                fault = "the same question " + times + " times on the same board: " + kind + " \"" + prompt.replace('\n', ' ') + "\", options " + cut(options.toString(), 600);
                return null;
            }
            if (times >= 15) {   // first the way out, then the plain answer
                if (times % 2 == 0) for (JsonElement e : options) if (List.of("Cancel", "Don't pay").contains(str(e.getAsJsonObject(), "label"))) return choose(d, List.of(id(e)));
                return plain.decide(d);
            }
            if (kind.equals("priority") && s.getAsJsonArray("stack").isEmpty()) {
                if (turn != wantedTurn) { wantedTurn = turn; wanted = 0; }
                if (wanted < 10) for (int step = 0; step < 4; step++) for (JsonElement e : options) {
                    JsonObject o = e.getAsJsonObject();
                    if (o.has("affordable") && !o.get("affordable").getAsBoolean()) continue;
                    String label = str(o, "label"), card = o.has("card") && o.get("card").isJsonObject() ? str(o.getAsJsonObject("card"), "name") : "";
                    boolean want = switch (step) {
                        case 0 -> card.equals("Planar Dice") && s.has("variant") && s.getAsJsonObject("variant").has("dieCost") && s.getAsJsonObject("variant").get("dieCost").getAsInt() < 2;
                        case 1 -> label.startsWith("Play ");
                        case 2 -> label.startsWith("Cast ") && banned.stream().anyMatch(label::contains);
                        default -> label.startsWith("Cast ") && str(o, "zone").equals("Command");
                    };
                    if (want) { wanted++; return choose(d, List.of(id(e))); }
                }
            }
            if (kind.equals("attack")) {
                for (JsonElement e : options) if (allies.contains(str(e.getAsJsonObject(), "defender"))) askedToAttack = true;
                if (prompt.contains("invalid")) return times % 2 == 0 ? all(d, options, "card", 1) : plain.decide(d);
                return all(d, options, "card", 0.8);
            }
            if (kind.equals("block")) return prompt.contains("invalid") ? plain.decide(d) : all(d, options, "card", 0.5);
            return super.decide(d);
        }

        /** Each creature at most once, at a random one of the places offered for it. */
        private JsonObject all(JsonObject d, JsonArray options, String what, double chance) {
            Map<Integer, List<Integer>> of = new LinkedHashMap<>();
            for (JsonElement e : options) {
                JsonObject o = e.getAsJsonObject();
                if (o.has(what) && o.get(what).isJsonObject()) of.computeIfAbsent(o.getAsJsonObject(what).get("id").getAsInt(), k -> new ArrayList<>()).add(id(e));
            }
            List<Integer> ids = new ArrayList<>();
            for (List<Integer> l : of.values()) if (random.nextDouble() < chance) ids.add(l.get(random.nextInt(l.size())));
            return choose(d, ids);
        }

        /** How often this question has come on this very board (step, life totals, cards everywhere, the stack). */
        private int count(String kind, String prompt, JsonObject d, JsonObject s) {
            StringBuilder b = new StringBuilder().append(turn).append(str(s, "activePlayer")).append(str(s, "phase")).append(s.getAsJsonArray("stack").size());
            for (JsonElement e : s.getAsJsonArray("players")) {
                JsonObject p = e.getAsJsonObject();
                b.append('|').append(p.get("life"));
                for (Map.Entry<String, JsonElement> z : p.entrySet()) {
                    if (z.getValue().isJsonArray()) b.append(' ').append(z.getValue().getAsJsonArray().size());
                    else if (z.getKey().endsWith("Size") || z.getKey().equals("manaPool")) b.append(' ').append(z.getValue());
                }
                if (p.has("battlefield")) for (JsonElement c : p.getAsJsonArray("battlefield")) {
                    JsonObject o = c.getAsJsonObject();
                    b.append(o.has("tapped") && o.get("tapped").getAsBoolean() ? 't' : 'u').append(o.get("power")).append(o.get("counters"));
                }
            }
            String at = b.toString();
            if (!at.equals(place)) { place = at; same.clear(); }
            StringBuilder q = new StringBuilder(kind).append(prompt);
            for (JsonElement e : d.getAsJsonArray("options")) q.append('/').append(str(e.getAsJsonObject(), "label"));
            int n = same.merge(q.toString(), 1, Integer::sum);
            most = Math.max(most, n);
            return n;
        }

        private static int id(JsonElement option) { return option.getAsJsonObject().get("id").getAsInt(); }
        private static String cut(String s, int n) { return s.length() > n ? s.substring(0, n) + "..." : s; }
    }

    public static void main(String[] args) throws Exception {
        LiveTests.bridge = Path.of(args[0]);
        LiveGame.initForge();
        List<String> names = new ArrayList<>(Arrays.asList(args).subList(1, args.length));
        if (names.isEmpty()) for (String[] t : TESTS) names.add(t[0]);
        int passed = 0, failed = 0, open = 0;
        for (String n : names) {
            try {
                run(n);
                passed++;
                System.out.println("PASS " + n);
            } catch (NotProven e) {
                open++;
                System.out.println("OPEN " + n + ": " + e.getMessage());
            } catch (Throwable e) {
                failed++;
                System.out.println("FAIL " + n + ": " + e.getMessage());
                e.printStackTrace(System.out);
            }
            System.out.flush();
        }
        System.out.println("RESULT " + names.size() + " games: " + passed + " passed, " + failed + " failed, " + open + " open");
        System.out.flush();
        Runtime.getRuntime().halt(failed > 0 ? 1 : open > 0 ? 2 : 0);
    }
}
