// Table sound effects: turns state changes and server events into sounds (common/audio.js). Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
// R19 commander: the commander entrance (and its stinger) lives in commander-fx.js; here a commander's cast and arrival
// stay silent while that entrance is on, so the two never sound together.
// table.js calls: sfx.state(update) after each applied state, sfx.decision(m) when a question is really asked,
// sfx.notice(m), sfx.gameOver(m), sfx.settings(panel) when its settings drawer is drawn.
//
// Owner rule (R6): sounds are small and rare - "just enough to know something happened". Each applied state
// collects candidate sounds, then plays at most ONE, highest priority first (R6 QA: also on your turn; never two
// effects within 150 ms; at most 3 per opponent turn, everything included). Bursts (a resync, a board wipe, the opening board) play one summary sound or none.
// Nothing for untaps, opponents' taps or draws, or AI priority passes. Opponents' turns have a small budget.
// Everything is diff-based, so a reload or rejoin never replays history (and the first seconds are silent).

import { play, scene, setTension, getAudio, hush } from '../common/audio.js';
import { mountAudioControls } from '../common/audioui.js';
import { isLand, isType, iWon } from './util.js';
import { entranceMode } from './commander-fx.js';   // R19 commander

const ZONES = ['hand', 'battlefield', 'graveyard', 'exile', 'command'];
const AI_TURN_BUDGET = 3;            // sounds per opponent turn (combat on you and stingers don't count)
const AI_TURN_CASTS = 2;             // of which opponent spells
const AI_TURN_HARD = 8;              // hard cap per opponent turn, everything included (R6: 3; R9: actions are now paced
                                     // seconds apart, so hits and life changes fit without stacking)
const HIT_GAP = 700, LIFE_GAP = 700; // R9: one hit / one life cue per combat step or drain, not one per creature

export function createSfx(ctx, signal) {
  scene('match');
  hush(2500);                          // opening / rejoining: the first states replay a board, not news
  let heartTimer = 0, lastUser = 0, settingsCleanup = null, aiTurnKey = '', aiSpent = 0, aiCasts = 0, aiTotal = 0, lastTurnStart = 0, quietDrawTurn = -1;
  let lastHit = 0, lastLife = 0;
  const recentDamage = new Map();     // player -> time of the last damage event (life loss without it = "life_loss")

  signal.addEventListener('abort', () => {
    clearInterval(heartTimer); heartTimer = 0;
    if (settingsCleanup) settingsCleanup();
    setTension(false);
    scene('menu');
  });
  for (const ev of ['pointerdown', 'keydown']) ctx.root.addEventListener(ev, () => { lastUser = Date.now(); }, { capture: true, signal });
  // a target picked (card or player marked as choosable by the decider): a soft lock-on
  ctx.root.addEventListener('click', e => {
    if (e.target.closest('.tw-choosable, .tw-targetable, .tw-defender')) play('target_lock');
  }, { capture: true, signal });

  // ---------------------------------------------------------------- helpers
  const now = () => Date.now();
  function panOf(elOrName) {
    const e = typeof elOrName === 'string' ? ctx.playerAnchor?.(elOrName) : elOrName;
    if (!e || !e.getBoundingClientRect) return 0;
    const r = e.getBoundingClientRect();
    if (!r.width) return 0;
    return Math.max(-0.6, Math.min(0.6, ((r.left + r.width / 2) / innerWidth) * 2 - 1)) * 0.6;
  }
  function index(st) {
    const m = new Map();
    for (const p of st?.players || []) for (const z of ZONES) for (const c of p[z] || []) m.set(c.id, { zone: z, owner: p.name, c });
    for (const si of st?.stack || []) if (si.source?.id != null && !m.has(si.source.id)) m.set(si.source.id, { zone: 'stack', c: si.source });
    return m;
  }
  function landSound(c) {
    const basics = { Plains: 'W', Island: 'U', Swamp: 'B', Mountain: 'R', Forest: 'G' };
    for (const [t, k] of Object.entries(basics)) if ((c.subtypes || []).includes(t)) return 'land_' + k;
    const prod = (c.produces || []).filter(x => 'WUBRG'.includes(x));
    if (prod.length === 1) return 'land_' + prod[0];
    if (prod.length > 1) return 'land_' + prod[Math.floor(Math.random() * prod.length)];   // a dual sounds like one of its colours
    return 'land_C';
  }
  function castSound(c) {
    if (!c) return 'cast_sorcery';
    for (const [t, s] of [['Planeswalker', 'cast_planeswalker'], ['Creature', 'cast_creature'], ['Instant', 'cast_instant'], ['Sorcery', 'cast_sorcery'],
      ['Enchantment', 'cast_enchantment'], ['Artifact', 'cast_artifact']]) if (isType(c, t)) return s;
    return 'cast_sorcery';
  }
  /** R8 palette: your permanent arriving = a card laid on felt + a faint shimmer coloured by its type. */
  function enterSound(c) {
    for (const [t, s] of [['Planeswalker', 'enter_planeswalker'], ['Creature', 'enter_creature'], ['Enchantment', 'enter_enchantment'],
      ['Artifact', 'enter_artifact']]) if (isType(c, t)) return s;
    return 'enter_artifact';
  }
  // R8: tonal sounds are tuned to the music's key (D Dorian) - keep their random pitch spread small (cents; default 30)
  // pitch spread in cents (default ±30): tonal recordings are tuned to D Dorian (R11), so keep them nearly in key
  const TONAL = { turn_start: 0, turn_end: 0, victory: 0, defeat: 0, life_gain: 0, life_loss: 5, enter_planeswalker: 5,
    ability: 5, token: 5, counter_add: 5, counter_remove: 5, warn: 0, priority: 5, target_lock: 5,
    enter_enchantment: 8, enter_creature: 8, cast_planeswalker: 8, cast_sorcery: 10, cast_creature: 10, cast_enchantment: 10, loyalty: 8, resolve: 10 };
  const isCreature = c => isType(c, 'Creature');
  const counterSum = c => Object.entries(c.counters || {}).reduce((a, [k, v]) => a + (k === 'LOYALTY' ? 0 : Number(v) || 0), 0);

  // candidates for this state: {name, opts, prio, kind, free}; free = not counted against the AI-turn budget
  let cand = [];
  const want = (name, prio, opts = {}, free = false) => cand.push({ name, prio, opts, free, kind: name.replace(/_.*$/, '') });

  function flush(burst) {
    const list = cand; cand = [];
    if (!list.length) return;
    const s = ctx.state, mine = s?.activePlayer === ctx.me;
    aiTurn();
    list.sort((a, b) => b.prio - a.prio);
    // a burst (resync, wipe, opening board): one summary sound, only if something important is in it
    const max = 1;   // R6 QA: one sound per state, your turn too (draw + turn start used to sound together)
    const kinds = new Set();
    let n = 0;
    for (const c of list) {
      if (n >= max) break;
      if (burst && c.prio < 5) break;
      if (kinds.has(c.kind)) continue;
      if (!mine && aiTotal >= AI_TURN_HARD) continue;
      if (!mine && !c.free) {
        if (aiSpent >= AI_TURN_BUDGET || (c.kind === 'cast' && aiCasts >= AI_TURN_CASTS)) continue;
        aiSpent++; if (c.kind === 'cast') aiCasts++;
      }
      if (!mine) aiTotal++;
      if (c.name === 'turn_start') lastTurnStart = now();
      kinds.add(c.kind); n++;
      play(c.name, { pitch: TONAL[c.name], ...c.opts, prio: c.prio });
    }
  }

  /** Reset the opponent-turn counters when a new opponent turn starts; true while it is an opponent's turn. */
  function aiTurn() {
    const s = ctx.state;
    if (!s || s.activePlayer === ctx.me) return false;
    const key = (s.turn || 0) + '|' + (s.activePlayer || '');
    if (key !== aiTurnKey) { aiTurnKey = key; aiSpent = 0; aiCasts = 0; aiTotal = 0; }
    return true;
  }
  /** A direct sound (warning, priority cue) during an opponent's turn counts against the hard cap. */
  function capped() {
    if (!aiTurn()) return false;
    if (aiTotal >= AI_TURN_HARD) return true;
    aiTotal++;
    return false;
  }


  // ---------------------------------------------------------------- state diffs + events
  function state(u) {
    const s = ctx.state, prev = ctx.prevState, me = ctx.me;
    if (!s) return;
    if (!prev) return;                 // first state of a game, a rematch or a rejoin: nothing is news
    const before = index(prev), after = index(s);
    let changes = 0;
    const myTurn = s.activePlayer === me;

    // stack items that went away: resolved (or countered / fizzled) - only yours make a sound
    const stackNow = new Set((s.stack || []).map(x => x.id));
    const gone = (prev.stack || []).filter(x => !stackNow.has(x.id));
    if (gone.some(x => x.controller === me)) want('resolve', 2);
    changes += gone.length;

    // permanents that arrived / left
    let cAdd = 0, cRem = 0;
    for (const p of s.players || []) {
      const mine = p.name === me;
      for (const c of p.battlefield || []) {
        const was = before.get(c.id);
        if (was?.zone === 'battlefield') {
          if (mine) { const d = counterSum(c) - counterSum(was.c); if (d > 0) cAdd++; else if (d < 0) cRem++; }
          continue;
        }
        changes++;
        const pan = panOf(ctx.visibleEl?.(c.id) || p.name);
        if (c.commander && !c.token && entranceMode() !== 'off') {
          // R19 commander: commander-fx.js shows (and sounds) the entrance
        } else if (isLand(c)) {
          if (mine) want(landSound(c), 6, { pan });
        } else if (c.token) {
          if (mine) want(/treasure|gold/i.test(c.name || '') ? 'treasure' : 'token', 3, { pan });
        } else if (mine) {
          want(enterSound(c), 3, { pan });   // R8: outranks the 'resolve' of the same spell (one sound per state)
        }
      }
    }
    for (const p of prev.players || []) {
      const mine = p.name === me;
      for (const c of p.battlefield || []) {
        const nowAt = after.get(c.id);
        if (nowAt?.zone === 'battlefield') continue;
        changes++;
        if (!mine) continue;           // your losses are news; opponents' board churn is not
        const z = nowAt?.zone;
        if (z === 'exile' || z === 'command') want('exile', 5, { pan: panOf(p.name) });
        else if (isCreature(c)) want('dies', 5, { pan: panOf(p.name) });
        else if (z === 'graveyard' || c.token) want('destroy', 4, { pan: panOf(p.name) });
      }
    }
    if (cAdd) want('counter_add', 1);
    else if (cRem) want('counter_remove', 1);

    // your cards drawn / discarded (opponents' draws are silent)
    const meNow = s.players.find(p => p.name === me), mePrev = prev.players.find(p => p.name === me);
    if (meNow && mePrev) {
      const drawn = (meNow.hand || []).filter(c => !before.get(c.id)).length;
      if (drawn >= 5 && (s.turn || 0) <= 1) want('shuffle', 4);          // a mulligan: a new hand
      else if (drawn && myTurn && quietDrawTurn !== s.turn) quietDrawTurn = s.turn;   // R6 QA: your turn's chime covers the turn's first draw
      else if (drawn) want('draw', 2);
      if ((meNow.graveyard || []).some(c => before.get(c.id)?.zone === 'hand')) want('discard', 2);
      changes += drawn;
    }

    // R9: before the life check, so a hit in this state voices the life it took. R15 table-visual: u may be the list of
    // updates table.js drew as one state (a burst within one frame); they still share the one sound of this state
    if (u) for (const x of [].concat(u)) event(x, myTurn);
    // life: every player (R9, owner: "a little sound" for gains and losses); opponents' a bit quieter. A loss that
    // comes with damage is voiced by the hit instead.
    for (const p of s.players || []) {
      const o = prev.players.find(x => x.name === p.name);
      if (!o || o.life === p.life || now() - lastLife < LIFE_GAP) continue;
      const mine = p.name === me, opts = mine ? {} : { pan: panOf(p.name), gain: -5 };
      if (p.life > o.life) { want('life_gain', mine ? 3 : 2, opts, true); lastLife = now(); break; }
      if (now() - (recentDamage.get(p.name) || 0) > 700 && now() - lastHit > HIT_GAP) { want('life_loss', mine ? 3 : 2, opts, true); lastLife = now(); break; }
    }
    lowLife(meNow);

    // a state with no server event and many changes is a resync / replay: one summary at most
    flush(!u ? changes > 3 : changes > 8);
  }

  function event(u) {
    const s = ctx.state, me = ctx.me;
    switch (u.event) {
      case 'TurnBegan':
        if (s.activePlayer === me) want('turn_start', 7, { duck: 2 }, true);
        break;
      case 'AttackersDeclared': {
        const at = u.attacks || [];
        if (!at.length) break;
        const onMe = at.some(a => a.defender === me);
        if (onMe) want('attack', 9, { duck: 3 }, true);
        else if (ctx.controllerOf?.(at[0].attacker) === me) want('attack', 5, { gain: -3 });
        break;
      }
      case 'BlockersDeclared':
        if ((s.combat || []).some(c => c.attacking === me || (c.blockedBy || []).length && ctx.controllerOf?.(c.id) === me)) want('block', 4);
        break;
      case 'DamageDealt': {
        const a = Number(u.amount) || 0;
        if (a <= 0) break;
        if (u.target) recentDamage.set(u.target, now());
        const onMe = u.target === me;
        const myCreature = u.targetId != null && ctx.controllerOf?.(u.targetId) === me;
        const fromMe = u.source != null && ctx.controllerOf?.(u.source) === me;
        // R9: opponents hitting each other sound too (quieter); one hit per combat damage step
        if (now() - lastHit < HIT_GAP) break;
        lastHit = now();
        const involved = onMe || myCreature || fromMe;
        const name = a <= 2 ? 'hit_light' : a <= 6 ? 'hit_medium' : 'hit_heavy';
        want(name, onMe ? 8 : involved ? 5 : 4, { pan: u.targetId != null ? panOf(ctx.visibleEl?.(u.targetId)) : panOf(u.target), gain: onMe ? 0 : involved ? -3 : -5 }, true);
        break;
      }
      case 'SpellAbilityCast': {
        const si = (s.stack || []).find(x => x.source?.id === u.card) || null;
        const src = si?.source || null;
        const mine = u.player === me;
        // R6 QA / R19 commander: a commander's cast is voiced by its entrance stinger (commander-fx.js), unless that is off
        if (u.spell && src?.commander && !src.token && entranceMode() !== 'off') break;
        if (u.spell) want(castSound(src), mine ? 6 : 5, { pan: mine ? 0 : panOf(u.player), gain: mine ? 0 : -3 });
        else if (mine && src && isType(src, 'Planeswalker')) want('loyalty', 5);
        else if (mine && src && (src.subtypes || []).includes('Equipment') && /equip|attach/i.test(si?.text || '')) want('equip', 5);
        // other abilities (and every opponent ability / trigger): silent
        break;
      }
      case 'PlayerEliminated':
        if (u.player !== me) want('dies', 6, { rate: 0.7, pan: panOf(u.player) }, true);
        break;
    }
    // only the log tells: coin flips and die rolls (shuffles stay silent)
    for (const line of u.log || []) {
      const t = String(line);
      if (/flip(s|ped)? (a )?coin|coin flip|wins? the flip|loses? the flip/i.test(t)) want('coin', 4);
      if (/roll(s|ed)? (a |the )?(d\d+|\d*-?sided|die|dice|planar)/i.test(t)) want('dice', 4);
    }
  }

  function lowLife(p) {
    const low = !!p && !p.eliminated && p.life > 0 && p.life <= 5;
    setTension(low);
    const on = low && getAudio().heartbeat;
    if (on && !heartTimer) heartTimer = setInterval(() => { if (getAudio().heartbeat) play('heartbeat', { pitch: 10 }); }, 1700);
    if (!on && heartTimer) { clearInterval(heartTimer); heartTimer = 0; }
  }

  // ---------------------------------------------------------------- other hooks
  function decision(m) {
    // only when the table really stops for you and you were not just clicking around
    if (!m || m.kind === 'payMana' || m.kind === 'mulligan') return;
    if (now() - lastUser < 6000 || now() - lastTurnStart < 4000) return;   // your turn's chime already said it
    if (capped()) return;
    play('priority');
  }
  function notice() { if (!capped()) play('warn', { duck: 2 }); }
  function gameOver(m) {
    setTension(false);
    if (heartTimer) { clearInterval(heartTimer); heartTimer = 0; }
    if (m?.draw) play('turn_end', { pitch: 0 });
    else if (iWon(m, ctx.me)) play('victory', { duck: 6, pitch: 0 });
    else play('defeat', { duck: 6, pitch: 0 });
  }
  /** The table's settings drawer: a "Sound" section above "Keys". */
  function settings(panel) {
    if (settingsCleanup) { settingsCleanup(); settingsCleanup = null; }
    const body = panel.querySelector('.tw-drawer-body') || panel;
    const keys = [...body.querySelectorAll('h4')].find(h => /keys/i.test(h.textContent));
    const h = document.createElement('h4');
    h.textContent = 'Sound';
    const host = document.createElement('div');
    if (keys) { body.insertBefore(h, keys); body.insertBefore(host, keys); } else { body.append(h, host); }
    settingsCleanup = mountAudioControls(host, { btnClass: 'tw-btn', selectClass: '' });
  }

  return { state, decision, notice, gameOver, settings };
}
