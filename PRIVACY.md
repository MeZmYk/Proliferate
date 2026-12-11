# Privacy

Proliferate has **no account, no analytics, no ads and no tracking**. Your decks, results and settings stay on your
computer (`Documents\Proliferate`, and `%LOCALAPPDATA%\Proliferate` for the window profile and update files).

## When it uses the network

| What | Where it connects | When | What is sent |
|---|---|---|---|
| Card images | `api.scryfall.com`, `cards.scryfall.io` | whenever a card is shown | the card's name or set/number (an ordinary image request) |
| Card prices (Deck Lab) | `api.scryfall.com` | when you ask for prices / upgrade suggestions | the card names of that deck |
| Game Changer list refresh | `api.scryfall.com` | when you press refresh in the bracket view | a fixed search |
| Online deck insights (combos, synergy) | `backend.commanderspellbook.com`, `api.scryfall.com`, `data.scryfall.io` | only when you switch on online insights in the Deck Lab | the deck's card names |
| App updates | `github.com`, `api.github.com`, GitHub's download servers | a check about once a day, a download only when you choose | nothing but the request (version check) |
| Card updates | `api.github.com`, `raw.githubusercontent.com` (Forge's public repository) | a background check, an install when you choose (or if you turned on automatic card installs) | nothing but the requests |
| Play with friends | your friends' computers on your home network, the relay set in Online rooms, or (with "Let friends join over the internet") your friends' computers over the internet | only while you host or join a room | the game, room code, player names you typed, the decks used, and your Proliferate version (so both sides can tell when one needs an update) |
| Links you click (Scryfall, EDHREC, Commander Spellbook, Ko-fi) | your browser opens the site | only when you click | what the site receives from any visit |

**Online rooms and the relay.** Game messages through a relay are not end-to-end encrypted: whoever runs the relay
could read what passes through it, including the deck lists sent in the lobby, the player names and each player's
view of the game (never your files). `wss://` keeps them private on the way, but not from the relay itself. The relay
is the one that comes with Proliferate or the one typed in Play with friends > Online rooms: only type in a relay you
trust. Home-network games stay between your computers.

**Let friends join over the internet (UPnP).** When you switch it on, Proliferate asks your own router (on your home
network) for your public internet address and to forward one port to your PC while the room is open; nothing else
leaves your home network except your friends' game traffic, which goes straight between their computers and yours
(no relay, no outside service, no "what's my IP" site). Your friends see your public internet address in the invite,
as they would for any direct connection. The address is shown on your screen but not written to the log. The forward
is removed when the room closes or the app quits (otherwise your router drops it within an hour).

The requests carry a plain user agent such as `Proliferate/<version>` and never include personal data. The sites
above have their own privacy policies. Logs (`home\logs\server.log`) stay on your computer unless you attach them to
a bug report.
