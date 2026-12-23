// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import forge.game.Game;
import forge.game.GameLogEntry;
import forge.game.card.Card;
import forge.game.card.CardView;
import forge.game.combat.Combat;
import forge.game.player.Player;
import forge.game.player.PlayerView;
import forge.game.spellability.SpellAbilityStackInstance;
import forge.game.zone.ZoneType;

/**
 * What ONE player is allowed to see, as JSON. Hidden information stays hidden:
 *  - your own hand is listed; the opponent's hand is only a count
 *  - libraries are only a count, never their contents
 *  - face-down or otherwise hidden cards show as "(hidden)"
 * Visibility is decided by Forge (CardView.canBeShownTo), not by us.
 */
public final class ViewJson {
    private ViewJson() {}

    /** Why a player lost, in Forge's words: LifeReachedZero, CommanderDamage, Poisoned, Milled, Conceded... */
    static String lossReason(Player p) {
        return p.getOutcome() == null || p.getOutcome().lossState == null ? null : p.getOutcome().lossState.toString();
    }

    /** Counters on a player or card as {"NAME": count}. */
    static JsonObject counters(forge.game.GameEntity entity) {
        JsonObject o = new JsonObject();
        for (com.google.common.collect.Multiset.Entry<forge.game.card.CounterType> e : entity.getCounters().entrySet()) {
            o.addProperty(e.getElement().getName(), e.getCount());
        }
        return o;
    }

    /**
     * The game this thread last built a view of. The app server (AppServer) reads it right after the human seat
     * is sent a state, so it can end that game on /api/game/stop. Weak, so a finished game is not kept alive.
     */
    private static final ThreadLocal<java.lang.ref.WeakReference<Game>> LAST_VIEWED = new ThreadLocal<>();

    static Game lastViewedGame() {
        java.lang.ref.WeakReference<Game> r = LAST_VIEWED.get();
        return r == null ? null : r.get();
    }

    public static JsonObject view(Game game, Player viewer) {
        // 0.3.3 (GitHub issue 6): the search for "can't be blocked" texts is made once, not once per creature
        try (var once = forge.game.staticability.BlockTextSources.open(game)) { return buildView(game, viewer); }
    }

    private static JsonObject buildView(Game game, Player viewer) {
        LAST_VIEWED.set(new java.lang.ref.WeakReference<>(game));
        PlayerView pv = viewer.getView();
        JsonObject v = new JsonObject();
        v.addProperty("you", viewer.getName());
        if (game.getMaingame() != null) v.addProperty("subgame", game.getId());   // 0.3.3 (SG-1): only in a subgame: which one
        v.addProperty("turn", game.getPhaseHandler().getTurn());
        Object phase = game.getPhaseHandler().getPhase();   // null before the first turn
        v.addProperty("phase", phase == null ? null : phase.toString());
        Player active = game.getPhaseHandler().getPlayerTurn();
        v.addProperty("activePlayer", active == null ? null : active.getName());
        Player priority = game.getPhaseHandler().getPriorityPlayer();
        v.addProperty("priorityPlayer", priority == null ? null : priority.getName());

        JsonArray turnOrder = new JsonArray();   // players still in the game, in turn order
        for (Player p : game.getPlayers()) turnOrder.add(p.getName());
        v.add("turnOrder", turnOrder);
        PlayerStatus.addGame(v, game);   // Round 10: "dayNight", "monarch", "initiative" (public, game-wide)

        JsonArray players = new JsonArray();
        int seat = 0;
        for (Player p : game.getRegisteredPlayers()) {
            JsonObject pj = new JsonObject();
            pj.addProperty("name", p.getName());
            pj.addProperty("seat", ++seat);
            if (p.hasLost()) {   // knocked out of a multiplayer game (Forge's reason, e.g. "LifeReachedZero")
                pj.addProperty("eliminated", true);
                pj.addProperty("lostBecause", lossReason(p));
            }
            pj.addProperty("life", p.getLife());
            pj.addProperty("poison", p.getPoisonCounters());
            pj.addProperty("handSize", p.getCardsIn(ZoneType.Hand).size());
            pj.addProperty("librarySize", p.getCardsIn(ZoneType.Library).size());
            JsonObject pool = new JsonObject();   // floating mana, e.g. {"G":1} (everyone can see it)
            // R15 live-practice: Forge files colourless floating mana under ManaAtom.COLORLESS (32), not MagicColor.COLORLESS (0):
            // with WUBRGC a Sol Ring's {C}{C} (or a sandbox "Add C") never showed in the pool. Same list as Forge's PlayerView.
            for (byte color : forge.card.mana.ManaAtom.MANATYPES) {
                int n = p.getManaPool().getAmountOfColor(color);
                if (n > 0) pool.addProperty(color == forge.card.mana.ManaAtom.COLORLESS ? "C" : forge.card.MagicColor.toShortString(color), n);
            }
            pj.add("manaPool", pool);
            // R15 table-polish (boards-c C-8): during a Mindslaver turn the controlling player sees the controlled player's hand
            // (only while they control it; Forge's CardView.canBeShownTo already lets the mind-slave master see those cards)
            if (p == viewer || (p.isControlled() && p.getControllingPlayer() == viewer)) {
                pj.add("hand", cards(p.getCardsIn(ZoneType.Hand), pv));
                if (p != viewer) pj.addProperty("handControlled", true);
            } else if (pv != null) {
                // 0.3.3 (zones audit: Telepathy, "your opponents play with their hands revealed", showed only a count): an
                // opponent's hand is sent when Forge lets this viewer see every card in it (CardView.canBeShownTo, the same
                // check as every other card)
                // only when the whole hand is revealed to this viewer (Telepathy, "play with your hand revealed"): a single card
                // Forge lets you know (a tutored card that was revealed) does not open the hand view
                boolean all = !p.getCardsIn(ZoneType.Hand).isEmpty();
                for (Card hc : p.getCardsIn(ZoneType.Hand)) if (!CardView.get(hc).canBeShownTo(pv)) { all = false; break; }
                if (all) { pj.add("hand", cards(p.getCardsIn(ZoneType.Hand), pv)); pj.addProperty("handSeen", true); }
            }
            if (p == viewer) pj.add("mayPlay", mayPlay(game, viewer, pv));   // R15 final-table (acceptance F4)
            if (p != viewer) CardMarks.addTopCard(pj, p, pv);   // 0.3.3 (B90): "topCard"
            CardMarks.addProtection(pj, p);   // 0.3.3 (D27): "preventNext", "lifeCant", "keywords"
            if (p == viewer) KnownTop.addTo(game, viewer, pj);   // R19 rules (#11): "nextDraw" while your top card is known to you
            pj.add("counters", counters(p));   // player counters, e.g. {"RAD":2} (rad, energy, experience...)
            pj.add("status", PlayerStatus.of(game, p));   // Round 10: monarch, initiative, ring, speed... (PlayerStatus)
            pj.add("battlefield", cards(p.getCardsIn(ZoneType.Battlefield), pv));
            CardMarks.addPhasedOut(pj, p, pv);   // 0.3.3 (D13): "phasedOut"
            pj.add("lands", landsByColor(p));                       // for the table-edge mana effects
            pj.add("firstLands", TableLook.firstLands(game, p));    // "the first land of a color sets its look"
            pj.add("graveyard", cards(p.getCardsIn(ZoneType.Graveyard), pv));
            pj.add("exile", cards(p.getCardsIn(ZoneType.Exile), pv));
            // Command zone (public): commanders waiting there, emblems. Forge's hidden rule-helper
            // "effect" cards that also live there are left out.
            List<Card> command = new ArrayList<>();
            for (Card c : p.getCardsIn(ZoneType.Command)) if ((!c.isImmutable() || c.isEmblem()) && !Formats.hideFromCommandList(c)) command.add(c);   // R10 formats: planes/schemes go to "variant"
            pj.add("command", cards(command, pv));
            if (!p.getCommanders().isEmpty()) {
                JsonArray commanders = new JsonArray();   // Commander games only
                for (Card c : p.getCommanders()) commanders.add(CommanderTrack.box(game, c, viewer));   // 0.3.3 (E-10): what this viewer may know
                pj.add("commanders", commanders);
            }
            if (p == viewer) CastWhy.decorate(game, viewer, pj);   // R16 castable: "cantCast" on your hand / commander cards
            JsonArray commanderDamage = new JsonArray();   // combat damage this player took from each commander
            // R14 engine: only where 21 commander damage is a loss (Commander; not Brawl or Oathbreaker: Forge applies the
            // loss only with the Commander variant, so the table must not count it there either)
            boolean commanderDamageCounts = game.getRules().hasAppliedVariant(forge.game.GameType.Commander);
            if (commanderDamageCounts) commanderDamage = CommanderTrack.damage(game, p, viewer);   // 0.3.3 (E-10)
            pj.add("commanderDamage", commanderDamage);
            // 0.3.3 (hunt batch 2 #15): Platinum Emperion: damage doesn't lower this life total, so it isn't lethal (as SmartStops says it)
            // 0.3.3 (coordinator: Worship was called lethal; ST-6b): cantLoseLife = no damage is sure to kill you (Worship, Platinum
            // Emperion, Platinum Angel, or it can't be told); lethalDamage = less than your life does it (Bloodletter of Aclazotz)
            if (p == viewer && game.getCombat() != null) {
                int kills = Lethal.lifeKills(p), poison = game.getRules().getPoisonCountersToLose();
                if (kills == 0) pj.addProperty("cantLoseLife", true);
                else if (kills != p.getLife()) pj.addProperty("lethalDamage", kills);
                if (Lethal.savedOnce(p)) pj.addProperty("savedOnce", true);   // The Golden Throne: used up by the first hit of a double striker
                if (poison != 10) pj.addProperty("poisonToLose", poison);   // 15 for a shared team
                if (!Lethal.poisonCounts(p)) pj.addProperty("poisonNotSure", true);
                if (Lethal.attacked(game.getCombat(), p)) {   // 0.3.3 (hunt N8, N9, P1 to P8): what may still save you
                    if (Lethal.lingers(game)) pj.addProperty("lethalDoubt", true);
                    if (!Lethal.steadyAtBlocks(game, game.getCombat())) pj.addProperty("lethalDoubtFirst", true);
                }
            }
            // 0.3.3 (combat audit #3): the block screen's lethal check; not with Platinum Angel (Platinum Emperion doesn't stop it)
            if (commanderDamageCounts) pj.addProperty(Lethal.cantLose(p, forge.game.player.GameLossReason.CommanderDamage) ? "commanderDamageNotSure" : "commanderDamageKills", true);
            players.add(pj);
        }
        v.add("players", players);

        JsonArray stack = new JsonArray();   // top of the stack first
        for (SpellAbilityStackInstance si : game.getStack()) {
            JsonObject s = new JsonObject();
            s.addProperty("id", si.getId());
            Card src = si.getSourceCard();   // R10 online: a face-down spell's text would name the real card
            boolean faceHidden = src != null && src.isFaceDown() && !CardView.get(src).canFaceDownBeShownTo(pv);
            s.addProperty("text", faceHidden ? "Face-down spell" : Decider.cleanText(si.getStackDescription(), null));   // QA #29: no "(208)" ids
            s.add("source", card(si.getSourceCard(), pv));
            s.addProperty("controller", si.getActivatingPlayer().getName());
            // What it targets (card ids / player names), for the /play client's targeting arrows
            JsonArray targetCards = new JsonArray(), targetPlayers = new JsonArray();
            for (forge.game.spellability.SpellAbility sa = si.getSpellAbility(); sa != null; sa = sa.getSubAbility()) {
                if (sa.getTargets() == null) continue;
                for (Card c : sa.getTargets().getTargetCards()) targetCards.add(c.getId());
                for (Player p : sa.getTargets().getTargetPlayers()) targetPlayers.add(p.getName());
            }
            if (!targetCards.isEmpty()) s.add("targetCards", targetCards);
            if (!targetPlayers.isEmpty()) s.add("targetPlayers", targetPlayers);
            // Spells/abilities on the stack it targets (Counterspell), as their stack "id"s
            JsonArray targetStack = new JsonArray();
            for (forge.game.spellability.SpellAbility sa = si.getSpellAbility(); sa != null; sa = sa.getSubAbility()) {
                if (sa.getTargets() == null) continue;
                for (forge.game.spellability.SpellAbility t : sa.getTargets().getTargetSpells()) {
                    SpellAbilityStackInstance ti = game.getStack().getInstanceMatchingSpellAbilityID(t);
                    if (ti != null) targetStack.add(ti.getId());
                }
            }
            if (!targetStack.isEmpty()) s.add("targetStack", targetStack);
            s.addProperty("spell", si.isSpell());
            stack.add(s);
        }
        v.add("stack", stack);
        Formats.addView(v, game, viewer);   // R10 formats: "variant" (planes, schemes, teams), only in those games

        Combat combat = game.getCombat();
        if (combat != null && !combat.getAttackers().isEmpty()) {
            JsonArray attackers = new JsonArray();
            CombatDamage damage = null;
            boolean anyAsUnblocked = Lethal.anyAsUnblocked(game);
            for (Card a : combat.getAttackers()) {
                JsonObject aj = card(a, pv);
                // 0.3.3 (coordinator: a blocked Thorn Elemental's 7 damage wasn't counted): blocking it doesn't keep its damage from you
                if (Lethal.asUnblocked(a, false, anyAsUnblocked)) aj.addProperty("asUnblocked", true);
                forge.game.GameEntity defender = combat.getDefenderByAttacker(a);
                // a player's name, or a planeswalker/battle as "Name (id)"; attackingId for the card defenders
                // 0.3.3 (D36): what it attacked left the battlefield; Forge keeps a card named "<Nothing>" with id -1 in its place
                boolean gone = defender == null || defender instanceof Card nc && nc.getId() < 0;
                aj.addProperty("attacking", gone ? "nothing" : defender instanceof Player dp ? dp.getName() : String.valueOf(defender));
                if (!gone && defender instanceof Card dc) aj.addProperty("attackingId", dc.getId());
                // 0.3.3 (hunt batch 2 #21): a battle's attack is on its protector, not its controller (the board the table turns to)
                if (defender instanceof Card dc && dc.isBattle() && SmartStops.attackedPlayer(dc) != null) aj.addProperty("defendingPlayer", SmartStops.attackedPlayer(dc).getName());
                // 0.3.3 (hunt batch 2 #15: Gratuitous Violence, "6 damage to you", then 12): what its damage to you comes to
                // 0.3.3 (D211): or to a teammate who shares your life total ("hitsTeam": it counts as damage to you)
                if (defender instanceof Player to && viewer != null && to.sharesTeamWith(viewer)) {
                    if (to != viewer) aj.addProperty("hitsTeam", true);
                    try { if (damage == null) damage = new CombatDamage(game); damage.addTo(aj, a, to); } catch (RuntimeException e) { /* the table counts its power */ }
                }
                // 0.3.3 (A51, D20: the defender couldn't see that creatures attack as a band): the ids of the others in its band
                forge.game.combat.AttackingBand band = combat.getBandOfAttacker(a);
                if (band != null && band.getAttackers().size() > 1) {
                    JsonArray others = new JsonArray();
                    for (Card b : band.getAttackers()) if (b.getId() != a.getId()) others.add(b.getId());
                    aj.add("band", others);
                }
                aj.add("blockedBy", cards(combat.getBlockers(a), pv));
                attackers.add(aj);
            }
            v.add("combat", attackers);
        }
        return v;
    }

    /**
     * R15 final-table (acceptance F4): every card the viewer may play from outside their hand by an effect's permission
     * (Forge's MayPlay: Jeska's Will, Light Up the Stage, Chandra, Gonti, Future Sight...) in exile, a graveyard or on top of
     * a library, castable right now or not, so the "Playable now" tray shows it until the permission ends:
     * [{"card":{...},"playFrom":{"zone","owner","mine","where","how":"May play","untilKind"?,"until"?},"flash":true?}].
     * Keyword ways (flashback, escape, foretell...) are not permissions: they are offered at priority as before.
     */
    static JsonArray mayPlay(Game game, Player viewer, PlayerView pv) {
        JsonArray a = new JsonArray();
        try {
            List<Card> cards = new ArrayList<>();
            cards.addAll(game.getCardsIn(ZoneType.Exile));
            cards.addAll(game.getCardsIn(ZoneType.Graveyard));
            for (Player p : game.getPlayers()) {
                forge.game.card.CardCollectionView lib = p.getCardsIn(ZoneType.Library);
                if (!lib.isEmpty()) cards.add(lib.get(0));
            }
            java.util.Set<Integer> seen = new java.util.HashSet<>();
            for (Card c : cards) {
                List<forge.game.card.CardPlayOption> opts = c.mayPlay(viewer);
                if (opts.isEmpty() || !seen.add(c.getId())) continue;
                if (c.isInZone(ZoneType.Library) && !CardView.get(c).canBeShownTo(pv)) continue;   // a hidden top card stays hidden
                JsonObject e = new JsonObject();
                e.add("card", card(c, pv));
                JsonObject from = BridgeController.zoneInfo(viewer, c);
                from.addProperty("how", "May play");
                BridgeController.addUntil(from, opts.get(0).getAbility(), null);
                e.add("playFrom", from);
                for (forge.game.card.CardPlayOption o : opts) if (o.isWithFlash()) { e.addProperty("flash", true); break; }
                a.add(e);
            }
        } catch (RuntimeException ex) {
            // only a hint for the tray: never let it break the view
        }
        return a;
    }

    /**
     * Where a commander really is now. Forge's copy in the commander list can be stale (zone None, or Stack after its
     * owner left the game), so look the card up again; a commander found in nobody's zone is in the command zone.
     */
    static ZoneType commanderZone(Game game, Player owner, Card listed, Card now) {
        ZoneType z = now.getZone() == null ? null : now.getZone().getZoneType();
        if (z == null || z == ZoneType.None) {
            Card found = game.findById(listed.getId());
            if (found != null && found.getZone() != null) z = found.getZone().getZoneType();
        }
        if (z == null || z == ZoneType.None) {
            for (Card c : owner.getCardsIn(ZoneType.Command)) if (c.getId() == listed.getId()) return ZoneType.Command;
        }
        return z;
    }

    /** A zone's name for players: "Command zone", "Battlefield", "Graveyard", "Exile", "Hand", "Library", "On the stack". */
    static String zoneLabel(ZoneType z) {
        if (z == null) return "Command zone";
        return switch (z) {
            case Command -> "Command zone";
            case Battlefield -> "Battlefield";
            case Graveyard -> "Graveyard";
            case Exile -> "Exile";
            case Hand -> "Hand";
            case Library -> "Library";
            case Stack -> "On the stack";
            case None -> "Command zone";
            default -> z.toString();
        };
    }

    static JsonArray cards(Iterable<Card> cards, PlayerView viewer) {
        JsonArray a = new JsonArray();
        for (Card c : cards) a.add(card(c, viewer));
        return a;
    }

    /** One card as the viewer sees it. */
    static JsonObject card(Card c, PlayerView viewer) {
        return card(c, viewer, false);
    }

    /** R15 live-owner: known = the viewer is casting this card from a hidden zone (HeadlessGui.castingByMe). */
    static JsonObject card(Card c, PlayerView viewer, boolean known) {
        JsonObject j = new JsonObject();
        if (c == null) return j;
        j.addProperty("id", c.getId());
        // 0.3.3 (FC7: the others read the card under Rabble Rousing while its owner was asked): face up only for that question
        boolean secret = forge.game.SecretExile.hides(c, viewer);
        if (!known && (secret || !CardView.get(c).canBeShownTo(viewer))) {
            j.addProperty("name", "(hidden)");
            if (secret || c.isFaceDown()) j.addProperty("faceDown", true);   // public: everyone sees a face-down card
            return j;
        }
        j.addProperty("name", c.getName());
        addLooks(j, c);
        if (c.isFaceDown()) faceDownLooks(j, c, viewer);   // R10 online: never the real printing, unless allowed to look
        else addRules(j, c);
        if (c.isCreature() && c.isInPlay()) {
            j.addProperty("power", c.getNetPower());
            j.addProperty("toughness", c.getNetToughness());
            // printed (base) power/toughness: a client shows green if power > basePower, red if lower
            j.addProperty("basePower", c.getBasePower());
            j.addProperty("baseToughness", c.getBaseToughness());
            if (c.getDamage() > 0) j.addProperty("damage", c.getDamage());
            if (c.isSick()) j.addProperty("summoningSick", true);
            // R15 table-polish: temporary states a player must see on the card (they were only in the log):
            // "shields": regeneration shields; "goadedBy": the goading players
            if (c.getShieldCount() > 0) j.addProperty("shields", c.getShieldCount());
            if (c.isGoaded()) {
                JsonArray g = new JsonArray();
                for (Player gp : c.getGoaded()) g.add(gp.getName());
                j.add("goadedBy", g);
            }
        }
        if (c.isPlaneswalker() && c.isInPlay()) j.addProperty("loyalty", c.getCurrentLoyalty());
        if (c.isInPlay() && c.isDetained()) j.addProperty("detained", true);   // R15 table-polish
        // 0.3.3 (zones audit): also in exile: time counters on a suspended card, Dauthi Voidwalker's void counters (a
        // hidden card returned earlier, so face-down cards stay hidden)
        if ((c.isInPlay() || c.isInZone(ZoneType.Exile)) && !c.getCounters().isEmpty()) j.add("counters", counters(c));   // e.g. {"P1P1":2}
        if (c.isInPlay() && !c.isFaceDown()) addChosen(j, c);   // R15 boards-c: what Pithing Needle named, Cavern's type, Painter's colour...
        CardMarks.addDirection(j, c, viewer);   // 0.3.3 (F-11)
        CardMarks.addTo(j, c);   // 0.3.3 (D9 to D14, D29): class level, solved, saddled, exerted, a Siege's protector...
        // 0.3.3 (E-10: a commander manifested from a library was marked for everyone): not on a face-down card this viewer can't know
        if (c.isCommander() && CommanderTrack.shows(c, viewer)) {
            j.addProperty("commander", true);
            // R6 audio: the commander entrance effect is tinted by colour identity (e.g. ["B","G"]; [] = colourless)
            if (c.getRules() != null) {
                JsonArray ci = new JsonArray();
                for (byte color : forge.card.MagicColor.WUBRG) {
                    if (c.getRules().getColorIdentity().hasAnyColor(color)) ci.add(forge.card.MagicColor.toShortString(color));
                }
                j.add("colorIdentity", ci);
            }
        }
        if (c.isInPlay()) j.addProperty("tapped", c.isTapped());
        if (c.isInPlay()) addAttachments(j, c);
        if (c.isInPlay() && (c.isLand() || isManaArtifact(c))) {
            JsonArray produces = new JsonArray();   // mana colors this permanent can make, e.g. ["G"] or ["W","U"]
            for (String color : produces(c)) produces.add(color);
            j.add("produces", produces);
            if (isManaArtifact(c)) j.addProperty("manaArtifact", true);
        }
        return j;
    }

    /**
     * R15 boards-c: the choices a permanent remembers, which every player needs to see and which were only in the log:
     * "chosen": {"name": "Grim Lavamancer" (Pithing Needle, Meddling Mage; "names" when several), "type": "Elf" (Cavern of
     * Souls), "type2", "colors": ["W"] (Painter's Servant), "player": "Bob" (Stuffy Doll), "number": 3, "mode": ...}.
     * Absent when nothing was chosen.
     */
    static void addChosen(JsonObject j, Card c) {
        try {
            JsonObject ch = new JsonObject();
            List<String> names = c.getNamedCards();
            if (names != null && names.size() > 1) {
                JsonArray a = new JsonArray();
                for (String n : names) a.add(n);
                ch.add("names", a);
            }
            String named = c.getNamedCard();
            if (named != null && !named.isEmpty()) ch.addProperty("name", named);
            if (c.getChosenType() != null && !c.getChosenType().isEmpty()) ch.addProperty("type", c.getChosenType());
            if (c.getChosenType2() != null && !c.getChosenType2().isEmpty()) ch.addProperty("type2", c.getChosenType2());
            if (c.hasChosenColor()) {
                JsonArray a = new JsonArray();
                for (String col : c.getChosenColors()) a.add(col);
                ch.add("colors", a);
            }
            if (c.getChosenPlayer() != null) ch.addProperty("player", c.getChosenPlayer().getName());
            if (c.getChosenNumber() != null) ch.addProperty("number", c.getChosenNumber());
            if (c.getChosenMode() != null && !c.getChosenMode().isEmpty()) ch.addProperty("mode", c.getChosenMode());
            if (c.hasMergedCard()) {   // R15 boards-c: a mutated creature: every card in the pile, top first (face-up cards only)
                JsonArray a = new JsonArray();
                for (Card m : c.getMergedCards()) a.add(m.isFaceDown() ? "(face down)" : m.getPaperCard() != null ? m.getPaperCard().getName() : m.getName());   // the printed name: each merged card carries the top card's
                j.add("merged", a);
            }
            if (!ch.isEmpty()) j.add("chosen", ch);
        } catch (RuntimeException e) {
            // only extra information: never let it break the state
        }
    }

    /**
     * R10 online play (several human seats): a face-down card (morph, manifest, foretell...) is "visible" to everyone, but
     * its printing (set + collector number) names the real card, so only a viewer Forge lets look at its face
     * (CardView.canFaceDownBeShownTo: its controller on the battlefield / stack, "look at" effects) gets the real name and
     * printing; everyone else gets the face-down card without them. Tested by OnlineTests.hiddenInfo.
     */
    static void faceDownLooks(JsonObject j, Card c, PlayerView viewer) {
        j.addProperty("faceDown", true);
        for (String k : new String[] {"set", "collectorNumber", "art", "tokenSet", "tokenNumber", "imageKey", "tokenText", "tokenPT"}) j.remove(k);
        try {
            if (!CardView.get(c).canFaceDownBeShownTo(viewer)) return;
            forge.game.card.CardState face = c.getState(forge.card.CardStateName.Original);
            if (face != null && face.getName() != null && !face.getName().isEmpty()) j.addProperty("name", face.getName());
            forge.item.IPaperCard paper = c.getPaperCard();
            if (paper != null && !(paper instanceof forge.item.PaperToken)) {
                j.addProperty("set", paper.getEdition());
                j.addProperty("collectorNumber", paper.getCollectorNumber());
                j.addProperty("art", paper.getArtIndex());
            }
        } catch (RuntimeException e) {
            // Forge can't tell right now: the face-down card without its face
        }
    }

    /** Types, colors, token, and which printing (set + collector number + art) - for picking 3D models. */
    static void addLooks(JsonObject j, Card c) {
        forge.card.CardTypeView type = c.getType();
        JsonArray types = new JsonArray();
        for (forge.card.CardType.CoreType t : type.getCoreTypes()) types.add(t.toString());
        j.add("types", types);   // e.g. ["Artifact","Creature"]
        JsonArray sub = new JsonArray();
        for (String t : type.getSubtypes()) sub.add(t);
        j.add("subtypes", sub);  // e.g. ["Elf","Druid"], ["Equipment"], ["Aura"], ["Forest"]
        JsonArray sup = new JsonArray();
        for (forge.card.CardType.Supertype t : type.getSupertypes()) sup.add(t.toString());
        if (!sup.isEmpty()) j.add("supertypes", sup);   // e.g. ["Legendary"], ["Basic"]
        JsonArray colors = new JsonArray();
        for (byte color : forge.card.MagicColor.WUBRG) {
            if (c.getColor().hasAnyColor(color)) colors.add(forge.card.MagicColor.toShortString(color));
        }
        j.add("colors", colors); // [] = colorless
        if (c.isToken()) j.addProperty("token", true);
        forge.item.IPaperCard paper = c.getPaperCard();
        if (paper instanceof forge.item.PaperToken pt) {
            // Round 8 token fix: a token made from a token script is NOT a card printing. Forge files it under the
            // set of the card that makes it, with the token's own number in that set's [tokens] list (Lorehold
            // Command's Spirit = "STX" #6), so sending that as set + collectorNumber made clients fetch the real card
            // STX #6 (a card with abilities). Tokens get their own fields instead:
            //   "tokenSet":"STX","tokenNumber":"6","imageKey":"t:rw_3_2_spirit|STX|6|1"
            // and never "set"/"collectorNumber"/"art". (A token that is a COPY of a card keeps that card's printing.)
            j.addProperty("tokenSet", pt.getEdition());
            String num = pt.getCollectorNumber();
            if (num != null && !num.isEmpty() && !forge.item.IPaperCard.NO_COLLECTOR_NUMBER.equals(num)) j.addProperty("tokenNumber", num);
            String key = c.getImageKey();
            if (key != null && !key.isEmpty()) j.addProperty("imageKey", key);
            // the token as printed (its script), for matching token art: abilities or P/T it gained in play don't count
            try {
                forge.card.ICardFace face = pt.getRules().getMainPart();
                String printed = face.getOracleText() == null ? "" : face.getOracleText().replace("\\n", "\n").trim();
                j.addProperty("tokenText", printed);
                if (face.getPower() != null && face.getToughness() != null) j.addProperty("tokenPT", face.getPower() + "/" + face.getToughness());
            } catch (RuntimeException e) {
                // no script data: the client matches on the live card instead
            }
        } else if (paper != null) {
            j.addProperty("set", paper.getEdition());
            j.addProperty("collectorNumber", paper.getCollectorNumber());
            j.addProperty("art", paper.getArtIndex());
        } else if (c.isImmutable() && !c.isToken() && c.getImageKey() != null && !c.getImageKey().isEmpty()) {
            // 0.3.3 (F-31: the Monarch and emblems had no picture as an option): rules objects have no printing, only Forge's
            // image key ("t:monarch|CN2|24") and what they are
            j.addProperty("imageKey", c.getImageKey());
            j.addProperty("imageKind", c.isEmblem() ? "emblem" : "effect");
        }
    }

    /**
     * The card's rules as Forge shows them now (gained/lost abilities included): "text" (plain text, one ability per
     * line), "manaCost" ("{2}{R}{W}"), "cmc", "keywords" (["Flying","Haste"]). Not for face-down cards.
     */
    static void addRules(JsonObject j, Card c) {
        try {
            String text = c.getAbilityText();
            // 0.3.3 (hunt batch 2 #25, a player's report: under Harbinger of the Seas, Ancient Tomb still read "Add {C}{C}"):
            // Forge's text is empty once every ability is gone, and the printed text was sent instead. A permanent that lost its
            // abilities says so ("lostAbilities":true) and sends only what it has now ("{T}: Add {U}.", or "").
            boolean lost = lostAbilities(c);
            if (lost) {
                j.addProperty("lostAbilities", true);
                text = (text == null ? "" : text + "\n\n") + basicMana(c);
            } else if (text == null || text.isBlank()) text = c.getOracleText() == null ? null : c.getOracleText().replace("\\n", "\n");
            if (text != null) {
                // 0.3.3 (D38: "STATION 7+ Flying,,,Other tapped..."): ",,," is a line break in Forge's level and station texts
                text = text.replaceAll("(?:,,,)+", "\n").replaceAll("<[^>]+>", "").replace("\r\n", "\n").replace('\r', '\n')
                        .replaceAll("[ \t]+\n", "\n").replaceAll("\n{3,}", "\n\n").trim();
                j.addProperty("text", text);
            }
            // 0.3.3 (new-cards audit #9: "Transform Aang" into what? the table had no way to read the other side): a double-faced,
            // modal, adventure or meld card's other face (never for a face-down card, whose other side is hidden)
            // 0.3.3 (G-4: "Other side: ..." on a Room with both doors open): a Room in play has doors, not another side
            if (c.isInPlay() && c.isRoom() && !c.isFaceDown()) CardMarks.addLockedDoors(j, c);
            else if (!c.isFaceDown()) {
                forge.game.card.CardState alt = c.getAlternateState();
                if (alt != null && alt.getName() != null && !alt.getName().isBlank() && !alt.getName().equals(c.getName())) {
                    JsonObject o = new JsonObject();
                    o.addProperty("name", alt.getName());
                    o.addProperty("type", String.valueOf(alt.getType()));
                    String ot = alt.getOracleText();
                    if (ot != null && !ot.isBlank()) o.addProperty("text", ot.replaceAll("<[^>]+>", "").replace("\\n", "\n").trim());
                    if (alt.getType().isCreature()) { o.addProperty("power", alt.getBasePower()); o.addProperty("toughness", alt.getBaseToughness()); }
                    j.add("otherFace", o);
                }
            }
            // Round 8: a token's rules come only from the engine; "" (vanilla) is an answer, never "look the name up"
            if (c.isToken() && !j.has("text")) j.addProperty("text", "");
            forge.card.mana.ManaCost cost = c.getManaCost();
            if (cost != null && !cost.isNoCost()) j.addProperty("manaCost", cost.getSimpleString());
            j.addProperty("cmc", c.getCMC());
            // fb-0160: a creature that isn't in play has no "power" / "toughness"; a screen reader can't read them off the picture
            if (c.isCreature() && !c.isInPlay()) j.addProperty("pt", c.getNetPower() + "/" + c.getNetToughness());
            java.util.Set<String> kws = new java.util.LinkedHashSet<>();
            for (forge.game.keyword.KeywordInterface k : c.getKeywords()) {
                String t = k.getTitle();
                if (t != null && !t.isBlank()) kws.add(CardMarks.keyword(t, c));   // 0.3.3 (D37)
            }
            if (!kws.isEmpty()) {
                JsonArray a = new JsonArray();
                kws.forEach(a::add);
                j.add("keywords", a);
            }
            if (c.isToken()) {
                String key = c.getImageKey();   // e.g. "t:c_1_1_a_insect_flying|40K|22", for /pic?token=
                if (key != null && !key.isEmpty()) j.addProperty("imageKey", key);
            }
        } catch (RuntimeException e) {
            // a card state Forge can't describe right now: leave the extra fields out
        }
    }

    /**
     * Did an effect take this permanent's printed abilities (Humility, Kenrith's Transformation, or a land type set by
     * Blood Moon / Harbinger of the Seas)? Not for a card with none printed, nor when a mana ability of its own is left
     * ("loses all abilities except mana abilities").
     */
    static boolean lostAbilities(Card c) {
        if (!c.isInPlay() || c.isFaceDown() || c.getOracleText() == null || c.getOracleText().isBlank()) return false;
        boolean taken = c.isLand() && c.hasRemoveIntrinsic();
        for (var t : c.getChangedCardTraits().values()) taken |= t instanceof forge.game.card.CardTraitChanges ch && ch.remove() != null;
        if (!taken) return false;
        for (forge.game.spellability.SpellAbility m : c.getManaAbilities()) if (m.isIntrinsic() && basicColor(c, m) == null) return false;
        return true;
    }

    /** The mana abilities a land has from its basic land types ("{T}: Add {U}."): Forge leaves them out of its text. */
    private static String basicMana(Card c) {
        StringBuilder sb = new StringBuilder();
        for (forge.game.spellability.SpellAbility m : c.getManaAbilities()) {
            String color = basicColor(c, m);
            if (color != null) sb.append("{T}: Add {").append(color).append("}.\n");
        }
        return sb.toString();
    }

    /** "U" when this is the mana ability the card has for being an Island, null for any other ability. */
    private static String basicColor(Card c, forge.game.spellability.SpellAbility m) {
        for (forge.card.MagicColor.Color k : forge.card.MagicColor.Color.values())
            if (k.getBasicLandType() != null && c.getType().hasSubtype(k.getBasicLandType()) && m == c.getCurrentState().getLandManaForColor(k)) return k.getShortName();
        return null;
    }

    /** attachedTo = the card or player this Equipment/Aura is on; attachments = what is attached to this card. */
    static void addAttachments(JsonObject j, Card c) {
        forge.game.GameEntity on = c.getEntityAttachedTo();
        if (on instanceof Card host) j.addProperty("attachedTo", host.getId());
        else if (on instanceof Player pl) j.addProperty("attachedToPlayer", pl.getName());
        // 0.3.3 (D13): what is attached to a phased-out permanent phased out with it, and Forge's usual list leaves those out
        var attached = c.isPhasedOut() ? c.getAllAttachedCards() : c.getAttachedCards();
        if (!attached.isEmpty()) {
            JsonArray a = new JsonArray();
            for (Card att : attached) {
                JsonObject aj = new JsonObject();
                aj.addProperty("id", att.getId());
                aj.addProperty("name", att.getName());
                aj.addProperty("kind", att.isEquipment() ? "Equipment" : att.isAura() ? "Aura" : att.isFortification() ? "Fortification" : "Other");
                a.add(aj);
            }
            j.add("attachments", a);
        }
    }

    /** A non-land artifact with a mana ability (e.g. Sol Ring, Talisman of Curiosity). */
    static boolean isManaArtifact(Card c) {
        return c.isArtifact() && !c.isLand() && !c.isCreature() && !c.getManaAbilities().isEmpty();
    }

    /** Mana colors (W U B R G, C = colorless) the card's mana abilities can make; Forge decides. */
    static List<String> produces(Card c) {
        List<String> out = new ArrayList<>();
        List<String> reflected = reflectedColors(c);
        for (String color : List.of("W", "U", "B", "R", "G", "C")) {
            if (reflected.contains(color)) {
                out.add(color);
                continue;
            }
            for (forge.game.spellability.SpellAbility sa : c.getManaAbilities()) {
                try {
                    if (sa.getManaPart() != null && sa.getManaPart().canProduce(color, sa)) {
                        out.add(color);
                        break;
                    }
                } catch (RuntimeException e) {
                    // some special mana abilities can't answer without a game context; skip them
                }
            }
        }
        return out;
    }

    /**
     * 0.2.1 QA: mana that mirrors other lands (Exotic Orchard, Fellwar Stone, Reflecting Pool) can't answer canProduce;
     * Forge's own payment asks CardUtil.getReflectableManaColors for what it can make right now (W U B R G C).
     */
    private static List<String> reflectedColors(Card c) {
        List<String> out = new ArrayList<>();
        for (forge.game.spellability.SpellAbility sa : c.getManaAbilities()) {
            if (sa.getApi() != forge.game.ability.ApiType.ManaReflected) continue;
            try {
                for (String col : forge.game.card.CardUtil.getReflectableManaColors(sa)) out.add(forge.card.MagicColor.toShortString(col));
            } catch (RuntimeException e) {
                // no game context: leave it out, as before
            }
        }
        return out;
    }

    /**
     * Lands per mana color: {"G":{"count":5,"tapped":2},"C":{...}}. A land that makes two colors counts for both.
     * Tapping changes only "tapped", never "count" (the effect dims but doesn't shrink).
     */
    static JsonObject landsByColor(Player p) {
        JsonObject out = new JsonObject();
        for (Card land : p.getCardsIn(ZoneType.Battlefield)) {
            if (!land.isLand()) continue;
            for (String color : produces(land)) {
                JsonObject o = out.has(color) ? out.getAsJsonObject(color) : new JsonObject();
                o.addProperty("count", (o.has("count") ? o.get("count").getAsInt() : 0) + 1);
                o.addProperty("tapped", (o.has("tapped") ? o.get("tapped").getAsInt() : 0) + (land.isTapped() ? 1 : 0));
                out.add(color, o);
            }
        }
        return out;
    }

    /**
     * Extra details for an "update" message, for the client's animations. Returns null for events we
     * don't report. The result has "event" (the name) plus fields, e.g.
     *   AttackersDeclared {"attacks":[{"attacker":12,"name":"Grizzly Bears","defender":"Bob"}]}
     *   DamageDealt       {"source":12,"sourceName":"..","target":"Bob" or "targetId":15,"amount":2,"combat":true}
     *   CreatureDied      {"card":12,"name":"..","owner":"You","token":false}
     *   LandPlayed        {"card":7,"name":"Forest","player":"You"}
     *   SpellAbilityCast  {"card":9,"name":"Shock","player":"You","spell":true}
     *   TokenCreated      {"card":40,"name":"Zombie Mutant Token","controller":"You"}
     * All of these are public information (everyone at the table sees them).
     */
    static JsonObject eventDetails(Game game, forge.game.event.GameEvent event, PlayerView viewer) {
        JsonObject fx = Formats.eventDetails(game, event);   // R10 formats: PlanarDie, Planeswalk, SchemeSetInMotion
        if (fx != null) return fx;
        JsonObject d = new JsonObject();
        if (event instanceof forge.game.event.GameEventAttackersDeclared e) {
            d.addProperty("event", "AttackersDeclared");
            JsonArray attacks = new JsonArray();
            for (Map.Entry<forge.game.GameEntityView, CardView> a : e.attackersMap().entries()) {
                JsonObject aj = new JsonObject();
                aj.addProperty("attacker", a.getValue().getId());
                aj.addProperty("name", a.getValue().getName());
                if (a.getKey() instanceof PlayerView pl) {
                    aj.addProperty("defender", pl.getName());
                } else {   // a planeswalker or battle
                    aj.addProperty("defender", a.getKey().getName());
                    aj.addProperty("defenderId", a.getKey().getId());
                }
                attacks.add(aj);
            }
            d.add("attacks", attacks);
        } else if (event instanceof forge.game.event.GameEventCardDamaged e) {
            d.addProperty("event", "DamageDealt");
            addSource(d, e.source());
            d.addProperty("targetId", e.card().getId());
            d.addProperty("targetName", e.card().getName());
            d.addProperty("amount", e.amount());
            // Forge doesn't mark creature damage as combat damage, so: combat = dealt during a combat damage
            // step by a creature that is in the combat (attacking or blocking).
            Object phase = game.getPhaseHandler().getPhase();
            boolean damageStep = phase == forge.game.phase.PhaseType.COMBAT_DAMAGE || phase == forge.game.phase.PhaseType.COMBAT_FIRST_STRIKE_DAMAGE;
            Combat combat = game.getCombat();
            Card src = e.source() == null ? null : game.findById(e.source().getId());
            d.addProperty("combat", damageStep && combat != null && src != null && (combat.isAttacking(src) || combat.isBlocking(src)));
        } else if (event instanceof forge.game.event.GameEventPlayerDamaged e) {
            d.addProperty("event", "DamageDealt");
            addSource(d, e.source());
            d.addProperty("target", e.target().getName());
            d.addProperty("amount", e.amount());
            d.addProperty("combat", e.combat());
        } else if (event instanceof forge.game.event.GameEventLandPlayed e) {
            d.addProperty("event", "LandPlayed");
            d.addProperty("card", e.land().getId());
            d.addProperty("name", e.land().getName());
            d.addProperty("player", e.player().getName());
        } else if (event instanceof forge.game.event.GameEventSpellAbilityCast e) {
            d.addProperty("event", "SpellAbilityCast");
            CardView host = e.sa().getHostCard();
            if (host != null) {
                d.addProperty("card", host.getId());
                d.addProperty("name", host.canBeShownTo(viewer) ? host.getName() : "(hidden)");
            }
            if (e.si() != null && e.si().getActivatingPlayer() != null) d.addProperty("player", e.si().getActivatingPlayer().getName());
            d.addProperty("spell", e.sa().isSpell());   // false = an activated/triggered ability
        } else if (event instanceof forge.game.event.GameEventCardChangeZone e && e.card() != null && e.to() != null) {
            ZoneType from = e.from() == null ? null : e.from().zoneType();
            ZoneType to = e.to().zoneType();
            if (from == ZoneType.Battlefield && to == ZoneType.Graveyard && e.card().getCurrentState().isCreature()) {
                d.addProperty("event", "CreatureDied");
                d.addProperty("card", e.card().getId());
                d.addProperty("name", e.card().getName());
                d.addProperty("owner", e.from().player() == null ? null : e.from().player().getName());
                d.addProperty("token", e.card().isToken());
            } else if (to == ZoneType.Battlefield && from == null && e.card().isToken()) {
                d.addProperty("event", "TokenCreated");
                d.addProperty("card", e.card().getId());
                d.addProperty("name", e.card().getName());
                d.addProperty("controller", e.to().player() == null ? null : e.to().player().getName());
            } else {
                return null;
            }
        } else {
            return null;
        }
        return d;
    }

    private static void addSource(JsonObject d, CardView source) {
        if (source == null) return;
        d.addProperty("source", source.getId());
        d.addProperty("sourceName", source.getName());
    }

    /** Short human label for options: "Grizzly Bears (Bob, #12)". */
    static String label(Card c, PlayerView viewer) {
        String name = CardView.get(c).canBeShownTo(viewer) && !forge.game.SecretExile.hides(c, viewer) ? c.getName() : "(hidden card)";   // 0.3.3 (FC7)
        // R14 engine: a face-down card the viewer may look at (Gonti, a morph you control) shows its real name to them
        if (c.isFaceDown() && !"(hidden card)".equals(name)) {
            String real = null;
            try {
                if (CardView.get(c).canFaceDownBeShownTo(viewer)) real = c.getState(forge.card.CardStateName.Original).getName();
            } catch (RuntimeException e) {
                real = null;
            }
            name = real != null && !real.isBlank() ? real + " (face down)" : name == null || name.isBlank() ? "Face-down card" : name;
        }
        return name +" (" + c.getController().getName() + ", #" + c.getId() + ")";
    }

    /** Game log lines added since 'alreadySent' (oldest first). */
    static JsonArray newLog(Game game, int alreadySent) {
        List<GameLogEntry> all = game.getGameLog().getAllEntries();   // oldest first
        JsonArray a = new JsonArray();
        for (String s : logLines(game, all, Math.min(alreadySent, all.size()))) a.add(s);
        return a;
    }

    private static final java.util.regex.Pattern MADE = java.util.regex.Pattern.compile("^(?:Land|Mana): (.+?) (?:picked|made) ((?:\\{[^}]+\\})+)\\.?$");
    private static final java.util.regex.Pattern MANA_FROM = java.util.regex.Pattern.compile("^Mana: (.+?) \\(\\d+\\) - .*", java.util.regex.Pattern.DOTALL);

    /**
     * The log's lines from this entry on, cleaned (QA3 #23: Decider.cleanLog). 0.3.3 (D135: an opponent's Command Tower gave two
     * lines, "Land: Ashling made {U}" and "Mana: Command Tower - {T}: Add one mana ..."): the colour picked and the mana
     * ability right after it are one line, "Mana: Command Tower made {U} (Ashling)".
     */
    static List<String> logLines(Game game, List<GameLogEntry> all, int from) { return logLines(game, all, from, null); }

    /** times (or null) gets, for each line given back, the clock time its entry was written (fb-0069). */
    static List<String> logLines(Game game, List<GameLogEntry> all, int from, List<Long> times) {
        List<String> raw = new java.util.ArrayList<>();
        List<Integer> at = new java.util.ArrayList<>();
        for (int i = from; i < all.size(); i++) raw.add(LogWords.rawLine(game, all.get(i)));   // 0.3.3 (D76)
        List<String> out = new java.util.ArrayList<>();
        List<String> merged = mergeMana(raw, at);   // one text pipeline
        for (int i = 0; i < merged.size(); i++) {
            String line = Decider.cleanLog(merged.get(i));
            if (line == null || line.isBlank()) continue;   // 0.3.3 (D16): not the entries that say nothing
            out.add(line);
            if (times != null) times.add(all.get(from + at.get(i)).at());
        }
        return out;
    }

    static List<String> mergeMana(List<String> raw) { return mergeMana(raw, new java.util.ArrayList<>()); }

    /** at gets, for each line given back, the place in raw it came from. */
    private static List<String> mergeMana(List<String> raw, List<Integer> at) {
        List<String> out = new java.util.ArrayList<>();
        for (int i = 0; i < raw.size(); i++) {
            at.add(i);
            java.util.regex.Matcher m = MADE.matcher(raw.get(i));
            if (m.matches()) {
                int j = i + 1;
                while (j < raw.size() && raw.get(j).equals(raw.get(i))) j++;   // two people at the table: the same line for each
                java.util.regex.Matcher src = j < raw.size() ? MANA_FROM.matcher(raw.get(j)) : null;
                if (src != null && src.matches()) {
                    String who = m.group(1), card = src.group(1);
                    out.add("Mana: " + card + " made " + m.group(2) + (who.equals(card) ? "" : " (" + who + ")"));
                    i = j;
                    continue;
                }
            }
            out.add(raw.get(i));
        }
        return out;
    }

    static int logSize(Game game) {
        return game.getGameLog().size();
    }
}
