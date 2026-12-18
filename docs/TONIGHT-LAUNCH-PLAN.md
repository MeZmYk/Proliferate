# Tonight: play-test, then launch (game plan)

Written 2026-12-17. Work top to bottom. Each step says **You** (only you can do it: accounts, keys, publishing) or
**Claude** (ask me in the chat and I'll do it). Nothing is public until Part 4.

What changed since your Desktop copy, area by area with "Try it" pointers:
`docs\release-notes\changes-since-2026-12-14.md`.

---

## Part 0: What your Desktop copy is right now

Your `Desktop\Proliferate` is a **half-upgraded mix**. When you extracted over it, Windows had the app open, so:

| Part | What's there |
| --- | --- |
| `Proliferate.exe`, `app\bridge.jar`, `app\forge.jar` (the program itself) | **Still the Dec 14 22:11 build.** These were locked, so they never updated. |
| `runtime\` (the bundled Java), `README.txt`, about 24 screen files in `home\web\app` | Updated at 00:40 on Dec 17 from the first Dec 17 zip. |

The old program is running with some new screens, so it can misbehave in ways the real build won't. There's no
"upgraded from" record to check. **Don't judge the new version from this folder.** Replace it as described below.

Your decks are safe: they live in `Documents\Proliferate\decks`, not in this folder. Your test reports are in
`Documents\Proliferate\results`, and settings are in your user profile. A fresh folder picks all of them up.

---

## Part 1: Install the test copy (about 5 minutes) · You

Test the **public** build (`online=off`, Play with friends shows "Coming soon"), because that's the one you'd ship.

1. Close Proliferate. Then make sure nothing from the Desktop copy is still running (paste into PowerShell):
   ```powershell
   Get-Process Proliferate, java -ErrorAction SilentlyContinue | Where-Object { $_.Path -like "*Desktop\Proliferate*" } | Stop-Process -Force
   ```
2. Rename `Desktop\Proliferate` to `Desktop\Proliferate-old` (keep it until you're happy).
3. Right-click `E:\Proliferate\dist\Proliferate-0.2.1-windows.zip` and choose **Extract All…** to `Desktop`. You
   should get a fresh `Desktop\Proliferate`.
4. Double-click `Proliferate.exe`. The first start reads the card database, which can take up to a minute.
5. Check: **Settings → About** should say 0.2.1, and **Play with friends** should show the "Coming soon" screen.

Close-fix check: close the window, wait 5 seconds, and run the command from step 1 again. It should find nothing.
Extracting over the folder should now always work.

---

## Part 2: Play-test checklist · You

Use the changes file for the full list. Minimum pass before you call it shippable:

- [ ] **Heads-up:** decks with a banned card are now refused when a game starts, unless you switch on the new
      **Allow banned cards** house rule (in Play setup and in Test vs AI). If a deck you used to play won't start,
      that's why. Deck tiles show a red **Banned** badge.
- [ ] Import or build your new deck. Run it through **Deck Lab** (test games, brackets, optimizer advice).
- [ ] Play two or three full games against the AI. Watch casting, targeting, combat, the stack, and the end of the game.
- [ ] Try each item in the changes file you care about, and mark **Keep / Revert / Tweak**.
- [ ] Close the app normally at least once and re-open it (the window-close fix).
- [ ] Anything odd: note the time, and the log is in `Desktop\Proliferate\home\logs`. Tell me what happened and
      I'll read the log.

**Decision:** Happy → Part 3. Not happy → tell me what to change. Nothing is public yet, so there's no rush.

---

## Part 3: Get the release file ready

| # | Step | Who |
| --- | --- | --- |
| 3.1 | **Version 0.2.1: done.** `version.txt` says 0.2.1, the player-facing notes are in `docs\release-notes\0.2.1.md` (they also show on the website's Release notes page), and the public zip was rebuilt as `dist\Proliferate-0.2.1-windows.zip`. That's the same file you test in Part 1, so what you test is exactly what you ship. | Done |
| 3.2 | **Sign it.** In PowerShell in `E:\Proliferate`: `powershell -ExecutionPolicy Bypass -File tools\release\make-release.ps1`. This makes `dist\latest.json` (the file the app's updater reads). It uses your private key, which is why you run it, not me. | You |

---

## Part 4: Go public, in this order

The order matters. The website's download button checks the real GitHub release when it's built, so the release has
to exist first.

| # | Step | Who |
| --- | --- | --- |
| 4.1 | **Accounts** (free): [Cloudflare](https://dash.cloudflare.com/sign-up) for hosting, and [PostHog EU](https://eu.posthog.com/signup) for analytics. In PostHog create a project and copy its **Project API key** (starts with `phc_`). That key is meant to be public. Never paste a *personal* API key. Optional: [Formspree](https://formspree.io) for the site's feedback form. Create a form and copy its `https://formspree.io/f/…` address. | You |
| 4.2 | **Pre-publish scan.** Before the repo goes public, I check the files about to be committed for keys, passwords, personal info and anything over 50 MB. | Claude |
| 4.3 | **Commit and push** in GitHub Desktop (Summary e.g. `Version 0.2.1`), then **Push origin**. | You |
| 4.4 | **Make the repo public**: github.com/cmiles7888/Proliferate → Settings → General → bottom, Danger Zone → Change visibility → Public. On the same Settings page, tick **Issues** and **Discussions** (Features section). In Discussions, create an **Ideas** category. Making it public also covers the GPL source requirement. | You |
| 4.5 | **Create the GitHub release**: Releases → Draft a new release → tag `v0.2.1` → title `Proliferate 0.2.1` → paste `dist\release-notes-0.2.1.md` → attach **only** `Proliferate-0.2.1-windows.zip` and `latest.json`. **Never attach the friends zip** (the site would offer it to everyone). Publish as the latest release. | You |
| 4.6 | **Build the live website**: I build with your site address, the PostHog key, the download switched on (it re-downloads the release and checks its size and SHA-256), and the Issues/Discussions/feedback links switched on. Then I run all the site tests. | Claude |
| 4.7 | **Upload the site.** Cloudflare dashboard → **Workers & Pages → Create → Pages → Upload assets** → project name `proliferate` → drag in the folder `E:\Proliferate\site\dist` → **Deploy**. Your site is `https://proliferate.pages.dev` (if the name is taken, Cloudflare shows the address it gave you; tell me and I rebuild with it). 205 files, the largest 3.8 MB, well within the limits of 1,000 files and 25 MB a file. Alternative: log in once and I deploy from the command line. | You (or Claude after you log in) |
| 4.8 | **Check it like a stranger** (phone on mobile data, or a private window): the page loads, the video plays, **Play with sound** works, and Download gives the 0.2.1 zip. Unzip it on a clean folder and run it. In PostHog → Activity you should see your own `$pageview` and `download_click` within a minute. | You + Claude |

A custom domain (e.g. `proliferate.gg`) is optional and can come later. `pages.dev` is fine for tonight. If you buy
one later, tell me and I'll rebuild with the new address.

---

## Part 5: What you'll be able to see (analytics)

| Question | Where | Notes |
| --- | --- | --- |
| How many people opened the site, and from which forum? | PostHog → `$pageview`, broken down by `utm_source` | Counts page loads, not unique people. By design there are no cookies, so the same person on two days counts twice. |
| Did they try the table demo or watch the clips? | PostHog → `demo_start`, `demo_step`, `demo_complete`, `video_play`, `music_play` | |
| How far did they scroll, and how long did they stay? | `scroll_depth`, `section_view`, `engaged_time` | |
| Who clicked Download? | PostHog → `download_click` (and `cta_click` for the buttons that lead to the download page) | A click is not proof of a finished download. |
| **How many actually downloaded the zip?** | GitHub's own counter. Ask me "download stats" and I run `npm run stats`, which prints the count per release. | GitHub's web page doesn't show this number. This is the most trustworthy number you have. |
| Feedback and ratings | Formspree inbox (comments), PostHog `feedback_submit` (rating only) | Comments never go to PostHog. |
| Ideas and bugs | GitHub Discussions and Issues | Needs a GitHub account to post. |

The numbers will **undercount**. Visitors with Do Not Track or Global Privacy Control on (Brave, many Firefox setups),
or who opt out on the Privacy page, send nothing. The app itself sends no usage data at all, so you can't know how many
people play, only how many downloaded.

Suggested PostHog dashboard (Insights → New): page loads per day by `utm_source`; the funnel `$pageview` →
`demo_start` → `download_click` (homepage only); `download_click` per day. `site\LINKS.md` has the full list.

---

## Part 6: Posting tonight

Use a **tagged link per place**, so PostHog shows which post brought people. Replace the address if Cloudflare gave
you a different one.

| Where | Link to post |
| --- | --- |
| Reddit r/EDH | `https://proliferate.pages.dev/?utm_source=reddit&utm_medium=forum&utm_campaign=launch&utm_content=r_edh` |
| Reddit r/magicTCG | `https://proliferate.pages.dev/?utm_source=reddit&utm_medium=forum&utm_campaign=launch&utm_content=r_magictcg` |
| MTG Salvation forums | `https://proliferate.pages.dev/?utm_source=mtgsalvation&utm_medium=forum&utm_campaign=launch` |
| A Discord server | `https://proliferate.pages.dev/?utm_source=discord&utm_medium=community&utm_campaign=launch&utm_content=server` |

Before posting:
- **Read each community's rules on self-promotion first.** Subreddits often limit or route "I made a thing" posts
  (some use a weekly thread such as r/EDH's Fan Friday). A removed post wastes your launch, and rules change, so
  check the sidebar and pinned posts on the night. Post where the rules allow it, or message the mods first.
- **Expect the "Windows protected your PC" warning.** The app isn't code-signed. Say so up front in the post
  ("click More info → Run anyway"), and give the SHA-256 shown on the download page, so careful people can check it.
- Stagger the posts (one, then another an hour later) so you can answer questions in each.

Post template (adjust to your voice):

> **I made a free Commander simulator for Windows: Proliferate**
>
> Play Commander against AI opponents on a real rules engine (Forge), test your own decks, and see how they hold up
> across brackets. It's free and fan-made, with no account and no ads. Supported by donations.
>
> Try the spell demo right on the page, no install: [link]
>
> Windows only for now. It isn't code-signed yet, so Windows shows a warning: More info → Run anyway.
> Feedback very welcome. There's an Ideas board and a bug tracker linked on the site.
>
> Unofficial Fan Content permitted under the Fan Content Policy. Not approved/endorsed by Wizards.

---

## Part 7: If something goes wrong

- **Broken site deploy:** Cloudflare → your Pages project → Deployments → pick the previous deployment → **Rollback**.
- **Broken download or bad zip:** edit the GitHub release and remove the zip and latest.json (the app's updater then
  stops offering it), and tell me. I rebuild the site with the download off until a fixed file is up.
- **Friends-build caveat:** once the repo is public, any copy of the **friends** build will see 0.2.1 as an update,
  and updating swaps it to the public build (Play with friends → "Coming soon"). The updater doesn't yet keep a
  separate friends channel; that's a known to-do. If friends rely on online play, tell them to decline the update
  for now.

## Afterwards (not tonight)
- A friends channel in the updater, so friends' copies keep online play.
- Custom domain, code signing (removes the Windows warning), Android release.
