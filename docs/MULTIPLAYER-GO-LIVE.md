# Play with friends: the go-live plan

Reviewer `R15 mp-research`, 2026-12-10. This is research and planning only: no code was changed, nothing was deployed,
no accounts were created. Prices and limits were read from the providers' own pages on **2026-12-10**; they change
often, so check them again on the day you sign up.

## The short version

- **Today, with no relay, friends in another house can only join through a free "virtual network" app (Tailscale is
  the best) or by port forwarding.** Online room codes are switched off because `release.properties` has `relay=`
  empty. Friends on the same Wi-Fi can play right now.
- **To make "type a code and play" work for everybody at release, you need to run the relay** (`tools/relay/Relay.java`)
  somewhere on the internet and put its `wss://` address into `release.properties`.
- **Recommended host: Fly.io** (about **$0-5 a month** at launch, no server to look after, HTTPS and an address
  included). **Fallback / grow-up option: a Hetzner Cloud VPS** (**EUR 5.49 a month, flat**, 20 TB of traffic
  included; you look after a small Linux server). Details and the other options are in part 1.
- **The biggest thing to fix before or soon after going live is how much data a game sends.** Every update carries
  the whole table (26-60 KB, about 25-56 MB per friend per game). That drives relay cost and, more importantly, the
  host's home upload. See the gap list in part 5.
- **Five things to do before releasing online play** (part 5, "Must"): ship a relay address; fix the relay Dockerfile
  in `MULTIPLAYER.md` (it probably cannot run the relay as written); add a version check between host and friend;
  let the host deal with a friend who stops responding in the middle of a game; cap how much traffic one room or one
  address can push through the public relay.

---

## What exists today (read from the code, not run)

| Piece | What it does | Where |
|---|---|---|
| Host a game | The host's PC runs Forge and the whole game. Friends' seats are ordinary game seats; empty seats get an AI. Up to 6 players. | `bridge/src/mtgar/bridge/OnlineHost.java` |
| Home network | While a room is open, the host listens on port 7780 (all network cards). A friend types `192.168.1.20:7780/K7QP4M`. A friend without Proliferate can open `http://<host>:7780/r/<CODE>` in a browser. | `OnlineHost.LanListener`, `bridge/web/app/join.html` |
| Online codes | Host and friends both connect *out* to a relay, so nobody forwards ports. The friend types just `K7QP4M`. **Off until a relay address is set.** | `tools/relay/Relay.java`, `OnlineHost.RelayLink` (line 1208) |
| Relay address | `release.properties` line `relay=` (empty today), or typed by the player in Play with friends > Online rooms. | `release.properties`, `views/online.js:34-63` |
| Security | Room code (6 characters, about a billion codes) plus a secret 192-bit seat token per friend; friends never reach the app's own server or files; message, deck and rate limits on both host and relay. | `docs/MULTIPLAYER.md` "Security", `docs/QA-R14/release.md` threat model |
| Reconnect | A dropped friend reconnects by itself; after **3 minutes** away the seat concedes (`GRACE_SECONDS = 180`, `OnlineHost.java:85`). If the host's relay link drops, the relay keeps the room 2 minutes and the host takes it back with the same code. | `OnlineHost.java`, `Relay.java:161-176, 292-298` |
| In the game | "Waiting for Bob..." and "Waiting for Bob to reconnect (2:52)" are shown; chat from friends appears in the log; a friend's "Play again" says "Waiting for the host". | `table/table.js:593-594, 2629` |
| Lobby | Seats, decks, ready flags, a small chat with quick phrases, host can remove a player **before** the start. | `common/lobby.js`, `views/online.js` |

Things I checked that matter for going live:

- The relay **survives its own restart**: the host's link retries every 2-30 s (`OnlineHost.java:1239-1249`) and
  re-registers the same code and key, which recreates the room. Friends get "no such room" for a few seconds and their
  tables retry. So a host that restarts the relay now and then (Render, Fly maintenance) does not end games, as long as
  the gap is under the friends' 3-minute grace.
- The relay has **no compression** and accepts **text frames only** (`Relay.java:471`, binary frames are closed with
  code 1003). Everything the host sends for each friend passes through it uncompressed.
- The host sends **a separate copy of every update for every friend** over its one link to the relay. With 3 online
  friends the host uploads three streams.

---

## Part 1. Hosting the relay

### How big is the traffic? (estimate)

From `docs/QA-R14/perf.md` section 1.2: one seat receives **1,087-2,055 updates per 4-player game, 26-56 MB in
total**, each update 24-34 KB on average and up to 60 KB. That was measured with instant animations (worst case per
second); with real players the same number of updates is spread over a much longer game, so the *total per game*
is the useful figure.

Working numbers used below (all estimates):

| | Value |
|---|---|
| Data the relay sends to **one friend** in one game | **~50 MB** (today) |
| A 4-player game with 3 online friends | **~150 MB out** of the relay (plus ~150 MB in from the host, which is free on every host below) |
| Average rate per friend over a ~60-minute game | ~14 KB/s |
| Bursts (AI turns, combat) | up to ~0.5-1 MB/s per friend for a few seconds |
| 10 games a day (300 a month) | ~45 GB out per month |
| 100 games a day (3,000 a month) | ~450 GB out per month |
| 1,000 games a day | ~4.5 TB out per month |

If the "one state per flush" fix (perf finding P1) and compression are done (part 5, S2/S3), divide these by roughly 4-10.

CPU and memory are not the limit: the relay only copies bytes. Its built-in caps are 500 rooms, 8 friends per room,
2,000 connections in all (`Relay.java:52-53`). Each connection uses two Java threads, so plan about 0.5-1 MB of memory
per connection; a 256-512 MB machine carries roughly 50-150 simultaneous games, 1 GB several hundred.

### The options

| Option | Monthly cost (at 45 GB / 450 GB / 4.5 TB out) | Limits that matter | HTTPS / address | Simultaneous games (estimate) | Setup for a non-expert | Reliability |
|---|---|---|---|---|---|---|
| **Fly.io** (container host) | **$0-3 / ~$11 / ~$92.** Smallest machine (shared-cpu-1x, 256 MB) $2.19/month, outbound traffic $0.02/GB in North America/Europe, inbound free. After adding a card you get $5 of usage a month, so small use costs nothing. | No sleep if you turn auto-stop off. WebSockets supported. 256 MB is tight for Java: run with `-Xmx160m`, or pick 512 MB. No hard spending cap: set a billing alert. | Included: `https://<name>.fly.dev`, so `relay=wss://<name>.fly.dev`. No domain needed. | 50-150 on 256-512 MB; more on a bigger machine | Easy: install the `fly` command, a 4-line Dockerfile, `fly launch`, `fly deploy`. About 20-30 minutes. No Linux upkeep. | Good. Machines are occasionally moved/restarted (survivable, see above). |
| **Hetzner Cloud VPS** (small VPS) | **EUR 5.49 flat** for all three (Helsinki CPX02: 1 vCPU, 1 GB, 20 TB traffic in the EU, IPv4 included; Nuremberg/Falkenstein EUR 6.49). US locations are much dearer (CPX11 EUR 17.99, 1 TB). | Nothing sleeps. 20 TB covers even heavy use. Latency from the US to Helsinki (~100-150 ms) does not matter for a turn-based game. | You add it: a free subdomain or your own domain, plus Caddy for automatic HTTPS (steps already in `MULTIPLAYER.md`). | Several hundred (bandwidth and the relay's own caps are the limit) | Medium: create a server, log in over SSH, install Java and Caddy, add a systemd service, keep the OS updated. About 1 hour with the guide. | Very good; you are responsible for updates. |
| **Oracle Cloud "Always Free"** (free VM) | **$0** for all three: Arm (Ampere A1) up to 2 OCPUs / 12 GB, or two AMD micro VMs (1 GB, 50 Mbps); **10 TB outbound a month**. | Oracle may **reclaim "idle" free VMs** (CPU, network and memory all under 20% over 7 days, which a quiet relay is). Free Arm VMs are often "out of capacity" when you try to create one. Sign-up needs a card. | As Hetzner (Caddy + domain). | Hundreds on A1; the AMD micro's 50 Mbps (~6 MB/s) limits bursts to roughly 30-60 games | Medium-hard: Oracle's console is complicated. | Hardware fine; the reclaim rule is the risk for a quiet hobby relay. |
| **Render free web service** (container host) | **$0** while within the workspace's included bandwidth (the amount is not stated on the free-tier page). | Sleeps after **15 minutes without inbound traffic** (WebSocket traffic keeps it awake; a new connection wakes it, which takes a while). "Might restart a free service at any time." 750 free hours a month (enough for one service). | Included: `https://<name>.onrender.com`. | Small (free instance is tiny) | Easy: point it at a repository with the Dockerfile. | Fine for a backup or test relay, not as the only one. |
| **Railway** (container host) | Hobby $5/month including $5 of usage; outbound $0.05/GB. Roughly **$5-7 / ~$25 / ~$230**. | Free plan sleeps after 5-10 minutes without outbound traffic; Hobby is always on. | Included. | As Fly | Easy | Good |
| **Cloudflare Workers + Durable Objects** (serverless WebSockets) | **$0** on the free plan (100,000 requests a day; incoming WebSocket messages count 1 per 20; outgoing messages free; 13,000 GB-s a day), or $5/month paid. **No traffic charges.** | The relay would have to be **rewritten in JavaScript** (about 200 lines; same protocol, so the app would not change). Use the WebSocket Hibernation API so quiet rooms cost nothing. Needs measuring before trusting the free plan for many games. | Included: `wss://<name>.workers.dev`. | Effectively unlimited for this use | Medium (the rewrite is the work, then `wrangler deploy`) | Excellent (Cloudflare's network) |
| *Google Cloud e2-micro (free)* | Free VM, but only **1 GB outbound a month** (about 7 friend-games), then paid per GB. | | | | | **Not recommended** for this traffic. |

Sources (all read 2026-12-10): [Fly.io pricing](https://docs.fly.io/about/pricing),
[Hetzner Cloud regular performance](https://www.hetzner.com/cloud/regular-performance/),
[Oracle Always Free resources](https://docs.oracle.com/en-us/iaas/Content/FreeTier/freetier_topic-Always_Free_Resources.htm),
[Render free instances](https://render.com/docs/free), [Railway pricing](https://railway.com/pricing),
[Cloudflare Durable Objects pricing](https://developers.cloudflare.com/durable-objects/platform/pricing/) and
[limits](https://developers.cloudflare.com/durable-objects/platform/limits/) (both modified 2026-11-13),
[Google Cloud free tier](https://docs.cloud.google.com/free/docs/free-cloud-features).

### Recommendation

**Primary: Fly.io.** It is the least work for a non-expert: no server to patch, HTTPS and an address come with it,
and at launch volumes it costs nothing to a few dollars a month. Settings that matter:

- In `fly.toml`: `auto_stop_machines = "off"` and `min_machines_running = 1`, so the relay never sleeps under an open game.
- Health check on `/health` (the relay answers `ok`).
- Start command: `java -Xmx160m -Xss512k Relay.java --port 8080 --trust-proxy true` (memory flags because 256 MB is
  small; see S5 in part 5 about which address header to trust on Fly).
- Set a **billing alert** in the Fly dashboard. Fly charges per GB with no hard cap, which is why the abuse limit M5 matters.

**Fallback: Hetzner Cloud CPX02 (Helsinki), EUR 5.49 a month flat.** Move there if traffic grows past roughly
250-500 GB a month (where Fly starts to cost more than Hetzner) or if you want a fixed bill no matter what. The steps
are already in `MULTIPLAYER.md` ("A free or cheap VM": Java, Caddy, systemd).

**Keep a second relay ready.** Today the app knows only one relay address, so if it is down, online codes stop working
until it is back (home network and Tailscale keep working). A free Render service with the same Dockerfile costs
nothing to keep as a spare: if Fly has an outage you can tell players "type `wss://<spare>.onrender.com` in Play
with friends > Online rooms". A built-in second address is gap S6.

### What happens when the relay is down

- **Before a game:** the host's screen says "Could not reach the relay" and keeps retrying (2 s, 4 s ... every 30 s).
  Friends typing a code get "Online codes need a relay..." or a connection error. Home-network and Tailscale joins
  still work.
- **During a game:** friends' tables lose their connection and keep retrying. If the relay is back within 3 minutes,
  the host re-registers the same room and everyone carries on. After 3 minutes friends' seats concede. The host's own
  game is unaffected.
- **Nothing is lost on the relay**, because it stores nothing.

### A problem in today's relay instructions (fix before deploying)

`MULTIPLAYER.md:212-217` shows a Dockerfile that runs the relay with `FROM eclipse-temurin:21-jre` and
`java /relay/Relay.java`. Running a `.java` file directly (Java's "source-file mode") compiles it in memory and needs
the `jdk.compiler` module, which runtime-only ("JRE") images normally leave out; the run then fails with an error like
"no compiler provided in this environment". I could not confirm the exact contents of that image without downloading
it, so treat this as **very likely, not proven**. The same applies to the VM steps (`openjdk-17-jre-headless`). Safe
versions:

```
# Dockerfile (compile once, run with the small runtime image)
FROM eclipse-temurin:21-jdk AS build
COPY Relay.java /src/Relay.java
RUN javac -d /out /src/Relay.java
FROM eclipse-temurin:21-jre
COPY --from=build /out /relay
CMD ["sh", "-c", "java -Xmx160m -cp /relay Relay --port ${PORT:-8080} --trust-proxy true"]
```

On a VM: install `openjdk-17-jdk-headless` instead of `-jre-headless` (or compile with `javac` once and run `java -cp`).
Quick check on any machine: `java --list-modules | grep jdk.compiler` must print a line for `java Relay.java` to work.

---

## Part 2. Without a relay: what works today

| Way | Works today? | Friend needs | Works behind mobile data / "CGNAT" internet | Encrypted on the internet | Put it in the app? |
|---|---|---|---|---|---|
| Same Wi-Fi / router | **Yes** | Proliferate, or just a browser | n/a | n/a (stays in the house) | Already there |
| **Tailscale** (free virtual network) | **Yes**, no code change | Tailscale app and a free account; Proliferate or just a browser | **Yes** | **Yes** (WireGuard) | **Yes: the recommended "no relay" way** |
| ZeroTier (free virtual network) | **Yes**, no code change | ZeroTier app; host needs an account and approves each device | Yes | Yes | Mention as an alternative |
| Port forwarding on the host's router | **Yes**, no code change | Proliferate | **No** (many mobile and some home connections can't be reached) | **No** (`ws://`, game messages readable on the way) | A footnote only |
| A tunnel (Cloudflare quick tunnel, Tailscale Funnel) | **No**: the Join box turns every address into `ws://<address>:7780/...` (`common/lobby.js:23-35`), so a `wss://` tunnel address can't be typed | | | | Possible after a small change (gap L4) |

Notes found in the code that affect these instructions:

- **The host screen does not show the Tailscale address.** It lists only private addresses (192.168.x, 10.x, 172.16-31.x,
  `OnlineHost.java:147` `isSiteLocalAddress`). Tailscale uses `100.x.y.z`, which Java does not count as private, so it
  is left out. The host has to read it from the Tailscale icon. (Gap S8: show it, labelled "Tailscale".) ZeroTier
  addresses are usually 10.x or 172.x and do appear, near the end of the list.
- **Windows Firewall.** The first time a room opens, Windows asks whether to allow "OpenJDK Platform binary" (the
  bundled Java, `runtime\bin\java.exe`). Tailscale and ZeroTier networks may be counted as "Public" networks; if friends
  can't connect, allow it on Public networks too. Port 7780 is only open while a room is open and still needs the code.
- Through Tailscale, a friend **without Proliferate** can open `http://100.x.y.z:7780/r/CODE` in a browser, exactly as
  on a home network.

### Step by step: Tailscale (the one to recommend)

Tailscale's free Personal plan: up to 6 users, unlimited devices; sharing one computer with someone outside your
network works on every plan ([pricing](https://tailscale.com/pricing), [sharing](https://tailscale.com/kb/1084/sharing),
read 2026-12-10). Two ways; the first is simplest for friends who play often.

**Host (once):**
1. Install Tailscale from tailscale.com on the PC that will host, and sign in (Google, Microsoft, GitHub or Apple account).
2. Either invite your friend to your Tailscale network (admin console > Users > Invite), **or** share just this PC:
   admin console > Machines > your PC > "Share..." and send the link.
3. Click the Tailscale icon by the clock and note your PC's address: it starts with `100.` (for example `100.101.102.103`).

**Friend (once):**
1. Install Tailscale and sign in with any account.
2. Open the invite or share link from the host and accept it. The host's PC now appears in your Tailscale list.

**Every game:**
1. Host: Play with friends > Host a game. Leave "Home network" ticked. Press Open the room. Note the room code (`K7QP4M`).
2. Host: send your friend `100.101.102.103:7780/K7QP4M` (your Tailscale address, `:7780/`, the code).
3. Friend: Play with friends > Join a game, paste it, press Join. (No Proliferate? Open
   `http://100.101.102.103:7780/r/K7QP4M` in a browser.)
4. If it doesn't connect: on the host, allow Proliferate's Java in Windows Firewall for Public networks too; make
   sure both of you see each other as connected in the Tailscale icon.

### Step by step: ZeroTier

Free plan: 10 devices, 1 network, personal non-commercial use ([pricing](https://www.zerotier.com/pricing/), read 2026-12-10).
1. Host: make a free account at zerotier.com, create a network, copy its 16-character Network ID.
2. Both: install ZeroTier One, "Join New Network", paste the ID.
3. Host: in the ZeroTier website, tick "Auth" next to the friend's device.
4. Host: Open the room; the address list now shows a 10.x or 172.x address. Send `that-address:7780/CODE`.
5. Windows usually treats the ZeroTier network as "Public": allow Proliferate's Java on Public networks.

### Step by step: port forwarding (only if you know your router)

1. Give the host PC a fixed address on the home network (router settings, "DHCP reservation").
2. In the router, forward TCP port **7780** to that address.
3. Find the public address (search "what is my IP" on the host).
4. Send `public-address:7780/CODE`. It will not work if your internet provider uses CGNAT (common on mobile and some
   fibre/cable plans). Game messages travel unencrypted and your friend learns your home IP address. Remove the rule
   when you are done.

**What to put in the app:** on the Host screen, when no relay is set, a short line "Friends elsewhere? Use Tailscale
(free): [how]" linking to the steps above, and show the Tailscale address when there is one (S8). Port forwarding
only in the docs.

---

## Part 3. Alternative: peer-to-peer (WebRTC)

**What it is.** The host and each friend connect directly to each other, using a tiny "signalling" service only to
exchange connection details (the relay itself could do this job). When a direct connection is impossible, traffic goes
through a TURN relay instead.

**What it saves.** Most of the relay's traffic and cost; game messages become end-to-end encrypted (the relay operator
could no longer read deck lists or game views).

**How often a TURN relay is still needed.** Published figures are old (2016-2018) and vary, but commonly quoted ranges
are **10-30% of connections, around 15-22% typical** ([fippo on TURN usage](https://medium.com/@fippo/67b185e49765),
[webrtcHacks usage stats](https://webrtchacks.com/usage-stats/)). Cloudflare's TURN costs $0.05 per GB outbound
([Cloudflare TURN](https://developers.cloudflare.com/realtime/turn/), dated 2026-09-25), more than Fly's traffic price;
a self-run TURN server (coturn) on a VPS is the cheap way.

**What it costs to build.** Large. Java has no built-in WebRTC; the host would need a native library or would run
the WebRTC side inside its own app window and pass messages to the local game, one data channel per friend. Plus
signalling, TURN set-up, and testing on many network types. Estimate **2-4 weeks** of work, and many more ways for a
connection to fail that are hard to diagnose for players.

**When it would be worth it:** only if relay traffic costs pass roughly $30-50 a month *after* the bandwidth fixes, or
if players ask for end-to-end privacy. Not for the first release. Cutting the data per update (S2/S3) gives most of
the saving for a fraction of the work, and also helps the host's upload, which WebRTC does not.

---

## Part 4. What other clients do

| Client | Lobby and invite | Reconnect | Spectating | Timers | Chat / moderation | Deck privacy |
|---|---|---|---|---|---|---|
| **Forge** network play | Host gives `IP:port` (default TCP 36743); friends on other networks need port forwarding (Forge tries UPnP) or a VPN. **All players must run the same Forge version.** ([Forge wiki](https://github.com/Card-Forge/forge/wiki/Network-Play)) | Limited; forum reports of "connection to host was interrupted" | No | No | Basic chat | Decks stay on each player's machine |
| **XMage** | Public servers with a lobby of tables; password tables for friends; can self-host. The client version must match the server's. | Rejoin exists; old forum reports of reconnects hanging | Yes (watch tables) | Yes: a match time limit plus a per-action buffer, set when creating the table | Lobby chat; server admins | Server sees decks |
| **Cockatrice** | Account on a community server, rooms, password games | Rejoin | Yes, per-game spectator settings | No built-in clock | Room chat, server moderators | Server sees decks; hand hidden from others |
| **untap.in** | Browser-based, low setup, paste a deck | Browser reload | Limited | No | Chat | Manual-play table |
| **SpellTable** (webcam, real cards) | **Invite link** that drops you straight into the game | Rejoin by link (players report link bugs) | Yes, but players complain it asks for camera/mic and has a fixed layout | **Turn indicator with a turn clock** | Voice/video | Your real cards |
| **MTG Arena** | **Challenge Lobbies** (Feb 2026): host sets the rules and invites friends; **after each match everyone returns to the lobby, so rematches and deck changes are quick** ([announcement](https://magic.wizards.com/en/news/mtg-arena/announcements-february-16-2026)) | Reconnect with a timeout; rope timer | Limited | Rope / chess-style timers | Emotes only (praised as low-toxicity, criticised as limiting) | Server-side |
| **MTGO** | Casual rooms, private matches with friends | Reconnect, clocks keep running | Yes | Chess clock per player | Chat with moderation | Server-side |

What players praise: getting into a game with friends in one step (a link or code, no port forwarding: SpellTable,
Arena lobbies); going back to the lobby after a game to swap decks; clear "whose turn / who are we waiting for".
What they complain about: version mismatches that block play (Forge, XMage), servers going down, port forwarding,
someone going AFK and stalling the table (no timer or kick), reconnects that hang.

Sources (read 2026-12-10, mostly community posts, so treat as anecdotal): [Forge Network Play wiki](https://github.com/Card-Forge/forge/wiki/Network-Play),
[r/XMage player timer thread (2024)](https://axebps-redlib.hf.space/r/XMage/comments/1f8uhzy/player_timer),
[Cockatrice public servers](https://github.com/Cockatrice/Cockatrice/wiki/Public-Servers),
[SpellTable feedback forum](https://feedback.wizards.com/forums/938094-spelltable-bugs-product-suggestions),
[Arena Challenge Lobbies](https://magic.wizards.com/en/news/mtg-arena/announcements-february-16-2026).

### The 5 things that matter most for a first release

1. **"Type the code and play", with no port forwarding.** Needs a running relay with its address in the release.
2. **Reconnect that just works.** Already strong (automatic, 3-minute grace, relay restarts survivable).
3. **A clear version check.** "Your friend has Proliferate 0.2.1, you have 0.2.0: update to play together" instead of
   strange errors.
4. **Nobody can stall the table.** A turn/decision timer or at least a host button to hand a silent friend's seat to
   the AI.
5. **Back to the lobby after a game, with a deck change.** Rematch exists, but friends can't change decks.

Spectators, ranked play, public lobbies and moderation tools can wait.

---

## Part 5. Gaps in ours, ranked

Effort: XS under an hour, S a few hours, M 1-3 days, L a week or more.

### Must (before advertising online play)

| ID | Gap | Evidence | Effort |
|---|---|---|---|
| M1 | **No relay address ships.** Online codes are off for everyone. | `release.properties` `relay=` empty | S (deploy per part 1, put `relay=wss://...` in, re-package) |
| M2 | **Relay Dockerfile and VM steps very likely can't run the relay** (source-file mode needs `jdk.compiler`, missing from JRE images). | `MULTIPLAYER.md:190, 212-217`; fix in part 1 | XS (doc), verify on first deploy |
| M3 | **No version check between host and friend.** The friend sends `"v":1` in its hello but the host never reads it, and neither side sends its app version. With auto-updates, friends will soon run different builds; a changed message format then shows up as odd table behaviour, not a clear message. | `common/lobby.js` hello, `OnlineHost.java:720-773` (no `v` check) | S: add `appVersion` and `protocol` to hello and lobby; refuse with "update to play together" when `protocol` differs, warn when only the version differs |
| M4 | **A friend who stays connected but stops playing stalls the game for good.** The 3-minute concede only applies to dropped connections; the host can only remove players before the start (`kick` refuses in-game players, `OnlineHost.java:404`). | `OnlineHost.java:399-412`, `GRACE_SECONDS` | S-M: host "Hand seat to AI / remove" button during the game, and/or an optional decision timer (e.g. 2 minutes, warning at 30 s, then auto-pass or AI takes over) |
| M5 | **No traffic budget on the public relay.** Anyone who extracts the relay address can register rooms as a "host" (up to 16 connections per address) and push 2 MB frames, using the relay as a free pipe; on Fly or Railway that is your bill. | `Relay.java:52-53` (frame and connection caps only, no byte budgets) | S: per-room and per-address byte budgets (e.g. 2 GB per room, 5 GB per address per day), at most 2-3 rooms per address; plus a billing alert on the host |

### Should (first weeks after release)

| ID | Gap | Evidence | Effort |
|---|---|---|---|
| S1 | **Host upload.** The host sends every update once per friend; 3 friends in an AI-heavy burst can need several MB/s upload, more than many home lines have. Same root cause as S2/S3. | perf.md 1.2; `OnlineHost` sends per session | via S2/S3 |
| S2 | **Send the table state once per flush, not once per queued update** (perf P1): 50-75% fewer bytes everywhere, including single-player. | `Decider.java:853-865`, perf.md P1 | M (protocol change, table + engine owners) |
| S3 | **Compress friend traffic.** Game JSON typically shrinks 5-10x. Either the host deflates and the friend's page inflates (`DecompressionStream`), which needs binary or base64 frames through the relay (the relay is text-only today), or the relay negotiates `permessage-deflate` with friends (helps relay egress, not host upload). | `Relay.java:471`; no `deflate` anywhere in `bridge/src` | M |
| S4 | **Relay memory slowly grows with every new address.** The per-address rate maps (`newConns`, `unknownCodes`, `blocked`) are never cleaned; on a public relay scanned by bots this grows forever. | `Relay.java:60-63`, `sweep()` only walks rooms (115-130) | XS: drop empty and expired entries in `sweep()` |
| S5 | **Per-address limits can be dodged behind some proxies.** With `--trust-proxy true` the relay trusts the *first* `X-Forwarded-For` entry, which the client can write itself on hosts that append rather than replace it. Caddy replaces it by default; Fly provides `Fly-Client-IP`. | `Relay.java:142-150` | XS: take the last entry, or a configurable header (`--client-ip-header Fly-Client-IP`) |
| S6 | **Only one relay address; no automatic fallback.** If it is down, online codes stop. | `OnlineHost.defaultRelay()`, `views/online.js` | S: allow `relay=wss://a,wss://b`; host tries in order and the code carries which one (or friends try both) |
| S7 | **Rematch keeps every friend's deck.** No way back to the lobby to swap decks (what Arena players praise). | `MULTIPLAYER.md` step 6, `table.js:2629` | M |
| S8 | **Host screen doesn't show the Tailscale address** (100.x is not "private" to Java), and doesn't mention Tailscale when no relay is set. | `OnlineHost.java:147` | XS-S |
| S9 | **No chat from inside the game.** Friends' messages show up in the log, but the table has no way to send one (the lobby has quick phrases). | `table.js:594` receive only; `lobby.js:96` send | S |
| S10 | **Privacy note about the relay operator.** `PRIVACY.md:16` says what is sent; it should also say plainly that whoever runs the relay could read deck lists and game views (no end-to-end encryption), as `MULTIPLAYER.md:91-93` already does. | `PRIVACY.md:16` | XS |

### Later

| ID | Gap | Effort |
|---|---|---|
| L1 | Spectators (watch-only seat, maybe with a delay). The token design makes this a clean addition. | M |
| L2 | Online join for friends **without Proliferate**: a static `join.html` on a public HTTPS page (e.g. GitHub Pages) that connects to the relay. Today the browser guest works only on a home network or Tailscale. | M |
| L3 | Relay on Java virtual threads (two OS threads per connection today) for more connections per small machine. | S |
| L4 | Accept `wss://host/CODE` in the Join box, so free tunnels (Cloudflare quick tunnel, Tailscale Funnel) work without a relay. Quick tunnels are documented as "testing and development" only ([Cloudflare](https://developers.cloudflare.com/cloudflare-one/networks/connectors/cloudflare-tunnel/do-more-with-tunnels/trycloudflare/), 2026-12-03). | XS-S |
| L5 | WebRTC peer-to-peer (part 3). | L |
| L6 | Public lobby / matchmaking, reports and blocks. Needs moderation, which a donation project should avoid at first. | L |
| L7 | Keep the host PC from going to sleep while hosting a game (Windows sleep ends everyone's game). | S |

---

## Part 6. README section: how to play with a friend (today's build)

Paste-ready. It describes the build as it is now (no relay address shipped). When a relay ships, the "Online code"
part becomes the first option and the Tailscale part becomes "if online codes don't work".

```markdown
## Play with a friend

One player hosts; their computer runs the game. Friends play from their own Proliferate (or just a web browser on
the same network). Empty seats are filled by the AI.

### On the same Wi-Fi or router
1. Host: open **Play with friends > Host a game**, choose the format, your deck and the seats, keep **Home network**
   ticked, and press **Open the room**.
2. If Windows asks about "OpenJDK Platform binary", allow it (this is Proliferate's built-in Java).
3. Send your friend the address shown, for example `192.168.1.20:7780/K7QP4M`.
4. Friend: open **Play with friends > Join a game**, paste the address and press **Join**. Pick a deck, press
   **Use this deck**, then **I'm ready**. (No Proliferate? Open the link the host's screen shows, like
   `http://192.168.1.20:7780/r/K7QP4M`, in a browser.)
5. Host: press **Start the game**.

### In different houses (free, with Tailscale)
Online room codes need a relay server, which isn't set up yet in this version. Until then, use Tailscale, a free app
that puts your two computers on a private network:
1. Both install Tailscale from tailscale.com and sign in.
2. Host: in the Tailscale admin page, share your computer with your friend (Machines > your PC > Share), or invite
   them. Friend: accept the link.
3. Host: click the Tailscale icon and note your address, which starts with `100.`.
4. Host: open the room as above, then send `100.x.y.z:7780/K7QP4M` (your Tailscale address and the room code).
5. Friend: join with that address as above.
6. If it doesn't connect, allow Proliferate's Java in Windows Firewall on Public networks too.

### Good to know
- Each player sees only their own hand. The game waits for whoever has to decide and shows who that is.
- If a friend's connection drops, it reconnects by itself. Someone away for more than 3 minutes concedes.
- For a rematch, the host presses Play again; everyone keeps their deck.
- Everyone should use the same version of Proliferate.
- Only the host's room code and seat tokens let people in. Share the code only with people you want at the table.
```

---

## Verified OK (read in code and docs; nothing was run)

- Relay protocol and limits in `MULTIPLAYER.md` match `Relay.java` (frame sizes, 8 guests, 500 rooms, 16/30 per
  address, 20 unknown codes then 10-minute block, 12 h / 30 min / 2 min room expiry, 8 MB queue cap, `/health`).
- Host relay link retries with backoff 2 -> 30 s and re-registers the same code and key; a relay restart is survivable
  inside the 3-minute grace (`OnlineHost.java:1239-1353`, `Relay.java:253-262`).
- "Code taken" on the relay: the host picks a new code automatically while nobody has joined (`OnlineHost.java:1293-1300`).
- The Join box accepts any host name or IP with a port, so Tailscale `100.x` addresses and MagicDNS names work today
  (`common/lobby.js:33`); it forces `ws://` and port 7780 by default, which rules out `wss://` tunnels (L4).
- No relay address in `release.properties`; the app then says online codes are off and points to the home network
  (`views/online.js:56, 110, 318`; `lobby.js:20`).
- Guest messages are rate-limited per connection (20/s, lookups 3/s, chat 0.5/s, decks 0.2/s) and capped at 64 KB
  (`OnlineHost.java:678, 695`); only own-seat game messages are forwarded (`OnlineHost.java:804-817`).
- In-game "waiting for" display, incoming chat in the log and "Waiting for the host" on friends' Play again exist
  (`table.js:593-594, 2629`), so the "Notes for other parts of the app" items 1, 2 and 4 in `MULTIPLAYER.md` are done.
- The friend's own app keeps its local server alive during a remote game (the shell polls every 5 s, `shell.js:239`),
  so idle-exit does not end the friend's app mid-game.
- `PRIVACY.md:16` lists the relay as a destination for game, room code, names and decks.
- Bandwidth figures come from `docs/QA-R14/perf.md` 1.2 (measured); all per-game and per-month traffic figures in
  this document are estimates derived from them.
