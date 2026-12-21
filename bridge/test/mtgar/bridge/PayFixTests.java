// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.LiveTests.check;

import java.nio.file.Files;

import com.google.gson.JsonObject;

import forge.ai.ComputerUtilMana;
import forge.ai.PlayerControllerAi;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Payability audit 0.2.4 (reports/audit-0.2.4/payability/REPORT.md): the answers the table gives besides "can I pay this"
 * itself, each checked against what the board really pays. Scenarios: bridge/scenarios/payfix-*.state.
 * N1 "needs N more" counted lands of the wrong colour and mana that can't pay the spell; X1 / X2 the X maximum missed
 * chained Signets / counted Jegantha's mana (it can't pay generic costs); F an X spell glowed when X = 1 was not payable;
 * R1 / R3 / R4 "End my turn automatically" judged by the printed cost and colours alone.
 */
final class PayFixTests {
    private PayFixTests() {}

    /** N1: Casualties of War {2}{B}{B}{G}{G} with three Islands and a Forest: two black and one green are missing. */
    static void needsColours() throws Exception {
        ChainManaTests.Run r = ChainManaTests.run("payfix-needs-colours.state", false, "Cast Casualties of War", false, "auto", 0, null);
        System.out.println("  " + ChainManaTests.describe(r));
        check("Not enough mana (needs 3 more; no untapped source of yours makes black)".equals(r.cmdWhy), "needs 3 more (was 2): " + r.cmdWhy);
    }

    /** N1: Rip Apart {R}{W} with only Plaza of Heroes (any colour for legendary spells only, else {C}): needs 2 more, not 1. */
    static void needsRestricted() throws Exception {
        ChainManaTests.Run r = ChainManaTests.run("payfix-needs-restricted.state", false, "Cast Rip Apart", false, "auto", 0, null);
        System.out.println("  " + ChainManaTests.describe(r));
        check(r.cmdWhy != null && r.cmdWhy.startsWith("Not enough mana (needs 2 more"), "needs 2 more (was 1): " + r.cmdWhy);
    }

    /** "Needs N" too high: Darksteel Ingot {3} with Darkwater Catacombs and Simic Signet: one more mana starts the chain. */
    static void needsChainStart() throws Exception {
        ChainManaTests.Run r = ChainManaTests.run("payfix-needs-chain-start.state", false, "Cast Darksteel Ingot", false, "auto", 0, null);
        System.out.println("  " + ChainManaTests.describe(r));
        check("Not enough mana (needs 1 more)".equals(r.cmdWhy), "needs 1 more (was 3): " + r.cmdWhy);
    }

    /** X1: Earthquake {X}{R} with Swamp, Orzhov Signet, Boros Signet: Swamp pays Orzhov, its W pays Boros: X = 2, and Auto pays it. */
    static void xMaxSignets() throws Exception {
        // Earthquake for 2 hits each player: the opponent at 18 (the state with the three sources tapped is not always sent)
        ChainManaTests.Run r = ChainManaTests.run("payfix-xmax-signets.state", false, "Cast Earthquake", true, "auto", 2,
                m -> { JsonObject o = LiveTests.playerIn(m, "Opponent"); return o != null && o.has("life") && o.get("life").getAsInt() == 18; });
        ChainManaTests.print(r);
        if (!r.done) for (String n : r.notes) System.out.println("    note: " + (n.length() > 300 ? n.substring(0, 300) : n));
        check(r.affordableMax != null && r.affordableMax == 2, "X up to 2 (was 1): " + r.affordableMax);
        check(r.done, "Auto paid X = 2 through the two Signets");
    }

    /**
     * X2: Springleaf Parade {X}{G}{G} with three Forests and Jegantha ({T}: Add {W}{U}{B}{R}{G}, can't pay generic costs):
     * X is at most 2 (one G from Jegantha, one from a Forest, two Forests for X). It offered 6. CastBack.payableAt (the
     * generic-mana bound, then ChainPay, which honours the restriction) gives exactly 2.
     */
    static void xMaxJegantha() throws Exception {
        ChainManaTests.Run r = ChainManaTests.run("payfix-xmax-jegantha.state", false, "Cast Springleaf Parade", true, "auto", 0, null);
        System.out.println("  " + ChainManaTests.describe(r));
        check(r.affordableMax != null && r.affordableMax == 2, "X up to 2 (was 6): " + r.affordableMax);
    }

    /** Forge's "yes" with Jegantha's mana (can't pay generic): Kindred Summons {5}{G}{G} does not glow, Divination still does. */
    static void jeganthaNoGlow() throws Exception {
        ChainManaTests.Run r = ChainManaTests.run("payfix-jegantha-forge-yes.state", false, "Cast Kindred Summons", false, "auto", 0, null);
        System.out.println("  " + ChainManaTests.describe(r));
        check(r.option != null && !CastableTests.affordable(r.option), "Kindred Summons does not glow");
        check(r.option != null && ScriptPolicy.str(r.option, "reason").startsWith("Not enough mana"), "it says why: " + (r.option == null ? null : ScriptPolicy.str(r.option, "reason")));
        ChainManaTests.Run d = ChainManaTests.run("payfix-jegantha-forge-yes.state", false, "Cast Divination", false, "auto", 0, null);
        check(d.option != null && CastableTests.affordable(d.option), "Divination ({2}{U}: Jegantha's {U} + two Swamps) still glows");
    }

    /** F: Fireball {X}{R} with two Mountains against Sphere of Resistance: X = 1 costs 3, so it does not glow. */
    static void xSpellNoGlow() throws Exception {
        ChainManaTests.Run r = ChainManaTests.run("payfix-xspell-sphere.state", false, "Cast Fireball", false, "auto", 0, null);
        System.out.println("  " + ChainManaTests.describe(r));
        check(r.option != null && !CastableTests.affordable(r.option), "Fireball does not glow (X = 1 is not payable)");
    }

    /** R3: Inexorable Tide {3}{U}{U} with one Island: "End my turn automatically" does not stop for it. */
    static void realPlayWaits() throws Exception {
        autoEnd("payfix-realplay-waits.state", "Cast Inexorable Tide", false);
    }

    /** R1: Divination {2}{U} with three Islands against Sphere of Resistance (it costs 4): no stop either. */
    static void realPlaySphere() throws Exception {
        autoEnd("payfix-realplay-sphere.state", "Cast Divination", false);
    }

    /** R4 (unit): with a reducer (Jace's Sanctum) Divination costs {1}{U}: two Islands are a real play even if Forge said no. */
    static void realPlayReducer() throws Exception {
        boolean[] real = { false, true };
        onGameThread(() -> {
            real[0] = realPlay("Divination", "Island;Island;Jace's Sanctum");
            real[1] = realPlay("Divination", "Island;Island");
        });
        System.out.println("  realPlay with Jace's Sanctum: " + real[0] + ", without: " + real[1]);
        check(real[0], "Divination with two Islands and Jace's Sanctum is a real play (was skipped: printed 3 > 2)");
        check(!real[1], "without the Sanctum it is not");
    }

    /**
     * X2 / F9 (unit): Jegantha's mana can't pay generic costs. Kindred Summons {5}{G}{G} with Forest, Selvala (sick) and
     * Jegantha: Forge's test says yes; CastBack.forgeYesButNot (for BridgeController's glow) says that yes is wrong. With
     * five more Forests it is really payable and forgeYesButNot stays out of the way.
     */
    static void jeganthaGeneric() throws Exception {
        boolean[] out = { false, true, false };
        onGameThread(() -> {
            Object[] res = board("Kindred Summons", "Forest;Jegantha, the Wellspring;Swamp;Swamp", "Hill Giant");
            Player p = (Player) res[1];
            SpellAbility sa = (SpellAbility) res[2];
            p.runWithController(() -> {
                out[0] = ComputerUtilMana.canPayManaCost(sa, p, 0, false);
                out[1] = CastBack.forgeYesButNot(p, sa, new ChainPay.Board[] { null });
            }, new PlayerControllerAi(p.getGame(), p, p.getOriginalLobbyPlayer()));
            Object[] res2 = board("Kindred Summons", "Forest;Jegantha, the Wellspring;Swamp;Swamp;Swamp;Swamp;Swamp", "Hill Giant");
            Player p2 = (Player) res2[1];
            SpellAbility sa2 = (SpellAbility) res2[2];
            p2.runWithController(() -> out[2] = CastBack.forgeYesButNot(p2, sa2, new ChainPay.Board[] { null }),
                    new PlayerControllerAi(p2.getGame(), p2, p2.getOriginalLobbyPlayer()));
        });
        System.out.println("  Forge says payable: " + out[0] + ", forgeYesButNot: " + out[1] + ", with five Swamps: " + out[2]);
        check(out[1], "Kindred Summons with Forest, two Swamps and Jegantha: Forge's yes is known wrong (2 generic sources for {5})");
        check(!out[2], "with five Swamps it is payable ({5} from the Swamps, {G}{G} from Forest and Jegantha)");
    }

    /** CastWhy.realPlay for the hand card, as if Forge had said it can't be paid (affordable = false). */
    private static boolean realPlay(String hand, String battlefield) {
        Object[] res = board(hand, battlefield, "Hill Giant");
        Player p = (Player) res[1];
        SpellAbility sa = (SpellAbility) res[2];
        boolean[] out = { false };
        p.runWithController(() -> out[0] = CastWhy.realPlay(sa, p, false, ComputerUtilMana.getAvailableManaEstimate(p, true)),
                new PlayerControllerAi(p.getGame(), p, p.getOriginalLobbyPlayer()));
        return out[0];
    }

    /** PayAudit's boards are built on a "Game" thread (GameState applies synchronously there). */
    private static void onGameThread(Runnable r) throws Exception {
        Throwable[] err = { null };
        Thread t = new Thread(() -> { try { r.run(); } catch (Throwable e) { err[0] = e; } }, "Game-PayFix");
        t.start();
        t.join();
        if (err[0] instanceof Exception e) throw e;
        if (err[0] instanceof Error e) throw e;
    }

    /** "End my turn automatically" with this board: stops = the main phase was asked. */
    private static void autoEnd(String state, String want, boolean stops) throws Exception {
        boolean old = ChainManaTests.AUTO_END;
        ChainManaTests.AUTO_END = true;
        try {
            ChainManaTests.Run r = ChainManaTests.run(state, false, want, false, "auto", 0, null);
            System.out.println("  " + ChainManaTests.describe(r) + " autoPassed=" + (r.autoPassed != null));
            check((r.firstPriority != null) == stops, stops ? "turn 1's main phase was asked" : "turn 1's main phase was not asked for nothing");
        } finally {
            ChainManaTests.AUTO_END = old;
        }
    }

    /**
     * P11: Midnight Clock's {2}{U} (it does not tap the Clock) with Plains, Talisman of Progress and the Clock's own
     * {T}: Add {U}. The table's answer (glow, Auto) and whether the player can really pay it: Auto, then by hand.
     */
    static void selfSourceClock() throws Exception {
        ChainManaTests.Run a = ChainManaTests.run("payfix-self-source-clock.state", false, "Activate Midnight Clock", true, "auto", 0,
                m -> counters(m, "Midnight Clock"));
        System.out.println("  auto: " + ChainManaTests.describe(a));
        ChainManaTests.print(a);
        ChainManaTests.Run h = ChainManaTests.run("payfix-self-source-clock.state", false, "Activate Midnight Clock", true, "manual", 0,
                m -> counters(m, "Midnight Clock"), "Midnight Clock", "Plains", "Talisman of Progress");
        System.out.println("  by hand: " + ChainManaTests.describe(h));
        ChainManaTests.print(h);
        check(a.option != null && CastableTests.affordable(a.option), "the Clock's ability is affordable");
        check(h.done, "paid by hand with the Clock's own mana: an hour counter on Midnight Clock");
        check(a.done, "Auto paid it");
    }

    /**
     * Resweep finding (fixed in ChainPay.check): an ability that taps its own source ({4},{T} of Rogue's Passage) with three
     * Islands is not payable (the Passage can't also tap for mana), but ChainPay counted the Passage's {C}: it glowed and the
     * payment then offered only Cancel.
     */
    static void chainPaySelfTap() throws Exception {
        ChainManaTests.Run r = ChainManaTests.run("payfix-chainpay-selftap.state", false, "Activate Rogue's Passage", true, "auto", 0, null);
        ChainManaTests.print(r);
        check(r.option != null && !CastableTests.affordable(r.option), "Rogue's Passage's {4},{T} with three Islands does not glow");
    }

    private static boolean counters(JsonObject m, String name) {
        JsonObject p = LiveTests.playerIn(m, "You");
        if (p == null) return false;
        for (var e : p.getAsJsonArray("battlefield")) {
            JsonObject c = e.getAsJsonObject();
            if (name.equals(ScriptPolicy.str(c, "name")) && c.has("counters") && c.get("counters").toString().toLowerCase().contains("hour")) return true;
        }
        return false;
    }

    /** A game with this hand / battlefield (PayAudit's board builder): {game, player, the first spell of the hand card}. */
    private static Object[] board(String hand, String battlefield, String oppBattlefield) {
        PayAudit.BoardSpec b = new PayAudit.BoardSpec();
        b.hand.clear(); b.bf.clear(); b.oppBf.clear();
        b.hand.add(hand);
        b.bf.addAll(java.util.List.of(battlefield.split(";")));
        b.oppBf.addAll(java.util.List.of(oppBattlefield.split(";")));
        b.commander = null;
        Game g = PayAudit.build(b);
        Player p = g.getPlayers().get(0);
        SpellAbility sa = null;
        for (Card c : p.getCardsIn(ZoneType.Hand)) if (c.getName().equals(hand)) {
            for (SpellAbility s : c.getSpellAbilities()) if (s.isSpell()) { sa = s; break; }
        }
        if (sa == null) throw new IllegalStateException("no spell " + hand);
        sa.setActivatingPlayer(p);
        return new Object[] { g, p, sa };
    }

    @SuppressWarnings("unused")
    private static boolean exists(String state) { return Files.exists(LiveTests.bridge.resolve("scenarios").resolve(state)); }
}
