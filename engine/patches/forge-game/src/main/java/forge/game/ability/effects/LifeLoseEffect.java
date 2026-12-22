package forge.game.ability.effects;

import com.google.common.collect.Maps;
import forge.game.ability.AbilityKey;
import forge.game.ability.AbilityUtils;
import forge.game.ability.SpellAbilityEffect;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.TriggerType;
import org.apache.commons.lang3.StringUtils;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class LifeLoseEffect extends SpellAbilityEffect {

    private static final Pattern LOSES_LIFE_EQUAL = Pattern.compile("\\bloses? (life equal to)");

    /* (non-Javadoc)
     * @see forge.game.ability.SpellAbilityEffect#getStackDescription(forge.game.spellability.SpellAbility)
     */
    @Override
    protected String getStackDescription(SpellAbility sa) {
        final StringBuilder sb = new StringBuilder();
        final String amountStr = sa.getParam("LifeAmount");
        final int amount = AbilityUtils.calculateAmount(sa.getHostCard(), amountStr, sa);
        final String spellDesc = sa.getParam("SpellDescription");

        int affected = getTargetPlayers(sa).size();
        sb.append(playersOrDescribed(sa, getTargetPlayers(sa), "Defined"));

        sb.append(affected > 1 ? " each lose " : " loses ");
        // Proliferate 0.3.3 (F-2: Exsanguinate on the stack said "each lose life equal to the life lost this way"): the card's
        // words only when they are about losing life, not from its "You gain life equal to ..."; otherwise the number
        final Matcher lost = spellDesc == null ? null : LOSES_LIFE_EQUAL.matcher(spellDesc);
        if (!StringUtils.isNumeric(amountStr) && lost != null && lost.find()) {
            sb.append(spellDesc.substring(lost.start(1)));
        } else {
            sb.append(amount).append(" life.");
        }

        return sb.toString();
    }

    /* (non-Javadoc)
     * @see forge.game.ability.SpellAbilityEffect#resolve(forge.game.spellability.SpellAbility)
     */
    @Override
    public void resolve(SpellAbility sa) {
        int lifeLost = 0;

        final int lifeAmount = AbilityUtils.calculateAmount(sa.getHostCard(), sa.getParam("LifeAmount"), sa);

        final Map<Player, Integer> lossMap = Maps.newHashMap();
        for (final Player p : getTargetPlayers(sa)) {
            if (!p.isInGame()) {
                continue;
            }
            final int lost = p.loseLife(lifeAmount, false, false, sa);
            if (lost > 0) {
                lossMap.put(p, lost);
            }
            lifeLost = forge.util.BigNum.add(lifeLost, lost);
        }
        sa.setSVar("AFLifeLost", "Number$" + lifeLost);

        if (!lossMap.isEmpty()) { // Run triggers if any player actually lost life
            final Map<AbilityKey, Object> runParams = AbilityKey.mapFromPIMap(lossMap);
            sa.getHostCard().getGame().getTriggerHandler().runTrigger(TriggerType.LifeLostAll, runParams, false);
        }
    }

}
