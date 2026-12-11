# Security policy

Proliferate is a hobby project maintained by one person in their free time. Thank you for helping keep its players safe.

## Reporting a vulnerability

Please **do not** open a public issue for a security problem. Use GitHub's private report instead: this repository's
**Security** tab > **Report a vulnerability**. Include the Proliferate version, what an attacker can do, and the steps
to reproduce. You should get an answer within a couple of weeks; fixes ship as a normal signed update.

Supported versions: only the latest release (the app updates itself).

## How Proliferate is built to be safe

- **Local server.** The app's own server listens on `127.0.0.1` only (this computer). Requests from other web sites
  are refused: the `Host` header must name this computer (stops DNS rebinding) and any request that changes something
  must come from the app's own page (`Origin` check). The game WebSocket applies the same origin rule.
- **Play with friends.** Friends never reach the app's server. They talk only to a separate guest endpoint that exists
  while you host a room: a 6-character room code, a secret per-seat token, size and rate limits, decks checked by
  Forge, and only the friend's own seat. Details and limits: [docs/MULTIPLAYER.md](docs/MULTIPLAYER.md).
- **Updates are signed.** Each release publishes `latest.json` with the zip's size, SHA-256 and an Ed25519 signature.
  The app checks all three against the public key built into it before it unpacks anything, refuses unsafe paths in
  the zip, never installs an older version, and keeps the previous version to roll back to. The private signing key
  never leaves the maintainer's computer (or the repository's encrypted Actions secret).
- **Card updates** come from Forge's official GitHub repository over HTTPS, are checked against the engine before they
  are installed, and can be rolled back.
- **No secrets** are stored by the app, and it has no accounts.

## Not code-signed

The Windows executable is not signed with a code-signing certificate, so SmartScreen may warn about it. Download only
from this repository's Releases page.
