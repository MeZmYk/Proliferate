// who dies in a combat, and trample damage (table/combatmath.js); hitBlocker / hitAttacker = [assigned, shown, sure]
import fs from 'node:fs';
import path from 'node:path';
export default async ({ eq, page, root }) => {
  const { whoDies, trampleSteps } = await page('table/combatmath.js');
  const c = (p, t, k = [], damage = 0) => ({ power: p, toughness: t, keywords: k, damage });
  const run = (name, cards, bo, opts, want) => eq(name, [...whoDies(new Map(bo), id => cards[id], (b, a) => opts?.[b + '-' + a])].sort().join(), want);
  run('plain 3/3 v 2/2',{1:c(3,3),2:c(2,2)},[[1,[2]]],null,'2');
  run('first strike',{1:c(3,3,['First Strike']),2:c(3,3)},[[1,[2]]],null,'2');
  run('gang plain',{1:c(5,5),2:c(2,2),3:c(3,3)},[[1,[2,3]]],null,'1,2,3');
  run('doubler attacker 3 v 0/5',{1:c(3,3),2:c(0,5)},[[1,[2]]],{'2-1':{hitBlocker:[3,6,6]}},'2');
  run('doubler cannot tell',{1:c(3,3),2:c(0,5)},[[1,[2]]],{'2-1':{hitBlocker:[3,6,3]}},'');
  run('prevention',{1:c(3,3),2:c(2,2)},[[1,[2]]],{'2-1':{hitBlocker:[3,0,0]}},'');
  run('gang doubled hitAttacker 2+1 doubled v 5',{1:c(0,5),2:c(2,2),3:c(1,1)},[[1,[2,3]]],{'2-1':{hitAttacker:[2,4,4]},'3-1':{hitAttacker:[1,2,2]}},'1');
  run('split ignores doubler',{1:c(3,9),2:c(0,2),3:c(0,2)},[[1,[2,3]]],{'2-1':{hitBlocker:[3,6,6]},'3-1':{hitBlocker:[3,6,6]}},'2');
  run('split, prevented blocker no skull',{1:c(9,9),2:c(0,2),3:c(0,2)},[[1,[2,3]]],{'2-1':{hitBlocker:[9,0,0]}},'3');
  run('FS doubled kills before hit back',{1:c(2,2,['First Strike']),2:c(5,4)},[[1,[2]]],{'2-1':{hitBlocker:[2,4,4]}},'2');
  run('deathtouch prevented',{1:c(1,1,['Deathtouch']),2:c(0,5)},[[1,[2]]],{'2-1':{hitBlocker:[1,0,0]}},'');
  run('trample prevent1',{1:c(5,5,['Trample']),2:c(0,3)},[[1,[2]]],{'2-1':{hitBlocker:[5,4,4]}},'');
  // N5: one creature blocks several attackers
  run('Palace Guard v 3/3, 2/2, 1/1',{1:c(3,3),2:c(2,2),3:c(1,1),4:c(1,4)},[[1,[4]],[2,[4]],[3,[4]]],null,'3,4');
  run('0/6 v 3/3 and 2/2 lives',{1:c(3,3),2:c(2,2),4:c(0,6)},[[1,[4]],[2,[4]]],null,'');
  run('indestructible blocker',{1:c(3,3),2:c(2,2),4:c(0,4,['Indestructible'])},[[1,[4]],[2,[4]]],null,'');
  run('first striker kills it first',{1:c(4,1,['First Strike']),2:c(1,1),4:c(3,4)},[[1,[4]],[2,[4]]],null,'4');
  run('both hits in one step',{1:c(4,3),2:c(1,1),4:c(4,4)},[[1,[4]],[2,[4]]],null,'1,2,4');
  run('3 power for two 2/2',{1:c(1,2),2:c(1,2),4:c(3,9)},[[1,[4]],[2,[4]]],null,'1');
  run('deathtouch blocker with 2 power',{1:c(1,5),2:c(1,5),4:c(2,9,['Deathtouch'])},[[1,[4]],[2,[4]]],null,'1,2');
  run('one prevented, the other not enough',{1:c(3,3),2:c(2,2),4:c(0,4)},[[1,[4]],[2,[4]]],{'4-1':{hitBlocker:[3,0,0]}},'');
  const ds = c(3, 3, ['Double Strike', 'Trample']);
  eq('trample: no field',trampleSteps(ds,3,[c(0,5)]), {"shown":[0,1],"sure":[0,1]});
  eq('trample: doubled',trampleSteps(ds,3,[c(0,5)],[{hitBlocker:[3,6,6]}]), {"shown":[0,3],"sure":[0,3]});
  eq('trample: cannot tell',trampleSteps(ds,3,[c(0,5)],[{hitBlocker:[3,6,3]}]), {"shown":[0,3],"sure":[0,1]});
  eq('trample: prevented',trampleSteps(ds,3,[c(0,5)],[{hitBlocker:[3,0,0]}]), {"shown":[0,0],"sure":[0,0]});
  eq('trample: p>soak prevented all',trampleSteps(c(5,5,ds.keywords),5,[c(0,3)],[{hitBlocker:[5,0,0]}]), {"shown":[2,2],"sure":[2,2]});
  eq('trample: single',trampleSteps(c(4,4,['Trample']),4,[c(0,5)]), {"shown":[0],"sure":[0]});
  // "LETHAL" on the block screen: what the server says about your life and poison (cantLoseLife, lethalDamage, poisonToLose, poisonNotSure)
  const { deadly } = await page('table/combatmath.js');
  for (const [name, me, life, poison, want] of [
    ['life reached', { life: 10 }, 10, 0, true], ['one short', { life: 10 }, 9, 0, false], ['nothing sure', { life: 0 }, 0, 0, false],
    ['Worship', { life: 10, cantLoseLife: true }, 40, 0, false], ['damage doubled as life loss', { life: 10, lethalDamage: 5 }, 5, 0, true],
    ['ten poison', { life: 40, poison: 4 }, 0, 6, true], ['a team needs 15', { life: 60, poison: 4, poisonToLose: 15 }, 0, 6, false],
    ['poison that may not count', { life: 40, poison: 9, poisonNotSure: true }, 0, 6, false], ['no player', null, 9, 9, false],
  ]) eq(`lethal: ${name}`, deadly(me, [0, life], poison, 10), want);
  // life gained in time or too late: [first-strike damage, regular damage]
  for (const [name, me, life, gain, want] of [
    ['lifelink with the same damage', { life: 5 }, [0, 7], [0, 3], false], ['lifelink one short', { life: 5 }, [0, 8], [0, 3], true],
    ['first-strike lifelink comes before', { life: 5 }, [0, 7], [3, 0], false], ['lifelink after the deadly first strike', { life: 5 }, [5, 0], [0, 9], true],
    ['damage counts double, life does not', { life: 10, lethalDamage: 5 }, [0, 6], [0, 2], true],
  ]) eq(`lethal: ${name}`, deadly(me, life, 0, 10, gain), want);
  // who is gone before the regular damage, and the life your blockers give for sure (the same fight as who dies)
  const { fight, hitSteps } = await page('table/combatmath.js');
  const F = ['First Strike'], L = ['Lifelink'], FL = ['First Strike', 'Lifelink'], X = ['Trample'];
  const f = (name, cards, bo, want, opts, how) => { const r = fight(new Map(bo), id => cards[id], (b, a) => opts?.[b + '-' + a], how); eq(`fight: ${name}`, [[...r.first].sort().join(), r.gain], want); };
  f('first strike kills the trampler', { 1: c(5, 3, X), 2: c(3, 1, F) }, [[1, [2]]], ['1', [0, 0]]);
  f('it survives the first strike', { 1: c(5, 4, X), 2: c(3, 1, F) }, [[1, [2]]], ['', [0, 0]]);
  f('first strike with deathtouch', { 1: c(9, 9, X), 2: c(1, 1, ['First Strike', 'Deathtouch']) }, [[1, [2]]], ['1', [0, 0]]);
  f('indestructible trampler', { 1: c(5, 3, ['Trample', 'Indestructible']), 2: c(3, 1, F) }, [[1, [2]]], ['', [0, 0]]);
  f('it may regenerate', { 1: c(5, 3, X), 2: c(3, 1, F) }, [[1, [2]]], ['', [0, 0]], null, { saves: () => true });
  f('the first strike is prevented', { 1: c(5, 3, X), 2: c(3, 1, F) }, [[1, [2]]], ['', [0, 0]], { '2-1': { hitAttacker: [3, 0, 0] } });
  f('one first striker in front of two', { 1: c(5, 3, X), 3: c(5, 3, X), 2: c(3, 1, F) }, [[1, [2]], [3, [2]]], ['', [0, 0]]);
  f('a blocker killed by first strike', { 1: c(3, 3, F), 3: c(5, 9, X), 2: c(1, 3) }, [[1, [2]], [3, [2]]], ['2', [0, 0]]);
  f('lifelink', { 1: c(5, 5), 2: c(3, 3, L) }, [[1, [2]]], ['', [0, 3]]);
  f('lifelink and first strike', { 1: c(5, 5), 2: c(3, 3, FL) }, [[1, [2]]], ['', [3, 0]]);
  f('lifelink and double strike', { 1: c(5, 9), 2: c(3, 3, ['Double Strike', 'Lifelink']) }, [[1, [2]]], ['', [3, 3]]);
  f('double strike, dead after the first hit', { 1: c(5, 3), 2: c(3, 3, ['Double Strike', 'Lifelink']) }, [[1, [2]]], ['1', [3, 0]]);
  f('the lifelinker dies first', { 1: c(3, 5, F), 2: c(3, 3, L) }, [[1, [2]]], ['2', [0, 0]]);
  f('the lifelinker survives the first strike', { 1: c(2, 5, F), 2: c(3, 3, L) }, [[1, [2]]], ['', [0, 3]]);
  f('a first striker beside it kills the attacker', { 1: c(5, 3), 2: c(3, 3, L), 4: c(3, 3, F) }, [[1, [2, 4]]], ['1', [0, 0]]);
  f('doubled lifelink', { 1: c(5, 9), 2: c(3, 3, L) }, [[1, [2]]], ['', [0, 6]], { '2-1': { hitAttacker: [3, 6, 6] } });
  f('lifelink that can not be told', { 1: c(5, 9), 2: c(3, 3, L) }, [[1, [2]]], ['', [0, 0]], { '2-1': { hitAttacker: [3, 3, 0] } });
  f('lifelink in front of two', { 1: c(5, 5), 3: c(5, 5), 2: c(3, 3, L) }, [[1, [2]], [3, [2]]], ['', [0, 3]]);
  f('no life for you', { 1: c(5, 5), 2: c(3, 3, L) }, [[1, [2]]], ['', [0, 0]], null, { yours: () => false });
  f('someone else blocks it too', { 1: c(5, 5), 2: c(3, 3, L) }, [[1, [2]]], ['', [0, 0]], null, { others: () => true });
  eq('hit steps', [c(1, 1), c(1, 1, F), c(1, 1, ['Double Strike'])].map(hitSteps), [[1], [0], [0, 1]]);
  // bands (A-51): each once, and blocking one of a band blocks all of it
  const { bandsOf, withBands } = await page('table/combatmath.js');
  const bands = bandsOf([{ id: 1, band: [2] }, { id: 2, band: [1] }, { id: 3 }, { id: 4, band: [] }]);
  eq('bands: each once', [bands, bandsOf(undefined)], [[[1, 2]], []]);
  eq('bands: one blocked, all blocked', [...withBands(new Map([[1, [8]], [3, [9]]]), bands)], [[1, [8]], [3, [9]], [2, [8]]]);
  eq('bands: not blocked', [...withBands(new Map([[3, [9]]]), bands)], [[3, [9]]]);
  f('a first striker in front of a band: which one dies is not known', { 1: c(3, 3), 2: c(3, 3), 8: c(3, 9, F) }, [...withBands(new Map([[1, [8]]]), [[1, 2]])], ['', [0, 0]]);
  // the first-strike damage can make a lifelinker smaller: then its life isn't certain
  f('the lord beside the lifelinker dies first', { 1: c(2, 2), 3: c(3, 3, F), 2: c(3, 3, L), 4: c(2, 2) }, [[1, [2]], [3, [4]]], ['4', [0, 0]]);
  f('nobody can die first', { 1: c(2, 2), 3: c(1, 3, F), 2: c(3, 3, L), 4: c(2, 2) }, [[1, [2]], [3, [4]]], ['', [0, 3]]);
  f('a first striker with infect', { 1: c(1, 5, ['First Strike', 'Infect']), 2: c(3, 3, L) }, [[1, [2]]], ['', [0, 0]]);
  f('a first striker with wither', { 1: c(1, 5, ['First Strike', 'Wither']), 2: c(3, 3, L) }, [[1, [2]]], ['', [0, 0]]);
  f('wither without first strike', { 1: c(1, 5, ['Wither']), 2: c(3, 3, L) }, [[1, [2]]], ['', [0, 3]]);
  f('a first-strike fight elsewhere', { 1: c(1, 5), 2: c(3, 3, L) }, [[1, [2]]], ['', [0, 0]], null, { doubt: true });

  // the whole sum of the block screen: cards 1-9 attack, 10 and up are yours; x = more about an attacker, o = more about the question
  const { damageToYou, mateMayBlock, sizesOthers } = await page('table/combatmath.js');
  const sum = (cards, bo, { life = 40, x = {}, opts, ...o } = {}) => {
    const me = { life, battlefield: [], ...o.me };
    return damageToYou({ combat: Object.keys(cards).map(Number).filter(id => id < 10).map(id => ({ id, attacking: 'You', ...x[id] })), myName: 'You', blockersOf: new Map(bo), card: id => cards[id],
      opt: (b, a) => opts?.[b + '-' + a], mine: id => id >= 10 && id < 20, all: Object.entries(cards).map(([id, x]) => ({ id: +id, ...x })), ...o, me });
  };
  const S = (name, r, want) => eq(`sum: ${name}`, [r.unblocked, r.trample, r.lethal], want);
  S('nobody blocks', sum({ 1: c(3, 3), 2: c(2, 2, ['Double Strike']) }, [], { life: 7 }), [7, 0, true]);
  S('one blocked', sum({ 1: c(3, 3), 2: c(2, 2), 10: c(1, 1) }, [[1, [10]]], { life: 3 }), [2, 0, false]);
  S('Palace Guard in front of two 5/5 tramplers', sum({ 1: c(5, 5, X), 2: c(5, 5, X), 10: c(1, 4) }, [[1, [10]], [2, [10]]], { life: 6 }), [0, 6, true]);
  const pair = { 1: { band: [2] }, 2: { band: [1] } };
  S('a band of 3/3 and a 3/3 trampler, a 0/3 blocks', sum({ 1: c(3, 3), 2: c(3, 3, X), 10: c(0, 3) }, [[1, [10]]], { x: pair }), [0, 3, false]);
  S('a band of 1/1 and a 5/5 trampler, a 0/4 blocks', sum({ 1: c(1, 1), 2: c(5, 5, X), 10: c(0, 4) }, [[1, [10]]], { x: pair, life: 3 }), [0, 2, false]);
  S('a band that is not blocked', sum({ 1: c(1, 1), 2: c(5, 5, X), 10: c(0, 4) }, [], { x: pair }), [6, 0, false]);
  S('never more than its power', sum({ 1: c(9, 9), 2: c(2, 2, X), 10: c(0, 3) }, [[1, [10]], [2, [10]]]), [0, 2, false]);
  S('trample and deathtouch', sum({ 1: c(5, 5, ['Trample', 'Deathtouch']), 10: c(0, 9), 11: c(0, 9) }, [[1, [10, 11]]]), [0, 3, false]);
  S('a deathtoucher beside a trampler', sum({ 1: c(1, 1, ['Deathtouch']), 2: c(5, 5, X), 10: c(0, 9) }, [[1, [10]], [2, [10]]]), [0, 5, false]);
  S('the blocker is dead before the regular damage', sum({ 1: c(4, 4, F), 2: c(5, 5, X), 10: c(0, 4) }, [[1, [10]], [2, [10]]]), [0, 5, false]);
  S('part of it is used up by first strike', sum({ 1: c(2, 2, F), 2: c(5, 5, X), 10: c(0, 4) }, [[1, [10]], [2, [10]]]), [0, 3, false]);
  S('double strike and trample', sum({ 1: ds, 10: c(0, 5) }, [[1, [10]]]), [0, 1, false]);
  S('your first striker kills the trampler', sum({ 1: c(6, 3, X), 10: c(3, 1, F) }, [[1, [10]]], { life: 4 }), [0, 0, false]);
  S('it has a shield counter', sum({ 1: { ...c(6, 3, X), counters: { SHIELD: 1 } }, 10: c(3, 1, F) }, [[1, [10]]], { life: 4 }), [0, 5, false]);
  const lord = { 1: c(2, 2), 2: c(3, 3, F), 3: c(7, 7), 10: c(3, 3, L), 11: { ...c(2, 2), text: 'Other creatures you control get +1/+1.' } };
  const lorded = sum(lord, [[1, [10]], [2, [11]]], { life: 5 });
  S('the lord dies, so 3 life is not certain', lorded, [7, 0, false]);
  eq('sum: the numbers may change', [lorded, sum(lord, [[1, [10]], [2, [11]]]), sum(lord, [[1, [10]]], { life: 5 })].map(r => [r.maybeLethal, r.shaky]), [[true, false], [false, true], [false, false]]);   // (the last one: the lord lives, and you are dead for sure)
  S('lifelink in time', sum({ 1: c(2, 2), 3: c(7, 7), 10: c(3, 3, L) }, [[1, [10]]], { life: 5 }), [7, 0, false]);
  S('no life while you can not gain any', sum({ 1: c(2, 2), 3: c(7, 7), 10: c(3, 3, L) }, [[1, [10]]], { life: 5, me: { lifeCant: ['gain'] } }), [7, 0, true]);
  S('Thorn Elemental', sum({ 1: { ...c(7, 7), text: "You may have Thorn Elemental assign its combat damage as though it weren't blocked." }, 10: c(0, 9) }, [[1, [10]]], { life: 7 }), [0, 7, true]);
  S('asUnblocked from the server', sum({ 1: c(7, 7), 10: c(0, 9) }, [[1, [10]]], { life: 7, x: { 1: { asUnblocked: true } } }), [0, 7, true]);
  { // J-31: it has no trample, so the screen must not call it that
    const thorn = { ...c(7, 7), text: "You may have Thorn Elemental assign its combat damage as though it weren't blocked." };
    const src = fs.readFileSync(path.join(root, 'bridge/web/app/table/decide.js'), 'utf8'), line = /if \(incoming > 0\) parts\.push\((`.*`)\);/.exec(src)[1];
    const says = r => new Function('r', `const { unblocked, trample, past, team } = r, incoming = unblocked + trample; return ${line};`)(r);
    eq('Thorn Elemental blocked, 9 more unblocked', says(sum({ 1: thorn, 2: c(9, 9), 10: c(0, 9) }, [[1, [10]]])), '16 damage to you (7 past the blockers)');
    eq('... and a 5/5 trampler behind a 0/2', says(sum({ 1: thorn, 2: c(5, 5, X), 10: c(0, 9), 11: c(0, 2) }, [[1, [10]], [2, [11]]])), '10 damage to you (3 trample, 7 past the blockers)');
    eq('... a trampler alone, as before', says(sum({ 2: c(5, 5, X), 11: c(0, 2) }, [[2, [11]]])), '3 damage to you (3 trample)');
    eq('... nothing blocked', says(sum({ 1: thorn }, [])), '7 damage to you');
  }
  S('asUnblocked, but a blocker has banding', sum({ 1: c(7, 7), 10: c(0, 9, ['Banding']) }, [[1, [10]]], { life: 7, x: { 1: { asUnblocked: true } } }), [0, 0, false]);
  S('trample into a blocker with banding', sum({ 1: c(7, 7, X), 10: c(1, 1, ['Banding']) }, [[1, [10]]], { life: 6 }), [0, 0, false]);
  const inf = sum({ 1: c(4, 4, ['Infect']), 2: c(2, 2, ['Toxic 1']) }, [], { me: { poison: 5 } });
  eq('sum: infect and toxic', [inf.unblocked, inf.poison, inf.lethal], [2, 5, true]);
  S('doubled by the server', sum({ 1: c(3, 3) }, [], { life: 6, x: { 1: { hits: [[3, 6, 6]] } } }), [6, 0, true]);
  S('doubled, but not certain', sum({ 1: c(3, 3) }, [], { life: 6, x: { 1: { hits: [[3, 6, 3]] } } }), [6, 0, false]);
  const cm = { ...c(6, 6), commander: true }, taken = n => ({ commanderDamageKills: true, commanderDamage: [{ id: 1, damage: n }] });
  eq('sum: 21 from a commander', [sum({ 1: cm }, [], { me: taken(15) }).cmd, sum({ 1: cm }, [], { me: taken(14) }).cmd], [{ id: 1, total: 21 }, null]);
  const ally = sum({ 1: cm, 20: c(1, 1) }, [], { x: { 1: { attacking: 'Ann', hitsTeam: true } }, me: taken(0), player: () => taken(15) });
  eq('sum: your teammate is attacked', [ally.unblocked, ally.team, ally.cmd], [6, true, { id: 1, total: 21 }]);
  S('your teammate blocked it', sum({ 1: c(6, 6), 20: c(1, 1) }, [], { x: { 1: { attacking: 'Ann', hitsTeam: true, blockedBy: [{ id: 20 }] } } }), [0, 0, false]);
  S('someone else is attacked', sum({ 1: c(6, 6) }, [], { x: { 1: { attacking: 'Bob' } } }), [0, 0, false]);
  S('these are not your blocks', sum({ 1: c(6, 6) }, [], { watching: true }), [0, 0, false]);
  const pw = { id: 15, loyalty: 4 };
  eq('sum: your planeswalker', [...sum({ 1: c(5, 5) }, [], { x: { 1: { attacking: 'Jace', attackingId: 15 } }, me: { battlefield: [pw] } }).planeswalkers], [[pw, [5, 5]]]);
  eq('sizes others', ['Other Elves you control get +1/+1.', 'Each other creature you control gets +1/+1.', 'Creatures your opponents control get -1/-1.', 'Creatures you control get +2/+2 until end of turn.', 'Tarmogoyf gets +1/+1 for each card.', ''].map(sizesOthers), [true, true, true, false, false, false]);

  // LETHAL is never said when you could live: what the first-strike damage can change before the regular damage
  const t = (x, text, more) => ({ ...x, text, ...more }), W = (name, r, want) => eq(`sure: ${name}`, [r.unblocked, r.trample, [r.lethal && 'LETHAL', r.maybeLethal && 'may be', r.shaky && 'may change'].filter(Boolean).join(' and ')], want);
  const knight = c(2, 2, F), bears = c(2, 2), FX = ['First Strike', 'Trample'];
  W('Gavony Ironwright: at 4 life the Bears are 3/6', sum({ 1: knight, 2: c(6, 6, X), 10: bears, 11: t(c(1, 4), 'Fateful hour \u2014 As long as you have 5 or less life, other creatures you control get +1/+4.') }, [[2, [10]]], { life: 6 }), [2, 4, 'may be']);
  W('Malignus is smaller after the first hit', sum({ 1: knight, 2: t(bears, "Malignus's power and toughness are each equal to half the highest life total among your opponents, rounded up.") }, [], { life: 4 }), [4, 0, 'may be']);
  W('Tarmogoyf grows when the Bears die', sum({ 1: knight, 2: c(5, 5, X), 10: bears, 11: t(c(1, 2), "Tarmogoyf's power is equal to the number of card types among cards in all graveyards and its toughness is equal to that number plus 1.") }, [[1, [10]], [2, [11]]], { life: 3 }), [0, 3, 'may be']);
  W('Sower of Temptation dies, the stolen Craw Wurm goes home', sum({ 1: t(c(2, 2, ['Flying']), 'Flying\nWhen Sower of Temptation enters, gain control of target creature for as long as Sower of Temptation remains on the battlefield.'), 2: c(6, 4), 10: c(2, 3, ['Flying', ...F]) }, [[1, [10]]], { life: 6 }), [6, 0, 'may be']);
  W('a regenerated attacker leaves combat', sum({ 1: { ...c(6, 3, X), shields: 1 }, 10: c(3, 1, F) }, [[1, [10]]], { life: 4 }), [0, 0, '']);
  W('it may regenerate or die, by its text', sum({ 1: t(c(6, 3, X), '{B}: Regenerate Trampler.'), 10: c(3, 1, F) }, [[1, [10]]], { life: 4 }), [0, 0, '']);
  for (const k of ['Infect', 'Wither']) W(`a first striker with ${k} makes the attacker smaller`, sum({ 1: c(5, 5, X), 10: c(1, 1, ['First Strike', k]) }, [[1, [10]]], { life: 4 }), [0, 4, 'may be']);
  W('one first striker blocks two tramplers: which one it kills is up to you', sum({ 1: c(5, 3, X), 2: c(5, 3, X), 10: c(3, 1, F) }, [[1, [10]], [2, [10]]], { life: 5 }), [0, 9, 'may be']);
  const umbra = { attachedTo: 10, keywords: ['Umbra armor'] };
  W('umbra armor: the blocker is still there', sum({ 1: c(4, 9, ['Double Strike', 'Trample']), 10: c(3, 3), 11: umbra }, [[1, [10]]], { life: 5 }), [0, 2, '']);
  W('the lord dies, but the smaller lifelinker saves you at 6', sum(lord, [[1, [10]], [2, [11]]], { life: 6 }), [7, 0, 'may be']);
  W('Boon Reflection: twice the life', sum({ 1: bears, 3: c(7, 7), 10: c(3, 3, L), 11: { text: 'If you would gain life, you gain twice that much life instead.' } }, [[1, [10]]], { life: 5 }), [7, 0, 'may be']);
  const mate = { 20: c(1, 1), 1: { attacking: 'Ann', hitsTeam: true, blockedBy: [{ id: 20 }] } };
  W("a teammate's blocker beside your lifelinker", sum({ 1: c(2, 2), 3: c(7, 7), 10: c(3, 3, L), 20: mate[20] }, [[1, [10]]], { life: 5, x: { 1: mate[1] } }), [7, 0, 'may be']);
  W("a teammate's own lifelinker", sum({ 1: c(2, 2), 3: c(7, 7), 20: c(3, 3, L) }, [], { life: 5, x: { 1: mate[1] } }), [7, 0, 'may be']);
  W('your teammate blocked an attacker of yours', sum({ 1: c(6, 6), 20: mate[20] }, [], { life: 6, x: { 1: { blockedBy: [{ id: 20 }] } } }), [0, 0, '']);
  W("a teammate's first striker may kill the trampler", sum({ 1: c(6, 3, X), 20: c(3, 1, F) }, [], { life: 5, x: { 1: { ...mate[1] } } }), [0, 5, 'may be']);
  W('an emblem counts as well', sum({ 1: knight, 2: bears, 10: bears }, [], { life: 4, all: [{ text: 'Whenever you are dealt damage, you gain 1 life.' }] }), [4, 0, 'may be']);
  W('your teammate blocked it, and your creature too', sum({ 1: c(6, 6, X), 10: c(1, 1), 20: c(0, 5) }, [[1, [10]]], { life: 5, x: { 1: { blockedBy: [{ id: 20 }] } } }), [0, 0, '']);
  W('a teammate may still block after you', sum({ 1: c(5, 5) }, [], { life: 5, mateBlocks: true }), [5, 0, 'may be']);
  const team = (bf, combat = [], more) => mateMayBlock({ variant: { sharedLife: true, allies: ['Ann'], ...more }, combat, players: [{ name: 'You', battlefield: [{ id: 9, types: ['Creature'] }] }, { name: 'Ann', battlefield: bf }] }, 'You'), hers = { id: 20, types: ['Creature'] };
  eq('sure: may a teammate still block', [team([hers]), team([{ ...hers, tapped: true }]), team([{ id: 21, types: ['Land'] }]), team([hers], [{ id: 1, blockedBy: [{ id: 20 }] }]), team([hers], [], { sharedLife: false }), team([hers], [], { allies: [] })], [true, false, false, false, false, false]);
  for (const [n, text] of [['Veteran Bodyguard', 'As long as Veteran Bodyguard is untapped, all damage that would be dealt to you by unblocked creatures is dealt to Veteran Bodyguard instead.'],
    ['Kjeldoran Royal Guard', '{T}: All combat damage that would be dealt to you by unblocked creatures this turn is dealt to Kjeldoran Royal Guard instead.'],
    ['Exquisite Archangel', 'Flying\nIf you would lose the game, instead exile Exquisite Archangel and your life total becomes equal to your starting life total.'],
    ['Stunning Reversal', 'The next time you would lose the game this turn, instead draw seven cards and your life total becomes 1.']]) W(n, sum({ 1: c(9, 9), 11: t(c(2, 5), text) }, [], { life: 5 }), [9, 0, 'may be']);
  W('ninjutsu saves nobody', sum({ 1: t(c(5, 5), 'Ninjutsu {U} ({U}, Return an unblocked attacker you control to hand: Put this card onto the battlefield from your hand tapped and attacking.)') }, [], { life: 5 }), [5, 0, 'LETHAL']);
  // Defensive Formation: you divide the damage of what attacks you
  const formation = t({}, "Rather than the attacking player, you assign the combat damage of each creature attacking you. You can divide that creature's combat damage as you choose among any of the creatures blocking it."), thorn = t(c(7, 7), "You may have Thorn Elemental assign its combat damage as though it weren't blocked.");
  W('Defensive Formation: nothing tramples over', sum({ 1: c(7, 7, X), 10: c(1, 1), 11: formation }, [[1, [10]]], { life: 6 }), [0, 0, '']);
  W('Defensive Formation: nor past your blocker', sum({ 1: thorn, 10: c(1, 1), 11: formation }, [[1, [10]]], { life: 7 }), [0, 0, '']);
  W('Defensive Formation: an unblocked one still hits', sum({ 1: c(7, 7, X), 11: formation }, [], { life: 7 }), [7, 0, 'LETHAL']);
  W("somebody else's Defensive Formation", sum({ 1: c(7, 7, X), 10: c(1, 1), 30: formation }, [[1, [10]]], { life: 6 }), [0, 6, 'LETHAL']);
  // what looks safe may still kill you
  const safe = { cantLoseLife: true }, six = c(6, 6), valor = (o, more) => sum({ 1: six, 10: c(2, 2), ...more }, [[1, [10]]], { life: 5, opts: { '10-1': { hitBlocker: [6, 0, 0] } }, ...o });
  W("Sivvi's Valor: your blocker's damage is dealt to you", valor(), [0, 0, 'may be']);
  W("Sivvi's Valor, but you have more life", valor({ life: 7 }), [0, 0, '']);
  W('protection explains it: no alarm', valor({}, { 10: c(2, 2, ['Protection from red']) }), [0, 0, '']);
  W('Fog explains it: no alarm', valor({ x: { 1: { hits: [[6, 0, 0]] } } }), [0, 0, '']);
  W('Worship, and your only creature dies first', sum({ 1: c(3, 3, F), 2: c(5, 5), 10: bears }, [[1, [10]]], { life: 5, me: safe }), [5, 0, 'may be']);
  W('Worship, and nothing dies first', sum({ 1: c(3, 3), 2: c(5, 5), 10: bears }, [[1, [10]]], { life: 5, me: safe }), [5, 0, '']);
  const unlife = t({}, "You don't lose the game for having 0 or less life.\nAs long as you have 0 or less life, all damage is dealt to you as though its source had infect. (Damage is dealt to you in the form of poison counters.)");
  const at0 = (life, n, k, poison = 0) => sum({ 1: c(n, n, k), 11: unlife }, [], { life, me: { ...safe, poison } });
  W('Phyrexian Unlife at 0 life: ten poison', at0(0, 10), [10, 0, 'may be']);
  W('Phyrexian Unlife at 0 life: three of ten', at0(0, 3), [3, 0, '']);
  W('Phyrexian Unlife: the second hit is poison', at0(5, 5, ['Double Strike'], 5), [10, 0, 'may be']);
  W('Phyrexian Unlife at 5 life: one hit is only damage', at0(5, 12), [12, 0, '']);
  W('a shield counter explains it: no alarm', valor({}, { 10: { ...c(2, 2), counters: { SHIELD: 1 } } }), [0, 0, '']);
  // Alms Beast gives your blocker lifelink: never LETHAL
  W('Alms Beast', sum({ 1: t(c(6, 6), 'Creatures blocking or blocked by Alms Beast have lifelink.'), 2: c(5, 5), 10: c(3, 3) }, [[1, [10]]], { life: 5 }), [5, 0, 'may be']);
  // blocking costs life, or makes a trampler bigger
  const afflict = (n, more) => t(c(4, 6, [`Afflict ${n}`]), `Afflict ${n} (Whenever this creature becomes blocked, defending player loses ${n} life.)`, more);
  W('afflict 3 at 3 life', sum({ 1: afflict(3), 10: c(2, 2) }, [[1, [10]]], { life: 3 }), [0, 0, 'may be']);
  W('afflict 3 at 4 life', sum({ 1: afflict(3), 10: c(2, 2) }, [[1, [10]]], { life: 4 }), [0, 0, '']);
  W('afflict 3, not blocked', sum({ 1: afflict(3), 10: c(2, 2) }, [], { life: 5 }), [4, 0, '']);
  W('afflict 3 and 2 damage at 5 life', sum({ 1: afflict(3), 2: c(2, 2), 10: c(2, 2) }, [[1, [10]]], { life: 5 }), [2, 0, 'may be']);
  W('afflict comes before your lifelink', sum({ 1: afflict(3), 10: c(5, 5, ['Lifelink']) }, [[1, [10]]], { life: 3 }), [0, 0, 'may be']);
  const worship = t({}, 'If you control a creature, damage that would reduce your life total to less than 1 reduces it to 1 instead.');
  W('Worship stops damage, not afflict', sum({ 1: afflict(3), 10: c(2, 2), 11: worship }, [[1, [10]]], { life: 3, me: safe }), [0, 0, 'may be']);
  W("afflict, but your life can't be lost", sum({ 1: afflict(3), 10: c(2, 2) }, [[1, [10]]], { life: 3, me: { cantLoseLife: true, lifeCant: ['lose'] } }), [0, 0, '']);
  W('Vedalken Ghoul', sum({ 1: t(c(1, 1), 'Whenever Vedalken Ghoul becomes blocked, defending player loses 4 life.'), 10: c(2, 2) }, [[1, [10]]], { life: 4 }), [0, 0, 'may be']);
  const sower = t(c(8, 6), "Whenever Gloom Sower becomes blocked by a creature, that creature's controller loses 2 life and you gain 2 life.");
  W('Gloom Sower, two blockers', sum({ 1: sower, 10: c(2, 2), 11: c(2, 2) }, [[1, [10, 11]]], { life: 4 }), [0, 0, 'may be']);
  W('Gloom Sower, one blocker', sum({ 1: sower, 10: c(2, 2) }, [[1, [10]]], { life: 4 }), [0, 0, '']);
  const giant = t(c(6, 4, ['Trample', 'Rampage 2']), 'Trample\nRampage 2 (Whenever this creature becomes blocked, it gets +2/+2 until end of turn for each creature blocking it beyond the first.)');
  W('Craw Giant, two blockers: 8 against 4', sum({ 1: giant, 10: c(2, 2), 11: c(2, 2) }, [[1, [10, 11]]], { life: 4 }), [0, 2, 'may be']);
  W('Craw Giant, one blocker: no bigger', sum({ 1: giant, 10: c(2, 2) }, [[1, [10]]], { life: 5 }), [0, 4, '']);
  W('Craw Giant, the blockers soak it up', sum({ 1: giant, 10: c(0, 4), 11: c(0, 4) }, [[1, [10, 11]]], { life: 1 }), [0, 0, '']);
  W('Craw Giant with only the keyword', sum({ 1: c(6, 4, ['Trample', 'Rampage 2']), 10: c(2, 2), 11: c(2, 2) }, [[1, [10, 11]]], { life: 4 }), [0, 2, 'may be']);
  // everyday boards with a first striker (it deals 2, the 5/5 the rest): what a card in play says must matter in combat
  const strike = (extra, o) => sum({ 1: c(2, 2, F), 2: c(5, 5), 30: extra }, [], { life: 7, ...o });
  W('a first striker and Temple Garden', strike(t({}, "({T}: Add {G} or {W}.)\nAs Temple Garden enters, you may pay 2 life. If you don't, it enters tapped.")), [7, 0, 'LETHAL']);
  W('a first striker and Bojuka Bog', strike(t({}, "Bojuka Bog enters tapped.\nWhen Bojuka Bog enters, exile all cards from target player's graveyard.\n{T}: Add {B}.")), [7, 0, 'LETHAL']);
  W('a first striker and Cabal Coffers', strike(t({}, '{2}, {T}: Add {B} for each Swamp you control.')), [7, 0, 'LETHAL']);
  W('a first striker and Soul Warden: not sure', strike(t(c(1, 1), 'Whenever another creature enters, you gain 1 life.')), [7, 0, 'may be']);
  W("their Platinum Angel doesn't save you", sum({ 1: c(5, 5), 30: t(c(4, 4), "You can't lose the game and your opponents can't win the game.") }, [], { life: 5 }), [5, 0, 'LETHAL']);
  W("their Abyssal Persecutor does", sum({ 1: c(5, 5), 30: t(c(6, 6), "You can't win the game and your opponents can't lose the game.") }, [], { life: 5 }), [5, 0, 'may be']);
  const frost = t(c(0, 7, ['Defender']), "Whenever Wall of Frost blocks a creature, that creature doesn't untap during its controller's next untap step.", { name: 'Wall of Frost' });
  W("your Wall of Frost isn't blocking", sum({ 1: c(3, 3), 2: c(5, 5), 10: c(2, 2), 11: frost }, [[1, [10]]], { life: 5 }), [5, 0, 'LETHAL']);
  // never LETHAL: blocking changes a size, or an emblem saves you
  W('Crescendo of War', sum({ 1: c(3, 3), 2: c(7, 7), 10: c(2, 2, ['Lifelink']), 11: t({}, 'Attacking creatures get +1/+0 for each strife counter on Crescendo of War.\nBlocking creatures you control get +1/+0 for each strife counter on Crescendo of War.') }, [[1, [10]]], { life: 4 }), [7, 0, 'may be']);
  W('Rampaging Cyclops', sum({ 1: t(c(6, 4, ['Trample']), 'Rampaging Cyclops gets -2/-0 as long as two or more creatures are blocking it.'), 10: c(2, 2), 11: c(1, 2) }, [[1, [10, 11]]], { life: 2 }), [0, 2, 'may be']);
  const emblem = { name: 'Emblem', text: 'If you would lose the game, instead your life total becomes 20.' };
  W("Puresteel Angel's emblem", sum({ 1: c(5, 5) }, [], { life: 5, me: { command: [emblem] } }), [5, 0, 'may be']);
  W('a commander in the command zone with the same words', sum({ 1: c(5, 5) }, [], { life: 5, me: { command: [{ ...emblem, name: 'Nira', commander: true }] } }), [5, 0, 'LETHAL']);
  // silent before: flanking, a blocker that shrinks, trample over planeswalkers
  W('flanking and trample: 4 against 1', sum({ 1: c(4, 2, ['Flanking', 'Trample']), 10: c(2, 2) }, [[1, [10]]], { life: 3 }), [0, 2, 'may be']);
  W('The Muckslinger Gang', sum({ 1: c(6, 6, ['Trample']), 10: c(5, 5), 11: t(c(3, 3), "Each other creature you control gets +3/+3 as long as it's not attacking or blocking.") }, [[1, [10]]], { life: 4 }), [0, 1, 'may be']);
  const walker = { battlefield: [{ id: 15, name: 'Jace', loyalty: 3 }] }, jace = { 1: { attacking: 'Jace', attackingId: 15 } };
  W('trample over planeswalkers', sum({ 1: c(7, 7, ['Trample', 'Trample over planeswalkers']) }, [], { life: 4, me: walker, x: jace }), [0, 0, 'may be']);
  W('plain trample at a planeswalker', sum({ 1: c(7, 7, ['Trample']) }, [], { life: 4, me: walker, x: jace }), [0, 0, '']);
  // needless before
  W('damage halved for everybody', sum({ 1: c(6, 6), 10: c(2, 2) }, [[1, [10]]], { life: 3, x: { 1: { hits: [[6, 3, 3]] } }, opts: { '10-1': { hitBlocker: [6, 3, 3] } } }), [0, 0, '']);
  const emperion = t(c(8, 8), "Your life total can't change. (You can't gain or lose life. You can't pay any amount of life except 0.)"), fixed = { cantLoseLife: true, lifeCant: ['lose', 'gain'] };
  W('Platinum Emperion, another creature dies first', sum({ 1: c(2, 2, F), 2: c(9, 9), 10: c(1, 1), 11: emperion }, [[1, [10]]], { life: 5, me: fixed }), [9, 0, '']);
  W('Platinum Emperion dies first', sum({ 1: c(9, 9, F), 2: c(9, 9), 11: emperion }, [[1, [11]]], { life: 5, me: fixed }), [9, 0, 'may be']);
  // the server's marks: saved only once (The Golden Throne), and commander damage or poison held off by a creature that dies first
  const throne = more => sum({ 1: c(4, 4, ['Double Strike']) }, [], { life: 4, me: { cantLoseLife: true, ...more } });
  W('The Golden Throne: the second hit kills', throne({ savedOnce: true }), [8, 0, 'may be']);
  W('without the mark: as before', throne({}), [8, 0, '']);
  const archangel = t(c(5, 5), 'Flying\nIf you would lose the game, instead exile Exquisite Archangel and your life total becomes equal to your starting life total.');
  W('Exquisite Archangel: back at full life', sum({ 1: c(4, 4, ['Double Strike']), 11: archangel }, [], { life: 4, me: { cantLoseLife: true, savedOnce: true } }), [8, 0, '']);
  W('The Golden Throne: one hit only', sum({ 1: c(4, 4) }, [], { life: 4, me: { cantLoseLife: true, savedOnce: true } }), [4, 0, '']);
  // N6 to N9, P1 to P8 (the hunt). Nothing in play tells it, the server does: never LETHAL with "lethalDoubt", nor with "lethalDoubtFirst" when a first or double striker fights
  const N = (name, field, cards, bo, life, n, more = {}, x) => { for (const [me, says] of [[more, 'LETHAL'], [{ ...more, [field]: true }, 'may be']]) W(`${name}: ${says}`, sum(cards, bo, { life, me, x }), [...n, says]); };
  const D = ['Double Strike'], ALL = 'lethalDoubt', FIRST = 'lethalDoubtFirst';
  N('Battle Cry resolved', ALL, { 1: c(5, 5, ['Trample']), 10: c(2, 2) }, [[1, [10]]], 3, [0, 3]);
  N('21 commander damage', ALL, { 1: { ...c(6, 6), commander: true } }, [], 40, [6, 0], { commanderDamageKills: true, commanderDamage: [{ id: 1, damage: 15 }] });
  N('ten poison', ALL, { 1: c(4, 4, ['Infect']) }, [], 40, [0, 0], { poison: 6 });
  N('a stolen Craw Wurm, its owner is hit first (Control Magic, Act of Treason)', FIRST, { 1: c(2, 2, F), 2: c(6, 4) }, [], 6, [6, 0], {}, { 1: { attacking: 'Bob' } });
  N('Spiritualize, Vigorous Charge or Harsh Justice and a double striker', FIRST, { 1: c(1, 2, D) }, [], 2, [2, 0]);
  N('Glyph of Life, a first striker is blocked', FIRST, { 1: c(2, 2, F), 2: c(5, 5), 10: c(0, 4) }, [[1, [10]]], 5, [5, 0]);
  N('Shriveling Rot, your first striker blocks', FIRST, { 1: c(5, 5, ['Trample']), 10: c(1, 1, F) }, [[1, [10]]], 4, [0, 4]);
  N('Arcbond on what your first striker blocks', FIRST, { 1: c(2, 6), 2: c(3, 3), 3: c(3, 3), 10: c(3, 3, F) }, [[1, [10]]], 6, [6, 0]);
  const doubted = (name, cards, life, n, me) => W(`${name}, no first striker fights: LETHAL`, sum(cards, [], { life, me: { lethalDoubtFirst: true, ...me } }), [...n, 'LETHAL']);
  doubted('your first striker stays home', { 1: c(5, 5), 10: c(1, 1, F) }, 5, [5, 0]);
  doubted('a stolen commander, 15 + 6', { 1: { ...c(6, 6), commander: true } }, 40, [6, 0], { commanderDamageKills: true, commanderDamage: [{ id: 1, damage: 15 }] });
  doubted('infect', { 1: c(4, 4, ['Infect']) }, 40, [0, 0], { poison: 6 });
  W('a doubt, and not enough damage: nothing said', sum({ 1: c(4, 4) }, [], { life: 5, me: { lethalDoubt: true } }), [4, 0, '']);
  W('Stunning Reversal resolved, as the server sends it', sum({ 1: c(9, 9) }, [], { life: 5, me: { cantLoseLife: true, savedOnce: true } }), [9, 0, '']);
  W('Snag resolved, as the server sends it', sum({ 1: c(5, 5) }, [], { life: 5, x: { 1: { hits: [[5, 5, 0]] } } }), [5, 0, 'may be']);
  const angel = t(c(4, 4, ['Flying']), "Flying\nYou can't lose the game and your opponents can't win the game."), held = { cantLoseLife: true, commanderDamageNotSure: true, poisonNotSure: true, poison: 9, commanderDamage: [{ id: 2, damage: 16 }] };
  const holds = (first, second, more) => sum({ 1: c(5, 5, first), 2: { ...c(5, 5), ...second }, 11: angel }, [[1, [11]]], { life: 40, me: { ...held, ...more } });
  W('Platinum Angel dies first, then 21 commander damage', holds(F, { commander: true }), [5, 0, 'may be']);
  W('Platinum Angel dies later: no first strike', holds([], { commander: true }), [5, 0, '']);
  W('without the mark: as before', holds(F, { commander: true }, { commanderDamageNotSure: undefined }), [5, 0, '']);
  W('Platinum Angel dies first, then the tenth poison', holds(F, { keywords: ['Infect'] }), [0, 0, 'may be']);
  // once blocks are declared: it grows, or takes life, or gives poison (each silent before)
  const dwellers = t(c(2, 2), "Whenever Murk Dwellers attacks and isn't blocked, it gets +2/+0 until end of combat.");
  W('Murk Dwellers unblocked, 4 life', sum({ 1: dwellers }, [], { life: 4 }), [2, 0, 'may be']);
  W('Murk Dwellers unblocked, 5 life', sum({ 1: dwellers }, [], { life: 5 }), [2, 0, '']);
  W('Murk Dwellers blocked', sum({ 1: dwellers, 10: c(2, 2) }, [[1, [10]]], { life: 2 }), [0, 0, '']);
  const frenzy = "All Sliver creatures have frenzy 1. (Whenever a Sliver attacks and isn't blocked, it gets +1/+0 until end of turn.)";
  W('Frenzy Sliver, three unblocked', sum({ 1: t(c(1, 1), frenzy), 2: c(1, 1), 3: c(1, 1) }, [], { life: 6 }), [3, 0, 'may be']);
  W('Keeper of Tresserhorn', sum({ 1: t(c(6, 6), "Whenever Keeper of Tresserhorn attacks and isn't blocked, it assigns no combat damage this turn and defending player loses 2 life."), }, [], { life: 2, x: { 1: { hitPower: 0 } } }), [0, 0, 'may be']);
  const cobra = t(c(3, 3), "Whenever Crypt Cobra attacks and isn't blocked, defending player gets a poison counter.");
  W('Crypt Cobra, you have 9 poison', sum({ 1: cobra }, [], { life: 40, me: { poison: 9 } }), [3, 0, 'may be']);
  W('Crypt Cobra, you have 8 poison', sum({ 1: cobra }, [], { life: 40, me: { poison: 8 } }), [3, 0, '']);
  W('Assembled Alphas blocked', sum({ 1: t(c(5, 5), 'Whenever Assembled Alphas blocks or becomes blocked by a creature, Assembled Alphas deals 3 damage to that creature and 3 damage to that creature\'s controller.'), 10: c(2, 2) }, [[1, [10]]], { life: 3 }), [0, 0, 'may be']);
  W('Simian Sling', sum({ 1: c(2, 2), 10: c(2, 2), 30: t({}, 'Equipped creature gets +1/+1.\nWhenever Simian Sling or equipped creature becomes blocked, it deals 1 damage to defending player.') }, [[1, [10]]], { life: 1 }), [0, 0, 'may be']);
  const heat = t({}, "Whenever a creature blocks, Heat of Battle deals 1 damage to that creature's controller.");
  W('Heat of Battle, 1 life', sum({ 1: c(2, 2), 10: c(2, 2), 30: heat }, [[1, [10]]], { life: 1 }), [0, 0, 'may be']);
  W('Heat of Battle, 2 life', sum({ 1: c(2, 2), 10: c(2, 2), 30: heat }, [[1, [10]]], { life: 2 }), [0, 0, '']);
  W('trample and flanking, 3 against 1', sum({ 1: c(3, 3, ['Trample', 'Flanking']), 10: c(2, 2) }, [[1, [10]]], { life: 2 }), [0, 1, 'may be']);
  W('a plain 2/2, 4 life', sum({ 1: c(2, 2) }, [], { life: 4 }), [2, 0, '']);
  // and it is still said when nothing can save you
  W('still lethal: the first-strike damage alone', sum({ 1: c(4, 4, F), 2: t(bears, "Malignus's power and toughness are each equal to half the highest life total.") }, [], { life: 4 }), [6, 0, 'LETHAL']);
  // from the hunt's boards (permanents-combat, Dec 22)
  const seven = (more, o) => sum({ 1: bears, 3: c(7, 7), 10: c(3, 3, L), ...more }, o?.bo || [[1, [10]]], { life: 5, ...o });
  W('your first striker kills something elsewhere', seven({ 2: c(1, 1), 11: c(2, 2, F) }, { bo: [[1, [10]], [2, [11]]] }), [7, 0, 'may be']);
  W('your own Erebos: only your opponents gain nothing', seven({ 11: t(c(5, 7), "Your opponents can't gain life.") }), [7, 0, 'may be']);
  W('Pride Guardian gives 3 life when it blocks', seven({ 10: t(c(0, 3), 'Defender\nWhenever Pride Guardian blocks, you gain 3 life.') }), [7, 0, 'may be']);
  W('the same cards, but nobody blocks', seven({ 10: t(c(0, 3), 'Defender\nWhenever Pride Guardian blocks, you gain 3 life.') }, { bo: [] }), [9, 0, 'LETHAL']);
  W('an unblocked attacker may do something else instead', seven({ 3: t(c(7, 7), "Whenever Farrel's Zealot attacks and isn't blocked, you may have it deal 3 damage to target creature. If you do, it assigns no combat damage this turn.") }, { bo: [] }), [9, 0, 'may be']);
  W('Blood Artist, and a creature dies first', seven({ 10: c(2, 2, F), 11: t(c(0, 1), 'Whenever Blood Artist or another creature dies, target player loses 1 life and you gain 1 life.') }, { life: 7 }), [7, 0, 'may be']);
  W('a shield counter on your blocker', sum({ 1: c(4, 9, ['Double Strike', 'Trample']), 10: { ...c(4, 4), counters: { SHIELD: 1 } } }, [[1, [10]]], { life: 4 }), [0, 0, '']);
  W('Gurzigost has to be paid first', sum({ 1: t(c(6, 8), "{G}{G}, Discard a card: You may have Gurzigost assign its combat damage this turn as though it weren't blocked."), 10: c(0, 9) }, [[1, [10]]], { life: 6 }), [0, 0, '']);
  W('a blocker with banding is dead before the second hit', sum({ 1: c(5, 5, ['Double Strike', 'Trample']), 10: c(1, 1, ['Banding']) }, [[1, [10]]], { life: 5 }), [0, 5, 'may be']);
  W('Bloodletter: 1 life gained outlives 5 damage at 10', sum({ 1: c(0, 2), 2: c(5, 5), 10: c(1, 1, L) }, [[1, [10]]], { life: 10, me: { lethalDamage: 5 } }), [5, 0, 'may be']);
  W('lifelink that saves you for sure: no alarm', seven(), [7, 0, '']);
  W('nothing near your life: no alarm', seven({ 2: c(1, 1), 11: c(2, 2, F) }, { life: 20, bo: [[1, [10]], [2, [11]]] }), [7, 0, '']);
  W('still lethal: a first striker, nobody dies, plain creatures', sum({ 1: knight, 2: c(3, 3), 10: c(1, 4) }, [[1, [10]]], { life: 3 }), [3, 0, 'LETHAL']);
  W('still lethal: first strike, then a trampler', sum({ 1: knight, 2: c(5, 5, FX), 3: c(6, 6, X), 10: c(1, 4) }, [[3, [10]]], { life: 9 }), [7, 2, 'LETHAL']);
  W('still lethal: no first striker, whatever the cards say', sum({ 1: t(c(4, 4), "Its power is equal to the number of cards in all graveyards."), 10: t(c(1, 4), 'Fateful hour \u2014 As long as you have 5 or less life, other creatures you control get +1/+4.') }, [], { life: 4 }), [4, 0, 'LETHAL']);
  W('still lethal: the lifelinker gives too little', sum({ 1: bears, 3: c(9, 9), 10: c(3, 3, L) }, [[1, [10]]], { life: 6 }), [9, 0, 'LETHAL']);
};
