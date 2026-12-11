// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import com.google.gson.JsonObject;

import forge.ai.ComputerUtilMana;
import forge.ai.PlayerControllerAi;
import forge.card.mana.ManaCost;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.cost.Cost;
import forge.game.cost.CostDecisionMakerBase;
import forge.game.cost.PaymentDecision;
import forge.game.mana.ManaCostBeingPaid;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * R18 undo (owner: "Can't cancel... there's no back button... I just want to back out"; casual play: "we untap all our
 * mana and retry"). Every question asked while YOU cast a spell or activate an ability at priority offers a way back that
 * takes the whole cast back: the card returns where it came from, everything tapped for it untaps, nothing is paid.
 *
 * Forge itself can take a cast back at any point before the cost is paid (PlaySpellAbility.playAbility: when choosing X,
 * the targets or the payment fails, GameActionUtil.rollbackAbility moves the card back and refunds what was paid, the same
 * path Forge's own Cancel buttons use). But some of its questions have no cancel answer: the multikicker / replicate /
 * squad count, a conspire / casualty / offspring yes-no, the optional-costs list (kicker, entwine, gift, buyback), a
 * charm's modes, delve and convoke. For those the bridge adds a "Cancel" option marked "castBack":true. Choosing it
 * answers Forge's question with the harmless "none / 0", and marks the cast as backed out (request()); from then on
 * BridgeController makes the very next step of the cast fail the way Forge's own Cancel does (X: null, targets: false, the
 * cost: a decision maker that refuses every part, the mana payment: false), so Forge rolls the cast back itself. Nothing
 * is ever paid after a back-out: the cost refusal comes before the first cost part.
 *
 * Only for casts started from a priority question (BridgeController.playChosenSpellAbility, never a free cast from an
 * effect, a trigger, or another player's spell): a question that has no way back says why instead ("backWhy").
 */
final class CastBack {
    /** The cast started at the priority question (outermost), or null. Game thread only. */
    private volatile SpellAbility cast;
    private volatile int castHostId = -1;
    private volatile String hint = null;
    private int depth = 0;
    /** The player chose "Cancel" (castBack) at a question that has no cancel of its own: fail the next step of the cast. */
    private volatile boolean pending = false;
    /** BridgeController is inside a Forge question that may carry the back option (optional costs, delve, modes...). */
    private volatile boolean here = false;
    /** BridgeController is inside Forge's mode question (for "backWhy" when it has no back). */
    private volatile boolean modes = false;

    /** BridgeController.playChosenSpellAbility: a cast / activation starts (nested calls only count depth). */
    void begin(SpellAbility sa) {
        if (depth++ > 0) return;
        pending = false;
        cast = sa;
        Card host = sa == null ? null : sa.getHostCard();
        castHostId = host == null ? -1 : host.getId();
        hint = hintFor(sa, host);
    }

    /** The cast / activation is over (played or taken back). */
    void end() {
        if (--depth > 0) return;
        depth = 0;
        cast = null;
        castHostId = -1;
        hint = null;
        pending = false;
        here = false;
        modes = false;
    }

    /** True while a cast started at priority is being set up (its questions may be backed out of). */
    boolean active() { return cast != null; }

    /** True once the player backed out: every further step of this cast fails. */
    boolean pending() { return pending && cast != null; }

    void request() { if (cast != null) pending = true; }

    /** May a question about this spell / ability offer the back option? (the cast itself, not a trigger or another card) */
    boolean offers(SpellAbility sa) {
        if (cast == null || pending) return false;
        if (sa == null) return true;
        if (sa.isTrigger() || sa.isWrapper()) return false;
        Card h = sa.getHostCard();
        return h != null && h.getId() == castHostId;
    }

    boolean here() { return here && cast != null && !pending; }
    void here(boolean on) { here = on; }
    boolean modes() { return modes; }
    void modes(boolean on) { modes = on; }

    /** Marks an option as the back option: {"button":"cancel","castBack":true,"backHint":"..."} (plain cancel when no cast). */
    JsonObject option(JsonObject base) {
        JsonObject o = base == null ? new JsonObject() : base.deepCopy();
        if (!o.has("button")) o.addProperty("button", "cancel");
        if (cast != null) {
            o.addProperty("castBack", true);
            if (hint != null) o.addProperty("backHint", hint);
        }
        return o;
    }

    /** "Cancel: Everflowing Chalice goes back to your hand. Nothing is paid; anything you tapped for it untaps." */
    static String hintFor(SpellAbility sa, Card host) {
        try {
            String name = host == null ? "it" : host.getName();
            if (sa != null && sa.isSpell()) {
                ZoneType z = host == null || host.getZone() == null ? null : host.getZone().getZoneType();
                String where = z == null ? "where it came from" : switch (z) {
                    case Hand -> "your hand";
                    case Command -> "the command zone";
                    case Graveyard -> "your graveyard";
                    case Exile -> "exile";
                    case Library -> "your library";
                    default -> "where it came from";
                };
                return "Cancels the spell: " + name + " goes back to " + where + ". Nothing is paid; anything you tapped for it untaps.";
            }
            return "Cancels activating " + name + ": nothing is paid; anything you tapped for it untaps.";
        } catch (RuntimeException e) {
            return "Cancels the whole cast: nothing is paid; anything you tapped for it untaps.";
        }
    }

    /**
     * Why a question of the cast family (a number, a mode) has no way back, in plain words; null when it does or no reason
     * is known. src = the spell / ability the question is about.
     */
    String whyNoBack(Game game, SpellAbility src) {
        try {
            Card host = src == null ? null : src.getHostCard();
            String name = host == null ? "This" : host.getName();
            if (src != null && (src.isTrigger() || src.isWrapper()))
                return name + "'s triggered ability is going on the stack; a triggered ability can't be cancelled.";
            if (game != null && host != null && game.getStack().isResolving(host))
                return name + " is already resolving, so this choice can't be taken back.";
            if (cast != null && src != null && !offers(src))
                return "This choice belongs to " + name + ", not to the spell you are casting, so it can't be taken back.";
            if (cast == null && host != null)
                return name + " is being cast or put on the stack by another effect, so it can't be cancelled here.";
            return null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ "you can afford up to N"

    /**
     * How many times this player can pay a keyword cost (multikicker, replicate, squad) on top of the spell's own cost, with
     * the mana they could make now (lands, rocks, Treasures, the pool: Forge's own payability test, colours included). -1 when
     * the keyword cost has no mana (squad's {2} has; an all-tap cost has not) or on any doubt. Run on the game thread.
     */
    static int affordableTimes(Player p, SpellAbility sa, Cost extra) {
        try {
            ManaCost per = extra == null ? null : extra.getTotalMana();
            if (per == null || per.getCMC() <= 0 || sa == null || p == null) return -1;
            int[] out = { -1 };
            p.runWithController(() -> out[0] = timesInner(p, sa, per), new PlayerControllerAi(p.getGame(), p, p.getOriginalLobbyPlayer()));
            return out[0];
        } catch (RuntimeException e) {
            return -1;
        }
    }

    private static int timesInner(Player p, SpellAbility sa, ManaCost per) {
        ManaCostBeingPaid base = ComputerUtilMana.calculateManaCost(sa.getPayCosts(), sa, p, true, 0, false);
        int avail = ComputerUtilMana.getAvailableManaEstimate(p, true);
        int hi = Math.max(0, Math.min(60, (avail - base.getConvertedManaCost()) / per.getCMC()));
        java.util.function.IntPredicate can = n -> {
            ManaCostBeingPaid c = new ManaCostBeingPaid(base);
            for (int i = 0; i < n; i++) c.addManaCost(per);
            return ComputerUtilMana.canPayManaCost(c, sa, p, false);
        };
        if (hi > 0 && can.test(hi)) {   // the estimate can be low (mana doublers): a few more
            int n = hi;
            while (n < hi + 5 && can.test(n + 1)) n++;
            return n;
        }
        int lo = 0;
        while (lo < hi) {   // largest affordable n in [0, hi] (affordability only falls as n grows)
            int mid = (lo + hi + 1) / 2;
            if (can.test(mid)) lo = mid; else hi = mid - 1;
        }
        return lo;
    }

    /**
     * X: the estimate (all mana, colours ignored) lowered to what Forge's payability test accepts, so "Spend only black mana
     * on X" (Crypt Rats) or a coloured X counts only the right sources. Never raises it; returns the estimate on any doubt.
     */
    static int refineX(Player p, SpellAbility sa, int estimate) {
        if (estimate <= 0 || p == null || sa == null) return estimate;
        try {
            int[] out = { estimate };
            p.runWithController(() -> {
                if (ComputerUtilMana.canPayManaCost(sa, p, estimate, false)) return;
                int lo = 0, hi = estimate - 1;
                while (lo < hi) {
                    int mid = (lo + hi + 1) / 2;
                    if (ComputerUtilMana.canPayManaCost(sa, p, mid, false)) lo = mid; else hi = mid - 1;
                }
                out[0] = lo;
            }, new PlayerControllerAi(p.getGame(), p, p.getOriginalLobbyPlayer()));
            return out[0];
        } catch (RuntimeException e) {
            return estimate;
        }
    }

    // ------------------------------------------------------------------ the cost refusal

    /**
     * Forge's cost payment asks a "decision maker" for each cost part; this one refuses every part (null = "not paid"), so
     * CostPayment.payCost returns false before anything is paid and PlaySpellAbility takes the cast back.
     */
    static final class Refuse extends CostDecisionMakerBase {
        Refuse(Player p, SpellAbility sa) { super(p, false, sa, sa == null ? null : sa.getHostCard()); }
        @Override public boolean paysRightAfterDecision() { return false; }
        @Override public PaymentDecision visit(forge.game.cost.CostBehold c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostBeholdExile c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostGainControl c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostChooseColor c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostChooseCreatureType c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostCollectEvidence c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostDiscard c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostDamage c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostDraw c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostExile c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostExileFromStack c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostExiledMoveToGrave c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostExert c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostEnlist c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostFlipCoin c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostForage c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostRollDice c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostMill c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostAddMana c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostPayLife c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostPayEnergy c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostGainLife c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostPartMana c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostPromiseGift c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostPutCardToLib c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostTap c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostSacrifice c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostReturn c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostReveal c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostRevealChosen c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostRemoveAnyCounter c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostRemoveCounter c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostPutCounter c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostPutCounterYou c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostUntapType c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostUntap c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostUnattach c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostTapType c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostPayShards c) { return null; }
        @Override public PaymentDecision visit(forge.game.cost.CostBlight c) { return null; }
    }
}
