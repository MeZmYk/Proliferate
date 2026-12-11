#!/bin/sh
# Proves the desktop test window works with no person: starts a bridge game (seat 1 = the browser page,
# seat 2 = Forge AI), opens bridge/web/window.html in headless Chrome and clicks through the whole game
# (tools/drive-window.mjs). Screenshots go to bridge/out/. Linux box only (needs google-chrome + node).
set -e
. /workspace/mtg-ar/tools/env.sh
B=$(cd "$(dirname "$0")" && pwd)
FORGE_JAR=$B/../engine/forge/forge-gui-desktop/target/forge-gui-desktop-2.0.17-SNAPSHOT-jar-with-dependencies.jar
mkdir -p "$B/build" "$B/out"
javac -encoding UTF-8 -d "$B/build" -cp "$FORGE_JAR" $(find "$B/src" -name '*.java') 2>/dev/null

run() {   # run <name> <scenario> <plan json> <screenshot>
  PORT=$(python3 -c 'import socket; s=socket.socket(); s.bind(("",0)); print(s.getsockname()[1])')
  ( cd "$B/../engine/forge/forge-gui" && exec java -Xmx2048m -Dio.netty.tryReflectionSetAccessible=true -Dfile.encoding=UTF-8 \
      -cp "$B/build:$FORGE_JAR" mtgar.bridge.LiveGame --seat1 ws --host 127.0.0.1 --port "$PORT" \
      --state "$B/scenarios/$2" --page "$B/web/window.html" ) > "$B/out/window-$1-forge.log" 2>&1 &
  BRIDGE=$!
  CHROME_DIR=$(mktemp -d)
  google-chrome --headless=new --no-sandbox --disable-gpu --window-size=1500,1000 --remote-debugging-port=9333 --user-data-dir="$CHROME_DIR" \
      about:blank > /dev/null 2>&1 &
  CHROME=$!
  sleep 3
  echo "$3" > "$B/out/window-$1-plan.json"
  set +e
  node "$B/tools/drive-window.mjs" 9333 "http://127.0.0.1:$PORT/window" "$B/out/window-$1-plan.json" "$B/out/$4" "$B/out/window-$1-end.png"
  STATUS=$?
  set -e
  kill $CHROME $BRIDGE 2>/dev/null; wait $CHROME $BRIDGE 2>/dev/null || true; rm -rf "$CHROME_DIR" 2>/dev/null || true
  grep "Game . over" "$B/out/window-$1-forge.log" || true
  return $STATUS
}

# 1) visuals.state: play a land, cast Sprout (token), Prey Upon (two targets; screenshot here), attack with a
#    multi-select + Submit, then play on with defaults until the game ends.
run visuals visuals.state '[{"click":"Play Forest"},{"click":"Cast Sprout"},{"click":"Auto"},{"click":"Cast Prey Upon"},
 {"click":"Grizzly Bears"},{"screenshot":true},{"click":"Hill Giant"},{"click":"Auto"},{"click":"Grizzly Bears (You"},{"click":"Submit"}]' desktop-client.png
# 2) damage.state: X number typed in (3), divided damage typed in (1 + 2), two attackers, damage split typed in.
run damage damage.state '[{"click":"Cast Rolling Thunder"},{"number":3},{"click":"Raging Goblin"},{"click":"Opponent"},{"click":"OK"},
 {"amounts":{"Raging Goblin":1,"Opponent":2},"kind":"divide"},{"click":"Colossal Dreadmaw"},{"click":"Craw Wurm"},{"click":"Submit"}]' window-damage.png
echo "WINDOW TESTS PASSED"
