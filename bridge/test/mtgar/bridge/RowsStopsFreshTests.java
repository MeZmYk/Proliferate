package mtgar.bridge;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import mtgar.bridge.BoardsQaTests.Bot;
import mtgar.bridge.HuntStopsTests.Seat;

/** 0.3.3: what X = 0 is worth (CastWhy.atZero) and when damage is surely lethal (Lethal). Each entry of TESTS: name, "always" or "named". */
final class RowsStopsFreshTests {
    private RowsStopsFreshTests() {}

    static final String[][] TESTS = { {"freshXZeroStops", "always"}, {"freshXZeroGlow", "always"}, {"freshXZeroTurn", "always"}, {"freshXZeroFamily", "always"}, {"freshXZeroSpeed", "always"}, {"freshLethal", "always"}, {"freshLethalShared", "always"}, {"freshLethalAsUnblocked", "always"}, {"freshLethalCommander", "always"}, {"freshLethalDoubts", "always"} };

    static void run(String name) throws Exception {
        switch (name) {
            case "freshXZeroStops" -> xZeroStops();
            case "freshXZeroGlow" -> xZeroGlow();
            case "freshXZeroTurn" -> xZeroTurn();
            case "freshXZeroFamily" -> xZeroFamily();
            case "freshXZeroSpeed" -> xZeroSpeed();
            case "freshLethal" -> lethal();
            case "freshLethalShared" -> shared();
            case "freshLethalAsUnblocked" -> asUnblocked();
            case "freshLethalCommander" -> commander();
            case "freshLethalDoubts" -> doubts();
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }

    // ------------------------------------------------------------------ harness

    private static final List<String> BAD = new ArrayList<>();   // every board of a test runs; the misses are told together

    private static void expect(boolean ok, String what) {
        if (!ok) { BAD.add(what); System.out.println("  MISS: " + what); }
    }

    private static void done() {
        List<String> bad = new ArrayList<>(BAD);
        BAD.clear();
        LiveTests.check(bad.isEmpty(), "all boards as expected; missed: " + String.join(" || ", bad));
    }

    /** You (default stop settings) against one opponent. turn 1 = your main phase, turn 2 = the opponent's; it ends after `turn`. */
    private static Seat duel(String title, int turn, Function<JsonObject, JsonObject> you, Function<JsonObject, JsonObject> opp, String... lines) throws Exception {
        List<String> b = new ArrayList<>(List.of("turn=" + turn, "activeplayer=p" + (turn - 1), "activephase=MAIN1", "removesummoningsickness=true",
                "p0life=30", "p1life=30", "p0hand=", "p1hand=", "p0library=" + BoardsQaTests.many("Craw Wurm", 9), "p1library=" + BoardsQaTests.many("Craw Wurm", 9), "p1battlefield=Hill Giant"));
        for (String l : lines) { String k = l.substring(0, l.indexOf('=') + 1); b.removeIf(x -> x.startsWith(k)); b.add(l); }
        Seat seat = new Seat("{}", safe(you));
        JsonObject r = LiveGame.play(LiveTests.decksDir(), List.of(new LiveGame.Seat("You", "mono-green.dck", LiveTests.connect(seat)), new LiveGame.Seat("Opponent", "mono-red.dck", LiveTests.connect(new Bot(safe(opp))))),
                7, b, forge.game.GameType.Constructed, turn, 60, Shortcuts.Options.OFF, AiStyles.Setup.NONE, null);
        known(b);
        Thread.sleep(150);
        if (!"null".equals(String.valueOf(r.get("timedOut"))) && r.get("timedOut").getAsBoolean()) expect(false, "a game ran into its time limit: " + title);
        seat.show(title);
        return seat;
    }

    /** Forge leaves out a card it doesn't know without a word ("Elrond, Moon Reader" for Moon-Reader), and the board tests something else. */
    private static void known(List<String> board) {
        for (String l : board) {
            if (!l.matches("p\\d(hand|library|battlefield|graveyard|exile|command)=.+")) continue;
            for (String c : l.substring(l.indexOf('=') + 1).split(";")) {
                String name = c.split("\\|")[0].trim();
                if (!name.isEmpty() && !name.startsWith("T:") && forge.model.FModel.getMagicDb().getCommonCards().getCard(name) == null) expect(false, "no such card: \"" + name + "\" in " + l);
            }
        }
    }

    /** A brain that throws would leave the game waiting for ever (and the test queue with it): it concedes instead. */
    private static Function<JsonObject, JsonObject> safe(Function<JsonObject, JsonObject> brain) {
        return d -> {
            try {
                return brain.apply(d);
            } catch (RuntimeException e) {
                expect(false, "a bot failed at " + ScriptPolicy.str(d, "kind") + " \"" + ScriptPolicy.str(d, "prompt") + "\": " + e);
                return BoardsQaTests.concede();
            }
        };
    }

    /** Attacks with every creature it can. */
    private static JsonObject attack(JsonObject d) { return BoardsQaTests.is(d, "attack") ? all(d, " ") : null; }

    /** The options that contain `text`, all of them. */
    private static JsonObject all(JsonObject d, String text) {
        List<Integer> ids = new ArrayList<>();
        for (JsonElement e : d.getAsJsonArray("options")) if (ScriptPolicy.str(e.getAsJsonObject(), "label").contains(text)) ids.add(e.getAsJsonObject().get("id").getAsInt());
        return BoardsQaTests.pick(d, ids.stream().mapToInt(Integer::intValue).toArray());
    }

    // ------------------------------------------------------------------ A. X = 0

    private static final String TEN = "p1battlefield=" + BoardsQaTests.many("T:w_1_1_soldier", 10), LAND = ";Swamp|Tapped";

    /** The opponent attacks you: are you stopped? */
    private static void attacked(boolean stop, String title, String... lines) throws Exception {
        Seat s = duel(title + ": attacked", 2, d -> null, RowsStopsFreshTests::attack, lines);
        expect(String.valueOf(s.lastState).contains("Opponent") && s.asked("attacks you") == stop, title + ": " + (stop ? "a stop" : "no stop") + " when attacked: " + s.asks);
    }

    static void xZeroStops() throws Exception {
        String deed = "p0battlefield=Pernicious Deed" + LAND, plains = "p0battlefield=Plains";
        attacked(true, "Pernicious Deed, ten tokens attack", deed, TEN);
        attacked(false, "Pernicious Deed, Hill Giant attacks", deed);
        attacked(true, "Pernicious Deed, the only token is yours", "p0battlefield=Pernicious Deed;T:w_1_1_soldier" + LAND);
        attacked(false, "Pernicious Deed, the only 0-drop is in a graveyard", deed, "p1graveyard=Memnite");
        attacked(true, "Repeal, a token attacks", "p0hand=Repeal", "p0battlefield=Island", "p1battlefield=T:w_1_1_soldier");
        attacked(false, "Repeal, Hill Giant attacks", "p0hand=Repeal", "p0battlefield=Island");
        attacked(true, "Unexpectedly Absent, Hill Giant attacks", "p0hand=Unexpectedly Absent", "p0battlefield=Plains;Plains");
        attacked(true, "Electrodominance with Living End in hand", "p0hand=Electrodominance;Living End", "p0battlefield=Mountain;Mountain");
        attacked(false, "Electrodominance with nothing to cast for free", "p0hand=Electrodominance;Craw Wurm;Island", "p0battlefield=Mountain;Mountain");
        attacked(false, "Knollspine Invocation, tapped out", "p0hand=Island", "p0battlefield=Knollspine Invocation" + LAND);
        attacked(false, "Spell Burst, an empty stack", "p0hand=Spell Burst", "p0battlefield=Island");
        attacked(false, "Secure the Wastes with one Plains", "p0hand=Secure the Wastes", plains);
        attacked(true, "Secure the Wastes with one Plains and Monastery Mentor", "p0hand=Secure the Wastes", plains + ";Monastery Mentor");
        attacked(true, "Rally the Ancestors, Memnite in your graveyard", "p0hand=Rally the Ancestors", "p0battlefield=Plains;Plains", "p0graveyard=Memnite");
        attacked(false, "Rally the Ancestors, an empty graveyard", "p0hand=Rally the Ancestors", "p0battlefield=Plains;Plains");
        String bear = "p1battlefield=Phantasmal Bear", citadel = "p1battlefield=Darksteel Citadel;Hill Giant";
        attacked(true, "Heat Ray with one Mountain, Phantasmal Bear attacks", "p0hand=Heat Ray", "p0battlefield=Mountain", bear);
        attacked(false, "Heat Ray with one Mountain, Hill Giant attacks", "p0hand=Heat Ray", "p0battlefield=Mountain");
        attacked(false, "Pernicious Deed, the only 0-drop is indestructible", deed, citadel);
        attacked(false, "Excise with one Plains", "p0hand=Excise", plains);
        attacked(false, "Mirror Entity, tapped out", "p0battlefield=Mirror Entity|Tapped" + LAND);
        attacked(false, "Valki, tapped out", "p0battlefield=Valki, God of Lies|Tapped" + LAND);
        // a spell with mana value 0 on the stack is a target for X = 0, one with mana value 1 isn't
        for (String cast : new String[] { "Ornithopter", "Savannah Lions" }) {
            Seat s = duel("Spell Burst with one Island against " + cast, 2, d -> null, HuntStopsTests.casts(cast), "p0hand=Spell Burst", "p0battlefield=Island", "p1hand=" + cast, "p1battlefield=Plains");
            expect(String.valueOf(s.lastState).contains(cast) && s.asked("Spell Burst can respond") == cast.equals("Ornithopter"), "Spell Burst against " + cast + ": " + s.asks);
        }
        done();
    }

    /** Your main phase, Memnite in hand so that you are asked in any case: "glows", or its label (with " ?" when it is marked as unsure). */
    private static void look(String want, String card, String... lines) throws Exception {
        String[] says = { null };
        List<String> l = new ArrayList<>(List.of("p0hand=Memnite"));
        for (String x : lines) { String k = x.substring(0, x.indexOf('=') + 1); l.removeIf(y -> y.startsWith(k)); l.add(x.startsWith("p0hand=") ? x + ";Memnite" : x); }
        Seat s = duel(card + " in your main phase " + String.join(" ", lines), 1, d -> {
            if (says[0] == null && BoardsQaTests.is(d, "priority") && "MAIN1".equals(BoardsQaTests.phase(d))) for (JsonElement e : d.getAsJsonArray("options")) {
                JsonObject o = e.getAsJsonObject();
                if (!ScriptPolicy.str(o, "label").matches("(?s)(Cast|Activate) " + card + ".*")) continue;
                says[0] = !o.has("affordable") ? "glows" : ScriptPolicy.str(o, "reason") + (o.get("maybe").getAsBoolean() ? " ?" : "");
            }
            return null;
        }, d -> null, l.toArray(new String[0]));
        System.out.println("    it says: " + says[0]);
        expect(want == null ? says[0] == null : says[0] != null && says[0].startsWith(want) && says[0].endsWith("?") == want.endsWith("?"), card + " " + String.join(" ", lines) + ": \"" + want + "\", it says \"" + says[0] + "\": " + s.asks);
    }

    static void xZeroGlow() throws Exception {
        String deed = "p0battlefield=Pernicious Deed" + LAND, zero = CastWhy.ONLY_ZERO + " ?", poor = "Not enough mana";
        look("glows", "Pernicious Deed", deed, TEN);
        look(poor, "Pernicious Deed", deed);
        look(zero, "Pernicious Deed", "p0battlefield=Pernicious Deed;T:w_1_1_soldier" + LAND);
        look(poor, "Pernicious Deed", deed, "p1graveyard=Memnite");
        look(poor, "Pernicious Deed", deed, "p1battlefield=Darksteel Citadel;Hill Giant");
        look(zero, "Heat Ray", "p0hand=Heat Ray", "p0battlefield=Mountain", "p1battlefield=Phantasmal Bear");
        look(poor, "Heat Ray", "p0hand=Heat Ray", "p0battlefield=Mountain");
        look("glows", "Repeal", "p0hand=Repeal", "p0battlefield=Island", "p1battlefield=T:w_1_1_soldier");
        look("glows", "Unexpectedly Absent", "p0hand=Unexpectedly Absent", "p0battlefield=Plains;Plains");
        look(zero, "Electrodominance", "p0hand=Electrodominance;Living End", "p0battlefield=Mountain;Mountain");
        look(poor, "Genesis Wave", "p0hand=Genesis Wave", "p0battlefield=Forest;Forest;Forest");
        look("glows", "Genesis Wave", "p0hand=Genesis Wave", "p0battlefield=Forest;Forest;Forest;Forest");
        look(poor, "Knollspine Invocation", "p0battlefield=Knollspine Invocation" + LAND);
        look(null, "Spell Burst", "p0hand=Spell Burst", "p0battlefield=Island");   // no target: not offered at all
        look(poor, "Secure the Wastes", "p0hand=Secure the Wastes", "p0battlefield=Plains");
        look(zero, "Secure the Wastes", "p0hand=Secure the Wastes", "p0battlefield=Plains;Monastery Mentor");
        look(zero, "Rally the Ancestors", "p0hand=Rally the Ancestors", "p0battlefield=Plains;Plains", "p0graveyard=Memnite");
        look(poor, "Walking Ballista", "p0hand=Walking Ballista", "p0battlefield=Island|Tapped");
        look(zero, "Walking Ballista", "p0hand=Walking Ballista", "p0battlefield=Island|Tapped;Blood Artist");
        done();
    }

    /** Your own turn: does it end by itself (default settings)? */
    private static void turn(boolean ends, String hand, String battlefield, String... more) throws Exception {
        List<String> l = new ArrayList<>(List.of("p0hand=" + hand, "p0battlefield=" + battlefield));
        l.addAll(List.of(more));
        Seat s = duel("your turn: " + hand + " with " + battlefield, 1, d -> null, d -> null, l.toArray(new String[0]));
        expect(s.lastState != null && s.asked("T1 MAIN1") != ends, hand + " with " + battlefield + ": your turn " + (ends ? "ends by itself" : "waits for you") + ": " + s.asks);
    }

    static void xZeroTurn() throws Exception {
        turn(false, "", "Pernicious Deed" + LAND, TEN);
        turn(true, "", "Pernicious Deed" + LAND);
        turn(true, "", "Pernicious Deed" + LAND, "p1graveyard=Memnite");
        turn(false, "Electrodominance;Living End", "Mountain;Mountain");
        turn(true, "Electrodominance;Craw Wurm", "Mountain;Mountain");
        turn(true, "Genesis Wave", "Forest;Forest;Forest");
        turn(true, "Craw Wurm", "Knollspine Invocation" + LAND);
        turn(true, "Spell Burst", "Island");
        turn(true, "Secure the Wastes", "Plains");
        turn(false, "Secure the Wastes", "Plains;Monastery Mentor|Tapped");
        turn(false, "Rally the Ancestors", "Plains;Plains", "p0graveyard=Memnite");
        turn(true, "Rally the Ancestors", "Plains;Plains");
        turn(true, "Walking Ballista", "Island|Tapped");
        turn(false, "Heat Ray", "Mountain", "p1battlefield=Phantasmal Bear");
        turn(true, "Heat Ray", "Mountain");
        turn(false, "Enrage", "Mountain;Heartfire Hero|Tapped");
        turn(true, "Enrage", "Mountain;Grizzly Bears|Tapped");
        turn(true, "", "Pernicious Deed" + LAND, "p1battlefield=Darksteel Citadel;Hill Giant");
        turn(true, "", "Minsc, Beloved Ranger|Tapped" + LAND);
        turn(false, "", "Minsc, Beloved Ranger|Tapped;Blood Artist|Tapped" + LAND);
        turn(true, "", "Mirror Entity|Tapped" + LAND);
        // CR 602.2, 603.3: Elrond, Moon-Reader triggers as Mirror Entity's {0} is activated and resolves first: a card, before your creatures die
        turn(false, "", "Mirror Entity|Tapped;Elrond, Moon-Reader|Tapped" + LAND);
        turn(true, "Secure the Wastes", "Plains;Elrond, Moon-Reader|Tapped");   // a spell isn't an ability of a creature
        done();
    }

    /** You pump Fiery Hellhound with your only land; then just Mirror Entity for X = 0 is left: does your turn end by itself? */
    private static void afterHellhound(boolean ends, String watcher) throws Exception {
        boolean[] used = { false };
        int[] later = { 0 };
        Seat s = duel("your turn after Fiery Hellhound's ability, with " + watcher, 1, d -> {
            if (!BoardsQaTests.is(d, "priority") || !"MAIN1".equals(BoardsQaTests.phase(d)) || BoardsQaTests.turn(d) != 1) return null;
            if (used[0]) { if (BoardsQaTests.stackEmpty(d)) later[0]++; return null; }
            for (JsonElement e : d.getAsJsonArray("options")) {
                JsonObject o = e.getAsJsonObject();
                if (!ScriptPolicy.str(o, "label").startsWith("Activate Fiery Hellhound")) continue;
                used[0] = true;
                return BoardsQaTests.pick(d, o.get("id").getAsInt());
            }
            return null;
        }, d -> null, "p0battlefield=Mirror Entity|Tapped;Fiery Hellhound|Tapped;Mountain;" + watcher);
        int drawn = BoardsQaTests.count(s.lastState, "You", "hand", "Craw Wurm");
        expect(used[0], "Fiery Hellhound's ability was there to use, with " + watcher + ": " + s.asks);
        if (watcher.startsWith("Elrond")) expect(drawn == 1, "Elrond drew one card for it: " + drawn);
        expect(later[0] == 0 == ends, "after Fiery Hellhound with " + watcher + ": your turn " + (ends ? "ends by itself" : "waits for you") + ": " + s.asks);
    }

    /** A card on the table makes X = 0 worth something, or it doesn't: the ordinary X cards still let your turn end. */
    static void xZeroFamily() throws Exception {
        String wastes = "Secure the Wastes", entity = "Mirror Entity|Tapped", slime = "Slime Molding";
        // Soul Foundry and Prototype Portal: X isn't chosen, it is the exiled card's mana value: a token of Memnite for {0}
        for (String copier : new String[] { "Soul Foundry", "Prototype Portal" })
            turn(false, "", copier + "|Id:900|Imprinting:901" + LAND, "p0exile=Memnite|Id:901|ExiledWith:900");
        // from your hand: known before the cast
        turn(false, wastes, "Plains;Cryptic Pursuit");
        turn(true, wastes, "Plains;Vega, the Watcher|Tapped");
        // heroic: only a spell that can target it
        turn(true, wastes, "Plains;Agent of the Fates|Tapped");
        turn(false, "Enrage", "Mountain;Agent of the Fates|Tapped");
        // a trigger in your graveyard: only for a multicolored spell
        turn(true, wastes, "Plains", "p0graveyard=Aurora Eidolon");
        // expend 4: one mana isn't enough
        turn(true, wastes, "Plains;Junkblade Bruiser|Tapped");
        // a 0/0 token enters, then dies, unless something keeps it alive
        turn(true, slime, "Forest");
        turn(false, slime, "Forest;Impact Tremors");
        turn(false, slime, "Forest;Glorious Anthem");
        turn(true, slime, "Forest;Goblin King|Tapped");
        // N1. Chatterfang: "those tokens plus that many 1/1 green Squirrel creature tokens are created instead". Renata: "Each other creature
        // you control enters with an additional +1/+1 counter on it." Bramblewood Paragon says that of Warriors only
        turn(false, slime, "Forest;Chatterfang, Squirrel General|Tapped");
        turn(false, slime, "Forest;Renata, Called to the Hunt|Tapped");
        turn(true, slime, "Forest;Bramblewood Paragon|Tapped");
        turn(true, slime, "Forest;Grafdigger's Cage");   // about cards from graveyards and libraries, not tokens
        turn(true, slime, "Forest;Solemn Simulacrum|Tapped");   // "when this dies" is about itself
        // every creature type at 0/0: one lord gives a 1/1 back what it had, two make it bigger
        turn(true, "", entity + ";Memnite|Tapped;Goblin King|Tapped" + LAND);
        turn(false, "", entity + ";Memnite|Tapped;Goblin King|Tapped;Lord of Atlantis|Tapped" + LAND);
        // ordinary X cards with nothing on the table that cares
        turn(true, "Banefire", "Mountain;Grizzly Bears|Tapped");
        turn(true, "Blue Sun's Zenith", "Island;Island;Island;Glorious Anthem");
        turn(true, "Hydroid Krasis", "Forest;Island;Grizzly Bears|Tapped");
        turn(true, "Torment of Hailfire", "Swamp;Swamp;Impact Tremors");
        turn(true, "Mind Grind", "Island;Swamp;Monastery Mentor|Tapped");   // its X can't be 0
        // {T} in its cost: Banshee is a creature, but no Merfolk
        turn(false, "", "Banshee;Quest for Renewal" + LAND);
        turn(true, "", "Banshee;Judge of Currents|Tapped" + LAND);
        // it exiles itself from your graveyard: Laelia sees that, Hero of Bretagard only your hand and the battlefield
        String renew = "p0graveyard=Rot-Curse Rakshasa";
        turn(false, "", "Swamp;Swamp;Laelia, the Blade Reforged|Tapped", renew);
        turn(true, "", "Swamp;Swamp;Hero of Bretagard|Tapped", renew);
        // X life and X counters are 0 of them (no card has {X} with a fixed amount of either): no trigger
        turn(true, "Bond of Agony", "Swamp;Font of Agonies");
        turn(true, "", "Talon of Pain" + LAND);
        turn(true, "", "Talon of Pain;Swamp");   // no counter: X can only be 0
        turn(false, "", "Talon of Pain|Counters:CHARGE=1;Swamp");
        // other artifacts whose X you choose: 0 Snakes, but with Mayhem Devil the sacrifice itself is worth something; Karn's Sylex for 0 destroys tokens
        turn(true, "", "Snake Basket" + LAND);
        turn(false, "", "Snake Basket;Mayhem Devil|Tapped" + LAND);
        turn(false, "", "Karn's Sylex" + LAND, TEN);
        // Bargaining Table: X is the number of cards in an opponent's hand: with none it draws for {0}
        turn(false, "", "Bargaining Table" + LAND, "p1hand=");
        // Soul Foundry: X is the mana value of the exiled card: 0 for Ornithopter, 3 for Gray Ogre
        turn(false, "", "Soul Foundry|Id:801|Imprinting:802" + LAND, "p0exile=Ornithopter|Id:802|ExiledWith:801");
        turn(true, "", "Soul Foundry|Id:801|Imprinting:802;Swamp", "p0exile=Gray Ogre|Id:802|ExiledWith:801");
        // Puffer Extract for {0}: +0/+0, but "destroy it at the beginning of the next end step"
        turn(false, "", "Puffer Extract;Grizzly Bears|Tapped;Blood Artist|Tapped" + LAND);
        // CR 107.4f: {G/P} can be paid with 2 life; Font of Agonies counts it
        String gale = "Corrosive Gale";
        turn(false, gale, "Font of Agonies" + LAND);
        turn(true, gale, "Swamp|Tapped");
        // with a Forest, 2 life for {G/P} leave the Forest for X = 1, a real play; at 1 life only the {G} is left, for X = 0
        turn(false, gale, "Forest");
        turn(true, gale, "Forest", "p0life=1");
        turn(true, gale, "Forest;Font of Agonies", "p0life=1");
        turn(false, "", "Hex Parasite|Tapped;Font of Agonies" + LAND);   // an ability with {B/P}
        // K'rrik, Son of Yawgmoth: 2 life for each {B}, here of Drana's {X}{B}{B}
        String drana = "Drana, Kalastria Bloodchief|Tapped", krrik = ";K'rrik, Son of Yawgmoth|Tapped";
        turn(false, "", drana + krrik + ";Font of Agonies" + LAND);
        turn(true, "", drana + krrik + LAND);
        turn(true, "", drana + ";Font of Agonies;Swamp;Swamp");
        // life for the target: Terror of the Peaks costs an opponent 3 more, your own costs you nothing (Hill Giant is a free target each time)
        String font = "Mountain;Font of Agonies";
        turn(false, "Enrage", font, "p1battlefield=Terror of the Peaks;Hill Giant");
        turn(true, "Enrage", font + ";Terror of the Peaks|Tapped");
        // CR 702.21a: "Ward - Pay 3 life", not ward {2}
        turn(false, "Enrage", font, "p1battlefield=Sedgemoor Witch;Hill Giant");
        turn(true, "Enrage", font, "p1battlefield=Aegis Sculptor;Hill Giant");
        // the spell goes to your graveyard: a card, but no land card
        turn(false, wastes, "Plains;Quest for Ancient Secrets");
        turn(true, wastes, "Plains;Countryside Crusher|Tapped");
        // cast from your graveyard with flashback: it leaves it, and it isn't cast from your hand
        String again = "p0graveyard=Devil's Play", red = "Mountain;Mountain;Mountain";
        turn(false, "", red + ";Attuned Hunter|Tapped", again);
        turn(false, "", red + ";Vega, the Watcher|Tapped", again);
        turn(true, "", red, again);
        // expend 4 with the four {U} of Mass Manipulation, not with the three of Blue Sun's Zenith
        String four = "Island;Island;Island;Island";
        turn(false, "Mass Manipulation", four + ";Junkblade Bruiser|Tapped");
        turn(true, "Mass Manipulation", four);
        turn(true, "Blue Sun's Zenith", "Island;Island;Island;Junkblade Bruiser|Tapped");
        // only once each turn: Elrond has drawn for Fiery Hellhound; Rings of Brighthearth has no such limit
        afterHellhound(true, "Elrond, Moon-Reader|Tapped");
        afterHellhound(false, "Rings of Brighthearth");
        done();
    }

    /** What the answer costs on a big board (45 permanents of yours, 40 of theirs): atZero with every trigger looked at. */
    static void xZeroSpeed() throws Exception {
        PayAudit.BoardSpec b = new PayAudit.BoardSpec();
        b.hand.clear(); b.bf.clear(); b.oppBf.clear();
        b.commander = null;
        b.hand.add("Enrage");
        for (int i = 0; i < 15; i++) b.bf.addAll(List.of("Mountain", "Grizzly Bears", "Soul Warden"));
        for (int i = 0; i < 20; i++) b.oppBf.addAll(List.of("Hill Giant", "Aegis Sculptor"));
        Throwable[] err = { null };
        double[] ms = new double[2];
        String[] says = { "" };
        Thread t = new Thread(() -> {
            try {
                forge.game.player.Player p = PayAudit.build(b).getPlayers().get(0);
                forge.game.card.Card c = p.getCardsIn(forge.game.zone.ZoneType.Hand).get(0);
                forge.game.spellability.SpellAbility sa = c.getSpellAbilities().get(0);
                sa.setActivatingPlayer(p);
                long t0 = System.nanoTime();
                says[0] = CastWhy.atZero(sa) + " with " + p.getCardsIn(forge.game.zone.ZoneType.Battlefield).size() + " permanents";
                long t1 = System.nanoTime();
                for (int i = 0; i < 200; i++) CastWhy.atZero(sa);
                ms[0] = (t1 - t0) / 1e6;
                ms[1] = (System.nanoTime() - t1) / 200e6;
            } catch (Throwable e) { err[0] = e; }
        }, "Game-XZero");
        t.start();
        t.join();
        System.out.printf("  %s: the first time %.2f ms, then %.3f ms each%n", says[0], ms[0], ms[1]);
        LiveTests.check(err[0] == null, "the board could be judged: " + err[0]);
        LiveTests.check(says[0].equals("NOTHING with 45 permanents"), "every trigger was looked at (nothing stopped the search early): " + says[0]);
        LiveTests.check(ms[1] < 20, "one answer takes less than 20 ms: " + ms[1]);
    }

    // ------------------------------------------------------------------ B. "lethal"

    /** Everything of the opponent attacks (as a band, when it is asked); `blocker` blocks every `blocked` (null: no block). want: words of the stop after blocks, or null for "not lethal". */
    private static JsonObject hit(String title, int life, String want, String blocker, String blocked, String yours, String theirs) throws Exception {
        return hit(title, life, want, blocker == null ? new String[0] : new String[] { blocker + ">" + blocked }, -1, RowsStopsFreshTests::attack, yours, theirs);
    }

    private static JsonObject blockScreen;   // what the page got with the last question for blocks

    /** The same with several blocks ("blocker>blocked"), the life you must have after it (-1: not looked at), what they do, and more lines. */
    private static JsonObject hit(String title, int life, String want, String[] blocks, int after, Function<JsonObject, JsonObject> opp, String yours, String theirs, String... more) throws Exception {
        List<String> lines = new ArrayList<>(List.of("p0life=" + life, "p0hand=Lightning Bolt", "p0battlefield=Mountain" + yours, "p1battlefield=" + theirs));
        lines.addAll(List.of(more));
        blockScreen = null;
        int[] did = { 0 };
        JsonObject[] at = { null };
        Seat s = duel(title + " at " + life + " life", 2, d -> {
            if (ScriptPolicy.str(d, "stop").startsWith("Blocks are set")) at[0] = d.getAsJsonObject("state");
            if (BoardsQaTests.is(d, "block")) blockScreen = d.getAsJsonObject("state");
            if (!BoardsQaTests.is(d, "block") || blocks.length == 0) return null;
            List<Integer> ids = new ArrayList<>();
            did[0] = 0;
            for (String b : blocks) {
                String[] w = b.split(">");
                int n = ids.size();
                for (JsonElement e : d.getAsJsonArray("options"))
                    if (ScriptPolicy.str(e.getAsJsonObject(), "label").matches(w[0] + ".* blocks (" + w[1] + ").*")) ids.add(e.getAsJsonObject().get("id").getAsInt());
                if (ids.size() - n >= w[1].split("[|]").length) did[0]++;
            }
            return BoardsQaTests.pick(d, ids.stream().mapToInt(Integer::intValue).toArray());
        }, d -> !BoardsQaTests.is(d, "attack") && ScriptPolicy.str(d, "prompt").toLowerCase().contains("band") && BoardsQaTests.opt(d, "Benalish Hero") >= 0
                ? BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Benalish Hero"), BoardsQaTests.opt(d, "Moss Kami")) : opp.apply(d), lines.toArray(new String[0]));
        String a = s.first("Blocks are set");
        expect(did[0] == blocks.length, title + ": the block was made");
        if (after >= 0) {
            int left = -99;
            for (JsonElement e : s.lastState.getAsJsonArray("players")) if ("You".equals(ScriptPolicy.str(e.getAsJsonObject(), "name"))) left = e.getAsJsonObject().get("life").getAsInt();
            System.out.println("    life after it: " + left);
            expect(left == after, title + ": you live at " + after + ", not " + left);
        }
        expect(a != null && (want == null ? !a.contains("lethal") : a.contains(want)), title + " at " + life + " life: " + (want == null ? "not lethal" : want) + ": " + s.asks);
        return at[0] == null ? new JsonObject() : at[0];
    }

    /** An attacker, as the page gets it: does it carry this mark? */
    private static boolean marked(JsonObject state, String name, String field) {
        if (state.has("combat")) for (JsonElement e : state.getAsJsonArray("combat")) if (name.equals(ScriptPolicy.str(e.getAsJsonObject(), "name"))) return e.getAsJsonObject().has(field);
        expect(false, name + " isn't in the combat the page gets");
        return false;
    }

    static void lethal() throws Exception {
        String knight = ";White Knight", bears = BoardsQaTests.many("Grizzly Bears", 3), six = "6 unblocked damage at you is lethal";
        // the plain boards must say it
        hit("three Grizzly Bears", 6, six, null, null, "", bears);
        hit("three Grizzly Bears", 7, null, null, null, "", bears);
        hit("Boros Swiftblade, double strike", 2, "2 unblocked damage at you is lethal", null, null, "", "Boros Swiftblade");
        hit("White Knight blocks Hill Giant, three Grizzly Bears come through", 6, six, "White Knight", "Hill Giant", knight, "Hill Giant;" + bears);
        // the first strike changes what comes after it
        hit("White Knight blocks Goblin King, three Raging Goblins come through", 6, null, "White Knight", "Goblin King", knight, "Goblin King;" + BoardsQaTests.many("Raging Goblin", 3));
        hit("Phyrexian Crusader blocks Colossal Dreadmaw", 4, null, "Phyrexian Crusader", "Colossal Dreadmaw", ";Phyrexian Crusader", "Colossal Dreadmaw");
        hit("Glissa blocks Blade Historian, who gives double strike", 12, null, "Glissa", "Blade Historian", ";Glissa, the Traitor", "Blade Historian;" + bears);
        hit("the same, the first hits are enough", 6, six, "Glissa", "Blade Historian", ";Glissa, the Traitor", "Blade Historian;" + bears);
        hit("White Knight blocks Goblin Piker, Crusader of Odric counts creatures", 2, null, "White Knight", "Goblin Piker", knight, "Goblin Piker;Crusader of Odric");
        hit("White Knight blocks Goblin Piker, your Blood Artist gains you 1", 2, null, "White Knight", "Goblin Piker", knight + ";Blood Artist", "Goblin Piker;Grizzly Bears");
        hit("Knight of Meadowgrain blocks Goblin Piker, first strike and lifelink", 2, null, "Knight of Meadowgrain", "Goblin Piker", ";Knight of Meadowgrain", "Goblin Piker;Grizzly Bears");
        // your life, a size or who has an attacker changes with the first-strike damage: you live
        String[] none = {};
        hit("Gavony Ironwright at 5 life or less", 6, null, new String[] { "Grizzly Bears>Colossal Dreadmaw" }, 4, RowsStopsFreshTests::attack, ";Gavony Ironwright;Grizzly Bears", "White Knight;Colossal Dreadmaw");
        hit("Malignus is half your life", 4, null, none, 1, RowsStopsFreshTests::attack, "", "White Knight;Malignus");
        hit("your Tarmogoyf grows", 3, null, new String[] { "Tarmogoyf>Moss Kami", "Grizzly Bears>White Knight" }, 1, RowsStopsFreshTests::attack, ";Tarmogoyf;Grizzly Bears", "White Knight;Moss Kami", "p0graveyard=Island");
        Function<JsonObject, JsonObject> cast = HuntStopsTests.casts("Sower of Temptation>Craw Wurm");
        hit("Sower of Temptation dies first and your Craw Wurm goes home", 6, null, new String[] { "Skyhunter Patrol>Sower of Temptation" }, 6, d -> BoardsQaTests.is(d, "attack") ? attack(d) : cast.apply(d),
                ";Skyhunter Patrol;Craw Wurm", "Island;Island;Island;Island;Fervor", "p1hand=Sower of Temptation");
        // a first striker, and nothing that changes: it is said
        hit("White Knight and Grizzly Bears come through", 4, "4 unblocked damage at you is lethal", null, null, "", "White Knight;Grizzly Bears");
        hit("White Knight and Grizzly Bears with Glorious Anthem", 6, six, null, null, "", "White Knight;Grizzly Bears;Glorious Anthem");
        done();
    }

    /** Several attackers and one blocker: it takes its lethal damage once, from all of them together. */
    static void shared() throws Exception {
        String guard = ";Palace Guard", two = "Moss Kami;Moss Kami";
        hit("Palace Guard blocks two tramplers", 6, "6 damage at you is lethal (6 trample)", "Palace Guard", "Moss Kami", guard, two);
        hit("Palace Guard blocks two tramplers", 7, null, "Palace Guard", "Moss Kami", guard, two);
        hit("Palace Guard blocks a trampler and Hill Giant", 4, "4 damage at you is lethal (4 trample)", "Palace Guard", "Moss Kami|Hill Giant", guard, "Moss Kami;Hill Giant");
        hit("Palace Guard blocks a trampler and Hill Giant", 5, null, "Palace Guard", "Moss Kami|Hill Giant", guard, "Moss Kami;Hill Giant");
        JsonObject s = hit("Giant Spider blocks a band", 2, "2 damage at you is lethal (2 trample)", "Giant Spider", "Moss Kami", ";Giant Spider", "Moss Kami;Benalish Hero");
        expect(marked(s, "Moss Kami", "band"), "Moss Kami attacked in a band");
        hit("Giant Spider blocks a band", 3, null, "Giant Spider", "Moss Kami", ";Giant Spider", "Moss Kami;Benalish Hero");
        // you divide the damage when your blocker has banding: nothing needs to come through
        hit("Benalish Hero blocks a trampler", 4, null, "Benalish Hero", "Moss Kami", ";Benalish Hero", "Moss Kami");
        hit("Grizzly Bears block a trampler", 3, "3 damage at you is lethal (3 trample)", "Grizzly Bears", "Moss Kami", ";Grizzly Bears", "Moss Kami");
        done();
    }

    /** "You may have it assign its combat damage as though it weren't blocked." */
    static void asUnblocked() throws Exception {
        JsonObject s = hit("Palace Guard blocks Thorn Elemental", 7, "7 damage at you is lethal", "Palace Guard", "Thorn Elemental", ";Palace Guard", "Thorn Elemental;Hill Giant|Tapped");
        expect(marked(s, "Thorn Elemental", "asUnblocked"), "the page is told that blocking Thorn Elemental doesn't help");
        hit("Palace Guard blocks Thorn Elemental", 8, null, "Palace Guard", "Thorn Elemental", ";Palace Guard", "Thorn Elemental");
        hit("Benalish Hero blocks Thorn Elemental: you divide its damage", 7, null, "Benalish Hero", "Thorn Elemental", ";Benalish Hero", "Thorn Elemental");
        hit("Palace Guard blocks Butcher Orgg, who divides its damage", 6, "6 damage at you is lethal", "Palace Guard", "Butcher Orgg", ";Palace Guard", "Butcher Orgg");
        s = hit("Palace Guard blocks Craw Wurm", 1, null, "Palace Guard", "Craw Wurm", ";Palace Guard", "Craw Wurm");
        expect(!marked(s, "Craw Wurm", "asUnblocked"), "Craw Wurm has no such mark");
        done();
    }

    /** 21 commander damage at 40 life: deadly with Platinum Emperion, not with Platinum Angel; the page is told the same. */
    static void commander() throws Exception {
        for (String mine : new String[] { "", ";Platinum Emperion|Tapped", ";Platinum Angel|Tapped", ";The Golden Throne", ";Liliana's Other Contract", ";Forest" }) {   // Forest: White Knight and Grizzly Bears at 4 life instead
            boolean plain = mine.equals(";Forest");
            JsonObject[] at = { null };
            boolean kills = !mine.contains("Angel") && !mine.contains("Contract");   // (The Golden Throne sets your life once: the 21 are still there)
            Seat you = new Seat("{}", safe(d -> {
                if (ScriptPolicy.str(d, "stop").startsWith("Blocks are set")) at[0] = d.getAsJsonObject("state");
                return null;
            }));
            JsonObject r = LiveGame.play(LiveTests.decksDir(), List.of(new LiveGame.Seat("You", LiveTests.MUTANT_MENACE, LiveTests.connect(you)), new LiveGame.Seat("Opponent", LiveTests.FANTASTIC_FOUR, LiveTests.connect(new Bot(safe(RowsStopsFreshTests::attack))))),
                    7, List.of("turn=2", "activeplayer=p1", "activephase=MAIN1", "removesummoningsickness=true", "p0life=" + (plain ? 4 : 40), "p1life=40", "p0hand=Lightning Bolt", "p0library=" + BoardsQaTests.many("Craw Wurm", 9), "p1library=" + BoardsQaTests.many("Craw Wurm", 9),
                            "p0command=Kinnan, Bonder Prodigy|IsCommander", "p0battlefield=Mountain" + mine, plain ? "p1command=Mister Fantastic|IsCommander" : "p1exile=", "p1hand=", plain ? "p1battlefield=White Knight;Grizzly Bears;Island" : "p1battlefield=Mister Fantastic|IsCommander|Counters:P1P1=21;Island"),
                    forge.game.GameType.Commander, 2, 60, Shortcuts.Options.OFF, AiStyles.Setup.NONE, null);
            Thread.sleep(150);
            String title = plain ? "White Knight and Grizzly Bears in Commander" : "21 commander damage" + mine.replace(";", " with ");
            if (!"null".equals(String.valueOf(r.get("timedOut"))) && r.get("timedOut").getAsBoolean()) expect(false, "a game ran into its time limit: " + title);
            you.show(title);
            String a = you.first("Blocks are set");
            expect(a != null && a.contains(plain ? "4 unblocked damage at you is lethal" : kills ? "commander damage)" : "Blocks are set") && a.contains("lethal") == kills, title + ": " + (kills ? "" : "not ") + "lethal: " + you.asks);
            JsonObject me = null;
            if (at[0] != null) for (JsonElement e : at[0].getAsJsonArray("players")) if ("You".equals(ScriptPolicy.str(e.getAsJsonObject(), "name"))) me = e.getAsJsonObject();
            expect(me != null && me.has("commanderDamageKills") == kills, title + ": commanderDamageKills " + (kills ? "is sent" : "is left out"));
            expect(me != null && me.has("commanderDamageNotSure") != kills, title + ": commanderDamageNotSure " + (kills ? "is left out" : "is sent"));
            expect(me != null && me.has("savedOnce") == (mine.contains("Throne") || mine.contains("Contract")), title + ": savedOnce: " + (me == null ? null : me.get("savedOnce")));
            String lost = "you are still in the game";   // the turn is played on: what really happens
            for (JsonElement e : r.getAsJsonArray("eliminated")) if ("You".equals(ScriptPolicy.str(e.getAsJsonObject(), "player"))) lost = ScriptPolicy.str(e.getAsJsonObject(), "reason");
            System.out.println("    after it: " + lost);
            expect(lost.equals(plain ? "LifeReachedZero" : kills ? "CommanderDamage" : "you are still in the game"), title + ": after the damage: " + lost);
        }
        done();
    }

    /** The player as the page gets it. */
    private static JsonObject me(JsonObject state) {
        if (state != null && state.has("players")) for (JsonElement e : state.getAsJsonArray("players")) if ("You".equals(ScriptPolicy.str(e.getAsJsonObject(), "name"))) return e.getAsJsonObject();
        return new JsonObject();
    }

    /** Team battle, one life total: `attackers` attack your teammate, who blocks the first with `blocker` (null: no block). */
    private static void team(String title, int life, String want, String ally, String blocker, String attackers) throws Exception {
        List<String> b = new ArrayList<>(List.of("turn=2", "activeplayer=p2", "activephase=MAIN1", "removesummoningsickness=true", "p0hand=Lightning Bolt", "p0battlefield=Mountain", "p1battlefield=Mountain" + ally,
                "p2battlefield=Mountain;" + attackers, "p3battlefield=Mountain"));
        for (int i = 0; i < 4; i++) { b.add("p" + i + "life=" + (i < 2 ? life : 30)); if (i > 0) b.add("p" + i + "hand="); b.add("p" + i + "library=" + BoardsQaTests.many("Craw Wurm", 9)); }
        Seat you = new Seat("{}", safe(d -> null));
        boolean[] did = { blocker == null };
        List<Function<JsonObject, JsonObject>> brains = List.of(d -> {
            if (blocker == null || !BoardsQaTests.is(d, "block")) return null;
            for (JsonElement e : d.getAsJsonArray("options")) if (ScriptPolicy.str(e.getAsJsonObject(), "label").startsWith(blocker)) { did[0] = true; return BoardsQaTests.pick(d, e.getAsJsonObject().get("id").getAsInt()); }
            return null;
        }, d -> BoardsQaTests.is(d, "attack") ? all(d, "attacks Ally") : null, d -> null);
        List<LiveGame.Seat> seats = new ArrayList<>(List.of(new LiveGame.Seat("You", "mono-green.dck", LiveTests.connect(you))));
        String[] names = { "Ally", "Rival1", "Rival2" };
        for (int i = 0; i < 3; i++) seats.add(new LiveGame.Seat(names[i], i == 1 ? "mono-green.dck" : "mono-red.dck", LiveTests.connect(new Bot(safe(brains.get(i))))));
        JsonObject r = LiveGame.play(LiveTests.decksDir(), seats, 7, b, forge.game.GameType.Constructed, 2, 60, Shortcuts.Options.OFF, AiStyles.Setup.NONE, new Formats.Spec("constructed", "team", 0, "random", "random"));
        Thread.sleep(150);
        if (!"null".equals(String.valueOf(r.get("timedOut"))) && r.get("timedOut").getAsBoolean()) expect(false, "a game ran into its time limit: " + title);
        you.show(title + " at " + life + " shared life");
        String a = you.first("Blocks are set");
        expect(did[0], title + ": your teammate blocked");
        expect(a != null && (want == null ? !a.contains("lethal") : a.contains(want)), title + " at " + life + ": " + (want == null ? "not lethal" : want) + ": " + you.asks);
    }

    /** One board for each kind of doubt, and the same card where it can't matter. */
    static void doubts() throws Exception {
        String[] none = {};
        String three = "3 unblocked damage at you is lethal";
        // something else happens instead of losing
        for (String save : new String[] { ";Exquisite Archangel|Tapped", ";The Golden Throne" }) {
            JsonObject s = hit("Hill Giant and your " + save.substring(1), 3, null, none, -1, RowsStopsFreshTests::attack, save, "Hill Giant");
            expect(me(s).has("cantLoseLife"), "the page is told that no damage is sure to kill you: " + save);
            expect(me(s).has("savedOnce"), "and that it helps only once: " + save);
            hit("Glistener Elf at 9 poison and your " + save.substring(1), 30, "1 poison at you is lethal", none, -1, RowsStopsFreshTests::attack, save, "Glistener Elf", "p0counters=POISON=9");
        }
        JsonObject s = hit("Hill Giant and the opponent's Exquisite Archangel", 3, three, none, -1, RowsStopsFreshTests::attack, "", "Hill Giant;Exquisite Archangel|Tapped");
        expect(me(s).has("life") && !me(s).has("cantLoseLife") && !me(s).has("savedOnce"), "it saves only its controller");
        s = hit("Hill Giant and your Platinum Angel", 3, null, none, -1, RowsStopsFreshTests::attack, ";Platinum Angel|Tapped", "Hill Giant");
        expect(me(s).has("cantLoseLife") && !me(s).has("savedOnce"), "Platinum Angel isn't used up");
        hit("Glistener Elf at 9 poison and your Platinum Angel", 30, null, none, -1, RowsStopsFreshTests::attack, ";Platinum Angel|Tapped", "Glistener Elf", "p0counters=POISON=9");
        // another creature takes the damage of unblocked creatures
        hit("Hill Giant and your Veteran Bodyguard", 3, null, none, 3, RowsStopsFreshTests::attack, ";Veteran Bodyguard", "Hill Giant");
        JsonObject giant = null;
        if (blockScreen != null) for (JsonElement e : blockScreen.getAsJsonArray("combat")) giant = e.getAsJsonObject();
        expect(giant != null && giant.has("hits") && "[[3,3,0]]".equals(giant.get("hits").toString()), "while you choose blocks the page is told that none of it is sure: " + (giant == null ? "no block question" : giant.get("hits")));
        hit("Hill Giant and your tapped Veteran Bodyguard", 3, three, none, -1, RowsStopsFreshTests::attack, ";Veteran Bodyguard|Tapped", "Hill Giant");
        // a teammate who shares your life
        team("Moss Kami attacks your teammate, Palace Guard blocks", 2, null, ";Palace Guard", "Palace Guard", "Moss Kami");
        team("Moss Kami attacks your teammate, Palace Guard blocks", 1, "1 damage at your team is lethal (1 trample)", ";Palace Guard", "Palace Guard", "Moss Kami");
        team("Moss Kami attacks your teammate, Child of Night with lifelink blocks", 4, null, ";Child of Night", "Child of Night", "Moss Kami");
        team("Hill Giant attacks your teammate, who doesn't block", 3, "3 unblocked damage at your team is lethal", ";Palace Guard", null, "Hill Giant");
        done();
    }
}
