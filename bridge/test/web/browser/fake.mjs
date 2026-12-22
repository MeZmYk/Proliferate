// The real page files in Edge or Chrome with a made-up server: no Java, no network, nothing on disk.  Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
// Needs Playwright (PLAYWRIGHT = a package.json beside it; default: the site folder). Used by the *.browser.mjs checks here.
import fs from 'node:fs'; import net from 'node:net'; import path from 'node:path'; import { createRequire } from 'node:module'; import { fileURLToPath } from 'node:url';

export const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../../../..');
const from = process.env.PLAYWRIGHT || [path.join(root, 'site/package.json'), 'E:/Proliferate/site/package.json'].find(p => fs.existsSync(path.join(path.dirname(p), 'node_modules/playwright'))) || path.join(root, 'site/package.json');
if (+process.versions.node.split('.')[0] < 20) {   // Playwright asks for Node 20; what is used here works on 18 with these
  Object.defineProperty(process, 'version', { value: 'v20.11.0' }); Object.defineProperty(process, 'versions', { value: { ...process.versions, node: '20.11.0' } });
  URL.canParse ??= (u, b) => { try { new URL(u, b); return true; } catch { return false; } };
  Promise.withResolvers ??= () => { let resolve, reject; const promise = new Promise((a, c) => { resolve = a; reject = c; }); return { promise, resolve, reject }; };
  net.getDefaultAutoSelectFamilyAttemptTimeout ??= () => 250; net.setDefaultAutoSelectFamilyAttemptTimeout ??= () => {};
}
const { chromium } = createRequire(from)('playwright');
const MIME = { js: 'text/javascript', css: 'text/css', html: 'text/html', svg: 'image/svg+xml', json: 'application/json', png: 'image/png', webp: 'image/webp', mp3: 'audio/mpeg', ogg: 'audio/ogg', woff2: 'font/woff2' };
export const ORIGIN = 'http://127.0.0.1:58917';
export const sleep = ms => new Promise(r => setTimeout(r, ms));

/** A server that keeps decks and settings in memory the way AppServer does. */
export function fakeServer({ decks = {}, prefs = null, slow = {} } = {}) {
  const s = { up: true, decks: { ...decks }, prefs, slow, posts: 0 };
  // a list as /api/check reads it: "1 Name" lines; the card under "Commander", or marked *CMDR*, leads it
  const check = (text, picks) => {
    const lines = [], cmd = []; let sec = 'main';
    String(text).split(/\r?\n/).forEach((raw, i) => {
      const l = raw.trim();
      if (/^commander$/i.test(l)) { sec = 'commander'; return; }
      if (/^deck$/i.test(l)) { sec = 'main'; return; }
      const m = /^(\d+)\s+(.+?)(\s+\*CMDR\*)?$/.exec(l);
      if (!m) return;
      const lead = sec === 'commander' || !!m[3];
      if (lead) cmd.push(m[2]);
      lines.push({ line: i + 1, typed: l, ok: true, name: m[2], count: +m[1], section: lead ? 'commander' : 'main' });
    });
    const commanders = picks && picks.length ? picks : cmd, cards = lines.reduce((n, l) => n + l.count, 0);
    return { ok: commanders.length > 0, cards, mainCards: cards - commanders.length, commanders, commanderOptions: [...new Set(lines.map(l => l.name))].filter(n => /,/.test(n)), lines,
      problems: commanders.length ? [] : ['no commander'], issues: [], banned: [] };
  };
  const API = {
    '/api/status': () => ({ ready: true, status: 'idle', done: 0, total: 0, platform: 'desktop', os: 'windows', online: false, flavour: 'public' }),
    '/api/decks': () => ({ ready: true, mine: Object.keys(s.decks), precons: [{ name: 'Mutant Menace', colors: 'UBG' }, { name: 'Gold Rush', colors: 'WR' }], mtimes: {} }),
    '/api/deckfile': q => { const n = q.get('name'); return n in s.decks ? { name: n.replace(/\.txt$/, ''), text: s.decks[n] } : /^precon:/.test(n) ? { name: n.slice(7), text: 'Commander\n1 Precon, the Leader\nDeck\n99 Island' } : { error: 'no such deck' }; },
    '/api/deck/save': (q, b) => { const f = /\.txt$/i.test(b.name) ? b.name : b.name + '.txt'; if (f in s.decks && !b.overwrite) return { ok: false, exists: true, file: f, error: 'exists' }; s.decks[f] = b.text; return { ok: true, file: f }; },
    '/api/check': (q, b) => check(b.text, b.commanders),
    '/api/game/status': () => ({ ready: true, running: !!s.game, over: false, status: s.game ? 'running' : 'none' }),
    '/api/game/start': (q, b) => { s.started = b; return { ok: true, ws: 'ws://127.0.0.1:1/' }; },
    '/api/ai/styles': () => ({ ok: true, styles: [{ id: 'Default', name: 'Default', about: '' }] }),
    '/api/records': () => ({ ok: true, total: 0, records: [], summary: { wins: 0, losses: 0, draws: 0, games: 0 } }),
    '/api/records/summary': () => ({ ok: true, decks: {}, total: 0 }),
    '/api/tournament/status': () => ({ status: 'idle' }),
    '/api/update/status': () => ({ ok: true, version: '0.3.3', channel: 'stable', configured: true, app: { state: 'upToDate' }, cards: {} }),
    '/api/cards/status': () => ({ ok: true }), '/api/app/closed': () => ({}),
    '/api/prefs': (q, b) => {
      if (!b) return { ok: true, exists: !!s.prefs, keys: s.prefs ? { ...s.prefs.keys } : {}, ...(s.prefs ? { savedAt: s.prefs.savedAt } : {}) };
      s.posts++;
      const keys = { ...(s.prefs ? s.prefs.keys : {}) }; let changed = 0;
      for (const [k, v] of Object.entries(b.set || {})) if (keys[k] !== v) { keys[k] = v; changed++; }
      for (const k of b.remove || []) if (k in keys) { delete keys[k]; changed++; }
      if (changed || !s.prefs) s.prefs = { version: 1, savedAt: Math.max(Date.now(), s.prefs ? s.prefs.savedAt + 1 : 0), keys };
      return { ok: true, changed, savedAt: s.prefs.savedAt };
    },
  };
  s.answer = async r => {
    const u = new URL(r.request().url());
    if (!s.up) return r.abort('connectionrefused');
    const raw = r.request().postData(); let b = null;
    if (raw) try { b = JSON.parse(raw); } catch { b = null; }
    if (u.pathname === '/api/deck/save' && s.saveFails) return r.fulfill(s.saveFails);
    const f = API[u.pathname], wait = s.slow[u.pathname];
    const json = f ? f(u.searchParams, b) : { ok: false, error: 'not found' };
    if (wait) await sleep(typeof wait === 'function' ? wait(u.searchParams, b) : wait);
    return r.fulfill({ status: f ? 200 : 404, json }).catch(() => { /* the page is gone */ });
  };
  return s;
}

/** One browser. open(server, {web, phone, state}) = a fresh profile with a page (state = its saved settings, before the first start). */
export async function browser() {
  const b = await chromium.launch({ channel: process.env.CHANNEL || 'msedge', headless: true, args: ['--mute-audio'] });
  const errors = [];
  return { errors, close: () => b.close(), async open(server, { web = path.join(root, 'bridge/web'), phone = false, state = {}, hash = '#/home' } = {}) {
    const ctx = await b.newContext({ viewport: phone ? { width: 390, height: 800 } : { width: 1400, height: 900 }, hasTouch: phone, isMobile: phone, serviceWorkers: 'block' });
    ctx.web = web;
    await ctx.route('**/*', async r => {
      const u = new URL(r.request().url());
      if (/^(data|blob):/.test(u.protocol)) return r.continue();
      if (u.origin !== ORIGIN) return r.abort();
      if (u.pathname.startsWith('/api/')) return server.answer(r);
      if (!server.up) return r.abort('connectionrefused');
      const p = u.pathname.endsWith('/') ? u.pathname + 'index.html' : u.pathname;
      if (p === '/blank.html') return r.fulfill({ contentType: 'text/html', body: 'blank' });
      try { return await r.fulfill({ body: fs.readFileSync(ctx.web + p), contentType: MIME[p.split('.').pop()] || 'application/octet-stream' }); } catch { return r.fulfill({ status: 404, body: '' }).catch(() => {}); }
    });
    // asked once and seen: the tour, What's new, the walkthrough
    const seen = { 'stackwise.sessions': '5', 'app.tourSeen': '1', 'app.whatsNewSeen': '0.3.3', 'app.walkthrough': '{"off":true,"watched":true,"shown":9}' };
    const p0 = await ctx.newPage(); await p0.goto(ORIGIN + '/blank.html');
    await p0.evaluate(o => { for (const k in o) localStorage.setItem(k, o[k]); }, { ...seen, ...state });
    const add = async (h = hash) => {
      const p = await ctx.newPage();
      p.on('pageerror', e => errors.push(String(e.stack || e)));
      await p.goto(ORIGIN + '/app/' + h); await p.waitForSelector('#main .view', { timeout: 20000 }); await sleep(700);
      return p;
    };
    const page = await add(); await p0.close();
    return { ctx, page, add, close: () => ctx.close() };
  } };
}

export const read = (p, k) => p.evaluate(k => JSON.parse(localStorage.getItem(k) || 'null'), k);
export const go = async (p, h, ms = 700) => { await p.evaluate(h => { location.hash = h; }, h); await sleep(ms); };
/** The open dialogs' titles, the topmost last. */
export const dialogs = p => p.evaluate(() => [...document.querySelectorAll('dialog[open] h2')].map(x => x.textContent));
export const press = async (p, label) => { await p.locator('dialog[open]').last().getByRole('button', { name: label, exact: true }).click(); await sleep(400); };
export const toasts = p => p.evaluate(() => [...document.querySelectorAll('.toast span')].map(x => x.textContent));
/** Every place a list can be found again: the Lab, the Play box, Recent decks, the saved files. */
export const places = async (p, server) => ({ lab: ((await read(p, 'stackwise.labDraft')) || {}).text || '', play: ((await read(p, 'stackwise.lobby')) || {}).text || '',
  recent: ((await read(p, 'stackwise.recent')) || []).filter(d => d.text).map(d => d.text), files: Object.values(server.decks) });
