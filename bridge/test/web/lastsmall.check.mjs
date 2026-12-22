// two small things of the app's own screens: where the keyboard is after the tour (D-199), and games that were cut off (K-1)
import fs from 'node:fs';
import path from 'node:path';
export default async ({ eq, root }) => {
  const read = f => fs.readFileSync(path.join(root, 'bridge/web/app', f), 'utf8').replace(/\r/g, '');
  const fn = (src, name) => { const i = src.indexOf(`function ${name}(`); return i < 0 ? null : src.slice(i, src.indexOf('\n}', i) + 2); };
  // D-199: the tour's end. on: what the screen has; opener: the button pressed (gone = its screen was drawn again)
  const back = fn(read('common/tour.js'), 'focusBack');
  const end = ({ has = {}, opener = null, view = 'home', late = 0, at = 'main', dialog = false, active = false } = {}) => {
    let got = null, waits = 0; const el = n => ({ name: n, tagName: n === 'h1' ? 'H1' : 'BUTTON', isConnected: true, focus(o) { got = n + (o?.preventScroll ? '' : ' (scrolls)') + (n === 'h1' ? ' ' + this.tabIndex : ''); } });
    const main = { firstElementChild: { dataset: { get route() { return waits >= late ? view : 'lab'; } } } }, body = {}, document = { body, activeElement: at === 'main' ? main : at === 'body' ? body : el(at), getElementById: () => main, querySelector: () => dialog ? {} : null };
    const key = { '.main [data-tour-replay]': 'replay', '.main h1': 'h1', '.main .btn.primary': 'primary' };
    if (back) new Function('document', '$', 'visible', 'route', 'gameMounted', 'active', 'opener', 'setTimeout', back + ';focusBack()')(document, s => has[key[s]] ? el(key[s]) : null, x => !!x, () => view, () => false, active, opener && { ...el('opener'), isConnected: opener === 'there' }, (f, ms, n) => { waits++; f(n); });
    return got; };
  const all = { replay: 1, h1: 1, primary: 1 };
  eq('tour over: the button that started it', [end({ has: all, opener: 'there' }), end({ has: all, opener: 'gone', view: 'settings' })], ['opener', 'replay']);
  eq('tour over: its button is gone, or it came from the Welcome question: the heading, then the main button', [end({ has: { h1: 1 }, opener: 'gone' }), end({ has: all }), end({ has: { primary: 1 } })], ['h1 -1', 'h1 -1', 'primary']);
  eq('tour over: it waits until the screen is drawn', end({ has: all, late: 3 }), 'h1 -1');
  eq('tour over: a focus you moved, a window or a new tour keeps it', [end({ has: all, at: 'search' }), end({ has: all, dialog: true }), end({ has: all, active: true })], [null, null, null]);
  // K-1
  const note = fn(read('views/labtest.js'), 'capNote'), say = (m, n = m.gamesAtCap) => note ? new Function('nGames', note + ';return capNote')(n => `${n} game${n === 1 ? '' : 's'}`)(m, n, 'the round cap of 25').replace(/<[^>]*>/g, '') : null;
  eq('Deck Lab: a few games cut off', say({ games: 100, gamesAtCap: 3 }), '3 of 100 games stopped at the round cap of 25 as a draw, so the win rate can read a little low.');
  eq('Deck Lab: 20 percent or more, as before', say({ games: 100, gamesAtCap: 20 }), '20 of 100 games stopped at the round cap of 25 as a draw, so the win rate reads a little low.');
  eq('Deck Lab: none, or an old result that did not count them', [say({ games: 100, gamesAtCap: 0 }), say({ games: 100 }, 3)], ['', '']);
};
