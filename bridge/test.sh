#!/bin/sh
# Automated test: play one seeded game through the bridge and check the JSON output.
# Passes if: every line is valid JSON, each snapshot has 2 players with integer life,
# there is at least one turnStart, and the last line is a gameOver with a winner (or a draw).
set -e
DIR=$(cd "$(dirname "$0")" && pwd)
OUT=$DIR/out/test-game.jsonl
rm -f "$OUT"
timeout 300 "$DIR/run.sh" 42 "$OUT" > "$DIR/out/test-run.log" 2>&1 || { echo "FAIL: bridge run failed, see out/test-run.log"; exit 1; }

python3 - "$OUT" <<'PY'
import json, sys
lines = [json.loads(l) for l in open(sys.argv[1]) if l.strip()]   # raises if any line is bad JSON
turns = [l for l in lines if l["type"] == "turnStart"]
assert turns, "no turnStart snapshots"
for snap in lines:
    assert len(snap["players"]) == 2, f"expected 2 players, got {len(snap['players'])}"
    for p in snap["players"]:
        assert type(p["life"]) is int, f"life is not an integer: {p['life']!r}"
        assert p["handSize"] == len(p["hand"])
assert [t["turn"] for t in turns] == list(range(1, len(turns) + 1)), "turn numbers not 1,2,3..."
end = lines[-1]
assert end["type"] == "gameOver", "last line is not gameOver"
assert end["draw"] or end.get("winner"), "no winner and not a draw"
print(f"PASS: {len(turns)} turn snapshots, winner = {end.get('winner')}, "
      f"final life = {[(p['name'], p['life']) for p in end['players']]}")
PY
