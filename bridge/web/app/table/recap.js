// Round 10: the game-over recap. A line chart of every player's life over the turns, recorded from the states the
// table received during the game, and the biggest hits / damage by source, from the "DamageDealt" update events.
// Kept per game in sessionStorage (like the log), so a reload or rejoin keeps the history. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.

import { esc } from './util.js';
import { lifeFromLog, damageFromLog } from './gamelog.js';

// the log's seat colours (table.css .tw-lp0-3), you in the accent colour
const SEAT = ['#e98b7c', '#7fb7ea', '#9fd58a', '#d7a8ea', '#e6c36a', '#8fd3cf'];

export function createRecap(key) {
  let data = fresh();
  function fresh() { return { sig: '', samples: [], hits: [] }; }
  let seat = '';   // 0.3.3: which game this is: the seat's token, and data.at, when it began (the same players' next game had the last one's chart)
  const sigOf = s => (s?.players || []).map(p => p.name).join('|') + '#' + (s?.you || '') + '#' + seat;
  let saveT = 0;
  const save = () => { if (!saveT) saveT = setTimeout(() => { saveT = 0; try { sessionStorage.setItem(key, JSON.stringify(data)); } catch { /* full */ } }, 900); };

  /** Pick up the saved history of this very game (same players, not ahead of the state). */
  function restore(s, token) {
    if (token) seat = token;
    if (data.samples.length) return;
    try {
      const saved = JSON.parse(sessionStorage.getItem(key) || 'null');
      const last = saved?.samples?.[saved.samples.length - 1];
      if (saved && saved.sig === sigOf(s) && (!last || (s.turn || 0) >= last.t)) data = saved;
    } catch { /* corrupt: start over */ }
  }
  /**
   * A state arrived: keep a sample when a life total changed (or a new turn began). R15 final-table (acceptance F3): turn =
   * the turn the life change happened in when the state is already a later turn's (a batch ends with the next turn's state).
   */
  function record(s, turn) {
    if (!s?.players?.length) return;
    if (!data.sig) data.sig = sigOf(s);
    const lives = {};
    for (const p of s.players) lives[p.name] = p.life;
    const last = data.samples[data.samples.length - 1];
    const t = Math.max(turn > 0 && turn < (s.turn || 0) ? turn : s.turn || 0, last ? last.t : 0);
    const same = last && Object.keys(lives).every(n => last.l[n] === lives[n]);
    if (last && same && last.t === t) return;   // same turn, same totals: nothing new (a new turn is kept for the x axis)
    data.samples.push({ t, l: lives });
    if (data.samples.length > 1500) data.samples.splice(1, data.samples.length - 1500);
    save();
  }
  /** A "DamageDealt" update: remember it for the biggest hits / damage by source. */
  function damage(u, s) {
    if (!(u?.amount > 0)) return;
    const owner = u.source != null ? controllerIn(s, u.source) : null;
    // 0.3.3 (J-14): the server's log had this hit already (it was ahead of the table when it filled the list): not twice
    const had = data.hits.find(h => h.f && h.t === (u.turn || s?.turn || 0) && (!u.sourceName || h.src === u.sourceName) && h.n === u.amount && String(h.to) === String(u.target ?? u.targetName ?? '?'));
    if (had) { delete had.f; save(); return; }
    // R15 final-table: t = the turn it happened in (updates carry it), not the turn of the state it came with
    data.hits.push({ t: u.turn || s?.turn || 0, src: u.sourceName || 'Something', owner, to: u.target ?? u.targetName ?? '?', player: u.target != null, n: u.amount, c: !!u.combat });
    if (data.hits.length > 3000) data.hits.splice(0, data.hits.length - 3000);
    save();
  }
  function controllerIn(s, id) {
    for (const p of s?.players || []) for (const z of ['battlefield', 'command', 'graveyard', 'exile', 'hand']) if ((p[z] || []).some(c => c.id === id)) return p.name;
    const it = (s?.stack || []).find(x => x.source?.id === id);
    return it ? it.controller : null;
  }
  /** 0.3.3: this game began at v: a saved history of another game goes. */
  function setGame(v, s) {
    if (!v) return;
    if (data.at && data.at !== v) { data = fresh(); if (s) record(s); }
    data.at = v; save();
  }
  /** 0.3.3: the server's log has the whole game: fill what this window missed (left and came back, a lost connection). */
  function fill(lines, s) {
    if (!s?.players?.length) return;
    const now = {}; for (const p of s.players) now[p.name] = p.life;
    const life = lifeFromLog(lines, now);
    if (life && life.length > data.samples.length) { data.samples = life.slice(-1500); if (!data.sig) data.sig = sigOf(s); }
    const dmg = damageFromLog(lines);
    if (dmg.length) {
      const left = data.hits.slice(), names = new Set(s.players.map(p => p.name));
      // the same hit: all alike; else the log calls the one who was hit something else; else its source (a face-down card)
      const own = dmg.map(() => null);
      for (const like of [(h, d) => h.src === d.src && String(h.to) === d.to, (h, d) => h.src === d.src, (h, d) => String(h.to) === d.to]) {
        dmg.forEach((d, i) => { if (own[i]) return; const k = left.findIndex(h => h.t === d.t && h.n === d.n && like(h, d)); if (k >= 0) own[i] = left.splice(k, 1)[0]; });
      }
      data.hits = dmg.map((d, i) => {
        if (own[i]) return own[i];
        return { t: d.t, src: d.src, owner: d.id != null ? controllerIn(s, d.id) : null, to: d.to, player: names.has(d.to), n: d.n, c: d.c, f: 1 };
      }).concat(left).slice(-3000);   // left: hits the log words in a way we don't read: they stay
    }
    save();
  }
  function reset() {
    data = fresh();
    try { sessionStorage.removeItem(key); } catch { /* ignore */ }
  }

  /** The chart (SVG) and the two lists for the game-over panel. '' when there is nothing to show. */
  function html(state, me) {
    const players = (state?.players || []).map(p => p.name);
    const samples = data.samples.filter(x => x && x.l);
    let chart = '';
    if (players.length && samples.length >= 2) chart = lifeChart(samples, players, me, state);
    const lists = hitLists(me);
    if (!chart && !lists) return '';
    return `<div class="tw-recap">${chart}${lists}</div>`;
  }

  function lifeChart(samples, players, me, state) {
    const W = 520, H = 140, L = 34, R = 12, T = 10, B = 24;
    // x: each turn gets one unit; changes inside a turn are spread across it
    const byTurn = new Map();
    samples.forEach((sm, i) => { if (!byTurn.has(sm.t)) byTurn.set(sm.t, []); byTurn.get(sm.t).push(i); });
    const xs = new Array(samples.length);
    for (const [t, idx] of byTurn) idx.forEach((i, k) => { xs[i] = t + (idx.length > 1 ? k / idx.length : 0); });
    const t0 = Math.min(...xs), t1 = Math.max(...xs, t0 + 1);
    let lo = 0, hi = 1;
    for (const sm of samples) for (const n of players) { const v = sm.l[n]; if (typeof v === 'number') { hi = Math.max(hi, v); lo = Math.min(lo, v); } }
    hi = Math.ceil(hi / 10) * 10 || 10;
    const X = x => L + (x - t0) / (t1 - t0) * (W - L - R);
    const Y = v => T + (hi - v) / (hi - lo) * (H - T - B);
    const grid = [];
    const step = hi - lo > 600 ? 200 : hi - lo > 300 ? 100 : hi - lo > 150 ? 50 : hi > 60 ? 20 : 10;   // R15 acceptance: a practice dummy at 999 life drew 50 labels on top of each other
    for (let v = Math.ceil(lo / step) * step; v <= hi; v += step) grid.push(`<line x1="${L}" x2="${W - R}" y1="${Y(v).toFixed(1)}" y2="${Y(v).toFixed(1)}" class="tw-rc-grid${v === 0 ? ' tw-rc-zero' : ''}"/><text x="${L - 6}" y="${(Y(v) + 3.5).toFixed(1)}" class="tw-rc-ax" text-anchor="end">${v}</text>`);
    const tStep = Math.max(1, Math.ceil((t1 - t0) / 12));
    for (let t = Math.ceil(t0); t <= Math.floor(t1); t += tStep) grid.push(`<text x="${X(t).toFixed(1)}" y="${H - 7}" class="tw-rc-ax" text-anchor="middle">${t}</text>`);
    const lines = [], legend = [];
    players.forEach((n, i) => {
      const col = n === me ? 'var(--t-accent)' : SEAT[i % SEAT.length];
      const pts = [];
      let lastV = null;
      samples.forEach((sm, k) => {
        const v = sm.l[n];
        if (typeof v !== 'number') return;
        // a step line: life holds until it changes
        if (lastV != null && v !== lastV) pts.push(`${X(xs[k]).toFixed(1)},${Y(lastV).toFixed(1)}`);
        pts.push(`${X(xs[k]).toFixed(1)},${Y(v).toFixed(1)}`);
        lastV = v;
      });
      if (!pts.length) return;
      const p = state.players.find(x => x.name === n);
      lines.push(`<polyline points="${pts.join(' ')}" fill="none" stroke="${col}" class="tw-rc-line${n === me ? ' tw-rc-me' : ''}${p?.eliminated ? ' tw-rc-out' : ''}"><title>${esc(n === me ? 'You' : n)}</title></polyline>`);
      const end = pts[pts.length - 1].split(',');
      lines.push(`<circle cx="${end[0]}" cy="${end[1]}" r="3" fill="${col}"/>`);
      legend.push(`<span class="tw-rc-key${p?.eliminated ? ' tw-rc-keyout' : ''}"><i style="background:${col}"></i>${esc(n === me ? 'You' : n)} <b>${lastV}</b></span>`);
    });
    return `<div class="tw-rc-box"><div class="tw-rc-head"><b>Life over the game <small class="tw-dim" style="font-weight:500">by turn</small></b><span class="tw-rc-legend">${legend.join('')}</span></div>`
      + `<svg class="tw-rc-chart" viewBox="0 0 ${W} ${H}" role="img" aria-label="Life totals by turn">${grid.join('')}${lines.join('')}</svg></div>`;
  }

  function hitLists(me) {
    const hits = data.hits;
    if (!hits.length) return '';
    const who = n => n == null ? '' : n === me ? 'You' : n;
    const top = [...hits].sort((a, b) => b.n - a.n || a.t - b.t).slice(0, 5);
    const by = new Map();
    for (const h of hits) {
      const k = h.src + '|' + (h.owner || '');
      const e = by.get(k) || { src: h.src, owner: h.owner, n: 0, toPlayers: 0 };
      e.n += h.n; if (h.player) e.toPlayers += h.n;
      by.set(k, e);
    }
    const sources = [...by.values()].sort((a, b) => b.n - a.n).slice(0, 5);
    const max = Math.max(1, ...sources.map(s => s.n));
    const hitRows = top.map(h => `<li><b class="tw-rc-num">${h.n}</b><span><span class="tw-rc-src">${esc(h.src)}</span> → ${esc(who(h.to) || h.to)}<small>${h.c ? 'combat · ' : ''}turn ${h.t}${h.owner ? ` · ${esc(who(h.owner))}` : ''}</small></span></li>`).join('');
    const srcRows = sources.map(s => `<li><b class="tw-rc-num">${s.n}</b><span><span class="tw-rc-src">${esc(s.src)}</span>${s.owner ? `<small>${esc(who(s.owner))}${s.toPlayers && s.toPlayers !== s.n ? ` · ${s.toPlayers} to players` : ''}</small>` : ''}<i class="tw-rc-bar" style="width:${Math.round(s.n / max * 100)}%"></i></span></li>`).join('');
    return `<div class="tw-rc-lists"><div><h4>Biggest hits</h4><ol>${hitRows}</ol></div><div><h4>Damage by source</h4><ol>${srcRows}</ol></div></div>`;
  }

  return { restore, setGame, fill, record, damage, reset, html, get data() { return data; } };
}
