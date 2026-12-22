// The notice when the pages are newer than the running program (common/mixedversion.js).  Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
import fs from 'node:fs'; import path from 'node:path';
export default async ({ eq, page, root }) => {
  const { mixedVersion } = await page('common/mixedversion.js');
  const said = (p, s, more) => mixedVersion(p, { ok: true, version: s, ...more }).length;
  eq('pages newer', [said('0.3.3', '0.3.2'), said('0.4.0', '0.3.9'), said('1.0.0', '0.9.9')], [1, 1, 1]);
  eq('0.3.10 is newer than 0.3.9, and not the other way round', [said('0.3.10', '0.3.9'), said('0.3.9', '0.3.10')], [1, 0]);
  eq('equal', said('0.3.3', '0.3.3'), 0);
  eq('pages older', [said('0.3.2', '0.3.3'), said('0.3.9', '0.4.0')], [0, 0]);
  eq('missing or unreadable: nothing', [said(null, '0.3.2'), said('0.3.3', undefined), said('', ''), said('0.3.3', '0.0.0-dev'), said('0.3', '0.2.9'), said({}, '0.3.2'), said('x0.3.3', '0.3.2')], [0, 0, 0, 0, 0, 0, 0]);
  eq('no answer: nothing', [mixedVersion('0.3.3', null), mixedVersion('0.3.3', undefined), mixedVersion('0.3.3', {})], [[], [], []]);
  eq('the Mac app and the Store version: never', [said('0.3.3', '0.3.2', { manual: true }), said('0.3.3', '0.3.2', { store: true }), said('0.3.3', '0.3.2', { manual: false, store: false })], [0, 0, 1]);
  const n = mixedVersion('0.3.3', { version: '0.3.2' })[0];
  eq('Home only, never over a game', n.kind, 'warn');   // noticesToShow (updates.js): only 'bad' ones leave Home
  eq('both versions are named', [n.text.includes('0.3.3'), n.text.includes('0.3.2')], [true, true]);
  const file = JSON.parse(fs.readFileSync(path.join(root, 'bridge/web/app/version.json'), 'utf8')).version;
  eq('bridge/web/app/version.json says the same as version.txt', file, fs.readFileSync(path.join(root, 'version.txt'), 'utf8').trim());
};
