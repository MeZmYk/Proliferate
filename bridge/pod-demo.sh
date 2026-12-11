#!/bin/sh
# Demo: one 4-player Commander game (You = Mutant Menace through the bridge, 3 Forge AI precons).
# Writes bridge/out/pod-demo-summary.md and bridge/out/pod-demo-log.txt.  Usage: bridge/pod-demo.sh [seed] [maxTurns]
set -e
. /workspace/mtg-ar/tools/env.sh
B=$(cd "$(dirname "$0")" && pwd)
FORGE_JAR=$B/../engine/forge/forge-gui-desktop/target/forge-gui-desktop-2.0.17-SNAPSHOT-jar-with-dependencies.jar
mkdir -p "$B/build" "$B/out"
javac -encoding UTF-8 -nowarn -d "$B/build" -cp "$FORGE_JAR" $(find "$B/src" "$B/test" -name '*.java')
cd "$B/../engine/forge/forge-gui"
java -Xmx4096m -Dfile.encoding=UTF-8 -cp "$B/build:$FORGE_JAR" mtgar.bridge.PodDemo "$B" "$@" 2> "$B/out/pod-demo-forge.log"
