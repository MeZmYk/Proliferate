// Proliferate: Home screen. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
import { api, decks, decksSnapshot } from '../common/api.js';
import { loadAppSettings, sessionCount, bannerDismissed, dismissBanner, recentDecks, pushRecent, pruneRecent, linkIsSet, KOFI_PLACEHOLDER, saveDraft, loadDraft, loadLobby, saveLobby, recentEditSaved, looseName, WALKTHROUGH_URL, YOUTUBE_CHANNEL_URL, rivalNames } from '../common/store.js';
import { h, esc, icon, toast, timeAgo, deckTitle, isDeckFile, dialog } from '../common/ui.js';   // 2026-12-18 QA F19: + dialog
import { fillDeckMeta, deckMeta, saveDeckFlow, fileHolds, belongsTo, sameList, keepPlayBox } from '../common/decksave.js';   // 2026-12-18 QA F19: + saveDeckFlow
import { textWithCommanders, pickLost } from '../common/deckeditor.js';   // 2026-12-18 QA F19
import { deckTile, newDeckTile, keepTiles } from '../common/decktile.js';
import { likelyFormat } from './formats.js';   // 2026-12-18 final QA (P-1)
import { startGame, mountGame, lastWs, gameState } from '../common/game.js';
import * as nudge from '../common/supportnudge.js';   // R10: when (not) to mention tipping

const MAX_TILES = 15;   // R9: enough recent decks to fill one row on a wide window


// Round 6: the mode grid. Only modes we can run, plus at most one "Coming soon".
const MODES = [
  { key: 'commander', href: '#/play?format=commander', icon: 'crown', title: 'Commander', desc: 'A four-player pod: your deck against three AI rivals.', status: 'Loading decks…' },
  { key: 'duel', href: '#/play?format=commander&duel=1', icon: 'swords', title: 'Duel', desc: 'One on one: your Commander deck against one AI, 20 life.', status: 'Loading decks…' },   // R30b: Duel Commander (it opened Constructed for a Commander deck)   // R15 shell-polish: every deck and precon here is a 100-card Commander deck (it said "60-card")
  { key: 'test', href: '#/lab?tab=test&pick=1', icon: 'flask', title: 'Test vs AI', desc: 'Hundreds of games, win rates with honest ranges.', status: '' },
  { key: 'library', href: '#/decks', icon: 'decks', title: 'Deck Library', desc: 'Your deck files, imports and new lists.', status: 'Loading decks…' },
  { key: 'lab', href: '#/lab', icon: 'lab', title: 'Deck Lab', desc: 'Curve, colours, sample hands and live checks.', status: '' },
  // R10 formats: live now (Two-Headed Giant: you + an AI ally vs two AIs, shared life); Brawl, Oathbreaker, Planechase and Archenemy are in Play setup
  { key: 'team', href: '#/play?format=commander&variant=team', icon: 'users', title: 'Team battle', desc: 'Two against two, you and an AI ally, shared life. More formats in setup: Brawl, Oathbreaker, Planechase, Archenemy.', status: '' },
];

function modeTile(m) {
  const inner = `<span class="mode-ico" aria-hidden="true">${icon(m.icon, 'lg')}</span>
    <span class="mode-txt"><b>${esc(m.title)}</b><span class="mode-desc">${esc(m.desc)}</span>
    <span class="mode-status" data-status="${m.key}">${m.soon ? 'Coming soon' : esc(m.status)}</span></span>
    ${m.soon ? '' : '<svg class="ico go" aria-hidden="true"><use href="assets/icons.svg#chev"></use></svg>'}`;
  return m.soon
    ? `<div class="mode soon" aria-disabled="true" title="Not available yet">${inner}</div>`
    : `<a class="mode" href="${m.href}" data-mode="${m.key}">${inner}</a>`;
}

function setStatus(view, key, text) {
  const s = view.querySelector(`[data-status="${key}"]`);
  if (s) s.textContent = text;
}

export async function render(view) {
  let alive = true;
  const settings = loadAppSettings();
  const recent = recentDecks();
  let last = recent[0];
  // QA #37: no tip banner until a donation link really exists
  // R10 (owner): never intrusive - one small line in the "Your decks" heading, only when common/supportnudge.js says
  // it's time (regular players, at most once a week, x = later / x twice = never, supporters never)
  const showBanner = nudge.homeShouldShow();

  view.classList.add('wide', 'home');
  view.classList.toggle('has-support', !!showBanner);
  view.innerHTML = `
    <section class="hero">
      <div>
        <img class="brand-hero" src="assets/brand/proliferate-bloom-wordmark-gold.svg" alt="Proliferate">
        <div class="page-head" style="margin:0"><div><div class="eyebrow">Commander · 4-player · against the AI</div></div></div>
        <h1>Play. Test. <em>Refine.</em></h1>
        <p>Play your decks against three AI opponents, or put a list through hundreds of test games and see exactly how it performs.</p>
        <div class="cta">
          <a class="btn xl primary" href="#/play">${icon('play')} Play</a>
          <span id="resumeSlot"></span>
          <button class="btn lg alive" data-quick ${last ? '' : 'disabled hidden'}>${icon('bolt')} ${quickLabel(last)}</button>
        </div>
        <div class="quick">${last ? `Last deck: <b>${esc(last.name)}</b> · ${timeAgo(last.at)}` : 'Play or test a deck once and it shows up here for one-click games.'}</div>
        <!-- 2026-12-20 owner: the way to the walkthrough video and the channel (plain links: open only when clicked) -->
        <div class="hero-videos"><a class="btn alive" href="${WALKTHROUGH_URL}" target="_blank" rel="noopener" data-walkthrough aria-label="Watch the walkthrough">${icon('play', 'sm')} <span class="hv-long" aria-hidden="true">Watch the walkthrough</span><span class="hv-short" aria-hidden="true">Walkthrough</span></a><a class="btn alive" href="${YOUTUBE_CHANNEL_URL}" target="_blank" rel="noopener" aria-label="Proliferate on YouTube"><span class="hv-long" aria-hidden="true">Proliferate on YouTube</span><span class="hv-short" aria-hidden="true">YouTube</span> ${icon('external', 'sm')}</a></div>
      </div>
      <div class="hero-art hero-emblem" aria-hidden="true">
        <span class="ring r1"></span><span class="ring r2"></span><span class="ring r3"></span>
        <span class="orbit"></span>
        <img class="emblem" src="assets/brand/proliferate-bloom-symbol-color.svg" alt="">
      </div>
    </section>

    <div class="section-title"><h2>Choose your game</h2><span class="dim small home-forge">Rules and AI by <a href="https://github.com/Card-Forge/forge" target="_blank" rel="noopener">Forge</a>, the free open-source engine</span></div>
    <div class="modes" id="modes">${MODES.map(modeTile).join('')}</div>

    <div class="section-title"><h2 id="recentTitle">${recent.length ? 'Recent decks' : 'Your decks'}</h2>${showBanner ? `<span class="support-banner support-line" role="note" aria-label="Support Proliferate"><span class="heart" aria-hidden="true">♥</span><span class="txt">Enjoying Proliferate? It's free; tips keep it growing.</span><button class="btn sm ghost" data-donate>Support it ›</button><button class="btn sm ghost already" data-already title="Tell Proliferate you've tipped: this line won't come back">I already do</button><button class="btn icon sm ghost" data-dismiss aria-label="${nudge.dismissLabel()}" title="${nudge.dismissLabel()}">${icon('close', 'sm')}</button></span>` : ''}<button type="button" class="btn sm ghost" id="recentAll" style="margin:0 12px 0 auto" aria-controls="recent" hidden></button><a href="#/decks" class="small">Open library ›</a></div>
    <div class="dgrid one-row" id="recent">${'<div class="skeleton"></div>'.repeat(6)}</div>
`;

  // mode tiles: live status lines (deck counts, the Deck Lab's current draft)
  const draft = loadDraft();
  setStatus(view, 'lab', draft && draft.text && draft.text.trim() ? `Continue “${draft.name || 'Untitled deck'}”` : 'Start a new one');
  // R31 screens (m16): on a phone the Deck Lab tile never cuts the deck's name: "Continue editing", then the full name
  if (document.documentElement.classList.contains('phone') && draft && draft.text && draft.text.trim()) {
    setStatus(view, 'lab', 'Continue editing');
    view.querySelector('[data-status="lab"]').insertAdjacentHTML('afterend', `<span class="mode-deck">${esc(draft.name || 'Untitled deck')}</span>`);
  }
  if (document.documentElement.classList.contains('phone')) setStatus(view, 'team', '2 v 2 with an AI ally');   // R30b: every phone tile has a status line
  // the last deck (quick start, Test status): redrawn when a deck is renamed or deleted
  const drawLast = () => {
    last = recentDecks()[0];
    setStatus(view, 'test', last ? `Last deck: ${last.name}` : 'Pick a deck to test');
    view.querySelector('.quick').innerHTML = last ? `Last deck: <b>${esc(last.name)}</b> · ${timeAgo(last.at)}` : 'Play or test a deck once and it shows up here for one-click games.';
    const q = view.querySelector('[data-quick]');
    if (q && !q.querySelector('.spinner')) { q.disabled = !last; q.hidden = !last; q.innerHTML = `${icon('bolt')} ${quickLabel(last)}`; }
  };
  const drawCounts = d => {
    const mine = (d.mine || []).filter(isDeckFile).length, pre = (d.precons || []).length;
    // R31 (N3): Duel is Duel Commander: count only your decks with a commander (a deck not looked at yet counts)
    const duel = (d.mine || []).filter(isDeckFile).filter(f => { const m = deckMeta(f); return !m || m.cards == null && !m.top || !!m.commander || (m.commanders || []).length > 0; }).length;
    setStatus(view, 'commander', `${mine} deck${mine === 1 ? '' : 's'} · ${pre} precons`);
    // R15 screens-firstrun: with no deck yet, Duel still plays (a precon or a pasted list); "Start a new one" read as "build a deck first"
    setStatus(view, 'duel', duel ? `${duel} deck${duel === 1 ? '' : 's'} ready` : 'Use a precon or paste a list');
    setStatus(view, 'library', mine ? `${mine} deck${mine === 1 ? '' : 's'}` : 'Import your first deck');
  };
  setStatus(view, 'test', last ? `Last deck: ${last.name}` : 'Pick a deck to test');
  decks().then(d => { if (view.isConnected) drawCounts(d); },
    () => { for (const k of ['commander', 'duel', 'library']) setStatus(view, k, 'Waiting for the server…'); });

  // support banner
  const banner = view.querySelector('.support-banner');
  if (banner) {
    banner.querySelector('[data-dismiss]').onclick = () => { const msg = nudge.dismiss(); banner.remove(); toast(msg); };
    banner.querySelector('[data-donate]').onclick = () => { nudge.clicked(); openDonate(settings.donateUrl); banner.remove(); };
    banner.querySelector('[data-already]').onclick = () => { nudge.markSupporter(true); banner.remove(); toast('Thank you so much! ♥ You won’t see this again.'); };
  }

  // quick start
  const quick = view.querySelector('[data-quick]');
  quick.onclick = async () => {
    if (!last) return;
    quick.disabled = true;
    quick.innerHTML = `<span class="spinner"></span> Starting…`;
    try {
      // 2026-12-18 owner: always a Commander game (the deck's last format is not remembered). A deck file with no
      // commander cannot start one: Play setup opens with that deck and its Commander box (views/play.js ?pickcmd=1).
      const m = last.file ? deckMeta(last.file) : null;
      if (m && (m.cards != null || m.top) && !m.commander && !(m.commanders || []).length) { noCommander(last); return; }
      // 2026-12-18 final QA (P-1): an Oathbreaker or Brawl deck is not started as Commander straight away: Play setup
      // opens on it and its Start asks which format (views/play.js otherFormatOk)
      if (last.file || last.text) {
        let r = null;
        try { const text = last.file ? (await api.deckFile(last.file)).text : last.text; r = text ? await api.check(text, 'commander', last.file ? [] : last.commanders || []) : null; } catch { r = null; }   // 0.3.3: with the picked commander
        if (likelyFormat(r)) { openSetup(last); return; }
        // 0.3.3 (hunt): a deck that breaks the rules started here without a word; Play setup asks first, as for any deck
        if (r && r.legality && r.ok && !(r.banned || []).length) { openSetup(last, '?check=1'); return; }
      }
      const deck = last.file ? { file: last.file } : last.precon ? { precon: last.precon } : { text: last.text, commanders: last.commanders || [] };   // 0.3.3: the picked commander
      const lobby = loadLobby() || {};
      const r = await startGame({
        format: 'commander',
        you: { name: 'You', deck },
        // R15 screens-firstrun: a deck last played in a Duel gets a duel again (it used to start a 4-player Constructed game)
        // 0.3.3: the AI difficulty and personalities picked in Play setup count here too
        opponents: rivalNames().slice(0, quickRivals(last)).map((name, i) => ({ name, deck: { random: true }, style: (lobby.styles || [])[i] || 'Default' })),
        seed: null, strongAi: !!lobby.strongAi, ...(lobby.spreadAttacks ? { spreadAttacks: true } : {}),   // 0.3.4: "AI attacks" too
      });
      if (r) pushRecent(last);
    } catch (e) {
      if (/no commander/i.test(e.message || '')) noCommander(last);   // 2026-12-18: the server refused it (no commander)
      else toast(e.message, 'bad', 7000);
    } finally {
      quick.disabled = false;
      quick.innerHTML = `${icon('bolt')} ${quickLabel(last)}`;
    }
  };

  // R8: no "Last game" banner any more. A game that is still running, with you still in it, gets one quiet
  // "Resume game" button next to Play; nothing at all is shown for a finished game.
  gameState().then(g => {
    const slot = view.querySelector('#resumeSlot');
    if (!slot || !view.isConnected) return;
    slot.replaceWith(resumeButton(g, 'lg') || document.createTextNode(''));
  });

  // recent decks first, topped up with library decks; drawn once the folder is known (no flicker, no stale files)
  const grid = view.querySelector('#recent');
  let recents = 0, showAll = false;   // 0.3.3 (lost data): a list that was put aside can be reached also when it is not in the row
  const draw = async (force = false, snap = null) => {
    let mine = null, err = null, data = null;
    try { data = snap || await decks(force); mine = (data.mine || []).filter(isDeckFile); } catch (e) { err = e; }
    if (!alive || !view.isConnected) return;
    const rec = mine ? pruneRecent(mine) : recentDecks();
    recents = rec.length;
    if (data) drawCounts(data);
    drawLast();
    const have = new Set(rec.map(x => x.file || x.from).filter(Boolean));
    const more = (mine || []).filter(f => !have.has(f)).slice(0, Math.max(0, MAX_TILES - rec.length)).map(f => ({ file: f }));
    const list = [...rec, ...more];
    view.querySelector('#recentTitle').textContent = rec.length ? 'Recent decks' : 'Your decks';
    keepTiles(grid, list, d => deckTile(d, { onOpen: openInLab, recent: true, onChange: () => draw(true) }),   // R33 screens: unsaved recent decks get buttons too
      [newDeckTile(list.length ? 'Import a list' : 'Import your first deck', 'Paste any export', null, '#/decks?new=1')]);   // R19 screens: the same words as the Library's tile (it opens the same import)
    if (err) grid.insertAdjacentHTML('afterbegin', `<div class="notice warn" style="grid-column:1/-1">${icon('warn')}<div>${esc(err.message)}</div></div>`);
    const files = list.map(d => d.file).filter(Boolean);
    fillDeckMeta(files, f => {
      const old = [...grid.children].find(c => c.dataset && c.dataset.file === f);
      if (old) old.replaceWith(deckTile(rec.find(r => r.file === f) || { file: f }, { onOpen: openInLab }));
      if (data) drawCounts(data);   // R31 (N3): the Duel count follows what each deck turns out to be
    }, () => alive && view.isConnected);
  };
  // R9: one row of tiles. Tiles that would start a second row are hidden (the "new deck" tile always stays).
  const allBtn = view.querySelector('#recentAll');
  allBtn.onclick = () => { showAll = !showAll; fitRow(); };
  const fitRow = () => {
    if (showAll) [...grid.children].filter(c => c.matches('.dtile')).forEach((c, i) => { const last = c.classList.contains('new'), room = i < recents || last; if (c.hidden === room) c.hidden = !room; if (last) c.classList.toggle('m-wide', recents % 2 === 0); });
    else fitOne();
    const cut = [...grid.children].filter(c => c.matches('.dtile')).slice(0, recents).some(c => c.hidden);
    const label = showAll ? 'Show fewer' : `Show all ${recents}`;
    if (allBtn.textContent !== label) allBtn.textContent = label;
    allBtn.setAttribute('aria-expanded', String(showAll));
    allBtn.hidden = !showAll && !cut;
  };
  const fitOne = () => {
    const kids = [...grid.children];
    // R31 screens (M7): an upright phone shows a 2-column grid: up to 4 decks, then "Import a list" (a full-width row
    // when the decks fill their rows), so no slot is left empty
    if (document.documentElement.classList.contains('phone') && document.documentElement.classList.contains('portrait')) {
      const last = kids.length && kids[kids.length - 1].classList.contains('new') ? kids[kids.length - 1] : null;
      let shown = 0;
      kids.forEach(c => { if (c === last) return; const room = shown < 4; if (room) shown++; if (c.hidden === room) c.hidden = !room; });
      if (last) { last.hidden = false; last.classList.toggle('m-wide', shown % 2 === 0); }
      return;
    }
    const cs = getComputedStyle(grid);   // R21 mscreens: not a grid = a phone's sideways-scrolling row (mobile.css): every tile
    const cols = cs.display !== 'grid' ? kids.length : cs.gridTemplateColumns.split(' ').filter(Boolean).length || kids.length;
    const keepLast = kids.length && kids[kids.length - 1].classList.contains('new');
    kids.forEach((c, i) => {
      const room = keepLast ? (i === kids.length - 1 || i < cols - 1) : i < cols;
      if (c.hidden === room) c.hidden = !room;
    });
  };
  const fitObs = new MutationObserver(fitRow);
  fitObs.observe(grid, { childList: true });
  const sizeObs = new ResizeObserver(fitRow);
  sizeObs.observe(grid);
  // R9c: your last deck list at once (from the previous run), then the real one when the server has its cards
  const snap = decksSnapshot();
  if (snap) { await draw(false, snap); fitRow(); }
  await draw();
  fitRow();
  // rename / delete / undo anywhere: list the folder again and redraw
  const onChange = () => draw(false);
  window.addEventListener('decks-changed', onChange);
  return () => { alive = false; fitObs.disconnect(); sizeObs.disconnect(); window.removeEventListener('decks-changed', onChange); };
}

/** R15 screens-firstrun (a Constructed deck played as a duel) until 2026-12-18. 2026-12-18 owner: the quick start is always a four-player Commander game (the deck's last format is not remembered). */
const quickRivals = () => 3;

/** 0.3.3: the saved deck a recent list with unsaved changes belongs to, for Play setup; null once that deck's file has changed. */
async function editedOf(d) {
  const b = d.from ? await belongsTo(d.from, d.base, d.text, d.commanders) : null;
  return b && { file: d.from, text: d.text, base: b.base, line: d.line };
}

/** A recent list as Play setup's box takes it. 0.3.3: + the picked commander, the mark of its line of changes */
const inBox = (last, textFrom) => ({ youMode: 'paste', text: last.text, textOwn: false, textShown: last.shown || [], textLine: { line: last.line }, textCommanders: last.commanders || [], textFrom });

/** 2026-12-18 final QA (P-1): open Play setup (Commander, as always) on the last deck; its Start asks about the format. */
async function openSetup(last, query = '') {
  const textFrom = await editedOf(last);
  if (!last.file && last.text) await keepPlayBox(last.text);
  const lobby = loadLobby() || {};
  if (last.file) Object.assign(lobby, { youMode: 'mine', file: last.file });
  else if (last.text) Object.assign(lobby, inBox(last, textFrom));
  lobby.practice = false;
  saveLobby(lobby);
  location.hash = '#/play' + query;
}

/** 2026-12-18 owner: the last deck has no commander: say so and open Play setup on it with the Commander box. */
async function noCommander(last) {
  const textFrom = await editedOf(last);
  // 0.3.3 (hunt): the notice lay over Start for 8 seconds. Play setup's own note says it for a deck file (?pickcmd=1)
  if (!last.file) toast(`Pick a commander for ${last.name || 'this deck'} first.`, 'bad', 3500);
  if (!last.file && last.text) await keepPlayBox(last.text);
  const lobby = loadLobby() || {};
  if (last.file) Object.assign(lobby, { youMode: 'mine', file: last.file });
  else if (last.text) Object.assign(lobby, inBox(last, textFrom));
  lobby.practice = false;
  saveLobby(lobby);
  location.hash = '#/play?pickcmd=1';
}
const quickLabel = d => `Play my last deck vs ${quickRivals(d)} AI`;

/**
 * R8: "Resume game · turn N" for a game that is still running with you still in it; null otherwise (no game, a
 * finished game, or you are out and only the AIs play on). size: '' | 'sm' | 'lg'.
 */
export function resumeButton(g, size = '') {
  if (!g || g.kind !== 'running' || (g.out && !g.watch)) return null;
  const b = h(`<button type="button" class="btn ${size} resume" title="Go back to the table"><span class="dot" aria-hidden="true"></span> ${g.watch ? 'Resume watching' : 'Resume game'}${g.turn ? ` <span>· turn ${g.turn}</span>` : ''}</button>`);
  b.onclick = () => mountGame(lastWs());
  return b;
}

/**
 * 2026-12-18 QA F19: before the Deck Lab's draft is replaced (open another deck, New deck, Import), ask when it holds
 * unsaved work: its text (or a commander picked in the box) differs from its saved file, or it is a list never saved.
 * Save / Discard / Cancel. next = the list about to open, if it is known. Returns true when the draft may be replaced (saved, discarded or nothing to lose).
 */
export async function confirmReplaceDraft(next = null) {
  const draft = loadDraft(), at = location.hash;
  if (!draft || !String(draft.text || '').trim()) return true;
  const picks = ['commander', 'brawl', 'brawl100', 'oathbreaker'].includes(draft.format) && (draft.commanders || []).length;
  // 0.3.3 (player report): the server's reading of the list goes in too, or a pick spelled another way (a curly
  // apostrophe, a missing accent) was dropped here while Save said "Saved"
  const c = picks ? await textWithCommanders(draft.text, draft.commanders, draft.format) : { text: draft.text, kept: true };
  const text = c.text;
  if (draft.file && c.kept && await fileHolds(draft.file, text)) return true;   // (a file that is gone: the draft is the only copy, so ask)
  // 0.3.3: the list about to open is the very list in the Lab: nothing is lost
  if (next && next.text && sameList(text, (await textWithCommanders(next.text, (next.commanders || []).filter(Boolean), draft.format)).text)) return true;
  if (location.hash !== at) return false;   // 0.3.3 (lost data): on another screen by now (a slow answer): not asked there, nothing replaced
  const name = String(draft.name || '').trim() || (draft.file ? deckTitle(draft.file) : 'this list');
  const r = await dialog({
    title: `Discard changes to “${name}”?`,
    body: `<p>${draft.file ? `Your changes to <b>${esc(name)}</b> in the Deck Lab are not saved yet.` : `The list in the Deck Lab (<b>${esc(name)}</b>) is not saved yet.`} Save ${draft.file ? 'them' : 'it'} first, or discard ${draft.file ? 'them' : 'it'}?</p>`,
    buttons: [{ label: 'Cancel', value: null }, { label: 'Discard', value: 'discard', kind: 'danger' }, { label: 'Save', value: 'save', kind: 'primary' }],
    wide: true,   // 2026-12-18 final QA (P-3)
  });
  if (!r || !r.value) return false;
  if (r.value === 'discard') return true;
  const file = await saveDeckFlow(text, draft.file ? deckTitle(draft.file) : name, draft.file || null, { askName: !draft.file, base: draft.base });
  // 0.3.3 (lost data): its Recent tile went on saying "with unsaved changes" and held the list from before this save
  if (file && file === draft.file) {
    let led = null;
    try { led = (await api.check(text, draft.format || 'commander', [])).commanders || []; } catch { /* not known */ }
    recentEditSaved(file, deckTitle(file), { text, line: draft.line, over: draft.over, commanders: led }); saveDraft({ ...draft, text, base: text, line: undefined, over: undefined });
  }
  if (file && !c.kept) toast(pickLost(draft.commanders), 'bad', 9000);
  return !!file;
}

/** 0.3.3 (lost data): the question again while the draft it was asked about changes meanwhile (another window). */
export async function mayReplaceDraft(next = null) {
  const at = location.hash;
  for (;;) {
    const asked = JSON.stringify(loadDraft());
    if (!await confirmReplaceDraft(next)) return false;
    if (location.hash !== at) return false;
    if (JSON.stringify(loadDraft()) === asked) return true;
  }
}

/** tab (fb-0136): the Lab tab to open, 'cards' for the deck's pictures. */
export async function openInLab(d, tab = '') {
  // 0.3.3 (lost data): everything the server has to answer comes before the question, and the deck is opened right after it.
  // A late answer replaced what was typed in the Deck Lab meanwhile. On another screen by then: the deck is not opened.
  const at = location.hash, here = () => location.hash === at;
  try {
    if (d.file) {
      const r = await api.deckFile(d.file);
      if (r.error) throw new Error(r.error);
      if (!here() || !await mayReplaceDraft()) return;   // 2026-12-18 QA F19
      saveDraft({ name: r.name || deckTitle(d.file), file: d.file, base: r.text, text: r.text, format: 'commander', commanders: [] });   // 2026-12-18: the Lab opens on Commander anyway
    } else {
      // 0.3.3 (hunt): a recent list kept its picked commander only in the Recent entry, so the Lab opened without one; a
      // recent precon opened as an empty list
      const r = !d.text && d.precon ? await api.deckFile('precon:' + d.precon) : null;
      if (r && r.error) throw new Error(r.error);
      // 0.3.3: a saved deck's list with unsaved changes opens as that deck, so Save puts the changes into it. Only while the
      // file is what the changes started from: later it would put an old list over a newer deck, so it opens on its own
      const own = d.from ? await belongsTo(d.from, d.base, d.text, d.commanders) : null;
      const name = own ? deckTitle(d.from) : d.from ? looseName(deckTitle(d.from)) : d.name;
      if (!here() || !await mayReplaceDraft(d)) return;   // 2026-12-18 QA F19
      if (d.from && !own) toast(`The saved deck “${deckTitle(d.from)}” has changed since, and stays as it is. This list opens as “${name}”.`, '', 8000);
      saveDraft({ ...(own ? { file: d.from, base: own.base } : {}), line: d.line, name, text: r ? r.text : d.text || '', format: 'commander', commanders: (d.commanders || []).filter(Boolean) });
    }
    location.hash = '#/lab' + (tab ? '?tab=' + tab : '');
  } catch (e) {
    toast(e.message, 'bad', 10000);
  }
}

/** Open the donation page, or say the link isn't set yet. */
export function openDonate(url, placeholder = KOFI_PLACEHOLDER, what = 'donation') {
  if (!linkIsSet(url, placeholder)) {
    toast(`The ${what} link isn't set yet — the owner will add it soon. Thank you for wanting to help!`, '', 6000);
    return;
  }
  window.open(url, '_blank', 'noopener');
}
