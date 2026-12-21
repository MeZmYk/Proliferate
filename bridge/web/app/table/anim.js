// The table's animation system. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
// Rules: the game state is applied at once; visuals catch up here and never block input or replies.
// Every motion is at most 400 ms at 1x, uses only transform/opacity (individual `translate`/`scale`
// properties so they compose with layout transforms), and obeys the global speed
// (localStorage "play.speed": 0.5, 1, 2 or 0 = instant) and prefers-reduced-motion.

import { el, fmtNum } from './util.js';
import { reducedMotion } from './commander-fx.js';

export function createAnimator(root, fxLayer, signal) {
  const reduced = matchMedia('(prefers-reduced-motion: reduce)');
  let speed = readSpeed();
  const queue = [];
  let pumping = false, pumpTimer = 0;
  let trauma = 0, shakeRaf = 0;
  const shakeTarget = root.querySelector('.tw-stage') || root;

  function readSpeed() {
    const v = Number(localStorage.getItem('play.speed'));
    if ([0, 0.5, 1, 2].includes(v) && localStorage.getItem('play.speed') !== null) return v;
    // 0.3.3 (formats audit #6): never set at the table: Settings › Animation speed
    try { const a = Number(JSON.parse(localStorage.getItem('app.settings') || '{}').animSpeed); if ([0, 0.5, 1, 2].includes(a)) return a; } catch { /* default */ }
    return 1;
  }
  function setSpeed(v) { speed = v; try { localStorage.setItem('play.speed', String(v)); } catch { /* ignore */ } }

  /** Duration in ms for a base duration at 1x, after speed, backlog and reduced motion. */
  function dur(ms) {
    if (speed === 0) return 0;
    let d = Math.min(ms, 400) / speed;
    if (queue.length > 5) d /= 2;                      // backed up: go faster
    return Math.round(d);
  }
  const instant = () => speed === 0;
  // reduced motion: crossfades only, no shake. 0.3.3 (formats audit #7): Settings › Reduced motion (On / Off / System) wins
  const calm = () => { try { return reducedMotion(); } catch { return reduced.matches; } };

  /** Run fn now if instant, else queue it. fn returns its visual length in ms. Never blocks the game. */
  function enqueue(fn, label = '') {
    if (instant()) { try { fn(); } catch (e) { console.warn(e); } return; }
    queue.push({ fn, label });
    if (queue.length > 20) {                           // collapse a flood into a short summary
      const n = queue.length;
      queue.length = 0;
      queue.push({ fn: () => { toastFx(`${n} things happened`); return 200; } });
    }
    if (!pumping) pump();
  }
  function pump() {
    const item = queue.shift();
    if (!item) { pumping = false; return; }
    pumping = true;
    let len = 0;
    try { len = item.fn() || 0; } catch (e) { console.warn(e); }
    // the next visual starts while this one is still settling (overlap keeps the table lively)
    pumpTimer = setTimeout(pump, Math.max(30, len * 0.55));
  }
  /** Skip to the end of everything currently playing (any click on the table does this). */
  function finishAll() {
    for (const a of root.getAnimations({ subtree: true })) {
      if (a.effect?.getComputedTiming?.().iterations === Infinity) continue;   // ambient pulses keep going
      try { a.finish(); } catch { /* ignore */ }
    }
  }

  /** Relative-to-root rect of an element (or a DOMRect). */
  function rel(r) {
    const R = root.getBoundingClientRect();
    return { left: r.left - R.left, top: r.top - R.top, width: r.width, height: r.height, cx: r.left - R.left + r.width / 2, cy: r.top - R.top + r.height / 2 };
  }

  // ---------------------------------------------------------------- FLIP
  /** Snapshot positions of elements (Map id -> DOMRect). */
  function snapshot(map) {
    const out = new Map();
    for (const [id, e] of map) if (e.isConnected && e.offsetParent !== null) out.set(id, e.getBoundingClientRect());
    return out;
  }

  /** Slide moved elements from their old rect; fromRects may also hold "source hints" for new ones. */
  function flip(map, oldRects, hints = new Map()) {
    const d = dur(320);
    const reads = [];
    for (const [id, e] of map) {
      if (!e.isConnected || e.offsetParent === null) continue;
      reads.push([id, e, e.getBoundingClientRect()]);
    }
    for (const [id, e, now] of reads) {
      const old = oldRects.get(id) || hints.get(id);
      if (!old) {
        if (e._fresh) continue;
        e._fresh = true;
        // R19 commander (owner: no extra animation for ordinary cards): a card that appears just fades in, with a slight
        // settle; it used to pop from 55% with an overshoot
        if (d) e.animate(calm() ? [{ opacity: 0 }, { opacity: 1 }] : [{ opacity: 0, scale: '.94' }, { opacity: 1, scale: '1' }],
          { duration: dur(220), easing: 'cubic-bezier(.2,.8,.2,1)' });
        continue;
      }
      e._fresh = true;
      const dx = old.left + old.width / 2 - (now.left + now.width / 2);
      const dy = old.top + old.height / 2 - (now.top + now.height / 2);
      const s = old.width && now.width ? old.width / now.width : 1;
      if (Math.abs(dx) < 2 && Math.abs(dy) < 2 && Math.abs(s - 1) < .02) continue;
      if (!d) continue;
      if (calm()) { e.animate([{ opacity: .3 }, { opacity: 1 }], { duration: Math.min(d, 150) }); continue; }
      const far = Math.hypot(dx, dy) > 260;
      e.animate([
        { translate: `${dx}px ${dy}px`, scale: String(s), zIndex: 50 },
        ...(far ? [{ translate: `${dx * 0.12}px ${dy * 0.12 - 18}px`, scale: String(1 + (s - 1) * 0.1 + .06), offset: .75, zIndex: 50 }] : []),
        { translate: '0 0', scale: '1', zIndex: 50 },
      ], { duration: far ? dur(380) : d, easing: 'cubic-bezier(.2,.8,.2,1)' });
    }
  }

  /** A copy of a departing element flies to `to` (rect) or fades where it was. */
  function ghost(e, from, to, kind = 'fade') {
    const d = dur(kind === 'fade' ? 300 : 380);
    if (!d || !from) return;
    const g = e.cloneNode(true);
    g.classList.add('tw-ghost');
    g.classList.remove('tw-playable', 'tw-choosable', 'tw-selected', 'tw-attacking', 'tw-blocking');
    const f = rel(from);
    Object.assign(g.style, { left: f.left + 'px', top: f.top + 'px', width: f.width + 'px', height: f.height + 'px' });
    fxLayer.append(g);
    let frames;
    if (to && !calm()) {
      const t = rel(to);
      const dx = t.cx - f.cx, dy = t.cy - f.cy;
      frames = [{ translate: '0 0', scale: '1', opacity: 1 },
        { translate: `${dx * .5}px ${dy * .5 - 30}px`, scale: '.8', opacity: 1, offset: .55 },
        { translate: `${dx}px ${dy}px`, scale: '.25', opacity: 0 }];
    } else {
      frames = [{ opacity: 1, scale: '1' }, { opacity: 0, scale: calm() ? '1' : '.85', translate: calm() ? '0 0' : '0 14px' }];
    }
    g.animate(frames, { duration: d, easing: 'cubic-bezier(.4,0,.6,1)', fill: 'forwards' });
    setTimeout(() => g.remove(), d + 60);
  }

  // ---------------------------------------------------------------- effects
  function floatText(target, text, kind) {
    if (!target) return 0;
    const r = rel(target.getBoundingClientRect ? target.getBoundingClientRect() : target);
    const f = el('div', `tw-float tw-float-${kind}`, text);
    f.style.left = r.cx + 'px'; f.style.top = r.cy + 'px';
    fxLayer.append(f);
    const d = speed === 0 ? 700 : Math.max(700, 1000 / Math.max(speed, .5));
    f.animate(calm()
      ? [{ opacity: 0 }, { opacity: 1, offset: .15 }, { opacity: 1, offset: .75 }, { opacity: 0 }]
      : [{ opacity: 0, translate: '-50% -30%', scale: '.6' }, { opacity: 1, translate: '-50% -90%', scale: '1.15', offset: .15 },
        { opacity: 1, translate: '-50% -110%', scale: '1', offset: .75 }, { opacity: 0, translate: '-50% -150%', scale: '1' }],
    { duration: d, easing: 'ease-out', fill: 'forwards' });
    setTimeout(() => f.remove(), d + 50);
    return 150;
  }

  function shake(e, strength = 1) {
    const d = dur(260);
    if (!d || !e) return 0;
    if (calm()) { e.animate([{ opacity: 1 }, { opacity: .55 }, { opacity: 1 }], { duration: 200 }); return 200; }
    const a = 4 + 3 * strength;
    e.animate([{ translate: '0 0' }, { translate: `${-a}px 0` }, { translate: `${a}px 0` }, { translate: `${-a / 2}px 0` }, { translate: '0 0' }], { duration: d, easing: 'ease-out' });
    flash(e, 'tw-hit');
    return d;
  }

  function flash(e, cls) {
    if (!e) return;
    // R14 perf: force the restart reflow only when the class is still on (a whole-table layout per flash otherwise)
    if (e.classList.contains(cls)) { e.classList.remove(cls); void e.offsetWidth; }
    e.classList.add(cls);
    setTimeout(() => e.classList.remove(cls), 450);
  }

  /** Attacker leans toward its target and back (200 ms out, 150 ms back). */
  function lunge(src, dst) {
    const d = dur(350);
    if (!d || !src || !dst || calm()) return 0;
    const a = src.getBoundingClientRect(), b = dst.getBoundingClientRect();
    const dx = (b.left + b.width / 2) - (a.left + a.width / 2), dy = (b.top + b.height / 2) - (a.top + a.height / 2);
    const len = Math.hypot(dx, dy) || 1, k = Math.min(46, len * .3) / len;
    src.animate([{ translate: '0 0', zIndex: 40 }, { translate: `${dx * k}px ${dy * k}px`, scale: '1.08', offset: .57, zIndex: 40 }, { translate: '0 0', scale: '1', zIndex: 40 }],
      { duration: d, easing: 'cubic-bezier(.3,.7,.4,1)' });
    return d * .6;
  }

  // R19 commander (owner #14): the resolve burst (a gold pop where a stack item had been) is gone: no flourish for ordinary cards.

  /** A card image swoops from a rect to another (opponent casts a spell from a hidden hand). */
  function swoop(e, fromRect) {
    const d = dur(340);
    if (!d || !e || !fromRect || calm()) return 0;
    const now = e.getBoundingClientRect();
    const dx = fromRect.left + fromRect.width / 2 - (now.left + now.width / 2), dy = fromRect.top + fromRect.height / 2 - (now.top + now.height / 2);
    e.animate([{ translate: `${dx}px ${dy}px`, scale: '.3', opacity: 0, zIndex: 60 }, { translate: `${dx * .2}px ${dy * .2}px`, scale: '1.12', opacity: 1, offset: .7, zIndex: 60 }, { translate: '0 0', scale: '1', opacity: 1, zIndex: 60 }],
      { duration: d, easing: 'cubic-bezier(.2,.8,.2,1)' });
    e._fresh = true;
    return d;
  }

  /** Count a number up/down inside an element. */
  function ticker(node, from, to) {
    if (!node) return;
    node._tickTo = to;
    const delta = Math.abs(to - from);
    const d = speed === 0 || calm() ? 0 : Math.min(500, 300 + delta * 15) / Math.max(speed, .5);
    // R14 perf: the restart reflow only when a previous count's class is still on (it forced a whole-table layout per life change)
    if (node.classList.contains('tw-up') || node.classList.contains('tw-down')) { node.classList.remove('tw-up', 'tw-down'); void node.offsetWidth; }
    node.classList.add(to > from ? 'tw-up' : 'tw-down');
    setTimeout(() => node.classList.remove('tw-up', 'tw-down'), 700);
    if (!d) { node.textContent = fmtNum(to); return; }   // R14 table: 1,234 / 1.2M
    const t0 = performance.now();
    const step = t => {
      if (node._tickTo !== to) return;                 // a newer change took over
      const k = Math.min(1, (t - t0) / d);
      const eased = 1 - Math.pow(1 - k, 3);
      node.textContent = fmtNum(Math.round(from + (to - from) * eased));
      if (k < 1) requestAnimationFrame(step);
    };
    requestAnimationFrame(step);
  }

  /** Screen shake with a trauma model (offset = max * trauma^2, decaying). Only for big hits on you. */
  function addTrauma(amount) {
    if (calm() || speed === 0) return;
    trauma = Math.min(1, trauma + amount);
    if (shakeRaf) return;
    let last = performance.now();
    const tick = t => {
      const dt = (t - last) / 1000; last = t;
      trauma = Math.max(0, trauma - dt * 1.6);
      const s = trauma * trauma, max = 14;
      if (s <= 0.001) { shakeTarget.style.translate = ''; shakeTarget.style.rotate = ''; shakeRaf = 0; return; }
      const x = max * s * (Math.random() * 2 - 1), y = max * s * (Math.random() * 2 - 1), r = 0.6 * s * (Math.random() * 2 - 1);
      shakeTarget.style.translate = `${x.toFixed(1)}px ${y.toFixed(1)}px`;
      shakeTarget.style.rotate = `${r.toFixed(2)}deg`;
      shakeRaf = requestAnimationFrame(tick);
    };
    shakeRaf = requestAnimationFrame(tick);
  }

  /** Big centred banner (turn changes). Never blocks input. */
  function banner(text, sub = '', kind = '') {
    const b = el('div', `tw-turnbanner ${kind}`, `<b>${text}</b>${sub ? `<span>${sub}</span>` : ''}`);
    fxLayer.append(b);
    const d = speed === 0 ? 600 : Math.min(900, 800 / Math.max(speed, .5));
    b.animate(calm() ? [{ opacity: 0 }, { opacity: 1, offset: .2 }, { opacity: 1, offset: .75 }, { opacity: 0 }]
      : [{ opacity: 0, scale: '.92', translate: '-50% -50%' }, { opacity: 1, scale: '1', translate: '-50% -50%', offset: .2 },
        { opacity: 1, scale: '1', translate: '-50% -50%', offset: .75 }, { opacity: 0, scale: '1.04', translate: '-50% -50%' }],
    { duration: d, easing: 'ease-out', fill: 'forwards' });
    setTimeout(() => b.remove(), d + 50);
    return 250;
  }

  function toastFx(text) { banner(text, '', 'tw-small'); }

  // R19 commander: the commander entrance moved to commander-fx.js (the card shown large with its colours' swirl).

  signal.addEventListener('abort', () => { clearTimeout(pumpTimer); cancelAnimationFrame(shakeRaf); queue.length = 0; });

  return {
    get speed() { return speed; }, setSpeed, dur, instant, calm, enqueue, finishAll, snapshot, flip, ghost,
    floatText, shake, flash, lunge, swoop, ticker, addTrauma, banner, rel,
  };
}
