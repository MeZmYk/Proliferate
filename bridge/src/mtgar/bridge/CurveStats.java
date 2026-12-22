// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.LongAdder;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import forge.deck.Deck;
import forge.game.Game;
import forge.game.GameStage;
import forge.game.card.Card;
import forge.game.event.GameEvent;
import forge.game.event.GameEventCardChangeZone;
import forge.game.event.GameEventLandPlayed;
import forge.game.event.GameEventSpellAbilityCast;
import forge.game.event.GameEventTurnBegan;
import forge.game.event.GameEventTurnPhase;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.spellability.SpellAbilityStackInstance;
import forge.game.zone.ZoneType;

/**
 * R10 real curve, measured: what the deck really did in games. Counters per game and player (Tracker, fed by
 * ManaWatcher in deck-tester games and by SandboxSupport in practice games), the per-deck store (real-curve.json next
 * to records.json; memory only on a --quiet test server without --records) and the Deck Lab route:
 *   POST /api/curve           {"text","commanders","name","format"} | {"file"} | {"precon"} -> RealCurve's static
 *                             analysis + "measured" (the stored games of this list) + "baseline" (the bundled precons)
 *   GET  /api/curve/baseline  the baseline file (bridge/web/app/data/real-curve-baseline.json)
 *
 * Per game and player ("curve" in ManaWatcher's stats, one compact record per stored game):
 *   fp      own turn of the first proactive play: the first nonland permanent SPELL cast that is not a mana source
 *           and not removal (RealCurve role not ramp / reactive / wipe): creatures, planeswalkers, equipment, value
 *           artifacts and enchantments, the commander. 0 = none yet. fpCard = its name.
 *   avail   own turns 1-6: mana the player could make that turn = the untapped mana sources at the start of their
 *           first main phase (each counted at what it makes: Sol Ring 2), plus each untapped land played that turn
 *   spent   own turns 1-6: mana paid for spells and abilities from the start of that own turn until their next one
 *           (so instants on opponents' turns count; rituals and treasures can push it over avail, the share caps it)
 *   held    nonland card -> [own turn it could first be cast (opening hand = 1), own turn it was cast or -1 = never];
 *           first copy of each name only
 *   cmd     own turn the commander was first cast (0 = never); turns = own turns started
 * The hooks only read the game (Forge plays it); their own time is summed in NANOS so the cost can be measured.
 */
final class CurveStats {
    private CurveStats() {}

    static final int TURNS = 6;
    /** Time spent inside the trackers (all games of this JVM), for the speed check. */
    static final LongAdder NANOS = new LongAdder();

    // ================================================================== per game

    /** Counts for every player of a game (only = null), or for one player (practice: the human). */
    static final class Tracker {
        private final Game game;
        private final Player only;
        private final Map<Player, PS> players = new HashMap<>();
        private boolean opened = false;

        Tracker(Game game, Player only) {
            this.game = game;
            this.only = only;
            // 0.3.3 (undo audit #6): an undone and recast spell counts once (the records are kept in place: callers hold them)
            UndoSupport.journal(game, new UndoSupport.Journal() {
                public Object save() {
                    Map<Player, Object[]> m = new HashMap<>();
                    for (Map.Entry<Player, PS> e : players.entrySet()) {
                        PS s = e.getValue();
                        m.put(e.getKey(), new Object[] {s.o.deepCopy(), s.own, s.mainSeen, s.fp});
                    }
                    return new Object[] {m, opened};
                }
                @SuppressWarnings("unchecked")
                public void restore(Object saved) {
                    Object[] all = (Object[]) saved;
                    Map<Player, Object[]> m = (Map<Player, Object[]>) all[0];
                    opened = (Boolean) all[1];
                    for (Map.Entry<Player, PS> e : players.entrySet()) {
                        Object[] v = m.get(e.getKey());
                        e.getValue().restore(v == null ? new PS().o : (JsonObject) v[0], v == null ? 0 : (Integer) v[1],
                                v != null && (Boolean) v[2], v != null && (Boolean) v[3]);
                    }
                }
            });
        }

        private static final class PS {
            final JsonObject o = new JsonObject();
            final JsonArray avail = new JsonArray(), spent = new JsonArray();
            final JsonObject held = new JsonObject();
            int own = 0;
            boolean mainSeen = false, fp = false;

            PS() {
                for (int i = 0; i < TURNS; i++) { avail.add(0); spent.add(0); }
                o.addProperty("fp", 0);
                o.add("avail", avail);
                o.add("spent", spent);
                o.add("held", held);
                o.addProperty("cmd", 0);
                o.addProperty("turns", 0);
            }

            void add(JsonArray a, int i, int n) { a.set(i, new com.google.gson.JsonPrimitive(a.get(i).getAsInt() + n)); }

            /** 0.3.3 (undo audit #6): back to a saved copy, in place (o, avail, spent and held stay the same objects). */
            void restore(JsonObject from, int own, boolean mainSeen, boolean fp) {
                JsonArray fa = from.getAsJsonArray("avail"), fs = from.getAsJsonArray("spent");
                for (int i = 0; i < TURNS; i++) {
                    avail.set(i, fa.get(i).deepCopy());
                    spent.set(i, fs.get(i).deepCopy());
                }
                for (String k : new java.util.ArrayList<>(held.keySet())) held.remove(k);
                for (Map.Entry<String, com.google.gson.JsonElement> e : from.getAsJsonObject("held").entrySet()) held.add(e.getKey(), e.getValue().deepCopy());
                for (String k : new java.util.ArrayList<>(o.keySet())) if (!k.equals("avail") && !k.equals("spent") && !k.equals("held") && !from.has(k)) o.remove(k);
                for (Map.Entry<String, com.google.gson.JsonElement> e : from.entrySet())
                    if (!e.getKey().equals("avail") && !e.getKey().equals("spent") && !e.getKey().equals("held")) o.add(e.getKey(), e.getValue().deepCopy());
                this.own = own;
                this.mainSeen = mainSeen;
                this.fp = fp;
            }
        }

        private PS ps(Player p) {
            if (p == null || (only != null && p != only)) return null;
            return players.computeIfAbsent(p, k -> new PS());
        }

        /** The live record of a player (updated in place as the game goes on); null if not tracked. */
        JsonObject json(Player p) {
            PS s = ps(p);
            return s == null ? null : s.o;
        }

        int ownTurns(Player p) {
            PS s = ps(p);
            return s == null ? 0 : s.own;
        }

        void onEvent(GameEvent event) {
            long t0 = System.nanoTime();
            try {
                handle(event);
            } catch (RuntimeException | StackOverflowError e) {
                // only counting: never disturb the game (R10 real curve (R11): a runaway classification can't escape either)
            } finally {
                NANOS.add(System.nanoTime() - t0);
            }
        }

        private void handle(GameEvent event) {
            if (!opened) {
                if (game.getAge() != GameStage.Play) return;
                opened = true;
                for (Player p : game.getRegisteredPlayers()) {
                    PS s = ps(p);
                    if (s == null) continue;
                    for (Card c : p.getCardsIn(ZoneType.Hand)) hold(s, c.getName(), c.isLand(), 1);
                }
            }
            if (event instanceof GameEventTurnBegan tb) {
                PS s = ps(game.getPlayer(tb.turnOwner()));
                if (s != null) {
                    s.own++;
                    s.mainSeen = false;
                    s.o.addProperty("turns", s.own);
                }
            } else if (event instanceof GameEventTurnPhase tp && tp.phase() == PhaseType.MAIN1) {
                Player p = game.getPlayer(tp.playerTurn());
                PS s = ps(p);
                if (s != null && !s.mainSeen && s.own >= 1) {
                    s.mainSeen = true;
                    if (s.own <= TURNS) s.add(s.avail, s.own - 1, untappedMana(p));
                }
            } else if (event instanceof GameEventLandPlayed lp) {
                Player p = game.getPlayer(lp.player());
                PS s = ps(p);
                if (s != null && s.own >= 1 && s.own <= TURNS && game.getPhaseHandler().isPlayerTurn(p)
                        && lp.land() != null && !lp.land().isTapped()) s.add(s.avail, s.own - 1, 1);
                // R10 real curve (R11): a modal double-faced card played as its land face was used, not stuck in hand
                Card landCard = s == null || lp.land() == null ? null : game.findByView(lp.land());
                if (landCard != null && landCard.getRules() != null && landCard.getRules().getMainPart() != null) {
                    String front = landCard.getRules().getMainPart().getName();
                    if (front != null && s.held.has(front)) {
                        JsonArray h = s.held.getAsJsonArray(front);
                        if (h.get(1).getAsInt() < 0) h.set(1, new com.google.gson.JsonPrimitive(Math.max(h.get(0).getAsInt(), Math.max(1, s.own))));
                    }
                }
            } else if (event instanceof GameEventCardChangeZone z && z.from() != null && z.to() != null && z.card() != null
                    && z.from().zoneType() == ZoneType.Library && z.to().zoneType() == ZoneType.Hand && z.to().player() != null) {
                Player p = game.getPlayer(z.to().player());
                PS s = ps(p);
                if (s != null) {
                    boolean land = z.card().getCurrentState() != null && z.card().getCurrentState().isLand();
                    hold(s, z.card().getName(), land, game.getPhaseHandler().isPlayerTurn(p) ? Math.max(1, s.own) : s.own + 1);
                }
            } else if (event instanceof GameEventSpellAbilityCast c && c.si() != null && c.si().getActivatingPlayer() != null) {
                Player p = game.getPlayer(c.si().getActivatingPlayer());
                PS s = ps(p);
                if (s == null) return;
                SpellAbility sa = null;   // the event carries views; the real ability is on the stack (as SandboxSupport reads it)
                for (SpellAbilityStackInstance x : game.getStack()) {
                    if (x.getId() == c.si().getId()) { sa = x.getSpellAbility(); break; }
                }
                if (sa == null) return;
                int paid = Math.max(0, sa.getTotalManaSpent());
                if (s.own >= 1 && s.own <= TURNS) s.add(s.spent, s.own - 1, paid);
                Card host = sa.getHostCard();
                if (!sa.isSpell() || host == null || sa.isCopied()) return;
                String name = host.getName();
                if (s.held.has(name)) {
                    JsonArray h = s.held.getAsJsonArray(name);
                    if (h.get(1).getAsInt() < 0) h.set(1, new com.google.gson.JsonPrimitive(Math.max(h.get(0).getAsInt(), Math.max(1, s.own))));
                }
                if (!s.fp && isProactive(host)) {
                    s.fp = true;
                    s.o.addProperty("fp", Math.max(1, s.own));
                    s.o.addProperty("fpCard", name);
                }
                if (host.isCommander() && s.o.get("cmd").getAsInt() == 0) s.o.addProperty("cmd", Math.max(1, s.own));
            }
        }

        private static void hold(PS s, String name, boolean land, int turn) {
            if (land || name == null || name.isEmpty() || s.held.has(name)) return;
            JsonArray a = new JsonArray();
            a.add(turn);
            a.add(-1);
            s.held.add(name, a);
        }

    }

    /** A spell that counts as a "proactive play": a nonland permanent that is not a mana source and not removal. */
    static boolean isProactive(Card host) {
        if (!host.isPermanent() || host.isLand()) return false;
        RealCurve.Info i = host.getRules() == null ? null : RealCurve.of(host.getRules());
        if (i == null || host.isFaceDown()) return host.isCreature() && host.getManaAbilities().isEmpty();
        return i.proactivePermanent();
    }

    /** Mana p's untapped sources can make right now: each tap-for-mana permanent counted at its biggest fixed amount. */
    static int untappedMana(Player p) {
        int total = 0;
        for (Card c : p.getCardsIn(ZoneType.Battlefield)) {
            if (c.isTapped() || c.getManaAbilities().isEmpty()) continue;
            if (c.isCreature() && c.isSick()) continue;
            int best = 0;
            for (SpellAbility sa : c.getManaAbilities()) {
                if (sa.getPayCosts() == null || !sa.getPayCosts().hasTapCost()) continue;
                int amount = 1;
                String a = sa.getParamOrDefault("Amount", "1");
                if (a.matches("\\d+")) amount = Integer.parseInt(a);
                best = Math.max(best, Math.min(amount, 5));
            }
            total += best;
        }
        return total;
    }

    // ================================================================== aggregates

    /**
     * Many games' records (from Tracker) -> {"games","firstProactive":{"avg","median","pctByTurn2","pctByTurn3","pctNone",
     * "byTurn":{turn:games},"cards":[{card,games}]},"manaUse":{"pct","byTurn":[{turn,games,avail,spent,pct}]},
     * "stuck":[{card,early,avgHeld,pctNever}],"commander":{"games","avg","median"}}. Games that never reached their own turn 1
     * (or errors) are left out.
     */
    static JsonObject aggregate(List<JsonObject> games) {
        List<JsonObject> g = new ArrayList<>();
        for (JsonObject o : games) if (o != null && o.has("turns") && o.get("turns").getAsInt() >= 1) g.add(o);
        JsonObject out = new JsonObject();
        out.addProperty("games", g.size());
        if (g.isEmpty()) return out;
        // first proactive play
        List<Integer> fp = new ArrayList<>();
        int by2 = 0, by3 = 0, none = 0;
        Map<Integer, Integer> byTurn = new TreeMap<>();
        Map<String, Integer> fpCards = new HashMap<>();
        for (JsonObject o : g) {
            int t = o.get("fp").getAsInt();
            if (t <= 0) { none++; continue; }
            fp.add(t);
            byTurn.merge(Math.min(t, 8), 1, Integer::sum);
            if (t <= 2) by2++;
            if (t <= 3) by3++;
            if (o.has("fpCard")) fpCards.merge(o.get("fpCard").getAsString(), 1, Integer::sum);
        }
        JsonObject f = new JsonObject();
        f.addProperty("avg", Report.avg(fp));
        f.addProperty("median", Report.median(fp));
        f.addProperty("pctByTurn2", Report.pct(by2, g.size()));
        f.addProperty("pctByTurn3", Report.pct(by3, g.size()));
        f.addProperty("pctNone", Report.pct(none, g.size()));
        JsonObject bt = new JsonObject();
        byTurn.forEach((k, v) -> bt.addProperty(String.valueOf(k), v));
        f.add("byTurn", bt);
        f.add("cards", top(fpCards, 5, "games"));
        out.add("firstProactive", f);
        // mana used vs available, own turns 1-6
        long availAll = 0, usedAll = 0;
        JsonArray mt = new JsonArray();
        for (int i = 0; i < TURNS; i++) {
            int reached = 0;
            long av = 0, sp = 0, used = 0;
            for (JsonObject o : g) {
                if (o.get("turns").getAsInt() <= i) continue;   // never got to this turn
                int a = o.getAsJsonArray("avail").get(i).getAsInt(), s = o.getAsJsonArray("spent").get(i).getAsInt();
                reached++;
                av += a;
                sp += s;
                used += Math.min(a, s);
            }
            availAll += av;
            usedAll += used;
            JsonObject o = new JsonObject();
            o.addProperty("turn", i + 1);
            o.addProperty("games", reached);
            o.addProperty("avail", reached == 0 ? null : Math.round(10.0 * av / reached) / 10.0);
            o.addProperty("spent", reached == 0 ? null : Math.round(10.0 * sp / reached) / 10.0);
            o.addProperty("pct", av == 0 ? null : Math.round(1000.0 * used / av) / 10.0);
            mt.add(o);
        }
        JsonObject m = new JsonObject();
        m.addProperty("pct", availAll == 0 ? null : Math.round(1000.0 * usedAll / availAll) / 10.0);
        m.add("byTurn", mt);
        out.add("manaUse", m);
        // cards stuck in hand: drawn early (castable by own turn 3), then held long or never cast
        Map<String, int[]> held = new HashMap<>();   // card -> {games early, total turns held, never cast}
        for (JsonObject o : g) {
            int last = o.get("turns").getAsInt();
            for (Map.Entry<String, JsonElement> e : o.getAsJsonObject("held").entrySet()) {
                JsonArray h = e.getValue().getAsJsonArray();
                int in = h.get(0).getAsInt(), outT = h.get(1).getAsInt();
                if (in > 3 || in > last) continue;
                int[] c = held.computeIfAbsent(e.getKey(), k -> new int[3]);
                c[0]++;
                if (outT < 0) { c[2]++; c[1] += Math.max(0, last - in + 1); }
                else c[1] += Math.max(0, outT - in);
            }
        }
        int minGames = Math.max(2, (int) Math.ceil(g.size() * 0.12));
        List<Map.Entry<String, int[]>> list = new ArrayList<>();
        for (Map.Entry<String, int[]> e : held.entrySet()) if (e.getValue()[0] >= minGames) list.add(e);
        list.sort((a, b) -> Double.compare((double) b.getValue()[1] / b.getValue()[0], (double) a.getValue()[1] / a.getValue()[0]));
        JsonArray stuck = new JsonArray();
        for (int i = 0; i < Math.min(8, list.size()); i++) {
            Map.Entry<String, int[]> e = list.get(i);
            JsonObject o = new JsonObject();
            o.addProperty("card", e.getKey());
            o.addProperty("early", e.getValue()[0]);
            o.addProperty("avgHeld", Math.round(10.0 * e.getValue()[1] / e.getValue()[0]) / 10.0);
            o.addProperty("pctNever", Report.pct(e.getValue()[2], e.getValue()[0]));
            stuck.add(o);
        }
        out.add("stuck", stuck);
        out.addProperty("stuckMinGames", minGames);
        // commander
        List<Integer> cmd = new ArrayList<>();
        for (JsonObject o : g) if (o.has("cmd") && o.get("cmd").getAsInt() > 0) cmd.add(o.get("cmd").getAsInt());
        JsonObject c = new JsonObject();
        c.addProperty("games", cmd.size());
        c.addProperty("avg", Report.avg(cmd));
        c.addProperty("median", Report.median(cmd));
        out.add("commander", c);
        return out;
    }

    private static JsonArray top(Map<String, Integer> m, int n, String key) {
        List<Map.Entry<String, Integer>> l = new ArrayList<>(m.entrySet());
        l.sort((a, b) -> b.getValue() - a.getValue());
        JsonArray a = new JsonArray();
        for (int i = 0; i < Math.min(n, l.size()); i++) {
            JsonObject o = new JsonObject();
            o.addProperty("card", l.get(i).getKey());
            o.addProperty(key, l.get(i).getValue());
            a.add(o);
        }
        return a;
    }

    // ================================================================== the per-deck store

    static final int KEEP_TEST = 200, KEEP_PRACTICE = 60, KEEP_DECKS = 150;
    private static volatile Path dir;          // real-curve.json lives here (null = memory only)
    static volatile Path appDir;               // bridge/web/app (the baseline data file)
    private static JsonObject memory;          // the store when there is no folder (and the loaded copy)
    private static Path loadedFrom;

    /** ValuePack.setRecords: the folder of records.json (null = keep the games in memory only). */
    static synchronized void setDir(Path d) {
        dir = d;
        memory = null;
        loadedFrom = null;
    }

    /** A deck's identity: its cards and counts (main deck + commanders), not its name. */
    static String fingerprint(Deck deck) {
        TreeMap<String, Integer> m = new TreeMap<>();
        for (RealCurve.Line l : RealCurve.linesOf(deck)) m.merge(l.rules().getName(), l.count(), Integer::sum);
        StringBuilder b = new StringBuilder();
        m.forEach((k, v) -> b.append(v).append(' ').append(k).append('\n'));
        try {
            byte[] h = MessageDigest.getInstance("SHA-1").digest(b.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 8; i++) hex.append(String.format("%02x", h[i]));
            return hex.toString();
        } catch (Exception e) {
            return Integer.toHexString(b.toString().hashCode());
        }
    }

    private static synchronized JsonObject load() {
        Path d = dir;
        if (memory != null && java.util.Objects.equals(loadedFrom, d)) return memory;
        JsonObject o = null;
        if (d != null) {
            Path f = d.resolve("real-curve.json");
            try {
                if (Files.isRegularFile(f)) o = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            } catch (Exception e) {
                System.err.println("Real curve: ignoring a broken " + f + ": " + e);
                try { Files.copy(f, d.resolve("real-curve.json.broken"), java.nio.file.StandardCopyOption.REPLACE_EXISTING); } catch (IOException ignored) { }
            }
        }
        if (o == null) o = new JsonObject();
        if (!o.has("decks")) o.add("decks", new JsonObject());
        o.addProperty("version", 1);
        memory = o;
        loadedFrom = d;
        return o;
    }

    private static synchronized void save() {
        Path d = dir;
        if (d == null || memory == null) return;
        try {
            Files.createDirectories(d);
            Path tmp = d.resolve("real-curve.json.tmp");
            Files.writeString(tmp, DeckTester.GSON.toJson(memory), StandardCharsets.UTF_8);
            Files.move(tmp, d.resolve("real-curve.json"), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            System.err.println("Real curve: could not save: " + e);
        }
    }

    /** Adds finished games of a deck ("test" or "practice"); keeps the newest KEEP_* of each kind. */
    static synchronized void store(Deck deck, String source, List<JsonObject> games) {
        if (deck == null || games.isEmpty()) return;
        JsonObject all = load().getAsJsonObject("decks");
        String fp = fingerprint(deck);
        JsonObject d = all.has(fp) ? all.getAsJsonObject(fp) : new JsonObject();
        if (!d.has("games")) d.add("games", new JsonArray());
        d.addProperty("name", deck.getName() == null ? "Deck" : deck.getName());
        d.add("commanders", commanders(deck));
        d.addProperty("updated", System.currentTimeMillis());
        JsonArray arr = d.getAsJsonArray("games");
        long now = System.currentTimeMillis();
        for (JsonObject g : games) {
            JsonObject c = compact(g);
            c.addProperty("src", source);
            c.addProperty("at", now);
            arr.add(c);
        }
        // keep the newest of each kind
        int test = 0, practice = 0;
        JsonArray kept = new JsonArray();
        for (int i = arr.size() - 1; i >= 0; i--) {
            JsonObject g = arr.get(i).getAsJsonObject();
            boolean pr = "practice".equals(g.has("src") ? g.get("src").getAsString() : "");
            if (pr ? practice++ < KEEP_PRACTICE : test++ < KEEP_TEST) kept.add(g);
        }
        JsonArray ordered = new JsonArray();
        for (int i = kept.size() - 1; i >= 0; i--) ordered.add(kept.get(i));
        d.add("games", ordered);
        all.add(fp, d);
        if (all.size() > KEEP_DECKS) {   // forget the decks not tested for the longest time
            List<Map.Entry<String, JsonElement>> l = new ArrayList<>(all.entrySet());
            l.sort((a, b) -> Long.compare(a.getValue().getAsJsonObject().get("updated").getAsLong(), b.getValue().getAsJsonObject().get("updated").getAsLong()));
            for (int i = 0; i < l.size() - KEEP_DECKS; i++) all.remove(l.get(i).getKey());
        }
        save();
    }

    /** Only what the aggregate needs; "held" keeps the cards castable by own turn 3. */
    static JsonObject compact(JsonObject g) {
        JsonObject c = new JsonObject();
        for (String k : List.of("fp", "fpCard", "avail", "spent", "cmd", "turns")) if (g.has(k)) c.add(k, g.get(k).deepCopy());
        JsonObject h = new JsonObject();
        if (g.has("held")) for (Map.Entry<String, JsonElement> e : g.getAsJsonObject("held").entrySet()) {
            if (e.getValue().getAsJsonArray().get(0).getAsInt() <= 3) h.add(e.getKey(), e.getValue().deepCopy());
        }
        c.add("held", h);
        return c;
    }

    /** The deck's commanders, sorted: part of what makes two lists versions of one deck. */
    private static JsonArray commanders(Deck deck) {
        JsonArray a = new JsonArray();
        deck.getCommanders().stream().map(c -> c.getName()).sorted().forEach(a::add);
        return a;
    }

    /** Names the app gives a deck by itself ("New deck", "My deck", "Untitled deck", "Deck"): they say nothing about which deck it is. */
    private static final java.util.regex.Pattern DEFAULT_NAME = java.util.regex.Pattern.compile("(?i)\\s*(?:(?:new|my|untitled|pasted) )?deck(?:\\s*\\(?\\d+\\)?)?\\s*");

    /**
     * The stored games of a deck: exact list first, else the newest list with the same name ("olderList"). 0.3.3 (lab
     * audit): never by a default name, and only with the same commanders where they were recorded: a second "New deck"
     * showed the first one's games as "an older version of this list". Games stored before 0.3.3 have no commander on
     * record: they still show for the very same list, but no longer by name alone for a deck that has a commander.
     */
    static synchronized JsonObject measured(Deck deck) {
        JsonObject all = load().getAsJsonObject("decks");
        String fp = fingerprint(deck);
        JsonObject d = all.has(fp) ? all.getAsJsonObject(fp) : null;
        boolean older = false;
        if (d == null && deck.getName() != null && !DEFAULT_NAME.matcher(deck.getName()).matches()) {
            JsonArray mine = commanders(deck);
            long best = -1;
            for (Map.Entry<String, JsonElement> e : all.entrySet()) {
                JsonObject x = e.getValue().getAsJsonObject();
                if (x.has("name") && x.get("name").getAsString().equalsIgnoreCase(deck.getName()) && (x.has("commanders") ? x.get("commanders").equals(mine) : mine.isEmpty()) && x.get("updated").getAsLong() > best) {
                    best = x.get("updated").getAsLong();
                    d = x;
                }
            }
            older = d != null;
        }
        JsonObject out = new JsonObject();
        out.addProperty("fingerprint", fp);
        List<JsonObject> test = new ArrayList<>(), practice = new ArrayList<>();
        if (d != null) {
            for (JsonElement e : d.getAsJsonArray("games")) {
                JsonObject g = e.getAsJsonObject();
                if ("practice".equals(g.has("src") ? g.get("src").getAsString() : "")) practice.add(g);
                else test.add(g);
            }
            out.addProperty("updated", d.get("updated").getAsLong());
        }
        out.addProperty("olderList", older);
        out.add("test", aggregate(test));
        out.add("practice", aggregate(practice));
        out.addProperty("stored", dir != null);
        return out;
    }

    /** DeckTester: the finished games of a run (seat 0 = your deck). */
    static void recordRun(Deck deck, List<DeckTester.GameRecord> records) {
        try {
            List<JsonObject> games = new ArrayList<>();
            for (DeckTester.GameRecord g : records) {
                if (g.error() == null && g.yourStats() != null && g.yourStats().has("curve")) games.add(g.yourStats().getAsJsonObject("curve"));
            }
            store(deck, "test", games);
        } catch (RuntimeException e) {
            System.err.println("Real curve: could not store the test games: " + e);
        }
    }

    /** SandboxSupport.finish: one practice game (stored once it reached your own turn 3). */
    static void recordPractice(Player human, Tracker t) {
        try {
            if (human == null || t == null || t.ownTurns(human) < 3) return;
            Deck deck = human.getRegisteredPlayer() == null ? null : human.getRegisteredPlayer().getDeck();
            JsonObject g = t.json(human);
            if (deck != null && g != null) store(deck, "practice", List.of(g));
        } catch (RuntimeException e) {
            System.err.println("Real curve: could not store the practice game: " + e);
        }
    }

    // ================================================================== baseline + route

    private static volatile JsonObject baseline;
    private static volatile long baselineStamp = -1;

    /** bridge/web/app/data/real-curve-baseline.json (null if missing). */
    static JsonObject baseline() {
        Path a = appDir;
        if (a == null) return null;
        Path f = a.resolve("data").resolve("real-curve-baseline.json");
        try {
            if (!Files.isRegularFile(f)) return null;
            long st = Files.getLastModifiedTime(f).toMillis();
            if (baseline != null && st == baselineStamp) return baseline;
            baseline = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8)).getAsJsonObject();
            baselineStamp = st;
            return baseline;
        } catch (Exception e) {
            return null;
        }
    }

    /** The routes (ValuePack hands /api/curve... here); null = not ours. */
    static JsonObject api(HttpCall ex, String path, String method, File myDecks) throws Exception {
        if (path.equals("/api/curve/baseline")) {
            JsonObject b = baseline();
            JsonObject o = b == null ? AppServer.error("no baseline file") : b.deepCopy();
            o.addProperty("ok", b != null);
            return o;
        }
        if (!path.equals("/api/curve") || !method.equals("POST")) return null;
        JsonObject req;
        String text = new String(IoCompat.readAll(ex.getRequestBody()), StandardCharsets.UTF_8);   // R21 android: IoCompat (Android 8-12)
        req = text.isBlank() ? new JsonObject() : JsonParser.parseString(text).getAsJsonObject();
        if (!LiveGame.forgeReady()) {
            JsonObject o = AppServer.error("the card database is still loading; try again in a few seconds");
            o.addProperty("loading", true);
            return o;
        }
        Deck deck;
        JsonArray leftOut = new JsonArray();
        boolean commander = !req.has("format") || !"constructed".equalsIgnoreCase(req.get("format").getAsString());
        if (req.has("file")) {
            String n = req.get("file").getAsString();
            if (n.contains("/") || n.contains("\\") || n.contains("..")) return AppServer.error("bad file name");
            File f = new File(myDecks, n);
            if (!f.isFile()) return AppServer.error("no deck file my-decks/" + n);
            DeckImport.Result r = DeckImport.read(f, commander);
            deck = r.deck() != null ? r.deck() : r.parsed();
            leftOut = Optimizer.leftOut(r);
            if (DeckImport.notADeck(r) != null) return AppServer.error(DeckImport.notADeck(r));
            if (deck != null) deck.setName(n.replaceFirst("(?i)\\.(txt|dck|dec)$", ""));
        } else if (req.has("precon")) {
            File pf = LiveGame.precon(req.get("precon").getAsString());
            deck = forge.deck.io.DeckSerializer.fromFile(pf);
            if (deck != null) deck.setName(pf.getName().replaceFirst("\\.dck$", ""));
        } else if (req.has("text")) {
            DeckImport.Result r = TesterServer.parsePasted(req, commander);
            deck = r.deck() != null ? r.deck() : r.parsed();
            leftOut = Optimizer.leftOut(r);
            if (DeckImport.notADeck(r) != null) return AppServer.error(DeckImport.notADeck(r));
        } else {
            return AppServer.error("send \"text\", \"file\" or \"precon\"");
        }
        if (deck == null) return AppServer.error("could not read that deck");
        JsonObject out = answer(deck, !req.has("format") || "commander".equalsIgnoreCase(req.get("format").getAsString()));
        out.add("leftOut", leftOut);
        return out;
    }

    static JsonObject answer(Deck deck) { return answer(deck, true); }

    /** Fewer cards than this and a Commander list is still being built: "only 0 ramp pieces" would say nothing about it. */
    static final int COMPARE_MIN = 90;

    /**
     * Static analysis + measured games + baseline, for one deck. 0.3.3 (lab audit): the baseline is 100-card Commander
     * precons, so only a (nearly) complete Commander list is compared with it.
     */
    static JsonObject answer(Deck deck, boolean commanderFormat) {
        int size = deck.getMain().countAll() + deck.getCommanders().size();
        JsonObject base = commanderFormat && size >= COMPARE_MIN ? baseline() : null;
        JsonObject o = RealCurve.analyze(RealCurve.linesOf(deck), base);
        if (commanderFormat && size < COMPARE_MIN)
            o.getAsJsonArray("advice").add("This list has " + size + " of 100 cards, so it is not compared with the bundled precons yet.");
        JsonObject m = measured(deck);
        o.add("measured", m);
        o.add("measuredAdvice", measuredAdvice(m, base));
        if (base != null) {
            JsonObject b = new JsonObject();
            for (String k : List.of("static", "games", "method", "generated")) if (base.has(k)) b.add(k, base.get(k));
            o.add("baseline", b);
        }
        o.addProperty("deck", deck.getName());
        return o;
    }

    private static double[] q(JsonObject base, String key) {
        if (base == null || !base.has(key) || !base.get(key).isJsonObject()) return null;
        JsonObject o = base.getAsJsonObject(key);
        if (!o.has("median")) return null;
        return new double[] { o.get("p25").getAsDouble(), o.get("median").getAsDouble(), o.get("p75").getAsDouble(),
                o.has("mean") ? o.get("mean").getAsDouble() : o.get("median").getAsDouble() };
    }

    private static String f1(double d) { return d == Math.rint(d) ? String.valueOf((long) d) : String.format(java.util.Locale.ROOT, "%.1f", d); }

    /** Advice from the measured games (Test vs AI first, practice second). */
    static JsonArray measuredAdvice(JsonObject m, JsonObject base) {
        JsonArray a = new JsonArray();
        JsonObject t = m.getAsJsonObject("test");
        JsonObject games = base == null || !base.has("games") ? null : base.getAsJsonObject("games");
        int n = t.get("games").getAsInt();
        if (n > 0) {
            JsonObject mu = t.getAsJsonObject("manaUse");
            double[] bm = q(games, "deckManaUsePct");
            if (mu.has("pct") && !mu.get("pct").isJsonNull()) {
                double pct = mu.get("pct").getAsDouble();
                // R17 lab (owner: "by turn 6 I didn't use 70% of the mana in my deck"): say what it is a share of
                a.add("On turns 1–6 you spent " + f1(pct) + "% of the mana you had available" + (bm != null
                        ? " (bundled precons in the same AI test: " + f1(bm[0]) + "–" + f1(bm[2]) + "% for the middle half of decks, median " + f1(bm[1]) + "%)." : ".")
                        + (bm != null && pct < bm[0] ? " Mana is going unspent early: cheaper proactive plays would use it." : ""));
            }
            JsonObject fp = t.getAsJsonObject("firstProactive");
            double[] bf = q(games, "deckFirstProactive");
            if (fp.has("avg") && !fp.get("avg").isJsonNull()) {
                double avg = fp.get("avg").getAsDouble();
                a.add("First proactive play (a creature, engine or finisher) on turn " + f1(avg) + " on average (by turn 3 in " + f1(fp.get("pctByTurn3").getAsDouble()) + "% of games"
                        + (bf != null ? "; bundled precons: median " + f1(bf[1]) + ", middle half " + f1(bf[0]) + "–" + f1(bf[2]) : "") + ").");
            }
            JsonArray stuck = t.getAsJsonArray("stuck");
            if (stuck.size() > 0) {
                JsonObject s = stuck.get(0).getAsJsonObject();
                double never = s.get("pctNever").isJsonNull() ? 0 : s.get("pctNever").getAsDouble();
                if (s.get("avgHeld").getAsDouble() >= 2.5 || never >= 40) {
                    a.add(s.get("card").getAsString() + " sat in hand " + f1(s.get("avgHeld").getAsDouble()) + " turns on average when drawn by turn 3"
                            + (never > 0 ? " and was never cast in " + f1(never) + "% of those games" : "") + ".");
                }
            }
            JsonObject c = t.getAsJsonObject("commander");
            double[] bc = q(games, "deckCommanderTurn");
            if (c.get("games").getAsInt() > 0 && !c.get("avg").isJsonNull()) {
                a.add("Commander first cast on turn " + f1(c.get("avg").getAsDouble()) + " on average" + (bc == null ? "." : " (bundled precons: median " + f1(bc[1]) + ")."));
            }
            if (n < 20) a.add("Only " + n + " games so far: these numbers will move as more games come in.");
        }
        JsonObject p = m.getAsJsonObject("practice");
        if (p.get("games").getAsInt() > 0 && p.getAsJsonObject("manaUse").has("pct") && !p.getAsJsonObject("manaUse").get("pct").isJsonNull()) {
            a.add("In your " + p.get("games") + " practice game" + (p.get("games").getAsInt() == 1 ? "" : "s") + " you spent "
                    + f1(p.getAsJsonObject("manaUse").get("pct").getAsDouble()) + "% of the mana you had available on turns 1–6"
                    + (p.getAsJsonObject("firstProactive").get("avg").isJsonNull() ? "." : ", first proactive play on turn "
                    + f1(p.getAsJsonObject("firstProactive").get("avg").getAsDouble()) + " on average."));
        }
        return a;
    }

    /** For tests: forget the store in memory. */
    static synchronized void resetMemory() {
        memory = null;
        loadedFrom = null;
    }

    static List<String> sources() { return Collections.unmodifiableList(List.of("test", "practice")); }
}
