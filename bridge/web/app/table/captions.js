// fb-0177: "Show each action in the middle of the table": the game log's own lines, one short sentence at a time, between the
// boards. For people who are learning the game; off by default (Settings on the table).
// Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.

const KINDS = new Set(['cast', 'trigger', 'attack', 'block', 'land', 'gone', 'lifedown', 'lifeup', 'turn']);
const SMALL = new Set(['gone', 'lifedown', 'lifeup', 'trigger', 'other']);   // these give way when a lot happens at once
const WAITING = 3;   // more than this waiting and the line would lag behind the game: the log keeps every line

/** One log line (table.js plainLog) as a caption, or null: mana, steps, "resolves" and damage (the life lost says it) are left out. */
export function captionOf(p) {
  if (!p || p.skip || !p.t && p.k !== 'attack' || /Couldn't add to stack/.test(p.t || '')) return null;   // (a trigger without a target: the engine's own words, nothing happened)
  if (p.k === 'resolve' && / villainous choice \(/.test(p.t)) return { k: p.k, t: p.t, n: 1 };   // fb-0200: what each opponent chose
  if (!KINDS.has(p.k) && !(p.k === 'other' && !p.tag && /( don't block | doesn't block | enters the battlefield| goes to the command zone)/.test(p.t))) return null;
  return p.k === 'attack' ? { k: p.k, who: p.who, def: p.def, cards: [p.card], n: 1 } : { k: p.k, t: p.t, n: 1 };
}
export function captionWords(c) {
  if (c.k !== 'attack') return c.t + (c.n > 1 ? ` \u00d7${c.n}` : '');
  return `${c.who} ${c.who === 'You' ? 'attack' : 'attacks'} ${c.def === 'You' ? 'you' : c.def} with ${c.cards.length > 3 ? `${c.cards.length} creatures` : c.cards.length > 1 ? `${c.cards.slice(0, -1).join(', ')} and ${c.cards[c.cards.length - 1]}` : c.cards[0]}`;
}
/** How long a line stays, by its length (about 20 letters a second, after a second to notice it). */
export const captionTime = text => Math.max(1600, Math.min(3600, 1000 + 50 * text.length));

/** The queue: show(text) draws a line, hide() takes the last one away. */
export function createCaptions({ show, hide, wait = (f, ms) => setTimeout(f, ms), stop = id => clearTimeout(id) }) {
  let queue = [], now = null, resting = false, timer = 0;
  const next = () => {
    now = queue.shift() || now; resting = false;
    const text = captionWords(now);
    show(text);
    timer = wait(() => {
      if (queue.length) return next();
      resting = true;   // nothing new: it stays a little longer, and gives way at once when something happens
      timer = wait(() => { now = null; resting = false; hide(); }, 2000);
    }, captionTime(text));
  };
  return {
    add(p) {
      const c = captionOf(p);
      if (!c) return;
      const last = queue[queue.length - 1] || (resting ? null : now);
      if (last && last.k === c.k && (c.k === 'attack' ? last.who === c.who && last.def === c.def : last.t === c.t)) {
        if (c.k === 'attack') last.cards.push(...c.cards); else last.n++;
        if (last === now) show(captionWords(now));
        return;
      }
      queue.push(c);
      if (queue.length > WAITING) { const i = queue.findIndex(x => SMALL.has(x.k)); queue.splice(i < 0 ? 0 : i, 1); }
      if (!now || resting) { stop(timer); next(); }
    },
    clear() { stop(timer); queue = []; now = null; resting = false; hide(); },
  };
}
