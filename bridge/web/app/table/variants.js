// R10 formats: the table's variant layer. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
// Planechase: the current plane as a wide card at the top centre (hover = preview, click = details) and the planar die
// button ({cost} = rolls already taken this turn). Archenemy: who the Archenemy is, the ongoing schemes and the scheme
// just set in motion. Team battle (Two-Headed Giant): the teams with their shared life, shown once per team, and an
// "Ally" badge on the teammate's tab and board. Everything comes from state.variant (docs/PROTOCOL.md, "variant");
// Forge runs the rules, the die is Forge's own "Planar Dice" special action offered in the priority decision.
import { el, esc } from './util.js';

const DIE_SVG = '<svg class="tw-ic" viewBox="0 0 24 24" aria-hidden="true"><rect x="4" y="4" width="16" height="16" rx="3"/><circle cx="9" cy="9" r="1.3"/><circle cx="15" cy="15" r="1.3"/><circle cx="15" cy="9" r="1.3"/><circle cx="9" cy="15" r="1.3"/></svg>';
const SCHEME_SVG = '<svg class="tw-ic" viewBox="0 0 24 24" aria-hidden="true"><path d="M12 3l2.5 5.5L20 9l-4 4 1 6-5-3-5 3 1-6-4-4 5.5-.5z"/></svg>';
const TEAM_SVG = '<svg class="tw-ic" viewBox="0 0 24 24" aria-hidden="true"><circle cx="8" cy="8" r="3"/><circle cx="16" cy="8" r="3"/><path d="M3 20c0-3 2.5-5 5-5s5 2 5 5M11 20c0-3 2.5-5 5-5s5 2 5 5"/></svg>';
const ROLL_WORD = { Chaos: 'CHAOS', Planeswalk: 'PLANESWALK', Blank: 'blank' };

export function createVariants(ctx, root) {
  // own stylesheet, loaded once per document (like table.css)
  const href = new URL('./variants.css', import.meta.url).href;
  if (!document.querySelector('link[data-tw-variants]')) {
    const l = Object.assign(document.createElement('link'), { rel: 'stylesheet', href });
    l.setAttribute('data-tw-variants', '');
    // R15 table-visual: a strip measured before this sheet loaded (unstyled, thousands of px tall) pushed your whole
    // battlefield off the screen until the next plane / scheme change: measure again once it has loaded
    l.addEventListener('load', () => { if (!bar.hidden) reserve(); }, { once: true });
    document.head.append(l);
  }
  const bar = el('div', 'tw-variants');
  bar.hidden = true;
  bar.setAttribute('role', 'region');
  bar.setAttribute('aria-label', 'Format: planes, schemes and teams');
  (root.querySelector('.tw-mid') || root).append(bar);
  let lastSig = '', collapsed = false;
  // a decision can arrive without a new state: follow whether the die may be rolled now (cheap check, twice a second)
  let dieWas = '';
  const poll = setInterval(() => {
    if (!root.isConnected) { clearInterval(poll); return; }
    const od = dieOption(), now = od ? (od.affordable === false ? 'no' : 'yes') : '';
    if (now !== dieWas) { dieWas = now; if (ctx.state && ctx.state.variant) render(ctx.state); }
  }, 500);

  /** The Planar Dice option of the open priority decision (Forge's special action), or null. */
  function dieOption() {
    const d = ctx.decision;
    if (!d || d.kind !== 'priority') return null;
    // every player has a "Planar Dice" effect in the command zone (Forge lets any of them be used); prefer your own
    const dice = (d.options || []).filter(o => (o.card && o.card.name === 'Planar Dice') || /Planar Dice|^Roll the planar die\b/i.test(o.label || ''));
    // 0.3.3: the label was "Activate Planar Dice (You, #598): ..." and is now "Roll the planar die ({1})", without a name: the
    // server lists only your own, so what is left once another player's named die is out is yours
    const others = (ctx.state?.players || []).filter(p => p.name !== ctx.me).map(p => `(${p.name},`);
    return dice.find(o => (o.label || '').includes(`(${ctx.me},`)) || dice.find(o => !others.some(n => (o.label || '').includes(n))) || null;
  }

  function roll() {
    const o = dieOption();
    if (!o) { ctx.toast('You can roll the planar die in your main phase, with an empty stack, when the game asks you to play.'); return; }
    if (o.affordable === false) return;
    ctx.pickOption(o.id, o.card ? o.card.id : undefined);
  }

  function cardBox(c, cls) {
    const wrap = el('div', 'tw-vcard ' + (cls || ''));
    const e = ctx.cards.copy(c);   // hover preview, like any card
    e.addEventListener('click', ev => { if (ctx.phone?.active) return; ev.stopPropagation(); ctx.inspect?.openPin(c); });   // 0.3.3 (hunt): only a right-click opened its details
    wrap.append(e);
    return wrap;
  }

  let collapseChecked = false, collapseTries = 0;
  function render(s) {
    const v = s && s.variant;
    decorate(s, v);
    // R29 (M9): on a phone the panel starts folded (it covered your chip, commander and hand); ▾ opens it
    if (!collapseChecked && v && (v.planechase || v.archenemyGame || v.teams)) {
      if (root.classList.contains('tw-p2')) { collapseChecked = true; collapsed = true; }
      else if (++collapseTries > 4) collapseChecked = true;   // (the phone classes come with the first layout)
    }
    if (!v || (!v.planechase && !v.archenemyGame && !v.teams)) { if (!bar.hidden) { bar.hidden = true; reserve(); } lastSig = ''; return; }
    const die = dieOption();
    const sig = JSON.stringify([v.planes?.map(p => p.id), v.planarController, v.dieRollsThisTurn, v.lastRoll, v.archenemy,
      v.ongoingSchemes?.map(c => c.id), v.schemesInMotion?.map(c => c.id), v.lastScheme, v.schemeDeckSize, v.teams, !!die, collapsed, s.turn, ctx.me]);
    bar.hidden = false;
    if (sig === lastSig) return;
    lastSig = sig;
    bar.innerHTML = '';
    bar.classList.toggle('tw-vcollapsed', collapsed);
    const tog = el('button', 'tw-vtoggle', collapsed ? '▾' : '▴');
    tog.title = collapsed ? 'Show planes, schemes and teams' : 'Make this smaller';
    tog.setAttribute('aria-label', tog.title);
    tog.onclick = ev => { ev.stopPropagation(); collapsed = !collapsed; lastSig = ''; render(ctx.state); };
    bar.append(tog);
    if (v.planechase) bar.append(planeSection(v, s, die));
    if (v.archenemyGame) bar.append(schemeSection(v, s));
    if (v.teams && v.sharedLife) bar.append(teamSection(v, s));
    reserve();
  }

  /** Keep the strip off your cards: your battlefield starts below it (the table fits the rows into what is left). */
  function reserve() {
    // R15 table-visual: on a short window (1280x720, 1366x768, 2000x790) the strip (95-200 px) took nearly all of the
    // centre's height and left your battlefield 4-24 px tall. When it would take more than a third of that height it
    // sits at the left edge instead and your battlefield gives up width (it has plenty), not height.
    const mid = root.querySelector('.tw-mid');
    bar.classList.remove('tw-vside');
    let h = bar.hidden ? 0 : bar.offsetHeight + 8, w = 0;
    if (h && mid && h > mid.clientHeight * 0.34) { bar.classList.add('tw-vside'); w = bar.offsetWidth + 8; h = 0; }
    root.classList.toggle('tw-has-vbar', h > 0);
    root.classList.toggle('tw-has-vside', w > 0);
    root.style.setProperty('--tw-vbar-h', h + 'px');
    root.style.setProperty('--tw-vbar-w', w + 'px');
  }

  function planeSection(v, s, die) {
    const sec = el('section', 'tw-vsec tw-vplanes');
    const who = v.planarController === ctx.me ? 'you' : v.planarController;
    const head = el('div', 'tw-vhead', `<b>Plane</b>${who ? `<small>planar controller: ${esc(who)}</small>` : ''}`);
    sec.append(head);
    const row = el('div', 'tw-vrow');
    for (const p of v.planes || []) row.append(cardBox(p, 'tw-vplane'));
    if (!(v.planes || []).length) row.append(el('div', 'tw-vnone', 'No plane yet'));
    sec.append(row);
    if (!collapsed) {
      const cost = v.dieCost || 0;
      const btn = el('button', 'tw-vdie', `${DIE_SVG}<span>Roll planar die</span><em>${cost ? `{${cost}}` : 'free'}</em>`);
      const poor = !!die && die.affordable === false;   // 0.3.3 (hunt): it could be pressed without the mana for it
      btn.disabled = !die || poor;
      btn.title = poor ? `Needs {${cost}}: you don't have the mana.` : die ? `Roll the planar die (costs {${cost}}: the number of times you rolled this turn). Chaos = the plane's chaos ability; Planeswalk = move to the next plane.`
        : v.canRollNow ? 'Roll in your main phase with an empty stack, when it is your move.' : 'You can roll on your own turn.';
      btn.onclick = ev => { ev.stopPropagation(); roll(); };
      sec.append(btn);
      const lr = v.lastRoll;
      if (lr) sec.append(el('div', 'tw-vlast tw-vroll-' + esc(lr.result), `${esc(lr.player === ctx.me ? 'You' : lr.player || '?')} rolled <b>${esc(ROLL_WORD[lr.result] || lr.result)}</b>${lr.turn !== s.turn ? ` <small>(turn ${lr.turn})</small>` : ''}`));
    }
    return sec;
  }

  function schemeSection(v, s) {
    const sec = el('section', 'tw-vsec tw-vschemes');
    const ae = v.archenemy;
    sec.append(el('div', 'tw-vhead', `${SCHEME_SVG}<b>Archenemy: ${esc(ae === ctx.me ? 'You' : ae || '?')}</b>${v.schemeDeckSize != null ? `<small>scheme deck: ${v.schemeDeckSize}</small>` : ''}`));
    const row = el('div', 'tw-vrow');
    const fresh = v.lastScheme || null;   // the latest scheme stays shown until the next one (pulses on its own turn)
    const isNew = !!fresh && fresh.turn === s.turn;
    const inMotion = [...(v.schemesInMotion || []), ...(v.ongoingSchemes || [])];
    for (const c of v.schemesInMotion || []) row.append(labelled(cardBox(c, 'tw-vscheme' + (fresh && fresh.id === c.id ? ' tw-vfresh' : '')), 'Set in motion'));
    for (const c of v.ongoingSchemes || []) row.append(labelled(cardBox(c, 'tw-vscheme tw-vongoing' + (fresh && fresh.id === c.id ? ' tw-vfresh' : '')), 'Ongoing'));
    if (fresh && !inMotion.some(c => c.id === fresh.id)) {   // a one-shot scheme: it already went back under the scheme deck
      row.append(fresh.card ? labelled(cardBox(fresh.card, 'tw-vscheme' + (isNew ? ' tw-vfresh' : '')), isNew ? 'Just set in motion' : 'Last set in motion, turn ' + fresh.turn) : el('div', 'tw-vnone', `Last set in motion: <b>${esc(fresh.name)}</b>`));
    }
    if (!row.children.length) row.append(el('div', 'tw-vnone', 'No scheme in motion yet'));
    sec.append(row);
    return sec;
  }

  function labelled(box, text) {
    box.append(el('small', 'tw-vlabel', esc(text)));
    return box;
  }

  function teamSection(v) {
    const sec = el('section', 'tw-vsec tw-vteams');
    sec.append(el('div', 'tw-vhead', `${TEAM_SVG}<b>Teams</b><small>shared life</small>`));
    for (const t of v.teams || []) {
      const names = t.players.map(n => (n === ctx.me ? 'You' : n)).join(' + ');
      sec.append(el('div', `tw-vteam ${t.yours ? 'tw-vteam-mine' : 'tw-vteam-them'}${t.out ? ' tw-vteam-out' : ''}`,
        `<span>${t.yours ? 'Your team' : 'Rivals'}: ${esc(names)}</span><b title="Shared team life">${t.life ?? '?'}</b>${t.poison ? `<small title="Shared poison counters">☠${t.poison}</small>` : ''}`));
    }
    return sec;
  }

  /** Ally badges and team colours on opponents' tabs and boards; one life number per team (the others say "shared"). */
  function decorate(s, v) {
    const allies = new Set((v && v.allies) || []);
    const shared = !!(v && v.sharedLife);
    const teamOf = new Map();
    for (const t of (v && v.teams) || []) for (const n of t.players) teamOf.set(n, t);
    root.classList.toggle('tw-has-teams', teamOf.size > 0);
    root.querySelectorAll('.tw-otab[data-name], .tw-opp[data-name]').forEach(e => {
      const name = e.dataset.name;
      const ally = allies.has(name);
      e.classList.toggle('tw-vally', ally);
      e.classList.toggle('tw-vrival', teamOf.size > 0 && !ally);
      const t = teamOf.get(name);
      // shared life: the first of the team's members shown here carries the number (you carry your own team's)
      const dup = shared && t && (t.yours || t.players.filter(n => n !== ctx.me)[0] !== name);
      e.classList.toggle('tw-vshared', !!dup);
      const host = e.querySelector('.tw-otab-id b, .tw-opp-name');
      let b = host && host.parentNode.querySelector(':scope > .tw-vbadge');
      if (ally && host && !b) {
        b = el('span', 'tw-vbadge', 'Ally');
        b.title = shared ? 'Your teammate: you share a life total and take turns together' : 'On your team';
        host.after(b);
      } else if (!ally && b) b.remove();
      const life = e.querySelector('.tw-otab-life, .tw-life');
      // 2026-12-18 (QA): an opponent tab's life labels itself at once (table.js data-tip); no slow "Life" tooltip on top
      if (life) { if (dup) life.title = `Shared team life (${t.players.join(' + ')})`; else if (life.classList.contains('tw-otab-life')) life.removeAttribute('title'); else life.title = 'Life'; }
    });
    const me = root.querySelector('.tw-me');
    if (me) me.classList.toggle('tw-vteam-me', teamOf.size > 0);
  }

  /** The ticker caption for the variant events (table.js caption()). */
  function captionHtml(u, capP, capC) {
    const you = u.player != null && u.player === ctx.me;   // R15 live-modes: "You roll" / "You set" (was "You rolls")
    if (u.event === 'PlanarDie') return `${capP(u.player || '?')} ${you ? 'roll' : 'rolls'} the planar die: <b class="tw-vroll-${esc(u.result)}">${esc(ROLL_WORD[u.result] || u.result)}</b>`;
    if (u.event === 'Planeswalk') return `Planeswalk <i class="tw-tk-arrow">→</i> ${capC(u.name || 'a new plane')}`;
    if (u.event === 'SchemeSetInMotion') return `${capP(u.player || '?')} ${you ? 'set' : 'sets'} a scheme in motion: ${capC(u.name || 'a scheme')}${u.ongoing ? ' (ongoing)' : ''}`;
    return null;
  }

  // R15 table-visual: table.js calls refit() when its stylesheet has loaded and when the window changes size (top strip or side strip)
  return { render, captionHtml, roll, refit: () => {
    // R29 (M9): the phone classes arrive with the first layout: a panel drawn before them folds now
    if (!collapseChecked && !bar.hidden && root.classList.contains('tw-p2')) { collapseChecked = true; collapsed = true; lastSig = ''; render(ctx.state); return; }
    if (!bar.hidden) reserve();
  } };
}
