# Play with friends (multiplayer)

Proliferate lets friends play one game together with no paid game servers:

- **Host and invite.** One player's PC hosts. Forge runs the whole game there, exactly as in a game against the AI.
  Friends join with a short room code, pick a deck from their own Proliferate, and press Ready. Seats nobody takes get an
  AI.
- **Home network** (stage 1). Friends on the same Wi-Fi or router type the host's address, for example
  `192.168.1.20:7780/K7QP4M`. Nothing leaves the house.
- **Online** (stage 2). Friends anywhere type just the code, `K7QP4M`. Both sides connect *out* to a tiny relay that
  passes messages between them, so nobody has to forward ports. The relay is a single Java file the owner can run on
  a free or cheap server (see "Running the relay" below). With no relay set up, online codes are simply off and the
  app says so.

Where things are:

| Part | File |
|---|---|
| Host side: room, lobby, guest gate, home-network listener, relay link, the friend's seat connection | `bridge/src/mtgar/bridge/OnlineHost.java` |
| Several human seats in one game (seat tokens, waiting for friends) | `AppServer.java` (`startOnline`, `GameSession`), `WebSocketServer.java` |
| Hidden information per seat (face-down cards) | `ViewJson.java` (`faceDownLooks`) |
| The screen: Host a game / Join a game / Online rooms | `bridge/web/app/views/online.js`, `online.css`, nav entry in `shell.js` and `index.html` |
| Lobby protocol for the guest (also used by the plain-browser page) | `bridge/web/app/common/lobby.js` |
| A friend without Proliferate, on the home network | `bridge/web/app/join.html` (served by the host at `http://<host>:7780/r/<CODE>`) |
| The relay | `tools/relay/Relay.java` |
| Internet play without a relay: the router forwards the friends' port (UPnP / NAT-PMP) | `bridge/src/mtgar/bridge/Upnp.java` (R16 upnp, see "Internet play without a relay (UPnP)") |
| Relay address | `release.properties` `relay=`, or Play with friends > Online rooms |
| Tests | `bridge/test/mtgar/bridge/OnlineTests.java` (`onlineHiddenInfo`, `onlineRelay`, `onlineHostAndGuests`); `DiscoveryTests.java` (`lanDiscovery`, R22 p2p) |
| Games on your Wi-Fi (LAN discovery) | `bridge/src/mtgar/bridge/LanDiscovery.java` (R22 p2p, see "Phones and PCs together") |

## How a game goes

1. **Host:** Play with friends > Host a game. Pick the format, your deck and the seats (Friend or AI, up to 6 players),
   where friends may join from (home network and/or online), and press **Open the room**. The screen shows the room
   code, the home-network address (with a Copy button and the plain-browser link) and, with a relay, the online code.
2. **Friends:** Play with friends > Join a game. Type the code (online) or the address (home network) and press Join.
   Pick one of your decks and press **Use this deck**: the list goes to the host's Proliferate, which checks it with
   Forge (unknown cards are refused; a deck that breaks the format's rules is marked, or refused when the host chose
   "Only format-legal decks"). Press **I'm ready**.
3. The lobby shows every seat: who joined, their deck and commander, ready or not, home network or online. There is a
   small chat with quick phrases (Good game, One sec, Your turn ...). The host can remove a player. Both sides check
   they run compatible versions: a friend whose Proliferate speaks another lobby protocol is told to update ("Your
   Proliferate (0.2.0) is older than your host's (0.2.1)... Update Proliferate, then join again", or "Ask your host to
   update"); a different app version with the same protocol only shows a note.
4. **Host:** press **Start the game**. Friends who are not ready can be left out (an AI takes their seat). Every table
   opens: the host's on its own PC, each friend's in their own Proliferate, connected to the host's game.
5. In the game each player sees only their own hand, their own library looks and the face-down cards they control.
   The game waits for whoever has to decide; the others are told whose turn it is to decide (`waitingFor`).
6. A friend whose connection drops reconnects by itself (home network or relay); a reloaded page goes back to the
   lobby and then to its table. A friend who is away longer than **3 minutes** concedes, so one lost player cannot
   stall the game for good. A friend who never connects after the start is treated the same way (the game starts after
   one minute without them). A friend who stays connected but stops answering: every table counts up "Waiting for
   Bob… 2:31"; after 2 minutes the host's table adds that the host can remove an idle player, and the host's lobby
   (Play with friends) shows "Idle 2:31" and a Remove button during the game: the seat concedes, the friend's table
   says "The host removed you from the game", and that seat token never joins again. Rematch: the host's table starts
   the next game for everybody (friends keep their decks).
7. **Host:** Close the room ends the room (and its game).

## Phones and PCs together (R22 p2p)

Every combination works the same way: PC or phone app hosts, PC or phone app (or a plain browser) joins. The phone app
runs the same bridge and Forge as the PC (`android/`), so a phone can host too; its friends' port opens on the phone's
Wi-Fi address while the room is open (mobile-data addresses are never offered, `OnlineHost.isCellular`).

- **Games on your Wi-Fi.** While a room is open with **Home network** on, the host answers a small question on the local
  network (`LanDiscovery.java`). Play with friends > Join lists every such game under "Games on your Wi-Fi" (asked every
  3 s while the Join form is on screen): host name, format, seats open, the invite; **Join** fills in the invite and
  joins. The host screen says "Friends on your Wi-Fi see this game under ... Games on your Wi-Fi". A plain browser can't
  ask (browsers have no UDP); it still uses the link / QR code.
  - Question: UDP to `239.255.77.81:7781` (multicast, TTL 1), each network's broadcast address, `255.255.255.255` and
    127.0.0.1, text `proliferate-find/1` padded to 64 bytes. Answer (unicast to the asker): `proliferate-room/1` + a
    JSON line `{"name","code","port","app","protocol","format","open","started"}` (+ `"address"` when the friends' port
    listens on one address only). Nothing else: no deck, no other players.
  - Only while hosting with Home network on; only to private / link-local / loopback IPv4 askers; one answer per asking
    socket every 2 s, at most 120 answers a minute per address and 600 in all; answers from outside the LAN are ignored.
    Several Proliferates on one computer share the port (SO_REUSEADDR). `-Dproliferate.discoveryPort` changes the port
    (tests). If the port can't open, the room works as before (`lan.discovery: "error"`, a log line) and friends type
    the invite.
  - Android: the app holds a Wi-Fi `MulticastLock` only while answering or asking (`Platform.setMulticastLock`, `Engine`);
    permission `CHANGE_WIFI_MULTICAST_STATE`.
  - The host's own room is left out of its own list.
- **Invite links open the app (Android).** `MainActivity` takes `http://<address>:<port>/r/<CODE>` (the QR code, a shared
  message) and `proliferate://join/<address:port>/<CODE>` and opens Play with friends > Join with the invite filled in
  (`#/online?join=...`, `views/online.js`); the friend types a name and taps Join. Not an Android App Link (there is no
  domain to verify), so on Android 12+ tapping the http link or scanning the QR code with the camera opens the browser
  (join.html) unless the friend chose Proliferate for such links; join.html therefore shows **Open in the Proliferate
  app** on Android browsers (an `intent://` link to `proliferate://join/...`, falling back to the same page when the app
  is not installed). Android 8-11 offers the app in the "Open with" chooser.
- **Quit closes the room.** `POST /api/app/quit` closes an open room first (friends are told "The host closed
  Proliferate."; the friends' port, discovery and any router forward end). On Android Quit only closes the window and the
  process lives on, so the room must not stay open behind it.

## Security

The app's HTTP server can read, write and delete deck files, write settings and quit the app. Friends must never reach
it. The rules:

- **The app server stays on 127.0.0.1.** It is never exposed. On top of that it now refuses requests whose `Host`
  header is not this computer (DNS rebinding) and changing requests (POST...) whose `Origin` is another site, so a web
  page in the host's browser cannot delete decks or quit the app either (`TesterServer.sameComputer`).
- **The game's own socket (127.0.0.1:7779) stays local too.** Friends never connect to it directly.
- **Friends only reach the guest endpoint**, and only while the host has a room open:
  - the home-network listener (`0.0.0.0:7780` by default; `--online-port`, `--online-bind`), opened when the room opens
    and closed when it closes, and/or
  - the host's own outgoing link to the relay.
- **Room secret = room code + seat token.** The WebSocket path must carry the room code (`/r/<CODE>` at home, `/g/<CODE>`
  at the relay) and the lobby hello must repeat it. Codes are 6 characters from a 32-letter alphabet (about a billion
  codes, from `SecureRandom`). Each friend gets a random 192-bit **seat token** in the lobby and only that token joins
  their seat; it is never shown to others. Plain joins, other seats, `newGame`, files and `/api/*` are refused.
  Tokens are compared in constant time.
- **No files and no API for guests.** The friend's messages are parsed as JSON and only the game messages for their
  own seat are forwarded (`reply`, `resend`, `join` with their own token, `lookup`, `chat`), re-serialised, to the
  game's local socket. A plain browser on the home network may load the static table files (`table/`, `common/`,
  `assets/`, `join.html`, `app.css`, `online.css`) and nothing else; `/pic` answers 204 (pictures come from Scryfall
  in the friend's own browser).
- **Deck lists are checked on the host**: 32 KB, 300 lines and 250 cards at most, every card known to Forge, a commander
  in Commander, Forge's format check shown (or required with "Only format-legal decks").
- **Limits.** 64 KB per message. Per connection: 20 messages a second (bursts to 60) in the lobby, 60 a second
  (bursts to 300) at the table (a seat answers as fast as the game asks; R15), card lookups 3 a second, chat one
  every 2 seconds, deck checks one every 5 seconds. Home network: 24 friend connections at most, 12 per address,
  30 new game/lobby sockets a minute per address, 600 file requests a minute per address (a plain browser loads the
  table as ~40 separate files; R15); 10 wrong room codes block that address for 10 minutes.
- **The relay forwards and forgets.** It keeps nothing on disk, logs only room counts (no codes with addresses, no game
  messages), and has its own limits (see below).

### Threat model

| Who | Can | Cannot |
|---|---|---|
| A friend in the room (or anyone with the code) | Take an open seat, play their own seat, chat, send a deck list, look up cards by name | Touch the host's files or settings, use `/api/*`, see other hands, take another seat, start or restart the game, keep a seat after the host removes them (before the start) |
| Someone on the home network without the code | Connect to port 7780 and guess codes (10 tries, then 10 minutes blocked). R22 p2p: while a room is open with Home network on, ask "Games on your Wi-Fi" and get the host's display name and the room code (that is the point: one-tap join on the same Wi-Fi), then take an open seat like any friend with the code; the host sees them in the lobby and can remove them | Anything else; the port and the discovery answer are gone when no room is open. On a shared Wi-Fi (café, dorm) untick Home network and use the online code or the internet invite instead |
| A web page in the host's browser | Nothing new: the app server refuses foreign `Origin`/`Host`; the friends' port needs the code like everybody else | Delete decks, quit the app, read deck files |
| The relay operator | See that a room exists and how much traffic it has; read the game messages passing through (deck lists sent in the lobby, the friends' views of the game) | Reach the host's files or API: the relay link only carries guest traffic into the same gate |
| Someone on the internet without the code | Guess codes at the relay (20 unknown codes per 10 minutes, then 10 minutes blocked) | Reach the host's PC at all (unless "Let friends join over the internet" is on: see the next row) |
| Someone on the internet, while "Let friends join over the internet" is on (R16 upnp) | Reach the friends' port only: load the static table files (`/app/table/`, `/app/common/`, `/app/assets/`, `app.css`, `online.css`; open-source files), get 204 from `/pic` and 404 for everything else; guess room codes (10 tries, then 10 minutes blocked per address) | Reach the app server (127.0.0.1 only), `/api/*`, deck files, settings, other folders; join without the code; keep idle sockets (10 s to send a request, 30 s to say hello) |

Known limits: a friend who has the code and an open seat can join (the host sees them in the lobby and can remove them
before the start). Game messages are not end-to-end encrypted: use `wss://` (TLS) for the relay so nobody on the way
can read them, and run a relay you trust. A malicious friend's table can always concede or play badly; it cannot break
the rules, because Forge only accepts the options it offered.

## Internet play without a relay (UPnP)

R16 upnp (staged). A third way in, for friends in other houses when no relay is set up: **Let friends join over the
internet** on the host screen (Play with friends > Host a game > Where friends join from; off by default, remembered
like the other options in `localStorage["app.online"].internet`; it can also be switched on or off in the open room).

How it works (`bridge/src/mtgar/bridge/Upnp.java`, used by `OnlineHost`):

1. The room opens the same friends' listener as for the home network (`0.0.0.0:7780`), even if "Home network" is off.
2. Proliferate asks the home router to forward a TCP port to this PC, like game consoles do:
   - **UPnP IGD**: an SSDP search on the home network (`239.255.255.250:1900`, from each home-network address), the
     router's device description (only an `http://` LOCATION on the very device that answered, on a private address;
     XML read with DOCTYPEs and external entities off), then SOAP to its `WANIPConnection:2`, `WANIPConnection:1` or
     `WANPPPConnection:1` service: `GetExternalIPAddress`, then `AddPortMapping` (TCP, to this PC's address on the
     router's side, description "Proliferate friends", **lease 1 hour, renewed every 30 minutes** while the room is
     open; a router that only takes permanent mappings (error 725, or 402 on some old ones) gets lease 0).
   - The friends' port first; if the router says it is taken (718), the next four ports, then one random high port.
     A mapping that is ours from a crash (same PC, same port) is checked with `GetSpecificPortMappingEntry` and
     replaced; somebody else's mapping is never touched.
   - **NAT-PMP** (RFC 6886, UDP 5351 to the gateway) when no UPnP router answers (gateway guessed as x.y.z.1 /
     x.y.z.254 of this PC's addresses and whoever answered SSDP). PCP is not implemented.
3. The router's public address is checked first: a private (10/8, 172.16/12, 192.168/16) or shared (100.64.0.0/10,
   carrier-grade NAT) address means a forward would not help, so nothing is asked.
4. The host screen shows the **internet invite** `address:port/CODE` (with Copy) and the plain-browser link
   `http://address:port/r/CODE`. Friends paste the invite into **Join**, exactly like a home-network address: same
   `/r/<CODE>` path, same room-code gate, same seat tokens, same limits. Their seat shows "Internet".
5. The forward is removed (`DeletePortMapping`, or NAT-PMP lifetime 0) when the room closes, when the host switches it
   off, and when the app quits (a shutdown hook). A crash or a killed process leaves it until the 1-hour lease ends
   (a router that only takes permanent mappings keeps it until its next restart, or until the next room replaces it).

What the host sees (plain words, no jargon):

| Status | On screen |
|---|---|
| `opening` | Asking your router to let friends in… |
| `ready` | the invite + "Friends can join with this invite…" + "The first time, Windows may ask whether Proliferate may use the network: allow it." |
| `refused` (router said no: 606, 501...; every port taken; no public address) | Your router didn't allow it. Turn on UPnP in your router, forward port N, or use Tailscale. (Try again) |
| `noRouter` (no UPnP or NAT-PMP answer: UPnP off, or an unusual router) | Your router didn't answer, so friends can't reach this PC directly. Turn on UPnP in your router, forward port N, or use Tailscale. (Try again) |
| `shared` (public address private or 100.64.0.0/10) | Your internet provider shares your address, so friends can't reach this PC directly. Use Tailscale, or online room codes once they're available. |
| `error` (the friends' port itself could not open) | the listener's message (Try again) |

Notes:
- **Windows Firewall.** The friends' listener already exists for home-network play, so the firewall prompt ("OpenJDK
  Platform binary", the bundled `runtime\bin\java.exe`) comes the first time any room opens, not because of this switch.
  Friends from the internet arrive through the router on the home-network adapter, so the rule that matters is the one
  for the profile of the home network: "Private networks" (the usual answer) is enough **if Windows calls the home
  network Private**. If the home network is marked Public, friends from the internet (and from the house) are blocked
  until the host allows Proliferate on Public networks too, or marks the network Private (Settings > Network &
  Internet > the network > Private). The app changes no firewall settings.
- **Friends in the same house** use the home-network address; the internet invite only works from inside if the router
  supports "hairpin" connections.
- **Address changes.** Most home internet addresses change rarely, but they can; the invite is read when the room opens
  (switch off and on, or reopen the room, to read it again).
- **Double NAT** (an internet-provider modem in front of your own router): the outer box is not asked; the result is
  `shared` (private public address).

Host API: `POST /api/online/host` takes `"internet":true|false`; `POST /api/online/internet {"on":bool}` switches it
in an open room (or tries again); `GET /api/online/lobby` has `internet: {enabled, status, port, address?, invite?,
link?, error?}` (`port` = the friends' port, for the "forward port N" advice; `address` = public address:external port).
Seats in `lobby`/`hostView` may carry `"via":"internet"` (a friend whose address is not private, loopback, link-local
or Tailscale). Test hook: `PROLIFERATE_UPNP_GATEWAY=http://127.0.0.1:<port>/<path>` (loopback only) points the client at
a mock router instead of SSDP. Read-only probe of a real router: `java -cp <build>;<forge jar> mtgar.bridge.Upnp --probe`
(SSDP, description, GetExternalIPAddress, GetStatusInfo, NAT-PMP public address; never a mapping; prints the address
masked).

Listener hardening for an internet-facing port (R16 upnp): a connection must finish its request (or WebSocket handshake)
within 10 s (half-sent headers are cut: slowloris), and an open friends' socket must say `hello` or `join` within 30 s;
per-address bookkeeping is forgotten after a minute without traffic (scanners from many addresses don't grow memory).
The code-guess block (10 wrong codes = 10 minutes), the per-address limits and the 24-connection cap apply to every
address alike. Tests: `UpnpTests.java` (`upnpRouter`, `upnpListenerLimits`, `upnpEndToEnd`: a mock router on
loopback that really forwards the ports it maps).

## Protocol

### Guest endpoint

Home network: `ws://<host>:7780/r/<CODE>`. Online: `wss://<relay>/g/<CODE>`. Text frames, one JSON object each.
The first message decides what the connection is:

**Lobby** (Play with friends screen, `common/lobby.js`):

```
guest -> {"type":"hello","room":"K7QP4M","name":"Gus","key":"<lobby key from an earlier lobby message, or empty>","v":1,
          "app":"0.2.1"}         v = lobby protocol (OnlineHost.PROTOCOL / lobby.js PROTOCOL), app = the friend's version
host  -> {"type":"lobby","room","format":"commander|constructed","strict":false,"host":"Hana","you":"<id>","name":"Gus",
          "key":"<lobby key: reconnect with it>","started":false,"protocol":1,"app":"0.2.1",
          "seats":[{"seat":1,"kind":"host","name","deck","commander","ready":true},
                   {"seat":2,"kind":"friend","name","deck","commander","ready","connected","via":"home|online","legality"?,"you"?,"inGame"?},
                   {"seat":3,"kind":"open"}, {"seat":4,"kind":"ai","name","deck":"Random precon"}],
          "chat":[{"type":"chat","from","text","at"}]}            (sent again on every change)
guest -> {"type":"deck","name":"Elves","text":"<deck list>","commanders":["..."]}   or {"type":"deck","precon":"<name>"}
         or {"type":"deck","random":true}
host  -> {"type":"deckOk","name","commander","cards","legality"?}  or  {"type":"deckError","text"}
guest -> {"type":"ready","ready":true}   {"type":"chat","text":"One sec"}   {"type":"leave"}
host  -> {"type":"start","seat":2,"name":"Gus","token":"<seat token>"}      the game started: open the table
host  -> {"type":"refused"|"kicked"|"closed","text"}   (no reconnect)    {"type":"notice","text"}   {"type":"chat",...}
```

Versions (R15): the host refuses a hello whose `v` differs from its protocol (`refused`, text says who must update);
the friend's `lobby.js` refuses a lobby whose `protocol` differs from its own (old hosts send none = 1). Raise the
protocol on both sides together whenever a lobby or guest message changes in a way the other side would misread.

**Game** (the normal table, `table/table.js`, opened by `common/game.js mountGame(url)` with the same URL): the table
finds the seat token under `localStorage["play.token." + url]` (stored by the lobby) and sends
`{"type":"join","token":"<seat token>"}`. From then on it is the normal game protocol of `docs/PROTOCOL.md`, for this
seat only. The first join with a lobby token is a normal join (no `"rejoined"`); later joins are rejoins (newest state
and the open decision again).

### New game messages (all seats)

- `{"type":"waitingFor","seat":2,"name":"Bob","kind":"block"}` when a decision goes to another human seat;
  `{"type":"waitingFor","seat":2,"name":null}` once it is answered;
  `{"type":"waitingFor","seat":2,"name":"Bob","disconnected":true,"graceLeft":172}` while the game waits for a dropped
  seat. Only in games with more than one human seat. Clients that don't know it ignore it.
- `{"type":"chat","from":"Gus","text":"Good game","at":ms}`: chat, to friends' tables and lobby pages.

### Host API (127.0.0.1 only)

| Route | |
|---|---|
| `GET /api/online/info` | `{relayDefault, relayConfigured, lanPort, bind, addresses[], ready, hosting, graceSeconds, appVersion, protocol, idleWarnSeconds, tailscale[]}` (`tailscale` = this PC's 100.64.0.0/10 addresses, shown on the host screen) |
| `POST /api/online/host` | `{name, format, deck:<spec as /api/game/start>, seats:[{kind:"friend"}|{kind:"ai",deck}], lan, online, relay, strict, strongAi}`: open the room (or change it before the start; same code) |
| `GET /api/online/lobby` | the host's view: `{hosting, code, format, started, lan:{enabled, listening, port, addresses, invite, link, error}, online:{enabled, status:"connecting|ready|error|off", code, relay, error}, seats[] (with "id", "app" and, in the game, "deciding": seconds the game has waited for that friend), chat[]}` |
| `POST /api/online/start` | `{force}`: start; `{notReady:true}` when friends are not ready (force = AI takes their seats). Answers `{ws, players}` like `/api/game/start` |
| `POST /api/online/kick` | `{id}`: before the start the friend leaves the room; during the game their seat concedes (`WebSocketServer.forfeit`) and their token can't rejoin |
| `POST /api/online/chat` | `{text}` |
| `POST /api/online/stop` | close the room (and its game) |
| `GET /api/online/discover` | R22 p2p: `{ok, games:[{name, code, port, address, invite, link, app, protocol, format, open, started, compatible}]}`, rooms answering on this network (not our own); takes ~1.2 s, the last result is reused for 1 s. `lobby.lan.discovery` = `on|off|error` |

Server flags (`TesterServer` / `java bridge/Launcher.java app`): `--online-port` (default: game port + 1 = 7780),
`--online-bind` (default `0.0.0.0`; `127.0.0.1` for tests), `--relay` (default: `release.properties` `relay=`).

### Relay protocol

```
GET /host        WebSocket of a host.  host -> relay: "H<CODE>:<key>" register (key = host's random secret, 16-64 chars),
                 "M<id>:<text>" to guest id, "C<id>:<code>:<reason>" close guest id.
                 relay -> host: "K<CODE>" ok, "E<reason>" (Etaken, Efull, Ebad), "O<id>" guest connected,
                 "M<id>:<text>" from guest id, "C<id>" guest left.
GET /g/<CODE>    WebSocket of a guest: text frames passed through unchanged.
GET /health      "ok"
```

The same host (same key) takes its room back after its link drops; meanwhile the room waits 2 minutes and the relay
closes the friends' connections with code 1012, so their tables and lobby pages reconnect on their own.

## Running the relay

The relay is one file with no dependencies. **It needs a JDK (Java 17+), not just a runtime**: `java Relay.java` runs
the file in "source-file mode", which compiles it in memory with the `jdk.compiler` module, and runtime-only images
(`...-jre`, `openjdk-17-jre-headless`) leave that module out ("Module jdk.compiler not in boot Layer"). With only a
runtime, compile once with a JDK (`javac -d out Relay.java`) and run `java -cp out Relay ...` instead.

```
java tools/relay/Relay.java --port 7874
```

**Check a machine before relying on it:** `java --list-modules | grep jdk.compiler` must print a line for
`java Relay.java` to work, and `java Relay.java --self-test` (or `java -cp out Relay --self-test`) must end with
`relay self-test OK` (exit code 0). The self-test also checks the address and traffic-budget rules below.

Options: `--port` (or the `PORT` environment variable, which most hosts set), `--bind` (default 0.0.0.0),
`--trust-proxy true` when it runs behind a proxy (so per-address limits see the real address: the LAST
`X-Forwarded-For` entry, the one the proxy added, since a client can write earlier entries itself; else `X-Real-IP`),
`--client-ip-header Fly-Client-IP` (with `--trust-proxy true`: read the address from that header instead, e.g. on
Fly.io), `--room-mb 3072` (traffic one room may pass in its life), `--ip-mb-day 6144` (traffic one address may pass
a day), `--rooms-per-ip 3` (rooms one host address may hold), `--tls-keystore relay.p12 --tls-password-env
RELAY_TLS_PASS` to serve `wss://` directly.

Limits built in: rooms close after 12 hours, after 30 minutes without traffic, or 2 minutes after the host's link
dropped; guest messages 64 KB, host messages 2 MB; 8 guest connections per room; 500 rooms; 16 connections and
30 new connections a minute per address; 20 unknown codes per address per 10 minutes, then that address waits 10
minutes; a connection that falls 8 MB behind is closed. It stores nothing.

Traffic budget (R15), so nobody who finds the relay's address can use it as a free pipe on your hosting bill: at most
3 rooms per host address; a room that passes 3 GB is closed with `Elimit` and its code is refused for 12 hours (the
host's screen says online play stopped for that room; home-network friends carry on); one address may pass 6 GB a
day; a guest may send at most 40 messages a second (bursts of 120), a room 20,000 messages a minute. Old per-address
entries are forgotten every sweep, so memory stays flat on a relay that bots scan. A normal 4-player game moves
roughly 50 MB per online friend today, so the defaults leave plenty of room; still set a billing alert at your host.

A small VM handles hundreds of rooms: a turn-based game sends a few messages per action, each a few KB to ~100 KB.

### Cheap ways to host it (the owner does this; nothing is deployed by the app)

Any small always-on machine with a public address works. Use TLS (`wss://`): players' browsers and the app connect
with it, and it keeps game messages private on the way.

1. **A free or cheap VM** (Oracle Cloud "Always Free" ARM VM, Google Cloud e2-micro free tier, or a ~$4-5/month VPS from
   Hetzner, DigitalOcean, Vultr...).
   - Install a Java **JDK** (`sudo apt install openjdk-17-jdk-headless`; the `-jre-headless` package can't run
     `java Relay.java`, see above) and copy `tools/relay/Relay.java` to `/opt/relay/`. Check it:
     `java /opt/relay/Relay.java --self-test`.
   - Point a domain or a free subdomain (for example from DuckDNS) at the VM.
   - Put Caddy in front for automatic HTTPS certificates. `/etc/caddy/Caddyfile`:
     ```
     relay.example.org {
         reverse_proxy 127.0.0.1:7874
     }
     ```
     and run the relay on localhost: `java Relay.java --port 7874 --bind 127.0.0.1 --trust-proxy true`.
   - Keep it running with a systemd unit:
     ```
     [Unit]
     Description=Proliferate relay
     After=network.target
     [Service]
     ExecStart=/usr/bin/java /opt/relay/Relay.java --port 7874 --bind 127.0.0.1 --trust-proxy true
     Restart=always
     User=nobody
     [Install]
     WantedBy=multi-user.target
     ```
   - Open ports 80 and 443 in the VM's firewall (Caddy needs both for certificates). Port 7874 stays closed.
2. **A container host** (Fly.io, Render, Railway, Koyeb...): they give HTTPS and a domain. A Dockerfile (two
   stages: compile with the JDK image, run with the small runtime image; checked with a runtime that has no
   `jdk.compiler`):
   ```
   FROM eclipse-temurin:21-jdk AS build
   COPY Relay.java /src/Relay.java
   RUN javac -d /out /src/Relay.java && java -cp /out Relay --self-test
   FROM eclipse-temurin:21-jre
   COPY --from=build /out /relay
   CMD ["sh", "-c", "java -Xmx160m -cp /relay Relay --port ${PORT:-7874} --trust-proxy true"]
   ```
   On Fly.io add `--client-ip-header Fly-Client-IP` to the command, and in `fly.toml` set
   `auto_stop_machines = "off"` and `min_machines_running = 1`, with a health check on `/health`.
   Check that the host keeps WebSocket connections open (most do) and does not put the service to sleep while rooms
   are open; a "sleeping" free tier cuts connections.

Then put the address in `release.properties` before packaging:

```
relay=wss://relay.example.org
```

Players can also type a relay address in Play with friends > Online rooms (useful for testing a new relay).
Check it works: `https://relay.example.org/health` answers `ok`.

## Notes for other parts of the app

- **Table (`table/table.js`, owned by the table worker)**, small additions that would help:
  1. Show `{"type":"waitingFor"}`: "Waiting for Bob…" (and "Waiting for Bob to reconnect (2:52)…" when
     `disconnected`) in the top bar while `ctx.decision` is empty. Today the opponent panel shows "Thinking…" for the
     priority holder only.
  2. A `mountTable(container, {ws, onExit, remote:true})` option: skip `checkStopped()` (it asks this computer's own
     `/api/game/status`, which knows nothing about a friend's game). Until then `views/online.js` answers that one
     request with 503 while a friend's table is open, which the table already ignores.
  3. Optional: show `{"type":"chat"}` messages in the log/feed, and quick-chat buttons sending `{"type":"chat","text"}`.
  4. For friends, the game-over "Play again" button does nothing (only the host starts the next game); it could say
     "Waiting for the host".
- **Pacing (`Decider`/`SmartStops`)**: unchanged. Each human seat has its own Decider and pace setting; several seats
  owing a pause for the same action wait once (the longest), never one after another, so friends don't add up delays.
- **Settings (`views/settings.js`, value worker)**: the relay address lives in Play with friends > Online rooms
  (`localStorage["app.online"].relay`, mirrored by prefsync). A field in Settings could read and write the same key.
