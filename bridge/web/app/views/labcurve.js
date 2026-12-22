// Proliferate: Deck Lab "Real curve" tab (R10 real curve). "Your mana curve on paper isn't your real game plan":
// printed vs effective curve stacked by role, role counts, plain advice and what the deck really did in test games.
// Data: POST /api/curve (RealCurve.java static analysis + CurveStats.java measured games). Everything is estimated.
// Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
import { esc, icon, cardName, toast } from '../common/ui.js';
import { api, post, askAgainIn } from '../common/api.js';

const GROUPS = [
  { id: 'proactive', label: 'Proactive', tip: 'Develops your board: creatures, equipment, engines, finishers.' },
  { id: 'reactive', label: 'Reactive', tip: 'Answers: removal, counters, protection, wipes. Held up rather than played on curve.' },
  { id: 'ramp', label: 'Ramp', tip: 'Mana rocks, dorks, land search, rituals, Treasure.' },
  { id: 'draw', label: 'Draw', tip: 'Card draw, card selection and tutors.' },
];
const ROLE_LABEL = { proactive: 'Proactive', wincon: 'Finisher', reactive: 'Reactive', wipe: 'Board wipe', ramp: 'Ramp', draw: 'Card draw', tutor: 'Tutor' };
const ROLE_ORDER = ['proactive', 'wincon', 'reactive', 'wipe', 'ramp', 'draw', 'tutor'];

/** renderCurve(body, {editor, name(), format(), runTests()}) -> cleanup */
export function renderCurve(body, ctx) {
  let alive = true, seq = 0, role = null, data = null;
  const ed = ctx.editor;

  let waiting = 0;   // the server said its cards are still loading (1), plus the answers missed since
  async function load() {
    const my = ++seq;
    if (!ed.text().trim()) { body.innerHTML = `<div class="empty">${icon('decks', 'lg')}<h3>No deck yet</h3><p>Paste a list on the left to see its real curve.</p></div>`; return; }
    body.innerHTML = `<div class="row small dim"><span class="spinner"></span> Working out the real curve…</div>`;
    let r;
    try {
      r = await post('/api/curve', { text: ed.text(), commanders: ed.commanders || [], name: ctx.name(), format: ctx.format() });
    } catch (e) { r = { ok: false, error: e.message, missed: waiting > 0 && waiting < 5 }; }   // 0.3.3: lost while the cards were loading: ask again
    if (!alive || my !== seq) return;
    if (!r || r.ok === false) {
      body.innerHTML = `<div class="notice ${r && r.loading ? '' : 'bad'}">${icon(r && r.loading ? 'info' : 'warn')}<div>${esc((r && r.error) || 'No answer from the server.')}</div></div>`;
      if (r && r.loading) { waiting = 1; setTimeout(() => alive && my === seq && load(), 3000); }
      else if (r && r.missed) setTimeout(() => alive && my === seq && load(), askAgainIn(waiting++));
      else waiting = 0;
      return;
    }
    waiting = 0;
    data = r;
    draw();
  }

  function draw() {
    const r = data, s = r.summary || {};
    const counts = {};
    for (const c of r.cards || []) if (!c.commander && c.role !== 'land') counts[c.role] = (counts[c.role] || 0) + (c.count || 1);
    const m = (r.measured && r.measured.test) || { games: 0 };
    const prac = (r.measured && r.measured.practice) || { games: 0 };
    // 2-4 lines: the turn-2 line, the biggest "plays more like" card, then role-count lines (vs the precons), then the rest
    const all = r.advice || [];
    const pick = [all[0], all.find(a => / plays more like an? /.test(a)), ...all.slice(1).filter(a => /bundled precons/.test(a)), ...all.slice(1)];
    const advice = [...new Set(pick.filter(Boolean))].slice(0, 4);
    // R17 lab: the tiles already show the measured numbers; keep only the advice lines that add something (the precon
    // comparison, "only N games", the commander turn, the practice line)
    const mAdvice = (r.measuredAdvice || []).filter(a => !(/^(On turns 1–6 you spent|You used|First proactive play)/.test(a) && !/bundled precons/.test(a)) && !/ sat in hand .* turns on average/.test(a));
    const leftOut = r.leftOut || [];   // 0.3.3 (lab audit): unrecognized lines were left out without a word
    body.innerHTML = `
      <div class="rc">
        ${leftOut.length ? `<div class="notice warn" style="margin-bottom:10px">${icon('warn')}<div>Not counted: ${leftOut.length} line${leftOut.length === 1 ? '' : 's'} the game does not recognise (${leftOut.slice(0, 5).map(n => esc(n)).join(', ')}${leftOut.length > 5 ? '…' : ''}). Every number here leaves ${leftOut.length === 1 ? 'it' : 'them'} out.</div></div>` : ''}
        <div class="rc-head">
          <p class="dim small" style="margin:0">What each card really costs to do its thing (an equipment's cast plus its equip, X spells at a useful X, kicker when cheap) and what it does once it's out. <b class="rc-est">Estimated</b> from Forge's card scripts.</p>
          <div class="rc-chips">
            <span class="rc-chip" title="Average mana value of your nonland cards, commander excluded">Avg cost on paper <b>${fmt(s.avgPrinted)}</b></span>
            <span class="rc-chip gold" title="The same average with the effective costs">Avg cost as it plays <b>${fmt(s.avgEffective)}</b></span>
            <span class="rc-chip" title="Proactive cards (creatures, equipment, engines, finishers) with an effective cost of 2 or less">Proactive cards at ≤2 mana <b>${s.proactiveBy2 ?? '–'}</b></span>
          </div>
        </div>
        <div class="rc-main">
          <section class="rc-chart" aria-label="Printed and effective curve">
            <div class="row between"><h3>Printed vs effective curve</h3><div class="rc-legend">${GROUPS.map(g => `<span title="${esc(g.tip)}"><i class="sw ${g.id}"></i>${g.label}</span>`).join('')}<span title="Modal double-faced cards that will mostly be played as lands"><i class="sw mdfc"></i>Land face</span></div></div>
            ${chartSvg(r.printed || [], r.effective || [])}
            <p class="tiny dim" style="margin:4px 0 0">Each pair: left (faded) = printed mana value, right = effective cost.${(r.cards || []).some(c => c.commander) ? ' Commander excluded.' : ''}</p>
          </section>
          <section class="rc-roles" aria-label="Roles">
            <h3>Roles</h3>
            <div class="rc-role-list">${ROLE_ORDER.filter(k => counts[k]).map(k => `<button type="button" class="rc-role${role === k ? ' on' : ''}" data-role="${k}" aria-pressed="${role === k}"><i class="sw ${groupOf(k)}"></i>${ROLE_LABEL[k]}<b>${counts[k]}</b></button>`).join('')}</div>
            <div class="rc-cards" id="rcCards">${role ? roleCards(role) : `<p class="tiny dim">${document.documentElement.classList.contains('touch') ? 'Tap a role to see its cards and why (tap a name for the card).' : 'Click a role to see its cards and why (hover a name for the card).'}</p>`}</div>
          </section>
        </div>
        <div class="rc-bottom">
          <section class="rc-measured" aria-label="Measured in games">
            <div class="row between rc-h"><h3>In real games</h3><button type="button" class="btn sm" id="rcRun">${icon('flask', 'sm')} Run 50 quick test games</button></div>
            ${m.games ? measuredHtml(m, r.measured.olderList) : `<p class="small dim">No test games with this list yet. The quick test has Forge's AI play this deck against ${ctx.format() === 'commander' ? '3 random precons' : 'a random precon'}, 50 times (about 8 rounds each), and records your first proactive play, how much of the mana you had you spent on turns 1–6, and the cards that sat in your hand.</p>`}
            ${!m.games && prac.games ? `<p class="small dim">${prac.games} practice game${prac.games === 1 ? '' : 's'} recorded${prac.manaUse && prac.manaUse.pct != null ? `: on turns 1–6 you spent ${fmt(prac.manaUse.pct)}% of the mana you had available` : ''}.</p>` : ''}
          </section>
          <section class="rc-advice" aria-label="Advice">
            <h3>What this means</h3>
            <ul>${advice.map(a => `<li>${esc(a)}</li>`).join('')}</ul>
            ${mAdvice.length && m.games ? `<div class="rc-sub">From the test games</div><ul class="rc-madvice">${mAdvice.map(a => `<li>${esc(a)}</li>`).join('')}</ul>` : ''}
          </section>
        </div>
      </div>`;
    body.querySelectorAll('[data-role]').forEach(b => b.onclick = () => { role = role === b.dataset.role ? null : b.dataset.role; draw(); });
    body.querySelector('#rcRun').onclick = runQuick;
  }

  function roleCards(k) {
    const list = (data.cards || []).filter(c => c.role === k && !c.commander).sort((a, b) => a.effective - b.effective || a.name.localeCompare(b.name));
    return `<ul>${list.map(c => `<li>${cardName(c.name)}${c.count > 1 ? ` <span class="dim">×${c.count}</span>` : ''} <span class="rc-cost${c.effective !== c.printed ? ' moved' : ''}" title="printed ${c.printed}, plays like ${c.effective}">${c.printed}${c.effective !== c.printed ? ' → ' + c.effective : ''}</span><div class="tiny dim">${esc(c.reason)}${(c.notes || []).length ? ' · ' + esc(c.notes.join('; ')) : ''}</div></li>`).join('')}</ul>`;
  }

  async function runQuick() {
    const btn = body.querySelector('#rcRun');
    const r = ed.ok() ? ed.result : await ed.check();
    if (!r || !r.ok) { toast(ed.whyNot('Fix the problems in the list first (left side).'), 'warn'); return; }
    btn.disabled = true;
    try {
      const res = await api.run({
        deck: ed.payload(ctx.name()), format: ctx.format(),
        opponents: ctx.format() === 'commander' ? ['random', 'random', 'random'] : ['random'],
        games: 50, threads: 2, maxRounds: 8, maxMinutes: 2, seed: 1, earlyEnd: true, concede: true, aiThinkSeconds: 1, strongAi: false, quiet: true,
        source: 'curve',   // R18 lab: early-turn data, not a win rate; Test vs AI says whose run this was
      });
      if (res && res.error) throw new Error(res.error);
      toast('50 quick test games started. The Real curve tab shows them when they finish.', 'good');
      ctx.runTests && ctx.runTests();
    } catch (e) { toast(e.message, 'bad'); btn.disabled = false; }
  }

  load();
  return () => { alive = false; };
}

const groupOf = role => ({ wincon: 'proactive', wipe: 'reactive', tutor: 'draw' }[role] || role);
const fmt = v => v == null ? '–' : (Math.round(v * 10) / 10).toString();

function measuredHtml(m, older) {
  const fp = m.firstProactive || {}, mu = m.manaUse || {}, stuck = (m.stuck || []).slice(0, 3);
  const turns = (mu.byTurn || []).slice(0, 6);
  const maxA = Math.max(1, ...turns.map(t => Math.max(t.avail || 0, t.spent || 0)));
  return `
    <p class="tiny dim" style="margin:0 0 8px">Based on ${m.games} test game${m.games === 1 ? '' : 's'} vs the AI${older ? ' with an older version of this list' : ''}.</p>
    <div class="rc-mrow">
      <div class="stat" title="Proactive = a creature, equipment, engine or finisher (not ramp, card draw or answers)"><div class="k">First proactive play</div><div class="v">${fp.avg != null ? 'turn ' + fmt(fp.avg) : '–'}</div><div class="tiny dim">on average${fp.pctByTurn3 != null ? ` · by turn 3 in ${fmt(fp.pctByTurn3)}% of games` : ''}</div></div>
      <div class="stat" title="Of all the mana you could have made on your turns 1–6, the share you spent (average over the games)"><div class="k">Mana spent, turns 1–6</div><div class="v">${mu.pct != null ? fmt(mu.pct) + '%' : '–'}</div><div class="tiny dim">of the mana you had available</div>
        <div class="rc-mana" aria-label="Mana available and spent per turn">${turns.map(t => `<span title="Turn ${t.turn}: ${fmt(t.avail)} available, ${fmt(t.spent)} spent (average)"><i class="a" style="height:${Math.round(46 * (t.avail || 0) / maxA)}px"></i><i class="s" style="height:${Math.round(46 * Math.min(t.spent || 0, maxA) / maxA)}px"></i><em>${t.turn}</em></span>`).join('')}<span class="rc-mkey tiny dim"><i class="a"></i>available <i class="s"></i>spent</span></div></div>
    </div>
    ${stuck.length ? `<table class="rc-stuck"><thead><tr><th title="Cards drawn by your turn 3">Stuck in hand longest <span class="dim">(drawn by turn 3)</span></th><th class="num">Turns held</th><th class="num">Never cast</th></tr></thead>
      <tbody>${stuck.map(s => `<tr><td>${cardName(s.card)}</td><td class="num" title="Average turns in hand">${fmt(s.avgHeld)}</td><td class="num" title="Share of those games in which it was never cast">${s.pctNever ? fmt(s.pctNever) + '% of games' : '–'}</td></tr>`).join('')}</tbody></table>` : ''}`;   // R17 lab: plain wording, lined up
}

/** Original SVG: per mana value a faded printed bar and a solid effective bar, both stacked by group. */
function chartSvg(printed, effective) {
  // R23 shell: a phone held upright draws this ~300 px wide; at 560 units its numbers shrank to ~6 px, so it gets a narrower drawing
  const W = document.documentElement.classList.contains('phone') && innerWidth < 600 ? 340 : 560, H = 218, padL = 26, padB = 22, padT = 16;   // R17 lab: room for the tallest bar's total (it was cut off)
  const n = Math.max(printed.length, effective.length) || 8;
  const max = Math.max(1, ...printed.map(b => b.total || 0), ...effective.map(b => b.total || 0));
  const step = Math.max(2, Math.ceil(max / 4));
  const top = step * Math.ceil(max / step);
  const slot = (W - padL) / n, bw = Math.min(26, slot * 0.36);
  const y = v => padT + (H - padT - padB) * (1 - v / top);
  let out = '';
  for (let v = 0; v <= top; v += step) out += `<line x1="${padL}" x2="${W}" y1="${y(v)}" y2="${y(v)}" class="grid"/><text x="${padL - 6}" y="${y(v) + 4}" class="ax" text-anchor="end">${v}</text>`;
  const stack = (b, x, faded, label) => {
    if (!b) return '';
    let acc = 0, s = '';
    const parts = [...GROUPS.map(g => [g.id, b[g.id] || 0]), ['mdfc', b.mdfc || 0]];
    for (const [id, v] of parts) {
      if (!v) continue;
      s += `<rect x="${x}" y="${y(acc + v)}" width="${bw}" height="${Math.max(0, y(acc) - y(acc + v))}" class="b ${id}${faded ? ' faded' : ''}"><title>${label} ${b.mv}: ${v} ${id === 'mdfc' ? 'land-face card' : id}${v === 1 ? '' : 's'}</title></rect>`;
      acc += v;
    }
    if (acc) s += `<text x="${x + bw / 2}" y="${y(acc) - 3}" class="tot${faded ? ' faded' : ''}" text-anchor="middle">${acc}</text>`;
    return s;
  };
  for (let i = 0; i < n; i++) {
    const cx = padL + slot * i + slot / 2;
    out += stack(printed[i], cx - bw - 1, true, 'Printed');
    out += stack(effective[i], cx + 1, false, 'Effective');
    out += `<text x="${cx}" y="${H - 6}" class="ax" text-anchor="middle">${esc((printed[i] || effective[i] || {}).mv ?? i)}</text>`;
  }
  return `<svg class="rc-svg" viewBox="0 0 ${W} ${H}" role="img" aria-label="Printed and effective mana curve, stacked by role">${out}</svg>`;
}
