// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpServer;

/**
 * 0.3.3: card updates and the card files Proliferate repaired itself (engine/patches/forge-gui/res; OurCards, CardSync). A small
 * Forge folder in a temp folder, packed the way bridge/Launcher.java does it, and a stand-in for GitHub on 127.0.0.1: no network,
 * no real install. Run by name with LiveTests (an update needs Forge loaded): java bridge/Launcher.java test cardOursNotOffered cardOursNotReplaced ...
 */
final class CardSyncTests {
    private CardSyncTests() {}

    static Map<String, UpdateTests.Test> all() {
        Map<String, UpdateTests.Test> m = new LinkedHashMap<>();
        m.put("cardOursNotOffered", CardSyncTests::notOffered);
        m.put("cardOursNotReplaced", CardSyncTests::notReplaced);
        m.put("cardOursAutomatic", CardSyncTests::automatic);
        m.put("cardOursAfterOldUpdate", CardSyncTests::afterOldUpdate);
        m.put("cardOursStagedByOld", CardSyncTests::stagedByOld);
        m.put("cardOursStagedZipInUse", CardSyncTests::stagedZipInUse);
        m.put("cardOursRollback", CardSyncTests::rollback);
        m.put("cardHandMadeStays", CardSyncTests::handMadeStays);
        m.put("cardListMissingOrDamaged", CardSyncTests::listMissingOrDamaged);
        m.put("cardListInThePackage", CardSyncTests::listInThePackage);
        m.put("cardRecordAfterPacking", CardSyncTests::recordAfterPacking);
        m.put("cardRecordUnzippedOver", CardSyncTests::recordUnzippedOver);
        m.put("cardEarlierVersionsKnown", CardSyncTests::earlierVersionsKnown);
        m.put("cardListAlwaysTodays", CardSyncTests::listAlwaysTodays);
        m.put("cardUndoOnlyThisVersion", CardSyncTests::undoOnlyThisVersion);
        m.put("cardUndoMarked", CardSyncTests::undoMarked);
        m.put("cardUndoHalfIn", CardSyncTests::undoHalfIn);
        m.put("cardFailedKeepsUndo", CardSyncTests::failedKeepsUndo);
        m.put("cardFailedLeavesNothing", CardSyncTests::failedLeavesNothing);
        m.put("cardFailedSaysWhy", CardSyncTests::failedSaysWhy);
        m.put("cardRecordWrittenWhole", CardSyncTests::recordWrittenWhole);
        m.put("cardOursOverLooseFiles", CardSyncTests::oursOverLooseFiles);
        m.put("cardOursLooseGoAway", CardSyncTests::oursLooseGoAway);
        m.put("cardOursRenamedNotCounted", CardSyncTests::oursRenamedNotCounted);
        m.put("cardFailedDownloadAgain", CardSyncTests::failedDownloadAgain);
        m.put("cardNewerEngineNotCounted", CardSyncTests::newerEngineNotCounted);
        return m;
    }

    static void check(boolean ok, String what) { LiveTests.check(ok, what); }

    // ------------------------------------------------------------------ the small world

    static final String C = "cardsfolder/", T = "tokenscripts/", E = "editions/";
    static final String DEAL = C + "d/dark_deal.txt", RACK = C + "s/scroll_rack.txt", WARD = C + "t/timely_ward.txt",
            UPCOMING = C + "upcoming/princess_irulan_corrino.txt", MOVED = C + "p/princess_irulan_corrino.txt",
            OLD = C + "z/zz_old_card.txt", NEW = C + "z/zz_new_card.txt", HAND = C + "z/zz_hand_card.txt",
            TOKEN = T + "zz_ours_token.txt", NEW_TOKEN = T + "zz_new_token.txt", EDITION = E + "Zz Ours.txt", LIST = "proliferate-cards.json";
    static final String COMMIT = "c".repeat(40);
    static final long PACKED = Instant.parse("2026-12-01T12:00:00Z").toEpochMilli(), LATER = Instant.parse("2026-12-08T12:00:00Z").toEpochMilli();

    record Item(String text, long time) { }

    static String card(String name, String pt) { return "Name:" + name + "\nManaCost:1 G\nTypes:Creature Elf\nPT:" + pt + "\nOracle:\n"; }
    static String token(String name, String pt) { return "Name:" + name + "\nManaCost:no cost\nColors:red\nTypes:Creature Goblin\nPT:" + pt + "\nOracle:\n"; }
    static String edition(String date) { return "[metadata]\nCode=ZZO\nDate=" + date + "\nName=Zz Ours\nType=Other\n\n[cards]\n1 C Forest @Nobody\n"; }

    /** Forge's version of one of our cards: the "computer players skip this" line we took out is still there. */
    static String forges(String ours) { return lf(ours).replaceFirst("\nTypes:", "\nAI:RemoveDeck:All\n# the stand-in for Forge\nTypes:"); }
    static String lf(String s) { return s == null ? null : s.replace("\r\n", "\n"); }
    static String sha(String s) { return CardSync.blobSha(s.getBytes(StandardCharsets.UTF_8)); }

    static final class World implements AutoCloseable {
        final Path root = Files.createTempDirectory("prolif-cards"), run = root.resolve("engine/forge/forge-run"), res = run.resolve("res");
        final Map<String, String> ours = new TreeMap<>();      // every file of engine/patches, and one token + one edition
        final Map<String, Item> live = new TreeMap<>();        // what the package holds
        final Map<String, String> forge = new TreeMap<>();     // what "GitHub" has
        final List<String> log = new ArrayList<>(), asked = java.util.Collections.synchronizedList(new ArrayList<>());   // asked: one card's history (GitHub allows 60 requests an hour)
        final HttpServer hub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 50);
        final String api = CardSync.api, raw = CardSync.raw;
        volatile String fails;                                 // this file's download answers 500

        World() throws Exception {
            Path real = LiveTests.bridge.toAbsolutePath().normalize(), patches = root.resolve("engine/patches/forge-gui/res");
            Path from = real.resolveSibling("engine").resolve("patches/forge-gui/res");
            try (Stream<Path> s = Files.walk(from)) {
                for (Path p : (Iterable<Path>) s.filter(Files::isRegularFile)::iterator) {
                    String rel = from.relativize(p).toString().replace('\\', '/');
                    if (!rel.startsWith(C) && !rel.startsWith(T) && !rel.startsWith(E)) continue;
                    ours.put(rel, Files.readString(p));
                }
            }
            check(ours.containsKey(DEAL) && ours.containsKey(RACK) && ours.containsKey(WARD) && ours.containsKey(UPCOMING), "the four real cards these tests use are in engine/patches");
            ours.put(TOKEN, token("Zz Ours", "2/2"));
            ours.put(EDITION, edition("2026-02-02"));
            for (var e : ours.entrySet()) {
                write(patches.resolve(e.getKey()), e.getValue());
                live.put(e.getKey(), new Item(e.getValue(), PACKED));
                forge.put(e.getKey(), forges(e.getValue()));
            }
            forge.put(EDITION, edition("2026-03-03"));
            forge.put(TOKEN, token("Zz Ours", "3/3"));
            forge.put(MOVED, forge.remove(UPCOMING));          // Forge moved it out of upcoming/
            live.put(OLD, new Item(card("Zz Old Card", "1/1"), PACKED));
            forge.put(OLD, card("Zz Old Card", "2/2"));
            forge.put(NEW, card("Zz New Card", "3/3"));
            forge.put(NEW_TOKEN, token("Zz New", "1/1"));
            // earlier versions that were shipped: Scroll Rack, the token and the edition had Forge's text once
            StringBuilder before = new StringBuilder(Files.readString(real.resolveSibling("tools").resolve("release/card-files-before.txt")));
            for (String k : List.of(RACK, TOKEN, EDITION)) before.append(k).append(' ').append(sha(forge.get(k))).append('\n');
            write(root.resolve("tools/release/card-files-before.txt"), before.toString());
            Files.createDirectories(root.resolve("bridge"));
            Files.copy(real.resolve("Launcher.java"), root.resolve("bridge/Launcher.java"));
            pack();
            launcher("card-list");   // before 0.3.3: no such command, so no list, as in 0.3.2's package

            hub.createContext("/", x -> {
                String path = URLDecoder.decode(x.getRequestURI().getRawPath(), StandardCharsets.UTF_8), answer = null;
                if (path.equals("/api/commits/master")) answer = "{\"sha\":\"" + COMMIT + "\",\"commit\":{\"committer\":{\"date\":\"2026-12-05T00:00:00Z\"}}}";
                else if (path.equals("/api/commits") && asked.add(x.getRequestURI().getQuery())) answer = "[{\"commit\":{\"committer\":{\"date\":\"2026-12-05T00:00:00Z\"}}}]";
                else if (path.equals("/api/git/trees/" + COMMIT)) {
                    JsonArray tree = new JsonArray();
                    for (var e : forge.entrySet()) {
                        JsonObject o = new JsonObject();
                        o.addProperty("path", "forge-gui/res/" + e.getKey());
                        o.addProperty("type", "blob");
                        o.addProperty("sha", sha(e.getValue()));
                        tree.add(o);
                    }
                    JsonObject o = new JsonObject();
                    o.add("tree", tree);
                    o.addProperty("truncated", false);
                    answer = o.toString();
                } else if (path.startsWith("/raw/" + COMMIT + "/forge-gui/res/")) answer = forge.get(path.substring(("/raw/" + COMMIT + "/forge-gui/res/").length()));
                byte[] b = (answer == null ? "none" : answer).getBytes(StandardCharsets.UTF_8);
                boolean fail = fails != null && path.endsWith("/res/" + fails);
                if (fail) x.getResponseHeaders().set("retry-after", "0");
                x.sendResponseHeaders(fail ? 500 : answer == null ? 404 : 200, b.length);
                x.getResponseBody().write(b);
                x.close();
            });
            hub.setExecutor(java.util.concurrent.Executors.newCachedThreadPool(r -> { Thread t = new Thread(r, "stand-in-github"); t.setDaemon(true); return t; }));
            hub.start();
            CardSync.api = "http://127.0.0.1:" + hub.getAddress().getPort() + "/api";
            CardSync.raw = "http://127.0.0.1:" + hub.getAddress().getPort() + "/raw/";
        }

        /** Writes live into the folder. */
        void pack() throws IOException {
            zip(res.resolve("cardsfolder/cardsfolder.zip"), C, live);
            zip(res.resolve("tokenscripts/cardsfolder.zip"), T, live);
            for (var e : live.entrySet()) if (e.getKey().startsWith(E)) {
                write(res.resolve(e.getKey()), e.getValue().text());
                Files.setLastModifiedTime(res.resolve(e.getKey()), java.nio.file.attribute.FileTime.fromMillis(e.getValue().time()));
            }
        }

        int launcher(String command) throws Exception {
            Process p = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx200m", "bridge/Launcher.java", command)
                    .directory(root.toFile()).redirectErrorStream(true).redirectOutput(root.resolve("launcher.log").toFile()).start();
            if (!p.waitFor(90, TimeUnit.SECONDS)) { p.destroy(); throw new AssertionError("the launcher hangs"); }
            return p.exitValue();
        }

        CardSync sync() { return new CardSync(run, log::add); }

        /** What the app does first at every start. */
        boolean start() { return CardSync.applyPending(run, log::add); }

        /** The script Forge would use: the loose files win over the zip. */
        String text(String key) throws IOException {
            if (key.startsWith(E)) return Files.exists(res.resolve(key)) ? lf(Files.readString(res.resolve(key))) : null;
            String kind = key.startsWith(C) ? C : T;
            Path loose = res.resolve(kind + "_cardsync").resolve(key.substring(key.lastIndexOf('/') + 1));
            if (Files.exists(loose)) return lf(Files.readString(loose));
            try (ZipFile z = new ZipFile(res.resolve(kind + "cardsfolder.zip").toFile())) {
                ZipEntry e = z.getEntry(key.substring(kind.length()));
                return e == null ? null : lf(new String(z.getInputStream(e).readAllBytes(), StandardCharsets.UTF_8));
            }
        }

        void allOurs(String when, String... but) throws IOException {
            List<String> lost = new ArrayList<>();
            for (var e : ours.entrySet()) if (!List.of(but).contains(e.getKey()) && !lf(e.getValue()).equals(text(e.getKey()))) lost.add(e.getKey());
            check(lost.isEmpty(), when + ": not our version any more: " + lost + "\n" + String.join("\n", log));
            check(text(MOVED) == null, when + ": Forge's copy of Princess Irulan lies beside ours");
        }

        /** What a card update of 0.3.2 made of the package: Forge's versions of everything, recorded in the manifest. */
        Map<String, Item> updated() {
            Map<String, Item> m = new TreeMap<>(live);
            m.remove(UPCOMING);
            forge.forEach((k, v) -> m.put(k, new Item(v, LATER)));
            return m;
        }

        JsonObject manifest() {
            JsonObject files = new JsonObject(), m = new JsonObject();
            forge.forEach((k, v) -> {
                JsonObject r = new JsonObject();
                r.addProperty("sha", sha(v));
                r.addProperty("upstream", sha(v));
                r.addProperty("commit", COMMIT);
                files.add(k, r);
            });
            m.addProperty("upstreamCommit", COMMIT);
            m.add("files", files);
            return m;
        }

        /** cardsync-pending/ as 0.3.2 left it (no "app" in apply.json: that is new in 0.3.3). */
        void stagedByOld(Map<String, Item> what) throws IOException {
            Path pend = run.resolve("cardsync-pending");
            zip(pend.resolve("cardsfolder.zip"), C, what);
            zip(pend.resolve("tokenscripts.zip"), T, what);
            write(pend.resolve(EDITION), what.get(EDITION).text());
            write(pend.resolve("cardsync.json"), manifest().toString());
            write(pend.resolve("apply.json"), "{\"kind\":\"update\",\"backup\":\"cards-20261208-120000\",\"upstreamCommit\":\"" + COMMIT
                    + "\",\"cardsZip\":true,\"tokensZip\":true,\"editions\":[\"Zz Ours.txt\"],\"deleteEditions\":[],\"manifest\":true}");
        }

        @Override public void close() {
            hub.stop(0);
            CardSync.api = api;
            CardSync.raw = raw;
            UpdateTests.deleteQuietly(root);
        }
    }

    static void write(Path f, String text) throws IOException {
        Files.createDirectories(f.getParent());
        Files.writeString(f, text);
    }

    static void zip(Path f, String kind, Map<String, Item> what) throws IOException {
        Files.createDirectories(f.getParent());
        try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(f))) {
            for (var e : what.entrySet()) {
                if (!e.getKey().startsWith(kind)) continue;
                ZipEntry n = new ZipEntry(e.getKey().substring(kind.length()));
                n.setTime(e.getValue().time());
                z.putNextEntry(n);
                z.write(e.getValue().text().getBytes(StandardCharsets.UTF_8));
                z.closeEntry();
            }
        }
    }

    // ------------------------------------------------------------------ the tests

    /** The shipped manifest names Scroll Rack with Forge's hash ("changed by hand"), all others but Dark Deal are dated later ("installed by hand": a GitHub request each). */
    static void likeTheRealPackage(World w) throws IOException {
        JsonObject files = new JsonObject(), r = new JsonObject(), m = new JsonObject();
        r.addProperty("sha", sha(card("Older", "1/1")));
        r.addProperty("upstream", sha(card("Older", "1/1")));
        files.add(RACK, r);
        m.add("files", files);
        write(w.res.resolve("cardsync.json"), m.toString());
        long minute = LATER;   // no two the same, or that minute would count as the packing time
        for (String k : w.ours.keySet()) if (k.startsWith(C) && !k.equals(DEAL) && !k.equals(RACK)) w.live.put(k, new Item(w.live.get(k).text(), minute += 60_000));
        w.pack();
    }

    static void notOffered() throws Exception {
        try (World w = new World()) {
            likeTheRealPackage(w);
            CardSync cs = w.sync();
            CardSync.Plan plan = cs.check(false, new CardSync.Progress());
            List<String> changed = new ArrayList<>(), added = new ArrayList<>();
            plan.changed.values().forEach(changed::addAll);
            plan.added.values().forEach(added::addAll);
            check(changed.equals(List.of(OLD)), "the check offers our own cards as changed: " + changed);
            check(added.equals(List.of(NEW, NEW_TOKEN)), "new: only what is really new, got " + added);
            check(plan.moves.isEmpty() && plan.keptManual.isEmpty() && plan.updatedManual.isEmpty(), "none of ours moved or 'yours': " + plan.moves + plan.keptManual + plan.updatedManual);
            JsonObject s = cs.summary(plan);
            check(s.get("new").getAsInt() == 2 && s.get("changed").getAsInt() == 1 && s.get("removedUpstream").getAsInt() == 0 && s.get("moved").getAsInt() == 0, "the numbers leave ours out: " + s);
            check(w.asked.isEmpty(), w.asked.size() + " GitHub requests for our own cards: " + w.asked);
            check(w.log.stream().anyMatch(l -> l.contains("ours stay") && l.contains("Dark Deal")), "the log names what Forge has changed: " + w.log);
            check(w.log.stream().noneMatch(l -> l.contains("ours stay") && l.contains("Scroll Rack")), "but not a version we know: " + w.log);
        }
    }

    static void notReplaced() throws Exception {
        try (World w = new World()) {
            likeTheRealPackage(w);
            JsonObject r = w.sync().update(new CardSync.Progress());
            check(r.get("pendingRestart").getAsBoolean(), "something was staged: " + r);
            try (ZipFile z = new ZipFile(w.run.resolve("cardsync-pending/cardsfolder.zip").toFile())) {
                String staged = new String(z.getInputStream(z.getEntry("d/dark_deal.txt")).readAllBytes(), StandardCharsets.UTF_8);
                check(lf(staged).equals(lf(w.ours.get(DEAL))), "the staged zip holds Forge's Dark Deal");
            }
            check(w.asked.isEmpty(), w.asked.size() + " GitHub requests for our own cards: " + w.asked);
            check(w.start(), "applied");
            w.allOurs("after the update");
            check(w.forge.get(OLD).equals(w.text(OLD)) && w.forge.get(NEW).equals(w.text(NEW)) && w.forge.get(NEW_TOKEN).equals(w.text(NEW_TOKEN)),
                    "the other changed and new cards are in: " + r);
            // Forge renames one of ours: no second copy of it
            w.forge.remove(DEAL);
            w.forge.put(C + "d/dark_deal_renamed.txt", forges(w.ours.get(DEAL)));
            r = w.sync().update(new CardSync.Progress());
            w.start();
            check(w.text(C + "d/dark_deal_renamed.txt") == null && r.get("failedCount").getAsInt() == 1, "a second Dark Deal came in under another file name: " + r);
            w.allOurs("after the renamed one");
        }
    }

    /** "Install new cards automatically": the 45-second check counts, then installs by itself. */
    static void automatic() throws Exception {
        String data = System.getProperty("proliferate.data");
        var shared = CardSync.class.getDeclaredField("shared");
        shared.setAccessible(true);
        Object was = shared.get(null);
        try (World w = new World()) {
            System.setProperty("proliferate.data", w.root.resolve("data").toString());
            write(AppUpdate.settingsFile(), "{\"autoInstallCards\":true}");
            shared.set(null, w.sync());
            AppUpdate.checkCards(true);
            JsonObject auto = AppUpdate.readJson(w.run.resolve("cardsync-auto.json"));
            for (int i = 0; i < 600; i++) {
                JsonObject st = CardSync.api(null, "/api/cards/status", "GET");
                if (st.has("job") && !st.getAsJsonObject("job").get("running").getAsBoolean()) break;
                Thread.sleep(100);
            }
            check(Files.exists(w.run.resolve("cardsync-pending/apply.json")), "it installed by itself: " + w.log);
            w.start();
            w.allOurs("after the automatic install");
            check(auto.get("newCards").getAsInt() == 1 && auto.get("changedCards").getAsInt() == 1, "the notice's numbers leave ours out: " + auto);
            check(w.forge.get(NEW).equals(w.text(NEW)), "the new card is in");
        } finally {
            shared.set(null, was);
            AppUpdate.cardsState = "idle";
            if (data == null) System.clearProperty("proliferate.data"); else System.setProperty("proliferate.data", data);
        }
    }

    /** A folder where a card update of 0.3.2 had put Forge's versions, now with this version's list. */
    static void afterOldUpdate() throws Exception {
        try (World w = new World()) {
            Map<String, Item> then = w.updated();
            w.live.clear();
            w.live.putAll(then);
            w.pack();
            write(w.res.resolve("cardsync.json"), w.manifest().toString());
            write(w.res.resolve(C + "_cardsync/dark_deal.txt"), w.forge.get(DEAL));   // loose files left beside the zip
            w.start();
            w.allOurs("after the start");
            check(w.forge.get(OLD).equals(w.text(OLD)) && w.forge.get(NEW).equals(w.text(NEW)) && w.forge.get(NEW_TOKEN).equals(w.text(NEW_TOKEN)), "the other updated cards stay");
            JsonObject files = CardSync.obj(w.sync().manifest(), "files");
            check(!files.has(DEAL) && !files.has(MOVED) && files.has(OLD), "the manifest no longer calls ours installed by an update");
            w.log.clear();
            w.start();
            check(w.log.isEmpty(), "the next start has nothing to do: " + w.log);
        }
    }

    static void stagedByOld() throws Exception {
        try (World w = new World()) {
            w.stagedByOld(w.updated());
            write(w.res.resolve(C + "_cardsync/dark_deal.txt"), w.forge.get(DEAL));   // in use already as loose files
            check(w.start(), "applied: " + w.log);
            w.allOurs("after the staged update");
            check(w.forge.get(OLD).equals(w.text(OLD)) && w.forge.get(NEW).equals(w.text(NEW)), "the other staged cards are in");
            check(!Files.exists(w.run.resolve("cardsync-pending")) && !Files.exists(w.res.resolve(C + "_cardsync")), "nothing waits any more");
        }
    }

    /** Another program has the zip open: Windows can't replace it (loose files then), a Mac can. The cards are right on both. */
    static void stagedZipInUse() throws Exception {
        try (World w = new World()) {
            w.stagedByOld(w.updated());
            try (ZipFile open = new ZipFile(w.res.resolve("cardsfolder/cardsfolder.zip").toFile())) {
                w.start();
                check(lf(w.ours.get(DEAL)).equals(w.text(DEAL)) && w.forge.get(OLD).equals(w.text(OLD)), "while it is open: ours, and the other new cards: " + w.log);
            }
            check(w.start(), "applied once it is free: " + w.log);
            w.allOurs("afterwards");
        }
        // the same with nothing staged: an old update's zip that can't be replaced right now
        try (World w = new World()) {
            Map<String, Item> then = w.updated();
            w.live.clear();
            w.live.putAll(then);
            w.pack();
            write(w.res.resolve("cardsync.json"), w.manifest().toString());
            try (ZipFile open = new ZipFile(w.res.resolve("cardsfolder/cardsfolder.zip").toFile())) {
                w.start();
                check(lf(w.ours.get(DEAL)).equals(w.text(DEAL)), "ours while it is open: " + w.log);
            }
            w.start();
            w.allOurs("afterwards");
        }
    }

    /** Undo with a backup that holds older versions of ours: an older Scroll Rack, token and edition, and Forge's Dark Deal (from an update before that). */
    static void rollback() throws Exception {
        try (World w = new World()) {
            Map<String, Item> then = new TreeMap<>(w.live);
            for (String k : List.of(DEAL, RACK, TOKEN, EDITION)) then.put(k, new Item(w.forge.get(k), PACKED));
            Path b = w.run.resolve("backups/cards-20261208-120000");
            zip(b.resolve("cardsfolder.zip"), C, then);
            zip(b.resolve("tokenscripts.zip"), T, then);
            write(b.resolve(EDITION), then.get(EDITION).text());
            JsonObject m = w.manifest(), all = m.getAsJsonObject("files"), only = new JsonObject(), info = new JsonObject();
            only.add(DEAL, all.get(DEAL));
            m.add("files", only);
            info.addProperty("createdAt", "2026-12-08T12:00:00Z");
            JsonArray ed = new JsonArray();
            ed.add("Zz Ours.txt");
            info.add("replacedEditions", ed);
            info.add("addedEditions", new JsonArray());
            info.add("manifest", m);
            info.addProperty("app", Release.current());   // made by this version (cardUndoOnlyThisVersion: another one's isn't offered)
            write(b.resolve("backup.json"), info.toString());
            w.live.put(OLD, new Item(w.forge.get(OLD), LATER));
            w.pack();
            JsonObject r = w.sync().rollback();
            check(r.get("ok").getAsBoolean(), "undone: " + r);
            w.start();
            check(card("Zz Old Card", "1/1").equals(w.text(OLD)), "the undo itself worked");
            w.allOurs("after the undo");
        }
    }

    /** A card changed by hand stays, on our list or not: through a check, an update and a staged update of 0.3.2. */
    static void handMadeStays() throws Exception {
        try (World w = new World()) {
            String mine = lf(w.ours.get(DEAL)).replace("ManaCost:2 B", "ManaCost:B"), hand = card("Zz Hand Card", "9/9");
            check(!mine.equals(lf(w.ours.get(DEAL))), "a changed Dark Deal");
            w.live.put(DEAL, new Item(mine, LATER));
            w.live.put(HAND, new Item(hand, LATER));
            w.pack();
            w.start();
            check(mine.equals(w.text(DEAL)) && hand.equals(w.text(HAND)), "at the start: " + w.log);
            w.sync().update(new CardSync.Progress());
            w.start();
            check(mine.equals(w.text(DEAL)) && hand.equals(w.text(HAND)), "after an update: " + w.log);
            w.allOurs("the rest", DEAL);
            Map<String, Item> staged = w.updated();
            staged.put(DEAL, new Item(mine, LATER));
            w.stagedByOld(staged);
            w.start();
            check(mine.equals(w.text(DEAL)), "after a staged update of 0.3.2: " + w.log);
            w.allOurs("the rest, staged", DEAL);
        }
    }

    static void listMissingOrDamaged() throws Exception {
        try (World w = new World()) {   // no list in the project's own folder (never shipped): as before
            Files.deleteIfExists(w.res.resolve(LIST));
            write(w.run.resolve("PACKED_FROM.txt"), "x\n");
            CardSync.Plan plan = w.sync().check(false, new CardSync.Progress());
            check(plan.changed.get(CardSync.Kind.CARD).contains(DEAL) && plan.added.get(CardSync.Kind.CARD).contains(NEW), "no list: works as it always did");
            check(w.start(), "and starts");
        }
        // Every package has a list, so one without it ("" here) or with an empty one lost it: a file missing after unzipping, taken by a
        // virus scanner, or a Store or Mac copy of Forge made by an earlier build. As harmful as a damaged one, so treated the same.
        for (String damaged : List.of("", "{\"version\":1,\"files\":{}}", "{", "{\"version\":1}", "{\"files\":{\"" + DEAL + "\":{\"sha\":\"1\",\"before\":[],\"text\":\"x\"}}}")) {
            try (World w = new World()) {   // damaged: nothing that came with the app is replaced; new cards still come
                if (damaged.isEmpty()) Files.deleteIfExists(w.res.resolve(LIST)); else write(w.res.resolve(LIST), damaged);
                CardSync.Plan plan = w.sync().check(false, new CardSync.Progress());
                check(plan.count(plan.changed) == 0 && plan.moves.isEmpty() && plan.added.get(CardSync.Kind.CARD).equals(List.of(NEW)), "damaged list '" + damaged + "': " + plan.changed + plan.added);
                w.sync().update(new CardSync.Progress());
                check(w.start(), "the new card goes in: " + w.log);
                check(w.forge.get(NEW).equals(w.text(NEW)), "it is there");
                w.allOurs("damaged list, after an update");
                w.stagedByOld(w.updated());
                check(!w.start(), "what 0.3.2 staged waits");
                w.allOurs("damaged list, staged by 0.3.2");
            }
        }
    }

    /**
     * 0.3.2's package said a card update had installed 163 files, but the cards had been packed again since: the older ones in it
     * counted as "changed by hand" and players never got Forge's. Packed afresh, that record goes; a package with a wrong one is stopped.
     */
    static void recordAfterPacking() throws Exception {
        try (World w = new World()) {
            for (var e : w.live.entrySet()) write(w.root.resolve("engine/forge/forge-gui/res").resolve(e.getKey()), e.getValue().text());
            Path record = w.res.resolve("cardsync.json");
            JsonObject m = w.manifest(), all = m.getAsJsonObject("files"), few = new JsonObject();
            few.add(OLD, all.get(OLD));     // recorded with Forge's newer text, which the packing takes out again
            few.add(RACK, all.get(RACK));   // one of ours was among the 163
            m.add("files", few);
            write(record, m.toString());
            check(w.launcher("pack-cards") == 0, "packed: " + Files.readString(w.root.resolve("launcher.log")));
            check(card("Zz Old Card", "1/1").equals(w.text(OLD)), "the packing puts the older card in");
            Files.delete(w.run.resolve("PACKED_FROM.txt"));   // as in a package
            CardSync.Plan plan = w.sync().check(false, new CardSync.Progress());
            List<String> changed = new ArrayList<>();
            plan.changed.values().forEach(changed::addAll);
            check(changed.equals(List.of(OLD)) && plan.keptManual.isEmpty(), "a card Forge changed is not offered: changed " + changed + ", 'changed by hand' " + plan.keptManual);
            check(w.asked.isEmpty(), w.asked.size() + " GitHub requests: " + w.asked);
            check(w.launcher("packed-check") == 0, "a fresh packing passes: " + Files.readString(w.root.resolve("launcher.log")));
            write(record, m.toString());
            check(w.launcher("packed-check") == 1 && Files.readString(w.root.resolve("launcher.log")).contains(OLD), "a record of a card that isn't in the zip stops the build");
            few.remove(OLD);
            write(record, m.toString());
            check(w.launcher("packed-check") == 0, "one about our own cards doesn't matter (the list says they are ours)");
            JsonObject right = new JsonObject();
            right.addProperty("sha", sha(w.text(OLD)));
            right.addProperty("upstream", sha(w.text(OLD)));
            few.add(OLD, right);
            write(record, CardSync.GSON.toJson(m));
            check(w.launcher("packed-check") == 0, "a true record passes: " + Files.readString(w.root.resolve("launcher.log")));
        }
    }

    /** "Updating by hand": this version's package unzipped over 0.3.2's folder. Files only in the old one stay, so ours must have the record too. */
    static void recordUnzippedOver() throws Exception {
        try (World w = new World()) {
            for (var e : w.live.entrySet()) write(w.root.resolve("engine/forge/forge-gui/res").resolve(e.getKey()), e.getValue().text());
            check(w.launcher("pack-cards") == 0 && w.launcher("packed-check") == 0, "packed: " + Files.readString(w.root.resolve("launcher.log")));
            Path app = w.root.resolve("app/forge-run"), record = app.resolve("res/cardsync.json");
            JsonObject m = w.manifest(), few = new JsonObject();
            few.add(OLD, m.getAsJsonObject("files").get(OLD));   // "a card update installed Forge's newer one"; the zip has the older one
            m.add("files", few);
            write(record, m.toString());
            try (Stream<Path> s = Files.walk(w.res)) {
                for (Path p : (Iterable<Path>) s.filter(Files::isRegularFile)::iterator) {
                    Path to = app.resolve("res").resolve(w.res.relativize(p).toString());
                    Files.createDirectories(to.getParent());
                    Files.copy(p, to, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
            CardSync cs = new CardSync(app, w.log::add);
            CardSync.Plan plan = cs.check(false, new CardSync.Progress());
            check(CardSync.obj(cs.manifest(), "files").size() == 0, "the old record is still there: " + cs.manifest());
            check(plan.changed.get(CardSync.Kind.CARD).equals(List.of(OLD)) && plan.keptManual.isEmpty(), "Forge's update is held back: changed " + plan.changed + ", kept " + plan.keptManual);
            cs.update(new CardSync.Progress());   // with an empty record: update, start and undo work
            check(CardSync.applyPending(app, w.log::add) && CardSync.obj(cs.manifest(), "files").has(OLD), "updated: " + w.log);
            check(cs.rollback().get("ok").getAsBoolean() && CardSync.applyPending(app, w.log::add) && CardSync.obj(cs.manifest(), "files").size() == 0, "undone: " + w.log);
            Files.delete(w.res.resolve("cardsync.json"));
            check(w.launcher("packed-check") == 1, "a package without the record is stopped");
            check(w.launcher("card-list") == 0 && w.launcher("packed-check") == 0, "card-list writes it: " + Files.readString(w.root.resolve("launcher.log")));
        }
    }

    /** A repaired card whose earlier version isn't in card-files-before.txt would pass for one changed by hand and stay old: the build stops. */
    static void earlierVersionsKnown() throws Exception {
        try (World w = new World()) {
            JsonObject files = com.google.gson.JsonParser.parseString(Files.readString(w.res.resolve(LIST))).getAsJsonObject().getAsJsonObject("files");
            for (String s : List.of("b/blessing_of_frost.txt fe510a6da0eea819eaa4cca57994af5cddea6484", "h/haphazard_bombardment.txt 56e0d5124fb456270b21ad7a6ee6341acb3af5db",
                    "i/invasion_of_alara_awaken_the_maelstrom.txt cb36ede607c4bc07b6887ec70e73620641fbd0ee", "s/scroll_rack.txt 4564c22f35c9f69cbb3c05029e12041c42f8010b")) {   // shipped: 0.2.0 to 0.3.2; Scroll Rack in 0.2.0
                String[] kh = s.split(" ");
                check(files.getAsJsonObject(C + kh[0]).get("before").toString().contains(kh[1]), "the shipped version of " + kh[0] + " is known");
            }
            Path before = w.root.resolve("tools/release/card-files-before.txt");
            String all = lf(Files.readString(before)), without = String.join("\n", all.lines().filter(l -> !l.startsWith(DEAL + " ")).toList()) + "\n";
            check(!without.equals(all) && w.launcher("packed-check") == 0, "all known: " + Files.readString(w.root.resolve("launcher.log")));
            for (String none : List.of(without, without + DEAL + " " + sha(lf(w.ours.get(DEAL))) + "\n")) {   // today's own hash is not an earlier one
                write(before, none);
                w.launcher("card-list");
                check(w.launcher("packed-check") == 1 && Files.readString(w.root.resolve("launcher.log")).contains(DEAL), "no earlier version of Dark Deal: no build");
            }
            write(before, without + "# new: " + DEAL + "\n");
            w.launcher("card-list");
            check(w.launcher("packed-check") == 0, "noted as new: " + Files.readString(w.root.resolve("launcher.log")));
        }
    }

    /** GitHub's cached Forge folder is packed already: the list in it follows card-files-before.txt all the same. */
    static void listAlwaysTodays() throws Exception {
        try (World w = new World()) {
            for (var e : w.live.entrySet()) write(w.root.resolve("engine/forge/forge-gui/res").resolve(e.getKey()), e.getValue().text());
            check(w.launcher("pack-cards") == 0 && w.launcher("packed-check") == 0, "packed: " + Files.readString(w.root.resolve("launcher.log")));
            Path before = w.root.resolve("tools/release/card-files-before.txt");
            String old = sha(card("Dark Deal", "0/1"));
            write(before, Files.readString(before) + DEAL + " " + old + "\n");
            check(w.launcher("pack-cards") == 0 && Files.readString(w.res.resolve(LIST)).contains(old), "the list has the new line");
            check(w.launcher("packed-check") == 0, "and the build goes on: " + Files.readString(w.root.resolve("launcher.log")));
        }
    }

    /** 0.3.3, back to 0.3.2, a card update there, 0.3.3 again: Undo would put 0.3.2's whole card file in. Only this version's backups are offered. */
    static void undoOnlyThisVersion() throws Exception {
        try (World w = new World()) {
            w.sync().update(new CardSync.Progress());
            check(w.start(), "updated: " + w.log);
            Path b = w.sync().latestBackup(), info = b.resolve("backup.json");
            check(w.sync().status().get("canUndo").getAsBoolean() && Release.current().equals(CardSync.str(w.sync().readJson(info), "app")), "this version's backup is marked and offered");
            for (String app : new String[] {null, "0.0.1"}) {   // null: as 0.3.2 wrote it
                mark(w, info, app);
                check(w.sync().latestBackup() == null && !w.sync().status().get("canUndo").getAsBoolean(), "a backup of another version is offered: " + app);
                check(!w.sync().rollback().get("ok").getAsBoolean() && Files.exists(info) && Files.exists(b.resolve("cardsfolder.zip")), "not undone, and the files stay");
                check(w.forge.get(OLD).equals(w.text(OLD)), "the cards stay");
            }
            mark(w, info, Release.current());
            check(w.sync().rollback().get("ok").getAsBoolean() && w.start() && card("Zz Old Card", "1/1").equals(w.text(OLD)), "this version's is undone: " + w.log);
            w.allOurs("after the undo");
        }
    }

    static void mark(World w, Path info, String app) throws IOException {
        JsonObject o = w.sync().readJson(info);
        o.remove("app");
        if (app != null) o.addProperty("app", app);
        write(info, o.toString());
    }

    /** An undo that has to wait for the next start says which version staged it (AppUpdate throws a staged change without that away). */
    static void undoMarked() throws Exception {
        try (World w = new World()) {
            Path marker = w.run.resolve("cardsync-pending/apply.json");
            w.sync().update(new CardSync.Progress());
            check(Release.current().equals(CardSync.str(w.sync().readJson(marker), "app")), "the staged update is marked");
            check(w.start(), "updated: " + w.log);
            Path b = w.sync().latestBackup(), info = b.resolve("backup.json"), stuck = w.res.resolve(E + "Zz Stuck.txt");
            JsonObject o = w.sync().readJson(info);
            JsonArray eds = new JsonArray();
            eds.add("Zz Stuck.txt");
            o.add("replacedEditions", eds);
            write(info, o.toString());
            write(b.resolve(E + "Zz Stuck.txt"), edition("2026-01-01"));
            write(stuck.resolve("x"), "a folder in the way: the undo can't finish now, on any system");
            JsonObject r = w.sync().rollback(), a = w.sync().readJson(marker);
            check(r.get("pendingRestart").getAsBoolean() && "rollback".equals(CardSync.str(a, "kind")), "it waits: " + r);
            check(Release.current().equals(CardSync.str(a, "app")), "marked with this version: " + a);
            Files.delete(stuck.resolve("x"));
            Files.delete(stuck);
            check(w.start() && card("Zz Old Card", "1/1").equals(w.text(OLD)), "finished at the next start: " + w.log);
            w.allOurs("after the undo");
        }
    }

    /** A start put the cards in, then a file was in use. "Cancelled, nothing else changed" was untrue: the new cards stayed, with the old record. */
    static void undoHalfIn() throws Exception {
        try (World w = new World()) {
            Path pend = w.run.resolve("cardsync-pending"), marker = pend.resolve("apply.json"), stuck = w.res.resolve(E + "Zz Stuck.txt");
            w.sync().update(new CardSync.Progress());
            JsonObject a = w.sync().readJson(marker);
            JsonArray eds = a.has("editions") ? a.getAsJsonArray("editions") : new JsonArray();
            eds.add("Zz Stuck.txt");
            a.add("editions", eds);
            write(marker, a.toString());
            write(pend.resolve(E + "Zz Stuck.txt"), edition("2026-01-01"));
            write(stuck.resolve("x"), "a folder in the way: the update can't finish now, on any system");
            String before = w.text(OLD);
            check(!w.start() && w.forge.get(NEW).equals(w.text(NEW)) && !before.equals(w.text(OLD)), "reached: the cards are in, the rest waits: " + w.log);
            JsonObject r = w.sync().rollback();
            check(!r.get("ok").getAsBoolean() && r.has("error") && r.get("error").getAsString().startsWith("Part of this card update is already in"), "it can't be cancelled any more: " + r);
            check(Files.exists(marker) && w.sync().latestBackup() != null, "the update still waits, its backup is still there");
            Files.delete(stuck.resolve("x"));
            Files.delete(stuck);
            check(w.start(), "finished at the next start: " + w.log);

            // the Undo itself, stopped half way: the same
            Path b = w.sync().latestBackup();
            JsonObject o = w.sync().readJson(b.resolve("backup.json"));
            JsonArray old = new JsonArray();
            old.add("Zz Stuck.txt");
            o.add("replacedEditions", old);
            write(b.resolve("backup.json"), o.toString());
            write(b.resolve(E + "Zz Stuck.txt"), edition("2026-01-01"));
            Files.deleteIfExists(stuck);
            write(stuck.resolve("x"), "in the way again");
            r = w.sync().rollback();
            check(r.get("pendingRestart").getAsBoolean(), "the undo waits: " + r);
            w.start();
            check(before.equals(w.text(OLD)), "reached: the old cards are back, the rest waits: " + w.log);
            r = w.sync().rollback();
            check(!r.get("ok").getAsBoolean() && r.has("error"), "nor can this be cancelled: " + r);
            Files.delete(stuck.resolve("x"));
            Files.delete(stuck);
            check(w.start() && before.equals(w.text(OLD)) && !Files.exists(pend), "undone at the next start: " + w.log);
            w.allOurs("after the undo");

            // one that nothing has touched can still be cancelled
            w.sync().update(new CardSync.Progress());
            r = w.sync().rollback();
            check(r.get("ok").getAsBoolean() && r.has("cancelled") && !Files.exists(pend) && before.equals(w.text(OLD)), "cancelled: " + r);
        }
    }

    /** The daily check, as the notice gets its numbers; nothing is installed. */
    static JsonObject notice(World w) throws Exception {
        String data = System.getProperty("proliferate.data");
        var shared = CardSync.class.getDeclaredField("shared");
        shared.setAccessible(true);
        Object was = shared.get(null);
        try {
            System.setProperty("proliferate.data", w.root.resolve("data").toString());
            write(AppUpdate.settingsFile(), "{\"autoInstallCards\":false}");
            shared.set(null, w.sync());
            AppUpdate.checkCards(true);
            check(!"offline".equals(AppUpdate.cardsState), "the card check itself failed, so there is no notice to look at: " + AppUpdate.cardsError);
            return AppUpdate.readJson(w.run.resolve("cardsync-auto.json"));
        } finally {
            shared.set(null, was);
            AppUpdate.cardsState = "idle";
            if (data == null) System.clearProperty("proliferate.data"); else System.setProperty("proliferate.data", data);
        }
    }

    /** The app closed while it writes the record must not leave half of one: a second file is written and moved into place. A second name for the old file (a hard link) shows whether that one was written into. */
    static void recordWrittenWhole() throws Exception {
        try (World w = new World()) {   // at a start, after an old update
            Map<String, Item> then = w.updated();
            w.live.clear();
            w.live.putAll(then);
            w.pack();
            Path record = w.res.resolve("cardsync.json"), same = w.root.resolve("same.json");
            String old = w.manifest().toString();
            write(record, old);
            Files.createLink(same, record);
            w.start();
            check(!CardSync.obj(w.sync().manifest(), "files").has(DEAL), "the record was changed: " + w.log);
            check(Files.readString(same).equals(old), "by writing into the only copy");
        }
        try (World w = new World()) {   // a staged one
            w.stagedByOld(w.updated());
            Path record = w.run.resolve("cardsync-pending/cardsync.json"), same = w.root.resolve("same.json");
            String old = Files.readString(record);
            Files.createLink(same, record);
            check(w.start() && !CardSync.obj(w.sync().manifest(), "files").has(DEAL), "the staged record was changed: " + w.log);
            check(Files.readString(same).equals(old), "by writing into the only copy");
        }
    }

    /** 0.3.2 left Forge's Dark Deal as a loose file, and this start can't finish: the loose file must not win until the next one. */
    static void oursOverLooseFiles() throws Exception {
        try (World w = new World()) {   // the card zip goes in, the token zip is in use (Windows; elsewhere both go in)
            w.stagedByOld(w.updated());
            write(w.res.resolve(C + "_cardsync/dark_deal.txt"), w.forge.get(DEAL));
            try (ZipFile open = new ZipFile(w.res.resolve("tokenscripts/cardsfolder.zip").toFile())) {
                w.start();
                check(lf(w.ours.get(DEAL)).equals(w.text(DEAL)), "Forge's loose Dark Deal wins while the token zip is in use: " + w.log);
            }
            check(w.start(), "applied: " + w.log);
            w.allOurs("afterwards");
        }
        try (World w = new World()) {   // the staged zip can't be repaired now (a full disk; here a folder in the way)
            w.stagedByOld(w.updated());
            write(w.res.resolve(C + "_cardsync/dark_deal.txt"), w.forge.get(DEAL));
            write(w.res.resolve(C + "_cardsync/zz_new_card.txt"), w.forge.get(NEW));
            Path block = w.run.resolve("cardsync-pending/cardsfolder.zip.tmp");
            write(block.resolve("x"), "x");
            check(!w.start(), "not applied: " + w.log);
            check(lf(w.ours.get(DEAL)).equals(w.text(DEAL)), "Forge's loose Dark Deal wins: " + w.log);
            check(w.forge.get(NEW).equals(w.text(NEW)), "a new card in there stays");
            Files.delete(block.resolve("x"));
            Files.delete(block);
            check(w.start(), "applied: " + w.log);
            w.allOurs("afterwards");
        }
    }

    /** Our loose copy (written while the zip was in use) goes once the zip is right, or it would hide what a player changes in the zip later. */
    static void oursLooseGoAway() throws Exception {
        try (World w = new World()) {
            Path loose = w.res.resolve(C + "_cardsync");
            write(loose.resolve("dark_deal.txt"), lf(w.ours.get(DEAL)));
            w.start();
            check(!Files.exists(loose), "our loose copy is still there: " + w.log);
            w.allOurs("after the start");
            write(loose.resolve("dark_deal.txt"), lf(w.ours.get(DEAL)));
            write(loose.resolve("zz_new_card.txt"), w.forge.get(NEW));
            w.start();
            check(!Files.exists(loose.resolve("dark_deal.txt")) && w.forge.get(NEW).equals(w.text(NEW)), "only ours goes, a new card stays");
            String mine = lf(w.ours.get(DEAL)).replace("ManaCost:2 B", "ManaCost:B");
            w.live.put(DEAL, new Item(mine, LATER));
            w.pack();
            w.start();
            check(mine.equals(w.text(DEAL)), "a player's own change in the zip counts");
        }
    }

    /** Forge gives one of our cards another file name: not "1 new card", which could never be installed. */
    static void oursRenamedNotCounted() throws Exception {
        try (World w = new World()) {
            w.sync().update(new CardSync.Progress());
            check(w.start(), "all others are in: " + w.log);
            w.forge.put(C + "s/scroll_rack_renamed.txt", w.forge.remove(RACK));   // the text is one we know: seen without a download
            JsonObject n = notice(w);
            check(n.get("newCards").getAsInt() == 0 && n.get("changedCards").getAsInt() == 0, "Scroll Rack counts as new: " + n);
            w.forge.put(C + "d/dark_deal_renamed.txt", w.forge.remove(DEAL));     // changed as well: known once an install has read it
            JsonObject r = w.sync().update(new CardSync.Progress());
            check(!r.get("pendingRestart").getAsBoolean() && r.get("failedCount").getAsInt() == 1, "nothing to install: " + r);
            n = notice(w);
            check(n.get("newCards").getAsInt() == 0, "Dark Deal counts as new every day: " + n);
            check(CardSync.obj(w.sync().manifest(), "files").has(OLD) && w.start(), "the record keeps what was installed before");
            w.allOurs("afterwards");
        }
    }

    /** A card whose download failed is offered again; one the engine refused is not. */
    static void failedDownloadAgain() throws Exception {
        try (World w = new World()) {
            String refused = C + "z/zz_refused_card.txt";
            w.forge.put(refused, card("Zz Refused Card", "1/1").replace("Oracle:", "A:AB$ Draw | Cost$ T | ZzNewerWord$ True\nOracle:"));
            w.fails = NEW;
            JsonObject r = w.sync().update(new CardSync.Progress());
            check(r.get("failedCount").getAsInt() == 2 && r.get("needsNewerEngine").getAsInt() == 1, "one download failed, one card refused: " + r);
            check(w.start() && w.forge.get(OLD).equals(w.text(OLD)), "the others are in: " + w.log);
            JsonObject n = notice(w);
            check(n.get("newCards").getAsInt() == 1 && n.get("sampleNew").toString().toLowerCase().contains("new card"), "the card whose download failed is offered again, only that one: " + n);
            // only that one is left and it fails again: an error, not "nothing could be installed"
            String error = null;
            try { w.sync().update(new CardSync.Progress()); } catch (IOException e) { error = e.getMessage(); }
            check(error != null && error.contains("download"), "a failed install says so: " + error);
            w.fails = null;
            check(w.sync().update(new CardSync.Progress()).get("pendingRestart").getAsBoolean() && w.start() && w.forge.get(NEW).equals(w.text(NEW)), "and goes in later: " + w.log);
        }
    }

    /** The page tells the player why nothing was installed: from the job's error. "Nothing could be installed" came without one. */
    static void failedSaysWhy() throws Exception {
        try (World w = new World()) {
            for (var e : w.live.entrySet()) w.forge.put(e.getKey(), e.getValue().text());
            w.forge.keySet().retainAll(w.live.keySet());
            String refused = C + "z/zz_refused_card.txt", broken = C + "z/zz_broken_card.txt";
            w.forge.put(refused, card("Zz Refused Card", "1/1").replace("Oracle:", "A:AB$ Draw | Cost$ T | ZzNewerWord$ True\nOracle:"));
            JsonObject job = job(w);
            check(job.has("error") && job.get("error").getAsString().equals("None of these cards could be installed: they need a newer version of Proliferate."), "every card refused: " + job);
            check(job.getAsJsonObject("result").getAsJsonArray("failed").size() == 1, "the list is still there: " + job);
            w.forge.put(broken, "ManaCost:1 G\nTypes:Creature Elf\nPT:1/1\nOracle:\n");
            job = job(w);
            check(job.has("error") && job.get("error").getAsString().startsWith("None of these cards could be installed. The first: ") && job.get("error").getAsString().contains("no Name: line"), "one of them is broken: " + job);
            w.forge.put(NEW, card("Zz New Card", "3/3"));
            job = job(w);
            check(!job.has("error") && job.getAsJsonObject("result").get("pendingRestart").getAsBoolean(), "one card goes in: no error: " + job);
        }
        String german = "Es steht nicht genug Speicherplatz auf dem Datentr\u00e4ger zur Verf\u00fcgung";
        check(CardSync.reason(new IOException(german), 10, 100).equals("The disk is full (" + german + ")"), "a full disk, whatever language Windows speaks");
        var denied = new java.nio.file.AccessDeniedException("C:\\x\\cards.zip");   // Java says only the file; the page makes a sentence of it (cardfail.js)
        check(CardSync.reason(denied, 100_000_000, 100_000_000).equals("C:\\x\\cards.zip"), "room enough: Java's own words");
        check(CardSync.reason(denied, 10_000_000, 100_000_000).equals("C:\\x\\cards.zip"), "little room: a file in use is still no full disk");
        check(CardSync.reason(denied, 100, 100).equals("The disk is full (C:\\x\\cards.zip)"), "a disk with nothing free is full, whatever failed on it");
        check(CardSync.reason(new java.net.ConnectException("refused"), 10_000_000, 100_000_000).equals("refused"), "no connection is no full disk");
        check(CardSync.reason(new javax.net.ssl.SSLException("bad record"), 10_000_000, 100_000_000).equals("bad record"), "nor is a broken secure connection");
        String cut = "HTTP/1.1 header parser received no bytes";
        check(CardSync.reason(new IOException(cut), 10_000_000, 100_000_000).equals(cut), "nor is a connection that broke off");
        for (String method : List.of("upstream", "api")) {   // GitHub's list: only read, nothing is written. Java gives most broken connections as a plain IOException, Windows' text in its own language
            IOException reset = new IOException("Connection reset");
            reset.setStackTrace(new StackTraceElement[] { new StackTraceElement("java.lang.String", "x", null, 0), new StackTraceElement(CardSync.class.getName(), method, null, 0) });
            check(CardSync.reason(reset, 10_000_000, 100_000_000).equals("Connection reset"), "nor is one that broke while reading GitHub's list: " + method);
        }
        var used = new java.nio.file.FileSystemException("C:\\x\\cards.zip", null, "Der Prozess kann nicht auf die Datei zugreifen");   // in use and full look the same here
        String both = "The disk may be full (" + used.getMessage() + ")";
        check(CardSync.reason(used, 10_000_000, 100_000_000).equals(both), "little room and a text we can't read: in use or full, said as both");
        check(CardSync.reason(new java.nio.file.NoSuchFileException("C:\\x\\cards.zip"), 10_000_000, 100_000_000).equals("The disk may be full (C:\\x\\cards.zip)"), "a file that is gone is no full disk for sure");
        check(CardSync.reason(used, 100_000_000, 100_000_000).equals(used.getMessage()), "room enough: not full");
        check(CardSync.reason(used, 100, 100_000_000).equals("The disk is full (" + used.getMessage() + ")"), "nothing free: full");
        check(CardSync.reason(new IOException("Every download failed (first: x)"), 10, 100_000_000).startsWith("The disk is full ("), "a disk with nothing free is full, while downloading too");
        check(CardSync.reason(new IllegalStateException(" "), 10, 100).contains("IllegalStateException"), "never blank");
    }

    /** An update that fails while it writes its files (a full disk; here: a file in use) left a backup that Undo took first: it put back what was there anyway. */
    static void failedKeepsUndo() throws Exception {
        if (!System.getProperty("os.name").startsWith("Windows")) { System.out.println("  a file in use can't stop an update here: Windows only"); return; }
        try (World w = new World()) {
            String before = w.text(OLD);
            w.sync().update(new CardSync.Progress());
            check(w.start() && !before.equals(w.text(OLD)), "reached: the first update is in: " + w.log);
            Path real = w.sync().latestBackup(), held = w.run.resolve("cardsync-pending/held.txt");
            Thread.sleep(1100);   // backups are named by the second
            w.forge.put(OLD, card("Zz Old Card", "5/5"));
            write(held, "x");
            String error = null;
            try (var in = new java.io.FileInputStream(held.toFile())) {
                w.sync().update(new CardSync.Progress());
            } catch (IOException e) { error = e.toString(); }
            check(error != null, "reached: the second update failed");
            check(real.equals(w.sync().latestBackup()), "Undo still means the first update: " + w.sync().latestBackup());
            JsonObject r = w.sync().rollback();
            check(r.get("ok").getAsBoolean() && !r.has("cancelled"), "one Undo, and it is the real one: " + r);
            if (!r.get("applied").getAsBoolean()) w.start();
            check(before.equals(w.text(OLD)), "the cards from before the first update: " + w.log);
            w.allOurs("after the undo");
        }
    }

    /** Each failed update left a copy of the whole card file: on a nearly full disk one more at every start, and they pushed out the real backups. */
    static void failedLeavesNothing() throws Exception {
        if (!System.getProperty("os.name").startsWith("Windows")) { System.out.println("  a file in use can't stop an update here: Windows only"); return; }
        try (World w = new World()) {
            Path backups = w.run.resolve("backups"), held = w.run.resolve("cardsync-pending/held.txt");
            List<String> real = new ArrayList<>();
            for (int i = 1; i < CardSync.KEEP_BACKUPS; i++) real.add("cards-2026120" + i + "-101010");
            for (String b : real) write(backups.resolve(b).resolve("backup.json"), "{}");
            write(backups.resolve("notes/x.txt"), "not ours");
            w.sync().update(new CardSync.Progress());
            check(w.start(), "reached: an update is in: " + w.log);
            real.add(w.sync().latestBackup().getFileName().toString());
            write(held, "x");
            for (int i = 1; i <= 3; i++) {
                Thread.sleep(1100);   // backups are named by the second
                w.forge.put(OLD, card("Zz Old Card", i + "/7"));
                boolean failed = false;
                try (var in = new java.io.FileInputStream(held.toFile())) {
                    w.sync().update(new CardSync.Progress());
                } catch (IOException e) { failed = true; }
                check(failed, "reached: update " + i + " failed");
                List<String> empty = new ArrayList<>();
                try (var s = Files.list(backups)) {
                    for (Path p : s.toList()) if (p.getFileName().toString().startsWith("cards-") && !Files.exists(p.resolve("backup.json"))) empty.add(p.getFileName().toString());
                }
                check(empty.isEmpty(), "after " + i + " failed updates none of their copies is there: " + empty);
            }
            for (String b : real) check(Files.exists(backups.resolve(b).resolve("backup.json")), "the real backup " + b + " is still there");
            Thread.sleep(1100);
            w.sync().update(new CardSync.Progress());
            real.remove(0);   // five are kept, and this one is new
            try (var s = Files.list(backups)) {
                List<String> now = s.map(p -> p.getFileName().toString()).filter(n -> n.startsWith("cards-")).sorted().toList();
                check(now.size() == CardSync.KEEP_BACKUPS && now.containsAll(real), "after a good one: the five newest real backups: " + now + ", expected " + real);
            }
            check(Files.exists(backups.resolve("notes/x.txt")), "other folders stay");
        }
    }

    /** One "Update cards" as the page starts it, to its end. */
    private static JsonObject job(World w) throws Exception {
        CardSync cs = w.sync();
        JsonObject started = CardSync.start(cs, "update");
        check(started.has("started"), "it begins: " + started);
        var field = CardSync.class.getDeclaredField("job");
        field.setAccessible(true);
        CardSync.Job j = (CardSync.Job) field.get(null);
        for (int i = 0; i < 3600 && j.running; i++) Thread.sleep(50);
        check(!j.running, "it ends within three minutes");
        return j.json();
    }

    /** The first notice of a fresh package leaves out the cards this engine can't use (tools/release/cards-newer-engine.txt), and none is "changed by hand". */
    static void newerEngineNotCounted() throws Exception {
        try (World w = new World()) {
            for (var e : w.live.entrySet()) write(w.root.resolve("engine/forge/forge-gui/res").resolve(e.getKey()), e.getValue().text());
            Path real = LiveTests.bridge.toAbsolutePath().normalize().resolveSibling("engine"), list = w.root.resolve("tools/release/cards-newer-engine.txt");
            String commit = Files.readString(real.resolve("FORGE_COMMIT")).strip(), line = OLD + "|Zz Old Card|uses \"Station$\", which this engine does not know\n";
            for (String of : List.of(commit, "0".repeat(40))) {   // a list made with another engine says nothing about this one
                write(list, "# engine " + of + "\n" + line);
                Files.deleteIfExists(w.run.resolve("PACKED_FROM.txt"));
                check(w.launcher("pack-cards") == 0 && w.launcher("packed-check") == 0, "packed: " + Files.readString(w.root.resolve("launcher.log")));
                Files.delete(w.run.resolve("PACKED_FROM.txt"));   // as in a package
                CardSync.Plan plan = w.sync().check(false, new CardSync.Progress());
                check(plan.changed.get(CardSync.Kind.CARD).equals(List.of(OLD)) && plan.keptManual.isEmpty(), "never 'changed by hand': " + plan.keptManual);
                JsonObject n = notice(w), st = w.sync().status();
                check(n.get("newCards").getAsInt() == 1 && n.get("changedCards").getAsInt() == (of.equals(commit) ? 0 : 1), "the notice, list of engine " + of + ": " + n);
                check(st.get("installedCommit").isJsonNull() && !CardSync.obj(st, "lastUpdate").has("installed"), "no update counts as installed: " + st);
                if (of.equals(commit)) {
                    JsonObject f = st.getAsJsonObject("lastUpdate").getAsJsonArray("failed").get(0).getAsJsonObject();
                    check(f.get("newerEngine").getAsBoolean() && f.get("name").getAsString().equals("Zz Old Card") && f.get("error").getAsString().startsWith("uses \"Station$\""), "needs a newer engine: " + f);
                }
            }
        }
    }

    /** The launcher makes the list; packed-check stops a build without it, with a wrong one, or with an old card. */
    static void listInThePackage() throws Exception {
        try (World w = new World()) {
            Path list = w.res.resolve(LIST);
            check(Files.exists(list), "card-list wrote " + LIST + ": " + Files.readString(w.root.resolve("launcher.log")));
            check(w.launcher("packed-check") == 0, "all there: " + Files.readString(w.root.resolve("launcher.log")));
            String text = Files.readString(list);
            JsonObject files = com.google.gson.JsonParser.parseString(text).getAsJsonObject().getAsJsonObject("files");
            check(files.keySet().equals(w.ours.keySet()), "every card, token and edition file of ours: " + files.keySet());
            check(files.keySet().stream().noneMatch(k -> k.contains("\\")), "the same paths on every system");
            check(files.getAsJsonObject(DEAL).get("text").getAsString().equals(lf(w.ours.get(DEAL))) && files.getAsJsonObject(DEAL).get("sha").getAsString().equals(sha(lf(w.ours.get(DEAL)))), "Dark Deal, word for word");
            Files.writeString(list, text.replace("Dark Deal", "Dark Deel"));
            check(w.launcher("packed-check") == 1, "a wrong list stops the build");
            Files.delete(list);
            check(w.launcher("packed-check") == 1, "no list stops the build");
            w.live.put(DEAL, new Item(w.forge.get(DEAL), PACKED));
            w.pack();
            check(w.launcher("card-list") == 1 && !Files.exists(list) && w.launcher("packed-check") == 1, "an old card: no list, no build");
        }
    }
}
