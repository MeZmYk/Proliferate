// 0.3.3: the game's own log from this computer's server (GET /api/game/log, the file "Save log" gives), read back into lines
// and put into the table's log where it has holes: after leaving the table and coming back, or a lost connection.
// Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.

/** The play-by-play part as [{t: turn, a: whose turn, x: line}]; lines before turn 1 have t 0. null = not such a file. */
export function parseGameLog(text) {
  const all = String(text || '').split(/\r?\n/), at = all.findIndex(l => /^PLAY-BY-PLAY \(/.test(l));
  if (at < 0) return null;
  const out = [];
  let t = 0, a = '';
  for (const l of all.slice(at + 1)) {
    const m = /^--- Turn (\d+) \((.+)\) ---\s*$/.exec(l);
    if (m) { t = Number(m[1]); a = m[2]; out.push({ t, a, x: `Turn: Turn ${m[1]} (${m[2]})` }); continue; }
    const x = l.trim();
    if (x && x !== '-- Combat --') out.push({ t, a, x });
  }
  return out;
}
// one line in both logs: the server's file writes "Life: ..." once and "Treasure token" for "Treasure Token token"
const same = x => String(x).replace(/^([A-Za-z][A-Za-z ]{0,24}): \1: /, '$1: ').replace(/ Token token/g, ' token').replace(/\s+/g, ' ').replace(/[.\s]+$/, '').trim().toLowerCase();

/**
 * The table's entries with the server's missing lines put in, turn by turn. The table's own lines (notices, what you were
 * asked, step lines) stay where they are. A line put in at the very end is marked s: when the table then receives it itself,
 * claimLine takes the mark off instead of writing it twice.
 */
export function mergeGameLog(entries, server) {
  const own = new Map(), theirs = new Map();
  for (const e of entries) { if (!own.has(e.t)) own.set(e.t, []); own.get(e.t).push(e); }
  for (const e of server) { if (!theirs.has(e.t)) theirs.set(e.t, []); theirs.get(e.t).push(e); }
  const out = [], turns = [...new Set([...own.keys(), ...theirs.keys()])].sort((x, y) => x - y), lastT = turns[turns.length - 1];
  for (const t of turns) {
    const O = own.get(t) || [], S = theirs.get(t) || [], keys = S.map(e => same(e.x));
    let j = 0;
    for (const o of O) {
      if (!o.al && !o.q) {
        const k = same(o.x);
        // (the table adds " targeting ..." to a cast line that names no target)
        const at = keys.findIndex((s, i) => i >= j && (s === k || k.startsWith(s + ' targeting ')));
        if (at >= 0) { for (; j < at; j++) out.push({ ...S[j] }); j = at + 1; }
      }
      out.push(o.a || !S.length ? o : { ...o, a: S[0].a });
    }
    for (; j < S.length; j++) out.push(t === lastT ? { ...S[j], s: 1 } : { ...S[j] });
  }
  return out;
}
/** A line the table receives after a merge that already had it: true = it is there, don't write it again. */
export function claimLine(entries, t, x) {
  const k = same(x);
  for (let i = entries.length - 1; i >= 0 && i > entries.length - 400; i--) {
    const e = entries[i];
    if (e.s && e.t === t && (same(e.x) === k || k.startsWith(same(e.x) + ' targeting '))) {
      // the first of several equal ones
      let f = i; for (let n = i - 1; n >= 0 && entries[n].t === t; n--) if (entries[n].s && same(entries[n].x) === same(e.x)) f = n;
      delete entries[f].s; return true;
    }
  }
  return false;
}
/** The life totals over the game from the log's "Life:" lines: [{t, l: {name: life}}]; null when they don't end at the totals now. */
export function lifeFromLog(server, now) {
  const names = Object.keys(now), first = {}, steps = [];
  for (const e of server) {
    const m = /^Life: (?:Life: )?(.+?) (-?\d+) > (-?\d+)\.?$/.exec(e.x);
    if (/^Turn: Turn \d+/.test(e.x)) steps.push({ t: e.t });
    else if (m && names.includes(m[1])) { if (!(m[1] in first)) first[m[1]] = Number(m[2]); steps.push({ t: e.t, n: m[1], v: Number(m[3]) }); }
  }
  const l = {}; for (const n of names) l[n] = first[n] ?? now[n];
  const out = [{ t: 0, l: { ...l } }];
  for (const s of steps) { if (s.n) l[s.n] = s.v; out.push({ t: s.t, l: { ...l } }); }
  return names.every(n => l[n] === now[n]) ? out : null;
}
/** The damage lines: [{t, src, id, n, c: combat, to}]. */
export function damageFromLog(server) {
  const out = [];
  for (const e of server) {
    const m = /^Damage: (?:Damage: )?(.+?)(?: \((\d+)\))? deals (\d+) (combat |non-combat )?damage to (.+?)(?: \(\d+\))?\.?$/.exec(e.x);
    if (m) out.push({ t: e.t, src: m[1], id: m[2] ? Number(m[2]) : null, n: Number(m[3]), c: /^combat/.test(m[4] || ''), to: m[5] });
  }
  return out;
}
