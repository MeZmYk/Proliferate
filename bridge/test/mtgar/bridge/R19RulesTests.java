// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.EngineQaTests.idleCaption;
import static mtgar.bridge.EngineQaTests.phase;
import static mtgar.bridge.EngineQaTests.smart;
import static mtgar.bridge.EngineQaTests.turn;
import static mtgar.bridge.LiveTests.check;
import static mtgar.bridge.LiveTests.game;
import static mtgar.bridge.LiveTests.isDecision;
import static mtgar.bridge.LiveTests.policy;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * R19 rules: auto-advance when nothing can really be done (#9), tutors put the card where the card says (#11), and plain
 * log / reveal wording (#14).
 */
final class R19RulesTests {
    private R19RulesTests() {}

    /** Main-phase priority questions of turn t with an empty stack: "MAIN1+land" when a land play was offered. */
    static List<String> mainStops(ScriptPolicy p, int t, String land) {
        List<String> out = new ArrayList<>();
        synchronized (p.received()) {
            for (JsonObject m : p.received()) {
                if (!isDecision(m, "priority") || !m.has("state") || turn(m) != t) continue;
                if (!m.getAsJsonObject("state").getAsJsonArray("stack").isEmpty()) continue;
                String ph = phase(m);
                if (ph.equals("MAIN1") || ph.equals("MAIN2")) out.add(ph + (PlayZoneTests.option(m, "Play " + land) != null ? "+land" : ""));
            }
        }
        return out;
    }

    /** Debug: every priority question of turn 1 with its options (affordable flag, reason). */
    static void dump(ScriptPolicy p) {
        synchronized (p.received()) {
            for (JsonObject m : p.received()) {
                if (!isDecision(m, "priority") || !m.has("state") || turn(m) != 1) continue;
                System.out.println("  Q " + phase(m) + " stop=" + ScriptPolicy.str(m, "stop"));
                for (JsonElement e : m.getAsJsonArray("options")) {
                    JsonObject o = e.getAsJsonObject();
                    System.out.println("     " + ScriptPolicy.str(o, "label") + (o.has("affordable") ? " affordable=" + o.get("affordable") : "")
                            + (o.has("reason") ? " reason=" + o.get("reason") : ""));
                }
            }
            for (JsonObject m : p.received()) if ("autoPassed".equals(ScriptPolicy.str(m, "type"))) System.out.println("  autoPassed " + m);
        }
    }

    /** The owner's hand (#9): after the Plains nothing is castable, so the main phases pass by themselves. */
    static void autoAdvanceOwnerHand() throws Exception {
        ScriptPolicy you = smart(null, "{'kind':'priority','pick':'Play Plains'}", "{'concede':true,'if':{'turn':3}}");
        game("r19-autoadvance-owner.state", you, policy("{'concede':true,'if':{'turn':4}}"));
        List<String> stops = mainStops(you, 1, "Plains");
        System.out.println("  turn 1 main stops=" + stops + " caption=" + idleCaption(you, 1));
        // 0.3.3 (undo audit #1, on purpose): Command Tower is still in hand, so the Plains could be a misclick: one more question
        // ("You played Plains. Pass, or press Z to take it back") before the turn passes by itself
        check(stops.equals(List.of("MAIN1+land", "MAIN1")), "the land drop, then one 'take it back?' question on turn 1: " + stops);
        boolean misclickAsk = false;
        synchronized (you.received()) {
            for (JsonObject m : you.received()) if (isDecision(m, "priority") && ScriptPolicy.str(m, "stop").startsWith("You played Plains")) misclickAsk = true;
        }
        check(misclickAsk, "that question says the Plains can be taken back");
        check(idleCaption(you, 1), "a calm 'Nothing to play: turn passed' caption was sent");
        // the "?" marker: none of these can be paid with one Plains, so none is "maybe"; the reasons name red
        JsonObject first = firstPriority(you, 1);
        int maybes = 0;
        for (JsonElement e : first.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (o.has("affordable") && !o.get("affordable").getAsBoolean() && o.has("maybe") && o.get("maybe").getAsBoolean()) maybes++;
            if (ScriptPolicy.str(o, "label").startsWith("Cast Banefire")) {
                String r = ScriptPolicy.str(o, "reason");
                System.out.println("  Banefire reason (before the land): " + r);
                check(r.contains("red"), "Banefire's reason names red: " + r);
            }
            if (ScriptPolicy.str(o, "label").startsWith("Cast Starstorm")) {
                String r = ScriptPolicy.str(o, "reason");
                System.out.println("  Starstorm reason (before the land): " + r);
                check(r.contains("needs 2 more") && r.contains("red"), "Starstorm needs 2 more, red: " + r);
            }
        }
        check(maybes == 0, "no card is marked as maybe affordable: " + maybes);
        // the other steps: no attack question without creatures, no stop in your end step, upkeep or draw step
        check(!EngineQaTests.asked(you, "attack", 1), "no attack question without creatures");
        JsonObject t3 = firstPriority(you, 3);
        System.out.println("  first question of turn 3: " + (t3 == null ? null : phase(t3)));
        check(t3 != null && phase(t3).equals("MAIN1"), "turn 3 went past upkeep and draw to main phase 1 (the land drop)");
        synchronized (you.received()) {
            for (JsonObject m : you.received())
                if (isDecision(m, "priority") && m.has("state") && turn(m) == 1 && phase(m).equals("END_OF_TURN")) throw new AssertionError("stopped in your own end step");
        }
    }

    /** Two Mountains and Banefire: X = 1 is a real play, so main phase 1 still stops after the land. */
    static void autoAdvanceKeepsXSpell() throws Exception {
        ScriptPolicy you = smart(null, "{'kind':'priority','pick':'Play Mountain'}", "{'concede':true,'if':{'turn':3}}");
        game("r19-autoadvance-xred.state", you, policy("{'concede':true,'if':{'turn':4}}"));
        List<String> stops = mainStops(you, 1, "Mountain");
        System.out.println("  turn 1 main stops=" + stops);
        check(stops.size() >= 2 && stops.contains("MAIN2"), "main phase stops kept with Banefire castable for X = 1: " + stops);
        check(!idleCaption(you, 1), "no auto-advance caption");
    }

    /** An activated ability you can pay for (Prodigal Pyromancer) is a genuine option: still stops. */
    static void autoAdvanceKeepsAbility() throws Exception {
        ScriptPolicy you = smart(null, "{'kind':'priority','pick':'Play Plains'}", "{'concede':true,'if':{'turn':3}}");
        game("r19-autoadvance-ability.state", you, policy("{'concede':true,'if':{'turn':4}}"));
        List<String> stops = mainStops(you, 1, "Plains");
        System.out.println("  turn 1 main stops=" + stops);
        check(stops.size() >= 2, "main phase stops kept with an ability to use: " + stops);
        check(!idleCaption(you, 1), "no auto-advance caption");
    }

    /** Hold: the owner's hand, but Hold pressed with the land: main phase 1 still stops once (Hold is respected). */
    static void autoAdvanceRespectsHold() throws Exception {
        ScriptPolicy base = smart(null, "{'kind':'priority','pick':'Play Plains'}", "{'concede':true,'if':{'turn':3}}");
        ScriptPolicy you = new ScriptPolicy(new ArrayList<>()) {
            boolean held = false;
            @Override
            public synchronized JsonObject onMessage(JsonObject msg) {
                JsonObject r = base.onMessage(msg);
                received().add(msg);
                if (r != null && !held && r.has("smartStops") && isDecision(msg, "priority")) { r.getAsJsonObject("smartStops").addProperty("hold", true); held = true; }
                return r;
            }
            @Override
            public int intentsLeft() { return base.intentsLeft(); }
        };
        game("r19-autoadvance-owner.state", you, policy("{'concede':true,'if':{'turn':4}}"));
        List<String> stops = mainStops(you, 1, "Plains");
        System.out.println("  turn 1 main stops with Hold=" + stops);
        check(stops.size() >= 2, "Hold kept the stop after the land: " + stops);
    }

    /** One Mountain, Banefire castable only for X = 0: not affordable (with the X reason), and turn 1 moves on by itself. */
    static void autoAdvanceXZero() throws Exception {
        ScriptPolicy you = smart(null, "{'concede':true,'if':{'turn':3}}");
        game("r19-autoadvance-xzero.state", you, policy("{'concede':true,'if':{'turn':4}}"));
        List<String> stops = mainStops(you, 1, "Mountain");
        System.out.println("  turn 1 main stops=" + stops + " caption=" + idleCaption(you, 1));
        check(stops.isEmpty(), "no main-phase stop with only Banefire for X = 0: " + stops);
        check(idleCaption(you, 1), "the calm caption was sent");
        // with the setting off the stop shows Banefire as not affordable, no "?", and says why
        ScriptPolicy off = smart(false, "{'concede':true,'if':{'turn':3}}");
        game("r19-autoadvance-xzero.state", off, policy("{'concede':true,'if':{'turn':4}}"));
        JsonObject first = firstPriority(off, 1);
        JsonObject bf = PlayZoneTests.option(first, "Cast Banefire");
        System.out.println("  Banefire option: " + bf);
        check(bf != null && bf.has("affordable") && !bf.get("affordable").getAsBoolean(), "Banefire is not offered as affordable");
        check(bf.has("maybe") && !bf.get("maybe").getAsBoolean(), "no \"?\" for it");
        check(ScriptPolicy.str(bf, "reason").contains("X of 1 or more"), "the reason names X: " + ScriptPolicy.str(bf, "reason"));
    }

    static JsonObject firstPriority(ScriptPolicy p, int t) {
        synchronized (p.received()) {
            for (JsonObject m : p.received()) if (isDecision(m, "priority") && m.has("state") && turn(m) == t) return m;
        }
        return null;
    }

    // ------------------------------------------------------------------ #11 tutors

    /** Every log line this seat received, in order. */
    static List<String> logLines(ScriptPolicy p) {
        List<String> out = new ArrayList<>();
        synchronized (p.received()) {
            for (JsonObject m : p.received()) if (m.has("log") && m.get("log").isJsonArray()) for (JsonElement e : m.getAsJsonArray("log")) out.add(e.getAsString());
        }
        return out;
    }

    static List<String> infos(ScriptPolicy p) {
        List<String> out = new ArrayList<>();
        synchronized (p.received()) { for (JsonObject m : p.received()) if ("info".equals(ScriptPolicy.str(m, "type"))) out.add(ScriptPolicy.str(m, "text")); }
        return out;
    }

    /** The "nextDraw" name in this message's state for the named player, or null. */
    static String nextDraw(JsonObject m, String player) {
        if (m == null || !m.has("state")) return null;
        for (JsonElement e : m.getAsJsonObject("state").getAsJsonArray("players")) {
            JsonObject pj = e.getAsJsonObject();
            if (player.equals(ScriptPolicy.str(pj, "name"))) return pj.has("nextDraw") ? ScriptPolicy.str(pj.getAsJsonObject("nextDraw"), "name") : null;
        }
        return null;
    }

    /**
     * Cast a tutor from r19-tutors.state and pick target. top = the card must end on top of the library (not in hand) and be
     * the card drawn on turn 3; else it must be in hand right after (Gamble: in hand or discarded at random).
     */
    static void tutor(String spell, String target, boolean top, String... extra) throws Exception {
        List<String> intents = new ArrayList<>();
        intents.add("{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Cast " + spell + "'}");
        for (String x : extra) intents.add(x);
        intents.add("{'pick':'" + target + "'}");
        intents.add("{'concede':true,'if':{'turn':3,'phase':'MAIN1'}}");
        ScriptPolicy you = policy(intents.toArray(new String[0]));
        ScriptPolicy opp = policy("{'concede':true,'if':{'turn':4}}");
        game("r19-tutors.state", you, opp);
        JsonObject end1 = PlayZoneTests.lastOfTurn(you, 1);
        List<String> hand1 = LiveTests.hand(end1, "You");
        List<String> grave1 = LiveTests.graveyard(end1, "You");
        System.out.println("  " + spell + ": end of turn 1 hand=" + hand1 + " graveyard=" + grave1 + " nextDraw=" + nextDraw(end1, "You"));
        check(grave1.contains(spell) || hand1.contains(spell) == false, spell + " was cast");
        check(!hand1.contains(spell), spell + " left the hand (cast)");
        if (top) {
            check(!hand1.contains(target), target + " is NOT in hand after " + spell + ": " + hand1);
            check(target.equals(nextDraw(end1, "You")), "your view says the next draw is " + target + ": " + nextDraw(end1, "You"));
            // the opponent never sees it
            synchronized (opp.received()) {
                for (JsonObject m : opp.received()) check(nextDraw(m, "You") == null, "the opponent's view never carries your next draw");
            }
            JsonObject t3 = null;
            synchronized (you.received()) {
                for (JsonObject m : you.received()) if (m.has("state") && m.get("state").isJsonObject() && turn(m) == 3 && phase(m).equals("MAIN1")) { t3 = m; break; }
            }
            List<String> hand3 = LiveTests.hand(t3, "You");
            System.out.println("  turn 3 hand=" + hand3 + " info=" + infos(you));
            List<String> drawn = new ArrayList<>(hand3);
            for (String h : hand1) drawn.remove(h);
            check(drawn.equals(List.of(target)), "the turn 3 draw was exactly " + target + ": " + drawn);
            check(infos(you).stream().anyMatch(t -> t.startsWith(target + " is on top of your library") && t.contains("next turn")),
                    "the caster was told: " + infos(you));
            check(nextDraw(t3, "You") == null, "after the draw the hint is gone");
            int logAt = -1, infoAt = -1;
            synchronized (you.received()) {
                for (int i = 0; i < you.received().size(); i++) {
                    JsonObject m = you.received().get(i);
                    if (logAt < 0 && m.has("log") && m.get("log").toString().contains("Resolved: " + spell)) logAt = i;
                    if (infoAt < 0 && "info".equals(ScriptPolicy.str(m, "type"))) infoAt = i;
                }
            }
            check(logAt >= 0 && infoAt > logAt, "the note comes after the resolve line (log at " + logAt + ", note at " + infoAt + ")");
        } else if (spell.equals("Gamble")) {
            check(hand1.contains(target) || grave1.contains(target), target + " went to hand (then maybe discarded at random): " + hand1 + " / " + grave1);
            check(nextDraw(end1, "You") == null, "no next-draw hint");
        } else {
            check(hand1.contains(target), target + " is in hand after " + spell + ": " + hand1);
            check(nextDraw(end1, "You") == null, "no next-draw hint");
        }
        String line = logLines(you).stream().filter(l -> l.contains(spell + " - ") && l.contains("search")).findFirst().orElse(null);
        System.out.println("  log: " + line);
        if (line != null) {
            check(!line.matches(".*\\b(reveals|puts|shuffles)\\b.*"), "the log line has no third-person verbs after You: " + line);
            if (top) check(line.contains("then shuffle and put it on top of your library"), "the log says the card goes on top after the shuffle: " + line);
        }
    }

    /** A shuffle after the tutor (Evolving Wilds) makes the top unknown again: the hint goes away. */
    static void tutorThenShuffle() throws Exception {
        ScriptPolicy you = policy("{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Cast Enlightened Tutor'}", "{'pick':'Timely Ward'}",
                "{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Evolving Wilds'}", "{'pick':'Island'}",
                "{'concede':true,'if':{'turn':3,'phase':'MAIN1'}}");
        game("r19-tutors.state", you, policy("{'concede':true,'if':{'turn':4}}"));
        boolean seen = false;
        synchronized (you.received()) { for (JsonObject m : you.received()) if ("Timely Ward".equals(nextDraw(m, "You"))) seen = true; }
        JsonObject end1 = PlayZoneTests.lastOfTurn(you, 1);
        System.out.println("  hint seen=" + seen + " end of turn 1 nextDraw=" + nextDraw(end1, "You") + " battlefield has Wilds=" + (LiveTests.cardIn(end1, "You", "Evolving Wilds") != null));
        check(seen, "the hint was shown after the tutor");
        check(LiveTests.cardIn(end1, "You", "Evolving Wilds") == null, "Evolving Wilds was used (the library was shuffled)");
        check(nextDraw(end1, "You") == null, "after the shuffle the top card is unknown: no hint");
    }

    static void tutorEnlightened() throws Exception { tutor("Enlightened Tutor", "Timely Ward", true); }
    static void tutorMystical() throws Exception { tutor("Mystical Tutor", "Lightning Bolt", true); }
    static void tutorWorldly() throws Exception { tutor("Worldly Tutor", "Grizzly Bears", true); }
    static void tutorVampiric() throws Exception { tutor("Vampiric Tutor", "Wrath of God", true); }
    static void tutorDemonic() throws Exception { tutor("Demonic Tutor", "Wrath of God", false); }
    static void tutorDiabolic() throws Exception { tutor("Diabolic Tutor", "Timely Ward", false); }
    static void tutorIdyllic() throws Exception { tutor("Idyllic Tutor", "Timely Ward", false); }
    static void tutorFabricate() throws Exception { tutor("Fabricate", "Sol Ring", false); }
    static void tutorGamble() throws Exception { tutor("Gamble", "Wrath of God", false); }
    static void tutorTrinketMage() throws Exception { tutor("Trinket Mage", "Sol Ring", false, "{'kind':'confirm','pick':'Yes'}"); }

    // ------------------------------------------------------------------ #11 / #14 wording (the generator, not one card)

    static void same(String got, String want) {
        System.out.println("  " + got);
        check(want.equals(got), "expected: " + want + " / got: " + got);
    }

    static void subgameWords() {
        // 0.3.3: the end of a subgame (Shahrazad): players in seat order, what Forge says, what the table says
        for (String[] w : new String[][] {
                { "You|Rival", "Rival wins. You loses.", "Rival wins. You lose." },
                { "You|Rival", "You wins. Rival loses.", "You win. Rival loses." },
                { "Alice|You|Bob", "Bob wins. Alice, You loses.", "Bob wins. You and Alice lose." },
                { "You|Alice|Bob|Carol", "You wins. Alice, Bob, Carol loses.", "You win. Alice, Bob and Carol lose." },
                { "Alice|Bob", "Alice wins. Bob loses.", "Alice wins. Bob loses." },
                { "You|Ann, who wins. Often", "Ann, who wins. Often wins. You loses.", "Ann, who wins. Often wins. You lose." },
                { "A|A, B|B|C", "C wins. A, A, B, B loses.", "C wins. A, A, B and B lose." },
                { "A|B|A, B|C", "A, B wins. A, B, C loses.", "A, B wins. A, B, C loses." },   // read in two ways: as it is
                { "You|Rival", "in a draw.", "in a draw." } }) {
            String s = w[1].startsWith("in") ? "Subgame ended " : "Subgame ended. ";
            same(LiveGame.Subgames.words(List.of(w[0].split("\\|")), s + w[1]), s + w[2]);
        }
    }

    static void logWords() {
        same(Decider.cleanLog("Resolve Stack: Enlightened Tutor - You searches their library for an artifact or enchantment card, reveals it, puts it, then shuffles."),
                "Resolved: Enlightened Tutor - You search your library for an artifact or enchantment card, reveal it, then shuffle and put it on top of your library.");
        same(Decider.cleanLog("Resolve Stack: Vampiric Tutor - You searches their library for a card, puts it, then shuffles. You loses 2 life."),
                "Resolved: Vampiric Tutor - You search your library for a card, then shuffle and put it on top of your library. You lose 2 life.");
        same(Decider.cleanLog("Resolve Stack: Enlightened Tutor - Brannoc searches their library for an artifact or enchantment card, reveals it, puts it, then shuffles."),
                "Resolved: Enlightened Tutor - Brannoc searches their library for an artifact or enchantment card, reveals it, then shuffles and puts it on top of their library.");
        same(Decider.cleanLog("Resolve Stack: Long-Term Plans - You searches their library for a card, puts it, then shuffles."),
                "Resolved: Long-Term Plans - You search your library for a card, then shuffle and put it third from the top of your library.");
        same(Decider.cleanLog("Resolve Stack: Diabolic Tutor - You searches their library for a card, reveals it, puts it into their hand, then shuffles."),
                "Resolved: Diabolic Tutor - You search your library for a card, reveal it, put it into your hand, then shuffle.");
        same(Decider.cleanLog("Resolve Stack: Evolving Wilds - You searches their library for a basic land card, puts it onto the battlefield tapped, then shuffles."),
                "Resolved: Evolving Wilds - You search your library for a basic land card, put it onto the battlefield tapped, then shuffle.");
        same(Decider.cleanText("Merfolk Looter - You draws a card, then discards a card.", null), "Merfolk Looter - You draw a card, then discard a card.");
        same(Decider.cleanText("You sacrifices a creature and loses 2 life.", null), "You sacrifice a creature and lose 2 life.");
        same(Decider.cleanText("You mills three cards.", null), "You mill three cards.");
        same(Decider.cleanText("You puts a +1/+1 counter on Grizzly Bears and draws a card.", null), "You put a +1/+1 counter on Grizzly Bears and draw a card.");
        same(Decider.cleanText("You exiles target creature and its controller gains 3 life.", null), "You exile target creature and its controller gains 3 life.");
        same(Decider.cleanText("Target opponent reveals their hand. You choose a card from it and that player discards that card.", null),
                "Target opponent reveals their hand. You choose a card from it and that player discards that card.");
        same(Decider.cleanText("Ponder - Look at the top three cards of your library, then put them back in any order. You may have that player shuffle their library. You draws a card.", null),
                "Ponder - Look at the top three cards of your library, then put them back in any order. You may shuffle your library. You draw a card.");
        same(Decider.cleanText("Intuition - You searches their library for three cards reveals them. Alice chooses one. You puts that card into their hand and the rest into their graveyard.", null),
                "Intuition - You search your library for three cards and reveal them. Alice chooses one. You put that card into your hand and the rest into your graveyard.");
        same(Decider.cleanText("Ponder - Look at the top 3 cards of Your library.", null), "Ponder - Look at the top 3 cards of your library.");
        // card names that end in a zone word are left alone
        same(Decider.cleanText("Cast Sythis, Harvest's Hand (You, #181)", null), "Cast Sythis, Harvest's Hand (You, #181)");
        same(Decider.cleanText("Zuko's Exile - Exile target artifact, creature, or enchantment.", null), "Zuko's Exile - Exile target artifact, creature, or enchantment.");
        same(Decider.cleanText("Kolaghan's Command - Target player discards a card.", null), "Kolaghan's Command - Target player discards a card.");
        // #14: the face-down reveal
        String raw = Decider.cleanText("Face-down card leaves the Brannoc's Battlefield:  Brannoc's graveyard", null);
        System.out.println("  cleaned: " + raw);
        same(LogWords.revealNotice(raw, List.of("Fell the Mighty"), "Brannoc", false), "Brannoc's face-down card (Fell the Mighty) went to their graveyard");
        same(LogWords.revealNotice(Decider.cleanText("Face-down card leaves the Brannoc's Battlefield:  Brannoc's exile", null), List.of("Fell the Mighty"), "Brannoc", false),
                "Brannoc's face-down card (Fell the Mighty) was exiled");
        same(LogWords.revealNotice(Decider.cleanText("Face-down card leaves the You's Battlefield:  your hand", null), List.of("Akroma"), "You", true),
                "Your face-down card (Akroma) returned to your hand");
        same(LogWords.revealNotice(Decider.cleanText("Face-down card leaves the Bob's Stack:  Bob's graveyard", null), List.of("Ainok Survivalist"), "Bob", false),
                "Bob's face-down spell (Ainok Survivalist) went to their graveyard");
        same(LogWords.revealNotice("Bob reveals Lightning Bolt", List.of("Lightning Bolt"), "Bob", false), "Bob reveals Lightning Bolt");
        same(Decider.cleanText("Looking at the Bob's Graveyard", null), "Looking at Bob's graveyard");
    }

    /** Debug: run every line of the file named by R19_CORPUS through Decider.cleanText into <file>.out (the wording sweep). */
    static void probeWords() throws Exception {
        String f = System.getenv("R19_CORPUS");
        if (f == null) return;
        List<String> out = new ArrayList<>();
        for (String l : java.nio.file.Files.readAllLines(java.nio.file.Path.of(f))) {
            String c = l.contains(": ") && l.indexOf(": ") < 24 ? Decider.cleanLog(l) : Decider.cleanText(l, null);
            out.add(c == null ? "" : c);
        }
        java.nio.file.Files.write(java.nio.file.Path.of(f + ".out"), out);
        System.out.println("  " + out.size() + " lines");
    }

    static void probeOwner() throws Exception {
        ScriptPolicy you = smart(null, "{'kind':'priority','pick':'Play Plains'}", "{'concede':true,'if':{'turn':3}}");
        game("r19-autoadvance-owner.state", you, policy("{'concede':true,'if':{'turn':4}}"));
        dump(you);
    }
}
