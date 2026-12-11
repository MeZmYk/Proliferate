#!/bin/sh
# Automated test for scripted moves. Runs three short games through demo.sh and checks the JSON:
#   1. demo:    Forest + Llanowar Elves reach the battlefield, the attack is declared, opponent loses life
#   2. block:   Grizzly Bears attacks into a Hill Giant: block recorded, Bears listed as died
#   3. illegal: bad moves become "error" lines (with legal alternatives) and the game still finishes
set -e
B=$(cd "$(dirname "$0")" && pwd)
S=$B/scenarios
mkdir -p "$B/out"
run() { timeout 300 "$B/demo.sh" "$1" "$2" "$B/out/$3.jsonl" > /dev/null || { echo "FAIL: $3 run failed (see out/demo-forge.log)"; exit 1; }; }
run "$S/demo-moves.jsonl"    "$S/demo.state"  test-demo
run "$S/block-moves.jsonl"   "$S/block.state" test-block
run "$S/illegal-moves.jsonl" "$S/demo.state"  test-illegal

python3 - "$B/out" <<'PY'
import json, sys
def load(name):
    return [json.loads(l) for l in open(f"{sys.argv[1]}/{name}.jsonl") if l.strip()]  # every line must be JSON
def one(lines, **match):
    found = [l for l in lines if all(l.get(k) == v for k, v in match.items())]
    assert len(found) == 1, f"expected exactly one line matching {match}, got {len(found)}"
    return found[0]
def creatures(state, player):
    p = next(p for p in state["players"] if p["name"] == player)
    return [c["name"] for c in p["battlefield"] if "power" in c]

# 1. demo
d = load("test-demo")
assert d[0]["type"] == "start" and d[-1]["type"] == "demoEnd", "should start with start and end with demoEnd"
assert not [l for l in d if l["type"] == "error"], "demo should have no errors"
one(d, type="move", move={"action": "playLand", "card": "Forest"})
cast = one(d, type="move", move={"action": "cast", "card": "Llanowar Elves"})
assert "Llanowar Elves" in creatures(cast["state"], "Bridge"), "Elves did not reach the battlefield"
attack = one(d, type="move", move={"action": "attack", "attackers": ["Llanowar Elves"]})
assert attack["ok"] and attack["state"]["phase"] == "COMBAT_DECLARE_ATTACKERS"
r = one(d, type="attackResult")
assert r["attackers"] == ["Llanowar Elves"]
assert r["lifeChange"] < 0 or r["blockers"], "attack had no effect and wasn't blocked"
print(f"PASS demo:    Elves cast on turn {cast['state']['turn']}, attacked on turn {attack['state']['turn']}, "
      f"opponent life {r['defenderLifeBefore']} -> {r['defenderLifeAfter']}")

# 2. block
b = one(load("test-block"), type="attackResult")
assert b["blockers"] == ["Hill Giant"], f"expected Hill Giant to block, got {b['blockers']}"
assert "Grizzly Bears (Bridge)" in b["creaturesDied"] and b["lifeChange"] == 0
print(f"PASS block:   blocked by {b['blockers']}, died {b['creaturesDied']}, life change {b['lifeChange']}")

# 3. illegal
i = load("test-illegal")
errors = [l for l in i if l["type"] == "error"]
assert len(errors) == 4, f"expected 4 error lines, got {len(errors)}: {errors}"
assert errors[0]["error"] == "bad JSON move"
bears = next(e for e in errors if e.get("move") == {"action": "cast", "card": "Grizzly Bears"})
assert {"action": "playLand", "card": "Forest"} in bears["legalMoves"], "error should list legal moves"
partial = one(i, type="move", move={"action": "attack", "attackers": ["Grizzly Bears", "Llanowar Elves"]})
assert partial["error"] == "Grizzly Bears can't attack"
assert i[-1]["type"] == "demoEnd", "game should still finish after bad moves"
print(f"PASS illegal: {len(errors)} error lines, game still finished")
PY
