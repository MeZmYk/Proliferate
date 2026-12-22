// mtg-ar bridge tests. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import forge.item.PaperCard;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 0.3.3 reliability release: player reports. Registered in LiveTests.
 *   heroicProbe        debug (only when named): Heroic Intervention vs Wrath of God with Witherbloom's affinity and Arcane Signet
 *   heroicVsWrath      @sterling5410's report: the opponent's Wrath of God stops the player (default smart stops), Heroic
 *                      Intervention is listed as affordable ({G} with Witherbloom's affinity), payment asks {G}, Arcane Signet
 *                      pays it, and Witherbloom and Grizzly Bears survive the Wrath
 *   wipeNoNag          channel review: tapped out (nothing payable) = no question for a wipe, in default and "every opponent
 *                      spell"; tapped out with Fierce Guardianship and a commander out = a question, and it is cast free
 *   thirstOneArtifact  audit: Thirst for Knowledge ("discard two cards unless you discard an artifact card") offers the way first;
 *                      "Discard one artifact card" then Sol Ring discards only Sol Ring
 *   shortCostSays      audit: Crew 3 with Llanowar Elves alone (power 1) says "total power 1; this needs 3" (the prompt lists each
 *                      creature's power), then Elves + Bears crew it; Uro's escape with 3 of 5 cards says it needs exactly 5
 *   deckImportFixes    deck audit: ANSI / UTF-16 deck files read like DeckImport (Open / Play used to fail with a 500); "1 [M21]
 *                      Cultivate" lines are cards (they vanished); a 2-card sideboard that can't command (Cultivate, Counterspell)
 *                      stays the sideboard of an Atraxa list instead of becoming its commanders
 *   xTargetSpells      priority audit: Repeal (target with mana value X) is offered with only a mana value 2 target, and cast
 *                      with X = 2 it returns Grizzly Bears
 *   manaDoubler        payment audit: Mirari's Wake + four Forests: Craterhoof Behemoth is offered (not "can't pay"), the turn is
 *                      not ended for you, and Auto casts it
 *   blocksWindow       priority audit: after blocks you are asked when attacked ("lethal" at 3 life vs Hill Giant; Fog saves you)
 *                      and when your own attack is blocked (Giant Growth in hand)
 *   counterHeld        priority audit: Counterspell up, the opponent casts Craterhoof: you are asked ("your Counterspell can
 *                      respond") and Counterspell counters it
 *   autoNotLethal      payment audit: at 1 life with only City of Brass, paying Opt offers no Auto and says it would be lethal
 *   ninjutsuWindow     zones audit: Yuriko in the command zone, Ornithopter unblocked: you are asked after blocks with default stops,
 *                      and commander ninjutsu brings Yuriko in
 *   miracleCost        zones audit: the miracle offer for Terminus says {W} (its miracle cost), not {4}{W}{W}
 *   zonesCommander     zones audit: persist / escape commanders and two bounced partners are asked (important, with why)
 *   zonesOffers        zones audit: Sen Triplets offers the opponent's hand with playFrom; Warp lasts; Reckless Impulse's "Last
 *                      chance" not a turn early; Telepathy shows the opponent's hand and Oracle of Mul Daya your top card
 *   replacementCounters triggers audit: Auto orders Hardened Scales ("that many plus one") before Doubling Season ("twice")
 *   strionicOwnTrigger triggers audit: your own Soul Warden trigger on the stack with Strionic Resonator ready: you are asked
 *   spreeModeCost      triggers audit: Caught in the Crossfire's Spree modes say "(+{1})"
 *   multiBlock         table audit: Palace Guard's block options say blocksMax, and blocking both attackers is accepted
 *   moreThreats        priority audit #8-9: Black Sun's Zenith stops you as board-wide; Reanimate stops you when Tormod's Crypt can
 *                      answer it
 *   payLeftovers       payment audit: Deadly Dispute with only a Treasure is not castable; Utopia Sprawl's extra mana counts;
 *                      convoke on the opponent's turn
 *   unfinishedDeck     formats audit #5: the check gives a reason ("legality") for a 6-card Constructed and a 7-card Commander
 *                      deck (the Play screen asks "Play it anyway?"), and none for a normal precon list
 *   altarOutlet        combos audit #1: Phyrexian Altar + Blood Artist stops you for Wrath of God; Gravecrawler + Altar gets its main
 *                      phase with "End my turn automatically"; an Altar with nothing to gain still lets the turn pass
 *   newCardCosts       new-cards audit #3/#4/#6/#7: Firebending mana is asked about once in combat; Harmonize and Waterbend count
 *                      the creatures they tap; an optional cost you can't pay (behold a Dragon) isn't offered
 *   unsureSources      staples audit #6-7: Nykthos, Urza, Relic of Legends and Green Sun's Zenith for 0 don't let the turn pass
 *   undoCancel         undo audit #1-3: a misclicked land doesn't pass the turn while another land was possible; a cancel that
 *                      cost life (pain land) can be undone; cancelling a response keeps your priority
 *   sagaLastChance     staples audit #5: Urza's Saga's chapter III on the stack asks once, with the Construct ability offered
 *   comboRepeat        combos audit #2: Kiki-Jiki + Zealous Conscripts run three times by hand is offered "Repeat"; 5 more
 *                      rounds run on the server and stop by themselves
 *   comboOpponents     review of CycleRepeat: with opponents named Opponent 1, 2 and 3, pinging them in no set order is no combo; pinging
 *                      Opponent 2 every time is, and the repeat keeps hitting only Opponent 2
 *   samePlaneswalker   combat audit #6: Opponent 1 and Opponent 2 both have Elspeth, Knight-Errant: two defenders with their own names,
 *                      and attacking Opponent 2's hits hers only
 *   attackLimitSaid    combat audit #8: three attackers into Crawlspace are refused with "At most 2 creatures can attack ..."
 *   theirStepTicked    formats audit #9: a step ticked for opponents' turns stops even when nothing looks affordable
 *   titheNoMana        staples audit #8: Smothering Tithe's "Pay {2}?" with nothing to pay with is declined with a note
 *   teamCombat         hunt variants #1-2 (Team battle freezes): one creature blocking a menace attacker is refused with a reason
 *                      and "no blocks" then works (also: two creatures, conceding at the block, two players); an ally's
 *                      Juggernaut or goaded creature doesn't trap your attack (no attack, End turn), your own Juggernaut still must
 *   plainWords         staples audit #8: Sylvan Library and Mox Diamond questions say what they mean
 *   undoLeftovers      undo audit #6: undo names the land it untaps; an undone and recast spell is counted once
 *   teamCombat2        hunt variants A/B: refused team blocks and attacks come back with a reason and can be changed
 *   autoPaysLife       hunt batch 1 #3: Auto's life payment is said, counted as lethal, never pressed for you; Phyrexian Tower
 *   sacrificeMakesMana hunt batch 1 #4: a sacrifice that also makes mana first is castable (Natural Order, Crop Rotation)
 *   drannithHand       hunt batch 1 #6: an opponent's Drannith Magistrate stops only casting from outside your hand
 *   kickerOnlyTargets  hunt batch 1 #7: a spell whose only targets need its kicker is offered; declining the kicker is refused
 *   modalAnswers       hunt batch 1 #5 / #9: modal and enters-the-battlefield counters get a window; redirects only for targeted items
 *   journalsReleased   channel review: undo journals (and practice games) are dropped however a game ends
 *   offeringAffordable payment audit #11: Offering's discount counts as a way to pay
 *   undoLandColours    B-76, B-70: a public colour choice doesn't block Undo; a land with a resolved trigger says why
 *   concedeEndsGame    E-1: conceding at an open question that ends the game (Team battle, two players) reaches the end screen
 *   otherFaceShown     new-cards audit #9: a double-faced card's other side is sent; a face-down card's is not
 *   heroicEndTurn      the same Wrath stops the player while End turn is running (End turn is cancelled), and while Resolve all is
 *   massByType         Terminus and Cataclysm (not matched by the old wording check) stop the player as "affects everyone"
 *   phyrexianLife      GitHub issue #3: Gitaxian Probe ({U/P}, no blue source) is paid with "Pay 2 life (for phyrexian mana)";
 *                      with K'rrik out, Doom Blade ({1}{B}, one Swamp) is listed affordable and paid with "Pay 2 life instead of {B}" + the
 *                      Swamp
 *   stopPassingNow     a Mac player "couldn't get back out of End turn": stopPassing() ends Resolve all / End turn at once
 *   portAfterGame      GitHub issue #1: right after a game's connection closed (the server side closes first, as at game end,
 *                      leaving TIME_WAIT on macOS / Linux), the game port counts as free at once; the prompt no longer says to click a life total
 */
final class Reliability033Tests {
    private Reliability033Tests() {}

    /** A scripted seat with smart stops on (as players have them), plus any extra smart-stop settings. */
    static MechanicsQaTests.Recorder seat(JsonObject extra, String... intents) {
        List<JsonObject> list = new ArrayList<>();
        for (String s : intents) list.add(com.google.gson.JsonParser.parseString(s.replace('\'', '"')).getAsJsonObject());
        return new MechanicsQaTests.Recorder(list) {
            @Override
            public synchronized JsonObject onMessage(JsonObject msg) {
                JsonObject r = super.onMessage(msg);
                if (r != null && !r.has("concede") && "decision".equals(ScriptPolicy.str(msg, "type"))) {
                    JsonObject stops = new JsonObject();
                    stops.addProperty("enabled", true);
                    stops.addProperty("oppPace", "off");
                    stops.addProperty("autoEndTurn", false);
                    if (extra != null) for (var e : extra.entrySet()) stops.add(e.getKey(), e.getValue());
                    r.add("smartStops", stops);
                }
                return r;
            }
        };
    }

    static void dump(String title, ScriptPolicy p, int max) {
        System.out.println("  --- " + title);
        int n = 0;
        synchronized (p.received()) {
            for (JsonObject m : p.received()) {
                String t = ScriptPolicy.str(m, "type");
                if ("decision".equals(t)) {
                    if (n++ > max) break;
                    StringBuilder o = new StringBuilder();
                    if (m.has("options")) for (JsonElement e : m.getAsJsonArray("options")) {
                        JsonObject x = e.getAsJsonObject();
                        String l = ScriptPolicy.str(x, "label");
                        o.append(l.length() > 90 ? l.substring(0, 90) : l).append(x.has("affordable") ? " [affordable=" + x.get("affordable") + "]" : "").append(" | ");
                    }
                    JsonObject st = m.has("state") ? m.getAsJsonObject("state") : null;
                    String stack = st != null && st.has("stack") ? st.get("stack").toString() : "";
                    System.out.println("  D " + ScriptPolicy.str(m, "kind") + " turn=" + (st != null ? st.get("turn") : "") + " " + (st != null ? ScriptPolicy.str(st, "phase") : "")
                            + " stop=" + ScriptPolicy.str(m, "stop") + " prompt=" + ScriptPolicy.str(m, "prompt").replace("\n", " / ")
                            + (stack.length() > 2 ? " stack=" + (stack.length() > 160 ? stack.substring(0, 160) : stack) : "") + "\n      options: " + o);
                } else if ("update".equals(t) && m.toString().contains("Heroic") || "message".equals(t) || (m.has("autoPassed") && m.toString().contains("Wrath"))) {
                    String s = m.toString();
                    System.out.println("  M " + (s.length() > 260 ? s.substring(0, 260) : s));
                }
            }
        }
    }

    static void heroicProbe() throws Exception {
        // (1) default smart stops: does the player get a stop when Wrath of God is cast?
        MechanicsQaTests.Recorder you = seat(null, "{'kind':'priority','pick':'Cast Heroic Intervention'}", "{'kind':'payMana','pick':'Arcane Signet'}");
        MechanicsQaTests.Recorder opp = MechanicsQaTests.rec("{'kind':'priority','pick':'Cast Wrath of God'}");
        JsonObject end = MechanicsQaTests.play("heroic-witherbloom-wrath.state", true, null, null, you, opp, 90);
        dump("default smart stops", you, 14);
        System.out.println("  end: " + end.toString().substring(0, Math.min(300, end.toString().length())));
        // (3) own turn, same board: is Heroic Intervention listed as affordable, what does payment show, can Signet be tapped?
        MechanicsQaTests.Recorder you3 = seat(null, "{'kind':'priority','pick':'Cast Heroic Intervention'}", "{'kind':'payMana','pick':'Arcane Signet'}");
        JsonObject end3 = MechanicsQaTests.play("heroic-witherbloom-ownturn.state", true, null, null, you3, MechanicsQaTests.rec(), 90);
        dump("own turn, same board", you3, 8);
        System.out.println("  end: " + end3.toString().substring(0, Math.min(300, end3.toString().length())));
        // (2) forced stop on every opponent spell: is it listed as affordable, what does payment show, can Signet be tapped?
        JsonObject all = new JsonObject();
        all.addProperty("stopOnEveryOpponentSpell", true);
        if ("off".equals(System.getenv("HEROIC_STOPS"))) all.addProperty("enabled", false);
        MechanicsQaTests.Recorder you2 = seat(all, "{'kind':'priority','pick':'Cast Heroic Intervention'}", "{'kind':'payMana','pick':'Arcane Signet'}");
        MechanicsQaTests.Recorder opp2 = MechanicsQaTests.rec("{'kind':'priority','pick':'Cast Wrath of God'}");
        JsonObject end2 = MechanicsQaTests.play("heroic-witherbloom-wrath.state", true, null, null, you2, opp2, 90);
        dump("stop on every opponent spell", you2, 14);
        System.out.println("  end: " + end2.toString().substring(0, Math.min(300, end2.toString().length())));
    }

    /** The first priority decision of "You" asked while an opponent's spell named `spell` was on the stack, or null. */
    static JsonObject stopDuring(ScriptPolicy p, String spell) {
        synchronized (p.received()) {
            for (JsonObject m : p.received()) {
                if (!"decision".equals(ScriptPolicy.str(m, "type")) || !"priority".equals(ScriptPolicy.str(m, "kind")) || !m.has("state")) continue;
                JsonObject st = m.getAsJsonObject("state");
                if (st.has("stack") && st.get("stack").toString().contains(spell)) return m;
            }
        }
        return null;
    }

    static JsonObject option(JsonObject d, String prefix) {
        for (JsonElement e : d.getAsJsonArray("options")) if (ScriptPolicy.str(e.getAsJsonObject(), "label").startsWith(prefix)) return e.getAsJsonObject();
        return null;
    }

    static void heroicVsWrath() throws Exception {
        // the same board under the three ways players run priority (channel review): default smart stops, "stop on every
        // opponent spell", and smart stops off (BridgeController's plain path)
        String[][] modes = { { "default", null }, { "every opponent spell", "stopOnEveryOpponentSpell" }, { "smart stops off", "off" } };
        for (String[] mode : modes) {
            JsonObject extra = null;
            if (mode[1] != null) {
                extra = new JsonObject();
                if (mode[1].equals("off")) extra.addProperty("enabled", false); else extra.addProperty(mode[1], true);
            }
            MechanicsQaTests.Recorder you = seat(extra, "{'kind':'priority','pick':'Cast Heroic Intervention'}", "{'kind':'payMana','pick':'Arcane Signet'}");
            MechanicsQaTests.Recorder opp = MechanicsQaTests.rec("{'kind':'priority','pick':'Cast Wrath of God'}");
            MechanicsQaTests.play("heroic-witherbloom-wrath.state", true, null, null, you, opp, 90);
            String m = mode[0] + ": ";
            JsonObject d = stopDuring(you, "Wrath of God");
            LiveTests.check(d != null, m + "the player is asked while Wrath of God is on the stack");
            if (mode[1] == null) LiveTests.check(ScriptPolicy.str(d, "stop").contains("affects everyone"), m + "the stop says why: " + ScriptPolicy.str(d, "stop"));
            JsonObject heroic = option(d, "Cast Heroic Intervention");
            LiveTests.check(heroic != null && !(heroic.has("affordable") && !heroic.get("affordable").getAsBoolean()),
                    m + "Heroic Intervention is listed as affordable ({G} with Witherbloom's affinity): " + heroic);
            JsonObject pay = null;
            synchronized (you.received()) { for (JsonObject x : you.received()) if ("payMana".equals(ScriptPolicy.str(x, "kind"))) { pay = x; break; } }
            LiveTests.check(pay != null && ScriptPolicy.str(pay, "prompt").contains("Pay Mana Cost: {G}") && option(pay, "Arcane Signet") != null,
                    m + "payment asks {G} and offers Arcane Signet: " + (pay == null ? null : ScriptPolicy.str(pay, "prompt")));
            boolean resolvedFirst = false, wrathDone = false, survived = false;
            List<String> after = null;
            synchronized (you.received()) {
                for (JsonObject x : you.received()) {
                    String t = x.toString();
                    if (t.contains("Resolved: Heroic Intervention")) resolvedFirst = true;
                    if (resolvedFirst && t.contains("Resolved: Wrath of God")) wrathDone = true;
                    if (wrathDone && after == null && x.has("state") && LiveTests.playerIn(x, "You") != null) {
                        after = LiveTests.creatures(x, "You");
                        survived = after.contains("Witherbloom, the Balancer") && after.contains("Grizzly Bears");
                    }
                }
            }
            LiveTests.check(resolvedFirst, m + "Heroic Intervention resolved (before the Wrath)");
            LiveTests.check(survived, m + "Witherbloom and Grizzly Bears survive the Wrath (indestructible): " + after);
        }
    }

    /** Channel review ("don't overcorrect into nagging"): truly tapped out = no question; a free spell = a question. */
    static void wipeNoNag() throws Exception {
        for (String mode : new String[] { "default", "stopOnEveryOpponentSpell" }) {
            JsonObject extra = null;
            if (!mode.equals("default")) { extra = new JsonObject(); extra.addProperty(mode, true); }
            MechanicsQaTests.Recorder you = seat(extra);
            MechanicsQaTests.Recorder opp = MechanicsQaTests.rec("{'kind':'priority','pick':'Cast Wrath of God'}");
            MechanicsQaTests.play("heroic-witherbloom-tappedout.state", true, null, null, you, opp, 90);
            LiveTests.check(stopDuring(you, "Wrath of God") == null, mode + ": tapped out (Signet tapped too): Wrath of God passes without a question");
        }
        MechanicsQaTests.Recorder you = seat(null, "{'kind':'priority','pick':'Fierce Guardianship instead pay'}");
        MechanicsQaTests.Recorder opp = MechanicsQaTests.rec("{'kind':'priority','pick':'Cast Wrath of God'}");
        MechanicsQaTests.play("fierce-tappedout-wrath.state", true, null, null, you, opp, 90);
        JsonObject d = stopDuring(you, "Wrath of God");
        LiveTests.check(d != null && option(d, "Cast Fierce Guardianship") != null && d.get("options").toString().contains("instead pay: {0}"),
                "tapped out with Fierce Guardianship and a commander out: Wrath of God stops you, and it is offered: " + (d == null ? "no stop" : d.get("options")));
        boolean countered = false;
        synchronized (you.received()) { for (JsonObject x : you.received()) if (x.toString().contains("Resolved: Fierce Guardianship")) countered = true; }
        if (!countered) dump("fierce", you, 10);
        LiveTests.check(countered, "Fierce Guardianship was cast for free and resolved");
    }

    static void heroicEndTurn() throws Exception {
        for (String mode : new String[] { "endTurn", "resolveAll" }) {
            JsonObject extra = new JsonObject();
            extra.addProperty(mode, true);
            MechanicsQaTests.Recorder you = seat(extra);
            MechanicsQaTests.Recorder opp = MechanicsQaTests.rec("{'kind':'priority','pick':'Cast Wrath of God'}");
            MechanicsQaTests.play("heroic-witherbloom-wrath.state", true, null, null, you, opp, 90);
            JsonObject d = stopDuring(you, "Wrath of God");
            LiveTests.check(d != null, mode + ": the player is still asked while Wrath of God is on the stack");
            String why = ScriptPolicy.str(d, "stop");
            LiveTests.check(why.contains("affects everyone") && why.contains("cancelled"), mode + ": and told it was cancelled: " + why);
        }
    }

    static void massByType() throws Exception {
        for (String[] c : new String[][] { { "heroic-witherbloom-terminus.state", "Terminus" }, { "heroic-witherbloom-cataclysm.state", "Cataclysm" } }) {
            MechanicsQaTests.Recorder you = seat(null);
            MechanicsQaTests.Recorder opp = MechanicsQaTests.rec("{'kind':'priority','pick':'Cast " + c[1] + "'}");
            MechanicsQaTests.play(c[0], true, null, null, you, opp, 90);
            JsonObject d = stopDuring(you, c[1]);
            LiveTests.check(d != null && ScriptPolicy.str(d, "stop").contains("affects everyone"),
                    c[1] + " stops the player as a board-wide effect: " + (d == null ? "no stop" : ScriptPolicy.str(d, "stop")));
        }
    }

    /** debug (only when named): Phyrexian mana and K'rrik: what does the payment question offer? */
    static void phyrexianProbe() throws Exception {
        String pick = System.getenv().getOrDefault("PHY_PICK", "life");
        MechanicsQaTests.Recorder you = seat(null, "{'kind':'priority','pick':'Cast Gitaxian Probe'}", "{'kind':'target','pick':'Opponent'}", "{'kind':'payMana','pick':'" + pick + "'}",
                "{'kind':'priority','pick':'Cast Doom Blade'}", "{'kind':'target','pick':'Hill Giant'}", "{'kind':'payMana','pick':'" + pick + "'}");
        JsonObject end = MechanicsQaTests.play("phyrexian-life-krrik.state", false, null, null, you, MechanicsQaTests.rec(), 60);
        dump("phyrexian + K'rrik", you, 12);
        System.out.println("  end: " + end.toString().substring(0, Math.min(400, end.toString().length())));
    }

    static void phyrexianLife() throws Exception {
        MechanicsQaTests.Recorder you = seat(null, "{'kind':'priority','pick':'Cast Gitaxian Probe'}", "{'kind':'target','pick':'Opponent'}",
                "{'kind':'payMana','pick':'Pay 2 life'}", "{'kind':'priority','pick':'Cast Doom Blade'}", "{'kind':'target','pick':'Hill Giant'}",
                "{'kind':'payMana','pick':'Pay 2 life'}", "{'kind':'payMana','pick':'Swamp'}");
        JsonObject end = MechanicsQaTests.play("phyrexian-life-krrik.state", false, null, null, you, MechanicsQaTests.rec(), 60);
        JsonObject first = null, probePay = null;
        boolean clickText = false;
        synchronized (you.received()) {
            for (JsonObject m : you.received()) {
                if (!"decision".equals(ScriptPolicy.str(m, "type"))) continue;
                if (first == null && "priority".equals(ScriptPolicy.str(m, "kind"))) first = m;
                if ("payMana".equals(ScriptPolicy.str(m, "kind"))) {
                    if (probePay == null) probePay = m;
                    if (ScriptPolicy.str(m, "prompt").contains("Click on your life total")) clickText = true;
                }
            }
        }
        JsonObject blade = first == null ? null : option(first, "Cast Doom Blade");
        LiveTests.check(blade != null && !(blade.has("affordable") && !blade.get("affordable").getAsBoolean()),
                "with K'rrik, Doom Blade ({1}{B}, one Swamp) is listed affordable: " + blade);
        LiveTests.check(probePay != null && option(probePay, "Pay 2 life (for phyrexian mana)") != null,
                "Gitaxian Probe's payment offers \"Pay 2 life (for phyrexian mana)\": " + (probePay == null ? null : probePay.get("options")));
        LiveTests.check(!clickText, "no prompt tells the player to click a life total");
        String cast = end.has("cast") && end.getAsJsonObject("cast").has("You") ? end.getAsJsonObject("cast").get("You").toString() : "";
        LiveTests.check(cast.contains("Gitaxian Probe") && cast.contains("Doom Blade"), "both spells were cast: " + cast);
        boolean life36 = false;
        synchronized (you.received()) {
            for (JsonObject m : you.received()) {
                JsonObject me = LiveTests.playerIn(m, "You");
                if (me != null && me.has("life") && me.get("life").getAsInt() == 36) life36 = true;
            }
        }
        LiveTests.check(life36, "the player paid 4 life in all (40 -> 36)");
    }

    static void portAfterGame() throws Exception {
        int port;
        try (java.net.ServerSocket s = new java.net.ServerSocket(0)) { port = s.getLocalPort(); }
        try (java.net.ServerSocket listen = new java.net.ServerSocket()) {
            listen.setReuseAddress(AppServer.REUSE_ADDRESS);
            listen.bind(new java.net.InetSocketAddress("127.0.0.1", port));
            try (java.net.Socket client = new java.net.Socket("127.0.0.1", port); java.net.Socket served = listen.accept()) {
                served.getOutputStream().write(1);
                client.getInputStream().read();
                served.close();   // the server closes first, as at the end of a game: its side waits in TIME_WAIT
                Thread.sleep(100);
            }
        }
        long t0 = System.currentTimeMillis();
        boolean free = false;
        while (!free && System.currentTimeMillis() - t0 < 2000) { free = AppServer.listenPortFree("127.0.0.1", port); if (!free) Thread.sleep(100); }
        LiveTests.check(free, "the game port is free again within 2 s of the last game's connection closing (reuse=" + AppServer.REUSE_ADDRESS + ")");
    }

    static void stopPassingNow() {
        SmartStops st = new SmartStops();
        JsonObject on = new JsonObject();
        on.addProperty("enabled", true);
        on.addProperty("resolveAll", true);
        st.apply(on, null);
        LiveTests.check(st.passingEverything(null), "Resolve all is running");
        st.stopPassing();
        LiveTests.check(!st.passingEverything(null), "stopPassing ends it at once");
        LiveTests.check(!st.toJson(null).get("resolveAll").getAsBoolean() && !st.toJson(null).get("endTurn").getAsBoolean(), "and the settings say so: " + st.toJson(null));
    }

    static void thirstOneArtifact() throws Exception {
        MechanicsQaTests.Recorder you = seat(null, "{'kind':'priority','pick':'Cast Thirst for Knowledge'}", "{'kind':'confirm','pick':'Discard one artifact card'}",
                "{'kind':'select','pick':['Sol Ring']}");
        MechanicsQaTests.play("thirst-discard-artifact.state", false, null, null, you, MechanicsQaTests.rec(), 60);
        JsonObject way = null;
        java.util.List<String> grave = null;
        synchronized (you.received()) {
            for (JsonObject m : you.received()) {
                if ("decision".equals(ScriptPolicy.str(m, "type")) && ScriptPolicy.str(m, "prompt").contains("unless you discard one artifact")) way = m;
                JsonObject me = LiveTests.playerIn(m, "You");
                if (grave == null && m.toString().contains("Resolved: Thirst for Knowledge") && me != null && me.has("graveyard")) {
                    grave = new java.util.ArrayList<>();
                    for (JsonElement e : me.getAsJsonArray("graveyard")) grave.add(ScriptPolicy.str(e.getAsJsonObject(), "name"));
                }
            }
        }
        if (way == null) dump("thirst", you, 10);
        LiveTests.check(way != null && option(way, "Discard one artifact card") != null && option(way, "Discard 2 cards") != null,
                "Thirst for Knowledge asks the way first: " + (way == null ? null : way.get("options")));
        LiveTests.check(grave != null && grave.contains("Sol Ring") && !grave.contains("Shock") && !grave.contains("Opt"),
                "only Sol Ring was discarded: graveyard " + grave);
    }

    static boolean saw(ScriptPolicy p, String text) {
        synchronized (p.received()) { for (JsonObject m : p.received()) if (m.toString().contains(text)) return true; }
        return false;
    }

    static void shortCostSays() throws Exception {
        // 0.3.3 (new-cards audit #5): a short choice is asked again (no second Crew activation needed)
        MechanicsQaTests.Recorder you = seat(null, "{'kind':'priority','pick':'Crew'}", "{'kind':'select','pick':['Llanowar Elves']}",
                "{'kind':'select','pick':['Llanowar Elves','Grizzly Bears']}");
        MechanicsQaTests.play("crew-total-power.state", false, null, null, you, MechanicsQaTests.rec(), 60);
        if (!saw(you, "this needs 3")) dump("crew", you, 10);
        LiveTests.check(saw(you, "Tap creatures with total power 3 or more. Power: Grizzly Bears 2"), "the Crew prompt names the goal and each power");
        LiveTests.check(saw(you, "Those creatures have total power 1; this needs 3."), "Elves alone (power 1) is refused with a reason");
        LiveTests.check(saw(you, "Skysovereign, Consul Flagship becomes") || saw(you, "Resolved: Skysovereign"), "Elves + Bears crew it");
        MechanicsQaTests.Recorder you2 = seat(null, "{'kind':'priority','pick':'from your graveyard'}", "{'kind':'choose','pick':['Shock','Opt','Duress']}",
                "{'kind':'select','pick':['Shock','Opt','Duress']}");
        MechanicsQaTests.play("escape-exact-count.state", false, null, null, you2, MechanicsQaTests.rec(), 60);
        if (!saw(you2, "; this needs exactly 5")) {
            synchronized (you2.received()) { for (JsonObject m : you2.received()) if (m.toString().contains("needs exactly")) System.out.println("  MSG " + m); }
            dump("escape", you2, 10);
        }
        LiveTests.check(saw(you2, "; this needs exactly 5 (Exile five other cards from your graveyard)."), "escape with fewer than 5 cards says it needs exactly 5");
        // Teamwork (CostTeamwork extends CostTapType with "withTotalPowerGE") takes the same path as Crew above; no test board
        // got the tap question asked (a single able creature is picked by itself), so it isn't run here
    }

    static void deckImportFixes() throws Exception {
        java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("prolif-decks");
        java.nio.file.Path u16 = dir.resolve("u16.txt"), ansi = dir.resolve("ansi.txt");
        byte[] body = "1 Sol Ring\r\n1 Lim-D\u00fbl's Vault\r\n".getBytes(java.nio.charset.StandardCharsets.UTF_16LE);
        byte[] withBom = new byte[body.length + 2];
        withBom[0] = (byte) 0xFF; withBom[1] = (byte) 0xFE;
        System.arraycopy(body, 0, withBom, 2, body.length);
        java.nio.file.Files.write(u16, withBom);
        java.nio.file.Files.write(ansi, "1 Sol Ring\r\n1 Lim-D\u00fbl's Vault\r\n".getBytes(java.nio.charset.Charset.forName("windows-1252")));
        LiveTests.check(DeckImport.readText(u16).contains("Lim-D\u00fbl's Vault"), "a UTF-16 deck file reads");
        LiveTests.check(DeckImport.readText(ansi).contains("Lim-D\u00fbl's Vault"), "an ANSI deck file reads");
        // 0.3.3 decks audit §8: one-slash faces, a bare "Goblin", "Forest<tab>10", exact spellings past 30 unknown names
        LiveTests.check(DeckImport.find("Brazen Borrower/Petty Theft", null) != null && DeckImport.find("Brazen Borrower/Petty Theft", null).getName().startsWith("Brazen Borrower"), "Brazen Borrower/Petty Theft is found");
        PaperCard sf = DeckImport.find("Start / Fire", null);
        LiveTests.check(sf == null || !sf.getName().equals("Start // Finish"), "'Start / Fire' is not quietly Start // Finish: " + (sf == null ? null : sf.getName()));
        PaperCard sf2 = DeckImport.find("Start / Sprint", null);
        LiveTests.check(sf2 == null, "'Start / Sprint' (no such second face) is unknown, not Start // ...: " + (sf2 == null ? null : sf2.getName()));
        // meld cards: either half with the melded name (Brisela is on Gisela's card)
        for (String half : new String[] { "Bruna, the Fading Light", "Gisela, the Broken Blade" }) {
            PaperCard m = DeckImport.find(half + " // Brisela, Voice of Nightmares", null);
            LiveTests.check(m != null && m.getName().startsWith(half), half + " // Brisela, Voice of Nightmares is found: " + (m == null ? null : m.getName()));
        }
        PaperCard gob = DeckImport.find("Goblin", null);
        LiveTests.check(gob == null || !gob.getName().contains("_"), "a bare 'Goblin' is not '_____ Goblin': " + (gob == null ? null : gob.getName()));
        DeckImport.Result tabbed = DeckImport.parse("tab", "Forest\t10\nIsland\t3\n", false);
        forge.deck.Deck td = tabbed.parsed() != null ? tabbed.parsed() : tabbed.deck();
        LiveTests.check(td != null && td.getMain().countAll() == 13, "'Forest<tab>10' is 10 Forests: " + (td == null ? null : td.getMain().countAll()));
        StringBuilder junk = new StringBuilder();
        for (int i = 0; i < 31; i++) junk.append("1 Zzqx Notacard ").append(i).append('\n');
        junk.append("1 Lim Duls Vault\n");
        DeckImport.Result many = DeckImport.parse("junk", junk.toString(), false);
        forge.deck.Deck md = many.parsed() != null ? many.parsed() : many.deck();
        LiveTests.check(md != null && md.getMain().countAll() == 1, "past 30 unknown names, 'Lim Duls Vault' is still read: " + (md == null ? null : md.getMain().countAll()));
        // 0.3.3 batch 2: "// Ramp" straight after the commander ends the Commander section
        DeckImport.Result cm = DeckImport.parse("cmt", "Commander\n1 Atraxa, Praetors' Voice\n// Ramp\n1 Sol Ring\n1 Cultivate\n", true);
        forge.deck.Deck cmd = cm.parsed() != null ? cm.parsed() : cm.deck();
        LiveTests.check(cmd != null && cmd.get(forge.deck.DeckSection.Commander).countAll() == 1 && cmd.getMain().countAll() == 2,
                "a '//' heading after the commander ends the Commander section: " + (cmd == null ? null : cmd.get(forge.deck.DeckSection.Commander).toFlatList() + " / main " + cmd.getMain().countAll()));
        DeckImport.Result r = DeckImport.parse("tags", "1 [M21] Cultivate\n1 [C21] Counterspell\n1 [2XM] Sol Ring\n", false);
        LiveTests.check(r.deck() != null && r.deck().getMain().countAll() == 3, "set-tag-first lines are 3 cards: " + (r.deck() == null ? null : r.deck().getMain().countAll()) + " " + r.problems());
        StringBuilder list = new StringBuilder("1 Atraxa, Praetors' Voice\n96 Forest\n1 Sol Ring\n\nSIDEBOARD:\n1 Cultivate\n1 Counterspell\n");
        DeckImport.Result a = DeckImport.parse("atraxa", list.toString(), true);
        forge.deck.Deck d = a.parsed() != null ? a.parsed() : a.deck();
        boolean noBadCmd = d == null || !d.has(forge.deck.DeckSection.Commander) || d.get(forge.deck.DeckSection.Commander).toFlatList().stream()
                .noneMatch(c -> c.getName().equals("Cultivate") || c.getName().equals("Counterspell"));
        LiveTests.check(noBadCmd, "Cultivate / Counterspell (a sideboard that can't command) are not made the commanders: "
                + (d != null && d.has(forge.deck.DeckSection.Commander) ? d.get(forge.deck.DeckSection.Commander).toFlatList() : "none"));
        LiveTests.check(d != null && d.getMain().countAll() == 98, "and they don't join the main deck (98): " + (d == null ? null : d.getMain().countAll()));
        DeckImport.Result o = DeckImport.parse("own", "Commander\n1 Atraxa, Praetors' Voice\n\nDeck\n98 Forest\n1 Sol Ring\n", true, List.of("Omnath, Locus of Mana"));
        forge.deck.Deck od = o.parsed() != null ? o.parsed() : o.deck();
        LiveTests.check(od != null && od.has(forge.deck.DeckSection.Commander) && od.get(forge.deck.DeckSection.Commander).toFlatList().stream().anyMatch(c -> c.getName().equals("Atraxa, Praetors' Voice")),
                "an old pick (Omnath) not in the new list keeps the list's own commander (Atraxa)");
        DeckImport.Result k = DeckImport.parse("dck", "[Commander]\n1 Atraxa, Praetors' Voice\n[Main]\n98 Forest\n1 Sol Ring\n", true);
        forge.deck.Deck kd = k.parsed() != null ? k.parsed() : k.deck();
        LiveTests.check(kd != null && kd.has(forge.deck.DeckSection.Commander) && kd.get(forge.deck.DeckSection.Commander).countAll() == 1 && kd.getMain().countAll() == 99,
                "Forge .dck headings ([Commander], [Main]) pasted as text are sections: " + (kd == null ? null : kd.getMain().countAll()));
    }

    static void xTargetSpells() throws Exception {
        MechanicsQaTests.Recorder you = seat(null, "{'kind':'priority','pick':'Cast Repeal'}", "{'kind':'number','pick':'2'}",
                "{'kind':'target','pick':'Grizzly Bears'}");
        MechanicsQaTests.play("x-target-spells.state", false, null, null, you, MechanicsQaTests.rec(), 60);
        JsonObject first = null;
        synchronized (you.received()) { for (JsonObject m : you.received()) if ("priority".equals(ScriptPolicy.str(m, "kind"))) { first = m; break; } }
        LiveTests.check(first != null && option(first, "Cast Repeal") != null, "Repeal is offered: " + (first == null ? null : first.get("options")));
        if (!saw(you, "Resolved: Repeal")) dump("repeal", you, 10);
        LiveTests.check(saw(you, "Resolved: Repeal"), "Repeal with X = 2 resolves (returns Grizzly Bears)");
    }

    static void manaDoubler() throws Exception {
        MechanicsQaTests.Recorder you = seat(null, "{'kind':'priority','pick':'Cast Craterhoof Behemoth'}");
        MechanicsQaTests.play("mirari-wake-doubler.state", false, null, null, you, MechanicsQaTests.rec(), 60);
        JsonObject first = null;
        synchronized (you.received()) { for (JsonObject m : you.received()) if ("priority".equals(ScriptPolicy.str(m, "kind"))) { first = m; break; } }
        JsonObject hoof = first == null ? null : option(first, "Cast Craterhoof Behemoth");
        LiveTests.check(hoof != null, "the player is asked in main phase 1 (the turn was not ended), with Craterhoof offered: " + (first == null ? null : first.get("options")));
        if (!saw(you, "Resolved: Craterhoof Behemoth")) dump("hoof", you, 10);
        LiveTests.check(saw(you, "Resolved: Craterhoof Behemoth"), "Auto pays it with four Forests and Mirari's Wake");
    }

    /** The first priority question of "You" in this step whose stop reason contains `why`, or null. */
    static JsonObject stopIn(ScriptPolicy p, String phase, String why) {
        synchronized (p.received()) {
            for (JsonObject m : p.received())
                if ("priority".equals(ScriptPolicy.str(m, "kind")) && m.has("state") && phase.equals(ScriptPolicy.str(m.getAsJsonObject("state"), "phase"))
                        && ScriptPolicy.str(m, "stop").contains(why)) return m;
        }
        return null;
    }

    static void blocksWindow() throws Exception {
        MechanicsQaTests.Recorder you = seat(null, "{'kind':'priority','pick':'Cast Fog','if':{'phase':'COMBAT_DECLARE_BLOCKERS'}}");
        MechanicsQaTests.Recorder opp = MechanicsQaTests.rec("{'kind':'attack','pick':['Hill Giant']}");
        JsonObject end = MechanicsQaTests.play("blocks-window-fog.state", false, null, null, you, opp, 60);
        JsonObject d = stopIn(you, "COMBAT_DECLARE_BLOCKERS", "Blocks are set");
        if (d == null) dump("fog", you, 14);
        LiveTests.check(d != null && ScriptPolicy.str(d, "stop").contains("lethal"), "after blocks you are asked, and told it is lethal: " + (d == null ? null : ScriptPolicy.str(d, "stop")));
        LiveTests.check(saw(you, "Resolved: Fog"), "Fog was cast after blocks and resolved");
        MechanicsQaTests.Recorder you2 = seat(null, "{'kind':'attack','pick':['Grizzly Bears']}");
        MechanicsQaTests.Recorder opp2 = MechanicsQaTests.rec("{'kind':'block','pick':['Hill Giant blocks Grizzly Bears']}");
        MechanicsQaTests.play("blocks-window-mine.state", false, null, null, you2, opp2, 60);
        JsonObject d2 = stopIn(you2, "COMBAT_DECLARE_BLOCKERS", "Your attack is blocked");
        if (d2 == null) dump("blocked", you2, 14);
        LiveTests.check(d2 != null && option(d2, "Cast Giant Growth") != null, "your blocked attack gives you a window with Giant Growth");
    }

    static void counterHeld() throws Exception {
        MechanicsQaTests.Recorder you = seat(null, "{'kind':'priority','pick':'Cast Counterspell'}", "{'kind':'target','pick':'Craterhoof'}");
        MechanicsQaTests.Recorder opp = MechanicsQaTests.rec("{'kind':'priority','pick':'Cast Craterhoof Behemoth'}");
        MechanicsQaTests.play("counterspell-held.state", false, null, null, you, opp, 60);
        JsonObject d = stopDuring(you, "Craterhoof Behemoth");
        if (d == null) {
            dump("opponent", opp, 6);
        }
        LiveTests.check(d != null && ScriptPolicy.str(d, "stop").contains("Counterspell can respond"), "you are asked while Craterhoof is on the stack: " + (d == null ? null : ScriptPolicy.str(d, "stop")));
        LiveTests.check(saw(you, "Resolved: Counterspell"), "Counterspell resolved");
    }

    static void autoNotLethal() throws Exception {
        MechanicsQaTests.Recorder you = seat(null, "{'kind':'priority','pick':'Cast Opt'}", "{'kind':'payMana','pick':'Cancel'}");
        MechanicsQaTests.play("city-of-brass-lethal.state", false, null, null, you, MechanicsQaTests.rec(), 60);
        JsonObject pay = null;
        synchronized (you.received()) { for (JsonObject m : you.received()) if ("payMana".equals(ScriptPolicy.str(m, "kind"))) { pay = m; break; } }
        if (pay == null) dump("brass", you, 8);
        LiveTests.check(pay != null && option(pay, "Auto") == null, "no Auto at 1 life with City of Brass: " + (pay == null ? null : pay.get("options")));
        LiveTests.check(pay != null && pay.toString().contains("is lethal"), "and the reason says lethal: " + (pay == null ? null : pay.get("reason")));
        LiveTests.check(!saw(you, "\"life\":0"), "the player is alive");
    }

    static void ninjutsuWindow() throws Exception {
        MechanicsQaTests.Recorder you = seat(null, "{'kind':'attack','pick':['Ornithopter']}",
                "{'kind':'priority','pick':'Ninjutsu','if':{'phase':'COMBAT_DECLARE_BLOCKERS'}}", "{'kind':'choose','pick':['Ornithopter']}",
                "{'kind':'select','pick':['Ornithopter']}");
        MechanicsQaTests.play("ninjutsu-yuriko.state", true, null, null, you, MechanicsQaTests.rec(), 60);
        JsonObject d = stopIn(you, "COMBAT_DECLARE_BLOCKERS", "Unblocked attacker");
        if (d == null) dump("ninja", you, 12);
        LiveTests.check(d != null && d.get("options").toString().contains("Ninjutsu"), "after blocks you are asked, with Yuriko's ninjutsu: " + (d == null ? null : d.get("options")));
        LiveTests.check(saw(you, "Yuriko, the Tiger's Shadow") && (saw(you, "Resolved: Yuriko") || saw(you, "Ninjutsu")), "commander ninjutsu was used");
    }

    static void miracleCost() throws Exception {
        MechanicsQaTests.Recorder you = seat(null, "{'kind':'priority','pick':'Cast Think Twice'}");
        MechanicsQaTests.play("miracle-terminus.state", false, null, null, you, MechanicsQaTests.rec(), 60);
        JsonObject offer = null;
        synchronized (you.received()) {
            for (JsonObject m : you.received()) if (m.has("offer") && m.getAsJsonObject("offer").toString().contains("Terminus")) { offer = m.getAsJsonObject("offer"); break; }
        }
        if (offer == null) dump("miracle", you, 10);
        LiveTests.check(offer != null && "{W}".equals(ScriptPolicy.str(offer, "cost")), "the miracle offer costs {W}: " + offer);
    }

    static JsonObject decisionWith(ScriptPolicy p, String text) {
        synchronized (p.received()) {
            for (JsonObject m : p.received()) if ("decision".equals(ScriptPolicy.str(m, "type")) && m.toString().contains(text)) return m;
        }
        return null;
    }

    static void zonesCommander() throws Exception {
        // persist: Glen Elendra Archmage (commander) is murdered
        MechanicsQaTests.Recorder you = seat(null, "{'concede':true,'if':{'turn':2}}");
        MechanicsQaTests.play("zones-persist.state", true, null, null, you,
                MechanicsQaTests.rec("{'kind':'priority','pick':'Cast Murder'}", "{'kind':'target','pick':'Glen Elendra'}", "{'concede':true,'if':{'turn':2}}"), 60);
        JsonObject d = decisionWith(you, "into the command zone");
        LiveTests.check(d != null && d.has("important") && d.get("important").getAsBoolean() && ScriptPolicy.str(d, "ifNot").contains("persist"),
                "persist commander: asked as important, 'No' keeps persist: " + (d == null ? null : ScriptPolicy.str(d, "ifNot")));
        // escape: Kroxa is sacrificed on entering (not escaped)
        MechanicsQaTests.Recorder you2 = seat(null, "{'kind':'priority','pick':'Cast Kroxa'}", "{'concede':true,'if':{'turn':2}}");
        MechanicsQaTests.play("zones-kroxa.state", true, null, null, you2, MechanicsQaTests.rec("{'concede':true,'if':{'turn':2}}"), 60);
        JsonObject d2 = decisionWith(you2, "into the command zone");
        LiveTests.check(d2 != null && d2.has("important") && ScriptPolicy.str(d2, "ifNot").contains("escape"), "Kroxa: asked, 'No' keeps escape: " + (d2 == null ? null : ScriptPolicy.str(d2, "ifNot")));
        // the commander tax is in the cast option's cost after one cast from the command zone ({B}{R} -> {2}{B}{R})
        boolean taxed = false;
        synchronized (you2.received()) {
            for (JsonObject m : you2.received()) if ("priority".equals(ScriptPolicy.str(m, "kind")))
                for (var e : m.getAsJsonArray("options")) { JsonObject o = e.getAsJsonObject(); if (ScriptPolicy.str(o, "label").startsWith("Cast Kroxa") && "{2}{B}{R}".equals(ScriptPolicy.str(o, "cost"))) taxed = true; }
        }
        if (d2 != null && saw(you2, "command zone")) LiveTests.check(taxed || !saw(you2, "Cast Kroxa, Titan of Death's Hunger"), "the recast shows the tax: {2}{B}{R}");
        // two partners bounced together
        MechanicsQaTests.Recorder you3 = seat(null, "{'kind':'priority','pick':'Cast Evacuation'}", "{'concede':true,'if':{'turn':2}}");
        MechanicsQaTests.play("zones-evac.state", true, null, null, you3, MechanicsQaTests.rec("{'concede':true,'if':{'turn':2}}"), 60);
        // 0.3.3 (D213): each question names the commander it is about (it used to say "One of your commanders" twice)
        for (String name : new String[] {"Thrasios", "Tymna"}) {
            JsonObject d3 = decisionWith(you3, "Your commander " + name);
            if (d3 == null) dump("evac " + name, you3, 8);
            LiveTests.check(d3 != null && d3.has("important"), "two partners bounced: " + name + " has its own question, and it is important: "
                    + (d3 == null ? null : ScriptPolicy.str(d3, "prompt")));
        }
    }

    static void zonesOffers() throws Exception {
        // Sen Triplets: an opponent's hand card offered with playFrom
        MechanicsQaTests.Recorder you = seat(null, "{'concede':true,'if':{'turn':4}}");
        MechanicsQaTests.play("zones-sen.state", false, null, null, you, MechanicsQaTests.rec("{'concede':true,'if':{'turn':4}}"), 60);
        boolean senOffer = false;
        synchronized (you.received()) {
            for (JsonObject m : you.received()) {
                if (!"priority".equals(ScriptPolicy.str(m, "kind")) || !m.has("options")) continue;
                for (var e : m.getAsJsonArray("options")) {
                    JsonObject o = e.getAsJsonObject();
                    if (ScriptPolicy.str(o, "label").contains("(Opponent") && o.has("playFrom") && "Hand".equals(ScriptPolicy.str(o.getAsJsonObject("playFrom"), "zone"))) senOffer = true;
                }
            }
        }
        LiveTests.check(senOffer, "Sen Triplets: an opponent's hand card is offered with playFrom (zone Hand)");
        // Warp: castable from exile later, "lasting"
        MechanicsQaTests.Recorder you2 = seat(null, "{'kind':'priority','pick':'Starfield Warp'}", "{'concede':true,'if':{'turn':4}}");
        MechanicsQaTests.play("zones-warp2.state", false, null, null, you2, MechanicsQaTests.rec("{'concede':true,'if':{'turn':4}}"), 60);
        boolean warpThisTurn = saw(you2, "Starfield Shepherd") && you2.received().toString().matches("(?s).*Starfield Shepherd[^}]*\"untilKind\":\"turn\".*");
        LiveTests.check(!warpThisTurn, "a warped card is not called 'this turn'");
        // Reckless Impulse: no "Last chance" at the end of the turn it was cast
        MechanicsQaTests.Recorder you3 = seat(null, "{'kind':'priority','pick':'Cast Reckless Impulse'}", "{'concede':true,'if':{'turn':6}}");
        MechanicsQaTests.play("zones-reckless.state", false, null, null, you3, MechanicsQaTests.rec("{'concede':true,'if':{'turn':6}}"), 60);
        boolean early = false;
        synchronized (you3.received()) {
            for (JsonObject m : you3.received())
                if ("priority".equals(ScriptPolicy.str(m, "kind")) && m.has("state") && m.getAsJsonObject("state").get("turn").getAsInt() == 1
                        && ScriptPolicy.str(m, "stop").startsWith("Last chance")) early = true;
        }
        LiveTests.check(!early, "no 'Last chance' on the turn Reckless Impulse was cast (the cards last until the end of the next turn)");
        // Telepathy + Oracle of Mul Daya
        MechanicsQaTests.Recorder you4 = seat(null, "{'kind':'priority','pick':'Cast Sol Ring'}", "{'concede':true,'if':{'turn':2}}");
        MechanicsQaTests.play("zones-telepathy.state", false, null, null, you4, MechanicsQaTests.rec("{'concede':true,'if':{'turn':2}}"), 60);
        boolean hand = false, top = false;
        synchronized (you4.received()) {
            for (JsonObject m : you4.received()) {
                JsonObject opp = LiveTests.playerIn(m, "Opponent"), me = LiveTests.playerIn(m, "You");
                if (opp != null && opp.has("hand") && opp.get("hand").toString().contains("Murder")) hand = true;
                if (me != null && me.has("nextDraw") && me.get("nextDraw").toString().contains("Colossal Dreadmaw")) top = true;
            }
        }
        LiveTests.check(hand, "Telepathy: the opponent's hand is shown (Murder)");
        LiveTests.check(top, "Oracle of Mul Daya: your revealed top card is shown as the next draw");
    }

    static void replacementCounters() {
        String scales = "If one or more +1/+1 counters would be put on a creature you control, that many plus one +1/+1 counters are put on it instead.";
        String season = "If an effect would put one or more counters on a permanent you control, it puts twice that many of those counters on that permanent instead.";
        com.google.gson.JsonArray a = HeadlessGui.autoOrder(2, new int[] { 10, 20 }, new String[] { season, scales }, new String[] { season, scales });
        LiveTests.check(a.get(0).getAsInt() == 1, "Hardened Scales applies first (1+1 = 2, doubled = 4): " + a);
        com.google.gson.JsonArray b = HeadlessGui.autoOrder(2, new int[] { 20, 10 }, new String[] { scales, season }, new String[] { scales, season });
        LiveTests.check(b.get(0).getAsInt() == 0, "whatever the listed order: " + b);
    }

    static void strionicOwnTrigger() throws Exception {
        MechanicsQaTests.Recorder you = seat(null, "{'kind':'priority','pick':'Cast Grizzly Bears'}", "{'kind':'priority','pick':'Strionic Resonator'}");
        MechanicsQaTests.play("strionic-own-trigger.state", false, null, null, you, MechanicsQaTests.rec(), 60);
        JsonObject d = stopDuring(you, "Soul Warden");
        if (d == null) dump("strionic", you, 10);
        LiveTests.check(d != null && ScriptPolicy.str(d, "stop").contains("Strionic Resonator can respond"), "asked with your own trigger on top: " + (d == null ? null : ScriptPolicy.str(d, "stop")));
    }

    static void spreeModeCost() throws Exception {
        MechanicsQaTests.Recorder you = seat(null, "{'kind':'priority','pick':'Cast Caught in the Crossfire'}");
        MechanicsQaTests.play("spree-modes.state", false, null, null, you, MechanicsQaTests.rec(), 60);
        JsonObject d = null;
        synchronized (you.received()) {
            for (JsonObject m : you.received())
                if ("decision".equals(ScriptPolicy.str(m, "type")) && !"priority".equals(ScriptPolicy.str(m, "kind")) && m.has("options")
                        && m.get("options").toString().contains("outlaw")) { d = m; break; }
        }
        if (d == null) dump("spree", you, 8);
        LiveTests.check(d != null && d.get("options").toString().contains("(+{1})"), "Spree modes show +{1}: " + (d == null ? null : d.get("options")));
    }

    static void multiBlock() throws Exception {
        MechanicsQaTests.Recorder you = seat(null, "{'kind':'block','pick':['Palace Guard blocks Grizzly Bears','Palace Guard blocks Hill Giant']}");
        MechanicsQaTests.Recorder opp = MechanicsQaTests.rec("{'kind':'attack','pick':['Grizzly Bears','Hill Giant']}");
        MechanicsQaTests.play("palace-guard-blocks.state", false, null, null, you, opp, 60);
        JsonObject d = null;
        synchronized (you.received()) { for (JsonObject m : you.received()) if ("block".equals(ScriptPolicy.str(m, "kind"))) { d = m; break; } }
        if (d == null) dump("block", you, 10);
        LiveTests.check(d != null && d.get("options").toString().contains("\"blocksMax\":99"), "Palace Guard's options carry blocksMax: " + (d == null ? null : d.get("options")));
        LiveTests.check(saw(you, "Palace Guard") && !saw(you, "Life: Life: You 20 >"), "both attackers were blocked (no combat damage to you)");
    }

    static void moreThreats() throws Exception {
        MechanicsQaTests.Recorder you = seat(null);
        MechanicsQaTests.play("blacksun-zenith.state", false, null, null, you, MechanicsQaTests.rec("{'kind':'priority','pick':'Cast Black Sun'}", "{'kind':'number','number':2}"), 60);
        JsonObject d = stopDuring(you, "Black Sun");
        if (d == null) dump("zenith", you, 8);
        LiveTests.check(d != null && ScriptPolicy.str(d, "stop").contains("affects everyone"), "Black Sun's Zenith is board-wide: " + (d == null ? null : ScriptPolicy.str(d, "stop")));
        MechanicsQaTests.Recorder you2 = seat(null);
        MechanicsQaTests.play("reanimate-graveyard-hate.state", false, null, null, you2, MechanicsQaTests.rec("{'kind':'priority','pick':'Cast Reanimate'}", "{'kind':'target','pick':'Griselbrand'}"), 60);
        JsonObject d2 = stopDuring(you2, "Reanimate");
        if (d2 == null) dump("reanimate", you2, 8);
        LiveTests.check(d2 != null && ScriptPolicy.str(d2, "stop").contains("Tormod's Crypt"), "Reanimate stops you with Tormod's Crypt ready: " + (d2 == null ? null : ScriptPolicy.str(d2, "stop")));
    }

    static void payLeftovers() throws Exception {
        MechanicsQaTests.Recorder a = seat(null);
        MechanicsQaTests.play("pay-dispute-treasure.state", false, null, null, a, MechanicsQaTests.rec(), 30);
        JsonObject d = decisionWith(a, "Cast Deadly Dispute");
        if (d == null) dump("dispute", a, 6);
        JsonObject o = d == null ? null : option(d, "Cast Deadly Dispute");
        LiveTests.check(o != null && o.has("affordable") && !o.get("affordable").getAsBoolean(), "Deadly Dispute with only a Treasure to sacrifice and pay with is not castable: " + o);
        MechanicsQaTests.Recorder b = seat(null, "{'kind':'choose','pick':'BLUE'}", "{'kind':'priority','pick':'Cast Ponder'}", "{'kind':'payMana','pick':'Auto'}");
        MechanicsQaTests.play("pay-utopia-sprawl.state", false, null, null, b, MechanicsQaTests.rec(), 30);
        JsonObject p = decisionWith(b, "Cast Ponder");
        JsonObject po = p == null ? null : option(p, "Cast Ponder");
        if (po == null) dump("sprawl", b, 6);
        LiveTests.check(po != null && !po.has("affordable"), "Ponder is castable with a Forest enchanted by Utopia Sprawl (blue): " + po);
        MechanicsQaTests.Recorder c = seat(null);
        MechanicsQaTests.play("pay-convoke-oppturn.state", false, null, null, c, MechanicsQaTests.rec("{'kind':'priority','pick':'Cast Lightning Bolt'}", "{'kind':'target','pick':'You'}"), 30);
        JsonObject cd = decisionWith(c, "Cast Clever Concealment");
        JsonObject co = cd == null ? null : option(cd, "Cast Clever Concealment");
        if (co == null) dump("convoke", c, 6);
        LiveTests.check(co != null && !co.has("affordable"), "on their turn, convoke (four creatures, no lands) pays Clever Concealment: " + co);
        // payment audit #10: Auto never sacrifices for Phyrexian Altar. Don't repair this back: this test once expected an Auto that said
        // "and sacrifice something without asking which" and waited for your press. That was wrong: which creatures go is your choice, one
        // press gave them up, and it can't be undone. Now there is no Auto, the reason says how to pay, and the Altar can be clicked (rowsPayKept)
        MechanicsQaTests.Recorder al = seat(null, "{'kind':'priority','pick':'Cast Phyrexian Arena'}", "{'kind':'payMana','pick':'Cancel'}");
        MechanicsQaTests.play("pay-altar-preview.state", false, null, null, al, MechanicsQaTests.rec(), 30);
        JsonObject pm = null;
        synchronized (al.received()) { for (JsonObject m : al.received()) if ("payMana".equals(ScriptPolicy.str(m, "kind"))) { pm = m; break; } }
        if (pm == null) dump("altar", al, 6);
        LiveTests.check(pm != null && !hasOpt(pm, "Auto") && !pm.has("autoSacrifices") && ScriptPolicy.str(pm, "reason").equals("Auto won't sacrifice another permanent for mana. To pay, click Phyrexian Altar yourself and choose what goes.") && hasOpt(pm, "Phyrexian Altar"),
                "only Phyrexian Altar could pay: no Auto, paid by hand: " + (pm == null ? null : ScriptPolicy.str(pm, "reason")));
        // new-cards audit #9: restricted mana in the pool that can't pay this spell is marked useless
        MechanicsQaTests.Recorder rp = seat(null, "{'kind':'choose','pick':'Elf'}", "{'kind':'priority','pick':'Spend this m'}", "{'kind':'choose','pick':'Red'}",
                "{'kind':'priority','pick':'Cast Lightning Bolt'}", "{'kind':'target','pick':'Opponent'}", "{'kind':'payMana','pick':'Cancel'}");
        MechanicsQaTests.play("pay-restricted-pool.state", false, null, null, rp, MechanicsQaTests.rec(), 30);
        JsonObject pool = null;
        synchronized (rp.received()) {
            for (JsonObject m : rp.received()) if ("payMana".equals(ScriptPolicy.str(m, "kind")))
                for (var e : m.getAsJsonArray("options")) if (ScriptPolicy.str(e.getAsJsonObject(), "label").contains("from mana pool")) pool = e.getAsJsonObject();
        }
        if (pool == null) dump("restricted", rp, 8);
        LiveTests.check(pool != null && pool.has("useless"), "Secluded Courtyard's {R} for Lightning Bolt is marked useless: " + pool);
    }

    static void unfinishedDeck() throws Exception {
        forge.deck.Deck mm = FormatTests.precon("Mutant Menace");
        StringBuilder full = new StringBuilder("Commander\n1 " + mm.getCommanders().get(0).getName() + "\nDeck\n");
        for (var e : mm.getMain()) full.append(e.getValue()).append(' ').append(e.getKey().getName()).append('\n');
        JsonObject a = TesterServer.check(req(full.toString(), "commander"));
        LiveTests.check(a.get("ok").getAsBoolean() && a.get("legality").isJsonNull(), "a precon's list is a legal Commander deck (no question): " + a.get("legality"));
        JsonObject b = TesterServer.check(req("6 Mountain\n", "constructed"));
        LiveTests.check(b.get("ok").getAsBoolean() && !b.get("legality").isJsonNull(), "a 6-card Constructed deck has a reason: " + b.get("legality"));
        JsonObject c = TesterServer.check(req("Commander\n1 " + mm.getCommanders().get(0).getName() + "\nDeck\n6 Island\n", "commander"));
        LiveTests.check(c.get("ok").getAsBoolean() && !c.get("legality").isJsonNull(), "a 7-card Commander deck has a reason: " + c.get("legality"));
        System.out.println("  reasons: " + b.get("legality") + " | " + c.get("legality"));
        // formats audit #10: a precon played as Constructed keeps its commander (in the main deck), the cached deck untouched
        forge.deck.Deck asConstructed = AppServer.commanderIntoMain(mm);
        String cmdName = mm.getCommanders().get(0).getName();
        LiveTests.check(asConstructed.getMain().countAll() == mm.getMain().countAll() + 1 && asConstructed.getMain().toFlatList().stream().anyMatch(pc -> pc.getName().equals(cmdName))
                && !asConstructed.has(forge.deck.DeckSection.Commander) || asConstructed.get(forge.deck.DeckSection.Commander).isEmpty(),
                "as Constructed the commander is in the main deck: " + asConstructed.getMain().countAll());
        LiveTests.check(mm.getCommanders().size() == 1, "and the precon itself still has its commander");
    }

    private static JsonObject req(String text, String format) {
        JsonObject r = new JsonObject();
        r.addProperty("text", text);
        r.addProperty("format", format);
        return r;
    }

    static void altarOutlet() throws Exception {
        MechanicsQaTests.Recorder you = seat(null);
        MechanicsQaTests.play("altar-wrath.state", false, null, null, you, MechanicsQaTests.rec("{'kind':'priority','pick':'Cast Wrath of God'}"), 60);
        JsonObject d = stopDuring(you, "Wrath of God");
        if (d == null) dump("altar-wrath", you, 8);
        LiveTests.check(d != null, "Altar + Blood Artist: asked while Wrath of God is on the stack");
        JsonObject auto = new JsonObject();
        auto.addProperty("autoEndTurn", true);
        MechanicsQaTests.Recorder g = seat(auto);
        MechanicsQaTests.play("altar-gravecrawler.state", false, null, null, g, MechanicsQaTests.rec(), 40);
        LiveTests.check(myMain(g) != null, "Gravecrawler + Altar + Blood Artist: the main phase is asked");
        MechanicsQaTests.Recorder n = seat(auto);
        MechanicsQaTests.play("altar-nothing.state", false, null, null, n, MechanicsQaTests.rec(), 40);
        JsonObject m = myMain(n);
        LiveTests.check(m == null, "an Altar with nothing to gain doesn't stop the turn: " + (m == null ? null : ScriptPolicy.str(m, "stop")));
    }

    /** The first priority question in your own main phase on turn 1. */
    private static JsonObject myMain(ScriptPolicy p) {
        synchronized (p.received()) {
            for (JsonObject m : p.received()) {
                if (!"priority".equals(ScriptPolicy.str(m, "kind")) || !m.has("state")) continue;
                JsonObject st = m.getAsJsonObject("state");
                if (st.has("turn") && st.get("turn").getAsInt() == 1 && ScriptPolicy.str(st, "phase").startsWith("MAIN")) return m;
            }
        }
        return null;
    }

    static void newCardCosts() throws Exception {
        // Firebending: Zuko attacks, Bolt in hand, no lands
        MechanicsQaTests.Recorder f = seat(null, "{'kind':'attack','pick':['Zuko, Exiled Prince']}");
        MechanicsQaTests.play("nc-firebend.state", false, null, null, f, MechanicsQaTests.rec(), 40);
        int floating = 0; JsonObject fbStop = null;
        synchronized (f.received()) {
            for (JsonObject m : f.received()) if ("priority".equals(ScriptPolicy.str(m, "kind")) && ScriptPolicy.str(m, "stop").contains("mana floating")) { floating++; if (fbStop == null) fbStop = m; }
        }
        if (fbStop == null) dump("firebend", f, 10);
        LiveTests.check(fbStop != null && option(fbStop, "Cast Lightning Bolt") != null, "Firebending mana: asked in combat, Lightning Bolt offered");
        LiveTests.check(floating == 1, "asked once for the same mana, not in every combat step: " + floating);
        // Harmonize: the Wurm's power pays the {4}
        JsonObject auto = new JsonObject();
        auto.addProperty("autoEndTurn", true);
        MechanicsQaTests.Recorder h = seat(auto);
        MechanicsQaTests.play("nc-harmonize.state", false, null, null, h, MechanicsQaTests.rec(), 40);
        JsonObject hm = myMain(h);
        if (hm == null) dump("harmonize", h, 8);
        JsonObject ho = hm == null ? null : option(hm, "Cast Winternight Stories");
        LiveTests.check(ho != null && !ho.has("affordable"), "Harmonize: main phase asked, Winternight Stories castable: " + ho);
        // Harmonize, picking the Wurm and declining: one question each time, never a second "Tap creature?"
        for (String pick : new String[] { "Tap Craw Wurm", "Don" }) {
            MechanicsQaTests.Recorder hc = seat(null, "{'kind':'priority','pick':'Cast Winternight Stories'}", "{'kind':'choose','pick':'" + pick + "'}",
                    "{'kind':'payMana','pick':'Auto'}");
            MechanicsQaTests.play("nc-harmonize-choice.state", false, null, null, hc, MechanicsQaTests.rec(), 30);
            boolean second = false, cast = false;
            synchronized (hc.received()) {
                for (JsonObject m : hc.received()) {
                    if (ScriptPolicy.str(m, "prompt").contains("Tap creature?")) second = true;
                    if (m.has("state")) for (var pl : m.getAsJsonObject("state").getAsJsonArray("players")) {
                        JsonObject po = pl.getAsJsonObject();
                        if ("You".equals(ScriptPolicy.str(po, "name")) && po.has("exile") && po.get("exile").toString().contains("Winternight Stories")) cast = true;
                    }
                }
            }
            if (second || !cast) dump("harmonize-" + pick, hc, 8);
            LiveTests.check(!second, pick + ": no second 'Tap creature?' question");
            LiveTests.check(cast, pick + ": Winternight Stories was cast (harmonize exiles it)");
        }
        // Waterbend: three creatures and an Island pay {4}
        MechanicsQaTests.Recorder w = seat(null);
        MechanicsQaTests.play("nc-waterbend.state", false, null, null, w, MechanicsQaTests.rec(), 30);
        JsonObject wd = decisionWith(w, "Waterbender Ascension");
        JsonObject wo = wd == null ? null : option(wd, "Activate Waterbender Ascension");
        if (wo == null && wd != null) { com.google.gson.JsonArray os = wd.getAsJsonArray("options"); for (var e : os) if (e.toString().contains("Waterbender Ascension") && !e.toString().contains("Tap for mana")) wo = e.getAsJsonObject(); }
        if (wo == null) dump("waterbend", w, 6);
        LiveTests.check(wo != null && !wo.has("affordable"), "Waterbend: the Ascension's ability is affordable: " + wo);
        // Behold a Dragon with no Dragon: not offered, the spell is cast
        MechanicsQaTests.Recorder b = seat(null, "{'kind':'priority','pick':'Cast Piercing Exhale'}", "{'kind':'target','pick':'Grizzly Bears'}", "{'kind':'target','pick':'Hill Giant'}");
        MechanicsQaTests.play("nc-behold.state", false, null, null, b, MechanicsQaTests.rec(), 30);
        JsonObject beh = decisionWith(b, "Behold");
        if (beh != null) dump("behold", b, 6);
        LiveTests.check(beh == null, "no 'behold a Dragon' choice without a Dragon");
        boolean onStack = false;
        synchronized (b.received()) {
            for (JsonObject m : b.received())
                if (m.has("state")) {
                    JsonObject st = m.getAsJsonObject("state");
                    if (st.has("stack") && st.get("stack").toString().contains("Piercing Exhale")) onStack = true;
                    if (st.has("players")) for (var pl : st.getAsJsonArray("players")) {
                        JsonObject po = pl.getAsJsonObject();
                        if ("You".equals(ScriptPolicy.str(po, "name")) && po.has("graveyard") && po.get("graveyard").toString().contains("Piercing Exhale")) onStack = true;
                    }
                }
        }
        if (!onStack) dump("behold-cast", b, 8);
        LiveTests.check(onStack, "Piercing Exhale was cast (on the stack or in the graveyard)");
        // Casualty: not asked without a creature that big, still asked with one
        for (String[] c : new String[][] { { "nc-casualty.state", "no" }, { "nc-casualty-bears.state", "yes" } }) {
            MechanicsQaTests.Recorder r = seat(null, "{'kind':'priority','pick':'Cast Cut Your Losses'}", "{'kind':'target','pick':'Opponent'}");
            MechanicsQaTests.play(c[0], false, null, null, r, MechanicsQaTests.rec(), 30);
            boolean asked = false;
            synchronized (r.received()) { for (JsonObject m : r.received()) if (ScriptPolicy.str(m, "prompt").contains("Pay for Casualty")) asked = true; }
            if (asked != c[1].equals("yes")) dump(c[0], r, 6);
            LiveTests.check(asked == c[1].equals("yes"), c[0] + ": 'Pay for Casualty?' asked = " + asked);
        }
    }

    static void unsureSources() throws Exception {
        JsonObject auto = new JsonObject();
        auto.addProperty("autoEndTurn", true);
        List<String> skipped = new ArrayList<>();
        for (String b : new String[] { "pay-nykthos.state", "pay-urza.state", "pay-relic.state", "pay-gsz.state" }) {
            MechanicsQaTests.Recorder r = seat(auto);
            MechanicsQaTests.play(b, false, null, null, r, MechanicsQaTests.rec(), 40);
            if (myMain(r) == null) { skipped.add(b); dump(b, r, 4); }
        }
        LiveTests.check(skipped.isEmpty(), "the main phase is asked on every board: skipped on " + skipped);
    }

    static void undoCancel() throws Exception {
        JsonObject auto = new JsonObject();
        auto.addProperty("autoEndTurn", true);
        // #1: Island played by mistake while Forest was in hand
        MechanicsQaTests.Recorder a = seat(auto, "{'kind':'priority','pick':'Play Island'}");
        MechanicsQaTests.play("undo-misclick-land.state", false, null, null, a, MechanicsQaTests.rec(), 30);
        JsonObject asked = stopIn(a, "MAIN1", "You played Island");
        if (asked == null) dump("misclick", a, 6);
        LiveTests.check(asked != null && asked.has("undo") && asked.getAsJsonObject("undo").get("can").getAsBoolean(),
                "after a misclicked land the turn waits and Z can take it back: " + (asked == null ? null : asked.get("undo")));
        MechanicsQaTests.Recorder one = seat(auto, "{'kind':'priority','pick':'Play Forest'}");
        MechanicsQaTests.play("undo-one-land.state", false, null, null, one, MechanicsQaTests.rec(), 30);
        LiveTests.check(stopIn(one, "MAIN1", "You played") == null, "with no other land in hand, no extra question");
        // the last land played, the turn passes by itself, and the next turn's draw is a land with another name: "You played Forest.
        // Pass, or press Z to take it back" stopped the draw step then, two turns late, and Z was refused
        MechanicsQaTests.Recorder next = seat(auto, "{'kind':'priority','pick':'Play Forest'}");
        MechanicsQaTests.play("undo-land-next-turn.state", false, null, null, next, MechanicsQaTests.rec("{'concede':true,'if':{'turn':4}}"), 30);
        boolean drew = false;
        List<String> late = new ArrayList<>();
        synchronized (next.received()) {
            for (JsonObject m : next.received()) {
                if (!"priority".equals(ScriptPolicy.str(m, "kind")) || !m.has("state")) continue;
                if (m.getAsJsonObject("state").get("turn").getAsInt() == 3 && m.get("options").toString().contains("Play Island")) drew = true;
                if (ScriptPolicy.str(m, "stop").contains("You played")) late.add(ScriptPolicy.str(m.getAsJsonObject("state"), "phase") + ": " + ScriptPolicy.str(m, "stop") + " " + m.get("undo"));
            }
        }
        if (!drew) dump("land next turn", next, 8);
        LiveTests.check(drew, "the next turn's draw was an Island, and it is offered");
        LiveTests.check(late.isEmpty(), "no word about last turn's land: " + late);
        // #2: {G} from a pain land for the Bears (1 life), then Cancel: Z can take it back. (A Treasure's "any colour" choice is
        // Forge's own reveal barrier, the known any-colour limit, so it isn't used here.)
        MechanicsQaTests.Recorder t = seat(null, "{'kind':'priority','pick':'Cast Kalonian Tusker'}", "{'kind':'payMana','pick':'Karplusan Forest'}",
                "{'kind':'chooseAbility','pick':'Karplusan Forest: {T}: Add {R} or {G}'}", "{'kind':'payMana','pick':'Cancel'}");
        // an AI opponent: a scripted second seat counts as another human, and Forge's colour announcement to a human ("R or G")
        // is a reveal barrier there (undo audit #5, an engine patch for the online release)
        MechanicsQaTests.play("undo-cancel-painland.state", false, null, null, t, null, 30);
        JsonObject after = null;
        synchronized (t.received()) {
            boolean cancelled = false;
            for (JsonObject m : t.received()) {
                if ("payMana".equals(ScriptPolicy.str(m, "kind"))) cancelled = true;
                else if (cancelled && "priority".equals(ScriptPolicy.str(m, "kind"))) { after = m; break; }
            }
        }
        if (after == null || !after.has("undo") || !after.getAsJsonObject("undo").get("can").getAsBoolean()) dump("painland", t, 8);
        // 0.3.3 (E-8): Cancel itself takes it back now: no life lost, nothing floating, nothing left for Z
        JsonObject me = after == null ? null : BoardsQaTests.player(after.getAsJsonObject("state"), "You");
        LiveTests.check(me != null && me.get("life").getAsInt() == 20 && LiveTests.manaPool(after.getAsJsonObject("state"), "You").isEmpty(),
                "cancelling a cast that cost life (pain land) gives the life back: " + (me == null ? null : me.get("life")));
        // #3: your Bears on the stack (held), Bolt started and cancelled: asked again
        boolean[] first = { true };
        MechanicsQaTests.Recorder h = new MechanicsQaTests.Recorder(List.of(
                com.google.gson.JsonParser.parseString("{\"kind\":\"priority\",\"pick\":\"Cast Lightning Bolt\"}").getAsJsonObject(),
                com.google.gson.JsonParser.parseString("{\"kind\":\"target\",\"pick\":\"Cancel\"}").getAsJsonObject())) {
            @Override
            public synchronized JsonObject onMessage(JsonObject msg) {
                JsonObject r = super.onMessage(msg);
                if (r != null && "decision".equals(ScriptPolicy.str(msg, "type"))) {
                    JsonObject stops = new JsonObject();
                    stops.addProperty("enabled", true);
                    stops.addProperty("oppPace", "off");
                    stops.addProperty("autoEndTurn", false);
                    if (first[0]) { stops.addProperty("hold", true); first[0] = false; }   // Hold once, like the button
                    r.add("smartStops", stops);
                }
                return r;
            }
        };
        MechanicsQaTests.play("undo-cancel-hold.state", false, null, null, h, MechanicsQaTests.rec(), 30);
        JsonObject again = null;
        synchronized (h.received()) {
            for (JsonObject m : h.received()) if (ScriptPolicy.str(m, "stop").startsWith("Cancelled")) { again = m; break; }
        }
        if (again == null) dump("hold-cancel", h, 8);
        LiveTests.check(again != null && again.has("state") && again.getAsJsonObject("state").get("stack").toString().contains("Grizzly Bears"),
                "cancelling a response keeps your priority (the Bears still on the stack)");
    }

    static void sagaLastChance() throws Exception {
        MechanicsQaTests.Recorder r = seat(null);
        MechanicsQaTests.play("saga-last-chance.state", false, null, null, r, MechanicsQaTests.rec("{'concede':true,'if':{'turn':6}}"), 60);
        JsonObject d = null;
        synchronized (r.received()) {
            for (JsonObject m : r.received()) if (ScriptPolicy.str(m, "stop").startsWith("Last chance to use Urza's Saga")) { d = m; break; }
        }
        if (d == null) dump("saga", r, 12);
        boolean construct = false;
        if (d != null) for (var e : d.getAsJsonArray("options")) {
            String l = ScriptPolicy.str(e.getAsJsonObject(), "label");
            if (l.contains("Urza's Saga") && !l.startsWith("Tap for mana") && !e.getAsJsonObject().has("affordable")) construct = true;
        }
        LiveTests.check(d != null && construct, "chapter III on the stack: asked, with the Saga's Construct ability affordable");
    }

    static void comboRepeat() throws Exception {
        List<String> intents = new ArrayList<>();
        for (int r = 0; r < 3; r++) {
            intents.add("{'kind':'priority','pick':'Kiki-Jiki'}");
            intents.add("{'kind':'target','pick':'Zealous Conscripts'}");
            intents.add("{'kind':'target','pick':'Kiki-Jiki'}");
        }
        JsonObject[] offer = { null };
        List<JsonObject> list = new ArrayList<>();
        for (String i : intents) list.add(com.google.gson.JsonParser.parseString(i.replace('\'', '"')).getAsJsonObject());
        MechanicsQaTests.Recorder you = new MechanicsQaTests.Recorder(list) {
            @Override
            public synchronized JsonObject onMessage(JsonObject msg) {
                if (offer[0] == null && "decision".equals(ScriptPolicy.str(msg, "type")) && msg.has("cycleOffer")) {
                    offer[0] = msg;
                    received().add(msg);
                    JsonObject r = new JsonObject();
                    r.addProperty("seq", msg.get("seq").getAsInt());
                    r.add("choose", msg.getAsJsonObject("cycleOffer").get("answer"));
                    JsonObject c = new JsonObject();
                    c.addProperty("n", 5);
                    r.add("cycle", c);
                    JsonObject st = new JsonObject();
                    st.addProperty("enabled", true);
                    st.addProperty("autoEndTurn", false);
                    r.add("smartStops", st);
                    return r;
                }
                JsonObject r = super.onMessage(msg);
                if (r != null && !r.has("concede") && "decision".equals(ScriptPolicy.str(msg, "type"))) {
                    JsonObject st = new JsonObject();
                    st.addProperty("enabled", true);
                    st.addProperty("autoEndTurn", false);
                    r.add("smartStops", st);
                }
                return r;
            }
        };
        JsonObject end = MechanicsQaTests.play("combo-kiki.state", false, null, null, you, null, 60);
        if (offer[0] == null) dump("kiki", you, 14);
        LiveTests.check(offer[0] != null && offer[0].getAsJsonObject("cycleOffer").get("steps").getAsInt() == 3,
                "after three rounds by hand the 4th round's first question offers a repeat of 3 steps: " + (offer[0] == null ? null : offer[0].get("cycleOffer")));
        JsonObject stopped = null;
        int tokens = 0;
        synchronized (you.received()) {
            for (JsonObject m : you.received()) {
                if ("loop".equals(ScriptPolicy.str(m, "type")) && m.has("running") && !m.get("running").getAsBoolean()) stopped = m;
                if (m.has("state")) {
                    for (var pl : m.getAsJsonObject("state").getAsJsonArray("players")) {
                        JsonObject po = pl.getAsJsonObject();
                        if (!"You".equals(ScriptPolicy.str(po, "name"))) continue;
                        int t = 0;
                        for (var c : po.getAsJsonArray("battlefield")) if (c.toString().contains("Zealous Conscripts") && c.toString().contains("\"token\":true")) t++;
                        tokens = Math.max(tokens, t);
                    }
                }
            }
        }
        LiveTests.check(stopped != null && stopped.get("done").getAsInt() == 5 && ScriptPolicy.str(stopped, "reason").startsWith("Repeated 5"),
                "the repeat ran 5 rounds and stopped by itself: " + stopped);
        LiveTests.check(tokens >= 8, "3 rounds by hand + 5 repeated = 8 Conscripts tokens: " + tokens);
        // casting the same spell again and again is no combo: no offer
        String[] bolts = new String[6];
        for (int i = 0; i < 6; i += 2) { bolts[i] = "{'kind':'priority','pick':'Cast Lightning Bolt'}"; bolts[i + 1] = "{'kind':'target','pick':'Opponent'}"; }
        MechanicsQaTests.Recorder b = seat(null, bolts);
        MechanicsQaTests.play("combo-three-bolts.state", false, null, null, b, null, 30);
        boolean offered = false;
        int oppLife = 20;
        synchronized (b.received()) {
            for (JsonObject m : b.received()) {
                if (m.has("cycleOffer")) offered = true;
                if (m.has("state")) for (var pl : m.getAsJsonObject("state").getAsJsonArray("players"))
                    if ("Opponent".equals(ScriptPolicy.str(pl.getAsJsonObject(), "name"))) oppLife = Math.min(oppLife, pl.getAsJsonObject().get("life").getAsInt());
            }
        }
        LiveTests.check(oppLife <= 11, "the three Bolts were cast: opponent at " + oppLife);
        LiveTests.check(!offered, "three Lightning Bolts in a row: no combo repeat offered");
    }

    static void comboOpponents() throws Exception {
        List<String> sc = new ArrayList<>(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true",
                "p0life=20", "p0hand=", "p0battlefield=Walking Ballista|Counters:P1P1=20;Plains",
                "p0library=Plains;Plains;Plains;Plains;Plains;Plains;Plains;Plains;Plains;Plains"));
        for (int i = 1; i <= 3; i++) {
            sc.add("p" + i + "life=20"); sc.add("p" + i + "hand="); sc.add("p" + i + "battlefield=Plains");
            sc.add("p" + i + "library=Plains;Plains;Plains;Plains;Plains;Plains;Plains;Plains;Plains;Plains");
        }
        // review #2, #3: the life guards (pure helpers): "Pay 2 life" read from the shown label; a round that loses 3 then gains 2
        // costs 3, not its net 1
        LiveTests.check("2".equals(CycleRepeat.lifePayment(List.of("Pay 2 life"))), "the pay-life guard reads the shown label");
        LiveTests.check(CycleRepeat.lifePayment(List.of(CycleRepeat.norm("Pay 2 life"))) == null, "(a blanked label has no number: why the raw label is kept)");
        LiveTests.check(CycleRepeat.lifeCostOf(new int[] { 20, 17, 19, 19, 16, 18, 18, 15, 17 }, 3) == 3, "a -3 +2 round costs 3 at its lowest: "
                + CycleRepeat.lifeCostOf(new int[] { 20, 17, 19, 19, 16, 18, 18, 15, 17 }, 3));
        LiveTests.check(CycleRepeat.lifeCostOf(new int[] { 20, 20, 20, 20, 20, 20 }, 2) == 0, "no life lost: 0");
        // review of 1a93dda: a carried life cost (0, from a combo that cost nothing) doesn't hide a different combo played by
        // hand after it: three rounds of 2 steps that lose 2 each cost 2
        String[][] other = new String[6][];
        int[] lives = new int[6];
        for (int i = 0; i < 6; i++) { other[i] = new String[] { "x" + (i % 2), "y" + (i % 2), i % 2 == 0 ? "act" : "" }; lives[i] = 20 - 2 * (i / 2) - (i % 2 == 1 ? 2 : 0); }
        int cost = CycleRepeat.lifeCostAfter(0, 9, 3, other, lives);
        LiveTests.check(cost == 2, "after the rebuilt rounds of a free combo, a combo that loses 2 a round costs 2: " + cost);
        LiveTests.check(CycleRepeat.lifeCostAfter(0, 9, 3, new String[0][], new int[0]) == 0, "the rebuilt rounds alone keep their carried cost (0)");
        // review #5: typed numbers compared exactly
        JsonObject n5 = new JsonObject(), n6 = new JsonObject();
        n5.addProperty("number", 5); n6.addProperty("number", 6);
        LiveTests.check(!CycleRepeat.answerSig(List.of(), n5).equals(CycleRepeat.answerSig(List.of(), n6)), "typed 5 and 6 are different answers");
        // review #1: players by exact name
        JsonObject o1 = new JsonObject(), o2 = new JsonObject();
        o1.addProperty("player", "Opponent 1"); o1.addProperty("label", "Opponent 1");
        o2.addProperty("player", "Opponent 2"); o2.addProperty("label", "Opponent 2");
        LiveTests.check(!CycleRepeat.optSig(o1).equals(CycleRepeat.optSig(o2)), "Opponent 1 and Opponent 2 are different answers");
        for (boolean rotate : new boolean[] { true, false }) {
            int[] shots = { 0 };
            boolean[] offered = { false };
            BoardsQaTests.Bot[] me = new BoardsQaTests.Bot[1];
            me[0] = new BoardsQaTests.Bot(d -> {
                if (BoardsQaTests.is(d, "priority") && d.getAsJsonObject("state").get("turn").getAsInt() > 1) return BoardsQaTests.concede();
                if (d.has("cycleOffer")) {
                    boolean first = !offered[0];
                    offered[0] = true;
                    if (rotate || !first) return BoardsQaTests.is(d, "priority") ? BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Pass") >= 0 ? BoardsQaTests.opt(d, "Pass") : 0) : null;   // the offer again after "Repeated 3 times": pass
                    JsonObject r = new JsonObject();
                    r.add("choose", d.getAsJsonObject("cycleOffer").get("answer"));
                    JsonObject c = new JsonObject();
                    c.addProperty("n", 3);
                    r.add("cycle", c);
                    shots[0]++;
                    return r;
                }
                int limit = rotate ? 9 : 4;
                if (BoardsQaTests.is(d, "priority") && BoardsQaTests.stackEmpty(d) && shots[0] < limit) {
                    int o = BoardsQaTests.opt(d, "1 damage");
                    if (o >= 0) { shots[0]++; return BoardsQaTests.pick(d, o); }
                }
                if (BoardsQaTests.is(d, "target")) {
                    // no repeating pattern (1, 2, 3 three times over WOULD be one: a 3-ping cycle); with "Opponent #" for all
                    // three names (the bug) it looked like the same answer every time
                    int[] order = { 1, 2, 3, 3, 1, 2, 2, 3, 1 };
                    String who = rotate ? "Opponent " + order[Math.min(8, shots[0] - 1)] : "Opponent 2";
                    int o = LoopTests.playerOpt(d, who);
                    if (o >= 0) return BoardsQaTests.pick(d, o);
                }
                return null;
            });
            BoardsQaTests.play(sc, 60, new BoardsQaTests.S("You", me[0]), new BoardsQaTests.S("Opponent 1", null),
                    new BoardsQaTests.S("Opponent 2", null), new BoardsQaTests.S("Opponent 3", null));
            JsonObject st = me[0].lastState;
            int[] life = new int[4];
            for (int i = 1; i <= 3; i++) { JsonObject pl = BoardsQaTests.player(st, "Opponent " + i); life[i] = pl == null ? -1 : pl.get("life").getAsInt(); }
            System.out.println("  rotate=" + rotate + " offered=" + offered[0] + " lives=" + life[1] + "/" + life[2] + "/" + life[3]);
            if (rotate) {
                LiveTests.check(!offered[0], "pinging Opponents 1 2 3 3 1 2 2 3 1 is no repeating combo (names compared exactly)");
                LiveTests.check(life[1] == 17 && life[2] == 17 && life[3] == 17, "each opponent took 3: " + life[1] + "/" + life[2] + "/" + life[3]);
            } else {
                LiveTests.check(offered[0], "pinging Opponent 2 three times is offered");
                LiveTests.check(life[2] == 14 && life[1] == 20 && life[3] == 20, "3 by hand + 3 repeated, all at Opponent 2: " + life[1] + "/" + life[2] + "/" + life[3]);
            }
        }
    }

    static void samePlaneswalker() throws Exception {
        List<String> sc = new ArrayList<>(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true",
                "p0life=20", "p0hand=", "p0battlefield=Hill Giant;Mountain",
                "p0library=Mountain;Mountain;Mountain;Mountain;Mountain;Mountain;Mountain;Mountain;Mountain;Mountain"));
        for (int i = 1; i <= 2; i++) {
            sc.add("p" + i + "life=20"); sc.add("p" + i + "hand="); sc.add("p" + i + "battlefield=Elspeth, Knight-Errant|Counters:LOYALTY=4;Plains");
            sc.add("p" + i + "library=Plains;Plains;Plains;Plains;Plains;Plains;Plains;Plains;Plains;Plains");
        }
        List<String> defs = new ArrayList<>();
        JsonObject[] after = { null };
        BoardsQaTests.Bot me = new BoardsQaTests.Bot(d -> {
            if (d.has("state") && d.getAsJsonObject("state").get("turn").getAsInt() > 1 && after[0] == null) after[0] = d.getAsJsonObject("state");   // the first board after your attack
            if (BoardsQaTests.is(d, "priority") && d.getAsJsonObject("state").get("turn").getAsInt() > 1) return BoardsQaTests.concede();
            if (BoardsQaTests.is(d, "attack")) {
                for (var e : d.getAsJsonArray("options")) {
                    String def = ScriptPolicy.str(e.getAsJsonObject(), "defender");
                    if (!defs.contains(def)) defs.add(def);
                }
                for (var e : d.getAsJsonArray("options"))
                    if (ScriptPolicy.str(e.getAsJsonObject(), "defender").equals("Elspeth, Knight-Errant (Opponent 2)")) return BoardsQaTests.pick(d, e.getAsJsonObject().get("id").getAsInt());
            }
            return null;
        });
        BoardsQaTests.play(sc, 40, new BoardsQaTests.S("You", me), new BoardsQaTests.S("Opponent 1", null), new BoardsQaTests.S("Opponent 2", null));
        System.out.println("  defenders: " + defs);
        LiveTests.check(defs.contains("Elspeth, Knight-Errant (Opponent 1)") && defs.contains("Elspeth, Knight-Errant (Opponent 2)"), "two Elspeths, two defenders: " + defs);
        int[] loyalty = new int[3];
        for (int i = 1; i <= 2; i++) {
            JsonObject pl = BoardsQaTests.player(after[0] != null ? after[0] : me.lastState, "Opponent " + i);
            loyalty[i] = -1;
            if (pl != null) for (var c : pl.getAsJsonArray("battlefield")) {
                JsonObject co = c.getAsJsonObject();
                if (ScriptPolicy.str(co, "name").startsWith("Elspeth")) loyalty[i] = co.has("loyalty") ? co.get("loyalty").getAsInt() : co.has("counters") && co.getAsJsonObject("counters").has("LOYALTY") ? co.getAsJsonObject("counters").get("LOYALTY").getAsInt() : -2;
            }
        }
        System.out.println("  loyalty: Opponent 1 " + loyalty[1] + ", Opponent 2 " + loyalty[2]);
        // the AIs may use their Elspeth (+1) on their own turns: compare the two (Opponent 2's took the Hill Giant's 3)
        LiveTests.check(loyalty[1] >= 4 && loyalty[2] >= 0 && loyalty[2] <= loyalty[1] - 2, "the attack hit Opponent 2's Elspeth only: " + loyalty[1] + " / " + loyalty[2]);
    }

    static void attackLimitSaid() throws Exception {
        MechanicsQaTests.Recorder you = seat(null, "{'kind':'attack','pick':['Grizzly Bears','Hill Giant','Craw Wurm']}", "{'kind':'attack','pick':['Hill Giant','Craw Wurm']}");
        MechanicsQaTests.play("combat-crawlspace.state", false, null, null, you, MechanicsQaTests.rec(), 30);
        String said = null;
        synchronized (you.received()) { for (JsonObject m : you.received()) if (ScriptPolicy.str(m, "prompt").contains("Last try was invalid")) said = ScriptPolicy.str(m, "prompt"); }
        if (said == null) dump("crawlspace", you, 6);
        LiveTests.check(said != null && said.contains("At most 2 creatures can attack Opponent") && !said.contains("Must attack"), "the limit is named: " + said);
        MechanicsQaTests.Recorder p = seat(null, "{'kind':'attack','pick':[]}");
        MechanicsQaTests.play("combat-propaganda.state", false, null, null, p, MechanicsQaTests.rec(), 30);
        JsonObject a = decisionWith(p, "Declare attackers");
        String tax = null;
        if (a != null) for (var e : a.getAsJsonArray("options")) if (e.getAsJsonObject().has("attackTax")) tax = ScriptPolicy.str(e.getAsJsonObject(), "attackTax");
        System.out.println("  attackTax: " + tax);
        LiveTests.check(tax != null && tax.contains("2"), "Propaganda's tax is on the attack options: " + tax);
    }

    static void theirStepTicked() throws Exception {
        JsonObject extra = new JsonObject();
        com.google.gson.JsonArray ts = new com.google.gson.JsonArray();
        ts.add("UPKEEP");
        extra.add("theirStops", ts);
        MechanicsQaTests.Recorder you = seat(extra, "{'concede':true,'if':{'turn':3}}");
        MechanicsQaTests.play("stops-their-upkeep.state", false, null, null, you, MechanicsQaTests.rec(), 30);
        JsonObject d = stopIn(you, "UPKEEP", "Upkeep");
        if (d == null) dump("their-upkeep", you, 6);
        LiveTests.check(d != null && d.getAsJsonObject("state").get("turn").getAsInt() == 2, "the opponent's upkeep (ticked) stops: " + (d == null ? null : ScriptPolicy.str(d, "stop")));
    }

    static void titheNoMana() throws Exception {
        MechanicsQaTests.Recorder you = seat(null, "{'kind':'priority','pick':'Cast Divination'}", "{'kind':'payMana','pick':'Auto'}");
        MechanicsQaTests.play("tithe-no-mana.state", false, null, null, you, MechanicsQaTests.rec(), 30);
        int asked = 0, notes = 0;
        synchronized (you.received()) {
            for (JsonObject m : you.received()) {
                // turn 1 only: later draws come with untapped Islands, and those are asked (they can be paid)
                if ("decision".equals(ScriptPolicy.str(m, "type")) && m.has("unless") && m.has("state") && m.getAsJsonObject("state").get("turn").getAsInt() == 1) asked++;
                if (ScriptPolicy.str(m, "text").startsWith("No mana to pay for Smothering Tithe")) notes++;
            }
        }
        if (notes < 2) dump("tithe", you, 8);
        LiveTests.check(asked == 0 && notes == 2, "two Tithe triggers, no question, two notes: asked=" + asked + " notes=" + notes);
    }

    private static boolean timedOut(JsonObject r) {
        return r.has("timedOut") && !r.get("timedOut").isJsonNull() && r.get("timedOut").getAsBoolean();
    }

    private static final Formats.Spec TEAM = new Formats.Spec("constructed", "team", 0, "random", "random");

    /** A Team battle (You + Ally vs Rival1 + Rival2) on this board; null seats are AIs. */
    private static JsonObject team(List<String> board, int sec, ScriptPolicy... seats) throws Exception {
        String[] names = { "You", "Ally", "Rival1", "Rival2" }, decks = { "mono-green.dck", "mono-green.dck", "mono-red.dck", "mono-red.dck" };
        List<LiveGame.Seat> ss = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            forge.deck.Deck d = forge.deck.io.DeckSerializer.fromFile(LiveGame.deckFile(LiveTests.decksDir(), decks[i]));
            ss.add(new LiveGame.Seat(names[i], d.getName(), i < seats.length && seats[i] != null ? LiveTests.connect(seats[i]) : null, d));
        }
        JsonObject r = LiveGame.play(".", ss, 7, board, forge.game.GameType.Constructed, 0, sec, Shortcuts.Options.OFF, AiStyles.Setup.NONE, TEAM);
        System.out.println("  result: winner=" + r.get("winner") + " timedOut=" + r.get("timedOut") + " stoppedBy=" + r.get("stoppedBy") + " turns=" + r.get("turns"));
        return r;
    }

    private static List<String> teamBoard(String... lines) {
        List<String> b = new ArrayList<>(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true",
                "p0life=30", "p1life=30", "p2life=30", "p3life=30", "p0hand=", "p1hand=", "p2hand=", "p3hand=",
                "p0library=Forest;Forest;Forest;Forest;Forest;Forest;Forest;Forest", "p1library=Forest;Forest;Forest;Forest;Forest;Forest;Forest;Forest",
                "p2library=Mountain;Mountain;Mountain;Mountain;Mountain;Mountain;Mountain;Mountain", "p3library=Mountain;Mountain;Mountain;Mountain;Mountain;Mountain;Mountain;Mountain"));
        for (String l : lines) { String k = l.substring(0, l.indexOf('=') + 1); b.removeIf(x -> x.startsWith(k)); b.add(l); }
        return b;
    }

    /** A Bot that has End turn on (sent with every answer). */
    private static BoardsQaTests.Bot endTurnBot(java.util.function.Function<JsonObject, JsonObject> brain) {
        return new BoardsQaTests.Bot(brain) {
            @Override
            public synchronized JsonObject onMessage(JsonObject msg) {
                JsonObject r = super.onMessage(msg);
                if (r != null && !r.has("concede")) {
                    JsonObject st = new JsonObject();
                    st.addProperty("enabled", true);
                    st.addProperty("endTurn", true);
                    r.add("smartStops", st);
                }
                return r;
            }
        };
    }

    static void teamCombat() throws Exception {
        // 1. Rival1 attacks you with Boggart Brute (menace); your Grizzly Bears blocks it alone, then "no blocks"
        List<String> menace = teamBoard("activeplayer=p2", "p0battlefield=Grizzly Bears;Forest", "p1battlefield=Plains", "p2battlefield=Boggart Brute;Mountain", "p3battlefield=Swamp");
        String[] said = { null };
        int[] n = { 0 };
        BoardsQaTests.Bot you = new BoardsQaTests.Bot(d -> {
            if (BoardsQaTests.is(d, "block")) {
                if (++n[0] == 1) return BoardsQaTests.pick(d, 0);
                if (said[0] == null) said[0] = ScriptPolicy.str(d, "prompt");
                return BoardsQaTests.pick(d);
            }
            return d.has("state") && d.getAsJsonObject("state").get("turn").getAsInt() > 2 && BoardsQaTests.is(d, "priority") ? BoardsQaTests.concede() : null;
        });
        BoardsQaTests.Bot rival = new BoardsQaTests.Bot(d -> BoardsQaTests.is(d, "attack") ? BoardsQaTests.pick(d, BoardsQaTests.opt(d, "attacks You")) : null);
        JsonObject r = team(menace, 40, you, null, rival, null);
        System.out.println("  menace: block questions " + n[0] + ", reason: " + said[0]);
        LiveTests.check(n[0] >= 2 && n[0] <= 4 && !timedOut(r), "one blocker on a menace attacker: refused and asked again, no freeze: " + n[0]);
        LiveTests.check(said[0] != null && said[0].contains("Last try was invalid"), "and the reason is shown: " + said[0]);
        // 1b. conceding at that block question ends your part (no freeze for the others)
        BoardsQaTests.Bot quitter = new BoardsQaTests.Bot(d -> BoardsQaTests.is(d, "block") ? (n[0]++ % 2 == 0 ? BoardsQaTests.pick(d, 0) : BoardsQaTests.concede()) : null);
        BoardsQaTests.Bot rival2 = new BoardsQaTests.Bot(d -> BoardsQaTests.is(d, "attack") ? BoardsQaTests.pick(d, BoardsQaTests.opt(d, "attacks You")) : null);
        JsonObject rq = team(menace, 40, quitter, null, rival2, null);
        LiveTests.check(!timedOut(rq), "conceding during the refused block doesn't freeze the game");
        // 2. your ally has Juggernaut (attacks each combat): "no attacks" from you is accepted; with End turn too
        for (boolean endTurn : new boolean[] { false, true }) {
            int[] a = { 0 };
            java.util.function.Function<JsonObject, JsonObject> brain = d -> {
                if (BoardsQaTests.is(d, "attack")) { a[0]++; return BoardsQaTests.pick(d); }
                return d.has("state") && d.getAsJsonObject("state").get("turn").getAsInt() > 1 && BoardsQaTests.is(d, "priority") ? BoardsQaTests.concede() : null;
            };
            BoardsQaTests.Bot me = endTurn ? endTurnBot(brain) : new BoardsQaTests.Bot(brain);
            JsonObject ra = team(teamBoard("p0battlefield=Grizzly Bears;Forest", "p1battlefield=Juggernaut;Plains", "p2battlefield=Mountain", "p3battlefield=Swamp"), 40, me, null, null, null);
            LiveTests.check(a[0] <= 1 && !timedOut(ra), "ally's Juggernaut" + (endTurn ? " with End turn" : "") + ": your attack question is answered once: " + a[0]);
        }
        // 3. your OWN Juggernaut must still attack: "no attacks" is refused once, then attacking is accepted
        int[] o = { 0 };
        String[] ownSaid = { null };
        BoardsQaTests.Bot own = new BoardsQaTests.Bot(d -> {
            if (BoardsQaTests.is(d, "attack")) {
                if (++o[0] == 1) return BoardsQaTests.pick(d);
                ownSaid[0] = ScriptPolicy.str(d, "prompt");
                return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Juggernaut"));
            }
            return d.has("state") && d.getAsJsonObject("state").get("turn").getAsInt() > 1 && BoardsQaTests.is(d, "priority") ? BoardsQaTests.concede() : null;
        });
        team(teamBoard("p0battlefield=Juggernaut;Forest", "p1battlefield=Grizzly Bears;Plains", "p2battlefield=Mountain", "p3battlefield=Swamp"), 40, own, null, null, null);
        LiveTests.check(o[0] == 2 && ownSaid[0] != null && ownSaid[0].contains("Last try was invalid"), "your own Juggernaut must still attack: " + o[0] + " / " + ownSaid[0]);
    }

    static void plainWords() throws Exception {
        MechanicsQaTests.Recorder a = seat(null, "{'kind':'confirm','pick':'Yes'}");
        MechanicsQaTests.play("word-sylvan.state", false, null, null, a, MechanicsQaTests.rec(), 30);
        LiveTests.check(saw(a, "Sylvan Library: draw two extra cards?"), "Sylvan Library asks 'draw two extra cards?'");
        LiveTests.check(saw(a, "Sylvan Library: choose two cards in your hand drawn this turn"), "and says it wants two cards");
        LiveTests.check(saw(a, "No: it goes back on top of your library"), "and what No means when paying 4 life");
        LiveTests.check(!saw(a, "let that player draw"), "no 'let that player draw' when you draw");
        MechanicsQaTests.Recorder b = seat(null, "{'kind':'priority','pick':'Cast Mox Diamond'}");
        MechanicsQaTests.play("word-mox.state", false, null, null, b, MechanicsQaTests.rec(), 30);
        LiveTests.check(saw(b, "choose none: Mox Diamond goes to your graveyard instead"), "Mox Diamond says what choosing none does");
        // Reanimate: no "You lose 0 life"
        MechanicsQaTests.Recorder r = seat(null, "{'kind':'priority','pick':'Cast Reanimate'}", "{'kind':'target','pick':'Griselbrand'}");
        MechanicsQaTests.play("word-reanimate.state", false, null, null, r, MechanicsQaTests.rec(), 30);
        String pay = null;
        synchronized (r.received()) { for (JsonObject m : r.received()) if ("payMana".equals(ScriptPolicy.str(m, "kind"))) { pay = ScriptPolicy.str(m, "prompt"); break; } }
        LiveTests.check(pay != null && pay.contains("You lose life equal to its mana value") && !pay.contains("0 life"), "Reanimate's payment says the life loss right: " + pay);
        // Bolas's Citadel: the sacrifice needs ten (pickMin), not "1 to 10"
        MechanicsQaTests.Recorder c = seat(null, "{'kind':'priority','pick':'Citadel'}", "{'concede':true,'if':{'turn':2}}");
        MechanicsQaTests.play("word-citadel.state", false, null, null, c, MechanicsQaTests.rec(), 30);
        JsonObject sel = null;
        synchronized (c.received()) { for (JsonObject m : c.received()) if ("select".equals(ScriptPolicy.str(m, "kind"))) { sel = m; break; } }
        LiveTests.check(sel != null && sel.has("pickMin") && sel.get("pickMin").getAsInt() == 10, "Bolas's Citadel's sacrifice needs ten: " + (sel == null ? null : sel.get("pickMin")));
        // behold-and-exile: not "reveal"
        MechanicsQaTests.Recorder h = seat(null, "{'kind':'priority','pick':'Cast Champions of the Perfect'}");
        MechanicsQaTests.play("word-behold.state", false, null, null, h, MechanicsQaTests.rec(), 30);
        String bq = null;
        synchronized (h.received()) { for (JsonObject m : h.received()) if ("decision".equals(ScriptPolicy.str(m, "type")) && ScriptPolicy.str(m, "prompt").contains("Champions of the Perfect") && !"priority".equals(ScriptPolicy.str(m, "kind"))) { bq = ScriptPolicy.str(m, "prompt"); break; } }
        LiveTests.check(bq != null && !bq.contains("to reveal"), "Champions of the Perfect's behold doesn't say 'reveal': " + bq);
        // Celestial Reunion: only creature types you can behold two of
        MechanicsQaTests.Recorder cr = seat(null, "{'kind':'priority','pick':'Cast Celestial Reunion'}", "{'kind':'choose','pick':['Behold']}");
        MechanicsQaTests.play("word-reunion.state", false, null, null, cr, MechanicsQaTests.rec(), 30);
        JsonObject types = null;
        synchronized (cr.received()) { for (JsonObject m : cr.received()) if ("decision".equals(ScriptPolicy.str(m, "type")) && m.toString().contains("\"Elf\"") && m.getAsJsonArray("options").size() > 1) { types = m; break; } }
        if (types == null) dump("reunion", cr, 8);
        LiveTests.check(types != null && types.getAsJsonArray("options").size() <= 4, "Celestial Reunion offers only types you can behold two of: " + (types == null ? null : types.get("options")));
    }


    static void otherFaceShown() throws Exception {
        MechanicsQaTests.Recorder r = seat(null, "{'concede':true,'if':{'turn':2}}");
        MechanicsQaTests.play("other-face.state", false, null, null, r, MechanicsQaTests.rec(), 30);
        String delver = null, hidden = null;
        synchronized (r.received()) {
            for (JsonObject m : r.received()) {
                if (!m.has("state")) continue;
                for (var pl : m.getAsJsonObject("state").getAsJsonArray("players"))
                    for (var c : pl.getAsJsonObject().getAsJsonArray("battlefield")) {
                        JsonObject co = c.getAsJsonObject();
                        if ("Delver of Secrets".equals(ScriptPolicy.str(co, "name")) && co.has("otherFace")) delver = ScriptPolicy.str(co.getAsJsonObject("otherFace"), "name");
                        if (co.has("faceDown") && co.has("otherFace")) hidden = co.get("otherFace").toString();
                    }
                if (delver != null) break;
            }
        }
        LiveTests.check("Insectile Aberration".equals(delver), "Delver of Secrets says its other side: " + delver);
        LiveTests.check(hidden == null, "a face-down card's other side is not sent: " + hidden);
    }

    /** A priority reply with smart stops on (hold: keep priority after casting). */
    private static JsonObject prio(JsonObject d, boolean hold) {
        JsonObject r = new JsonObject();
        r.addProperty("seq", d.get("seq").getAsInt());
        JsonObject stops = new JsonObject();
        stops.addProperty("enabled", true);
        stops.addProperty("oppPace", "off");
        if (hold) stops.addProperty("hold", true);
        r.add("smartStops", stops);
        return r;
    }

    private static int optCard(JsonObject d, String labelStart, int notId) {
        for (JsonElement e : d.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            if (ScriptPolicy.str(o, "label").startsWith(labelStart) && o.has("card") && o.getAsJsonObject("card").get("id").getAsInt() != notId) return o.get("id").getAsInt() * 100000 + o.getAsJsonObject("card").get("id").getAsInt();
        }
        return -1;
    }

    static void undoLeftovers() throws Exception {
        // 1. two Forests tapped: the undo names the second one (the table untaps only the land you clicked)
        //    and Grizzly Bears cast, undone and cast again: the game's cast list has it once
        List<String> notes = new ArrayList<>();
        int[] forests = {-1, -1};
        ScriptPolicy you = new ScriptPolicy(List.of()) {
            int step = 0;
            @Override
            protected JsonObject decide(JsonObject d) {
                String kind = str(d, "kind");
                if (kind.equals("payMana")) { JsonObject r = prio(d, false); r.add("choose", TablePackTests.ids(d, "Auto")); return r; }
                if (!kind.equals("priority")) return choose(d, List.of(0));
                JsonObject r = prio(d, step == 4 || step == 6);
                JsonObject undo = d.getAsJsonObject("undo");
                switch (step++) {
                    case 0, 1 -> {
                        int oc = optCard(d, "Tap for mana: Forest", forests[0]);
                        forests[step - 1] = oc % 100000;
                        JsonArray a = new JsonArray(); a.add(oc / 100000); r.add("choose", a);
                    }
                    case 2, 3 -> { notes.add("undo=" + undo); r.addProperty("undo", true); }
                    case 4, 6 -> r.add("choose", TablePackTests.ids(d, "Cast Grizzly Bears"));
                    case 5 -> { notes.add("bears undo=" + undo); r.addProperty("undo", true); }
                    case 7 -> r.add("choose", TablePackTests.ids(d, "Pass"));
                    default -> r.addProperty("concede", true);
                }
                return r;
            }
        };
        JsonObject result = LiveTests.game("table-undo.state", you, MechanicsQaTests.rec());
        for (String n : notes) System.out.println("  " + n);
        LiveTests.check(notes.size() >= 3 && notes.get(0).contains("\"cardId\":" + forests[1]) && notes.get(1).contains("\"cardId\":" + forests[0]),
                "undo names the Forest it untaps (second " + forests[1] + ", then first " + forests[0] + "): " + notes);
        JsonArray cast = result.getAsJsonObject("cast").has("You") ? result.getAsJsonObject("cast").getAsJsonArray("You") : new JsonArray();
        int bears = 0;
        for (JsonElement e : cast) if (e.getAsString().equals("Grizzly Bears")) bears++;
        LiveTests.check(notes.size() >= 3 && notes.get(2).contains("Cast Grizzly Bears") && bears == 1,
                "Grizzly Bears cast, undone and cast again is listed once: " + cast + " " + notes);

        // 2. Practice (the same board against the practice dummy): Bears cast and undone don't stay in this turn's mana spent
        int[] mana = {-1, -1, -1};
        ScriptPolicy pr = new ScriptPolicy(List.of()) {
            int step = 0;
            int turnMana(JsonObject d) {
                JsonObject p = d.getAsJsonObject("state").getAsJsonObject("practice");
                if (p == null || p.getAsJsonArray("perTurn").isEmpty()) return 0;
                JsonArray per = p.getAsJsonArray("perTurn");
                return per.get(per.size() - 1).getAsJsonObject().get("mana").getAsInt();
            }
            @Override
            protected JsonObject decide(JsonObject d) {
                String kind = str(d, "kind");
                if (kind.equals("payMana")) { JsonObject r = prio(d, false); r.add("choose", TablePackTests.ids(d, "Auto")); return r; }
                if (!kind.equals("priority")) return choose(d, List.of(0));
                JsonObject r = prio(d, step == 0);
                switch (step++) {
                    case 0 -> { mana[0] = turnMana(d); r.add("choose", TablePackTests.ids(d, "Cast Grizzly Bears")); }
                    case 1 -> { mana[1] = turnMana(d); notes.add("practice undo=" + d.get("undo")); r.addProperty("undo", true); }
                    case 2 -> { mana[2] = turnMana(d); r.addProperty("concede", true); }
                    default -> r.addProperty("concede", true);
                }
                return r;
            }
        };
        List<LiveGame.Seat> seats = new ArrayList<>();
        seats.add(new LiveGame.Seat("You", "mono-green.dck", LiveTests.connect(pr)));
        seats.add(new LiveGame.Seat(SandboxSupport.DUMMY_NAME, SandboxSupport.DUMMY_DECK, null, SandboxSupport.dummyDeck(false)));
        LiveGame.play(LiveTests.decksDir(), seats, 42, java.nio.file.Files.readAllLines(LiveTests.bridge.resolve("scenarios").resolve("table-undo.state")));
        System.out.println("  practice mana before/after cast/after undo: " + java.util.Arrays.toString(mana) + "  " + notes.get(notes.size() - 1));
        LiveTests.check(mana[1] > mana[0] && mana[2] == mana[0], "Practice: an undone spell's mana comes off the turn's total: " + java.util.Arrays.toString(mana));

        // 3. the cost questions while casting (a sacrifice, a discard) carry the way back (castBack) Undo uses
        for (String[] c : new String[][] {{"Cast Village Rites", "Village Rites"}, {"Cast Lightning Axe", "Lightning Axe"}}) {
            MechanicsQaTests.Recorder q = seat(null, "{'kind':'priority','pick':'" + c[0] + "'}", "{'kind':'chooseAbility','pick':'Discard a card'}", "{'kind':'target','pick':'Savannah Lions'}");
            MechanicsQaTests.play("undo-cost-question.state", false, null, null, q, null, 30);
            JsonObject cost = null;
            synchronized (q.received()) {
                boolean started = false;
                for (JsonObject m : q.received()) {
                    if (!"decision".equals(ScriptPolicy.str(m, "type"))) continue;
                    String k = ScriptPolicy.str(m, "kind");
                    if ("priority".equals(k) && started) break;
                    if ("priority".equals(k)) { for (JsonElement e : m.getAsJsonArray("options")) if (ScriptPolicy.str(e.getAsJsonObject(), "label").startsWith(c[0])) started = true; continue; }
                    if (started && !"payMana".equals(k) && !"target".equals(k) && !"chooseAbility".equals(k)) { cost = m; break; }
                }
            }
            if (cost == null) dump(c[1], q, 6);
            boolean back = false;
            if (cost != null) for (JsonElement e : cost.getAsJsonArray("options")) if (e.getAsJsonObject().has("castBack")) back = true;
            System.out.println("  " + c[1] + " cost question: " + (cost == null ? null : ScriptPolicy.str(cost, "kind") + " / " + ScriptPolicy.str(cost, "prompt") + " / " + cost.get("options")));
            LiveTests.check(back, c[1] + ": the cost question has a way back for Undo: " + (cost == null ? null : cost.get("options")));
        }
    }

    /** Every option id whose label contains all these texts (one per creature for "attacks Rival1"). */
    private static int[] optsAll(JsonObject d, String... texts) {
        List<Integer> out = new ArrayList<>();
        for (JsonElement e : d.getAsJsonArray("options")) {
            String l = ScriptPolicy.str(e.getAsJsonObject(), "label");
            boolean all = true;
            for (String t : texts) if (!l.contains(t)) all = false;
            if (all && !e.getAsJsonObject().has("button")) out.add(e.getAsJsonObject().get("id").getAsInt());
        }
        return out.stream().mapToInt(Integer::intValue).toArray();
    }

    /**
     * One Team battle combat: kind "attack" (you are active) or "block" (Rival1 attacks with what attackPick picks); your first
     * answer is first, every later one "none". Returns {questions, reason on the 2nd question, timed out}.
     */
    private static Object[] teamCase(String kind, List<String> board, java.util.function.Function<JsonObject, JsonObject> first,
                                     java.util.function.Function<JsonObject, JsonObject> rivalAttack, BoardsQaTests.Bot ally,
                                     java.util.function.Function<JsonObject, JsonObject> other) throws Exception {
        int[] n = { 0 };
        String[] said = { null };
        BoardsQaTests.Bot you = new BoardsQaTests.Bot(d -> {
            if (BoardsQaTests.is(d, kind)) {
                if (++n[0] == 1) return first.apply(d);
                if (said[0] == null) said[0] = ScriptPolicy.str(d, "prompt");
                return BoardsQaTests.pick(d);
            }
            JsonObject o = other == null ? null : other.apply(d);
            if (o != null) return o;
            int t = d.has("state") ? d.getAsJsonObject("state").get("turn").getAsInt() : 0;
            return t > ("block".equals(kind) ? 2 : 1) && BoardsQaTests.is(d, "priority") ? BoardsQaTests.concede() : null;
        });
        BoardsQaTests.Bot rival = rivalAttack == null ? null : new BoardsQaTests.Bot(d -> BoardsQaTests.is(d, "attack") ? rivalAttack.apply(d) : null);
        JsonObject r = team(board, 45, you, ally, rival, null);
        return new Object[] { n[0], said[0], timedOut(r) };
    }

    private static void teamCheck(String what, Object[] c, int maxQuestions, String reason) {
        System.out.println("  " + what + ": questions " + c[0] + ", reason: " + c[1]);
        LiveTests.check(!(Boolean) c[2], what + ": no freeze");
        LiveTests.check((Integer) c[0] >= 1 && (Integer) c[0] <= maxQuestions, what + ": asked " + c[0] + " time(s) (at most " + maxQuestions + ")");
        if (reason != null) LiveTests.check(c[1] != null && ((String) c[1]).contains(reason), what + ": the reason says '" + reason + "': " + c[1]);
    }

    static void teamCombat2() throws Exception {
        java.util.function.Function<JsonObject, JsonObject> bruteAtYou = d -> BoardsQaTests.pick(d, optsAll(d, "Boggart Brute", "attacks You"));
        // A. menace: your only creature blocks while the AI ally has a creature that could block
        List<String> a = teamBoard("activeplayer=p2", "p0battlefield=Grizzly Bears;Forest", "p1battlefield=Colossal Dreadmaw;Plains", "p2battlefield=Boggart Brute;Mountain", "p3battlefield=Swamp");
        teamCheck("menace, ally has Dreadmaw", teamCase("block", a, d -> BoardsQaTests.pick(d, 0), bruteAtYou, null, null), 3, "Last try was invalid");
        // A2. two Brutes, each blocked by one of your two creatures
        List<String> a2 = teamBoard("activeplayer=p2", "p0battlefield=Grizzly Bears;Llanowar Elves;Forest", "p1battlefield=Colossal Dreadmaw;Plains", "p2battlefield=Boggart Brute;Boggart Brute;Mountain", "p3battlefield=Swamp");
        teamCheck("two menace attackers, one blocker each", teamCase("block", a2, d -> {
            int[] bears = optsAll(d, "Grizzly Bears", "blocks Boggart Brute"), elves = optsAll(d, "Llanowar Elves", "blocks Boggart Brute");
            return BoardsQaTests.pick(d, bears[0], elves[elves.length - 1]);
        }, d -> BoardsQaTests.pick(d, optsAll(d, "Boggart Brute", "attacks You")), null, null), 3, "Last try was invalid");
        // A3. a legal shared menace block: your Bears and the ally's Dreadmaw block the Brute together (asked once)
        BoardsQaTests.Bot allyBlocks = new BoardsQaTests.Bot(d -> BoardsQaTests.is(d, "block") ? BoardsQaTests.pick(d, optsAll(d, "Colossal Dreadmaw", "blocks Boggart Brute")) : null);
        teamCheck("shared menace block with the ally", teamCase("block", a, d -> BoardsQaTests.pick(d, 0), bruteAtYou, allyBlocks, null), 1, null);
        // A4. conceding at the second block question
        int[] q = { 0 };
        BoardsQaTests.Bot quitter = new BoardsQaTests.Bot(d -> BoardsQaTests.is(d, "block") ? (q[0]++ == 0 ? BoardsQaTests.pick(d, 0) : BoardsQaTests.concede()) : null);
        BoardsQaTests.Bot rv = new BoardsQaTests.Bot(d -> BoardsQaTests.is(d, "attack") ? bruteAtYou.apply(d) : null);
        LiveTests.check(!timedOut(team(a, 45, quitter, null, rv, null)), "conceding at the second block question (ally has Dreadmaw): no freeze");

        // A5. Odric, Master Tactician: Rival1 chooses your team's blocks, and blocks its Boggart Brute with your Bears alone
        int[] ob = { 0 };
        String[] obSaid = { null };
        BoardsQaTests.Bot odric = new BoardsQaTests.Bot(d -> {
            if (BoardsQaTests.is(d, "attack")) return BoardsQaTests.pick(d, optsAll(d, "attacks You"));
            if (BoardsQaTests.is(d, "block")) {
                if (++ob[0] == 1) return BoardsQaTests.pick(d, optsAll(d, "Grizzly Bears", "blocks Boggart Brute"));
                if (obSaid[0] == null && ScriptPolicy.str(d, "prompt").contains("Last try was invalid")) obSaid[0] = ScriptPolicy.str(d, "prompt");
                return BoardsQaTests.pick(d);
            }
            return null;
        });
        BoardsQaTests.Bot meO = new BoardsQaTests.Bot(d -> d.has("state") && d.getAsJsonObject("state").get("turn").getAsInt() > 2 && BoardsQaTests.is(d, "priority") ? BoardsQaTests.concede() : null);
        JsonObject ro = team(teamBoard("activeplayer=p2", "p0battlefield=Grizzly Bears;Forest", "p1battlefield=Colossal Dreadmaw;Plains",
                "p2battlefield=Odric, Master Tactician;Boggart Brute;Savannah Lions;Savannah Lions;Mountain", "p3battlefield=Swamp"), 45, meO, null, odric, null);
        System.out.println("  Odric: block questions to Rival1 " + ob[0] + ", reason: " + obSaid[0]);
        LiveTests.check(!timedOut(ro) && ob[0] >= 1, "Odric chooses your team's blocks: no freeze (" + ob[0] + " block questions)");
        LiveTests.check(obSaid[0] != null, "Odric's chooser is asked again and told why: " + obSaid[0]);

        // B. attacks (you are the active player; the ally is an AI)
        teamCheck("Mogg Flunkies alone", teamCase("attack", teamBoard("p0battlefield=Mogg Flunkies;Forest", "p1battlefield=Plains", "p2battlefield=Mountain", "p3battlefield=Swamp"),
                d -> BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Mogg Flunkies")), null, null, null), 2, "Mogg Flunkies can't attack alone");
        teamCheck("Master of Cruelties with Grizzly Bears", teamCase("attack", teamBoard("p0battlefield=Master of Cruelties;Grizzly Bears;Forest", "p1battlefield=Plains", "p2battlefield=Mountain", "p3battlefield=Swamp"),
                d -> BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Master of Cruelties"), BoardsQaTests.opt(d, "Grizzly Bears")), null, null, null), 2, "can only attack alone");
        teamCheck("Master of Cruelties, ally's Juggernaut", teamCase("attack", teamBoard("p0battlefield=Master of Cruelties;Forest", "p1battlefield=Juggernaut;Plains", "p2battlefield=Mountain", "p3battlefield=Swamp"),
                d -> BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Master of Cruelties")), null, null, null), 2, "Master of Cruelties can only attack alone");
        teamCheck("Silent Arbiter, your Bears and the ally's Juggernaut", teamCase("attack", teamBoard("p0battlefield=Grizzly Bears;Forest", "p1battlefield=Juggernaut;Plains", "p2battlefield=Silent Arbiter;Mountain", "p3battlefield=Swamp"),
                d -> BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Grizzly Bears")), null, null, null), 2, "Last try was invalid");
        teamCheck("two Crawlspaces, three attackers and two ally Juggernauts", teamCase("attack", teamBoard("p0battlefield=Grizzly Bears;Grizzly Bears;Grizzly Bears;Forest", "p1battlefield=Juggernaut;Juggernaut;Plains", "p2battlefield=Crawlspace;Mountain", "p3battlefield=Crawlspace;Swamp"),
                d -> BoardsQaTests.pick(d, optsAll(d, "Grizzly Bears", "attacks Rival1")), null, null, null), 3, "Last try was invalid");
        int[] pays = { 0 };
        teamCheck("Flunkies and Bears into Propaganda, one paid", teamCase("attack", teamBoard("p0battlefield=Mogg Flunkies;Grizzly Bears;Forest;Forest;Forest", "p1battlefield=Plains", "p2battlefield=Propaganda;Mountain", "p3battlefield=Propaganda;Swamp"),
                d -> BoardsQaTests.pick(d, optsAll(d, "attacks Rival1")), null, null,
                d -> {
                    if (!BoardsQaTests.is(d, "payMana") && !BoardsQaTests.is(d, "confirm")) return null;
                    if (!d.toString().contains("Propaganda")) return null;
                    boolean pay = pays[0]++ == 0;
                    int id = pay ? Math.max(BoardsQaTests.opt(d, "Auto"), BoardsQaTests.opt(d, "Yes")) : Math.max(BoardsQaTests.opt(d, "Cancel"), Math.max(BoardsQaTests.opt(d, "Don't"), BoardsQaTests.opt(d, "No")));
                    return id >= 0 ? BoardsQaTests.pick(d, id) : null;
                }), 3, null);
        System.out.println("  Propaganda payments asked: " + pays[0]);
        // the same in an ordinary two-player game (stuck in 0.3.2 too): pay for the Flunkies, decline for the Bears
        int[] q2 = { 0 }, paid = { 0 };
        String[] why2 = { null };
        BoardsQaTests.Bot two = new BoardsQaTests.Bot(d -> {
            if (BoardsQaTests.is(d, "attack")) {
                if (++q2[0] == 1) return BoardsQaTests.pick(d, optsAll(d, "attacks Opponent"));
                if (why2[0] == null) why2[0] = ScriptPolicy.str(d, "prompt");
                return BoardsQaTests.pick(d);
            }
            if ((BoardsQaTests.is(d, "payMana") || BoardsQaTests.is(d, "confirm")) && d.toString().contains("Propaganda")) {
                boolean flunkies = ScriptPolicy.str(d, "prompt").contains("Flunkies");
                if (flunkies) paid[0]++;
                int id = flunkies ? Math.max(BoardsQaTests.opt(d, "Auto"), BoardsQaTests.opt(d, "Yes")) : Math.max(BoardsQaTests.opt(d, "Cancel"), Math.max(BoardsQaTests.opt(d, "Don't"), BoardsQaTests.opt(d, "No")));
                return id >= 0 ? BoardsQaTests.pick(d, id) : null;
            }
            return d.has("state") && d.getAsJsonObject("state").get("turn").getAsInt() > 1 && BoardsQaTests.is(d, "priority") ? BoardsQaTests.concede() : null;
        });
        JsonObject r2 = BoardsQaTests.play(BoardsQaTests.scenarioFile("propaganda-flunkies.state"), 45, new BoardsQaTests.S("You", two), new BoardsQaTests.S("Opponent", null));
        System.out.println("  two players, Propaganda: attack questions " + q2[0] + ", paid for Flunkies " + paid[0] + ", reason " + why2[0]);
        LiveTests.check(!timedOut(r2) && q2[0] == 2 && paid[0] >= 1, "two players: Flunkies paid, Bears declined: asked again once, 'no attacks' accepted: " + q2[0]);
        LiveTests.check(why2[0] != null && why2[0].contains("Mogg Flunkies can't attack alone"), "and told why: " + why2[0]);
    }

    /** The first payment question after casting this card (the seat cancels it). */
    private static JsonObject firstPay(String board, String cast) throws Exception {
        String target = cast.contains("Sign in Blood") ? "Opponent" : "Grizzly Bears";
        MechanicsQaTests.Recorder r = seat(null, "{'kind':'priority','pick':'" + cast + "'}", "{'kind':'target','pick':'" + target + "'}", "{'kind':'payMana','pick':'Cancel'}");
        MechanicsQaTests.play(board, false, null, null, r, null, 30);
        synchronized (r.received()) { for (JsonObject m : r.received()) if ("payMana".equals(ScriptPolicy.str(m, "kind"))) return m; }
        dump(board, r, 6);
        return null;
    }

    private static boolean hasOpt(JsonObject d, String text) {
        if (d == null) return false;
        for (JsonElement e : d.getAsJsonArray("options")) if (ScriptPolicy.str(e.getAsJsonObject(), "label").contains(text)) return true;
        return false;
    }

    static void autoPaysLife() throws Exception {
        JsonObject k4 = firstPay("pay-krrik-4.state", "Cast Sign in Blood");
        System.out.println("  K'rrik at 4: canPay=" + (k4 == null ? null : k4.get("canPay")) + " reason=" + (k4 == null ? null : k4.get("reason")) + " options=" + (k4 == null ? null : k4.get("options")));
        LiveTests.check(k4 != null && !hasOpt(k4, "Auto") && k4.has("canPay") && !k4.get("canPay").getAsBoolean(), "K'rrik at 4 life: Auto (4 life) is not offered");
        LiveTests.check(k4 != null && ScriptPolicy.str(k4, "reason").contains("lethal"), "and the reason says lethal: " + (k4 == null ? null : k4.get("reason")));
        LiveTests.check(hasOpt(k4, "life"), "paying life by hand is still offered: " + (k4 == null ? null : k4.get("options")));

        JsonObject d4 = firstPay("pay-dismember-4.state", "Cast Dismember");
        System.out.println("  Dismember at 4: canPay=" + (d4 == null ? null : d4.get("canPay")) + " reason=" + (d4 == null ? null : d4.get("reason")));
        LiveTests.check(d4 != null && !hasOpt(d4, "Auto") && ScriptPolicy.str(d4, "reason").contains("lethal"), "Dismember with one Mountain at 4 life: Auto is not offered, lethal: " + (d4 == null ? null : d4.get("reason")));

        JsonObject k20 = firstPay("pay-krrik-20.state", "Cast Sign in Blood");
        System.out.println("  K'rrik at 20: autoLife=" + (k20 == null ? null : k20.get("autoLife")) + " text=" + (k20 == null ? null : k20.get("autoPayText")));
        LiveTests.check(k20 != null && hasOpt(k20, "Auto") && k20.has("autoPaysLife") && k20.has("autoLife") && k20.get("autoLife").getAsInt() == 4
                && ScriptPolicy.str(k20, "autoPayText").contains("4 life"), "K'rrik at 20: Auto says it pays 4 life and is marked never to be pressed for you");

        // enough mana for every pip: Auto pays no life (checked by pressing it), so nothing is marked and no extra click is asked
        for (String[] c : new String[][] {{"pay-krrik-swamps.state", "Cast Sign in Blood", "Opponent"}, {"pay-dismember-lands.state", "Cast Dismember", "Grizzly Bears"}}) {
            MechanicsQaTests.Recorder m = seat(null, "{'kind':'priority','pick':'" + c[1] + "'}", "{'kind':'target','pick':'" + c[2] + "'}", "{'kind':'payMana','pick':'Auto'}", "{'concede':true,'if':{'turn':2}}");
            MechanicsQaTests.play(c[0], false, null, null, m, null, 30);
            JsonObject pay = null;
            int life = -1;
            synchronized (m.received()) {
                for (JsonObject x : m.received()) {
                    if ("payMana".equals(ScriptPolicy.str(x, "kind"))) pay = x;
                    else if (pay != null && "priority".equals(ScriptPolicy.str(x, "kind"))) { life = MyLife.of(x); break; }
                }
            }
            System.out.println("  " + c[0] + ": life after Auto " + life + ", autoPaysLife=" + (pay == null ? null : pay.get("autoPaysLife")) + ", text " + (pay == null ? null : pay.get("autoPayText")));
            LiveTests.check(pay != null && life == 20, c[1] + " with enough lands: Auto pays no life: " + life);
            LiveTests.check(pay != null && !pay.has("autoPaysLife"), c[1] + " with enough lands isn't marked as paying life");
        }
        JsonObject tg = firstPay("pay-tower-generic.state", "Cast Sol Ring");
        System.out.println("  Tower for {1}: " + (tg == null ? null : tg.get("autoPayText")) + " autoSacrifices=" + (tg == null ? null : tg.get("autoSacrifices")));
        LiveTests.check(tg != null && hasOpt(tg, "Auto") && !tg.has("autoSacrifices"), "Phyrexian Tower paying {1}: no sacrifice warning: " + (tg == null ? null : tg.get("autoPayText")));
        JsonObject t2 = firstPay("pay-tower-two.state", "Cast Mind Stone");
        System.out.println("  Tower alone for {2}: " + (t2 == null ? null : t2.get("autoPayText")) + " autoSacrifices=" + (t2 == null ? null : t2.get("autoSacrifices")));
        LiveTests.check(t2 != null && (!hasOpt(t2, "Auto") || t2.has("autoSacrifices")), "Phyrexian Tower alone paying {2}: the sacrifice is said: " + (t2 == null ? null : t2.get("autoPayText")));
        JsonObject tb = firstPay("pay-tower-black.state", "Cast Sign in Blood");
        System.out.println("  Tower for {B}{B}: " + (tb == null ? null : tb.get("autoPayText")) + " autoSacrifices=" + (tb == null ? null : tb.get("autoSacrifices")));
        LiveTests.check(tb != null && (!hasOpt(tb, "Auto") || tb.has("autoSacrifices")), "Phyrexian Tower needed for {B}{B}: the sacrifice is said (or there is no Auto): " + (tb == null ? null : tb.get("autoPayText")));
    }

    /** The "affordable" answer for casting this card at the first priority (null: not offered). */
    private static Boolean castable(String board, String card) throws Exception {
        MechanicsQaTests.Recorder r = seat(null, "{'concede':true,'if':{'turn':2}}");
        MechanicsQaTests.play(board, false, null, null, r, null, 30);
        synchronized (r.received()) {
            for (JsonObject m : r.received()) {
                if (!"priority".equals(ScriptPolicy.str(m, "kind"))) continue;
                for (JsonElement e : m.getAsJsonArray("options")) {
                    JsonObject o = e.getAsJsonObject();
                    if (ScriptPolicy.str(o, "label").startsWith("Cast " + card)) return !(o.has("affordable") && !o.get("affordable").getAsBoolean());
                }
                return null;
            }
        }
        return null;
    }

    static void sacrificeMakesMana() throws Exception {
        Boolean no = castable("sac-natural-order.state", "Natural Order"), cr = castable("sac-crop-rotation.state", "Crop Rotation"),
                vr = castable("sac-village-rites.state", "Village Rites"), dd = castable("sac-deadly-dispute.state", "Deadly Dispute");
        System.out.println("  Natural Order " + no + ", Crop Rotation " + cr + ", Village Rites " + vr + ", Deadly Dispute " + dd);
        LiveTests.check(Boolean.TRUE.equals(no), "Natural Order with three Forests and Llanowar Elves is castable: " + no);
        LiveTests.check(Boolean.TRUE.equals(cr), "Crop Rotation with one Forest is castable: " + cr);
        LiveTests.check(Boolean.TRUE.equals(vr), "Village Rites with only Elves of Deep Shadow is castable: " + vr);
        LiveTests.check(!Boolean.TRUE.equals(dd), "Deadly Dispute with a Swamp and one Treasure is still refused: " + dd);
        // and they really resolve: with Auto, and paying by hand (the source that is sacrificed is tapped first)
        for (String[] c : new String[][] {{"sac-natural-order.state", "Natural Order", "Llanowar Elves"}, {"sac-crop-rotation.state", "Crop Rotation", "Forest"}, {"sac-village-rites.state", "Village Rites", "Elves of Deep Shadow"}}) {
            for (boolean auto : new boolean[] {true, false}) {
                boolean[] cast = { false };
                JsonObject[] after = { null };
                List<String> asked = new ArrayList<>();
                BoardsQaTests.Bot b = new BoardsQaTests.Bot(d -> {
                    String k = ScriptPolicy.str(d, "kind");
                    if (!cast[0]) {
                        if (k.equals("priority") && BoardsQaTests.opt(d, "Cast " + c[1]) >= 0) { cast[0] = true; return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Cast " + c[1])); }
                        return null;
                    }
                    asked.add(k);
                    if (k.equals("priority")) { if (BoardsQaTests.stackEmpty(d)) { after[0] = d; return BoardsQaTests.concede(); } return null; }
                    if (k.equals("payMana")) {
                        int id = auto ? BoardsQaTests.opt(d, "Auto") : -1;
                        for (String want : new String[] {c[2], "Forest"})   // the source to be sacrificed first; never untap one again
                            if (!auto && id < 0) for (JsonElement e : d.getAsJsonArray("options")) {
                                JsonObject o = e.getAsJsonObject();
                                if (id < 0 && !o.has("untap") && !o.has("button") && ScriptPolicy.str(o, "label").contains(want)) id = o.get("id").getAsInt();
                            }
                        return id >= 0 ? BoardsQaTests.pick(d, id) : BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Cancel"));
                    }
                    int want = c[1].equals("Natural Order") && BoardsQaTests.opt(d, "Craw Wurm") >= 0 ? BoardsQaTests.opt(d, "Craw Wurm") : BoardsQaTests.opt(d, c[2]);
                    return want >= 0 ? BoardsQaTests.pick(d, want) : null;
                });
                BoardsQaTests.play(BoardsQaTests.scenarioFile(c[0]), 30, new BoardsQaTests.S("You", b), new BoardsQaTests.S("Opponent", null));
                JsonObject end = after[0];
                boolean spell = end != null && MechanicsQaTests.count(end, "You", "graveyard", c[1]) == 1, sac = end != null && MechanicsQaTests.count(end, "You", "graveyard", c[2]) == 1;
                boolean effect = end != null && (c[1].equals("Natural Order") ? MechanicsQaTests.count(end, "You", "battlefield", "Craw Wurm") == 1
                        : c[1].equals("Crop Rotation") ? MechanicsQaTests.count(end, "You", "battlefield", "Forest") == 1 : MechanicsQaTests.count(end, "You", "hand", "Forest") == 2);
                System.out.println("  " + c[1] + (auto ? " with Auto" : " by hand") + ": resolved " + spell + ", " + c[2] + " sacrificed " + sac + ", effect " + effect + ", asked " + asked);
                LiveTests.check(spell && sac && effect, c[1] + (auto ? " with Auto" : " by hand") + " resolves");
            }
        }
    }

    /** For each card: "yes" (offered and affordable), "no" (offered, not affordable) or "-" (not offered), at the first priority. */
    private static Map<String, String> offered(String board, boolean commander, String... cards) throws Exception {
        MechanicsQaTests.Recorder r = seat(null, "{'concede':true,'if':{'turn':2}}");
        MechanicsQaTests.play(board, commander, null, null, r, null, 60);
        Map<String, String> out = new java.util.LinkedHashMap<>();
        for (String c : cards) out.put(c, "-");
        synchronized (r.received()) {
            for (JsonObject m : r.received()) {
                if (!"priority".equals(ScriptPolicy.str(m, "kind"))) continue;
                for (JsonElement e : m.getAsJsonArray("options")) {
                    JsonObject o = e.getAsJsonObject();
                    for (String c : cards)
                        if (ScriptPolicy.str(o, "label").startsWith("Cast " + c) && !"yes".equals(out.get(c)))
                            out.put(c, o.has("affordable") && !o.get("affordable").getAsBoolean() ? "no" : "yes");
                }
                break;
            }
        }
        return out;
    }

    static void drannithHand() throws Exception {
        Map<String, String> on = offered("drannith-on.state", true, "Grizzly Bears", "Think Twice", "Krenko");
        Map<String, String> off = offered("drannith-off.state", true, "Grizzly Bears", "Think Twice", "Krenko");
        System.out.println("  with Drannith " + on + ", without " + off);
        LiveTests.check("yes".equals(on.get("Grizzly Bears")), "with the opponent's Drannith, a spell in your hand can be cast: " + on);
        LiveTests.check(!"yes".equals(on.get("Think Twice")) && !"yes".equals(on.get("Krenko")), "but not from the graveyard or the command zone: " + on);
        LiveTests.check(!off.containsValue("-") && !off.containsValue("no"), "without Drannith all three can be cast: " + off);
    }

    static void kickerOnlyTargets() throws Exception {
        Map<String, String> ta = offered("kick-tear-asunder.state", false, "Tear Asunder");
        Map<String, String> bt = offered("kick-bloodchief.state", false, "Bloodchief's Thirst");
        System.out.println("  Tear Asunder " + ta + ", Bloodchief's Thirst " + bt);
        LiveTests.check("yes".equals(ta.get("Tear Asunder")), "Tear Asunder (only a creature to exile) is offered: " + ta);
        LiveTests.check("yes".equals(bt.get("Bloodchief's Thirst")), "Bloodchief's Thirst (only a 4-drop) is offered: " + bt);
        // kicked: it exiles the Bears
        MechanicsQaTests.Recorder k = seat(null, "{'kind':'priority','pick':'Cast Tear Asunder'}", "{'kind':'choose','pick':['Kicker']}", "{'kind':'target','pick':'Grizzly Bears'}", "{'concede':true,'if':{'turn':2}}");
        MechanicsQaTests.play("kick-tear-asunder.state", false, null, null, k, null, 30);
        boolean exiled = saw(k, "Grizzly Bears") && k.received().stream().anyMatch(m -> m.has("state") && m.toString().contains("\"exile\"") && lastOppBattlefieldHasNo(m, "Grizzly Bears"));
        if (!exiled) dump("tear-kicked", k, 8);
        LiveTests.check(exiled, "kicked, Tear Asunder exiles Grizzly Bears");
        // declined: the cast is taken back and the player is told why
        MechanicsQaTests.Recorder n = seat(null, "{'kind':'priority','pick':'Cast Tear Asunder'}", "{'kind':'choose','pick':[]}", "{'concede':true,'if':{'turn':2}}");
        MechanicsQaTests.play("kick-tear-asunder.state", false, null, null, n, null, 30);
        if (!saw(n, "nothing to target unless")) dump("tear-declined", n, 8);
        LiveTests.check(saw(n, "nothing to target unless"), "declining the kicker: taken back, with the reason");
        // the kicker can't be paid (two lands): not castable, says why, no stop for it; clicked anyway, it stays in hand
        Map<String, String> sh = offered("kick-tear-short.state", false, "Tear Asunder");
        LiveTests.check("no".equals(sh.get("Tear Asunder")), "two lands: Tear Asunder isn't castable: " + sh);
        JsonObject auto = new JsonObject();
        auto.addProperty("autoEndTurn", true);
        MechanicsQaTests.Recorder idle = seat(auto, "{'concede':true,'if':{'turn':3}}");
        MechanicsQaTests.play("kick-tear-short.state", false, null, null, idle, null, 30);
        int stops = 0;
        synchronized (idle.received()) {
            for (JsonObject m : idle.received())
                if ("priority".equals(ScriptPolicy.str(m, "kind")) && m.getAsJsonObject("state").get("turn").getAsInt() <= 2) {
                    stops++;
                    System.out.println("  two lands, idle: stop on turn " + m.getAsJsonObject("state").get("turn") + ": " + ScriptPolicy.str(m, "stop"));
                }
        }
        LiveTests.check(stops == 0, "two lands: Tear Asunder causes no stop on turns 1 and 2: " + stops);
        for (String pick : new String[] {"['Kicker']", "[]"}) {
            MechanicsQaTests.Recorder c = seat(null, "{'kind':'priority','pick':'Cast Tear Asunder'}", "{'kind':'choose','pick':" + pick + "}", "{'kind':'target','pick':'Grizzly Bears'}", "{'kind':'payMana','pick':'Cancel'}", "{'concede':true,'if':{'turn':2}}");
            MechanicsQaTests.play("kick-tear-short.state", false, null, null, c, null, 30);
            JsonObject pay = null, first = null;
            synchronized (c.received()) {
                for (JsonObject m : c.received()) {
                    if ("payMana".equals(ScriptPolicy.str(m, "kind"))) pay = m;
                    if (first == null && "priority".equals(ScriptPolicy.str(m, "kind"))) first = m;
                }
            }
            String why = "";
            for (JsonElement e : first.getAsJsonArray("options")) if (ScriptPolicy.str(e.getAsJsonObject(), "label").startsWith("Cast Tear")) why = ScriptPolicy.str(e.getAsJsonObject(), "reason");
            System.out.println("  two lands, clicked anyway, kicker " + pick + ": reason on the card '" + why + "', payment " + (pay == null ? "none" : pay.get("canPay") + " " + pay.get("reason")));
            LiveTests.check(why.contains("to kick it"), "the card says why: " + why);
            LiveTests.check(pick.equals("[]") ? saw(c, "nothing to target unless") : pay != null && !pay.get("canPay").getAsBoolean(), "clicked anyway with " + pick + ": the player is told why");
            JsonObject later = null;   // the last question of turn 1 (after conceding, the hand is gone)
            synchronized (c.received()) { for (JsonObject m : c.received()) if ("priority".equals(ScriptPolicy.str(m, "kind")) && m.getAsJsonObject("state").get("turn").getAsInt() == 1) later = m; }
            LiveTests.check(later != first && MechanicsQaTests.count(later, "You", "hand", "Tear Asunder") == 1, "and it stays in hand (" + pick + ")");
        }
    }

    private static boolean lastOppBattlefieldHasNo(JsonObject m, String name) {
        for (JsonElement p : m.getAsJsonObject("state").getAsJsonArray("players"))
            if ("Opponent".equals(ScriptPolicy.str(p.getAsJsonObject(), "name")))
                for (JsonElement c : p.getAsJsonObject().getAsJsonArray("battlefield")) if (name.equals(ScriptPolicy.str(c.getAsJsonObject(), "name"))) return false;
        return true;
    }

    static void modalAnswers() throws Exception {
        for (String[] c : new String[][] {{"answer-cryptic.state", "Cryptic Command"}, {"answer-charm.state", "Archmage's Charm"}, {"answer-snake.state", "Mystic Snake"}}) {
            MechanicsQaTests.Recorder you = seat(null);
            MechanicsQaTests.Recorder opp = MechanicsQaTests.rec("{'kind':'priority','pick':'Cast Craterhoof Behemoth'}", "{'concede':true,'if':{'turn':3}}");
            MechanicsQaTests.play(c[0], false, null, null, you, opp, 60);
            JsonObject d = stopDuring(you, "Craterhoof Behemoth");
            System.out.println("  " + c[1] + ": " + (d == null ? null : ScriptPolicy.str(d, "stop")));
            LiveTests.check(d != null && ScriptPolicy.str(d, "stop").contains(c[1]), c[1] + " gets a window against Craterhoof Behemoth: " + (d == null ? null : ScriptPolicy.str(d, "stop")));
        }
        MechanicsQaTests.Recorder you = seat(null);
        MechanicsQaTests.Recorder opp = MechanicsQaTests.rec("{'kind':'priority','pick':'Cast Memnite'}", "{'kind':'priority','pick':'Cast Giant Growth'}", "{'kind':'target','pick':'Grizzly Bears'}", "{'concede':true,'if':{'turn':3}}");
        MechanicsQaTests.play("answer-redirect.state", false, null, null, you, opp, 60);
        JsonObject memnite = null, growth = null;   // by the stop's own words: "Opponent's Memnite is on the stack: ..."
        synchronized (you.received()) {
            for (JsonObject m : you.received()) {
                String st = ScriptPolicy.str(m, "stop");
                if (st.contains("Memnite")) memnite = m;
                if (st.contains("Giant Growth")) growth = m;
            }
        }
        LiveTests.check(saw(you, "Resolved: Memnite") || saw(you, "Memnite"), "Memnite was cast");
        System.out.println("  redirect: Memnite " + (memnite == null ? null : ScriptPolicy.str(memnite, "stop")) + " / Giant Growth " + (growth == null ? null : ScriptPolicy.str(growth, "stop")));
        LiveTests.check(memnite == null, "Memnite (no targets): no stop for Deflecting Swat or Spellskite: " + (memnite == null ? null : ScriptPolicy.str(memnite, "stop")));
        LiveTests.check(growth != null, "Giant Growth on a creature: a window to redirect it");
    }

    private static final class MyLife {
        static int of(JsonObject d) {
            for (JsonElement p : d.getAsJsonObject("state").getAsJsonArray("players"))
                if ("You".equals(ScriptPolicy.str(p.getAsJsonObject(), "name"))) return p.getAsJsonObject().get("life").getAsInt();
            return -1;
        }
    }

    private static List<LiveGame.Seat> aiSeats() {
        return new ArrayList<>(List.of(new LiveGame.Seat("A", "mono-green.dck", null), new LiveGame.Seat("B", "mono-red.dck", null)));
    }

    static void journalsReleased() throws Exception {
        LiveTests.check(UndoSupport.openJournalGames() == 0, "nothing left over from earlier games: " + UndoSupport.openJournalGames());
        // 1. an all-AI game that hits its time limit (1 s; these boards and lives last longer)
        List<String> slow = new ArrayList<>(java.nio.file.Files.readAllLines(LiveTests.bridge.resolve("scenarios").resolve("table-undo.state")));
        slow.removeIf(l -> l.matches("p[01](life|library|hand)=.*"));
        slow.add("p0library=" + String.join(";", java.util.Collections.nCopies(3000, "Forest")));
        slow.add("p1library=" + String.join(";", java.util.Collections.nCopies(3000, "Mountain")));
        slow.add("p0life=2000000");
        slow.add("p1life=2000000");
        int[] during = { -1 };
        Thread look = new Thread(() -> { try { Thread.sleep(900); } catch (InterruptedException e) { return; } during[0] = UndoSupport.openJournalGames(); });
        look.start();
        JsonObject t = LiveGame.play(LiveTests.decksDir(), aiSeats(), 5, slow, forge.game.GameType.Constructed, 0, 1);
        look.join();
        System.out.println("  timed out=" + t.get("timedOut") + ", journals during " + during[0] + ", after " + UndoSupport.openJournalGames());
        LiveTests.check(timedOut(t), "the all-AI game timed out");
        LiveTests.check(during[0] == 0 && UndoSupport.openJournalGames() == 0, "an all-AI game keeps no journals, during or after: " + during[0] + " / " + UndoSupport.openJournalGames());
        // 2. an all-AI game that is cancelled
        Throwable[] ended = { null };
        Thread c = new Thread(() -> { try { LiveGame.play(LiveTests.decksDir(), aiSeats(), 5, slow, forge.game.GameType.Constructed, 0, 60); } catch (Throwable e) { ended[0] = e; } });
        c.start();
        Thread.sleep(1500);
        c.interrupt();
        c.join(70000);
        System.out.println("  cancelled: " + ended[0] + ", journals after " + UndoSupport.openJournalGames());
        LiveTests.check(ended[0] instanceof InterruptedException && UndoSupport.openJournalGames() == 0, "a cancelled game leaves no journals: " + ended[0] + " / " + UndoSupport.openJournalGames());
        // 3. a practice game with a person in it whose engine fails (its stack is taken away)
        int[] open = { -1 };
        forge.game.Game[] broken = { null };
        Channel[] ch = { null };
        ScriptPolicy you = new ScriptPolicy(List.of()) {
            @Override
            protected JsonObject decide(JsonObject d) {
                if ("priority".equals(str(d, "kind")) && broken[0] == null) {
                    broken[0] = Decider.forChannel(ch[0]).game();
                    open[0] = UndoSupport.openJournalGames();
                    try {
                        java.lang.reflect.Field f = forge.game.Game.class.getDeclaredField("stack");
                        f.setAccessible(true);
                        f.set(broken[0], null);
                    } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
                }
                return super.decide(d);
            }
        };
        ch[0] = LiveTests.connect(you);
        List<LiveGame.Seat> seats = new ArrayList<>();
        seats.add(new LiveGame.Seat("You", "mono-green.dck", ch[0]));
        seats.add(new LiveGame.Seat(SandboxSupport.DUMMY_NAME, SandboxSupport.DUMMY_DECK, null, SandboxSupport.dummyDeck(false)));
        Throwable failed = null;
        try { LiveGame.play(LiveTests.decksDir(), seats, 42, java.nio.file.Files.readAllLines(LiveTests.bridge.resolve("scenarios").resolve("table-undo.state"))); }
        catch (Throwable e) { failed = e; }
        System.out.println("  engine failure: " + failed + ", journals during " + open[0] + ", after " + UndoSupport.openJournalGames() + ", practice kept " + SandboxSupport.isPractice(broken[0]));
        LiveTests.check(failed instanceof java.util.concurrent.ExecutionException, "the engine failed: " + failed);
        LiveTests.check(open[0] == 1, "the seated game had its journals: " + open[0]);
        LiveTests.check(UndoSupport.openJournalGames() == 0 && !SandboxSupport.isPractice(broken[0]), "and nothing is kept after the failure");
    }

    static void offeringAffordable() throws Exception {
        Boolean yes = castable("offering-hellkite.state", "Blast-Furnace Hellkite"), one = castable("offering-short.state", "Blast-Furnace Hellkite"),
                own = castable("offering-own-mana.state", "Blast-Furnace Hellkite");
        System.out.println("  Hellkite: Battlesphere and two Mountains " + yes + ", one Mountain " + one + ", Thran Dynamo and four Mountains " + own);
        LiveTests.check(Boolean.TRUE.equals(yes), "Battlesphere offered, two Mountains: castable: " + yes);
        LiveTests.check(!Boolean.TRUE.equals(one), "one Mountain: not castable: " + one);
        LiveTests.check(!Boolean.TRUE.equals(own), "the offered Dynamo can't pay for itself: not castable: " + own);
        MechanicsQaTests.Recorder r = seat(null, "{'kind':'priority','pick':'Cast Blast-Furnace Hellkite'}", "{'kind':'choose','pick':['Offering']}", "{'kind':'select','pick':'Myr Battlesphere'}",
                "{'kind':'payMana','pick':'Auto'}", "{'concede':true,'if':{'turn':2}}");
        MechanicsQaTests.play("offering-hellkite.state", false, null, null, r, null, 30);
        LiveTests.check(MechanicsQaTests.count(MechanicsQaTests.last(r), "You", "battlefield", "Blast-Furnace Hellkite") == 1, "and the cast really works");
    }

    private static List<String> undoBoard(String hand, String bf) {
        return List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true", "p0life=20", "p1life=20", "p0hand=" + hand, "p1hand=", "p0battlefield=" + bf,
                "p1battlefield=Plains", "p0library=Forest;Forest;Forest;Forest;Forest;Forest;Forest;Forest", "p1library=Plains;Plains;Plains;Plains;Plains;Plains;Plains;Plains");
    }

    /** The "undo" field of the first priority question after you chose this option (colour questions are answered with the first colour). */
    private static JsonObject undoAfter(List<String> board, String pick, boolean secondPerson) throws Exception {
        return undoAfter(board, pick, null, secondPerson);
    }

    /** The same, but only once a question with these words was asked (null: none needed); null when it never was. */
    private static JsonObject undoAfter(List<String> board, String pick, String asked, boolean secondPerson) throws Exception {
        JsonObject[] out = { null };
        boolean[] done = { false }, seen = { asked == null };
        BoardsQaTests.Bot you = new BoardsQaTests.Bot(d -> {
            if (!BoardsQaTests.is(d, "priority")) {
                if (done[0] && !seen[0]) seen[0] = ScriptPolicy.str(d, "prompt").toLowerCase().contains(asked);
                return null;
            }
            if (done[0] && !seen[0]) return null;   // the spell or its trigger still has to resolve
            if (done[0]) { if (out[0] == null) out[0] = d.getAsJsonObject("undo"); return BoardsQaTests.concede(); }
            int id = BoardsQaTests.opt(d, pick);
            if (id < 0) return null;
            done[0] = true;
            return BoardsQaTests.pick(d, id);
        });
        you.smartStops = true;
        BoardsQaTests.Bot opp = secondPerson ? new BoardsQaTests.Bot(d -> null) : null;
        BoardsQaTests.play(board, 30, new BoardsQaTests.S("You", you), new BoardsQaTests.S("Opponent", opp));
        return out[0];
    }

    static void undoLandColours() throws Exception {
        JsonObject mana = undoAfter(undoBoard("Lightning Bolt", "Mana Confluence"), "Tap for mana: Mana Confluence", true);
        JsonObject isle = undoAfter(undoBoard("Thriving Isle;Forest", "Forest"), "Play Thriving Isle", true);
        JsonObject turf = undoAfter(undoBoard("Gruul Turf;Lightning Bolt", "Mountain;Forest;Mountain"), "Play Gruul Turf", false);
        System.out.println("  second person at the table: Mana Confluence " + mana + "; Thriving Isle " + isle);
        System.out.println("  Gruul Turf after its trigger: " + turf);
        LiveTests.check(mana != null && mana.get("can").getAsBoolean(), "tapping Mana Confluence can be undone with another person at the table: " + mana);
        LiveTests.check(isle != null && isle.get("can").getAsBoolean(), "playing Thriving Isle can be undone with another person at the table: " + isle);
        LiveTests.check(turf != null && !turf.get("can").getAsBoolean() && ScriptPolicy.str(turf, "why").contains("after you played Gruul Turf"), "Gruul Turf says why it can't be taken back: " + turf);
        // J-5: a creature type chosen as the land enters
        for (String land : List.of("Cavern of Souls", "Unclaimed Territory", "Secluded Courtyard")) {
            JsonObject typed = undoAfter(undoBoard(land + ";Forest", "Forest"), "Play " + land, "creature type", true);
            System.out.println("  second person at the table: " + land + " " + typed);
            LiveTests.check(typed != null && typed.get("can").getAsBoolean(), "playing " + land + " can be undone with another person at the table: " + typed);
        }
        // the opposite: a creature's trigger that chooses a type can't be taken back
        JsonObject trigger = undoAfter(undoBoard("Selfless Safewright;Llanowar Elves", "Forest;Forest;Forest;Forest;Forest;Forest"), "Cast Selfless Safewright", "creature type", true);
        System.out.println("  Selfless Safewright after its trigger: " + trigger);
        LiveTests.check(trigger != null && !trigger.get("can").getAsBoolean() && !ScriptPolicy.str(trigger, "why").startsWith("A new step"), "a resolved trigger that chose a type stays: " + trigger);
    }

    /** Concede at the first question of one of these kinds after choosing `pick`; {result, gameOver messages, where, ms}. */
    private static Object[] concedeAt(List<String> board, int seats, String pick, ScriptPolicy third, String... kinds) throws Exception {
        java.util.Set<Long> before = threadIds();
        boolean[] cast = { pick == null };
        String[] at = { "never asked" };
        int[] overs = { 0 };
        BoardsQaTests.Bot you = new BoardsQaTests.Bot(d -> {
            if (cast[0] && List.of(kinds).contains(ScriptPolicy.str(d, "kind"))) { at[0] = ScriptPolicy.str(d, "kind") + ": " + ScriptPolicy.str(d, "prompt").replace("\n", " "); return BoardsQaTests.concede(); }
            int id = BoardsQaTests.is(d, "priority") && !cast[0] ? BoardsQaTests.opt(d, pick) : -1;
            if (id >= 0) { cast[0] = true; return BoardsQaTests.pick(d, id); }
            return null;
        }) {
            @Override
            public synchronized JsonObject onMessage(JsonObject m) { if ("gameOver".equals(str(m, "type"))) overs[0]++; return super.onMessage(m); }
        };
        long t0 = System.currentTimeMillis();
        JsonObject[] r = { null };
        Throwable[] err = { null };
        Thread g = new Thread(() -> {
            try {
                r[0] = seats == 0 ? team(board, 40, you, null, third, null)
                        : seats == 4 ? BoardsQaTests.play(board, 40, new BoardsQaTests.S("You", you), new BoardsQaTests.S("Ashling", null), new BoardsQaTests.S("Brannoc", null), new BoardsQaTests.S("Corvina", null))
                        : BoardsQaTests.play(board, 40, new BoardsQaTests.S("You", you), new BoardsQaTests.S("Opponent", (BoardsQaTests.Bot) third));
            } catch (Throwable e) { err[0] = e; }
        }, "concede-test");
        g.setDaemon(true);
        g.start();
        g.join(15000);   // a hung game thread must not hold the run
        long ms = System.currentTimeMillis() - t0;
        Thread.sleep(200);
        String left = gameStillRuns(before, 5000);
        return new Object[] { g.isAlive() || left != null ? null : r[0], overs[0], at[0] + (left == null ? "" : left), ms, err[0] };
    }

    private static java.util.Set<Long> threadIds() {
        java.util.Set<Long> ids = new java.util.HashSet<>();
        for (Thread t : Thread.getAllStackTraces().keySet()) ids.add(t.getId());
        return ids;
    }

    /** The menu answers again after 3 seconds even when the game never ends, so look at the thread itself: null when no game started since still runs. */
    private static String gameStillRuns(java.util.Set<Long> before, long waitMs) throws Exception {
        long until = System.currentTimeMillis() + waitMs;
        while (true) {
            String found = null;
            for (Map.Entry<Thread, StackTraceElement[]> e : Thread.getAllStackTraces().entrySet())
                if (!before.contains(e.getKey().getId()) && e.getKey().getName().startsWith("Game-live") && e.getKey().isAlive())
                    found = " [the game thread still runs: " + e.getKey().getState() + ", " + e.getValue().length + " calls deep]";
            if (found == null || System.currentTimeMillis() > until) return found;
            Thread.sleep(100);
        }
    }

    /**
     * Leave at Lightning Bolt's target without conceding: "leave" and "race" through the app's own stop switch (race: in the instant
     * before the question arrives), "gone" with the connection cut. seats: 2, 4 (everyone for themselves) or 0 (Team battle). Null when the game really ends.
     */
    private static String leaveAt(int seats, String way) throws Exception {
        List<String> board = teamBoard("p0hand=Lightning Bolt", "p0battlefield=Mountain", "p1battlefield=Hill Giant", "p2battlefield=Hill Giant", "p3battlefield=Swamp");
        if (seats == 2) board.removeIf(l -> l.startsWith("p2") || l.startsWith("p3"));
        QueueChannel[] pair = QueueChannel.pair();
        Class<?> k = Class.forName("mtgar.bridge.AppServer$StoppableChannel");
        java.lang.reflect.Constructor<?> make = k.getDeclaredConstructor(Channel.class);
        make.setAccessible(true);
        java.lang.reflect.Method stopNow = k.getDeclaredMethod("stopNow");
        stopNow.setAccessible(true);
        Channel app = (Channel) make.newInstance(pair[0]);
        String[] at = { null };
        boolean[] cast = { false };
        Runnable stop = () -> { try { stopNow.invoke(app); } catch (Exception e) { at[0] = "the stop failed: " + e; } };
        Channel seat = way.equals("gone") ? pair[0] : !way.equals("race") ? app : new Channel() {
            @Override
            public void send(JsonObject m) {
                if (at[0] == null && cast[0] && "target".equals(ScriptPolicy.str(m, "kind"))) { at[0] = "just before the target"; stop.run(); }
                app.send(m);
            }
            @Override
            public JsonObject receive() { return app.receive(); }
        };
        BoardsQaTests.Bot you = new BoardsQaTests.Bot(d -> {
            int id = BoardsQaTests.is(d, "priority") && !cast[0] ? BoardsQaTests.opt(d, "Cast Lightning Bolt") : -1;
            if (id < 0) return null;
            cast[0] = true;
            return BoardsQaTests.pick(d, id);
        });
        Thread client = new Thread(() -> {
            JsonObject m;
            while ((m = pair[1].receive()) != null) {
                if (at[0] == null && cast[0] && "target".equals(ScriptPolicy.str(m, "kind")) && !way.equals("race")) {
                    at[0] = "target";
                    if (way.equals("gone")) for (int i = 0; i < 1000; i++) pair[1].close();   // each answer it asks for from now on: nobody there
                    else stop.run();
                    continue;
                }
                if (at[0] != null) continue;
                JsonObject r = you.onMessage(m);
                if (r != null) pair[1].send(r);
            }
        }, "leave-client");
        client.setDaemon(true);
        client.start();
        String[] names = { "You", seats == 0 ? "Ally" : "Ashling", "Rival1", "Rival2" };
        List<LiveGame.Seat> ss = new ArrayList<>();
        for (int i = 0; i < (seats == 2 ? 2 : 4); i++) {
            forge.deck.Deck d = forge.deck.io.DeckSerializer.fromFile(LiveGame.deckFile(LiveTests.decksDir(), i < 2 ? "mono-green.dck" : "mono-red.dck"));
            ss.add(new LiveGame.Seat(names[i], d.getName(), i == 0 ? seat : null, d));
        }
        java.util.Set<Long> before = threadIds();
        JsonObject[] out = { null };
        Throwable[] err = { null };
        // without the switch a four-player game goes on between the others: the 10-second limit ends that one
        Thread g = new Thread(() -> {
            try { out[0] = LiveGame.play(".", ss, 7, board, forge.game.GameType.Constructed, 0, 10, Shortcuts.Options.OFF, AiStyles.Setup.NONE, seats == 0 ? TEAM : Formats.Spec.CONSTRUCTED); }
            catch (Throwable e) { err[0] = e; }
        }, "leave-test");
        g.setDaemon(true);
        long t0 = System.currentTimeMillis();
        g.start();
        g.join(16000);
        long ms = System.currentTimeMillis() - t0;
        String left = gameStillRuns(before, 5000);
        String what = (seats == 0 ? "Team battle" : seats == 4 ? "four players" : "two players") + ", " + way + " at Lightning Bolt's target";
        System.out.println("  " + what + ": left at [" + at[0] + "], " + (out[0] == null ? "NO END" : "ended, turn " + out[0].get("turns") + ", time limit " + out[0].get("timedOut")) + ", " + ms + " ms" + (left == null ? "" : left) + (err[0] == null ? "" : ", " + err[0]));
        if (at[0] == null || at[0].startsWith("the stop failed")) return what + ": never left at the question (" + at[0] + ")";
        if (err[0] != null) return what + ": " + err[0];
        if (out[0] == null || left != null) return what + ": the game doesn't end" + (left == null ? "" : left);
        // only the four-player game without you may still be running when the limit comes, and then it must have moved on
        if (timedOut(out[0]) && !(seats == 4 && way.equals("gone") && out[0].get("turns").getAsInt() > 1)) return what + ": only the time limit ended it";
        return null;
    }

    static void concedeEndsGame() throws Exception {
        List<String> bad = new ArrayList<>();
        java.util.function.BiConsumer<String, Object[]> see = (what, c) -> {
            JsonObject r = (JsonObject) c[0];
            System.out.println("  " + what + ": conceded at [" + c[2] + "], " + (r == null ? "NO END" : "winner " + r.get("winner") + ", eliminated " + r.get("eliminated")) + ", end screens " + c[1] + ", " + c[3] + " ms" + (c[4] == null ? "" : ", " + c[4]));
            if (r == null || timedOut(r) || c[4] != null) bad.add(what + ": the game doesn't end");
            else if (!Integer.valueOf(1).equals(c[1])) bad.add(what + ": " + c[1] + " end screens");
            else if (!r.toString().contains("\"player\":\"You\",\"reason\":\"Conceded\"")) bad.add(what + ": not recorded as your concession: " + r.get("eliminated"));
            else if (((String) c[2]).equals("never asked")) bad.add(what + ": never got to the question");
            // a cancelled cast once went back to before the concession: the game went on, and you even "won" it
            else if (!r.has("winner") || r.get("winner").isJsonNull() || r.get("winner").getAsString().equals("You") || (what.startsWith("Team") && r.get("winner").getAsString().equals("Ally"))) bad.add(what + ": you conceded, and the winner is " + r.get("winner"));
            else if (!what.startsWith("four") && r.get("turns").getAsInt() > 1) bad.add(what + ": the game went on to turn " + r.get("turns"));
        };
        // every way to be asked something: what differs is the Forge input behind it, so one kind passing says little about the others
        BoardsQaTests.Bot attacker = new BoardsQaTests.Bot(d -> {
            if (!BoardsQaTests.is(d, "attack")) return null;
            int id = BoardsQaTests.opt(d, "Hill Giant");
            return id < 0 ? null : BoardsQaTests.pick(d, id);
        });
        Object[][] asks = {   // what, your hand, your battlefield, what you choose first (null: nothing), the kinds of question to concede at
                { "a target (Lightning Bolt)", "Lightning Bolt", "Mountain", "Cast Lightning Bolt", new String[] { "target" } },
                { "crewing (Smuggler's Copter)", "", "Smuggler's Copter;Grizzly Bears;Mountain", "Crew", new String[] { "select", "choose" } },
                { "a payment (Grizzly Bears)", "Grizzly Bears", "Forest;Forest;Mountain", "Cast Grizzly Bears", new String[] { "payMana" } },
                { "a discard (Faithless Looting)", "Faithless Looting;Plains;Plains", "Mountain", "Cast Faithless Looting", new String[] { "select", "choose" } },
                { "a card from the library (Demonic Tutor)", "Demonic Tutor", "Swamp;Swamp", "Cast Demonic Tutor", new String[] { "choose", "select" } },
                { "an order (Index)", "Index", "Island", "Cast Index", new String[] { "order", "choose", "select" } },
                { "a yes/no (Farhaven Elf)", "Farhaven Elf", "Forest;Forest;Forest", "Cast Farhaven Elf", new String[] { "confirm" } },
                { "a number (Blaze's X)", "Blaze", "Mountain;Mountain;Mountain;Mountain", "Cast Blaze", new String[] { "number", "choose" } },
                { "the attack", "", "Grizzly Bears;Mountain", null, new String[] { "attack" } },
                { "the block", "", "Grizzly Bears;Mountain", null, new String[] { "block" } },
                { "priority", "Lightning Bolt", "Mountain", null, new String[] { "priority" } } };
        int hung = 0;
        for (Object[] a : asks) for (int seats : new int[] { 0, 4, 2 }) {
            boolean team = seats == 0;
            if (hung >= 3) { bad.add("stopped after three games that didn't end"); break; }
            boolean block = a[0].equals("the block");
            if (block && seats == 4) continue;   // whom the attacker goes for isn't scripted there
            List<String> board = teamBoard("activeplayer=" + (block ? team ? "p2" : "p1" : "p0"), "p0hand=" + a[1], "p0battlefield=" + a[2],
                    "p1battlefield=" + (seats == 2 ? "Hill Giant" : "Plains"), "p2battlefield=Hill Giant", "p3battlefield=Swamp");
            if (seats == 2) board.removeIf(l -> l.startsWith("p2") || l.startsWith("p3"));
            Object[] r = concedeAt(board, seats, (String) a[3], block ? attacker : null, (String[]) a[4]);
            if (r[0] == null) hung++;
            see.accept((team ? "Team battle, " : seats == 4 ? "four players, " : "two players, ") + a[0], r);
        }
        if (hung == 0) {
            BoardsQaTests.Bot rival = new BoardsQaTests.Bot(d -> BoardsQaTests.is(d, "priority") && BoardsQaTests.opt(d, "Cast Hill Giant") >= 0 ? BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Cast Hill Giant")) : null);
            see.accept("Team battle, Counterspell's target", concedeAt(teamBoard("activeplayer=p2", "p0hand=Counterspell", "p0battlefield=Island;Island", "p1battlefield=Plains", "p2hand=Hill Giant", "p2battlefield=Mountain;Mountain;Mountain;Mountain", "p3battlefield=Swamp"),
                    0, "Cast Counterspell", rival, "target", "choose", "select"));
        }
        // leaving the table or losing the connection isn't a concession the person typed: the stopped seat ends the game itself
        for (int seats : new int[] { 0, 4, 2 }) for (String way : new String[] { "leave", "race", "gone" }) {
            if (hung >= 3) break;
            String wrong = leaveAt(seats, way);
            if (wrong != null) { bad.add(wrong); hung++; }
        }
        // the game is ended from outside (a time limit, the watchdog) while Forked Bolt has one of its targets: the prompt is still open
        boolean[] cast = { false }, ended = { false };
        java.util.Set<Long> before = threadIds();
        BoardsQaTests.Bot[] me = { null };
        me[0] = new BoardsQaTests.Bot(d -> {
            if (cast[0] && !ended[0] && BoardsQaTests.is(d, "target")) {
                ended[0] = true;
                Decider.forChannel(me[0].server).game().setGameOver(forge.game.GameEndReason.Draw);
                return BoardsQaTests.pick(d, BoardsQaTests.opt(d, "Grizzly Bears"));
            }
            int id = BoardsQaTests.is(d, "priority") && !cast[0] ? BoardsQaTests.opt(d, "Cast Forked Bolt") : -1;
            if (id >= 0) { cast[0] = true; return BoardsQaTests.pick(d, id); }
            return null;
        });
        JsonObject[] out = { null };
        Thread og = new Thread(() -> {
            try {
                out[0] = BoardsQaTests.play(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "p0life=20", "p1life=20", "p0hand=Forked Bolt", "p1hand=", "p0battlefield=Mountain", "p1battlefield=Grizzly Bears;Hill Giant",
                        "p0library=Mountain;Mountain;Mountain;Mountain", "p1library=Plains;Plains;Plains;Plains"), 40, new BoardsQaTests.S("You", me[0]), new BoardsQaTests.S("Opponent", null));
            } catch (Exception e) { System.out.println("  " + e); }
        }, "ended-from-outside");
        og.setDaemon(true);
        og.start();
        og.join(25000);
        System.out.println("  ended from outside at Forked Bolt's targets: reached " + ended[0] + ", " + (out[0] == null ? "NO END" : "draw " + out[0].get("draw")));
        if (!ended[0] || out[0] == null || gameStillRuns(before, 5000) != null) bad.add("ended from outside with a target prompt open: the game doesn't end");
        LiveTests.check(bad.isEmpty(), String.join("; ", bad));
        // a new game starts and ends normally afterwards
        JsonObject again = team(teamBoard("p0battlefield=Mountain", "p1battlefield=Plains", "p2battlefield=Mountain", "p3battlefield=Swamp"), 40, new BoardsQaTests.Bot(d -> BoardsQaTests.is(d, "priority") ? BoardsQaTests.concede() : null));
        LiveTests.check(!timedOut(again) && again.toString().contains("Conceded"), "and the next game runs normally");
    }
}
