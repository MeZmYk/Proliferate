// mtg-ar bridge tests. Copyright (C) 2026 Tyler Domingue. GPL-3.0-or-later (see bridge/LICENSE).
package mtgar.bridge;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Plays real Forge games through the bridge and checks what the client saw.
 * Usage: LiveTests <bridgeDir> [testName ...]      (run with cwd = engine/forge/forge-gui)
 * Prints PASS/FAIL per test; exit code 0 only if all pass.
 */
public class LiveTests {
    static Path bridge;
    static int failures = 0;
    /** The console as it was at the start: a deck test with "quiet" switches System.out off, and results must be seen all the same. */
    static final java.io.PrintStream OUT = System.out;
    static final List<String> failed = java.util.Collections.synchronizedList(new ArrayList<>());

    public static void main(String[] args) throws Exception {
        bridge = Path.of(args[0]);
        CompanionCheck.rethrow = true;
        List<String> only = E8Probe.more(List.of(args).subList(1, args.length));
        // 0.3.2: a run that ended without its summary line (some code called System.exit) says during which test, and
        // what every thread was doing, instead of ending silently with exit code 0
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            if (suiteDone) return;
            if (!failed.isEmpty()) OUT.println("FAILED TESTS: " + String.join(" ", failed));
            OUT.println("THE TEST PROCESS ENDED DURING " + currentTest + " (something called System.exit); threads:");
            Thread.getAllStackTraces().forEach((t, st) -> {
                OUT.println("  thread " + t.getName());
                for (int i = 0; i < Math.min(st.length, 30); i++) OUT.println("      at " + st[i]);
            });
            OUT.flush();
        }, "suite-exit-guard"));
        // 2026-12-17: the project's release.properties says online=off (the public build). The online / network tests run
        // with online play forced on (Release.onlineEnabled); HouseRulesTests.onlineOff sets "off" for its own duration.
        if (System.getProperty("proliferate.online") == null) System.setProperty("proliferate.online", "on");
        LiveGame.initForge();
        if (only.contains("e8Probe")) run("e8Probe", only, E8Probe::run);
        run("liveDemoVsAi", only, LiveTests::liveDemoVsAi);
        run("opponentRespondsToAttack", only, LiveTests::opponentRespondsToAttack);
        run("weRespondOnTheirTurn", only, LiveTests::weRespondOnTheirTurn);
        run("ordersModesSacrificeDiscard", only, LiveTests::ordersModesSacrificeDiscard);
        run("abilityAndFlashOnTheirTurn", only, LiveTests::abilityAndFlashOnTheirTurn);
        run("splitDamage", only, LiveTests::splitDamage);
        run("libraryChoices", only, LiveTests::libraryChoices);
        run("floatMana", only, LiveTests::floatMana);
        run("xKickerPlaneswalker", only, LiveTests::xKickerPlaneswalker);
        run("commanderDecksResolve", only, LiveTests::commanderDecksResolve);
        run("commanderMothman", only, LiveTests::commanderMothman);
        run("commanderRandomGames", only, LiveTests::commanderRandomGames);
        run("commanderPod", only, LiveTests::commanderPod);
        run("commanderPodRandom", only, LiveTests::commanderPodRandom);
        run("randomGames", only, LiveTests::randomGames);
        run("visualState", only, LiveTests::visualState);
        run("networkVsAi", only, LiveTests::networkVsAi);
        run("networkBothRemote", only, LiveTests::networkBothRemote);
        run("reconnectMidGame", only, LiveTests::reconnectMidGame);
        run("stdioSubprocess", only, LiveTests::stdioSubprocess);
        run("rematchSameServer", only, LiveTests::rematchSameServer);
        run("cardLookup", only, LiveTests::cardLookup);
        run("snapshotGame", only, LiveTests::snapshotGame);
        run("deckImport", only, LiveTests::deckImport);
        run("deckImportFormats", only, ShellQaTests::importFormats);   // R14 shell: export formats, odd text (docs/QA-R14/shell.md)
        run("deckFileRoutes", only, ShellQaTests::deckRoutes);         // R14 shell: deck routes stay inside the decks folder
        run("deckTesterBatch", only, LiveTests::deckTesterBatch);
        run("testerServer", only, LiveTests::testerServer);
        run("labTilesSumToGames", only, MirrorSeatTests::labTilesSumToGames);     // 2026-12-19: Won + Lost + Draw = games (MirrorSeatTests)
        run("randomSkipsYourDeck", only, MirrorSeatTests::randomSkipsYourDeck);   // 2026-12-19: a random opponent is never the deck under test
        run("aiVsAiSeatStandings", only, AiVsAiTests::aiVsAiSeatStandings);      // 0.3.2: one standings row per seat, mirrors included (AiVsAiTests)
        run("aiVsAiHistory", only, AiVsAiTests::aiVsAiHistory);                  // 0.3.2: Past runs lists Test vs AI's saved runs
        run("aiVsAiRefusesBadSeat", only, AiVsAiTests::aiVsAiRefusesBadSeat);    // 0.3.2: every seat's deck is checked up front
        run("reportCounting", only, MirrorSeatTests::reportCounting);            // 0.3.3: all lose at once = a draw, own turns, two opponents on one deck
        run("stolenCardsNotYours", only, MirrorSeatTests::stolenCardsNotYours);  // 0.3.3: "Your cards" lists only your own cards
        run("randomNamedDeck", only, AiVsAiTests::randomNamedDeck);              // 0.3.3: a deck called "Random ..." is that deck, not a random precon
        run("cancelledGamesStop", only, AiVsAiTests::cancelledGamesStop);        // 0.3.3: cancelled games end; another game goes on
        run("whatsNewNotes", only, AiVsAiTests::whatsNewNotes);                  // 0.3.2: the one-time What's new panel's notes
        run("aiVsAiLiveRun", only, AiVsAiTests::aiVsAiLiveRun);                  // 0.3.2: your deck in two opponent seats, a real run
        if (!only.isEmpty()) run("heroicProbe", only, Reliability033Tests::heroicProbe);   // debug probe, only when named
        if (!only.isEmpty()) run("stopCount", only, StopCount::stopCount);   // measurement, only when named
        run("payLeftovers", only, Reliability033Tests::payLeftovers);
        run("plainWords", only, Reliability033Tests::plainWords);
        run("otherFaceShown", only, Reliability033Tests::otherFaceShown);
        run("undoLeftovers", only, Reliability033Tests::undoLeftovers);
        run("teamCombat2", only, Reliability033Tests::teamCombat2);
        run("triggerIdsTwoGames", only, TriggerIdTests::twoGames);
        if (!only.isEmpty()) run("triggerIdsSeedProbe", only, TriggerIdTests::seedProbe);   // named only
        run("autoPaysLife", only, Reliability033Tests::autoPaysLife);
        run("sacrificeMakesMana", only, Reliability033Tests::sacrificeMakesMana);
        run("drannithHand", only, Reliability033Tests::drannithHand);
        run("kickerOnlyTargets", only, Reliability033Tests::kickerOnlyTargets);
        run("modalAnswers", only, Reliability033Tests::modalAnswers);
        run("journalsReleased", only, Reliability033Tests::journalsReleased);
        run("offeringAffordable", only, Reliability033Tests::offeringAffordable);
        run("undoLandColours", only, Reliability033Tests::undoLandColours);
        run("concedeEndsGame", only, Reliability033Tests::concedeEndsGame);
        run("joinSameKey", only, JoinKeyTests::sameKey);   // 0.3.3 (J-38)
        run("joinKeyOrder", only, JoinKeyTests::order);
        run("leaveOptional", only, LeaveTests::leaveOptional);
        run("leaveKinds", only, LeaveTests::leaveKinds);
        run("leaveDice", only, LeaveTests::leaveDice);
        run("diceDecline", only, LeaveTests::diceDecline);
        run("leaveMulligan", only, LeaveTests::leaveMulligan);
        run("leaveToss", only, LeaveTests::leaveToss);
        run("leavePlayOn", only, LeaveTests::leavePlayOn);
        run("leaveTurnOrder", only, LeaveTests::leaveTurnOrder);
        run("leaveUnknown", only, LeaveTests::leaveUnknown);
        run("leaveSecret", only, LeaveTests::leaveSecret);
        run("leaveBack", only, LeaveTests::leaveBack);
        run("leaveBackEdge", only, LeaveTests::leaveBackEdge);
        run("leaveRematch", only, LeaveTests::leaveRematch);
        run("leaveBusy", only, LeaveTests::leaveBusy);
        run("leaveStuck", only, LeaveTests::leaveStuck);
        run("leaveOther", only, LeaveTests::leaveOther);
        run("leaveCompanion", only, LeaveTests::leaveCompanion);
        run("leaveMeanwhile", only, LeaveTests::leaveMeanwhile);
        run("concedeOnAiTurn", only, LeaveTests::concedeOnAiTurn);
        run("concedeMidStackFour", only, LeaveTests::concedeMidStackFour);
        run("subgameBack", only, LeaveTests::subgameBack);   // 0.3.3 (SG-1)
        run("unfinishedDeck", only, Reliability033Tests::unfinishedDeck);
        run("altarOutlet", only, Reliability033Tests::altarOutlet);
        run("newCardCosts", only, Reliability033Tests::newCardCosts);
        run("unsureSources", only, Reliability033Tests::unsureSources);
        run("undoCancel", only, Reliability033Tests::undoCancel);
        run("sagaLastChance", only, Reliability033Tests::sagaLastChance);
        run("comboRepeat", only, Reliability033Tests::comboRepeat);
        run("comboOpponents", only, Reliability033Tests::comboOpponents);
        run("samePlaneswalker", only, Reliability033Tests::samePlaneswalker);
        run("attackLimitSaid", only, Reliability033Tests::attackLimitSaid);
        run("theirStepTicked", only, Reliability033Tests::theirStepTicked);
        run("titheNoMana", only, Reliability033Tests::titheNoMana);
        run("teamCombat", only, Reliability033Tests::teamCombat);
        if (!only.isEmpty()) run("phyrexianProbe", only, Reliability033Tests::phyrexianProbe);   // debug probe, only when named
        run("heroicVsWrath", only, Reliability033Tests::heroicVsWrath);         // 0.3.3: a board wipe always stops you (Reliability033Tests)
        run("wipeNoNag", only, Reliability033Tests::wipeNoNag);
        run("heroicEndTurn", only, Reliability033Tests::heroicEndTurn);
        run("thirstOneArtifact", only, Reliability033Tests::thirstOneArtifact);
        run("shortCostSays", only, Reliability033Tests::shortCostSays);
        run("deckImportFixes", only, Reliability033Tests::deckImportFixes);
        run("decksImportNotes", only, Decks033Tests::importNotes);
        run("decksImportLines", only, Decks033Tests::importLines);
        run("decksPrintings", only, Decks033Tests::printings);
        run("decksDrawMoment", only, Decks033Tests::drawMoment);
        run("decksReplay", only, Decks033Tests::replay);
        run("decksSaveSoFar", only, Decks033Tests::saveSoFar);
        run("decksSaveLive", only, Decks033Tests::saveLive);
        run("decksOldGames", only, Decks033Tests::oldGames);
        run("missingSetFile", only, PlayerReportTests::missingSetFile);   // reports after 0.3.3 (PlayerReportTests)
        run("sacOutletOffered", only, PlayerReportTests::sacOutletOffered);
        run("discardBelowZero", only, PlayerReportTests::discardBelowZero);
        run("sameTriggers", only, PlayerReportTests::sameTriggers);
        if (!only.isEmpty()) run("sameTriggersBig", only, PlayerReportTests::sameTriggersBig);   // the player's 390, a measurement: only when named
        run("holdFloatsMana", only, PlayerReportTests::holdFloatsMana);
        run("holdWhileCasting", only, PlayerReportTests::holdWhileCasting);
        run("sproutSwarm", only, RepeatsTests::sproutSwarm);   // fb-0131, fb-0138
        run("statueRepeat", only, RepeatsTests::statueRepeat);   // fb-0196
        run("drakeRepeat", only, RepeatsTests::drakeRepeat);   // fb-0196
        run("repeatReminder", only, RepeatsTests::repeatReminder);   // fb-0197
        run("squirrelTriggers", only, RepeatsTests::squirrelTriggers);   // fb-0183
        run("swarmTriggers", only, RepeatsTests::swarmTriggers);   // fb-0203, fb-0206
        run("swarmAnswer", only, RepeatsTests::swarmAnswer);
        if (!only.isEmpty()) run("squirrelMeasure", only, RepeatsTests::squirrelMeasure);   // fb-0183, measurements: only when named
        if (!only.isEmpty()) run("squirrelMeasureAi", only, RepeatsTests::squirrelMeasureAi);
        if (!only.isEmpty()) run("swarmMeasure", only, RepeatsTests::swarmMeasure);   // fb-0162, fb-0203, fb-0206
        run("goblinWelder", only, CardReportTests::goblinWelder);   // fb-0195, fb-0205
        run("laterTarget", only, CardReportTests::laterTarget);
        run("scuteSwarm", only, CardReportTests::scuteSwarm);   // fb-0207
        run("scuteSwarmMany", only, CardReportTests::scuteSwarmMany);   // fb-0207, hundreds of them
        run("villainousLog", only, CardReportTests::villainousLog);   // fb-0200
        run("villainousWords", only, CardReportTests::villainousWords);
        run("arcaneDenial", only, CardReportTests::arcaneDenial);   // fb-0169
        run("sameNoToAll", only, SameAnswerTests::sameNoToAll);
        run("sameYesToAll", only, SameAnswerTests::sameYesToAll);
        run("sameStop", only, SameAnswerTests::sameStop);
        run("sameFewCards", only, SameAnswerTests::sameFewCards);
        run("sameOwnTax", only, SameAnswerTests::sameOwnTax);
        run("formatCheckCards", only, FormatCheckTests::cards);           // fb-0024: Standard, Pioneer, Modern, Pauper, Legacy (FormatCheckTests)
        run("formatCheckCounts", only, FormatCheckTests::counts);
        run("formatCheckAnyCards", only, FormatCheckTests::anyCards);
        run("pasteListCompare", only, PasteListTests::compare);   // fb-0045, fb-0150 (PasteListTests)
        run("pasteListUpdate", only, PasteListTests::update);
        run("pasteListRefused", only, PasteListTests::refused);
        run("pasteListLink", only, PasteListTests::link);
        run("importLeftOut", only, PasteListTests::leftOut);
        run("importSideboardBlock", only, PasteListTests::sideboardBlock);
        run("sameOwnTaxBelow", only, SameAnswerTests::sameOwnTaxBelow);
        run("firebendNotice", only, PlayerReportTests::firebendNotice);
        run("stackKeywords", only, PlayerReportTests::stackKeywords);
        run("legendWhichToken", only, TableWishesTests::legendWhichToken);   // clarity on the table (TableWishesTests)
        run("clansAllThree", only, TableWishesTests::clansAllThree);
        run("ygraPileFields", only, TableWishesTests::ygraPileFields);
        run("nestTokenPrinting", only, CardPictureTests::nestTokenPrinting);   // pictures and plain words (CardPictureTests)
        run("orderSaysTargets", only, CardPictureTests::orderSaysTargets);
        run("lastAsksFirst", only, CardPictureTests::lastAsksFirst);
        run("duplicateQuestion", only, CardPictureTests::duplicateQuestion);
        run("randomDecksPaper", only, CardPictureTests::randomDecksPaper);
        run("oracleAnswer", only, ThassasOracleTests::oracleAnswer);
        run("oracleOrders", only, ThassasOracleTests::oracleOrders);
        run("targetPriceStops", only, TargetPriceTests::targetPriceStops);   // fb-0101
        run("targetPricePaid", only, TargetPriceTests::targetPricePaid);
        run("returnLoopStop", only, ReturnLoopTests::returnLoopStop);   // fb-0100
        run("returnLoopRepeat", only, ReturnLoopTests::returnLoopRepeat);
        run("returnLoopPass", only, ReturnLoopTests::returnLoopPass);
        if (!only.isEmpty()) run("returnLoopHold", only, ReturnLoopTests::returnLoopHold);   // a measurement: only when named
        run("kiloTakenBack", only, CommanderHomeTests::kiloTakenBack);
        run("kiloWhy", only, CommanderHomeTests::kiloWhy);
        if (!only.isEmpty()) run("aiSlowProbe", only, PlayerReportTests::aiSlowProbe);   // fb-0170, a measurement: only when named
        run("decksOathbreaker", only, Decks033Tests::oathbreaker);
        run("decksUnusedSections", only, Decks033Tests::unusedSections);
        run("decksUnusedSaved", only, Decks033Tests::unusedSaved);
        run("decksUnusedOptimized", only, Decks033Tests::unusedOptimized);
        run("decksCompanion", only, Decks033Tests::companion);
        run("decksDckForms", only, Decks033Tests::dckForms);
        run("decksDckSame", only, Decks033Tests::dckSame);
        run("decksNotText", only, Decks033Tests::notText);
        run("decksReportLink", only, Decks033Tests::reportLink);
        if (!only.isEmpty()) run("decksImportDump", only, Decks033Tests::importDump);   // compare two importers, only when named
        run("xTargetSpells", only, Reliability033Tests::xTargetSpells);
        run("manaDoubler", only, Reliability033Tests::manaDoubler);
        run("blocksWindow", only, Reliability033Tests::blocksWindow);
        run("counterHeld", only, Reliability033Tests::counterHeld);
        run("autoNotLethal", only, Reliability033Tests::autoNotLethal);
        run("ninjutsuWindow", only, Reliability033Tests::ninjutsuWindow);
        run("miracleCost", only, Reliability033Tests::miracleCost);
        run("zonesCommander", only, Reliability033Tests::zonesCommander);
        run("zonesOffers", only, Reliability033Tests::zonesOffers);
        run("replacementCounters", only, Reliability033Tests::replacementCounters);
        run("strionicOwnTrigger", only, Reliability033Tests::strionicOwnTrigger);
        run("spreeModeCost", only, Reliability033Tests::spreeModeCost);
        run("multiBlock", only, Reliability033Tests::multiBlock);
        run("moreThreats", only, Reliability033Tests::moreThreats);
        run("massByType", only, Reliability033Tests::massByType);
        run("phyrexianLife", only, Reliability033Tests::phyrexianLife);   // 0.3.3: GitHub issue #3
        run("portAfterGame", only, Reliability033Tests::portAfterGame);   // 0.3.3: GitHub issue #1
        run("stopPassingNow", only, Reliability033Tests::stopPassingNow);   // 0.3.3: a way out of End turn
        run("endTurnEndsAtYourTurn", only, StopPassingTests::endTurnEndsAtYourTurn);   // 0.3.3: the same in real games, also on 0.3.2
        run("endTurnOffByHand", only, StopPassingTests::endTurnOffByHand);
        run("resolveAllOffByHand", only, StopPassingTests::resolveAllOffByHand);
        run("endTurnMustAttack", only, MustAttackTests::endTurnMustAttack);
        run("concedeMustAttack", only, MustAttackTests::concedeMustAttack);
        run("dummyMustAttack", only, MustAttackTests::dummyMustAttack);
        run("mustBeBlockedFrees", only, MustAttackTests::mustBeBlockedFrees);
        run("zemoBoastPips", only, ZemoPipsTests::zemoBoastPips);                // 0.3.3: Baron Helmut Zemo's Boast counts mana symbols (ZemoPipsTests)
        run("deckLimitsImport", only, DeckLimitTests::deckLimitsImport);          // 0.3.2: Nazgûl / Relentless Rats / Seven Dwarves (DeckLimitTests)
        run("deckLimitsSeats", only, DeckLimitTests::deckLimitsSeats);
        if (!only.isEmpty()) run("deckLimitsProbe", only, DeckLimitTests::deckLimitsProbe);   // debug probe, only when named
        if (!only.isEmpty()) run("bannedPreconsProbe", only, DeckLimitTests::bannedPreconsProbe);   // debug probe, only when named
        run("quietRunsSideBySide", only, TournamentTests::quietRunsSideBySide);  // 0.3.2: the console comes back after pods side by side
        run("tournamentSchedule", only, TournamentTests::tournamentSchedule);    // 0.3.2 tournaments (TournamentTests)
        run("tournamentRanking", only, TournamentTests::tournamentRanking);
        run("tournamentEstimate", only, TournamentTests::tournamentEstimate);
        run("tournamentRefusals", only, TournamentTests::tournamentRefusals);
        run("tournamentLiveSmall", only, TournamentTests::tournamentLiveSmall);
        run("tournamentCancel", only, TournamentTests::tournamentCancel);
        run("tournamentCancelKeepsGames", only, TournamentTests::tournamentCancelKeepsGames);   // 0.3.3: 3 games per pod, cancelled part-way
        run("tournamentWindowClosed", only, TournamentTests::tournamentWindowClosed);           // 0.3.3: closing the app keeps the finished games
        run("tournamentCrashKeepsPods", only, TournamentTests::tournamentCrashKeepsPods);       // 0.3.3: saved after every pod, "unfinished" in Past runs
        run("tournamentDeckRenamed", only, TournamentTests::tournamentDeckRenamed);             // 0.3.3: decks are read once, at the start
        run("tournamentFailedGame", only, TournamentTests::tournamentFailedGame);               // 0.3.3: a failed game is said, not hidden
        run("restartSavesTests", only, TournamentTests::restartSavesTests);                     // 0.3.3: Quit / Restart now stop and save first
        run("youtubeLinksOpen", only, YouTubeLinkTests::youtubeLinksOpen);        // 2026-12-20: links to the YouTube channel open (YouTubeLinkTests)
        run("youtubeNoTracking", only, YouTubeLinkTests::youtubeNoTracking);      // 2026-12-20: plain links, no embeds, one prompt per launch
        run("speedShortcuts", only, LiveTests::speedShortcuts);
        run("valuePackBrackets", only, ValuePackTests::brackets);   // R10 value pack: ValuePackTests
        run("bracketsDec2026", only, ValuePackTests::bracketsDec2026);   // Brackets Beta update of Dec 14 2026: new limits, checklist, step down, caches
        run("bracketsPlanDec2026", only, LabAdviceTests::bracketsPlanDec2026);   // the optimizer's bracket goals under the Dec 2026 rules
        run("valuePackRecords", only, ValuePackTests::records);
        run("valuePackAiSetup", only, ValuePackTests::aiSetup);
        // Round 10 table pack (TablePackTests.java): status markers, undo, auto-pay preview, choose a pile
        run("statusMarkers", only, TablePackTests::statusMarkers);
        run("undoAndAutoPayPreview", only, TablePackTests::undoAndAutoPayPreview);
        run("undoBarrier", only, TablePackTests::undoBarrier);
        run("choosePile", only, TablePackTests::choosePile);
        run("autoPaySmart", only, TablePackTests::autoPaySmart);
        // R26 mana (HoldUpTests.java): auto-pay keeps instant-speed cards / pinned cards castable, and says when it can't
        run("holdUpCounterspell", only, HoldUpTests::counterspell);
        run("holdUpSwords", only, HoldUpTests::swords);
        run("holdUpWarning", only, HoldUpTests::warning);
        // R11 play from other zones (PlayZoneTests.java): exile (Jeska's Will, Gonti), graveyard (flashback), library top
        run("playJeskasWill", only, PlayZoneTests::jeskasWill);
        run("playFlashback", only, PlayZoneTests::flashback);
        run("playLibraryTopLand", only, PlayZoneTests::libraryTopLand);
        run("playLibraryTopSpell", only, PlayZoneTests::libraryTopSpell);
        run("playOpponentsExile", only, PlayZoneTests::opponentsExile);
        run("finalTableLightUpTheStage", only, FinalTableTests::lightUpTheStage);   // R15 final-table: exiled cards shown once, listed, logged
        run("finalTableJeskaNoMana", only, FinalTableTests::jeskaNoMana);           // R15 final-table: Jeska's Will with the last mana
        run("finalTableExpressiveIteration", only, FinalTableTests::expressiveIteration);   // R15 final-table: "until end of turn" = this turn
        // R10 goldfish (SandboxTests.java): the Practice dummy, damage counts, every sandbox tool, never in normal games
        run("practiceDummy", only, SandboxTests::practiceDummy);
        run("practiceCommander", only, SandboxTests::practiceCommander);
        run("sandboxTools", only, SandboxTests::sandboxTools);
        run("sandboxPermanents", only, SandboxTests::sandboxPermanents);   // R15 live-practice
        run("optionalDiscardTwo", only, LiveModesTests::optionalDiscardTwo);   // R15 live-modes
        run("cantBeCastNotOffered", only, LiveModesTests::cantBeCastNotOffered);   // R15 live-modes
        run("sandboxNotInNormalGames", only, SandboxTests::sandboxNotInNormalGames);
        run("onlineHiddenInfo", only, OnlineTests::hiddenInfo);   // play with friends: see OnlineTests, docs/MULTIPLAYER.md
        run("onlineRelay", only, OnlineTests::relay);
        run("onlineHostAndGuests", only, OnlineTests::hostAndGuests);
        run("onlineRelayLimits", only, OnlineTests::relayLimits);   // R15 live-friends: relay traffic budget, addresses
        run("lanDiscovery", only, DiscoveryTests::lanDiscovery);    // R22 p2p: "Games on your Wi-Fi" answers only while hosting (DiscoveryTests.java)
        run("upnpRouter", only, UpnpTests::router);                   // R16 upnp: router client against a mock router (UpnpTests.java)
        run("upnpListenerLimits", only, UpnpTests::listenerLimits);   // R16 upnp: the friends' port exposed to the internet
        run("upnpEndToEnd", only, UpnpTests::endToEnd);               // R16 upnp: 3-seat game joined by the internet invite
        // 2026-12-17 (HouseRulesTests.java): "Allow banned cards" house rule, the public build (online off), the updater
        // keeping the build flavour, Lutri not a companion in Commander (engine/patches)
        run("houseRulesChecks", only, HouseRulesTests::checks);
        run("houseRulesRivalPrecons", only, HouseRulesTests::rivalPrecons);
        run("houseRulesRecords", only, HouseRulesTests::records);
        run("houseRulesGame", only, HouseRulesTests::game);
        run("openingHands", only, RematchDeckTests::openingHands);   // PP, Discord Dec 23
        run("rematchRivalFile", only, RematchDeckTests::rivalFile);   // 0.3.3: Rematch reads a rival's saved deck again
        run("rivalCopyOfPrecon", only, RematchDeckTests::copyOfPrecon);
        run("onlineOffPublicBuild", only, HouseRulesTests::onlineOff);
        run("updaterKeepsFlavour", only, HouseRulesTests::updaterFlavour);
        run("lutriNotCompanionInCommander", only, HouseRulesTests::lutriNotCompanion);
        // R10 formats (FormatTests.java): Brawl, Oathbreaker, Planechase, Archenemy, Team battle
        run("formatDecks", only, FormatTests::decks);
        run("formatBrawl", only, FormatTests::brawl);
        run("formatOathbreaker", only, FormatTests::oathbreaker);
        run("formatPlanechase", only, FormatTests::planechase);
        run("formatArchenemy", only, FormatTests::archenemy);
        run("formatTeam", only, FormatTests::team);
        // R10 real curve (RealCurveTests.java): effective cost and roles of known cards, a deck's curves, measured counters
        run("realCurveCards", only, RealCurveTests::cards);
        run("realCurveDeck", only, RealCurveTests::deck);
        run("realCurveMeasured", only, RealCurveTests::measured);   // R10 real curve (re-enabled R11: turn-1 mana now counted correctly)
        // R11 optimizer (OptimizerTests.java): Deck Lab "Optimize" rings and insights on firesong-v6b
        run("optimizerScores", only, OptimizerTests::scores);
        run("optimizerInsights", only, OptimizerTests::insights);
        run("optimizerStyles", only, OptimizerTests::styles);   // R12 optimizer: scores relative to a play style, no bias
        run("optimizerCommanderStyles", only, OptimizerTests::commanderStyles);   // R12 optimizer: styles that suit the commander
        run("optimizerPlan", only, OptimizerTests::plan);   // R12 optimizer: plan, bracket ladder, prices (network stubbed)
        run("paperPrices", only, OptimizerTests::paperPrices);   // 2026-12-18: an MTGO-only printing falls back to the cheapest paper one
        // R13 online deck insights (OptimizerTests.java, network stubbed): switch off = no requests, caching, combos, synergy v2
        run("insightsConsent", only, OptimizerTests::insightsConsent);
        run("insightsCache", only, OptimizerTests::insightsCache);
        run("insightsCombos", only, OptimizerTests::insightsCombos);
        run("optimizerSynergy", only, OptimizerTests::synergyBaseline);
        // R14 lab (LabQaTests.java): Deck Lab pre-release audit regressions (docs/QA-R14/lab.md)
        run("labLadderSwaps", only, LabQaTests::ladderSwaps);
        run("labNoCommander", only, LabQaTests::noCommander);
        run("labDownNote", only, LabQaTests::downNote);
        run("labDamagedCaches", only, LabQaTests::damagedCaches);
        run("labRecords20k", only, LabQaTests::records20k);
        run("labAudit033Plan", only, LabQaTests::audit033Plan);     // 0.3.3: the optimize audit (budget, combos, blended style, notes)
        run("labAudit033Curve", only, LabQaTests::audit033Curve);   // 0.3.3: the lab audit (games of another deck, comparisons, combos, roles)
        run("labResultsPrune", only, LabVerifyTests::resultsPrune);   // R15 lab-verify: results folder cap
        run("labAdviceStaples", only, LabAdviceTests::staples);   // R15 lab-advice: role classifier vs ~200 staples
        run("labAdviceStyles", only, LabAdviceTests::styles);     // R15 lab-advice: inferred style follows the commander
        run("labAdviceLadder", only, LabAdviceTests::ladder);     // R15 lab-advice: ladder cuts, tutor targets, wording
        run("labPolishPlans", only, LabAdviceTests::polish);      // R15 lab-polish: wording scan, legal saves, "you choose the cut" (30 decks)
        run("labPolishUnits", only, LabAdviceTests::polishUnits); // R15 lab-polish: a / an, alternative costs, tutors, defence, cost caps
        run("labPolishStyles", only, LabAdviceTests::polishStyles); // R15 lab-polish: 25 commanders get a sensible primary style (Derevi: Tempo)
        // R14 engine (EngineQaTests.java): "End my turn automatically when I have nothing to play", engine audit regressions
        run("autoAdvanceLandOnly", only, EngineQaTests::landOnly);
        run("autoAdvanceUnaffordable", only, EngineQaTests::unaffordable);
        run("autoAdvanceKeepsInstant", only, EngineQaTests::affordableInstant);
        run("autoAdvanceAttacker", only, EngineQaTests::attacker);
        run("autoAdvanceSettingOff", only, EngineQaTests::settingOff);
        run("mayCastChandra", only, EngineQaTests::chandraCast);       // R14: "you may cast that card" shows the card
        run("mayCastChandraDecline", only, EngineQaTests::chandraDecline);
        run("mayCastCascade", only, EngineQaTests::cascadeCast);
        run("mayCastCascadeDecline", only, EngineQaTests::cascadeDecline);
        run("liveOwnerCastFromLibrary", only, LiveOwnerTests::castFromLibraryShowsCard);   // R15 live-owner
        run("promptAbilityText", only, PromptTests::abilityText);   // R16 prompt: target questions say what the ability does
        run("promptAbilityTextMore", only, PromptTests::abilityTextMore);   // R16 prompt: copies, divided damage, graveyard, sacrifice
        run("choicesPalm", only, ChoicesTests::palmAlone);   // R17 choices: Deflecting Palm source on the board, 3 prevented and dealt back
        run("choicesPalmDuoPreventFirst", only, ChoicesTests::palmDuoPreventFirst);   // R17 choices: 616.1 order with Fiendish Duo
        run("choicesPalmDuoDoubleFirst", only, ChoicesTests::palmDuoDoubleFirst);
        run("choicesPalmDuoAuto", only, ChoicesTests::palmDuoAuto);   // R17 choices: Auto is stable and favours You
        // R14 release (ReleaseTests.java): launcher helpers, the game WebSocket's origin guard, update unpack clean-up
        run("releaseLauncherHeap", only, ReleaseTests::launcherHeap);
        run("releaseLauncherFiles", only, ReleaseTests::launcherFiles);
        run("storeSocketFallback", only, ReleaseTests::storeSocketFallback);
        run("argsEnvUnicode", only, ReleaseTests::argsEnvUnicode);   // 0.3.3: non-ASCII user names (ReleaseTests)
        run("forgePrefsPinned", only, ReleaseTests::forgePrefsPinned);   // 0.3.3: a player's own Forge settings don't leak in   // 0.3.3: Store install "java loop" error (ReleaseTests)
        run("starterDecksOnce", only, ReleaseTests::starterDecksOnce);   // 0.3.3
        run("oneStartAtATime", only, ReleaseTests::oneStartAtATime);   // 0.3.3
        run("secondClickLeaves", only, ReleaseTests::secondClickLeaves);   // 0.3.3
        run("busyAppIsWaitedFor", only, ReleaseTests::busyAppIsWaitedFor);   // 0.3.3
        run("logOfRunningCopyStays", only, ReleaseTests::logOfRunningCopyStays);   // 0.3.3
        run("otherInstallBusy", only, ReleaseTests::otherInstallBusy);   // 0.3.3
        run("userFolderMessages", only, ReleaseTests::userFolderMessages);   // 0.3.3
        run("deckSaveKeepsOldOnFailure", only, ReleaseTests::deckSaveKeepsOldOnFailure);   // 0.3.3
        for (var t : InstallTests.all().entrySet()) run(t.getKey(), only, () -> t.getValue().run());   // 0.3.3: starting, updating, saving (InstallTests)
        for (var t : CardSyncTests.all().entrySet()) run(t.getKey(), only, () -> t.getValue().run());   // 0.3.3: card updates leave Proliferate's own repaired cards alone
        run("releaseWsOriginGuard", only, ReleaseTests::wsOriginGuard);
        run("releaseExtractCleansUp", only, ReleaseTests::extractCleansUp);
        run("releaseBodyCap", only, ReleaseTests::bodyCap);   // R15 release (D20)
        run("platformSeams", only, PlatformTests::seams);     // R21 arch: Platform + ForgeHeadlessGui (docs/ANDROID-PLAN.md)
        run("platformGuiDefaults", only, PlatformTests::guiDefaults);   // R22 artsweep: IGuiGame defaults without invokeDefault (Android)
        run("netFacade", only, NetTests::facade);             // R21 android: Net (JdkNet / PortableNet), IoCompat, stackHas
        run("reconstructHistoryThree", only, EngineQaTests::reconstructThree);   // R14: owner report, multi-group "up to one" targets
        run("reconstructHistoryAll", only, EngineQaTests::reconstructAll);
        run("reconstructHistoryNone", only, EngineQaTests::reconstructNone);
        run("multiTargetSpells", only, EngineQaTests::multiTarget);
        run("findFinalityTwo", only, EngineQaTests::findTwo);   // R14: owner report, "up to two target creature cards"
        run("findFinalityOne", only, EngineQaTests::findOne);
        run("mandatoryLoopDraw", only, EngineQaTests::mandatoryLoopDraw);   // R14: GameWatchdog
        run("gontiFaceDownLabel", only, EngineQaTests::gontiLabel);
        run("hostileProtocolFuzz", only, EngineQaTests::hostileFuzz);
        run("concedeMidInput", only, EngineQaTests::concedeMidInput);
        run("finishedGamesAreFreed", only, EngineQaTests::finishedGamesAreFreed);   // R14: Decider.BY_CHANNEL leak
        if (!only.isEmpty()) run("probeChandra", only, EngineQaTests::probeChandra);   // debug probes: only when named
        if (!only.isEmpty()) run("probeCascade", only, EngineQaTests::probeCascade);
        if (!only.isEmpty()) run("probeGreedyLoop", only, EngineQaTests::probeGreedyLoop);
        if (!only.isEmpty()) run("probeFind", only, EngineQaTests::probeFind);
        if (!only.isEmpty()) run("probeMulti", only, EngineQaTests::probeMulti);
        if (!only.isEmpty()) run("probeReconstruct", only, EngineQaTests::probeReconstruct);
        run("mechOpponentAsksYou", only, MechanicsQaTests::opponentAsksYou);   // R15 boards-c: questions an opponent's cards ask you
        run("mechTriggersAskYou", only, MechanicsQaTests::triggersAskYou);     // R15 boards-c: death / upkeep / end-step triggers
        run("mechNameACard", only, MechanicsQaTests::nameACard);               // R15 boards-c: G-5 name a card, chosen type/colour
        run("mechCommanderPartners", only, MechanicsQaTests::commanderPartners);
        run("mechCommanderAdventureMdfc", only, MechanicsQaTests::commanderAdventureMdfc);
        run("mechCommanderNorinReturns", only, MechanicsQaTests::commanderNorinReturns);
        run("mechCommanderNorinOpponentSpell", only, MechanicsQaTests::commanderNorinOpponentSpell);
        run("rulesFlicker", only, MechanicsQaTests::rulesFlicker);
        run("rulesOblivionRing", only, MechanicsQaTests::rulesOblivionRing);
        run("rulesTuck", only, MechanicsQaTests::rulesTuck);
        run("rulesBounce", only, MechanicsQaTests::rulesBounce);
        run("rulesRestInPeace", only, MechanicsQaTests::rulesRestInPeace);
        run("rulesCloneLegend", only, MechanicsQaTests::rulesCloneLegend);
        run("rulesDereviFromCommand", only, MechanicsQaTests::rulesDereviFromCommand);
        run("rulesEdgarEminence", only, MechanicsQaTests::rulesEdgarEminence);
        run("mechCopiesAndRetargets", only, MechanicsQaTests::copiesAndRetargets);   // R15 boards-c
        run("mechMindslaverControl", only, MechanicsQaTests::mindslaverControl);   // R15 boards-c
        run("mechFaceDownAndMutate", only, MechanicsQaTests::faceDownAndMutate);   // R15 boards-c
        run("mechVentureAndRing", only, MechanicsQaTests::ventureAndRing);         // R15 boards-c
        run("mechBoardMechanics", only, MechanicsQaTests::boardMechanics);         // R15 boards-c
        run("tablePolishMindslaverHand", only, TablePolishTests::mindslaverHand);   // R15 table-polish: C-8 controlled hand
        run("tablePolishXReducer", only, TablePolishTests::xEstimateWithReducer);   // R15 table-polish: LO-16
        run("tablePolishUndoReasons", only, TablePolishTests::undoReasons);         // R15 table-polish: LO-13
        run("tablePolishDelve", only, TablePolishTests::delveOneQuestion);          // R15 table-polish: delve in one question
        run("tablePolishAftermath", only, TablePolishTests::aftermathLabel);        // R15 table-polish: "Cast Dawn ... from your graveyard"
        if (!only.isEmpty()) run("mechProbe", only, MechanicsQaTests::probeFile);   // R15 boards-c: probe (env MECH_PROBE), only when named
        if (!only.isEmpty()) run("cardSweep", only, CardSweep::smoke);   // R14 sweep: card-interaction sweep (CardSweep.java), only when named
        // R15 boards-b (BoardsQaTests.java): combo / extreme-board scenarios, only when named (long runs)
        if (!only.isEmpty()) for (String[] t : BoardsQaTests.TESTS) run(t[0], only, () -> BoardsQaTests.run(t[0]));
        // 0.2.1 QA (QaCmdTests / QaRulesTests / QaCardsTests, each also has its own main): only when named
        if (!only.isEmpty()) for (String t : QaCmdTests.TESTS) run(t, only, () -> QaCmdTests.run(t));
        if (!only.isEmpty()) run("qaCmdAiPods", only, QaCmdTests::aiPods);   // slow: 4-player AI pods
        if (!only.isEmpty()) for (String t : QaRulesTests.TESTS) run(t, only, () -> QaRulesTests.run(t));
        if (!only.isEmpty()) for (String t : QaCardsTests.TESTS) if (!t.equals("qaCardsProbe")) run(t, only, () -> QaCardsTests.run(t));
        // R26 loops (LoopTests.java): "This looks like a loop. Keep repeating?" (Vito + Exquisite Blood vs three opponents)
        for (String[] t : LoopTests.TESTS) if (!"named".equals(t[1]) || !only.isEmpty()) run(t[0], only, () -> LoopTests.run(t[0]));
        // 0.3.3 (EndgameTests.java): finite trigger piles finish, endless loops are draws, records and end screen say how it ended
        for (String[] t : EndgameTests.TESTS) if (!"named".equals(t[1]) || !only.isEmpty()) run(t[0], only, () -> EndgameTests.run(t[0]));
        for (String[] t : Reports3Tests.TESTS) if (!"named".equals(t[1]) || !only.isEmpty()) run(t[0], only, () -> Reports3Tests.run(t[0]));   // 0.3.3: player reports fb-0066 to fb-0068
        for (String[] t : ManaReportsTests.TESTS) if (!"named".equals(t[1]) || !only.isEmpty()) run(t[0], only, () -> ManaReportsTests.run(t[0]));   // 0.3.4: player reports fb-0176, fb-0178
        for (String[] t : TokenBatchTests.TESTS) if (!"named".equals(t[1]) || !only.isEmpty()) run(t[0], only, () -> TokenBatchTests.run(t[0]));   // 0.3.3: many tokens at once (GitHub issue 6)
        for (String[] t : Reports4Tests.TESTS) if (!"named".equals(t[1]) || !only.isEmpty()) run(t[0], only, () -> Reports4Tests.run(t[0]));   // 0.3.3: player reports fb-0078, fb-0079
        for (String[] t : LabPicksTests.TESTS) if (!"named".equals(t[1]) || !only.isEmpty()) run(t[0], only, () -> LabPicksTests.run(t[0]));   // 0.3.4: player reports fb-0182, fb-0124, fb-0106
        for (String[] t : OwnStealTests.TESTS) if (!"named".equals(t[1]) || !only.isEmpty()) run(t[0], only, () -> OwnStealTests.run(t[0]));   // 0.3.3: Simic Manipulator with only your own creatures
        for (String[] t : StopsSacrificeTests.TESTS) if (!"named".equals(t[1]) || !only.isEmpty()) run(t[0], only, () -> StopsSacrificeTests.run(t[0]));
        for (String[] t : StopsSelfCountTests.TESTS) if (!"named".equals(t[1]) || !only.isEmpty()) run(t[0], only, () -> StopsSelfCountTests.run(t[0]));
        for (String[] t : StopsSpreeTests.TESTS) if (!"named".equals(t[1]) || !only.isEmpty()) run(t[0], only, () -> StopsSpreeTests.run(t[0]));
        for (String[] t : StopsUntargetedTests.TESTS) if (!"named".equals(t[1]) || !only.isEmpty()) run(t[0], only, () -> StopsUntargetedTests.run(t[0]));
        for (String[] t : HuntStopsTests.TESTS) if (!"named".equals(t[1]) || !only.isEmpty()) run(t[0], only, () -> HuntStopsTests.run(t[0]));
        for (String[] t : LethalDoubtTests.TESTS) if (!"named".equals(t[1]) || !only.isEmpty()) run(t[0], only, () -> LethalDoubtTests.run(t[0]));
        for (String[] t : HuntCombatTests.TESTS) if (!"named".equals(t[1]) || !only.isEmpty()) run(t[0], only, () -> HuntCombatTests.run(t[0]));
        for (String[] t : AiStyleTests.TESTS) if (!"named".equals(t[1]) || !only.isEmpty()) run(t[0], only, () -> AiStyleTests.run(t[0]));
        for (String[] t : AiChoiceTests.TESTS) if (!"named".equals(t[1]) || !only.isEmpty()) run(t[0], only, () -> AiChoiceTests.run(t[0]));
        for (String[] t : AiPlanTests.TESTS) if (!"named".equals(t[1]) || !only.isEmpty()) run(t[0], only, () -> AiPlanTests.run(t[0]));
        for (String[] t : AiTimingTests.TESTS) if (!"named".equals(t[1]) || !only.isEmpty()) run(t[0], only, () -> AiTimingTests.run(t[0]));
        for (String[] t : AiTargetTests.TESTS) if (!"named".equals(t[1]) || !only.isEmpty()) run(t[0], only, () -> AiTargetTests.run(t[0]));
        for (String[] t : HuntCardsTests.TESTS) if (!"named".equals(t[1]) || !only.isEmpty()) run(t[0], only, () -> HuntCardsTests.run(t[0]));
        for (String[] t : HuntPromptTests.TESTS) if (!"named".equals(t[1]) || !only.isEmpty()) run(t[0], only, () -> HuntPromptTests.run(t[0]));
        for (String[] t : RowsStopsTests.TESTS) if (!"named".equals(t[1]) || !only.isEmpty()) run(t[0], only, () -> RowsStopsTests.run(t[0]));
        for (String[] t : RowsStopsFreshTests.TESTS) if (!"named".equals(t[1]) || !only.isEmpty()) run(t[0], only, () -> RowsStopsFreshTests.run(t[0]));
        for (String[] t : RowsAffordTests.TESTS) if (!"named".equals(t[1]) || !only.isEmpty()) run(t[0], only, () -> RowsAffordTests.run(t[0]));
        for (String[] t : RowsPayTests.TESTS) if (!"named".equals(t[1]) || !only.isEmpty()) run(t[0], only, () -> RowsPayTests.run(t[0]));
        for (String[] t : RowsCastTests.TESTS) if (!"named".equals(t[1]) || !only.isEmpty()) run(t[0], only, () -> RowsCastTests.run(t[0]));
        for (String[] t : RowsChoiceTests.TESTS) if (!"named".equals(t[1]) || !only.isEmpty()) run(t[0], only, () -> RowsChoiceTests.run(t[0]));
        for (String[] t : RowsLogTests.TESTS) if (!"named".equals(t[1]) || !only.isEmpty()) run(t[0], only, () -> RowsLogTests.run(t[0]));
        for (String[] t : HiddenInfoTests.TESTS) if (!"named".equals(t[1]) || !only.isEmpty()) run(t[0], only, () -> HiddenInfoTests.run(t[0]));   // 0.3.3: what only one seat knows (needs Node)
        for (String[] t : RowsViewTests.TESTS) if (!"named".equals(t[1]) || !only.isEmpty()) run(t[0], only, () -> RowsViewTests.run(t[0]));
        for (String[] t : RowsCancelLeakTests.TESTS) if (!"named".equals(t[1]) || !only.isEmpty()) run(t[0], only, () -> RowsCancelLeakTests.run(t[0]));
        for (String[] t : RowsEngineTests.TESTS) if (!"named".equals(t[1]) || !only.isEmpty()) run(t[0], only, () -> RowsEngineTests.run(t[0]));
        // 0.3.3 (BigNumberTests.java): numbers in huge combo turns stop at a limit instead of wrapping
        for (String[] t : BigNumberTests.TESTS) if (!"named".equals(t[1]) || !only.isEmpty()) run(t[0], only, () -> BigNumberTests.run(t[0]));
        run("wireDeflateSocket", only, WireTests::deflateSocket);   // R15 wire: permessage-deflate on the game WebSocket (WireTests.java)
        run("wireLanFriends", only, WireTests::lanFriends);         // R15 wire: and on the friends' home-network listener
        run("wireRelayFit", only, WireTests::relayFit);             // R15 wire: nothing over the relay's 2 MB frame limit
        if (!only.isEmpty()) run("wireGame4p", only, WireTests::game4p);       // R15 wire: bytes per 4-player game (only when named)
        if (!only.isEmpty()) run("wireBigBoard", only, WireTests::bigBoard);   // R15 wire: bytes on boards-b's big board
        if (!only.isEmpty()) run("wireKiki", only, WireTests::kikiDeflate);    // R15 wire: boardsKiki + deflated size of its biggest state
        if (!only.isEmpty()) run("wireKikiMeter", only, WireTests::kikiMeter);   // R15 wire: the Kiki loop, every message metered
        if (!only.isEmpty()) run("wireBrowserServe", only, WireTests::browserServe);   // R15 wire: a game socket for a headless browser check
        if (!only.isEmpty()) run("probePlanechaseAi", only, BoardsAQaTests::probePlanechaseAi);   // R15 boards-a: debug probe, only when named
        if (!only.isEmpty()) run("planechaseRepeat", only, BoardsAQaTests::planechaseRepeat);   // R15 boards-a: formatPlanechase x15
        run("autoAdvanceNeverSkips", only, BoardsAQaTests::autoAdvanceNeverSkips);   // R15 boards-a: auto-advance never skips a real play
        run("watchdogFiniteChain", only, BoardsAQaTests::watchdogFiniteChain);   // R15 boards-a: no endless-loop draw for a finite chain
        run("confirmDefaultNo", only, BoardsAQaTests::confirmDefaultNo);   // R15 boards-a: "defaultNo" only where Forge defaults to No
        run("watchdogSlowHuman", only, BoardsAQaTests::watchdogSlowHuman);   // R15 boards-a: a slow person never trips the stall timer
        run("planarDieListedOnce", only, BoardsAQaTests::planarDieListedOnce);   // R15 boards-a: one Planar Dice option, not one per player
        run("manaUntapMidPayment", only, ManaUntapTests::untapMidPayment);   // R17 mana: click a tapped source again to untap it
        run("watchGameVsTwo", only, WatchTests::watchGameVsTwo);     // R18 watch: watch the AI play seat 1 vs 2 AIs (WatchTests.java)
        run("watchPauseLeave", only, WatchTests::watchPauseLeave);   // R18 watch: Pause holds the game, Leave ends it cleanly
        run("watchStrongAiRealGame", only, WatchTests::watchStrongAiRealGame);   // 0.3.3: Strong AI's simulated copies never take over the watched view (Discord, MythNight)
        run("strongAiNormalGame", only, WatchTests::strongAiNormalGame);   // 0.3.3: a person's game vs Strong AIs still plays normally
        if (!only.isEmpty()) run("memoryPod4", only, MemoryTests::memoryPod4);   // R21 memory: 4-player pod + Watch the AI fit a phone heap (run with -Xmx448m), only when named
        if (!only.isEmpty()) run("memoryBatch", only, MemoryTests::memoryBatch);   // R21 memory: Test vs AI batch on a small heap: 1 thread, games freed (run with -Xmx448m), only when named
        run("memoryUndoCap", only, MemoryTests::memoryUndoCap);   // R21 memory: phone rules keep undo + cast Back working; over the undo memory cap undo pauses with a reason
        run("pauseVsAi", only, PauseTests::pauseVsAi);   // R19 pause: fix #3, Pause / Play in a normal game vs the AI
        run("pauseHostOnly", only, PauseTests::pauseHostOnly);   // R19 pause: fix #3, only the host pauses a game with friends
        run("pauseOwnSpellNoWait", only, PauseTests::ownSpellNoWait);   // R19 pause: fix #13, no wait after your own spell resolves
        if (!only.isEmpty()) run("pauseProbePod", only, PauseTests::probePod);   // R19 pause: timing probe, only when named
        run("offeringAutoPay", only, EngineLeftoversTests::offeringAutoPay);   // R15 engine-leftovers: G-13 Offering / Emerge with Auto
        run("concedeAtTargetPod", only, EngineLeftoversTests::concedeAtTargetPod);   // R15 engine-leftovers: concede at a target prompt, 3 players
        run("loopNoticeChain", only, EngineLeftoversTests::loopNoticeChain);   // R15 engine-leftovers: "this looks like a loop" notice
        run("sweepCardsWork", only, EngineLeftoversTests::sweepCardsWork);   // R15 engine-leftovers: 8 sweep hard-fail cards by hand
        run("boardLeftovers", only, EngineLeftoversTests::boardLeftovers);   // R15 engine-leftovers: decking in a pod, 24 triggers, memory notice
        if (!only.isEmpty()) run("probeChain3", only, EngineLeftoversTests::probeChain3);   // R15 engine-leftovers: debug probe, only when named
        if (!only.isEmpty()) run("probeSweepCards", only, EngineLeftoversTests::probeSweepCards);   // R15 engine-leftovers: debug probe, only when named
        if (!only.isEmpty()) run("castableProbe", only, CastableTests::probe);   // R16 castable: debug probe, only when named
        run("castableJayaLegend", only, CastableTests::jayaWithLegend);       // R16 castable: owner report, X max, lands before Treasures
        run("castableJayaNoLegend", only, CastableTests::jayaWithoutLegend);  // R16 castable: legendary sorcery reason
        run("castableJayaOppTurn", only, CastableTests::jayaOpponentsTurn);   // R16 castable: sorcery-speed reason on their turn
        run("castableTreasures", only, CastableTests::treasureAffordable);    // R16 castable: Treasures / Birds / Gold count, "needs 1 more"
        run("castableCommander", only, CastableTests::commanderAffordable);   // R16 castable: command zone, Signet, Powerstone limits
        run("castableReasons", only, CastableTests::reasons);                 // R16 castable: no targets, card condition, land drop, Gaddock Teeg
        if (!only.isEmpty()) run("castBackProbe", only, CastBackTests::probe);   // R18 undo: debug probe, only when named
        run("castBackEverywhere", only, CastBackTests::backOutEverywhere);   // R18 undo: a way back from every casting question
        run("castBackChalice", only, CastBackTests::chaliceMaxAndBack);   // R18 undo: owner report: multikicker max + back-outs
        run("castBackCommander", only, CastBackTests::commanderBack);   // R18 undo: a commander backs out to the command zone
        run("goadAllToGoader", only, AttackStackTests::goadAllToGoader);   // R18 attack: "All -> Corvina" sends Corvina's goaded creatures elsewhere
        run("goadAllToOther", only, AttackStackTests::goadAllToOther);     // R18 attack: "All -> Brannoc" with a creature Brannoc goaded
        run("goadRefusedThenPreassigned", only, AttackStackTests::goadRefusedThenPreassigned);   // R18 attack: refusal names them; pre-assignment accepted
        run("goadOnlyOpponent", only, AttackStackTests::goadOnlyOpponent); // R18 attack: goaded by the only opponent: attacks them
        run("stackAttackThreeOfFive", only, AttackStackTests::stackAttackThreeOfFive);   // R18 attack: N of M stacked tokens attack
        run("stackBlockThreeOfFive", only, AttackStackTests::stackBlockThreeOfFive);     // R18 attack: N of M stacked tokens block
        run("r19AutoAdvanceOwnerHand", only, R19RulesTests::autoAdvanceOwnerHand);   // R19 rules (#9): owner's hand, nothing castable: moves on
        run("r19AutoAdvanceKeepsXSpell", only, R19RulesTests::autoAdvanceKeepsXSpell);   // R19 rules (#9): Banefire for X = 1 still stops
        run("r19AutoAdvanceKeepsAbility", only, R19RulesTests::autoAdvanceKeepsAbility);   // R19 rules (#9): an affordable ability still stops
        run("r19AutoAdvanceXZero", only, R19RulesTests::autoAdvanceXZero);   // R19 rules (#9): Banefire only for X = 0 is not a play
        run("r19AutoAdvanceRespectsHold", only, R19RulesTests::autoAdvanceRespectsHold);   // R19 rules (#9): Hold still stops
        run("r19TutorEnlightened", only, R19RulesTests::tutorEnlightened);   // R19 rules (#11): tutors put the card where the card says
        run("r19TutorMystical", only, R19RulesTests::tutorMystical);   // R19 rules (#11): tutors put the card where the card says
        run("r19TutorWorldly", only, R19RulesTests::tutorWorldly);   // R19 rules (#11): tutors put the card where the card says
        run("r19TutorVampiric", only, R19RulesTests::tutorVampiric);   // R19 rules (#11): tutors put the card where the card says
        run("r19TutorDemonic", only, R19RulesTests::tutorDemonic);   // R19 rules (#11): tutors put the card where the card says
        run("r19TutorDiabolic", only, R19RulesTests::tutorDiabolic);   // R19 rules (#11): tutors put the card where the card says
        run("r19TutorIdyllic", only, R19RulesTests::tutorIdyllic);   // R19 rules (#11): tutors put the card where the card says
        run("r19TutorFabricate", only, R19RulesTests::tutorFabricate);   // R19 rules (#11): tutors put the card where the card says
        run("r19TutorGamble", only, R19RulesTests::tutorGamble);   // R19 rules (#11): tutors put the card where the card says
        run("r19TutorTrinketMage", only, R19RulesTests::tutorTrinketMage);   // R19 rules (#11): tutors put the card where the card says
        run("r19TutorThenShuffle", only, R19RulesTests::tutorThenShuffle);   // R19 rules (#11): a shuffle hides the next-draw hint again
        run("subgameWords", only, R19RulesTests::subgameWords);   // 0.3.3 (SG-1): "Subgame ended. Rival wins. You lose."
        run("r19LogWords", only, R19RulesTests::logWords);   // R19 rules (#11/#14): plain log / reveal wording from the generator
        if (!only.isEmpty()) run("r19ProbeWords", only, R19RulesTests::probeWords);   // R19 rules: debug probe, only when named
        if (!only.isEmpty()) run("r19ProbeOwner", only, R19RulesTests::probeOwner);   // R19 rules: debug probe, only when named
        if (!only.isEmpty()) run("chainManaProbe", only, ChainManaTests::probe);   // player report (Mothman): debug probe, only when named
        run("chainMothmanReport", only, ChainManaTests::mothmanReport);   // player report (0.2.3): chained filter lands pay The Wise Mothman
        run("chainMothmanVariants", only, ChainManaTests::mothmanVariants);   // Mothman report: Command Tower / Orchard / Path / Swamp / Forest
        run("chainMothmanByHand", only, ChainManaTests::mothmanByHand);   // Mothman report: the chain paid by hand still works
        run("chainMothmanAutoEndTurn", only, ChainManaTests::mothmanAutoEndTurn);   // Mothman report: "End my turn automatically" stops
        run("chainSignets", only, ChainManaTests::signets);   // Mothman report: two Signets chained
        run("chainAbility", only, ChainManaTests::ability);   // Mothman report: an activated ability paid by the chain
        run("chainXSpell", only, ChainManaTests::xSpell);   // Mothman report: X up to what the chain makes
        run("chainNotPayable", only, ChainManaTests::notPayable);   // Mothman report: real shortfalls still said plainly, no "?"
        run("chainHybridFilter", only, ChainManaTests::hybridFilter);   // Mothman report: one hybrid filter land (regression)
        run("chainUnsureWording", only, ChainManaTests::unsureWording);   // Mothman report: "Might not be enough mana (looks 1 short)"
        run("chainUndo", only, ChainManaTests::undoChain);   // Mothman report: "Untap" on a chained filter gives the whole chain back
        run("chainAiCasts", only, ChainManaTests::aiCasts);   // 0.2.4: AI seats pay with chained filter lands / Signets (Forge patch)
        run("chainAiNotPayable", only, ChainManaTests::aiNotPayable);   // 0.2.4: ... and start no payment they can't finish
        run("chainAuditBoards", only, ChainManaTests::auditBoards);   // 0.2.4: PayAudit P2 / P5 boards, human Auto
        run("chainTax", only, ChainManaTests::tax);   // 0.2.4: {3}{B}{G}{U} (Mothman with {2} tax) through the chain
        run("chainMultikicker", only, ChainManaTests::multikicker);   // 0.2.4: multikicker count through the chain
        run("chainNoColourPrompt", only, ChainManaTests::noColourPrompt);   // 0.2.4: Auto doesn't ask "Select Mana to Produce"
        run("chainHoldUp", only, ChainManaTests::holdUp);   // 0.2.4: keep-open warning counts filter lands
        if (!only.isEmpty()) run("chainAiMenacePods", only, ChainManaTests::aiMutantMenacePods);   // 0.2.4: slow: AI-only Mutant Menace pods
        run("payFixNeedsColours", only, PayFixTests::needsColours);   // payability audit 0.2.4 N1: "needs 3 more" counts the right colours
        run("payFixNeedsRestricted", only, PayFixTests::needsRestricted);   // N1: Plaza of Heroes' mana can't pay Rip Apart
        run("payFixNeedsChainStart", only, PayFixTests::needsChainStart);   // "needs N" too high: one more mana starts a filter chain
        run("payFixXMaxSignets", only, PayFixTests::xMaxSignets);   // X1: X maximum through two chained Signets
        run("payFixXMaxJegantha", only, PayFixTests::xMaxJegantha);   // X2: Jegantha's mana can't pay X
        run("payFixXSpellNoGlow", only, PayFixTests::xSpellNoGlow);   // F: an X spell unpayable at X = 1 doesn't glow
        run("payFixRealPlayWaits", only, PayFixTests::realPlayWaits);   // R3: auto end turn doesn't stop for one Island of two
        run("payFixRealPlaySphere", only, PayFixTests::realPlaySphere);   // R1: ... nor for a spell Sphere makes too dear
        run("payFixRealPlayReducer", only, PayFixTests::realPlayReducer);   // R4: a reducer makes it a real play
        run("payFixJeganthaGeneric", only, PayFixTests::jeganthaGeneric);   // X2/F9: Jegantha's mana can't pay generic (CastBack.forgeYesButNot)
        run("payFixJeganthaNoGlow", only, PayFixTests::jeganthaNoGlow);   // Forge's "yes" with Jegantha's mana: no glow (BridgeController)
        run("payFixSelfSourceClock", only, PayFixTests::selfSourceClock);   // P11: Midnight Clock's ability paid with its own mana
        run("payFixChainPaySelfTap", only, PayFixTests::chainPaySelfTap);   // resweep: a {T} ability can't use its own source's mana (ChainPay)
        run("soakFixB1Boards", only, SoakFixTests::b1Boards);   // soak 0.2.4 B1/B2/B11: the soak's fixed boards are payable and Auto pays them
        run("soakFixB11NotPayable", only, SoakFixTests::b11NotPayable);   // soak B11: Mountain + Sol Ring for {2}{W/U}: not affordable, no Auto
        run("soakFixB4NoAutoAfterHandTap", only, SoakFixTests::b4NoAutoAfterHandTap);   // soak B4: no Auto that does nothing after taps by hand
        if (!only.isEmpty()) run("soakFixB4FailedAutoRepair", only, SoakFixTests::b4FailedAutoRepair);   // soak B4: only when named, with -Dmtgar.chainPay=false
        run("soakFixB4AutoStillAfterHandTap", only, SoakFixTests::b4AutoStillAfterHandTap);   // soak B4: a working Auto stays after taps by hand
        run("soakFixB5CancelGivesBack", only, SoakFixTests::b5CancelGivesBack);   // soak B5: Cancel untaps what it can; warns about a Treasure
        run("soakFixB6Useless", only, SoakFixTests::b6Useless);   // soak B6: pool mana / sources that pay nothing owed are "useless"
        run("soakFixB7TableSource", only, SoakFixTests::b7TableSource);   // soak B7/B6/B5: the table handles "message", "useless", "warning"
        run("soakFixB8Markup", only, SoakFixTests::b8Markup);   // soak B8: no CARDNAME in costs, no "[Discarded: ..., Cause: null]"
        run("soakFixB12NoLegalMode", only, SoakFixTests::b12NoLegalMode);   // soak B12: a modal spell with no legal mode is not offered
        run("soakFixOneColourMana", only, SoakFixTests::oneColourMana);   // 0.3.1 soak: "three mana of any one color" is one colour (ChainPay)
        run("boardNames", only, BoardNames::boardNames);   // 0.3.3: a misspelt card in a test board fails the test
        run("soakFixPreviewRefresh", only, SoakFixTests::previewRefresh);   // 0.3.1: "Auto-pay will tap" re-planned after a free hand tap
        if (!failed.isEmpty()) OUT.println("FAILED TESTS: " + String.join(" ", failed));   // read by .github/workflows/mac.yml
        OUT.println(System.getenv("LIVETESTS_LIST") != null ? "LIST ONLY, NOTHING WAS TESTED" : failures == 0 ? "ALL LIVE TESTS PASSED" : failures + " LIVE TEST(S) FAILED");
        suiteDone = true;
        System.exit(failures == 0 ? 0 : 1);
    }

    interface Test { void run() throws Exception; }

    /** Another program a test waits for: stopped after this time, so that a stuck one fails its test and not the whole run. */
    static Process atMost(int seconds, Process p) {
        Thread t = new Thread(() -> {
            try {
                if (p.waitFor(seconds, java.util.concurrent.TimeUnit.SECONDS)) return;
                System.out.println("  a program the test started was still running after " + seconds + " s: stopped");
                p.descendants().forEach(ProcessHandle::destroyForcibly);
                p.destroyForcibly();
            } catch (InterruptedException e) { }
        }, "at-most");
        t.setDaemon(true);
        t.start();
        return p;
    }

    /** Waits for the players of a test to join, a minute at most: rowsTargetMarks once waited for ever (its player's connection was lost while joining), and the whole run with it. */
    static void seatsIn(WebSocketServer server) throws InterruptedException {
        Thread wait = new Thread(() -> { try { server.awaitAllSeats(); } catch (InterruptedException e) { } }, "seats-in");
        wait.setDaemon(true);
        wait.start();
        wait.join(60_000);
        if (!wait.isAlive()) return;
        wait.interrupt();
        throw new AssertionError("a player of the test never got in within a minute: the connection was lost while joining");
    }

    static void run(String name, List<String> only, Test t) {
        if (!only.isEmpty() && !only.contains(name)) return;
        if (System.getenv("LIVETESTS_LIST") != null) { System.out.println("TEST " + name); return; }   // only the names a full run would do (to split one over two places)
        long start = System.currentTimeMillis();
        currentTest = name;
        BoardNames.watch();   // 0.3.3: a board with a card Forge doesn't know fails its test (BoardNames)
        try {
            Throwable error = null;
            OrderLife.failed = null;
            try { t.run(); } catch (Throwable e) { error = e; }
            if (error == null && OrderLife.failed != null) error = new AssertionError("the check for a deadly order broke (the player only sees a question more)", OrderLife.failed);
            AssertionError board = BoardNames.wrong();
            if (board != null && error != null) board = new AssertionError(board.getMessage() + "; the test itself: " + error, error);
            if (board != null) throw board;
            if (error != null) throw error;
            OUT.println("PASS " + name + " (" + (System.currentTimeMillis() - start) / 1000.0 + " s)");
        } catch (Throwable e) {
            failures++;
            failed.add(name);
            OUT.println("FAIL " + name + ": " + e);
            e.printStackTrace(OUT);
        }
        try {
            for (int i = 0; i < 20 && System.out != OUT; i++) Thread.sleep(50);   // a run that has just ended
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (System.out != OUT) OUT.println("  NOTE: the console is still off after " + name + ": a deck test goes on, and what the next tests print is lost (not PASS and FAIL)");
    }

    // ------------------------------------------------------------------ tests

    /**
     * Visual data for the Quest client (visuals.state): Bonesplitter on Grizzly Bears (4/2, base 2/2), our
     * Weakness on their Hill Giant (1/2, base 3/3), lands per color (Breeding Pool counts for G and U),
     * Sol Ring = mana artifact, first land per color. Then: play Forest (LandPlayed), Sprout (SpellAbilityCast,
     * TokenCreated), Prey Upon: Bears fight the Giant (DamageDealt, CreatureDied), attack (AttackersDeclared,
     * combat DamageDealt 4 to Opponent).
     */
    static void visualState() throws Exception {
        ScriptPolicy you = policy(
                "{'kind':'priority','pick':'Play Forest'}",
                "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Sprout'}",
                "{'kind':'payMana','pick':'Auto'}",
                "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Prey Upon'}",
                "{'kind':'target','pick':'Grizzly Bears'}",
                "{'kind':'target','pick':'Hill Giant'}",
                "{'kind':'payMana','pick':'Auto'}",
                "{'kind':'priority','if':{'stack':'empty','phase':'MAIN1'},'pick':'Pass'}",
                "{'kind':'attack','pick':['Grizzly Bears']}",
                "{'concede':true,'if':{'phase':'MAIN2'}}");
        game("visuals.state", you, null);

        // --- the first decision's state: attachments, P/T, lands, mana artifact, first lands
        JsonObject first = null;
        synchronized (you.received()) {
            for (JsonObject m : you.received()) if (isDecision(m, "priority")) { first = m; break; }
        }
        check(first != null, "got a priority decision");
        JsonObject bears = cardIn(first, "You", "Grizzly Bears"), giant = cardIn(first, "Opponent", "Hill Giant");
        JsonObject bone = cardIn(first, "You", "Bonesplitter"), weak = cardIn(first, "You", "Weakness");
        check(bears.get("power").getAsInt() == 4 && bears.get("basePower").getAsInt() == 2
                && bears.get("toughness").getAsInt() == 2 && bears.get("baseToughness").getAsInt() == 2, "Bears 4/2 over base 2/2: " + bears);
        check(giant.get("power").getAsInt() == 1 && giant.get("basePower").getAsInt() == 3
                && giant.get("toughness").getAsInt() == 2 && giant.get("baseToughness").getAsInt() == 3, "Giant 1/2 under base 3/3: " + giant);
        check(bone.get("attachedTo").getAsInt() == bears.get("id").getAsInt(), "Bonesplitter attachedTo the Bears");
        check(weak.get("attachedTo").getAsInt() == giant.get("id").getAsInt(), "Weakness attachedTo the Giant");
        check(bears.getAsJsonArray("attachments").toString().contains("\"name\":\"Bonesplitter\",\"kind\":\"Equipment\""), "Bears list Bonesplitter: " + bears);
        check(giant.getAsJsonArray("attachments").toString().contains("\"kind\":\"Aura\""), "Giant lists Weakness as Aura: " + giant);
        check(bears.getAsJsonArray("types").toString().equals("[\"Creature\"]") && bears.getAsJsonArray("subtypes").toString().contains("Bear")
                && bears.getAsJsonArray("colors").toString().equals("[\"G\"]") && !bears.has("token") && bears.has("set"), "Bears types/colors/set: " + bears);
        JsonObject sol = cardIn(first, "You", "Sol Ring");
        check(sol.has("manaArtifact") && sol.getAsJsonArray("produces").toString().equals("[\"C\"]"), "Sol Ring = mana artifact making C: " + sol);
        check(!bone.has("manaArtifact"), "Bonesplitter is not a mana artifact");
        JsonObject pool = cardIn(first, "You", "Breeding Pool");
        check(pool.getAsJsonArray("produces").toString().equals("[\"U\",\"G\"]"), "Breeding Pool makes U and G: " + pool);
        JsonObject lands = playerIn(first, "You").getAsJsonObject("lands");
        check(lands.toString().equals("{\"G\":{\"count\":3,\"tapped\":1},\"U\":{\"count\":2,\"tapped\":0}}"), "lands per color: " + lands);
        JsonObject firstLands = playerIn(first, "You").getAsJsonObject("firstLands");
        int firstForest = cardIdIn(first, "You", "Forest");
        check(firstLands.getAsJsonObject("G").get("id").getAsInt() == firstForest && firstLands.getAsJsonObject("G").has("set")
                && firstLands.getAsJsonObject("U").get("name").getAsString().equals("Island"), "first lands: G = first Forest, U = Island: " + firstLands);

        // --- events
        JsonObject landPlayed = update(you, "LandPlayed");
        check(landPlayed != null && "Forest".equals(ScriptPolicy.str(landPlayed, "name")) && "You".equals(ScriptPolicy.str(landPlayed, "player")), "LandPlayed event: " + landPlayed);
        JsonObject cast = update(you, "SpellAbilityCast");
        check(cast != null && "Sprout".equals(ScriptPolicy.str(cast, "name")) && cast.get("spell").getAsBoolean(), "SpellAbilityCast Sprout: " + cast);
        JsonObject token = update(you, "TokenCreated");
        check(token != null && ScriptPolicy.str(token, "name").contains("Saproling") && "You".equals(ScriptPolicy.str(token, "controller")), "TokenCreated: " + token);
        JsonObject tokenCard = null;
        synchronized (you.received()) {
            for (JsonObject m : you.received()) if (m.has("state") && cardIn(m, "You", "Saproling Token") != null) tokenCard = cardIn(m, "You", "Saproling Token");
        }
        check(tokenCard != null && tokenCard.has("token") && tokenCard.getAsJsonArray("subtypes").toString().contains("Saproling"), "token card flagged: " + tokenCard);
        JsonObject fightDamage = update(you, m -> "DamageDealt".equals(ScriptPolicy.str(m, "event")) && m.has("targetId")
                && m.get("targetId").getAsInt() == giant.get("id").getAsInt());
        check(fightDamage != null && fightDamage.get("amount").getAsInt() == 4 && fightDamage.get("source").getAsInt() == bears.get("id").getAsInt()
                && !fightDamage.get("combat").getAsBoolean(), "fight: Bears dealt 4 non-combat damage to the Giant: " + fightDamage);
        JsonObject died = update(you, "CreatureDied");
        check(died != null && "Hill Giant".equals(ScriptPolicy.str(died, "name")) && "Opponent".equals(ScriptPolicy.str(died, "owner")), "CreatureDied Hill Giant: " + died);
        JsonObject attack = update(you, "AttackersDeclared");
        check(attack != null && attack.toString().contains("\"attacker\":" + bears.get("id") + ",\"name\":\"Grizzly Bears\",\"defender\":\"Opponent\""), "AttackersDeclared: " + attack);
        JsonObject hit = update(you, m -> "DamageDealt".equals(ScriptPolicy.str(m, "event")) && "Opponent".equals(ScriptPolicy.str(m, "target")));
        check(hit != null && hit.get("amount").getAsInt() == 4 && hit.get("combat").getAsBoolean(), "combat damage 4 to Opponent: " + hit);
        // the land we played later doesn't change the G look
        JsonObject last = null;
        synchronized (you.received()) {
            for (JsonObject m : you.received()) if (m.has("state")) last = m;
        }
        check(playerIn(last, "You").getAsJsonObject("firstLands").getAsJsonObject("G").get("id").getAsInt() == firstForest, "G look stays the first Forest");
        check(playerIn(last, "You").getAsJsonObject("lands").getAsJsonObject("G").get("count").getAsInt() == 4, "4 G lands after playing a Forest");
        checkClean(you, "Opponent");
    }

    static JsonObject cardIn(JsonObject msg, String player, String name) {
        JsonObject p = playerIn(msg, player);
        if (p == null) return null;
        for (JsonElement e : p.getAsJsonArray("battlefield")) {
            if (name.equals(ScriptPolicy.str(e.getAsJsonObject(), "name"))) return e.getAsJsonObject();
        }
        return null;
    }

    static int cardIdIn(JsonObject msg, String player, String name) {
        return cardIn(msg, player, name).get("id").getAsInt();
    }

    static JsonObject update(ScriptPolicy p, String event) {
        return update(p, m -> event.equals(ScriptPolicy.str(m, "event")));
    }

    static JsonObject update(ScriptPolicy p, Predicate<JsonObject> test) {
        synchronized (p.received()) {
            for (JsonObject m : p.received()) if ("update".equals(ScriptPolicy.str(m, "type")) && test.test(m)) return m;
        }
        return null;
    }

    /** Seat 1 plays land + creature (paying mana by clicking the Forest), then attacks next turn, vs Forge AI. */
    static void liveDemoVsAi() throws Exception {
        ScriptPolicy you = demoPolicy();
        JsonObject result = game("demo.state", you, null);
        checkDemo(you, ScriptPolicy.str(result, "winner"));
    }

    static ScriptPolicy demoPolicy() {
        return policy(
                "{'kind':'priority','pick':'Play Forest'}",
                "{'kind':'priority','pick':'Cast Llanowar Elves'}",
                "{'kind':'payMana','pick':'Forest'}",
                "{'kind':'priority','pick':'Pass until end of turn'}",
                "{'kind':'attack','pick':['Llanowar Elves']}",
                "{'kind':'priority','if':{'phase':'MAIN2'},'pick':'Pass'}",
                "{'concede':true}");
    }

    static void checkDemo(ScriptPolicy you, String winner) {
        check(has(you, m -> isDecision(m, "mulligan")), "was asked to keep or mulligan");
        check(has(you, m -> isDecision(m, "priority") && optionLabel(m, "Cast Llanowar Elves")), "was offered to cast Llanowar Elves");
        check(has(you, m -> isDecision(m, "payMana")), "was asked to pay mana");
        check(!has(you, m -> isDecision(m, "chooseAbility")), "no needless 'which ability?' question");
        check(has(you, m -> creatures(m, "You").contains("Llanowar Elves")), "Elves reached the battlefield");
        check(has(you, m -> isDecision(m, "attack") && optionLabel(m, "Llanowar Elves")), "was asked to attack");
        check(has(you, m -> life(m, "Opponent") == 19), "the attack hit: Opponent at 19 life");
        check(you.intentsLeft() == 0, "all intents used, left: " + you.intentsLeft());
        check("Opponent".equals(winner), "conceding made Opponent the winner: " + winner);
        checkClean(you, "Opponent");
    }

    /** The same demo, but over a real WebSocket on localhost (one remote player vs Forge AI). */
    static void networkVsAi() throws Exception {
        transport = "ws";
        try {
            liveDemoVsAi();
            check(has(lastPolicy, m -> "welcome".equals(ScriptPolicy.str(m, "type"))), "server sent welcome");
        } finally {
            transport = "memory";
        }
    }

    /** The Shock / Giant Growth fight with BOTH players connected over WebSocket. */
    static void networkBothRemote() throws Exception {
        transport = "ws";
        try {
            opponentRespondsToAttack();
        } finally {
            transport = "memory";
        }
    }

    /**
     * Reconnect: our WebSocket client is killed (no goodbye) in the middle of a decision. The game must
     * NOT concede; it waits. We rejoin with the token from "welcome", get the current state and the same
     * open decision again, and play the game to the end. Then a second game: the client never comes back,
     * so after the (short) grace time the seat concedes.
     */
    static void reconnectMidGame() throws Exception {
        int port;
        try (java.net.ServerSocket free = new java.net.ServerSocket(0)) { port = free.getLocalPort(); }
        String url = "ws://127.0.0.1:" + port + "/";
        WebSocketServer server = new WebSocketServer("127.0.0.1", port);
        server.setGraceSeconds(60);
        Channel seat = server.seat(1, "You");
        server.start();

        RandomPolicy you = new RandomPolicy(5);
        JsonObject[] pendingAtKill = new JsonObject[1];
        JsonObject[] firstAfterRejoin = new JsonObject[2];   // [welcome, the re-sent decision]
        Thread client = new Thread(() -> {
            WebSocketClientChannel ch = new WebSocketClientChannel(url, 1);
            String token = null;
            int decisions = 0;
            JsonObject msg;
            while ((msg = ch.receive()) != null) {
                String type = ScriptPolicy.str(msg, "type");
                if ("welcome".equals(type)) token = ScriptPolicy.str(msg, "token");
                if ("decision".equals(type) && ++decisions == 15 && pendingAtKill[0] == null) {
                    pendingAtKill[0] = msg;   // kill the connection instead of answering
                    you.onMessage(msg);
                    ch.abort();
                    try { Thread.sleep(1500); } catch (InterruptedException e) { return; }
                    ch = new WebSocketClientChannel(url, null, token);
                    firstAfterRejoin[0] = ch.receive();
                    firstAfterRejoin[1] = ch.receive();
                    you.onMessage(firstAfterRejoin[0]);
                    msg = firstAfterRejoin[1];
                }
                JsonObject reply = you.onMessage(msg);
                if (reply != null) ch.send(reply);
                if ("gameOver".equals(ScriptPolicy.str(msg, "type"))) break;
            }
        }, "reconnect-client");
        client.setDaemon(true);
        client.start();
        seatsIn(server);

        List<LiveGame.Seat> seats = new ArrayList<>();
        seats.add(new LiveGame.Seat("You", "mono-green.dck", seat));
        seats.add(new LiveGame.Seat("Opponent", "mono-red.dck", null));
        JsonObject result;
        try {
            result = LiveGame.play(decksDir(), seats, 42, null, forge.game.GameType.Constructed, 0, 600);
        } finally {
            server.stop();
        }
        client.join(5000);
        save(you, "seat1");
        check(!result.has("timedOut"), "the game was stopped after ten minutes: stuck, or this PC is far too busy: " + result);
        check(pendingAtKill[0] != null, "client was killed in the middle of a decision");
        JsonObject welcome = firstAfterRejoin[0], again = firstAfterRejoin[1];
        check(welcome != null && "welcome".equals(ScriptPolicy.str(welcome, "type")) && welcome.has("rejoined"),
                "rejoin answered with welcome + rejoined: " + welcome);
        check(welcome.has("state") && welcome.getAsJsonObject("state").getAsJsonArray("players").size() == 2,
                "rejoin welcome carries the full current state");
        check(again != null && "decision".equals(ScriptPolicy.str(again, "type"))
                && again.get("seq").equals(pendingAtKill[0].get("seq")), "the open decision was re-sent (same seq): " + again);
        check(!has(you, m -> "concede".equals(ScriptPolicy.str(m, "type"))), "the seat did not concede");
        check(has(you, m -> "gameOver".equals(ScriptPolicy.str(m, "type"))), "game finished after the rejoin");
        int after = 0;
        boolean seen = false;
        synchronized (you.received()) {
            for (JsonObject m : you.received()) {
                if (m == welcome) seen = true;
                else if (seen && "decision".equals(ScriptPolicy.str(m, "type"))) after++;
            }
        }
        check(after > 5, "kept playing after the rejoin (" + after + " decisions)");
        System.out.println("  reconnect: killed at seq " + pendingAtKill[0].get("seq") + ", " + after
                + " decisions after rejoin, result " + result);

        // Second game: the client vanishes and never returns -> concede after the grace time (2 s here).
        try (java.net.ServerSocket free = new java.net.ServerSocket(0)) { port = free.getLocalPort(); }
        String url2 = "ws://127.0.0.1:" + port + "/";
        WebSocketServer server2 = new WebSocketServer("127.0.0.1", port);
        server2.setGraceSeconds(2);
        Channel seat2 = server2.seat(1, "You");
        server2.start();
        Thread quitter = new Thread(() -> {
            WebSocketClientChannel ch = new WebSocketClientChannel(url2, 1);
            JsonObject msg;
            while ((msg = ch.receive()) != null) {
                if ("decision".equals(ScriptPolicy.str(msg, "type"))) { ch.abort(); return; }
            }
        }, "quitter");
        quitter.setDaemon(true);
        quitter.start();
        seatsIn(server2);
        List<LiveGame.Seat> seats2 = new ArrayList<>();
        seats2.add(new LiveGame.Seat("You", "mono-green.dck", seat2));
        seats2.add(new LiveGame.Seat("Opponent", "mono-red.dck", null));
        long start = System.currentTimeMillis();
        JsonObject result2;
        try {
            result2 = LiveGame.play(decksDir(), seats2, 42, null, forge.game.GameType.Constructed, 0, 600);
        } finally {
            server2.stop();
        }
        long waited = System.currentTimeMillis() - start;
        check("Opponent".equals(ScriptPolicy.str(result2, "winner")), "no rejoin -> seat conceded, opponent won: " + result2);
        check(waited >= 2000, "the game waited the grace time first (" + waited + " ms)");
    }

    /**
     * One server, several games: start the bridge program (WebSocket seat 1 vs AI), concede game 1, ask for
     * {"type":"newGame"} with other decks, get game 2 without restarting (cards load ONCE: Forge's
     * "Read cards" line appears once), concede it, then a bad deck name gets an error and the server keeps waiting.
     */
    static void rematchSameServer() throws Exception {
        int port;
        try (java.net.ServerSocket free = new java.net.ServerSocket(0)) { port = free.getLocalPort(); }
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        Path log = bridge.resolve("out").resolve("rematchSameServer-forge.log");
        ProcessBuilder pb = new ProcessBuilder(java, "-cp", System.getProperty("java.class.path"),
                "mtgar.bridge.LiveGame", "--seat1", "ws", "--host", "127.0.0.1", "--port", String.valueOf(port),
                "--decks", decksDir(), "--seed", "7");
        pb.redirectErrorStream(true).redirectOutput(log.toFile());
        Process proc = atMost(900, pb.start());
        try {
            WebSocketClientChannel ch = null;
            for (int i = 0; i < 100 && ch == null; i++) {   // wait until the server listens
                try { ch = new WebSocketClientChannel("ws://127.0.0.1:" + port + "/", 1); } catch (RuntimeException e) { Thread.sleep(200); }
            }
            check(ch != null, "connected to the bridge");
            List<JsonObject> game1 = untilGameOver(ch, null), game2;
            JsonObject hand1 = lastHandDecision;
            check(game1.stream().anyMatch(m -> "gameOver".equals(ScriptPolicy.str(m, "type"))), "game 1 ended");
            JsonObject waiting = heard(ch);
            check("waiting".equals(ScriptPolicy.str(waiting, "type")), "server waits for a new game: " + waiting);

            JsonObject again = JsonParser.parseString("{'type':'newGame','decks':['mono-red.dck','mono-green.dck']}".replace('\'', '"')).getAsJsonObject();
            long asked = System.currentTimeMillis();
            ch.send(again);
            JsonObject first2 = heard(ch);
            long took = System.currentTimeMillis() - asked;
            check("decision".equals(ScriptPolicy.str(first2, "type")) && first2.get("seq").getAsInt() == 1, "game 2 starts with decision seq 1: " + first2);
            game2 = untilGameOver(ch, first2);
            JsonObject hand2 = lastHandDecision;
            check(hand1 != null && hand(hand1, "You").contains("Forest") && !hand(hand1, "You").contains("Mountain"), "game 1: green deck " + (hand1 == null ? null : hand(hand1, "You")));
            check(hand2 != null && hand(hand2, "You").contains("Mountain") && !hand(hand2, "You").contains("Forest"), "game 2: the new red deck " + (hand2 == null ? null : hand(hand2, "You")));
            check(game2.stream().anyMatch(m -> "gameOver".equals(ScriptPolicy.str(m, "type"))), "game 2 ended");
            check(took < 5000, "game 2's first state came " + took + " ms after newGame");

            check("waiting".equals(ScriptPolicy.str(heard(ch), "type")), "waits again after game 2");
            ch.send(JsonParser.parseString("{\"type\":\"newGame\",\"decks\":[\"No Such Deck Anywhere\"]}").getAsJsonObject());
            JsonObject err = heard(ch);
            check("error".equals(ScriptPolicy.str(err, "type")), "unknown deck -> error: " + err);
            check(proc.isAlive(), "the server is still running");
            long loads = Files.readAllLines(log).stream().filter(l -> l.startsWith("Read cards") && !l.contains(" 864 ")).count();
            check(loads == 1, "cards were loaded once for both games (" + loads + ")");
            System.out.println("  rematch: game 2's first state " + took + " ms after newGame; cards loaded " + loads + " time(s)");
            ch.abort();
        } finally {
            proc.destroy();
            atMost(60, proc).waitFor();
        }
    }

    /**
     * Play one game over ch: answer the first option until we see our dealt hand, then concede.
     * Returns every message; the decision that showed the hand is stored in lastHandDecision.
     */
    static List<JsonObject> untilGameOver(WebSocketClientChannel ch, JsonObject alreadyReceived) {
        List<JsonObject> got = new ArrayList<>();
        boolean conceded = false;
        lastHandDecision = null;
        JsonObject m = alreadyReceived;
        while (m != null || (m = heard(ch)) != null) {
            got.add(m);
            if ("decision".equals(ScriptPolicy.str(m, "type")) && !conceded) {
                if (!hand(m, "You").isEmpty()) {
                    lastHandDecision = m;
                    ch.send(JsonParser.parseString("{\"concede\":true}").getAsJsonObject());
                    conceded = true;
                } else {
                    ch.send(JsonParser.parseString("{\"seq\":" + m.get("seq") + ",\"choose\":[0]}").getAsJsonObject());
                }
            }
            if ("gameOver".equals(ScriptPolicy.str(m, "type"))) break;
            m = null;
        }
        return got;
    }

    static JsonObject lastHandDecision;

    /**
     * Card lookup by name (for the future card scanner): exact, case/punctuation/accents ignored, small typos,
     * split and double-faced cards, not found + suggestions; over WebSocket (any time) and in the middle of a
     * decision on an in-memory/stdio connection.
     */
    /** Deck lists as Moxfield / Archidekt / MTGGoldfish / MTGO export them, and Forge .dck files. */
    static void deckImport() throws Exception {
        LiveGame.initForge();
        // Moxfield/Archidekt style: sections, "1x", set codes + numbers, *F*, [categories], a maybeboard
        String list = String.join("\n",
                "Commander", "1 The Wise Mothman (PIP) 4 *F*",
                "", "Deck",
                "1x Sol Ring (C21) 263 [Ramp]", "1 Arcane Signet [Ramp,Artifact]", "1 Commit // Memory", "1 Lim-Dul's Vault",
                "1 Llanowar Elves [C21]", "33 Forest", "30 Swamp", "31 Island",
                "Maybeboard", "1 Black Lotus");
        DeckImport.Result r = DeckImport.parse("test", list, true);
        System.out.println("  good list: problems=" + r.problems() + " legality=" + r.legality());
        check(r.ok() && r.problems().isEmpty(), "good list imports: " + r.problems());
        check(r.ok() && r.deck().getCommanders().size() == 1 && r.deck().getCommanders().get(0).getName().equals("The Wise Mothman"), "commander found");
        check(r.ok() && r.deck().getMain().countAll() == 99 && r.deck().getMain().toString().contains("Sol Ring")
                && r.deck().getMain().toFlatList().stream().anyMatch(c -> c.getName().equals("Sol Ring") && c.getEdition().equals("C21"))
                && r.deck().getMain().toString().contains("Commit // Memory") && r.deck().getMain().toString().contains("Lim-Dûl's Vault")
                && !r.deck().getMain().toString().contains("Black Lotus"), "99 main cards, maybeboard skipped: " + r.deck().getMain());
        check(r.legality() == null, "a legal Commander deck (Forge says): " + r.legality());

        // *CMDR* marker inside the deck list, Archidekt "[Commander{top}]" category
        DeckImport.Result marked = DeckImport.parse("m", "1 Sol Ring\n1 The Wise Mothman *CMDR*\n98 Forest", true);
        DeckImport.Result archi = DeckImport.parse("a", "1x The Wise Mothman (pip) 4 [Commander{top}]\n1x Sol Ring (c21) 263 [Ramp]\n98x Forest", true);
        check(marked.ok() && marked.deck().getCommanders().size() == 1 && archi.ok() && archi.deck().getCommanders().size() == 1
                && archi.deck().getMain().countAll() == 99, "*CMDR* and Archidekt [Commander] mark the commander");
        // MTGO export: no headers, blank line, then the commander as a 1-card "sideboard"
        DeckImport.Result mtgo = DeckImport.parse("o", "1 Sol Ring\n98 Forest\n\n1 The Wise Mothman", true);
        check(mtgo.ok() && mtgo.deck().getCommanders().size() == 1 && mtgo.deck().getMain().countAll() == 99, "MTGO style: commander after the blank line");

        // bad names: reported with suggestions, no crash, the deck isn't playable
        DeckImport.Result bad = DeckImport.parse("bad", "Commander\n1 The Wise Mothman\nDeck\n1 Llanowar Elfs\n1 Totally Made Up Card\n97 Forest", true);
        System.out.println("  bad list: " + bad.problems());
        check(!bad.ok() && bad.problems().size() == 2 && bad.problems().get(0).contains("Llanowar Elfs")
                && bad.problems().get(0).contains("Llanowar Elves") && bad.problems().get(1).contains("Totally Made Up Card"), "unknown names listed with suggestions");
        DeckImport.Result noCmd = DeckImport.parse("n", "Deck\n1 Sol Ring\n60 Forest", true);
        check(!noCmd.ok() && noCmd.problems().toString().contains("no commander"), "Commander deck without commander: " + noCmd.problems());
        DeckImport.Result small = DeckImport.parse("s", "4 Llanowar Elves\n20 Forest", false);
        check(small.ok() && small.legality() != null && small.legality().contains("60"), "constructed: playable, Forge's legality warning: " + small.legality());

        // files: the example in my-decks/ and a Forge .dck
        DeckImport.Result example = DeckImport.read(bridge.resolve("../my-decks/example-mutant-menace.txt").toFile(), true);
        check(example.ok() && example.deck().getAllCardsInASinglePool().countAll() == 100, "example deck file: " + example.problems());
        DeckImport.Result dck = DeckImport.read(LiveGame.precon("Mutant Menace"), true);
        check(dck.ok() && dck.deck().getAllCardsInASinglePool().countAll() == 100, "Forge .dck file");
        check(!DeckImport.read(new java.io.File("/no/such/deck.txt"), true).ok(), "missing file: an error, no crash");
    }

    /**
     * Deck tester speed-ups on scenarios/clear-lead.state (You: 40 life, 18 power that can't attack; Opponent: 5 life,
     * nothing). Off: the game runs to the turn cap as before (a draw, nothing early, nobody conceded). Early end on:
     * stopped with a likely win for You. Concede on: Opponent concedes at its next turn (a real win for You).
     */
    static void speedShortcuts() throws Exception {
        List<String> scenario = Files.readAllLines(bridge.resolve("scenarios").resolve("clear-lead.state"));
        java.util.function.Function<Shortcuts.Options, JsonObject> play = o -> {
            try {
                List<LiveGame.Seat> seats = List.of(new LiveGame.Seat("You", "mono-green.dck", null),
                        new LiveGame.Seat("Opponent", "mono-red.dck", null));
                return LiveGame.play(decksDir(), seats, 42, scenario, forge.game.GameType.Constructed, 20, 0, o);
            } catch (Exception e) { throw new RuntimeException(e); }
        };
        JsonObject off = play.apply(Shortcuts.Options.OFF);
        System.out.println("  off:   " + off);
        check(off.get("turnCapReached").getAsBoolean() && off.get("draw").getAsBoolean(), "off: turn-cap draw as before");
        check(!off.has("endedEarly") && !off.has("likelyWinner") && !off.has("conceded"), "off: nothing early, nobody conceded");

        JsonObject early = play.apply(new Shortcuts.Options(true, false, 0));
        System.out.println("  early: " + early);
        check(early.get("endedEarly").getAsBoolean() && "You".equals(ScriptPolicy.str(early, "likelyWinner")), "early end: likely win for You");
        check(!early.get("draw").getAsBoolean() && !early.get("turnCapReached").getAsBoolean() && early.get("winner").isJsonNull(),
                "early end: not a draw, and no real winner");
        check(early.get("turns").getAsInt() < 20, "stopped before the cap: turn " + early.get("turns"));

        JsonObject concede = play.apply(new Shortcuts.Options(false, true, 0));
        System.out.println("  concede: " + concede);
        check("You".equals(ScriptPolicy.str(concede, "winner")) && !concede.has("endedEarly") && concede.has("conceded"), "concede: a real win for You");
        check(concede.getAsJsonArray("conceded").toString().contains("Opponent"), "Opponent conceded");

        // Same table, but Opponent's commander waits in the command zone: that is an out, so no concession.
        List<String> withCommander = new ArrayList<>(scenario);
        withCommander.add("p1command=Gray Ogre|IsCommander");
        JsonObject kept;
        try {
            kept = LiveGame.play(decksDir(), List.of(new LiveGame.Seat("You", "mono-green.dck", null),
                    new LiveGame.Seat("Opponent", "mono-red.dck", null)), 42, withCommander, forge.game.GameType.Constructed, 20, 0,
                    new Shortcuts.Options(false, true, 0));
        } catch (Exception e) { throw new RuntimeException(e); }
        System.out.println("  commander out: " + kept);
        check(!kept.has("conceded"), "a commander in the command zone counts as an out: no concession");
    }

    /** A small batch: 4 games of 4-player Commander, results files with the right totals. */
    static void deckTesterBatch() throws Exception {
        Path out = Files.createTempDirectory("deck-tester");
        DeckTester.Config cfg = new DeckTester.Config();
        cfg.seats.addAll(List.of("example-mutant-menace.txt", "precon:The Fantastic Four", "random", "random:G"));
        cfg.games = 4;
        cfg.maxRounds = 6;      // short games (most end as draws at the cap); this checks the counting, not the AI
        cfg.threads = 2;
        cfg.myDecks = bridge.resolve("../my-decks").toString();
        cfg.results = out.toString();
        DeckTester.Progress progress = new DeckTester.Progress();
        long t0 = System.currentTimeMillis();
        JsonObject s = new DeckTester(cfg, progress).run();
        System.out.println("  4 games in " + (System.currentTimeMillis() - t0) / 1000 + " s: " + s.get("gamesPerMinute") + " games/min, your wins "
                + s.get("yourWins") + ", decks " + s.getAsJsonArray("decks").size());
        check(progress.done == 4 && "done".equals(progress.status), "progress 4/4");
        check(s.get("games").getAsInt() == 4 && s.get("errors").getAsInt() == 0, "4 games, no errors");
        int cap = TesterServer.maxGameThreads();   // R15 stalls: a test from the app never takes every core
        check(cap >= 1 && cap <= 16 && cap <= Math.max(1, Runtime.getRuntime().availableProcessors() - 2),
                "the app's test threads are capped at cores - 2 (here " + cap + ")");
        Path dir = Path.of(s.get("resultsDir").getAsString());
        for (String f : List.of("games.csv", "decks.csv", "head-to-head.csv", "cards.csv", "summary.json", "report.md", "report.html")) {
            check(Files.size(dir.resolve(f)) > 0, f + " written");
        }
        List<String> rows = Files.readAllLines(dir.resolve("games.csv"));
        check(rows.size() == 5, "games.csv: header + 4 rows");
        check(rows.get(0).contains("ended_early") && s.has("gamesEndedEarly") && s.has("yourLikelyWins") && s.has("concessions"),
                "early-end columns and counts are reported");
        // totals: 16 seat-games; each game has one winner or is a draw; wins add up
        int seatGames = 0, wins = 0, draws = 0, decided = 0;
        for (JsonElement e : s.getAsJsonArray("decks")) {
            JsonObject d = e.getAsJsonObject();
            seatGames += d.get("games").getAsInt();
            wins += d.get("wins").getAsInt();
            int how = 0;
            for (var h : d.getAsJsonObject("lossesBy").entrySet()) how += h.getValue().getAsInt();
            check(how == d.get("losses").getAsInt() + d.get("draws").getAsInt(), d.get("deck").getAsString() + ": every loss/draw has a how");
            draws += d.get("draws").getAsInt();
        }
        for (String row : rows.subList(1, rows.size())) if (!row.split(",")[4].isEmpty()) decided++;
        check(seatGames == 16 && wins == decided, "16 seat-games, wins = decided games (" + wins + "/" + decided + "), draws " + draws);
        JsonObject mine = s.getAsJsonArray("decks").get(0).getAsJsonObject();
        check(mine.get("deck").getAsString().equals("example-mutant-menace") && mine.get("games").getAsInt() == 4
                && mine.get("wins").getAsInt() == s.get("yourWins").getAsInt(), "your deck: 4 games");
        int h2hGames = 0;
        for (JsonElement e : s.getAsJsonArray("headToHead")) h2hGames += e.getAsJsonObject().get("games").getAsInt();
        int met = 0;   // 0.3.3: a deck two opponents play in the same game counts once (this seed has such a game)
        for (String row : rows.subList(1, rows.size())) {
            String[] c = row.split(",(?=(?:[^\"]*\"[^\"]*\")*[^\"]*$)", -1);
            met += new java.util.HashSet<>(List.of(c[13], c[16], c[19])).size();
        }
        System.out.println("  different opponent decks met, over the 4 games: " + met + " of 12 seats; head-to-head games " + h2hGames);
        check(h2hGames == met && met >= 8, "head-to-head covers every opponent deck of the 4 games once: " + h2hGames + " vs " + met);
        boolean fantastic = false;
        for (JsonElement e : s.getAsJsonArray("headToHead")) fantastic |= e.getAsJsonObject().get("opponent").getAsString().startsWith("The Fantastic Four");
        check(fantastic && s.getAsJsonArray("yourCards").size() > 0, "named precon seated; your spells counted");
        check(Files.readString(dir.resolve("report.html")).contains("<table>"), "report.html has tables");

        // the card counter (lands/mana), from Forge's game state
        JsonObject m = s.getAsJsonObject("yourMana");
        System.out.println("  yourMana: " + m);
        check(m.get("games").getAsInt() == 4 && "UBG".equals(m.get("deckColors").getAsString()), "mana stats for 4 games, colors UBG");
        JsonArray byTurn = m.getAsJsonArray("byTurn");
        JsonObject t1 = byTurn.get(0).getAsJsonObject();
        check(byTurn.size() == 8 && t1.get("games").getAsInt() == 4 && t1.get("avgLands").getAsDouble() <= 2, "turn 1: all 4 games, at most ~1 land");
        for (JsonElement e : byTurn) {
            JsonObject t = e.getAsJsonObject();
            if (t.get("games").getAsInt() == 0) continue;
            int n = t.get("turn").getAsInt();
            double lands = t.get("avgLands").getAsDouble();
            check(lands >= 0 && lands <= n + 2 && t.get("avgManaSources").getAsDouble() >= lands
                    && t.get("pctAtLeastNLands").getAsDouble() <= 100, "turn " + n + " sane: " + t);
        }
        int hands = 0, mulls = 0;
        for (var e : m.getAsJsonObject("openingHandLands").entrySet()) {
            hands += e.getValue().getAsInt();
            check(Integer.parseInt(e.getKey()) <= 7, "opening hand lands <= 7");
        }
        for (var e : m.getAsJsonObject("mulligans").entrySet()) mulls += e.getValue().getAsInt();
        check(hands == 4 && mulls == 4, "opening hand + mulligan counts cover 4 games");
        check(m.get("missedLandDrops").getAsInt() <= m.get("earlyTurns").getAsInt() && m.get("earlyTurns").getAsInt() <= 20
                && m.get("earlyTurns").getAsInt() >= 4, "missed land drops <= early turns (<= 5 per game)");
        check(m.get("avgCardsDrawn").getAsDouble() > 0, "cards drawn counted");
        check(Files.readAllLines(dir.resolve("mana.csv")).size() == 9, "mana.csv: header + 8 turns");
        boolean drawnCard = false;
        for (JsonElement e : s.getAsJsonArray("yourCards")) drawnCard |= e.getAsJsonObject().get("gamesSeen").getAsInt() > 0;
        check(drawnCard && Files.readString(dir.resolve("report.md")).contains("Your lands and mana"), "drawn cards + report section");
    }

    /** The /tester page's server: deck list, a run started over HTTP, progress, the report. */
    static void testerServer() throws Exception {
        int port;
        try (java.net.ServerSocket free = new java.net.ServerSocket(0)) { port = free.getLocalPort(); }
        Path out = Files.createTempDirectory("tester-server");
        TesterServer server = new TesterServer(bridge.resolve("../my-decks").toFile(), out.toFile(), bridge.resolve("web/tester.html").toFile());
        server.start(port);
        var http = java.net.http.HttpClient.newHttpClient();
        String base = "http://127.0.0.1:" + port;
        java.util.function.Function<String, String> get = path -> {
            try {
                return http.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create(base + path)).build(),
                        java.net.http.HttpResponse.BodyHandlers.ofString()).body();
            } catch (Exception e) { throw new RuntimeException(e); }
        };
        check(get.apply("/tester").contains("Deck tester"), "/tester page served");
        JsonObject decks = JsonParser.parseString(get.apply("/api/decks")).getAsJsonObject();
        check(decks.get("ready").getAsBoolean() && decks.getAsJsonArray("mine").toString().contains("example-mutant-menace.txt")
                && decks.getAsJsonArray("precons").size() > 100, "/api/decks: my decks + precons");
        // the paste-box check: a typo comes back with did-you-mean; picking a commander moves it out of the deck
        java.util.function.BiFunction<String, String, JsonObject> postJson = (path, json) -> {
            try {
                return JsonParser.parseString(http.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create(base + path))
                        .POST(java.net.http.HttpRequest.BodyPublishers.ofString(json)).build(), java.net.http.HttpResponse.BodyHandlers.ofString()).body()).getAsJsonObject();
            } catch (Exception e) { throw new RuntimeException(e); }
        };
        JsonObject chk = postJson.apply("/api/check", "{\"text\":\"1 Sol Rnig\\n1 The Wise Mothman\\n98 Forest\",\"format\":\"commander\"}");
        JsonObject bad = chk.getAsJsonArray("lines").get(0).getAsJsonObject();
        check(!chk.get("ok").getAsBoolean() && !bad.get("ok").getAsBoolean() && bad.get("line").getAsInt() == 1
                && bad.getAsJsonArray("suggestions").toString().contains("Sol Ring")
                && chk.getAsJsonArray("commanderOptions").toString().contains("The Wise Mothman"), "/api/check flags the typo: " + chk.get("lines"));
        JsonObject fixed = postJson.apply("/api/check", "{\"text\":\"1 Sol Ring\\n1 The Wise Mothman\\n98 Forest\",\"format\":\"commander\",\"commanders\":[\"The Wise Mothman\"]}");
        check(fixed.get("ok").getAsBoolean() && fixed.get("cards").getAsInt() == 100 && fixed.get("mainCards").getAsInt() == 99
                && fixed.getAsJsonArray("commanders").toString().equals("[\"The Wise Mothman\"]"), "/api/check with the commander picked: " + fixed);
        check(postJson.apply("/api/check", "{\"text\":\"" + "x".repeat(3) + "\"}").has("lines"), "nonsense text: no crash");
        check(get.apply("/api/deckfile?name=example-mutant-menace.txt").contains("The Wise Mothman")
                && get.apply("/api/deckfile?name=../progress.md").contains("error"), "/api/deckfile: my-decks only");
        String body = "{\"deck\":\"example-mutant-menace.txt\",\"opponents\":[\"random\"],\"games\":2,\"maxRounds\":4,\"format\":\"commander\",\"source\":\"test\"}";   // R18 lab: + source
        String started = http.send(java.net.http.HttpRequest.newBuilder(java.net.URI.create(base + "/api/run"))
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString(body)).build(), java.net.http.HttpResponse.BodyHandlers.ofString()).body();
        check(started.contains("started"), "run started: " + started);
        JsonObject st = null;
        for (int i = 0; i < 600; i++) {
            st = JsonParser.parseString(get.apply("/api/status")).getAsJsonObject();
            if (!st.get("status").getAsString().matches("running|starting")) break;
            Thread.sleep(500);
        }
        check("done".equals(st.get("status").getAsString()) && st.get("done").getAsInt() == 2
                && st.getAsJsonObject("summary").get("games").getAsInt() == 2, "status: done, 2 games: " + st.get("status"));
        check(get.apply(st.get("report").getAsString()).contains("Deck test"), "report served at " + st.get("report"));
        check(st.has("source") && "test".equals(st.get("source").getAsString()) && st.getAsJsonObject("summary").get("maxRounds").getAsInt() == 4,
                "R18 lab: status says which screen started the run and the cap it used: " + st.get("source"));
        check(get.apply("/results/../../etc/passwd").equals("not found"), "no files outside results/");
    }

    static void cardLookup() throws Exception {
        LiveGame.initForge();
        JsonObject moth = CardLookup.lookup("the wise mothman");
        System.out.println("  lookup 'the wise mothman': " + moth);
        check(moth.get("found").getAsBoolean() && "The Wise Mothman".equals(ScriptPolicy.str(moth, "name"))
                && "exact".equals(ScriptPolicy.str(moth, "match")), "Mothman found (exact, any case)");
        check(moth.getAsJsonArray("types").toString().equals("[\"Creature\"]") && moth.getAsJsonArray("supertypes").toString().contains("Legendary")
                && moth.get("power").getAsInt() == 3 && moth.get("toughness").getAsInt() == 3
                && moth.getAsJsonArray("colors").size() == 3 && ScriptPolicy.str(moth, "oracleText").contains("rad counter")
                && "PIP".equals(ScriptPolicy.str(moth, "set")) && ScriptPolicy.str(moth, "manaCost").contains("G"), "Mothman's details: " + moth);

        JsonObject elves = CardLookup.lookup("llanowar elfs");
        System.out.println("  lookup 'llanowar elfs': " + elves);
        check(elves.get("found").getAsBoolean() && "Llanowar Elves".equals(ScriptPolicy.str(elves, "name"))
                && "typo".equals(ScriptPolicy.str(elves, "match")) && elves.getAsJsonArray("suggestions").toString().contains("Llanowar Elves")
                && elves.get("power").getAsInt() == 1 && ScriptPolicy.str(elves, "oracleText").contains("Add {G}"), "typo -> Llanowar Elves");
        check("Llanowar Elves".equals(ScriptPolicy.str(CardLookup.lookup("  LLANOWAR-ELVES!! "), "name")), "punctuation/case ignored");
        check("Lim-Dûl's Vault".equals(ScriptPolicy.str(CardLookup.lookup("lim duls vault"), "name")), "accents/apostrophes ignored");
        JsonObject fire = CardLookup.lookup("fire");
        check("Fire // Ice".equals(ScriptPolicy.str(fire, "name")) && "Ice".equals(ScriptPolicy.str(fire.getAsJsonObject("otherFace"), "name")),
                "a split card's half finds the whole card: " + fire);
        JsonObject none = CardLookup.lookup("Mothman of the Wastes");
        System.out.println("  lookup 'Mothman of the Wastes': " + none);
        check(!none.get("found").getAsBoolean() && none.getAsJsonArray("suggestions").size() > 0
                && none.getAsJsonArray("suggestions").toString().contains("Mothman"), "not found, with suggestions: " + none);

        // over WebSocket: answered right away (no game running), with the client's "ref" echoed
        int port;
        try (java.net.ServerSocket free = new java.net.ServerSocket(0)) { port = free.getLocalPort(); }
        WebSocketServer server = new WebSocketServer("127.0.0.1", port);
        server.seat(1, "You");
        server.start();
        try {
            WebSocketClientChannel ch = new WebSocketClientChannel("ws://127.0.0.1:" + port + "/", 1);
            check("welcome".equals(ScriptPolicy.str(heard(ch), "type")), "joined");
            ch.send(JsonParser.parseString("{\"type\":\"lookup\",\"name\":\"Sol Rnig\",\"ref\":7}").getAsJsonObject());
            JsonObject r = heard(ch);
            check("card".equals(ScriptPolicy.str(r, "type")) && "Sol Ring".equals(ScriptPolicy.str(r, "name")) && r.get("ref").getAsInt() == 7,
                    "WebSocket lookup answered: " + r);
            ch.abort();
        } finally {
            server.stop();
        }

        // in the middle of a decision on an in-memory connection: answered, then the same decision still works
        QueueChannel[] pair = QueueChannel.pair();
        JsonObject[] got = new JsonObject[1];
        Thread client = new Thread(() -> {
            JsonObject m;
            boolean asked = false;
            while ((m = pair[1].receive()) != null) {
                if ("card".equals(ScriptPolicy.str(m, "type"))) got[0] = m;
                if ("decision".equals(ScriptPolicy.str(m, "type"))) {
                    if (!asked) {
                        pair[1].send(JsonParser.parseString("{\"type\":\"lookup\",\"name\":\"grizzly bear\"}").getAsJsonObject());
                        asked = true;
                    }
                    pair[1].send(JsonParser.parseString("{\"concede\":true}").getAsJsonObject());
                }
                if ("gameOver".equals(ScriptPolicy.str(m, "type"))) break;
            }
        });
        client.setDaemon(true);
        client.start();
        List<LiveGame.Seat> seats = new ArrayList<>();
        seats.add(new LiveGame.Seat("You", "mono-green.dck", pair[0]));
        seats.add(new LiveGame.Seat("Opponent", "mono-red.dck", null));
        JsonObject result = LiveGame.play(decksDir(), seats, 42, null);
        client.join(3000);
        check(got[0] != null && "Grizzly Bears".equals(ScriptPolicy.str(got[0], "name")), "lookup during a decision: " + got[0]);
        check("Opponent".equals(ScriptPolicy.str(result, "winner")), "then the concede reply still worked");
    }

    /** Start the bridge as a separate program (bridge/live.sh style) and play the demo over stdin/stdout. */
    static void stdioSubprocess() throws Exception {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        ProcessBuilder pb = new ProcessBuilder(java, "-cp", System.getProperty("java.class.path"),
                "mtgar.bridge.LiveGame", "--seat1", "stdio", "--seat2", "ai", "--seed", "42",
                "--decks", decksDir(), "--state", bridge.resolve("scenarios").resolve("demo.state").toString());
        pb.redirectError(bridge.resolve("out").resolve("stdioSubprocess-forge.log").toFile());
        Process proc = atMost(900, pb.start());
        java.io.BufferedReader out = new java.io.BufferedReader(new java.io.InputStreamReader(proc.getInputStream(), "UTF-8"));
        java.io.Writer in = new java.io.OutputStreamWriter(proc.getOutputStream(), "UTF-8");

        ScriptPolicy you = demoPolicy();
        String winner = null;
        String line;
        while ((line = out.readLine()) != null) {
            JsonObject msg = JsonParser.parseString(line).getAsJsonObject();   // every stdout line must be JSON
            JsonObject reply = you.onMessage(msg);
            if (reply != null) {
                in.write(reply + "\n");
                in.flush();
            }
            if ("gameOver".equals(ScriptPolicy.str(msg, "type"))) winner = ScriptPolicy.str(msg, "winner");
        }
        check(proc.waitFor() == 0, "bridge process exited cleanly");
        save(you, "seat1");
        checkDemo(you, winner);
    }

    /**
     * Both seats are bridge players. We attack with Grizzly Bears; the opponent answers in the
     * declare-attackers step by casting Shock at it; we answer THAT with Giant Growth (stack!),
     * so the Bears survive as a 5/5 and hit for 5.
     */
    static void opponentRespondsToAttack() throws Exception {
        ScriptPolicy you = policy(
                "{'kind':'attack','pick':['Grizzly Bears']}",
                "{'kind':'priority','if':{'stack':'nonEmpty'},'pick':'Cast Giant Growth'}",
                "{'kind':'target','pick':'Grizzly Bears'}",
                "{'concede':true,'if':{'turn':3}}");   // we get no decision on turn 2: nothing to do, Forge skips us
        ScriptPolicy opp = policy(
                "{'kind':'priority','if':{'turn':1,'phase':'COMBAT_DECLARE_ATTACKERS'},'pick':'Cast Shock'}",
                "{'kind':'target','pick':'Grizzly Bears'}");
        game("combat.state", you, opp);

        check(has(opp, m -> isDecision(m, "priority") && optionLabel(m, "Cast Shock")
                && "You".equals(ScriptPolicy.str(m.getAsJsonObject("state"), "activePlayer"))),
                "opponent got priority during OUR turn's combat with Shock castable");
        check(has(you, m -> isDecision(m, "priority") && stackHas(m, "Shock") && optionLabel(m, "Cast Giant Growth")),
                "we saw Shock on the stack and could answer with Giant Growth");
        check(has(you, m -> graveyard(m, "Opponent").contains("Shock") && graveyard(m, "You").contains("Giant Growth")),
                "both spells resolved");
        check(!has(you, m -> graveyard(m, "You").contains("Grizzly Bears")), "Giant Growth saved the Bears");
        check(has(you, m -> life(m, "Opponent") == 15), "pumped 5/5 Bears hit: Opponent at 15");
        check(you.intentsLeft() == 0 && opp.intentsLeft() == 0, "all intents used");
        checkClean(you, "Opponent");
        checkClean(opp, "You");
    }

    /** The opponent attacks on THEIR turn; we block with Runeclaw Bear and Giant Growth it after blocks. */
    static void weRespondOnTheirTurn() throws Exception {
        ScriptPolicy you = policy(
                "{'kind':'block','pick':['Runeclaw Bear']}",
                "{'kind':'priority','if':{'turn':2,'phase':'COMBAT_DECLARE_BLOCKERS'},'pick':'Cast Giant Growth'}",
                "{'kind':'target','pick':'Runeclaw Bear'}",
                "{'concede':true,'if':{'turn':3}}");
        ScriptPolicy opp = policy(
                "{'kind':'attack','if':{'turn':2},'pick':['Hill Giant']}");
        game("combat.state", you, opp);

        check(has(you, m -> isDecision(m, "block") && optionLabel(m, "Runeclaw Bear")), "we were asked to block");
        check(has(you, m -> isDecision(m, "priority") && optionLabel(m, "Cast Giant Growth")
                && "Opponent".equals(ScriptPolicy.str(m.getAsJsonObject("state"), "activePlayer"))),
                "we got priority on the opponent's turn with Giant Growth castable");
        check(has(you, m -> graveyard(m, "Opponent").contains("Hill Giant")), "pumped blocker killed Hill Giant");
        check(!has(you, m -> graveyard(m, "You").contains("Runeclaw Bear")), "our blocker survived");
        check(you.intentsLeft() == 0 && opp.intentsLeft() == 0, "all intents used");
        checkClean(you, "Opponent");
        checkClean(opp, "You");
    }

    /**
     * Cast Grizzly Bears: Soul Warden and Impact Tremors trigger together, we order them.
     * Cast Boros Charm: we pick the "4 damage" mode and target the opponent.
     * At our end step the opponent casts Diabolic Edict on us: we choose to sacrifice the Bears.
     * On their turn they Mind Rot us: we choose to discard Craw Wurm and a Forest.
     */
    static void ordersModesSacrificeDiscard() throws Exception {
        ScriptPolicy you = policy(
                "{'kind':'priority','pick':'Cast Grizzly Bears'}",
                "{'kind':'payMana','pick':'Forest'}",         // pay with both Forests by hand so that
                "{'kind':'payMana','pick':'Forest'}",         // Mountain + Plains stay open for Boros Charm
                "{'kind':'order','pick':['Impact Tremors','Soul Warden']}",
                "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Boros Charm'}",
                "{'kind':'choose','pick':'4 damage'}",
                "{'kind':'target','pick':'Opponent'}",
                "{'kind':'select','pick':'Grizzly Bears'}",
                "{'kind':'select','pick':['Craw Wurm','Forest']}",
                "{'concede':true,'if':{'turn':3}}");
        ScriptPolicy opp = policy(
                "{'kind':'priority','if':{'turn':1,'phase':'END_OF_TURN'},'pick':'Cast Diabolic Edict'}",
                "{'kind':'target','pick':'You'}",
                "{'kind':'priority','if':{'turn':2,'phase':'MAIN1'},'pick':'Cast Mind Rot'}",
                "{'kind':'target','pick':'You'}");
        game("choices.state", you, opp);

        check(has(you, m -> isDecision(m, "order") && optionLabel(m, "Soul Warden") && optionLabel(m, "Impact Tremors")),
                "we ordered our two simultaneous triggers");
        check(has(you, m -> life(m, "You") == 21), "Soul Warden trigger resolved: 21 life");
        check(has(you, m -> isDecision(m, "choose") && optionLabel(m, "indestructible")), "Boros Charm offered its modes");
        check(has(you, m -> life(m, "Opponent") == 15), "Tremors 1 + Charm 4: Opponent at 15");
        check(has(you, m -> graveyard(m, "You").contains("Grizzly Bears")), "we sacrificed the Bears we chose");
        check(!has(you, m -> graveyard(m, "You").contains("Soul Warden")), "we kept Soul Warden");
        check(has(you, m -> graveyard(m, "You").contains("Craw Wurm") && graveyard(m, "You").contains("Forest")),
                "we discarded the two cards we chose");
        check(you.intentsLeft() == 0 && opp.intentsLeft() == 0, "all intents used: " + you.intentsLeft() + "/" + opp.intentsLeft());
        checkClean(you, "Opponent");
        checkClean(opp, "You");
    }

    /**
     * Splitting damage: Rolling Thunder with X=3 divides 3 damage (we first try 0 to the Goblin -
     * Forge says each target needs at least 1 - then 1 to Raging Goblin, 2 to Opponent); then
     * trampling Colossal Dreadmaw is blocked by Hill Giant (we first try an illegal split that skips
     * lethal damage - Forge's rule says no - then 3 to the Giant, 3 tramples over) and Craw Wurm is
     * double-blocked by the two bears (we press "Auto": lethal to each in order).
     */
    static void splitDamage() throws Exception {
        ScriptPolicy you = policy(
                "{'kind':'priority','pick':'Cast Rolling Thunder'}",
                "{'kind':'number','number':3}",
                "{'kind':'target','pick':'Raging Goblin'}",
                "{'kind':'target','pick':'Opponent'}",
                "{'kind':'target','pick':'OK'}",
                "{'kind':'divide','amounts':{'Raging Goblin':0,'Opponent':3}}",
                "{'kind':'divide','amounts':{'Raging Goblin':1,'Opponent':2}}",
                "{'kind':'attack','pick':['Colossal Dreadmaw','Craw Wurm']}",
                "{'kind':'assignDamage','amounts':{'Hill Giant':2,'Opponent':4}}",
                "{'kind':'assignDamage','amounts':{'Hill Giant':3,'Opponent':3}}",
                "{'concede':true,'if':{'turn':3}}");
        ScriptPolicy opp = policy(
                "{'kind':'block','pick':['Hill Giant blocks Colossal','Grizzly Bears blocks Craw','Runeclaw Bear blocks Craw']}");
        game("damage.state", you, opp);

        check(has(you, m -> isDecision(m, "number") && ScriptPolicy.str(m, "prompt").contains("X")), "we chose X");
        check(has(you, m -> isDecision(m, "divide") && m.get("total").getAsInt() == 3), "Rolling Thunder asked us to divide 3");
        check(has(you, m -> isDecision(m, "assignDamage") && optionLabel(m, "Hill Giant") && optionLabel(m, "Opponent")),
                "trample: we could assign damage to the blocker and the player");
        check(has(you, m -> isDecision(m, "assignDamage") && optionLabel(m, "Grizzly Bears") && optionLabel(m, "Runeclaw Bear")),
                "double block: we split damage between both blockers");
        check(has(you, m -> "error".equals(ScriptPolicy.str(m, "type")) && ScriptPolicy.str(m, "error").contains("lethal")),
                "Forge's rule rejected the split that skipped lethal damage");
        check(has(you, m -> "error".equals(ScriptPolicy.str(m, "type")) && ScriptPolicy.str(m, "error").contains("at least 1")),
                "a divided-damage target with 0 was rejected");
        check(has(you, m -> life(m, "Opponent") == 15), "2 (Rolling Thunder) + 3 trample: Opponent at 15");
        check(has(you, m -> graveyard(m, "Opponent").containsAll(List.of("Raging Goblin", "Hill Giant", "Grizzly Bears", "Runeclaw Bear"))),
                "Goblin, Giant and both bears died");
        check(has(you, m -> graveyard(m, "You").contains("Craw Wurm")), "Craw Wurm took 4 and died");
        check(you.intentsLeft() == 0 && opp.intentsLeft() == 0, "all intents used: " + you.intentsLeft() + "/" + opp.intentsLeft());
        checkClean(you, "Opponent", "lethal|at least 1");
        checkClean(opp, "You");
    }

    /**
     * Scry, reorder the top of the library, surveil: we decide where every card goes.
     * Library (top first): Forest, Mountain, Plains, Island, Swamp, Grizzly Bears, Forest...
     *   Preordain: scry 2 -> Forest to the bottom, Mountain stays; draw Mountain.
     *   Ponder: top 3 (Plains, Island, Swamp) back as Swamp, Plains, Island; don't shuffle; draw Swamp.
     *   Notion Rain: surveil 2 (Plains, Island) -> Plains to the graveyard; draw Island and Grizzly Bears.
     */
    static void libraryChoices() throws Exception {
        ScriptPolicy you = policy(
                "{'kind':'priority','pick':'Cast Preordain'}",
                "{'kind':'libraryBottom','pick':['Forest']}",
                "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Ponder'}",
                "{'kind':'order','pick':['Swamp','Plains','Island']}",
                "{'kind':'confirm','pick':'No'}",
                "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Notion Rain'}",
                "{'kind':'choose','pick':['Plains']}",
                "{'concede':true,'if':{'turn':3}}");
        game("library.state", you, policy());

        check(has(you, m -> isDecision(m, "libraryBottom")), "scry asked which cards go to the bottom");
        check(has(you, m -> isDecision(m, "order") && optionLabel(m, "Swamp") && optionLabel(m, "Plains")), "Ponder let us reorder the top 3");
        check(has(you, m -> isDecision(m, "choose") && ScriptPolicy.str(m, "prompt").contains("graveyard")), "surveil asked what goes to the graveyard");
        check(has(you, m -> hand(m, "You").containsAll(List.of("Mountain", "Swamp", "Island", "Grizzly Bears"))
                && !hand(m, "You").contains("Forest")), "we drew exactly the cards we arranged: Mountain, Swamp, Island, Grizzly Bears");
        check(has(you, m -> graveyard(m, "You").contains("Plains")), "surveiled Plains is in the graveyard");
        check(has(you, m -> life(m, "You") == 18), "Notion Rain: we lost 2 life");
        check(you.intentsLeft() == 0, "all intents used: " + you.intentsLeft());
        checkClean(you, "Opponent");
    }

    /**
     * Mana at priority: we tap a Forest for mana (it floats in our pool), then cast Grizzly Bears
     * with it. Craw Wurm is listed but marked affordable:false (Forge's own "can you pay?" check).
     */
    static void floatMana() throws Exception {
        ScriptPolicy you = policy(
                "{'kind':'priority','pick':'Tap for mana: Forest'}",
                "{'kind':'priority','pick':'Cast Grizzly Bears'}",
                "{'concede':true,'if':{'turn':3}}");
        game("mana.state", you, policy());

        check(has(you, m -> isDecision(m, "priority") && optionLabel(m, "Tap for mana: Mountain")), "lands offered mana at priority");
        check(has(you, m -> isDecision(m, "priority") && "G".equals(manaPool(m, "You"))), "the G we tapped for was floating in our pool");
        check(has(you, m -> isDecision(m, "priority") && option(m, "Cast Craw Wurm") != null
                && option(m, "Cast Craw Wurm").has("affordable") && !option(m, "Cast Craw Wurm").get("affordable").getAsBoolean()),
                "Craw Wurm listed as not affordable");
        check(has(you, m -> creatures(m, "You").contains("Grizzly Bears")), "Grizzly Bears cast using the floating mana");
        check(you.intentsLeft() == 0, "all intents used: " + you.intentsLeft());
        checkClean(you, "Opponent");
    }

    /**
     * X spell, kicker and planeswalkers:
     *   Chandra Nalaar +1 (loyalty 6 -> 7) deals 1 to Garruk Wildspeaker (3 -> 2);
     *   Fireball with X=1 kills Raging Goblin; Burst Lightning kicked (4 damage) kills Hill Giant (3/3,
     *   so unkicked 2 would not); Grizzly Bears attacks Garruk and deals 2: Garruk dies.
     */
    static void xKickerPlaneswalker() throws Exception {
        ScriptPolicy you = policy(
                "{'kind':'priority','pick':'+1: Chandra'}",
                "{'kind':'target','pick':'Garruk Wildspeaker'}",
                "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Fireball'}",
                "{'kind':'number','pick':'Cancel'}",          // QA3 N4: back out of the cast at "Choose X"
                "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Fireball'}",
                "{'kind':'number','number':1}",
                "{'kind':'target','pick':'Raging Goblin'}",
                "{'kind':'target','pick':'OK'}",
                "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Burst Lightning'}",
                "{'pick':'Kicker'}",
                "{'kind':'target','pick':'Hill Giant'}",
                "{'kind':'attack','pick':['Grizzly Bears attacks Garruk']}",
                "{'concede':true,'if':{'turn':3}}");
        game("spells.state", you, policy());

        check(has(you, m -> loyalty(m, "Chandra Nalaar") == 7 && loyalty(m, "Garruk Wildspeaker") == 2),
                "Chandra +1: Chandra at 7, Garruk took 1 (at 2)");
        check(has(you, m -> isDecision(m, "number") && ScriptPolicy.str(m, "prompt").contains("X")), "we chose X for Fireball");
        check(has(you, m -> isDecision(m, "number") && option(m, "Cancel") != null
                && "cancel".equals(ScriptPolicy.str(option(m, "Cancel"), "button"))), "QA3 N4: Choose X offers a Cancel button");
        check(count(you, m -> isDecision(m, "number") && ScriptPolicy.str(m, "prompt").contains("X")) == 2,
                "QA3 N4: X asked twice (cancelled once, then cast)");
        check(has(you, m -> isDecision(m, "priority") && hand(m, "You").contains("Fireball") && optionLabel(m, "Cast Fireball")
                && untappedLands(m, "You") == 8 && loyalty(m, "Chandra Nalaar") == 7),
                "QA3 N4: after Cancel, Fireball is back in hand and all 8 Mountains are untapped");
        check(has(you, m -> graveyard(m, "Opponent").contains("Raging Goblin")), "Fireball X=1 killed Raging Goblin");
        check(has(you, m -> graveyard(m, "Opponent").contains("Hill Giant")), "kicked Burst Lightning (4) killed Hill Giant");
        check(has(you, m -> isDecision(m, "attack") && optionLabel(m, "attacks Garruk Wildspeaker")), "we could attack the planeswalker");
        check(has(you, m -> graveyard(m, "Opponent").contains("Garruk Wildspeaker")), "Bears' 2 damage killed Garruk");
        check(has(you, m -> life(m, "Opponent") == 20 && graveyard(m, "Opponent").contains("Garruk Wildspeaker")),
                "the damage went to Garruk, not the player");
        check(you.intentsLeft() == 0, "all intents used: " + you.intentsLeft());
        checkClean(you, "Opponent");
    }

    static final String MUTANT_MENACE = "res/quest/commanderprecons/Mutant Menace [PIP] [2024].dck";
    static final String FANTASTIC_FOUR = "res/quest/commanderprecons/The Fantastic Four [MSC] [2026].dck";

    static final List<String> POD_NAMES = List.of("You", "Alice", "Bob", "Carol");
    static final List<String> POD_DECKS = List.of("Mutant Menace", "The Fantastic Four", "Science!", "Avengers Assemble");

    /** A 4-player Commander pod: policies.get(i) == null means Forge's AI plays seat i+1. */
    static JsonObject podGame(String state, List<ScriptPolicy> policies, long seed, int maxTurns) throws Exception {
        List<LiveGame.Seat> seats = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            ScriptPolicy p = policies.get(i);
            seats.add(new LiveGame.Seat(POD_NAMES.get(i), POD_DECKS.get(i), p == null ? null : connect(p)));
        }
        List<String> scenario = state == null ? null : Files.readAllLines(bridge.resolve("scenarios").resolve(state));
        JsonObject result = LiveGame.play(decksDir(), seats, seed, scenario, forge.game.GameType.Commander, maxTurns);
        Thread.sleep(300);
        for (int i = 0; i < 4; i++) if (policies.get(i) != null) save(policies.get(i), "seat" + (i + 1));
        return result;
    }

    /**
     * 4-player pod (scenarios/pod.state): we attack two different opponents of our choice - Mothman at Bob,
     * Feral Ghoul at Carol (2 life) - Carol is knocked out, Bob takes commander damage from Mothman.
     * Then the three AIs and we keep playing (we just pass) until the game ends or 8 turns pass.
     */
    static void commanderPod() throws Exception {
        ScriptPolicy you = policy("{'kind':'attack','pick':['The Wise Mothman attacks Bob','Feral Ghoul attacks Carol']}");
        JsonObject result = podGame("pod.state", java.util.Arrays.asList(you, null, null, null), 42, 8);
        System.out.println("  pod result: " + result);

        check(has(you, m -> isDecision(m, "attack") && optionLabel(m, "attacks Alice") && optionLabel(m, "attacks Bob")
                && optionLabel(m, "attacks Carol")), "we could choose which opponent to attack");
        check(has(you, m -> attacking(m, "The Wise Mothman").equals("Bob") && attacking(m, "Feral Ghoul").equals("Carol")),
                "combat shows each attacker at the opponent we chose");
        check(has(you, m -> commanderDamage(m, "Bob", "The Wise Mothman") == 3 && commanderDamageOwner(m, "Bob", "The Wise Mothman").equals("You")),
                "Bob took 3 commander damage, tracked per source (our Mothman)");
        check(has(you, m -> commanderDamage(m, "Carol", "The Wise Mothman") == 0 && commanderDamage(m, "Alice", "The Wise Mothman") == 0
                && commanderDamage(m, "Bob", "The Wise Mothman") == 3), "only Bob has commander damage from Mothman");
        check(has(you, m -> "PlayerEliminated".equals(ScriptPolicy.str(m, "event")) && "Carol".equals(ScriptPolicy.str(m, "player"))),
                "we were told Carol was eliminated");
        check(has(you, m -> playerIn(m, "Carol") != null && playerIn(m, "Carol").has("eliminated")
                && "LifeReachedZero".equals(ScriptPolicy.str(playerIn(m, "Carol"), "lostBecause"))
                && !m.getAsJsonObject("state").getAsJsonArray("turnOrder").toString().contains("Carol")),
                "state: Carol eliminated (life reached zero) and out of the turn order");
        check(has(you, m -> m.has("state") && m.getAsJsonObject("state").getAsJsonArray("players").size() == 4
                && playerIn(m, "Alice") != null && !playerIn(m, "Alice").has("hand") && playerIn(m, "You").has("hand")),
                "state lists all 4 players; only our own hand is shown");
        check(result.getAsJsonArray("eliminated").toString().contains("Carol"), "the result lists Carol as eliminated");
        check(!result.getAsJsonArray("survivors").toString().contains("Carol"), "Carol is not among the survivors");
        check(!result.get("turnCapReached").getAsBoolean() || result.get("draw").getAsBoolean(), "a capped game is a draw (no winner)");
        check(you.intentsLeft() == 0, "all intents used: " + you.intentsLeft());
        checkClean(you, "Alice");
        checkClean(you, "Bob");
        checkClean(you, "Carol");
    }

    /**
     * Random 4-player pods (turn cap 40): seeds 1-2 = random-legal Mutant Menace bridge seat vs 3 AI precons;
     * seed 3 = all four seats are random bridge players (four separate views at once).
     */
    static void commanderPodRandom() throws Exception {
        java.util.Map<String, Integer> kinds = new java.util.TreeMap<>();
        for (int seed = 1; seed <= 3; seed++) {
            List<ScriptPolicy> policies = new ArrayList<>();
            for (int i = 0; i < 4; i++) policies.add(i == 0 || seed == 3 ? new RandomPolicy(seed * 10 + i) : null);
            currentTest = "commanderPodRandom-" + seed;
            JsonObject result = podGame(null, policies, seed, 40);
            List<String> auto = new ArrayList<>();
            int answered = 0;
            for (int i = 0; i < 4; i++) {
                ScriptPolicy p = policies.get(i);
                if (p == null) continue;
                answered += p.decisionsAnswered;
                check(p.decisionsAnswered < 4000, "seat " + (i + 1) + " finished on its own");
                synchronized (p.received()) {
                    for (JsonObject m : p.received()) {
                        if ("autoDecided".equals(ScriptPolicy.str(m, "type"))) auto.add(ScriptPolicy.str(m, "decision") + ": " + ScriptPolicy.str(m, "detail"));
                        if ("decision".equals(ScriptPolicy.str(m, "type"))) kinds.merge(ScriptPolicy.str(m, "kind"), 1, Integer::sum);
                    }
                }
                for (String other : POD_NAMES) if (!other.equals(POD_NAMES.get(i))) checkClean(p, other, "did not accept");
            }
            System.out.println("  pod random seed " + seed + ": winner=" + ScriptPolicy.str(result, "winner") + " turns=" + result.get("turns")
                    + " eliminated=" + result.get("eliminated") + " survivors=" + result.get("survivors")
                    + " bridgeDecisions=" + answered + " autoDecided=" + auto);
        }
        System.out.println("  decision kinds seen: " + kinds);
    }

    static String attacking(JsonObject msg, String card) {
        if (!msg.has("state") || !msg.getAsJsonObject("state").has("combat")) return "";
        for (JsonElement e : msg.getAsJsonObject("state").getAsJsonArray("combat")) {
            if (card.equals(ScriptPolicy.str(e.getAsJsonObject(), "name"))) return ScriptPolicy.str(e.getAsJsonObject(), "attacking");
        }
        return "";
    }

    static String commanderDamageOwner(JsonObject msg, String player, String commander) {
        JsonObject p = playerIn(msg, player);
        if (p == null) return "";
        for (JsonElement e : p.getAsJsonArray("commanderDamage")) {
            if (commander.equals(ScriptPolicy.str(e.getAsJsonObject(), "commander"))) return ScriptPolicy.str(e.getAsJsonObject(), "owner");
        }
        return "";
    }

    /** A Commander game: seat 1 = bridge player (p1), seat 2 = bridge player p2 or Forge's AI if p2 == null. */
    static JsonObject commanderGame(String state, ScriptPolicy p1, ScriptPolicy p2, String deck1, String deck2, long seed) throws Exception {
        Channel c1 = connect(p1);
        Channel c2 = p2 == null ? null : connect(p2);
        List<LiveGame.Seat> seats = List.of(new LiveGame.Seat("You", deck1, c1), new LiveGame.Seat("Opponent", deck2, c2));
        List<String> scenario = state == null ? null : Files.readAllLines(bridge.resolve("scenarios").resolve(state));
        JsonObject result = LiveGame.play(decksDir(), seats, seed, scenario, forge.game.GameType.Commander);
        Thread.sleep(300);   // let the client threads read the last messages
        save(p1, "seat1");
        if (p2 != null) save(p2, "seat2");
        return result;
    }

    /** Every Commander precon Forge ships: all cards resolve in Forge's card DB, Forge says it's a legal Commander deck. */
    static void commanderDecksResolve() throws Exception {
        for (String deck : List.of(MUTANT_MENACE, FANTASTIC_FOUR)) System.out.println("  " + DeckCheck.check(new java.io.File(deck)));
        List<String> names = LiveGame.preconNames();
        List<String> problems = new ArrayList<>();
        for (String name : names) {
            JsonObject r = DeckCheck.check(LiveGame.precon(name));
            if (r.get("cards").getAsInt() != 100 || !r.getAsJsonArray("missing").isEmpty() || !r.get("commanderProblem").isJsonNull()) {
                problems.add(r.toString());
            }
        }
        System.out.println("  " + names.size() + " precons checked, problems: " + problems);
        check(names.size() >= 184, "found Forge's precons: " + names.size());
        check(problems.isEmpty(), "every precon resolves and is legal");
        // pick by name
        check(LiveGame.precon("Mutant Menace").getName().equals("Mutant Menace [PIP] [2024].dck"), "find a precon by name");
        check(LiveGame.precon("the fantastic four").getName().equals("The Fantastic Four [MSC] [2026].dck"), "names are case-insensitive");
        boolean ambiguous = false;
        try { LiveGame.precon("PIP"); } catch (IllegalArgumentException e) { ambiguous = e.getMessage().contains("several"); }
        check(ambiguous, "an ambiguous name is refused with the matches listed");
    }

    /** Full Commander games from the start, both seats random legal moves: Mutant Menace vs The Fantastic Four. */
    static void commanderRandomGames() throws Exception {
        java.util.Map<String, Integer> kinds = new java.util.TreeMap<>();
        for (int seed = 1; seed <= 3; seed++) {
            RandomPolicy you = new RandomPolicy(seed);
            RandomPolicy opp = new RandomPolicy(seed + 100);
            currentTest = "commanderRandomGames-" + seed;
            JsonObject result = commanderGame(null, you, opp, MUTANT_MENACE, FANTASTIC_FOUR, seed);
            List<String> auto = new ArrayList<>();
            for (RandomPolicy p : List.of(you, opp)) {
                synchronized (p.received()) {
                    for (JsonObject m : p.received()) {
                        if ("autoDecided".equals(ScriptPolicy.str(m, "type"))) auto.add(ScriptPolicy.str(m, "decision") + ": " + ScriptPolicy.str(m, "detail"));
                        if ("decision".equals(ScriptPolicy.str(m, "type"))) kinds.merge(ScriptPolicy.str(m, "kind"), 1, Integer::sum);
                    }
                }
            }
            System.out.println("  commander random seed " + seed + ": winner=" + ScriptPolicy.str(result, "winner")
                    + " turns=" + result.get("turns") + " decisions=" + you.decisionsAnswered + "+" + opp.decisionsAnswered
                    + " autoDecided=" + auto);
            check(you.decisionsAnswered < 4000 && opp.decisionsAnswered < 4000, "commander game " + seed + " finished on its own");
            // Random clicks may pick a target Forge then refuses (e.g. over a "total mana value X" limit):
            // the bridge answers with an error and asks again, which is the correct behavior.
            checkClean(you, "Opponent", "did not accept");
            checkClean(opp, "You", "did not accept");
        }
        System.out.println("  decision kinds seen: " + kinds);
    }

    /**
     * Commander (Mutant Menace vs Forge's AI playing The Fantastic Four), see scenarios/commander.state:
     *   turn 1: cast The Wise Mothman from the command zone (each player gets a rad counter), Putrefy it,
     *           it goes back to the command zone, cast it again: commander tax makes it cost {2} more;
     *   turn 2: the opponent's rad counters mill nonland cards -> Mothman's trigger asks us for targets;
     *   turn 3: our rad counters mill Feral Ghoul + Glowing One (we lose 2 life), trigger again,
     *           then Mothman attacks: commander damage is tracked.
     */
    static void commanderMothman() throws Exception {
        ScriptPolicy you = policy(
                "{'kind':'priority','pick':'Cast The Wise Mothman'}",
                "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast Putrefy'}",
                "{'kind':'target','pick':'The Wise Mothman'}",
                "{'kind':'confirm','pick':'Yes'}",   // "move your commander to the command zone?"
                "{'kind':'priority','if':{'stack':'empty'},'pick':'Cast The Wise Mothman'}",
                "{'kind':'target','if':{'turn':2},'pick':'The Wise Mothman'}",
                "{'kind':'target','if':{'turn':3},'pick':'The Wise Mothman'}",
                "{'kind':'attack','pick':['The Wise Mothman']}",
                "{'concede':true,'if':{'turn':5}}");
        commanderGame("commander.state", you, null, MUTANT_MENACE, FANTASTIC_FOUR, 42);

        check(has(you, m -> isDecision(m, "mulligan") && life(m, "You") == 40 && life(m, "Opponent") == 40), "Commander: 40 life");
        check(has(you, m -> isDecision(m, "priority") && option(m, "Cast The Wise Mothman") != null
                && "Command".equals(ScriptPolicy.str(option(m, "Cast The Wise Mothman"), "zone"))), "cast Mothman from the command zone");
        check(has(you, m -> playerCounter(m, "You", "Rad") == 1 && playerCounter(m, "Opponent", "Rad") == 1),
                "Mothman entered: each player got a rad counter");
        check(has(you, m -> isDecision(m, "confirm") && ScriptPolicy.str(m, "prompt").contains("commander")),
                "asked whether the destroyed commander goes to the command zone");
        check(has(you, m -> isDecision(m, "payMana") && ScriptPolicy.str(m, "prompt").contains("{3}{U}{B}{G}")),
                "recast cost {3}{U}{B}{G}: commander tax {2}");
        check(has(you, m -> commanderInfo(m, "You", "timesCast") == 2 && commanderInfo(m, "You", "tax") == 4),
                "state shows 2 casts from the command zone (next tax 4)");
        check(has(you, m -> isDecision(m, "target") && ScriptPolicy.str(m, "prompt").contains("nonland cards are milled")),
                "rad mill -> Mothman's trigger asked us for targets");
        check(has(you, m -> life(m, "You") == 38 && graveyard(m, "You").containsAll(List.of("Feral Ghoul", "Glowing One"))),
                "our rad counters milled Feral Ghoul + Glowing One: 2 life lost");
        check(has(you, m -> creatureCounter(m, "You", "The Wise Mothman", "+1/+1") == 2), "Mothman got two +1/+1 counters");
        check(has(you, m -> commanderDamage(m, "Opponent", "The Wise Mothman") == 5 && life(m, "Opponent") == 33),
                "5 commander damage from Mothman tracked (Opponent 38 -> 33)");
        check(you.intentsLeft() == 0, "all intents used: " + you.intentsLeft());
        checkClean(you, "Opponent");
    }

    static int playerCounter(JsonObject msg, String player, String counter) {
        JsonObject p = playerIn(msg, player);
        return p == null || !p.getAsJsonObject("counters").has(counter) ? 0 : p.getAsJsonObject("counters").get(counter).getAsInt();
    }

    static int commanderInfo(JsonObject msg, String player, String field) {
        JsonObject p = playerIn(msg, player);
        if (p == null || !p.has("commanders")) return -1;
        return p.getAsJsonArray("commanders").get(0).getAsJsonObject().get(field).getAsInt();
    }

    static int commanderDamage(JsonObject msg, String player, String commander) {
        JsonObject p = playerIn(msg, player);
        if (p == null) return 0;
        for (JsonElement e : p.getAsJsonArray("commanderDamage")) {
            if (commander.equals(ScriptPolicy.str(e.getAsJsonObject(), "commander"))) return e.getAsJsonObject().get("damage").getAsInt();
        }
        return 0;
    }

    static int creatureCounter(JsonObject msg, String player, String card, String counter) {
        JsonObject p = playerIn(msg, player);
        if (p == null) return 0;
        for (JsonElement e : p.getAsJsonArray("battlefield")) {
            JsonObject c = e.getAsJsonObject();
            if (card.equals(ScriptPolicy.str(c, "name")) && c.has("counters") && c.getAsJsonObject("counters").has(counter)) {
                return c.getAsJsonObject("counters").get(counter).getAsInt();
            }
        }
        return 0;
    }

    /**
     * On the opponent's turn, after they attack: we tap Prodigal Pyromancer to kill Raging Goblin
     * (activated ability), flash in Ambush Viper, and block Hill Giant with it (deathtouch).
     */
    static void abilityAndFlashOnTheirTurn() throws Exception {
        ScriptPolicy you = policy(
                "{'kind':'priority','if':{'turn':2,'phase':'COMBAT_DECLARE_ATTACKERS','stack':'empty'},'pick':'Prodigal Pyromancer'}",
                "{'kind':'target','pick':'Raging Goblin'}",
                "{'kind':'priority','if':{'turn':2,'phase':'COMBAT_DECLARE_ATTACKERS','stack':'empty'},'pick':'Cast Ambush Viper'}",
                "{'kind':'block','pick':['Ambush Viper']}",
                "{'concede':true,'if':{'turn':3}}");
        ScriptPolicy opp = policy(
                "{'kind':'attack','if':{'turn':2},'pick':['Raging Goblin','Hill Giant']}");
        game("abilities.state", you, opp);

        check(has(you, m -> isDecision(m, "priority") && optionLabel(m, "Activate")
                && "Opponent".equals(ScriptPolicy.str(m.getAsJsonObject("state"), "activePlayer"))),
                "we could activate an ability on the opponent's turn");
        check(has(you, m -> graveyard(m, "Opponent").contains("Raging Goblin")), "Pyromancer killed Raging Goblin");
        check(has(you, m -> graveyard(m, "Opponent").contains("Hill Giant")), "flashed-in deathtouch Viper killed Hill Giant");
        check(has(you, m -> life(m, "You") == 20 && graveyard(m, "Opponent").contains("Hill Giant")), "we took no damage");
        check(you.intentsLeft() == 0 && opp.intentsLeft() == 0, "all intents used: " + you.intentsLeft() + "/" + opp.intentsLeft());
        check(!has(you, m -> isDecision(m, "priority") && ScriptPolicy.str(m.getAsJsonObject("state"), "phase").equals("UPKEEP")),
                "no priority questions in upkeep (auto-pass default)");
        checkClean(you, "Opponent");
        checkClean(opp, "You");
    }

    /**
     * Whole games with the real decks, both seats picking RANDOM legal options. Checks the game
     * always finishes (no hangs), nobody sends an illegal answer, and hidden info stays hidden.
     */
    static void randomGames() throws Exception {
        for (int seed = 1; seed <= 5; seed++) {
            RandomPolicy you = new RandomPolicy(seed);
            RandomPolicy opp = new RandomPolicy(seed + 100);
            currentTest = "randomGames-" + seed;
            JsonObject result = gameSeeded(null, you, opp, seed);
            int auto = 0;
            synchronized (you.received()) {
                for (JsonObject m : you.received()) if ("autoDecided".equals(ScriptPolicy.str(m, "type"))) auto++;
            }
            System.out.println("  random game seed " + seed + ": winner=" + ScriptPolicy.str(result, "winner")
                    + " turns=" + result.get("turns") + " decisions=" + you.decisionsAnswered + "+" + opp.decisionsAnswered
                    + " autoDecided(seat1)=" + auto);
            check(you.decisionsAnswered < 4000 && opp.decisionsAnswered < 4000, "game " + seed + " finished on its own");
            checkClean(you, "Opponent");
            checkClean(opp, "You");
            checkNoLeak(you, "Opponent", "mono-red.dck");
            checkNoLeak(opp, "You", "mono-green.dck");
        }
        // Random play from the rules tables too: damage splits, scry/surveil, X, kicker, planeswalkers.
        for (String table : List.of("damage.state", "library.state", "mana.state", "spells.state", "choices.state")) {
            for (int seed = 1; seed <= 3; seed++) {
                RandomPolicy you = new RandomPolicy(seed);
                RandomPolicy opp = new RandomPolicy(seed + 100);
                currentTest = "randomGames-" + table.replace(".state", "") + "-" + seed;
                JsonObject result = gameSeeded(table, you, opp, seed);
                List<String> auto = new ArrayList<>();
                for (RandomPolicy p : List.of(you, opp)) {
                    synchronized (p.received()) {
                        for (JsonObject m : p.received()) {
                            if ("autoDecided".equals(ScriptPolicy.str(m, "type"))) auto.add(ScriptPolicy.str(m, "decision"));
                        }
                    }
                }
                System.out.println("  random " + table + " seed " + seed + ": winner=" + ScriptPolicy.str(result, "winner")
                        + " decisions=" + you.decisionsAnswered + "+" + opp.decisionsAnswered + " autoDecided=" + auto);
                check(you.decisionsAnswered < 4000 && opp.decisionsAnswered < 4000, table + " " + seed + " finished on its own");
                checkClean(you, "Opponent");
                checkClean(opp, "You");
            }
        }
    }

    /**
     * Hidden-info audit: the two decks share no card names, so a name from the opponent's deck may
     * only reach this player after it has been public (on the battlefield, graveyard, exile or stack).
     */
    static void checkNoLeak(ScriptPolicy p, String opponent, String opponentDeck) throws Exception {
        List<String> names = new ArrayList<>();
        for (String line : Files.readAllLines(Path.of(decksDir(), opponentDeck))) {
            if (line.matches("^\\d+ .*")) names.add(line.substring(line.indexOf(' ') + 1).trim());
        }
        check(names.size() == 10, "read the 10 card names of " + opponentDeck + ": " + names);
        java.util.Set<String> seenPublic = new java.util.HashSet<>();
        // R15 coordinator: since "one state per batch" (R15 wire) an update can arrive without a state; the state that
        // shows what became public follows in the same batch. Such messages are judged against that next state.
        List<String> waiting = new ArrayList<>();
        synchronized (p.received()) {
            for (JsonObject m : p.received()) {
                StringBuilder pub = new StringBuilder();
                JsonObject opp = playerIn(m, opponent);
                String text = m.toString();
                if (opp == null && "update".equals(ScriptPolicy.str(m, "type")) && !m.has("state")) {
                    waiting.add(text);
                    continue;
                }
                if (opp != null) {
                    pub.append(opp.get("battlefield")).append(opp.get("graveyard")).append(opp.get("exile"));
                    pub.append(m.getAsJsonObject("state").get("stack"));
                }
                for (String n : names) if (pub.indexOf(n) >= 0) seenPublic.add(n);
                waiting.add(text);
                for (String t : waiting) {
                    for (String n : names) {
                        check(!t.contains(n) || seenPublic.contains(n), "hidden card '" + n + "' leaked: " + t);
                    }
                }
                waiting.clear();
            }
        }
        for (String t : waiting) {
            for (String n : names) check(!t.contains(n) || seenPublic.contains(n), "hidden card '" + n + "' leaked: " + t);
        }
    }

    /** The step-1 check (was bridge/test.sh, Python) in Java: AI vs AI, one JSON snapshot per turn + gameOver. */
    static void snapshotGame() throws Exception {
        Path out = bridge.resolve("out").resolve("snapshotGame.jsonl");
        Files.deleteIfExists(out);
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        ProcessBuilder pb = new ProcessBuilder(java, "-cp", System.getProperty("java.class.path"),
                "mtgar.bridge.SnapshotGame", decksDir(), "mono-green.dck", "mono-red.dck", "42", out.toString());
        pb.redirectErrorStream(true).redirectOutput(bridge.resolve("out").resolve("snapshotGame-forge.log").toFile());
        check(atMost(600, pb.start()).waitFor() == 0, "SnapshotGame exited cleanly");
        List<JsonObject> lines = new ArrayList<>();
        for (String l : Files.readAllLines(out)) if (!l.isBlank()) lines.add(JsonParser.parseString(l).getAsJsonObject());
        int turn = 0;
        for (JsonObject snap : lines) {
            check(snap.getAsJsonArray("players").size() == 2, "2 players in every snapshot");
            for (JsonElement e : snap.getAsJsonArray("players")) {
                JsonObject pl = e.getAsJsonObject();
                check(pl.get("handSize").getAsInt() == pl.getAsJsonArray("hand").size(), "handSize matches hand");
            }
            if ("turnStart".equals(ScriptPolicy.str(snap, "type"))) check(snap.get("turn").getAsInt() == ++turn, "turns 1,2,3...");
        }
        JsonObject end = lines.get(lines.size() - 1);
        check(turn > 0, "at least one turn snapshot");
        check("gameOver".equals(ScriptPolicy.str(end, "type")), "last line is gameOver");
        check(end.get("draw").getAsBoolean() || end.has("winner"), "winner or draw");
        System.out.println("  " + turn + " turn snapshots, winner = " + ScriptPolicy.str(end, "winner"));
    }

    // ------------------------------------------------------------------ helpers

    static boolean stackHas(JsonObject msg, String text) {
        if (!msg.has("state")) return false;
        for (JsonElement e : msg.getAsJsonObject("state").getAsJsonArray("stack")) {
            if (e.toString().contains(text)) return true;
        }
        return false;
    }

    /** Run one game: seat 1 "You" (bridge, policy p1), seat 2 "Opponent" (bridge with p2, or AI if p2 == null). */
    static JsonObject game(String state, ScriptPolicy p1, ScriptPolicy p2) throws Exception {
        return gameSeeded(state, p1, p2, 42);
    }

    /** "memory" = in-process channel; "ws" = real WebSocket server + clients on localhost. */
    static String transport = "memory";

    static ScriptPolicy lastPolicy;

    static JsonObject gameSeeded(String state, ScriptPolicy p1, ScriptPolicy p2, long seed) throws Exception {
        lastPolicy = p1;
        Channel c1, c2 = null;
        WebSocketServer server = null;
        if (transport.equals("ws")) {
            int port;
            try (java.net.ServerSocket free = new java.net.ServerSocket(0)) { port = free.getLocalPort(); }
            server = new WebSocketServer("127.0.0.1", port);
            c1 = server.seat(1, "You");
            if (p2 != null) c2 = server.seat(2, "Opponent");
            server.start();
            String url = "ws://127.0.0.1:" + port + "/";
            runClient(wsClient(url, 1), p1);
            if (p2 != null) runClient(wsClient(url, 2), p2);
            // R14 engine: never hang the whole suite when a test client's connection was reset under load
            WebSocketServer srv = server;
            Thread wait = new Thread(() -> { try { srv.awaitAllSeats(); } catch (InterruptedException e) { /* timed out */ } }, "await-seats");
            wait.setDaemon(true);
            wait.start();
            wait.join(30000);
            if (wait.isAlive()) { wait.interrupt(); server.stop(); throw new IllegalStateException("a test client could not join its seat within 30 s (connection reset?)"); }
        } else {
            c1 = connect(p1);
            if (p2 != null) c2 = connect(p2);
        }
        List<LiveGame.Seat> seats = new ArrayList<>();
        seats.add(new LiveGame.Seat("You", "mono-green.dck", c1));
        seats.add(new LiveGame.Seat("Opponent", "mono-red.dck", c2));
        List<String> scenario = state == null ? null : Files.readAllLines(bridge.resolve("scenarios").resolve(state));
        JsonObject result;
        try {
            result = LiveGame.play(decksDir(), seats, seed, scenario);
        } finally {
            if (server != null) server.stop();
        }
        Thread.sleep(300);   // let the client threads read the last messages
        save(p1, "seat1");
        if (p2 != null) save(p2, "seat2");
        return result;
    }

    /** R14 engine: a WebSocket test client, retried a few times (a connect can fail under heavy load). */
    static Channel wsClient(String url, int seat) throws Exception {
        RuntimeException last = null;
        for (int i = 0; i < 5; i++) {
            try {
                return new WebSocketClientChannel(url, seat);
            } catch (RuntimeException e) {
                last = e;
                Thread.sleep(300);
            }
        }
        throw last;
    }

    static String decksDir() {
        return bridge.resolveSibling("engine").resolve("decks").toString();
    }

    static volatile String currentTest = "test";
    static volatile boolean suiteDone;

    /** Save what a client received to bridge/out/<test>-<seat>.jsonl so a human can read it. */
    static void save(ScriptPolicy p, String seat) throws Exception {
        StringBuilder sb = new StringBuilder();
        synchronized (p.received()) {
            for (JsonObject m : p.received()) sb.append(m).append('\n');
        }
        Files.writeString(bridge.resolve("out").resolve(currentTest + "-" + seat + ".jsonl"), sb);
    }

    /** An in-memory connection with a background client answering from the policy. */
    static Channel connect(ScriptPolicy policy) {
        QueueChannel[] pair = QueueChannel.pair();
        runClient(pair[1], policy);
        return pair[0];
    }

    /** The next message for a test that reads on its own thread, or null once the connection is closed. Two minutes of silence fail the test: a lost connection isn't always reported. */
    static JsonObject heard(Channel c) {
        JsonObject[] got = { null };
        Thread t = new Thread(() -> got[0] = c.receive(), "heard");
        t.setDaemon(true);
        t.start();
        try { t.join(120_000); } catch (InterruptedException e) { throw new AssertionError("interrupted while reading"); }
        if (!t.isAlive()) return got[0];
        t.interrupt();
        throw new AssertionError("nothing came over this connection for two minutes: it was lost, or the game stands still");
    }

    /** Background "client" thread: read a message, let the policy answer, repeat until game over. */
    static void runClient(Channel client, ScriptPolicy policy) {
        Thread t = new Thread(() -> {
            JsonObject msg;
            while ((msg = client.receive()) != null) {
                JsonObject reply = policy.onMessage(msg);
                if (reply != null) client.send(reply);
                if ("gameOver".equals(ScriptPolicy.str(msg, "type"))) break;
            }
        }, "test-client");
        t.setDaemon(true);
        t.start();
    }

    static ScriptPolicy policy(String... intents) {
        List<JsonObject> list = new ArrayList<>();
        for (String s : intents) list.add(JsonParser.parseString(s.replace('\'', '"')).getAsJsonObject());
        return new ScriptPolicy(list);
    }

    static boolean has(ScriptPolicy p, Predicate<JsonObject> test) {
        synchronized (p.received()) {
            for (JsonObject m : p.received()) if (test.test(m)) return true;
        }
        return false;
    }

    static int count(ScriptPolicy p, Predicate<JsonObject> test) {
        int n = 0;
        synchronized (p.received()) {
            for (JsonObject m : p.received()) if (test.test(m)) n++;
        }
        return n;
    }

    /** Untapped Mountains/Forests/... (cards named like basic lands) a player controls (-1 if no state). */
    static int untappedLands(JsonObject msg, String player) {
        JsonObject p = playerIn(msg, player);
        if (p == null) return -1;
        int n = 0;
        for (JsonElement e : p.getAsJsonArray("battlefield")) {
            JsonObject c = e.getAsJsonObject();
            String name = ScriptPolicy.str(c, "name");
            if (List.of("Plains", "Island", "Swamp", "Mountain", "Forest").contains(name)
                    && !(c.has("tapped") && c.get("tapped").getAsBoolean())) n++;
        }
        return n;
    }

    static boolean isDecision(JsonObject m, String kind) {
        return "decision".equals(ScriptPolicy.str(m, "type")) && kind.equals(ScriptPolicy.str(m, "kind"));
    }

    static boolean optionLabel(JsonObject decision, String text) {
        for (JsonElement e : decision.getAsJsonArray("options")) {
            if (ScriptPolicy.str(e.getAsJsonObject(), "label").contains(text)) return true;
        }
        return false;
    }

    static JsonObject playerIn(JsonObject msg, String name) {
        if (!msg.has("state")) return null;
        for (JsonElement e : msg.getAsJsonObject("state").getAsJsonArray("players")) {
            if (ScriptPolicy.str(e.getAsJsonObject(), "name").equals(name)) return e.getAsJsonObject();
        }
        return null;
    }

    static List<String> creatures(JsonObject msg, String player) {
        List<String> names = new ArrayList<>();
        JsonObject p = playerIn(msg, player);
        if (p == null) return names;
        for (JsonElement e : p.getAsJsonArray("battlefield")) {
            if (e.getAsJsonObject().has("power")) names.add(ScriptPolicy.str(e.getAsJsonObject(), "name"));
        }
        return names;
    }

    /** Loyalty of a planeswalker on the battlefield (-1 if not found). */
    static int loyalty(JsonObject msg, String name) {
        if (!msg.has("state")) return -1;
        for (JsonElement p : msg.getAsJsonObject("state").getAsJsonArray("players")) {
            for (JsonElement c : p.getAsJsonObject().getAsJsonArray("battlefield")) {
                JsonObject card = c.getAsJsonObject();
                if (name.equals(ScriptPolicy.str(card, "name")) && card.has("loyalty")) return card.get("loyalty").getAsInt();
            }
        }
        return -1;
    }

    /** Floating mana as letters, e.g. "GG" ("" when empty). */
    static String manaPool(JsonObject msg, String player) {
        JsonObject p = playerIn(msg, player);
        StringBuilder sb = new StringBuilder();
        if (p == null || !p.has("manaPool")) return "";
        for (String color : p.getAsJsonObject("manaPool").keySet()) {
            sb.append(color.repeat(p.getAsJsonObject("manaPool").get(color).getAsInt()));
        }
        return sb.toString();
    }

    /** The option whose label contains text (null if none). */
    static JsonObject option(JsonObject decision, String text) {
        for (JsonElement e : decision.getAsJsonArray("options")) {
            if (ScriptPolicy.str(e.getAsJsonObject(), "label").contains(text)) return e.getAsJsonObject();
        }
        return null;
    }

    static List<String> hand(JsonObject msg, String player) {
        List<String> names = new ArrayList<>();
        JsonObject p = playerIn(msg, player);
        if (p == null || !p.has("hand")) return names;
        for (JsonElement e : p.getAsJsonArray("hand")) names.add(ScriptPolicy.str(e.getAsJsonObject(), "name"));
        return names;
    }

    static List<String> graveyard(JsonObject msg, String player) {
        List<String> names = new ArrayList<>();
        JsonObject p = playerIn(msg, player);
        if (p == null) return names;
        for (JsonElement e : p.getAsJsonArray("graveyard")) names.add(ScriptPolicy.str(e.getAsJsonObject(), "name"));
        return names;
    }

    static int life(JsonObject msg, String player) {
        JsonObject p = playerIn(msg, player);
        return p == null ? -999 : p.get("life").getAsInt();
    }

    /** No protocol errors, and hidden info stayed hidden in everything this client received. */
    static void checkClean(ScriptPolicy p, String opponent) {
        checkClean(p, opponent, null);
    }

    /** Same, but error messages containing expectedError are allowed (a test that sends a bad move on purpose). */
    static void checkClean(ScriptPolicy p, String opponent, String expectedError) {
        synchronized (p.received()) {
            for (JsonObject m : p.received()) {
                boolean expected = expectedError != null
                        && java.util.regex.Pattern.compile(expectedError).matcher(ScriptPolicy.str(m, "error")).find();
                check(!"error".equals(ScriptPolicy.str(m, "type")) || expected, "no error messages, got " + m);
                JsonObject opp = playerIn(m, opponent);
                if (opp != null) check(!opp.has("hand"), "opponent's hand must be hidden");
                if (m.has("state")) {
                    for (JsonElement e : m.getAsJsonObject("state").getAsJsonArray("players")) {
                        check(!e.getAsJsonObject().has("library"), "library contents must be hidden");
                    }
                }
            }
        }
    }

    static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
