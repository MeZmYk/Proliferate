/*
 * Proliferate: Copyright (C) 2026 Smiles.
 *
 * This program is free software: you can redistribute it and/or modify it under the terms of the
 * GNU General Public License as published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 */
package mtgar.bridge;

import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.Charset;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static mtgar.bridge.LiveTests.check;

/**
 * 0.3.3: a test board with a card, token or line that Forge doesn't know FAILS its test. Forge leaves such a card out and
 * plays on ("Elrond, Moon Reader" for Moon-Reader), so the board proved nothing, pass or fail. Boards reach the game in some
 * 50 ways (LiveGame.play from every test class, scenario files, boards joined from parts, GameState itself), but every one is
 * read by Forge's GameState, and it says on System.err what it left out. So LiveTests.run listens there: Forge's own answer,
 * after its own rules for |Tapped, |Set:, tokens, faces, accents and capitals, and a new test can't forget to ask.
 */
final class BoardNames {
    private BoardNames() {}

    // the words of forge.game.GameState (processCardsForZone, precast, merged and melded cards, parseLine, getPlayerState)
    private static final Pattern CARD = Pattern.compile("ERROR: Tried to create a non-existent (?:card|token) named (.*?)(?: \\(set: | \\(as a | when loading)"
            + "|ERROR: Could not find a card with (?:name|ID) (.*?) to precast!");
    private static final Pattern KEY = Pattern.compile("Unknown (?:player state )?key: ([^\\r\\n]*)");
    /** Part of a precast or putonstack line that Forge skips. */
    private static final Pattern SKIPPED = Pattern.compile("ERROR: ((?:Unable to (?:find|generate)|Could not locate)[^\\r\\n]*)");
    private static final Set<String> cards = new LinkedHashSet<>(), keys = new LinkedHashSet<>(), skipped = new LinkedHashSet<>();

    /** Listens from now on. Asked again before every test: another one may have changed System.err. */
    static void watch() {
        if (!(System.err instanceof Ear)) System.setErr(new Ear(System.err));
    }

    /** What Forge left out since the last time this was asked, as the test's failure; null = nothing. */
    static synchronized AssertionError wrong() {
        if (cards.isEmpty() && keys.isEmpty() && skipped.isEmpty()) return null;
        List<String> said = new java.util.ArrayList<>();
        if (!cards.isEmpty()) said.add("UNKNOWN CARD in the test board: " + String.join("; ", cards));
        if (!keys.isEmpty()) said.add("UNKNOWN LINE in the test board: " + String.join("; ", keys));
        if (!skipped.isEmpty()) said.add("SKIPPED in the test board: " + String.join("; ", skipped));
        cards.clear();
        keys.clear();
        skipped.clear();
        return new AssertionError(String.join(". ", said) + " (Forge left it out, so this test proves nothing)");
    }

    /** For the programs with a main of their own (PayAudit, PreconSoakRepro, ...): said at the end, and the exit code is 1. */
    static void watchToTheEnd() {
        watch();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            AssertionError e = wrong();
            if (e == null) return;
            System.out.println("FAIL " + e.getMessage());
            System.out.flush();
            Runtime.getRuntime().halt(1);
        }, "board-names"));
    }

    private static synchronized void hear(String s) {
        for (Matcher m = CARD.matcher(s); m.find();) cards.add(m.group(1) != null ? m.group(1) : m.group(2));
        for (Matcher m = KEY.matcher(s); m.find();) keys.add(m.group(1));
        for (Matcher m = SKIPPED.matcher(s); m.find();) skipped.add(m.group(1));
    }

    /** System.err as it was, and listened to. By bytes, not println: LeaveTests puts a stream of its own around this one. */
    private static final class Ear extends PrintStream {
        Ear(PrintStream to) {
            super(new OutputStream() {
                @Override public void write(int b) { to.write(b); }
                @Override public void write(byte[] b, int from, int n) {
                    to.write(b, from, n);
                    hear(new String(b, from, n, Charset.defaultCharset()));   // Forge prints each message in one go
                }
                @Override public void flush() { to.flush(); }
            }, true);
        }
    }

    /** The check itself: unknown names are heard wherever they stand, and the special forms the boards use are not. */
    static void boardNames() throws Exception {
        List<LiveGame.Seat> seats = List.of(new LiveGame.Seat("You", "mono-green.dck", null), new LiveGame.Seat("Opponent", "mono-red.dck", null));
        String lib = String.join(";", java.util.Collections.nCopies(10, "Forest"));
        List<String> good = List.of("# a comment", "turn=1", "activeplayer=p0", "activephase=MAIN1", "p0life=20", "p1life=20", "p0library=" + lib, "p1library=" + lib,
                "p0hand=forest;Juz\u00e1m Djinn;Juzam Djinn", "p1hand=", "p0battlefield=Grizzly Bears|Id:7|Tapped;Rancor|AttachedTo:7;T:c_a_treasure_sac;Forest|Set:M21",
                "p1graveyard=Fire // Ice;Brazen Borrower;Petty Theft", "p1exile=Elrond, Moon-Reader");
        LiveGame.play(LiveTests.decksDir(), seats, 42, good, forge.game.GameType.Constructed, 1, 60);
        AssertionError none = wrong();
        System.out.println("  known cards in every form: " + (none == null ? "nothing said" : none.getMessage()));

        List<String> bad = new java.util.ArrayList<>(good);
        bad.set(8, "p0hand=Forest;Elrond, Moon Reader|Tapped");
        bad.set(10, "p0battlefield=Grizzly Baers|Set:M21;T:c_a_no_such_token;Forest");
        bad.add("p1putonstack=Lightning Blot");
        bad.add("p0precast=Grizzly Bears:NoSuchPart");
        bad.add("p1gravyard=Forest");
        LiveGame.play(LiveTests.decksDir(), seats, 42, bad, forge.game.GameType.Constructed, 1, 60);
        AssertionError all = wrong();
        System.out.println("  unknown ones: " + (all == null ? "nothing said" : all.getMessage()));
        check(none == null, "known cards are not refused: " + none);
        check(all != null, "unknown cards are heard");
        for (String n : List.of("UNKNOWN CARD in the test board: ", "Elrond, Moon Reader", "Grizzly Baers", "T:c_a_no_such_token", "Lightning Blot", "UNKNOWN LINE in the test board: p1gravyard", "SKIPPED in the test board: Unable to find SVar NoSuchPart"))
            check(all.getMessage().contains(n), "\"" + n + "\" is said: " + all.getMessage());
        check(wrong() == null, "said once, not again for the next test");
    }
}
