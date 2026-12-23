// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import forge.card.CardRules;

/**
 * R12 optimizer: PLAY STYLES, so the Optimize tab has no built-in bias. Every score and every "cut" / "needs" line is
 * measured against the style the user picks (or, by default, the style the deck already plays: "Keep my plan").
 *
 * A style is: which cards are ON PLAN (a rules-text pattern on the type line + Oracle text, plus whole roles for
 * control), target bands for the five counted roles ({low, target, high}: low reads 50%, target 70%, high 90%, and
 * high + (high - low) 100%, through Optimizer.anchored), a land range, a target average effective cost, and the share
 * of nonland cards on plan that reads 100% on the Synergy ring. The bands are PROLIFERATE'S ESTIMATES from common
 * deck-building guidance (no precon or EDHREC numbers per style exist in the app); "good stuff" uses the 184-precon
 * quartiles exactly as phase 1 did.
 *
 * On-plan cards are never suggested as cuts for being "too many" of a role: a burn spell in a burn deck is the plan,
 * not "too much interaction".
 *
 * Commander fit (C3): a style suits a commander when the commander's own rules text matches the style's commander
 * pattern, the colour identity has one of the style's colours (or the style is colourless), and/or the deck already
 * leans that way. EDHREC's theme tags are NOT read (their Terms forbid automated queries; see docs/NEXT-UP section 0.1).
 */
final class OptimizerStyles {
    private OptimizerStyles() {}

    /** A play style. colours: WUBRG letters that suit it ("" = any). */
    record Style(String id, String label, String blurb, String colours, Pattern cmd, Pattern card, Set<String> planRoles,
                 double[] draw, double[] ramp, double[] interaction, double[] wipes, double[] protection,
                 int landsLo, int landsHi, double curveTarget, double share, Set<String> planTags) {
        /** R15 lab-polish: planTags = RealCurve tags that are on plan too ("defence": pillow-fort / attack taxes for Control, Group hug, Stax). */
        Style(String id, String label, String blurb, String colours, Pattern cmd, Pattern card, Set<String> planRoles,
              double[] draw, double[] ramp, double[] interaction, double[] wipes, double[] protection,
              int landsLo, int landsHi, double curveTarget, double share) {
            this(id, label, blurb, colours, cmd, card, planRoles, draw, ramp, interaction, wipes, protection, landsLo, landsHi, curveTarget, share, Set.of());
        }

        double[] band(String ring) {
            return switch (ring) {
                case "draw" -> draw;
                case "ramp" -> ramp;
                case "interaction" -> interaction;
                case "wipes" -> wipes;
                case "protection" -> protection;
                default -> null;
            };
        }
    }

    /** What the on-plan test needs besides the card: the deck's tribe, combo pieces, the commander's phase-1 themes. */
    record Ctx(String tribe, Set<String> comboPieces, List<Optimizer.Theme> themes) {}

    private static Pattern p(String re) { return Pattern.compile(re, Pattern.CASE_INSENSITIVE); }
    private static double[] b(double lo, double mid, double hi) { return new double[] { lo, mid, hi }; }

    /**
     * R15 lab-advice: the role classifier now finds the card draw, ramp and removal it used to miss (value creatures,
     * cantrips, Treasure / extra-land ramp; tricks and Fogs no longer count as interaction). The 184-precon medians moved
     * draw 5 -> 8, ramp 8 -> 10, interaction 8 -> 10 (real-curve-baseline.json). The style bands below were set against the
     * old counts, so they are scaled by the same ratios to keep their place relative to the precons.
     */
    static final double DRAW_SCALE = 8.0 / 5, RAMP_SCALE = 10.0 / 8, INTERACTION_SCALE = 10.0 / 8;
    private static double[] sc(double[] v, double k) { return new double[] { Math.round(v[0] * k), Math.round(v[1] * k), Math.round(v[2] * k) }; }

    static final String GOOD = "goodstuff", TRIBAL = "tribal", COMBO = "combo";

    static final List<Style> STYLES = List.of(
        new Style("spellslinger", "Spellslinger", "Cast lots of instants and sorceries and get paid for each one.", "UR",
            p("instant or sorcery|noncreature spell|magecraft|prowess|copy (?:target|that) (?:instant|sorcery|spell)"),
            p("\\binstants?\\b|\\bsorcer(?:y|ies)\\b|whenever you cast an? (?:\\w+ )?(?:spell|noncreature)|magecraft|prowess|copy target (?:instant|sorcery|spell)"),
            Set.of(), sc(b(7, 9, 12), DRAW_SCALE), sc(b(6, 8, 10), RAMP_SCALE), sc(b(9, 12, 18), INTERACTION_SCALE), b(1, 2, 4), b(2, 3, 5), 33, 36, 3.4, 0.55),
        new Style("burn", "Burn", "Direct damage to opponents and their creatures; the burn spells are the plan.", "R",
            p("deals? [^.]*damage to (?:any target|each opponent|each player|target (?:creature or )?(?:player|opponent|planeswalker))|double that damage|damage would be dealt"),
            p("deals? [^.]*damage|damage can't be prevented|(?:double|triple) (?:that )?damage"),
            Set.of(), sc(b(5, 7, 10), DRAW_SCALE), sc(b(6, 8, 10), RAMP_SCALE), sc(b(9, 12, 18), INTERACTION_SCALE), b(1, 3, 5), b(1, 3, 5), 34, 37, 3.5, 0.4),
        new Style("lifegain", "Lifegain", "Gain life often and turn each gain into cards, counters or damage.", "WBG",
            p("gains? [^.]*life|lifelink|whenever you gain life"),
            p("gains? [^.]*life|lifelink|whenever you gain life|your life total"),
            Set.of(), sc(b(5, 7, 9), DRAW_SCALE), sc(b(7, 9, 11), RAMP_SCALE), sc(b(5, 7, 10), INTERACTION_SCALE), b(1, 2, 3), b(2, 4, 6), 36, 38, 3.6, 0.4),
        new Style("tokens", "Tokens", "Go wide with many creature tokens, then pump or sacrifice them.", "WG",
            p("\\btokens?\\b|populate"),
            p("create[^.]*\\btokens?\\b|populate|creatures you control get|tokens? you control"),
            Set.of(), sc(b(5, 7, 9), DRAW_SCALE), sc(b(7, 9, 11), RAMP_SCALE), sc(b(5, 7, 9), INTERACTION_SCALE), b(0, 1, 2), b(2, 4, 6), 35, 37, 3.5, 0.45),
        new Style("voltron", "Voltron", "Suit up one creature (often the commander) and win with commander damage.", "",
            p("equipped|enchanted creature|\\bauras?\\b|\\bequipment\\b|commander damage|double strike"),
            p("\\bequipment\\b|\\baura\\b|equipped creature|enchanted creature gets|double strike|hexproof|indestructible|protection from|\\bequip\\b"),
            Set.of(), sc(b(4, 6, 8), DRAW_SCALE), sc(b(7, 9, 11), RAMP_SCALE), sc(b(5, 7, 9), INTERACTION_SCALE), b(0, 1, 2), b(5, 8, 12), 34, 37, 3.3, 0.35),
        new Style("aristocrats", "Aristocrats", "Sacrifice creatures for value and drain the table each time one dies.", "B",
            p("sacrifice (?:a|an|another)(?! (?:basic )?lands?\\b)|whenever [^.]*dies"),   // R15 lab-advice: not "sacrifice a land" (Crop Rotation)
            p("sacrifice (?:a|an|another|x|any number)(?! (?:basic )?lands?\\b)|whenever [^.]*\\bdies\\b|when [^.]*\\bdies\\b|each opponent loses"),
            Set.of(), sc(b(5, 7, 9), DRAW_SCALE), sc(b(7, 9, 11), RAMP_SCALE), sc(b(5, 7, 9), INTERACTION_SCALE), b(1, 2, 3), b(1, 2, 4), 35, 37, 3.4, 0.4),
        new Style("counters", "+1/+1 counters", "Grow creatures with +1/+1 counters and proliferate them.", "GW",
            // 2026-12-18 QA F22: + the counter doublers (Doubling Season, Vorinclex, Deepglow Skate), not "double strike"
            p("\\+1/\\+1 counters?|proliferate|(?:twice|double(?! strike))[^.\\n]*\\b(?:each kind of counter|(?:those|these) (?:kinds of )?counters)"),
            p("\\+1/\\+1 counters?|proliferate|(?:twice|double(?! strike))[^.\\n]*\\b(?:each kind of counter|(?:those|these) (?:kinds of )?counters)"),
            Set.of(), sc(b(5, 7, 9), DRAW_SCALE), sc(b(7, 9, 11), RAMP_SCALE), sc(b(5, 7, 9), INTERACTION_SCALE), b(0, 1, 2), b(3, 5, 7), 35, 37, 3.4, 0.4),
        new Style("reanimator", "Reanimator", "Fill the graveyard, then bring big creatures back cheaply.", "B",
            // R15 lab-advice: creature / permanent cards (Lord Windgrace's LAND cards and a looter's "discard" read as reanimator)
            p("(?:creature|permanent|nonland) cards? [^.]*(?:from|in) (?:your|a|their) graveyards?|return target creature card|cast [^.]*from your graveyard|\\bmills?\\b|(?<!is )(?<!are )(?<!be )(?<!was )\\bputs? [^.]*into your graveyard\\b(?! from\\b)"),   // 0.3.4 (fb-0182): + searches cards into it (Scion of the Ur-Dragon)
            p("graveyard (?:to|onto) the battlefield|return target creature card|\\bmills?\\b|surveil|discard|unearth|into your graveyard"),
            Set.of(), sc(b(5, 7, 10), DRAW_SCALE), sc(b(6, 8, 10), RAMP_SCALE), sc(b(5, 7, 9), INTERACTION_SCALE), b(1, 2, 3), b(1, 3, 5), 35, 37, 3.6, 0.35),
        new Style("landfall", "Landfall", "Play extra lands and trigger something each time one enters.", "G",
            p("landfall|whenever a land (?:you control )?enters|lands? you control|play an additional land|land cards? (?:from|in) your graveyard|return [^.]*\\bland cards?"),   // R15 lab-advice: + land recursion
            p("landfall|whenever a land|search your library for [^.]*lands?|play an additional land|lands? you control|put a land card|return [^.]*land card"),
            Set.of(), sc(b(4, 6, 8), DRAW_SCALE), sc(b(10, 13, 16), RAMP_SCALE), sc(b(5, 7, 9), INTERACTION_SCALE), b(1, 2, 3), b(2, 3, 5), 37, 40, 3.6, 0.4),
        new Style("artifacts", "Artifacts", "Many artifacts that make mana, value or a winning engine.", "",
            p("\\bartifacts?\\b"),
            p("^[^\\n]*\\bartifact\\b|artifacts? you control|whenever [^.]*artifact|treasure|improvise|affinity for artifacts"),
            Set.of(), sc(b(5, 7, 9), DRAW_SCALE), sc(b(8, 10, 13), RAMP_SCALE), sc(b(5, 7, 9), INTERACTION_SCALE), b(1, 2, 3), b(2, 3, 5), 33, 36, 3.4, 0.45),
        new Style("enchantress", "Enchantress", "Enchantments that draw cards and build a hard-to-attack board.", "WG",
            p("\\benchantments?\\b|constellation|\\bauras?\\b"),
            p("^[^\\n]*\\benchantment\\b|whenever you cast an enchantment|constellation|enchantments? you control"),
            Set.of(), sc(b(6, 8, 11), DRAW_SCALE), sc(b(7, 9, 11), RAMP_SCALE), sc(b(5, 7, 9), INTERACTION_SCALE), b(1, 2, 3), b(2, 4, 6), 35, 37, 3.4, 0.45),
        new Style("blink", "Blink", "Creatures with strong enter-the-battlefield effects, flickered again and again.", "WU",
            p("exile [^.]*then return|return (?:it|that card|those cards) to the battlefield|\\bflicker|\\bblink"),   // R15 lab-advice: not "whenever ... enters"
            p("exile (?:another |up to \\w+ )?target [^.]*you control[^.]*return|return (?:it|that card|them|those cards) to the battlefield|\\bflicker|^[^\\n]*creature[\\s\\S]*\\bwhen [^.]*\\benters\\b"),
            Set.of(), sc(b(5, 7, 9), DRAW_SCALE), sc(b(7, 9, 11), RAMP_SCALE), sc(b(6, 8, 10), INTERACTION_SCALE), b(1, 2, 3), b(2, 3, 5), 35, 37, 3.6, 0.4),
        new Style(COMBO, "Combo", "Assemble a game-winning combination, with tutors and protection to find it.", "",
            p("\\buntap (?:target|all|each|another|up to)|\\bcopy target|\\bstorm\\b|you win the game"),
            p("search your library for an? (?:card|creature card|instant|sorcery|artifact|enchantment)|\\buntap (?:target|all|each|another|up to)|you win the game|\\bstorm\\b|\\binfinite"),
            Set.of(RealCurve.TUTOR), sc(b(7, 9, 12), DRAW_SCALE), sc(b(9, 11, 14), RAMP_SCALE), sc(b(6, 8, 11), INTERACTION_SCALE), b(0, 1, 2), b(3, 5, 7), 31, 35, 3.0, 0.25),
        new Style("control", "Control", "Answer every threat, draw cards, and win late.", "U",
            p("counter target|can't cast|whenever an opponent casts|exile target|destroy target"),
            p("counter target|destroy (?:target|all|each)|exile (?:target|all|each)|return target [^.]* to (?:its|their) owner's hand|tap target"),
            Set.of(RealCurve.REACTIVE, RealCurve.WIPE, RealCurve.DRAW, RealCurve.TUTOR), sc(b(7, 9, 12), DRAW_SCALE), sc(b(7, 9, 11), RAMP_SCALE), sc(b(10, 14, 20), INTERACTION_SCALE), b(3, 4, 6), b(2, 3, 5), 36, 38, 3.6, 0.55,
            Set.of("defence")),   // R15 lab-polish: Propaganda / Ghostly Prison were cut from Control decks as "off plan"   // R15 lab-advice: share 0.45 -> 0.55 (more draw / removal found: 10 more precons read as Control at 0.45)
        new Style("grouphug", "Group hug", "Help everyone (cards, mana, life) and steer the table politically.", "GUW",
            p("each player (?:draws|may|gains|puts)|each opponent (?:draws|may)|target player draws"),
            p("each player (?:draws|may draw|may put|gains|puts|untaps|creates)|each opponent (?:draws|may)|target (?:player|opponent) draws|any player may|for each player"),
            Set.of(), sc(b(6, 8, 10), DRAW_SCALE), sc(b(8, 10, 12), RAMP_SCALE), sc(b(5, 7, 9), INTERACTION_SCALE), b(2, 3, 4), b(2, 3, 5), 36, 38, 3.7, 0.25,
            Set.of("defence")),   // R15 lab-polish: pillow-fort keeps a group hug player alive
        new Style("stax", "Stax", "Taxes and locks that slow everyone while your own plan keeps going.", "WUB",
            p("can't|don't untap|costs? \\{\\d\\} more|each player sacrifices|only one|\\bskip"),
            p("can't (?:cast|untap|attack|search|activate|be cast|draw|gain)|don't untap|doesn't untap|costs? \\{\\d+\\} more|each (?:player|opponent) sacrifices|only (?:one|any time)|\\bskips?\\b|players can't"),
            Set.of(), sc(b(5, 7, 9), DRAW_SCALE), sc(b(8, 10, 13), RAMP_SCALE), sc(b(7, 9, 12), INTERACTION_SCALE), b(1, 2, 4), b(2, 4, 6), 35, 37, 3.1, 0.25,
            Set.of("defence")),   // R15 lab-polish: attack taxes are stax pieces
        // R15 lab-polish: Derevi (tap / untap on combat damage) had no style that fits; Evasive Maneuvers read Combo + Control.
        // Commander text: tap or untap things; cards: tappers and untappers, freeze effects, flash, evasion that connects.
        new Style("tempo", "Tempo", "Evasive creatures that connect, plus tap, untap and freeze effects that keep the table off balance.", "WUG",
            p("tap or untap|\\buntap target|\\btap (?:target|up to|all)|doesn't untap|don't untap"),   // not "deals combat damage to a player": Saskia read Tempo
            p("tap or untap|\\btap (?:target|up to \\w+ target|all (?:creatures|permanents|lands) (?:your opponents|target player))|\\buntap (?:target|all|each|another|up to)|doesn't untap|don't untap|deals combat damage to a player|can't be blocked|\\bflash\\b|\\bninjutsu|return (?:it|that card|them|those cards) to the battlefield"),   // + flicker (Derevi's precon blinks)
            Set.of(), sc(b(5, 7, 9), DRAW_SCALE), sc(b(7, 9, 11), RAMP_SCALE), sc(b(6, 8, 10), INTERACTION_SCALE), b(1, 2, 3), b(2, 3, 5), 34, 37, 3.3, 0.35),
        new Style(TRIBAL, "Tribal", "Many creatures of one type that make each other better.", "",
            null, null,
            Set.of(), sc(b(4, 6, 8), DRAW_SCALE), sc(b(7, 9, 11), RAMP_SCALE), sc(b(5, 7, 9), INTERACTION_SCALE), b(0, 1, 2), b(2, 4, 6), 35, 37, 3.4, 0.45),
        new Style(GOOD, "Good stuff", "A balanced deck of strong cards with no single theme (precon averages).", "",
            null, null,
            Set.of(), null, null, null, b(1, 2, 3), b(2, 4, 6), 36, 38, 3.79, 0.6));

    static Style byId(String id) {
        if (id == null) return null;
        for (Style s : STYLES) if (s.id().equalsIgnoreCase(id)) return s;
        return null;
    }

    /** "Creature — Human Wizard" + "\n" + rules text: what the card patterns read (the type line comes first). */
    static String hay(CardRules r) {
        return r.getType().toString() + "\n" + Optimizer.oracle(r);
    }

    /** Is this nonland card part of the style's plan? */
    static boolean onPlan(Style s, Ctx c, RealCurve.Info i, CardRules r, String hay) {
        if (i == null || i.land()) return false;
        if (s.planRoles().contains(i.role())) return true;
        for (String t : s.planTags()) if (i.tags().contains(t)) return true;   // R15 lab-polish
        switch (s.id()) {
            case GOOD: {
                for (Optimizer.Theme t : c.themes()) if (t.card().matcher(hay).find()) return true;
                return false;
            }
            case TRIBAL: {
                if (c.tribe() == null) return false;
                if (r.getType().getCreatureTypes().contains(c.tribe())) return true;
                return mentions(hay, c.tribe()) || hay.toLowerCase(Locale.ROOT).contains("changeling");
            }
            case COMBO:
                if (c.comboPieces().contains(BracketAnalyzer.norm(r.getName())) || i.tags().contains("tutor")) return true;
                break;
            default: break;
        }
        return s.card() != null && s.card().matcher(hay).find();
    }

    private static boolean mentions(String hay, String type) {
        String t = Pattern.quote(type);
        return Pattern.compile("\\b" + t + "s?\\b|\\b" + t.replace("f\\E", "\\E") + "ves\\b", Pattern.CASE_INSENSITIVE).matcher(hay).find();
    }

    /** The deck's creature type, if it plays like a tribal deck (or the commander names a type the deck has). */
    static String tribe(List<RealCurve.Line> lines) {
        Map<String, Integer> score = new HashMap<>();
        StringBuilder cmdText = new StringBuilder();
        for (RealCurve.Line l : lines) {
            if (!l.rules().getType().isCreature() && !l.rules().getType().isKindred()) { if (l.commander()) cmdText.append(Optimizer.oracle(l.rules())); continue; }
            for (String t : l.rules().getType().getCreatureTypes()) score.merge(t, l.commander() ? 3 : l.count(), Integer::sum);
            if (l.commander()) cmdText.append(Optimizer.oracle(l.rules())).append('\n');
        }
        String best = null;
        int bestScore = 0;
        for (Map.Entry<String, Integer> e : score.entrySet()) {
            int s = e.getValue() + (mentions(cmdText.toString(), e.getKey()) ? 6 : 0);
            if (s > bestScore) { best = e.getKey(); bestScore = s; }
        }
        if (best == null) return null;
        int need = best.equals("Human") ? 20 : 13;
        return bestScore >= need ? best : null;
    }

    static Set<String> comboPieces(BracketAnalyzer.Data data) {
        Set<String> s = new java.util.HashSet<>();
        if (data != null) for (BracketAnalyzer.Combo c : data.combos) for (String n : c.cards()) s.add(BracketAnalyzer.norm(n));
        return s;
    }

    /** One style's fit for this deck and commander (higher = suits better). */
    record Fit(Style style, double fit, int cards, int nonland, boolean commander, boolean colours, String why) {
        JsonObject json(boolean current) {
            JsonObject o = new JsonObject();
            o.addProperty("id", style.id());
            o.addProperty("label", style.id().equals(TRIBAL) && why.startsWith("Tribal (") ? why.substring(0, why.indexOf(')') + 1) : style.label());
            o.addProperty("blurb", style.blurb());
            o.addProperty("fit", (int) Math.round(Math.min(100, 50 * fit)));
            o.addProperty("cards", cards);
            o.addProperty("nonland", nonland);
            o.addProperty("commander", commander);
            o.addProperty("why", why);
            if (current) o.addProperty("current", true);
            return o;
        }
    }

    /** Every style ranked for this deck (best first). Good stuff has a fixed fit, so a real theme has to beat it. */
    static List<Fit> rank(List<RealCurve.Line> lines, Ctx ctx) {
        StringBuilder cmdText = new StringBuilder();
        List<String> commanders = new ArrayList<>();
        int mask = 0;
        boolean cmdInCombo = false, cmdHasTribe = false;
        for (RealCurve.Line l : lines) {
            if (!l.commander()) continue;
            commanders.add(l.rules().getName());
            cmdText.append(Optimizer.oracle(l.rules())).append('\n');
            mask |= l.rules().getColorIdentity().getColor();
            cmdInCombo |= ctx.comboPieces().contains(BracketAnalyzer.norm(l.rules().getName()));
            if (ctx.tribe() != null) cmdHasTribe |= l.rules().getType().getCreatureTypes().contains(ctx.tribe()) || mentions(Optimizer.oracle(l.rules()), ctx.tribe());
        }
        forge.card.ColorSet ci = forge.card.ColorSet.fromMask(mask);
        String cmdName = commanders.isEmpty() ? "Your commander" : commanders.get(0).replaceFirst(",.*", "");
        List<Fit> out = new ArrayList<>();
        for (Style s : STYLES) {
            int hits = 0, nonland = 0;
            for (RealCurve.Line l : lines) {
                if (l.commander()) continue;
                RealCurve.Info i = RealCurve.of(l.rules());
                if (i == null || i.land()) continue;
                nonland += l.count();
                if (onPlan(s, ctx, i, l.rules(), hay(l.rules()))) hits += l.count();
            }
            boolean colours = s.colours().isEmpty() || commanders.isEmpty() || anyColour(ci, s.colours());
            boolean cmd = switch (s.id()) {
                case GOOD -> false;
                case TRIBAL -> cmdHasTribe;
                case COMBO -> cmdInCombo || s.cmd().matcher(cmdText).find();
                default -> s.cmd() != null && s.cmd().matcher(cmdText).find();
            };
            double share = nonland == 0 ? 0 : (double) hits / nonland;
            double fit;
            String why;
            if (s.id().equals(GOOD)) {
                fit = 0.75;
                why = "Balanced: scored against the 184 bundled precons' averages";
            } else {
                fit = Math.min(1.3, share / s.share()) + (cmd ? 0.6 : 0) + (colours ? 0.1 : -0.5);
                if (s.id().equals(TRIBAL) && ctx.tribe() == null) fit = -1;
                String name = s.id().equals(TRIBAL) && ctx.tribe() != null ? "Tribal (" + ctx.tribe() + ")" : s.label();
                why = name + ": " + hits + " of " + nonland + " nonland cards fit"
                        + (cmd ? "; " + cmdName + "'s own text supports it" : "")
                        + (!colours ? "; usually wants " + colourWords(s.colours()) : "");
            }
            out.add(new Fit(s, fit, hits, nonland, cmd, colours, why));
        }
        out.sort((a, c) -> Double.compare(c.fit(), a.fit()));
        return out;
    }

    /** 3-6 styles that suit this commander and deck (the best first; "good stuff" only when it is the deck's plan). */
    static List<Fit> suits(List<Fit> ranked) {
        List<Fit> out = new ArrayList<>();
        Fit top = ranked.get(0);
        out.add(top);
        for (Fit f : ranked) {
            if (out.size() >= 6) break;
            if (f == top || f.fit() < 0 || f.style().id().equals(GOOD) || !f.colours()) continue;
            if (f.commander() || f.fit() >= 0.8 || out.size() < 3) out.add(f);
        }
        return out;
    }

    private static boolean anyColour(forge.card.ColorSet ci, String letters) {
        for (char ch : letters.toCharArray()) {
            switch (ch) {
                case 'W': if (ci.hasWhite()) return true; break;
                case 'U': if (ci.hasBlue()) return true; break;
                case 'B': if (ci.hasBlack()) return true; break;
                case 'R': if (ci.hasRed()) return true; break;
                case 'G': if (ci.hasGreen()) return true; break;
                default: break;
            }
        }
        return false;
    }

    private static String colourWords(String letters) {
        Map<Character, String> m = new LinkedHashMap<>();
        m.put('W', "white"); m.put('U', "blue"); m.put('B', "black"); m.put('R', "red"); m.put('G', "green");
        List<String> w = new ArrayList<>();
        for (char ch : letters.toCharArray()) w.add(m.getOrDefault(ch, "?"));
        return String.join(" or ", w);
    }

    /** All styles for the chip menu: {id,label,blurb}. */
    static JsonArray catalog() {
        JsonArray a = new JsonArray();
        for (Style s : STYLES) {
            JsonObject o = new JsonObject();
            o.addProperty("id", s.id());
            o.addProperty("label", s.label());
            o.addProperty("blurb", s.blurb());
            a.add(o);
        }
        return a;
    }
}
