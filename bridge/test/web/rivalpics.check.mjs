// the AI opponents' pictures (common/rivalpics.js; fb-0153): emblems drawn in the code, or the player's own, kept on this PC
import fs from 'node:fs';
import path from 'node:path';
export default async ({ eq, page, root }) => {
  const kept = new Map(), was = Object.fromEntries(['localStorage', 'document', 'createImageBitmap'].map(k => [k, Object.getOwnPropertyDescriptor(globalThis, k)]));
  const put = (k, value) => Object.defineProperty(globalThis, k, { value, configurable: true, writable: true });
  put('localStorage', { getItem: k => kept.has(k) ? kept.get(k) : null, setItem: (k, v) => kept.set(k, String(v)), removeItem: k => kept.delete(k) });
  try {
    const { EMBLEMS, rivalPic, setRivalPic, picNamed, picHtml, shrink } = await page('common/rivalpics.js'), { renameRival } = await page('common/store.js');
    const all = () => [0, 1, 2].map(rivalPic), own = 'data:image/jpeg;base64,' + 'A'.repeat(4000) + '==';
    eq('at first: letters', [all(), picHtml(rivalPic(0)), picNamed('Ashling')], [['', '', ''], '', '']);
    setRivalPic(1, 'kite'); setRivalPic(2, own);
    eq('kept, one per seat', all(), ['', 'kite', own]);
    renameRival(1, 'Big Dave');
    eq('a new name keeps the picture; the old name has none', [picNamed('Big Dave'), picNamed('Brannoc'), picNamed('You'), picNamed('A friend')], ['kite', '', '', '']);
    setRivalPic(1, ''); eq('back to the letter', all(), ['', '', own]);
    const bad = ['https://example.com/a.png', 'data:image/svg+xml;base64,AAAAAAAAAAAAAAAAAAAAAAAA', own + '" onerror="x', 'constructor', 'toString', 7, null, 'data:image/jpeg;base64,' + 'A'.repeat(70000)];
    eq('only what this page makes is ever drawn', bad.map(picHtml), bad.map(() => ''));
    kept.set('stackwise.aiPics', JSON.stringify(bad.slice(0, 3))); eq('... from the storage too', all(), ['', '', '']);
    kept.set('stackwise.aiPics', '{"broken":1}'); eq('broken storage', all(), ['', '', '']);
    eq('emblems: lines only', Object.values(EMBLEMS).filter(d => !/^[MmLlHhVvCcSsAaZz0-9 .-]+$/.test(d)), []);
    // a tall picture: its middle, small, as a JPEG
    const drawn = [];
    put('createImageBitmap', async f => { if (f.bad) throw new Error('no picture'); return { width: 300, height: 500, close() {} }; });
    put('document', { createElement: () => ({ getContext: () => ({ fillRect() {}, drawImage: (p, ...a) => drawn.push(a) }), toDataURL: t => t === 'image/jpeg' ? own : '' }) });
    eq('made small', [await shrink({}), drawn], [own, [[0, 100, 300, 300, 0, 0, 96, 96]]]);
    eq('not a picture', await shrink({ bad: true }).catch(e => e.message), 'no picture');
    // the settings copy on this PC (prefsync.js) keeps it: the key has the app's form; and nothing sends it anywhere
    eq('kept with the settings', /^(app|play|stackwise|tw|updates)\.[A-Za-z0-9_.\-]{1,100}$/.test([...kept.keys()].find(k => /aiPics/.test(k))), true);
    const src = f => fs.readFileSync(path.join(root, 'bridge/web/app', f), 'utf8');
    eq('no request with it', /fetch|XMLHttp|sendBeacon|api\./.test(src('common/rivalpics.js').replace(/\/\/.*/g, '')), false);
    eq('the table draws it: tab, board and turn; not at a friend\'s table', [src('table/table.js').split('faceOf(').length - 1, /const faceOf = name => \(!isRemote && picHtml\(picNamed\(name\)\)\) \|\| esc\(initials\(name\)\)/.test(src('table/table.js'))], [3, true]);
  } finally { for (const [k, d] of Object.entries(was)) if (d) Object.defineProperty(globalThis, k, d); else delete globalThis[k]; }
};
