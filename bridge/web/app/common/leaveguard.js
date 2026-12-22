// Proliferate: ask before the window closes while a game is running (0.3.3, player report: one stray click and the game was
// gone, because the server ends about 20 seconds after its window closes). Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
// The browser's own "Leave?" question. Never on the end screen, with no game running, once you are out of the game, on a
// reload (the game comes back by itself), or while Proliferate itself restarts or installs an update (allowLeave).
// 0.3.3: also while a Deck Lab test or a tournament runs: closing the window ends those too. Not once the run is over.
import { api, get, onAnswer } from './api.js';
import { jobEnds } from './updates.js';

let live = false, allowed = 0, timer = 0;
/** The app is closing or reloading the window itself: no question from now on (or for ms). */
export function allowLeave(ms = Infinity) { allowed = Date.now() + ms; }

/** True when closing the window now would end a game you are in (or watching). */
export function leaveAsks() {
  return Date.now() >= allowed && (live && !document.querySelector('.tw-over:not([hidden])') || Object.values(jobs).some(j => j.on));
}

// a test, a tournament: every answer about them counts, also the ones their own screens ask for
const jobs = { '/api/status': { on: false, missed: 0 }, '/api/tournament/status': { on: false, missed: 0 } };
const STARTS = ['/api/run', '/api/tournament/start'];
function heard(path, s) {
  if (jobs[path]) jobs[path] = { on: !!jobEnds(path, s), missed: 0 };
  else if (STARTS.includes(path) && s && s.ok !== false && !s.error) look();
}
const askJob = path => get(path).catch(() => { if (++jobs[path].missed > 2) jobs[path].on = false; });

let missed = 0;
async function look() {
  clearTimeout(timer);
  const [s] = await Promise.all([api.gameStatus().catch(() => null), ...Object.keys(jobs).map(askJob)]);
  clearTimeout(timer);   // (a second look meanwhile: never two loops)
  // 0.3.3: one missed answer is not the end of the game: the question stays until three in a row did not come
  missed = s ? 0 : missed + 1;
  if (s || missed > 2) live = !!(s && s.running && s.status !== 'over' && !(s.you && s.you.out && !s.watch));
  timer = setTimeout(look, missed > 2 ? 30000 : live || Object.values(jobs).some(j => j.on) || document.documentElement.classList.contains('in-game') ? 5000 : 30000);
}

export function startLeaveGuard() {
  // the phone app's window is not the server's, and a page opened from another device does not end the game by closing
  if (document.documentElement.classList.contains('android') || !/^(localhost|127\.0\.0\.1|\[::1\])$/.test(location.hostname)) return;
  onAnswer(heard);
  look();
  // a game was opened or left: look again now, and once more when it has really started
  const inGame = () => document.documentElement.classList.contains('in-game');
  let was = inGame();
  new MutationObserver(() => { if (inGame() === was) return; was = !was; look(); setTimeout(look, 2500); }).observe(document.documentElement, { attributes: true, attributeFilter: ['class'] });
  addEventListener('keydown', e => { if (e.key === 'F5' || ((e.ctrlKey || e.metaKey) && /^r$/i.test(e.key))) allowLeave(2000); }, { capture: true });
  addEventListener('beforeunload', e => { if (leaveAsks()) { e.preventDefault(); e.returnValue = ''; } });
}
