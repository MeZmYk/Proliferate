#!/bin/bash
# Proliferate for Mac: one-line install (attached to every GitHub release as install.sh).
#   curl -fsSL https://github.com/cmiles7888/Proliferate/releases/latest/download/install.sh | bash
# What it does, in order (read it first if you like; nothing else happens):
#   1. reads latest.json from the latest Proliferate release on GitHub (the version, the Mac download and its SHA-256)
#   2. downloads Proliferate-<version>-mac.dmg and checks its SHA-256 (stops if it does not match)
#   3. copies Proliferate.app into /Applications (or ~/Applications if /Applications is not writable for you)
#   4. signs the copy for this Mac (ad-hoc: no Apple account involved) and opens it
# Your decks (Documents/Proliferate) and settings (~/Library/Application Support/Proliferate) are not touched.
set -euo pipefail

LATEST="${PROLIFERATE_LATEST:-https://github.com/cmiles7888/Proliferate/releases/latest/download/latest.json}"
TMP="$(mktemp -d)"
trap 'hdiutil detach -quiet "$TMP/mnt" 2>/dev/null || true; rm -rf "$TMP"' EXIT

echo "Proliferate for Mac: checking the latest release..."
curl -fsSL "$LATEST" -o "$TMP/latest.json"
field() {   # field <key>: a value of latest.json's "mac" entry (macOS's own JavaScript, no extra tools)
  osascript -l JavaScript -e 'function run(a) { return JSON.parse(a[0]).mac[a[1]] }' "$(cat "$TMP/latest.json")" "$1"
}
VERSION="$(osascript -l JavaScript -e 'function run(a) { return JSON.parse(a[0]).version }' "$(cat "$TMP/latest.json")")"
URL="$(field url)"
SHA="$(field sha256)"
[ -n "$URL" ] && [ "$URL" != "undefined" ] || { echo "This release has no Mac download yet."; exit 1; }

echo "Downloading Proliferate $VERSION ($(( $(field size) / 1000000 )) MB)..."
curl -fL --progress-bar "$URL" -o "$TMP/Proliferate.dmg"
GOT="$(shasum -a 256 "$TMP/Proliferate.dmg" | cut -d' ' -f1)"
if [ "$GOT" != "$SHA" ]; then echo "The download does not match its SHA-256 ($GOT, expected $SHA). Nothing was installed."; exit 1; fi
echo "SHA-256 checked: $GOT"

DEST="${PROLIFERATE_INSTALL_DIR:-/Applications}"
if [ ! -w "$DEST" ]; then DEST="$HOME/Applications"; mkdir -p "$DEST"; fi
# a running Proliferate: on its usual port, or on the one it moved to (it writes that down)
DATA="${PROLIFERATE_DATA_DIR:-$HOME/Library/Application Support/Proliferate}"
PORTS="7778 $(cat "$DATA/logs/server.port" 2>/dev/null | tr -cd '0-9' || true)"
says() {   # says <port> <path> <pattern>: what answers there says this
  local R; R="$(curl -fs -m 3 "http://127.0.0.1:$1$2" 2>/dev/null | tr -d ' \n' || true)"
  grep -Eqi "$3" <<<"$R"
}
OPEN=""; BUSY=""
for P in $(printf '%s\n' $PORTS | sort -u); do
  says "$P" /app/ 'proliferate' || continue   # not Proliferate
  OPEN="$OPEN $P"
  if says "$P" /api/game/status '"running":true'; then BUSY="A game is in progress"
  elif says "$P" /api/status '"status":"(running|starting)"'; then BUSY="A deck test is running"
  elif says "$P" /api/tournament/status '"status":"(running|starting|paused)"'; then BUSY="A tournament is running"
  fi
done
# 0.3.3: a game, a deck test or a tournament is never ended without asking (your answer is read from the Terminal; no answer = stop here)
if [ -z "${PROLIFERATE_END_GAME:-}" ] && [ -n "$BUSY" ]; then
  ANSWER=""
  if { : </dev/tty; } 2>/dev/null; then
    printf '%s in Proliferate. Installing ends it. Go on? [y/N] ' "$BUSY" >/dev/tty
    read -r ANSWER </dev/tty || ANSWER=""
  fi
  case "$ANSWER" in
    [yY]*) ;;
    *) echo "Nothing was installed: $BUSY in Proliferate. Finish or end it, then run this again."; exit 1 ;;
  esac
fi
# it is asked to close first (like its own Quit button), and really has to be gone: "open" would only wake the old one
for P in $OPEN; do curl -fs -m 3 -X POST "http://127.0.0.1:$P/api/app/quit" >/dev/null 2>&1 || true; done
if [ -n "$OPEN" ]; then
  echo "Closing Proliferate..."
  for _ in $(seq 1 45); do
    pgrep -U "$(id -u)" -f 'mtgar\.bridge\.(ProliferateMain|TesterServer)' >/dev/null 2>&1 || { OPEN=""; break; }
    sleep 1
  done
  if [ -n "$OPEN" ]; then echo "Proliferate is still open. Quit it, then run this again. Nothing was installed."; exit 1; fi
fi

mkdir "$TMP/mnt"
hdiutil attach -nobrowse -readonly -quiet -mountpoint "$TMP/mnt" "$TMP/Proliferate.dmg"
# 0.3.3: the new app is copied and signed beside the old one, which goes only when that worked (a full disk left no app)
NEW="$DEST/.Proliferate-new.app"
rm -rf "$NEW"
if ! { ditto "$TMP/mnt/Proliferate.app" "$NEW" && { xattr -dr com.apple.quarantine "$NEW" 2>/dev/null || true; } && codesign --force --deep --sign - "$NEW"; }; then
  rm -rf "$NEW"
  echo "Proliferate could not be copied to $DEST (is the disk full?). Your installed version was not changed."
  exit 1
fi
hdiutil detach -quiet "$TMP/mnt" || true
# 0.3.3: opened while the copy was made: the old app must not go from under it (only the new copy is removed)
if pgrep -U "$(id -u)" -f 'mtgar\.bridge\.(ProliferateMain|TesterServer)' >/dev/null 2>&1; then
  rm -rf "$NEW"
  echo "Proliferate was opened during the install. Quit it, then run this again. Your installed version was not changed."
  exit 1
fi
rm -rf "$DEST/Proliferate.app"
mv "$NEW" "$DEST/Proliferate.app"

echo "Installed Proliferate $VERSION in $DEST."
for OLD in /Applications "$HOME/Applications"; do   # 0.3.3: an older copy elsewhere would still open from the Dock or Spotlight
  if [ "$OLD" != "$DEST" ] && [ -d "$OLD/Proliferate.app" ]; then
    echo "There is another copy in $OLD. Move that one to the Trash, so you don't open the old version by mistake."
  fi
done
[ -n "${PROLIFERATE_NO_OPEN:-}" ] || open "$DEST/Proliferate.app"
