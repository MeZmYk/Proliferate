// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 2026-12-20 owner: the app links back to the Proliferate YouTube channel (Home, About & Help, Support, What's new and
 * the "New here? Watch a quick walkthrough" prompt, common/welcome.js). Registered in LiveTests.
 *   youtubeLinksOpen   the channel and walkthrough links in common/store.js are links the PC app opens in the browser
 *                      (TesterServer.outsideUrl: without youtube.com on its list every button silently did nothing on
 *                      the PC), while look-alike hosts and plain http stay refused
 *   youtubeNoTracking  the promise "no ads, no analytics": no embedded player or iframe anywhere in the app, every
 *                      YouTube link is an ordinary rel="noopener" link, and the prompt keeps the tour's rules (never on
 *                      a --quiet test server or an automated browser, one prompt per launch)
 */
final class YouTubeLinkTests {
    private YouTubeLinkTests() {}

    private static Path app() { return LiveTests.bridge.resolve("web/app"); }
    private static String read(String rel) throws Exception { return Files.readString(app().resolve(rel), StandardCharsets.UTF_8); }

    static void youtubeLinksOpen() throws Exception {
        String store = read("common/store.js");
        Matcher m = Pattern.compile("export const (YOUTUBE_CHANNEL_URL|WALKTHROUGH_URL) = '([^']+)'").matcher(store);
        List<String> urls = new ArrayList<>();
        while (m.find()) urls.add(m.group(2));
        LiveTests.check(!urls.isEmpty() && urls.get(0).startsWith("https://www.youtube.com/@"), "channel link in store.js: " + urls);
        LiveTests.check(store.contains("export const WALKTHROUGH_URL ="), "the walkthrough link is one constant in store.js");
        for (String u : urls) LiveTests.check(u.equals(TesterServer.outsideUrl(u)), "the app opens " + u);
        for (String u : List.of("https://youtu.be/dQw4w9WgXcQ", "https://www.youtube.com/watch?v=dQw4w9WgXcQ", "https://youtube.com/@ProliferateMTG"))
            LiveTests.check(u.equals(TesterServer.outsideUrl(u)), "a walkthrough video link opens: " + u);
        for (String u : List.of("http://www.youtube.com/@ProliferateMTG", "https://youtube.com.example.net/x", "https://notyoutube.com/x",
                "https://www.youtube.com:8443/x", "https://user@www.youtube.com/x"))
            LiveTests.check(TesterServer.outsideUrl(u) == null, "refused: " + u);
    }

    static void youtubeNoTracking() throws Exception {
        List<Path> files;
        try (Stream<Path> s = Files.walk(app())) {
            files = s.filter(p -> p.toString().matches(".*\\.(js|html|css)$")).toList();
        }
        Pattern link = Pattern.compile("<a [^>]*(YOUTUBE_CHANNEL_URL|WALKTHROUGH_URL)[^>]*>");
        int links = 0;
        for (Path p : files) {
            String t = Files.readString(p, StandardCharsets.UTF_8), low = t.toLowerCase();
            LiveTests.check(!low.contains("youtube.com/embed") && !low.contains("youtube-nocookie") && !low.contains("youtube.com/iframe_api"),
                    "no embedded YouTube player: " + p.getFileName());
            Matcher m = link.matcher(t);
            while (m.find()) {
                links++;
                LiveTests.check(m.group().contains("rel=\"noopener\"") && m.group().contains("target=\"_blank\""),
                        "a plain outside link: " + p.getFileName() + " " + m.group());
            }
        }
        LiveTests.check(links >= 6, "links on Home (2), About (2), Support, What's new and the tour question: " + links);
        String w = read("common/welcome.js");
        LiveTests.check(w.contains("navigator.webdriver") && w.contains("st.quiet"), "no prompt for automated browsers or --quiet servers");
        LiveTests.check(w.contains("launchPromptTaken()") && read("common/tour.js").contains("claimLaunchPrompt('tour')"),
                "one prompt per launch, shared with the tour question");
        LiveTests.check(!w.contains("fetch(") && !w.contains("sendBeacon"), "the prompt sends nothing anywhere");
        LiveTests.check(read("shell.js").contains("m.initWelcome()"), "the shell starts the prompt");
    }
}
