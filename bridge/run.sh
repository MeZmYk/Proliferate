#!/bin/sh
# Compile the bridge and play one AI-vs-AI game, writing JSON snapshots.
# Usage: bridge/run.sh [seed] [outFile]     (defaults: seed 42, bridge/out/game.jsonl)
set -e
. /workspace/mtg-ar/tools/env.sh
ROOT=/workspace/mtg-ar
FORGE_JAR=$ROOT/engine/forge/forge-gui-desktop/target/forge-gui-desktop-2.0.17-SNAPSHOT-jar-with-dependencies.jar
SEED=${1:-42}
OUT=${2:-$ROOT/bridge/out/game.jsonl}
mkdir -p "$ROOT/bridge/build" "$(dirname "$OUT")"
OUT=$(cd "$(dirname "$OUT")" && pwd)/$(basename "$OUT")   # make absolute: we cd below

# Compile (fast; a few seconds)
javac -encoding UTF-8 -d "$ROOT/bridge/build" -cp "$FORGE_JAR" $(find "$ROOT/bridge/src" -name '*.java')

# Forge must run from forge-gui/ so it finds res/ (card database, languages)
cd "$ROOT/engine/forge/forge-gui"
java -Xmx4096m -Dio.netty.tryReflectionSetAccessible=true -Dfile.encoding=UTF-8 \
  -cp "$ROOT/bridge/build:$FORGE_JAR" mtgar.bridge.SnapshotGame \
  "$ROOT/engine/decks" mono-green.dck mono-red.dck "$SEED" "$OUT"
