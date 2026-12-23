// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import forge.LobbyPlayer;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.game.Game;
import forge.game.player.Player;

/**
 * Round 10 value pack: AI personalities (Forge's own AI profiles, res/ai/*.ai) and the "AI never mulligans" switch.
 * The profile only changes how Forge's AI weighs its choices (attacking, trading, countering, holding tricks); the
 * Standard/Strong difficulty switch (Forge's look-ahead AI) is separate. 0.3.3 (AI-2: "Hard" and "Hardest" promised longer
 * thinking): LiveGame gives every Strong seat the same look-ahead and every Standard seat none, so these two only start to
 * defend at a higher life total and, with Strong, weigh risk and held mana a little more.
 */
final class AiStyles {
    private AiStyles() {}

    /** Profile name -> a short plain description (shown in Play setup). Only profiles found in res/ai are offered. */
    static final Map<String, String> KNOWN = new LinkedHashMap<>();
    static {
        KNOWN.put("Default", "Balanced: Forge's usual AI.");
        KNOWN.put("Cautious", "Careful: trades and counters less, holds back tricks, rarely attacks into open mana.");
        KNOWN.put("Reckless", "Aggressive: attacks into trades, counters cheap spells, takes risks.");
        KNOWN.put("Hard", "Like Default, but starts defending itself a little earlier when its life is low, and saves its counterspells for bigger spells. A style, not a stronger AI: for that, pick Strong.");
        KNOWN.put("Hardest", "Like Hard, a little more careful still, and pickier with counterspells. A style, not a stronger AI: for that, pick Strong.");
        KNOWN.put("Experimental", "Forge's test profile: unusual choices, sometimes brilliant, sometimes odd.");
    }

    /**
     * Game-start options for LiveGame.play: an AI personality per seat name (missing = Forge's default choice),
     * the starting life for every player (0 = the format's own: 40 Commander, 20 Constructed) and whether the AI
     * may mulligan. NONE = everything as before. spreadAttacks (0.3.4) = "AI attacks: Spread around": the AIs choose whom to
     * attack by what the attack does (SmartAi.TARGET); it matters from three players on.
     */
    record Setup(Map<String, String> styles, int startingLife, boolean aiMulligans, boolean houseRules, boolean spreadAttacks) {
        static final Setup NONE = new Setup(Map.of(), 0, true);

        /** Without house rules (2026-12-17: houseRules = "Allow banned cards" for this game, see HouseRules). */
        Setup(Map<String, String> styles, int startingLife, boolean aiMulligans) { this(styles, startingLife, aiMulligans, false, false); }

        /** The same setup with the house rule on or off. */
        Setup withHouseRules(boolean on) { return new Setup(styles, startingLife, aiMulligans, on, spreadAttacks); }

        Setup {
            Map<String, String> clean = new LinkedHashMap<>();
            if (styles != null) styles.forEach((seat, p) -> { String c = clean(p); if (!c.isEmpty()) clean.put(seat, c); });
            styles = Map.copyOf(clean);
            startingLife = Math.max(0, Math.min(999, startingLife));
        }

        String style(String seat) { return styles.getOrDefault(seat, ""); }

        boolean isDefault() { return styles.isEmpty() && startingLife <= 0 && aiMulligans; }
    }

    /** The profiles this Forge has (res/ai/<name>.ai, relative to Forge's working folder), in KNOWN order. */
    static List<String> available() {
        List<String> out = new ArrayList<>();
        for (String name : KNOWN.keySet()) if (new File(Platform.forgeRes("ai/" + name + ".ai")).isFile()) out.add(name);   // R21 android: Platform.forgeRes
        File[] extra = new File(Platform.forgeRes("ai")).listFiles((d, n) -> n.endsWith(".ai"));
        if (extra != null) {
            for (File f : extra) {
                String n = f.getName().substring(0, f.getName().length() - 3);
                if (!out.contains(n)) out.add(n);
            }
        }
        if (out.isEmpty()) out.add("Default");
        return out;
    }

    /** A known profile name (case-insensitive), or "" (= Forge's default choice) for anything else. */
    static String clean(String profile) {
        if (profile == null || profile.isBlank()) return "";
        for (String p : available()) if (p.equalsIgnoreCase(profile.trim())) return p;
        return "";
    }

    /** GET /api/ai/styles: {"ok":true,"styles":[{"id","name","about"}],"mulliganOption":true}. */
    static JsonObject json() {
        JsonObject o = new JsonObject();
        o.addProperty("ok", true);
        JsonArray a = new JsonArray();
        for (String p : available()) {
            JsonObject s = new JsonObject();
            s.addProperty("id", p);
            s.addProperty("name", p);
            s.addProperty("about", KNOWN.getOrDefault(p, "A Forge AI profile."));
            a.add(s);
        }
        o.add("styles", a);
        o.addProperty("mulliganOption", true);
        return o;
    }

    /**
     * The lobby player for an AI seat: Forge's own (GamePlayerUtil.createAiPlayer, so avatars etc. stay as before)
     * with the profile, or one whose AI always keeps its opening hand when keepHand is set.
     */
    static LobbyPlayer lobbyPlayer(String name, int index, String profile, boolean keepHand) {
        String p = clean(profile);
        if (!keepHand) return forge.player.GamePlayerUtil.createAiPlayer(name, index, p);
        KeepHandAi ai = new KeepHandAi(name);
        ai.setAiProfile(p.isEmpty() ? "Default" : p);
        ai.setAvatarIndex(index);
        return ai;
    }

    /** An AI that never mulligans (Play setup: "AI mulligans" off). Everything else is Forge's AI. */
    static final class KeepHandAi extends LobbyPlayerAi {
        KeepHandAi(String name) { super(name, null); }

        @Override
        public Player createIngamePlayer(Game game, int id) {
            Player ai = new Player(getName(), game, id);
            PlayerControllerAi c = new PlayerControllerAi(game, ai, this) {
                @Override
                public boolean mulliganKeepHand(Player firstPlayer, int cardsToReturn) { return true; }
            };
            c.getAi().setUseSimulation(null);
            ai.setFirstController(c);
            return ai;
        }
    }
}
