// Commander entrance (R19 commander, owner fix #4). Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
//
// When ANY player's commander is cast (or put onto the battlefield without being cast), its full card is shown large in
// the middle of the table for about 2 seconds, wrapped in a swirl themed by its colour identity, then it shrinks back to
// where it now is (the stack or the battlefield). It is the ONLY special display the table plays for a card: ordinary
// cards just appear in the stack window and resolve (owner, R19 #14).
//
// Elements (all drawn here, original; no mana symbols, no copied effects):
//   W  light: a warm ribbon of light, twinkling motes, slow soft rays behind the card
//   U  water: a translucent rippling ribbon, droplets flung off its head
//   B  shadow: a ribbon of smoke with a violet rim, curling wisps
//   R  fire: a flame ribbon (deep red to white-gold core), embers rising, flickering tongues
//   G  nature: a vine with leaves along it, loose leaves fluttering away
//   C  colourless: a glass thread carrying turning crystal shards, glints and a sheen across the card
// Multicolour: one strand per colour, braided (each strand orbits on its own tilted ring, so they cross). 4 colours:
// three strands plus the fourth colour as an accent stream; 5 colours: three strands, two accent streams. Every 4- and
// 5-colour identity also gets a thin halo ring segmented in all its colours, so it never reads like a 3-colour one.
//
// Never blocks: pointer-events none, nothing waits for it; a click or key anywhere on the table sends it home at once.
// Respects prefers-reduced-motion and the app's Reduced motion setting (a still image fades in and out), the table's
// animation speed (Instant = no entrance) and the "Commander entrance" setting: Full (~2 s) / Short (~1.1 s) / Off.
// Only transform/opacity change on DOM nodes; the swirl is two small canvases (behind and in front of the card) drawn
// with pre-rendered sprites, so a frame is a few hundred drawImage/stroke calls.

import { imageUrl, cachedUrl, largeUrl } from './images.js';
import { play as playSound } from '../common/audio.js';

const ORDER = ['W', 'U', 'B', 'R', 'G'];
const NAMES = { W: 'white', U: 'blue', B: 'black', R: 'red', G: 'green', C: 'colourless' };
const EL = {
  W: { core: [255, 248, 228], glow: [255, 210, 130] },
  U: { core: [165, 222, 255], glow: [38, 128, 238] },
  B: { core: [196, 146, 246], glow: [112, 52, 176] },
  R: { core: [255, 228, 150], glow: [255, 92, 30] },
  G: { core: [176, 238, 124], glow: [56, 156, 66] },
  C: { core: [236, 243, 252], glow: [150, 186, 216] },
};
const TIMING = { full: [420, 1080, 500], short: [260, 440, 400] };   // in, hold, out (ms at 1x)
const PREF_KEY = 'app.settings';

/** The effect brings its own small stylesheet (once per document). */
function ensureCss() {
  if (document.querySelector('link[data-tw-cfx]')) return;
  const l = Object.assign(document.createElement('link'), { rel: 'stylesheet', href: new URL('./commander-fx.css', import.meta.url).href });
  l.setAttribute('data-tw-cfx', '');
  document.head.append(l);
}

/** The player's choice: 'full' | 'short' | 'off' (app.settings.cmdEntrance, shared with Settings › Display). */
export function entranceMode() {
  try { const v = JSON.parse(localStorage.getItem(PREF_KEY) || '{}')?.cmdEntrance; return v === 'short' || v === 'off' ? v : 'full'; } catch { return 'full'; }
}
export function setEntranceMode(v) {
  try {
    const s = JSON.parse(localStorage.getItem(PREF_KEY) || '{}') || {};
    s.cmdEntrance = v === 'short' || v === 'off' ? v : 'full';
    localStorage.setItem(PREF_KEY, JSON.stringify(s));
  } catch { /* private mode */ }
}
/** Reduced motion: the system setting, unless the app says otherwise (Settings › Accessibility: On / Off / System). */
export function reducedMotion() {
  const h = document.documentElement.classList;
  if (h.contains('motion-ok')) return false;
  if (h.contains('reduce-motion')) return true;
  return matchMedia('(prefers-reduced-motion: reduce)').matches;
}

/**
 * Which strands a colour identity braids: {strands, accents, halo, glow}. Mono: two strands of its element; 2-3
 * colours: one strand each; 4: three strands + the colour after the missing one (WUBRG wheel) as an accent; 5: blue,
 * red and green strands with white and black accents. Each 4-colour identity gets a different strand triple.
 */
export function strandPlan(identity) {
  const cols = ORDER.filter(c => (identity || []).includes(c));
  if (!cols.length) return { strands: ['C', 'C', 'C'], accents: [], halo: false, glow: ['C'], cols };
  if (cols.length === 1) return { strands: [cols[0], cols[0]], accents: [], halo: false, glow: cols, cols };
  if (cols.length <= 3) return { strands: cols, accents: [], halo: false, glow: cols, cols };
  if (cols.length === 4) {
    const missing = ORDER.find(c => !cols.includes(c));
    const accent = ORDER[(ORDER.indexOf(missing) + 1) % 5];
    return { strands: cols.filter(c => c !== accent), accents: [accent], halo: true, glow: cols, cols };
  }
  return { strands: ['U', 'R', 'G'], accents: ['W', 'B'], halo: true, glow: cols, cols };
}
export const identityName = cols => !cols.length ? 'colourless' : cols.map(c => NAMES[c]).join('-');

// ---------------------------------------------------------------- deterministic random (frames can be replayed)
function rng(seed) {
  let s = seed >>> 0 || 1;
  return () => { s ^= s << 13; s >>>= 0; s ^= s >> 17; s ^= s << 5; s >>>= 0; return s / 4294967296; };
}

// ---------------------------------------------------------------- sprites (drawn once per page)
const sprites = new Map();
const rgba = (c, a) => `rgba(${c[0]},${c[1]},${c[2]},${a})`;
function sprite(key, size, draw) {
  let s = sprites.get(key);
  if (!s) {
    s = document.createElement('canvas');
    s.width = s.height = size;
    draw(s.getContext('2d'), size);
    sprites.set(key, s);
  }
  return s;
}
const dotSprite = k => sprite('dot' + k, 64, (g, n) => {
  const { core, glow } = EL[k];
  const gr = g.createRadialGradient(n / 2, n / 2, 0, n / 2, n / 2, n / 2);
  gr.addColorStop(0, 'rgba(255,255,255,1)'); gr.addColorStop(.18, rgba(core, .95)); gr.addColorStop(.45, rgba(glow, .35)); gr.addColorStop(1, rgba(glow, 0));
  g.fillStyle = gr; g.fillRect(0, 0, n, n);
});
const smokeSprite = () => sprite('smoke', 96, (g, n) => {   // a soft, slightly stretched puff (drawn along the strand)
  const r = rng(7);
  g.translate(n / 2, n / 2); g.scale(1, .7);
  for (let i = 0; i < 4; i++) {
    const x = (r() - .5) * n * .22, y = (r() - .5) * n * .16, rad = n * (.3 + r() * .14);
    const gr = g.createRadialGradient(x, y, 0, x, y, rad);
    gr.addColorStop(0, 'rgba(18,5,30,.3)'); gr.addColorStop(.55, 'rgba(24,8,40,.14)'); gr.addColorStop(1, 'rgba(24,8,40,0)');
    g.fillStyle = gr; g.fillRect(-n / 2, -n / 2 / .7, n, n / .7);
  }
});
const wispSprite = () => sprite('wisp', 64, (g, n) => {   // the violet light that keeps smoke readable on navy
  const gr = g.createRadialGradient(n / 2, n / 2, 0, n / 2, n / 2, n / 2);
  gr.addColorStop(0, 'rgba(150,90,220,.2)'); gr.addColorStop(.5, 'rgba(130,70,200,.1)'); gr.addColorStop(1, 'rgba(130,70,200,0)');
  g.fillStyle = gr; g.fillRect(0, 0, n, n);
});
const leafSprite = v => sprite('leaf' + v, 48, (g, n) => {
  const light = v ? [196, 240, 120] : [150, 222, 104], dark = v ? [70, 140, 52] : [42, 118, 58];
  g.translate(n / 2, n / 2);
  const gr = g.createLinearGradient(-n * .4, -n * .2, n * .4, n * .2);
  gr.addColorStop(0, rgba(light, 1)); gr.addColorStop(1, rgba(dark, 1));
  g.fillStyle = gr;
  g.beginPath(); g.moveTo(-n * .44, 0);
  g.bezierCurveTo(-n * .2, -n * .3, n * .22, -n * .26, n * .46, 0);
  g.bezierCurveTo(n * .22, n * .26, -n * .2, n * .3, -n * .44, 0);
  g.fill();
  g.strokeStyle = 'rgba(235,255,210,.55)'; g.lineWidth = 1.2;
  g.beginPath(); g.moveTo(-n * .4, 0); g.quadraticCurveTo(0, -n * .03, n * .42, 0); g.stroke();
});
const shardSprite = v => sprite('shard' + v, 48, (g, n) => {
  g.translate(n / 2, n / 2);
  const p = v ? [[0, -.46], [.2, -.05], [0, .42], [-.16, .02]] : [[0, -.36], [.26, 0], [0, .46], [-.22, -.06]];
  const P = p.map(([x, y]) => [x * n, y * n]);
  g.fillStyle = 'rgba(214,232,246,.95)';
  g.beginPath(); g.moveTo(...P[0]); g.lineTo(...P[1]); g.lineTo(...P[2]); g.closePath(); g.fill();
  g.fillStyle = 'rgba(120,150,178,.95)';
  g.beginPath(); g.moveTo(...P[0]); g.lineTo(...P[3]); g.lineTo(...P[2]); g.closePath(); g.fill();
  g.strokeStyle = 'rgba(255,255,255,.9)'; g.lineWidth = 1;
  g.beginPath(); g.moveTo(...P[0]); g.lineTo(...P[1]); g.lineTo(...P[2]); g.lineTo(...P[3]); g.closePath(); g.stroke();
  g.beginPath(); g.moveTo(...P[0]); g.lineTo(...P[2]); g.stroke();
});
const dropSprite = () => sprite('drop', 32, (g, n) => {
  const gr = g.createRadialGradient(n * .4, n * .38, 0, n / 2, n / 2, n / 2);
  gr.addColorStop(0, 'rgba(255,255,255,.95)'); gr.addColorStop(.25, 'rgba(170,225,255,.9)'); gr.addColorStop(.7, 'rgba(50,140,235,.55)'); gr.addColorStop(1, 'rgba(40,120,230,0)');
  g.fillStyle = gr; g.beginPath(); g.arc(n / 2, n / 2, n / 2, 0, 6.2832); g.fill();
});
const starSprite = () => sprite('star', 64, (g, n) => {
  g.translate(n / 2, n / 2);
  const gr = g.createRadialGradient(0, 0, 0, 0, 0, n / 2);
  gr.addColorStop(0, 'rgba(255,255,255,1)'); gr.addColorStop(.25, 'rgba(225,240,255,.5)'); gr.addColorStop(1, 'rgba(200,225,255,0)');
  g.fillStyle = gr;
  for (const a of [0, Math.PI / 2]) {
    g.save(); g.rotate(a); g.beginPath();
    g.moveTo(-n / 2, 0); g.quadraticCurveTo(0, -n * .05, n / 2, 0); g.quadraticCurveTo(0, n * .05, -n / 2, 0); g.fill(); g.restore();
  }
  g.beginPath(); g.arc(0, 0, n * .1, 0, 6.2832); g.fill();
});
const flameSprite = () => sprite('flame', 64, (g, n) => {
  g.translate(n / 2, n * .62);
  const gr = g.createRadialGradient(0, 0, 0, 0, -n * .1, n * .5);
  gr.addColorStop(0, 'rgba(255,245,200,.95)'); gr.addColorStop(.3, 'rgba(255,170,60,.8)'); gr.addColorStop(.7, 'rgba(230,60,20,.35)'); gr.addColorStop(1, 'rgba(200,30,10,0)');
  g.fillStyle = gr;
  g.beginPath(); g.moveTo(0, -n * .58);
  g.bezierCurveTo(n * .2, -n * .3, n * .3, -n * .02, 0, n * .3);
  g.bezierCurveTo(-n * .3, -n * .02, -n * .2, -n * .3, 0, -n * .58); g.fill();
});
/** The coloured glow behind the card: a soft conic wheel of the identity's colours (radial for one colour). */
function glowSprite(cols, size) {
  const key = 'glow' + cols.join('') + size;
  return sprite(key, size, (g, n) => {
    const c = n / 2;
    if (cols.length === 1 || typeof g.createConicGradient !== 'function') {
      const gr = g.createRadialGradient(c, c, 0, c, c, c);
      const k = EL[cols[0]].glow;
      gr.addColorStop(0, rgba(k, .9)); gr.addColorStop(.45, rgba(k, .45)); gr.addColorStop(1, rgba(k, 0));
      g.fillStyle = gr; g.fillRect(0, 0, n, n); return;
    }
    const cg = g.createConicGradient(0, c, c);
    const list = [...cols, cols[0]];
    list.forEach((k, i) => cg.addColorStop(i / (list.length - 1), rgba(EL[k].glow, 1)));
    g.fillStyle = cg; g.fillRect(0, 0, n, n);
    g.globalCompositeOperation = 'destination-in';
    const m = g.createRadialGradient(c, c, 0, c, c, c);
    m.addColorStop(0, 'rgba(0,0,0,.85)'); m.addColorStop(.45, 'rgba(0,0,0,.45)'); m.addColorStop(1, 'rgba(0,0,0,0)');
    g.fillStyle = m; g.fillRect(0, 0, n, n);
  });
}

// ---------------------------------------------------------------- easing
const clamp01 = v => v < 0 ? 0 : v > 1 ? 1 : v;
const easeOut = k => 1 - Math.pow(1 - k, 3);
const easeIn = k => k * k * k;
const easeInOut = k => k < .5 ? 4 * k * k * k : 1 - Math.pow(-2 * k + 2, 3) / 2;
const backOut = k => { const s = 1.2; return 1 + (s + 1) * Math.pow(k - 1, 3) + s * Math.pow(k - 1, 2); };

/**
 * Play one entrance in `host` (an element covering the table; it gets a child layer that removes itself).
 * card: {id, name, set, collectorNumber, art, colorIdentity|colors}. opts: {mode 'full'|'short', speed (anim speed:
 * 0.5 | 1 | 2), reduced, who (caption, e.g. "Ashling's commander"), targetRect() -> DOMRect|null (where the card goes
 * at the end), sound (play the stinger), freeze (ms: draw that moment and stop, for the preview page), seed, signal}.
 * Returns {done: Promise, skip()}.
 */
export function playEntrance(host, card, opts = {}) {
  const mode = opts.mode === 'short' ? 'short' : 'full';
  const sp = opts.speed >= 2 ? .8 : opts.speed > 0 && opts.speed <= .5 ? 1.2 : 1;
  let [tIn, tHold, tOut] = TIMING[mode].map(v => Math.round(v * sp));
  const reduced = !!opts.reduced;
  ensureCss();
  if (reduced) { tIn = 260; tHold = mode === 'short' ? 560 : 900; tOut = 260; }
  const ident = Array.isArray(card.colorIdentity) ? card.colorIdentity : (card.colors || []);
  const plan = strandPlan(ident);
  const R = rng(opts.seed ?? ((card.id || 1) * 2654435761));

  // ---- DOM
  const layer = document.createElement('div');
  layer.className = 'tw-cfx' + (reduced ? ' tw-cfx-calm' : '');
  layer.setAttribute('aria-hidden', 'true');
  layer.innerHTML = '<div class="tw-cfx-dim"></div><canvas class="tw-cfx-back"></canvas><div class="tw-cfx-card"><div class="tw-cfx-face"><img alt="" draggable="false" decoding="async"><div class="tw-cfx-fallback"></div><i class="tw-cfx-sheen"></i></div></div><canvas class="tw-cfx-front"></canvas><div class="tw-cfx-cap"></div>';
  host.append(layer);
  const dim = layer.querySelector('.tw-cfx-dim'), cardEl = layer.querySelector('.tw-cfx-card'), face = layer.querySelector('.tw-cfx-face');
  const img = layer.querySelector('img'), cap = layer.querySelector('.tw-cfx-cap'), sheen = layer.querySelector('.tw-cfx-sheen');
  const back = layer.querySelector('.tw-cfx-back'), front = layer.querySelector('.tw-cfx-front');
  const fb = layer.querySelector('.tw-cfx-fallback');
  fb.innerHTML = `<b></b><span></span>`;
  fb.firstChild.textContent = card.name || 'Commander';
  fb.lastChild.textContent = [...(card.supertypes || []), ...(card.types || [])].join(' ');
  cap.innerHTML = '<small>Commander</small><b></b>';
  cap.lastChild.textContent = opts.who || '';
  if (!opts.who) cap.lastChild.remove();
  const domCol = EL[plan.cols[0] || 'C'].glow;
  layer.style.setProperty('--cfx-glow', rgba(domCol, .55));
  layer.style.setProperty('--cfx-glow2', rgba(EL[plan.cols[plan.cols.length - 1] || 'C'].glow, .4));
  if (plan.cols.length === 0) layer.classList.add('tw-cfx-c');

  // ---- geometry (layer coordinates)
  const lw = host.clientWidth || innerWidth, lh = host.clientHeight || innerHeight;
  // R21 mtable: an upright phone / tablet gives the card 62% of its width (40% of a wide screen read as a stamp at 390 px)
  const Hc = Math.round(Math.max(lw < lh ? 0 : 240, Math.min(lh * .54, 620, lw * (lw < lh ? .62 : .4) * 88 / 63)));
  const Wc = Math.round(Hc * 63 / 88);
  const cx = lw / 2, cy = lh * .47;
  Object.assign(cardEl.style, { width: Wc + 'px', height: Hc + 'px', left: (cx - Wc / 2) + 'px', top: (cy - Hc / 2) + 'px' });
  cap.style.top = (cy + Hc / 2 + Math.max(10, Hc * .04)) + 'px';
  const CW = Math.round(Math.min(lw, Hc * 3)), CH = Math.round(Math.min(lh, Hc * 2.1));
  const dpr = Math.min(1.5, window.devicePixelRatio || 1);
  for (const cv of [back, front]) {
    cv.width = Math.round(CW * dpr); cv.height = Math.round(CH * dpr);
    Object.assign(cv.style, { width: CW + 'px', height: CH + 'px', left: (cx - CW / 2) + 'px', top: (cy - CH / 2) + 'px' });
  }
  const gB = back.getContext('2d'), gF = front.getContext('2d');
  gB.setTransform(dpr, 0, 0, dpr, 0, 0); gF.setTransform(dpr, 0, 0, dpr, 0, 0);
  const ox = CW / 2, oy = CH / 2;   // the card's centre on the canvases

  // ---- strands: each on its own tilted ring around the card (they cross: a braid)
  const n = plan.strands.length;
  const baseTilt = -.95;   // radians: the ring's long axis follows the card's diagonal
  const strands = plan.strands.map((k, i) => ({
    k, i,
    // rings wider than the card (half-width .36 Hc), so every strand shows on both sides of it, never hidden behind
    tilt: baseTilt + (n === 1 ? 0 : (i / (n - 1) - .5) * (n >= 3 ? 1.0 : .65)),
    a: Hc * (.72 + (i % 2) * .05), b: Hc * (.27 + ((i + 1) % 3) * .03),
    phase: i / n * Math.PI * 2 + R() * .3,
    wob: R() * 6.28,
    width: Hc * ({ W: .021, U: .028, B: .026, R: .026, G: .015, C: .011 }[k]),
    emit: 0,
  }));
  const haloCols = plan.halo ? plan.glow : [];
  const parts = [], accEmit = [];
  const MAX_PARTS = 300;
  let theta = 0, lastT = 0;

  function ringPoint(s, th, scale) {
    const x0 = Math.cos(th) * s.a * scale, y0 = Math.sin(th) * s.b * scale;
    const c = Math.cos(s.tilt), sn = Math.sin(s.tilt);
    return [ox + x0 * c - y0 * sn, oy + x0 * sn + y0 * c, Math.sin(th) > 0];
  }

  function spawn(k, x, y, front, tx, ty, env) {
    if (parts.length >= MAX_PARTS) return;
    const p = { k, x, y, front, age: 0, rot: R() * 6.28, vr: (R() - .5) * 4, seed: R() * 6.28, v: R() < .5 ? 0 : 1 };
    const out = Math.hypot(x - ox, y - oy) || 1, nx = (x - ox) / out, ny = (y - oy) / out;
    const u = Hc / 520;   // speeds scale with the card
    if (k === 'W') Object.assign(p, { vx: nx * (20 + R() * 40) * u + tx * 20, vy: ny * (20 + R() * 40) * u + ty * 20, life: .7 + R() * .6, size: (5 + R() * 9) * u });
    else if (k === 'U') Object.assign(p, { vx: tx * (90 + R() * 80) * u + nx * 40 * u, vy: ty * (90 + R() * 80) * u + ny * 30 * u - 40 * u, life: .55 + R() * .4, size: (5 + R() * 7) * u, grav: 420 * u });
    else if (k === 'B') Object.assign(p, { vx: nx * (14 + R() * 26) * u + tx * 18, vy: ny * (10 + R() * 20) * u - 16 * u, life: .8 + R() * .6, size: (30 + R() * 34) * u, curl: (R() - .5) * 3 });
    else if (k === 'R') Object.assign(p, { vx: tx * 30 * u + (R() - .5) * 40 * u, vy: -(70 + R() * 110) * u, life: .45 + R() * .5, size: (2.2 + R() * 3) * u, flame: R() < .22 });
    else if (k === 'G') Object.assign(p, { vx: tx * (50 + R() * 50) * u + nx * 30 * u, vy: ty * (40 + R() * 40) * u + 10 * u, life: .9 + R() * .6, size: (14 + R() * 10) * u, grav: 60 * u });
    else Object.assign(p, { vx: nx * (40 + R() * 60) * u, vy: ny * (40 + R() * 60) * u, life: .5 + R() * .5, size: (8 + R() * 10) * u, glint: R() < .45 });
    p.env = env;
    parts.push(p);
  }

  // ---- one frame at time t (ms since start)
  let outStart = tIn + tHold, outDur = tOut, total = tIn + tHold + tOut;
  let targetR = null, flyDx = 0, flyDy = 0, flyS = .3;
  function phase(t) {
    const kin = clamp01(t / tIn);
    const kout = clamp01((t - outStart) / outDur);
    return { kin, kout, env: easeOut(kin) * (1 - easeIn(kout)) };
  }
  function step(t) {
    const dt = Math.min(.05, Math.max(0, (t - lastT) / 1000));
    lastT = t;
    const { kin, kout, env } = phase(t);
    // ring scale: gathers in (vortex), breathes, then collapses into the card as it leaves
    const scale = reduced ? 1 : (1 + .6 * (1 - easeOut(kin))) * (1 - .3 * easeIn(kout)) * (1 + .02 * Math.sin(t / 260));
    const spin = (reduced ? 0 : (3.4 + 5.5 * (1 - easeOut(kin)) + 3 * kout));   // rad/s
    theta += spin * dt;
    // particles: emitted at each strand's head (and accent streams around the ring) while the swirl is alive
    if (!reduced && kout < .55) {
      for (const s of strands) {
        const rate = { W: 46, U: 34, B: 20, R: 60, G: 18, C: 16 }[s.k] * (plan.strands.length > 2 ? .75 : 1);
        s.emit += rate * dt * Math.max(.25, env);
        while (s.emit >= 1) {
          s.emit -= 1;
          const th = theta + s.phase;
          const [x, y, fr] = ringPoint(s, th, scale);
          const [x2, y2] = ringPoint(s, th + .05, scale);
          const tl = Math.hypot(x2 - x, y2 - y) || 1;
          spawn(s.k, x, y, fr, (x2 - x) / tl, (y2 - y) / tl, env);
        }
      }
      plan.accents.forEach((k, j) => {
        accEmit[j] = (accEmit[j] || 0) + 26 * dt * Math.max(.25, env);
        while (accEmit[j] >= 1) {
          accEmit[j] -= 1;
          const s = strands[(R() * strands.length) | 0];
          const th = R() * 6.2832;
          const [x, y, fr] = ringPoint(s, th, scale * (1.05 + R() * .2));
          spawn(k, x, y, fr, -Math.sin(th), Math.cos(th), env);
        }
      });
    }
    for (let i = parts.length - 1; i >= 0; i--) {
      const p = parts[i];
      p.age += dt;
      if (p.age >= p.life) { parts.splice(i, 1); continue; }
      if (p.grav) p.vy += p.grav * dt;
      if (p.curl) { const c = Math.cos(p.curl * dt), s = Math.sin(p.curl * dt); const vx = p.vx * c - p.vy * s; p.vy = p.vx * s + p.vy * c; p.vx = vx; }
      if (p.k === 'G') p.x += Math.sin(p.seed + p.age * 7) * 22 * dt * (Hc / 520);
      p.x += p.vx * dt; p.y += p.vy * dt; p.rot += p.vr * dt;
    }
    return { kin, kout, env, scale };
  }

  function drawGlow(g, env, t) {
    const size = Math.round(Hc * 1.9);
    const spr = glowSprite(plan.glow, 256);
    g.save();
    g.globalCompositeOperation = 'lighter';
    g.globalAlpha = .5 * env;
    g.translate(ox, oy); g.rotate(t / 1600); g.scale(1, .82);
    g.drawImage(spr, -size / 2, -size / 2, size, size);
    g.restore();
    if (plan.strands.includes('W') || plan.accents.includes('W')) {   // white: slow soft rays behind the card
      g.save(); g.globalCompositeOperation = 'lighter'; g.translate(ox, oy); g.rotate(t / 4200);
      const L = Hc * .95;
      for (let i = 0; i < 12; i++) {
        const a = i / 12 * 6.2832, w = .07 + (i % 3) * .025;
        const gr = g.createLinearGradient(0, 0, Math.cos(a) * L, Math.sin(a) * L);
        gr.addColorStop(0, `rgba(255,236,190,${.2 * env})`); gr.addColorStop(1, 'rgba(255,236,190,0)');
        g.fillStyle = gr; g.beginPath(); g.moveTo(0, 0);
        g.lineTo(Math.cos(a - w) * L, Math.sin(a - w) * L); g.lineTo(Math.cos(a + w) * L, Math.sin(a + w) * L); g.closePath(); g.fill();
      }
      g.restore();
    }
  }

  function drawHalo(g, env, t, frontSide, scale) {
    if (!haloCols.length) return;
    const a = Hc * .78 * scale, b = Hc * .2 * scale, tilt = baseTilt + .5 * Math.sin(t / 900);
    const segs = 60;
    g.save(); g.globalCompositeOperation = 'lighter'; g.lineCap = 'round';
    g.translate(ox, oy); g.rotate(tilt);
    for (let i = 0; i < segs; i++) {
      const th0 = i / segs * 6.2832 + t / 700, th1 = th0 + 6.2832 / segs * 1.02;
      if ((Math.sin((th0 + th1) / 2) > 0) !== frontSide) continue;
      const k = haloCols[Math.floor(((i / segs) * haloCols.length * 2)) % haloCols.length];
      g.strokeStyle = rgba(EL[k].core, .55 * env); g.lineWidth = Math.max(1, Hc * .004);
      g.beginPath(); g.moveTo(Math.cos(th0) * a, Math.sin(th0) * b); g.lineTo(Math.cos(th1) * a, Math.sin(th1) * b); g.stroke();
    }
    g.restore();
  }

  function drawStrand(s, gBack, gFront, env, t, scale) {
    const N = 44, span = reduced ? 4.6 : 4.2 + .6 * Math.sin(t / 500 + s.wob);   // the strand covers ~2/3 of its ring
    const head = theta + s.phase;
    const pts = [];
    for (let j = 0; j <= N; j++) {
      const u = j / N, th = head - u * span;
      const [x, y, fr] = ringPoint(s, th, scale);
      pts.push([x, y, fr, u, th]);
    }
    // drawn in short runs (3 segments, butt caps): additive passes never double up at the joints
    for (const side of [false, true]) {
      const g = side ? gFront : gBack;
      g.save(); g.lineCap = 'butt'; g.lineJoin = 'round';
      let run = [];
      const flush = j => {
        if (run.length > 1) {
          const mid = run[(run.length / 2) | 0], u = mid[3], taper = Math.pow(1 - u, .75);
          // in front of the card the strand steps back a little, so the card stays readable
          const over = side && Math.abs(mid[0] - ox) < Wc / 2 && Math.abs(mid[1] - oy) < Hc / 2;
          const alpha = Math.pow(1 - u, 1.15) * env * (side ? (over ? .6 : 1) : .72);
          if (alpha >= .01) segment(g, s, run, s.width * (.35 + .65 * taper), alpha, u, t, j);
        }
        run = [];
      };
      for (let j = 0; j < N; j++) {
        const p = pts[j], q = pts[j + 1];
        const on = Math.sin((p[4] + q[4]) / 2) > 0;
        if (on !== side) { flush(j); continue; }
        if (!run.length) run.push(p);
        run.push(q);
        if (run.length > 3) { flush(j); run.push(q); }
      }
      flush(N);
      g.restore();
    }
    // leaves ride along the vine; crystal shards ride along the glass thread
    if (s.k === 'G' || s.k === 'C') {
      const every = s.k === 'G' ? 4 : 5;
      for (let j = 2; j < N; j += every) {
        const p = pts[j], q = pts[j + 1];
        const g = p[2] ? gFront : gBack;
        const u = p[3], alpha = Math.pow(1 - u, 1.1) * env;
        if (alpha < .03) continue;
        const ang = Math.atan2(q[1] - p[1], q[0] - p[0]);
        g.save(); g.globalAlpha = alpha * (p[2] ? 1 : .7); g.translate(p[0], p[1]);
        if (s.k === 'G') {
          const side = (j / every) % 2 ? 1 : -1, sz = Hc * .05 * (.55 + .45 * (1 - u));
          g.rotate(ang + side * .9); g.translate(sz * .45, 0);
          g.drawImage(leafSprite(j % 3 === 0 ? 1 : 0), -sz / 2, -sz / 2, sz, sz);
        } else {
          const sz = Hc * .045 * (.6 + .4 * (1 - u));
          g.rotate(ang + t / 300 + j);
          g.globalCompositeOperation = 'source-over';
          g.drawImage(shardSprite(j % 2), -sz / 2, -sz / 2, sz, sz);
        }
        g.restore();
      }
    }
    // the head: a brighter bead of the element
    const hp = pts[0], hg = hp[2] ? gFront : gBack;
    const hs = Hc * ({ W: .09, U: .07, B: .06, R: .1, G: .05, C: .07 }[s.k]);
    hg.save(); hg.globalCompositeOperation = 'lighter'; hg.globalAlpha = env * .9;
    hg.drawImage(s.k === 'R' ? flameSprite() : s.k === 'C' ? starSprite() : dotSprite(s.k), hp[0] - hs / 2, hp[1] - hs / 2, hs, hs);
    hg.restore();
  }

  function segment(g, s, P, w, alpha, u, t, j) {
    const line = (style, width, comp = 'lighter', off) => {
      g.globalCompositeOperation = comp; g.strokeStyle = style; g.lineWidth = width;
      g.beginPath();
      P.forEach((p, i) => { const o = off ? off(p, i) : null; const x = p[0] + (o ? o[0] : 0), y = p[1] + (o ? o[1] : 0); if (i) g.lineTo(x, y); else g.moveTo(x, y); });
      g.stroke();
    };
    const { core, glow } = EL[s.k];
    if (s.k === 'W') {
      line(rgba(glow, alpha * .2), w * 4.6);
      line(rgba(glow, alpha * .55), w * 2);
      line(rgba(core, alpha), w * .85);
    } else if (s.k === 'U') {
      // the ribbon, and a bright crest rippling along it
      const crest = (p, i) => {
        const q = P[Math.min(P.length - 1, i + 1)], r = P[Math.max(0, i - 1)];
        const nx = -(q[1] - r[1]), ny = q[0] - r[0], nl = Math.hypot(nx, ny) || 1;
        const wave = Math.sin(p[3] * 22 - t / 70 + s.wob) * w * .9;
        return [nx / nl * wave, ny / nl * wave];
      };
      line(rgba(glow, alpha * .28), w * 3.2);
      line(rgba([70, 160, 245], alpha * .5), w * 1.5);
      line(rgba(core, alpha * .85), w * .45, 'lighter', crest);
    } else if (s.k === 'B') {
      // a ribbon of smoke: overlapping soft puffs (dark), lit by a thin violet rim
      P.forEach((p, i) => {
        if (i === P.length - 1 && P.length > 1) return;
        const q = P[Math.min(P.length - 1, i + 1)], ang = Math.atan2(q[1] - p[1], q[0] - p[0]);
        const sz = w * (7 + 6 * p[3]) * (1 + .12 * Math.sin(t / 170 + p[3] * 9));
        const lift = Math.sin(p[3] * 7 + t / 240 + s.wob) * w * 1.2;   // the smoke billows off the line
        g.save(); g.translate(p[0], p[1] - lift); g.rotate(ang);
        g.globalCompositeOperation = 'source-over'; g.globalAlpha = Math.min(1, alpha);
        g.drawImage(smokeSprite(), -sz * .7, -sz / 2, sz * 1.4, sz);
        g.globalAlpha = alpha * .75; g.globalCompositeOperation = 'lighter';
        g.drawImage(wispSprite(), -sz * .6, -sz / 2, sz * 1.2, sz);
        g.restore();
      });
      g.globalAlpha = 1;
      line(rgba(glow, alpha * .35), w * 1.4, 'lighter');
      line(rgba(core, alpha * .8), w * .4, 'lighter', p => { const jit = Math.sin(p[3] * 40 + t / 90) * w * .45; return [jit, -jit]; });
    } else if (s.k === 'R') {
      const fl = 1 + .18 * Math.sin(u * 7 + t / 60 + s.wob) + .1 * Math.sin(u * 13 - t / 41);   // smooth: runs must join
      line(`rgba(200,40,14,${alpha * .28})`, w * 3.8 * fl);
      line(rgba(glow, alpha * .6), w * 1.9 * fl);
      line(`rgba(255,${(170 + 70 * (1 - u)) | 0},${(70 + 110 * (1 - u)) | 0},${alpha})`, w * .75 * fl);
    } else if (s.k === 'G') {
      line(rgba(glow, alpha * .22), w * 4, 'lighter');
      line(`rgba(46,112,44,${alpha})`, w * 1.5, 'source-over');
      line(rgba(core, alpha * .65), w * .5, 'lighter');
    } else {
      line(rgba(glow, alpha * .2), w * 5);
      line(rgba(core, alpha * .7), w * .9);
    }
  }

  function drawParticles(gBack, gFront, kout) {
    const fade = 1 - easeIn(kout);
    for (const p of parts) {
      const g = p.front ? gFront : gBack;
      const lt = p.age / p.life, a = Math.sin(Math.PI * Math.min(1, lt)) * fade * Math.max(.35, p.env);
      if (a < .01) continue;
      if (p.k === 'B') {
        const sz = p.size * (1 + lt * 1.2);
        g.globalCompositeOperation = 'source-over'; g.globalAlpha = a * .8;
        g.drawImage(smokeSprite(), p.x - sz / 2, p.y - sz / 2, sz, sz);
        g.globalCompositeOperation = 'lighter'; g.globalAlpha = a * .7;
        g.drawImage(wispSprite(), p.x - sz / 2, p.y - sz / 2, sz, sz);
        continue;
      }
      g.globalCompositeOperation = 'lighter';
      if (p.k === 'G') {
        g.globalCompositeOperation = 'source-over'; g.globalAlpha = a;
        g.save(); g.translate(p.x, p.y); g.rotate(p.rot); g.scale(1, .55 + .45 * Math.abs(Math.sin(p.seed + p.age * 6)));
        g.drawImage(leafSprite(p.v), -p.size / 2, -p.size / 2, p.size, p.size); g.restore();
      } else if (p.k === 'U') {
        g.globalAlpha = a; g.drawImage(dropSprite(), p.x - p.size / 2, p.y - p.size / 2, p.size, p.size);
      } else if (p.k === 'R') {
        const flick = .55 + .45 * Math.sin(p.seed + p.age * 38);
        if (p.flame) {
          const sz = p.size * 7 * (1 - lt * .5);
          g.globalAlpha = a * .75; g.drawImage(flameSprite(), p.x - sz / 2, p.y - sz * .62, sz, sz);
        } else {
          g.globalAlpha = a * flick;
          const sz = p.size * 3.2;
          g.drawImage(dotSprite('R'), p.x - sz / 2, p.y - sz / 2, sz, sz);
        }
      } else if (p.k === 'C') {
        if (p.glint) {
          const tw = Math.sin(Math.PI * lt); g.globalAlpha = a * tw;
          const sz = p.size * 2.2 * tw;
          g.drawImage(starSprite(), p.x - sz / 2, p.y - sz / 2, sz, sz);
        } else {
          g.globalCompositeOperation = 'source-over'; g.globalAlpha = a;
          g.save(); g.translate(p.x, p.y); g.rotate(p.rot); g.drawImage(shardSprite(p.v), -p.size / 2, -p.size / 2, p.size, p.size); g.restore();
        }
      } else {   // W motes twinkle
        const tw = .6 + .4 * Math.sin(p.seed + p.age * 14);
        g.globalAlpha = a * tw;
        g.drawImage(dotSprite('W'), p.x - p.size / 2, p.y - p.size / 2, p.size, p.size);
      }
    }
    for (const g of [gBack, gFront]) { g.globalAlpha = 1; g.globalCompositeOperation = 'source-over'; }
  }

  function draw(t) {
    const st = step(t);
    gB.clearRect(0, 0, CW, CH); gF.clearRect(0, 0, CW, CH);
    if (st.env > .002) {
      const td = reduced ? 900 : t;   // reduced motion: one still picture of the swirl that only fades in and out
      drawGlow(gB, st.env, td);
      drawHalo(gB, st.env, td, false, st.scale);
      for (const s of strands) drawStrand(s, gB, gF, st.env, td, st.scale);
      drawHalo(gF, st.env, td, true, st.scale);
    }
    drawParticles(gB, gF, st.kout);
    // the card: rises in, floats, then flies home
    let tr;
    if (st.kout <= 0) {
      const k = backOut(st.kin);
      const s = reduced ? 1 : .78 + .22 * k, y = reduced ? 0 : (1 - k) * 26, rx = reduced ? 0 : (1 - easeOut(st.kin)) * 14;
      const fl = reduced ? 0 : Math.sin(t / 420) * 3;
      tr = `translate(0px, ${(y + fl).toFixed(1)}px) perspective(900px) rotateX(${rx.toFixed(2)}deg) scale(${(s * (1 + .008 * Math.sin(t / 380))).toFixed(4)})`;
      cardEl.style.opacity = String(reduced ? easeOut(st.kin) : clamp01(st.kin * 2.2));
    } else {
      if (!targetR) aimHome();
      const k = easeInOut(st.kout);
      tr = reduced ? 'none' : `translate(${(flyDx * k).toFixed(1)}px, ${(flyDy * k).toFixed(1)}px) scale(${(1 + (flyS - 1) * k).toFixed(4)})`;
      cardEl.style.opacity = String(1 - (reduced ? easeOut(st.kout) : easeIn(clamp01((st.kout - .35) / .65))));
    }
    cardEl.style.transform = tr;
    const ctr = st.kout > 0 && !reduced ? tr : '';   // the swirl goes home with the card
    if (back.style.transform !== ctr) { back.style.transform = ctr; front.style.transform = ctr; }
    const capA = reduced ? st.env : clamp01((st.kin - .45) / .55) * (1 - clamp01(st.kout * 2.5));
    cap.style.opacity = String(capA);
    dim.style.opacity = String(st.env);
    if (plan.cols.length === 0 && !reduced) {   // colourless: a sheen sweeps across the card once it has landed
      const ks = clamp01((t - tIn * .8) / 700);
      sheen.style.transform = `translateX(${(-120 + 240 * easeInOut(ks)).toFixed(1)}%) skewX(-18deg)`;
      sheen.style.opacity = String(Math.sin(Math.PI * ks) * .9);
    }
  }
  function aimHome() {
    targetR = { done: true };
    const r = typeof opts.targetRect === 'function' ? opts.targetRect() : null;
    const H = host.getBoundingClientRect();
    if (r && r.width > 4) {
      flyDx = (r.left - H.left + r.width / 2) - cx; flyDy = (r.top - H.top + r.height / 2) - cy;
      flyS = Math.max(.08, Math.min(.6, r.width / Wc));
    } else { flyDx = 0; flyDy = Hc * .08; flyS = .86; }
  }

  // ---- run
  let raf = 0, t0 = 0, resolveDone, finished = false;
  const done = new Promise(r => { resolveDone = r; });
  function finish() {
    if (finished) return;
    finished = true;
    cancelAnimationFrame(raf);
    layer.remove();
    resolveDone();
  }
  function skip() {   // a click or key: go home now (quickly)
    if (finished || t0 === 0) return;
    const t = performance.now() - t0;
    if (t >= outStart) return;
    outStart = t; outDur = Math.min(tOut, 280); total = outStart + outDur;
  }
  function tick(now) {
    if (finished) return;
    const t = now - t0;
    try { draw(Math.min(t, total)); } catch (e) { console.warn(e); finish(); return; }
    if (t >= total) { finish(); return; }
    raf = requestAnimationFrame(tick);
  }
  opts.signal?.addEventListener('abort', finish, { once: true });

  // ---- start once the picture is ready (or after a short wait: the frame shows the name instead)
  const start = () => {
    if (finished || t0) return;
    if (opts.sound) {
      try { playSound('cmd_' + (plan.cols[0] || 'C'), { pitch: 6, duck: 3, prio: 9 }); } catch { /* audio is optional */ }
    }
    if (opts.freeze != null) {   // preview page: draw one moment, deterministically, and keep it
      t0 = 1;
      const T = Math.max(0, Math.min(total, Number(opts.freeze) || 0));
      for (let t = 0; t < T; t += 16) draw(t);
      draw(T);
      return;
    }
    t0 = performance.now();
    raf = requestAnimationFrame(tick);
  };
  const showImg = url => {
    if (!url) return false;
    let big = largeUrl(url);
    img.onload = () => { face.classList.add('tw-cfx-has-img'); start(); };
    img.onerror = () => { if (big !== url) { big = url; img.src = url; } else start(); };   // no large picture: the normal one
    img.src = big;
    return true;
  };
  const known = cachedUrl(card);
  if (!(known && showImg(known))) {
    imageUrl(card).then(u => { if (!showImg(u)) start(); }, start);
  }
  setTimeout(start, opts.freeze != null ? 2500 : 650);
  return { done, skip, layer };
}

/**
 * The table's commander entrances: watches each new state for a commander that was just cast (a commander spell on the
 * stack that was not there before) or that entered the battlefield without being cast, and plays one entrance per
 * arrival. Never for tokens or copies (they are not commanders), face-down commanders, a commander that was already
 * shown for this cast (cast -> resolves), a commander coming back from phasing (it vanished from the battlefield and
 * comes back) or one flickered from exile. A reload or rejoin shows nothing for what is already on the table.
 */
export function createCommanderFx(ctx, { root, signal }) {
  const lastZone = new Map();      // commander id -> the last zone it was seen in
  ensureCss();
  const queue = [];
  let current = null, primed = false;
  const shown = [];                // for tests: [{id, name, via}]
  root.addEventListener('pointerdown', () => current?.skip(), { capture: true, signal });
  root.addEventListener('keydown', e => { if (e.key !== 'Shift' && e.key !== 'Control' && e.key !== 'Alt') current?.skip(); }, { capture: true, signal });
  signal.addEventListener('abort', () => { queue.length = 0; });

  const isCmd = c => c && c.commander && !c.token && !c.faceDown && c.name && c.name !== '(hidden)';

  function zonesOf(s) {
    const z = new Map();
    for (const p of s?.players || []) {
      for (const k of ['command', 'hand', 'graveyard', 'exile']) for (const c of p[k] || []) if (c && c.commander) z.set(c.id, { zone: k, c, owner: p.name });
      for (const c of p.battlefield || []) if (c && c.commander) z.set(c.id, { zone: 'battlefield', c, owner: p.name });
    }
    for (const si of s?.stack || []) {
      const c = si.source;
      if (si.spell && c && c.commander && c.id != null) z.set(c.id, { zone: 'stack', c, owner: si.controller, sid: si.id });
    }
    return z;
  }

  /** Called with every applied state (after the table has drawn it). */
  function state(s) {
    if (!s) return;
    const now = zonesOf(s);
    if (!primed) {   // first state of a game, a reload or a rejoin: what is there already is not news
      primed = true;
      for (const [id, v] of now) lastZone.set(id, v.zone);
      return;
    }
    for (const [id, v] of now) {
      const before = lastZone.get(id);
      lastZone.set(id, v.zone);
      if (!isCmd(v.c)) continue;
      if (v.zone === 'stack' && before !== 'stack') enqueue(v, 'cast');
      else if (v.zone === 'battlefield' && before !== 'battlefield' && before !== 'stack') {
        // phased out (it vanished from the battlefield and came back) or flickered (exile -> battlefield): not news
        if (before === 'battlefield-gone' || before === 'exile') continue;
        enqueue(v, 'enter');
      }
    }
    for (const [id, z] of lastZone) {
      if (now.has(id)) continue;
      // gone from every zone the table can see: phased out, or into a library. Remember where it vanished from.
      if (z === 'battlefield') lastZone.set(id, 'battlefield-gone');
      else if (z === 'stack') lastZone.set(id, 'stack-gone');   // countered into a library / exiled face down: next cast is news
    }
  }

  function enqueue(v, via) {
    if (ctx.gameIsOver) return;
    const mode = entranceMode();
    const sp = ctx.anim?.speed;
    if (mode === 'off' || sp === 0 || document.hidden) return;
    if (queue.some(q => q.v.c.id === v.c.id) || current?.id === v.c.id) return;
    shown.push({ id: v.c.id, name: v.c.name, via });
    queue.push({ v, via });
    if (queue.length > 4) queue.splice(0, queue.length - 4);
    if (!current) next();
  }

  function next() {
    const item = queue.shift();
    if (!item) { current = null; return; }
    const { v } = item;
    const me = ctx.me, watching = !!ctx.watching;
    const who = v.owner === me ? (watching ? "Your AI's commander" : 'Your commander') : `${v.owner}'s commander`;   // R18 watch: "Your AI"
    const mode = queue.length ? 'short' : entranceMode();   // a queue (partners, a wipe-and-recast turn) plays short
    const id = v.c.id;
    const run = playEntrance(root, v.c, {
      mode, speed: ctx.anim?.speed ?? 1, reduced: reducedMotion(), who, signal, sound: true,
      targetRect: () => (ctx.visibleEl?.(id) || (v.sid != null ? ctx.stackEl?.(v.sid) : null))?.getBoundingClientRect() || null,
    });
    current = { id, skip: run.skip };
    run.done.then(() => { current = null; next(); });
  }

  /** Settings drawer: "Commander entrance" under Animation (same setting as Settings › Display). */
  function settings(panel) {
    const speed = panel.querySelector('.tw-instant, .tw-speedsel')?.closest('label');   // R19 finish: after "Instant animations"
    if (!speed || panel.querySelector('.tw-cfxsel')) return;
    const lab = document.createElement('label');
    lab.className = 'tw-field-l';
    lab.title = "When a commander is cast, its card is shown large for a moment with a swirl in its colours";
    lab.innerHTML = `Commander entrance <select class="tw-cfxsel">${[['full', 'Full (2 s)'], ['short', 'Short (1 s)'], ['off', 'Off']].map(([v, l]) => `<option value="${v}" ${entranceMode() === v ? 'selected' : ''}>${l}</option>`).join('')}</select>`;
    speed.after(lab);
    lab.querySelector('select').onchange = e => setEntranceMode(e.target.value);
  }

  return { state, settings, get shown() { return shown.slice(); }, get busy() { return !!current; } };
}
