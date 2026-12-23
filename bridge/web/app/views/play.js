// Proliferate: Play setup (lobby). Your deck, format, opponents, options; validate with /api/check; start a game.
// Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
import { api, decks, get, post } from '../common/api.js';
import { loadLobby, saveLobby, pushRecent, editedName, goOn, sameList, newLine, keepList, startsOver, rivalNames, renameRival } from '../common/store.js';
import { EMBLEMS, rivalPic, setRivalPic, picHtml, shrink } from '../common/rivalpics.js';   // fb-0153
import { h, esc, icon, deckTitle, isDeckFile, errorNotice, toast, confirmDialog, promptDialog, dialog, glyph } from '../common/ui.js';
import { deckMeta, fillDeckMeta, belongsTo, keepPlayBox } from '../common/decksave.js';
import { deckTile, keepTiles, tileBracket } from '../common/decktile.js';
import { makePicker } from '../common/picker.js';
import { savedDeckView, deckItems, goneLine, skipsLine, isGone } from '../common/saveddeck.js';
import { makeDeckEditor } from '../common/deckeditor.js';
import { startGame, gameState } from '../common/game.js';
import { resumeButton } from './home.js';
import { mountPractice } from './play-practice.js';   // R10 goldfish: Practice (goldfish) vs a dummy
import { legalInName, legalInBody, mountLegalIn } from '../common/legalin.js';   // fb-0024
import { FORMATS, FORMAT_IDS, fullLabel, formatLife, archenemyLife, generatesDecks, mountVariantOptions, variantBody, likelyFormat } from './formats.js';   // R10 formats; 2026-12-18 final QA (P-1): + likelyFormat
/** 2026-12-18 final QA (P-8): what a screen says when nothing answers (the app shell says the same). */
const STOPPED = { message: "Proliferate's server has stopped. Close this window and start Proliferate again (or Try again if it was only restarting)." };

const AVATAR = ['#8cc8f2', '#f39a7c', '#8ccf9a'];
// R10 value pack: Forge's AI profiles (res/ai/*.ai); the server's /api/ai/styles says which this Forge has.
const STYLE_FALLBACK = [
  { id: 'Default', about: 'Balanced: Forge\'s usual AI.' },
  { id: 'Cautious', about: 'Careful: trades and counters less, holds back tricks, rarely attacks into open mana.' },
  { id: 'Reckless', about: 'Aggressive: attacks into trades, counters cheap spells, takes risks.' },
];
const LIFE_CHOICES = [['', 'Format'], ['40', '40'], ['30', '30'], ['20', '20'], ['custom', 'Custom']];

export async function render(view, params = {}) {
  let alive = true;
  const saved = loadLobby() || {};
  // Home's mode tiles open this page with ?format=commander|constructed
  if (FORMAT_IDS.includes(params.format)) {   // R10 formats: also brawl, brawl100, oathbreaker
    if (saved.format !== params.format) saved.oppCount = params.format === 'commander' ? 3 : 1;
    // R14 final (owner: "Home says 4-player Commander, but it only shows me 2 opponents"): Home's Commander tile is
    // the four-player pod, so it always opens with 3 rivals (the count stays one click away in the Rivals panel)
    if (params.format === 'commander' && params.variant == null) saved.oppCount = 3;
    saved.format = params.format;
  }
  if (params.variant != null) {   // R10 formats: Home's "Team battle" opens ?variant=team
    saved.variant = ['planechase', 'archenemy', 'team'].includes(params.variant) ? params.variant : '';
    if (saved.variant === 'team') saved.oppCount = 3;
  }
  // R15 final-shell: a Home tile (?format=...) opens what it says, whatever was played last: Duel = 1 rival at the
  // format's 20 life, Commander = 3 rivals, Team battle = the 2-vs-2; no variant unless the link names one, and never
  // Practice (that stays an explicit choice: the Practice button, or ?practice=1). Before, Practice or Team battle from
  // the last game came along (Duel opened as "Start practice"; Team battle carried into Brawl blocked Start).
  if (FORMAT_IDS.includes(params.format) || params.variant != null) {
    if (params.format === 'constructed' && params.variant == null) saved.oppCount = 1;
    if (params.variant == null) saved.variant = '';
    saved.life = '';
    if (params.practice !== '1' && params.practice !== 'true') saved.practice = false;
  }
  // 2026-12-18 owner ("every single time it loads ... it should automatically load into a commander setup"): Play setup
  // opens on Commander, the format's life (40) and 3 rivals by every route that names no format: the left menu, Home's
  // Play, Deck Lab's "Play this deck", a game's "New game", after a restart. The format, variant, starting life and
  // rival count picked here last time are never carried over (a Constructed game played once left every later game at
  // 20 life with no command zone). Only a link that names a format (?format=..., Home's tiles, Deck Lab in another
  // format) opens something else. Deck choices, AI styles and the other options are still remembered.
  if (!FORMAT_IDS.includes(params.format)) {
    saved.format = 'commander';
    saved.life = '';
    if (params.variant == null) { saved.variant = ''; saved.oppCount = 3; }
    // 2026-12-18 QA P1: nor Practice (it came back on every visit after one Practice game, showing no rivals)
    if (params.practice !== '1' && params.practice !== 'true') saved.practice = false;
  }
  if (params.duel === '1' && saved.format === 'commander') { saved.oppCount = 1; saved.life = '20'; saved.variant = ''; }   // R30 screens: Home's Duel on a phone (the Duel Commander preset)
  const st = {
    format: saved.format || 'commander',
    youMode: saved.youMode || 'mine',
    file: saved.file || null,
    precon: saved.precon || null,
    text: saved.text || '',
    // 0.3.3 (formats audit #11): the commander picked for a pasted list comes back with it (it "had no commander" next visit)
    textCommanders: Array.isArray(saved.textCommanders) ? saved.textCommanders.filter(x => typeof x === 'string') : [],
    textFrom: saved.textFrom && typeof saved.textFrom.file === 'string' ? saved.textFrom : null,   // 0.3.3: the saved deck the pasted list came from {file, text, base: what the file held}
    textLine: { here: !!(saved.textLine || {}).here, ...goOn(saved.textLine || {}) },   // 0.3.3 (lost data): the mark of the list in the box: two lists with one commander are told apart in Recent decks
    oppCount: saved.oppCount || (saved.format === 'constructed' ? 1 : 3),
    opps: saved.opps || [],
    seed: '',   // 0.3.3 (formats audit #11): a seed is for one setup (it stayed, so every later game had the same shuffles)
    strongAi: !!saved.strongAi,
    // R10 value pack: AI personality per rival, starting life, AI mulligans, bracket-matched random decks
    styles: Array.isArray(saved.styles) ? saved.styles.slice(0, 3) : [],
    life: typeof saved.life === 'string' ? saved.life : '',
    customLife: Number(saved.customLife) > 0 ? Number(saved.customLife) : 25,
    aiMulligans: saved.aiMulligans !== false,
    matchBracket: !!saved.matchBracket,
    tableBracket: [2, 3].includes(saved.tableBracket) ? saved.tableBracket : 0,   // 0.3.4 (fb-0124): the bracket picked for the table (0 = none)
    spreadAttacks: saved.spreadAttacks === true,   // 0.3.4 (fb-0119, fb-0186): "AI attacks: Spread around"
    // R10 formats: variant (planechase / archenemy / team), the Archenemy's seat, planar and scheme decks
    variant: typeof saved.variant === 'string' ? saved.variant : '',
    archenemySeat: Number(saved.archenemySeat) || 0,
    planarDeck: saved.planarDeck || 'random',
    schemeDeck: saved.schemeDeck || 'random',
    practice: saved.practice,   // R15 final-shell: undefined = the saved lobby's (views/play-practice.js)
  };
  // 2026-12-18 QA M1: the starting life is the Duel Commander preset's 20 (chip or Home's Duel), not one the player
  // picked with 40 / 30 / 20 / Custom: it applies to a one-on-one game only (see dropDuel)
  let duelLife = st.format === 'commander' && st.oppCount === 1 && st.life === '20';
  for (let i = 0; i < 3; i++) st.styles[i] = st.styles[i] || 'Default';
  for (let i = 0; i < 3; i++) st.opps[i] = Object.assign({ mode: 'random', precon: null, text: '', file: null, lost: null }, st.opps[i] || {});   // file = a deck of yours; lost = that deck when it is gone

  view.classList.add('wide');
  view.innerHTML = `
    <div class="page-head">
      <div><div class="eyebrow">New game</div><h1>Set up your table</h1><p>Pick your deck and your opponents. Forge (the rules engine inside Proliferate) plays every other seat and enforces every rule.</p></div>
      <div class="actions"><div class="seg" role="group" aria-label="Format">
        ${FORMATS.map(f => `<button type="button" data-format="${f.id}" title="${f.long || f.label}">${f.label}</button>`).join('')}</div></div>
    </div>
    <div id="gameResume"></div>
    <div id="loading" class="panel"><div class="row"><span class="spinner"></span><span id="loadingText">Loading decks…</span></div></div>
    <div class="setup2" id="setup" hidden>
      <section class="panel" aria-labelledby="h-you">
        <div class="panel-title"><h2 id="h-you"><span class="step-num">1</span>Your deck</h2>
          <div class="seg" role="tablist" aria-label="Deck source">
            <button type="button" role="tab" data-you="mine">My decks</button>
            <button type="button" role="tab" data-you="paste">Paste a list</button>
            <button type="button" role="tab" data-you="precon">Precon</button></div></div>
        <div id="legalIn" hidden></div><!-- fb-0024 -->
        <div data-pane="mine"></div>
        <div data-pane="paste" hidden></div>
        <div data-pane="precon" hidden></div>
        <div id="fmtNote" class="small dim" style="margin-top:10px" hidden></div><!-- R15 shell-polish: Brawl / Oathbreaker with no fitting deck -->
        <div id="savedNotes" hidden></div>
        <div id="youNote" style="margin-top:12px"></div>
      </section>
      <div class="setup-row">
        <section class="panel" aria-labelledby="h-opp">
          <div class="panel-title"><h2 id="h-opp"><span class="step-num">2</span>Rivals</h2>
            <div class="opp-count"><span class="dim small" id="oppNote"></span>
              <div class="seg" role="group" aria-label="Number of rivals"><button type="button" data-count="1">1</button><button type="button" data-count="2">2</button><button type="button" data-count="3">3</button></div></div></div>
          <div id="opps"></div>
        </section>
        <section class="panel" aria-labelledby="h-opt">
          <div class="panel-title"><h2 id="h-opt"><span class="step-num">3</span>Options</h2></div>
          <div class="opt-grid">
            <div class="opt-line"><span class="opt-label" id="lifeLbl" title="Every player starts with this much life. Format = 40 in Commander, 20 in Constructed.">Starting life</span>
              <div class="seg" role="group" aria-labelledby="lifeLbl" id="lifeSeg">${LIFE_CHOICES.map(([v, l]) => `<button type="button" data-life="${v}">${l}</button>`).join('')}</div>
              <input type="number" id="customLife" min="1" max="999" value="${esc(st.customLife)}" aria-label="Custom starting life" style="width:70px" hidden></div>
            <div class="opt-line opt-sw">
              <button type="button" class="btn sm" id="duelPreset" title="One rival, 20 life each: the Duel Commander setup">Duel Commander (20 life)</button><span class="sr-only" id="lifeNote" aria-live="polite"></span>
              <label class="small" id="matchWrap" style="display:inline-flex;align-items:center;gap:8px"><span class="opt-label">Bracket of random AI decks</span><select id="tableBracket"><option value="">Any</option><option value="mine">Same as my deck</option><option value="2">Bracket 2</option><option value="3">Bracket 3</option></select></label><!-- 0.3.4 (fb-0124): was the switch "Match AI decks to my bracket". 2 and 3 only: one precon reads as 4 and one as 5 -->
            </div>
            <p class="small dim opt-help" id="matchNote" hidden></p>
            <div class="opt-line" id="spreadLine" hidden><span class="opt-label" id="spreadLbl">AI attacks</span><div class="seg" role="group" aria-labelledby="spreadLbl"><button type="button" data-spread="0">Strongest player</button><button type="button" data-spread="1">Spread around</button></div></div><!-- 0.3.4 (fb-0119, fb-0186) -->
            <p class="small dim opt-help" id="spreadNote" hidden>AI opponents usually attack whoever has the strongest board. Now they look more at where their attack does something, so attacks are spread more. They can still attack you.</p>
            <div id="variantOpts"></div>
            <div class="opt-line ph-only m-ai-line"><span class="opt-label">AI difficulty</span><div class="seg" role="group" aria-label="AI difficulty"><button type="button" data-ai="std">Standard</button><button type="button" data-ai="strong">Strong</button></div></div><!-- R29 screens: on a phone the difficulty lives here (the start bar is one row) -->
            <details class="opt-more" id="optMore"><summary class="small">More options</summary>
              <div class="opt-line opt-sw">
                <label class="opt-seedf" title="The same seed and decks give the same shuffles, so a game can be replayed."><span class="opt-label">Seed</span><input type="number" id="seed" placeholder="Random" value="${esc(st.seed)}" style="width:96px"></label><span class="small" id="seedNote" hidden>Same shuffles each time you use this number: empty the box for a random hand</span>
                <label class="switch small" title="Off: the AI always keeps its opening hand (an easier game)."><input type="checkbox" id="aiMull"><span class="track"></span><span>AI mulligans</span></label>
              </div></details>
            <div class="opt-house" id="houseBox" role="group" aria-labelledby="hrLbl"><!-- 2026-12-17: house rules, per game, never remembered -->
              <div class="opt-line opt-sw"><span class="opt-label" id="hrLbl">House rules</span>
                <label class="switch small" title="Rule 0: play cards from the format's banned list in YOUR deck, by agreement. AI rivals keep legal decks. Off again for every new setup."><input type="checkbox" id="houseRules"><span class="track"></span><span>Allow banned cards</span></label></div>
              <p class="small dim opt-help" id="houseNote">Rule 0, by agreement: your deck may use cards from the banned list. AI rivals keep legal decks. These games count apart from your win–loss record.</p>
            </div>
          </div>
        </section>
      </div>
    </div>
    <div class="start-bar" id="startBar" hidden>
      <div class="sb-group"><span class="sb-label">AI difficulty</span>
        <div class="seg" role="group" aria-label="AI difficulty"><button type="button" data-ai="std">Standard</button><button type="button" data-ai="strong" title="Forge's look-ahead AI: finds better lines, takes longer to act">Strong</button></div></div>
      <div class="summary" id="summary"></div>
      <div id="startErr" class="small" style="color:var(--bad);max-width:360px"></div>
      <button class="btn lg" id="watchAi" disabled title="Forge's AI plays this deck while you watch from behind its seat (its hand face up), against the same opponents. You can pause, change the speed and leave at any time.">${icon('hand')} Watch AI play it</button><!-- R18 watch -->
      <button class="btn lg primary" id="start" disabled>${icon('play')} Start game</button><!-- R15 screens-settings: enabled by summary() once the setup is ready (a click before that hit practice = null) -->
    </div>`;

  const $ = s => view.querySelector(s);
  // 0.3.3 (hunt): a format (or any other choice) clicked while this screen still loads did nothing: it is shown as chosen at
  // once and applied as soon as the screen is ready (replayEarly, below)
  const early = [];
  let ready = false;
  view.addEventListener('click', e => {
    const b = ready ? null : e.target.closest('[data-format], [data-you], [data-count], [data-life], [data-ai]');
    if (!b) return;
    e.stopPropagation(); e.preventDefault();
    early.push(b);
    for (const x of b.parentElement.children) if (x !== b) x.removeAttribute(b.dataset.you ? 'aria-selected' : 'aria-pressed');
    b.setAttribute(b.dataset.you ? 'aria-selected' : 'aria-pressed', 'true');
  }, { capture: true });
  const replayEarly = () => { ready = true; for (const b of early.splice(0)) if (b.isConnected) b.click(); };
  // R8: a game that is still running with you in it gets a slim "Resume" strip; finished games show nothing here
  const showGame = g => {
    const box = $('#gameResume');
    if (!box || !view.isConnected) return;
    const b = resumeButton(g, 'sm');
    if (!b) { box.replaceChildren(); return; }
    b.classList.add('primary');
    const strip = h(`<div class="resume-strip" role="status"><span class="grow"><b>${g.watch ? 'The game you were watching' : 'Your game'} is still running${g.turn ? ` (turn ${g.turn})` : ''}.</b>
      <span class="dim">Resume it, or set up a new one below (starting a new game asks before ending it).</span></span></div>`);
    strip.appendChild(b);
    box.replaceChildren(strip);
  };
  gameState().then(showGame);
  let data;
  try {
    // R15 screens-settings: list the folder again on every visit (force), so a deck dropped into (or removed from) the
    // decks folder while the app runs shows up here; the session cache kept the first list until a reload
    data = await decks(true, i => { const t = $('#loadingText'); if (t) t.textContent = `Loading the card database… ${i}s`; });
  } catch (e) {
    if (!view.isConnected) return;
    // R15 screens-settings: a server that did not answer (busy, restarting) gets a Try again button (it was a dead end)
    // 2026-12-18 final QA (P-8): nothing answers at all: say the server has stopped (as the app shell does)
    $('#loading').outerHTML = errorNotice(e && e.kind === 'offline' ? STOPPED : e, e && e.kind === 'missing' ? '' : '<div style="margin-top:8px"><button type="button" class="btn sm" id="playRetry">Try again</button></div>');
    const retry = $('#playRetry');
    if (retry) retry.onclick = () => window.dispatchEvent(new HashChangeEvent('hashchange'));   // the router draws Play again
    return;
  }
  if (!view.isConnected) return;
  $('#loading').remove();
  $('#setup').hidden = false;
  $('#startBar').hidden = false;
  const precons = data.precons || [];
  let styles = STYLE_FALLBACK;
  try { const r = await get('/api/ai/styles'); if (r && r.ok && Array.isArray(r.styles) && r.styles.length) styles = r.styles; } catch { /* older server: the three basic styles */ }
  if (!view.isConnected) return;
  st.styles = st.styles.map(x => (styles.some(y => y.id === x) ? x : 'Default'));
  const preconItems = precons.map(p => ({ value: p.name, label: p.name, colors: p.colors || '' }));
  const fmt = () => st.format;
  // 2026-12-17 house rules: "Allow banned cards" for this game only: OFF on every new Play setup, never saved with the lobby
  let houseRules = false;
  const oppEds = [], oppViews = [];
  let booted = false;
  let practice = null;   // R10 goldfish: views/play-practice.js
  // 0.3.3 (lost data): what the app put in the box (a deck from the Lab, a deck to fix). Changed since = the player's own list (keepPlayBox)
  const boxNow = () => JSON.stringify([youEd.text(), youEd.commanders || []]);
  let given = saved.textOwn === false ? JSON.stringify([st.text, st.textCommanders]) : null;
  const shownNow = () => (youEd.fresh() ? (youEd.result.commanders || []).filter(Boolean) : youEd.text() === st.text ? saved.textShown || [] : []);
  /** A deck file's list takes the box, where its problems can be fixed; what was typed there goes to Recent decks. */
  async function putInBox(file, text) {
    persist();
    await keepPlayBox(text);
    setYouMode('paste');
    st.textFrom = { file, text, base: text, ...goOn() }; st.textLine = goOn();
    youEd.setText(text);
    given = boxNow();
    await youEd.check();
  }
  // 0.3.3 (lost data): two windows share this setup, and a click in one replaced a list typed in the other. The list that loses
  // its place goes to Recent decks; not one that was there when this screen opened, nor one the app put there. win = whose setup it is
  let other = false;
  const win = newLine();
  const boxes = l => [{ text: l.text, commanders: l.textCommanders, shown: l.textShown, file: l.textFrom && l.textFrom.file, format: l.format, own: l.textOwn !== false, line: (l.textLine || {}).line },
    ...(l.opps || []).map(o => ({ text: (o || {}).text, commanders: (o || {}).commanders, format: l.format, own: true, line: (o || {}).line }))];
  const opened = boxes(saved);
  const putAside = (from, to) => boxes(from).forEach((b, i) => {
    if (b.own && ![...boxes(to), ...opened].some(x => sameList(x.text, b.text))) keepList({ ...b, commanders: b.commanders || [], shown: b.shown || [] }, `${from.win || 'play'}-${i}/${b.line || ''}`);   // with the list's own mark: another list from there is no newer version
  });
  const theirs = e => { if (e.key === 'stackwise.lobby') other = true; };
  window.addEventListener('storage', theirs);
  const persist = () => {
    const l = lobbyNow(), o = other ? loadLobby() : null;
    other = false;
    if (o && o.win !== win) putAside(o, l);
    saveLobby(l);
  };
  const lobbyNow = () => ({ ...st, win, text: youEd.text(), textOwn: boxNow() !== given, textShown: shownNow(), textCommanders: [...(youEd.commanders || [])], opps: st.opps.map((o, i) => ({ ...o, ...oppList(i) })) });
  // 0.3.3 (hunt): a rival's pasted list keeps the commander picked for it (only its text was kept)
  const oppList = i => (oppEds[i] ? { text: oppEds[i].text(), commanders: [...(oppEds[i].commanders || [])] } : { text: st.opps[i].text, commanders: st.opps[i].commanders || [] });

  // ---------------------------------------------------------------- your deck
  let myFiles = (data.mine || []).filter(isDeckFile);
  if (st.file && !myFiles.includes(st.file)) st.file = null;   // the lobby's deck was deleted or renamed outside the app
  // R24 final: exactly one deck in the library and none chosen: it is the deck (the bar said "You: Choose a deck")
  if (!st.file && myFiles.length === 1) st.file = myFiles[0];
  // ... and a first visit with no decks opened (and saved) Precon: with no precon picked, show the new deck instead
  if (myFiles.length === 1 && st.youMode === 'precon' && !st.precon) st.youMode = 'mine';
  // R14 shell: first run (no deck files, nothing chosen before): open on Precon so a new player can start at once
  if (!myFiles.length && !saved.youMode && precons.length) st.youMode = 'precon';
  const mineGrid = makeDeckGrid(view.querySelector('[data-pane="mine"]'), myFiles,
    { selected: st.file, onPick: v => { st.file = v; drawSavedNotes(true); persist(); summary(); } });
  fillDeckMeta(myFiles, f => mineGrid.refresh(f), () => alive && view.isConnected);
  // R8: rename / delete / undo from a tile: list the folder again; the selection follows a renamed deck
  const onDecks = async e => {
    const { kind, file, to } = e.detail || {};
    if (kind === 'rename') for (const o of st.opps) { if (o.file === file) o.file = to; if (o.lost === file) o.lost = to; }
    try { myFiles = ((await decks()).mine || []).filter(isDeckFile); } catch (err) { toast(err.message, 'bad'); return; }
    if (!alive || !view.isConnected) return;
    if (kind === 'rename' && st.file === file) st.file = to;
    if (st.file && !myFiles.includes(st.file)) st.file = null;
    if (!st.file && myFiles.length === 1) st.file = myFiles[0];   // R24 final: the one deck left
    mineGrid.setFiles(myFiles, st.file);
    fillDeckMeta(myFiles, f => mineGrid.refresh(f), () => alive && view.isConnected);
    settleOpps(true);
    oppViews.forEach(v => v && v.redraw());
    drawSavedNotes(true);
    persist(); summary();
  };
  /**
   * 0.3.3: a rival's saved deck that is gone. Remembered from an earlier visit: a random precon and a line that says so, as in
   * Test vs AI. Gone while this page is open: nothing is put in its place, the seat asks for another deck. Back (Undo): it
   * is the seat's deck again.
   */
  function settleOpps(open = false) {
    for (const o of st.opps) {
      if (o.file && !myFiles.includes(o.file)) {
        if (o.mode === 'mine') { o.lost = o.file; if (!open) o.mode = 'random'; }
        o.file = null;
      } else if (o.lost && !o.file && myFiles.includes(o.lost) && (o.mode === 'random' || o.mode === 'mine')) { o.file = o.lost; o.mode = 'mine'; o.lost = null; }
    }
  }
  settleOpps();
  window.addEventListener('decks-changed', onDecks);
  // 2026-12-18 final QA (P-5): a pasted list is kept with the lobby as it changes (the Paste tab was remembered with an
  // empty box: the list was saved only when something else was changed, e.g. not after the pick-commander flow)
  const youEd = makeDeckEditor(view.querySelector('[data-pane="paste"]'), { format: fmt, rows: 14, label: 'Your deck list', onResult: () => { summary(); if (booted) persist(); } });
  view.querySelector('[data-pane="paste"]').addEventListener('beforeinput', e => { if (e.target.matches('textarea.list') && startsOver(e)) { st.textLine = { here: true, ...goOn() }; if (st.textFrom) Object.assign(st.textFrom, { here: true, ...goOn() }); } });   // another list from here on
  youEd.setText(st.text, st.textCommanders);
  if (st.text) youEd.check();
  const preconPane = view.querySelector('[data-pane="precon"]');
  preconPane.innerHTML = `<div class="deck-filters">${colourFilter()}</div><div class="precon-list"></div>`;
  const youPrecon = makePicker(preconPane.querySelector('.precon-list'), preconItems,
    { selected: st.precon, placeholder: `Search ${precons.length} precons…`, label: 'Precons', maxHeight: 360, choose: `Choose a precon (${precons.length})`,
      onPick: v => { st.precon = v; persist(); summary(); } });
  wireColourFilter(preconPane, want => youPrecon.setItems(preconItems.filter(p => [...want].every(c => (p.colors || '').includes(c)))));

  const youMine = mineGrid.input;
  function setYouMode(m, focus = false) {
    st.youMode = m;
    view.querySelectorAll('[data-you]').forEach(b => b.setAttribute('aria-selected', String(b.dataset.you === m)));
    view.querySelectorAll('[data-pane]').forEach(p => { p.hidden = p.dataset.pane !== m; });
    $('#youNote').innerHTML = '';
    persist(); summary();
    // QA #32: picking "Precon" (or "My decks") puts the cursor in its search box, so typing filters at once
    // R23 shell: not on a touch screen: the focus would pop the phone's keyboard up over the list just to switch tabs
    if (focus && !document.documentElement.classList.contains('touch')) (m === 'precon' ? youPrecon.input : m === 'mine' ? youMine : null)?.focus();
  }
  view.querySelectorAll('[data-you]').forEach(b => b.onclick = () => setYouMode(b.dataset.you, true));

  // R15 final-shell: options that do not fit the current setup go back to the default instead of blocking Start (it
  // answered with a red note until the variant was changed by hand). Returns what changed, for one toast.
  function fixSetup(format = st.format) {
    const out = [];
    if (st.variant === 'team' && generatesDecks(format)) { st.variant = ''; out.push(`Team battle plays with Commander or Constructed decks, so it is off in ${fullLabel(format)}.`); }
    if (st.variant === 'team' && st.practice) { st.variant = ''; out.push('Team battle needs 3 AI seats, so it is off in Practice.'); }
    if (!(st.oppCount >= 1 && st.oppCount <= 3)) st.oppCount = format === 'commander' ? 3 : 1;
    if (st.variant === 'team') st.oppCount = 3;
    if (st.variant === 'archenemy' && st.archenemySeat > (st.practice ? 1 : st.oppCount)) st.archenemySeat = 0;   // that seat is gone: you are the Archenemy
    return out;
  }
  const fixNote = out => { if (out.length) toast(out.join(' ')); };
  fixNote(fixSetup());

  // ---------------------------------------------------------------- opponents
  let AI_NAMES = rivalNames();
  /** fb-0148: the pencil beside a rival's name. */
  async function renameOpp(i) {
    for (let v = AI_NAMES[i], why = ''; ;) {
      v = await promptDialog('Rename this opponent', 'Name', v, 'Save', why || 'Leave it empty to get the first name back.');
      if (v == null || !alive) return;
      why = renameRival(i, v);
      if (!why) break;
    }
    oppEds.forEach((e, j) => { if (e) Object.assign(st.opps[j], oppList(j)); });
    AI_NAMES = rivalNames();
    drawOpps(); summary(); varUi.redraw();
    view.querySelectorAll('[data-rename]')[i]?.focus();
  }
  /** fb-0153: the round picture beside a rival's name: the letter, an emblem, or a picture from this PC. */
  function pickPic(i) {
    const now = rivalPic(i), own = now && !Object.keys(EMBLEMS).includes(now), letter = esc([...AI_NAMES[i]][0].toUpperCase());
    const b = (v, label, html) => `<button type="button" data-v="${v}" style="background:${AVATAR[i]}" aria-pressed="${v === now}" title="${label}" aria-label="${label}">${html}</button>`;
    dialog({
      title: `A picture for ${AI_NAMES[i]}`,
      body: `<div class="rv-pick">${b('', 'The first letter', letter)}${Object.keys(EMBLEMS).map(k => b(k, k, picHtml(k))).join('')}${own ? b(now, 'Your picture', picHtml(now)) : ''}</div>
        <label class="btn sm">${icon('import', 'sm')} Choose a picture of your own…<input type="file" accept="image/*" hidden></label>
        <p class="small dim" style="margin-top:10px">Your own picture stays on this device. Nobody else sees it.</p>`,
      buttons: [{ label: 'Close', value: false, kind: 'primary' }],
      onOpen: d => {
        const use = v => {
          setRivalPic(i, v); d.close();
          if (!alive) return;
          const a = view.querySelectorAll('[data-pic]')[i];
          if (a) { a.innerHTML = picHtml(v) || letter; a.focus(); }
        };
        d.querySelectorAll('.rv-pick > button').forEach(x => x.onclick = () => use(x.dataset.v));
        d.querySelector('[type=file]').onchange = async e => {
          const f = e.target.files[0]; e.target.value = '';
          if (!f) return;
          try { use(await shrink(f)); } catch { toast('That file could not be read as a picture. Try a JPG or PNG.', 'bad'); }
        };
      },
    });
  }
  let varUi = { redraw() {} };   // R10 formats: the variant options (mounted below)
  function drawOpps() {
    const box = $('#opps');
    box.innerHTML = '';
    view.querySelectorAll('[data-count]').forEach(b => b.setAttribute('aria-pressed', String(+b.dataset.count === st.oppCount)));
    for (let i = 0; i < st.oppCount; i++) {
      const o = st.opps[i];
      const el = h(`<div class="opp">
          <div class="opp-head"><button type="button" class="avatar" data-pic style="background:${AVATAR[i]}" title="Change the picture" aria-label="Change ${esc(AI_NAMES[i])}'s picture">${picHtml(rivalPic(i)) || esc([...AI_NAMES[i]][0].toUpperCase())}</button><b class="nowrap">${esc(AI_NAMES[i])} <button type="button" class="opp-rename" data-rename title="Rename" aria-label="Rename ${esc(AI_NAMES[i])}">${glyph('pencil', 'sm')}</button> <span class="dim small">· AI</span></b>
            <div class="seg" role="group" aria-label="${esc(AI_NAMES[i])}'s deck">
              <button type="button" data-m="random" title="A random precon">Random</button><button type="button" data-m="precon" title="Pick a precon">Precon</button><button type="button" data-m="mine" title="Pick one of your saved decks">My decks</button><button type="button" data-m="paste" title="Paste a list">Paste</button></div></div>
          <div class="opp-sub"><select data-style class="opp-style-sel" aria-label="${esc(AI_NAMES[i])}'s personality">${styles.map(x => `<option value="${esc(x.id)}" ${x.id === st.styles[i] ? 'selected' : ''} title="${esc(x.about || '')}">${esc(x.name || x.id)}</option>`).join('')}</select>
          <div data-o="random" class="small dim">${icon('shuffle', 'sm')} <span data-randnote>A random precon (of ${precons.length}), picked at the start.</span></div>
          </div>
          <p class="small opp-lost" role="status" style="color:var(--warn);margin:6px 0 0" hidden></p>
          <div data-o="precon" hidden></div>
          <div data-o="mine" hidden><div class="opp-mine"></div><div class="opp-check"></div><p class="small dim opp-cmdr" style="margin:6px 0 0" hidden></p></div>
          <div data-o="paste" hidden></div>
        </div>`);
      box.appendChild(el);
      // 0.2.4 import audit: one line under the picked precon naming the cards Forge's AI never plays (AI:RemoveDeck:All)
      el.querySelector('[data-rename]').onclick = () => renameOpp(i);
      el.querySelector('[data-pic]').onclick = () => pickPic(i);
      const skipNote = document.createElement('div');
      skipNote.className = 'small dim ai-skips';
      skipNote.dataset.o = 'precon';   // shown with the precon picker only (setMode)
      el.querySelector('[data-o="precon"]').after(skipNote);
      const showSkips = v => {
        skipNote.textContent = '';
        if (!v) return;
        api.deckFile('precon:' + v).then(f => {
          if (o.precon !== v || !f) return;
          skipNote.textContent = skipsLine(AI_NAMES[i], f.aiSkips);
        }).catch(() => {});
      };
      const oppPicker = makePicker(el.querySelector('[data-o="precon"]'), preconItems, { selected: o.precon, placeholder: 'Search precons…', label: `Precon for ${AI_NAMES[i]}`, maxHeight: 190, choose: `Choose a precon for ${AI_NAMES[i]}`,
        onPick: v => { o.precon = v; persist(); summary(); showSkips(v); } });
      if (o.mode === 'precon') showSkips(o.precon);
      const sel = el.querySelector('[data-style]');
      const about = () => { sel.title = `AI personality: ${(styles.find(x => x.id === sel.value) || {}).about || ''}`; };
      sel.onchange = () => { st.styles[i] = sel.value; about(); persist(); summary(); };
      about();
      oppEds[i] = makeDeckEditor(el.querySelector('[data-o="paste"]'), { format: fmt, rows: 6, label: `${AI_NAMES[i]}'s deck list`, onResult: () => { summary(); if (booted) persist(); } });   // P-5
      el.querySelector('[data-o="paste"]').addEventListener('beforeinput', e => { if (e.target.matches('textarea.list') && startsOver(e)) o.line = newLine(); });   // another list from here on
      oppEds[i].setText(o.text, o.commanders || []);
      if (o.mode === 'paste' && o.text) oppEds[i].check();
      // 0.3.3 (players asked): one of your own saved decks. Its file is remembered and played, so it is always the deck as saved
      const check = savedDeckView(el.querySelector('.opp-check'), { format: fmt });
      let minePick = null, asks = 0;
      const drawLost = () => {
        const lost = el.querySelector('.opp-lost');
        lost.textContent = !o.lost ? '' : o.mode === 'random' ? goneLine(deckTitle(o.lost), AI_NAMES[i]) : o.mode === 'mine' ? `${deckTitle(o.lost)} is not in your decks any more. Pick another deck for ${AI_NAMES[i]}.` : '';
        lost.hidden = !lost.textContent;
      };
      // Constructed: said here in one line, where your own deck gets the question (commanderDeckOk)
      const showCheck = async asked => {
        const line = el.querySelector('.opp-cmdr'), my = ++asks; line.hidden = true;
        const c = await asked;
        if (st.format !== 'constructed' || !c || !c.result || !c.result.ok) return;
        const r = await api.check(c.text, 'commander', []).catch(() => null);
        if (!alive || my !== asks || o.mode !== 'mine' || st.format !== 'constructed' || !r || !(r.commanders || []).length) return;
        line.textContent = `This is a Commander deck. In Constructed, ${AI_NAMES[i]} plays it with ${r.commanders.join(' and ')} shuffled into the deck.`;
        line.hidden = false;
      };
      const drawMine = () => {
        const box = el.querySelector('.opp-mine'), items = deckItems(myFiles);
        drawLost();
        if (!items.length) { minePick = null; box.innerHTML = '<p class="small dim" style="margin:6px 0 0">You have no saved decks yet. <a href="#/decks?new=1">Import a list</a> in the Deck Library, or choose Paste.</p>'; return; }
        if (!minePick) minePick = makePicker(box, items, { selected: o.file, placeholder: `Search ${items.length} of your decks…`, label: `Your deck for ${AI_NAMES[i]}`, maxHeight: 190, choose: `Choose one of your decks for ${AI_NAMES[i]}`,
          onPick: v => { o.file = v; o.lost = null; drawLost(); persist(); summary(); showCheck(check.show(v)); } });
        else { minePick.setItems(items); minePick.set(o.file); }
      };
      oppViews[i] = { read: check.read, recheck: () => showCheck(check.recheck()), redraw: () => { drawMine(); if (el.querySelector('[data-m][aria-pressed="true"]')?.dataset.m !== o.mode) setMode(o.mode); else if (o.mode === 'mine') showCheck(check.show(o.file)); } };
      const setMode = (m, focus = false) => {
        o.mode = m;
        drawMine();
        if (m === 'mine') showCheck(check.show(o.file));
        el.querySelectorAll('[data-m]').forEach(b => b.setAttribute('aria-pressed', String(b.dataset.m === m)));
        el.querySelectorAll('[data-o]').forEach(p => { p.hidden = p.dataset.o !== m; });
        persist(); summary();
        if (focus && m === 'precon' && !document.documentElement.classList.contains('touch')) oppPicker.input.focus();   // QA #32 (R23 shell: no keyboard pop-up on a touch screen)
        if (focus && m === 'mine' && minePick && !document.documentElement.classList.contains('touch')) minePick.input.focus();
      };
      el.querySelectorAll('[data-m]').forEach(b => b.onclick = () => { o.lost = null; setMode(b.dataset.m, true); });
      setMode(o.mode);
    }
    drawMatchNote();
  }
  view.querySelectorAll('[data-count]').forEach(b => b.onclick = () => {
    oppEds.forEach((e, i) => { if (e) Object.assign(st.opps[i], oppList(i)); });
    st.oppCount = +b.dataset.count;
    if (st.variant === 'team' && st.oppCount !== 3) { st.variant = ''; toast('Team battle needs 3 AI seats: the variant is off now.'); }   // R10 formats
    if (st.variant === 'archenemy' && st.archenemySeat > st.oppCount) st.archenemySeat = 0;   // R15 final-shell: that seat is gone
    dropDuel();   // 2026-12-18 QA M1
    drawOpps(); persist(); summary(); drawLife();
    setTimeout(() => varUi.redraw(), 0);   // R15 final-shell: after play-practice.js has left Practice (the Archenemy list names the seats)
  });

  // ---------------------------------------------------------------- format + options
  function setFormat(f) {
    st.format = f;
    view.querySelectorAll('[data-format]').forEach(b => b.setAttribute('aria-pressed', String(b.dataset.format === f)));
    if (youEd.text().trim()) youEd.check();
    oppEds.forEach((e, i) => { if (e && st.opps[i].mode === 'paste' && e.text().trim()) e.check(); if (st.opps[i].mode === 'mine' && oppViews[i]) oppViews[i].recheck(); });
    drawLegalIn();
    persist(); summary();
    if ($('#lifeSeg')) drawLife();
  }
  const drawLegalIn = mountLegalIn($('#legalIn'), fmt, () => setFormat(st.format));   // fb-0024: the lists are checked again
  view.querySelectorAll('[data-format]').forEach(b => b.onclick = () => {
    if (b.dataset.format === st.format) return;
    oppEds.forEach((e, i) => { if (e) Object.assign(st.opps[i], oppList(i)); });   // R15 final-shell: keep pasted rival lists
    const msgs = fixSetup(b.dataset.format);   // R15 final-shell: e.g. Team battle carried into Brawl
    // Commander defaults to 3 opponents, Constructed to 1
    st.oppCount = b.dataset.format === 'commander' || st.variant === 'team' ? 3 : 1;   // R10 formats: Team battle keeps 3
    if (st.variant === 'archenemy' && st.archenemySeat > st.oppCount) st.archenemySeat = 0;
    dropDuel(true);   // 2026-12-18 QA M1: the Duel Commander preset belongs to Commander
    drawOpps();
    setFormat(b.dataset.format);
    varUi.redraw();
    fixNote(msgs);
  });
  $('#seed').oninput = () => { st.seed = $('#seed').value; persist(); summary(); };
  const setAi = strong => {
    st.strongAi = strong;
    view.querySelectorAll('[data-ai]').forEach(b => b.setAttribute('aria-pressed', String((b.dataset.ai === 'strong') === strong)));
  };
  view.querySelectorAll('[data-ai]').forEach(b => b.onclick = () => { setAi(b.dataset.ai === 'strong'); persist(); summary(); });
  // R29 screens (m06): on a phone the one-row start bar shows two lines of the summary; a tap shows all of it
  $('#summary').addEventListener('click', () => { if (document.documentElement.classList.contains('phone')) $('#startBar').classList.toggle('m-sum-open'); });
  setAi(st.strongAi);

  // ---------------------------------------------------------------- R10 value pack: life, AI mulligans, bracket matching
  /**
   * 2026-12-18 QA M1 (Duel chip, then 3 rivals, started a four-player Commander game at 20 life): the preset's 20 goes
   * back to the format's life once the game is not one-on-one any more (or, with force, on a format change). A life
   * chosen with the 40 / 30 / 20 / Custom buttons stays at any rival count. The caller redraws (drawLife).
   */
  function dropDuel(force = false) {
    if (!duelLife || (!force && st.oppCount === 1)) return;
    duelLife = false;
    if (st.life === '20') st.life = '';
  }
  function drawLife() {
    view.querySelectorAll('[data-life]').forEach(b => b.setAttribute('aria-pressed', String(b.dataset.life === st.life)));
    $('#customLife').hidden = st.life !== 'custom';
    const life = startingLife();
    const each = formatLife(st.format, st.variant, st.oppCount + 1), arch = archenemyLife(st.format, st.oppCount + 1);
    // 0.3.3 (hunt): Archenemy: the one player with the schemes starts higher
    $('#lifeNote').textContent = !life && st.variant === 'archenemy' && arch !== each
      ? `${st.archenemySeat ? `${(practice && practice.on && practice.on()) ? 'The dummy' : AI_NAMES[st.archenemySeat - 1]} starts` : 'You start'} at ${arch} life as the Archenemy, everyone else at ${each}.`
      : st.variant === 'team' ? `Each team starts at ${life || each} life.` : `Everyone starts at ${life || each} life.`;   // R10 formats
    $('#duelPreset').hidden = st.format !== 'commander';
    $('#duelPreset').setAttribute('aria-pressed', String(st.format === 'commander' && st.oppCount === 1 && life === 20));
  }
  view.querySelectorAll('[data-life]').forEach(b => b.onclick = () => { st.life = b.dataset.life; duelLife = false; drawLife(); persist(); summary(); if (st.life === 'custom') $('#customLife').focus(); });
  $('#customLife').oninput = () => { const n = Math.round(Number($('#customLife').value)); if (n >= 1 && n <= 999) { st.customLife = n; drawLife(); persist(); summary(); } };
  // R15 screens-settings: a value out of 1-999 (0, 5000, empty) was ignored but stayed in the box, so the box and the
  // summary disagreed; leaving the box shows the life that will really be used
  $('#customLife').onchange = () => { $('#customLife').value = st.customLife; };
  $('#duelPreset').onclick = () => {
    // 2026-12-18 QA M1: one rival the way the "1" button sets it (it also leaves Practice and Team battle), then 20 life.
    // duelLife marks the 20 as the preset's: it goes back to the format's life once the rival count is not 1 any more
    view.querySelector('button[data-count="1"]').click();
    st.life = '20'; duelLife = true; drawLife(); persist(); summary();
  };
  $('#houseRules').checked = false;
  $('#houseRules').onchange = e => { houseRules = e.target.checked; $('#youNote').innerHTML = ''; summary(); };
  $('#aiMull').checked = st.aiMulligans;
  if (!st.aiMulligans || st.seed !== '') $('#optMore').open = true;   // R14 final: a changed hidden option stays in view
  $('#aiMull').onchange = e => { st.aiMulligans = e.target.checked; persist(); summary(); };
  // 0.3.4 (fb-0119, fb-0186): whom the AIs attack. Only where an AI rival has two players or more to choose from (not with you as the Archenemy)
  const canSpread = () => st.oppCount > 1 && !(practice && practice.on()) && !(st.variant === 'archenemy' && !st.archenemySeat);
  function drawSpread() {
    $('#spreadLine').hidden = !canSpread();
    $('#spreadNote').hidden = !canSpread() || !st.spreadAttacks;
    view.querySelectorAll('[data-spread]').forEach(b => b.setAttribute('aria-pressed', String((b.dataset.spread === '1') === st.spreadAttacks)));
  }
  view.querySelectorAll('[data-spread]').forEach(b => b.onclick = () => { st.spreadAttacks = b.dataset.spread === '1'; persist(); drawSpread(); });
  $('#tableBracket').value = st.tableBracket ? String(st.tableBracket) : st.matchBracket ? 'mine' : '';
  $('#tableBracket').onchange = e => { st.tableBracket = Number(e.target.value) || 0; st.matchBracket = e.target.value === 'mine'; persist(); drawMatchNote(); summary(); };
  drawLife();

  function startingLife() {
    if (st.life === 'custom') return st.customLife >= 1 && st.customLife <= 999 ? st.customLife : 0;
    return Number(st.life) || 0;
  }
  /** Your deck's estimated bracket (number) or null: the tile cache for files, else POST /api/bracket (cached per deck). */
  const bracketCache = new Map();
  async function yourBracket() {
    if (st.format !== 'commander') return null;
    let spec = null, key = null;
    if (st.youMode === 'mine' && st.file) { const b = tileBracket('file:' + st.file); if (b && b.bracket) return b.applies === false ? null : b.bracket; spec = { file: st.file }; key = 'f:' + st.file; }
    else if (st.youMode === 'precon' && st.precon) { const b = tileBracket('precon:' + st.precon); if (b && b.bracket) return b.bracket; spec = { precon: st.precon }; key = 'p:' + st.precon; }
    else if (st.youMode === 'paste' && youEd.text().trim()) { spec = { text: youEd.text(), commanders: youEd.commanders || [] }; key = 't:' + youEd.text(); }
    if (!spec) return null;
    if (!bracketCache.has(key)) bracketCache.set(key, post('/api/bracket', spec).then(r => (r && r.ok !== false && r.applies !== false ? r.bracket : null)).catch(() => null));
    const v = await bracketCache.get(key);
    if (v == null) bracketCache.delete(key);   // try again next time (the card database may still be loading)
    return v;
  }
  /** 0.3.4 (fb-0124): the bracket random rivals get: the one picked for the table, your deck's ("Same as my deck"), or null. */
  const rivalBracket = async () => st.format !== 'commander' ? null : st.tableBracket || (st.matchBracket ? await yourBracket() : null);
  let matchSeq = 0;
  async function drawMatchNote() {
    const wrap = $('#matchWrap');
    if (!wrap) return;
    wrap.hidden = st.format !== 'commander';
    const my = ++matchSeq;
    const b = await rivalBracket(), mine = st.tableBracket ? await yourBracket() : b;
    if (my !== matchSeq || !view.isConnected) return;
    $('#matchNote').textContent = st.tableBracket ? `Random rivals get precons of Bracket ${b} (estimated).${mine && mine !== b ? ` Your deck reads as Bracket ${mine}.` : ''}`
      : !st.matchBracket ? ''
      : b ? `Your deck: Bracket ${b} (estimated). Random rivals get precons as close to it as there are.` : 'Pick a Commander deck to see its bracket.';
    $('#matchNote').hidden = !(st.matchBracket || st.tableBracket) || st.format !== 'commander';
    wrap.title = 'For every rival set to Random. Nearly all precons are Bracket 2 or 3 (estimated); for Bracket 4 or 5, give the rivals decks of your own.';
    view.querySelectorAll('[data-randnote]').forEach(n => {
      n.textContent = generatesDecks(st.format) ? `A random ${fullLabel(st.format)} deck, generated by Forge at the start.`   // R10 formats
        : st.tableBracket ? `A random precon of Bracket ${b}, picked at the start.`
        : st.matchBracket && b ? `A random precon close to Bracket ${b}.`
        : st.format === 'constructed' ? `A random Commander precon (100 cards, of ${precons.length}), picked at the start.`   // 2026-12-18 QA m5
        : `A random precon (of ${precons.length}), picked at the start.`;
    });
  }

  // ---------------------------------------------------------------- summary + start
  // 0.3.3 (hunt): a saved deck with changes that are not saved played as "Pasted list": it keeps its name, for as long as the box
  // still holds mostly that list (another list pasted over it is a pasted list again). Its games do not count for the saved deck
  const editedFrom = () => {
    const from = st.textFrom;
    if (!from || !from.file) return null;
    const lines = t => new Set(String(t || '').split('\n').map(l => l.trim().toLowerCase()).filter(Boolean));
    const was = lines(from.text), now = lines(youEd.text());
    let same = 0;
    for (const l of was) if (now.has(l)) same++;
    return same * 2 >= Math.max(was.size, now.size) && same ? from.file : null;
  };
  // the file has changed since (saved in the Deck Lab, replaced, gone): the list in the box is a pasted list from then on
  const sourceSame = async () => {
    const from = st.textFrom;
    if (!from) return false;
    const text = youEd.text(), b = await belongsTo(from.file, from.base, text, youEd.commanders, st.format);
    // saved meanwhile: the list in the box is the saved deck, so the deck itself is played (and its games count for it)
    if (b && b.same && st.textFrom === from && youEd.text() === text && st.youMode === 'paste' && myFiles.includes(from.file)) {
      st.textFrom = null; st.file = from.file;
      if (view.isConnected) { mineGrid.setFiles(myFiles, from.file); setYouMode('mine'); persist(); summary(); }
      return false;
    }
    if (b) return true;
    if (st.textFrom === from) { st.textFrom = null; if (booted && view.isConnected) { persist(); summary(); } }
    return false;
  };
  function youLabel() {
    if (st.youMode === 'mine') return st.file ? deckTitle(st.file) : null;
    if (st.youMode === 'precon') return st.precon;
    return youEd.text().trim() ? (editedFrom() ? editedName(deckTitle(editedFrom())) : 'Pasted list') : null;
  }
  // R15 live-modes: a start error ("Team battle ... not Standard Brawl") stayed on screen after the setup was changed to one
  // it no longer applies to; it is cleared once format, variant, rivals or Practice change
  let errSig = null;
  // 2026-12-18 QA m2: ... and once your deck changes (another file or precon, the source tab, a pasted list that checks
  // out): "Your deck needs fixing first" stayed after a good deck was picked
  const setupSig = () => [st.format, legalInName(st.format), st.variant, st.oppCount, practice && practice.on && practice.on(),
    st.youMode, st.file, st.precon, st.youMode === 'paste' && youEd.ok(), ...st.opps.slice(0, st.oppCount).map(o => `${o.mode}|${o.file}|${o.precon}`)].join('|');   // + the rivals' decks: a deck that was gone is picked again
  // 0.3.3: what the check reads out of a saved deck's file (cards under "Maybeboard" are not in the deck), as under a pasted
  // list: a file put into the decks folder by hand, or saved from a paste, never said it
  const savedNotes = savedDeckView($('#savedNotes'), { format: fmt, notesOnly: true });
  let notesFor = '';
  function drawSavedNotes(again = false) {
    const file = st.youMode === 'mine' ? st.file : null, key = file ? `${st.format}|${file}` : '';
    if (key === notesFor && !again) return;
    notesFor = key;
    savedNotes.show(file);
  }
  function summary() {
    if (!booted) return;
    drawSavedNotes();
    if (errSig != null && errSig !== setupSig()) { errSig = null; const e = $('#startErr'); if (e) e.textContent = ''; }
    const y = youLabel();
    const opp = st.opps.slice(0, st.oppCount).map((o, i) => o.mode === 'random' ? 'random' : o.mode === 'precon' ? (o.precon || 'pick a precon') : o.mode === 'mine' ? (o.file ? deckTitle(o.file) : 'pick a deck') : (oppEds[i] && oppEds[i].text().trim() ? 'pasted' : 'paste a list'));
    // R30 screens: on a phone the one-row bar says it short ("vs 3 random"); the full line is the desktop's
    const short = document.documentElement.classList.contains('phone');
    const vs = list => short && list.length > 1 && list.every(x => x === list[0]) ? `${list.length} ${esc(list[0])}` : list.map(esc).join(', ');
    $('#summary').innerHTML = `<b>${esc(fullLabel(st.format, st.variant))}</b>${legalInName(st.format) ? ` · ${legalInName(st.format)}` : ''} · ${st.oppCount + 1} players<br>You: <b>${esc(y || 'Choose a deck')}</b>
      · ${st.variant === 'team' && st.oppCount === 3 ? `with ${esc(AI_NAMES[0])} (ally, ${esc(opp[0])}) vs ${vs(opp.slice(1))}` : `vs ${vs(opp)}`}`;   // R10 formats: Team battle
    const life = startingLife();
    if (life) $('#summary').insertAdjacentHTML('beforeend', ` · ${life} life`);
    // 2026-12-17: no banned list in Constructed, so no house rule there
    { const hb = $('#houseBox'); if (hb) hb.hidden = st.format === 'constructed'; if (st.format === 'constructed' && houseRules) { houseRules = false; $('#houseRules').checked = false; } }
    if (houseRules) $('#summary').insertAdjacentHTML('beforeend', ` · <span class="sb-house">House rules: banned cards allowed</span>`);
    const note = $('#oppNote');
    if (note) note.textContent = `${st.oppCount + 1} players`;   // R14 final: the count sits right here (it was "change the number below")
    drawMatchNote();
    drawSpread();
    $('#start').disabled = !y;
    { const wb = $('#watchAi'); if (wb) { const pr = !!(practice && practice.on && practice.on()); wb.disabled = !y || pr; wb.title = pr ? 'A Practice game cannot be watched: switch Practice off' : wb.title.replace(/^A Practice.*$/, "Forge's AI plays this deck while you watch from behind its seat (its hand face up), against the same opponents."); } }   // R18 watch
    if (practice) practice.summary($('#summary'));   // R10 goldfish
    drawSeed();
    // R15 shell-polish: rivals' precons are Commander decks; in Brawl / Brawl 100 / Oathbreaker say so in one line
    if (generatesDecks(st.format) && !(practice && practice.on && practice.on()) && st.opps.slice(0, st.oppCount).some(o => o.mode === 'precon'))
      $('#summary').insertAdjacentHTML('beforeend', ` · <span class="dim">Rivals' precons are Commander decks (a casual game for them)</span>`);
    // 2026-12-18 QA m5: in Constructed, random and precon rivals play 100-card Commander precons (there are no others)
    else if (st.format === 'constructed' && !(practice && practice.on && practice.on()) && st.opps.slice(0, st.oppCount).some(o => o.mode !== 'paste' && o.mode !== 'mine'))
      $('#summary').insertAdjacentHTML('beforeend', ` · <span class="dim">Rivals play 100-card Commander precons as Constructed decks${legalInName(st.format) ? `, not ${legalInName(st.format)} decks` : ''}</span>`);
    drawFmtNote();
    // R30b: Commander (e.g. Home's Duel) with one of your decks that has no commander: the bar says so and offers the
    // same game as Constructed (Forge would otherwise ask at Start whether to play it anyway)
    const m = st.format === 'commander' && st.youMode === 'mine' && st.file && !(practice && practice.on && practice.on()) ? deckMeta(st.file) : null;
    if (m && (m.cards > 0 || m.top) && !m.commander && !(m.commanders || []).length) {
      // 2026-12-18 owner: first offer to pick the commander (Start is blocked without one); Constructed stays a choice
      // for this game only (Play setup opens on Commander again next time)
      $('#summary').insertAdjacentHTML('beforeend', `<br><span class="sb-nocmd" style="color:var(--warn)">${esc(deckTitle(st.file))} has no commander.</span>
        <button type="button" class="btn sm primary" data-pickcmd>Pick a commander</button>
        <button type="button" class="btn sm ghost" data-nocmd>${st.oppCount === 1 ? 'Play it as a Constructed duel' : 'Play it as Constructed'}</button>`);
      const p = $('#summary [data-pickcmd]');
      p.onclick = e => { e.stopPropagation(); needCommander(st.file).catch(err => toast(err.message, 'bad')); };
      const b = $('#summary [data-nocmd]');
      b.onclick = e => { e.stopPropagation(); const n = st.oppCount; view.querySelector('[data-format="constructed"]').click(); if (st.oppCount !== n) { st.oppCount = n; drawOpps(); persist(); summary(); } };   // R31 (N2): the same number of rivals
    }
  }

  /** PP, Discord Dec 23 ("my starting hand is always the same"): a number in the Seed box says what it does, beside it and next to Start (More options may be folded). */
  function drawSeed() {
    const on = st.seed !== '' && st.seed != null;
    $('#seedNote').hidden = !on;
    if (!on) return;
    const says = `<span class="sb-house">Seed ${esc(st.seed)}: same shuffles each time</span>`;
    if (document.documentElement.classList.contains('phone')) $('#summary').insertAdjacentHTML('afterbegin', `${says} · `);   // first: a phone's bar cuts its lines off
    else $('#summary').insertAdjacentHTML('beforeend', ` · ${says}`);
  }

  // R15 shell-polish: Brawl / Brawl 100 / Oathbreaker out of the box: the decks and precons here are Commander decks, so
  // nothing fits. One line under the deck picker says what the format needs and offers Paste a list / Play it anyway.
  let anyway = null;
  const fileFits = new Map();   // format|file -> true / false (from /api/check)
  const NEEDS = { brawl: 'Standard Brawl needs a 60-card deck led by a Brawl commander, Standard cards only',
    brawl100: `Brawl 100 needs a 100-card deck led by a Brawl commander, from Forge's Brawl card pool`,
    oathbreaker: 'Oathbreaker needs a 60-card deck led by a planeswalker and its signature spell' };
  function drawFmtNote() {
    const el = $('#fmtNote');
    if (!el) return;
    let show = false;
    if (generatesDecks(st.format) && st.youMode !== 'paste') {
      if (st.youMode === 'precon') show = true;
      else if (!myFiles.length) show = true;
      else if (st.file) {
        const k = st.format + '|' + st.file;
        if (fileFits.has(k)) show = fileFits.get(k) === false;
        else {
          fileFits.set(k, null);
          api.deckFile(st.file).then(f => f && !f.error ? api.check(f.text, st.format, []) : null)
            .then(r => { fileFits.set(k, r && r.ok ? r.formatLegal !== false : null); if (alive && view.isConnected) drawFmtNote(); }, () => {});
        }
      }
    }
    el.hidden = !show;
    if (!show) { el.innerHTML = ''; return; }
    const what = st.youMode === 'precon' ? 'The precons are Commander decks' : st.file && myFiles.length ? `${deckTitle(st.file)} is not one` : 'You have no deck for it yet';
    el.innerHTML = anyway === st.format
      ? `${esc(NEEDS[st.format])}. This game plays as a casual ${esc(fullLabel(st.format))} game.`
      : `${esc(NEEDS[st.format])}. ${esc(what)}. <button type="button" class="btn sm" data-fn="paste">Paste a list</button> <button type="button" class="btn sm ghost" data-fn="anyway">Play it anyway</button>`;
    const p = el.querySelector('[data-fn="paste"]'), a = el.querySelector('[data-fn="anyway"]');
    if (p) p.onclick = () => setYouMode('paste', true);
    if (a) a.onclick = () => { anyway = st.format; drawFmtNote(); };
  }

  /** 2026-12-18: the check's answer says the deck has no commander (a Commander-style format). */
  const lacksCommander = r => st.format !== 'constructed' && !!r && (r.problems || []).some(p => /^no commander/i.test(String(p)));
  /**
   * 2026-12-18 owner: one of your deck files has no commander. Its list goes into the paste box, whose Commander box
   * (common/deckeditor.js) picks one; the note says what is missing and how to keep the choice.
   */
  async function needCommander(file, text = null) {
    if (text == null) { const f = await api.deckFile(file); if (f.error) throw new Error(f.error); text = f.text; }
    await putInBox(file, text);
    $('#youNote').innerHTML = `<div class="notice warn" data-nocmd-note>${icon('crown')}<div><b>${esc(deckTitle(file))} has no commander.</b> ${/^[AEIOU]/.test(fullLabel(st.format)) ? 'An' : 'A'} ${esc(fullLabel(st.format))} game needs one: pick it in the Commander box under the list above, then press Start. To keep the choice for later, pick it in the Deck Lab and Save there.</div></div>`;
    youEd.focus && youEd.focus();
  }

  /**
   * 2026-12-18 QA (B1 follow-up): Constructed with a deck that has a commander used to start a 20-life game with the
   * commander shuffled into the library, without a word. Start asks once per deck and visit: Commander (recommended:
   * the format switches, the rival count stays, as "Play it as Constructed" keeps it the other way round) or
   * Constructed for this game. Resolves true when the format was switched to Commander (validate again).
   */
  const asConstructed = new Set();
  async function commanderDeckOk(key, name, text, commanders) {
    if (st.format !== 'constructed' || asConstructed.has(key)) return false;
    if (text != null) {   // a precon (text null) always has its commander
      let r = null;
      try { r = await api.check(text, 'commander', commanders || []); } catch { return false; }   // no answer: play as asked
      if (!r || !(r.commanders || []).length) return false;
    }
    const d = await dialog({ title: `${name} is a Commander deck`, wide: true,   // 2026-12-18 final QA (P-3): Cancel was cut off
      body: `<p>This is a Commander deck. Play it as Commander (recommended) or as Constructed: ${esc(startingLife() || 20)} life, no command zone?</p>`,
      buttons: [{ label: 'Cancel', value: '' }, { label: 'Play as Constructed', value: 'constructed' }, { label: 'Play as Commander (recommended)', value: 'commander', kind: 'primary' }] });
    const v = d && d.value;
    if (v === 'constructed') { asConstructed.add(key); return false; }
    if (v !== 'commander') throw new Error('Not started: choose Commander or Constructed for this deck.');
    const n = st.oppCount;
    view.querySelector('[data-format="commander"]').click();
    if (st.oppCount !== n) { st.oppCount = n; drawOpps(); persist(); summary(); drawLife(); }
    $('#start').disabled = true; $('#watchAi').disabled = true;   // summary() enabled them: the start goes on
    return true;
  }

  /**
   * 2026-12-18 final QA (P-1): Commander (the default every time) with a deck that is plainly an Oathbreaker or Brawl
   * deck (about 60 cards with a commander; a planeswalker + signature spell) used to start a 40-life Commander game
   * with the signature spell in the command zone, without a word. Start asks once per deck and visit, like
   * commanderDeckOk the other way round. Resolves true when the format was switched (validate again).
   */
  const asCommander = new Set();
  async function otherFormatOk(key, name, r) {
    if (st.format !== 'commander' || asCommander.has(key)) return false;
    const f = likelyFormat(r);
    if (!f) return false;
    const label = fullLabel(f), an = /^[AEIOU]/.test(label) ? 'an' : 'a';
    const size = typeof r.mainCards === 'number' ? r.mainCards + (r.commanders || []).length : r.cards;
    const d = await dialog({ title: `${name} looks like ${an} ${label} deck`, wide: true,
      body: `<p>This looks like ${an} ${esc(label)} deck (${esc(size)} cards, ${f === 'oathbreaker' ? 'a planeswalker and its signature spell' : 'led by ' + esc((r.commanders || [])[0] || 'its commander')}). Play it as ${esc(label)} (recommended) or as Commander: 40 life, 100-card decks?</p>`,
      buttons: [{ label: 'Cancel', value: '' }, { label: 'Play as Commander', value: 'commander' }, { label: `Play as ${label} (recommended)`, value: f, kind: 'primary' }] });
    const v = d && d.value;
    if (v === 'commander') { asCommander.add(key); return false; }
    if (v !== f) throw new Error(`Not started: choose ${label} or Commander for this deck.`);
    const n = st.oppCount;
    view.querySelector(`[data-format="${f}"]`).click();
    if (st.oppCount !== n) { st.oppCount = n; drawOpps(); persist(); summary(); drawLife(); }
    $('#start').disabled = true; $('#watchAi').disabled = true;   // summary() enabled them: the start goes on
    return true;
  }

  async function validateYou() {
    const note = $('#youNote');
    note.innerHTML = '';
    if (st.youMode === 'precon') {
      if (!st.precon) throw new Error('Pick a precon for yourself.');
      if (await commanderDeckOk('p:' + st.precon, st.precon, null)) return validateYou();   // 2026-12-18 QA
      // R15 shell-polish: precons are Commander decks; in Brawl / Brawl 100 / Oathbreaker ask the same question as for
      // your own decks (a Commander precon started there silently, as a casual game). No answer from the check: play.
      if (generatesDecks(st.format) || legalInName(st.format)) {
        let r = null;
        try { const f = await api.deckFile('precon:' + st.precon); if (f && !f.error && f.text) r = await api.check(f.text, st.format, [], undefined, legalInBody(st.format)); } catch { /* no check */ }
        if (r && r.ok) { bannedOk(r, st.precon); await legalOk(r, st.precon, true); }   // 0.3.3 (formats audit #11): banned first, then "Play it anyway?"
      }
      return { deck: { precon: st.precon }, name: st.precon, colors: (precons.find(p => p.name === st.precon) || {}).colors };
    }
    if (st.youMode === 'mine') {
      if (!st.file) throw new Error('Pick one of your decks.');
      const f = await api.deckFile(st.file);
      if (isGone(f)) throw new Error(`${deckTitle(st.file)} is not in your decks any more: it was renamed or deleted. Pick another deck, then start again.`);
      if (f.error) throw new Error(f.error);
      const r = await api.check(f.text, st.format, [], undefined, houseRules ? { houseRules: true } : legalInBody(st.format));
      if (!r.ok) {
        // 2026-12-18 owner: a Commander game never starts without a commander: the list goes into the paste box, where
        // the Commander box under it picks one (same place as for any other problem, but it says what is missing)
        if (lacksCommander(r)) { await needCommander(st.file, f.text); throw new Error(`${deckTitle(st.file)} has no commander. Pick it in the Commander box under the list, then start again.`); }
        // show the problems where they can be fixed: load the file into the paste box
        await putInBox(st.file, f.text);
        $('#youNote').innerHTML = `<div class="notice warn">${icon('warn')}<div><b>${esc(deckTitle(st.file))}</b> has problems. It's loaded into the paste box above — fix the lines (click a suggestion), then start again. Save the fixed list from the Deck Lab to update the file.</div></div>`;
        youEd.showProblems();
        throw new Error('Your deck needs fixing first: see the problems under the list.');
      }
      if (await otherFormatOk('f:' + st.file, deckTitle(st.file), r)) return validateYou();   // 2026-12-18 final QA (P-1)
      if (await commanderDeckOk('f:' + st.file, deckTitle(st.file), f.text, [])) return validateYou();   // 2026-12-18 QA
      bannedOk(r, deckTitle(st.file));   // 2026-12-17 house rules
      await legalOk(r, deckTitle(st.file));   // R15 screens-settings
      return { deck: { file: st.file }, name: deckTitle(st.file), commander: (r.commanders || [])[0] };
    }
    if (!youEd.text().trim()) throw new Error('Paste your deck list first.');
    const r0 = youEd.ok() ? youEd.result : await youEd.check();
    if (!r0 || !r0.ok) {
      if (youEd.whyNot('')) throw new Error(youEd.whyNot(''));   // 0.3.3: no answer: not the list's fault
      youEd.showProblems();
      if (lacksCommander(r0)) throw new Error('Your list has no commander. Pick it in the Commander box under the list (or mark it *CMDR*), then start again.');   // 2026-12-18
      throw new Error('Your pasted list has problems. Fix them under the list, then start again.');
    }
    // 2026-12-17: the editor's check knows nothing of the house rule: ask once more with it (banned list, relaxed legality)
    let r = r0;
    try { r = await api.check(youEd.text(), st.format, youEd.commanders || [], undefined, houseRules ? { houseRules: true } : legalInBody(st.format)); } catch { r = r0; }
    if (!r || !r.ok) r = r0;
    if (await otherFormatOk('t:' + youEd.text(), 'Your pasted list', r)) return validateYou();   // 2026-12-18 final QA (P-1)
    if (await commanderDeckOk('t:' + youEd.text(), 'Your pasted list', youEd.text(), youEd.commanders)) return validateYou();   // 2026-12-18 QA
    bannedOk(r, 'Your pasted list');   // 2026-12-17 house rules
    await legalOk(r, 'Your pasted list');   // R15 screens-settings
    // R15 shell-polish: Recent decks names a pasted list after its commander(s) (every one read "Pasted list")
    const cmds = (r.commanders || []).filter(Boolean);
    const from = await sourceSame() ? editedFrom() : null;
    if (st.youMode === 'mine') return validateYou();   // it is the saved deck by now
    // changed here, in the box: the list in the Deck Lab does not have these changes, so it is a line of its own from now on
    if (from && !st.textFrom.here && !sameList(youEd.text(), st.textFrom.text)) st.textFrom = { ...st.textFrom, here: true, ...goOn(st.textFrom, true) };
    if (from) return { line: st.textFrom.line, over: st.textFrom.over, deck: { name: editedName(deckTitle(from)), text: youEd.text(), commanders: youEd.commanders }, name: editedName(deckTitle(from)), from, base: st.textFrom.base, text: youEd.text(), commander: cmds[0], shown: cmds };
    if (given && given !== boxNow() && !st.textLine.here) st.textLine = { here: true, ...goOn(st.textLine, true) };   // as above, for a list of no saved deck
    return { line: st.textLine.line, over: st.textLine.over, deck: { text: youEd.text(), commanders: youEd.commanders }, name: cmds.length ? cmds.join(' + ') : 'Pasted list', text: youEd.text(), commander: cmds[0], shown: cmds };
  }

  /**
   * 2026-12-17 house rules: a deck with cards from the format's banned list starts only with "Allow banned cards" on
   * (the server refuses it otherwise too); with it on, the banned cards are named under the deck picker.
   */
  function bannedOk(r, name) {
    const b = (r && r.banned) || [];
    if (!b.length) return;
    const list = b.join(', ');
    if (!houseRules) {
      $('#youNote').innerHTML = `<div class="notice warn">${icon('warn')}<div><b>${esc(name)}</b> contains ${b.length} banned card${b.length === 1 ? '' : 's'}: ${esc(list)}. To play ${b.length === 1 ? 'it' : 'them'} by agreement, turn on <b>House rules › Allow banned cards</b> in Options.</div></div>`;
      throw new Error(`${name} contains ${b.length} banned card${b.length === 1 ? '' : 's'} (${list}). Turn on House rules › Allow banned cards to play ${b.length === 1 ? 'it' : 'them'}.`);
    }
    $('#youNote').innerHTML = `<div class="notice">${icon('info')}<div>Contains ${b.length} banned card${b.length === 1 ? '' : 's'} (allowed by house rules): ${esc(list)}</div></div>`;
  }

  /**
   * R15 screens-settings: Brawl / Brawl 100 / Oathbreaker. /api/check answers ok (the list reads fine) with
   * formatLegal false when the deck breaks the format's rules (a 100-card Commander deck in Standard Brawl, a commander
   * that is no planeswalker in Oathbreaker). Such a game used to start without a word. Forge does play it, so ask.
   */
  /** 0.3.3 (hunt): every rule the deck breaks, not only Forge's first one ("" = the server listed none). */
  const allIssues = r => {
    const list = ((r && r.issues) || []).filter(i => i && (i.kind !== 'banned' || r.legalIn) && i.text).map(i => String(i.text).trim());
    return list.length > (r && r.legalIn ? 0 : 1) ? `<ul style="margin:0 0 10px;padding-left:18px">${list.map(t => `<li>${esc(t)}</li>`).join('')}</ul>` : '';
  };
  async function legalOk(r, name, precon = false, rival = '') {
    // 0.3.3 (formats audit #5): Commander and Constructed too. A 6-card Constructed deck lost on turn 1 (empty library)
    // and a 70-card or off-colour Commander deck started without a word: Forge's own reason ("legality"), same question.
    // The banned list has its own check (bannedOk) and a precon is legal.
    const label = r && r.legalIn || fullLabel(st.format);   // fb-0024: "Modern"
    if (r && (!precon || r.legalIn) && (st.format === 'commander' || st.format === 'constructed') && r.legality && !((r.banned || []).length)) {
      if (anyway === st.format) return;
      const all = allIssues(r);
      const d = await dialog({ title: `Not a legal ${label} deck`,
        body: all ? `<p>${esc(name)} breaks these rules:</p>${all}<p>Forge can still play it as a casual game.</p>`
          : `<p>${esc(`${name} ${String(r.legality).trim().replace(/[.!?]$/, '')}. Forge can still play it as a casual game.`)}</p>`,   // Forge: "should have at least 60 cards"
        buttons: [{ label: 'Cancel', value: false }, { label: 'Play it anyway', value: true, kind: 'primary' }] });
      const ok = !!(d && d.value);
      if (!ok && rival) throw new Error(`${name} is not legal in ${label} yet: fix it, or give ${rival} another deck.`);
      if (!ok) throw new Error(`${name} is not a legal ${label} deck${r.legalIn && precon ? ': pick another deck, or other Deck rules.' : ' yet: fix it in the Deck Lab, or pick another deck.'}`);
      return;
    }
    if (!r || r.formatLegal !== false || !r.formatNote) return;
    if (anyway === st.format) return;   // R15 shell-polish: "Play it anyway" already chosen under the deck picker
    const what = String(r.formatNote).replace(/^Not legal yet\.\s*/, '');
    const ok = await confirmDialog(`Not a legal ${fullLabel(st.format)} deck`,
      `${name} breaks this format's rules. ${what} Forge can still play it as a casual game.`, 'Play it anyway');
    if (!ok) throw new Error(rival ? `${name} is not legal in ${fullLabel(st.format)} yet: fix it, or give ${rival} another deck.` : precon ? `${name} is a Commander precon, not ${/^[AEIOU]/.test(fullLabel(st.format)) ? 'an' : 'a'} ${fullLabel(st.format)} deck: pick another deck or format, or paste a list.`   // R15 shell-polish
      : `${name} is not legal in ${fullLabel(st.format)}: pick another deck or format, or fix it in the Deck Lab.`);
  }

  /** The server refuses a rival's own list with banned cards, whatever is answered here: said before any "Play it anyway". */
  function rivalBanned(r, who, name) {
    const b = st.format !== 'constructed' && r.banned || [];
    if (b.length) throw new Error(`${who} contains ${b.length} banned card${b.length === 1 ? '' : 's'} (${b.join(', ')}). House rules cover only your own deck: give ${name} another deck.`);
  }
  const rivalOk = new Set();   // rival lists already answered "Play it anyway" on this visit
  async function validateOpp(i) {
    const o = st.opps[i];
    if (o.mode === 'random') {
      const b = await rivalBracket();
      return b ? { random: true, bracket: b } : { random: true };
    }
    if (o.mode === 'precon') {
      if (!o.precon) throw new Error(`Pick a precon for ${AI_NAMES[i]}.`);
      return { precon: o.precon };
    }
    if (o.mode === 'mine') {
      if (!o.file) throw new Error(`Pick one of your decks for ${AI_NAMES[i]}.`);
      const file = o.file, who = `${AI_NAMES[i]}'s deck “${deckTitle(file)}”`;
      const c = await oppViews[i].read();   // the file as it is now
      if (c.gone) {
        o.lost = file; o.file = null;
        try { myFiles = ((await decks(true)).mine || []).filter(isDeckFile); } catch { /* the list as it was */ }
        oppViews[i].redraw(); persist();
        throw new Error(`${who} is not in your decks any more: it was renamed or deleted. Pick another deck, then start again.`);
      }
      if (c.stale) throw new Error(`${who} was still being checked. Press Start again.`);
      if (c.error) throw new Error(`${who} could not be read: ${c.error}`);
      if (lacksCommander(c.result)) throw new Error(`${who} has no commander. Pick one in the Deck Lab and save it, or give ${AI_NAMES[i]} another deck.`);
      if (!c.result || !c.result.ok) throw new Error(`${who} has problems: fix them in the Deck Lab, or give ${AI_NAMES[i]} another deck.`);
      rivalBanned(c.result, who, AI_NAMES[i]);
      const key = `${st.format}|${legalInName(st.format)}|f:${file}|${c.text}`;
      if (!rivalOk.has(key)) { await legalOk(c.result, who, false, AI_NAMES[i]); rivalOk.add(key); }
      return { file };
    }
    const ed = oppEds[i];
    if (!ed.text().trim()) throw new Error(`Paste a list for ${AI_NAMES[i]}.`);
    const r = ed.ok() ? ed.result : await ed.check();
    if (!r || !r.ok) { if (r) ed.focus(); throw new Error(ed.whyNot(`${AI_NAMES[i]}'s list has problems — fix them first.`)); }
    // 0.3.3 (formats audit): a 7-card rival list started and lost on turn 1 without a word: the same question as for yours
    rivalBanned(r, `${AI_NAMES[i]}'s list`, AI_NAMES[i]);
    const key = `${st.format}|${legalInName(st.format)}|${ed.text()}|${(ed.commanders || []).join('|')}`;
    if (!rivalOk.has(key)) { await legalOk(r, `${AI_NAMES[i]}'s list`, false, AI_NAMES[i]); rivalOk.add(key); }
    return { text: ed.text(), commanders: ed.commanders };
  }

  let watchRun = false;   // R18 watch: the same start, with Forge's AI in your seat (see #watchAi)
  $('#watchAi').onclick = () => {
    if (watchRun || view.querySelector(':is(#start, #watchAi) .spinner')) return;   // or Start is going on: its game stays a normal one
    watchRun = true;
    try { sessionStorage.setItem('stackwise.watchBack', '#/play'); } catch { /* blocked */ }   // results' Back comes here
    Promise.resolve($('#start').onclick()).finally(() => { watchRun = false; });
  };
  $('#start').onclick = async () => {
    if (view.querySelector(':is(#start, #watchAi) .spinner')) return;   // a start is already going on (summary() can enable the button meanwhile)
    const btn = watchRun ? $('#watchAi') : $('#start'), err = $('#startErr');
    const label = btn.innerHTML;   // R18 watch: whichever button started it gets its label back
    err.textContent = '';
    btn.disabled = true;
    btn.innerHTML = `<span class="spinner"></span> Checking decks…`;
    try {
      // R15 screens-settings: the server said "pick 3 rivals" here, which reads oddly in Practice
      if (practice.on() && st.variant === 'team') throw new Error('Team battle needs 3 AI seats, so it cannot be a Practice game: pick 3 rivals, or another variant.');
      // the server refuses this too, but only after the deck questions (it asked "play it anyway?" first, then refused)
      if (st.variant === 'team' && generatesDecks(st.format)) throw new Error(`Team battle (Two-Headed Giant) plays with Commander or Constructed decks in Forge, not ${fullLabel(st.format)}.`);
      const you = await validateYou();
      const opponents = [];
      if (!practice.on()) for (let i = 0; i < st.oppCount; i++) opponents.push({ name: AI_NAMES[i], deck: await validateOpp(i), style: st.styles[i] || 'Default' });
      btn.innerHTML = `<span class="spinner"></span> Starting game…`;
      const seed = st.seed === '' || st.seed == null ? null : Number(st.seed);
      const body = { format: st.format, ...variantBody(st), you: { name: watchRun ? 'Your AI' : 'You', deck: you.deck }, opponents, seed, strongAi: st.strongAi, aiMulligans: st.aiMulligans };   // R10 formats: variant fields
      if (houseRules && st.format !== 'constructed') body.houseRules = true;   // 2026-12-17: banned cards allowed in your deck, this game only
      if (st.spreadAttacks && canSpread()) body.spreadAttacks = true;   // 0.3.4 (fb-0119, fb-0186)
      if (startingLife()) body.startingLife = startingLife();
      if (watchRun) body.watch = true;   // R18 watch: Forge's AI plays your deck; you watch
      else practice.apply(body);   // R10 goldfish: practice = one dummy seat, never recorded
      const started = await startGame(body);
      if (!started) { gameState().then(showGame); return; }   // the player kept the running game
      if (!practice.on()) for (const o of st.opps.slice(0, st.oppCount)) if (o.mode === 'random') o.lost = null;   // said once: the random precon was played
      persist();
      pushRecent({ file: you.deck.file, from: you.from, base: you.base, line: you.line, over: you.over, precon: you.deck.precon, text: you.text, commanders: you.deck.commanders || undefined, name: you.name, format: st.format, commander: you.commander, shown: you.shown, colors: you.colors });   // 0.3.3: + commanders
    } catch (e) {
      err.textContent = e.message;
      errSig = setupSig();   // R15 live-modes
    } finally {
      btn.disabled = false;
      btn.innerHTML = label;
      summary();
      // 0.3.3 (hunt): the disabled button lost the keyboard focus (e.g. Esc in "End the current game?"): give it back
      if (alive && !btn.disabled && !document.documentElement.classList.contains('in-game') && (!document.activeElement || document.activeElement === document.body)) btn.focus({ preventScroll: true });
    }
  };

  // R10 formats: Planechase / Archenemy / Team battle options (views/formats.js)
  varUi = await mountVariantOptions($('#variantOpts'), st, { names: () => ['You', ...(practice && practice.on() ? ['Dummy'] : AI_NAMES.slice(0, st.oppCount))],   // R15 final-shell: in Practice the Archenemy can only be you or the dummy
    onChange: () => {
      // R15 final-shell: Team battle cannot be picked where it cannot start (it waited for Start to say so)
      if (st.variant === 'team' && generatesDecks(st.format)) {
        st.variant = ''; varUi.redraw();
        toast(`Team battle plays with Commander or Constructed decks: pick one of those formats first.`);
      }
      if (st.variant === 'team' && (st.oppCount !== 3 || (practice && practice.on()))) { view.querySelector('button[data-count="3"]').click(); drawLife(); return; }   // 3 rivals, Practice off
      persist(); summary(); drawLife();
    } });
  if (!view.isConnected) return;
  practice = mountPractice(view, st, { persist, summary, params });   // R10 goldfish
  // R15 final-shell: switching Practice on turns off what Practice cannot have (Team battle; an Archenemy seat that is gone)
  const pBtn = view.querySelector('[data-practice]');
  if (pBtn) pBtn.addEventListener('click', () => { const m = fixSetup(); if (m.length || st.variant === 'archenemy') { varUi.redraw(); persist(); summary(); drawLife(); fixNote(m); } });
  fixNote(fixSetup());   // a saved lobby with Practice on and Team battle (older versions allowed it)
  varUi.redraw();   // R15 final-shell: drawn before Practice was known (the Archenemy list named 3 AIs in Practice)
  if (st.textFrom) Object.assign(st.textFrom, goOn(st.textFrom));   // another window may have the same box open
  booted = true;
  sourceSame();
  setYouMode(st.youMode);
  drawOpps();
  setFormat(st.format);
  replayEarly();
  // 2026-12-18: Home's quick start with a deck that has no commander comes here (?pickcmd=1): open the Commander box
  if (params.pickcmd === '1' && st.youMode === 'mine' && st.file && st.format !== 'constructed') needCommander(st.file).catch(() => {});
  // 0.3.3: Home's quick start with a deck that breaks the rules comes here (?check=1): say why no game started
  else if (params.check === '1') $('#youNote').innerHTML = `<div class="notice warn">${icon('warn')}<div>This deck is not a legal Commander deck. Press Start to see why, and play it anyway if you like.</div></div>`;
  // 2026-12-18 QA m3: when the Rivals + Options column is taller than Your deck (1366 x 768, Team battle, More options),
  // the deck grid stopped at its window-based height, cut mid-tile, above a large empty band in the panel. It now grows
  // into that band (never past its own content); otherwise the CSS height stays as it was.
  const fitGrid = () => {
    const sec = view.querySelector('section[aria-labelledby="h-you"]'), grid = view.querySelector('[data-pane="mine"] .cmd-grid');
    if (!sec || !grid || !view.isConnected) return;
    grid.style.maxHeight = '';
    if (grid.offsetParent === null || grid.scrollHeight <= grid.clientHeight + 1) return;   // hidden, or every deck shows
    const last = [...sec.children].filter(c => !c.hidden && c.offsetParent !== null).pop();
    if (!last) return;
    const band = sec.getBoundingClientRect().bottom - (parseFloat(getComputedStyle(sec).paddingBottom) || 0) - last.getBoundingClientRect().bottom;
    if (band > 24) grid.style.maxHeight = Math.round(Math.min(grid.scrollHeight, grid.clientHeight + band)) + 'px';
  };
  let fitRaf = 0;
  const fitSoon = () => { cancelAnimationFrame(fitRaf); fitRaf = requestAnimationFrame(fitGrid); };
  const fitObs = typeof ResizeObserver === 'function' ? new ResizeObserver(fitSoon) : null;
  if (fitObs) fitObs.observe($('#setup'));
  // tiles redrawn as their deck details arrive (or filtered) change the grid's content, not the page's size
  const fitMut = new MutationObserver(fitSoon);
  { const g = view.querySelector('[data-pane="mine"] .cmd-grid'); if (g) { fitMut.observe(g, { childList: true }); g.addEventListener('load', fitSoon, true); } }   // card pictures change the tiles' text lines
  view.querySelectorAll('[data-you]').forEach(b => b.addEventListener('click', fitSoon));   // the My decks tab shown again
  // 0.3.3 (lost data): a list typed or pasted a moment ago (kept only once it was checked) when the window is closed or the screen left
  const leave = () => {
    if (other) putAside(lobbyNow(), loadLobby() || {});
    else if (youEd.text() !== ((loadLobby() || {}).text || '')) persist();
  };
  window.addEventListener('pagehide', leave, true);
  return () => { leave(); window.removeEventListener('pagehide', leave, true); window.removeEventListener('storage', theirs); alive = false; window.removeEventListener('decks-changed', onDecks); if (fitObs) fitObs.disconnect(); fitMut.disconnect(); cancelAnimationFrame(fitRaf); };
}

// ---------------------------------------------------------------- Round 6: deck tiles with commander art
const COLOURS = { W: 'White', U: 'Blue', B: 'Black', R: 'Red', G: 'Green' };

/** Colour pip toggles (W U B R G): a deck shows when it has every colour that is switched on. */
function colourFilter() {
  return `<div class="pip-filter" role="group" aria-label="Filter by colour">${Object.entries(COLOURS).map(([c, n]) =>
    `<button type="button" class="pip ${c}" data-col="${c}" aria-pressed="false" title="${n}">${c}</button>`).join('')}</div>`;
}
function wireColourFilter(root, onChange) {
  const want = new Set();
  root.querySelectorAll('[data-col]').forEach(b => b.onclick = () => {
    const c = b.dataset.col;
    if (want.has(c)) want.delete(c); else want.add(c);
    b.setAttribute('aria-pressed', String(want.has(c)));
    onChange(want);
  });
  return want;
}

/**
 * Your decks as tiles (R8: common/decktile.js): the commander's full card with the deck name and colours underneath,
 * Rename / Delete on hover or in the tile's menu. Filters: colour pips, deck kind, search. Pictures load only when a
 * tile is scrolled into view. Returns {input, refresh(file), setFiles(files, selected)}.
 */
function makeDeckGrid(root, files, { selected, onPick }) {
  let sel = selected, kind = 'all', q = '';
  root.innerHTML = `
    <div class="deck-filters">
      <div class="search">${icon('search', 'sm')}<input type="search" placeholder="${document.documentElement.classList.contains('phone') ? 'Search decks…' : 'Search my decks or commanders…'}" aria-label="Search my decks"></div><!-- R29 screens (m07): the long text was cut on a phone -->
      ${colourFilter()}
      <div class="seg" role="group" aria-label="Deck kind"><button type="button" data-kind="all" aria-pressed="true">All</button><button type="button" data-kind="cmd">Commander</button><button type="button" data-kind="other">Other</button></div>
      <span class="dim small nowrap" data-count></span>
    </div>
    <div class="cmd-grid dgrid" role="listbox" aria-label="My decks"></div>`;
  const input = root.querySelector('input');
  const grid = root.querySelector('.cmd-grid');
  const want = wireColourFilter(root, () => draw());

  function tile(f) {
    return deckTile(f, {
      option: true, selected: f === sel,
      label: d => `${d.name}${d.commander ? ', ' + d.commander : ''}`,
      onOpen: d => {
        sel = d.file;
        grid.querySelectorAll('.dtile').forEach(t => {
          const on = t.dataset.file === sel;
          t.classList.toggle('sel', on);
          t.querySelector('.dtile-main').setAttribute('aria-selected', String(on));
        });
        onPick && onPick(sel);
      },
    });
  }
  function matches(f) {
    const m = deckMeta(f) || {};
    if (q && !f.toLowerCase().includes(q) && ![m.commander, ...(m.commanders || [])].some(n => n && n.toLowerCase().includes(q))) return false;
    if (kind === 'cmd' && !m.commander) return false;
    if (kind === 'other' && m.commander) return false;
    if (want.size && (m.colors == null || ![...want].every(c => m.colors.includes(c)))) return false;
    return true;
  }
  function draw() {
    const shown = files.filter(matches);
    root.querySelector('[data-count]').textContent = `${shown.length} of ${files.length}`;
    if (!files.length) {
      grid.innerHTML = `<div class="empty small" style="grid-column:1/-1">No decks of your own yet. Pick a <b>Precon</b> above to play right away, or import your list in the <a href="#/decks?new=1">Deck Library</a>.</div>`;
      return;
    }
    if (!shown.length) { grid.innerHTML = `<div class="empty small" style="grid-column:1/-1">No deck matches these filters.</div>`; return; }
    const top = grid.scrollTop;
    keepTiles(grid, shown, tile);
    grid.scrollTop = top;
  }
  const scrollToSel = () => {
    const s = grid.querySelector('.dtile.sel');
    if (s) requestAnimationFrame(() => { grid.scrollTop = Math.max(0, s.offsetTop - grid.offsetTop - 40); });
  };
  input.addEventListener('input', () => { q = input.value.trim().toLowerCase(); draw(); });
  input.addEventListener('keydown', e => { if (e.key === 'ArrowDown') { e.preventDefault(); grid.querySelector('.dtile-main')?.focus(); } });
  grid.addEventListener('keydown', e => {
    const tiles = [...grid.querySelectorAll('.dtile-main')];
    const i = tiles.indexOf(document.activeElement);
    if (i < 0) return;
    const cols = Math.max(1, Math.round(grid.clientWidth / (tiles[0].closest('.dtile').offsetWidth || 150)));
    const step = { ArrowRight: 1, ArrowLeft: -1, ArrowDown: cols, ArrowUp: -cols }[e.key];
    if (step) { e.preventDefault(); const t = tiles[i + step]; if (t) t.focus(); else if (step < 0) input.focus(); }
  });
  root.querySelectorAll('[data-kind]').forEach(b => b.onclick = () => {
    kind = b.dataset.kind;
    root.querySelectorAll('[data-kind]').forEach(x => x.setAttribute('aria-pressed', String(x === b)));
    draw();
  });
  draw();
  scrollToSel();
  return {
    input,
    refresh(f) {   // metadata arrived for one file: redraw its tile in place (if it still passes the filters)
      const old = [...grid.children].find(t => t.dataset && t.dataset.file === f);
      if (old) { if (matches(f)) old.replaceWith(tile(f)); else old.remove(); }
    },
    setFiles(list, selectedNow) { files = list; sel = selectedNow; draw(); },
  };
}
