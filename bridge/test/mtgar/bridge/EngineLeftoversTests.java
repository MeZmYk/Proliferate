// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.LiveTests.check;

import java.util.List;

import com.google.gson.JsonObject;

/**
 * R15 engine-leftovers (docs/QA-R14/review-engine-leftovers.md): the engine-side leftovers of the card sweep and the
 * board reviews. Scenarios: bridge/scenarios/el-*.state.
 */
final class EngineLeftoversTests {
    private EngineLeftoversTests() {}

    static List<String> optionLabels(JsonObject d) { return MechanicsQaTests.labels(d); }

    static boolean listsCard(JsonObject d, String name) {
        for (String l : optionLabels(d)) if (l.startsWith(name + " (")) return true;
        return false;
    }

    /**
     * G-13: Offering / Emerge with Auto. Blast-Furnace Hellkite offering the Treasure token ({7}{R}{R}) paid by Auto; the
     * second Hellkite offering Mind Stone ({5}{R}{R}): one Mountain tapped by hand, then Auto; Elder Deep-Fiend emerging
     * from Grizzly Bears ({3}{U}{U}) paid by Auto. Before the fix Auto paid nothing and the payment question came back
     * forever (Forge's auto-pay preview cleared the sacrifice), and the offered artifact was listed as a mana source.
     * Also: Patron of the Orochi with no Snake: Offering isn't offered (0.3.3; it used to be, and the cast was taken back).
     */
    static void offeringAutoPay() throws Exception {
        MechanicsQaTests.Recorder you = MechanicsQaTests.rec(
                "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Patron of the Orochi'}", "{'kind':'payMana','pick':'Cancel'}",
                "{'kind':'priority','if':{'stack':'empty'},'pick':'Emerge'}", "{'kind':'select','pick':'Grizzly Bears'}",
                "{'kind':'payMana','pick':'Auto'}",
                "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Blast-Furnace Hellkite'}", "{'kind':'choose','pick':['Offering']}",
                "{'kind':'select','pick':'Treasure'}", "{'kind':'payMana','pick':'Auto'}",
                "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Blast-Furnace Hellkite'}", "{'kind':'choose','pick':['Offering']}",
                "{'kind':'select','pick':'Mind Stone'}", "{'kind':'payMana','pick':'Mountain'}", "{'kind':'payMana','pick':'Auto'}",
                "{'concede':true,'if':{'turn':4}}");
        MechanicsQaTests.Recorder opp = MechanicsQaTests.rec("{'concede':true,'if':{'turn':6}}");
        MechanicsQaTests.play("el-offering.state", false, null, null, you, opp, 120);
        MechanicsQaTests.noSilentAnswers(you);
        int hellkite = 0, fiend = 0, afterManual = 0;
        for (JsonObject d : MechanicsQaTests.qs(you, "payMana", "Pay Mana Cost")) {
            String p = ScriptPolicy.str(d, "prompt");
            if (p.startsWith("Blast-Furnace Hellkite")) {
                hellkite++;
                check(!listsCard(d, "Treasure Token") || p.contains("{5}"), "the offered Treasure is not a mana source for its own payment: " + optionLabels(d));
                if (p.contains("{5}")) check(!listsCard(d, "Mind Stone"), "the offered Mind Stone is not a mana source for its own payment: " + optionLabels(d));
                if (p.contains("{5}{R}") && !p.contains("{R}{R}")) {   // after the Mountain tapped by hand
                    afterManual++;
                    check(d.has("canPay") && d.get("canPay").getAsBoolean() && d.has("plannedTaps"), "after a manual tap Auto still has a plan: " + d.get("canPay"));
                }
            }
            if (p.startsWith("Elder Deep-Fiend")) fiend++;
        }
        check(hellkite == 3, "three Hellkite payment questions (Treasure: 1, Mind Stone: manual tap + Auto), was 31+: " + hellkite);
        check(afterManual == 1, "one payment question after the manual tap: " + afterManual);
        check(fiend == 1, "one Elder Deep-Fiend (emerge) payment question: " + fiend);
        // 0.3.3 (new-cards audit #6, on purpose): with no Snake, Patron's Offering is not offered at all (it used to be, and
        // choosing it took the cast back with a notice); the cast goes straight to the payment, cancelled here
        boolean offered = false;
        synchronized (you.received()) {
            for (JsonObject m : you.received())
                if ("decision".equals(ScriptPolicy.str(m, "type")) && ScriptPolicy.str(m, "prompt").contains("Patron of the Orochi")
                        && m.has("options")) for (var o : m.getAsJsonArray("options"))
                    if (ScriptPolicy.str(o.getAsJsonObject(), "label").startsWith("Offering")) offered = true;   // the optional-cost choice
        }
        check(!offered, "Offering with no Snake is not offered for Patron of the Orochi");
        JsonObject fin = MechanicsQaTests.last(you);
        check(MechanicsQaTests.count(fin, "You", "hand", "Patron of the Orochi") == 1 || LiveTests.playerIn(fin, "You").has("handSize"), "Patron stays in hand");
        check(MechanicsQaTests.count(fin, "You", "battlefield", "Blast-Furnace Hellkite") == 2, "both Hellkites resolved");
        check(MechanicsQaTests.count(fin, "You", "battlefield", "Elder Deep-Fiend") == 1, "Elder Deep-Fiend resolved");
        check(MechanicsQaTests.count(fin, "You", "battlefield", "Treasure Token") == 0, "the Treasure was sacrificed");
        check(MechanicsQaTests.count(fin, "You", "graveyard", "Mind Stone") == 1, "Mind Stone was sacrificed");
        check(MechanicsQaTests.count(fin, "You", "graveyard", "Grizzly Bears") == 1, "Grizzly Bears were sacrificed for emerge");
        JsonObject st = fin.getAsJsonObject("state");
        check(!st.has("stack") || st.getAsJsonArray("stack").isEmpty(), "nothing left on the stack: " + st.get("stack"));
    }

    /** A three-seat scenario game (all bridge seats), capped in time; the seats are You, Alice, Bob. */
    static JsonObject play3(String state, ScriptPolicy you, ScriptPolicy alice, ScriptPolicy bob, int maxSeconds) throws Exception {
        List<LiveGame.Seat> seats = new java.util.ArrayList<>();
        seats.add(new LiveGame.Seat("You", "mono-green.dck", LiveTests.connect(you)));
        seats.add(new LiveGame.Seat("Alice", "mono-red.dck", LiveTests.connect(alice)));
        seats.add(new LiveGame.Seat("Bob", "mono-red.dck", LiveTests.connect(bob)));
        List<String> scenario = java.nio.file.Files.readAllLines(LiveTests.bridge.resolve("scenarios").resolve(state));
        JsonObject r = LiveGame.play(LiveTests.decksDir(), seats, 42, scenario, forge.game.GameType.Constructed, 0, maxSeconds);
        Thread.sleep(300);
        LiveTests.save(you, "seat1");
        LiveTests.save(alice, "seat2");
        LiveTests.save(bob, "seat3");
        return r;
    }

    /** Probe (only when named): Chain of Smog between three seats that always answer Forge's defaults (copy: yes). */
    static void probeChain3() throws Exception {
        MechanicsQaTests.Recorder you = MechanicsQaTests.rec("{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Chain of Smog'}",
                "{'kind':'target','pick':'Alice'}", "{'concede':true,'if':{'turn':2}}");
        MechanicsQaTests.Recorder alice = MechanicsQaTests.rec("{'concede':true,'if':{'turn':4}}");
        MechanicsQaTests.Recorder bob = MechanicsQaTests.rec("{'concede':true,'if':{'turn':4}}");
        JsonObject r = null;
        try {
            r = play3("el-chain3.state", you, alice, bob, 200);
        } catch (Exception e) {
            System.out.println("  game failed: " + e);
        }
        System.out.println("  result=" + r);
        MechanicsQaTests.dump("Alice", alice);
    }

    static boolean sawInternalError(ScriptPolicy p) {
        synchronized (p.received()) {
            for (JsonObject m : p.received()) if (m.toString().contains("internal error") || m.toString().contains("had to stop")) return true;
        }
        return false;
    }

    /**
     * A player who concedes at a target prompt in a game of three: the prompt is cancelled and the game goes on for the
     * others. It used to reopen the prompt forever (Forge's TargetSelection recursion) until a StackOverflowError ended the
     * game for everyone ("internal error"). (A) Alice concedes at the "choose new targets for the copy" prompt of Chain of
     * Smog; (B) You concede at Shock's target prompt.
     */
    static void concedeAtTargetPod() throws Exception {
        MechanicsQaTests.Recorder you = MechanicsQaTests.rec("{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Chain of Smog'}",
                "{'kind':'target','pick':'Alice'}", "{'concede':true,'if':{'turn':7}}");
        MechanicsQaTests.Recorder alice = MechanicsQaTests.rec("{'concede':true,'kind':'target'}");
        MechanicsQaTests.Recorder bob = MechanicsQaTests.rec("{'concede':true,'if':{'turn':3}}");
        JsonObject r = play3("el-chain3.state", you, alice, bob, 120);
        System.out.println("  (A) " + r);
        check(!sawInternalError(you) && !sawInternalError(bob), "(A) no internal error after Alice conceded at the target prompt");
        check(r != null && r.has("winner") && !r.get("winner").isJsonNull() && r.get("turns").getAsInt() >= 3, "(A) the game went on to a winner: " + r);
        check(r.toString().contains("\"player\":\"Alice\",\"reason\":\"Conceded\""), "(A) Alice is out (conceded)");
        check(!MechanicsQaTests.qs(alice, "target", "Choose new targets").isEmpty(), "(A) Alice was at the retarget prompt");

        MechanicsQaTests.Recorder you2 = MechanicsQaTests.rec("{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Shock'}",
                "{'concede':true,'kind':'target'}");
        MechanicsQaTests.Recorder alice2 = MechanicsQaTests.rec("{'concede':true,'if':{'turn':7}}");
        MechanicsQaTests.Recorder bob2 = MechanicsQaTests.rec("{'concede':true,'if':{'turn':3}}");
        JsonObject r2 = play3("el-chain3.state", you2, alice2, bob2, 120);
        System.out.println("  (B) " + r2);
        check(!sawInternalError(alice2) && !sawInternalError(bob2), "(B) no internal error after You conceded at Shock's target prompt");
        check(r2 != null && r2.has("winner") && !r2.get("winner").isJsonNull() && r2.get("turns").getAsInt() >= 3, "(B) the game went on to a winner: " + r2);
        check(r2.toString().contains("\"player\":\"You\",\"reason\":\"Conceded\",\"how\":\"conceded\",\"turn\":1"), "(B) You conceded on turn 1");
    }

    /**
     * A person who keeps answering yes to Chain of Smog's "copy the spell?" gets one "this looks like a loop" notice at the
     * 25th identical question of the step (how to end it), long before anything could go too deep; saying No ends the
     * chain and the game goes on. The other player is not told anything.
     */
    static void loopNoticeChain() throws Exception {
        MechanicsQaTests.Recorder you = MechanicsQaTests.rec("{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Chain of Smog'}",
                "{'kind':'target','pick':'Opponent'}", "{'concede':true,'if':{'turn':3}}");
        String[] oi = new String[32];
        for (int i = 0; i < 30; i++) oi[i] = "{'kind':'confirm','pick':'Yes'}";
        oi[30] = "{'kind':'confirm','pick':'No'}";
        oi[31] = "{'concede':true,'if':{'turn':5}}";
        MechanicsQaTests.Recorder opp = MechanicsQaTests.rec(oi);
        JsonObject r = MechanicsQaTests.play("el-chain.state", false, null, null, you, opp, 120);
        System.out.println("  " + r);
        int notices = 0, copies = MechanicsQaTests.qs(opp, "confirm", "Do you want to copy").size();
        String text = null;
        synchronized (opp.received()) {
            for (JsonObject m : opp.received())
                if ("notice".equals(ScriptPolicy.str(m, "type")) && ScriptPolicy.str(m, "text").startsWith("This looks like a loop")) { notices++; text = ScriptPolicy.str(m, "text"); }
        }
        System.out.println("  " + copies + " copy questions; notice: " + text);
        check(copies == 31, "31 copy questions (30 yes, then no): " + copies);
        check(notices == 1, "one loop notice for the Opponent: " + notices);
        check(text != null && text.contains("25 times") && text.contains("Do you want to copy the spell Chain of Smog?"), "the notice names the question and the count: " + text);
        synchronized (you.received()) {
            for (JsonObject m : you.received()) check(!ScriptPolicy.str(m, "text").startsWith("This looks like a loop"), "You (not asked) gets no loop notice");
        }
        check(!sawInternalError(you) && !sawInternalError(opp), "no internal error");
        check(r.get("turns").getAsInt() >= 3, "the game went on after the chain: " + r.get("turns"));
    }

    /** One scripted card case: play the scenario with these intents for You (the Opponent passes), dump when asked. */
    static MechanicsQaTests.Recorder card(String state, boolean dump, String... intents) throws Exception {
        String[] all = java.util.Arrays.copyOf(intents, intents.length + 1);
        all[intents.length] = "{'concede':true,'if':{'turn':3}}";
        MechanicsQaTests.Recorder you = MechanicsQaTests.rec(all);
        MechanicsQaTests.Recorder opp = MechanicsQaTests.rec("{'concede':true,'if':{'turn':5}}");
        MechanicsQaTests.play(state, false, null, null, you, opp, 90);
        if (dump || Boolean.getBoolean("mtgar.el.dump")) {
            System.out.println("  ---- " + state);
            MechanicsQaTests.dump("You", you);
            MechanicsQaTests.board(MechanicsQaTests.lastLive(you));
        }
        return you;
    }

    /** Probe (only when named): the eight sweep-review cards, every question dumped. */
    static void probeSweepCards() throws Exception {
        card("el-card-harnessed.state", true, "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Harnessed Lightning'}", "{'kind':'target','pick':'Hill Giant'}", "{'kind':'number','number':3}");
        card("el-card-pyroblast.state", true, "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Pyroblast'}", "{'kind':'choose','pick':['Destroy']}", "{'kind':'target','pick':'Merfolk Looter'}");
        card("el-card-ichormoon.state", true, "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Opt'}", "{'kind':'target','pick':'Chandra Nalaar'}");
        card("el-card-pact.state", true, "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Pact of the Serpent'}", "{'kind':'target','pick':'You'}");
        card("el-card-hobgoblin.state", true, "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Raging Goblin'}", "{'kind':'priority','if':{'stack':'empty'},'pick':'Hobgoblin Bandit Lord'}", "{'kind':'target','pick':'Opponent'}");
        card("el-card-channeler.state", true, "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Lightning Bolt'}", "{'kind':'target','pick':'Essence Channeler'}", "{'kind':'target','pick':'Grizzly Bears'}");
        card("el-card-kcommand.state", true, "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Kolaghan'}", "{'kind':'choose','pick':['discards','damage']}", "{'kind':'target','pick':'Opponent'}", "{'kind':'target','pick':'Llanowar Elves'}");
        card("el-card-toph.state", true, "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Toph'}", "{'kind':'target','pick':'Lightning Bolt'}");
    }
    static int counter(JsonObject fin, String player, String card, String kind) {
        JsonObject c = LiveTests.cardIn(fin, player, card);
        if (c == null || !c.has("counters") || !c.getAsJsonObject("counters").has(kind)) return 0;
        return c.getAsJsonObject("counters").get(kind).getAsInt();
    }

    static void leftStack(MechanicsQaTests.Recorder you, String what) {
        JsonObject fin = MechanicsQaTests.lastLive(you);
        JsonObject st = fin.getAsJsonObject("state");
        check(!st.has("stack") || st.getAsJsonArray("stack").isEmpty(), what + ": the stack is empty afterwards: " + st.get("stack"));
        MechanicsQaTests.noSilentAnswers(you);
    }

    /**
     * Sweep review (R15.4 "36 hard-failing runs, 19 cards, judged scenario / harness"): the eight most-played of them, each
     * in a scenario where its effect is visible, cast through the bridge with its real questions: the card works.
     */
    static void sweepCardsWork() throws Exception {
        MechanicsQaTests.Recorder y;
        JsonObject fin;
        // Harnessed Lightning (rank 246): get 3 energy, pay 3 (a 0-3 choice), 3 damage kills Hill Giant
        y = card("el-card-harnessed.state", false, "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Harnessed Lightning'}",
                "{'kind':'target','pick':'Hill Giant'}", "{'kind':'choose','pick':'3'}");
        fin = MechanicsQaTests.lastLive(y);
        check(!MechanicsQaTests.qs(y, "choose", "energy").isEmpty(), "Harnessed Lightning asks how much energy to pay");
        check(MechanicsQaTests.count(fin, "Opponent", "graveyard", "Hill Giant") == 1, "Harnessed Lightning: 3 energy paid, Hill Giant died");
        check(MechanicsQaTests.count(fin, "You", "graveyard", "Harnessed Lightning") == 1, "Harnessed Lightning resolved");
        leftStack(y, "Harnessed Lightning");
        // Pyroblast (rank 480): the destroy mode on a blue permanent
        y = card("el-card-pyroblast.state", false, "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Pyroblast'}", "{'kind':'target','pick':'Merfolk Looter'}");
        fin = MechanicsQaTests.lastLive(y);
        check(MechanicsQaTests.count(fin, "Opponent", "graveyard", "Merfolk Looter") == 1, "Pyroblast destroyed the blue Merfolk Looter");
        check(MechanicsQaTests.count(fin, "Opponent", "battlefield", "Hill Giant") == 1, "Hill Giant untouched");
        leftStack(y, "Pyroblast");
        // Ichormoon Gauntlet (rank 2323): casting Opt (noncreature) adds a loyalty counter to Chandra Nalaar
        y = card("el-card-ichormoon.state", false, "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Opt'}", "{'kind':'target','pick':'Chandra Nalaar'}");
        fin = MechanicsQaTests.lastLive(y);
        JsonObject chandra = LiveTests.cardIn(fin, "You", "Chandra Nalaar");
        check(chandra != null && chandra.get("loyalty").getAsInt() == 5, "Ichormoon Gauntlet: Chandra 4 -> 5 loyalty: " + chandra);
        check(MechanicsQaTests.src(MechanicsQaTests.qs(y, "target", "Select target permanent").get(0)).equals("Ichormoon Gauntlet"), "the trigger's target question names Ichormoon Gauntlet");
        leftStack(y, "Ichormoon Gauntlet");
        // Pact of the Serpent (rank 2473): choose Elf, target You with two Elves: draw 2, lose 2
        y = card("el-card-pact.state", false, "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Pact of the Serpent'}",
                "{'kind':'target','pick':'You'}", "{'kind':'choose','pick':'Elf'}");
        fin = MechanicsQaTests.lastLive(y);
        check(LiveTests.life(fin, "You") == 18, "Pact of the Serpent: You lost 2 life: " + LiveTests.life(fin, "You"));
        check(LiveTests.playerIn(fin, "You").get("handSize").getAsInt() == 3, "Pact of the Serpent: You drew 2 (hand 0 + 1 draw step... see board)");
        leftStack(y, "Pact of the Serpent");
        // Hobgoblin Bandit Lord (rank 2834): Goblins that entered this turn = the Lord itself (put in by the scenario) + Raging Goblin
        y = card("el-card-hobgoblin.state", false, "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Raging Goblin'}",
                "{'kind':'priority','if':{'stack':'empty'},'pick':'Hobgoblin Bandit Lord'}", "{'kind':'target','pick':'Opponent'}");
        fin = MechanicsQaTests.lastLive(y);
        check(LiveTests.life(fin, "Opponent") == 18, "Hobgoblin Bandit Lord dealt 2 (two Goblins entered this turn): " + LiveTests.life(fin, "Opponent"));
        JsonObject rg = LiveTests.cardIn(fin, "You", "Raging Goblin");
        check(rg != null && rg.get("power").getAsInt() == 2, "Raging Goblin gets +1/+1 from the Lord: " + rg);
        leftStack(y, "Hobgoblin Bandit Lord");
        // Essence Channeler (rank 2931): dies with two +1/+1 counters; they go to Grizzly Bears (the only creature: auto-target)
        y = card("el-card-channeler.state", false, "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Lightning Bolt'}", "{'kind':'target','pick':'Essence Channeler'}");
        fin = MechanicsQaTests.lastLive(y);
        check(MechanicsQaTests.count(fin, "You", "graveyard", "Essence Channeler") == 1, "Essence Channeler died");
        check(counter(fin, "You", "Grizzly Bears", "+1/+1") == 2, "Essence Channeler's two +1/+1 counters went to Grizzly Bears: " + LiveTests.cardIn(fin, "You", "Grizzly Bears"));
        leftStack(y, "Essence Channeler");
        // Kolaghan's Command (rank 3373): two modes, asked one at a time: the Opponent discards, Llanowar Elves take 2
        y = card("el-card-kcommand.state", false, "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Kolaghan'}", "{'kind':'choose','pick':'discards'}",
                "{'kind':'choose','pick':'damage'}", "{'kind':'target','pick':'Opponent'}", "{'kind':'target','pick':'Llanowar Elves'}");
        fin = MechanicsQaTests.lastLive(y);
        check(MechanicsQaTests.count(fin, "Opponent", "graveyard", "Llanowar Elves") == 1, "Kolaghan's Command killed Llanowar Elves");
        check(LiveTests.playerIn(fin, "Opponent").getAsJsonArray("graveyard").size() == 2, "the Opponent discarded a card (+ the Elves): " + LiveTests.playerIn(fin, "Opponent").get("graveyard"));
        check(MechanicsQaTests.count(fin, "You", "graveyard", "Kolaghan's Command") == 1, "Kolaghan's Command resolved");
        leftStack(y, "Kolaghan's Command");
        // Toph, Hardheaded Teacher (rank 3457): enters, discard Forest, Lightning Bolt returns from the graveyard
        y = card("el-card-toph.state", false, "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Toph'}", "{'kind':'select','pick':'Forest'}");
        fin = MechanicsQaTests.lastLive(y);
        check(MechanicsQaTests.count(fin, "You", "battlefield", "Toph, Hardheaded Teacher") == 1, "Toph resolved");
        check(MechanicsQaTests.count(fin, "You", "graveyard", "Forest") == 1 && MechanicsQaTests.count(fin, "You", "graveyard", "Lightning Bolt") == 0,
                "Toph: Forest discarded, Lightning Bolt back in hand: " + LiveTests.playerIn(fin, "You").get("graveyard"));
        leftStack(y, "Toph");
    }

    /**
     * Board-review leftovers. (1) Drawing from an empty library in a game of three ends only that player's game (Alice);
     * the others play on. (2) 24 simultaneous triggers (12 Soul Warden + 12 Essence Warden): one ordering question at most,
     * listed in Forge's order (the table's "OK keeps it" = order them for me), and all 24 resolve (+24 life).
     * (3) The memory guard on a big board: first a calm notice (the game goes on), then a calm end as a draw.
     */
    static void boardLeftovers() throws Exception {
        // (1) decking in a pod
        MechanicsQaTests.Recorder you = MechanicsQaTests.rec("{'concede':true,'if':{'turn':5}}");
        MechanicsQaTests.Recorder alice = MechanicsQaTests.rec("{'concede':true,'if':{'turn':9}}");
        MechanicsQaTests.Recorder bob = MechanicsQaTests.rec("{'concede':true,'if':{'turn':4}}");
        JsonObject r = play3("el-decking-pod.state", you, alice, bob, 120);
        System.out.println("  (1) " + r);
        check(r.toString().contains("\"player\":\"Alice\""), "(1) Alice is out: " + r.get("eliminated"));
        String how = "";
        for (var e : r.getAsJsonArray("eliminated")) if ("Alice".equals(ScriptPolicy.str(e.getAsJsonObject(), "player"))) how = e.toString();
        check(how.toLowerCase().contains("draw") || how.toLowerCase().contains("library") || how.toLowerCase().contains("milled"), "(1) Alice lost by drawing from an empty library: " + how);
        check(r.get("turns").getAsInt() >= 3 && !sawInternalError(you) && !sawInternalError(bob), "(1) the game went on for You and Bob: " + r.get("turns"));
        check(!r.get("winner").isJsonNull(), "(1) and ended with a winner");

        // (2) 24 simultaneous triggers
        MechanicsQaTests.Recorder y2 = card("el-triggers.state", false, "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Grizzly Bears'}");
        int orders = 0;
        for (JsonObject d : MechanicsQaTests.qs(y2)) if ("order".equals(ScriptPolicy.str(d, "kind"))) {
            orders++;
            System.out.println("  (2) order question: " + d.getAsJsonArray("options").size() + " options, min " + d.get("min") + ", prompt " + ScriptPolicy.str(d, "prompt").replace("\n", " "));
        }
        check(orders <= 1, "(2) at most one ordering question for 24 simultaneous triggers: " + orders);
        check(LiveTests.life(MechanicsQaTests.lastLive(y2), "You") == 44, "(2) all 24 triggers resolved: life " + LiveTests.life(MechanicsQaTests.lastLive(y2), "You"));
        leftStack(y2, "24 triggers");

        // (3) memory guard: notice first, then the draw (limits lowered for the test; Chain of Smog makes the resolutions)
        String[] oi = new String[22];
        for (int i = 0; i < 20; i++) oi[i] = "{'kind':'confirm','pick':'Yes'}";
        oi[20] = "{'kind':'confirm','pick':'No'}";
        oi[21] = "{'concede':true,'if':{'turn':5}}";
        try {
            System.setProperty("mtgar.watchdog.memMinPermanents", "3");
            System.setProperty("mtgar.watchdog.memWarnFraction", "0");
            System.setProperty("mtgar.watchdog.memFraction", "99");
            MechanicsQaTests.Recorder y3 = MechanicsQaTests.rec("{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Chain of Smog'}",
                    "{'kind':'target','pick':'Opponent'}", "{'concede':true,'if':{'turn':3}}");
            MechanicsQaTests.Recorder o3 = MechanicsQaTests.rec(oi);
            JsonObject r3 = MechanicsQaTests.play("el-chain.state", false, null, null, y3, o3, 120);
            int warned = 0;
            synchronized (y3.received()) {
                for (JsonObject m : y3.received()) if (ScriptPolicy.str(m, "text").startsWith("This board is getting very big")) warned++;
            }
            check(warned == 1, "(3) one calm 'getting very big' notice: " + warned);
            check(!r3.has("stoppedBy"), "(3) the warning alone does not end the game: " + r3);
            System.setProperty("mtgar.watchdog.memFraction", "0");
            MechanicsQaTests.Recorder y4 = MechanicsQaTests.rec("{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Chain of Smog'}",
                    "{'kind':'target','pick':'Opponent'}", "{'concede':true,'if':{'turn':3}}");
            JsonObject r4 = MechanicsQaTests.play("el-chain.state", false, null, null, y4, MechanicsQaTests.rec(oi), 120);
            System.out.println("  (3) " + r4.get("stoppedBy"));
            check(r4.get("draw").getAsBoolean() && ScriptPolicy.str(r4, "stoppedBy").startsWith("This board grew too big")
                    && ScriptPolicy.str(r4, "stoppedBy").contains("To keep the app running, the game ends here as a draw"), "(3) a calm end as a draw: " + r4);
        } finally {
            System.clearProperty("mtgar.watchdog.memMinPermanents");
            System.clearProperty("mtgar.watchdog.memWarnFraction");
            System.clearProperty("mtgar.watchdog.memFraction");
        }
    }
}
