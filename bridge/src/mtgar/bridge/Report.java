// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Turns the deck tester's game records into numbers and files: games.csv (one row per game), decks.csv,
 * head-to-head.csv, cards.csv, summary.json, report.md and report.html, in results/<time>_<deck>/.
 * Only counting here - who won and how comes from Forge.
 */
final class Report {
    private Report() {}

    /** Counts for one deck. */
    static final class Tally {
        int games, wins, draws, earlyWins;   // wins include likely wins (early end); earlyWins counts those
        final List<Integer> winTurns = new ArrayList<>(), lossTurns = new ArrayList<>();
        final Map<String, Integer> how = new TreeMap<>();   // how it lost -> count

        /** One game of seat i. */
        void count(DeckTester.GameRecord g, int i, int seats) {
            games++;
            if (i == g.winner()) {
                wins++;
                if (g.early()) earlyWins++;
                winTurns.add(ownRound(g, i, g.turns(), seats));
            } else if (drew(g, i)) {
                draws++;
                how.merge(g.how().get(i), 1, Integer::sum);
            } else {
                lossTurns.add(ownRound(g, i, g.lostTurn().get(i) == null ? g.turns() : g.lostTurn().get(i), seats));
                how.merge(g.how().get(i) == null ? "another player won" : g.how().get(i), 1, Integer::sum);
            }
        }

        JsonObject json(String name) {
            JsonObject o = new JsonObject();
            o.addProperty("deck", name);
            o.addProperty("games", games);
            o.addProperty("wins", wins);
            o.addProperty("likelyWins", earlyWins);
            o.addProperty("losses", games - wins - draws);
            o.addProperty("draws", draws);
            o.addProperty("winRate", pct(wins, games));
            o.add("winRange", range(wins, games));
            o.addProperty("avgWinTurn", avg(winTurns));
            o.addProperty("medianWinTurn", median(winTurns));
            o.addProperty("avgLossTurn", avg(lossTurns));
            o.addProperty("medianLossTurn", median(lossTurns));
            JsonObject h = new JsonObject();
            how.forEach(h::addProperty);
            o.add("lossesBy", h);
            return o;
        }
    }

    static JsonObject write(DeckTester.Config cfg, List<DeckTester.GameRecord> games, long ms) throws Exception {
        return write(cfg, games, ms, false);
    }

    /** partial = the run was cancelled: the saved summary and report say so (0.3.3: only the answer to the page did). */
    static JsonObject write(DeckTester.Config cfg, List<DeckTester.GameRecord> games, long ms, boolean partial) throws Exception {
        return write(cfg, games, ms, partial, runDir(cfg, games), false);
    }

    /** The folder one run's report goes into: "<time>_<deck>", new. */
    static File runDir(DeckTester.Config cfg, List<DeckTester.GameRecord> games) throws java.io.IOException {
        String mine = games.isEmpty() ? "deck" : games.get(0).decks().get(0);
        return newDir(new File(cfg.results), DeckTester.stamp() + "_" + mine.replaceAll("[^A-Za-z0-9-]+", "-"));
    }

    /**
     * Same, into this folder. running (0.3.3, checklist B-121) = the run goes on, this only keeps what is finished in case the
     * app or the PC goes down: games.csv and summary.json alone, and the summary says "status":"running", "partial":true and
     * "savedAt" (no "finishedAt"). The finished report is written over it, in the same folder, so a run is never there twice.
     */
    static JsonObject write(DeckTester.Config cfg, List<DeckTester.GameRecord> games, long ms, boolean partial, File dir, boolean running) throws Exception {
        int seats = cfg.seats.size();
        String mine = games.isEmpty() ? "deck" : games.get(0).decks().get(0);
        dir.mkdirs();

        // ---- per deck (every seat counts for its deck)
        Map<String, Tally> decks = new LinkedHashMap<>();
        // ---- your seat only (2026-12-19: the "decks" row of your deck also counts any opponent seat that played the same
        // list, so the Deck Lab's Won/Lost/Draw tiles read 101 + 105 + 1 = 207 for 200 games; they read this instead)
        Tally you = new Tally();
        // ---- 0.3.2 (AI vs AI with your decks): every seat on its own, so a mirror match (the same deck in two or more
        // seats) still reads one row per seat whose wins + losses + draws = games
        List<Tally> perSeat = new java.util.ArrayList<>();
        List<java.util.Set<String>> seatDecks = new java.util.ArrayList<>();
        for (int i = 0; i < seats; i++) { perSeat.add(new Tally()); seatDecks.add(new java.util.LinkedHashSet<>()); }
        // ---- head-to-head: your deck vs each opponent deck it met
        Map<String, int[]> h2h = new TreeMap<>();   // opponent deck -> {games, your wins, their wins, others/draws}
        // ---- your cards: card -> {games cast, wins when cast}
        Map<String, int[]> cards = new TreeMap<>();
        int yourWins = 0, yourLikelyWins = 0, errors = 0, endedEarly = 0, concessions = 0, atCap = 0;
        StringBuilder csv = new StringBuilder("game,seed,game_turns,round,winner_seat,winner_deck,timeout,seconds,hit_time_limit,ended_early");
        for (int i = 0; i < seats; i++) csv.append(",seat").append(i + 1).append("_deck,seat").append(i + 1).append("_result,seat").append(i + 1).append("_lost_round");
        csv.append(",error\n");
        for (DeckTester.GameRecord g : games) {
            if (g.error() != null) errors++;
            int round = round(g.turns(), seats);
            csv.append(g.game()).append(',').append(g.seed()).append(',').append(g.turns()).append(',').append(round).append(',')
               .append(g.winner() < 0 ? "" : g.winner() + 1).append(',').append(q(g.winner() < 0 ? "" : g.decks().get(g.winner())))
               .append(',').append(g.timeout()).append(',').append(Math.round(g.seconds())).append(',').append(g.wallLimit()).append(',').append(g.early());
            for (int i = 0; i < seats; i++) {
                csv.append(',').append(q(g.decks().get(i))).append(',').append(q(i == g.winner() ? (g.early() ? "likely win (early end)" : "won") : g.how().get(i)))
                   .append(',').append(g.lostTurn().get(i) == null ? "" : ownRound(g, i, g.lostTurn().get(i), seats));
            }
            csv.append(',').append(q(g.error() == null ? "" : g.error())).append('\n');
            if (g.error() != null) continue;   // errors are listed, not counted as games

            for (int i = 0; i < seats; i++) decks.computeIfAbsent(g.decks().get(i), k -> new Tally()).count(g, i, seats);
            for (int i = 0; i < seats && i < g.decks().size(); i++) {
                perSeat.get(i).count(g, i, seats);
                seatDecks.get(i).add(g.decks().get(i));
            }
            you.count(g, 0, seats);   // your seat alone: a random opponent on the same deck is not you
            boolean youWon = g.winner() == 0;
            if (youWon) yourWins++;
            if (youWon && g.early()) yourLikelyWins++;
            if (g.early()) endedEarly++;
            if (g.timeout() && g.winner() < 0) atCap++;   // QA3 N5: stopped by the round cap or the time limit
            for (String h : g.how()) if ("conceded (no outs)".equals(h)) concessions++;
            // 0.3.3: once per game and deck, also when two opponents play the same deck (the game was counted twice)
            for (String opp : new java.util.LinkedHashSet<>(g.decks().subList(1, seats))) {
                int[] h = h2h.computeIfAbsent(opp, k -> new int[4]);
                h[0]++;
                if (youWon) h[1]++;
                else if (g.winner() > 0 && g.decks().get(g.winner()).equals(opp)) h[2]++;
                else h[3]++;
            }
            for (String c : new java.util.TreeSet<>(g.yourCasts())) {
                int[] cc = cards.computeIfAbsent(c, k -> new int[3]);
                cc[0]++;
                if (youWon) cc[1]++;
            }
            java.util.Set<String> drawn = new java.util.TreeSet<>();
            if (g.yourStats().has("drawn")) for (var e : g.yourStats().getAsJsonArray("drawn")) drawn.add(e.getAsString());
            if (g.yourStats().has("openingHand")) {   // "seen" = in the kept opening hand or drawn later
                for (var e : g.yourStats().getAsJsonObject("openingHand").getAsJsonArray("cards")) drawn.add(e.getAsString());
            }
            for (String c : drawn) cards.computeIfAbsent(c, k -> new int[3])[2]++;
        }
        int played = games.size() - errors;

        JsonObject s = new JsonObject();
        s.addProperty("resultsDir", dir.getAbsolutePath());
        s.addProperty("yourDeck", mine);
        s.addProperty("format", cfg.commander ? "Commander" : "Constructed");
        s.addProperty("players", seats);
        JsonArray specs = new JsonArray();
        cfg.seats.forEach(specs::add);
        s.add("seatSpecs", specs);
        s.addProperty("games", played);
        s.addProperty("errors", errors);
        // R18 lab: why games failed (each distinct reason once, at most 3), so the Deck Lab can say it in words
        JsonArray why = new JsonArray();
        games.stream().map(DeckTester.GameRecord::error).filter(java.util.Objects::nonNull).distinct().limit(3).forEach(why::add);
        if (errors > 0) s.add("errorReasons", why);
        s.addProperty("yourWins", yourWins);
        s.addProperty("yourLikelyWins", yourLikelyWins);
        s.addProperty("gamesEndedEarly", endedEarly);
        s.addProperty("concessions", concessions);
        s.addProperty("yourWinRate", pct(yourWins, played));
        s.add("yourWinRange", range(yourWins, played));   // 95% range: where the true win rate likely is
        s.addProperty("fairShare", pct(1, seats));
        s.addProperty("seconds", Math.round(ms / 100.0) / 10.0);
        s.addProperty("gamesPerMinute", Math.round(games.size() * 600000.0 / Math.max(1, ms)) / 10.0);
        s.addProperty("threads", cfg.threads);
        JsonObject speed = new JsonObject();
        speed.addProperty("earlyEnd", cfg.earlyEnd);
        speed.addProperty("concede", cfg.concede);
        speed.addProperty("aiThinkSeconds", cfg.aiThinkSeconds);
        speed.addProperty("strongAi", cfg.strongAi);
        speed.addProperty("quiet", cfg.quiet);
        s.add("speedUps", speed);
        s.addProperty("maxRounds", cfg.maxRounds);
        s.addProperty("maxMinutes", cfg.maxSeconds / 60);
        s.addProperty("gamesAtCap", atCap);   // QA3 N5: games stopped as a draw by the round cap or the time limit
        s.addProperty("seed", cfg.seed);
        if (cfg.source != null) s.addProperty("source", cfg.source);   // 0.3.2: Past runs lists Test vs AI's own runs
        if (cfg.houseRules) s.addProperty("houseRules", true);
        if (partial || running) {
            s.addProperty("partial", true);
            s.addProperty("gamesPlanned", cfg.games);
        }
        if (running) s.addProperty("status", "running");
        s.addProperty(running ? "savedAt" : "finishedAt", java.time.Instant.now().toString());
        JsonArray deckArr = new JsonArray();
        decks.forEach((k, v) -> deckArr.add(v.json(k)));
        s.add("decks", deckArr);
        JsonArray seatArr = new JsonArray();   // 0.3.2: one row per seat (see perSeat)
        for (int i = 0; i < seats; i++) {
            java.util.Set<String> names = seatDecks.get(i);
            String spec = i < cfg.seats.size() ? cfg.seats.get(i) : "";
            String name = names.size() == 1 ? names.iterator().next()
                    : DeckTester.isRandom(spec) ? "Random precon" : names.isEmpty() ? spec : names.size() + " decks";
            JsonObject o = perSeat.get(i).json(name);
            o.addProperty("seat", i + 1);
            o.addProperty("spec", spec);
            o.addProperty("varied", names.size() > 1);   // a random seat met a different precon in different games
            seatArr.add(o);
        }
        s.add("seats", seatArr);
        s.add("you", you.json(mine));   // wins + losses + draws = games, always
        JsonArray h2hArr = new JsonArray();
        h2h.forEach((k, v) -> {
            JsonObject o = new JsonObject();
            o.addProperty("opponent", k);
            o.addProperty("games", v[0]);
            o.addProperty("yourWins", v[1]);
            o.addProperty("theirWins", v[2]);
            o.addProperty("otherOrDraw", v[3]);
            o.addProperty("yourWinRate", pct(v[1], v[0]));
            o.add("yourWinRange", range(v[1], v[0]));
            h2hArr.add(o);
        });
        s.add("headToHead", h2hArr);
        List<Map.Entry<String, int[]>> cardList = new ArrayList<>(cards.entrySet());
        cardList.sort((a, b) -> a.getValue()[0] != b.getValue()[0] ? b.getValue()[0] - a.getValue()[0] : b.getValue()[2] - a.getValue()[2]);
        JsonArray cardArr = new JsonArray();
        for (var e : cardList) {
            int cast = e.getValue()[0], winsCast = e.getValue()[1];
            JsonObject o = new JsonObject();
            o.addProperty("card", e.getKey());
            o.addProperty("gamesCast", cast);
            o.addProperty("gamesSeen", e.getValue()[2]);
            o.addProperty("winRateWhenCast", pct(winsCast, cast));
            o.addProperty("winRateWhenNotCast", cast == 0 ? null : pct(yourWins - winsCast, played - cast));
            cardArr.add(o);
        }
        s.add("yourCards", cardArr);
        s.add("yourMana", mana(games));

        // ---- files
        Path p = dir.toPath();
        DeckTester.writeSafe(p.resolve("games.csv"), csv.toString());
        if (running) {
            DeckTester.writeSafe(p.resolve("summary.json"), DeckTester.GSON.toJson(s));
            return s;
        }
        StringBuilder dcsv = new StringBuilder("deck,games,wins,likely_wins_early_end,losses,draws,win_rate,avg_win_turn,median_win_turn,avg_loss_turn,median_loss_turn,losses_by\n");
        for (var e : deckArr) {
            JsonObject o = e.getAsJsonObject();
            dcsv.append(q(o.get("deck").getAsString())).append(',').append(o.get("games")).append(',').append(o.get("wins")).append(',')
                .append(o.get("likelyWins")).append(',').append(o.get("losses")).append(',').append(o.get("draws")).append(',').append(num(o, "winRate")).append(',')
                .append(num(o, "avgWinTurn")).append(',').append(num(o, "medianWinTurn")).append(',').append(num(o, "avgLossTurn"))
                .append(',').append(num(o, "medianLossTurn")).append(',').append(q(o.get("lossesBy").toString())).append('\n');
        }
        DeckTester.write(p.resolve("decks.csv"), dcsv.toString());
        StringBuilder hcsv = new StringBuilder("opponent_deck,games,your_wins,their_wins,other_or_draw,your_win_rate\n");
        for (var e : h2hArr) {
            JsonObject o = e.getAsJsonObject();
            hcsv.append(q(o.get("opponent").getAsString())).append(',').append(o.get("games")).append(',').append(o.get("yourWins"))
                .append(',').append(o.get("theirWins")).append(',').append(o.get("otherOrDraw")).append(',').append(num(o, "yourWinRate")).append('\n');
        }
        DeckTester.write(p.resolve("head-to-head.csv"), hcsv.toString());
        StringBuilder ccsv = new StringBuilder("card,games_cast,games_seen,win_rate_when_cast,win_rate_when_not_cast\n");
        for (var e : cardArr) {
            JsonObject o = e.getAsJsonObject();
            ccsv.append(q(o.get("card").getAsString())).append(',').append(o.get("gamesCast")).append(',').append(o.get("gamesSeen")).append(',')
                .append(num(o, "winRateWhenCast")).append(',').append(num(o, "winRateWhenNotCast")).append('\n');
        }
        DeckTester.write(p.resolve("cards.csv"), ccsv.toString());
        StringBuilder mcsv = new StringBuilder("own_turn,games,avg_lands,pct_at_least_n_lands,avg_mana_sources,pct_land_played,pct_all_colors\n");
        for (var e : s.getAsJsonObject("yourMana").getAsJsonArray("byTurn")) {
            JsonObject o = e.getAsJsonObject();
            mcsv.append(o.get("turn")).append(',').append(o.get("games")).append(',').append(num(o, "avgLands")).append(',')
                .append(num(o, "pctAtLeastNLands")).append(',').append(num(o, "avgManaSources")).append(',')
                .append(num(o, "pctLandPlayed")).append(',').append(num(o, "pctAllColors")).append('\n');
        }
        DeckTester.write(p.resolve("mana.csv"), mcsv.toString());
        DeckTester.writeSafe(p.resolve("summary.json"), DeckTester.GSON.toJson(s));
        String md = text(s);
        DeckTester.write(p.resolve("report.md"), md);
        DeckTester.write(p.resolve("report.html"), html(s));
        try { prune(new File(cfg.results), KEEP_REPORTS, dir); } catch (Exception e) { /* R15 lab-verify: housekeeping never fails a test */ }
        return s;
    }

    /** 0.3.3: makes a folder of its own for a report: two pods ending in the same second (names that read the same once
     *  simplified, e.g. all in Japanese) used to write over each other. */
    static File newDir(File parent, String name) throws java.io.IOException {
        parent.mkdirs();
        for (int n = 1; n <= 1000; n++) {
            File d = new File(parent, n == 1 ? name : name + "-" + n);
            if (d.mkdir()) return d;
            if (!d.exists()) break;
        }
        throw new java.io.IOException("could not make the folder " + new File(parent, name));
    }

    // R15 lab-verify: the results folder no longer grows without limit (every Test vs AI run, "Test it" and the Real
    // curve quick test write one folder). After each test, automatic report folders beyond the newest KEEP_REPORTS are
    // deleted, oldest first. Only folders this tester wrote and nobody changed count: the name is
    // "<yyyy-MM-dd_HH-mm-ss>_<deck>" (DeckTester.STAMP) and every entry in it is one of REPORT_FILES. A renamed folder,
    // or one with anything else in it (notes, a screenshot, a subfolder), is the user's and is never deleted or counted.
    static final int KEEP_REPORTS = 200;
    static final java.util.Set<String> REPORT_FILES = java.util.Set.of("games.csv", "decks.csv", "head-to-head.csv", "cards.csv",
            "mana.csv", "summary.json", "report.md", "report.html");
    static final java.util.regex.Pattern AUTO_REPORT = java.util.regex.Pattern.compile("\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2}_[A-Za-z0-9-]*");

    /** Deletes the oldest untouched automatic report folders beyond `keep` (never `current`). Returns how many went. */
    static int prune(File results, int keep, File current) {
        File[] dirs = results.listFiles(f -> f.isDirectory() && AUTO_REPORT.matcher(f.getName()).matches() && untouched(f));
        if (dirs == null || dirs.length <= keep) return 0;
        java.util.Arrays.sort(dirs, java.util.Comparator.comparing(File::getName).reversed());   // the stamp leads: newest first
        int removed = 0;
        for (int i = keep; i < dirs.length; i++) {
            if (current != null && dirs[i].getAbsoluteFile().equals(current.getAbsoluteFile())) continue;
            File[] files = dirs[i].listFiles();
            boolean ok = files != null;
            if (ok) for (File f : files) ok &= ours(f) && f.delete();
            if (ok && dirs[i].delete()) removed++;
        }
        return removed;
    }

    private static boolean untouched(File dir) {
        File[] files = dir.listFiles();
        if (files == null || files.length == 0) return false;
        for (File f : files) if (!ours(f)) return false;
        return true;
    }

    /** A file this tester wrote (0.3.3: or the temp file a crash left while it was written). */
    private static boolean ours(File f) { return f.isFile() && REPORT_FILES.contains(f.getName().replaceFirst("\\.tmp$", "")); }

    static final int MANA_TURNS = 8;

    /**
     * Your deck's "card counter": lands, mana and colors per own turn, missed land drops, screw/flood, opening
     * hands, mulligans, commander cast turn, cards drawn. Everything comes from ManaWatcher's per-game records.
     */
    static JsonObject mana(List<DeckTester.GameRecord> games) {
        List<JsonObject> st = new ArrayList<>();
        List<String> colors = new ArrayList<>();
        for (DeckTester.GameRecord g : games) {
            if (g.error() == null && g.yourStats().has("openingHand")) {
                st.add(g.yourStats());
                colors.add(g.yourColors());
            }
        }
        JsonObject m = new JsonObject();
        m.addProperty("games", st.size());
        // per own turn
        JsonArray byTurn = new JsonArray();
        for (int n = 1; n <= MANA_TURNS; n++) {
            int reached = 0, atLeast = 0, played = 0, allColors = 0, cmdOut = 0, cmdReady = 0, cmdProt = 0;
            double lands = 0, sources = 0, punishers = 0;
            for (int i = 0; i < st.size(); i++) {
                JsonArray turns = st.get(i).getAsJsonArray("turns");
                if (turns.size() < n) continue;
                JsonObject t = turns.get(n - 1).getAsJsonObject();
                reached++;
                lands += t.get("lands").getAsInt();
                sources += t.get("sources").getAsInt();
                if (t.get("lands").getAsInt() >= n) atLeast++;
                if (t.get("landPlayed").getAsBoolean()) played++;
                if (hasAll(t.get("colors").getAsString(), colors.get(i))) allColors++;
                if (t.has("cmdOut") && t.get("cmdOut").getAsBoolean()) cmdOut++;
                if (t.has("cmdReady") && t.get("cmdReady").getAsBoolean()) cmdReady++;
                if (t.has("cmdProtected") && t.get("cmdProtected").getAsBoolean()) cmdProt++;
                if (t.has("punishers")) punishers += t.get("punishers").getAsInt();
            }
            JsonObject o = new JsonObject();
            o.addProperty("turn", n);
            o.addProperty("games", reached);
            o.addProperty("avgLands", reached == 0 ? null : Math.round(10 * lands / reached) / 10.0);
            o.addProperty("pctAtLeastNLands", pct(atLeast, reached));
            o.addProperty("avgManaSources", reached == 0 ? null : Math.round(10 * sources / reached) / 10.0);
            o.addProperty("pctLandPlayed", pct(played, reached));
            o.addProperty("pctAllColors", pct(allColors, reached));
            o.addProperty("pctCommanderOut", pct(cmdOut, reached));
            o.addProperty("pctCommanderReady", pct(cmdReady, reached));
            o.addProperty("pctCommanderProtected", pct(cmdProt, reached));
            o.addProperty("avgPunishers", reached == 0 ? null : Math.round(10 * punishers / reached) / 10.0);
            byTurn.add(o);
        }
        m.add("byTurn", byTurn);
        // missed land drops in own turns 1-5; stuck by turn 5; flooded by turn 8
        int early = 0, missed = 0, missedNoLand = 0, reached5 = 0, stuck = 0, reached8 = 0, flooded = 0, reached3 = 0, colors3 = 0, colors5 = 0;
        for (int i = 0; i < st.size(); i++) {
            JsonArray turns = st.get(i).getAsJsonArray("turns");
            for (int n = 0; n < Math.min(5, turns.size()); n++) {
                JsonObject t = turns.get(n).getAsJsonObject();
                early++;
                if (!t.get("landPlayed").getAsBoolean()) {
                    missed++;
                    if (!t.get("landInHand").getAsBoolean()) missedNoLand++;
                }
            }
            if (turns.size() >= 3) {
                reached3++;
                if (hasAll(turns.get(2).getAsJsonObject().get("colors").getAsString(), colors.get(i))) colors3++;
            }
            if (turns.size() >= 5) {
                reached5++;
                JsonObject t5 = turns.get(4).getAsJsonObject();
                if (t5.get("lands").getAsInt() <= 3) stuck++;
                if (hasAll(t5.get("colors").getAsString(), colors.get(i))) colors5++;
            }
            if (turns.size() >= 8) {
                reached8++;
                JsonObject t8 = turns.get(7).getAsJsonObject();
                if (t8.get("lands").getAsInt() >= 7 && t8.get("nonlandsInHand").getAsInt() <= 1) flooded++;
            }
        }
        m.addProperty("earlyTurns", early);
        m.addProperty("missedLandDrops", missed);
        m.addProperty("missedLandDropsPerGame", st.isEmpty() ? null : Math.round(10.0 * missed / st.size()) / 10.0);
        m.addProperty("pctEarlyTurnsMissed", pct(missed, early));
        m.addProperty("missedWithNoLandInHand", missedNoLand);
        m.addProperty("gamesReachingTurn5", reached5);
        m.addProperty("pctStuckOn3OrFewerLandsTurn5", pct(stuck, reached5));
        m.addProperty("gamesReachingTurn8", reached8);
        m.addProperty("pctFloodedTurn8", pct(flooded, reached8));
        m.addProperty("pctAllColorsTurn3", pct(colors3, reached3));
        m.addProperty("pctAllColorsTurn5", pct(colors5, reached5));
        m.addProperty("deckColors", colors.isEmpty() ? "" : colors.get(0));
        // opening hands
        int[] landsInHand = new int[8];
        int[] mulls = new int[8];
        List<Integer> cmd = new ArrayList<>();
        List<Integer> drawn = new ArrayList<>();
        for (JsonObject o : st) {
            JsonObject h = o.getAsJsonObject("openingHand");
            landsInHand[Math.min(7, h.get("lands").getAsInt())]++;
            mulls[Math.min(7, h.get("mulligans").getAsInt())]++;
            if (o.has("commanderCast")) cmd.add(o.get("commanderCast").getAsInt());
            drawn.add(o.getAsJsonArray("drawn").size());
        }
        JsonObject hand = new JsonObject();
        for (int i = 0; i < 8; i++) if (landsInHand[i] > 0) hand.addProperty(String.valueOf(i), landsInHand[i]);
        m.add("openingHandLands", hand);   // lands in the kept hand -> games
        JsonObject mul = new JsonObject();
        for (int i = 0; i < 8; i++) if (mulls[i] > 0) mul.addProperty(String.valueOf(i), mulls[i]);
        m.add("mulligans", mul);           // number of mulligans -> games
        m.addProperty("pctMulliganed", pct(st.size() - mulls[0], st.size()));
        m.addProperty("gamesCommanderCast", cmd.size());
        m.addProperty("avgCommanderTurn", avg(cmd));
        m.addProperty("medianCommanderTurn", median(cmd));
        m.addProperty("avgCardsDrawn", avg(drawn));
        m.add("engine", engine(st));
        List<JsonObject> curves = new ArrayList<>();   // R10 real curve: first proactive play, mana used, cards held (CurveStats)
        for (JsonObject o : st) if (o.has("curve")) curves.add(o.getAsJsonObject("curve"));
        m.add("realCurve", CurveStats.aggregate(curves));
        return m;
    }

    /** True if have (e.g. "UBG") contains every color letter of need. */
    static boolean hasAll(String have, String need) {
        for (char c : need.toCharArray()) if (have.indexOf(c) < 0) return false;
        return true;
    }

    /** The readable report (markdown; also what the CLI prints). */
    static String text(JsonObject s) {
        StringBuilder b = new StringBuilder();
        b.append("# Deck test: ").append(s.get("yourDeck").getAsString()).append("\n\n");
        b.append(s.get("format").getAsString()).append(", ").append(s.get("players")).append(" players, ")
         .append(s.get("games")).append(" games (Forge AI plays every seat). Seats: ").append(s.get("seatSpecs").toString()).append("\n\n");
        b.append("**Your deck won ").append(s.get("yourWins")).append(" of ").append(s.get("games")).append(" games (")
         .append(num(s, "yourWinRate")).append("%)** - an average deck in this pod would win ").append(num(s, "fairShare")).append("%.")
         .append(rangeText(s.get("yourWinRange"))).append("\n\n");
        if (s.has("partial")) b.append("**Stopped early: ").append(s.get("games")).append(" of ").append(s.get("gamesPlanned")).append(" planned games were played.**\n\n");
        b.append(s.get("seconds")).append(" s, ").append(s.get("gamesPerMinute")).append(" games/minute, ")
         .append(s.get("threads")).append(" thread(s), round cap ").append(s.get("maxRounds")).append(", seed ").append(s.get("seed"));
        if (s.get("errors").getAsInt() > 0) b.append(", **").append(s.get("errors")).append(" games failed** (see games.csv)");
        JsonObject sp = s.getAsJsonObject("speedUps");
        b.append("\n\nSpeed-ups: early end ").append(sp.get("earlyEnd").getAsBoolean() ? "on" : "off").append(", concede ")
         .append(sp.get("concede").getAsBoolean() ? "on" : "off").append(", AI time per decision ")
         .append(sp.get("aiThinkSeconds").getAsInt() > 0 ? sp.get("aiThinkSeconds") + " s" : "Forge default (5 s)")
         .append(sp.has("strongAi") && sp.get("strongAi").getAsBoolean() ? ", strong AI (lookahead) on" : ", standard AI").append(". ")
         .append(s.get("gamesEndedEarly")).append(" games ended early (a \"likely win\": stopped once one player was clearly winning; ")
         .append("your wins include ").append(s.get("yourLikelyWins")).append(" of these); ").append(s.get("concessions"))
         .append(" times a player conceded with no outs.");
        b.append("\n\nA \"round\" is one of the deck's own turns: round 8 = the deck's own 8th turn.");
        b.append("\n\n## Decks\n\n| Deck | Games | Wins | of which likely (early end) | Losses | Draws | Win % | Win round avg/median | Loss round avg/median | How it lost (or drew) |\n|---|---|---|---|---|---|---|---|---|---|\n");
        for (var e : s.getAsJsonArray("decks")) {
            JsonObject o = e.getAsJsonObject();
            b.append("| ").append(o.get("deck").getAsString()).append(" | ").append(o.get("games")).append(" | ").append(o.get("wins"))
             .append(" | ").append(o.get("likelyWins")).append(" | ").append(o.get("losses")).append(" | ").append(o.get("draws")).append(" | ").append(num(o, "winRate"))
             .append(" | ").append(num(o, "avgWinTurn")).append(" / ").append(num(o, "medianWinTurn"))
             .append(" | ").append(num(o, "avgLossTurn")).append(" / ").append(num(o, "medianLossTurn")).append(" | ");
            List<String> how = new ArrayList<>();
            o.getAsJsonObject("lossesBy").entrySet().forEach(h -> how.add(h.getKey() + " " + h.getValue()));
            b.append(String.join(", ", how)).append(" |\n");
        }
        b.append("\n## Your deck vs each opponent deck\n\n| Opponent deck | Games together | You won | They won | Someone else / draw | Your win % |\n|---|---|---|---|---|---|\n");
        for (var e : s.getAsJsonArray("headToHead")) {
            JsonObject o = e.getAsJsonObject();
            b.append("| ").append(o.get("opponent").getAsString()).append(" | ").append(o.get("games")).append(" | ").append(o.get("yourWins"))
             .append(" | ").append(o.get("theirWins")).append(" | ").append(o.get("otherOrDraw")).append(" | ").append(num(o, "yourWinRate")).append(" |\n");
        }
        manaText(b, s.getAsJsonObject("yourMana"));
        engineText(b, s.getAsJsonObject("yourMana"));
        b.append("\n## Your cards (games cast, games seen = in opening hand or drawn, win % when cast vs not cast) - top 25, all in cards.csv\n\n")
         .append("Read the win % columns with care: cards get cast more in long games and in games you are already winning, so a gap ")
         .append("between them shows how games went, not how good the card is. Games seen misses cards cast straight from the library or graveyard.\n\n")
         .append("| Card | Games cast | Games seen | Win % cast | Win % not cast |\n|---|---|---|---|---|\n");
        int n = 0;
        for (var e : s.getAsJsonArray("yourCards")) {
            if (n++ >= 25) break;
            JsonObject o = e.getAsJsonObject();
            b.append("| ").append(o.get("card").getAsString()).append(" | ").append(o.get("gamesCast")).append(" | ")
             .append(o.get("gamesSeen")).append(" | ").append(num(o, "winRateWhenCast")).append(" | ").append(num(o, "winRateWhenNotCast")).append(" |\n");
        }
        b.append("\nSmall samples swing a lot: with 20 games, one game is 5%.\n");
        return b.toString();
    }

    /** The card counter section of the report. */
    static void manaText(StringBuilder b, JsonObject m) {
        b.append("\n## Your lands and mana (").append(m.get("games")).append(" games)\n\n");
        b.append("Taken at the end of each of your own turns. Mana sources = lands + other permanents that make mana ")
         .append("(rocks, dorks), each counted once.\n\n");
        b.append("| Your turn | Games | Avg lands | % with N+ lands | Avg mana sources | % played a land | % all colors (")
         .append(m.get("deckColors").getAsString()).append(") | % commander out | % commander out and untapped | % commander protected | Avg draw punishers out |\n|---|---|---|---|---|---|---|---|---|---|---|\n");
        for (var e : m.getAsJsonArray("byTurn")) {
            JsonObject o = e.getAsJsonObject();
            b.append("| ").append(o.get("turn")).append(" | ").append(o.get("games")).append(" | ").append(num(o, "avgLands"))
             .append(" | ").append(num(o, "pctAtLeastNLands")).append(" | ").append(num(o, "avgManaSources")).append(" | ")
             .append(num(o, "pctLandPlayed")).append(" | ").append(num(o, "pctAllColors"))
             .append(" | ").append(num(o, "pctCommanderOut")).append(" | ").append(num(o, "pctCommanderReady"))
             .append(" | ").append(num(o, "pctCommanderProtected")).append(" | ").append(num(o, "avgPunishers")).append(" |\n");
        }
        b.append("\n- Missed land drops, your turns 1-5: ").append(m.get("missedLandDrops")).append(" of ").append(m.get("earlyTurns"))
         .append(" turns (").append(num(m, "pctEarlyTurnsMissed")).append("%, ").append(num(m, "missedLandDropsPerGame"))
         .append(" per game); ").append(m.get("missedWithNoLandInHand")).append(" of them with no land in hand\n");
        b.append("- Stuck on 3 or fewer lands at your turn 5: ").append(num(m, "pctStuckOn3OrFewerLandsTurn5")).append("% of ")
         .append(m.get("gamesReachingTurn5")).append(" games\n");
        b.append("- Flooded at your turn 8 (7+ lands, at most 1 nonland card in hand): ").append(num(m, "pctFloodedTurn8"))
         .append("% of ").append(m.get("gamesReachingTurn8")).append(" games\n");
        b.append("- All your colors available: turn 3 ").append(num(m, "pctAllColorsTurn3")).append("%, turn 5 ")
         .append(num(m, "pctAllColorsTurn5")).append("%\n");
        b.append("- Opening hand (kept), lands -> games: ").append(dist(m.getAsJsonObject("openingHandLands"))).append("\n");
        b.append("- Mulligans: ").append(num(m, "pctMulliganed")).append("% of games; mulligans -> games: ")
         .append(dist(m.getAsJsonObject("mulligans"))).append("\n");
        if (m.get("gamesCommanderCast").getAsInt() > 0) {
            b.append("- Commander first cast on your turn ").append(num(m, "avgCommanderTurn")).append(" avg / ")
             .append(num(m, "medianCommanderTurn")).append(" median (cast in ").append(m.get("gamesCommanderCast"))
             .append(" of ").append(m.get("games")).append(" games)\n");
        }
        b.append("- Cards drawn per game after the opening hand (draws + tutors to hand): ").append(num(m, "avgCardsDrawn")).append(" avg\n");
    }

    static String dist(JsonObject d) {
        List<String> parts = new ArrayList<>();
        d.entrySet().forEach(e -> parts.add(e.getKey() + ": " + e.getValue()));
        return String.join(", ", parts);
    }

    /** Same report as a simple web page (markdown tables turned into HTML tables). */
    static String html(JsonObject s) {
        StringBuilder h = new StringBuilder("<!doctype html><meta charset=utf-8><title>Deck test</title>"
                + "<style>body{font-family:sans-serif;max-width:1100px;margin:20px auto;padding:0 10px}"
                + "table{border-collapse:collapse;margin:8px 0}td,th{border:1px solid #bbb;padding:3px 8px;text-align:left}"
                + "th{background:#eee}</style>\n");
        boolean inTable = false;
        for (String line : text(s).split("\n")) {
            if (line.startsWith("|")) {
                if (line.startsWith("|---")) continue;
                String[] cells = line.substring(1, line.length() - 1).split("\\|");
                String tag = inTable ? "td" : "th";
                if (!inTable) h.append("<table>");
                inTable = true;
                h.append("<tr>");
                for (String c : cells) h.append('<').append(tag).append('>').append(esc(c.trim())).append("</").append(tag).append('>');
                h.append("</tr>\n");
                continue;
            }
            if (inTable) h.append("</table>\n");
            inTable = false;
            if (line.startsWith("## ")) h.append("<h2>").append(esc(line.substring(3))).append("</h2>\n");
            else if (line.startsWith("# ")) h.append("<h1>").append(esc(line.substring(2))).append("</h1>\n");
            else if (!line.isBlank()) h.append("<p>").append(esc(line).replaceAll("\\*\\*(.*?)\\*\\*", "<b>$1</b>")).append("</p>\n");
        }
        if (inTable) h.append("</table>\n");
        return h.toString();
    }

    /**
     * 0.3.3: the seat's own turn count at gameTurn = the end of its game (won, lost, or still in at the end). Knocked-out
     * players take no more turns, so dividing the game's turns by the players at the start read low in 3-4 player games
     * (a win on your own turn 9 showed as round 8). Older records do not have the real count: worked out as before.
     */
    static int ownRound(DeckTester.GameRecord g, int seat, int gameTurn, int players) {
        List<Integer> own = g.ownTurns();
        return own != null && seat < own.size() && own.get(seat) != null ? own.get(seat) : round(gameTurn, players);
    }

    /**
     * Seat i drew: nobody won, and it was still in at the end, or (rule 104.4a: everyone left loses at the same time = a
     * draw) nobody was left and it was among the last to go. 0.3.3: those seats counted as losses, so nobody got the draw.
     * The game itself says who went out in that last moment ("drew", LiveGame.markDrew); by the turn number alone, a player
     * knocked out earlier in that same turn got the draw too. Only records without it still go by the turn.
     */
    static boolean drew(DeckTester.GameRecord g, int i) {
        if (g.winner() >= 0) return false;
        Integer mine = g.lostTurn().get(i);
        if (mine == null) return true;
        if (g.drew() != null) return Boolean.TRUE.equals(g.drew().get(i));
        for (Integer t : g.lostTurn()) if (t == null || t > mine) return false;
        return true;
    }

    /** Forge counts every player's turn (turn 9 in a 4-player game = round 3). */
    static int round(int gameTurn, int players) { return (gameTurn + players - 1) / players; }

    /** 95% Wilson range for a win rate: [low %, high %]; with few games the true rate can be anywhere in it. */
    static JsonArray range(int wins, int games) {
        JsonArray a = new JsonArray();
        if (games == 0) return a;
        double z = 1.96, p = (double) wins / games, n = games;
        double centre = (p + z * z / (2 * n)) / (1 + z * z / n);
        double half = z * Math.sqrt(p * (1 - p) / n + z * z / (4 * n * n)) / (1 + z * z / n);
        a.add(Math.round(1000 * Math.max(0, centre - half)) / 10.0);
        a.add(Math.round(1000 * Math.min(1, centre + half)) / 10.0);
        return a;
    }

    static String rangeText(JsonElement r) {
        if (r == null || !r.isJsonArray() || r.getAsJsonArray().size() < 2) return "";
        return " The true win rate is likely between " + r.getAsJsonArray().get(0) + "% and " + r.getAsJsonArray().get(1)
                + "% (95% range; more games narrow it).";
    }

    /**
     * Your commander and draw engine, from ManaWatcher: commander casts, activations, times it left the battlefield,
     * life drained from opponents and which of your cards did it, and how often each card's abilities were used.
     */
    static JsonObject engine(List<JsonObject> st) {
        JsonObject e = new JsonObject();
        int n = st.size(), activated = 0, totalActs = 0, casts = 0, left = 0, drain = 0;
        List<Integer> firstAct = new ArrayList<>(), drains = new ArrayList<>();
        Map<String, int[]> uses = new TreeMap<>(), drainBy = new TreeMap<>();   // card -> {total, games}
        for (JsonObject o : st) {
            int a = o.has("cmdActivations") ? o.get("cmdActivations").getAsInt() : 0;
            totalActs += a;
            if (a > 0) activated++;
            if (o.has("firstActivation")) firstAct.add(o.get("firstActivation").getAsInt());
            casts += o.has("cmdCasts") ? o.get("cmdCasts").getAsInt() : 0;
            left += o.has("cmdLeft") ? o.get("cmdLeft").getAsInt() : 0;
            int d = o.has("drain") ? o.get("drain").getAsInt() : 0;
            drain += d;
            drains.add(d);
            if (o.has("uses")) o.getAsJsonObject("uses").entrySet().forEach(x -> {
                int[] u = uses.computeIfAbsent(x.getKey(), k -> new int[2]);
                u[0] += x.getValue().getAsInt();
                u[1]++;
            });
            if (o.has("drainBy")) o.getAsJsonObject("drainBy").entrySet().forEach(x -> {
                int[] u = drainBy.computeIfAbsent(x.getKey(), k -> new int[2]);
                u[0] += x.getValue().getAsInt();
                u[1]++;
            });
        }
        e.addProperty("games", n);
        e.addProperty("pctGamesCommanderActivated", pct(activated, n));
        e.addProperty("avgCommanderActivations", n == 0 ? null : Math.round(10.0 * totalActs / n) / 10.0);
        e.addProperty("avgFirstActivationTurn", avg(firstAct));
        e.addProperty("avgCommanderCasts", n == 0 ? null : Math.round(10.0 * casts / n) / 10.0);
        e.addProperty("avgCommanderLeftBattlefield", n == 0 ? null : Math.round(10.0 * left / n) / 10.0);
        e.addProperty("avgDrain", n == 0 ? null : Math.round(10.0 * drain / n) / 10.0);
        e.addProperty("medianDrain", median(drains));
        JsonArray u = new JsonArray();
        uses.entrySet().stream().sorted((a, b) -> b.getValue()[0] - a.getValue()[0]).limit(30).forEach(x -> {
            JsonObject o = new JsonObject();
            o.addProperty("card", x.getKey());
            o.addProperty("perGame", Math.round(10.0 * x.getValue()[0] / Math.max(1, n)) / 10.0);
            o.addProperty("pctGames", pct(x.getValue()[1], n));
            u.add(o);
        });
        e.add("abilityUses", u);
        JsonArray d = new JsonArray();
        drainBy.entrySet().stream().sorted((a, b) -> b.getValue()[0] - a.getValue()[0]).limit(20).forEach(x -> {
            JsonObject o = new JsonObject();
            o.addProperty("card", x.getKey());
            o.addProperty("perGame", Math.round(10.0 * x.getValue()[0] / Math.max(1, n)) / 10.0);
            o.addProperty("pctGames", pct(x.getValue()[1], n));
            d.add(o);
        });
        e.add("drainBy", d);
        return e;
    }

    static void engineText(StringBuilder b, JsonObject m) {
        if (!m.has("engine")) return;
        JsonObject e = m.getAsJsonObject("engine");
        b.append("\n## Your commander and draw engine (").append(e.get("games")).append(" games)\n\n");
        b.append("- Commander's activated ability used in ").append(num(e, "pctGamesCommanderActivated")).append("% of games, ")
         .append(num(e, "avgCommanderActivations")).append(" times per game on average; first use on your turn ")
         .append(num(e, "avgFirstActivationTurn")).append(" (avg, counting opponents' turns after it)\n");
        b.append("- Commander cast ").append(num(e, "avgCommanderCasts")).append(" times per game; it left the battlefield ")
         .append(num(e, "avgCommanderLeftBattlefield")).append(" times per game (removal, wraths, bounce)\n");
        b.append("- Life opponents lost to your spells and abilities: ").append(num(e, "avgDrain")).append(" per game (median ")
         .append(num(e, "medianDrain")).append(")\n");
        b.append("\n| Card (drain source) | Life drained per game | % of games |\n|---|---|---|\n");
        for (var x : e.getAsJsonArray("drainBy")) {
            JsonObject o = x.getAsJsonObject();
            b.append("| ").append(o.get("card").getAsString()).append(" | ").append(num(o, "perGame")).append(" | ").append(num(o, "pctGames")).append(" |\n");
        }
        b.append("\n| Card (abilities used: activated + triggered) | Uses per game | % of games |\n|---|---|---|\n");
        int k = 0;
        for (var x : e.getAsJsonArray("abilityUses")) {
            if (k++ >= 20) break;
            JsonObject o = x.getAsJsonObject();
            b.append("| ").append(o.get("card").getAsString()).append(" | ").append(num(o, "perGame")).append(" | ").append(num(o, "pctGames")).append(" |\n");
        }
    }

    static String esc(String s) { return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"); }

    /** CSV-quote a value. */
    static String q(String s) {
        if (s == null) return "";
        return s.contains(",") || s.contains("\"") || s.contains("\n") ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }

    static String num(JsonObject o, String key) { return o.get(key).isJsonNull() ? "-" : o.get(key).getAsString(); }

    static Double pct(int a, int b) { return b == 0 ? null : Math.round(1000.0 * a / b) / 10.0; }

    static Double avg(List<Integer> l) {
        return l.isEmpty() ? null : Math.round(10.0 * l.stream().mapToInt(i -> i).sum() / l.size()) / 10.0;
    }

    static Double median(List<Integer> l) {
        if (l.isEmpty()) return null;
        List<Integer> s = new ArrayList<>(l);
        Collections.sort(s);
        int n = s.size();
        return n % 2 == 1 ? s.get(n / 2) : (s.get(n / 2 - 1) + s.get(n / 2)) / 2.0;
    }
}
