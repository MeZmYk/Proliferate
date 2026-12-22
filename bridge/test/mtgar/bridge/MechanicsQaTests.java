// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.LiveTests.check;
import static mtgar.bridge.LiveTests.isDecision;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * R15 boards-c: unusual questions put to the HUMAN seat (mechanics scenarios, set 2). Both seats are scripted bridge
 * seats, so an opponent's card can put a question to "You" (Fact or Fiction, Browbeat, edicts, votes, Rhystic Study,
 * Smothering Tithe...). Scenarios: bridge/scenarios/mech-*.state. Report: docs/QA-R14/review-boards-c.md.
 */
final class MechanicsQaTests {
    private MechanicsQaTests() {}

    /** A script policy that also remembers the reply it sent to every decision (for the probe dump). */
    static class Recorder extends ScriptPolicy {
        final List<JsonObject[]> answered = new ArrayList<>();
        /**
         * R15 engine-leftovers: the coin toss is random (Forge's shared RNG: it depends on the tests run before), and its
         * winner gets one extra question. play() sets this so whoever wins makes "You" start: the scenarios' turn
         * numbers and question counts are then the same in any test order. null = answer it like any other question.
         */
        Boolean tossYouStart = null;
        /** Every yes/no question with these words gets No, whatever is asked before it; saidNo = how often. */
        String noTo = null;
        int saidNo = 0;
        Recorder(List<JsonObject> intents) { super(intents); }
        @Override
        protected JsonObject decide(JsonObject msg) {
            if (noTo != null && "confirm".equals(ScriptPolicy.str(msg, "kind")) && ScriptPolicy.str(msg, "prompt").contains(noTo)) {
                for (com.google.gson.JsonElement o : msg.getAsJsonArray("options")) {
                    if (!ScriptPolicy.str(o.getAsJsonObject(), "label").equals("No")) continue;
                    saidNo++;
                    return choose(msg, List.of(o.getAsJsonObject().get("id").getAsInt()));
                }
            }
            return super.decide(msg);
        }
        @Override
        public synchronized JsonObject onMessage(JsonObject msg) {
            if (tossYouStart != null && "decision".equals(ScriptPolicy.str(msg, "type")) && ScriptPolicy.str(msg, "prompt").contains("won the coin toss")) {
                received().add(msg);
                decisionsAnswered++;
                int pick = 0;
                com.google.gson.JsonArray opts = msg.getAsJsonArray("options");
                for (int i = 0; i < opts.size(); i++) {
                    String l = ScriptPolicy.str(opts.get(i).getAsJsonObject(), "label");
                    if (tossYouStart ? l.equals("Play") || l.equals("You") : l.equals("Draw")) pick = i;
                }
                JsonObject r = new JsonObject();
                r.addProperty("seq", msg.get("seq").getAsInt());
                com.google.gson.JsonArray c = new com.google.gson.JsonArray();
                c.add(opts.get(pick).getAsJsonObject().get("id").getAsInt());
                r.add("choose", c);
                answered.add(new JsonObject[] { msg, r });
                return r;
            }
            JsonObject r = super.onMessage(msg);
            if (r != null) answered.add(new JsonObject[] { msg, r });
            return r;
        }
    }

    static Recorder rec(String... intents) {
        List<JsonObject> list = new ArrayList<>();
        for (String s : intents) list.add(JsonParser.parseString(s.replace('\'', '"')).getAsJsonObject());
        return new Recorder(list);
    }

    static Recorder rec(JsonArray intents) {
        List<JsonObject> list = new ArrayList<>();
        if (intents != null) for (JsonElement e : intents) list.add(e.getAsJsonObject());
        return new Recorder(list);
    }

    /** Run a two-seat scenario game (both seats scripted bridge seats), capped in time. */
    static JsonObject play(String state, boolean commander, String youDeck, String oppDeck, ScriptPolicy you, ScriptPolicy opp,
                           int maxSeconds) throws Exception {
        if (you instanceof Recorder r) r.tossYouStart = true;   // R15 engine-leftovers: "You" start whoever wins the toss
        if (opp instanceof Recorder r) r.tossYouStart = false;
        List<LiveGame.Seat> seats = new ArrayList<>();
        if (youDeck != null && youDeck.endsWith(".txt")) {   // a deck file (e.g. with a companion in the sideboard)
            forge.deck.Deck d = DeckImport.read(new java.io.File(youDeck), commander).deck();
            seats.add(new LiveGame.Seat("You", d.getName(), LiveTests.connect(you), d));
        } else seats.add(new LiveGame.Seat("You", youDeck != null ? youDeck : commander ? LiveTests.MUTANT_MENACE : "mono-green.dck", LiveTests.connect(you)));
        seats.add(new LiveGame.Seat("Opponent", oppDeck != null ? oppDeck : commander ? LiveTests.FANTASTIC_FOUR : "mono-red.dck",
                opp == null ? null : LiveTests.connect(opp)));
        List<String> scenario = state == null ? null : Files.readAllLines(LiveTests.bridge.resolve("scenarios").resolve(state));
        JsonObject r = LiveGame.play(LiveTests.decksDir(), seats, 42, scenario,
                commander ? forge.game.GameType.Commander : forge.game.GameType.Constructed, 0, maxSeconds);
        Thread.sleep(300);
        LiveTests.save(you, "seat1");
        if (opp != null) LiveTests.save(opp, "seat2");
        return r;
    }

    static String names(JsonArray cards) {
        List<String> out = new ArrayList<>();
        if (cards != null) for (JsonElement e : cards) {
            JsonObject c = e.getAsJsonObject();
            String n = ScriptPolicy.str(c, "name");
            if (c.has("tapped") && c.get("tapped").getAsBoolean()) n += "(T)";
            if (c.has("faceDown") && c.get("faceDown").getAsBoolean()) n += "(fd)";
            out.add(n);
        }
        return out.toString();
    }

    /** A compact one-line view of a decision and the reply that was sent. */
    static String line(JsonObject d, JsonObject reply) {
        JsonObject b = new JsonObject();
        for (String k : new String[] { "kind", "prompt", "min", "max", "important", "offer", "reveal", "ordered", "total", "lastError", "initial" })
            if (d.has(k)) b.add(k, d.get(k));
        if (d.has("card")) b.addProperty("card", ScriptPolicy.str(d.getAsJsonObject("card"), "name"));
        if (d.has("source")) b.addProperty("source", ScriptPolicy.str(d.getAsJsonObject("source"), "name"));
        JsonArray labels = new JsonArray();
        JsonArray opts = d.getAsJsonArray("options");
        for (int i = 0; i < opts.size() && i < 20; i++) {
            JsonObject o = opts.get(i).getAsJsonObject();
            String extra = "";
            for (String k : new String[] { "button", "skip", "mustAttack", "zone", "face", "altCost" }) if (o.has(k)) extra += " [" + k + "=" + o.get(k) + "]";
            labels.add(ScriptPolicy.str(o, "label") + extra);
        }
        if (opts.size() > 20) labels.add("... " + opts.size() + " options in all");
        b.add("options", labels);
        String s = b.toString();
        if (s.length() > 1400) s = s.substring(0, 1400) + "...";
        String r = reply == null ? "" : reply.toString();
        return s + "\n      -> " + r;
    }

    /** Print what a seat was asked (priority questions only when the reply was not "pass"), notices, autoDecided, errors. */
    static void dump(String who, Recorder p) {
        System.out.println("  ===== " + who + " =====");
        synchronized (p) {
            List<JsonObject> msgs;
            synchronized (p.received()) { msgs = new ArrayList<>(p.received()); }
            int a = 0;
            for (JsonObject m : msgs) {
                String type = ScriptPolicy.str(m, "type");
                if (type.equals("decision")) {
                    JsonObject reply = null;
                    for (int i = a; i < p.answered.size(); i++) if (p.answered.get(i)[0] == m) { reply = p.answered.get(i)[1]; a = i; break; }
                    if (isDecision(m, "priority")) {
                        if (reply == null || !reply.has("choose") || reply.getAsJsonArray("choose").isEmpty()) continue;
                        int id = reply.getAsJsonArray("choose").get(0).getAsInt();
                        if (id == 0) continue;
                        JsonObject st = m.getAsJsonObject("state");
                        System.out.println("    [T" + st.get("turn") + " " + ScriptPolicy.str(st, "phase") + "] priority -> "
                                + ScriptPolicy.str(m.getAsJsonArray("options").get(id).getAsJsonObject(), "label"));
                        continue;
                    }
                    JsonObject st = m.getAsJsonObject("state");
                    System.out.println("    [T" + (st == null ? "?" : st.get("turn")) + " " + (st == null ? "" : ScriptPolicy.str(st, "phase")) + "] " + line(m, reply));
                } else if (type.equals("autoDecided") || type.equals("error") || type.equals("notice") || type.equals("reveal")
                        || type.equals("message")) {
                    String s = m.toString();
                    System.out.println("    <" + type + "> " + (s.length() > 500 ? s.substring(0, 500) + "..." : s));
                }
            }
        }
    }

    static JsonObject last(ScriptPolicy p) { return EngineQaTests.lastState(p); }
    /** The last state seen while the game was still running (not the gameOver message). */
    static JsonObject lastLive(ScriptPolicy p) {
        JsonObject out = null;
        synchronized (p.received()) {
            for (JsonObject m : p.received())
                if (m.has("state") && m.get("state").isJsonObject() && !"gameOver".equals(ScriptPolicy.str(m, "type"))) out = m;
        }
        return out;
    }

    static void board(JsonObject fin) {
        if (fin == null) { System.out.println("  (no state)"); return; }
        for (JsonElement e : fin.getAsJsonObject("state").getAsJsonArray("players")) {
            JsonObject pl = e.getAsJsonObject();
            System.out.println("  " + ScriptPolicy.str(pl, "name") + " life=" + pl.get("life") + " bf=" + names(pl.getAsJsonArray("battlefield"))
                    + " hand=" + (pl.has("hand") ? names(pl.getAsJsonArray("hand")) : pl.get("handSize")) + " gy=" + names(pl.getAsJsonArray("graveyard"))
                    + " exile=" + names(pl.getAsJsonArray("exile")) + (pl.has("command") ? " cmd=" + names(pl.getAsJsonArray("command")) : "")
                    + (pl.has("counters") ? " counters=" + pl.get("counters") : ""));
        }
    }

    /**
     * Probe driven by a JSON file (env MECH_PROBE = path): {"state":"mech-x.state","commander":false,"youDeck":..,
     * "oppDeck":..,"you":[intents],"opp":[intents],"seconds":150}. Prints every question and the final board.
     */
    static void probeFile() throws Exception {
        String path = System.getenv("MECH_PROBE");
        check(path != null, "set MECH_PROBE to a probe JSON file");
        JsonObject spec = JsonParser.parseString(Files.readString(java.nio.file.Path.of(path))).getAsJsonObject();
        Recorder you = rec(spec.getAsJsonArray("you"));
        Recorder opp = spec.has("aiOpponent") && spec.get("aiOpponent").getAsBoolean() ? null : rec(spec.getAsJsonArray("opp"));
        boolean cmd = spec.has("commander") && spec.get("commander").getAsBoolean();
        JsonObject r = play(spec.has("state") ? spec.get("state").getAsString() : null, cmd, spec.has("youDeck") ? spec.get("youDeck").getAsString() : null,
                spec.has("oppDeck") ? spec.get("oppDeck").getAsString() : null, you, opp, spec.has("seconds") ? spec.get("seconds").getAsInt() : 150);
        System.out.println("  result=" + r + " youIntentsLeft=" + you.intentsLeft() + (opp == null ? "" : " oppIntentsLeft=" + opp.intentsLeft()));
        dump("You", you);
        if (opp != null) dump("Opponent", opp);
        board(last(you));
    }

    // ------------------------------------------------------------------ helpers for the regression tests

    /** Every non-priority decision the seat got. */
    static List<JsonObject> qs(ScriptPolicy p) { return EngineQaTests.questions(p); }

    static List<JsonObject> qs(ScriptPolicy p, String kind, String promptPart) {
        List<JsonObject> out = new ArrayList<>();
        for (JsonObject d : qs(p)) if (isDecision(d, kind) && ScriptPolicy.str(d, "prompt").contains(promptPart)) out.add(d);
        return out;
    }

    static String src(JsonObject d) { return d.has("source") ? ScriptPolicy.str(d.getAsJsonObject("source"), "name") : ""; }

    static List<String> labels(JsonObject d) {
        List<String> out = new ArrayList<>();
        for (JsonElement e : d.getAsJsonArray("options")) out.add(ScriptPolicy.str(e.getAsJsonObject(), "label"));
        return out;
    }

    static boolean has(List<String> labels, String part) {
        for (String l : labels) if (l.contains(part)) return true;
        return false;
    }

    /** No "autoDecided" (the bridge answering for the player) and no protocol error for this seat. */
    static void noSilentAnswers(ScriptPolicy p) {
        synchronized (p.received()) {
            for (JsonObject m : p.received()) {
                check(!"autoDecided".equals(ScriptPolicy.str(m, "type")), "the bridge answered for the player: " + m);
                check(!"error".equals(ScriptPolicy.str(m, "type")), "protocol error: " + m);
            }
        }
    }

    static int count(JsonObject fin, String player, String zone, String name) { return PlayZoneTests.zoneCount(fin, player, zone, name); }

    static JsonObject chosenOf(JsonObject fin, String player, String card) {
        for (JsonElement e : LiveTests.playerIn(fin, player).getAsJsonArray("battlefield")) {
            JsonObject c = e.getAsJsonObject();
            if (card.equals(ScriptPolicy.str(c, "name"))) return c.has("chosen") ? c.getAsJsonObject("chosen") : new JsonObject();
        }
        return null;
    }

    // ------------------------------------------------------------------ regression tests

    static final String[] OPP_ASKS_OPP = {
        "{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Cast Fact or Fiction'}",
        "{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Cast Browbeat'}", "{'kind':'target','pick':'Opponent'}",
        "{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Cast Diabolic Edict'}", "{'kind':'target','pick':'You'}",
        "{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Cast Mind Rot'}", "{'kind':'target','pick':'You'}",
        "{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Cast Council'}",
        "{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Cast Barter in Blood'}",
        "{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Cast Disrupt Decorum'}",
        "{'kind':'priority','if':{'turn':3,'stack':'empty'},'pick':'Cast Choice of Damnations'}", "{'kind':'target','pick':'You'}",
        "{'concede':true,'if':{'turn':5}}" };

    /**
     * Questions an OPPONENT's cards put to the human (mech-opp-asks.state): Fact or Fiction piles, Browbeat, Diabolic Edict,
     * Mind Rot, Council's Judgment vote, Barter in Blood, goad (must attack), Smothering Tithe / Rhystic Study "pay or else"
     * (C-1: whose card, what declining means, "Don't pay"), Choice of Damnations' number.
     */
    static void opponentAsksYou() throws Exception {
        Recorder you = rec("{'kind':'select','pick':['Counterspell','Sol Ring']}", "{'kind':'confirm','pick':'No'}",
                "{'kind':'select','pick':'Llanowar Elves'}", "{'kind':'select','pick':['Shock','Giant Growth']}",
                "{'kind':'select','pick':'Hill Giant'}", "{'kind':'select','pick':['Elvish Mystic','Wall of Omens']}",
                "{'kind':'payMana','pick':'Don'}",
                "{'kind':'priority','if':{'turn':2,'phase':'MAIN1','stack':'empty'},'pick':'Cast Divination'}",
                "{'kind':'payMana','pick':'Auto'}", "{'kind':'payMana','pick':'Auto'}", "{'kind':'payMana','pick':'Auto'}",
                "{'kind':'payMana','pick':'Don'}", "{'kind':'attack','pick':['Serra Angel']}",
                "{'kind':'number','number':3}", "{'concede':true,'if':{'turn':4}}");
        Recorder opp = rec(OPP_ASKS_OPP);
        play("mech-opp-asks.state", false, null, null, you, opp, 200);
        dump("You", you);
        JsonObject fin = last(you);
        board(fin);
        List<JsonObject> fof = qs(you, "select", "Divide cards into two piles");
        check(fof.size() == 1 && labels(fof.get(0)).size() == 5 && "Fact or Fiction".equals(src(fof.get(0))),
                "Fact or Fiction: You split the five revealed cards (source shown)");
        check(count(fin, "Opponent", "graveyard", "Lightning Bolt") == 1 && count(fin, "Opponent", "graveyard", "Wrath of God") == 1,
                "Opponent took the pile Counterspell + Sol Ring, the rest went to its graveyard");
        List<JsonObject> bb = qs(you, "confirm", "Browbeat");
        check(bb.size() == 1 && "Browbeat".equals(src(bb.get(0))), "Browbeat asked You whether to take 5 damage");
        check(qs(you, "select", "Select 1 creature to sacrifice").size() >= 1, "Diabolic Edict: You chose the creature");
        check(count(fin, "You", "graveyard", "Llanowar Elves") == 1 || count(fin, "You", "exile", "Llanowar Elves") == 1, "Llanowar Elves was sacrificed");
        JsonObject rot = qs(you, "select", "Discard 2 cards").get(0);
        check(rot.get("min").getAsInt() == 2 && rot.get("max").getAsInt() == 2, "Mind Rot: discard exactly two, chosen by You");
        check(count(fin, "You", "graveyard", "Shock") == 1 && count(fin, "You", "graveyard", "Giant Growth") == 1, "Shock + Giant Growth discarded");
        // 0.3.3 (D51, on purpose): the question names the votes already cast; it was "... Vote:" and nothing more
        List<JsonObject> vote = qs(you, "select", "Your vote?");
        check(vote.size() == 1, "Council's Judgment: You voted once: " + vote.size());
        check(ScriptPolicy.str(vote.get(0), "prompt").contains("Council's Judgment: Opponent: Grizzly Bears. Your vote?"),
                "and you see the Opponent's vote: " + ScriptPolicy.str(vote.get(0), "prompt"));
        check(count(fin, "You", "exile", "Hill Giant") == 1, "Hill Giant (your vote, tied) was exiled");
        JsonObject barter = qs(you, "select", "Select 2 creatures to sacrifice").get(0);
        check(barter.get("min").getAsInt() == 2, "Barter in Blood: You chose two creatures");
        List<JsonObject> taxes = new ArrayList<>();
        for (JsonObject d : qs(you)) if (isDecision(d, "payMana") && d.has("unless")) taxes.add(d);
        System.out.println("  unless payments: " + taxes.size());
        check(taxes.size() == 4, "4 'pay or else' questions (Tithe at draw, Rhystic, Tithe x2): " + taxes.size());
        for (JsonObject d : taxes) {
            check("Opponent".equals(ScriptPolicy.str(d, "payFor")), "payFor = Opponent: " + d.get("payFor"));
            check(has(labels(d), "Don't pay"), "the Cancel button says Don't pay");
            check(ScriptPolicy.str(d, "prompt").startsWith("Pay {") && ScriptPolicy.str(d, "prompt").contains("Opponent's "),
                    "the prompt says what to pay and whose card asks: " + ScriptPolicy.str(d, "prompt"));
            check(d.has("unlessText") && d.get("optional").getAsBoolean(), "rules text + optional:true");
        }
        check(count(fin, "Opponent", "battlefield", "Treasure Token") == 2 || count(fin, "Opponent", "battlefield", "Treasure") == 2,
                "two Treasures: one per declined Smothering Tithe");
        boolean goad = false;
        for (JsonObject d : qs(you)) if (isDecision(d, "attack"))
            for (JsonElement e : d.getAsJsonArray("options")) if (e.getAsJsonObject().has("mustAttack")) goad = true;
        check(goad, "the goaded Serra Angel is marked mustAttack");
        check(qs(you, "number", "Choose a number").size() + qs(you, "choose", "Choose a number").size() == 1, "Choice of Damnations: You chose the number");
        check(you.intentsLeft() <= 1, "every scripted answer was used (left " + you.intentsLeft() + ")");
        noSilentAnswers(you);
    }

    /**
     * Death, "whenever another", upkeep and end-step triggers (mech-triggers.state): Mentor of the Meek's optional {1}
     * (marked optional, "Don't pay"), Pyroclasm: order 6 simultaneous triggers, Blood Artist's target x5, Solemn's "may",
     * Thassa's end-step "up to one" target (OK = skip), Sheoldred's upkeep sacrifice (an opponent's trigger), Mirri's Guile.
     */
    static void triggersAskYou() throws Exception {
        Recorder you = rec("{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Cast Llanowar Elves'}",
                "{'kind':'payMana','pick':'Auto'}", "{'kind':'payMana','pick':'Auto'}",
                "{'kind':'priority','if':{'turn':1,'stack':'empty','phase':'MAIN1'},'pick':'Cast Pyroclasm'}",
                "{'kind':'target','pick':'Opponent'}", "{'kind':'target','pick':'Opponent'}", "{'kind':'target','pick':'Opponent'}",
                "{'kind':'target','pick':'Opponent'}", "{'kind':'target','pick':'Opponent'}", "{'kind':'confirm','pick':'Yes'}",
                "{'kind':'target','if':{'turn':1},'pick':'Wall of Omens'}",
                "{'kind':'select','if':{'turn':3},'pick':'Hill Giant'}", "{'kind':'confirm','pick':'Yes'}",
                "{'kind':'order','pick':['Shock','Brainstorm','Island']}", "{'concede':true,'if':{'turn':4}}");
        Recorder opp = rec("{'concede':true,'if':{'turn':5}}");
        play("mech-triggers.state", false, null, null, you, opp, 200);
        dump("You", you);
        JsonObject fin = last(you);
        board(fin);
        JsonObject mentor = null;
        for (JsonObject d : qs(you)) if (isDecision(d, "payMana") && "Mentor of the Meek".equals(src(d))) mentor = d;
        check(mentor != null && mentor.has("optional") && has(labels(mentor), "Don't pay"), "Mentor of the Meek's {1} is asked as optional");
        List<JsonObject> order = qs(you, "order", "simultaneous triggers");
        check(order.size() == 1 && labels(order.get(0)).size() == 6, "six simultaneous death triggers to order");
        List<JsonObject> artist = qs(you, "target", "Blood Artist");
        check(artist.size() == 5, "Blood Artist asked a target for each of the 5 deaths: " + artist.size());
        check(LiveTests.life(fin, "Opponent") == 15 && LiveTests.life(fin, "You") == 25, "Opponent lost 5, You gained 5: "
                + LiveTests.life(fin, "Opponent") + "/" + LiveTests.life(fin, "You"));
        check(qs(you, "confirm", "Solemn Simulacrum").size() == 1, "Solemn Simulacrum's 'you may draw' was asked");
        List<JsonObject> thassa = qs(you, "target", "Thassa");
        check(!thassa.isEmpty(), "Thassa's end-step trigger asked");
        boolean skip = false;
        for (JsonElement e : thassa.get(0).getAsJsonArray("options")) if (e.getAsJsonObject().has("skip")) skip = true;
        check(skip, "Thassa's 'up to one' target: OK is marked skip");
        List<JsonObject> sheol = qs(you, "select", "sacrifice");
        check(!sheol.isEmpty() && "Sheoldred, Whispering One".equals(src(sheol.get(sheol.size() - 1))), "Sheoldred's upkeep sacrifice asked You");
        check(count(fin, "You", "graveyard", "Hill Giant") == 1, "You sacrificed Hill Giant (your pick)");
        check(qs(you, "confirm", "Mirri's Guile").size() >= 1 && qs(you, "order", "library").size() >= 1, "Mirri's Guile: may + order");
        check(you.intentsLeft() <= 1, "every scripted answer was used (left " + you.intentsLeft() + ")");
        noSilentAnswers(you);
    }

    /**
     * G-5 / C-2: "name a card" is a short list of the cards you can see (never an opponent's hand), marked nameACard, and a
     * typed name is accepted (an inexact one re-asks with the closest names). Also: Cavern of Souls' type, Painter's
     * Servant's colour and the named card are in the state ("chosen"), for both players.
     */
    static void nameACard() throws Exception {
        String[] steps = { "{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Play Cavern of Souls'}", "{'kind':'choose','pick':'Human'}",
                "{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Cast Pithing Needle'}",
                "{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Cast Painter'}", "{'kind':'choose','pick':'BLUE'}",
                "{'concede':true,'if':{'turn':3}}" };
        List<JsonObject> intents = new ArrayList<>();
        for (String st : steps) intents.add(JsonParser.parseString(st.replace('\'', '"')).getAsJsonObject());
        final List<JsonObject> named = new ArrayList<>();
        Recorder you = new Recorder(intents) {
            @Override
            protected JsonObject decide(JsonObject msg) {
                if (msg.has("nameACard")) {
                    named.add(msg);
                    JsonObject r = new JsonObject();
                    r.addProperty("seq", msg.get("seq").getAsInt());
                    r.addProperty("text", named.size() == 1 ? "grim lava" : "GRIM LAVAMANCER");
                    return r;
                }
                return super.decide(msg);
            }
        };
        Recorder opp = rec("{'concede':true,'if':{'turn':4}}");
        play("mech-choices.state", false, null, null, you, opp, 200);
        dump("You", you);
        JsonObject fin = last(opp);
        board(fin);
        check(named.size() == 2, "the name question came twice (inexact name, then exact): " + named.size());
        JsonObject first = named.get(0), second = named.get(1);
        List<String> l1 = labels(first);
        System.out.println("  first list (" + l1.size() + "): " + l1 + " searchable=" + first.get("searchable"));
        check(l1.size() <= NAME_MAX && has(l1, "Grim Lavamancer") && has(l1, "Sol Ring"), "a short list with the visible cards");
        check(!has(l1, "Tempt with Discovery"), "never a card from the opponent's hidden hand");
        check(first.get("searchable").getAsInt() > 10000, "any of the >10,000 card names may be typed");
        check(second.has("lastError") && has(labels(second), "Grim Lavamancer"), "an inexact name re-asks with the closest names: " + labels(second));
        for (String l : labels(second)) check(l.toLowerCase().contains("grim lava"), "closest names contain the typed text: " + l);
        check("Grim Lavamancer".equals(ScriptPolicy.str(chosenOf(fin, "You", "Pithing Needle"), "name")), "Pithing Needle named Grim Lavamancer (seen by the Opponent)");
        check("Human".equals(ScriptPolicy.str(chosenOf(fin, "You", "Cavern of Souls"), "type")), "Cavern of Souls: Human");
        check(chosenOf(fin, "You", "Painter's Servant").toString().contains("blue"), "Painter's Servant: blue");
        noSilentAnswers(you);
    }

    static final int NAME_MAX = HeadlessGui.NAME_LIST_MAX;

    /** Partner commanders (Tymna + Thrasios): clear "command zone?" questions, Yes / No both honoured, commander tax {2}. */
    static void commanderPartners() throws Exception {
        Recorder you = rec("{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Cast Tymna'}",
                "{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Cast Thrasios'}",
                "{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Cast Murder'}", "{'kind':'target','pick':'Tymna'}",
                "{'kind':'confirm','pick':'Yes'}",
                "{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Cast Swords to Plowshares'}", "{'kind':'target','pick':'Thrasios'}",
                "{'kind':'confirm','pick':'No'}",
                "{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Cast Tymna'}", "{'concede':true,'if':{'turn':3}}");
        Recorder opp = rec("{'concede':true,'if':{'turn':4}}");
        play("mech-commander.state", true, null, null, you, opp, 200);
        dump("You", you);
        JsonObject fin = last(you);
        board(fin);
        List<JsonObject> moves = new ArrayList<>();
        for (JsonObject d : qs(you)) if (d.has("commanderMove")) moves.add(d);
        check(moves.size() == 2, "two command-zone questions: " + moves.size());
        check(ScriptPolicy.str(moves.get(0), "prompt").startsWith("Put your commander Tymna the Weaver into the command zone? It is in your graveyard"),
                "plain question with the zone: " + ScriptPolicy.str(moves.get(0), "prompt"));
        check("Exile".equals(ScriptPolicy.str(moves.get(1), "from")) && !moves.get(1).has("important"), "Thrasios: from Exile, not important");
        check(count(fin, "You", "exile", "Thrasios, Triton Hero") == 1, "No kept Thrasios in exile");
        check(count(fin, "You", "battlefield", "Tymna the Weaver") == 1, "Tymna recast from the command zone");
        boolean taxed = false;
        for (JsonObject d : qs(you)) if (isDecision(d, "payMana") && ScriptPolicy.str(d, "prompt").contains("{3}{W}{B}")) taxed = true;
        check(taxed, "the recast cost {3}{W}{B} includes commander tax {2}");
        noSilentAnswers(you);
    }

    /**
     * R33 rules (mech-commander-norin.state): Norin the Wary is the commander. Casting Shock exiles Norin with its own
     * trigger and a "return at the next end step" delayed trigger. The "command zone?" question must be important (a table
     * set to "always send my commander home" must not answer it) and say it comes back; No -> Norin is back on the
     * battlefield after the end step, and was never put in the command zone (no commander tax).
     */
    static void commanderNorinReturns() throws Exception {
        Recorder you = rec("{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Cast Shock'}", "{'kind':'target','pick':'Opponent'}",
                "{'kind':'confirm','pick':'No'}", "{'concede':true,'if':{'turn':3}}");
        Recorder opp = rec("{'concede':true,'if':{'turn':4}}");
        play("mech-commander-norin.state", true, null, null, you, opp, 200);
        dump("You", you);
        JsonObject move = null;
        for (JsonObject d : qs(you)) if (d.has("commanderMove")) { move = d; break; }
        check(move != null, "Norin's exile asked the command-zone question");
        check(move != null && move.has("important"), "the question is important (never answered for the player)");
        check(move != null && ScriptPolicy.str(move, "ifNot").contains("comes back to the battlefield"),
                "No says it comes back: " + (move == null ? null : move.get("ifNot")));
        JsonObject fin = last(you);
        board(fin);
        check(count(fin, "You", "battlefield", "Norin the Wary") == 1, "Norin returned to the battlefield at the end step");
        noSilentAnswers(you);
    }

    /**
     * R33 rules (mech-commander-norin-opp.state): the opponent casts Shock on their turn; Norin (your commander) is exiled by
     * his own trigger. The question is important; No -> Norin is back on the battlefield on your turn, never cast again
     * (commander tax 0).
     */
    static void commanderNorinOpponentSpell() throws Exception {
        Recorder you = rec("{'kind':'confirm','pick':'No'}", "{'concede':true,'if':{'turn':3}}");
        Recorder opp = rec("{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Cast Shock'}", "{'kind':'target','pick':'You'}",
                "{'concede':true,'if':{'turn':4}}");
        play("mech-commander-norin-opp.state", true, null, null, you, opp, 200);
        dump("You", you);
        JsonObject move = null;
        for (JsonObject d : qs(you)) if (d.has("commanderMove")) { move = d; break; }
        check(move != null && move.has("important"), "the opponent's spell exiled Norin and the question is important: " + move);
        JsonObject fin = last(you);
        board(fin);
        check(count(fin, "You", "battlefield", "Norin the Wary") == 1, "Norin is back on the battlefield");
        JsonObject me = LiveTests.playerIn(fin, "You");
        int tax = -1;
        for (JsonElement e : me.getAsJsonArray("commanders")) if ("Norin the Wary".equals(ScriptPolicy.str(e.getAsJsonObject(), "name"))) tax = e.getAsJsonObject().get("tax").getAsInt();
        check(tax == 0, "no commander tax: " + tax);
        noSilentAnswers(you);
    }

    /** R33 rules sweep: Derevi's "{1}{G}{W}{U}: Put Derevi onto the battlefield from the command zone" is offered and is no cast (tax 0). */
    static void rulesDereviFromCommand() throws Exception {
        Recorder you = rec("{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Put Derevi'}", "{'concede':true,'if':{'turn':3}}");
        Recorder opp = rec("{'concede':true,'if':{'turn':4}}");
        play("rules-derevi.state", true, null, null, you, opp, 200);
        dump("You", you);
        JsonObject fin = last(you);
        board(fin);
        check(count(fin, "You", "battlefield", "Derevi, Empyrial Tactician") == 1, "Derevi was put onto the battlefield from the command zone");
        int tax = -1;
        for (JsonElement e : LiveTests.playerIn(fin, "You").getAsJsonArray("commanders")) tax = e.getAsJsonObject().get("tax").getAsInt();
        check(tax == 0, "putting Derevi onto the battlefield is no cast: tax " + tax);
        noSilentAnswers(you);
    }

    /** R33 rules sweep: Edgar Markov's Eminence works from the command zone: cast a Vampire -> a 1/1 Vampire token. */
    static void rulesEdgarEminence() throws Exception {
        Recorder you = rec("{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Cast Vampire Interloper'}", "{'concede':true,'if':{'turn':3}}");
        Recorder opp = rec("{'concede':true,'if':{'turn':4}}");
        play("rules-edgar.state", true, null, null, you, opp, 200);
        dump("You", you);
        JsonObject fin = last(you);
        board(fin);
        int vamps = 0;
        for (JsonElement e : LiveTests.playerIn(fin, "You").getAsJsonArray("battlefield")) {
            JsonObject c = e.getAsJsonObject();
            if (!"Vampire Interloper".equals(ScriptPolicy.str(c, "name")) && c.has("subtypes") && c.get("subtypes").toString().contains("Vampire")) vamps++;
        }
        check(count(fin, "You", "battlefield", "Vampire Interloper") == 1 && vamps == 1, "Eminence made one Vampire token: " + vamps);
        noSilentAnswers(you);
    }

    /** R33 rules sweep: one commander zone case (rules-NAME.state, Krenko, Mob Boss is the commander). */
    static JsonObject rulesCase(String name, String... picks) throws Exception {
        String[] all = java.util.Arrays.copyOf(picks, picks.length + 1);
        all[picks.length] = "{'concede':true,'if':{'turn':3}}";
        Recorder you = rec(all);
        Recorder opp = rec("{'concede':true,'if':{'turn':4}}");
        play("rules-" + name + ".state", true, null, null, you, opp, 200);
        dump("You", you);
        JsonObject fin = last(you);
        board(fin);
        noSilentAnswers(you);
        JsonObject out = new JsonObject();
        out.add("fin", fin);
        com.google.gson.JsonArray moves = new com.google.gson.JsonArray();
        for (JsonObject d : qs(you)) if (d.has("commanderMove") || ScriptPolicy.str(d, "prompt").toLowerCase().contains("command zone")) moves.add(d);
        out.add("moves", moves);
        out.addProperty("left", you.intentsLeft());
        return out;
    }

    static int cz(JsonObject fin, String name) {
        JsonObject p = LiveTests.playerIn(fin, "You");
        for (String k : new String[] { "command", "commandZone", "commanders" })
            if (p.has(k) && p.get(k).isJsonArray()) return count(fin, "You", k, name);
        return -1;
    }

    static final String KRENKO = "Krenko, Mob Boss";
    static final String MAIN = "{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'";

    /** R33 rules sweep: Ephemerate flickers your commander: back at once, never a command-zone question. */
    static void rulesFlicker() throws Exception {
        JsonObject r = rulesCase("flicker", MAIN + "Cast Ephemerate'}", "{'kind':'target','pick':'Krenko'}");
        check(r.getAsJsonArray("moves").isEmpty(), "no command-zone question for a flicker: " + r.get("moves"));
        check(count(r.getAsJsonObject("fin"), "You", "battlefield", KRENKO) == 1, "Krenko is back on the battlefield");
    }

    /** R33 rules sweep: Oblivion Ring exiles your commander -> important question naming the Ring; No; Disenchant the Ring -> it returns. */
    static void rulesOblivionRing() throws Exception {
        JsonObject r = rulesCase("oring", MAIN + "Cast Oblivion Ring'}", "{'kind':'confirm','pick':'No'}",
                MAIN + "Cast Disenchant'}", "{'kind':'target','pick':'Oblivion Ring'}");
        JsonObject m = r.getAsJsonArray("moves").isEmpty() ? null : r.getAsJsonArray("moves").get(0).getAsJsonObject();
        check(m != null && m.has("important") && ScriptPolicy.str(m, "ifNot").contains("Oblivion Ring"),
                "the question is important and names Oblivion Ring: " + m);
        check(count(r.getAsJsonObject("fin"), "You", "battlefield", KRENKO) == 1, "Krenko returned when the Ring left");
    }

    /** R33 rules sweep: Chaos Warp tucks your commander -> asked; Yes -> command zone, not the library. */
    static void rulesTuck() throws Exception {
        JsonObject r = rulesCase("tuck", MAIN + "Cast Chaos Warp'}", "{'kind':'target','pick':'Krenko'}", "{'kind':'confirm','pick':'Yes'}");
        check(!r.getAsJsonArray("moves").isEmpty() && ScriptPolicy.str(r.getAsJsonArray("moves").get(0).getAsJsonObject(), "prompt")
                .startsWith("Your commander Krenko, Mob Boss is being put into your library"), "a plain tuck question: " + r.get("moves"));
        JsonObject fin = r.getAsJsonObject("fin");
        check(count(fin, "You", "battlefield", KRENKO) == 0 && cz(fin, KRENKO) != 0, "Krenko went to the command zone (cmd=" + cz(fin, KRENKO) + ")");
    }

    /** R33 rules sweep: Unsummon your commander -> asked; No keeps it in your hand. */
    static void rulesBounce() throws Exception {
        JsonObject r = rulesCase("bounce", MAIN + "Cast Unsummon'}", "{'kind':'target','pick':'Krenko'}", "{'kind':'confirm','pick':'No'}");
        check(!r.getAsJsonArray("moves").isEmpty() && ScriptPolicy.str(r.getAsJsonArray("moves").get(0).getAsJsonObject(), "prompt")
                .startsWith("Your commander Krenko, Mob Boss is being put into your hand"), "a plain bounce question: " + r.get("moves"));
        check(count(r.getAsJsonObject("fin"), "You", "hand", KRENKO) == 1, "No kept Krenko in your hand");
    }

    /** R33 rules sweep: Rest in Peace + Murder your commander -> exiled instead; asked; Yes -> command zone. */
    static void rulesRestInPeace() throws Exception {
        JsonObject r = rulesCase("rip", MAIN + "Cast Murder'}", "{'kind':'target','pick':'Krenko'}", "{'kind':'confirm','pick':'Yes'}");
        check(!r.getAsJsonArray("moves").isEmpty() && !r.getAsJsonArray("moves").get(0).getAsJsonObject().has("important")
                && !ScriptPolicy.str(r.getAsJsonArray("moves").get(0).getAsJsonObject(), "prompt").contains("come back"),
                "Rest in Peace: asked, no false 'may come back': " + r.get("moves"));
        JsonObject fin = r.getAsJsonObject("fin");
        check(count(fin, "You", "graveyard", KRENKO) == 0 && count(fin, "You", "exile", KRENKO) == 0 && cz(fin, KRENKO) != 0,
                "Krenko is in the command zone, not the graveyard or exile");
    }

    /** R33 rules sweep: Clone copies your legendary commander -> the legend rule leaves one Krenko, chosen by you. */
    static void rulesCloneLegend() throws Exception {
        JsonObject r = rulesCase("clone", MAIN + "Cast Clone'}");
        JsonObject fin = r.getAsJsonObject("fin");
        check(count(fin, "You", "battlefield", KRENKO) == 1, "the legend rule left exactly one Krenko: " + count(fin, "You", "battlefield", KRENKO));
    }

    /**
     * Unusual commanders (mech-commander2.state): the adventure of Kellan cast from the command zone -> the "command zone?"
     * question is marked important (No keeps it castable from exile; a table set to "always send home" must not answer it),
     * then Kellan is cast from exile; the MDFC's back face (The Prismatic Bridge) keeps its face name in the label even when
     * the front face is not affordable (C-4).
     */
    static void commanderAdventureMdfc() throws Exception {
        Recorder you = rec("{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Tail the Suspect'}", "{'kind':'confirm','pick':'No'}",
                "{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Cast Kellan'}",
                "{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Cast Raised by Giants'}",
                "{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'The Prismatic Bridge'}", "{'concede':true,'if':{'turn':3}}");
        Recorder opp = rec("{'concede':true,'if':{'turn':4}}");
        play("mech-commander2.state", true, null, null, you, opp, 200);
        dump("You", you);
        JsonObject fin = last(you);
        board(fin);
        JsonObject move = null;
        for (JsonObject d : qs(you)) if (d.has("commanderMove")) { move = d; break; }
        check(move != null && move.has("important") && ScriptPolicy.str(move, "prompt").contains("on an adventure"),
                "the adventure's command-zone question is important and says 'on an adventure': " + (move == null ? null : move.get("prompt")));
        check(count(fin, "You", "battlefield", "Kellan, Inquisitive Prodigy") == 1, "Kellan cast from exile after its adventure");
        check(count(fin, "You", "battlefield", "The Prismatic Bridge") == 1, "The Prismatic Bridge (MDFC back face) cast from the command zone");
        synchronized (you.received()) {
            for (JsonObject m : you.received()) {
                if (!isDecision(m, "priority")) continue;
                for (JsonElement e : m.getAsJsonArray("options")) {
                    JsonObject o = e.getAsJsonObject();
                    if (o.has("face")) check(ScriptPolicy.str(o, "label").contains(ScriptPolicy.str(o, "face")),
                            "an option that casts another face names it: " + o.get("label") + " face=" + o.get("face"));
                }
            }
        }
        check(you.intentsLeft() <= 1, "every scripted answer was used (left " + you.intentsLeft() + ")");
        noSilentAnswers(you);
    }

    /**
     * Copies and new targets (mech-stack.state): Twinferno copies Lightning Bolt, the copy gets a new target; Deflecting
     * Swat changes the Opponent's Shock; Dualcaster Mage copies that Shock. In each "new targets" question Forge's Cancel
     * keeps the current target: it is labelled so and the decision says "retarget" + "currentTargets" (C-6). Then Krosan
     * Grip (split second): the Opponent's Counterspell is never offered.
     */
    static void copiesAndRetargets() throws Exception {
        Recorder you = rec("{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Cast Twinferno'}", "{'kind':'choose','pick':'copy that spell'}",
                "{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Cast Lightning Bolt'}", "{'kind':'target','pick':'Hill Giant'}",
                "{'kind':'target','pick':'Opponent'}",
                "{'kind':'priority','if':{'turn':2,'stack':'nonEmpty'},'pick':'Cast Deflecting Swat'}", "{'kind':'choose','pick':'Shock'}",
                "{'kind':'confirm','pick':'Yes'}", "{'kind':'target','pick':'Opponent'}",
                "{'kind':'priority','if':{'turn':2,'stack':'nonEmpty'},'pick':'Cast Dualcaster Mage'}", "{'kind':'target','pick':'Opponent'}",
                "{'kind':'priority','if':{'turn':3,'stack':'empty','phase':'MAIN1'},'pick':'Cast Krosan Grip'}", "{'kind':'target','pick':'Sol Ring'}",
                "{'concede':true,'if':{'turn':4}}");
        Recorder opp = rec("{'kind':'priority','if':{'turn':2,'stack':'empty','phase':'MAIN1'},'pick':'Cast Shock'}", "{'kind':'target','pick':'Grizzly Bears'}",
                "{'kind':'priority','if':{'turn':3,'stack':'nonEmpty'},'pick':'Cast Counterspell'}", "{'concede':true,'if':{'turn':5}}");
        play("mech-stack.state", false, null, null, you, opp, 200);
        dump("You", you);
        JsonObject fin = last(you);
        board(fin);
        List<JsonObject> re = new ArrayList<>();
        for (JsonObject d : qs(you)) if (d.has("retarget")) re.add(d);
        System.out.println("  retarget questions: " + re.size());
        check(re.size() == 3, "three 'new targets' questions (Twinferno copy, Deflecting Swat, Dualcaster copy): " + re.size());
        check("Hill Giant".equals(ScriptPolicy.str(re.get(0), "currentTargets")) && has(labels(re.get(0)), "Keep the current target: Hill Giant"),
                "the copy's question names the current target and the keep button");
        check(ScriptPolicy.str(re.get(0), "prompt").contains("the copy of Lightning Bolt"), "it says it is the copy");
        check(count(fin, "Opponent", "graveyard", "Hill Giant") == 1, "the original Bolt killed Hill Giant");
        check(LiveTests.life(fin, "Opponent") == 13, "Opponent took 3 (Bolt copy) + 2 (Shock, redirected) + 2 (Shock copy): " + LiveTests.life(fin, "Opponent"));
        check(count(fin, "You", "battlefield", "Grizzly Bears") == 1, "Grizzly Bears survived (Shock redirected)");
        check(count(fin, "Opponent", "graveyard", "Sol Ring") == 1, "Krosan Grip destroyed Sol Ring");
        check(opp.intentsLeft() == 2, "split second: the Opponent never got to cast Counterspell (intents left " + opp.intentsLeft() + ")");
        noSilentAnswers(you);
    }

    /**
     * Mindslaver (C-8): during the Opponent's controlled turn YOU get normal bridge decisions for it (priority with its hand
     * cards, its attack), not raw "input:InputPassPriority" clicks that never offered its spells.
     */
    static void mindslaverControl() throws Exception {
        Recorder you = rec("{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Mindslaver'}", "{'kind':'target','pick':'Opponent'}",
                "{'kind':'priority','if':{'turn':2,'phase':'MAIN1','stack':'empty'},'pick':'Cast Lightning Bolt'}", "{'kind':'target','pick':'Opponent'}",
                "{'kind':'attack','if':{'turn':2},'pick':['Hill Giant']}", "{'concede':true,'if':{'turn':3}}");
        Recorder opp = rec("{'concede':true,'if':{'turn':5}}");
        play("mech-mindslaver.state", false, null, null, you, opp, 120);
        dump("You", you);
        JsonObject fin = last(you);
        board(fin);
        for (JsonObject d : qs(you)) check(!ScriptPolicy.str(d, "kind").startsWith("input:"), "no raw Forge input reached the player: " + d.get("kind"));
        check(you.intentsLeft() == 0, "You cast the Opponent's Lightning Bolt and declared its attack (left " + you.intentsLeft() + ")");
        check(LiveTests.life(fin, "Opponent") == 17, "the Opponent's own Bolt hit the Opponent: " + LiveTests.life(fin, "Opponent"));
        check(LiveTests.life(fin, "You") == 17, "its Hill Giant attacked You (3): " + LiveTests.life(fin, "You"));
        int oppAsked = 0;   // R15 engine-leftovers: the coin toss and the mulligan (turn 0) do not count
        for (JsonObject d : qs(opp)) if (d.has("state") && d.getAsJsonObject("state").has("turn") && d.getAsJsonObject("state").get("turn").getAsInt() > 0) oppAsked++;
        check(oppAsked == 0, "the controlled Opponent was asked nothing during that turn (only its toss / mulligan): " + oppAsked);
        noSilentAnswers(you);
    }

    /**
     * Face-down and merged cards (mech-faces.state): morph / disguise casts say so in the label (C-7); the Opponent sees no
     * name or printing for your face-down creatures and foretold card, you see yours; the manifested card's name is shown
     * to its controller only; a mutated creature lists its pile ("merged").
     */
    static void faceDownAndMutate() throws Exception {
        Recorder you = rec("{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Morph (face down'}",
                "{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Disguise (face down'}",
                "{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Foretell'}",
                "{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Mutate'}", "{'kind':'target','pick':'Grizzly Bears'}",
                "{'kind':'choose','pick':'Gemrazer'}",
                "{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Cast Reality Shift'}", "{'kind':'target','pick':'Hill Giant'}",
                "{'concede':true,'if':{'turn':3}}");
        Recorder opp = rec("{'concede':true,'if':{'turn':4}}");
        play("mech-faces.state", false, null, null, you, opp, 120);
        dump("You", you);
        JsonObject mine = PlayZoneTests.lastOfTurn(you, 1), theirs = PlayZoneTests.lastOfTurn(opp, 2);   // before the concede reveals all
        board(mine);
        check(you.intentsLeft() <= 1, "every cast happened (left " + you.intentsLeft() + ")");
        int hiddenForOpp = 0;
        for (JsonElement e : LiveTests.playerIn(theirs, "You").getAsJsonArray("battlefield")) {
            JsonObject c = e.getAsJsonObject();
            if (c.has("faceDown") && c.get("faceDown").getAsBoolean()) {
                hiddenForOpp++;
                String n = ScriptPolicy.str(c, "name");
                check(n.isEmpty() || n.equals("(hidden)"), "the Opponent must not see the name of your face-down card: " + c);
                check(!c.has("set") && !c.has("collectorNumber"), "nor its printing: " + c);
            }
        }
        check(hiddenForOpp == 2, "two face-down creatures on your side: " + hiddenForOpp);
        check(count(mine, "You", "battlefield", "Exalted Angel") == 1 && count(mine, "You", "battlefield", "Bubble Smuggler") == 1,
                "you see your own face-down cards' names");
        for (JsonElement e : LiveTests.playerIn(theirs, "You").getAsJsonArray("exile"))
            check(!"Saw It Coming".equals(ScriptPolicy.str(e.getAsJsonObject(), "name")), "the foretold card is hidden from the Opponent");
        check(count(theirs, "Opponent", "battlefield", "Serra Angel") == 1, "the Opponent sees the name of its own manifested card");
        check(count(mine, "Opponent", "battlefield", "Serra Angel") == 0, "you do not see the Opponent's manifested card");
        boolean merged = false;
        for (JsonElement e : LiveTests.playerIn(theirs, "You").getAsJsonArray("battlefield")) {
            JsonObject c = e.getAsJsonObject();
            if ("Gemrazer".equals(ScriptPolicy.str(c, "name")) && c.has("merged") && c.get("merged").toString().contains("Grizzly Bears")) merged = true;
        }
        check(merged, "the mutated Gemrazer lists Grizzly Bears under it (seen by both)");
        noSilentAnswers(you);
    }

    /** The initiative (Undercity room choices with "Leads to") and the Ring (choose your Ring-bearer, "pay 2 life?"). */
    static void ventureAndRing() throws Exception {
        Recorder you = rec("{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Cast Aarakocra Sneak'}",
                "{'kind':'choose','pick':'Undercity'}", "{'kind':'select','pick':'Island'}",
                "{'kind':'select','if':{'turn':3},'pick':'Hill Giant'}", "{'kind':'confirm','if':{'turn':3},'pick':'No'}",
                "{'kind':'choose','if':{'turn':3},'pick':'Lost Well'}", "{'concede':true,'if':{'turn':3,'phase':'MAIN1'}}");
        Recorder opp = rec("{'concede':true,'if':{'turn':4}}");
        play("mech-venture.state", false, null, null, you, opp, 120);
        dump("You", you);
        JsonObject fin = last(you);
        board(fin);
        List<JsonObject> rooms = qs(you, "choose", "Which room");
        check(!rooms.isEmpty() && has(labels(rooms.get(0)), "Leads to"), "room choices say where they lead");
        List<JsonObject> bearer = qs(you, "select", "Ring-bearer");
        check(!bearer.isEmpty() && labels(bearer.get(0)).size() == 3, "choose your Ring-bearer among your 3 creatures");
        check(LiveTests.life(fin, "You") == 20, "declined to pay 2 life: " + LiveTests.life(fin, "You"));
        check(you.intentsLeft() == 0, "every scripted answer was used (left " + you.intentsLeft() + ")");
        noSilentAnswers(you);
    }

    /**
     * Board mechanics (mech-board.state): crew (select creatures), equip (move Bonesplitter), Clone copying Voice of All
     * (the copied "choose a colour"), clash (top or bottom, with the card), the Opponent's Lure attacker: every creature
     * that must block is marked mustBlock and named in the prompt (C-9); The Eldest Reborn chapter III (a creature card
     * from any graveyard).
     */
    static void boardMechanics() throws Exception {
        Recorder you = rec("{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Crew'}", "{'kind':'select','pick':'Grizzly Bears'}",
                "{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Equip'}", "{'kind':'target','pick':'Llanowar Elves'}",
                "{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Cast Clone'}", "{'kind':'confirm','pick':'Yes'}",
                "{'kind':'select','pick':'Voice of All'}", "{'kind':'choose','pick':'RED'}",
                "{'kind':'priority','if':{'turn':1,'stack':'empty'},'pick':'Cast Pollen Lullaby'}", "{'kind':'confirm','pick':'Bottom'}",
                "{'kind':'block','if':{'turn':2},'pick':['Llanowar Elves blocks','Voice of All (You, #138) blocks','Voice of All (You, #121) blocks']}",
                "{'kind':'target','if':{'turn':3},'pick':'Shivan Dragon'}", "{'concede':true,'if':{'turn':3,'phase':'COMBAT_DECLARE_ATTACKERS'}}");
        Recorder opp = rec("{'kind':'attack','if':{'turn':2},'pick':['Hill Giant']}", "{'concede':true,'if':{'turn':5}}");
        play("mech-board.state", false, null, null, you, opp, 120);
        dump("You", you);
        JsonObject fin = lastLive(you);
        board(fin);
        check(!qs(you, "select", "Crewing").isEmpty(), "crew asked which creatures to tap");
        check(chosenOf(fin, "You", "Voice of All") != null, "Voice of All is on the battlefield");
        boolean red = false;
        for (JsonElement e : LiveTests.playerIn(fin, "You").getAsJsonArray("battlefield")) {
            JsonObject c = e.getAsJsonObject();
            if ("Voice of All".equals(ScriptPolicy.str(c, "name")) && c.has("chosen") && c.get("chosen").toString().contains("red")) red = true;
        }
        check(red, "the Clone copying Voice of All chose red (the copied 'as it enters' choice was asked)");
        List<JsonObject> clash = qs(you, "confirm", "top or bottom");
        check(!clash.isEmpty() && clash.get(0).has("card"), "clash: top or bottom, with the card");
        JsonObject block = null;
        for (JsonObject d : qs(you)) if (isDecision(d, "block")) { block = d; break; }
        check(block != null && ScriptPolicy.str(block, "prompt").contains("Must block if able"), "the Lure block question names who must block");
        int must = 0;
        for (JsonElement e : block.getAsJsonArray("options")) if (e.getAsJsonObject().has("mustBlock")) must++;
        check(must == 3, "all three able blockers are marked mustBlock: " + must);
        int refused = 0;
        for (JsonObject d : qs(you)) if (isDecision(d, "block") && ScriptPolicy.str(d, "prompt").contains("Last try was invalid")) refused++;
        check(refused == 0, "the right block was accepted at once: " + refused + " refusals");
        check(count(fin, "Opponent", "graveyard", "Hill Giant") == 1, "Hill Giant died to the three blockers");
        check(count(fin, "You", "battlefield", "Shivan Dragon") == 1, "The Eldest Reborn III returned the Opponent's Shivan Dragon under your control");
        check(you.intentsLeft() <= 1, "every scripted answer was used (left " + you.intentsLeft() + ")");
        noSilentAnswers(you);
    }
}
