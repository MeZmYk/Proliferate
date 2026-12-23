// mtg-ar bridge. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import forge.card.ICardFace;
import forge.game.Game;
import forge.game.ability.AbilityUtils;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CounterEnumType;
import forge.game.card.CounterType;
import forge.game.player.Player;
import forge.game.replacement.ReplacementEffect;
import forge.game.spellability.SpellAbility;
import forge.game.staticability.StaticAbility;
import forge.game.zone.ZoneType;

/**
 * 0.3.3 (checklist rows D51, D53, D54, D55, D63, D72, D74, D92, D31, D17, D23): the words of questions Forge asks without
 * saying enough, and the small rules that go with them. Only text and hints: every method falls back to Forge's own words.
 */
final class ChoiceWords {
    private ChoiceWords() {}

    // ---------------------------------------------------------------- votes (D51, D53)

    /** "Expropriate: Alice, Bob: Time. Carol: Money. Your vote?"; for another player's vote (Illusion of Choice) "Choose Bob's vote." */
    static String vote(String card, Map<String, List<String>> tally, String forOther) {
        StringBuilder b = new StringBuilder(card).append(": ");
        for (Map.Entry<String, List<String>> e : tally.entrySet())
            if (!e.getValue().isEmpty()) b.append(String.join(", ", e.getValue())).append(": ").append(e.getKey()).append(". ");
        return b.append(forOther == null ? "Your vote?" : "Choose " + forOther + "'s vote.").toString();
    }

    /** The votes so far, by what was voted for. Never for a secret vote (those are revealed together). */
    static Map<String, List<String>> tally(SpellAbility sa, Map<Object, Collection<Player>> votes, Player me) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        if (sa == null || sa.hasParam("Secretly") || votes == null) return out;
        for (Map.Entry<Object, Collection<Player>> e : votes.entrySet()) {
            Map<String, Integer> n = new LinkedHashMap<>();
            for (Player p : e.getValue()) n.merge(p == me ? "You" : p.getName(), 1, Integer::sum);
            List<String> who = out.computeIfAbsent(voteName(e.getKey()), k -> new ArrayList<>());
            for (Map.Entry<String, Integer> x : n.entrySet()) who.add(x.getKey() + (x.getValue() > 1 ? " (" + x.getValue() + " votes)" : ""));
        }
        return out;
    }

    private static final Pattern IF_GETS_MORE = Pattern.compile("^If (.{2,30}?) gets more votes");

    static String voteName(Object o) {
        if (o instanceof SpellAbility s) return voteName(s.getParamOrDefault("SpellDescription", String.valueOf(s.getDescription())));
        if (o instanceof Card c) return c.getName();
        if (o instanceof Player p) return p.getName();
        String t = String.valueOf(o).trim();
        Matcher m = IF_GETS_MORE.matcher(t);   // Sail into the West: each choice is a whole sentence
        if (m.find()) t = SmartStops.cap(m.group(1));
        return t.length() > 40 ? t.substring(0, 37) + "..." : t;
    }

    // ---------------------------------------------------------------- one-line rewordings

    /** D54: "Minds Aglow: how much mana do you pay? 5 paid so far." Null when this is not a join forces payment. */
    static String joinForces(SpellAbility sa, String announce) {
        if (sa == null || announce == null || !announce.equals("amount of mana to pay") || sa.getApi() != ApiType.ChooseNumber) return null;
        Card host = sa.getHostCard();
        if (host == null || !host.hasSVar("JoinForcesAmount")) return null;
        String n = host.getSVar("JoinForcesAmount").replace("Number$", "").trim();
        return joinForces(host.getName(), n.matches("\\d+") ? Integer.parseInt(n) : 0);
    }

    static String joinForces(String card, int paid) {
        return card + ": how much mana do you pay? " + (paid == 0 ? "Nothing" : String.valueOf(paid)) + " paid so far.";
    }

    /** D63: "Left (next: Alice)". */
    static List<String> directions(String left, String right) {
        return List.of("Left" + (left == null ? "" : " (next: " + left + ")"), "Right" + (right == null ? "" : " (next: " + right + ")"));
    }

    /** D72: "Do you want to dig your library?" says what is revealed, and where the cards go. Null: not this question. */
    static String digUntil(SpellAbility sa, String ask) {
        if (sa == null || sa.getApi() != ApiType.DigUntil || ask == null || !ask.contains("dig your library") || sa.getHostCard() == null) return null;
        String what = sa.getParamOrDefault("ValidDescription", "matching card");
        String n = sa.getParamOrDefault("Amount", "1");
        return digUntil(sa.getHostCard().getName(), what, "1".equals(n), sa.getParam("FoundDestination"), sa.getParam("RevealedDestination"));
    }

    static String digUntil(String card, String what, boolean one, String found, String rest) {
        String it = one ? "That card goes" : "Those cards go";
        String a = where(found), b = where(rest);
        return card + ": reveal cards from the top of your library until you reveal " + (one ? (what.matches("(?i)[aeiou].*") ? "an " : "a ") + what : "enough of these: " + what) + "?"
                + (a == null ? "" : " " + it + " " + a + (b == null ? "." : ", the rest " + b + "."));
    }

    private static String where(String zone) {
        if (zone == null) return null;
        return switch (zone) {
            case "Battlefield" -> "onto the battlefield";
            case "Graveyard" -> "into your graveyard";
            case "Hand" -> "into your hand";
            case "Exile" -> "into exile";
            case "Library" -> "back into your library";
            default -> null;
        };
    }

    /**
     * D74: a choice asked as a bare "Choose" (Torment of Hailfire, Archangel of Strife): the card's name, and what a one-word
     * choice does where the card's text says it ("War: Creatures controlled by players who chose war get +3/+0.").
     */
    static String choose(SpellAbility sa, String title, List<SpellAbility> choices, int num) {
        if (sa == null || sa.getHostCard() == null || title == null || !title.trim().equals("Choose")) return title;
        List<String> names = new ArrayList<>();
        for (SpellAbility c : choices) names.add(String.valueOf(c.getDescription()).trim());
        return choose(sa.getHostCard().getName(), String.valueOf(sa.getHostCard().getOracleText()), names, num);
    }

    static String choose(String card, String oracle, List<String> choices, int num) {
        StringBuilder b = new StringBuilder(card).append(": choose ").append(num == 1 ? "one" : String.valueOf(num)).append('.');
        for (String c : choices) {
            String does = meaning(oracle, c);
            if (does != null) b.append(' ').append(c).append(": ").append(does);
        }
        return b.toString();
    }

    /** The sentence of the card's text about players (or this permanent) having chosen this word, or its "Khans — ..." line. */
    static String meaning(String oracle, String word) {
        if (word == null || !word.matches("[\\p{L}' -]{2,24}")) return null;
        String w = Pattern.quote(word);
        for (String line : oracle.replace("\\n", "\n").split("\n")) {
            Matcher m = Pattern.compile("(?i)^\\W*" + w + " [\u2014-] (.+)$").matcher(line.trim());
            if (m.find()) return m.group(1).trim();
        }
        Matcher m = Pattern.compile("(?i)(?:^|[.\\n]\\s*)([^.\\n]*\\bcho(?:se|sen) " + w + "\\b[^.\\n]*\\.)").matcher(oracle.replace("\\n", "\n"));
        return m.find() ? m.group(1).trim() : null;
    }

    /** D92: "Copy this permanent? (Bob)" names the creature: "Create a copy of Scion of Darkness attacking Bob?" */
    static String copyPermanent(SpellAbility sa, String ask) {
        if (sa == null || ask == null || sa.getApi() != ApiType.CopyPermanent || !ask.startsWith("Copy this permanent?") || sa.getHostCard() == null) return null;
        List<Card> what = new ArrayList<>();
        if (sa.usesTargeting()) for (Card c : sa.getTargets().getTargetCards()) what.add(c);
        else if (!sa.hasParam("Choices")) for (Card c : AbilityUtils.getDefinedCards(sa.getHostCard(), sa.getParamOrDefault("Defined", "Self"), sa)) what.add(c);
        if (what.size() != 1 || what.get(0) == null || what.get(0).isFaceDown()) return null;
        return copyPermanent(what.get(0).getName(), ask, sa.hasParam("TokenAttacking"));
    }

    static String copyPermanent(String name, String ask, boolean attacking) {
        Matcher m = Pattern.compile("\\((.+)\\)\\s*$").matcher(ask);
        String who = m.find() ? m.group(1) : null;
        return "Create a copy of " + name + (who == null ? "" : (attacking ? " attacking " : " for ") + who) + "?";
    }

    /** D31: the card whose effect lets you decide for another player ("DeclaresBlockers" / "DeclaresAttackers"), or null. */
    static String declareSource(Game game, String param, Player me) {
        try {
            for (Card c : game.getCardsIn(List.of(ZoneType.Command, ZoneType.Battlefield))) {
                if (me != c.getController()) continue;
                for (StaticAbility st : c.getStaticAbilities()) {
                    if (!st.hasParam(param)) continue;
                    Card src = c.getEffectSource();
                    return src != null ? src.getName() : c.getName();
                }
            }
        } catch (RuntimeException e) {
            // only a name
        }
        return null;
    }

    static String declareFor(String who, String verb, String card) {
        return "You choose how " + who + "'s creatures " + verb + (card == null ? "" : " (" + card + ")") + ". ";
    }

    // ---------------------------------------------------------------- F rows: offers, sacrifices, titles

    /** F-12: a tempting offer made to you says that its caster gets the same again. Null: not that question. */
    static String offered(SpellAbility sa, Player asked, String ask) {
        if (sa == null || sa.getHostCard() == null || sa.getActivatingPlayer() == null || sa.getActivatingPlayer() == asked) return null;
        return offered(String.valueOf(sa.getHostCard().getOracleText()), sa.getActivatingPlayer().getName(), ask);
    }

    static String offered(String oracle, String caster, String ask) {
        if (ask == null || !ask.startsWith("Do you want to ") || !oracle.contains("For each opponent who does")) return null;
        return ask.trim() + " (If you do, " + caster + " gets it again too.)";
    }

    /** F-15: "Do you want to sacrifice?" says who asks and what: "The Aether Flues: sacrifice a creature?" Null: not that question. */
    static String sacrifice(SpellAbility sa, String ask) {
        if (sa == null || sa.getApi() != ApiType.Sacrifice || sa.getHostCard() == null || ask == null || !ask.trim().equals("Do you want to sacrifice?")) return null;
        return sacrifice(sa.getHostCard().getName(), sa.getParam("SacMessage"), sa.getParamOrDefault("SacValid", ""), sa.getParamOrDefault("Amount", "1"));
    }

    static String sacrifice(String card, String message, String valid, String amount) {
        boolean one = amount.equals("1"), many = !amount.matches("\\d+");
        String what = message != null ? message.trim() : validWords(valid);
        if (what == null) what = one ? "permanent" : "permanents";
        else if (message == null && !one) what = plural(what);
        if (message != null && what.matches("(?i)(?:any|all|this|that|your)\\b.*")) { /* says its own number */ }
        else if (one) what = (what.matches("(?i)[aeiou].*") ? "an " : "a ") + what;
        else what = (many ? "any number of " + (message != null ? plural(what) : what) : amount + " " + what);
        return card + ": sacrifice " + what + "?";
    }

    private static String plural(String w) {
        StringBuilder b = new StringBuilder();
        for (String p : w.split(" or ")) b.append(b.length() == 0 ? "" : " and/or ").append(p.endsWith("s") ? p : p.endsWith("y") ? p.substring(0, p.length() - 1) + "ies" : p + "s");
        return b.toString();
    }

    /** "Artifact.Other,Creature.nonArtifact" -> "other artifact or nonartifact creature"; null when a part isn't understood. */
    static String validWords(String valid) {
        List<String> out = new ArrayList<>();
        for (String v : valid.split(",")) {
            String[] p = v.trim().split("[.+]");
            if (!p[0].matches("[A-Z][a-z]+")) return null;
            boolean subtype = !p[0].matches("Permanent|Creature|Artifact|Enchantment|Land|Planeswalker|Battle|Card");
            String noun = subtype ? p[0] : p[0].equals("Card") ? "permanent" : p[0].toLowerCase(Locale.ROOT), before = "";
            for (int i = 1; i < p.length; i++) {
                String q = p[i];
                if (q.equals("YouCtrl") || q.equals("RememberedPlayerCtrl")) continue;
                if (q.equals("Other")) before = "other " + before;
                else if (q.equals("untapped")) before += "untapped ";
                else if (q.equals("!token")) before += "nontoken ";
                else if (q.equals("token")) noun = "token";
                else if (q.matches("non(?:Land|Creature|Artifact)")) before += q.toLowerCase(Locale.ROOT) + " ";
                else return null;
            }
            out.add(before + noun);
        }
        return String.join(" or ", out);
    }

    /**
     * The title of a "choose a card / player" question, where Forge's says too little: F-23 (Stairs to Infinity: "Choose cards to
     * put into planar deck"), F-14 (Intellectual Offering: "Choose a player", twice, for two different things).
     */
    static String title(SpellAbility sa, String title) {
        if (sa == null || title == null) return title;
        try {
            if (sa.getApi() == ApiType.InternalLegendaryRule) return legendRule(title);
            if (sa.getApi() == ApiType.Dig && "PlanarDeck".equals(sa.getParam("DestinationZone")) && "-1".equals(sa.getParam("LibraryPosition")) && !sa.hasParam("PrimaryPrompt"))
                return "Put this plane on the bottom of your planar deck? (Choose it, or choose none to leave it on top.)";
            if (sa.getApi() == ApiType.ChoosePlayer && title.trim().equals("Choose a player") && sa.getSubAbility() != null) {
                SpellAbility next = sa.getSubAbility();
                String who = sa.getParamOrDefault("Choices", "").contains("Opponent") ? "Choose an opponent" : "Choose a player";
                List<String> defined = List.of(next.getParamOrDefault("Defined", "").split("[,&]\\s*"));
                boolean chosen = defined.stream().anyMatch(x -> x.trim().matches("\\.?Chosen(?:Player)?")), you = defined.contains("You");
                String n = next.getParamOrDefault("NumCards", "1");
                if (next.getApi() == ApiType.Draw && chosen && n.matches("\\d+"))
                    return who + " to draw " + (n.equals("1") ? "a card" : n + " cards") + (you ? " with you" : "");
                if (next.getApi() == ApiType.UntapAll && next.getParamOrDefault("ValidCards", "").contains("ChosenCtrl"))
                    return who + (next.getParam("ValidCards").contains("YouCtrl") ? ": your permanents and theirs untap" : ": their permanents untap");
            }
        } catch (RuntimeException e) {
            // Forge's title
        }
        return title;
    }

    /** fb-0191: the legend rule asks which one stays, in a sentence that says so first (Forge: "You have multiple legendary permanents named ... in play."). */
    static String legendRule(String title) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("named \"(.+)\" in play").matcher(title);
        return "Legend rule: choose the one you keep. The rest go to the graveyard, because you control more than one legendary permanent "
                + (m.find() ? "named " + m.group(1) : "with the same name") + ".";
    }

    /**
     * fb-0198: a search that does nothing at all when fewer cards are chosen than it wants, as a field of its question:
     * {"allOrNothing":{"need":3,"differentNames":true}} (Signal the Clans: chosen at once) or {"need":2,"oneByOne":true}
     * (Burning-Rune Demon, "exactly two": asked one after another). Null when fewer is a real choice (Gifts Ungiven "up to
     * four"), when the found cards go anywhere by themselves, or when the card's own steps don't say it.
     */
    static com.google.gson.JsonObject allOrNothing(SpellAbility sa, boolean oneByOne) {
        try {
            if (sa == null || sa.getApi() != ApiType.ChangeZone || !sa.hasParam("ChangeNum")) return null;
            int need = forge.game.ability.AbilityUtils.calculateAmount(sa.getHostCard(), sa.getParam("ChangeNum"), sa);
            if (need < 2) return null;
            boolean names = sa.hasParam("DifferentNames");
            if (!sa.hasParam("Exactly")) {
                // the cards stay where they are, and every step after it asks for the full number of them
                if (!sa.hasParam("RememberChanged") || !sa.getParamOrDefault("Origin", "").equals(sa.getParam("Destination"))) return null;
                boolean asks = false;
                for (SpellAbility s = sa.getSubAbility(); s != null; s = s.getSubAbility()) {
                    if (s.getApi() == ApiType.Shuffle || s.getApi() == ApiType.Cleanup) continue;
                    String of = s.hasParam("ConditionCheckSVar") ? s.getSVar(s.getParam("ConditionCheckSVar")) : "";
                    if (!of.equals("Remembered$DifferentCardNames") && !of.equals("Remembered$Amount")) return null;
                    if (!s.getParamOrDefault("ConditionSVarCompare", "").matches("(?:EQ|GE)" + need)) return null;
                    names |= of.endsWith("DifferentCardNames");
                    asks = true;
                }
                if (!asks) return null;
            }
            com.google.gson.JsonObject all = new com.google.gson.JsonObject(), j = new com.google.gson.JsonObject();
            all.addProperty("need", need);
            if (names) all.addProperty("differentNames", true);
            if (oneByOne) all.addProperty("oneByOne", true);
            j.add("allOrNothing", all);
            return j;
        } catch (RuntimeException e) {
            return null;   // only words
        }
    }

    /** F-18: "the caster of this spell don't control" (Volcanic Offering cast at you): the caster's name, or "you". */
    static String caster(String ask, String caster, boolean me) {
        return ask == null ? null : ask.replace("the caster of this spell don't control", me ? "you don't control" : caster + " doesn't control");
    }

    /** F-22: which of a charm's equal modes is being aimed ("(2 of 3)"), or "" (I Will Savor Your Agony, one mode three times). */
    static String sameMode(SpellAbility sa) {
        try {
            SpellAbility root = sa.getRootAbility();
            String mine = sa.getParam("SpellDescription");
            if (root.getApi() != ApiType.Charm || mine == null) return "";
            int all = 0, at = 0;
            for (SpellAbility x = root.getSubAbility(); x != null; x = x.getSubAbility()) {
                if (!mine.equals(x.getParam("SpellDescription")) || !x.usesTargeting()) continue;
                all++;
                if (x == sa) at = all;
            }
            return all > 1 && at > 0 ? " (" + at + " of " + all + ")" : "";
        } catch (RuntimeException e) {
            return "";
        }
    }

    /**
     * F-10 (Feed the Machine: nobody said whether the opponent chose "self" or "others"): what to tell the others about a choice
     * Forge doesn't announce, or null. Never for a card whose text says "secret", nor for "... unless you pay / discard": what
     * the player then does is seen, and they may still not do it.
     */
    static String chose(String who, String card, String mode, String oracle) {
        String o = String.valueOf(oracle).toLowerCase(Locale.ROOT);
        if (oracle == null || o.isBlank() || o.contains("secret") || o.contains("guess")) return null;
        String m = mode == null ? "" : mode.replace("CARDNAME", card).trim();
        if (m.isEmpty() || m.toLowerCase(Locale.ROOT).contains("unless")) return null;
        return card + ": " + who + " chose \"" + (m.endsWith(".") ? m.substring(0, m.length() - 1) : m) + "\".";
    }

    /** F-29: "Boggart Brute cannot be blocked with 1 creatures you've assigned", for the player to read (Forge's text is compared elsewhere). */
    static String refusedBlock(String error, forge.game.combat.Combat combat, Player defender) {
        if (error == null) return null;
        try {
            for (Card a : combat.getAttackers()) {
                String head = a.toString() + " cannot be blocked with ";
                if (!error.startsWith(head)) continue;
                int n = Integer.parseInt(error.substring(head.length()).replaceFirst("\\D.*$", ""));
                return refusedBlock(a.getName(), n, forge.game.combat.CombatUtil.getMinNumBlockersForAttacker(a, defender));
            }
        } catch (RuntimeException e) {
            // Forge's words
        }
        return error;
    }

    static String refusedBlock(String attacker, int chosen, int min) {
        return chosen < min ? attacker + " needs " + min + " or more blockers, not " + chosen : attacker + " can't be blocked by " + chosen + (chosen == 1 ? " creature" : " creatures");
    }

    // ---------------------------------------------------------------- dungeons (D55)

    /** A dungeon to choose, as option fields: its text and a card to show (no printed id: it isn't in the game yet). */
    static JsonObject dungeon(ICardFace f, int index) {
        JsonObject j = new JsonObject(), c = new JsonObject();
        String text = f.getOracleText() == null ? "" : f.getOracleText().replace("\\n", "\n").trim();
        c.addProperty("id", -1000 - index);
        c.addProperty("name", f.getName());
        c.addProperty("type", String.valueOf(f.getType()));
        c.addProperty("text", text);
        j.add("card", c);
        j.addProperty("text", text);
        return j;
    }

    // ---------------------------------------------------------------- damage (D17)

    /**
     * D17 (Hill Giant blocked by Craw Wurm and Grizzly Bears: Auto gave the Wurm all 3 and killed nothing): the blockers worth
     * the most together that this damage can kill (5 damage kills a 5/5 Dragon, not two 1/1 tokens), skipping what damage can't
     * destroy. What is left goes to a creature that is still alive: more does nothing to a dead one, and one that can't be
     * destroyed now may lose that later this turn. Only when the damage may be split freely and doesn't reach a defending
     * player; otherwise null (Forge's own split).
     */
    static int[] splitToKill(int[] lethal, boolean[] cantDie, int[] worth, int blockers, int damage) {
        long all = 0;
        for (int i = 0; i < blockers; i++) all += lethal[i];
        if (blockers < 2 || (blockers < lethal.length && damage >= all)) return null;
        List<Integer> can = new ArrayList<>();
        for (int i = 0; i < blockers; i++) if (!cantDie[i] && lethal[i] > 0) can.add(i);
        java.util.Set<Integer> die = new java.util.LinkedHashSet<>();
        if (can.size() <= 14) {
            long bestWorth = 0, bestCost = 0;
            int best = 0;
            for (int m = 1; m < 1 << can.size(); m++) {
                long w = 0, cost = 0;
                for (int k = 0; k < can.size(); k++) if ((m >> k & 1) == 1) { w += worth[can.get(k)]; cost += lethal[can.get(k)]; }
                if (cost <= damage && (w > bestWorth || w == bestWorth && cost < bestCost)) { best = m; bestWorth = w; bestCost = cost; }
            }
            for (int k = 0; k < can.size(); k++) if ((best >> k & 1) == 1) die.add(can.get(k));
        } else {   // a crowd: the most worth for each damage first
            can.sort((x, y) -> Long.compare((long) worth[y] * lethal[x], (long) worth[x] * lethal[y]));
            long left = damage;
            for (int i : can) if (lethal[i] <= left) { die.add(i); left -= lethal[i]; }
        }
        int[] a = new int[lethal.length];
        int left = damage, rest = -1;
        for (int i : die) { a[i] = lethal[i]; left -= lethal[i]; }
        for (int i : can) if (!die.contains(i) && (rest < 0 || worth[i] > worth[rest])) rest = i;
        for (int i = 0; rest < 0 && i < blockers; i++) if (cantDie[i]) rest = i;
        if (rest < 0) { rest = 0; for (int i = 1; i < blockers; i++) if (lethal[i] > lethal[rest]) rest = i; }
        a[rest] += left;
        return a;
    }

    // ---------------------------------------------------------------- replacement effects (D23, A33)

    /**
     * D23: a Siege you cast asked "in which order?" for choosing its protector and getting its defense counters, an order that
     * changes nothing. The one to apply first, or null (a real choice, or more than these two).
     */
    static ReplacementEffect noRealOrder(List<ReplacementEffect> list) {
        if (list == null || list.size() != 2) return null;
        ReplacementEffect a = list.get(0), b = list.get(1);
        if (a.getHostCard() == null || b.getHostCard() == null || a.getHostCard().getId() != b.getHostCard().getId()) return null;
        if (a.hasParam("BattleProtector") && ownDefense(b)) return a;
        if (b.hasParam("BattleProtector") && ownDefense(a)) return b;
        return null;
    }

    private static boolean ownDefense(ReplacementEffect r) {
        SpellAbility sa = r.ensureAbility();
        return sa != null && sa.getApi() == ApiType.PutCounter && "DEFENSE".equals(sa.getParam("CounterType")) && sa.getSubAbility() == null;
    }

    /** A33: you decide for a player you control (Mindslaver): less of their good things is better for you. */
    static boolean lessIsBetter(Player affected) {
        return affected != null && affected.isControlled() && affected.getControllingPlayer() != affected;
    }

    /**
     * A33: the counters these effects are about to change hurt, all of them. An effect can put +1/+1 counters and then -1/-1
     * ones: the event says which are being put now, the spell's text only which come first.
     */
    static boolean harmfulCounters(Game game, List<ReplacementEffect> possible) {
        boolean any = false;
        for (ReplacementEffect re : possible) {
            if (!(countersOf(re) instanceof java.util.Map<?, ?> by)) continue;
            for (Object kinds : by.values()) {
                if (!(kinds instanceof com.google.common.collect.Multiset<?> set)) continue;
                for (Object k : set.elementSet()) {
                    if (!(k instanceof CounterType t) || !harmful(t)) return false;
                    any = true;
                }
            }
        }
        return any || harmfulCounters(game);
    }

    /**
     * ReplaceAddCounter.getCounterMap (engine/patches), or null. Looked up by name: the bridge is compiled against the Forge jar
     * alone (Launcher.buildBridge), and that can be from before the patch.
     */
    private static Object countersOf(ReplacementEffect re) {
        if (!(re instanceof forge.game.replacement.ReplaceAddCounter)) return null;
        try {
            return re.getClass().getMethod("getCounterMap").invoke(re);
        } catch (ReflectiveOperationException e) {
            return null;   // the spell's text tells
        }
    }

    private static boolean harmful(CounterType t) {
        return t != null && (t.is(CounterEnumType.M1M1) || t.is(CounterEnumType.POISON) || t.is(CounterEnumType.RAD) || t.is(CounterEnumType.STUN));
    }

    /** The same, read from the resolving spell's text (counters a card enters with come without that event). */
    static boolean harmfulCounters(Game game) {
        try {
            SpellAbility sa = game.getStack().isResolving() ? game.getStack().getResolvingAbility() : null;
            for (SpellAbility x = sa; x != null; x = x.getSubAbility()) {
                if (!x.hasParam("CounterType")) continue;
                return harmful(CounterType.getType(x.getParam("CounterType")));
            }
        } catch (RuntimeException e) {
            // not known: as good for you
        }
        return false;
    }

    private static final Pattern PLUS = Pattern.compile("\\bplus (?:one|two|three|\\d+|an?(?: additional)?)\\b|\\bone more\\b|\\ban additional\\b");
    private static final Pattern TIMES = Pattern.compile("\\btwice\\b|\\bdoubles?\\b|\\btriples?\\b|\\bthree times\\b");

    /**
     * A33 / D82: 0 = not of this kind, 1 = "that many plus one", 2 = "twice that many". kind: "counter", "token", "gain" (life you
     * gain), "loss" (life you lose), "damage".
     */
    static int growth(String effect, String kind) {
        String t = effect == null ? "" : effect.toLowerCase(Locale.ROOT);
        boolean of = switch (kind) {
            case "gain" -> t.contains("life") && t.contains("gain") && !t.contains("lose");
            case "loss" -> t.contains("life") && t.contains("lose") && !t.contains("gain");
            case "token" -> t.contains("token") && !t.contains("counter");
            case "counter" -> t.contains("counter") && !t.contains("token");
            default -> t.contains("damage") && !t.contains("prevent");
        };
        if (!of) return 0;
        boolean plus = PLUS.matcher(t).find(), times = TIMES.matcher(t).find();
        return plus == times ? 0 : plus ? 1 : 2;
    }

    // ---------------------------------------------------------------- triggers (A35, D83)

    private static final Pattern MAKES_TOKENS = Pattern.compile("\\bcreates?\\b[^.]*\\btokens?\\b");
    private static final Pattern WHOLE_TEAM = Pattern.compile(
            "\\b(?:each|all)\\b[^.]*\\bcreatures?\\b[^.]*\\b(?:gets?|gains?|have|has)\\b|\\b(?:other )?(?:attacking )?creatures you control\\b[^.]*\\b(?:get|gain|have)\\b"
            + "|\\bcounters? on (?:each|all)\\b[^.]*\\bcreatures?\\b");

    static boolean makesTokens(String effect) { return MAKES_TOKENS.matcher(String.valueOf(effect).toLowerCase(Locale.ROOT)).find(); }

    static boolean wholeTeam(String effect) {
        String t = String.valueOf(effect).toLowerCase(Locale.ROOT);
        return !makesTokens(t) && !SHRINKS.matcher(t).find() && WHOLE_TEAM.matcher(t).find();
    }

    private static final Pattern SHRINKS = Pattern.compile("[-\u2212](?:\\d+|x)/|-1/-1 counter");

    /** "each other creature gets -1/-1" (Massacre Girl): before new tokens arrive, not after. */
    static boolean shrinksTeam(String effect) {
        String t = String.valueOf(effect).toLowerCase(Locale.ROOT);
        return !makesTokens(t) && SHRINKS.matcher(t).find() && WHOLE_TEAM.matcher(t).find();
    }

    private static final Pattern GAINS = Pattern.compile("(?<!opponents )(?<!opponents each )\\bgain\\b(?! control)[^.]*\\blife\\b|\\beach player gains\\b[^.]*\\blife\\b"),
        COSTS_LIFE = Pattern.compile("\\blose\\b[^.]*\\blife\\b|\\b(?:each|that) player loses\\b[^.]*\\blife\\b|\\bdamage to (?:you|each player)\\b"),
        DRAWS = Pattern.compile("\\bdraw\\b|\\beach player draws\\b"), WHEN = Pattern.compile("^(?:when|whenever|at)\\b[^,]*,");

    /**
     * 0.3.3 (J-23: at 1 life Auto put Phyrexian Arena before Fountain of Renewal, and you died): 0 = a trigger that gains you life,
     * 1 = one that also draws or costs life, 2 = no gain. Only what it does counts, not what sets it off ("Whenever you gain life").
     */
    static int lifeRank(String effect) {
        String t = does(effect);
        return !GAINS.matcher(t).find() || t.contains("can't gain") ? 2 : drawsOrCostsLife(effect) ? 1 : 0;
    }

    static boolean drawsOrCostsLife(String effect) { String t = does(effect); return DRAWS.matcher(t).find() || COSTS_LIFE.matcher(t).find(); }

    private static String does(String effect) { return WHEN.matcher(String.valueOf(effect).trim().toLowerCase(Locale.ROOT)).replaceFirst(""); }

    // ---------------------------------------------------------------- blocks (A116)

    /** "One of these must block Canopy Stalker if able: Grizzly Bears, Hill Giant." */
    static String oneMustBlock(String attacker, List<String> names, int need) {
        return (need > 1 ? need + " of these" : "One of these") + " must block " + attacker + " if able: " + String.join(", ", names) + ".";
    }

    static JsonArray ids(Collection<Card> cards) {
        JsonArray a = new JsonArray();
        for (Card c : cards) a.add(c.getId());
        return a;
    }
}
