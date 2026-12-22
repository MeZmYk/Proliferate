// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * 0.3.3: the card, token and edition files Proliferate repaired itself (engine/patches/forge-gui/res). bridge/Launcher.java writes
 * the list (res/proliferate-cards.json) where it packs the cards, so every package carries it, with each file's text, its hash and
 * the hashes of earlier versions we shipped (Forge's original, or an older repair). Card updates never touch these files, and
 * CardSync puts one back when a card update had replaced it. Everything here goes by path and hash, never by time.
 *
 * For a file on the list that is not ours now, replaceable() says where it comes from:
 *   the manifest (cardsync.json) recorded this very content   a card update installed Forge's version     -> ours goes back
 *   its hash is one of the earlier versions                   an older package or a backup of one         -> ours goes back
 *   anything else                                             someone installed or changed it by hand     -> it stays
 */
final class OurCards {
    static final String FILE = "proliferate-cards.json";

    record Entry(String sha, Set<String> before, String text) {
        boolean is(String sha, String shaLf) { return this.sha.equals(sha) || this.sha.equals(shaLf); }
        byte[] bytes() { return text.getBytes(StandardCharsets.UTF_8); }
    }

    final Map<String, Entry> files = new LinkedHashMap<>();
    private final Set<String> keys = new HashSet<>(), bases = new HashSet<>(), names = new HashSet<>(), before = new HashSet<>();
    /** The list can't be read, or it is missing or empty where every install has one. */
    boolean broken;

    /**
     * No list in the project's own folder (developer) = empty: card updates work as they always did. Anywhere else a missing or empty
     * list is as good as damaged: the package had one, so it got lost (unzipping, a virus scanner, a Store or Mac copy of Forge made by
     * an earlier build), and without it one update would replace every repaired card.
     */
    static OurCards load(Path res, boolean developer) {
        OurCards o = new OurCards();
        Path f = res.resolve(FILE);
        if (developer && !Files.exists(f)) return o;
        try {
            for (Map.Entry<String, JsonElement> e : JsonParser.parseString(Files.readString(f)).getAsJsonObject().getAsJsonObject("files").entrySet()) {
                JsonObject j = e.getValue().getAsJsonObject();
                Set<String> before = new HashSet<>();
                for (JsonElement b : j.getAsJsonArray("before")) before.add(b.getAsString());
                Entry en = new Entry(j.get("sha").getAsString(), before, j.get("text").getAsString());
                if (!CardSync.blobSha(en.bytes()).equals(en.sha)) throw new IllegalStateException("damaged entry " + e.getKey());
                o.add(e.getKey(), CardSync.nameOf(en.text));   // throws for a file card updates don't handle
                o.files.put(e.getKey(), en);
                if (CardSync.kindOf(e.getKey()) == CardSync.Kind.CARD) o.before.addAll(before);
            }
            if (o.files.isEmpty() && !developer) throw new IllegalStateException("empty");
            return o;
        } catch (Exception e) {
            OurCards bad = new OurCards();
            bad.broken = true;
            return bad;
        }
    }

    private void add(String key, String name) {
        keys.add(key);
        bases.add(place(key));
        if (name != null && CardSync.kindOf(key) == CardSync.Kind.CARD) names.add(name.toLowerCase(Locale.ROOT));
    }

    /** Kind and file name without the folder: Forge knows a script by its file name, so upcoming/x.txt and x/x.txt are one card. */
    static String place(String key) { return CardSync.kindOf(key).key + CardSync.base(key); }

    boolean owns(String key) { return keys.contains(key) || bases.contains(place(key)); }

    /** An earlier version of one of our cards, word for word: Forge only gave it another file name. */
    boolean wasOurs(String sha) { return before.contains(sha); }

    boolean ownsName(String cardName) { return cardName != null && names.contains(cardName.toLowerCase(Locale.ROOT)); }

    /**
     * What a check leaves alone. A broken list: any file here may be ours unless the manifest says a card update installed it,
     * so all others stay as they are; new cards still come. (Offering them would let one click undo every repair.)
     */
    OurCards forCheck(CardSync.Plan plan, JsonObject records) {
        if (!broken) return this;
        OurCards o = new OurCards();
        for (CardSync.Kind k : CardSync.Kind.values()) {
            for (CardSync.Local l : plan.local(k).values()) if (!records.has(l.key())) o.add(l.key(), l.name());
        }
        return o;
    }

    /** key: the listed file; at: where this copy lies (usually the same). See the class comment. */
    boolean replaceable(String key, String at, String sha, String shaLf, JsonObject records) {
        JsonObject rec = CardSync.obj(records, at);
        for (String s : new String[] {sha, shaLf}) {
            if (s == null) continue;
            if (s.equals(CardSync.str(rec, "sha")) || s.equals(CardSync.str(rec, "upstream")) || files.get(key).before.contains(s)) return true;
        }
        return false;
    }
}
