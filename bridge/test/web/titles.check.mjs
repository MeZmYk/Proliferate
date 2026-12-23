// fb-0180: the title over a question comes from what is asked, not from reminder text in brackets
import { withDialogs } from './dialogstand.mjs';
export default async ({ eq, page }) => {
  const { createDialogs } = await page('table/dialogs.js');
  await withDialogs(page, ({ seat }) => {
    const title = (kind, prompt, name, more) => { const ctx = seat(); createDialogs(ctx).open({ type: 'decision', kind, seq: 1, min: 1, max: 1, prompt, source: { id: 1, name, types: ['Creature'] }, options: [{ id: 0, label: 'Yes', button: 'ok' }, { id: 1, label: 'No', button: 'cancel' }], ...more });
      return (/aria-label="([^"]*)"/.exec(ctx.root.at['.tw-modal'].innerHTML) || [])[1]; };
    const VANISH = " except it has vanishing 3 if that creature doesn't have vanishing. (A permanent with vanishing 3 enters with three time counters on it. At the beginning of your upkeep, remove a time counter from it. When the last is removed, sacrifice it.)";
    eq('Flesh Duplicate', title('confirm', `Apply replacement effect of Flesh Duplicate?\n\nYou may have Flesh Duplicate enter as a copy of any creature on the battlefield,${VANISH}`, 'Flesh Duplicate'), 'Enter as a copy?');
    eq('Clone', title('confirm', 'Apply replacement effect of Clone?\n\nYou may have Clone enter as a copy of any creature on the battlefield.', 'Clone'), 'Enter as a copy?');
    eq('a real sacrifice', title('confirm', 'Do you want to sacrifice a creature?', 'Vampire'), 'Sacrifice');
    eq('... also when the reminder text says something else', title('confirm', 'Sacrifice a creature? (If you do, exile it instead.)', 'Vampire'), 'Sacrifice');
  });
};
