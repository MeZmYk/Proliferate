// "Repeat this combo?" (a player: the message about a combo was gone before I could read it, and I don't know how to start and stop it):
// a question with a repeat on offer is not answered by the 0.9 s timer for the only legal target, the offer says how to start
// and stop, and what a loop says stays long enough to read. The page's real decide.js with a stand-in for the browser
import fs from 'node:fs';
import path from 'node:path';
class Node_ {
  constructor() {
    Object.assign(this, { kids: [], dataset: {}, style: { setProperty() {}, removeProperty() {} }, cls: new Set(), text: '', isConnected: true, hidden: false, value: '' });
    const s = this.cls;
    this.classList = { add: (...c) => c.forEach(x => s.add(x)), remove: (...c) => c.forEach(x => s.delete(x)), contains: c => s.has(c), toggle: (c, on = !s.has(c)) => { if (on) s.add(c); else s.delete(c); return on; } };
  }
  get className() { return [...this.cls].join(' '); } set className(v) { this.cls.clear(); String(v).split(/\s+/).filter(Boolean).forEach(x => this.cls.add(x)); }
  get innerHTML() { return this.text; } set innerHTML(v) { this.kids = []; this.text = String(v); }
  get textContent() { return (this.text.replace(/<[^>]*>/g, '').replace(/&#39;/g, "'") + this.kids.map(k => ' ' + (k.textContent ?? k)).join('')).replace(/\s+/g, ' ').trim(); } set textContent(v) { this.innerHTML = v; }
  append(...k) { this.kids.push(...k); } prepend(...k) { this.kids.unshift(...k); } insertAdjacentHTML(_, h) { this.text += h; }
  remove() {} setAttribute() {} getAttribute() { return null; } removeAttribute() {} addEventListener() {} focus() {}
  querySelector(q) { return this.at ? this.at[q] ||= new Node_() : /<input/.test(this.text) ? new Node_() : this.kids.find(k => k.cls?.has(q.slice(1))) || null; } get childNodes() { return []; } querySelectorAll() { return []; } closest(q) { return q.includes('tw-card') && this.cls.has('tw-card') ? this : null; }
  getBoundingClientRect() { return { left: 0, top: 0, width: 10, height: 10, right: 10, bottom: 10 }; }
}
const store = { getItem: () => null, setItem() {}, removeItem() {} };
export default async ({ eq, page, root }) => {
  const timers = [];
  const stand = { document: { createElement: () => new Node_(), activeElement: null, querySelector: () => null, querySelectorAll: () => [], addEventListener() {}, body: new Node_(), documentElement: new Node_() },
    localStorage: store, sessionStorage: store, requestAnimationFrame: () => 0, cancelAnimationFrame() {}, matchMedia: () => ({ matches: false, addEventListener() {} }), addEventListener() {}, CSS: { escape: s => s },
    setTimeout: (fn, ms) => { timers.push(ms); return timers.length; }, clearTimeout() {} }, was = {};
  for (const k in stand) { was[k] = Object.getOwnPropertyDescriptor(globalThis, k); Object.defineProperty(globalThis, k, { value: stand[k], configurable: true, writable: true }); }
  try {
    const { createDecider } = await page('table/decide.js'), { DEFAULTS } = await page('table/util.js');
    const table = extra => {
      const el = new Node_(), at = {}, toasts = [], sent = [], bob = new Node_(), none = () => null; el.at = at;
      const players = ['You', 'Bob'].map(name => ({ name, life: 20, battlefield: [], hand: [] })), settings = structuredClone(DEFAULTS);
      settings.autoPickSingle = true;
      const ctx = { root: el, me: 'You', state: { turn: 3, phase: 'MAIN1', activePlayer: 'You', players, stack: [], combat: [] }, decision: null, settings, metrics: { autoAnswered: 0, actions: 0, clicks: 0 }, phone: null,
        saveSettings() {}, toast: (t, c, ms) => toasts.push([t, ms]), send: m => sent.push(m), player: n => players.find(p => p.name === n), findCard: none, controllerOf: () => 'You', visibleEl: none, stackEl: none,
        playerAnchor: n => n === 'Bob' ? bob : null, playerPanel: n => n === 'Bob' ? bob : null, pileMembers: () => [], splitPiles() {}, collapseAuto() {}, expandFor() {}, showCasting: none, hideCasting() {}, poisonMax: () => 10, anim: { shake() {}, speed: 1 }, isOut: () => false,
        arrows: { aiming: false, snap: null, startAim() {}, stopAim() {}, settle() {}, follow() {} }, dialogs: { current: null, open() {}, close() {} } };
      const decide = createDecider(ctx);
      timers.length = 0;
      ctx.decision = { type: 'decision', seq: 5, min: 1, max: 1, kind: 'target', prompt: 'Choose a target', options: [{ id: 0, label: 'Bob', player: 'Bob' }], ...extra };
      decide.render();
      return { decide, toasts, sent, timed: () => timers.includes(900), row: () => (at['.tw-optrow'] || new Node_()).textContent + ' ' + (at['.tw-dyn'] || new Node_()).textContent };
    };
    const cycleOffer = { source: 'Kiki-Jiki, Mirror Breaker', steps: 3, rounds: 3, cap: 200, answer: [0], summary: 'Activate' }, loopOffer = { source: 'Vito', kind: 'target', count: 4, cap: 500, answer: 0, players: ['Bob'] };
    eq('the only legal target is taken after 0.9 s', table({}).timed(), true);
    const c = table({ cycleOffer });
    eq('... not while a combo repeat is on offer', c.timed(), false);
    eq('... nor a loop repeat', table({ loopOffer }).timed(), false);
    eq('the offer says how to start and how to stop', /Type how many more times and press Repeat; Stop ends it early/.test(c.row()), true);
    c.decide.onLoop({ type: 'loop', running: false, source: 'Kiki-Jiki, Mirror Breaker', done: 7, reason: 'A new step began' });
    eq('why a repeat ended stays 10 s', c.toasts, [['Kiki-Jiki repeated 7×: A new step began', 10000]]);
    const src = fs.readFileSync(path.join(root, 'bridge/web/app/table/table.js'), 'utf8').replace(/\r\n/g, '\n'), from = src.indexOf('  function showNotice('), body = src.slice(from, src.indexOf('\n  }\n', from) + 4);
    const shown = text => { const out = []; new Function('sfx', 'toast', 'addLog', 'pushFeed', 'ctx', 'anim', `${body}; return showNotice;`)({ notice() {} }, (t, k, ms) => out.push(ms), () => {}, () => {}, { player: () => null, state: {}, playerPanel: () => null }, { shake() {} })({ text }); return out[0]; };
    eq('the loop notice stays 15 s, other notices 5', [shown('This looks like a loop: the same question has come 25 times this step.'), shown('Bob targets Grizzly Bears')], [15000, 5000]);
  } finally {
    for (const k in was) { if (was[k]) Object.defineProperty(globalThis, k, was[k]); else delete globalThis[k]; }
  }
};
