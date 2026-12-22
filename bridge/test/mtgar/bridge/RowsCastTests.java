package mtgar.bridge;

import static mtgar.bridge.LiveTests.check;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * 0.3.3 checklist rows: casting and cost questions. Each entry of TESTS: name, "always" or "named" (runs only when named).
 *   rowsCastWords       the wording functions, no game (CA-6, CA-11b, CA-14, CA-15, CA-18, CA-21, CA-24, CA-25, CO-20, CO-24, A44, B82, B93)
 *   rowsCastSacrifice   CA-3: emerge / offering, Cancel at the sacrifice takes the cast back; paid, it works
 *   rowsCastRetrace     CA-4: retrace and jump-start never ask whether to pay their discard; a kicker is still a choice
 *   rowsCastModes       CA-6, CA-6b, A43: tiers with name and price, escalate's price, modes that can't be paid
 *   rowsCastGift        CA-11b, CA-11c: what the gift is; splice says its cost and can be cancelled or declined
 *   rowsCastOnce        CA-13: rebound and Isochron Scepter ask once, miracle says what it asks; a real "may" still asks
 *   rowsCastRetarget    CA-14, CA-15: shares of divided damage, "Done: keep ..."
 *   rowsCastCasualty    CA-16: Cancel at "Choose X for Casualty"
 *   rowsCastGraveyard   CA-18, D35: Overlord of the Balemurk, Invasion of Ikoria
 *   rowsCastAssist      CA-10b, CA-21, D59, D60, D61
 *   rowsCastAssistLeft  CA-21: the caster of an assist spell concedes at the question who helps, or at their own payment
 *   rowsCastLabels      CA-24, CO-20, CA-25, CA-26
 *   rowsCastCommanders  PC-23, CO-24
 *   rowsCastTotals      A25, A28, A29, PC-10b
 *   rowsCastFlagbearer  E-6: an opponent's Flagbearer is the only target offered, and named; the cases where it isn't
 *   rowsCastStackText   F-2, F-20: Exsanguinate, Villainous Wrath, Coveted Jewel on the stack; no sentence is said twice
 *   rowsCastTheyChoose  K-11: Volcanic Offering: the opponent who chooses a target has no Cancel, and a wrong answer only asks again
 *   rowsCastOffers      CA-2b, B82, B93, PC-21
 */
final class RowsCastTests {
    private RowsCastTests() {}

    static final String[][] TESTS = {
        {"rowsCastWords", "always"}, {"rowsCastSacrifice", "always"}, {"rowsCastRetrace", "always"}, {"rowsCastModes", "always"},
        {"rowsCastGift", "always"}, {"rowsCastOnce", "always"}, {"rowsCastRetarget", "always"}, {"rowsCastCasualty", "always"},
        {"rowsCastGraveyard", "always"}, {"rowsCastAssist", "always"}, {"rowsCastAssistLeft", "always"}, {"rowsCastLabels", "always"}, {"rowsCastCommanders", "always"},
        {"rowsCastTotals", "always"}, {"rowsCastOffers", "always"}, {"rowsCastFlagbearer", "always"},
        {"rowsCastStackText", "always"}, {"rowsCastTheyChoose", "always"},
    };

    static void run(String name) throws Exception {
        red = 0;
        play(name);
        check(red == 0, red + " check(s) marked WRONG above");   // every check is shown in one run, and one wrong check fails the test
    }

    private static void play(String name) throws Exception {
        switch (name) {
            case "rowsCastWords" -> words();
            case "rowsCastSacrifice" -> sacrifice();
            case "rowsCastRetrace" -> retrace();
            case "rowsCastModes" -> modes();
            case "rowsCastGift" -> gift();
            case "rowsCastOnce" -> once();
            case "rowsCastRetarget" -> retarget();
            case "rowsCastCasualty" -> casualty();
            case "rowsCastGraveyard" -> graveyard();
            case "rowsCastAssist" -> assist();
            case "rowsCastAssistLeft" -> assistLeft();
            case "rowsCastLabels" -> labels();
            case "rowsCastCommanders" -> commanders();
            case "rowsCastTotals" -> totals();
            case "rowsCastOffers" -> offers();
            case "rowsCastFlagbearer" -> flagbearer();
            case "rowsCastStackText" -> { stackText(); saidOnce(); }
            case "rowsCastTheyChoose" -> theyChoose();
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }

    // ------------------------------------------------------------------ boards

    static String s(JsonObject o, String k) { return ScriptPolicy.str(o, k); }

    /** ROWS_SOFT=1: the questions of a board with a wrong check are not printed (ROWS_DUMP=1: they are). */
    static final boolean SOFT = "1".equals(System.getenv("ROWS_SOFT"));
    static int red;
    /** Every check is printed and the test goes on to the next board; run() fails it at the end if one was wrong. */
    static void verify(boolean good, String what) {
        if (!good) red++;
        System.out.println("  " + (good ? "ok " : "WRONG: ") + what);
    }

    /**
     * One seat: acts "kind|label" (several labels: "a^b"; NONE, CANCEL, CONCEDE) wait for a question of that kind ("*" = any but priority) that offers
     * them; anything else gets the script's default answer. "priority|PASS" = pass while something is on the stack. You play with
     * the app's smart stops (hold = the Hold button stays on). With no acts left, You concede at the next empty-stack
     * priority; every seat concedes after 90 questions or on turn 6, so no game can hang.
     */
    static final class Seat extends ScriptPolicy {
        final Deque<String> acts;
        final boolean you;
        boolean hold;
        final List<JsonObject> asked = new ArrayList<>();
        Seat(boolean you, List<String> acts) { super(List.of()); this.you = you; this.acts = new ArrayDeque<>(acts); }

        @Override
        public synchronized JsonObject onMessage(JsonObject m) {
            JsonObject r = super.onMessage(m);
            if (r != null && you && !r.has("concede")) {
                JsonObject stops = new JsonObject();
                stops.addProperty("enabled", true);
                stops.addProperty("oppPace", "off");
                stops.addProperty("autoEndTurn", false);
                if (hold) stops.addProperty("hold", true);
                r.add("smartStops", stops);
            }
            return r;
        }

        @Override
        protected JsonObject decide(JsonObject d) {
            asked.add(d);
            String kind = s(d, "kind"), prompt = s(d, "prompt");
            if (prompt.contains("coin toss")) { int i = find(d, you ? "Play" : "Draw"); return choose(d, List.of(Math.max(i, 0))); }
            JsonObject st = d.has("state") && d.get("state").isJsonObject() ? d.getAsJsonObject("state") : null;
            int turn = st != null && st.has("turn") ? st.get("turn").getAsInt() : 0;
            if (kind.equals("mulligan") || turn < 1) return super.decide(d);
            boolean empty = !st.has("stack") || st.getAsJsonArray("stack").isEmpty();
            while ("priority|PASS".equals(acts.peek()) || String.valueOf(acts.peek()).matches("T\\d+:priority\\|PASS")) {
                if (kind.equals("priority") && !empty) return choose(d, List.of(0));
                acts.poll();
            }
            String act = acts.peek();
            if (asked.size() > 90 || turn >= 6 || (you && act == null && kind.equals("priority") && empty)) return BoardsQaTests.concede();
            if (act == null) return super.decide(d);
            String k = act.substring(0, act.indexOf('|')), v = act.substring(act.indexOf('|') + 1);
            if (k.matches("T\\d+:.*")) { if (turn < Integer.parseInt(k.substring(1, k.indexOf(':')))) return super.decide(d); k = k.substring(k.indexOf(':') + 1); }
            if (k.equals("*") ? kind.equals("priority") : !k.equals(kind)) return super.decide(d);
            if (v.equals("CONCEDE")) { acts.poll(); return BoardsQaTests.concede(); }
            if (v.equals("NONE")) { acts.poll(); return choose(d, List.of()); }
            if (v.equals("BAD")) { acts.poll(); return choose(d, List.of(99)); }   // an option that isn't there (an old page, a bad client)
            if (kind.equals("number") && v.matches("\\d+") && openEnded(d)) {   // X is typed: there is no "3" to pick
                acts.poll();
                JsonObject r = new JsonObject();
                r.addProperty("seq", d.get("seq").getAsInt());
                r.addProperty("number", Integer.parseInt(v));
                return r;
            }
            List<Integer> ids = new ArrayList<>();
            if (v.equals("CANCEL")) {
                for (JsonElement e : d.getAsJsonArray("options")) if ("cancel".equals(s(e.getAsJsonObject(), "button"))) ids.add(e.getAsJsonObject().get("id").getAsInt());
                if (ids.isEmpty()) return super.decide(d);
            } else for (String w : v.split("\\^")) {
                int i = find(d, w, ids);
                if (i < 0) return super.decide(d);
                ids.add(i);
            }
            acts.poll();
            return choose(d, ids);
        }

        static int find(JsonObject d, String w) { return find(d, w, List.of()); }
        static int find(JsonObject d, String w, List<Integer> not) {
            for (int pass = 0; pass < 2; pass++) for (JsonElement e : d.getAsJsonArray("options")) {
                String l = s(e.getAsJsonObject(), "label");
                int id = e.getAsJsonObject().get("id").getAsInt();
                if (!not.contains(id) && (pass == 0 ? l.equals(w) : l.contains(w))) return id;
            }
            return -1;
        }
    }

    /** A played board: what You (and the opponent) were asked and told, and the last board. */
    record Game(String name, Seat you, Seat opp) {
        List<JsonObject> msgs() { synchronized (you.received()) { return new ArrayList<>(you.received()); } }

        /** Your questions of this kind ("" = any but priority) whose prompt contains the text. */
        List<JsonObject> qs(String kind, String text) { return qs(you, kind, text); }
        static List<JsonObject> qs(Seat s, String kind, String text) {
            List<JsonObject> out = new ArrayList<>();
            for (JsonObject d : s.asked) if ((kind.isEmpty() ? !"priority".equals(s(d, "kind")) : kind.equals(s(d, "kind"))) && s(d, "prompt").contains(text)) out.add(d);
            return out;
        }
        JsonObject q(String kind, String text) {
            List<JsonObject> l = qs(kind, text);
            if (l.isEmpty()) dump();
            verify(!l.isEmpty(), name + ": asked \"" + text + "\" (" + kind + ")");
            if (l.isEmpty()) { JsonObject none = new JsonObject(); none.add("options", new JsonArray()); return none; }
            return l.get(0);
        }
        void never(String kind, String text) {
            List<JsonObject> l = qs(kind, text);
            if (!l.isEmpty()) dump();
            verify(l.isEmpty(), name + ": never asked \"" + text + "\"");
        }
        boolean told(String text) { for (JsonObject m : msgs()) if (!"decision".equals(s(m, "type")) && !m.has("state") && m.toString().contains(text)) return true; return false; }

        /** Everything the stack said to this seat during the game. */
        String stackTexts(Seat seat) {
            java.util.Set<String> out = new java.util.LinkedHashSet<>();
            List<JsonObject> all;
            synchronized (seat.received()) { all = new ArrayList<>(seat.received()); }
            for (JsonObject m : all) {
                JsonObject st = m.has("state") && m.get("state").isJsonObject() ? m.getAsJsonObject("state") : null;
                if (st != null && st.has("stack")) for (JsonElement e : st.getAsJsonArray("stack")) out.add(s(e.getAsJsonObject(), "text"));
            }
            return out.toString();
        }

        /** Names in a player's zone in the last state of the running game. */
        List<String> zone(String player, String zone) {
            JsonObject last = null;
            for (JsonObject m : msgs()) if (m.has("state") && !"gameOver".equals(s(m, "type")) && LiveTests.playerIn(m, player) != null) last = m;
            List<String> out = new ArrayList<>();
            if (last != null && LiveTests.playerIn(last, player).has(zone))
                for (JsonElement e : LiveTests.playerIn(last, player).getAsJsonArray(zone)) out.add(s(e.getAsJsonObject(), "name") + (e.getAsJsonObject().has("tapped") && e.getAsJsonObject().get("tapped").getAsBoolean() ? "(T)" : ""));
            return out;
        }
        void ok(boolean good, String what) { if (!good) dump(); verify(good, name + ": " + what); }
        void used() { ok(you.acts.isEmpty() && (opp == null || opp.acts.isEmpty()), "every scripted answer was used, left: " + you.acts + (opp == null ? "" : " / " + opp.acts)); }
        void dump() {
            if (SOFT && System.getenv("ROWS_DUMP") == null) return;
            System.out.println("  ---- " + name);
            for (Seat x : new Seat[] { you, opp }) if (x != null) for (JsonObject d : x.asked)
                System.out.println("  " + (x == you ? "" : "OPP ") + s(d, "kind") + ": " + s(d, "prompt").replace("\n", " / ") + "  " + labelsOf(d));
            for (JsonObject m : msgs()) if (List.of("notice", "error", "message").contains(s(m, "type"))) System.out.println("  <" + s(m, "type") + "> " + m);
        }
    }

    static List<String> labelsOf(JsonObject d) { return MechanicsQaTests.labels(d); }
    /** The first option with this text in its label, or null. */
    static JsonObject option(JsonObject d, String label) {
        for (JsonElement e : d.getAsJsonArray("options")) if (s(e.getAsJsonObject(), "label").contains(label)) return e.getAsJsonObject();
        return null;
    }
    /** Is there an option with each of these texts? (Asked before "it isn't marked": what isn't offered has no mark either.) */
    static boolean offered(JsonObject d, String... labels) {
        for (String l : labels) if (option(d, l) == null) return false;
        return true;
    }
    /** Is there a button of this kind with exactly this label? */
    static boolean button(JsonObject d, String kind, String label) {
        for (JsonElement e : d.getAsJsonArray("options")) if (label.equals(s(e.getAsJsonObject(), "label")) && kind.equals(s(e.getAsJsonObject(), "button"))) return true;
        return false;
    }

    /** "4 Mountain;Sol Ring" -> "Mountain;Mountain;Mountain;Mountain;Sol Ring". */
    private static String cards(String v) {
        List<String> out = new ArrayList<>();
        for (String c : v.split(";")) {
            var m = java.util.regex.Pattern.compile("^(\\d+) (.+)$").matcher(c.trim());
            if (m.matches()) for (int i = 0; i < Integer.parseInt(m.group(1)); i++) out.add(m.group(2)); else out.add(c.trim());
        }
        return String.join(";", out);
    }

    /** board: "hand=..", "bf=..", "gy=..", "lib=..", "life=..", "cz=.."; "o" in front for the opponent; "ai"; "cmd". Your turn 1, main phase. */
    static Game play(String name, String board, List<String> you, String... opp) throws Exception {
        List<String> sc = new ArrayList<>(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true"));
        boolean ai = false, cmd = false, hold = false;
        java.util.Map<String, String> z = new java.util.LinkedHashMap<>();
        for (String d : new String[] { "life=20", "olife=20", "hand=", "ohand=", "bf=", "obf=Mountain", "lib=Island;Swamp;Forest;Mountain;Plains;Island;Swamp;Forest", "olib=8 Plains", "gy=", "ogy=" })
            z.put(d.substring(0, d.indexOf('=')), d.substring(d.indexOf('=') + 1));
        for (String l : board.split("\\n|,,")) {
            l = l.trim();
            if (l.isEmpty()) continue;
            if (l.equals("ai")) { ai = true; continue; }
            if (l.equals("cmd")) { cmd = true; continue; }
            if (l.equals("hold")) { hold = true; continue; }
            z.put(l.substring(0, l.indexOf('=')), l.substring(l.indexOf('=') + 1));
        }
        for (var e : z.entrySet()) {
            boolean o = e.getKey().startsWith("o");
            String k = o ? e.getKey().substring(1) : e.getKey();
            String full = switch (k) { case "bf" -> "battlefield"; case "gy" -> "graveyard"; case "lib" -> "library"; case "cz" -> "command"; default -> k; };
            sc.add((o ? "p1" : "p0") + full + "=" + (k.equals("life") ? e.getValue() : cards(e.getValue())));
        }
        Seat me = new Seat(true, you), them = ai ? null : new Seat(false, List.of(opp));
        me.hold = hold;
        List<LiveGame.Seat> seats = new ArrayList<>();
        seats.add(new LiveGame.Seat("You", cmd ? LiveTests.MUTANT_MENACE : "mono-green.dck", LiveTests.connect(me)));
        seats.add(new LiveGame.Seat("Opponent", cmd ? LiveTests.FANTASTIC_FOUR : "mono-red.dck", them == null ? null : LiveTests.connect(them)));
        LiveGame.play(LiveTests.decksDir(), seats, 42, sc, cmd ? forge.game.GameType.Commander : forge.game.GameType.Constructed, 0, 45);
        Thread.sleep(150);
        return new Game(name, me, them);
    }

    // ------------------------------------------------------------------ words

    private static void same(String what, Object got, Object want) { verify(java.util.Objects.equals(got, want), what + ": " + got); }

    private static JsonObject opt(String label, String... kv) {
        JsonObject o = new JsonObject();
        o.addProperty("label", label);
        for (int i = 0; i < kv.length; i += 2) o.addProperty(kv[i], kv[i + 1]);
        return o;
    }

    static void words() {
        same("a tier", CastQuestions.modeLabel("Vincent's Limit Break: 7/2.", "7/2.", "Hellmasker", "{3}"), "Vincent's Limit Break: Hellmasker: 7/2. (+{3})");
        same("a Spree mode has no name", CastQuestions.modeLabel("Three Steps Ahead: Counter target spell.", "Counter target spell.", null, "{1}{U}"), "Three Steps Ahead: Counter target spell. (+{1}{U})");
        same("gift", CastQuestions.giftWords("a tapped Fish"), "Promise Gift \u2013 an opponent gets a tapped Fish");
        same("gift", CastQuestions.giftWords("an extra turn"), "Promise Gift \u2013 an opponent takes an extra turn");
        // divided damage
        List<CastQuestions.Old> old = List.of(new CastQuestions.Old(null, 3), new CastQuestions.Old(null, 1));
        same("two different shares, two labels", CastQuestions.shareLabels(List.of(3, 1), old).size(), 2);
        same("two equal shares, one", CastQuestions.shareLabels(List.of(1, 1), old).size(), 1);
        // graveyard
        same("Overlord", CastQuestions.zoneWords(true, "your graveyard", "Hand", 1), "Return a card from your graveyard to your hand? 1 card fits.");
        same("battlefield", CastQuestions.zoneWords(false, "your graveyard", "Battlefield", 3), "Put cards from your graveyard onto the battlefield? 3 cards fit.");
        same("any graveyard", CastQuestions.zoneWords(true, "a graveyard", "Hand", 2), "Return a card from a graveyard to its owner's hand? 2 cards fit.");
        same("no words for it: Forge's question", CastQuestions.zoneWords(true, "exile", "Sideboard", 2), null);
        // assist
        same("assist", BridgeController.assistQuestion("Alice", "Huddle Up", 2), "Alice is casting Huddle Up. How much of its cost will you pay? (up to {2})");
        // the colour of a commander
        same("one colour", CastQuestions.coloursNote(new int[] { 0, 0, 1, 0, 0 }), " Your deck also needs black (1 card).");
        same("most first", CastQuestions.coloursNote(new int[] { 0, 0, 3, 0, 12 }), " Your deck also needs green (12 cards) and black (3 cards).");
        same("nothing missing: no hint", CastQuestions.coloursNote(new int[5]), "");
        // keyword reminders
        same("emerge", CastQuestions.withoutReminder(null, "Elder Deep-Fiend - (Emerge)\nPay Mana Cost: {5}{U}{U}"), "Elder Deep-Fiend - Cast with emerge\nPay Mana Cost: {5}{U}{U}");
        same("web-slinging", CastQuestions.withoutReminder(null, "Spider-Man - As an additional cost to cast this spell, return a Creature.tapped you control to its owner's hand."),
                "Spider-Man - Cast with web-slinging: return a tapped creature you control to its owner's hand.");
        same("other text is left alone", CastQuestions.withoutReminder(null, "Bolt - Select any target"), "Bolt - Select any target");
        // labels
        final String cant = " (Forge thinks you can't pay for this yet)";
        JsonArray l = new JsonArray();
        l.add(opt("Cast Burst Lightning - it deals 2", "cost", "{R}")); l.add(opt("Cast Burst Lightning - it deals 2" + cant, "cost", "{0}")); l.add(opt("Cast Opt", "cost", "{U}"));
        l.add(opt("Cast Bears - instead pay", "cost", "{5}", "grantedBy", "Fist of Suns")); l.add(opt("Cast Bears - instead pay", "cost", "{5}", "grantedBy", "Jodah"));
        l.add(opt("Tap Forest")); l.add(opt("Tap Forest"));
        CastQuestions.priceLabels(l, cant);
        List<String> got = new ArrayList<>();
        for (JsonElement e : l) got.add(s(e.getAsJsonObject(), "label"));
        same("labels", got, List.of("Cast Burst Lightning - it deals 2 ({R})", "Cast Burst Lightning - it deals 2 (free)" + cant, "Cast Opt",
                "Cast Bears - instead pay (Fist of Suns)", "Cast Bears - instead pay (Jodah)", "Tap Forest", "Tap Forest"));
        // CA-18: Forge's "Cancel Search?" is known by its words, for any number
        same("Cancel Search?", List.of(CastQuestions.cancelSearch("Cancel Search? Up to 1 more card(s) can be selected."), CastQuestions.cancelSearch("Cancel Search? Up to 12 more card(s) can be selected."),
                CastQuestions.cancelSearch("Search your graveyard?"), CastQuestions.cancelSearch(null)), List.of(true, true, false, false));
        // A44
        same("-1 / -1", List.of(CastQuestions.range(-1, -1, 4)[0], CastQuestions.range(-1, -1, 4)[1]), List.of(0, 4));
        same("1 / 2", List.of(CastQuestions.range(1, 2, 4)[0], CastQuestions.range(1, 2, 4)[1]), List.of(1, 2));
        // B82, B93
        String[][] costs = { { "PayLife<1> Sac<1/Creature.Other/another creature>", "true" }, { "T PayLife<1> Sac<1/CARDNAME>", "false" }, { "Sac<1/Creature> PayLife<2>", "true" },   // Forge pays the life first, whatever the script's order
               
                { "B PayLife<2>", "false" }, { "PayLife<1> Discard<1/Card>", "true" }, { "PayLife<1> Discard<1/Hand>", "false" } };
        for (String[] c : costs) {
            List<forge.game.cost.CostPart> parts = new forge.game.cost.Cost(c[0], true).getCostParts();
            forge.game.cost.CostPart life = null;
            for (forge.game.cost.CostPart p : parts) if (p instanceof forge.game.cost.CostPayLife) life = p;
            same("a choice after the life in \"" + c[0] + "\"", String.valueOf(CastQuestions.choiceAfter(life, parts)), c[1]);
        }
        same("a cost with life", CastQuestions.costText("2 B PayLife<8>"), "{2}{B}, Pay 8 life");
    }

    // ------------------------------------------------------------------ CA-3

    static void sacrifice() throws Exception {
        Game g = play("emerge, Cancel", "hand=Elder Deep-Fiend\nbf=7 Island;Hill Giant", List.of("priority|Emerge", "select|CANCEL"));
        g.used();
        g.never("payMana", "");
        g.ok(g.zone("You", "battlefield").contains("Hill Giant") && g.zone("You", "hand").contains("Elder Deep-Fiend") && !g.zone("You", "battlefield").contains("Island(T)"),
                "nothing was sacrificed or tapped: " + g.zone("You", "battlefield") + " hand " + g.zone("You", "hand"));
        g = play("emerge, paid", "hand=Elder Deep-Fiend\nbf=7 Island;Hill Giant;Llanowar Elves", List.of("priority|Emerge", "select|Hill Giant", "priority|PASS"));
        g.ok(g.zone("You", "battlefield").contains("Elder Deep-Fiend") && g.zone("You", "graveyard").equals(List.of("Hill Giant")), "Hill Giant, the creature chosen, paid for it: " + g.zone("You", "graveyard"));
        g = play("offering, Cancel", "hand=Patron of the Kitsune\nbf=Kitsune Diviner;6 Plains", List.of("priority|Cast Patron", "choose|Offering", "select|CANCEL"));
        g.never("payMana", "");
        g.ok(g.zone("You", "battlefield").contains("Kitsune Diviner") && g.zone("You", "hand").contains("Patron of the Kitsune"), "the Diviner stays, the Patron is back in hand");
    }

    // ------------------------------------------------------------------ CA-4

    static void retrace() throws Exception {
        Game g = play("retrace", "gy=Raven's Crime\nhand=Forest;Grizzly Bears\nbf=2 Swamp\nohand=Plains;Island", List.of("priority|Raven's Crime", "target|Opponent", "select|Forest", "priority|PASS"));
        g.used();
        g.never("choose", "optional costs");
        g.ok(g.zone("You", "graveyard").contains("Forest") && g.zone("Opponent", "graveyard").size() == 1, "it was cast and resolved: " + g.zone("You", "graveyard") + ", they discarded " + g.zone("Opponent", "graveyard"));
        JsonObject o = option(g.qs("priority", "").get(0), "Raven's Crime");
        g.ok(o != null && (s(o, "cost").equals("{B}, Discard a land card") || s(o, "cost").equals("{B}, Discard a land")), "the price says the discard: " + (o == null ? "not offered" : s(o, "cost")));
        g = play("retrace, Cancel at the discard", "gy=Raven's Crime\nhand=Forest\nbf=2 Swamp\nohand=Plains", List.of("priority|Raven's Crime", "target|Opponent", "select|CANCEL"));
        g.used();
        g.ok(g.zone("You", "graveyard").equals(List.of("Raven's Crime")) && g.zone("You", "hand").equals(List.of("Forest")), "all back: " + g.zone("You", "graveyard"));
        g = play("jump-start", "gy=Radical Idea\nhand=Forest\nbf=2 Island", List.of("priority|Radical Idea", "select|Forest", "priority|PASS"));
        g.used();
        g.never("choose", "optional costs");
        g.ok(g.zone("You", "exile").contains("Radical Idea"), "Radical Idea resolved");
        g = play("a kicker is still a choice", "hand=Burst Lightning\nbf=5 Mountain", List.of("priority|Burst Lightning", "choose|NONE", "target|Opponent", "priority|PASS"));
        g.used();
        g.q("choose", "optional costs");
        g.ok(LiveTests.playerIn(last(g), "Opponent").get("life").getAsInt() == 18, "unkicked, 2 damage");
    }

    private static JsonObject last(Game g) {
        JsonObject out = null;
        for (JsonObject m : g.msgs()) if (m.has("state") && !"gameOver".equals(s(m, "type")) && LiveTests.playerIn(m, "You") != null) out = m;
        return out;
    }

    // ------------------------------------------------------------------ CA-6, CA-6b, A43

    static void modes() throws Exception {
        Game g = play("tiered, 3 lands", "hand=Vincent's Limit Break\nbf=3 Swamp;Grizzly Bears", List.of("priority|Vincent", "choose|CANCEL"));
        g.used();
        JsonObject d = g.q("choose", "Choose a mode");
        List<String> l = labelsOf(d);
        g.ok(l.get(0).endsWith("Galian Beast: 3/2. (+{0})") && l.get(1).endsWith("Death Gigas: 5/2. (+{1})") && l.get(2).endsWith("Hellmasker: 7/2. (+{3})"), "tiers with name and price: " + l);
        g.ok(offered(d, "Galian", "Gigas", "Hellmasker") && !option(d, "Galian").has("affordable") && !option(d, "Gigas").has("affordable") && option(d, "Hellmasker").has("affordable"), "only the tier for 5 mana is marked: " + d.get("options"));
        g = play("tiers that start alike", "hand=Restoration Magic\nbf=5 Plains", List.of("priority|Restoration", "choose|CANCEL"));
        l = labelsOf(g.q("choose", "Choose a mode"));
        g.ok(l.get(0).contains("Cure: ") && l.get(0).endsWith("(+{0})") && l.get(1).contains("Cura: ") && l.get(1).endsWith("(+{1})") && l.get(2).contains("Curaga: ") && l.get(2).endsWith("(+{3}{W})"), "each tier its own price: " + l);
        g = play("spree, 4 Islands", "hand=Three Steps Ahead\nbf=4 Island;Sol Ring|Tapped;Grizzly Bears", List.of("priority|Three Steps", "choose|Draw two", "choose|None"));
        d = g.q("choose", "Choose a mode");
        g.ok(offered(d, "Draw two", "copy of") && !option(d, "Draw two").has("affordable") && !option(d, "copy of").has("affordable"), "{U}+{2} and {U}+{3} are fine with four Islands: " + d.get("options"));
        d = g.qs("choose", "Choose a mode").get(1);
        g.ok(offered(d, "copy of") && option(d, "copy of").has("affordable"), "after Draw two, {3} more is too much: " + d.get("options"));
        g = play("escalate", "hand=Collective Brutality;Forest\nbf=2 Swamp\nobf=Grizzly Bears", List.of("priority|Collective", "choose|loses 2 life", "choose|None"));
        for (JsonObject m : g.qs("choose", "Choose a mode"))
            g.ok(s(m, "prompt").contains("Each mode after the first also costs: discard a card."), "both mode questions say what more modes cost: " + s(m, "prompt"));
        g.ok(g.qs("choose", "Choose a mode").size() == 2, "two mode questions");
        g = play("a plain charm", "hand=Boros Charm\nbf=Plateau;Mountain", List.of("priority|Boros Charm", "choose|4 damage"));
        d = g.q("choose", "Choose a mode");
        g.ok(!s(d, "prompt").contains("also costs") && !d.get("options").toString().contains("affordable") && !d.get("options").toString().contains("(+"), "no price on a plain charm: " + d.get("options"));
    }

    // ------------------------------------------------------------------ CA-11b, CA-11c

    static void gift() throws Exception {
        Game g = play("gift", "hand=Into the Flood Maw\nbf=Island\nobf=Hill Giant;Sol Ring", List.of("priority|Into the Flood", "choose|Gift", "target|Sol Ring", "priority|PASS"));
        g.used();
        List<String> gifts = labelsOf(g.q("choose", "optional costs"));
        g.ok(gifts.contains("Promise Gift \u2013 an opponent gets a tapped Fish") && gifts.stream().noneMatch(l -> l.contains("something")), "the gift is named: " + gifts);
        g.ok(g.zone("Opponent", "hand").contains("Sol Ring") || !g.zone("Opponent", "battlefield").contains("Sol Ring"), "and it still works");
        String board = "hand=Glacial Ray;Kodama's Reach\nbf=3 Forest;2 Mountain\nobf=Grizzly Bears";
        g = play("splice", board, List.of("priority|Kodama", "choose|Glacial Ray", "target|Grizzly Bears", "priority|PASS"));
        g.used();
        JsonObject d = g.q("choose", "Splice onto Kodama's Reach?");
        g.ok(s(d, "prompt").contains("Glacial Ray {1}{R}") && !s(d, "prompt").contains("not enough mana"), "the cost is said: " + s(d, "prompt"));
        g.ok(button(d, "cancel", "Cancel") && option(d, "Cancel").has("castBack") && d.get("min").getAsInt() == 0, "Cancel and none: " + d.get("options"));
        g.ok(g.zone("Opponent", "graveyard").contains("Grizzly Bears"), "spliced, the Bears died");
        g = play("splice, Cancel", board, List.of("priority|Kodama", "choose|CANCEL"));
        g.used();
        g.never("payMana", "");
        g.ok(g.zone("You", "hand").size() == 2, "both cards in hand: " + g.zone("You", "hand"));
        g = play("splice, none", board, List.of("priority|Kodama", "choose|NONE", "priority|PASS"));
        g.ok(g.zone("You", "graveyard").contains("Kodama's Reach") && !g.zone("Opponent", "graveyard").contains("Grizzly Bears"), "Reach alone resolved");
        g = play("splice, too dear", "hand=Glacial Ray;Kodama's Reach\nbf=3 Forest\nobf=Grizzly Bears", List.of("priority|Kodama", "choose|NONE"));
        g.ok(s(g.q("choose", "Splice onto"), "prompt").contains("Glacial Ray {1}{R} (not enough mana)"), "and says so when it can't be paid");
    }

    // ------------------------------------------------------------------ CA-13

    static void once() throws Exception {
        Game g = play("rebound", "hand=Staggershock\nbf=3 Mountain\nobf=Hill Giant", List.of("priority|Staggershock", "target|Opponent", "priority|PASS", "T3:confirm|Yes", "T3:target|Opponent", "T3:priority|PASS"));
        g.used();
        g.never("confirm", "Use triggered ability");
        g.ok(g.qs("confirm", "Staggershock").size() == 1, "one question for the rebound: " + g.qs("confirm", "Staggershock").size());
        g.ok(LiveTests.playerIn(last(g), "Opponent").get("life").getAsInt() == 16, "2 + 2 damage");
        g = play("rebound declined", "hand=Staggershock\nbf=3 Mountain", List.of("priority|Staggershock", "target|Opponent", "priority|PASS", "T3:confirm|No", "T3:priority|PASS"));
        g.ok(LiveTests.playerIn(last(g), "Opponent").get("life").getAsInt() == 18 && g.zone("You", "exile").contains("Staggershock"), "No: it stays in exile");
        g = play("miracle", "hand=Forest\nbf=3 Mountain\nlib=Thunderous Wrath;Island;Swamp;Island", List.of("T3:confirm|Yes", "T3:confirm|Yes", "T3:target|Opponent", "T3:priority|PASS"));
        g.used();
        g.q("confirm", "Reveal Thunderous Wrath? You may then cast it for its miracle cost, {R}.");
        g.ok(LiveTests.playerIn(last(g), "Opponent").get("life").getAsInt() == 15, "5 damage");
        // Isochron Scepter: the card choice itself has a Cancel
        g = play("scepter", "hand=Isochron Scepter;Lightning Bolt\nbf=2 Mountain", List.of("priority|Isochron", "priority|PASS", "select|Lightning Bolt"));
        g.used();
        g.never("confirm", "Use triggered ability");
        g.ok(g.zone("You", "exile").contains("Lightning Bolt"), "the Bolt is imprinted");
        g = play("scepter, no", "hand=Isochron Scepter;Lightning Bolt\nbf=2 Mountain", List.of("priority|Isochron", "priority|PASS", "select|CANCEL"));
        g.used();
        g.ok(g.qs("confirm", "").stream().allMatch(x -> s(x, "prompt").contains("coin toss")) && g.qs("select", "").size() == 1, "that Cancel is the whole answer: " + g.qs("confirm", "").size());
        g.ok(g.zone("You", "hand").equals(List.of("Lightning Bolt")), "Cancel: the Bolt stays in hand: " + g.zone("You", "hand"));
        // a "may" that is more than an offer is still asked
        Game w = play("Eternal Witness", "hand=Eternal Witness\nbf=3 Forest\ngy=Opt", List.of("priority|Eternal Witness", "priority|PASS"));
        w.ok(!w.qs("confirm", "").isEmpty() && w.zone("You", "battlefield").contains("Eternal Witness"), "Eternal Witness' \"you may\" is still asked: " + w.qs("confirm", "").size());
    }

    // ------------------------------------------------------------------ CA-14, CA-15

    static void retarget() throws Exception {
        String board = "hold\nhand=Forked Bolt;Reverberate\nbf=3 Mountain\nobf=Grizzly Bears;Hill Giant";
        List<String> start = List.of("priority|Forked Bolt", "target|Grizzly Bears", "target|Hill Giant", "priority|Reverberate", "choose|Forked Bolt", "priority|PASS");
        List<String> acts = new ArrayList<>(start);
        acts.addAll(List.of("target|Opponent", "target|Done: keep Hill Giant", "priority|PASS"));
        Game g = play("one new target", board, acts);
        g.used();
        g.never("choose", "how much damage");
        JsonObject d = g.qs("target", "Choose new targets").get(1);
        g.ok(labelsOf(d).contains("Done: keep Hill Giant") && labelsOf(d).contains("Done: keep Grizzly Bears"), "both ways to finish: " + labelsOf(d));
        g.ok(g.qs("target", "Choose new targets").get(0).get("options").toString().contains("Done: keep") == false, "not before a new target is chosen");
        g.ok(LiveTests.playerIn(last(g), "Opponent").get("life").getAsInt() == 19, "1 damage to the opponent from the copy: " + LiveTests.playerIn(last(g), "Opponent").get("life"));
        acts = new ArrayList<>(start);
        acts.addAll(List.of("target|Keep the current targets", "priority|PASS"));
        g = play("keep both", board, acts);
        g.used();
        g.ok(LiveTests.playerIn(last(g), "Opponent").get("life").getAsInt() == 20 && g.zone("Opponent", "graveyard").contains("Grizzly Bears"), "kept: 2 damage to the Bears in all");
        // different shares: 3 and 1
        g = play("3 and 1", "hold\nhand=Pyrotechnics;Reverberate\nbf=7 Mountain\nobf=Hill Giant;Craw Wurm", List.of("priority|Pyrotechnics", "target|Craw Wurm", "target|Hill Giant", "target|OK",
                "priority|Reverberate", "choose|Pyrotechnics", "priority|PASS", "target|Opponent", "choose|(the share of Craw Wurm)", "target|Done: keep Hill Giant", "priority|PASS"));
        g.used();
        d = g.q("choose", "It takes over the share of one of the old targets");
        g.ok(labelsOf(d).size() == 3 && labelsOf(d).toString().contains("1 (the share of Hill Giant)") | labelsOf(d).toString().contains("3 (the share of Hill Giant)"), "whose share each number is: " + labelsOf(d));
        d = g.qs("target", "Choose new targets").get(1);
        g.ok(labelsOf(d).contains("Done: keep Hill Giant") && !labelsOf(d).contains("Done: keep Craw Wurm"), "only the target whose share is left: " + labelsOf(d));
    }

    // ------------------------------------------------------------------ CA-16

    static void casualty() throws Exception {
        String board = "hand=Ob Nixilis, the Adversary\nbf=3 Badlands;Grizzly Bears";
        Game g = play("Cancel at X", board, List.of("priority|Ob Nixilis", "number|CANCEL"));
        g.used();
        g.q("number", "Choose X for Casualty");
        g.never("payMana", "");
        g.never("confirm", "Casualty");
        g.ok(g.zone("You", "hand").contains("Ob Nixilis, the Adversary") && !g.zone("You", "battlefield").contains("Badlands(T)"), "the cast is taken back");
        g = play("X = 2", board, List.of("priority|Ob Nixilis", "number|2", "confirm|Yes", "select|Grizzly Bears", "priority|PASS"));
        g.used();
        g.ok(g.zone("You", "graveyard").contains("Grizzly Bears"), "casualty 2 is paid with the Bears");
    }

    // ------------------------------------------------------------------ CA-18, D35

    static void graveyard() throws Exception {
        List<String> acts = List.of("priority|Impending", "priority|PASS", "priority|PASS");
        Game g = play("Overlord, nothing fits", "hand=Overlord of the Balemurk\nbf=5 Swamp", acts);
        g.never("confirm", "graveyard");
        g.ok(g.zone("You", "graveyard").size() == 4, "four cards milled: " + g.zone("You", "graveyard"));
        g = play("Overlord, Bears", "hand=Overlord of the Balemurk\nbf=5 Swamp\nlib=Island;Grizzly Bears;Forest;Mountain;Plains;Island", List.of("priority|Impending", "priority|PASS", "priority|PASS", "confirm|Yes", "select|Grizzly Bears"));
        g.used();
        g.q("confirm", "Return a card from your graveyard to your hand? 1 card fits.");
        g.ok(g.zone("You", "hand").contains("Grizzly Bears"), "the Bears are back in hand");
        // declining: Cancel at the choice, then Forge's own "Cancel Search?", where Yes stops and No goes back to the choice
        for (String[] x : new String[][] { { "Overlord of the Balemurk", "Impending", "5 Swamp" }, { "Grapple with the Past", "Grapple", "2 Forest" } }) {
            boolean asks = x[1].equals("Impending");   // Overlord asks before the choice, Grapple doesn't
            String b = "hand=" + x[0] + "\nbf=" + x[2] + "\ngy=Grizzly Bears\nlib=6 Opt";
            List<String> cast = new ArrayList<>(List.of("priority|" + x[1], "priority|PASS", "priority|PASS"));
            if (asks) cast.add("confirm|Yes");
            List<String> stop = new ArrayList<>(cast), back = new ArrayList<>(cast);
            stop.addAll(List.of("select|CANCEL", "confirm|Yes"));
            back.addAll(List.of("select|CANCEL", "confirm|No", "select|Grizzly Bears"));
            g = play(x[0] + ", declined", b, stop);
            g.used();
            g.ok(g.qs("select", "").size() == 1 && g.zone("You", "graveyard").contains("Grizzly Bears"), "Cancel, Yes: it is over and the Bears stay: " + g.qs("select", "").size());
            g.ok(g.qs("confirm", "Return a card from your graveyard").size() == (asks ? 1 : 0), "the way out isn't asked in the first question's words");
            g.q("confirm", "Cancel Search?");
            g = play(x[0] + ", back to the choice", b, back);
            g.used();
            g.ok(g.zone("You", "hand").contains("Grizzly Bears"), "Cancel, No: the choice again: " + g.zone("You", "hand"));
        }
        String ik = "hand=Invasion of Ikoria\nbf=4 Forest\nlib=Island;Llanowar Elves;Forest;Mountain";
        g = play("Ikoria, empty graveyard", ik, List.of("priority|Ikoria", "number|2", "priority|PASS", "priority|PASS", "confirm|Yes", "*|Llanowar Elves"));
        g.q("confirm", "Search your library? It is shuffled afterwards. No card in your graveyard fits.");
        g.never("confirm", "Choose from your graveyard");
        g.ok(g.zone("You", "battlefield").contains("Llanowar Elves"), "Elves from the library: " + g.zone("You", "battlefield"));
        g = play("Ikoria, Bears in the graveyard", ik + "\ngy=Grizzly Bears;Opt", List.of("priority|Ikoria", "number|2", "priority|PASS", "priority|PASS", "confirm|Yes", "confirm|Yes", "*|Grizzly Bears"));
        g.q("confirm", "1 card in your graveyard fits.");
        g.q("confirm", "Choose from your graveyard too? 1 card there fits.");
        g.ok(g.zone("You", "battlefield").contains("Grizzly Bears"), "Bears from the graveyard: " + g.zone("You", "battlefield"));
    }

    // ------------------------------------------------------------------ CA-10b, CA-21, D59, D60, D61

    static void assist() throws Exception {
        Game g = play("an AI is asked", "ai\nhand=Magma Hellion\nbf=3 Mountain;Forest\nobf=5 Island", List.of("priority|Magma Hellion", "choose|Opponent", "payMana|CANCEL"));
        g.used();
        g.q("choose", "Assist: who do you ask to help pay for Magma Hellion? They may pay up to {6}.");
        g.ok(g.told("Opponent won't help pay for Magma Hellion."), "it is said that the AI won't help");
        g = play("Cancel", "ai\nhand=Magma Hellion\nbf=3 Mountain;Forest", List.of("priority|Magma Hellion", "choose|CANCEL"));
        g.used();
        g.never("payMana", "");
        g.ok(g.zone("You", "hand").contains("Magma Hellion"), "the cast is taken back");
        String two = "hand=Huddle Up\nbf=Island\nobf=3 Island;Mountain";
        g = play("a person helps", two, List.of("priority|Huddle Up", "target|You", "target|Opponent", "choose|Opponent", "priority|PASS"), "number|2", "payMana|Mountain", "payMana|Island");
        g.used();
        List<JsonObject> q = Game.qs(g.opp(), "number", "You is casting Huddle Up. How much of its cost will you pay? (up to {2})");
        if (q.isEmpty()) q = Game.qs(g.opp(), "number", "casting Huddle Up. How much of its cost will you pay? (up to {2})");
        g.ok(q.size() == 1 && q.get(0).get("affordableMax").getAsInt() == 4, "the helper is told which spell, and what they can afford");
        q = Game.qs(g.opp(), "payMana", "to help");
        g.ok(!q.isEmpty() && s(q.get(0), "prompt").startsWith("Pay {2} to help") && s(q.get(0), "prompt").endsWith("cast Huddle Up?") && button(q.get(0), "cancel", "Don't pay") && !q.get(0).has("unless"),
                "the payment says what it is for: " + (q.isEmpty() ? null : q.get(0)));
        g.ok(g.zone("Opponent", "battlefield").contains("Mountain(T)") && g.zone("Opponent", "battlefield").stream().filter("Island(T)"::equals).count() == 1, "the lands the helper chose are tapped: " + g.zone("Opponent", "battlefield"));
        g.ok(g.told("Opponent pays {2} for Huddle Up."), "the caster is told");
        g = play("a person says 0", two, List.of("priority|Huddle Up", "target|You", "target|Opponent", "choose|Opponent", "payMana|CANCEL"), "number|0");
        g.used();
        g.ok(g.told("Opponent won't help pay for Huddle Up."), "the caster is told that too");
    }

    /**
     * CA-21: three seats. You concede while you are asked who helps to pay for Huddle Up: nobody is asked for anything. You concede at
     * your own payment, after Helper paid {2}: the cast is taken back (rule 733.1), so Helper's lands are untapped again; the same
     * when you press Cancel there. The two
     * others play on. Looked at in turn 1, at the first question after you left: Helper's own untap step is in turn 2.
     */
    static void assistLeft() throws Exception {
        for (int how = 0; how < 3; how++) {
            boolean early = how == 0;
            String name = early ? "conceded at the question who helps" : how == 1 ? "conceded at the payment, Helper had paid" : "cancelled at the payment, Helper had paid, then conceded";
            List<String> acts = new ArrayList<>(List.of("priority|Huddle Up", "target|You", "target|Helper"));
            acts.addAll(early ? List.of("choose|CONCEDE") : how == 1 ? List.of("choose|Helper", "payMana|CONCEDE") : List.of("choose|Helper", "payMana|CANCEL", "priority|CONCEDE"));
            Seat me = new Seat(true, acts), helper = new Seat(false, early ? List.of() : List.of("number|2", "payMana|Mountain", "payMana|Island"));
            Seat third = new Seat(false, List.of("T2:priority|CONCEDE"));
            List<String> sc = new ArrayList<>(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true",
                    "p0hand=Huddle Up", "p0battlefield=Island", "p1hand=Opt", "p1battlefield=Island;Island;Island;Mountain", "p2hand=Shock", "p2battlefield=Mountain"));
            for (int i = 0; i < 3; i++) { sc.add("p" + i + "life=20"); sc.add("p" + i + "library=" + cards("8 Plains")); }
            JsonObject end = LiveGame.play(LiveTests.decksDir(), List.of(new LiveGame.Seat("You", "mono-green.dck", LiveTests.connect(me)), new LiveGame.Seat("Helper", "mono-red.dck", LiveTests.connect(helper)),
                    new LiveGame.Seat("Third", "mono-red.dck", LiveTests.connect(third))), 42, sc, forge.game.GameType.Constructed, 0, 45);
            Thread.sleep(150);
            Game g = new Game(name, me, helper);
            g.used();
            g.q("choose", "Assist: who do you ask to help pay for Huddle Up?");
            int asked = Game.qs(helper, "number", "").size() + Game.qs(helper, "payMana", "").size() + Game.qs(third, "number", "").size() + Game.qs(third, "payMana", "").size();
            if (early) g.ok(asked == 0, "nobody is asked to pay for somebody who left: " + asked);
            else g.ok(asked >= 2, "Helper was asked and paid: " + asked);
            JsonObject at = null;
            for (Seat x : new Seat[] { helper, third }) for (JsonObject d : x.asked)
                if (at == null && d.has("state") && d.getAsJsonObject("state").get("turn").getAsInt() == 1 && LiveTests.playerIn(d, "You").has("eliminated")) at = LiveTests.playerIn(d, "Helper");
            g.ok(at != null, at != null ? "somebody was asked in turn 1 after you left" : "BOARD NOT REACHED: nobody was asked in turn 1 after you left");
            if (at != null) {
                List<String> lands = new ArrayList<>();
                for (JsonElement e : at.getAsJsonArray("battlefield")) lands.add(s(e.getAsJsonObject(), "name") + (e.getAsJsonObject().get("tapped").getAsBoolean() ? "(T)" : ""));
                g.ok(lands.size() == 4 && lands.stream().noneMatch(x -> x.endsWith("(T)")), "nothing of Helper's stays tapped: " + lands);
                g.ok(at.getAsJsonObject("manaPool").size() == 0, "and no mana is left over: " + at.get("manaPool"));
            }
            g.ok(!end.has("timedOut") && "Helper".equals(s(end, "winner")), "the game went on without you until Third gave up: " + end.get("winner") + " " + end.get("eliminated"));
        }
    }

    // ------------------------------------------------------------------ CA-24, CO-20, CA-25, CA-26

    static void labels() throws Exception {
        Game g = play("Omniscience", "hand=Burst Lightning\nbf=Omniscience;4 Mountain", List.of("priority|(free)", "choose|NONE", "target|Opponent", "priority|PASS"));
        g.used();
        List<String> l = labelsOf(g.qs("priority", "").get(0));
        l.removeIf(x -> !x.contains("Burst Lightning"));
        g.ok(l.size() == 2 && l.stream().anyMatch(x -> x.contains("({R})")) && l.stream().anyMatch(x -> x.contains("(free)")), "the two versions say their price: " + l);
        g.ok(!g.zone("You", "battlefield").contains("Mountain(T)"), "the free one was cast");
        g = play("Fist of Suns and Jodah", "hand=Craw Wurm\nbf=Fist of Suns;Jodah, Archmage Eternal;Plains;Island;Swamp;Mountain;Forest", List.of("priority|(Fist of Suns)", "priority|PASS"));
        g.used();
        l = labelsOf(g.qs("priority", "").get(0));
        g.ok(l.stream().anyMatch(x -> x.contains("(Jodah, Archmage Eternal)")), "each names its card: " + l);
        g.ok(g.zone("You", "battlefield").contains("Craw Wurm"), "and it can be cast");
        // the same two ways for a commander that costs {2} more by now
        g = play("Fist of Suns and Jodah, a taxed commander", "cmd\nlife=40\nolife=40\ncz=Isamaru, Hound of Konda|IsCommander\nhand=Unsummon\nbf=Fist of Suns;Jodah, Archmage Eternal;3 Plains;3 Island;3 Swamp;3 Mountain;3 Forest",
                List.of("priority|Cast Isamaru", "priority|Unsummon", "target|Isamaru", "confirm|Yes", "priority|(Fist of Suns)", "priority|PASS"));
        g.used();
        List<String> taxed = new ArrayList<>();
        for (JsonObject q : g.qs("priority", "")) for (JsonElement e : q.getAsJsonArray("options"))
            if (e.getAsJsonObject().has("commanderTax") && e.getAsJsonObject().has("grantedBy")) taxed.add(s(e.getAsJsonObject(), "label") + " " + s(e.getAsJsonObject(), "cost"));
        g.ok(taxed.stream().anyMatch(x -> x.contains("(Fist of Suns)") && x.contains("{2}")) && taxed.stream().anyMatch(x -> x.contains("(Jodah, Archmage Eternal)")), "taxed, each still names its card: " + taxed);
        g = play("fuse", "hand=Turn // Burn\nbf=3 Volcanic Island;3 Mountain\nobf=Hill Giant", List.of("priority|both halves", "target|Hill Giant", "target|Opponent"));
        g.used();
        g.never("target", "Fuse (");
        g.ok(s(g.qs("target", "").get(0), "prompt").contains("loses all abilities") && s(g.qs("target", "").get(1), "prompt").contains("2 damage"), "each half's own text: " + s(g.qs("target", "").get(0), "prompt") + " | " + s(g.qs("target", "").get(1), "prompt"));
        g = play("demonstrate", "hand=Creative Technique\nbf=5 Mountain\nlib=Hill Giant;Island", List.of("priority|Creative Technique", "priority|PASS", "confirm|Yes"));
        g.used();
        g.ok(!g.told("picked Opponent"), "no message about a choice nobody was asked for");
    }

    // ------------------------------------------------------------------ PC-23, CO-24

    static void commanders() throws Exception {
        Game g = play("two partners bounced", "cmd\nlife=40\nolife=40\nhand=Evacuation\nbf=5 Island;Tymna the Weaver|IsCommander;Thrasios, Triton Hero|IsCommander", List.of("priority|Evacuation", "priority|PASS", "confirm|Yes", "confirm|No"));
        List<String> named = new ArrayList<>();
        for (JsonObject d : g.qs("confirm", "command zone")) named.add(s(d, "prompt").contains("Tymna") && s(d, "prompt").contains("Thrasios") ? "both" : s(d, "prompt").contains("Tymna") ? "Tymna" : "Thrasios");
        java.util.Collections.sort(named);
        g.ok(named.equals(List.of("Thrasios", "Tymna")), "each question names its own commander: " + named);
        java.nio.file.Path deck = java.nio.file.Files.createTempFile("rows-piper", ".txt");
        java.nio.file.Files.writeString(deck, "Commander\n1 Tymna the Weaver\n1 The Prismatic Piper\n\nDeck\n1 Llanowar Elves\n1 Elvish Mystic\n1 Lightning Bolt\n1 Swords to Plowshares\n40 Plains\n54 Swamp\n");
        MechanicsQaTests.Recorder you = MechanicsQaTests.rec("{'kind':'choose','pick':'GREEN'}", "{'concede':true,'if':{'turn':1}}"), opp = MechanicsQaTests.rec("{'concede':true,'if':{'turn':2}}");
        MechanicsQaTests.play(null, true, deck.toString(), null, you, opp, 45);
        String asked = null;
        synchronized (you.received()) { for (JsonObject m : you.received()) if ("decision".equals(s(m, "type")) && s(m, "prompt").startsWith("Choose a color")) asked = s(m, "prompt"); }
        same("the colour question", asked, "Choose a color for The Prismatic Piper. Your deck also needs green (2 cards) and red (1 card).");
    }

    // ------------------------------------------------------------------ A25, A28, A29, PC-10b

    static void totals() throws Exception {
        // escape: exactly five
        String five = "gy=Uro, Titan of Nature's Wrath;Shock;Opt;Duress;Forest;Island\nbf=2 Forest;2 Island";
        Game g = play("escape", five, List.of("priority|from your graveyard", "select|Shock^Opt^Duress", "select|Shock^Opt^Duress^Forest^Island", "priority|PASS"));
        g.used();
        JsonObject d = g.q("select", "Exile five other cards");
        g.ok(d.get("max").getAsInt() == 5 && d.get("pickMin").getAsInt() == 5, "five, not up to five: " + d.get("min") + " / " + d.get("pickMin") + " / " + d.get("max"));
        g.ok(g.told("That is 3 cards; this needs exactly 5"), "three are refused with the reason, and it is asked again");
        g.ok(g.zone("You", "exile").size() == 5, "five exiled: " + g.zone("You", "exile"));
        // card types
        g = play("Nethergoyf", "gy=Nethergoyf;Shock;Opt;Forest;Grizzly Bears;Sol Ring;Duress\nbf=3 Swamp", List.of("priority|from your graveyard", "select|Shock^Opt", "select|Shock^Forest^Grizzly Bears^Sol Ring", "priority|PASS"));
        g.used();
        d = g.q("select", "4 or more card types");
        g.ok("types".equals(s(d, "goalKind")) && d.get("goal").getAsInt() == 4 && offered(d, "Grizzly Bears") && option(d, "Grizzly Bears").get("types").toString().equals("[\"Creature\"]"), "goal and types: " + d.get("goalKind") + " " + d.get("options"));
        g.ok(g.told("Those cards have 1 card type among them; this needs 4."), "one type is refused with the reason");
        g.ok(g.zone("You", "battlefield").contains("Nethergoyf"), "then it is cast");
        // total mana value, or more
        g = play("Capitoline Triad", "bf=The Capitoline Triad\ngy=3 Darksteel Colossus;Sol Ring", List.of("priority|Capitoline", "select|Darksteel Colossus", "select|Darksteel Colossus^Darksteel Colossus^Darksteel Colossus", "priority|PASS"));
        g.used();
        d = g.q("select", "total mana value 30 or more");
        g.ok("manaValue".equals(s(d, "goalKind")) && d.get("goal").getAsInt() == 30 && !d.has("goalExact") && offered(d, "Darksteel") && option(d, "Darksteel").get("value").getAsInt() == 11, "goal 30, 11 each: " + d.get("goal"));
        g.ok(g.told("Those cards have total mana value 11; this needs 30."), "11 is refused with the reason");
        // total mana value, exactly
        g = play("Fabrication Foundry", "bf=Fabrication Foundry;3 Plains;Sol Ring;Mind Stone;Worn Powerstone\ngy=Mox Opal", List.of("priority|{2}{W}", "number|2", "target|Mox Opal", "select|Worn Powerstone", "select|Mind Stone", "priority|PASS"));
        d = g.q("select", "total mana value 2, exactly");
        g.ok(d.has("goalExact") && offered(d, "Mind Stone") && option(d, "Mind Stone").get("value").getAsInt() == 2, "an exact goal: " + d.get("goalExact"));
        g.ok(g.told("Those cards have total mana value 3; this needs exactly 2."), "3 is too much");
        // two that share a type
        g = play("Eye of Ojer Taq", "bf=Eye of Ojer Taq;6 Plains\ngy=Sol Ring;Grizzly Bears;Hill Giant", List.of("priority|Craft", "select|Grizzly Bears^Sol Ring", "select|Grizzly Bears^Hill Giant", "priority|PASS"));
        g.ok(g.told("doesn't share a card type with"), "a card that doesn't fit says why");
        g.ok(g.zone("You", "exile").contains("Grizzly Bears") && g.zone("You", "exile").contains("Hill Giant"), "then the two creatures pay: " + g.zone("You", "exile"));
        // crew with toughness
        g = play("Giant Ox", "bf=Giant Ox;Llanowar Elves;Skysovereign, Consul Flagship", List.of("priority|Crew", "select|Giant Ox", "priority|PASS"));
        g.used();
        d = g.q("select", "total power 3 or more. Power: Giant Ox 6, Llanowar Elves 1");
        g.ok("power".equals(s(d, "goalKind")) && d.get("goal").getAsInt() == 3 && offered(d, "Giant Ox", "Llanowar") && option(d, "Giant Ox").get("value").getAsInt() == 6 && option(d, "Llanowar").get("value").getAsInt() == 1, "Giant Ox counts 6: " + d.get("options"));
        g = play("an ordinary discard has no goal", "hand=Tormenting Voice;Shock;Opt\nbf=2 Mountain", List.of("priority|Tormenting Voice", "select|Opt"));
        g.ok(!g.q("select", "discard").has("goal"), "no goal on a plain choice");
    }

    // ------------------------------------------------------------------ E-6

    /** What the first target question offers, without its buttons. */
    private static List<String> targets(JsonObject d) {
        List<String> out = new ArrayList<>();
        for (JsonElement e : d.getAsJsonArray("options")) if (!e.getAsJsonObject().has("button")) out.add(s(e.getAsJsonObject(), "label").replaceAll(" \\(.*", ""));
        return out;
    }

    static void stackText() throws Exception {
        // F-20: only this tag goes, with and without the brackets Forge puts around several defenders; other brackets stay
        String[][] texts = { { "Coveted Jewel - Draw. [AttackingPlayer: AliceDefenders: You]", "Coveted Jewel - Draw." },
                { "Draw. [AttackingPlayer: Alice, Defenders: [Bob, You]] Then stop.", "Draw. Then stop." }, { "Draw a card. [+1] Attack.", "Draw a card. [+1] Attack." } };
        for (String[] x : texts) same(x[0], Decider.cleanText(x[0], null), x[1]);
        // Both players read the stack. Rule 117.3c: you get priority after casting, so with Hold you are asked before your own spell
        // resolves. But A82 (settled): a moment with nothing you can do uses Hold up and passes, so with Exsanguinate as your only
        // card nobody asked you and there was no stack to read. Vampiric Tutor ({B}, instant) is the thing you could still do.
        // F-2: how much, not the words of "You gain life equal to ..."
        Game g = play("Exsanguinate", "hold\nhand=Exsanguinate;Vampiric Tutor\nbf=6 Swamp", List.of("priority|Exsanguinate", "number|3", "priority|PASS"));
        g.used();
        for (Seat x : List.of(g.you(), g.opp())) {
            String who = x == g.you() ? "you read: " : "the opponent reads: ", text = g.stackTexts(x);
            g.ok(text.contains("Opponent loses 3 life"), "3 life, " + who + text);
            g.ok(!text.contains("loses life equal to"), "not \"loses life equal to\", " + who + text);
        }
        g = play("Villainous Wrath", "hold\nhand=Villainous Wrath;Vampiric Tutor\nbf=6 Swamp\nobf=Grizzly Bears", List.of("priority|Villainous Wrath", "priority|PASS"));
        g.used();
        for (Seat x : List.of(g.you(), g.opp()))
            g.ok(g.stackTexts(x).contains("loses life equal to the number of creatures"), "the card's own words stay when they are about the loss, " + (x == g.you() ? "you read: " : "the opponent reads: ") + g.stackTexts(x));
        g = play("Coveted Jewel", "hold\nhand=Vampiric Tutor\nbf=Grizzly Bears;Swamp\nobf=Coveted Jewel", List.of("attack|Grizzly Bears", "priority|Play Island"));   // the land in main phase 2: the trigger has resolved
        g.used();
        for (Seat x : List.of(g.you(), g.opp())) {
            String who = x == g.you() ? "you read: " : "the opponent reads: ", text = g.stackTexts(x);
            g.ok(text.contains("Coveted Jewel"), "the Jewel triggers, " + who + text);
            g.ok(!text.contains("AttackingPlayer") && !text.contains("Defenders"), "without Forge's tag, " + who + text);
        }
    }
    static void flagbearer() throws Exception {
        final String says = "Standard Bearer must be chosen as a target if able.";
        Game g = play("Bolt, Bearer and Giant", "hand=Lightning Bolt\nbf=Mountain;Hill Giant\nobf=Standard Bearer;Craw Wurm", List.of("priority|Lightning Bolt", "target|Standard Bearer", "priority|PASS"));
        g.used();
        JsonObject d = g.q("target", "");
        g.ok(targets(d).equals(List.of("Standard Bearer")) && s(d, "prompt").contains(says) && says.equals(s(d, "mustTarget")), "only the Bearer: " + targets(d) + " " + s(d, "prompt"));
        g.ok(g.zone("Opponent", "graveyard").contains("Standard Bearer"), "and the Bolt kills it");
        // the Bearer is the only creature: Forge filtered nothing then, so players looked fine and the cast was taken back
        g = play("Bolt, only the Bearer", "hand=Lightning Bolt\nbf=Mountain\nobf=Standard Bearer", List.of("priority|Lightning Bolt", "target|Standard Bearer", "priority|PASS"));
        g.used();
        g.ok(targets(g.q("target", "")).equals(List.of("Standard Bearer")), "no players: " + targets(g.q("target", "")));
        // an ability
        g = play("a pinger", "bf=Prodigal Pyromancer\nobf=Coalition Honor Guard;Grizzly Bears", List.of("priority|Prodigal Pyromancer", "target|Coalition Honor Guard", "priority|PASS"));
        g.used();
        g.ok(targets(g.q("target", "")).equals(List.of("Coalition Honor Guard")) && s(g.q("target", ""), "prompt").contains("Coalition Honor Guard must be chosen"), "an ability too: " + targets(g.q("target", "")));
        // several targets: one Flagbearer, then anything
        g = play("two targets", "hand=Forked Bolt\nbf=Mountain\nobf=Standard Bearer;Craw Wurm", List.of("priority|Forked Bolt", "target|Standard Bearer", "target|Opponent", "priority|PASS"));
        g.used();
        List<JsonObject> two = g.qs("target", "");
        g.ok(two.size() == 2 && targets(two.get(0)).equals(List.of("Standard Bearer")) && targets(two.get(1)).contains("Craw Wurm") && targets(two.get(1)).contains("You") && !two.get(1).has("mustTarget"),
                "the Bearer first, then everything: " + (two.size() < 2 ? null : targets(two.get(1))));
        // two parts that target: the first is free, the second must be the Bearer when the first wasn't
        g = play("two parts", "hand=Electrolyze;Cone of Flame\nbf=5 Mountain\nobf=Standard Bearer;Craw Wurm;Hill Giant", List.of("priority|Cone of Flame", "target|Craw Wurm", "target|Hill Giant", "target|Standard Bearer", "priority|PASS"));
        g.used();
        two = g.qs("target", "");
        g.ok(targets(two.get(0)).contains("Craw Wurm") && targets(two.get(two.size() - 1)).equals(List.of("Standard Bearer")), "the last part has to: " + targets(two.get(0)) + " ... " + targets(two.get(two.size() - 1)));
        g.ok(!g.told("Invalid target"), "nothing is refused afterwards");
        // a spell that can't target it, your own Flagbearer, a trigger: unchanged
        g = play("a spell for lands", "hand=Stone Rain\nbf=3 Mountain\nobf=Standard Bearer;Forest;Island", List.of("priority|Stone Rain", "target|Forest", "priority|PASS"));
        g.used();
        g.ok(targets(g.q("target", "")).size() > 2 && !g.q("target", "").has("mustTarget"), "Stone Rain can't target it: " + targets(g.q("target", "")));
        g = play("your own Bearer", "hand=Lightning Bolt\nbf=Mountain;Standard Bearer\nobf=Craw Wurm", List.of("priority|Lightning Bolt", "target|Opponent", "priority|PASS"));
        g.used();
        g.ok(targets(g.q("target", "")).size() == 4, "your own doesn't bind you: " + targets(g.q("target", "")));
        g = play("a trigger", "hand=Flametongue Kavu\nbf=4 Mountain\nobf=Standard Bearer;Craw Wurm", List.of("priority|Flametongue Kavu", "priority|PASS", "target|Craw Wurm", "priority|PASS"));
        g.used();
        g.ok(g.zone("Opponent", "graveyard").contains("Craw Wurm"), "triggers aren't bound");
        g = play("a spell it is safe from", "hand=Doom Blade\nbf=2 Swamp\nobf=Standard Bearer;Mother of Runes;Serra Angel", List.of("priority|Doom Blade", "target|CANCEL"));
        g.used();
        g.ok(targets(g.q("target", "")).equals(List.of("Standard Bearer")) && g.zone("You", "hand").contains("Doom Blade"), "Cancel stays");
    }

    // ------------------------------------------------------------------ CA-2b, B82, B93, PC-21

    static void offers() throws Exception {
        Game g = play("discover Counterspell", "hand=Geological Appraiser\nbf=4 Mountain\nlib=Forest;Counterspell;Island;Swamp;Plains", List.of("priority|Geological", "priority|PASS", "priority|PASS", "confirm|Hand"));
        g.used();
        JsonObject d = g.q("confirm", "Counterspell");
        g.ok(d.getAsJsonObject("offer").has("noTarget"), "nothing to counter: " + d.get("offer"));
        g = play("discover Shock", "hand=Geological Appraiser\nbf=4 Mountain\nlib=Forest;Shock;Island;Swamp;Plains", List.of("priority|Geological", "priority|PASS", "priority|PASS", "confirm|Hand"));
        g.ok(!g.q("confirm", "Shock").getAsJsonObject("offer").has("noTarget"), "a Shock has targets");
        // B82
        g = play("Yawgmoth", "bf=Yawgmoth, Thran Physician;Grizzly Bears", List.of("priority|Pay 1 life", "target|OK", "confirm|Yes", "select|Grizzly Bears", "priority|PASS"));
        d = g.q("confirm", "1 life");
        g.ok(s(d, "prompt").endsWith("You can't cancel after this."), "it is said before the life is paid: " + s(d, "prompt"));
        g.ok(!labelsOf(g.q("select", "sacrifice")).contains("Cancel"), "and it is true: the sacrifice has no Cancel");
        g = play("a fetch land", "bf=Bloodstained Mire;Forest", List.of("priority|Bloodstained Mire", "confirm|Yes", "priority|PASS"));
        for (JsonObject x : g.qs("confirm", "life")) g.ok(!s(x, "prompt").contains("can't cancel"), "nothing is chosen after a fetch land's life: " + s(x, "prompt"));
        g.ok(!g.qs("confirm", "life").isEmpty(), "the fetch land's life was asked");
        // B93
        g = play("madness with life", "hand=Tormenting Voice;Shadowgrange Archfiend\nbf=2 Mountain;3 Swamp", List.of("priority|Tormenting Voice", "select|Shadowgrange", "confirm|No"));
        d = g.q("confirm", "Shadowgrange Archfiend").getAsJsonObject("offer");
        g.ok("{2}{B}, Pay 8 life".equals(s(d, "costText")) && "{2}{B}".equals(s(d, "cost")), "the whole madness cost: " + d);
        g = play("plain madness", "hand=Tormenting Voice;Fiery Temper\nbf=3 Mountain", List.of("priority|Tormenting Voice", "select|Fiery Temper", "confirm|No"));
        d = g.q("confirm", "Fiery Temper").getAsJsonObject("offer");
        g.ok("{R}".equals(s(d, "cost")) && !d.has("costText"), "a mana-only madness is unchanged: " + d);
        // PC-21
        g = play("Thirst for Knowledge", "hand=Thirst for Knowledge;Sol Ring\nbf=3 Island\nlib=Shock;Opt;Duress;Island;Island", List.of("priority|Thirst", "priority|PASS", "confirm|Discard one artifact card", "select|CANCEL", "confirm|Discard 2 cards", "select|Shock^Opt"));
        g.used();
        d = g.qs("select", "Discard").get(0);
        g.ok(button(d, "cancel", "Back"), "the card choice has a Back: " + labelsOf(d));
        // conceding at a question that is asked again until it is answered: the game ends (a hang would fail at the time limit)
        String[][] left = { { "hand=Thirst for Knowledge;Sol Ring\nbf=3 Island\nlib=Shock;Opt;Duress;Island;Island", "priority|Thirst", "confirm|Discard one artifact card", "select|CONCEDE" },
                { "hand=Thirst for Knowledge;Sol Ring\nbf=3 Island\nlib=Shock;Opt;Duress;Island;Island", "priority|Thirst", "confirm|CONCEDE" },
                { "bf=The Capitoline Triad\ngy=3 Darksteel Colossus", "priority|Capitoline", "select|CONCEDE" },
                { "gy=Nethergoyf;Shock;Opt;Forest;Grizzly Bears;Sol Ring\nbf=3 Swamp", "priority|from your graveyard", "select|CONCEDE" },
                { "bf=Hedge Whisperer;4 Forest\ngy=Hill Giant;Shock", "priority|Hedge Whisperer", "target|Forest", "select|CONCEDE" },   // collect evidence 4
                { "bf=Giant Ox;Llanowar Elves;Skysovereign, Consul Flagship", "priority|Crew", "select|CONCEDE" } };
        for (String[] x : left) {
            Game c = play("conceding at " + x[1], x[0], List.of(x).subList(1, x.length));
            c.used();
            int after = c.you.asked.size() - 1;
            c.ok(c.you.asked.size() < 20 && c.msgs().stream().anyMatch(m -> "gameOver".equals(s(m, "type"))), "the game ends, nothing more is asked: " + after);
        }
        g.ok(g.zone("You", "hand").contains("Sol Ring") && g.zone("You", "graveyard").contains("Shock") && g.zone("You", "graveyard").contains("Opt"), "back, then two other cards: " + g.zone("You", "graveyard"));
    }

    // ------------------------------------------------------------------ K-11

    /**
     * K-11 (traced by reading: "the opponent's question has a Cancel, and it takes your whole spell back"). Rule 601.2c: the player
     * who has to choose a target chooses one if there is a legal one. Forge makes such a part mandatory (TargetRestrictions: a
     * TargetingPlayer$ part), so its question has no Cancel; this keeps it so. Your own target question keeps its Cancel.
     */
    static void theyChoose() throws Exception {
        Game g = play("Volcanic Offering", "hand=Volcanic Offering\nbf=5 Mountain\nobf=Strip Mine;Wasteland;Hill Giant;Grizzly Bears",
                List.of("priority|Volcanic Offering", "target|Strip Mine", "target|Hill Giant"),
                "target|NONE", "target|BAD", "target|Wasteland", "target|NONE", "target|Grizzly Bears");
        List<JsonObject> yours = g.qs("target", ""), theirs = Game.qs(g.opp(), "target", "");
        for (JsonObject d : yours) System.out.println("  you: " + labelsOf(d));
        for (JsonObject d : theirs) System.out.println("  the opponent: " + labelsOf(d));
        g.used();
        g.ok(yours.size() == 2, "you choose a land and a creature: " + yours.size());
        g.ok(yours.stream().allMatch(RowsCastTests::canCancel), "your own questions have a Cancel");
        g.ok(theirs.size() == 5, "a wrong answer brings the same question again, once each: " + theirs.size());
        g.ok(theirs.stream().noneMatch(RowsCastTests::canCancel), "the opponent's questions have none");
        List<String> dead = g.zone("Opponent", "graveyard");
        g.ok(dead.containsAll(List.of("Strip Mine", "Wasteland", "Hill Giant", "Grizzly Bears")), "the spell resolves with all four targets: " + dead);
        g.ok(!g.zone("You", "hand").contains("Volcanic Offering") && g.zone("You", "graveyard").contains("Volcanic Offering"), "it was not taken back: " + g.zone("You", "graveyard"));
        // taking it back stays the caster's own right: at your own second question, after the opponent has chosen
        g = play("Volcanic Offering, your Cancel", "hand=Volcanic Offering\nbf=5 Mountain\nobf=Strip Mine;Wasteland;Hill Giant;Grizzly Bears",
                List.of("priority|Volcanic Offering", "target|Strip Mine", "target|CANCEL"), "target|Wasteland");
        g.used();
        g.ok(g.zone("You", "hand").contains("Volcanic Offering") && !g.zone("You", "battlefield").contains("Mountain(T)"), "back in hand, nothing tapped: " + g.zone("You", "hand"));
    }

    private static boolean canCancel(JsonObject d) {
        for (JsonElement e : d.getAsJsonArray("options")) if ("cancel".equals(s(e.getAsJsonObject(), "button"))) return true;
        return false;
    }

    // ------------------------------------------------------------------ one sentence twice on the stack (engine/patches card scripts)

    /** The stack said "Then destroy all creatures. Destroy all creatures.": each sentence is there once, and none is lost. */
    static void saidOnce() throws Exception {
        // the files a test run reads are the packed ones, without engine/patches: the patched scripts are put in place for these boards
        java.lang.reflect.Method put = forge.card.CardRules.class.getDeclaredMethod("reinitializeFromRules", forge.card.CardRules.class);
        put.setAccessible(true);
        java.util.Map<forge.card.CardRules, forge.card.CardRules> before = new java.util.LinkedHashMap<>();
        try {
            for (String f : List.of("v/villainous_wrath", "u/undercitys_embrace", "t/their_number_is_legion", "t/titanias_command", "c/crashing_wave",
                    "b/blessing_of_frost", "i/invasion_of_alara_awaken_the_maelstrom", "h/haphazard_bombardment", "s/scroll_rack", "g/gleeful_demolition")) {
                List<String> script = java.nio.file.Files.readAllLines(LiveTests.bridge.toAbsolutePath().resolveSibling("engine/patches/forge-gui/res/cardsfolder/" + f + ".txt")).stream().filter(l -> !l.isEmpty() && !l.startsWith("#")).toList(); // as the app reads them
                forge.card.CardRules live = forge.StaticData.instance().getCommonCards().getRules(script.get(0).substring("Name:".length()).trim(), true);
                forge.card.CardRules copy = forge.card.CardRules.fromScript(List.of("Name:" + live.getName(), "Types:Artifact", "Oracle:"));
                put.invoke(copy, live);
                before.put(live, copy);
                put.invoke(live, forge.card.CardRules.fromScript(script));
            }
            // (you hold Vampiric Tutor, so Hold really asks you while your spell is on the stack)
            once(play("Villainous Wrath, once", "hold\nhand=Villainous Wrath;Vampiric Tutor\nbf=6 Swamp\nobf=Grizzly Bears", List.of("priority|Villainous Wrath", "priority|PASS")),
                    "loses life equal to the number of creatures", "destroy all creatures");
            once(play("Undercity's Embrace", "hold\nhand=Undercity's Embrace;Vampiric Tutor\nbf=4 Swamp;Craw Wurm\nobf=Grizzly Bears", List.of("priority|Undercity's Embrace", "priority|PASS")),
                    "sacrifices a creature", "if you control a creature with power 4 or greater", "you gain 4 life");
            once(play("Their Number Is Legion", "hold\nhand=Their Number Is Legion;Vampiric Tutor\nbf=7 Swamp", List.of("priority|Their Number Is Legion", "number|2", "priority|PASS")),
                    "necron warrior", "gain life equal to the number of artifacts you control", "exile their number is legion");
            // the same spell from the opponent: "they" is right there. (Your turn 1, theirs is turn 2; you leave on turn 3)
            once(play("Their Number Is Legion, the opponent's", "hold\nhand=Vampiric Tutor\nbf=Swamp\nohand=Their Number Is Legion\nobf=6 Swamp", List.of("T3:priority|CONCEDE"),
                            "T2:priority|Their Number Is Legion", "T2:number|2"),
                    "opponent creates two", "equal to the number of artifacts they control");
            // Forge's texts as they come: the new token's own words say "you" for everybody, and a "they" that isn't the token maker's stays
            String karn = "Karn, Scion of Urza (12) - Alice creates a 0/0 colorless Construct artifact creature token with \"This token gets +1/+1 for each artifact they control.\"";
            same("the token's own words", Decider.cleanText(karn, null), "Karn, Scion of Urza - Alice creates a 0/0 colorless Construct artifact creature token with \"This token gets +1/+1 for each artifact you control.\"");
            // tokens made after another part, and a trigger's mode
            String cut = "Cut In - Cut In deals 4 damage to Hill Giant. %s a Young Hero Role token attached to up to one target creature %s control.";
            same("after another part, yours", Decider.cleanText(cut.formatted("You creates", "they"), null), cut.formatted("You create", "you"));
            same("after another part, Alice's", Decider.cleanText(cut.formatted("Alice creates", "they"), null), cut.formatted("Alice creates", "they"));
            String mode = "At the beginning of your end step, Sylvan Scavenging - %s a 3/3 green Raccoon creature token if %s control a creature with power 4 or greater.";
            same("a trigger's mode", Decider.cleanText(mode.formatted("You creates", "they"), null), mode.formatted("You create", "you"));
            same("a name with a colon", Decider.cleanText("Avengers: Under Siege - You creates a Treasure token for each Villain they control.", null), "Avengers: Under Siege - You create a Treasure token for each Villain you control.");
            String other = "Their Number Is Legion - You create two tokens. Each opponent sacrifices a creature they control.";
            same("somebody else's they", Decider.cleanText(other, null), other);
            // Forge's script said "creature three". (Two artifacts, so that the target is asked)
            once(play("Gleeful Demolition", "hold\nhand=Gleeful Demolition;Vampiric Tutor\nbf=Mountain;Swamp;Sol Ring;Mind Stone", List.of("priority|Gleeful Demolition", "target|Sol Ring", "priority|PASS")),
                    "destroy sol ring", "create three 1/1 red phyrexian goblin creature tokens");
            // a modal card: the text is each chosen mode's own words. (Bayous: whichever six are tapped, the Tutor can still be cast)
            once(play("Titania's Command", "hold\nhand=Titania's Command;Vampiric Tutor\nbf=7 Bayou\nogy=Shock;Opt",
                            List.of("priority|Titania's Command", "choose|Exile target player's graveyard", "choose|Create two 2/2", "target|Opponent", "priority|PASS")),
                    "exile target player's graveyard", "you gain 1 life for each card exiled this way", "create two 2/2 green bear creature tokens");
            // a token text that doesn't begin with "Create": Forge puts the name for every "you"
            once(play("Brass's Bounty", "hold\nhand=Brass's Bounty;Vampiric Tutor\nbf=8 Badlands", List.of("priority|Brass's Bounty", "priority|PASS")),
                    "for each land you control, you create a treasure token");
            String[][] ifs = {
                { "Brass's Bounty - For each land You control, You creates a Treasure token.", "Brass's Bounty - For each land you control, you create a Treasure token." },
                { "Brass's Bounty - For each land Alice control, Alice creates a Treasure token.", "Brass's Bounty - For each land they control, Alice creates a Treasure token." },
                { "Age of Ultron - For each opponent, You You creates a 2/2 colorless Robot Villain artifact creature token.", "Age of Ultron - For each opponent, you create a 2/2 colorless Robot Villain artifact creature token." },
                { "Way of the Deathbringer - You may sacrifice a creature. If Alice do, Alice creates a 4/4 green Beast creature token with trample.",
                  "Way of the Deathbringer - Alice may sacrifice a creature. If they do, Alice creates a 4/4 green Beast creature token with trample." },
                // the name, not "they": the Sol Ring is somebody else's
                { "Gleeful Demolition - Destroy Sol Ring. If Alice controlled that artifact, Alice creates three 1/1 red Phyrexian Goblin creature tokens.",
                  "Gleeful Demolition - Destroy Sol Ring. If Alice controlled that artifact, Alice creates three 1/1 red Phyrexian Goblin creature tokens." },
                { "Terrapact Intimidator - Terrapact Intimidator's controller Alice creates two Lander tokens.", "Terrapact Intimidator - Terrapact Intimidator's controller Alice creates two Lander tokens." },
                // "they" could be the opponent here: Forge's words stay
                { "Sunset Revelry - If an opponent controls more creatures than Alice, Alice creates two 1/1 white Human creature tokens.",
                  "Sunset Revelry - If an opponent controls more creatures than Alice, Alice creates two 1/1 white Human creature tokens." } };
            for (String[] c : ifs) same(c[1].substring(0, c[1].indexOf(" - ")), Decider.cleanText(c[0], null), c[1]);
            // the card's own sentence and who is tapped; the counters go on any number of creatures, not on "three". (Either Swamp may pay for X)
            once(play("Crashing Wave, X = 1", "hold\nhand=Crashing Wave;Vampiric Tutor\nbf=3 Island;2 Swamp\nobf=Craw Wurm;Hill Giant|Tapped",
                            List.of("priority|Crashing Wave", "number|1", "target|Craw Wurm", "priority|PASS")),
                    "tap up to x target creatures", "distribute three stun counters among tapped creatures your opponents control", "stun counters", "craw wurm", "(x=1)");
            once(play("Crashing Wave, X = 0", "hold\nhand=Crashing Wave;Vampiric Tutor\nbf=2 Island;Swamp\nobf=Hill Giant|Tapped",
                            List.of("priority|Crashing Wave", "number|0", "priority|PASS")),
                    "tap up to x target creatures", "distribute three stun counters among tapped creatures your opponents control", "(x=0)");
            // all lands are snow, so X is 4. (At most three Swamps pay for it: one is left for the Tutor)
            once(play("Blessing of Frost", "hold\nhand=Blessing of Frost;Vampiric Tutor\nbf=3 Snow-Covered Forest;4 Snow-Covered Swamp;Grizzly Bears",
                            List.of("priority|Blessing of Frost", "priority|PASS")),
                    "distribute four +1/+1 counters among any number of creatures you control", "draw a card for each creature you control with power 4 or greater", "draw");
            once(play("Scroll Rack", "hold\nhand=Vampiric Tutor\nbf=Scroll Rack;2 Swamp", List.of("priority|Scroll Rack", "priority|PASS")),
                    "exile any number of cards from your hand face down", "put that many cards from the top of your library into your hand", "look at the");
            // the back of a Siege: Lightning Bolt takes its last defense counter, and you cast it (a target question offers Cancel first, so both targets are named; two lands, so that the second one is asked)
            for (String[] who : new String[][] { { "You", "you draw two cards" }, { "Opponent", "opponent draws two cards" } }) {   // the seat's name is "You"
                Game siege = play("Awaken the Maelstrom, " + who[0], "hold\nhand=Lightning Bolt;Vampiric Tutor\nbf=Mountain;Swamp;Grizzly Bears;Invasion of Alara|Counters:DEFENSE=1\nobf=Mountain;Island",
                        List.of("priority|Lightning Bolt", "target|Invasion of Alara", "priority|PASS", "target|" + who[0], "target|Mountain"));
                once(siege, "Awaken the Maelstrom - ", new String[] { who[1], "you may put an artifact card from your hand onto the battlefield", "create a token that's a copy of a permanent you control",
                        "distribute three +1/+1 counters among one, two, or three creatures you control", "destroy mountain" });
            }
            String alice = Decider.cleanText("Awaken the Maelstrom - Alice draws two cards.", null);
            LiveTests.check(alice.equals("Awaken the Maelstrom - Alice draws two cards."), "another player's name: " + alice);
            // a question that asked for "a card" when it wants four
            play("Haphazard Bombardment", "hand=Haphazard Bombardment\nbf=6 Mountain\nobf=Mountain;Grizzly Bears;Hill Giant;Craw Wurm;Island", List.of("priority|Haphazard Bombardment", "priority|PASS"))
                    .q("", "Choose four nonenchantment permanents you don't control");
            // counter-example: the damage and the life are told by two parts, and the stack needs both
            once(play("Lightning Helix", "hold\nhand=Lightning Helix;Vampiric Tutor\nbf=Mountain;Plains;Swamp", List.of("priority|Lightning Helix", "target|Opponent", "priority|PASS")),
                    "3 damage", "3 life");
        } finally {
            for (var e : before.entrySet()) put.invoke(e.getKey(), e.getValue());
        }
    }

    /** Both players' stack showed the spell, and each time every one of these words exactly once (capitals don't matter). */
    private static void once(Game g, String... words) { once(g, "", words); }

    /** The same for the texts that start with this (other things were on the stack in that game too). */
    private static void once(Game g, String start, String[] words) {
        g.used();
        for (Seat x : List.of(g.you(), g.opp())) {
            java.util.Set<String> texts = new java.util.LinkedHashSet<>();
            List<JsonObject> all;
            synchronized (x.received()) { all = new ArrayList<>(x.received()); }
            for (JsonObject m : all) {
                JsonObject st = m.has("state") && m.get("state").isJsonObject() ? m.getAsJsonObject("state") : null;
                if (st != null && st.has("stack")) for (JsonElement e : st.getAsJsonArray("stack")) if (s(e.getAsJsonObject(), "text").startsWith(start)) texts.add(s(e.getAsJsonObject(), "text"));
            }
            String who = x == g.you() ? "you read: " : "the opponent reads: ";
            g.ok(!texts.isEmpty(), "the spell is on the stack, " + who + texts);
            for (String t : texts) for (String w : words)
                g.ok(t.toLowerCase().split(java.util.regex.Pattern.quote(w), -1).length == 2, "\"" + w + "\" once, " + who + t);
        }
    }
}
