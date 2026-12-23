// fb-0153: a picture for each AI opponent, beside its name (store.js rivalNames): one of a few emblems drawn here for Proliferate,
// or a picture from the player's own PC. That one is made small and kept with the app's settings on this PC; it is sent to nobody.
// Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
import { rivalNames, savedPics, savePics } from './store.js';

/** Original line drawings (24 x 24). Everyday things on purpose: nothing from a game, no mana symbols. */
export const EMBLEMS = {
  kite: 'M12 2.5l6 7-6 8.5-6-8.5zM12 2.5V18M6 9.5h12M12 18c0 2.2 2.4 1 2.4 3.5',
  anchor: 'M12 7.5V20M8.5 10.5h7M5 13c0 4 3 7 7 7s7-3 7-7M14.2 5.2a2.2 2.2 0 1 1-4.4 0 2.2 2.2 0 0 1 4.4 0z',
  key: 'M12 8a4 4 0 1 1-8 0 4 4 0 0 1 8 0zM11 11l9 9M16 16l2.2-2.2M18.6 18.6l1.9-1.9',
  hourglass: 'M7 3h10M7 21h10M8 3v3c0 3 4 4 4 6s-4 3-4 6v3M16 3v3c0 3-4 4-4 6s4 3 4 6v3',
  bell: 'M5.5 17c2-2 2.5-4 2.5-7a4 4 0 0 1 8 0c0 3 .5 5 2.5 7zM10.3 20a1.8 1.8 0 0 0 3.4 0M12 6V3.5',
  boat: 'M4 15.5h16L17.5 20h-11zM12 15.5V3.5l6 8.5h-6',
  umbrella: 'M3 13a9 9 0 0 1 18 0zM12 4V2.5M12 13v6a2 2 0 0 0 4 0',
  mug: 'M5 8h11v9a3 3 0 0 1-3 3H8a3 3 0 0 1-3-3zM16 10h1.5a2.5 2.5 0 0 1 2.5 2.5 3.5 3.5 0 0 1-3.5 3.5H16M8 5V3M12.5 5V3',
};
const OWN = /^data:image\/jpeg;base64,[A-Za-z0-9+/]{20,60000}={0,2}$/;   // as shrink() makes them; nothing else is ever drawn
const good = v => typeof v === 'string' && (OWN.test(v) || Object.keys(EMBLEMS).includes(v)) ? v : '';

/** Seat i's picture: '' (the letter), an emblem's name, or the player's own (a small data: address). */
export const rivalPic = i => good(savedPics()[i]);
export function setRivalPic(i, v) { savePics(rivalNames().map((n, j) => j === i ? good(v) : rivalPic(j))); }
/** The picture of the AI opponent with this name. */
export const picNamed = name => { const i = rivalNames().indexOf(name); return i < 0 ? '' : rivalPic(i); };
/** Its html; '' = none, so draw the letter. */
export const picHtml = v => { v = good(v); return !v ? '' : OWN.test(v) ? `<img class="rv-pic" src="${v}" alt="">` : `<svg class="rv-pic" viewBox="0 0 24 24" aria-hidden="true"><path d="${EMBLEMS[v]}"/></svg>`; };

/** A picture file as a small square one (its middle), here in the page. Throws when the browser can't read it. */
export async function shrink(file, side = 96) {
  const pic = await createImageBitmap(file), cut = Math.min(pic.width, pic.height);
  const c = Object.assign(document.createElement('canvas'), { width: side, height: side }), g = c.getContext('2d');
  g.fillStyle = '#1b2436'; g.fillRect(0, 0, side, side);   // behind a see-through picture
  g.imageSmoothingQuality = 'high';
  g.drawImage(pic, (pic.width - cut) / 2, (pic.height - cut) / 2, cut, cut, 0, 0, side, side);
  pic.close?.();
  const v = c.toDataURL('image/jpeg', .85);
  if (!good(v)) throw new Error('not a picture');
  return v;
}
