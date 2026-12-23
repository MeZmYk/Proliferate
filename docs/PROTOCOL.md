# Bridge protocol (live play)

How a client (the command-line `Client`, the tests, later the Quest app) plays a real Forge game.
Forge decides every rule; the client only ever picks from the options Forge offers.

## Transport
- **WebSocket** (for the Quest / other devices): `java bridge/Launcher.java live --seat1 ws --port 7777`
  listens on `ws://<PC's IP>:7777/` (all network interfaces, `--host 0.0.0.0` by default; use
  `--host 127.0.0.1` to allow only this PC). One JSON object per text frame.
  First message from the client: `{"type":"join","seat":1}` (or `{"type":"join"}` = first free seat).
  Server answers `{"type":"welcome","seat":1,"name":"You","token":"<secret>"}`. Keep the `token`.
  The game starts when every remote seat has joined.
- The same port also serves the desktop test window: a plain browser request for `http://<PC>:7777/window`
  (or `/`) gets `bridge/web/window.html`, a small client written against this protocol (good reference code).
- **stdin/stdout** (default for seat 1): one JSON object per line. Forge's own console output goes to stderr.
- Seats: `--seat1 stdio|ws|ai`, `--seat2 ai|ws|stdio` (default: you vs Forge AI). Both seats `ws` = two remote players.
- `{"concede":true}` concedes, also while another player is being asked: you are out before the next player gets priority (0.3.3). stdin closing (stdio seat) also concedes.
- **Reconnect (WebSocket):** a dropped connection does NOT concede. The game waits at that seat's open decision
  (other seats' messages for it are not queued). Connect again and send `{"type":"join","token":"<secret>"}`; the
  server answers `{"type":"welcome","seat":1,"name":"You","token":...,"rejoined":true,"state":{...}}` (`state` = the
  newest view this seat was sent) and then re-sends the open decision with the same `seq`, if there is one. Answer it
  as usual. A new connection with the token replaces the old one: the old connection first gets
  `{"type":"replaced","text":"This game was opened in another window."}` and is then closed (close code 4000,
  reason `replaced`). A client that receives `replaced` must NOT reconnect on its own (two windows would kick each
  other forever); show the text and offer "Play here instead", which joins again with the same token and takes the
  seat back (the other window then gets `replaced`). If the seat does not rejoin within the grace time
  (`--grace-seconds`, default 300 = 5 min; in the app: no limit alone against the AI, 3 minutes with friends), it concedes (we picked concede over "AI takes over": simpler, and the
  other players are never surprised by a different player). Who comes back later (0.3.3) gets no old question: `welcome` with a `state`
  that shows them as `eliminated` (without `state` in the moment before the game has made that board: it follows as an `update`), then once
  `{"type":"info","text":"You were away too long, so you're out of this game."}`. An answer to the old question is ignored.
  Who comes back after the end gets that seat's `gameOver` again, last, on every rejoin until the next game begins (0.3.3). From then
  until the next game's first board the `welcome` has no `state`.
  A seat that was joined once can only be retaken with
  its token, not with `"seat":1`.

## Messages from the bridge
| type | when | fields |
|---|---|---|
| `decision` | Forge needs this player to choose | `seq, kind, prompt, min, max, options[], ordered?, total?, lastError?, state, log[]` |
| `update` | something visible happened (turn, phase, spell cast/resolved, attackers, blockers, combat end, life) | `event, turn, state?, log[]` (`state` can be absent: see "Timing" below; `turn`: see "Updates") |
| `error` | the last reply wasn't valid, or Forge refused a click (e.g. a target over a "total mana value" limit); the same decision follows again | `seq?, error` |
| `autoDecided` | the bridge let Forge's AI answer a rare question it doesn't ask yet | `decision, detail` |
| `concede` | this player conceded (in a subgame: only that one, until `subgameOver`) | `text` |
| `subgameOver` | a subgame (Shahrazad) ended: the seat is back in the main game, also after losing or conceding the subgame. `state.subgame` (a number) is there only in a subgame's states | `text` |
| `replaced` | another connection joined this seat with the token; this connection is closed next (do not auto-reconnect) | `text` |
| `gameOver` | the end | `winner, draw, turns, eliminated[], survivors[], turnCapReached, cast, state` |
| `reveal` | Forge shows this player cards that need no answer (an opponent reveals, you look at a library) | `text, cards[], source?` |
| `ended` | the game was ended from outside (app stop / new game / quit); the socket closes next (code 4001) | `reason` |
| `notice` | smart stops: an opponent's spell/ability targets you or your things while the table is not stopping for you (see "Smart stops") | `text` |
| `noDecision` | answer to `{"type":"resend"}` when no decision is open for this seat (QA round 3) | `seq, text` |

`state` is what **this player may see**: their own hand; for the opponent only `handSize`; no library
contents for anyone (only `librarySize`); battlefield, graveyards, exile, stack and combat for both.
Cards have a stable `id` for the whole game (use it to track 3D models), plus `name`, and for creatures
`power`, `toughness`, `damage`, `summoningSick`, for planeswalkers `loyalty`, and `tapped`. Each player also has
`manaPool` (floating mana, e.g. `{"G":1}`; `{}` when empty) and `counters` (player counters, e.g. `{"Rad":2}`,
energy, experience...). Cards on the battlefield with counters have `counters` (e.g. `{"+1/+1":2}`).
Each player has `command` (cards in the command zone: a commander waiting to be cast, emblems) and
`commanderDamage` (combat damage this player took from each commander:
`[{"commander":"The Wise Mothman","id":230,"owner":"You","damage":5}]`; 21 from one commander loses the game).
In Commander games each player also has `commanders`:
`[{"id":230,"name":"The Wise Mothman","zone":"Battlefield","timesCast":2,"tax":4}]` (`tax` = the extra {N}
the next cast from the command zone costs); commander cards carry `"commander":true`.
0.3.3: `taxLife` beside `tax` when that tax is paid in life instead of mana (Liesa, Shroud of Dusk): the life the next cast costs, e.g.
`"tax":4,"taxLife":4`; then no extra mana is due. Absent for every other commander and before the first cast.
**Visual data (for the Quest client's table):** every visible card also has `types` (`["Artifact","Creature"]`),
`subtypes` (`["Elf","Druid"]`, `["Equipment"]`, `["Aura"]`), `supertypes` (only if any, e.g. `["Legendary"]`),
`colors` (`["G"]`, `[]` = colorless), `token: true` for tokens, and the printing: `set`, `collectorNumber`, `art`.
A creature card you can see that is not in play has `pt` (`"1/4"`, its power and toughness where it is now; fb-0160).
**Tokens (Round 8):** a token made from a token script has NO card printing: instead of `set`/`collectorNumber`/`art`
it carries `tokenSet` and `tokenNumber` (where Forge files the token art, e.g. Lorehold Command's Spirit = `STX` / `6`;
as a card printing `STX` #6 is the unrelated Wandering Archaic, so never look these up as a card), `imageKey`
(`t:rw_3_2_spirit|STX|6|1`, for `/pic?token=`), `tokenText` / `tokenPT` (the token as printed, for matching token art)
and always `text` (the engine's live rules text, `""` = vanilla). Clients show token art only when it matches the
token (Scryfall token set `t`+set, or a `t:token` search with the same name, colours, P/T and text), otherwise a plain
frame with the engine's name, type, P/T and text. A token that is a copy of a card keeps that card's printing.
Creatures in play have `basePower`/`baseToughness` next to `power`/`toughness` (show green when higher than base,
red when lower). Permanents with things attached have `attachments`
(`[{"id":140,"name":"Bonesplitter","kind":"Equipment"}]`, kind = Equipment/Aura/Fortification/Other); an attached
Equipment/Aura has `attachedTo` (card id) or `attachedToPlayer` (name). Lands and mana artifacts have `produces`
(`["U","G"]`; `C` = colorless) as Forge reports it; non-land, non-creature artifacts with a mana ability have
`"manaArtifact":true` (Sol Ring, Talismans). Each player has:
- `lands`: lands per mana color, e.g. `{"G":{"count":3,"tapped":1},"U":{"count":2,"tapped":0}}`. A land making two
  colors counts for both. Tapping only changes `tapped` (the effect dims, it never drops a tier).
- `firstLands`: the first land of each color that reached that player's battlefield this game (played, or put
  there by an effect or test setup), e.g. `{"G":{"id":134,"name":"Forest","set":"MDD","collectorNumber":"301","art":1,"turn":1}}`.
  It never changes for the rest of the game ("the first land sets the look"), even if that land leaves.

**Attackers in `combat`:** `attacking` / `attackingId` as below; `"attacking":"nothing"` without an id when the planeswalker or battle
it attacked is gone. 0.3.3: `defendingPlayer` (only when a battle is attacked: its protector, whose attack this is), `hitPower` (only
when it assigns something else than its power: Doran) and `hits` (only when an effect changes its damage to you: doublers, prevention):
`[[assigned, shown, sure], ...]`, one row for the full amount and, for a trampler, one for every smaller amount. `shown` = the damage
to show (the plain amount when it can't be told), `sure` = the least that can arrive; only `sure` may be called lethal.
`asUnblocked: true` (only then) = its controller may have it deal all its damage to what it attacks although it is blocked (Thorn
Elemental, Predatory Focus, Butcher Orgg): a block keeps none of it away. Not when a blocker with banding lets you divide its damage.
A player's `commanderDamageKills: true` = 21 combat damage from one commander is a loss for them: only in Commander. While
something keeps them from losing that way (Platinum Angel; not Platinum Emperion, not The Golden Throne) `commanderDamageNotSure: true`
is sent instead: it may be gone by the time the damage comes. `savedOnce: true` (you, during combat) = at 0 life something else happens
instead of losing (The Golden Throne, Exquisite Archangel), but it isn't "can't lose": it helps once, so a second hit can still kill you.

On your player, while you are attacked (0.3.3), so that nothing is called certainly lethal, only "may be lethal": `lethalDoubt: true` = a spell left
something behind that happens when creatures block (Battle Cry). `lethalDoubtFirst: true` = something may change between the first-strike and
the regular damage (Spiritualize on a double striker, a player who is knocked out and takes a Crusade or a stolen attacker along): it counts only when a creature with first or
double strike fights. The stop after blocks asks the same two questions (Lethal.java).

**Multiplayer (3-4 player Commander pods, free-for-all):** `players` lists every player in seat order, each with
`seat` (1..N). Only your own `hand` is shown; everyone else only has `handSize`. `turnOrder` lists the players
still in the game in turn order (e.g. `["You","Alice","Bob","Carol"]`). A player who lost has `"eliminated":true`
and `lostBecause` (Forge's reason: `LifeReachedZero`, `CommanderDamage`, `Poisoned`, `Milled`, `Conceded`...).
In `combat`, `attacking` is the defending player's name, or for a planeswalker/battle its card text plus `attackingId`.
An attacker in a band carries `"band":[ids]`, the ids of the band's other creatures (absent when it attacks on its own): blocking one
of them blocks the whole band, and the attacking player shares out the blockers' damage. Every player gets it.
`commanderDamage` lists every commander that hit this player, with its `owner`.

Example (real, from a test):
```json
{"you":"You","turn":1,"phase":"COMBAT_DECLARE_ATTACKERS","activePlayer":"You","priorityPlayer":"You",
 "players":[{"name":"You","life":20,"poison":0,"handSize":1,"librarySize":10,
             "hand":[{"id":121,"name":"Giant Growth"}],
             "battlefield":[{"id":132,"name":"Grizzly Bears","power":2,"toughness":2,"tapped":true},
                            {"id":134,"name":"Forest","tapped":false}],"graveyard":[],"exile":[]},
            {"name":"Opponent","life":20,"poison":0,"handSize":0,"librarySize":10,
             "battlefield":[{"id":147,"name":"Hill Giant","power":3,"toughness":3,"tapped":false}],"graveyard":[],"exile":[]}],
 "stack":[{"id":4,"text":"Shock (136) - Shock (136) deals 2 damage to Grizzly Bears (132).",
           "source":{"id":136,"name":"Shock"},"controller":"Opponent"}],
 "combat":[{"id":132,"name":"Grizzly Bears","attacking":"Opponent","blockedBy":[]}]}
```

## Replying to a decision
```json
{"seq":7,"choose":[2]}          // option ids; a single number is fine too: {"choose":2}
{"concede":true}
```
Choose between `min` and `max` ids. If `ordered` is true, the order of your ids matters (first = first);
when `min` = `max` = number of options, list every id in your order.
Any reply may also carry `"autoPass":[...]` (see below).

Three decision kinds take a different answer:
```json
{"seq":11,"amounts":{"0":3,"1":3}}   // assignDamage / divide: option id -> amount, must add up to "total"
{"seq":11,"choose":[2]}               // ...or press one of their buttons (e.g. "Auto")
{"seq":7,"number":3}                  // number with no options (open-ended, e.g. X): any whole number min..max
{"seq":9,"text":"Island"}             // text: free text (if "numeric":true, a whole number)
```

## Decision kinds (all real examples from the tests)
- `priority` in Commander: your commander in the command zone shows up as `Cast The Wise Mothman (You, #227)`
  with `"zone":"Command"`; the cost (with commander tax) is in the following `payMana` prompt
  (`Pay Mana Cost: {3}{U}{B}{G}`). When a commander would go to the graveyard or exile, you get a `confirm`
  asking whether it goes to the command zone instead.
- `priority`: `Pass`, `Pass until end of turn` (keeps passing unless something goes on the stack), then every
  land/spell/ability Forge says you can play right now, in any step, on any turn:
  `{"id":2,"label":"Cast Giant Growth (You, #121)","card":{...},"zone":"Hand","ability":"Target creature gets +3/+3 until end of turn."}`.
  `Activate Prodigal Pyromancer (You, #132): {T}: ...` for activated abilities (planeswalker loyalty abilities too:
  `Activate Chandra Nalaar (You, #133): +1: ...`).
  `Tap for mana: Forest (You, #133): {T}: Add {G}.` (`"mana":true`) adds the mana to your pool ("floating"); you get
  priority again and can use it while paying (`Use {G} from mana pool`).
  Spells Forge's affordability check (the same one Forge's own screen uses to highlight playable cards) says you
  can't pay for yet are still listed, with `"affordable":false` and a note in the label; choosing one just starts
  paying, and you can `Cancel`. Priority is only asked when at least one affordable spell/ability/land exists.
  Options that a "can't be cast / can't be activated" effect forbids right now (Rule of Law, an Oathbreaker's signature
  spell without the Oathbreaker on the battlefield) are not listed (R15).
  Alternative costs: a cast option paid another way carries `"altCost"` (Forge's name for it, e.g. `"Flashback"`,
  `"Emerge"`); one whose alternative cost comes from a static ability (Flare of Fortitude, the Force cycles, Commander
  free spells) carries `"altCost":"Alternative"` and `"altCostText"` (the cost, e.g. `"Sacrifice a nontoken white
  creature"`), and its label ends `- instead pay: <cost>` (R15).
- `payMana`: `Auto` (Forge pays for you), `Cancel`, or click one mana source at a time (`Forest (You, #134)`),
  or `Use {G} from mana pool`. Asked again until the cost is paid.
- `target`: valid targets (cards and/or players) plus `Cancel`. Spells with several targets ask once per target
  and show an `OK` option when you may stop (Rolling Thunder, Fireball in the tests).
  A target Forge refuses (wrong colour, can't be targeted...) leaves the question as it was: the same prompt comes
  back with `lastError` (Forge's reason, e.g. `Cannot target this card (...)`), and an `error` message says
  `Forge did not accept that target: <reason>` (R15).
  `"targeted":[{"card":12,"label":"Sol Ring (You, #12)"},{"player":"Alice","label":"Alice"}]` (0.3.3): what is chosen so far for
  the target step being asked now, in order; `[]` while nothing is, absent only from older servers. An option that is already
  chosen carries `"selected":true`: choosing it again takes it back. Players stay options after they are chosen, most cards
  don't, so show `targeted`, not only the marks. A re-sent question (reconnect, `resend`) carries both.
- `attack`: options like `Llanowar Elves (You, #122) attacks Opponent`; choose any number (0 = no attack).
  One option per (creature, defender) pair Forge allows, with a `defender` field. In a pod every opponent still in
  the game (and each of their planeswalkers) is a separate option, e.g.
  `The Wise Mothman (You, #417) attacks Bob` (`"defender":"Bob"`); pick one option per creature.
  Illegal combinations are refused by Forge: you get `lastError` and are asked again.
  A creature that must attack if able (goad, "attacks each combat if able") has `"mustAttack":true` on each of its
  options, plus (R18 attack) `"mustWhy"` (plain words: `"Goaded by Corvina"`, `"Attacks each combat if able"`,
  `"Must attack Bob if able"`, joined with `; `), `"mustBest"` (true where attacking that defender meets the most of its
  requirements, by Forge's own weights, with no attack cost) and `"attackCost":true` where attacking costs something
  (Ghostly Prison). A goaded creature has no option to attack its goader while another player can be attacked (Forge's
  rule), so a client's "all at X" must send it to one of its `mustBest` defenders instead. Identical tokens are separate
  options (one per token): choosing N of them attacks with exactly N (the same holds for `block`).
- `block`: options like `Runeclaw Bear (You, #133) blocks Hill Giant (Opponent, #147)` with `card` and `attacker` details.
  0.3.3: `hitBlocker` and `hitAttacker`, each `[assigned, shown, sure]` as in `hits` and only when it isn't simply the creature's power:
  what the attacker's full combat damage comes to when dealt to this blocker, and the blocker's when dealt to this attacker (doublers,
  protection, prevention).
- `select`: choose N cards/players at once (discard, sacrifice, ...): `"min":2,"max":2` for Mind Rot.
- `choose`: modes (`Boros Charm (#122): ... deals 4 damage ...`), "choose a card/player/color/type" effects, optional
  costs (`Kicker – {4}`), surveil (`Select cards to be put into the graveyard`, choose 0..2), "where in this list"
  questions (`At the start` / `After X`).
- `order`: put things in order (`ordered`, `min`=`max`=all): simultaneous triggers (`Soul Warden (#136): ...`),
  "put them back in any order" (Ponder: `first = Closest to top`), the cards staying on top after a surveil.
  Some order questions let you pick only some of the options (`min` < `max`); then send just those, in order.
- `convoke`: tap creatures/artifacts to help pay (Convoke, Improvise): click one at a time, then `OK`.
- `libraryBottom` + `libraryTop`: scry. First choose the cards for the bottom (0..all, in order); then, if more than
  one stays, order the ones on top (first = top card).
- `assignDamage`: an attacker blocked by several creatures, or a trampler, splits its combat damage. One option per
  blocker (and `Opponent (defending)` with trample), each with `"lethal":n` (damage that kills it, Forge's number),
  plus buttons `Auto` (Forge's split: lethal to each in order, the rest to the last) and sometimes
  `Assign another attacker's damage first`. Reply `{"amounts":{...}}` adding up to `total`, or a button. The rules are
  Forge's own damage screen's (`VAssignCombatDamage`): with trample the defender only gets damage once every
  blocker has lethal; the prompt says which rule applies. A wrong split gets an `error` and the same question.
- `divide`: divide an amount among chosen targets (Rolling Thunder X=3 among Raging Goblin and Opponent). Options
  carry `"min"` and `"max"` per target; reply `{"amounts":{...}}` adding up to `total`.
  Also the colours of a mana source clicked in a payment (0.3.4, Vivi Ornitier: options Blue and Red), asked before it is used:
  then there is a `castBack` Cancel option too (`{"choose":[id]}`), which leaves the source alone.
- `confirm`: yes/no questions, including play or draw (`Play` / `Draw`).
- `mulligan` (`Keep` / `Mulligan`), `mulliganBottom` (choose cards to put on the bottom).
- `number`: pick a number. Short ranges are options (`"0"`, `"1"`, ...); open-ended ones (X costs:
  `Choose X for Fireball`, `"min":0,"max":2147483647`) have no options: reply `{"number":n}`.
- `text`: type something (`initial` = suggested text, `numeric` = whole numbers only): reply `{"text":"..."}`.
- `input:<Name>`: any other Forge click prompt, listed generically (buttons + clickable cards).

Options that are buttons carry `"button":"ok"` or `"button":"cancel"`.

**Since 2026-12-10 (QA round 1):**
- **Identical cards are grouped** (`select` / `choose` / `order` options): cards with the same name outside the
  battlefield (library searches, hand, graveyard, exile) carry `"group":"g:Mountain"` and `"groupSize":12`. Any card of
  a group is an equally good pick, so a client may show the group as one tile ("Mountain x12") with a stepper and send
  the ids of as many members as the player wants. Options without `group` are unique. Battlefield cards are never
  grouped (tapped, counters, damage... make them different).
- **`select` limits are the real ones:** `max` is the card's number (Land Tax "up to 3" = `max:3`). A `Cancel` button
  option is chosen on its own and never counts towards `max`.
  `"pickMin"` (R15): the number of cards an OK needs when it is higher than `min` (an optional "discard two" offers
  `Cancel`, so `min` is 1 for Cancel alone, and `pickMin` is 2).
- **Mana amounts:** a `number` decision for an amount of mana (X of a spell, "amount of mana to pay") carries
  `"affordableMax":n` (largest value the player's untapped sources and pool can pay, Forge's estimate) and the
  number options above it carry `"affordable":false` (still choosable; the payment step may still find a way).
  R18 undo: the multikicker / replicate / squad count ("Choose Amount for Multikicker: {2}") carries it too: how many
  times the keyword cost can be paid on top of the spell's own cost (Forge's payability test, colours counted: Gigadrowse's
  replicate {U} with 3 Islands = 2). X's value is lowered the same way when only some sources may pay it (Crypt Rats:
  "Spend only black mana on X" counts only black sources). When X must equal something of the target ("artifact with mana
  value X"), the options are only the values that have a target (0.3.3); `{"number":n}` with one of them fits too. The stepper starts at `min` (0 kicks), as Forge's own screen does.
- **A way back while casting (R18 undo):** every question asked while you cast a spell or activate an ability from a
  priority question can take the whole cast back. Where Forge has no cancel of its own (multikicker / replicate / squad
  count, a conspire / casualty / offspring yes-no, the optional-costs list: kicker, entwine, gift, buyback; a charm's
  modes; delve; convoke) the bridge adds an option `{"label":"Cancel","button":"cancel","castBack":true,
  "backHint":"Cancels the spell: Everflowing Chalice goes back to your hand. Sources you tapped for it untap; mana from
  one that can't be undone (a sacrificed Treasure, a land that dealt you damage) stays in your mana pool."}` (always the
  last option; X's Cancel carries the same two fields). Choose it alone (`{"choose":[id]}`): the card goes back where it
  came from (hand, command zone, graveyard...), and the same priority is asked again. Forge's own Cancel at a target, an
  additional cost or the payment does the same and is unchanged. Sources whose mana ability can be reversed untap (lands,
  bounce and filter lands and what paid a filter's own cost, Signets); a source with a side effect does not (a sacrificed
  Treasure stays gone, pain-land / Talisman damage stays dealt, a removed counter stays removed) and its mana stays in
  the pool until the step ends. Since 0.2.4 (soak B5) a `payMana` Cancel option carries `"warning"` naming such sources
  once one was tapped for the payment (`paidWith` lists them with `"canUntap":false`).
  `"backWhy"` (string) on a `number` or mode question that has no way back says why in plain words ("Hill Giant is
  already resolving, so this choice can't be taken back."; a triggered ability; a spell cast by another effect).
- **Clean text:** prompts and labels no longer contain Forge's internal ids or markup: `Land Tax (38)` -> `Land Tax`,
  `Soul Warden (#136): ...` -> `Soul Warden: ...`, `{p:You}` -> `You`, `CARDNAME` -> the card's name, a doubled
  `Well of Lost Dreams Well of Lost Dreams - Pay Mana Cost: {1}` -> one name, type lines dropped from payment
  prompts. The `Name (Owner, #id)` labels of cards in play stay (options also carry the card's `id` in `card`).
- **Eliminated players are never asked:** once a player has lost (conceded, disconnected past the grace time, or
  knocked out in a pod) every question Forge still has for them gets its default answer at once; they keep getting
  `update` messages (with `"eliminated":true` on their player) so they can watch the rest of the game.
- **`attack`** carries `"stop"` (why the game asks). With smart stops on, pressing End turn during your own turn means
  "no attacks": the declare-attackers question is skipped.

**Since 2026-12-10 (QA round 2):**
- **`source` on decisions:** every decision except `priority`, `attack`, `block`, `mulligan` and `mulliganBottom` may
  carry `"source":{card}` (same card JSON as in `state`): the card the question is about, wherever Forge knows it. In
  order: the card Forge passed to the dialog (a `confirm` about a card, an `order`/`choose` "many" dialog's card, the
  card whose abilities `chooseAbility` lists), else the spell/ability of the open click prompt (`target`, `payMana`,
  `select`: the spell being cast or the ability being paid), else the one Forge's controller is working on (casting
  it, choosing its mode, a card, a number, yes/no, ordering cards it moves), else the spell/ability resolving on the
  stack. Example: Land Tax's trigger asks
  `{"kind":"confirm","prompt":"Use triggered ability? ...","source":{"id":38,"name":"Land Tax",...}}`. Absent when Forge
  gives no card (e.g. coin toss, trigger ordering). Old clients ignore it.
- **`abilityText` / `abilityTrigger` (R16 prompt, 2026-12-11):** a decision that carries `source` may also carry
  `"abilityText"`: what that spell / ability does, in its own words with the card's name, e.g. a Balefire Liege trigger's
  target question: `"abilityText":"Balefire Liege deals 3 damage to target player or planeswalker."` (Forge's `prompt`
  only says `"... Select target player or planeswalker"`). Taken from the ability's own text (a charm's chosen mode has
  its own: `"Boros Charm deals 4 damage to target player or planeswalker."`), else, for a triggered ability, the
  trigger's text without its "Whenever ..., " / "When ..., if ..., " condition (`"Destroy target creature an opponent
  controls."` for Ravenous Chupacabra), else the parent's / the spell's whole text; a permanent spell whose text is only
  its name (an Aura's target) gets its Oracle text without reminder text (`"Enchant creature. Enchanted creature gets
  +2/+0 and has trample. ..."`). An announced X is filled in (`"Jaya's Immolating Inferno deals 2 damage to each of up
  to three targets."`), unless the text defines X itself. At most 320 characters (cut with "…"). A triggered ability
  also carries `"abilityTrigger"`: the whole trigger text with its condition (`"Whenever you cast a red spell, Balefire
  Liege deals 3 damage to target player or planeswalker."`; for a tooltip). Both are absent when there is no text, the
  card is face down, or the asking player may not see the card. Sent on `target`, `select`, `choose`, `number`,
  `divide`, `payMana`, `confirm`... (wherever `source` is); clients choose where it helps (the web table: target
  questions, and windows whose prompt does not already say it; not mode lists). Old clients ignore it.
- **`sourceChoice` (R17 choices):** Forge's "choose a source" question (`kind:"choose"`; Deflecting Palm, Harm's Way,
  Circle of Protection) carries `"sourceChoice":true`. Each option carries `"rank"` (0 = attacking you or your
  planeswalker / blocking your creature, 1 = other attackers and blockers and opponents' stack items, 2 = other creatures
  and planeswalkers and your own stack items, 3 = the rest: lands, other permanents, the spell itself, the command zone)
  and may carry `"likely"` (a few words: `"attacking you"`). All options stay legal; the web table lets you click the
  likely ones on the board. Old clients ignore both.
- **Order items (R17 choices):** in an `"order"` question for replacement effects or triggers each option carries
  `"card"` (the card it comes from; for an effect object such as "Deflecting Palm's Effect", the card that made it),
  `"effect"` (its text without the card's name) and `"itemKind"` (`"replacement"` / `"trigger"`); labels are unchanged.
  The decision also carries `"autoOrder"`: option ids, first = applies / resolves first, the same for the same items
  every time and good for the choosing player (a damage increase before a full prevention that deals the damage back,
  else a full prevention first; of triggers, your life gain before draws and life loss; else by source card). The web table's Auto button sends it.
- **`about` on trigger order items (0.3.3, H-11):** `"about":[{"id":12,"name":"Grizzly Bears","under":"Alice"},...]` on an
  option of an `"order"` question for triggers: the cards that trigger puts onto the battlefield (the creature Luminous
  Broodmoth returns, the card a Fiend Hunter exiled, the creature itself for persist / undying) and `under`, the player each
  comes back under, exactly as in `players[].name` (absent when it can't be told yet). Triggers with the same text are NOT
  identical when the names or `under` in their `about` differ: a client must show them and never order or group such
  triggers by itself; the ids alone make no difference. The field is absent when nothing known comes back: cards that are
  sacrificed, destroyed, exiled or go to a hand, a token that died, a target or search still to be chosen, a card you may
  not know (exiled face down). An option without it is not compared.
- **`asksTarget` on trigger order items (fb-0097):** `true` when this trigger will ask you for a target as it goes on the stack, right
  after the order is sent. The one that resolves last goes on the stack first, so its target question comes first.
- **Reveals carry the cards:** Forge's "Looking at cards in Bob's hand" prompt is a `confirm` decision with
  `"reveal":true` and `"cards":[{card}...]` (the revealed cards, visible to you for the reveal). Its second button
  (Forge's "End Turn") is relabelled `"OK, and pass until end of turn"` with `"button":"pass"` (it is not a cancel).
  Forge's other reveal dialogs ("Alice reveals ...", looking at a library) need no answer and arrive as a message:
  `{"type":"reveal","text":"...","cards":[{card}...],"source":{card}?}`.
- **"You may cast that card" (R14):** an optional play / cast / put of one specific card (Chandra, Torch of Defiance's
  +1, cascade, discover, "exile the top card, you may cast it") is a `confirm` decision with `"important":true`,
  `"card":{card}` (the card itself: id, name, image fields, as in `state`), `"source":{card}` (the card whose effect
  asks) and `"offer":{"verb":"cast"|"play"|"put","name":"Lightning Bolt","zone":"Exile","free":false,"cost":"{R}",
  "ifNot":"If you don't, Chandra, Torch of Defiance deals 2 damage to each opponent."}` (`cost` absent when `free` or
  the card has no mana cost; `ifNot` absent when the card text says nothing). Options stay Forge's `Yes` (`button:"ok"`)
  / `No` (`button:"cancel"`). Clients must SHOW the card and never answer an `important` decision for the player (no
  remembered answer, no reveal auto-acknowledgement); such a decision never carries `"reveal":true`. A Forge `confirm`
  dialog about another card whose prompt asks "Do you want to play/cast/put ..." also gets `"important":true`.
- **`"defaultNo": true` (optional, R15) on a `confirm`:** Forge's own default answer is No; a client should focus No
  (the table makes the `button:"cancel"` option its Enter / Space button). Without it a plain Yes / No has no default.
- **Notices (R15 engine-leftovers)**, `{"type":"notice","text":...}`, shown as a toast: `This looks like a loop: the
  same question ("...") has come 25 times this step. To end it, answer No, Cancel or Keep next time; ...` (the same
  non-priority question asked 25 times in one step, then every 100 more; it is still the player's choice); `<card>:
  you have nothing to sacrifice for Offering, so the cast was taken back.` (Offering / Emerge with nothing chosen);
  `That chain of choices went too deep for the game engine (...), so it was stopped there. The game goes on.`
- **Pay-or-else, name a card, commander move, new targets, must block (R15 boards-c; client side R15 table-prompts2):**
  a `payMana` with `"unless":true` (another player's "unless that player pays": Rhystic Study, Mana Leak, ward; also
  `payFor`, `unlessCard`, `unlessText`) or `"optional":true` (your own "you may pay") is a choice: a client must never
  auto-pay it (the table shows the asking card, the cost and what happens if you don't, with no keyboard default; its
  `button:"cancel"` option is "Don't pay"). A `choose` with `"nameACard":true` (`searchable`: how many names) also takes
  `{"seq":N,"text":"<card name>"}`; an inexact name comes back as the same question listing up to 60 close names with a
  `lastError`. A `confirm` with `"commanderMove":true` (`from`, `ifNot`, `card`) is the command-zone question; with
  `"important":true` (it can still be cast from exile) no client rule may answer it. `why` (optional) = what put it there:
  `"was countered by Counterspell"`, `"was exiled by Swords to Plowshares"`, `"died to Murder"`, `"died"`. A `target` with `"retarget":true`
  (`currentTargets`) asks new targets for a copy or redirect: its `button:"cancel"` option KEEPS the current targets
  ("Keep the current target: Hill Giant"). `block` options may carry `"mustBlock":true`. State cards may carry `chosen`
  ({name/names, type, type2, colors, player, number, mode}) and `merged` (a mutated pile, top first).
- **Casting questions (0.3.3, all optional):** a `select` for a cost that needs a total carries `"goalKind"` (`manaValue`, `power`,
  `manaSymbols` with `goalColor`, or `types`), `"goal"` and, when more is wrong too, `"goalExact":true`; each card option has its
  `"value"` (for `types` instead `"types":["Creature",...]`; every type counts once). A mode or tier that surely can't be paid has
  `"affordable":false` with a `reason` (still choosable). An `offer` may carry `"costText"` (the whole cost in words when it is
  more than mana: "{2}{B}, Pay 8 life"; `cost` is its mana part) and `"noTarget":true` with `noTargetText` (casting it can't work now).
  A `retarget` question with a new target chosen has options with `"keepRest":true` ("Done: keep Hill Giant"). Priority
  options may carry `"grantedBy"` (the card that allows this payment). A `payMana` with `"assist":true` helps another player's spell.
  A search that does nothing when fewer cards are chosen than it wants carries `"allOrNothing":{"need":3}` with `"differentNames":true`
  (Signal the Clans) and `"oneByOne":true` (exactly two, asked one after another: Burning-Rune Demon); fewer is still a valid answer.
  A `target` question carries `"mustTarget"` (a sentence; the prompt has it too) while an opponent's Flagbearer has to be chosen;
  its options are then only the Flagbearers.
- **Stack items as targets (Counterspell):** options that are items on the stack carry `"stackId"` (the item's `id` in
  `state.stack`), `"stackItem":true`, `"card"` (the item's source card) and `"controller"`; a card option that is a
  spell on the stack carries `"stackId"` too. Instead of a `None` row such a question has a `"Cancel"` option with
  `"button":"cancel"`, and Forge's `[FINISH TARGETING]` is `"Done choosing targets"` with `"button":"ok"`.
  `state.stack` items also list what they target on the stack: `"targetStack":[stack ids]`.
- **Commander zone label:** `commanders[]` entries keep `zone` (Forge's name) and add `zoneLabel` for players:
  `"Command zone"`, `"Battlefield"`, `"Graveyard"`, `"Exile"`, `"Hand"`, `"Library"`, `"On the stack"`, or
  `"Out of the game"` once its owner has lost. A commander Forge reports in no zone is looked up again (a never-cast
  commander is `"zone":"Command"`).
  0.3.3: other players get only what was public. A commander that left a hand or library without being shown (drawn, manifested,
  cloaked) keeps the last `zone` / `zoneLabel` everybody knew (`"Hidden"`, `zone` null, when there is none), the face-down card has
  no `commander` / `colorIdentity`, and damage it deals isn't in `commanderDamage` until it is face up again. `id` (here and in
  `commanderDamage`) is only there while you can see the card: never for a library, or for another player's hand. One turned
  face down in plain sight stays known. One exiled from a hand or library keeps its old place until the spell or ability that did it
  has resolved: face up it is `"Exile"` then, face down it stays secret. A manifested one that leaves the battlefield is known.
  0.3.3: `name` is always the commander's printed name, here and in `commanderDamage`. What it is now is in `zoneLabel`:
  `"Battlefield, face down"`, `"Battlefield, as Grizzly Bears"` (a copy, a flipped or melded card), `"Battlefield (Anna's)"`
  (someone else controls it; `"(yours)"` for that player), `"Phased out"`. A commander inside a mutated pile is `"Battlefield"`.
- **Clean text, round 2:** stack item `text` drops Forge's ids (`Bite Down (208) - ...` -> `Bite Down - ...`);
  `[Player: You]`, `[Zone Changer: X]` tags are dropped; a type line before a line break is dropped from payment
  prompts and `Pay Mana Cost: (4)(W)(W)` becomes `Pay Mana Cost: {4}{W}{W}`.
- **Game-over counters (kept on the server):** `gameOver` has `durationMs` and
  `"playerStats":{"You":{"turns":22,"decisions":130,"autoPassed":444},"Alice":{"turns":21}}` (`turns` = turns that
  player began; `decisions` = decisions sent to a bridge seat, each `seq` once; `autoPassed` = priorities passed
  without asking). A client that reloaded or rejoined shows these instead of its own counts.
- **`ended`:** when a game is ended from outside (the app's `/api/game/stop`, a new game replacing it, quitting the
  app), each connected client gets `{"type":"ended","reason":"The game was ended from the app."}` and the socket is
  closed with code 4001 (reason `ended`). Do not reconnect after it; show "This game has ended".
  R22 gamestart: a game that stopped because of an error ends the same way, its `reason` saying why in words
  (GET /api/game/status then has `"status":"failed"`, `"error"` and `"errorText"`, the same words). Close code
  **4002** (reason = the words) means the bridge cannot send this game to this client at all (a message could not be
  encoded); do not reconnect after it either.

**One answer for many identical triggers** (fb-0137): a `confirm`, or a `payMana` with `"optional":true`, asked while a trigger
resolves with two or more others like it on the stack (same player, card name and text) also carries
`"sameOffer":{"source":"Mind's Eye","count":6,"options":[1]}`. `options` are the answers that may go to all of them (a payment can
only be turned down for all). Reply with one of those and `"same":true`: `{"seq":n,"choose":[1],"same":true}`. The server then answers the
others itself and sends `{"type":"loop","same":true,"running":true,"source":...,"mode":"count","done":n,"limit":count}`, the last one
with `"running":false` and a `reason` if it ended early. The table's Stop (as for a repeating loop) ends it. A client may ignore all of this.

**Since 2026-12-10 (QA round 3):**
- **`{"type":"resend"}` (client -> bridge, WebSocket):** "I have seen nothing for a while; send my open decision
  again." The bridge re-sends the decision that is waiting for this seat's answer, unchanged (same `seq`, same
  options; answer it as usual). With no decision open (an AI is playing, or the game is between questions) it answers
  `{"type":"noDecision","seq":<newest seq sent so far>,"text":"No decision is open for you right now; the game is running."}`.
  It never changes the game and may be sent at any time after `welcome` (a client watchdog sends it after ~15 s of
  silence while `/api/game/status` says `playing`). Only the connection that holds the seat may ask; any other gets an
  `error` (join again with the token). A second `{"type":"join"}` on the connection that already holds the seat is
  answered like a rejoin: `welcome` (with `rejoined` and `state`) followed by the open decision.
- **No decision is lost on a rejoin:** a (re)join now switches the seat to the new connection before the welcome and
  the open decision are sent, under the same lock the game uses to send decisions. (Before, a decision sent while a
  rejoin was half done went to the old, closing connection; the table then waited forever: QA3 N1.) Messages from a
  connection that no longer holds the seat (it was replaced) are refused with an `error` instead of answering the
  seat's decisions.
- **Stale replies are ignored:** a reply whose `seq` is not the open decision's `seq` (a double click, an answer that
  crossed a re-sent decision) no longer answers the open decision and no longer gets an `error`; the bridge keeps
  waiting. `{"concede":true}` always counts. Replies without `seq` work as before.
- **Server log:** the bridge writes every decision sent, every reply received, re-sends, joins and failed writes to
  stderr with the seat and `seq` (`[ws seat 1 04:49:48] -> decision seq=1 kind=confirm`,
  `[ws seat 1 04:49:51] <- reply seq=1 choose=[0]`). `-Dmtgar.wslog=false` turns it off.
- **Unaffordable options say why:** priority options with `"affordable":false` carry `"reason":"Not enough mana"`
  (R16: with how much is missing when Forge can tell, `"Not enough mana (needs 2 more)"`, or
  `"Not enough mana of the right colours"`; R19: a colour none of your untapped sources makes is named,
  `"Not enough mana (needs 2 more; no untapped source of yours makes red)"`). R19 rules: they also carry `"maybe"`:
  `true` when the player may still be able to pay (the colours are there and the mana value is within reach, so
  Forge's check may be too careful: the table's "?" marker), `false` when it clearly can't be paid now (no "?").
  "End my turn automatically" passes a main phase when every option is `maybe:false` (an X spell counts with X = 1).
- **Next draw (R19 rules):** your own player object carries `"nextDraw":{"id","name"}` while the top card of your
  library is known to you (a tutor put it there after its shuffle, Brainstorm put it back, a scry kept it); never in
  anyone else's view. After a search that shuffles and puts the card on top the seat also gets
  `{"type":"info","text":"Timely Ward is on top of your library: you'll draw it next turn"}` (a calm note: toast + log).
- **Why a card can't be played (R16 castable):** in your own player object, every `hand` card, `command` card and
  `commanders` entry you can't play right now carries `"cantCast":"<short reason>"` (absent = playable, or no reason
  known; older servers never send it). Worked out from Forge's own checks at each of your priorities (any step, your
  turn or not, whether or not you are asked); between priorities only the quick checks are sent. Reasons, in order:
  `Split second: nothing can be cast until that spell resolves`, `Legendary sorcery: you need a legendary creature or
  planeswalker` (or instant), `Sorcery speed: only in your main phase, with an empty stack` (`... only in your own main
  phase ...` on another player's turn), `Lands: only on your own turn`, `Lands: only in your main phase, with an empty
  stack`, `You already played a land this turn`, `It has no mana cost, so it can't be cast normally`, `<Card> stops you
  casting this right now` (Rule of Law, Silence...), `Only when its condition is met: "<the card's own sentence>"`,
  `You can't pay its additional cost: "<sentence>"`, `No legal targets`, `Not enough mana (needs N more)` (commander
  tax and cost changes included; Treasures and any-colour sources count; restricted mana such as a Powerstone's does
  not), `Not enough mana of the right colours`; last resort `Can't be cast right now`. The table shows it on hover and
  as a short toast when the card is clicked, also on opponents' turns and while waiting.
  A `payMana` decision carries `"canPay":true|false` (Forge's own "Auto" button is on only when its planner finds a
  way to pay the rest from your untapped sources and pool). With `"canPay":false` it also has
  `"reason":"Not enough mana: Forge finds no way to pay this with your untapped mana. Cancel takes it back."` and the
  `Cancel` option (when Forge allows one) has `"recommended":true`. 0.3.3: a reason that starts with `Not enough mana` is
  sure; the others leave paying by hand open: `Auto finds no way to pay this. Tap your sources by hand if you see one.`,
  `Only the spell's own target could pay this, so Auto leaves it alone. Tap it yourself if you want that.` (also `the
  ability's own target`, `<card> itself`, `<card> could pay this, and <spell> needs it for its own cost`),
  and `Auto would tap City of Brass: that takes 1 life, the cost still takes 3 life. At 4 life that could kill you. Tap your
  lands yourself, or Cancel.` (life still to be paid, and triggers that are waiting, count when Auto's own plan hurts).
  `Only City of Brass makes the {G} you need, and using it costs you 1 life, which could be lethal at 1 life.` stands only when every
  source of that colour takes your last life.
- **Clean text, round 3** (prompts, option labels, `ability`, stack `text`, `log` lines, reveal/notice/message texts):
  `[[Ashling]]` -> `Ashling`, `(Targeting: [[X]])` -> `(targeting X)`, `[Phase: X]` and similar tags dropped, a
  trailing creature type line dropped (`Deep-Sea Kraken - Creature 6/6` -> `Deep-Sea Kraken`), `1 card(s)` -> `1 card`,
  `2 card(s)` -> `2 cards`, Forge's third-person verbs after "You" fixed (`You loses 3 life` -> `You lose 3 life`,
  `You has kept` -> `You have kept`), `You activated Boros Charm - Choose a mode` -> `Boros Charm - Choose a mode`.
  `log` lines keep their `Tag: ` prefix but the tags read better: `Add To Stack` -> `Stack`, `Resolve Stack` ->
  `Resolved`, `Zone Change` -> `Moved` (`X was put into Graveyard from Battlefield` -> `X went from the battlefield to
  the graveyard`), `Information` -> `Info`, `Game Outcome` -> `Result`, `Replacement Effect` -> `Replaced`; `Mana:`
  and `Land:` stay. Option labels `Name (Owner, #id)` and every format the tests rely on are unchanged.
- **Smart stops on your own turn:** an opponent's trigger or spell on the stack during your turn stops you only if it
  targets you or your things, or hits everyone (mass effect, when that stop is on). Otherwise it passes
  (`stopOnEveryOpponentSpell` still stops for opponents' real spells on your turn, never for their triggers).

**Since 2026-12-10 (QA round 3, N4: backing out of a cast):**
- **`number` X of a spell being cast has a Cancel:** when Forge asks for X (or another announced amount such as
  multikicker times) while you cast a spell or activate an ability, the decision carries a last option
  `{"id":n,"label":"Cancel","button":"cancel"}`. Choosing it (`{"choose":[n]}`) is Forge's own "cancel" answer:
  the cast is taken back (Forge's rollback: the card returns to where it was cast from, mana already paid is
  refunded; X is asked before any payment, so nothing is tapped). Short ranges keep their number options first;
  an open-ended X (`"max":2147483647`) now has `options` = just that Cancel button, so a client should treat a
  `number` decision whose options are all buttons as open-ended and still reply `{"number":n}`. Without Cancel
  (Forge would not accept one): numbers asked while a spell resolves ("choose a number", life bids), a "mandatory"
  cost's amount, and every other `number`.
- **Mode choices (`choose`, "Choose a mode") have no Cancel:** Forge's contract allows none. Its own screen asks the
  required modes with a list that has no Cancel (`one` -> ListChooser with min 1), and an empty answer does not
  abort: `CharmEffect.makeChoices` returns true for spells and abilities, so the spell would be cast with no mode.
  Only the optional extra modes (beyond the minimum) end with Forge's `None` row ("stop choosing modes"). The cast
  can still be taken back at the next step that has a Cancel (`target`, `payMana`).

**Since 0.3.3 (fields on decisions):**
- `payMana`: `autoPaysLife` (`true`: Auto pays life for the cost itself, Phyrexian mana or K'rrik) with `autoLife` (how much, absent when
  it can't be told), and `autoSacrifices` (`true`: Auto may sacrifice, exile or discard something for a mana source without asking which;
  since 0.3.3 a plan known to do that isn't offered: another plan is used, or `canPay` is `false` and the
  `reason` says why and how: `Auto won't sacrifice another permanent for mana. To pay, click Ashnod's Altar yourself and choose what goes.`;
  also `discard a card`, `exile a card from your hand` and the like, and `To pay, tap your sources by hand, Ashnod's Altar among them,
  and choose what goes.` when it can't be clicked in this window, only in another source's).
  `autoPayText` says both in words. A client that presses Auto for the player must not do so when either is there.
  `autoPaysLife` is also there when tapping for Auto's plan costs you life or poison counters (City of Brass, Manabarbs, Mana
  Confluence): `autoHurts` is that life, and `autoPayText` says it (`"Auto-pay will tap: Forest ×3, and lose 3 life"`;
  "up to 3 life" when an effect in play may prevent or lower it: `autoHurts` is the most).
  And at 10 life or less (7 poison counters or more) when Auto's plan sacrifices a source and a card in play could hurt you for that: then
  `autoPayText` ends with one sentence, `". Mayhem Devil could deal damage to you when Treasure is sacrificed"`, without `autoHurts`.
- `order` (simultaneous triggers): `lifeOrder` when their life changes can make the order matter: `"lethal"` (a wrong order could kill
  you, or a player another trigger would save) or `"mixed"` (one costs you life, another gains you life). Don't order those for the player.
  `lifeOrderYou`: `true` when you are one of the players it could kill (absent otherwise, never without `lifeOrder`).
  0.3.3: with `"lifeOrder":"lethal"` EVERY option carries `life`, what that trigger does to life totals in plain words, by the players'
  names: `"life":"Alice loses 3, Bob gains life"`, or `"no life change"` when that is sure. `lifeNotSure` (`true`, else absent): the
  amount, the player or whether it happens can't be told, or something in play may change or answer it; `life` then says what is known
  (`"Alice loses life"`, `"Alice may lose 2"`) or `"life change not known"`. Two options are the same only when their texts and `life` are the
  same and neither has `lifeNotSure`. Without `"lifeOrder":"lethal"` neither field is there.
- `priority`: `repeatStop` (2 or more): how often the same opponent trigger has stopped you in a row (a drain loop), so a client can
  offer "Resolve all".
- `priority`: `reminder` (`true`, else absent): asked with something on the stack only to say what you could play now ("Mana is floating: you
  can still play Opt from exile", "You may play ..."). A combo's running repeat passes these (0.3.4, fb-0197). Clients may ignore it.

**Since 2026-12-10 (Round 10, table pack):**
- **Player status markers (`PlayerStatus.java`):** every player in `state.players` has `status`, an object with only the
  designations that apply right now (`{}` = none; all public information):
  `monarch: true`, `initiative: true`, `blessing: true` (the city's blessing), `enduringStory: true` (0.3.3: an enduring story, from a Storied card), `speed: 1-4` (Start your engines!) plus
  `maxSpeed: true` at 4, `ring: {"level":1-4,"tempted":n,"bearer":{"id":12,"name":"Frodo"}}` (`level` = min(4, times the
  Ring tempted you); `bearer` only while the ring-bearer is on the battlefield), `dungeon: {"name":"Undercity","room":"Forge"}`
  (the dungeon card in the command zone and its current room), `dungeonsCompleted: n`, and the player counters `energy`,
  `experience`, `rad`, `tickets` (also still in `counters`; `poison` stays the top-level `poison`). Game-wide:
  `state.dayNight` = `"day"` | `"night"` (absent until a day/night card starts it), `state.monarch` and `state.initiative`
  = that player's name (absent when nobody). Forge sources: `Game.getMonarch()`, `getHasInitiative()`, `getDayTime()`,
  `Player.getSpeed()`, `getNumRingTemptedYou()`, `getRingBearer()`, `hasBlessing()`, `getCompletedDungeons()`, `Card.getCurrentRoom()`.
- **Undo for misclicks (`UndoSupport.java`, Forge's `forge.game.undo.UndoManager`):** every `priority` decision has
  `undo`: `{"can":true,"label":"Tap Forest for mana","steps":2}` (`label` = what one undo takes back: `Tap X for mana`,
  `Play X`, `Cast X`, `Activate X`; `steps` = how many undos in a row are possible) or `{"can":false,"why":"..."}` (a
  sentence for a tooltip). Reply `{"seq":n,"undo":true}` instead of `choose` to take it back: the server restores Forge's
  checkpoint from just before that action (everything it did is undone: tapped lands untap, mana leaves the pool, a
  played land or a cast spell returns to your hand with its costs refunded), sends
  `{"type":"update","event":"Undo","undone":"Cast Grizzly Bears","state":...,"log":[]}` and asks the same priority again
  (it is always asked, whatever the smart stops say). The other seats get `{"type":"update","event":"TakenBack","state":...}`:
  the same restored game as they see it, without what was undone (it can be a face-down card). An undo reply while `can` is false gets an `error`
  ("Can't undo now: ...") and the same decision. Forge takes a checkpoint right before each priority question it asks
  you; undo goes back one question. The history is cleared (no undo past it) when: a new step or turn begins, a card is
  drawn or milled, anything random happens (shuffle, coin flip, die roll), you see hidden cards (scry, surveil, reveal,
  a card leaving a library), another player gets priority or acts, or something on the stack resolves. So an undo never
  takes back anything another player has seen you do or anything you learned. Turning a card face up isn't taken back either while
  another person is in the game or watches it; against AIs alone it is. A cast you cancelled yourself (Cancel while
  targeting or paying) is skipped by Undo (it changed nothing). While a spell is being cast (`target`, `number` X,
  `payMana`, `chooseAbility`, `convoke` with a Cancel option) the client's Undo is that Cancel (Forge's rollback). The
  server switch `-Dmtgar.undo=false` turns undo off (no checkpoints are taken). Old clients ignore `undo`.
- **Auto-pay preview (`AutoPay.java`):** a `payMana` decision whose cost Forge can pay (`"canPay":true`) carries
  `plannedTaps`: `[{"id":134,"name":"Forest"},{"id":140,"name":"Command Tower"}]` (the sources Forge's Auto button would
  tap, from the same planner the button runs, `ComputerUtilMana.getManaSourcesToPayCost`, as Forge's own screen shows it)
  and `autoPayText`: `"Auto-pay will tap: Forest, Command Tower"` (repeated names as `Forest ×2`). Choosing `Auto` taps
  exactly these; tapping a source by hand changes the plan, and the next `payMana` decision carries the new one.
  Since 0.2.4 (soak B4/B6): once something was paid by hand, `canPay` is re-checked exactly for what is still owed (no
  Auto when nothing can pay it; an Auto that paid nothing is not offered again for that payment), and a source or a
  "Use {X} from mana pool" option whose mana can't pay anything still owed carries `"useless":true` and a `"hint"`.
- **Choose a pile (`Piles.java`):** Forge's pile question (Fact or Fiction, Steam Augury...) used to arrive as one list
  of fake pile header rows plus cards. Now it is a `choose` decision with exactly two options, one per pile:
  `{"id":0,"label":"Pile 1 (1 card): Opt","pile":1,"cards":[{card}...]}`, plus
  `"piles":[{"pile":1,"option":0,"count":1,"cards":[...]},{"pile":2,"option":1,"count":4,"cards":[...],"hidden":n?}]`
  (`hidden` = cards Forge keeps face down for you). Reply with the option of the pile you take.

**Since 2026-12-10 (Round 10, Practice (goldfish) and sandbox tools; `SandboxSupport.java`):**
- **Practice game:** `/api/game/start` with `"practice":true` (APP-API.md) seats one dummy instead of AI rivals: deck
  "Practice dummy" (only Wastes, no commander), 999 life, no maximum hand size; it never casts, plays a land, attacks or
  blocks and always keeps its hand. Everything else is the normal table (Forge's rules, stops, undo, auto-pay preview).
  In a practice game you are also stopped at your own first main phase every turn (stop reason
  `"Practice: your main phase"`), even with nothing to cast, unless End turn / Resolve all is running.
- **`state.practice`** (practice games only; absent otherwise):
  `{"dummy":"Dummy","you":"You","turn":5,"damageThisTurn":2,"damageTotal":18,"perTurn":[{"turn":1,"damage":0,"lands":1,"mana":1},...],
  "commanderCast":3,"dummyLife":981,"actions":4,"peek":false,"libraryTop":{card}?}`. `turn` = your turns begun; damage =
  life the dummy lost (damage or life loss; a sandbox "set life" is not counted), filed under your latest turn; `lands` =
  lands you played that turn; `mana` = mana you paid for spells and abilities (Forge's count; a spell's mana value when
  Forge has none); `commanderCast` = your turn number when you first cast your commander; `libraryTop` (your library's top
  card, from the card database) only while peek is on.
- **Sandbox tools (client -> bridge):** `{"type":"sandbox","op":...}` at any time; applied on Forge's game thread while a
  `priority` decision is open (else refused). Ops: `addCard {name, zone: hand|battlefield|graveyard|exile|library, player?, count?, sick?}`
  (name: exact or a close typo; battlefield = put onto it, not cast, not summoning sick unless `sick`; Auras and
  non-permanents are refused), `draw {count, player?}`, `setLife {player, life}`, `untapAll {player?}`,
  `addMana {color: W|U|B|R|G|C, amount?}` (your pool), `extraTurn`, `skipDummyTurn` (with one dummy the same as an extra
  turn), `mulligan {count}` (your hand into your library, shuffle, draw count), `peek {on?}`, `reset`. `player` = a player
  name, `"You"` (default) or `"Dummy"`. Answer: `{"type":"sandbox","ok":true,"op":"draw","text":"You drew 2 cards"}`, then
  the same priority is asked again (new `seq`) with the new board; or `{"type":"sandbox","ok":false,"op":...,"error":"..."}`
  and the open decision stays as it was. Each tool writes `Info: [Sandbox] <text>` to the game log and is an undo barrier.
  In a normal game every sandbox message gets `ok:false` ("only available in Practice (goldfish) games").
- **Reset:** `reset` ends the game as a draw; `gameOver` then has `"practiceReset":true` (and `"practice"`, the finished
  session's `state.practice`) and the next practice game (same deck, new shuffle) starts at once on the same connection,
  without `waiting`. Every practice `gameOver` has `"practiceGame":true` and `"practice"`. Practice games are never filed
  in the win-loss records.

## Auto-pass ("phase stops")
To keep play fluid, a player is **not asked for priority** in these steps while the stack is empty:
`UNTAP, UPKEEP, DRAW, COMBAT_BEGIN, COMBAT_FIRST_STRIKE_DAMAGE, COMBAT_DAMAGE, COMBAT_END, CLEANUP`.
They are still asked in both main phases, declare attackers/blockers and end step (both players' turns),
and **always** when something is on the stack. Also, priority is never asked when nothing is playable.
Change it with `"autoPass":["UPKEEP"]` in any reply, or `"autoPass":[]` to be asked everywhere.

## Smart stops (used by the /play client)
Any reply may carry `"smartStops":{...}`. With `"enabled":true` the fixed phase stops above are replaced by
"does this matter to me?" stops (`bridge/src/mtgar/bridge/SmartStops.java`); off by default.
Fields (all optional): `enabled`, `myStops` / `theirStops` (extra PhaseType names), `stopWhenTargeted`,
`stopWhenAttacked`, `stopOnMassEffects`, `stopBeforeMyTurn` (end step of the player before you),
`stopOnEveryOpponentSpell`, `endTurnInterrupts`, `oppPace` (Round 8: `fast`/`normal`/`relaxed`/`off` or a number, see
below), `aiPaceMs` (older clients: 0 turns opponent pacing off, anything else = Normal),
one-shot flags `hold` (stop at your next priority, even for your own spell), `endTurn` (pass until your
next turn) and `resolveAll` (pass until the stack is empty; still stops if an opponent's item targets you), and
`yieldTo` (card names whose spells/abilities always resolve without a stop unless they target you). A smart-stop `priority` decision lists every playable option (with `affordable:false`, `kindOf`
spell/land/ability/mana and `cost`), a `Pass` option with `"button":"pass"`, plus `stop` (why it stopped),
`smartStops` (current settings) and `autoPassed` (priorities passed without asking so far).
R15 (table-polish): over the game WebSocket a client may also send `{"type":"settings","smartStops":{...}}` at any time,
with or without an open decision. It is applied at once (so a setting changed during the opponents' turns, such as
`autoEndTurn` or `oppPace`, already counts for the turn in progress) and is never taken as an answer; `endTurn` is
ignored there (a one-shot flag belongs in a reply). No reply is sent.

**Playing from other zones (R11).** Priority options also cover cards Forge lets you play right now from exile, a
graveyard or the top of a library (Jeska's Will, Light Up the Stage, foretell, flashback, escape, Future Sight, Courser of
Kruphix, Bolas's Citadel, Gonti's exiled card in another player's exile...): the same scan Forge's own AI uses
(`ComputerUtilAbility.getAvailableCards`: your hand and graveyard, every exile, every library's top card; other players'
graveyards and library tops only count with a MayPlay permission). Their label ends with ` from <where>`
(`Cast Shock (You, #121) from exile`, `Cast Think Twice (You, #129) from your graveyard`, `Play Forest (You, #121) from the
top of your library`, `Cast (Opponent, #135) from Opponent's exile`) and they carry `zone` plus a `playFrom` object:

```json
"playFrom": {"zone":"Exile","owner":"You","mine":true,"where":"exile","how":"May play","untilKind":"turn","until":"This turn"}
```

- `zone`: `Exile`, `Graveyard` or `Library`; `owner` / `mine`: whose card it is; `where`: words for the label
  (`exile`, `your graveyard`, `Opponent's exile`, `the top of your library`); `top`: true for a library's top card.
- `how` (when known): `May play` (a MayPlay effect), or Forge's alternative cost: `Flashback`, `Escape`, `Foretell`, `Plot`,
  `Harmonize`, `Disturb`, `Madness`, ...
- `untilKind`: `turn` (this turn), `nextTurn` (until (the end of) your next turn) or `lasting` (flashback, "for as long as it
  remains exiled"); `until`: the same in words (`This turn`, `Until end of your next turn`), absent for `lasting`.
- `cost` (on every option but Pass, since 0.3.3 also with smart stops off) is the cost to play it from there, e.g. `{2}{U}` for Think Twice's flashback. `{0}` only when that is the whole cost.
- `costNow` (0.3.3, any option; optional): the mana it costs now with every reduction, increase and commander tax, only
  when that differs from the mana in `cost`: `"cost":"{3}{U}","costNow":"{3}"`, `"{0}"` for nothing. Mana only (other costs stay in
  `cost`), never add the tax to it. Absent when equal or not certain: a change that depends on targets or modes, a reduction that
  may come off the X or that depends on how much you sacrifice or exile for it (Torgaar), emerge, offering, harmonize, waterbend,
  convoke, improvise, delve and assist. Extras chosen while casting (kicker, bargain...) are not included.

Smart stops treat these like any other play (they count as "something to do"), and two extra moments stop instead of
passing while the stack is empty, unless End turn / Resolve all is running: mana is floating and such a card is
affordable (`stop`: `Mana is floating: you can still play Shock from exile`), and your own end step while an affordable
"this turn" / "next turn" card would expire (`Last chance: Lightning Bolt (from exile) can only be played this turn`).
The table shows these cards in a "Playable now" tray beside the hand (fixture `priority-playzone`).

**Permissions to play from other zones, castable now or not (R15 final-table).** The viewer's own player object in
every state has `mayPlay`: every card they may play right now or later by an effect's permission (Forge's MayPlay: Jeska's
Will, Light Up the Stage, Chandra's +1, Expressive Iteration, Outpost Siege, Prosper, Gonti, Future Sight...) in exile, a
graveyard or on top of a library, until the permission ends, whether or not it can be cast at this moment (an instant with
nothing to target, a sorcery during another player's turn, no mana): `[{"card":{...},"playFrom":{...same shape, "how":"May
play"},"flash":true?}]` (`[]` when none; `flash` = the permission lets you cast it any time you could cast an instant).
Keyword ways (flashback, escape, foretell, plot...) are not in it: they are offered at priority when castable, as before.
The table's "Playable now" tray lists these too; one not offered at this priority is dimmed with the reason on hover.

**Never passed unseen (R15 final-table).** The first priority after cards became playable from exile for you is always
asked, even with nothing affordable ("End my turn automatically", End turn, any smart stop): its `stop` names them when
nothing else stopped it (`You may play Counterspell and Island from exile until the end of your next turn`), and the game
log gets `Info: You exiled Counterspell and Island: you may play them until the end of your next turn` ("this turn",
"until your next turn", or nothing for a lasting permission; a face-down card is "a face-down card"; another seat's name
for its own cards). Later priorities treat those cards like cards in hand (auto-advance only skips what can't be played).
Stack items also carry `spell`, `targetCards` (card ids) and `targetPlayers` (names).
The server also serves `/play` (the client, `bridge/web/play/`) and `/pic?set=&name=&art=` (card images
already in Forge's or NeoForge's cache; 204 No Content if none, since 2026-12-10, so the browser console stays quiet). `--deckN` accepts text deck lists (e.g. `my-decks/*.txt`).

**`notice` (the one description of this message):** when an opponent's spell or ability targets you or your
permanents/spells but the table is not stopping for you (you can't respond, or End turn / Resolve all is running), the
server sends `{"type":"notice","text":"Alice's Murder targets your Firesong and Sunspeaker"}`, once per stack item. No
reply is expected; clients show it (toast, log, "what happened" feed).

**AI pace (Round 6, 2026-12-10; superseded by Opponent pacing, Round 8, below; `animSpeed` still applies):** the `aiPaceMs` pause now happens only after an opponent casts a **spell** (not
after triggers or activated abilities), at most 1.5 s in total per turn (`-Dmtgar.paceCapMs`), and not at all while
this seat is out of the game, End turn or Resolve all is running, the card is in `yieldTo`, or the client says its
animations are Instant. To say so, any reply (or its `smartStops` object) may carry the optional `"animSpeed":0`
(0 = Instant, any other number = animated; servers before Round 6 ignore it, so it is safe to always send).

**Opponent pacing (Round 8, replaces the Round 6 AI pace; Round 9 times):** the AI still decides at full speed, but
each visible action by ANOTHER player is held on screen (Normal pace, ms; constants `Decider.PACE_*`): land 700; spell
cast 1800 (creature spell 1500); spell or ability with targets 2800 (the target arrow is on screen during the pause);
activated ability without targets 1500; trigger put on the stack 1300; each resolution 1000, or 600 when its targets were
already shown with their arrow (R19 pause, was 1500; sent after the effect, so the exile / destroy / new permanent is
visible; no beat before it, and nothing waits after your OWN spells and abilities resolve); attackers 3000 (+350 per attacker past the first, max 5000); blockers
2500 (only if something blocks, also when the AI blocks your attack); combat damage 1800 (once per damage step; on your
own turn only when an opponent blocked); plus a 400 beat between two consecutive actions of different kinds (not before a
resolution). Times
`oppPace` (Fast 0.5, Normal 1, Relaxed 1.6; default Normal), at most 40 s per turn x the factor (`-Dmtgar.paceCapMs`,
default 40000). The update is sent first (held-back updates flushed, so the action is on screen), then the pause is
owed and paid when the game goes on without asking this seat (its next automatic pass, the next paced action, a new
step or turn); a decision for this seat drops it, so a question is never delayed. None with smart stops off,
`"animSpeed":0`, Resolve all, End turn pressed during the current turn, a `yieldTo` card, mulligans/turn 0 or a
disconnected seat; 0.3x while this seat is out of the game and watching. (Round 8 times were land 350, cast 900/1300,
trigger 500, resolution 700, attackers 1600-2500, blockers 1200, damage 900, Fast 0.4, cap 12 s.)

**`autoPassed` (optional, Round 6):** with smart stops on, when the table passes priority for this seat without asking,
the server sends `{"type":"autoPassed","reason":"Nothing you can do","turn":12,"phase":"MAIN1","count":37}` (`reason` =
the same text a stop would show in `stop`; `count` = priorities auto-passed so far, as in the decision's `autoPassed`).
Only when reason, turn or step changed since the last one; no `state`; no reply expected. Clients may log it (e.g.
"Passed: Nothing you can do") or ignore it: clients that don't know the type ignore it.

**"End my turn automatically when I have nothing to play" (R14):** smart-stops setting `"autoEndTurn"` (default `true`;
send `"smartStops":{"autoEndTurn":false}` to turn it off; echoed in the decision's `smartStops`). On your own turn, with
an empty stack, no mana floating and nothing Forge lists as affordable (no land drop left, no spell or non-mana
ability you can pay for from any zone, no convoke/delve/improvise spell), the default main-phase stops pass. Attacks
are still asked (`attack` decision), and holds, undo, Practice stops, stack items, extra steps you ticked other than
main phases, and every real decision still stop. Once a turn the server sends
`{"type":"autoPassed","reason":"Nothing to play: turn passed","idle":true,"turn":3,"phase":"MAIN1","count":12}`;
clients show it as a short calm caption. (`"Nothing to play: on to attacks"` arrives as a plain `autoPassed`.)

Mass effects no longer cancel End turn (only being targeted or attacked does); "affects everyone" now means this item's
own text has a board-wide verb (destroy/exile/return all, damage to each creature, each player sacrifices/discards, all
creatures get -N).

## Updates
`update.event` is one of `TurnBegan, TurnPhase, SpellAbilityCast, SpellResolved, AttackersDeclared,
BlockersDeclared, CombatEnded, PlayerLivesChanged, GameOutcome, PlayerEliminated, LandPlayed, DamageDealt,
CreatureDied, TokenCreated, Undo` (Undo: Round 10, `undone` = what was taken back). Events the client animates carry details (all public information; real examples):

**`turn` on every update (R15 final-table):** the turn number the event happened in (`"turn":9`). An update can arrive
without a state, or with a later one (one state per batch: the batch's last state may already be the next turn's), so a
client files the update's own event (life chart, damage recap) by `turn`, not by the state's turn. Its `log` lines can
still straddle a turn change: the engine's own line `Turn: Turn 10 (Ashling)` marks where the new turn begins, so lines
before it belong to the turn before (the table files log lines by those lines, `table.js` addLog).
| event | extra fields |
|---|---|
| `AttackersDeclared` | `"attacks":[{"attacker":139,"name":"Grizzly Bears","defender":"Opponent"}]` (+`defenderId` for a planeswalker/battle) |
| `DamageDealt` | `"source":139,"sourceName":"Grizzly Bears","target":"Opponent","amount":4,"combat":true` (a creature target has `targetId`/`targetName` instead of `target`) |
| `CreatureDied` | `"card":153,"name":"Hill Giant","owner":"Opponent","token":false` (battlefield -> graveyard) |
| `LandPlayed` | `"card":121,"name":"Forest","player":"You"` |
| `SpellAbilityCast` | `"card":122,"name":"Sprout","player":"You","spell":true` (`spell:false` = activated/triggered ability) |
| `TokenCreated` | `"card":157,"name":"Saproling Token","controller":"You"` |
| `PlayerEliminated` | `"player":"Carol","reason":"LifeReachedZero"` |
| `PlanarDie` (R10 formats) | `"result":"Chaos"\|"Planeswalk"\|"Blank","player":"You"` (the planar die was rolled) |
| `Planeswalk` (R10 formats) | `"card":120,"name":"The Maelstrom"` (a plane or phenomenon became the current plane) |
| `SchemeSetInMotion` (R10 formats) | `"card":110,"name":"A Reckoning Approaches","player":"You","ongoing":false` |
`combat` on creature damage = dealt during a combat damage step by a creature in the combat (Forge doesn't flag it).

**R10 formats: `state.variant`** (only in Brawl, Oathbreaker, Planechase, Archenemy and Team battle games; bridge
`Formats.addView`): `format` (`"brawl"`, `"oathbreaker"`, `"commander"`, `"constructed"`); Planechase: `planechase:true`,
`planes` (card objects of the current plane(s)), `planarController` (the player who controls the plane now, i.e.
the active player; R15: it used to be the owner), `dieRollsThisTurn` / `dieCost` (the next roll costs
`{dieCost}`), `canRollNow` (it is your turn), `planarDeckSizes`, `lastRoll` `{result,player,turn}`, `lastPlaneswalk`;
Archenemy: `archenemyGame:true`, `archenemy`, `ongoingSchemes`, `schemesInMotion` (cards), `schemeDeckSize`, `lastScheme`
`{id,name,player,turn,ongoing,card}`; Team battle / Archenemy: `teams` `[{team,players,yours?,life?,poison?,out?}]`
(`life`/`poison` once per team when `sharedLife:true`, Two-Headed Giant) and `allies` (your teammates). Planes and
schemes are not in a player's `command` list (that list feeds the commander boxes). The planar die is Forge's own
"Planar Dice" special action: a priority option `"Roll the planar die (free)"`, or `"Roll the planar die ({1})"` for the next
roll of the turn, with `card.name` "Planar Dice" (0.3.3; know it by that name, not by its label; only your own is offered). In Oathbreaker each entry of
`commanders` has `role` ("Oathbreaker" / "Signature spell") and, for the signature spell, `roleNote` (its casting rule).
The game over message adds `format`, `formatLabel`, `winners` (a team wins together), `startingLife`, and
`planarRolls` / `schemesSetInMotion` / `teams` / `attackers` for those variants.
`PlayerEliminated` is sent once per player who loses while the game goes on:
`{"type":"update","event":"PlayerEliminated","player":"Carol","reason":"LifeReachedZero","state":...,"log":[...]}`. `log` has the new lines of Forge's game log
since the last message (e.g. `"Land: You played Forest (121)"`, `"Add To Stack: You cast Llanowar Elves"`).

**Timing (Round 6, 2026-12-10):** every visible event still produces its own `update` (same fields, same order, each with
`state` and `log`), but during a burst of events the server builds the view at most once per 80 ms and sends the held
updates together, all carrying that newest `state`. So an update's `state` can be a few ms newer than its event (use the
event's own fields, e.g. `card`/`name`, for what happened). Held updates always go out before the next `decision`, any
other message to the seat, an AI-pace pause, a knock-out and game end. `-Dmtgar.coalesceMs=0` restores one view per event.

**One state per batch (R15 wire, 2026-12-11):** of the updates sent together, only the LAST one of each unbroken run of
updates carries `state` (the same view all of them used to repeat); the ones before it have their `event`, details and
`log` but no `state`. An update without `state` is ALWAYS followed at once by more updates, the last of which has the
state; a message of another type (`autoPassed`, `notice`, ...) ends a run, so the update just before it has the state.
Clients: when an update has no `state`, keep the board you have and show its event with the next update's state (the
table queues it for one frame, at most 250 ms; `window.html` and the old `/play` client simply skip the missing state).
A `decision` always carries `state`; `welcome` (rejoin) carries the newest state sent. `-Dmtgar.oneStatePerBatch=false`
restores a state on every update. Measured (`docs/QA-R14/review-wire.md`): a 26-turn 4-player Commander game 12.4 ->
8.4 MB, a 300-token Kiki-Jiki loop 459 -> 271 MB, one combat on a 900-permanent board 208 -> 13 MB.

**Compression (R15 wire):** the game WebSocket and the friends' home-network listener (OnlineHost) accept the standard
WebSocket extension `permessage-deflate` (RFC 7692). Browsers ask for it on their own and inflate transparently; game
JSON shrinks about 8-20x on the wire. A client that does not ask for it (the JDK `java.net.http` WebSocket, simple test
clients) gets plain frames as before. Messages a client sends compressed are limited AFTER inflating (game socket 4 MB,
friends' listener 64 KB); over that the connection is closed with code 1009. `-Dmtgar.wsDeflate=false` turns it off.
The relay path (tools/relay) is not compressed. A message that would be over the relay's 2 MB frame limit reaches an
online friend without its `state` and with `"stateOmitted":true` (the next smaller message brings the board back), or,
if still too big, as a `notice`; it never closes the room's relay link.

**Friends' listener timeouts (R16 upnp):** a connection to the friends' listener must send a complete request (or
finish the WebSocket handshake) within 10 s, and a friends' WebSocket must send its first message (`hello` or `join`)
within 30 s, or it is closed. Normal tables and lobby pages do both at once. With "Let friends join over the internet"
a friend reaches the same listener through the host's router, with the same protocol (`docs/MULTIPLAYER.md`).

## Whom the AIs attack (0.3.4)

`/api/game/start` takes an optional `"spreadAttacks":true` (Play setup: "AI attacks: Spread around"; missing or `false` = off,
as before). Forge's AI picks the opponent with the strongest board; with this on, every AI seat of that game also looks at what
its attack does to each opponent (a kill first, then the damage likely to get through). It applies to this game and its
rematches, and only with three players or more. Nothing in the messages changes. Server: `AiStyles.Setup.spreadAttacks`,
`SmartAi.turnOn` with `SmartAi.TARGET`.

## Watch the AI (R18)

A game started with `"watch":true` (APP-API.md `POST /api/game/start`; `WatchMode.java`) has Forge's AI in seat 1 as well.
The client still joins seat 1 and gets everything a seat gets (`welcome`, `update`s with that seat's `state`, `notice`s,
`gameOver`, `waiting` for a rematch), but **never a `decision`**: the seat's controller is Forge's own AI. Differences:

- Every `state` carries `"watch":{"seat":"Your AI","paused":false,"speed":"normal","showHands":false}`. The watched
  seat's own `hand` is listed face up as for any seat. With Show all hands on, every other player still in the game also
  has `hand` (cards as that player sees them) and `"handRevealed":true`.
- Every player's actions are paced (casts, targets, attacks, blocks, combat damage, resolutions, the watched seat's own
  too) with the presentation pauses of "Opponent pace" (Updates), times the watch speed: `slow` 1.6x, `normal` 1x,
  `fast` 0.5x (`instant` = no pauses, for tests). The game thread pauses; the AI still thinks at full speed.
- After an update, a caption of what the watched AI just decided (optional; old clients ignore it):
  `{"type":"watch","kind":"cast","caption":"Casts Abrade","targets":["Sol Ring"],"why":"Removal: destroys a permanent",
  "card":231,"player":"Your AI","turn":12}`. `kind`: `keep` (opening hand: "Keeps 7 cards", why "After 1 mulligan"),
  `mulligan`, `land`, `cast`, `ability`, `trigger`, `attack` ("Attacks Brannoc with A, B", why "14 power at Brannoc (40
  life)"), `block` ("Blocks A with B", why "a trade: both creatures die" / "a chump block, to save life"...). `why` comes
  from the kind of ability Forge is using (ramp, removal, card draw, board wipe, tokens...); it is left out when unknown.
- Controls: `{"type":"settings","smartStops":{"watch":{"paused":true,"speed":"slow","showHands":true}}}` at any time
  (any subset of the fields), applied at once and never taken as an answer. Paused = the game waits at its next event (a
  paced pause in progress finishes first); a change while paused sends a fresh `update` with `"event":"WatchSettings"`
  and the new state (e.g. the hands). `{"watch":{"leave":true}}` (or `POST /api/game/stop`) ends the game as a draw at
  once, paused or not; `gameOver` follows. Other `smartStops` fields are ignored in a watch game.
- Nothing else a watching client sends can change the game (there is no open decision to answer); card `lookup`s work.

## Pause / Play (R19)

Any game with a person's seat (not a watch game: see above) can be paused by its **host**: the first person's seat of the
game (seat 1, the app's own player; in a game with friends, the one hosting it). `GamePause.java`.

- Ask: `{"type":"settings","smartStops":{"pause":true}}` (Play: `false`), at any time; never taken as an answer, no reply.
  From any other seat it is ignored (friends can't pause; their table has no Pause button).
- Every seat is told at once (light, no state; old clients ignore it): `{"type":"pause","paused":true,"by":"Ashling"}`
  (`by` = the host's name; the host's own table shows "Paused", a friend's "Paused by Ashling").
- The game waits at its next event (the AIs' turns, attacks and responses stop), never inside an AI's timed decision (it
  holds at the next event after it). Then every seat gets an `update` with `"event":"Paused"` and a fresh `state`; while
  paused every `state` carries `"pause":{"paused":true,"by":"Ashling"}` (a reload or a friend rejoining sees it). A
  question already open to a person stays open; answering it runs the game to its next event, where it holds again.
- No timer counts paused time: the stall watchdog treats it like a person deciding, the endless-loop timer leaves it out,
  and an opponent's presentation pause in progress continues after Play.
- `POST /api/game/stop` (or the app stopping the game) releases it at once. Conceding from the table plays first.

## Card lookup (for a card scanner)
Send `{"type":"lookup","name":"llanowar elfs","ref":7}` any time (WebSocket: even before joining a seat or between
games; stdin: while a decision is open or between games). `ref` is optional and echoed back. Answer (real, from
the test):
```json
{"type":"card","found":true,"match":"typo","query":"llanowar elfs","ref":7,"name":"Llanowar Elves","manaCost":"{G}",
 "manaValue":1,"types":["Creature"],"subtypes":["Elf","Druid"],"colors":["G"],"power":1,"toughness":1,
 "oracleText":"{T}: Add {G}.","set":"SLZ","collectorNumber":"81","art":1,"printings":55,
 "suggestions":["Llanowar Elves","Llanowar Elite","Llanowar Dead","Llanowar Envoy","Llanowar Augur"]}
```
Same field names as cards in `state` (`types`, `subtypes`, `supertypes`, `colors`, `power`, `toughness`,
`loyalty`, `set`, `collectorNumber`, `art`) plus `manaCost`, `manaValue`, `oracleText`, `printings` (how many
printings Forge knows; `set` is Forge's default one). Two-part cards add `layout` and `otherFace` (same fields).
Matching ignores case, accents and punctuation (`lim duls vault` -> Lim-Dûl's Vault; a split half like `fire`
finds `Fire // Ice`). `match` is `exact` or `typo` (closest name, at most 1-3 letters off depending on length, and
no other name equally close). Not found: `{"type":"card","found":false,"query":...,"suggestions":[...]}`
(names sharing the query's rarer words first). Only Forge's card database is used. While Forge is still loading
cards (first seconds after start) a WebSocket lookup gets an `error`.

## Several games on one server
A server with WebSocket seats keeps running after a game (`--rematch false` to exit instead; stdio-only games
exit). After `gameOver` the first bridge seat (the host) gets
`{"type":"waiting","text":"Send {\"type\":\"newGame\"} ..."}`. The host sends `{"type":"newGame"}` (same seats and
decks) or `{"type":"newGame","decks":["Mutant Menace","The Fantastic Four"]}` (one per seat, in seat order) and the
next game starts at once with fresh `seq` numbers (measured: first decision 33 ms after `newGame`). An unknown or
ambiguous deck name gets an `error` and the server keeps waiting. In the app (AppServer) a deck (yours or an AI rival's) that
came from one of your files is read again for a plain `newGame`; if it is gone, has a banned card or no commander, or was changed and
is not legal now, that is an `error` too (your own deck that is gone plays on as it was). Rejoin tokens stay valid across games.

## Game over
`{"type":"gameOver","winner":"Alice","draw":false,"turns":44,"eliminated":[{"player":"Bob","reason":"LifeReachedZero","how":"combat damage","turn":37},...],"survivors":["Alice"],"turnCapReached":false,"cast":{"Alice":["Sol Ring",...]},"state":...}`.
`reason` is Forge's loss reason; `how` says it in plain words (combat damage = the last life that player lost was to
combat damage that same turn; else noncombat damage or life loss; commander damage, poison, decked, conceded, or the name
of the card that did it). 0.3.3: a draw has `drawReason` when there is something to say (a sentence: an endless loop, the
board too big for the memory, everyone left lost at the same moment, the card); players who lost together in such a draw
have `"drew":true`; a draw called for the whole table knocks nobody out, so `eliminated` leaves those players out. A win by
a card has `wonBy` (its name). `"stuck":true`: the game got stuck after a player left or was out, and was stopped. `draw` is true and
`winner` null then, but for those who were still playing it is neither a draw nor a loss; `stoppedBy` says it in a sentence. `cast` lists the spells each player cast (used by the deck tester's card stats).
The deck tester's in-process result also has `stats` (lands/mana per turn, see ManaWatcher.java); it is not sent to clients.
With `--max-turns N` the game stops when turn N+1 would begin (like Forge's simulator): then `winner` is null,
`draw` is true, `turnCapReached` is true and `survivors` lists who was still in.
