// mtg-ar bridge. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * R19 rules (#11, #14): plain English for the sentences Forge generates (stack descriptions, the game log, reveal
 * notices), on top of Decider.cleanText's fixes. The owner's Enlightened Tutor log read "You search your library for an
 * artifact or enchantment card, reveals it, puts it, then shuffles": verbs after the first kept Forge's third person, and
 * a card searched for and put back into the library had no destination and the wrong order (the card goes on top AFTER
 * the shuffle). The Revealed panel read "Face-down card leaves the Brannoc's Battlefield: Brannoc's graveyard".
 *
 * Fixed here, for every effect of the same shape (not one card):
 *   - "You search ..., reveals it, puts it into their hand, then shuffles" -> "You search ..., reveal it, put it into ...,
 *     then shuffle" (every verb joined to a "You" sentence by ", ", ", then ", " and "...);
 *   - "..., reveals it, puts it, then shuffles" (Forge's text for a search back into the library) -> "..., reveals it,
 *     then shuffles and puts it on top of their library" (bottom / Nth from the top when the card's script says so);
 *   - "the Brannoc's Battlefield" -> "Brannoc's battlefield" (Forge's zone names inside a sentence);
 *   - the face-down reveal: "Brannoc's face-down card (Fell the Mighty) went to their graveyard".
 * Only words change; anything that does not match is returned as it was.
 */
final class LogWords {
    private LogWords() {}

    /** Third-person verbs Forge writes after "You" (Decider.YOU_VERB's list, plus a few joined verbs). */
    private static final String VERBS = "has|does|loses|gains|draws|discards|sacrifices|reveals|puts|exiles|chooses|pays|mills|"
            + "searches|shuffles|returns|creates|gets|takes|deals|adds|casts|plays|attacks|wins|looks|scries|untaps|taps|"
            + "activates|skips|flips|rolls|proliferates|investigates|surveils|fights|becomes|counters|destroys|copies|cycles|"
            + "explores|connives|discovers|manifests|ventures|attaches|separates|seeks|learns|amasses|transforms|loots|"
            + "levels|removes|unlocks|locks|receives|names|goads|prevents|distributes|accepts|declines";   // 0.3.3 (D25, D40)
    // a sentence whose subject is You: at the start, after a sentence end, or after "Card name - "
    private static final Pattern YOU_SENTENCE = Pattern.compile("(?:(?<=^)|(?<=[.!?:;]\\s)|(?<=\\s-\\s))You [^.!?;]*");
    private static final Pattern JOINED_VERB = Pattern.compile("(, then |, and then |, and |, | and then | and | then )(" + VERBS + ")\\b");
    private static final Map<String, String> BASE = Map.of("has", "have", "does", "do", "searches", "search", "scries", "scry",
            "copies", "copy");

    /** Forge's search back into a library: "reveals it, puts it, then shuffles" (no destination, wrong order). */
    private static final Pattern SEARCH_TO_LIBRARY = Pattern.compile(
            "(reveals? (?:it|them), )?(puts?) (it|them), then (shuffles?)(?=[.;]|$)");
    private static final Pattern NAME_PREFIX = Pattern.compile("^(?:[A-Z][A-Za-z ]{0,22}: )?(.{2,80}?) - ");
    // "the Brannoc's Battlefield" (Forge's Zone.toString in a sentence); Hand / Exile / Stack only before ":" (card names
    // end in "'s Hand", "'s Exile": Sythis, Harvest's Hand; Zuko's Exile)
    private static final Pattern THE_ZONE = Pattern.compile("\\bthe ([A-Z][^.:;,]{0,40}?)'s (Battlefield|Graveyard|Library|(?:Hand|Exile|Stack)(?=:))");
    private static final Pattern POSS_ZONE = Pattern.compile("(?<=(?:[a-z]'s|\\b[Yy]our) )(Battlefield|Graveyard|Library)\\b");

    /** Applied by Decider.cleanMore to every text after its own "You" fixes. */
    static String fix(String t) {
        if (t == null || t.isEmpty()) return t;
        t = tokenIf(t);
        t = tokenYou(t);
        try {
            if (t.contains(", then shuffle")) t = searchToLibrary(t);
            if (lacksWords(t) || t.contains(" control of ")) t = fillIn(t);   // 0.3.3 (D64, D70, D71, D93, D166)
            if (t.contains("You ")) t = joinedVerbs(t);
            if (t.contains("'s ")) {
                t = replaceEach(THE_ZONE.matcher(t), m -> Matcher.quoteReplacement(m.group(1) + "'s " + m.group(2).toLowerCase()));
                t = replaceEach(POSS_ZONE.matcher(t), m -> m.group(1).toLowerCase());
            }
            // "the top 3 cards of Your library": a capital "Your" inside a sentence
            if (t.contains("Your ")) t = MID_YOUR.matcher(t).replaceAll("your");
            // Ponder: "You may have that player shuffle their library" (that player = you)
            t = t.replace("You may have that player shuffle their library", "You may shuffle your library");
            return t;
        } catch (RuntimeException e) {
            return t;   // only words: never break a text
        }
    }

    /** R22 artsweep: Matcher.replaceAll(Function) (API 34 on Android: NoSuchMethodError on Android 8-13), same result. */
    static String replaceEach(Matcher m, java.util.function.Function<Matcher, String> f) {
        StringBuffer b = new StringBuffer();
        while (m.find()) m.appendReplacement(b, f.apply(m));
        m.appendTail(b);
        return b.toString();
    }

    private static final Pattern CARDS_REVEALS = Pattern.compile("\\b(cards?) reveals? (it|them)\\b");
    private static final Pattern MID_YOUR = Pattern.compile("(?<=\\b(?:of|to|into|from|in|on|onto|at|under|with) )Your\\b");

    private static String joinedVerbs(String t) {
        Matcher s = YOU_SENTENCE.matcher(t);
        StringBuffer out = new StringBuffer();   // R22 artsweep: Matcher.appendReplacement(StringBuilder) is API 34 on Android
        while (s.find()) {
            Matcher v = JOINED_VERB.matcher(s.group());
            StringBuffer b = new StringBuffer();   // R22 artsweep: Matcher.appendReplacement(StringBuilder) is API 34 on Android
            while (v.find()) v.appendReplacement(b, Matcher.quoteReplacement(v.group(1) + base(v.group(2))));
            v.appendTail(b);
            String y = CARDS_REVEALS.matcher(b.toString()).replaceAll("$1 and reveal $2");   // Intuition: "three cards reveals them"
            s.appendReplacement(out, Matcher.quoteReplacement(yourZones(y)));
        }
        s.appendTail(out);
        return out.toString();
    }

    // Decider.youTheir changes only the first "their library" of a sentence ("You search your library ..., put it into
    // their hand"): every "their library / graveyard / hand" of a "You" sentence is yours, until another player is named
    private static final Pattern THEIR_ZONE = Pattern.compile("\\btheir (library|graveyard|hand)\\b");
    private static final Pattern OTHER_PLAYER = Pattern.compile(
            "\\b(player|players|opponent|opponents|each|another|target|they|them|owner|owner's|controller|controller's)\\b",
            Pattern.CASE_INSENSITIVE);

    private static String yourZones(String sentence) {
        Matcher m = THEIR_ZONE.matcher(sentence);
        StringBuffer b = new StringBuffer();   // R22 artsweep: Matcher.appendReplacement(StringBuilder) is API 34 on Android
        while (m.find()) {
            boolean other = OTHER_PLAYER.matcher(sentence.substring(0, m.start())).find();
            m.appendReplacement(b, Matcher.quoteReplacement(other ? m.group() : "your " + m.group(1)));
        }
        m.appendTail(b);
        return b.toString();
    }

    static String base(String v) {
        String b = BASE.get(v);
        if (b != null) return b;
        if (v.endsWith("ies")) return v.substring(0, v.length() - 3) + "y";
        if (v.matches(".*(ches|shes|sses|xes)")) return v.substring(0, v.length() - 2);
        return v.endsWith("s") ? v.substring(0, v.length() - 1) : v;
    }

    private static String searchToLibrary(String t) {
        Matcher m = SEARCH_TO_LIBRARY.matcher(t);
        if (!m.find()) return t;
        Matcher n = NAME_PREFIX.matcher(t);
        String where = n.find() ? libraryPlace(n.group(1)) : "on top of their library";
        String reveal = m.group(1) == null ? "" : m.group(1);
        return t.substring(0, m.start()) + reveal + "then " + m.group(4) + " and " + m.group(2) + " " + m.group(3) + " " + where
                + t.substring(m.end());
    }

    private static final Pattern YOU_CONTROL = Pattern.compile("((?:\\S+ ){1,3})you control");

    /**
     * 0.3.3: "You create two tokens, then you gain life equal to the number of artifacts they control": Forge (TokenEffect) puts "they" for
     * every "you control" of a token maker, also when that player is You, and inside the new token's own quoted text. The card's script tells
     * which ones those are, by the words in front. For another player, and where the card says "they control" itself, "they" stays.
     */
    static String tokenYou(String t) {
        if (!t.contains("they control") || !t.contains(" create")) return t;
        Matcher name = NAME_PREFIX.matcher(t);
        if (!name.find()) return t;
        boolean you = t.startsWith("You create", name.end()) || t.contains(". You create");   // after another part or mode
        try {
            List<String> lines = scriptLines(t.substring(0, name.end() - 3));
            for (String l : lines) {
                int at = l.indexOf("SpellDescription$ ");
                if (at < 0 || !l.contains("$ Token |") || l.contains("StackDescription$ ")) continue;
                Matcher m = YOU_CONTROL.matcher(l.substring(at));
                while (m.find()) {
                    boolean quoted = l.substring(at, at + m.end(1)).chars().filter(c -> c == '"').count() % 2 == 1;
                    String they = m.group(1) + "they control";
                    if ((you || quoted) && lines.stream().noneMatch(x -> x.contains(they))) t = t.replace(they, m.group(1) + "you control");
                }
            }
        } catch (RuntimeException e) {
            // Forge's words
        }
        return t;
    }

    private static final Pattern YOU_DOES = Pattern.compile("\\b[Yy]ou (gain|lose|may|controlled)\\b");
    private static final Pattern SOMEBODY = Pattern.compile("\\b(?:opponent|player|its controller)");

    /**
     * 0.3.3: "For each land You control, You create a Treasure token", and "For each land Alice control, Alice creates ..." for another player:
     * Forge (TokenEffect) puts the name for every "you" when a token maker's text doesn't begin with "Create". The card's script has the
     * sentence, so it is told from there; a text that isn't exactly Forge's version of it stays as it is.
     */
    static String tokenIf(String t) {
        if (!t.contains(" create")) return t;
        Matcher name = NAME_PREFIX.matcher(t);
        if (!name.find()) return t;
        try {
            for (String l : scriptLines(t.substring(0, name.end() - 3))) {
                String said = tokenText(l).replace("CARDNAME", name.group(1));
                int at = said.indexOf(" create");
                if (at < 0 || said.startsWith("Create ") || !said.startsWith(" create ", at)) continue;
                // \u0001 = the player: "(.{1,40}?)" the first time, the same name after that
                String forge = Pattern.quote((said.substring(0, at) + " \u0001 create" + said.substring(at + 7)).replace("you", "\u0001"));
                Matcher m = Pattern.compile(forge.replaceFirst("\u0001", "\\\\E(.{1,40}?)\\\\Q").replace("\u0001", "\\E\\1\\Q").replace(" create ", " create\\Es?\\Q ")).matcher(t);
                if (!m.find()) continue;
                String who = m.group(1), makes = who.equals("You") ? "you create" : who + " creates";
                // "For each opponent, you create": the name is there twice in Forge's text
                String told = toldOf((said.substring(0, at).replaceFirst("(?<=\u2014) [Yy]ou$", "").replaceFirst(",? ?\\b[Yy]ou$", ",") + " \u0001" + said.substring(at + 7)).replaceFirst("^, ", ""), who, SOMEBODY.matcher(said).find());
                if (told != null) t = t.substring(0, m.start()) + told.replace("\u0001", told.startsWith("\u0001") && who.equals("You") ? "You create" : makes) + t.substring(m.end());
            }
        } catch (RuntimeException e) {
            // Forge's words
        }
        return t;
    }

    /** What this script line says when it makes tokens for its own player, without reminder text; "" for any other line. */
    private static String tokenText(String l) {
        int at = l.indexOf("SpellDescription$ ");
        if (at < 0 || !l.contains("$ Token |") || l.contains("StackDescription$ ") || l.contains("TokenOwner$ ") && !l.contains("TokenOwner$ You ")) return "";
        int end = l.indexOf(" | ", at);
        return l.substring(at + 18, end < 0 ? l.length() : end).replaceAll("\\s*\\([^)]*\\)", "").trim();
    }

    /** A card's "you" told about this player: "Alice gains", "they control", "their hand". Quoted text stays. null = "they" could be somebody else. */
    private static String toldOf(String said, String who, boolean others) {
        if (who.equals("You")) return said;
        String[] part = said.split("\"", -1);
        for (int i = 0; i < part.length; i += 2) {
            String p = replaceEach(YOU_DOES.matcher(part[i]), m -> Matcher.quoteReplacement(who + " " + m.group(1) + (m.group(1).matches("may|controlled") ? "" : "s")));
            if (others && p.matches("(?s).*\\b[Yy]ou(?:r|rs)?\\b.*")) return null;
            part[i] = p.replaceAll("\\byou(?=[.,;]|$)", "them").replaceAll("\\byou(?=rs?\\b)", "thei").replaceAll("\\bYou(?=rs?\\b)", "Thei").replaceAll("\\byou\\b", "they").replaceAll("\\bYou\\b", "They");
        }
        return String.join("\"", part);
    }

    /** The abilities, triggers and parts of this card's script; none when the name isn't a card. */
    private static List<String> scriptLines(String cardName) {
        List<String> lines = new java.util.ArrayList<>();
        forge.card.CardRules r = forge.StaticData.instance().getCommonCards().getRules(cardName, true);
        // a modal trigger: "At the beginning of your end step, Sylvan Scavenging - You create ..."; a prompt: "Alice: Cut In - ..."
        while (r == null && cardName.matches(".*?[,:] .+")) {
            cardName = cardName.replaceFirst("^.*?[,:] ", "");
            r = forge.StaticData.instance().getCommonCards().getRules(cardName, true);
        }
        if (r != null) for (forge.card.ICardFace f : r.getAllFaces()) {
            if (f == null) continue;
            f.getAbilities().forEach(lines::add);
            f.getTriggers().forEach(lines::add);
            f.getVariables().forEach(e -> lines.add(e.getValue()));
        }
        return lines;
    }

    private static final Map<String, String> PLACES = new ConcurrentHashMap<>();
    private static final Pattern LIB_POS = Pattern.compile("LibraryPosition\\$\\s*(-?\\d+)");

    /**
     * Where this card's library search puts the card back: "on top of their library" (Forge's default, LibraryPosition 0:
     * Enlightened / Mystical / Worldly / Vampiric Tutor...), "on the bottom of their library" (-1), "third from the top of
     * their library" (2: Long-Term Plans). From the card's script; the default when the name isn't a card.
     */
    static String libraryPlace(String cardName) {
        return PLACES.computeIfAbsent(cardName, LogWords::placeOf);
    }

    private static String placeOf(String cardName) {
        try {
            forge.card.CardRules r = forge.StaticData.instance().getCommonCards().getRules(cardName, true);
            if (r != null) for (forge.card.ICardFace f : r.getAllFaces()) {
                if (f == null) continue;
                List<String> lines = new java.util.ArrayList<>();
                f.getAbilities().forEach(lines::add);
                f.getTriggers().forEach(lines::add);
                f.getVariables().forEach(e -> lines.add(e.getValue()));
                for (String l : lines) {
                    if (!l.contains("Origin$ Library") || !l.contains("Destination$ Library") || l.contains("Defined$")
                            || l.contains("ChangeZoneAll")) continue;
                    Matcher p = LIB_POS.matcher(l);
                    int pos = p.find() ? Integer.parseInt(p.group(1)) : 0;
                    if (pos == 0) return "on top of their library";
                    if (pos < 0) return "on the bottom of their library";
                    String[] nth = { "", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth" };
                    return (pos < nth.length ? nth[pos] : (pos + 1) + "th") + " from the top of their library";
                }
            }
        } catch (RuntimeException e) {
            // not a card name: the usual place
        }
        return "on top of their library";
    }

    // ---- the face-down reveal (CR 708.9: a face-down permanent or spell leaving is revealed)
    private static final Pattern FACE_DOWN_LEAVES = Pattern.compile(
            "(?i)^Face-down card leaves (?:the )?(?:.{1,40}?'s |your |their )?(battlefield|stack):\\s*(?:.{1,40}?'s |your |their )?"
            + "(graveyard|exile|hand|library|command zone|command)\\.?\\s*$");

    /**
     * "Face-down card leaves the Brannoc's Battlefield: Brannoc's graveyard" (Forge's reveal notice) -> "Brannoc's face-down
     * card (Fell the Mighty) went to their graveyard"; the seat's own card: "Your face-down card (...) went to your
     * graveyard". names = the revealed cards, owner = their owner's name (null: unknown), mine = this seat owns them. Any
     * other text is returned unchanged.
     */
    static String revealNotice(String text, List<String> names, String owner, boolean mine) {
        if (text == null) return null;
        try {
            Matcher m = FACE_DOWN_LEAVES.matcher(text.trim());
            if (!m.matches()) return text;
            boolean spell = m.group(1).equalsIgnoreCase("stack");
            String zone = m.group(2).toLowerCase();
            String what = (mine ? "Your" : owner == null || owner.isBlank() ? "A" : owner + "'s") + " face-down " + (spell ? "spell" : "card")
                    + (names == null || names.isEmpty() ? "" : " (" + String.join(", ", names) + ")");
            String their = mine ? "your" : "their";
            String to = switch (zone) {
                case "graveyard" -> "went to " + their + " graveyard";
                case "exile" -> "was exiled";
                case "hand" -> "returned to " + their + " hand";
                case "library" -> "went into " + their + " library";
                default -> "went to the command zone";
            };
            return what + " " + to;
        } catch (RuntimeException e) {
            return text;
        }
    }

    // ------------------------------------------------------------------ 0.3.3 checklist rows

    /**
     * One game-log entry as the player reads it, or null when there is nothing to read. Two things a line alone can't tell:
     * 0.3.3 (D76: "Turn 22" at the end of a game that ended on turn 44): Forge halves the turn as if there were always two
     * players, so the game's own turn is used. 0.3.3 (D16: an empty "Combat:" line): Forge logs a blocks line even when it
     * lists nothing (a Siege attacked and not blocked, creatures that left): no line.
     */
    static String rawLine(forge.game.Game game, forge.game.GameLogEntry e) {
        String line = e.toString();
        if (e.type() == forge.game.GameLogEntryType.GAME_OUTCOME && e.message() != null && FORGE_TURNS.matcher(e.message()).matches()) {
            try { line = e.type().getCaption() + ": Turn " + game.getPhaseHandler().getTurn(); } catch (RuntimeException x) { /* Forge's number */ }
        }
        return line;
    }

    /** The same entry as the player reads it, or null when there is nothing to read. */
    static String logLine(forge.game.Game game, forge.game.GameLogEntry e) {
        String line = Decider.cleanLog(rawLine(game, e));
        return line == null || line.isBlank() ? null : line;
    }
    private static final Pattern FORGE_TURNS = Pattern.compile("Turn \\d+");

    // D28: the number is written before the shield is used up, so it was always too high (4 left after all 4 were used)
    private static final Pattern SHIELDS = Pattern.compile("\\s*\\bShields remain: -?\\w+");
    // D39: "I — Scry 2. [Added once: Medomai's Prophecy]": only the bracket named the Saga, so its name goes in front
    private static final Pattern CHAPTER = Pattern.compile("(?s)^([IVX]+(?:, [IVX]+)* — .*?)\\s*\\[Added once: ([^\\]]*)\\]");
    private static final Pattern ADDED_ONCE = Pattern.compile("\\s*\\[Added once: [^\\]]*\\]");
    private static final Pattern POISON = Pattern.compile("\\b(\\d+) poison counter(?= from )");   // D42
    // D25: "You unlocks Bottomless Pool's Door" (GameEventDoorChanged)
    private static final Pattern DOOR = Pattern.compile("^(.+? (?:un)?locks) (.+?)(?:'s|') Door$");
    // D52: "Alice voted for If return gets more votes, each player returns ...": the word voted for says it
    private static final Pattern VOTED_LONG = Pattern.compile("(?m)^(.+? voted for )(If \\w+ gets more votes\\b[^\\r\\n]*)");

    /** Decider.cleanLog: the engine's log sentences that only the log has. */
    static String log(String t) {
        if (t.contains("Shields remain")) t = SHIELDS.matcher(t).replaceAll("");
        if (t.contains("[Added once")) t = ADDED_ONCE.matcher(CHAPTER.matcher(t).replaceFirst("$2 - $1")).replaceAll("");
        if (t.contains(" poison counter from ")) t = replaceEach(POISON.matcher(t), m -> m.group(1) + (m.group(1).equals("1") ? " poison counter" : " poison counters"));
        if (t.endsWith(" Door")) t = DOOR.matcher(t).replaceFirst("$1 the $2 door");
        if (t.startsWith("You has restored control over themself")) t = "You have control over yourself again";
        if (t.contains(" voted for If ")) t = replaceEach(VOTED_LONG.matcher(t), m -> Matcher.quoteReplacement(m.group(1) + voteName(m.group(2))));
        return t;
    }

    // ---- messages (HeadlessGui "message": PlayerController.notifyOfValue)

    private static final Pattern VOTE = Pattern.compile("(?s)^(.+?) vote (.*?)\\s*Current Votes:\\s*\\{(.*)\\}\\s*$");
    private static final Pattern VOTES_FOR = Pattern.compile("(?s)(.+?)=\\[([^\\]]*)\\](?:, |$)");
    private static final Pattern VOTE_WORD = Pattern.compile("(?s)^If (\\w+) gets more votes\\b.*");
    private static final Pattern EFFECT_VALUE = Pattern.compile("(?s)^(.+?) effect's value(?: for (.+?))? is (.*)$");
    private static final Pattern PILE = Pattern.compile("(?s)^(.+? chooses?) Pile (\\d+):?\\s*(.*)$");
    private static final Pattern KEPT_HAND = Pattern.compile("^(.+?) (?:has|have) kept a hand of \\d+ cards?\\.?$");

    /**
     * A message from the engine in plain words. "Bob vote Time\r\nCurrent Votes:{Time=[Alice, Bob]}" (D52) -> "Bob votes for
     * Time. Votes so far: Time (Alice, Bob)"; "X effect's value is No valid cards" (D66, NC-3) -> "X found nothing"; "Fact or
     * Fiction effect's value for Alice is Alice chooses Pile 1" (D68) -> "Fact or Fiction: Alice chooses pile 1". Anything
     * else is returned as it was (the caller still cleans it).
     */
    static String message(String raw) {
        if (raw == null) return null;
        try {
            Matcher v = VOTE.matcher(raw);
            if (v.matches()) {
                StringBuilder b = new StringBuilder();
                Matcher f = VOTES_FOR.matcher(v.group(3));
                while (f.find()) b.append(b.length() == 0 ? "" : ", ").append(voteName(f.group(1))).append(" (").append(f.group(2)).append(")");
                return v.group(1) + (v.group(1).equals("You") ? " vote for " : " votes for ") + voteName(v.group(2))
                        + (b.length() == 0 ? "" : ". Votes so far: " + b);
            }
            Matcher e = EFFECT_VALUE.matcher(raw);
            if (!e.matches()) return raw;
            String card = e.group(1), who = e.group(2), value = e.group(3).trim();
            if (value.equals("No valid cards")) return card + " found nothing";
            // D67: Forge sends its "has kept a hand of N cards" sentence when a player AGREED to discard their hand
            // (DiscardEffect), so it said the opposite of what happened
            Matcher k = KEPT_HAND.matcher(value);
            if (k.matches()) return card + ": " + (k.group(1).equals("You") ? "You discard your hand" : k.group(1) + " discards their hand");
            Matcher p = PILE.matcher(value);
            if (p.matches()) {
                String cards = String.join(", ", p.group(3).trim().split("\\s*\\R\\s*"));
                return card + ": " + p.group(1) + " pile " + p.group(2) + (cards.isEmpty() ? "" : " (" + cards + ")");
            }
            String plainWho = who == null ? "" : who.replaceFirst(" \\(\\d+\\)$", "");
            boolean said = plainWho.isEmpty() || plainWho.equals("(null)") || plainWho.equals(card) || value.startsWith(plainWho);
            return card + ": " + value + (said ? "" : " (" + plainWho + ")");
        } catch (RuntimeException x) {
            return raw;
        }
    }

    /** What was voted for: "If embark gets more votes or the vote is tied, ..." -> "Embark". */
    private static String voteName(String option) {
        String o = option.trim();
        Matcher m = VOTE_WORD.matcher(o);
        return m.matches() ? m.group(1).substring(0, 1).toUpperCase() + m.group(1).substring(1) : o;
    }

    /** CO-10: "Transformed on Bob's battlefield" for creatures that were turned face down (Ixidron). */
    static String faceDownNotice(String text, boolean allFaceDown) {
        return allFaceDown && text != null && text.startsWith("Transformed on ") ? "Turned face down" + text.substring("Transformed".length()) : text;
    }

    /**
     * D216: "Ally is going first. You are going 4th." in a Team battle where the ally is on your team: teams take their turns
     * together (CR 805), so the mulligan was decided on wrong information. ours = your team starts; starters = the other
     * team's names otherwise. The question after the blank line stays.
     */
    static String teamFirst(String ask, boolean ours, String starters) {
        if (ask == null) return null;
        int cut = ask.indexOf("\n\n");
        if (cut < 0 || !ask.substring(0, cut).contains("going first")) return ask;
        return (ours ? "Your team goes first." : starters + " go first.\nYour team goes second.") + ask.substring(cut);
    }

    // ---- sentences Forge writes without the part that matters; the card's own text has it

    private static final Pattern NO_LIFE = Pattern.compile("\\b(loses?|gains?) 0 life\\b");
    private static final Pattern LIFE_EQUAL = Pattern.compile("(?i)\\b(lose|gain)s? (life equal to .+?)(?= and (?:you|they|each|that|it|its|draw|gain|lose|create|put|exile)\\b|[.,;(\\n]|$)");
    private static final Pattern ALL_VALID = Pattern.compile("\\b(Untap|Tap|Animate) all valid cards\\b");
    private static final Pattern TAP_ALL = Pattern.compile("(?i)\\b(untap|tap) ((?:all|each) [^.,;(\\n]+)");
    private static final Pattern EACH_VALID = Pattern.compile("\\bon each valid (permanent|card in \\w+)");
    private static final Pattern COUNTER_EACH = Pattern.compile("(?i)\\bcounters? on (each .+?)(?= and (?:they|those|it|you|each|draw|gain|untap)\\b|[.,;(\\n]|$)");
    private static final Pattern COPY_OF_NOTHING = Pattern.compile("\\b(that's a copy|that are copies) of ?(?=[.,])");
    private static final Pattern COPY_OF = Pattern.compile("(?i)\\bthat(?:'s| is| are) (?:a copy|copies) of ([^.,;(\\n]+)");
    private static final Pattern EACH_PLAYER_COPY = Pattern.compile("(?:(?<=^)|(?<=[.\\n] )|(?<=\\n))(Each [^.\\n]*?creates? a token that's a copy of [^.\\n]+)\\.");
    private static final Pattern SWITCHED = Pattern.compile("'s power and toughness are switched\\b");
    private static final Pattern SWITCH = Pattern.compile("\\b([Ss]witch [^.\\n]*?power and toughness[^.\\n]*)");
    private static final Pattern THEN_YOU_CONTROL = Pattern.compile("(chooses? a player\\. )\\S[^.]*? gains? control of ");

    /** True when the text has one of the sentences above (so the card is looked up only then). */
    private static boolean lacksWords(String t) {
        return t.contains(" 0 life") || t.contains(" valid ") || t.contains(" copy of") || t.contains(" copies of") || t.contains(" are switched");
    }

    /**
     * The text with those sentences filled in from the card's own words (oracle; null = not known):
     *   D166, CO-13: Reanimate's "You lose 0 life" (counted before the creature is known) -> "You lose life equal to its mana value";
     *   D71: "Untap all valid cards" -> "Untap all creatures you control"; "on each valid permanent" -> "on each creature you control";
     *   D70: "a token that's a copy of." -> "a token that's a copy of it."; D93: "Twisted Image's power and toughness are
     *   switched" -> "Switch target creature's power and toughness until end of turn" (a creature that switches its own keeps it).
     * When the card's text doesn't settle it (two different phrases), only the engine's "valid" goes.
     */
    static String fromCard(String t, String name, String oracle) {
        String o = oracle == null ? "" : oracle;
        t = replaceEach(NO_LIFE.matcher(t), m -> {
            String what = only(LIFE_EQUAL.matcher(o), 2, m.group(1).substring(0, 4));
            return Matcher.quoteReplacement(what == null ? m.group() : m.group(1) + " " + what);
        });
        t = replaceEach(ALL_VALID.matcher(t), m -> {
            String what = only(TAP_ALL.matcher(o), 2, m.group(1));
            return Matcher.quoteReplacement(m.group(1) + " " + (what == null ? "all affected cards" : what));
        });
        t = replaceEach(EACH_VALID.matcher(t), m -> {
            String what = only(COUNTER_EACH.matcher(o), 1, null);
            return Matcher.quoteReplacement("on " + (what == null ? "each affected " + m.group(1).toLowerCase() : what));
        });
        if (COPY_OF_NOTHING.matcher(t).find()) {
            String all = only(EACH_PLAYER_COPY.matcher(o), 1, null);   // Fractured Identity: not (only) "You"
            if (all != null) t = t.replaceAll("[^.]*? creates? a token that's a copy of ?\\.", Matcher.quoteReplacement(" " + all + ".")).trim();
            String what = only(COPY_OF.matcher(o), 1, null);
            t = replaceEach(COPY_OF_NOTHING.matcher(t), m -> Matcher.quoteReplacement(what != null ? m.group(1) + " of " + what
                    : m.group(1).equals("that's a copy") ? "that's a copy" : "that are copies"));
        }
        if (name != null && SWITCHED.matcher(t).find()) {
            String what = only(SWITCH.matcher(o), 1, null);
            if (what != null && what.matches("(?i).*\\b(target|each|all)\\b.*"))
                t = t.replaceAll(Pattern.quote(name) + "'s power and toughness are switched( until end of turn)?",
                        Matcher.quoteReplacement(what.substring(0, 1).toUpperCase() + what.substring(1)));
        }
        return t;
    }

    /** The one phrase (group g) the pattern finds, or null when there is none or there are different ones. verb = group 1 must start with it. */
    private static String only(Matcher m, int g, String verb) {
        String found = null;
        while (m.find()) {
            if (verb != null && !m.group(1).toLowerCase().startsWith(verb.toLowerCase())) continue;
            String s = m.group(g).trim();
            if (found != null && !found.equalsIgnoreCase(s)) return null;
            found = s;
        }
        return found;
    }

    private static final Map<String, String> ORACLE = new ConcurrentHashMap<>();

    /** The card's rules text (every face), "" when the name isn't a card. */
    private static String oracle(String cardName) {
        return ORACLE.computeIfAbsent(cardName, n -> {
            StringBuilder b = new StringBuilder();
            try {
                forge.card.CardRules r = forge.StaticData.instance().getCommonCards().getRules(n, true);
                if (r != null) for (forge.card.ICardFace f : r.getAllFaces())
                    if (f != null && f.getOracleText() != null) b.append(f.getOracleText().replace("\\n", "\n")).append('\n');
            } catch (RuntimeException e) {
                // no card data: the plain fallback
            }
            return b.toString();
        });
    }

    private static String fillIn(String t) {
        Matcher n = NAME_PREFIX.matcher(t);
        String name = n.find() ? n.group(1) : null;
        if (lacksWords(t)) t = fromCard(t, name, name == null ? null : oracle(name));
        // D64: Wishclaw Talisman's "You choose a player. You gain control of Wishclaw Talisman": the chosen player does (Forge
        // names the one who chose when nobody is chosen yet, or no longer). Only for the card itself changing hands
        if (name != null && t.contains(" control of " + name)) {
            Matcher c = THEN_YOU_CONTROL.matcher(t);
            if (c.find() && t.startsWith(name, c.end())) t = t.substring(0, c.end(1)) + "That player gains control of " + t.substring(c.end());
        }
        return t;
    }

    /** 0.3.3 (G-15: a turn you control with Mindslaver was called "your turn"): the player deciding here, whose turn it is. */
    static String turnOf(forge.game.player.Player p) {
        return p.isControlled() ? p.getName() + "'s turn, controlled by you" : "your turn";
    }
}
