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

// one entry of the table as the server's file writes it: a line of its own for each sentence (attacks on two players, blocks
// against two attackers), an entry wrapped in the middle of a sentence as one line (AppServer.java gameLog)
const parts = x => {
  const out = []; let cur = null;
  for (const p of String(x).split(/\r?\n/).map(p => p.trim()).filter(Boolean)) { if (cur != null && !/[.!?:)\]]$/.test(cur)) cur += ' ' + p; else { if (cur != null) out.push(cur); cur = p; } }
  if (cur != null) out.push(cur);
  return out.map(same);
};
const fits = (own, theirs) => own === theirs || own.startsWith(theirs + ' targeting ');   // (the table adds " targeting ..." to a cast line that names no target)
// the server notes who conceded again at the end of every file it writes, in one of two wordings
const quit = x => (/^concession: .+? conceded\b/.exec(same(x)) || [])[0] || null;

/**
 * The table's entries with the server's missing lines put in, turn by turn. The table's own lines (notices, what you were
 * asked, step lines) stay where they are. The server is ahead of the table, so a line put in may still be on its way here: each
 * is marked s, and when the table then receives it itself, claimLine takes the mark off instead of writing it twice.
 * only = a Set of keys (claimWatch): these lines are put in, and what is missing before them in their turn.
 * Two equal lines in one turn: the text can't tell which is which, so lines around them may stand a few places off.
 */
export function mergeGameLog(entries, server, only = null) {
  if (only) { const now = Math.max(0, ...entries.map(e => e.t)); server = server.filter(e => e.t <= now); }   // (a turn the table has not reached would show in two pieces)
  const engine = e => !e.al && !e.q, gone = new Set(entries.map(e => quit(e.x)).filter(Boolean));
  server = server.filter(e => { const w = quit(e.x); return !w || !gone.has(w); });
  const own = new Map(), theirs = new Map();
  for (const e of entries) { if (!own.has(e.t)) own.set(e.t, []); own.get(e.t).push(e); }
  for (const e of server) { if (!theirs.has(e.t)) theirs.set(e.t, []); theirs.get(e.t).push(e); }
  const out = [], turns = [...new Set([...own.keys(), ...theirs.keys()])].sort((x, y) => x - y);
  for (const t of turns) {
    const O = own.get(t) || [], S = theirs.get(t) || [], keys = S.map(e => same(e.x));
    // by count: a line the table already has as often as the server is never put in, also when the two differ in order
    const need = new Map();
    for (const k of keys) need.set(k, (need.get(k) || 0) + 1);
    for (const k of O.filter(engine).flatMap(o => parts(o.x))) { const s = need.has(k) ? k : keys.find(s => fits(k, s)); if (s) need.set(s, need.get(s) - 1); }
    // only: up to the last of the lines asked for; what is missing before it comes too, or it would stand in front of them
    const upto = only ? keys.reduce((last, k, i) => only.has(k) && need.get(k) > 0 ? i : last, -1) : S.length;
    const put = i => { const n = need.get(keys[i]); if (n > 0 && i <= upto) { need.set(keys[i], n - 1); out.push({ ...S[i], s: 1 }); } };
    let j = 0;
    for (const o of O) {
      if (engine(o)) {
        // the lines of one entry stand together in the server's file ("Ann attacks You / Elf attacks Bob": not the "Ann attacks You" before)
        const P = parts(o.x), all = keys.findIndex((s, i) => i >= j && P.every((k, n) => i + n < keys.length && fits(k, keys[i + n])));
        if (all >= 0) { for (; j < all; j++) put(j); j = all + P.length; }
        else for (const k of P) {
          const at = keys.findIndex((s, i) => i >= j && fits(k, s));
          if (at >= 0) { for (; j < at; j++) put(j); j = at + 1; }
        }
      }
      out.push(o.a || !S.length ? o : { ...o, a: S[0].a });
    }
    for (; j < S.length; j++) put(j);
  }
  return out;
}
/**
 * A line the table receives after a merge that already had it: its keys = it is there, don't write it again; else null. The
 * merge may have moved the log on to the next turn, so the marked line's own turn can differ by a few.
 */
export function claimLine(entries, t, x) {
  const found = [];
  for (const k of parts(x)) {
    const e = entries.find((e, i) => e.s && i > entries.length - 400 && Math.abs(e.t - t) <= 3 && !found.includes(e) && fits(k, same(e.x)));   // the first of several equal ones
    if (!e) return null;
    found.push(e);
  }
  for (const e of found) delete e.s;
  return found.length ? found.map(e => same(e.x)) : null;
}
/**
 * A claimed line may be a new one that only reads the same (a second "Prodigal Sorcerer deals 1 ..."): the text can't tell. So
 * after a claim the game's log is asked again, and the merge puts in what is missing of THESE lines, by count: none lost, none
 * twice. ask(keys) = fetch and merge, false when it failed (asked once more; then with the next claim); soon(f, ms) =
 * setTimeout. Waits 0.4 s, then longer up to 5 s while claims keep coming.
 */
export function claimWatch(ask, soon = setTimeout) {
  let waiting = false, n = 0, keys = new Set();
  const look = async again => {
    const mine = keys; keys = new Set(); waiting = false;
    let ok = false; try { ok = await ask(mine) !== false; } catch { /* asked again */ }
    if (ok) return;
    for (const k of mine) keys.add(k);
    if (!again && !waiting) { waiting = true; soon(() => look(true), 1500); }
  };
  return (entries, t, x) => {
    const got = claimLine(entries, t, x);
    if (!got) return false;
    for (const k of got) keys.add(k);
    if (!waiting) { waiting = true; soon(() => look(false), Math.min(5000, 400 * 2 ** n++)); }
    return true;
  };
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
    const m = /^Damage: (?:Damage: )?(.+?)(?: \((\d+)\))? deals (\d+) (combat |non-combat )?damage(?: \([^)]*\))? to (.+?)(?: \(\d+\))?\.?$/.exec(e.x);
    if (m) out.push({ t: e.t, src: m[1], id: m[2] ? Number(m[2]) : null, n: Number(m[3]), c: /^combat/.test(m[4] || ''), to: m[5] });
  }
  return out;
}
