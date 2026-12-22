# Proliferate's changes to the Forge engine

Copied over a fresh Forge checkout (the commit in `engine/FORGE_COMMIT`) before it is built. The release workflow does this, and so does `java bridge/Launcher.java setup` (R15 release: it copies every file that differs, then rebuilds Forge and re-packs the cards if anything changed). By hand: copy `engine/patches/*` (not this README) over `engine/forge/`, then rebuild.

- `forge-ai/.../DrawAi.java`, `TapAi.java`, `TapOrUntapAi.java`, `PlayerControllerAi.java`: AI fixes, made 2026-12-09, so the AI chains untap effects with Princess Irulan Corrino activations. Originals are in `backups/2026-12-09_ai-fixes/`.
- `cardsfolder/f/freed_from_the_real.txt`, `m/magewrights_stone.txt`, `m/mind_over_matter.txt`: `AI:RemoveDeck:All` removed, so the AI uses them.
- `cardsfolder/d/dark_deal.txt`, `j/jaces_archivist.txt`, `p/psychosis_crawler.txt`, `v/vizier_of_tumbling_sands.txt`, `w/whispering_madness.txt`, `w/windfall.txt` (2026-12-09 12:26) and `d/dualcaster_mage.txt`, `r/riot_control.txt`, `t/timely_ward.txt` (2026-12-09 15:38): the same change (`AI:RemoveDeck:All`, and for Dark Deal and Whispering Madness also `AI:RemoveDeck:Random`, removed). They were made in the local engine/forge only; R15 release copied them here so CI releases match local builds (originals in `backups/2026-12-09_12-26-11_jaces_archivist_and_5_more/` and `backups/2026-12-09_15-38-17_dualcaster_mage_and_2_more/`, private).
- `cardsfolder/upcoming/*.txt`: hand-written scripts for Dune cards that Forge didn't have yet.
- `forge-core/.../token/TokenDb.java` (R15 release, 2026-12-10): every method that reads or fills the token cache is `synchronized`, and `iterator()` returns a copy. Forge fills that cache lazily and unsynchronised; Proliferate runs several games at once (the deck tester's parallel games, a live game beside them), and two games creating tokens together corrupted the cache: ConcurrentModificationException, or all game threads spinning forever inside `HashMultimap.containsKey` (reproduced with 8 threads: unpatched it hung at 100% CPU; patched, 20,472 lookups in 28 s with no error besides Forge's own deterministic `wrong token name:w_3_3_angel_flying_vigilance`). Only `synchronized` keywords and one copy were added; no behaviour change. (Internal QA round 14, finding G-8.)

- `forge-game/.../ability/effects/SacrificeEffect.java` (copied here 2026-12-12, R22): our earlier local change to the
  sacrifice message, plus R22 artsweep's Android fix (no `Matcher.replaceAll(Function)`, which needs Android 14). It had
  only been made in the local engine/forge; the Android build patches it into forge-game's jar
  (`android/app/build.gradle.kts`: `compileForgePatches`, `forgeGamePatched`).

When `engine-refresh` moves `FORGE_COMMIT` to a newer Forge, check each file still applies cleanly. Forge may have changed the same class, or added the card itself.

- `forge-gui/res/formats/Casual/Commander.txt` (2026-12-16, Commander banned list of December 14 2026): Griselbrand and
  Sylvan Primordial removed from the `Banned:` line (Wizards unbanned them; no new bans). Everything else is Forge's line
  as it was (Iona, Shield of Emeria, Sundering Titan, Jeweled Lotus stay banned; Biorhythm was already legal). Setup copies
  it over `engine/forge/forge-gui/res`, deletes `forge-run/PACKED_FROM.txt` and packs again, which copies `res/formats`
  into `forge-run/res` (the folder the app and the Android build read). Oathbreaker, Brawl and PreDH keep their own ban
  lists (different rules committees / a frozen format), so they are unchanged. Original in
  `backups/2026-12-16_brackets/engine/forge/forge-gui/res/formats/Casual/Commander.txt`.

- `forge-game/.../player/Player.java` (2026-12-17): Lutri, the Spellchaser may not be a COMPANION in Commander
  (`Player.assignCompanion` skips it when the game has the Commander variant; new `Player.isBannedCompanion`). Wizards'
  Commander rules ban Lutri as a companion only (reaffirmed Feb 9 2026): it stays legal as a commander and in the 99,
  so it is NOT on the `Banned:` line of `formats/Casual/Commander.txt` (that would ban it everywhere). Forge offered it
  as a companion from the sideboard of any singleton deck. Other formats are unchanged (Brawl bans Lutri outright via its
  own list). Test: `LiveTests lutriNotCompanionInCommander` (bridge/test/mtgar/bridge/HouseRulesTests.java). The Android
  build gets it through forge-game's rebuilt jar (no Android-only API involved). Original in
  `backups/2026-12-17_houserules/engine/forge/forge-game/src/main/java/forge/game/player/Player.java`.

- `forge-ai/.../AiController.java`, `forge-ai/.../ability/PermanentAi.java`, `forge-ai/.../ComputerUtilAbility.java`
  (2026-12-18, QA 0.2.1): AI seats cast their commander. In 10 AI-vs-AI 4-player precon games (QaCmdTests qaCmdAiPods,
  seeds 5000-5009) 8-11 of 40 seats never cast it. Cause, traced per decision: `PermanentAi.checkPhaseRestrictions`
  holds every permanent for the second main phase, and there the hand's spells (sorted first) and mana spent in combat
  (e.g. Kessig Wolf Run) had used the mana, so the commander was `CantAfford` turn after turn; and a commander whose
  script says `AI:RemoveDeck:All` (Winter, Cynical Opportunist; Ghoulcaller Gisa) was dropped from the AI's list
  altogether. Now a spell that casts the commander from the command zone (new
  `ComputerUtilAbility.isCommanderCastFromCommandZone`) is not held for main 2, is tried first
  (`putCommanderCastsFirst` in `chooseSpellAbilitiesToPlayFromList`) and is kept despite `AI:RemoveDeck:All`; every
  other AI check (mana, tax, timing, bad ETB, curse effects) still applies. Same seeds afterwards: 2 of 40 (The
  Mimeoplasm, a 0/0 without creature cards in graveyards, and Derevi, which its own ability puts onto the battlefield).
  Also in `ComputerUtilAbility.paysOffFor`: a trigger's comma-separated `ValidCard` (Sevinne, the Chronoclasm) is split
  before `isValid`, which threw "No element named Graveyard,Sorcery.YouCtrl" and lost the AI that whole decision.
- `forge-gui/.../deck/io/CardThemedMatrixIO.java`, `CardThemedLDAIO.java` (2026-12-18): the deck-generation data read
  at every start goes through a 64 KB `BufferedInputStream` (it was read unbuffered: 7.4 s, now about 0.3 s). Same data.
  Originals of all five in `backups/2026-12-18_engine/engine/forge/`.

- `forge-ai/.../ComputerUtilMana.java` (2026-12-21, 0.2.4, player report: The Wise Mothman "1 short"): AI seats (and the
  human seat's Auto, which runs the same code) pay costs that need chained filters: Island pays Darkwater Catacombs' {1},
  its {U} pays Overflowing Basin's {1}; Island -> Izzet Signet -> Rakdos Signet. Forge's test payment refused a mana
  ability that costs mana right after another one ("chaining filters risks misplay"), so the AI never cast such spells
  (its commander included). Now, only when that usual test fails AND it refused a chained filter, the test runs again
  with chaining allowed (`ChainedFilters`); every other board is planned exactly as before. Such a plan is sound when
  carried out in reverse (each filter's cost was added after its mana was used, so sources chosen after it pay it), and
  the real payment does exactly that first (`activateChainedFilters`: activates the plan's sources last-to-first, a
  filter spending the floating mana the rest of the payment needs least, `CHAIN_SPEND`), then pays from the pool as
  usual. Forge's greedy real order had tapped the only Island for Rakdos Signet and left {1} unpaid ("Didn't find what
  to pay for {1}"). The same retry also covers PayAudit 0.2.4 buckets P2 (a card with a free {T}: Add {C} beside a
  costed multi-mana ability, Baxter Building / Crystal Quarry: the planner took the costed one and failed; the retry
  leaves such costed abilities out) and P5 (Phyrexian pips paid with coloured mana, then generic short; the retry pays
  them with 2 life each under Forge's own life rules); each retry change is used only when the usual plan failed and
  that thing happened in it. Tests: `LiveTests chainAiCasts chainAiNotPayable chainAuditBoards` (bridge/test/mtgar/bridge/ChainManaTests.java;
  scenarios `bridge/scenarios/castable-mothman-ai-*.state`, `castable-chain-*-ai.state`). Plain Java (no Android-only
  API); the Android build reads `forge-ai/target/forge-ai-<version>.jar`, so that jar must be rebuilt (or the two classes
  `ComputerUtilMana.class`, `ComputerUtilMana$ChainedFilters.class` swapped into it) as well as the desktop jar.
  Original in `backups/2026-12-21_chainpay-ai/engine/forge/forge-ai/src/main/java/forge/ai/ComputerUtilMana.java`.

- `forge-gui/src/main/java/forge/player/HumanCostDecision.java` (0.3.3, a player's report on Baron Helmut Zemo: "it counts
  cards and not pips"): an exile cost that counts mana symbols (`withTotalManaSymbols_Black_GE15`, Baron Helmut Zemo's
  Boast) asked "Select one or more to exile" with no symbol counts (Forge's tally used `totalM`, null on this path) and
  a choice with too few symbols failed without a word. Now the prompt names the goal and each card's symbols of that
  colour ("Choose cards with 15 or more black mana symbols ... Black symbols: Phyrexian Obliterator 4, Necropotence 3,
  ..."), and a short choice gets a message ("Those cards have 4 black mana symbols among their mana costs; this needs
  15."). Paying is unchanged (Forge's own check). Test: `LiveTests zemoBoastPips` (bridge/test/mtgar/bridge/ZemoPipsTests.java,
  scenario `bridge/scenarios/zemo-boast-pips.state`). The desktop jar needs the classes `forge/player/HumanCostDecision*.class`
  swapped in for a local Windows build (as for ComputerUtilMana); the Android build takes forge-gui from the same
  module.

- `forge-game/.../zone/MagicStack.java` (0.3.3, bug hunt: 56 Scute Swarms with Soul Warden ended as a silent draw): two of
  Forge's guards against endless loops also hit finite turns. (1) "The same mandatory trigger came back more than 50 times
  before the stack was empty" (`isRepeatingTrigger`): the count is now kept per stack size, and a trigger that comes back on
  a smaller stack forgets what was counted on a bigger one. A backlog that is being worked off never counts up; an endless
  loop has a lowest stack size it keeps returning to, so it is still a draw after at most 50 rounds (the limit is unchanged,
  and a loop that leaves the stack as big or bigger is stopped at exactly the same round as before). (2) "More than 999
  things on the stack": the biggest pile of triggers that were all waiting at once is allowed on top of the 999 (33 Zulaport
  Cutthroats dying together = 1,089), up to 4,000 of them (4,900 took 107 s and 227 MB on the test PC, 1,089 took 7 s). A
  stack that grows bit by bit still stops at 999. Tests: `LiveTests endgameScute endgameNested endgameBigPile endgameLoop
  endgameLoopGrows endgameLoopNobody` (bridge/test/mtgar/bridge/EndgameTests.java). Plain Java. The desktop jar needs the
  class `forge/game/zone/MagicStack.class` swapped in for a local build; the Android build takes it from forge-game's jar.
- `forge-ai/.../ComputerUtilMana.java` (0.3.3): AI seats add up the damage their own mana sources deal them (City of Brass,
  Ancient Tomb) over one payment at 10 life or less, and don't use the one that would kill them. Forge checked each source
  alone, so at 2 life the AI tapped two Cities of Brass and died. Only for AI players: a person's Auto is checked in the
  bridge. `forge-ai/.../ability/PermanentAi.java` (0.3.3): the check "don't cast a permanent whose upkeep life loss would
  kill you" now also sees a fixed loss that comes after something else (Phyrexian Arena: draw, then lose 1). Tests:
  `LiveTests endgameAiOwnLands endgameAiArena`.
- `forge-ai/.../ability/DestroyAllAi.java` (0.3.3, bug hunt batch 1 #13: a Team battle ally cast Wrath of God into its
  teammate's four Dreadmaws): `doMassRemovalLogic` (destroy-all and sacrifice-all effects) counts what the AI's whole team
  would lose (`ai.getYourTeam()`), not only its own permanents. Without teams that is the AI alone, the same cards in the
  same order. `ChangeZoneAllAi.java`: the same for mass bounce and exile, only for cards leaving the battlefield. Tests:
  `LiveTests huntAllyWrath huntWipeNoTeams huntAllyMassMove` (bridge/test/mtgar/bridge/HuntCardsTests.java). Plain Java; the
  desktop jar and the Android build need the classes `forge/ai/ability/DestroyAllAi.class` and `ChangeZoneAllAi.class`.
- `forge-game/.../ability/effects/DiscoverEffect.java` (0.3.3, bug hunt batch 2 #19): a discovered card you chose to cast
  but that can't be cast (Counterspell with an empty stack) goes to your hand instead of staying in exile (CR 701.57a).
  Test: `LiveTests huntDiscover` (HuntCardsTests.java). Plain Java; class `forge/game/ability/effects/DiscoverEffect.class`.

- `forge-game/.../Game.java`, `replacement/ReplacementEffect.java`, `spellability/SpellAbility.java`,
  `spellability/SpellAbilityStackInstance.java`, `staticability/StaticAbility.java`, `trigger/Trigger.java` (0.3.3, hunt: two
  games at once in one app silently lost triggered abilities): each class's id counter is one per app, and every game start
  set Trigger's back to 50000 (`Trigger.resetIDs`), so a running game was handed numbers it already used and
  `TriggerHandler` dropped those triggers. The six counters are `AtomicInteger`s now and `resetIDs` only ever moves
  Trigger's up. Only the counter lines differ from Forge's. Measured: 36 repeated ids in 8 test games run two at a time
  without it, none with it. Test: `LiveTests triggerIdsTwoGames`.
