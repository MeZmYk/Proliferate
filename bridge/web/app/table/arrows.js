// Arrows: persistent lines (stack targets, attacks, blocks) and the live aiming arrow. Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
// One SVG overlay covers the table; paths are quadratic curves arcing above the board with a flowing
// dash toward the head. R19 combat: every line ends in a barbed head at its target (gold, red or blue by kind), and
// all lines to one target share one bend side, nested in lanes (see lanes()). R20 arrows: lines of one kind aimed at the
// same target converge at a merge point just before it and share ONE arrowhead from there to the target.

const NS = 'http://www.w3.org/2000/svg';
/** R8: what is not "empty table" while aiming: a click there never cancels the arrow. */
const INTERACTIVE = '.tw-card, .tw-opp, .tw-otab, .tw-me, .tw-sitem, button, input, select, label, a, .tw-actions, .tw-top, .tw-modal, .tw-menu, .tw-pin, .tw-viewer, .tw-drawer, .tw-feed, .tw-away, .tw-reveal, .tw-over, .tw-ask, .tw-toasts, .tw-stack';

export function createArrows(root, svg, signal) {
  let provider = () => [];
  let raf = 0, until = 0;
  let aim = null;                      // live aiming state
  const persistent = document.createElementNS(NS, 'g');
  const live = document.createElementNS(NS, 'g');
  live.setAttribute('class', 'tw-live');
  const fadeLayer = document.createElementNS(NS, 'g');   // R19 combat: arrows that went away fade out here, under the others
  svg.append(fadeLayer, persistent, live);

  const rootRect = () => root.getBoundingClientRect();
  function center(e, R) {
    if (!e) return null;
    const r = e.getBoundingClientRect();
    if (!r.width && !r.height) return null;
    // R30b (phone table): an arrow to a player ends at the edge of their chip under (or, for your own chip, over) the
    // initial, never on the chip's name and life
    if (root.classList.contains('tw-p2') && e.matches?.('[data-anchor]')) {
      const chip = e.closest('.tw-otab, .tw-opp-head, .tw-me-chip');
      if (chip) {
        const c = chip.getBoundingClientRect(), low = c.top > R.top + R.height / 2;
        const x = r.left - R.left + r.width / 2, y = (low ? c.top - 3 : c.bottom + 3) - R.top;
        return { x, y, r: { left: x + R.left - 1, right: x + R.left + 1, top: y + R.top - 1, bottom: y + R.top + 1, width: 2, height: 2 } };
      }
    }
    return { x: r.left - R.left + r.width / 2, y: r.top - R.top + r.height / 2, r };
  }
  /** R12: the box e may show in: the table cut by every scrolling / clipping ancestor (the stack list, board rows). */
  function clipOf(e, R) {
    const c = { left: R.left, top: R.top, right: R.right, bottom: R.bottom, by: null };
    for (let p = e.parentElement; p && p !== root; p = p.parentElement) {
      const cs = getComputedStyle(p);
      if (cs.overflowX === 'visible' && cs.overflowY === 'visible') continue;
      const r = p.getBoundingClientRect();
      if (!c.by && (cs.overflowY === 'auto' || cs.overflowY === 'scroll' || cs.overflowX === 'auto' || cs.overflowX === 'scroll')) c.by = p;
      c.left = Math.max(c.left, r.left); c.top = Math.max(c.top, r.top); c.right = Math.min(c.right, r.right); c.bottom = Math.min(c.bottom, r.bottom);
    }
    return c;
  }
  /**
   * R12: where an arrow may start / end on e: the centre of its visible part. A target that is out of sight gives null
   * (the caller's fallback, or no arrow); an origin scrolled out of its panel starts at the panel's nearest visible edge.
   */
  function point(e, R, role) {
    if (!e || !e.isConnected) return null;
    const r = e.getBoundingClientRect();
    if (!r.width && !r.height) return null;
    const c = clipOf(e, R);
    // R30b (phone table): an arrow to a player ends just under their chip, below the initial (over it for your own chip at
    // the bottom), so the name and life stay readable
    if (role === 'to' && root.classList.contains('tw-p2') && e.matches?.('[data-anchor]')) {
      const chip = e.closest('.tw-otab, .tw-opp-head, .tw-me-chip');
      if (chip) {
        const k = chip.getBoundingClientRect(), low = k.top > R.top + R.height / 2;
        const x = r.left + r.width / 2, y = low ? k.top - 2 : k.bottom + 2;
        return { x: x - R.left, y: y - R.top, r: { left: x - 2, right: x + 2, top: y - 2, bottom: y + 2, width: 4, height: 4 }, e, clip: c, chipEdge: true };
      }
    }
    const L = Math.max(r.left, c.left), T = Math.max(r.top, c.top), Rt = Math.min(r.right, c.right), B = Math.min(r.bottom, c.bottom);
    let x = r.left + r.width / 2, y = r.top + r.height / 2;
    if (Rt - L >= 6 && B - T >= 6) {
      if (x < L || x > Rt || y < T || y > B) { x = (L + Rt) / 2; y = (T + B) / 2; }
      return { x: x - R.left, y: y - R.top, r, e, clip: c };   // R19 combat: e / clip for departFrom()
    }
    if (role !== 'from' || !c.by || c.right - c.left < 12 || c.bottom - c.top < 12) return null;
    x = Math.min(Math.max(x, c.left + 10), c.right - 10); y = Math.min(Math.max(y, c.top + 6), c.bottom - 6);
    return { x: x - R.left, y: y - R.top, r, edge: true };
  }

  function centroid(ps) {
    if (!ps.length) return null;
    return { x: ps.reduce((n, p) => n + p.x, 0) / ps.length, y: ps.reduce((n, p) => n + p.y, 0) / ps.length };
  }
  /** Curve from a to b; returns {d, end, tangent angle}. Shortens the line so it stops at the target's edge. */
  function curve(a, b, bend = 0.22, shortenEnd = 0, maxK = 160) {
    const dx = b.x - a.x, dy = b.y - a.y, len = Math.hypot(dx, dy) || 1;
    // control point: midpoint pushed perpendicular, arcing up for flat lines and toward the table's
    // centre for steep ones (so arrows never bow off the screen)
    let nx = -dy / len, ny = dx / len;
    const R = root.getBoundingClientRect();
    const mx = (a.x + b.x) / 2, my = (a.y + b.y) / 2;
    const steep = Math.abs(dy) > Math.abs(dx);
    if (steep ? nx * (R.width / 2 - mx) < 0 : ny > 0) { nx = -nx; ny = -ny; }
    const k = Math.min(maxK, len * bend);
    const cx = (a.x + b.x) / 2 + nx * k, cy0 = (a.y + b.y) / 2 + ny * k;
    // R31 (polish): on the phone the arc's top stays on the screen (it bowed above the strip to a chip)
    const cy = root.classList.contains('tw-p2') ? Math.max(cy0, (24 - a.y - b.y) / 2) : cy0;
    // pull the end back along the tangent
    const tx = b.x - cx, ty = b.y - cy, tl = Math.hypot(tx, ty) || 1;
    const ex = b.x - tx / tl * shortenEnd, ey = b.y - ty / tl * shortenEnd;
    return { d: `M${a.x.toFixed(1)},${a.y.toFixed(1)} Q${cx.toFixed(1)},${cy.toFixed(1)} ${ex.toFixed(1)},${ey.toFixed(1)}`, ex, ey, ang: Math.atan2(ty, tx), cx, cy };
  }

  /** R19 combat: a curve through a given control point (lanes() picks it), ending `shortenEnd` before b. */
  function curveVia(a, b, cx, cy, shortenEnd = 0) {
    const tx = b.x - cx, ty = b.y - cy, tl = Math.hypot(tx, ty) || 1;
    const ex = b.x - tx / tl * shortenEnd, ey = b.y - ty / tl * shortenEnd;
    return { d: `M${a.x.toFixed(1)},${a.y.toFixed(1)} Q${cx.toFixed(1)},${cy.toFixed(1)} ${ex.toFixed(1)},${ey.toFixed(1)}`, ex, ey, ang: Math.atan2(ty, tx), cx, cy };
  }

  /**
   * R19 combat (owner: "every targeting line, always, has an arrowhead pointing at what it targets"): one barbed head for
   * every kind. The round "friendly" head (blocks, your own targets) read as no head at all; the colour already says
   * friend or foe.
   */
  function head(x, y, ang, size = 13) {
    const p = (dx, dy) => {
      const c = Math.cos(ang), s = Math.sin(ang);
      return `${(x + dx * c - dy * s).toFixed(1)},${(y + dx * s + dy * c).toFixed(1)}`;
    };
    return `<path class="tw-ahead" d="M${p(size * .55, 0)} L${p(-size * .7, size * .62)} L${p(-size * .32, 0)} L${p(-size * .7, -size * .62)} Z"/>`;
  }

  function arrowSvg(a, b, kind, opts = {}) {
    const short = opts.short ?? 10;
    // R12: stack arrows are calm: a gentle, capped bow (long lines no longer swing in wide arcs across the board)
    const calm = kind === 'stack' || !!opts.calm;   // R14 final: combat arrows are calm too
    const c = opts.ctl ? curveVia(a, b, opts.ctl.x, opts.ctl.y, short) : curve(a, b, opts.bend ?? (calm ? .14 : .22), short, calm ? 90 : 160);
    const at = t => { const mt = 1 - t; return { x: mt * mt * a.x + 2 * mt * t * c.cx + t * t * c.ex, y: mt * mt * a.y + 2 * mt * t * c.cy + t * t * c.ey }; };
    let s = `<g class="tw-arrow tw-arrow-${kind}${opts.cls ? ' ' + opts.cls : ''}">`
      + (opts.headOnly ? '' : `<path class="tw-ashadow" d="${c.d}"/><path class="tw-aline" d="${c.d}"/>`)   // R20 coordinator: headOnly = a merged family's shared head, no stem
      + (calm && !opts.headOnly ? `<path class="tw-aflow" d="${c.d}"/>` + (opts.noOrigin ? '' : `<circle class="${a.edge ? 'tw-aedge' : 'tw-aorigin-s'}" cx="${a.x.toFixed(1)}" cy="${a.y.toFixed(1)}" r="${a.edge ? 5 : 3.5}"/>`) : '')   // R20 arrows: noOrigin (a shared head's stem)
      + (opts.noHead ? '' : head(c.ex, c.ey, c.ang, opts.size ?? (calm ? 11 : 13)));   // R19 combat: every line has its head (noHead kept for callers)
    // R12: a target out of sight is reached through its owner's pile / tab, with a small note ("in graveyard")
    if (opts.tag) s += pill(at(.8), opts.tag, 'tw-atag');
    if (opts.more) s += pill(at(.12), `+${opts.more}`, 'tw-atag tw-amore');
    // R16 arrows: countMin = a pill that only fits a long enough line (a portrait-to-tab line in the top strip has no room)
    if (opts.count && !(opts.countMin && Math.hypot(b.x - a.x, b.y - a.y) < opts.countMin)) s += pill(offCards(at, opts.countAt ?? .5, opts.count), opts.count, 'tw-atag tw-acount');   // R14 final: a bundled combat arrow ("5 attacking"); R16 arrows: countAt
    if (opts.label != null) {
      // badge at ~60% along the curve
      const { x: lx, y: ly } = at(.6);
      s += `<g class="tw-alabel"><circle cx="${lx.toFixed(1)}" cy="${ly.toFixed(1)}" r="9"/><text x="${lx.toFixed(1)}" y="${(ly + 4).toFixed(1)}">${opts.label}</text></g>`;
    }
    return s + '</g>';
  }
  /**
   * R17 finish: the "3 attacking" pill could sit on your leftmost creature (the line to your portrait crosses your
   * board). The first spot along the line whose pill box is clear of cards; none clear = the usual spot.
   */
  function offCards(at, t0, text) {
    const R = root.getBoundingClientRect(), hw = Math.round(String(text).length * 6.1 + 12) / 2;
    // (R31 m5: on the phone a chip, the stack pill and the top strip are kept clear too: labels sat on names and life)
    const p2 = root.classList.contains('tw-p2');
    const onCard = (x, y) => document.elementsFromPoint(R.left + x, R.top + y).some(e => e.classList && (e.classList.contains('tw-card') || (p2 && e.matches('.tw-otab, .tw-me-chip, .tw-stack, .tw-top, .tw-actions'))));
    const clear = p => ![[0, 0], [-hw, -8], [hw, -8], [-hw, 8], [hw, 8], [-hw, 0], [hw, 0]].some(([dx, dy]) => onCard(p.x + dx, p.y + dy));
    for (const t of [t0, .84, .62, .5, .92, .4, .3]) { const p = at(t); if (clear(p)) return p; }
    return at(t0);
  }
  function pill(p, text, cls) {
    const t = String(text).replace(/[&<>"]/g, ch => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;' })[ch]);
    const w = Math.round(String(text).length * 6.1 + 12);
    return `<g class="${cls}"><rect x="${(p.x - w / 2).toFixed(1)}" y="${(p.y - 9).toFixed(1)}" width="${w}" height="18" rx="9"/>`
      + `<text x="${p.x.toFixed(1)}" y="${(p.y + 3.8).toFixed(1)}">${t}</text></g>`;
  }

  // R8: a picked target's arrow stays drawn ("settled") until the stack shows it, at most a few seconds
  // (R19 combat: table.js also clears it as soon as the spell is on the stack or has resolved, see clearSettled)
  let settled = [];
  const FADE_MS = 320;
  // R19 combat (owner: "the line stutters, stops, pauses and restarts" once combat starts): redraw() runs every frame
  // while cards slide (follow), and it rebuilt the whole layer with innerHTML, which restarted every spark's CSS
  // animation from the line's start on each frame of every state update. Now each arrow keeps its own node while its
  // drawing is unchanged, and a new, redrawn or moved node takes the shared phase of the clock (sync), so a spark
  // carries on from where it was. The phase periods match table.css (tw-flow-calm 2.2s, tw-flow .6s).
  const FLOW_MS = 2200, DASH_MS = 600;
  const nodes = new Map();   // key -> { g, html, fade }
  let fading = [];           // { k, g, t0 }: arrows that went away, fading out where they were
  function sync(g) {
    const t = document.timeline?.currentTime ?? performance.now();
    for (const p of g.querySelectorAll('.tw-aflow')) p.style.animationDelay = `${-(t % FLOW_MS).toFixed(0)}ms`;
    for (const p of g.querySelectorAll('.tw-aline')) p.style.animationDelay = `${-(t % DASH_MS).toFixed(0)}ms`;
  }
  /** Puts list ([key, html, fades]) on screen in order, touching only what changed. True if an arrow started fading. */
  function place(list, now) {
    const keep = new Set(list.map(x => x[0]));
    let faded = false;
    fading = fading.filter(f => { if (keep.has(f.k)) { f.g.remove(); return false; } return true; });
    for (const [k, n] of nodes) {
      if (keep.has(k)) continue;
      nodes.delete(k);
      if (n.fade) { fadeLayer.append(n.g); sync(n.g); fading.push({ k, g: n.g, t0: now }); faded = true; } else n.g.remove();
    }
    let ref = persistent.firstChild;
    for (const [k, html, fade] of list) {
      let n = nodes.get(k);
      if (!n) { n = { g: document.createElementNS(NS, 'g'), html: null }; nodes.set(k, n); }
      n.fade = fade;
      let changed = n.html !== html;
      // 2026-12-18 perf: only the geometry moved (cards sliding): the same elements get the new numbers in place, so the
      // arrow is not rebuilt every frame and its sparks keep running (no re-phase needed: they never restarted)
      if (changed && n.html != null && reshape(n, html)) { n.html = html; changed = false; }
      if (changed) { n.g.innerHTML = html; n.html = html; n.skel = null; }
      if (n.g !== ref) { persistent.insertBefore(n.g, ref); sync(n.g); }   // new or moved: its animations restart, re-phase them
      else { ref = ref.nextSibling; if (changed) sync(n.g); }
    }
    fading = fading.filter(f => {
      const op = 1 - (now - f.t0) / FADE_MS;
      if (op <= 0) { f.g.remove(); return false; }
      f.g.style.opacity = op.toFixed(2);
      return true;
    });
    return faded;
  }
  // 2026-12-18 perf: an arrow's drawing with its numbers taken out. Two drawings with the same skeleton have the same
  // elements, classes and texts, in the same order; only these geometry attributes differ.
  const GEOM = /\s(d|cx|cy|r|x|y|width|height|rx)="([^"]*)"/g;
  const skelOf = html => html.replace(GEOM, ' $1=""');
  /** Puts html's geometry on n's existing elements when only the geometry changed. False = rebuild it. */
  function reshape(n, html) {
    const sk = skelOf(html);
    if ((n.skel ??= skelOf(n.html)) !== sk) return false;
    const els = n.g.getElementsByTagName('*'), tags = html.match(/<[a-zA-Z][^>]*>/g) || [];
    if (els.length !== tags.length) return false;
    for (let i = 0; i < tags.length; i++) {
      const e = els[i];
      for (const [, name, v] of tags[i].matchAll(GEOM)) if (e.getAttribute(name) !== v) e.setAttribute(name, v);
    }
    n.skel = sk;
    return true;
  }

  /**
   * R19 combat: the card side facing the target, from the card's face (lifted / tilted attackers included), so every
   * line from a row of cards leaves from the same place on its card. Anything that is not a card keeps its centre.
   */
  function departFrom(p, dir) {
    if (!p || p.edge || !p.e || !p.e.classList?.contains('tw-card')) return p;
    const R = rootRect(), f = (p.e.querySelector(':scope > .tw-face') || p.e).getBoundingClientRect(), c = p.clip;
    const L = Math.max(f.left, c.left), T = Math.max(f.top, c.top), Rt = Math.min(f.right, c.right), B = Math.min(f.bottom, c.bottom);
    if (Rt - L < 6 || B - T < 6) return p;
    const inset = 3;   // just inside the frame, so the origin dot sits on the card's edge
    // a target above or below the row: top / bottom (a line from a side edge would cross the neighbouring cards)
    const vert = Math.abs(dir.y) > (B - T) * .75 || Math.abs(dir.y) >= Math.abs(dir.x) * .6;
    const x = vert ? (L + Rt) / 2 : dir.x > 0 ? Rt - inset : L + inset;
    const y = vert ? (dir.y > 0 ? B - inset : T + inset) : (T + B) / 2;
    return { ...p, x: x - R.left, y: y - R.top };
  }
  /**
   * R19 combat (owner: "all arrows to the same target share one look ... nested in order like lanes ... no crossings,
   * no mirrored outliers"): the lines of one target bend to the SAME side, picked once for the group (up first, then
   * right: the owner's "right-to-left swoop", an arc over the table like most lines already had; the other side when
   * that would leave the screen), with the same bow, ordered across the bundle so lane i starts and ends inside lane
   * i+1, and arriving spread a little along the target instead of one pinch point. A single line follows the same rule,
   * so every arrow on the table bends the same way.
   */
  function lanes(group, R) {
    const b = group[0].b;
    const O = centroid(group.map(g => g.a));
    const dx = b.x - O.x, dy = b.y - O.y, L = Math.hypot(dx, dy);
    if (L < 8) return;
    // each kind of line in the group (attacks, a spell's line) leaves its cards from the side facing the target, the
    // same side for the whole row
    for (const kind of new Set(group.map(g => g.it.kind))) {
      const gs = group.filter(g => g.it.kind === kind), Ok = centroid(gs.map(g => g.a));
      for (const g of gs) g.a = departFrom(g.a, { x: b.x - Ok.x, y: b.y - Ok.y });
    }
    let n = { x: -dy / L, y: dx / L };
    if (.5 * n.x - n.y < 0) n = { x: -n.x, y: -n.y };
    const o0 = group[0].o, calm = /^(stack|attack|block)$/.test(group[0].it.kind) || !!o0.calm;   // your pending attack / block lines bow like the declared ones
    const k = Math.min(calm ? 90 : 160, L * (o0.bend ?? (calm ? .14 : .22)));
    const tr = b.r;
    // the bow's middle must stay on screen: else the whole group bends to the other side
    const off = sg => group.reduce((v, g) => {
      const mx = (g.a.x + b.x) / 2 + sg * n.x * k / 2, my = (g.a.y + b.y) / 2 + sg * n.y * k / 2;
      return v + Math.max(0, 8 - mx) + Math.max(0, mx - (R.width - 8)) + Math.max(0, 8 - my) + Math.max(0, my - (R.height - 8));
    }, 0);
    if (off(1) > 0 && off(-1) < off(1)) n = { x: -n.x, y: -n.y };
    // the arrivals spread across the way the bundle arrives (perpendicular to its end tangent), outer lanes on the outside
    const tx = b.x - ((O.x + b.x) / 2 + n.x * k), ty = b.y - ((O.y + b.y) / 2 + n.y * k), tl = Math.hypot(tx, ty) || 1;
    const d = { x: -tx / tl, y: -ty / tl };   // from the target back toward the bundle
    let w = { x: -ty / tl, y: tx / tl };
    if (w.x * n.x + w.y * n.y < 0) w = { x: -w.x, y: -w.y };
    group.sort((p, q) => (p.a.x * n.x + p.a.y * n.y) - (q.a.x * n.x + q.a.y * n.y));
    // R20 arrows (owner: "all lines going to the same target converge into one arrow"): the lines of one family (one
    // kind: attacks, blocks, stack lines, your pending declaration) share ONE arrival and ONE head. R19's fan of heads
    // around the rim / across the card is kept only between families (an attack and a spell aimed at the same player).
    const fams = new Map();
    for (const g of group) {
      const fk = g.it.kind + (/\btw-pending\b/.test(g.o.cls || '') ? '~p' : '');
      if (!fams.has(fk)) fams.set(fk, []);
      fams.get(fk).push(g);
    }
    const fl = [...fams], m = fl.length;
    for (const g of group) g.m = m;
    // a player's portrait / tab is small: the arrivals fan around its rim (up to 120 degrees), tips on the rim; a card or a
    // stack item takes them spread across it, a little inside
    const round = tr && !b.e?.closest?.('.tw-card, .tw-sitem');
    let ends;
    if (round) {
      const rr = b.chipEdge ? 0 : Math.max(Math.min(tr.width, tr.height) / 2, 22) + 2, arc = m > 1 ? Math.min(2.1, .42 * (m - 1)) : 0;
      ends = fl.map((x, i) => { const f = m > 1 ? -arc / 2 + i * arc / (m - 1) : 0, c = Math.cos(f), s = Math.sin(f); return { x: b.x + rr * (c * d.x + s * w.x), y: b.y + rr * (c * d.y + s * w.y) }; });
    } else {
      const ext = tr ? Math.abs(w.x) * tr.width + Math.abs(w.y) * tr.height : 20;
      const span = m > 1 ? Math.min(ext * .6, 10 * (m - 1)) : 0;
      ends = fl.map((x, i) => { const s = m > 1 ? -span / 2 + i * span / (m - 1) : 0; return { x: b.x + w.x * s, y: b.y + w.y * s }; });
    }
    const trunks = [];
    fl.forEach(([fk, F], i) => {
      const E = ends[i];
      if (F.length === 1) {   // a single line: its own head, as before
        const g = F[0];
        g.b = { ...b, x: E.x, y: E.y };
        if (round && g.o.short == null) g.short = 6;   // the head's tip on the rim
        g.ctl = { x: (g.a.x + E.x) / 2 + n.x * k, y: (g.a.y + E.y) / 2 + n.y * k };
        return;
      }
      // the family's middle line picks the way in; the merge point M sits on its last stretch, just outside the target
      // (a card: past its edge, so the lines meet in the open). Each line keeps its R19 lane (the group's bend side and
      // bow, its own chord) but ends at M. Two such lanes differ by (1-t)(a_i - a_j) all the way: they stay nested and
      // never cross, keep apart for most of the way and meet at M, where the one head takes over.
      const Of = centroid(F.map(g => g.a));
      const c0 = { x: (Of.x + E.x) / 2 + n.x * k, y: (Of.y + E.y) / 2 + n.y * k };
      const ul = Math.hypot(c0.x - E.x, c0.y - E.y) || 1, u = { x: (c0.x - E.x) / ul, y: (c0.y - E.y) / ul };
      // R20 coordinator (owner: "they should converge on the actual end of the arrow, not a line that extends from the
      // arrow"): no stem. The lines meet exactly at the shared head's notch, so they run straight into the arrowhead.
      const o0 = (F.find(g => /\btw-alead\b/.test(g.o.cls || '')) || F[0]).o;
      const hShort = round && o0.short == null ? 6 : (o0.short ?? 10);
      const hSize = (F[0].it.kind === 'stack' || !!o0.calm ? 11 : 13) + 3;
      const lm = Math.min(hShort + hSize * .32, Math.hypot(Of.x - E.x, Of.y - E.y) * .65);
      const M = { x: E.x + u.x * lm, y: E.y + u.y * lm };
      // the bow of a lane into M: the group's, a little less for the shorter way to M
      const km = k * Math.max(.4, Math.hypot(M.x - Of.x, M.y - Of.y) / (Math.hypot(E.x - Of.x, E.y - Of.y) || 1));
      for (const g of F) {
        g.b = { ...b, x: M.x, y: M.y }; g.short = 0; g.noHead = true;
        g.ctl = { x: (g.a.x + M.x) / 2 + n.x * km, y: (g.a.y + M.y) / 2 + n.y * km };
      }
      const o = (F.find(g => /\btw-alead\b/.test(g.o.cls || '')) || F[0]).o;
      const lead = F.some(g => /\btw-alead\b/.test(g.o.cls || '')), sec = F.every(g => /\btw-asec\b/.test(g.o.cls || ''));
      const cls = ['tw-amerge', lead ? 'tw-alead' : sec ? 'tw-asec' : '', fk.endsWith('~p') ? 'tw-pending' : ''].filter(Boolean).join(' ');
      trunks.push({ fk, F, M, E, o, cls, short: hShort, size: hSize });
    });
    return trunks;
  }

  /** R20 arrows: a stable id per target element, for the key of its shared head (keyed nodes keep their sparks' phase). */
  const tids = new WeakMap();
  let tidN = 0;
  const tidOf = e => { if (!e || typeof e !== 'object') return String(e); if (!tids.has(e)) tids.set(e, ++tidN); return tids.get(e); };

  let retries = 0, retryT = 0, viewBox = '';
  function settle(from, to, ms = 2500) {
    if (!from || !to) return;
    settled.push({ from, to, kind: 'committed', until: performance.now() + ms, cls: 'tw-settled' });
    follow(60);
    setTimeout(() => { settled = settled.filter(x => x.until > performance.now()); redraw(); }, ms + 20);
  }
  function redraw() {
    const R = rootRect();
    const vb = `0 0 ${R.width} ${R.height}`;
    if (vb !== viewBox) { svg.setAttribute('viewBox', vb); viewBox = vb; }   // 2026-12-18 perf: written when the size changes
    const now = performance.now();
    settled = settled.filter(x => x.until > now && x.from.isConnected && x.to.isConnected);
    let skipped = false;
    const items = [], byTarget = new Map();
    for (const it of [...provider(), ...settled]) {
      // R12: both ends must be on screen: an origin scrolled out of its panel starts at the panel's edge, a target
      // out of sight falls back to `alt` (its owner's pile / tab, labelled `altLabel`) or draws nothing
      // R14 final: a bundle starts at the middle of its visible origins (a group of attackers)
      const a = Array.isArray(it.from) ? centroid(it.from.map(e => point(e, R, 'from')).filter(Boolean)) : point(it.from, R, 'from');
      let b = point(it.to, R, 'to'), o = it, toEl = it.to;
      if (!b && it.alt) { b = point(it.alt, R, 'to'); toEl = it.alt; if (b) o = { ...it, tag: it.altLabel || null }; }
      if (!a || !b) { skipped = skipped || !!(it.from && it.to); continue; }
      if (Math.hypot(b.x - a.x, b.y - a.y) < 8) continue;
      const g = { it, o, a, b };
      items.push(g);
      if (!byTarget.has(toEl)) byTarget.set(toEl, []);
      byTarget.get(toEl).push(g);
    }
    const trunks = [];
    for (const [toEl, group] of byTarget) for (const t of lanes(group, R) || []) trunks.push({ ...t, toEl });
    const used = new Set();
    const list = items.map((g, i) => {
      const opts = g.ctl ? { ...g.o, ctl: g.ctl, short: g.short ?? g.o.short, size: g.o.size ?? (g.m > 5 ? 9 : undefined), noHead: g.noHead || g.o.noHead } : g.o;
      let k = g.it.key || `~${i}`;
      if (used.has(k)) k += `~${i}`;
      used.add(k);
      return [k, arrowSvg(g.a, g.b, g.it.kind, opts), !!g.it.key];
    });
    // R20 arrows: one head per merged family, from its merge point to where the lines aim (a touch bolder: it carries
    // several lines). Drawn after the lines, so the head sits on top of the bundle.
    for (const t of trunks) {
      const opts = { calm: t.o.calm, ctl: { x: (t.M.x + t.E.x) / 2, y: (t.M.y + t.E.y) / 2 }, short: t.short, size: t.size, noOrigin: true, headOnly: true, cls: t.cls };
      list.push([`>${t.fk}:${tidOf(t.toEl)}`, arrowSvg(t.M, t.E, t.F[0].it.kind, opts), t.F.some(g => !!g.it.key)]);
    }
    // R12: an arrow that goes away (its item resolved, the pointer left it) fades out where it was
    if (place(list, now)) setTimeout(redraw, FADE_MS + 30);   // the last frame clears it even when animation frames are throttled
    if (fading.length) follow(FADE_MS);
    // R12: an end that could not be placed yet (the panel still laying out, images loading) is tried again a few times
    if (!skipped) retries = 0;
    else if (retries < 6 && !retryT) { retries++; retryT = setTimeout(() => { retryT = 0; redraw(); }, 300); }
    if (aim) drawAim(R);
  }

  /** Redraw every frame for `ms` (while cards are sliding), then stop. */
  function follow(ms = 450) {
    until = Math.max(until, performance.now() + ms);
    if (raf) return;
    const tick = () => {
      redraw();
      if (performance.now() < until) raf = requestAnimationFrame(tick); else raf = 0;
    };
    raf = requestAnimationFrame(tick);
  }

  // ---------------------------------------------------------------- live aiming
  /**
   * Start aiming from `source` (element or null = from the action bar).
   * targetOf(el) -> a target element or null; onPick(targetEl); onCancel().
   */
  function startAim(source, { targetOf, onPick, onCancel, onEmpty = null, onMiss = null, onSnap = null, kind = 'aim', committed = [], focusList = () => [] }) {
    // R8: the table re-renders the open question often (state updates, piles opening); restarting the same aim keeps
    // the arrow where the pointer is and the target it is snapped to, instead of jumping back to the source
    const prev = aim && aim.source === source && aim.kind === kind ? aim : null;
    stopAim();
    aim = { source, targetOf, onPick, onCancel, onEmpty, onMiss, onSnap, kind, committed, focusList, x: null, y: null, snap: null, focus: -1 };
    root.classList.add('tw-aiming');
    const R = rootRect();
    const a = center(source, R);
    if (prev && prev.x != null) { aim.x = prev.x; aim.y = prev.y; aim.focus = prev.focus; }
    else { aim.x = a ? a.x : R.width / 2; aim.y = a ? a.y - 60 : R.height - 200; }
    // R30b: an arrow started before the table had its layout (no source box yet, the table thousands of px tall) waits for
    // the source instead of aiming at a point far below the screen
    if (!a && !(prev && prev.x != null) && R.height > innerHeight + 2) { aim.x = null; aim.y = null; }
    if (prev && prev.snap && prev.snap.isConnected && targetOf(prev.snap) === prev.snap) setSnap(prev.snap);
    drawAim(R);
  }
  function stopAim() {
    if (!aim) return;
    aim = null;
    live.innerHTML = '';
    root.classList.remove('tw-aiming');
    root.querySelectorAll('.tw-snap').forEach(x => x.classList.remove('tw-snap'));
  }
  function setSnap(t) {
    if (aim.snap === t) return;
    aim.snap?.classList.remove('tw-snap');
    aim.snap = t;
    t?.classList.add('tw-snap');
    if (aim.onSnap) aim.onSnap(t);
  }
  function drawAim(R) {
    if (!aim) return;
    const a = center(aim.source, R) || { x: R.width / 2, y: R.height - 150 };
    // R30b (see startAim): a free end set before the layout (null, or far outside the table) goes just above the source
    if (aim.x == null || aim.y > R.height + 50 || aim.y < -50 || aim.x > R.width + 50 || aim.x < -50) { const s0 = center(aim.source, R); if (s0) { aim.x = s0.x; aim.y = s0.y - 60; } }
    let b = { x: aim.x, y: aim.y };
    const snapC = aim.snap && center(aim.snap, R);
    if (snapC) b = snapC;
    let html = '';
    aim.committed.forEach((t, i) => {
      const c = center(t, R);
      if (c) html += arrowSvg(a, c, 'committed', { label: i + 1 });
    });
    // R23 table2: on a touch screen there is no pointer hovering: the free end stayed where the finger last was and the
    // arrow pointed at an empty spot of the table. It shows while a finger is down (dragging onto a target) or snapped.
    if (b.x != null && Math.hypot(b.x - a.x, b.y - a.y) > 16 && (snapC || !root.classList.contains('tw-touch') || fingerDown)) {
      html += arrowSvg(a, b, snapC ? 'aim tw-snapped' : 'aim', { short: snapC ? 14 : 0, size: 18, bend: .28 });
    }
    // R31 (m2): on the phone no ring on the corner's disabled main button (the arrow has no card to start from there)
    if (!(root.classList.contains('tw-p2') && aim.source?.matches?.('.tw-primary-btn'))) html += `<circle class="tw-aorigin" cx="${a.x.toFixed(1)}" cy="${a.y.toFixed(1)}" r="7"/>`;
    live.innerHTML = html;
    sync(live);   // R19 combat: the marching dashes keep their phase while the pointer moves (it restarted on every move)
  }

  let fingerDown = false;   // R23 table2
  // R29 (B1b, owner: "dragging to an opponent doesn't target"): a finger that drags the arrow and lets go on a legal target
  // picks it. Only a drag that starts at the arrow's origin (or ends on a player's chip), so a swipe across the board
  // (another opponent) never picks the card it ends on. A tap still picks on its click, as before.
  // R30b (F3): the mouse too (left button): press on the arrow's card, drag onto a lit target, release: it is picked (the
  // click that follows the release is swallowed below); a plain click picks on its click as before
  let press = null, dropAt = 0;
  const dragPtr = e => e.pointerType === 'touch' || (e.pointerType === 'mouse' && e.button === 0);
  root.addEventListener('pointerdown', e => {
    if (!dragPtr(e)) return;
    if (e.pointerType === 'touch') fingerDown = true;
    press = null;
    if (!aim) return;
    const R = rootRect(), a = center(aim.source, R);
    press = { x: e.clientX, y: e.clientY, fromSrc: !!(a && Math.hypot(e.clientX - R.left - a.x, e.clientY - R.top - a.y) < 60) || !!aim.source?.contains?.(e.target) };
  }, { capture: true, passive: true, signal });
  root.addEventListener('pointerup', e => {
    if (!dragPtr(e) || !aim || !press) return;
    const p = press; press = null;
    if (api.panning) return;   // 0.3.3 (hunt): that finger scrolled a row (table.js)
    if (Math.hypot(e.clientX - p.x, e.clientY - p.y) < 14) return;   // a tap: its click picks
    const under = document.elementFromPoint(e.clientX, e.clientY);
    const t = under ? aim.targetOf(under) : null;
    if (!t || !(p.fromSrc || t.closest?.('.tw-otab, .tw-me-chip, .tw-opp-head'))) return;
    dropAt = Date.now();
    const cb = aim.onPick; cb(t);
  }, { capture: true, passive: true, signal });
  for (const t of ['pointerup', 'pointercancel']) root.addEventListener(t, e => { if (e.pointerType === 'touch') { fingerDown = false; if (aim) drawAim(rootRect()); } }, { capture: true, passive: true, signal });
  root.addEventListener('pointermove', e => {
    if (!aim || api.panning) return;
    const R = rootRect();
    aim.x = e.clientX - R.left; aim.y = e.clientY - R.top;
    const under = document.elementFromPoint(e.clientX, e.clientY);
    const t = under ? aim.targetOf(under) : null;
    // R8: moving onto the decision dock keeps the snapped target, so its button (and Space) can pick it
    if (t || !(under && under.closest && under.closest('.tw-actions'))) setSnap(t);
    drawAim(R);
  }, { signal });
  root.addEventListener('click', e => {
    if (Date.now() - dropAt < 450) { dropAt = 0; e.stopPropagation(); e.preventDefault(); return; }   // R29: the release of a drag that picked
    if (!aim || e.target.closest?.('.tw-boardov, .tw-bzoom')) return;   // R23 table2: the board overview passes its taps on to the board's own cards
    const t = aim.targetOf(e.target);
    if (t) { e.stopPropagation(); e.preventDefault(); const cb = aim.onPick; cb(t); return; }
    // QA3 N12: a card or player that is not a valid target gets a reason (shake + toast) instead of silence
    // (R30b m4: not a tap on a phone's folded land stack: that tap opens the stack, it is not a try at a target)
    if (aim.onMiss && e.target.closest && e.target.closest('.tw-card, .tw-opp, .tw-me-chip') && !e.target.closest('button, .tw-modal, .tw-menu, .tw-p2-lstack')) { aim.onMiss(e.target); return; }
    // R8: a click on empty table puts the arrow away cleanly (never a stuck arrow); buttons, the dock, dialogs,
    // menus and panels keep working while aiming (the arrow is not modal)
    if (!e.target.closest || !e.target.closest(INTERACTIVE)) { const cb = aim.onEmpty || aim.onCancel; cb && cb(e); }
  }, { capture: true, signal });
  // R8: right-click puts the arrow away (decide.js decides what that means). The event goes on, so a right-click on a
  // card also opens its details (inspect.js) once the arrow is gone.
  root.addEventListener('contextmenu', e => {
    if (!aim || e.target.closest?.('.tw-modal:not(.tw-minimized) .tw-dlg, .tw-pin, .tw-viewer')) return;
    // R21 mtable: a long press (phone) previews the card; it never puts the arrow away (a tap on an empty spot does)
    if (e.pointerType === 'touch' || Date.now() - (root._lpAt || 0) < 1500) { e.preventDefault(); return; }
    e.preventDefault();
    const cb = aim.onCancel; cb && cb(e);
  }, { capture: true, signal });

  /** Tab: move the arrow to the next valid target. */
  function cycle(dir = 1) {
    if (!aim) return false;
    const list = aim.focusList().filter(x => x.isConnected);
    if (!list.length) return true;
    aim.focus = (aim.focus + dir + list.length) % list.length;
    setSnap(list[aim.focus]);
    list[aim.focus].scrollIntoView?.({ block: 'nearest', inline: 'nearest' });
    drawAim(rootRect());
    return true;
  }
  /** Enter: pick the snapped target. */
  function confirmSnap() {
    if (!aim || !aim.snap) return false;
    const t = aim.snap, cb = aim.onPick;
    cb(t);
    return true;
  }

  const ro = new ResizeObserver(() => follow(50));
  ro.observe(root);
  // R12: scrolling a panel (the stack list, a board row) moves the arrows' ends with it
  root.addEventListener('scroll', () => follow(30), { capture: true, passive: true, signal });
  signal.addEventListener('abort', () => { cancelAnimationFrame(raf); clearTimeout(retryT); ro.disconnect(); });

  const api = {
    panning: false,   // 0.3.3 (hunt): a finger is scrolling a board row on the phone: the arrow stays put (table.js)
    setProvider(fn) { provider = fn; }, redraw, follow, startAim, stopAim, cycle, confirmSnap, settle,
    clearSettled() { settled = []; redraw(); },
    get snap() { return aim ? aim.snap : null; },
    get aiming() { return !!aim; },
    get aimState() { return aim; },
  };
  return api;
}
