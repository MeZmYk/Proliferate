// The saved settings and their copy on the server (common/prefsync.js): what a stopped server, a minimised window and a second
// profile do to them, and 0.3.2 reading what this version wrote.  Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
import fs from 'node:fs'; import path from 'node:path'; import vm from 'node:vm';

const settle = async () => { for (let i = 0; i < 12; i++) await new Promise(r => setImmediate(r)); };
/** prefs.json as AppServer.Prefs keeps it. */
const makeServer = (prefs = null) => {
  let clock = prefs ? prefs.savedAt : 1000;
  const s = { up: true, prefs, posts: 0,
    get: () => ({ ok: true, exists: !!s.prefs, keys: s.prefs ? { ...s.prefs.keys } : {}, ...(s.prefs ? { savedAt: s.prefs.savedAt } : {}) }),
    post: text => {
      const b = JSON.parse(text), keys = { ...(s.prefs ? s.prefs.keys : {}) }; let changed = 0; s.posts++;
      for (const k in b.set || {}) if (keys[k] !== b.set[k]) { keys[k] = b.set[k]; changed++; }
      for (const k of b.remove || []) if (k in keys) { delete keys[k]; changed++; }
      if (changed || !s.prefs) s.prefs = { version: 1, savedAt: clock += 10, keys };
      return { ok: true, changed, savedAt: s.prefs.savedAt };
    } };
  return s;
};
/** A window of one browser profile (box = its localStorage, a Map). */
async function open(src, server, box) {
  let gone = false; const on = {}, ticks = [], hear = (t, f) => (on[t] = on[t] || []).push(f), fire = t => (on[t] || []).forEach(f => f());
  const doc = { visibilityState: 'visible', currentScript: { src: 'http://127.0.0.1:8120/app/common/prefsync.js' }, addEventListener: hear };
  const g = { URL, Promise, JSON, Number, String, Object, Blob: class { constructor(p) { this.text = p.join(''); this.size = Buffer.byteLength(this.text); } }, console, document: doc, addEventListener: hear,
    localStorage: { get length() { return box.size; }, key: i => [...box.keys()][i] ?? null, getItem: k => (box.has(k) ? box.get(k) : null), setItem: (k, v) => box.set(k, String(v)), removeItem: k => box.delete(k) },
    location: { href: 'http://127.0.0.1:8120/app/' }, setTimeout: () => 0, clearTimeout() {}, setInterval: f => ticks.push(f),
    navigator: { sendBeacon: (u, blob) => { if (blob.size > 65536) return false; if (server.up) server.post(blob.text); return true; } },   // true = queued: nobody hears whether it arrived
    fetch: async (u, o) => {   // as browsers do: over 64 KB no keepalive, and without it a request ends with its page
      if (o.keepalive && Buffer.byteLength(o.body) > 65536) throw new TypeError('Failed to fetch');
      if (!server.up || (gone && !o.keepalive)) throw new TypeError('Failed to fetch');
      const r = server.post(o.body); return { ok: true, json: async () => r }; },
    XMLHttpRequest: class { open() {} send() { setImmediate(() => { if (!server.up) return this.onerror(); this.status = 200; this.responseText = JSON.stringify(server.get()); this.onload(); }); } } };
  g.window = g;
  vm.runInNewContext(src, g); await settle();
  return { box, info: g.__prefsync, set: (k, v) => box.set(k, v), tick: async () => { ticks.forEach(f => f()); await settle(); },
    minimise: async () => { doc.visibilityState = 'hidden'; fire('visibilitychange'); await settle(); }, restore: async () => { doc.visibilityState = 'visible'; fire('visibilitychange'); await settle(); },
    close: async () => { gone = true; fire('pagehide'); doc.visibilityState = 'hidden'; fire('visibilitychange'); await settle(); } };
}
const MARK = 'stackwise.prefsync.at', own = box => Object.fromEntries([...box].filter(([k]) => k !== MARK).sort());

export default async ({ eq, root, here }) => {
  const now = fs.readFileSync(path.join(root, 'bridge/web/app/common/prefsync.js'), 'utf8'), old = fs.readFileSync(path.join(here, 'v0.3.2/prefsync.js'), 'utf8');
  const D = 'stackwise.labDraft', S = 'app.settings', T = 'play.settings';
  const start = () => ({ server: makeServer(), box: new Map([[D, 'list 1'], [S, 'size md'], [T, 'autoPay on'], ['stackwise.recent', 'recent 1']]) });

  { // the hunt's case, for every kind of setting
    const { server, box } = start(), w = await open(now, server, box);
    w.set(D, 'list 2'); w.set(S, 'size lg'); await w.minimise(); await w.restore();
    server.up = false;
    w.set(D, 'list 3'); w.set(S, 'size sm'); w.set('stackwise.recent', 'recent 2'); w.box.delete(T); w.set('app.new', 'x');
    await w.tick(); await w.close();
    server.up = true;
    const again = await open(now, server, box);
    eq('minimised, server stopped, typed on: the newer values stay', [box.get(D), box.get(S), box.get('stackwise.recent'), box.get('app.new')], ['list 3', 'size sm', 'recent 2', 'x']);
    await again.tick();
    eq('and the server gets them', [server.prefs.keys[D], server.prefs.keys[S]], ['list 3', 'size sm']);
  }
  { // the ordinary close saves by beacon too; the next start took the server's mark over only with its next own change
    const { server, box } = start(); let w = await open(now, server, box);
    w.set(D, 'list 2'); await w.close();
    w = await open(now, server, box);
    server.up = false; w.set(D, 'list 3'); await w.tick(); await w.close(); server.up = true;
    await open(now, server, box);
    eq('closed, started, server stopped, typed on', box.get(D), 'list 3');
  }
  for (const [name, big] of [['100 KB', 'x'.repeat(100000)], ['58,000 letters that are more than 64 KB', '\u00e9'.repeat(58000)]]) {
    const { server, box } = start(); let w = await open(now, server, box);
    w.set('stackwise.recent', big); w.set(D, 'list 2'); await w.minimise();
    eq(`${name} on minimising: it arrives, and the page knows`, [server.prefs.keys[D], server.prefs.keys['stackwise.recent'] === big, box.get(MARK)], ['list 2', true, String(server.prefs.savedAt)]);
    server.up = false; w.set(D, 'list 3'); await w.tick(); await w.close(); server.up = true;
    w = await open(now, server, box);
    eq(`${name}, then the server stopped, typed on`, [box.get(D), box.get('stackwise.recent') === big], ['list 3', true]);
    w.set('stackwise.recent', big + '1'); w.set(D, 'list 4'); await w.close();   // too big to be sent while closing: said nowhere, so the next start must get it right
    w = await open(now, server, box);
    eq(`${name} on closing: nothing older comes back, and the next start sends it`, [box.get(D), box.get('stackwise.recent') === big + '1', server.prefs.keys[D]], ['list 4', true, 'list 4']);
  }
  { // a save on minimising that never arrived is sent again
    const { server, box } = start(), w = await open(now, server, box);
    server.up = false; w.set(D, 'list 2'); await w.minimise(); server.up = true; await w.tick();
    eq('sent again when the server is back', server.prefs.keys[D], 'list 2');
    const n = server.posts; await w.tick(); await w.tick();
    eq('nothing new: nothing is sent', server.posts, n);
  }
  { // two profiles (the app window and an ordinary browser): the one saved last still wins, in both directions
    const { server, box } = start(), a = await open(now, server, box), other = new Map(), b = await open(now, server, other);
    eq('a new profile gets every setting', own(other), own(box));
    await a.close(); b.set(S, 'size lg'); b.set(D, 'list B'); await b.close();
    const a2 = await open(now, server, box);
    eq('the other profile was newer', [box.get(S), box.get(D)], ['size lg', 'list B']);
    a2.set(S, 'size sm'); await a2.close();
    await open(now, server, other);
    eq('and back again', other.get(S), 'size sm');
  }
  { // 0.3.2's own data, its settings of every kind, unchanged after the first start of this version; and back to 0.3.2
    const data = JSON.parse(fs.readFileSync(path.join(here, 'v0.3.2/data.json'), 'utf8')), before = data.prefs.keys;
    // the same browser profile (also with the mark a window leaves that saved while it closed), and an empty one
    const same = () => new Map(Object.entries(data.profile)), late = same(); late.set(MARK, String(data.prefs.savedAt - 1000));
    for (const [name, box] of [['same profile', same()], ['same profile, older mark', late], ['empty profile', new Map()]]) {
      const server = makeServer(JSON.parse(JSON.stringify(data.prefs)));
      let w = await open(now, server, box);
      const all = own(new Map(Object.entries({ ...before, ...(name === 'empty profile' ? {} : data.profile) })));   // (one setting of the profile had not reached the server yet)
      eq(`0.3.2 data, ${name}: nothing changed`, [own(box), own(new Map(Object.entries(server.prefs.keys)))], [all, all]);
      w.set(D, 'typed in 0.3.3'); await w.minimise(); await w.restore(); w.set(S, 'set in 0.3.3'); await w.close();
      const wrote = own(box);
      eq(`0.3.2 data, ${name}: the file has only the same fields`, [Object.keys(server.prefs).sort(), own(new Map(Object.entries(server.prefs.keys)))], [['keys', 'savedAt', 'version'], wrote]);
      for (const [n2, b2] of [['same profile', box], ['empty profile', new Map()]]) {
        const back = await open(old, server, b2);
        eq(`back to 0.3.2 (${name}, ${n2}): nothing missing`, own(b2), wrote);
        await back.close();
        await open(now, server, b2);
        eq(`and to this version again (${name}, ${n2})`, own(b2), wrote);
      }
    }
  }
};
