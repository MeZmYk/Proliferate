// A card update that failed: which jobs count as failed, and the reason in the player's words (common/cardfail.js).
export default async ({ eq, page }) => {
  const { cardFailText: say, failedCardsKey: key } = await page('common/cardfail.js');
  const job = { kind: 'update', running: false, phase: 'Failed', startedAt: 'T1', error: 'x' };
  eq('failed', key(job), 'cards-failed:T1');
  eq('the next failure has a key of its own', key({ ...job, startedAt: 'T2' }), 'cards-failed:T2');
  eq('failed without a reason', key({ ...job, error: undefined }), 'cards-failed:T1');
  eq('running', key({ ...job, running: true, phase: 'Downloading card scripts', error: undefined }), '');
  eq('done', key({ ...job, phase: 'Done', error: undefined, result: { ok: true } }), '');
  eq('a check is no update', key({ ...job, kind: 'check' }), '');
  eq('no job', [key(undefined), key(null)], ['', '']);
  const net = 'No connection to GitHub, where the new cards come from. Check your internet connection and try again.';
  for (const [error, want] of [
    ["GitHub's limit for this computer is used up (60 requests per hour without signing in). Try again after 14:32.", 'GitHub allows only so many requests an hour, and they are used up. Try again after 14:32.'],
    ["GitHub's limit for this computer is used up (60 requests per hour without signing in). Try again after an hour.", 'GitHub allows only so many requests an hour, and they are used up. Try again in an hour.'],
    ['java.net.ConnectException', net], ['java.nio.channels.UnresolvedAddressException', net], ['request timed out', net], ['HTTP connect timed out', net], ['Connection reset', net],
    ['Every download failed (first: download failed: java.net.ConnectException)', net],
    ['Every download failed (first: download failed: HTTP 503)', 'GitHub did not send the cards (error 503). Try again later.'],
    ['GitHub answered 502 for https://api.github.com/repos/x: <html>', 'GitHub did not send the cards (error 502). Try again later.'],
    ['Every download failed (first: download failed: not found on raw.githubusercontent.com)', 'GitHub did not send the cards. Try again later.'],
    ['There is not enough space on the disk', 'There is not enough space on the disk. Free some space and try again.'],
    ['C:\\P\\cards.zip: The process cannot access the file because it is being used by another process', 'A card file is in use by another program. Close other Proliferate windows and try again.'],
    ['C:\\My games\\home\\forge-run\\cardsync-pending\\cardsfolder.zip', 'There was a problem with a file (cardsfolder.zip). Close other Proliferate windows and try again.'],
    ['Java heap space', 'Proliferate ran out of memory. Restart it and try again.'],
    ['A card update is already running.', 'A card update is already running.'],
    ['3 files could not be downloaded (first: download failed: not found on raw.githubusercontent.com)', 'GitHub did not send the cards. Try again later.'],
    ['1 file could not be downloaded (first: download failed: HTTP 503)', 'GitHub did not send the cards (error 503). Try again later.'],
    ['3 files could not be downloaded (first: download failed: java.net.ConnectException)', net],
    ['None of these cards could be installed. The first: Llanowar Elves (request timed out).', 'None of these cards could be installed. The first: Llanowar Elves (request timed out).'],
    ['None of these cards could be installed. The first: Forest (download failed: HTTP 403).', 'None of these cards could be installed. The first: Forest (download failed: HTTP 403).'],
    ['The disk is full (C:\\P\\cards.zip: The process cannot access the file because it is being used by another process)', 'A card file is in use by another program. Close other Proliferate windows and try again.'],
    ['The disk is full (C:\\P\\cards.zip)', 'There is not enough space on the disk. Free some space and try again.'],
    ['HTTP/1.1 header parser received no bytes', net],
    ['the connection was lost (nothing arrived for 60 seconds)', net], ['fixed content-length: 900, bytes received: 120', net], ['Received RST_STREAM: Internal error', net],
    ['An existing connection was forcibly closed by the remote host', net], ['chunked transfer encoding, state: READING_LENGTH', net],
    ['GitHub answered 504 for https://api.github.com/repos/x: <html>Gateway timeout', 'GitHub did not send the cards (error 504). Try again later.'],
    ['The disk may be full (C:\\P\\cards.zip: Der Prozess kann nicht auf die Datei zugreifen)', 'A card file could not be written. Close other Proliferate windows and check that the disk has enough space, then try again.'],
    ['The disk may be full (C:\\P\\cards.zip: The process cannot access the file because it is being used by another process)', 'A card file is in use by another program. Close other Proliferate windows and try again.'],
    ['The disk may be full (C:\\P\\cards.zip: There is not enough space on the disk)', 'There is not enough space on the disk. Free some space and try again.'],
    ['An earlier card update is waiting for a restart. Restart the app first (or Undo it).', 'An earlier card update is waiting for a restart. Restart the app first (or Undo it).'],
    ['the new cardsfolder.zip is empty', 'Something went wrong: the new cardsfolder.zip is empty'],
    ['', 'Something went wrong, and no reason was given. Try again.'],
  ]) eq(error || '(empty)', say(error), want);
  eq('a very long message is cut', say('x'.repeat(900)).length < 260, true);
};
