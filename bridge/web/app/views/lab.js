// Proliferate: Deck Lab for one deck. Editable list with live check on the left; Overview, Sample hand and
// Test vs AI tabs on the right. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
import { loadDraft, saveDraft, saveLobby, loadLobby, pushRecent, recentEditSaved, recentCopySaved, goOn, newLine, keepList, sameList, startsOver } from '../common/store.js';
import { h, esc, icon, glyph, debounce, throttle, pips, deckTitle, cardName, timeAgo, toast } from '../common/ui.js';
import { makeDeckEditor, deckCards, deckCount, markCommanders, textWithCommanders, pickLost } from '../common/deckeditor.js';
import { lookupMany, primaryType, isLand, typeLine, peekCard } from '../common/cards.js';
import { cardImage } from '../common/images.js';
import { barChart, hBars } from '../common/charts.js';
import { saveDeckFlow, setDeckMeta, fileHolds, keepPlayBox } from '../common/decksave.js';
import { renderTest, renderTestChooser, unseenResults } from './labtest.js';   // R14 final: + the deck choice for Test vs AI; R18 lab: + unseenResults
import { renderCards } from './labcards.js';   // fb-0136: the "Cards" tab
import { renderCurve } from './labcurve.js';   // R10 real curve: the "Real curve" tab
import { renderOptimize } from './laboptimize.js';   // R11 optimizer: the "Optimize" tab
import { api, get, post, askAgainIn } from '../common/api.js';
import { mountLegalIn } from '../common/legalin.js';   // fb-0024
import { FORMATS, formatOf, hasCommander } from './formats.js';   // R10 formats: Brawl, Brawl 100, Oathbreaker
import { insights, overviewLine, mountConsent } from '../common/insights.js';   // R13 online deck insights

const TAB_KEY = 'stackwise.labTab';   // R18 lab: no longer read or written (the Lab opens on Overview); removed once at start

// R15 lab-verify: at 130% text a 1280-1366 px window left the analysis panel about 380 px wide: the Optimize rings drew
// on top of each other and Overview / Real curve ran out of the panel. The Lab now reacts to its own width (container
// queries, so the text-size zoom is counted): under 900 px the list goes above the analysis, and a narrow analysis
// panel stacks its two-column blocks. Long file paths in the bracket notes wrap.
const LAB_CSS_ID = 'lab-css-r15';
const LAB_CSS = `
.view:has(> .lab) { container: labview / inline-size; }
@container labview (max-width: 900px) {
  .lab { grid-template-columns: minmax(0, 1fr); }
  .lab .left { position: static; }
  .lab .left textarea { height: 280px; min-height: 200px; }
}
.lab > .panel:not(.left) { container: labpanel / inline-size; }
@container labpanel (max-width: 900px) {
  .lab .ov-row.has-cmd { grid-template-columns: minmax(0, 1fr); gap: 16px; }
  .lab .ov-row.has-cmd .ov-cmd { padding: 0 0 16px; border-right: 0; border-bottom: 1px solid var(--line); }
}
@container labpanel (max-width: 640px) { .lab .ov-extra, .lab .rc-main, .lab .rc-bottom { grid-template-columns: minmax(0, 1fr); } }
/* 2026-12-18 QA F21: the bracket checklist needs ~420 px for its five columns: below 1000 px of panel the bracket and
   recent-games boxes stack (B4 / B5 were cut off behind a hidden scroll at 1366 wide) */
@container labpanel (max-width: 1000px) { .lab .ov-extra { grid-template-columns: minmax(0, 1fr); } }
@container labpanel (max-width: 520px) { .lab .stat-tiles { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
.lab .bk-notes li, .lab .bk-list { overflow-wrap: anywhere; }
/* R17 lab (owner: "clean and symmetrical"): a narrow analysis panel keeps the five tabs on one row */
@container labpanel (max-width: 720px) { .lab .tabs button { padding: 10px 9px; gap: 6px; } }
/* R17 lab: Overview's bracket and recent-games boxes are the same height */
.lab .ov-extra { align-items: stretch; }
.lab .ov-extra > .rg-card { align-self: start; }   /* 2026-12-18 QA F21: a short game list no longer becomes a tall empty box beside the bracket */
.lab .bk-table .bk-fit td .tiny { display: block; white-space: normal; }   /* 2026-12-18 QA F21: "(and theme)" under "Yes", not over the next cell */
.lab .ov-extra > [hidden] + .rg-card { grid-column: 1 / -1; }   /* no bracket box (not Commander): recent games fills the row */
/* R17 lab (owner: "the windows are all shifted, some are small ... overlap at the bottom"): Real curve is one grid. Both
   rows share the same two columns, boxes in a row are the same height, every box title sits on the same line. */
.lab .rc-main, .lab .rc-bottom { grid-template-columns: minmax(0, 1.6fr) minmax(0, 1fr); align-items: stretch; }
@container labpanel (max-width: 900px) { .lab .rc-main, .lab .rc-bottom { grid-template-columns: minmax(0, 1fr); } }
@container labpanel (min-width: 901px) { .lab .rc-roles { contain: size; } .lab .rc-roles .rc-cards { flex: 1 1 0; min-height: 0; max-height: none; } }
.lab .rc-chart, .lab .rc-roles, .lab .rc-advice, .lab .rc-measured { display: flex; flex-direction: column; }
.lab .rc-chart > .row:first-child, .lab .rc-roles > h3, .lab .rc-advice > h3, .lab .rc-measured > .rc-h { min-height: 30px; margin: 0 0 8px; display: flex; align-items: center; }
.lab .rc-chart > .row:first-child h3, .lab .rc-measured > .rc-h h3 { margin: 0; }
.lab .rc-chart > p:last-child { margin-top: auto !important; padding-top: 4px; }
.lab .rc-mrow { grid-template-columns: minmax(0, 1fr) minmax(0, 1.3fr); }
.lab .rc-mana { height: auto; margin-top: 8px; }
.lab .rc-mkey { align-self: flex-end; margin-left: 10px; gap: 4px !important; align-items: center !important; }
.lab .rc-mkey i { width: 8px; height: 8px; border-radius: 2px; margin-left: 4px; }
.lab .rc-stuck { width: 100%; border-collapse: collapse; margin-top: 12px; font-size: 12.5px; }
.lab .rc-stuck th { text-align: left; font-weight: 600; font-size: 12px; padding: 0 0 5px; border-bottom: 1px solid var(--line); }
.lab .rc-stuck td { padding: 4px 0; border-bottom: 1px solid var(--line); }
.lab .rc-stuck .num { text-align: right; white-space: nowrap; padding-left: 14px; font-variant-numeric: tabular-nums; }
.lab .rc-sub { margin: 14px 0 4px; font-size: 11px; text-transform: uppercase; letter-spacing: .05em; color: var(--ink-dim); }
.lab .rc-madvice { margin-top: 0; }`;

export async function render(view, params) {
  const draft = loadDraft() || { name: 'New deck', text: '', format: 'commander', commanders: [] };
  Object.assign(draft, goOn(draft));   // 0.3.3: opened from the saved deck, or a list never saved: a line of changes of its own
  // R18 lab (owner: "It should restart on Overview every single time"): every visit opens on Overview. A tab named in
  // the address (a link such as #/lab?tab=optimize) opens that tab once. Exception, checked at the end of render(): a
  // test that is running, or Test vs AI results not seen yet, open Test vs AI. (QA #26 used to reopen the tab you left.)
  const TABS = ['overview', 'cards', 'curve', 'optimize', 'hand', 'test'];   // R10 real curve: + 'curve'; R11 optimizer: + 'optimize'
  try { sessionStorage.removeItem(TAB_KEY); } catch { /* private mode */ }
  let tab = TABS.includes(params.tab) ? params.tab : 'overview';
  let tabPicked = false;   // R18 lab: the player chose a tab before the status answer came back
  // R14 final: Home's "Test vs AI" opens #/lab?tab=test&pick=1: a focused test page (deck choice, then criteria). The
  // chosen deck goes in the address (&deck=), so Back from the test returns to the deck choice, not Home.
  const testOnly = params.pick === '1';
  if (testOnly) tab = 'test';
  const cleanups = [];
  const cleanupsForever = [];   // R10: listeners that live as long as the page (not per tab)
  view.classList.add('wide');
  if (!document.getElementById(LAB_CSS_ID)) {   // R15 lab-verify
    const st = document.createElement('style');
    st.id = LAB_CSS_ID;
    st.textContent = LAB_CSS;
    document.head.appendChild(st);
  }
  view.innerHTML = `
    <div class="page-head lab-head">
      <div style="min-width:0;flex:1">
        <div class="eyebrow" id="crumb"></div>
        <input class="deck-name" id="deckName" type="text" value="${esc(draft.name)}" aria-label="Deck name" spellcheck="false">
        <div class="m-fullname ph-only" id="deckNameFull" hidden></div><!-- R29 screens (m06): a phone shows a long name in full -->
      </div>
      <div class="actions">
        <div class="seg" role="group" aria-label="Format">${FORMATS.map(f => `<button type="button" data-format="${f.id}" title="${f.long || f.label}">${f.label}</button>`).join('')}</div>
        <button class="btn" id="share" title="Share this deck list: copy it, or send it to your phone or PC">${icon('external', 'sm')} Share</button>
        <button class="btn" id="save">${icon('save', 'sm')} Save</button>
        <button class="btn primary" id="play">${icon('play', 'sm')} Play this deck</button>
      </div>
    </div>
    <div class="lab">
      <section class="panel left" aria-label="Deck list">
        <div class="panel-title"><h3>Deck list</h3><span class="dim tiny">Checks as you type</span><button class="btn sm" id="pasteNew" title="Changed this deck on another site? Paste the new list over the saved one" hidden>${icon('import', 'sm')} Paste a new list</button></div>
        <div id="legalIn" hidden></div><!-- fb-0024 -->
        <div id="editor"></div>
      </section>
      <section class="panel" aria-label="Analysis">
        <div class="tabs" role="tablist">
          <button role="tab" data-tab="overview" title="Card count, colours, mana curve, card types and the bracket estimate">${icon('decks', 'sm')} Overview</button>
          <button role="tab" data-tab="cards" title="The whole deck as card pictures, by type: a grid, or stacks">${glyph('cards', 'sm')} Cards</button>
          <button role="tab" data-tab="curve" title="Printed vs effective mana curve, roles and what the deck really did in test games (estimated)">${icon('bolt', 'sm')} Real curve</button>
          <button role="tab" data-tab="optimize" title="Score rings, cards to cut, what the deck needs and a deck intro (estimated)">${icon('star', 'sm')} Optimize</button>
          <button role="tab" data-tab="hand" title="Deal opening hands, mulligan and draw, as in a real game">${icon('hand', 'sm')} Sample hand</button>
          <!-- R19 screens: every tab has a tooltip (only Real curve and Optimize had one) -->
          <button role="tab" data-tab="test" title="Forge's AI plays this deck many times for a win rate with an honest range, or plays one game while you watch">${icon('flask', 'sm')} Test vs AI</button>
        </div>
        <div id="insAsk"></div>
        <div id="tabBody"></div>
      </section>
    </div>`;
  const $ = s => view.querySelector(s);
  if (testOnly) {   // R14 final
    view.classList.add('lab-testonly');
    $('#deckName').insertAdjacentHTML('afterend', '<h1 class="ttitle">Test a deck against the AI</h1>');
  }
  // QA R2-16: the breadcrumb follows the file (after "Save as" too)
  const drawCrumb = () => { $('#crumb').innerHTML = testOnly ? 'Test vs AI' : `Deck Lab${draft.file ? ` · <span class="dim" style="text-transform:none;letter-spacing:0">${esc(draft.file)}</span>` : ''}`; $('#crumb').title = !testOnly && draft.file ? draft.file : ''; $('#pasteNew').hidden = !draft.file; $('#pasteNew').previousElementSibling.hidden = !!draft.file; };   // 2026-12-18 QA F8: one line, "…" (app.css), the full name as tooltip
  drawCrumb();

  // 2026-12-18 owner: the Deck Lab opens on Commander every time, whatever format was used last (the draft remembers
  // it, but only a link that names a format, #/lab?format=..., opens another). Switching is for this visit only.
  const state = { format: FORMATS.some(f => f.id === (params && params.format)) ? params.format : 'commander' };
  $('#editor').addEventListener('beforeinput', e => { if (e.target.matches('textarea.list') && startsOver(e)) Object.assign(draft, goOn()); });   // 0.3.3 (lost data): another list from here on
  let booted = false;   // the editor reports results at once; wait until everything below exists
  const ed = makeDeckEditor($('#editor'), { format: () => state.format, rows: 22, label: 'Deck list', touchRows: true, onResult: () => booted && onEditor() });   // R29 screens: card rows on a phone
  ed.setText(draft.text, draft.commanders || []);
  // 0.3.3: a draft from before the file's text was kept with it: nothing changed yet = that text
  if (draft.file && draft.base == null) { const file = draft.file; fileHolds(file, draft.text).then(same => { if (same && draft.file === file && draft.base == null) { draft.base = draft.text; persist(); } }); }

  // 0.3.3 (hunt): the autosave, and a slow list check, also ran after the Lab was left, and wrote this deck over the draft
  // opened next. Nothing is saved after leaving; an edit still waiting is saved on the way out, only over its own draft.
  let alive = true, saveTimer = 0, seen = JSON.stringify(loadDraft());
  // 0.3.3 (lost data): two windows in the Deck Lab share the one draft, and one letter in the other window replaced the list
  // typed here (or the other way round). The list that loses the draft goes to Recent decks. win = whose draft it is
  let other = false;
  const win = newLine();
  const theirs = e => { if (e.key === 'stackwise.labDraft') other = true; };
  window.addEventListener('storage', theirs);
  const putAside = (d, mark, say) => {
    if (typeof d.base === 'string' && sameList(d.text, d.base)) return;   // as saved
    if (keepList(d, mark) && say) toast('The list from your other window is in Recent decks now, on Home.', '', 7000);
  };
  const saveNow = () => {
    clearTimeout(saveTimer); saveTimer = 0;
    const o = other ? loadDraft() : null;
    other = false;
    if (o && o.win !== win && !sameList(o.text, ed.text())) putAside(o, o.win && `${o.win}/${o.line}`, true);   // with the list's own mark: another list from that window is no newer version
    const d = { ...draft, win, name: $('#deckName').value.trim() || 'Untitled deck', text: ed.text(), format: state.format, commanders: ed.commanders };
    saveDraft(d);
    seen = JSON.stringify(d);
  };
  const persist = () => { if (!alive) return; clearTimeout(saveTimer); saveTimer = setTimeout(saveNow, 400); };
  const leave = () => {
    const now = loadDraft();
    if (other && !sameList((now || {}).text, ed.text())) {
      if (!sameList(ed.text(), draft.text)) putAside({ ...draft, text: ed.text(), format: state.format, commanders: ed.commanders || [] }, `${win}/${draft.line}`);
    } else if (saveTimer && JSON.stringify(now) === seen) saveNow();
  };
  // 0.3.3 (lost data): also when the window is closed right after typing (capture: before prefsync.js sends the last changes)
  window.addEventListener('pagehide', leave, true);
  cleanupsForever.push(() => {
    window.removeEventListener('pagehide', leave, true);
    window.removeEventListener('storage', theirs);
    leave();
    clearTimeout(saveTimer);
    alive = false;
  });
  $('#deckName').addEventListener('input', persist);
  // R19 finish (#8): a long deck name ("Animated Army [BLC] [2024]") was cut off mid-word beside the format buttons. It
  // shrinks to fit (26 px down to 17 px); a name that fits at no size keeps 21 px and ends with "…" (app.css). The full
  // name is then the tooltip, and shows while editing.
  const fitName = () => {
    const n = $('#deckName');
    if (!n || !n.isConnected || !n.clientWidth) return;
    const shrink = () => {
      n.style.fontSize = '';
      for (let px = 25; px >= 17 && n.scrollWidth > n.clientWidth + 1; px--) n.style.fontSize = px + 'px';
      return n.scrollWidth > n.clientWidth + 1;
    };
    // 2026-12-18 QA F8: a name that does not fit beside the buttons (~200 px left at 1366 wide) gets the whole row:
    // the buttons move under it (desktop only; a phone has its own layout below)
    const head = view.querySelector('.lab-head');
    if (head) head.classList.remove('long-name');
    let cut = shrink();
    if (cut && head && !document.documentElement.classList.contains('phone')) { head.classList.add('long-name'); cut = shrink(); }
    if (cut) n.style.fontSize = '21px';   // too long even small: a readable size, ending in "…"
    n.title = cut ? n.value : '';
    const full = $('#deckNameFull');   // R29 screens (m06): phone only (mobile.css)
    if (full) { full.textContent = n.value; full.hidden = !cut || document.activeElement === n; }
    // R30 screens: on a phone a cut name is never shown with "…": the full name (wrapped) is the title and the field,
    // invisible, lies on it; a tap edits it as before (mobile.css .m-namecut)
    n.parentElement.classList.toggle('m-namecut', !!(full && !full.hidden && document.documentElement.classList.contains('phone')));
  };
  $('#deckName').addEventListener('input', fitName);
  $('#deckName').addEventListener('focus', fitName);
  $('#deckName').addEventListener('blur', fitName);
  window.addEventListener('resize', fitName);
  cleanupsForever.push(() => window.removeEventListener('resize', fitName));
  requestAnimationFrame(fitName);
  document.fonts?.ready.then(fitName);

  view.querySelectorAll('[data-format]').forEach(b => b.onclick = () => {
    state.format = b.dataset.format;
    view.querySelectorAll('[data-format]').forEach(x => x.setAttribute('aria-pressed', String(x.dataset.format === state.format)));
    drawLegalIn();
    persist();
    if (ed.text().trim()) ed.check();
  });
  const drawLegalIn = mountLegalIn($('#legalIn'), () => state.format, () => { if (ed.text().trim()) ed.check(); });   // fb-0024
  view.querySelectorAll('[data-format]').forEach(x => x.setAttribute('aria-pressed', String(x.dataset.format === state.format)));

  // 2026-12-18 owner: a commander picked in the Commander box under the list lived only in this page (the draft), so
  // Save wrote the list without it and the deck file had no commander (its tile showed a letter, Play could not start
  // it as Commander). The pick is now written into the list itself (*CMDR* on its line) before Save / Play this deck.
  // 0.3.3: with the server's check of this exact text (asked for when there is none yet), and {text, kept}: kept = false
  // when the list still does not name the pick, so Save says so and Play takes the pick along
  const markedList = () => {
    const text = ed.text();
    if (!hasCommander(state.format) || !(ed.commanders || []).length) return Promise.resolve({ text, kept: true });
    return textWithCommanders(text, ed.commanders, state.format, ed.result && ed.checkedText === text ? ed.result.lines : null);
  };
  const keepPicks = async () => {
    const before = ed.text();
    const c = await markedList();
    if (alive && c.text !== before && ed.text() === before) { ed.setText(c.text, ed.commanders); ed.check(); persist(); }
    return c;
  };
  let saving = false;
  $('#save').onclick = async () => {
    if (saving) return;   // a second click while the list is still being checked
    saving = true;
    try { await saveClick(); } finally { saving = false; }
  };
  async function saveClick() {
    const name = $('#deckName').value.trim() || 'My deck';
    const typed = ed.text(), c = await keepPicks();
    if (!alive) return;
    const file = await saveDeckFlow(c.text, name, draft.file, { base: draft.base });
    if (file && !c.kept) toast(pickLost(ed.commanders), 'bad', 9000);
    if (file && alive) {
      const own = file === draft.file;
      draft.file = file;
      draft.base = c.text;
      draft.name = deckTitle(file);
      if (own) recentEditSaved(file, draft.name, { text: c.text, line: draft.line, over: draft.over, commanders: ed.result && ed.fresh() ? ed.result.commanders || [] : null });   // saved over another deck: that deck's own unsaved list stays in Recent
      else recentCopySaved(file, draft.name, c.kept ? [c.text, typed] : [c.text], ed.result && ed.fresh() ? ed.result.commanders || [] : null);
      Object.assign(draft, goOn());
      $('#deckName').value = draft.name;
      fitName();   // R19 finish (#8)
      drawCrumb();
      persist();
      if (ed.result && ed.fresh()) setDeckMeta(file, cmdMeta({ cards: deckCount(ed.result), colors: identityOf(ed.result).join('') }, ed.result));
    }
  }
  $('#pasteNew').onclick = async () => {   // fb-0045
    if (!sameList(ed.text(), draft.base)) { toast('This list has changes that are not saved. Save them first, then paste the new list.', '', 7000); return; }
    const text = await (await import('../common/pastelist.js')).pasteNewList(draft.file);
    if (text == null || !alive) return;
    Object.assign(draft, { text, base: text, commanders: [] }, goOn());
    ed.setText(text, []);
    ed.check();
    persist();
  };
  $('#share').onclick = () => Promise.all([import('../common/share.js'), markedList()]).then(([x, c]) => x.shareDeck($('#deckName').value.trim() || draft.name, c.text));   // R21 connect; 0.3.3: with the picked commander
  $('#play').onclick = async () => {
    // 2026-12-18 QA (m6): an empty Lab opened Play with "Choose a deck"
    if (!ed.text().trim()) { toast('Add cards first: paste or type a list, then press Play this deck.'); return; }
    const { text, kept } = await keepPicks();   // 2026-12-18: a picked commander goes with the list (the paste box keeps it)
    if (!alive) return;
    // 0.3.3 (hunt): the deck goes over as its file only when the file holds this very list; an edit not saved yet goes over
    // as the list on screen (it used to start the last saved deck without a word)
    let saved = false;
    if (draft.file) {
      try { const f = await api.deckFile(draft.file); saved = !!f && !f.error && sameList(f.text, text); } catch { /* no file to compare with: the list on screen */ }
      if (!view.isConnected) return;
    }
    if (!(saved && kept)) { await keepPlayBox(text); if (!view.isConnected) return; }   // 0.3.3 (lost data): a list typed there is not thrown away
    const lobby = loadLobby() || {};
    if (saved && kept) Object.assign(lobby, { youMode: 'mine', file: draft.file });
    else Object.assign(lobby, { youMode: 'paste', text, textOwn: false, textShown: [], textLine: { line: draft.line, over: draft.over }, textCommanders: kept ? [] : [...ed.commanders], textFrom: draft.file ? { file: draft.file, text, base: draft.base, line: draft.line, over: draft.over } : null });   // 0.3.3 (hunt): the picks are in the text; an older list's pick became the commander
    lobby.practice = false;   // R15 final-shell: Play this deck means a game; Practice stays an explicit choice in setup
    saveLobby(lobby);
    // 2026-12-18 owner: Play setup opens on Commander (40 life, 3 rivals) by itself; another format shown here is
    // named in the link, so Play opens in it for this game (views/play.js: nothing about the format is remembered)
    location.hash = state.format === 'commander' ? '#/play' : `#/play?format=${encodeURIComponent(state.format)}`;
  };

  // ---------------------------------------------------------------- tabs
  // R14 lab: Real curve and Optimize used to keep showing the list they were opened with after an edit or a format
  // change (and "Save as new version" then saved the upgraded OLD list). They now redraw, debounced, when it changes.
  let tabKey = '', redrawTimer = 0;
  const labKey = () => JSON.stringify([ed.text(), ed.commanders || [], state.format]);
  function redrawAnalysisTab() {
    if (tab !== 'curve' && tab !== 'optimize') return;
    clearTimeout(redrawTimer);
    redrawTimer = setTimeout(() => { if (view.isConnected && (tab === 'curve' || tab === 'optimize') && labKey() !== tabKey) showTab(tab); }, 1200);
  }

  let cardsOff = null;   // fb-0136: stops the last drawing of the Cards tab
  function drawCards() {
    if (cardsOff) cardsOff();
    cardsOff = renderCards($('#tabBody'), { editor: ed, find: n => overview.cards.get(n) || peekCard(n), loading: () => overview.loading });
  }

  function showTab(t) {
    tab = t;
    view.querySelector('.lab').classList.toggle('hand-tab', t === 'hand');   // QA #39: more room for the sample hand
    view.querySelector('.lab').dataset.tab = t;   // R29 screens: a phone shows the insights question on Overview only (mobile.css)
    view.querySelectorAll('[data-tab]').forEach(b => b.setAttribute('aria-selected', String(b.dataset.tab === t)));
    while (cleanups.length) { try { cleanups.pop()(); } catch { /* ignore */ } }
    const body = $('#tabBody');
    body.innerHTML = '';
    if (t === 'overview') renderOverview(body);
    if (t === 'cards') drawCards();
    if (t === 'hand') renderHand(body);
    tabKey = labKey();   // R14 lab: what the analysis tabs were drawn for
    if (t === 'curve') {   // R10 real curve
      const c = renderCurve(body, { editor: ed, name: () => $('#deckName').value.trim() || 'My deck', format: () => state.format, runTests: () => showTab('test') });
      if (c) cleanups.push(c);
    }
    if (t === 'optimize') {   // R11 optimizer
      const c = renderOptimize(body, { editor: ed, name: () => $('#deckName').value.trim() || 'My deck', format: () => state.format });
      if (c) cleanups.push(c);
    }
    if (t === 'test') {
      // R14 final: no deck yet (the focused page without &deck=, or the Lab with an empty list): choose one first
      const labName = () => $('#deckName').value.trim() || 'My deck';
      const pick = d => { location.hash = '#/lab?tab=test&pick=1&deck=' + encodeURIComponent(d.spec); };
      const deck = testOnly && params.deck ? { spec: params.deck, label: params.deck === 'lab' ? labName() : deckTitle(params.deck.replace(/^precon:/, '')) } : null;
      const test = () => {
        const c = renderTest(body, { editor: ed, name: labName, format: () => state.format, deck,
          onChangeDeck: () => location.replace('#/lab?tab=test&pick=1'),
          openTab: testOnly ? null : t => { tabPicked = true; showTab(t); },   // R18 lab: "Open Real curve" after its quick games
          onResultSummary: () => { if (!deck || deck.spec === 'lab') pushRecent({ file: draft.file, ...(draft.file ? {} : { line: draft.line, over: draft.over }), text: draft.file ? undefined : ed.text(), name: $('#deckName').value.trim(), format: state.format, commander: overview.commanders[0], commanders: [...(ed.commanders || [])], shown: overview.commanders }); } });
        if (c) cleanups.push(c);
      };
      if (testOnly ? !params.deck : !ed.text().trim()) {
        cleanups.push(renderTestChooser(body, { openName: ed.text().trim() ? labName() : '', onPick: pick }));
        // a test that is still running shows its progress instead of the choice (R18 lab: so do results not seen yet)
        api.status().then(s => { if (view.isConnected && tab === 'test' && s && (/^(running|starting|cancelling)$/.test(s.status) || unseenResults(s))) { while (cleanups.length) { try { cleanups.pop()(); } catch { /* ignore */ } } body.innerHTML = ''; test(); } }).catch(() => {});
      } else test();
    }
    if (!testOnly) history.replaceState(history.state, '', '#/lab');   // R18 lab: Back to the Lab is Overview too, never the old tab
  }
  view.querySelectorAll('[data-tab]').forEach(b => b.onclick = () => { tabPicked = true; showTab(b.dataset.tab); });
  view.querySelector('.tabs').addEventListener('keydown', e => {
    const order = TABS;   // R10 real curve: four tabs now
    if (e.key !== 'ArrowRight' && e.key !== 'ArrowLeft') return;
    // 2026-12-18 QA F25: step from the focused tab (it may differ from the selected one) and keep focus on the new tab
    const from = e.target.closest && e.target.closest('[data-tab]');
    const i = Math.max(0, order.indexOf(from ? from.dataset.tab : tab));
    const next = order[(i + (e.key === 'ArrowRight' ? 1 : order.length - 1)) % order.length];
    e.preventDefault();
    tabPicked = true;   // R18 lab
    showTab(next);
    const btn = view.querySelector(`.tabs [data-tab="${next}"]`);
    if (btn) { btn.focus(); setTimeout(() => { if (btn.isConnected && tab === next) btn.focus(); }, 0); }   // a tab's own content may take focus
  });

  // ---------------------------------------------------------------- overview data (from /api/check + /api/card)
  const overview = { cards: new Map(), error: null, loading: false, done: 0, total: 0, identity: '', commanders: [] };
  let lookupSeq = 0;
  async function refreshCards() {
    const r = ed.result;
    if (!r || !ed.fresh()) return;
    overview.commanders = r.commanders || [];
    const side = (r.lines || []).filter(l => l.ok && l.name && l.section === 'sideboard').map(l => l.name);   // fb-0136: the Cards tab shows these too
    const names = [...deckCards(r).map(c => c.name), ...side];
    const my = ++lookupSeq;
    overview.loading = true; overview.done = 0; overview.total = new Set(names).size;
    const redraw = throttle(() => {   // only the progress line moves while loading; the full view draws once at the end
      if (my !== lookupSeq || tab !== 'overview' || !overview.loading) return;
      const p = $('#tabBody [data-progress]');
      if (!p) { renderOverview($('#tabBody')); return; }
      p.querySelector('[data-n]').textContent = `${overview.done}/${overview.total}`;
      p.querySelector('.fill').style.width = Math.round(100 * overview.done / (overview.total || 1)) + '%';
    }, 300);
    const res = await lookupMany(names, (done, total, map) => { overview.done = done; overview.cards = map; redraw(); });
    if (my !== lookupSeq) return;
    overview.cards = res.cards; overview.error = res.error; overview.loading = false;
    // 0.3.3 (hunt): the tile on Home and in the Library shows the saved deck, so unsaved edits must not change it
    // (a commander picked in the box counts only once it is written in the file)
    const file = draft.file;
    if (file) fileHolds(file, hasCommander(state.format) ? markCommanders(ed.text(), ed.commanders, r.lines) : ed.text())
      .then(same => { if (same && my === lookupSeq && draft.file === file) setDeckMeta(file, cmdMeta({ cards: deckCount(r), colors: identityOf(r).join('') }, r)); });
    if (tab === 'overview') renderOverview($('#tabBody'));
    if (tab === 'cards') drawCards();   // fb-0136
  }

  /**
   * 2026-12-18 final QA (P-2): the deck details Home and Play setup trust say "commander" only from a check made in a
   * commander-style format (Commander, Brawl, Brawl 100, Oathbreaker): a Constructed check has none, and used to mark
   * the Atraxa deck as having no commander. Other formats leave the known commander as it is.
   */
  function cmdMeta(meta, r) {
    if (!hasCommander(state.format)) return meta;
    const c = (r && r.commanders) || [];
    return { ...meta, commander: c[0] || null, commanders: c };
  }

  function identityOf(r) {
    const src = hasCommander(state.format) && (r.commanders || []).length ? r.commanders : deckCards(r).map(c => c.name);   // R10 formats
    const set = new Set();
    for (const n of src) { const c = overview.cards.get(n) || peekCard(n); if (c && c.found) (c.identity || c.colors || []).forEach(x => set.add(x)); }
    return 'WUBRG'.split('').filter(x => set.has(x));
  }

  // R13 online deck insights: the one-time notice (first deck opened in the Lab) and the Overview's one line
  const askConsent = () => { if (ed.text().trim()) mountConsent($('#insAsk')); };
  const insBody = () => ({ text: ed.text(), commanders: ed.commanders || [], name: $('#deckName').value.trim() || 'My deck', format: state.format });
  let insSeq = 0;
  async function drawInsightsLine() {
    const el = view.querySelector('#insLine');
    if (!el) return;
    if (state.format !== 'commander' || !ed.result || !ed.result.ok || !ed.text().trim()) { el.hidden = true; return; }
    el.hidden = false;
    // 2026-12-18 QA F20: a deck with banned cards has no bracket: say it is not Commander-legal instead of an estimate
    const banned = ed.result.banned || [];
    if (banned.length) {
      ++insSeq;
      el.innerHTML = `<span class="ins-illegal">${icon('warn', 'sm')} <b>Not Commander-legal:</b> banned card${banned.length === 1 ? '' : 's'} ${banned.map(n => esc(n)).join(', ')}. Plays only with House rules › Allow banned cards.</span>`;
      return;
    }
    const my = ++insSeq;
    const ours = bracket.result && bracket.result.bracket;
    el.innerHTML = overviewLine(null, ours);
    const r = await insights(insBody());
    if (my !== insSeq || !el.isConnected) return;
    el.innerHTML = r && r.ok !== false ? overviewLine(r, (bracket.result && bracket.result.bracket) || ours)
      + ` <a href="#/lab?tab=optimize" data-ins-more class="tiny">Details</a>` : `<span class="dim">${overviewLine({}, ours)}</span>`;
    const more = el.querySelector('[data-ins-more]');
    if (more) more.onclick = e => { e.preventDefault(); tabPicked = true; showTab('optimize'); };   // R18 lab: tabPicked
  }
  const onInsights = () => { askConsent(); if (tab === 'overview') drawInsightsLine(); };
  window.addEventListener('insights-changed', onInsights);
  cleanupsForever.push(() => window.removeEventListener('insights-changed', onInsights));

  function onEditor() {
    if (!alive) return;   // 0.3.3: a check that answers after the Lab was left
    persist();
    askConsent();
    if (ed.fresh() && ed.result !== onEditor.last) {
      onEditor.last = ed.result;
      refreshCards();
      if (tab === 'overview') renderOverview($('#tabBody'));
      if (tab === 'cards' && !$('#tabBody .lc')) drawCards();   // fb-0136: the pictures of the list before stay until the new ones are known
      if (tab === 'hand') renderHand($('#tabBody'));
    } else if (!ed.result && onEditor.last && (!ed.text().trim() || ed.error)) {
      // 0.3.3 (lab audit): the list was cleared, or its check failed: the last deck's numbers stayed on screen
      onEditor.last = null;
      lookupSeq++;
      overview.loading = false;
      if (tab === 'overview') renderOverview($('#tabBody'));
      if (tab === 'cards') drawCards();
      if (tab === 'hand') renderHand($('#tabBody'));
    }
    else if (!ed.result && tab === 'cards') drawCards();   // the first check failed, or a first list is being checked
    redrawAnalysisTab();   // R14 lab
  }

  function renderOverview(body) {
    const r = ed.result;
    if (!ed.text().trim()) {
      body.innerHTML = `<div class="empty">${icon('decks', 'lg')}<h3>Start with a list</h3><p>Paste a deck on the left — Arena, MTGO, Moxfield and Archidekt exports all work.<br>Or open one from the <a href="#/decks">Deck Library</a>.</p></div>`;
      return;
    }
    if (!r) {
      body.innerHTML = ed.error ? `<div class="notice bad">${icon('warn')}<div>${esc(ed.error.message)}</div></div>` : `<div class="row"><span class="spinner"></span><span class="dim">Checking the list…</span></div>`;
      return;
    }
    const list = deckCards(r);
    const known = list.map(c => ({ ...c, card: overview.cards.get(c.name) || peekCard(c.name) })).filter(c => c.card && c.card.found);
    const cmdSet = new Set(r.commanders || []);
    const lands = known.filter(c => isLand(c.card)).reduce((a, c) => a + c.count, 0);
    const spells = known.filter(c => !isLand(c.card));
    // 0.3.3 (lab audit): Real curve and Optimize also count these as lands: said here, so the tabs do not seem to disagree
    const copies = f => known.filter(f).reduce((a, c) => a + c.count, 0);
    const mdfcLands = copies(c => !isLand(c.card) && c.card.layout === 'Modal' && (c.card.otherFace?.types || []).includes('Land'));
    const creatureLands = copies(c => (c.card.types || []).includes('Land') && (c.card.types || []).includes('Creature'));
    const alsoLands = [mdfcLands ? `+${mdfcLands} double-faced` : '', creatureLands ? `+${creatureLands} creature land${creatureLands === 1 ? '' : 's'}` : ''].filter(Boolean).join(', ');
    const spellCount = spells.reduce((a, c) => a + c.count, 0);
    const avg = spellCount ? spells.reduce((a, c) => a + c.count * (c.card.manaValue || 0), 0) / spellCount : 0;
    const identity = identityOf(r);
    const ready = known.length > 0 && !overview.loading;
    overview.identity = identity.join('');
    const curve = Array.from({ length: 8 }, (_, i) => ({ label: i === 7 ? '7+' : String(i), value: 0 }));
    for (const c of spells) {
      if (cmdSet.has(c.name)) continue;
      curve[Math.min(7, Math.floor(c.card.manaValue || 0))].value += c.count;
    }
    curve.forEach(c => { c.tip = `Mana value ${c.label}: ${c.value} card${c.value === 1 ? '' : 's'}`; });
    const types = new Map();
    for (const c of known) types.set(primaryType(c.card), (types.get(primaryType(c.card)) || 0) + c.count);
    const PLURAL = { Sorcery: 'Sorceries', Other: 'Other' };
    const typeItems = [...types].map(([label, value]) => ({ label: PLURAL[label] || label + 's', value })).sort((a, b) => b.value - a.value);
    const missing = overview.error;
    const pct = overview.total ? Math.round(100 * overview.done / overview.total) : 100;
    // R15 shell-polish: the Cards tile counts the deck itself (commanders + main), not sideboard / companion lines.
    const inDeck = typeof r.mainCards === 'number' ? r.mainCards + (r.commanders || []).length : r.cards;
    // R17 lab: "Mana curve" and "Card types" have the same title + one-line subtitle, so both charts start level
    // 2026-12-18 QA F3: "Unrecognized names aren't counted" only when a line really is unrecognized; no second notice
    // when the only problem is the missing commander (its own notice says so)
    const unknownLines = (r.lines || []).some(l => !l.ok);
    const noCmdNotice = !(r.commanders || []).length && hasCommander(state.format);

    body.innerHTML = `
      ${missing ? `<div class="notice warn" style="margin-bottom:16px">${icon('warn')}<div>${esc(missing.message)} Counts below come from the deck check only.</div></div>` : ''}
      ${overview.loading ? `<div class="row small dim" data-progress style="margin-bottom:14px"><span class="spinner"></span> Looking up card details <span data-n>${overview.done}/${overview.total}</span><div class="progress" style="flex:1;max-width:240px;height:8px"><div class="fill" style="width:${pct}%"></div></div></div>` : ''}
      <div class="stat-tiles">
        <div class="stat"><div class="k">Cards</div><div class="v">${inDeck}${hasCommander(state.format) ? ` <small>/ ${formatOf(state.format).cards}</small>` : ''}</div></div>
        <div class="stat"><div class="k">Lands</div><div class="v">${ready ? lands : '–'}${ready && inDeck ? ` <small>${Math.round(100 * lands / inDeck)}%</small>` : ''}${ready && alsoLands ? ` <small title="Cards you can also play as a land. Real curve and Optimize count them as lands.">${alsoLands}</small>` : ''}</div></div>
        <div class="stat"><div class="k">Avg mana value</div><div class="v">${ready ? avg.toFixed(2) : '–'} <small>nonland${spells.some(c => cmdSet.has(c.name)) ? ', commander included' : ''}</small></div></div>
        <div class="stat"><div class="k">Colour identity</div><div class="v" style="padding-top:4px">${ready ? pips(identity, 'lg') : '–'}</div></div>
      </div>
      <p class="small" id="insLine" style="margin:-6px 0 14px" aria-live="polite" hidden></p>
      ${ready && list.length > known.length ? `<p class="small dim" style="margin:-6px 0 14px">${icon('info', 'sm')} ${list.length - known.length} card name${list.length - known.length > 1 ? 's' : ''} had no details from the server, so the numbers below leave ${list.length - known.length > 1 ? 'them' : 'it'} out.</p>` : ''}
      ${(r.commanders || []).length ? '' :
        hasCommander(state.format) ? `<div class="notice warn" style="margin-bottom:16px">${icon('crown')}<div><b>No ${state.format === 'oathbreaker' ? 'Oathbreaker and Signature Spell' : 'commander'} chosen.</b> Mark ${state.format === 'oathbreaker' ? 'them' : 'one'} in the list (a "Commander" section or *CMDR*), or pick under the list.</div></div>` : ''}
      <div class="ov-row${(r.commanders || []).length ? ' has-cmd' : ''}">
        ${(r.commanders || []).length ? `<div class="ov-cmd"><h3 style="margin-bottom:12px">Commander${r.commanders.length > 1 ? 's' : ''}</h3><div class="commanders" id="cmds"></div></div>` : ''}
        <div class="grid c2">
          <div><h3 style="margin-bottom:2px">Mana curve</h3><p class="tiny dim" style="margin:0 0 12px">Nonland cards${cmdSet.size ? ', commander excluded' : ''}</p><div id="curve"></div></div>
          <div><h3 style="margin-bottom:2px">Card types</h3><p class="tiny dim" style="margin:0 0 12px">All ${inDeck} cards</p><div id="types"></div></div>
        </div>
      </div>
      ${!r.ok && (unknownLines || !noCmdNotice) ? `<div class="notice bad" style="margin-top:18px">${icon('warn')}<div>The list has problems (see ${document.documentElement.classList.contains('phone') ? 'the deck list above: Edit list' : 'the left side'}).${unknownLines ? " Unrecognized names aren't counted here." : ''}</div></div>` : ''}
      <div class="ov-extra">
        <section class="bk-card" id="bracketBox" aria-label="Commander bracket"></section>
        <section class="rg-card" id="recentGames" aria-label="Recent games"></section>
      </div>`;
    drawBracket();
    drawRecent();
    drawInsightsLine();
    if (ready) {
      body.querySelector('#curve').appendChild(barChart(curve, { ariaLabel: 'Mana curve' }));
      body.querySelector('#types').appendChild(hBars(typeItems, { total: inDeck }));   // 2026-12-18 QA F4: the deck itself, as the Cards tile (no companion)
    } else {
      body.querySelector('#curve').innerHTML = `<div class="skeleton" style="height:190px"></div>`;
      body.querySelector('#types').innerHTML = `<div class="skeleton" style="height:190px"></div>`;
      if (missing) { body.querySelector('#curve').innerHTML = '<p class="dim small">Needs card details.</p>'; body.querySelector('#types').innerHTML = '<p class="dim small">Needs card details.</p>'; }
    }
    const cmds = body.querySelector('#cmds');
    if (cmds) for (const n of r.commanders) {
      const c = overview.cards.get(n) || peekCard(n) || { name: n };
      const box = h(`<div class="commander"></div>`);
      box.appendChild(cardImage({ name: n, set: c.set, art: c.art, typeLine: c.found ? typeLine(c) : '' }, { width: 170 }));
      box.insertAdjacentHTML('beforeend', `<div class="meta"><b>${esc(n)}</b>${c.found ? `${pips(c.identity || c.colors)} <span class="dim small">${esc(typeLine(c))}</span><p>${esc(c.oracleText)}</p>` : ''}</div>`);
      cmds.appendChild(box);
    }
  }

  // ---------------------------------------------------------------- R10 value pack: bracket estimate + recent games
  // POST /api/bracket with the list as it is in the editor (saved or not); GET /api/records for the saved deck file.
  const bracket = { key: null, result: null, error: null };
  const recent = { file: undefined, data: null, error: null };
  const bracketKey = () => state.format === 'commander' && ed.result ? JSON.stringify([ed.text(), ed.commanders || []]) : null;
  let bracketWait = 0;   // as labcurve.js waiting
  async function fetchBracket() {
    const key = bracketKey();
    if (!key || key === bracket.key) return;
    bracket.key = key; bracket.error = null;
    let res;
    try {
      res = await post('/api/bracket', { text: ed.text(), commanders: ed.commanders || [], name: $('#deckName').value.trim() || 'Deck' });
    } catch (e) { res = { ok: false, error: e.message, missed: bracketWait > 0 && bracketWait < 5 }; }   // 0.3.3: lost while the cards were loading: ask again
    if (bracket.key !== key) return;
    const failed = !res || res.ok === false;
    bracket.error = failed ? (res && res.error) || 'No answer from the server.' : null;
    bracket.result = failed ? null : res;
    // 0.3.3 (lab audit): an error is shown with a Try again button ("Estimating the bracket…" used to spin for good); while
    // the card database is still loading it asks again by itself
    const again = ms => setTimeout(() => { if (view.isConnected && bracket.key === key && bracket.error) retryBracket(); }, ms);
    if (failed && res && res.loading) { bracketWait = 1; again(3000); } else if (failed && res && res.missed) again(askAgainIn(bracketWait++)); else bracketWait = 0;
    drawBracket();
    drawInsightsLine();
  }
  const retryBracket = () => { bracket.key = null; fetchBracket(); drawBracket(); };
  const fetchBracketSoon = debounce(fetchBracket, 600);
  function drawBracket() {
    const box = view.querySelector('#bracketBox');
    if (!box) return;
    if (state.format !== 'commander') { box.hidden = true; return; }
    box.hidden = false;
    const key = bracketKey();
    if (key && key !== bracket.key) fetchBracketSoon();
    const b = bracket.result;
    if (!b) {
      box.innerHTML = `<h3>Commander bracket</h3>${bracket.error ? `<p class="small dim">${esc(bracket.error)}</p><button type="button" class="btn sm" data-act="bk-retry">Try again</button>` : `<div class="row small dim"><span class="spinner"></span> Estimating the bracket…</div>`}`;
      const again = box.querySelector('[data-act="bk-retry"]');
      if (again) again.onclick = retryBracket;
      return;
    }
    const names = list => list.map(n => cardName(n)).join(', ');
    const list = b.list || {};
    const fmtDate = d => d ? new Date(d + 'T12:00:00').toLocaleDateString(undefined, { day: 'numeric', month: 'short', year: 'numeric' }) : '';
    const date = fmtDate(list.date), next = fmtDate(list.nextReview);
    // Brackets 2026-12: Wizards' "about N turns" for the bracket, the per-bracket checklist and the step down
    // 2026-12-17 house rules: a deck with cards from the Commander banned list has no bracket: it is not Commander-legal
    // and plays only with House rules › Allow banned cards. The checklist still shows the other limits (+ a banned row).
    const banned = b.banned || [];
    const illegal = banned.length > 0;
    const turns = illegal ? '' : b.turns ? `Wizards expects about ${b.turns} turns before you could lose at this bracket.` : b.bracket === 5 ? 'Bracket 5 games are fast: Wizards sets no turn expectation.' : '';
    box.innerHTML = `
      <div class="bk-head">
        ${illegal ? `<span class="bk-num bk-illegal" aria-hidden="true">!</span>` : `<span class="bk-num b${b.bracket}" aria-hidden="true">${b.bracket}</span>`}
        <div><h3 class="bk-title">${illegal ? 'Not Commander-legal (house rules)' : `Bracket ${b.bracket} · ${esc(b.name)} <span class="dim">(estimated)</span>`}</h3>
          <div class="tiny dim">Wizards' Commander Brackets (beta) · Game Changers list as of ${esc(date)}${list.origin === 'downloaded' ? ' (downloaded)' : ''}${next ? `; next review ${esc(next)}` : ''}</div></div>
      </div>
      ${illegal ? `<p class="small bk-banned">${banned.length} card${banned.length === 1 ? ' is' : 's are'} on the Commander banned list: ${banned.map(n => cardName(n)).join(', ')}. This deck plays only with <b>House rules › Allow banned cards</b> (Play setup), and has no bracket while ${banned.length === 1 ? 'it stays' : 'they stay'} in. The checklist below still shows the other limits.</p>` : ''}
      ${b.applies === false ? `<p class="small dim">No commander is chosen yet, so this is only a rough look.</p>` : ''}
      ${turns ? `<p class="small bk-turns">${esc(turns)}</p>` : ''}
      <ul class="bk-reasons">${(b.reasons || []).map(x => `<li>${esc(x)}</li>`).join('')}</ul>
      ${(b.gameChangers || []).length ? `<div class="bk-list"><b>Game Changers (${b.gameChangers.length})</b> ${names(b.gameChangers)}</div>` : '<div class="bk-list"><b>Game Changers</b> <span class="dim">none</span></div>'}
      ${(b.fastMana || []).length ? `<div class="bk-list"><b>Permanent Fast Mana (${b.fastMana.length})</b> ${names(b.fastMana)}</div>` : ''}
      ${(b.massLandDenial || []).length ? `<div class="bk-list"><b>Mass land denial</b> ${names(b.massLandDenial)}</div>` : ''}
      ${(b.extraTurns || []).length ? `<div class="bk-list"><b>Extra turns</b> ${names(b.extraTurns)}</div>` : ''}
      ${(b.combos || []).length ? `<div class="bk-list"><b>Two-card combos</b> ${b.combos.map(c => `${c.cards.map(n => cardName(n)).join(' + ')} <span class="dim">(${esc(c.what)}${c.early ? ', early' : ''})</span>`).join('; ')}</div>` : ''}
      <p class="tiny dim" style="margin:4px 0 0">Only the best-known two-card combos count here. Commander Spellbook knows more, so its combo count can be higher.</p>
      ${(b.tutors || []).length ? `<div class="bk-list"><b>Tutors (${b.tutors.length})</b> ${names(b.tutors)}</div>` : ''}
      ${checklistHtml(b)}
      ${stepDownHtml(b)}
      <details class="bk-notes"><summary class="small">How this is worked out</summary>
        <ul class="small dim">${(b.notes || []).map(x => `<li>${esc(x)}</li>`).join('')}
          <li>Source: <span class="mono">${esc(list.source || '')}</span> (${list.count || 0} cards${list.fastMana ? `, ${list.fastMana} of them Permanent Fast Mana` : ''}).</li></ul>
        <button type="button" class="btn sm" data-act="gc-refresh">Check for a newer Game Changers list</button> <span class="small dim" data-gc-out></span>
      </details>`;
    const repl = box.querySelector('[data-act="bk-repl"]');
    if (repl) repl.onclick = () => suggestReplacements(box, b);
    const toOpt = box.querySelector('[data-act="bk-optimize"]');
    if (toOpt) toOpt.onclick = e => { e.preventDefault(); tabPicked = true; showTab('optimize'); };
    if (bracket.repl && bracket.repl.key === bracket.key) { const out = box.querySelector('[data-bk-repl]'); if (out) out.innerHTML = bracket.repl.html; }
    box.querySelector('[data-act="gc-refresh"]').onclick = async e => {
      const out = box.querySelector('[data-gc-out]');
      e.target.disabled = true; out.textContent = 'Asking Scryfall…';
      try {
        const r = await post('/api/bracket/refresh', {});
        if (!r || r.ok === false) out.textContent = (r && r.error) || 'Could not check.';
        else if (!r.changed) out.textContent = `Up to date (${r.count} cards).`;
        else { out.textContent = `Updated: ${r.added.length} added, ${r.removed.length} removed.`; bracket.key = null; fetchBracket(); window.dispatchEvent(new CustomEvent('decks-changed', { detail: { kind: 'brackets' } })); }
      } catch (err) { out.textContent = err.message; }
      e.target.disabled = false;
    };
  }
  // Brackets 2026-12: every bracket's limits (Game Changers x / limit, fast mana, combos, extra turns, MLD), pass or not,
  // with the cards responsible; Wizards' "about N turns" per bracket. All estimates.
  function checklistHtml(b) {
    const rows = b.checklist || [];
    if (!rows.length) return '';
    const ids = (rows[0].limits || []).map(l => l.id);
    const cell = l => l.limit == null ? `<td class="ok" title="No limit">${l.have} <span class="dim">/ any</span></td>`
      : `<td class="${l.pass ? 'ok' : 'bad'}" title="${l.pass ? 'Within the limit' : 'Over the limit'}">${l.have} <span class="dim">/ ${l.limit}</span>${l.pass ? '' : ' <span class="bk-x">over</span>'}</td>`;
    const body = ids.map(id => {
      const ls = rows.map(r => r.limits.find(l => l.id === id));
      const cards = ls[0].cards || [];
      return `<tr><th scope="row">${esc(ls[0].label)}${cards.length ? `<div class="tiny dim">${cards.map(c => id === 'combos' ? esc(c) : cardName(c)).join(', ')}</div>` : ''}</th>${ls.map(cell).join('')}</tr>`;
    }).join('')
      // 2026-12-17 house rules: banned cards as their own row (no bracket allows them; house rules can)
      + ((b.banned || []).length ? `<tr class="bk-banned-row"><th scope="row">Banned cards <span class="dim">(house rules only)</span><div class="tiny dim">${b.banned.map(c => cardName(c)).join(', ')}</div></th>${rows.map(() => `<td class="bad" title="Not allowed in any bracket">${b.banned.length} <span class="dim">/ 0</span> <span class="bk-x">banned</span></td>`).join('')}</tr>` : '');
    return `<details class="bk-check" open><summary class="small">Bracket checklist <span class="dim">(estimated)</span></summary>
      <div class="bk-table-wrap"><table class="bk-table">
        <thead><tr><th scope="col">Limit</th>${rows.map(r => `<th scope="col" class="${r.bracket === b.bracket && !(b.banned || []).length ? 'here' : ''}" title="Bracket ${r.bracket} · ${esc(r.name)}: ${esc(r.turnsText || '')}">B${r.bracket}<div class="tiny dim">${esc(r.name)}</div></th>`).join('')}</tr></thead>
        <tbody>${body}
          <tr class="bk-fit"><th scope="row">Fits the limits</th>${rows.map(r => { const fits = r.pass && !(b.banned || []).length;   /* 2026-12-18 QA F20: banned cards fit no bracket */
            return `<td class="${fits ? 'ok' : 'bad'}">${fits ? 'Yes' : 'No'}${r.bracket === 1 && fits ? '<span class="tiny dim"> (and theme)</span>' : ''}</td>`; }).join('')}</tr>
          <tr><th scope="row">Wizards' game length</th>${rows.map(r => `<td class="dim">${r.turns ? '~' + r.turns + ' turns' : 'fast'}</td>`).join('')}</tr>
        </tbody></table></div></details>`;
  }

  // Brackets 2026-12: the fewest cards to take out to reach the next lower bracket (BracketAnalyzer.reach), and
  // replacements from the Optimize card pool on request.
  function stepDownHtml(b) {
    const d = b.stepDown;
    if (!d || !d.to) return '';
    const cuts = d.cuts || [], blocked = d.blocked || [];
    return `<div class="bk-down">
      <h4>To reach Bracket ${d.to} · ${esc(d.name || '')} <span class="dim">(estimated)</span></h4>
      ${cuts.length ? `<p class="small" style="margin:0 0 4px">Take out ${cuts.length === 1 ? 'this card' : `these ${cuts.length} cards`} (the fewest we found):</p>
        <ul class="small">${cuts.map(c => `<li>${cardName(c.name)} <span class="dim">· ${esc(c.why)}${c.land ? '; put a basic land in its place' : ''}</span></li>`).join('')}</ul>` : ''}
      ${blocked.map(x => `<p class="small bk-blocked">${esc(x)}</p>`).join('')}
      ${!d.reaches && !blocked.length ? `<p class="small dim">These cuts are not quite enough by our checks; the Optimize tab can plan the rest.</p>` : ''}
      ${cuts.length ? `<button type="button" class="btn sm" data-act="bk-repl" title="Picks replacements that keep Bracket ${d.to} from the Optimize tab's card pool (no network)">Suggest replacements</button>
        <a href="#/lab?tab=optimize" class="small" data-act="bk-optimize" style="margin-left:8px">Open Optimize for the full plan</a>
        <div data-bk-repl class="small"></div>` : ''}
    </div>`;
  }

  async function suggestReplacements(box, b) {
    const out = box.querySelector('[data-bk-repl]'), btn = box.querySelector('[data-act="bk-repl"]');
    if (!out || !b.stepDown) return;
    const key = bracket.key, to = b.stepDown.to;
    btn.disabled = true;
    out.innerHTML = `<div class="row small dim"><span class="spinner"></span> Finding replacements that keep Bracket ${to}…</div>`;
    let html;
    try {
      const p = await post('/api/curve/optimize/plan', { text: ed.text(), commanders: ed.commanders || [], name: $('#deckName').value.trim() || 'Deck', format: state.format, bracket: to });
      if (!p || p.ok === false) html = `<p class="small dim">${esc((p && p.error) || 'No plan')}</p>`;
      else {
        const step = (p.ladder || []).find(s => s.bracket === to);
        const items = step && step.items && step.items.length ? step.items : [...(p.cuts || []), ...(p.adds || [])];
        const cuts = items.filter(i => i.action === 'cut'), adds = items.filter(i => i.action === 'add');
        const pairs = cuts.map((c, i) => `<li>${cardName(c.name)} → ${adds[i] ? cardName(adds[i].name) + (adds[i].gameChanger ? ' <span class="dim">(Game Changer)</span>' : '') : '<span class="dim">your choice</span>'}${adds[i] && adds[i].why ? ` <span class="dim">· ${esc(adds[i].why)}</span>` : ''}</li>`).join('');
        const ab = (p.after || {}).bracket || {};
        html = pairs ? `<ul class="bk-swaps">${pairs}</ul><p class="tiny dim" style="margin:2px 0 0">Our estimate. The whole plan (with Optimize's style and budget) lands at ${esc(ab.label || '')}.${p.note ? ' ' + esc(p.note) : ''}</p>`
          : `<p class="small dim">No replacements found${p.note ? ': ' + esc(p.note) : ''}.</p>`;
      }
    } catch (e) { html = `<p class="small dim">${esc(e.message)}</p>`; }
    if (bracket.key !== key) return;
    bracket.repl = { key, html };
    if (out.isConnected) out.innerHTML = html;
    btn.disabled = false;
  }
  async function fetchRecent() {
    const file = draft.file || null;
    if (file === recent.file) return;
    recent.file = file; recent.data = null; recent.error = null;
    if (!file) { drawRecent(); return; }
    try {
      const r = await get('/api/records?limit=8&deck=' + encodeURIComponent('file:' + file));
      if (recent.file !== file) return;
      if (!r || r.ok === false) recent.error = (r && r.off) ? 'Game records are off on this server.' : ((r && r.error) || 'No answer');
      else recent.data = r;
    } catch (e) { recent.error = e.message; }
    drawRecent();
  }
  function drawRecent() {
    const box = view.querySelector('#recentGames');
    if (!box) return;
    if ((draft.file || null) !== recent.file) { fetchRecent(); }
    if (!draft.file) { box.innerHTML = `<h3>Recent games</h3><p class="small dim">Save the deck to keep its win-loss record. Games you play with a saved deck show up here.</p>`; return; }
    if (recent.error) { box.innerHTML = `<h3>Recent games</h3><p class="small dim">${esc(recent.error)}</p>`; return; }
    if (!recent.data) { box.innerHTML = `<h3>Recent games</h3><div class="row small dim"><span class="spinner"></span> Loading…</div>`; return; }
    const t = recent.data.summary || { wins: 0, losses: 0, draws: 0, games: 0 };
    const rows = recent.data.records || [];
    const RES = { win: 'Win', loss: 'Loss', draw: 'Draw' };
    const seat = o => `${esc(o.name)} <span class="dim">(${esc(o.deck)}${o.style ? ', ' + esc(o.style) : ''})</span>`;   // 0.3.3 (D-224): your ally is named apart
    box.innerHTML = `
      <div class="row between"><h3>Recent games</h3>${t.games ? `<span class="rg-total" title="${t.wins} win${t.wins === 1 ? '' : 's'}, ${t.losses} loss${t.losses === 1 ? '' : 'es'}, ${t.draws} draw${t.draws === 1 ? '' : 's'}">${t.wins}–${t.losses}${t.draws ? `–${t.draws}` : ''}</span>` : ''}</div>
      ${rows.length ? `<ol class="rg-list">${rows.map(g => `<li>
          <span class="rg-res ${esc(g.result)}">${RES[g.result] || esc(g.result)}</span>
          <span class="rg-main"><span>${g.houseRules ? '<span class="hr-badge" title="Played with House rules › Allow banned cards: not counted in the win–loss record">House rules</span> ' : ''}${(g.allies || []).length ? `with ${g.allies.map(seat).join(', ')} ` : ''}vs ${(g.opponents || []).map(seat).join(', ')}</span>
            <span class="tiny dim">${esc(g.how || '')}${/\(turn \d+\)/.test(g.how || '') ? '' : ` · turn ${g.turns || '?'}`} · ${esc(g.formatLabel || (g.format === 'constructed' ? 'Constructed' : 'Commander'))}${g.startingLife && !g.formatLabel && g.startingLife !== (g.format === 'constructed' ? 20 : 40) ? ` · ${g.startingLife} life` : ''} · ${g.at ? timeAgo(g.at) : esc(g.date || '')}</span></span>
        </li>`).join('')}</ol>${recent.data.total > rows.length ? `<p class="tiny dim">The last ${rows.length} of ${recent.data.total} games.</p>` : ''}${t.houseRules ? `<p class="tiny dim">${t.houseRules} house-rules game${t.houseRules === 1 ? '' : 's'} (banned cards allowed) ${t.houseRules === 1 ? 'is' : 'are'} not counted in the record.</p>` : ''}`
        : `<p class="small dim">No finished games with this deck yet. Wins, losses and draws are kept for every game you finish (concede counts as a loss).</p>`}`;
  }
  const onRecords = () => { recent.file = undefined; drawRecent(); };
  window.addEventListener('records-changed', onRecords);
  cleanupsForever.push(() => window.removeEventListener('records-changed', onRecords));

  // ---------------------------------------------------------------- sample hand
  const hand = { key: null, lib: [], hand: [], mulls: 0, bottom: new Set(), kept: false, turn: 0, freeMull: true };
  const handKey = r => JSON.stringify([deckCards(r).map(c => `${c.count} ${c.name}`).sort(), r.commanders || []]);
  function deal(resetMulls) {
    const r = ed.result;
    hand.key = handKey(r);
    const cmd = [...(r && r.commanders) || []];
    const lib = [];
    for (const c of deckCards(r)) {
      let n = c.count;
      const ci = cmd.indexOf(c.name);
      if (ci >= 0) { n--; cmd.splice(ci, 1); }
      for (let i = 0; i < n; i++) lib.push(c.name);
    }
    for (let i = lib.length - 1; i > 0; i--) { const j = Math.floor(Math.random() * (i + 1)); [lib[i], lib[j]] = [lib[j], lib[i]]; }
    if (resetMulls) hand.mulls = 0;
    hand.hand = lib.splice(0, 7);
    hand.lib = lib;
    hand.bottom = new Set();
    hand.kept = false;
    hand.turn = 0;
    hand.fresh = true;
  }
  // 0.3.3 (lab audit): the free first mulligan is for multiplayer and every Brawl game (rule 103.5c), so every commander
  // format here; never more cards to the bottom than the hand holds
  const toBottom = () => Math.min(hand.hand.length, Math.max(0, hand.mulls - (hand.freeMull && hasCommander(state.format) ? 1 : 0)));

  function renderHand(body) {
    const r = ed.result;
    if (!r && ed.error && ed.text().trim()) { body.innerHTML = `<div class="notice bad">${icon('warn')}<div>${esc(ed.error.message)}</div></div>`; return; }
    if (!r || !r.cards) { body.innerHTML = `<div class="empty">${icon('hand', 'lg')}<h3>No deck yet</h3><p>Paste a list on the left to draw sample hands.</p></div>`; return; }
    if (hand.key !== handKey(r)) deal(true);   // 0.3.3 (lab audit): the list changed: the old deck's hand and library go
    const need = hand.kept ? 0 : toBottom();
    const landsIn = hand.hand.filter(n => { const c = peekCard(n); return c && c.found && isLand(c); }).length;
    body.innerHTML = `
      <div class="row between" style="margin-bottom:16px">
        <div class="row">
          <button class="btn primary" data-act="new">${icon('shuffle', 'sm')} New hand</button>
          <button class="btn" data-act="mull" ${hand.kept ? 'disabled' : ''}>Mulligan</button>
          <button class="btn" data-act="keep" ${hand.kept || hand.bottom.size !== need ? 'disabled' : ''}>${icon('check', 'sm')} Keep${need ? ` (bottom ${hand.bottom.size}/${need})` : ''}</button>
          <button class="btn" data-act="draw" ${hand.kept && hand.lib.length ? '' : 'disabled'}>Draw next card</button>
        </div>
        ${hasCommander(state.format) ? `<label class="switch small"><input type="checkbox" data-act="free" ${hand.freeMull ? 'checked' : ''}><span class="track"></span><span>Free first mulligan</span></label>` : ''}
      </div>
      <div class="row small dim" style="margin-bottom:14px;gap:18px">
        <span>${!hand.kept ? 'Opening hand' : !hand.turn ? 'Hand kept' : `Turn ${hand.turn}${hasCommander(state.format) ? '' : ' on the draw'}`}</span>
        <span>Mulligans: <b style="color:var(--ink)">${hand.mulls}</b></span>
        <span>In hand: <b style="color:var(--ink)">${hand.hand.length}</b>${overview.cards.size ? ` · lands <b style="color:var(--ink)">${landsIn}</b>` : ''}</span>
        <span>Library: <b style="color:var(--ink)">${hand.lib.length}</b></span>
        ${overview.cards.size && !landsIn && !hand.kept ? '<span class="ph-only" style="color:var(--warn)">No lands: most players would mulligan this hand.</span>' : ''}
      </div>
      ${need && !hand.kept ? `<div class="notice info" style="margin-bottom:14px">${icon('info')}<div>London mulligan: ${document.documentElement.classList.contains('touch') ? 'tap' : 'click'} <b>${need}</b> card${need > 1 ? 's' : ''} to put on the bottom, then Keep.</div></div>` : ''}
      <div class="hand" id="hand"></div>`;
    const hb = body.querySelector('#hand');
    hb.style.setProperty('--n', Math.max(7, hand.hand.length));   // QA #39: one row (7 or more), big cards
    if (hand.fresh) { hb.classList.add('deal'); hand.fresh = false; }
    hand.hand.forEach((n, i) => {
      const c = peekCard(n) || {};
      const el = cardImage({ name: n, set: c.set, art: c.art, typeLine: c.found ? typeLine(c) : '' });
      el.style.animationDelay = (i * 45) + 'ms';
      el.tabIndex = 0;
      el.setAttribute('role', 'button');
      el.setAttribute('aria-label', n + (hand.bottom.has(i) ? ' (to bottom)' : ''));
      if (hand.bottom.has(i)) el.classList.add('sel');
      if (hand.newIdx === i) { el.classList.add('new'); hand.newIdx = -1; }
      const toggle = () => {
        if (hand.kept || !need) return;
        if (hand.bottom.has(i)) hand.bottom.delete(i); else if (hand.bottom.size < need) hand.bottom.add(i);
        renderHand(body);
        body.querySelectorAll('#hand .card-img')[i]?.focus();
      };
      el.onclick = toggle;
      if (hand.kept || !need) el.dataset.tapPreview = '';   // R29 screens (m01): nothing to pick: a tap on a phone shows the card
      el.onkeydown = e => { if (e.key === 'Enter' || e.key === ' ') { e.preventDefault(); toggle(); } };
      hb.appendChild(el);
    });
    // R23 shell2: on a phone the hand sits under the buttons, often below the tab bar: scroll the new hand into view
    const showHand = () => {
      if (!document.documentElement.classList.contains('phone')) return;
      const h = body.querySelector('#hand'), m = document.getElementById('main'), nav = document.querySelector('.nav');
      if (!h || !m) return;
      const r = h.getBoundingClientRect(), nt = nav ? nav.getBoundingClientRect().top : 0, bottom = nt > 0 ? nt : innerHeight;
      if (r.bottom > bottom - 8) m.scrollBy({ top: Math.min(r.bottom - bottom + 16, Math.max(0, r.top - 140)), behavior: 'smooth' });
    };
    body.querySelector('[data-act="new"]').onclick = () => { deal(true); renderHand(body); showHand(); };
    body.querySelector('[data-act="mull"]').onclick = () => { hand.mulls++; deal(false); renderHand(body); showHand(); };
    body.querySelector('[data-act="keep"]').onclick = () => {
      const bottom = [...hand.bottom].sort((a, b) => b - a).map(i => hand.hand.splice(i, 1)[0]);
      hand.lib.push(...bottom);
      hand.bottom = new Set();
      hand.kept = true;
      renderHand(body);
    };
    body.querySelector('[data-act="draw"]').onclick = () => { hand.hand.push(hand.lib.shift()); hand.newIdx = hand.hand.length - 1; hand.turn++; renderHand(body); showHand(); };
    const free = body.querySelector('[data-act="free"]');
    if (free) free.onchange = e => { hand.freeMull = e.target.checked; hand.bottom = new Set(); renderHand(body); };
  }

  booted = true;
  showTab(tab);
  askConsent();
  if (!params.tab && tab !== 'test') {   // a test still running, or (R18 lab) Test vs AI results not seen yet: show them
    api.status().then(s => { if (view.isConnected && !tabPicked && tab !== 'test' && s && (/^(running|starting|cancelling)$/.test(s.status) || unseenResults(s))) showTab('test'); }).catch(() => {});
  }
  if (ed.text().trim()) ed.check();
  return () => { while (cleanups.length) { try { cleanups.pop()(); } catch { /* ignore */ } } cleanupsForever.forEach(f => f()); };
}


