# App server API (Proliferate desktop app, formerly Stackwise)

The desktop app talks to one local Java process: the deck tester's web server (`TesterServer`) with the app routes
switched on (`AppServer`, `--app true`). Contract: `docs/APP-PLAN.md`. Game protocol on the WebSocket:
`docs/PROTOCOL.md` (incl. "Smart stops").

```
app.bat                                  double-click: builds the bridge, starts the server, opens the app window
java bridge/Launcher.java app [flags]    same from a console. Flags as for "tester", plus:
    --port 7778          HTTP port (default 7778)
    --ws-port 7779       the game WebSocket's port (default 7779)
    --open-window false  don't open the app window
```
The launcher waits until `http://127.0.0.1:7778/app/` answers, then opens it with
`msedge.exe --app=URL` (Program Files (x86)/Microsoft/Edge/Application), else `chrome.exe --app=URL`, else the
default browser. Everything listens on 127.0.0.1 only (this computer).

All JSON answers are `Content-Type: application/json; charset=utf-8`, `Cache-Control: no-store`.
App route errors are `{"ok": false, "error": "..."}` with HTTP 200 (the app shows the text).
The examples below are real answers captured on 2026-12-10 (long arrays shortened with `...`).

---

## Static files and pictures

### GET /app/... (the single-page app)
Files from `bridge/web/app/`, read on every request (edit + refresh). `/app` redirects (302) to `/app/`;
`/app/` and any folder serve its `index.html`.
Content types: html, js/mjs, css, svg, png, jpg, webp, gif, ico, json, woff2/woff/ttf, txt, map, mp3/ogg/wav.
`Cache-Control: no-store`. Paths with `..`, `\`, `:` are refused (400); anything outside the folder is 404.
```
GET /app/app.css          -> 200  Content-type: text/css; charset=utf-8   Cache-control: no-store
GET /app/assets/logo.svg  -> 200  Content-type: image/svg+xml
GET /app/common/api.js    -> 200  Content-type: text/javascript; charset=utf-8
GET /app                  -> 302  Location: /app/
GET /app/../tester.html   -> 400  (curl --path-as-is)
GET /app/%2e%2e/%2e%2e/LICENSE -> 404
```

### GET /pic?set=SET&name=Name&art=N   (card image)   or   /pic?token=KEY   (token image)
A picture Forge or NeoForge already downloaded. Folders: `%LOCALAPPDATA%/Forge/Cache/pics/cards` and
`%USERPROFILE%/Desktop/NeoForge/datos/cache/pics/cards`, then their sibling `tokens` folders.
Tries `<dir>/<SET>/<Name><art>.fullborder.jpg`, `<Name>.fullborder.jpg`, `<Name>1.fullborder.jpg` (also `.full.jpg`,
`.jpg`). `token=` takes the card's `imageKey` from the game state (tokens only, e.g. `t:c_1_1_a_insect_flying|40K|22`;
URL-encode the `|` as `%7C`) and tries Forge's token file names (`name_SET_num`, `SET/num_name`, `SET/name`, `name`).
200 = `image/jpeg` with `Cache-Control: max-age=86400`; **204 No Content** = no local image (the client falls back to
Scryfall). Since 2026-12-10 (QA #36) a miss is 204, not 404, so a page full of cards without local pictures no longer
fills the browser console with "Failed to load resource: 404" errors; `Cache-Control: max-age=60` so a picture Forge
downloads later is found. Clients must treat any answer other than a 200 image as a miss (the app's loader fetches
`/pic` and checks the status).
```
GET /pic?set=C21&name=Aether%20Gale&art=1                 -> 200 image/jpeg, 91722 bytes, max-age=86400
GET /pic?set=C21&name=Nope%20Card                         -> 204 (no body)
GET /pic?set=..&name=..%2F..%2Fx                          -> 204
GET /pic?token=t:c_1_1_a_insect_flying%7C40K%7C22         -> 200, 70866 bytes (NeoForge tokens/40K/22_c_1_1_a_insect_flying.jpg)
```
The game WebSocket port also serves `/pic` (same card folders), as before.

---

## Decks and cards

### GET /api/decks   (unchanged, deck tester)
```json
{"ready": true, "folder": "C:\\Users\\...\\MTGsimV2\\my-decks",
 "mine": ["example-mutant-menace.txt", "firesong-original.txt", "firesong-v2.txt", ...],
 "precons": [{"name": "Abzan Armor [TDC] [2025]", "colors": "WBG"}, ...]}
```
`ready:false` (and no lists) while Forge is still loading its cards (about 20-40 s after start); ask again.

### GET /api/deckfile?name=x.txt  |  name=precon:Name   (unchanged)
`{"text": "1 Sol Ring\n...", "name": "x"}` or `{"error": "no such deck file: x.txt"}`.

### POST /api/check   (unchanged)
Request `{"text": "...", "format": "commander"|"constructed", "commanders": ["Name"], "name": "..."}`
```
POST /api/check  {"text":"1 Sol Rnig\n1 Lightning Bolt","format":"constructed"}
```
```json
{"ok": false,
 "lines": [{"line": 1, "typed": "Sol Rnig", "count": 1, "ok": false, "suggestions": ["Sol Ring", "Sol Grail", "Sol Talisman"]},
           {"line": 2, "typed": "Lightning Bolt", "count": 1, "ok": true, "name": "Lightning Bolt"}],
 "problems": ["unknown card: \"Sol Rnig\" - did you mean Sol Ring, Sol Grail, Sol Talisman?"],
 "legality": "should have at least 60 cards",
 "cards": 1, "mainCards": 1, "commanders": [], "commanderOptions": []}
```
Since 0.3.3 also `"notes"` (only when there are any): plain sentences about cards the list holds but the deck does not
("99 cards under "Maybeboard" are not in the deck, including everything from "Creatures (2)" (line 7) on. ...") and about
group headings named like a card ("Counterspell (10)"). Notes never stop a game; `ok` does not depend on them.
`"leftOut"` (only when cards were left out, never stops a game): one line that counts the cards outside the deck, such as
"Left out: 7 maybeboard cards, 2 sideboard cards". A 60-card deck keeps its sideboard, so it is not counted there.
A line with a count and no name ("1 (M21) 15") is a line with `"ok": false`, no suggestions and a `note`.
With `"format": "constructed"`, `"legalIn": "standard"|"pioneer"|"modern"|"pauper"|"legacy"` also checks the deck for that
format: the answer has `"legalIn": "Modern"`, `issues` lists every rule it breaks (kinds `size`, `sideboard`, `copies`,
`banned`, `legality`, each with its `cards`) and `legality` holds the same as one text. A game never refuses such a deck.

### POST /api/deck/save
Request `{"name": "My Deck", "text": "1 Sol Ring\n...", "overwrite": false}`. Writes `my-decks/<name>.txt` (UTF-8).
The name is cleaned (letters, digits, space and `_ . , ( ) ' & + -` kept, others become `_`, no `..`, no folders,
max 80 characters, a `.txt`/`.dck` ending is dropped). An existing file is only replaced with `"overwrite": true`.
```
POST {"name":"../zz app-api test","text":"1 Sol Ring\n99 Mountain\n"}   -> {"ok": true, "file": "_zz app-api test.txt"}
POST the same again                                                      -> {"ok": false, "exists": true, "file": "_zz app-api test.txt",
                                                                            "error": "my-decks/_zz app-api test.txt already exists (send \"overwrite\":true to replace it)"}
POST {"name":"zz app-api test.txt","text":"...","overwrite":true}        -> {"ok": true, "file": "zz app-api test.txt"}
POST {"name":"","text":"x"}                                              -> {"ok": false, "error": "give the deck a name"}
POST not json                                                            -> {"ok": false, "error": "the body is not valid JSON"}
```
(The list is saved as typed; check it with /api/check first.)

### POST /api/deck/compare · /api/deck/update
A new list for a saved deck. Compare saves nothing; update keeps the old version as a dated copy (never over an existing
one) and writes the new list under the same file name. Update refuses a list with unknown cards or without a commander.
A `.dck` file stays a Forge deck file. `format` is `commander` or `constructed`; without it compare works it out from the
saved deck. With an empty `text` compare only describes the saved deck.
```
POST /api/deck/compare {"file":"Elves.txt","text":"...","commanders":[]}
  -> {"ok":true,"file":"Elves.txt","format":"commander","copy":"Elves (before Dec 22).txt","before":100,"commandersBefore":["..."],
      "after":100,"commandersAfter":["..."],"added":[{"name":"Sol Ring","count":1}],"removed":[{"name":"Forest","count":1}]}
POST /api/deck/update  {"file":"Elves.txt","text":"...","format":"commander"}
  -> {"ok":true,"file":"Elves.txt","copy":"Elves (before Dec 22).txt"}  or  {"ok":false,"error":"...","problems":["..."]}
```
A card of a 60-card deck's sideboard has `"side":true` in `added` / `removed`.

### POST /api/deck/rename · /api/deck/delete · /api/deck/restore   (Round 8)
Deck files are **never deleted for good**. "Delete" moves the file into the `.trash` subfolder of the decks folder
(`my-decks/.trash/` in development, `Documents\Proliferate\decks\.trash\` when packaged) under
`<yyyyMMdd-HHmmss>__<file>`; restore moves it back. Side files named `<file>.*` (e.g. the deck tester's
`x.txt.sf.json`) move with the deck. Every name must be a plain file name directly inside the decks folder (no `/`,
`\`, `:`, `..` or leading dot; canonical paths are checked too) and end in `.txt`, `.dck` or `.dec`. `/api/decks` does
not list `.trash` (it skips folders and dot-files).
```
POST /api/deck/rename  {"from":"zz-test-deck.txt","to":"zz renamed"}   -> {"ok": true, "from": "zz-test-deck.txt", "file": "zz renamed.txt"}
POST /api/deck/rename  {"from":"zz renamed.txt","to":"firesong-v2"}     -> {"ok": false, "exists": true, "file": "firesong-v2.txt",
                                                                           "error": "a deck called \"firesong-v2.txt\" already exists; pick another name"}
POST /api/deck/rename  {"from":"../tester.html","to":"x"}               -> {"ok": false, "error": "bad deck file name"}
POST /api/deck/delete  {"file":"zz renamed.txt"}                        -> {"ok": true, "file": "zz renamed.txt", "trashed": "20261210-153000__zz renamed.txt"}
POST /api/deck/restore {"trashed":"20261210-153000__zz renamed.txt"}    -> {"ok": true, "file": "zz renamed.txt"}
POST /api/deck/restore (same again)                                     -> {"ok": false, "error": "that deck is no longer in the trash"}
```
- rename: the new name is cleaned like `/api/deck/save` and keeps the old ending; it **never replaces** an existing
  deck (`exists:true`); a change of upper/lower case only is allowed (done through a temporary name on Windows).
- restore refuses (`exists:true`) when a deck with the old name exists again.
- The app (`common/decksave.js` `renameDeckFlow` / `deleteDeckFlow`) also moves the deck's saved metadata, recent-deck
  entries, the Play lobby's last deck and the Deck Lab draft's file, and offers **Undo** in the toast after a delete.

### GET /api/card?name=...
`CardLookup`'s answer, the same as the WebSocket `{"type":"lookup"}` (exact name, else a unique close typo, else
`found:false` + suggestions). `{"ok":false,"error":"the card database is still loading..."}` while Forge loads.
```
GET /api/card?name=Sol%20Ring
```
```json
{"name": "Sol Ring", "manaCost": "{1}", "types": ["Artifact"], "subtypes": [], "colors": [],
 "oracleText": "{T}: Add {C}{C}.", "type": "card", "found": true, "manaValue": 1,
 "set": "TRC", "collectorNumber": "499", "art": 1, "printings": 136, "match": "exact", "query": "Sol Ring"}
```
```
GET /api/card?name=Firesong%20and%20Sunspeaker
-> {"name": "Firesong and Sunspeaker", "manaCost": "{4}{R}{W}", "types": ["Creature"], "subtypes": ["Minotaur", "Cleric"],
    "supertypes": ["Legendary"], "colors": ["W", "R"], ...}
```
Known quirk (CardLookup, not changed here): `name=Lightning Bolt` currently answers "Emeritus of Conflict", a newer
two-face card whose other face is named Lightning Bolt (`otherFace.name` = "Lightning Bolt").

---

## Live games

One game at a time. The human is always seat 1 on the game WebSocket; the other seats are Forge's AI.

### POST /api/game/start
```json
{"format": "commander",
 "you": {"name": "You", "deck": {"file": "firesong-v6b.txt"}},
 "opponents": [{"name": "Alice", "deck": {"random": true}},
               {"name": "Bob",   "deck": {"random": true}}],
 "seed": 11, "strongAi": false}
```
- `format`: `"commander"` (default) or `"constructed"`.
- A deck is one of: `{"file": "x.txt"}` (my-decks; `.txt` may be left off; `.dck` works too),
  `{"text": "1 Sol Ring\n...", "commanders": ["Name"], "name": "..."}` (a pasted list, like /api/check),
  `{"precon": "Calling All Angels"}` (a Forge precon, unique part of the name is enough),
  `{"random": true}` (a random Commander precon, picked like the deck tester does) or `{"random": "UG"}` (precons
  whose commander colors include U and G). A plain string works too: `"random"`, `"random:UG"`, `"precon:Name"`,
  `"file.txt"`. A missing opponent deck = random.
- 1 to 5 opponents. Missing names: "You", "Opponent 1", "Opponent 2", ...; duplicates get " (2)".
- `seed`: number or null (random). Game n of a rematch uses seed + n - 1.
- `strongAi`: Forge's lookahead AI, the same switch as the deck tester's `--strong-ai`.
- `spreadAttacks` (0.3.4): `true` = Play setup's "AI attacks: Spread around", see PROTOCOL.md "Whom the AIs attack". Missing = off.
- R10 formats (bridge `Formats.java`): `format` may also be `"brawl"` (Standard Brawl: 60 cards with the commander,
  Standard-legal; Forge's GameType.Brawl: 25 life 1v1, 30 multiplayer), `"brawl100"` (Brawl, formerly Historic Brawl:
  100 cards, Forge's Brawl pool) or `"oathbreaker"` (Oathbreaker + Signature Spell, 20 life). In these three formats a
  `{"random": true}` deck is generated by Forge's commander deck generator (there are no precons for them); `precon` and
  pasted/file decks still work (Forge does not refuse an illegal deck; the Lab shows legality).
  Optional variant fields: `"variant": "" | "planechase" | "archenemy" | "team"`;
  `"planarDeck": "random" | "all" | "set:CODE"` (Planechase; each player gets their own planar deck);
  `"archenemySeat": 0` (0 = you, n = opponent n) and `"schemeDeck": "random" | "all" | "set:CODE"` (Archenemy: that seat
  gets 40 life (+20 with Commander decks, Forge's layering) and 20 schemes; everyone else is one team);
  `"team"` = Two-Headed Giant (exactly 3 opponents: the first is your AI ally; shared life 30, or 60 with Commander
  decks; shared turns; Commander or Constructed decks only). Bad combinations answer `{ok:false,"error":...}`, e.g.
  `"Team battle needs exactly 4 players: you, your AI ally and 2 AI rivals (pick 3 rivals)."`
  The answer's `format` is then `"brawl"`, `"commander+planechase"`, ... and `formatLabel` says it in words.

### GET /api/formats   (R10 formats)
`{"ok":true,"formats":[{"id","name","about"}],"variants":[...],"planarDecks":[{"id":"random"},{"id":"all"},
{"id":"set:OPCA","name":"Planechase Anthology (86)"},...],"schemeDecks":[{"id":"set:OE01","name":"Archenemy: Nicol Bolas
Schemes (20)"},...]}`. The planar and scheme decks come from Forge's own cards (FModel.getPlanechaseCards /
getArchenemyCards) and its deck generators (DeckgenUtil.generatePlanarPool / generateSchemePool).

`POST /api/check` with `format` `"brawl"`, `"brawl100"` or `"oathbreaker"` adds `formatNote` (one line: legal or not and
what the format asks), `formatLegal`, and `legality` from that format's check (Brawl 100 / Oathbreaker: Forge's
DeckFormat conformance plus the format file's banned list and card pool; Standard Brawl: 60 cards, singleton, Forge's
Brawl commander and colour-identity check, Forge's Standard format plus the Brawl banned list). `commanderOptions` lists
Brawl commanders, or for Oathbreaker planeswalkers and instants/sorceries (Oathbreaker + Signature Spell).

Records (`records.json`) of these games carry `format` (`"brawl"`, `"commander+team"`, ...), `formatLabel` and the format's
own `startingLife`; in Team battle and Archenemy a win of your team is your win.

All decks are checked first; a bad deck answers `{ok:false}` and leaves a running game alone. Then a running game is
ended (as /api/game/stop), the WebSocket server starts, and the answer comes at once, before the client joins:
```json
{"ok": true, "ws": "ws://127.0.0.1:7779/", "seat": 1,
 "players": [{"seat": 1, "name": "You",   "deck": "firesong-v6b",                    "ai": false},
             {"seat": 2, "name": "Alice", "deck": "Planar Portal [AFC] [2021]",      "ai": true},
             {"seat": 3, "name": "Bob",   "deck": "Mardu Surge [TDC] [2025]",        "ai": true}],
 "seed": 11, "format": "commander"}
```
Errors (real):
```
{"ok": false, "error": "You: no deck file my-decks/nope.txt"}
{"ok": false, "error": "You: unknown card: \"Sol Rnig\" - did you mean Sol Ring, Sol Grail, Sol Talisman?; no commander: put it under a \"Commander\" line (or mark it *CMDR*)"}
{"ok": false, "error": "Carol: no commander: put it under a \"Commander\" line (or mark it *CMDR*)"}
{"ok": false, "error": "add at least one opponent"}
```

Then connect to `ws` and send `{"type":"join","seat":1}`. The game starts when the client has joined (nothing is
lost before that). Real first messages (3-player Commander game):
```
{"type":"welcome","seat":1,"name":"You","token":"31e5b983-..."}
{"type":"decision","kind":"select","prompt":"You, you have won the coin toss.\n\nWho would you like to start this game? ...",
 "options":[{"player":"You","id":0,"label":"You"},{"player":"Alice","id":1,"label":"Alice"},...],"seq":1,"state":{...},"log":[...]}
{"type":"decision","kind":"mulligan","prompt":"You, you are going first!\n\nDo you want to keep your hand?","min":1,"max":1,
 "options":[{"button":"ok","id":0,"label":"Keep"},{"button":"cancel","id":1,"label":"Mulligan"}],"seq":2,"state":{...}}
```
Rejoin with the token after a dropped connection (PROTOCOL.md); the seat waits 5 minutes, then concedes.
A client that has seen nothing for a while can send `{"type":"resend"}` to get the open decision again (PROTOCOL.md,
QA round 3).

Since 2026-12-10 (QA round 3, N2), measured on this PC: `/api/game/start` answers in 0.4-0.6 s and the first
decision arrives 0.1-0.4 s after the join, also when it replaces a game you were only watching (3 AIs still playing).
- A running game is given at most 3 s to wind down; a game you were only watching may finish in the background
  (it is already stopped: your seat answers "concede", nothing more is sent; after 20 s more it is ended from outside).
  The new game's WebSocket seat opens at once.
- Deck files and precons are read once per file (and modification time) instead of at every start/rematch.
- After Forge has loaded its cards the server warms up the precon list (colors for random opponents) and the card name
  index, so the first start after launch is as fast as later ones (stderr: `App warm-up done in N ms`).
- stderr shows where the time went: `App game start: decks 354 ms, ending the old game 0 ms, opening the seat 141 ms`.

**Rematch** (PROTOCOL.md "newGame"): when a game ends the seat gets `gameOver`, then
`{"type":"waiting",...}`; send `{"type":"newGame"}` (same decks; a deck
from your files as it is now, or an `error` in words when it can't be played) or `{"type":"newGame","decks":[...]}` (one per seat
in seat order, each a deck object or spec string as above; `null` keeps that seat's deck). Captured:
```
SEND {"seq":4,"concede":true}
RECV {"type":"concede","text":"client conceded"}
RECV {"type":"gameOver","winner":"Alice","draw":false,"survivors":["Alice"],"turns":2,...}
RECV {"type":"waiting","text":"Send {\"type\":\"newGame\"} to play again (optional \"decks\":[one per seat])"}
SEND {"type":"newGame"}
RECV {"type":"decision","kind":"mulligan","prompt":"Alice is going first.\nYou, you are going 2nd. ..."}
```

**Practice (goldfish), Round 10 (`SandboxSupport.java`):** `"practice":true` in the body replaces `opponents` with one
dummy seat ("Dummy", deck "Practice dummy": does nothing, 999 life); the answer and `/api/game/status` then carry
`"practice":true`. Practice games are never written to the win-loss records, and a sandbox Reset starts the next game at
once (PROTOCOL.md "Practice (goldfish) and sandbox tools").
`GET /api/practice/cards?q=sol%20r&limit=12` -> `{"ok":true,"query":"sol r","names":["Sol Ring"]}`: card names for the
sandbox's Add card box (names starting with the text first, then a word starting with it, then containing it; limit 1-50,
default 12); `{"ok":false,"error":"the card database is still loading..."}` while Forge loads.

**Watch the AI, R18 (`WatchMode.java`, table `watch.js`):** `"watch":true` in the body makes seat 1 a Forge AI too (same
deck, opponents, styles, AI mulligans and formats as a normal start; `you.name` defaults to "Your AI"); the client joins
seat 1 as usual but only watches: it never gets a decision. The answer, `/api/game/status` (`"watch":true`) and every
player in `players` (`"ai":true` for seat 1 too) say so. `"watch"` together with `"practice"` is refused ("a Practice game
cannot be watched"). Watch games are never written to the win-loss records. Rematch (`{"type":"newGame"}`) starts another
watch game on the same seat. `POST /api/game/stop` ends a watch game at once, even while it is paused (the game is a
draw). Controls, captions and the `watch` state field: PROTOCOL.md "Watch the AI".

### Card fields in the game state (new)
Every visible card in `state` (hand, battlefield, graveyard, exile, command, stack sources, options' `card`) now also has:
- `text`: the rules text as Forge shows it now (gained/lost abilities included, reminder text kept; one paragraph per
  ability, `\n\n` between them; Forge's gray-text HTML removed).
- `lostAbilities`: `true` for a permanent that lost its printed abilities (Humility, Blood Moon on a nonbasic land). `text`
  is then only what it has now (`"{T}: Add {R}."`, or `""` for nothing): don't look the printed text up.
- `manaCost` (`"{2}{R}{W}"`, left out for cards without a cost such as lands), `cmc`.
- `keywords`: e.g. `["Flying","Haste"]` (only when the card has keywords).
- `imageKey`: tokens only, Forge's image key for `/pic?token=`.
- `faceDown: true` for face-down cards (then no `text`/`manaCost`/`keywords`; a face-down card you may not see is
  `{"id":..,"name":"(hidden)","faceDown":true}`).
- `otherFace`: `{"name","type","text","power","toughness"}`, the other side of a double-faced, modal, adventure or meld card
  (never for a face-down card; `text` only when it has rules, power and toughness only for a creature). Not on a Room in play:
- `lockedDoors` (0.3.3, a Room in play): `[{"name":"Locker Room","manaCost":"{4}{U}","text":"..."}]`, its locked doors with the cost to
  unlock them; absent when both are open.
- On permanents in play (0.3.3), each only when it is so: `classLevel` (a Class: 1 to 3), `solved: true` (a Case), `saddled: true`
  (until end of turn), `exerted: true` (it won't untap in its controller's next untap step), `suspected`, `renowned`,
  `monstrous` (`true`). Whoever protects a Siege is `chosen.player`.
- A player's `phasedOut` (0.3.3): the player's phased-out permanents, a list of cards like `battlefield`; absent when there are
  none. They are never in `battlefield`. Something attached to a phased-out permanent is in the list too, with `attachedTo`.
- `chosen.direction` (0.3.3: `"left"` or `"right"`, Mystic Barrier; left = the next in turn order) with `chosen.nextPlayer`, your nearest
  opponent that way.
- `imageKind` (0.3.3) with `imageKey`, on a rules object without a printing: `"emblem"` or `"effect"` (the Monarch, the Ring...), e.g.
  `"imageKey":"t:monarch|CN2|24","imageKind":"effect"`.
- `preventNext` (0.3.3, on a permanent or a player): how much damage "prevent the next N damage" shields on it still stop.
- On a player (0.3.3): `lifeCant` (`["lose","gain"]`, one or both: "your life total can't change", "can't gain life"), `keywords`
  (`["Protection from everything"]`, Hexproof, Shroud) and, on another player only, `topCard`: the top card of their library, a card like
  the others, only while Forge lets you see it (Goblin Spy, Oracle of Mul Daya). Your own known top card is `nextDraw` (PROTOCOL.md).
All earlier fields are unchanged. Real examples from a mulligan decision:
```json
{"id": 100, "name": "Firesong and Sunspeaker", "types": ["Creature"], "subtypes": ["Minotaur", "Cleric"],
 "supertypes": ["Legendary"], "colors": ["W", "R"], "set": "MUL", "collectorNumber": "39", "art": 1,
 "text": "Whenever a white instant or sorcery spell causes you to gain life, Firesong and Sunspeaker deals 3 damage to target creature or player.\n\nRed instant and sorcery spells you control have lifelink.",
 "manaCost": "{4}{R}{W}", "cmc": 6, "commander": true}
{"id": 54, "name": "Mountain", "types": ["Land"], "subtypes": ["Mountain"], "supertypes": ["Basic"], "colors": [],
 "set": "MDD", "collectorNumber": "298", "art": 1, "text": "({T}: Add {R}.)", "cmc": 0}
```
An opponent's commander with keywords: `..., "keywords": ["Deathtouch"], "commander": true}`.

### GET /api/game/status
```json
{"ready": true, "running": true, "status": "playing",
 "players": [{"seat": 1, "name": "You", "deck": "firesong-v6b", "ai": false},
             {"seat": 2, "name": "Alice", "deck": "Calling All Angels [FDC] [2026]", "ai": true}],
 "startedAt": 1796880700309, "ws": "ws://127.0.0.1:7779/", "seat": 1, "games": 1,
 "lastResult": {"type": "gameOver", "winner": "Alice", "draw": false, "survivors": ["Alice"], "turns": 2,
                "turnCapReached": false,
                "eliminated": [{"player": "You", "reason": "Conceded", "how": "conceded", "turn": 2}],
                "cast": {"Alice": ["Sol Ring", "Tome of Legends"]}}}
```
`status`: `none` (no game yet), `waiting` (for the client to join), `playing`, `over` (game ended, waiting for
`newGame`; the WebSocket stays open), `stopped`, `failed` (+ `error`).
Since 2026-12-10 (QA #10/#25): `running` = a game is **in progress** (`waiting` or `playing`); a finished game is not
running. `over` = the last game ended and its table can still be rejoined (status `over`), with `winner` (null for a
draw), `draw`, `stuck` (0.3.3: true = stopped because it got stuck after a player left, see PROTOCOL.md), `turns` and `endedAt`. `session` = the WebSocket server is up (Rejoin works, in progress or over).
`turn` = the current turn while running. `startedAt` = epoch milliseconds when the current (or last) game started
(rematches included); `sessionStartedAt` = the first game of the session. `games` = finished games in this session;
`lastResult` = the last `gameOver`.
Example after a game ended: `{"running":false,"over":true,"session":true,"status":"over","winner":"Ashling",
"draw":false,"turns":8,"endedAt":1796881000000,...}`.

Since 2026-12-10 (QA round 2, R2-5/R2-11):
- `players[]` entries also have `"out"` (true once that player has lost; `"lostBecause"`: Forge's reason) while a game
  is known.
- `you`: your own seat as the server keeps it, once the game has started:
  `{"decisions":130,"autoPassed":444,"turns":22,"out":true,"reason":"Conceded","elapsedMs":714000}`. `out` = you are
  out of the game (conceded, or lost); `reason` = Forge's loss reason (`Conceded`, `LifeReachedZero`,
  `CommanderDamage`, ...). The other counters are this game's (a rejoined table shows them; `gameOver` also has them
  in `playerStats`, see PROTOCOL.md). A game where you are out but the AIs still play is `running:true` with
  `you.out:true`: Home and Play then say "You're out · the AIs are still playing (turn N)" with Watch / End it.

### POST /api/game/stop
Concedes for you, ends the game (the AIs stop too) and closes the WebSocket port so a new game can start.
A connected client first gets `{"type":"ended","reason":"The game was ended from the app."}` (a new game replacing
this one: `"A new game was started."`; quitting: `"The app was closed."`), then the socket closes with code 4001.
```json
{"ok": true, "stopped": true}
```
`stopped:false` = there was no running game. Measured: 0.26-0.38 s, port free right after
(no LISTEN on the WebSocket port, `status` = "stopped"), in each case: client connected with a decision open,
client disconnected, client never joined.

### POST /api/app/quit
Stops the game and ends the server process (the app's Quit button; otherwise the server runs until its console
window is closed). Answers first:
```json
{"ok": true, "quitting": true}
```

**Closing the window (Round 6, 2026-12-10):** `TesterServer --idle-exit-seconds N` (N > 0) also ends the server once no
page has called any `/api/...` route for N seconds and nothing is running (no game in progress, no deck test); a game
left "in progress" by a closed window ends it after 6 N. It is armed by the first `/api/...` call. The packaged app
(`ProliferateMain`) passes N = 150 (`PROLIFERATE_IDLE_EXIT`, or the old `STACKWISE_IDLE_EXIT`; 0 = off); the dev launcher (`Launcher.java app`) does not.
The app shell's 5 s `/api/status` poll is the heartbeat. N stays above 60 because browsers run a minimised window's
timers about once a minute.

### GET /api/prefs · POST /api/prefs   (Round 9: settings mirror)
The app keeps its settings in the page's localStorage, which belongs to one browser profile. The packaged app's
window opens in its own profile (`%LOCALAPPDATA%\Proliferate\window-profile`, so Edge's autoplay switch applies and
the music starts without a click) once the mirror file exists, so the server keeps a copy of the app's keys:
`Documents\Proliferate\prefs.json` (`TesterServer --prefs FILE`; default `prefs.json` next to the `--my-decks` folder;
a `--quiet` test server without `--prefs` has no mirror and answers `{"ok":false,...}`).
```json
GET  -> {"ok": true, "exists": true, "keys": {"app.audio": "{\"music\":0.2}", "play.settings": "{...}"}, "savedAt": 1765400000000, "file": "C:\...\prefs.json"}
POST {"set": {"app.audio": "{\"music\":0.2}"}, "remove": ["tw.oppView"]}  -> {"ok": true, "changed": 2, "savedAt": 1765400001234}
```
Values are the raw localStorage strings. Only the app's keys are accepted (`app.` `play.` `stackwise.` `tw.` `updates.`
+ letters, digits, `_ . -`); the client (`common/prefsync.js`) also leaves out caches and per-game data
(`stackwise.cards.*`, `stackwise.img.*`, `tw.img.*`, `tw.picmiss.*`, `tw.log.*`, `tw.outTurn.*`, `play.token.*`,
`stackwise.lastWs`, `stackwise.sessionCounted`, its own marker `stackwise.prefsync.at`). The body is merged into the
file; a POST with nothing new leaves it untouched (it is created even when empty). Each write goes to `prefs.json.tmp`
and is moved over `prefs.json`; the previous file is kept as `prefs.json.bak` (read if `prefs.json` is damaged). Caps:
2 MB body and file, 512 KB per value, 400 keys. `prefsync.js` runs before any module (classic script, synchronous
GET): it copies the keys in when the profile has none, sends them when the server has none, otherwise the newer side
wins per key; then it sends changes every 3 s and on pagehide / hidden (sendBeacon). `window.__prefsync` reports what
it did (`state`: restored / merged / pushing / empty / off).

---

## Card updates
New and changed card scripts from Forge's GitHub repository (`Card-Forge/forge`, branch `master`, GPL-3.0), installed
into this engine without updating the engine itself. Code: `bridge/src/mtgar/bridge/CardSync.java` (AppServer only
delegates `/api/cards/...`). UI: Settings, "Card updates". CLI for the owner:
```
java bridge/Launcher.java update-cards                  check + download + validate + install (backup first)
java bridge/Launcher.java update-cards --check-only     dry run: counts and sample names, nothing downloaded
java bridge/Launcher.java update-cards --rollback       undo the last update (or cancel one waiting for a restart)
java bridge/Launcher.java update-cards --status         the status JSON below
```
How it works:
- **Check** = 2 GitHub REST calls (`/commits/master`, then `/git/trees/<sha>?recursive=1`, User-Agent
  `proliferate-card-sync`). Each upstream blob SHA under `forge-gui/res/cardsfolder/`, `res/tokenscripts/` and
  `res/editions/` is compared with the git blob SHA (`sha1("blob <len>\0" + bytes)`, also tried with CRLF made LF) of
  the local copy: entries of `forge-run/res/cardsfolder/cardsfolder.zip`, `res/tokenscripts/cardsfolder.zip`, and
  `res/editions/*.txt`. Without signing in GitHub allows 60 API calls per hour; the answer reports what is left.
- **Hand-installed scripts** (zip entries newer than the packed snapshot, e.g. from `tools/add-card.py`, or changed
  after a card update) are kept unless upstream changed that file later (one `commits?path=` call per file, cached
  in `res/cardsync-check.json`). A file moved upstream (`upcoming/x.txt` -> `x/x.txt`) replaces the old entry.
- **Update** downloads only new/changed files from `raw.githubusercontent.com/<repo>/<commit>/...` (8 at a time, each
  verified against its git SHA) and validates each script against **this** engine: Forge's `CardRules.Reader`, then
  a real `Card` (`CardFactory`) with all triggers and sub-abilities built, missing SVars, missing token scripts, and
  a vocabulary check (ability parameters, `Count$` functions and keywords that none of the ~34,500 local scripts
  use mean the script needs newer engine code). Failures are not installed; a changed card that fails keeps its
  current version. Edition files are read with Forge's edition reader.
- **Install**: backup of the files being replaced in `forge-run/backups/cards-<yyyyMMdd-HHmmss>/` (zip copies,
  replaced edition files, the old manifest; the last 5 are kept), then the new zip and edition files are staged in
  `forge-run/cardsync-pending/` and moved into place when the app next starts (a running Forge keeps
  `cardsfolder.zip` open and Windows cannot replace an open file). If another Forge process still has the zip open
  at that start, the changed scripts are used as loose files from `res/cardsfolder/_cardsync/` (Forge reads loose
  scripts before the zip, by file name) and the zip swap finishes at a later start.
- Proliferate's own repaired files (0.3.3): `forge-run/res/proliferate-cards.json` lists every card, token and edition file of
  `engine/patches/forge-gui/res` (path, hash, earlier hashes, text). `bridge/Launcher.java` writes it where it packs the cards;
  `packed-check` stops a package without it. A check never offers, counts, moves or removes these files and asks GitHub nothing about
  them; they are kept out of the staged zip; at each start they go back in place where an older card update or a restored backup had
  replaced them (told by the manifest and the hashes, never by dates). A version changed by hand stays. When Forge changes one of
  them, ours stays and the log names it. A damaged, empty or missing list: only new cards come,
  nothing is replaced or undone (in the project's own folder, the one with `PACKED_FROM.txt`, a missing list changes nothing).
- Undo (0.3.3) offers only backups this version made (`app` in `backup.json`); others stay on disk. A package has a
  `res/cardsync.json` with no installed files, so unzipping it over an older version replaces that one's record; its
  `lastUpdate.failed` names the cards this engine can't use (`tools/release/cards-newer-engine.txt`), so the first notice leaves them out.
- Manifest: `forge-run/res/cardsync.json` (upstream commit and date, every installed file with its SHA and the
  upstream SHA, files kept because someone changed them by hand, last update with failed cards).

### GET /api/cards/status
```json
{"ok": true, "upstreamRepo": "Card-Forge/forge",
 "installedCommit": "12a73f11c8f197aa8d38cc5187708213da9c2b3a", "installedCommitDate": "2026-12-10T05:38:52Z",
 "installedAt": "2026-12-10T08:44:52Z", "filesFromUpdates": 163,
 "lastUpdate": {"at": "...", "upstreamCommit": "12a73f11...", "installed": {"cards": 143, "tokens": 0, "editions": 20},
                "newCards": ["Abyssal Lotus", "Baron Vladimir Harkonnen", ...], "installedCards": [...], "removed": [],
                "failed": [{"name": "Borg Cube", "file": "cardsfolder/b/borg_cube.txt", "newerEngine": true, "isNew": false,
                            "error": "uses Station$, which this engine does not know"}, ...]},
 "lastCheck": {"upstreamCommit": "12a73f11...", "upstreamDate": "...", "checkedAt": "...",
               "counts": {"cards": {"new": 13, "changed": 235, "removedUpstream": 0},
                          "tokens": {"new": 0, "changed": 0, "removedUpstream": 0},
                          "editions": {"new": 1, "changed": 19, "removedUpstream": 0}},
               "new": 14, "changed": 254, "moved": 0, "unchanged": 35754, "upToDate": false,
               "sampleNew": ["Abyssal Lotus", ...], "sampleChanged": [...], "newEditions": ["Prismatic Pride"],
               "keptManual": [{"name": "Windfall", "file": "cardsfolder/w/windfall.txt",
                               "why": "installed by hand 2026-12-09T17:26:12Z; upstream last changed it 2024-10-13T08:31:21Z"}, ...],
               "updatedManual": []},
 "pendingRestart": false, "inUseAsLooseFiles": false, "canUndo": true,
 "staged": {"upstreamCommit": "...", "upstreamCommitDate": "...", "stagedAt": "...", "lastUpdate": {...}},
 "enginePackedAt": "2026-12-08T00:41:46Z",
 "rateLimit": {"limit": 60, "remaining": 56, "resetsAt": "2026-12-10T09:44:48Z"},
 "job": {"kind": "update", "running": false, "phase": "Done", "done": 0, "total": 0, "startedAt": "...",
         "seconds": 11.5, "result": {...}}}
```
- `installed*` come from the manifest that is live; before the first update they are absent (the engine's own cards).
- `pendingRestart`: an update (or undo) is staged and goes live at the next start; `staged` describes it.
  `inUseAsLooseFiles`: it is already in use through `res/cardsfolder/_cardsync/` (see above).
- `job`: the running or last check/update of this server process. While `running`, poll about every 0.7 s;
  `phase` is one of "Asking GitHub for the latest card list", "Reading the installed cards", "Checking cards you
  installed by hand", "Downloading card scripts", "Checking the new scripts against this engine", "Backing up and
  installing", then "Done" or "Failed" (with `error`, e.g. the GitHub rate-limit message with the reset time).

### POST /api/cards/check
Starts a dry run in the background (nothing is downloaded or changed). Answers `{"ok": true, "started": "check"}`
at once; the result is `job.result` in the status (the same object as `lastCheck`, plus `pendingRestart`). Measured:
3 s (2 API calls; the 12 hand-installed files' upstream dates came from the cache).

### POST /api/cards/update
Starts check + download + validate + backup + stage in the background: `{"ok": true, "started": "update"}`.
`job.result` adds `installed` (`{cards, tokens, editions}`), `removed`, `failed` (as above), `failedCount`,
`needsNewerEngine`, `keptManual`, `updatedManual`, `backup` ("backups/cards-20261210-034452"), `pendingRestart`
and `message` ("Installed. Restart the app to use the new cards." / "Your cards are up to date."). Refused with
`{"ok": false, "error": "An earlier card update is waiting for a restart. ..."}` while one is staged.
Measured on 2026-12-10: 11.5 s for 268 downloads; 143 cards + 20 edition files installed, 105 changed cards left
on their current version (upstream refactors that need newer engine code, e.g. `Station$`, `HasValidCardInZone$`).

### POST /api/cards/rollback
Synchronous. With an update waiting for a restart: cancels it (`{"ok": true, "cancelled": true, ...}`), nothing
else changes. Otherwise stages the newest backup (zips, replaced edition files, added edition files removed,
the old manifest) and marks that backup `-undone`, so a second undo goes one update further back:
```json
{"ok": true, "restored": "backups/cards-20261210-034452", "applied": false, "pendingRestart": true,
 "message": "Restart the app to finish undoing the last card update."}
```
No backup left: `{"ok": false, "error": "There is no card update to undo."}`.

---

## Automatic updates
Server: `AppUpdate.java` (+ `Release.java`, `Updater.java`); shell notices and the Settings panel: `web/app/common/updates.js`.
Started by TesterServer in app mode; background checks begin `PROLIFERATE_UPDATE_DELAY` seconds (default 45) after
start, at most once per 24 h each. `PROLIFERATE_NO_AUTO_UPDATE=1` turns the background checks off.

- **Cards:** CardSync's check (2 GitHub API calls). The time is saved in `forge-run/cardsync-auto.json` only when the
  check worked (offline = try again next start). Scripts the last update left out are not counted. With
  "Install new cards automatically" (`%LOCALAPPDATA%\Proliferate\update-settings.json`, default off) CardSync's
  update job starts by itself.
- **App:** `release.properties` (copied into bridge.jar by the packager) names the GitHub repo and holds the Ed25519
  public key. `https://github.com/<repo>/releases/latest/download/latest.json` is tried first, then the GitHub API's
  latest release and its `latest.json` asset. A placeholder repo or an empty key means `notConfigured` (nothing goes
  online). A 404 (private repository, no release yet) means `notAvailable`. Neither is an error. State:
  `%LOCALAPPDATA%\Proliferate\update-state.json`. Downloads: `%LOCALAPPDATA%\Proliferate\updates\`.
- Overrides for tests: `PROLIFERATE_DATA_DIR` (instead of %LOCALAPPDATA%\Proliferate), `PROLIFERATE_UPDATE_URL` (a
  latest.json URL), `PROLIFERATE_UPDATE_REPO`, `PROLIFERATE_UPDATE_KEY`.

latest.json (written by `tools/release/make-release.ps1` / `ReleaseTool.java sign`):
```json
{"name": "Proliferate", "version": "0.3.0", "date": "2026-12-20", "notes": "## New\n- ...",
 "url": "https://github.com/<repo>/releases/download/v0.3.0/Proliferate-0.3.0-windows.zip",
 "size": 155141484, "sha256": "<64 hex>", "signature": "<base64 Ed25519 signature>"}
```
The signature covers the UTF-8 text `proliferate-release-v1\n<version>\n<sha256 lowercase hex>`. The app refuses a
manifest whose signature fails. It refuses a download whose size, SHA-256 or signature does not match, and deletes it.

### GET /api/update/status
```json
{"ok": true, "version": "0.2.0", "channel": "stable", "repo": "cmiles7888/Proliferate",
 "releasesPage": "https://github.com/cmiles7888/Proliferate/releases", "configured": true, "packaged": true,
 "app": {"state": "available", "message": "Proliferate 0.3.0 is available.", "lastCheck": "2026-12-10T15:10:09Z",
         "latest": {"version": "0.3.0", "date": "2026-12-10", "notes": "...", "size": 1092, "sizeText": "0.0 MB"},
         "done": 0, "total": 0, "canApply": false,
         "lastResult": {"id": "1796...", "ok": false, "from": "0.2.0", "to": "0.3.0", "at": "...", "error": "..."}},
 "cards": {"autoInstall": false, "state": "done", "checkedAt": "...", "upstreamCommit": "ebd5c068f1...",
           "newCards": 0, "changedCards": 1, "sampleNew": [], "available": true, "installing": false,
           "pendingRestart": false, "pendingCards": 42, "pendingNewCards": 40, "job": {...}}}
```
`app.state` is one of: idle, checking, notConfigured ("Updates not set up yet."), notAvailable ("Updates not available
yet."), offline, untrusted (bad signature), upToDate, available, downloading (`done`/`total` bytes), verified (downloaded
and checked, but this is not the packaged app), ready (unpacked in `<install>/.update-new`), applying, error.
`notConfiguredReason` explains a notConfigured state. `lastResult` comes from the Updater (`updates/last-update.properties`).

### POST /api/update/check   `{"what": "app" | "cards" | "both"}`
Runs the check now (cards: ignores the 24 h limit). It answers at once with the status; poll the status for the result.

### POST /api/update/download
Downloads and verifies `latest`, then unpacks it into `<install>/.update-new` (packaged app). It answers at once; poll the status.

### POST /api/update/apply
Packaged app with a `ready` update only. The current runtime and bridge.jar are copied to `updates/updater/`. From
there `mtgar.bridge.Updater` is started, and this server ends 0.8 s later (any game is stopped). The Updater waits for
the server and the launcher to exit. It moves app/, runtime/, home/, Proliferate.exe, README.txt and LICENSE-GPL3.txt
into `previous-version/` and the new ones into place, then copies user data from the old home/ (logs, anything not
in the new version). The new release's `forge-run/res` (cards) wins, and the old card-update state is left behind.
Then it starts the new Proliferate.exe and waits until it answers. If the install or that first start fails, it puts
the previous version back and starts it. Errors: not packaged, nothing ready, folder not writable, incomplete install.

### POST /api/update/settings   `{"autoInstallCards": true}`
Saves the switch (turning it on installs available cards at once).

---

## Deck tester routes
Since 2026-12-10 (QA round 3, N5): a finished test's `summary` also has `gamesAtCap` (games stopped as a draw by the
round cap or the time limit) and `maxMinutes`. The app's Test vs AI tab never runs with a round cap below 8 (Commander)
or 6 (1v1) (0 = no cap) and at least 2 minutes per game, shows the caps it will use under Run, and flags a report
where at least half the games hit the cap ("these results are not meaningful"). The API itself still accepts any cap
(the tests use small ones).

Since 2026-12-10 (QA R2-17): `GET /api/status` also has `ms` (milliseconds since the test started, for a steady
clock) and `startedMs`. A cancelled test (`POST /api/run/cancel`) still writes a report for the games that finished
before the cancel: status `cancelled` then carries `summary` (with `"partial":true` and `"gamesPlanned"`), `report`
and `folder`, like `done`. No game finished = no summary.

Since 0.3.3 the finished games are also saved every 10 games while the test runs (`summary.json` and `games.csv` in the
run's folder; `summary.json` then has `"status":"running"`, `"partial":true`, `"gamesPlanned"` and `"savedAt"`, no
`"finishedAt"`). The report at the end replaces them in the same folder. `GET /api/test-history` leaves out the test that is
running now; one whose app or PC went down is listed with `"status":"unfinished"` (the file is not changed). Each run in the
list, and the single run (`?id=`), has `"report":"/results/<folder>/report.html"` when that file exists (already encoded: use
it as it is); without it there is no report to open (a tournament, an unfinished run).

Since 2026-12-11 (R18 lab; documented by R18 finish): `POST /api/run` takes an optional `"source"` (`[a-z]{1,16}`, else
ignored): the screen that started the run, `test` (Test vs AI), `curve` (Real curve's quick test) or `optimize`
(Optimize's quick test). `GET /api/status` echoes it as `"source"` (absent when the run had none: older clients, the
tester page), so the Deck Lab can say whose results it shows. A finished run's `summary` carries `"errorReasons"` (up
to 3 distinct exception strings, e.g. `"NullPointerException: ..."`) when `errors > 0`; the Lab turns them into plain
words. A game whose AI is still stuck 60 s after the time limit now ends as a timed-out draw, not a failed game.

### Round 10 value pack routes (ValuePack.java)
| Route | What it does |
|---|---|
| `GET /api/bracket/data` | the bracket rules and the dated Game Changers list in use (`bridge/web/app/data/commander-brackets.json`) |
| `POST /api/bracket` | `{"file"}` \| `{"precon"}` \| `{"text","commanders"}` -> the estimated bracket with reasons (BracketAnalyzer); since the Dec 14 2026 Brackets update also `rules`, `turns`, `turnsText`, `fastMana`, `checklist` (every bracket, every limit: have / limit / pass / cards), `toReach` and `stepDown` (the fewest cuts to reach a lower bracket: `cuts[{name,why,land,replaceWith?,kinds}]`, `blocked`, `reaches`) and `list.nextReview` |
| `GET /api/bracket/decks` | `{"ok","ready","decks":{"<file>":{"bracket","name","gc","fast","applies","rules"}}}` for your decks |
| `GET /api/bracket/precons` | the same for Forge's precons (worked out once in the background, cached in precon-brackets.json) |
| `POST /api/bracket/refresh` | fetch the current Game Changers list from Scryfall's public JSON (no account, sends no deck data) into game-changers.json (names only: the Permanent Fast Mana category always comes from the bundled file) |

Brackets (Wizards' Commander Brackets Beta update, Dec 14 2026): 1 Exhibition, 2 Battlecruiser, 3 Clash, 4 High-Power,
5 Unlimited. Limits B1/B2/B3/B4: Game Changers 0/0/3/6, Permanent Fast Mana 0/0/0/3, extra-turn cards 1/1/1/any,
two-card combos 0/0/0/any, mass land denial 0/0/0/0; Bracket 5 none. Cached answers (precon-brackets.json, the in-memory
deck cache) carry the rules version and are worked out again under new rules.
| `GET /api/records` | `?deck=<key>&limit=<n>` -> `{"ok","total","records":[newest first],"summary"}` |
| `GET /api/records/summary` | `{"ok","decks":{"file:x.txt":{"wins","losses","draws","games","lastAt"}},"total"}` |
| `GET /api/ai/styles` | the AI personalities this Forge has (Default, Cautious, Reckless, Hard, Hardest, Experimental) |

Game start also accepts `opponents[i].style`, `startingLife`, `aiMulligans` and `{random:true, bracket:n}` decks.
Records live in `records.json` next to `prefs.json`; a `--quiet` test server keeps none unless `--records FILE` is given.

### R10 real curve routes (CurveStats.java + RealCurve.java; Deck Lab "Real curve" tab)
| Route | What it does |
|---|---|
| `POST /api/curve` | `{"text","commanders","name","format"}` \| `{"file":"x.txt"}` (from my-decks) \| `{"precon":"Name"}` -> the deck's real curve (below). `{"ok":false,"loading":true}` while the card database loads |
| `GET /api/curve/baseline` | the bundled-precon baseline (`bridge/web/app/data/real-curve-baseline.json`) |

Answer of `POST /api/curve` (everything **estimated**):
- `cards`: `[{name,count,role,group,tags,printed,effective,reason,notes[,commander,landOption,needsTarget,free]}]`.
  `role` is one of proactive / wincon / reactive / wipe / ramp / draw / tutor / land; `group` folds them into
  proactive / reactive / ramp / draw (wincon -> proactive, wipe -> reactive, tutor -> draw). `reason` reads like
  "cast 2 + equip 1 = plays like a 3".
- `printed`, `effective`: 8 buckets `[{mv:"0".."7+",proactive,reactive,ramp,draw,total[,mdfc]}]`, commander excluded;
  modal double-faced cards with a land face count in `printed` only (as `mdfc`).
- `roles` (counts), `summary` `{spells,lands,landsWithOptions,mdfcLands,avgPrinted,avgEffective,proactiveBy2,
  proactiveBy2Printed,cheapSpells,cheapNotProactive,auras}`, `advice` (plain lines, compared with the baseline when present).
- `measured`: `{fingerprint,olderList,stored,test:{games,firstProactive,manaUse,stuck,commander},practice:{...}}` from
  Test vs AI games (DeckTester) and Practice games (SandboxSupport) of this exact list (or, failing that, the newest
  list with the same name and commanders, never a default name such as "New deck": `olderList:true`). `manaUse.byTurn[i]` = average mana available at your main phase plus
  untapped land drops, and mana spent (Forge's paid mana), own turns 1-6; `pct` = sum(min(avail,spent)) / sum(avail).
- `measuredAdvice`, `baseline` `{static,method,generated}`, `deck`.
Measured games live in `real-curve.json` next to `records.json` (memory only on a `--quiet` server without `--records`).
The baseline is regenerated with `tools/real-curve-baseline.py` against a running test server.

### R11 optimizer route (Optimizer.java, hooked in ValuePack.api; Deck Lab "Optimize" tab, views/laboptimize.js)
| Route | What it does |
|---|---|
| `POST /api/curve/optimize` | same body as `POST /api/curve` -> score rings, cut suggestions, needs and a deck intro (all **estimated**, no network) |

Answer: `{ok, estimated:true, deck, rings, cuts, needs, intro, themes, summary}`.
- `rings`: 8 x `{id, label, score (0-100, null = no score), word ("Low" < 50, "OK" 50-74, "Strong" 75+), count, typical,
  detail, cards[] (counted), also[] (side role only, not counted)[, estimated]}`; ids draw, ramp, lands, interaction,
  wipes, protection, curve, synergy.
- Formula: draw (draw + tutor), ramp and interaction (reactive + wipe) count PRIMARY RealCurve roles, as the precon
  baseline does, and map the count through 0 -> 0, p25 -> 50, median -> 70, p75 -> 90, p75 + (p75 - p25) -> 100.
  Wipes (role or tag) and protection (tag) use fixed anchors 1/2/3 and 2/4/6 (estimated from MYTHICAL-META-IDEAS bands;
  no precon quartiles yet). Lands: 36-38 = 100, -12 per land below 36, -10 per land above 38. Curve: 60% average
  effective cost (3.3 -> 100, 3.55 -> 90, 3.79 -> 70, 4.06 -> 50, 5.0 -> 0) + 40% proactive plays by turn 2 (baseline
  anchors). Synergy (estimated): themes matched in the commander's rules text from a fixed list (spells, artifacts,
  enchantments, tokens, +1/+1 counters, graveyard, sacrifice, life gain, damage, combat, lands, draw); share of nonland
  cards touching one, 60% = 100. No theme found -> `score:null`, word "n/a".
- `cuts`: up to 8 `{name, reason, suggestion:true}`: effective cost >= max(7, average + 3) (not finishers or wipes); a
  role more than 3 above the precons' p75 (its most expensive cards, up to 3); proactive cards costing 5+ that touch no
  commander theme.
- `needs`: lines like "+1 card draw / tutor to reach typical (precon median 5; you have 4)".
- `intro`: `{commanders, bracket (BracketAnalyzer label), bracketNumber, archetype (guess), gameChangers, roles, text}`
  (`text` = the Copy-as-text version). `themes`: `[{id,label,cards}]`.

### R12 optimizer: play styles, plans, bracket ladder, prices (OptimizerStyles / OptimizerPool / OptimizerPlan / OptimizerPrices / OptimizerApi)
R12 changes `POST /api/curve/optimize`: body `style` (a style id, or absent / `"auto"` = "Keep my plan"). Every band,
cut and need is now relative to that style (no fixed precon bias); `good stuff` keeps the precon quartiles above.
New answer fields: `style {id,label,blurb,mode:"auto"|"chosen",bands,also?}` (auto may blend a close second style,
e.g. "Spellslinger + Burn"), `current` (the inferred style), `styles` (3-6 that suit the commander:
`{id,label,blurb,fit 0-100,cards,nonland,commander,why,current?}`), `bracket` (the full BracketAnalyzer answer),
`onPlan` (card names), `tribe?`. Cuts for "too many" of a role count OFF-PLAN cards only; the curve ring's early plays
include cheap on-plan cards. Styles and their bands: OptimizerStyles.java (Proliferate's estimates).

| Route | What it does |
|---|---|
| `GET /api/curve/optimize/styles` | `{ok, styles:[{id,label,blurb}]}` (all 18 profiles) |
| `POST /api/curve/optimize/plan` | deck body + `style?`, `bracket?` (2-5, default: the deck's own), `budget?` (USD, null = no limit), `keep?` (card names never to cut, whatever the reason), `lands?` (true = swap lands for lands only, at the deck's own bracket; `ladder` is empty) -> one plan (no network) |
| `POST /api/curve/optimize/prices` | deck body + `style?` -> fetches missing Scryfall prices for the deck and the best candidates. **User action only** (the "Load prices" button) -> `{ok, fetched, requests, asked, offline?, error?}` |

Plan answer: `{ok, estimated, style, goal{style,bracket,budget}, data{source,commanderKnown,sampleDecks,error?},
adds[card], cuts[card], swaps[{out,in}], cost{total,unknown,budget?,applied?,within?} (applied:false = no known price, so the budget chose nothing), cards, before{rings,bracket}, after{rings,bracket},
text (the upgraded list, my-decks .txt layout), ladder[{bracket,name,current,direction:"down"|"here"|"up",items[card],
cost,unknown,note}], prices{loaded,known,oldest,deckTotal}}`; `card = {name, action:"add"|"cut", does (one line), role,
effective, ring?, ringLabel?, gain? (ring points), price? (USD, absent = unknown), why, gameChanger, onPlan,
synergy?{with,lift,label,onPlan} (adds)}`.
- Candidates (OptimizerPool): Commander-legal (Forge's Commander format), inside the colour identity, not in the deck,
  seen in Forge's bundled deck data `res/deckgendecks/Commander.dat`. `with` = share of Forge's sample decks with this
  commander that run the card; `lift` = with minus the card's usual share across commanders that could run it.
  Labelled "Forge deck data", never EDHREC (EDHREC's Terms forbid automated queries: docs/NEXT-UP section 0.1).
- Picks (OptimizerPlan): bracket cuts (Dec 2026 rules: MLD below 5, Permanent Fast Mana Game Changers past the target's
  allowance, a piece of each two-card combo below 4, Game Changers past the allowance, a second extra-turn card below 4;
  a Game Changer land goes out for a basic land), the style cuts, then one add per missing point of each ring
  below the style's target, then on-plan cards to fill the room; adds = cuts, at most 10 swaps. Score = 0.5 with +
  0.3 lift + 0.2 on plan + 0.15 usual - 0.03 per effective mana above 3. Never past the bracket's Game Changer or
  fast-mana allowance, no MLD below Bracket 5, no extra turns / combo-completing cards below Bracket 4, never over a known-price budget. Game
  Changers and cards most decks with this commander run are never cut "to make room".
- Prices (OptimizerPrices): `POST https://api.scryfall.com/cards/collection`, 75 names a request, 550 ms apart,
  User-Agent `Proliferate-DeckLab/1.0 (...)` + Accept, back-off on 429; 24 h cache `optimizer-prices.json` next to
  records.json (memory only without a data folder); only card names are sent. Offline -> `{ok:false, offline:true}`.
  (R13: superseded in parts, see below: User-Agent, the `online` gate, `names`, buy links, the bulk-index fallback.)

### R13 online deck insights (OptimizerOnline / ScryfallBulk; R13 changes to OptimizerPool / OptimizerPlan / OptimizerPrices)
The Settings switch **"Online deck insights"** (`app.settings.onlineInsights`: absent/null = not asked yet, true, false;
mirrored by prefsync) is sent as `"online": true` with every insight request. Without it the server makes **no network
request at all** for deck insights (`OptimizerOnline.allowed`), and the page asks only with `online:false` (cached data).
The Deck Lab shows a one-time notice (Turn on / Not now) the first time a deck is open (common/insights.js).
User-Agent for Scryfall and Commander Spellbook: `Proliferate/<version> (free desktop Commander simulator; Deck Lab)`.

| Route | What it does |
|---|---|
| `POST /api/curve/optimize/insights` | deck body + `online` -> `{ok, online, hash, value{total,priced,unknown,at,stale,label,requests?,error?,offline?}, spellbook{ok, cached, stale?, off?, error?, bracketTag, bracketLabel, aboutBracket, flags[{name,flags}], combos[combo], almost[combo+missing], comboCount, almostCount, at}, ours{bracket,name,gameChangers,combos}, bulk{cards,cardsAt,tagged,tagsAt,refreshing,error?}, credits[{text,link}]}`; `combo = {id, cards[], produces[] (max 3), bracketTag?, bracketLabel?, popularity, link}` |
| `POST /api/curve/optimize/prices` | now refused without `online:true` (`{ok:false, off:true}`); optional `names[]` (max 150) prices only those (the plan's unpriced suggestions; the Optimize tab sends them automatically when the switch is on) |

- **Value**: with `online`, the deck's cards (commanders included, basic lands left out) are priced via Scryfall
  `/cards/collection` (same rules: 75 a request, 550 ms apart, 429 back-off, 24 h cache), usually 1-2 requests. Without:
  the newest cached price of any age, `label` "Prices from <date> (offline estimate)". The price cache now keeps
  Scryfall's `purchase_uris` (`buy`) and entries for 30 days (offline use).
- **Commander Spellbook**: `POST https://backend.commanderspellbook.com/estimate-bracket` and `/find-my-combos` with
  `{"commanders":[{card,quantity}],"main":[...]}` (names and counts only), once per deck version: cached 7 days by
  `hash` (SHA-256 of the sorted list, 16 hex) in `spellbook-cache.json` next to records.json (kept 5 weeks for offline),
  at least 1 s between requests, 429 -> wait `Retry-After` (<= 20 s) once, else a gentle error and the old answer.
  `bracketTag` R/S/P/O/C/E/B = Ruthless/Spicy/Powerful/Oddball/Core/Exhibition/Banned; `aboutBracket` is OUR reading
  (R,S 4; P 3; O,C 2; E 1); `aboutText` is what the page shows ("4 or 5" for R,S). `almost` = combos exactly one card away (most popular 12); `almostCount` = Spellbook's count.
- **Scryfall bulk** (ScryfallBulk): with `online`, a background refresh of `oracle_cards` (at most daily) and
  `oracle_tags` (at most weekly; one `api.scryfall.com/bulk-data` request, at most hourly retries, files from
  data.scryfall.io) into `scryfall-cards.json.gz` (name, oracle_id, edhrec_rank, game_changer, USD, purchase links; ~2 MB)
  and `scryfall-tags.json.gz` (Tagger tags reduced to 23 role tags with their child tags; ~1 MB). Offline: last copy.
  `OptimizerPrices.cached()` falls back to the bulk price when the index is under 7 days old, so upgrade candidates are
  priced without per-card calls.
- **Plan changes**: every card has `buy{tcgplayer?,cardkingdom?,cardmarket?}` (Scryfall's links as-is; the page's
  `buyLink(card, store)` in common/insights.js is the one place an affiliate tag could be added). `data` adds
  `identityDecks, tags, popularity`; `source` = "Forge deck data + 184 Forge precons". `synergy` = `{label ("Our
  estimate: ..."), fit 0-100, onPlan, with?, lift?, base?, n?}` (with/lift/base/n only when the commander has >= 5
  sample decks).
- **Synergy v2** (OptimizerPool): corpus = Forge `Commander.dat` + Forge's 184 Commander precons. `base` = share of
  decks of commanders with the SAME colour identity running the card, `(K_I + 30 usual) / (N_I + 30)`; `inc' = (k + 10
  base) / (n + 10)`; `lift = inc' - base`. Fit score (OptimizerPlan) = `0.40 conf corpus + (1 - 0.40 conf) (0.25 style
  + 0.15 text + 0.10 combo + 0.10 popularity) / 0.60`, conf 0 below 3 sample decks, 1 from 10; corpus = 0.6 inc' + 0.4
  min(1, 2.5 lift); style 1 on plan / 0.6 Tagger role tag fits the style; text = commander mechanic or creature type;
  combo = the one missing piece of a combo (Spellbook cache or the curated list); popularity = `1 - ln(edhrec_rank) /
  ln(max)` from the Scryfall bulk index (shown as "popular in Commander (rank N, via Scryfall)"), minus 0.03 per
  effective mana above 3. Never labelled EDHREC.

### R14 lab audit changes (docs/QA-R14/lab.md)
- Plan answer: optional `note` (no commander: no suggestions and an empty `ladder`; or "Still Bracket N after these swaps ..."
  when the goal is not reached, naming Game Changer lands the plan does not cut). Picks past the 10-swap limit are no
  longer left in `text` (the upgraded list keeps the deck size at every goal).
- Ladder "up" steps pair every add with a cut (the weakest off-plan card); when every other card is on plan the add has
  `cutYourself: true` and the step has `cutYourself: n` (the note asks the player to choose n cuts). Game Changer lands
  are only suggested when they are fast mana (Ancient Tomb).
- `bracket` / `budget` that are not numbers: `{ok:false, error:"bracket must be a number from 2 to 5"}` (or the budget
  message); NaN / Infinity budgets are refused.
- "Good stuff" Board wipes / Protection bands = precon quartiles from real-curve-baseline.json (wipes 2/3/4, protection
  0/1/2, p25 raised to 0.5).

### Deck tester routes (unchanged)
`GET /tester`, `POST /api/run`, `GET /api/status`, `GET /results/...` work as before (see `TesterServer.java` and
`tester.bat`). `/` still serves the tester page.

### R16 upnp: internet play without a relay (OnlineHost + Upnp, staged)
The Play with friends routes are documented in `docs/MULTIPLAYER.md` ("Host API"). Changes:
- `POST /api/online/host`: new optional `"internet": true|false` (default false). When true the friends' listener opens
  even with `"lan": false`, and the router is asked (in the background) to forward it.
- `POST /api/online/internet {"on": true|false}`: switch it in an open room; `on:true` when it is not `ready` or
  `opening` asks the router again (the screen's Try again). Answers the host view. `{ok:false,error}` without a room.
- `GET /api/online/lobby`: new `internet: {enabled, status: "off|opening|ready|refused|noRouter|shared|error", port,
  address?, invite?, link?, error?}`; seats may have `"via": "internet"`.
- Environment (tests only): `PROLIFERATE_UPNP_GATEWAY=http://127.0.0.1:<port>/<path>` uses that device description
  instead of SSDP (loopback URLs only; NAT-PMP then only asks that host).
