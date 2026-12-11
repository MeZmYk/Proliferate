#!/bin/sh
# Play a live game through the bridge. Every decision for a bridge seat is sent as JSON.
#   bridge/live.sh                                  you (stdin/stdout JSON) vs Forge AI
#   bridge/live.sh --seat1 ws --port 7777           wait for a WebSocket client (e.g. the Quest) vs AI
#   bridge/live.sh --seat1 ws --seat2 ws            two remote players
# Other flags: --state <file.state> --seed 42 --deck1 mono-green.dck --deck2 mono-red.dck --host 0.0.0.0
set -e
. /workspace/mtg-ar/tools/env.sh
B=$(cd "$(dirname "$0")" && pwd)
FORGE_JAR=$B/../engine/forge/forge-gui-desktop/target/forge-gui-desktop-2.0.17-SNAPSHOT-jar-with-dependencies.jar
mkdir -p "$B/build"
javac -encoding UTF-8 -d "$B/build" -cp "$FORGE_JAR" $(find "$B/src" -name '*.java')
cd "$B/../engine/forge/forge-gui"      # Forge must run from here so it finds res/
exec java -Xmx4096m -Dio.netty.tryReflectionSetAccessible=true -Dfile.encoding=UTF-8 \
  -cp "$B/build:$FORGE_JAR" mtgar.bridge.LiveGame --decks "$B/../engine/decks" "$@"
