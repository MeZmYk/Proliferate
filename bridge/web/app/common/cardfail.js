// Why a card update was not installed, in the player's words (update notices and Settings).  Copyright (C) 2026 Smiles; see NOTICE.md. GPL-3.0-or-later.

/** The key of a failed card update ("" = none failed): each failure has its own, so "Later" hides only this one. */
export const failedCardsKey = job => job && job.kind === 'update' && !job.running && (job.error || job.phase === 'Failed') ? 'cards-failed:' + job.startedAt : '';

/** The server's job.error (often a Java message) as a sentence that says what to do. */
export function cardFailText(error) {
  const e = String(error || '').trim(), is = re => re.test(e);
  // already in plain words; first, because a reason in brackets ("The first: <card> (<reason>).") could match a line below
  if (is(/^(A card \w+ is already running|Another card update is running|An earlier card update is waiting|None of these cards could be installed)/)) return e;
  if (is(/limit for this computer is used up|rate limit/i)) {
    const at = (/Try again after (\d{1,2}:\d{2})/.exec(e) || [])[1];
    return `GitHub allows only so many requests an hour, and they are used up. Try again ${at ? 'after ' + at : 'in an hour'}.`;
  }
  // before "disk full": the server says that for any file error while the disk is nearly full
  if (is(/used by another process|another (forge )?process has|locked a portion/i)) return 'A card file is in use by another program. Close other Proliferate windows and try again.';
  if (is(/not enough space|no space left|disk (is )?full|quota exceeded/i)) return 'There is not enough space on the disk. Free some space and try again.';
  if (is(/^The disk may be full/)) return 'A card file could not be written. Close other Proliferate windows and check that the disk has enough space, then try again.';
  if (is(/heap space|OutOfMemory/i)) return 'Proliferate ran out of memory. Restart it and try again.';
  const code = (/GitHub answered (\d{3})|HTTP (\d{3})/.exec(e) || []).slice(1).find(Boolean);
  if (!code && is(/UnknownHost|UnresolvedAddress|ConnectException|NoRouteToHost|SocketException|timed? ?out|Timeout|connection (was )?(forcibly )?(re(set|fused)|closed|aborted|lost)|bytes received|transfer encoding|RST_STREAM|network is unreachable|GOAWAY|EOF reached|received no bytes|SSLHandshake|SSLException|unable to resolve host/i))
    return 'No connection to GitHub, where the new cards come from. Check your internet connection and try again.';
  if (code || is(/^Every download failed|files? could not be downloaded|shortened \(truncated\)/)) return `GitHub did not send the cards${code ? ` (error ${code})` : ''}. Try again later.`;
  const file = (/^(?:[\w.]*AccessDeniedException: )?(?:[A-Za-z]:\\|\/)[^:*?"<>|]*?([^\\/:]+)$/.exec(e) || [])[1];   // Java often gives only the file's name (no access, not found, already there)
  if (file) return `There was a problem with a file (${file}). Close other Proliferate windows and try again.`;
  return e ? `Something went wrong: ${e.length > 220 ? e.slice(0, 220) + '…' : e}` : 'Something went wrong, and no reason was given. Try again.';
}
