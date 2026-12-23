package forge.ai;

import forge.ai.simulation.AiCardLists;
import forge.ai.simulation.TutorPlan;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardCollectionView;
import forge.game.card.CardCopyService;
import forge.game.card.CardLists;
import forge.game.combat.CombatUtil;
import forge.game.cost.CostDiscard;
import forge.game.cost.CostPart;
import forge.game.cost.CostPartMana;
import forge.game.cost.CostSacrifice;
import forge.game.keyword.Keyword;
import forge.game.mana.ManaCostBeingPaid;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.replacement.ReplacementEffect;
import forge.game.replacement.ReplacementType;
import forge.game.spellability.SpellAbility;
import forge.game.staticability.StaticAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;

/**
 * Proliferate (smarter AI, fb-0149, fb-0109): a combo deck's own cards. About 2,400 cards say "AI:RemoveDeck:All" in their script and
 * the normal AI never plays one of them, so Vampiric Tutor or Culling the Weak sat dead in its hand. This frees a small group, chosen
 * by what the card does, and only at a moment when it leads somewhere:
 * a search of its own library for a card it needs, mana that pays for a spell it casts this turn, and a creature or artifact put
 * into play from its hand or graveyard. What the marks are there for stays out: costs or amounts with X, discarding, helping
 * other players, "lose the game unless", a creature that dies at once. It knows only its own hand, its own deck list and what is face up.
 */
public final class SmartPlan {
    /** Life the AI keeps after paying for one of these. */
    private static final int KEEP_LIFE = 8;
    /** A creature worth less than this may be given up for a cost (Forge's own limit for sacrifice costs). */
    private static final int FODDER = 135;

    enum Kind { SEARCH, MANA, FROM_GRAVE, FROM_HAND, ENTERS_FROM_GRAVE }

    private SmartPlan() { }

    // ------------------------------------------------------------------ which cards

    /** Whether the AI may think about this card at all, although its script says "not for the AI". The moment is {@link #decide}'s. */
    static boolean frees(final Player ai, final SpellAbility sa) {
        return kind(ai, sa) != null;
    }

    private static Kind kind(final Player ai, final SpellAbility sa) {
        final Card host = sa.getHostCard();
        if (host == null || !sa.isSpell() || !ComputerUtilCard.isCardRemAIDeck(host) || !SmartAi.on(ai, SmartAi.PLAN)) {
            return null;
        }
        return ai.getController() instanceof PlayerControllerAi pc && pc.getAi().flatMonteCarloActive() ? null // Strong AI compares them itself
                : kindOf(sa);
    }

    /** Whether the card is in the group at all, by its effect alone (for the test that lists the group). */
    public static boolean inGroup(final SpellAbility sa) {
        return sa.isSpell() && sa.getHostCard() != null && ComputerUtilCard.isCardRemAIDeck(sa.getHostCard()) && kindOf(sa) != null;
    }

    /** What the spell is by its effect, or null when it isn't one of these. */
    static Kind kindOf(final SpellAbility sa) {
        final Card host = sa.getHostCard();
        if (sa.isBuyback() || !simpleCost(sa)) {
            return null;
        }
        if (host.isPermanent()) {
            return host.isCreature() && !hasX(sa) && host.getTriggers().stream().anyMatch(SmartPlan::returnsOnEntering) ? Kind.ENTERS_FROM_GRAVE : null;
        }
        if (sa.getApi() == ApiType.Mana) {
            return sa.getSubAbility() == null && mana(sa) != null ? Kind.MANA : null;
        }
        if (sa.getApi() != ApiType.ChangeZone || sa.hasParam("UnlessCost") || sa.hasParam("AtRandom") || hasX(sa)) {
            return null;
        }
        final String from = sa.getParamOrDefault("Origin", "");
        if ("Library".equals(from)) {
            // one card for itself, into the hand or on top; nothing but a fixed loss of life comes with it
            return TutorPlan.isLibraryTutor(sa) && !sa.usesTargeting() && !sa.hasParam("DefinedPlayer")
                    && "1".equals(sa.getParamOrDefault("ChangeNum", "1")) && lifeLost(sa) >= 0 ? Kind.SEARCH : null;
        }
        if (!"Battlefield".equals(sa.getParam("Destination"))) {
            return null;
        }
        if ("Graveyard".equals(from)) {
            return sa.usesTargeting() && ownOnly(sa) && lifeLost(sa) >= 0 ? Kind.FROM_GRAVE : null;
        }
        return "Hand".equals(from) && !sa.hasParam("DefinedPlayer") && sa.getParamOrDefault("ChangeType", "").startsWith("Creature")
                && attacksAtOnce(sa) ? Kind.FROM_HAND : null;
    }

    /** Mana, and at most one creature or artifact given up. */
    private static boolean simpleCost(final SpellAbility sa) {
        for (final CostPart part : sa.getPayCosts().getCostParts()) {
            if (part instanceof CostDiscard || !(part instanceof CostPartMana || part instanceof CostSacrifice sac && "1".equals(sac.getAmount())
                    && !sac.payCostFromSource())) {
                return false;
            }
        }
        return true;
    }

    private static boolean hasX(final SpellAbility sa) {
        return sa.costHasManaX() || "X".equals(sa.getParam("ChangeNum")) || sa.getParamOrDefault("ChangeType", "").matches(".*(EQ|LE|GE)X.*")
                || sa.usesTargeting() && (sa.getTargetRestrictions().getMinTargets() + sa.getTargetRestrictions().getMaxTargets()).contains("X");
    }

    /** What comes after the search or the return: the life it costs, or -1 when something else happens too. */
    private static int lifeLost(final SpellAbility sa) {
        int life = 0;
        for (SpellAbility sub = sa.getSubAbility(); sub != null; sub = sub.getSubAbility()) {
            final String amount = sub.getParamOrDefault("LifeAmount", "");
            if (sub.getApi() == ApiType.LoseLife && !sub.usesTargeting() && "You".equals(sub.getParamOrDefault("Defined", "You")) && amount.matches("\\d{1,2}")) {
                life += Integer.parseInt(amount);
            } else if (sub.getApi() != ApiType.Cleanup) {
                return -1;
            }
        }
        return life;
    }

    private static boolean ownOnly(final SpellAbility sa) {
        for (final String valid : sa.getTargetRestrictions().getValidTgts()) {
            if (!valid.contains("YouCtrl") && !valid.contains("YouOwn")) {
                return false;
            }
        }
        return true;
    }

    /** "That creature gains haste. Sacrifice it at the end of the turn": one attack. */
    private static boolean attacksAtOnce(final SpellAbility sa) {
        boolean haste = false;
        for (SpellAbility sub = sa.getSubAbility(); sub != null; sub = sub.getSubAbility()) {
            haste |= sub.getParamOrDefault("Keywords", "").contains("Haste");
            if (sub.getApi() != ApiType.Animate && sub.getApi() != ApiType.Pump && sub.getApi() != ApiType.Cleanup) {
                return false;
            }
        }
        return haste;
    }

    /** "When this enters, return target creature card from your graveyard to the battlefield", also for its mana value in life. */
    private static boolean returnsOnEntering(final Trigger t) {
        if (t.getMode() != TriggerType.ChangesZone || !"Battlefield".equals(t.getParam("Destination")) || !"Card.Self".equals(t.getParam("ValidCard"))) {
            return false;
        }
        final SpellAbility effect = t.ensureAbility();
        if (effect == null || effect.getApi() != ApiType.ChangeZone || !"Graveyard".equals(effect.getParam("Origin"))
                || !"Battlefield".equals(effect.getParam("Destination")) || !effect.usesTargeting() || hasX(effect) || !ownOnly(effect)) {
            return false;
        }
        final SpellAbility sub = effect.getSubAbility();
        return sub == null || sub.getApi() == ApiType.LoseLife && !sub.usesTargeting() && sub.getSubAbility() == null;
    }

    /** The mana it makes, one letter each; null when that isn't a fixed amount of fixed colours. */
    private static String[] mana(final SpellAbility sa) {
        final String amount = sa.getParamOrDefault("Amount", "1");
        final String made = sa.getParamOrDefault("Produced", "");
        if (!amount.matches("\\d") || !made.matches("[WUBRGC]( [WUBRGC])*") || sa.hasParam("RestrictValid")) {
            return null;
        }
        return (made + " ").repeat(Integer.parseInt(amount)).trim().split(" ");
    }

    // ------------------------------------------------------------------ when

    /** False: not now. True: yes. Null: nothing of ours, or good as far as this goes, and the usual check decides. */
    static Boolean decide(final Player ai, final SpellAbility sa) {
        final Kind kind = kind(ai, sa);
        if (kind == null) {
            return null;
        }
        if (kind == Kind.MANA) {
            final Card leadsTo = ownMain(ai) ? target(ai, sa) : null;
            if (leadsTo != null) {
                memory(ai)[0] = ai.getGame().getPhaseHandler().getTurn();
                memory(ai)[1] = leadsTo.getId();
            }
            return leadsTo != null;
        }
        final boolean good = switch (kind) {
            case SEARCH -> searchNow(ai, sa);
            case FROM_GRAVE -> returnNow(ai, sa);
            case FROM_HAND -> attackNow(ai, sa);
            default -> bringBackNow(ai, sa);
        };
        // the usual check never gives up a creature or artifact for a card (the AI's profile says so): there this answer counts
        return !good ? Boolean.FALSE : kind == Kind.FROM_HAND || sacrifices(sa) ? Boolean.TRUE : null;
    }

    private static boolean ownMain(final Player ai) {
        final PhaseHandler ph = ai.getGame().getPhaseHandler();
        return ph.isPlayerTurn(ai) && ph.getPhase().isMain() && ai.getGame().getStack().isEmpty();
    }

    private static boolean searchNow(final Player ai, final SpellAbility sa) {
        final PhaseHandler ph = ai.getGame().getPhaseHandler();
        final boolean onTop = "Library".equals(sa.getParam("Destination"));
        if (onTop && sa.getHostCard().isInstant()) {
            // right before its own turn: the card is drawn before anybody can do anything about it
            if (!ph.is(PhaseType.END_OF_TURN) || ph.getNextTurn() != ai || !ai.getGame().getStack().isEmpty()) {
                return false;
            }
        } else if (!ownMain(ai)) {
            return false;
        }
        if (onTop && (memory(ai)[2] == ph.getTurn() || skipsDraw(ai))) {
            return false; // a second search would shuffle the first card away
        }
        final int life = lifeLost(sa);
        if (life > 0 && (ai.getLife() - life < KEEP_LIFE || ComputerUtil.aiLifeInDanger(ai, false, life))) {
            return false;
        }
        final CardCollectionView library = ai.getCardsIn(ZoneType.Library), seen = ai.getSearchableLibrary(sa, ai);
        if (seen == null || seen.size() < library.size()) {
            return false; // it can't search, or only the top cards, which it may not know in advance
        }
        final CardCollection pool = TutorPlan.pool(ai, sa);
        if (pool.isEmpty() || !(needed(ai, sa, pool) != null || TutorPlan.hasPlanTarget(ai, sa) || nothingToPlay(ai, sa.getHostCard()))) {
            return false;
        }
        return !sacrifices(sa) || fodder(ai, sa) != null;
    }

    private static boolean returnNow(final Player ai, final SpellAbility sa) {
        final CardCollection own = CardLists.filter(ai.getCardsIn(ZoneType.Graveyard), c -> sa.canTarget(c));
        if (!ownMain(ai) || own.isEmpty()) {
            return false;
        }
        final Card best = ComputerUtilCard.getMostExpensivePermanentAI(own);
        if (sacrifices(sa)) {
            final Card given = fodder(ai, sa);
            if (given == null || sa.getMaxTargets() != 1 || best.getCMC() < Math.max(4, given.getCMC() + 3) || ComputerUtil.isETBprevented(best)
                    || best.getType().isLegendary() && ai.isCardInPlay(best.getName())) {
                return false;
            }
            sa.resetTargets();
            sa.getTargets().add(best);
            return true;
        }
        return own.size() > 1 && sa.getMaxTargets() > 1 || best.getCMC() >= sa.getHostCard().getCMC();
    }

    /** A big creature it can't cast yet, and somebody it can hit with it. */
    private static boolean attackNow(final Player ai, final SpellAbility sa) {
        if (!ownMain(ai) || !ai.getGame().getPhaseHandler().is(PhaseType.MAIN1)) {
            return false;
        }
        final CardCollection hand = CardLists.getValidCards(ai.getCardsIn(ZoneType.Hand), sa.getParam("ChangeType"), ai, sa.getHostCard(), sa);
        hand.remove(sa.getHostCard());
        final Card best = hand.isEmpty() ? null : ComputerUtilCard.getBestAI(hand);
        if (best == null || best.getNetPower() < 5 || ComputerUtil.isETBprevented(best) || best.hasKeyword(Keyword.DEFENDER)
                || best.getFirstSpellAbility() != null && ComputerUtilMana.hasEnoughManaSourcesToCast(best.getFirstSpellAbility(), ai)) {
            return false;
        }
        final Card inPlay = CardCopyService.getLKICopy(best); // flying and the like only count for a card in play
        inPlay.setLastKnownZone(ai.getZone(ZoneType.Battlefield));
        for (final Player rival : ai.getOpponents()) {
            if (best.hasKeyword(Keyword.TRAMPLE) || rival.getCreaturesInPlay().stream().noneMatch(b -> !b.isTapped() && CombatUtil.canBlock(inPlay, b))) {
                return true;
            }
        }
        return false;
    }

    /** A creature that brings another one back and takes its mana value in life: the most expensive one must be affordable. */
    private static boolean bringBackNow(final Player ai, final SpellAbility sa) {
        final SpellAbility effect = sa.getHostCard().getTriggers().stream().filter(SmartPlan::returnsOnEntering).findFirst().orElseThrow().ensureAbility();
        final CardCollection own = CardLists.getValidCards(ai.getCardsIn(ZoneType.Graveyard), effect.getTargetRestrictions().getValidTgts(), ai, sa.getHostCard(), effect);
        int most = 0;
        for (final Card c : own) {
            most = Math.max(most, c.getCMC());
        }
        final int life = effect.getSubAbility() == null ? 0 : most;
        return most >= 3 && ai.getLife() - life >= KEEP_LIFE && !(life > 0 && ComputerUtil.aiLifeInDanger(ai, false, life));
    }

    // ------------------------------------------------------------------ mana

    /** The spell this mana leads to: one it can't pay for without, can pay for with it, and wants to cast now. The biggest. */
    private static Card target(final Player ai, final SpellAbility ritual) {
        final PhaseHandler ph = ai.getGame().getPhaseHandler();
        final Card given = sacrifices(ritual) ? fodder(ai, ritual) : null;
        if (sacrifices(ritual) && given == null) {
            return null;
        }
        final String[] mana = mana(ritual);
        final int least = given == null || given.isToken() || given.getCMC() == 0 ? 3 : 4 + given.getCMC();
        final CardCollection cards = new CardCollection(ai.getCardsIn(ZoneType.Hand));
        cards.addAll(CardLists.filter(ai.getCardsIn(ZoneType.Command), Card::isCommander));
        cards.remove(ritual.getHostCard());
        Card best = null;
        for (final SpellAbility spell : ComputerUtilAbility.getSpellAbilities(cards, ai)) {
            final Card c = spell.getHostCard();
            if (!spell.isSpell() || c.isLand() || c.isInstant() || c.getCMC() < least || best != null && best.getCMC() >= c.getCMC()
                    || spell.costHasManaX() || spell.getApi() == ApiType.Mana || ComputerUtilCard.isCardRemAIDeck(c) && !c.isCommander()
                    || c.isPermanent() && !c.hasKeyword(Keyword.HASTE) && !ph.is(PhaseType.MAIN2)) {
                continue;
            }
            spell.setActivatingPlayer(ai);
            if (paysOnlyWith(ai, ritual, mana, spell) && wants(ai, spell)) {
                best = c;
            }
        }
        return best;
    }

    private static boolean paysOnlyWith(final Player ai, final SpellAbility ritual, final String[] mana, final SpellAbility spell) {
        final ManaCostBeingPaid cost = ComputerUtilMana.calculateManaCost(spell.getPayCosts(), spell, ai, true, 0, false);
        if (ComputerUtilMana.canPayManaCost(cost, spell, ai, false)) {
            return false;
        }
        for (final String one : mana) {
            cost.ai_payMana(one, ai.getManaPool());
        }
        cost.addManaCost(ritual.getPayCosts().getTotalMana()); // both are paid from the same lands
        return ComputerUtilMana.canPayManaCost(cost, spell, ai, false);
    }

    private static boolean wants(final Player ai, final SpellAbility spell) {
        final SpellAbility free = spell.copyWithNoManaCost(ai);
        return free != null && ai.getController() instanceof PlayerControllerAi pc && pc.getAi().canPlaySa(free) == AiPlayDecision.WillPlay;
    }

    // ------------------------------------------------------------------ what is given up

    private static boolean sacrifices(final SpellAbility sa) {
        return sa.getPayCosts().hasSpecificCostType(CostSacrifice.class);
    }

    /** What the AI would give up for the cost, or null when that is something it needs. */
    private static Card fodder(final Player ai, final SpellAbility sa) {
        final CostSacrifice cost = sa.getPayCosts().getCostPartByType(CostSacrifice.class);
        final CardCollection list = ComputerUtil.chooseSacrificeType(ai, cost.getType(), sa, null, false, 1, null); // as the payment itself chooses
        final Card c = list == null || list.isEmpty() ? null : list.getFirst();
        if (c == null || c.isCreature() && ComputerUtilCard.evaluateCreature(c) > FODDER || c.isEquipped() || c.isEnchanted()) {
            return null;
        }
        return c.isToken() || c.getCMC() <= 2 && !(c.isCommander() && c.getCMC() > 0) && !useful(c) ? c : null;
    }

    /** It makes mana or does something else for the AI while it is in play. */
    private static boolean useful(final Card c) {
        final boolean body = c.isCreature(); // its keywords (menace, flying) are only what it fights with
        if (!c.getManaAbilities().isEmpty() || c.getSpellAbilities().stream().anyMatch(a -> a.isActivatedAbility() && !(body && a.getKeyword() != null))) {
            return true;
        }
        for (final StaticAbility s : c.getStaticAbilities()) {
            if (!(body && s.getKeyword() != null)) {
                return true;
            }
        }
        for (final Trigger t : c.getTriggers()) {
            if (!(body && t.getKeyword() != null) && !(t.getMode() == TriggerType.ChangesZone && "Card.Self".equals(t.getParam("ValidCard")))) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ what to search for

    /**
     * The half of "a big creature in the graveyard and a spell that brings it back" that is missing; null when that isn't the
     * question. Only for the cards this class frees: the deck's plan and the usual choice come after it.
     */
    public static Card needed(final Player ai, final SpellAbility sa, final CardCollectionView pool) {
        if (kind(ai, sa) != Kind.SEARCH) {
            return null;
        }
        final CardCollectionView hand = ai.getCardsIn(ZoneType.Hand);
        final boolean waits = ai.getCardsIn(ZoneType.Graveyard).anyMatch(SmartPlan::big);
        final boolean spell = hand.anyMatch(SmartPlan::bringsBack);
        if (waits == spell) {
            return null; // both are there, or neither
        }
        final int mana = sources(ai) + 1;
        Card best = null;
        for (final Card c : pool) {
            if (c.getCMC() <= mana && (waits ? bringsBack(c) : buries(c)) && (best == null || c.getCMC() < best.getCMC())) {
                best = c;
            }
        }
        return best;
    }

    private static boolean big(final Card c) {
        return c.isCreature() && (c.getCMC() >= 6 || c.getNetPower() >= 6);
    }

    private static boolean bringsBack(final Card c) {
        if (AiCardLists.has(AiCardLists.Role.REANIMATION_SPELL, c.getName())) {
            return true; // Forge's own list knows the Auras too
        }
        return (c.isInstant() || c.isSorcery()) && moves(c, "Graveyard", "Battlefield");
    }

    /** Puts a card of its choice from the library into the graveyard. */
    private static boolean buries(final Card c) {
        return (c.isInstant() || c.isSorcery()) && moves(c, "Library", "Graveyard");
    }

    private static boolean moves(final Card c, final String from, final String to) {
        for (final SpellAbility sa : c.getSpellAbilities()) {
            if (sa.isSpell() && sa.getApi() == ApiType.ChangeZone && from.equals(sa.getParam("Origin")) && to.equals(sa.getParam("Destination"))
                    && (sa.usesTargeting() || sa.hasParam("ChangeType"))) {
                return true;
            }
        }
        return false;
    }

    private static int sources(final Player ai) {
        return (int) ai.getCardsIn(ZoneType.Battlefield).stream().filter(c -> !c.getManaAbilities().isEmpty()).count();
    }

    /** Nothing in its hand it could cast next turn. */
    private static boolean nothingToPlay(final Player ai, final Card except) {
        final int mana = sources(ai) + 1;
        return ai.getCardsIn(ZoneType.Hand).stream().noneMatch(c -> c != except && !c.isLand() && c.getCMC() <= mana);
    }

    private static boolean skipsDraw(final Player ai) {
        for (final Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            for (final ReplacementEffect r : c.getReplacementEffects()) {
                if (r.getMode() == ReplacementType.BeginPhase && "Draw".equals(r.getParam("Phase")) && r.hasParam("Skip")) {
                    return true;
                }
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ what was played

    /** The turn of its last mana spell and the card it was for; the turn of its last search that put a card on top. */
    private static int[] memory(final Player ai) {
        return ai.getController() instanceof PlayerControllerAi pc ? pc.getAi().plan : new int[3];
    }

    /** Called when the AI really puts a spell on the stack. */
    static void played(final Player ai, final SpellAbility sa) {
        final Kind kind = kind(ai, sa);
        if (kind == Kind.SEARCH && "Library".equals(sa.getParam("Destination"))) {
            memory(ai)[2] = ai.getGame().getPhaseHandler().getTurn();
        }
    }

    /** The order of plays: the mana first, then the spell it is for. The mark's own handicap doesn't count for a freed card. */
    static int priority(final Player ai, final SpellAbility sa) {
        final Kind kind = kind(ai, sa);
        if (kind == null && sa.isSpell() && sa.getHostCard() != null && memory(ai)[1] == sa.getHostCard().getId()
                && memory(ai)[0] == ai.getGame().getPhaseHandler().getTurn() && ai.getManaPool().totalMana() > 0 && SmartAi.on(ai, SmartAi.PLAN)) {
            return 15; // the mana was made for this one
        }
        return kind == null ? 0 : kind == Kind.MANA && !"ManaRitual".equals(sa.getParam("AILogic")) ? 19 : 10;
    }
}
