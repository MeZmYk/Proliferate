#!/bin/sh
# Command-line test client for the WebSocket server (stand-in for the Quest app).
#   bridge/client.sh --url ws://localhost:7777/ --seat 1 --script scenarios/live-demo-client.jsonl
#   bridge/client.sh --url ws://localhost:7777/ --interactive true      (type option numbers)
set -e
. /workspace/mtg-ar/tools/env.sh
B=$(cd "$(dirname "$0")" && pwd)
FORGE_JAR=$B/../engine/forge/forge-gui-desktop/target/forge-gui-desktop-2.0.17-SNAPSHOT-jar-with-dependencies.jar
mkdir -p "$B/build"
javac -encoding UTF-8 -d "$B/build" -cp "$FORGE_JAR" $(find "$B/src" -name '*.java')
exec java -Dfile.encoding=UTF-8 -cp "$B/build:$FORGE_JAR" mtgar.bridge.Client "$@"
