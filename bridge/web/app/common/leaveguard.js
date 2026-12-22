// Proliferate: ask before the window closes while a game is running (0.3.3, player report: one stray click and the game was
// gone, because the server ends about 20 seconds after its window closes). Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
// The browser's own "Leave?" question. Never on the end screen, with no game running, once you are out of the game, on a
// reload (the game comes back by itself), or while Proliferate itself restarts or installs an update (allowLeave).
import { api } from './api.js';

let live = false, allowed = 0, timer = 0;
/** The app is closing or reloading the window itself: no question from now on (or for ms). */
export function allowLeave(ms = Infinity) { allowed = Date.now() + ms; }

/** True when closing the window now would end a game you are in (or watching). */
export function leaveAsks() {
  return live && Date.now() >= allowed && !document.querySelector('.tw-over:not([hidden])');
}

async function look() {
  clearTimeout(timer);
  const s = await api.gameStatus().catch(() => null);
  live = !!(s && s.running && s.status !== 'over' && !(s.you && s.you.out && !s.watch));
  timer = setTimeout(look, live || document.documentElement.classList.contains('in-game') ? 5000 : 30000);
}

export function startLeaveGuard() {
  // the phone app's window is not the server's, and a page opened from another device does not end the game by closing
  if (document.documentElement.classList.contains('android') || !/^(localhost|127\.0\.0\.1|\[::1\])$/.test(location.hostname)) return;
  look();
  // a game was opened or left: look again now, and once more when it has really started
  const inGame = () => document.documentElement.classList.contains('in-game');
  let was = inGame();
  new MutationObserver(() => { if (inGame() === was) return; was = !was; look(); setTimeout(look, 2500); }).observe(document.documentElement, { attributes: true, attributeFilter: ['class'] });
  addEventListener('keydown', e => { if (e.key === 'F5' || ((e.ctrlKey || e.metaKey) && /^r$/i.test(e.key))) allowLeave(2000); }, { capture: true });
  addEventListener('beforeunload', e => { if (leaveAsks()) { e.preventDefault(); e.returnValue = ''; } });
}
