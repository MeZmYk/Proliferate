// Forge (https://github.com/Card-Forge/forge), GPL-3.0-or-later. Changed for Proliferate (fb-0200): the game log says what each player chose.
package forge.game.ability.effects;

import com.google.common.collect.ImmutableMap;
import com.google.common.collect.Lists;
import forge.game.GameLogEntryType;
import forge.game.ability.AbilityUtils;
import forge.game.ability.SpellAbilityEffect;
import forge.game.card.Card;
import forge.game.event.GameEventAddLog;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class VillainousChoiceEffect extends SpellAbilityEffect {
    @Override
    public void resolve(SpellAbility sa) {
        final List<SpellAbility> abilities = Lists.newArrayList(sa.getAdditionalAbilityList("Choices"));
        final int amount = extractAmount(sa);
        String prompt = sa.getParamOrDefault("ChoicePrompt", "Villainous Choice by " + sa.getActivatingPlayer());
        Card source = sa.getHostCard();

        for (Player p : getDefinedPlayersOrTargeted(sa)) {
            int choiceAmount = p.getAdditionalVillainousChoices() + 1;

            // For the AI chooseSAForEffect really should take the least good ability. Currently it just takes the first
            List<SpellAbility> chosenSAs = Lists.newArrayList();
            for(int i = 0; i < choiceAmount; i++) {
                // This is a loop because you can choose the same abilities multiple times
                 chosenSAs.addAll(p.getController().chooseSpellAbilitiesForEffect(abilities, sa, prompt, amount, ImmutableMap.of()));
            }

            for (SpellAbility chosenSA : chosenSAs) {
                // Proliferate (fb-0200): before it happens, as nothing else says whose choice it was
                source.getGame().fireEvent(new GameEventAddLog(GameLogEntryType.STACK_RESOLVE, (isYou(p.getName()) ? "Your" : p.getName() + "'s")
                        + " villainous choice (" + source.getName() + "): " + inWords(chosenSA.getParamOrDefault("SpellDescription", chosenSA.getDescription()),
                        p.getName(), sa.getActivatingPlayer().getName(), source.getName())));
                source.addRemembered(p);
                AbilityUtils.resolve(chosenSA);
                source.removeRemembered(p);
            }
        }
    }

    // Proliferate: the player who chose, and "you", as the scripts of these cards write them
    private static final Pattern CHOOSER = Pattern.compile("\\b(?:Opponent that lost 3 or more life|Targeted creature's owner|(?:[Tt]argeted|[Tt]hat) opponent|[Tt]hat player|[Oo]pponent)\\b");
    private static final Pattern YOU_DO = Pattern.compile("\\b[Yy]ou (may|[a-z]+)\\b");

    private static boolean isYou(final String name) {
        return "You".equals(name);
    }

    /** "You draw a card." chosen by Bob for Alice's card: "Alice draws a card." Everybody at the table reads the same line. */
    static String inWords(final String text, final String chooser, final String controller, final String card) {
        String t = text.replace("CARDNAME", card);
        if (!isYou(controller)) {
            t = t.replaceAll("\\byour opponents\\b", Matcher.quoteReplacement(controller + "'s opponents"));
            final StringBuffer b = new StringBuffer();
            final Matcher m = YOU_DO.matcher(t);
            while (m.find()) {
                m.appendReplacement(b, Matcher.quoteReplacement(controller + " " + (m.group(1).equals("may") ? "may" : m.group(1) + "s")));
            }
            t = m.appendTail(b).toString().replaceAll("\\byour\\b", "their");
        }
        t = CHOOSER.matcher(t).replaceAll(Matcher.quoteReplacement(isYou(chooser) ? "you" : chooser));
        return (t.startsWith("you ") ? "You " + t.substring(4) : t).replace(" you controls", " you control");
    }
}
