// The first seconds of a connection (table.js connect).  Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.
// 0.3.3 (J-38): a connection that never opened, or opened and stayed silent, told nobody: no close, so no new try, and the
// player sat at "Connecting…" for good.

/**
 * started(s, drop): a new socket; opened(s, drop): it is open and the join is sent; heard(): anything came; stop(): it is gone.
 * drop() = treat it as closed (table.js tries again). mayRejoin() = the join carried a token that is still ours, or our own key
 * (joinKey): without one the server gives a seat away only once, and a second try could lock the player out: nothing is done.
 * The first three tries get the same time, the next ones twice that and then 30 s: a slow line must not be cut off for ever.
 */
/** 0.3.3 (J-38): the line under "Connecting…" when the first board takes long ('' = not yet). ms = since the page opened. */
export function longWait({ ms, seated, open, mayRejoin }) {
  if (ms < 20000) return '';
  if (!seated && open && !mayRejoin) return ms < 30000 ? '' : "The game doesn't answer. If this stays, leave and start it again.";   // (no second try: see mayRejoin below)
  return 'This is taking longer than usual. Still trying…';
}

/**
 * 0.3.3 (J-38): the key of a first join. The server keeps it with the seat, so a second join with it is the same player when the
 * answer to the first one was lost. Never shown, logged or put in an address; sessionStorage only until the welcome brings the
 * token, for a page that is loaded again in just that moment.
 */
export function createJoinKey(name, store = globalThis.sessionStorage) {
  let key = '';
  try { key = store.getItem(name) || ''; } catch { /* private mode: only in memory */ }
  return {
    get() {
      if (!key) {
        key = [...crypto.getRandomValues(new Uint8Array(16))].map(b => b.toString(16).padStart(2, '0')).join('');
        try { store.setItem(name, key); } catch { /* private mode */ }
      }
      return key;
    },
    done() { key = ''; try { store.removeItem(name); } catch { /* private mode */ } },
  };
}

export function createOpenWatch({ remote = false, mayRejoin, later = (f, ms) => setTimeout(f, ms), cancel = t => clearTimeout(t) }) {
  let t = null, tries = 0, last = null;
  const stop = () => { if (t != null) cancel(t); t = null; };
  const wait = (ms, f) => { stop(); t = later(() => { t = null; f(); }, Math.min(30000, ms * 2 ** Math.max(0, tries - 2))); };
  return {
    started: (s, drop) => wait(remote ? 15000 : 8000, () => { if (s.readyState === 0) { tries++; drop(); } }),
    opened(s, drop) { last = [s, drop]; wait(10000, () => { if (s.readyState === 1 && mayRejoin()) { tries++; drop(); } }); },
    again() { if (last) this.opened(...last); },   // a second join on the same connection (the token was no good)
    heard: () => { stop(); tries = 0; },
    stop,
  };
}
