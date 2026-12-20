#!/bin/bash
# CI smoke test of the Mac disk image (.github/workflows/mac.yml). Usage: tools/mac/smoke.sh <Proliferate-x.y.z-mac.dmg> <out dir>
# Part 1: the app's seal, then the app started from its launcher with no window: tools/mac/smoke.mjs checks the server,
#         the pages in headless Chrome, the Deck Lab bracket check and a game against 1 AI; then Quit.
# Part 2: the app opened like a user does (open Proliferate.app): its Chrome app window opens, and Quit closes everything.
set -uo pipefail
DMG="$1"; OUT="$2"
mkdir -p "$OUT"
OUT="$(cd "$OUT" && pwd)"
WORK="$(mktemp -d)"
fail=0
step() { echo; echo "=== $*"; }
ok() { echo "PASS $*"; }
bad() { echo "FAIL $*"; fail=1; }

step "mount the disk image"
MNT="$WORK/mnt"; mkdir -p "$MNT"
hdiutil attach -nobrowse -readonly -mountpoint "$MNT" "$DMG" >/dev/null || { echo "FAIL could not mount $DMG"; exit 1; }
ls -la "$MNT"
[ -L "$MNT/Applications" ] && ok "the disk image has the Applications shortcut" || bad "no Applications shortcut"
hdiutil detach "$MNT" >/dev/null

step "install with the one-line installer (tools/mac/install.sh) from a local latest.json"
DMG_ABS="$(cd "$(dirname "$DMG")" && pwd)/$(basename "$DMG")"
VER="$(basename "$DMG" | sed -E 's/^Proliferate-(.*)-mac\.dmg$/\1/')"
printf '{"name":"Proliferate","version":"%s","url":"https://example.invalid/zip","size":1,"sha256":"x","signature":"x","mac":{"url":"file://%s","size":%s,"sha256":"%s","signature":"x"}}\n' \
  "$VER" "$DMG_ABS" "$(stat -f%z "$DMG_ABS")" "$(shasum -a 256 "$DMG_ABS" | cut -d' ' -f1)" > "$WORK/latest.json"
mkdir -p "$WORK/Applications"
PROLIFERATE_LATEST="file://$WORK/latest.json" PROLIFERATE_INSTALL_DIR="$WORK/Applications" PROLIFERATE_NO_OPEN=1 \
  bash "$(dirname "$0")/install.sh" && ok "install.sh installed the app" || bad "install.sh failed"
APP="$WORK/Applications/Proliferate.app"
[ -d "$APP" ] || { echo "FAIL no app installed"; exit 1; }
# a wrong SHA-256 must stop it
sed -E 's/"sha256":"[0-9a-f]{64}"/"sha256":"0000000000000000000000000000000000000000000000000000000000000000"/' "$WORK/latest.json" > "$WORK/bad.json"
mkdir -p "$WORK/BadApps"
if PROLIFERATE_LATEST="file://$WORK/bad.json" PROLIFERATE_INSTALL_DIR="$WORK/BadApps" PROLIFERATE_NO_OPEN=1 bash "$(dirname "$0")/install.sh" >/dev/null 2>&1; then
  bad "install.sh accepted a download with the wrong SHA-256"
elif [ -d "$WORK/BadApps/Proliferate.app" ]; then
  bad "install.sh installed despite a SHA-256 mismatch"
else
  ok "install.sh refuses a wrong SHA-256"
fi

step "seal and architecture"
codesign --verify --deep --strict --verbose=2 "$APP" && ok "codesign --verify --deep --strict" || bad "the app's seal is broken (macOS would call it damaged)"
codesign -dv "$APP" 2>&1 | sed -n '1,12p'
for a in arm64 x64; do
  f="$APP/Contents/runtime-$a/bin/java"
  if [ -x "$f" ]; then echo "runtime-$a: $(file -b "$f")"; else bad "no runtime-$a"; fi
done
echo "this runner: $(uname -m)"
# what macOS says about a downloaded copy (quarantined): expected "rejected" without a Developer ID, never "damaged"
cp -R "$APP" "$WORK/Quarantined.app"
xattr -w com.apple.quarantine "0081;$(printf '%x' "$(date +%s)");Safari;" "$WORK/Quarantined.app"
spctl --assess --type execute --verbose=4 "$WORK/Quarantined.app" 2>&1 | tee "$OUT/gatekeeper.txt" || true
spctl --status 2>&1 | tee -a "$OUT/gatekeeper.txt" || true
# best effort, for the website's first-open steps: what a user sees when opening a downloaded copy
open "$WORK/Quarantined.app" 2>/dev/null || true
sleep 6; screencapture -x "$OUT/first-open-dialog.png" 2>/dev/null || true
open "x-apple.systempreferences:com.apple.preference.security?Privacy_Security" 2>/dev/null \
  || open "x-apple.systempreferences:com.apple.settings.PrivacySecurity.extension" 2>/dev/null || true
sleep 6; screencapture -x "$OUT/privacy-security.png" 2>/dev/null || true
osascript -e 'tell application "System Settings" to quit' 2>/dev/null || true
curl -s -m 3 -X POST "http://127.0.0.1:7778/api/app/quit" >/dev/null 2>&1 || true
pkill -f "Quarantined.app" 2>/dev/null; pkill -f "mtgar.bridge" 2>/dev/null; pkill -f "Proliferate/window-profile" 2>/dev/null
sleep 3
rm -rf "$WORK/Quarantined.app"

DOCS="$WORK/Documents/Proliferate"
DATA="$HOME/Library/Application Support/Proliferate"
rm -rf "$DATA"

step "part 1: start from the launcher (no window), run tools/mac/smoke.mjs"
PROLIFERATE_NO_WINDOW=1 PROLIFERATE_QUIET=1 PROLIFERATE_NO_AUTO_UPDATE=1 PROLIFERATE_DOCS_DIR="$DOCS" \
  "$APP/Contents/MacOS/Proliferate" &
LAUNCHER=$!
OUT_DIR="$OUT" node "$(dirname "$0")/smoke.mjs" || fail=1
curl -s -X POST "http://127.0.0.1:7778/api/app/quit" >/dev/null || true
for i in $(seq 1 60); do kill -0 $LAUNCHER 2>/dev/null || break; sleep 1; done
if kill -0 $LAUNCHER 2>/dev/null; then bad "the app did not end after Quit"; kill $LAUNCHER; else wait $LAUNCHER; code=$?; [ $code = 0 ] && ok "Quit ended the app (exit 0)" || bad "the app ended with exit code $code"; fi
[ -f "$DOCS/decks/example-mutant-menace.txt" ] && ok "starter deck copied to Documents/Proliferate/decks" || bad "no starter deck in $DOCS/decks"
[ -f "$DATA/forge-run/.installed-from" ] && ok "card data copied to Application Support (the app bundle stays untouched)" || bad "no $DATA/forge-run"
codesign --verify --deep --strict "$APP" 2>/dev/null && ok "the app is unchanged after running (seal still valid)" || bad "running the app changed the bundle"
cp "$DATA/logs/server.log" "$OUT/server-part1.log" 2>/dev/null
cp "$DATA/logs/launcher.log" "$OUT/launcher-part1.log" 2>/dev/null

step "part 2: open Proliferate.app like a user (Chrome app window)"
pkill -f "Proliferate/window-profile" 2>/dev/null; sleep 1
open --env PROLIFERATE_DOCS_DIR="$DOCS" --env PROLIFERATE_QUIET=1 --env PROLIFERATE_NO_AUTO_UPDATE=1 "$APP" \
  || open "$APP"
up=0
for i in $(seq 1 240); do
  if curl -sf "http://127.0.0.1:7778/app/" >/dev/null; then up=1; break; fi
  sleep 1
done
[ $up = 1 ] && ok "opened with open(1): the server answers" || bad "the app opened with open(1) did not answer in 4 minutes"
win=0
for i in $(seq 1 30); do
  if pgrep -f -- "--app=http://127.0.0.1:7778/app/" >/dev/null; then win=1; break; fi
  sleep 1
done
[ $win = 1 ] && ok "the app window opened (Chrome --app, own profile)" || bad "no app window process"
pgrep -fl -- "--app=http://127.0.0.1" | head -3
sleep 8
ls -la "$DATA/window-profile/SingletonLock" 2>&1 | head -1
screencapture -x "$OUT/desktop-with-app-window.png" 2>/dev/null || true
curl -s -X POST "http://127.0.0.1:7778/api/app/quit" >/dev/null || true
gone=0
for i in $(seq 1 40); do
  if ! pgrep -f -- "--app=http://127.0.0.1:7778/app/" >/dev/null && ! curl -sf "http://127.0.0.1:7778/app/" >/dev/null \
     && ! pgrep -f "mtgar.bridge.ProliferateMain" >/dev/null; then gone=1; break; fi
  sleep 1
done
[ $gone = 1 ] && ok "Quit closed the server, the launcher and the app window" || { bad "something kept running after Quit"; pgrep -fl "ProliferateMain|TesterServer|window-profile" | head; }
cp "$DATA/logs/server.log" "$OUT/server-part2.log" 2>/dev/null
cp "$DATA/logs/launcher.log" "$OUT/launcher-part2.log" 2>/dev/null
pkill -f "Proliferate/window-profile" 2>/dev/null
pkill -f "mtgar.bridge" 2>/dev/null

echo
[ $fail = 0 ] && echo "ALL MAC SMOKE CHECKS PASSED" || echo "SOME MAC SMOKE CHECKS FAILED"
exit $fail
