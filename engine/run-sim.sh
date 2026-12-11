#!/bin/sh
# Headless AI-vs-AI Forge game. Usage: ./run-sim.sh [extra sim args]   e.g. ./run-sim.sh -n 3 -q
# Must run with cwd = forge/forge-gui so Forge finds res/ (card DB, languages, editions).
. /workspace/mtg-ar/tools/env.sh
ENGINE=/workspace/mtg-ar/engine
cd "$ENGINE/forge/forge-gui" || exit 1
exec java -Xmx4096m -Dio.netty.tryReflectionSetAccessible=true -Dfile.encoding=UTF-8 \
  -jar ../forge-gui-desktop/target/forge-gui-desktop-2.0.17-SNAPSHOT-jar-with-dependencies.jar \
  sim -d mono-green.dck mono-red.dck -D "$ENGINE/decks" "$@"
