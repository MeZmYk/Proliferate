// Proliferate: device detection for phone / tablet / touch layouts (R21 mscreens, shared with R21 mtable). Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
//
// ONE mechanism for the shell (app.css, views) and the table (table/*.css): classes on <html>, kept up to date on
// resize, rotation and a pointer change (a tablet with a keyboard dock). The desktop (a mouse, a window wider than
// 760 px and not a short phone-sized landscape window) gets NONE of them, so every phone/touch rule is scoped and the
// PC look never changes.
//
//   html.touch    the primary pointer is coarse (a finger): no hover, bigger hit areas, long-press = right-click
//   html.mobile   a touch device OR a small viewport (any phone/tablet layout rule keys on this)
//   html.phone    mobile and small: width <= 760 px, or a landscape phone (height <= 500 px and width <= 1000 px)
//   html.tablet   mobile but not phone (e.g. 800x1280 portrait, 1280x800 landscape with touch)
//   html.portrait / html.landscape   only set together with .mobile
//   data-device="phone" | "tablet" | "desktop" on <html> (the same information as one attribute)
//
// From JS:  import { device, onDeviceChange } from '../common/device.js';
//   device.kind / .mobile / .phone / .tablet / .touch / .landscape are live getters; onDeviceChange(fn) -> unsubscribe.
// Load it as early as possible (index.html has it as the first module, before shell.js; table pages import it first).
// Testing: "?device=phone|tablet|desktop" in the page address forces a layout for the tab ("?device=auto" undoes it).

const PHONE_W = 760, PHONE_H = 500, SMALL_W = 1000;

function create() {
  const coarse = typeof matchMedia === 'function' ? matchMedia('(pointer: coarse)') : { matches: false };
  const forced = () => {
    let f = '';
    try {
      const p = new URLSearchParams(location.search).get('device');
      if (p) sessionStorage.setItem('app.device', p === 'auto' ? '' : p);
      f = sessionStorage.getItem('app.device') || '';
    } catch { /* storage blocked */ }
    return /^(phone|tablet|desktop)$/.test(f) ? f : '';
  };
  const measure = () => {
    const w = window.innerWidth || document.documentElement.clientWidth || 1280;
    const h = window.innerHeight || document.documentElement.clientHeight || 800;
    const f = forced();
    const small = w <= PHONE_W || (h <= PHONE_H && w <= SMALL_W);   // a phone upright or on its side (915x412)
    const kind = f || (small ? 'phone' : coarse.matches ? 'tablet' : 'desktop');
    return { kind, touch: f === 'desktop' ? false : f ? true : !!coarse.matches, landscape: w > h };   // forced desktop = the plain PC look
  };
  let state = measure();
  const subs = new Set();
  const apply = () => {
    const root = document.documentElement, mobile = state.kind !== 'desktop';
    root.classList.toggle('mobile', mobile);
    root.classList.toggle('phone', state.kind === 'phone');
    root.classList.toggle('tablet', state.kind === 'tablet');
    root.classList.toggle('touch', state.touch);
    root.classList.toggle('landscape', mobile && state.landscape);
    root.classList.toggle('portrait', mobile && !state.landscape);
    root.dataset.device = state.kind;
  };
  const update = () => {
    const old = state;
    state = measure();
    apply();
    if (old.kind !== state.kind || old.touch !== state.touch || old.landscape !== state.landscape) {
      for (const fn of subs) { try { fn(device); } catch (e) { console.warn(e); } }
    }
  };
  const device = {
    get kind() { return state.kind; },
    get mobile() { return state.kind !== 'desktop'; },
    get phone() { return state.kind === 'phone'; },
    get tablet() { return state.kind === 'tablet'; },
    get touch() { return state.touch; },
    get landscape() { return state.landscape; },
  };
  apply();
  let raf = 0;
  window.addEventListener('resize', () => { cancelAnimationFrame(raf); raf = requestAnimationFrame(update); });
  window.addEventListener('orientationchange', () => setTimeout(update, 60));
  if (coarse.addEventListener) coarse.addEventListener('change', update);
  return { device, onDeviceChange: fn => { subs.add(fn); return () => subs.delete(fn); } };
}

// one instance per page, even if two URLs of this module get loaded
const shared = window.proliferateDevice || (window.proliferateDevice = create());

export const device = shared.device;
/** Calls fn(device) when the layout changes (rotation, a resize across a breakpoint). Returns an unsubscribe function. */
export const onDeviceChange = shared.onDeviceChange;
