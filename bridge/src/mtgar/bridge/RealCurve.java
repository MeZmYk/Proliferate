// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import forge.card.CardRules;
import forge.card.CardSplitType;
import forge.card.CardType;
import forge.card.ICardFace;

/**
 * R10 real curve: "your mana curve on paper isn't your real game plan". For every card of a deck, an ESTIMATED
 * effective cost (what it costs to actually do its thing) and a role, read from Forge's own card script (types, mana
 * cost, keywords, the ApiType of every spell / activated / triggered ability and their sub-abilities), with the
 * rules text only as a fallback. Everything here is static and labelled "estimated"; CurveStats measures real games.
 *
 * Effective cost (each card gets a one-line reason, e.g. "cast 2 + equip 1 = plays like a 3"):
 *   Equipment          cast + the cheapest equip cost (a restricted equip such as "legendary creature" counts too)
 *   Activated value    cast + the cheapest activation, only for a noncreature artifact/enchantment (or a 0-power /
 *                      defender creature) whose only effects are paid, non-mana activated abilities (conservative)
 *   X spells           X = 3 for damage and card draw, X = 2 for everything else (per X in the cost)
 *   Kicker             paid when the kicker costs no more than the card itself (otherwise only noted)
 *   Multikicker        kicked once
 *   Auras              cast cost, marked "needs a target" (a removal aura is reactive instead)
 *   Convoke / improvise / affinity: -1; delve: -2; "costs {N} less" on the card itself: -N (-2 for "for each")
 *   Free alternative costs, evoke, overload, flashback: noted only
 *   Cycling / channel lands and modal double-faced cards with a land face: lands with an option (an MDFC land is
 *                      counted as a land in the effective curve, though its front face is in the printed curve)
 * Roles: proactive, reactive, ramp, draw, tutor, wipe, wincon, land (one primary role, plus tags for the others).
 */
final class RealCurve {
    private RealCurve() {}

    static final String PROACTIVE = "proactive", REACTIVE = "reactive", RAMP = "ramp", DRAW = "draw", TUTOR = "tutor",
            WIPE = "wipe", WINCON = "wincon", LAND = "land";
    /** Roles in display order. */
    static final List<String> ROLES = List.of(PROACTIVE, WINCON, REACTIVE, WIPE, RAMP, DRAW, TUTOR, LAND);
    /** The chart's four stacks: proactive (+ wincon), reactive (+ wipe), ramp, draw (+ tutor). */
    static final List<String> GROUPS = List.of(PROACTIVE, REACTIVE, RAMP, DRAW);

    static String group(String role) {
        return switch (role) {
            case WINCON -> PROACTIVE;
            case WIPE -> REACTIVE;
            case TUTOR -> DRAW;
            default -> role;
        };
    }

    /** One card's estimate. */
    record Info(String name, String role, List<String> tags, int printed, int effective, String reason, List<String> notes,
                boolean land, boolean landOption, boolean needsTarget, boolean free, boolean permanent, boolean creature,
                String alt, int altCost) {
        /**
         * R15 lab-polish: a cost the printed / effective cost does not model. alt = null (none), or "miracle", "suspend",
         * "emerge", "evoke", "ninjutsu" (a cheaper alternative cost, altCost = its mana value), "cascade", "storm",
         * "convoke", "improvise", "affinity", "delve", "costs less" (the card is usually cast for less or does more than
         * its cost says; altCost = -1). The Optimizer never cuts such a card for its cost alone (see Optimizer.costFor).
         */
        Info(String name, String role, List<String> tags, int printed, int effective, String reason, List<String> notes,
             boolean land, boolean landOption, boolean needsTarget, boolean free, boolean permanent, boolean creature) {
            this(name, role, tags, printed, effective, reason, notes, land, landOption, needsTarget, free, permanent, creature, null, -1);
        }

        /**
         * A nonland permanent that develops the board: not a mana source, not removal (see CurveStats). R15 lab-advice: a
         * creature is a board play whatever its main role (a removal or card-draw creature is still a body), except a
         * mana creature.
         */
        boolean proactivePermanent() {
            if (creature) return permanent && !land && !role.equals(RAMP);
            return permanent && !land && !role.equals(RAMP) && !role.equals(REACTIVE) && !role.equals(WIPE);
        }

        /** R15 lab-advice: real interaction (the Removal / interaction ring): a wipe, or a reactive card that removes or counters. */
        boolean interaction() {
            return role.equals(WIPE) || role.equals(REACTIVE) && (tags.contains("removal") || tags.contains("counter"));
        }
    }

    private static final Map<String, Info> CACHE = new ConcurrentHashMap<>();

    /** The estimate for a card (cached by name; Forge's card data does not change while the app runs). */
    static Info of(CardRules r) {
        if (r == null) return null;
        Info cached = CACHE.get(r.getName());
        if (cached != null) return cached;
        Info i;
        try {
            i = classify(r);
        } catch (RuntimeException e) {
            i = new Info(r.getName(), PROACTIVE, List.of(), 0, 0, "no estimate (" + e.getClass().getSimpleName() + ")",
                    List.of(), false, false, false, false, true, false);
        }
        if (CACHE.size() > 20000) CACHE.clear();
        CACHE.put(r.getName(), i);
        return i;
    }

    // ------------------------------------------------------------------ script parsing

    /** "SP$ Destroy | ValidTgts$ Creature | ..." -> {"SP":"Destroy","ValidTgts":"Creature",...}; the api is under "$api". */
    static Map<String, String> params(String line) {
        Map<String, String> m = new LinkedHashMap<>();
        if (line == null) return m;
        boolean first = true;
        for (String part : line.split("\\|")) {
            String p = part.trim();
            int d = p.indexOf('$');
            if (d <= 0) { first = false; continue; }
            String k = p.substring(0, d).trim(), v = p.substring(d + 1).trim();
            if (first && (k.equals("SP") || k.equals("AB") || k.equals("DB") || k.equals("ST"))) {
                m.put("$kind", k);
                m.put("$api", v);
            } else {
                m.put(k, v);
            }
            first = false;
        }
        return m;
    }

    /** A spell / ability and its SubAbility chain (svars), at most 8 deep. */
    private static List<Map<String, String>> chain(Map<String, String> head, Map<String, String> svars) {
        List<Map<String, String>> out = new ArrayList<>();
        chain(head, svars, new LinkedHashSet<>(), out);
        return out;
    }

    /** R10 real curve (R11): one shared "seen" set and a 16-entry cap, so a modal spell (Charm) can never recurse forever. */
    private static void chain(Map<String, String> head, Map<String, String> svars, Set<String> seen, List<Map<String, String>> out) {
        Map<String, String> cur = head;
        int own = 0;
        while (cur != null && own < 8 && out.size() < 16) {
            out.add(cur);
            own++;
            if (("Charm".equals(cur.get("$api")) || "GenericChoice".equals(cur.get("$api"))) && cur.containsKey("Choices")) {   // R10 real curve (R11): modal spells read every mode (Farewell, Deafening Clarion, Jeska's Will)
                for (String ch : cur.get("Choices").split(",")) {
                    String k = ch.trim();
                    if (svars.containsKey(k) && seen.add(k) && out.size() < 16) chain(params(svars.get(k)), svars, seen, out);
                }
            }
            // R15 lab-advice: votes and repeats keep their effect in a side ability (Council's Judgment, Torment of Hailfire);
            // R15 lab-polish: + both branches of a Branch (Kirtar's Wrath's "destroy all creatures" read as nothing)
            for (String key : List.of("VoteSubAbility", "RepeatSubAbility", "TrueSubAbility", "FalseSubAbility")) {
                String k = cur.get(key);
                if (k != null && svars.containsKey(k) && seen.add(k) && out.size() < 16) chain(params(svars.get(k)), svars, seen, out);
            }
            String sub = cur.get("SubAbility");
            if (sub == null || !seen.add(sub) || !svars.containsKey(sub)) break;
            cur = params(svars.get(sub));
        }
    }

    private static final Pattern MANA_TOKEN = Pattern.compile("\\d+|[WUBRGCS]|[WUBRGC2]/[WUBRGP]|[WUBRG]/[WUBRG]/P|X");

    /** Mana value of the mana part of a cost string ("3 U Discard<1/CARDNAME>" -> 4); -1 when it has no mana at all. */
    static int manaOf(String cost) {
        if (cost == null) return -1;
        int total = 0;
        boolean any = false;
        for (String t : cost.trim().split("\\s+")) {
            if (!MANA_TOKEN.matcher(t).matches()) continue;
            any = true;
            if (t.matches("\\d+")) total += Integer.parseInt(t);
            else if (t.equals("X")) total += 0;
            else if (t.startsWith("2/")) total += 2;
            else total += 1;
        }
        return any ? total : -1;
    }

    private static boolean has(Map<String, String> m, String key, String... any) {
        String v = m.get(key);
        if (v == null) return false;
        for (String a : any) if (v.contains(a)) return true;
        return false;
    }

    private static boolean api(Map<String, String> m, String... names) {
        String a = m.get("$api");
        if (a == null) return false;
        for (String n : names) if (a.equals(n)) return true;
        return false;
    }

    // R15 lab-advice: "loses the game" only when someone else loses ("If you don't, you lose the game" is Pact of Negation's drawback)
    private static final Pattern WIN = Pattern.compile("(?i)\\byou win the game\\b|\\b(?:opponents?|player|players|that player|they|each opponent|target opponent|target player) loses? the game\\b");
    /** R15 lab-advice: an X spell that drains every opponent (Exsanguinate, Torment of Hailfire, Debt to the Deathless) is a finisher. */
    private static final Pattern DRAIN = Pattern.compile("(?i)each opponent loses|damage to each opponent|each opponent [^.]*loses \\w+ life");
    private static final Pattern CANT_LOSE = Pattern.compile("(?i)can't lose the game|don't lose the game");
    /** R15 lab-polish: a search another player makes (Maralen: "that player ... searches their library"). */
    private static final Pattern SYMMETRIC_SEARCH = Pattern.compile("(?i)(?:each player|that player|target player|its controller|their controller)[^.]*search(?:es)? their library");
    private static final Pattern FREE = Pattern.compile("(?i)rather than pay (?:this spell's|its) mana cost|without paying (?:this spell's|its) mana cost");

    /** What a chain of effects does. */
    private static final class Effects {
        boolean counter, removal, wipe, protection, ramp, ritual, draw, tutor, tokens, pump, extraTurn, win, damage;
        /** R15 lab-advice: real card draw (not only scry / surveil), recursion, overrun / mass steal finishers. */
        boolean cardDraw, recursion, overrun;
        /** R15 lab-polish: "search your library for N cards and exile them" (Manipulate Fate) is not a tutor. */
        boolean searchExile;

        /**
         * R15 lab-advice: an effect for the controller / owner of the targeted thing, or an opponent (Path to Exile's basic
         * land, Chaos Warp's reveal, An Offer You Can't Refuse's Treasures) is the price of removal, not ramp or draw for you.
         */
        private static boolean forThem(Map<String, String> m) {
            String who = m.getOrDefault("Defined", "") + " " + m.getOrDefault("DefinedPlayer", "") + " " + m.getOrDefault("TokenOwner", "");
            return who.contains("TargetedController") || who.contains("TargetedOwner") || who.contains("TargetedPlayer") || who.contains("Opponent");
        }

        void read(List<Map<String, String>> chain, boolean instantSpeed) {
            boolean giftRamp = false, giftDraw = false, hurts = false;
            for (Map<String, String> m : chain) {
                String a = m.getOrDefault("$api", "");
                if (m.getOrDefault("Cost", "").matches(".*\\bDraw<\\w+/You>.*")) { draw = true; cardDraw = true; }   // 0.3.3 (lab audit): "you may draw two cards. If you do ..." (Sylvan Library)
                String valid = m.getOrDefault("ValidTgts", "") + m.getOrDefault("ValidCards", "");
                boolean targetsOthers = m.containsKey("ValidTgts") && !valid.contains("YouCtrl") && !valid.contains("YouOwn");
                boolean them = forThem(m);
                // R15 lab-advice: remember what was set before this effect, so a gift to an opponent can be taken back
                boolean ramp0 = ramp, draw0 = draw, card0 = cardDraw, tokens0 = tokens;
                switch (a) {
                    case "Counter" -> counter = true;
                    case "TargetOnly" -> { if (targetsOthers && "True".equals(m.get("IsCurse"))) removal = true; }   // R15 lab-advice: target now, exile in a sub-ability (Detention Sphere)
                    case "Destroy", "Sacrifice", "GainControl", "Fight", "ExchangeControl" -> {
                        if (targetsOthers || a.equals("Sacrifice") && m.containsKey("ValidTgts")) removal = true;
                        if (a.equals("GainControl") && has(m, "AllValid", "Creature")) overrun = true;   // R15 lab-advice: mass steal (Insurrection)
                    }
                    case "DealDamage" -> {
                        damage = true;
                        if (m.containsKey("ValidTgts") && (valid.contains("Creature") || valid.contains("Any") || valid.contains("Planeswalker") || valid.contains("Permanent"))) removal = true;
                    }
                    case "DestroyAll", "DamageAll", "SacrificeAll" -> {
                        // R15 lab-advice: "nonLand" contains "Land" (Hour of Revelation, Oblivion Stone were not wipes)
                        if (!valid.contains("YouCtrl") && !valid.replace("nonLand", "").contains("Land")) wipe = true;
                        if (a.equals("DamageAll")) damage = true;
                    }
                    case "ChangeZoneAll" -> {
                        // R15 lab-polish: + not ChangeType "Creature.YouCtrl" (Synthetic Destiny, Day of the Dragons exile your own creatures)
                        if ("Battlefield".equals(m.get("Origin")) && !valid.contains("YouCtrl") && !m.getOrDefault("ChangeType", "").contains("YouCtrl")
                                && !m.getOrDefault("ChangeType", "").replace("nonLand", "").contains("Land")
                                && (has(m, "ChangeType", "Creature", "Permanent", "nonLand") || has(m, "ValidCards", "Creature", "Permanent", "nonLand"))) wipe = true;
                        // R15 lab-advice: mass return from the graveyard (Living Death is read from its svar in classify)
                        if (m.getOrDefault("Origin", "").contains("Graveyard") && ("Battlefield".equals(m.get("Destination")) || "Hand".equals(m.get("Destination")))
                                && !has(m, "ChangeType", "Opp", "YouDontCtrl")) recursion = true;
                    }
                    case "PumpAll" -> {
                        String def = m.getOrDefault("NumDef", "");
                        if (def.startsWith("-") && !valid.contains("YouCtrl")) wipe = true;
                        else {
                            // R15 lab-polish: + for all your creatures / permanents (Sapling Nursery's "Treefolk and Forests" is not a protection card)
                            if (has(m, "KW", "Hexproof", "Indestructible", "Shroud", "Protection") && instantSpeed && (valid.contains("Creature") || valid.contains("Permanent") || valid.contains("Card."))) protection = true;
                            // R15 lab-advice: an overrun (your creatures gain trample / double strike / infect) is a finisher
                            if (valid.contains("YouCtrl") && valid.contains("Creature") && has(m, "KW", "Trample", "Double Strike", "Infect")) overrun = true;
                            if (!protection && !overrun) pump = true;
                        }
                    }
                    case "Pump" -> {
                        String def = m.getOrDefault("NumDef", "");
                        if (def.startsWith("-") && m.containsKey("ValidTgts")) removal = true;
                        else if (has(m, "KW", "Hexproof", "Indestructible", "Shroud", "Protection") && instantSpeed) protection = true;
                        else pump = true;
                    }
                    // R15 lab-advice: a Fog (no combat damage this turn) is not "protection" in deck-building terms; preventing damage
                    // to a TARGET still is. Redirecting a spell (Deflecting Swat) protects.
                    case "Protection", "ProtectionAll", "Phases", "ChangeTargets" -> { if (instantSpeed) protection = true; }
                    case "PreventDamage" -> { if (instantSpeed && m.containsKey("ValidTgts")) protection = true; }
                    case "ChangeZone" -> {
                        String from = m.getOrDefault("Origin", ""), to = m.getOrDefault("Destination", "");
                        String type = m.getOrDefault("ChangeType", "");
                        String def = m.getOrDefault("Defined", "");
                        if (from.equals("Stack") && m.containsKey("ValidTgts")) counter = true;   // R10 real curve (R11): bounce a spell (Reprieve, Remand)
                        else if (from.contains("Battlefield") && targetsOthers && (to.equals("Exile") || to.equals("Graveyard") || to.equals("Hand") || to.equals("Library"))) {
                            removal = true;
                        } else if (from.contains("Library") && (type.contains("Land") || type.contains("Forest") || type.contains("Plains")
                                || type.contains("Island") || type.contains("Swamp") || type.contains("Mountain"))) {
                            if (to.equals("Battlefield") || to.equals("Hand") || to.equals("Library")) ramp = ramp || to.equals("Battlefield") || type.contains("Basic");
                        } else if (from.equals("Hand") && to.equals("Battlefield") && type.contains("Land")) {
                            ramp = true;   // R15 lab-advice: put a land from your hand onto the battlefield (Burgeoning, Growth Spiral)
                        } else if (from.contains("Library") && !type.isEmpty() && (to.equals("Hand") || to.equals("Battlefield") || to.equals("Library"))
                                && !m.containsKey("Defined") && !has(m, "DefinedPlayer", "Triggered", "Player", "Opponent", "Targeted")) {
                            tutor = true;   // R15 lab-polish: + not a search for another player (Maralen of the Mornsong: each player searches)
                        } else if (from.contains("Library") && to.equals("Exile") && !type.isEmpty() && !m.containsKey("Defined")) {
                            searchExile = true;
                        } else if (from.contains("Graveyard") && (to.equals("Hand") || to.equals("Battlefield") || to.equals("Library"))
                                && (m.containsKey("ValidTgts") || !type.isEmpty() || !def.isEmpty() || m.containsKey("ChangeNum")) && !def.equals("Self") && !def.startsWith("TriggeredNewCardLKICopy") && !def.equals("TriggeredCard") && !def.equals("TriggeredCardLKICopy")
                                && !valid.contains("OppOwn") && !valid.contains("OppCtrl") && !valid.contains("YouDontCtrl") && !type.contains("Card.Self")) {
                            recursion = true;   // R15 lab-advice: return cards from the graveyard (not a card returning only itself)
                        }
                    }
                    case "Mana" -> ritual = true;
                    case "Draw", "Dig", "DigUntil", "Investigate", "Scry", "Surveil", "RearrangeTopOfLibrary", "PeekAndReveal", "Connive", "Explore" -> {
                        draw = true;
                        // R15 lab-advice: cards that really go to hand (scry / surveil alone do not make a card-draw creature)
                        if (a.equals("Draw") || a.equals("Investigate") || a.equals("Connive") || (a.equals("Dig") || a.equals("DigUntil"))
                                && !"Battlefield".equals(m.get("DestinationZone")) && !"Graveyard".equals(m.get("DestinationZone"))) cardDraw = true;
                    }
                    case "PutCounterAll" -> {
                        // R15 lab-advice: -1/-1 counters on every creature is a board wipe (Black Sun's Zenith)
                        if ("M1M1".equals(m.get("CounterType")) && !valid.contains("YouCtrl")) wipe = true;
                        else tokens = true;
                    }
                    case "Token", "CopyPermanent", "PutCounter", "Amass" -> {
                        tokens = true;
                        if (m.getOrDefault("TokenScript", "").contains("treasure")) ramp = true;   // R10 real curve (R11): Treasure makers ramp (Smothering Tithe)
                    }
                    case "AddTurn" -> extraTurn = true;
                    case "WinsGame" -> win = true;
                    case "LosesGame" -> { if (!"You".equals(m.get("Defined"))) win = true; }   // R15 lab-advice: "you lose the game" is a drawback (Pact of Negation)
                    default -> { }
                }
                if (a.equals("Destroy") || a.equals("Counter") || a.equals("ChangeZone") || a.equals("ChangeZoneAll") || a.equals("DestroyAll")) hurts |= removal || counter || wipe;
                if (them) {   // R15 lab-advice: given to the targeted card's controller or an opponent: not yours
                    if (ramp != ramp0 || tokens != tokens0) { giftRamp |= !ramp0 && ramp; ramp = ramp0; tokens = tokens0; }
                    if (draw != draw0 || cardDraw != card0) { giftDraw |= !draw0 && draw; draw = draw0; cardDraw = card0; }
                }
            }
            // "target player draws" with no removal in the chain is usually you: keep it (but never an opponent's gift)
            boolean toOpp = false;
            for (Map<String, String> m : chain) if ((m.getOrDefault("Defined", "") + m.getOrDefault("DefinedPlayer", "") + m.getOrDefault("TokenOwner", "")).contains("Opponent")) toOpp = true;
            if (!hurts && !removal && !counter && !wipe && !toOpp) {
                if (giftDraw) { draw = true; cardDraw = true; }
                if (giftRamp) ramp = true;
            }
        }
    }

    // ------------------------------------------------------------------ classification

    static Info classify(CardRules r) {
        ICardFace f = r.getMainPart();
        ICardFace other = r.getOtherPart();
        CardType t = f.getType();
        String name = r.getName();
        int printed = Math.max(0, r.getManaCost() == null || r.getManaCost().isNoCost() ? 0 : r.getManaCost().getCMC());
        String oracle = (f.getOracleText() == null ? "" : f.getOracleText()).replace("\\n", "\n");
        Map<String, String> svars = new HashMap<>();
        for (Map.Entry<String, String> e : f.getVariables()) svars.put(e.getKey(), e.getValue());
        List<String> keywords = new ArrayList<>();
        for (String k : f.getKeywords()) keywords.add(k);
        List<Map<String, String>> spells = new ArrayList<>(), manaAbilities = new ArrayList<>(), activated = new ArrayList<>(),
                channel = new ArrayList<>();
        for (String a : f.getAbilities()) {
            Map<String, String> m = params(a);
            String kind = m.getOrDefault("$kind", "");
            if (kind.equals("SP")) spells.add(m);
            else if (kind.equals("AB")) {
                if ("Hand".equals(m.get("ActivationZone"))) channel.add(m);
                else if (api(m, "Mana", "ManaReflected")) manaAbilities.add(m);
                else activated.add(m);
            }
        }
        List<Map<String, String>> triggers = new ArrayList<>(), etb = new ArrayList<>();
        for (String tr : f.getTriggers()) {
            Map<String, String> m = params(tr);
            triggers.add(m);
            if ("ChangesZone".equals(m.get("Mode")) && "Battlefield".equals(m.get("Destination")) && m.getOrDefault("ValidCard", "").startsWith("Card.Self")) etb.add(m);
        }
        List<Map<String, String>> statics = new ArrayList<>();
        for (String s : f.getStaticAbilities()) statics.add(params(s));

        List<String> notes = new ArrayList<>(), tags = new ArrayList<>();
        boolean permanent = t.isPermanent() && !t.isLand();

        // ---- lands (and modal double-faced cards with a land face)
        boolean mdfcLand = r.getSplitType() == CardSplitType.Modal && other != null && other.getType() != null && other.getType().isLand() && !t.isLand();
        if (t.isLand() || mdfcLand) {
            List<String> opts = new ArrayList<>();
            for (String k : keywords) if (k.startsWith("Cycling:") || k.contains("Cycling:")) opts.add("cycling " + costText(k.substring(k.lastIndexOf(':') + 1)));
            if (!channel.isEmpty()) opts.add("channel " + costText(channel.get(0).getOrDefault("Cost", "").replaceAll("Discard<[^>]*>", "").trim()));
            String reason;
            if (mdfcLand) {
                reason = "modal double-faced: plays as a land (" + other.getName() + "), or as " + f.getName() + " for " + printed;
                opts.add("spell face " + f.getName() + " (" + printed + ")");
            } else {
                reason = opts.isEmpty() ? "land" : "land with an option: " + String.join(", ", opts);
            }
            if (!opts.isEmpty()) tags.add("option");
            return new Info(name, LAND, tags, mdfcLand ? printed : 0, 0, reason, notes, true, !opts.isEmpty(), false, false, false, false);
        }

        boolean instant = t.isInstant() || keywords.contains("Flash");
        Effects spell = new Effects(), etbFx = new Effects(), abil = new Effects(), trig = new Effects();
        for (Map<String, String> s : spells) spell.read(chain(s, svars), t.isInstant());
        for (Map<String, String> e : etb) if (svars.containsKey(e.get("Execute"))) etbFx.read(chain(params(svars.get(e.get("Execute"))), svars), false);
        for (Map<String, String> a : activated) abil.read(chain(a, svars), true);
        for (Map<String, String> tr : triggers) if (svars.containsKey(tr.get("Execute"))) trig.read(chain(params(svars.get(tr.get("Execute"))), svars), false);
        // R15 lab-advice: an adventure's spell half is part of the card (Murderous Rider's Swift End, Bonecrusher Giant's Stomp)
        Effects adv = new Effects();
        if (r.getSplitType() == CardSplitType.Adventure && other != null) {
            Map<String, String> osv = new HashMap<>();
            for (Map.Entry<String, String> e : other.getVariables()) osv.put(e.getKey(), e.getValue());
            boolean oInstant = other.getType() != null && other.getType().isInstant();
            for (String a : other.getAbilities()) { Map<String, String> m = params(a); if ("SP".equals(m.get("$kind"))) adv.read(chain(m, osv), oInstant); }
        }
        // R15 lab-advice: static abilities that ramp (extra land drops, lands from the top), protect your things (hexproof /
        // indestructible / shroud for your creatures or you) or recur cards (cast / play from your graveyard)
        boolean staticRamp = false, staticProtect = false, staticRecursion = "TRUE".equalsIgnoreCase(svars.getOrDefault("IsReanimatorCard", ""));
        for (Map<String, String> s : statics) {
            String aff = s.getOrDefault("Affected", ""), zone = s.getOrDefault("AffectedZone", "");
            if (s.containsKey("AdjustLandPlays") || zone.equals("Library") && aff.startsWith("Land") && s.containsKey("MayPlay")) staticRamp = true;
            if ("Continuous".equals(s.get("Mode")) && !zone.equals("Graveyard") && has(s, "AddKeyword", "Hexproof", "Indestructible", "Shroud")
                    && (aff.contains("YouCtrl") && !aff.contains("Self") || aff.equals("You"))) staticProtect = true;
            // 0.3.3 (lab audit): your creatures (or artifacts) tap for mana (Cryptolith Rite); a land that gains colours is fixing, not ramp
            if (s.containsKey("AddAbility") && aff.contains("YouCtrl") && !aff.startsWith("Land") && !aff.contains("Self"))
                for (String k : s.get("AddAbility").split(" & ")) if (svars.getOrDefault(k.trim(), "").startsWith("AB$ Mana")) staticRamp = true;
            if (zone.contains("Graveyard") && (aff.contains("YouOwn") || aff.contains("YouCtrl")) && (s.containsKey("MayPlay") || has(s, "AddKeyword", "Escape", "Flashback", "Unearth", "Retrace"))) staticRecursion = true;
        }
        // R15 lab-polish: pillow-fort / attack taxes protect YOU (Ghostly Prison, Propaganda, Sphere of Safety, Collective
        // Restraint, Windborn Muse, Baird, Norn's Annex): they read as "proactive" and were cut from Control decks as off plan
        boolean defence = false;
        for (Map<String, String> s : statics) {
            String mode = s.getOrDefault("Mode", "");
            if ((mode.equals("CantAttackUnless") || mode.equals("CantAttack")) && s.getOrDefault("Target", "").startsWith("You")
                    && s.getOrDefault("ValidCard", "").startsWith("Creature")) defence = true;
        }
        boolean tapMana = false;
        for (Map<String, String> m : manaAbilities) if (m.getOrDefault("Cost", "").matches("(^|.*\\s)T(\\s.*|$)")) tapMana = true;
        boolean costReducer = false, selfReduce = false;
        String selfReduceAmount = null;
        for (Map<String, String> s : statics) {
            if (!"ReduceCost".equals(s.get("Mode"))) continue;
            if (s.getOrDefault("ValidCard", "").startsWith("Card.Self")) { selfReduce = true; selfReduceAmount = s.getOrDefault("Amount", "1"); }
            else if (s.getOrDefault("Activator", "").contains("You") || !s.containsKey("Activator")) costReducer = true;
        }
        boolean win = (WIN.matcher(oracle).find() && !CANT_LOSE.matcher(oracle).find()) || spell.win || etbFx.win || abil.win || trig.win;
        int xCount = r.getManaCost() == null ? 0 : r.getManaCost().countX();
        boolean finisherSpell = !permanent && (spell.overrun || xCount > 0 && DRAIN.matcher(oracle).find());   // R15 lab-advice: overruns, mass steal, X drains
        boolean curseAura = t.isAura() && ("Curse".equals(svars.get("AttachAILogic")) || oracle.matches("(?is).*enchanted (creature|permanent) (can't|doesn't untap|loses all abilities).*")
                || "Pacifism".equals(svars.get("AttachAILogic")));
        int power = 0;
        try { power = Integer.parseInt(f.getPower() == null ? "0" : f.getPower()); } catch (NumberFormatException e) { power = 0; }

        // ---- primary role
        String role;
        if (win || spell.extraTurn || finisherSpell) role = WINCON;
        else if (permanent) {
            if (t.isCreature()) {
                if ((t.isCreature() && printed >= 7) || (printed >= 6 && power >= 6)) role = WINCON;
                else if (tapMana) role = RAMP;
                // R15 lab-advice: a small "value" creature plays the role of its effect (Ravenous Chupacabra = removal,
                // Mulldrifter = card draw, Stoneforge Mystic = tutor, Sakura-Tribe Elder = ramp); a big body only when it
                // enters with removal or a wipe (it was "proactive" for all of them, so decks read short on removal)
                else if (etbFx.wipe) role = WIPE;
                else if (etbFx.removal || etbFx.counter || adv.removal || adv.counter || power <= 3 && (trig.removal || abil.removal || abil.counter)) role = REACTIVE;
                else if (power <= 3 && (etbFx.tutor || trig.tutor || abil.tutor)) role = TUTOR;
                else if (power <= 3 && (etbFx.ramp || abil.ramp || trig.ramp || trig.ritual || staticRamp)) role = RAMP;
                else if (power <= 3 && (etbFx.cardDraw || trig.cardDraw || abil.cardDraw)) role = DRAW;
                else role = PROACTIVE;
            } else if (t.isPlaneswalker()) {
                role = printed >= 6 ? WINCON : PROACTIVE;
            } else if (t.isAura()) {
                role = curseAura ? REACTIVE : tapMana || trig.ritual ? RAMP : PROACTIVE;
            } else if (t.isEquipment()) {
                role = PROACTIVE;
            } else if (tapMana || costReducer) {
                role = RAMP;
            } else if (etbFx.wipe || abil.wipe) {   // R15 lab-advice: + a wipe you activate (Pernicious Deed, Nevinyrral's Disk)
                role = WIPE;
            } else if (etbFx.removal || etbFx.counter || trig.removal) {   // R15 lab-advice: + a removal trigger (Aura Shards)
                role = REACTIVE;
            } else if (trig.draw || abil.draw || etbFx.draw) {
                role = DRAW;
            } else if (abil.tutor || etbFx.tutor) {
                role = TUTOR;
            } else if (etbFx.ramp || trig.ramp || staticRamp || abil.ramp && !t.isPlaneswalker()) {   // R15 lab-advice: + extra land drops (Exploration), Wayfarer's Bauble
                role = RAMP;
            } else {
                role = PROACTIVE;
            }
        } else {
            boolean overloads = false;
            for (String k : keywords) if (k.startsWith("Overload")) overloads = true;
            if (spell.wipe || overloads && spell.removal) role = WIPE;   // R15 lab-advice: an overload removal spell is a one-sided wipe (Cyclonic Rift, Damn)
            else if (spell.counter || spell.removal) role = REACTIVE;
            else if (spell.ramp || spell.ritual) role = RAMP;
            else if (spell.tutor || BracketAnalyzer.isTutor(oracle) && !spell.searchExile && !SYMMETRIC_SEARCH.matcher(oracle).find()) role = TUTOR;   // R15 lab-polish
            else if (spell.protection) role = REACTIVE;   // R15 lab-advice: protection before a cantrip draw (Loran's Escape, Veil of Summer)
            else if (spell.draw) role = DRAW;
            else if (spell.tokens || spell.pump) role = t.isInstant() && !spell.tokens ? REACTIVE : PROACTIVE;
            else role = t.isInstant() ? REACTIVE : PROACTIVE;
        }
        // ---- secondary tags
        Effects all = new Effects();
        for (Effects e : List.of(spell, etbFx, abil, trig, adv)) {
            all.counter |= e.counter; all.removal |= e.removal; all.wipe |= e.wipe; all.protection |= e.protection;
            all.ramp |= e.ramp; all.draw |= e.draw; all.tutor |= e.tutor; all.recursion |= e.recursion; all.cardDraw |= e.cardDraw;
        }
        if (all.counter) tags.add("counter");
        if (all.removal || curseAura) tags.add("removal");   // R15 lab-advice: a removal aura (Pacifism, Song of the Dryads) is removal
        boolean overload = false;
        for (String k : keywords) if (k.startsWith("Overload")) overload = true;
        if ((all.wipe || overload && all.removal) && !role.equals(WIPE)) tags.add("wipe");   // R15 lab-advice: overload = one-sided wipe (Cyclonic Rift)
        // R15 lab-advice: equipment protects when it gives hexproof / shroud / indestructible or protection from everything;
        // a Sword's "protection from red and from blue" is not a protection card
        // R15 lab-polish: + an aura that gives the enchanted creature the same (Timely Ward read as "proactive")
        if (all.protection || staticProtect || (t.isEquipment() || t.isAura() && !curseAura) && oracle.matches("(?is).*(hexproof|shroud|indestructible|protection from (?:everything|all colors|each color)).*")) tags.add("protection");
        if (all.recursion || staticRecursion) tags.add("recursion");
        if (defence) tags.add("defence");   // R15 lab-polish: on plan for Control, Group hug and Stax (OptimizerStyles planTags)
        if ((all.ramp || tapMana || costReducer || staticRamp) && !role.equals(RAMP)) tags.add("ramp");
        if (all.cardDraw && !role.equals(DRAW)) tags.add("draw");   // R15 lab-advice: the tag means real card draw (a scry alone is not)
        if ((all.tutor) && !role.equals(TUTOR)) tags.add("tutor");
        if (costReducer) tags.add("cost reducer");
        if (instant && permanent) tags.add("flash");

        // ---- effective cost
        double eff = printed;
        List<String> why = new ArrayList<>();
        boolean needsTarget = false;
        int xs = xCount;
        if (xs > 0) {
            int x = spell.damage || spell.draw || etbFx.draw || trig.draw || spell.wipe ? 3 : 2;
            eff += xs * x;
            why.add("X=" + x + (xs > 1 ? " (" + xs + " X)" : "") + " is the smallest useful payment");
        }
        for (String k : keywords) {
            String[] p = k.split(":", -1);
            if (p[0].equals("Kicker") && p.length > 1) {
                int kc = Math.max(0, manaOf(p[1]));
                if (kc > 0 && kc <= printed) { eff += kc; why.add("kicker " + kc + " is cheap, so usually paid"); }
                else if (kc > 0) notes.add("kicked: " + (printed + kc) + " mana");
            } else if (p[0].equals("Multikicker") && p.length > 1) {
                int kc = Math.max(0, manaOf(p[1]));
                if (kc > 0) { eff += kc; why.add("multikicker paid once (+" + kc + ")"); }
            } else if (p[0].equals("Convoke") || p[0].equals("Improvise")) {
                eff -= 1; why.add(p[0].toLowerCase(Locale.ROOT) + " (about -1, estimated gently)");
            } else if (p[0].equals("Affinity")) {
                eff -= 1; why.add("affinity (about -1, estimated gently)");
            } else if (p[0].equals("Delve")) {
                eff -= 2; why.add("delve (about -2 once the graveyard fills)");
            } else if (p[0].equals("Evoke") && p.length > 1) {
                notes.add("evoke for " + Math.max(0, manaOf(p[1])));
            } else if (p[0].equals("Overload") && p.length > 1) {
                notes.add("overload for " + Math.max(0, manaOf(p[1])));
            } else if (p[0].equals("Flashback") && p.length > 1) {
                notes.add("flashback " + Math.max(0, manaOf(p[1])));
            } else if (p[0].equals("Emerge") && p.length > 1) {
                notes.add("emerge for " + Math.max(0, manaOf(p[1])) + " plus a sacrifice");
            } else if (p[0].endsWith("Cycling") && p.length > 1) {
                notes.add("can cycle for " + Math.max(0, manaOf(p[p.length - 1])));
            }
        }
        // R15 lab-polish: costs the effective cost does not model (Aminatou's miracle cards were cut as "8-drops")
        String alt = null;
        int altCost = -1;
        for (String k : keywords) {
            String[] p = k.split(":", -1);
            String kw = p[0];
            if (kw.equals("Miracle") && p.length > 1) {
                alt = "miracle";
                altCost = Math.max(0, manaOf(p[1])) + (p[1].contains("X") ? 2 : 0);   // X = 2, as for X spells
                notes.add("miracle for " + altCost + " when it is the first card you draw in a turn");
            } else if (alt == null && (kw.equals("Suspend") || kw.equals("Emerge") || kw.equals("Evoke") || kw.equals("Ninjutsu")) && p.length > 1) {
                int c = Math.max(0, manaOf(p[p.length - 1])) - (kw.equals("Emerge") ? 2 : 0);   // emerge: minus the sacrificed creature (about 2, gently)
                if (c < printed) { alt = kw.toLowerCase(Locale.ROOT); altCost = Math.max(0, c); }
            } else if (alt == null && (kw.equals("Cascade") || kw.equals("Storm") || kw.equals("Convoke") || kw.equals("Improvise") || kw.equals("Affinity") || kw.equals("Delve"))) {
                alt = kw.toLowerCase(Locale.ROOT);
            }
        }
        if (alt == null && selfReduce && (selfReduceAmount == null || !selfReduceAmount.matches("\\d+"))) alt = "costs less";
        if (selfReduce) {
            int n = selfReduceAmount != null && selfReduceAmount.matches("\\d+") ? Integer.parseInt(selfReduceAmount) : 2;
            eff -= n;
            why.add("costs less by itself (about -" + n + ", estimated gently)");
        }
        // equipment: cast + cheapest equip
        // R14 lab: Living Weapon / Job select equipment enter already attached to a token, so the first equip is free
        // (Kaldra Compleat read as "cast 7 + equip 7 = a 14-drop" and was suggested as a cut)
        boolean attached = false;
        for (String k : keywords) if (k.startsWith("Living Weapon") || k.startsWith("Job select")) attached = true;
        if (t.isEquipment() && attached) why.add(0, "comes attached to its own creature token (no equip needed to start)");
        if (t.isEquipment() && !attached) {
            int best = Integer.MAX_VALUE;
            String restricted = null;
            for (String k : keywords) {
                String[] p = k.split(":", -1);
                if (!p[0].equals("Equip") || p.length < 2) continue;
                int c = Math.max(0, manaOf(p[1]));
                if (c < best) { best = c; restricted = p.length > 3 && !p[2].isEmpty() ? p[3] : null; }
            }
            if (best != Integer.MAX_VALUE) {
                eff += best;
                why.add(0, "cast " + printed + " + equip " + best + (restricted != null && !restricted.isBlank() ? " (" + restricted + " only)" : ""));
            }
        }
        // paid activated ability that is clearly the point (conservative)
        boolean noOtherEffects = statics.isEmpty() && triggers.isEmpty() && spells.isEmpty() && !tapMana && !t.isEquipment()
                && (!t.isCreature() || power <= 0 || keywords.contains("Defender"));
        if (permanent && noOtherEffects && !activated.isEmpty() && !t.isPlaneswalker()) {
            int best = Integer.MAX_VALUE;
            boolean usableFree = false;   // R15 lab-advice: an ability with no mana cost (Idol of Oblivion's {T}: draw) is usable at once
            for (Map<String, String> a : activated) {
                int c = manaOf(a.get("Cost"));
                if (c > 0) best = Math.min(best, c);
                else usableFree = true;
            }
            if (best != Integer.MAX_VALUE && !usableFree) {
                eff += best;
                why.add(0, "cast " + printed + " + activate " + best + ", for its ability");   // R19 screens: no "(... (...))" in "plays more like" lines
            }
        }
        if (t.isAura() && !curseAura) {
            needsTarget = true;
            notes.add("needs a creature (or permanent) to enchant");
        }
        String oracleNoReminder = oracle.replaceAll("\\([^)]*\\)", "");   // R10 real curve (R11): rebound's reminder text is not a free cast; nor is "cast that card without paying" (Sunforger)
        boolean free = FREE.matcher(oracleNoReminder).find() && !oracleNoReminder.matches("(?is).*cast (?:it|that card|that spell|the copy|a|an|target|cards?|spells?)[^.]*without paying.*")
                || hasFreeAlt(statics);
        if (free) notes.add("can be cast for free (alternative cost)");
        if (!channel.isEmpty()) notes.add("channel ability from hand");
        // R10 real curve (R11): a split card (Find // Finality) is printed as the sum of its halves but casts one half at a time
        if (r.getSplitType() == CardSplitType.Split && other != null && f.getManaCost() != null && other.getManaCost() != null && why.isEmpty()) {
            int a = f.getManaCost().getCMC(), b = other.getManaCost().getCMC();
            if (Math.min(a, b) < printed) {
                eff = Math.min(a, b);
                why.add("split card: " + f.getName() + " " + a + " or " + other.getName() + " " + b + ", cast one half at a time");
            }
        }

        int effective = (int) Math.max(0, Math.round(eff));
        String reason;
        if (why.isEmpty()) reason = "plays as printed (" + printed + ")";
        else if (why.get(0).startsWith("cast ")) reason = String.join("; ", why) + " = plays like " + Optimizer.a(effective) + " " + effective;   // R15 lab-polish: "an 8"
        else reason = "printed " + printed + "; " + String.join("; ", why) + " = plays like " + Optimizer.a(effective) + " " + effective;
        if (alt == null && free) { alt = "free"; altCost = 0; }   // R15 lab-polish: Force of Will, Fierce Guardianship
        return new Info(name, role, tags, printed, effective, reason, notes, false, false, needsTarget, free, permanent, t.isCreature(), alt, altCost);
    }

    private static boolean hasFreeAlt(List<Map<String, String>> statics) {
        for (Map<String, String> s : statics) {
            if ("AlternativeCost".equals(s.get("Mode")) && s.getOrDefault("ValidCard", "").startsWith("Card.Self")) {
                String c = s.getOrDefault("Cost", "");
                if (c.equals("0") || manaOf(c) <= 0) return true;
            }
        }
        return false;
    }

    private static String costText(String cost) {
        int m = manaOf(cost);
        return m < 0 ? cost : String.valueOf(m);
    }

    // ------------------------------------------------------------------ a whole deck

    /** One card line of a deck. */
    record Line(CardRules rules, int count, boolean commander) {}

    /** The deck's main deck and commanders (sideboard and maybeboard left out). */
    static List<Line> linesOf(forge.deck.Deck deck) {
        List<Line> out = new ArrayList<>();
        for (Map.Entry<forge.deck.DeckSection, forge.deck.CardPool> part : deck) {
            forge.deck.DeckSection s = part.getKey();
            if (s != forge.deck.DeckSection.Main && s != forge.deck.DeckSection.Commander) continue;
            for (Map.Entry<forge.item.PaperCard, Integer> e : part.getValue()) {
                out.add(new Line(e.getKey().getRules(), e.getValue(), s == forge.deck.DeckSection.Commander));
            }
        }
        return out;
    }

    static final int BUCKETS = 8;   // 0..6, 7+

    /**
     * The static analysis of a deck: {"ok","estimated":true,"cards":[...],"printed":[{"mv","proactive","reactive","ramp",
     * "draw","total"}],"effective":[...],"roles":{role:copies},"summary":{...},"advice":[...]}. Commanders are listed but
     * left out of both curves (as on the Overview); lands are left out of the curves.
     */
    static JsonObject analyze(List<Line> lines, JsonObject baseline) {
        int[][] printed = new int[BUCKETS][GROUPS.size()], effective = new int[BUCKETS][GROUPS.size()];
        Map<String, Integer> roles = new LinkedHashMap<>();
        for (String r : ROLES) roles.put(r, 0);
        JsonArray cards = new JsonArray();
        int spells = 0, landsWithOptions = 0, lands = 0, auras = 0, mdfc = 0;
        double sumPrinted = 0, sumEffective = 0;
        int proactiveBy2Printed = 0, proactiveBy2 = 0, cheapOther = 0, cheapAll = 0, interaction = 0;
        List<Info> jumps = new ArrayList<>();
        List<Info> mdfcs = new ArrayList<>();
        Map<String, Integer> counts = new HashMap<>();
        for (Line l : lines) {
            Info i = of(l.rules());
            if (i == null) continue;
            counts.merge(i.name(), l.count(), Integer::sum);
            JsonObject c = new JsonObject();
            c.addProperty("name", i.name());
            c.addProperty("count", l.count());
            if (l.commander()) c.addProperty("commander", true);
            c.addProperty("role", i.role());
            c.addProperty("group", group(i.role()));
            JsonArray tg = new JsonArray();
            i.tags().forEach(tg::add);
            c.add("tags", tg);
            c.addProperty("printed", i.printed());
            c.addProperty("effective", i.effective());
            c.addProperty("reason", i.reason());
            JsonArray nt = new JsonArray();
            i.notes().forEach(nt::add);
            c.add("notes", nt);
            if (i.landOption()) c.addProperty("landOption", true);
            if (i.needsTarget()) c.addProperty("needsTarget", true);
            if (i.free()) c.addProperty("free", true);
            cards.add(c);
            if (l.commander()) continue;
            roles.merge(i.role(), l.count(), Integer::sum);
            if (i.land()) {
                lands += l.count();
                if (i.landOption()) landsWithOptions += l.count();
                if (i.reason().startsWith("modal")) {   // an MDFC: its spell face is in the printed curve ("mdfc"), not the effective one
                    mdfc += l.count();
                    mdfcs.add(i);
                }
                continue;
            }
            spells += l.count();
            int g = GROUPS.indexOf(group(i.role()));
            printed[Math.min(BUCKETS - 1, i.printed())][g] += l.count();
            effective[Math.min(BUCKETS - 1, i.effective())][g] += l.count();
            sumPrinted += (double) i.printed() * l.count();
            sumEffective += (double) i.effective() * l.count();
            boolean pro = group(i.role()).equals(PROACTIVE);
            if (pro && i.printed() <= 2) proactiveBy2Printed += l.count();
            if (pro && i.effective() <= 2) proactiveBy2 += l.count();
            if (i.printed() <= 2) { cheapAll += l.count(); if (!pro) cheapOther += l.count(); }
            if (i.needsTarget()) auras += l.count();
            if (i.interaction()) interaction += l.count();   // R15 lab-advice: removal / counters / wipes only (not tricks or Fogs)
            if (i.effective() > i.printed()) jumps.add(i);
        }
        JsonObject out = new JsonObject();
        out.addProperty("ok", true);
        out.addProperty("estimated", true);
        out.add("cards", cards);
        out.add("printed", curveJson(printed, mdfcs, counts));
        out.add("effective", curveJson(effective, List.of(), counts));
        JsonObject ro = new JsonObject();
        roles.forEach(ro::addProperty);
        out.add("roles", ro);
        JsonObject s = new JsonObject();
        s.addProperty("spells", spells);
        s.addProperty("lands", lands);
        s.addProperty("landsWithOptions", landsWithOptions);
        s.addProperty("mdfcLands", mdfc);
        s.addProperty("avgPrinted", spells == 0 ? 0 : Math.round(100 * sumPrinted / spells) / 100.0);
        s.addProperty("avgEffective", spells == 0 ? 0 : Math.round(100 * sumEffective / spells) / 100.0);
        s.addProperty("proactiveBy2Printed", proactiveBy2Printed);
        s.addProperty("proactiveBy2", proactiveBy2);
        s.addProperty("cheapSpells", cheapAll);
        s.addProperty("cheapNotProactive", cheapOther);
        s.addProperty("auras", auras);
        s.addProperty("interaction", interaction);
        out.add("summary", s);
        out.add("advice", advice(s, roles, jumps, mdfcs, baseline == null ? null : baseline.getAsJsonObject("static")));
        return out;
    }

    private static JsonArray curveJson(int[][] c, List<Info> mdfcs, Map<String, Integer> counts) {
        JsonArray a = new JsonArray();
        for (int b = 0; b < BUCKETS; b++) {
            JsonObject o = new JsonObject();
            o.addProperty("mv", b == BUCKETS - 1 ? (BUCKETS - 1) + "+" : String.valueOf(b));
            int total = 0;
            for (int g = 0; g < GROUPS.size(); g++) { o.addProperty(GROUPS.get(g), c[b][g]); total += c[b][g]; }
            int land = 0;
            for (Info i : mdfcs) if (Math.min(BUCKETS - 1, i.printed()) == b) land += counts.getOrDefault(i.name(), 1);
            if (land > 0) { o.addProperty("mdfc", land); total += land; }
            o.addProperty("total", total);
            a.add(o);
        }
        return a;
    }

    /** The quartiles of a baseline number: {"p25","median","p75"} or null. */
    private static double[] q(JsonObject base, String key) {
        if (base == null || !base.has(key) || !base.get(key).isJsonObject()) return null;
        JsonObject o = base.getAsJsonObject(key);
        return new double[] { o.get("p25").getAsDouble(), o.get("median").getAsDouble(), o.get("p75").getAsDouble() };
    }

    private static String fmt(double d) {
        return d == Math.rint(d) ? String.valueOf((long) d) : String.format(Locale.ROOT, "%.1f", d);
    }

    /** Plain-language advice from the static numbers (honest: only what the numbers say). */
    static JsonArray advice(JsonObject s, Map<String, Integer> roles, List<Info> jumps, List<Info> mdfcs, JsonObject base) {
        JsonArray a = new JsonArray();
        int pro2 = s.get("proactiveBy2").getAsInt(), cheap = s.get("cheapSpells").getAsInt(), cheapOther = s.get("cheapNotProactive").getAsInt();
        double[] bp = q(base, "proactiveBy2");
        String typical = bp == null ? "" : " (bundled precons: middle half " + fmt(bp[0]) + "–" + fmt(bp[2]) + ", median " + fmt(bp[1]) + ")";
        if (bp != null && pro2 < bp[0]) {
            // R17 lab: "proactive plays by turn 2" read like something that happens in a game; it counts cards
            a.add("Only " + pro2 + " proactive card" + (pro2 == 1 ? "" : "s") + " at 2 mana or less" + typical + (cheapOther > 0
                    ? ": " + cheapOther + " of your " + cheap + " one- and two-drops " + (cheapOther == 1 ? "is" : "are") + " reactive, ramp or card draw." : "."));
        } else if (bp != null && pro2 > bp[2]) {
            a.add(pro2 + " proactive cards at 2 mana or less, more than most precons" + typical + ".");
        } else {
            a.add(pro2 + " proactive card" + (pro2 == 1 ? "" : "s") + " at 2 mana or less" + typical + (cheapOther > 0
                    ? "; " + cheapOther + " of your " + cheap + " one- and two-drops " + (cheapOther == 1 ? "is" : "are") + " reactive, ramp or card draw." : "."));
        }
        jumps.sort((x, y) -> (y.effective() - y.printed()) - (x.effective() - x.printed()));
        int n = 0;
        for (Info i : jumps) {
            if (n >= 3) break;
            if (i.effective() - i.printed() < 1) continue;
            String r = i.reason().contains(" = ") ? i.reason().substring(0, i.reason().lastIndexOf(" = ")) : i.reason();
            a.add(i.name() + " plays more like " + Optimizer.a(i.effective()) + " " + i.effective() + "-drop here (" + r + ").");
            n++;
        }
        if (!mdfcs.isEmpty()) {
            Info i = mdfcs.get(0);
            a.add(i.name() + (mdfcs.size() > 1 ? " and " + (mdfcs.size() - 1) + " other double-faced card" + (mdfcs.size() > 2 ? "s" : "") : "")
                    + (mdfcs.size() > 1 ? " count as spells on paper but will mostly be played as lands."   // 0.3.3 (lab audit): the others have their own costs
                    : " counts as " + Optimizer.a(i.printed()) + " " + i.printed() + "-drop on paper but will mostly be played as a land."));
        }
        double ap = s.get("avgPrinted").getAsDouble(), ae = s.get("avgEffective").getAsDouble();
        if (ae - ap >= 0.15) a.add("Average mana value " + fmt2(ap) + " on paper, about " + fmt2(ae) + " as the cards really play.");
        double[] br = q(base, "ramp"), bd = q(base, "draw"), bi = q(base, "interaction");
        int ramp = roles.getOrDefault(RAMP, 0), draw = roles.getOrDefault(DRAW, 0) + roles.getOrDefault(TUTOR, 0),
                inter = s.has("interaction") ? s.get("interaction").getAsInt() : roles.getOrDefault(REACTIVE, 0) + roles.getOrDefault(WIPE, 0);
        // R15 lab-polish: "Only 1 ramp piece" (it read "1 ramp pieces")
        if (br != null && ramp < br[0]) a.add("Only " + ramp + " ramp piece" + (ramp == 1 ? "" : "s") + " (bundled precons: median " + fmt(br[1]) + ").");
        if (bd != null && draw < bd[0]) a.add("Only " + draw + " card draw / tutor piece" + (draw == 1 ? "" : "s") + " (bundled precons: median " + fmt(bd[1]) + ").");
        if (bi != null && inter < bi[0]) a.add("Only " + inter + " removal / interaction piece" + (inter == 1 ? "" : "s") + " (bundled precons: median " + fmt(bi[1]) + ").");
        if (bi != null && inter > bi[2] + 3) a.add(inter + " reactive cards (bundled precons: median " + fmt(bi[1]) + "): many of them will be held up rather than develop your board.");
        int auras = s.get("auras").getAsInt();
        if (auras >= 3) a.add(auras + " auras need a creature of yours on the battlefield to do anything.");
        return a;
    }

    private static String fmt2(double d) { return String.format(Locale.ROOT, "%.2f", d); }

    /** For tests: forget the cache. */
    static void clearCache() { CACHE.clear(); }

    static List<String> rolesInOrder() { return Collections.unmodifiableList(ROLES); }
}
