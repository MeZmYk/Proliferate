// A number in Play setup's Seed box deals the same hands again: the page says so while it is there (views/play.js)
// Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
import fs from 'node:fs'; import path from 'node:path';
export default async ({ eq, root }) => {
  const src = fs.readFileSync(path.join(root, 'bridge/web/app/views/play.js'), 'utf8').replace(/\r/g, '');
  const cut = (a, b) => { const i = src.indexOf(a); return i < 0 ? '' : src.slice(i, src.indexOf(b, i) + b.length); };
  // PP, Discord Dec 23: "my starting hand of cards is always the same every time I play"
  const says = (typed, phone = false) => {
    const on = { '#seed': { value: '' }, '#seedNote': { hidden: true }, '#summary': { html: '', insertAdjacentHTML(at, h) { this.html = at === 'afterbegin' ? h + this.html : this.html + h; } } }, st = { seed: '' };
    new Function('$', 'st', 'esc', 'persist', 'document', `${cut('  function drawSeed() {', '\n  }\n')}\nconst summary = () => { $('#summary').html = 'Bar'; if (typeof drawSeed === 'function') drawSeed(); };\n${cut("  $('#seed').oninput", '\n')}`)(k => on[k], st, String, () => {}, { documentElement: { classList: { contains: c => c === 'phone' && phone } } });
    return typed.map(v => { on['#seed'].value = v; on['#seed'].oninput(); return [!on['#seedNote'].hidden, on['#summary'].html.replace(/<[^>]*>/g, '')]; });
  };
  eq('a number: said beside the box and next to Start; emptied: gone', says(['5', '0', '']), [[true, 'Bar · Seed 5: same shuffles each time'], [true, 'Bar · Seed 0: same shuffles each time'], [false, 'Bar']]);
  eq('a phone, whose bar cuts its lines off: said first', says(['5', ''], true), [[true, 'Seed 5: same shuffles each time · Bar'], [false, 'Bar']]);
  eq('the start bar draws it, after what Practice writes there', /practice\.summary\(\$\('#summary'\)\);[^\n]*\n\s*drawSeed\(\);/.test(src), true);
  eq('a new visit starts with an empty box, whatever was typed before', /\n    seed: '',/.test(src), true);
};
