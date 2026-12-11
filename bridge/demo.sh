#!/bin/sh
# Scripted demo: our code plays seat 1 (play Forest, cast Llanowar Elves, next turn attack)
# against Forge's AI, and prints one JSON line per event.
# Usage: bridge/demo.sh [moves.jsonl|-] [scenario.state] [out.jsonl]
set -e
. /workspace/mtg-ar/tools/env.sh
ROOT=/workspace/mtg-ar
B=$ROOT/bridge
FORGE_JAR=$ROOT/engine/forge/forge-gui-desktop/target/forge-gui-desktop-2.0.17-SNAPSHOT-jar-with-dependencies.jar
MOVES=${1:-$B/scenarios/demo-moves.jsonl}
STATE=${2:-$B/scenarios/demo.state}
OUT=${3:-$B/out/demo.jsonl}
mkdir -p "$B/build" "$(dirname "$OUT")"
abs() { case "$1" in -|/*) echo "$1";; *) echo "$(cd "$(dirname "$1")" && pwd)/$(basename "$1")";; esac; }
MOVES=$(abs "$MOVES"); STATE=$(abs "$STATE"); OUT=$(abs "$OUT")   # absolute: we cd below

javac -encoding UTF-8 -d "$B/build" -cp "$FORGE_JAR" $(find "$B/src" -name '*.java')

cd "$ROOT/engine/forge/forge-gui"   # Forge finds res/ from here
java -Xmx4096m -Dio.netty.tryReflectionSetAccessible=true -Dfile.encoding=UTF-8 \
  -cp "$B/build:$FORGE_JAR" mtgar.bridge.ScriptedGame \
  "$ROOT/engine/decks" mono-green.dck mono-red.dck 42 "$STATE" "$MOVES" "$OUT" > "$B/out/demo-forge.log" 2>&1 \
  || { echo "Forge run failed, see $B/out/demo-forge.log" >&2; exit 1; }

cat "$OUT"
