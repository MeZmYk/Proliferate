// Proliferate: Deck Lab "Test vs AI" tab. Runs the existing deck tester (POST /api/run, poll /api/status) and
// shows the results. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
import { api, decks, url } from '../common/api.js';
import { readJson, writeJson } from '../common/store.js';
import { esc, icon, toast, cardName, h, isDeckFile, deckTitle } from '../common/ui.js';
import { lineChart } from '../common/charts.js';
import { deckTile, keepTiles } from '../common/decktile.js';   // R14 final: the deck choice before a test
import { fillDeckMeta } from '../common/decksave.js';
import { makePicker } from '../common/picker.js';
import { deckItems, goneLine, skipsLine, savedDeckView } from '../common/saveddeck.js';
import * as nudge from '../common/supportnudge.js';   // 2026-12-17: a finished test counts as using the app (Home's quiet support line)
import { bindWatchButton, noCommanderText } from './labwatch.js';   // R18 watch: "Watch a game" next to Run test
// R15 final-shell: "1 games ended early" and friends
const nGames = n => `${n} game${+n === 1 ? '' : 's'}`;

/**
 * R14 final (owner: "If I want to test something with the AI, I should be able to click which deck I want to test"):
 * Test vs AI starts with a deck choice: your decks (tiles with commander art and bracket), a precon, or the list open
 * in the Deck Lab. onPick({spec, label}): spec is what /api/run takes ("file.txt", "precon:Name") or "lab".
 */
export function renderTestChooser(body, { openName = '', onPick }) {
  let alive = true;
  body.innerHTML = `
    <div class="tchoose">
      <p class="dim" style="margin-top:-4px">Which deck should Forge's AI test? Pick one, then choose the opponents and the number of games.</p>
      ${openName ? `<button type="button" class="btn tchoose-open" data-open>${icon('lab', 'sm')} Use the list open in the Deck Lab: <b>${esc(openName)}</b></button>` : ''}
      <div class="seg" role="tablist" aria-label="Deck source" style="margin:14px 0 10px">
        <button type="button" role="tab" data-src="mine" aria-selected="true">My decks</button><button type="button" role="tab" data-src="precon" aria-selected="false">Precons</button></div>
      <div data-pane="mine"><div class="cmd-grid dgrid tchoose-grid" role="listbox" aria-label="My decks"><div class="skeleton" style="height:120px;grid-column:1/-1"></div></div></div>
      <div data-pane="precon" hidden></div>
    </div>`;
  const $ = s => body.querySelector(s);
  $('[data-open]')?.addEventListener('click', () => onPick({ spec: 'lab', label: openName }));
  body.querySelectorAll('[data-src]').forEach(b => b.onclick = () => {
    body.querySelectorAll('[data-src]').forEach(x => x.setAttribute('aria-selected', String(x === b)));
    body.querySelectorAll('[data-pane]').forEach(p => { p.hidden = p.dataset.pane !== b.dataset.src; });
  });
  decks().then(d => {
    if (!alive) return;
    const files = (d.mine || []).filter(isDeckFile);
    const grid = $('.tchoose-grid');
    const tile = f => deckTile(f, { manage: false, label: x => `Test ${x.name}`, onOpen: x => onPick({ spec: f, label: x.name }) });
    if (!files.length) grid.innerHTML = '<div class="empty small" style="grid-column:1/-1">No decks of your own yet: pick a precon, or import a list in the Deck Library.</div>';
    else { keepTiles(grid, files, tile); fillDeckMeta(files, f => { const old = [...grid.children].find(t => t.dataset && t.dataset.file === f); if (old) old.replaceWith(tile(f)); }, () => alive); }
    const items = (d.precons || []).map(p => ({ value: p.name, label: p.name, colors: p.colors || '' }));
    makePicker($('[data-pane="precon"]'), items, { placeholder: `Search ${items.length} precons…`, label: 'Precons', maxHeight: 360,
      onPick: v => onPick({ spec: 'precon:' + v, label: v }) });
    if (!files.length) body.querySelector('[data-src="precon"]').click();
  }).catch(e => { if (alive) $('.tchoose-grid').innerHTML = `<p class="small" style="color:var(--bad)">${esc(e.message)}</p>`; });
  return () => { alive = false; };
}

const MAX_GAMES = 10000;   // the most the server runs in one test (TesterServer)
const OPTS_KEY = 'stackwise.testOpts';
const QUICK_GAMES = [1, 5, 10, 25];   // 0.3.2 (Savon): quick game counts next to "Games to run"
// QA3 N5: a round cap this low stops nearly every game as a draw before anyone can win (a saved cap of 2 gave 4
// "instant draws" that looked like a real result). 0 = no cap. Commander games need more rounds than 1v1.
const MIN_ROUNDS = { commander: 8, constructed: 6 };
const MIN_MINUTES = 2;
// R18 lab: the defaults, and the round cap below which a test warns. Measured (docs/QA-R14/r18-lab.md): 16 4-player
// random-precon games with no cap ended in rounds 9-18 (median 13.5), so 25 lets every game finish and still stops a
// stuck one; a cap under 20 cuts real games short.
const DEFAULTS = { games: 20, threads: 2, strongAi: false, opps: ['random', 'random', 'random'], oppCount: null,
  maxRounds: 25, maxMinutes: 20, seed: 1, earlyEnd: true, concede: true, aiThinkSeconds: 2 };
const LOW_ROUNDS = { commander: 20, constructed: 12 };
const OPTS_VERSION = 2;
/**
 * R18 lab: the saved form. Until now every change saved the whole form, so a default (or a cap the app itself raised
 * to 8, QA3 N5) looked like the player's choice and stayed for ever. Settings saved before this version with a round
 * cap or time limit below today's defaults go back to the defaults once; from now on only what the player changed is
 * saved, so a later default is never hidden by an old saved one.
 */
function loadOpts() {
  const saved = Object.assign({}, readJson(OPTS_KEY, {}) || {});
  if ((+saved.v || 1) < OPTS_VERSION) {
    if (+saved.maxRounds > 0 && +saved.maxRounds < DEFAULTS.maxRounds) delete saved.maxRounds;
    if (+saved.maxMinutes > 0 && +saved.maxMinutes < DEFAULTS.maxMinutes) delete saved.maxMinutes;
  }
  const o = Object.assign({}, DEFAULTS, { opps: [...DEFAULTS.opps] }, saved);
  delete o.v;
  saveOpts(o);
  return o;
}
function saveOpts(o) {
  const diff = { v: OPTS_VERSION };
  for (const [k, v] of Object.entries(o)) if (JSON.stringify(v) !== JSON.stringify(DEFAULTS[k])) diff[k] = v;
  writeJson(OPTS_KEY, diff);
}
const SEEN_KEY = 'stackwise.testSeen';   // R18 lab: the start time of the last Test vs AI run whose results were on screen
const runId = s => String((s && s.startedMs) || '');
/** R18 lab: a Test vs AI run (not the Real curve's or Optimize's quick games) that finished and whose results were not seen. */
export function unseenResults(s) {
  return !!(s && s.summary && (s.status === 'done' || s.status === 'cancelled') && (s.source || 'test') === 'test'
    && runId(s) && readJson(SEEN_KEY, '') !== runId(s));
}
const minRounds = format => MIN_ROUNDS[format] || MIN_ROUNDS.constructed;
/** The round cap actually used: 0 (no cap) or at least the format's minimum. */
const effectiveRounds = (v, format) => { const n = Math.max(0, Math.round(+v || 0)); return n === 0 ? 0 : Math.max(minRounds(format), n); };

/** renderTest(body, {editor, name(), format(), onResultSummary, deck?: {spec, label}, onChangeDeck?}) -> cleanup */
export function renderTest(body, ctx) {
  let alive = true, timer = 0;
  const o = loadOpts();   // R18 lab
  const save = () => saveOpts(o);
  // R15 coordinator: the server runs at most cores - 2 games at once (TesterServer.maxGameThreads); offer the same range
  const maxThreads = Math.max(1, Math.min(16, (navigator.hardwareConcurrency || 4) - 2));

  body.innerHTML = `
    <div id="form">
      ${ctx.deck ? `<div class="row between tdeck"><span>Testing <b>${esc(ctx.deck.label)}</b></span><button type="button" class="btn sm" id="changeDeck">Change deck</button></div><div id="savedNotes" hidden></div>` : ''}
      <p class="dim" style="margin-top:-4px">Forge's AI plays your deck and every opponent, many times over. You get a win rate with an honest range, how games ended, and how your mana developed.</p>
      <div class="grid c2" style="margin-top:14px">
        <div class="stack">
          <label class="field">Games to run<input type="number" id="games" min="1" max="10000" value="${Math.min(MAX_GAMES, o.games)}"></label>
          <div class="seg tgames" role="group" aria-label="Quick game counts" style="align-self:flex-start;margin-top:-4px">${QUICK_GAMES.map(n => `<button type="button" data-games="${n}" aria-pressed="${+o.games === n}">${n}</button>`).join('')}</div><!-- 0.3.2 -->
          <label class="field">Threads <span class="tiny dim" style="font-weight:400">Games at the same time; 2 is fastest on most PCs</span><input type="number" id="threads" min="1" max="${maxThreads}" value="${Math.min(o.threads, maxThreads)}"></label>
          <div class="test-ai" style="display:flex;flex-direction:column;align-items:flex-start;gap:6px;font-size:13px;color:var(--ink-dim);font-weight:550"><span>AI difficulty</span><!-- R19 screens: the same Standard / Strong control as Play setup and Play with friends (was a "Strong AI (slower)" switch) -->
            <div class="seg" role="group" aria-label="AI difficulty"><button type="button" data-ai="std" aria-pressed="${!o.strongAi}">Standard</button><button type="button" data-ai="strong" aria-pressed="${!!o.strongAi}" title="Forge's look-ahead AI: finds better lines, takes longer to act">Strong</button></div>
            <span class="tiny dim" style="font-weight:400">Strong plays better; games take longer.</span><input type="checkbox" id="strongAi" hidden ${o.strongAi ? 'checked' : ''}></div>
        </div>
        <div><div class="row between" style="margin-bottom:8px"><span style="font-size:13px;color:var(--ink-dim);font-weight:550">Opponents</span><!-- R19 screens: labelled like the fields beside it -->
            <div class="seg" role="group" aria-label="Number of opponents"><button type="button" data-n="1">1</button><button type="button" data-n="2">2</button><button type="button" data-n="3">3</button></div></div>
          <div id="opps" class="stack" style="gap:8px"><div class="skeleton" style="height:38px"></div></div></div>
      </div>
      <details style="margin-top:16px"><summary class="small dim" style="cursor:pointer">Advanced</summary><!-- R15 lab-verify: tooltips for the jargon below -->
        <div class="row" style="margin-top:12px;gap:18px;align-items:flex-end">
          <label class="field" title="A round is one turn for each player. A game still going at the cap ends as a draw.">Round cap <span class="tiny dim" style="font-weight:400">0 = none</span><input type="number" id="maxRounds" min="0" value="${o.maxRounds}"></label>
          <label class="field">Minutes per game<input type="number" id="maxMinutes" min="${MIN_MINUTES}" value="${o.maxMinutes}"></label>
          <label class="field" title="The same seed and settings replay the same random games, so two versions of a deck meet the same opponents.">Seed<input type="number" id="seed" value="${o.seed}"></label>
          <label class="field" title="How long the AI may think about each decision. Longer is a little stronger and slower.">AI seconds / decision<input type="number" id="aiThinkSeconds" min="0" max="30" value="${o.aiThinkSeconds}"></label>
        </div>
        <div class="row" style="margin-top:12px;gap:24px">
          <label class="switch small"><input type="checkbox" id="earlyEnd" ${o.earlyEnd ? 'checked' : ''}><span class="track"></span><span>End clear games early</span></label>
          <label class="switch small"><input type="checkbox" id="concede" ${o.concede ? 'checked' : ''}><span class="track"></span><span>Hopeless players concede</span></label>
        </div>
        <div class="row" style="margin-top:12px;gap:12px;align-items:center" id="hrRow"><!-- 2026-12-17 house rules: off on every visit, never saved -->
          <label class="switch small" title="Rule 0: test a deck that holds cards from the banned list. These runs are marked House rules and are not stored as the deck's measured games."><input type="checkbox" id="houseRules"><span class="track"></span><span>House rules: allow banned cards</span></label>
        </div>
        <p class="small" id="capWarn" role="status" style="color:var(--warn);margin:10px 0 0" hidden></p></details>
      <div class="row" style="margin-top:20px"><button class="btn lg primary" id="run">${icon('flask')} Run test</button><button class="btn lg" id="watchGame" title="Forge's AI plays this deck while you watch from behind its seat (its hand face up), against these opponents. You can pause, change the speed and leave at any time.">${icon('hand')} Watch AI play it</button><!-- R19 screens: same name and tooltip as Play setup's button (was "Watch a game") --><span id="runErr" class="small" style="color:var(--bad)"></span></div>
      <div style="margin-top:12px"><a href="#/tournament" class="small dim" style="text-decoration:underline;text-underline-offset:3px" id="tourLink" title="An AI-only event between the decks you pick: rounds of 4-player pods, then a final table">Simulate a tournament…</a></div><!-- 0.3.2 (owner: available, not forced) -->
      <p class="tiny dim" id="runSummary" style="margin:8px 0 0"></p>
    </div>
    <div id="progress" hidden></div>
    <div id="results"></div>
    <details id="pastRuns" style="margin-top:22px"><summary class="small" style="cursor:pointer;font-weight:600">Past runs</summary><!-- 0.3.2 (Savon: save the result history) -->
      <p class="tiny dim" style="margin:8px 0">The newest 60 runs and tournaments saved on this computer. Open one to see its standings again. Older test reports are deleted once there are more than 200; tournaments are never deleted.</p>
      <div id="pastList" class="stack" style="gap:4px"></div></details>`;
  const $ = s => body.querySelector(s);
  if (ctx.deck && ctx.onChangeDeck) $('#changeDeck').onclick = () => ctx.onChangeDeck();   // R14 final
  // 0.3.3: cards in a saved deck's file that are not in the deck (a maybeboard): said here too, as in the Deck Lab
  if (ctx.deck && ctx.deck.spec !== 'lab' && !/^(precon:|random)/.test(ctx.deck.spec)) savedDeckView($('#savedNotes'), { format: ctx.format, notesOnly: true }).show(ctx.deck.spec);

  let precons = [], mine = [], loaded = false;   // 0.3.2: mine = your deck files, offered for every seat
  function drawOpps() {
    const n = o.oppCount || (ctx.format() === 'commander' ? 3 : 1);
    body.querySelectorAll('[data-n]').forEach(b => b.setAttribute('aria-pressed', String(+b.dataset.n === n)));
    const box = $('#opps');
    box.innerHTML = '';
    for (let i = 0; i < n; i++) {
      // 0.3.2 (owner: "pick which one plays the other"): your own decks can sit in any seat too, mirrors included
      const sel = h(`<select aria-label="Opponent ${i + 1} (seat ${i + 2})"><option value="random">Random precon (new each game)</option>
        ${mine.length ? `<optgroup label="My decks">${deckItems(mine).map(f => `<option value="${esc(f.value)}">${esc(f.label)}</option>`).join('')}</optgroup>` : ''}
        <optgroup label="Precons">${precons.map(p => `<option value="precon:${esc(p.name)}">${esc(p.name)}${p.colors ? ' · ' + esc(p.colors) : ''}</option>`).join('')}</optgroup></select>`);
      sel.value = o.opps[i] || 'random';
      // 0.3.3 (hunt): a deck that is gone showed "Random precon" while the test still asked for the old file
      const gone = sel.value || !(String(o.opps[i]).startsWith('precon:') ? precons.length : loaded) ? '' : deckTitle(String(o.opps[i]).replace(/^precon:/, ''));
      if (!sel.value) sel.value = 'random';
      if (gone) { sel.value = 'random'; o.opps[i] = 'random'; save(); }
      // 0.2.4 import audit: under a chosen precon, the cards Forge's AI never plays (AI:RemoveDeck:All), as Play setup shows
      const skipNote = document.createElement('div');
      skipNote.className = 'small dim ai-skips';
      const noteBox = document.createElement('div'), notes = savedDeckView(noteBox, { format: ctx.format, notesOnly: true });
      const showSkips = () => {
        const v = sel.value;
        notes.show(mine.includes(v) ? v : null);
        skipNote.textContent = gone && v === 'random' ? goneLine(gone) : ''; skipNote.hidden = !skipNote.textContent;
        if (!v.startsWith('precon:')) return;
        api.deckFile(v).then(f => {
          if (!alive || sel.value !== v || !f || !Array.isArray(f.aiSkips) || !f.aiSkips.length) return;
          skipNote.textContent = skipsLine(`Opponent ${i + 1}`, f.aiSkips);
          skipNote.hidden = false;
        }).catch(() => {});
      };
      sel.onchange = () => { o.opps[i] = sel.value; save(); showSkips(); };
      box.appendChild(sel);
      box.appendChild(skipNote);
      box.appendChild(noteBox);
      showSkips();
    }
  }
  body.querySelectorAll('[data-n]').forEach(b => b.onclick = () => { o.oppCount = +b.dataset.n; save(); drawOpps(); });

  // 0.3.2: Past runs (results/<time>_<deck>/summary.json, read by GET /api/test-history)
  const when = t => { const d = new Date(t); return isNaN(d) ? '' : d.toLocaleString(undefined, { month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit' }); };
  // 0.3.3 (player report): the run's full report, only when the server says its file is still there (run.report). A new
  // window, as the button in the results: the app stays open behind it (the phone app shows it with its own Back).
  const pastReport = run => run.report ? `<p style="margin:8px 0 0"><a class="btn sm" data-past-report href="${esc(url(run.report))}" target="_blank" rel="noopener">${icon('external', 'sm')} Full report</a></p>` : '';
  async function drawPast() {
    const list = $('#pastList');
    if (!list) return;
    resCss();   // 0.3.3: Past runs opened before any result was drawn had none of its styles
    list.innerHTML = '<div class="skeleton" style="height:32px"></div>';
    let r;
    try { r = await api.testHistory(); } catch (e) { list.innerHTML = `<p class="small" style="color:var(--bad)">${esc(e.message)}</p>`; return; }
    if (!alive) return;
    const runs = ((r && r.runs) || []).filter(run => !(run.kind === 'tournament' && !run.games && run.status !== 'running'));   // 0.3.3 (hunt): a tournament stopped before any game ended has nothing to show
    if (!runs.length) { list.innerHTML = '<p class="small dim">No runs yet.</p>'; return; }
    list.innerHTML = '';
    for (const run of runs) {
      const tour = run.kind === 'tournament';   // 0.3.2: an AI tournament (Simulate a tournament…)
      const names = tour ? [`Tournament · ${run.decks || (run.standings || []).length} decks${run.champion ? ` · winner ${run.champion}` : ''}`] : (run.seats || []).map(x => x.deck);
      const btn = h(`<button type="button" class="btn sm ghost tpast-row" aria-expanded="false"><span>${esc(when(run.when))} · ${esc(pastGames(run))}${pastState(run) ? ` · <span style="color:var(--warn)">${esc(pastState(run))}</span>` : ''}</span>
        <span class="dim" style="min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap">${esc(names.length ? names.join(', ') : run.yourDeck || '')}</span></button>`);
      const panel = h('<div class="tpast-run" hidden></div>');
      btn.onclick = async () => {
        const open = panel.hidden;
        panel.hidden = !open;
        btn.setAttribute('aria-expanded', String(open));
        if (!open || panel.dataset.done) return;
        if (tour) {
          const { tourTable } = await import('./tournament.js');
          panel.innerHTML = ((run.standings || []).length ? tourTable(run.standings, { champion: run.champion || '' }) + (run.gamesFailed ? `<p class="tiny" style="color:var(--warn);margin:6px 0 0">${nGames(run.gamesFailed)} failed (engine error), not counted.</p>` : '') : '<p class="small dim">No standings saved for this event.</p>') + pastReport(run);
          panel.dataset.done = '1';
          return;
        }
        let seats = run.seats, full = run;
        if (!seats) {   // a run saved before 0.3.2: its per-deck rows (no seat numbers)
          try {
            const m = await api.testHistory(run.id);
            full = { report: run.report || m.report };
            seats = (m.decks || []).map((d, i) => ({ ...d, seat: i + 1 }));
          } catch { seats = []; }
        }
        panel.innerHTML = (seats.length ? standingsTable(seats, run.games) + (run.seats ? '' : '<p class="tiny dim" style="margin:6px 0 0">Saved before 0.3.2: one row per deck, not per seat.</p>') : '<p class="small dim">No standings saved for this run.</p>') + pastReport(full);
        panel.dataset.done = '1';
      };
      list.append(btn, panel);
    }
  }
  $('#pastRuns').addEventListener('toggle', () => { if ($('#pastRuns').open) drawPast(); });
  decks().then(d => { loaded = true; precons = d.precons || []; mine = (d.mine || []).filter(isDeckFile); if (alive) drawOpps(); }).catch(e => { if (alive) $('#opps').innerHTML = `<p class="small" style="color:var(--bad)">${esc(e.message)}</p>`; });

  const markGames = () => body.querySelectorAll('[data-games]').forEach(b => b.setAttribute('aria-pressed', String(+b.dataset.games === +o.games)));
  for (const id of ['games', 'threads', 'maxRounds', 'maxMinutes', 'seed', 'aiThinkSeconds']) $('#' + id).oninput = () => {
    o[id] = +$('#' + id).value;
    if (id === 'games') o.games = Math.min(MAX_GAMES, Math.max(1, Math.round(o.games) || 1));   // 0.3.3 (hunt): the box took 100000 while the server runs 10000
    if (id === 'games' && +$('#games').value > MAX_GAMES) $('#games').value = MAX_GAMES;
    save(); checkCaps(); if (id === 'games') markGames();
  };
  $('#games').onchange = () => { $('#games').value = o.games; };   // an empty box, 0 or 2.5 shows what will run
  body.querySelectorAll('[data-games]').forEach(b => b.onclick = () => { o.games = +b.dataset.games; $('#games').value = o.games; save(); checkCaps(); markGames(); });
  for (const id of ['strongAi', 'earlyEnd', 'concede']) $('#' + id).onchange = () => { o[id] = $('#' + id).checked; save(); checkCaps(); };
  body.querySelectorAll('.test-ai [data-ai]').forEach(b => b.onclick = () => {   // R19 screens: the Standard / Strong control drives #strongAi
    const strong = b.dataset.ai === 'strong', cb = $('#strongAi');
    body.querySelectorAll('.test-ai [data-ai]').forEach(x => x.setAttribute('aria-pressed', String((x.dataset.ai === 'strong') === strong)));
    if (cb.checked !== strong) { cb.checked = strong; cb.dispatchEvent(new Event('change')); }
  });
  body.querySelectorAll('[data-n]').forEach(b => b.addEventListener('click', () => checkCaps()));

  /**
   * QA3 N5: the caps that will really be used, always visible next to Run, plus a warning when the saved round cap or
   * time limit is too low (they are raised to the minimum when the test runs).
   */
  function checkCaps() {
    const fmt = ctx.format(), n = o.oppCount || (fmt === 'commander' ? 3 : 1);
    const want = Math.max(0, Math.round(+o.maxRounds || 0)), rounds = effectiveRounds(want, fmt);
    const minutes = Math.max(MIN_MINUTES, Math.round(+o.maxMinutes || 0));
    const warn = [];
    if (rounds !== want) warn.push(`A round cap of ${want} is too low for ${fmt === 'commander' ? 'Commander' : 'a 1v1 game'}: almost every game would stop as a draw. The test uses ${rounds}.`);
    if (minutes !== Math.round(+o.maxMinutes || 0)) warn.push(`At least ${MIN_MINUTES} minutes per game; the test uses ${minutes}.`);
    // R18 lab: a cap the player chose is kept, but a low one is pointed out (most 4-player games end by round 10-14)
    const low = n >= 2 ? LOW_ROUNDS.commander : LOW_ROUNDS.constructed;
    if (rounds && rounds === want && rounds < low) warn.push(`With a round cap of ${rounds}, longer games stop as draws and the win rate reads low. ${DEFAULTS.maxRounds} lets nearly every game finish.`);
    const w = $('#capWarn');
    w.hidden = !warn.length;
    w.textContent = warn.join(' ');
    if (warn.length) { const d = body.querySelector('details'); if (d) d.open = true; }
    $('#runSummary').textContent = `${nGames(Math.max(1, o.games | 0))} · ${n} opponent${n === 1 ? '' : 's'} · round cap ${rounds || 'none'} · ${minutes} min per game · seed ${o.seed}${o.strongAi ? ' · strong AI' : ''}`;
    return { rounds, minutes };
  }
  checkCaps();

  const going = { on: false };   // Run test or Watch was clicked and has not started yet: one click, one start
  bindWatchButton($('#watchGame'), ctx, () => ({ ...o, houseRules: !!($('#houseRules') && $('#houseRules').checked) }), $('#runErr'), going);   // R18 watch; 2026-12-17: + house rules
  $('#run').onclick = async () => {
    if (going.on) return;
    going.on = true;
    try { await runTest(); } finally { going.on = false; }
  };
  async function runTest() {
    const err = $('#runErr');
    err.textContent = '';
    const ed = ctx.editor;
    const picked = ctx.deck && ctx.deck.spec !== 'lab' ? ctx.deck.spec : null;   // R14 final: a chosen file or precon
    if (!picked) {
      if (!ed.text().trim()) { err.textContent = 'Paste a deck list first.'; return; }
      const r = ed.ok() ? ed.result : await ed.check();
      if (!alive) return;   // another tab was opened meanwhile
      if (!r || !r.ok) { err.textContent = ed.whyNot(noCommanderText(r, ctx.format()) || 'Fix the problems in the list first (left side).'); if (r) ed.focus(); return; }
    }
    const n = o.oppCount || (ctx.format() === 'commander' ? 3 : 1);
    const caps = checkCaps();
    if (caps.rounds !== Math.max(0, Math.round(+o.maxRounds || 0))) {   // QA3 N5: never run with a cap that can't finish games
      o.maxRounds = caps.rounds; $('#maxRounds').value = caps.rounds; save(); checkCaps();
      toast(`Round cap raised to ${caps.rounds} so games can finish.`, 'warn');
    }
    const req = {
      deck: picked || ed.payload(ctx.name()), format: ctx.format(),
      opponents: Array.from({ length: n }, (_, i) => o.opps[i] || 'random'),
      games: Math.max(1, o.games | 0), threads: Math.max(1, o.threads | 0), maxRounds: caps.rounds, maxMinutes: caps.minutes,
      seed: o.seed, earlyEnd: o.earlyEnd, concede: o.concede, aiThinkSeconds: o.aiThinkSeconds, strongAi: o.strongAi, quiet: true,
      source: 'test',   // R18 lab: these results belong to Test vs AI (the Real curve and Optimize send their own)
    };
    if ($('#houseRules') && $('#houseRules').checked) req.houseRules = true;   // 2026-12-17: banned cards allowed in this run
    $('#run').disabled = true;
    try {
      const res = await api.run(req);
      if (res.error && res.banned) {   // 2026-12-17: the deck holds banned cards: say where the switch is
        const adv = body.querySelector('details'); if (adv) adv.open = true;
        throw new Error(res.error.replace('Turn on House rules > Allow banned cards', 'Turn on "House rules: allow banned cards" under Advanced'));
      }
      if (res.error) throw new Error(res.error);
      if (!alive) return;   // the test runs; this tab is gone
      $('#results').innerHTML = '';
      ctx.onResultSummary && ctx.onResultSummary();
      await poll();   // until the progress is on screen
    } catch (e) {
      err.textContent = e.message;
    } finally {
      const run = $('#run');   // gone when another tab was opened meanwhile
      if (run) run.disabled = false;
    }
  }

  let missed = 0;   // status calls in a row without an answer
  async function poll(initial = false) {
    clearTimeout(timer);
    let s;
    try { s = await api.status(); } catch (e) {
      // 0.3.3 (hunt): one missed answer froze the progress for good: ask again (2 s, 4 s ... 15 s), said once per outage
      if (!alive) return;
      if (!missed && !initial) toast(e.message, 'bad');
      clearTimeout(timer);   // (Cancel polls too: never two loops)
      timer = setTimeout(poll, Math.min(15000, 2000 * 2 ** Math.min(missed++, 3)), initial);
      return;
    }
    if (!alive) return;
    missed = 0;
    const prog = $('#progress');
    if (s.status === 'running' || s.status === 'starting' || s.status === 'cancelling') {
      $('#form').hidden = true;
      prog.hidden = false;
      drawProgress(prog, s);
      timer = setTimeout(poll, 1000);
      return;
    }
    etaState.shown = null;
    prog.hidden = true;
    prog.innerHTML = '';
    $('#form').hidden = false;
    // R18 lab: the runner's last run came from the Real curve or Optimize (quick games with a low round cap, made for
    // other numbers): say so and point there instead of showing a "win rate" that was never the point of that run
    if (s.summary && s.source && s.source !== 'test' && (s.status === 'done' || s.status === 'cancelled')) {
      const where = { curve: 'Real curve', optimize: 'Optimize' }[s.source];
      const what = { curve: "the Real curve's quick test", optimize: "Optimize's before/after test" }[s.source] || 'a quick test from another screen';
      const m = s.summary;
      $('#results').innerHTML = `<div class="notice info" style="margin-top:18px">${icon('info')}<div style="flex:1;min-width:0">The last AI run was ${what} of <b>${esc(m.yourDeck)}</b> (${esc(settingsLine(m))}). It measures other things than a win rate${where ? `, and its results are on the ${where} tab` : ''}. Run a test above for a win rate.
        <div class="row" style="margin-top:10px;gap:8px">${ctx.openTab && where ? `<button type="button" class="btn sm" data-open-src>Open ${where}</button>` : ''}${s.report ? `<a class="btn sm" href="${esc(url(s.report))}" target="_blank" rel="noopener">${icon('external', 'sm')} Full report</a>` : ''}</div></div></div>`;
      $('[data-open-src]')?.addEventListener('click', () => ctx.openTab(s.source));
      return;
    }
    if (s.status === 'cancelled') {
      // QA R2-17: the games that finished before the cancel still have a report; show it
      if (s.summary) {
        showResults(s, initial);
        if ($('#pastRuns') && $('#pastRuns').open) drawPast();   // 0.3.3: a stopped run is listed too
        const m = s.summary;
        $('#results').insertAdjacentHTML('afterbegin', `<div class="notice" style="margin-top:18px">${icon('info')}<div><b>Test cancelled after ${m.games} of ${nGames(m.gamesPlanned || s.total)}.</b> The results below cover the ${m.games} finished game${m.games === 1 ? '' : 's'}; fewer games mean a wider range.${s.error ? ` ${esc(s.error)}` : ''}</div></div>`);   // R21 coordinator: a run stopped for memory says why
      } else if (!initial) {
        $('#results').innerHTML = s.error && s.done ? `<div class="notice bad" style="margin-top:18px">${icon('warn')}<div><b>Test cancelled.</b> ${esc(s.error)}</div></div>`   // 0.3.3: finished games that could not be written
          : `<div class="notice" style="margin-top:18px">${icon('info')}<div><b>Test cancelled</b> before any game finished, so there is no report. Change the settings and run it again whenever you like.</div></div>`;
      }
      return;
    }
    if (s.status === 'failed') {
      // R15 lab-verify: a chosen deck that was renamed or deleted read "No deck or precon called ... (see --list-decks)"
      const gone = /^No deck or precon called "(.*)"/.exec(s.error || '');
      const why = gone ? `The deck “${esc(gone[1].replace(/\.(txt|dck|dec)$/i, ''))}” was not found: it may have been renamed or deleted. ${ctx.onChangeDeck ? 'Choose another deck (Change deck).' : ''}`
        : esc(String(s.error || '').replace(/\s*\(see --list-decks\)/, ''));
      $('#results').innerHTML = `<div class="notice bad" style="margin-top:18px">${icon('warn')}<div><b>The test failed.</b> ${why}</div></div>`;
      return;
    }
    if (s.status === 'done' && s.summary) {
      try { nudge.testFinished(String(s.summary.folder || s.summary.started || s.startedMs || (s.summary.games + '|' + s.summary.deck))); } catch { /* only a counter */ }
      showResults(s, initial);
      if ($('#pastRuns') && $('#pastRuns').open) drawPast();   // 0.3.2
    }
  }

  function showResults(s, previous) {
    const box = $('#results');
    const fresh = unseenResults(s);
    box.innerHTML = '';
    box.appendChild(resultsView(s, { form: checkCaps(), opps: o.oppCount || (ctx.format() === 'commander' ? 3 : 1), games: Math.max(1, o.games | 0), seed: o.seed, onRerun }));
    if (!previous || fresh) box.scrollIntoView({ behavior: previous ? 'auto' : 'smooth', block: 'start' });   // R18 lab: results not seen yet come into view
    // R18 lab: "seen" once the results are really on screen; until then the Deck Lab keeps opening on Test vs AI
    if (fresh) {
      const io = new IntersectionObserver(es => { if (es.some(e => e.isIntersecting)) { writeJson(SEEN_KEY, runId(s)); io.disconnect(); } });
      io.observe(box.firstElementChild);
      cleanupObs.push(() => io.disconnect());
    }
  }
  const cleanupObs = [];

  /** R18 lab: "Run again with a higher round cap" (or more time): raise the limit that stopped the games, then run. */
  function onRerun(m) {
    if (m.maxRounds) o.maxRounds = Math.max(DEFAULTS.maxRounds, m.maxRounds < DEFAULTS.maxRounds ? DEFAULTS.maxRounds : m.maxRounds * 2);
    if (!m.maxRounds || m.maxMinutes < DEFAULTS.maxMinutes) o.maxMinutes = Math.max(DEFAULTS.maxMinutes, (m.maxMinutes || 0) * (m.maxRounds ? 1 : 2));
    $('#maxRounds').value = o.maxRounds;
    $('#maxMinutes').value = o.maxMinutes;
    save();
    checkCaps();
    $('#form').scrollIntoView({ behavior: 'smooth', block: 'start' });
    $('#run').click();
  }

  /**
   * QA R2-18: the progress panel is built once; each poll only updates its numbers, so the Cancel button stays the same
   * element (a click is never lost to a re-render). QA R2-17: the elapsed time is a steady clock (m:ss).
   */
  function drawProgress(prog, s) {
    const stopping = s.status === 'cancelling';
    let p = prog.querySelector('[data-prog]');
    if (!p) {
      prog.innerHTML = `<div class="panel" data-prog style="background:rgba(0,0,0,.18);box-shadow:none">
          <div class="row between" style="margin-bottom:12px"><h3 style="margin:0">${icon('hourglass', 'sm')} <span data-title></span></h3>
            <div class="row"><b style="font-variant-numeric:tabular-nums" data-pct></b>
            <button class="btn sm danger" data-cancel>${icon('close', 'sm')} Cancel test</button></div></div>
          <div class="progress" role="progressbar" aria-valuemin="0" aria-label="Games finished"><div class="fill"></div></div>
          <p class="small dim" style="margin:10px 0 0"><span data-line style="font-variant-numeric:tabular-nums"></span> <span data-hint></span></p></div>`;
      p = prog.querySelector('[data-prog]');
      const cancel = p.querySelector('[data-cancel]');
      cancel.onclick = async () => {
        cancel.disabled = true;
        cancel.dataset.busy = '1';
        try { await api.cancelRun(); poll(); } catch (e) { toast(e.message, 'bad'); cancel.disabled = false; delete cancel.dataset.busy; }
      };
    }
    const pct = s.total ? Math.round(100 * s.done / s.total) : 0;
    const left = stopping ? null : eta(s);
    const set = (sel, text) => { const el = p.querySelector(sel); if (el.textContent !== text) el.textContent = text; };
    // R18 lab: say whose run this is (the Real curve and Optimize use the same runner)
    set('[data-title]', stopping ? 'Stopping the test…' : s.source === 'curve' ? 'Running the Real curve’s quick games…' : s.source === 'optimize' ? 'Running Optimize’s before/after test…' : 'Running games…');
    set('[data-pct]', pct + '%');
    const bar = p.querySelector('.progress');
    bar.setAttribute('aria-valuemax', String(s.total));
    bar.setAttribute('aria-valuenow', String(s.done));
    p.querySelector('.fill').style.width = pct + '%';
    const secs = s.ms != null ? s.ms / 1000 : s.seconds;
    set('[data-line]', `${s.done} of ${nGames(s.total)} · ${fmtClock(secs)} elapsed${left != null ? ` · ${left}` : ''}.`);
    set('[data-hint]', stopping ? 'Games already being played are being stopped; finished games keep their results.'
      : 'You can leave this screen; the test keeps running. Closing Proliferate stops it and saves the finished games.');
    const cancel = p.querySelector('[data-cancel]');
    if (stopping) cancel.disabled = true;
    else if (!cancel.dataset.busy) cancel.disabled = false;
  }

  poll(true);
  return () => { alive = false; clearTimeout(timer); cleanupObs.forEach(f => f()); };
}

/** 0.3.3: a run that did not play all its games says so in Past runs ("" = complete, or saved before 0.3.3). */
export function pastState(run) {
  const s = { cancelled: 'stopped early', error: 'stopped by an error', unfinished: 'unfinished: Proliferate closed during it', running: 'running now' }[run.status] || '';
  return s || (run.kind !== 'tournament' && run.partial ? 'stopped early' : '');
}
/** "60 games", or "10 of 60 games" for a run that did not get to its end. */
const pastGames = run => (pastState(run) && run.gamesPlanned > (run.games || 0) ? `${run.games || 0} of ${nGames(run.gamesPlanned)}` : nGames(run.games || 0));

const fmtTime = s => s >= 90 ? `${Math.round(s / 60)} min` : `${Math.round(s)} s`;
/** Elapsed time as a steady clock: 0:07, 1:32, 12:05, 1:02:10 (QA R2-17: no "2 min" at 92 s). */
const fmtClock = s => {
  const t = Math.max(0, Math.floor(s || 0)), h = Math.floor(t / 3600), m = Math.floor(t / 60) % 60, sec = String(t % 60).padStart(2, '0');
  return h ? `${h}:${String(m).padStart(2, '0')}:${sec}` : `${m}:${sec}`;
};

/**
 * QA #26: a time-left estimate that does not jump around. It is re-estimated only when a game finishes (average
 * seconds per finished game x games left, blended with the previous estimate) and otherwise counts down with the
 * clock; it never shows less than "a few seconds" while games are still running.
 */
const etaState = { shown: null, at: 0, done: -1 };
function eta(s) {
  if (!s.done || s.done >= s.total) { etaState.done = s.done; return s.done >= s.total && s.total ? 'finishing' : 'estimating time left'; }
  const now = Date.now();
  if (etaState.shown == null || s.done !== etaState.done) {
    const fresh = s.seconds / s.done * (s.total - s.done);
    const counted = etaState.shown == null ? fresh : Math.max(0, etaState.shown - (now - etaState.at) / 1000);
    etaState.shown = etaState.shown == null ? fresh : 0.5 * fresh + 0.5 * counted;
    etaState.at = now;
    etaState.done = s.done;
  }
  const left = Math.max(0, etaState.shown - (now - etaState.at) / 1000);
  return left < 8 ? 'almost done' : `about ${fmtTime(left >= 90 ? Math.round(left / 30) * 30 : Math.round(left / 5) * 5)} left`;
}
const n1 = v => v == null || v === '' ? '–' : v;

/** 95% Wilson interval in percent, for older summaries without yourWinRange. */
function wilson(wins, n) {
  if (!n) return null;
  const z = 1.96, p = wins / n, d = 1 + z * z / n;
  const c = (p + z * z / (2 * n)) / d, m = z * Math.sqrt(p * (1 - p) / n + z * z / (4 * n * n)) / d;
  return [Math.max(0, (c - m) * 100).toFixed(1), Math.min(100, (c + m) * 100).toFixed(1)];
}

function table(head, rows, numeric = []) {
  return `<div class="tbl-wrap"><table class="tbl"><thead><tr>${head.map((x, i) => `<th class="${numeric.includes(i) ? 'num' : ''}">${esc(x)}</th>`).join('')}</tr></thead>
    <tbody>${rows.map(r => `<tr>${r.map((c, i) => `<td class="${numeric.includes(i) ? 'num' : ''}">${c == null ? '–' : c}</td>`).join('')}</tr>`).join('')}</tbody></table></div>`;
}

/** R18 lab: the settings a run really used (from its summary), e.g. "50 games · 3 random precons · round cap 8 · 2 min per game · seed 1". */
function settingsLine(m) {
  const opp = (m.seatSpecs || []).slice(1), rnd = opp.filter(x => /^\s*random\s*(:|$)/i.test(String(x))).length;
  const nOpp = opp.length || Math.max(0, (m.players || 1) - 1);
  const oppTxt = opp.length && rnd === opp.length ? `${nOpp} random precon${nOpp === 1 ? '' : 's'}` : `${nOpp} opponent${nOpp === 1 ? '' : 's'}`;
  const planned = m.gamesPlanned || (m.games + (m.errors || 0));
  return [nGames(planned), oppTxt, m.maxRounds ? `round cap ${m.maxRounds}` : 'no round cap', `${m.maxMinutes} min per game`,
    `seed ${m.seed}`, m.speedUps && m.speedUps.strongAi ? 'strong AI' : ''].filter(Boolean).join(' · ');
}
const fmtSpan = s => { const t = Math.round(+s || 0); return t < 60 ? `${t} s` : `${Math.floor(t / 60)} min ${String(t % 60).padStart(2, '0')} s`; };
/** R18 lab: when the run started, in words ("today 14:32", "10 Dec 21:05"). */
function startedWords(ms) {
  if (!ms) return '';
  const d = new Date(+ms), now = new Date();
  const hm = d.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
  return d.toDateString() === now.toDateString() ? `today ${hm}` : `${d.toLocaleDateString([], { day: 'numeric', month: 'short' })} ${hm}`;
}
/** R18 lab ("1 game failed"): why games failed, in plain words (DeckTester records the exception; Report lists the reasons). */
function failWords(m) {
  const r = String(((m.errorReasons || [])[0]) || '');
  if (/TimeoutException/.test(r)) return 'it reached the time limit and the AI did not stop within a minute after it, so it was abandoned';
  if (/StackOverflowError/.test(r)) return 'the rules engine went into an endless chain of effects';
  if (/OutOfMemoryError/.test(r)) return 'the app ran out of memory (fewer threads helps)';
  if (/no precon has the colors/.test(r)) return 'no precon has the colours that opponent asked for';
  const cls = (/([A-Za-z]+(?:Exception|Error))/.exec(r) || [])[1];
  return `Forge's rules engine hit an internal error${cls ? ` (${cls})` : ''}, a rare engine bug rather than anything in your deck`;
}

const RES_CSS_ID = 'labtest-css-r18';
// R18 lab (owner: "look at that 2%, look how big that is compared to everything"): equal tiles, no giant number
const RES_CSS = `
.tres-head { align-items: flex-start; flex-wrap: nowrap; gap: 12px; margin-bottom: 14px; }
.tres-head > .btn { flex: none; }
.tres-head h2 { margin: 0; }
.tres-meta { margin: 4px 0 0; }
.tres-tiles { display: grid; grid-template-columns: repeat(5, minmax(0, 1fr)); gap: 12px; margin: 0 0 12px; }
.tres-tiles.c4 { grid-template-columns: repeat(4, minmax(0, 1fr)); }
.tres-tiles .stat { display: flex; flex-direction: column; min-width: 0; }
.tres-tiles .stat .tiny { margin-top: auto; padding-top: 4px; }
.tres-tiles .stat.rate { border-color: color-mix(in srgb, var(--accent) 45%, var(--line)); }
.tres-none { margin-bottom: 14px; align-items: flex-start; }
.tres-none .row { margin-top: 10px; }
.tstand { width: 100%; border-collapse: collapse; font-size: 13px; }
.tstand th { text-align: left; font-weight: 600; color: var(--ink-dim); padding: 6px 8px; border-bottom: 1px solid var(--line); }
.tstand td { padding: 7px 8px; border-bottom: 1px solid color-mix(in srgb, var(--line) 55%, transparent); }
.tstand .n { text-align: right; font-variant-numeric: tabular-nums; }
.tpast-row { display: flex; width: 100%; text-align: left; justify-content: space-between; gap: 12px; }
html.phone .tpast-row { flex-wrap: wrap; justify-content: flex-start; gap: 2px 12px; height: auto; white-space: normal; }   /* 0.3.3: the whole row can be read */
html.phone .tpast-row > span { min-width: 0; overflow-wrap: anywhere; }
.tpast-run { margin: 6px 0 12px; }
@container labpanel (max-width: 640px) {
  .tres-tiles, .tres-tiles.c4 { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .tres-tiles .stat.rate { grid-column: 1 / -1; }
}`;

/**
 * 0.3.2 (Savon / owner: "pick which one plays the other"): one row per seat, so a mirror match counts each seat on its
 * own (wins + losses + draws = games in every row). seats = summary.seats from the server.
 */
export function standingsTable(seats, games) {
  const rows = [...seats].sort((a, b) => (b.wins - a.wins) || (a.seat - b.seat));
  const dup = {};
  seats.forEach(x => { dup[x.deck] = (dup[x.deck] || 0) + 1; });
  return `<table class="tstand"><thead><tr><th>Seat</th><th>Deck</th><th class="n">Won</th><th class="n">Lost</th><th class="n">Draw</th><th class="n">Win rate</th></tr></thead><tbody>
    ${rows.map(x => `<tr><td>${x.seat}${x.seat === 1 ? ' <span class="tiny dim">(tested)</span>' : ''}</td>
      <td>${esc(x.deck)}${dup[x.deck] > 1 && !x.varied ? ' <span class="chip" title="The same deck sits in more than one seat; each seat is counted on its own">mirror</span>' : ''}${x.varied ? ' <span class="tiny dim">(a different precon each game)</span>' : ''}</td>
      <td class="n">${n1(x.wins)}</td><td class="n">${n1(x.losses)}</td><td class="n">${n1(x.draws)}</td><td class="n"><b>${x.winRate ?? 0}%</b></td></tr>`).join('')}
    </tbody></table>
    ${games && games < 10 ? `<p class="tiny dim" style="margin:6px 0 0">${nGames(games)} is a small sample: one lucky draw moves these numbers a lot.</p>` : ''}`;
}

function resCss() {
  if (document.getElementById(RES_CSS_ID)) return;
  const st = document.createElement('style');
  st.id = RES_CSS_ID;
  st.textContent = RES_CSS;
  document.head.appendChild(st);
}

/** Games stopped without a winner count as draws. 0.3.3 (K-1): said below 20 percent too, when the server counted them. */
function capNote(m, atCap, limit) {
  const many = atCap * 5 >= m.games;
  return many || m.gamesAtCap ? `<p class="small${many ? '' : ' dim'}" style="${many ? 'color:var(--warn);' : ''}margin:6px 0 0">${atCap} of ${nGames(m.games)} stopped at ${limit} as a draw, so the win rate ${many ? 'reads' : 'can read'} a little low.</p>` : '';
}

/** The results block. opt: {form: {rounds, minutes}, opps, games, seed, onRerun(summary)} = the form's settings now. */
function resultsView(s, opt = {}) {
  resCss();
  const m = s.summary, x = m.yourMana || {};
  // 2026-12-19: m.you = your seat alone, so Won + Lost + Draw = the games played. The per-deck row (older summaries only)
  // also counted opponent seats that played the same deck: 101 + 105 + 1 = 207 tiles for a 200-game run.
  const you = m.you || (m.decks || []).find(d => d.deck === m.yourDeck) || (m.decks || [])[0] || {};
  const range = m.yourWinRange && m.yourWinRange.length ? m.yourWinRange : wilson(m.yourWins, m.games - (m.errors || 0));
  const rate = m.yourWinRate ?? 0;
  // QA3 N5: games stopped by the round cap / time limit (older summaries: your draws counted as "timeout/draw")
  const atCap = m.gamesAtCap != null ? m.gamesAtCap : ((you.lossesBy || {})['timeout/draw'] || 0);
  // R18 lab: when most games were stopped, there is no win rate to headline at all
  const judged = !!m.games && atCap * 2 < m.games;
  const limit = m.maxRounds ? `the round cap of ${m.maxRounds}${m.maxMinutes ? ` or the ${m.maxMinutes}-minute time limit` : ''}` : `the ${m.maxMinutes}-minute time limit`;
  const rerunLabel = m.maxRounds ? 'Run again with a higher round cap' : 'Run again with more time per game';
  // R18 lab: these results say which settings they were run with, and whether the form above has changed since
  const f = opt.form || {};
  const changed = opt.form && ((m.maxRounds ?? 0) !== f.rounds || m.maxMinutes !== f.minutes || +m.seed !== +opt.seed
    || (m.players || 1) - 1 !== opt.opps || (m.gamesPlanned || (m.games + (m.errors || 0))) !== opt.games);
  const by = o => Object.entries(o || {}).sort((a, b) => b[1] - a[1]).map(([k, v]) => `<span class="chip">${esc(k)} <b style="color:var(--ink)">${v}</b></span>`).join(' ') || '<span class="dim">–</span>';
  const of = `of ${nGames(m.games)}`;
  const tiles = `
      <div class="stat"><div class="k">Won</div><div class="v">${n1(you.wins)}</div><div class="tiny dim">${you.likelyWins ? `${you.likelyWins} ended early as a likely win` : of}</div></div>
      <div class="stat"><div class="k">Lost</div><div class="v">${n1(you.losses)}</div><div class="tiny dim">${of}</div></div>
      <div class="stat" title="Games still going at the round cap or the time limit end as a draw"><div class="k">Draw / time</div><div class="v">${n1(you.draws)}</div><div class="tiny dim">still in at the cap or time limit</div></div>
      <div class="stat"><div class="k">Win round</div><div class="v">${n1(you.avgWinTurn)}</div><div class="tiny dim">${you.avgWinTurn == null || you.avgWinTurn === '' ? 'no wins in this run' : you.medianWinTurn != null && you.medianWinTurn !== '' ? `average · median ${you.medianWinTurn}` : 'average'}</div></div>`;
  const failed = m.errors ? ` <b style="color:var(--bad)">${nGames(m.errors)} failed</b> and ${m.errors === 1 ? 'is' : 'are'} left out of every number: ${esc(failWords(m))}.` : '';
  const el = document.createElement('div');
  el.style.marginTop = '22px';
  el.innerHTML = `
    <div class="divider"></div>
    <div class="row between tres-head">
      <div style="min-width:0"><h2>Results: ${esc(m.yourDeck)}${m.houseRules ? ' <span class="hr-badge" title="Run with House rules: banned cards allowed. Not stored as the deck\'s measured games.">House rules</span>' : ''}</h2>
        <p class="tiny dim tres-meta">Run ${esc(startedWords(s.startedMs))} with ${esc(settingsLine(m))}${changed ? ' · <span style="color:var(--warn)">the settings above have changed since</span>' : ''}</p></div>
      ${s.report ? `<a class="btn sm" href="${esc(url(s.report))}" target="_blank" rel="noopener">${icon('external', 'sm')} Full report</a>` : ''}
    </div>
    ${judged ? `
    <div class="tres-tiles">
      <div class="stat rate"><div class="k">Win rate</div><div class="v">${rate}<small>%</small></div><div class="tiny dim">an average deck: ${m.fairShare}%</div></div>${tiles}
    </div>
    <p class="small dim" style="margin:0">${range ? `Your true win rate is likely between <b style="color:var(--ink)">${range[0]}%</b> and <b style="color:var(--ink)">${range[1]}%</b> (95% range; more games narrow it). ` : ''}An average deck in this ${m.players}-player game wins <b style="color:var(--ink)">${m.fairShare}%</b>.</p>
    ${capNote(m, atCap, limit)}`
    : `
    <div class="notice warn tres-none">${icon('warn')}<div style="flex:1;min-width:0"><b>Not enough finished games to judge.</b>
      ${m.games ? `${atCap === m.games ? `All ${nGames(m.games)}` : `${atCap} of ${nGames(m.games)}`} stopped at ${limit} before anyone won, so a win rate would mean nothing.` : 'No game finished.'}
      ${m.maxRounds && m.maxRounds < DEFAULTS.maxRounds ? `Most ${m.players >= 3 ? `${m.players}-player ` : ''}games need more rounds than that.` : ''}
      ${opt.onRerun ? `<div class="row"><button type="button" class="btn sm primary" data-rerun>${icon('flask', 'sm')} ${rerunLabel}</button></div>` : ''}</div></div>
    <div class="tres-tiles c4">${tiles}</div>`}
    <p class="small dim" style="margin:6px 0 0">${nGames(m.games)} in ${fmtSpan(m.seconds)} (${m.gamesPerMinute} per minute).${failed}</p>
    ${Array.isArray(m.seats) && m.seats.length > 1 ? `<div class="tres-sec"><h3 style="margin:24px 0 10px">Standings <span class="dim small">(every seat)</span></h3>${standingsTable(m.seats, m.games)}</div>` : ''}

    <div class="tres-sec" data-m-fold><h3 style="margin:24px 0 10px">How your games ended</h3>
    <p class="small dim" style="margin:0 0 6px">${Object.keys(you.lossesBy || {}).length ? `How you lost or drew: ${by(you.lossesBy)}` : 'You never lost or drew.'}</p><!-- R19 screens: was "How you lost or drew: –" -->
    <p class="small dim" style="margin:0">${nGames(m.gamesEndedEarly)} ended early (a "likely win" for whoever was clearly ahead); ${+m.concessions ? `${+m.concessions === 1 ? 'once' : `${m.concessions} times`} a player conceded with no outs` : 'no one conceded'}. Rounds count the deck's own turns.</p></div>

    <div class="tres-sec" data-m-fold><h3 style="margin:24px 0 12px">Lands and mana per turn <span class="dim small">(${nGames(x.games || 0)}, end of your turns)</span></h3>
    <div id="manaChart"></div>
    <details style="margin-top:10px"><summary class="small dim" style="cursor:pointer">Show as table</summary><div style="margin-top:10px">
      ${table(['Turn', 'Games', 'Avg lands', 'Avg mana sources', '% played land', `% all colours (${esc(x.deckColors || '')})`, '% commander out'],
        (x.byTurn || []).map(t => [t.turn, t.games, t.avgLands, t.avgManaSources, n1(t.pctLandPlayed), n1(t.pctAllColors), n1(t.pctCommanderOut)]), [0, 1, 2, 3, 4, 5, 6])}</div></details>
    <div class="grid c3" style="margin-top:16px">
      <div class="stat"><div class="k">Missed land drops (turns 1–5)</div><div class="v">${n1(x.pctEarlyTurnsMissed)}<small>%</small></div><div class="tiny dim">${n1(x.missedLandDropsPerGame)} per game</div></div>
      <div class="stat"><div class="k">Stuck on ≤3 lands, turn 5</div><div class="v">${n1(x.pctStuckOn3OrFewerLandsTurn5)}<small>%</small></div><div class="tiny dim">of ${nGames(n1(x.gamesReachingTurn5))}</div></div>
      <div class="stat"><div class="k">Flooded at turn 8</div><div class="v">${n1(x.pctFloodedTurn8)}<small>%</small></div><div class="tiny dim">7+ lands, ≤1 spell in hand</div></div>
      <div class="stat"><div class="k">All colours by turn 3 / 5</div><div class="v">${n1(x.pctAllColorsTurn3)}<small>%</small> / ${n1(x.pctAllColorsTurn5)}<small>%</small></div></div>
      <div class="stat"><div class="k">Mulliganed</div><div class="v">${n1(x.pctMulliganed)}<small>%</small></div><div class="tiny dim">of games</div></div>
      <div class="stat"><div class="k">Cards drawn per game</div><div class="v">${n1(x.avgCardsDrawn)}</div><div class="tiny dim">After the opening hand</div></div>
    </div></div>

    ${x.gamesCommanderCast != null || x.engine ? `<div class="tres-sec" data-m-fold><h3 style="margin:24px 0 12px">${icon('crown', 'sm')} Commander</h3>
      <div class="grid c3">
        ${x.gamesCommanderCast != null ? `<div class="stat"><div class="k">First cast (your turn)</div><div class="v">${n1(x.avgCommanderTurn)} <small>median ${n1(x.medianCommanderTurn)}</small></div><div class="tiny dim">Cast in ${x.gamesCommanderCast} of ${nGames(x.games)}</div></div>` : ''}
        ${x.engine ? `<div class="stat"><div class="k">Cast per game</div><div class="v">${n1(x.engine.avgCommanderCasts)}</div><div class="tiny dim">Left play ${n1(x.engine.avgCommanderLeftBattlefield)}× per game</div></div>
          <div class="stat"><div class="k">Ability used</div><div class="v">${n1(x.engine.pctGamesCommanderActivated)}<small>%</small></div><div class="tiny dim">${n1(x.engine.avgCommanderActivations)}× per game</div></div>` : ''}
      </div></div>` : ''}

    <div class="tres-sec" data-m-fold><h3 style="margin:24px 0 6px">Your cards</h3>
    <div class="notice info" style="margin-bottom:12px">${icon('info')}<div class="small"><b>Correlation, not card quality.</b> Cards get cast more in long games and in games you're already winning, so "win % when cast" shows how games went, not how good a card is.</div></div>
    ${table(['Card', 'Games cast', 'Games seen', 'Win % when cast', 'Win % when not cast'],
      (m.yourCards || []).slice(0, 25).map(c => [cardName(c.card), c.gamesCast, c.gamesSeen, n1(c.winRateWhenCast), n1(c.winRateWhenNotCast)]), [1, 2, 3, 4])}</div>

    <div class="tres-sec" data-m-fold><h3 style="margin:24px 0 12px">You vs each opponent deck</h3>
    ${table(['Opponent deck', 'Games', 'You won', 'They won', 'Other / draw', 'Your win %'],
      (m.headToHead || []).slice().sort((a, b) => b.games - a.games).slice(0, 30).map(o => [esc(o.opponent), o.games, o.yourWins, o.theirWins, o.otherOrDraw, n1(o.yourWinRate)]), [1, 2, 3, 4, 5])}</div>
    ${s.folder ? `<p class="tiny dim tres-folder" style="margin-top:12px">Saved in your results folder as <code>${esc(String(s.folder).split(/[\\/]/).filter(Boolean).pop())}</code>. <span title="Older automatic reports are deleted after each test. A report folder you rename, or add a file to, is never deleted.">The newest 200 test reports are kept.</span></p>` : ''}`;   // R15 lab-verify: the results cap (Report.prune)
  const turns = x.byTurn || [];
  if (turns.length) {
    el.querySelector('#manaChart').appendChild(lineChart([
      { name: 'Lands', color: 'var(--accent)', points: turns.map(t => ({ x: t.turn, y: t.avgLands })) },
      { name: 'Mana sources', color: 'var(--info)', dash: true, points: turns.map(t => ({ x: t.turn, y: t.avgManaSources })) },
    ], { xLabel: 'Turn', yLabel: 'Average count', height: 230 }));
  } else {
    el.querySelector('#manaChart').innerHTML = '<p class="dim small">No mana data in this run.</p>';
  }
  el.querySelector('[data-rerun]')?.addEventListener('click', () => opt.onRerun(m));   // R18 lab
  return el;
}
