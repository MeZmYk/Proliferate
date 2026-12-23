// fb-0099, fb-0123: which picture a card gets when its own isn't found (table/images.js and common/images.js)
export default async ({ eq, page }) => {
  const asked = [];
  // a stand-in for Scryfall: what it knows, by path
  const card = (name, more) => ({ name, lang: 'en', image_uris: { normal: `https://pics/${name}`, art_crop: `https://crop/${name}` }, ...more });
  const KNOWN = { '/cards/neo/67': card('Moon-Circuit Hacker'), '/cards/named?exact=Moon-Circuit%20Hacker': card('Moon-Circuit Hacker (named)'), '/cards/named?exact=Dokuchi%20Silencer': card('Dokuchi Silencer'),
    '/cards/named?exact=A-Real%20Name': card('A-Real Name'), '/cards/named?exact=Real%20Name': card('Real Name'), '/cards/named?exact=Tarmogoyf': card('Tarmogoyf'), '/cards/named?exact=Soldier': card('Soldier') };
  const was = {}, put = (k, v) => { was[k] = Object.getOwnPropertyDescriptor(globalThis, k); Object.defineProperty(globalThis, k, { value: v, configurable: true, writable: true }); };
  let busy = false;
  put('fetch', async u => {
    u = String(u);
    if (!u.startsWith('https://api.scryfall.com')) return { ok: true, status: 204, headers: { get: () => '' } };   // no picture on this PC
    const p = u.slice(24); asked.push(p);
    if (busy) return { ok: false, status: 503 };
    return KNOWN[p] ? { ok: true, status: 200, json: async () => KNOWN[p] } : { ok: false, status: 404 };
  });
  put('Image', class { set src(v) { queueMicrotask(() => this.onerror()); } });
  put('location', { protocol: 'http:', origin: 'http://localhost', href: 'http://localhost/' });
  try {
    for (const [where, file] of [['table', 'table/images.js'], ['pages', 'common/images.js']]) {
      const { imageUrl } = await page(file), pic = async c => { asked.length = 0; return imageUrl(c); };
      eq(`${where}: an Alchemy card gets the paper card of the same set`, await pic({ name: 'A-Moon-Circuit Hacker', set: 'NEO', collectorNumber: 'A-67', art: 1 }), 'https://pics/Moon-Circuit Hacker');
      eq(`${where}: its own name was tried first`, asked.slice(0, 2), ['/cards/neo/A-67', '/cards/named?exact=A-Moon-Circuit%20Hacker']);
      eq(`${where}: without a set, by name`, await pic({ name: 'A-Dokuchi Silencer' }), 'https://pics/Dokuchi Silencer');
      eq(`${where}: a card really called A-...`, await pic({ name: 'A-Real Name' }), 'https://pics/A-Real Name');
      eq(`${where}: no other name is cut`, [await pic({ name: 'A Little Chat' }), asked.length], [null, 1]);
      eq(`${where}: a Tarmogoyf token whose printing isn't found`, await pic({ name: 'Tarmogoyf', token: true, set: 'XXX', collectorNumber: '1' }), 'https://pics/Tarmogoyf');
      eq(`${where}: the same as Tarmogoyf Nest makes it (with a token picture's key)`, await pic({ name: 'Tarmogoyf', token: true, set: 'FRA', collectorNumber: '116', imageKey: 't:tarmogoyf|M3C|22', colors: ['G'], power: 0, toughness: 1 }), 'https://pics/Tarmogoyf');
      eq(`${where}: a plain token never gets a card's picture`, [await pic({ name: 'Soldier', token: true, tokenSet: 'M11', imageKey: 't:w_1_1_soldier|M11|1', colors: ['W'] }), asked.some(p => p.includes('named'))], [null, false]);
      eq(`${where}: a token with no printing at all neither`, [await pic({ name: 'Soldier', token: true }), asked.length], [null, 0]);
    }
    const { imageUrl } = await page('common/images.js');
    eq('commander pictures (the art alone)', await imageUrl({ name: 'A-Dokuchi Silencer' }, 'art_crop'), 'https://crop/Dokuchi Silencer');
  } finally { for (const k in was) if (was[k]) Object.defineProperty(globalThis, k, was[k]); else delete globalThis[k]; }
};
