// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import forge.card.CardRules;
import forge.model.FModel;

/**
 * R15 lab-advice (docs/QA-R14/review-lab-advice.md): Deck Lab's ROLE CLASSIFIER (RealCurve) measured against a staple
 * list of well-known Commander cards with their commonly agreed roles. Each line is "Name | primary | also-acceptable".
 * Roles: ramp, draw, removal (spot removal), wipe, counter, protection, tutor, recursion, finisher, land, and "other"
 * (a card that is none of these, e.g. a Fog or a plain creature: it must NOT pick up a wrong role).
 *
 * Measured: primary accuracy (the card's RealCurve main role, mapped to these words, equals the agreed primary) and,
 * per role, precision / recall of the full predicted set (main role + tags) against primary + also.
 */
final class LabAdviceTests {
    private LabAdviceTests() {}

    static final String STAPLES = String.join("\n",
        // ---- ramp
        "Sol Ring|ramp|", "Arcane Signet|ramp|", "Fellwar Stone|ramp|", "Mind Stone|ramp|draw", "Commander's Sphere|ramp|draw",
        "Thought Vessel|ramp|", "Talisman of Dominance|ramp|", "Dimir Signet|ramp|", "Llanowar Elves|ramp|", "Birds of Paradise|ramp|",
        "Elvish Mystic|ramp|", "Cultivate|ramp|", "Kodama's Reach|ramp|", "Rampant Growth|ramp|", "Farseek|ramp|", "Nature's Lore|ramp|",
        "Three Visits|ramp|", "Skyshroud Claim|ramp|", "Explosive Vegetation|ramp|", "Sakura-Tribe Elder|ramp|", "Wood Elves|ramp|",
        "Burgeoning|ramp|", "Smothering Tithe|ramp|", "Mana Vault|ramp|", "Chrome Mox|ramp|", "Lotus Petal|ramp|", "Dark Ritual|ramp|",
        "Wayfarer's Bauble|ramp|", "Burnished Hart|ramp|", "Solemn Simulacrum|ramp|draw", "Gilded Lotus|ramp|", "Everflowing Chalice|ramp|",
        "Exploration|ramp|", "Oracle of Mul Daya|ramp|draw", "Knight of the White Orchid|ramp|", "Wild Growth|ramp|", "Utopia Sprawl|ramp|",
        "Lotus Cobra|ramp|", "Jeska's Will|ramp|draw",
        // ---- card draw
        "Rhystic Study|draw|", "Mystic Remora|draw|", "Phyrexian Arena|draw|", "Sylvan Library|draw|", "Night's Whisper|draw|",
        "Sign in Blood|draw|", "Read the Bones|draw|", "Harmonize|draw|", "Brainstorm|draw|", "Ponder|draw|", "Preordain|draw|",
        "Fact or Fiction|draw|", "Painful Truths|draw|", "Skullclamp|draw|", "Beast Whisperer|draw|", "Guardian Project|draw|",
        "Esper Sentinel|draw|", "Mulldrifter|draw|", "Divination|draw|", "Windfall|draw|", "Wheel of Fortune|draw|", "Necropotence|draw|",
        "The One Ring|draw|protection", "Midnight Reaper|draw|", "Sensei's Divining Top|draw|", "Consecrated Sphinx|draw|finisher",
        "Return of the Wildspeaker|draw|finisher", "Faithless Looting|draw|", "Kindred Discovery|draw|", "Tome of Legends|draw|",
        // ---- spot removal
        "Swords to Plowshares|removal|", "Path to Exile|removal|", "Beast Within|removal|", "Chaos Warp|removal|", "Generous Gift|removal|",
        "Lightning Bolt|removal|", "Anguished Unmaking|removal|", "Assassin's Trophy|removal|", "Vindicate|removal|", "Despark|removal|",
        "Feed the Swarm|removal|", "Infernal Grasp|removal|", "Go for the Throat|removal|", "Doom Blade|removal|", "Hero's Downfall|removal|",
        "Rapid Hybridization|removal|", "Pongify|removal|", "Nature's Claim|removal|", "Krosan Grip|removal|", "Reclamation Sage|removal|",
        "Acidic Slime|removal|", "Ravenous Chupacabra|removal|", "Murderous Rider|removal|", "Oblivion Ring|removal|", "Banishing Light|removal|",
        "Darksteel Mutation|removal|", "Song of the Dryads|removal|", "Council's Judgment|removal|", "Mortify|removal|", "Putrefy|removal|",
        "Utter End|removal|", "Return to Dust|removal|", "Abrade|removal|", "Deadly Rollick|removal|", "Tragic Slip|removal|",
        "Imprisoned in the Moon|removal|", "Aura Shards|removal|", "Vandalblast|removal|wipe", "Pacifism|removal|",
        // ---- board wipes
        "Wrath of God|wipe|", "Damnation|wipe|", "Toxic Deluge|wipe|", "Blasphemous Act|wipe|", "Farewell|wipe|", "Austere Command|wipe|",
        "Cyclonic Rift|wipe|removal", "Evacuation|wipe|", "Vanquish the Horde|wipe|", "Merciless Eviction|wipe|", "Anger of the Gods|wipe|",
        "Massacre Wurm|wipe|finisher", "Sunfall|wipe|", "Depopulate|wipe|draw", "Crux of Fate|wipe|", "Black Sun's Zenith|wipe|",
        "Pernicious Deed|wipe|", "Hallowed Burial|wipe|", "In Garruk's Wake|wipe|", "Supreme Verdict|wipe|", "Storm's Wrath|wipe|",
        "Settle the Wreckage|wipe|", "Deafening Clarion|wipe|",
        // ---- counterspells
        "Counterspell|counter|", "Arcane Denial|counter|", "Negate|counter|", "Swan Song|counter|", "Mana Drain|counter|ramp",
        "Force of Will|counter|", "Fierce Guardianship|counter|", "An Offer You Can't Refuse|counter|", "Delay|counter|", "Dovin's Veto|counter|",
        "Mana Leak|counter|", "Dispel|counter|protection", "Pact of Negation|counter|", "Flusterstorm|counter|", "Memory Lapse|counter|",
        "Remand|counter|draw", "Stern Scolding|counter|", "Absorb|counter|", "Mystic Confluence|counter|draw,removal",
        // ---- protection
        "Lightning Greaves|protection|", "Swiftfoot Boots|protection|", "Heroic Intervention|protection|", "Teferi's Protection|protection|",
        "Flawless Maneuver|protection|", "Boros Charm|protection|", "Tamiyo's Safekeeping|protection|", "Blacksmith's Skill|protection|",
        "Snakeskin Veil|protection|", "Asceticism|protection|", "Mother of Runes|protection|", "Giver of Runes|protection|",
        "Deflecting Swat|protection|", "Darksteel Plate|protection|", "Whispersilk Cloak|protection|", "Rootborn Defenses|protection|",
        "Clever Concealment|protection|", "Akroma's Will|protection|finisher", "Ranger's Guile|protection|", "Selfless Spirit|protection|",
        "Dauntless Bodyguard|protection|", "Grand Abolisher|protection|", "Veil of Summer|protection|counter,draw", "Loran's Escape|protection|",
        // ---- tutors
        "Demonic Tutor|tutor|", "Vampiric Tutor|tutor|", "Enlightened Tutor|tutor|", "Worldly Tutor|tutor|", "Mystical Tutor|tutor|",
        "Diabolic Intent|tutor|", "Gamble|tutor|", "Imperial Seal|tutor|", "Idyllic Tutor|tutor|", "Fabricate|tutor|", "Eladamri's Call|tutor|",
        "Chord of Calling|tutor|", "Green Sun's Zenith|tutor|", "Finale of Devastation|tutor|finisher", "Natural Order|tutor|",
        "Survival of the Fittest|tutor|", "Steelshaper's Gift|tutor|", "Stoneforge Mystic|tutor|", "Recruiter of the Guard|tutor|",
        "Goblin Matron|tutor|", "Diabolic Tutor|tutor|", "Personal Tutor|tutor|", "Demonic Consultation|tutor|", "Entomb|tutor|recursion",
        "Gifts Ungiven|tutor|", "Intuition|tutor|",
        // ---- recursion
        "Eternal Witness|recursion|", "Regrowth|recursion|", "Reanimate|recursion|", "Animate Dead|recursion|", "Necromancy|recursion|",
        "Living Death|recursion|wipe", "Sun Titan|recursion|finisher", "Unearth|recursion|", "Raise Dead|recursion|", "Ramunap Excavator|recursion|ramp",
        "Crucible of Worlds|recursion|ramp", "Sevinne's Reclamation|recursion|", "Timeless Witness|recursion|", "Archaeomancer|recursion|",
        "Phyrexian Reclamation|recursion|", "Victimize|recursion|", "Dread Return|recursion|", "Underworld Breach|recursion|",
        "Seasons Past|recursion|", "Restock|recursion|", "Mimic Vat|recursion|removal", "Meren of Clan Nel Toth|recursion|", "Muldrotha, the Gravetide|recursion|",
        "Karmic Guide|recursion|", "Reveillark|recursion|",
        // ---- finishers
        "Craterhoof Behemoth|finisher|", "Torment of Hailfire|finisher|", "Exsanguinate|finisher|", "Approach of the Second Sun|finisher|",
        "Thassa's Oracle|finisher|draw", "Laboratory Maniac|finisher|", "Triumph of the Hordes|finisher|", "Overwhelming Stampede|finisher|",
        "Insurrection|finisher|", "Expropriate|finisher|", "Time Warp|finisher|", "Aetherflux Reservoir|finisher|", "Ulamog, the Infinite Gyre|finisher|",
        "Blightsteel Colossus|finisher|", "Avenger of Zendikar|finisher|", "End-Raze Forerunners|finisher|", "Moonshaker Cavalry|finisher|",
        "Revel in Riches|finisher|", "Felidar Sovereign|finisher|", "Debt to the Deathless|finisher|",
        // ---- lands
        "Command Tower|land|", "Exotic Orchard|land|", "Reliquary Tower|land|", "Bojuka Bog|land|", "Strip Mine|land|", "Cabal Coffers|land|",
        "Path of Ancestry|land|", "Rogue's Passage|land|", "Gaea's Cradle|land|", "Ancient Tomb|land|", "Field of the Dead|land|",
        // ---- none of the roles: must not pick one up (Fog effects are not "protection" in deck-building talk)
        "Fog|other|", "Holy Day|other|", "Moment's Peace|other|", "Grizzly Bears|other|", "Rancor|other|", "Impact Tremors|other|",
        "Sword of Feast and Famine|other|", "Sword of Fire and Ice|other|removal,draw", "Doubling Season|other|", "Anointed Procession|other|",
        "Panharmonicon|other|", "Cathars' Crusade|other|", "Shalai, Voice of Plenty|other|protection",
        // ---- R15 lab-polish: pillow-fort / attack taxes protect YOU ("defence"); cards that read as the wrong role in cuts and adds
        "Sphere of Safety|defence|", "Collective Restraint|defence|", "Windborn Muse|defence|",
        "Baird, Steward of Argive|defence|", "Norn's Annex|defence|",
        "Synthetic Destiny|other|", "Day of the Dragons|other|", "Sapling Nursery|other|protection", "Maralen of the Mornsong|other|",
        "Manipulate Fate|draw|", "Search for Glory|tutor|");

    /**
     * A second, HELD-OUT list written after the classifier fixes and never tuned against: it checks that the fixes are
     * patterns, not a memorised list.
     */
    static final String HELD_OUT = String.join("\n",
        "Talisman of Progress|ramp|", "Orzhov Signet|ramp|", "Coalition Relic|ramp|", "Circuitous Route|ramp|", "Harrow|ramp|",
        "Search for Tomorrow|ramp|", "Springbloom Druid|ramp|", "Fyndhorn Elves|ramp|", "Avacyn's Pilgrim|ramp|", "Azusa, Lost but Seeking|ramp|",
        "Dryad of the Ilysian Grove|ramp|", "Migration Path|ramp|", "Hedron Archive|ramp|draw", "Worn Powerstone|ramp|",
        "Deep Analysis|draw|", "Opt|draw|", "Frantic Search|draw|ramp", "Treasure Cruise|draw|", "Dig Through Time|draw|", "Ancient Craving|draw|",
        "Toski, Bearer of Secrets|draw|", "Ohran Frostfang|draw|", "Elvish Visionary|draw|", "Coastal Piracy|draw|", "Bident of Thassa|draw|",
        "Dark Confidant|draw|", "Tymna the Weaver|draw|", "Black Market Connections|draw|ramp", "Mask of Memory|draw|", "Thrasios, Triton Hero|draw|ramp",
        "Big Score|draw|ramp",
        "Terminate|removal|", "Dreadbore|removal|", "Fatal Push|removal|", "Prismatic Ending|removal|", "Shriekmaw|removal|", "Skyclave Apparition|removal|",
        "Journey to Nowhere|removal|", "Detention Sphere|removal|", "Vraska's Contempt|removal|", "Snuff Out|removal|", "Cast Down|removal|",
        "Fire Covenant|removal|", "Thrashing Brontodon|removal|", "Manglehorn|removal|", "Stroke of Midnight|removal|", "Lethal Scheme|removal|",
        "Eaten by Piranhas|removal|", "Kenrith's Transformation|removal|draw",
        "Damn|wipe|removal", "Doomskar|wipe|", "Kindred Dominance|wipe|", "Decree of Pain|wipe|draw", "Fumigate|wipe|", "Hour of Revelation|wipe|",
        "Languish|wipe|", "Extinction Event|wipe|", "Shadows' Verdict|wipe|", "Organic Extinction|wipe|", "Nevinyrral's Disk|wipe|", "Oblivion Stone|wipe|",
        "Bane of Progress|wipe|",
        "Mystic Snake|counter|", "Counterflux|counter|", "Essence Scatter|counter|", "Disallow|counter|", "Muddle the Mixture|counter|tutor",
        "Spell Pierce|counter|", "Miscalculation|counter|", "Siren Stormtamer|counter|protection", "Cryptic Command|counter|draw,removal",
        "Glen Elendra Archmage|counter|", "Voidslime|counter|",
        "Blossoming Defense|protection|", "Gods Willing|protection|", "Mithril Coat|protection|", "Benevolent Bodyguard|protection|",
        "Leyline of Sanctity|protection|", "Unbreakable Formation|protection|", "Tyvar's Stand|protection|", "Make a Stand|protection|",
        "Apostle's Blessing|protection|",
        "Wishclaw Talisman|tutor|", "Scheming Symmetry|tutor|", "Merchant Scroll|tutor|", "Spellseeker|tutor|", "Trophy Mage|tutor|", "Tribute Mage|tutor|",
        "Rune-Scarred Demon|tutor|finisher", "Tooth and Nail|tutor|finisher", "Birthing Pod|tutor|", "Neoform|tutor|", "Eldritch Evolution|tutor|",
        "Ranger-Captain of Eos|tutor|", "Final Parting|tutor|",
        "Gravedigger|recursion|", "Mnemonic Wall|recursion|", "Nature's Spiral|recursion|", "Disentomb|recursion|", "Exhume|recursion|", "Persist|recursion|",
        "Unburial Rites|recursion|", "Beacon of Unrest|recursion|", "Lurrus of the Dream-Den|recursion|", "Emeria Shepherd|recursion|",
        "Rise from the Grave|recursion|", "Golgari Findbroker|recursion|",
        "Pathbreaker Ibex|finisher|", "Beastmaster Ascension|finisher|", "Mirror Entity|finisher|", "Coat of Arms|finisher|", "Sanguine Bond|finisher|",
        "Exquisite Blood|finisher|", "Mob Rule|finisher|", "Jace, Wielder of Mysteries|finisher|draw", "Kozilek, Butcher of Truth|finisher|draw", "Ghalta, Primal Hunger|finisher|",
        "Hall of Heliod's Generosity|land|", "Kessig Wolf Run|land|", "War Room|land|",
        "Phyrexian Altar|other|ramp", "Ashnod's Altar|other|ramp", "Goblin Bombardment|other|removal", "Zulaport Cutthroat|other|", "Blood Artist|other|",
        "Parallel Lives|other|", "Hardened Scales|other|", "Giant Growth|other|", "Ghostly Prison|defence|", "Propaganda|defence|", "Rest in Peace|other|",
        "Glorious Anthem|other|", "Intangible Virtue|other|", "Sword of Body and Mind|other|draw", "Bloodghast|other|", "Dense Foliage|other|", "Inspiring Call|draw|protection");

    static final List<String> ROLE_WORDS = List.of("ramp", "draw", "removal", "wipe", "counter", "protection", "tutor", "recursion", "finisher", "land", "defence");

    /** Every role word a card's estimate carries (main role + tags). */
    static Set<String> predicted(RealCurve.Info i) {
        Set<String> s = new LinkedHashSet<>();
        String r = i.role();
        if (r.equals(RealCurve.LAND)) s.add("land");
        if (r.equals(RealCurve.RAMP) || i.tags().contains("ramp")) s.add("ramp");
        if (r.equals(RealCurve.DRAW) || i.tags().contains("draw")) s.add("draw");
        if (r.equals(RealCurve.TUTOR) || i.tags().contains("tutor")) s.add("tutor");
        if (r.equals(RealCurve.WIPE) || i.tags().contains("wipe")) s.add("wipe");
        if (i.tags().contains("removal")) s.add("removal");
        if (i.tags().contains("counter")) s.add("counter");
        if (i.tags().contains("protection")) s.add("protection");
        if (i.tags().contains("recursion")) s.add("recursion");
        if (i.tags().contains("defence")) s.add("defence");   // R15 lab-polish
        if (r.equals(RealCurve.WINCON)) s.add("finisher");
        return s;
    }

    /** The main role in these words. */
    static String primary(RealCurve.Info i) {
        return switch (i.role()) {
            case RealCurve.LAND -> "land";
            case RealCurve.RAMP -> "ramp";
            case RealCurve.DRAW -> "draw";
            case RealCurve.TUTOR -> "tutor";
            case RealCurve.WIPE -> "wipe";
            case RealCurve.WINCON -> "finisher";
            case RealCurve.REACTIVE -> i.tags().contains("counter") ? "counter" : i.tags().contains("removal") ? "removal"
                    : i.tags().contains("protection") ? "protection" : "other";
            default -> i.tags().contains("protection") ? "protection" : i.tags().contains("defence") ? "defence" : i.tags().contains("recursion") ? "recursion" : "other";
        };
    }

    record Result(int cards, int primaryHits, int lenientHits, Map<String, int[]> perRole, List<String> misses, List<String> missing) {
        double accuracy() { return cards == 0 ? 0 : 100.0 * primaryHits / cards; }
        /** The main role is the agreed one OR one of its agreed other roles (Sun Titan read as a finisher). */
        double lenient() { return cards == 0 ? 0 : 100.0 * lenientHits / cards; }
        /** {true positives, false positives, false negatives} -> precision. */
        double precision(String role) { int[] a = perRole.get(role); return a[0] + a[1] == 0 ? 100 : 100.0 * a[0] / (a[0] + a[1]); }
        double recall(String role) { int[] a = perRole.get(role); return a[0] + a[2] == 0 ? 100 : 100.0 * a[0] / (a[0] + a[2]); }
    }

    static Result measure() { return measure(STAPLES); }

    static Result measure(String list) {
        RealCurve.clearCache();
        int cards = 0, hits = 0, lenient = 0;
        Map<String, int[]> per = new LinkedHashMap<>();
        for (String r : ROLE_WORDS) per.put(r, new int[3]);
        List<String> misses = new ArrayList<>(), missing = new ArrayList<>();
        for (String line : list.split("\n")) {
            String[] p = line.split("\\|", -1);
            String name = p[0].trim(), want = p[1].trim();
            Set<String> ok = new LinkedHashSet<>();
            if (!want.equals("other")) ok.add(want);
            for (String a : p[2].split(",")) if (!a.isBlank()) ok.add(a.trim());
            var pc = FModel.getMagicDb().getCommonCards().getCard(name);
            if (pc == null) { missing.add(name); continue; }
            CardRules rules = pc.getRules();
            RealCurve.Info i = RealCurve.of(rules);
            cards++;
            String got = primary(i);
            Set<String> pred = predicted(i);
            boolean hit = got.equals(want);
            if (hit) hits++;
            if (hit || ok.contains(got)) lenient++;
            for (String r : ROLE_WORDS) {
                boolean inPred = pred.contains(r), inWant = r.equals(want), allowed = ok.contains(r);
                if (inPred && allowed) per.get(r)[0]++;
                else if (inPred) per.get(r)[1]++;
                if (inWant && !inPred) per.get(r)[2]++;
            }
            Set<String> wrong = new LinkedHashSet<>(pred);
            wrong.removeAll(ok);
            if (!hit || !wrong.isEmpty()) misses.add(name + ": agreed " + want + (p[2].isBlank() ? "" : " (+" + p[2] + ")") + ", got " + got + " " + pred
                    + (wrong.isEmpty() ? "" : " wrong " + wrong) + " [" + i.role() + " " + i.tags() + "]");
        }
        return new Result(cards, hits, lenient, per, misses, missing);
    }

    static String report(Result r) {
        StringBuilder sb = new StringBuilder(String.format(Locale.ROOT, "  %d cards, main role right on %d (%.1f%%); main role one of its agreed roles on %d (%.1f%%)%n", r.cards(), r.primaryHits(), r.accuracy(), r.lenientHits(), r.lenient()));
        for (String role : ROLE_WORDS) {
            int[] a = r.perRole().get(role);
            sb.append(String.format(Locale.ROOT, "    %-10s precision %5.1f%%  recall %5.1f%%  (tp %d, fp %d, fn %d)%n", role, r.precision(role), r.recall(role), a[0], a[1], a[2]));
        }
        for (String m : r.misses()) sb.append("    miss: ").append(m).append('\n');
        if (!r.missing().isEmpty()) sb.append("    not in Forge's database: ").append(r.missing()).append('\n');
        return sb.toString();
    }

    /** The staple list as a regression test (thresholds set from the R15 run; see the report for before / after). */
    static void staples() throws Exception {
        Result r = measure();
        System.out.println("  STAPLES (the list the fixes were measured on):");
        System.out.print(report(r));
        Result h = measure(HELD_OUT);
        System.out.println("  HELD-OUT (written after the fixes, never tuned on):");
        System.out.print(report(h));
        LiveTests.check(r.missing().isEmpty() && h.missing().isEmpty(), "every staple is in Forge's database: " + r.missing() + h.missing());
        LiveTests.check(r.cards() >= 150, "about 150 staples measured: " + r.cards());
        // R15: before the fixes 71.0% (staples); after 93%+. Guard the patterns, with a little room for Forge script changes.
        LiveTests.check(r.accuracy() >= 90, "staples: main role right on 90%+: " + r.accuracy());
        LiveTests.check(h.accuracy() >= 80, "held-out: main role right on 80%+: " + h.accuracy());
        for (String role : List.of("protection", "ramp", "draw", "removal", "wipe", "counter")) {
            LiveTests.check(r.precision(role) >= 90, "staples: " + role + " precision 90%+: " + r.precision(role));
        }
        // the patterns behind the first audit's weak tags (L17): Fog effects and colour-protection Swords are not protection
        for (String n : List.of("Fog", "Holy Day", "Moment's Peace", "Sword of Feast and Famine", "Sword of Fire and Ice")) {
            LiveTests.check(!RealCurveTests.info(n).tags().contains("protection"), n + " is not tagged protection");
        }
        // the price of removal is not your ramp or card draw (Path to Exile, Assassin's Trophy, Chaos Warp, An Offer...)
        for (String n : List.of("Path to Exile", "Assassin's Trophy", "Settle the Wreckage", "An Offer You Can't Refuse")) {
            LiveTests.check(!RealCurveTests.info(n).tags().contains("ramp"), n + " does not ramp you");
        }
        LiveTests.check(!RealCurveTests.info("Chaos Warp").tags().contains("draw"), "Chaos Warp does not draw you a card");
        LiveTests.check(!RealCurveTests.info("Pact of Negation").role().equals(RealCurve.WINCON), "Pact of Negation's 'you lose the game' is not a win condition");
        LiveTests.check(RealCurveTests.info("Ravenous Chupacabra").interaction() && RealCurveTests.info("Ravenous Chupacabra").proactivePermanent(),
                "Ravenous Chupacabra counts as removal and is still a board play");
        LiveTests.check(!RealCurveTests.info("Giant Growth").interaction() && !RealCurveTests.info("Fog").interaction(), "a pump spell or a Fog is not removal / interaction");
    }

    // ------------------------------------------------------------------ R15 lab-advice: the Optimize advice

    static forge.deck.Deck preconDeck(String name) throws Exception {
        if (CurveStats.appDir == null) CurveStats.appDir = LiveTests.bridge.resolve("web").resolve("app");
        java.io.File pf = LiveGame.precon(name);
        forge.deck.Deck deck = forge.deck.io.DeckSerializer.fromFile(pf);
        deck.setName(pf.getName().replaceFirst("\\.dck$", ""));
        return deck;
    }

    /** The inferred style follows the commander (patterns that misfired in R15: blink, reanimator, oracle line breaks). */
    static void styles() throws Exception {
        String[][] cases = {
            { "Swell the Host", "counters" },          // Ezuri, Claw of Progress read as Blink ("whenever ... enters")
            { "Nature's Vengeance", "landfall" },      // Lord Windgrace read as Reanimator (LAND cards from the graveyard, "discard")
            { "Subjective Reality", "blink" },         // Aminatou: her ETB creatures were missed (literal "\n" before "When")
            { "Plunder the Graves [C15]", "aristocrats" },   // Meren: aristocrats, with reanimator offered
            { "Mystic Intellect", "spellslinger" },    // Sevinne
            { "Vampiric Bloodlust", "tribal" },        // Edgar Markov
        };
        for (String[] c : cases) {
            JsonObjectLike o = new JsonObjectLike(Optimizer.optimize(preconDeck(c[0]), OptimizerTests.data(), null));
            System.out.println("  " + c[0] + ": " + o.style() + " | offered " + o.offered());
            LiveTests.check(o.styleId().equals(c[1]), c[0] + " plays " + c[1] + ": " + o.style());
        }
        JsonObjectLike meren = new JsonObjectLike(Optimizer.optimize(preconDeck("Plunder the Graves [C15]"), OptimizerTests.data(), null));
        LiveTests.check(meren.offered().contains("reanimator"), "Meren is offered Reanimator: " + meren.offered());
        LiveTests.check(!Optimizer.oracle(RealCurveTests.rules("Mulldrifter")).contains("\\n"), "oracle text has real line breaks");
        // Crop Rotation's "sacrifice a land" is not an aristocrats card
        OptimizerStyles.Style ar = OptimizerStyles.byId("aristocrats");
        LiveTests.check(!ar.card().matcher(OptimizerStyles.hay(RealCurveTests.rules("Crop Rotation"))).find(), "Crop Rotation is not on plan for Aristocrats");
        LiveTests.check(ar.card().matcher(OptimizerStyles.hay(RealCurveTests.rules("Viscera Seer"))).find(), "Viscera Seer is on plan for Aristocrats");
    }

    /** Ladder steps up: a transparent cut for each add (R14: 1,250 steps said "you choose the cut"); narrow tutors need targets. */
    static void ladder() throws Exception {
        int adds = 0, yours = 0;
        StringBuilder us = new StringBuilder("  usual share:");
        for (String n : List.of("Sol Ring", "Arcane Signet", "Swords to Plowshares", "Cultivate", "Beast Within", "Lightning Greaves", "Counterspell", "Heroic Intervention", "Kodama's Reach", "Path to Exile"))
            us.append(' ').append(n).append(' ').append(Math.round(100 * OptimizerPool.usual(n))).append('%');
        System.out.println(us);
        for (String name : List.of("Mystic Intellect", "Enduring Enchantments", "Virtue and Valor", "Witherbloom Pestilence")) {
            forge.deck.Deck deck = preconDeck(name);
            com.google.gson.JsonObject p = OptimizerPlan.plan(deck, OptimizerTests.data(), null, null, null);
            for (com.google.gson.JsonElement se : p.getAsJsonArray("ladder")) {
                com.google.gson.JsonObject st = se.getAsJsonObject();
                if (!st.get("direction").getAsString().equals("up")) continue;
                int a = 0, c = 0, y = 0;
                for (com.google.gson.JsonElement ie : st.getAsJsonArray("items")) {
                    com.google.gson.JsonObject i = ie.getAsJsonObject();
                    String n = i.get("name").getAsString();
                    if (i.get("action").getAsString().equals("add")) {
                        a++;
                        if (i.has("cutYourself")) y++;
                        LiveTests.check(!(name.equals("Mystic Intellect") && List.of("Steelshaper's Gift", "Open the Armory", "Fighter Class").contains(n)),
                                name + ": no Equipment / Aura tutor for a deck without them: " + n);
                    } else {
                        c++;
                        LiveTests.check(!n.startsWith("Sevinne") && !i.get("role").getAsString().equals("land"), name + ": never the commander or a land: " + n);
                    }
                }
                System.out.println("  " + name + " B" + st.get("bracket") + ": adds " + a + ", cuts " + c + ", you choose " + y);
                LiveTests.check(st.get("bracket").getAsInt() > 3 || y == 0, name + ": a Bracket 3 step always names its cuts");
                LiveTests.check(a == c + y, name + " B" + st.get("bracket") + ": adds " + a + " = cuts " + c + " + you choose " + y);
                adds += a;
                yours += y;
            }
        }
        System.out.println("  up-step adds " + adds + ", 'you choose the cut' " + yours);
        // R14 code on these four precons: 69 of 90 adds said "you choose the cut"; R15: about 22, all in Bracket 4-5 steps of
        // decks that are almost all plan / commander engine / staples (auras, enchantments)
        LiveTests.check(yours * 3 <= adds, "'you choose the cut' is the exception (at most 1 in 3 adds, all in cEDH-size steps): " + yours + " of " + adds);
        // a down goal: Game Changer LANDS the rules ask to cut (Brackets 2026-12: fast-mana lands at Bracket 3) go out for a basic land
        String cedh = "// Commander\n1 Kinnan, Bonder Prodigy\n\n// Mainboard\n" + String.join("\n", "1 Sol Ring", "1 Mana Vault", "1 Chrome Mox", "1 Mox Diamond",
                "1 Grim Monolith", "1 Basalt Monolith", "1 Thassa's Oracle", "1 Demonic Consultation", "1 Mystical Tutor", "1 Vampiric Tutor", "1 Demonic Tutor",
                "1 Worldly Tutor", "1 Enlightened Tutor", "1 Imperial Seal", "1 Gamble", "1 Force of Will", "1 Fierce Guardianship", "1 Rhystic Study",
                "1 Cyclonic Rift", "1 Survival of the Fittest", "1 Natural Order", "1 Intuition", "1 Gifts Ungiven", "1 Seedborn Muse", "1 Ancient Tomb",
                "1 Gaea's Cradle", "1 Birds of Paradise", "1 Llanowar Elves", "1 Isochron Scepter", "1 Dramatic Reversal", "1 Tainted Pact", "34 Island", "34 Forest") + "\n";
        com.google.gson.JsonObject req = new com.google.gson.JsonObject();
        req.addProperty("text", cedh);
        req.addProperty("name", "cedh-like");
        DeckImport.Result dr = TesterServer.parsePasted(req, true);
        forge.deck.Deck cd = dr.deck() != null ? dr.deck() : dr.parsed();
        com.google.gson.JsonObject p3 = OptimizerPlan.plan(cd, OptimizerTests.data(), null, 3, null);
        int after3 = p3.getAsJsonObject("after").getAsJsonObject("bracket").get("bracket").getAsInt();
        System.out.println("  cEDH-like list, goal 3: after " + p3.getAsJsonObject("after").get("bracket") + (p3.has("note") ? " | " + p3.get("note") : ""));
        LiveTests.check(after3 <= 3, "a cEDH-like list with two Game Changer lands reaches Bracket 3 in one plan: " + after3);
        com.google.gson.JsonObject p4 = OptimizerPlan.plan(cd, OptimizerTests.data(), null, 4, null);
        int after4 = p4.getAsJsonObject("after").getAsJsonObject("bracket").get("bracket").getAsInt();
        // Brackets 2026-12: Bracket 4 = at most six Game Changers, at most three of them Permanent Fast Mana (combos are fine)
        LiveTests.check(after4 == 4, "the cEDH-like list steps down to Bracket 4 by cutting Game Changers and fast mana: " + after4 + " " + p4.get("cuts"));
        LiveTests.check(p4.getAsJsonObject("after").getAsJsonObject("bracket").get("fastMana").getAsInt() <= 3, "Bracket 4 goal: at most three fast mana after: " + p4.getAsJsonObject("after").get("bracket"));

        // the commander's engine (cards sharing a mechanic in its text) is never cut, whatever style is chosen
        String irulan = "// Commander\n1 Princess Irulan Corrino\n\n// Mainboard\n" + String.join("\n", "1 Psychosis Crawler", "1 Fate Unraveler",
                "1 Queza, Augur of Agonies", "1 Underworld Dreams", "1 Sol Ring", "1 Arcane Signet", "1 Counterspell", "1 Swords to Plowshares",
                "1 Lightning Greaves", "1 Mithril Coat", "1 Sting, the Glinting Dagger", "1 Gixian Puppeteer", "1 Ob Nixilis, the Hate-Twisted",
                "1 Windfall", "1 Mind Over Matter", "30 Plains", "28 Island", "26 Swamp") + "\n";
        com.google.gson.JsonObject ir = new com.google.gson.JsonObject();
        ir.addProperty("text", irulan);
        ir.addProperty("name", "irulan-test");
        DeckImport.Result irr = TesterServer.parsePasted(ir, true);
        forge.deck.Deck id = irr.deck() != null ? irr.deck() : irr.parsed();
        for (String style : java.util.Arrays.asList(null, "control", "burn")) {
            com.google.gson.JsonObject pi = OptimizerPlan.plan(id, OptimizerTests.data(), style, 4, null);
            List<String> cutNames = new ArrayList<>();
            for (com.google.gson.JsonElement e : pi.getAsJsonArray("cuts")) cutNames.add(e.getAsJsonObject().get("name").getAsString());
            for (com.google.gson.JsonElement se : pi.getAsJsonArray("ladder"))
                for (com.google.gson.JsonElement ie : se.getAsJsonObject().getAsJsonArray("items"))
                    if (ie.getAsJsonObject().get("action").getAsString().equals("cut")) cutNames.add(ie.getAsJsonObject().get("name").getAsString());
            System.out.println("  Irulan (" + style + ") cuts " + cutNames);
            for (String n : List.of("Psychosis Crawler", "Fate Unraveler", "Queza, Augur of Agonies", "Underworld Dreams"))
                LiveTests.check(!cutNames.contains(n), "Irulan's engine card " + n + " is never cut (style " + style + ")");
            LiveTests.check(!cutNames.contains("Sol Ring") && !cutNames.contains("Arcane Signet"), "format staples are never cut to make room: " + cutNames);
        }

        // wording: "1 protection card", "3 board wipes"
        LiveTests.check(OptimizerPlan.countWords("protection", 1).equals("1 protection card") && OptimizerPlan.countWords("wipes", 3).equals("3 board wipes"), "count wording");
        // tied quartiles take the higher mark (precon wipes 3 / 3 / 4: the median deck reads 70, not 50)
        LiveTests.check(Optimizer.anchored(3, new double[] { 3, 3, 4 }) == 70 && Optimizer.anchored(0, new double[] { 3, 3, 4 }) == 0
                && Optimizer.anchored(1.5, new double[] { 3, 3, 4 }) == 25 && Optimizer.anchored(4, new double[] { 2, 3, 4 }) == 90, "anchored: ties and the usual anchors");
    }

    // ------------------------------------------------------------------ R15 lab-polish: every sentence of the advice

    /** The 17 review decks of review-lab-advice.md section 3 (precons; the owner's two files come from LAB_POLISH_DECKS). */
    static final List<String> REVIEW_PRECONS = List.of("Seize Control [C15]", "Token Triumph [SCD]", "Virtue and Valor [WOC]",
            "Witherbloom Pestilence [SOC]", "Swell the Host [C15]", "Plunder the Graves [C15]", "Nature's Vengeance [C18]",
            "Urza's Iron Alliance [BRC]", "Enduring Enchantments [CMM]", "Subjective Reality [C18]", "Vampiric Bloodlust [C17]",
            "Mystic Intellect [C19]", "Stalwart Unity [C16]");
    /** More precons, so about 30 decks of different archetypes are scanned. */
    static final List<String> MORE_PRECONS = List.of("Evasive Maneuvers [C13]", "Breed Lethality [C16]", "Power Hungry [C13]",
            "Draconic Domination [C17]", "Heavenly Inferno [COM]", "Invent Superiority [C16]", "Eternal Bargain [C13]", "Political Puppets [COM]",
            "Tramplesaurus Rex [FDC]", "Merciless Rage [C19]", "Peer Through Time [C14]", "Adaptive Enchantment [C18]", "Open Hostility [C16]");

    static final String STAX_LIST = String.join("\n", "Sol Ring", "Arcane Signet", "Thalia, Guardian of Thraben", "Rule of Law", "Archon of Emeria",
            "Sphere of Resistance", "Thorn of Amethyst", "Ghostly Prison", "Propaganda", "Smothering Tithe", "Rhystic Study", "Counterspell",
            "Swords to Plowshares", "Path to Exile", "Esper Sentinel", "Drannith Magistrate", "Aven Mindcensor", "Spirit of the Labyrinth",
            "Narset, Parter of Veils", "Lavinia, Azorius Renegade", "Teferi, Time Raveler", "Grand Abolisher", "Mana Leak", "Wrath of God",
            "Supreme Verdict", "Talisman of Progress", "Azorius Signet", "Mind Stone", "Fellwar Stone", "Brainstorm", "Ponder", "Mystic Remora",
            "Windborn Muse", "Baird, Steward of Argive", "Kataki, War's Wage", "Linvala, Keeper of Silence", "Hushbringer", "Torpor Orb",
            "Stony Silence", "Damping Sphere", "Winter Orb", "Static Orb", "Armageddon", "Elspeth, Sun's Champion", "Approach of the Second Sun",
            "Dovin's Veto", "Arcane Denial", "Swan Song", "Cyclonic Rift", "Teferi's Protection", "Lightning Greaves", "Fact or Fiction",
            "Dig Through Time", "Sun Titan", "Reveillark", "Archaeomancer", "Mulldrifter", "Wall of Omens", "Solemn Simulacrum", "Oblivion Ring",
            "Detention Sphere", "Council's Judgment", "Generous Gift", "Enlightened Tutor");
    static final String KINNAN_LIST = String.join("\n", "Sol Ring", "Mana Vault", "Chrome Mox", "Mox Diamond", "Grim Monolith", "Basalt Monolith",
            "Thassa's Oracle", "Demonic Consultation", "Mystical Tutor", "Vampiric Tutor", "Demonic Tutor", "Worldly Tutor", "Enlightened Tutor",
            "Imperial Seal", "Gamble", "Force of Will", "Fierce Guardianship", "Rhystic Study", "Cyclonic Rift", "Survival of the Fittest",
            "Natural Order", "Intuition", "Gifts Ungiven", "Seedborn Muse", "Birds of Paradise", "Llanowar Elves", "Isochron Scepter",
            "Dramatic Reversal", "Tainted Pact");

    static forge.deck.Deck textDeck(String commander, String cards, java.util.Map<String, Integer> lands, String name) {
        StringBuilder sb = new StringBuilder("// Commander\n1 " + commander + "\n\n// Mainboard\n");
        for (String c : cards.split("\n")) sb.append("1 ").append(c).append('\n');
        lands.forEach((k, v) -> sb.append(v).append(' ').append(k).append('\n'));
        com.google.gson.JsonObject req = new com.google.gson.JsonObject();
        req.addProperty("text", sb.toString());
        req.addProperty("name", name);
        DeckImport.Result r = TesterServer.parsePasted(req, true);
        forge.deck.Deck d = r.deck() != null ? r.deck() : r.parsed();
        d.setName(name);
        return d;
    }

    /** name -> deck: the review decks, the extra precons, two hand-made lists, and every .txt in LAB_POLISH_DECKS (a scratch copy of my-decks). */
    static Map<String, forge.deck.Deck> polishDecks() throws Exception {
        Map<String, forge.deck.Deck> out = new LinkedHashMap<>();
        for (String n : REVIEW_PRECONS) out.put(n, preconDeck(n));
        out.put("nasty-stax", textDeck("Grand Arbiter Augustin IV", STAX_LIST, Map.of("Plains", 17, "Island", 16), "nasty-stax"));
        out.put("nasty-kinnan", textDeck("Kinnan, Bonder Prodigy", KINNAN_LIST, Map.of("Island", 34, "Forest", 34), "nasty-kinnan"));
        String dir = System.getenv("LAB_POLISH_DECKS");
        if (dir != null && !dir.isBlank()) {
            java.io.File[] fs = new java.io.File(dir).listFiles((d, n) -> n.endsWith(".txt") && !n.startsWith("README") && !n.startsWith("TEST-"));
            if (fs != null) {
                java.util.Arrays.sort(fs);
                for (java.io.File f : fs) {
                    DeckImport.Result r = DeckImport.read(f, true);
                    forge.deck.Deck d = r.deck() != null ? r.deck() : r.parsed();
                    if (d == null) continue;
                    d.setName(f.getName().replaceFirst("\\.txt$", ""));
                    out.put("file:" + f.getName(), d);
                }
            }
        }
        for (String n : MORE_PRECONS) out.put(n, preconDeck(n));
        return out;
    }

    /** Named wording faults: each pattern must never match a sentence the optimizer produces. */
    static final Map<String, java.util.regex.Pattern> WORDING = new LinkedHashMap<>();
    static {
        WORDING.put("'a' before 8 / 11 / 18", java.util.regex.Pattern.compile("\\b[Aa] (?:8\\d*|11|18)\\b"));
        WORDING.put("'an' before a number other than 8 / 11 / 18", java.util.regex.Pattern.compile("\\b[Aa]n (?!8|11\\b|18\\b)\\d"));
        WORDING.put("'a' before a vowel sound", java.util.regex.Pattern.compile("\\b[Aa] (?![Oo]ne|[Uu]ni|[Uu]s[ei]|[Uu]su|[Ee]u)[AEIOUaeiou]\\w"));
        WORDING.put("'an' before a consonant", java.util.regex.Pattern.compile("\\b[Aa]n (?![Hh]our|[Hh]onest)[B-DF-HJ-NP-TV-Zb-df-hj-np-tv-z]\\w"));
        WORDING.put("'card draw card'", java.util.regex.Pattern.compile("card draw cards?\\b"));
        WORDING.put("singular count with a plural noun", java.util.regex.Pattern.compile("(?<![\\d.])\\b1 (?:[a-z/-]+ ){0,3}(?:cards|wipes|lands|pieces|sources|decks|plays|spells|games|ways)\\b"));
        WORDING.put("plural count with a singular noun", java.util.regex.Pattern.compile("(?<![\\d.])\\b(?:0|[2-9]|\\d{2,}) (?:[a-z/-]+ ){0,2}(?:card|wipe|land|piece|source|deck|play|spell|game|way)(?=[;,.):]|$| to\\b| you\\b| in\\b)"));
        WORDING.put("American 'color'", java.util.regex.Pattern.compile("(?i)\\bcolor"));
        WORDING.put("raw code or enum name", java.util.regex.Pattern.compile("\\b(?:goodstuff|grouphug|spellslinger|enchantress|voltron|reanimator|aristocrats|wincon|WINCON|PROACTIVE|REACTIVE|null|undefined|NaN|M1M1|YouCtrl|TriggeredCard)\\b|Card\\.|\\$|\\b(?!cEDH\\b)[a-z]+[A-Z]\\w*\\b|_"));
        WORDING.put("lower-case 'bracket N' / 'game changer'", java.util.regex.Pattern.compile("\\bbracket \\d|\\b[Gg]ame changers?\\b|\\bgame Changers?\\b|\\bscryfall\\b|\\bcommander spellbook\\b"));
        WORDING.put("doubled punctuation or spacing", java.util.regex.Pattern.compile("  |\\s[,;:)]|\\(\\s|\\.\\.(?!\\.)|;;|,,|\\(\\)"));
    }

    /** Every sentence an Optimize answer, a plan (with its ladder) and the Real curve tab show. */
    static void sentences(com.google.gson.JsonObject o, List<String> out) {
        if (o == null) return;
        for (String k : List.of("cuts")) if (o.has(k)) for (com.google.gson.JsonElement e : o.getAsJsonArray(k)) {
            com.google.gson.JsonObject c = e.getAsJsonObject();
            if (c.has("reason")) out.add(c.get("reason").getAsString());
        }
        if (o.has("needs")) for (com.google.gson.JsonElement e : o.getAsJsonArray("needs")) out.add(e.getAsString());
        if (o.has("rings")) for (com.google.gson.JsonElement e : o.getAsJsonArray("rings")) out.add(e.getAsJsonObject().get("detail").getAsString());
        if (o.has("styles")) for (com.google.gson.JsonElement e : o.getAsJsonArray("styles")) out.add(e.getAsJsonObject().get("why").getAsString());
        if (o.has("intro")) out.add(o.getAsJsonObject("intro").get("text").getAsString());
        if (o.has("style") && o.get("style").isJsonObject()) out.add(o.getAsJsonObject("style").get("label").getAsString());
    }

    static void planSentences(com.google.gson.JsonObject p, List<String> out) {
        for (String k : List.of("adds", "cuts")) for (com.google.gson.JsonElement e : p.getAsJsonArray(k)) itemSentences(e.getAsJsonObject(), out);
        if (p.has("note")) out.add(p.get("note").getAsString());
        for (com.google.gson.JsonElement se : p.getAsJsonArray("ladder")) {
            com.google.gson.JsonObject st = se.getAsJsonObject();
            if (st.has("note")) out.add(st.get("note").getAsString());
            for (com.google.gson.JsonElement ie : st.getAsJsonArray("items")) itemSentences(ie.getAsJsonObject(), out);
        }
    }

    static void itemSentences(com.google.gson.JsonObject i, List<String> out) {
        out.add(i.get("why").getAsString());
        if (i.has("synergy")) out.add(i.getAsJsonObject("synergy").get("label").getAsString());
        if (i.has("roleLabel")) out.add(i.get("roleLabel").getAsString());
    }

    /** The "why" counts of one plan's ring adds: every add of one ring must describe the deck as it is (R15: 4, 5, 6, 7). */
    static List<String> climbing(com.google.gson.JsonObject p) {
        Map<String, Set<String>> seen = new LinkedHashMap<>();
        java.util.regex.Pattern have = java.util.regex.Pattern.compile("you have (\\d+)");
        for (com.google.gson.JsonElement e : p.getAsJsonArray("adds")) {
            com.google.gson.JsonObject a = e.getAsJsonObject();
            java.util.regex.Matcher m = have.matcher(a.get("why").getAsString());
            if (m.find() && a.has("ring") && !a.get("ring").isJsonNull()) seen.computeIfAbsent(a.get("ring").getAsString(), k -> new LinkedHashSet<>()).add(m.group(1));
        }
        List<String> bad = new ArrayList<>();
        seen.forEach((r, v) -> { if (v.size() > 1) bad.add(r + " " + v); });
        return bad;
    }

    /**
     * R15 lab-polish: the plans of about 30 decks at every bracket goal: no wording fault (a/an, singular / plural, "card
     * draw card", British "colour", capitals, no raw codes), no climbing counts, legal 100-card saves, and "you choose the
     * cut" no more common than in 0.3.2: 21 over the review decks (Ellivere 10, Anikthea 8, Urza 3), measured Dec 22 with the same decks
     * and card files. The two decks from LAB_POLISH_DECKS add none, so it holds without them too. The 18 of R15 is older.
     */
    static void polish() throws Exception {
        if (CurveStats.appDir == null) CurveStats.appDir = LiveTests.bridge.resolve("web").resolve("app");
        BracketAnalyzer.Data data = OptimizerTests.data();
        Map<String, List<String>> faults = new LinkedHashMap<>();
        for (String k : WORDING.keySet()) faults.put(k, new ArrayList<>());
        List<String> climbs = new ArrayList<>(), illegal = new ArrayList<>();
        int sentences = 0, plans = 0, decks = 0, reviewYours = 0, reviewDecks = 0;
        String dumpTo = System.getenv("LAB_POLISH_DUMP");   // optional: every plan as text, for reading
        StringBuilder dump = new StringBuilder();
        Set<String> review = new LinkedHashSet<>(REVIEW_PRECONS);
        review.add("nasty-stax"); review.add("nasty-kinnan"); review.add("file:firesong-v6b.txt"); review.add("file:irulan-codex-v1.txt");
        for (Map.Entry<String, forge.deck.Deck> de : polishDecks().entrySet()) {
            forge.deck.Deck deck = de.getValue();
            decks++;
            List<String> s = new ArrayList<>();
            com.google.gson.JsonObject o = Optimizer.optimize(deck, data, null);
            sentences(o, s);
            com.google.gson.JsonObject rc = RealCurve.analyze(RealCurve.linesOf(deck), CurveStats.baseline());
            for (com.google.gson.JsonElement e : rc.getAsJsonArray("advice")) s.add(e.getAsString());
            for (com.google.gson.JsonElement e : rc.getAsJsonArray("cards")) {
                s.add(e.getAsJsonObject().get("reason").getAsString());
                for (com.google.gson.JsonElement nt : e.getAsJsonObject().getAsJsonArray("notes")) s.add(nt.getAsString());
            }
            int own = o.getAsJsonObject("bracket").get("bracket").getAsInt();
            String check0 = TesterServer.check(textOf(deck)).get("legality").isJsonNull() ? null : "x";
            for (int g = 2; g <= 5; g++) {
                com.google.gson.JsonObject p = OptimizerPlan.plan(deck, data, null, g, null);
                plans++;
                planSentences(p, s);
                if (dumpTo != null) {
                    dump.append("== ").append(de.getKey()).append(" goal ").append(g).append(" -> ").append(p.getAsJsonObject("after").getAsJsonObject("bracket").get("label").getAsString()).append(p.has("note") ? " | " + p.get("note").getAsString() : "").append('\n');
                    for (String k : List.of("adds", "cuts")) for (com.google.gson.JsonElement e : p.getAsJsonArray(k)) {
                        com.google.gson.JsonObject i = e.getAsJsonObject();
                        dump.append(k.equals("adds") ? "  + " : "  - ").append(i.get("name").getAsString()).append(" [").append(i.get("roleLabel").getAsString()).append(", ").append(i.get("effective")).append("] ").append(i.get("why").getAsString())
                                .append(i.has("synergy") ? " | " + i.getAsJsonObject("synergy").get("label").getAsString() : "").append('\n');
                    }
                    if (g == 5) for (com.google.gson.JsonElement se : p.getAsJsonArray("ladder")) {
                        com.google.gson.JsonObject st = se.getAsJsonObject();
                        dump.append("  ladder B").append(st.get("bracket")).append(' ').append(st.get("direction").getAsString()).append(": ").append(st.has("note") ? st.get("note").getAsString() : "").append('\n');
                        for (com.google.gson.JsonElement ie : st.getAsJsonArray("items")) { com.google.gson.JsonObject i = ie.getAsJsonObject(); dump.append("     ").append(i.get("action").getAsString().equals("add") ? "+ " : "- ").append(i.get("name").getAsString()).append(" [").append(i.get("roleLabel").getAsString()).append("] ").append(i.get("why").getAsString()).append(i.has("cutYourself") ? " (you choose the cut)" : "").append('\n'); }
                    }
                }
                for (String c : climbing(p)) climbs.add(de.getKey() + " B" + g + ": " + c);
                if (check0 == null) {
                    com.google.gson.JsonObject req = new com.google.gson.JsonObject();
                    req.addProperty("text", p.get("text").getAsString());
                    req.addProperty("name", "up");
                    com.google.gson.JsonObject ck = TesterServer.check(req);
                    if (!ck.get("legality").isJsonNull() || ck.get("cards").getAsInt() != 100) illegal.add(de.getKey() + " B" + g + ": " + ck.get("legality") + " cards " + ck.get("cards"));
                }
                if (g == Math.max(2, own) && review.contains(de.getKey())) {
                    int y = 0;
                    for (com.google.gson.JsonElement se : p.getAsJsonArray("ladder")) if (se.getAsJsonObject().get("direction").getAsString().equals("up")) y += se.getAsJsonObject().has("cutYourself") ? se.getAsJsonObject().get("cutYourself").getAsInt() : 0;
                    reviewYours += y;
                    reviewDecks++;
                    System.out.println("  " + de.getKey() + ": style " + o.getAsJsonObject("style").get("label").getAsString() + ", Bracket " + own + ", you choose the cut " + y);
                }
            }
            if (dumpTo != null) {
                dump.append("## ").append(de.getKey()).append(": ").append(o.getAsJsonObject("style").get("label").getAsString()).append('\n');
                for (com.google.gson.JsonElement e : o.getAsJsonArray("cuts")) dump.append("  cut ").append(e.getAsJsonObject().get("name").getAsString()).append(": ").append(e.getAsJsonObject().get("reason").getAsString()).append('\n');
                for (com.google.gson.JsonElement e : o.getAsJsonArray("needs")) dump.append("  need ").append(e.getAsString()).append('\n');
            }
            for (String x : s) {
                sentences++;
                for (Map.Entry<String, java.util.regex.Pattern> w : WORDING.entrySet())
                    if (w.getValue().matcher(x).find() && faults.get(w.getKey()).size() < 400) faults.get(w.getKey()).add(de.getKey() + ": " + x);
            }
        }
        if (dumpTo != null) java.nio.file.Files.writeString(java.nio.file.Path.of(dumpTo), dump.toString());
        System.out.println("  " + decks + " decks, " + plans + " plans, " + sentences + " sentences scanned");
        int total = 0;
        for (Map.Entry<String, List<String>> f : faults.entrySet()) {
            Set<String> uniq = new LinkedHashSet<>(f.getValue());
            System.out.println("  " + f.getKey() + ": " + uniq.size());
            int k = 0;
            for (String u : uniq) if (k++ < 6) System.out.println("      " + u.replace("\n", " / "));
            total += uniq.size();
        }
        System.out.println("  climbing counts: " + climbs.size() + (climbs.isEmpty() ? "" : " e.g. " + climbs.subList(0, Math.min(5, climbs.size()))));
        System.out.println("  illegal saves: " + illegal.size() + (illegal.isEmpty() ? "" : " " + illegal));
        System.out.println("  review decks " + reviewDecks + ", 'you choose the cut' " + reviewYours + " (0.3.2: 21)");
        LiveTests.check(total == 0, "no wording faults in the advice: " + total);
        LiveTests.check(climbs.isEmpty(), "every add's 'why' describes the deck as it is: " + climbs);
        LiveTests.check(illegal.isEmpty(), "every bracket goal saves a legal 100-card list: " + illegal);
        LiveTests.check(reviewDecks >= 15 && reviewYours <= 21, "'you choose the cut' is no more common than in 0.3.2 (21): " + reviewYours + " over " + reviewDecks + " decks");
    }

    /** R15 lab-polish: a / an, ring nouns, role labels, alternative costs, tutor picks, cost caps, defence on plan. */
    static void polishUnits() throws Exception {
        if (CurveStats.appDir == null) CurveStats.appDir = LiveTests.bridge.resolve("web").resolve("app");
        // a / an
        for (long n : new long[] { 8, 11, 18, 80, 86, 800, 8000, 11000, 18500 }) LiveTests.check(Optimizer.a(n).equals("an"), "an " + n);
        for (long n : new long[] { 0, 1, 2, 3, 4, 5, 6, 7, 9, 10, 12, 17, 19, 28, 100, 110, 180 }) LiveTests.check(Optimizer.a(n).equals("a"), "a " + n);
        for (String w : List.of("Equipment", "aura", "interaction", "8-drop", "11-drop", "hour")) LiveTests.check(Optimizer.a(w).equals("an"), "an " + w);
        for (String w : List.of("draw source", "ramp piece", "one-drop", "unique", "useful", "board wipe", "removal / interaction card", "7-drop", "protection card"))
            LiveTests.check(Optimizer.a(w).equals("a"), "a " + w);
        LiveTests.check(OptimizerPlan.countWords("draw", 4).equals("4 draw sources") && OptimizerPlan.countWords("draw", 1).equals("1 draw source")
                && OptimizerPlan.countWords("ramp", 2).equals("2 ramp pieces"), "ring nouns: " + OptimizerPlan.countWords("draw", 4));
        // role labels in words
        LiveTests.check(OptimizerPlan.roleLabel(RealCurveTests.info("Lightning Greaves")).equals("Protection"), "Lightning Greaves reads Protection");
        LiveTests.check(OptimizerPlan.roleLabel(RealCurveTests.info("Ghostly Prison")).startsWith("Defence"), "Ghostly Prison reads Defence");
        LiveTests.check(OptimizerPlan.roleLabel(RealCurveTests.info("Counterspell")).equals("Counterspell"), "Counterspell reads Counterspell");
        // pillow-fort is on plan for Control, Group hug and Stax (not for Voltron); Synthetic Destiny is not a wipe
        OptimizerStyles.Ctx sc = new OptimizerStyles.Ctx(null, Set.of(), List.of());
        for (String n : List.of("Propaganda", "Ghostly Prison", "Sphere of Safety", "Collective Restraint", "Windborn Muse")) {
            RealCurve.Info i = RealCurveTests.info(n);
            LiveTests.check(i.tags().contains("defence"), n + " is tagged defence: " + i.tags());
            for (String st : List.of("control", "grouphug", "stax"))
                LiveTests.check(OptimizerStyles.onPlan(OptimizerStyles.byId(st), sc, i, RealCurveTests.rules(n), OptimizerStyles.hay(RealCurveTests.rules(n))), n + " is on plan for " + st);
        }
        LiveTests.check(!OptimizerStyles.onPlan(OptimizerStyles.byId("voltron"), sc, RealCurveTests.info("Propaganda"), RealCurveTests.rules("Propaganda"), OptimizerStyles.hay(RealCurveTests.rules("Propaganda"))), "Propaganda is not Voltron");
        for (String n : List.of("Synthetic Destiny", "Day of the Dragons")) {
            RealCurve.Info i = RealCurveTests.info(n);
            LiveTests.check(!i.role().equals(RealCurve.WIPE) && !i.tags().contains("wipe"), n + " is not a board wipe: " + i.role() + " " + i.tags());
        }
        // an add must make sense at its effective cost for the role it fills
        LiveTests.check(!OptimizerPlan.fitsCost(RealCurveTests.info("Sapling Nursery"), "protection"), "Sapling Nursery is not a protection add");
        LiveTests.check(OptimizerPlan.fitsCost(RealCurveTests.info("Heroic Intervention"), "protection") && OptimizerPlan.fitsCost(RealCurveTests.info("Blasphemous Act"), "wipes"), "real protection / wipes fit");
        // tutors: the main point is tutoring
        for (String n : List.of("Maralen of the Mornsong", "Manipulate Fate")) LiveTests.check(!RealCurveTests.info(n).role().equals(RealCurve.TUTOR), n + " is not a tutor: " + RealCurveTests.info(n).role());
        for (String n : List.of("Demonic Tutor", "Vampiric Tutor", "Enlightened Tutor", "Worldly Tutor", "Gamble")) LiveTests.check(RealCurveTests.info(n).role().equals(RealCurve.TUTOR), n + " is a tutor");
        // alternative costs: never cut for the printed cost when the alternative is the usual way to cast it
        Optimizer.CostCtx set = new Optimizer.CostCtx(true, 25, 20), none = new Optimizer.CostCtx(false, 5, 2);
        RealCurve.Info entreat = RealCurveTests.info("Entreat the Angels");
        LiveTests.check("miracle".equals(entreat.alt()) && Optimizer.costFor(entreat, set) <= 4 && Optimizer.costFor(entreat, none) == entreat.effective(),
                "Entreat the Angels: miracle cost with set-up, effective without: " + entreat.alt() + " " + entreat.altCost() + " / " + entreat.effective());
        for (String n : List.of("Bloodbraid Elf", "Maelstrom Wanderer", "Grapeshot", "Treasure Cruise", "Blasphemous Act", "Ghalta, Primal Hunger"))
            LiveTests.check(Optimizer.costFor(RealCurveTests.info(n), none) < 0, n + " is never cut for its cost: " + RealCurveTests.info(n).alt());
        for (String n : List.of("Ancestral Vision", "Greater Gargadon", "Elder Deep-Fiend", "Force of Will"))
            LiveTests.check(Optimizer.costFor(RealCurveTests.info(n), none) <= 5, n + " is judged at its alternative cost: " + RealCurveTests.info(n).alt() + " " + RealCurveTests.info(n).altCost());
        LiveTests.check(Optimizer.costFor(RealCurveTests.info("Stoke the Flames"), set) < 0 && Optimizer.costFor(RealCurveTests.info("Stoke the Flames"), none) >= 0, "convoke counts with 20+ creatures");
        // Aminatou (miracles + top-of-library set-up): no miracle card is cut as "an N-drop"
        forge.deck.Deck am = preconDeck("Subjective Reality");
        com.google.gson.JsonObject o = Optimizer.optimize(am, OptimizerTests.data(), null);
        List<String> miracles = new ArrayList<>();
        for (RealCurve.Line l : RealCurve.linesOf(am)) if ("miracle".equals(RealCurve.of(l.rules()).alt())) miracles.add(l.rules().getName());
        System.out.println("  Aminatou's miracle cards " + miracles + "; cuts " + o.get("cuts"));
        LiveTests.check(miracles.size() >= 3, "Subjective Reality has miracle cards: " + miracles);
        for (com.google.gson.JsonElement e : o.getAsJsonArray("cuts"))
            LiveTests.check(!miracles.contains(e.getAsJsonObject().get("name").getAsString()), "a miracle card is not cut for its cost when Aminatou sets up the top: " + e);
        for (Integer g : new Integer[] { 2, 3, 4 }) {
            com.google.gson.JsonObject p = OptimizerPlan.plan(am, OptimizerTests.data(), null, g, null);
            for (com.google.gson.JsonElement e : p.getAsJsonArray("cuts")) {
                com.google.gson.JsonObject c = e.getAsJsonObject();
                LiveTests.check(!miracles.contains(c.get("name").getAsString()) || !c.get("why").getAsString().contains("-drop"), "no miracle card is cut as an N-drop: " + c);
            }
        }
    }

    /**
     * R15 lab-polish: 20+ commanders from different archetypes get a sensible primary style (Derevi had none that fit).
     * Each case: deck, then the acceptable primary style ids.
     */
    static void polishStyles() throws Exception {
        String[][] cases = {
            { "Evasive Maneuvers [C13]", "tempo" },            // Derevi: tap / untap on combat damage
            { "Evasive Maneuvers [CMA]", "tempo" },
            { "Breed Lethality [C16]", "counters" },          // Atraxa
            { "Vampiric Bloodlust [C17]", "tribal" },         // Edgar Markov
            { "Power Hungry [C13]", "tokens", "aristocrats" },// Prossh
            { "Draconic Domination [C17]", "tribal" },        // The Ur-Dragon
            { "Heavenly Inferno [COM]", "tribal", "voltron", "goodstuff" },   // Kaalia (angels, demons, dragons)
            { "Plunder the Graves [C15]", "aristocrats", "reanimator" },     // Meren
            { "Seize Control [C15]", "spellslinger" },        // Mizzix
            { "Invent Superiority [C16]", "artifacts" },      // Breya
            { "Built from Scratch [C14]", "artifacts", "reanimator" },      // Daretti
            { "Counterpunch [COM]", "counters", "tokens", "aristocrats" },  // Ghave
            { "Eternal Bargain [C13]", "lifegain" },          // Oloro
            { "Stalwart Unity [C16]", "grouphug" },           // Kynaios and Tiro
            { "Political Puppets [COM]", "grouphug", "control", "goodstuff" },   // Zedruu (donate)
            { "Tramplesaurus Rex [FDC]", "tribal" },          // Ghalta (dinosaurs)
            { "Nature's Vengeance [C18]", "landfall" },       // Lord Windgrace
            { "Desert Bloom [OTC]", "landfall" },             // Yuma
            { "Peer Through Time [C14]", "control", "spellslinger", "combo", "tempo" },   // Teferi, Temporal Archmage (untap)
            { "Merciless Rage [C19]", "reanimator", "spellslinger", "burn", "aristocrats" },   // Anje (madness)
            { "Adaptive Enchantment [C18]", "enchantress", "voltron" },     // Estrid
            { "Open Hostility [C16]", "voltron", "tokens", "goodstuff", "burn" },   // Saskia (combat)
            { "Subjective Reality [C18]", "blink" },          // Aminatou
            { "Enduring Enchantments [CMM]", "enchantress" }, // Anikthea
            { "Mystic Intellect [C19]", "spellslinger", "control" },   // Sevinne
        };
        int ok = 0;
        StringBuilder bad = new StringBuilder();
        for (String[] c : cases) {
            JsonObjectLike o = new JsonObjectLike(Optimizer.optimize(preconDeck(c[0]), OptimizerTests.data(), null));
            boolean hit = java.util.Arrays.asList(c).subList(1, c.length).contains(o.styleId());
            System.out.println("  " + (hit ? "ok  " : "MISS") + " " + c[0] + ": " + o.style() + " | offered " + o.offered());
            if (hit) ok++; else bad.append(c[0]).append(" -> ").append(o.styleId()).append("; ");
        }
        // the hand-made stax and cEDH lists
        JsonObjectLike stax = new JsonObjectLike(Optimizer.optimize(textDeck("Grand Arbiter Augustin IV", STAX_LIST, Map.of("Plains", 17, "Island", 16), "nasty-stax"), OptimizerTests.data(), null));
        JsonObjectLike kin = new JsonObjectLike(Optimizer.optimize(textDeck("Kinnan, Bonder Prodigy", KINNAN_LIST, Map.of("Island", 34, "Forest", 34), "nasty-kinnan"), OptimizerTests.data(), null));
        System.out.println("  Grand Arbiter: " + stax.style() + " | Kinnan: " + kin.style());
        LiveTests.check(stax.styleId().equals("stax") && kin.styleId().equals("combo"), "Grand Arbiter plays Stax, Kinnan plays Combo");
        System.out.println("  " + ok + " of " + cases.length + " commanders get a sensible primary style");
        LiveTests.check(ok == cases.length, "every commander gets a sensible primary style: " + bad);
    }

    static com.google.gson.JsonObject textOf(forge.deck.Deck d) {
        com.google.gson.JsonObject req = new com.google.gson.JsonObject();
        req.addProperty("text", OptimizerPlan.text(d));
        req.addProperty("name", d.getName());
        return req;
    }

    /** Small reader for an Optimize answer. */
    record JsonObjectLike(com.google.gson.JsonObject o) {
        String styleId() { return o.getAsJsonObject("style").get("id").getAsString(); }
        String style() { return o.getAsJsonObject("style").get("label").getAsString(); }
        List<String> offered() {
            List<String> l = new ArrayList<>();
            for (com.google.gson.JsonElement e : o.getAsJsonArray("styles")) l.add(e.getAsJsonObject().get("id").getAsString());
            return l;
        }
    }

    /**
     * Brackets Beta update of Dec 14 2026 through the optimizer: a "make this Bracket 3" plan removes fast-mana Game
     * Changers (a land one for a basic land), breaks the built-in two-card combo and keeps one extra-turn card; a
     * Bracket 4 plan keeps at most three fast mana and six Game Changers; no step adds what the goal does not allow.
     */
    static void bracketsPlanDec2026() throws Exception {
        if (CurveStats.appDir == null) CurveStats.appDir = LiveTests.bridge.resolve("web").resolve("app");
        OptimizerTests.restoreNetwork();
        OptimizerTests.stubAllNetwork();
        try {
            BracketAnalyzer.Data data = OptimizerTests.data();
            String list = "// Commander\n1 Atraxa, Praetors' Voice\n\n// Mainboard\n" + String.join("\n", "1 Sol Ring", "1 Rhystic Study", "1 Mana Vault", "1 Ancient Tomb",
                    "1 Thassa's Oracle", "1 Demonic Consultation", "1 Time Warp", "1 Temporal Manipulation", "1 Arcane Signet", "1 Cultivate", "1 Swords to Plowshares",
                    "1 Counterspell", "1 Beast Within", "1 Kodama's Reach", "1 Lightning Greaves", "1 Command Tower", "21 Island", "21 Forest", "21 Plains", "20 Swamp") + "\n";
            com.google.gson.JsonObject req = new com.google.gson.JsonObject();
            req.addProperty("text", list);
            req.addProperty("name", "dec2026");
            DeckImport.Result dr = TesterServer.parsePasted(req, true);
            forge.deck.Deck deck = dr.deck() != null ? dr.deck() : dr.parsed();
            com.google.gson.JsonObject a = BracketAnalyzer.analyze(BracketAnalyzer.cardsOf(deck), data);
            System.out.println("  test deck: " + a.get("label") + " fast " + a.get("fastMana") + " combos " + a.getAsJsonArray("combos").size() + " extra " + a.get("extraTurns"));
            LiveTests.check(a.get("bracket").getAsInt() == 4, "the test deck is Bracket 4 (fast mana, a combo, two extra turns): " + a.get("label"));
            com.google.gson.JsonObject p3 = OptimizerPlan.plan(deck, data, null, 3, null);
            com.google.gson.JsonObject after3 = p3.getAsJsonObject("after").getAsJsonObject("bracket");
            System.out.println("  goal 3: after " + after3 + " cuts " + names(p3.getAsJsonArray("cuts")) + " adds " + names(p3.getAsJsonArray("adds")) + (p3.has("note") ? " note " + p3.get("note") : ""));
            LiveTests.check(after3.get("bracket").getAsInt() <= 3, "a Bracket 3 plan reaches Bracket 3: " + after3);
            LiveTests.check(after3.get("fastMana").getAsInt() == 0 && after3.get("combos").getAsInt() == 0, "Bracket 3 plan: no fast mana, no two-card combo left: " + after3);
            List<String> cuts3 = names(p3.getAsJsonArray("cuts")), adds3 = names(p3.getAsJsonArray("adds"));
            LiveTests.check(cuts3.contains("Mana Vault") && cuts3.contains("Ancient Tomb"), "Mana Vault and Ancient Tomb are cut: " + cuts3);
            LiveTests.check(cuts3.contains("Thassa's Oracle") || cuts3.contains("Demonic Consultation"), "the combo is broken: " + cuts3);
            LiveTests.check(cuts3.contains("Time Warp") || cuts3.contains("Temporal Manipulation"), "an extra-turn card is cut (one may stay): " + cuts3);
            LiveTests.check(adds3.stream().anyMatch(n -> List.of("Island", "Forest", "Plains", "Swamp").contains(n)), "a basic land replaces Ancient Tomb: " + adds3);
            LiveTests.check(!cuts3.contains("Sol Ring"), "Sol Ring stays");
            for (com.google.gson.JsonElement e : p3.getAsJsonArray("adds")) LiveTests.check(!data.isFastMana(e.getAsJsonObject().get("name").getAsString()), "no fast-mana Game Changer added at Bracket 3: " + e.getAsJsonObject().get("name"));
            com.google.gson.JsonObject ck = TesterServer.check(withText(p3.get("text").getAsString()));
            LiveTests.check(ck.get("legality").isJsonNull() && ck.get("cards").getAsInt() == 100, "the Bracket 3 list is a legal 100: " + ck.get("legality") + " " + ck.get("cards"));
            // the ladder's down step to 3 says the same in its items (a cut for each add)
            for (com.google.gson.JsonElement se : OptimizerPlan.plan(deck, data, null, null, null).getAsJsonArray("ladder")) {
                com.google.gson.JsonObject st = se.getAsJsonObject();
                int ad = 0, cu = 0;
                for (com.google.gson.JsonElement ie : st.getAsJsonArray("items")) if (ie.getAsJsonObject().get("action").getAsString().equals("add")) ad++; else cu++;
                if (st.get("direction").getAsString().equals("down")) LiveTests.check(ad == cu, "ladder B" + st.get("bracket") + " down: adds " + ad + " = cuts " + cu);
                if (st.get("bracket").getAsInt() == 3) LiveTests.check(st.toString().contains("Mana Vault"), "ladder B3 cuts Mana Vault");
                if (st.get("bracket").getAsInt() == 5) LiveTests.check(st.get("name").getAsString().equals("Unlimited"), "ladder B5 is Unlimited: " + st.get("name"));
            }
            // Bracket 5 -> 4: four fast mana is one too many
            String five = list.replace("1 Arcane Signet", "1 Chrome Mox").replace("1 Cultivate", "1 Mox Diamond").replace("1 Kodama's Reach", "1 Grim Monolith");
            req.addProperty("text", five);
            dr = TesterServer.parsePasted(req, true);
            forge.deck.Deck d5 = dr.deck() != null ? dr.deck() : dr.parsed();
            com.google.gson.JsonObject a5 = BracketAnalyzer.analyze(BracketAnalyzer.cardsOf(d5), data);
            LiveTests.check(a5.get("bracket").getAsInt() == 5 && a5.getAsJsonArray("fastMana").size() == 5, "five fast mana = Bracket 5: " + a5.get("label") + " " + a5.get("fastMana"));
            com.google.gson.JsonObject p4 = OptimizerPlan.plan(d5, data, null, 4, null);
            com.google.gson.JsonObject after4 = p4.getAsJsonObject("after").getAsJsonObject("bracket");
            System.out.println("  5 -> 4: after " + after4 + " cuts " + names(p4.getAsJsonArray("cuts")));
            LiveTests.check(after4.get("bracket").getAsInt() == 4 && after4.get("fastMana").getAsInt() <= 3 && after4.get("gameChangers").getAsInt() <= 6,
                    "a Bracket 4 plan keeps at most three fast mana and six Game Changers: " + after4);
            LiveTests.check(names(p4.getAsJsonArray("cuts")).stream().noneMatch(n -> n.equals("Thassa's Oracle") || n.equals("Demonic Consultation"))
                    || !p4.toString().contains("breaks the two-card combo"), "a Bracket 4 plan does not break combos for the bracket's sake");
            // stepping up to 4 never adds a fourth fast mana; stepping up to 3 never adds fast mana
            com.google.gson.JsonObject plain = withText("// Commander\n1 Atraxa, Praetors' Voice\n\n// Mainboard\n1 Sol Ring\n1 Arcane Signet\n1 Cultivate\n1 Counterspell\n1 Swords to Plowshares\n24 Island\n24 Forest\n24 Plains\n22 Swamp\n");
            dr = TesterServer.parsePasted(plain, true);
            forge.deck.Deck dp = dr.deck() != null ? dr.deck() : dr.parsed();
            for (int g : new int[] { 3, 4 }) {
                com.google.gson.JsonObject pu = OptimizerPlan.plan(dp, data, null, g, null);
                com.google.gson.JsonObject au = pu.getAsJsonObject("after").getAsJsonObject("bracket");
                LiveTests.check(au.get("fastMana").getAsInt() <= BracketAnalyzer.fastLimit(g) && au.get("gameChangers").getAsInt() <= BracketAnalyzer.gcLimit(g),
                        "step up to " + g + " stays within the fast-mana / Game Changer limits: " + au);
            }
        } finally {
            OptimizerTests.restoreNetwork();
        }
    }

    private static com.google.gson.JsonObject withText(String text) {
        com.google.gson.JsonObject r = new com.google.gson.JsonObject();
        r.addProperty("text", text);
        r.addProperty("name", "dec2026");
        return r;
    }

    private static List<String> names(com.google.gson.JsonArray a) {
        List<String> out = new ArrayList<>();
        for (com.google.gson.JsonElement e : a) out.add(e.getAsJsonObject().get("name").getAsString());
        return out;
    }
}
