// A stand-in for the browser, just enough to open a question of the page's real dialogs.js and cards.js in plain Node and look
// at it. For tokenmark.check.mjs and pickall.check.mjs.  Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
/** Just enough of a page element: each question of querySelector gets one element of its own. */
class Box {
  constructor() { Object.assign(this, { kids: [], at: {}, dataset: {}, style: {}, cls: new Set(), text: '', hidden: false, value: '' }); const s = this.cls;
    this.classList = { add: (...c) => c.forEach(x => s.add(x)), remove: (...c) => c.forEach(x => s.delete(x)), contains: c => s.has(c), toggle: (c, on = !s.has(c)) => { if (on) s.add(c); else s.delete(c); return on; } }; }
  get className() { return [...this.cls].join(' '); } set className(v) { this.cls.clear(); String(v).split(/\s+/).filter(Boolean).forEach(x => this.cls.add(x)); }
  get innerHTML() { return this.text; } set innerHTML(v) { this.kids = []; this.text = String(v); }
  get textContent() { return (this.text.replace(/<[^>]*>/g, '') + this.kids.map(k => ' ' + (k.textContent ?? k)).join('')).replace(/\s+/g, ' ').trim(); } set textContent(v) { this.innerHTML = v; }
  append(...k) { this.kids.push(...k); } prepend(...k) { this.kids.unshift(...k); } before() {} insertAdjacentHTML(_, h) { this.text += h; }
  setAttribute() {} getAttribute() { return null; } removeAttribute() {} addEventListener() {} removeEventListener() {} remove() {} focus() {}
  querySelector(q) { return this.at[q] ||= new Box(); } querySelectorAll() { return []; } closest() { return null; } get childNodes() { return []; }
  getBoundingClientRect() { return { left: 0, top: 0, width: 10, height: 10, right: 10, bottom: 10 }; }
}

/** Runs body({ seat, chip, open, ask }) with the stand-in in place. */
export async function withDialogs(page, body) {
  const store = { getItem: () => null, setItem() {}, removeItem() {} };
  const stand = { document: { createElement: () => new Box(), activeElement: null, querySelector: () => null, querySelectorAll: () => [], addEventListener() {}, body: new Box(), documentElement: new Box() },
    localStorage: store, sessionStorage: store, requestAnimationFrame: () => 0, matchMedia: () => ({ matches: false, addEventListener() {} }), addEventListener() {} }, was = {};
  for (const k in stand) { was[k] = Object.getOwnPropertyDescriptor(globalThis, k); Object.defineProperty(globalThis, k, { value: stand[k], configurable: true, writable: true }); }
  try {
    const { createDialogs } = await page('table/dialogs.js'), { createCards } = await page('table/cards.js');
    const seat = () => { const r = new Box(), ctx = { root: r, me: 'You', state: { players: [], stack: [] }, settings: {}, sent: [], bindInspect() {}, bindCard() {}, visibleEl: () => null, stackEl: () => null, findCard: () => null, toast() {}, decide: {}, choose: ids => ctx.sent.push(ids) }; ctx.cards = createCards(ctx); return ctx; };
    const chip = (ctx, e) => /tw-st-token/.test(e.querySelector(':scope > .tw-ov > .tw-stats').innerHTML);
    /** The open window: title, prompt, what is on each tile, the words beside OK, OK itself. */
    const open = d => {
      const ctx = seat(), m = ctx.root.at['.tw-modal'] ||= new Box(); createDialogs(ctx).open(d);
      const right = m.at['.tw-dlg-right'], body = m.at['.tw-dlg-body'], list = body.kids.find(k => k.cls.has('tw-tiles'));
      return { ctx, tiles: list.kids, head: m.innerHTML.replace(/<svg.*?<\/svg>/g, '').replace(/<[^>]*>/g, ' ').replace(/\s+/g, ' '), guide: body.kids[0].textContent, ok: () => right.kids.find(k => k.cls.has('tw-primary')),
        few: () => { const f = right.kids.find(k => k.cls.has('tw-few')); return f && !f.hidden ? f.textContent : ''; }, chips: list.kids.map(t => chip(ctx, t.kids[0])), words: list.kids.map(t => t.kids.filter(k => k.cls.has('tw-tile-apart')).map(k => k.textContent).join()) };
    };
    const ask = (prompt, cards, more) => ({ type: 'decision', kind: 'select', seq: 1, min: 1, max: 1, prompt, options: cards.map((card, id) => ({ id, label: `${card.name} (You, #${card.id})`, card })), ...more });

    await body({ seat, chip, open, ask });
  } finally { for (const k in was) if (was[k]) Object.defineProperty(globalThis, k, was[k]); else delete globalThis[k]; }
}
