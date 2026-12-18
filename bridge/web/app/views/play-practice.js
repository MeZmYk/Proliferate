// R10 goldfish: "Practice (goldfish)" in the Play setup. Your deck against a dummy that does nothing (keeps its hand,
// never casts, blocks or attacks, 999 life) with the sandbox tools at the table. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
import { h, esc } from '../common/ui.js';
import { loadLobby } from '../common/store.js';

const DUMMY_SVG = '<svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><circle cx="12" cy="12" r="8"/><circle cx="12" cy="12" r="4"/><circle cx="12" cy="12" r=".6"/></svg>';

/**
 * Adds a "Practice" choice next to the Rivals count (1 2 3 · Practice) and, while it is on, shows the dummy instead of
 * the rival editors. st.practice is saved with the lobby. Returns {on(), apply(body), summary(node)}.
 */
export function mountPractice(view, st, { persist, summary, params = {} } = {}) {
  const $ = s => view.querySelector(s);
  if (params.practice === '1' || params.practice === 'true') st.practice = true;
  if (st.practice === undefined) st.practice = !!(loadLobby() || {}).practice;   // saved with the lobby
  st.practice = !!st.practice;
  const seg = $('[aria-label="Number of rivals"]');
  const btn = h('<button type="button" data-practice title="Practice (goldfish): your deck against a dummy that does nothing, with sandbox tools (add cards, draw, set life, extra turns…). Never counts in your records.">Practice</button>');
  if (seg) seg.append(btn);
  const oppsPanel = $('#opps')?.closest('section');
  const note = h(`<div class="notice tw-practice-note" hidden><span style="color:var(--accent)">${DUMMY_SVG}</span><div><b>Practice (goldfish)</b><br>
    <span class="small dim">One dummy seat that keeps its hand, never casts, never blocks or attacks, and starts at 999 life so you can count your damage.
    At the table, the Practice tools add any card, draw, set life, untap, add mana, give extra turns, mulligan, peek and reset.
    Practice games never count in your win–loss records.</span></div></div>`);
  if (oppsPanel) oppsPanel.append(note);

  function draw() {
    btn.setAttribute('aria-pressed', String(st.practice));
    // 2026-12-18 QA m1: leaving Practice presses the rival count again (clicking 3 after Practice left none pressed)
    (seg || view).querySelectorAll('button[data-count]').forEach(b => b.setAttribute('aria-pressed', String(!st.practice && +b.dataset.count === st.oppCount)));
    const opps = $('#opps');
    if (opps) opps.hidden = st.practice;
    note.hidden = !st.practice;
    const title = oppsPanel?.querySelector('h2');
    if (title) title.lastChild.textContent = st.practice ? 'Practice dummy' : 'Rivals';
    const oppNote = $('#oppNote');
    if (oppNote && st.practice) oppNote.textContent = 'No AI rivals in practice';
    const start = $('#start');
    if (start && !start.querySelector('.spinner')) start.lastChild.textContent = st.practice ? ' Start practice' : ' Start game';
  }
  btn.onclick = () => { st.practice = !st.practice; draw(); persist && persist(); summary && summary(); };
  // picking a rival count leaves practice
  (seg || view).querySelectorAll('button[data-count]').forEach(b => b.addEventListener('click', () => { if (st.practice) { st.practice = false; draw(); persist && persist(); summary && summary(); } }));
  // the start button's label is rewritten by play.js after each start attempt: keep "Start practice"
  const start = $('#start');
  if (start) new MutationObserver(() => { if (st.practice && !start.querySelector('.spinner') && /Start game/.test(start.textContent)) draw(); }).observe(start, { childList: true });
  draw();

  return {
    on: () => !!st.practice,
    /** /api/game/start body: practice = one dummy seat (the server builds it), no AI rivals. */
    apply(body) {
      if (!st.practice) return body;
      body.practice = true;
      body.opponents = [];
      return body;
    },
    /** The start bar's summary line in practice mode. */
    summary(node) {
      draw();
      if (!st.practice || !node) return;
      node.innerHTML = node.innerHTML.replace(/·\s*\d+ players<br>/, '· Practice<br>').replace(/· vs [^<·]*/, `· vs ${esc('the dummy (999 life)')} `);
    },
  };
}
