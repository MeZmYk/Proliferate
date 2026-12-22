// mtg-ar bridge tests (payability audit). GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import forge.ai.ComputerUtilMana;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.card.CardStateName;
import forge.card.mana.ManaCost;
import forge.deck.Deck;
import forge.deck.DeckSection;
import forge.game.Game;
import forge.game.GameRules;
import forge.game.GameStage;
import forge.game.GameState;
import forge.game.GameType;
import forge.game.Match;
import forge.game.card.Card;
import forge.game.card.CardState;
import forge.game.cost.CostPart;
import forge.game.cost.CostPayment;
import forge.game.mana.ManaCostBeingPaid;
import forge.game.player.Player;
import forge.game.player.RegisteredPlayer;
import forge.game.spellability.SpellAbility;
import forge.game.staticability.StaticAbility;
import forge.game.staticability.StaticAbilityMode;
import forge.game.zone.ZoneType;
import forge.item.PaperCard;
import forge.model.FModel;

/**
 * Differential payability audit (0.2.4). For realistic boards built from each Commander precon's own mana base, compares
 * an independent payability oracle (PayAuditOracle: exhaustive search over mana-ability activations, no Forge AI planner,
 * no bridge payment code) with what the bridge tells the human: the "affordable" flag (BridgeController.playableAbilities'
 * test, replicated line for line), CastWhy's cantCast reason and its "needs N more", CastWhy.realPlay ("End my turn
 * automatically"), the Auto-pay plan (ComputerUtilMana.getManaSourcesToPayCost, what InputPayMana's Auto button runs) and
 * its execution, and the X "affordableMax" (BridgeController.announceRequirements' formula + CastBack.refineX). The AI
 * seat's own "can I cast this" is the same ComputerUtilMana.canPayManaCost test.
 *
 * Run (cwd = engine/forge/forge-gui):
 *   java -cp build-payaudit;forge.jar mtgar.bridge.PayAudit inventory OUT
 *   java ... mtgar.bridge.PayAudit sweep OUT --boards N --threads 4 [--decks a;b] [--seed S]
 *   java ... mtgar.bridge.PayAudit probe OUT path/to/board.state   (one board, all rows printed)
 */
public final class PayAudit {
    private PayAudit() {}

    static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    static final List<String> PRIORITY = List.of("Mutant Menace", "The Fantastic Four", "Science!", "Avengers Assemble");

    public static void main(String[] args) throws Exception {
        System.setProperty("java.awt.headless", "true");
        String mode = args.length > 0 ? args[0] : "sweep";
        Path out = Paths.get(args.length > 1 ? args[1] : "payaudit-out");
        Files.createDirectories(out);
        Map<String, String> opt = new HashMap<>();
        for (int i = 2; i + 1 < args.length; i += 2) opt.put(args[i], args[i + 1]);
        init();
        BoardNames.watchToTheEnd();   // 0.3.3: a card Forge doesn't know makes a board worthless: said at the end
        switch (mode) {
            case "inventory" -> PayAuditInventory.run(out, opt);
            case "sweep" -> sweep(out, opt);
            case "probe" -> probe(out, args.length > 2 ? args[2] : null);
            case "buckets" -> PayAuditBuckets.run(out, opt);
            default -> System.out.println("modes: inventory | sweep | probe");
        }
        System.exit(0);
    }

    static void init() {
        forge.gui.GuiBase.setInterface(Platform.forgeGui(forge.GuiDesktop::new));
        FModel.initialize(null, null);
    }

    // ------------------------------------------------------------------ decks

    record DeckInfo(String name, String file, List<String> commanders, List<String> lands, List<String> rocks,
            List<String> spells, List<String> modifiers, Set<String> identity, boolean treasure, boolean powerstone, boolean scion, boolean gold) {}

    static List<File> preconFiles() {
        File[] fs = new File(LiveGame.PRECONS).listFiles((d, f) -> f.toLowerCase(Locale.ROOT).endsWith(".dck"));
        List<File> out = new ArrayList<>(fs == null ? List.of() : List.of(fs));
        out.sort((a, b) -> {
            int pa = prio(a.getName()), pb = prio(b.getName());
            return pa != pb ? Integer.compare(pa, pb) : a.getName().compareTo(b.getName());
        });
        return out;
    }

    static int prio(String file) {
        for (int i = 0; i < PRIORITY.size(); i++) if (file.startsWith(PRIORITY.get(i) + " [")) return i;
        return 99;
    }

    static String deckName(File f) { return f.getName().replaceAll("\\s*\\[.*$", "").replaceAll("\\.dck$", ""); }

    static Game scratchGame;
    static synchronized Card sample(String name) {
        if (scratchGame == null) scratchGame = newGame();
        PaperCard pc = FModel.getMagicDb().getCommonCards().getCard(name);
        if (pc == null) return null;
        return Card.fromPaperCard(pc, scratchGame.getPlayers().get(0));
    }

    static DeckInfo deckInfo(File f) {
        Deck d = forge.deck.io.DeckSerializer.fromFile(f);
        List<String> cmd = new ArrayList<>(), lands = new ArrayList<>(), rocks = new ArrayList<>(), spells = new ArrayList<>(), mods = new ArrayList<>();
        Set<String> identity = new LinkedHashSet<>();
        boolean treasure = false, powerstone = false, scion = false, gold = false;
        if (d.has(DeckSection.Commander)) for (Map.Entry<PaperCard, Integer> e : d.get(DeckSection.Commander)) {
            cmd.add(e.getKey().getName());
            forge.card.ColorSet cs = e.getKey().getRules().getColorIdentity();
            for (byte b : forge.card.MagicColor.WUBRG) if (cs.hasAnyColor(b)) identity.add(forge.card.MagicColor.toShortString(b));
        }
        Set<String> seenSpell = new LinkedHashSet<>();
        for (Map.Entry<PaperCard, Integer> e : d.get(DeckSection.Main)) {
            PaperCard pc = e.getKey();
            String n = pc.getName();
            String text = String.valueOf(pc.getRules().getOracleText()).toLowerCase(Locale.ROOT);
            treasure |= text.contains("treasure");
            powerstone |= text.contains("powerstone");
            scion |= text.contains("eldrazi scion") || text.contains("eldrazi spawn");
            gold |= text.contains("gold token");
            if (pc.getRules().getType().isLand()) { for (int i = 0; i < e.getValue(); i++) lands.add(n); continue; }
            Card c = sample(n);
            if (c == null) continue;
            boolean mana = !c.getManaAbilities().isEmpty() && c.isPermanent();
            if (mana) rocks.add(n);
            boolean mod = false;
            for (StaticAbility st : c.getStaticAbilities())
                if (st.checkMode(StaticAbilityMode.ReduceCost) || st.checkMode(StaticAbilityMode.RaiseCost)) mod = true;
            if (mod && c.isPermanent()) mods.add(n);
            if (handMana(c)) continue;
            seenSpell.add(n);
        }
        spells.addAll(seenSpell);
        return new DeckInfo(deckName(f), f.getName(), cmd, lands, rocks, spells, mods, identity, treasure, powerstone, scion, gold);
    }

    /** Mana abilities usable from the hand (Simian Spirit Guide): kept out of the hand (the oracle reads the battlefield). */
    static boolean handMana(Card c) {
        for (SpellAbility ma : c.getManaAbilities()) {
            if (ma.getRestrictions() != null && ma.getRestrictions().getZone() == ZoneType.Hand) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ boards

    /** A board: the state file lines (Forge GameState format) plus the commander tax. */
    static final class BoardSpec {
        String deck;
        String commander;
        int tax;                       // commander cast count before this cast (tax = 2 * tax)
        List<String> bf = new ArrayList<>();      // p0 battlefield entries (name|Tapped|SummonSick|ChosenColor:...)
        List<String> hand = new ArrayList<>();
        List<String> oppBf = new ArrayList<>(List.of("Plains", "Grizzly Bears", "Ornithopter", "Glorious Anthem"));
        int life = 40;
        long seed;

        List<String> lines() {
            List<String> l = new ArrayList<>();
            l.add("turn=3");
            l.add("activeplayer=p0");
            l.add("activephase=MAIN1");
            l.add("p0life=" + life);
            l.add("p0hand=" + String.join(";", hand));
            l.add("p0command=" + (commander == null ? "" : commander + "|IsCommander"));
            l.add("p0battlefield=" + String.join(";", bf));
            l.add("p0graveyard=Grizzly Bears;Shock");
            l.add("p0library=Plains;Plains;Plains;Plains;Plains;Plains;Plains;Plains;Plains;Plains");
            l.add("p1life=40");
            l.add("p1hand=");
            l.add("p1command=");
            l.add("p1battlefield=" + String.join(";", oppBf));
            l.add("p1graveyard=Grizzly Bears");
            l.add("p1library=Plains;Plains;Plains;Plains;Plains;Plains;Plains;Plains;Plains;Plains");
            return l;
        }

        BoardSpec copy() {
            BoardSpec b = new BoardSpec();
            b.deck = deck; b.commander = commander; b.tax = tax; b.bf = new ArrayList<>(bf); b.hand = new ArrayList<>(hand);
            b.oppBf = new ArrayList<>(oppBf); b.life = life; b.seed = seed;
            return b;
        }

        String text(String header) {
            StringBuilder sb = new StringBuilder();
            for (String h : header.split("\n")) sb.append("# ").append(h).append('\n');
            if (tax > 0) sb.append("# Commander cast ").append(tax).append(" time(s) before (tax +").append(2 * tax)
                    .append("): GameState has no key for it; PayAudit sets Player.incCommanderCast after applying the state.\n");
            for (String l : lines()) sb.append(l).append('\n');
            return sb.toString();
        }
    }

    static final String[] COLOR_NAMES = { "white", "blue", "black", "red", "green" };

    static BoardSpec randomBoard(DeckInfo d, Random r) {
        BoardSpec b = new BoardSpec();
        b.deck = d.name();
        b.commander = d.commanders().isEmpty() ? null : d.commanders().get(0);
        b.tax = new int[] { 0, 0, 1, 2 }[r.nextInt(4)];
        int nl = 2 + r.nextInt(7);
        List<String> lands = new ArrayList<>(d.lands());
        Collections.shuffle(lands, r);
        for (int i = 0; i < Math.min(nl, lands.size()); i++) b.bf.add(decorate(lands.get(i), r, d, false));
        List<String> rocks = new ArrayList<>(d.rocks());
        Collections.shuffle(rocks, r);
        int nr = r.nextInt(4);
        for (int i = 0; i < Math.min(nr, rocks.size()); i++) b.bf.add(decorate(rocks.get(i), r, d, true));
        if (d.treasure() && r.nextInt(3) == 0) for (int i = 0, n = 1 + r.nextInt(2); i < n; i++) b.bf.add("T:c_a_treasure_sac");
        if (d.powerstone() && r.nextInt(3) == 0) for (int i = 0, n = 1 + r.nextInt(2); i < n; i++) b.bf.add("T:c_a_powerstone" + (r.nextInt(4) == 0 ? "|Tapped" : ""));
        if (d.scion() && r.nextInt(3) == 0) b.bf.add("T:c_1_1_eldrazi_scion_sac" + (r.nextInt(2) == 0 ? "|SummonSick" : ""));
        if (d.gold() && r.nextInt(3) == 0) b.bf.add("T:c_a_gold_sac");
        if (!d.modifiers().isEmpty() && r.nextInt(10) < 3) b.bf.add(d.modifiers().get(r.nextInt(d.modifiers().size())));
        int inc = r.nextInt(20);
        if (inc == 0) b.oppBf.add("Thalia, Guardian of Thraben");
        else if (inc == 1) b.oppBf.add("Sphere of Resistance");
        b.hand.addAll(d.spells());
        if (r.nextInt(12) == 0) b.life = 2 + r.nextInt(4);   // low life: pain lands, Phyrexian mana, life costs
        return b;
    }

    static String decorate(String name, Random r, DeckInfo d, boolean rock) {
        StringBuilder sb = new StringBuilder(name);
        Card c = sample(name);
        if (r.nextInt(5) == 0) sb.append("|Tapped");
        if (rock && c != null && c.isCreature() && r.nextInt(5) < 2) sb.append("|SummonSick");
        if (c != null && needsChosenColor(c)) {
            List<String> ids = new ArrayList<>(d.identity());
            String col = ids.isEmpty() ? "green" : COLOR_NAMES["WUBRG".indexOf(ids.get(r.nextInt(ids.size())))];
            sb.append("|ChosenColor:").append(col);
        }
        return sb.toString();
    }

    static boolean needsChosenColor(Card c) {
        for (SpellAbility ma : c.getManaAbilities())
            for (SpellAbility s = ma; s != null; s = s.getSubAbility())
                if (s.getManaPart() != null && s.getManaPart().getOrigProduced().contains("Chosen")) return true;
        return false;
    }

    // ------------------------------------------------------------------ games

    static Game newGame() {
        List<RegisteredPlayer> players = new ArrayList<>();
        Deck d1 = new Deck();
        players.add(new RegisteredPlayer(d1).setPlayer(new LobbyPlayerAi("You", null)));
        players.add(new RegisteredPlayer(d1).setPlayer(new LobbyPlayerAi("Opp", null)));
        GameRules rules = new GameRules(GameType.Commander);
        Match match = new Match(rules, players, "PayAudit");
        Game game = new Game(players, rules, match);
        game.setAge(GameStage.Play);
        return game;
    }

    /** Build the board (must run on a "Game" thread: GameState applies synchronously there). */
    static Game build(BoardSpec b) {
        Game game = newGame();
        GameState gs = new GameState();
        gs.parse(b.lines());
        gs.applyToGame(game);
        Player p = game.getPlayers().get(0);
        for (Card c : p.getCardsIn(ZoneType.Command)) if (c.isCommander()) for (int i = 0; i < b.tax; i++) p.incCommanderCast(c);
        return game;
    }

    // ------------------------------------------------------------------ the product's view (replicated / called)

    record Offer(SpellAbility sa, boolean affordable) {}

    /** false (-Dpayaudit.fixed=false): the 0.2.3 replica without ChainPay. */
    static final boolean FIXED = !"false".equals(System.getProperty("payaudit.fixed"));

    /** BridgeController.playableAbilities (0.2.3, BridgeController.java:1074-1124; 0.2.4 working tree: + ChainPay, 1112-1153), line for line, for hand/command/battlefield. */
    static List<BridgeController.Playable> playable(Game game, Player player) {
        List<Card> cards = new ArrayList<>();
        cards.addAll(player.getCardsIn(List.of(ZoneType.Hand, ZoneType.Graveyard)));
        cards.addAll(game.getCardsIn(List.of(ZoneType.Battlefield, ZoneType.Command)));
        List<BridgeController.Playable> result = new ArrayList<>();
        int[] xAvail = { -1 };
        ChainPay.Board[] board = { null };
        player.runWithController(() -> {
            for (Card card : cards) {
                for (SpellAbility sa : card.getAllPossibleAbilities(player, true)) {
                    if (!forge.ai.ComputerUtilAbility.isFullyTargetable(sa)) continue;
                    if (sa.getApi() == forge.game.ability.ApiType.RollPlanarDice && card.getOwner() != player) continue;
                    boolean xCost = sa.getPayCosts() != null && sa.getPayCosts().hasManaCost() && sa.getPayCosts().getTotalMana().countX() > 0;
                    if (!xCost && !sa.checkRestrictions(player)) continue;
                    if (sa.isManaAbility()) {
                        if (card.isInZone(ZoneType.Battlefield) && card.getController() == player) result.add(new BridgeController.Playable(sa, true));
                        continue;
                    }
                    boolean affordable = sa.getPayCosts() == null || !sa.getPayCosts().hasManaCost()
                            || ComputerUtilMana.canPayManaCost(sa, player, 0, false);
                    // 0.2.4 resweep (FIXED=true, default): BridgeController.playableAbilities as it is now (ChainPay when Forge says no)
                    ChainPay.Verdict chain = null;
                    if (!affordable && FIXED) {
                        if (board[0] == null) board[0] = ChainPay.board(player);
                        chain = ChainPay.check(board[0], sa, player, null).verdict();
                        if (chain == ChainPay.Verdict.YES) affordable = true;
                    }
                    if (affordable && xCost) {
                        if (xAvail[0] < 0) xAvail[0] = Math.max(0, ComputerUtilMana.getAvailableManaEstimate(player, true));
                        if (!CastWhy.realPlay(sa, player, true, xAvail[0])) affordable = false;
                    }
                    result.add(new BridgeController.Playable(sa, affordable, chain));
                }
            }
        }, new PlayerControllerAi(game, player, player.getOriginalLobbyPlayer()));
        return result;
    }

    static int estimate(Game game, Player p) {
        int[] a = { 0 };
        p.runWithController(() -> a[0] = ComputerUtilMana.getAvailableManaEstimate(p, true), new PlayerControllerAi(game, p, p.getOriginalLobbyPlayer()));
        return a[0];
    }

    /** BridgeController.announceRequirements' X estimate (genericReduction left at 0: no reducer on these rows), then refineX. */
    static int productXMax(Game game, Player p, SpellAbility sa) {
        try {
            ManaCost mana = sa.getPayCosts().getTotalMana();
            int total = estimate(game, p);
            int affordable = Math.max(0, (total - mana.getCMC() + genericReduction(game, p, sa, mana)) / Math.max(1, mana.countX()));
            return CastBack.refineX(p, sa, affordable);
        } catch (RuntimeException e) { return -1; }
    }

    /** BridgeController.genericReduction (0.2.3, BridgeController.java:215-232), line for line. */
    static int genericReduction(Game game, Player player, SpellAbility ability, ManaCost mana) {
        try {
            Card host = ability.getHostCard();
            if (host == null || !ability.isSpell() || ability.isCastFaceDown() || ability.getActivatingPlayer() == null
                    || host.hasKeyword(forge.game.keyword.Keyword.DELVE) || host.hasKeyword(forge.game.keyword.Keyword.CONVOKE)
                    || host.hasKeyword(forge.game.keyword.Keyword.IMPROVISE) || host.hasKeyword(forge.game.keyword.Keyword.ASSIST)
                    || ability.hasParam("TapCreaturesForMana")) return 0;
            final int extra = 20;
            ManaCostBeingPaid probe = new ManaCostBeingPaid(mana);
            probe.increaseGenericMana(extra);
            int before = probe.getConvertedManaCost();
            player.runWithController(() -> forge.game.cost.CostAdjustment.adjust(probe, ability, player,
                    new forge.game.card.CardCollection(), true, false), new PlayerControllerAi(game, player, player.getOriginalLobbyPlayer()));
            return Math.max(0, Math.min(extra, before - probe.getConvertedManaCost()));
        } catch (RuntimeException e) {
            return 0;
        }
    }

    // ------------------------------------------------------------------ one board

    static final Pattern NEEDS = Pattern.compile("(?:needs (\\d+) more|looks (\\d+) short)");

    /** Rows of disagreement (and a few counters) for one board. */
    static final class BoardResult {
        final List<JsonObject> rows = new ArrayList<>();
        int abilities, spells, payableOracle, compared, skipped, undecided, autoExec;
        String error;
    }

    static boolean hasModifier(Player p) {
        for (Card c : p.getGame().getCardsIn(ZoneType.Battlefield)) for (StaticAbility st : c.getStaticAbilities())
            if (st.checkMode(StaticAbilityMode.ReduceCost) || st.checkMode(StaticAbilityMode.RaiseCost)) return true;
        return false;
    }

    /** Options of a spell ability that the oracle can't model: then it is skipped. */
    static String unsupported(SpellAbility sa) {
        Card h = sa.getHostCard();
        if (sa.isSpell() && h != null && (h.hasKeyword(forge.game.keyword.Keyword.CONVOKE) || h.hasKeyword(forge.game.keyword.Keyword.DELVE)
                || h.hasKeyword(forge.game.keyword.Keyword.IMPROVISE) || h.hasKeyword(forge.game.keyword.Keyword.ASSIST))) return "convoke/delve/improvise";
        if (sa.getPayCosts() == null || !sa.getPayCosts().hasManaCost()) return "no mana cost";
        for (CostPart part : sa.getPayCosts().getCostParts())
            if (part instanceof forge.game.cost.CostTapType || part instanceof forge.game.cost.CostUntapType
                    || (part instanceof forge.game.cost.CostSacrifice cs && !cs.payCostFromSource())) return "taps/sacrifices other permanents";
        if (sa.isManaAbility()) return "mana ability";
        if (sa.getMayPlay() != null && (sa.getMayPlay().hasParam("MayPlayIgnoreColor") || sa.getMayPlay().hasParam("MayPlayIgnoreType"))) return "spend as any type";
        return null;
    }

    static BoardResult evaluate(BoardSpec spec, boolean autoExec, Set<String> only) {
        BoardResult br = new BoardResult();
        Game game = build(spec);
        Player p = game.getPlayers().get(0);
        List<BridgeController.Playable> playable = playable(game, p);
        Map<Integer, String> why = CastWhy.record(game, p, playable);
        int avail = estimate(game, p);
        boolean mod = hasModifier(p);
        // per card: any option the oracle can pay (CastWhy speaks per card)
        Map<Integer, Boolean> cardOraclePays = new HashMap<>();
        Map<Integer, JsonObject> cardRow = new HashMap<>();
        List<Object[]> execCandidates = new ArrayList<>();
        for (BridgeController.Playable pl : playable) {
            SpellAbility sa = pl.sa();
            if (sa.isManaAbility() || sa.getHostCard() == null) continue;
            Card host = sa.getHostCard();
            if (only != null && !only.contains(host.getName())) continue;
            br.abilities++;
            if (sa.isSpell()) br.spells++;
            String uns = unsupported(sa);
            if (uns != null) { br.skipped++; continue; }
            if (!CostPayment.canPayAdditionalCosts(sa.getPayCosts(), sa, false)) { br.skipped++; continue; }
            boolean selfSource = sa.getPayCosts().hasTapCost() || selfSac(sa);
            PayAuditOracle.Board ob = PayAuditOracle.read(p, selfSource && host.isInZone(ZoneType.Battlefield) ? host : null);
            ManaCostBeingPaid[] cost = { null };
            p.runWithController(() -> cost[0] = ComputerUtilMana.calculateManaCost(sa.getPayCosts(), sa, p, true, 0, false),
                    new PlayerControllerAi(game, p, p.getOriginalLobbyPlayer()));
            PayAuditOracle.Demand dem = PayAuditOracle.demand(cost[0], sa);
            ManaCost total = sa.getPayCosts().getTotalMana();
            int xs = total == null ? 0 : total.countX();
            int xMin = xs > 0 && !(host.isArtifact() && !host.isCreature()) ? 1 : 0;
            String xColor = sa.hasParam("XColor") ? sa.getParam("XColor") : null;
            PayAuditOracle.Result r0 = PayAuditOracle.solve(ob, xMin > 0 ? PayAuditOracle.withX(dem, xs * xMin, xColor) : dem);
            if (r0.undecided) { br.undecided++; continue; }
            boolean exact = !ob.boosters && ob.unmodelled.isEmpty();
            br.compared++;
            if (r0.payable) br.payableOracle++;
            cardOraclePays.merge(host.getId(), r0.payable, Boolean::logicalOr);
            boolean aff = pl.affordable();
            boolean real = CastWhy.realPlay(sa, p, aff, avail);
            JsonObject base = new JsonObject();
            base.addProperty("deck", spec.deck);
            base.addProperty("card", host.getName());
            base.addProperty("zone", host.getZone() == null ? "?" : host.getZone().getZoneType().name());
            base.addProperty("option", optionText(sa));
            base.addProperty("cost", cost[0].toString());
            base.addProperty("x", xs);
            base.addProperty("tax", spec.tax);
            base.addProperty("modifier", mod);
            base.addProperty("exact", exact);
            if (!ob.unmodelled.isEmpty()) base.addProperty("unmodelled", String.join(",", ob.unmodelled));
            base.addProperty("oraclePays", r0.payable);
            if (r0.payable) base.addProperty("witness", PayAuditOracle.witnessText(r0.witness));
            base.addProperty("chain", PayAuditOracle.usesChain(r0.witness));
            base.addProperty("affordable", aff);
            if (pl.chain() != null) base.addProperty("chainPay", pl.chain().name());
            base.addProperty("realPlay", real);
            base.addProperty("estimate", avail);
            base.addProperty("seed", spec.seed);
            List<String> kinds = new ArrayList<>();
            if (r0.payable && !aff) kinds.add("AFFORDABLE_FALSE_NEGATIVE");
            if (!r0.payable && aff && exact) kinds.add("AFFORDABLE_FALSE_POSITIVE");
            if (r0.payable && !real) kinds.add("REALPLAY_FALSE_NEGATIVE");
            if (!r0.payable && real && exact) kinds.add("REALPLAY_FALSE_POSITIVE");
            // 0.2.4 resweep: ChainPay's own claims checked against the oracle
            if (pl.chain() == ChainPay.Verdict.YES && !r0.payable && exact) kinds.add("CHAINPAY_YES_ORACLE_NO");
            if (pl.surelyNot() && r0.payable) kinds.add("SURELY_NOT_BUT_PAYABLE");
            // Auto-pay: the plan InputPayMana's Auto button would run (at X = xMin)
            if (r0.payable) {
                ManaCostBeingPaid c = new ManaCostBeingPaid(cost[0]);
                if (xs > 0 && xMin > 0) c.increaseGenericMana(xs * xMin);
                Object[] plan = { null };
                p.runWithController(() -> plan[0] = ComputerUtilMana.getManaSourcesToPayCost(new ManaCostBeingPaid(c), sa, p, false),
                        new PlayerControllerAi(game, p, p.getOriginalLobbyPlayer()));
                // 0.2.4: the payment prompt offers ChainPay's Auto when Forge has no plan (HeadlessGui.java:1129-1139)
                boolean chainAuto = false;
                if (plan[0] == null && FIXED) {
                    ChainPay.Result cr = ChainPay.check(ChainPay.board(p), sa, p, new ManaCostBeingPaid(c));
                    chainAuto = cr.verdict() == ChainPay.Verdict.YES;
                }
                base.addProperty("autoPlan", plan[0] != null || chainAuto);
                if (chainAuto) base.addProperty("chainAuto", true);
                if (plan[0] == null && !chainAuto) kinds.add("AUTOPAY_NO_PLAN");
                // ChainPay's Auto (no Forge plan) runs through the payment prompt (ChainPay.execute): checked live, not here
                if (!chainAuto) execCandidates.add(new Object[] { sa, base });
            }
            // X: the largest X the question says is affordable vs the oracle's
            if (xs > 0 && (pl.chain() == ChainPay.Verdict.YES || ComputerUtilMana.canPayManaCost(sa, p, 0, false))) {
                int ox = PayAuditOracle.maxX(ob, dem, xColor, xs, 20);
                int px = productXMax(game, p, sa);
                base.addProperty("xMaxOracle", ox);
                base.addProperty("xMaxProduct", px);
                if (exact && ox >= 0 && px >= 0 && px != Math.min(ox, 20) && !(px > 20 && ox == 20)) kinds.add(px < ox ? "XMAX_LOW" : "XMAX_HIGH");
            }
            cardRow.putIfAbsent(host.getId(), base);
            for (String k : kinds) { JsonObject row = base.deepCopy(); row.addProperty("kind", k); br.rows.add(row); }
        }
        // CastWhy: per card in hand / command zone
        for (Map.Entry<Integer, String> e : why.entrySet()) {
            JsonObject base = cardRow.get(e.getKey());
            if (base == null) continue;   // not offered, or skipped
            String reason = e.getValue();
            boolean unsure = reason.startsWith("Might not be enough mana");
            if (!reason.startsWith("Not enough mana") && !unsure) continue;
            boolean pays = Boolean.TRUE.equals(cardOraclePays.get(e.getKey()));
            JsonObject row = base.deepCopy();
            row.addProperty("cantCast", reason);
            if (pays) { row.addProperty("kind", unsure ? "CANTCAST_UNSURE_BUT_PAYABLE" : "CANTCAST_BUT_PAYABLE"); br.rows.add(row); continue; }
            if (!base.get("exact").getAsBoolean()) continue;
            Matcher m = NEEDS.matcher(reason);
            if (m.find() && base.get("x").getAsInt() == 0) {
                int stated = Integer.parseInt(m.group(1) != null ? m.group(1) : m.group(2));
                Card host = findCard(game, e.getKey());
                SpellAbility which = null;   // the option CastWhy explains: the first unaffordable spell of the card (CastWhy.java:65)
                for (BridgeController.Playable pl : playable) if (!pl.sa().isManaAbility() && pl.sa().getHostCard() != null && pl.sa().getHostCard().getId() == e.getKey()
                        && !pl.affordable() && (pl.sa().isSpell() || pl.sa().isLandAbility())) { which = pl.sa(); break; }
                int[] truth = trueShortfall(game, p, which);
                row.addProperty("needsStated", stated);
                row.addProperty("needsTrue", truth[0]);
                row.addProperty("needsTrueColourless", truth[1]);
                if (which != null) row.addProperty("option", optionText(which));
                int hi = truth[1] < 0 ? Integer.MAX_VALUE : Math.max(truth[0], truth[1]);
                if (truth[0] > 0 && stated < truth[0]) { row.addProperty("kind", "NEEDS_N_LOW"); br.rows.add(row); }
                else if (truth[0] > 0 && stated > hi) { row.addProperty("kind", "NEEDS_N_HIGH"); br.rows.add(row); }
            }
            if (reason.contains("no untapped source of yours makes")) {
                // is the named colour really unavailable? (a chain or a filter can make it)
                JsonObject r2 = row.deepCopy();
                String col = reason.replaceAll(".*makes ", "").replace(")", "");
                if (colourReachable(p, col)) { r2.addProperty("kind", "NO_SOURCE_COLOUR_FALSE"); br.rows.add(r2); }
            }
        }
        // Auto-pay execution (real engine, a fresh copy of the board per payment): a few per board
        if (autoExec && !execCandidates.isEmpty()) {
            Collections.shuffle(execCandidates, new Random(spec.seed));
            execCandidates.sort((a, b) -> Boolean.compare(!((JsonObject) a[1]).get("affordable").getAsBoolean(), !((JsonObject) b[1]).get("affordable").getAsBoolean()) * -1);
            for (int i = 0; i < Math.min(2, execCandidates.size()); i++) {
                SpellAbility sa = (SpellAbility) execCandidates.get(i)[0];
                JsonObject base = (JsonObject) execCandidates.get(i)[1];
                Boolean ok = autoPay(spec, sa);
                br.autoExec++;
                if (ok != null && !ok) { JsonObject row = base.deepCopy(); row.addProperty("kind", "AUTOPAY_EXEC_FAILS"); br.rows.add(row); }
            }
        }
        return br;
    }

    static Card findCard(Game g, int id) {
        for (Card c : g.getCardsInGame()) if (c.getId() == id) return c;
        return null;
    }

    static boolean selfSac(SpellAbility sa) {
        for (CostPart part : sa.getPayCosts().getCostParts()) if (part instanceof forge.game.cost.CostSacrifice cs && cs.payCostFromSource()) return true;
        return false;
    }

    /** The true "needs N more" for a card: the fewest generic mana that makes any of its offered spells payable. */
    static int[] trueShortfall(Game game, Player p, SpellAbility sa) {
        if (sa == null || !sa.isSpell() || unsupported(sa) != null) return new int[] { -1, -1 };
        ManaCostBeingPaid[] cost = { null };
        p.runWithController(() -> cost[0] = ComputerUtilMana.calculateManaCost(sa.getPayCosts(), sa, p, true, 0, false),
                new PlayerControllerAi(game, p, p.getOriginalLobbyPlayer()));
        PayAuditOracle.Board b = PayAuditOracle.read(p, null);
        PayAuditOracle.Demand d = PayAuditOracle.demand(cost[0], sa);
        return new int[] { PayAuditOracle.shortfall(b, d, 63), PayAuditOracle.shortfall(b, d, 32) };
    }

    static boolean colourReachable(Player p, String colours) {
        PayAuditOracle.Board b = PayAuditOracle.read(p, null);
        for (String part : colours.split(" or |, ")) {
            String c = part.trim();
            int idx = List.of(COLOR_NAMES).indexOf(c);
            if (idx < 0) continue;
            byte bit = forge.card.MagicColor.WUBRG[idx];
            PayAuditOracle.Demand d = new PayAuditOracle.Demand();
            d.shards.add(forge.card.mana.ManaCostShard.valueOf(bit));
            if (PayAuditOracle.solve(b, d, 50_000).payable) return true;
        }
        return false;
    }

    /** Run Forge's Auto payment for real on a fresh copy of the board: true when it paid the whole cost. */
    static Boolean autoPay(BoardSpec spec, SpellAbility orig) {
        try {
            Game g = build(spec);
            Player p = g.getPlayers().get(0);
            Card host = null;
            for (Card c : g.getCardsInGame()) if (c.getName().equals(orig.getHostCard().getName()) && c.getZone() != null
                    && c.getZone().getZoneType() == orig.getHostCard().getZone().getZoneType()) { host = c; break; }
            if (host == null) return null;
            SpellAbility sa = null;
            String want = optionText(orig);
            for (SpellAbility s : host.getAllPossibleAbilities(p, true)) if (optionText(s).equals(want)) { sa = s; break; }
            if (sa == null) return null;
            SpellAbility fsa = sa;
            boolean[] ok = { false };
            p.runWithController(() -> {
                ManaCostBeingPaid cost = ComputerUtilMana.calculateManaCost(fsa.getPayCosts(), fsa, p, true, 0, false);
                ManaCost total = fsa.getPayCosts().getTotalMana();
                Card h = fsa.getHostCard();
                if (total.countX() > 0 && !(h.isArtifact() && !h.isCreature())) cost.increaseGenericMana(total.countX());
                ok[0] = ComputerUtilMana.payManaCost(cost, fsa, p, false) && cost.isPaid();
            }, new PlayerControllerAi(g, p, p.getOriginalLobbyPlayer()));
            return ok[0];
        } catch (RuntimeException e) {
            return null;
        }
    }

    static String optionText(SpellAbility sa) {
        String d = sa.getDescription() == null ? "" : sa.getDescription();
        d = d.replaceAll("\\s+", " ").trim();
        if (d.length() > 90) d = d.substring(0, 87) + "...";
        return (sa.isSpell() ? "spell" : "ability") + ": " + d;
    }

    // ------------------------------------------------------------------ sweep

    static void sweep(Path out, Map<String, String> opt) throws Exception {
        int boardsPerDeck = Integer.parseInt(opt.getOrDefault("--boards", "40"));
        int threads = Math.min(4, Integer.parseInt(opt.getOrDefault("--threads", "3")));
        long seed0 = Long.parseLong(opt.getOrDefault("--seed", "20261220"));
        int exec = Integer.parseInt(opt.getOrDefault("--autoexec", "1"));
        List<File> files = preconFiles();
        if (opt.containsKey("--decks")) {
            List<String> want = List.of(opt.get("--decks").split(";"));
            files.removeIf(f -> !want.contains(deckName(f)));
        }
        if (opt.containsKey("--limit")) files = files.subList(0, Math.min(files.size(), Integer.parseInt(opt.get("--limit"))));
        Path rowsFile = out.resolve("rows.jsonl"), boardsFile = out.resolve("boards.jsonl");
        PrintWriter rows = new PrintWriter(Files.newBufferedWriter(rowsFile, StandardCharsets.UTF_8));
        PrintWriter boards = new PrintWriter(Files.newBufferedWriter(boardsFile, StandardCharsets.UTF_8));
        PrintWriter log = new PrintWriter(Files.newBufferedWriter(out.resolve("progress.log"), StandardCharsets.UTF_8), true);
        AtomicInteger done = new AtomicInteger(), nboards = new AtomicInteger(), nrows = new AtomicInteger(), errs = new AtomicInteger();
        AtomicLong abilities = new AtomicLong(), compared = new AtomicLong(), skipped = new AtomicLong(), undecided = new AtomicLong(), execs = new AtomicLong();
        Map<String, Integer> kindCount = new ConcurrentHashMap<>();
        long t0 = System.currentTimeMillis();
        AtomicInteger tn = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(threads, r -> {
            Thread t = new Thread(r, "Game-PayAudit-" + tn.incrementAndGet());
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            return t;
        });
        final List<File> fl = files;
        for (File f : fl) {
            pool.execute(() -> {
                DeckInfo d;
                try { d = deckInfo(f); } catch (RuntimeException e) { log.println("deck error " + f.getName() + ": " + e); errs.incrementAndGet(); return; }
                Random r = new Random(seed0 ^ f.getName().hashCode());
                int per = prio(f.getName()) < 99 ? boardsPerDeck * 3 : boardsPerDeck;
                for (int i = 0; i < per; i++) {
                    BoardSpec b = randomBoard(d, r);
                    b.seed = r.nextLong();
                    BoardResult br;
                    try { br = evaluate(b, exec > 0, null); }
                    catch (Throwable e) {
                        errs.incrementAndGet();
                        JsonObject j = new JsonObject();
                        j.addProperty("deck", d.name()); j.addProperty("error", String.valueOf(e)); j.addProperty("board", String.join(" ", b.lines()));
                        synchronized (boards) { boards.println(GSON.toJson(j)); }
                        continue;
                    }
                    nboards.incrementAndGet();
                    abilities.addAndGet(br.abilities); compared.addAndGet(br.compared); skipped.addAndGet(br.skipped); undecided.addAndGet(br.undecided); execs.addAndGet(br.autoExec);
                    JsonObject bj = new JsonObject();
                    bj.addProperty("deck", d.name()); bj.addProperty("seed", b.seed); bj.addProperty("tax", b.tax); bj.addProperty("life", b.life);
                    JsonArray bf = new JsonArray(); for (String s : b.bf) bf.add(s); bj.add("bf", bf);
                    JsonArray opp = new JsonArray(); for (String s : b.oppBf) opp.add(s); bj.add("oppBf", opp);
                    bj.addProperty("abilities", br.abilities); bj.addProperty("compared", br.compared); bj.addProperty("rows", br.rows.size());
                    synchronized (boards) { boards.println(GSON.toJson(bj)); }
                    synchronized (rows) {
                        for (JsonObject row : br.rows) {
                            row.add("bf", bf);
                            if (!b.oppBf.equals(new BoardSpec().oppBf)) row.add("oppBf", opp);
                            row.addProperty("life", b.life);
                            rows.println(GSON.toJson(row));
                            kindCount.merge(row.get("kind").getAsString(), 1, Integer::sum);
                            nrows.incrementAndGet();
                        }
                    }
                }
                rows.flush(); boards.flush();
                int n = done.incrementAndGet();
                log.printf("%s [%d/%d] %s boards=%d abilities=%d compared=%d rows=%d errors=%d %ds kinds=%s%n",
                        java.time.LocalTime.now().withNano(0), n, fl.size(), d.name(), nboards.get(), abilities.get(), compared.get(), nrows.get(), errs.get(),
                        (System.currentTimeMillis() - t0) / 1000, new TreeMap<>(kindCount));
            });
        }
        pool.shutdown();
        pool.awaitTermination(30, TimeUnit.HOURS);
        rows.close(); boards.close();
        JsonObject sum = new JsonObject();
        sum.addProperty("decks", fl.size()); sum.addProperty("boards", nboards.get()); sum.addProperty("abilitiesSeen", abilities.get());
        sum.addProperty("compared", compared.get()); sum.addProperty("skipped", skipped.get()); sum.addProperty("undecided", undecided.get());
        sum.addProperty("autoPayExecutions", execs.get()); sum.addProperty("rows", nrows.get()); sum.addProperty("errors", errs.get());
        sum.addProperty("seconds", (System.currentTimeMillis() - t0) / 1000);
        sum.add("kinds", GSON.toJsonTree(new TreeMap<>(kindCount)));
        Files.writeString(out.resolve("summary.json"), new GsonBuilder().setPrettyPrinting().create().toJson(sum));
        log.println("DONE " + sum);
    }

    // ------------------------------------------------------------------ probe one board

    static void probe(Path out, String stateFile) throws Exception {
        List<String> lines = Files.readAllLines(Paths.get(stateFile));
        BoardSpec b = fromLines(lines);
        Object lock = new Object();
        BoardResult[] res = { null };
        Throwable[] err = { null };
        Thread t = new Thread(() -> {
            try {
                res[0] = evaluate(b, true, null);
                Game g = build(b);
                Player p = g.getPlayers().get(0);
                PayAuditOracle.Board ob = PayAuditOracle.read(p, null);
                for (PayAuditOracle.Option o : ob.options) System.out.println("  source: " + o.label + (o.repeatable ? " (repeatable)" : ""));
                if (!ob.unmodelled.isEmpty()) System.out.println("  unmodelled: " + ob.unmodelled);
            } catch (Throwable e) { err[0] = e; }
        }, "Game-PayAudit-probe");
        t.start(); t.join();
        if (err[0] != null) { err[0].printStackTrace(); return; }
        BoardResult br = res[0];
        System.out.println("abilities=" + br.abilities + " compared=" + br.compared + " skipped=" + br.skipped + " oraclePayable=" + br.payableOracle);
        for (JsonObject r : br.rows) System.out.println("  " + GSON.toJson(r));
    }

    /** A BoardSpec from a state file written by this audit (p0 hand / battlefield / command, life, tax comment). */
    static BoardSpec fromLines(List<String> lines) {
        BoardSpec b = new BoardSpec();
        b.hand.clear(); b.bf.clear();
        for (String l : lines) {
            if (l.startsWith("# Commander cast ")) b.tax = Integer.parseInt(l.replaceAll("# Commander cast (\\d+).*", "$1"));
            else if (l.startsWith("p0hand=")) { String v = l.substring(7); if (!v.isEmpty()) b.hand.addAll(List.of(v.split(";"))); }
            else if (l.startsWith("p0battlefield=")) { String v = l.substring(14); if (!v.isEmpty()) b.bf.addAll(List.of(v.split(";"))); }
            else if (l.startsWith("p0command=")) { String v = l.substring(10); b.commander = v.isEmpty() ? null : v.replace("|IsCommander", ""); }
            else if (l.startsWith("p0life=")) b.life = Integer.parseInt(l.substring(7));
            else if (l.startsWith("p1battlefield=")) { b.oppBf.clear(); String v = l.substring(14); if (!v.isEmpty()) b.oppBf.addAll(List.of(v.split(";"))); }
            else if (l.startsWith("# deck: ")) b.deck = l.substring(8).trim();
        }
        return b;
    }

    static void writeLines(Path p, List<String> lines) throws IOException {
        Files.write(p, lines, StandardCharsets.UTF_8);
    }

    static Map<String, Object> mapOf(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(String.valueOf(kv[i]), kv[i + 1]);
        return m;
    }

    @SuppressWarnings("unused")
    private static List<CardState> states(Card c) {
        List<CardState> out = new ArrayList<>();
        for (CardStateName n : c.getStates()) out.add(c.getState(n));
        return out;
    }
}
