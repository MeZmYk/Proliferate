#!/bin/bash
# Proliferate.app's launcher (Contents/MacOS/Proliferate; tools/package-mac.sh copies it there).
# Starts mtgar.bridge.ProliferateMain on the Java runtime made for this Mac: Apple silicon (runtime-arm64) or
# Intel (runtime-x64). ProliferateMain starts the app's server and opens the app window (see ProliferateMain.java).
C="$(cd "$(dirname "$0")/.." && pwd)"
RT="$C/runtime-x64"
# sysctl answers 1 on Apple silicon, also when this script itself runs under Rosetta
if [ "$(/usr/sbin/sysctl -n hw.optional.arm64 2>/dev/null)" = "1" ] && [ -x "$C/runtime-arm64/bin/java" ]; then
  RT="$C/runtime-arm64"
fi
[ -x "$RT/bin/java" ] || RT="$C/runtime-arm64"
# The launcher's own messages (the server keeps its own log): ~/Library/Application Support/Proliferate/logs
DATA="${PROLIFERATE_DATA_DIR:-$HOME/Library/Application Support/Proliferate}"
mkdir -p "$DATA/logs" 2>/dev/null
LOG="$DATA/logs/launcher.log"
[ -f "$LOG" ] && [ "$(wc -c < "$LOG")" -gt 1000000 ] && mv -f "$LOG" "$DATA/logs/launcher.previous.log"
# 0.3.3: for "does macOS run this app through Rosetta?": translated 1 = this script does (Java itself is always the one for this Mac)
echo "$(date '+%Y-%m-%d %H:%M:%S') launcher: $(uname -m), translated $(/usr/sbin/sysctl -n sysctl.proc_translated 2>/dev/null || echo -), Java $(basename "$RT")" >>"$LOG" 2>/dev/null
exec "$RT/bin/java" -Xmx256m -Xdock:name=Proliferate -Xdock:icon="$C/Resources/Proliferate.icns" \
  -Dapple.awt.application.name=Proliferate -Dfile.encoding=UTF-8 \
  -cp "$C/app/bridge.jar:$C/app/forge.jar" mtgar.bridge.ProliferateMain "$@" >>"$LOG" 2>&1
