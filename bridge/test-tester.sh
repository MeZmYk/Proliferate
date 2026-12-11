#!/bin/sh
# Proves the deck tester page works with no person: starts the tester server, opens /tester in headless
# Chrome and walks the steps (tools/drive-tester.mjs): paste a list with a typo, accept the did-you-mean fix,
# confirm, add 2 opponents (precon by name, random red precon), run 2 games, results, Play again, Edit deck.
# Screenshots: bridge/out/tester-step1.png ... step6.png. Linux box only (needs google-chrome + node).
set -e
. /workspace/mtg-ar/tools/env.sh
B=$(cd "$(dirname "$0")" && pwd)
FORGE_JAR=$B/../engine/forge/forge-gui-desktop/target/forge-gui-desktop-2.0.17-SNAPSHOT-jar-with-dependencies.jar
mkdir -p "$B/build" "$B/out"
javac -encoding UTF-8 -d "$B/build" -cp "$FORGE_JAR" $(find "$B/src" -name '*.java') 2>/dev/null
PORT=$(python3 -c 'import socket; s=socket.socket(); s.bind(("",0)); print(s.getsockname()[1])')
RESULTS=$(mktemp -d)
( cd "$B/../engine/forge/forge-gui" && exec java -Xmx4096m -Dio.netty.tryReflectionSetAccessible=true -Dfile.encoding=UTF-8 \
    -cp "$B/build:$FORGE_JAR" mtgar.bridge.TesterServer --port "$PORT" --my-decks "$B/../my-decks" \
    --results "$RESULTS" --page "$B/web/tester.html" ) > "$B/out/tester-forge.log" 2>&1 &
SERVER=$!
CHROME_DIR=$(mktemp -d)
google-chrome --headless=new --no-sandbox --disable-gpu --window-size=1300,900 --remote-debugging-port=9334 --user-data-dir="$CHROME_DIR" \
    about:blank > /dev/null 2>&1 &
CHROME=$!
for i in $(seq 60); do curl -s http://127.0.0.1:9334/json/version > /dev/null && break; sleep 0.5; done   # wait for Chrome
set +e
node "$B/tools/drive-tester.mjs" 9334 "http://127.0.0.1:$PORT/tester" "$B/out"
STATUS=$?
set -e
kill $CHROME $SERVER 2>/dev/null; wait $CHROME $SERVER 2>/dev/null || true; rm -rf "$CHROME_DIR" "$RESULTS" 2>/dev/null || true
[ $STATUS -eq 0 ] && echo "TESTER PAGE TEST PASSED"
exit $STATUS
