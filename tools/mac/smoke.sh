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
mkdir -p "$WORK/Applications"
cp -R "$MNT/Proliferate.app" "$WORK/Applications/"
hdiutil detach "$MNT" >/dev/null
APP="$WORK/Applications/Proliferate.app"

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
