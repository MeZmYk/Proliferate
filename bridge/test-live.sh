#!/bin/sh
# Live-decision tests (Java): real Forge games where every decision goes through the bridge.
# Usage: bridge/test-live.sh [testName ...]
set -e
. /workspace/mtg-ar/tools/env.sh
B=$(cd "$(dirname "$0")" && pwd)
FORGE_JAR=$B/../engine/forge/forge-gui-desktop/target/forge-gui-desktop-2.0.17-SNAPSHOT-jar-with-dependencies.jar
mkdir -p "$B/build" "$B/out"
javac -encoding UTF-8 -d "$B/build" -cp "$FORGE_JAR" $(find "$B/src" "$B/test" -name '*.java')
cd "$B/../engine/forge/forge-gui"
java -Xmx4096m -Dio.netty.tryReflectionSetAccessible=true -Dfile.encoding=UTF-8 \
  -cp "$B/build:$FORGE_JAR" mtgar.bridge.LiveTests "$B" "$@" 2> "$B/out/test-live-forge.log"
