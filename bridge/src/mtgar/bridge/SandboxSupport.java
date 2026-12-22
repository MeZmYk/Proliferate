// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import com.google.common.collect.Maps;
import com.google.common.eventbus.Subscribe;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.deck.Deck;
import forge.game.Game;
import forge.game.GameEndReason;
import forge.game.GameLogEntryType;
import forge.game.ability.AbilityKey;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CounterEnumType;   // R15 live-practice
import forge.game.combat.Combat;
import forge.game.event.GameEvent;
import forge.game.event.GameEventPlayerLivesChanged;
import forge.game.event.GameEventSpellAbilityCast;
import forge.game.event.GameEventTurnBegan;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.player.RegisteredPlayer;
import forge.game.spellability.AbilityManaPart;
import forge.game.spellability.SpellAbility;
import forge.game.spellability.SpellAbilityStackInstance;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;
import forge.item.PaperCard;
import forge.model.FModel;

/**
 * R10 goldfish: the Practice (goldfish) table and its sandbox tools.
 *
 * A practice game is your deck against a dummy seat (DummyLobby / DummyController, a Forge AI that never acts): it keeps
 * its hand (no maximum hand size, no discards), never casts or plays a land, never attacks or blocks, and starts at
 * DUMMY_LIFE life so damage can be counted. Everything else is the normal table (Forge's rules, stops, undo, auto-pay).
 *
 * Practice is recognised by the dummy's deck (named DUMMY_DECK, built by dummyDeck): LiveGame.play gives that seat the
 * dummy player and calls attach(game). Only then do the other hooks do anything, so normal games are untouched:
 *  - Decider adds state.practice (info: your turns, damage to the dummy per turn and in total, lands played and mana spent
 *    per turn, the turn you first cast your commander, the peeked library top) to every state it sends;
 *  - a {"type":"sandbox","op":...} message while a priority decision is open is applied here, on Forge's game thread
 *    (Decider.askRaw runs on it), through Forge's own APIs (the same calls as Forge's dev-mode "cheats" in
 *    PlayerControllerHuman.DevModeCheats: Card.fromPaperCard + GameAction.moveTo, Player.drawCards, Player.setLife,
 *    Card.untap + the UntapAll trigger, AbilityManaPart.produceMana, PhaseHandler.addExtraTurn); the priority is then
 *    asked again with the new board (BridgeController). Each action writes "[Sandbox] ..." to Forge's game log, so it is
 *    in the table's Log, and is an undo barrier (UndoSupport): an undo never goes back past it.
 *  - BridgeController stops you at your own first main phase every turn (mustStop), even with nothing to cast, so the
 *    turns of a goldfish never fly by.
 *  - "reset" ends the game as a draw with result "practiceReset": AppServer starts the next game at once (same deck,
 *    new shuffle) and practice games are never filed in the win-loss records.
 * Messages: docs/PROTOCOL.md "Practice (goldfish) and sandbox tools".
 */
final class SandboxSupport {
    private SandboxSupport() {}

    /** The dummy's deck name: how LiveGame and AppServer recognise the practice dummy's seat. */
    static final String DUMMY_DECK = "Practice dummy";
    /** The dummy seat's default name. */
    static final String DUMMY_NAME = "Dummy";
    /** The dummy's starting life (lots, so damage can be counted). */
    static final int DUMMY_LIFE = 999;
    /** The basic land the dummy's library is made of (it never plays it). */
    static final String DUMMY_LAND = "Wastes";

    private static final Map<Game, Practice> GAMES = Collections.synchronizedMap(new WeakHashMap<>());

    /** R14 engine (leak): the game is over: drop its practice record (the value holds the game, so the weak key never clears). */
    static void forget(Game game) { if (game != null) GAMES.remove(game); }

    // ------------------------------------------------------------------ the dummy

    /** The dummy's deck: only basic lands (99 for Commander, 60 otherwise), no commander. */
    static Deck dummyDeck(boolean commander) {
        Deck d = new Deck(DUMMY_DECK);
        PaperCard land = FModel.getMagicDb().getCommonCards().getCard(DUMMY_LAND);
        d.getMain().add(land, commander ? 99 : 60);
        return d;
    }

    static boolean isDummyDeck(Deck d) {
        return d != null && DUMMY_DECK.equals(d.getName());
    }

    /** LiveGame's seat setup for the dummy: lots of life and the do-nothing AI. */
    static void setupDummy(RegisteredPlayer rp, String name, int index) {
        rp.setStartingLife(DUMMY_LIFE);
        DummyLobby lobby = new DummyLobby(name);
        lobby.setAvatarIndex(index);
        rp.setPlayer(lobby);
    }

    /** The lobby side of the dummy. */
    static final class DummyLobby extends LobbyPlayerAi {
        DummyLobby(String name) { super(name, null); }

        @Override
        public Player createIngamePlayer(Game game, int id) {
            Player p = new Player(getName(), game, id);
            DummyController c = new DummyController(game, p, this);
            c.getAi().setUseSimulation(null);
            p.setFirstController(c);
            return p;
        }
    }

    /** Forge's AI with every action switched off: keeps its hand, never casts, never plays lands, attacks or blocks. */
    static final class DummyController extends PlayerControllerAi {
        DummyController(Game game, Player p, LobbyPlayerAi lp) { super(game, p, lp); }

        @Override
        public boolean mulliganKeepHand(Player firstPlayer, int cardsToReturn) { return true; }

        @Override
        public List<SpellAbility> chooseSpellAbilityToPlay() { return null; }   // always pass priority

        @Override
        public void declareAttackers(Player attacker, Combat combat) {
            // never attacks, unless a creature of the dummy must (goaded, Juggernaut): "no attack" isn't legal then, and Forge
            // asked again forever (0.3.3 combat audit)
            BridgeController.declareLegalMinimum(combat);
        }

        @Override
        public void declareBlockers(Player defender, Combat combat) { /* never blocks */ }
    }

    static boolean isDummy(Player p) {
        return p != null && p.getLobbyPlayer() instanceof DummyLobby;
    }

    // ------------------------------------------------------------------ per game

    /** Called by LiveGame.play once the game exists: registers a practice game (one with a dummy seat). Null otherwise. */
    static Practice attach(Game game) {
        Player dummy = null, human = null;
        for (Player p : game.getRegisteredPlayers()) {
            if (isDummy(p)) dummy = p;
            else if (human == null) human = p;
        }
        if (dummy == null || human == null) return null;
        Practice pr = new Practice(game, human, dummy);
        dummy.setUnlimitedHandSize(true);   // keeps its whole hand: no discards at cleanup
        GAMES.put(game, pr);
        game.subscribeToEvents(pr);
        return pr;
    }

    static Practice of(Game game) {
        return game == null ? null : GAMES.get(game);
    }

    static boolean isPractice(Game game) {
        return of(game) != null;
    }

    /** Decider: state.practice for the viewer (only in practice games). */
    static void decorate(Game game, Player viewer, JsonObject state) {
        Practice pr = of(game);
        if (pr == null || state == null) return;
        try {
            state.add("practice", pr.info(viewer));
        } catch (RuntimeException e) {
            // only a hint: never let it break the state
        }
    }

    /** LiveGame: the result of a practice game gets "practice" (the session summary) and "practiceReset" (Reset pressed). */
    static void finish(Game game, JsonObject result) {
        Practice pr = of(game);
        if (pr == null) return;
        try {
            result.add("practice", pr.info(pr.human));
        } catch (RuntimeException e) {
            // the summary is only a hint
        }
        if (pr.resetRequested) result.addProperty("practiceReset", true);
        result.addProperty("practiceGame", true);
        try { synchronized (pr) { CurveStats.recordPractice(pr.human, pr.curve); } } catch (RuntimeException e) { /* R10 real curve (paused) */ }
    }

    /**
     * BridgeController: stop here although the stops would pass? In a practice game, at your own first main phase with
     * an empty stack (unless End turn / Resolve all is running), so each of your turns is shown; "why" for the decision.
     */
    static String mustStop(Game game, Player player, boolean passingEverything) {
        if (!isPractice(game) || passingEverything || player == null) return null;
        try {
            var ph = game.getPhaseHandler();
            if (ph.isPlayerTurn(player) && ph.getPhase() == PhaseType.MAIN1 && game.getStack().isEmpty() && !isDummy(player)) {
                return "Practice: your main phase";
            }
        } catch (RuntimeException e) {
            // the game is changing: no forced stop
        }
        return null;
    }

    /** One practice game: counts and the sandbox's own switches. Events and reads run on Forge's game thread. */
    static final class Practice {
        final Game game;
        final Player human, dummy;
        private final List<int[]> turns = new ArrayList<>();   // per own turn: {damage, lands, mana}
        private int humanTurns = 0;
        private int commanderCast = 0;   // own turn number, 0 = not yet
        volatile boolean peek = false;
        volatile boolean resetRequested = false;
        private int applying = 0;        // > 0 while a sandbox action changes life (not damage)
        int actions = 0;                 // sandbox actions used this game
        String lastText = "";            // what the last applied action did (sent back to the client)
        final CurveStats.Tracker curve;  // R10 real curve: your first proactive play, mana used, cards held (stored at the end)

        Practice(Game game, Player human, Player dummy) {
            this.game = game;
            this.human = human;
            this.dummy = dummy;
            this.curve = new CurveStats.Tracker(game, human);   // R10 real curve
            // 0.3.3 (undo audit #6): an undone spell's mana (and an undone Bolt's damage) comes off the practice numbers
            UndoSupport.journal(game, new UndoSupport.Journal() {
                public Object save() {
                    synchronized (Practice.this) {
                        List<int[]> t = new ArrayList<>();
                        for (int[] x : turns) t.add(x.clone());
                        return new Object[] {t, humanTurns, commanderCast};
                    }
                }
                @SuppressWarnings("unchecked")
                public void restore(Object saved) {
                    synchronized (Practice.this) {
                        Object[] o = (Object[]) saved;
                        turns.clear();
                        for (int[] x : (List<int[]>) o[0]) turns.add(x.clone());
                        humanTurns = (Integer) o[1];
                        commanderCast = (Integer) o[2];
                    }
                }
            });
        }

        private int[] current() {
            int i = Math.max(1, humanTurns) - 1;
            while (turns.size() <= i) turns.add(new int[3]);
            return turns.get(i);
        }

        @Subscribe
        public void onGameEvent(GameEvent event) {
            synchronized (this) {
                try { curve.onEvent(event); } catch (RuntimeException e) { /* R10 real curve (paused): must never break practice */ }
                if (event instanceof GameEventTurnBegan tb && tb.turnOwner() != null) {
                    Player owner = game.getPlayer(tb.turnOwner());
                    if (owner == human) {
                        humanTurns++;
                        current();
                    }
                    dummy.setUnlimitedHandSize(true);
                } else if (event instanceof GameEventPlayerLivesChanged lc && applying == 0 && lc.newLives() < lc.oldLives()
                        && game.getPlayer(lc.player()) == dummy) {
                    current()[0] += lc.oldLives() - lc.newLives();
                } else if (event instanceof GameEventSpellAbilityCast c && c.si() != null && c.si().getActivatingPlayer() != null
                        && game.getPlayer(c.si().getActivatingPlayer()) == human) {
                    int paid = 0;
                    try {
                        for (SpellAbilityStackInstance si : game.getStack()) {
                            if (si.getId() == c.si().getId() && si.getSpellAbility() != null) paid = si.getSpellAbility().getTotalManaSpent();
                        }
                    } catch (RuntimeException e) {
                        paid = 0;
                    }
                    if (paid == 0 && c.sa().isSpell() && c.sa().getHostCard() != null) paid = Math.max(0, c.sa().getHostCard().getCurrentState().getManaCost().getCMC());
                    current()[2] += paid;
                    if (commanderCast == 0 && c.sa().isSpell() && c.sa().getHostCard() != null && c.sa().getHostCard().isCommander()) {
                        commanderCast = Math.max(1, humanTurns);
                    }
                }
            }
        }

        /** state.practice (see docs/PROTOCOL.md). */
        synchronized JsonObject info(Player viewer) {
            if (humanTurns > 0 && game.getPhaseHandler().isPlayerTurn(human)) current()[1] = human.getLandsPlayedThisTurn();
            JsonObject o = new JsonObject();
            o.addProperty("dummy", dummy.getName());
            o.addProperty("you", human.getName());
            o.addProperty("turn", humanTurns);
            int total = 0;
            JsonArray per = new JsonArray();
            for (int i = 0; i < turns.size(); i++) {
                int[] t = turns.get(i);
                total += t[0];
                JsonObject e = new JsonObject();
                e.addProperty("turn", i + 1);
                e.addProperty("damage", t[0]);
                e.addProperty("lands", t[1]);
                e.addProperty("mana", t[2]);
                per.add(e);
            }
            o.addProperty("damageThisTurn", turns.isEmpty() ? 0 : current()[0]);
            o.addProperty("damageTotal", total);
            o.add("perTurn", per);
            if (commanderCast > 0) o.addProperty("commanderCast", commanderCast);
            o.addProperty("dummyLife", dummy.getLife());
            o.addProperty("actions", actions);
            o.addProperty("peek", peek);
            if (peek && viewer == human) {
                Card top = human.getCardsIn(ZoneType.Library).isEmpty() ? null : human.getCardsIn(ZoneType.Library).get(0);
                if (top != null) {   // the table's normal card view hides library cards: describe it from the card database
                    JsonObject c;
                    try {
                        c = CardLookup.card(top.getPaperCard() != null ? top.getPaperCard().getName() : top.getName());
                        if (top.getPaperCard() != null) {
                            c.addProperty("set", top.getPaperCard().getEdition());
                            c.addProperty("collectorNumber", top.getPaperCard().getCollectorNumber());
                            c.addProperty("art", top.getPaperCard().getArtIndex());
                        }
                        if (c.has("oracleText")) c.addProperty("text", c.get("oracleText").getAsString());
                        c.remove("type");
                        c.remove("found");
                        c.remove("printings");
                    } catch (RuntimeException e) {
                        c = new JsonObject();
                        c.addProperty("name", top.getName());
                    }
                    c.addProperty("id", top.getId());
                    o.add("libraryTop", c);
                }
            }
            return o;
        }

        // -------------------------------------------------------------- sandbox actions

        /**
         * Apply one sandbox message on the game thread. Returns null when done (the text went to the log), else an error
         * sentence for the client. Ops: addCard {name, zone: hand|battlefield|graveyard|exile|library, player?, count?, sick?},
         * draw {count, player?}, setLife {player, life}, untapAll {player?}, addMana {color: W|U|B|R|G|C, amount?},
         * extraTurn, skipDummyTurn, reset, mulligan {count}, peek {on?}.
         */
        String apply(JsonObject msg) {
            String op = str(msg, "op");
            Player who = playerOf(msg, human);
            if (who == null) return "No player called \"" + str(msg, "player") + "\"";
            String text;
            switch (op) {
                case "addCard" -> {
                    String zone = str(msg, "zone").isEmpty() ? "hand" : str(msg, "zone").toLowerCase();
                    int count = clamp(num(msg, "count", 1), 1, 20);
                    boolean sick = msg.has("sick") && msg.get("sick").getAsBoolean();
                    String r = addCard(str(msg, "name"), zone, who, count, sick);
                    if (r.startsWith("!")) return r.substring(1);
                    text = r;
                }
                case "draw" -> {
                    int n = clamp(num(msg, "count", 1), 1, 30);
                    int had = who.getCardsIn(ZoneType.Library).size();
                    if (had == 0) return who.getName() + " has no cards left in the library";
                    who.drawCards(Math.min(n, had));
                    text = name(who) + " drew " + plural(Math.min(n, had), "card");
                }
                case "setLife" -> {
                    if (!msg.has("life")) return "Say which life total";
                    int life = clamp(num(msg, "life", 0), 0, 9999);
                    int was = who.getLife();
                    applying++;
                    try { who.setLife(life, null); } finally { applying--; }
                    text = (who == human ? "Your" : who.getName() + "'s") + " life set to " + life + " (was " + was + ")";
                }
                case "untapAll" -> {
                    CardCollection untapped = new CardCollection();
                    for (Card c : who.getCardsIn(ZoneType.Battlefield)) if (c.isTapped() && c.untap()) untapped.add(c);
                    if (!untapped.isEmpty()) {   // as Forge's dev mode "Untap permanents" does
                        Map<AbilityKey, Object> runParams = AbilityKey.newMap();
                        Map<Player, CardCollection> map = Maps.newHashMap();
                        map.put(who, untapped);
                        runParams.put(AbilityKey.Map, map);
                        game.getTriggerHandler().runTrigger(TriggerType.UntapAll, runParams, false);
                    }
                    text = "Untapped " + plural(untapped.size(), "permanent") + " of " + (who == human ? "yours" : name(who));
                }
                case "addMana" -> {
                    String color = str(msg, "color").toUpperCase();
                    if (!List.of("W", "U", "B", "R", "G", "C").contains(color)) return "Pick a colour: W, U, B, R, G or C";
                    int n = clamp(num(msg, "amount", 1), 1, 20);
                    Card source = new Card(-777777, game);   // as Forge's dev mode "Generate mana"
                    source.setOwner(human);
                    Map<String, String> produced = Maps.newHashMap();
                    produced.put("Produced", String.join(" ", Collections.nCopies(n, color)));
                    new AbilityManaPart(source, produced).produceMana(null);
                    text = "Added " + ("{" + color + "}").repeat(n) + " to your mana pool (it empties at the end of the step)";
                }
                case "extraTurn" -> {
                    game.getPhaseHandler().addExtraTurn(human);
                    text = "You take an extra turn after this one";
                }
                case "skipDummyTurn" -> {
                    // two players: the dummy's next turn is skipped = you take the next turn as well (Forge's extra turn)
                    game.getPhaseHandler().addExtraTurn(human);
                    text = "The dummy's next turn is skipped";
                }
                case "reset" -> {
                    resetRequested = true;
                    text = "Reset: the same deck, shuffled again";
                    log(text);
                    game.setGameOver(GameEndReason.Draw);   // AppServer starts the next practice game at once
                    actions++;
                    return null;
                }
                case "mulligan" -> {
                    int n = clamp(num(msg, "count", 7), 0, 15);
                    for (Card c : new ArrayList<>(human.getCardsIn(ZoneType.Hand))) game.getAction().moveToLibrary(c, null);
                    human.shuffle(null);
                    int lib = human.getCardsIn(ZoneType.Library).size();
                    if (n > 0 && lib > 0) human.drawCards(Math.min(n, lib));
                    text = "Mulligan to " + n + ": hand shuffled into the library, drew " + plural(Math.min(n, lib), "card");
                }
                case "peek" -> {
                    peek = msg.has("on") ? msg.get("on").getAsBoolean() : !peek;
                    text = peek ? "The top card of your library is face up (only you see it)" : "The top card of your library is hidden again";
                }
                default -> {
                    return "Unknown sandbox tool \"" + op + "\"";
                }
            }
            actions++;
            log(text);
            UndoSupport.barrier(game, "A sandbox tool changed the game");   // an undo never goes back past a sandbox change
            return null;
        }

        /** "Added 2 Sol Ring to your hand", or "!error". */
        private String addCard(String query, String zone, Player owner, int count, boolean sick) {
            if (query == null || query.isBlank()) return "!Type a card name";
            JsonObject found = CardLookup.lookup(query.trim());
            if (!found.has("found") || !found.get("found").getAsBoolean()) {
                String sug = found.has("suggestions") && found.getAsJsonArray("suggestions").size() > 0
                        ? " (did you mean " + found.getAsJsonArray("suggestions").get(0).getAsString() + "?)" : "";
                return "!No card called \"" + query.trim() + "\"" + sug;
            }
            String cardName = found.get("name").getAsString();
            PaperCard paper = FModel.getMagicDb().getCommonCards().getCard(cardName);
            if (paper == null) return "!No card called \"" + cardName + "\"";
            ZoneType zt = switch (zone) {
                case "hand" -> ZoneType.Hand;
                case "battlefield", "play" -> ZoneType.Battlefield;
                case "graveyard" -> ZoneType.Graveyard;
                case "exile" -> ZoneType.Exile;
                case "library" -> ZoneType.Library;
                default -> null;
            };
            if (zt == null) return "!Pick a zone: hand, battlefield, graveyard, exile or library";
            for (int i = 0; i < count; i++) {
                Card c = Card.fromPaperCard(paper, owner);
                c.setGameTimestamp(game.getNextTimestamp());
                if (zt == ZoneType.Battlefield) {
                    if (!c.isPermanent() || c.isAura()) return "!" + cardName + " can't be put onto the battlefield on its own (not a permanent, or an Aura)";
                    // R15 live-practice: from the hand, as Forge's own developer tool does when triggers should work: a card
                    // coming from no zone skipped its enters-with-counters replacements and triggers (see startingCounters)
                    Card inHand = game.getAction().moveToHand(c, null);
                    Card moved = game.getAction().moveTo(ZoneType.Battlefield, inHand != null ? inHand : c, null, AbilityKey.newMap());
                    if (moved == null) moved = c;
                    if (moved.isCreature()) moved.setSickness(sick);
                    startingCounters(moved, owner);   // R15 live-practice
                } else if (zt == ZoneType.Hand) {
                    game.getAction().moveToHand(c, null);
                } else if (zt == ZoneType.Library) {
                    game.getAction().moveToLibrary(c, null);
                } else {
                    game.getAction().moveTo(zt, c, null, AbilityKey.newMap());
                }
            }
            if (zt == ZoneType.Battlefield) {
                // R15 live-practice: what the new permanents triggered (a Saga's chapter I, "when this enters") goes on the
                // stack now, as after any action; it used to wait in Forge's list and was lost when the step ended
                try {
                    game.getTriggerHandler().runWaitingTriggers();
                    game.getStack().addAllTriggeredAbilitiesToStack();
                } catch (RuntimeException e) {
                    System.err.println("[sandbox] triggers after adding " + cardName + ": " + e);
                }
            }
            String where = switch (zt) {
                case Battlefield -> "onto the battlefield";
                case Library -> "on top of the library";
                case Exile -> "into exile";
                default -> "into the " + zt.name().toLowerCase();
            };
            return (zt == ZoneType.Hand ? "Added " : "Put ") + (count > 1 ? count + " x " : "") + cardName
                    + (zt == ZoneType.Hand ? " to " + (owner == human ? "your" : name(owner) + "'s") + " hand" : " " + where
                    + (owner == human ? "" : " (" + name(owner) + "'s)"));
        }

        /**
         * R15 live-practice: a planeswalker put onto the battlefield by the sandbox arrived with no loyalty and went
         * straight to the graveyard (state-based action), while the tool said "Put Chandra, Torch of Defiance onto the
         * battlefield"; a battle had no defense and a Saga no lore counter. Forge adds these as enters-with-counters
         * replacements, which did not apply to a card that comes from no zone. Give the printed amount (lore: 1, which
         * also triggers chapter I as on a cast) only when the card has none.
         */
        private void startingCounters(Card c, Player owner) {
            if (!c.isInPlay()) return;
            try {
                if (c.isPlaneswalker() && c.getCounters(CounterEnumType.LOYALTY) == 0)
                    addCounters(c, CounterEnumType.LOYALTY, number(c.getCurrentState().getBaseLoyalty()), owner);
                if (c.isBattle() && c.getCounters(CounterEnumType.DEFENSE) == 0)
                    addCounters(c, CounterEnumType.DEFENSE, number(c.getCurrentState().getBaseDefense()), owner);
                if (c.getType().hasSubtype("Saga") && c.getCounters(CounterEnumType.LORE) == 0
                        && !c.hasKeyword(forge.game.keyword.Keyword.READ_AHEAD))
                    addCounters(c, CounterEnumType.LORE, 1, owner);
            } catch (RuntimeException e) {
                System.err.println("[sandbox] starting counters for " + c.getName() + ": " + e);
            }
        }

        private static void addCounters(Card c, CounterEnumType type, int n, Player owner) {
            if (n > 0) c.addCounterInternal(type, n, owner, true, null, AbilityKey.newMap());
        }

        private static int number(String s) {
            try { return s == null ? 0 : Integer.parseInt(s.trim()); } catch (NumberFormatException e) { return 0; }
        }

        private void log(String text) {
            lastText = text;
            game.getGameLog().add(GameLogEntryType.INFORMATION, "[Sandbox] " + text);
        }

        private String name(Player p) { return p == human ? "You" : p.getName(); }

        private Player playerOf(JsonObject msg, Player fallback) {
            String n = str(msg, "player");
            if (n.isEmpty() || n.equalsIgnoreCase("you") || n.equalsIgnoreCase("me")) return fallback;
            if (n.equalsIgnoreCase("dummy")) return dummy;
            for (Player p : game.getRegisteredPlayers()) if (p.getName().equalsIgnoreCase(n)) return p;
            return null;
        }
    }

    // ------------------------------------------------------------------ messages (Decider)

    /**
     * Decider.askRaw got {"type":"sandbox",...}. priorityOpen = the open decision is a priority question (the only time a
     * sandbox tool is applied). Returns true when the game changed (the priority must be asked again); false = nothing
     * changed (the client got an error message).
     */
    static boolean onMessage(Decider decider, Game game, JsonObject msg, boolean priorityOpen) {
        Practice pr = of(game);
        String op = str(msg, "op");
        if (pr == null) return reply(decider, op, "Sandbox tools are only available in Practice (goldfish) games");
        if (!priorityOpen) return reply(decider, op, "Sandbox tools work when you have priority; answer the open question first");
        String err;
        try {
            err = pr.apply(msg);
        } catch (RuntimeException e) {
            System.err.println("[sandbox] " + op + " failed: " + e);
            err = "That did not work: " + (e.getMessage() == null ? e.toString() : e.getMessage());
        }
        if (err != null) return reply(decider, op, err);
        JsonObject ok = new JsonObject();
        ok.addProperty("type", "sandbox");
        ok.addProperty("ok", true);
        ok.addProperty("op", op);
        ok.addProperty("text", pr.lastText);
        if (msg.has("ref")) ok.add("ref", msg.get("ref"));
        decider.send(ok);
        return true;
    }

    private static boolean reply(Decider decider, String op, String error) {
        JsonObject e = new JsonObject();
        e.addProperty("type", "sandbox");
        e.addProperty("ok", false);
        e.addProperty("op", op);
        e.addProperty("error", error);
        decider.send(e);
        return false;
    }

    // ------------------------------------------------------------------ card name autocomplete (AppServer)

    private static List<String[]> index;   // {key, name}, sorted by key

    /** GET /api/practice/cards?q=sol%20r&limit=12 -> {"ok":true,"names":["Sol Ring",...]} (prefix first, then word, then anywhere). */
    static synchronized JsonObject names(String q, int limit) {
        JsonObject o = new JsonObject();
        if (!LiveGame.forgeReady()) {
            o.addProperty("ok", false);
            o.addProperty("error", "the card database is still loading...");
            return o;
        }
        if (index == null) {
            List<String[]> all = new ArrayList<>();
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (PaperCard pc : FModel.getMagicDb().getCommonCards().getUniqueCards()) {
                String n = pc.getRules().getName();
                if (seen.add(n)) all.add(new String[] {CardLookup.key(n), n});
            }
            all.sort((a, b) -> a[0].compareTo(b[0]));
            index = all;
        }
        String k = CardLookup.key(q == null ? "" : q);
        int max = clamp(limit, 1, 50);
        JsonArray out = new JsonArray();
        if (!k.isEmpty()) {
            List<String> starts = new ArrayList<>(), words = new ArrayList<>(), inside = new ArrayList<>();
            for (String[] e : index) {
                if (e[0].startsWith(k)) starts.add(e[1]);
                else if (e[0].contains(" " + k)) words.add(e[1]);
                else if (k.length() >= 3 && e[0].contains(k)) inside.add(e[1]);
                if (starts.size() >= max) break;
            }
            starts.sort((a, b) -> a.length() != b.length() ? Integer.compare(a.length(), b.length()) : a.compareTo(b));
            for (List<String> l : List.of(starts, words, inside)) for (String n : l) if (out.size() < max) out.add(n);
        }
        o.addProperty("ok", true);
        o.addProperty("query", q == null ? "" : q);
        o.add("names", out);
        return o;
    }

    // ------------------------------------------------------------------ helpers

    static String str(JsonObject o, String f) {
        return o != null && o.has(f) && o.get(f).isJsonPrimitive() ? o.get(f).getAsString() : "";
    }

    static int num(JsonObject o, String f, int dflt) {
        try {
            return o != null && o.has(f) && o.get(f).isJsonPrimitive() ? (int) Math.round(o.get(f).getAsDouble()) : dflt;
        } catch (RuntimeException e) {
            return dflt;
        }
    }

    static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }

    private static String plural(int n, String w) { return n + " " + w + (n == 1 ? "" : "s"); }
}
