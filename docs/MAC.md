# Proliferate on the Mac

Started 2026-12-20. One app, `Proliferate.app`, for Apple silicon and Intel Macs (macOS 11 or later), shipped as
`Proliferate-<version>-mac.dmg`.

## How it is built

`tools/package-mac.sh` (runs on a Mac; CI: `.github/workflows/mac.yml`):

- the same `bridge.jar` / `forge.jar` / web pages / card database as the Windows build (same leave-outs, same public
  flavour: `online=off`, `store=off`);
- two jlink'd Java 17 runtimes inside the app, `runtime-arm64` and `runtime-x64` (jlink links the Intel one from the
  Intel JDK's jmods, so one Apple silicon runner builds both);
- `Contents/MacOS/Proliferate` is a small script (`tools/mac/launcher.sh`) that picks the runtime for this Mac and
  starts `mtgar.bridge.ProliferateMain`; `tools/mac/Info.plist`; the icon is `tools/mac/Proliferate-1024.png`
  (made from `docs/brand/proliferate-icon-1024.png` on Apple's icon grid);
- every Mach-O file and then the app are signed: ad-hoc by default (no Apple account), or with a Developer ID (below);
- a compressed `.dmg` with the app and an Applications shortcut.

CI: `build` (macos-15) builds Forge, runs the bridge's rules test suite on macOS (`java bridge/Launcher.java test`,
plus `UpdateTests`), packages, and uploads the `.dmg` as a run artifact. `smoke` installs that `.dmg` on an Apple
silicon runner (macos-15) and an Intel runner (macos-15-intel) and runs `tools/mac/smoke.sh`:
the seal (`codesign --verify --deep --strict`), what Gatekeeper says about a quarantined copy, the app started
from its launcher (server, cards loaded, `os = mac`), Home and Deck Lab in headless Chrome without page errors,
the Deck Lab bracket check, a Commander game against 1 AI over the game WebSocket (join, answer decisions,
concede, game over), Quit; then the app opened with `open` like a user does: its Chrome app window opens and Quit
closes the server, the launcher and the window. Screenshots and logs are run artifacts.
Nothing is published by this workflow.

## What is different on the Mac (code)

- `ProliferateMain`: app window in Chrome, Edge, Brave or Chromium (`/Applications` or `~/Applications`), else Safari
  or the default browser (`open`). The window profile, logs and a copy of the card data (Forge runs from it, as in the
  Store build) live in `~/Library/Application Support/Proliferate`: nothing inside `Proliferate.app` is ever written
  (that would break its seal). Chromium's `SingletonLock` link marks the profile in use. Chrome on the Mac keeps
  running after its last window closes, so the server is not held by the profile lock: it ends when the page stops
  asking (the usual 150 s), and the launcher then ends the app window's browser process. The Dock: clicking
  Proliferate again opens the window again; Quit in the Dock quits the app. "Open the log folder" opens Finder.
- Server: Finder for "Open folder", the default browser for outside links, no Dock icon of its own;
  `/api/status` has `"os":"mac"` and the page gets `html.mac` (Mac wording, e.g. Reduced motion follows "your Mac").
- Updates: the Mac app checks `latest.json` like the zip (signature checked) and, when a newer version exists,
  Settings offers **Get <version>**, which opens `https://proliferatemtg.com/download/`. It does not replace itself
  (an app bundle changed in place fails macOS's checks). `latest.json` itself is unchanged (it still describes the
  Windows zip the Windows updater installs); the Mac only reads its version.
- Option+1..7 switch screens on Mac keyboards (the key code is used, Option+1 types "¡").
- Decks: `~/Documents/Proliferate` (macOS asks once whether Proliferate may use the Documents folder).

## Releasing a Mac build (when the owner says so)

1. Run the "Mac app" workflow on the release commit (Actions > Mac app > Run workflow), or let a push run it.
2. Download the `Proliferate-<version>-mac` artifact (a zip holding the `.dmg`) after both smoke jobs are green.
3. Put the `.dmg` in `dist\` before `tools\release\make-release.ps1` (it stops without it), then upload it to the GitHub
   release with the Windows zip, `latest.json` and `install.sh`.
4. Site: deploy with `RELEASE_ONLINE=1` so `scripts/sync-release.mjs` picks up the `.dmg` (its size and SHA-256);
   the Mac panel, "Windows and Mac" wording and Mac-first ordering for Mac visitors appear only then.

## Rosetta

The main program is a script, and macOS may run a script as an Intel program on Apple silicon. Then a Mac without Rosetta is
asked to install it, and the first Chrome window is slow. `LSArchitecturePriority` in Info.plist asks for the Apple half, the
app starts its browser with `arch -arm64 -x86_64`, and `launcher.log` says `translated 0` (native) or `translated 1`
(Rosetta); `smoke.sh` checks it. If it ever says 1: a tiny compiled launcher for both processors is the sure cure.

## Terminal install (tools/mac/install.sh)

Attached to each release as `install.sh`:
`curl -fsSL https://github.com/cmiles7888/Proliferate/releases/latest/download/install.sh | bash`.
It reads `latest.json`'s `"mac"` entry (`tools/release/ReleaseTool.java --mac`, signed like the zip: version + the
.dmg's SHA-256), downloads the `.dmg`, checks its SHA-256, copies the app to `/Applications` (or `~/Applications`),
signs the copy ad-hoc and opens it. Files fetched by curl carry no quarantine flag, so there is no Open Anyway step.
CI installs the app with it (from a local latest.json) and checks that a wrong SHA-256 stops it.

## Signing later (Developer ID, $99/year)

Owner decision 2026-12-20: no Apple Developer account for now. The app ships ad-hoc signed; the hooks below stay
so it can be switched on later.

Without a Developer ID the app is ad-hoc signed: macOS shows "can't check it" once, and the user allows it in
System Settings > Privacy & Security > Open Anyway. With one, the same build is signed and notarized and opens
without that step. `tools/package-mac.sh` already does it when these are set (in CI, as repository secrets passed
to the "Package the Mac app" step):

- `MAC_SIGN_IDENTITY` = `Developer ID Application: <Name> (<TEAMID>)`, with the certificate imported into the
  runner's keychain first (e.g. a base64 `.p12` secret + `security import`);
- `MAC_NOTARY_APPLE_ID` + `MAC_NOTARY_PASSWORD` (an app-specific password) + `MAC_NOTARY_TEAM_ID`, or a
  `MAC_NOTARY_PROFILE` stored with `xcrun notarytool store-credentials`.

The script then signs with the hardened runtime and `tools/mac/entitlements.plist` (what a Java runtime needs), signs
the `.dmg`, submits it to Apple's notary service and staples the ticket. Still to check on the first notarized run:
native libraries packed inside `forge.jar` (Apple's notary looks inside jars) may need to be signed or left out.
