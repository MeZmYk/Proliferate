#!/bin/bash
# CI end-user test of the Mac release files (.github/workflows/mac.yml), on Apple silicon and Intel runners.
# Usage: tools/mac/smoke.sh <Proliferate-x.y.z-mac.dmg> <out dir>      (needs: node 22, PW_DIR with playwright-core,
#        a JDK on PATH for the updater check)
# Every scenario starts from a clean state (no Proliferate app, data or Documents folder) and opens the app the way a
# user does (open / Finder), never the developer way:
#   A. the .dmg as a browser download (quarantined): what macOS says, then "Open Anyway" (quarantine removed) and open
#      it from /Applications; the full first-run check (tools/mac/smoke.mjs); Quit leaves nothing running; a second
#      launch works, and its updater reads the Mac entry of a test latest.json
#   B. the Terminal one-liner (curl ... | bash) from a local web server: SHA-256 checked, installed, opened, full check
#   C. no Chrome and no Edge: the app opens in the default browser (Safari) and the page reaches the app
#   D. install paths: a folder with spaces, ~/Applications, straight from the mounted .dmg
# PASS/FAIL lines; exit code 0 only when every check passed. Screenshots and logs go to <out dir>.
set -uo pipefail
DMG="$1"; OUT="$2"
HERE="$(cd "$(dirname "$0")" && pwd)"
mkdir -p "$OUT"; OUT="$(cd "$OUT" && pwd)"
DMG="$(cd "$(dirname "$DMG")" && pwd)/$(basename "$DMG")"
VER="$(basename "$DMG" | sed -E 's/^Proliferate-(.*)-mac\.dmg$/\1/')"
WORK="$(mktemp -d)"
DATA="$HOME/Library/Application Support/Proliferate"
DOCS="$HOME/Documents/Proliferate"
BASE="http://127.0.0.1:7778"
fail=0; results=()
step() { echo; echo "=== $*"; }
ok() { echo "PASS $*"; results+=("PASS $*"); }
bad() { echo "FAIL $*"; results+=("FAIL $*"); fail=1; }
# lim <seconds> <command...>: runs a command but never lets it hang the test (a GUI call on a CI Mac can wait for ever
# on a permission prompt nobody can answer); macOS has no timeout(1)
lim() {
  local t="$1"; shift
  "$@" & local pid=$!
  ( sleep "$t"; kill -9 "$pid" 2>/dev/null ) >/dev/null 2>&1 </dev/null & local guard=$!
  wait "$pid" 2>/dev/null; local code=$?
  pkill -P "$guard" 2>/dev/null; kill "$guard" 2>/dev/null; wait "$guard" 2>/dev/null
  return $code
}
shot() { lim 20 screencapture -x "$OUT/$1.png" 2>/dev/null || true; }

running() { pgrep -f "mtgar.bridge.ProliferateMain|mtgar.bridge.TesterServer|Proliferate/window-profile" >/dev/null; }
clean_state() {   # no app, no data, no decks: a Mac that never had Proliferate
  curl -s -m 3 -X POST "$BASE/api/app/quit" >/dev/null 2>&1 || true
  sleep 1
  pkill -f "mtgar.bridge" 2>/dev/null; pkill -f "Proliferate/window-profile" 2>/dev/null
  rm -rf "/Applications/Proliferate.app" "$HOME/Applications/Proliferate.app" "$DATA" "$DOCS"
}
wait_up() {   # wait_up <seconds>: the server answers /app/
  for _ in $(seq 1 "$1"); do curl -sf -m 5 "$BASE/app/" >/dev/null && return 0; sleep 1; done; return 1
}
page_connected() {   # a browser (not Java, not this script) holds a connection to the app: the page is open
  for _ in $(seq 1 "$1"); do
    if lsof -nP -iTCP:7778 -sTCP:ESTABLISHED 2>/dev/null | awk 'NR>1 && $1 !~ /^(java|curl|node)$/ {f=1} END {exit !f}'; then
      lsof -nP -iTCP:7778 -sTCP:ESTABLISHED 2>/dev/null | awk 'NR>1 {print $1}' | sort -u | tr '\n' ' '; echo; return 0
    fi
    sleep 1
  done
  return 1
}
quit_check() {   # quit_check <label>: Quit (the app's own button) ends the server, the launcher and the app window
  curl -s -m 5 -X POST "$BASE/api/app/quit" >/dev/null 2>&1 || true
  for _ in $(seq 1 45); do running || { ok "$1: Quit left nothing running"; return 0; }; sleep 1; done
  bad "$1: still running after Quit: $(pgrep -fl 'ProliferateMain|TesterServer|window-profile' | cut -c1-120 | tr '\n' ';')"
  pkill -f "mtgar.bridge"; pkill -f "Proliferate/window-profile"
}
save_logs() {
  cp "$DATA/logs/server.log" "$OUT/server-$1.log" 2>/dev/null; cp "$DATA/logs/launcher.log" "$OUT/launcher-$1.log" 2>/dev/null
  cp "$DATA/logs/window.log" "$OUT/window-$1.log" 2>/dev/null; true
}
window_diag() {   # what the launcher did about the app window (printed when no window page shows)
  echo "  --- launcher.log:"; grep -i "window\|browser" "$DATA/logs/launcher.log" 2>/dev/null | tail -5 | sed 's/^/    /'
  echo "  --- browser processes:"; ps -axo pid,etime,stat,command | grep -i "chrome\|edge\|safari" | grep -v grep | cut -c1-160 | head -8 | sed 's/^/    /'
  # 0.3.3: why a window hangs: flags with 20000 = runs translated (Rosetta); what macOS's checkers were busy with; where it waits
  echo "  --- pid, flags, CPU time:"; ps -axo pid,flags,time,command | grep -E "[-]-app=http|oahd|syspolicyd|trustd|XprotectService" | grep -v grep | cut -c1-120 | head -12 | sed 's/^/    /'
  local hung; hung="$(pgrep -f -- '--app=http://127.0.0.1:7778' | head -1)"
  if [ -n "$hung" ]; then
    lim 30 sample "$hung" 2 -file "$OUT/window-sample-$(date +%H%M%S).txt" >/dev/null 2>&1
    echo "  --- where it waits:"; grep -h -A25 "Call graph" "$OUT"/window-sample-*.txt 2>/dev/null | tail -25 | cut -c1-160 | sed 's/^/    /'
  fi
  echo "  --- window.log:"; tail -15 "$DATA/logs/window.log" 2>/dev/null | cut -c1-200 | sed 's/^/    /'
  shot "window-diag-$(date +%H%M%S)"
}
window_kind() {   # PASS when the Chromium app window came up, a FAIL naming the default-browser fallback otherwise
  local L="$DATA/logs/launcher.log" n
  # 0.3.3: wait for the launcher's own word (it gives the window 60 s): asked at once, a late fallback was never seen
  for _ in $(seq 1 75); do
    n=$(grep -n "App window:" "$L" 2>/dev/null | tail -1 | cut -d: -f1)
    [ -n "$n" ] && tail -n +"$n" "$L" | grep -q "App window is up\|default browser" && break
    sleep 1
  done
  tail -n +"${n:-1}" "$L" 2>/dev/null | grep "App window is up" | tail -1 | sed 's/^/  /'
  n=$(grep -n "App window:" "$L" 2>/dev/null | tail -1 | cut -d: -f1)
  if [ -n "$n" ] && tail -n +"$n" "$L" | grep -q "default browser"; then
    bad "$1: the Chrome app window failed, the app fell back to the default browser"; window_diag
  elif [ -n "$n" ] && tail -n +"$n" "$L" | grep -q "App window is up"; then ok "$1: the app window is Chrome's own app window"
  else bad "$1: the launcher never saw its app window"; window_diag; fi
}
open_app() {   # open_app <path to Proliferate.app> [open(1) options]: like a double-click in Finder
  local app="$1"; shift
  lim 30 open "$@" -a "$app" || lim 30 open -a "$app"
}

echo "runner: $(sw_vers -productName) $(sw_vers -productVersion), $(uname -m); version under test: $VER"
echo "browsers: $(ls -d /Applications/*Chrome*.app /Applications/*Edge*.app /Applications/Safari.app 2>/dev/null | tr '\n' ' ')"
spctl --status 2>&1 | tee "$OUT/gatekeeper.txt"

# ------------------------------------------------------------------ A. the .dmg path
step "A. the .dmg as downloaded by a browser"
clean_state
cp "$DMG" "$WORK/Proliferate-$VER-mac.dmg"
QDMG="$WORK/Proliferate-$VER-mac.dmg"
xattr -w com.apple.quarantine "0083;$(printf '%x' "$(date +%s)");Safari;$(uuidgen)" "$QDMG"
MNT="$WORK/mnt"; mkdir -p "$MNT"
hdiutil attach -nobrowse -readonly -mountpoint "$MNT" "$QDMG" >/dev/null || { bad "A: the .dmg does not mount"; exit 1; }
[ -L "$MNT/Applications" ] && ok "A: the disk image shows Proliferate and an Applications shortcut" || bad "A: no Applications shortcut"
ditto "$MNT/Proliferate.app" "/Applications/Proliferate.app"   # Finder's copy keeps the quarantine flag too
hdiutil detach "$MNT" >/dev/null
xattr -w com.apple.quarantine "0083;$(printf '%x' "$(date +%s)");Safari;$(uuidgen)" "/Applications/Proliferate.app"
APP="/Applications/Proliferate.app"
codesign --verify --deep --strict --verbose=2 "$APP" 2>&1 | tee -a "$OUT/gatekeeper.txt"
[ "${PIPESTATUS[0]}" = 0 ] && ok "A: codesign --verify --deep --strict: valid (macOS will not call it damaged)" || bad "A: the app's seal is broken"
echo "--- spctl --assess -vv (quarantined, no Developer ID: 'rejected' is expected, never 'damaged')" | tee -a "$OUT/gatekeeper.txt"
lim 60 spctl --assess -vv --type execute "$APP" 2>&1 | tee -a "$OUT/gatekeeper.txt"
for a in arm64 x64; do echo "runtime-$a: $(file -b "$APP/Contents/runtime-$a/bin/java" | head -1)"; done

step "P. packaging checks (Mac practice for a Java desktop app)"
C="$APP/Contents"
for k in CFBundleIdentifier CFBundleExecutable CFBundleName CFBundleShortVersionString CFBundleVersion CFBundleIconFile \
         CFBundlePackageType LSMinimumSystemVersion NSHighResolutionCapable LSApplicationCategoryType; do
  v="$(plutil -extract "$k" raw -o - "$C/Info.plist" 2>/dev/null)"
  [ -n "$v" ] && echo "  $k = $v" || bad "P: Info.plist has no $k"
done
[ "$(plutil -extract CFBundleIdentifier raw -o - "$C/Info.plist")" = "com.proliferatemtg.Proliferate" ] && ok "P: bundle id com.proliferatemtg.Proliferate"
[ "$(plutil -extract CFBundleShortVersionString raw -o - "$C/Info.plist")" = "${VER%%-*}" ] && ok "P: Info.plist version = $VER" || bad "P: Info.plist version is not $VER"
[ "$(plutil -extract NSHighResolutionCapable raw -o - "$C/Info.plist")" = "true" ] && ok "P: Retina (NSHighResolutionCapable)" || bad "P: NSHighResolutionCapable is not true"
plutil -lint "$C/Info.plist" >/dev/null && ok "P: Info.plist is valid" || bad "P: Info.plist does not lint"
EXE="$C/MacOS/$(plutil -extract CFBundleExecutable raw -o - "$C/Info.plist")"
[ -x "$EXE" ] && ok "P: the main executable is there and executable (exec bit kept by the .dmg)" || bad "P: $EXE is missing or not executable"
[ -f "$C/Resources/$(plutil -extract CFBundleIconFile raw -o - "$C/Info.plist").icns" ] && ok "P: the app icon (.icns) is there" || bad "P: no .icns"
for a in arm64 x64; do
  for f in bin/java lib/jspawnhelper; do
    [ -x "$C/runtime-$a/$f" ] && echo "  runtime-$a/$f executable" || bad "P: runtime-$a/$f is missing or not executable"
  done
done
file -b "$C/runtime-arm64/bin/java" | grep -q arm64 && file -b "$C/runtime-x64/bin/java" | grep -q x86_64 \
  && ok "P: one runtime per CPU (arm64 + x86_64)" || bad "P: the runtimes are not arm64 + x86_64"
NATIVE="$C/runtime-$([ "$(uname -m)" = arm64 ] && echo arm64 || echo x64)/bin/java"
"$NATIVE" -version 2>&1 | head -1 && ok "P: this Mac's runtime runs (java -version)" || bad "P: this Mac's runtime does not run"
codesign -dv "$APP" 2>&1 | grep -q "Signature=adhoc" && ok "P: the app is ad-hoc signed (needed on Apple silicon; no Apple account)" || bad "P: the app is not ad-hoc signed"
unsigned=0; hardened=0
while IFS= read -r -d '' f; do
  if file -b "$f" | grep -q 'Mach-O'; then
    codesign --verify --strict "$f" 2>/dev/null || { echo "  not validly signed: $f"; unsigned=$((unsigned+1)); }
    codesign -dv "$f" 2>&1 | grep -q 'flags=.*runtime' && hardened=$((hardened+1))
  fi
done < <(find "$C" -type f -print0)
[ $unsigned = 0 ] && ok "P: every Mach-O file in the app carries a valid signature" || bad "P: $unsigned Mach-O files without a valid signature"
# an ad-hoc signature with the hardened runtime would forbid the JVM's JIT (it needs entitlements only a Developer ID
# signature can carry), so the ad-hoc build must have no hardened-runtime flag anywhere
[ $hardened = 0 ] && ok "P: no hardened-runtime flag under ad-hoc signing (the JVM's JIT is allowed)" || bad "P: $hardened files have the hardened runtime flag without entitlements"
[ -z "$(find "$APP" -name '._*' -o -name '.DS_Store' | head -1)" ] && ok "P: no ._ or .DS_Store files in the app" || bad "P: stray ._/.DS_Store files"
[ -z "$(find "$APP" -type l | head -1)" ] && ok "P: no symbolic links inside the app" || echo "  links: $(find "$APP" -type l | head -3)"
clean_state
hdiutil attach -nobrowse -readonly -mountpoint "$MNT" "$QDMG" >/dev/null
ditto "$MNT/Proliferate.app" "$APP"; hdiutil detach "$MNT" >/dev/null
xattr -w com.apple.quarantine "0083;$(printf '%x' "$(date +%s)");Safari;$(uuidgen)" "$APP"
# "Open Anyway": macOS lifts the quarantine for this app
xattr -dr com.apple.quarantine "$APP" 2>/dev/null || true
# A fresh CI Mac has never started Chrome (a person with Chrome has): its first start is timed here, then the app is tested
GC="/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"
if [ -x "$GC" ]; then
  t0=$(date +%s); lim 300 "$GC" --headless=new --user-data-dir="$WORK/chrome-warm" --no-first-run --dump-dom about:blank >/dev/null 2>&1
  echo "  Chrome's first start on this Mac took $(( $(date +%s) - t0 )) s"
fi
sleep 1; touch "$WORK/launch-marker"; sleep 1
open_app "$APP"
wait_up 300 && ok "A: opened from /Applications: the server answers" || bad "A: the server did not answer in 5 minutes"
if page_connected 120; then ok "A: the app window opened and its page reached the app"; window_kind "A"; else bad "A: no app window page"; window_diag; fi
sleep 6; shot "A3-first-launch-window"
# 0.3.3: an app that macOS runs through Rosetta on Apple silicon asks a Mac without Rosetta to install it first
L1="$(grep 'launcher: ' "$DATA/logs/launcher.log" 2>/dev/null | tail -1)"; echo "  ${L1:-no launcher line in launcher.log}"
if [ "$(uname -m)" = arm64 ]; then
  echo "$L1" | grep -q "translated 0" && ok "A: macOS runs the app natively, not through Rosetta" || bad "A: macOS runs the app through Rosetta (docs/MAC.md, Rosetta)"
fi
[ -d "$DATA/window-profile" ] && ok "A: window profile created in Application Support" || bad "A: no window profile"
[ -f "$DATA/logs/server.log" ] && [ -f "$DATA/logs/launcher.log" ] && ok "A: logs in ~/Library/Application Support/Proliferate/logs" || bad "A: logs not in Application Support"
[ -z "$(find "$APP" -newer "$WORK/launch-marker" -type f | head -1)" ] && ok "A: nothing written inside the app while it runs" || bad "A: files written inside the app: $(find "$APP" -newer "$WORK/launch-marker" -type f | head -3)"
[ -f "$DOCS/decks/example-mutant-menace.txt" ] && ok "A: Documents/Proliferate/decks created with the starter deck" || bad "A: no Documents/Proliferate/decks"
OUT_DIR="$OUT/A" lim 900 node "$HERE/smoke.mjs" 2>&1 | tee "$OUT/A-smoke.txt"; [ "${PIPESTATUS[0]}" = 0 ] && ok "A: full first-run check (smoke.mjs)" || bad "A: smoke.mjs reported failures"
[ -f "$DATA/forge-run/.installed-from" ] && ok "A: card data copied to Application Support" || bad "A: no card data copy"
shot "A4-after-checks"
quit_check "A"
codesign --verify --deep --strict "$APP" 2>/dev/null && ok "A: the app is unchanged after running" || bad "A: running changed the app bundle"
save_logs A1

pkill -x Safari 2>/dev/null   # 0.3.3: a tab left from the fallback reconnects by itself and would pass for the app window
step "A. second launch (with a test latest.json: the updater must read the Mac entry)"
if command -v java >/dev/null; then
  K="$WORK/key"; java "$HERE/../release/ReleaseTool.java" keygen --dir "$K" >/dev/null
  PUB="$(tr -d '\r\n' < "$K/proliferate-release-public.txt")"
  printf 'test' > "$WORK/fake-windows.zip"; cp "$DMG" "$WORK/Proliferate-9.9.9-mac.dmg"
  java "$HERE/../release/ReleaseTool.java" sign --zip "$WORK/fake-windows.zip" --mac "$WORK/Proliferate-9.9.9-mac.dmg" \
    --version 9.9.9 --repo cmiles7888/Proliferate --key-file "$K/proliferate-release-private.key" --public-key "$PUB" --out "$WORK/upd/latest.json" >/dev/null
  (cd "$WORK/upd" && python3 -m http.server 8766 --bind 127.0.0.1 >/dev/null 2>&1) & UPD=$!
  for _ in $(seq 1 60); do curl -sf -m 2 -o /dev/null http://127.0.0.1:8766/latest.json && break; sleep 1; done
  open_app "$APP" --env PROLIFERATE_UPDATE_URL=http://127.0.0.1:8766/latest.json --env PROLIFERATE_UPDATE_KEY="$PUB"
else
  open_app "$APP"
fi
wait_up 240 && ok "A: second launch: the server answers" || bad "A: second launch did not answer"
if page_connected 120; then ok "A: second launch: the app window opened"; window_kind "A second launch"; else bad "A: second launch: no app window page"; window_diag; fi
if [ -n "${UPD:-}" ]; then
  curl -s -X POST -H 'Content-Type: application/json' -d '{"what":"app"}' "$BASE/api/update/check" >/dev/null
  for _ in $(seq 1 90); do
    sleep 1; curl -s -m 5 "$BASE/api/update/status" > "$OUT/A-update-status.json"
    grep -q '"state": *"checking"' "$OUT/A-update-status.json" || break
  done
  node -e '
    const s = JSON.parse(require("fs").readFileSync(process.argv[1], "utf8")), a = s.app || {}, l = a.latest || {};
    const dmg = +process.argv[2];
    const ok = a.state === "available" && l.version === "9.9.9" && l.size === dmg && s.manual === true && s.packaged === true && /proliferatemtg\.com\/download/.test(s.downloadPage || "");
    console.log(JSON.stringify({ state: a.state, message: a.message, version: l.version, size: l.size, manual: s.manual, page: s.downloadPage }));
    process.exit(ok ? 0 : 1);' "$OUT/A-update-status.json" "$(stat -f%z "$DMG")" \
    && ok "A: updater: sees the Mac entry (the .dmg's size), offers the download page, not the Windows zip" \
    || bad "A: updater did not offer the Mac entry"
  r=$(curl -s -X POST "$BASE/api/update/download"); echo "$r" | grep -q '"ok": *false' && ok "A: updater: never downloads the Windows zip on a Mac" || bad "A: update download was not refused: $r"
  kill $UPD 2>/dev/null
fi
# 0.3.3 (a player: "when I click on the icon ... always take me home? I was just viewing my AI match"): with the window on
# another screen, a click on the Dock icon opens one at the running game: only then does Chrome join the game's own port
curl -s -m 60 -X POST -H 'Content-Type: application/json' -d '{"format":"commander","you":{"name":"You","deck":{"file":"example-mutant-menace.txt"}},"opponents":[{"name":"Alice","deck":{"random":true}}],"seed":7}' "$BASE/api/game/start" >/dev/null
game_joined() { lsof -nP -iTCP:7779 -sTCP:ESTABLISHED 2>/dev/null | awk 'NR>1 && $1 ~ /^Google/ {f=1} END {exit !f}'; }
sleep 5; game_joined && bad "A: Dock click: the window was at the game already, so this check says nothing"
open_app "$APP"
joined=0; for _ in $(seq 1 60); do game_joined && { joined=1; break; }; sleep 1; done
[ $joined = 1 ] && ok "A: a click on the Dock icon goes back to the running game" || { bad "A: a click on the Dock icon did not go back to the running game"; window_diag; }
shot "A5-dock-click-game"
curl -s -m 20 -X POST -d '{}' "$BASE/api/game/stop" >/dev/null
# Only a trial, no check: can the open window be brought forward without a new one? NSRunningApplication sends no Apple
# events, so macOS should not ask for permission. true + no dialog on the screenshot = it works here
W="$(pgrep -f -- "--user-data-dir=.*window-profile" | head -1)"
[ -n "$W" ] && echo "  trial, bring the window forward: active = $(lim 20 osascript -l JavaScript -e "ObjC.import('AppKit'); var a = \$.NSRunningApplication.runningApplicationWithProcessIdentifier($W); a.activateWithOptions(3); delay(2); \$.NSRunningApplication.runningApplicationWithProcessIdentifier($W).active" 2>&1 | head -2)"
shot "A6-bring-forward-trial"
quit_check "A second launch"
save_logs A2

# ------------------------------------------------------------------ B. the Terminal one-liner
step "B. curl -fsSL .../install.sh | bash (from a local web server)"
clean_state
SRV="$WORK/srv"; mkdir -p "$SRV"
cp "$DMG" "$SRV/Proliferate-$VER-mac.dmg"; cp "$HERE/install.sh" "$SRV/install.sh"
printf '{"name":"Proliferate","version":"%s","url":"https://example.invalid/x.zip","size":1,"sha256":"%s","signature":"x","mac":{"url":"http://127.0.0.1:8765/Proliferate-%s-mac.dmg","size":%s,"sha256":"%s","signature":"x"}}\n' \
  "$VER" "$(printf 'a%.0s' $(seq 64))" "$VER" "$(stat -f%z "$DMG")" "$(shasum -a 256 "$DMG" | cut -d' ' -f1)" > "$SRV/latest.json"
(cd "$SRV" && python3 -m http.server 8765 --bind 127.0.0.1 >/dev/null 2>&1) & HTTP=$!
for _ in $(seq 1 60); do curl -sf -m 2 -o /dev/null http://127.0.0.1:8765/latest.json && break; sleep 1; done
curl -fsSL http://127.0.0.1:8765/install.sh | PROLIFERATE_LATEST=http://127.0.0.1:8765/latest.json bash 2>&1 | tee "$OUT/B-install.txt"
st=("${PIPESTATUS[@]}"); [ "${st[0]}" = 0 ] && [ "${st[1]}" = 0 ] && ok "B: the one-liner finished" || bad "B: the one-liner failed"
grep -q "SHA-256 checked" "$OUT/B-install.txt" && ok "B: SHA-256 checked" || bad "B: no SHA-256 check"
[ -d /Applications/Proliferate.app ] && ok "B: installed in /Applications" || bad "B: not installed"
[ -z "$(xattr -p com.apple.quarantine /Applications/Proliferate.app 2>/dev/null)" ] && ok "B: no quarantine flag (no Open Anyway step)" || bad "B: the installed app is quarantined"
wait_up 300 && ok "B: the installer opened the app: the server answers" || bad "B: the app did not start after install"
if page_connected 120; then ok "B: the app window opened"; window_kind "B"; else bad "B: no app window page"; window_diag; fi
sleep 4; shot "B1-first-launch-after-install-sh"
OUT_DIR="$OUT/B" lim 900 node "$HERE/smoke.mjs" 2>&1 | tee "$OUT/B-smoke.txt"; [ "${PIPESTATUS[0]}" = 0 ] && ok "B: full first-run check (smoke.mjs)" || bad "B: smoke.mjs reported failures"
quit_check "B"
save_logs B
# a tampered download must stop it
sed -E 's/"sha256":"[0-9a-f]{64}","signature":"x"}}/"sha256":"0000000000000000000000000000000000000000000000000000000000000000","signature":"x"}}/' "$SRV/latest.json" > "$SRV/bad.json"
rm -rf "$WORK/BadApps"; mkdir -p "$WORK/BadApps"
if curl -fsSL http://127.0.0.1:8765/install.sh | PROLIFERATE_LATEST=http://127.0.0.1:8765/bad.json PROLIFERATE_INSTALL_DIR="$WORK/BadApps" PROLIFERATE_NO_OPEN=1 bash >/dev/null 2>&1 \
   || [ -d "$WORK/BadApps/Proliferate.app" ]; then bad "B: a download with the wrong SHA-256 was installed"; else ok "B: a wrong SHA-256 stops the installer"; fi

# ------------------------------------------------------------------ C. no Chrome, no Edge
step "C. without Chrome and Edge: the default browser (Safari)"
clean_state
PROLIFERATE_LATEST=http://127.0.0.1:8765/latest.json PROLIFERATE_NO_OPEN=1 bash "$HERE/install.sh" >/dev/null 2>&1
HID="$WORK/hidden-browsers"; mkdir -p "$HID"
for b in "/Applications/Google Chrome.app" "/Applications/Microsoft Edge.app" "/Applications/Chromium.app" "/Applications/Brave Browser.app"; do
  [ -d "$b" ] && sudo mv "$b" "$HID/" 2>/dev/null
done
echo "hidden: $(ls "$HID" | tr '\n' ' ')"
open_app /Applications/Proliferate.app
wait_up 300 && ok "C: the server answers" || bad "C: the server did not answer"
page_connected 120 && ok "C: the page opened in the default browser and reached the app" || bad "C: no browser page reached the app"
sleep 5; shot "C1-default-browser-fallback"
quit_check "C"
pkill -x Safari 2>/dev/null
for b in "$HID"/*.app; do [ -d "$b" ] && sudo mv "$b" /Applications/; done
save_logs C

# ------------------------------------------------------------------ D. install paths
step "D. a folder with spaces, ~/Applications, straight from the .dmg"
for where in "$HOME/Proliferate Apps/My Games" "$HOME/Applications"; do
  clean_state; mkdir -p "$where"
  PROLIFERATE_LATEST=http://127.0.0.1:8765/latest.json PROLIFERATE_INSTALL_DIR="$where" PROLIFERATE_NO_OPEN=1 bash "$HERE/install.sh" >/dev/null 2>&1
  open_app "$where/Proliferate.app"
  if wait_up 300 && page_connected 90; then ok "D: runs from '$where'"; else bad "D: does not run from '$where'"; fi
  SMOKE_LIGHT=1 OUT_DIR="$OUT/D" lim 900 node "$HERE/smoke.mjs" >/dev/null 2>&1 && ok "D: '$where': cards load, bracket check works" || bad "D: '$where': checks failed"
  quit_check "D '$where'"
  rm -rf "$where/Proliferate.app"
done
clean_state
hdiutil attach -nobrowse -readonly "$DMG" -mountpoint "/Volumes/Proliferate" >/dev/null
open_app "/Volumes/Proliferate/Proliferate.app"
if wait_up 300 && page_connected 90; then ok "D: runs straight from the mounted .dmg"; else bad "D: does not run from the mounted .dmg"; fi
quit_check "D dmg"
hdiutil detach "/Volumes/Proliferate" >/dev/null 2>&1 || hdiutil detach -force "/Volumes/Proliferate" >/dev/null 2>&1
save_logs D

# ------------------------------------------------------------------ E. App Translocation
step "E. opened from ~/Downloads while still quarantined (macOS runs it from a random read-only copy)"
clean_state
mkdir -p "$HOME/Downloads"; rm -rf "$HOME/Downloads/Proliferate.app"
hdiutil attach -nobrowse -readonly -mountpoint "$MNT" "$DMG" >/dev/null && ditto "$MNT/Proliferate.app" "$HOME/Downloads/Proliferate.app"; hdiutil detach "$MNT" >/dev/null
xattr -w com.apple.quarantine "0083;$(printf '%x' "$(date +%s)");Safari;$(uuidgen)" "$HOME/Downloads/Proliferate.app"
if spctl --status 2>&1 | grep -q enabled; then
  echo "  Gatekeeper is on here: a quarantined ad-hoc app waits for Open Anyway (a person's click); not testable on CI"
  lim 30 open "$HOME/Downloads/Proliferate.app" 2>/dev/null; sleep 8; shot "E1-gatekeeper-on-first-open"
  running && bad "E: a quarantined app started without Open Anyway" || ok "E: Gatekeeper holds the quarantined app until Open Anyway"
else
  lim 30 open "$HOME/Downloads/Proliferate.app"
  if wait_up 300 && page_connected 90; then
    where="$(ps -axo command | grep -m1 'mtgar.bridge.ProliferateMain' | sed -E 's/ -.*//')"
    echo "  launcher: $where"
    echo "$where" | grep -q AppTranslocation && ok "E: runs translocated (read-only random path) and works" || ok "E: runs from ~/Downloads (not translocated here) and works"
  else
    bad "E: does not run when opened quarantined from ~/Downloads"
  fi
  quit_check "E"
fi
rm -rf "$HOME/Downloads/Proliferate.app"
save_logs E

kill $HTTP 2>/dev/null

# ------------------------------------------------------------------ G. screenshots of the blocked first double-click
# Last on purpose: the "Not Opened" dialog cannot be clicked away on CI, and while it stays up, programs the app starts
# (its Chrome window) wait behind it on Apple silicon. A person clicks Done, then Open Anyway, before the app runs.
step "G. what a person sees on the first double-click (for the site's Open Anyway steps)"
clean_state
hdiutil attach -nobrowse -readonly -mountpoint "$MNT" "$QDMG" >/dev/null
ditto "$MNT/Proliferate.app" "$APP"; hdiutil detach "$MNT" >/dev/null
xattr -w com.apple.quarantine "0083;$(printf '%x' "$(date +%s)");Safari;$(uuidgen)" "$APP"
lim 30 open "$APP" 2>/dev/null; sleep 7; shot "A1-first-open-$VER"
lim 30 open "x-apple.systempreferences:com.apple.settings.PrivacySecurity.extension" 2>/dev/null \
  || open "x-apple.systempreferences:com.apple.preference.security" 2>/dev/null; sleep 6; shot "A2-privacy-security"
pkill -x "System Settings" 2>/dev/null; pkill -x "System Preferences" 2>/dev/null   # (no osascript: Automation prompts hang CI)
pkill -x CoreServicesUIAgent 2>/dev/null
clean_state
echo; echo "=== summary ($(sw_vers -productVersion), $(uname -m))"
printf '%s\n' "${results[@]}" | tee "$OUT/summary.txt"
[ $fail = 0 ] && echo "ALL MAC END-USER CHECKS PASSED" || echo "SOME MAC END-USER CHECKS FAILED"
exit $fail
