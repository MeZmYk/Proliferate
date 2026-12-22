// Proliferate: Deck Lab "Simulate a tournament" (0.3.2). Its own screen, opened only from the quiet link under Test vs AI's
// Run buttons (owner: "available, but not forced"). Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
import { decks, get, post, askAgainIn } from '../common/api.js';
import { esc, icon, toast, isDeckFile, deckTitle, confirmDialog } from '../common/ui.js';
import { makePicker } from '../common/picker.js';
import { readJson, writeJson } from '../common/store.js';
import { savedDeckLine } from '../common/saveddeck.js';

const KEY = 'stackwise.tournamentOpts';
const DEFAULTS = { decks: [], rounds: 3, gamesPerPod: 1, finalTable: true, strongAi: false, maxRounds: 25, maxMinutes: 20, threads: 2, seed: 1 };
const MIN = 4, MAX = 32;

/** Pod sizes for n decks, as the server plays them (Tournament.podSizes). */
export function podSizes(n) {
  if (n === 4) return [4];
  if (n < 6) return [];
  const pods = Math.ceil(n / 4), base = Math.floor(n / pods), extra = n % pods;
  return Array.from({ length: pods }, (_, i) => base + (i < extra ? 1 : 0));
}
/** Games an event plays (Tournament.plannedGames). */
export function plannedGames(n, rounds, gamesPerPod, finalTable) {
  const pods = podSizes(n).length;
  return pods ? rounds * pods * gamesPerPod + (finalTable && n > 4 ? 3 : 0) : 0;
}
/** Seconds an event takes (Tournament.estimateSeconds): a round's pods share the threads, so do the final's games. */
export function estimateSeconds(n, rounds, gamesPerPod, finalTable, threads, gameThreadSeconds) {
  const pods = podSizes(n).length, t = Math.max(1, threads);
  if (!pods) return 0;
  return Math.round(rounds * Math.ceil(pods / t) * gamesPerPod * gameThreadSeconds + (finalTable && n > 4 ? Math.ceil(3 / t) * gameThreadSeconds : 0));
}
const minutes = s => { const m = Math.round(s / 60); return s < 60 ? 'under a minute' : s < 5400 ? `${m} minute${m === 1 ? '' : 's'}` : `${(s / 3600).toFixed(1)} hours`; };
const nameOf = spec => spec.startsWith('precon:') ? spec.slice(7) : deckTitle(spec);
const gamesWord = n => `${n} game${n === 1 ? '' : 's'}`;

const CSS = `
.tourney .step { display: flex; gap: 12px; margin-bottom: 20px; }
.tourney .num { flex: none; width: 26px; height: 26px; border-radius: 50%; background: var(--panel-hi); border: 1px solid var(--line); display: grid; place-items: center; font-weight: 700; font-size: 13px; }
.tourney .grow { flex: 1; min-width: 0; }
.tourney h2 { font-size: 16px; margin: 2px 0 10px; }
.tourney .chips { display: flex; flex-wrap: wrap; gap: 6px; }
.tourney .tchip { display: inline-flex; align-items: center; gap: 6px; background: var(--bg2); border: 1px solid var(--line); border-radius: 999px; padding: 4px 6px 4px 11px; font-size: 12.5px; max-width: 100%; }
.tourney .tchip button { background: none; border: 0; color: var(--ink-dim); cursor: pointer; padding: 0 4px; font-size: 14px; line-height: 1; }
.tourney .tchip button:hover { color: var(--ink); }
.tourney .est { background: color-mix(in srgb, var(--accent) 8%, transparent); border: 1px solid color-mix(in srgb, var(--accent) 30%, transparent); border-radius: 10px; padding: 10px 14px; }
.tourney .fmt { display: flex; gap: 26px; flex-wrap: wrap; }
.tourney .fmt .lbl { font-size: 12.5px; color: var(--ink-dim); margin-bottom: 6px; }
.tourney .bar { height: 8px; background: var(--bg2); border-radius: 99px; overflow: hidden; margin: 10px 0 6px; }
.tourney .bar i { display: block; height: 100%; background: var(--accent); transition: width .4s; }
.ttable { width: 100%; border-collapse: collapse; font-size: 13px; }
.ttable th { text-align: left; color: var(--ink-dim); font-weight: 600; padding: 6px 8px; border-bottom: 1px solid var(--line); }
.ttable td { padding: 7px 8px; border-bottom: 1px solid color-mix(in srgb, var(--line) 55%, transparent); }
.ttable .n { text-align: right; font-variant-numeric: tabular-nums; }
.tourney .champ { display: flex; align-items: center; gap: 12px; padding: 12px 16px; border-radius: 12px; border: 1px solid color-mix(in srgb, var(--accent) 45%, var(--line)); background: color-mix(in srgb, var(--accent) 10%, transparent); margin-bottom: 16px; }
.tourney .pods { display: grid; gap: 10px; margin-top: 10px; }
.tourney .pod { border: 1px solid var(--line); border-radius: 10px; padding: 8px 12px; font-size: 12.5px; }
.tourney .pickpane { margin-top: 10px; max-width: 560px; }
`;

function ensureCss() {
  if (document.getElementById('tourney-css')) return;
  const s = document.createElement('style'); s.id = 'tourney-css'; s.textContent = CSS; document.head.appendChild(s);
}

/** Standings rows (rank, deck, points, W/L/D, win rate). Also used by Past runs (Test vs AI). */
export function tourTable(rows, { points = true, champion = '' } = {}) {
  ensureCss();
  return `<table class="ttable"><thead><tr><th>#</th><th>Deck</th>${points ? '<th class="n">Points</th>' : ''}<th class="n">Won</th><th class="n">Lost</th><th class="n">Draw</th><th class="n">Win rate</th></tr></thead><tbody>
    ${rows.map((r, i) => `<tr><td>${r.rank ?? i + 1}</td><td>${esc(r.deck)}${champion && r.deck === champion ? ' <span class="chip" title="Won the final table">winner</span>' : ''}</td>${points ? `<td class="n"><b>${r.points}</b></td>` : ''}<td class="n">${r.wins}</td><td class="n">${r.losses}</td><td class="n">${r.draws}</td><td class="n">${r.winRate ?? 0}%</td></tr>`).join('')}
  </tbody></table>`;
}

/** 0.3.3: what a pod's row says besides its results: failed games (left out of the points), why it stopped early. */
export function podNotes(p) {
  const bits = [];
  if (p.errors) bits.push(`${gamesWord(p.errors)} failed (engine error), not counted`);
  if (p.note) bits.push(String(p.note));
  const again = p.replayed ? ` <span class="dim">· ${gamesWord(p.replayed)} failed once and ${p.replayed === 1 ? 'was' : 'were'} played again</span>` : '';
  return again + (bits.length ? ` <span style="color:var(--warn)">· ${esc(bits.join('. '))}</span>` : '');
}

export function podsHtml(st) {
  const active = st.status === 'running' || st.status === 'paused' || st.status === 'starting';
  const pod = (p, title) => `<div class="pod"><b>${esc(title)}</b>${p.seats ? ' · ' + p.seats.map(s => `${esc(s.deck)} <span class="dim">${s.wins}W${s.draws ? ` ${s.draws}D` : ''}</span>`).join(' · ') : ` <span class="dim">${active ? 'playing…' : 'no game finished'}</span>`}${podNotes(p)}</div>`;
  const rounds = (st.roundsLog || []).map(r => `<div><div class="small" style="font-weight:600;margin-top:6px">Round ${r.round}</div><div class="pods">${(r.pods || []).map(p => pod(p, `Pod ${p.pod}`)).join('')}</div></div>`).join('');
  return rounds + (st.final ? `<div><div class="small" style="font-weight:600;margin-top:6px">Final table</div><div class="pods">${pod(st.final, 'Top 4')}</div></div>` : '');
}

export async function render(view) {
  ensureCss();
  let alive = true, timer = 0, basis = { gameThreadSeconds: 88, fromRuns: 0, maxThreads: 2 };
  const o = { ...DEFAULTS, ...(readJson(KEY, {}) || {}) };
  const save = () => writeJson(KEY, o);
  view.classList.add('tourney');
  view.innerHTML = `
    <div class="page-head"><div><div class="eyebrow">Deck Lab · Tournament</div><h1>Simulate a tournament</h1>
      <p>Forge's AI plays an event between the decks you pick: rounds of 4-player pods, then a final table. Nothing to click while it runs.</p></div></div>
    <div class="panel" id="tbody"><div class="skeleton" style="height:160px"></div></div>`;
  const $ = s => view.querySelector(s);
  const body = $('#tbody');

  let mine = [], precons = [];
  try {
    const d = await decks();
    mine = (d.mine || []).filter(isDeckFile);
    precons = d.precons || [];
    basis = await get('/api/tournament/estimate').catch(() => basis) || basis;
  } catch (e) {
    body.innerHTML = `<p class="small" style="color:var(--bad)">${esc(e.message)}</p>`;
    return () => { alive = false; };
  }
  if (!alive) return;
  o.decks = (o.decks || []).filter(s => s.startsWith('precon:') ? precons.some(p => 'precon:' + p.name === s) : mine.includes(s));
  o.threads = Math.max(1, Math.min(o.threads | 0 || 2, basis.maxThreads || 2));

  // ---------------------------------------------------------------- setup
  function drawSetup() {
    const n = o.decks.length;
    const ok = n >= MIN && n <= MAX && n !== 5;
    const games = plannedGames(n, o.rounds, o.gamesPerPod, o.finalTable);
    const own = o.strongAi && basis.strongFromRuns;   // 0.3.3: Strong AI games are timed from your Strong AI runs
    const perGame = own ? basis.strongGameThreadSeconds : basis.gameThreadSeconds, fromRuns = own ? basis.strongFromRuns : basis.fromRuns;
    const secs = estimateSeconds(n, o.rounds, o.gamesPerPod, o.finalTable, o.threads, perGame);
    const pods = podSizes(n);
    body.innerHTML = `
      <div class="step"><div class="num">1</div><div class="grow">
        <h2>Pick the decks <span class="dim small" style="font-weight:400">· ${n} picked (${MIN} to ${MAX})</span></h2>
        <div class="chips" id="chips">${o.decks.map(s => `<span class="tchip" data-spec="${esc(s)}">${esc(nameOf(s))}<button type="button" aria-label="Remove ${esc(nameOf(s))}" data-rm>&times;</button></span>`).join('') || '<span class="small dim">No decks yet.</span>'}</div>
        <div id="deckNotes" class="editor" style="display:flex;flex-direction:column;gap:6px;margin-top:10px" hidden></div>
        <div class="row" style="margin-top:10px;gap:8px;flex-wrap:wrap">
          <button type="button" class="btn sm" data-add="mine"${mine.length ? '' : ' disabled title="No decks of your own yet"'}>+ My decks</button>
          <button type="button" class="btn sm" data-add="precon">+ Precons</button>
          <button type="button" class="btn sm" data-add="random4">+ 4 random precons</button>
          ${n ? '<button type="button" class="btn sm ghost" data-clear>Clear</button>' : ''}</div>
        <div class="pickpane" id="pickpane" hidden></div>
      </div></div>
      <div class="step"><div class="num">2</div><div class="grow">
        <h2>Format</h2>
        <p class="small dim" style="margin:-4px 0 10px">Rounds of 4-player pods drawn at random (from round 2, decks with similar points meet), then the top 4 play a final table.${pods.some(x => x === 3) ? ' With this many decks some pods have 3 players.' : ''}</p>
        <div class="fmt">
          <div><div class="lbl">Rounds</div><div class="seg" role="group" aria-label="Rounds">${[2, 3, 4, 5].map(r => `<button type="button" data-rounds="${r}" aria-pressed="${o.rounds === r}">${r}</button>`).join('')}</div></div>
          <div><div class="lbl">Games per pod</div><div class="seg" role="group" aria-label="Games per pod">${[1, 3].map(g => `<button type="button" data-gpp="${g}" aria-pressed="${o.gamesPerPod === g}">${g}</button>`).join('')}</div></div>
          <div><div class="lbl">Final table</div><div class="seg" role="group" aria-label="Final table"><button type="button" data-final="1" aria-pressed="${o.finalTable}">Top 4 · 3 games</button><button type="button" data-final="0" aria-pressed="${!o.finalTable}">None</button></div></div>
        </div>
        <p class="tiny dim" style="margin:8px 0 0">Points per game: win 3, draw 1, loss 0. Ties: most wins, then the earlier average winning round.</p>
      </div></div>
      <details style="margin:0 0 16px 38px" id="adv"><summary class="small dim" style="cursor:pointer">Advanced: AI difficulty, round cap, minutes per game, games at once, seed</summary>
        <div class="row" style="margin-top:12px;gap:18px;align-items:flex-end;flex-wrap:wrap">
          <div><div class="small dim" style="margin-bottom:6px">AI difficulty</div><div class="seg" role="group" aria-label="AI difficulty"><button type="button" data-ai="0" aria-pressed="${!o.strongAi}">Standard</button><button type="button" data-ai="1" aria-pressed="${!!o.strongAi}">Strong</button></div></div>
          <label class="field" title="A game still going after this many rounds ends as a draw">Round cap<input type="number" id="maxRounds" min="8" value="${o.maxRounds}"></label>
          <label class="field">Minutes per game<input type="number" id="maxMinutes" min="2" value="${o.maxMinutes}"></label>
          <label class="field">Games at once<input type="number" id="threads" min="1" max="${basis.maxThreads || 2}" value="${o.threads}"></label>
          <label class="field" title="The same seed and decks draw the same pods">Seed<input type="number" id="seed" value="${o.seed}"></label>
        </div></details>
      <div class="est" style="margin-left:38px">${ok
        ? `<b>${n} decks · ${o.rounds} rounds × ${pods.length} pod${pods.length === 1 ? '' : 's'} × ${gamesWord(o.gamesPerPod)}${o.finalTable && n > 4 ? ' + final table 3 games' : ''} = ${gamesWord(games)}</b><br>
           <span class="small dim">About <b style="color:var(--ink)">${minutes(secs)}</b> on this PC (${fromRuns ? `from your last ${fromRuns} ${own ? 'Strong AI ' : ''}test run${fromRuns === 1 ? '' : 's'}` : 'measured on a typical PC'}: about <b style="color:var(--ink)">${Math.round(perGame / Math.min(o.threads, 2))} s</b> per 4-player game with ${o.threads} at once; one long game can add a few minutes${o.strongAi && !own ? '; Strong AI takes longer than this' : ''}).</span>`
        : `<span class="small">${n === 5 ? 'Pick one more deck (or one fewer): 5 decks can\'t be split into pods of 3 or 4.' : `Pick at least ${MIN} decks to see how long it takes.`}</span>`}</div>
      <div class="row" style="margin:18px 0 0 38px"><button type="button" class="btn lg primary" id="start"${ok ? '' : ' disabled'}>${icon('flask')} Start tournament</button><span id="startErr" class="small" style="color:var(--bad)"></span></div>`;
    drawNotes();
    bindSetup();
  }

  // 0.3.3: a short deck, or cards in its file that are not in the deck: said here, as in Play setup; it never blocks Start
  const lines = new Map();
  let notesRun = 0;
  async function drawNotes() {
    const my = ++notesRun, box = $('#deckNotes');
    for (const f of o.decks.filter(s => !s.startsWith('precon:'))) {
      if (!lines.has(f)) { const l = await savedDeckLine(f); if (l != null) lines.set(f, l); }   // not read: asked again at the next change
      if (!alive || my !== notesRun) return;
      if (lines.get(f)) { box.hidden = false; box.insertAdjacentHTML('beforeend', `<div class="problem soft">${icon('info', 'sm')}<span><b>${esc(nameOf(f))}</b>: ${esc(lines.get(f))}</span></div>`); }
    }
  }

  function bindSetup() {
    body.querySelectorAll('[data-rm]').forEach(b => b.onclick = () => { o.decks = o.decks.filter(s => s !== b.parentElement.dataset.spec); save(); drawSetup(); });
    const pane = $('#pickpane');
    const addSpec = s => { if (!o.decks.includes(s) && o.decks.length < MAX) { o.decks.push(s); lines.delete(s); save(); } };
    body.querySelectorAll('[data-add]').forEach(b => b.onclick = () => {
      const kind = b.dataset.add;
      if (kind === 'random4') {
        const pool = precons.map(p => 'precon:' + p.name).filter(s => !o.decks.includes(s));
        for (let i = 0; i < 4 && pool.length && o.decks.length < MAX; i++) addSpec(pool.splice(Math.floor(Math.random() * pool.length), 1)[0]);
        drawSetup();
        return;
      }
      if (!pane.hidden && pane.dataset.kind === kind) { pane.hidden = true; return; }
      pane.hidden = false;
      pane.dataset.kind = kind;
      pane.innerHTML = '';
      const items = kind === 'mine'
        ? mine.filter(f => !o.decks.includes(f)).map(f => ({ value: f, label: deckTitle(f) }))
        : precons.filter(p => !o.decks.includes('precon:' + p.name)).map(p => ({ value: 'precon:' + p.name, label: p.name, colors: p.colors || '' }));
      makePicker(pane, items, { placeholder: kind === 'mine' ? `Search ${items.length} of your decks…` : `Search ${items.length} precons…`, label: kind === 'mine' ? 'My decks' : 'Precons', maxHeight: 280,
        empty: 'All of them are picked.', onPick: v => { addSpec(v); drawSetup(); const again = body.querySelector(`[data-add="${kind}"]`); if (again) again.click(); } });
    });
    body.querySelector('[data-clear]')?.addEventListener('click', () => { o.decks = []; save(); drawSetup(); });
    body.querySelectorAll('[data-rounds]').forEach(b => b.onclick = () => { o.rounds = +b.dataset.rounds; save(); drawSetup(); });
    body.querySelectorAll('[data-gpp]').forEach(b => b.onclick = () => { o.gamesPerPod = +b.dataset.gpp; save(); drawSetup(); });
    body.querySelectorAll('[data-final]').forEach(b => b.onclick = () => { o.finalTable = b.dataset.final === '1'; save(); drawSetup(); });
    body.querySelectorAll('[data-ai]').forEach(b => b.onclick = () => { o.strongAi = b.dataset.ai === '1'; save(); const open = $('#adv').open; drawSetup(); $('#adv').open = open; });
    for (const id of ['maxRounds', 'maxMinutes', 'threads', 'seed']) $('#' + id).onchange = () => {
      o[id] = +$('#' + id).value;
      if (id === 'threads') o.threads = Math.max(1, Math.min(o.threads | 0, basis.maxThreads || 2));
      save(); drawSetup(); $('#adv').open = true;
    };
    $('#start').onclick = async () => {
      $('#start').disabled = true;
      try {
        const r = await post('/api/tournament/start', { decks: o.decks, rounds: o.rounds, gamesPerPod: o.gamesPerPod, finalTable: o.finalTable,
          format: 'commander', maxRounds: Math.max(8, o.maxRounds | 0), maxMinutes: Math.max(2, o.maxMinutes | 0), threads: o.threads, strongAi: o.strongAi, seed: o.seed });
        if (r.error) throw new Error(r.error);
        watch();
      } catch (e) { $('#startErr').textContent = e.message; $('#start').disabled = false; }
    };
  }

  // ---------------------------------------------------------------- running / results
  function drawRun(st) {
    const active = st.status === 'running' || st.status === 'paused' || st.status === 'starting';
    const pct = st.gamesTotal ? Math.min(100, Math.round(100 * st.gamesDone / st.gamesTotal)) : 0;
    const elapsed = st.startedMs ? (Date.now() - st.startedMs) / 1000 : 0;
    const left = st.gamesDone > 0 ? Math.max(0, elapsed / st.gamesDone * (st.gamesTotal - st.gamesDone)) : 0;
    const where = st.phase === 'final' ? 'Final table' : `Round ${st.round || 1} of ${st.rounds} · pod ${Math.min((st.podsDone || 0) + 1, st.podsInRound || 1)} of ${st.podsInRound || 1}`;
    const champ = st.final && st.final.champion;
    const empty = !active && !(st.gamesCounted ?? st.gamesDone);   // 0.3.3 (hunt): no game counted: decks ranked 1 to 4 meant nothing
    body.innerHTML = `
      ${active ? `
      <div class="row between"><b>${st.status === 'paused' ? 'Paused · ' : ''}${esc(where)}</b>
        <span class="row" style="gap:8px">${st.status === 'paused'
          ? `<button type="button" class="btn sm primary" data-resume>Resume</button>`
          : `<button type="button" class="btn sm" data-pause title="The games in progress finish first">Pause</button>`}
          <button type="button" class="btn sm" data-cancel>${icon('close', 'sm')} Cancel</button></span></div>
      <div class="bar"><i style="width:${pct}%"></i></div>
      <div class="small dim">${st.gamesDone} of ${gamesWord(st.gamesTotal)} · ${minutes(elapsed)} elapsed${st.gamesDone ? ` · about ${minutes(left)} left` : ''}. You can leave this screen; it keeps running. Closing Proliferate stops it and saves the finished games.</div>`
      : `
      ${champ ? `<div class="champ">${icon('star')}<div><div class="small dim">Tournament winner (final table)</div><b style="font-size:18px">${esc(champ)}</b></div></div>` : ''}
      <div class="row between"><b>${st.status === 'cancelled' ? 'Cancelled' : st.status === 'error' ? 'Stopped by an error' : 'Finished'} · ${st.decks} decks · ${st.status === 'done' ? gamesWord(st.gamesCounted ?? st.gamesDone) : `${st.gamesCounted ?? st.gamesDone} of ${gamesWord(st.gamesTotal)}`}</b>
        <button type="button" class="btn sm primary" data-new>New tournament</button></div>
      ${st.error ? `<p class="small" style="color:var(--bad)">${esc(st.error)}</p>` : ''}
      ${st.warning ? '' : empty ? '<p class="small dim" style="margin:6px 0 0">No game finished, so there are no standings.</p>' : '<p class="small dim" style="margin:6px 0 0">Kept in Past runs (Test vs AI).</p>'}`}
      ${st.gamesFailed ? `<p class="small" style="color:var(--warn);margin:6px 0 0">${gamesWord(st.gamesFailed)} failed (engine error) and ${st.gamesFailed === 1 ? 'is' : 'are'} not counted: no deck got points for ${st.gamesFailed === 1 ? 'it' : 'them'}. The pod is named below.</p>` : ''}
      ${st.warning ? `<p class="small" style="color:var(--bad);margin:6px 0 0">${esc(st.warning)}</p>` : ''}
      ${empty ? '' : `<h2 style="margin:20px 0 8px">Standings${st.finalTable ? ' <span class="dim small" style="font-weight:400">(points from the rounds; Won/Lost include the final table)</span>' : ''}</h2>
      ${tourTable(st.standings || [], { champion: champ || '' })}
      <details style="margin-top:14px"${active ? '' : ' open'}><summary class="small dim" style="cursor:pointer">Rounds and pods (who played whom, each deck's wins)</summary>${podsHtml(st)}</details>`}`;
    body.querySelector('[data-pause]')?.addEventListener('click', async () => { await post('/api/tournament/pause', {}); poll(); });
    body.querySelector('[data-resume]')?.addEventListener('click', async () => { await post('/api/tournament/resume', {}); poll(); });
    body.querySelector('[data-cancel]')?.addEventListener('click', async () => {
      // 0.3.3 (hunt): one stray click ended hours of play
      const n = st.gamesDone || 0;
      if (!await confirmDialog('Cancel this tournament?', `It stops for good and cannot be continued. ${n ? `The ${n === 1 ? 'one game' : n + ' games'} played so far ${n === 1 ? 'is' : 'are'} kept in Past runs.` : 'No game has finished yet, so nothing is kept.'} Pause keeps your place instead.`, 'Cancel the tournament', 'danger', 'Keep it going')) return;
      let last = null;
      try { await post('/api/tournament/cancel', {}); last = await get('/api/tournament/status').catch(() => null); } catch (e) { toast(e.message, 'bad'); return; }
      toast(((last && last.gamesDone) ?? n) ? 'Tournament cancelled. The games played so far are kept.' : 'Tournament cancelled.');
      poll();
    });
    body.querySelector('[data-new]')?.addEventListener('click', () => { o.seen = st.startedMs; save(); drawSetup(); });
  }

  let missed = 0;   // looks in a row without an answer
  async function poll() {
    clearTimeout(timer);
    let st;
    try { st = await get('/api/tournament/status'); } catch {
      clearTimeout(timer);
      if (alive) timer = setTimeout(poll, askAgainIn(missed++));   // 0.3.3: less often each time (every 3 s, for good)
      return;
    }
    if (!alive) return;
    missed = 0;
    clearTimeout(timer);
    const active = st.status === 'running' || st.status === 'paused' || st.status === 'starting';
    if (active || (st.standings && st.status !== 'idle' && o.seen !== st.startedMs)) drawRun(st);
    else drawSetup();
    if (active) timer = setTimeout(poll, 1500);
  }
  function watch() { poll(); }

  await poll();
  return () => { alive = false; clearTimeout(timer); };
}
