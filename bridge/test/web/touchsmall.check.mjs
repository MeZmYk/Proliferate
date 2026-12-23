// small screens and touch (hunt N1 to N5): what was seen in a real page at 844x390, 390x844 and 1024x768, held here by the page's own code
import fs from 'node:fs';
import path from 'node:path';
export default async ({ eq, root }) => {
  const read = f => fs.readFileSync(path.join(root, 'bridge/web/app/table', f), 'utf8').replace(/\r/g, ''), rule = (css, sel) => { const c = css.replace(/\/\*[\s\S]*?\*\//g, ''), i = c.indexOf('\n' + sel + ' {'); return i < 0 ? '' : c.slice(i, c.indexOf('}', i)); };
  // N2: a phone on its side: "Choose the order", the number, "times" and "Keep choosing" are one row (a fourth row fell out of the box)
  { const css = read('mlayout.css'), cols = sel => (/grid-template-columns: ([^;]+)/.exec(rule(css, sel))?.[1] || '').replace(/minmax\([^)]*\)/g, 'x').split(' ').filter(Boolean).length, box = '.tw-table.tw-m-land .tw-optrow .tw-loop-offer:not(.tw-cycle-offer)';
    eq('loop offer on its side: one row for the small choices', [cols(box), cols(box + ':not(:has(.tw-loop-order))')], [4, 3]);
    eq('... and no word in it is broken into letters (the classic phone table)', /overflow-wrap: normal/.test(rule(css, '.tw-table.tw-m-land .tw-loop-offer:not(.tw-cycle-offer) > .tw-btn:not(.tw-loop-go)')), true); }
  // the combo offer ("Repeat it for you?") on its side: "Repeat" was cut off and "No thanks" out of sight under the long text
  { const css = read('mlayout.css'), box = '.tw-table.tw-m-land .tw-optrow .tw-loop-offer.tw-cycle-offer:not(:has(.tw-loop-order))';
    eq('combo offer on its side: the short text, "No thanks" beside the number, Repeat under them', [/display: none/.test(rule(css, '.tw-table.tw-m-land .tw-cycle-offer .tw-cyc-more')), /max-content 52px/.test(rule(css, box)), /grid-row: 3/.test(rule(css, '.tw-table.tw-m-land .tw-cycle-offer > .tw-loop-go')), (read('decide.js').match(/class="tw-cyc-more"/g) || []).length], [true, true, true, 2]); }
  // N1: a long press on a chip opens the sheet, and the click of letting go lands on the scrim under the finger
  { const src = read('phone.js'), cut = src.slice(src.indexOf('  let lpTimer = 0'), src.indexOf("  addEventListener('contextmenu'"));
    const on = { root: [], win: [] }, scrim = { closest: () => null }, chip = { classList: { contains: c => c === 'tw-me-chip' }, dataset: {}, closest: s => s.includes('.tw-me-chip') ? chip : null };
    let open = false, timer = null, now = 1e6;
    new Function('root', 'addEventListener', 'on', 'scrim', 'ctx', 'chipTap', 'signal', 'setTimeout', 'clearTimeout', 'Date', 'navigator', cut)({ addEventListener: (t, f) => on.root.push([t, f]) }, (t, f) => on.win.push([t, f]), () => true, scrim, { me: 'You' }, () => { open = true; }, null, f => { timer = f; return 1; }, () => { timer = null; }, { now: () => now }, {});
    const send = (type, target, pointerType = 'touch') => { let stopped = false; const ev = { type, target, pointerType, clientX: 5, clientY: 5, stopImmediatePropagation() { stopped = true; }, preventDefault() {} };
      for (const [t, f] of [...on.win, ...on.root]) if (t === type && !stopped) f(ev); if (type === 'click' && target === scrim && !stopped) open = false; };
    const hold = ms => { send('pointerdown', chip); now += 480; timer?.(); now += ms - 480; }, tap = (t, kind) => { send('pointerdown', t, kind); send('click', t); };
    for (const ms of [650, 1500]) { hold(ms); send('click', scrim); eq(`a chip held ${ms} ms: the sheet stays open when you let go`, open, true); tap(scrim); eq('... and a tap beside it closes it', open, false); }
    hold(650); tap(scrim); eq('a phone that sends no click after a long press: the first tap beside it closes it', open, false);
    hold(650); tap(scrim, 'mouse'); eq('... with a mouse too', open, false); }
  // N3: a tablet: "Repeat: Player 2 until out, then the next" wraps in its button instead of running off the screen
  { const go = rule(read('table.css'), '.tw-table:not(.tw-m) .tw-loop-offer .tw-loop-go');
    eq('loop offer on a tablet: the long Repeat wraps', ['min-width: 0', 'white-space: normal', 'height: auto'].map(x => go.includes(x)), [true, true, true]); }
  // N5: a screen reader: each opponents' stop says its step, like yours (all twelve were "Stop here on opponents' turns")
  { const li = read('table.js').split('\n').find(l => l.includes('tw-stop-them" data-which')) || '';
    eq('stop marks: both say their step', [/tw-stop-me"[^>]*aria-label="Stop in \$\{label\} on your turn"/.test(li), /tw-stop-them"[^>]*aria-label="Stop in \$\{label\} on opponents' turns"/.test(li)], [true, true]); }
};
