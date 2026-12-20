// Smoke test of the packaged Mac app (CI: .github/workflows/mac.yml; tools/mac/smoke.sh starts the app first).
// Needs Node 22 (fetch + WebSocket built in) and, for the page check, playwright-core in $PW_DIR/node_modules.
//   1. the server answers and Forge's card database finishes loading
//   2. headless Chrome opens the app's Home and Deck Lab pages without page errors (screenshots in $OUT_DIR)
//   3. Deck Lab's bracket check of the starter deck
//   4. a Commander game against 1 AI: join the seat, answer the opening decisions and some turns, then concede
// Exit code 0 = all passed. Every step prints one PASS/FAIL line.
import { writeFileSync, mkdirSync } from 'node:fs';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';

const PORT = +(process.env.PROLIFERATE_PORT || 7778);
const BASE = `http://127.0.0.1:${PORT}`;
const OUT = process.env.OUT_DIR || 'smoke-out';
const DECK = 'example-mutant-menace.txt';
mkdirSync(OUT, { recursive: true });
const results = [];
const sleep = ms => new Promise(r => setTimeout(r, ms));
function report(name, ok, detail = '') {
  results.push({ name, ok, detail });
  console.log(`${ok ? 'PASS' : 'FAIL'} ${name}${detail ? ' - ' + detail : ''}`);
}
async function json(path, body) {
  const r = await fetch(BASE + path, body === undefined ? {} : { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) });
  return r.json();
}

async function waitReady() {
  const until = Date.now() + 8 * 60_000;
  let last = '';
  while (Date.now() < until) {
    try {
      const s = await json('/api/status');
      if (s.ready) return s;
      last = JSON.stringify(s).slice(0, 200);
    } catch (e) { last = String(e); }
    await sleep(2000);
  }
  throw new Error('the card database did not finish loading in 8 minutes: ' + last);
}

async function pageCheck() {
  const dir = process.env.PW_DIR;
  if (!dir) { report('page: Home + Deck Lab in headless Chrome', false, 'PW_DIR not set'); return; }
  const { chromium } = await import(pathToFileURL(join(dir, 'node_modules', 'playwright-core', 'index.mjs')).href);
  const chrome = process.env.CHROME || '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome';
  const browser = await chromium.launch({ executablePath: chrome, headless: true });
  try {
    const page = await browser.newPage({ viewport: { width: 1440, height: 900 } });
    const errors = [];
    page.on('pageerror', e => errors.push('pageerror: ' + e.message));
    page.on('console', m => { if (m.type() === 'error' && !/favicon|Failed to load resource|scryfall|ERR_INTERNET|ERR_NAME/i.test(m.text())) errors.push('console: ' + m.text()); });
    await page.goto(BASE + '/app/', { waitUntil: 'domcontentloaded' });
    await page.waitForFunction(() => document.body && document.body.innerText.length > 200, null, { timeout: 60_000 });
    await sleep(2500);
    const home = await page.evaluate(() => ({ title: document.title, mac: document.documentElement.classList.contains('mac'), text: document.body.innerText.slice(0, 400) }));
    await page.screenshot({ path: join(OUT, 'home.png') });
    report('page: Home opens', /Proliferate/i.test(home.title + home.text), `title "${home.title}"`);
    report('page: knows it runs on a Mac (html.mac)', home.mac);
    await page.goto(BASE + '/app/#/lab', { waitUntil: 'domcontentloaded' });
    await sleep(3500);
    await page.screenshot({ path: join(OUT, 'deck-lab.png') });
    const lab = await page.evaluate(() => document.body.innerText.slice(0, 300));
    report('page: Deck Lab opens', lab.length > 50, lab.replace(/\s+/g, ' ').slice(0, 80));
    // the first-run question (a fresh browser profile; ?tour=1 because the tour stays quiet for automated browsers)
    await page.goto(BASE + '/app/?tour=1#/home', { waitUntil: 'domcontentloaded' });
    let tour = false;
    try { await page.waitForFunction(() => /Welcome to Proliferate/.test(document.body.innerText) && !!document.querySelector('dialog[open]'), null, { timeout: 30_000 }); tour = true; } catch { /* reported below */ }
    await page.screenshot({ path: join(OUT, 'first-run-tour.png') });
    report('page: the first-run tour question shows', tour);
    report('page: no page errors', errors.length === 0, errors.slice(0, 5).join(' | '));
  } finally {
    await browser.close();
  }
}

async function libraryCheck() {
  const d = await json('/api/decks');
  const precons = d.precons || d.precon || [];
  const mine = d.mine || d.decks || d.files || [];
  report('precons load', Array.isArray(precons) ? precons.length > 50 : Object.keys(precons).length > 50, `${Array.isArray(precons) ? precons.length : Object.keys(precons).length} precons, ${Array.isArray(mine) ? mine.length : '?'} own decks`);
  report('starter deck is in the decks folder', JSON.stringify(mine).includes('example-mutant-menace'));
  // Deck Lab import: a pasted list saved to the decks folder, then the bracket check of it
  const list = '1 Atraxa, Praetors\' Voice\n1 Sol Ring\n1 Arcane Signet\n1 Command Tower\n1 Evolution Sage\n1 Thrummingbird\n1 Contagion Clasp\n1 Swords to Plowshares\n10 Forest\n10 Island\n10 Plains\n10 Swamp';
  const chk = await json('/api/check', { text: list, format: 'commander', commanders: ["Atraxa, Praetors' Voice"], name: 'CI import' });
  report('Deck Lab: a pasted list is read', Array.isArray(chk.lines) && chk.lines.every(l => l.ok), (chk.problems || []).slice(0, 3).join(' | '));
  const save = await json('/api/deck/save', { name: 'CI import', text: '1 Atraxa, Praetors\' Voice *CMDR*\n' + list.split('\n').slice(1).join('\n'), overwrite: true });
  report('Deck Lab: import saves the deck', save.ok !== false, save.error || save.file || '');
  const b = await json('/api/bracket', { file: save.file || 'CI import.txt' });
  report('Deck Lab: bracket check of the imported deck', b.ok !== false && b.bracket !== undefined, `bracket ${JSON.stringify(b.bracket)}${b.error ? ' error: ' + b.error : ''}`);
}

async function bracketCheck() {
  const r = await json('/api/bracket', { file: DECK });
  const n = r.bracketNumber ?? r.bracket?.number ?? r.number ?? r.bracket;
  report('Deck Lab bracket check', r.ok !== false && n !== undefined, `bracket ${JSON.stringify(n)}${r.error ? ' error: ' + r.error : ''}`);
}

// One game: you (the starter deck) against 1 AI with a random precon. Answers simply: keep the opening hand, pass or
// take the first allowed choice, then concede after a few turns.
async function gameCheck() {
  const start = await json('/api/game/start', { format: 'commander', you: { name: 'You', deck: { file: DECK } },
    opponents: [{ name: 'Alice', deck: { random: true } }], seed: 7 });
  if (start.ok === false) { report('game: start vs 1 AI', false, start.error); return; }
  report('game: start vs 1 AI', true, start.ws || '');
  const ws = new WebSocket(start.ws || `ws://127.0.0.1:${+PORT + 1}/`);
  let decisions = 0, errors = 0, maxTurn = 0, over = null, welcome = false, lastSeq = -1, kinds = new Set();
  const done = new Promise(resolve => {
    const stopAt = setTimeout(() => resolve('timeout'), 180_000);
    ws.onopen = () => ws.send(JSON.stringify({ type: 'join', seat: 1 }));
    ws.onerror = e => { clearTimeout(stopAt); resolve('socket error ' + (e.message || '')); };
    ws.onclose = () => { clearTimeout(stopAt); resolve('closed'); };
    ws.onmessage = ev => {
      const m = JSON.parse(ev.data);
      if (m.type === 'welcome') welcome = true;
      if (m.state && m.state.turn) maxTurn = Math.max(maxTurn, m.state.turn);
      if (typeof m.turn === 'number') maxTurn = Math.max(maxTurn, m.turn);
      if (m.type === 'error') errors++;
      if (m.type === 'gameOver') { over = m; clearTimeout(stopAt); resolve('gameOver'); return; }
      if (m.type !== 'decision') return;
      decisions++;
      kinds.add(m.kind);
      if (decisions > 60 || maxTurn >= 4) { ws.send(JSON.stringify({ seq: m.seq, concede: true })); return; }
      const retry = m.seq === lastSeq;   // the same decision again after an error: take the first option instead
      lastSeq = m.seq;
      const opts = m.options || [];
      const label = o => String(o.label ?? o.text ?? o.name ?? '');
      let reply;
      if (m.kind === 'number' && !opts.length) reply = { number: m.min ?? 0 };
      else if (m.kind === 'text') reply = { text: m.initial ?? '' };
      else if (m.kind === 'assignDamage' || m.kind === 'divide') {
        const auto = opts.find(o => /auto/i.test(label(o)));
        reply = auto ? { choose: [auto.id] } : { choose: opts.length ? [opts[0].id] : [] };
      } else {
        const easy = !retry && opts.find(o => /^(keep|pass|ok|done|play|no|skip|end turn|confirm)\b/i.test(label(o)));
        const min = Math.max(m.min ?? 0, m.pickMin ?? 0);
        if (easy) reply = { choose: [easy.id] };
        else if (min === 0 && !retry) reply = { choose: [] };
        else reply = { choose: opts.slice(0, Math.max(1, min)).map(o => o.id) };
      }
      ws.send(JSON.stringify({ seq: m.seq, ...reply }));
    };
  });
  const how = await done;
  try { ws.close(); } catch { /* closed */ }
  report('game: joined seat 1', welcome);
  report('game: answered decisions', decisions >= 3, `${decisions} decisions (${[...kinds].join(', ')}), ${errors} replies refused, reached turn ${maxTurn}`);
  report('game: ended cleanly (concede -> gameOver)', how === 'gameOver', how + (over ? `, winner ${over.winner}, ${over.turns} turns` : ''));
}

try {
  const s = await waitReady();
  report('server answers and the cards are loaded', true, `version ${s.appVersion}, os ${s.os || '?'}`);
  report('server says os = mac', s.os === 'mac', String(s.os));
  const steps = process.env.SMOKE_LIGHT ? [bracketCheck] : [pageCheck, libraryCheck, bracketCheck, gameCheck];
  for (const step of steps) {
    try { await step(); } catch (e) { report(step.name, false, e.stack || String(e)); }
  }
} catch (e) {
  report('server start', false, String(e));
}
writeFileSync(join(OUT, 'smoke-results.json'), JSON.stringify(results, null, 2));
const failed = results.filter(r => !r.ok);
console.log(`\n${results.length - failed.length}/${results.length} passed`);
process.exit(failed.length ? 1 : 0);
