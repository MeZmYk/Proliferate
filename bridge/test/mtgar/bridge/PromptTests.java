// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import static mtgar.bridge.LiveTests.check;
import static mtgar.bridge.LiveTests.game;
import static mtgar.bridge.LiveTests.isDecision;
import static mtgar.bridge.LiveTests.policy;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonObject;

/**
 * R16 prompt (owner: "the panel says 'select target player or planeswalker' and does not say what the card does"): every
 * target question carries "abilityText", the ability's own words with the card's name and X filled in.
 * Env R16_DUMP=folder: each target decision is also written there as a fixture (for the table's standalone page).
 */
final class PromptTests {
    private PromptTests() {}

    static void abilityText() throws Exception {
        ScriptPolicy you = EngineQaTests.smart(null,
                "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Ravenous Chupacabra'}",
                "{'kind':'target','pick':'Hill Giant'}",
                "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Rancor'}",
                "{'kind':'target','pick':'Captain Sisay'}",
                "{'kind':'priority','if':{'stack':'empty'},'pick':'Activate Prodigal Pyromancer'}",
                "{'kind':'target','pick':'Opponent'}",
                "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Lightning Bolt'}",
                "{'kind':'target','pick':'Opponent'}", "{'kind':'target','pick':'Opponent'}",
                "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Boros Charm'}",
                "{'kind':'choose','pick':'deals 4 damage'}",
                "{'kind':'target','pick':'Opponent'}", "{'kind':'target','pick':'Opponent'}",
                "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Jaya'}",
                "{'kind':'number','number':2}",
                "{'kind':'target','pick':'Grizzly Bears'}", "{'kind':'target','pick':'Opponent'}",
                "{'kind':'target','pick':'OK'}", "{'kind':'target','pick':'Opponent'}",
                "{'concede':true,'if':{'turn':2}}");
        game("r16-prompt.state", you, policy("{'concede':true,'if':{'turn':3}}"));
        List<String> seen = new ArrayList<>();
        String dump = System.getenv("R16_DUMP");
        int n = 0;
        for (JsonObject d : EngineQaTests.questions(you)) {
            if (isDecision(d, "payMana")) continue;
            String src = d.has("source") ? ScriptPolicy.str(d.getAsJsonObject("source"), "name") : "-";
            String at = d.has("abilityText") ? d.get("abilityText").getAsString() : null;
            System.out.println("  Q " + ScriptPolicy.str(d, "kind") + " source=" + src + " abilityText=" + at
                    + (d.has("abilityTrigger") ? " trigger=" + d.get("abilityTrigger").getAsString() : "") + " prompt=" + ScriptPolicy.str(d, "prompt"));
            if (isDecision(d, "target")) seen.add(src + " | " + at);
            if (dump != null && (isDecision(d, "target") || isDecision(d, "choose"))) {
                com.google.gson.JsonArray arr = new com.google.gson.JsonArray();
                arr.add(d);
                java.nio.file.Files.writeString(java.nio.file.Path.of(dump, "r16-" + (++n) + "-" + ScriptPolicy.str(d, "kind") + ".json"), arr.toString());
            }
        }
        check(seen.contains("Lightning Bolt | Lightning Bolt deals 3 damage to any target."), "Lightning Bolt's text: " + seen);
        check(seen.contains("Balefire Liege | Balefire Liege deals 3 damage to target player or planeswalker."), "Balefire Liege's trigger: " + seen);
        check(seen.contains("Boros Charm | Boros Charm deals 4 damage to target player or planeswalker."), "Boros Charm's chosen mode: " + seen);
        check(seen.contains("Jaya's Immolating Inferno | Jaya's Immolating Inferno deals 2 damage to each of up to three targets."), "Jaya with X=2: " + seen);
        check(seen.stream().anyMatch(s -> s.startsWith("Ravenous Chupacabra | Destroy target creature an opponent controls")), "Chupacabra's ETB trigger: " + seen);
        check(seen.stream().anyMatch(s -> s.startsWith("Rancor | Enchant creature. Enchanted creature gets +2/+0 and has trample.")), "Rancor's aura target: " + seen);
        check(seen.contains("Prodigal Pyromancer | Prodigal Pyromancer deals 1 damage to any target."), "an activated ability, without its cost: " + seen);
        for (String s : seen) check(!s.endsWith("| null") && !s.contains("CARDNAME"), "every target question has a text: " + s);
    }
    /** More kinds: a copy's new targets, divided damage, a graveyard target, a sacrifice choice, Fireball. */
    static void abilityTextMore() throws Exception {
        ScriptPolicy you = EngineQaTests.smart(null,
                "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Shock'}",
                "{'kind':'target','pick':'Raging Goblin'}",
                "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Rolling Thunder'}",
                "{'kind':'number','number':4}",
                "{'kind':'target','pick':'Opponent'}", "{'kind':'target','pick':'Hill Giant'}", "{'kind':'target','pick':'OK'}",
                "{'kind':'divide','amounts':{'Opponent':1,'Hill Giant':3}}",
                "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Raise Dead'}",
                "{'kind':'target','pick':'Grizzly Bears'}",
                "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Fleshbag Marauder'}",
                "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Fireball'}",
                "{'kind':'number','number':2}",
                "{'kind':'target','pick':'Opponent'}", "{'kind':'target','pick':'OK'}",
                "{'concede':true,'if':{'turn':2}}");
        game("r16-prompt2.state", you, policy("{'concede':true,'if':{'turn':3}}"));
        List<String> seen = new ArrayList<>();
        String dump = System.getenv("R16_DUMP");
        int n = 0;
        for (JsonObject d : EngineQaTests.questions(you)) {
            if (isDecision(d, "payMana") || isDecision(d, "attack")) continue;
            String src = d.has("source") ? ScriptPolicy.str(d.getAsJsonObject("source"), "name") : "-";
            String at = d.has("abilityText") ? d.get("abilityText").getAsString() : null;
            System.out.println("  Q " + ScriptPolicy.str(d, "kind") + " source=" + src + " abilityText=" + at + " prompt=" + ScriptPolicy.str(d, "prompt").replace('\n', ' '));
            seen.add(ScriptPolicy.str(d, "kind") + " " + src + " | " + at);
            if (dump != null && !isDecision(d, "confirm") && !isDecision(d, "mulligan")) {
                com.google.gson.JsonArray arr = new com.google.gson.JsonArray();
                arr.add(d);
                java.nio.file.Files.writeString(java.nio.file.Path.of(dump, "r16b-" + (++n) + "-" + ScriptPolicy.str(d, "kind") + ".json"), arr.toString());
            }
        }
        check(seen.stream().anyMatch(s -> s.startsWith("target Rolling Thunder | Rolling Thunder deals 4 damage divided as you choose")), "Rolling Thunder, X=4: " + seen);
        check(seen.stream().anyMatch(s -> s.startsWith("target Raise Dead | Return target creature card from your graveyard to your hand")), "Raise Dead: " + seen);
        check(seen.contains("divide Rolling Thunder | Rolling Thunder deals 4 damage divided as you choose among any number of targets."), "the divide question too: " + seen);
        check(seen.contains("select Fleshbag Marauder | Each player sacrifices a creature."), "a sacrifice from a trigger: " + seen);
        check(seen.contains("target Fireball | Fireball deals 2 damage divided evenly, rounded down, among any number of targets."), "Fireball, X=2: " + seen);
    }
}
