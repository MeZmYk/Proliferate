// 0.3.3: larger text (Settings, 115 % and 130 %) enlarges a dialog with CSS zoom, and a width or height in vw, vh or --m-vvh with it: on a
// phone the X and the buttons were off the screen. Each such size of a dialog is divided by the text size again.
import fs from 'node:fs';
import path from 'node:path';
export default async ({ eq, root }) => {
  const app = path.join(root, 'bridge/web/app'), read = f => fs.readFileSync(path.join(app, f), 'utf8').replace(/\/\*[\s\S]*?\*\//g, '');
  const a11y = read('common/a11y.css');
  eq('a dialog grows with the text size', /html\[data-text-size\] dialog\.modal\b[^{}]*\{[^}]*zoom:\s*var\(--a11y-zoom\)/.test(a11y), true);
  let sized = 0; const bad = [];
  const SCREEN = /(\d*\.?\d+(?:d|s|l)?v[wh]|var\(--m-vvh,\s*100dvh\))(\s*\/\s*var\(--a11y-zoom,\s*1\))?/g;
  for (const f of ['app.css', 'mobile.css', 'common/tour.css']) for (const m of read(f).matchAll(/([^{}]+)\{([^{}]*)\}/g)) {
    if (!/\bdialog\b/.test(m[1])) continue;
    for (const d of m[2].split(';')) for (const s of d.matchAll(SCREEN)) { sized++; if (!s[2]) bad.push(`${f}: ${m[1].trim().slice(0, 80)} { ${d.trim()} }`); }
  }
  eq('dialog sizes taken from the screen were found', sized >= 15, true);
  eq('each of them is divided by the text size', bad, []);
  // sizes outside those rules: the tour card (it grows by --a11y-zoom-sm), the Deck Lab's changes list, the paste box of Import
  const loose = [];
  for (const f of ['common/tour.css', 'views/laboptimize.js', 'views/library.js']) {
    const t = read(f);
    for (const s of t.matchAll(/(\d(?:d|s|l)?v[wh]\b|var\(--m-vvh[^)]*\))(?!\s*\/\s*var\(--a11y-zoom(?:-sm)?,\s*1\))/g)) loose.push(`${f}: ...${t.slice(Math.max(0, s.index - 40), s.index + 12)}`);
  }
  eq('the tour card, the changes list and the paste box too', loose, []);
};
