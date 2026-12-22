// what the keys do while a window of the table is open (table/util.js windowKey, topWindow; D-143): nothing reaches the game behind it
import fs from 'node:fs';
import path from 'node:path';
export default async ({ eq, page, root }) => {
  const { windowKey, topWindow, WINDOWS } = await page('table/util.js');
  for (const w of WINDOWS) {
    eq(`${w}: E, H, R, Z, V, 1 do nothing`, [...'EhrZv1'].map(k => windowKey(w, k, false)), Array(6).fill('none'));
    eq(`${w}: Space and Enter outside it do nothing, inside they press`, [' ', 'Enter'].flatMap(k => [windowKey(w, k, false), windowKey(w, k, true)]), ['none', 'press', 'none', 'press']);
    eq(`${w}: Tab stays, Esc goes on`, [windowKey(w, 'Tab', false), windowKey(w, 'Tab', true), windowKey(w, 'Escape', false)], ['stay', 'stay', '']);
    eq(`${w}: L, W, S, M open nothing behind it`, [...'lwsm'].map(k => windowKey(w, k, false)), [...'lwsm'].map(k => k === 's' && w === 'tw-settings' ? '' : 'none'));
  }
  eq('no window: every key as before', ['e', ' ', 'Enter', 'Tab', 'v'].map(k => windowKey(undefined, k, false)), ['', '', '', '', '']);
  // holding Space over a card shows it in a graveyard, exile or board view too (common/howto.js); with a button in the focus it presses that
  eq('hold Space over a card in a graveyard', [windowKey('tw-viewer', ' ', false, true), windowKey('tw-viewer', ' ', true, true), windowKey('tw-viewer', 'Enter', false, true), windowKey('tw-settings', ' ', false, true)], ['hold', 'press', 'none', 'none']);

  // which window is on top
  const open = (...names) => { const el = Object.fromEntries(names.map(n => [n.split('.')[0], { hidden: n.endsWith('.hidden'), classList: { contains: c => n.endsWith('.' + c) } }])); return topWindow(c => el[c] || null)?.name || null; };
  eq('nothing open', [open(), open('tw-viewer.hidden', 'tw-over.hidden')], [null, null]);
  for (const w of ['tw-help', 'tw-pin', 'tw-viewer', 'tw-settings']) {
    eq(`the game ends with ${w} open: the result has the keys`, open(w, 'tw-over'), 'tw-over');
    eq(`"View board" with ${w} open: that window has them`, open(w, 'tw-over.tw-peek'), w);
    eq(`"Concede this game?" over ${w}`, open(w, 'tw-ask'), 'tw-ask');
  }
  eq('a card shown over its graveyard', open('tw-viewer', 'tw-pin'), 'tw-pin');
  eq('the click counter and the log are no windows: the game keeps its keys', [open('tw-metrics'), open('tw-log')], [null, null]);

  // the result: L, W, S, M and "?" would open behind it; after "View board" they work again
  const onResult = (k, ...o) => windowKey(topWindow(c => (o.includes(c) ? { hidden: false, classList: { contains: x => o.includes(x) } } : null))?.name, k, false);
  eq('the result: L, W, S, M, ? open nothing unseen', [...'lwsm?'].map(k => onResult(k, 'tw-over')), Array(5).fill('none'));
  eq('"View board": they work', [...'lwsm?'].map(k => onResult(k, 'tw-over', 'tw-peek')), Array(5).fill(''));
  // the click counter (M) lies over a question, like the log and the settings
  const css = fs.readFileSync(path.join(root, 'bridge/web/app/table/table.css'), 'utf8'), z = c => Number(new RegExp(`^\\.${c} \\{[^}]*z-index: (\\d+)`, 'm').exec(css)?.[1]);
  eq('the click counter shows over a question, under the result', [z('tw-metrics') > z('tw-modal'), z('tw-metrics') < z('tw-over')], [true, true]);
  eq('... and over the log, the settings and the Practice tools (all side panels)', z('tw-metrics') > z('tw-drawer'), true);
  // a phone: the log, the settings, help and a card's details lie above the result, so the result closes them (seen on the page at 390x844)
  const mz = Number(/^\.tw-table\.tw-m \.tw-metrics \{[^}]*z-index: (\d+)/m.exec(css)?.[1]), drawers = Number(/^\.tw-table\.tw-m \.tw-drawer, [^{]*\{\s*[^}]*z-index: (\d+)/m.exec(css)?.[1]);
  eq('a phone: the click counter shows over the log', mz > drawers, true);
  // Esc closes the Practice tools with the focus on the table too (seen on the page; here: the table's Esc asks them, before a put-away question)
  const src = fs.readFileSync(path.join(root, 'bridge/web/app/table/table.js'), 'utf8'), esc = src.slice(src.indexOf('  function escape() {'));
  eq('Esc: the log, then the Practice tools, then a put-away question', ["closeLog(); return;", 'sandbox.escape()', 'dialogs.toggleMin()'].map(t => esc.indexOf(t)).every((n, i, a) => n > 0 && (!i || n > a[i - 1])), true);

  // Tab in a question stays there, but not with a window over it ("Concede this game?" too) or a report being written
  const { questionHasTab } = await page('table/util.js');
  const tab = { key: 'Tab' };
  eq('Tab in a question', [questionHasTab(tab, true, false, false), questionHasTab(tab, false, false, false), questionHasTab(tab, true, !!open('tw-ask'), false), questionHasTab(tab, true, !!open('tw-pin'), false), questionHasTab(tab, true, false, true), questionHasTab({ ...tab, ctrlKey: true }, true, false, false)], [true, false, false, false, false, false]);
};
