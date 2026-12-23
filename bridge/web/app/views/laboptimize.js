// Proliferate: Deck Lab "Optimize" tab. R11 phase 1 (rings, cuts, needs, deck intro); R12 the full optimizer:
// scores relative to a PLAY STYLE the user picks (default: the deck's own plan), goal chips (style, bracket, budget),
// ONE plan for that goal (cards out / in, what each does, the ring it helps, synergy, price, why), the projected rings,
// bracket and cost, a side-by-side preview, before/after test games and "save as a new deck version" (never
// overwrites). Progressive disclosure: summary first, details collapsed. Data: POST /api/curve/optimize (summary) and
// /api/curve/optimize/plan|prices (Optimizer.java, OptimizerPlan.java; formulas in those files and docs/APP-API.md).
// Everything is estimated. R13: with "Online deck insights" on (Settings / the Lab's one-time notice), opening the tab
// loads the deck's value (Scryfall), combos and a second-opinion bracket (Commander Spellbook) automatically, through
// common/insights.js (POST /api/curve/optimize/insights); off = no lookups, saved data only ("Offline estimate").
// Links open in the browser. GPL-3.0-or-later.
// R23 shell: the ring and plan hints say "Tap" instead of "Click" on a touch screen (html.touch).
import { esc, icon, cardName, toast, dialog, promptDialog } from '../common/ui.js';
import { api, post, askAgainIn } from '../common/api.js';
import { readJson, writeJson } from '../common/store.js';
import { insights, insightsOn, setInsights, buyLink, valueText, STORES } from '../common/insights.js';   // R13 online deck insights

const STYLE_ID = 'op-style-r12';
const CSS = `
.op { display: flex; flex-direction: column; gap: 12px; }
.op-est { color: var(--accent); font-weight: 600; }
.op-sum { display: grid; grid-template-columns: minmax(180px, 230px) minmax(0, 1fr); gap: 14px; align-items: center; background: #101a31; border: 1px solid rgba(244, 184, 96, .25); border-radius: var(--radius-sm); padding: 10px 14px; }
.op-sum .k { font-size: 11px; text-transform: uppercase; letter-spacing: .05em; color: var(--ink-dim); }
.op-sum .v { font-size: 15px; font-weight: 650; margin-bottom: 6px; }
.op-rings { display: grid; grid-template-columns: repeat(8, minmax(0, 1fr)); gap: 6px; }
@media (max-width: 1350px) { .op-rings { grid-template-columns: repeat(4, minmax(0, 1fr)); } }
.op-ring { background: transparent; border: 1px solid transparent; border-radius: var(--radius-sm); padding: 4px 2px; text-align: center; cursor: pointer; color: var(--ink); font: inherit; }
.op-ring:hover, .op-ring.on { border-color: rgba(244, 184, 96, .55); background: #17233f; }
.op-ring svg { width: 58px; height: 58px; display: block; margin: 0 auto 2px; }
.op-ring .lbl { font-size: 11.5px; font-weight: 600; line-height: 1.15; }
.op-ring .wd { font-size: 10.5px; }
.op .wd.low { color: #ff8a80; } .op .wd.ok { color: #f6b75a; } .op .wd.strong { color: #5fd49a; } .op .wd.na { color: var(--ink-dim); }
.op-goals { display: flex; flex-wrap: wrap; gap: 6px 14px; align-items: center; }
.op-goals .grp { display: flex; flex-wrap: wrap; gap: 5px; align-items: center; }
.op-goals .gl { font-size: 11px; text-transform: uppercase; letter-spacing: .05em; color: var(--ink-dim); margin-right: 2px; }
.op-chip { font: inherit; font-size: 12.5px; color: var(--ink); background: rgba(255,255,255,.04); border: 1px solid var(--line); border-radius: 999px; padding: 3px 11px; cursor: pointer; }
.op-chip:hover { border-color: rgba(244, 184, 96, .6); }
.op-chip.on { background: #f4b860; color: #1b1204; border-color: #f4b860; font-weight: 650; }
.op-chip:disabled { opacity: .55; cursor: default; }
.op-chip .cur { font-size: 10px; opacity: .8; margin-left: 4px; }
.op-goals select, .op-goals input[type=number] { font: inherit; font-size: 12.5px; background: #121a2e; color: var(--ink); border: 1px solid var(--line); border-radius: 999px; padding: 3px 8px; }
.op-goals input[type=number] { width: 84px; }
.op-panel { border: 1px solid var(--line); border-radius: var(--radius-sm); padding: 12px 14px; background: rgba(255, 255, 255, .025); min-width: 0; }
.op-panel h3 { margin: 0 0 8px; font-size: 15px; }
.op-plan { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1fr) minmax(230px, .72fr); gap: 14px; align-items: start; }
@media (max-width: 1350px) { .op-plan { grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); } .op-proj { grid-column: 1 / -1; } }
.op-col h4 { margin: 0 0 6px; font-size: 12px; text-transform: uppercase; letter-spacing: .05em; }
.op-col h4.out { color: #ff9a8f; } .op-col h4.in { color: #6fdca6; }
.op-card { border-top: 1px solid var(--line); padding: 5px 0; }
.op-col h4 + .op-card { border-top: 0; }
.op-card > summary { list-style: none; cursor: pointer; display: flex; gap: 8px; align-items: center; min-height: 24px; }
.op-card > summary::-webkit-details-marker { display: none; }
.op-card .nm { flex: 1; min-width: 0; font-weight: 600; font-size: 13px; }
.op-card .pr { font-size: 12px; color: var(--ink-dim); white-space: nowrap; font-variant-numeric: tabular-nums; }
.op-col.in .op-card .pr { min-width: 78px; text-align: right; }   /* R17 lab: prices and Buy links line up */
.op-card .more { font-size: 12px; margin: 4px 0 2px; padding-left: 8px; border-left: 2px solid rgba(244, 184, 96, .35); }
.op-gain { font-size: 10.5px; border-radius: 999px; padding: 0 6px; white-space: nowrap; }
.op-gain.up { color: #5fd49a; border: 1px solid rgba(95, 212, 154, .45); } .op-gain.down { color: #ff9a8f; border: 1px solid rgba(255, 138, 128, .4); }
.op-gc { font-size: 10px; color: var(--accent); border: 1px solid rgba(244, 184, 96, .5); border-radius: 4px; padding: 0 4px; }
.op-proj .row2 { max-width: 400px; display: grid; grid-template-columns: minmax(0, 1fr) auto auto auto auto; gap: 3px 8px; font-size: 12.5px; align-items: baseline; font-variant-numeric: tabular-nums; }
.op-proj .row2 .num { text-align: right; min-width: 22px; }
.op-proj .row2 .hd { font-size: 10.5px; text-transform: uppercase; letter-spacing: .05em; color: var(--ink-dim); }
.op-proj .arrow { color: var(--ink-dim); }
/* R17 lab: the change shows direction (better green, worse red, same neutral); the score colour still shows the level */
.op-delta { font-size: 11px; font-weight: 650; border-radius: 999px; padding: 0 6px; text-align: center; min-width: 34px; }
.op-delta.up { color: #5fd49a; background: rgba(95, 212, 154, .12); } .op-delta.down { color: #ff9a8f; background: rgba(255, 138, 128, .12); } .op-delta.same { color: var(--ink-dim); font-weight: 400; }
.op-proj .key { margin: 6px 0 0; }
.op-proj-in { display: grid; gap: 10px 28px; }
.op-proj-side > :first-child { margin-top: 0 !important; }
.op-proj-side .op-actions .btn { flex: 1 1 auto; justify-content: center; }   /* R17 lab: the buttons fill their rows evenly */
.op-goals .gl { min-width: 56px; }   /* R17 lab: the chip rows start on the same line */
.op-proj .big { font-size: 20px; font-weight: 700; color: var(--accent); }
.op-actions { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 10px; }
.op-more > summary { cursor: pointer; font-weight: 600; font-size: 13.5px; }
.op-more[open] > summary { margin-bottom: 8px; }
.op-ladder { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: 8px; }
@media (max-width: 1350px) { .op-ladder { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
.op-step { border: 1px solid var(--line); border-radius: var(--radius-sm); padding: 8px 10px; font-size: 12.5px; }
.op-step.here { border-color: rgba(244, 184, 96, .6); background: #141f39; }
.op-step ul { margin: 6px 0 0; padding-left: 16px; } .op-step li { margin: 2px 0; }
.op-step-h { display: flex; flex-direction: column; align-items: flex-start; gap: 6px; margin-bottom: 6px; min-height: 52px; }   /* R17 lab: every step's header is the same shape */
.op-step ul.op-whys { margin-top: 8px; padding: 6px 0 0 16px; border-top: 1px solid var(--line); }
.op-intro dl { display: grid; grid-template-columns: auto 1fr; gap: 3px 10px; margin: 0 0 8px; font-size: 13px; }
.op-intro dt { color: var(--ink-dim); }
.op-cards ul { columns: 3 220px; margin: 0; padding-left: 18px; }
.op-needs ul { margin: 0; padding-left: 18px; } .op-needs li { margin: 2px 0; }
.op-diff { display: grid; grid-template-columns: 1fr 1fr; gap: 16px; max-height: calc(62vh / var(--a11y-zoom, 1)); overflow: auto; font-size: 13px; }
.op-diff ul { list-style: none; margin: 0; padding: 0; columns: 2 170px; }
.op-diff li.out { color: #ff9a8f; text-decoration: line-through; } .op-diff li.in { color: #6fdca6; font-weight: 600; }
.op-links { display: flex; flex-wrap: wrap; gap: 6px 14px; font-size: 12.5px; align-items: center; }
.op-test { font-size: 12.5px; margin-top: 8px; }
.op-ins { grid-column: 1 / -1; border-top: 1px solid var(--line); padding-top: 7px; font-size: 12.5px; }
.op-ins > summary { list-style: none; cursor: pointer; display: flex; flex-wrap: wrap; gap: 4px 14px; align-items: baseline; }
.op-ins > summary::-webkit-details-marker { display: none; }
.op-ins > summary .more { color: var(--accent); font-size: 11.5px; }
.op-ins .k2 { color: var(--ink-dim); font-size: 11px; text-transform: uppercase; letter-spacing: .05em; margin-right: 4px; }
.op-ins .cols { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); gap: 4px 18px; margin-top: 8px; }
.op-ins ul { margin: 2px 0 0; padding-left: 16px; } .op-ins li { margin: 2px 0; }
.op-ins .cred { margin-top: 6px; }
.op-buy { font-size: 11px; margin-left: 2px; white-space: nowrap; }
/* R15 lab-verify: a narrow tab (130% text, small windows) drew the rings on top of each other; it now stacks */
.op { container: oppanel / inline-size; }
.op-sum > div:nth-child(2) { container: oprings / inline-size; min-width: 0; }
@container oprings (max-width: 600px) { .op-rings { grid-template-columns: repeat(4, minmax(0, 1fr)); } }
@container oppanel (max-width: 1000px) { .op-plan { grid-template-columns: minmax(0, 1fr) minmax(0, 1fr); } .op-proj { grid-column: 1 / -1; border-top: 1px solid var(--line); padding-top: 10px; } .op-ladder { grid-template-columns: repeat(2, minmax(0, 1fr)); } .op-proj-in { grid-template-columns: minmax(0, 340px) minmax(0, 1fr); } }
@container oppanel (max-width: 700px) { .op-plan { grid-template-columns: minmax(0, 1fr); } .op-plan > p, .op-proj { grid-column: auto !important; } .op-proj-in { grid-template-columns: minmax(0, 1fr); } }   /* R17 lab: OUT above IN, names never cut */
@container oppanel (max-width: 460px) { .op-sum { grid-template-columns: minmax(0, 1fr); } .op-ins .cols, .op-ladder, .op-proj-in { grid-template-columns: minmax(0, 1fr); } }
@container oppanel (max-width: 420px) { .op-plan { grid-template-columns: minmax(0, 1fr); } .op-plan > p, .op-proj { grid-column: auto !important; } }
@container oprings (max-width: 300px) { .op-rings { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
`;

const RING_IDS = ['draw', 'ramp', 'lands', 'interaction', 'wipes', 'protection', 'curve', 'synergy'];
const BUDGETS = [25, 50, 100];
const TEST_GAMES = 10;   // per side
// R13: the deck tester's own round cap (labtest.js). 8 rounds left every game at the cap; 14 still left 5 of 10 there
// (Firesong v6b, 2026-12-10: before 2 wins / 5 capped, after 1 win / 5 capped), so 25 like Test vs AI.
const TEST_ROUNDS = 25;
let lastGoal = { style: null, bracket: null, budget: null };   // remembered while the app runs
let liveTest = null;   // R15 lab-verify: the running before/after test {key, state, redraw}; it outlives the tab (see runTest)
let lastGoalFor = '';   // R14 lab: the commander(s) lastGoal was chosen for; another deck starts from its own plan and bracket

/** Colour of a 0-100 score: red (low) -> orange -> green (strong). */
function color(s) { return s == null ? '#7d879e' : s < 50 ? '#e05a4f' : s < 75 ? '#f0a24a' : '#4cc38a'; }
const money = v => v == null ? '–' : '$' + (Math.round(v * 100) / 100).toFixed(2);
const short = l => l === 'Removal / interaction' ? 'Interaction' : l;

function ringSvg(score) {
  const r = 24, c = 2 * Math.PI * r, v = score == null ? 0 : Math.max(0, Math.min(100, score));
  return `<svg viewBox="0 0 58 58" aria-hidden="true">
    <circle cx="29" cy="29" r="${r}" fill="none" stroke="rgba(255,255,255,.08)" stroke-width="6"/>
    <circle cx="29" cy="29" r="${r}" fill="none" stroke="${color(score)}" stroke-width="6" stroke-linecap="round"
      stroke-dasharray="${(c * v / 100).toFixed(1)} ${c.toFixed(1)}" transform="rotate(-90 29 29)"/>
    <text x="29" y="33.5" text-anchor="middle" font-size="13" font-weight="700" fill="#f4e3c1">${score == null ? '–' : v}</text></svg>`;
}

function edhrecSlug(name) {
  return String(name || '').split(' // ')[0].normalize('NFD').replace(/[̀-ͯ]/g, '').toLowerCase()
    .replace(/['’,.!:"]/g, '').replace(/&/g, 'and').replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '');
}

// R15 lab-verify: the same role names as the Real curve tab ("role: wipe" read like a code), and "an 8-drop". Also: the
// ladder says "Bracket 5 · <name>" (it read "cEDH · cEDH") and the plan's price date reads "10 Dec" like the summary.
// Brackets 2026-12 (Wizards' Dec 14 2026 update): Bracket 5 is "Unlimited" (old 4 Optimized and 5 cEDH merged), so the
// goal chips say 5, not cEDH; the names come from the server (BracketAnalyzer).
const BRACKET_NAME = { 1: 'Exhibition', 2: 'Battlecruiser', 3: 'Clash', 4: 'High-Power', 5: 'Unlimited' };
const ROLE_NAME = { proactive: 'Proactive', wincon: 'Finisher', reactive: 'Reactive', wipe: 'Board wipe', ramp: 'Ramp', draw: 'Card draw', tutor: 'Tutor', land: 'Land' };
const drop = n => `${/^(8|11|18)$/.test(String(n)) || /^8\d$/.test(String(n)) ? 'an' : 'a'} ${n}-drop`;

function shortRing(label) {
  return ({ 'Removal / interaction': 'interaction', 'Card draw': 'draw', 'Board wipes': 'wipes' })[label] || String(label || '').toLowerCase();
}

/** renderOptimize(body, {editor, name(), format()}) -> cleanup */
export function renderOptimize(body, ctx) {
  let alive = true, seq = 0, sel = null, sum = null, plan = null, planKey = '', planErr = null, planBusy = false, testState = null, allStyles = [];
  let ins = null, insBusy = false, pricedFor = '';   // R13: the insights answer; the plan key whose unpriced cards were asked for
  const ed = ctx.editor;
  const cmdKey = () => JSON.stringify(ed.commanders || []);
  if (cmdKey() !== lastGoalFor) lastGoal = { style: null, bracket: null, budget: lastGoal.budget };   // R14 lab: the budget is the player's, style and bracket are the deck's
  // fb-0066, fb-0074: the cards kept in this commander's decks, remembered on this computer (the newest 40 commanders)
  const allKept = () => { const v = readJson('stackwise.labKeep', {}); return v && typeof v === 'object' && !Array.isArray(v) ? v : {}; };
  // the commanders the list itself names count too (ed.commanders holds only picked ones); a deck without one goes by its name
  const keepKey = () => { const c = (ed.result && ed.result.commanders) || ed.commanders || []; return c.length ? JSON.stringify([...c].sort()) : 'deck:' + ctx.name(); };
  const goal = { ...lastGoal, keep: [].concat(allKept()[keepKey()] || []) };
  const saveKept = names => { const { [keepKey()]: _, ...rest } = allKept(); writeJson('stackwise.labKeep', Object.fromEntries([...Object.entries(rest), ...(names.length ? [[keepKey(), names]] : [])].slice(-40))); setGoal({ keep: names }); };
  if (!document.getElementById(STYLE_ID)) {
    const st = document.createElement('style');
    st.id = STYLE_ID;
    st.textContent = CSS;
    document.head.appendChild(st);
  }
  const deckBody = () => ({ text: ed.text(), commanders: ed.commanders || [], name: ctx.name(), format: ctx.format() });
  // R15 lab-verify: leaving the tab mid-test used to abandon the before/after test half way (the "before" games kept
  // running on the server, the "after" games never started, the result was lost). The test now runs to the end and an
  // Optimize tab opened again on the same deck and goal shows it.
  const testKey = () => JSON.stringify([ed.text(), ed.commanders || [], goal.style, goal.bracket, goal.budget, goal.keep, !!goal.lands]);
  const adoptTest = () => {
    if (!liveTest || liveTest.key !== testKey()) return;
    testState = liveTest.state;
    liveTest.redraw = full => { if (alive) { if (full) draw(); else drawTest(); } };
  };
  adoptTest();

  let waiting = 0;   // the server said its cards are still loading (1), plus the answers missed since
  async function load() {
    const my = ++seq;
    if (!ed.text().trim()) { body.innerHTML = `<div class="empty">${icon('decks', 'lg')}<h3>No deck yet</h3><p>Paste a list on the left to see its scores.</p></div>`; return; }
    // R14 lab: the scores, bands and suggestions are built for 100-card Commander; other formats got Commander advice
    if (ctx.format() !== 'commander') { body.innerHTML = `<div class="empty">${icon('star', 'lg')}<h3>Optimize is for Commander decks</h3><p>Its scores and suggestions are tuned for 100-card Commander. Switch the format to Commander (above the list) to use it; Real curve and Test vs AI work for every format.</p></div>`; return; }
    if (!sum) body.innerHTML = `<div class="row small dim"><span class="spinner"></span> Scoring the deck…</div>`;
    let r;
    try { r = await post('/api/curve/optimize', { ...deckBody(), style: goal.style || 'auto' }); } catch (e) { r = { ok: false, error: e.message, missed: waiting > 0 && waiting < 5 }; }   // 0.3.3: lost while the cards were loading: ask again
    if (!alive || my !== seq) return;
    if (!r || r.ok === false) {
      body.innerHTML = `<div class="notice ${r && r.loading ? '' : 'bad'}">${icon(r && r.loading ? 'info' : 'warn')}<div>${esc((r && r.error) || 'No answer from the server.')}</div></div>`;
      if (r && r.loading) { waiting = 1; setTimeout(() => alive && my === seq && load(), 3000); }
      else if (r && r.missed) setTimeout(() => alive && my === seq && load(), askAgainIn(waiting++));
      else waiting = 0;
      return;
    }
    waiting = 0;
    sum = r;
    loadPlan(my);
    loadInsights();
  }

  // R13: value, combos and the Spellbook bracket tag (online only when the switch is on; else saved data)
  async function loadInsights(force = false) {
    insBusy = true;
    draw();
    const r = await insights(deckBody(), force);
    if (!alive) return;
    insBusy = false;
    ins = r;
    if (r && r.value && r.value.requests) { seq++; loadPlan(); return; }   // new prices arrived: the plan shows them
    draw();
  }

  /** R13: with the switch on, the plan's own unpriced suggestions are priced in one small request (then the plan reloads). */
  async function priceSuggestions() {
    if (!insightsOn() || !plan || document.documentElement.hasAttribute('data-tour')) return;   // R19 tutorial: the tour never starts a price lookup
    const names = [...(plan.adds || []), ...(plan.ladder || []).flatMap(s => s.items || [])].filter(c => c.action === 'add' && c.price == null).map(c => c.name);
    const key = JSON.stringify([deckBody().text, goal, names]);
    if (!names.length || pricedFor === key) return;
    pricedFor = key;
    let r;
    try { r = await post('/api/curve/optimize/prices', { ...deckBody(), online: true, names: [...new Set(names)].slice(0, 150) }); } catch { return; }
    if (alive && r && r.ok !== false && r.requests) { seq++; loadPlan(); }
  }

  async function loadPlan(my = seq) {
    planBusy = true; planErr = null;
    if (!ed.fresh()) {   // whose kept cards: known once the list is checked (Optimize opened straight from a link, or a new commander)
      draw();
      await ed.check().catch(() => null);
      if (!alive || my !== seq) return;
    }
    goal.keep = [].concat(allKept()[keepKey()] || []);   // another commander picked under the list has its own
    const key = testKey();
    draw();
    let r;
    try {
      r = await post('/api/curve/optimize/plan', { ...deckBody(), style: goal.style || 'auto', bracket: goal.bracket, budget: goal.budget, keep: goal.keep, ...(goal.lands ? { lands: true } : {}) });
    } catch (e) { r = { ok: false, error: e.message }; }
    if (!alive || my !== seq) return;
    planBusy = false;
    if (!r || r.ok === false) { planErr = (r && r.error) || 'No answer from the server.'; plan = null; } else { plan = r; planKey = key; }
    draw();
    priceSuggestions();
  }

  // 0.3.3 (optimize audit): for a second or two after an edit or a new goal, the plan on screen is still the old list's or
  // the old goal's: Preview, Test it and Save wait for the new one instead of using it
  const planIsCurrent = () => !!plan && planKey === testKey();
  function shownPlan() {
    if (planIsCurrent()) return plan;
    toast(plan || planBusy ? 'Your list or goal just changed: wait a moment for the new plan.' : 'There is no plan yet: pick a goal above.', 'warn');
    return null;
  }

  function setGoal(patch) {
    Object.assign(goal, patch);
    lastGoal = { ...goal };
    lastGoalFor = cmdKey();   // R14 lab
    testState = null;
    adoptTest();   // R15 lab-verify: back to the goal a test ran for shows it again
    if ('style' in patch) { planBusy = true; draw(); load(); } else { seq++; loadPlan(); }
  }

  // ---------------------------------------------------------------- drawing
  // R15 lab-verify: a redraw (after a ring, a chip or the plan loading) dropped the keyboard focus to the page top; the
  // control that had it gets it back
  let focusKey = null;
  const keyOf = el => {
    const q = v => String(v).replace(/["\\]/g, '\\$&');   // (window.CSS is shadowed by this module's CSS text)
    for (const a of ['data-ring', 'data-style', 'data-bracket', 'data-budget', 'data-close', 'data-keep', 'data-unkeep']) if (el.hasAttribute(a)) return `[${a}="${q(el.getAttribute(a))}"]`;
    return el.id ? `[id="${q(el.id)}"]` : null;
  };
  function draw() {
    if (!sum || !alive) return;
    const fa = document.activeElement;
    if (fa && fa !== document.body && body.contains(fa)) focusKey = keyOf(fa);
    else if (fa && fa !== document.body) focusKey = null;   // the player moved on
    const r = sum, intro = r.intro || {}, b = r.bracket || {};
    const rings = RING_IDS.map(id => (r.rings || []).find(x => x.id === id)).filter(Boolean);
    const cur = rings.find(x => x.id === sel);
    const styles = r.styles || [];
    const curBracket = b.bracket || intro.bracketNumber || 2;
    const tgt = (!goal.lands && goal.bracket) || Math.max(2, curBracket);   // 0.3.4 (fb-0106): lands only keeps the deck's bracket
    const others = allStyles.filter(s => !styles.some(x => x.id === s.id));
    const leftOut = r.leftOut || [], needs = r.needs || [];   // 0.3.3 (lab + optimize audits): both were worked out and never shown
    body.innerHTML = `
      <div class="op">
        ${leftOut.length ? `<div class="notice warn">${icon('warn')}<div>Not counted: ${leftOut.length} line${leftOut.length === 1 ? '' : 's'} the game does not recognise (${leftOut.slice(0, 5).map(n => esc(n)).join(', ')}${leftOut.length > 5 ? '…' : ''}). Every number here leaves ${leftOut.length === 1 ? 'it' : 'them'} out.</div></div>` : ''}
        <section class="op-sum" aria-label="Summary">
          <div>
            <div class="k">Bracket</div><div class="v">${esc(b.label ? b.label.replace(' (estimated)', '') : intro.bracket || '–')} <span class="tiny dim">(our estimate)</span>${spellbookLine()}</div>
            <div class="k">Scored as</div><div class="v" title="${esc((r.style && r.style.blurb) || '')}">${esc(r.style ? r.style.label : '–')}${r.style && r.style.mode === 'auto' ? ' <span class="tiny dim">(your plan)</span>' : ''}</div>
          </div>
          <div>
            <div class="op-rings" role="list">${rings.map(x => `
              <button type="button" class="op-ring${sel === x.id ? ' on' : ''}" data-ring="${esc(x.id)}" aria-pressed="${sel === x.id}" role="listitem"
                title="${esc(x.detail)}" aria-label="${esc(x.label)}: ${x.score == null ? 'no score' : x.score + ' of 100, ' + x.word}">
                ${ringSvg(x.score)}<div class="lbl">${esc(short(x.label))}</div>
                <div class="wd ${(x.word || 'na').toLowerCase().replace('/', '')}">${esc(x.word || '')}${x.count != null && x.id !== 'synergy' && x.id !== 'curve' ? ` · ${x.count}` : ''}</div>
              </button>`).join('')}</div>
            <p class="tiny dim" style="margin:4px 0 0">Scores out of 100, against ${esc(r.style ? r.style.bands : '')}. <b class="op-est">Estimated</b>: a guide, not a verdict. ${document.documentElement.classList.contains('touch') ? 'Tap' : 'Click'} a ring for its cards.</p>
          </div>
          ${insightsHtml()}
        </section>
        ${cur ? ringPanel(cur) : ''}
        ${needs.length ? `<section class="op-panel op-needs" aria-label="What the deck needs"><h3>What the deck needs <span class="tiny dim">(estimated)</span></h3>
          <ul class="small">${needs.map(n => `<li>${esc(n)}</li>`).join('')}</ul>${needs.some(n => /\blands?\b/.test(n)) ? `<p class="tiny dim" style="margin:6px 0 0">The plan below swaps ${goal.lands ? 'lands for lands' : 'spells'}: change the number of lands yourself.</p>` : ''}</section>` : ''}
        <section class="op-goals" aria-label="Goal">
          <div class="grp" role="group" aria-label="Play style"><span class="gl">Style</span>
            <button type="button" class="op-chip${!goal.style ? ' on' : ''}" data-style="" title="Score the deck as it is built now">Keep my plan</button>
            ${styles.map(s => `<button type="button" class="op-chip${goal.style === s.id ? ' on' : ''}" data-style="${esc(s.id)}" title="${esc(s.blurb + ' ' + s.why)}">${esc(s.label)}</button>`).join('')}
            ${others.length ? `<select id="opMoreStyles" aria-label="Other styles"><option value="">More styles…</option>${others.map(s => `<option value="${esc(s.id)}"${goal.style === s.id ? ' selected' : ''}>${esc(s.label)}</option>`).join('')}</select>` : ''}
          </div>
          <div class="grp" role="group" aria-label="Bracket"><span class="gl">Bracket</span>
            ${[2, 3, 4, 5].map(n => `<button type="button" class="op-chip${tgt === n ? ' on' : ''}" data-bracket="${n}"${goal.lands ? ' disabled' : ''} title="${goal.lands ? 'Lands only keeps your deck\u2019s bracket. ' : ''}Bracket ${n} · ${BRACKET_NAME[n]}: ${n === curBracket ? 'where your deck is now' : n > curBracket ? 'step up' : 'step down'} (estimated)">${n}${n === curBracket ? '<span class="cur">now</span>' : ''}</button>`).join('')}
          </div>
          <label class="switch small" title="Only swaps lands for lands, basic and special: your spells, the number of lands and the bracket stay as they are"><input type="checkbox" id="opLands"${goal.lands ? ' checked' : ''}><span class="track"></span><span>Lands only</span></label><!-- 0.3.4 (fb-0106) -->
          <div class="grp" role="group" aria-label="Budget"><span class="gl">Budget</span>
            ${BUDGETS.map(v => `<button type="button" class="op-chip${goal.budget === v ? ' on' : ''}" data-budget="${v}">$${v}</button>`).join('')}
            <button type="button" class="op-chip${goal.budget == null ? ' on' : ''}" data-budget="">No limit</button>
            <input type="number" id="opBudget" min="1" max="10000" step="1" placeholder="$ custom" aria-label="Custom budget in dollars" value="${goal.budget != null && !BUDGETS.includes(goal.budget) ? goal.budget : ''}">
          </div>
        </section>
        ${planHtml()}
        ${plan && !plan.goal.lands ? ladderHtml() : ''}
        <details class="op-panel op-more op-intro"><summary>Deck intro (rule zero) and links</summary>
          <dl>
            <dt>Commander</dt><dd>${(intro.commanders || []).map(n => cardName(n)).join(' + ') || 'none'}</dd>
            <dt>Bracket</dt><dd>${esc(intro.bracket || '–')}</dd>
            <dt>Plan</dt><dd>${esc(intro.archetype || '–')} <span class="tiny dim">(guess)</span></dd>
            <dt>Game Changers</dt><dd>${(intro.gameChangers || []).length ? intro.gameChangers.map(n => cardName(n)).join(', ') : 'none'}</dd>
            <dt>Roles</dt><dd>${esc(intro.roles || '')}</dd>
          </dl>
          <div class="row between"><div class="op-links">${linksHtml(intro.commanders || [])}</div>
            <button type="button" class="btn sm" id="opCopy">${icon('save', 'sm')} Copy intro as text</button></div>
        </details>
      </div>`;
    wire(intro);
    if (focusKey && (!document.activeElement || document.activeElement === document.body)) {
      const el = body.querySelector(focusKey) || body.querySelector(focusKey.replace('[data-keep=', '[data-unkeep=')) || (focusKey.startsWith('[data-ring') ? body.querySelector('[data-close]') : null);
      if (el) el.focus({ preventScroll: true });
    }
  }

  // ---------------------------------------------------------------- R13 insights (summary row)
  function spellbookLine() {
    const sb = ins && ins.spellbook;
    if (!sb || !sb.ok || !sb.bracketLabel) return '';
    return `<div class="tiny dim" style="font-weight:400" title="Commander Spellbook's own bracket tag; 'about' is our reading of it">Commander Spellbook: ${esc(sb.bracketLabel)}${sb.aboutText || sb.aboutBracket ? ` (about Bracket ${esc(String(sb.aboutText || sb.aboutBracket))})` : ''}</div>`;
  }

  function insightsHtml() {
    const on = insightsOn();
    if (!ins) return `<div class="op-ins small dim">${insBusy ? '<span class="spinner"></span> Looking up value and combos…' : ''}</div>`;
    if (ins.ok === false) return `<div class="op-ins small dim">${icon('info', 'sm')} ${esc(ins.error || 'Deck insights are not available.')}</div>`;
    const v = ins.value || {}, sb = ins.spellbook || {};
    const combos = sb.ok ? (sb.combos || []) : [], almost = sb.ok ? (sb.almost || []) : [];
    const head = [];
    head.push(v.priced ? `<span><span class="k2">Value</span><b>${valueText(v)}</b>${v.unknown ? ` <span class="dim">+${v.unknown} unpriced</span>` : ''}</span>`
      : `<span class="dim">${esc(on ? (v.label || 'No prices yet') : String(v.label || 'No saved prices').replace(/^Offline estimate: /, '').replace(/^no saved/, 'No saved'))}</span>`);   // R14 lab: "Offline estimate" once, not twice
    if (sb.ok) head.push(`<span><span class="k2">Combos</span><b>${sb.comboCount || 0}</b> in the deck${almost.length ? ` · ${Math.max(sb.almostCount || 0, almost.length)} one card away` : ''}</span>`);
    else if (on && sb.error) head.push(`<span class="dim">${esc(sb.error)}</span>`);
    head.push(on ? `<span class="tiny dim">${v.stale ? 'Saved data' : "Today's prices"}${sb.ok && sb.stale ? ' · saved combos' : ''}</span>`
      : `<span class="tiny dim">Offline estimate · <a href="#" data-ins-on>Turn on online insights</a></span>`);
    if (insBusy) head.push('<span class="spinner"></span>');
    const has = combos.length || almost.length || (sb.flags || []).length;
    const comboLi = c => `<li>${c.cards.map(n => cardName(n)).join(' + ')}${c.produces && c.produces.length ? ` <span class="dim">→ ${esc(c.produces.join(', '))}</span>` : ''}${c.link ? ` <a href="${esc(c.link)}" target="_blank" rel="noopener" title="Open this combo on Commander Spellbook">${icon('external', 'sm')}</a>` : ''}</li>`;
    const almostLi = c => `<li><b>+ ${cardName(c.missing)}</b> <span class="dim">with ${c.cards.filter(n => n !== c.missing).map(esc).join(' + ')}${c.produces && c.produces.length ? ' → ' + esc(c.produces.join(', ')) : ''}</span>${c.link ? ` <a href="${esc(c.link)}" target="_blank" rel="noopener" title="Open this combo on Commander Spellbook">${icon('external', 'sm')}</a>` : ''}</li>`;
    return `<details class="op-ins"${has ? '' : ' data-empty'}><summary>${head.join('')}${has ? '<span class="more">Show combos</span>' : ''}</summary>
      ${has ? `<div class="cols">
        <div><div class="k2">In your deck</div>${combos.length ? `<ul>${combos.map(comboLi).join('')}</ul>` : '<p class="small dim" style="margin:2px 0">No known combos.</p>'}</div>
        <div><div class="k2">One card away${(sb.almostCount || 0) > 6 ? ` <span style="text-transform:none;letter-spacing:0">(most popular 6 of ${sb.almostCount})</span>` : ''}</div>${almost.length ? `<ul>${almost.slice(0, 6).map(almostLi).join('')}</ul>` : '<p class="small dim" style="margin:2px 0">None found.</p>'}</div>
      </div>` : ''}
      <div class="cred tiny dim">Prices: <a href="https://scryfall.com" target="_blank" rel="noopener">Scryfall</a> (daily estimates, no guarantee) · Combos and bracket tag: <a href="https://commanderspellbook.com" target="_blank" rel="noopener">Commander Spellbook</a> · Only card names are sent.
        ${on ? ' <a href="#" data-ins-refresh>Check again</a>' : ''}</div>
    </details>`;
  }

  function ringPanel(cur) {
    return `<section class="op-panel op-cards" aria-label="${esc(cur.label)} cards">
      <div class="row between"><h3>${esc(cur.label)}: ${cur.score == null ? 'no score' : cur.score + ' of 100 (' + esc(cur.word) + ')'}</h3><button type="button" class="btn sm" data-close>Close</button></div>
      <p class="small dim" style="margin:0 0 6px">${esc(cur.detail)}</p>
      ${(cur.cards || []).length ? `<ul>${cur.cards.map(n => `<li>${cardName(n)}</li>`).join('')}</ul>` : '<p class="small dim">No cards counted.</p>'}
      ${(cur.also || []).length ? `<p class="small dim" style="margin:8px 0 4px">Also help (a side role, not counted):</p><ul>${cur.also.map(n => `<li>${cardName(n)}</li>`).join('')}</ul>` : ''}
    </section>`;
  }

  function cardRow(c) {
    const gain = c.gain ? `<span class="op-gain ${c.gain > 0 ? 'up' : 'down'}" title="${esc(c.ringLabel)} ring, points">${c.gain > 0 ? '+' + c.gain : '−' + (-c.gain)} ${esc(shortRing(c.ringLabel))}</span>` : '';   // R19 screens: a real minus, as in the score table below
    const syn = c.synergy ? `<div>Synergy: ${esc(c.synergy.label)}</div>` : (c.onPlan ? '<div>Part of this style\'s plan.</div>' : '');
    const buy = c.action === 'add' ? `<a class="op-buy" href="${esc(buyLink(c))}" target="_blank" rel="noopener" title="Open the card's store page (${esc(STORES[c.buy && c.buy.tcgplayer ? 'tcgplayer' : c.buy && c.buy.cardkingdom ? 'cardkingdom' : 'cardmarket'] || 'Scryfall')})">Buy</a>` : '';
    // R17 lab (owner): no "what it does" line under each card any more (it was cut off; hovering the name shows the card)
    return `<details class="op-card"><summary><span class="nm">${cardName(c.name)}${c.gameChanger ? ' <span class="op-gc" title="Game Changer">GC</span>' : ''}</span>${gain}${c.action === 'add' ? `<span class="pr">${c.price != null ? money(c.price) : ''}${buy ? ' ' + buy : ''}</span>` : ''}</summary>
      <div class="more"><div><b>Why:</b> ${esc(c.why)}</div>${syn}<div class="tiny dim">Plays like ${drop(c.effective)} · role: ${esc(c.roleLabel || ROLE_NAME[c.role] || c.role)}</div>${c.action === 'cut' ? `<button type="button" class="btn sm" data-keep="${esc(c.name)}" style="margin-top:6px" title="Plans for this deck leave it in">Keep this card</button>` : ''}</div></details>`;
  }

  /** 0.3.3 (fb-0066, "every time ... it wants me to remove it"): the cards the player keeps. */
  const keptHtml = () => goal.keep.length ? `<p class="small" style="margin:8px 0 0">You keep: ${goal.keep.map(n => `${cardName(n)} <button type="button" class="btn sm ghost" data-unkeep="${esc(n)}" title="Plans may suggest cutting it again" aria-label="Stop keeping ${esc(n)}">✕</button>`).join(' ')}</p>` : '';

  /** 0.3.3 (optimize audit): did the budget choose anything? Not without a known price (a "$25" plan cost $588). */
  const budgetApplied = p => p.goal.budget != null && !!((p.cost || {}).applied ?? (p.prices || {}).loaded);

  /** A plan with no swaps: "meets the goal" only when it does; else what is missing. */
  function noSwapsText(p) {
    if (p.goal.lands && p.cards >= 90) return 'We found no better lands for this deck by these estimates.';
    const ab = (p.after || {}).bracket || {}, low = ((p.after || {}).rings || []).filter(r => r.word === 'Low');
    if (p.cards != null && p.cards < 90) return `This list has ${p.cards} of 100 cards: finish it first, then plan again.`;
    if (ab.bracket === p.goal.bracket && !low.length) return 'This list already meets the goal by these estimates. Try another style, bracket or budget above.';
    if (ab.bracket === p.goal.bracket) return `This list is at Bracket ${p.goal.bracket}, but ${low.map(r => esc(short(r.label))).join(', ')} read${low.length === 1 ? 's' : ''} Low, and we found no safe swaps for that.`;
    return `We found no safe swaps for this goal.${p.note || !(p.ladder || []).length ? '' : ' The Bracket ladder below shows what it would take.'}`;
  }

  // 0.3.3 (owner's choice): the plan keeps banned cards (house rules may allow them); this takes them out of the list
  const cuttable = () => {
    const r = ed.fresh() ? ed.result : null;
    return ((r && r.banned) || []).filter(n => !(r.commanders || []).includes(n) && r.lines.some(l => l.ok && l.name === n && l.section !== 'sideboard'));
  };
  function cutBanned() {
    const cut = cuttable(), before = ed.text(), picks = [...(ed.commanders || [])];
    if (!cut.length) return;
    const drop = new Set(ed.result.lines.filter(l => l.ok && cut.includes(l.name) && l.section !== 'sideboard').map(l => l.line - 1));
    ed.setText(before.split('\n').filter((l, i) => !drop.has(i)).join('\n'), picks);
    const after = ed.text();
    ed.check();
    toast(`Took out ${cut.length > 1 ? cut.slice(0, -1).join(', ') + ' and ' + cut[cut.length - 1] : cut[0]}. Add ${cut.length === 1 ? 'a card' : `${cut.length} cards`} to fill the deck again.`, 'good', 9000,
      { label: 'Undo', run: () => { if (ed.text() !== after) { toast('The list has changed since, so nothing was put back.'); return; } ed.setText(before, picks); ed.check(); } });
  }

  function planHtml() {
    if (planErr) return `<div class="notice bad">${icon('warn')}<div>${esc(planErr)}</div></div>`;
    if (!plan) return `<section class="op-panel"><div class="row small dim"><span class="spinner"></span> Building a plan for this goal…</div></section>`;
    const p = plan, cost = p.cost || {}, pr = p.prices || {};
    const goalName = `${esc(p.style ? p.style.label : '')}${p.goal.lands ? ' · Lands only' : ''} · Bracket ${p.goal.bracket} · ${BRACKET_NAME[p.goal.bracket] || ''} · ${p.goal.budget == null ? 'no budget limit' : budgetApplied(p) ? 'up to $' + p.goal.budget : 'budget not applied'}`;   // 0.3.3 (optimize audit): a "$25" plan cost $588 with no prices
    const before = p.before || {}, after = p.after || {};
    const n = (p.adds || []).length;
    const ringRows = RING_IDS.map(id => {
      const a = (before.rings || []).find(x => x.id === id), z = (after.rings || []).find(x => x.id === id);
      if (!a || !z) return '';
      // R17 lab (owner: "+18 is red ... it's an improvement"): the change has its own colour by direction
      const d = (z.score ?? 0) - (a.score ?? 0);
      const dir = d > 0 ? 'up' : d < 0 ? 'down' : 'same';
      const dTip = d > 0 ? `${d} points better` : d < 0 ? `${-d} points worse` : 'no change';
      return `<span>${esc(short(a.label))}</span><span class="num wd ${(a.word || 'na').toLowerCase()}" title="Now: ${a.score ?? '–'} of 100 (${esc(a.word || '')})">${a.score ?? '–'}</span><span class="arrow">→</span><span class="num wd ${(z.word || 'na').toLowerCase()}" title="After the plan: ${z.score ?? '–'} of 100 (${esc(z.word || '')})">${z.score ?? '–'}</span><span class="op-delta ${dir}" title="${dTip}">${d > 0 ? '+' + d : d < 0 ? '−' + (-d) : '±0'}</span>`;
    }).join('');
    const ds = p.data || {};
    // 2026-12-18 QA F20: the plan does not take banned cards out by itself: say they must go for a Commander-legal deck
    const kept = ((ed.result && ed.result.banned) || []).filter(b => !(p.cuts || []).some(c => c.name === b));
    const bannedNote = ctx.format() === 'commander' && kept.length ? `<div class="notice warn" style="margin:0 0 10px">${icon('warn')}<div>Banned in Commander: <b>${kept.map(x => esc(x)).join(', ')}</b>. This plan keeps ${kept.length === 1 ? 'it' : 'them'}: take ${kept.length === 1 ? 'it' : 'them'} out for a Commander-legal deck (${kept.length === 1 ? 'it plays' : 'they play'} only with House rules › Allow banned cards).${cuttable().length ? ` <button type="button" class="btn sm" id="opCutBanned" style="margin-left:6px">Cut the banned card${cuttable().length === 1 ? '' : 's'}</button>` : ''}</div></div>` : '';
    return `<section class="op-panel" aria-label="Plan">
      <div class="row between" style="margin-bottom:6px"><h3 style="margin:0">Plan: ${goalName} ${planBusy ? '<span class="spinner"></span> <span class="tiny dim">updating…</span>' : ''}</h3>
        <span class="tiny dim">${n ? `${n} swap${n === 1 ? '' : 's'}` : 'no changes'} · <b class="op-est">suggestions</b>: nothing changes until you save</span></div>
      ${bannedNote}
      ${p.goal.budget != null && !budgetApplied(p) ? `<div class="notice warn" style="margin:0 0 10px">${icon('warn')}<div><b>Budget not applied:</b> no prices are loaded for these cards, so any of them can cost more than $${p.goal.budget}. ${insightsOn() ? 'Press Load prices below to use it.' : '<a href="#" data-ins-on>Turn on online insights</a> to use it.'}</div></div>` : ''}
      <div class="op-plan">
        ${n ? `<div class="op-col out"><h4 class="out">Out</h4>${p.cuts.map(cardRow).join('')}</div>
        <div class="op-col in"><h4 class="in">In</h4>${p.adds.map(cardRow).join('')}</div>`
        // 0.3.3 (lab audit): "already meets the goal" only when it does (Sultai Arisen asked for Bracket 3-5 stayed Bracket 2 and was told so)
        : `<p class="small dim" style="grid-column:1 / 3;margin:0">${noSwapsText(p)}</p>`}
        ${projHtml(p, ringRows, before, after, cost, pr)}
      </div>
      ${keptHtml()}
      ${p.note ? `<div class="notice" style="margin-top:8px">${icon('info', 'sm')}<div class="small">${esc(p.note)}</div></div>` : ''}
      <p class="tiny dim" style="margin:8px 0 0">${document.documentElement.classList.contains('touch') ? 'Tap' : 'Click'} a card for why it is suggested, or to keep it. Fit is <b>our estimate</b>: ${esc(ds.source || "Forge's deck data")}${ds.commanderKnown ? ' (decks with this commander vs. same-colour decks)' : ' (this commander is not in it, so picks lean on your style, its text, combos and popularity)'}. ${pr.loaded ? `Prices: <a href="https://scryfall.com" target="_blank" rel="noopener">Scryfall</a> daily estimates${pr.oldest ? ' from ' + esc(new Date(pr.oldest).toLocaleDateString(undefined, { day: 'numeric', month: 'short' })) : ''}${insightsOn() ? '' : ' (offline estimate)'}.` : ''}</p>
    </section>`;
  }

  function projHtml(p, ringRows, before, after, cost, pr) {
    const bb = before.bracket || {}, ab = after.bracket || {};
    const has = (p.adds || []).length > 0 && planIsCurrent();
    return `<div class="op-proj">
      <h4 style="margin:0 0 6px;font-size:12px;text-transform:uppercase;letter-spacing:.05em;color:var(--ink-dim)">After this plan</h4>
      <div class="op-proj-in"><div class="op-proj-scores">
      <div class="row2"><span class="hd">Score <span style="text-transform:none;letter-spacing:0">(of 100)</span></span><span class="hd num">Now</span><span></span><span class="hd num">After</span><span class="hd" style="text-align:center">Change</span>${ringRows}</div>
      <p class="key tiny dim">Score colour = level (red low, orange OK, green strong). Change: <span style="color:#5fd49a">green = better</span>, <span style="color:#ff9a8f">red = worse</span>.</p>
      </div><div class="op-proj-side">
      <div style="margin-top:8px;font-size:12.5px">Bracket ${esc(String(bb.bracket ?? '–'))} → <b>${esc(String(ab.bracket ?? '–'))}</b> <span class="dim">${esc(ab.name || '')}</span> · ${ab.gameChangers ?? 0} Game Changer${ab.gameChangers === 1 ? '' : 's'}${ab.fastMana ? ` (${ab.fastMana} fast mana)` : ''}${ab.turnsText ? ` · ${esc(ab.turnsText)}` : ''}</div>
      <div style="margin-top:6px"><span class="big">${pr.loaded ? money(cost.total) : '$ –'}</span> <span class="small dim">${pr.loaded ? `for the new cards${cost.unknown ? ` (+${cost.unknown} unpriced)` : ''}${cost.budget != null && budgetApplied(p) ? (!cost.within ? ' · over budget' : cost.unknown ? ` · within budget for the priced cards; ${cost.unknown === 1 ? 'one card has' : `${cost.unknown} cards have`} no known price` : ' · within budget') : ''}` : insightsOn() ? 'prices not loaded' : 'prices need online insights (Settings)'}</span></div>
      ${insightsOn() ? `<button type="button" class="btn sm ghost" id="opPrices" style="margin-top:6px" title="Asks Scryfall for today's prices of your deck and the best candidates (card names only); kept for 24 hours">${icon('import', 'sm')} ${pr.loaded ? 'Refresh prices' : 'Load prices (Scryfall)'}</button>` : ''}
      <div class="op-actions">
        <button type="button" class="btn sm" id="opPreview"${has ? '' : ' disabled'}>${icon('decks', 'sm')} Preview upgraded deck</button>
        <button type="button" class="btn sm" id="opTest"${has && !(testState && testState.running) ? '' : ' disabled'} title="${TEST_GAMES} quick games with your list, then ${TEST_GAMES} with the upgraded list, against the same random precons (Test vs AI); a few minutes">${icon('flask', 'sm')} Test it</button>
        <button type="button" class="btn sm primary" id="opSave"${has ? '' : ' disabled'} title="Saves a NEW deck file in your My decks folder; your current list is never overwritten">${icon('save', 'sm')} Save as new version</button>
      </div>
      ${testHtml()}
      </div></div>
    </div>`;
  }

  function testHtml() {
    const t = testState;
    if (!t) return '<div class="op-test"></div>';
    if (t.error) return `<div class="op-test notice bad">${icon('warn')}<div>${esc(t.error)}</div></div>`;
    const rng = s => Array.isArray(s.range) && s.range.length === 2 ? `, likely ${Math.round(s.range[0])}–${Math.round(s.range[1])}%` : '';   // R14 lab: the 95% range (Wilson, Report.range)
    const row = (lbl, s) => s ? `<div>${lbl}: <b>${s.rate}%</b> won <span class="dim">(${s.wins} of ${s.games}${rng(s)}${s.capped ? `; ${s.capped} reached the round cap` : ''}; an average deck wins ${s.fair}%)</span></div>` : '';
    return `<div class="op-test">${t.running ? `<div class="row small"><span class="spinner"></span> Testing the ${esc(t.phase)} list… ${t.done || 0}/${t.total || TEST_GAMES}</div>` : ''}
      ${row('Before', t.before)}${row('After', t.after)}
      ${t.before || t.running ? `<div class="tiny dim">${TEST_GAMES} games each is a small sample: unless the ranges barely overlap, treat a difference as noise. The Test vs AI tab runs longer tests.</div>` : ''}</div>`;
  }

  // R17 lab: the same reason repeated under every card of a step ("a Game Changer that fits this deck ...") is said
  // once per step; each card still has its own reason on hover
  function whys(items) {
    const list = [...new Set(items.filter(i => i.why && !(i.action === 'cut' && /^makes room/.test(i.why))).map(i => i.why))];
    return list.length ? `<ul class="op-whys tiny dim">${list.map(w => `<li>${esc(w)}</li>`).join('')}</ul>` : '';
  }

  function ladderHtml() {
    const steps = plan.ladder || [];
    const priced = plan.prices && plan.prices.loaded;
    return `<details class="op-panel op-more"><summary>Bracket ladder: what moving up or down would take</summary>
      <div class="op-ladder">${steps.map(s => {
        const items = s.items || [];
        const list = items.length ? `<ul>${items.map(i => `<li${i.why ? ` title="${esc(i.why)}"` : ''}>${i.action === 'cut' ? '<span style="color:#ff9a8f">−</span>' : '<span style="color:#6fdca6">+</span>'} ${cardName(i.name)}${i.price != null ? ` <span class="dim">${money(i.price)}</span>` : ''}${i.action === 'add' ? ` <a class="op-buy" href="${esc(buyLink(i))}" target="_blank" rel="noopener">Buy</a>` : ''}${i.cutYourself ? ' <span class="tiny dim">(you choose the cut)</span>' : ''}</li>`).join('')}</ul>${whys(items)}${items.some(i => i.action === 'cut' && /^makes room/.test(i.why || '')) ? `<div class="tiny dim" style="margin-top:4px">− cuts make room: the weakest off-plan cards.</div>` : ''}` : '';   // R14 lab: one line instead of "makes room ..." under every cut
        const cost = items.some(i => i.action === 'add') ? `<div class="tiny dim">Cost: ${priced ? money(s.cost) + (s.unknown ? ` (+${s.unknown} unpriced)` : '') : insightsOn() ? 'load prices to see' : 'prices need online insights (Settings)'}</div>` : '';
        return `<div class="op-step${s.current ? ' here' : ''}"><div class="op-step-h"><b>Bracket ${s.bracket} · ${esc(s.name)}</b>${s.current ? '<span class="tiny op-est">now</span>' : `<button type="button" class="btn sm" data-bracket="${s.bracket}">Make it my goal</button>`}</div>
          <div class="tiny dim">${esc(s.note || '')}</div>${cost}${list}</div>`;
      }).join('')}</div>
      <p class="tiny dim" style="margin:8px 0 0">Brackets follow Wizards' Commander Brackets (beta, December 14, 2026 update) and the app's Game Changers list: Bracket 3 allows no Permanent Fast Mana and no two-card combos, Bracket 4 up to six Game Changers (three fast mana), Bracket 5 anything legal. They also depend on how a deck plays, so talk it over with your table.</p>
    </details>`;
  }

  function linksHtml(cmds) {
    if (!cmds.length) return '';
    const slug = cmds.map(edhrecSlug).join('-');
    const q = encodeURIComponent(cmds.map(n => `card:"${n.split(' // ')[0]}"`).join(' '));
    return `<a href="https://edhrec.com/commanders/${esc(slug)}" target="_blank" rel="noopener">${icon('external', 'sm')} ${esc(cmds[0].split(',')[0])} on EDHREC</a>
      <a href="https://commanderspellbook.com/search/?q=${q}" target="_blank" rel="noopener">${icon('external', 'sm')} Combos on Commander Spellbook</a>
      <span class="tiny dim">Opens in your browser; Proliferate does not read those sites.</span>`;
  }

  // ---------------------------------------------------------------- events
  function wire(intro) {
    body.querySelectorAll('[data-ring]').forEach(b => b.onclick = () => { sel = sel === b.dataset.ring ? null : b.dataset.ring; draw(); });
    const cl = body.querySelector('[data-close]');
    if (cl) cl.onclick = () => { sel = null; draw(); };
    body.querySelectorAll('[data-style]').forEach(b => b.onclick = () => setGoal({ style: b.dataset.style || null }));
    const more = body.querySelector('#opMoreStyles');
    if (more) more.onchange = () => more.value && setGoal({ style: more.value });
    body.querySelectorAll('[data-bracket]').forEach(b => b.onclick = () => setGoal({ bracket: Number(b.dataset.bracket) }));
    body.querySelectorAll('[data-budget]').forEach(b => b.onclick = () => setGoal({ budget: b.dataset.budget ? Number(b.dataset.budget) : null }));
    body.querySelector('#opLands').onchange = e => setGoal({ lands: e.target.checked });
    const bi = body.querySelector('#opBudget');
    if (bi) bi.onchange = () => { const v = Number(bi.value); if (v > 0 && v <= 10000) setGoal({ budget: Math.round(v) }); };
    body.querySelectorAll('[data-keep]').forEach(b => b.onclick = () => saveKept([...new Set([].concat(allKept()[keepKey()] || [], b.dataset.keep))]));
    body.querySelectorAll('[data-unkeep]').forEach(b => b.onclick = () => saveKept([].concat(allKept()[keepKey()] || []).filter(n => n !== b.dataset.unkeep)));
    const pb = body.querySelector('#opPrices');
    if (pb) pb.onclick = loadPrices;
    const pv = body.querySelector('#opPreview');
    if (pv) pv.onclick = preview;
    const tb = body.querySelector('#opTest');
    if (tb) tb.onclick = runTest;
    const cb = body.querySelector('#opCutBanned');
    if (cb) cb.onclick = cutBanned;
    const sv = body.querySelector('#opSave');
    if (sv) sv.onclick = save;
    body.querySelectorAll('[data-ins-on]').forEach(io => io.onclick = e => { e.preventDefault(); setInsights(true); });
    const ir = body.querySelector('[data-ins-refresh]');
    if (ir) ir.onclick = e => { e.preventDefault(); loadInsights(true); };
    const det = body.querySelector('.op-ins');
    if (det && insOpen) det.open = true;
    if (det) det.addEventListener('toggle', () => { insOpen = det.open; });
    const cp = body.querySelector('#opCopy');
    if (cp) cp.onclick = async () => {
      try { await navigator.clipboard.writeText(intro.text || ''); toast('Deck intro copied.', 'good'); }
      catch { toast('Could not copy (the browser blocked the clipboard).', 'warn'); }
    };
  }

  async function loadPrices() {
    const b = body.querySelector('#opPrices');
    if (b) { b.disabled = true; b.innerHTML = '<span class="spinner"></span> Asking Scryfall…'; }
    let r;
    try { r = await post('/api/curve/optimize/prices', { ...deckBody(), style: goal.style || 'auto', online: insightsOn() }); } catch (e) { r = { ok: false, error: e.message }; }
    if (!alive) return;
    if (!r || r.ok === false) toast((r && r.error) || 'Could not load prices.', r && r.offline ? 'warn' : 'bad', 6000);
    else toast(r.requests ? `Prices loaded for ${r.fetched} card${r.fetched === 1 ? '' : 's'} (Scryfall daily estimates).` : 'Prices are up to date (kept for 24 hours).', 'good');
    seq++;
    loadPlan();
  }

  /** The bracket the upgraded list reads as (0.3.3: a plan can fall short of its goal; the saved name said the goal). */
  const landsAt = p => ((p.after || {}).bracket || {}).bracket ?? p.goal.bracket;

  function upgradedText(p) {
    const g = p.goal || {}, at = landsAt(p);
    return `// ${ctx.name()}: upgraded in Deck Lab (${p.style ? p.style.label : ''}, Bracket ${at}${at !== g.bracket ? `, goal Bracket ${g.bracket}` : ''}${budgetApplied(p) ? ', budget $' + g.budget : ''}), ${new Date().toLocaleDateString('en-CA')}\n` + p.text;
  }

  /** The deck of a saved list (commanders + main, not the sideboard): name -> copies. */
  function deckLines(text) {
    const m = new Map();
    for (const l of text.split('\n')) {
      if (/^\/\/ Sideboard/.test(l)) break;
      const x = /^(\d+) (.+?)(?: \([A-Za-z0-9]{2,6}\)(?: \S+)?)?$/.exec(l.trim());   // 0.3.3: a line may name its set and number
      if (x) m.set(x[2], (m.get(x[2]) || 0) + Number(x[1]));
    }
    return m;
  }

  function preview() {
    const p = shownPlan();
    if (!p) return;
    // 0.3.3 (optimize audit): counted in copies (a Mountain for Ancient Tomb hid every Mountain from "Now")
    const after = deckLines(p.text), before = new Map(after);
    const bump = (n, d) => { const v = (before.get(n) || 0) + d; if (v > 0) before.set(n, v); else before.delete(n); };
    (p.adds || []).forEach(c => bump(c.name, -1));
    (p.cuts || []).forEach(c => bump(c.name, 1));
    const side = (deck, other, cls) => [...deck].sort((a, b) => a[0].localeCompare(b[0])).map(([n, k]) => `<li class="${k > (other.get(n) || 0) ? cls : ''}">${k > 1 ? k + ' ' : ''}${cardName(n)}</li>`).join('');
    const total = deck => [...deck.values()].reduce((a, k) => a + k, 0);
    const cost = p.prices && p.prices.loaded ? money(p.cost.total) : 'prices not loaded';
    const ab = (p.after || {}).bracket || {}, bb = (p.before || {}).bracket || {};
    dialog({
      title: 'Upgraded deck, side by side', wide: true,
      body: `<p class="small dim" style="margin-top:0">${(p.cuts || []).length} out, ${(p.adds || []).length} in · Bracket ${esc(String(bb.bracket))} → ${esc(String(ab.bracket))} · ${esc(cost)}</p>
        <div class="op-diff">
          <div><h4 style="margin:0 0 6px">Now <span class="tiny dim">${total(before)} cards</span></h4><ul>${side(before, after, 'out')}</ul></div>
          <div><h4 style="margin:0 0 6px">Upgraded <span class="tiny dim">${total(after)} cards</span></h4><ul>${side(after, before, 'in')}</ul></div>
        </div>`,
      buttons: [{ label: 'Close', value: false }],
    });
  }

  async function save() {
    // 0.3.3 (optimize audit): what is on screen now is what gets saved: prices arriving during the list check or while the
    // name box is open can't change it
    const p = shownPlan();
    if (!p) return;
    const text = upgradedText(p);
    // 0.3.3 (optimize audit): a card the app doesn't recognise was dropped from the saved version (100 typed, 99 saved);
    // "Test it" already refuses such a list, Save now does too
    const r0 = ed.ok() ? ed.result : await ed.check();
    if (!r0 || !r0.ok) { toast(ed.whyNot('Fix the problems in the list first (left side): a card that isn\u2019t recognised would be left out of the new version.'), 'warn', 7000); return; }
    const g = p.goal || {};
    const suggested = `${ctx.name()} - ${(p.style ? p.style.label : 'upgrade').replace(/[+-]?\d+\/[+-]?\d+\s*/g, '').replace(/[^\w +-]/g, '').trim() || 'upgrade'}${g.lands ? ' lands' : ''} B${landsAt(p)}${budgetApplied(p) ? ' under ' + g.budget + ' USD' : ''}`;   // 0.3.3: no budget claim without prices
    let name = await promptDialog('Save as a new deck version', 'Deck name', suggested, 'Save', document.documentElement.classList.contains('android') ? 'A new deck in your Deck Library. Your current list stays as it is.' : 'A new file in your My decks folder. Your current list stays as it is.');   // R15 shell-polish: same wording as the Library (R23 shell2: no folder in the phone app)
    if (!name) return;
    name = String(name).replace(/[\\/:*?"<>|]/g, '').trim();
    if (!name) return;
    for (let i = 1; i <= 30; i++) {
      const n = i === 1 ? name : `${name} (${i})`;
      let r;
      try { r = await api.saveDeck(n, text, false); } catch (e) { toast(e.message, 'bad', 7000); return; }
      if (r && r.ok !== false && !r.error) { toast(`Saved as “${n}”, a new deck. The original is unchanged.`, 'good', 6000); return; }
      if (!(r && (r.exists || /exist/i.test(r.error || '')))) { toast((r && r.error) || 'Saving failed.', 'bad', 7000); return; }
    }
    toast('Could not find a free name; try another one.', 'warn');
  }

  // before/after quick test: the same random precons (same seed), TEST_GAMES games each, with the Test vs AI machinery
  async function runTest() {
    const p = shownPlan();
    if (!p) return;
    const r0 = ed.ok() ? ed.result : await ed.check();
    if (!r0 || !r0.ok) { toast(ed.whyNot('Fix the problems in the list first (left side).'), 'warn'); return; }
    try { const s = await api.status(); if (s && /^(running|starting|cancelling)$/.test(s.status)) { toast('A test is already running (see the Test vs AI tab).', 'warn'); return; } } catch { /* try anyway */ }
    const base = ed.payload(ctx.name());
    const upgraded = p.text;
    const t = testState = { running: true, phase: 'current', done: 0, total: TEST_GAMES };
    const live = liveTest = { key: testKey(), state: t, redraw: null };   // R15 lab-verify
    adoptTest();
    draw();
    try {
      t.before = await oneTest(base, 'current', t);
      t.phase = 'upgraded'; t.done = 0; if (live.redraw) live.redraw(false);
      t.after = await oneTest({ ...base, name: ctx.name() + ' (upgraded)', text: upgraded }, 'upgraded', t);
    } catch (e) { t.error = e.message; }
    t.running = false;
    if (live.redraw) live.redraw(true);
  }

  // R14 lab: progress repaints only the test box (a full redraw every 1.5 s closed the panels the player had open)
  function drawTest() {
    const el = body.querySelector('.op-test');
    if (!el) { draw(); return; }
    el.outerHTML = testHtml();
  }

  async function oneTest(deck, phase, t) {
    const res = await api.run({
      deck, format: ctx.format(), opponents: ctx.format() === 'commander' ? ['random', 'random', 'random'] : ['random'],
      games: TEST_GAMES, threads: 2, maxRounds: TEST_ROUNDS, maxMinutes: 6, seed: 7, earlyEnd: true, concede: true, aiThinkSeconds: 1, strongAi: false, quiet: true,
      source: 'optimize',   // R18 lab
    });
    if (res && res.error) throw new Error(res.error);
    for (let misses = 0; ;) {
      await new Promise(f => setTimeout(f, 1500));
      let s;
      try { s = await api.status(); misses = 0; } catch (e) { if (++misses > 40) throw e; continue; }   // R15 lab-verify: one slow answer is not the end of the test
      if (s && /^(running|starting|cancelling)$/.test(s.status)) { t.done = s.done; t.total = s.total; t.phase = phase; if (liveTest && liveTest.state === t && liveTest.redraw) liveTest.redraw(false); continue; }
      if (s && s.status === 'cancelled') throw new Error('The test was cancelled.');   // 0.3.3 (optimize audit): cancelling the first half started the second
      if (s && s.summary && s.status === 'done') {
        const m = s.summary;
        return { rate: m.yourWinRate ?? 0, wins: m.yourWins ?? 0, games: m.games ?? 0, fair: m.fairShare ?? 0, capped: m.gamesAtCap ?? 0, range: m.yourWinRange };
      }
      throw new Error((s && s.error) || 'The test did not finish.');
    }
  }

  let insOpen = false;   // the combos panel stays open across redraws once opened
  const onInsights = () => { if (!alive) return; ins = null; pricedFor = ''; loadInsights(); seq++; loadPlan(); };
  window.addEventListener('insights-changed', onInsights);
  fetch('/api/curve/optimize/styles').then(r => r.json()).then(j => { allStyles = (j && j.styles) || []; if (alive && sum) draw(); }).catch(() => {});
  load();
  return () => { alive = false; window.removeEventListener('insights-changed', onInsights); };
}
