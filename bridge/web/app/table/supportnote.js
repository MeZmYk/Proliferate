// Proliferate: the quiet "support" line on the game-over card (R10, owner: "not intrusive, never during play, only
// after they've played a while"). Every rule lives in common/supportnudge.js: after a win or a games milestone (25th,
// 50th, 100th...), only for regular players, at most once a week, x = later / x twice = never, never for supporters,
// never in practice games. Nothing here ever shows while a game is running.
import * as nudge from '../common/supportnudge.js';
import { iWon } from './util.js';

const ord = n => n + (n % 100 >= 11 && n % 100 <= 13 ? 'th' : ({ 1: 'st', 2: 'nd', 3: 'rd' }[n % 10] || 'th'));

export function supportNote(m, me) {
  try {
    if (!m || !me) return '';
    const r = nudge.gameOver({ id: `${m.turns}|${m.winner}|${m.durationMs || ''}`, won: iWon(m, me), practice: !!m.practiceGame });
    const url = r.show && nudge.donateLink();
    if (!url) return '';
    // 2026-12-17: a few honest wordings in turn, so a regular never reads the same line twice in a row
    const wins = ['Enjoyed that?', 'Good game!', 'Nice win.'];
    const lead = r.milestone ? `That was your ${ord(r.n)} game in Proliferate.` : wins[r.n % wins.length];
    const ask = r.milestone ? 'It is free for everyone; tips keep it going.' : 'Proliferate is free; tips keep it going.';
    return `<p class="tw-over-support">${lead} ${ask} <a href="${String(url).replace(/"/g, '%22')}" target="_blank" rel="noopener" data-support>♥ Support Proliferate</a>`
      + ` <button type="button" class="tw-over-support-already" title="Tell Proliferate you've tipped: this won't come back">I already do</button>`
      + ` <button type="button" class="tw-over-support-x" title="${nudge.dismissLabel()}" aria-label="${nudge.dismissLabel()}">×</button></p>`;
  } catch { return ''; }
}

export function bindSupportNote(root) {
  const line = root && root.querySelector('.tw-over-support');
  if (!line) return;
  const done = text => { line.textContent = text; line.classList.add('tw-over-support-done'); };
  line.querySelector('[data-support]').addEventListener('click', () => nudge.clicked());
  line.querySelector('.tw-over-support-already').onclick = () => { nudge.markSupporter(true); done('Thank you so much! ♥ You won’t see this again.'); };
  line.querySelector('.tw-over-support-x').onclick = () => done(nudge.dismiss());
}
