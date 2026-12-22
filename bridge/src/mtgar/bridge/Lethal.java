// mtg-ar bridge. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import forge.game.CardTraitBase;
import forge.game.Game;
import forge.game.GameType;
import forge.game.ability.AbilityKey;
import forge.game.ability.AbilityUtils;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CounterEnumType;
import forge.game.combat.Combat;
import forge.game.keyword.Keyword;
import forge.game.player.GameLossReason;
import forge.game.player.Player;
import forge.game.replacement.ReplacementEffect;
import forge.game.replacement.ReplacementLayer;
import forge.game.replacement.ReplacementType;
import forge.game.spellability.SpellAbility;
import forge.game.staticability.StaticAbility;
import forge.game.staticability.StaticAbilityAssignCombatDamageAsUnblocked;
import forge.game.staticability.StaticAbilityMode;
import forge.game.trigger.Trigger;
import forge.game.zone.ZoneType;

/**
 * 0.3.3 (ST-6b, D211 and the coordinator's two notes on "lethal"): what the combat as it stands does to you, by the same count
 * as the block screen (decide.js renderBlock): unblocked creatures and a trampler's excess over its blockers, a double
 * striker's two hits, infect and toxic as poison, commander damage. In Team battle the damage to a teammate who shares your
 * life total counts too. "Lethal" is only said when it is sure: Worship and its like (a LifeReduced effect that keeps you at 1),
 * Platinum Emperion, Platinum Angel and Melira are read from the engine's own effects, and anything unclear is not lethal.
 * The life your lifelink blockers would gain is added to yours. With a first striker in the combat, the regular damage only
 * counts when the first-strike damage can't change it (steady); the first-strike damage itself always does. What a blocked
 * creature can still do to you is the most its controller can choose (through): that is theirs to decide.
 */
record Lethal(int damage, int trample, boolean blocked, int poison, int commander, String commanderName, Why why) {

    enum Why { LIFE, POISON, COMMANDER }

    /** firstDone: the first-strike damage has been dealt; only the regular damage is left. */
    static Lethal of(Game game, Combat combat, Player me, boolean firstDone) {
        CombatDamage forecast = new CombatDamage(game);
        int damage = 0, trample = 0, life = 0, poison = 0, surePoison = 0, commander = 0;
        String commanderName = null;
        boolean anyBlocked = false, commanderKills = game.getRules().hasAppliedVariant(GameType.Commander);
        Map<Card, int[]> through = through(game, combat, forecast, firstDone);
        for (Player d : me.getSharedTeam()) {
            Map<Card, Integer> byCommander = new HashMap<>();
            for (Card a : combat.getAttackersOf(d)) {
                boolean blocked = combat.isBlocked(a);
                int toxic = a.getKeywordMagnitude(Keyword.TOXIC);
                boolean infect = a.isInfectDamage(d);
                int sureCommander = 0;
                for (int n : through.get(a)) {   // with the first-strike damage, with the regular damage
                    if (n <= 0) continue;
                    CombatDamage.Hit h = forecast.hit(a, d, n);
                    if (infect) { poison = forge.util.BigNum.add(poison, h.shown()); surePoison = forge.util.BigNum.add(surePoison, h.sure()); }
                    else { damage = forge.util.BigNum.add(damage, h.shown()); if (blocked && a.hasKeyword(Keyword.TRAMPLE)) trample = forge.util.BigNum.add(trample, h.shown()); life = forge.util.BigNum.add(life, h.sure()); }
                    anyBlocked |= blocked;
                    if (h.shown() > 0) poison = forge.util.BigNum.add(poison, toxic);
                    if (h.sure() > 0) surePoison = forge.util.BigNum.add(surePoison, toxic);
                    sureCommander = forge.util.BigNum.add(sureCommander, h.sure());
                }
                if (a.isCommander() && commanderKills && sureCommander > 0) byCommander.merge(a, sureCommander, Integer::sum);
            }
            if (commanderKills && !cantLose(d, GameLossReason.CommanderDamage)) for (Map.Entry<Card, Integer> e : byCommander.entrySet()) {
                int before = 0;   // by id: Forge may keep an older copy of the commander in its list
                for (Map.Entry<Card, Integer> had : d.getCommanderDamage()) if (had.getKey().getId() == e.getKey().getId()) before = Math.max(before, had.getValue());
                if (before + e.getValue() >= 21) { commander = before + e.getValue(); commanderName = e.getKey().getName(); }
            }
        }
        int gain = lifelink(game, combat, me), kills = gain < 0 ? 0 : lifeKills(me, gain);
        Why why = !firstDone && lingers(game) ? null : kills > 0 && life >= kills ? Why.LIFE
                : surePoison > 0 && poisonCounts(me) && me.getPoisonCounters() + surePoison >= game.getRules().getPoisonCountersToLose() ? Why.POISON
                : commanderName != null ? Why.COMMANDER : null;
        return new Lethal(damage, trample, anyBlocked, poison, commander, commanderName, why);
    }

    /** ": 6 damage at you is lethal" for the stop after blocks, or "" when nothing is sure to kill you. */
    String text(Player me) {
        if (why == null) return "";
        String at = me.getSharedTeam().size() > 1 ? " at your team" : " at you";
        return switch (why) {
            case LIFE -> ": " + damage + (blocked ? "" : " unblocked") + " damage" + at + " is lethal" + (trample > 0 ? " (" + trample + " trample)" : "");
            case POISON -> ": " + poison + " poison" + at + " is lethal (" + me.getPoisonCounters() + " + " + poison + " of " + me.getGame().getRules().getPoisonCountersToLose() + ")";
            case COMMANDER -> ": damage from " + commanderName + " is lethal (" + commander + " commander damage)";
        };
    }

    /**
     * The damage each attacker can deal past its blockers, [with the first strikers, with the rest]; 0 for a hit that isn't sure
     * to come as the board is now. 0.3.3 (coordinator: Palace Guard, 1/4, blocks two 5/5 tramplers: 6 come through, not 2): a
     * blocker takes its lethal damage once, from all it blocks together, over both hits. Attackers without trample give it theirs
     * first, then deathtouch, and a commander or infect last (an attacker's choice, so all of it can be done).
     */
    private static Map<Card, int[]> through(Game game, Combat combat, CombatDamage forecast, boolean firstDone) {
        Map<Card, int[]> out = new HashMap<>();
        Map<Card, Integer> need = new HashMap<>();   // blocker -> the damage it must still be given
        boolean steady = firstDone || steady(game, combat), anyAsUnblocked = anyAsUnblocked(game);
        List<Card> order = new java.util.ArrayList<>();
        for (Card a : combat.getAttackers()) {
            out.put(a, new int[2]);
            order.add(a);
            if (a.hasKeyword(Keyword.TRAMPLE)) for (Card b : combat.getBlockers(a)) need.put(b, Math.max(0, b.getLethalDamage()));
        }
        order.sort(java.util.Comparator.comparingInt(a -> !a.hasKeyword(Keyword.TRAMPLE) ? 0 : a.isCommander() || a.hasKeyword(Keyword.INFECT) ? 3 : a.hasKeyword(Keyword.DEATHTOUCH) ? 1 : 2));
        for (int step = firstDone ? 1 : 0; step < 2; step++) {
            Map<Card, Integer> after = new HashMap<>(need);   // what the damage of this step surely leaves for the next one
            for (Card a : order) {
                boolean first = a.hasFirstStrike() || a.hasDoubleStrike(), blocked = combat.isBlocked(a), trample = a.hasKeyword(Keyword.TRAMPLE);
                forge.game.combat.AttackingBand band = combat.getBandOfAttacker(a);
                if (band == null || band.isBlocked() == null) continue;   // somebody may still block it (you, or a teammate after you)
                if (step == 0 ? !first : first && !a.hasDoubleStrike()) continue;
                List<Card> blockers = combat.getBlockers(a);
                if (step == 1 && !firstDone && (!steady || blocked && diesFirst(game, a, blockers))) continue;   // it may be dead by then, or smaller
                int left = Math.max(0, a.getNetCombatDamage());
                boolean defenderAssigns = defenderAssigns(combat, a, blockers);
                if (!blocked || asUnblocked(a, defenderAssigns, anyAsUnblocked)) { out.get(a)[step] = left; continue; }
                if (defenderAssigns) continue;   // you put all of it on the blockers
                boolean deadly = a.hasKeyword(Keyword.DEATHTOUCH);
                for (Card b : blockers) {
                    int lethal = need.getOrDefault(b, 0), n = Math.min(left, deadly ? Math.min(1, lethal) : lethal);
                    if (n <= 0) continue;
                    left -= n;
                    need.put(b, deadly ? 0 : lethal - n);
                    int sure = forecast.hit(a, b, n).sure();
                    after.merge(b, deadly && sure > 0 && !b.hasKeyword(Keyword.INDESTRUCTIBLE) ? Integer.MAX_VALUE : sure, (x, y) -> Math.max(0, x - y));
                }
                if (trample) out.get(a)[step] = left;
            }
            need = after;
        }
        return out;
    }

    /** The defending player divides this attacker's damage: a blocker with banding, Defensive Formation (Combat.assignAttackersDamage). */
    private static boolean defenderAssigns(Combat combat, Card a, List<Card> blockers) {
        return combat.getDefenderByAttacker(a) instanceof Player p && p.hasKeyword("You assign combat damage of each creature attacking you.")
                || !blockers.isEmpty() && forge.game.combat.AttackingBand.isValidBand(new forge.game.card.CardCollection(blockers), true);
    }

    /** Is "assigns its combat damage as though it weren't blocked" in force at all? (asked once, not for each attacker) */
    static boolean anyAsUnblocked(Game game) {
        for (Card c : game.getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES))
            for (StaticAbility st : c.getStaticAbilities()) if (st.checkConditions(StaticAbilityMode.AssignCombatDamageAsUnblocked)) return true;
        return false;
    }

    /**
     * 0.3.3 (coordinator: Thorn Elemental): can all of this attacker's damage go to the player although it is blocked? "You may"
     * is up to whoever divides the damage. Butcher Orgg, who divides it as it likes, too.
     */
    static boolean asUnblocked(Card a, boolean defenderAssigns, boolean any) {
        return any && StaticAbilityAssignCombatDamageAsUnblocked.assignCombatDamageAsUnblocked(a, false)
                || !defenderAssigns && (any && StaticAbilityAssignCombatDamageAsUnblocked.assignCombatDamageAsUnblocked(a, true)
                || a.hasKeyword("You may assign CARDNAME's combat damage divided as you choose among defending player and/or any number of creatures they control."));
    }

    /**
     * This player (or one who shares the fate) can't lose this way, or 0.3.3 (hunt BL11: Exquisite Archangel, Lich's Mirror, The
     * Golden Throne, Stunning Reversal): something else happens instead of losing.
     */
    static boolean cantLose(Player p, GameLossReason why) {
        try {
            for (Player t : p.getSharedTeam()) if (t.cantLoseCheck(why)) return true;
            boolean[] instead = { false };
            p.getGame().forEachCardInGame(c -> {
                for (ReplacementEffect re : c.getReplacementEffects())
                    if (re.getMode() == ReplacementType.GameLoss && re.zonesCheck(p.getGame().getZoneOf(c)) && re.requirementsCheck(p.getGame()) && re.matchesValidParam("ValidLoseReason", why)
                            && (why == GameLossReason.LifeReachedZero || !onlyLife(re, why)))
                        for (Player t : p.getSharedTeam()) if (re.matchesValidParam("ValidPlayer", t)) instead[0] = true;
                return true;
            });
            return instead[0];
        } catch (RuntimeException e) {
            return true;   // can't tell: not lethal
        }
    }

    /**
     * 0.3.3 (reading: The Golden Throne, Exquisite Archangel, Lich's Mirror, Stunning Reversal): saves you once by setting your
     * life total: 21 commander damage or the poison is still there at the next check, and you lose.
     */
    private static boolean onlyLife(ReplacementEffect re, GameLossReason why) {
        if (re.getLayer() == ReplacementLayer.CantHappen) return false;
        boolean life = false;
        for (SpellAbility s = re.ensureAbility(); s != null; s = s.getSubAbility()) {
            if (s.getApi() == ApiType.RemoveCounter && why == GameLossReason.Poisoned) return false;   // Puresteel Angel's emblem
            life |= s.getApi() == ApiType.SetLife;
        }
        return life;
    }

    /** At 0 life something else happens instead of losing, but nothing says that this player can't lose: it helps once. */
    static boolean savedOnce(Player p) {
        try {
            if (!cantLose(p, GameLossReason.LifeReachedZero)) return false;
            for (Player t : p.getSharedTeam()) if (t.cantLoseCheck(GameLossReason.LifeReachedZero)) return false;
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Poison counters can be put on this player, and nothing changes how many (Melira, Vorinclex: not sure). */
    static boolean poisonCounts(Player me) {
        try {
            if (cantLose(me, GameLossReason.Poisoned)) return false;
            if (!me.canReceiveCounters(CounterEnumType.POISON, AbilityKey.mapFromAffected(me))) return false;
            boolean[] changed = { false };
            me.getGame().forEachCardInGame(c -> {
                for (ReplacementEffect re : c.getReplacementEffects())
                    if (re.getMode() == ReplacementType.AddCounter && re.zonesCheck(me.getGame().getZoneOf(c)) && re.requirementsCheck(me.getGame())
                            && re.matchesValidParam("ValidCard", me) && re.matchesValidParam("ValidPlayer", me) && re.matchesValidParam("ValidObject", me)) changed[0] = true;
                return true;
            });
            return !changed[0];
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * 0.3.3 (channel review: Goblin King blocked by White Knight, three more Goblins, "6 damage is lethal", and 3 came; then
     * Gavony Ironwright, Malignus, Tarmogoyf, Sower of Temptation): is the regular damage sure to be what the board says now?
     * No combat is played out. With a first or double striker in it the answer is no as soon as anything on the table isn't known
     * to stay as it is: every trigger, static and replacement effect must be of a kind that can't change sizes, life or control
     * between the two hits (harmless, fixed). A missing "lethal" harms nobody, a false one does.
     */
    private static boolean steady(Game game, Combat combat) {   // the blocks are made; steadyAtBlocks: before that
        java.util.Set<Card> strikers = new java.util.LinkedHashSet<>(), fall = new java.util.LinkedHashSet<>(), fight = new java.util.HashSet<>(combat.getAttackers());
        for (Card a : combat.getAttackers()) {
            if (strikesFirst(a)) strikers.add(a);
            for (Card b : combat.getBlockers(a)) { fight.add(b); if (strikesFirst(b)) strikers.add(b); }
        }
        if (strikers.isEmpty()) return true;
        for (Card a : combat.getAttackers()) {
            if (a.getController() != a.getOwner()) return false;   // it may go home (Sower of Temptation dies first)
            if (diesFirst(game, a, combat.getBlockers(a))) fall.add(a);
            for (Card b : combat.getBlockers(a)) if (diesFirst(game, b, combat.getAttackersBlockedBy(b))) fall.add(b);
            if (strikesFirst(a) && combat.getDefenderByAttacker(a) instanceof Card walker) fall.add(walker);
        }
        return !takesAlong(game, combat) && steady(game, strikers, fight, fall);
    }

    /**
     * 0.3.3 (hunt N8, P1 to P7): the same question while the blocks are still to be chosen, so for every block that could be made:
     * every creature that could strike first, and all that could die to them. false when it can't be told.
     */
    static boolean steadyAtBlocks(Game game, Combat combat) {
        try {
            java.util.Set<Card> fight = new java.util.LinkedHashSet<>(combat.getAttackers()), fall = new java.util.LinkedHashSet<>();
            List<Card> attacking = new java.util.ArrayList<>(), blocking = new java.util.ArrayList<>(), blockers = new java.util.ArrayList<>();
            for (Card c : game.getCardsIn(ZoneType.Battlefield))
                if (c.isCreature() && !fight.contains(c) && c.getController() != combat.getAttackingPlayer() && (c.isUntapped() || combat.isBlocking(c))) blockers.add(c);
            for (Card a : fight) if (strikesFirst(a)) attacking.add(a);
            for (Card b : blockers) if (strikesFirst(b)) blocking.add(b);
            if (attacking.isEmpty() && blocking.isEmpty()) return true;
            boolean changed = inForce(game, ReplacementType.DamageDone);
            for (Card a : combat.getAttackers()) {
                if (a.getController() != a.getOwner()) return false;
                if (diesFirst(a, blocking, changed)) fall.add(a);
                if (strikesFirst(a) && combat.getDefenderByAttacker(a) instanceof Card walker) fall.add(walker);
            }
            for (Card b : blockers) if (diesFirst(b, attacking, changed)) fall.add(b);
            fight.addAll(blockers);
            java.util.Set<Card> strikers = new java.util.LinkedHashSet<>(attacking);
            strikers.addAll(blocking);
            return !takesAlong(game, combat) && steady(game, strikers, fight, fall);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Is this player, or one who shares the life total, attacked? */
    static boolean attacked(Combat combat, Player me) {
        for (Player d : me.getSharedTeam()) if (!combat.getAttackersOf(d).isEmpty()) return true;
        return false;
    }

    /** 0.3.3: a first striker may knock out one player while another is attacked too: what that player has goes with them (Crusade, Bad Moon). */
    private static boolean takesAlong(Game game, Combat combat) {
        for (Card a : combat.getAttackers()) {
            if (!strikesFirst(a) || !(combat.getDefenderByAttacker(a) instanceof Player p)) continue;
            if (combat.getAttackers().stream().allMatch(x -> combat.getDefenderPlayerByAttacker(x) == p)) continue;
            for (Card c : game.getCardsIn(ZoneType.Battlefield))
                if ((c.getOwner() == p || c.getController() == p)
                        && (!onlyItself(c) || c.getAttachedTo() != null && c.getAttachedTo().getController() != p)) return true;
        }
        return false;
    }

    /**
     * 0.3.3 (hunt N9: Battle Cry, "whenever a creature blocks this turn, it gets +0/+1"): a spell left something behind that happens
     * when creatures block. What happens at the attack is over and in the numbers (Jace, Architect of Thought). Forge keeps it as a card without a face in the command zone. Not the rules' own helpers (no
     * source, or a DetachedCardEffect) and not emblems, whose text the page reads. true when it can't be told.
     */
    static boolean lingers(Game game) {
        try {
            for (Card c : game.getCardsIn(ZoneType.Command))
                if (c.isImmutable() && !c.isEmblem() && !(c instanceof forge.game.ability.effects.DetachedCardEffect) && c.getEffectSource() != null
                        && c.getTriggers().anyMatch(t -> t.getMode().name().matches("Attacker(Blocked|Unblocked).*|Block.*"))) return true;
            return false;
        } catch (RuntimeException e) {
            return true;
        }
    }

    static final String DELAYED = "delayedTriggers";   // TriggerHandler's private list

    /** strikers: who strikes first; fight: every creature in it; fall: what may be gone after the first strike. */
    private static boolean steady(Game game, java.util.Set<Card> strikers, java.util.Set<Card> fight, java.util.Set<Card> fall) {
        for (Card c : fall) {
            if (!onlyItself(c)) return false;
            for (Card on : c.getAttachedCards()) if (!onlyItself(on)) return false;
        }
        for (Card c : game.getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES)) {
            for (Trigger t : c.getTriggers()) if (t.zonesCheck(game.getZoneOf(c)) && !harmless(t, strikers, fall)) return false;
            for (StaticAbility st : c.getStaticAbilities()) if (st.zonesCheck() && !(st.isCharacteristicDefining() && !fight.contains(c)) && !harmless(st)) return false;
            for (ReplacementEffect re : c.getReplacementEffects()) if (re.zonesCheck(game.getZoneOf(c)) && !harmless(re, fall)) return false;
        }
        // "when that creature dies this turn" (Searing Blood): on no card, only in the engine's own list. LethalDoubtTests asks that it is found
        if (HeadlessGui.field(game.getTriggerHandler(), DELAYED) instanceof List<?> later)
            for (Object o : later) if (o instanceof Trigger t && !harmless(t, strikers, fall)) return false;
        return true;
    }

    private static boolean strikesFirst(Card c) { return (c.hasFirstStrike() || c.hasDoubleStrike()) && c.getNetCombatDamage() > 0; }

    private static final java.util.regex.Pattern ITSELF = java.util.regex.Pattern.compile("(Card|Creature|Permanent)\\.(Self|EnchantedBy|EquippedBy|AttachedBy)[^,]*");

    /** Every static and replacement effect of this card is a keyword's or about the card itself: nothing else changes when it is gone. */
    private static boolean onlyItself(Card c) {
        if (!c.getLeavesPlayCommands().isEmpty()) return false;   // "for as long as this remains on the battlefield"
        for (StaticAbility st : c.getStaticAbilities())
            if (st.getKeyword() == null && !about(st, "Affected") && !st.getParamOrDefault("AffectedDefined", "").matches("Self|Equipped|Enchanted") && !about(st, "ValidCard") && !about(st, "ValidAttacker") && !about(st, "ValidBlocker")) return false;
        for (ReplacementEffect re : c.getReplacementEffects())
            if (re.getKeyword() == null && !about(re, "ValidCard") && !about(re, "ValidTarget")) return false;
        return true;
    }

    private static boolean about(CardTraitBase t, String param) { return ITSELF.matcher(t.getParamOrDefault(param, "")).matches(); }

    /** What can't happen between the first-strike and the regular damage unless another trigger does it, or changes nothing then. */
    private static final java.util.regex.Pattern QUIET_TRIGGER = java.util.regex.Pattern.compile("Phase|TurnBegin|Attack.*|Block.*|Spell.*|AbilityCast|LandPlayed|Drawn|Taps.*|Untaps|BecomesTarget.*|CommitCrime|Cycled|Scry|Surveil"
            + "|Transformed|TurnFaceUp|TokenCreated.*|Crewed|Saddled|Exerted|Countered|ManaAdded|ManaExpend|SearchedLibrary|Shuffled|Discarded.*|Milled.*|Sacrificed.*|Foretell|Proliferate");
    private static final java.util.regex.Pattern QUIET_STATIC = java.util.regex.Pattern.compile("(Raise|Reduce|Set|Optional|OptionalAttack|Alternative)Cost|Cant(Attack|Block|Be|Play|Target|Attach|Crew|Draw|Discard|Sacrifice|Transform).*|Can(Attack|Block).*|Must.*|PlayerMust.*|MinMaxBlocker"
            + "|Attack.*|Block.*|Ignore.*|Activat.*|CastWithFlash|NumLoyaltyAct|UnspentMana|Mana.*|Untap.*|Panharmonicon|Foretell.*|PlotZone|Surveil.*|TapPowerValue|NoCleanupDamage");
    private static final java.util.regex.Pattern QUIET_REPLACEMENT = java.util.regex.Pattern.compile("Tap|Untap|Draw.*|ProduceMana|LoseMana|Mill|Scry|BeginPhase|BeginTurn|TurnFaceUp|Counter|CopySpell|CreateToken|RollDice|DeclareBlocker|Transform");

    private static boolean harmless(Trigger t, java.util.Set<Card> strikers, java.util.Set<Card> fall) {
        String mode = t.getMode().name();
        if (QUIET_TRIGGER.matcher(mode).matches()) return true;
        if (mode.startsWith("DamageDone") || mode.startsWith("DamageDealt")) return strikers.stream().noneMatch(c -> t.matchesValidParam("ValidSource", c));
        if (mode.startsWith("LifeGained")) return strikers.stream().noneMatch(c -> c.hasKeyword(Keyword.LIFELINK));
        if (mode.startsWith("ChangesZone")) return "Battlefield".equals(t.getParam("Destination")) || !t.getParamOrDefault("Origin", "Any").matches(".*(Battlefield|Any).*")
                || fall.stream().noneMatch(c -> t.matchesValidParam("ValidCard", c) && t.matchesValidParam("ValidCards", c));
        // exiled instead of dying (Rest in Peace, Soulherder); not "you may play the exiled card", which only forgets its card here
        if (mode.equals("Exiled")) return fall.stream().noneMatch(c -> t.matchesValidParam("ValidCard", c));
        return false;
    }

    private static boolean harmless(ReplacementEffect re, java.util.Set<Card> fall) {
        if (re.getKeyword() != null || QUIET_REPLACEMENT.matcher(re.getMode().name()).matches()) return true;
        return re.getMode() == ReplacementType.Moved && (fall.isEmpty() || "Battlefield".equals(re.getParam("Destination")) || re.hasParam("CommanderMoveReplacement"));
    }

    private static final java.util.Set<String> SIZE = java.util.Set.of("AddPower", "AddToughness", "SetPower", "SetToughness");
    private static final java.util.Set<String> FIXED = java.util.Set.of("Mode", "Affected", "AffectedDefined", "ValidCard", "ValidSource", "ValidTarget", "ValidPlayer", "AddKeyword", "AddType", "AddAbility", "AddColor", "SetColor",
            "AddSVar", "Optional", "Secondary", "EffectZone", "AffectedZone", "Description");

    /** This static effect can't change a creature in the fight: it is about something else, or fixed (Blade Historian, Glorious Anthem). */
    private static boolean harmless(StaticAbility st) {
        if (st.getMode().stream().allMatch(m -> QUIET_STATIC.matcher(m.name()).matches())) return true;
        if (st.getKeyword() != null && java.util.Collections.disjoint(st.getMapParams().keySet(), SIZE) && !st.hasParam("AddKeyword")) return true;
        if (st.hasParam("AffectedZone") && !st.getParam("AffectedZone").contains("Battlefield")) return true;   // cards in a hand or library
        if ("You".equals(st.getParam("Affected")) && !st.hasParam("AddKeyword")) return true;                   // hand size, land drops
        for (Map.Entry<String, String> p : st.getMapParams().entrySet()) {
            if (SIZE.contains(p.getKey()) ? !p.getValue().matches("[+-]?\\d+") : !FIXED.contains(p.getKey())) return false;   // a count, a condition
            if ((p.getKey().equals("Affected") || p.getKey().startsWith("Valid")) && !fixedFilter(p.getValue())) return false;
            if (p.getKey().equals("AffectedDefined") && !p.getValue().matches("Self|Equipped|Enchanted")) return false;
        }
        return true;
    }

    /** "Goblin.Other+YouCtrl": only things that stay as they are during the combat, no power, counters or damage. */
    private static boolean fixedFilter(String valid) {
        for (String one : valid.split(",")) {
            String[] w = one.trim().split("[.+]");
            for (int i = 1; i < w.length; i++)
                if (!w[i].matches("Other|Self|YouCtrl|OppCtrl|attacking|blocking|equipped|enchanted|(Equipped|Enchanted|Attached)By|White|Blue|Black|Red|Green|Colorless|MultiColor|Legendary|Artifact|Enchantment|!?token|non(Creature|Land|Token)")
                        && !forge.card.CardType.isACreatureType(w[i])) return false;
        }
        return true;
    }

    /** Can the first strikers among these kill or shrink this creature before the regular damage? On doubt yes. */
    private static boolean diesFirst(Game game, Card a, List<Card> strikers) {
        return strikers.stream().anyMatch(Lethal::strikesFirst) && diesFirst(a, strikers, inForce(game, ReplacementType.DamageDone));
    }

    /** changed: an effect that changes damage is in force. */
    private static boolean diesFirst(Card a, List<Card> strikers, boolean changed) {
        int n = 0;
        for (Card b : strikers) {
            if (!strikesFirst(b)) continue;
            if (b.isWitherDamage() || b.hasKeyword(Keyword.INFECT)) return true;   // -1/-1 counters: Phyrexian Crusader into a trampler
            if (a.hasKeyword(Keyword.INDESTRUCTIBLE)) continue;
            if (b.hasKeyword(Keyword.DEATHTOUCH) || changed) return true;
            n = forge.util.BigNum.add(n, b.getNetCombatDamage());
        }
        return n > 0 && n >= a.getLethalDamage();
    }

    /** The life your lifelink creatures in this combat would gain you; -1 when it can't be told. */
    private static int lifelink(Game game, Combat combat, Player me) {
        java.util.Set<Card> counted = new java.util.HashSet<>();
        int n = 0;
        for (Card a : combat.getAttackers()) for (Card b : combat.getBlockers(a))
            if (b.hasKeyword(Keyword.LIFELINK) && b.getController().sharesTeamWith(me) && b.getController().canGainLife() && counted.add(b)) n = forge.util.BigNum.add(n, forge.util.BigNum.multiply(Math.max(0, b.getNetCombatDamage()), b.hasDoubleStrike() ? 2 : 1));
        if (n == 0) return 0;
        return inForce(game, ReplacementType.DamageDone) || inForce(game, ReplacementType.GainLife) ? -1 : n;
    }

    /** Is any replacement effect of this kind in force (a damage doubler, "gain twice that much")? */
    private static boolean inForce(Game game, ReplacementType type) {
        boolean[] any = { false };
        game.forEachCardInGame(c -> {
            for (ReplacementEffect re : c.getReplacementEffects())
                if (re.getMode() == type && re.getLayer() != ReplacementLayer.CantHappen && re.zonesCheck(game.getZoneOf(c)) && re.requirementsCheck(game)) any[0] = true;
            return true;
        });
        return any[0];
    }

    /** The least damage that takes this player (the shared team) to 0 life and out of the game; 0 when none does, or it can't be told. */
    static int lifeKills(Player me) { return lifeKills(me, 0); }

    /** The same after gaining `more` life. */
    private static int lifeKills(Player me, int more) {
        try {
            int life = me.getLife() + more;
            if (life <= 0 || !me.canLoseLife() || cantLose(me, GameLossReason.LifeReachedZero)) return 0;
            int hi = (int) Math.min(forge.util.BigNum.LIMIT, 4L * life + 100);
            if (loss(me, hi) < life) return 0;   // Worship: no amount does
            int lo = 1;
            while (lo < hi) { int mid = lo + (hi - lo) / 2; if (loss(me, mid) >= life) hi = mid; else lo = mid + 1; }
            return lo;
        } catch (RuntimeException e) {
            return 0;
        }
    }

    /** The life lost for n damage: the least the LifeReduced effects in force can make of it (of any player sharing the total). */
    private static int loss(Player me, int n) {
        int least = n;
        for (Player p : me.getSharedTeam()) {
            Map<AbilityKey, Object> params = AbilityKey.mapFromAffected(p);
            params.put(AbilityKey.IsDamage, true);
            params.put(AbilityKey.Amount, n);
            java.util.List<ReplacementEffect> all = new java.util.ArrayList<>();
            p.getGame().forEachCardInGame(c -> {
                for (ReplacementEffect re : c.getReplacementEffects())
                    if (re.getMode() == ReplacementType.LifeReduced && re.zonesCheck(p.getGame().getZoneOf(c)) && re.requirementsCheck(p.getGame())) all.add(re);
                return true;
            });
            if (all.size() > 6) return 0;   // too many orders to try: not sure
            int here = loss(all, params, n, 0);
            least = p == me ? here : Math.min(least, here);
        }
        return least;
    }

    private static int loss(List<ReplacementEffect> all, Map<AbilityKey, Object> params, int n, int used) {
        if (n <= 0) return 0;
        int least = Integer.MAX_VALUE;
        for (int i = 0; i < all.size(); i++) {
            if ((used & 1 << i) != 0) continue;
            ReplacementEffect re = all.get(i);
            params.put(AbilityKey.Amount, n);
            if (!re.canReplace(params)) continue;
            least = Math.min(least, loss(all, params, after(re, params, n), used | 1 << i));
        }
        return least == Integer.MAX_VALUE ? n : least;
    }

    /** What one effect makes of a loss of n life; 0 when it isn't understood (Enduring Angel). */
    private static int after(ReplacementEffect re, Map<AbilityKey, Object> params, int n) {
        SpellAbility sa = re.getOverridingAbility();
        if (re.getLayer() == ReplacementLayer.CantHappen || re.hasParam("Optional") || sa == null || sa.getApi() != ApiType.ReplaceEffect
                || sa.getSubAbility() != null || !"Amount".equals(sa.getParam("VarName"))) return 0;
        SpellAbility copy = sa.copy(sa.getHostCard(), true);   // as in CombatDamage: nothing on the real effect changes
        copy.setReplacingObjects(AbilityKey.newMap());
        re.setReplacingObjects(params, copy);
        return Math.max(0, AbilityUtils.calculateAmount(sa.getHostCard(), copy.getParam("VarValue"), copy));
    }
}
