package mtgar.bridge;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/** 0.3.3: the boards of the last round of stops: one game each, you pass at every question; the opponent plays one card. */
final class Stops4 {
    private Stops4() {}

    /** What you were asked: "T2 MAIN1 | the stop's words | the stack | may cast: Village Rites", and the reasons of cards that can't be cast. */
    record Seen(List<String> asks, List<String> why, List<String> oppPlayed) {
        boolean asked(String... parts) {
            for (String a : asks) { boolean all = true; for (String p : parts) all &= a.contains(p); if (all) return true; }
            return false;
        }
    }

    /** card: the one your options are looked up for; theirs: "Reanimate>Serra Angel" to aim it, or null (they only attack). */
    static Seen play(String title, String card, String theirs, int turns, String... lines) throws Exception {
        Seen seen = new Seen(new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        BoardsQaTests.Bot you = new BoardsQaTests.Bot(d -> {
            if (BoardsQaTests.turn(d) > turns) return BoardsQaTests.concede();
            if (BoardsQaTests.is(d, "priority")) {
                String may = "";
                for (JsonElement e : d.getAsJsonArray("options")) {
                    JsonObject o = e.getAsJsonObject();
                    if (!ScriptPolicy.str(o, "label").startsWith("Cast " + card)) continue;
                    if (o.has("maybe") && !o.get("maybe").getAsBoolean()) seen.why.add(ScriptPolicy.str(o, "reason"));
                    else may = card;
                }
                StringBuilder st = new StringBuilder();
                for (JsonElement e : d.getAsJsonObject("state").getAsJsonArray("stack")) st.append(ScriptPolicy.str(e.getAsJsonObject(), "text"), 0, Math.min(60, ScriptPolicy.str(e.getAsJsonObject(), "text").length())).append(' ');
                seen.asks.add("T" + BoardsQaTests.turn(d) + " " + BoardsQaTests.phase(d) + " | " + ScriptPolicy.str(d, "stop") + " | " + st + "| may cast: " + may);
            }
            return null;
        }) {
            @Override
            public synchronized JsonObject onMessage(JsonObject msg) {
                JsonObject r = super.onMessage(msg);
                if (r != null && !r.has("concede")) r.add("smartStops", BoardsQaTests.j("{'enabled':true,'oppPace':'off','autoEndTurn':true}"));
                return r;
            }
        };
        String[] aim = theirs == null ? new String[0] : theirs.split(">");
        BoardsQaTests.Bot opp = new BoardsQaTests.Bot(d -> {
            if (BoardsQaTests.is(d, "attack") && BoardsQaTests.opt(d, "Hill Giant") >= 0) return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Hill Giant"));
            if (BoardsQaTests.is(d, "priority") && aim.length > 0 && seen.oppPlayed.isEmpty() && BoardsQaTests.stackEmpty(d) && BoardsQaTests.opt(d, "Cast " + aim[0]) >= 0) {
                seen.oppPlayed.add(aim[0]);
                return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Cast " + aim[0]));
            }
            if ((BoardsQaTests.is(d, "target") || BoardsQaTests.is(d, "choose")) && aim.length > 1 && BoardsQaTests.opt(d, aim[1]) >= 0) return BoardsQaTests.pick(d, BoardsQaTests.opt(d, aim[1]));
            return null;
        });
        List<String> b = new ArrayList<>(List.of("turn=1", "activeplayer=" + (theirs == null ? "p0" : "p1"), "activephase=MAIN1", "removesummoningsickness=true", "p0life=20", "p1life=20",
                "p0hand=", "p1hand=" + (aim.length > 0 ? aim[0] : ""), "p0library=" + BoardsQaTests.many("Craw Wurm", 10), "p1library=" + BoardsQaTests.many("Mountain", 10), "p1battlefield=Hill Giant;Mountain"));
        for (String l : lines) { String k = l.substring(0, l.indexOf('=') + 1); b.removeIf(x -> x.startsWith(k)); b.add(l); }
        BoardsQaTests.play(b, 60, new BoardsQaTests.S("You", you), new BoardsQaTests.S("Opponent", opp));
        System.out.println("  " + title + ": " + seen.asks.size() + " questions");
        for (String a : seen.asks) System.out.println("    " + a);
        if (!seen.why.isEmpty()) System.out.println("    can't cast: " + seen.why.get(0));
        // cast and resolved (you never answer it): a permanent is on the battlefield, a sorcery in the graveyard, as the opponent sees it
        if (aim.length > 0 && (seen.oppPlayed.isEmpty() || (BoardsQaTests.count(opp.lastState, "Opponent", "battlefield", aim[0]) <= 0
                && BoardsQaTests.count(opp.lastState, "Opponent", "graveyard", aim[0]) <= 0))) throw new AssertionError(title + ": BOARD NOT REACHED, " + aim[0] + " wasn't cast");
        return seen;
    }
}
