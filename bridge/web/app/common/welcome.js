// Proliferate: "New here? Watch a quick walkthrough" (2026-12-20 owner). Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
//
// A small prompt that points new players at the short how-to video on the Proliferate YouTube channel
// (common/store.js WALKTHROUGH_URL). Rules it keeps:
//   - One prompt per launch at most, shared with the first-run tour question (common/tour.js): the launch that asks
//     about the tour (its question carries a "Prefer a video?" link instead) never shows this one, and neither does a
//     launch where Home shows the support line (common/supportnudge.js).
//   - Never over a game, the tour or another dialog; never on a --quiet test server or in an automated browser (the
//     same rules as the tour, and "?walkthrough=1" lifts them for checking it on a quiet server).
//   - Watch opens the link in the browser only because the person clicked it (shell.js openExternal). Nothing is
//     counted or sent anywhere; the state is local (localStorage "app.walkthrough", mirrored to the profile's prefs.json
//     by common/prefsync.js like every other app.* key).
//   - It stops for good after "Don't show this again", after Watch (here, on Home, About & Help or the tour question),
//     or after it has been shown RULES.maxShows times, so it never turns into a nag.
import { api } from './api.js';
import { dialog } from './ui.js';
import { gameMounted } from './game.js';
import { WALKTHROUGH_URL, YOUTUBE_CHANNEL_URL } from './store.js';

const KEY = 'app.walkthrough';
const ASKED = 'stackwise.promptShown';   // sessionStorage: this launch already showed its one prompt (tour or this)
export const RULES = Object.freeze({ maxShows: 5 });
const sleep = ms => new Promise(r => setTimeout(r, ms));

function load() {
  try { return Object.assign({ off: false, watched: false, shown: 0 }, JSON.parse(localStorage.getItem(KEY) || '{}')); }
  catch { return { off: false, watched: false, shown: 0 }; }
}
function save(s) { try { localStorage.setItem(KEY, JSON.stringify(s)); } catch { /* storage blocked */ } }

/** The walkthrough link was clicked anywhere in the app: no more prompts. */
export function markWatched() { const s = load(); s.watched = true; save(s); }
/** True once the prompt will never show again (watched, "Don't show this again", or shown often enough). */
export function promptRetired(s = load()) { return s.off || s.watched || s.shown >= RULES.maxShows; }
/** Called by the tour just before it asks its question: that is this launch's one prompt. */
export function claimLaunchPrompt(what) { try { sessionStorage.setItem(ASKED, what); } catch { /* blocked */ } }
const launchPromptTaken = () => { try { return !!sessionStorage.getItem(ASKED); } catch { return true; } };
const tourStillToAsk = () => { try { return !localStorage.getItem('app.tourSeen'); } catch { return true; } };

const calm = () => !gameMounted() && !/^#\/?game/.test(location.hash) && !document.querySelector('dialog[open]')
  && !document.documentElement.hasAttribute('data-tour') && !document.documentElement.classList.contains('in-game')
  && document.visibilityState === 'visible';

async function maybeAsk() {
  const force = new URLSearchParams(location.search).get('walkthrough');
  if (force === '0') return;
  // the first launch belongs to the tour question (it has its own video link); this one comes from the next launch on
  const tourFirst = tourStillToAsk();
  if (promptRetired() || launchPromptTaken() || (tourFirst && force !== '1')) return;
  if (force !== '1') {
    if (navigator.webdriver) return;
    let st = null;
    try { st = await api.status(); } catch { return; }
    if (!st || st.quiet) return;
  }
  await sleep(1500);   // after the first screen, and after the tour has had its chance to claim the launch
  for (let i = 0; i < 1800 && !calm(); i++) await sleep(1000);
  if (!calm() || promptRetired() || launchPromptTaken()) return;
  if (document.querySelector('.support-banner')) return;   // Home is showing the support line: one thing at a time
  claimLaunchPrompt('walkthrough');
  const s = load(); s.shown += 1; save(s);
  let box = null;
  const r = await dialog({
    title: 'New here?',
    body: `<p>Watch a quick walkthrough: a game, the Deck Lab and Test vs AI in about three minutes.</p>
      <p class="small dim">Opens ${WALKTHROUGH_URL === YOUTUBE_CHANNEL_URL ? 'the Proliferate YouTube channel' : 'the video on YouTube'} in your browser.</p>
      <label class="small walkthrough-off" style="display:inline-flex;gap:8px;align-items:center;margin-top:6px;cursor:pointer">
        <input type="checkbox" data-walkthrough-off> Don't show this again</label>`,
    buttons: [{ label: 'Not now', value: false }, { label: 'Watch', value: true, kind: 'primary' }],
    onOpen: d => {
      d.classList.add('walkthrough-ask');
      box = d.querySelector('[data-walkthrough-off]');
      const p = d.querySelector('[data-primary]');
      if (p) p.focus();   // not the checkbox (the dialog focuses the first field)
    },
  });
  const after = load();
  if (box && box.checked) after.off = true;
  if (r && r.value) { after.watched = true; window.open(WALKTHROUGH_URL, '_blank', 'noopener'); }
  save(after);
}

/** Called once by the shell (shell.js). */
export function initWelcome() {
  // any walkthrough link or button in the app (Home card, About & Help, the tour question) retires the prompt
  document.addEventListener('click', e => {
    if (e.target instanceof Element && e.target.closest('[data-walkthrough]')) markWatched();
  }, true);
  maybeAsk().catch(e => console.warn('walkthrough', e));
}
