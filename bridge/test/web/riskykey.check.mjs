// a risky Auto-pay ("could deal damage to you", "may pay life") needs a click: Space and Enter only say so, and pay or pass as
// ever on the next question. The page's real decide.js and the real pressPrimary of table.js, with a stand-in for the browser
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
    const { createDecider, clickOnlyPay } = await page('table/decide.js'), { DEFAULTS } = await page('table/util.js');
    const read = f => fs.readFileSync(path.join(root, 'bridge', f), 'utf8').replace(/\r\n/g, '\n');

    // the server's own words: a new wording in the Java code fails here
    const plans = read('src/mtgar/bridge/AutoPlans.java'), risks = plans.slice(plans.indexOf('private static void risks('));
    const body = risks.slice(0, risks.indexOf('\n    }\n')), could = [...body.matchAll(/" (could [^"]+)"/g)].map(m => m[1]);
    const unknown = /String say = life > 0 \? "pay " \+ life \+ " life" : "([^"]+)";/.exec(read('src/mtgar/bridge/PayHelp.java'))?.[1];
    eq('the server has three "could" risks and one for life it cannot count', [could, body.split('out.add(').length - 1, unknown], [['could take life from ', 'could deal damage to ', 'could give '], 2, 'may pay life']);
    const line = (autoPayText, more) => ({ kind: 'payMana', canPay: true, autoPaysLife: true, autoPayText, ...more });
    const risky = [...could.map(w => `Auto-pay will tap: Treasure. Mayhem Devil ${w}you when Treasure is sacrificed`), `Auto-pay will tap: Swamp, and ${unknown}`, `Auto-pay ${unknown}`];
    eq('each of them needs a click', risky.map(t => clickOnlyPay(line(t))), risky.map(() => true));
    eq('known life, "up to", poison counters, a Spirit Guide, a card called "Could", a payment Auto cannot make: the keys work', [
      line('Auto-pay will tap: Swamp, and pay 2 life', { autoLife: 2 }), line('Auto-pay will tap: City of Brass, and lose up to 1 life', { autoHurts: 1 }),
      line('Auto-pay will tap: Forest, and get 1 poison counter'), { kind: 'payMana', autoSacrifices: true, autoPayText: 'Auto-pay will tap: Forest, and sacrifice (or exile) Elvish Spirit Guide' },
      line('Auto-pay will tap: What Could Have Been, and pay 1 life'), line(risky[0], { canPay: false }), null].map(d => clickOnlyPay(d)), Array(7).fill(false));

    // the keys, question by question
    const table = () => {
      const at = {}, el = new Node_(), sent = [], toasts = [], none = () => null; el.at = at;
      const players = ['You', 'Alice'].map(name => ({ name, life: 5, battlefield: [], hand: [] }));
      players[0].battlefield = [{ id: 57, name: 'Treasure', types: ['Artifact'], keywords: [] }];
      const ctx = { root: el, me: 'You', state: { turn: 3, phase: 'MAIN1', players, stack: [], combat: [] }, decision: null, settings: { ...structuredClone(DEFAULTS) }, metrics: { autoAnswered: 0, actions: 0, clicks: 0 },
        saveSettings() {}, toast: t => toasts.push(t), send: m => sent.push(m), player: n => players.find(p => p.name === n), findCard: id => players[0].battlefield.find(c => c.id === id) || null, controllerOf: () => 'You', visibleEl: none, stackEl: none,
        playerAnchor: none, playerPanel: none, pileMembers: () => [], splitPiles() {}, collapseAuto() {}, expandFor() {}, showCasting: none, hideCasting() {}, poisonMax: () => 10, anim: { shake() {}, speed: 1 }, isOut: () => false,
        arrows: { aiming: false, snap: null, startAim() {}, stopAim() {}, settle() {}, follow() {} }, dialogs: { current: null, open() {}, close() {} } };
      const decide = createDecider(ctx), button = at['.tw-primary-btn'] ||= new Node_();
      button.click = () => { if (!button.disabled) button.onclick?.(); };
      const src = read('web/app/table/table.js'), from = src.indexOf('  function pressPrimary() {'), press = src.slice(from, src.indexOf('\n  }\n', from) + 4);
      const key = new Function('ctx', 'decide', '$', 'toast', 'windowOpen', 'dialogs', 'arrows', 'gameOver', 'ended', `${press}; return pressPrimary;`)(ctx, decide, q => at[q], ctx.toast, () => false, ctx.dialogs, ctx.arrows, false, false);
      let seq = 10;
      const ask = d => { ctx.decision = { type: 'decision', seq: ++seq, min: 1, max: 1, ...d }; decide.render(); ctx.decisionAt = 0; };
      const last = () => sent.length ? sent[sent.length - 1] : null;
      return { ctx, key, button, sent, toasts, last, ask, tip: () => (at['.tw-chips']?.kids || []).map(k => k.title || '').find(t => /taps exactly these/.test(t)) || '',
        pay: (autoPayText, more) => ask({ kind: 'payMana', source: { id: 9, name: 'Shock' }, prompt: 'Shock - Pay Mana Cost: {R}', canPay: true, plannedTaps: [{ id: 57, name: 'Treasure' }], autoPayText, options: [{ id: 0, label: 'Auto' }, { id: 1, label: 'Cancel', button: 'cancel' }], ...more }) };
    };
    const hint = 'Auto-pay is risky here: click it, or click your own mana sources';
    for (const text of [risky[1], risky[3]]) {
      const t = table(); t.pay(text, { autoPaysLife: true });
      const label = t.button.textContent, tip = t.tip(); t.key(); t.key();
      eq(`a key pays nothing and says why: ${text}`, [label, t.sent.length, t.toasts], ['Auto-pay (risky)', 0, [hint, hint]]);
      eq('... the tooltip promises no Space', [/Space/.test(tip), tip.startsWith('A click on Auto-pay taps exactly these.')], [false, true]);
      t.button.click();
      eq('... a click pays', [t.sent.length, t.last()?.choose], [1, [0]]);
    }
    const normal = 'Auto-pay will tap: Treasure';
    const a = table(); a.pay(risky[1], { autoPaysLife: true }); a.key(); a.pay(normal); const tip = a.tip(); a.key();
    eq('risky, then a normal Auto: the key pays', [a.toasts, a.sent.length, a.last()?.choose, tip.startsWith('Space (or Auto-pay) taps')], [[hint], 1, [0], true]);
    const b = table(); b.pay(risky[1], { autoPaysLife: true }); b.key();
    b.ask({ kind: 'priority', prompt: 'You have priority', options: [{ id: 7, label: 'Pass', button: 'pass' }] }); b.key();
    eq('risky, then Pass: the key passes', [b.toasts, b.sent.length, b.last()?.choose], [[hint], 1, [7]]);
    for (const [what, text, more] of [['up to 1 life', 'Auto-pay will tap: Treasure, and lose up to 1 life', { autoPaysLife: true, autoHurts: 1 }], ['1 poison counter', 'Auto-pay will tap: Treasure, and get 1 poison counter', { autoPaysLife: true }], ['a Spirit Guide', 'Auto-pay will tap: Treasure, and sacrifice (or exile) Elvish Spirit Guide', { autoSacrifices: true }]]) {
      const t = table(); t.pay(text, more); t.key();
      eq(`${what}: the key pays as before`, [t.toasts, t.last()?.choose], [[], [0]]);
    }
    // the key help and the setting say it
    const { TABLE_KEYS_HTML } = await page('common/howto.js'), says = /"could" or "may pay life" needs a click/;
    eq('the key help and the setting name the exception', [says.test(TABLE_KEYS_HTML), read('web/app/table/table.js').split('\n').filter(l => l.includes('Space accepts') && l.includes("chk('autoPayPreview'")).map(l => says.test(l))], [true, [true]]);
  } finally {
    for (const k in was) { if (was[k]) Object.defineProperty(globalThis, k, was[k]); else delete globalThis[k]; }
  }
};
