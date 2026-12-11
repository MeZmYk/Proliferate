// Proliferate: Play setup (lobby). Your deck, format, opponents, options; validate with /api/check; start a game.
// GPL-3.0-or-later.
import { api, decks, get, post } from '../common/api.js';
import { loadLobby, saveLobby, pushRecent } from '../common/store.js';
import { h, esc, icon, deckTitle, isDeckFile, errorNotice, toast, confirmDialog } from '../common/ui.js';
import { deckMeta, fillDeckMeta } from '../common/decksave.js';
import { deckTile, keepTiles, tileBracket } from '../common/decktile.js';
import { makePicker } from '../common/picker.js';
import { makeDeckEditor } from '../common/deckeditor.js';
import { startGame, gameState } from '../common/game.js';
import { AI_NAMES, resumeButton } from './home.js';
import { mountPractice } from './play-practice.js';   // R10 goldfish: Practice (goldfish) vs a dummy
import { FORMATS, FORMAT_IDS, fullLabel, formatLife, generatesDecks, mountVariantOptions, variantBody } from './formats.js';   // R10 formats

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
  const st = {
    format: saved.format || 'commander',
    youMode: saved.youMode || 'mine',
    file: saved.file || null,
    precon: saved.precon || null,
    text: saved.text || '',
    oppCount: saved.oppCount || (saved.format === 'constructed' ? 1 : 3),
    opps: saved.opps || [],
    seed: saved.seed ?? '',
    strongAi: !!saved.strongAi,
    // R10 value pack: AI personality per rival, starting life, AI mulligans, bracket-matched random decks
    styles: Array.isArray(saved.styles) ? saved.styles.slice(0, 3) : [],
    life: typeof saved.life === 'string' ? saved.life : '',
    customLife: Number(saved.customLife) > 0 ? Number(saved.customLife) : 25,
    aiMulligans: saved.aiMulligans !== false,
    matchBracket: !!saved.matchBracket,
    // R10 formats: variant (planechase / archenemy / team), the Archenemy's seat, planar and scheme decks
    variant: typeof saved.variant === 'string' ? saved.variant : '',
    archenemySeat: Number(saved.archenemySeat) || 0,
    planarDeck: saved.planarDeck || 'random',
    schemeDeck: saved.schemeDeck || 'random',
    practice: saved.practice,   // R15 final-shell: undefined = the saved lobby's (views/play-practice.js)
  };
  for (let i = 0; i < 3; i++) st.styles[i] = st.styles[i] || 'Default';
  for (let i = 0; i < 3; i++) st.opps[i] = Object.assign({ mode: 'random', precon: null, text: '' }, st.opps[i] || {});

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
        <div data-pane="mine"></div>
        <div data-pane="paste" hidden></div>
        <div data-pane="precon" hidden></div>
        <div id="fmtNote" class="small dim" style="margin-top:10px" hidden></div><!-- R15 shell-polish: Brawl / Oathbreaker with no fitting deck -->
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
              <label class="switch small" id="matchWrap"><input type="checkbox" id="matchBracket"><span class="track"></span><span>Match AI decks to my bracket</span></label>
            </div>
            <p class="small dim opt-help" id="matchNote" hidden></p>
            <div id="variantOpts"></div>
            <details class="opt-more" id="optMore"><summary class="small">More options</summary>
              <div class="opt-line opt-sw">
                <label class="opt-seedf" title="The same seed and decks give the same shuffles, so a game can be replayed."><span class="opt-label">Seed</span><input type="number" id="seed" placeholder="Random" value="${esc(st.seed)}" style="width:96px"></label>
                <label class="switch small" title="Off: the AI always keeps its opening hand (an easier game)."><input type="checkbox" id="aiMull"><span class="track"></span><span>AI mulligans</span></label>
              </div></details>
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
  // R8: a game that is still running with you in it gets a slim "Resume" strip; finished games show nothing here
  const showGame = g => {
    const box = $('#gameResume');
    if (!box || !view.isConnected) return;
    const b = resumeButton(g, 'sm');
    if (!b) { box.replaceChildren(); return; }
    b.classList.add('primary');
    const strip = h(`<div class="resume-strip" role="status"><span class="grow"><b>Your game is still running${g.turn ? ` (turn ${g.turn})` : ''}.</b>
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
    $('#loading').outerHTML = errorNotice(e, e && e.kind === 'missing' ? '' : '<div style="margin-top:8px"><button type="button" class="btn sm" id="playRetry">Try again</button></div>');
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
  const oppEds = [];
  let booted = false;
  let practice = null;   // R10 goldfish: views/play-practice.js
  const persist = () => saveLobby({ ...st, text: youEd.text(), opps: st.opps.map((o, i) => ({ ...o, text: oppEds[i] ? oppEds[i].text() : o.text })) });

  // ---------------------------------------------------------------- your deck
  let myFiles = (data.mine || []).filter(isDeckFile);
  if (st.file && !myFiles.includes(st.file)) st.file = null;   // the lobby's deck was deleted or renamed outside the app
  // R14 shell: first run (no deck files, nothing chosen before): open on Precon so a new player can start at once
  if (!myFiles.length && !saved.youMode && precons.length) st.youMode = 'precon';
  const mineGrid = makeDeckGrid(view.querySelector('[data-pane="mine"]'), myFiles,
    { selected: st.file, onPick: v => { st.file = v; persist(); summary(); } });
  fillDeckMeta(myFiles, f => mineGrid.refresh(f), () => alive && view.isConnected);
  // R8: rename / delete / undo from a tile: list the folder again; the selection follows a renamed deck
  const onDecks = async e => {
    const { kind, file, to } = e.detail || {};
    try { myFiles = ((await decks()).mine || []).filter(isDeckFile); } catch (err) { toast(err.message, 'bad'); return; }
    if (!alive || !view.isConnected) return;
    if (kind === 'rename' && st.file === file) st.file = to;
    if (st.file && !myFiles.includes(st.file)) st.file = null;
    mineGrid.setFiles(myFiles, st.file);
    fillDeckMeta(myFiles, f => mineGrid.refresh(f), () => alive && view.isConnected);
    persist(); summary();
  };
  window.addEventListener('decks-changed', onDecks);
  const youEd = makeDeckEditor(view.querySelector('[data-pane="paste"]'), { format: fmt, rows: 14, label: 'Your deck list', onResult: () => summary() });
  youEd.setText(st.text);
  if (st.text) youEd.check();
  const preconPane = view.querySelector('[data-pane="precon"]');
  preconPane.innerHTML = `<div class="deck-filters">${colourFilter()}</div><div class="precon-list"></div>`;
  const youPrecon = makePicker(preconPane.querySelector('.precon-list'), preconItems,
    { selected: st.precon, placeholder: `Search ${precons.length} precons…`, label: 'Precons', maxHeight: 360,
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
    if (focus) (m === 'precon' ? youPrecon.input : m === 'mine' ? youMine : null)?.focus();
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
  let varUi = { redraw() {} };   // R10 formats: the variant options (mounted below)
  function drawOpps() {
    const box = $('#opps');
    box.innerHTML = '';
    view.querySelectorAll('[data-count]').forEach(b => b.setAttribute('aria-pressed', String(+b.dataset.count === st.oppCount)));
    for (let i = 0; i < st.oppCount; i++) {
      const o = st.opps[i];
      const el = h(`<div class="opp">
          <div class="opp-head"><span class="avatar" style="background:${AVATAR[i]}">${AI_NAMES[i][0]}</span><b class="nowrap">${AI_NAMES[i]} <span class="dim small">· AI</span></b>
            <div class="seg" role="group" aria-label="${AI_NAMES[i]}'s deck">
              <button type="button" data-m="random" title="A random precon">Random</button><button type="button" data-m="precon" title="Pick a precon">Precon</button><button type="button" data-m="paste" title="Paste a list">Paste</button></div></div>
          <div class="opp-sub"><select data-style class="opp-style-sel" aria-label="${AI_NAMES[i]}'s personality">${styles.map(x => `<option value="${esc(x.id)}" ${x.id === st.styles[i] ? 'selected' : ''} title="${esc(x.about || '')}">${esc(x.name || x.id)}</option>`).join('')}</select>
          <div data-o="random" class="small dim">${icon('shuffle', 'sm')} <span data-randnote>A random precon (of ${precons.length}), picked at the start.</span></div>
          </div>
          <div data-o="precon" hidden></div>
          <div data-o="paste" hidden></div>
        </div>`);
      box.appendChild(el);
      const oppPicker = makePicker(el.querySelector('[data-o="precon"]'), preconItems, { selected: o.precon, placeholder: 'Search precons…', label: `Precon for ${AI_NAMES[i]}`, maxHeight: 190,
        onPick: v => { o.precon = v; persist(); summary(); } });
      const sel = el.querySelector('[data-style]');
      const about = () => { sel.title = `AI personality: ${(styles.find(x => x.id === sel.value) || {}).about || ''}`; };
      sel.onchange = () => { st.styles[i] = sel.value; about(); persist(); summary(); };
      about();
      oppEds[i] = makeDeckEditor(el.querySelector('[data-o="paste"]'), { format: fmt, rows: 6, label: `${AI_NAMES[i]}'s deck list`, onResult: () => summary() });
      oppEds[i].setText(o.text);
      if (o.mode === 'paste' && o.text) oppEds[i].check();
      const setMode = (m, focus = false) => {
        o.mode = m;
        el.querySelectorAll('[data-m]').forEach(b => b.setAttribute('aria-pressed', String(b.dataset.m === m)));
        el.querySelectorAll('[data-o]').forEach(p => { p.hidden = p.dataset.o !== m; });
        persist(); summary();
        if (focus && m === 'precon') oppPicker.input.focus();   // QA #32
      };
      el.querySelectorAll('[data-m]').forEach(b => b.onclick = () => setMode(b.dataset.m, true));
      setMode(o.mode);
    }
    drawMatchNote();
  }
  view.querySelectorAll('[data-count]').forEach(b => b.onclick = () => {
    oppEds.forEach((e, i) => { if (e) st.opps[i].text = e.text(); });
    st.oppCount = +b.dataset.count;
    if (st.variant === 'team' && st.oppCount !== 3) { st.variant = ''; toast('Team battle needs 3 AI seats: the variant is off now.'); }   // R10 formats
    if (st.variant === 'archenemy' && st.archenemySeat > st.oppCount) st.archenemySeat = 0;   // R15 final-shell: that seat is gone
    drawOpps(); persist(); summary();
    setTimeout(() => varUi.redraw(), 0);   // R15 final-shell: after play-practice.js has left Practice (the Archenemy list names the seats)
  });

  // ---------------------------------------------------------------- format + options
  function setFormat(f) {
    st.format = f;
    view.querySelectorAll('[data-format]').forEach(b => b.setAttribute('aria-pressed', String(b.dataset.format === f)));
    if (youEd.text().trim()) youEd.check();
    oppEds.forEach((e, i) => { if (e && st.opps[i].mode === 'paste' && e.text().trim()) e.check(); });
    persist(); summary();
    if ($('#lifeSeg')) drawLife();
  }
  view.querySelectorAll('[data-format]').forEach(b => b.onclick = () => {
    if (b.dataset.format === st.format) return;
    oppEds.forEach((e, i) => { if (e) st.opps[i].text = e.text(); });   // R15 final-shell: keep pasted rival lists
    const msgs = fixSetup(b.dataset.format);   // R15 final-shell: e.g. Team battle carried into Brawl
    // Commander defaults to 3 opponents, Constructed to 1
    st.oppCount = b.dataset.format === 'commander' || st.variant === 'team' ? 3 : 1;   // R10 formats: Team battle keeps 3
    if (st.variant === 'archenemy' && st.archenemySeat > st.oppCount) st.archenemySeat = 0;
    drawOpps();
    setFormat(b.dataset.format);
    varUi.redraw();
    fixNote(msgs);
  });
  $('#seed').oninput = () => { st.seed = $('#seed').value; persist(); };
  const setAi = strong => {
    st.strongAi = strong;
    view.querySelectorAll('[data-ai]').forEach(b => b.setAttribute('aria-pressed', String((b.dataset.ai === 'strong') === strong)));
  };
  view.querySelectorAll('[data-ai]').forEach(b => b.onclick = () => { setAi(b.dataset.ai === 'strong'); persist(); summary(); });
  setAi(st.strongAi);

  // ---------------------------------------------------------------- R10 value pack: life, AI mulligans, bracket matching
  function drawLife() {
    view.querySelectorAll('[data-life]').forEach(b => b.setAttribute('aria-pressed', String(b.dataset.life === st.life)));
    $('#customLife').hidden = st.life !== 'custom';
    const life = startingLife();
    $('#lifeNote').textContent = `Everyone starts at ${life || formatLife(st.format, st.variant, st.oppCount + 1)} life.`;   // R10 formats
    $('#duelPreset').hidden = st.format !== 'commander';
    $('#duelPreset').setAttribute('aria-pressed', String(st.format === 'commander' && st.oppCount === 1 && life === 20));
  }
  view.querySelectorAll('[data-life]').forEach(b => b.onclick = () => { st.life = b.dataset.life; drawLife(); persist(); summary(); if (st.life === 'custom') $('#customLife').focus(); });
  $('#customLife').oninput = () => { const n = Math.round(Number($('#customLife').value)); if (n >= 1 && n <= 999) { st.customLife = n; drawLife(); persist(); summary(); } };
  // R15 screens-settings: a value out of 1-999 (0, 5000, empty) was ignored but stayed in the box, so the box and the
  // summary disagreed; leaving the box shows the life that will really be used
  $('#customLife').onchange = () => { $('#customLife').value = st.customLife; };
  $('#duelPreset').onclick = () => {
    oppEds.forEach((e, i) => { if (e) st.opps[i].text = e.text(); });
    st.life = '20'; st.oppCount = 1; drawOpps(); drawLife(); persist(); summary();
  };
  $('#aiMull').checked = st.aiMulligans;
  if (!st.aiMulligans || st.seed !== '') $('#optMore').open = true;   // R14 final: a changed hidden option stays in view
  $('#aiMull').onchange = e => { st.aiMulligans = e.target.checked; persist(); summary(); };
  $('#matchBracket').checked = st.matchBracket;
  $('#matchBracket').onchange = e => { st.matchBracket = e.target.checked; persist(); drawMatchNote(); summary(); };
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
  let matchSeq = 0;
  async function drawMatchNote() {
    const wrap = $('#matchWrap');
    if (!wrap) return;
    wrap.hidden = st.format !== 'commander';
    const my = ++matchSeq;
    const b = st.matchBracket && st.format === 'commander' ? await yourBracket() : null;
    if (my !== matchSeq || !view.isConnected) return;
    $('#matchNote').textContent = !st.matchBracket ? ''
      : b ? `Your deck: Bracket ${b} (estimated). Random rivals get precons as close to it as there are.` : 'Pick a Commander deck to see its bracket.';
    $('#matchNote').hidden = !st.matchBracket || st.format !== 'commander';
    wrap.title = 'Random rivals get precons close to your deck\'s estimated Commander bracket.';
    view.querySelectorAll('[data-randnote]').forEach(n => {
      n.textContent = generatesDecks(st.format) ? `A random ${fullLabel(st.format)} deck, generated by Forge at the start.`   // R10 formats
        : st.matchBracket && b ? `A random precon close to Bracket ${b}.` : `A random precon (of ${precons.length}), picked at the start.`;
    });
  }

  // ---------------------------------------------------------------- summary + start
  function youLabel() {
    if (st.youMode === 'mine') return st.file ? deckTitle(st.file) : null;
    if (st.youMode === 'precon') return st.precon;
    return youEd.text().trim() ? 'Pasted list' : null;
  }
  // R15 live-modes: a start error ("Team battle ... not Standard Brawl") stayed on screen after the setup was changed to one
  // it no longer applies to; it is cleared once format, variant, rivals or Practice change
  let errSig = null;
  const setupSig = () => [st.format, st.variant, st.oppCount, practice && practice.on && practice.on()].join('|');
  function summary() {
    if (!booted) return;
    if (errSig != null && errSig !== setupSig()) { errSig = null; const e = $('#startErr'); if (e) e.textContent = ''; }
    const y = youLabel();
    const opp = st.opps.slice(0, st.oppCount).map((o, i) => o.mode === 'random' ? 'random' : o.mode === 'precon' ? (o.precon || 'pick a precon') : (oppEds[i] && oppEds[i].text().trim() ? 'pasted' : 'paste a list'));
    $('#summary').innerHTML = `<b>${esc(fullLabel(st.format, st.variant))}</b> · ${st.oppCount + 1} players<br>You: <b>${esc(y || 'Choose a deck')}</b>
      · ${st.variant === 'team' && st.oppCount === 3 ? `with ${esc(AI_NAMES[0])} (ally, ${esc(opp[0])}) vs ${opp.slice(1).map(esc).join(', ')}` : `vs ${opp.map(esc).join(', ')}`}`;   // R10 formats: Team battle
    const life = startingLife();
    if (life) $('#summary').insertAdjacentHTML('beforeend', ` · ${life} life`);
    const note = $('#oppNote');
    if (note) note.textContent = `${st.oppCount + 1} players`;   // R14 final: the count sits right here (it was "change the number below")
    drawMatchNote();
    $('#start').disabled = !y;
    { const wb = $('#watchAi'); if (wb) { const pr = !!(practice && practice.on && practice.on()); wb.disabled = !y || pr; wb.title = pr ? 'A Practice game cannot be watched: switch Practice off' : wb.title.replace(/^A Practice.*$/, "Forge's AI plays this deck while you watch from behind its seat (its hand face up), against the same opponents."); } }   // R18 watch
    if (practice) practice.summary($('#summary'));   // R10 goldfish
    // R15 shell-polish: rivals' precons are Commander decks; in Brawl / Brawl 100 / Oathbreaker say so in one line
    if (generatesDecks(st.format) && !(practice && practice.on && practice.on()) && st.opps.slice(0, st.oppCount).some(o => o.mode === 'precon'))
      $('#summary').insertAdjacentHTML('beforeend', ` · <span class="dim">Rivals' precons are Commander decks (a casual game for them)</span>`);
    drawFmtNote();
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

  async function validateYou() {
    const note = $('#youNote');
    note.innerHTML = '';
    if (st.youMode === 'precon') {
      if (!st.precon) throw new Error('Pick a precon for yourself.');
      // R15 shell-polish: precons are Commander decks; in Brawl / Brawl 100 / Oathbreaker ask the same question as for
      // your own decks (a Commander precon started there silently, as a casual game). No answer from the check: play.
      if (generatesDecks(st.format)) {
        let r = null;
        try { const f = await api.deckFile('precon:' + st.precon); if (f && !f.error && f.text) r = await api.check(f.text, st.format, []); } catch { /* no check */ }
        if (r && r.ok) await legalOk(r, st.precon, true);
      }
      return { deck: { precon: st.precon }, name: st.precon, colors: (precons.find(p => p.name === st.precon) || {}).colors };
    }
    if (st.youMode === 'mine') {
      if (!st.file) throw new Error('Pick one of your decks.');
      const f = await api.deckFile(st.file);
      if (f.error) throw new Error(f.error);
      const r = await api.check(f.text, st.format, []);
      if (!r.ok) {
        // show the problems where they can be fixed: load the file into the paste box
        setYouMode('paste');
        youEd.setText(f.text);
        await youEd.check();
        $('#youNote').innerHTML = `<div class="notice warn">${icon('warn')}<div><b>${esc(deckTitle(st.file))}</b> has problems. It's loaded into the paste box above — fix the lines (click a suggestion), then start again. Save the fixed list from the Deck Lab to update the file.</div></div>`;
        throw new Error('Your deck needs fixing first (see the list on the left).');
      }
      await legalOk(r, deckTitle(st.file));   // R15 screens-settings
      return { deck: { file: st.file }, name: deckTitle(st.file), commander: (r.commanders || [])[0] };
    }
    if (!youEd.text().trim()) throw new Error('Paste your deck list first.');
    const r = youEd.ok() ? youEd.result : await youEd.check();
    if (!r || !r.ok) { youEd.focus(); throw new Error('Your pasted list has problems — fix them on the left first.'); }
    await legalOk(r, 'Your pasted list');   // R15 screens-settings
    // R15 shell-polish: Recent decks names a pasted list after its commander(s) (every one read "Pasted list")
    const cmds = (r.commanders || []).filter(Boolean);
    return { deck: { text: youEd.text(), commanders: youEd.commanders }, name: cmds.length ? cmds.join(' + ') : 'Pasted list', text: youEd.text(), commander: cmds[0] };
  }

  /**
   * R15 screens-settings: Brawl / Brawl 100 / Oathbreaker. /api/check answers ok (the list reads fine) with
   * formatLegal false when the deck breaks the format's rules (a 100-card Commander deck in Standard Brawl, a commander
   * that is no planeswalker in Oathbreaker). Such a game used to start without a word. Forge does play it, so ask.
   */
  async function legalOk(r, name, precon = false) {
    if (!r || r.formatLegal !== false || !r.formatNote) return;
    if (anyway === st.format) return;   // R15 shell-polish: "Play it anyway" already chosen under the deck picker
    const what = String(r.formatNote).replace(/^Not legal yet\.\s*/, '');
    const ok = await confirmDialog(`Not a legal ${fullLabel(st.format)} deck`,
      `${name} breaks this format's rules. ${what} Forge can still play it as a casual game.`, 'Play it anyway');
    if (!ok) throw new Error(precon ? `${name} is a Commander precon, not ${/^[AEIOU]/.test(fullLabel(st.format)) ? 'an' : 'a'} ${fullLabel(st.format)} deck: pick another deck or format, or paste a list.`   // R15 shell-polish
      : `${name} is not legal in ${fullLabel(st.format)}: pick another deck or format, or fix it in the Deck Lab.`);
  }

  async function validateOpp(i) {
    const o = st.opps[i];
    if (o.mode === 'random') {
      const b = st.matchBracket && st.format === 'commander' ? await yourBracket() : null;
      return b ? { random: true, bracket: b } : { random: true };
    }
    if (o.mode === 'precon') {
      if (!o.precon) throw new Error(`Pick a precon for ${AI_NAMES[i]}.`);
      return { precon: o.precon };
    }
    const ed = oppEds[i];
    if (!ed.text().trim()) throw new Error(`Paste a list for ${AI_NAMES[i]}.`);
    const r = ed.ok() ? ed.result : await ed.check();
    if (!r || !r.ok) { ed.focus(); throw new Error(`${AI_NAMES[i]}'s list has problems — fix them first.`); }
    return { text: ed.text(), commanders: ed.commanders };
  }

  let watchRun = false;   // R18 watch: the same start, with Forge's AI in your seat (see #watchAi)
  $('#watchAi').onclick = () => {
    if (watchRun) return;
    watchRun = true;
    try { sessionStorage.setItem('stackwise.watchBack', '#/play'); } catch { /* blocked */ }   // results' Back comes here
    Promise.resolve($('#start').onclick()).finally(() => { watchRun = false; });
  };
  $('#start').onclick = async () => {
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
      if (startingLife()) body.startingLife = startingLife();
      if (watchRun) body.watch = true;   // R18 watch: Forge's AI plays your deck; you watch
      else practice.apply(body);   // R10 goldfish: practice = one dummy seat, never recorded
      const started = await startGame(body);
      if (!started) { gameState().then(showGame); return; }   // the player kept the running game
      pushRecent({ file: you.deck.file, precon: you.deck.precon, text: you.text, name: you.name, format: st.format, commander: you.commander, colors: you.colors });
    } catch (e) {
      err.textContent = e.message;
      errSig = setupSig();   // R15 live-modes
    } finally {
      btn.disabled = false;
      btn.innerHTML = label;
      summary();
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
  booted = true;
  setYouMode(st.youMode);
  drawOpps();
  setFormat(st.format);
  return () => { alive = false; window.removeEventListener('decks-changed', onDecks); };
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
      <div class="search">${icon('search', 'sm')}<input type="search" placeholder="Search my decks or commanders…" aria-label="Search my decks"></div>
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
