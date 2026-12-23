// the AI opponents' names (common/store.js; fb-0148 "Are we able to rename the bots?")
export default async ({ eq, page }) => {
  const kept = new Map(), before = globalThis.localStorage;
  globalThis.localStorage = { getItem: k => kept.has(k) ? kept.get(k) : null, setItem: (k, v) => kept.set(k, String(v)), removeItem: k => kept.delete(k) };
  try {
    const { rivalNames, renameRival, cleanRival } = await page('common/store.js');
    const now = () => rivalNames().join();
    eq('first names', now(), 'Ashling,Brannoc,Corvina');
    eq('renamed', [renameRival(0, '  Big   Dave '), now()], ['', 'Big Dave,Brannoc,Corvina']);
    eq('another seat takes the free first name', [renameRival(1, 'ashling'), now()], ['', 'Big Dave,ashling,Corvina']);
    eq('that first name is taken now', [renameRival(0, ''), now()], ['Ashling is already at the table.', 'Big Dave,ashling,Corvina']);
    eq('back to the first name', [renameRival(1, ''), renameRival(0, ''), now()], ['', '', 'Ashling,Brannoc,Corvina']);
    eq('never you', [renameRival(2, 'you'), renameRival(2, 'Your AI'), now()], ['you is already at the table.', 'Your AI is already at the table.', 'Ashling,Brannoc,Corvina']);
    eq('never the same twice', renameRival(2, 'BRANNOC'), 'BRANNOC is already at the table.');
    eq('no letters', renameRival(2, '<>!'), 'Use letters or numbers.');
    eq('cleaned', [cleanRival('<b>Zoë, the 2nd’s</b>'), cleanRival('x'.repeat(40)).length, cleanRival(null)], ["bZoë the 2nd'sb", 18, '']);
    kept.set('stackwise.aiNames', '{"broken":1}'); eq('broken storage', now(), 'Ashling,Brannoc,Corvina');
    kept.set('stackwise.aiNames', '["Al","al",7]'); eq('doubles in storage', now(), 'Ashling,Brannoc,Corvina');
  } finally { globalThis.localStorage = before; }
};
