package mtgar.bridge;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/** Scratch probe for player report E-8: backing out of a land that hurts you. Prints only. */
final class E8Probe {
    static List<String> more(List<String> only) {
        if (!only.contains("e8Probe")) return only;
        List<String> l = new ArrayList<>(only);
        l.addAll(List.of(("rowsPayBack undoCancel soakFixB5CancelGivesBack manaUntapMidPayment castBackEverywhere castBackChalice castBackCommander autoPaysLife autoNotLethal payLeftovers altarOutlet "
                + "phyrexianLife manaDoubler undoLeftovers newCardCosts offeringAffordable offeringAutoPay plainWords sacrificeMakesMana soakFixB1Boards soakFixB11NotPayable soakFixB4NoAutoAfterHandTap "
                + "soakFixB4FailedAutoRepair soakFixB4AutoStillAfterHandTap soakFixB6Useless soakFixB7TableSource soakFixB8Markup soakFixB12NoLegalMode soakFixOneColourMana soakFixPreviewRefresh "
                + "undoAndAutoPayPreview undoBarrier autoPaySmart holdUpCounterspell holdUpSwords holdUpWarning floatMana chainMothmanReport chainMothmanByHand chainSignets chainAbility chainXSpell chainNotPayable "
                + "chainHybridFilter chainUnsureWording chainUndo chainTax chainNoColourPrompt chainHoldUp payFixNeedsColours payFixNeedsRestricted payFixNeedsChainStart payFixXMaxJegantha payFixRealPlaySphere "
                + "payFixJeganthaGeneric payFixSelfSourceClock payFixChainPaySelfTap huntManaChangers tablePolishUndoReasons tablePolishDelve castableTreasures titheNoMana").split(" ")));
        return l;
    }

    static String view(JsonObject d, String card) {
        JsonObject s = d.getAsJsonObject("state"), me = BoardsQaTests.player(s, "You");
        String land = "gone";
        for (JsonElement e : me.getAsJsonArray("battlefield")) if (card.equals(ScriptPolicy.str(e.getAsJsonObject(), "name"))) land = e.getAsJsonObject().has("tapped") && e.getAsJsonObject().get("tapped").getAsBoolean() ? "TAPPED" : "untapped";
        StringBuilder st = new StringBuilder();
        for (JsonElement e : s.getAsJsonArray("stack")) st.append(ScriptPolicy.str(e.getAsJsonObject(), "text")).append(ScriptPolicy.str(e.getAsJsonObject(), "description")).append(';');
        return "land " + land + ", life " + me.get("life") + ", pool " + me.get("manaPool") + ", stack " + s.getAsJsonArray("stack").size() + " [" + st + "] stop=\"" + ScriptPolicy.str(d, "stop") + "\" undo=" + d.get("undo");
    }

    static String opts(JsonObject d) {
        StringBuilder b = new StringBuilder();
        for (JsonElement e : d.getAsJsonArray("options")) b.append(ScriptPolicy.str(e.getAsJsonObject(), "label")).append(e.getAsJsonObject().has("castBack") ? "(back)" : "").append(e.getAsJsonObject().has("warning") ? "{" + ScriptPolicy.str(e.getAsJsonObject(), "warning") + "}" : "").append(" | ");
        return b.toString();
    }

    static void game(String card, boolean pay) throws Exception {
        List<String> b = new ArrayList<>(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true", "p0life=20", "p1life=20",
                "p0hand=Burning-Tree Emissary;Shock", "p0battlefield=" + card + ";Forest", "p1hand=", "p1battlefield=Plains",
                "p0library=" + BoardsQaTests.many("Island", 10), "p1library=" + BoardsQaTests.many("Plains", 10)));
        List<String> out = new ArrayList<>();
        int[] step = { 0 };
        BoardsQaTests.Bot you = new BoardsQaTests.Bot(d -> {
            String k = ScriptPolicy.str(d, "kind");
            if (k.equals("priority")) {
                if (step[0] == 0) {
                    step[0] = 1;
                    out.add("start: " + view(d, card));
                    int o = pay ? BoardsQaTests.opt(d, "Cast Burning-Tree") : -1;
                    if (!pay) for (JsonElement e : d.getAsJsonArray("options")) { String l = ScriptPolicy.str(e.getAsJsonObject(), "label"); if (l.startsWith("Tap for mana: " + card) && !l.contains("Add {C}")) o = e.getAsJsonObject().get("id").getAsInt(); }
                    return o < 0 ? BoardsQaTests.concede() : BoardsQaTests.pick(d, o);
                }
                if (step[0] == 1 || step[0] == 2) {
                    out.add("next priority: " + view(d, card));
                    boolean can = d.has("undo") && d.getAsJsonObject("undo").get("can").getAsBoolean();
                    if (!can || step[0] == 2) return BoardsQaTests.concede();
                    step[0] = 3;
                    JsonObject r = new JsonObject(); r.addProperty("seq", d.get("seq").getAsInt()); r.addProperty("undo", true);
                    return r;
                }
                out.add("after Z: " + view(d, card));
                return BoardsQaTests.concede();
            }
            if (k.equals("payMana")) {
                out.add("payment: " + opts(d) + " paidWith=" + d.get("paidWith") + " " + view(d, card));
                boolean tapped = d.has("paidWith");
                int o = -1;
                for (JsonElement e : d.getAsJsonArray("options")) { String l = ScriptPolicy.str(e.getAsJsonObject(), "label"); if (l.startsWith(tapped ? "Cancel" : card)) o = e.getAsJsonObject().get("id").getAsInt(); }
                return o < 0 ? BoardsQaTests.concede() : BoardsQaTests.pick(d, o);
            }
            out.add("question " + k + " \"" + ScriptPolicy.str(d, "prompt") + "\": " + opts(d) + " " + view(d, card));
            for (JsonElement e : d.getAsJsonArray("options")) if (ScriptPolicy.str(e.getAsJsonObject(), "label").contains("{R} or {G}")) return BoardsQaTests.pick(d, e.getAsJsonObject().get("id").getAsInt());
            return BoardsQaTests.pick(d, 0);
        });
        you.smartStops = true;
        LiveGame.play(LiveTests.decksDir(), List.of(new LiveGame.Seat("You", "mono-green.dck", LiveTests.connect(you)), new LiveGame.Seat("Opponent", "mono-red.dck", null)), 7, b,
                forge.game.GameType.Constructed, 1, 40);
        System.out.println("  == " + card + (pay ? " in a payment" : " at priority") + ":");
        for (String s : out) System.out.println("   = " + s);
        for (JsonObject m : you.kept) if (!"gameOver".equals(ScriptPolicy.str(m, "type"))) System.out.println("   = message: " + m);
    }

    static void run() throws Exception {
        for (String c : new String[] { "City of Brass", "Mana Confluence", "Karplusan Forest" }) { game(c, false); game(c, true); }
    }
}
