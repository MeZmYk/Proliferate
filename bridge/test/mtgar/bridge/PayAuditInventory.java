// mtg-ar bridge tests (payability audit). GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;

import forge.card.CardStateName;
import forge.deck.Deck;
import forge.deck.DeckSection;
import forge.game.card.Card;
import forge.game.card.CardState;
import forge.game.cost.CostPart;
import forge.game.cost.CostPartMana;
import forge.game.cost.CostPayLife;
import forge.game.cost.CostRemoveCounter;
import forge.game.cost.CostSacrifice;
import forge.game.cost.CostTap;
import forge.game.cost.CostUntap;
import forge.game.replacement.ReplacementEffect;
import forge.game.replacement.ReplacementType;
import forge.game.spellability.AbilityManaPart;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.item.PaperCard;
import forge.model.FModel;

/**
 * Step 1 of the payability audit: every mana source in the 184 Commander precons plus the R15 sweep's top 5,000 cards,
 * each mana ability classified by shape. Writes inventory.json (counts per shape, examples) and inventory.tsv.
 */
final class PayAuditInventory {
    private PayAuditInventory() {}

    static void run(Path out, Map<String, String> opt) throws Exception {
        Set<String> precon = new TreeSet<>();
        File[] decks = new File(LiveGame.PRECONS).listFiles((d, f) -> f.toLowerCase(Locale.ROOT).endsWith(".dck"));
        int deckCount = 0;
        if (decks != null) for (File f : decks) {
            try {
                Deck d = forge.deck.io.DeckSerializer.fromFile(f);
                deckCount++;
                for (DeckSection s : List.of(DeckSection.Main, DeckSection.Commander)) if (d.has(s))
                    for (Map.Entry<PaperCard, Integer> e : d.get(s)) precon.add(e.getKey().getName());
            } catch (RuntimeException e) { System.out.println("deck error " + f + " " + e); }
        }
        // the R15 sweep's ranking (CardSweep.rankedCards: nonland cards, my-decks first, then Commander matrix + precons)
        Set<String> top = new LinkedHashSet<>();
        Path tmp = out.resolve("sweep-ranking");
        Files.createDirectories(tmp);
        for (String[] r : CardSweep.rankedCards(tmp)) {
            if (Integer.parseInt(r[0]) > 5000) break;
            top.add(r[1].replaceAll("#\\d+$", ""));
        }
        Set<String> all = new TreeSet<>(precon);
        all.addAll(top);
        Map<String, Integer> shapeCards = new TreeMap<>(), shapeCardsPrecon = new TreeMap<>(), shapeAbilities = new TreeMap<>();
        Map<String, List<String>> examples = new TreeMap<>();
        StringBuilder tsv = new StringBuilder("card\tinPrecons\tinTop5000\tability\tshapes\n");
        int sources = 0, sourcesPrecon = 0, abilities = 0, missing = 0;
        for (String n : all) {
            Card c = PayAudit.sample(n);
            if (c == null) { missing++; continue; }
            Set<String> cardShapes = new LinkedHashSet<>();
            List<String[]> abil = new ArrayList<>();
            for (CardStateName sn : c.getStates()) {
                CardState st = c.getState(sn);
                if (st == null) continue;
                boolean back = sn != CardStateName.Original;
                for (SpellAbility ma : st.getManaAbilities()) {
                    Set<String> sh = shapes(c, st, ma);
                    if (back) sh.add("on-back-face (MDFC/transform)");
                    abil.add(new String[] { ma.toUnsuppressedString(), String.join(", ", sh) });
                    cardShapes.addAll(sh);
                    for (String s : sh) shapeAbilities.merge(s, 1, Integer::sum);
                    abilities++;
                }
                for (String s : cardLevel(c, st)) cardShapes.add(s);
            }
            boolean isSource = !abil.isEmpty() || cardShapes.stream().anyMatch(s -> s.startsWith("doubler") || s.startsWith("land:"));
            if (!isSource) continue;
            if (abil.isEmpty() && cardShapes.stream().noneMatch(s -> s.startsWith("doubler"))) continue;   // a land with no mana ability we read
            sources++;
            if (precon.contains(n)) sourcesPrecon++;
            for (String s : cardShapes) {
                shapeCards.merge(s, 1, Integer::sum);
                if (precon.contains(n)) shapeCardsPrecon.merge(s, 1, Integer::sum);
                List<String> ex = examples.computeIfAbsent(s, k -> new ArrayList<>());
                if (ex.size() < 8) ex.add(n);
            }
            for (String[] a : abil) tsv.append(n).append('\t').append(precon.contains(n)).append('\t').append(top.contains(n)).append('\t')
                    .append(a[0].replace('\t', ' ').replace('\n', ' ')).append('\t').append(a[1]).append('\n');
            if (abil.isEmpty()) tsv.append(n).append('\t').append(precon.contains(n)).append('\t').append(top.contains(n)).append("\t-\t")
                    .append(String.join(", ", cardShapes)).append('\n');
        }
        JsonObject j = new JsonObject();
        j.addProperty("precons", deckCount);
        j.addProperty("uniquePreconCards", precon.size());
        j.addProperty("top5000", top.size());
        j.addProperty("cardsExamined", all.size());
        j.addProperty("notFound", missing);
        j.addProperty("manaSourceCards", sources);
        j.addProperty("manaSourceCardsInPrecons", sourcesPrecon);
        j.addProperty("manaAbilities", abilities);
        JsonObject per = new JsonObject();
        for (String s : shapeCards.keySet()) {
            JsonObject e = new JsonObject();
            e.addProperty("cards", shapeCards.get(s));
            e.addProperty("cardsInPrecons", shapeCardsPrecon.getOrDefault(s, 0));
            e.addProperty("abilities", shapeAbilities.getOrDefault(s, 0));
            e.addProperty("examples", String.join("; ", examples.get(s)));
            per.add(s, e);
        }
        j.add("shapes", per);
        Files.writeString(out.resolve("inventory.json"), new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(j), StandardCharsets.UTF_8);
        Files.writeString(out.resolve("inventory.tsv"), tsv, StandardCharsets.UTF_8);
        System.out.println(new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(j));
    }

    static Set<String> shapes(Card c, CardState st, SpellAbility ma) {
        Set<String> s = new LinkedHashSet<>();
        boolean tap = false, manaCost = false, life = false, sac = false, sacOther = false, counters = false, untap = false;
        if (ma.getPayCosts() != null) for (CostPart p : ma.getPayCosts().getCostParts()) {
            if (p instanceof CostTap) tap = true;
            else if (p instanceof CostUntap) untap = true;
            else if (p instanceof CostPartMana) manaCost = true;
            else if (p instanceof CostPayLife) life = true;
            else if (p instanceof CostSacrifice cs) { if (cs.payCostFromSource()) sac = true; else sacOther = true; }
            else if (p instanceof CostRemoveCounter) counters = true;
            else s.add("cost:" + p.getClass().getSimpleName());
        }
        int units = 0;
        boolean any = false, identity = false, combo = false, chosen = false, restricted = false, variable = false, special = false, colorless = false;
        Set<String> colours = new TreeSet<>();
        for (SpellAbility x = ma; x != null; x = x.getSubAbility()) {
            AbilityManaPart mp = x.getManaPart();
            if (x.getApi() == forge.game.ability.ApiType.DealDamage || x.getApi() == forge.game.ability.ApiType.LoseLife) life = true;
            if (mp == null) continue;
            String prod = mp.getOrigProduced();
            if (mp.isSpecialMana()) special = true;
            if (prod.contains("ColorIdentity")) identity = true;
            else if (mp.isAnyMana()) any = true;
            else if (mp.isComboMana()) combo = true;
            if (prod.contains("Chosen")) chosen = true;
            if ((mp.getManaRestrictions() != null && !mp.getManaRestrictions().isEmpty())) restricted = true;
            String amt = x.hasParam("Amount") ? x.getParam("Amount") : "1";
            int a;
            try { a = Integer.parseInt(amt); } catch (NumberFormatException e) { a = 1; variable = true; }
            int per = 0;
            if (mp.isAnyMana() || mp.isComboMana()) per = 1;
            else for (String t : prod.replace("Chosen", "X").trim().split(" ")) {
                if (t.isEmpty()) continue;
                if (t.chars().allMatch(Character::isDigit)) { per += Integer.parseInt(t); colorless = true; }
                else { per++; if (t.equals("C")) colorless = true; else colours.add(t); }
            }
            units += a * per;
        }
        if (manaCost) s.add(isFilter(ma) ? "costs-mana: filter/convert (Signet, filter land, Shadowmoor filter)" : "costs-mana: other");
        if (!manaCost && (tap || untap) && !sac && units == 1 && !variable) {
            if (any) s.add("free-tap: any colour");
            else if (identity) s.add("free-tap: commander colour identity");
            else if (combo) s.add("free-tap: one of several colours");
            else if (chosen) s.add("free-tap: chosen colour");
            else if (colorless) s.add("free-tap: colourless");
            else s.add("free-tap: one fixed colour");
        }
        if (units >= 2 || variable) s.add("makes 2+ mana");
        if (variable) s.add("board-dependent amount (Cradle, Coffers, Archdruid)");
        if (restricted) s.add("restricted mana (spend only..., Powerstone)");
        if (life) s.add("costs life / deals damage to you");
        if (sac) s.add("sacrifice itself (Treasure, Lotus Petal, Scion)");
        if (sacOther) s.add("sacrifice another permanent (Ashnod's Altar)");
        if (counters) s.add("remove counters");
        if (untap) s.add("untap symbol cost");
        if (!tap && !untap && !sac && !sacOther && !counters) s.add("no tap (repeatable)");
        if (special) s.add("special mana (converted/choice at resolution)");
        if (c.isCreature() && tap) s.add("creature with {T} (summoning sickness matters)");
        if (c.isSnow()) s.add("snow source");
        if (ma.getRestrictions() != null && ma.getRestrictions().getZone() == forge.game.zone.ZoneType.Hand) s.add("from hand (Spirit Guide)");
        if (ma.hasParam("ActivationLimit")) s.add("activation limit");
        if (ma.hasParam("IsPresent") || ma.hasParam("CheckSVar") || ma.hasParam("Condition") || ma.hasParam("ConditionPresent")) s.add("conditional ability (only if ...)");
        if (ma.hasParam("ActivationZone")) s.add("activation zone " + ma.getParam("ActivationZone"));
        return s;
    }

    static boolean isFilter(SpellAbility ma) {
        for (SpellAbility x = ma; x != null; x = x.getSubAbility()) if (x.getManaPart() != null) {
            String amt = x.hasParam("Amount") ? x.getParam("Amount") : "1";
            String prod = x.getManaPart().getOrigProduced();
            if (!amt.equals("1") || prod.trim().split(" ").length >= 2 || x.getManaPart().isComboMana()) return true;
        }
        return false;
    }

    static List<String> cardLevel(Card c, CardState st) {
        List<String> out = new ArrayList<>();
        for (ReplacementEffect re : st.getReplacementEffects())
            if (re.getMode() == ReplacementType.ProduceMana) out.add("doubler: replaces produced mana (Mana Reflection, Nyxbloom)");
        for (Trigger t : st.getTriggers()) {
            if (t.getMode() == TriggerType.TapsForMana) out.add("doubler: triggers when tapped for mana (Mirari's Wake, Wild Growth)");
            if (t.getMode() == TriggerType.ManaAdded) out.add("doubler: triggers when mana is added");
        }
        if (c.isLand()) {
            String text = String.valueOf(c.getRules() == null ? "" : c.getRules().getOracleText()).toLowerCase(Locale.ROOT);
            if (text.contains("enters tapped unless you control two or fewer other lands")) out.add("land: fast land");
            else if (text.contains("enters tapped unless you control a")) out.add("land: check land");
            else if (text.contains("enters tapped unless")) out.add("land: other conditional enters-tapped");
            else if (text.contains("enters tapped") || text.contains("enters the battlefield tapped")) out.add("land: enters tapped");
            if (c.isModal() || (c.getRules() != null && c.getRules().getOtherPart() != null)) out.add("land: modal double-faced / pathway");
        }
        return out;
    }
}
