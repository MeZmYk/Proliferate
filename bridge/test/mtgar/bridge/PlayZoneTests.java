// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.LiveTests.check;
import static mtgar.bridge.LiveTests.game;
import static mtgar.bridge.LiveTests.isDecision;
import static mtgar.bridge.LiveTests.life;
import static mtgar.bridge.LiveTests.playerIn;
import static mtgar.bridge.LiveTests.policy;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * R11 "play from other zones" (the Jeska's Will bug): cards you may play from exile, a graveyard or the top of a library
 * are listed in the priority decision with "playFrom", can be cast from there, and keep smart stops from passing.
 */
final class PlayZoneTests {
    private PlayZoneTests() {}

    /** A script policy with smart stops on (every reply turns them on, opponent pauses off). */
    static ScriptPolicy smart(String... intents) {
        ScriptPolicy base = policy(intents);
        List<JsonObject> list = new ArrayList<>();
        return new ScriptPolicy(list) {
            @Override
            public synchronized JsonObject onMessage(JsonObject msg) {
                received().add(msg);
                if (!"decision".equals(str(msg, "type"))) return null;
                JsonObject r = base.onMessage(msg);
                if (r != null && !r.has("concede")) {
                    JsonObject stops = new JsonObject();
                    stops.addProperty("enabled", true);
                    stops.addProperty("oppPace", "off");
                    r.add("smartStops", stops);
                }
                return r;
            }
            @Override
            public int intentsLeft() { return base.intentsLeft(); }
        };
    }

    /** Priority decisions this seat received, in order. */
    static List<JsonObject> priorities(ScriptPolicy p) {
        List<JsonObject> out = new ArrayList<>();
        synchronized (p.received()) {
            for (JsonObject m : p.received()) if (isDecision(m, "priority")) out.add(m);
        }
        return out;
    }

    /** The first option of this decision whose label contains every word of text (null if none). */
    static JsonObject option(JsonObject d, String text) {
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            String label = ScriptPolicy.str(o, "label").toLowerCase();
            boolean all = true;
            for (String w : text.toLowerCase().split(" ")) if (!label.contains(w)) all = false;
            if (all) return o;
        }
        return null;
    }

    static String phase(JsonObject d) { return d.getAsJsonObject("state").get("phase").getAsString(); }
    static int turn(JsonObject d) { return d.getAsJsonObject("state").get("turn").getAsInt(); }
    static boolean stackEmpty(JsonObject d) { return d.getAsJsonObject("state").getAsJsonArray("stack").isEmpty(); }

    static int zoneCount(JsonObject d, String player, String zone, String name) {
        int n = 0;
        for (JsonElement e : playerIn(d, player).getAsJsonArray(zone)) if (name.equals(ScriptPolicy.str(e.getAsJsonObject(), "name"))) n++;
        return n;
    }

    /** The last decision (any kind) of this turn. */
    static JsonObject lastOfTurn(ScriptPolicy p, int t) {
        JsonObject out = null;
        synchronized (p.received()) {
            for (JsonObject m : p.received()) if ("decision".equals(ScriptPolicy.str(m, "type")) && m.has("state") && turn(m) == t) out = m;
        }
        return out;
    }

    static JsonObject last(ScriptPolicy p) {
        List<JsonObject> pr = priorities(p);
        return pr.isEmpty() ? null : pr.get(pr.size() - 1);
    }

    /**
     * playzones-jeska.state: cast Jeska's Will (both modes: you control a commander). Right after it resolves the table asks
     * (no automatic pass) and lists Shock, Mountain and Lightning Bolt from exile ("This turn"); cast Shock from exile and
     * play the Mountain from exile; at your end step smart stops stop again ("Last chance") for Lightning Bolt: cast it.
     */
    static void jeskasWill() throws Exception {
        ScriptPolicy you = smart("{'kind':'priority','pick':'Cast Jeska'}",
                "{'pick':'Add {R}'}",
                "{'pick':'Exile the top three'}",
                "{'kind':'priority','pick':'Cast Shock from exile'}",
                "{'kind':'target','pick':'Opponent'}",
                "{'kind':'priority','pick':'Play Mountain from exile'}",
                "{'kind':'priority','if':{'phase':'END_OF_TURN'},'pick':'Cast Lightning Bolt from exile'}",
                "{'kind':'target','pick':'Opponent'}",
                "{'concede':true,'if':{'turn':3}}");
        game("playzones-jeska.state", you, policy("{'concede':true,'if':{'turn':3}}"));
        JsonObject after = null;   // the first priority question that offers the exiled cards
        for (JsonObject d : priorities(you)) if (turn(d) == 1 && option(d, "from exile") != null) { after = d; break; }
        check(after != null, "a priority question lists cards to play from exile");
        System.out.println("  after Jeska's Will: stop=" + after.get("stop") + " phase=" + phase(after) + " pool=" + LiveTests.manaPool(after, "You"));
        check(stackEmpty(after) && "MAIN1".equals(phase(after)), "asked in main phase 1 with an empty stack (not passed)");
        check(after.has("stop"), "it is a smart-stops question: " + after.get("stop"));
        JsonObject shock = option(after, "Cast Shock from exile");
        check(shock != null && shock.has("playFrom"), "Shock is offered from exile with playFrom");
        JsonObject pf = shock.getAsJsonObject("playFrom");
        System.out.println("  Shock playFrom=" + pf + " cost=" + shock.get("cost"));
        check("Exile".equals(pf.get("zone").getAsString()) && pf.get("mine").getAsBoolean() && "You".equals(pf.get("owner").getAsString()), "zone Exile, mine: " + pf);
        check("This turn".equals(ScriptPolicy.str(pf, "until")) && "turn".equals(ScriptPolicy.str(pf, "untilKind")), "until this turn: " + pf);
        check("May play".equals(ScriptPolicy.str(pf, "how")), "how: May play: " + pf);
        check(option(after, "Play Mountain from exile") != null && option(after, "Cast Lightning Bolt from exile") != null, "Mountain and Lightning Bolt are offered too");
        check(!LiveTests.manaPool(after, "You").isEmpty() && !"{}".equals(LiveTests.manaPool(after, "You")), "the {R} from Jeska's Will is floating");
        JsonObject end = null;
        for (JsonObject d : priorities(you)) if (turn(d) == 1 && "END_OF_TURN".equals(phase(d)) && stackEmpty(d)) { end = d; break; }
        check(end != null, "your end step was asked (Lightning Bolt in exile expires this turn)");
        System.out.println("  end step stop=" + end.get("stop"));
        check(ScriptPolicy.str(end, "stop").startsWith("Last chance"), "the end-step stop says why: " + end.get("stop"));
        JsonObject fin = last(you);
        System.out.println("  Opponent life=" + life(fin, "Opponent") + " mountains=" + zoneCount(fin, "You", "battlefield", "Mountain"));
        check(life(fin, "Opponent") == 35, "Shock (2) and Lightning Bolt (3) from exile hit the Opponent: " + life(fin, "Opponent"));
        check(zoneCount(fin, "You", "battlefield", "Mountain") == 5, "the Mountain from exile was played");
        check(you.intentsLeft() <= 1, "every scripted step happened (left " + you.intentsLeft() + ")");
    }

    /** playzones-flashback.state: Think Twice is offered from the graveyard (how Flashback) and cast; it ends in exile. */
    static void flashback() throws Exception {
        ScriptPolicy you = smart("{'kind':'priority','pick':'Cast Think Twice from your graveyard'}", "{'concede':true,'if':{'turn':3}}");
        game("playzones-flashback.state", you, policy("{'concede':true,'if':{'turn':3}}"));
        JsonObject first = priorities(you).get(0);
        JsonObject o = option(first, "Cast Think Twice from your graveyard");
        check(o != null, "Think Twice is offered from the graveyard: " + first.get("options"));
        JsonObject pf = o.getAsJsonObject("playFrom");
        System.out.println("  Think Twice playFrom=" + pf + " cost=" + o.get("cost"));
        check("Graveyard".equals(pf.get("zone").getAsString()) && "Flashback".equals(ScriptPolicy.str(pf, "how")), "Graveyard, Flashback: " + pf);
        JsonObject fin = lastOfTurn(you, 1);
        check(zoneCount(fin, "You", "exile", "Think Twice") == 1 && zoneCount(fin, "You", "graveyard", "Think Twice") == 0, "flashed back: Think Twice is exiled");
        check(playerIn(fin, "You").getAsJsonArray("hand").size() == 1, "drew a card");
    }

    /**
     * playzones-library.state: Courser of Kruphix offers the Forest on top of your library (top:true); after it is played the
     * new top card (Grizzly Bears, a spell) is not offered.
     */
    static void libraryTopLand() throws Exception {
        ScriptPolicy you = smart("{'kind':'priority','pick':'Play Forest from the top of your library'}", "{'concede':true,'if':{'turn':3}}");
        game("playzones-library.state", you, policy("{'concede':true,'if':{'turn':3}}"));
        JsonObject first = priorities(you).get(0);
        JsonObject o = option(first, "Play Forest from the top of your library");
        check(o != null, "the top Forest is offered: " + first.get("options"));
        JsonObject pf = o.getAsJsonObject("playFrom");
        System.out.println("  Forest playFrom=" + pf);
        check("Library".equals(pf.get("zone").getAsString()) && pf.has("top") && pf.get("top").getAsBoolean(), "Library, top: " + pf);
        boolean bearsOffered = false, played = zoneCount(lastOfTurn(you, 1), "You", "battlefield", "Forest") == 3;
        for (JsonObject d : priorities(you)) {
            if (turn(d) != 1) continue;
            if (option(d, "Grizzly Bears") != null) bearsOffered = true;
        }
        check(played, "the Forest from the library is on the battlefield");
        check(!bearsOffered, "Courser does not let you cast Grizzly Bears from the library");
    }

    /** playzones-futuresight.state: Future Sight offers Grizzly Bears on top of your library; cast it. */
    static void libraryTopSpell() throws Exception {
        ScriptPolicy you = smart("{'kind':'priority','pick':'Cast Grizzly Bears from the top of your library'}", "{'concede':true,'if':{'turn':3}}");
        game("playzones-futuresight.state", you, policy("{'concede':true,'if':{'turn':3}}"));
        JsonObject first = priorities(you).get(0);
        check(option(first, "Cast Grizzly Bears from the top of your library") != null, "Grizzly Bears is offered from the library: " + first.get("options"));
        JsonObject fin = last(you);
        check(zoneCount(fin, "You", "battlefield", "Grizzly Bears") == 1, "Grizzly Bears was cast from the library");
    }

    /** playzones-gonti.state: Gonti exiles a Lightning Bolt from the Opponent's library; You cast it from the Opponent's exile. */
    static void opponentsExile() throws Exception {
        ScriptPolicy you = smart("{'kind':'priority','pick':'Cast Gonti'}",
                "{'kind':'priority','pick':'Cast from Opponent exile'}",
                "{'kind':'target','pick':'Opponent'}",
                "{'concede':true,'if':{'turn':3}}");
        game("playzones-gonti.state", you, policy("{'concede':true,'if':{'turn':3}}"));
        JsonObject offer = null;
        for (JsonObject d : priorities(you)) if (option(d, "Cast from Opponent exile") != null) { offer = d; break; }
        check(offer != null, "a card in the Opponent's exile is offered");
        JsonObject pf = option(offer, "Cast from Opponent exile").getAsJsonObject("playFrom");
        System.out.println("  Gonti card playFrom=" + pf + " label=" + option(offer, "Cast from Opponent exile").get("label"));
        check("Exile".equals(pf.get("zone").getAsString()) && !pf.get("mine").getAsBoolean() && "Opponent".equals(pf.get("owner").getAsString()), "the Opponent's exile: " + pf);
        check("lasting".equals(ScriptPolicy.str(pf, "untilKind")), "for as long as it remains exiled: " + pf);
        JsonObject fin = last(you);
        check(life(fin, "Opponent") == 17, "the Opponent's own Lightning Bolt hit them: " + life(fin, "Opponent"));
    }
}
