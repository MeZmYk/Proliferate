// mtg-ar bridge tests. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.BoardsQaTests.concede;
import static mtgar.bridge.BoardsQaTests.is;
import static mtgar.bridge.BoardsQaTests.many;
import static mtgar.bridge.BoardsQaTests.opt;
import static mtgar.bridge.BoardsQaTests.pick;
import static mtgar.bridge.BoardsQaTests.stackEmpty;
import static mtgar.bridge.BoardsQaTests.turn;

import java.io.OutputStream;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import com.google.common.eventbus.AllowConcurrentEvents;
import com.google.common.eventbus.Subscribe;
import com.google.gson.JsonObject;

import forge.ai.ability.ChangeZoneAi;
import forge.ai.simulation.FlatMonteCarloPicker;
import forge.game.Game;
import forge.game.GameRules;
import forge.game.GameType;
import forge.game.Match;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.event.GameEvent;
import forge.game.event.GameEventAddLog;
import forge.game.event.GameEventRandomLog;
import forge.game.event.GameEventSpellAbilityCast;
import forge.game.player.Player;
import forge.game.player.RegisteredPlayer;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * 0.3.3 (docs/checklist-0.3.3/F-small-items.md): what an AI chooses on small boards. Each fix also has the case where the play is right.
 *   aiVoteOwn         F-64  Council's Judgment, Trap the Trespassers: an AI doesn't vote for its own creature
 *   aiWipeAnyRival    F-65  a wipe is cast for any rival's board, not only the first rival's
 *   aiAttackWhom            an open rival at 3 life is finished off, and an open rival is attacked when the strongest is walled up
 *   aiSpreadSetting fb-0119 "AI attacks: Spread around" (Play setup) turns that on for the AI seats of its own game, rematch included, and no other
 *   aiCounterWhat           a counterspell is kept for what matters, and Hard and Hardest wait for more
 *   aiPactAndHaste          no Pact of Negation it can't pay for; Shallow Grave and Goryo's Vengeance in its own turn, before combat
 *   aiBlink        fb-0139  blink cards are played, and only for what gains something (Skyclave Apparition: with something to exile)
 *   aiOverload       Cyclonic Rift: overloaded against a big board, not spent on one small creature the turn before it could be
 *   aiFetchTaxSteal  fetches the land colour its hand needs, two steals take two things, Ghostly Prison before more creatures, a rescue saves all
 *   aiBlinkMore      blinks that repeat, that search in between or keep the creature away, and what other permanents add to a blink
 *   aiRampFirst      mana rocks and cost reducers before creatures early on, and not the first cards discarded
 *   aiTapAttacker    Icy Manipulator in your turn: your best attacker before it attacks
 *   aiComboFirst     the second half of a combo of the list comes before a bigger creature
 *   aiOpeningHands   opening hands are judged by the deck: colours, plays, the discard spell a reanimator needs
 *   aiKeepsAttackTax Ghostly Prison is not what the AI discards while a big attack threatens
 *   aiBlockEverywhere  fb-0155  the blocks of aiBlockTrade40 also in "Watch AI play it" and in Deck Lab's Test vs AI
 *   aiReanimatorStart  fb-0149  (named) prints the first turns of a reanimator deck
 *   aiBlockTogether         two creatures still block together when another attacker can't be blocked
 *   aiBlockTrade40          with 40 starting life a small deathtouch creature trades with a big attacker
 *   aiExileWipeAhead        exiling everything is kept while the AI has the best board and is safe
 *   aiMustPickRival   F-66  Flickerwisp takes a rival's permanent, not the AI's own
 *   aiKeepOne         F-67  Promise of Loyalty and its kind: not when the AI loses the most
 *   aiKeepOneTeam     F-67  the same in a Team battle, and Parallel Evolution: the teammate's cards count
 *   aiWipeAtX         fb-0072  Martial Coup and White Sun's Twilight are cast with X = 5 or more, before the mana goes elsewhere
 *   aiIndestructible  fb-0071  Mondrak gives up tokens for its indestructible counter: when it would die, or with spare mana
 *   logOtherWords     fb-0072  "Destroy all other creatures", not "nonisremembered creatures"
 *   aiGift            the AI casts Mind Spiral and draws three; the version with the gift isn't refused, nor the one without
 *   aiShieldWaits     F-70  Gideon's Sacrifice waits for damage that matters
 *   aiTeamPumpWaits   F-71  And They Shall Know No Fear waits for combat
 *   aiLifeForCards    F-72  Xantcha's draw stops at about 10 life
 *   aiTwoGames        F-74  two games at once don't share the AI's list and time limit
 *   aiProliferate           a proliferate that follows another effect is no reason to say no
 *   aiMoveCounter     F-75  Tidus moves a counter to the better creature
 *   aiDiceAmount      F-76  Clay Golem doesn't look up a die that isn't rolled yet
 */
final class AiChoiceTests {
    private AiChoiceTests() {}

    static final String[][] TESTS = {
        { "aiVoteOwn", "always" }, { "aiWipeAnyRival", "always" }, { "aiExileWipeAhead", "always" }, { "aiAttackWhom", "always" }, { "aiSpreadSetting", "always" }, { "aiCounterWhat", "always" }, { "aiPactAndHaste", "always" }, { "aiBlink", "always" }, { "aiOverload", "always" }, { "aiFetchTaxSteal", "always" }, { "aiBlinkMore", "always" }, { "aiRampFirst", "always" }, { "aiTapAttacker", "always" }, { "aiComboFirst", "always" }, { "aiOpeningHands", "always" }, { "aiKeepsAttackTax", "always" }, { "aiReanimatorStart", "named" }, { "aiBlockEverywhere", "always" }, { "aiBlockTogether", "always" }, { "aiBlockTrade40", "always" }, { "aiMustPickRival", "always" }, { "aiKeepOne", "always" },
        { "aiKeepOneTeam", "always" },
        { "aiWipeAtX", "always" },
        { "aiIndestructible", "always" },
        { "logOtherWords", "always" },
        { "aiGift", "always" },
        { "aiProliferate", "always" },
        { "aiShieldWaits", "always" }, { "aiTeamPumpWaits", "always" }, { "aiLifeForCards", "always" }, { "aiTwoGames", "always" },
        { "aiSkipsNote", "always" },
        { "aiMoveCounter", "always" }, { "aiDiceAmount", "always" },
    };

    static void run(String name) throws Exception {
        switch (name) {
            case "aiVoteOwn" -> voteOwn();
            case "aiWipeAnyRival" -> wipeAnyRival();
            case "aiExileWipeAhead" -> exileWipeAhead();
            case "aiAttackWhom" -> {   // this piece is off in the app (SmartAi.OFF); it must still do what it says
                forge.ai.SmartAi.test = (p, piece) -> true;
                try { attackWhom(); } finally { forge.ai.SmartAi.test = null; }
            }
            case "aiSpreadSetting" -> spreadSetting();
            case "aiCounterWhat" -> counterWhat();
            case "aiPactAndHaste" -> pactAndHaste();
            case "aiBlink" -> blink();
            case "aiOverload" -> overload();
            case "aiFetchTaxSteal" -> fetchTaxSteal();
            case "aiBlinkMore" -> blinkMore();
            case "aiRampFirst" -> rampFirst();
            case "aiTapAttacker" -> tapAttacker();
            case "aiComboFirst" -> comboFirst();
            case "aiOpeningHands" -> openingHands();
            case "aiKeepsAttackTax" -> keepsAttackTax();
            case "aiBlockEverywhere" -> {   // the trade is off in the app
                forge.ai.SmartAi.test = (p, piece) -> true;
                try { blockEverywhere(); } finally { forge.ai.SmartAi.test = null; }
            }
            case "aiReanimatorStart" -> reanimatorStart();
            case "aiBlockTogether" -> blockTogether();
            case "aiBlockTrade40" -> {   // off in the app too
                forge.ai.SmartAi.test = (p, piece) -> true;
                try { blockTrade40(); } finally { forge.ai.SmartAi.test = null; }
            }
            case "aiMustPickRival" -> mustPickRival();
            case "aiKeepOne" -> keepOne();
            case "aiKeepOneTeam" -> keepOneTeam();
            case "aiWipeAtX" -> wipeAtX();
            case "aiIndestructible" -> indestructible();
            case "logOtherWords" -> otherWords();
            case "aiGift" -> gift();
            case "aiProliferate" -> proliferate();
            case "aiShieldWaits" -> shieldWaits();
            case "aiTeamPumpWaits" -> teamPumpWaits();
            case "aiLifeForCards" -> lifeForCards();
            case "aiTwoGames" -> twoGames();
            case "aiSkipsNote" -> skipsNote();
            case "aiMoveCounter" -> moveCounter();
            case "aiDiceAmount" -> diceAmount();
            default -> throw new IllegalArgumentException("no such test " + name);
        }
    }

    // ------------------------------------------------------------------ helpers

    private static final String[] NAMES = { "You", "Opponent", "Third", "Fourth" };

    /** Everything that is wrong on the boards of one test: all of them are played before it fails. */
    static final class Findings {
        final List<String> bad = new ArrayList<>();
        void check(boolean ok, String what) { System.out.println("  " + (ok ? "ok   " : "BAD  ") + what); if (!ok) bad.add(what); }
        void done() { LiveTests.check(bad.isEmpty(), bad.size() + " wrong: " + String.join("; ", bad)); }
    }

    /** The human seat: plays its brain, leaves at turn `until`, and writes down what is cast, when, and at what. */
    static final class Seat extends BoardsQaTests.Bot {
        final List<String> log = java.util.Collections.synchronizedList(new ArrayList<>());
        volatile JsonObject seen;
        volatile Game game;

        Seat(int until, Function<JsonObject, JsonObject> brain) {
            super(d -> {
                try {
                    if (d.has("state") && turn(d) >= until) return concede();
                    return brain == null ? null : brain.apply(d);
                } catch (RuntimeException e) {
                    System.out.println("  the test's bot failed: " + e);
                    return concede();
                }
            });
        }

        @Override
        public synchronized JsonObject onMessage(JsonObject msg) {
            if (game == null && server != null) {
                Decider d = Decider.forChannel(server);
                Game g = d == null ? null : d.game();
                if (g != null) {
                    game = g;
                    g.subscribeToEvents(this);
                }
            }
            if ("decision".equals(ScriptPolicy.str(msg, "type")) && msg.has("state")) seen = msg.getAsJsonObject("state");
            java.util.function.Consumer<Game> now = ask;
            if (now != null && game != null && "decision".equals(ScriptPolicy.str(msg, "type")) && is(msg, "priority")) { ask = null; now.accept(game); }   // the game thread waits for this answer
            return super.onMessage(msg);
        }

        @Subscribe
        @AllowConcurrentEvents
        public void on(GameEvent e) {
            Game g = game;
            if (g == null) return;
            String when = "turn " + g.getPhaseHandler().getTurn() + " " + g.getPhaseHandler().getPhase();
            if (e instanceof GameEventSpellAbilityCast c) {
                Player p = g.getPhaseHandler().getPlayerTurn();
                SpellAbility top = g.getStack().isEmpty() ? null : g.getStack().peekAbility();   // the event comes right after it went on the stack
                Integer x = top == null || c.sa().getHostCard() == null || top.getHostCard().getId() != c.sa().getHostCard().getId() ? null : top.getXManaCostPaid();
                log.add("CAST " + c.si().getActivatingPlayer().getName() + " " + c.sa().getHostCard() + " -> " + c.targetDescription() + (x == null ? "" : " X=" + x + " paid with " + top.getPayingMana().size() + " mana")
                        + " @ " + when + " of " + (p == null ? "?" : p.getName()));
            } else if (e instanceof GameEventRandomLog r) for (String l : r.message().split("\r?\n")) log.add("RANDOM " + l);
            else if (e instanceof forge.game.event.GameEventAttackersDeclared a) a.attackersMap().asMap().forEach((who, with) -> { if (!with.isEmpty()) log.add("ATTACK " + a.player() + " -> " + who + ": " + with + " @ " + when); });
            else if (e instanceof GameEventAddLog a && a.message().contains("failed to target")) log.add("FAILED " + a.message());
        }

        List<String> cast(String who, String card) {
            List<String> out = new ArrayList<>();
            synchronized (log) { for (String l : log) if (l.startsWith("CAST " + who + " " + card)) out.add(l); }
            return out;
        }

        boolean has(String text) { synchronized (log) { for (String l : log) if (l.contains(text)) return true; } return false; }
        int on(String who, String card) { return BoardsQaTests.count(seen, who, "battlefield", card); }
        int life(String who) { return BoardsQaTests.player(seen, who).get("life").getAsInt(); }
    }

    /** Your first main phase on turn 1, life 30, empty hands, twelve Wastes per library; each line replaces its default. */
    static Seat board(int players, int until, Function<JsonObject, JsonObject> brain, String... lines) throws Exception {
        return board(players, until, brain, null, lines);
    }

    private static Seat board(int players, int until, Function<JsonObject, JsonObject> brain, Formats.Spec spec, String... lines) throws Exception {
        List<String> b = new ArrayList<>(List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true"));
        for (int i = 0; i < players; i++) {
            b.add("p" + i + "life=30");
            b.add("p" + i + "hand=");
            b.add("p" + i + "library=" + many("Wastes", 12));
        }
        for (String l : lines) { String k = l.substring(0, l.indexOf('=') + 1); b.removeIf(x -> x.startsWith(k)); b.add(l); }
        Seat you = new Seat(until, brain);
        BoardsQaTests.S[] seats = new BoardsQaTests.S[players];
        for (int i = 0; i < players; i++) seats[i] = new BoardsQaTests.S(NAMES[i], i == 0 ? you : null);
        System.out.println("  -- " + String.join(" | ", lines));
        java.util.concurrent.CompletableFuture<JsonObject> done = new java.util.concurrent.CompletableFuture<>();
        Thread t = new Thread(() -> {
            try { done.complete(style != null ? playStyle(b, players, you, style) : spec == null ? BoardsQaTests.play(b, 90, seats) : playSpec(b, you, spec)); }
            catch (Throwable e) { done.completeExceptionally(e); }
        }, "choice-game");
        t.setDaemon(true);
        t.start();
        done.get(150, java.util.concurrent.TimeUnit.SECONDS);
        synchronized (you.log) { for (String l : you.log) System.out.println("     " + l); }
        LiveTests.check(you.seen != null, "the board was played");
        return you;
    }

    /** Asks the engine something the first time you may act on the next board (the questions before that come before the board is laid out). */
    static volatile java.util.function.Consumer<Game> ask;

    /** The AI styles and settings of the next boards, or null: Default. */
    private static volatile AiStyles.Setup style;

    private static JsonObject playStyle(List<String> board, int players, Seat you, AiStyles.Setup setup) throws Exception {
        QueueChannel[] pair = QueueChannel.pair();
        LiveTests.runClient(pair[1], you);
        you.server = pair[0];
        List<LiveGame.Seat> seats = new ArrayList<>();
        for (int i = 0; i < players; i++) seats.add(new LiveGame.Seat(NAMES[i], i % 2 == 0 ? "mono-green.dck" : "mono-red.dck", i == 0 ? pair[0] : null));
        return LiveGame.play(LiveTests.decksDir(), seats, 42, board, GameType.Constructed, 0, 90, Shortcuts.Options.OFF, setup);
    }

    /** You and Opponent against Third and Fourth. */
    private static final Formats.Spec TEAM = new Formats.Spec("constructed", "team", 0, "random", "random");

    private static JsonObject playSpec(List<String> board, Seat you, Formats.Spec spec) throws Exception {
        List<LiveGame.Seat> seats = new ArrayList<>();
        for (int i = 0; i < NAMES.length; i++) {
            Channel ch = null;
            if (i == 0) {
                QueueChannel[] pair = QueueChannel.pair();
                LiveTests.runClient(pair[1], you);
                you.server = pair[0];
                ch = pair[0];
            }
            forge.deck.Deck d = forge.deck.io.DeckSerializer.fromFile(LiveGame.deckFile(LiveTests.decksDir(), i % 2 == 0 ? "mono-green.dck" : "mono-red.dck"));
            seats.add(new LiveGame.Seat(NAMES[i], d.getName(), ch, d));
        }
        return LiveGame.play(".", seats, 42, board, GameType.Constructed, 0, 90, Shortcuts.Options.OFF, AiStyles.Setup.NONE, spec);
    }

    /** Casts the card once at the first empty-stack priority; every other question gets the default answer. */
    private static Function<JsonObject, JsonObject> castOnce(String card) {
        boolean[] done = { false };
        return d -> {
            if (!done[0] && is(d, "priority") && stackEmpty(d) && opt(d, "Cast " + card) >= 0) { done[0] = true; return pick(d, opt(d, "Cast " + card)); }
            return null;
        };
    }

    /** Attacks with everything on turn 1. */
    private static Function<JsonObject, JsonObject> attackAll() {
        return d -> {
            if (!is(d, "attack") || turn(d) != 1) return null;
            int n = d.has("options") ? d.getAsJsonArray("options").size() : 0;
            int[] all = new int[n];
            for (int i = 0; i < n; i++) all[i] = i;
            return pick(d, all);
        };
    }

    // ------------------------------------------------------------------ F-64

    private static void voteOwn() throws Exception {
        Findings f = new Findings();
        String[] four = { "p0battlefield=" + many("Plains", 3) + ";" + many("Island", 3), "p1battlefield=Serra Angel", "p2battlefield=Grizzly Bears", "p3battlefield=Colossal Dreadmaw" };
        String[] own = { "Serra Angel", "Grizzly Bears", "Colossal Dreadmaw" };
        for (String card : new String[] { "Council's Judgment", "Trap the Trespassers" }) {
            Seat you = board(4, 2, castOnce(card), "p0hand=" + card, four[0], four[1], four[2], four[3]);
            for (int i = 1; i < 4; i++) {
                f.check(you.has("RANDOM " + NAMES[i] + " "), card + ": " + NAMES[i] + " voted");
                String mine = own[i - 1], who = NAMES[i];
                boolean self;
                synchronized (you.log) { self = you.log.stream().anyMatch(l -> l.startsWith("RANDOM " + who + " ") && l.contains(mine)); }
                f.check(!self, card + ": " + who + " doesn't vote for its own " + mine);
            }
        }
        // nobody else's card to vote for: it joins your vote, so it loses one creature and not two
        Seat alone = board(2, 2, castOnce("Council's Judgment"), "p0hand=Council's Judgment", four[0], "p1battlefield=Serra Angel;Grizzly Bears;Hill Giant");
        f.check(alone.on("Opponent", "Serra Angel") + alone.on("Opponent", "Grizzly Bears") + alone.on("Opponent", "Hill Giant") == 2, "1v1: one creature is exiled, not two");
        // right: its own Council's Judgment takes your best permanent
        Seat ai = board(2, 3, null, "p1hand=Council's Judgment", "p1battlefield=" + many("Plains", 3) + ";Colossal Dreadmaw", "p0battlefield=Island;Serra Angel;Ornithopter");
        f.check(!ai.cast("Opponent", "Council's Judgment").isEmpty() && ai.on("You", "Serra Angel") == 0, "the AI's own Council's Judgment still exiles your Serra Angel");
        f.done();
    }

    // ------------------------------------------------------------------ F-65

    private static final String WRATH = "p1hand=Wrath of God", PLAINS = "p1battlefield=" + many("Plains", 4);
    private static String maws(int n) { return many("Colossal Dreadmaw", n); }

    /** 0.3.4: "the AI never casts these cards" doesn't name cards it plays now (Flicker, a spell; Conjurer's Closet, a trigger; Vampiric Tutor). */
    private static void skipsNote() {
        forge.deck.Deck d = new forge.deck.Deck("skips");
        for (String n : List.of("Flicker", "Displace", "Conjurer's Closet", "Vampiric Tutor", "Beast Within", "Toxic Deluge", "Sol Ring"))
            d.getMain().add(forge.model.FModel.getMagicDb().getCommonCards().getCard(n));
        String got = TesterServer.aiSkips(d).toString();
        System.out.println("  never cast: " + got);
        LiveTests.check(got.equals("[\"Beast Within\",\"Toxic Deluge\"]"), "only what it really never casts: " + got);
    }

    /** Whom an AI attacks: what the attack does there counts, not only who has the biggest board. */
    private static void attackWhom() throws Exception {
        Findings f = new Findings();
        String own = "p1battlefield=" + many("Hill Giant", 3), wall = "battlefield=" + maws(3);
        Seat a = board(4, 3, null, own, "p0" + wall, "p2" + wall, "p3life=3", "p3battlefield=Wastes");
        f.check(a.has("ATTACK Opponent -> Fourth"), "Fourth has 3 life and no creatures: finished off");
        Seat b = board(4, 3, null, own, "p0" + wall, "p2" + wall, "p3battlefield=Wastes");
        f.check(b.has("ATTACK Opponent -> Fourth"), "You and Third are walled up: the open Fourth is attacked");
        Seat c = board(4, 3, null, "p1battlefield=" + maws(4), "p0battlefield=Wastes", "p2battlefield=Grizzly Bears", "p3battlefield=" + many("Hill Giant", 5));
        f.check(c.has("ATTACK Opponent -> Fourth"), "Dreadmaws beat everything: the strongest rival is attacked, not the weakest");
        f.done();
    }

    /** You and Third are walled up, Fourth is open: only an AI that looks at what its attack does goes there. SmartAi.test stays null. */
    private static Seat openFourth(boolean spread) throws Exception {
        String wall = "battlefield=" + maws(3);
        style = new AiStyles.Setup(java.util.Map.of(), 0, true, false, spread);
        boolean[] on = new boolean[2];
        ask = g -> {   // the game's thread waits for You: the board can be copied, as the AI's look-ahead does
            on[0] = forge.ai.SmartAi.on(g.getPlayers().get(1), forge.ai.SmartAi.TARGET);
            on[1] = forge.ai.SmartAi.on(new forge.ai.simulation.GameCopier(g).makeCopy().getPlayers().get(1), forge.ai.SmartAi.TARGET);
        };
        try {
            Seat s = board(4, 3, null, "p1battlefield=" + many("Hill Giant", 3), "p0" + wall, "p2" + wall, "p3battlefield=Wastes");
            LiveTests.check(ask == null && on[0] == spread && on[1] == spread, "the piece is " + (spread ? "on" : "off") + " in the game and in a look-ahead copy: " + on[0] + ", " + on[1]);
            return s;
        } finally { style = null; ask = null; }
    }

    /** Its first attack, on turn 2, while both walls stand. */
    private static boolean goesFourth(Seat s) {
        synchronized (s.log) { return s.log.stream().anyMatch(l -> l.startsWith("ATTACK Opponent -> Fourth") && l.contains("@ turn 2 ")); }
    }

    /** One app with one game from the real start message, joined by You. */
    private static final class Table implements AutoCloseable {
        final AppServer app;
        final WebSocketClientChannel you;
        JsonObject open;   // the question that waits

        Table(java.io.File decks, int rivals, String more) throws Exception {
            app = new AppServer(decks, LiveTests.bridge.resolve("web"), OnlineTests.freePort());
            app.prefs = null;
            app.value.setRecords(null);
            List<String> opps = new ArrayList<>();
            for (int i = 1; i <= rivals; i++) opps.add("{'name':'" + NAMES[i] + "','deck':{'random':true}}");
            JsonObject ok = app.start(OnlineTests.obj("{'format':'commander','you':{'deck':{'file':'example.txt'}},'opponents':[" + String.join(",", opps) + "],'seed':5" + more + "}"));
            LiveTests.check(ok.get("ok").getAsBoolean(), "started: " + ok);
            you = new WebSocketClientChannel(ok.get("ws").getAsString(), 1);
        }

        /** The game of the next question. */
        Game game() throws Exception {
            for (JsonObject m; (m = you.receive()) != null; ) if ("decision".equals(ScriptPolicy.str(m, "type"))) {
                open = m;
                return Decider.forChannel((Channel) AiStyleTests.field(AiStyleTests.field(app, "game"), "human")).game();
            }
            throw new AssertionError("the game ended without a question");
        }

        /** You concede, and the same table plays again. */
        Game rematch() throws Exception {
            JsonObject c = concede();
            c.add("seq", open.get("seq"));
            you.send(c);
            for (JsonObject m; (m = you.receive()) != null; ) if ("waiting".equals(ScriptPolicy.str(m, "type"))) {
                you.send(BoardsQaTests.j("{'type':'newGame'}"));
                return game();
            }
            throw new AssertionError("no rematch was offered");
        }

        @Override public void close() { you.close(); app.stop("test: done"); }
    }

    /** How many AI seats have the piece on. */
    private static int spreading(Game g, int rivals) {
        int ais = 0, on = 0;
        for (Player p : g.getRegisteredPlayers()) if (p.getController().isAI()) { ais++; if (forge.ai.SmartAi.on(p, forge.ai.SmartAi.TARGET)) on++; }
        LiveTests.check(ais == rivals, rivals + " AI seats: " + ais);
        return on;
    }

    private static void spreadSetting() throws Exception {
        LiveTests.check(forge.ai.SmartAi.test == null, "the app's own switches");
        Findings f = new Findings();
        f.check(goesFourth(openFourth(true)), "Spread around: the open Fourth is attacked");
        f.check(!goesFourth(openFourth(false)), "without it: not, as before");
        java.nio.file.Path decks = java.nio.file.Files.createTempDirectory("ai-spread").resolve("my-decks");
        java.nio.file.Files.createDirectories(decks);
        java.nio.file.Files.copy(LiveTests.bridge.resolve("../my-decks/example-mutant-menace.txt"), decks.resolve("example.txt"));
        try (Table with = new Table(decks.toFile(), 2, ",'spreadAttacks':true"); Table without = new Table(decks.toFile(), 2, ""); Table duel = new Table(decks.toFile(), 1, ",'spreadAttacks':true")) {
            Game a = with.game(), b = without.game(), c = duel.game();   // all three are running
            f.check(spreading(a, 2) == 2, "started with it: on for both AIs");
            f.check(spreading(b, 2) == 0, "started without it, at the same time: off");
            f.check(spreading(c, 1) == 0, "one opponent: nothing to spread, off");
            Game again = with.rematch();
            f.check(again != a && spreading(again, 2) == 2, "the rematch keeps it");
        }
        f.done();
    }

    /** Casts the card once, at the creature of that name. */
    private static Function<JsonObject, JsonObject> castAt(String card, String at) {
        Function<JsonObject, JsonObject> once = castOnce(card);
        return d -> is(d, "target") && opt(d, at) >= 0 ? pick(d, opt(d, at)) : once.apply(d);
    }

    /** Whether the AI's Counterspell answers this card; `level` null = Default. */
    private static boolean counters(String level, int players, Function<JsonObject, JsonObject> brain, String card, String lands, String... more) throws Exception {
        List<String> b = new ArrayList<>(List.of("p0hand=" + card, "p0battlefield=" + lands, "p1hand=Counterspell"));
        b.addAll(List.of(more));
        style = level == null ? null : new AiStyles.Setup(java.util.Map.of("Opponent", level), 0, true);
        try { return !board(players, 2, brain, b.toArray(new String[0])).cast("Opponent", "Counterspell").isEmpty(); }
        finally { style = null; }
    }

    private static void counterWhat() throws Exception {
        Findings f = new Findings();
        String isles = "p1battlefield=Island;Island", green = many("Forest", 6), black = many("Swamp", 3), white = many("Plains", 4);
        f.check(!counters(null, 2, castOnce("Trained Armodon"), "Trained Armodon", green, isles), "a plain 3/3 for three goes by");
        f.check(counters(null, 2, castOnce("Colossal Dreadmaw"), "Colossal Dreadmaw", green, isles), "a Colossal Dreadmaw is countered");
        f.check(counters("Hard", 2, castOnce("Colossal Dreadmaw"), "Colossal Dreadmaw", green, isles), "Hard counters the Dreadmaw too");
        f.check(!counters("Hardest", 2, castOnce("Colossal Dreadmaw"), "Colossal Dreadmaw", green, isles), "Hardest waits for more than a Dreadmaw");
        String maw = isles + ";" + maws(2);
        f.check(counters("Hardest", 2, castOnce("Wrath of God"), "Wrath of God", white, maw), "Hardest counters Wrath of God when it has two Dreadmaws");
        f.check(!counters("Hardest", 2, castOnce("Wrath of God"), "Wrath of God", white + ";" + maws(1), isles), "but not when it has no creatures");
        String third = "p2battlefield=Serra Angel";
        f.check(counters(null, 3, castAt("Murder", "Colossal Dreadmaw"), "Murder", black, isles + ";" + maws(1), third), "Murder on its Dreadmaw is countered");
        f.check(!counters(null, 3, castAt("Murder", "Serra Angel"), "Murder", black, isles + ";" + maws(1), third), "Murder on somebody else's Serra Angel is not");
        f.done();
    }

    private static void pactAndHaste() throws Exception {
        Findings f = new Findings();
        String pact = "p1hand=Pact of Negation", green = "p0battlefield=" + many("Forest", 6), maw = "p0hand=Colossal Dreadmaw";
        Seat a = board(2, 4, castOnce("Colossal Dreadmaw"), pact, "p1battlefield=Island;" + many("Mountain", 5), green, maw);
        f.check(a.cast("Opponent", "Pact").isEmpty(), "six lands but only one Island: no Pact of Negation");
        Seat b = board(2, 4, castOnce("Colossal Dreadmaw"), pact, "p1battlefield=Island;Island;" + many("Mountain", 4), green, maw);
        f.check(!b.cast("Opponent", "Pact").isEmpty(), "two Islands and four Mountains: Pact of Negation is cast");
        for (String card : new String[] { "Shallow Grave", "Goryo's Vengeance" }) {
            Seat c = board(2, 3, null, "p1hand=" + card, "p1battlefield=" + many("Swamp", 3), "p1graveyard=Griselbrand");
            f.check(c.has("CAST Opponent " + card) && c.has("ATTACK Opponent -> You: [Griselbrand"), card + " in its own turn: Griselbrand attacks");
        }
        f.done();
    }

    private static void blink() throws Exception {
        Findings f = new Findings();
        String isles = "p1battlefield=" + many("Island", 6), plains = "p1battlefield=" + many("Plains", 3);
        Seat a = board(2, 4, null, "p1hand=Ghostly Flicker", isles + ";Mulldrifter;Cloudkin Seer;Grizzly Bears");
        List<String> cast = a.cast("Opponent", "Ghostly Flicker");
        f.check(cast.size() == 1 && cast.get(0).contains("Mulldrifter") && cast.get(0).contains("Cloudkin Seer"), "Ghostly Flicker on the two that draw cards: " + cast);
        Seat b = board(2, 4, null, "p1hand=Displace;Flicker of Fate", isles + ";Plains;Grizzly Bears;Hill Giant");
        f.check(b.cast("Opponent", "Displace").isEmpty() && b.cast("Opponent", "Flicker of Fate").isEmpty(), "nothing to gain from Bears and a Giant: both are kept");
        Seat c = board(2, 4, null, "p1hand=Conjurer's Closet", isles + ";Mulldrifter");
        f.check(!c.cast("Opponent", "Conjurer's Closet").isEmpty() && c.has("CAST Opponent Conjurer's Closet") && c.has("-> [Mulldrifter"), "Conjurer's Closet is cast and blinks Mulldrifter");
        Seat d = board(2, 4, null, "p1hand=Flicker", plains + ";Skyclave Apparition", "p0battlefield=Forest");
        f.check(d.cast("Opponent", "Flicker").isEmpty(), "Skyclave Apparition with nothing to exile: Flicker is kept");
        Seat e = board(2, 4, null, "p1hand=Flicker", plains + ";Skyclave Apparition", "p0battlefield=Forest;Hill Giant");
        f.check(!e.cast("Opponent", "Flicker").isEmpty() && e.on("You", "Hill Giant") == 0, "with a Hill Giant to exile it is cast, and the Giant is gone");
        f.done();
    }

    private static void overload() throws Exception {
        Findings f = new Findings();
        String rift = "Cyclonic Rift", isles = "p1battlefield=" + many("Island", 8), big = "p0battlefield=Forest;Sol Ring;" + maws(3);
        Seat a = board(2, 3, null, "p1life=30", "p1hand=" + rift, isles, big);
        f.check(a.cast("Opponent", rift).size() == 1 && a.on("You", "Colossal Dreadmaw") == 0, "eight Islands and three Dreadmaws against it: overloaded: " + a.cast("Opponent", rift));
        Seat b = board(2, 3, attackAll(), "p1life=16", "p1hand=" + rift, isles, big);
        f.check(b.on("You", "Colossal Dreadmaw") == 0 && b.life("Opponent") > 0, "three Dreadmaws attack for the win at 16 life: overloaded, and it lives: " + b.cast("Opponent", rift));
        Seat c = board(2, 3, null, "p1life=30", "p1hand=" + rift, isles, "p0battlefield=Forest;Grizzly Bears");
        f.check(c.cast("Opponent", rift).stream().noneMatch(l -> l.contains("turn 2")) || c.on("You", "Grizzly Bears") == 1, "one Bear isn't worth seven mana: " + c.cast("Opponent", rift));
        Seat d = board(2, 3, null, "p1life=20", "p1hand=Winds of Abandon", "p1battlefield=" + many("Plains", 6) + ";Grizzly Bears", "p0battlefield=Forest;" + maws(3));
        f.check(d.on("You", "Colossal Dreadmaw") == 0 && d.on("Opponent", "Grizzly Bears") == 1, "Winds of Abandon with six Plains: all three Dreadmaws: " + d.cast("Opponent", "Winds of Abandon"));
        Seat e = board(2, 3, null, "p1life=20", "p1hand=Damn", "p1battlefield=" + many("Plains", 6) + ";" + maws(3), "p0battlefield=Forest;Grizzly Bears;Hill Giant");
        f.check(e.on("Opponent", "Colossal Dreadmaw") == 3, "Damn isn't overloaded over its own three Dreadmaws: " + e.cast("Opponent", "Damn"));
        f.done();
    }

    private static void fetchTaxSteal() throws Exception {
        Findings f = new Findings();
        String deck = "p1library=" + many("Island;Swamp;Mountain;Plains", 6);
        Seat a = board(2, 3, null, "p1hand=Hill Giant", "p1battlefield=Forest;Forest;Forest;Evolving Wilds", deck);
        f.check(a.on("Opponent", "Mountain") >= 1 && a.on("Opponent", "Island") == 0, "Evolving Wilds with a red card in hand: a Mountain: " + a.log);
        Seat b = board(2, 2, null, "p1hand=Agent of Treachery", "p1battlefield=Panharmonicon;" + many("Island", 7), "p0battlefield=Forest;Colossal Dreadmaw;Serra Angel;Hill Giant");
        f.check(b.on("Opponent", "Colossal Dreadmaw") + b.on("Opponent", "Serra Angel") + b.on("Opponent", "Hill Giant") >= 2, "Agent of Treachery with Panharmonicon takes two creatures: " + b.cast("Opponent", "Agent of Treachery"));
        Seat c = board(2, 2, null, "p1life=20", "p1hand=Ghostly Prison;Hill Giant", "p1battlefield=Plains;Plains;Plains;Mountain", "p0battlefield=Forest;" + many("Hill Giant", 5));
        f.check(!c.cast("Opponent", "Ghostly Prison").isEmpty() && c.cast("Opponent", "Hill Giant").isEmpty(), "five Hill Giants against it: Ghostly Prison before its own Hill Giant: " + c.log);
        Seat d = board(2, 2, castOnce("Day of Judgment"), "p1hand=Eerie Interlude", "p1battlefield=Plains;Plains;Plains;" + maws(3), "p0hand=Day of Judgment", "p0battlefield=" + many("Plains", 4));
        f.check(d.on("Opponent", "Colossal Dreadmaw") == 3, "Eerie Interlude in answer to Day of Judgment saves all three Dreadmaws: " + d.cast("Opponent", "Eerie Interlude"));
        Seat e = board(2, 1, castOnce("Day of Judgment"), "p1hand=Ephemerate", "p1battlefield=Plains;" + maws(1), "p0hand=Day of Judgment", "p0battlefield=" + many("Plains", 4));
        f.check(e.cast("Opponent", "Ephemerate").isEmpty(), "Ephemerate can't save from Day of Judgment, it is kept: " + e.cast("Opponent", "Ephemerate"));
        Seat g = board(2, 1, castAt("Doom Blade", "Colossal Dreadmaw"), "p1hand=Ephemerate", "p1battlefield=Plains;" + maws(1), "p0hand=Doom Blade", "p0battlefield=Swamp;Swamp");
        f.check(g.on("Opponent", "Colossal Dreadmaw") == 1, "it does save the Dreadmaw from Doom Blade");
        f.done();
    }

    private static void blinkMore() throws Exception {
        Findings f = new Findings();
        String isles = "p1battlefield=" + many("Island", 6);
        Seat a = board(2, 3, null, "p1hand=", isles + ";Voyager Staff;Mulldrifter");
        f.check(!a.cast("Opponent", "Voyager Staff").isEmpty() && a.has("-> [Mulldrifter"), "Voyager Staff on Mulldrifter: " + a.log);
        Seat b = board(2, 3, null, "p1hand=Deadeye Navigator", isles + ";Island;Island;Grizzly Bears;Mulldrifter");
        f.check(b.log.stream().filter(l -> l.contains("Mulldrifter") && l.startsWith("CAST")).count() >= 1, "Deadeye Navigator pairs with Mulldrifter and blinks it: " + b.log);
        Seat c = board(2, 3, null, "p1hand=", "p1battlefield=" + many("Wastes", 7) + ";Eldrazi Displacer;Mulldrifter");
        f.check(!c.cast("Opponent", "Eldrazi Displacer").isEmpty(), "Eldrazi Displacer blinks Mulldrifter: " + c.log);
        Seat d = board(2, 3, null, "p1hand=", isles + ";Mulldrifter;Storm Crow|Id:900;Sword of Hearth and Home|AttachedTo:900");
        f.check(d.has("Sword of Hearth and Home") && d.has("-> [Mulldrifter"), "Sword of Hearth and Home blinks Mulldrifter: " + d.log);
        Seat e = board(2, 3, null, "p1life=10", "p1hand=Lumbering Battlement", "p1battlefield=" + many("Plains", 5) + ";Serra Angel;Hill Giant", "p0battlefield=Forest;" + maws(2));
        f.check(e.on("Opponent", "Serra Angel") == 1 && e.on("Opponent", "Hill Giant") == 1, "Lumbering Battlement leaves the blockers in play at 10 life: " + e.log);
        Seat g = board(2, 3, null, "p1hand=Cloudshift", "p1battlefield=Plains;Preston, the Vanisher;Serra Angel");
        f.check(!g.cast("Opponent", "Cloudshift").isEmpty(), "Cloudshift on Serra Angel with Preston, who copies it: " + g.log);
        Seat h = board(2, 3, null, "p1hand=", isles + ";Conjurer's Closet;Conjurer's Closet;Mulldrifter;Cloudkin Seer");
        f.check(h.has("-> [Mulldrifter") && h.has("-> [Cloudkin Seer"), "two Closets blink two different creatures: " + h.log);
        // the trigger goes to an empty stack: the AI looked at a stack item that wasn't there and the whole game stopped
        Seat s = board(2, 3, null, "p1hand=Felidar Guardian", "p1battlefield=" + many("Plains", 4) + ";Saheeli Rai|Counters:LOYALTY=3");
        f.check(!s.cast("Opponent", "Felidar Guardian").isEmpty() && s.has("-> [Saheeli Rai"), "Felidar Guardian enters next to Saheeli Rai and blinks her: " + s.log);
        f.done();
    }

    private static void rampFirst() throws Exception {
        Findings f = new Findings();
        for (String rock : new String[] { "Arcane Signet", "Mind Stone" }) {
            Seat a = board(2, 2, null, "p1life=40", "p0life=40", "p1hand=" + rock + ";Grizzly Bears;Hill Giant", "p1battlefield=Forest;Mountain", "p1library=" + many("Wastes", 12));
            f.check(a.cast("Opponent", rock).stream().anyMatch(l -> l.contains("turn 2 ")), rock + " before Grizzly Bears on turn two: " + a.log);
        }
        Seat b = board(2, 2, null, "p1life=40", "p0life=40", "p1hand=Emerald Medallion;Grizzly Bears;Hill Giant", "p1battlefield=Forest;Mountain");
        f.check(b.cast("Opponent", "Emerald Medallion").stream().anyMatch(l -> l.contains("turn 2 ")), "Emerald Medallion before Grizzly Bears: " + b.log);
        f.done();
    }

    private static void tapAttacker() throws Exception {
        Findings f = new Findings();
        String icy = "Icy Manipulator";
        Seat a = board(2, 2, null, "p1life=20", "p1battlefield=Icy Manipulator;Wastes", "p0battlefield=Forest;Colossal Dreadmaw;Grizzly Bears");
        f.check(a.cast("Opponent", icy).stream().anyMatch(l -> l.contains("Dreadmaw") && l.contains("turn 1 ")), "Icy Manipulator taps the Dreadmaw before it attacks: " + a.cast("Opponent", icy));
        Seat b = board(3, 2, null, "p1life=20", "p1battlefield=Icy Manipulator;Wastes", "p0battlefield=Forest;Colossal Dreadmaw;Grizzly Bears", "p2battlefield=Forest;Darksteel Colossus;Serra Angel");
        f.check(b.cast("Opponent", icy).stream().filter(l -> l.contains("turn 1 ")).allMatch(l -> l.contains("Dreadmaw")) && b.has("-> [Colossal Dreadmaw"),
                "and not the third player's Darksteel Colossus, whose turn it isn't: " + b.cast("Opponent", icy));
        f.done();
    }

    private static void comboFirst() throws Exception {
        Findings f = new Findings();
        Seat a = board(2, 2, null, "p1life=30", "p1hand=Colossal Dreadmaw;Sanguine Bond", "p1battlefield=Exquisite Blood;" + many("Swamp", 4) + ";Forest;Forest", "p0battlefield=Forest;Grizzly Bears");
        List<String> bond = a.cast("Opponent", "Sanguine Bond");
        f.check(!bond.isEmpty() && a.cast("Opponent", "Colossal Dreadmaw").isEmpty(), "Sanguine Bond to its Exquisite Blood before a Dreadmaw: " + a.log);
        f.done();
    }

    /** Whether the AI ("Opponent") keeps these seven cards with this library, then Forge's plain rule, which doesn't look at the deck. */
    private static boolean[] keeps(String hand, String library) throws Exception {
        boolean[] out = new boolean[2];
        String[] failed = { "not asked" };
        ask = g -> {
            try {
                Player ai = g.getPlayers().stream().filter(p -> p.getName().equals("Opponent")).findFirst().orElseThrow();
                out[0] = ai.getController().mulliganKeepHand(ai, 0);
                out[1] = !forge.ai.ComputerUtil.wantMulligan(ai, 0);
                failed[0] = null;
            } catch (RuntimeException e) { failed[0] = String.valueOf(e); }
        };
        try { board(2, 1, null, "p1hand=" + hand, "p1library=" + library); } finally { ask = null; }
        LiveTests.check(failed[0] == null, "the hand was judged: " + failed[0]);
        return out;
    }

    private static void openingHands() throws Exception {
        Findings f = new Findings();
        String green = many("Forest", 14) + ";" + many("Grizzly Bears", 8) + ";" + many("Llanowar Elves", 8) + ";" + many("Colossal Dreadmaw", 3);
        String twoColours = many("Forest", 13) + ";Mountain;Mountain;" + many("Grizzly Bears", 9) + ";" + many("Lightning Bolt", 9);
        String grave = many("Swamp", 14) + ";" + many("Reanimate", 3) + ";" + many("Exhume", 3) + ";" + many("Colossal Dreadmaw", 6) + ";" + many("Faithless Looting", 3) + ";" + many("Mountain", 3);
        Object[][] hands = {
            { true, "three lands and three plays", "Forest;Forest;Forest;Grizzly Bears;Llanowar Elves;Grizzly Bears;Colossal Dreadmaw", green },
            { false, "one land", "Forest;Grizzly Bears;Grizzly Bears;Colossal Dreadmaw;Grizzly Bears;Colossal Dreadmaw;Grizzly Bears", green },
            { false, "six lands", many("Forest", 6) + ";Grizzly Bears", green },
            { false, "two lands and five cards that cost six", "Forest;Forest;" + many("Colossal Dreadmaw", 5), green },
            { false, "two Mountains and five Serra Angels, in a deck without a Plains", "Mountain;Mountain;" + many("Serra Angel", 5), twoColours },
            { true, "Reanimate, a big creature and a way to discard it", "Swamp;Mountain;Reanimate;Colossal Dreadmaw;Faithless Looting;Colossal Dreadmaw;Swamp", grave },
            { true, "the same with one spell the deck can cast", "Swamp;Swamp;Swamp;Exhume;" + many("Colossal Dreadmaw", 3), grave },
            { false, "big creatures and nothing that brings them into play", "Swamp;Swamp;Swamp;" + many("Colossal Dreadmaw", 4), grave },
        };
        for (Object[] h : hands) {
            boolean[] k = keeps((String) h[2], (String) h[3]);
            f.check(k[0] == (boolean) h[0], h[1] + ": " + (k[0] ? "kept" : "sent back") + " (Forge's plain rule: " + (k[1] ? "kept" : "sent back") + ")");
        }
        f.done();
    }

    private static void keepsAttackTax() throws Exception {
        Findings f = new Findings();
        String hand = "p1hand=Ghostly Prison;Hill Giant;Grizzly Bears;Grizzly Bears", own = "p1battlefield=Plains;Forest", rot = "p0hand=Mind Rot", lands = "Swamp;Swamp;Swamp";
        Seat a = board(2, 2, castAt("Mind Rot", "Opponent"), "p1life=20", hand, own, rot, "p0battlefield=" + lands + ";" + many("Hill Giant", 5));
        f.check(!a.cast("You", "Mind Rot").isEmpty() && BoardsQaTests.count(a.seen, "Opponent", "graveyard", "Ghostly Prison") == 0, "five Hill Giants against it: Mind Rot doesn't take Ghostly Prison");
        f.check(BoardsQaTests.count(a.seen, "Opponent", "graveyard", "Hill Giant") == 1, "it discards the Hill Giant instead");
        Seat b = board(2, 2, castAt("Mind Rot", "Opponent"), "p1life=20", "p1hand=Ghostly Prison;Ghostly Prison;Grizzly Bears", own, rot, "p0battlefield=" + lands + ";" + many("Hill Giant", 5));
        f.check(BoardsQaTests.count(b.seen, "Opponent", "graveyard", "Ghostly Prison") == 1 && BoardsQaTests.count(b.seen, "Opponent", "graveyard", "Grizzly Bears") == 1,
                "two Prisons and a Bear: it still discards two cards, one Prison and the Bear");
        f.done();
    }

    /**
     * "Typhoid Rats trade with a big attacker at 40 life", at the tables the app builds for "Watch AI play it" and for Deck Lab's
     * Test vs AI: nobody is asked anything there. Juggernaut must attack; when the Rats block, a creature of theirs dies,
     * and Bastion of Remembrance takes the attacker's last life. More creatures than the AI has: no trade by chance.
     */
    private static void blockEverywhere() throws Exception {
        Findings f = new Findings();
        List<String> b = List.of("turn=1", "activeplayer=p0", "activephase=MAIN1", "removesummoningsickness=true", "p0life=1", "p1life=40", "p0hand=", "p1hand=",
                "p0library=" + many("Wastes", 12), "p1library=" + many("Wastes", 12), "p0battlefield=Juggernaut;Wall of Wood;Wall of Wood", "p1battlefield=Typhoid Rats;Bastion of Remembrance");
        for (boolean watched : new boolean[] { true, false }) {
            QueueChannel[] pair = QueueChannel.pair();
            if (watched) {
                WatchMode.register(pair[0]).apply(com.google.gson.JsonParser.parseString("{\"watch\":{\"speed\":\"instant\"}}").getAsJsonObject());
                new WatchTests.Collector(pair[1]);
            }
            List<LiveGame.Seat> seats = List.of(new LiveGame.Seat("Attacker", LiveTests.FANTASTIC_FOUR, null), new LiveGame.Seat("Blocker", LiveTests.MUTANT_MENACE, watched ? pair[0] : null));
            JsonObject r = LiveGame.play(".", seats, 42, b, GameType.Commander, 1, 90, watched ? Shortcuts.Options.OFF : new Shortcuts.Options(false, false, 2, false));
            f.check(r.get("eliminated").toString().contains("Attacker"), (watched ? "Watch" : "Test vs AI") + ": the Rats block the Juggernaut: " + r.get("eliminated"));
        }
        f.done();
    }

    /** Prints what the AI does with the first turns of a reanimator deck (Entomb, Reanimate, Griselbrand); it fails on nothing. */
    private static void reanimatorStart() throws Exception {
        String deck = "p1library=Griselbrand;Swamp;Lotus Petal;Dark Ritual;Swamp;Island;Vampiric Tutor;Mountain;Swamp;Brainstorm;Demonic Tutor;Swamp;Island;Chrome Mox;Necropotence;Ponder;Swamp;Mountain";
        String[][] boards = {
            { "Entomb;Reanimate", "Swamp;Swamp", "" }, { "Entomb;Animate Dead", "Swamp;Swamp;Swamp", "" }, { "Reanimate", "Swamp", "Griselbrand" },
            { "Necromancy", "Swamp;Swamp;Swamp", "Griselbrand" }, { "Shallow Grave", "Swamp;Swamp", "Griselbrand" }, { "Swamp;Ponder", "Swamp;Griselbrand", "" },
            { "Faithless Looting;Griselbrand;Reanimate", "Swamp;Mountain", "" }, { "Demonic Tutor;Reanimate;Griselbrand", "Swamp;Swamp;Swamp", "" },
            { "Vampiric Tutor;Ponder", "Swamp;Island", "" }, { "Dark Ritual;Necropotence;Swamp;Ponder", "", "" },
            { "Rograkh, Son of Rohgahh;Mana Crypt;Chrome Mox;Lotus Petal;Mox Amber;Necropotence;Swamp", "", "" },
        };
        for (String[] b : boards) {
            Seat s = board(2, 7, null, "p1life=40", "p1hand=" + b[0], "p1battlefield=" + b[1], "p1graveyard=" + b[2], deck);
            System.out.println("  after three turns: Griselbrand in play " + s.on("Opponent", "Griselbrand") + ", life " + s.life("Opponent"));
        }
    }

    private static void blockTogether() throws Exception {
        Findings f = new Findings();
        Seat a = board(2, 2, attackAll(), "p1life=14", "p1battlefield=Grizzly Bears;Grizzly Bears", "p0battlefield=Serra Angel;Hill Giant");
        f.check(a.on("You", "Hill Giant") == 0 && a.on("Opponent", "Grizzly Bears") >= 1, "both Bears block the Hill Giant beside a Serra Angel nobody can block");
        // two Bears could kill the Fire Elemental, but both would die: no. Three of them kill the Mastodon and lose one.
        Seat b = board(2, 2, attackAll(), "p1life=20", "p1battlefield=" + many("Grizzly Bears", 3), "p0battlefield=Fire Elemental;Siege Mastodon");
        f.check(b.on("You", "Siege Mastodon") == 0 && b.on("Opponent", "Grizzly Bears") >= 2, "three Bears block the Siege Mastodon beside a Fire Elemental not worth blocking");
        f.done();
    }

    private static void blockTrade40() throws Exception {
        Findings f = new Findings();
        style = new AiStyles.Setup(java.util.Map.of(), 40, true);
        try {
            Seat a = board(2, 2, attackAll(), "p1life=40", "p1battlefield=Typhoid Rats", "p0battlefield=Rumbling Baloth;Wall of Wood;Wall of Wood");   // more creatures than it has: no trade by chance
            f.check(a.on("You", "Rumbling Baloth") == 0, "Typhoid Rats trade with a Rumbling Baloth");
            Seat b = board(2, 2, attackAll(), "p1life=40", "p1battlefield=Serra Angel", "p0battlefield=Colossal Dreadmaw");
            f.check(b.on("Opponent", "Serra Angel") == 1, "a Serra Angel doesn't throw itself in front of a Dreadmaw");
        } finally { style = null; }
        f.done();
    }

    /** Exiling everything follows the same rule as destroying it: not while the AI has the best board. */
    private static void exileWipeAhead() throws Exception {
        Findings f = new Findings();
        final String judge = "Final Judgment", hand = "p1hand=" + judge, own = "p1battlefield=" + many("Plains", 6) + ";" + maws(4), life = "p1life=40";
        final String giants = "battlefield=" + many("Hill Giant", 4);
        Seat a = board(4, 3, null, hand, own, life, "p0" + giants, "p2" + giants, "p3" + giants);
        // later its Dreadmaws are tapped from attacking, it is at 16 life and the eight Giants could kill it: then it may
        f.check(a.cast("Opponent", judge).stream().noneMatch(l -> l.contains("@ turn 2 ")), "kept on its turn while its four Dreadmaws beat each rival's four Hill Giants");
        Seat c = board(4, 3, null, hand, own, "p1life=200", "p0" + giants, "p2" + giants, "p3" + giants);
        f.check(c.cast("Opponent", judge).stream().noneMatch(l -> l.contains("@ turn 2 ") || l.contains("@ turn 6 ")), "kept on its second turn too with 200 life: " + c.cast("Opponent", judge));
        forge.ai.SmartAi.test = (p, piece) -> !piece.equals(forge.ai.SmartAi.WIPE);
        try {
            Seat old = board(4, 3, null, hand, own, life, "p0" + giants, "p2" + giants, "p3" + giants);
            f.check(!old.cast("Opponent", judge).isEmpty() && old.cast("Opponent", judge).get(0).contains("@ turn 2 "), "without this rule it was cast at once: " + old.cast("Opponent", judge));
        } finally { forge.ai.SmartAi.test = null; }
        Seat b = board(4, 3, null, hand, own, life, "p0" + giants, "p2battlefield=" + maws(6), "p3" + giants);
        f.check(!b.cast("Opponent", judge).isEmpty(), "cast when one rival is far ahead with six Dreadmaws");
        f.done();
    }

    private static void wipeAnyRival() throws Exception {
        Findings f = new Findings();
        Seat a = board(4, 6, null, WRATH, PLAINS, "p0battlefield=Forest", "p2battlefield=" + maws(3), "p3battlefield=" + maws(3));
        f.check(!a.cast("Opponent", "Wrath of God").isEmpty(), "Wrath of God is cast when you have no creatures and the others have six Dreadmaws");
        Seat b = board(4, 6, null, WRATH, PLAINS, "p0battlefield=" + maws(3), "p2battlefield=Forest", "p3battlefield=Forest");
        f.check(!b.cast("Opponent", "Wrath of God").isEmpty(), "Wrath of God is still cast for your three Dreadmaws alone");
        Seat c = board(4, 3, null, WRATH, PLAINS + ";" + maws(4), "p0battlefield=Forest", "p2battlefield=Grizzly Bears", "p3battlefield=Grizzly Bears");
        f.check(c.cast("Opponent", "Wrath of God").isEmpty(), "not cast when its own four Dreadmaws would die for two Bears");
        // one player is the target: the first one with something to lose
        Seat d = board(4, 6, null, "p1hand=Overwhelming Forces", "p1battlefield=" + many("Swamp", 9), "p0battlefield=Forest", "p2battlefield=" + maws(2), "p3battlefield=" + maws(2));
        f.check(!d.cast("Opponent", "Overwhelming Forces").isEmpty(), "Overwhelming Forces is cast");
        // winning: its four Hill Giants are more than any rival has, though less than all three rivals have together
        String bears = "battlefield=Grizzly Bears;Grizzly Bears", giants = PLAINS + ";" + many("Hill Giant", 4);
        Seat e = board(4, 3, null, WRATH, giants, "p0" + bears, "p2" + bears, "p3" + bears);
        f.check(e.cast("Opponent", "Wrath of God").isEmpty(), "kept while its four Hill Giants beat each rival's two Bears");
        Seat g = board(4, 3, null, WRATH, giants, "p0" + bears, "p2battlefield=" + maws(6), "p3" + bears);
        f.check(!g.cast("Opponent", "Wrath of God").isEmpty(), "cast when one rival is far ahead with six Dreadmaws");
        // ahead of each, but two of them kill it together: four 2/2 flyers each, 8 damage a turn each, 14 life and no flying blockers
        String air = "battlefield=" + many("Wind Drake", 4), big = PLAINS + ";" + many("Colossal Dreadmaw", 4);
        Seat h = board(4, 3, null, WRATH, big, "p1life=14", "p0battlefield=Forest", "p2" + air, "p3" + air);
        f.check(!h.cast("Opponent", "Wrath of God").isEmpty(), "cast when two rivals together would kill it, though it has more than each");
        Seat k = board(4, 3, null, WRATH, big, "p1life=40", "p0battlefield=Forest", "p2" + air, "p3" + air);
        f.check(k.cast("Opponent", "Wrath of God").isEmpty(), "the same board at 40 life: kept");
        f.done();
    }

    // ------------------------------------------------------------------ F-66

    private static void mustPickRival() throws Exception {
        Findings f = new Findings();
        Seat a = board(2, 3, null, "p1hand=Flickerwisp", "p1battlefield=Azorius Chancery;Plains;Plains;Serra Angel", "p0battlefield=Island;Hill Giant");
        String t = String.join(" ", a.cast("Opponent", "Flickerwisp"));
        f.check(t.contains("-> [Hill Giant") || t.contains("-> [Island"), "Flickerwisp exiles one of your permanents: " + t);
        Seat b = board(2, 3, null, "p1hand=Flickerwisp", "p1battlefield=Azorius Chancery;Plains;Plains;Mulldrifter", "p0battlefield=Island;Hill Giant");
        t = String.join(" ", b.cast("Opponent", "Flickerwisp"));
        f.check(t.contains("-> [Mulldrifter"), "with a Mulldrifter of its own it still blinks that: " + t);
        // "exile target permanent, it comes back": its own, or a rival's
        Seat c = board(2, 3, null, "p1hand=Flickerwisp", "p1battlefield=Plains;Plains;Plains;Serra Angel", "p0battlefield=Island;Hill Giant");
        t = String.join(" ", c.cast("Opponent", "Flickerwisp"));
        f.check(t.contains("-> [Hill Giant"), "without a land like that it is cast too, for your Hill Giant: " + t);
        f.done();
    }

    // ------------------------------------------------------------------ F-67

    private static void keepOne() throws Exception {
        Findings f = new Findings();
        String five = many("Plains", 5), bears = "p0battlefield=Island;Grizzly Bears;Grizzly Bears";
        String promise = "Promise of Loyalty";
        Seat a = board(2, 3, null, "p1hand=" + promise, "p1battlefield=" + five + ";Serra Angel;Colossal Dreadmaw;Air Elemental", bears);
        f.check(a.cast("Opponent", promise).isEmpty(), promise + " is kept: the AI would lose two big creatures for a Bear");
        Seat b = board(2, 5, null, "p1hand=" + promise, "p1battlefield=" + five + ";Serra Angel", "p0battlefield=Island;" + maws(4));
        f.check(!b.cast("Opponent", promise).isEmpty(), promise + " is still cast when it costs you three Dreadmaws and the AI nothing");
        // Standard never plays a card Forge marks AI:RemoveDeck:All, on any board: Cataclysm's rule is asked directly
        for (boolean good : new boolean[] { false, true }) {
            Game g = emptyGame("Mutant Menace");
            Player ai = g.getPlayers().get(0), rival = g.getPlayers().get(1);
            g.getPhaseHandler().devModeSet(forge.game.phase.PhaseType.MAIN2, ai);
            for (int i = 0; i < 4; i++) card("Plains", ai, ZoneType.Battlefield);
            card("Island", rival, ZoneType.Battlefield);
            for (String n : (good ? "Serra Angel" : "Serra Angel;Colossal Dreadmaw;Air Elemental").split(";")) card(n, ai, ZoneType.Battlefield);
            for (String n : (good ? maws(4) : many("Grizzly Bears", 2)).split(";")) card(n, rival, ZoneType.Battlefield);
            Card c = card("Cataclysm", ai, ZoneType.Hand);
            SpellAbility sa = c.getFirstSpellAbility();
            sa.setActivatingPlayer(ai);
            boolean yes = forge.ai.SpellApiToAi.Converter.get(sa).canPlayWithSubs(ai, sa).willingToPlay();
            int land = 100, worth = forge.ai.ComputerUtilCard.evaluateCreature(rival.getCreaturesInPlay().get(0));
            System.out.println("  Cataclysm, rival creature worth " + worth + ", a land " + land + ": the AI says " + (yes ? "yes" : "no")
                    + "; kept from Standard: " + forge.ai.ComputerUtilCard.isCardRemAIDeck(c));
            f.check(yes == good, good ? "Cataclysm: yes for three of your Dreadmaws against three of its own lands"
                    : "Cataclysm: no when it costs the AI two big creatures and you a Bear");
        }
        Seat d = board(2, 3, null, "p1hand=Soul Shatter", "p1battlefield=" + many("Swamp", 5) + ";Serra Angel", "p0battlefield=Island;Serra Angel");
        f.check(!d.cast("Opponent", "Soul Shatter").isEmpty(), "Soul Shatter, which only costs the rivals, is still cast");
        f.done();
    }

    private static void keepOneTeam() throws Exception {
        Findings f = new Findings();
        String promise = "p1hand=Promise of Loyalty", five = "p1battlefield=" + many("Plains", 5), bears = "battlefield=Grizzly Bears;Grizzly Bears";
        Seat a = board(4, 6, null, TEAM, promise, five + ";Serra Angel", "p0battlefield=Forest;" + maws(4), "p2" + bears, "p3" + bears);
        f.check(a.cast("Opponent", "Promise of Loyalty").isEmpty() && a.on("You", "Colossal Dreadmaw") == 4, "team: Promise of Loyalty is kept while you have four Dreadmaws");
        Seat b = board(4, 6, null, TEAM, promise, five + ";Serra Angel", "p0battlefield=Forest", "p2battlefield=" + maws(3), "p3battlefield=" + maws(3));
        f.check(!b.cast("Opponent", "Promise of Loyalty").isEmpty(), "team: it is cast when it costs the rivals four Dreadmaws and your team nothing");
        String card = "Parallel Evolution", hand = "p1hand=" + card, forests = "p1battlefield=" + many("Forest", 5), token = "T:g_1_1_saproling";
        Seat c = board(4, 6, null, TEAM, hand, forests + ";" + token, "p0battlefield=Forest;" + many(token, 4), "p2battlefield=Forest;" + many(token, 2), "p3battlefield=Forest");
        f.check(!c.cast("Opponent", card).isEmpty(), "team: Parallel Evolution is cast for your four Saprolings");
        Seat d = board(4, 6, null, TEAM, hand, forests + ";" + token, "p0battlefield=Forest", "p2battlefield=Forest;" + many(token, 2), "p3battlefield=Forest");
        f.check(d.cast("Opponent", card).isEmpty(), "team: not when the rivals have more creature tokens");
        Seat e = board(2, 5, null, hand, forests + ";" + many("T:c_a_treasure_sac", 3), "p0battlefield=Forest;" + token);
        f.check(e.cast("Opponent", card).isEmpty(), "1v1: Treasures are no creatures, it only copies yours: kept");
        Seat g = board(2, 5, null, hand, forests + ";" + many(token, 3), "p0battlefield=Forest;" + token);
        f.check(!g.cast("Opponent", card).isEmpty(), "1v1: still cast for its own three Saprolings");
        f.done();
    }

    // ------------------------------------------------------------------ fb-0072

    private static void wipeAtX() throws Exception {
        Findings f = new Findings();
        String angels = "p0battlefield=Island;" + many("Serra Angel", 3), food = ";T:c_a_food_sac;T:c_a_food_sac";
        for (String card : new String[] { "Martial Coup", "White Sun's Twilight" }) {
            Seat a = board(2, 3, null, "p1life=1", "p1hand=" + card + ";Gold Myr;Hill Giant", "p1battlefield=" + many("Plains", 9) + ";Mountain" + food, angels);
            f.check(!a.cast("Opponent", card).isEmpty() && a.on("You", "Serra Angel") == 0, card + " with ten lands at 1 life destroys your three Angels: " + a.log);
        }
        // the Monolith is untapped at the end of your turn: enough for the wipe at once
        String coup = "Martial Coup";
        Seat m = board(2, 3, null, "p1life=30", "p1hand=" + coup, "p1battlefield=" + many("Plains", 6) + ";Basalt Monolith|Tapped", "p0battlefield=Forest;" + maws(2));
        f.check(paidX(m, coup) >= 5 && m.on("You", "Colossal Dreadmaw") == 0, "six Plains and a Monolith it can untap first: the wipe, X = " + paidX(m, coup)
                + ", your Dreadmaws left: " + m.on("You", "Colossal Dreadmaw"));
        // the lands are tapped too, so the Monolith stays tapped until the end of your next turn: with the land it draws X = 4 at most on turn 2
        String slow = "p1battlefield=" + many("Plains|Tapped", 5) + ";Basalt Monolith|Tapped";
        Seat w = board(2, 5, null, "p1life=30", "p1hand=" + coup, slow, "p0battlefield=Forest;" + maws(2));
        f.check(w.cast("Opponent", coup).stream().noneMatch(l -> l.contains("turn 2 ")), "X = 4 now and more later, at 30 life: it waits: " + w.cast("Opponent", coup));
        f.check(paidX(w, coup) >= 5 && w.on("You", "Colossal Dreadmaw") == 0, "and wipes two turns later, X = " + paidX(w, coup));
        Seat q = board(2, 3, null, "p1life=4", "p1hand=" + coup, slow, "p0battlefield=Forest;" + maws(2));
        f.check(paidX(q, coup) == 4, "X = 4 now and more later, at 4 life: it takes the Soldiers now, X = " + paidX(q, coup));
        // never enough: five lands and the one it draws
        Seat b = board(2, 3, null, "p1hand=" + coup, "p1battlefield=" + many("Plains", 5), angels);
        f.check(paidX(b, coup) == 4, "with six lands it is still cast for Soldiers, X = " + paidX(b, coup));
        Seat c = board(2, 5, null, "p1hand=White Sun's Twilight", "p1battlefield=" + many("Plains", 10) + ";" + maws(3), "p0battlefield=Island;Grizzly Bears");
        f.check(c.cast("Opponent", "White Sun's Twilight").isEmpty(), "kept when it would cost its own three Dreadmaws for a Bear");
        f.done();
    }

    /** The X the AI paid for its only cast of this card, or -1. */
    private static int paidX(Seat s, String card) {
        List<String> casts = s.cast("Opponent", card);
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(" X=(\\d+)").matcher(casts.size() == 1 ? casts.get(0) : "");
        return m.find() ? Integer.parseInt(m.group(1)) : -1;
    }

    private static void otherWords() throws Exception {
        Findings f = new Findings();
        Player p = emptyGame("Mutant Menace").getPlayers().get(0);
        String[][] cards = { { "Martial Coup", "Destroy all other creatures." }, { "Duneblast", "Destroy all other creatures." } };
        for (String[] c : cards) {
            SpellAbility sa = card(c[0], p, ZoneType.Hand).getFirstSpellAbility();
            sa.setActivatingPlayer(p);
            sa.setXManaCostPaid(5);
            String text = sa.getStackDescription();
            f.check(text.contains(c[1]) && !text.contains("noni") && !text.contains("nonc"), c[0] + ": " + text);
        }
        String[][] words = { { "Permanent.nonLand+!IsRemembered", "other nonland permanents" }, { "Permanent.Other+!IsRemembered", "other permanents" },
                { "Permanent.!TriggeredCard+sharesNameWith TriggeredCard", "other permanents with the same name as it" },
                { "Creature.!TriggeredTarget+ControlledBy TriggeredTargetController", "other creatures that player controls" },
                { "Creature.Other+!ChosenCardStrict", "other creatures" },
                { "Creature.nonBlack", "nonblack creatures" }, { "Creature.nonHuman", "nonhuman creatures" } };
        for (String[] w : words) {
            String text = forge.util.Lang.getInstance().formatValidDesc(w[0], true, false);
            f.check(text.equals(w[1]), w[0] + ": " + text);
        }
        f.done();
    }

    // ------------------------------------------------------------------ gifts

    private static void gift() throws Exception {
        Findings f = new Findings();
        Seat a = board(2, 3, null, "p1hand=Mind Spiral", "p1battlefield=" + many("Island", 5), "p0battlefield=Forest;Serra Angel");
        // with or without the gift: both are fine
        f.check(a.cast("Opponent", "Mind Spiral").size() == 1, "Mind Spiral is cast once");
        int left = BoardsQaTests.player(a.seen, "Opponent").get("librarySize").getAsInt();
        f.check(left == 8, "the AI drew three cards, and one for its turn: " + left + " of 12 left in its library");
        // only the version with the gift can take an artifact; whether the AI wants to is its own choice
        Seat b = board(2, 5, null, "p1hand=Into the Flood Maw", "p1battlefield=Island", "p0battlefield=Forest;Gilded Lotus");
        System.out.println("  Into the Flood Maw at your Gilded Lotus: " + b.cast("Opponent", "Into the Flood Maw"));
        for (boolean promised : new boolean[] { true, false }) giftVersion(f, promised);
        f.done();
    }

    /** One version of Mind Spiral, handed over the way the AI does after choosing it: aimed, and the card's cast is empty again. */
    private static void giftVersion(Findings f, boolean promised) throws Exception {
        String what = promised ? "the version with the gift" : "the version without the gift";
        Game g = emptyGame("Mutant Menace");
        Player ai = g.getPlayers().get(0), rival = g.getPlayers().get(1);
        g.getPhaseHandler().devModeSet(forge.game.phase.PhaseType.MAIN2, ai);
        for (int i = 0; i < 5; i++) card("Island", ai, ZoneType.Battlefield);
        Card angel = card("Serra Angel", rival, ZoneType.Battlefield), spiral = card("Mind Spiral", ai, ZoneType.Hand);
        SpellAbility sa = spiral.getFirstSpellAbility();
        sa.setActivatingPlayer(ai);
        if (promised) {
            List<forge.game.spellability.OptionalCostValue> gift = new ArrayList<>(forge.game.GameActionUtil.getOptionalCostValues(sa));
            gift.removeIf(v -> v.getType() != forge.game.spellability.OptionalCost.PromiseGift);
            f.check(gift.size() == 1, "Mind Spiral offers its gift");
            sa = forge.game.GameActionUtil.addOptionalCosts(sa, gift);
            sa.setActivatingPlayer(ai);
        }
        f.check(sa.isGiftPromised() == promised, what + " is the one that is tried");
        sa.getTargets().add(ai);
        Method approved = forge.ai.AiController.class.getDeclaredMethod("loopApproved", SpellAbility.class);
        approved.setAccessible(true);
        forge.ai.AiController brain = ((forge.ai.PlayerControllerAi) ai.getController()).getAi();
        if (promised) {
            f.check(!(boolean) approved.invoke(brain, sa), what + " still needs a creature to tap");
            sa.getSubAbility().getTargets().add(angel);
        }
        f.check((boolean) approved.invoke(brain, sa), what + " may be repeated in a loop");
        f.check(spiral.getCastSA() == null, what + ": looking at the targets leaves nothing behind on the card");
        f.check(forge.ai.ComputerUtil.handlePlayingSpellAbility(ai, sa, null), what + " isn't refused");
        f.check(g.getStack().size() == 1 && ai.getZone(ZoneType.Hand).isEmpty(), what + " is on the stack");
    }

    // ------------------------------------------------------------------ fb-0071

    private static void indestructible() throws Exception {
        Findings f = new Findings();
        String who = "Mondrak, Glory Dominus", mites = ";" + many("T:c_1_1_a_phyrexian_mite_toxic_noblock", 3), five = "p1battlefield=" + many("Plains", 5) + ";" + who;
        Seat a = board(2, 3, null, five + mites, "p0battlefield=Island");
        f.check(!a.cast("Opponent", who).isEmpty(), "spare mana and three Mites: used at the end of your turn");
        Seat again = board(2, 8, null, five + mites + mites, "p0battlefield=Island");
        f.check(again.cast("Opponent", who).size() == 1, "six Mites and four more turns: used once, not again while indestructible: " + again.cast("Opponent", who).size());
        Seat b = board(2, 3, null, five + ";" + many("T:c_a_treasure_sac", 3), "p0battlefield=Island");
        f.check(!b.cast("Opponent", who).isEmpty(), "the same with three Treasures");
        Seat c = board(2, 2, castOnce("Day of Judgment"), five + mites, "p0hand=Day of Judgment", "p0battlefield=" + many("Plains", 4) + ";Grizzly Bears");
        f.check(c.on("Opponent", who) == 1 && c.on("You", "Grizzly Bears") == 0, "in answer to your Day of Judgment: Mondrak survives it");
        String bears = ";" + many("T:g_2_2_bear", 2);
        Seat h = board(2, 2, castOnce("Day of Judgment"), five + bears, "p0hand=Day of Judgment", "p0battlefield=" + many("Plains", 4));
        f.check(h.on("Opponent", who) == 1, "the same with two 2/2 Bears, which would die anyway");
        Seat i = board(2, 3, null, five + bears, "p0battlefield=Island");
        f.check(i.cast("Opponent", who).isEmpty(), "two 2/2 Bears aren't given up when nothing threatens it");
        Seat j = board(2, 2, castOnce("Day of Judgment"), five + ";Serra Angel;Sol Ring", "p0hand=Day of Judgment", "p0battlefield=" + many("Plains", 4));
        f.check(j.cast("Opponent", who).isEmpty() && j.on("Opponent", "Sol Ring") == 1, "nor its Sol Ring and its Angel, even in answer to Day of Judgment");
        // the Experimental style gives up cheap artifacts for other costs
        style = new AiStyles.Setup(java.util.Map.of("Opponent", "Experimental"), 0, true);
        try {
            String rocks = ";Sol Ring;Sol Ring";
            Seat k = board(2, 2, castOnce("Day of Judgment"), five + rocks, "p0hand=Day of Judgment", "p0battlefield=" + many("Plains", 4));
            f.check(k.cast("Opponent", who).isEmpty() && k.on("Opponent", "Sol Ring") == 2, "Experimental keeps both Sol Rings, in answer to Day of Judgment");
            Seat l = board(2, 3, null, five + rocks, "p0battlefield=Island");
            f.check(l.cast("Opponent", who).isEmpty() && l.on("Opponent", "Sol Ring") == 2, "and at the end of your turn");
            Seat m = board(2, 2, castOnce("Day of Judgment"), five + rocks + mites, "p0hand=Day of Judgment", "p0battlefield=" + many("Plains", 4));
            f.check(m.on("Opponent", who) == 1 && m.on("Opponent", "Sol Ring") == 2, "Experimental gives up Mites instead: Mondrak lives, both Sol Rings stay");
        } finally {
            style = null;
        }
        // {W/P} costs 2 life each when the mana is short
        String one = "p1battlefield=Plains;" + who + mites;
        Seat poor = board(2, 3, null, "p1life=5", one, "p0battlefield=Island");
        f.check(poor.cast("Opponent", who).isEmpty() && poor.life("Opponent") == 5, "at 5 life with one Plains: not used, its life stays 5: " + poor.life("Opponent"));
        Seat rich = board(2, 3, null, one, "p0battlefield=Island");
        f.check(!rich.cast("Opponent", who).isEmpty(), (rich.cast("Opponent", who).isEmpty() ? "BOARD NOT REACHED: " : "") + "the same at 30 life: used, its life is now " + rich.life("Opponent"));
        // 9 life: it has to block, and 5 would be left if it paid with life
        Seat d = board(2, 2, attackAll(), "p1life=9", five + mites, "p0battlefield=Forest;Ancient Brontodon");
        System.out.println("  a 9/9 attacks it at 9 life: used " + d.cast("Opponent", who).size() + " times");
        f.check(!d.has("CAST Opponent " + who) || d.on("Opponent", who) == 1, "a 9/9 attacks it at 9 life: a used Mondrak lives");
        Seat e = board(2, 5, null, five + ";Serra Angel;Serra Angel;Sol Ring", "p0battlefield=Island");
        f.check(e.cast("Opponent", who).isEmpty() && e.on("Opponent", "Serra Angel") == 2 && e.on("Opponent", "Sol Ring") == 1, "never for its Angels or its Sol Ring");
        Seat g = board(2, 5, null, "p1battlefield=Swamp;Swamp;Carrion Feeder;Serra Angel" + mites, "p0battlefield=Island");
        f.check(g.on("Opponent", "Serra Angel") == 1, "Carrion Feeder doesn't eat its Angel either");
        f.done();
    }

    // ------------------------------------------------------------------ F-70, F-71

    private static void shieldWaits() throws Exception {
        Findings f = new Findings();
        Seat a = board(2, 4, null, "p1hand=Gideon's Sacrifice", "p1battlefield=Plains;Grizzly Bears", "p0battlefield=Island");
        f.check(a.cast("Opponent", "Gideon's Sacrifice").isEmpty(), "Gideon's Sacrifice is kept when nothing deals damage");
        Seat b = board(2, 3, attackAll(), "p1life=5", "p1hand=Gideon's Sacrifice", "p1battlefield=Plains;Grizzly Bears", "p0battlefield=Island;" + maws(2));
        List<String> cast = b.cast("Opponent", "Gideon's Sacrifice");
        f.check(cast.size() == 1 && cast.get(0).contains("turn 1 COMBAT"), "two Dreadmaws attack it at 5 life: cast in that combat: " + cast);
        int reached = b.seen.get("turn").getAsInt();
        f.check(b.life("Opponent") == 5 && reached >= 2 && b.on("Opponent", "Grizzly Bears") == 0,
                "and it lives, its Bears took the damage: life " + b.life("Opponent") + ", turn " + reached + ", Bears left " + b.on("Opponent", "Grizzly Bears"));
        f.done();
    }

    private static void teamPumpWaits() throws Exception {
        Findings f = new Findings();
        String card = "And They Shall Know No Fear", hand = "p1hand=" + card;
        Seat a = board(2, 4, null, hand, "p1battlefield=Plains;Plains;Savannah Lions;Savannah Lions", "p0battlefield=Island");
        for (String l : a.cast("Opponent", card)) f.check(l.contains("COMBAT"), "not outside combat: " + l);
        f.check(a.cast("Opponent", card).isEmpty(), "kept while nothing blocks or attacks its creatures");
        Seat b = board(2, 3, attackAll(), "p1life=3", hand, "p1battlefield=Plains;Plains;Savannah Lions;Savannah Lions", "p0battlefield=Island;Hill Giant;Hill Giant");
        List<String> cast = b.cast("Opponent", card);
        f.check(cast.size() == 1 && cast.get(0).contains("turn 1 COMBAT"), "two Hill Giants attack at 3 life: cast in that combat: " + cast);
        Seat c = board(2, 2, castOnce("Day of Judgment"), "p0hand=Day of Judgment", hand, "p1battlefield=Plains;Plains;" + many("Savannah Lions", 4), "p0battlefield=" + many("Plains", 4));
        f.check(!c.cast("Opponent", card).isEmpty(), "in answer to your Day of Judgment it still saves its four Lions");
        f.done();
    }

    // ------------------------------------------------------------------ F-72

    private static void lifeForCards() throws Exception {
        Findings f = new Findings();
        String nine = "p1battlefield=" + many("Swamp", 9);
        // you cast her, so the AI gets her. (Put on your side of the board she is lost: the AI's side is cleared after yours)
        Seat a = board(2, 9, castOnce("Xantcha"), "p1life=20", nine, "p0hand=Xantcha, Sleeper Agent", "p0battlefield=Swamp;Swamp;Mountain", "p0life=200", "p1library=" + many("Swamp", 40), "p0library=" + many("Island", 40));
        int n = a.cast("Opponent", "Xantcha").size();
        f.check(a.on("Opponent", "Xantcha, Sleeper Agent") == 1, "the AI controls Xantcha");
        f.check(n >= 3, "at 20 life it still draws cards with Xantcha: " + n);
        f.check(a.life("Opponent") >= 9 && a.life("Opponent") < 20, "and stops at about 10 life: " + a.life("Opponent"));
        // the loss is yours here
        Seat b = board(2, 5, null, "p1life=6", nine + ";Xantcha, Sleeper Agent", "p0battlefield=Island", "p0life=60");
        f.check(b.on("You", "Xantcha, Sleeper Agent") == 1 && !b.cast("Opponent", "Xantcha").isEmpty(), "at 6 life it still uses your Xantcha, which costs you the life: you " + b.life("You"));
        // Team battle: Third's Xantcha goes to your team, which shares its life. The rivals have no mana to use her
        String nothing = many("Colossal Dreadmaw", 12);
        Seat t = board(4, 7, null, TEAM, "p0life=16", "p1life=16", nine, "p0battlefield=Island", "p2battlefield=Xantcha, Sleeper Agent", "p3battlefield=",
                "p1library=" + many("Swamp", 40), "p2library=" + nothing, "p3library=" + nothing);
        int you = t.on("You", "Xantcha, Sleeper Agent"), ally = t.on("Opponent", "Xantcha, Sleeper Agent");
        f.check(you + ally == 1, "team: your team controls Xantcha: you " + you + ", your ally " + ally);
        f.check(t.cast("Third", "Xantcha").isEmpty() && t.cast("Fourth", "Xantcha").isEmpty(), "team: only your ally uses her");
        f.check(!t.cast("Opponent", "Xantcha").isEmpty() && t.life("You") >= 10 && t.life("You") < 16, "team: your ally draws with it and stops at 10 shared life: " + t.life("You"));
        // once a turn, by tapping: not a drain
        Seat c = board(2, 5, null, "p1life=9", "p1battlefield=" + many("Swamp", 4) + ";Phyrexian Arena", "p0battlefield=Island");
        f.check(!c.cast("Opponent", "Phyrexian Arena").isEmpty(), "Phyrexian Arena still draws at 9 life");
        f.done();
    }

    // ------------------------------------------------------------------ F-74

    private static Game emptyGame(String deck) throws Exception {
        LiveGame.initForge();
        List<RegisteredPlayer> ps = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            RegisteredPlayer rp = RegisteredPlayer.forCommander(forge.deck.io.DeckSerializer.fromFile(LiveGame.precon(deck)));
            rp.setPlayer(AiStyles.lobbyPlayer(NAMES[i], i, "Default", false));
            ps.add(rp);
        }
        return new Match(new GameRules(GameType.Commander), ps, deck).createGame();
    }

    private static Card card(String name, Player p, ZoneType z) {
        Card c = Card.fromPaperCard(forge.StaticData.instance().getCommonCards().getCard(name), p);
        p.getZone(z).add(c);
        return c;
    }

    private static void twoGames() throws Exception {
        Findings f = new Findings();
        Game[] games = { emptyGame("Mutant Menace"), emptyGame("Mutant Menace") };
        String[][] libs = { { "Serra Angel", "Air Elemental", "Colossal Dreadmaw" }, { "Hill Giant", "Craw Wurm", "Grizzly Bears" } };
        SpellAbility[] sas = new SpellAbility[2];
        ChangeZoneAi logic = new ChangeZoneAi();
        Method check = ChangeZoneAi.class.getDeclaredMethod("checkApiLogic", Player.class, SpellAbility.class);
        check.setAccessible(true);
        for (int i = 0; i < 2; i++) {
            Player p = games[i].getPlayers().get(0);
            for (String n : libs[i]) for (int k = 0; k < 4; k++) card(n, p, ZoneType.Library);
            sas[i] = card("Intuition", p, ZoneType.Hand).getFirstSpellAbility();
            sas[i].setActivatingPlayer(p);
            games[i].getPhaseHandler().devModeSet(forge.game.phase.PhaseType.MAIN2, p);
        }
        for (int i = 0; i < 2; i++) check.invoke(logic, games[i].getPlayers().get(0), sas[i]);
        for (int i = 0; i < 2; i++) {
            Player p = games[i].getPlayers().get(0);
            CardCollection lib = new CardCollection(p.getCardsIn(ZoneType.Library));
            Card c = ChangeZoneAi.chooseCardToHiddenOriginChangeZone(ZoneType.Library, List.of(ZoneType.Library), sas[i], lib, p, p);
            f.check(c != null && c.getGame() == games[i], "game " + (i + 1) + "'s Intuition takes a card of its own library: " + c + (c == null ? "" : " of game " + (c.getGame() == games[0] ? 1 : 2)));
        }
        // the look-ahead's time limit: one game's search running out must not end another game's
        Field limit = FlatMonteCarloPicker.class.getDeclaredField("rolloutDeadlineNanos");
        limit.setAccessible(true);
        Method late = FlatMonteCarloPicker.class.getDeclaredMethod("checkRolloutDeadline");
        late.setAccessible(true);
        @SuppressWarnings("unchecked")
        ThreadLocal<Long> own = limit.getType() == long.class ? null : (ThreadLocal<Long>) limit.get(null);
        if (own == null) limit.setLong(null, System.nanoTime() - 1); else own.set(System.nanoTime() - 1);
        try {
            boolean[] stopped = new boolean[2];
            Runnable r = () -> {
                try { late.invoke(null); }
                catch (InvocationTargetException e) { stopped[Thread.currentThread().getName().equals("other game") ? 1 : 0] = true; }
                catch (IllegalAccessException e) { throw new IllegalStateException(e); }
            };
            r.run();
            Thread t = new Thread(r, "other game");
            t.start();
            t.join();
            f.check(stopped[0], "a search past its limit stops");
            f.check(!stopped[1], "the other game's search goes on");
        } finally {
            if (own == null) limit.setLong(null, Long.MAX_VALUE); else own.remove();
        }
        f.done();
    }

    // ------------------------------------------------------------------ F-75, F-76

    private static void moveCounter() throws Exception {
        Findings f = new Findings();
        String tidus = "Tidus, Yuna's Guardian";
        Seat a = board(2, 5, null, "p1battlefield=" + tidus + ";Ornithopter|Counters:P1P1=1;Serra Angel", "p0battlefield=Island;Grizzly Bears");
        f.check(a.has("CAST Opponent " + tidus) && a.log.stream().anyMatch(l -> l.startsWith("CAST Opponent " + tidus) && l.contains("Ornithopter") && l.contains("Serra Angel")),
                "Tidus moves the Ornithopter's counter to Serra Angel: " + a.cast("Opponent", tidus));
        f.check(counters(a, "Serra Angel") >= 1 && counters(a, "Ornithopter") == 0, "and it is there afterwards: Angel " + counters(a, "Serra Angel") + ", Ornithopter " + counters(a, "Ornithopter"));
        // Tidus' other trigger ("you may draw a card and proliferate"), printed only: Forge's AI says no to a proliferate that follows another
        // effect, as 0.3.2 does. Said no: 12 cards less one per own turn = 10 left, the Angel still at 1. Said yes: fewer cards and more counters
        System.out.println("  Tidus' draw and proliferate: library 12 before, " + BoardsQaTests.player(a.seen, "Opponent").get("librarySize").getAsInt()
                + " after its turns 2 and 4; Angel " + counters(a, "Serra Angel") + "; state of turn " + a.seen.get("turn").getAsInt());
        Game t = emptyGame("Mutant Menace");
        Player mine = t.getPlayers().get(0);
        Card yuna = card(tidus, mine, ZoneType.Battlefield), angel = card("Serra Angel", mine, ZoneType.Battlefield);
        for (int i = 0; i < 12; i++) card("Wastes", mine, ZoneType.Library);
        angel.setCounters(forge.game.card.CounterType.getType("P1P1"), 1);
        for (forge.game.trigger.Trigger tr : yuna.getTriggers()) {
            SpellAbility draw = tr.ensureAbility();
            if (draw == null || draw.getApi() != forge.game.ability.ApiType.Draw) continue;
            draw.setActivatingPlayer(mine);
            var drawn = forge.ai.SpellApiToAi.Converter.get(draw);
            System.out.println("  asked directly: draw and proliferate " + drawn.doTrigger(mine, draw, false)
                    + ", proliferate alone " + forge.ai.SpellApiToAi.Converter.get(draw.getSubAbility()).chkDrawback(mine, draw.getSubAbility()));
        }
        f.check(!a.has("FAILED"), "no failed targets in the log");
        Seat b = board(2, 5, null, "p1battlefield=" + tidus + ";Ornithopter;Serra Angel|Counters:P1P1=1", "p0battlefield=Island;Grizzly Bears");
        // the first target gives, the second gets. The trigger needs two targets: with nothing worth moving the first is one without counters
        f.check(b.cast("Opponent", tidus).stream().noneMatch(l -> l.contains("-> [Serra Angel")) && counters(b, "Ornithopter") == 0 && counters(b, "Serra Angel") >= 1,
                "Serra Angel keeps its counter: Angel " + counters(b, "Serra Angel") + ", Ornithopter " + counters(b, "Ornithopter") + ": " + b.cast("Opponent", tidus));
        f.check(!b.has("FAILED"), "no failed targets in the log");
        Seat c = board(2, 3, null, "p1battlefield=" + tidus + ";Grizzly Bears", "p0battlefield=Island");
        f.check(!c.has("FAILED"), "no counters anywhere: nothing fails");
        // Standard never uses a card Forge marks AI:RemoveDeck:All: Daghatar's choice is asked directly
        Game g = emptyGame("Mutant Menace");
        Player ai = g.getPlayers().get(0), rival = g.getPlayers().get(1);
        forge.game.card.CounterType plus = forge.game.card.CounterType.getType("P1P1");
        Card daghatar = card("Daghatar the Adamant", ai, ZoneType.Battlefield), theirs = card("Grizzly Bears", rival, ZoneType.Battlefield);
        card("Serra Angel", ai, ZoneType.Battlefield);
        daghatar.setCounters(plus, 4);
        theirs.setCounters(plus, 4);
        SpellAbility move = null;
        for (SpellAbility sa : daghatar.getSpellAbilities()) if (sa.getApi() == forge.game.ability.ApiType.MoveCounter) move = sa;
        move.setActivatingPlayer(ai);
        boolean yes = forge.ai.SpellApiToAi.Converter.get(move).chkDrawback(ai, move).willingToPlay();
        List<Card> pair = new ArrayList<>();
        for (Card c2 : move.getTargets().getTargetCards()) pair.add(c2);
        System.out.println("  Daghatar: the AI says " + (yes ? "yes " : "no ") + pair + "; kept from Standard: " + forge.ai.ComputerUtilCard.isCardRemAIDeck(daghatar));
        f.check(yes && pair.size() == 2 && pair.get(0) == theirs && pair.get(1).getController() == ai, "Daghatar takes a counter from your Bears: " + pair);
        f.done();
    }

    /** The counters on the AI's creature with this name, or -1 when it isn't there. */
    private static int counters(Seat s, String card) {
        for (com.google.gson.JsonElement e : BoardsQaTests.player(s.seen, "Opponent").getAsJsonArray("battlefield")) {
            JsonObject c = e.getAsJsonObject();
            if (!card.equals(c.get("name").getAsString())) continue;
            int n = 0;   // the state names them for people ("+1/+1"), and these boards have no other kind
            if (c.has("counters")) for (var e2 : c.getAsJsonObject("counters").entrySet()) n += e2.getValue().getAsInt();
            System.out.println("  " + card + ": counters " + c.get("counters"));
            return n;
        }
        return -1;
    }

    /** A proliferate that follows another effect is no reason to say no; abilities that only proliferate are used as Forge does. */
    private static void proliferate() throws Exception {
        Findings f = new Findings();
        String tidus = "Tidus, Yuna's Guardian", gambit = "Tezzeret's Gambit", plan = "Contentious Plan", bears = "Grizzly Bears|Counters:P1P1=1";
        // The library: twelve cards, one drawn on the AI's own turn 2
        Seat a = board(2, 3, null, "p1battlefield=" + tidus + ";Ornithopter;Serra Angel|Counters:P1P1=1", "p0battlefield=Island;Grizzly Bears");
        f.check(library(a) == 10 && countersOn(a, "Serra Angel") == 2, "Tidus draws and proliferates: library " + library(a) + " (10), Angel " + countersOn(a, "Serra Angel") + " (2)");
        Seat b = board(2, 3, null, "p1hand=" + gambit, "p1battlefield=" + many("Island", 4) + ";" + bears);
        f.check(b.cast("Opponent", gambit).size() == 1 && library(b) == 9 && countersOn(b, "Grizzly Bears") == 2,
                "Tezzeret's Gambit with a counter: library " + library(b) + " (9), Bears " + countersOn(b, "Grizzly Bears") + " (2): " + b.cast("Opponent", gambit));
        Seat c = board(2, 3, null, "p1hand=" + gambit, "p1battlefield=" + many("Island", 4));
        f.check(c.cast("Opponent", gambit).size() == 1 && library(c) == 9, "Tezzeret's Gambit without counters: library " + library(c) + " (9): " + c.cast("Opponent", gambit));
        Seat d = board(2, 3, null, "p1hand=" + gambit, "p1battlefield=" + many("Wastes", 5) + ";" + bears);
        f.check(d.cast("Opponent", gambit).size() == 1 && life(d) == 28, "at 30 life it pays 2 life for the blue: life " + life(d) + " (28)");
        Seat e = board(2, 5, null, "p1life=6", "p1hand=" + gambit, "p1battlefield=" + many("Wastes", 5) + ";" + bears);
        f.check(e.cast("Opponent", gambit).isEmpty() && life(e) == 6, "at 6 life it doesn't: life " + life(e) + " (6): " + e.cast("Opponent", gambit));
        Seat g = board(2, 5, null, "p1hand=Experimental Augury", "p1battlefield=" + many("Island", 3));
        f.check(g.cast("Opponent", "Experimental Augury").size() == 1, "Experimental Augury without counters: " + g.cast("Opponent", "Experimental Augury"));
        Seat h = board(2, 3, null, "p1hand=" + plan, "p1battlefield=" + many("Island", 3) + ";" + bears);
        f.check(h.cast("Opponent", plan).size() == 1 && countersOn(h, "Grizzly Bears") == 2, "Contentious Plan with one counter: Bears " + countersOn(h, "Grizzly Bears") + " (2): " + h.cast("Opponent", plan));
        Seat i = board(2, 5, null, "p1hand=" + plan, "p1battlefield=" + many("Island", 3));
        f.check(i.cast("Opponent", plan).isEmpty(), "Contentious Plan with nothing to proliferate stays in hand: " + i.cast("Opponent", plan));
        Seat r = board(2, 5, null, "p1hand=Ripples of Potential", "p1battlefield=" + many("Island", 2) + ";" + bears);
        f.check(r.cast("Opponent", "Ripples of Potential").isEmpty(), "Ripples of Potential doesn't phase out its own Bears for one counter: " + r.cast("Opponent", "Ripples of Potential"));
        String ring = "p0battlefield=Island;Sol Ring|Counters:STUN=1";
        Seat o = board(2, 5, null, "p1hand=Radstorm", "p1battlefield=" + many("Island", 4), ring);
        f.check(o.cast("Opponent", "Radstorm").isEmpty() && countersOn(o, "You", "Sol Ring") == 1,
                "Radstorm is kept when only your Sol Ring has a counter, a stun counter: " + countersOn(o, "You", "Sol Ring") + " (1), " + o.cast("Opponent", "Radstorm"));
        Seat q = board(2, 5, null, "p1hand=Radstorm", "p1battlefield=" + many("Island", 4) + ";" + bears, ring);
        f.check(!q.cast("Opponent", "Radstorm").isEmpty() /* its storm trigger is listed too */ && countersOn(q, "Grizzly Bears") == 2 && countersOn(q, "You", "Sol Ring") == 1,
                "and cast for its own Bears: Bears " + countersOn(q, "Grizzly Bears") + " (2), your Sol Ring " + countersOn(q, "You", "Sol Ring") + " (1), " + q.cast("Opponent", "Radstorm"));
        Seat v = board(2, 3, null, "p1battlefield=Vraska, Betrayal's Sting|Counters:LOYALTY=6");
        f.check(library(v) == 10 && countersOn(v, "Vraska, Betrayal's Sting") == 7, "Vraska's 0: library " + library(v) + " (10), loyalty " + countersOn(v, "Vraska, Betrayal's Sting") + " (7)");
        Seat w = board(2, 3, null, "p1life=2", "p1battlefield=Vraska, Betrayal's Sting|Counters:LOYALTY=6");
        f.check(life(w) == 2, "and not at 2 life: life " + life(w) + ", " + w.cast("Opponent", "Vraska"));
        // Only proliferate: unchanged, value of at least the mana cost
        Seat k = board(2, 5, null, "p1hand=Stone Golem", "p1battlefield=Karn's Bastion;" + many("Wastes", 4) + ";" + bears);
        f.check(!k.cast("Opponent", "Stone Golem").isEmpty() && k.cast("Opponent", "Stone Golem").get(0).contains("@ turn 2 "), "Karn's Bastion with one counter, the creature first: " + k.log);
        f.check(k.cast("Opponent", "Karn's Bastion").isEmpty(), "and one counter isn't worth four mana, as before: " + k.cast("Opponent", "Karn's Bastion"));
        Seat m = board(2, 5, null, "p1hand=Stone Golem", "p1battlefield=Karn's Bastion;" + many("Wastes", 4) + ";" + String.join(";", java.util.Collections.nCopies(4, bears)));
        System.out.println("  Karn's Bastion with four counters (printed only): " + m.log);
        Seat n = board(2, 7, null, "p1battlefield=Contagion Engine;" + many("Wastes", 5));
        f.check(n.cast("Opponent", "Contagion Engine").isEmpty(), "Contagion Engine without counters isn't used in three turns: " + n.cast("Opponent", "Contagion Engine"));
        f.done();
    }

    private static int library(Seat s) { return BoardsQaTests.player(s.seen, "Opponent").get("librarySize").getAsInt(); }
    private static int life(Seat s) { return s.life("Opponent"); }

    private static int countersOn(Seat s, String card) { return countersOn(s, "Opponent", card); }

    /** All counters on this player's first permanent with this name, or -1 when it isn't there. */
    private static int countersOn(Seat s, String who, String card) {
        for (com.google.gson.JsonElement e : BoardsQaTests.player(s.seen, who).getAsJsonArray("battlefield")) {
            JsonObject c = e.getAsJsonObject();
            if (!card.equals(c.get("name").getAsString())) continue;
            int n = 0;
            if (c.has("counters")) for (var one : c.getAsJsonObject("counters").entrySet()) n += one.getValue().getAsInt();
            return n;
        }
        return -1;
    }

    private static void diceAmount() throws Exception {
        Findings f = new Findings();
        AtomicInteger lines = new AtomicInteger();
        PrintStream err = System.err;
        System.setErr(new PrintStream(new OutputStream() {
            private final StringBuilder line = new StringBuilder();
            @Override public synchronized void write(int c) {
                err.write(c);
                if (c != '\n') { line.append((char) c); return; }
                if (line.indexOf("SVar 'X' not defined in Card (Clay Golem)") >= 0) lines.incrementAndGet();
                line.setLength(0);
            }
        }, true));
        Seat a;
        try { a = board(2, 5, null, "p1battlefield=" + many("Wastes", 6) + ";Clay Golem", "p0battlefield=Island;Serra Angel"); }
        finally { System.setErr(err); }
        f.check(lines.get() == 0, "no \"SVar 'X' not defined\" lines: " + lines.get());
        f.check(!a.cast("Opponent", "Clay Golem").isEmpty(), "Clay Golem still rolls its die: " + a.cast("Opponent", "Clay Golem"));
        f.done();
    }
}
