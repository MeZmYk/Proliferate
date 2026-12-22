// the saved play-by-play put back into the page's log after a reload (table/gamelog.js)
export default async ({ eq, page }) => {
  const { parseGameLog, mergeGameLog, claimLine, lifeFromLog, damageFromLog } = await page('table/gamelog.js');
  const txt=`Proliferate\nPLAY-BY-PLAY (the rules...)\r\nMulligan: You have kept a hand of 7 cards\n\n--- Turn 1 (You) ---\nLand: You played Forest\nAdd To Stack: You cast Bolt\nLife: Ann 40 > 37\nDamage: Bolt (5) deals 3 non-combat damage to Ann.\n\n--- Turn 2 (Ann) ---\n-- Combat --\nCombat: Ann assigned Bear to attack You\nDamage: Bear (9) deals 2 combat damage to You.\nLife: You 40 > 38\n\n--- Turn 3 (You) ---\nLand: You played Forest\nLand: You played Island`;
  const S = parseGameLog(txt), L = (t, a, x, al) => ({ t, a, x, ...(al ? { al } : {}) });
  const own = [L(0, '', 'Mulligan: You have kept a hand of 7 cards'), L(1, 'You', 'Turn: Turn 1 (You)'), L(1, 'You', 'Phase: Main'), L(1, 'You', 'Add To Stack: You cast Bolt targeting Ann'), L(1, 'You', 'hello', 1), L(3, 'You', 'Turn: Turn 3 (You)'), L(3, 'You', 'Land: You played Forest.')];
  const M = mergeGameLog(own, S);
  eq('merged', M.map(e => `${e.t} ${e.x}`), ['0 Mulligan: You have kept a hand of 7 cards', '1 Turn: Turn 1 (You)', '1 Phase: Main', '1 Land: You played Forest', '1 Add To Stack: You cast Bolt targeting Ann', '1 hello',
    '1 Life: Ann 40 > 37', '1 Damage: Bolt (5) deals 3 non-combat damage to Ann.', '2 Turn: Turn 2 (Ann)', '2 Combat: Ann assigned Bear to attack You', '2 Damage: Bear (9) deals 2 combat damage to You.', '2 Life: You 40 > 38',
    '3 Turn: Turn 3 (You)', '3 Land: You played Forest.', '3 Land: You played Island']);
  eq('a line is claimed once', [claimLine(M, 3, 'Land: You played Island'), claimLine(M, 3, 'Land: You played Island')], [true, false]);
  eq('merging again adds nothing', mergeGameLog(M, S).length, M.length);
  eq('life at the end', lifeFromLog(S, { You: 38, Ann: 37 }).at(-1), { t: 3, l: { You: 38, Ann: 37 } });
  eq('life that does not add up', lifeFromLog(S, { You: 30, Ann: 37 }), null);
  eq('damage', damageFromLog(S).map(d => [d.src, d.n, d.c, d.to]), [['Bolt', 3, false, 'Ann'], ['Bear', 2, true, 'You']]);
};
