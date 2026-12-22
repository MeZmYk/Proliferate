// who won, why someone is out, and Forge's verbs after "You" (table/util.js)
export default async ({ eq, page }) => {
  const { iWon, wonLine, outHow, youGrammar } = await page('table/util.js');
  // D-210: your team can win after you are out
  eq('you won', iWon({ winner: 'Me' }, 'Me'), true);
  eq('your team won', iWon({ winner: 'Ann', winners: ['Ann', 'Me'] }, 'Me'), true);
  eq('another won', iWon({ winner: 'Ann', winners: ['Ann'] }, 'Me'), false);
  eq('no result', [iWon(null, 'Me'), iWon({ draw: true }, 'Me')], [false, false]);
  // D-219: the line for a game that ended while the page was away
  eq('won lines', [{ winner: 'Me', turns: 9 }, { winner: 'Ann', turns: 9 }, { winner: 'Ann', winners: ['Ann', 'Me'], turns: 9 }, { winner: 'Ann', winners: ['Ann', 'Bob'], turns: 9 }, { winners: ['Ann'] }, { draw: true, turns: 9 }, undefined].map(r => wonLine(r, 'Me')),
    ['You won on turn 9.', 'Ann won on turn 9.', 'Your team won on turn 9.', 'Ann and Bob won on turn 9.', 'Ann won.', '', '']);
  // D-218: out because of a teammate
  eq('teammate decked', outHow({ player: 'Bob', reason: 'Milled', how: 'decked', teammate: 'Ann' }, 'Me'), 'Ann drew from an empty library');
  eq('teammate conceded', outHow({ player: 'Bob', reason: 'Conceded', how: 'conceded', teammate: 'Ann' }, 'Me'), 'Ann conceded');
  eq('you are the teammate', outHow({ player: 'Bob', reason: 'Conceded', how: 'conceded', teammate: 'Me' }, 'Me'), 'you conceded');
  eq('no teammate', [outHow({ reason: 'Milled', how: 'decked' }), outHow({ reason: 'Conceded', how: 'conceded' })], ['drew from an empty library', 'conceded']);
  // D-40: every verb of the server's list
  const verbs = { has: 'have', is: 'are', was: 'were', does: 'do', levels: 'level', removes: 'remove', unlocks: 'unlock', copies: 'copy', searches: 'search', scries: 'scry', destroys: 'destroy', plays: 'play', chooses: 'choose', loses: 'lose', discards: 'discard', ventures: 'venture', untaps: 'untap', names: 'name' };
  for (const [a, b] of Object.entries(verbs)) eq('You ' + a, youGrammar(`You ${a} it`), `You ${b} it`);
  eq('other subjects stay', youGrammar('Ann removes a counter. You may draw.'), 'Ann removes a counter. You may draw.');
  eq('levels up', youGrammar('You levels up Wizard Class'), 'You level up Wizard Class');
};
