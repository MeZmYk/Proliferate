// 0.3.3: a new version unzipped over a running one with "Skip" for the files in use: new pages, old program.  Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
const parts = v => (/^(\d+)\.(\d+)\.(\d+)$/.exec(v || '') || []).slice(1).map(Number);

/** [the notice] when the pages on the disk (version.json) are newer than the program that runs, else []: also when one of the two is not known. */
export function mixedVersion(pages, program) {
  const a = parts(pages), b = parts(program), i = a.findIndex((n, k) => n !== b[k]);
  if (!a.length || !b.length || i < 0 || a[i] < b[i]) return [];
  return [{ id: 'mixed-version', kind: 'warn', title: 'The update is not finished',
    text: `Proliferate ${program} is still running, with the pages of ${pages}. Close every Proliferate window, wait half a minute, then open it again. If you see this again, part of the update is missing: close Proliferate and unzip or install ${pages} once more.` }];
}
