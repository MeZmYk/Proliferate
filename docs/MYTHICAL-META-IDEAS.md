# My Mythical Meta: deckbuilding lessons and Proliferate feature ideas (2026-12-10)

**What this is.** A review of the public material from the *My Mythical Meta* podcast (El Dorado Gaming), looking for deckbuilding principles that Proliferate's Deck Lab, bracket estimate, real-curve analysis, deck tester and AI could turn into features. The trigger was one of their shorts: your mana curve on paper isn't your real game plan, because cheap reactive cards don't advance your early turns and a 2-mana equipment that costs 4 to use isn't really a 2-drop.

**Show facts.** The hosts are Travis, Benjamin and Derek, with Randy in some episodes. They have played together since 2014. The podcast runs on Spotify for Creators, and its RSS feed lists **172 items from 24 Jul 2023 to 7 Dec 2026**. About 40% of those are about RPGs, other games or playgroup life rather than Magic deckbuilding.

**How it was researched (sources and limits).**
- **Main source:** the public RSS feed (`https://anchor.fm/s/e6031a38/podcast/rss`, found through Podnews). It carries the show notes and chapter lists for every episode. The same episodes are on the iHeart page.
- **Archidekt deck lists:** 15 lists linked from the show notes, read through Archidekt's public deck JSON (15 requests, 2 s apart). Their "Deck Doctor" lists tag every card by role and keep "Added by MMM" and "Removed by MMM" categories. That makes them the best **measurable** evidence of what the hosts actually recommend.
- **Other public pages:** the two Deckcheck blog posts linked from their episodes, the public "MMM Pre-game Deck Intro" Google Doc template linked from the Dec 2025 brackets episode (read-only view), and the El Dorado Gaming blog.
- **Not used:** Facebook, Patreon or anything behind a login. Podbay returned 403. The YouTube channel exists (`youtube.com/@mymythicalmeta`, linked from eldoradogaming.com), but its page didn't render for an automated fetch, and **no transcripts or captions were collected**.
- **Honest limit:** show notes give topics and chapter titles, not the hosts' exact numbers. Where this report says "they say X", X is paraphrased from the episode description and chapter list. Numeric targets come from their finished Archidekt lists, not from quotes. I couldn't confirm which episode the curve short was cut from. The closest match is *Your Commander Deck Loses Because of This* (16 Feb 2026), whose chapter "Mistake #4: Misunderstanding Your Mana Curve" is the same idea.

---

## Executive summary

Most of what they teach falls under seven ideas:
1. **Your real curve and velocity, not the paper curve.** What matters is the mana you can actually spend each turn and how quickly the deck sees cards.
2. **A clear game plan and win condition**, with "themed, not theme-adjacent" card choices.
3. **Role packages.** Each deck carries ramp, draw, removal, protection, recursion, wipes and finishers in sensible amounts.
4. **Interaction built to match the deck's speed.** Proactive or reactive, stack or board, depending on the game plan and the local meta.
5. **Quadrant Theory.** Judge each card by how it plays in the opening, at parity, when winning and when losing, and avoid "win-more" cards.
6. **Brackets as a communication tool.** They have a pre-game "deck intro" template. Their Deck Doctor episodes show how to move a deck *down* a bracket: cut tutors, free counters and combos, add ramp and value.
7. **Keeping the table fun.** Rule zero, kingmaking, tilt, the archenemy problem, feel-bad strategies such as theft and "miserable to play against" decks, and shorter games.

**What Proliferate already does well:**
- the paper curve and lands share (`views/lab.js:174-186`)
- a bracket estimate from Game Changers, mass land denial, extra turns, combos and tutors (`BracketAnalyzer.java:189-288`)
- a London-mulligan sample hand (`lab.js:339-418`)
- a deck tester measuring land drops, stuck and flood rates, colours, mulligans, commander turn, cards drawn and per-card win rate when cast (`Report.java`, roughly :24-180 and :279-339)
- goldfish practice (`views/play-practice.js`), AI personalities (`AiStyles.java`) and per-deck records (`lab.js:302-333`)

**Gaps:** there is no **role tagging** and no **game-plan or win-condition check**. There is also no "how to move down a bracket" advice, no shareable pre-game deck card, and no tester metrics for *when* cards help (ahead, at parity or behind) or for commander dependency.

**Top 5 ideas** (full table further down):
1. **Role-package panel** with reference ranges taken from the hosts' own Deck Doctor lists. Quick win once the real-curve role tags land.
2. **Pre-game deck intro card** (rule zero card), mirroring their public template. Quick win.
3. **Game-plan / win-condition check:** does the deck have a clear way to win, and how many cards push it?
4. **"Move down or up a bracket" advice** plus a tester speed signal in the bracket estimate.
5. **Quadrant stats in the tester:** win rate when a card is cast while ahead, at parity or behind, to flag win-more cards and comeback cards.

---

## Principle catalogue

The "Measurable?" column says whether the principle can be turned into a check: **Static** (from card data), **Sim** (from deck-tester or goldfish games), or **No** (social or judgement).

| # | Principle (paraphrased) | Where they teach it (title, date) | Measurable? |
|---|---|---|---|
| P1 | **Real curve beats the paper curve.** Count what a card costs to *use* (equip, activation, setup), not its printed mana value. Cheap reactive cards don't fill your early turns, so a deck can look low-curve and still do nothing on turns 1–3. Curve also links to card advantage. | *Your Commander Deck Loses Because of This* (16 Feb 2026), Mistake #4; *ep. 37 Mana Curves and Card Advantage* (27 May 2024); *Become A Mana Base MASTER* (6 Oct 2025), "mana curve" chapter; *Gev, Scaled Scorch* (31 May 2026), "Cheating the mana curve" | **Static + Sim.** Effective cost; first proactive turn; mana spent on turns 1–6 |
| P2 | **Deck velocity.** Decks lose when they don't see enough cards. Cantrips, looting, self-mill-as-filtering and draw engines all count. Cheap rocks that stay useful late (Mind Stone) are prized. | *Loses Because of This*, Mistake #1 "Lack of Deck Velocity"; *Shiko Deck Doctor* (14 Sep 2026), "Card velocity and deck filtering"; *EDH First Aid Kit* (26 Oct 2026), "milling into velocity"; *SPEED UP Your Magic Games* (28 Jul 2025), "Turbo Cantrips" | **Static** (draw and selection count) **+ Sim** (cards seen by turn N; the tester already reports cards drawn) |
| P3 | **Ramp sized to the game plan.** First ask what the deck wants to do on turns 1–3. Some commanders want early synergy more than ramp. Late ramp is weak. Ramp creatures die to wipes. Fixing matters more as colours go up. Land counts follow the curve. | *Loses Because of This*, Mistake #2 "Mana Base and Ramping Issues"; *EDH Meta Changing! Is RAMP Done?!* (11 Aug 2025); *Become A Mana Base MASTER* (6 Oct 2025), on land quality, fetchability, quantity and mana bases by bracket | **Static** (ramp count and type, the cost of each ramp piece, land count, sources per colour) **+ Sim** (the tester already has land and colour hit rates) |
| P4 | **Interaction to fit the deck.** Interaction can be reactive or proactive, at instant speed on the stack or on the board. The right mix depends on the deck's speed (aggro, midrange, control, combo), its game plan and the meta. Running too little interaction is a top mistake. | *EDH Players Are Building Interaction All Wrong* (29 Mar 2026); *Loses Because of This*, Mistake #3 "Insufficient Interaction" | **Static.** Counts by type (spot removal, wipes, counters, protection), by timing (instant or sorcery) and by cost; compared with deck speed |
| P5 | **Protect the key pieces.** Every Deck Doctor episode adds a protection package for the commander or engine. They value protection that also interacts (Stormtamer-style pieces, cheap counters). | *EDH First Aid Kit* (26 Oct 2026); *Timin & Rhoda* (16 Nov 2026); *Treebeard* (20 Jul 2026); *Gev* (31 May 2026) | **Static** (protection count) **+ Sim** (the tester already logs whether the commander was protected on each turn: `ManaWatcher.java:160-199`) |
| P6 | **Don't over-rely on the commander.** A deck that folds when the commander is removed is broken. | *Your Commander Deck is Probably Broken. Here's Why* (22 Feb 2026), "Over-Reliance on Commander" | **Static** (cards that need the commander) **+ Sim** (win rate when the commander is removed or never cast) |
| P7 | **Themed, not theme-adjacent.** Cards that only sit near the theme dilute the deck. Pick for synergy, not a pile of staples, and build in packages. | *Probably Broken* (22 Feb 2026), "Theme Adjacent vs. Themed Decks"; *First Aid Kit* (26 Oct 2026), closing advice; *Commander Evaluation System* (12 Apr 2026), "Creating Effective Deck Packages" | **Partly static** (synergy density with the commander's text and types); really a judgement call |
| P8 | **Goldfish with intent.** Test the deck alone with a goal in mind ("what do I do by turn 4?"). Cut cards hard after each run. | *Probably Broken* (22 Feb 2026), "Goldfishing with Intent"; *7 Days to Build the Perfect Commander Deck* (21 Jun 2026), on aggressive goldfishing and iteration | **Sim.** Goldfish kill turn, first meaningful play, cards never cast |
| P9 | **Know how the deck wins.** A "winning deck checklist". Their lists carry Finisher / Win Con / WC categories (1–15 cards), and their pre-game template asks for "How this deck wins". | *Probably Broken* (22 Feb 2026), "Building a Winning Deck Checklist"; *ep. 35 Magic Decks That Win* (13 May 2024); *EDH Mismatches? You're Not Using Brackets Right* (8 Dec 2025), template | **Static** (finisher count; which win routes exist) **+ Sim** (how games are won; the tester already records the win turn) |
| P10 | **Quadrant Theory.** Judge each card in four game states: opening, parity, winning and losing. Prefer cards that work in several. Beware win-more cards. Some commanders break parity or protect a lead. They also use it to decide what to cut. | *ep. 38 Quadrant Theory* (3 Jun 2024); *The Framework That Separates Good Commander Players From Great Ones* (5 Apr 2026); *The Commander Evaluation System Every Player Needs* (12 Apr 2026); *7 Days* (21 Jun 2026) | **Sim**, approximately: per-card win rate when cast while ahead, at parity or behind |
| P11 | **Template and categories.** A beginner template of commander, ramp, card draw, removal and interaction, theme, and lands. Later episodes ask players to rethink how much ramp and draw they run. | *ep. 34 Commander Deck Template for Beginners* (6 May 2024); *ep. 35 Magic Decks That Win* (13 May 2024), "Categories and Manacurve", "Lessons on Ramp/Card Draw" | **Static.** The table below shows the numbers from their own lists |
| P12 | **Brackets and power.** Brackets are for communication. Game Changers are an imperfect list. Power comes from consistency (tutors), fast mana, game enders and lockouts, so play pattern matters more than a number. To drop a bracket, swap combo for value and give opponents more agency. Bracket 3 wants more ramp and fewer counters. | *DECODING The New Commander Bracket System* (17 Feb 2025); *EDH Mismatches?* (8 Dec 2025); *Bracket Debate Redux* (17 May 2026); *Shiko Deck Doctor* (14 Sep 2026); *Timin & Rhoda* (16 Nov 2026), "Why bracket three calls for more ramp and fewer counters"; *ep. 44 Power Levels* (26 Aug 2024) | **Static + Sim.** See the bracket-down evidence below |
| P13 | **Rule zero and pre-game talk.** Set expectations before the game. Use a standard deck intro card (commander, bracket, archetype, Game Changers, how it wins). Respect stated preferences, such as "no infinites". | *Ep.4 Rule 0 and Session 0* (14 Aug 2023); *EDH Mismatches?* (8 Dec 2025), plus the public "MMM Pre-game Deck Intro" template; *Timin & Rhoda* (16 Nov 2026) | **Static.** Can be generated from the list |
| P14 | **AI-assisted analysis needs care.** With Deckcheck's creator they discussed: rate the *typical* (median) game rather than the best draw; weight speed most; add "gates" for fast or oppressive decks; AI can hallucinate card text. | *This AI Understands MTG Better Than Most Players* (12 Jan 2026); *Deckcheck's New Threat Index* (5 Oct 2026) | Method guidance for Proliferate's own estimators |
| P15 | **Threat assessment, politics and the archenemy.** How the top dog lowers the heat; deals and reputation; kingmaking; goad and politics in Group Hug. | *Ep.10 I Always Get Targeted* (2 Oct 2023); *Ep.14 Making Deals* (30 Oct 2023); *Ep.19 Kingmaking* (11 Dec 2023); *Can You REALLY Win with GROUP HUG* (9 Jun 2025); *Group Hug essentials* (16 Jun 2025), on goading | **Sim, roughly** (who is ahead), and it feeds the AI; mostly social |
| P16 | **Feel-bad strategies and opponent agency.** Theft and "shrink everything" decks are strong but feel bad to face, so tell the group. In bracket 3 they favour lines that leave opponents room to play. | *Grixis Theft: The Strategy Nobody Wants to Face* (15 Dec 2025); *What Makes Loot So Miserable To Play Against?* (12 Oct 2026); *Shiko Deck Doctor* (14 Sep 2026), "Interaction and opponent agency" | **Static, partly** (counts of theft, stax, mass bounce and lock pieces) |
| P17 | **Boards, wipes and resilience.** Pick wipes that suit your deck (one-sided, or token-friendly). Tokens are weak to wipes and stall in crowded boards. Recursion makes a deck resilient. | Token episodes (7 Jun and 14 Jun 2026); *Witherbloom* (20 Apr 2026), "One-Sided Board Wipes"; *Is RAMP Done?!* (11 Aug 2025), "Board Wipes and Ramp: Risk Management"; *Hidden Gems* (21 Jan 2025), "Resilience and Recovery" | **Static** (wipe and recursion counts; share of the deck that a wipe would hit) **+ Sim** (recovery after a wipe) |
| P18 | **Tokens.** Tokens act as "virtual cards" in place of card draw. Balance board presence against hand size. Learn the payoff vocabulary (anthems, sac outlets, draw-on-token, doublers). Combat keywords matter. Know the common token-deck mistakes. | *Timmy's First Goblin Deck VS. Galaxy Brain Tokens* (7 Jun 2026); *These Token Synergy Cards Will Transform Your MTG Deck* (14 Jun 2026) | **Static** (producer-to-payoff ratio, anthem / sac outlet / draw-engine counts) |
| P19 | **Process and speed.** Travis builds fast; Derek builds over months. Both rely on templates, reps, iteration and a well-organised collection, and they cut with Quadrant Theory and categories. | *7 Days to Build the Perfect Commander Deck* (21 Jun 2026); *ep. 35* (13 May 2024), each host's process | **Sim** (A/B testing of versions) |
| P20 | **Playgroup health.** Covers competitiveness, tilt, bad-luck slumps (and how to reduce luck), what makes a good meta, groups drifting apart, and faster games (variants, lower life, turbo cantrips). | *Ep.8 What is a Good Meta?* (18 Sep 2023); *Ep.17 Bad Luck Slump* (27 Nov 2023); *ep. 26 Competitiveness* (12 Feb 2024); *ep. 31 Tilt* (25 Mar 2024); *ep. 40 When Your Group Gets Competitive* (17 Jun 2024); *Why is My EDH Magic Group FALLING APART?* (25 Jun 2025); *SPEED UP Your Magic Games* (28 Jul 2025) | **No**, apart from game length (the tester has win and loss turns) |
| P21 | **Proxies.** They use proxies. They see them as accessibility and creativity, ask for transparency, and note that proxies interact with brackets and power. | *We Use Proxy MTG Cards!* (26 Apr 2026); *News From The Warfront 1: Can I Kick a Player for Proxies?* (1 Jul 2024); *ep. 43 Hot Takes* (29 Jul 2024) | **No.** Context: Proliferate already lets people try cards before buying them |
| P22 | **Mulligans and consistency.** There is little dedicated content. Consistency, luck and tutors come up inside the bracket episodes, and "mitigate luck" inside *Bad Luck Slump*. | *Bracket Debate Redux* (17 May 2026), "Deck Consistency and Luck", "The Role of Tutors"; *Ep.17 Bad Luck Slump* (27 Nov 2023) | **Sim.** Thin source: treat mulligan features as Proliferate's own idea, not theirs |

### What their own lists say (measurable evidence for P3, P4, P5, P9 and P11)

Role counts in the final 100-card lists of 15 decks linked from the show notes. These are 12 Deck Doctor rebuilds plus their own or community brews: Marvel, Treebeard, Carnage, Shiko, Lorehold, Timin & Rhoda, Pantlaza, Georgiou, Araumi, Estrid, Aphelia, Loot, Dark Leo & Shredder, Witherbloom and Belbe.

Archidekt categories can overlap (a card can be both Ramp and Land), and naming varies from list to list. For example, Pantlaza uses CD for card draw, TR for targeted removal, Prot for protection and BW for board wipes. Treat these numbers as bands, not rules.

| Role | Range seen | Median | Notes |
|---|---|---|---|
| Lands | 35–42 | 37 | One list reports 49, probably because it double-tags MDFC or utility lands |
| Card draw / selection | 11–30 | 18 | Highest in Pantlaza (30) and Araumi (25); lowest in Loot (11), a pump-protection deck |
| Removal / interaction, all kinds | 7–21 | 15 | Timin's "Interaction" covers 20 cards; Loot has 7 plus 14 "thematic removal" |
| Ramp | 4–27 | 14 | 42 in Witherbloom (dork-heavy, land-matters); 4 in the Marvel upgrade, which spends those slots on battlefield pressure |
| Protection | 2–16 | 10 | Voltron and commander-centric decks run 12–16 |
| Recursion | 1–14 | about 6 | |
| Board wipes / mass disruption | 4–7, where tagged | n/a | Tagged in only 3 lists |
| Finisher / win con | 1–15, where tagged | n/a | Tagged in 7 lists |
| Tutors | 1–5, where tagged | n/a | Usually Bracket 3; bracket-down rebuilds cut tutors |

**Bracket-down evidence (P12).**
- **Shiko, Bracket 4 to 3** (14 Sep 2026). Of the 25 cards removed, most were tutors or card-finders (Gifts Ungiven, Mystical Tutor, Spellseeker, Imperial Recruiter, Step Through), free or efficient counters (Force of Will, Dovin's Veto), combo and storm pieces (Underworld Breach, High Tide, Brain Freeze, Dualcaster Mage, Twinflame), plus Mystic Remora and Narset, Parter of Veils. The 25 added cards were three Signets, "Thirst for…" draw spells and value or token engines (Monastery Mentor, Archmage Emeritus, Veyran).
- **Timin & Rhoda, Bracket 3** (16 Nov 2026). The removed cards included Force of Will, Misdirection, Flare of Denial, Snap and High Tide. Added: Mind Stone, Fellwar Stone, Azorius Signet, Talisman of Progress and Cyclonic Rift.

This matches the stated rule: more ramp, fewer counters, no tutor or combo density.

---

## Already covered in Proliferate

Checked in code on 2026-12-10. Paths are relative to `E:\Proliferate`.

| Principle | What Proliferate has | Where | Gap left |
|---|---|---|---|
| P1 real curve | Paper curve by mana value (commander excluded) and average mana value of nonland cards. The **real-curve analysis** (effective cost including equip, role tags, first proactive turn, mana used on turns 1–6, stuck cards) is being built, per the brief | `bridge/web/app/views/lab.js:177-186`, `:209` | Not in the repo yet: no hits for "effective cost", "first proactive" or role tags in `bridge/src` or `bridge/web/app`. Every idea below that depends on role tags assumes it lands |
| P2 velocity | Tester: average cards drawn per game after the opening hand (draws plus tutors to hand) | `bridge/src/mtgar/bridge/Report.java:122`, `:439` | No static draw/selection count; no "cards seen by turn N" |
| P3 ramp and mana | Lands count and share; tester land-drop, colour and stuck/flood stats (average lands, ≥N lands, mana sources, all colours by turn 3/5, missed drops, stuck on ≤3 lands at turn 5, flooded at turn 8) | `lab.js:174`, `:199`; `Report.java:46-99`, `:279-313`; `labtest.js:308` | No ramp count or ramp type; no "late ramp" flag; no pips-against-sources check (gap doc #20) |
| P4 interaction | None in the Lab | none | Counts by type, timing and cost |
| P5 protection | Tester: commander protected (hexproof, shroud, ward or indestructible) per turn; commander out, ready and cast turn | `ManaWatcher.java:160-199`; `Report.java:53-55`, `:119-121` | No static protection count |
| P6 commander dependency | Tester: commander activations, casts, times it left the battlefield (engine stats) | `Report.java:528-533` | No "win rate when the commander is removed or never cast" |
| P8 goldfish | **Practice (goldfish)**: a dummy seat at 999 life, plus sandbox tools; never counted in records | `bridge/web/app/views/play-practice.js:1-30`; `SandboxSupport.java` | No goldfish *metrics* (kill turn, first proactive play), no batch goldfish run |
| P9 win plan | Tester: win rate with 95% range, average and median win turn and loss turn, likely wins; records show *how* each game ended | `Report.java:33-44`; `lab.js:327-331` | No static win-route check; no finisher count |
| P10 quadrants | Tester: per-card win rate when cast vs not cast, games cast and games seen | `Report.java:176-180` | Not split by game state (ahead / parity / behind) |
| P12 brackets | Bracket estimate: Game Changers (0 → B2, 1–3 → B3, 4+ → B4), mass land denial, extra turns (3+ → B4), curated two-card combos (early → B4), tutors for information, B5 only if every signal agrees. The Game Changers list can be refreshed from Scryfall | `BracketAnalyzer.java:189-288`; `lab.js:240-301`; `bridge/web/app/data/commander-brackets.json` | No speed signal, no fast-mana or free-interaction count, no "how to move down a bracket" advice |
| P13 rule zero | Bracket box with reasons; deck name and commander art | `lab.js:257-289` | No shareable one-card summary |
| P14 analysis method | Labelled "estimated"; notes explain the limits | `BracketAnalyzer.java:251-255` | Not yet using the median game or a turn clock (P14 / DTI ideas) |
| P15 threat and AI | AI personalities from Forge `.ai` profiles (Default, Cautious, Reckless, Hard, Hardest, Experimental), an "AI never mulligans" switch, starting life | `AiStyles.java:20-127`; `docs/APP-API.md:534` | No threat-assessment hints of our own |
| P19 process | Records per saved deck (W–L, last 8 games); tester with a seed | `lab.js:302-333`; `RecordsStore.java` | No version-vs-version comparison |
| P22 mulligans | London mulligan sample hand with a free first mulligan; tester mulligan rate, distribution and lands in the kept hand | `lab.js:339-418`; `Report.java:327-337` | No keep/mulligan advice; no win rate by opening-hand lands |
| Playgroup / brackets end to end | The gap doc ranks bracket-matched AI opponents #1 | `docs/PLAYER-WISHES-GAP-2026-12.md:86` | `bracket:<n>` opponent filter (gap doc) |

---

## Ranked feature ideas

**Effort:** S = up to 1 day, M = 1–3 days, L = more than 3 days (same scale as the gap doc). **QW** = quick win. Rank weighs player value, fit with the principles above and effort.

| # | Idea | What it does for the player | How to measure or estimate | Eff | Caveats |
|---|---|---|---|---|---|
| 1 **QW** | **Role-package panel ("Deck Doctor check")** (P3, P4, P5, P11, P17) | One card in the Lab Overview showing counts for Ramp, Draw/Selection, Spot removal, Wipes, Counters, Protection, Recursion, Tutors and Finishers. Each count has a "typical band", and a single line suggests the weakest area ("Only 6 draw cards: most tuned Commander lists run 12–20") | **Static**, from the role tags in the real-curve work. Bands start from the MMM medians above (draw 18, removal 15, ramp 14, protection 10, lands 37), cross-checked with common community templates. Show bands, not targets | S once role tags exist (M otherwise) | Oracle-text tagging misses odd cards. A user override per card ("count this as ramp") fixes most of that. Bands differ by archetype (Loot runs 11 draw on purpose), so wording must stay advisory. Cite the source of the bands in the UI |
| 2 **QW** | **Pre-game deck intro card ("Rule zero card")** (P9, P12, P13, P16) | A shareable card: commander art, estimated bracket, archetype, Game Changers, **how it wins**, and flags for infinite combos, extra turns, mass land denial, number of tutors, theft or stax. "Copy as text" and "Save as image". It mirrors the hosts' public template field for field | **Static.** Bracket and flags come from `BracketAnalyzer` output. Archetype and win routes come from idea #3, or a user-picked dropdown plus a free-text "how it wins" saved with the deck meta | S (with user-entered archetype and win line); M (auto-filled) | Auto-guessed archetype will be wrong sometimes, so let the user edit it. Image export through canvas. Purely local, nothing uploaded |
| 3 | **Game-plan / win-condition check** (P7, P9) | Answers "how does this deck win, and how many cards push that plan?" Detects routes such as combat (evasion, anthems, extra combats), commander damage (Voltron), drain/burn, combo (curated list), alt-win, mill and poison. Shows the cards in each route and warns "no clear finisher" or "plan spread over 4 routes with ≤3 cards each" | **Static:** oracle-text patterns plus the commander's text (combat, damage, life loss, "you win the game", mill, infect) and the existing combo list. **Sim:** confirm with the tester's records of how games were won and the average win turn | M | Pattern rules are rough. Value and control decks win through "whatever is left", so show this as information, not a grade. Never call a deck broken because of this check |
| 4 | **"Move down / up a bracket" advice and a speed signal** (P12, P14) | Under the bracket estimate: "These cards push it up: 2 Game Changers, 4 tutors, 2 free counters, 1 early combo, 3 fast-mana pieces." Plus "To play at Bracket 3: consider cutting X, Y; usual swaps are tutors → card draw, free counters → mana rocks." If a tester run exists: "median win turn 6: plays fast for Bracket 3" | **Static:** new counts for fast mana (0–1 mana producers netting extra mana), free spells (alternative cost "rather than pay") and tutors (already detected). **Sim:** median win turn from the last tester run, used as a *warning gate* only, like Deckcheck's gates, which can only raise a bracket | M | Wizards' brackets are about intent, so the advice stays "estimated". A speed gate depends on Forge's AI piloting the deck, which can understate combo decks the AI can't play (see the gap doc on "AI can't pilot this"). Don't auto-rewrite lists |
| 5 | **Quadrant stats in the tester** (P10) | Per card: win rate when cast **while ahead / at parity / behind**, plus a "win-more" flag (cast mostly when already ahead, with little lift) and a "comeback" flag (lifts win rate when behind). It answers the hosts' "what do I cut?" question with data | **Sim.** At each cast, ManaWatcher snapshots a simple board score (life share, total power on board, cards in hand) against the table average, then buckets it. `Report.java` already has per-card cast and win counts to extend | M | Needs enough games per card (show "n" and hide small samples; the tester already has 95% ranges for the deck). Board score is a heuristic. Correlation is not causation |
| 6 | **Commander-dependency test** (P6) | "Without its commander this deck wins 9% (vs 31%)". "62% of your nonland cards mention or need the commander" | **Static:** cards whose text interacts with the commander's types, keywords or "commander". **Sim:** an optional tester mode where the commander is never castable, or the AI removes it on its first turn, compared against a normal run. The tester already records commander casts and times it left the battlefield (`Report.java:528-533`) | M | A commander-less run is artificial. Some decks are *meant* to lean on the commander (Voltron). Show the number with context |
| 7 **QW** | **Interaction profile (proactive vs reactive, speed fit)** (P1, P4) | Splits interaction into instant vs sorcery speed, ≤2 mana vs more, stack (counters) vs board, and targeted vs mass. Compares that with deck speed from the real curve (first proactive turn, average effective cost): "Fast deck with 9 reactive counters: consider proactive removal" | **Static**, from role tags plus type line and cost | S after role tags | Speed labels are heuristics. Meta-dependent advice (the hosts tailor to their group) can't be known, so mention it in the copy |
| 8 **QW** | **Ramp fit check** (P3) | Flags late ramp (ramp costing 4 or more), the share of mana dorks (wipe-vulnerable), ramp vs curve ("curve tops out at 4 and runs 18 ramp: some could become draw"), and colour fixing vs number of colours | **Static:** role tags plus mana value and type, effective cost from the real curve. Optionally cross-check with the tester's stuck and flood rates | S | Thresholds are opinion. Big-mana decks want late ramp, so keep it as hints |
| 9 | **Mulligan advisor from simulated hands** (P22) | "Keep 7s with 2–4 lands and an early play: 78% of hands. Hands with 2 lands and no ramp: win rate 19% vs 30%." In the sample hand, label the current hand "usually keep" or "usually mulligan" | **Static Monte Carlo** (client-side, as in gap doc #20): lands, early proactive plays and ramp in the opening 7. **Sim:** cross the tester's opening-hand land count (`Report.java` openingHandLands) with the result to get win rate by kept-hand profile | S (Monte Carlo) / M (tester crossing) | The hosts barely cover mulligans, so this is Proliferate's own feature. AI keep and mull decisions in the tester follow Forge's logic, not the player's |
| 10 | **Version A/B compare ("Deck Doctor diff")** (P8, P19, P12) | Save a version, edit, then "Compare": the card diff in the hosts' **Added / Removed** style, and tester deltas (win rate with ranges, median win turn, first proactive turn, stuck %, commander turn) for both versions on the same seeds | **Sim:** run the tester twice with one seed set (the seed is already in the report config, `Report.java:153`); show deltas only when ranges don't overlap | M–L | Doubles test time. Many small changes won't be measurable at 50–100 games, so say so clearly instead of showing noise |
| 11 | **Goldfish metrics** (P1, P8) | From Practice games, or a new batch "goldfish 50 games" run: turn of first proactive play, mana spent on turns 1–6, average goldfish kill turn against a 40-life dummy, cards never cast | **Sim:** the goldfish dummy already exists. Add ManaWatcher counters for mana spent and the first proactive cast (from role tags), and a batch mode in the tester with the practice opponent | M | Forge's AI pilots the deck in batch mode. Goldfish speed ignores interaction, so label it "best case with no opponents" |
| 12 | **Resilience / wipe recovery** (P17) | Static: "A wrath would hit 41% of your nonland cards; you have 5 recursion and 2 wipe-protection effects." Sim: turns to rebuild board power after a mass removal | **Static:** share of creatures and tokens, recursion count, protection effects such as "indestructible to all". **Sim:** detect a mass-removal event in ManaWatcher and measure board power after 2 and 4 turns | M (static S) | Sim depends on opponents actually wiping, so the sample may be small. Board power is a rough proxy |
| 13 | **Threat-assessment hints for the AI and a table "who's ahead" chip** (P15, P10) | AI opponents gang up on the real archenemy (highest board score, engine count, or a known combo assembled) rather than the closest target. A small "Leading" chip at the table teaches threat reading | **Sim / live:** the board score from idea #5, computed for every seat. AI side: tune Forge's attack and target choices through AI profile properties where they exist, or a bridge-side hint | L | Forge's AI targeting is hard to steer from outside. A risk of making the AI "gang up on the human" unfairly. Must stay an option and be tested with the AI styles |
| 14 | **Feel-bad / opponent-agency flags** (P16, P13) | On the rule zero card: "Contains theft (6), mass bounce (2), stax-style locks (3)" so people can talk before the game, as the hosts recommend for theft decks | **Static:** curated name lists plus patterns ("gain control of", "can't untap", "players can't cast") | S–M | Salt is subjective. Show counts, not judgements. Keep the list dated and editable like the Game Changers data |
| 15 | **Tokens archetype helper** (P18) | For token decks: producer-to-payoff ratio, anthems, sac outlets, draw-from-tokens, doublers, wipe exposure | **Static:** role tags plus token patterns ("create … token") | S after tags | One archetype only. Generalise later into "archetype packs" (Voltron, Aristocrats, Spellslinger, Reanimator, all covered by the show) |

**Just below the cut:**
- A Velocity tile (P2): static count of draw and selection, plus "cards seen by turn 6" from the tester. Effort S.
- "Speed up games" presets (P20): lower starting life, which already exists; a turbo-cantrip variant. Effort S.
- Show the tester's average game length as "game length at this table" for playgroup fit (P20). Effort S.
- A bracket fairness check from records (win rate against precons of a chosen bracket, once the gap doc's `bracket:<n>` opponent filter exists). Effort M.

**Quick wins:**

| Quick win | Idea # | Depends on |
|---|---|---|
| Role-package panel with MMM-derived bands | 1 | Real-curve role tags |
| Rule zero / pre-game deck intro card (copy as text) | 2 | `BracketAnalyzer` output; user-entered archetype and "how it wins" |
| Interaction profile (instant/sorcery, cheap/expensive, stack/board) | 7 | Role tags |
| Ramp fit check (late ramp, dork share, ramp vs curve) | 8 | Role tags, effective cost |
| Mulligan Monte Carlo label on the sample hand | 9 (static half) | None (client-side) |
| Fast-mana and free-spell counts in the bracket box (information only) | 4 (static half) | None (oracle patterns, as with tutors) |

---

## Sources (accessed 2026-12-10)

**Podcast feeds and listings**
- RSS feed (Spotify for Creators/Anchor): https://anchor.fm/s/e6031a38/podcast/rss (172 items, 24 Jul 2023 to 7 Dec 2026)
- Podnews listing (RSS, hosts, website): https://podnews.net/podcast/i11dkx
- iHeart: https://www.iheart.com/podcast/269-my-mythical-meta-119635874/ (latest 24 episodes with links)
- Podbay: https://podbay.fm/p/my-mythical-meta (403, not used). Podcast Guru: https://app.podcastguru.io/podcast/1699421563/ (not needed; the RSS feed covered it)
- El Dorado Gaming: https://eldoradogaming.com; blog https://eldoradogaming.com/blogs/the-blog-of-el-dorado (posts for ep. 34 and 35, 22 May 2024, which have chapters only)
- YouTube channel: https://youtube.com/@mymythicalmeta (exists; the page didn't render for fetch; no captions used)

**Episodes cited** (all pages under `https://podcasters.spotify.com/pod/show/mymythicalmeta/episodes/`)

| Date | Episode | URL slug |
|---|---|---|
| 14 Aug 2023 | Ep.4 Rule 0 and Session 0 | `My-Mythical-Meta-Ep-4---Rule-0-and-Session-0-e283knh` |
| 18 Sep 2023 | Ep.8 What is a Good Meta? | `My-Mythical-Meta-Ep-8---What-is-a-Good-Meta-e29fa62` |
| 2 Oct 2023 | Ep.10 I Always Get Targeted | `My-Mythical-Meta-Ep-10---I-Always-Get-Targeted-e29qgc5` |
| 30 Oct 2023 | Ep.14 Making Deals | `My-Mythical-Meta-Ep-14---Making-Deals-e2b8a4a` |
| 27 Nov 2023 | Ep.17 Bad Luck Slump | `My-Mythical-Meta-Ep-17---Bad-Luck-Slump-e2c9p1m` |
| 11 Dec 2023 | Ep.19 Kingmaking | `My-Mythical-Meta-Ep-19---Kingmaking-e2cs4hq` |
| 12 Feb 2024 | ep. 26 Competitiveness | `My-Mythical-Meta-ep--26---Competitiveness-e2fer47` |
| 25 Mar 2024 | ep. 31 Tilt | `My-Mythical-Meta-ep--31---Tilt-e2hea7h` |
| 6 May 2024 | ep. 34 Commander Deck Template for Beginners | `My-Mythical-Meta-ep--34---Commander-Deck-Template-for-Beginners-e2j1dcp` |
| 13 May 2024 | ep. 35 Magic Decks That Win | `My-Mythical-Meta-ep--35---Magic-Decks-That-Win-e2j681u` |
| 27 May 2024 | ep. 37 Mana Curves and Card Advantage | `My-Mythical-Meta-ep--37---Mana-Curves-and-Card-Advantage-e2jn1dp` |
| 3 Jun 2024 | ep. 38 Quadrant Theory in Magic: The Gathering | `My-Mythical-Meta-ep--38---Quadrant-Theory-in-Magic-The-Gathering-e2jt840` |
| 17 Jun 2024 | ep. 40 When Your Group Gets Competitive | `My-Mythical-Meta-ep--40---When-Your-Group-Gets-Competitive-e2kqkrg` |
| 1 Jul 2024 | News From The Warfront 1: Can I Kick a Player for Proxies? | `News-From-The-Warfront-1---Can-I-Kick-a-Player-for-Proxies-e2l8c61` |
| 29 Jul 2024 | ep. 43 Hot Takes: You Should Be GRATEFUL Your Hobby Is So Expensive | `My-Mythical-Meta-ep--43-Hot-Takes---You-Should-Be-GRATEFUL-Your-Hobby-Is-So-Expensive-e2lj5o5` |
| 26 Aug 2024 | ep. 44 Power Levels | `My-Mythical-Meta-ep--44---Power-Levels-e2n3m4o` |
| 21 Jan 2025 | Hidden Gems in Last Year's Commander Decks | `Hidden-Gems-in-Last-Years-Commander-Decks-e2tp3i4` |
| 17 Feb 2025 | DECODING The New Commander Bracket System | `DECODING-The-New-Commander-Bracket-System-Old-EDH-is-GONE-e2urtnt` |
| 9 Jun 2025 | Can You REALLY Win with GROUP HUG in EDH? | `Can-You-REALLY-Win-with-GROUP-HUG-in-EDH-or-Is-It-a-LOSING-Strategy-e33qc6f` |
| 16 Jun 2025 | These Cards Are ESSENTIAL For Group Hug EDH Decks | `These-Cards-Are-ESSENTIAL-For-Group-Hug-EDH-Decks-e34a7nk` |
| 25 Jun 2025 | Why is My EDH Magic Group FALLING APART? | `Why-is-My-EDH-Magic-Group-FALLING-APART-e34mncl` |
| 28 Jul 2025 | SPEED UP Your Magic Games With These Rules and Variants | `SPEED-UP-Your-Magic-Games-With-These-Rules-and-Variants-e35u7jg` |
| 11 Aug 2025 | EDH Meta Changing! Is RAMP Done?! | `EDH-Meta-Changing--Is-RAMP-Done-e36k75h` |
| 6 Oct 2025 | Become A Mana Base MASTER in 50 Minutes | `Become-A-Mana-Base-MASTER-in-50-Minutes-e3924co` |
| 8 Dec 2025 | EDH Mismatches? You're Not Using Brackets Right | `EDH-Mismatches--Youre-Not-Using-Brackets-Right-e3bug6v` |
| 15 Dec 2025 | Grixis Theft in Magic: The Strategy Nobody Wants to Face | `Grixis-Theft-in-Magic--The-Strategy-Nobody-Wants-to-Face-e3c9h17` |
| 12 Jan 2026 | This AI Understands MTG Better Than Most Players | `This-AI-Understands-MTG-Better-Than-Most-Players-e3de3es` |
| 16 Feb 2026 | Your Commander Deck Loses Because of This | `Your-Commander-Deck-Loses-Because-of-This-e3evh8k` |
| 22 Feb 2026 | Your Commander Deck is Probably Broken. Here's Why | `Your-Commander-Deck-is-Probably-Broken--Heres-Why-e3fdjrb` |
| 29 Mar 2026 | EDH Players Are Building Interaction All Wrong | `EDH-Players-Are-Building-Interaction-All-Wrong-e3h2dno` |
| 5 Apr 2026 | The Framework That Separates Good Commander Players From Great Ones | `The-Framework-That-Separates-Good-Commander-Players-From-Great-Ones-e3hc0j7` |
| 12 Apr 2026 | The Commander Evaluation System Every Player Needs | `The-Commander-Evaluation-System-Every-Player-Needs-e3hkh4u` |
| 20 Apr 2026 | Witherbloom is Broken When You Do This | `Witherbloom-is-Broken-When-You-Do-This-e3i53u6` |
| 26 Apr 2026 | We Use Proxy MTG Cards! | `We-Use-Proxy-MTG-Cards--Roast-us-in-the-comments-e3iedvt` |
| 17 May 2026 | Bracket Debate Redux | `Bracket-Debate-Redux--I-Was-Wrong-About-Everything-e3jbgos` |
| 31 May 2026 | Aggressive Rakdos in Commander: Gev, Scaled Scorch | `Aggressive-Rakdos-in-Commander-Gev--Scaled-Scorch-Deck-Deep-Dive-e3k2ohf` |
| 7 Jun 2026 | Timmy's First Goblin Deck VS. Galaxy Brain Tokens | `Timmys-First-Goblin-Deck-VS--Galaxy-Brain-Tokens--How-to-Play-Token-Armies-in-MTG-e3kahgd` |
| 14 Jun 2026 | These Token Synergy Cards Will Transform Your MTG Deck | `These-Token-Synergy-Cards-Will-Transform-Your-MTG-Deck-e3kn8na` |
| 21 Jun 2026 | 7 Days to Build the Perfect Commander Deck | `7-Days-to-Build-the-Perfect-Commander-Deck-e3l0sks` |
| 20 Jul 2026 | Treebeard Commander Gets a Complete Lifegain Overhaul | `Treebeard-Commander-Gets-a-Complete-Lifegain-Overhaul-e3mb43t` |
| 14 Sep 2026 | Deck Doctor: Can We Take This Shiko Deck DOWN A Bracket? | `Deck-Doctor-Can-We-Take-This-Shiko-Deck-DOWN-A-Bracket-e3oq0r8` |
| 5 Oct 2026 | Deckcheck's New Threat Index | `Deckchecks-New-Threat-Index--The-EDH-Power-Scale-That-Doesnt-Miss-e3pst27` |
| 12 Oct 2026 | What Makes Loot So Miserable To Play Against? | `What-Makes-Loot-So-Miserable-To-Play-Against-e3qa662` |
| 26 Oct 2026 | The EDH First Aid Kit: Cards To Instantly Improve Your Deck | `The-EDH-First-Aid-Kit-Cards-To-Instantly-Improve-Your-Deck-e3r1i67` |
| 16 Nov 2026 | Timin & Rhoda Deck Tech: No Infinite Combos Required | `Timin--Rhoda-Deck-Tech-No-Infinite-Combos-Required-e3sejbf` |

**Linked material**
- MMM Pre-game Deck Intro template (public Google Doc, linked 8 Dec 2025). Its fields are Commander, Bracket, Archetype, Game Changers and How this deck wins: https://docs.google.com/document/d/1WYmmCiDDTmaUHMdXRmz4btO5fT5iR1AnrS4GEina99k/
- Deckcheck blog, linked 5 Oct 2026. https://deckcheck.co/blog/deckcheck-threat-index describes 12 benchmarks graded S/A/B/C/F and scored out of 96, with speed weighted most, the median game, and gates that can only raise a bracket. Also https://deckcheck.co/blog/replacing-crispi
- Archidekt profile: https://archidekt.com/u/MyMythicalMeta. Deck lists read (`https://archidekt.com/decks/<id>`):

| Deck | Archidekt id |
|---|---|
| Shiko | 25983496 |
| Timin & Rhoda | 28280400 |
| Treebeard | 24152939 |
| Carnage | 25050264 |
| Lorehold | 26218558 |
| Marvel | 23768656 |
| Pantlaza | 23882731 |
| Georgiou | 28075102 |
| Araumi | 25932292 |
| Estrid | 25049839 |
| Aphelia | 25012116 |
| Loot | 27288040 |
| Dark Leo & Shredder | 20594416 |
| Witherbloom | 21687035 |
| Belbe | 22127161 |

---

## Verified OK (coverage)

**External:**
- Parsed the whole RSS feed: 172 items with titles, dates, links and show notes. Read the full notes of about 45 deckbuilding, bracket and playgroup episodes.
- Read the iHeart page (24 latest), Podnews, the El Dorado blog index and the ep. 34/35 posts, the public template doc, and the Deckcheck DTI post.
- Read 15 Archidekt lists through the public JSON. Category counts were computed locally with a script in the session scratchpad.

**Code checked:**
- Read in full: `bridge/web/app/views/lab.js` (429 lines) and `bridge/src/mtgar/bridge/BracketAnalyzer.java` (335 lines).
- Grepped or partly read: `Report.java` (metrics keys at :24-180, :279-339, :528-550), `ManaWatcher.java:143-200`, `AiStyles.java`, `labtest.js:15`, `:280-311`, `play-practice.js:1-30`, `docs/APP-API.md`, `docs/PROTOCOL.md`, and all of `docs/PLAYER-WISHES-GAP-2026-12.md`.
- Absence greps over `bridge/src`, `bridge/web/app`, `docs`, `README.md` and `progress.md` found no role tagging, effective cost, first proactive play or ramp/removal counting. The `proactive|reactive|stuck` hits are in table and stack UI and the tester's land-stuck metric.

**Not done:**
- No YouTube captions or transcripts. No Facebook, Patreon or Reddit. Podbay returned 403.
- No code edited.
- The real-curve feature the brief describes isn't in the repo yet, so ideas 1, 7, 8, 11 and 15 assume its role tags.
