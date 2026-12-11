# Desktop app plan (overnight build, started 2026-12-10)

Name: **Proliferate** (chosen 2026-12-10; the working name was Stackwise). Logo: "Counter Bloom" (`bridge/web/app/assets/brand/proliferate-bloom-*`). Rules:
- No "Magic", "MTG" or Wizards logos in the name or UI.
- Card art is never bundled; it comes from the local Forge/NeoForge cache or Scryfall at runtime.
- The look is original. It borrows good interaction patterns (arrows, glows, inspect), never Arena's art or assets.

Product spec and priorities: `reports/Best MTG client research.md`. Player evidence: `reports/Player feedback tracker.md`.

## Architecture (one Java process, one browser window)

```
app.bat / java bridge/Launcher.java app
  -> TesterServer (JDK HttpServer, 127.0.0.1:7778), extended:
       /app/...          the single-page app (bridge/web/app/), files read per request (edit + refresh)
       /pic?set=&name=&art=   local card images (Forge + NeoForge caches); 404 -> client falls back to Scryfall
       /api/decks, /api/check, /api/deckfile, /api/run, /api/status, /results/...   (existing deck-tester API, unchanged)
       /api/deck/save    POST {name, text} -> writes my-decks/<name>.txt (no overwrite unless "overwrite":true)
       /api/game/start   POST (below) -> starts ONE live game; returns {ok, ws:"ws://127.0.0.1:7779/", seat:1}
       /api/game/status  GET  -> {running, players, startedAt} ; /api/game/stop POST -> concedes and ends the game
       /api/card?name=   GET  -> CardLookup answer (name, oracleText, types, cost, ...) for the inspector / deck lab
  -> game WebSocket on 127.0.0.1:7779 (WebSocketServer, per game), protocol = docs/PROTOCOL.md (+ smart stops)
  -> opens the app in an Edge/Chrome "app window" (msedge --app=http://127.0.0.1:7778/app), no browser chrome
```

### POST /api/game/start
```json
{"format":"commander",
 "you":{"name":"You","deck":{"file":"firesong-v6b.txt"} },
 "opponents":[{"name":"Alice","deck":{"precon":"Calling All Angels"}},
              {"name":"Bob","deck":{"random":true}},
              {"name":"Carol","deck":{"text":"1 Sol Ring\n..."}}],
 "seed":null, "strongAi":false}
```
- A deck is one of `file` (my-decks), `text` (a pasted list), `precon` (a Forge precon name) or `random:true` (a random precon).
- Errors return `{ok:false, error:"..."}`.
- A second start while a game runs ends the old game first.

## Client layout (bridge/web/app/)
| File | Owner | What |
|---|---|---|
| `index.html`, `app.css`, `shell.js`, `views/*.js` | shell | Design system (CSS variables below), router, home, play setup, deck library, deck lab, tester, settings, support, about |
| `table/table.js`, `table/table.css` (+ `table/*.js`) | table | The game table. `mountTable(container, {ws, onExit})` returns `{unmount()}` |
| `common/*.js` | shell (table may import) | API helper, card image loader, small UI helpers |

### Design tokens (defined in app.css :root; table.css uses only these)
`--bg0 --bg1 --bg2 --panel --line --ink --ink-dim --accent --accent-ink --good --bad --warn --info --sel --target --attack --block --radius --shadow --ease-out --fast(120ms) --med(240ms) --slow(400ms) --font`.
Selection states always pair a color with a shape (corner ticks, ring, badge), so color is never the only cue.

## Phase targets for tonight (from the master report's build plan)
- Phase 0: app server + launcher, app shell, deck import/check, start a game from the UI.
- Phase 1 (solo Commander table):
  - Arrow targeting, 3-tier card inspection with Oracle text, 4-seat layout, token and land grouping.
  - Combat UI (attack all / per defender, blocks), every decision dialog, non-blocking animation queue.
  - Smart stops with reasons, answer-once memory.
  - Game over with stats.
- Deck lab: paste/import, did-you-mean fixes, curve and color stats, sample hands, run AI tests (tester API), results view.
- Support: a Support tab plus a small dismissible banner, linking to a donation page from settings (placeholder until the owner sets their link).
