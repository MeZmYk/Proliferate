// Proliferate. Copyright (C) 2026 Smiles. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;

import com.google.gson.JsonObject;

import static mtgar.bridge.LiveTests.check;

/**
 * 0.3.3 (J-38): the server took your page's first join, but its welcome never arrived, so the page has no token. Its next try was
 * told "that seat is not available" and you were locked out of your own game. The page now sends a random "key" with its first
 * join; a later join with the same key takes the seat back.
 *   joinSameKey   the same key = in, with your open question; no key, another key, a friend's seat = refused as before
 *                 and when both joins of a page arrive while the game holds the seat, the newer connection has it afterwards
 *   joinKeyOrder  a stuck join that arrives late, a duplicated tab, an old token first, a rematch, and the next game's server
 */
class JoinKeyTests {
    private static final String KEY = "k-3f9a1c5e7b2d4f60", OTHER = "k-00000000000000ff", FRIEND = "friend-token-1234567890";

    static void sameKey() throws Exception {
        PrintStream err = System.err;
        ByteArrayOutputStream said = new ByteArrayOutputStream();
        int port = OnlineTests.freePort();
        WebSocketServer server = new WebSocketServer("127.0.0.1", port);
        Channel you = server.seat(1, "You");
        server.seat(2, "Gus", FRIEND);
        String url = "ws://127.0.0.1:" + port + "/";
        System.setErr(new PrintStream(said, true, "UTF-8"));
        try {
            server.start();
            // the first join: nobody reads its welcome, and the server thinks that connection is alive
            OnlineTests.Ws first = join(url, "'seat':1,'key':'" + KEY + "'");
            check(first.nextOfType("welcome", 5000) != null, "reached: the server took the first join");
            you.send(OnlineTests.obj("{'type':'decision','seq':7,'kind':'priority','options':[]}"));
            refused(url, "'seat':1", "no key");
            refused(url, "", "no seat and no key");
            refused(url, "'seat':1,'key':'" + OTHER + "'", "another key");
            refused(url, "'key':'" + OTHER + "'", "another key, no seat");
            refused(url, "'seat':1,'key':['" + KEY + "']", "a key that isn't a text");
            check(first.closeCode < 0, "none of them took the seat from the first connection");

            OnlineTests.Ws second = join(url, "'key':'" + KEY + "'");   // as table.js joins: without a seat number
            JsonObject w = second.nextOfType("welcome", 5000);
            check(w != null && w.get("seat").getAsInt() == 1 && w.has("rejoined") && w.has("token"), "the same key takes the seat back: " + w + " " + second.skipped);
            check(!w.toString().contains(KEY), "the key is sent to nobody: " + w);
            JsonObject open = second.nextOfType("decision", 5000);
            check(open != null && open.get("seq").getAsInt() == 7, "your open question comes again: " + open);
            check(first.waitClosed(5000) && first.closeCode == 4000, "the first connection is dropped: " + first.closeCode);
            second.send("{\"seq\":7,\"choose\":[0]}");
            JsonObject answer = java.util.concurrent.CompletableFuture.supplyAsync(you::receive).get(20, java.util.concurrent.TimeUnit.SECONDS);
            check(answer != null && answer.has("choose"), "your answer reaches the game: " + answer);

            // the server noticed the loss (the seat stands empty): only its own page comes back
            second.abort();
            for (int i = 0; i < 100 && !said.toString("UTF-8").contains("disconnected"); i++) Thread.sleep(50);
            check(said.toString("UTF-8").contains("disconnected"), "reached: the server noticed that the connection is gone");
            refused(url, "'seat':1", "an empty seat, no key");
            refused(url, "'seat':1,'key':'" + OTHER + "'", "an empty seat, another key");
            OnlineTests.Ws third = join(url, "'seat':1,'key':'" + KEY + "'");
            w = third.nextOfType("welcome", 5000);
            check(w != null && w.has("rejoined"), "the same key again: " + w);
            OnlineTests.Ws fourth = join(url, "'token':'" + ScriptPolicy.str(w, "token") + "'");
            check(fourth.nextOfType("welcome", 5000) != null, "the token works as before");

            // a friend's seat belongs to its token alone, whatever key came with it
            refused(url, "'seat':2,'key':'" + KEY + "'", "your key on a friend's seat");
            OnlineTests.Ws gus = join(url, "'token':'" + FRIEND + "','key':'" + OTHER + "'");
            check(gus.nextOfType("welcome", 5000) != null, "reached: the friend is in");
            refused(url, "'seat':2,'key':'" + OTHER + "'", "a key sent along with a friend's token");
            check(!said.toString("UTF-8").contains(KEY) && !said.toString("UTF-8").contains(OTHER), "no key in the log");
        } finally {
            System.setErr(err);
            server.stop();
        }
        // no key, too short to be random, or longer than any page sends: the first join works, and nothing is remembered
        for (String key : new String[] { null, "short", "x".repeat(101) }) {
            int p = OnlineTests.freePort();
            WebSocketServer s = new WebSocketServer("127.0.0.1", p);
            s.seat(1, "You");
            s.start();
            try {
                String u = "ws://127.0.0.1:" + p + "/", with = "'seat':1" + (key == null ? "" : ",'key':'" + key + "'");
                check(join(u, with).nextOfType("welcome", 5000) != null, "the first join works: " + with);
                refused(u, with, "the same again, not a usable key: " + key);
                refused(u, "'seat':1,'key':'" + KEY + "'", "a key that comes later");
            } finally { s.stop(); }
        }
        twoAtOnce();
    }

    static void order() throws Exception {
        String join = "{'type':'join','key':'" + KEY + "'}", board = "'state':{'you':'You','stack':[],'players':[{'name':'You'}]}";
        int port = OnlineTests.freePort();
        String url = "ws://127.0.0.1:" + port + "/";
        WebSocketServer server = new WebSocketServer("127.0.0.1", port);
        Channel you = server.seat(1, "You");
        server.start();
        try {
            // these came in first, their joins are held up on the way (90 s were seen; only the order counts, so nobody waits here)
            OnlineTests.Ws stuck = OnlineTests.Ws.open(url), stuckToken = OnlineTests.Ws.open(url), older = OnlineTests.Ws.open(url);
            // nearly everybody who has played before: the last game's token first, then a join without one on the same connection
            OnlineTests.Ws first = join(url, "'token':'the-last-games-token'");
            JsonObject m = first.nextOfType("error", 5000);
            check(m != null && m.toString().contains("unknown token"), "reached: the old token is unknown: " + m);
            first.send(OnlineTests.obj(join));
            m = first.nextOfType("welcome", 5000);
            check(m != null && !m.has("rejoined") && !m.has("state"), "a first join with a key is a normal join, also after an unknown token: " + m);
            String token = ScriptPolicy.str(m, "token");
            you.send(OnlineTests.obj("{'type':'decision','seq':7,'kind':'priority','options':[]," + board + "}"));

            OnlineTests.Ws tab = join(url, "'key':'" + KEY + "'");   // a duplicated tab has the same key: the later one plays
            m = tab.nextOfType("welcome", 5000);
            check(m != null && m.has("rejoined") && m.has("state") && token.equals(ScriptPolicy.str(m, "token")), "that first join's key counts, with the board: " + m);
            check(tab.nextOfType("decision", 5000) != null, "and the open question");
            check(first.waitClosed(5000) && first.closeCode == 4000, "the earlier tab is told and closed: " + first.closeCode);

            stuck.send(OnlineTests.obj(join));   // the held-up join arrives now
            m = stuck.nextOfType("error", 5000);
            check(m != null && m.toString().contains("that seat is not available"), "a late older join doesn't take the seat from the newer connection: " + m + " " + stuck.skipped);
            stuck.send("{\"seq\":7,\"choose\":[9]}");
            check(stuck.nextOfType("error", 5000) != null, "nor does an answer behind it count");
            stuckToken.send(OnlineTests.obj("{'type':'join','token':'" + token + "'}"));   // a second one comes loose right behind it, with the token
            m = stuckToken.nextOfType("replaced", 5000);   // (an "error" would make the page throw its token away)
            check(m != null && stuckToken.skipped.isEmpty(), "nor does one with the token, which is told what a replaced one is told: " + m + " " + stuckToken.skipped);
            check(stuckToken.waitClosed(5000) && stuckToken.closeCode == 4000 && stuckToken.in.isEmpty(), "and closed the same way: " + stuckToken.closeCode + " " + stuckToken.in);
            check(tab.next(700) == null && tab.closeCode < 0, "the newer one hears nothing of all this and stays");
            tab.send("{\"seq\":7,\"choose\":[0]}");
            JsonObject answer = java.util.concurrent.CompletableFuture.supplyAsync(you::receive).get(20, java.util.concurrent.TimeUnit.SECONDS);
            check(answer != null && answer.toString().contains("[0]"), "its answer is the one the game reads: " + answer);

            // the newer connection is gone: the older one may have the seat, nobody is locked out
            tab.abort();
            m = null;
            for (int i = 0; i < 100 && m == null; i++) {   // (refused until the server has noticed)
                older.send(OnlineTests.obj(join));
                JsonObject r = OnlineTests.obj(String.valueOf(older.next(5000)));
                if ("welcome".equals(ScriptPolicy.str(r, "type"))) m = r;
                else Thread.sleep(50);
            }
            check(m != null && m.has("rejoined"), "an older connection gets the seat once the newer one is closed: " + m);
            OnlineTests.Ws byToken = join(url, "'token':'" + token + "'");
            check(byToken.nextOfType("welcome", 5000) != null && older.waitClosed(5000) && older.closeCode == 4000, "a newer one with the token takes it, as always");

            // a rematch on the same seats: whoever comes back with the key gets nothing of the last game
            you.send(OnlineTests.obj("{'type':'gameOver','winner':'You'," + board + "}"));
            you.onSettings(s -> { });   // what LiveGame.play does first
            OnlineTests.Ws again = join(url, "'key':'" + KEY + "'");
            m = again.nextOfType("welcome", 5000);
            check(m != null && !m.has("state") && again.next(500) == null, "back between the rematch and its first board: no old board, question or result: " + m);
        } finally { server.stop(); }
        // the next game has a server of its own: the page's key is new there
        port = OnlineTests.freePort();
        server = new WebSocketServer("127.0.0.1", port);
        server.seat(1, "You");
        server.start();
        try {
            JsonObject m = join("ws://127.0.0.1:" + port + "/", "'key':'" + KEY + "'").nextOfType("welcome", 5000);
            check(m != null && !m.has("rejoined") && !m.has("state"), "the same key in the next game is a normal first join: " + m);
        } finally { server.stop(); }
    }

    private static void twoAtOnce() throws Exception {
        for (int round = 0; round < 12; round++) {
            boolean token = round % 2 == 1;
            int port = OnlineTests.freePort();
            String url = "ws://127.0.0.1:" + port + "/", at = "round " + round + (token ? ", token: " : ", key: ");
            WebSocketServer server = new WebSocketServer("127.0.0.1", port);
            Channel you = server.seat(1, "You");
            server.start();
            try {
                String says = "{'type':'join','key':'" + KEY + "'}";
                if (token) {
                    OnlineTests.Ws w = join(url, "'key':'" + KEY + "'");
                    says = "{'type':'join','token':'" + ScriptPolicy.str(w.nextOfType("welcome", 5000), "token") + "'}";
                }
                OnlineTests.Ws older = OnlineTests.Ws.open(url), newer = OnlineTests.Ws.open(url);
                synchronized (you) {   // as Seat.send does while it writes a big board
                    older.send(OnlineTests.obj(says));
                    Thread.sleep(80);
                    newer.send(OnlineTests.obj(says));
                    Thread.sleep(80);
                }
                check(newer.nextOfType("welcome", 5000) != null, at + "the newer one is in");
                Thread.sleep(200);
                you.send(OnlineTests.obj("{'type':'decision','seq':3,'kind':'priority','options':[]}"));
                check(newer.nextOfType("decision", 5000) != null, at + "the game's question reaches the newer one: " + newer.skipped + " " + newer.closeCode);
                check(newer.closeCode < 0, at + "which stays: " + newer.closeCode);
            } finally { server.stop(); }
        }
    }

    private static OnlineTests.Ws join(String url, String more) {
        OnlineTests.Ws w = OnlineTests.Ws.open(url);
        w.send(OnlineTests.obj("{'type':'join'" + (more.isEmpty() ? "" : "," + more) + "}"));
        return w;
    }

    private static void refused(String url, String more, String what) throws Exception {
        OnlineTests.Ws w = join(url, more);
        JsonObject m = w.nextOfType("error", 5000);
        check(m != null && m.toString().contains("that seat is not available") && w.skipped.isEmpty(), what + ": refused, nothing else: " + m + " " + w.skipped);
        w.abort();
    }
}
