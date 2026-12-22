// R19 pause: Pause / Play and the game's speed (Slow / Normal / Fast), one compact group in the top bar beside
// Focus / Split / All. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
// Owner: "I'm trying to talk to you right now but the AI keeps playing in the background" (fix #3). The group replaces the
// old animation-speed button (1×) and Watch the AI's Pause / speed row, so there is one speed control in every game.
//   - Pause / Play (P; Space too in Watch the AI): a normal game sends {"type":"settings","smartStops":{"pause":bool}}
//     (server: GamePause; the AIs stop at their next action, no timer counts the wait); a watch game uses its own
//     {"watch":{"paused":bool}} (watch.js). In a game with friends only the host can pause: a friend's table has no Pause
//     button and shows "Paused by <host>" (the server sends {"type":"pause","paused":bool,"by":name} and "pause" on states).
//   - Slow / Normal / Fast: how long each action stays on screen and how fast the table animates. A normal game: opponent
//     pace Relaxed / Normal / Fast (the server's presentation pauses) with animations 1× / 1× / 2×; a watch game: its speed
//     (every player paced) with the same animations. Finer choices (Instant animations, Opponent pace) stay in Settings.
//   - Paused: a calm chip in the top bar, in the step rail's place like the opponent-action ticker ("Paused  P to play",
//     or "Paused by Ashling"); pointing at the bar shows the steps.

import { el, esc, appDialogOpen } from './util.js';
import { device } from '../common/device.js';   // R23 table: touch wording before the table's own tw-touch class is set

// plain play / pause glyphs (the table's icon set has none)
const PAUSE_IC = '<svg class="tw-ic" viewBox="0 0 24 24" aria-hidden="true"><rect x="6.5" y="5" width="3.6" height="14" rx="1" fill="currentColor" stroke="none"/><rect x="13.9" y="5" width="3.6" height="14" rx="1" fill="currentColor" stroke="none"/></svg>';
const PLAY_IC = '<svg class="tw-ic" viewBox="0 0 24 24" aria-hidden="true"><path d="M8 5.5v13l10.5-6.5z" fill="currentColor" stroke="none"/></svg>';
export { PAUSE_IC, PLAY_IC };

const SPEEDS = ['slow', 'normal', 'fast'];
const LABEL = { slow: 'Slow', normal: 'Normal', fast: 'Fast' };
/** A normal game's presets: the server's opponent pace and the table's animation speed. */
const PRESET = { slow: { pace: 'relaxed', anim: 1 }, normal: { pace: 'normal', anim: 1 }, fast: { pace: 'fast', anim: 2 } };
const PACE_TO = { relaxed: 'slow', normal: 'normal', fast: 'fast' };

export function createPace(ctx, { root, signal, send, anim, watch, isRemote, toast, onChange }) {
  const $ = s => root.querySelector(s);
  const cssHref = new URL('./pace.css', import.meta.url).href;   // its own sheet, once per document
  if (!document.querySelector('link[data-tw-pace]')) {
    const l = Object.assign(document.createElement('link'), { rel: 'stylesheet', href: cssHref });
    l.setAttribute('data-tw-pace', '');
    document.head.append(l);
  }
  let paused = false, by = '', localUntil = 0, over = false, practice = false;

  // ---------------------------------------------------------------- the group (first in the top bar; Focus / Split / All
  // is put before it when there are opponents to arrange)
  const grp = el('div', 'tw-playgrp');
  grp.setAttribute('role', 'group'); grp.setAttribute('aria-label', 'Pause and game speed');
  grp.innerHTML = `<button class="tw-pp" aria-pressed="false"></button>`
    + SPEEDS.map(v => `<button data-speed="${v}" aria-pressed="false">${LABEL[v]}</button>`).join('');
  $('.tw-topbtns').prepend(grp);
  const chip = el('div', 'tw-pausedchip');
  chip.hidden = true;
  chip.setAttribute('role', 'status'); chip.setAttribute('aria-live', 'polite');
  // in the top bar, in the step rail's place (as the opponent-action ticker does; pointing at the bar shows the rail): it
  // never covers a card or a board
  ($('.tw-ticker') || $('.tw-rail')).after(chip);

  const watching = () => !!watch?.active();
  /**
   * This table may pause: Watch the AI, or a game this computer hosts (vs the AI, or hosting friends). Not a friend's
   * table (the host pauses), not Practice (the dummy never acts; P opens the practice tools there).
   */
  const canPause = () => !over && (watching() || (!isRemote && !practice));
  const key = () => (watching() ? 'Space or P' : 'P');
  const keyHint = () => (device.touch ? '' : ` (${key()})`);   // R23 table: no keys on a phone

  function speedNow() {
    if (watching()) return watch.speed();
    return PACE_TO[ctx.settings.stops.oppPace || 'normal'] || 'normal';
  }
  function setSpeed(v) {
    if (!PRESET[v]) return;
    if (watching()) watch.setSpeed(v);
    else { ctx.settings.stops.oppPace = PRESET[v].pace; ctx.saveSettings(); }   // R8: sent in smartStops (opponent pace)
    if (anim.speed !== 0) anim.setSpeed(PRESET[v].anim);   // 0.3.3: "Instant" animations (settings) stay instant
    draw(); onChange?.();
    toast(`Speed: ${LABEL[v]}`, '', 1400);
  }
  function setPaused(p) {
    if (!canPause()) return;
    if (watching()) { watch.setPaused(p); return; }   // watch.js tells us back (onState / draw)
    paused = p; by = ctx.me || ''; localUntil = Date.now() + 2500;   // the server's echo may still show the old value a moment
    send({ type: 'settings', smartStops: { pause: p } });
    draw();
  }
  const toggle = () => setPaused(!isPaused());
  /** The action panel's line while paused and nothing is asked of you (decide.js). */
  ctx.pausedText = () => {
    const mine = watching() || !by || by === ctx.me;
    return mine ? `Paused: press Play${keyHint()} to go on` : `Paused by ${by}: the game goes on when they press Play`;
  };
  const isPaused = () => (watching() ? watch.isPaused() : paused);

  function tip(v) {
    const who = watching() ? "every player's actions" : "opponents' actions";
    return v === 'slow' ? `Slow: ${who} stay on screen longer`
      : v === 'fast' ? `Fast: ${who} move along quickly, animations 2×`
      : `Normal: ${who} stay on screen long enough to follow`;
  }
  function draw() {
    const p = isPaused();
    const pb = grp.querySelector('.tw-pp');
    pb.hidden = !canPause();
    pb.innerHTML = p ? `${PLAY_IC}<span>Play</span>` : `${PAUSE_IC}<span>Pause</span>`;
    pb.title = p ? `Play: the game goes on (${key()})` : `Pause: the game waits, AIs included, until you press Play (${key()})`;
    pb.setAttribute('aria-pressed', p ? 'true' : 'false');
    pb.classList.toggle('tw-on', p);
    const sp = speedNow();
    grp.querySelectorAll('[data-speed]').forEach(b => {
      const on = b.dataset.speed === sp;
      b.classList.toggle('tw-on', on); b.setAttribute('aria-pressed', on ? 'true' : 'false');
      b.title = tip(b.dataset.speed);
    });
    root.classList.toggle('tw-paused', p);
    const was = !!ctx.paused;
    ctx.paused = p && !over;   // the table's own "nothing arrived for a while" timers and the action panel read this
    if (was !== ctx.paused) ctx.decide?.render();   // "Ashling is thinking…" becomes "Paused…" and back
    chip.hidden = !p || over;
    if (p) {
      const mine = watching() || !by || by === ctx.me;
      chip.innerHTML = `<span class="tw-pc-in">${PAUSE_IC}<b>Paused</b>${mine ? (canPause() ? `<span>${device.touch ? 'Tap to play' : esc(key()) + ' to play'}</span>` : '') : `<span>by ${esc(by)}</span>`}</span>`;
      chip.title = mine ? 'The game waits until you press Play' : `${by} paused the game; it goes on when they press Play`;
    }
  }

  // R23 table: on a touch screen the chip says "Tap to play" (no P key): a tap on it plays, like the Play button
  chip.addEventListener('click', e => {
    if (!device.touch || !isPaused() || !canPause() || !(watching() || !by || by === ctx.me)) return;
    e.stopPropagation(); toggle();
  }, { signal });
  grp.addEventListener('click', e => {
    const b = e.target.closest('button');
    if (!b) return;
    e.stopPropagation();
    if (b.classList.contains('tw-pp')) toggle();
    else if (b.dataset.speed) setSpeed(b.dataset.speed);
  }, { signal });
  // P pauses / plays (Space in Watch the AI: watch.js); never while typing or with a modifier
  addEventListener('keydown', e => {
    if (!root.isConnected || appDialogOpen() || e.ctrlKey || e.metaKey || e.altKey || e.repeat) return;
    if (e.target.closest?.('input, textarea, select, [contenteditable="true"]')) return;
    if (e.key !== 'p' && e.key !== 'P') return;
    if (!canPause() || !ctx.state || ctx.topWindow?.()?.name === 'tw-ask') return;   // 0.3.3 (D-143): behind any other window it works (util.js windowKey)
    e.preventDefault(); e.stopPropagation();
    toggle();
  }, { capture: true, signal });

  return {
    /** {"type":"pause"} from the server (every seat; a friend's table learns the host paused). */
    onMessage(m) {
      if (!m || m.type !== 'pause' || watching()) return;
      paused = !!m.paused; by = m.by || ''; localUntil = 0;
      draw();
    },
    /**
     * Every state: "pause" while paused. A state without it does not mean Play: a decision re-sent after a reload can
     * carry a state built before the pause; Play always comes as a "pause" message (or a welcome without "pause").
     */
    onState(s) {
      if (!s) return;
      practice = !!s.practice;
      if (!watching() && s.pause?.paused && Date.now() > localUntil) { paused = true; by = s.pause.by || by; }
      draw();
    },
    /** The welcome (a reload, a rejoin, a friend joining): "pause" says whether the game is paused right now. */
    onWelcome(m) {
      if (watching() || !m) return;
      paused = !!m.pause?.paused; by = m.pause?.by || ''; localUntil = 0;
      draw();
    },
    /** Game over (or a new game at the same table). */
    gameOver(isOver) { over = !!isOver; if (over) paused = false; draw(); },
    /**
     * R21 android: the app went to the background (docs/ANDROID-PLAN.md 3.10): pause a game this table may pause (vs the
     * AI, Watch the AI, a game it hosts). No auto-resume: the player presses Play when back. True = it paused now.
     */
    pauseForBackground() {
      if (!canPause() || !ctx.state || isPaused()) return false;
      setPaused(true);
      return true;
    },
    /** Before conceding: a held game must go on, or the concession waits for Play. */
    release() { if (paused && !watching() && !isRemote) setPaused(false); },
    draw,
    isPaused,
    /** R19 finish: the animation speed the top bar's choice gives (Settings' "Instant animations" turns back to it). */
    animSpeed: () => PRESET[speedNow()]?.anim ?? 1,
  };
}
