# Paused work — pick up here (paused 2026-12-10, owner's request: "put a hold on this big package")

The owner asked to finish a playable build first (new sounds, multiplayer, formats, goldfish, support rules) and to
continue the items below later, when they say so. Item 1 (real curve) is now finished and visible; the rest is not.

## 0. NEXT SESSION FIRST: the owner's full deck-optimizer vision (2026-12-10, replaces the phase-2 list's priorities)
Owner, in their words: "the end-all be-all deck optimizer ... fully built out, but not overwhelming ... super clean ...
not forced ... up to the user."
Requirements:
1. NO built-in bias toward any play style. The current phase-1 cut suggestions are style-biased (e.g. it called burn
   "too much interaction" in a Firesong spellslinger and suggested cutting Jaya's Immolating Inferno). Scores must be
   relative to the STYLE THE USER CHOOSES, not fixed precon averages.
2. Play styles per commander: look at the commander and offer the play styles that suit it (e.g. spellslinger, burn,
   lifegain, tokens, voltron, aristocrats, combo, control, group hug, stax...), sourced from EDHREC themes/tags for that
   commander (if EDHREC's terms allow) plus our own rules-text analysis. The user picks one (or keeps "my current plan").
3. Bracket ladder: where the deck sits now and what it takes to move 2 -> 3 -> 4 -> cEDH (5): which Game Changers /
   tutors / fast mana / combos to add (or remove to go down), what it would cost at each step.
4. Budget: "what they're willing to spend" - budget tiers and a custom amount; total cost per step (Scryfall prices).
5. Suggestions: cards to add / cut / swap for the chosen style + bracket + budget, with synergy (EDHREC synergy &
   inclusion %), role filled, price, reason; respects colour identity and legality.
6. Resources: links out to the commander's EDHREC page, average decks / sample builds ("deck builds"), combos
   (Commander Spellbook), and "price builds" (budget / mid / full versions of the upgraded list).
7. Preview the upgraded deck (side-by-side diff: in/out, new rings, new bracket, total cost) and TEST IT: one click
   runs before/after test games (Test vs AI machinery) and goldfish; option to save it as a new deck version.
8. UX: clean and calm. Progressive disclosure - a small summary first (current bracket, style, rings), then the user
   chooses a goal ("Make it Bracket 3", "Lean into lifegain", "Spend up to $50") and sees one clean plan. Nothing pushy.
Data rules: EDHREC has no official API - CHECK ITS TERMS FIRST; on-demand only (user clicks), commander name only,
cache, rate-limit, attribute + link; if not allowed, own analysis + "Open on EDHREC" links and tell the owner which
clause. Scryfall for prices (free apps OK). Commander Spellbook for combos (on click).
Builds on: Optimizer.java, views/laboptimize.js (phase 1), RealCurve.java, BracketAnalyzer.java, deck tester, goldfish.

### 0.1 Terms and data research (R12 C1, checked 2026-12-10)
- EDHREC: NOT ALLOWED for in-app data. Terms of Service https://edhrec.com/terms (effective 2024-08-06):
  Acceptable Use forbids using the site "to generate automated searches, requests, or queries to the Site";
  Certain Restrictions: "no part of the Site may be copied, reproduced, distributed, republished, downloaded";
  the licence is "solely for your own personal, noncommercial use". No API or API policy is published (FAQ
  https://edhrec.com/faq names none). robots.txt (https://edhrec.com/robots.txt) only disallows /articles/embed/,
  /articles/preview and /deckpreview/ (json.edhrec.com is not covered), but robots.txt does not override the Terms.
  Decision: an app fetching json.edhrec.com pages, even on demand, cached and attributed, is an automated query and
  a reproduction of site content, so Proliferate does not do it. Instead: our own analysis (labelled "our estimate")
  plus "Open on EDHREC" links that open the commander's page in the user's browser (a plain link is fine). If the
  owner wants EDHREC themes / synergy / inclusion numbers in-app, ask EDHREC for written permission (the clauses
  above are the ones to quote).
- Scryfall: ALLOWED (prices included), with conditions. https://scryfall.com/docs/api: data is free "for the primary
  purpose of creating additional Magic software"; you may not "paywall" access to Scryfall data; "You may not simply
  repackage, republish, or proxy Scryfall data"; every request needs "a User-Agent header and an Accept header" (the
  app name and version, not the library default). Rate limits https://scryfall.com/docs/api/rate-limits:
  /cards/collection is "2/second (500ms)" (stricter than the general 50-100 ms), other methods 10/second; ignoring
  HTTP 429 is "not acceptable"; cache "at least for 24 hours" (prices update once a day). /cards/collection takes
  "A maximum of 75 card references" per request. Footer: prices are "daily estimates", no guarantee. So: on user
  action only, batches of 75, >= 500 ms between collection requests, back off on 429, 24 h disk cache, show
  "Prices from Scryfall (daily estimates)" with a link, no Scryfall logo.
- Commander Spellbook: ALLOWED with care. The project is open source under the MIT licence
  (https://commanderspellbook.com/about/: "completely free and open source under the MIT license") and links its
  public "Backend REST API" (https://backend.commanderspellbook.com/, endpoints incl. find-my-combos and
  estimate-bracket). No terms-of-use page exists (/terms is a 404); robots.txt is "Allow: /". No published rate
  limit. Decision: on click only, one request, attributed, with a link; phase 2 ships the link (combo search for the
  commander) and leaves an in-app find-my-combos call as an option.

### 0.2 R12 progress (done so far / next step)
- 2026-12-10 C1 done: terms research above. Next: C2 (style profiles, no bias) in new file OptimizerStyles.java.
- 2026-12-10 C2 + C3 done (backend): `OptimizerStyles.java` (18 profiles: 17 styles + "good stuff" = precon quartiles;
  bands are Proliferate's estimates, documented in the class comment). `Optimizer.optimize(deck, data, style)`: body
  "style" (absent = "Keep my plan", inferred; a close second style blends, e.g. Firesong = "Spellslinger + Burn").
  Overload cuts count OFF-PLAN cards only; early plays include cheap on-plan cards. New answer fields: style, current,
  styles (3-6 that suit the commander, from its rules text, colour identity, creature types), bracket, onPlan.
  EDHREC theme tags are not read (C1); the UI gets an "Open on EDHREC" link instead. Tests: optimizerStyles (Firesong
  is not told to cut its burn, own plan / spellslinger / burn), optimizerCommanderStyles (Pirates, Estrid, tokens,
  Dragons). UI: only the subtitle names the style so far. Next: C4 bracket ladder (OptimizerLadder.java).
- 2026-12-10 C4 + C5 + C6 done (backend, no UI yet): `OptimizerPool.java` (candidates: Commander-legal, in colour
  identity, seen in Forge's bundled deck data res/deckgendecks/Commander.dat; "with" = share of Forge's sample decks
  with this commander running the card, "lift" = with minus its usual share; labelled "Forge deck data", never
  EDHREC), `OptimizerPrices.java` (Scryfall /cards/collection, user action only, 75 names a batch, 550 ms apart,
  429 back-off, 24 h cache optimizer-prices.json next to records.json, offline answer), `OptimizerPlan.java` (one plan
  per goal: bracket cuts, style cuts, ring adds, adds = cuts, at most 10 swaps, budget respected when prices are
  known, projected rings + bracket, upgraded list text, ladder 2-5 with items and cost), `OptimizerApi.java` (routes
  /api/curve/optimize/plan|prices|styles; one hook in ValuePack marked `R12 optimizer`). Test optimizerPlan (network
  stubbed: deck size kept, colours, Bracket 3 / 2 caps, $5 budget kept, cache hit, offline). Next: C7 UI.
- 2026-12-10 C7 done: `views/laboptimize.js` rewritten (CSS injected as `#op-style-r12`; lab.js untouched). Calm
  summary (bracket, "scored as" style, 8 small rings; click = cards), one row of goal chips (Keep my plan + 3-6 suited
  styles + "More styles…", Bracket 2/3/4/cEDH with "now", Budget $25/$50/$100/No limit/custom), ONE plan (Out / In,
  each card: name with hover preview, ring gain chip, price, one-line "does"; click = why + synergy + effective cost),
  "After this plan" (rings before -> after, bracket, total cost, Load prices (Scryfall)), Preview upgraded deck
  (side-by-side dialog), Test it (10 + 10 games, 14 rounds, same seed and random precons, via /api/run), Save as new
  version (a new my-decks file, never overwrites: "(2)" etc.), collapsed Bracket ladder (2-5, items + cost, "Make it
  my goal"), collapsed Deck intro + links (EDHREC commander page, Commander Spellbook search; plain links). Checked in
  the built-in browser at 1920x1000 on Firesong (prices really fetched from Scryfall once: 262 cards, 4 requests;
  saved two new versions in a scratch my-decks; before/after test ran end to end; 8-round games all hit the cap, so
  the test now uses 14 rounds).
- 2026-12-10 R13 "Online deck insights" done (docs/DECK-DATA-SOURCES.md 8.9, docs/APP-API.md "R13 online deck
  insights"; backups `backups/2026-12-10_r13/insights/`): Settings switch + one-time Deck Lab notice
  (`app.settings.onlineInsights`, common/insights.js); one server gate (`OptimizerOnline.allowed`, request must say
  `"online": true`; off = no requests at all); on opening a deck: Scryfall prices for the deck (value "Today's prices" /
  "Prices from <date>"), Commander Spellbook estimate-bracket + find-my-combos (7-day cache per deck version), shown in
  the Optimize summary (value, combos, one card away, collapsed list with links; Spellbook tag under our bracket) and as
  the Overview line "Value $X · Bracket N (Commander Spellbook: Tag) · K combos"; background Scryfall bulk refresh
  (`ScryfallBulk.java`: oracle_cards daily, oracle_tags weekly; candidate prices, `edhrec_rank` popularity, Game
  Changer flags, purchase links, 23 role tags); synergy v2 in OptimizerPool (Forge Commander.dat + 184 Forge precons,
  same-colour-identity baseline, damped inclusion) blended with style / Tagger tags / commander text / combos /
  popularity in OptimizerPlan ("Our estimate"); "Buy" links via `buyLink(card, store)` (Scryfall's links as-is; the one
  place for a future affiliate tag). Tests (network stubbed): insightsConsent, insightsCache, insightsCombos,
  optimizerSynergy. TESTRESULT
- Left / ideas: the per-style bands are estimates (no per-style data; could be tuned from Forge's deck data by tagging
  sample decks with OptimizerStyles); Commander Spellbook in-app combos (find-my-combos, on click) not built (link
  only); EDHREC data needs EDHREC's written permission; land suggestions (only counted, never added); the ladder's
  "up" steps list adds without matching cuts (FIXED R14 lab: each add is paired with a cut, or marked "choose a cut
  yourself" when every other card is on plan; docs/QA-R14/lab.md); a
  printing-specific (cheapest) price would need /cards/search per card (slower; not done).

## 1. Real curve analysis (Deck Lab) — DONE (R11, 2026-12-10)
Deck Lab has a "Real curve" tab (views/labcurve.js; the Overview tab was already one screen, so it got its own tab):
printed vs effective curve stacked by role (original SVG), role counts (click a role for its cards, reasons and hover
previews), 2-4 advice lines, the measured stats ("Based on N test games": first proactive play, mana used turns 1-6
per turn, cards stuck in hand longest) and a "Run 50 quick test games" button (Test vs AI machinery: 3 random precons,
8 rounds, 2 min, then the Test tab shows the progress). API: docs/APP-API.md > "R10 real curve routes".
- R11 fixes in RealCurve.java (all marked `R10 real curve (R11)`): modal spells read every mode (Farewell, Austere
  Command, Deafening Clarion -> wipe; Jeska's Will -> ramp), spell bounce counts as a counter (Reprieve), Treasure makers
  are ramp (Smothering Tithe), reminder text / "cast that card without paying" are not free casts (Survival Cache,
  Whispering Madness, Sunforger), split cards play as their cheaper half (Find // Finality 8 -> 2). Tests added to
  realCurveCards.
- Baseline: `bridge/web/app/data/real-curve-baseline.json` = static analysis of all 184 bundled precons (quartiles),
  regenerated with `tools/real-curve-baseline.py` against a running test server. There is NO measured-game baseline
  (the "games" block is absent, so the measured advice quotes no precon numbers). To add one: run the quick test on a
  sample of precons and store deckManaUsePct / deckFirstProactive / deckCommanderTurn quartiles under "games".
- CurveStats.java (R11): a modal double-faced card played as its land face no longer counts as "stuck in hand"; the
  tracker also swallows StackOverflowError (the first R11 Charm reading recursed without a bound on some card and broke
  formatPlanechase; now bounded by one shared "seen" set and 16 entries, and formatPlanechase passes again).
- `realCurveMeasured` is re-enabled in LiveTests. Its turn-1 check ("about one mana available") was the flaky part:
  a turn-1 tapland legitimately gives 0, so 4 games can average below 0.5. It now checks turn 1 <= 3 and turn 3 >= 1.5
  and growing. A 50-game Firesong v6b run measured available 0.9 / 2.1 / 3.1 / 3.9 / 4.6 on turns 1-5, 71.6% used.
  The tracker hooks keep their try/catch.
- Left / ideas: mana spent on opponents' turns (instants) counts toward your last own turn (capped by what was
  available); mana from rocks/dorks played this turn is not in "available". Some judgement calls remain estimates
  (e.g. Fraying Sanity reads as reactive, Radstorm as reactive). Commander cast turn is measured but not shown in the tab.
- Backups: R10 `backups/2026-12-10_r10/curve/`, R11 `backups/2026-12-10_r11/curve/`.

## 2. Deck optimizer (Deck Lab "Optimize" tab) — PHASE 1 DONE (R11, 2026-12-10), phase 2 left
Phase 1 (no network), done:
- Deck Lab "Optimize" tab (`views/laboptimize.js`, hook in `views/lab.js` marked `R11 optimizer`; its CSS is injected by
  the module as `#op-style`, app.css untouched). 8 SVG rings 0-100% red/orange/green with number + word (Low/OK/Strong):
  Card draw, Ramp, Lands, Removal/interaction, Board wipes, Protection, Curve, Synergy (estimated). Click a ring = the
  cards counted (hover previews) plus "also help" (side-role cards, not counted). Cards to cut (suggestions with reasons),
  "What your deck needs" (+N lines), Deck intro card (commander, bracket, plan guess, Game Changers, roles, Copy as text).
- `Optimizer.java` + `POST /api/curve/optimize` (one hook in ValuePack.api, `R11 optimizer`; under /api/curve so
  AppServer needed no change). Formula in the class comment and docs/APP-API.md > "R11 optimizer route".
- Tests: `OptimizerTests.java` ("optimizerScores", "optimizerInsights" in LiveTests) on my-decks/firesong-v6b.txt:
  draw 50 OK, ramp 80, lands 100, interaction 100, wipes 100, protection 70, curve 59, synergy 100 (themes: spells,
  life gain, damage); Bracket 4; plan "Spellslinger". Firesong's old "target creature or player" wording is matched.
- Known limits (R14 lab: wipes/protection now use precon quartiles for "good stuff", see docs/QA-R14/lab.md L8): wipes/protection anchors are estimates (no precon quartiles: add "wipes"/"protection" to
  tools/real-curve-baseline.py and real-curve-baseline.json, then read them in Optimizer.q); burn spells count as
  interaction (RealCurve reactive), so spell decks show high interaction and the "too much interaction" cuts may be
  harsh; synergy has no tribal theme (creature types) or keyword themes yet.
Phase 2, left:
Owner's request: rings from 0-100% (red/orange/green) for Synergy, Card draw, Ramp, Lands, Removal, Wipes, Protection,
Curve; "cards to add / cut" with prices and reasons; budget tiers (<= $25 / <= $100 / no limit) with total cost and
projected scores; respect colour identity, legality and the deck's bracket; "test the upgrade" (before/after test
games); plus the quick wins folded in: Deck intro card (rule zero), interaction profile, ramp fit check.
Data:
- EDHREC: no official API. CHECK THEIR TERMS FIRST. If allowed: on-demand only (user clicks), commander name only,
  cache 7 days, rate-limited, "Data from EDHREC" + link. If not allowed: own synergy estimate + "Open on EDHREC" button,
  and tell the owner which clause (they may ask EDHREC for permission).
- Prices: Scryfall /cards/collection (free apps OK; 24 h cache; 50-100 ms between requests).
- Combos (optional): Commander Spellbook API, only when the user clicks "Find combos".
- Card ADD suggestions (respect colour identity, legality, bracket), budget tiers with totals and projected scores.
- "Test the upgrade": before/after quick test games (reuse the Real curve tab's 50-game run).
- Interaction profile and ramp fit check (quick wins from the request).
Backups: phase 1 `backups/2026-12-10_r11/optimizer/` (`backups/2026-12-10_r10/optimizer/` stays empty).

## 3. Other ideas on file
- `docs/MYTHICAL-META-IDEAS.md`: 15 ranked ideas (game-plan check, move up/down a bracket, quadrant stats, commander
  dependency, mulligan advisor, version A/B compare, ...).
- `docs/PLAYER-WISHES-GAP-2026-12.md`: remaining gaps (draft/sealed vs AI, replays, key remapping, ...).
- Online play goes live once a relay is hosted: `docs/MULTIPLAYER.md` > Running the relay (owner's decision/cost).
- Freesound originals (lossless) for the recorded sounds need an owner-supplied Freesound API key:
  `tools/audio/fetch_sources.py`, `tools/audio/SOURCES.md`.

## Play from other zones (R11 Jeska's Will fix) — leftovers

Done: priority options carry `playFrom` (exile / graveyard / library top, see PROTOCOL.md), smart stops stop for floating
mana and "last chance" end steps, the table's "Playable now" tray, tests playJeskasWill / playFlashback /
playLibraryTopLand / playLibraryTopSpell / playOpponentsExile, fixture `priority-playzone`. Not done yet:
- Not confirmed live in a Practice game with the sandbox's Add card (checked with the Java tests and the fixture only).
- A face-down card you may look at and cast (Gonti) is labelled `Cast (Opponent, #135) from Opponent's exile` with no
  name: `ViewJson.label` hides face-down names even from a player allowed to look (the card image follows ViewJson.card's
  faceDownLooks rules). Show the name to the viewer who may look.
- `until` is read from the MayPlay static's Description text ("this turn", "until the end of your next turn"); effects
  that word it differently get no `until` (the tray then shows only the zone).
- The tray is fed by the priority question only; on an opponent's turn without a question it keeps the last list until
  the turn changes.
