// Proliferate: small, dependency-free charts (vertical bars, horizontal bars, lines with a hover crosshair).
// Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
import { esc, h } from './ui.js';

/** Vertical bars: items [{label, value, tip}] -> element. Values above each bar, labels below. */
export function barChart(items, { ariaLabel = 'Bar chart' } = {}) {
  const max = Math.max(1, ...items.map(i => i.value));
  const el = h(`<div role="img" aria-label="${esc(ariaLabel)}">
      <div class="bars">${items.map((i, n) => `<div class="col" title="${esc(i.tip || `${i.label}: ${i.value}`)}">
        <span class="val">${i.value || ''}</span>
        <div class="bar" style="height:${(i.value / max) * 82}%;animation-delay:${n * 30}ms"></div></div>`).join('')}</div>
      <div class="bars-x">${items.map(i => `<span>${esc(i.label)}</span>`).join('')}</div>
    </div>`);
  el.insertAdjacentHTML('beforeend', `<table class="sr-only"><tr>${items.map(i => `<th>${esc(i.label)}</th>`).join('')}</tr><tr>${items.map(i => `<td>${i.value}</td>`).join('')}</tr></table>`);
  return el;
}

/** Horizontal bars: items [{label, value}] sorted by the caller. */
export function hBars(items, { total } = {}) {
  const max = Math.max(1, ...items.map(i => i.value));
  return h(`<div class="hbars">${items.map((i, n) => `<div class="hbar" title="${esc(i.label)}: ${i.value}${total ? ` (${Math.round(100 * i.value / total)}%)` : ''}">
      <span>${esc(i.label)}</span><div class="track"><div class="fill" style="width:${(i.value / max) * 100}%;animation-delay:${n * 40}ms"></div></div><span class="n">${i.value}</span></div>`).join('')}</div>`);
}

/**
 * Line chart. series: [{name, color, dash?, points:[{x, y}]}], same x values for every series.
 * One y-axis; hover shows a crosshair with every series' value at that x.
 */
export function lineChart(series, { xLabel = '', yLabel = '', height = 240, yMin = 0, format = v => v } = {}) {
  // R23 shell: a phone held upright draws the chart ~330 px wide; a 720-unit drawing shrank its labels to ~5 px there.
  // It gets a narrower drawing (same height in units, so it is also taller on screen) with labels at their real size.
  const narrow = document.documentElement.classList.contains('phone') && innerWidth < 600;
  const W = narrow ? 380 : 720, H = height, L = 40, R = 16, T = 14, B = 34;
  const xs = series[0] ? series[0].points.map(p => p.x) : [];
  const yMax = Math.max(1, ...series.flatMap(s => s.points.map(p => p.y ?? 0)));
  const niceMax = Math.ceil(yMax / niceStep(yMax)) * niceStep(yMax);
  const sx = i => L + (xs.length <= 1 ? 0 : (i / (xs.length - 1)) * (W - L - R));
  const sy = v => T + (1 - (v - yMin) / (niceMax - yMin || 1)) * (H - T - B);
  const ticks = [];
  for (let v = yMin; v <= niceMax + 1e-9; v += niceStep(niceMax)) ticks.push(v);

  let svg = `<svg viewBox="0 0 ${W} ${H}" role="img" aria-label="${esc(yLabel)} by ${esc(xLabel)}">`;
  for (const t of ticks) svg += `<line class="grid-line" x1="${L}" x2="${W - R}" y1="${sy(t)}" y2="${sy(t)}"/><text class="axis-label" x="${L - 8}" y="${sy(t) + 4}" text-anchor="end">${t}</text>`;
  xs.forEach((x, i) => { if (xs.length < 16 || i % 2 === 0) svg += `<text class="axis-label" x="${sx(i)}" y="${H - B + 18}" text-anchor="middle">${esc(x)}</text>`; });
  if (xLabel) svg += `<text class="axis-label" x="${(L + W - R) / 2}" y="${H - 2}" text-anchor="middle">${esc(xLabel)}</text>`;
  const ends = [];   // R18 finish: end labels, nudged apart below when lines end close together
  for (const s of series) {
    const pts = s.points.map((p, i) => p.y == null ? null : `${sx(i)},${sy(p.y)}`).filter(Boolean);
    svg += `<polyline style="fill:none;stroke:${s.color}" stroke-width="2" stroke-linejoin="round" stroke-linecap="round" ${s.dash ? 'stroke-dasharray="6 5"' : ''} points="${pts.join(' ')}"/>`;
    const last = s.points.length - 1;
    if (last >= 0 && s.points[last].y != null) ends.push({ x: sx(last) - 4, y: sy(s.points[last].y) - 8, name: s.name });
  }
  const GAP = 14, TOP = T + 10, BOT = H - B - 4;
  ends.sort((a, b) => a.y - b.y);
  ends.forEach((e, i) => { e.y = Math.max(e.y, TOP, i ? ends[i - 1].y + GAP : -Infinity); });
  for (let i = ends.length - 1; i >= 0; i--) ends[i].y = Math.min(ends[i].y, i === ends.length - 1 ? BOT : ends[i + 1].y - GAP);
  // R27 screens: the narrow phone drawing skips the end labels: they sat on the lines' last points and on each other
  // ("Lands" over "Mana sources", cut at the right edge); the legend above the chart already names every line
  if (!narrow) for (const e of ends) svg += `<text class="axis-label" x="${e.x}" y="${e.y}" text-anchor="end" style="fill:var(--ink);paint-order:stroke;stroke:var(--bg1);stroke-width:3px;stroke-linejoin:round">${esc(e.name)}</text>`;
  svg += `<line class="xhair" x1="0" x2="0" y1="${T}" y2="${H - B}" stroke-width="1" style="opacity:0;stroke:var(--line-strong)"/>`;
  series.forEach((s, k) => { svg += `<circle class="dot" data-k="${k}" r="4.5" stroke-width="2" style="opacity:0;fill:${s.color};stroke:var(--bg1)"/>`; });
  svg += `<rect class="hit" x="${L}" y="${T}" width="${W - L - R}" height="${H - T - B}" style="fill:transparent"/></svg>`;

  const el = h(`<div class="chart">
      <div class="legend">${series.map(s => `<span><i class="${s.dash ? 'dash' : ''}" style="background:${s.color};color:${s.color}"></i>${esc(s.name)}</span>`).join('')}</div>
      ${svg}<div class="tip"></div></div>`);
  const svgEl = el.querySelector('svg'), tip = el.querySelector('.tip'), xh = el.querySelector('.xhair');
  const hit = el.querySelector('.hit');
  const show = e => {
    const r = svgEl.getBoundingClientRect();
    const px = (e.clientX - r.left) * (W / r.width);
    const i = Math.max(0, Math.min(xs.length - 1, Math.round(((px - L) / (W - L - R)) * (xs.length - 1))));
    xh.setAttribute('x1', sx(i)); xh.setAttribute('x2', sx(i)); xh.style.opacity = 1;
    el.querySelectorAll('.dot').forEach(d => {
      const p = series[+d.dataset.k].points[i];
      if (!p || p.y == null) { d.style.opacity = 0; return; }
      d.setAttribute('cx', sx(i)); d.setAttribute('cy', sy(p.y)); d.style.opacity = 1;
    });
    tip.innerHTML = `<b>${esc(xLabel)} ${esc(xs[i])}</b><br>` + series.map(s => `<span style="color:var(--ink-dim)">${esc(s.name)}:</span> ${esc(format(s.points[i] ? s.points[i].y : null) ?? '-')}`).join('<br>');
    tip.style.left = (sx(i) / W) * r.width + 'px';
    tip.style.top = (sy(Math.max(...series.map(s => (s.points[i] && s.points[i].y) || 0))) / H) * r.height + 'px';
    tip.classList.add('on');
  };
  const hide = () => { tip.classList.remove('on'); xh.style.opacity = 0; el.querySelectorAll('.dot').forEach(d => { d.style.opacity = 0; }); };
  hit.addEventListener('pointermove', show);
  // R21 mscreens: a finger taps (or drags along) the chart; the values stay until the next tap elsewhere
  hit.addEventListener('pointerdown', e => { if (e.pointerType !== 'mouse') show(e); });
  hit.addEventListener('pointerleave', e => { if (e.pointerType === 'mouse') hide(); });
  el._hideTip = hide;
  return el;
}

function niceStep(max) {
  const raw = max / 4;
  const p = Math.pow(10, Math.floor(Math.log10(raw || 1)));
  const n = raw / p;
  return (n <= 1 ? 1 : n <= 2 ? 2 : n <= 5 ? 5 : 10) * p;
}

// R21 mscreens: a tap outside a line chart puts its touch values away
document.addEventListener('pointerdown', e => {
  if (e.pointerType === 'mouse') return;
  for (const c of document.querySelectorAll('.chart')) if (c._hideTip && !c.contains(e.target)) c._hideTip();
}, true);
