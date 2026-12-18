// Proliferate: when (and when not) to mention tipping. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
//
// Owner's rules (R10): never during play; only for people who clearly use the app; only at good moments (after a
// win, or a games milestone); never nag. Concretely:
//   - nothing at all if the support message is switched off in Settings, or no donation link is set
//   - "I already support it" (or the Support page's switch) = never again (honour system: tips are not tracked)
//   - first time only after 5 finished games (Home: also 10 launches); then at most once every 7 days
//   - 2026-12-17: 3 finished Test vs AI runs count like the 5 games for the Home line (a deck tester who never plays a
//     game by hand uses the app just as much, and never saw anything)
//   - x once  = "hide for now": quiet for 30 days AND 15 more games (whichever comes later)
//   - x twice = gone for good (the Support item in the menu always stays)
//   - clicking "Support it" = quiet for 120 days (no pestering someone who may just have tipped)
//   - the Home line shows for at most 3 launches per appearance, then retires on its own (not counted as a dismissal)
// Old flags from before these rules ("hide for good" on the old banner / game-over line) are honoured as gone for good.
// The state lives in localStorage "stackwise.supportNudge" (mirrored to Documents\Proliferate\prefs.json by prefsync).
import { loadAppSettings, linkIsSet, KOFI_PLACEHOLDER, sessionCount, bannerDismissed } from './store.js';

const KEY = 'stackwise.supportNudge';
const DAY = 86400000;
export const RULES = Object.freeze({
  firstGames: 5, firstTests: 3, firstLaunches: 10, cooldownDays: 7, homeLaunches: 3,
  snoozeDays: 30, snoozeGames: 15, afterClickDays: 120, maxDismissals: 2,
  milestones: [25, 50, 100, 250, 500, 1000],
});
const DEFAULTS = { games: 0, tests: 0, wins: 0, dismissals: 0, supported: false, snoozeUntil: 0, snoozeGames: 0, lastShown: 0,
  homeFrom: 0, homeTo: 0, clickedAt: 0, counted: [] };

function load() {
  let s;
  try { s = Object.assign({}, DEFAULTS, JSON.parse(localStorage.getItem(KEY) || '{}')); } catch { s = { ...DEFAULTS }; }
  if (!s.migrated) {   // the old one-shot flags said "gone for good": keep that promise
    try { if (bannerDismissed() || localStorage.getItem('stackwise.supportNoteOff')) s.dismissals = RULES.maxDismissals; } catch { /* none */ }
    try { s.wins = Math.max(s.wins, parseInt(localStorage.getItem('stackwise.winsSeen') || '0', 10) || 0); } catch { /* none */ }
    s.migrated = true;
    save(s);
  }
  return s;
}
function save(s) { try { localStorage.setItem(KEY, JSON.stringify(s)); } catch { /* private mode */ } }

function link() {
  const a = loadAppSettings();
  return a.showSupportBanner !== false && linkIsSet(a.donateUrl, KOFI_PLACEHOLDER) ? a.donateUrl : null;
}
/** Silenced for now or for good? */
function quiet(s, now = Date.now()) {
  return !link() || s.supported || s.dismissals >= RULES.maxDismissals || now < s.snoozeUntil || s.games < s.snoozeGames;
}
const cooledDown = (s, now) => now - s.lastShown >= RULES.cooldownDays * DAY;

export const isSupporter = () => load().supported;
export const donateLink = () => link();
/** x label: the first one only snoozes, the second one is for good. */
export const dismissLabel = () => (load().dismissals >= RULES.maxDismissals - 1 ? 'Hide this for good' : 'Hide for now');

/**
 * A finished game (call once per game over; repeats of the same game are ignored). Practice games don't count.
 * Returns {show, milestone, n} for the game-over card.
 */
export function gameOver({ id, won, practice }) {
  const s = load(), now = Date.now();
  if (practice) return { show: false };
  if (id && s.counted.includes(id)) return { show: false };
  if (id) { s.counted.push(id); s.counted = s.counted.slice(-20); }
  s.games += 1; if (won) s.wins += 1;
  const milestone = RULES.milestones.includes(s.games);
  const show = !quiet(s, now) && cooledDown(s, now) && s.games >= RULES.firstGames && (won || milestone);
  if (show) s.lastShown = now;
  save(s);
  return { show, milestone, n: s.games };
}

/** Should Home show its line on this launch? Opens a window of up to 3 launches when it is time. */
export function homeShouldShow() {
  const s = load(), now = Date.now(), launch = sessionCount();
  if (quiet(s, now)) return false;
  if (s.homeTo && launch >= s.homeFrom && launch < s.homeTo) return true;   // still inside this appearance's window
  const regular = s.games >= RULES.firstGames || (s.tests || 0) >= RULES.firstTests;
  if (launch < RULES.firstLaunches || !regular || !cooledDown(s, now)) return false;
  s.homeFrom = launch; s.homeTo = launch + RULES.homeLaunches; s.lastShown = now;
  save(s);
  return true;
}

/** A finished Test vs AI run (not a house-rules or cancelled one): counts toward "uses the app" for the Home line. Never shows anything itself. */
export function testFinished(id) {
  const s = load();
  const key = 'test:' + id;
  if (id && s.counted.includes(key)) return;
  if (id) { s.counted.push(key); s.counted = s.counted.slice(-20); }
  s.tests = (s.tests || 0) + 1;
  save(s);
}

/** x: the first time quiet for a while, the second time for good. Returns a short message for a toast. */
export function dismiss() {
  const s = load(), now = Date.now();
  s.dismissals += 1; s.homeFrom = s.homeTo = 0;
  const forGood = s.dismissals >= RULES.maxDismissals;
  if (!forGood) { s.snoozeUntil = now + RULES.snoozeDays * DAY; s.snoozeGames = s.games + RULES.snoozeGames; }
  save(s);
  return forGood ? "Got it — you won't see this again. The Support page stays in the menu if you ever want it."
    : 'Hidden for now.';
}
/** "Support it" was clicked (they may have tipped): quiet for a long while. */
export function clicked() {
  const s = load(), now = Date.now();
  s.clickedAt = now; s.snoozeUntil = Math.max(s.snoozeUntil, now + RULES.afterClickDays * DAY); s.homeFrom = s.homeTo = 0;
  save(s);
}
/**
 * R15 screens-settings: Settings' "Show the small support banner on Home" switched on again. Its text promises that
 * this brings back a dismissed line, but the x / x-twice state lived here and stayed: clear the dismissals and the
 * snooze (and the weekly cooldown), so the usual first-time rules apply again. "I already support it" is kept (the
 * Support page has its own switch for that).
 */
export function reenable() {
  const s = load();
  s.dismissals = 0; s.snoozeUntil = 0; s.snoozeGames = 0; s.lastShown = 0; s.homeFrom = s.homeTo = 0;
  save(s);
}
/** "I already support it": never ask again (false = undo, from the Support page). */
export function markSupporter(on = true) {
  const s = load();
  s.supported = !!on; s.homeFrom = s.homeTo = 0;
  save(s);
}
