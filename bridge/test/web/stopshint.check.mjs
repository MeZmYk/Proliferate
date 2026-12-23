// 0.3.3: with Smart stops off, End turn, Resolve all, Hold and the ticked steps can't do what they promise: the table says so once
// a game (Hold, which isn't armed then: at every press) and keeps back the notice that would promise it. The page's real decide.js and the real toggleStop of table.js, with a
// stand-in for the browser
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
  const stand = { document: { createElement: () => new Node_(), activeElement: null, querySelector: () => null, querySelectorAll: () => [], addEventListener() {}, body: new Node_(), documentElement: new Node_() },
    localStorage: store, sessionStorage: store, requestAnimationFrame: () => 0, cancelAnimationFrame() {}, matchMedia: () => ({ matches: false, addEventListener() {} }), addEventListener() {}, CSS: { escape: s => s } }, was = {};
  for (const k in stand) { was[k] = Object.getOwnPropertyDescriptor(globalThis, k); Object.defineProperty(globalThis, k, { value: stand[k], configurable: true, writable: true }); }
  try {
    const { createDecider } = await page('table/decide.js'), { DEFAULTS, PHASES } = await page('table/util.js');
    const read = f => fs.readFileSync(path.join(root, 'bridge/web/app', f), 'utf8').replace(/\r\n/g, '\n');
    const table = (enabled, phone = false) => {
      const at = {}, el = new Node_(), sent = [], toasts = [], none = () => null; el.at = at;
      const players = ['You', 'Alice'].map(name => ({ name, life: 5, battlefield: [], hand: [] })), settings = structuredClone(DEFAULTS);
      settings.stops.enabled = enabled;
      const ctx = { root: el, me: 'You', state: { turn: 3, phase: 'MAIN1', activePlayer: 'You', players, stack: [], combat: [] }, decision: null, settings, metrics: { autoAnswered: 0, actions: 0, clicks: 0 }, phone: phone ? { active: true } : null,
        saveSettings() {}, toast: t => toasts.push(t), send: m => sent.push(m), player: n => players.find(p => p.name === n), findCard: none, controllerOf: () => 'You', visibleEl: none, stackEl: none,
        playerAnchor: none, playerPanel: none, pileMembers: () => [], splitPiles() {}, collapseAuto() {}, expandFor() {}, showCasting: none, hideCasting() {}, poisonMax: () => 10, anim: { shake() {}, speed: 1 }, isOut: () => false,
        arrows: { aiming: false, snap: null, startAim() {}, stopAim() {}, settle() {}, follow() {} }, dialogs: { current: null, open() {}, close() {} } };
      const decide = createDecider(ctx), src = read('table/table.js'), from = src.indexOf('  function toggleStop('), body = src.slice(from, src.indexOf('\n  }\n', from) + 4);
      const tick = new Function('ctx', 'decide', 'PHASES', 'toast', 'renderTop', 'renderSettings', '$', `${body}; return toggleStop;`)(ctx, decide, PHASES, ctx.toast, () => {}, () => {}, () => ({ hidden: true }));
      let seq = 10;
      const ask = () => { ctx.decision = { type: 'decision', seq: ++seq, min: 1, max: 1, kind: 'priority', prompt: 'You have priority', options: [{ id: 7, label: 'Pass', button: 'pass' }] }; decide.render(); ctx.decisionAt = 0; };
      const press = { 'End turn': () => { ask(); decide.endTurn(); }, 'Resolve all': () => { ctx.state.stack = [{ id: 1 }]; ask(); decide.resolveAll(); ctx.state.stack = []; }, Hold: () => { ask(); decide.toggleHold(); }, step: () => tick('theirStops', 'UPKEEP') };
      return { ctx, decide, tick, toasts, sent, press };
    };
    const say = what => `Smart stops are off, so ${what}. Turn on Smart stops in the app's Settings, under Stops.`;
    const words = { 'End turn': 'End turn passes only once', 'Resolve all': 'Resolve all resolves only the top item', Hold: 'Hold does nothing', step: 'the steps you tick do nothing' };
    for (const [what, text] of Object.entries(words)) {
      const t = table(false); t.press[what]();
      eq(`off, ${what}: said, and nothing else is promised`, t.toasts, [say(text)]);
      for (const k in words) if (k !== what) t.press[k]();
      eq(`off, after ${what}: not said again in this game, but Hold answers`, t.toasts, what === 'Hold' ? [say(text)] : [say(text), say(words.Hold)]);
      const on = table(true); on.press[what]();
      eq(`on, ${what}: nothing about it`, on.toasts.filter(x => /Smart stops/.test(x)), []);
    }
    const h2 = table(false); h2.press['End turn'](); h2.press.Hold(); h2.press.Hold(); h2.press['End turn']();
    eq('End turn, Hold twice, End turn: Hold says it at every press', h2.toasts, [say(words['End turn']), say(words.Hold), say(words.Hold)]);
    const again = table(false); again.press.Hold(); again.decide.reset(); again.toasts.length = 0; again.press.Hold();
    eq('a new game: said once more', again.toasts, [say(words.Hold)]);
    const p = table(false, true); p.decide.endTurn();
    eq('phone: the button by its name there', p.toasts, [say('Pass until my turn passes only once')]);
    const h = table(false, true); h.ctx.state.activePlayer = 'Alice'; h.decide.toggleHold();
    eq("phone, Hold in an opponent's turn", h.toasts, [say(words.Hold)]);
    eq('... and it is not armed: no banner promises a stop', [h.decide.holdOn, h.sent, (() => { const t = table(false); t.press.Hold(); return t.decide.holdOn; })(), (() => { const t = table(true); t.press.Hold(); return t.decide.holdOn; })()], [false, [], false, true]);
    const u = table(false); u.ctx.settings.stops.theirStops = ['UPKEEP']; u.press.step();
    eq('a step unticked: the usual words', u.toasts, ["No longer stopping at Upkeep on opponents' turns"]);
    eq('the pass itself still goes out', (() => { const t = table(false); t.press['End turn'](); return t.sent.at(-1)?.choose; })(), [7]);
    // fb-0173: Hold was grey while you cast (targets, payment); fb-0105, fb-0163: with automatic payment on, a land couldn't be tapped by hand while holding
    const k = table(true), hold = k.ctx.root.at['.tw-hold'];
    for (const kind of ['priority', 'target', 'choose', 'number', 'payMana']) {
      const d = { type: 'decision', seq: 90, min: 1, max: 1, kind, prompt: 'x', options: [{ id: 7, label: 'Pass', button: 'pass' }] };
      k.ctx.decision = d; try { k.decide.render(); } catch { /* the stand-in has no dialog to draw in: the button is set before that */ }
      eq(`Hold can be pressed at a ${kind} question`, hold.disabled, false);
    }
    k.ctx.decision = null; k.decide.render();
    eq('... not while nothing is asked', hold.disabled, true);
    const land = (o = {}) => { const t = table(true); t.ctx.settings.autoPay = o.auto ?? true;
      t.ctx.decision = { type: 'decision', seq: 91, min: 1, max: 1, kind: 'priority', prompt: 'x', held: o.held, options: [{ id: 7, label: 'Pass', button: 'pass' }, { id: 8, label: 'Tap for mana: Mountain', mana: true, card: { id: 5, name: 'Mountain' } }] };
      t.decide.render(); if (o.press) t.decide.toggleHold(); t.toasts.length = 0; t.decide.onCardClick(5, {}); return [t.sent.at(-1)?.choose?.[0] ?? null, t.toasts.some(x => /press Hold/.test(x))]; };
    eq('a land clicked, automatic payment on: says how', land(), [null, true]);
    eq('... with Hold on: tapped', land({ press: true }), [8, false]);
    eq("... at Hold's stop: tapped", land({ held: true }), [8, false]);
    eq('... automatic payment off: tapped, as before', land({ auto: false }), [8, false]);
    const s = read('views/settings.js');
    eq("the setting is called that, under Stops, and says what needs it", [/<h2 id="h-stops">Stops<\/h2>/.test(s), /'Smart stops', '[^']*Off: [^']*End turn, Resolve all, Hold, your ticked steps and Opponent pace do nothing/.test(s)], [true, true]);
  } finally {
    for (const k in was) { if (was[k]) Object.defineProperty(globalThis, k, was[k]); else delete globalThis[k]; }
  }
};
