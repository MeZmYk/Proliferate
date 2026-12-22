// who dies in a combat, and trample damage (table/combatmath.js); hitBlocker / hitAttacker = [assigned, shown, sure]
export default async ({ eq, page }) => {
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
  const ds = c(3, 3, ['Double Strike', 'Trample']);
  eq('trample: no field',trampleSteps(ds,3,[c(0,5)]), {"shown":[0,1],"sure":[0,1]});
  eq('trample: doubled',trampleSteps(ds,3,[c(0,5)],[{hitBlocker:[3,6,6]}]), {"shown":[0,3],"sure":[0,3]});
  eq('trample: cannot tell',trampleSteps(ds,3,[c(0,5)],[{hitBlocker:[3,6,3]}]), {"shown":[0,3],"sure":[0,1]});
  eq('trample: prevented',trampleSteps(ds,3,[c(0,5)],[{hitBlocker:[3,0,0]}]), {"shown":[0,0],"sure":[0,0]});
  eq('trample: p>soak prevented all',trampleSteps(c(5,5,ds.keywords),5,[c(0,3)],[{hitBlocker:[5,0,0]}]), {"shown":[2,2],"sure":[2,2]});
  eq('trample: single',trampleSteps(c(4,4,['Trample']),4,[c(0,5)]), {"shown":[0],"sure":[0]});
};
