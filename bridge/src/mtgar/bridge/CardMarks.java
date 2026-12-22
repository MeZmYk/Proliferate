// mtg-ar bridge. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import forge.game.Game;
import forge.game.GameEntity;
import forge.game.card.Card;
import forge.game.card.CardCollectionView;
import forge.game.card.CardView;
import forge.game.keyword.Keyword;
import forge.game.keyword.KeywordInterface;
import forge.game.player.Player;
import forge.game.player.PlayerView;
import forge.game.replacement.ReplacementEffect;
import forge.game.zone.ZoneType;

/**
 * 0.3.3 checklist rows: public facts about permanents and commanders that ViewJson did not send. Everything here is what
 * every player at a real table can see; a card a viewer may not know still goes through ViewJson.card's own checks.
 */
final class CardMarks {
    private CardMarks() {}

    /**
     * 0.3.3 (D9, D10, D11 / D41, D12, D14, D29): what a permanent has become, which was in no field: "classLevel" (a Class
     * on the battlefield, 1 to 3), and, only when so, "solved", "saddled", "exerted" (it won't untap in its controller's next
     * untap step), "suspected", "renowned", "monstrous". A Siege's protector is "chosen":{"player"}.
     */
    static void addTo(JsonObject j, Card c) {
        if (!c.isInPlay()) return;
        try {
            if (c.isSaddled()) j.addProperty("saddled", true);
            if (c.isExertedBy(c.getController())) j.addProperty("exerted", true);
            if (c.isSuspected()) j.addProperty("suspected", true);
            if (c.isRenowned()) j.addProperty("renowned", true);
            if (c.isMonstrous()) j.addProperty("monstrous", true);
            addProtection(j, c);
            if (c.isFaceDown()) return;   // the rest would say what the card is
            if (c.isClassCard()) j.addProperty("classLevel", c.getClassLevel());
            if (c.isSolved()) j.addProperty("solved", true);
            if (c.isBattle() && c.getProtectingPlayer() != null) {
                JsonObject ch = j.has("chosen") ? j.getAsJsonObject("chosen") : new JsonObject();
                ch.addProperty("player", c.getProtectingPlayer().getName());
                j.add("chosen", ch);
            }
        } catch (RuntimeException e) {
            // only extra information: never let it break the state
        }
    }

    /**
     * 0.3.3 (D13, D88: Teferi's Protection, Slip Out the Back: the permanents vanished from the table): "phasedOut", the
     * player's permanents that are phased out, as cards like the battlefield's. Left out when there are none. They are never
     * in "battlefield": the game treats them as if they didn't exist.
     */
    static void addPhasedOut(JsonObject pj, Player p, PlayerView viewer) {
        JsonArray out = new JsonArray();
        for (Card c : p.getCardsIn(ZoneType.Battlefield, false)) if (c.isPhasedOut()) out.add(ViewJson.card(c, viewer));
        if (!out.isEmpty()) pj.add("phasedOut", out);
    }

    /** 0.3.3 (G-4): "lockedDoors" of a Room in play, [{"name","manaCost" (the cost to unlock it),"text"}]; absent when both are open. */
    static void addLockedDoors(JsonObject j, Card room) {
        JsonArray doors = new JsonArray();
        for (forge.card.CardStateName s : new forge.card.CardStateName[] { forge.card.CardStateName.LeftSplit, forge.card.CardStateName.RightSplit }) {
            if (!room.getLockedRooms().contains(s) || !room.hasState(s)) continue;
            forge.game.card.CardState door = room.getState(s);
            JsonObject d = new JsonObject();
            d.addProperty("name", door.getName());
            if (door.getManaCost() != null && !door.getManaCost().isNoCost()) d.addProperty("manaCost", door.getManaCost().getSimpleString());
            String text = door.getOracleText();
            if (text != null && !text.isBlank()) d.addProperty("text", text.replace("\\n", "\n").trim());
            doors.add(d);
        }
        if (!doors.isEmpty()) j.add("lockedDoors", doors);
    }

    // ------------------------------------------------------------------ commanders

    /** The printed name of a commander, whatever it is now: face down, flipped, melded, a copy of something. */
    static String ownName(Card c) {
        forge.item.IPaperCard paper = c.getPaperCard();
        return paper != null && paper.getName() != null && !paper.getName().isBlank() ? paper.getName() : c.getName();
    }

    /**
     * 0.3.3 (D27: Mending Hands, Teferi's Protection): what protects a player or permanent right now: "preventNext" (the next N
     * damage is prevented) and, for a player, "lifeCant" (["lose","gain"]: "your life total can't change", Erebos...) and
     * "keywords" (["Protection from everything"], Hexproof, Shroud).
     */
    static void addProtection(JsonObject j, GameEntity e) {
        try {
            int n = preventNext(e);
            if (n > 0) j.addProperty("preventNext", n);
            if (!(e instanceof Player p) || p.hasLost()) return;
            JsonArray cant = new JsonArray();
            if (!p.canLoseLife()) cant.add("lose");
            if (!p.canGainLife()) cant.add("gain");
            if (!cant.isEmpty()) j.add("lifeCant", cant);
            JsonArray kws = new JsonArray();
            for (KeywordInterface k : p.getKeywords()) {
                String t = k.getTitle();
                if (k.getKeyword() == Keyword.UNDEFINED || t == null || t.isBlank()) continue;   // Forge's own notes ("LimitSearchLibrary")
                com.google.gson.JsonPrimitive v = new com.google.gson.JsonPrimitive(keyword(t, null));
                if (!kws.contains(v)) kws.add(v);
            }
            if (!kws.isEmpty()) j.add("keywords", kws);
        } catch (RuntimeException ex) {
            // only extra information
        }
    }

    /**
     * 0.3.3 (F-11: Mystic Barrier never showed which way): "chosen":{"direction":"left","nextPlayer":"Anna"}: the last chosen
     * direction and the viewer's nearest opponent that way (left = the next in turn order), as Forge's attack rule finds them.
     */
    static void addDirection(JsonObject j, Card c, PlayerView viewer) {
        try {
            forge.game.Direction way = c.getChosenDirection();
            if (way == null || !c.isInPlay() || c.isFaceDown()) return;
            JsonObject ch = j.has("chosen") ? j.getAsJsonObject("chosen") : new JsonObject();
            ch.addProperty("direction", way == forge.game.Direction.Left ? "left" : "right");
            Game game = c.getGame();
            Player from = viewer == null ? null : game.getPlayer(viewer);
            if (from == null || !from.isInGame()) from = c.getController();
            Player next = from;
            for (int i = 0; i < game.getPlayers().size() && !next.isOpponentOf(from); i++) next = game.getNextPlayerAfter(next, way);
            if (next != null && next.isOpponentOf(from)) ch.addProperty("nextPlayer", next.getName());
            j.add("chosen", ch);
        } catch (RuntimeException e) {
            // only extra information
        }
    }

    /** The special action of rolling the planar die (CR 901.9), which Forge doesn't call an activated ability; not a card that rolls it. */
    static boolean isDieRoll(forge.game.spellability.SpellAbility sa) {
        return sa.getApi() == forge.game.ability.ApiType.RollPlanarDice && sa.hasParam("SpecialAction");
    }

    /**
     * 0.3.3 (E-10: "Cast Krenko, Mob Boss (face down)" for a card Gonti exiled face down, which is cast face up): the card's label for
     * an option to play it. A face-down way to cast (morph, disguise) says so itself (faceOf).
     */
    static String playLabel(forge.game.spellability.SpellAbility sa, Card card, forge.game.player.PlayerView me) {
        String label = ViewJson.label(card, me);
        return card.isFaceDown() && !card.isInPlay() && (sa.isSpell() || sa.isLandAbility()) ? label.replace(" (face down) (", " (") : label;
    }

    /** 0.3.3 (F-30: "Activate Planar Dice (You, #598): {X}: Roll the planar dice ..."): the planar die's option, or null. */
    static String dieLabel(forge.game.spellability.SpellAbility sa) {
        if (!isDieRoll(sa)) return null;
        int x = sa.getHostCard().getGame().getPhaseHandler().getPlanarDiceSpecialActionThisTurn();
        return "Roll the planar die (" + (x == 0 ? "free" : "{" + x + "}") + ")";
    }

    /** Damage left in the "prevent the next N damage" shields on e: effects in the command zone that remember what they protect. */
    private static int preventNext(GameEntity e) {
        int n = 0;
        for (Player p : e.getGame().getPlayers()) for (Card eff : p.getCardsIn(ZoneType.Command)) {
            if (!eff.isImmutable() || !eff.isRemembered(e)) continue;
            for (ReplacementEffect re : eff.getReplacementEffects()) {
                if (!"NextN".equals(re.getParam("PreventionEffect"))) continue;
                String left = eff.getSVar("ShieldAmount");
                if (left.matches("Number\\$\\d+")) n += Integer.parseInt(left.substring(7));
            }
        }
        return n;
    }

    /** 0.3.3 (D37: "Protection from from red", "...with CARDNAME"): a keyword as Forge titles it, in words. */
    static String keyword(String title, Card c) {
        String t = title.replace("from from ", "from ");
        return c == null || c.isFaceDown() ? t : t.replace("CARDNAME", c.getName());
    }

    /**
     * 0.3.3 (B90: Goblin Spy, Oracle of Mul Daya on the other side): "topCard", the top card of another player's library while
     * Forge lets this viewer see it (CardView.canBeShownTo, the check every card goes through). Otherwise nothing is sent.
     */
    static void addTopCard(JsonObject pj, Player p, PlayerView viewer) {
        if (viewer == null) return;
        CardCollectionView lib = p.getCardsIn(ZoneType.Library);
        if (!lib.isEmpty() && CardView.get(lib.get(0)).canBeShownTo(viewer)) pj.add("topCard", ViewJson.card(lib.get(0), viewer));
    }

    /** 0.3.3 (CO-3a): the commander as it is now; one that is part of a mutated pile is that permanent (the card itself stays "on the stack"). */
    static Card commanderNow(Game game, Card listed) {
        for (Player p : game.getPlayers()) for (Card c : p.getCardsIn(ZoneType.Battlefield, false)) {
            if (!c.hasMergedCard()) continue;
            for (Card m : c.getMergedCards()) if (m.getId() == listed.getId()) return c;
        }
        return game.getCardState(listed);
    }

    /**
     * The words under a commander that is not in the command zone: "Battlefield", "Battlefield (Anna's)" when someone else
     * controls it (0.3.3, CO-16; "(yours)" for that player), "Phased out" (CO-17), and what it is now: "Battlefield, face down"
     * (CO-8a), "Battlefield, as Grizzly Bears" (a copy, a flipped or melded card: CO-14, CO-15).
     */
    static String commanderPlace(Card listed, Card now, ZoneType zone, Player viewer) {
        String where = now.isPhasedOut() ? "Phased out" : ViewJson.zoneLabel(zone);
        if (zone != ZoneType.Battlefield && zone != ZoneType.Stack) return where;
        Player by = now.getController();
        if (by != null && by != listed.getOwner()) where += by == viewer ? " (yours)" : " (" + by.getName() + "'s)";
        if (now.isFaceDown()) return where + ", face down";
        String name = now.getName();
        return name == null || name.isBlank() || name.equals(ownName(listed)) ? where : where + ", as " + name;
    }

    /**
     * 0.3.3 (CO-3b): Forge asks "NAME: If a commander is in a graveyard or in exile..." with the wrong card as its source when the
     * commander was part of a mutated pile. The commander of this player the question names, or null.
     */
    static Card commanderAsked(Player owner, String message) {
        for (Card k : owner.getCommanders()) {
            Card now = owner.getGame().getCardState(k);
            if (!now.isInZone(ZoneType.Graveyard) && !now.isInZone(ZoneType.Exile)) continue;
            if (message.startsWith(now.getDisplayName() + ": ") || message.startsWith(now.getName() + ": ")) return now;
        }
        return null;
    }
}
