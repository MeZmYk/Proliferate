# Deck tester accuracy review (2026-12-09)

I read the deck tester's code and checked the parts that decide results by running real games:
- `DeckTester.java`: game runner
- `LiveGame.java`: game setup and win/loss detection
- `Shortcuts.java`: early end and concede
- `Report.java`: counting and reports
- `ManaWatcher.java`: lands and mana stats
- `DeckImport.java`: deck reading

I also read the Forge code they depend on: first-player choice, AI profile, AI time limit and draw logic.

## Bottom line

The win/loss counting is correct, and the games are real Forge games with full rules. Nothing found inflates or deflates your win rate by mistake. The real limits are about **what** is being measured:
- These are games played by Forge's AI.
- The AI is weaker in the tester than in this Forge build's normal matches.
- Small sample sizes swing a lot.

## Verified correct

| Area | Finding | How checked |
|---|---|---|
| Who goes first | Random each game (Forge coin flip, `GameAction.determineFirstTurnPlayer`). Your seat number gives no advantage. | Forge source |
| Rules | Forge's own Commander rules: 40 life, command zone, tax, 21 commander damage, color identity. | Source; Irulan rules tests (26/26) |
| Opponent decks | All 184 Forge Commander precons load as complete, legal decks with every card recognized. | `DeckCheck --all`: 184 OK, 0 problems |
| AI fairness | Every seat uses the same AI profile ("Default") with the same time limit. | Forge source; no preferences file overrides it |
| Win/loss/draw counting | Winner, eliminations, turn-cap and time-limit draws, and errors are all handled consistently. Errors are listed and excluded, never silently counted. | Source; past runs: 0 errors in 350 games |
| Early end ("likely win") | With early end turned off, I replayed the rule on 50 traced games. It would have stopped 13. **It named the real winner 13 of 13 times**, usually 0–2 rounds before the real end. | Two 25-game traced runs (Mutant Menace, Irulan test deck) |
| Concede rule | Conservative and rare: 0–4 per 100 games in your runs. | Your past results |
| Lands and mana stats | Correct per-turn snapshots. Only the final turn of a game isn't recorded, which trims data but doesn't skew it. | Source |

## Things that affect how you should read the results

1. **The tester runs a weaker AI than this Forge build's normal matches.**
   - A normal Forge desktop match turns on the fork's lookahead AI (`MATCH_AI_FLAT_MONTE_CARLO`, default on, at max strength) with 5 seconds per decision.
   - The tester creates games directly (`LiveGame.play` → `match.createGame()`), which skips that setup. So every tester game uses the plain heuristic AI, capped at 2 seconds per decision. When the limit is hit, the AI keeps whatever it had decided so far.
   - It's fair, because all seats get the same AI. But complex decks (combo, untap loops, equipment/voltron, drain engines) are played worse than a person would play them.
   - Your Dec 7 run (Captain America equipment deck, 4 players: 3 wins in 150 games, 123 losses to combat damage) is most likely this effect, not a counting error.

2. **Forge AI blind spots for specific cards.**
   - Mind Over Matter: the AI always chooses "tap", so it never untaps your own permanents. The card's script is also flagged `AI:RemoveDeck:All`.
   - "You and target opponent draw" abilities (Loran of the Third Path and others) are never activated by the AI. A hard-coded rule in `DrawAi.java` causes this. Irulan's script works around it.
   - Cards the AI misplays make a deck look weaker than it is.

3. **"Win % when cast vs not cast" per card is correlation, not card strength.**
   - Cards get cast more in long games and in games you're already winning or surviving. A card with a lower "when cast" number is not necessarily bad.
   - Example: in your Klothys run, Magus of the Moon showed 31% vs 48%, but that gap doesn't show it hurts the deck.
   - "Games seen" also undercounts cards cast straight from the library or graveyard (Sunforger, tutors to the battlefield), so "cast" can be higher than "seen".

4. **Sample size.**
   - With 100 games, a 43% win rate really means roughly 33–53% (95% range). Two 100-game runs of the same deck can differ by 10+ points by chance.
   - The report doesn't show this range.
   - Same seed does not replay the same games. Forge's shuffler is shared between the 2 parallel games, so runs vary.

5. **Opponent pool.**
   - "random" picks from all 184 precons. About 70% are from 2021–2026, but some go back to 2011. Your win rate is against that mix, not against tuned decks.
   - Use a fixed precon or `random:<colors>` to test specific matchups.

6. **Deck import warnings don't block a run.**
   - Off-color cards and wrong card counts are warnings, and the deck still plays.
   - In a list with no section headers, a blank line followed by 3+ cards turns everything after it into an unplayed sideboard.
   - Check the card count and warnings on step 1 before running.

7. **Labels.** "Combat damage" vs "noncombat" losses use the last damage that player took that turn. Someone hit in combat and then drained the same turn is labeled "combat". This only affects the "how it lost" column.

## Suggested improvements (not made)

- Show a margin-of-error range next to every win rate.
- Label the per-card numbers as correlation, or replace them with a better measure.
- Add an optional "strong AI" setting: lookahead AI plus 5 s per decision, like a normal Forge match. Slower, but closer to good play.
- Optionally fix Forge's Mind Over Matter choice (one line of Java plus a Forge rebuild).
