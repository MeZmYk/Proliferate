// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.google.gson.JsonObject;

import forge.LobbyPlayer;
import forge.ai.ComputerUtilAbility;
import forge.ai.ComputerUtilMana;
import forge.ai.PlayerControllerAi;
import forge.game.Game;
import forge.game.GameEntity;
import forge.game.card.Card;
import forge.game.card.CardCollectionView;
import forge.game.combat.Combat;
import forge.game.combat.CombatUtil;
import forge.game.keyword.Keyword;
import forge.game.player.Player;
import forge.game.player.PlayerView;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.player.PlayerControllerHuman;

/**
 * The bridge player's controller. It IS Forge's normal human controller (PlayerControllerHuman),
 * so casting, targeting, paying costs, choosing modes etc. all run Forge's own human code.
 * Those questions reach our client through HeadlessGui (dialogs and "inputs").
 *
 * We override only three questions, to give the client a clean list of options instead of
 * Forge's click-to-toggle screens:
 *   - priority ("what do you play now?")      options = abilities Forge says are playable
 *   - declare attackers                         options = (creature, defender) pairs CombatUtil allows
 *   - declare blockers                          options = (blocker, attacker) pairs CombatUtil allows
 * Forge validates the final attack/block (CombatUtil.validateAttackers / validateBlocks).
 */
public class BridgeController extends PlayerControllerHuman {

    private final Decider decider;
    private int passUntilEndOfTurn = -1;   // turn number for which the player said "pass until end of turn"

    public BridgeController(Game game, Player player, LobbyPlayer lobbyPlayer, Decider decider) {
        super(game, player, lobbyPlayer);
        this.decider = decider;
        this.undo = new UndoSupport(game, player);   // Round 10: Undo for misclicks (Forge's UndoManager)
        this.undo.conceded = decider::hasConceded;   // 0.3.3 (E-8)
        this.castBack = new CastBack();   // R18 undo
    }

    /**
     * R15 boards-c: the controller of a player a bridge seat CONTROLS for a turn (Mindslaver, Emrakul, the Promised End,
     * Worst Fears). Forge's own mind-slave controller (a plain PlayerControllerHuman sharing the master's GUI and input
     * queue) asked priority and attacks as raw "input:InputPassPriority" / "input:InputAttack" clicks that never offered
     * the controlled player's spells; this one asks them as normal bridge decisions, through the master's Decider.
     */
    public BridgeController(Player slave, LobbyPlayer lobbyPlayer, BridgeController master) {
        super(slave, lobbyPlayer, master);
        this.decider = master.decider;
        this.undo = new UndoSupport(master.getGame(), slave);
        this.undo.conceded = decider::hasConceded;   // 0.3.3 (E-8)
        this.castBack = master.castBack;   // R18 undo: one HeadlessGui (the master's) reads it
    }

    /** Round 10: Undo for misclicks (see UndoSupport). */
    private final UndoSupport undo;
    /** R18 undo: a way back from every question asked while casting at priority (see CastBack). */
    final CastBack castBack;
    private boolean askAfterUndo = false;
    private boolean askAfterCancel = false;   // 0.3.3 (undo audit #3): a cancelled cast never gives up your priority
    private boolean heldStop = false;          // fb-0163: the open priority question is Hold's stop: tapping mana keeps the hold
    private boolean holdAfterCancel = false;  // 0.3.3 (undo audit #3, H2): a cancelled held cast keeps Hold for the recast
    private boolean askAfterSandbox = false;   // R10 goldfish: a Practice sandbox tool changed the game: ask again

    /**
     * Round 10: ask the priority question with an "undo" field (what Undo would take back, or why it can't); a reply
     * {"undo":true} rewinds to the previous prompt (Forge's checkpoint) and returns null, and the caller returns an empty
     * list, so Forge asks this priority again on the restored game.
     */
    private Integer askPriority(String prompt, Decider.Options options, JsonObject extra) {
        undo.checkpoint();
        JsonObject x = extra == null ? new JsonObject() : extra;
        x.add("undo", undo.info());
        String left = undo.leftBehind();   // 0.3.3 (B72, B19, D2)
        if (left != null) decider.note("notice", left);
        int choice = decider.askOneOrUndo("priority", prompt, options, x);
        if (choice == Decider.SANDBOX) { askAfterSandbox = true; return null; }   // R10 goldfish: Forge asks again on the new board
        if (choice != Decider.UNDO) return choice;
        String undone = undo.undo();
        if (undone != null) { decider.undone(undone); askAfterUndo = true; }
        else decider.note("error", "Could not undo: " + undo.whyNot());
        return null;
    }

    private PlayerView me() { return player.getView(); }

    /**
     * Coin toss / play-or-draw (also the loser's choice in a rematch). Conceding at this very first question used to
     * crash Forge (NullPointerException in GameAction.runPreOpeningHandActions): the cancelled player list answered
     * null, and a player who already lost would also never come round again in that turn-order loop. So the answer
     * is always a player still in the game: the one picked, else the first player left (Forge then goes on with the
     * other players; a 2-player game is simply over).
     */
    @Override
    public Player chooseStartingPlayer(boolean isFirstGame) {
        Player first = null;
        try {
            // 0.3.3 (F-16: Team battle asked "who starts?" with four names for two teams): the teams
            if (getGame().getRules().hasSharedTeamTurns() && getGame().getPlayers().size() > 2 && !player.getOpponents().isEmpty()) {
                List<String> mine = new ArrayList<>(), theirs = new ArrayList<>();
                for (Player p : getGame().getPlayers()) (p == player || player.getAllies().contains(p) ? mine : theirs).add(p == player ? "you" : p.getName());
                Decider.Options o = new Decider.Options();
                o.add("Your team (" + andList(mine) + ")");
                o.add("The other team (" + andList(theirs) + ")");
                String won = forge.util.Localizer.getInstance().getMessage(isFirstGame ? "lblYouHaveWonTheCoinToss" : "lblYouLostTheLastGame", player.getName());
                first = decider.askOne("choose", won + "\n\nWhich team starts?", o) == 0 ? player : player.getOpponents().get(0);
            } else first = super.chooseStartingPlayer(isFirstGame);
        } catch (RuntimeException e) {
            if (!gone()) throw e;   // 0.3.3 (E-1): or the game is over already, with nobody else in it
        }
        if (first == null || first.hasLost() || !getGame().getPlayers().contains(first)) {
            List<Player> left = getGame().getPlayers();   // players still in the game
            if (!left.isEmpty()) first = left.get(0);
            else if (first == null) first = player;
        }
        return first;
    }

    /**
     * 0.2.4 (Mothman report follow-up): while ChainPay's Auto activates an any-colour source (a Bobblehead, Command Tower,
     * Exotic Orchard) to pay a filter's {1}, Forge asked "Select Mana to Produce" in the middle of Auto. The plan answers.
     */
    @Override
    public byte chooseColor(String message, SpellAbility sa, forge.card.ColorSet colors) {
        Byte split = splitting(sa) ? splitMana.poll() : null;   // 0.3.4 (fb-0178): Forge offers only the colours the cost still needs
        if (split != null) return split;
        byte c = colors == null ? 0 : ChainPay.auraColor(player, sa, colors.getColor());   // 0.3.3 (A-87)
        if (c == 0 && colors != null) c = ChainPay.colorHint(player, colors.getColor());
        // 0.3.3 (row CO-24: Clara Oswald's and The Prismatic Piper's colour was asked with no hint): the colours the deck lacks
        if (c == 0 && sa != null && sa.getApi() == forge.game.ability.ApiType.ChooseColor && sa.getHostCard() != null
                && sa.getHostCard().getRules() != null && sa.getHostCard().getRules().getAddsWildCardColor() && !sa.getHostCard().isInPlay())
            return super.chooseColor(message + "." + CastQuestions.missingColours(sa.getHostCard(), player), sa, colors);
        if (c == 0 && colors != null && colourFor != null && sa != null && sa.isManaAbility() && sa.getHostCard() == colourFor && (colors.getColor() & colourPicked) != 0) {
            c = colourPicked;   // 0.3.3 (E-8): already asked, before the land was tapped
            forgetColour();
        }
        if (c == 0 && colors != null) c = PayHelp.anyColourWillDo(player, sa, colors.getColor());   // 0.3.3 (D116)
        return c != 0 ? c : super.chooseColor(message, sa, colors);
    }

    /** 0.3.3 (A-87): Market Festival's "two mana in any combination of colors" while our Auto taps the land: the plan answers. */
    @Override
    public java.util.Map<Byte, Integer> specifyManaCombo(SpellAbility sa, forge.card.ColorSet colors, int amount, boolean different) {
        if (splitting(sa) && splitMana.size() == amount) {   // 0.3.4 (fb-0178): asked before she was used
            java.util.Map<Byte, Integer> asked = new java.util.LinkedHashMap<>();
            for (Byte c; (c = splitMana.poll()) != null; ) asked.merge(c, 1, Integer::sum);
            return asked;
        }
        java.util.Map<Byte, Integer> plan = different || colors == null ? null : ChainPay.auraCombo(player, sa, colors.getColor(), amount);
        return plan != null ? plan : super.specifyManaCombo(sa, colors, amount, different);
    }

    /** 0.3.3 (PC-11): Nykthos asks "choose a color" while our Auto uses it: the plan answers that too. */
    @Override
    public forge.card.ColorSet chooseColors(String message, SpellAbility sa, int min, int max, forge.card.ColorSet options) {
        byte c = options == null || max != 1 ? 0 : ChainPay.colorHint(player, options.getColor());
        return c != 0 ? forge.card.ColorSet.fromMask(c) : super.chooseColors(message, sa, min, max, options);
    }

    @Override
    public byte chooseColorAllowColorless(String message, Card card, forge.card.ColorSet colors) {
        byte c = colors == null ? 0 : ChainPay.colorHint(player, colors.getColor());
        return c != 0 ? c : super.chooseColorAllowColorless(message, card, colors);
    }

    /**
     * Conceding at the "Keep this hand?" question of a 3+ player game (the first decision when an opponent won the
     * toss) used to spin forever: the player is still in Forge's mulligan list, the unanswered prompt counts as
     * "mulligan", and MulliganService asks again and again (100% CPU, turn 0). A player who is out keeps the hand.
     */
    @Override
    public boolean mulliganKeepHand(Player mulliganingPlayer, int cardsToReturn) {
        if (decider.hasConceded()) return true;
        boolean keep = super.mulliganKeepHand(mulliganingPlayer, cardsToReturn);
        return keep || decider.hasConceded();
    }

    /** Same for London's "put N cards on the bottom" after a mulligan: a player who is out lets Forge pick. */
    @Override
    public CardCollectionView tuckCardsViaMulligan(CardCollectionView hand, int cardsToReturn) {
        if (decider.hasConceded()) return firstCards(hand, cardsToReturn);
        CardCollectionView picked = super.tuckCardsViaMulligan(hand, cardsToReturn);
        if (decider.hasConceded() && (picked == null || picked.size() != cardsToReturn)) {
            return firstCards(hand, cardsToReturn);
        }
        return picked;
    }

    private static CardCollectionView firstCards(CardCollectionView hand, int n) {
        forge.game.card.CardCollection out = new forge.game.card.CardCollection();
        for (Card c : hand) { if (out.size() >= n) break; out.add(c); }
        return out;
    }

    /**
     * QA #16: while Forge asks for an amount of mana (X of a spell, "amount of mana to pay"), the largest value this
     * player's available mana can pay (an estimate: Forge's ComputerUtilMana.getAvailableManaEstimate, incl. the
     * pool, minus the rest of the cost); -1 otherwise. HeadlessGui marks bigger numbers "affordable":false.
     */
    volatile int numberAffordableMax = -1;

    /** QA3 N4: true while Forge asks for X (or another announced amount) of a spell being cast, where null cancels. */
    volatile boolean announceCancellable = false;
    /** 0.3.3 (fb-0079): the only values of X that have a target ("target artifact with mana value X"), while that X is asked; empty = every value. */
    List<Integer> targetableX = List.of();

    /**
     * R15 boards-c: while Forge asks for NEW targets of a spell already on the stack (a copy: Twinferno, Dualcaster Mage,
     * Reverberate; or Deflecting Swat / Redirect), what it targets now, e.g. "Hill Giant"; null otherwise. In that question
     * Forge's Cancel KEEPS the current targets: HeadlessGui says so on the button and in the prompt.
     */
    volatile String retargetFrom = null;
    volatile String retargetSpell = null;
    /** 0.3.3 (rows CA-14, CA-15): the targets before the new ones are chosen, with their shares of divided damage; else empty. */
    volatile List<CastQuestions.Old> retargetOld = List.of();

    @Override
    public forge.game.spellability.TargetChoices chooseNewTargetsFor(SpellAbility ability, java.util.function.Predicate<forge.game.GameObject> filter, boolean optional) {
        String before = retargetFrom, spell = retargetSpell;
        List<CastQuestions.Old> oldBefore = retargetOld;
        try {
            SpellAbility sa = ability.isWrapper() ? ((forge.game.trigger.WrappedAbility) ability).getWrappedAbility() : ability;
            List<String> now = new ArrayList<>();
            if (sa.getTargets() != null) for (forge.game.GameObject o : sa.getTargets()) now.add(o instanceof Card c ? c.getName() : String.valueOf(o));
            retargetFrom = now.isEmpty() ? "" : String.join(", ", now);
            retargetOld = CastQuestions.oldTargets(sa);
            retargetSpell = (sa.isCopied() ? "the copy of " : "") + (sa.getHostCard() == null ? "the spell" : sa.getHostCard().getName());
        } catch (RuntimeException e) {
            retargetFrom = null;   // only a clearer question
        }
        forge.gamemodes.match.input.Input openBefore = getInputQueue().getInput();
        try {
            return super.chooseNewTargetsFor(ability, filter, optional);
        } catch (StackOverflowError e) {   // R15 engine-leftovers: see tooDeep
            tooDeep(openBefore, "choosing new targets");
            return null;   // Forge: keep the current targets
        } finally {
            retargetFrom = before;
            retargetSpell = spell;
            retargetOld = oldBefore;
        }
    }

    /**
     * R15 engine-leftovers: Forge asks targets recursively (TargetSelection.chooseTargets calls itself once per prompt
     * shown), so a target question that keeps coming back could overflow the game thread's stack and end the game for
     * every player. LiveGame runs the game on a 32 MB stack and HeadlessGui cancels the prompt of a player who left (the
     * known cause); if it still happens, only this target choice ends: the prompts left open are dropped, the current
     * targets stay (or the spell is taken back) and the player is told. The game goes on.
     */
    private void tooDeep(forge.gamemodes.match.input.Input openBefore, String what) {
        try {
            for (int i = 0; i < 100_000; i++) {
                forge.gamemodes.match.input.Input top = getInputQueue().getInput();
                if (top == null || top == openBefore) break;
                getInputQueue().removeInput(top);
            }
        } catch (RuntimeException e) {
            // best effort
        }
        System.err.println("[bridge] stack overflow while " + what + " for " + player.getName() + ": stopped there, the game goes on");
        decider.note("notice", "That chain of choices went too deep for the game engine (" + what + "), so it was stopped there. The game goes on.");
    }

    /**
     * R15 table-polish (LO-16): how much generic mana the cost reducers in play take off this spell (Ruby Medallion: 1),
     * for the X estimate ("Up to 5 is affordable" when 6 was, with a Medallion out). Forge's own CostAdjustment on a copy
     * of the cost with plenty of generic mana, in test mode and with the AI's controller (so nothing is asked). Spells
     * whose adjustment chooses or moves cards (delve, convoke, improvise, assist, face-down casts) count 0: the estimate
     * stays low there, as before.
     */
    private int genericReduction(SpellAbility ability, forge.card.mana.ManaCost mana) {
        try {
            Card host = ability.getHostCard();
            if (host == null || !ability.isSpell() || ability.isCastFaceDown() || ability.getActivatingPlayer() == null
                    || host.hasKeyword(forge.game.keyword.Keyword.DELVE) || host.hasKeyword(forge.game.keyword.Keyword.CONVOKE)
                    || host.hasKeyword(forge.game.keyword.Keyword.IMPROVISE) || host.hasKeyword(forge.game.keyword.Keyword.ASSIST)
                    || ability.hasParam("TapCreaturesForMana")) return 0;
            final int extra = 20;
            forge.game.mana.ManaCostBeingPaid probe = new forge.game.mana.ManaCostBeingPaid(mana);
            probe.increaseGenericMana(extra);
            int before = probe.getConvertedManaCost();
            player.runWithController(() -> forge.game.cost.CostAdjustment.adjust(probe, ability, player,
                    new forge.game.card.CardCollection(), true, false), new PlayerControllerAi(getGame(), player, player.getOriginalLobbyPlayer()));
            return Math.max(0, Math.min(extra, before - probe.getConvertedManaCost()));
        } catch (RuntimeException e) {
            return 0;   // only a hint
        }
    }

    /**
     * R15 table-polish (live-practice: "delve asks seven separate questions"): Forge's own screen asks "Delve how many
     * cards?" and then "Exile which card (1/7)?" once per card. Here it is ONE question: choose up to N cards of your
     * graveyard to exile (each pays {1} of the generic cost); choosing none = no delve (Forge's Cancel did the same).
     */
    @Override
    public CardCollectionView chooseCardsToDelve(final int genericAmount, final forge.game.card.CardCollection grave) {
        final int most = Math.min(genericAmount, grave.size());
        if (most == 0) return forge.game.card.CardCollection.EMPTY;
        forge.game.GameEntityViewMap<Card, forge.game.card.CardView> map = forge.game.GameEntityView.getMap(grave);
        List<forge.game.card.CardView> views = new ArrayList<>(map.getTrackableKeys());
        String title = "Delve: exile up to " + most + " card" + (most == 1 ? "" : "s") + " from your graveyard.";
        if (castBack.pending()) return forge.game.card.CardCollection.EMPTY;   // R18 undo
        castBack.here(castBack.active());   // R18 undo: the delve question offers the way back too
        List<forge.game.card.CardView> chosen;
        try {
            chosen = getGui().many(title, "Each one pays {1} of the cost; " + delveNeed(genericAmount, most), 0, most, views, null);
        } finally {
            castBack.here(false);
        }
        if (castBack.pending()) return forge.game.card.CardCollection.EMPTY;
        forge.game.card.CardCollection out = new forge.game.card.CardCollection();
        if (chosen != null) for (forge.game.card.CardView v : chosen) { Card c = map.get(v); if (c != null && out.size() < most) out.add(c); }
        return out;
    }

    /** 0.3.3 (A106: choosing none led straight to "Can't pay this"): "none is fine.", or how many the cast needs at least. */
    private String delveNeed(int generic, int most) {
        try {
            SpellAbility sa = currentSource();
            Card host = sa == null ? null : sa.getHostCard();
            if (host == null || !host.hasKeyword(Keyword.DELVE) || host.hasKeyword(Keyword.CONVOKE) || host.hasKeyword(Keyword.IMPROVISE)
                    || host.hasKeyword(Keyword.ASSIST) || sa.getPayCosts() == null || sa.getPayCosts().getTotalMana() == null) return "none is fine.";
            forge.game.mana.ManaCostBeingPaid owed = new forge.game.mana.ManaCostBeingPaid(sa.getPayCosts().getTotalMana());
            int coloured = owed.getConvertedManaCost() - owed.getUnpaidShards(forge.card.mana.ManaCostShard.GENERIC);
            int need = PayHelp.atLeast(coloured + generic, PayHelp.lifePips(owed, player.hasKeyword("PayLifeInsteadOf:B")), PayHelp.canMake(player, List.of()));
            return need == 0 ? "none is fine." : PayHelp.needText(need, most).trim();
        } catch (RuntimeException e) {
            return "none is fine.";
        }
    }

    /**
     * R15 engine-leftovers (G-13): the permanent chosen to sacrifice for an Offering or Emerge cast. Forge keeps it on the
     * spell (sacrificedAsOffering / sacrificedAsEmerge, the card marked "used to pay"), but each auto-pay preview of the
     * payment prompt (a TEST run of ComputerUtilMana.payManaCost: CostPayment.handleOfferings(test) at its end) clears
     * both. The Auto button (the real run) then found no offering, paid nothing, and the payment question came back
     * forever (Blast-Furnace Hellkite: 31 times); the chosen artifact was also listed as a mana source for its own
     * payment. HeadlessGui puts it back before every payment question (restoreCostSacrifice). Forge's own casting code
     * (PlaySpellAbility.payManaCost) kept its own copy, so manual tapping always worked.
     */
    private SpellAbility costSacSa;
    private Card costSacCard;

    @Override
    public CardCollectionView choosePermanentsToSacrifice(SpellAbility sa, int min, int max, CardCollectionView valid, String message) {
        CardCollectionView chosen = super.choosePermanentsToSacrifice(sa, min, max, valid, message);
        if (sa != null && (sa.isOffering() || sa.isEmerge()) && (Platform.ANDROID ? stackHas("forge.game.cost.CostAdjustment", 6)   // R21 android: no StackWalker there
                : StackWalker.getInstance().walk(frames -> frames.limit(6)
                .anyMatch(f -> f.getClassName().equals("forge.game.cost.CostAdjustment"))))) {
            costSacSa = sa;
            costSacCard = chosen == null || chosen.isEmpty() ? null : chosen.getFirst();
            if (costSacCard == null) {   // Forge then takes the cast back without a word (Patron of the Orochi with no Snake)
                String kw = sa.isOffering() ? "Offering" : "Emerge", host = sa.getHostCard() == null ? "This spell" : sa.getHostCard().getName();
                decider.note("notice", host + ": " + (valid == null || valid.isEmpty() ? "you have nothing to sacrifice for " + kw
                        : "nothing was chosen to sacrifice for " + kw) + ", so the cast was taken back.");
                // 0.3.3 (row CA-3: Elder Deep-Fiend, Cancel at the sacrifice: it was still cast at full price and the creature
                // sacrificed): the affordability check had left its own pick on the spell, so Forge didn't see that none was
                // chosen. The pick is cleared, and the cast is really taken back.
                forgetSacrifice(sa);
                castBack.request();
            }
        }
        return chosen;
    }

    /** 0.3.3 (row CA-3): no permanent is chosen for this Offering / Emerge cast. */
    private static void forgetSacrifice(SpellAbility sa) {
        Card offered = sa.getSacrificedAsOffering(), emerged = sa.getSacrificedAsEmerge();
        if (offered != null) offered.setUsedToPay(false);
        if (emerged != null) emerged.setUsedToPay(false);
        sa.resetSacrificedAsOffering();
        sa.resetSacrificedAsEmerge();
    }

    /** R15 engine-leftovers (G-13): see costSacSa. Called by HeadlessGui on the game thread before a payMana question. */
    void restoreCostSacrifice(SpellAbility sa) {
        try {
            if (sa == null || sa != costSacSa || costSacCard == null || !costSacCard.isInPlay()) return;
            if (sa.isOffering() && sa.getSacrificedAsOffering() == null) {
                sa.setSacrificedAsOffering(costSacCard);
                costSacCard.setUsedToPay(true);
            }
            if (sa.isEmerge() && sa.getSacrificedAsEmerge() == null) {
                sa.setSacrificedAsEmerge(costSacCard);
                costSacCard.setUsedToPay(true);
            }
        } catch (RuntimeException e) {
            // only a repair: never let it break a payment
        }
    }

    /** True if Forge's casting code (PlaySpellAbility, which aborts the cast on a null announcement) is asking. */
    private static boolean calledFromCasting() {
        if (Platform.ANDROID) return stackHas("forge.game.player.PlaySpellAbility", 8);   // R21 android: no StackWalker there
        return StackWalker.getInstance().walk(frames -> frames.limit(8)
                .anyMatch(f -> f.getClassName().equals("forge.game.player.PlaySpellAbility")));
    }

    /**
     * R21 android: Android has no java.lang.StackWalker. The same test from a Throwable's stack trace: is cls among the
     * first `frames` frames of the method that calls this (as StackWalker.walk(frames.limit(n)) from that method)?
     */
    static boolean stackHas(String cls, int frames) {
        StackTraceElement[] st = new Throwable().getStackTrace();
        for (int i = 1; i < st.length && i <= frames; i++) if (cls.equals(st[i].getClassName())) return true;   // [0] = stackHas
        return false;
    }

    @Override
    public Integer announceRequirements(SpellAbility ability, int min, int max, String announce) {
        if (castBack.pending() && calledFromCasting()) return null;   // R18 undo: backed out earlier in this cast: Forge takes it back
        int affordable = -1;
        try {
            forge.game.cost.Cost cost = ability.getPayCosts();
            forge.card.mana.ManaCost mana = cost == null ? null : "X".equals(announce) ? StackCost.xCost(ability) : cost.getTotalMana();
            boolean manaX = "X".equals(announce) && mana != null && mana.countX() > 0;
            boolean payAmount = announce != null && announce.toLowerCase().contains("mana");
            if (manaX || payAmount) {
                int[] avail = { 0 };
                player.runWithController(() -> avail[0] = ComputerUtilMana.getAvailableManaEstimate(player, true),
                        new PlayerControllerAi(getGame(), player, player.getOriginalLobbyPlayer()));
                int total = avail[0];
                int reduced = manaX ? genericReduction(ability, mana) : 0;   // R15 table-polish (LO-16): Ruby Medallion & co.
                affordable = manaX ? Math.max(0, (total - mana.getCMC() + reduced) / Math.max(1, mana.countX())) : total;
                if (manaX) affordable = CastBack.refineX(player, ability, affordable);   // R18 undo: "only black mana on X" counts Swamps only
            }
        } catch (RuntimeException e) {
            affordable = -1;   // only a hint: never let it break the question
        }
        numberAffordableMax = affordable;
        // QA3 N4: Cancel on "Choose X" while casting. Forge's PlaySpellAbility.announceValuesLikeX treats a null answer
        // as "cancel the cast" (the spell goes back where it came from, paid mana is refunded: rollbackAbility), and
        // Forge's own screen offers Cancel there (getInteger -> oneOrNone). Only that caller handles null: effects that
        // also call this while resolving (BidLife, ChooseNumber) and the "mandatory cost" path (chooseNumber -> one)
        // do not, so they get no Cancel.
        forge.game.cost.Cost payCosts = ability.getPayCosts();
        boolean mandatory = payCosts != null && payCosts.isMandatory();
        announceCancellable = !mandatory && calledFromCasting();
        // 0.3.3 (D54: "Choose amount of mana to pay for Minds Aglow", with no word about what the others paid): the total so far
        String join = ChoiceWords.joinForces(ability, announce);
        boolean casting = announceCancellable;
        try {
            if (join != null) return withSource(ability, () -> getGui().getInteger(join, min, max, min + 9));
            if (casting && "X".equals(announce)) targetableX = CastWhy.onlyX(ability);
            Integer x = super.announceRequirements(ability, min, max, announce);
            // 0.3.3 (PC-9: Repeal, Spell Blast: choose an X nothing has, and the card was back in your hand without a word)
            try {
                if (x != null && casting && "X".equals(announce) && CastWhy.xTargets(ability) && !CastWhy.targetableAt(ability, x))
                    decider.note("notice", ability.getHostCard().getName() + ": nothing to target with X = " + x + ", so the cast was taken back.");
            } catch (RuntimeException e) {
                // only words
            }
            return x;
        } finally {
            targetableX = List.of();
            numberAffordableMax = -1;
            announceCancellable = false;
        }
    }

    // ------------------------------------------------------------------ "source" of a question (QA round 2)

    /**
     * The spell or ability a question is about, innermost last: Forge's own entry points that know it (casting, choosing
     * a mode, a card, a number, yes/no) push it while they run. HeadlessGui adds the host card as "source" to the
     * decisions asked meanwhile, so the client can show the card the question is about.
     */
    private final java.util.Deque<SpellAbility> sources = new java.util.concurrent.ConcurrentLinkedDeque<>();

    /** The innermost spell/ability a question is about right now, or null. */
    SpellAbility currentSource() { return sources.peekLast(); }

    private <T> T withSource(SpellAbility sa, java.util.function.Supplier<T> body) {
        if (sa == null) return body.get();
        sources.addLast(sa);
        try {
            return body.get();
        } finally {
            sources.removeLastOccurrence(sa);
        }
    }

    @Override
    public boolean playChosenSpellAbility(SpellAbility chosenSa) {
        boolean ok;
        castBack.begin(chosenSa);   // R18 undo: the questions of this cast may offer the way back
        boolean held = decider.stops.holding();
        // 0.3.3 (FC7): a face-down card cast from exile (Gonti) is face up while its modes are asked: secret until it is on the stack
        Card secret = chosenSa.isSpell() ? forge.game.SecretExile.open(chosenSa.getHostCard(), player) : null;
        try {
            // 0.3.3 (E-8): a land's colour is asked before it is tapped: Cancel there, and nothing happened
            ok = (!chosenSa.isManaAbility() || askColourFirst(chosenSa, null)) && withSource(chosenSa, () -> super.playChosenSpellAbility(chosenSa));
        } catch (RuntimeException | Error e) {
            if (GoneSeat.in(e) == null || getGame().isGameOver()) throw e;
            GoneSeat.clear(getGame());   // 0.3.3 (E-1): this player left and the cast kept asking: it ends here
            ok = false;
        } finally {
            forge.game.SecretExile.close(secret);
            castBack.end();
            forgetColour();
        }
        undo.played(chosenSa, ok);   // Round 10: a cancelled cast changed nothing (Undo skips it)
        if (!ok) { askAfterCancel = true; holdAfterCancel = held || decider.stops.holding(); }   // (fb-0173: Hold pressed while casting too)
        // fb-0163: mana tapped at Hold's stop (two lands, then the spell) is not the action you held for: you keep the moment
        if (ok && heldStop && chosenSa.isManaAbility()) decider.stops.rearmHold();
        String back = ok ? null : undo.takeBackCancelled();   // 0.3.3 (E-8): Cancel takes back what was paid too
        if (back != null) {
            decider.undone(back);
            if (!decider.stops.enabled()) askAfterUndo = true;   // (smart stops: askAfterCancel)
        }
        if (ok) decider.rememberTargets(chosenSa);   // R14 engine: tell the player if it later fizzles / had no targets
        return ok;
    }

    /** How often one free cast is offered again after it was taken back (a client that always answers Cancel must end). */
    private static final int FREE_CAST_AGAIN = 5;

    /**
     * 0.3.3 (hunt batch 2 #20: cascade into Lightning Bolt, Cast, then Cancel at the target: the Bolt was gone to the bottom of the
     * library): a card an effect lets you cast (cascade, discover, rebound, suspend, madness, Etali...) was lost by the same
     * Cancel that takes back every other spell. Forge has already undone the cast by then (rollbackAbility: the card is back
     * where it was), so it is offered once more, saying where it goes if you don't (CR 733.1: back to before it was cast).
     * Only when a question was asked during the cast: a spell that can't be cast at all (no target) fails without one.
     */
    @Override
    public boolean playSaFromPlayEffect(SpellAbility tgtSA) {
        Game game = getGame();
        Card host = tgtSA.getHostCard();
        forge.game.zone.Zone from = game.getZoneOf(host);
        // these change the card before the cast (Forge turned it over, or another player decides): not repeatable here
        boolean once = host == null || from == null || tgtSA.hasParam("CastTransformed") || tgtSA.isCastFaceDown() || host.isFaceDown()
                || tgtSA.getControlledByPlayer() != null;
        // "exile it instead of putting it into your graveyard" waits as an effect in the command zone and is dropped with the cast
        List<Card> effects = new ArrayList<>();
        if (!once) for (Card c : player.getCardsIn(ZoneType.Command)) if (c.isImmutable()) effects.add(c);
        for (int i = 0; ; i++) {
            int asked = decider.decisionsAsked;
            if (super.playSaFromPlayEffect(tgtSA)) return true;
            if (once || i >= FREE_CAST_AGAIN || decider.decisionsAsked == asked || decider.hasConceded() || game.isGameOver()) return false;
            Card now = game.getCardState(host, null);
            if (now == null || !from.equals(game.getZoneOf(now)) || !offerAgain(tgtSA, now)) return false;
            tgtSA.setHostCard(now);
            for (Card e : effects) {
                if (player.getZone(ZoneType.Command).contains(e)) continue;
                player.getZone(ZoneType.Command).add(e);
                tgtSA.addRollbackEffect(e);
            }
        }
    }

    /** "Cast Lightning Bolt after all?" with the card, never answered for the player (the offer fields: HeadlessGui.offerOf). */
    private boolean offerAgain(SpellAbility tgtSA, Card card) {
        String ifNot = "If you don't, " + CastBack.ifNotCast(getGame().getStack().getResolvingAbility(), card, player) + ".";
        JsonObject offer = new JsonObject();
        offer.addProperty("verb", "cast");
        offer.addProperty("name", card.getName());
        offer.addProperty("zone", card.getZone().getZoneType().name());
        offer.addProperty("free", tgtSA.hasParam("WithoutManaCost"));
        offer.addProperty("ifNot", ifNot);
        offer.addProperty("again", true);
        forge.card.mana.ManaCost cost = tgtSA.getPayCosts() == null ? null : tgtSA.getPayCosts().getTotalMana();
        if (!tgtSA.hasParam("WithoutManaCost") && cost != null && !cost.isNoCost()) offer.addProperty("cost", cost.getSimpleString());
        JsonObject extra = new JsonObject();
        extra.addProperty("important", true);
        extra.add("card", ViewJson.card(card, player.getView()));
        extra.add("offer", offer);
        Decider.Options o = new Decider.Options();
        JsonObject ok = new JsonObject(), cancel = new JsonObject();   // as on the first offer
        ok.addProperty("button", "ok");
        cancel.addProperty("button", "cancel");
        o.add("Yes", ok);
        o.add("No", cancel);
        int id = decider.askOne("confirm", card.getName() + " isn't cast yet. Cast it after all? " + ifNot, o, extra);
        return id == 0 && !decider.hasConceded();
    }

    /** 0.3.3 (E-8): the colour picked before the land was tapped, for the question Forge asks once it is. */
    private volatile Card colourFor = null;
    private volatile byte colourPicked = 0;

    void forgetColour() { colourFor = null; colourPicked = 0; }

    record Picked(Card land, byte colour) {}

    /**
     * 0.3.3 (E-8: Unknown Shores asked its colour twice): the colour picked for a source that costs mana ({1}, {T}) waits while a
     * land is tapped for that {1}, which picks (or forgets) a colour of its own. Kept before that tap, put back after it.
     */
    Picked picked() { return new Picked(colourFor, colourPicked); }
    void picked(Picked p) { colourFor = p.land(); colourPicked = p.colour(); }

    /** 0.3.3 (E-8): the payment of the cast itself (not of a source's own {1}): Cancel can take all of it back. */
    boolean cancelTakesAllBack(SpellAbility paid) { return castBack.paidBy(paid) && undo.canTakeBackCast(); }

    /** 0.3.3 (E-8): a cast is open around the payment asked now, and cancelling that cast can take all of it back. */
    boolean castGoesBack() { return castBack.active() && undo.canTakeBackCast(); }

    /**
     * 0.3.3 (E-8: City of Brass asked its colour when it was already tapped, with no way back): asks the colour of the mana this
     * ability will make before anything is paid, with a Cancel. pay: the payment it is for (its needed colours only), or null.
     * False: cancelled, don't activate it.
     */
    boolean askColourFirst(SpellAbility ma, forge.gamemodes.match.input.InputPayMana pay) {
        forgetColour();
        byte offered = PayHelp.coloursToAsk(ma, pay);
        if (Integer.bitCount(offered & 0xFF) < 2) return true;
        if (pay != null && PayHelp.anyColourWillDo(player, ma, offered) != 0) return true;
        List<forge.card.MagicColor.Color> choices = new ArrayList<>(forge.card.ColorSet.fromMask(offered).getOrderedColors());
        String name = ma.getHostCard().getName();
        forge.card.MagicColor.Color[] got = { null };
        boolean go = castBack.ask("Leaves " + name + " untapped.", () -> got[0] = withSource(ma, () -> getGui().one("Select Mana to Produce", choices)));
        if (!go || got[0] == null) return false;
        colourPicked = got[0].getColorMask();
        colourFor = ma.getHostCard();
        return true;
    }

    // 0.3.4 (fb-0178): the mana, one entry each, that the source clicked in a payment is to make "in any combination of" colours
    private final java.util.Deque<Byte> splitMana = new java.util.concurrent.ConcurrentLinkedDeque<>();
    private volatile Card splitFor = null;

    void forgetSplit() { splitFor = null; splitMana.clear(); }

    private boolean splitting(SpellAbility sa) { return splitFor != null && sa != null && sa.isManaAbility() && sa.getHostCard() == splitFor; }

    /**
     * 0.3.4 (fb-0178: paying with Vivi Ornitier never asked how much blue and how much red; Forge took the first colour the cost
     * needed, once each turn and for good): asks before she is used, with a Cancel, but only when it matters (PayHelp.split).
     * False: cancelled, don't activate it.
     */
    boolean splitFirst(SpellAbility ma, forge.gamemodes.match.input.InputPayMana pay) {
        forgetSplit();
        PayHelp.Split s = PayHelp.split(ma, pay);
        if (s == null) return true;
        java.util.Map<Byte, Integer> made = s.plan();
        if (made == null) {
            java.util.Map<Object, Integer> most = new java.util.LinkedHashMap<>();
            for (java.util.Map.Entry<Byte, Integer> e : s.most().entrySet()) most.put(forge.card.MagicColor.Color.fromByte(e.getKey()), e.getValue());
            java.util.Map<Byte, Integer> got = new java.util.LinkedHashMap<>();
            boolean go = castBack.ask("Doesn't use " + ma.getHostCard().getName() + ".", () -> withSource(ma, () -> {
                java.util.Map<Object, Integer> r = getGui().assignGenericAmount(forge.game.card.CardView.get(ma.getHostCard()), most, s.amount(), false, "mana");
                if (r != null) for (java.util.Map.Entry<Object, Integer> e : r.entrySet()) if (e.getKey() instanceof forge.card.MagicColor.Color c) got.put(c.getColorMask(), e.getValue());
                return null;
            }));
            if (!go) return false;
            made = got;
        }
        for (java.util.Map.Entry<Byte, Integer> e : made.entrySet()) for (int i = 0; i < e.getValue(); i++) splitMana.add(e.getKey());
        splitFor = ma.getHostCard();
        return true;
    }

    /**
     * R15 sweep (P20, Dualcaster Mage "choose target instant or sorcery spell"): a TRIGGER's targets are chosen while it goes
     * on the stack, with no click prompt open and nothing resolving, so its questions (stack-target lists above all) had no
     * "source". Push the ability while its targets and trigger questions are asked, as the casting entry points do.
     */
    @Override
    public boolean chooseTargetsFor(SpellAbility currentAbility) {
        if (castBack.pending()) return false;   // R18 undo: backed out earlier in this cast: Forge takes it back
        forge.gamemodes.match.input.Input openBefore = getInputQueue().getInput();
        try {
            return withSource(currentAbility, () -> super.chooseTargetsFor(currentAbility));
        } catch (StackOverflowError e) {   // R15 engine-leftovers: see tooDeep
            tooDeep(openBefore, "choosing targets");
            return false;   // Forge: no targets chosen (the spell or ability is taken back)
        }
    }

    @Override
    public boolean playTrigger(Card host, forge.game.trigger.WrappedAbility wrapperAbility, boolean isMandatory) {
        return withSource(wrapperAbility, () -> super.playTrigger(host, wrapperAbility, isMandatory));   // R15 sweep (P20)
    }

    /**
     * 0.3.3 (row CA-13: rebound and Isochron Scepter asked twice, "Use triggered ability?" and then the offer itself): a "you may"
     * trigger that only makes an offer goes straight to the offer, where No / Cancel means the same. Miracle's first question
     * stays (it reveals the card), in words that say so.
     */
    @Override
    public boolean confirmTrigger(forge.game.trigger.WrappedAbility wrapper) {
        // 0.3.3 (D49: _____ Goblin asked "Use triggered ability?", and Yes did nothing without a sticker sheet)
        try {
            SpellAbility sa = wrapper.getWrappedAbility();
            if (sa != null && sa.getApi() == forge.game.ability.ApiType.PutSticker
                    && forge.game.ability.effects.PutStickerEffect.availableStickers(sa, player).isEmpty()) return false;
        } catch (RuntimeException e) {
            // ask
        }
        if (CastQuestions.onlyAnOffer(wrapper)) { offered = wrapper.getWrappedAbility(); return true; }
        String miracle = CastQuestions.miracleQuestion(wrapper);
        if (miracle != null) return forge.gamemodes.match.input.InputConfirm.confirm(this, wrapper, miracle);
        return super.confirmTrigger(wrapper);
    }

    /** 0.3.3 (row CA-13): the last ability confirmTrigger let through to its own offer: declining that offer is the whole answer. */
    private SpellAbility offered;

    /** 0.3.3 (rows CA-6b, A43): the modes on offer in the open mode question (the ones no longer offered are chosen), else empty. */
    private List<forge.game.spellability.AbilitySub> modesOnOffer = List.of();
    private SpellAbility modesOf;
    List<forge.game.spellability.AbilitySub> modesOnOffer() { return modesOnOffer; }
    SpellAbility modesOf() { return modesOf; }

    @Override
    public List<forge.game.spellability.AbilitySub> chooseModeForAbility(SpellAbility sa, List<forge.game.spellability.AbilitySub> possible,
                                                                         int min, int num, boolean allowRepeat) {
        // R18 undo: a spell's modes may be backed out of (Forge's mode list has no cancel); no modes = the cast stops later
        if (castBack.pending()) return new ArrayList<>();
        boolean back = castBack.offers(sa);
        castBack.here(back);
        castBack.modes(true);
        modesOnOffer = allowRepeat ? List.of() : new ArrayList<>(possible);
        modesOf = sa;
        try {
            List<forge.game.spellability.AbilitySub> chosen = withSource(sa, () -> super.chooseModeForAbility(sa, possible, min, num, allowRepeat));
            return castBack.pending() ? new ArrayList<>() : chosen;
        } finally {
            castBack.here(false);
            castBack.modes(false);
            modesOnOffer = List.of();
            modesOf = null;
        }
    }

    /**
     * R18 undo: the multikicker / replicate / squad count (Forge: "Choose Amount for Multikicker: {2}", no cancel) says the
     * most this player can afford ("affordableMax") and offers the way back; a one-time keyword cost (conspire, casualty,
     * offspring: Forge's yes / no) gets a third answer, Cancel, that backs out of the whole cast.
     */
    @Override
    public int chooseNumberForKeywordCost(SpellAbility sa, forge.game.cost.Cost cost, forge.game.keyword.KeywordInterface keyword, String prompt, int max) {
        if (castBack.pending()) return 0;
        boolean back = castBack.offers(sa);
        if (max <= 0) return 0;
        // 0.3.3 (new-cards audit #6): a one-time keyword cost that can't be paid (Casualty with no creature that big, Conspire
        // without two untapped creatures sharing a colour) isn't asked: "Yes" took the cast back without a word
        try { if (max == 1 && cost != null && !cost.canPay(sa, player, false)) return 0; } catch (RuntimeException e) { /* ask */ }
        // 0.3.3 (channel review): Harmonize's "Tap creature?" comes after our own question (chooseNumber), which already
        // offered only creatures that can tap: "Don't tap" (power 0) is no, a creature picked there is yes
        // Only Harmonize's own cost ("tapXType<1/Creature.powerEQn>"): a Casualty or Conspire on the same spell is still asked.
        if (max == 1 && sa != null && sa.isHarmonize() && cost != null) {
            try {
                String harmonize = null;
                for (forge.game.cost.CostPart part : cost.getCostParts())
                    if (String.valueOf(part.getType()).contains("powerEQ")) harmonize = String.valueOf(part.getType());
                if (harmonize != null) {
                    if (harmonize.contains("powerEQ0")) return 0;
                    return cost.canPay(sa, player, false) ? 1 : 0;
                }
            }
            catch (RuntimeException e) { /* ask */ }
        }
        if (max == 1) {
            if (!back) return super.chooseNumberForKeywordCost(sa, cost, keyword, prompt, max);
            return withSource(sa, () -> {
                Decider.Options o = new Decider.Options();
                o.add("Yes");
                o.add("No");
                int cancel = o.add("Cancel", castBack.option(null));
                int id = decider.askOne("confirm", prompt, o, null);
                if (id == cancel) { castBack.request(); return 0; }
                return id == 0 ? 1 : 0;
            });
        }
        numberAffordableMax = CastBack.affordableTimes(player, sa, cost);
        announceCancellable = back;   // HeadlessGui.getInteger: a "Cancel" option (castBack), null when chosen
        try {
            Integer v = withSource(sa, () -> getGui().getInteger(prompt, 0, max, 9));
            if (v == null) { if (back) castBack.request(); return 0; }
            return Math.max(0, Math.min(max, v));
        } finally {
            numberAffordableMax = -1;
            announceCancellable = false;
        }
    }

    /**
     * 0.3.3 (new-cards audit #8: Celestial Reunion listed every creature type, and one you can't behold twice took the cast
     * back): when the card's own cost beholds N creatures of the chosen type, only types you can show N of (in hand or on
     * your battlefield) are offered; if none qualify, the full list (Forge refuses as before).
     */
    @Override
    public String chooseSomeType(final String kindOfType, final SpellAbility sa, final java.util.Collection<String> validTypes, final boolean isOptional) {
        java.util.Collection<String> types = validTypes;
        try {
            int need = 0;
            Card host = sa == null ? null : sa.getHostCard();
            if ("Creature".equals(kindOfType) && host != null) {
                java.util.regex.Pattern behold = java.util.regex.Pattern.compile("Behold<(\\d+)/[^>]*ChosenType");
                for (forge.game.staticability.StaticAbility st : host.getStaticAbilities()) {
                    java.util.regex.Matcher m = behold.matcher(st.getParamOrDefault("Cost", ""));
                    if (m.find()) need = Math.max(need, Integer.parseInt(m.group(1)));
                }
            }
            if (need > 0) {
                List<Card> pool = new ArrayList<>(player.getCardsIn(ZoneType.Hand));
                pool.addAll(player.getCardsIn(ZoneType.Battlefield));
                pool.remove(host);
                List<String> ok = new ArrayList<>();
                for (String t : validTypes) {
                    int n = 0;
                    for (Card c : pool) if (c.isCreature() && c.getType().hasCreatureType(t)) n++;
                    if (n >= need) ok.add(t);
                }
                if (!ok.isEmpty()) types = ok;
            }
        } catch (RuntimeException e) {
            types = validTypes;
        }
        java.util.Collection<String> offered = types;
        return withSource(sa, () -> super.chooseSomeType(kindOfType, sa, offered, isOptional));
    }

    /** R18 undo: the optional-costs list (kicker, entwine, gift, buyback; Forge: no cancel) offers the way back. */
    @Override
    public List<forge.game.spellability.OptionalCostValue> chooseOptionalCosts(SpellAbility chosen, List<forge.game.spellability.OptionalCostValue> optionalCost) {
        if (castBack.pending()) return new ArrayList<>();
        // 0.3.3 (new-cards audit #6): Forge lists optional costs that can't be paid ("behold a Dragon" with no Dragon, Bargain
        // with nothing to sacrifice, Teamwork, non-mana kickers); choosing one silently took the cast back. Mana parts
        // always count as payable here, so ordinary kickers are unchanged.
        optionalCost = new ArrayList<>(optionalCost);
        optionalCost.removeIf(v -> { try { return !v.getCost().canPay(chosen, player, false); } catch (RuntimeException e) { return false; } });
        if (optionalCost.isEmpty()) { nothingToTarget(chosen, false); return optionalCost; }
        // 0.3.3 (row CA-4: Raven's Crime from the graveyard: "None" dropped the retrace discard and the cast silently failed): from
        // the graveyard with no other permission, that discard is the only way to cast it, so it isn't a choice: it is always
        // paid (the card to discard is asked for later, with Cancel). Any other optional cost is still asked.
        List<forge.game.spellability.OptionalCostValue> must = new ArrayList<>();
        forge.game.spellability.OptionalCostValue discard = CastQuestions.graveyardDiscard(chosen, optionalCost);
        if (discard != null) { must.add(discard); optionalCost.remove(discard); }
        if (optionalCost.isEmpty()) return must;
        castBack.here(castBack.offers(chosen));
        optionalFor = chosen;
        try {
            List<forge.game.spellability.OptionalCostValue> out = super.chooseOptionalCosts(chosen, optionalCost);
            if (castBack.pending() || out == null) return new ArrayList<>();
            if (!must.isEmpty()) { out = new ArrayList<>(out); out.addAll(must); }
            // 0.3.3 (hunt batch 1 #7): without the kicker / gift there is nothing to target (Tear Asunder with only a creature):
            // declining it is not a legal cast, so the cast is taken back and the player is told why
            if (out.isEmpty()) nothingToTarget(chosen, true);
            return out;
        } finally {
            castBack.here(false);
            optionalFor = null;
        }
    }

    /** 0.3.3 (row CA-11b): the spell whose optional costs are being asked (HeadlessGui names its gift), else null. */
    SpellAbility optionalFor;

    /**
     * 0.3.3 (row CA-11c: "Choose cards to Splice onto" showed no cost and had no Cancel): the prompt says what each card adds, with
     * the ones that surely can't be paid marked; Cancel takes the cast back like at every other casting question.
     */
    @Override
    public List<Card> chooseCardsForSplice(SpellAbility sa, List<Card> cards) {
        if (castBack.pending()) return new ArrayList<>();
        List<String> costs = new ArrayList<>();
        ChainPay.Board[] board = { null };
        for (Card c : cards) {
            forge.game.cost.Cost cost = CastQuestions.spliceCost(c);
            if (cost == null) continue;
            boolean dear = cost.getTotalMana() != null && !cost.getTotalMana().isZero() && CastQuestions.surelyTooDear(sa, List.of(cost.getTotalMana()), player, board);
            costs.add(c.getName() + " " + cost.toSimpleString() + (dear ? " (not enough mana)" : ""));
        }
        forge.game.GameEntityViewMap<Card, forge.game.card.CardView> map = forge.game.GameEntityView.getMap(cards);
        String title = "Splice onto " + (sa.getHostCard() == null ? "this spell" : sa.getHostCard().getName()) + "? Each card you choose adds its cost: "
                + String.join(", ", costs) + ".";
        castBack.here(castBack.offers(sa));
        List<forge.game.card.CardView> chosen;
        try {
            chosen = withSource(sa, () -> getGui().many(title, "None is fine.", 0, map.size(), new ArrayList<>(map.getTrackableKeys()), sa.getHostCard().getView()));
        } finally {
            castBack.here(false);
        }
        List<Card> out = new ArrayList<>();
        if (!castBack.pending() && chosen != null) for (forge.game.card.CardView v : chosen) { Card c = map.get(v); if (c != null) out.add(c); }
        return out;
    }

    // ------------------------------------------------------------------ assist (rows CA-10b, CA-21, D59, D60, D61)

    /**
     * 0.3.3 (rows CA-10b, D59: an AI asked to assist gave nothing, and nobody said so): the question names the spell, "Nobody" is
     * its own answer (it was a Cancel that didn't cancel), Cancel takes the cast back, and an AI that never helps you (Forge:
     * only allies do) says so before the payment.
     */
    @Override
    public Player choosePlayerToAssistPayment(forge.util.collect.FCollectionView<Player> optionList, SpellAbility sa, String title, int max) {
        if (castBack.pending() || decider.hasConceded() || optionList.isEmpty()) return null;
        String what = sa.getHostCard() == null ? "this spell" : sa.getHostCard().getName();
        List<Player> who = new ArrayList<>();
        Decider.Options o = new Decider.Options();
        for (Player p : optionList) {
            JsonObject extra = new JsonObject();
            extra.addProperty("player", p.getName());
            o.add(p.getName(), extra);
            who.add(p);
        }
        o.add("Nobody");
        int cancel = castBack.active() && castBack.offers(sa) ? o.add("Cancel", castBack.option(null)) : -1;
        int id = withSource(sa, () -> decider.askOne("choose", "Assist: who do you ask to help pay for " + what + "? They may pay up to {" + max + "}.", o, null));
        // 0.3.3 (CA-21: you conceded at this question and a friend was asked to pay for your spell): the answer of somebody who left is 0,
        // which is the first friend here. Nobody helps; the payment that follows is cancelled as for everyone who left
        if (gone()) return null;
        if (id == cancel) { castBack.request(); return null; }
        if (id >= who.size()) return null;
        Player p = who.get(id);
        if (p.getController() instanceof PlayerControllerAi && !p.getAllies().contains(player)) {
            decider.note("notice", p.getName() + " won't help pay for " + what + ".");
            return null;   // what its answer would be (AiController.attemptToAssist: only allies help)
        }
        return p;
    }

    /** 0.3.3 (rows CA-21, D60): the spell this player is asked to help pay for, else null. */
    SpellAbility assisting;

    @Override
    public boolean helpPayForAssistSpell(forge.game.mana.ManaCostBeingPaid cost, SpellAbility sa, int max, int requested) {
        int before = cost.getGenericManaAmount();
        assisting = sa;
        try {
            int[] avail = { -1 };
            try {
                player.runWithController(() -> avail[0] = ComputerUtilMana.getAvailableManaEstimate(player, true),
                        new PlayerControllerAi(getGame(), player, player.getOriginalLobbyPlayer()));
            } catch (RuntimeException e) { /* no hint */ }
            numberAffordableMax = avail[0];
            return super.helpPayForAssistSpell(cost, sa, max, requested);
        } finally {
            assisting = null;
            numberAffordableMax = -1;
            int paid = before - cost.getGenericManaAmount();
            if (sa.getActivatingPlayer() != null && sa.getActivatingPlayer().getController() instanceof BridgeController caster && caster != this)
                caster.decider.note("notice", player.getName() + (paid > 0 ? " pays {" + paid + "} for " : " won't help pay for ")
                        + (sa.getHostCard() == null ? "your spell" : sa.getHostCard().getName()) + ".");
        }
    }

    /** "Alice is casting Huddle Up. How much of its cost will you pay? (up to {2})" (it was "Alice trying to cast (Two target ..."). */
    static String assistQuestion(String caster, String spell, int max) {
        return caster + " is casting " + spell + ". How much of its cost will you pay? (up to {" + max + "})";
    }

    /** 0.3.3 (hunt batch 1 #7): cast without its kicker / gift and nothing to target then: take the cast back and say why. */
    private void nothingToTarget(SpellAbility chosen, boolean asked) {
        if (!Boolean.FALSE.equals(CastWhy.flagBranchTargetable(chosen, false))) return;
        Card h = chosen.getHostCard();
        if (!castBack.offers(chosen)) {
            // 0.3.3 (hunt: a cascaded Tear Asunder said "the cast was taken back" on its way to the bottom of the library): a spell
            // an effect lets you cast isn't taken back here; Forge's cast fails, and playSaFromPlayEffect offers it again when a
            // question was asked. So say what happens to the card.
            decider.note("notice", (h == null ? "That spell" : h.getName()) + " has nothing to target unless you pay its kicker (or promise its gift), so it isn't cast. "
                    + (asked ? "Unless you cast it after all, " : "Now ") + CastBack.ifNotCast(getGame().getStack().getResolvingAbility(), h, player) + ".");
            return;
        }
        castBack.request();
        decider.note("notice", (h == null ? "That spell" : h.getName()) + " has nothing to target unless you pay its kicker (or promise its gift), so the cast was taken back");
    }

    /** R18 undo: convoke / improvise (Forge: no cancel) offers the way back; HeadlessGui adds the option to the click prompt. */
    @Override
    public Map<Card, forge.card.mana.ManaCostShard> chooseCardsForConvokeOrImprovise(SpellAbility sa, forge.card.mana.ManaCost manaCost,
                                                                                     CardCollectionView untappedCards, boolean artifacts, boolean creatures, Integer maxReduction) {
        if (castBack.pending()) return new java.util.HashMap<>();
        castBack.here(castBack.offers(sa));
        try {
            Map<Card, forge.card.mana.ManaCostShard> out = super.chooseCardsForConvokeOrImprovise(sa, manaCost, untappedCards, artifacts, creatures, maxReduction);
            return castBack.pending() ? new java.util.HashMap<>() : out;
        } finally {
            castBack.here(false);
        }
    }

    /** R18 undo: after a back-out, the cost is refused before any part of it is paid (Forge then takes the cast back). */
    @Override
    public forge.game.cost.CostDecisionMakerBase getCostDecisionMaker(Player p, SpellAbility ability, boolean effect, String prompt) {
        if (castBack.pending() && !effect) return new CastBack.Refuse(p, ability);
        return super.getCostDecisionMaker(p, ability, effect, prompt);
    }

    /** R18 undo: after a back-out the mana part (the first one Forge pays) fails too. */
    @Override
    public boolean payManaCost(forge.card.mana.ManaCost toPay, forge.game.cost.CostPartMana costPartMana, SpellAbility sa, String prompt,
                               forge.game.mana.ManaConversionMatrix matrix, boolean effect) {
        if (castBack.pending() && !effect) return false;
        return super.payManaCost(toPay, costPartMana, sa, prompt, matrix, effect);
    }

    /** R18 undo: a back-out at delve / convoke (asked inside the mana payment) ends it before the mana is asked for. */
    @Override
    public boolean applyManaToCost(forge.game.mana.ManaCostBeingPaid toPay, SpellAbility ability, String prompt,
                                   forge.game.mana.ManaConversionMatrix matrix, boolean effect) {
        if (castBack.pending() && !effect) return false;
        return super.applyManaToCost(toPay, ability, prompt, matrix, effect);
    }

    @Override
    public CardCollectionView chooseCardsForEffect(CardCollectionView sourceList, SpellAbility sa, String title, int min, int max,
                                                   boolean isOptional, Map<String, Object> params) {
        String t = sa != null && sa.getHostCard() != null ? HeadlessGui.plainer(sa.getHostCard().getName(), title) : title;   // 0.3.3 (staples audit #8)
        return withSource(sa, () -> super.chooseCardsForEffect(sourceList, sa, ChoiceWords.title(sa, t), min, max, isOptional, params));
    }

    @Override
    public <T extends GameEntity> T chooseSingleEntityForEffect(forge.util.collect.FCollectionView<T> optionList,
                                                                forge.game.player.DelayedReveal delayedReveal, SpellAbility sa, String title,
                                                                boolean isOptional, Player targetedPlayer, Map<String, Object> params) {
        if (!isOptional && gone()) {   // 0.3.3 (E-1)
            decider.checkGone();
            for (T t : optionList) if (!t.getName().startsWith("--")) return t;   // "--ON THE STACK:--" is a heading
        }
        if (sa != null && sa.getApi() == forge.game.ability.ApiType.ChoosePlayer) onlyChoiceFor = !isOptional && optionList.size() == 1 ? sa : null;   // 0.3.3 (row CA-26)
        forge.util.collect.FCollectionView<T> playable = withoutExtraLands(optionList, sa);
        if (playable.isEmpty() && !optionList.isEmpty()) return null;   // Forge's "nothing (more) to play"
        return withSource(sa, () -> super.chooseSingleEntityForEffect(playable, delayedReveal, sa, ChoiceWords.title(sa, title), isOptional, targetedPlayer, params));
    }

    /**
     * 0.3.3 (D-65: Runestone Caverns in the Dungeon of the Mad Mage: after the first exiled land a second one was offered, and
     * choosing it did nothing): in "you may play those cards", a land you can't play now is left out, with a word why.
     */
    private <T extends GameEntity> forge.util.collect.FCollectionView<T> withoutExtraLands(forge.util.collect.FCollectionView<T> list, SpellAbility sa) {
        try {
            if (sa == null || sa.getApi() != forge.game.ability.ApiType.Play || !sa.hasParam("Optional") || sa.hasParam("ValidSA")) return list;
            forge.util.collect.FCollection<T> keep = new forge.util.collect.FCollection<>();
            List<String> out = new ArrayList<>();
            for (T t : list) {
                if (t instanceof Card c && c.isLand() && !c.isFaceDown() && !spellHalf(c)
                        && (!getGame().getPhaseHandler().isPlayerTurn(player) || !player.canPlayLand(c, true, null))) out.add(c.getName());
                else keep.add(t);
            }
            if (out.isEmpty()) return list;
            if (keep.isEmpty()) decider.note("notice", andList(out) + ": you can't play " + (out.size() == 1 ? "that land" : "those lands") + " right now.");
            return keep;
        } catch (RuntimeException e) {
            return list;
        }
    }

    /**
     * 0.3.3 (D-65: Lindblum exiled by Runestone Caverns with the land drop used wasn't offered, though Mage Siege could be cast):
     * a land whose adventure half or back face is a spell. A Pathway (land on both sides) has none.
     */
    private static boolean spellHalf(Card c) {
        for (forge.card.CardStateName s : List.of(forge.card.CardStateName.Secondary, forge.card.CardStateName.Backside))
            if (c.hasState(s) && (s == forge.card.CardStateName.Secondary || c.isModal()) && !c.getState(s).getType().isLand()) return true;
        return false;
    }

    @Override
    public <T extends GameEntity> List<T> chooseEntitiesForEffect(forge.util.collect.FCollectionView<T> optionList, int min, int max,
                                                                  forge.game.player.DelayedReveal delayedReveal, SpellAbility sa, String title,
                                                                  Player targetedPlayer, Map<String, Object> params) {
        return withSource(sa, () -> super.chooseEntitiesForEffect(optionList, min, max, delayedReveal, sa, ChoiceWords.title(sa, title), targetedPlayer, params));
    }

    @Override
    public int chooseNumber(SpellAbility sa, String title, int min, int max) {
        // 0.3.3 (new-cards audit #7): Harmonize asked "Choose power of creature to tap" 0..max, also powers no untapped creature
        // has (the cast was then undone after payment): offer the creatures that can really be tapped
        if (sa != null && sa.isHarmonize() && title != null && title.startsWith("Choose power")) {
            java.util.TreeMap<Integer, String> by = new java.util.TreeMap<>();
            for (Card c : player.getCreaturesInPlay())
                if (forge.game.card.CardPredicates.CAN_TAP.test(c) && c.getNetPower() > 0 && c.getNetPower() <= Math.max(max, 0))
                    by.merge(c.getNetPower(), c.getName(), (a, x) -> a.contains(x) ? a : a + " / " + x);
            if (by.isEmpty()) return 0;
            List<Integer> vals = new ArrayList<>(by.keySet());
            Decider.Options o = new Decider.Options();
            o.add("Don't tap a creature");
            for (int v : vals) o.add("Tap " + by.get(v) + ": {" + v + "} less");
            int id = withSource(sa, () -> decider.askOne("choose", "Harmonize: tap a creature to pay less?", o));
            return id <= 0 ? 0 : vals.get(id - 1);
        }
        // 0.3.3 (row CA-21, D60: the assist question never named the spell)
        if (assisting != null && assisting == sa && sa.getHostCard() != null && sa.getActivatingPlayer() != null) {
            String ask = assistQuestion(sa.getActivatingPlayer().getName(), sa.getHostCard().getName(), max);
            return withSource(sa, () -> super.chooseNumber(sa, ask, min, max));
        }
        // 0.3.3 (row CA-16: Ob Nixilis' "Choose X for Casualty" had no Cancel, the next question did): asked like every other X
        if ("Choose X for Casualty".equals(title)) {
            if (castBack.pending() || max <= min) return min;
            if (castBack.offers(sa)) {
                announceCancellable = true;
                try {
                    Integer x = withSource(sa, () -> getGui().getInteger(title, min, max, 9));
                    if (x == null) { castBack.request(); return min; }
                    return x;
                } finally {
                    announceCancellable = false;
                }
            }
        }
        // R15 boards-b: Forge lists EVERY number from min to max as a choice (getGui().one) unless max is Integer.MAX_VALUE, so
        // "pay any amount of life" (Plague of Vermin at 1,000,000 life) or energy built a decision with a million options
        // (~40 MB). A long range is asked like X instead: one "number" question (HeadlessGui.getInteger, same 40 limit).
        if (max - (long) min > 40 && max != Integer.MAX_VALUE) {
            return withSource(sa, () -> {
                Integer n = getGui().getInteger(title, min, max, 9);
                return n == null ? min : n;
            });
        }
        return withSource(sa, () -> super.chooseNumber(sa, title, min, max));
    }

    /**
     * 0.3.3 (E-1): this player conceded, lost or left, or the game is over. Nobody is asked any more, and some of Forge's effects
     * ask again until they get an answer ("You must choose", "Cancel the search?" No): those get the answer that goes on.
     */
    private boolean gone() { return decider.hasConceded() || getGame().isGameOver(); }

    /** 0.3.3 (E-1): who left moves none of their own cards any more: those left the game with them. */
    @Override
    public Card chooseSingleCardForZoneChange(ZoneType destination, List<ZoneType> origin, SpellAbility sa, forge.game.card.CardCollection fetchList,
                                              forge.game.player.DelayedReveal delayedReveal, String selectPrompt, boolean isOptional, Player chooser) {
        if (!gone()) return searching(sa, true, () -> super.chooseSingleCardForZoneChange(destination, origin, sa, fetchList, delayedReveal, selectPrompt, isOptional, chooser));
        decider.checkGone();
        if (!isOptional) for (Card c : fetchList) if (c.getOwner() != null && !c.getOwner().hasLost()) return c;
        return null;
    }

    /** fb-0198: what the open search says about choosing too few (ChoiceWords.allOrNothing), for HeadlessGui; null outside such a search. */
    volatile JsonObject allOrNothing;

    @Override
    public List<Card> chooseCardsForZoneChange(ZoneType destination, List<ZoneType> origin, SpellAbility sa, forge.game.card.CardCollection fetchList,
                                               int min, int max, forge.game.player.DelayedReveal delayedReveal, String selectPrompt, Player chooser) {
        // "Select up to 3 cards" is Forge's sentence for every such search; here fewer is no use
        String ask = selectPrompt != null && ChoiceWords.allOrNothing(sa, false) != null ? selectPrompt.replace("Select up to ", "Select ") : selectPrompt;
        return searching(sa, false, () -> super.chooseCardsForZoneChange(destination, origin, sa, fetchList, min, max, delayedReveal, ask, chooser));
    }

    private <T> T searching(SpellAbility sa, boolean oneByOne, java.util.function.Supplier<T> ask) {
        allOrNothing = ChoiceWords.allOrNothing(sa, oneByOne);
        try { return ask.get(); } finally { allOrNothing = null; }
    }

    @Override
    public forge.game.card.CardCollection chooseCardsForEffectMultiple(Map<String, forge.game.card.CardCollection> validMap, SpellAbility sa, String title, boolean isOptional) {
        forge.game.card.CardCollection picked = super.chooseCardsForEffectMultiple(validMap, sa, title, isOptional);
        if (picked.isEmpty() && !isOptional && gone()) for (forge.game.card.CardCollection c : validMap.values()) if (!c.isEmpty()) picked.add(c.get(0));
        return picked;
    }

    @Override
    public boolean confirmAction(SpellAbility sa, forge.game.player.PlayerActionConfirmMode mode, String message,
                                 List<String> options, Card cardToShow, Map<String, Object> params) {
        // 0.3.3 (E-1): "Cancel the search?", "Cancel choosing?" (all that Forge asks with these two): yes, No asks again
        if ((mode == forge.game.player.PlayerActionConfirmMode.ChangeZoneGeneral || mode == forge.game.player.PlayerActionConfirmMode.OptionalChoose) && gone()) return true;
        // 0.3.3 (row CA-13: declining Isochron Scepter's imprint was followed by "Cancel Search?")
        if (sa != null && sa == offered && mode == forge.game.player.PlayerActionConfirmMode.ChangeZoneGeneral && CastQuestions.cancelSearch(message)) return true;
        // 0.3.3 (rows CA-18, D35: "Search your graveyard?" with nothing there to return): see CastQuestions.zoneQuestion
        CastQuestions.ZoneQuestion zone = CastQuestions.zoneQuestion(sa, mode, message, player);
        if (zone != null && !zone.ask()) return false;
        String asked = zone != null ? zone.text() : message;
        String own = null;   // 0.3.3 (D72 Oath of Druids, D92 myriad, F-15 optional sacrifices, F-12 tempting offers)
        try { own = ChoiceWords.digUntil(sa, message); if (own == null) own = ChoiceWords.copyPermanent(sa, message);
            if (own == null) own = ChoiceWords.sacrifice(sa, message); if (own == null) own = ChoiceWords.offered(sa, player, message); } catch (RuntimeException e) { /* Forge's words */ }
        String m = own != null ? own : sa != null && sa.getHostCard() != null ? HeadlessGui.plainer(sa.getHostCard().getName(), asked) : asked;   // 0.3.3 (staples audit #8)
        return withSource(sa, () -> super.confirmAction(sa, mode, m, options, cardToShow, params));
    }

    // ------------------------------------------------------------------ 0.3.3 checklist: votes, directions, bare choices

    /**
     * 0.3.3 (D51: "Expropriate Vote:" with no word about the votes already cast; D53: Illusion of Choice asked four times, never
     * whose vote): Forge hands over the votes so far and the voter, and its own controller drops both. A secret vote stays secret.
     */
    @Override
    public Object vote(SpellAbility sa, String prompt, List<Object> options, com.google.common.collect.ListMultimap<Object, Player> votes,
                       Player forPlayer, boolean optional) {
        String ask = prompt;
        try {
            ask = ChoiceWords.vote(sa.getHostCard().getName(), ChoiceWords.tally(sa, votes == null ? null : votes.asMap(), player),
                    forPlayer == null || forPlayer == player ? null : forPlayer.getName());
        } catch (RuntimeException e) {
            // Forge's words
        }
        String q = ask;
        return withSource(sa, () -> super.vote(sa, q, options, votes, forPlayer, optional));
    }

    /** 0.3.3 (D74: Torment of Hailfire and Archangel of Strife asked just "Choose"): the card, and what a one-word choice does. */
    @Override
    public List<SpellAbility> chooseSpellAbilitiesForEffect(List<SpellAbility> spells, SpellAbility sa, String title, int num, Map<String, Object> params) {
        String ask = title;
        try { ask = ChoiceWords.choose(sa, title, spells, num); } catch (RuntimeException e) { /* Forge's words */ }
        String q = ask;
        return withSource(sa, () -> super.chooseSpellAbilitiesForEffect(spells, sa, q, num, params));
    }

    /** 0.3.3 (D63: "Left / Right" named nobody; the choice decides whom you may attack): the next player on each side. */
    @Override
    public boolean chooseBinary(SpellAbility sa, String question, BinaryChoiceType kind, Boolean defaultVal) {
        if (kind == BinaryChoiceType.LeftOrRight) {
            try {
                Player l = getGame().getNextPlayerAfter(player, forge.game.Direction.Left), r = getGame().getNextPlayerAfter(player, forge.game.Direction.Right);
                List<String> labels = ChoiceWords.directions(l == null ? null : l.getName(), r == null ? null : r.getName());
                return withSource(sa, () -> forge.gamemodes.match.input.InputConfirm.confirm(this, sa, question, defaultVal == null || defaultVal, labels));
            } catch (RuntimeException e) {
                // Forge's two buttons
            }
        }
        if (kind == BinaryChoiceType.HeadsOrTails && sa != null && sa.getHostCard() != null) {   // 0.3.3 (D44): the flips before this one
            String so = decider.flips.soFar(sa.getHostCard().getName(), "you");
            decider.callingFlip = !so.isEmpty();
            try {
                return super.chooseBinary(sa, question + (so.isEmpty() ? "" : "." + so), kind, defaultVal);
            } finally {
                decider.callingFlip = false;
            }
        }
        return super.chooseBinary(sa, question, kind, defaultVal);
    }

    /** 0.3.3 (D55): the dungeons being chosen from right now, by name (HeadlessGui adds each one's card and text). */
    private Map<String, forge.card.ICardFace> dungeonFaces = Map.of();
    forge.card.ICardFace dungeonFace(String name) { return dungeonFaces.get(name); }
    int dungeonIndex(String name) { return new ArrayList<>(dungeonFaces.keySet()).indexOf(name); }

    @Override
    public forge.card.ICardFace chooseSingleCardFace(SpellAbility sa, List<forge.card.ICardFace> faces, String message) {
        Map<String, forge.card.ICardFace> m = new java.util.LinkedHashMap<>();
        if (sa != null && sa.getApi() == forge.game.ability.ApiType.Venture) for (forge.card.ICardFace f : faces) m.put(f.getName(), f);
        dungeonFaces = m;
        try {
            return withSource(sa, () -> super.chooseSingleCardFace(sa, faces, message));
        } finally {
            dungeonFaces = Map.of();
        }
    }

    /**
     * 0.3.3 (D23: every Siege asked an order between its protector and its counters): an order that changes nothing isn't asked.
     * (A33): and whether more or less is better for you, for the order Auto sends.
     */
    @Override
    public forge.game.replacement.ReplacementEffect chooseSingleReplacementEffect(List<forge.game.replacement.ReplacementEffect> possible) {
        try {
            forge.game.replacement.ReplacementEffect first = ChoiceWords.noRealOrder(possible);
            if (first != null) return first;
        } catch (RuntimeException e) {
            // ask
        }
        decider.orderLessIsBetter = ChoiceWords.lessIsBetter(player);
        decider.orderHarmfulCounters = ChoiceWords.harmfulCounters(getGame(), possible);
        try {
            return super.chooseSingleReplacementEffect(possible);
        } finally {
            decider.orderLessIsBetter = decider.orderHarmfulCounters = false;
        }
    }

    /** 0.3.3 (D24): is this creature a blocker right now (it splits its damage among attackers)? */
    boolean isBlocking(forge.game.card.CardView v) {
        Combat combat = getGame().getCombat();
        Card c = v == null ? null : getGame().findById(v.getId());
        return combat != null && c != null && !combat.isAttacking(c) && combat.isBlocking(c);
    }

    @Override
    public CardCollectionView orderMoveToZoneList(CardCollectionView cards, ZoneType destinationZone, SpellAbility source) {
        // 0.3.3 (A49: cards going to the graveyard together were never put in an order): Forge's setting was "Never"; now it
        // asks when a card in your deck (Nether Shadow), or Bone Dancer across the table, reads the order. Only then.
        if (destinationZone == ZoneType.Graveyard && (source == null || source.getApi() != forge.game.ability.ApiType.ReorderZone)) {
            if (!graveyardOrderMatters(cards)) return cards;
            var prefs = forge.model.FModel.getPreferences();
            var pref = forge.localinstance.properties.ForgePreferences.FPref.UI_ALLOW_ORDER_GRAVEYARD_WHEN_NEEDED;
            if (forge.localinstance.properties.ForgeConstants.GRAVEYARD_ORDERING_NEVER.equals(prefs.getPref(pref)))
                prefs.setPref(pref, forge.localinstance.properties.ForgeConstants.GRAVEYARD_ORDERING_OWN_CARDS);
        }
        return withSource(source, () -> super.orderMoveToZoneList(cards, destinationZone, source));
    }

    /** 0.3.3 (A49): at least two different cards that stay there (a token doesn't), and a card that reads the order. */
    private boolean graveyardOrderMatters(CardCollectionView cards) {
        java.util.Set<String> names = new java.util.HashSet<>();
        for (Card c : cards) if (!c.isToken()) names.add(c.getName());
        return names.size() > 1 && getGame().isGraveyardOrdered(player);
    }

    // ------------------------------------------------------------------ priority

    /** Forge asks: "you have priority, what do you play?" Returning null = pass priority. */
    @Override
    public List<SpellAbility> chooseSpellAbilityToPlay() {
        Game game = getGame();
        if (decider.hasConceded()) return null;   // out of the game (QA #7): never ask, just pass
        if (decider.stops.enabled()) return smartPriority(game);
        int turn = game.getPhaseHandler().getTurn();
        boolean stackEmpty = game.getStack().isEmpty();

        // "Pass until end of turn" keeps passing while the stack is empty. If someone puts a spell
        // or ability on the stack, we stop and ask again, so the player can respond.
        if (turn == passUntilEndOfTurn && stackEmpty) {
            return null;
        }
        // Steps the player chose to skip (see Decider.autoPass), unless something is on the stack.
        if (stackEmpty && decider.autoPasses(String.valueOf(game.getPhaseHandler().getPhase()))) {
            return null;
        }

        List<Playable> playable = playableAbilities();
        Map<Integer, String> cantCast = castReasons(game, playable);   // R16 castable: why each hand card can't be played now
        String fresh = newlyPlayableStop(game);   // R15 final-table: cards just made playable from exile are always shown once
        // Only stop if there is something real to do (a spell or ability Forge says we can pay for).
        // Tapping for mana alone, or spells we can't pay for, are not worth a question.
        boolean worthAsking = false, anyAction = false;
        boolean outlet = outletMatters(playable);   // 0.3.3 (combos audit #1)
        for (Playable p : playable) {
            if (p.sa().isManaAbility()) { if (outlet && manaOutlet(p.sa())) anyAction = true; continue; }
            if (mayBePayable(p)) anyAction = true;   // 0.3.3: not when every action surely can't be paid
            if (p.affordable() || p.onlyZero()) worthAsking = true;
        }
        // 0.3.3 (Heroic Intervention vs Wrath of God): an opponent's spell that targets you or hits everyone is always asked
        // when you hold anything you could cast or activate, whatever the affordability answer says (it can be wrong)
        if (!worthAsking && anyAction && !game.getStack().isEmpty()) {
            SpellAbility top = game.getStack().peekAbility();
            if (top != null && top.getActivatingPlayer() != player
                    && (SmartStops.targetsMine(top, player) != null || SmartStops.massReason(top, player) != null)) worthAsking = true;
        }
        boolean practiceStop = askAfterSandbox || SandboxSupport.mustStop(game, player, false) != null;   // R10 goldfish
        askAfterSandbox = false;
        // 0.3.3 (PC-25): with smart stops off too, a cancelled cast gives you the same moment back (your own spell on the stack
        // resolved unasked when nothing else was affordable)
        if (!worthAsking && !askAfterUndo && !askAfterCancel && !practiceStop && fresh == null && undo.tapTriggered() == null) {   // and 0.3.3 (E-8)
            return null;   // nothing we could do: pass without bothering the client
        }
        askAfterUndo = false;
        askAfterCancel = false;
        holdAfterCancel = false;

        int[] avail = { -1 };   // R19 rules: mana estimate for maybePlay, computed when needed
        Decider.Options options = new Decider.Options();
        int pass = options.add("Pass");
        int endTurn = options.add("Pass until end of turn (stops if something goes on the stack)");
        int first = options.size();
        for (Playable p : playable) {
            SpellAbility sa = p.sa();
            Card card = sa.getHostCard();
            JsonObject extra = new JsonObject();
            extra.add("card", ViewJson.card(card, me()));
            extra.addProperty("zone", String.valueOf(card.getZone() == null ? null : card.getZone().getZoneType()));
            extra.addProperty("ability", Decider.cleanText(sa.toUnsuppressedString(), extra));
            JsonObject from = playFrom(sa, card);   // R11: a card played from exile / a graveyard / the top of a library
            if (from != null) extra.add("playFrom", from);
            if (sa.isManaAbility()) extra.addProperty("mana", true);
            if (manaOutlet(sa)) extra.addProperty("outlet", true);   // fb-0151: offered with automatic payment on too
            if (!p.affordable()) {
                extra.addProperty("affordable", false);
                // ChainPay: no "?" when surely not; R19 rules (#9): "?" only when it may really be payable
                // QA3 #17: why it doesn't glow (Forge's affordability check); R16 castable: "Not enough mana (needs 2 more)"
                sayWhy(p, cantCast.getOrDefault(card.getId(), "Not enough mana"), avail, extra);
            }
            String verb = sa.isManaAbility() ? "Tap for mana: " : sa.isLandAbility() ? "Play " : sa.isSpell() ? "Cast " : "Activate ";
            faceOf(sa, card, extra);   // R14 sweep (G-1): which half / face / alternative cost this option casts
            String shown = CardMarks.playLabel(sa, card, me());
            if (from != null && sa.isSpell() && extra.has("face") && !sa.isKeyword(Keyword.FUSE) && shown.startsWith(card.getName() + " ("))
                shown = extra.get("face").getAsString() + shown.substring(card.getName().length()) + " from " + from.get("where").getAsString();   // R15 table-polish
            String die = CardMarks.dieLabel(sa);   // 0.3.3 (F-30)
            String label = die != null ? die : verb + shown + (sa.isSpell() || sa.isLandAbility() ? "" : ": " + sa.toUnsuppressedString());
            options.add(label + (p.affordable() ? "" : " (Forge thinks you can't pay for this yet)"), extra);
        }
        disambiguate(options);   // R14 sweep (G-1)
        // 0.3.3: the prices of the smart-stop list here too (smart stops off: a card's menu showed none). After the labels, which would name a price
        @SuppressWarnings("unchecked") List<forge.game.staticability.StaticAbility>[] later = new List[1];
        for (int i = 0; i < playable.size(); i++) priceFields(playable.get(i), playable.get(i).sa().getHostCard(), options.json.get(first + i).getAsJsonObject(), later);

        Integer asked = askPriority("You have priority. Play something or pass.", options, null);
        if (asked == null) return List.of();   // Round 10: undone; Forge asks again
        int choice = asked;
        if (choice == pass || choice == endTurn) undo.chose(null);
        if (choice == pass) return null;
        if (choice == endTurn) {
            passUntilEndOfTurn = turn;
            return null;
        }
        // Forge then runs its normal human flow: casting (and paying), or for a mana ability just
        // adding the mana to our pool ("floating" it) - then we get priority again.
        undo.chose(playable.get(choice - first).sa());
        return List.of(playable.get(choice - first).sa());
    }

    /**
     * Priority with smart stops (SmartStops): ask only when the moment matters to this player, and
     * then list EVERYTHING Forge says is playable (affordable or not), so nothing is ever skipped
     * because an affordability scan got it wrong. The decision carries "stop" (why we asked),
     * "smartStops" (current settings) and "autoPassed" (priorities passed without asking so far).
     */
    private List<SpellAbility> smartPriority(Game game) {
        List<Playable> playable = playableAbilities();
        Map<Integer, String> cantCast = castReasons(game, playable);   // R16 castable: why each hand card can't be played now
        String fresh = newlyPlayableStop(game);   // R15 final-table (acceptance F4): see newlyPlayableStop
        boolean hasActions = false, worthResponding = false, couldPay = false;
        // 0.3.3 (CastWhy.onlyMineAlready): the last chance before your turn doesn't wait for a theft of your own creature; an attack still asks
        boolean lastChance = game.getStack().isEmpty() && !game.getPhaseHandler().isPlayerTurn(player) && game.getPhaseHandler().getPhase() == forge.game.phase.PhaseType.END_OF_TURN;
        boolean outlet = outletMatters(playable);   // 0.3.3 (combos audit #1)
        for (Playable p : playable) {
            SpellAbility sa = p.sa();
            if (sa.isManaAbility()) {
                // 0.3.3 (combos audit #1, staples #16): Phyrexian Altar / Food Chain / Ashnod's Altar with a reason to use
                // them is something to do: main phases and answers to a wipe or removal are no longer skipped. Opponents'
                // quiet steps stay quiet (worthResponding unchanged).
                if (outlet && manaOutlet(sa)) { hasActions = true; couldPay = true; }
                continue;
            }
            if (spentDie(sa)) continue;   // 0.3.3 (F-3)
            hasActions = true;
            if (mayBePayable(p)) couldPay = true;   // 0.3.3: threats stop unless every action is surely unpayable
            Card host = sa.getHostCard();
            boolean permanentAbility = !sa.isSpell() && !sa.isLandAbility() && host != null
                    && (host.isInZone(ZoneType.Battlefield) || host.isInZone(ZoneType.Command));
            // 0.3.3 (payment audit): an action our exact check can't rule out (ChainPay UNKNOWN: a mana doubler, Mirari's Wake)
            // is worth a stop too; only "surely not" isn't
            // 0.3.3 (CA-20: tapped out, Valki's {X} ability still stopped you): an ability that surely can't be paid isn't either
            if (p.affordable() || (permanentAbility && !p.surelyNot()) || (!p.surelyNot() && !sa.isLandAbility()))
                worthResponding |= !(lastChance && !worthResponding && CastWhy.onlyMineAlready(sa, player));
        }
        // fb-0163 (Rakdos Carnarium's trigger on the stack, a Mountain to float mana from, nothing else to do: Hold was used up
        // without a stop): with something on the stack, tapping for mana is something to do while you hold
        if (!hasActions && decider.stops.holding() && !game.getStack().isEmpty())
            for (Playable p : playable) if (p.sa().isManaAbility()) { hasActions = true; break; }
        String elsewhere = otherZoneStop(game, playable);
        if (elsewhere != null) hasActions = true;   // fb-0100: also when the only thing to do is a mana outlet (Ashnod's Altar)
        SmartStops.Verdict v = decider.stops.decide(game, player, hasActions, worthResponding, elsewhere,
                idleOnMyTurn(game, playable), couldPay, canAnswerTop(game, playable), heldFor(game, playable));   // R14 engine: undo / Practice stops below still win over an idle pass
        // fb-0197: asked with something on the stack only to say what you could play (a repeating combo passes it: CycleRepeat)
        boolean reminder = v.ask() && elsewhere != null && elsewhere.startsWith(FLOATING) && elsewhere.equals(v.reason());
        if (askAfterUndo) {   // Round 10: right after an undo the same moment is asked again, whatever the stops say
            askAfterUndo = false;
            if (!v.ask()) v = new SmartStops.Verdict(true, "Undone: it is your move again");
        }
        // 0.3.3 (undo audit #3): backing out of a cast (Cancel at the target or the payment) returns you to the same moment:
        // with your own spell on the stack it used to resolve at once, silently, though you held priority
        if (askAfterCancel) {
            askAfterCancel = false;
            if (!v.ask()) v = new SmartStops.Verdict(true, "Cancelled: it is still your move");
            if (holdAfterCancel) decider.stops.rearmHold();   // the held cast was taken back: the next one is held too
            holdAfterCancel = false;
        }
        // 0.3.3 (undo audit #1, the channel's narrow rule): right after a land drop, while you still hold a land with another
        // name (the moment a misclick is possible), the turn doesn't pass by itself: Z can still take the land back
        String land = undo.landJustPlayed();
        if (!v.ask() && land != null && game.getStack().isEmpty() && game.getPhaseHandler().isPlayerTurn(player)) {
            boolean other = false;
            for (Card c : player.getCardsIn(ZoneType.Hand)) if (c.isLand() && !c.getName().equals(land)) { other = true; break; }
            if (other) v = new SmartStops.Verdict(true, "You played " + land + ". Pass, or press Z to take it back");
        }
        // 0.3.3 (E-8): a land you tapped by hand triggered (City of Brass): asked before it resolves, while Z still takes it back
        String tapped = v.ask() ? null : undo.tapTriggered();
        if (tapped != null) v = new SmartStops.Verdict(true, tapped + " triggered. Pass to let it resolve (your mana stays), or press Z to take the tap back");
        if (!v.ask()) {   // R10 goldfish: Practice games stop after a sandbox tool and at your main phase every turn
            String why = askAfterSandbox ? "Practice: your move" : SandboxSupport.mustStop(game, player, decider.stops.passingEverything(game));
            if (why != null) v = new SmartStops.Verdict(true, why);
        }
        askAfterSandbox = false;
        // R15 final-table (acceptance F4, the owner's Jeska's Will complaint): the priority in which cards became playable from
        // exile is never passed without asking (End my turn automatically, End turn, any smart stop): the player sees them once
        // (with an empty stack it is also the reason shown: "You may play Counterspell and Island from exile ...", not "Main phase 1")
        if (fresh != null && (!v.ask() || (game.getStack().isEmpty() && !String.valueOf(v.reason()).startsWith("Undone")))) {
            reminder |= !v.ask();
            v = new SmartStops.Verdict(true, fresh);
        }
        // Something of yours is targeted but we're not stopping (you're tapped out, End turn / Resolve all is running):
        // tell the client anyway, so it never happens silently. {"type":"notice","text":"Alice's Murder targets your ..."}
        String notice = decider.stops.takeNotice();
        if (notice != null) decider.note("notice", notice);
        if (!v.ask()) {
            decider.autoPassCount++;
            // R14 engine: "Nothing to play: turn passed" is one calm caption a turn ("idle":true); other reasons go to the log
            if (SmartStops.IDLE_TURN_PASSED.equals(v.reason()) && !player.isControlled()) decider.idleTurnPassed();   // 0.3.3 (G-15): "Your turn ended by itself"
            else decider.autoPassed(v.reason());   // Round 6 (e): the reason goes to the client's log (optional "autoPassed" message)
            return null;
        }
        int[] avail = { -1 };   // R19 rules: mana estimate for maybePlay, computed when needed
        Decider.Options options = new Decider.Options();
        int pass = options.add("Pass", button("pass"));
        @SuppressWarnings("unchecked") List<forge.game.staticability.StaticAbility>[] later = new List[1];   // for costNow, read when a price differs
        int first = options.size();
        for (Playable p : playable) {
            SpellAbility sa = p.sa();
            Card card = sa.getHostCard();
            JsonObject extra = new JsonObject();
            extra.add("card", ViewJson.card(card, me()));
            extra.addProperty("zone", String.valueOf(card.getZone() == null ? null : card.getZone().getZoneType()));
            extra.addProperty("ability", Decider.cleanText(sa.toUnsuppressedString(), extra));
            extra.addProperty("kindOf", sa.isManaAbility() ? "mana" : sa.isLandAbility() ? "land" : sa.isSpell() ? "spell" : "ability");
            JsonObject from = playFrom(sa, card);   // R11: a card played from exile / a graveyard / the top of a library
            if (from != null) extra.add("playFrom", from);
            if (sa.isManaAbility()) extra.addProperty("mana", true);
            if (manaOutlet(sa)) extra.addProperty("outlet", true);   // fb-0151: offered with automatic payment on too
            if (!p.affordable()) {
                extra.addProperty("affordable", false);
                // ChainPay: no "?" when surely not; R19 rules (#9): "?" only when it may really be payable
                // QA3 #17: why it doesn't glow (Forge's affordability check); R16 castable: "Not enough mana (needs 2 more)"
                sayWhy(p, cantCast.getOrDefault(card.getId(), "Not enough mana"), avail, extra);
            }
            priceFields(p, card, extra, later);
            String verb = sa.isManaAbility() ? "Tap for mana: " : sa.isLandAbility() ? "Play " : sa.isSpell() ? "Cast " : "Activate ";
            JsonObject faced = faceOf(sa, card, extra);
            String shown = CardMarks.playLabel(sa, card, me());
            // R15 table-polish (sweep2 polish): a face cast from another zone (an aftermath back half from the graveyard) names
            // that face, as split cards do: "Cast Dawn (You, #139) from your graveyard", not "Cast Dusk // Dawn ..."
            if (from != null && sa.isSpell() && faced.has("face") && !sa.isKeyword(Keyword.FUSE) && shown.startsWith(card.getName() + " ("))
                shown = faced.get("face").getAsString() + shown.substring(card.getName().length());
            String die = CardMarks.dieLabel(sa);   // 0.3.3 (F-30)
            options.add(die != null ? die : verb + shown + (sa.isSpell() || sa.isLandAbility() ? "" : ": " + sa.toUnsuppressedString())
                    + (from != null ? " from " + from.get("where").getAsString() : ""), faced);   // R14 sweep (G-1)
        }
        CastQuestions.grantors(options, first, playable.stream().map(Playable::sa).toList(), player);   // 0.3.3 (row CO-20)
        disambiguate(options);   // R14 sweep (G-1)
        JsonObject extra = new JsonObject();
        extra.addProperty("stop", v.reason());
        heldStop = SmartStops.HOLDING.equals(v.reason());
        if (heldStop) extra.addProperty("held", true);   // fb-0105: mana sources can be tapped by hand now, with automatic payment on too
        if (reminder && !game.getStack().isEmpty()) extra.addProperty("reminder", true);
        // 0.3.3 (combos audit #6): the same opponent trigger stopped you again (a drain loop): Resolve all lets it repeat
        int again = decider.stops.repeatedStop(game, player);
        if (again >= 2) extra.addProperty("repeatStop", again);
        extra.add("smartStops", decider.stops.toJson(game));
        extra.addProperty("autoPassed", decider.autoPassCount);
        Integer asked = askPriority(v.reason(), options, extra);
        if (asked == null) return List.of();   // Round 10: undone; Forge asks again
        int choice = asked;
        if (choice == pass) { undo.chose(null); return null; }
        undo.chose(playable.get(choice - first).sa());
        return List.of(playable.get(choice - first).sa());
    }

    /**
     * R14 engine: on this player's own turn with an empty stack, is there truly nothing to do? Nothing Forge lists as
     * playable (any zone: hand, command zone, the playFrom zones; land drops only while one is left) is affordable with
     * the mana they could produce, no mana is floating, and no unaffordable spell could be paid another way (convoke,
     * delve, improvise: Forge's affordability scan may not count those). Null when it is not their turn or the stack is
     * not empty (never auto-advance then).
     */
    /**
     * 0.3.3 (combos audit #1): a mana ability that sacrifices or exiles ANOTHER permanent (Phyrexian Altar, Ashnod's Altar,
     * Food Chain), with something to sacrifice. Treasures and other self-sacrificing sources don't count.
     */
    private boolean manaOutlet(SpellAbility sa) {
        try {
            if (!sa.isManaAbility() || sa.getPayCosts() == null) return false;
            boolean other = false;
            for (forge.game.cost.CostPart c : sa.getPayCosts().getCostParts())
                if ((c instanceof forge.game.cost.CostSacrifice || c instanceof forge.game.cost.CostExile) && !c.payCostFromSource()) other = true;
            if (!other) return false;
            sa.setActivatingPlayer(player);
            return forge.game.cost.CostPayment.canPayAdditionalCosts(sa.getPayCosts(), sa, false);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * 0.3.3 (combos audit #1): using a sacrifice outlet can matter: a card of yours triggers when a creature dies or is
     * sacrificed (Blood Artist, Zulaport Cutthroat, Mayhem Devil), or the mana could pay for an action you can't afford yet
     * (Food Chain into Misthollow Griffin, Gravecrawler from the graveyard). Otherwise an Altar on the board stops nothing.
     */
    private boolean outletMatters(List<Playable> playable) { return outletMatters(playable, true); }

    /**
     * ownDeath (0.3.3, B26: Solemn Simulacrum or Wurmcoil Engine exiled with no chance to sacrifice it to the Altar): a creature
     * with its own "when this dies" counts when that card itself can go to the outlet. Only for answering a threat: your main
     * phase isn't asked every turn because of it (idleOnMyTurn).
     */
    private boolean outletMatters(List<Playable> playable, boolean ownDeath) {
        Set<Card> fodder = new java.util.HashSet<>();
        SpellAbility outlet = null;
        for (Playable p : playable) if (p.sa().isManaAbility() && manaOutlet(p.sa())) { outlet = p.sa(); break; }
        if (outlet == null) return false;
        // an action the outlet's mana could pay for: its mana value within the other mana plus one per thing to sacrifice
        int extra = 0, avail = -1;
        try {
            for (forge.game.cost.CostPart c : outlet.getPayCosts().getCostParts())
                if ((c instanceof forge.game.cost.CostSacrifice || c instanceof forge.game.cost.CostExile) && !c.payCostFromSource()) {
                    forge.game.card.CardCollection can = forge.game.card.CardLists.getValidCards(player.getCardsIn(ZoneType.Battlefield),
                            c.getType().split(";"), player, outlet.getHostCard(), outlet);
                    extra = Math.max(extra, can.size());
                    if (c instanceof forge.game.cost.CostSacrifice) for (Card k : can) fodder.add(k);
                    // a card that comes back from where the outlet sends it (Misthollow Griffin from exile with Food Chain,
                    // Gravecrawler from the graveyard): the outlet starts a combo by itself
                    String to = c instanceof forge.game.cost.CostExile ? "Exile" : "Graveyard";
                    for (Card k : can)
                        for (forge.game.staticability.StaticAbility st : k.getStaticAbilities())
                            if (st.hasParam("MayPlay") && "Card.Self".equals(st.getParam("Affected")) && st.getParamOrDefault("AffectedZone", "").contains(to)) return true;
                }
        } catch (RuntimeException e) {
            extra = 1;
        }
        for (Playable p : playable) {
            SpellAbility sa = p.sa();
            if (sa.isManaAbility() || p.affordable() || sa.isLandAbility()) continue;
            if (avail < 0) {
                int[] a = { 0 };
                try {
                    player.runWithController(() -> a[0] = ComputerUtilMana.getAvailableManaEstimate(player, true),
                            new PlayerControllerAi(player.getGame(), player, player.getOriginalLobbyPlayer()));
                } catch (RuntimeException e) { /* 0 */ }
                avail = a[0];
            }
            int cmc = sa.getPayCosts() != null && sa.getPayCosts().getTotalMana() != null ? sa.getPayCosts().getTotalMana().getCMC() : 0;
            if (cmc <= avail + extra) return true;
        }
        try {
            for (Card c : player.getCardsIn(ZoneType.Battlefield))
                for (forge.game.trigger.Trigger t : c.getTriggers()) {
                    if (t.getMode() == forge.game.trigger.TriggerType.Sacrificed) return true;
                    if (t.getMode() == forge.game.trigger.TriggerType.ChangesZone && "Battlefield".equals(t.getParam("Origin"))
                            && "Graveyard".equals(t.getParam("Destination")) && (!"Card.Self".equals(t.getParam("ValidCard")) || (ownDeath && fodder.contains(c)))) return true;
                }
        } catch (RuntimeException e) {
            return true;   // unsure: ask
        }
        return false;
    }

    /** 0.3.3 (F-3: Planechase, both main phases stopped every turn): a planar die that costs mana now is no reason to stop; it stays offered. */
    private boolean spentDie(SpellAbility sa) {
        return sa.getApi() == forge.game.ability.ApiType.RollPlanarDice && getGame().getPhaseHandler().getPlanarDiceSpecialActionThisTurn() > 0;
    }

    /** StackCost.helpOnStack with the mana this player can make: Forge's estimate or our own count, whichever is more. */
    private boolean helpOnStack(Playable p, int estimate) {
        if (!StackCost.otherWaysOnStack(p.sa(), player)) return false;
        int[] mana = { estimate };
        ChainPay.Board[] board = { null };
        player.runWithController(() -> { board[0] = ChainPay.board(player); mana[0] = Math.max(estimate, CastBack.genericCapacity(player, p.sa(), board)); },
                new PlayerControllerAi(getGame(), player, player.getOriginalLobbyPlayer()));
        return StackCost.helpOnStack(p.sa(), player, p.price(), Math.min(mana[0], 1000), board[0]);
    }

    private SmartStops.Idle idleOnMyTurn(Game game, List<Playable> playable) {
        try {
            if (!decider.stops.autoEndTurn()) return null;
            if (!game.getPhaseHandler().isPlayerTurn(player) || !game.getStack().isEmpty()) return null;
            if (!player.getManaPool().isEmpty()) return new SmartStops.Idle(false, false);
            int[] avail = { -1 };   // mana this player could make, colours ignored (Forge's estimate), computed when needed
            boolean outlet = outletMatters(playable, false);
            for (Playable p : playable) {
                SpellAbility sa = p.sa();
                if (sa.isManaAbility()) {
                    if (outlet && manaOutlet(sa)) return new SmartStops.Idle(false, false);   // 0.3.3 (combos audit #1): Gravecrawler + Altar
                    continue;
                }
                if (spentDie(sa)) continue;   // 0.3.3 (F-3)
                if (CastWhy.onlyMineAlready(sa, player)) continue;   // 0.3.3 (Simic Manipulator with only your own creatures to take)
                // Forge's affordability scan is too careful for "mana of any type" (Gonti), cost reductions and the like:
                // anything whose mana value the available mana could cover counts as playable (never skip a real play).
                // R19 rules (#9): ... but only with the colours it needs, and an X spell at X = 1 (CastWhy.realPlay)
                if (avail[0] < 0) {
                    avail[0] = 0;
                    player.runWithController(() -> avail[0] = ComputerUtilMana.getAvailableManaEstimate(player, true),
                            new PlayerControllerAi(game, player, player.getOriginalLobbyPlayer()));
                }
                if (CastWhy.realPlay(sa, player, p.affordable(), avail[0]) || p.affordable() && p.chain() == ChainPay.Verdict.YES) return new SmartStops.Idle(false, false);
                // 0.3.3 (payment audit #8: Urza with Ornithopters, Nykthos): when our exact check can't tell, never end the turn
                // (or when convoke, improvise, delve, emerge or assist granted only on the stack could pay it: Chief Engineer)
                if (!p.affordable() && !sa.isLandAbility() && (p.chain() == ChainPay.Verdict.UNKNOWN || helpOnStack(p, avail[0]))) return new SmartStops.Idle(false, false);
            }
            boolean canAttack = false;
            if (game.getPhaseHandler().getPhase() == forge.game.phase.PhaseType.MAIN1) {
                for (Card c : player.getCreaturesInPlay()) if (CombatUtil.canAttack(c)) { canAttack = true; break; }
            }
            return new SmartStops.Idle(true, canAttack);
        } catch (RuntimeException e) {
            return null;   // only an optimisation: on any doubt, ask as before
        }
    }

    /**
     * 0.3.3 (PC-20: "Might not be enough mana" came with the flag for "surely not"): the words and the "?" of an option that
     * can't be paid for come from one answer: sure (ChainPay checked every source) or not.
     */
    private void sayWhy(Playable p, String reason, int[] avail, JsonObject extra) {
        if (p.onlyZero()) {   // 0.3.3 (channel review: Rally the Ancestors for X = 0 said "Not enough mana for X of 1 or more")
            extra.addProperty("maybe", true);
            extra.addProperty("reason", CastWhy.ONLY_ZERO);
            return;
        }
        if (p.surelyNot() && helpOnStack(p, Math.max(0, avail[0]))) {   // 0.3.3 (review): as castReasons
            extra.addProperty("maybe", true);
            extra.addProperty("reason", CastWhy.unsure(reason));
            return;
        }
        boolean maybe = !p.surelyNot() && (reason.startsWith("Might not be enough mana") || maybePlay(p.sa(), avail));
        extra.addProperty("maybe", maybe);
        extra.addProperty("reason", maybe ? CastWhy.unsure(reason) : CastWhy.sure(reason));
    }

    /**
     * R19 rules (#9): an option Forge thinks can't be paid for gets "maybe":true when the player may still be able to pay
     * (CastWhy.realPlay: the colours are there and the mana value is within reach, so Forge's check may be too careful: the
     * table's "?" marker), "maybe":false when it clearly can't be paid now (no "?": the card just says why on hover).
     */
    private boolean maybePlay(SpellAbility sa, int[] avail) {
        try {
            if (avail[0] < 0) {
                avail[0] = 0;
                player.runWithController(() -> avail[0] = ComputerUtilMana.getAvailableManaEstimate(player, true),
                        new PlayerControllerAi(getGame(), player, player.getOriginalLobbyPlayer()));
            }
            return CastWhy.realPlay(sa, player, false, avail[0]);
        } catch (RuntimeException e) {
            return true;   // on any doubt: the old "?"
        }
    }

    /**
     * R14 sweep (G-1, owner report Find // Finality): the ways to play one card (split halves, adventure / omen spell, MDFC
     * faces, overload / dash / evoke and other alternative costs) used to share one label ("Cast Find // Finality ..."), so a
     * player could not tell Find from Finality. Adds "face" (the half or face this option casts, when it is not the card's
     * name) and "altCost" (Forge's alternative cost) to the option, and returns extra.
     */
    static JsonObject faceOf(SpellAbility sa, Card card, JsonObject extra) {
        try {
            if (sa.isSpell() || sa.isLandAbility()) {
                String face = sa.getCardState() == null ? null : sa.getCardState().getName();
                if (face != null && !face.isBlank() && !face.equals(card.getName())) extra.addProperty("face", face);
                // R15 boards-c: a face-down cast (morph / megamorph / disguise) read "... - (You may cast this card face down as a
                // 2/2 creature for {3}.)" for every such card (disguise's ward too): say which keyword and that it is face down
                if (sa.isCastFaceDown()) {
                    String how = card.hasKeyword(Keyword.DISGUISE) ? "Disguise" : card.hasKeyword(Keyword.MEGAMORPH) ? "Megamorph"
                            : card.hasKeyword(Keyword.MORPH) ? "Morph" : "Face down";
                    extra.addProperty("faceDown", true);
                    if (sa.getAlternativeCost() == null) extra.addProperty("altCost", how + " (face down for {3})");
                }
                if (sa.getAlternativeCost() != null) extra.addProperty("altCost", sa.getAlternativeCost().name());
                // R15 sweep (G-1 residue, Flare of Fortitude): an alternative cost from a static ability ("You may sacrifice a
                // nontoken white creature rather than pay this spell's mana cost") has no AlternativeCost name: say the cost
                else if (!sa.isBasicSpell() && !sa.isCastFaceDown() && sa.getPayCosts() != null
                        && java.util.stream.StreamSupport.stream(sa.getOptionalCosts().spliterator(), false)
                                .anyMatch(c -> c == forge.game.spellability.OptionalCost.AltCost)) {
                    extra.addProperty("altCost", "Alternative");
                    extra.addProperty("altCostText", Decider.cleanText(sa.getPayCosts().toSimpleString().replaceFirst("^\\{0\\},\\s*", ""), extra));
                }
                if (sa.isKeyword(Keyword.FUSE)) extra.addProperty("face", "both halves (fused)");
            }
        } catch (RuntimeException e) {
            // only a hint: never let it break the question
        }
        return extra;
    }

    /**
     * What this option costs, for both priority lists (smart stops on and off): cost, costNow, commanderTax, commanderTaxLife. extra
     * already has the card and playFrom. later: see StackCost.priceNow, one per question; the price itself was worked out by playableAbilities.
     */
    private void priceFields(Playable p, Card card, JsonObject extra, List<forge.game.staticability.StaticAbility>[] later) {
        SpellAbility sa = p.sa();
        JsonObject from = extra.has("playFrom") ? extra.getAsJsonObject("playFrom") : null;
        // soak B8 (0.2.4 audit): "{T}, Sacrifice CARDNAME" -> the card's name (Decider.cleanText reads extra's card)
        if (sa.getPayCosts() != null) extra.addProperty("cost", Decider.cleanText(sa.getPayCosts().toSimpleString(), extra));
        // 0.3.3 (row CA-4): a retrace / jump-start card in the graveyard also costs a discard ("{B}" was all it said)
        if (from != null && sa.isSpell() && extra.has("cost") && card.isInZone(ZoneType.Graveyard)
                && (card.hasKeyword(Keyword.RETRACE) || card.hasKeyword(Keyword.JUMP_START))) {
            forge.game.spellability.OptionalCostValue disc = CastQuestions.graveyardDiscard(sa, forge.game.GameActionUtil.getOptionalCostValues(sa));
            if (disc != null) {
                extra.addProperty("cost", extra.get("cost").getAsString() + ", " + disc.getCost().toSimpleString());
                from.addProperty("how", disc.getType() == forge.game.spellability.OptionalCost.Retrace ? "Retrace" : "Jump-start");
            }
        }
        // 0.3.3 (zones audit): a commander cast from the command zone also pays its tax ({2} per earlier cast)
        commanderPrice(sa, card, extra);
        if (extra.has("cost")) extra.addProperty("cost", withoutZero(extra.get("cost").getAsString()));
        // 0.3.3 (player report, Eluge: no discount to be seen on the card): what Forge will charge now, when it differs
        String now = !extra.has("cost") ? null : StackCost.priceNow(p.price(), sa, extra.has("commanderTax") || extra.has("commanderTaxLife") ? extra.get("cost").getAsString()
                : p.price() == null ? "" : sa.getPayCosts().getTotalMana().getSimpleString(), player, later);
        if (now != null) extra.addProperty("costNow", now);
    }

    /**
     * The price of a commander cast again from the command zone. 0.3.3 (CA-8, CO-25: Dash, Blitz, evoke, mutate and Fist of
     * Suns showed no tax; CO-9: Myth Unbound's discount was missing; CO-4: Liesa's tax is 2 life each, not mana): the generic
     * mana is what the cast will really ask for, whichever way it is cast.
     */
    private void commanderPrice(SpellAbility sa, Card card, JsonObject extra) {
        try {
            if (!sa.isSpell() || !card.isCommander() || !card.isInZone(ZoneType.Command) || card.getOwner() == null || !extra.has("cost")) return;
            int tax = 2 * card.getOwner().getCommanderCast(card);
            if (tax <= 0) return;
            int life = StackCost.taxInLife(sa, player), more = life > 0 ? 0 : tax;
            // spells whose cost depends on what you choose to tap, sacrifice or exile for them: only the tax is added
            boolean chosen = sa.isEmerge() || sa.isOffering() || card.hasKeyword(Keyword.CONVOKE) || card.hasKeyword(Keyword.IMPROVISE)
                    || card.hasKeyword(Keyword.DELVE) || card.hasKeyword(Keyword.ASSIST);
            forge.card.mana.ManaCost printed = sa.getPayCosts().hasManaCost() ? sa.getPayCosts().getTotalMana() : forge.card.mana.ManaCost.ZERO;
            if (!chosen) {
                int[] real = { 0 };
                player.runWithController(() -> real[0] = StackCost.cost(sa, player, 0).getConvertedManaCost(), new PlayerControllerAi(getGame(), player, player.getOriginalLobbyPlayer()));
                more = Math.max(-printed.getGenericCost(), real[0] - printed.getCMC());
            }
            if (life > 0) extra.addProperty("commanderTaxLife", life);
            else extra.addProperty("commanderTax", tax);
            extra.addProperty("cost", withGeneric(extra.get("cost").getAsString(), more) + (life > 0 ? ", Pay " + life + " life" : ""));
        } catch (RuntimeException e) {
            // only a label
        }
    }

    /** "{T}, {0}, Remove any number of +1/+1 counters" (Simic Manipulator) -> without the "{0}"; "{0}" alone (free) stays. */
    static String withoutZero(String cost) {
        String rest = cost.replaceAll("(^|, )\\{0\\}(?=, |$)", "").replaceFirst("^, ", "");
        return rest.isEmpty() ? cost : rest;
    }

    /** "{3}{B}{R}" and 2 -> "{5}{B}{R}"; "{B}{R}" and 2 -> "{2}{B}{R}"; "Exile a card" and 2 -> "{2}, Exile a card". */
    static String withGeneric(String cost, int more) {
        java.util.regex.Matcher g = java.util.regex.Pattern.compile("^\\{(\\d+)\\}").matcher(cost);
        boolean number = g.find();
        int n = Math.max(0, (number ? Integer.parseInt(g.group(1)) : 0) + more);
        String rest = number ? cost.substring(g.end()) : cost;
        if (n == 0) return rest.startsWith("{") ? rest : "{0}" + (rest.isEmpty() || rest.startsWith(",") ? rest : ", " + rest);
        return "{" + n + "}" + (rest.isEmpty() || rest.startsWith("{") || rest.startsWith(",") ? rest : ", " + rest);
    }

    /**
     * R14 sweep (G-1): options with the same label get what tells them apart: "Cast Find // Finality (You, #181) - Find",
     * "... - Overload", else the start of the ability text. Labels that are already unique are not changed.
     */
    static void disambiguate(Decider.Options options) {
        // R15 boards-c: compare labels WITHOUT the "can't pay yet" suffix (one face affordable, the other not made them
        // "unique", and the MDFC back face then read "Cast Esika, God of the Tree" while it casts The Prismatic Bridge); an
        // option that casts another face than the card's name always says which face, even when its label is unique.
        final String unpayable = " (Forge thinks you can't pay for this yet)";
        java.util.Map<String, Integer> count = new java.util.HashMap<>();
        for (com.google.gson.JsonElement e : options.json) count.merge(e.getAsJsonObject().get("label").getAsString().replace(unpayable, ""), 1, Integer::sum);
        for (com.google.gson.JsonElement e : options.json) {
            JsonObject o = e.getAsJsonObject();
            String full = o.get("label").getAsString();
            boolean cantPay = full.endsWith(unpayable);
            String label = cantPay ? full.substring(0, full.length() - unpayable.length()) : full;
            if (count.get(label) < 2 && !o.has("face")) continue;
            // R15 table-polish: the label already names the face ("Cast Dawn (You, #139) from your graveyard")
            if (count.get(label) < 2 && o.has("face") && label.contains(" " + o.get("face").getAsString() + " (")
                    && !label.contains("// " + o.get("face").getAsString() + " (")) continue;
            String which = o.has("face") ? o.get("face").getAsString()
                    : o.has("altCostText") ? "instead pay: " + o.get("altCostText").getAsString()   // R15 sweep (G-1 residue)
                    : o.has("altCost") ? o.get("altCost").getAsString().replaceAll("([a-z])([A-Z])", "$1 $2")
                    : o.has("ability") ? o.get("ability").getAsString() : null;
            if (which == null || which.isBlank()) continue;
            if (which.length() > 70) which = which.substring(0, 67) + "...";
            o.addProperty("label", label + " - " + which + (cantPay ? unpayable : ""));   // R15 boards-c: suffix kept last
        }
        // 0.3.3 (row CA-24: Omniscience's free and paid version of an instant had one label): what still reads the same says its price
        CastQuestions.priceLabels(options.json, unpayable);
    }

    /**
     * 0.3.3 (hunt batch 2 #18: Smuggler's Copter asked "If you don't: you discard a card"): is this the ability's own cost
     * ("you may draw a card. If you do, discard a card")? Forge pays those through CostPayment, which keeps the part being
     * paid on the game's costPaymentStack; an "unless" cost (Furycalm Snarl, Deep Spawn) is asked without it.
     */
    private boolean ownCost(forge.game.cost.CostPart part, SpellAbility sa) {
        if (part == null || sa == null || player.getGame() == null) return false;
        var paying = player.getGame().costPaymentStack.peek();
        return paying != null && paying.cost() == part;
    }

    /**
     * Forge writes what happens after either kind of cost as "(or: X)", which only fits an "unless". For an own cost:
     * "Do you want to draw 1 card(s)? (or: Riddlesmith - You discard a card. )" -> "Do you want to draw a card? If you do:
     * You discard a card."
     */
    static String ifYouDo(String question, SpellAbility sa) {
        int k = question == null ? -1 : question.indexOf("(or: ");
        if (k < 0 || !question.trim().endsWith(")")) return question;
        String then = question.substring(k + 5, question.lastIndexOf(')')).replaceAll("\\s+", " ").trim();
        // Forge starts it with the card's name, with or without its id: "Riddlesmith (123) - "
        if (sa.getHostCard() != null) then = then.replaceFirst("^" + java.util.regex.Pattern.quote(sa.getHostCard().getDisplayName()) + "(?: \\(\\d+\\))? - ", "");
        if (then.isEmpty()) return question.substring(0, k).trim();
        String ask = question.substring(0, k).trim().replaceAll("\\b1 card\\(s\\)", "a card").replace("card(s)", "cards");
        return ask + " If you do: " + then + (then.matches("(?s).*[.!?)]") ? "" : ".");
    }

    /** 0.3.3 (hunt batch 2 #23): the simultaneous triggers being ordered right now (for OrderLife), else empty. */
    private List<SpellAbility> ordering = List.of();
    List<SpellAbility> ordering() { return ordering; }

    @Override
    public List<SpellAbility> orderSimultaneousSa(List<SpellAbility> sas) {
        ordering = sas;
        try {
            // 0.3.3 (H-11): triggers with the same text that bring back different cards are a real choice; Forge wouldn't ask
            boolean ask = false;
            try {
                ask = OrderAbout.onlyCardsDiffer(getGame(), sas, player.getView());
            } catch (RuntimeException e) {
                // as Forge does
            }
            if (ask) {
                Map<forge.game.spellability.SpellAbilityView, SpellAbility> of = new java.util.LinkedHashMap<>();
                for (SpellAbility sa : sas) of.put(sa.getView(), sa);
                forge.util.Localizer words = forge.util.Localizer.getInstance();
                List<forge.game.spellability.SpellAbilityView> order = of.size() < sas.size() ? null : getGui().order(words.getMessage("lblSelectOrderForSimultaneousAbilities"),
                        words.getMessage("lblResolveFirst"), 0, 0, new ArrayList<>(of.keySet()), new ArrayList<>(), null, false, true).ordered();
                if (order == null || order.size() != sas.size()) return sas;
                List<SpellAbility> out = new ArrayList<>();
                for (forge.game.spellability.SpellAbilityView v : order) out.add(of.get(v));
                return out;
            }
            return super.orderSimultaneousSa(sas);
        } finally {
            ordering = List.of();
        }
    }

    private static JsonObject button(String which) {
        JsonObject o = new JsonObject();
        o.addProperty("button", which);
        return o;
    }

    /**
     * R15 sweep (G-12, Toxic Deluge with X = 0): before an optional cost Forge asks "Do you want to pay 0 life?" (also 0
     * energy, mill 0 cards). Paying nothing changes nothing, and "No" only took the spell back (the cast silently failed),
     * so it is not a real question: answered yes. Every other payment question is asked as before.
     */
    @Override
    public boolean confirmPayment(forge.game.cost.CostPart costPart, String question0, SpellAbility sa) {
        // 0.3.3 (staples audit #8): a question by card in plainer words (Sylvan Library's "draw two extra cards?")
        String plain = sa != null && sa.getHostCard() != null ? HeadlessGui.plainer(sa.getHostCard().getName(), question0) : question0;
        String own = ownCost(costPart, sa) ? ifYouDo(plain, sa) : plain;
        String question = lifeLocksIn(costPart, sa) ? own + " You can't cancel after this." : own;
        try {
            if ((costPart instanceof forge.game.cost.CostPayLife || costPart instanceof forge.game.cost.CostPayEnergy
                    || costPart instanceof forge.game.cost.CostMill) && sa != null && costPart.getAbilityAmount(sa) == 0) return true;
        } catch (RuntimeException e) {
            // on any doubt, ask as before
        }
        // 0.3.3 (undo audit #6: Z at "Pay 1 life?" / "Sacrifice X?" while casting said "Answer this question first"): No takes
        // the cast back, so it is marked as the way back (castBack) Undo uses
        castBack.here(castBack.active() && castBack.offers(sa));
        try {
            return super.confirmPayment(costPart, question, sa);
        } finally {
            castBack.here(false);
        }
    }

    /** 0.3.3 (row B82: Yawgmoth's sacrifice has no Cancel once the life is paid, and nothing said so): see CastQuestions.choiceAfter. */
    private boolean lifeLocksIn(forge.game.cost.CostPart part, SpellAbility sa) {
        try {
            if (!(part instanceof forge.game.cost.CostPayLife) || sa == null || !ownCost(part, sa) || getGame().EXPERIMENTAL_RESTORE_SNAPSHOT) return false;
            return CastQuestions.choiceAfter(part, getGame().costPaymentStack.peek().payment().getCost().getCostParts());
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * R16 castable: a short reason for each card in hand (and commander in the command zone) that can't be played now
     * (CastWhy), worked out with the AI's controller in place so nothing is asked; ViewJson adds them as "cantCast".
     */
    private Map<Integer, String> castReasons(Game game, List<Playable> playable) {
        java.util.concurrent.atomic.AtomicReference<Map<Integer, String>> out = new java.util.concurrent.atomic.AtomicReference<>(Map.of());
        try {
            player.runWithController(() -> out.set(CastWhy.record(game, player, playable)),
                    new PlayerControllerAi(game, player, player.getOriginalLobbyPlayer()));
        } catch (RuntimeException e) {
            // only a hint
        }
        // 0.3.3 (review: Chief Engineer, six Walls of Wood, Steel Hellkite: your turn stayed open for it while the card said
        // "Not enough mana"): what convoke, improvise and the like granted on the stack could still pay isn't a sure no
        try {
            for (Playable p : playable) {
                Card c = p.sa().getHostCard();
                String r = c == null || !p.surelyNot() ? null : out.get().get(c.getId());
                if (r != null && r.startsWith("Not enough mana") && helpOnStack(p, 0)) out.get().put(c.getId(), CastWhy.unsure(r));
            }
        } catch (RuntimeException e) {
            // only a hint
        }
        return out.get();
    }

    /** Something we could do at priority, and whether Forge thinks we can pay for it right now. */
    /**
     * chain: ChainPay's verdict when Forge's test said no (null otherwise): NO = surely not payable now (every source was
     * modelled and no payment exists), UNKNOWN = Forge's "no" could be wrong (the reasons say "might not").
     */
    /**
     * 0.3.3 (audit: Thirst for Knowledge always took two cards, an artifact included): "discard N cards unless you discard a
     * <type> card". Forge's own screen asks for N and accepts one of the type early; our table enforces the N. When both
     * ways are possible the player first chooses the way (one card of the type, or N cards), then exactly those cards.
     */
    @Override
    public CardCollectionView chooseCardsToDiscardUnlessType(final int num, final CardCollectionView hand, final String[] uTypes, final SpellAbility sa) {
        try {
            forge.game.card.CardCollection typed = new forge.game.card.CardCollection();
            for (Card c : hand) if (c.isValid(uTypes, sa.getActivatingPlayer(), sa.getHostCard(), sa)) typed.add(c);
            int n = Math.min(num, hand.size());
            if (typed.isEmpty() || n <= 1) return super.chooseCardsToDiscardUnlessType(num, hand, uTypes, sa);
            String type = String.join(" or ", java.util.Arrays.stream(uTypes).map(t -> t.toLowerCase(java.util.Locale.ROOT)).toList());
            String one = "Discard one " + type + " card", many = "Discard " + n + " cards";
            // 0.3.3 (row PC-21: after "one artifact" there was no way back to the other choice): the card choice has a Back
            while (true) {   // until it is answered, or nobody is there to answer (conceded, or the game is over)
                boolean typedWay = forge.gamemodes.match.input.InputConfirm.confirm(this, sa,
                        (sa.getHostCard() != null ? sa.getHostCard().getName() + ": d" : "D") + "iscard " + n + " cards, unless you discard one " + type + " card.",
                        true, List.of(one, many));
                CardCollectionView from = typedWay ? typed : new forge.game.card.CardCollection(hand);
                if (decider.hasConceded() || getGame().isGameOver()) return firstCards(from, typedWay ? 1 : n);
                CardCollectionView picked = discardOrBack(sa, from, typedWay ? 1 : n);
                if (picked != null) return picked;
                if (decider.hasConceded() || getGame().isGameOver()) return firstCards(from, typedWay ? 1 : n);
            }
        } catch (RuntimeException e) {
            return super.chooseCardsToDiscardUnlessType(num, hand, uTypes, sa);
        }
    }

    /** 0.3.3 (row PC-21): the name of the open card choice's cancel button ("Back"), or null for Forge's own. */
    volatile String cancelLabel;

    /** fb-0168: "discard cards equal to the difference" with fewer cards than that works out below zero: nothing to discard, no question. */
    @Override
    public CardCollectionView chooseCardsToDiscardFrom(Player p, SpellAbility sa, forge.game.card.CardCollection valid, int min, int max, CardCollectionView visibleToChooser) {
        return max <= 0 ? forge.game.card.CardCollection.EMPTY : super.chooseCardsToDiscardFrom(p, sa, valid, Math.max(0, min), max, visibleToChooser);
    }

    /** Choose exactly n of these cards to discard; null when the player pressed Back. */
    private CardCollectionView discardOrBack(SpellAbility sa, CardCollectionView from, int n) {
        forge.gamemodes.match.input.InputSelectCardsFromList inp = new forge.gamemodes.match.input.InputSelectCardsFromList(this, n, n, from, sa);
        inp.setMessage("Discard " + (n == 1 ? "1 card" : n + " cards"));
        inp.setCancelAllowed(true);
        cancelLabel = "Back";
        try {
            inp.showAndWait();
        } finally {
            cancelLabel = null;
        }
        return inp.hasCancelled() || inp.getSelected().size() != n ? null : new forge.game.card.CardCollection(inp.getSelected());
    }

    /** 0.3.3 (row PC-23): the card or player a "may ... instead" question is about while it is asked, else null. */
    volatile GameEntity replacing;

    @Override
    public boolean confirmReplacementEffect(forge.game.replacement.ReplacementEffect replacementEffect, SpellAbility effectSA, GameEntity affected, String question) {
        GameEntity before = replacing;
        replacing = affected;
        try {
            return super.confirmReplacementEffect(replacementEffect, effectSA, affected, question);
        } finally {
            replacing = before;
        }
    }

    /**
     * 0.3.3 (priority audit: Counterspell and four Islands up, no stop for Craterhoof, Expropriate or Omniscience): the
     * name of an affordable spell / ability of yours that can legally target the opponent's item on top of the stack
     * (counter it, redirect it, copy it...), or null.
     */
    private String canAnswerTop(Game game, List<Playable> playable) {
        try {
            if (game.getStack().isEmpty()) return null;
            SpellAbility top = game.getStack().peekAbility();
            if (top == null) return null;
            // 0.3.3 (hunt batch 1 #12: Counterspell in hand stopped you for each creature your ally cast): answers are for opponents
            if (SmartStops.ally(top.getActivatingPlayer(), player)) return null;
            boolean mine = top.getActivatingPlayer() == player;
            if (mine) {
                String copier = copiesMine(top, playable);
                if (copier != null) return copier;
            }
            // 0.3.3 (priority audit #9: no window for graveyard hate against Reanimate): the graveyard cards an opponent's
            // item targets; an affordable way to target that card or to exile graveyards answers it
            List<Card> gyTargets = new ArrayList<>();
            if (!mine) {
                for (SpellAbility t = top; t != null; t = t.getSubAbility()) {
                    if (t.getTargets() == null) continue;
                    for (Card c : t.getTargets().getTargetCards()) if (c.isInZone(ZoneType.Graveyard)) gyTargets.add(c);
                }
                // 0.3.3 (A65: no window for graveyard hate against Rise of the Dark Realms or Replenish, which target nothing)
                if (gyTargets.isEmpty()) gyTargets.addAll(SmartStops.returnedWithoutTargets(top));
            }
            if (!gyTargets.isEmpty()) {
                for (Playable p : playable) {
                    SpellAbility sa = p.sa();
                    if (sa.isManaAbility() || !p.affordable()) continue;
                    for (SpellAbility s : answerParts(sa)) {   // 0.3.3 (ST-20 B): a charm's modes too (Rakdos Charm)
                        boolean exilesYards = s.getApi() == forge.game.ability.ApiType.ChangeZoneAll && s.getParamOrDefault("Origin", "").contains("Graveyard")
                                && s.getParamOrDefault("Destination", "").contains("Exile");
                        boolean hitsCard = false;
                        if (s.usesTargeting()) for (Card c : gyTargets) if (s.canTarget(c)) { hitsCard = true; break; }
                        if (exilesYards || hitsCard) return nameOf(sa.getHostCard());
                    }
                }
            }
            for (Playable p : playable) {
                SpellAbility sa = p.sa();
                if (sa.isManaAbility() || !p.affordable()) continue;
                if (!mine && countersAtX(sa, top)) return nameOf(sa.getHostCard());
                for (SpellAbility s : answerParts(sa)) {
                    if (!mine && countersWithoutTarget(s, top)) return nameOf(sa.getHostCard());
                    // 0.3.3 (triggers audit, batch 1 #9: Strionic Resonator needed Hold): your OWN item on top counts only for
                    // something that copies / targets abilities you control (not a counterspell, which could target anything)
                    if (mine && !(s.getParamOrDefault("TargetType", "").matches(".*(Triggered|Activated).*")
                            && (s.getParamOrDefault("TargetType", "") + s.getParamOrDefault("ValidTgts", "")).contains("YouCtrl")))
                        continue;
                    if (!(s.usesTargeting() && s.getTargetRestrictions() != null && s.getTargetRestrictions().getZone().contains(ZoneType.Stack)
                            && (s.canTargetSpellAbility(top) || targetsWithItself(sa, s, top)))) continue;
                    // 0.3.3 (hunt batch 1 #9: Deflecting Swat / Spellskite asked about every spell and trigger): a redirect
                    // answers only an item with chosen targets, and Spellskite only one that could target Spellskite
                    if (s.getApi() == forge.game.ability.ApiType.ChangeTargets && !redirectable(top, s.hasParam("DefinedMagnet") ? sa.getHostCard() : null)) continue;
                    return nameOf(sa.getHostCard());
                }
            }
            if (!mine) return punishes(top, playable);
        } catch (RuntimeException e) {
            // only a reason to stop
        }
        return null;
    }

    /** 0.3.3 (CA-9: "your  can respond to it", "You may play  from exile"): a face-down or foretold card you may look at, by name. */
    static String nameOf(Card c) {
        if (c == null) return "response";
        if (c.getName() != null && !c.getName().isEmpty() && !c.isFaceDown()) return c.getName();
        String real = c.getState(forge.card.CardStateName.Original) == null ? null : c.getState(forge.card.CardStateName.Original).getName();
        return real == null || real.isEmpty() ? "face-down card" : real;
    }

    /**
     * 0.3.3 (A31 settled, D84: Twincast, Reverberate, Dualcaster Mage, Lithoform Engine never got a window for your own spell):
     * an affordable copier for your instant or sorcery on top. For another spell of yours only a card in hand made for it
     * (Double Major): an Engine on the battlefield would ask at every creature you cast.
     */
    private String copiesMine(SpellAbility top, List<Playable> playable) {
        if (!top.isSpell() || top.isCopied() || top.getHostCard() == null || top.getApi() == forge.game.ability.ApiType.CopySpellAbility) return null;
        boolean instant = top.getHostCard().isInstant() || top.getHostCard().isSorcery();
        for (Playable p : playable) {
            SpellAbility sa = p.sa();
            if (sa.isManaAbility() || !p.affordable() || (!instant && !sa.isSpell())) continue;
            // League Guildmage, Resonance Technician: "copy target instant or sorcery spell you control with mana value X"
            if (sa.getApi() == forge.game.ability.ApiType.CopySpellAbility && countersAtX(sa, top)) return nameOf(sa.getHostCard());
            for (SpellAbility s : answerParts(sa))
                if (s.getApi() == forge.game.ability.ApiType.CopySpellAbility && s.usesTargeting() && s.getTargetRestrictions() != null
                        && s.getTargetRestrictions().getZone().contains(ZoneType.Stack) && s.canTargetSpellAbility(top)) return nameOf(sa.getHostCard());
        }
        return null;
    }

    /**
     * 0.3.3 (ST-5: Spell Blast, "counter target spell with mana value X", was never offered when it could counter: Forge tests
     * the target with X = 0): the X that equals the top spell's mana value makes it a target, and that X can be paid.
     */
    private boolean countersAtX(SpellAbility sa, SpellAbility top) {
        if (!top.isSpell() || top.getHostCard() == null || !CastWhy.paysX(sa)) return false;
        Integer was = sa.getXManaCostPaid();
        try {
            for (SpellAbility s = sa; s != null; s = s.getSubAbility()) {
                if (!s.usesTargeting() || s.getTargetRestrictions() == null || !s.getTargetRestrictions().getZone().contains(ZoneType.Stack)
                        || !CastWhy.X_TARGET.matcher(s.getParamOrDefault("ValidTgts", "")).find()) continue;
                int x = top.getHostCard().getCMC();
                sa.setXManaCostPaid(x);
                if (s.canTargetSpellAbility(top) && CastWhy.enoughForX(sa, player, x) && payableAtX(sa, x) == Boolean.TRUE) return true;
            }
        } finally {
            sa.setXManaCostPaid(was);
        }
        return false;
    }

    /**
     * 0.3.3 (ST-20 A: Spellstutter Sprite and two Islands against Llanowar Elves got no window): "counter target spell with mana
     * value X or less, where X is the number of Faeries you control" as this enters: the card counts itself by then.
     */
    private boolean targetsWithItself(SpellAbility cast, SpellAbility s, SpellAbility top) {
        Card c = cast.getHostCard();
        if (!cast.isSpell() || !s.isTrigger() && !s.getRootAbility().isTrigger() || c == null || c.isInZone(ZoneType.Battlefield)) return false;
        String x = s.getSVar("X");
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("Count\\$Valid ([^/$]*YouCtrl[^/$]*)").matcher(x);
        if (!m.matches() || !CastWhy.X_TARGET.matcher(s.getParamOrDefault("ValidTgts", "")).find() || !c.isValid(m.group(1).split(","), player, c, s)) return false;
        try {
            s.setSVar("X", x + "/Plus.1");
            return s.canTargetSpellAbility(top);
        } finally {
            s.removeSVar("X");
            if (!x.equals(s.getSVar("X"))) s.setSVar("X", x);
        }
    }

    /**
     * 0.3.3 (ST-20 B: Whirlwind Denial and Summary Dismissal got no window): counters or exiles what is on the stack without a
     * target, and the opponent's item on top is among it. (Cards that end the turn are left out on purpose.)
     */
    private boolean countersWithoutTarget(SpellAbility s, SpellAbility top) {
        if (s.usesTargeting()) return false;
        Card c = s.getHostCard();
        forge.game.ability.ApiType api = s.getApi();
        String which = null;
        if (api == forge.game.ability.ApiType.Counter && s.getParamOrDefault("Defined", "").startsWith("ValidStack ")) which = s.getParam("Defined").substring("ValidStack ".length());
        else if (api == forge.game.ability.ApiType.RepeatEach && s.hasParam("RepeatSpellAbilities") && s.getAdditionalAbility("RepeatSubAbility") != null
                && s.getAdditionalAbility("RepeatSubAbility").getApi() == forge.game.ability.ApiType.Counter) which = s.getParam("RepeatSpellAbilities");
        if (which != null) return top.isValid(which.split(","), player, c, s);
        return api == forge.game.ability.ApiType.ChangeZoneAll && "Stack".equals(s.getParam("Origin")) && top.isSpell() && top.getHostCard() != null
                && top.getHostCard().isValid(s.getParamOrDefault("ChangeType", "Card").split(","), player, c, s);
    }

    /** CastBack.payableAt with an AI controller in place (it never prompts): TRUE, FALSE, or null when it can't be told. */
    private Boolean payableAtX(SpellAbility sa, int x) {
        Boolean[] out = { null };
        player.runWithController(() -> out[0] = CastBack.payableAt(player, sa, x, new ChainPay.Board[] { null }), new PlayerControllerAi(player.getGame(), player, player.getOriginalLobbyPlayer()));
        return out[0];
    }

    /**
     * 0.3.3 (A66, B22: Opposition Agent against a tutor or a fetch, Orcish Bowmasters or Notion Thief against a draw spell): a
     * flash creature you can pay whose own words punish what the item on top is about to do. A flash creature that doesn't
     * care about searching or drawing gets no stop.
     */
    private String punishes(SpellAbility top, List<Playable> playable) {
        boolean searches = false, draws = false;
        for (SpellAbility t = top; t != null; t = t.getSubAbility()) {
            if (t.getApi() == forge.game.ability.ApiType.ChangeZone && t.getParamOrDefault("Origin", "").contains("Library") && t.hasParam("ChangeType") && !t.hasParam("Defined")) searches = true;
            if (t.getApi() == forge.game.ability.ApiType.Draw && top.isSpell()) draws = true;
        }
        if (!searches && !draws) return null;
        for (Playable p : playable) {
            Card c = p.sa().getHostCard();
            if (!p.affordable() || !p.sa().isSpell() || c == null || !c.isCreature()) continue;
            boolean onSearch = false, onDraw = false;
            for (forge.game.staticability.StaticAbility st : c.getStaticAbilities()) {
                onSearch |= st.hasParam("ControlOpponentsSearchingLibrary") || st.getParamOrDefault("AddKeyword", "").contains("SearchLibrary");
                onDraw |= String.valueOf(st.getParam("Mode")).equals("CantDraw");
            }
            for (forge.game.replacement.ReplacementEffect re : c.getReplacementEffects()) {
                onSearch |= re.hasParam("FoundSearchingLibrary");
                onDraw |= String.valueOf(re.getMode()).startsWith("Draw") && !re.getParamOrDefault("ValidPlayer", "").startsWith("You");
            }
            for (forge.game.trigger.Trigger t : c.getTriggers()) {
                onSearch |= t.getMode() == forge.game.trigger.TriggerType.SearchedLibrary;
                onDraw |= t.getMode() == forge.game.trigger.TriggerType.Drawn && !t.getParamOrDefault("ValidCard", "").contains("You");
            }
            if ((searches && onSearch) || (draws && onDraw)) return nameOf(c);
        }
        return null;
    }

    /** 0.3.3 (A56, A57, A69, D221): what you hold for the special moments of SmartStops.Held; worked out only when one is here. */
    private SmartStops.Held heldFor(Game game, List<Playable> playable) {
        try {
            forge.game.phase.PhaseHandler ph = game.getPhaseHandler();
            if (!game.getStack().isEmpty()) return SmartStops.Held.NONE;
            forge.game.phase.PhaseType phase = ph.getPhase();
            String trick = null, attack = null, mine = null, ally = null, reached = null;
            if (phase == forge.game.phase.PhaseType.COMBAT_FIRST_STRIKE_DAMAGE || phase == forge.game.phase.PhaseType.END_OF_TURN) {
                boolean end = phase == forge.game.phase.PhaseType.END_OF_TURN;
                for (Playable p : playable)
                    if (p.affordable() && p.sa().isSpell() && p.sa().getHostCard() != null && (end || p.sa().getHostCard().isInstant())) { trick = nameOf(p.sa().getHostCard()); break; }
            }
            if (phase == forge.game.phase.PhaseType.COMBAT_DECLARE_BLOCKERS && ph.isPlayerTurn(player) && game.getCombat() != null) attack = helpsAttack(game.getCombat(), playable);
            if (ph.isPlayerTurn(player) && player.getSharedTeam().size() > 1) {
                StringBuilder b = new StringBuilder();
                for (Card c : player.getCardsIn(ZoneType.Hand)) b.append(c.getId()).append(',');
                for (Playable p : playable) b.append('|').append(p.sa().getHostCard() == null ? 0 : p.sa().getHostCard().getId()).append(p.affordable() ? 'y' : 'n');
                mine = b.append('|').append(player.getManaPool().totalMana()).toString();
                List<SpellAbility> now = new ArrayList<>();
                for (Playable p : playable) if (p.affordable() && sorcerySpeed(p.sa())) now.add(p.sa());
                if (!now.isEmpty()) {
                    ally = reached = ",";
                    for (Player t : player.getSharedTeam()) if (t != player) for (Card c : t.getCreaturesInPlay()) {
                        ally += c.getId() + ",";
                        for (SpellAbility sa : now) if (helpsAsOneOfAll(sa, c)) { reached += c.getId() + ","; break; }
                    }
                }
            }
            return new SmartStops.Held(trick, attack, mine, ally, reached);
        } catch (RuntimeException e) {
            return SmartStops.Held.NONE;
        }
    }

    /**
     * 0.3.3 (D221): sa helps many creatures at once and c, a teammate's, is one of them ("creatures your team controls", "all
     * creatures", "creatures target player controls"). Not Overrun (your own creatures) and not -2/-2 for everybody.
     */
    private boolean helpsAsOneOfAll(SpellAbility sa, Card c) {
        for (SpellAbility s : answerParts(sa)) {
            forge.game.ability.ApiType api = s.getApi();
            if (api != forge.game.ability.ApiType.PumpAll && api != forge.game.ability.ApiType.PutCounterAll && api != forge.game.ability.ApiType.AnimateAll) continue;
            if (s.hasParam("IsCurse") || s.getParamOrDefault("NumAtt", "").startsWith("-") || s.getParamOrDefault("NumDef", "").startsWith("-")
                    || "M1M1".equals(s.getParam("CounterType"))) continue;
            if (!"Battlefield".equals(s.getParamOrDefault("PumpZone", s.getParamOrDefault("ValidZone", s.getParamOrDefault("Zone", "Battlefield"))))) continue;
            try {
                if (s.usesTargeting() ? !s.canTarget(c.getController())
                        : s.hasParam("Defined") && !forge.game.ability.AbilityUtils.getDefinedPlayers(s.getHostCard(), s.getParam("Defined"), s).contains(c.getController())) continue;
                if (s.hasParam("ValidCards") && c.isValid(s.getParam("ValidCards").split(","), player, s.getHostCard(), s)) return true;
            } catch (RuntimeException e) {
                // can't be told before it is cast: once is enough
            }
        }
        return false;
    }

    /** Something you can only do in a main phase with nothing on the stack (Overrun, a creature, Equip), a land aside. */
    private static boolean sorcerySpeed(SpellAbility sa) {
        if (sa.isManaAbility() || sa.isLandAbility() || sa.getHostCard() == null) return false;
        if (sa.isSpell()) return !sa.getHostCard().isInstant() && !sa.getHostCard().hasKeyword(Keyword.FLASH);
        return sa.isPwAbility() || sa.getRestrictions() != null && sa.getRestrictions().isSorcerySpeed();
    }

    /**
     * 0.3.3 (A57, B24): an affordable pump (more power, double strike, infect, lifelink, +1/+1 counters, a flash Equipment) that
     * can go on an attacker of yours, or an ability that adds a combat (Najeela). Removal that could legally target your own
     * attacker, or a pump that only protects, is no reason to stop an attack nobody blocked.
     */
    private String helpsAttack(forge.game.combat.Combat combat, List<Playable> playable) {
        List<Card> mine = new ArrayList<>();
        for (Card a : combat.getAttackers()) if (a.getController() == player) mine.add(a);
        if (mine.isEmpty()) return null;
        for (Playable p : playable) {
            SpellAbility sa = p.sa();
            if (!p.affordable() || sa.isManaAbility() || sa.isLandAbility() || sa.getHostCard() == null) continue;
            for (SpellAbility s : answerParts(sa)) {
                if (s.getApi() == null || s.hasParam("IsCurse")) continue;
                boolean stronger = s.getParamOrDefault("NumAtt", "").matches("\\+(?!0$).*") || s.getParamOrDefault("KW", "").matches(".*(Double Strike|Infect|Lifelink|Toxic).*");
                boolean one = switch (s.getApi()) {
                    case Pump -> stronger;
                    case PutCounter -> s.getParamOrDefault("CounterType", "").startsWith("P1P1");
                    case MultiplyCounter -> true;
                    case Attach -> sa.isSpell();
                    default -> false;
                };
                if (s.getApi() == forge.game.ability.ApiType.AddPhase && s.getParamOrDefault("ExtraPhase", "").contains("Combat")) return nameOf(sa.getHostCard());
                for (Card a : mine) {
                    if (one && (s.usesTargeting() ? s.canTarget(a)
                            : forge.game.ability.AbilityUtils.getDefinedCards(s.getHostCard(), s.getParamOrDefault("Defined", "Self"), s).contains(a))) return nameOf(sa.getHostCard());
                    if ((s.getApi() == forge.game.ability.ApiType.PumpAll && stronger || s.getApi() == forge.game.ability.ApiType.PutCounterAll && s.getParamOrDefault("CounterType", "").startsWith("P1P1"))
                            && a.isValid(s.getParamOrDefault("ValidCards", "Creature").split(","), player, s.getHostCard(), s)) return nameOf(sa.getHostCard());
                }
            }
        }
        return null;
    }

    /**
     * 0.3.3 (hunt batch 1 #5: Cryptic Command, Archmage's Charm, Mystic Snake never got a window): what of this playable
     * could target the top item: its own chain, each mode of a charm, and for a permanent spell its own "when this enters"
     * triggers (a flash creature that counters).
     */
    private List<SpellAbility> answerParts(SpellAbility sa) {
        List<SpellAbility> out = new ArrayList<>();
        try {
            for (SpellAbility s = sa; s != null; s = s.getSubAbility()) {
                out.add(s);
                if (s.getApi() == forge.game.ability.ApiType.Charm)
                    for (forge.game.spellability.AbilitySub m : s.getAdditionalAbilityList("Choices"))
                        for (SpellAbility x = m; x != null; x = x.getSubAbility()) {
                            if (x.getActivatingPlayer() == null) x.setActivatingPlayer(player);
                            out.add(x);
                        }
            }
            Card h = sa.getHostCard();
            if (sa.isSpell() && h != null && h.isPermanent()) {
                for (forge.game.trigger.Trigger t : h.getTriggers()) {
                    if (t.getMode() != forge.game.trigger.TriggerType.ChangesZone || !"Battlefield".equals(t.getParam("Destination"))
                            || !t.getParamOrDefault("ValidCard", "").contains("Self")) continue;
                    for (SpellAbility x = t.ensureAbility(); x != null; x = x.getSubAbility()) {
                        if (x.getActivatingPlayer() == null) x.setActivatingPlayer(player);
                        out.add(x);
                    }
                }
            }
        } catch (RuntimeException e) {
            // what we have so far
        }
        return out;
    }

    /** 0.3.3 (hunt batch 1 #9): the item has chosen targets, and (magnet != null) one of them could be changed to magnet. */
    private static boolean redirectable(SpellAbility top, Card magnet) {
        boolean targets = false, toMagnet = magnet == null;
        for (SpellAbility t = top; t != null; t = t.getSubAbility()) {
            if (t.getTargets() == null || t.getTargets().isEmpty()) continue;
            targets = true;
            if (magnet != null && t.usesTargeting() && t.canTarget(magnet)) toMagnet = true;
        }
        return targets && toMagnet;
    }

    /**
     * 0.3.3 (channel review: "don't overcorrect into nagging"): could this action be paid now? Yes when affordable, when
     * our exact check isn't sure (ChainPay UNKNOWN), or when a static grants it convoke / improvise / delve / emerge /
     * assist only on the stack; no only when ChainPay is sure it can't (every source modelled). A wipe or a targeted spell
     * then stops you unless nothing at all could be paid (tapped out with only mana spells), and always for a free spell.
     */
    private boolean mayBePayable(Playable p) {
        if (p.affordable() || p.chain() != ChainPay.Verdict.NO) return true;
        return StackCost.otherWaysOnStack(p.sa(), player);
    }

    /** onlyZero (0.3.3): not affordable because only X = 0 can be paid, and it isn't sure that this does nothing (CastWhy.atZero).
     *  price: the cost the affordability check worked out (null when it didn't), for costNow. */
    record Playable(SpellAbility sa, boolean affordable, ChainPay.Verdict chain, boolean onlyZero, StackCost.Price price) {
        Playable(SpellAbility sa, boolean affordable, ChainPay.Verdict chain) { this(sa, affordable, chain, false, null); }
        Playable(SpellAbility sa, boolean affordable) { this(sa, affordable, null); }
        /** Not affordable, and that is certain. */
        boolean surelyNot() { return !affordable && chain == ChainPay.Verdict.NO; }
    }

    /**
     * R11: where a play comes from when it is not your hand, the battlefield or the command zone (null otherwise):
     * {"zone":"Exile"|"Graveyard"|"Library","where":"exile","owner":"Alice","mine":true,"top":true,
     *  "how":"Flashback"|"Escape"|"Foretell"|"Plot"|"May play"|...,"until":"This turn","untilKind":"turn"|"nextTurn"|"lasting"}.
     */
    private JsonObject playFrom(SpellAbility sa, Card card) {
        if (sa.isManaAbility() || card.getZone() == null) return null;
        ZoneType z = card.getZone().getZoneType();
        if (z == ZoneType.Hand && player.isControlled()) {
            // R15 table-polish (boards-c C-8): a Mindslaver turn: the controlled player's hand is not the table's hand, so
            // its spells go to the "Playable now" tray as "<name>'s hand"
            JsonObject o = new JsonObject();
            o.addProperty("zone", "Hand");
            o.addProperty("owner", player.getName());
            o.addProperty("mine", false);
            o.addProperty("where", player.getName() + "'s hand");
            o.addProperty("controlled", true);
            return o;
        }
        if (z == ZoneType.Hand && card.getOwner() != null && card.getOwner() != player) {
            // 0.3.3 (zones audit): Sen Triplets ("you may play cards from that player's hand this turn"): the server offered
            // those cards but the table had no way to show them: the "Playable now" tray takes them as "<name>'s hand"
            JsonObject o = new JsonObject();
            o.addProperty("zone", "Hand");
            o.addProperty("owner", card.getOwner().getName());
            o.addProperty("mine", false);
            o.addProperty("where", card.getOwner().getName() + "'s hand");
            addUntil(o, sa.getMayPlay(), sa.getAlternativeCost());
            return o;
        }
        if (z == ZoneType.Hand || z == ZoneType.Battlefield || z == ZoneType.Command || z == ZoneType.Stack) return null;
        JsonObject o = zoneInfo(player, card);
        forge.game.spellability.AlternativeCost ac = sa.getAlternativeCost();
        forge.game.staticability.StaticAbility may = sa.getMayPlay();
        String how = ac == null ? (may != null ? "May play" : null)
                : switch (ac) { case Foretold -> "Foretell"; case Plotted -> "Plot"; default -> ac.name(); };
        if (how != null) o.addProperty("how", how);
        addUntil(o, may, ac);
        return o;
    }

    /**
     * R15 final-table: the zone part of playFrom ({"zone","owner","mine","where","top"?}) for a card outside the hand, the
     * battlefield and the command zone; also used for the state's "mayPlay" list (ViewJson.mayPlay).
     */
    static JsonObject zoneInfo(Player player, Card card) {
        ZoneType z = card.getZone() == null ? ZoneType.None : card.getZone().getZoneType();
        JsonObject o = new JsonObject();
        String zone = z == ZoneType.Flashback ? "Graveyard" : z.name();
        o.addProperty("zone", zone);
        Player owner = card.getOwner();
        boolean mine = owner == player;
        o.addProperty("owner", owner == null ? null : owner.getName());
        o.addProperty("mine", mine);
        String where = switch (zone) {
            case "Library" -> "the top of " + (mine ? "your" : owner.getName() + "'s") + " library";
            case "Graveyard" -> mine ? "your graveyard" : owner.getName() + "'s graveyard";
            case "Exile" -> mine ? "exile" : owner.getName() + "'s exile";
            default -> zone.toLowerCase();
        };
        o.addProperty("where", where);
        if (z == ZoneType.Library) o.addProperty("top", true);
        return o;
    }

    /** R15 final-table: playFrom's "untilKind" / "until", from the permission's own words (split out of playFrom). */
    static void addUntil(JsonObject o, forge.game.staticability.StaticAbility may, forge.game.spellability.AlternativeCost ac) {
        String desc = may != null && may.hasParam("Description") ? may.getParam("Description").toLowerCase() : "";
        String kind = null, until = null;
        if (desc.contains("until the end of your next turn") || desc.contains("until end of your next turn")) { kind = "nextTurn"; until = "Until end of your next turn"; }
        else if (desc.contains("until your next turn")) { kind = "nextTurn"; until = "Until your next turn"; }
        // R15 final-table: Expressive Iteration's permission says "until end of turn" (it read as no time limit)
        else if (desc.contains("this turn") || desc.contains("until end of turn") || desc.contains("until the end of turn")) { kind = "turn"; until = "This turn"; }
        else if (desc.contains("until your next end step")) { kind = "nextTurn"; until = "Until your next end step"; }
        else if (desc.contains("as long as") || ac != null) kind = "lasting";
        if (kind == null && may != null) {
            // R15 final-table: many permissions only say "You may play remembered card." (Prosper, Laelia, Outpost Siege...):
            // the time limit is the Duration of the effect that granted it (none = until end of turn)
            try {
                Card host = may.getHostCard();
                SpellAbility src = host == null ? null : host.getEffectSourceAbility();
                if (src != null && host.isImmutable()) {
                    String d = src.getParam("Duration");
                    // 0.3.3 (zones audit): permissions built in Forge's Java (Warp, Airbend, Heist) have no Duration and last
                    // while the card stays exiled; only Forge's Effect ability means "this turn" by default
                    if (d == null && src.getApi() != forge.game.ability.ApiType.Effect) kind = "lasting";
                    else if (d == null || d.equals("EndOfTurn") || d.equals("UntilEndOfTurn") || d.equals("EOT") || d.equals("UntilHostLeavesPlayOrEOT")) { kind = "turn"; until = "This turn"; }
                    else if (d.equals("UntilTheEndOfYourNextTurn")) { kind = "nextTurn"; until = "Until end of your next turn"; }
                    else if (d.equals("UntilYourNextTurn")) { kind = "nextTurn"; until = "Until your next turn"; }
                    else if (d.equals("UntilYourNextEndStep")) { kind = "nextTurn"; until = "Until your next end step"; }
                    else kind = "lasting";
                }
            } catch (RuntimeException e) {
                // only a hint
            }
        }
        if (kind != null) o.addProperty("untilKind", kind);
        if (until != null) o.addProperty("until", until);
    }

    /** R15 final-table: exiled cards this player may play, by card id, as seen at its last priority (newlyPlayableStop). */
    private Set<Integer> mayPlaySeen = new java.util.HashSet<>();

    /**
     * R15 final-table (acceptance F4, the owner's Jeska's Will complaint): cards that became playable from exile for this
     * player since its last priority (Jeska's Will, Light Up the Stage, Chandra's +1, Expressive Iteration, Outpost Siege,
     * Prosper, Gonti...). Returns the stop reason ("You may play Counterspell and Mountain from exile until the end of your
     * next turn"), or null when nothing is new; the callers never pass that priority without asking, so the player always
     * sees them in the "Playable now" tray, affordable or not. The game log names them too (public: they are face up in
     * exile; a face-down one is "a face-down card"): "You exiled Counterspell and Mountain: you may play them ...".
     */
    private String newlyPlayableStop(Game game) {
        try {
            Set<Integer> now = new java.util.HashSet<>();
            List<Card> fresh = new ArrayList<>();
            for (Card c : game.getCardsIn(ZoneType.Exile)) {
                // 0.3.3 (F-4: Share the Spoils and Evelyn stopped you every turn): a card you were told about stays told while it is
                // in exile, also when its permission comes and goes with the turn
                if (c.mayPlay(player).isEmpty()) { if (mayPlaySeen.contains(c.getId())) now.add(c.getId()); continue; }
                now.add(c.getId());
                if (!mayPlaySeen.contains(c.getId())) fresh.add(c);
            }
            mayPlaySeen = now;
            if (fresh.isEmpty() || decider.hasConceded()) return null;
            java.util.Collections.reverse(fresh);   // Forge's exile lists the newest first: name them in the order they were exiled
            // one sentence per "until" (usually all the same), in the order the cards were exiled
            Map<String, List<String>> byUntil = new java.util.LinkedHashMap<>();
            Map<String, List<String>> shownByUntil = new java.util.LinkedHashMap<>();
            boolean byOther = false;   // 0.3.3 (F-4): "You exiled ..." only for an effect of yours
            for (Card c : fresh) {
                JsonObject u = new JsonObject();
                forge.game.staticability.StaticAbility may = c.mayPlay(player).get(0).getAbility();
                addUntil(u, may, null);
                byOther |= may != null && may.getHostCard() != null && may.getHostCard().getController() != player;
                String until = !u.has("until") ? "" : switch (u.get("until").getAsString()) {
                    case "This turn" -> "this turn";
                    case "Until end of your next turn" -> "until the end of your next turn";
                    case "Until your next turn" -> "until your next turn";
                    case "Until your next end step" -> "until your next end step";
                    default -> "";
                };
                boolean hidden = c.isFaceDown();
                byUntil.computeIfAbsent(until, k -> new ArrayList<>()).add(hidden ? "a face-down card" : c.getName());
                shownByUntil.computeIfAbsent(until, k -> new ArrayList<>()).add(nameOf(c));   // this seat may look at them
            }
            boolean you = "You".equals(player.getName());
            String stop = null;
            for (Map.Entry<String, List<String>> e : byUntil.entrySet()) {
                List<String> names = e.getValue();
                String them = names.size() == 1 ? "it" : "them";
                String until = e.getKey().isEmpty() ? "" : " " + (you ? e.getKey() : e.getKey().replace("your", "their"));
                String who = you ? "You" : player.getName();
                game.getGameLog().add(forge.game.GameLogEntryType.INFORMATION, byOther ? who + " may play " + andList(names) + " from exile" + until
                        : who + " exiled " + andList(names) + ": " + (you ? "you" : who) + " may play " + them + until);
                if (stop == null) stop = "You may play " + andList(shownByUntil.get(e.getKey())) + " from exile" + (e.getKey().isEmpty() ? "" : " " + e.getKey());
            }
            return stop;
        } catch (RuntimeException e) {
            return null;   // only a hint: never let it break priority
        }
    }

    /** "A", "A and B", "A, B and C". */
    static String andList(List<String> names) {
        if (names.size() <= 1) return names.isEmpty() ? "" : names.get(0);
        return String.join(", ", names.subList(0, names.size() - 1)) + " and " + names.get(names.size() - 1);
    }

    private static final String FLOATING = "Mana is floating: ";

    /**
     * R11: a reason to stop at a moment smart stops would otherwise pass (empty stack), because of a card you may play
     * from another zone and can afford: mana is floating that could pay for it, or (your end step) it expires.
     */
    private String otherZoneStop(Game game, List<Playable> playable) {
        // 0.3.3 (new-cards audit #3): mana made during your combat (Firebending: "until end of combat", Zuko's {R}{R}{R}) was
        // lost because no combat step stops. Stop once per combat for that mana, only when the floating mana itself can help pay
        // for something you can afford (a Lightning Bolt, Zuko's own {3}).
        String fb = combatManaStop(game, playable);
        if (fb != null) return fb;
        String last = lastUseBeforeOwnTrigger(game, playable);
        if (last != null) return last;
        String win = emptiesBeforeOwnWin(game, playable);
        if (win != null) return win;
        String round = sacrificeBeforeOwnReturn(game, playable);
        if (round != null) return round;
        boolean floating = !player.getManaPool().isEmpty();
        boolean myMain2 = game.getStack().isEmpty() && game.getPhaseHandler().isPlayerTurn(player) && game.getPhaseHandler().getPhase() == forge.game.phase.PhaseType.MAIN2;
        boolean myEnd = game.getPhaseHandler().isPlayerTurn(player) && game.getPhaseHandler().getPhase() == forge.game.phase.PhaseType.END_OF_TURN;
        for (Playable p : playable) {
            if (!p.affordable() || p.sa().isManaAbility()) continue;
            // 0.3.3 (zones audit, BLOCKER for ninja decks): ninjutsu / commander ninjutsu / Sneak need an unblocked attacker,
            // so their only window is after blocks on your turn; Forge lists them only when legal, so other decks get no stop
            if (game.getStack().isEmpty() && game.getPhaseHandler().isPlayerTurn(player)
                    && game.getPhaseHandler().getPhase() == forge.game.phase.PhaseType.COMBAT_DECLARE_BLOCKERS
                    && (p.sa().isNinjutsu() || p.sa().isSneak()) && p.sa().getHostCard() != null)
                return "Unblocked attacker: you can still bring in " + nameOf(p.sa().getHostCard());
            JsonObject from = playFrom(p.sa(), p.sa().getHostCard());
            if (from == null) continue;
            String name = nameOf(p.sa().getHostCard());
            // 0.3.3 (B97: an exiled land expired unplayed: it can't be played in the end step, where the reminder came): main phase 2
            if (myMain2 && p.sa().isLandAbility() && lastTurnFor(game, p.sa(), from))
                return "Last chance: " + name + " (from " + from.get("where").getAsString() + ") can only be played this turn, and lands only in a main phase";
            String kind = from.has("untilKind") ? from.get("untilKind").getAsString() : "";
            if (floating) return FLOATING + "you can still play " + name + " from " + from.get("where").getAsString();
            // 0.3.3 (zones audit): "until end of your NEXT turn" was announced a whole turn early: only "this turn" now
            if (myEnd && kind.equals("turn")) return "Last chance: " + name + " (from " + from.get("where").getAsString() + ") can only be played " + from.get("until").getAsString().toLowerCase();
            // 0.3.3 (B96: no reminder at all on the real last turn)
            if (myEnd && lastTurnFor(game, p.sa(), from)) return "Last chance: " + name + " (from " + from.get("where").getAsString() + ") can only be played this turn";
        }
        return null;
    }

    /**
     * 0.3.3 (B96, B97): on your own turn, does this permission end with it? "This turn" does; "until the end of your next turn" does
     * on the first turn of yours after the one it was given in (it is still in force, so no turn of yours lies between).
     */
    private boolean lastTurnFor(Game game, SpellAbility sa, JsonObject from) {
        String kind = from.has("untilKind") ? from.get("untilKind").getAsString() : "";
        if (kind.equals("turn")) return true;
        if (!kind.equals("nextTurn") || !from.has("until") || !"Until end of your next turn".equals(from.get("until").getAsString())) return false;
        int given = sa.getHostCard().getTurnInZone();
        Card by = sa.getMayPlay() == null ? null : sa.getMayPlay().getHostCard();
        if (by != null && by.isImmutable()) given = Math.max(given, by.getTurnInZone());
        return game.getPhaseHandler().getTurn() > given;
    }

    /**
     * Everything Forge says this player could play right now: abilities of cards in the zones a
     * player can act from that Forge says are playable (Card.getAllPossibleAbilities(..., true))
     * and have legal targets. "affordable" is the same test Forge's own UI uses to highlight
     * playable cards (forge.ai.AvailableActions -> ComputerUtilMana.canPayManaCost); spells that
     * fail it are still listed (marked affordable:false) because that test can be too careful.
     * Mana abilities (tap a land for mana) are listed so the player can float mana.
     */
    private List<Playable> playableAbilities() {
        Game game = getGame();
        Set<Card> cards = new LinkedHashSet<>();
        cards.addAll(player.getCardsIn(List.of(ZoneType.Hand, ZoneType.Graveyard, ZoneType.Flashback)));
        cards.addAll(game.getCardsIn(List.of(ZoneType.Battlefield, ZoneType.Exile, ZoneType.Command)));
        // R11 (Jeska's Will bug): the same zones Forge's own scan uses (ComputerUtilAbility.getAvailableCards): the top card
        // of every library (Future Sight, Courser of Kruphix, Bolas's Citadel), plus other players' graveyards for
        // "you may cast ... from a graveyard" effects. Those two only count with a MayPlay permission (see below).
        Set<Card> needMayPlay = new java.util.HashSet<>();
        for (Player p : game.getPlayers()) {
            CardCollectionView lib = p.getCardsIn(ZoneType.Library);
            if (!lib.isEmpty() && cards.add(lib.get(0))) needMayPlay.add(lib.get(0));
            if (p != player) for (Card c : p.getCardsIn(ZoneType.Graveyard)) if (cards.add(c)) needMayPlay.add(c);
        }

        List<Playable> result = new ArrayList<>();
        int[] xAvail = { -1 };   // R19 rules: mana estimate for X spells, computed when needed
        ChainPay.Board[] board = { null };   // the player's mana sources for ChainPay, read when first needed
        java.util.Map<SpellAbility, StackCost.Price> prices = new java.util.IdentityHashMap<>();   // costNow: what the checks below work out
        StackCost.SEEN.set(prices);
        // The affordability check is Forge AI code; run it under an AI controller so it never prompts us.
        try { player.runWithController(() -> {
            for (Card card : cards) {
                for (SpellAbility sa : card.getAllPossibleAbilities(player, true)) {
                    if (!CastWhy.targetable(sa)) continue;   // 0.3.3: X-dependent targets (see CastWhy.targetable)
                    if (CastWhy.noLegalMode(sa)) continue;   // soak B12: a modal spell with no mode that has its targets
                    if (needMayPlay.contains(card) && sa.getMayPlay() == null) continue;
                    // R15 boards-a: every player's "Planar Dice" effect may be activated by anyone (Forge: Activator$ Player), so
                    // the one roll was listed once per player ("Activate Planar Dice (Alice, #..)"): list only your own.
                    if (sa.getApi() == forge.game.ability.ApiType.RollPlanarDice && card.getOwner() != player) continue;
                    // R15 live-modes: Forge's "can't be cast" / "can't be activated" statics (the Oathbreaker rule "a signature spell
                    // only while your Oathbreaker is on the battlefield", Rule of Law, Drannith Magistrate, Pithing Needle...) are only
                    // checked when the spell is played (PlaySpellAbility: checkRestrictions), so the option was listed and a click did
                    // nothing at all. Skipped for X costs (a restriction on the mana value can depend on the X chosen later).
                    boolean xCost = sa.getPayCosts() != null && sa.getPayCosts().hasManaCost() && sa.getPayCosts().getTotalMana().countX() > 0;
                    if (xCost ? CastWhy.stoppedForAnyX(card, sa, player) : !castFromHere(card, sa, () -> sa.checkRestrictions(player))) continue;
                    if (sa.isManaAbility()) {   // only our own permanents' mana abilities, never mid-payment ones
                        if (card.isInZone(ZoneType.Battlefield) && card.getController() == player && !ChainPay.makesNothing(sa, player)) result.add(new Playable(sa, true));
                        continue;
                    }
                    boolean affordable = sa.getPayCosts() == null || !sa.getPayCosts().hasManaCost()
                            || ComputerUtilMana.canPayManaCost(sa, player, 0, false);
                    // Player report (0.2.3, The Wise Mothman): Forge's test won't chain mana abilities that cost mana (Island
                    // pays Darkwater Catacombs, whose {U} pays Overflowing Basin): our exact check (ChainPay) when it says no.
                    // YES: affordable. NO: surely not (every source modelled). UNKNOWN: Forge's "no" stands, worded as unsure.
                    ChainPay.Verdict chain = null;
                    if (!affordable) {
                        if (board[0] == null) board[0] = ChainPay.board(player);
                        chain = ChainPay.check(board[0], sa, player, null).verdict();
                        if (chain == ChainPay.Verdict.YES) affordable = true;
                        // 0.3.3 (Witherbloom report): a cost change that applies only on the stack (instants you cast have
                        // affinity) isn't in Forge's test of the card in hand. ChainPay's cost has it (StackCost.cost); when it
                        // can't tell (a spell that also sacrifices something), Forge's test gets that cost
                        else if (!sa.isEmerge() && StackCost.off(sa, player) > 0) {
                            try {
                                if (ComputerUtilMana.canPayManaCost(StackCost.cost(sa, player, 0), sa, player, false)) { affordable = true; chain = null; }
                            } catch (RuntimeException e) {
                                // only a hint
                            } finally {
                                StackCost.release(sa);
                            }
                        }
                    } else if (!xCost && CastBack.forgeYesButNot(player, sa, board)) {
                        // 0.2.4 payability audit: Forge's "yes" counts mana that can't pay generic costs (Jegantha, Ancient
                        // Ziggurat): Kindred Summons glowed with Forest, two Swamps and Jegantha. Not affordable, surely.
                        affordable = false;
                        chain = ChainPay.Verdict.NO;
                    }
                    // 0.3.3 (payment audit): Deadly Dispute with a Swamp and one Treasure: the Treasure can't be both the
                    // sacrifice and the {1} (also when Forge's own test already says no and our check can't tell: two Treasures)
                    if ((affordable || chain == ChainPay.Verdict.UNKNOWN) && !xCost && sa.getPayCosts() != null && sa.getPayCosts().hasSpecificCostType(forge.game.cost.CostSacrifice.class)
                            && ChainPay.sacrificeEatsMana(board[0] == null ? (board[0] = ChainPay.board(player)) : board[0], sa, player) == ChainPay.Verdict.NO) {
                        affordable = false;
                        chain = ChainPay.Verdict.NO;
                    }
                    // 0.3.3 (ST-20 C1: Three Steps Ahead with one Island up): the spell itself could be paid, but none of its modes with it
                    if ((affordable || chain == ChainPay.Verdict.UNKNOWN) && !xCost && CastQuestions.everyModeSurelyTooDear(sa, player, board)) {
                        affordable = false;
                        chain = ChainPay.Verdict.NO;
                    }
                    // 0.3.4 (fb-0176: Peri Brown's convoke): creatures or artifacts that help pay, looked at exactly
                    if (!affordable && ChainPay.paidWithHelp(board, sa, player, 0)) {
                        affordable = true;
                        chain = ChainPay.Verdict.YES;
                    }
                    // fb-0101 (Cloud, Planet's Champion): cheaper with one of its targets, and payable then
                    if (!affordable && !xCost) {
                        ChainPay.Verdict aimed = StackCost.withTarget(sa, player, 0, board);
                        if (aimed == ChainPay.Verdict.YES) affordable = true;
                        if (aimed != ChainPay.Verdict.NO) chain = aimed;
                    }
                    // CO-4: a tax that has to be paid in life
                    int taxLife = affordable ? StackCost.taxInLife(sa, player) : 0;
                    if (taxLife > 0 && !player.canPayLife(taxLife, false, sa)) { affordable = false; chain = ChainPay.Verdict.NO; }
                    // 0.3.3 (payment audit #11): Offering's discount (Blast-Furnace Hellkite, the Patrons) wasn't counted either
                    if (!affordable && !xCost && offeringPays(sa, player, () -> board[0] == null ? (board[0] = ChainPay.board(player)) : board[0])) {
                        affordable = true;
                        chain = ChainPay.Verdict.YES;
                    }
                    // 0.3.3 (channel review of hunt #7): only the kicked version has a target: its whole cost must be payable
                    List<SpellAbility> kicked = affordable && !xCost ? CastWhy.kickedOnly(sa, player) : List.of();
                    if (!kicked.isEmpty()) {
                        affordable = false;
                        chain = ChainPay.Verdict.NO;
                        for (SpellAbility k : kicked) {
                            if (board[0] == null) board[0] = ChainPay.board(player);
                            ChainPay.Verdict v = ChainPay.check(board[0], k, player, null).verdict();
                            if (v == ChainPay.Verdict.YES || ComputerUtilMana.canPayManaCost(k, player, 0, false)) { affordable = true; chain = null; break; }
                            if (v == ChainPay.Verdict.UNKNOWN) chain = v;
                        }
                    }
                    // R19 rules (#9): Forge counts X as 0, so Banefire glowed with one Mountain while "End my turn
                    // automatically" (rightly) moved on: an X spell is affordable when X = 1 is (CastWhy.realPlay; a
                    // noncreature artifact like Chalice of the Void counts at X = 0). It stays clickable ("try anyway").
                    boolean onlyZero = false;   // 0.3.3: only X = 0 can be paid, and that may do something
                    // 0.3.3 (F-30: the free first roll said "Forge thinks you can't pay for this yet"): the planar die's X isn't chosen,
                    // it counts your rolls this turn, so X = 0 is a real roll
                    if (affordable && CardMarks.isDieRoll(sa)) {
                        int rolls = card.getGame().getPhaseHandler().getPlanarDiceSpecialActionThisTurn();
                        affordable = rolls == 0 || CastBack.payableAt(player, sa, rolls, board) != Boolean.FALSE;
                    } else if (affordable && xCost) {
                        if (xAvail[0] < 0) xAvail[0] = Math.max(0, ComputerUtilMana.getAvailableManaEstimate(player, true));
                        if (!CastWhy.realPlay(sa, player, true, xAvail[0])) {
                            // 0.3.4 (fb-0176): X = 1 with creatures helping (Stonecoil Serpent with Peri Brown)
                            affordable = CastWhy.enoughForX(sa, player, 1) && ChainPay.paidWithHelp(board, sa, player, 1);
                            if (affordable) chain = ChainPay.Verdict.YES;
                            // 0.3.3 (ST-3b, CA-20: Secure the Wastes with one Plains, Valki tapped out: asked because X = 0 can be
                            // paid): surely not only when X = 0 surely does nothing and not even X = 1 can be paid. Else it stays
                            // open: you are stopped for a threat and your turn doesn't end by itself (CastWhy.atZero)
                            // (only an X you choose: the planar die's X counts your rolls)
                            String x = sa.getSVar("X").isEmpty() ? card.getSVar("X") : sa.getSVar("X");
                            if (!affordable && x.startsWith("Count$xPaid")) {
                                boolean zero = CastBack.payableAt(player, sa, 0, board) != Boolean.FALSE, one = CastWhy.enoughForX(sa, player, 1) && CastBack.payableAt(player, sa, 1, board) != Boolean.FALSE;
                                boolean nothing = !one && (!zero || CastWhy.atZero(sa) == CastWhy.AtZero.NOTHING);   // with X = 1 it stays open anyway
                                chain = nothing ? ChainPay.Verdict.NO : ChainPay.Verdict.UNKNOWN;
                                onlyZero = !nothing && !one;
                            }
                        }
                    }
                    if (!affordable && xCost && !CardMarks.isDieRoll(sa) && CastWhy.enoughForX(sa, player, 1) && StackCost.withTarget(sa, player, 1, board) == ChainPay.Verdict.YES) {   // fb-0101: Fireball with Killian
                        affordable = true;
                        chain = ChainPay.Verdict.YES;
                        onlyZero = false;
                    }
                    result.add(new Playable(sa, affordable, chain, onlyZero, prices.get(sa)));
                }
            }
        }, new PlayerControllerAi(game, player, player.getOriginalLobbyPlayer())); } finally { StackCost.SEEN.remove(); }
        return result;
    }

    /**
     * 0.3.3 (staples audit #5, with batch 1 #9's rule: stop for your own trigger only when an affordable action makes sense
     * there): your own trigger on top will remove its card (a Saga's last chapter: the Saga is sacrificed after it; a trigger
     * that sacrifices its own source) and that card has an affordable activated ability: the last chance to use it. Urza's
     * Saga's chapter III used to resolve at once, losing the second Construct every game.
     */
    private String lastUseBeforeOwnTrigger(Game game, List<Playable> playable) {
        try {
            if (game.getStack().isEmpty()) return null;
            SpellAbility top = game.getStack().peekAbility();
            if (top == null || top.getActivatingPlayer() != player || !top.isTrigger()) return null;
            Card host = top.getHostCard();
            if (host == null || !host.isInZone(ZoneType.Battlefield) || host.getController() != player) return null;
            boolean goes = host.getType().hasSubtype("Saga") && host.getFinalChapterNr() > 0
                    && host.getCounters(forge.game.card.CounterEnumType.LORE) >= host.getFinalChapterNr();
            for (SpellAbility s = top; s != null && !goes; s = s.getSubAbility())
                if (s.getApi() == forge.game.ability.ApiType.Sacrifice && ("Self".equals(s.getParamOrDefault("Defined", ""))
                        // 0.3.3 (D85): evoke's own trigger is a plain "sacrifice this"; one you could pay for instead isn't sure
                        || (!s.hasParam("Defined") && "Self".equals(s.getParamOrDefault("SacValid", "Self")) && !s.hasParam("UnlessCost") && !s.hasParam("Optional") && !s.hasParam("ConditionCheckSVar")))) goes = true;
            if (!goes) return null;
            String blink = blinks(host, playable);
            if (blink != null) return "Your " + host.getName() + "'s trigger is about to remove it: " + blink + " can save it";
            for (Playable p : playable) {
                SpellAbility sa = p.sa();
                if (sa.isManaAbility() || sa.isSpell() || sa.isLandAbility() || !p.affordable() || sa.getHostCard() != host) continue;
                return "Last chance to use " + host.getName() + ": its " + topName(top) + " is about to remove it";
            }
        } catch (RuntimeException e) {
            // no stop
        }
        return null;
    }

    /**
     * fb-0194 (Thassa's Oracle, then Demonic Consultation: the trigger had resolved by itself before he could answer it, and he was
     * decked): your own trigger that wins only with few enough cards in your library, and has too many now, while you can pay for
     * something that takes the rest of them. Any other instant (a Brainstorm with half a deck left) is no reason to stop.
     */
    private String emptiesBeforeOwnWin(Game game, List<Playable> playable) {
        try {
            if (game.getStack().isEmpty()) return null;
            SpellAbility top = game.getStack().peekAbility();
            if (top == null || top.getActivatingPlayer() != player || !top.isTrigger()) return null;
            SpellAbility win = top;
            while (win != null && win.getApi() != forge.game.ability.ApiType.WinsGame) win = win.getSubAbility();
            if (win == null || !win.getParamOrDefault("ConditionSVarCompare", "").startsWith("LE")
                    || !win.getSVar(win.getParamOrDefault("ConditionCheckSVar", "")).startsWith("Count$ValidLibrary Card.YouOwn")) return null;
            Card host = win.getHostCard();
            int tooMany = player.getCardsIn(ZoneType.Library).size()
                    - forge.game.ability.AbilityUtils.calculateAmount(host, win.getParam("ConditionSVarCompare").substring(2), win);
            if (tooMany <= 0) return null;   // it wins as it is
            for (Playable p : playable) {
                if (p.sa().isManaAbility() || !p.affordable()) continue;
                for (SpellAbility s : answerParts(p.sa()))
                    if (takesFromLibrary(s) >= tooMany) return "Your " + host.getName() + " trigger hasn't resolved yet: " + nameOf(p.sa().getHostCard()) + " can still empty your library first";
            }
        } catch (RuntimeException e) {
            // no stop
        }
        return null;
    }

    /**
     * fb-0100 (Karmic Guide, Sister Hospitaller, Zulaport Cutthroat and a sacrifice outlet: the Guide's trigger resolved by itself, so
     * she was never in the graveyard when Sister's trigger looked for a creature): your own trigger is about to return a creature card
     * whose own "when this enters" trigger could return the creature this one comes from, that creature is still on the battlefield,
     * and you can sacrifice it for free now. Asked only for such a pair: once it is sacrificed, or with any other card coming back
     * (a Viscera Seer beside Karmic Guide for a Grizzly Bears), the trigger resolves as always.
     */
    private String sacrificeBeforeOwnReturn(Game game, List<Playable> playable) {
        try {
            if (game.getStack().isEmpty()) return null;
            SpellAbility top = game.getStack().peekAbility();
            if (top == null || top.getActivatingPlayer() != player || !top.isTrigger()) return null;
            Card host = top.getHostCard();
            if (host == null || !host.isCreature() || host.isToken() || !host.isInZone(ZoneType.Battlefield) || host.getController() != player) return null;
            Card back = null;
            for (SpellAbility s = top; s != null && back == null; s = s.getSubAbility())
                if (returnsFromGraveyard(s) && s.getTargets() != null)
                    for (Card c : s.getTargets().getTargetCards()) if (c.isInZone(ZoneType.Graveyard) && returnsWhenEntering(c, host)) { back = c; break; }
            if (back == null) return null;
            for (Playable p : playable)
                if (p.affordable() && freeOutletFor(p.sa(), host))
                    return "Your " + host.getName() + " can still be sacrificed to " + nameOf(p.sa().getHostCard()) + " before " + back.getName() + " comes back: then " + back.getName() + " can return it";
        } catch (RuntimeException e) {
            // no stop
        }
        return null;
    }

    private static boolean returnsFromGraveyard(SpellAbility s) {
        return s.getApi() == forge.game.ability.ApiType.ChangeZone && s.getParamOrDefault("Origin", "").contains("Graveyard") && "Battlefield".equals(s.getParam("Destination"));
    }

    /** Has this card a "when this enters" trigger that may return `other` from the graveyard? */
    private boolean returnsWhenEntering(Card c, Card other) {
        for (forge.game.trigger.Trigger t : c.getTriggers()) {
            if (t.getMode() != forge.game.trigger.TriggerType.ChangesZone || !"Battlefield".equals(t.getParam("Destination")) || !t.getParamOrDefault("ValidCard", "").contains("Self")) continue;
            for (SpellAbility s = t.ensureAbility(); s != null; s = s.getSubAbility()) {
                String what = s.getParamOrDefault("ValidTgts", s.getParamOrDefault("ChangeType", ""));
                if (returnsFromGraveyard(s) && !what.isEmpty() && other.isValid(what.split(","), player, c, s)) return true;
            }
        }
        return false;
    }

    /** An ability that costs one sacrifice (and at most {T}), which may be this creature: no mana, no life, nothing else. */
    private boolean freeOutletFor(SpellAbility sa, Card creature) {
        if (sa.isSpell() || sa.isLandAbility() || sa.getPayCosts() == null) return false;
        sa.setActivatingPlayer(player);
        boolean takes = false;
        for (forge.game.cost.CostPart c : sa.getPayCosts().getCostParts()) {
            if (c instanceof forge.game.cost.CostTap) continue;
            if (!(c instanceof forge.game.cost.CostSacrifice) || c.payCostFromSource() || takes || !"1".equals(c.getAmount())
                    || !creature.isValid(c.getType().split(";"), player, sa.getHostCard(), sa) || !creature.canBeSacrificedBy(sa, false)) return false;
            takes = true;
        }
        return takes && forge.game.cost.CostPayment.canPayAdditionalCosts(sa.getPayCosts(), sa, false);
    }

    /** How many cards this part of a spell can take from your library (Demonic Consultation, Tainted Pact: all of them). */
    private static int takesFromLibrary(SpellAbility s) {
        if (!s.usesTargeting() && !s.getParamOrDefault("Defined", "You").matches("You|Player") && s.getApi() != forge.game.ability.ApiType.Repeat) return 0;   // somebody else's
        String count = switch (s.getApi() == null ? forge.game.ability.ApiType.InternalIgnoreEffect : s.getApi()) {
            case DigUntil -> "Card.NamedCard".equals(s.getParam("Valid")) && "Exile".equals(s.getParam("RevealedDestination")) ? "all" : null;
            case Repeat -> {
                for (SpellAbility x = s.getAdditionalAbility("RepeatSubAbility"); x != null; x = x.getSubAbility()) if (takesFromLibrary(x) > 0) yield "all";
                yield null;
            }
            case Mill, Draw -> s.getParamOrDefault("NumCards", "1");
            case Dig -> "All".equals(s.getParam("ChangeNum")) && s.getParamOrDefault("DestinationZone", "").matches("Exile|Graveyard|Hand") ? s.getParam("DigNum") : null;
            default -> null;
        };
        return count == null ? 0 : count.equals("all") ? Integer.MAX_VALUE : forge.game.ability.AbilityUtils.calculateAmount(s.getHostCard(), count, s);
    }

    /** 0.3.3 (D85: Mulldrifter evoked with Ephemerate up: no window): an affordable "exile it, then return it" for this card. */
    private String blinks(Card host, List<Playable> playable) {
        for (Playable p : playable) {
            if (!p.affordable() || p.sa().isManaAbility()) continue;
            for (SpellAbility s : answerParts(p.sa())) {
                if (s.getApi() != forge.game.ability.ApiType.ChangeZone || !"Battlefield".equals(s.getParam("Origin")) || !"Exile".equals(s.getParam("Destination"))
                        || !s.usesTargeting() || !s.canTarget(host)) continue;
                for (SpellAbility r = s.getSubAbility(); r != null; r = r.getSubAbility())
                    if ((r.getApi() == forge.game.ability.ApiType.ChangeZone && "Battlefield".equals(r.getParam("Destination")))
                            || (r.getApi() == forge.game.ability.ApiType.DelayedTrigger && s.hasParam("RememberTargets"))) return nameOf(p.sa().getHostCard());
            }
        }
        return null;
    }

    private static String topName(SpellAbility top) {
        Card h = top.getHostCard();
        return top.isTrigger() ? "trigger" : h == null ? "ability" : h.getName();
    }

    private String combatManaAsked = "";   // turn + pool already asked about in this combat (no second stop for the same mana)

    private String firebendTold = "";   // the same for the notice below

    /** fb-0184 (GitHub 15: "Azula's firebending fails to trigger"): with nothing to spend it on, the mana came and went without a word. */
    private void tellFirebending(Game game, String key) {
        if (key.equals(firebendTold) || !game.getStack().isEmpty()) return;
        int n = 0;
        for (forge.game.mana.Mana m : player.getManaPool()) if (m.getSourceCard() != null && m.getSourceCard().hasKeyword(Keyword.FIREBENDING)) n++;
        if (n == 0) return;
        firebendTold = key;
        decider.note("notice", "Firebending gave you " + n + " red mana until combat ends. You have nothing to spend it on right now.");
    }

    private String combatManaStop(Game game, List<Playable> playable) {
        try {
            forge.game.phase.PhaseType ph = game.getPhaseHandler().getPhase();
            if (player.getManaPool().isEmpty() || !game.getPhaseHandler().isPlayerTurn(player) || ph == null || !ph.name().startsWith("COMBAT_")) return null;
            StringBuilder key = new StringBuilder("t" + game.getPhaseHandler().getTurn() + ":");
            for (forge.game.mana.Mana m : player.getManaPool()) key.append(m.getColor()).append(',');
            if (key.toString().equals(combatManaAsked)) return null;
            ChainPay.Board pool = new ChainPay.Board(player);   // the floating mana alone
            ChainPay.Board full = ChainPay.board(player);
            pool.pool.addAll(full.pool);
            for (Playable p : playable) {
                SpellAbility sa = p.sa();
                if (!p.affordable() || sa.isManaAbility() || sa.isLandAbility() || sa.getPayCosts() == null || !sa.getPayCosts().hasManaCost()) continue;
                forge.game.mana.ManaCostBeingPaid c = ComputerUtilMana.calculateManaCost(sa.getPayCosts(), sa, player, true, 0, false);
                boolean helps = c.getGenericManaAmount() > 0 || ChainPay.check(pool, sa, player, null).verdict() == ChainPay.Verdict.YES;
                if (!helps) for (forge.game.mana.Mana m : player.getManaPool()) if (c.isAnyPartPayableWith(m.getColor(), player.getManaPool())) { helps = true; break; }
                if (!helps) continue;
                combatManaAsked = key.toString();
                // 0.3.3 (PC-10g: "use it before combat ends" was the only stop for it, and didn't say so)
                return "You have mana floating until combat ends: use it now, you may not be asked again (" + nameOf(sa.getHostCard()) + ")";
            }
            tellFirebending(game, key.toString());
        } catch (RuntimeException e) {
            // no stop
        }
        return null;
    }

    /**
     * 0.3.3 (payment audit #11: Blast-Furnace Hellkite with Myr Battlesphere and two Mountains said "needs 7 more", but the cast
     * works): can this spell be paid by sacrificing one permanent for its Offering? For each that could be offered: the cost
     * less that card's mana cost, paid by the other sources (the offered card can't tap for its own payment).
     */
    static boolean offeringPays(SpellAbility sa, Player p, java.util.function.Supplier<ChainPay.Board> board) {
        try {
            Card host = sa.getHostCard();
            if (!sa.isSpell() || sa.isOffering() || host == null || sa.getPayCosts() == null) return false;
            String type = null;
            for (forge.game.keyword.KeywordInterface k : host.getKeywords(forge.game.keyword.Keyword.OFFERING)) { type = k.getOriginal().split(":")[1]; break; }
            if (type == null) return false;
            for (Card c : p.getCardsIn(ZoneType.Battlefield)) {
                if (!c.getType().hasStringType(type) || !c.canBeSacrificedBy(sa, false)) continue;
                forge.game.mana.ManaCostBeingPaid cost = ComputerUtilMana.calculateManaCost(sa.getPayCosts(), sa, p, true, 0, false);
                cost.subtractManaCost(c.getManaCost());
                StackCost.raiseTo(cost, sa, p);   // 0.3.3 (PC-10f): Trinisphere comes last
                if (cost.isPaid() || ChainPay.check(ChainPay.without(board.get(), c), sa, p, cost).verdict() == ChainPay.Verdict.YES) return true;
            }
        } catch (RuntimeException e) {
            // only a hint
        }
        return false;
    }

    // ------------------------------------------------------------------ combat

    /** 0.3.3 (combat audit #8): "At most 2 creatures can attack Bob each combat (you sent 3)" (Crawlspace...), or null. */
    private String attackLimit(Combat combat, List<Card> attackers) {
        try {
            forge.game.combat.GlobalAttackRestrictions g = forge.game.combat.GlobalAttackRestrictions.getGlobalRestrictions(player, combat.getDefenders());
            Map<GameEntity, Integer> sent = new java.util.LinkedHashMap<>();
            for (Card c : attackers) { GameEntity d = combat.getDefenderByAttacker(c); if (d != null) sent.merge(d, 1, Integer::sum); }
            for (Map.Entry<GameEntity, Integer> e : sent.entrySet()) {
                Integer max = g.getDefenderMax().get(e.getKey());
                if (max != null && e.getValue() > max)
                    return "At most " + max + " creature" + (max == 1 ? "" : "s") + " can attack " + e.getKey().getName() + " each combat (you sent " + e.getValue() + ")";
            }
            if (g.getMax() != null && attackers.size() > g.getMax())
                return "At most " + g.getMax() + " creature" + (g.getMax() == 1 ? "" : "s") + " can attack each combat (you sent " + attackers.size() + ")";
        } catch (RuntimeException e) {
            // no detail
        }
        return null;
    }

    /**
     * 0.3.3 (combat audit #6: Bob and Cara both have Elspeth, Knight-Errant; one "All -> Elspeth" button, and a click on
     * Cara's Elspeth attacked Bob's): the table keys the chosen defender by this name, so two card defenders with the same
     * name get their controller's name added ("Elspeth, Knight-Errant (Cara)"), and the id if that is still the same.
     */
    private static String defenderName(Combat combat, GameEntity d) {
        if (!(d instanceof Card dc)) return d.getName();
        int same = 0, sameOwner = 0;
        for (GameEntity o : combat.getDefenders()) {
            if (!(o instanceof Card oc) || !oc.getName().equals(dc.getName())) continue;
            same++;
            if (oc.getController() == dc.getController()) sameOwner++;
        }
        if (same <= 1) return d.getName();
        return dc.getName() + " (" + dc.getController().getName() + (sameOwner > 1 ? ", #" + dc.getId() : "") + ")";
    }

    /** Forge asks: "which creatures attack, and whom?" */
    @Override
    public void declareAttackers(Player attacker, Combat combat) {
        // 0.3.3 (hunt variants B: in Team battle Mogg Flunkies attacking alone was accepted, Forge refused the team's attack
        // and asked again, but the first try's attackers were still in combat, so every answer, "no attacks" too, was
        // refused for good): this player's attackers from an earlier try are taken out first, and the reason is shown
        String lastRefused = null;
        AttackAnswer last = attackAnswer;
        attackAnswer = null;
        String unpaid = last != null && last.combat().get() == combat && last.attacker() == attacker ? last.unpaid(combat) : null;   // D205
        try {
            List<Card> before = new ArrayList<>();
            for (Card c : combat.getAttackers()) if (c.getController() == attacker) before.add(c);
            if (!before.isEmpty()) {
                lastRefused = teamAttackWhy(combat, before);
                try (var view = getGame().holdCombatView()) { for (Card c : before) combat.removeFromCombat(c); }
                combat.initConstraints();
            }
        } catch (RuntimeException e) {
            // only a repair
        }
        // 0.3.3 (D205: the tax on your only must-attack creature declined, or Trove of Temptation: asked again with no reason, as
        // none of your attackers was left in combat): this very combat was answered before, so Forge took that attack back
        // what is left can be illegal because of it (Mogg Flunkies paid, the Bears beside them not): both are said
        if (unpaid != null && !unpaid.isEmpty())
            lastRefused = unpaid + (lastRefused == null || lastRefused.startsWith("the attack as a whole") ? "" : ", and " + lastRefused.replaceFirst("^At most", "at most")) + ". Pay it, or choose another attack";
        else if (unpaid != null && lastRefused == null) lastRefused = "the attack as a whole wasn't legal (a requirement or restriction is broken); choose again";
        List<Card> creatures = new ArrayList<>();
        List<GameEntity> defenders = new ArrayList<>();
        Decider.Options options = new Decider.Options();
        // R14 sweep (G-10): creatures that must attack if able (goad, "attacks each combat if able"): marked "mustAttack", and
        // named when an attack is refused, so a player (or script) can make a legal attack instead of guessing
        Map<Card, forge.game.combat.AttackRequirement> reqs = java.util.Collections.emptyMap();
        try { reqs = combat.getAttackConstraints().getRequirements(); } catch (RuntimeException e) { /* only a hint */ }
        List<String> mustNames = new ArrayList<>();
        for (Card c : attacker.getCreaturesInPlay()) {
            forge.game.combat.AttackRequirement rq = reqs.get(c);
            boolean must = rq != null && rq.hasRequirement();
            // R18 attack (owner: "All -> Corvina did not pick all of the things that had to attack"): a must-attack creature says
            // why ("mustWhy": "Goaded by Corvina") and which of its defenders satisfy the most requirements ("mustBest"; Forge's
            // own weights, no attack cost), so the table can send it to a legal player when "All -> X" can't take it to X
            String why = must ? mustWhy(c) : null;
            Map<GameEntity, Integer> weight = new java.util.HashMap<>();
            int best = Integer.MIN_VALUE;
            if (must) {
                try { for (org.apache.commons.lang3.tuple.Pair<GameEntity, Integer> p : rq.getSortedRequirements()) weight.put(p.getLeft(), p.getRight()); }
                catch (RuntimeException e) { /* only a hint */ }
                for (GameEntity d : combat.getDefenders()) {
                    if (CombatUtil.canAttack(c, d) && CombatUtil.getAttackCost(getGame(), c, d) == null) best = Math.max(best, weight.getOrDefault(d, 0));
                }
            }
            for (GameEntity d : combat.getDefenders()) {
                if (CombatUtil.canAttack(c, d)) {           // Forge decides who may attack whom
                    JsonObject extra = new JsonObject();
                    extra.add("card", ViewJson.card(c, me()));
                    extra.addProperty("defender", defenderName(combat, d));
                    // 0.3.3 (audit: two planeswalkers with the same name, only one could be attacked): which one, by id (the
                    // table already reads defenderId), and the label names it like any card ("... (Opponent, #123)")
                    if (d instanceof Card dc) extra.addProperty("defenderId", dc.getId());
                    // 0.3.3 (combat audit #8): an attack tax (Propaganda, Ghostly Prison) is shown before Attack is pressed
                    try {
                        forge.game.cost.Cost tax = CombatUtil.getAttackCost(getGame(), c, d);
                        if (tax != null) extra.addProperty("attackTax", tax.toSimpleString());
                    } catch (RuntimeException e) { /* only a hint */ }
                    if (must) {   // R14 sweep (G-10)
                        extra.addProperty("mustAttack", true);
                        if (!mustNames.contains(c.getName())) mustNames.add(c.getName());
                        extra.addProperty("mustWhy", why);   // R18 attack
                        boolean cost = CombatUtil.getAttackCost(getGame(), c, d) != null;
                        if (cost) extra.addProperty("attackCost", true);
                        extra.addProperty("mustBest", !cost && best != Integer.MIN_VALUE && weight.getOrDefault(d, 0) == best);
                    }
                    options.add(ViewJson.label(c, me()) + " attacks " + (d instanceof Card dc2 ? ViewJson.label(dc2, me()) : d.getName()), extra);
                    creatures.add(c);
                    defenders.add(d);
                }
            }
        }
        if (options.size() == 0) return;   // nobody can attack: no question
        // 0.3.3 (combat audit): Forge asks for the attack again until it is legal, so "no attack" with a goaded creature or a
        // Juggernaut froze the game for good. Whoever can't answer (conceded, or refused over and over) gets the legal minimum.
        if (decider.hasConceded()) decider.checkGone();   // 0.3.3 (E-1)
        if (decider.hasConceded() || attackAskedTooOften(combat)) {   // out of the game (QA #7): no question
            declareLegalMinimum(combat, player);
            return;
        }
        // QA #18: "End turn" pressed on your own turn means "no attacks": skip the declaration without asking, unless a
        // creature must attack (then the attack is asked: it is not optional, CR 508.1d).
        if (decider.stops.endTurnSkipsAttack(getGame(), player) && attackLegalForMe(combat, List.of())) {
            decider.autoPassCount++;
            return;
        }

        JsonObject why = new JsonObject();   // why we ask (smart-stops clients show it like a priority stop)
        why.addProperty("stop", "Declare attackers (" + LogWords.turnOf(player) + "): "   // 0.3.3 (G-15)
                + (player.isControlled() ? player.getName() + " has" : "you have") + " creatures that can attack");

        // 0.3.3 (D31's twin, Master Warcraft: you declare another player's attack): whose creatures, and why
        String forOther = attacker == player ? "" : ChoiceWords.declareFor(attacker.getName(), "attack", ChoiceWords.declareSource(getGame(), "DeclaresAttackers", player));
        if (attacker != player) {
            why.addProperty("stop", forOther.trim());
            why.addProperty("attacksFor", attacker.getName());
        }

        String error = lastRefused;
        while (true) {
            String prompt = forOther + "Declare attackers (choose none to not attack)." + (error == null ? "" : " Last try was invalid: " + error);
            List<Integer> chosen = decider.ask("attack", prompt, options, 0, options.size(), false, why);
            List<Card> added = new ArrayList<>();
            error = null;
            java.util.Set<Card> once = new java.util.HashSet<>();
            try (var view = getGame().holdCombatView()) {   // GitHub issue 6: the view of the combat is made once, not once per attacker
                for (int id : chosen) {
                    Card c = creatures.get(id);
                    if (!once.add(c)) { error = c.getName() + " can only attack once"; break; }
                    combat.addAttacker(c, defenders.get(id));
                    added.add(c);
                }
            }
            // 0.3.3 (hunt variants B): in Team battle what an ally can't fix is refused at once (Master of Cruelties attacking
            // with another of your creatures); "can't attack alone" is left to the team's check (the ally may attack too)
            if (error == null && !player.getAllies().isEmpty()) error = ownAttackRestriction(combat, added);
            if (error == null && !attackLegalForMe(combat, added)) {   // e.g. a creature that must attack
                // 0.3.3 (combat audit #8: Crawlspace with three attackers only said "a requirement or restriction is broken", and
                // a goaded creature that WAS attacking was called the problem): an attack limit is named first
                String limit = attackLimit(combat, added);
                error = limit != null ? limit
                        : "Forge says this attack is not legal (a requirement or restriction is broken)"
                        + (mustNames.isEmpty() ? "" : ". Must attack if able: " + String.join(", ", mustNames));   // R14 sweep (G-10)
            }
            if (error == null) {
                offerBands(combat, added);
                attackAnswer = AttackAnswer.of(combat, attacker, added);   // 0.3.3 (D205)
                return;
            }
            try (var view = getGame().holdCombatView()) { for (Card c : added) combat.removeFromCombat(c); }   // undo and ask again
            // conceded at this very question, or refused over and over (0.3.3, hunt variants #2: the net used to count only on
            // entry, so it never stopped a loop inside this method)
            if (decider.hasConceded() || attackAskedTooOften(combat)) {
                declareLegalMinimum(combat, player);
                return;
            }
        }
    }

    /**
     * 0.3.3 (A51, D20: creatures with banding could never attack as a band): once the attack is legal, attackers of one defender
     * can be put together. Asked only when one of them has banding and another creature attacks the same defender; choosing
     * none leaves them separate. Forge does the rest: a band is blocked as one, and you share out the blockers' damage.
     */
    private void offerBands(Combat combat, List<Card> added) {
        for (GameEntity d : combat.getDefenders()) {
            List<Card> alone = new ArrayList<>();
            for (Card c : added) if (combat.getDefenderByAttacker(c) == d) alone.add(c);
            String again = "";
            for (int tries = 0; tries < 20 && !decider.hasConceded(); tries++) {
                if (alone.size() < 2 || alone.stream().noneMatch(BridgeController::canStartBand)) break;
                Decider.Options o = new Decider.Options();
                for (Card c : alone) {
                    JsonObject extra = new JsonObject();
                    extra.add("card", ViewJson.card(c, me()));
                    o.add(ViewJson.label(c, me()), extra);
                }
                List<Integer> ids = decider.ask("choose", again + "Attack " + defenderName(combat, d) + " as a band? Choose the creatures that attack together, or none. "
                        + "A band is any number of creatures with banding and at most one without.", o, 0, alone.size(), false);
                if (ids.size() < 2) break;
                forge.game.card.CardCollection band = new forge.game.card.CardCollection();
                for (int id : ids) band.add(alone.get(id));
                if (!forge.game.combat.AttackingBand.isValidBand(band, false)) { again = "Those can't be one band. "; continue; }
                for (Card c : band) if (c != band.get(0)) combat.addAttacker(c, d, combat.getBandOfAttacker(band.get(0)));
                alone.removeAll(band);
                again = "";
            }
        }
    }

    private static boolean canStartBand(Card c) {
        return c.hasKeyword(forge.game.keyword.Keyword.BANDING) || c.hasKeyword(forge.game.keyword.Keyword.BANDSWITH);
    }

    /**
     * 0.3.3 (D205): the attack this seat declared last, and what each attacker's attack cost (Propaganda) was. Held by the combat
     * itself (each combat, extra ones too, is a new object), so a new combat's first question never gets a reason.
     */
    private record AttackAnswer(java.lang.ref.WeakReference<Combat> combat, Player attacker, Map<Card, String> taxed) {
        static AttackAnswer of(Combat combat, Player attacker, List<Card> sent) {
            Map<Card, String> taxed = new java.util.LinkedHashMap<>();
            for (Card c : sent) {
                try {
                    forge.game.cost.Cost tax = CombatUtil.getAttackCost(attacker.getGame(), c, combat.getDefenderByAttacker(c));
                    if (tax != null) taxed.put(c, tax.toSimpleString());
                } catch (RuntimeException e) { /* only a reason */ }
            }
            return new AttackAnswer(new java.lang.ref.WeakReference<>(combat), attacker, taxed);
        }

        /** The attackers whose cost wasn't paid (Forge took them out of combat), in words; "" when it was something else. */
        String unpaid(Combat now) {
            for (Map.Entry<Card, String> e : taxed.entrySet())
                if (!now.isAttacking(e.getKey())) return e.getKey().getName() + "'s cost to attack (" + e.getValue() + ") wasn't paid";
            return "";
        }
    }

    private AttackAnswer attackAnswer = null;

    /** 0.3.3 (hunt variants B): why the team's attack was refused, by this player's creatures' restrictions where one is broken. */
    private String teamAttackWhy(Combat combat, List<Card> mine) {
        try {
            Map<Card, GameEntity> all = new java.util.HashMap<>();
            for (Card c : combat.getAttackers()) all.put(c, combat.getDefenderByAttacker(c));
            Map<Card, forge.game.combat.AttackRestriction> rs = combat.getAttackConstraints().getRestrictions();
            for (Card c : mine) {
                forge.game.combat.AttackRestriction r = rs.get(c);
                if (r == null) continue;
                for (forge.game.combat.AttackRestrictionType t : r.getViolation(all)) {
                    String w = restrictionWords(c, t);
                    if (w != null) return w;
                }
            }
            // 0.3.3 (F-7: nothing of yours explains it): your allies' creatures that must attack. With an attack limit (Silent
            // Arbiter: one attacker) they are attacking already and take the places, so the limit is said and they are named too
            String limit = attackLimit(combat, new ArrayList<>(combat.getAttackers()));
            List<String> theirs = new ArrayList<>();
            Player me = mine.isEmpty() ? null : mine.get(0).getController();
            for (Map.Entry<Card, forge.game.combat.AttackRequirement> e : combat.getAttackConstraints().getRequirements().entrySet()) {
                Card c = e.getKey();
                if (me == null || c.getController() == me || limit == null && combat.isAttacking(c) || !e.getValue().hasRequirement()) continue;
                boolean could = false;
                for (GameEntity d : combat.getDefenders()) could |= CombatUtil.canAttack(c, d) && CombatUtil.getAttackCost(c.getGame(), c, d) == null;
                if (could) theirs.add(c.getController().getName() + "'s " + c.getName());
            }
            if (limit != null) return limit.replace("(you sent ", "(your team sent ") + (theirs.isEmpty() ? "" : ". " + andList(theirs) + " must attack if able");
            if (!theirs.isEmpty()) return andList(theirs) + " must attack if able; your team attacks together, so choose again";
        } catch (RuntimeException e) {
            // only words
        }
        return "the attack as a whole wasn't legal (a requirement or restriction is broken); choose again";
    }

    private static String restrictionWords(Card c, forge.game.combat.AttackRestrictionType t) {
        return switch (t) {
            case ONLY_ALONE -> c.getName() + " can only attack alone";
            case NOT_ALONE -> c.getName() + " can't attack alone";
            case NEED_TWO_OTHERS -> c.getName() + " can attack only with at least two other creatures";
            case NEED_GREATER_POWER -> c.getName() + " can attack only with a creature with greater power";
            case NEED_BLACK_OR_GREEN -> c.getName() + " can attack only with a black or green creature";
            case NEVER -> c.getName() + " can't attack";
        };
    }

    /** 0.3.3 (hunt variants B): a restriction your own attack breaks whatever the ally does ("can only attack alone"). */
    private static String ownAttackRestriction(Combat combat, List<Card> added) {
        if (added.size() < 2) return null;
        try {
            Map<Card, forge.game.combat.AttackRestriction> rs = combat.getAttackConstraints().getRestrictions();
            for (Card c : added) {
                forge.game.combat.AttackRestriction r = rs.get(c);
                if (r != null && r.getTypes().contains(forge.game.combat.AttackRestrictionType.ONLY_ALONE)) return c.getName() + " can only attack alone";
            }
        } catch (RuntimeException e) {
            // the team's check still runs
        }
        return null;
    }

    private java.lang.ref.WeakReference<Combat> attackAskCombat = null;
    private int attackAskCount = 0;

    /**
     * 0.3.3: safety net: Forge refused this combat's attack 100 times (declined attack taxes stay far below). G-18: counted for
     * each combat; it was for each turn, so the 101st combat of an endless-combat turn (Aggravated Assault + Sword of Feast
     * and Famine) had no attack, and nothing said why.
     */
    private boolean attackAskedTooOften(Combat combat) {
        if (attackAskCombat == null || attackAskCombat.get() != combat) { attackAskCombat = new java.lang.ref.WeakReference<>(combat); attackAskCount = 0; }
        if (++attackAskCount <= 100) return false;
        decider.note("notice", "Your attack was refused 100 times, so the smallest legal attack is declared for you");
        return true;
    }

    /**
     * 0.3.3: no attack if that is legal, else Forge's own smallest legal attack. The requirements are read again first: after
     * a concession the leaver's creatures may be gone already.
     */
    static void declareLegalMinimum(Combat combat) { declareLegalMinimum(combat, null); }

    /** who != null: in a team game only who's own creatures are declared (an ally declares its own). */
    static void declareLegalMinimum(Combat combat, Player who) {
        combat.initConstraints();
        if (CombatUtil.validateAttackers(combat)) return;
        combat.getAttackConstraints().getLegalAttackers().getLeft().forEach((c, d) -> {
            if (who == null || who.getAllies().isEmpty() || c.getController() == who) combat.addAttacker(c, d);
        });
    }

    /**
     * 0.3.3 (hunt variants #2: in Team battle an ally's Juggernaut, or an ally's goaded creature, made every attack of yours
     * refused, End turn and "no attacks" included): validateAttackers counts the whole team's creatures before the ally has
     * declared. In a team game only this player's part is held here: their own creatures that must attack, and the attack
     * limits (Crawlspace). Forge's PhaseHandler still checks the finished team attack.
     */
    private boolean attackLegalForMe(Combat combat, List<Card> added) {
        if (CombatUtil.validateAttackers(combat)) return true;
        if (player.getAllies().isEmpty()) return false;
        try {
            List<Card> mine = new ArrayList<>();
            for (Card c : combat.getAttackers()) if (c.getController() == player) mine.add(c);
            if (attackLimit(combat, mine) != null) return false;
            Map<Card, forge.game.combat.AttackRequirement> reqs = combat.getAttackConstraints().getRequirements();
            for (Card c : player.getCreaturesInPlay()) {
                if (combat.isAttacking(c)) continue;
                forge.game.combat.AttackRequirement rq = reqs.get(c);
                if (rq == null || !rq.hasRequirement()) continue;
                for (GameEntity d : combat.getDefenders())
                    if (CombatUtil.canAttack(c, d) && CombatUtil.getAttackCost(getGame(), c, d) == null) return false;   // could and must attack
            }
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** R18 attack: why a creature must attack, in plain words ("Goaded by Corvina", "Attacks each combat if able"). */
    static String mustWhy(Card c) {
        List<String> why = new ArrayList<>();
        try {
            if (c.isGoaded()) {
                List<String> by = new ArrayList<>();
                for (Player p : c.getGoaded()) by.add(p.getName());
                why.add("Goaded by " + String.join(" and ", by));
            }
            for (GameEntity e : forge.game.staticability.StaticAbilityMustAttack.entitiesMustAttack(c)) {
                String s = e.equals(c) ? "Attacks each combat if able" : "Must attack " + e.getName() + " if able";
                if (!why.contains(s)) why.add(s);
            }
        } catch (RuntimeException e) { /* only a hint */ }
        return why.isEmpty() ? "Must attack if able" : String.join("; ", why);
    }

    /** Forge asks: "which of your creatures block which attackers?" */
    @Override
    public void declareBlockers(Player defender, Combat combat) {
        // 0.3.3 (hunt variants #1: in Team battle one Grizzly Bears blocking a menace attacker froze the game): Forge asks the
        // team again when the team's block is illegal. This player's earlier blocks are taken back first (the creature that
        // already blocked was offered nothing, so the same illegal block came back for ever), and the reason is shown.
        String teamRefused = teamBlockWhy;   // hunt variants A: the team's blocks were taken back at Forge's notice
        teamBlockWhy = null;
        try {
            boolean had = false;
            for (Card b : defender.getCreaturesInPlay()) if (combat.isBlocking(b)) { had = true; break; }
            if (had) {
                teamRefused = CombatUtil.validateTeamBlock(combat, defender);
                for (Card b : defender.getCreaturesInPlay())
                    for (Card a : new ArrayList<>(combat.getAttackersBlockedBy(b))) combat.removeBlockAssignment(a, b);
            }
        } catch (RuntimeException e) {
            // only a repair
        }
        List<Card> blockers = new ArrayList<>();
        List<Card> attackers = new ArrayList<>();
        Decider.Options options = new Decider.Options();
        // R15 boards-c: creatures that must block if able (Lure on an attacker, "blocks each combat if able", "must block
        // CARDNAME"): marked "mustBlock" and named in the prompt, like G-10's mustAttack; before, the prompt invited "choose
        // none" and only a refused answer said "Llanowar Elves must block an attacker".
        List<Card> mustBlock = new ArrayList<>();
        Map<Card, List<Card>> oneOf = new java.util.LinkedHashMap<>();   // 0.3.3 (A116): attacker -> its possible blockers
        for (Card b : defender.getCreaturesInPlay()) {
            try {
                if (CombatUtil.mustBlockAnAttacker(b, combat, null)
                        || forge.game.staticability.StaticAbilityMustBlock.blocksEachCombatIfAble(b) && CombatUtil.canBlock(b, combat)) mustBlock.add(b);
            } catch (RuntimeException e) {
                // only a hint
            }
        }
        CombatDamage pairDamage = new CombatDamage(defender.getGame());   // 0.3.3: "hitBlocker" / "hitAttacker"
        try { oneOf.putAll(blockedByOne(defender, combat, mustBlock)); } catch (RuntimeException e) { /* as before: each must */ }
        for (Card b : defender.getCreaturesInPlay()) {
            for (Card a : combat.getAttackers()) {
                if (mayBlock(a, b, combat)) {     // Forge decides who may block whom
                    JsonObject extra = new JsonObject();
                    extra.add("card", ViewJson.card(b, me()));
                    extra.add("attacker", ViewJson.card(a, me()));
                    if (mustBlock.contains(b)) extra.addProperty("mustBlock", true);   // R15 boards-c
                    else if (oneOf.containsKey(a) && oneOf.get(a).contains(b)) extra.addProperty("oneMustBlock", true);   // 0.3.3 (A116)
                    // 0.3.3 (table audit: Palace Guard, Brave the Sands... 41 scripts): how many attackers this creature may block
                    try { int mb = b.canBlockAny() ? 99 : 1 + b.canBlockAdditional(); if (mb > 1) extra.addProperty("blocksMax", mb); } catch (RuntimeException e) { /* one */ }
                    try { pairDamage.addToBlock(extra, a, b); } catch (RuntimeException e) { /* the table counts power */ }
                    options.add(ViewJson.label(b, me()) + " blocks " + ViewJson.label(a, me()), extra);
                    blockers.add(b);
                    attackers.add(a);
                }
            }
        }
        if (options.size() == 0) return;
        if (decider.hasConceded()) { decider.checkGone(); return; }  // out of the game (QA #7)

        String error = teamRefused;
        // 0.3.3 (hunt variants A, Odric): a team block already illegal before this answer (another member's block) is not
        // this answer's fault: it is left to Forge's team check, which takes the team's blocks back (notifyOfValue)
        String teamBefore = null;
        try { if (!defender.getAllies().isEmpty()) teamBefore = CombatUtil.validateTeamBlock(combat, defender); } catch (RuntimeException e) { /* none */ }
        // 0.3.3 (D31: Odric, Master Tactician: "Declare blockers" on your own turn, with no reason): whose creatures, and why
        String forOther = defender == player ? "" : ChoiceWords.declareFor(defender.getName(), "block", ChoiceWords.declareSource(getGame(), "DeclaresBlockers", player));
        JsonObject blockExtra = new JsonObject();
        if (defender != player) blockExtra.addProperty("blocksFor", defender.getName());
        String ones = "";
        if (!oneOf.isEmpty()) {
            com.google.gson.JsonArray list = new com.google.gson.JsonArray();
            for (Map.Entry<Card, List<Card>> e : oneOf.entrySet()) {
                String t = ChoiceWords.oneMustBlock(e.getKey().getName(), e.getValue().stream().map(Card::getName).toList(), blockersNeeded(e.getKey()));
                ones += " " + t;
                JsonObject o = new JsonObject();
                o.addProperty("attacker", e.getKey().getId());
                o.add("blockers", ChoiceWords.ids(e.getValue()));
                o.addProperty("need", blockersNeeded(e.getKey()));
                o.addProperty("text", t);
                list.add(o);
            }
            blockExtra.add("oneMustBlock", list);
        }
        while (true) {
            String prompt = forOther + "Declare blockers (choose none to not block)." + ones + (error == null ? "" : " Last try was invalid: " + ChoiceWords.refusedBlock(error, combat, defender))
                    + (mustBlock.isEmpty() ? "" : " Must block if able: " + String.join(", ", mustBlock.stream().map(Card::getName).toList()) + ".");   // R15 boards-c
            List<Integer> chosen = decider.ask("block", prompt, options, 0, options.size(), false, blockExtra);
            List<Integer> added = new ArrayList<>();
            error = null;
            try (var view = getGame().holdCombatView()) {   // GitHub issue 6
            for (int id : chosen) {
                if (combat.isBlocking(blockers.get(id), attackers.get(id)) || !mayBlock(attackers.get(id), blockers.get(id), combat)) {   // e.g. already blocking
                    error = blockers.get(id).getName() + " can't also block " + attackers.get(id).getName();
                    break;
                }
                combat.addBlocker(attackers.get(id), blockers.get(id));
                added.add(id);
            }
            }
            if (error == null) {
                error = CombatUtil.validateBlocks(combat, defender);   // null = legal
                if (error != null && error.contains("must block an attacker, but has not been assigned to block any"))   // 0.3.3 (A116)
                    for (Map.Entry<Card, List<Card>> e : oneOf.entrySet())
                        if (combat.getBlockers(e.getKey()).size() < blockersNeeded(e.getKey())) { error = e.getKey().getName() + " must be blocked if able"; break; }
            }
            // 0.3.3 (hunt variants #1): the team's block as a whole (menace: one blocker isn't enough) when no teammate can
            // still add a blocker to complete it
            if (error == null && !teammateCanBlock(combat, defender)) {
                try {
                    String team = CombatUtil.validateTeamBlock(combat, defender);
                    if (team != null && !team.equals(teamBefore)) error = team;
                } catch (RuntimeException e) { /* Forge checks it */ }
            }
            if (error == null) return;
            if (decider.hasConceded()) {   // conceded at this very question: no blocks of theirs are left behind
                for (int id : added) combat.removeBlockAssignment(attackers.get(id), blockers.get(id));
                return;
            }
            for (int id : added) combat.removeBlockAssignment(attackers.get(id), blockers.get(id));
        }
    }

    /**
     * 0.3.3 (A116: Canopy Stalker "must be blocked if able": all three of your creatures were said to have to block): the attackers
     * that only need some of your creatures, with the creatures that could be the one. Those are taken out of mustBlock unless
     * something else makes them block (Lure, "blocks each combat if able", "must block X"), or nobody else could do it.
     */
    private static Map<Card, List<Card>> blockedByOne(Player defender, Combat combat, List<Card> mustBlock) {
        Map<Card, List<Card>> out = new java.util.LinkedHashMap<>();
        java.util.Set<Card> each = new java.util.HashSet<>();
        for (Card b : mustBlock) {
            boolean own = !b.getMustBlockCards().isEmpty() || forge.game.staticability.StaticAbilityMustBlock.blocksEachCombatIfAble(b);
            for (Card a : combat.getAttackers()) if (!own && mayBlock(a, b, combat)) own = blockersNeeded(a) < 0;
            if (own) each.add(b);
        }
        for (Card a : combat.getAttackers()) {
            int need = blockersNeeded(a);
            if (need <= 0) continue;
            List<Card> could = new ArrayList<>();
            for (Card b : mustBlock) if (mayBlock(a, b, combat) && CombatUtil.getBlockCost(b.getGame(), b, a) == null) could.add(b);
            if (could.size() <= need) each.addAll(could); else out.put(a, could);
        }
        // no attacker's words explain it: it is said to have to block, as before
        for (Card m : mustBlock) if (out.values().stream().noneMatch(l -> l.contains(m))) each.add(m);
        mustBlock.retainAll(each);
        return out;
    }

    /** How many blockers an attacker's own "must be blocked" wants: 0 = none, -1 = every creature that can (or not known). */
    private static int blockersNeeded(Card a) {
        // hasStartOfKeyword, like Forge's own check: Lure and Compelled Duel give a hidden keyword, which getKeywords() leaves out
        for (String all : new String[] { "All creatures able to block CARDNAME do so.", "MustBeBlockedByAll", "MustBeBlockedBy " }) if (a.hasStartOfKeyword(all)) return -1;
        if (a.hasStartOfKeyword("CARDNAME must be blocked by two or more creatures if able.")) return 2;
        return a.hasStartOfKeyword("CARDNAME must be blocked if able.") || a.hasStartOfKeyword("CARDNAME must be blocked by exactly one creature if able.") ? 1 : 0;
    }

    /**
     * 0.3.3 (hunt variants A: a menace block by your only creature still froze while the AI ally had a creature that could
     * block: Forge asks a player again only if they have a free blocker, so the illegal block stayed for ever): Forge tells
     * each defender "the team's block isn't legal" before asking again. At that notice (and only that one: no spell, no
     * target, the declare blockers step, the very text of CombatUtil.validateTeamBlock) the whole defending team's blocks are
     * taken back, once, and the reason is kept for the next block question of everyone notified.
     */
    @Override
    public void notifyOfValue(SpellAbility sa, forge.game.GameObject target, String value) {
        if (sa == null && target == null && value != null && teamBlockRefused(value)) return;
        if (publicColour(sa)) {
            // 0.3.3 (B-76: with another person at the table, tapping Mana Confluence or playing Thriving Isle couldn't be undone,
            // "you saw hidden cards"): Forge marks every such notice as hidden information; a colour chosen for mana or for a
            // land as it enters is not. The same log line or message, without that mark.
            String message = forge.util.MessageUtil.formatNotificationMessage(sa, player, target, value);
            if (sa.isManaAbility()) getGame().fireEvent(new forge.game.event.GameEventAddLog(forge.game.GameLogEntryType.LAND, message));
            else getGui().message(message, forge.game.card.CardView.get(sa.getHostCard()).toString());
            return;
        }
        if (sa != null && sa.getApi() == forge.game.ability.ApiType.FlipCoin && target instanceof Player who && sa.getHostCard() != null) {   // 0.3.3 (D44)
            forge.util.Localizer words = forge.util.Localizer.getInstance();
            boolean call = !sa.hasParam("NoCall"), good = String.valueOf(value).equals(words.getMessage(call ? "lblWin" : "lblHeads"));
            if (good || String.valueOf(value).equals(words.getMessage(call ? "lblLose" : "lblTails"))) {
                decider.flipping = new CoinFlips.Flip(sa.getHostCard().getName(), who == player ? "you" : who.getName(), good, call);
                try {
                    super.notifyOfValue(sa, target, value);
                    UndoSupport.barrier(getGame(), UndoSupport.RANDOM_RESULT);
                } finally {
                    decider.flipping = null;
                }
                return;
            }
        }
        // 0.3.3 (row E-6): "Invalid target specification" is Forge's Flagbearer rule: say which card forces it
        if (sa == null && target == null && value != null && value.equals(forge.util.Localizer.getInstance().getMessage("lblInvalidTargetSpecification"))) {
            String why = MustTarget.refused(currentSource(), player);
            if (why != null) { decider.note("notice", why); return; }
        }
        // 0.3.3 (row CA-26: demonstrate in a two-player game: "You picked Opponent", a choice nobody was asked for)
        quietNote = sa != null && sa.getApi() == forge.game.ability.ApiType.ChoosePlayer && sa == onlyChoiceFor;
        try {
            super.notifyOfValue(sa, target, value);
            // 0.3.3 (Vexing Puzzlebox tapped in a payment, Cancel: "You saw hidden cards since then"): Forge marks every such notice as
            // hidden information; what a die or a coin showed is not
            if (sa != null && RANDOM.contains(sa.getApi())) UndoSupport.barrier(getGame(), UndoSupport.RANDOM_RESULT);
        } finally {
            quietNote = false;
        }
    }

    private static final java.util.Set<forge.game.ability.ApiType> RANDOM = java.util.EnumSet.of(forge.game.ability.ApiType.RollDice,
            forge.game.ability.ApiType.RollPlanarDice, forge.game.ability.ApiType.FlipCoin, forge.game.ability.ApiType.FlipOntoBattlefield);

    private static boolean publicColour(SpellAbility sa) {
        // 0.3.3 (J-5: with another person at the table, playing Cavern of Souls or Unclaimed Territory couldn't be undone): a type
        // chosen for a land as it enters is as public as a colour
        return sa != null && sa.getHostCard() != null
                && (sa.isManaAbility() || ((sa.getApi() == forge.game.ability.ApiType.ChooseColor || sa.getApi() == forge.game.ability.ApiType.ChooseType) && sa.getHostCard().isLand() && !sa.isTrigger()));
    }

    /** 0.3.3 (row CA-26): the ability whose player choice had one candidate, and "its note isn't shown" (HeadlessGui). */
    private SpellAbility onlyChoiceFor;
    volatile boolean quietNote;

    private volatile String teamBlockWhy = null;
    private static final Map<forge.game.Game, String> TEAM_BLOCK_CLEARED = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    private boolean teamBlockRefused(String value) {
        try {
            forge.game.Game g = getGame();
            Combat combat = g == null ? null : g.getCombat();
            if (combat == null || g.getPhaseHandler().getPhase() != forge.game.phase.PhaseType.COMBAT_DECLARE_BLOCKERS) return false;
            for (Player q : g.getPlayers()) {
                if (!combat.isPlayerAttacked(q) || q.getSharedTeam().size() < 2) continue;
                if (!value.equals(CombatUtil.validateTeamBlock(combat, q))) continue;
                for (Player t : q.getSharedTeam())
                    for (Card b : new ArrayList<>(combat.getAllBlockers())) if (b.getController() == t) combat.undoBlockingAssignment(b);
                TEAM_BLOCK_CLEARED.put(g, g.getPhaseHandler().getTurn() + "|" + value);
                teamBlockWhy = value;
                return true;
            }
            // the same notice to a second member of the team: the blocks are already taken back; keep the reason
            if ((g.getPhaseHandler().getTurn() + "|" + value).equals(TEAM_BLOCK_CLEARED.get(g))) { teamBlockWhy = value; return true; }
        } catch (RuntimeException e) {
            // not ours: Forge's own message
        }
        return false;
    }

    /**
     * 0.3.3 (hunt batch 1 #6: with an opponent's Drannith Magistrate every spell in your hand was dark): Forge's restriction
     * checks read where a spell is cast from (castFrom), which is set only when it is cast, so "not cast from their hand"
     * held for every card. For a spell the card's current zone is set around the check (as Forge's AI does), and put back
     * whatever happens.
     */
    static boolean castFromHere(Card card, SpellAbility sa, java.util.function.BooleanSupplier check) {
        if (card == null || sa == null || !sa.isSpell() || card.getZone() == null) return check.getAsBoolean();
        forge.game.zone.Zone was = card.getCastFrom();
        try {
            card.setCastFrom(card.getZone());
            return check.getAsBoolean();
        } finally {
            card.setCastFrom(was);
        }
    }

    /** A teammate of defender (not defender) has a creature that could still block one of the attackers. */
    private static boolean teammateCanBlock(Combat combat, Player defender) {
        try {
            for (Player p : defender.getAllies())
                for (Card c : p.getCreaturesInPlay())
                    if (!combat.isBlocking(c)) for (Card a : combat.getAttackers()) if (CombatUtil.canBlock(a, c, combat)) return true;
        } catch (RuntimeException e) {
            return true;   // unsure: leave it to Forge's team check
        }
        return false;
    }

    /**
     * 0.3.3 (combat audit): may this creature block this attacker, whatever else blocks? CombatUtil.canBlock(a, b, combat) also
     * says no while a "must be blocked if able" attacker is unblocked, so with Canopy Stalker attacking none of your creatures
     * could block anything else. validateBlocks still refuses the finished blocks when such an attacker is left unblocked.
     */
    private static boolean mayBlock(Card attacker, Card blocker, Combat combat) {
        return CombatUtil.canBeBlocked(attacker, combat, blocker.getController()) && CombatUtil.canBlock(blocker, combat)
                && CombatUtil.canBlock(attacker, blocker);
    }
}
