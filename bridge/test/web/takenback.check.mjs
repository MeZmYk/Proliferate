// another player's Undo: one log line for you, and nothing of what it was (table.js applyState, the loop over the updates)
import fs from 'node:fs';
import path from 'node:path';
export default async ({ eq, root }) => {
  const src = fs.readFileSync(path.join(root, 'bridge/web/app/table/table.js'), 'utf8').replace(/\r\n/g, '\n');
  const a = src.indexOf('    for (const u of evs) {\n      if (u.event === \'DamageDealt\''), loop = src.slice(a, src.indexOf('\n    }\n', a) + 6);
  const run = new Function('evs', `const said = [], toasts = [], s = { turn: 5 }, gameOver = false, recap = { damage() {} }, toast = t => toasts.push(t), addLog = (l, st, turn) => said.push(...l.map(x => x.text));\n${loop}\nreturn [said, toasts];`);
  // what the server sends (Decider.undone, pushState), and the same with more in it than it should have
  const sent = { type: 'update', event: 'TakenBack', turn: 5, state: { turn: 5, players: [] }, log: [] }, more = { ...sent, undone: 'Cast Grinning Demon', name: 'Grinning Demon', card: 77, spell: true };
  eq('one line, no toast', run([sent]), [['The last action was taken back.'], []]);
  eq('never what it was', run([more]), [['The last action was taken back.'], []]);
  eq('with the player\'s name', run([{ ...more, player: 'Hana' }]), [['Hana took back their last action.'], []]);
  eq('together with other updates: once', run([{ event: 'CardTapped' }, sent, { event: 'LandPlayed' }])[0].length, 1);
  eq('your own Undo, as before', run([{ event: 'Undo', undone: 'Cast Opt' }]), [['Undo: Cast Opt was taken back'], ['Undone: Cast Opt']]);
};
