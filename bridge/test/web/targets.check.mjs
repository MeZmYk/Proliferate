// target questions, on the page's real decide.js with a stand-in for the browser: what is chosen after a reload ("targeted",
// K-3), answers the page gives by itself (K-5), what a trigger loop costs your library (J-21); and what a payment says about Auto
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
import fs from 'node:fs';
import path from 'node:path';
export default async ({ eq, page, root }) => {
  const stand = { document: { createElement: () => new Node_(), activeElement: null, querySelector: () => null, querySelectorAll: () => [], addEventListener() {}, body: new Node_(), documentElement: new Node_() },
    localStorage: store, sessionStorage: store, requestAnimationFrame: () => 0, cancelAnimationFrame() {}, matchMedia: () => ({ matches: false, addEventListener() {} }), addEventListener() {}, CSS: { escape: s => s } }, was = {};
  for (const k in stand) { was[k] = Object.getOwnPropertyDescriptor(globalThis, k); Object.defineProperty(globalThis, k, { value: stand[k], configurable: true, writable: true }); }
  try {
    const { createDecider, rememberKey } = await page('table/decide.js'), { createDialogs } = await page('table/dialogs.js'), { DEFAULTS, priceHtml, manaPips } = await page('table/util.js');
    /** A freshly loaded table with one spell being cast; feed(question) as table.js does it. */
    const table = rule => {
      const at = {}, root = new Node_(), modal = at['.tw-modal'] = new Node_(); root.at = at; modal.at = {};
      const src = { id: 50, name: 'Scheming Symmetry', types: ['Sorcery'], text: 'Choose two target players. Each of them searches their library for a card.' };
      const players = ['You', 'Alice', 'Bob'].map(name => ({ name, life: 40, battlefield: [], hand: [] }));
      players[0].battlefield = [[57, 'Sol Ring'], [58, 'Mox Opal']].map(([id, name]) => ({ id, name, types: ['Artifact'], keywords: [] }));
      const els = new Map(), sent = [], toasts = [], none = () => null, find = id => players[0].battlefield.find(c => c.id === id) || null;
      const node = (k, id) => { if (!els.has(k)) { const e = new Node_(); if (id != null) { e.className = 'tw-card'; e.dataset.cid = String(id); } els.set(k, e); } return els.get(k); };
      const ctx = { root, me: 'You', state: { turn: 3, phase: 'MAIN1', players, stack: [], combat: [] }, decision: null, settings: { ...structuredClone(DEFAULTS), rememberedTargets: rule ? { [src.name]: rule } : {} }, metrics: { autoAnswered: 0, actions: 0 },
        saveSettings() {}, toast: t => toasts.push(t), send: m => sent.push(m), player: n => players.find(p => p.name === n), findCard: find, controllerOf: id => find(id) ? 'You' : null, visibleEl: id => find(id) ? node('c' + id, id) : null, stackEl: none,
        playerAnchor: n => node('p' + n), playerPanel: none, pileMembers: () => [], splitPiles() {}, collapseAuto() {}, expandFor() {}, showCasting: none, hideCasting() {}, poisonMax: () => 10, anim: { shake() {}, speed: 1 },
        arrows: { aiming: false, snap: null, startAim() {}, stopAim() {}, settle() {}, follow() {} }, dialogs: { current: null, open() {}, close() {} } };
      const decide = createDecider(ctx);
      ctx.cards = { copy: () => new Node_() };
      let q = null;
      return { ctx, decide, sent, toasts, src, ask(d) { ctx.decision = d; createDialogs(ctx).open(d); return ['.tw-dlg-body', '.tw-dlg-left', '.tw-dlg-right'].map(x => modal.at[x].textContent); }, title: () => at['.tw-prompt'].textContent, lit: k => node(k).cls.has('tw-selected'), feed(d) { q = ctx.decision = d; if (!decide.autoAnswer(d)) decide.render(); }, player: n => decide.onPlayerClick(n), card: id => decide.onCardClick(id, {}),
        last: () => sent.length ? q.options.find(o => o.id === sent[sent.length - 1].choose[0]).player : null,
        chip: () => at['.tw-chips'].kids.filter(k => k.cls.has('tw-picked-chip')).map(k => k.textContent).join('|'), text: () => ['.tw-optrow', '.tw-dyn', '.tw-prompt'].map(x => at[x]?.textContent || '').join(' ') };
    };
    let seq = 10;
    /** The target question; chosen = names or card ids; old = a server without "targeted". Players stay options, chosen cards don't. */
    const ask = (t, chosen = [], { old, cards = [], ...more } = {}) => ({ type: 'decision', kind: 'target', seq: ++seq, min: 1, max: 1, source: t.src, chain: 7,
      prompt: `Scheming Symmetry - Select two target players${chosen.length ? `\nTargeted:\n${chosen.join('\n')}\n(1 more can be targeted)` : ''}`,
      ...(old ? {} : { targeted: chosen.map(c => typeof c === 'number' ? { card: c, label: `${t.ctx.findCard(c).name} (You, #${c})` } : { player: c, label: c }) }),
      options: [{ id: 0, label: 'Cancel', button: 'cancel' }, ...['You', 'Alice', 'Bob'].map((p, i) => ({ id: i + 1, label: p, player: p, ...(!old && chosen.includes(p) ? { selected: true } : {}) })),
        ...cards.filter(c => !chosen.includes(c)).map(c => ({ id: c, label: `${t.ctx.findCard(c).name} (You, #${c})`, card: t.ctx.findCard(c) }))], ...more });
    const alice = { player: 'Alice' };
    // K-5: a server that takes a target back when it is chosen again: how many times does the page answer by itself?
    const loop = opts => {
      const t = table(alice); let has = [];
      for (let i = 0; i < 20; i++) { const n = t.sent.length; t.feed(ask(t, has, opts)); if (t.sent.length === n) break; const p = t.last(); has = has.includes(p) ? has.filter(x => x !== p) : [...has, p]; }
      return [t.sent.length, has.join()];
    };
    eq('always target: once, the second target is yours', loop(), [1, 'Alice']);
    eq('always target: the same with an older server', loop({ old: true }), [1, 'Alice']);
    const blind = table(alice); for (let i = 0; i < 20; i++) blind.feed(ask(blind, [], { old: true }));
    eq('always target: the same question at most twice by itself', blind.sent.length, 2);
    const drain = table(alice); for (let i = 0; i < 5; i++) { drain.ctx.state.players[1].life--; drain.feed(ask(drain)); }
    eq('always target: a trigger that comes again is still answered', drain.sent.length, 5);
    // the next draws could lose the game: a kept Yes and "Always target" are asked again when the question is about drawing
    const few = "Drawing could run you out of cards, so you're asked again.", weak = "Your life is low, so you're asked again.";
    const niv = { id: 60, name: 'Niv-Mizzet, Parun', text: 'Whenever you draw a card, Niv-Mizzet, Parun deals 1 damage to any target.' }, curio = { id: 61, name: 'Curiosity', text: 'Whenever enchanted creature deals damage to an opponent, you may draw a card.' };
    const pinger = { id: 62, name: 'Pinger', text: 'Pinger deals 1 damage to any target.' }, soul = { id: 63, name: 'Soul Warden', text: 'Whenever another creature enters, you may gain 1 life.' };
    const low = (left, life = 40, stack = 0, text = niv.text) => { const t = table(), [me, alice] = t.ctx.state.players; Object.assign(me, { librarySize: left, life }); Object.assign(alice, { librarySize: 3, life: 2 }); t.ctx.state.stack = Array.from({ length: stack }, (_, i) => ({ id: 900 + i, controller: 'You', ...(text ? { text } : {}) })); return t; };
    const always = (left, life, stack, source = niv) => { const t = low(left, life, stack); t.ctx.settings.rememberedTargets = { [source.name]: { player: 'Bob' } }; t.feed({ ...ask(t), source, prompt: `${source.name} - Select any target` }); return [t.last(), ...t.toasts.filter(x => x === few || x === weak)]; };
    eq('always target, 30 cards and 40 life: answered', always(30), ['Bob']);
    eq('always target, 3 cards: asked, and why', always(3), [null, few]);
    eq('always target, 5 cards, 6, and 6 with one more draw waiting', [always(5)[0], always(6)[0], always(6, 40, 1)[0]], [null, 'Bob', null]);
    eq('always target, 5 life: asked, and why; 6 life: answered', [always(30, 5), always(30, 6)], [[null, weak], ['Bob']]);
    eq('always target, nothing about drawing: answered', [always(3, 40, 0, pinger), always(30, 2, 0, pinger)], [['Bob'], ['Bob']]);
    const yes = (source, more) => ({ type: 'decision', kind: 'confirm', seq: ++seq, min: 1, max: 1, source, prompt: 'Use triggered ability?', abilityText: source.text, options: [{ id: 0, label: 'Yes' }, { id: 1, label: 'No' }], ...more });
    const kept = (left, life, label = 'Yes', source = curio, me = 'You', ...stack) => { const t = low(left, life, ...stack), d = yes(source); t.ctx.me = me; t.ctx.settings.remembered[rememberKey(d)] = label; t.feed(d); return [t.sent.length ? d.options.find(o => o.id === t.sent[0].choose[0]).label : null, ...t.toasts.filter(x => x === few || x === weak)]; };
    eq('a kept Yes, 30 cards and 40 life: answered', kept(30, 40), ['Yes']);
    eq('a kept Yes, 3 cards: asked, and why', kept(3, 40), [null, few]);
    eq('a kept Yes, 5 life: asked, and why', kept(30, 5), [null, weak]);
    eq('a kept No is still answered', [kept(3, 40, 'No'), kept(30, 5, 'No')], [['No'], ['No']]);
    eq('a kept Yes that draws nothing is still answered', [kept(3, 40, 'Yes', soul), kept(30, 5, 'Yes', soul)], [['Yes'], ['Yes']]);
    eq('your own cards and life count, not a rival\'s', [kept(30, 40), kept(30, 40, 'Yes', curio, 'Alice')[0]], [['Yes'], null]);
    // only what draws counts on the stack
    const with20 = (left, text) => kept(left, 40, 'Yes', curio, 'You', 20, text);
    eq('45 cards, 20 triggers waiting that draw nothing: answered', with20(45, soul.text), ['Yes']);
    eq('45 cards, 20 waiting that draw: asked; 46 cards: answered', [with20(45, curio.text), with20(46, curio.text)], [[null, few], ['Yes']]);
    eq('45 cards, 20 waiting without a text: asked', with20(45, ''), [null, few]);
    eq('5 cards, 20 triggers waiting that draw nothing: still asked', with20(5, soul.text), [null, few]);
    // said once a game, asked every time
    const again = low(3), key = yes(curio); again.ctx.settings.remembered[rememberKey(key)] = 'Yes'; again.ctx.settings.rememberedTargets = { [niv.name]: { player: 'Bob' } };
    const said = () => again.toasts.filter(x => x === few).length; again.feed(key); again.ctx.state.turn = 9; again.feed(yes(curio)); again.feed({ ...ask(again), source: niv });
    eq('asked every time, said once a game', [again.sent.length, said()], [0, 1]);
    again.decide.reset(); again.feed(yes(curio)); eq('and once more in the next game', [again.sent.length, said()], [0, 2]);
    // K-3: after a reload
    const one = table(); one.feed(ask(one, ['Alice']));
    eq('reload, one of two chosen: the chip and the mark', [one.chip(), one.lit('pAlice'), one.lit('pBob')], ['Chosen: Alice', true, false]);
    one.player('Alice'); eq('a click on her sends her', one.last(), 'Alice');
    one.feed(ask(one)); eq('and she is taken back', one.chip(), '');
    one.player('Bob'); one.feed(ask(one, ['Bob'])); eq('another one is chosen', one.chip(), 'Chosen: Bob');
    const zero = table(); zero.feed(ask(zero)); eq('reload, nothing chosen', zero.chip(), '');
    const you = table(); you.feed(ask(you, ['You'])); eq('reload, you are chosen', you.chip(), 'Chosen: you');
    const ring = table(); ring.feed(ask(ring, [57], { cards: [57, 58] }));
    eq('reload, a card that is no option any more', [ring.chip(), ring.lit('c57')], ['Chosen: Sol Ring', true]);
    ring.card(57); eq('a click on it says so and sends nothing', [ring.sent.length, ring.toasts.pop()], [0, 'Sol Ring is already chosen']);
    const steps = table(); steps.feed(ask(steps)); steps.player('Alice'); steps.feed(ask(steps)); eq('the next step keeps the first one', steps.chip(), 'Chosen: Alice');
    steps.player('Bob'); steps.feed(ask(steps, [], { lastError: 'Cannot target this player' })); eq('a refused click adds nothing', steps.chip(), 'Chosen: Alice');
    const lost = table(), q = ask(lost); lost.feed(q); lost.player('Alice'); lost.feed({ ...ask(lost), seq: q.seq }); eq('the same question again: that click got lost', lost.chip(), '');
    const old = table(); old.feed(ask(old, ['Alice'], { old: true })); eq('an older server: as before, nothing known after a reload', old.chip(), '');
    const own = table(); own.feed(ask(own, [], { old: true })); own.player('Alice'); own.feed(ask(own, ['Alice'], { old: true })); eq('an older server: the page remembers its own clicks', own.chip(), 'Chosen: Alice');
    // a phone picks a lone card in the window by itself, but not one you already chose: Done would take it back
    const lone = selected => { const t = table(); t.ctx.phone = { active: true }; return t.ask({ type: 'decision', kind: 'target', seq: ++seq, min: 0, max: 2, prompt: 'Select target card', source: t.src,
      options: [{ id: 0, label: 'OK', button: 'ok' }, { id: 90, label: 'Shock', card: { id: 90, name: 'Shock' }, ...(selected ? { selected } : {}) }] }).join(' '); };
    eq('phone, a lone card', [lone(false).includes('Choose: Shock'), lone(true).includes('Take back: Shock')], [true, false]);
    // J-21: "Repeat: Alice until out" says why it may stop, and what each time takes from your library
    const says = more => { const t = table(); t.feed(ask(t, [], { loopOffer: { source: 'Niv-Mizzet, Parun', kind: 'target', count: 4, answer: 2, players: ['Alice', 'Bob'], cap: 500, ...more } })); return t.text(); };
    eq('until out: the library', [says({ note: 'stops before your library runs out', libraryCost: 2 }).includes('It stops before your library runs out (it takes up to 2 cards each time).'), /library runs/.test(says())], [true, false]);
    // "Pay {1} for Rhystic Study?": what Auto costs beside mana is said before you press Pay, and why it can't be paid in full
    const study = { id: 70, name: 'Rhystic Study', types: ['Enchantment'], text: 'Whenever an opponent casts a spell, you may draw a card unless that player pays {1}.' };
    const pay = more => ({ type: 'decision', kind: 'payMana', seq: ++seq, min: 1, max: 1, unless: true, unlessCard: 'Rhystic Study', source: study, prompt: 'Pay {1}?', canPay: true, plannedTaps: [{ id: 57, name: 'City of Brass' }],
      options: [{ id: 0, label: 'Auto', button: 'ok' }, { id: 1, label: "Don't pay", button: 'cancel' }, { id: 57, label: 'Sol Ring', card: { id: 57, name: 'Sol Ring' } }], ...more }), body = more => table().ask(pay(more))[0], has = (s, ...w) => w.map(x => s.includes(x));
    eq('pay or else: life', has(body({ autoPaysLife: true, autoPayText: 'Auto-pay will tap: City of Brass, and pay 1 life' }), 'Auto-pay will tap: City of Brass, and pay 1 life.', '(auto-pay taps'), [true, false]);
    eq('pay or else: the server says what goes', ['Auto-pay will tap: Skirge Familiar and discard a card', 'Auto-pay will return another permanent to your hand', 'Auto-pay will remove counters from Pentad Prism'].map(autoPayText => has(body({ autoSacrifices: true, autoPayText }), 'It sacrifices or exiles')).flat(), [false, false, false]);
    const DEVIL = 'Auto-pay will tap: Treasure. Mayhem Devil could deal damage to you when Treasure is sacrificed';
    eq('pay or else: damage is said once', has(body({ autoPaysLife: true, autoPayText: DEVIL }), DEVIL, 'It costs you life'), [true, false]);
    { const t = table(); t.feed(pay({ unless: false, prompt: 'Pay {1} for Shock', autoPaysLife: true, autoPayText: DEVIL })); eq('the damage Auto may do: orange, never cut, said on the button', [t.ctx.root.at['.tw-chips'].kids.filter(k => k.cls.has('tw-unclamp') && k.cls.has('tw-chip-warn') && !k.cls.has('tw-chip-ok')).map(k => k.textContent.trim()), t.ctx.root.at['.tw-primary-btn'].textContent], [[DEVIL], 'Auto-pay (risky)']);
      const g = table(); g.feed(pay({ unless: false, prompt: 'Pay {1} for Shock', autoPayText: 'Auto-pay will tap: Forest', options: [{ id: 0, label: 'Auto', button: 'ok' }, { id: 1, label: 'Cancel', button: 'cancel' }], holdWarning: 'x' })); eq('a payment that costs nothing else stays green', [g.ctx.root.at['.tw-chips'].kids.filter(k => k.cls.has('tw-willtap-chip')).map(k => k.cls.has('tw-chip-ok') && !k.cls.has('tw-chip-warn')), g.ctx.root.at['.tw-primary-btn'].textContent], [[true], 'Auto-pay']); }
    eq('pay or else: a sacrifice', has(body({ autoSacrifices: true, autoPayText: 'Auto-pay will tap: Phyrexian Altar' }), 'Auto-pay will tap: Phyrexian Altar. It sacrifices or exiles something of yours.'), [true]);
    eq('pay or else: only mana', has(body({ autoPayText: 'Auto-pay will tap: City of Brass' }), 'Auto-pay will', '(auto-pay taps City of Brass)'), [false, true]);
    const TARGET = { canPay: false, reason: "This can only be paid by using up the spell's own target, so Auto doesn't. Pay by hand if you want that, or Cancel." }, NONE = { canPay: false, reason: 'Not enough mana: Forge finds no way to pay this with your untapped mana. Cancel takes it back.' };
    eq('pay or else: the whole reason, and you may tap yourself', [has(body(TARGET), TARGET.reason.replace(', or Cancel', ''), 'Cancel'), table().ask(pay(TARGET))[1]], [[true, false], 'Choose lands myself']);
    eq('pay or else: not enough mana', [has(body(NONE), "Not enough mana: you can't pay this with your untapped mana.", 'Cancel takes'), table().ask(pay(NONE))[1]], [[true, false], '']);
    eq('pay or else: poison', has(body({ autoPaysLife: true, autoPayText: 'Auto-pay will tap: Sol Ring, and get 1 poison counter' }), 'Auto-pay will tap: Sol Ring, and get 1 poison counter.', 'costs you life'), [true, false]);
    // life can't pay the rest: by hand only when a source can be untapped
    const rest = how => ({ canPay: false, reason: `The mana you tapped paid symbols that life could pay, and life can't pay the rest. ${how}, choose "Pay 2 life" first, then tap for what is left.` }), UNTAP = rest('Untap those sources'), STUCK = rest('Cancel');
    eq('pay or else: untap first', [has(body(UNTAP), 'Untap those sources, choose'), table().ask(pay(UNTAP))[1]], [[true], 'Choose lands myself']);
    eq('pay or else: nothing to untap', [has(body(STUCK), "life can't pay the rest.", 'Cancel', 'Not enough mana'), table().ask(pay(STUCK))[1]], [[true, false, false], '']);
    // after "Choose lands myself" the panel still offers Auto: it says the same
    const dock = more => { const t = table(), d = pay(more); t.feed(d); t.decide.payManually(); return t.title() + ' | ' + t.ctx.root.at['.tw-chips'].kids.filter(k => k.cls.has('tw-unclamp')).map(k => k.textContent).join(); };
    eq('lands myself: only mana', has(dock({ autoPayText: 'Auto-pay will tap: Forest' }), 'pay your own way.', 'Auto-pay will'), [true, false]);
    eq('lands myself: no Cancel where the button says "Don\'t pay"', has(dock(TARGET), 'Pay by hand if you want that', 'Cancel'), [true, false]);
    { const said = 'Auto-pay will tap: Forest, City of Brass, and lose 1 life', [line, chips] = dock({ autoPaysLife: true, autoHurts: 1, autoPayText: said }).split(' | '), other = dock({ autoPayText: 'Auto-pay will tap: Forest' });
      eq('lands myself: what Auto costs is a chip, not the end of the line', [has(line, 'lose 1 life', 'Click your lands'), chips.trim(), other.split(' | ')[1].trim()], [[false, true], said + '.', '']); }
    { const btn = o => { const t = table(); t.feed(pay({ unless: false, prompt: 'Pay {1} for Shock', autoPaysLife: true, ...o })); return t.ctx.root.at['.tw-primary-btn'].textContent; }, A = 'Auto-pay will tap: Forest';
      eq('what the Auto button says it costs', [
        btn({ autoHurts: 3, autoPayText: `${A} ×3, and lose 3 life` }), btn({ autoHurts: 1, autoPayText: 'Auto-pay will tap: City of Brass, and lose 1 life' }), btn({ autoLife: 2, autoPayText: `${A}, and pay 2 life` }),
        btn({ autoLife: 2, autoHurts: 1, autoPayText: `${A}, City of Brass, and pay 2 life, and lose 1 life` }), btn({ autoLife: 2, autoPayText: `${A}, Treasure, and pay 2 life. Mayhem Devil could deal damage to you when Treasure is sacrificed` }),
        btn({ autoPayText: `${A}, and get 1 poison counter` }), btn({ autoHurts: 3, autoPayText: `${A} ×3, and lose up to 3 life` }), btn({ autoPayText: `${A}, and may pay life` }), btn({ autoPaysLife: false, autoPayText: A })],
      ['Auto-pay (3 life)', 'Auto-pay (1 life)', 'Auto-pay (2 life)', 'Auto-pay (3 life)', 'Auto-pay (risky)', 'Auto-pay (risky)', 'Auto-pay (risky)', 'Auto-pay (risky)', 'Auto-pay']); }
    eq('lands myself: why is a chip, not the end of the line', has(dock(TARGET).split(' | ')[0], 'Pay by hand if you want that'), [false]);
    const HAND = ['Pay the cost', 'no key', true], NO = ["Can't pay this", 'Cancel (Esc)', false], CAST = [{ id: 0, label: 'Auto', button: 'ok' }, { id: 1, label: 'Cancel', button: 'cancel' }, { id: 57, label: 'Sol Ring', card: { id: 57, name: 'Sol Ring' } }];
    const head = more => { const t = table(), d = pay({ unless: false, prompt: 'Pay {4} for Shock', ...more }); t.feed(d); const b = t.ctx.root.at['.tw-primary-btn']; return [["Can't pay this", 'Pay the cost'].filter(x => t.title().includes(x)).join(), b.onclick && !b.disabled ? b.textContent : 'no key', t.ctx.root.at['.tw-dyn'].kids.some(k => /^(Cancel|Don't pay) Esc/.test(k.textContent))]; };
    eq('the payment line: who can\'t pay', [TARGET, UNTAP, { canPay: false, reason: 'Auto finds no way to pay this. Tap your sources by hand if you see one.' }, STUCK, NONE, { canPay: false }, { autoPaysLife: true }].map(x => head({ options: CAST, ...x })), [HAND, HAND, HAND, NO, NO, NO, ['Pay the cost', 'Auto-pay', false]]);
    // you conceded while somebody else is deciding: you are still in until the game says it has read it (table.js's own lines)
    {
      const src = fs.readFileSync(path.join(root, 'bridge/web/app/table/table.js'), 'utf8').replace(/\r/g, ''), cut = (a, b) => { const i = src.indexOf(a); return i < 0 ? '' : src.slice(i, src.indexOf(b, i)); };
      const t = table(), me = t.ctx.state.players[0]; t.ctx.outText = () => 'You were eliminated (conceded, turn 3).';
      const el = () => new Node_(), w = new Function('ctx', 'decide', 'root', 'el', 'setInterval', 'clearInterval', `let gameOver = false, ended = false, isRemote = false, waitTimer = 0, conceded = false;
        ${cut('  function showWaiting(m) {', '\n  const againBtn')}
        ${cut('  ctx.outWaits =', '\n  ctx.gameKey') || cut('  ctx.isOut =', '\n  ctx.gameKey')}
        return { showWaiting, set(v, over = false) { conceded = v; gameOver = over; decide.render(); } };`)(t.ctx, t.decide, { querySelector: () => null, appendChild() {} }, el, () => 0, () => {});
      const said = () => ["You conceded", "You're out as soon as the game gets to it.", 'You are out', 'you are watching'].map(x => t.title().includes(x) ? 1 : 0).join('');
      const steps = []; w.showWaiting({ name: 'Hana', kind: 'payMana' }); w.set('sent'); steps.push(said());
      w.showWaiting({ name: null }); steps.push(said());
      w.showWaiting({ name: 'Hana', kind: 'priority' }); steps.push(said());
      w.set(true); steps.push(said());                       // the server said "concede": read
      w.set('sent', true); steps.push(said());                // the game is over
      w.set('sent'); me.eliminated = true; t.decide.render(); steps.push(said());
      eq('conceded while a friend decides: out when the game says so', steps, ['1100', '1100', '1100', '0011', '0011', '0011']);
    }
    // a card of yours that is gone and lies face down somewhere now has the same number: it isn't named, unless it was face down before
    {
      const src = fs.readFileSync(path.join(root, 'bridge/web/app/table/table.js'), 'utf8').replace(/\r/g, ''), cut = (a, b) => { const i = src.indexOf(a); return src.slice(i, src.indexOf(b, i)); };
      const U = await page('table/util.js'), { capFirst } = await page('table/decide.js'), feed = [], box = { hidden: true, dataset: {}, querySelector: () => ({}) };
      const say = (c, now, between) => {
        const bear = { id: 7, name: 'Grizzly Bears', ...c }, zone = { battlefield: [], graveyard: [], exile: [], hand: [], command: [] };
        const before = { players: [{ name: 'You', life: 40, ...zone, battlefield: [bear] }, { name: 'Hana', life: 40, ...zone }] }, after = structuredClone(before);
        after.turn = 5; after.activePlayer = 'Hana'; after.players[0].battlefield = []; const [who, z, x] = now; if (z) after.players[who][z] = [{ id: 7, ...x }];
        const ctx = { me: 'You', state: before, prevState: before, player: n => ctx.state.players.find(p => p.name === n) }; feed.length = 0; box.innerHTML = '';
        new Function('ctx', 'after', 'pushFeed', 'box', 'sameCard', 'nameOrBack', 'capFirst', 'esc', 'seenHidden', 'veil', 'between', `let feedN = 0, endTurnRun = {}, lifeTurn = 0; const veiled = new Set(), feed = [], hits = [], diedIds = new Map(between ? [[7, {}]] : []), addLog = () => {}, toast = () => {}, icon = () => '', setTimeout = () => 0, clearTimeout = () => {}, sfx = {}, root = { classList: { contains: () => false } }, $ = () => box, lifeMap = s => Object.fromEntries(s.players.map(p => [p.name, p.life]));
          const me = ctx.player(ctx.me); let awayBase = { at: Date.now(), fromN: 0, life: lifeMap(ctx.state), turn: 4, ${cut('bf: (me?.battlefield', ', hand:')} };
          ${cut('  const phasedOut =', '\n')}
          ${cut('  function trackLosses() {', '\n  function feedEvent')}
          ${cut('  const listNames =', '\n  function awayReport')}
          ${cut('  function awayReport() {', '\n  }\n')} }
          ctx.state = after; if (between) veil?.(veiled, between); trackLosses(); try { awayReport(); } catch (e) { if (!box.innerHTML) throw e; }`)(ctx, after, t => feed.push(t), box, U.sameCard, U.nameOrBack, capFirst, U.esc, U.seenHidden, U.veil, between);
        return [feed[0], (/<li[^>]*>(.*?)<\/li>/.exec(box.innerHTML) || [])[1]];
      };
      const back = { name: '(hidden)', faceDown: true }, blank = { name: '', faceDown: true }, left = ['Grizzly Bears left the battlefield', 'Gone: Grizzly Bears'];
      eq('gone, then manifested by an opponent: not named as hers', [back, blank].map(x => say({}, [1, 'battlefield', x])), [left, left]);
      eq('stolen face up: who has it', say({}, [1, 'battlefield', { name: 'Grizzly Bears' }]), ['Grizzly Bears is now controlled by Hana', 'Now controlled by an opponent: Grizzly Bears (Hana)']);
      eq('your face-down creature stolen', say({ faceDown: true }, [1, 'battlefield', blank]), ['Grizzly Bears is now controlled by Hana', 'Now controlled by an opponent: Grizzly Bears (Hana)']);
      eq('... one you could not look at', say(back, [1, 'battlefield', blank]), ['A face-down card is now controlled by Hana', 'Now controlled by an opponent: a face-down card (Hana)']);
      const mid = x => ({ players: [{ name: 'You' }, { name: 'Hana', battlefield: [{ id: 7, ...x }] }] });
      eq('manifested, then turned face up', say({}, [1, 'battlefield', { name: 'Grizzly Bears' }], mid(blank)), left);
      eq('manifested, then died', say({}, [0, 'graveyard', { name: 'Grizzly Bears' }], mid(back)), left);
      eq('your face-down creature stolen, then turned face up', say({ faceDown: true }, [1, 'battlefield', { name: 'Grizzly Bears' }], mid(blank)), ['Grizzly Bears is now controlled by Hana', 'Now controlled by an opponent: Grizzly Bears (Hana)']);
      // the set: filled from every board, emptied with a new snapshot and a new game
      eq('hidden numbers are kept from every board', [src.includes('ctx.me = s.you || ctx.me; veil(veiled, s);'), src.split('veiled.clear();').length - 1], [true, 2]);
      eq('a death is forgotten with the snapshot; turned face down on your side counts', [src.includes('veiled.clear(); diedIds.clear();'), src.includes('if (b) b.faceDown = true;')], [true, true]);
      eq('exiled face down', say({}, [0, 'exile', back]), left);
      eq('exiled face down, and you may look', say({}, [0, 'exile', { name: 'Grizzly Bears', faceDown: true }]), ['Grizzly Bears was exiled', 'Exiled: Grizzly Bears']);
      eq('manifested, then phased out', say({}, [1, 'phasedOut', back]), left);
    }
    {
      const by = more => { const t = table(), d = pay({ unless: false, prompt: 'Pay {4} for Shock', canPay: false, options: CAST.slice(1), ...more }); t.feed(d); return { title: t.title(), chips: t.ctx.root.at['.tw-chips'].kids.filter(k => k.cls.has('tw-chip-warn') && k.cls.has('tw-unclamp')).map(k => k.textContent).join('|'), main: t.ctx.root.at['.tw-primary-btn'].textContent, hint: t.decide.payHint?.(d) }; };
      const DEAD = 'Auto would tap Ancient Tomb: 2 damage at 2 life is lethal. Tap your sources by hand', OWN = 'Only Treasure could pay this, and Deadly Dispute needs it for its own cost, so Auto leaves it alone.';
      const x = by({ reason: DEAD }); eq('by hand: the warning is a chip', [x.chips.trim(), x.title.includes('lethal'), x.hint], [DEAD + '.', false, 'Click what pays for it · Esc cancels']);
      const y = by({ reason: DEAD, options: CAST.slice(2) }); eq('by hand without Cancel: no dead Cancel', [y.main, y.hint], ['Click what pays for it', 'Click what pays for it']);
      const LIFE = `Auto would tap Ancient Tomb: 2 damage at your 2 life is lethal, and life can't pay the rest. Untap those sources, choose "Pay 2 life" first, then tap for what is left.`, NOPE = "Auto would tap Ancient Tomb: 2 damage at your 2 life is lethal, and life can't pay the rest. Cancel, choose another spell.";
      eq('what to do instead is never at the end of the prompt', [LIFE, NOPE].map(reason => { const v = by({ reason }); return [v.chips.trim().replace(/&quot;/g, '"') === reason, v.title.includes('life'), v.title.includes("Can't")]; }), [[true, false, false], [true, false, true]]);
      const OR = 'Auto would tap Ancient Tomb: 2 damage at 2 life is lethal. Pay your own way, or Cancel.';
      eq('"or Cancel" only with a Cancel', [by({ reason: OR }).chips.trim(), by({ reason: OR, options: CAST.slice(2) }).chips.trim()], [OR, OR.replace(', or Cancel', '')]);
      { const x = table(); x.ctx.touchText = t => t.replace(/\bclick\b/g, 'tap'); x.feed(pay({ unless: false, prompt: 'Pay {4} for Shock', canPay: false, options: CAST.slice(1), reason: "To pay, click Ashnod's Altar yourself." }));
        eq('a phone taps', has(x.ctx.root.at['.tw-chips'].textContent + x.ctx.root.at['.tw-chips'].kids.map(k => k.textContent).join(), 'tap Ashnod', 'click'), [true, false]); }
      { const { cantPay } = await page('table/casting.js'), TR = "Tap your lands yourself. Cancel doesn't stop what already triggered.", c = [{ id: 1, label: 'Cancel', button: 'cancel' }], say = o => cantPay({ reason: TR, options: c, ...o }).text;
        eq('what Cancel does not stop: only with a Cancel', [say({}), say({ unless: true }), say({ optional: true }), say({ options: [] })], [TR, ...Array(3).fill('Tap your lands yourself.')]); }
      const z = by({ reason: OWN }); eq('what the spell needs itself is no way to pay', [z.title.includes("Can't pay this"), z.main, z.chips.trim(), z.hint], [true, 'Cancel (Esc)', OWN, '']);
      const u = by({ reason: 'Auto finds no way to pay this. Tap your sources by hand if you see one.' }), SURE = "Auto can't pay this. Click your own mana sources if you see a way";
      eq('perhaps nothing pays: no promise', [u.title.includes('Pay the cost'), u.chips.trim(), u.main, u.hint], [true, SURE + '.', 'Click a mana source', SURE + ' · Esc cancels']);
      const FLOAT = 'Auto finds no way to pay this. Pay it by hand: "Pay 2 life" or the mana you have floating.', fl = by({ reason: FLOAT }); eq('no way for Auto, but the server says how', [fl.chips.trim().replace(/&quot;/g, '"'), fl.main], [FLOAT, 'Click what pays for it']);
      eq('sources and an altar by hand', (x => [x.title.includes('Pay the cost'), x.main])(by({ reason: "Auto won't sacrifice another permanent for mana. To pay, tap your sources by hand, Ashnod's Altar among them, and choose what goes." })), [true, 'Click what pays for it']);
      const ALTAR = "Auto won't sacrifice another permanent for mana. To pay, click Ashnod's Altar yourself and choose what goes.", a = by({ reason: ALTAR });
      eq('an altar you may click yourself', [a.title.includes('Pay the cost'), a.chips.trim(), a.main], [true, ALTAR, 'Click what pays for it']);
      eq('no hint when Auto can pay', by({ canPay: true, options: CAST }).hint, '');
    }
    // blocks: "may be lethal" doesn't use up the second press that LETHAL asks for (afflict 5 on a 5/5 at 5 life)
    const blocksTable = () => {
      const t = table(), old = t.ctx.findCard, foe = { id: 80, name: 'Eternal', types: ['Creature'], power: 5, toughness: 5, keywords: ['Afflict 5'] }, bear = { id: 81, name: 'Bear', types: ['Creature'], power: 2, toughness: 2, keywords: [] };
      t.ctx.findCard = id => ({ 80: foe, 81: bear })[id] || old(id); t.ctx.controllerOf = id => id === 80 ? 'Alice' : 'You';
      Object.assign(t.ctx.state.players[0], { life: 5 }); t.ctx.state.combat = [{ id: 80, name: 'Eternal', power: 5, attacking: 'You' }];
      const btn = () => t.ctx.root.at['.tw-primary-btn'], real = performance; let ms = 1e6;
      t.feed({ type: 'decision', kind: 'block', seq: ++seq, min: 0, max: 1, prompt: 'Declare blockers', options: [{ id: 1, label: 'Bear blocks Eternal', card: bear, attacker: foe }] });
      return { ...t, press() { Object.defineProperty(globalThis, 'performance', { value: { now: () => ms += 5000 }, configurable: true, writable: true }); try { btn().onclick(); } finally { Object.defineProperty(globalThis, 'performance', { value: real, configurable: true, writable: true }); } return [t.sent.length, t.toasts.pop() || '']; } };
    };
    const MAY = 'That damage may be lethal. Press again to take it.', IS = MAY.replace('may be', 'is');
    const b1 = blocksTable(); b1.decide.onCardClick(81, {});
    eq('may be lethal: the first press only warns', b1.press(), [0, MAY]);
    b1.decide.onCardClick(81, {});
    eq('the blocker taken away, now it is lethal: warned again', b1.press(), [0, IS]);
    eq('and the next press sends it', b1.press()[0], 1);
    const b2 = blocksTable(); eq('lethal from the start: one warning', [b2.press(), b2.press()[0]], [[0, IS], 1]);
    const b3 = blocksTable(); b3.press(); b3.decide.onCardClick(81, {}); eq('warned of LETHAL, then only "may be": sent', b3.press()[0], 1);
    // paying by hand also means life for a symbol and floating mana; a click sends it
    const byHand = (options, press) => {
      const t = table(), d = pay({ options: [{ id: 0, label: 'Auto', button: 'ok' }, { id: 1, label: "Don't pay", button: 'cancel' }, ...options] });
      const row = () => t.ctx.root.at['.tw-dyn'].kids.map(k => k.textContent);
      t.feed(d); const before = row(); t.decide.payManually(); const after = row();
      if (press) t.ctx.root.at['.tw-dyn'].kids.find(k => k.textContent === press).onclick({ stopPropagation() {} });
      return [before, after, t.sent.map(m => m.choose[0])];
    };
    const LIFE = { id: 70, label: 'Pay 2 life instead of {B}', payLife: 2 }, POOL = { id: 71, label: 'Use {G} from mana pool' }, IDLE = { id: 72, label: 'Use {U} from mana pool', useless: true };
    const RING = { id: 57, label: 'Sol Ring', card: { id: 57, name: 'Sol Ring' } };
    eq('by hand: life and floating mana', byHand([RING, LIFE, POOL, IDLE], LIFE.label), [['Pay {1}', "Don't pay Esc"], ['Pay {1}', LIFE.label, POOL.label, "Don't pay Esc"], [70]]);
    eq('by hand: nothing else to offer', byHand([RING])[1], ['Pay {1}', "Don't pay Esc"]);
    eq('the window offers it with only life to pay', table().ask(pay({ options: [{ id: 0, label: 'Auto', button: 'ok' }, { id: 1, label: "Don't pay", button: 'cancel' }, LIFE] }))[1], 'Pay it myself');
    // J-23: the order question says why it is asked
    const order = (marks, ...effects) => (orderAll = (orderT = table()).ask({ type: 'decision', kind: 'order', seq: ++seq, min: 2, max: 2, prompt: 'Order your simultaneous triggers (the first one resolves first)', ...marks,
      options: effects.map((effect, id) => ({ id, label: `Card ${id}: ${effect}`, effect, itemKind: 'trigger', card: { id: 90 + id, name: `Card ${id}` } })) }))[0];
    let orderAll, orderT;   // body, left buttons, right buttons; its table
    const ARENA = 'At the beginning of your upkeep, you draw a card and you lose 1 life.', GAIN = 'At the beginning of your upkeep, you gain 1 life.';
    eq('order: the wrong one could kill you', has(order({ lifeOrder: 'lethal', lifeOrderYou: true }, ARENA, GAIN), 'The wrong order could kill you.', 'Auto is off here: the order matters.', 'a player'), [true, true, false]);
    eq('order: no Auto button then', has(orderAll.join(' ').replace('Auto is off', ''), 'Auto'), [false]);
    eq('order: no such line otherwise', [has(order({}, ARENA, GAIN), 'wrong order'), has(order({ lifeOrder: 'mixed' }, ARENA, GAIN), 'wrong order'), has(orderAll[1], 'Auto')], [[false], [false], [true]]);
    // OK without numbers would send the listed order, which is Auto by another name
    const clicks = marks => {
      order(marks, ARENA, GAIN); const at = orderT.ctx.root.at['.tw-modal'].at, sent = []; orderT.ctx.choose = ids => sent.push(ids);
      const ok = at['.tw-dlg-right'].kids.find(k => /^OK/.test(k.textContent)), rows = at['.tw-dlg-body'].kids.find(k => k.cls.has('tw-olist')).kids, seen = [!!ok.disabled];
      rows[1].onclick(); seen.push(!!ok.disabled); if (!ok.disabled) ok.onclick(); else { rows[0].onclick(); seen.push(!!ok.disabled); ok.onclick(); }
      return [seen, sent];
    };
    eq('order: OK waits until the rest reads the same', clicks({ lifeOrder: 'lethal', lifeOrderYou: true }), [[true, false], [[1, 0]]]);
    eq('order: otherwise one number is enough', clicks({}), [[true, false], [[1, 0]]]);
    eq('order: no "always use this order" when it could kill', [has(order({ lifeOrder: 'lethal' }, ARENA, GAIN) && orderAll[1], 'Always use'), has(order({}, ARENA, GAIN) && orderAll[1], 'Always use')], [[false], [true]]);
    { // Tab: the rows, then OK, and only then Reset, which clears everything
      const { okAfterRows } = await page('table/dialogs.js'), n = (name, ...c) => ({ name, classList: { contains: x => c.includes(x) } }), names = l => (okAfterRows ? okAfterRows(l) : l).map(x => x.name).join(' ');
      eq('order: Tab reaches OK before Reset', [names([n('1', 'tw-oitem'), n('2', 'tw-oitem'), n('Reset'), n('Auto'), n('OK', 'tw-primary'), n('View')]), names([n('Reset'), n('OK', 'tw-primary')])], ['1 2 OK Reset Auto View', 'Reset OK']);
    }
    { // a click on the grey OK says how many rows still need a number; so does Enter
      const t = table(), box = createDialogs(t.ctx); box.open({ type: 'decision', kind: 'order', seq: ++seq, min: 4, max: 4, lifeOrder: 'lethal', prompt: 'Order your simultaneous triggers',
        options: [ARENA, GAIN, GAIN, 'You lose 2 life.'].map((effect, id) => ({ id, label: `Card (9): ${effect}`, effect, life: effect, itemKind: 'trigger', card: { id: 9, name: 'Card' } })) });
      const right = t.ctx.root.at['.tw-modal'].at['.tw-dlg-right'], ok = right.kids.find(k => /^OK/.test(k.textContent)), rows = t.ctx.root.at['.tw-modal'].at['.tw-dlg-body'].kids.find(k => k.cls.has('tw-olist')).kids, said = [];
      ok.getBoundingClientRect = () => ({ left: 10, right: 20, top: 10, bottom: 20 }); const hit = (x = 15) => { t.toasts.length = 0; right.onclick?.({ clientX: x, clientY: 15 }); said.push(t.toasts[0] || ''); };
      hit(); hit(40); rows[0].onclick(); hit(); rows[3].onclick(); hit();
      eq('order: what the grey OK says', [said, !!ok.disabled], [['2 still need a number: the order matters here', '', '1 still needs a number: the order matters here', ''], false]);
    }
    // Enter on a row that Tab reached gives it its number and keeps the focus there (keys 1-9 reach only nine rows)
    const enter = numbered => {
      const t = table(); let d; const box = createDialogs(t.ctx); t.ctx.dialogs = box;
      box.open(d = { type: 'decision', kind: 'order', seq: ++seq, min: 2, max: 2, lifeOrder: 'lethal', prompt: 'Order your simultaneous triggers', options: [ARENA, GAIN].map((effect, id) => ({ id, label: `Card ${id}: ${effect}`, effect, itemKind: 'trigger', card: { id: 90 + id, name: `Card ${id}` } })) });
      const modal = t.ctx.root.at['.tw-modal'], row = modal.at['.tw-dlg-body'].kids.find(k => k.cls.has('tw-olist')).kids[1]; let focused = 0;   // a real click: the table takes the focus back
      Object.assign(row, { matches: () => true, click() { focused++; this.onclick(); } }); modal.contains = x => x === row; modal.hidden = false; if (numbered) row.onclick();
      let ok = 0; modal.at["footer .tw-primary:not([disabled]):not(.tw-arming):not([data-nodefault])"] = { click() { ok++; } };
      document.activeElement = row; try { box.confirmDefault(); } catch { /* the rest isn't built here */ } finally { document.activeElement = null; }
      return [row.cls.has('tw-onum'), focused, ok];
    };
    { // Tab to a row, then number with 1-9: the row lets go of the focus, so Enter confirms
      const t = table(), box = createDialogs(t.ctx), modal = t.ctx.root.at['.tw-modal'], out = []; box.open({ type: 'decision', kind: 'order', seq: ++seq, min: 2, max: 2, prompt: 'Order your simultaneous triggers', options: [ARENA, GAIN].map((effect, id) => ({ id, label: `Card ${id}: ${effect}`, effect, itemKind: 'trigger', card: { id: 90 + id, name: `Card ${id}` } })) });
      const rows = modal.at['.tw-dlg-body'].kids.find(k => k.cls.has('tw-olist')).kids; modal.contains = x => rows.includes(x); modal.hidden = false;
      rows.forEach((r, i) => { modal.at[`.tw-olist .tw-oitem[data-n="${i + 1}"]`] = r; Object.assign(r, { matches: () => true, click() { this.onclick(); }, blur() { document.activeElement = null; } }); });
      const at = modal.querySelector.bind(modal); modal.querySelector = q => /data-key|tw-arming$/.test(q) ? null : at(q); modal.at["footer .tw-primary:not([disabled]):not(.tw-arming):not([data-nodefault])"] = { click() { out.push('OK'); } };
      document.activeElement = rows[0]; try { box.pressKey('1'); box.pressKey('2'); box.confirmDefault(); } finally { document.activeElement = null; }
      eq('order: Tab, 1, 2, Enter confirms', [rows.map(r => r.cls.has('tw-onum')), out], [[true, true], ['OK']]);
    }
    eq('order: Enter numbers the row Tab reached', enter(false), [true, 0, 0]);
    eq('order: Enter or Space on a numbered row takes the number back, never OK', enter(true), [false, 0, 0]);
    // how many numbers until OK opens; the same words from another player or about another card are not the same
    const needed = (...items) => {
      const t = table(), all = [...items, { effect: ARENA, name: 'Phyrexian Arena' }], who = {};
      t.ctx.controllerOf = id => who[id] || 'You';
      t.ask({ type: 'decision', kind: 'order', seq: ++seq, min: all.length, max: all.length, lifeOrder: 'lethal', prompt: 'Order your simultaneous triggers (the first one resolves first)',
        options: all.map(({ effect, name = 'Soul Warden', by, life = 'You gains life', ...more }, id) => { if (by) who[200 + id] = by; return { id, label: `${name} (${200 + id}): ${effect}`, effect, itemKind: 'trigger', card: { id: 200 + id, name }, life, ...more }; }) });
      const at = t.ctx.root.at['.tw-modal'].at, sent = []; t.ctx.choose = ids => sent.push(ids);
      const ok = at['.tw-dlg-right'].kids.find(k => /^OK/.test(k.textContent)), rows = at['.tw-dlg-body'].kids.find(k => k.cls.has('tw-olist')).kids;
      let n = 0; for (const r of [...rows].reverse()) { if (!ok.disabled) break; r.onclick(); n++; }
      ok.onclick(); return [n, sent[0]?.length];
    };
    eq('order: twenty that read the same need one number', needed(...Array.from({ length: 20 }, () => ({ effect: GAIN }))), [1, 21]);
    eq('order: the same words, another player', needed({ effect: GAIN }, { effect: GAIN, by: 'Alice' }), [2, 3]);
    eq('order: the same words about different cards', needed({ effect: 'Return it.', about: [{ id: 1, name: 'Bear' }] }, { effect: 'Return it.', about: [{ id: 2, name: 'Wurm' }] }), [2, 3]);
    eq('order: the same card under another player', needed({ effect: 'Return it.', about: [{ id: 1, name: 'Bear', under: 'You' }] }, { effect: 'Return it.', about: [{ id: 2, name: 'Bear', under: 'Alice' }] }), [2, 3]);
    const egg = life => ({ effect: 'Dingus Egg deals 2 damage to that player.', name: 'Dingus Egg', life: life || null });
    eq('order: the same words, another player loses the life', [needed(egg('You loses 2'), egg('Alice loses 2')), needed(egg('Alice loses 2'), egg('Alice loses 2')), needed(egg(), egg())], [[2, 3], [1, 3], [2, 3]]);
    {
      const t = table(), it = (id, life) => ({ id, label: `Dingus Egg (300): ${egg().effect}`, effect: egg().effect, itemKind: 'trigger', card: { id: 300, name: 'Dingus Egg' }, ...(life ? { life } : {}) });
      const q = (...lives) => ({ type: 'decision', kind: 'order', seq: ++seq, min: lives.length, max: lives.length, lifeOrder: 'lethal', prompt: 'Order your simultaneous triggers', options: lives.map((l, i) => it(i, l)) });
      eq('order: the row says you, also when it may happen', has(t.ask(q('You may lose 3', 'You may gain life'))[0], 'You may lose 3', 'You may gain life'), [true, true]);
      { const x = table(); x.ctx.me = 'Ann'; eq('order: your own name is you', has(x.ask(q('Ann may lose 3', 'Ann loses 2'))[0], 'You may lose 3', 'You lose 2', 'Ann'), [true, true, false]); }
      eq('order: the row says who', has(t.ask(q('You loses 2, Alice gains life', 'Bob loses 2'))[0], 'You lose 2, Alice gains life', 'Bob loses 2', 'You loses'), [true, true, false]);
      const auto = (...l) => { const x = table(); x.feed(q(...l)); return x.sent.length; };
      eq('order: only such triggers: asked when the life differs or is not said', [auto('You loses 2', 'Bob loses 2'), auto('Bob loses 2', 'Bob loses 2'), auto(null, null), auto('Bob loses 2 life', null), auto('Bob loses life', 'Bob loses life', 'Bob loses life')], [0, 1, 0, 0, 1]);
      const notSure = q('Alice loses life', 'Alice loses life'); for (const o of notSure.options) o.lifeNotSure = true;
      const ns = table(); ns.feed(notSure); eq('order: the same words, but the server is not sure: asked', [ns.sent.length, needed({ ...egg('Alice loses life'), lifeNotSure: true }, { ...egg('Alice loses life'), lifeNotSure: true })], [0, [2, 3]]);
    }
    eq('order: different targets', needed({ effect: GAIN, label: 'Soul Warden (200): x [Target: Bear]' }, { effect: GAIN, label: 'Soul Warden (201): x [Target: Wurm]' }), [2, 3]);
    eq('order: it is about somebody else', has(order({ lifeOrder: 'lethal' }, 'Each opponent loses 1 life.', 'Each opponent gains 1 life.'), 'The wrong order could kill a player.', 'Auto is off'), [true, true]);
    { // CA-N2: the cast menu says the discard behind the mana symbols, not only afterwards
      const t = table(), card = t.ctx.findCard(57), o = x => ({ kindOf: 'spell', card, zone: 'Hand', label: 'Cast it', ...x });
      t.feed({ type: 'decision', kind: 'priority', seq: ++seq, min: 0, max: 1, prompt: 'Priority', options: [{ id: 1, ...o({ cost: '{2}{R}{R}, Discard a card' }) }, { id: 2, ...o({ cost: '{4}{R}', altCost: 'Overload' }) }] });
      t.ctx.root.getBoundingClientRect = () => ({ left: 0, top: 0, width: 1280, height: 720 }); t.card(57);
      eq('cast menu: all of the price', (t.ctx.root.at['.tw-menu']?.kids || []).map(k => k.textContent), ['2RRCastnormal cost \u00b7 also: discard a card', '4RCastOverload']);
      // Omniscience: two ways with the same text
      const two = ability => { t.feed({ type: 'decision', kind: 'priority', seq: ++seq, min: 0, max: 1, prompt: 'Priority', options: ['{1}{R}', '{0}'].map((c, i) => ({ id: i + 1, ...o({ cost: `${c}, Discard a card`, ability }) })) }); t.ctx.root.at['.tw-menu'].kids = []; t.card(57); return t.ctx.root.at['.tw-menu'].kids.map(k => k.textContent); };
      const T = 'As an additional cost to cast this spell, discard a card. Draw two cards.', L = 'Draw two cards, then do a lot of other things that take quite a few words to tell.';
      eq('cast menu: the discard is said once', two(T), [`1RCast${T}`, `0Cast${T}`]);
      { const all = priced => { t.feed({ type: 'decision', kind: 'priority', seq: ++seq, min: 0, max: 1, prompt: 'Priority', options: ['{1}{R}, Discard a card', priced].map((cost, i) => ({ id: i + 1, ...o({ cost, ability: T }) })) }); t.ctx.root.at['.tw-menu'].kids = []; t.card(57); return t.ctx.root.at['.tw-menu'].kids.map(k => k.textContent); };
        eq('cast menu: the same without the "{0}"', all('Discard a card'), [`1RCast${T}`, `0Cast${T}`]); }
      eq('cast menu: in front of a long text', two(L), [`1RCastalso: discard a card \u00b7 ${L}`, `0Castalso: discard a card \u00b7 ${L}`]);
    }
    { // CA-N1: a long Spree or Tiered row is cut before its price, never the price; other long rows as before
      const fire = 'Caught in the Crossfire deals 2 damage to each outlaw creature. (Assassins, Mercenaries, Pirates, Rogues, and Warlocks are outlaws.)';
      const rows = (phone, ...labels) => { const t = table(); if (phone) t.ctx.phone = { active: true }; t.ask({ type: 'decision', kind: 'choose', seq: ++seq, min: 1, max: 2, prompt: 'Choose one or more', options: labels.map((label, id) => ({ id, label })) });
        const seen = [], walk = n => { if (n.cls?.has('tw-opt')) seen.push([n.textContent, n.title || '']); (n.kids || []).forEach(walk); }; walk(t.ctx.root.at['.tw-modal'].at['.tw-dlg-body']); return seen; };
      const [a, b, c] = rows(false, `${fire} (+{1})`, 'Short one. (+{2}{R})', fire);
      eq('Spree: a long row keeps its price', [/^Caught in the Crossfire deals 2 damage .*\u2026 ?\(\+1\)$/.test(a?.[0]), a?.[0].length <= 110, a?.[1]], [true, true, `${fire} (+{1})`]);
      eq('Spree: a short row, and a long one without a price', [b?.[0], /\u2026$/.test(c?.[0])], ['Short one. (+2R)', true]);
      eq('Spree: a phone cuts nothing', rows(true, `${fire} (+{1})`, 'Short one.')[0]?.[0], `${fire} (+1)`);
    }
    { // "that player" in a row on the phone: you only where another player's card asks you; else as printed
      const row = (by, text, phone = true, slave = false, other = 'That player sacrifices a creature.') => { const t = table(); if (slave) t.ctx.state.players[1].handControlled = true; if (phone) t.ctx.phone = { active: true }; t.ctx.controllerOf = () => by;
        t.ask({ type: 'decision', kind: 'choose', seq: ++seq, min: 1, max: 1, prompt: 'Choose one', source: t.src, options: [text, other].map((label, id) => ({ id, label })) });
        const seen = [], walk = n => { if (n.cls?.has('tw-opt')) seen.push(n.textContent); (n.kids || []).forEach(walk); }; walk(t.ctx.root.at['.tw-modal'].at['.tw-dlg-body']); return seen[0]; };
      const printed = { 'Collective Brutality': 'Target opponent reveals their hand. You choose an instant or sorcery card from it. That player discards that card.',
        'Disciple of Perdition': "Exile target opponent's graveyard. That player loses 1 life.",
        'Great Train Heist': 'Choose target opponent. Whenever a creature you control deals combat damage to that player this turn, create a tapped Treasure token.' };
      for (const [name, text] of Object.entries(printed)) for (const by of ['You', 'Alice', null]) eq(`that player: ${name}, cast by ${by}`, row(by, text), text);
      eq('that player: no such words', ['You', 'Alice'].map(by => row(by, 'You draw two cards.')), ['You draw two cards.', 'You draw two cards.']);
      const LOSE = 'That player loses 2 life and you draw two cards.';
      eq('that player: another player\'s card asks you', row('Alice', LOSE), 'You lose 2 life and Alice draws two cards.');
      eq('that player: your own card, an unknown caster, a computer', [row('You', LOSE), row(null, LOSE), row('Alice', LOSE, false)], [LOSE, LOSE, LOSE]);
      eq('that player: your own library', row('Alice', 'That player exiles the top four cards of their library and it deals damage to that player.'), 'You exile the top four cards of your library and it deals damage to you.');
      eq('that player: creatures you control', row('Alice', "You gain control of a creature of your choice that player controls until end of turn. If you gain control of a creature this way, tap it, and it's attacking that player."),
        "Alice gains control of a creature of Alice's choice you control until end of turn. If Alice gains control of a creature this way, tap it, and it's attacking you.");
      // an opponent of the caster chooses the mode, and "you" in the other row is the caster: both rows as printed
      const LORE = "You destroy up to two target creatures that opponent controls and that player draws up to three cards. Those creatures can't be regenerated.", LUCK = 'You put a -1/-1 counter on each creature that player controls and Misfortune deals 4 damage to that player.';
      eq('that player: Fatal Lore', ['Alice', 'You', null].map(by => row(by, LORE, true, false, 'You draw three cards.')), [LORE, LORE, LORE]);
      eq('that player: Misfortune', ['Alice', 'You', null].map(by => row(by, LUCK, true, false, 'Put a +1/+1 counter on each creature you control. You gain 4 life.')), [LUCK, LUCK, LUCK]);
      eq('that player: you decide for Alice (Mindslaver)', ['Alice', 'Bob'].map(by => row(by, LOSE, true, true)), [LOSE, LOSE]);
      const MINDS = "You may choose to put those cards into that player's hand.", ELSE = "If you don't, put those cards into that player's graveyard and that player draws five cards.";
      eq('that player: the caster is meant (Covenant of Minds)', [row('Alice', MINDS), row('Alice', ELSE)], [MINDS, ELSE]);
    }
    // the price now is the usual one: said once
    eq('costNow: the usual price', [priceHtml({ cost: '{3}{U}', costNow: '{3}{U}' }), priceHtml({ cost: '{2}, {T}', costNow: '{2}' })], [manaPips('{3}{U}'), manaPips('{2}, {T}')]);
  } finally { for (const k in stand) if (was[k]) Object.defineProperty(globalThis, k, was[k]); else delete globalThis[k]; }
};
