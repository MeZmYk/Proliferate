// mtg-ar bridge. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

/**
 * 0.3.3 (install hunt 2, final pass): things the player must hear once and that only went to the log: Documents can't be
 * written (games not recorded, settings not saved), the records file was damaged, decks left in OneDrive. GET
 * /api/update/status carries them as "notices": [{"id","kind":"bad"|"warn"|"info","title","text"}]; the page shows each id
 * until the player closes it. A setting or a game that is saved after all takes its notice away (clear).
 */
final class Notices {
    private Notices() {}

    static final String SAVE = "save-blocked", SETTINGS = "settings-not-saved", GAME = "game-not-saved";
    private static final Map<String, JsonObject> ALL = new LinkedHashMap<>();

    static void put(String id, String kind, String title, String text) {
        JsonObject o = new JsonObject();
        o.addProperty("id", id);
        o.addProperty("kind", kind);
        o.addProperty("title", title);
        o.addProperty("text", text);
        synchronized (ALL) { ALL.put(id, o); }
    }

    static void clear(String id) {
        synchronized (ALL) { ALL.remove(id); }
    }

    static JsonArray json() {
        JsonArray a = new JsonArray();
        synchronized (ALL) { ALL.values().forEach(a::add); }
        return a;
    }

    // ------------------------------------------------------------------ files that can't be written

    /** True for a write that Windows or macOS refused, or that found the disk full (not "exists already" and the like). */
    static boolean blocked(Throwable e, Path folder) {
        if (e instanceof java.nio.file.AccessDeniedException || e instanceof java.nio.file.ReadOnlyFileSystemException) return true;
        if (e instanceof java.nio.file.NoSuchFileException n) {   // Controlled folder access: "no such file" for a new file in a folder that is there
            try {
                return n.getFile() != null && Path.of(n.getFile()).getFileName().toString().matches(".*\\.(tmp|saving)") && Files.isDirectory(folder);
            } catch (RuntimeException bad) {
                return false;
            }
        }
        return e instanceof IOException && !(e instanceof java.nio.file.FileAlreadyExistsException) && ProliferateMain.diskFull(folder);
    }

    /** An exception's text for the page; a refused write (only a file's path, before) says what to do instead. */
    static String words(Throwable e, File folder) {
        Path p = folder.toPath().toAbsolutePath();
        if (blocked(e, p)) return "Not saved: Proliferate " + ProliferateMain.cannotWriteText(p, (IOException) e);
        return e.getMessage() == null ? e.toString() : e.getMessage();
    }

    /** Something the app saves by itself (settings, a finished game) could not be written. what: "Your settings were" ... */
    static void notSaved(String id, String what, Path file, Throwable e) {
        Path folder = file.toAbsolutePath().getParent();
        put(id, "bad", what + " not saved", "Proliferate " + (blocked(e, folder) ? ProliferateMain.cannotWriteText(folder, (IOException) e)
                : "could not write " + file + ": " + (e.getMessage() == null ? e.toString() : e.getMessage())));
    }

    /**
     * At the start of the server (it is the program that writes): a tiny file in each folder. Existing folders that were
     * blocked later (Controlled folder access, a restored backup) passed every check, and games and settings were lost in silence.
     */
    static void checkFolders(File decks, Path prefs, RecordsStore records) {
        Path docs = prefs.toAbsolutePath().getParent();
        for (Path dir : new Path[] {docs, decks.toPath().toAbsolutePath()}) {
            try {
                if (!Files.isDirectory(dir)) continue;   // made on first use
                Path probe = Files.createTempFile(dir, ".write-test", ".tmp");
                Files.delete(probe);
            } catch (IOException e) {
                put(SAVE, "bad", "Proliferate can't save", "Decks, settings and finished games are not saved: Proliferate " + ProliferateMain.cannotWriteText(dir, e));
                System.out.println("Cannot write to " + dir + ": " + e);
                break;
            }
        }
        Path left = Platform.ANDROID ? null : ProliferateMain.leftInOneDrive(System.getenv());
        if (left != null && System.getenv("PROLIFERATE_DOCS_DIR") == null && !left.toAbsolutePath().normalize().equals(docs.normalize()))
            put("onedrive-decks", "info", "Decks in another folder", "There are also decks in " + left.resolve("decks") + ". Proliferate uses "
                    + docs.resolve("decks") + "; copy the ones you want into it.");
        if (records != null) records.check();
    }

    // ------------------------------------------------------------------ deck files

    /** True for the text of a file that is no text at all (a picture or a program renamed to .txt). */
    static boolean notText(String s) {
        int odd = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == 0) return true;
            if (c < 0x20 && c != '\n' && c != '\r' && c != '\t' && c != '\f' && c != 0x0B && c != 0x1A) odd++;
        }
        return odd > 2 && odd > s.length() / 100;
    }

    static final String NOT_A_DECK = "this file is not a deck list (it is not a text file)";

    /** NOT_A_DECK for such a deck file, else null (also when it can't be read: that has its own message). */
    static String notADeck(File f) {
        try {
            return notText(DeckImport.readText(f.toPath())) ? NOT_A_DECK : null;
        } catch (IOException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ requests

    /** The first of these fields that is missing (or null) in req, or null. */
    static String missing(JsonObject req, String... fields) {
        for (String f : fields) if (!req.has(f) || req.get(f).isJsonNull()) return f;
        return null;
    }
}
