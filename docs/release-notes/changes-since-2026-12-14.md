# What changed since your Dec 14 build

**Your Desktop copy:** built Dec 14, 2026 at 10:11 pm.
**New build:** `Proliferate-0.2.0-windows-friends.zip`, built Dec 17, 2026 at 1:05 pm.

Both builds still say **0.2.0** in About. The version number didn't change, so you can't tell them apart by number. The quickest checks that you're on the new build:
- the Deck Lab bracket names read **Battlecruiser / Clash / High-Power / Unlimited**;
- closing the window frees the folder within a few seconds.

**Before you start:** your last update may have been only half done, because the old app was still running when you extracted. Your old build doesn't have the close fix yet, so it can keep running for up to 15 minutes after you close its window. Close Proliferate, then make sure no Proliferate.exe or java.exe from the Desktop folder is left in Task Manager → Details. End them there if they are, or use the PowerShell command from the session. Then extract the friends zip over the Desktop folder again. It should finish with no "Access is denied" errors.

Every change below is in **both** the public and the friends build unless it's marked **[Friends build only]** or **[Public build only]**.

---

## 1. Closing the app and updating

- **Closing the window now shuts Proliferate down within about 5 seconds.** Before, the background part kept running for 2½ minutes, or 15 minutes if a game was open, and that locked the files so updates failed. A page reload still keeps the app running, as it should.
  *Try it:* play a game, close the window in the middle of it, and open Task Manager. Within about 5 seconds there should be no Proliferate.exe or java.exe from the Desktop folder.
  *(This fix was checked with a timing test, not the full test suite. Its two parts were built on Dec 14 night and Dec 17 at noon.)*

---

## 2. Table and gameplay (desktop layout)

The desktop table no longer resizes or shifts as cards are played. Everything has a fixed place and size. The phone layout didn't change.

- **The split between the opponents' area and your board stays put.** It now changes only with the number of opponents shown, not with how many creatures each side has.
  *Try it:* in **Split** or **All** view, watch the AI fill its board. The line between their area and yours shouldn't move.
- **Card sizes stay the same.** A crowded row now overlaps its cards instead of shrinking them, and it never wraps onto a second line, even at 7 or more creatures.
  *Try it:* play a token or go-wide deck and make 8+ creatures.
- **Your cards are never smaller than your opponents'.** Your board got a bit more height. At 1600×900, Focus view shows your cards at about 102 px and the opponent's at 94 px. In All view everyone's cards are the same size.
  *Try it:* compare your board with an opponent's in **Focus** and in **All**.
- **Each kind of permanent keeps its spot, even when it's empty:**
  - creatures in the front row;
  - planeswalkers at the right end;
  - artifacts and enchantments on the left of the back row;
  - lands in a fixed centre column.
  *Try it:* cast your first artifact or planeswalker and check that nothing else slides over.
- **Your back row no longer moves up and down as your hand grows or shrinks.** It only moves when you resize the window.
  *Try it:* draw up to a big hand, then empty it.
- **The decision panel no longer pushes the screen up.** For long questions it now rises over the bottom-right corner like a pop-up, then shrinks back.
  *Try it:* cast a spell with a long choice, such as a modal spell or a "choose a target" with many options.
- **What still changes, on purpose:** switching Focus, Split or All, resizing the window, or a player being eliminated each redraws the layout once.

---

## 3. Rules fixes

- **Norin the Wary, round 2.** He now stays in exile and comes back free when an *opponent's* spell exiles him on their turn, not only on yours. Computer opponents playing Norin as their commander keep him in exile too.
  *Try it:* play Norin as your commander and answer **No** to "move to the command zone?". He should return at the end step with commander tax still 0.
- **Obzedat, Ghost Council and Teysa of the Ghost Council** had the same bug as Norin and are fixed. Each one only comes back from exile, never from the command zone.
  *Try it:* when one of them exiles itself, answer **No** and check that it returns at your next upkeep.
- **The "send your commander home?" question now names the right moment.** It says "at the next end step", "at end of combat" or "at your next upkeep" as appropriate. Before, anything with "End" in it read as "end step". It also only says the card "comes back" when it really returns to the battlefield.
  *Try it:* exile your commander with a temporary effect and read the question.
- **Commander abilities that work from the command zone** (Derevi putting herself onto the battlefield with no tax, Edgar Markov's Eminence) were tested and work. They aren't new, but they are now confirmed.
- **Banned list updated to Wizards' Dec 14, 2026 announcement:** Griselbrand and Sylvan Primordial are now legal in Commander. Oathbreaker keeps its own list, where they're still banned.
  *Try it:* add Griselbrand to a Commander deck. The deck check should pass.
- **Lutri can no longer be your companion in Commander.** It's still fine as a commander or in the 99.
  *Try it:* put Lutri in a deck's sideboard as a companion. It shouldn't be offered at game start.
- **A deck with banned cards is now refused at game start** unless you turn on the new house rule (see section 6). Before, a deck with Mana Crypt or Dockside started without any warning. This covers every way of starting a game: Play, Practice, Watch AI, Home's quick start, Test vs AI and rematches. **This may catch one of your own decks tonight.**
  *Try it:* start a game with a deck that has Mana Crypt, Dockside Extortionist or Jeweled Lotus. Start should say which cards are banned and where the switch is.

---

## 4. AI opponents

- **AI opponents always play legal decks.** Two older precons still had cards that are now banned: Mystic Intellect (Dockside Extortionist) and Political Puppets (Trade Secrets). When the AI uses them, the banned card is swapped for a basic land, unless house rules are on.
  *Try it:* start a game with random AI precons. A rival Mystic Intellect should never cast Dockside.
- **Test vs AI opponents get the same swap,** so your win rates are measured against legal decks.
  *Try it:* Deck Lab → **Test vs AI**.
- **The computer keeps Norin in exile** (see section 3).

---

## 5. Deck Lab, optimizer and brackets

Proliferate now uses Wizards' Commander Brackets update from Dec 14, 2026.

- **The brackets have new names:**
  - 1 Exhibition (unchanged);
  - 2 **Battlecruiser** (was Core);
  - 3 **Clash** (was Upgraded);
  - 4 **High-Power** (was Optimized);
  - 5 **Unlimited**, which replaces both the old 4 and cEDH.

  The new names appear in Deck Lab, on deck tiles, in Optimize and in Play setup. Saved badges are recalculated, so you should never see "Optimized" or "cEDH" again.
  *Try it:* open **Decks** and look at the badges on your deck tiles.
- **The estimate follows the new limits:**

  | | B1 | B2 | B3 | B4 | B5 |
  |---|---|---|---|---|---|
  | Game Changers | 0 | 0 | 3 | 6 | any |
  | Fast mana | 0 | 0 | 0 | 3 | any |
  | Extra-turn cards | 1 | 1 | 1 | any | any |
  | Two-card combos | 0 | 0 | 0 | any | any |
  | Mass land denial | 0 | 0 | 0 | 0 | any |

  Some examples:
  - Sol Ring alone is Bracket 2. Sol Ring isn't a Game Changer.
  - A single Mana Vault puts a deck at Bracket 4.
  - Any built-in two-card combo, or two extra-turn cards, means Bracket 4.
  - Armageddon-style land destruction means Bracket 5.
  - Cards that give an *opponent* an extra turn, like Perch Protection, no longer count as extra-turn cards.

  *Try it:* Deck Lab → **Overview** on your strongest deck, and compare its bracket with what you expect.
- **The Game Changers list is updated to 59 cards.** Added: Griselbrand, Sylvan Primordial, Entomb, Demonic Consultation, Tainted Pact, Displacer Kitten, Mana Drain, Mox Opal, Mox Amber and Gemstone Caverns. Removed: Biorhythm, Coalition Victory, Consecrated Sphinx and Panoptic Mirror. The Overview shows "Game Changers list as of Dec 14, 2026; next review Mar 8, 2027" and has a new **Permanent Fast Mana** list.
  *Try it:* Deck Lab → **Overview**, under the bracket header.
- **New: Bracket checklist.** A table of the five limits against B1–B5. Each cell shows what you have against the limit, marks it "over" when it fails, and names the cards responsible. It also shows Wizards' expected game length, for example "about 5 turns".
  *Try it:* Deck Lab → **Overview** → scroll to the checklist. It also fits on a phone now, and the bracket names no longer run together on desktop.
- **New: "To reach Bracket N" and Suggest replacements.**
  - It lists the fewest cards to cut to drop one bracket, with a reason for each.
  - A Game Changer land, like Ancient Tomb, is replaced with a basic land.
  - **Suggest replacements** then proposes swaps and confirms where the deck would land. For example: Mana Vault → Farseek, Ancient Tomb → Island.
  *Try it:* on a Bracket 4 deck, click **Suggest replacements**.
- **Optimize follows the new rules:**
  - it never adds fast mana beyond the target bracket's limit;
  - it breaks two-card combos below Bracket 4;
  - it can swap a Game Changer land for a basic;
  - the goal chip says "5" instead of "cEDH".
  *Try it:* Deck Lab → **Optimize**, pick goal Bracket 3 on a stronger deck, and check that the plan lands there.
- **"Match AI decks to my bracket"** (Play setup → Options) uses the new estimate.
  *Try it:* turn it on and see which precons you're given.
- **Deck tiles show a red "Banned" badge** instead of a bracket number when a deck holds banned cards.
  *Try it:* hover the badge on such a deck to read the tooltip.
- **Known gaps:**
  - The Commander Spellbook "second opinion" still uses its own old bracket scale and names.
  - Optimize stepping *up* to Bracket 5 may stop at 4.

---

## 6. House rules: "Allow banned cards" (new)

- **New switch: Play setup → Options → House rules → Allow banned cards.**
  - It lets *your* deck use cards from the format's banned list. AI rivals keep legal decks.
  - It's off every time you open Play setup and is never saved.
  - It's hidden for Constructed.
  - With it on, a notice lists your banned cards, and the start bar says "House rules: banned cards allowed".
  *Try it:* start a game with a deck that has a banned card, first with the switch off, then on.
- **There's a chip at the table:** "House rules: banned cards allowed" sits in the top bar next to the turn. It reads "HR" on a phone. The game log's first line also says house rules are on.
  *Try it:* look at the top bar and the log in a house-rules game.
- **Deck Lab:** a deck with banned cards shows **"Not Commander-legal (house rules)"** instead of a bracket, plus a line naming the banned cards and a "Banned cards (house rules only)" row in the checklist. The deck editor's legality note says the deck plays only with house rules.
  *Try it:* open such a deck in Deck Lab → **Overview**.
- **Test vs AI** has its own switch, under **Advanced**: "House rules: allow banned cards". Without it, a deck with banned cards is refused. Runs with it on get a "House rules" badge and aren't stored as the deck's measured games.
  *Try it:* Deck Lab → **Test vs AI** → **Advanced**.
- **Records:** house-rules games get a "House rules" badge in Deck Lab's recent games. They're left out of your wins, losses and deck tile totals.
  *Try it:* finish one house-rules game, then check the deck's recent games. *(Not checked in a browser; covered by automated tests only.)*
- **The optimizer never suggests banned cards.**

---

## 7. Online play / friends build

- **[Friends build only] Play with friends works as before**, plus house rules:
  - **Host:** an "Allow banned cards" box in the host form and live in the room panel. Changing it un-readies everyone. You can't turn it off while your own deck has banned cards.
  - **Friends:** they see a warning above "Ready", in the app lobby and on the join page. Decks with banned cards are refused unless it's on.
  *Try it:* host a room, tick the box, and have a friend join. *(The chip on a friend's table wasn't checked in a browser. Online play as a whole is still untested with real friends, which is why it's held back from the public build.)*
- **[Friends build only] Updates:** when a new version comes out, the friends build will tell you to download it by hand instead of updating itself. The release script doesn't publish friends updates yet. It will never switch you to the public build.
- **[Public build only] Play with friends shows a "Coming soon" page** ("Online play is on its way", with three planned features), and the menu item has a small "Soon" badge. All networking is switched off: no hosting, no joining, no router port opening. The tour and About say "coming soon" too. You won't see this in the friends build.

---

## 8. Support / donation prompts

You only see these if a Ko-fi link is set in Settings → Support.

- **Deck testers now count as regular users.** Three finished Test vs AI runs count the same as five played games toward the quiet Home support line. The other rules are unchanged:
  - 10 launches first;
  - at most once a week;
  - × once means 30 days of quiet, × twice means never again;
  - "I already do" means never again.
  *Try it:* you've likely passed these thresholds already, so watch Home after a few runs.
- **The line after a win now varies.** It rotates between "Enjoyed that?", "Good game!" and "Nice win.", followed by "Proliferate is free; tips keep it going." Milestone games say "That was your Nth game…".
  *Try it:* win a few games and read the game-over screen.
- **The Support page has two new panels:** "Where a tip goes" and "Free ways to help" (report bugs, share decks, tell a friend).
  *Try it:* open **Support** in the menu.

---

## Already in your Dec 14 build (if that install completed)

These were built just before your 10:11 pm build. If your update was cut off half-way, you may not have them yet:
- **Norin, round 1:** the "Always send my commander home" setting no longer answers for you when a card will bring your commander back. You're always asked.
- **Clearer tuck and bounce wording** (Chaos Warp, Unsummon).
- **No false Rest in Peace hint.**
- **Home's Recent deck tiles** gained "Save to my decks", "Remove from Recent decks" and a ⋯ menu.

---

## Android (one line)

The phone app is now split into a public APK (Play with friends shows "Coming soon") and a friends APK. Both have the same rules, bracket and house-rules changes, and a small "HR" badge on the table. The window-close fix is PC only.

## Not verified or known issues

- **Close fix:** checked with a timing test only (window closed 5 s, goodbye signal 15 s, reload keeps running). The full test suite wasn't rerun after it.
- **Online play** with real friends is untested.
- **House rules:** the badge in recent games and the chip on a friend's table were only covered by automated tests.
- **Friends build:** it can't update itself yet.
- **Brackets:** the Spellbook second opinion still uses old bracket names, and Optimize may not reach Bracket 5 when stepping up.
- **Golos, Tireless Pilgrim:** still banned in the engine's Commander list. It's unconfirmed whether that's still official. *(unsure)*
- **Version number:** two different builds are both called 0.2.0.
