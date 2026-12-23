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
 * takes the whole cast back: the card returns where it came from, everything tapped for it untaps (except mana with a side
 * effect that can't be undone: a sacrificed Treasure, a pain land's damage; that mana stays in the pool), nothing is paid.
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

    /** 0.3.3 (E-8): is this the cast itself, not a mana source tapped for it (Unknown Shores' own {1})? */
    boolean paidBy(SpellAbility paid) {
        SpellAbility c = cast;
        Card h = paid == null ? null : paid.getHostCard();
        return c != null && h != null && h.getId() == castHostId && paid.isManaAbility() == c.isManaAbility();
    }

    /** True once the player backed out: every further step of this cast fails. */
    boolean pending() { return pending && cast != null; }

    void request() {
        if (soft) { softNo = true; return; }   // only the tap is dropped, not the cast around it
        if (cast != null) pending = true;
    }

    // 0.3.3 (E-8): a mana ability's colour is asked before anything is tapped or paid, so Cancel there costs nothing
    private volatile boolean soft = false, softNo = false;
    private volatile String softHint = null;

    /** Runs a question whose Cancel means "don't use this ability". False when the player cancelled. */
    boolean ask(String backHint, Runnable question) {
        boolean before = here;
        soft = true;
        softNo = false;
        softHint = backHint;
        here = true;
        try {
            question.run();
            return !softNo;
        } finally {
            here = before;
            soft = false;
            softNo = false;
            softHint = null;
        }
    }

    /** Is the question of ask() open now (its Cancel only means "don't use this ability")? */
    boolean beforeUse() { return soft; }

    /** May a question about this spell / ability offer the back option? (the cast itself, not a trigger or another card) */
    boolean offers(SpellAbility sa) {
        if (cast == null || pending) return false;
        if (sa == null) return true;
        if (sa.isTrigger() || sa.isWrapper()) return false;
        Card h = sa.getHostCard();
        return h != null && h.getId() == castHostId;
    }

    boolean here() { return here && (soft || (cast != null && !pending)); }
    void here(boolean on) { here = on; }
    boolean modes() { return modes; }
    void modes(boolean on) { modes = on; }

    /** Marks an option as the back option: {"button":"cancel","castBack":true,"backHint":"..."} (plain cancel when no cast). */
    JsonObject option(JsonObject base) {
        JsonObject o = base == null ? new JsonObject() : base.deepCopy();
        if (!o.has("button")) o.addProperty("button", "cancel");
        if (soft) {
            o.addProperty("castBack", true);
            o.addProperty("backHint", softHint);
        } else if (cast != null) {
            o.addProperty("castBack", true);
            if (hint != null) o.addProperty("backHint", hint);
        }
        return o;
    }

    /**
     * Soak B5 (0.2.4 audit): what taking the cast back gives back, said truly. Forge's rollback untaps every source whose mana
     * ability can be reversed (lands, bounce lands, filter lands and what paid their {1}, Signets, a Talisman's {C}), but
     * not one with a side effect: a sacrificed Treasure stays gone, damage from a pain land or Talisman stays dealt, a
     * removed counter stays removed; that mana goes to your mana pool (and empties at the end of the step).
     */
    // 0.3.3 (E-8): a cancelled cast goes back to the checkpoint before it (UndoSupport.takeBackCancelled)
    static final String GIVES_BACK = "Everything you paid for it comes back, unless you have seen hidden cards since.";

    /** "Cancels the spell: Everflowing Chalice goes back to your hand. Sources you tapped for it untap; ..." */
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
                return "Cancels the spell: " + name + " goes back to " + where + ". " + GIVES_BACK;
            }
            return "Cancels activating " + name + ". " + GIVES_BACK;
        } catch (RuntimeException e) {
            return "Cancels the whole cast. " + GIVES_BACK;
        }
    }

    /**
     * 0.3.3 (hunt batch 2 #20): what happens to a card an effect lets you cast when you don't: "it goes to the bottom of your
     * library". Read from what the resolving ability does after its cast part (cascade: ChangeZoneAll to the library's bottom;
     * madness: to the graveyard; suspend and rebound: nothing, it stays). When that can't be told, only that the chance is gone.
     */
    static String ifNotCast(SpellAbility resolving, Card card, Player you) {
        final String unknown = "you lose this chance to cast it";
        try {
            boolean cast = false;
            for (SpellAbility x = resolving; x != null; x = x.getSubAbility()) {
                forge.game.ability.ApiType api = x.getApi();
                if (!cast) {
                    if (api == forge.game.ability.ApiType.Discover) return "it goes to your hand";
                    cast = api == forge.game.ability.ApiType.Play;
                    continue;
                }
                boolean all = api == forge.game.ability.ApiType.ChangeZoneAll;
                if (!all && api != forge.game.ability.ApiType.ChangeZone) continue;
                boolean it = all ? card.isValid(x.getParamOrDefault("ChangeType", "").split(","), x.getActivatingPlayer(), x.getHostCard(), x)
                        : x.hasParam("Defined") && forge.game.ability.AbilityUtils.getDefinedCards(x.getHostCard(), x.getParam("Defined"), x).contains(card);
                if (!it) {
                    if (!all && !x.hasParam("Defined")) return unknown;   // it may be chosen or found by this part
                    continue;
                }
                String whose = card.getOwner() == you ? "your" : "its owner's";
                return switch (x.getParamOrDefault("Destination", "")) {
                    case "Library" -> "it goes to " + ("-1".equals(x.getParam("LibraryPosition")) ? "the bottom of " : "") + whose + " library";
                    case "Graveyard" -> "it goes to " + whose + " graveyard";
                    case "Hand" -> "it goes to " + whose + " hand";
                    case "Exile" -> "it is exiled";
                    default -> unknown;
                };
            }
            if (!cast || card.getZone() == null || !card.mayPlay(you).isEmpty()) return unknown;
            String whose = card.getOwner() == you ? "your " : "its owner's ";
            return switch (card.getZone().getZoneType()) {
                case Exile -> "it stays in exile";
                case Graveyard -> "it stays in " + whose + "graveyard";
                case Hand -> "it stays in " + whose + "hand";
                default -> unknown;
            };
        } catch (RuntimeException e) {
            return unknown;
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
        ChainPay.Board[] board = { null };
        java.util.function.IntPredicate can = n -> {
            ManaCostBeingPaid c = new ManaCostBeingPaid(base);
            for (int i = 0; i < n; i++) c.addManaCost(per);
            return ChainPay.payable(sa, p, c, board);   // Mothman report: chained filter lands count too
        };
        if (hi > 0 && can.test(hi)) {   // the estimate can be low (mana doublers): a few more
            return raise(can, hi, 5, 60);
        }
        int lo = 0;
        while (lo < hi) {   // largest affordable n in [0, hi] (affordability only falls as n grows)
            int mid = (lo + hi + 1) / 2;
            if (can.test(mid)) lo = mid; else hi = mid - 1;
        }
        return lo;
    }

    /**
     * X: the largest X the player can really pay. Starts from the estimate (all mana, colours ignored) and checks it with
     * payableAt (Forge's test, ChainPay when Forge says no, and no more generic mana than the sources can spend on generic
     * costs): lowered when it can't be paid ("Spend only black mana on X", Crypt Rats; Jegantha's mana, which can't pay
     * generic costs: payability audit 0.2.4, bucket X2), raised when more can (chained filter lands and Signets the estimate
     * misses: bucket X1, Earthquake with Swamp + Orzhov Signet + Boros Signet is X = 2). Returns the estimate on any doubt.
     */
    static int refineX(Player p, SpellAbility sa, int estimate) {
        if (estimate < 0 || p == null || sa == null) return estimate;
        try {
            int[] out = { estimate };
            p.runWithController(() -> {
                ChainPay.Board[] board = { null };
                java.util.function.IntPredicate can = x -> Boolean.TRUE.equals(payableAt(p, sa, x, board));
                if (can.test(estimate)) {   // the estimate can be low (chained filters, doublers): a few more
                    out[0] = raise(can, estimate, X_RAISE, 999);
                    return;
                }
                int lo = 0, hi = estimate - 1;
                while (lo < hi) {
                    int mid = (lo + hi + 1) / 2;
                    if (can.test(mid)) lo = mid; else hi = mid - 1;
                }
                out[0] = Math.max(0, lo);
            }, new PlayerControllerAi(p.getGame(), p, p.getOriginalLobbyPlayer()));
            return out[0];
        } catch (RuntimeException e) {
            return estimate;
        }
    }

    /** The first step refineX looks above the estimate (then twice as far, and so on). */
    static final int X_RAISE = 8;

    /**
     * 0.3.3 (A-85: Torment of Hailfire with Nyxbloom Ancient and eight Swamps said "up to 14", but 22 can be paid): the
     * largest n up to `most` that can be paid, when n = from can: steps up, each twice as long, until one fails, then halves
     * back (affordability only falls as n grows).
     */
    static int raise(java.util.function.IntPredicate can, int from, int step, int most) {
        int lo = from, hi = most;
        while (lo < most) {
            int t = Math.min(most, lo + step);
            if (!can.test(t)) { hi = t - 1; break; }
            lo = t;
            step *= 2;
        }
        while (lo < hi) {
            int mid = (lo + hi + 1) / 2;
            if (can.test(mid)) lo = mid; else hi = mid - 1;
        }
        return lo;
    }

    /**
     * Payability audit 0.2.4: can the player pay this ability with X = x (commander tax, cost reducers and increasers
     * included, as Forge computes the cost)? TRUE / FALSE when that is known, null when it can't be told (Forge says no and
     * ChainPay can't model every source). FALSE also when the cost has more generic mana than the player's sources could
     * spend on generic costs (Jegantha's "can't be spent to pay generic mana costs", which Forge's test overlooks).
     * Call with an AI controller in place (no prompts); board = ChainPay's board, read lazily.
     */
    static Boolean payableAt(Player p, SpellAbility sa, int x, ChainPay.Board[] board) {
        try {
            if (sa.getPayCosts() == null || !sa.getPayCosts().hasManaCost()) return Boolean.TRUE;
            if (sa.isEmerge()) {   // 0.3.3 (CA-19): every sacrifice is tried
                if (board[0] == null) board[0] = ChainPay.board(p);
                ChainPay.Verdict e = StackCost.emerge(board[0], sa, p).verdict();
                return e == ChainPay.Verdict.YES ? Boolean.TRUE : e == ChainPay.Verdict.NO ? Boolean.FALSE : null;
            }
            // 0.3.3 (PC-6: two Treasures and Deadly Dispute: your turn never ended by itself): the only sacrifice is the mana
            if (sa.getPayCosts().hasSpecificCostType(forge.game.cost.CostSacrifice.class)) {
                if (board[0] == null) board[0] = ChainPay.board(p);
                Integer was = sa.getXManaCostPaid();
                try {
                    if (x > 0 && sa.getPayCosts().getTotalMana().countX() == 0) sa.setXManaCostPaid(x);   // "sacrifice X artifacts"
                    if (ChainPay.sacrificeEatsMana(board[0], sa, p) == ChainPay.Verdict.NO) return Boolean.FALSE;
                } finally {
                    sa.setXManaCostPaid(was);
                }
            }
            ManaCostBeingPaid c = StackCost.cost(sa, p, x);   // 0.3.3: convoke, waterbend and harmonize help included (A-104, PC-7b, B-5)
            if (c.isPaid()) return Boolean.TRUE;
            if (c.getGenericManaAmount() > genericCapacity(p, sa, board)) return Boolean.FALSE;
            if (ComputerUtilMana.canPayManaCost(new ManaCostBeingPaid(c), sa, p, false)) {
                // Forge's test overlooks "can't be spent to pay generic mana costs" (Jegantha): with such mana around and
                // generic mana to pay, ChainPay's exhaustive "no" wins (once ChainPay honours that restriction itself)
                if (c.getGenericManaAmount() == 0 || !genericRestricted(p, sa, board)) return Boolean.TRUE;
                return ChainPay.check(board[0], sa, p, c).verdict() != ChainPay.Verdict.NO;
            }
            if (board[0] == null) board[0] = ChainPay.board(p);
            ChainPay.Verdict v = ChainPay.check(board[0], sa, p, c).verdict();
            return v == ChainPay.Verdict.YES ? Boolean.TRUE : v == ChainPay.Verdict.NO ? Boolean.FALSE : null;
        } catch (RuntimeException e) {
            return null;
        } finally {
            StackCost.release(sa);
        }
    }

    /**
     * Payability audit 0.2.4: Forge's test said this option can be paid (X as chosen, 0 if not yet); is that known to be
     * wrong? True when its generic mana is more than the sources can spend on generic costs, or, with mana around that
     * can't pay generic costs (Jegantha, the Wellspring), when ChainPay's exhaustive check finds no payment. Cheap when no
     * such mana is around (no search). For BridgeController.playableAbilities: Kindred Summons {5}{G}{G} glowed with
     * Forest, Selvala and Jegantha. Call with an AI controller in place; board = ChainPay's board, read lazily.
     */
    static boolean forgeYesButNot(Player p, SpellAbility sa, ChainPay.Board[] board) {
        try {
            if (!ChainPay.ENABLED || sa.getPayCosts() == null || !sa.getPayCosts().hasManaCost()) return false;
            if (sa.isEmerge()) return false;
            ManaCostBeingPaid c = StackCost.cost(sa, p, 0);
            StackCost.release(sa);
            if (c.getGenericManaAmount() == 0) return false;
            if (c.getGenericManaAmount() > genericCapacity(p, sa, board)) return true;
            return genericRestricted(p, sa, board) && ChainPay.check(board[0], sa, p, c).verdict() == ChainPay.Verdict.NO;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * An upper bound on the generic mana this player's sources (and pool) can pay for sa: every mana unit that may be spent
     * on a generic cost of sa, less the generic part of the activation costs of the sources that make it (a filter's {1}).
     * Integer.MAX_VALUE when not every source could be read (ChainPay's board is not complete).
     */
    static int genericCapacity(Player p, SpellAbility sa, ChainPay.Board[] board) {
        try {
            if (!ChainPay.ENABLED) return Integer.MAX_VALUE;
            if (board[0] == null) board[0] = ChainPay.board(p);
            ChainPay.Board b = board[0];
            // 0.3.3 (review: a Spirit Guide in hand made this "no limit"): one mana each from the known cards in hand
            if (!b.complete && b.fromHand == null) return Integer.MAX_VALUE;
            int g = b.fromHand == null ? 0 : b.fromHand.size();
            for (ChainPay.Unit u : b.pool) if (paysGeneric(u, sa)) g++;
            for (java.util.List<ChainPay.Opt> opts : b.byCard.values()) g += genericFrom(opts, sa);
            return g;
        } catch (RuntimeException e) {
            return Integer.MAX_VALUE;
        }
    }

    /** What one source adds to genericCapacity (its ways to make mana; null: none). */
    static int genericFrom(java.util.List<ChainPay.Opt> opts, SpellAbility sa) {
        int best = 0;   // a source need not be used
        if (opts != null) for (ChainPay.Opt o : opts) {
            int k = 0;
            for (ChainPay.Unit u : o.out) if (paysGeneric(u, sa)) k++;
            for (ChainPay.Req r : o.cost) if (r.generic()) k--;
            best = Math.max(best, k);
        }
        return best;
    }

    /** Is there mana on the board (or in the pool) that may pay sa but not its generic costs (Jegantha)? */
    private static boolean genericRestricted(Player p, SpellAbility sa, ChainPay.Board[] board) {
        try {
            if (!ChainPay.ENABLED) return false;
            if (board[0] == null) board[0] = ChainPay.board(p);
            for (ChainPay.Unit u : board[0].pool) if (paysOnlyColoured(u, sa)) return true;
            for (java.util.List<ChainPay.Opt> opts : board[0].byCard.values())
                for (ChainPay.Opt o : opts) for (ChainPay.Unit u : o.out) if (paysOnlyColoured(u, sa)) return true;
            return false;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Can this unit pay sa, but not its generic costs? */
    private static boolean paysOnlyColoured(ChainPay.Unit u, SpellAbility sa) {
        try {
            forge.game.spellability.AbilityManaPart part = u.mana != null ? u.mana.getManaAbility() : u.part;
            if (part == null || (u.mana != null && !u.mana.meetsManaRestrictions(sa)) || !part.meetsManaRestrictions(sa)) return false;
            return !paysGeneric(u, sa);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** May this mana unit pay a generic cost of sa? (Its spend restrictions; "can't be spent to pay generic mana costs".) */
    private static boolean paysGeneric(ChainPay.Unit u, SpellAbility sa) {
        try {
            forge.game.spellability.AbilityManaPart part = u.part;
            if (u.mana != null) {
                if (!u.mana.meetsManaRestrictions(sa)) return false;
                part = u.mana.getManaAbility();
            }
            if (part == null) return true;
            if (!part.meetsManaRestrictions(sa)) return false;
            byte col = (byte) forge.card.mana.ManaAtom.COLORLESS;
            for (byte b : forge.card.mana.ManaAtom.MANATYPES) if ((u.mask & b) != 0) { col = b; break; }
            return part.meetsManaShardRestrictions(forge.card.mana.ManaCostShard.GENERIC, col);
        } catch (RuntimeException e) {
            return true;   // an upper bound: on doubt, count it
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
