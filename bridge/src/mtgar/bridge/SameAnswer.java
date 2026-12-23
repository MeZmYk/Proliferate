// mtg-ar bridge. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.util.HashSet;
import java.util.Set;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import forge.game.Game;
import forge.game.ability.AbilityUtils;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.spellability.SpellAbilityStackInstance;

/**
 * fb-0137 (a player whose opponents drew 100 cards each clicked "Don't pay" 300 times): one answer for all the identical
 * triggers that wait on the stack. One per Decider (one seat), on the game thread; requestStop comes from any thread.
 *
 * Offer: a yes/no or a "you may pay" asked while a trigger resolves, with at least MORE others of the same card and the same
 * text right there on the stack, carries "sameOffer" ({source, count, options: [ids that may be given to all]}). A payment
 * can only be turned down for all: paying is never done for the player. The reply then has "same": true beside its "choose".
 * Run: only the triggers that were on the stack at that moment are answered, by their stack ids; a question with other words
 * is asked as usual, and so is everything else. It ends when the last of them is gone, on Stop, or before a Yes that could
 * take the player's last cards or life. The table shows the counter and Stop of a repeating loop ({"type":"loop"}).
 */
final class SameAnswer {
    static final int MORE = 2;   // this one and two more: three clicks become one

    private final Decider decider;
    private volatile Set<Integer> ids = Set.of();   // the triggers still to answer (requestStop looks from other threads)
    private String source, words, label;
    private int total, done;
    private long lastProgress;
    private int cards, life, cardCost, lifeCost;
    private volatile String stop;   // why, once asked to stop

    SameAnswer(Decider decider) { this.decider = decider; }

    boolean running() { return !ids.isEmpty(); }

    void requestStop(String why) { if (running()) stop = why; }

    /** Something resolved or a step began: with none of them left, it is over (the rest may have been countered). */
    void onEvent(Game game) {
        if (!running() || game == null) return;
        for (SpellAbilityStackInstance si : game.getStack()) if (ids.contains(si.getId())) return;
        end(null);
    }

    /** The answer for this question, or null: ask the player. */
    JsonObject autoReply(String kind, JsonObject q, Game game, Player me) {
        if (!running()) return null;
        if (stop != null) { end(stop); return null; }
        if (game == null || game.isGameOver()) { end("The game is over"); return null; }
        SpellAbilityStackInstance top = resolving(game);
        Set<Integer> left = new HashSet<>();
        for (SpellAbilityStackInstance si : game.getStack()) if (ids.contains(si.getId())) left.add(si.getId());
        if (left.isEmpty()) { end(null); return null; }
        ids = left;
        if (top == null || !ids.contains(top.getId()) || !words.equals(words(kind, q))) return null;
        int id = -1;
        for (JsonElement e : q.getAsJsonArray("options")) if (label.equals(str(e.getAsJsonObject(), "label"))) { id = e.getAsJsonObject().get("id").getAsInt(); break; }
        if (id < 0) return null;
        // what one Yes took is measured on the way: never the last cards or the last life for the player
        int c = LibraryGuard.size(me), l = me == null ? 0 : me.getLife();
        cardCost = Math.max(cardCost, cards - c);
        lifeCost = Math.max(lifeCost, life - l);
        cards = c;
        life = l;
        if (!LibraryGuard.room(c, cardCost)) { end(LibraryGuard.stopped(c, cardCost)); return null; }
        if (lifeCost > 0 && l <= 2 * lifeCost) { end("Stopped before your life runs out"); return null; }
        done++;
        ids.remove(top.getId());
        long now = System.currentTimeMillis();
        if (ids.isEmpty()) end(null);
        else if (now - lastProgress >= LoopRepeat.PROGRESS_MS) { lastProgress = now; decider.send(progress(true, null)); }
        JsonObject r = new JsonObject();
        JsonArray a = new JsonArray();
        a.add(id);
        r.add("choose", a);
        r.addProperty("auto", "same");
        return r;
    }

    /** Before the question goes to the player: "sameOffer" when enough others like it wait. */
    JsonObject decorate(String kind, JsonObject q, Game game) {
        if (game == null || words(kind, q) == null) return q;
        SpellAbilityStackInstance top = resolving(game);
        int n = top == null ? 0 : alike(game, top).size();
        if (n <= MORE) return q;
        JsonArray may = new JsonArray();
        for (JsonElement e : q.getAsJsonArray("options")) {
            JsonObject o = e.getAsJsonObject();
            boolean no = "cancel".equals(str(o, "button")) || str(o, "label").matches("(?i)(?:no|don't)\\b.*");
            // an offer to cast a card ("important") may be turned down for all, never taken for all; a payment the same
            if (no || "confirm".equals(kind) && !bool(q, "important")) may.add(o.get("id"));
        }
        if (may.isEmpty()) return q;
        JsonObject offer = new JsonObject();
        offer.addProperty("source", top.getSourceCard().getName());
        offer.addProperty("count", n);
        offer.add("options", may);
        q = q.deepCopy();
        q.add("sameOffer", offer);
        return q;
    }

    /** After the player's valid reply. */
    void answered(String kind, JsonObject q, JsonObject reply, Game game, Player me) {
        if (!bool(reply, "same") || !q.has("sameOffer")) return;
        SpellAbilityStackInstance top = resolving(game);
        if (top == null || !reply.has("choose")) return;
        JsonElement c = reply.get("choose");
        if (c.isJsonArray()) { if (c.getAsJsonArray().size() != 1) return; c = c.getAsJsonArray().get(0); }
        if (!q.getAsJsonObject("sameOffer").getAsJsonArray("options").contains(c)) return;
        for (JsonElement e : q.getAsJsonArray("options")) if (e.getAsJsonObject().get("id").equals(c)) label = str(e.getAsJsonObject(), "label");
        ids = alike(game, top);
        ids.remove(top.getId());
        source = top.getSourceCard().getName();
        words = words(kind, q);
        total = ids.size() + 1;
        done = 1;
        cards = LibraryGuard.size(me);
        life = me == null ? 0 : me.getLife();
        cardCost = lifeCost = 0;
        stop = null;
        lastProgress = System.currentTimeMillis();
        if (running()) decider.send(progress(true, null));
    }

    private void end(String reason) {
        ids = Set.of();
        stop = null;
        decider.send(progress(false, reason));
    }

    private JsonObject progress(boolean running, String reason) {
        JsonObject m = new JsonObject();
        m.addProperty("type", "loop");
        m.addProperty("same", true);
        m.addProperty("running", running);
        m.addProperty("source", source);
        m.addProperty("mode", "count");
        m.addProperty("done", done);
        m.addProperty("limit", total);
        if (reason != null) m.addProperty("reason", reason);
        return m;
    }

    // ---------------------------------------------------------------- helpers
    /** The trigger that is resolving now (Forge keeps it on top of the stack until it is done), or null. */
    private static SpellAbilityStackInstance resolving(Game game) {
        if (game == null || !game.getStack().isResolving() || game.getStack().isEmpty()) return null;
        SpellAbilityStackInstance top = game.getStack().peek();
        return top != null && top.isTrigger() && top.getSourceCard() != null ? top : null;
    }

    /** The stack ids of every trigger like this one: same player, same card name, same ability (numbers and all), same player asked to pay. */
    private static Set<Integer> alike(Game game, SpellAbilityStackInstance top) {
        Set<Integer> r = new HashSet<>();
        String key = key(top);
        for (SpellAbilityStackInstance si : game.getStack()) if (si.isTrigger() && key.equals(key(si))) r.add(si.getId());
        return r;
    }

    private static String key(SpellAbilityStackInstance si) {
        SpellAbility sa = si.getSpellAbility();
        String text = sa == null || sa.getTrigger() == null ? String.valueOf(sa) : sa.getTrigger().toString();
        return (si.getActivatingPlayer() == null ? -1 : si.getActivatingPlayer().getId()) + "|" + (si.getSourceCard() == null ? "" : si.getSourceCard().getName()) + "|" + text + "|" + payer(sa);
    }

    /** Smothering Tithe while three players draw: each pays for their own draws, so only those are one player's pile. */
    private static String payer(SpellAbility sa) {
        for (SpellAbility a = sa; a != null; a = a.getSubAbility())
            if (a.hasParam("UnlessPayer") && a.getHostCard() != null) return String.valueOf(AbilityUtils.getDefinedPlayers(a.getHostCard(), a.getParam("UnlessPayer"), a));
        return "";
    }

    /** The question's own words (what a "Triggered by" line names may differ), or null: never one for a whole pile. */
    private static String words(String kind, JsonObject q) {
        if (q == null || !q.has("options") || !("confirm".equals(kind) || "payMana".equals(kind) && bool(q, "optional"))) return null;
        String p = str(q, "prompt");
        if ("payMana".equals(kind)) p = p.replaceAll("(?:\\{[^}]*\\})+", "{}");   // a land tapped first leaves less to pay: still the same question
        if (bool(q, "reveal") || bool(q, "commanderMove") || p.toLowerCase(java.util.Locale.ROOT).contains("lose the game")) return null;
        return kind + "|" + CycleRepeat.steady(p).replaceAll("#\\d+", "#").replaceAll("\\s+", " ").trim();
    }

    private static boolean bool(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonPrimitive() && o.get(k).getAsJsonPrimitive().isBoolean() && o.get(k).getAsBoolean();
    }

    private static String str(JsonObject o, String k) { return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : ""; }
}
