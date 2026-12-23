// mtg-ar bridge. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import forge.deck.Deck;
import forge.deck.DeckSection;
import forge.deck.io.DeckSerializer;
import forge.item.PaperCard;

/**
 * fb-0045: a new list pasted over a saved deck. compare says what would change and saves nothing; update keeps the old version
 * as "Name (before Dec 22)" and writes the new list under the same file name, so the deck's records and picture stay with it.
 */
final class DeckUpdate {
    private DeckUpdate() {}

    static JsonObject compare(File dir, JsonObject req) throws IOException {
        File f = deckFile(dir, req);
        if (f == null) return AppServer.error("no such deck file: " + str(req, "file"));
        DeckImport.Result old = DeckImport.read(f, true);
        if (old.parsed() == null) return AppServer.error(f.getName() + ": " + DeckImport.notADeck(old));
        String format = str(req, "format");
        if (format.isEmpty()) format = !old.parsed().getCommanders().isEmpty() || old.parsed().getMain().countAll() >= 95 ? "commander" : "constructed";
        boolean commander = !format.equals("constructed");
        if (!commander) old = DeckImport.read(f, false);
        JsonObject out = new JsonObject();
        out.addProperty("ok", true);
        out.addProperty("file", f.getName());
        out.addProperty("format", format);
        out.addProperty("copy", copyFile(f).getName());
        out.addProperty("before", size(old.parsed()));
        out.add("commandersBefore", commanders(old.parsed()));
        if (str(req, "text").isBlank()) return out;
        Deck now = TesterServer.parsePasted(req, commander).parsed();
        out.addProperty("after", size(now));
        out.add("commandersAfter", commanders(now));
        JsonArray added = new JsonArray(), removed = new JsonArray();
        for (boolean side : commander ? new boolean[] {false} : new boolean[] {false, true}) {
            Map<String, Integer> diff = names(now, side);
            names(old.parsed(), side).forEach((n, k) -> diff.merge(n, -k, Integer::sum));
            diff.forEach((n, k) -> {
                if (k == 0) return;
                JsonObject o = new JsonObject();
                o.addProperty("name", n);
                o.addProperty("count", Math.abs(k));
                if (side) o.addProperty("side", true);
                (k > 0 ? added : removed).add(o);
            });
        }
        out.add("added", added);
        out.add("removed", removed);
        return out;
    }

    /** Called by AppServer.updateDeck. A list that can't be played never takes the place of the saved deck. */
    static JsonObject update(File dir, JsonObject req) throws IOException {
        File f = deckFile(dir, req);
        if (f == null) return AppServer.error("no such deck file: " + str(req, "file"));
        String text = str(req, "text"), title = title(f);
        if (text.isBlank()) return AppServer.error("the deck list is empty");
        DeckImport.Result r = DeckImport.parse(title, text, !str(req, "format").equals("constructed"));
        if (!r.ok()) {
            JsonObject out = AppServer.error("the deck was not changed: " + r.problems().get(0));
            JsonArray problems = new JsonArray();
            r.problems().forEach(problems::add);
            out.add("problems", problems);
            return out;
        }
        if (f.getName().toLowerCase(Locale.ROOT).endsWith(".dck")) {   // stays a Forge deck file
            Path tmp = Files.createTempFile("deck", ".dck");
            try {
                DeckSerializer.writeDeck(r.deck(), tmp.toFile());
                text = DeckImport.readText(tmp);
            } finally {
                Files.deleteIfExists(tmp);
            }
        }
        File copy = copyFile(f);
        Files.copy(f.toPath(), copy.toPath());   // no REPLACE_EXISTING: an older copy is never lost
        AppServer.writeAtomic(f.toPath(), text);
        JsonObject out = new JsonObject();
        out.addProperty("ok", true);
        out.addProperty("file", f.getName());
        out.addProperty("copy", copy.getName());
        return out;
    }

    /** "My Deck (before Dec 22).txt"; the next one that day "(before Dec 22, 2)". */
    static File copyFile(File f) {
        String title = title(f), ext = f.getName().substring(title.length()), day = LocalDate.now().format(DateTimeFormatter.ofPattern("MMM d", Locale.US));
        for (int n = 1;; n++) {
            String end = " (before " + day + (n > 1 ? ", " + n : "") + ")";
            String name = title.substring(0, Math.min(title.length(), 80 - end.length())).trim() + end;   // 80: as AppServer.cleanDeckName
            if (List.of(".txt", ".dck", ".dec").stream().noneMatch(e -> new File(f.getParentFile(), name + e).exists())) return new File(f.getParentFile(), name + ext);
        }
    }

    private static File deckFile(File dir, JsonObject req) throws IOException {
        String name = str(req, "file");
        File f = AppServer.plainFileIn(dir, name);
        return f != null && AppServer.isDeckName(name) && f.isFile() ? f.getCanonicalFile() : null;
    }

    private static String title(File f) { return f.getName().substring(0, f.getName().lastIndexOf('.')); }

    private static String str(JsonObject o, String k) { return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : ""; }

    private static int size(Deck d) { return d.getMain().countAll() + d.getCommanders().size(); }

    private static JsonArray commanders(Deck d) {
        JsonArray a = new JsonArray();
        d.getCommanders().forEach(c -> a.add(c.getName()));
        return a;
    }

    private static Map<String, Integer> names(Deck d, boolean side) {
        Map<String, Integer> m = new TreeMap<>();
        for (DeckSection s : side ? List.of(DeckSection.Sideboard) : List.of(DeckSection.Commander, DeckSection.Main))
            if (d.has(s)) for (Map.Entry<PaperCard, Integer> e : d.get(s)) m.merge(e.getKey().getName(), e.getValue(), Integer::sum);
        return m;
    }
}
