# Deck data sources for Deck Lab "scan on import" (research, 2026-12-10)

Goal from the owner: import a deck and Proliferate scans it automatically, showing its **bracket**, the deck's
**value**, **how to make it better** (cards that fit its commander and style) and **upgrade costs**, "accurate, like
EDHREC". EDHREC itself is off the table without written permission (docs/NEXT-UP-PAUSED-WORK.md section 0.1), so this
file lists the legitimate sources, their terms, and a recommended architecture.

All pages below were read on **2026-12-10**. Quotes are short excerpts (under 15 words). Where a page could not be
read (blocked to automated readers), that is said plainly and nothing is assumed.

---

## 0. Summary

| Source | What it gives | Automatic on import? | Verdict |
|---|---|---|---|
| Scryfall API + bulk data | Card data, daily prices (USD/EUR/TIX), `edhrec_rank`, `game_changer`, `all_parts`, buy links, EDHREC link, Tagger oracle tags | Yes (few requests, User-Agent, 24 h cache, 429 back-off) | **ALLOWED** |
| MTGJSON | AllPrices / AllPricesToday (TCGplayer, Card Kingdom, Cardmarket, Cardsphere, Cardhoarder; retail + buylist), AllPrintings, 206 Commander precon decklists | Yes, but use as a daily/weekly file, not per deck | **ALLOWED** (MIT) |
| Commander Spellbook | find-my-combos, estimate-bracket (with per-card Game Changer / mass land denial / extra turn flags), combo bulk file | Yes ("a few HTTP calls per user interaction", 80/min) | **ALLOWED** (MIT, credit + link) |
| Archidekt | Public decks (undocumented JSON) | No | **NOT ALLOWED** without written permission (Terms forbid automated queries). Same owner as EDHREC |
| Moxfield | Public decks (no public API) | No | **NOT ALLOWED** without permission (no public API; terms page unreadable to us) |
| TappedOut | Decks | No | **NOT ALLOWED** (Terms forbid robots/crawlers) |
| MTGGoldfish | Decks, metagame, prices | No | **NOT ALLOWED** (personal non-commercial; no reproduction) |
| TopDeck.gg | cEDH/EDH tournament standings + decklists | Not from the client (key must stay private) | **ALLOWED only as an owner-run build-time job** with attribution; confirm with TopDeck first |
| EDHTop16 | cEDH commander/card stats | No | **NOT USABLE**: GraphQL now accepts only persisted (site-internal) queries |
| Kaggle / Hugging Face / GitHub | No permissive Commander decklist corpus found | n/a | Only MTGJSON precons (MIT) and an MIT cEDH deck *index* |
| TCGplayer API | Prices | No | **CLOSED** to new developers |
| Card Kingdom | Prices | No public API | Use **via MTGJSON** only |
| EDHREC | Themes, synergy, inclusion | No | **Needs written permission** (email in section 7) |

**Plan in one line:** Scryfall (card facts, Game Changers, daily prices, popularity) + Commander Spellbook (combos,
bracket cross-check) + MTGJSON (multi-vendor price fallback, precon corpus) + Forge's bundled Commander deck data
(commander-specific inclusion and lift) + our own role/style analysis, all behind one Settings switch
**"Online deck insights"**, cached on disk and fully usable offline. EDHREC data only if they say yes.

---

## 1. Scryfall

Pages: https://scryfall.com/docs/api , https://scryfall.com/docs/api/rate-limits ,
https://scryfall.com/docs/api/bulk-data , https://scryfall.com/docs/api/cards , https://scryfall.com/docs/syntax ,
live check of https://api.scryfall.com/bulk-data and `/cards/search?q=is:gamechanger` (2026-12-10).
(Scryfall's doc pages return 403 to the WebFetch tool; they were read with a plain HTTP client sending a named
User-Agent.)

### What it gives
- **Card object** (https://scryfall.com/docs/api/cards):
  - `edhrec_rank`: "This card's overall rank/popularity on EDHREC. Not all cards are ranked." This is a single
    global popularity rank across all Commander decks, not per commander. Scryfall publishes it, so using it under
    Scryfall's terms is fine. Live sample: Ad Nauseam `edhrec_rank` 1357.
  - `game_changer` (Boolean): "True if this card is on the Commander Game Changer list".
  - `prices`: `usd`, `usd_foil`, `usd_etched`, `eur`, `eur_foil`, `eur_etched`, `tix` (strings, daily).
  - `all_parts`: Related Card objects (tokens, meld parts, combo pieces such as "meld", "token", "combo_piece").
  - `related_uris.edhrec`: a ready-made EDHREC link per card (e.g. `https://edhrec.com/route/?cc=Ad+Nauseam`). Use it
    for the "Open on EDHREC" button.
  - `purchase_uris`: TCGplayer / Card Kingdom / Cardmarket / Cardhoarder links ("Omitted if the card is
    unpurchaseable"). These carry Scryfall's own affiliate tags; using them as-is supports Scryfall.
  - `penny_rank`, `color_identity`, `legalities.commander`, `oracle_id`, `cmc`, `type_line`, `oracle_text`, `keywords`.
- **Search** `is:gamechanger` (syntax page: "Cards that are Commander Gamechangers can be found using is:gamechanger").
  Live result: **53 cards** on 2026-12-10.
- **Bulk data** (https://api.scryfall.com/bulk-data, gzipped JSONL, compressed sizes on 2026-12-10):
  - `oracle_cards` 25.6 MB: one card per Oracle ID (the "most up-to-date recognizable version"), with prices,
    `edhrec_rank`, `game_changer`. Best single file for Proliferate.
  - `default_cards` 81.4 MB: every English printing (needed only for "cheapest printing" prices).
  - `oracle_tags` 6.2 MB: community Tagger tags (e.g. ramp, removal, card draw style tags). Very useful for roles.
  - `rulings` 5.5 MB, `art_tags` 13.7 MB, `unique_artwork`, `all_cards` (408 MB, not needed).

### Terms (https://scryfall.com/docs/api, read 2026-12-10)
- Purpose: data is free "for the primary purpose of creating additional Magic software".
- "You may not \"paywall\" access to Scryfall data." (Proliferate is free: OK.)
- "You may not simply repackage, republish, or proxy Scryfall data." Proliferate adds analysis, so OK; do not re-serve
  the raw files to other machines (for example from a multiplayer host).
- "You may not use Scryfall logos" in a way implying endorsement. Use a plain-text credit, no logo.
- Every request: "must include a User-Agent header and an Accept header", accurate to the app (e.g.
  `Proliferate/<version>`), not a library default.
- Footer: prices are "daily estimates"; "Absolutely no guarantee is made for any price information."
- No API key.

### Rate limits and caching (https://scryfall.com/docs/api/rate-limits)
- `/cards/search`, `/cards/named`, `/cards/random`, `/cards/collection`: "2/second (500ms)". `/cards/manifest`: 10 per
  minute. Everything else: 10/second.
- File origins on `*.scryfall.io` "do not have rate limits" (bulk downloads).
- A 429 limits access for 30 seconds; "It is not acceptable to ignore HTTP 429 responses."
- Cache "at least for 24 hours". "We only update prices for cards once per day."
- For many lookups, "you must use the bulk data files".
- Bulk page: bulk prices are "dangerously stale after 24 hours"; use them for "a general estimate of card value";
  gameplay data: "once per week or right after set releases" is enough. Bulk is built "once every 12-24 hours".
- `/cards/collection`: at most 75 identifiers per request (already implemented in `OptimizerPrices.java`).

### May a free desktop app call it automatically on import?
**Yes**, with: the Settings switch on, accurate User-Agent + Accept, at most 2 `/cards/collection` calls per
100-card deck (550 ms apart, as `OptimizerPrices.java` already does), 429 back-off, 24 h disk cache, credit line
"Card data and prices from Scryfall (daily estimates)" with a link. For upgrade-candidate prices (hundreds of cards)
use the `oracle_cards` bulk file, not per-card calls.

---

## 2. MTGJSON

Pages: https://mtgjson.com/license/ , https://mtgjson.com/downloads/all-files/ ,
https://mtgjson.com/data-models/price/price-formats/ , https://mtgjson.com/data-models/deck/ , live
`https://mtgjson.com/api/v5/Meta.json` (version 5.3.0+20261210) and file headers.

### What it gives (sizes = gzip, 2026-12-10, all rebuilt daily around 06:14 UTC)
- **AllPricesToday.json.gz** 5.7 MB: today's prices per card UUID. **AllPrices.json.gz** 151 MB: last 90 days
  ("the past 90 days").
- Providers (Price Formats model): paper `cardkingdom`, `cardmarket`, `cardsphere`, `tcgplayer`; MTGO `cardhoarder`.
  The Price List model splits **retail** and **buylist**, normal/foil/etched, keyed by date, with a currency.
- **AllPrintings** 186 MB, **AtomicCards** 52.8 MB (card text keyed by name; needed to map UUIDs to names).
- **Decks**: `DeckList.json` lists 3,169 product decks; **206 are type "Commander Deck"** (official precons), with
  `commander`, `mainBoard`, `releaseDate`. Individual deck files are downloadable one by one (the full
  `AllDeckFiles.tar.gz` is 264 MB).

### Terms
- Licence: MIT, applied to "this website and its content" (https://mtgjson.com/license/). Grant text: "Permission is
  hereby granted, free of charge, to any person obtaining a copy". The MIT notice must be kept (put it in the app's
  third-party notices).
- No API key. No published rate limit was found; treat it as a file host: download at most once a day.
- Price data carries no extra restriction on the licence page (checked 2026-12-10).

### Automatic on import?
Not per deck. Use it as (a) a **daily file** (AllPricesToday, 5.7 MB) when the user wants Card Kingdom / Cardmarket /
buylist prices or Scryfall lacks a price, and (b) a **build-time** source: bundle the 206 Commander precon lists
(a few MB) with each release as an extra deck corpus.

---

## 3. Commander Spellbook

Pages: https://commanderspellbook.com/about/ , https://backend.commanderspellbook.com/ , the OpenAPI schema at
https://backend.commanderspellbook.com/schema/ (API version 7.6.1), GitHub API for
`SpaceCowMedia/commander-spellbook-backend` (licence MIT, last push 2026-12-11).

### Endpoints worth using
- `POST /find-my-combos` (text/plain decklist or JSON): returns `included`, `almostIncluded`,
  `almostIncludedByAddingColors`, `includedByChangingCommanders`, etc., i.e. combos in the deck and combos one card
  away (great "upgrade" ideas).
- `POST /estimate-bracket` (text/plain or JSON; query `unknown_commanders`): returns `bracketTag` (enum R Ruthless,
  S Spicy, P Powerful, O Oddball, C Core, E Exhibition, B Banned), `cards` (each with `gameChanger`,
  `massLandDenial`, `extraTurn`, `banned`) and `combos`. Live test (Krenko + 3 cards) returned `bracketTag` "E".
  The tags are Spellbook's own scale; mapping them to Wizards' brackets 1-5 is our approximation.
- `POST /card-list-from-text`, `GET /card-list-from-url` (parses a deck URL on their side), `GET /variants/?q=...`
  (combo search; each variant has `popularity`, `prices`, `salt`), `GET /cards/`.
- **Bulk**: `https://json.commanderspellbook.com/variants.json.gz` (35.1 MB on 2026-12-10), "refreshed periodically".

### Terms (from the schema header and about page)
- About page: "completely free and open source under the MIT license". No terms-of-use page exists.
- API guidance: "Make sparse, unauthenticated requests"; "a few HTTP calls per user interaction".
- "80 requests per minute should be a safe rate"; clients must handle 429.
- "Name your service, optionally with a version, in the User-Agent header."
- "Please credit us, and link back to https://commanderspellbook.com".
- Bulk: "Please do not use this API to export the whole dataset"; fetch the bulk file "on a schedule of your own".
- No API key.
- Ownership note: Commander Spellbook is part of Space Cow Media (EDHREC's company), per Space Cow Media's own
  announcements (https://commandersherald.com/tag/space-cow-media). Its API terms are explicit and permissive anyway.

### Automatic on import?
**Yes**: 2 calls per import (`estimate-bracket`, `find-my-combos`), cached by deck-content hash for 7 days, credit line
"Combos from Commander Spellbook" with a link. Optionally the weekly bulk file for fully offline combo detection.

---

## 4. Public decklist sources (for commander-specific inclusion and synergy)

EDHREC's method: synergy = (% of this commander's decks running the card) minus (% of all decks of that colour
identity running it). That needs a large, permitted decklist corpus. Findings:

### 4.1 Archidekt: NOT ALLOWED without written permission
- Terms https://archidekt.com/terms (effective September 07, 2018), section 3.1 forbids using the site "to generate
  automated searches, requests, or queries to the Site"; section 2.2: "no part of the Site may be copied, reproduced,
  distributed, republished"; licence "solely for your own personal, noncommercial use".
- There is an undocumented read API (`archidekt.com/api/decks/<id>/`). A forum post about 7 years old
  (https://archidekt.com/forum/thread/40353) said the API was "open and public (as far as reading is concerned)" and
  asked for a link back, but also warned they may "lock down the API entirely". An old forum comment does not
  override the current Terms.
- Archidekt merged with EDHREC under Space Cow Media (https://edhrec.com/articles/archidekt-founder-and-gamemaker-andy-grimm-cassidy-atl),
  and Archidekt deck data already feeds EDHREC. **Ask both in the same permission email** (section 7).
- robots.txt only blocks a few paths, but robots.txt does not override the Terms.
- Data volume: very large (EDHREC reports about 10 million unique decks across its sources over two years).

### 4.2 Moxfield: NOT ALLOWED without permission
- No public API or developer documentation found. The moxfield-public GitHub README covers none. A GitHub issue
  (secondhand) describes access via a user-agent that Moxfield support whitelists.
- Moxfield's Terms page (moxfield.com/help/terms-of-use and www.moxfield.com/terms-of-service) returned **403** to
  our reader, so its wording could not be checked on 2026-12-10. Treat as not permitted; if wanted, ask Moxfield
  support for written permission.

### 4.3 TappedOut: NOT ALLOWED
- https://tappedout.net/terms-of-use/ (dated May 2018), section 2(e)(ii): no gathering content by "any robot, bot,
  spider, crawler"; no reproduction; no commercial use. No API.

### 4.4 MTGGoldfish: NOT ALLOWED
- https://www.mtggoldfish.com/policies/terms-of-use (Version 1.1, updated Mar. 17, 2016): "intended solely for
  personal, non-commercial use"; may not "reproduce ... publish, transmit, distribute". Footer: content "may not be
  used or reproduced without consent". The FAQ (https://www.mtggoldfish.com/faq) only allows using their graphs in
  articles with credit. No API.

### 4.5 TopDeck.gg: ALLOWED only as an owner-run, build-time job (confirm first)
- Docs https://topdeck.gg/docs/tournaments-v2 and Developer Terms https://topdeck.gg/developer-terms (effective
  October 27, 2026).
- Free API, free key required in the `Authorization` header. Must "show a visible credit and link to TopDeck.gg
  where users see the data" (section 6.1); suggested text "Data provided by TopDeck.gg".
- Rate limits per key: 50/min for single-tournament reads, 100/min for others, 5/min for tournament search POST,
  1,000,000 document reads per UTC day; 429 when exceeded. "cache responsibly"; keep data "only as long as they need
  it"; do not "Sell, license, rent or otherwise commercialize API Data".
- Decklists only "when tournament has ended" or the organiser enabled "Show Decks". Filter `format=EDH`.
- **Key handling rules out client calls**: keep your key "out of browsers, mobile apps and public code"; "Don't share
  keys". A key embedded in a distributed desktop app is a shared, public key. So Proliferate cannot call TopDeck from
  users' machines.
- What is possible: the owner (with his own key, created by him, not by an agent) runs a small offline tool before a
  release that turns finished EDH tournament decklists into **aggregated** per-commander card frequencies (no player
  names), ships that table, and shows "cEDH data provided by TopDeck.gg" with a link. The terms are silent on
  aggregates; send TopDeck a short note to confirm before shipping. Volume: cedhstats (https://cedhstats.org/about)
  reports roughly 300,000 entries, 42% without commander data.

### 4.6 EDHTop16: NOT USABLE
- https://edhtop16.com/llms.txt (dated 2025-01-03) advertises a public GraphQL API ("no authentication required",
  "Rate limits apply for fair usage"), no terms, no licence statement.
- Live test on 2026-12-10: the endpoint answers "Only persisted queries are allowed in production. Plain text queries
  are disabled." So third parties cannot send their own queries. Its data comes from TopDeck.gg tournaments anyway.
  Use plain links to edhtop16.com for cEDH commanders.

### 4.7 Kaggle / Hugging Face / GitHub
- No permissively licensed Commander decklist corpus was found (searches on Kaggle, Hugging Face, GitHub).
- Hugging Face has card-only datasets (e.g. MechaCroc/magic-the-gathering from MTGJSON) and a Pauper dataset
  (vedalken/paupergeddon-decklists, MIT, 4.95k rows, not Commander).
- `cEDH-Decklist-Database/cEDH-Decklist-Database` (MIT): a curated *index* of cEDH decks with links (lists live on
  external deck sites, so the cards themselves are not MIT data).
- `taw/magic-preconstructed-decks-data`: no licence declared, so not usable (MTGJSON precons cover the same).
- A large EDHREC snapshot used in a blog analysis (jordanpruett.github.io) was private, not a public dataset.

### 4.8 What we can legally use as a corpus today
1. **Forge's bundled Commander deck data** `res/deckgendecks/Commander.dat` (6.9 MB, ships with the GPL Forge
   engine, already used by `bridge/src/mtgar/bridge/OptimizerPool.java`, lines 20-26, labelled "Forge deck data").
2. **MTGJSON Commander precons** (206 decks, MIT).
3. **Scryfall `edhrec_rank`** as a global popularity prior (no per-commander data).
4. **Commander Spellbook combos** (`popularity` per combo).
5. Later, if granted: EDHREC / Archidekt data, TopDeck aggregates.

---

## 5. Price sources besides Scryfall / MTGJSON

- **TCGplayer API: closed.** https://docs.tcgplayer.com/docs/getting-started: "We are no longer granting new API
  access at this time." Its API terms also bar collecting prices by automated means outside the API
  (https://help.tcgplayer.com/hc/en-us/articles/360061115874, 403 to our reader; summarised from search results).
  Not usable. TCGplayer prices still arrive legitimately through Scryfall `prices.usd` and MTGJSON `tcgplayer`.
- **Card Kingdom:** no public developer API or documented price feed found. Card Kingdom retail and buylist prices are
  available legitimately through **MTGJSON** (`paper.cardkingdom`). Do not scrape cardkingdom.com.
- **Cardmarket / Cardsphere / Cardhoarder:** through MTGJSON and Scryfall (`eur`, `tix`). Cardmarket's own API needs
  an account and approval (out of scope: no sign-ups).
- **"Real-time" prices:** no legitimate free source updates more than daily. Show "today's prices (daily
  estimates)" with the date, and "Buy" buttons via Scryfall `purchase_uris` for the live store price.

---

## 6. EDHREC: partnership / data-licensing route

- Terms https://edhrec.com/terms (effective August 06, 2024): no API; forbids "automated searches, requests, or
  queries"; "reserve all rights not granted". No licensing programme is published (FAQ and Contact pages name none).
- Contact: https://edhrec.com/contact lists a form and the generic company address **contact@edhrec.com**.
  (Correction for `docs/edhrec-pitch/README - how to send.md` step 2, which says EDHREC lists no general address.)
- Who displays EDHREC data by agreement:
  - **Archidekt**: partnership announced 2019-04-08 ("share data and work on more integrations"); in-editor EDHREC
    recommendations panel; now the same company (Space Cow Media).
  - **Scryfall**: publishes `edhrec_rank` and EDHREC links on every card ("An EDHREC Powered Scryfall",
    https://edhrec.com/articles/news-an-edhrec-powered-scryfall).
  - **Card Kingdom** (2017, pricing and purchase links) and **Cardmarket** (2026-02-10, EU prices)
    (https://edhrec.com/articles/tag/partnership).
  - Space Cow Media also owns Commander Spellbook and Cardsphere.
- So a permission request is reasonable. One email can cover EDHREC and Archidekt (same company). An earlier draft
  exists in `docs/edhrec-pitch/EMAIL.txt`; the version in section 7 adds Archidekt, the cache/rate numbers and the
  offline fallback. Do not include personal data or personal links in what agents prepare; the owner fills the
  placeholders.

---

## 7. Permission-request email (for the owner to send)

Send to: contact@edhrec.com (or the form at https://edhrec.com/contact).

**Subject:** Permission request: EDHREC (and Archidekt) data in Proliferate, a free Commander app

> Hi EDHREC team,
>
> I make Proliferate, a free desktop app for playing Commander against AI opponents and testing decks. It has no
> ads, no paid features and no subscriptions; it runs on voluntary donations only.
>
> Its Deck Lab scans a player's deck and suggests upgrades. EDHREC is the best resource for what actually works with
> a commander, and your Terms rightly require permission before an app uses your data, so I'm asking first.
>
> What I'd like to show, only for the commander of the deck a player opens:
> - its themes, and card synergy and inclusion percentages.
>
> How it would work:
> - Fetched on demand when a player opens a deck for that commander, never in bulk or ahead of time.
> - Cached on the player's computer (for example 7 days per commander), at most one request every few seconds,
>   behind an "Online deck insights" setting the player can turn off.
> - Credited "Data from EDHREC" with a link to that commander's EDHREC page next to every number, so players are
>   sent your way.
> - Used only inside the app; never resold, republished or shared elsewhere.
>
> If you'd prefer something else (a specific endpoint, a key, a lower rate, different wording, a data file, or
> anything you need), I'll follow it exactly. Since Archidekt is part of the same family, I'd also be grateful to
> know whether public Archidekt decklists could be used the same way, for our own commander statistics, credited to
> Archidekt.
>
> If the answer is no, that's completely fine: Proliferate will keep using its own estimates and linking to your
> pages.
>
> Screenshots are attached. Thank you for considering it, and for everything EDHREC does for the Commander community.
>
> Best regards,
> [OWNER NAME]
> Proliferate
> [PROJECT CONTACT EMAIL]
> [PROJECT PAGE LINK]

Optional short note to TopDeck.gg (only if the owner wants the cEDH aggregate in 4.5): "Proliferate, a free
donation-only Commander app, would like to ship per-commander card frequencies computed from finished EDH events
(no player data), credited 'cEDH data provided by TopDeck.gg' with a link, refreshed each release. Is that within
your Developer Terms?"

---

## 8. Recommended architecture

### 8.1 Settings and notice
- New Settings switch **"Online deck insights"** (default **off** until the one-time notice is answered).
- One-time notice the first time a deck is imported or Deck Lab opens: "Proliferate can look up card prices, combos
  and Game Changers online (Scryfall, Commander Spellbook, MTGJSON). It sends card names only, never your account
  or files. Turn on? You can change this in Settings." Buttons: Turn on / Not now.
- All network code goes through one gate (`isOnlineInsights()`), one User-Agent (`Proliferate/<version>`), one
  429/back-off helper. When off: zero requests; everything below falls back to bundled or cached data.

### 8.2 What runs automatically on import (switch on)

| Step | Source | Requests | Cache |
|---|---|---|---|
| Deck prices (value) | Scryfall `/cards/collection` | 2 per 100 cards, 550 ms apart | 24 h per card (existing `optimizer-prices.json`) |
| Bracket cross-check + Game Changer / MLD / extra-turn flags + combos | Commander Spellbook `estimate-bracket` | 1 | 7 days per deck-content hash |
| Combos in deck and one card away | Commander Spellbook `find-my-combos` | 1 | 7 days per deck-content hash |
| Card facts for candidates (`edhrec_rank`, `game_changer`, prices) | Scryfall `oracle_cards` bulk | 1 download (25.6 MB) only if the local copy is older than 24 h; in the background | Keep last good copy forever for offline; refresh at most daily |
| Role tags | Scryfall `oracle_tags` bulk | 6.2 MB, weekly | 7 days |
| Extra vendor prices (Card Kingdom, Cardmarket, buylist) | MTGJSON `AllPricesToday` | 5.7 MB, on request only ("More price sources") | 24 h |

Total per import: about 4 small API calls plus at most one daily background download. Never block the UI: show the
local analysis immediately and fill prices/combos in as they arrive.

### 8.3 What ships with each release (offline baseline)
- Forge `Commander.dat` (already bundled).
- MTGJSON 206 Commander precons (compact JSON, a few MB), built by a tool script at release time.
- A compact card index from Scryfall `oracle_cards` (name, oracle_id, colour identity, `edhrec_rank`,
  `game_changer`, legality, last price, price date) so a fresh offline install still has Game Changers and rough
  values. Scryfall allows caching; this is not republishing because it ships inside the app as part of added value.
  Keep it out of any public download other than the app itself.
- Optional: Commander Spellbook `variants.json.gz` reduced to two- and three-card combos (MIT; credit), for offline
  combo detection.

### 8.4 Offline behaviour
- Bracket: local rules (Game Changer count from the card index, mass land denial / extra turns from our
  RealCurve/Optimizer role readers, combos from the bundled reduced combo list). Label "Offline estimate".
- Value: last cached prices with "Prices from <date> (offline)". No price: "price unknown", excluded from totals with
  a count.
- Upgrades: Forge + precon corpus + roles + popularity prior; same UI, "Our estimate" label.

### 8.5 Computing our own synergy (EDHREC-style, from permitted data)
For commander C with colour identity I and candidate card X (Commander-legal, inside I):

1. **Inclusion** `inc(X|C)` = decks of C running X / decks of C, from Forge `Commander.dat` + MTGJSON precons.
2. **Baseline** `base(X|I)` = decks of **any commander with identity I** (or containing I's colours and X's colours)
   running X / those decks. Today `OptimizerPool.lift()` uses the all-commander share ("usual"); switch it to the
   colour-identity baseline to match EDHREC's definition.
3. **Shrinkage** for small samples: `inc' = (k + a*base) / (n + a)` with `a` about 10, so a commander with 4 decks
   does not get 100% scores.
4. **Synergy** `syn = inc' - base`.
5. **Blend** into one fit score (0-100) when sample sizes are small or the commander is missing from the corpus:
   - 0.40 x synergy (scaled), weight shrinks to 0 when `n` < 3;
   - 0.25 x role/style fit: Scryfall oracle tags + our role reader vs the chosen style profile from
     `OptimizerStyles.java` (e.g. a tokens deck values "token maker", "anthem");
   - 0.15 x commander text match: shared creature types, keywords, mechanics named in the commander's rules text
     (already used by `Optimizer` styles);
   - 0.10 x combo with the commander or a deck card (Commander Spellbook, weighted by combo `popularity`);
   - 0.10 x popularity prior from Scryfall `edhrec_rank` (`1 - log(rank)/log(maxRank)`), so staples rank above
     obscure cards when everything else is equal.
6. Show "With this commander: 34% of sample decks (Forge + precons, n=12)" only when `n` >= 5; otherwise show the
   blended "fit" with its reasons. Never call any of it "EDHREC".
7. If EDHREC permission arrives: replace steps 1-4 with EDHREC's numbers for that commander (credited and linked),
   keep 5 for the style filter.

Honest limit: Forge's sample is small next to EDHREC's millions of decks, so per-commander inclusion is a rough
estimate for popular commanders and missing for new ones. The blend keeps suggestions sensible; "accurate like
EDHREC" for inclusion percentages needs EDHREC's or Archidekt's permission.

### 8.6 Bracket
- Primary: our local estimate (Game Changers from Scryfall `game_changer`, mass land denial, extra turns, two-card
  combos, tutors) as today.
- Cross-check: Commander Spellbook `estimate-bracket` tag; show both when they differ ("Our estimate: 3. Commander
  Spellbook: Powerful").

### 8.7 Credits panel (Deck Lab footer and About)
"Card data and prices from Scryfall (daily estimates)" (link); "Combos from Commander Spellbook" (link); "Price data
from MTGJSON (MIT)" (link + licence in third-party notices); "Deck data from Forge" (GPL notice already present);
"cEDH data provided by TopDeck.gg" only if 4.5 is done; "Open on EDHREC" links via `related_uris.edhrec`.

### 8.8 Effort estimates (one developer, days)

| Item | Days |
|---|---|
| Settings switch, one-time notice, network gate, shared User-Agent/back-off helper | 0.5-1 |
| Scryfall `oracle_cards` bulk: background download, stream gzip JSONL, compact index, daily refresh | 1-1.5 |
| Scryfall `oracle_tags` bulk to Proliferate roles (mapping table + tests) | 1-2 |
| Wire existing price lookup to import; value panel with date and unknown-count | 0.5 |
| Commander Spellbook `estimate-bracket` + `find-my-combos` client, cache by deck hash, UI | 1-1.5 |
| Synergy v2 in `OptimizerPool` (colour-identity baseline, shrinkage, blend, reasons) + tests | 2-3 |
| MTGJSON precon corpus tool (release-time) + loader | 1 |
| Release-time compact card index + reduced combo list | 1 |
| Offline labels, credits panel, third-party notices | 0.5 |
| **Core total** | **9-12** |
| Optional: MTGJSON multi-vendor prices on request | 1 |
| Optional: TopDeck build-time aggregate (after TopDeck confirms) | 2 |
| Optional: EDHREC/Archidekt integration (only after written permission, to their conditions) | 2-4 |

---

## 8.9 Implemented (R13, 2026-12-10)

What exists now (API details: docs/APP-API.md > "R13 online deck insights"):
- **Switch and notice**: Settings > "Online deck insights" (next to Card updates), stored as
  `app.settings.onlineInsights` (null until answered; mirrored by prefsync). The Deck Lab shows a one-time notice the
  first time a deck is open ("Turn on" / "Not now"). One gate on the server (`OptimizerOnline.allowed`: the request must
  say `"online": true`); off = no deck-insight request of any kind, cached data only, labelled "Offline estimate".
- **One User-Agent** `Proliferate/<version> (free desktop Commander simulator; Deck Lab)` plus an Accept header, for
  Scryfall and Commander Spellbook. Only card names (and counts) are sent.
- **Scryfall prices** on opening a deck (switch on): `/cards/collection` for the deck (1-2 requests per 100 cards,
  550 ms apart, 429 back-off, 24 h cache), the plan's unpriced suggestions in one more request; deck value shown as
  "Value $X" with "Today's prices" or "Prices from <date>". Basic lands are left out of the value.
- **Scryfall bulk** (background, switch on): `oracle_cards` at most daily, `oracle_tags` at most weekly, kept as compact
  gzip indexes next to records.json for offline use: `edhrec_rank` (popularity prior, shown as "popular in Commander
  (rank N, via Scryfall)"), `game_changer`, a daily USD estimate for every candidate, `purchase_uris`, 23 role tags.
  Measured on 2026-12-10: both downloads and indexes built in a few seconds (2.0 MB + 1.1 MB on disk).
- **Commander Spellbook**: `estimate-bracket` + `find-my-combos`, two calls per deck version, cached 7 days by deck
  hash, 1 s apart, 429 handled. Shown in the Optimize summary (Value · Combos in the deck · one card away, collapsed
  details with links to each combo) and as the cross-check under our bracket ("Commander Spellbook: Ruthless (about
  Bracket 4)"), plus the Overview line "Value $X · Bracket 4 (Commander Spellbook: Ruthless) · 2 combos". Credit and
  links in the Optimize summary. Live check: Firesong v6b = Ruthless, 2 combos, 52 one card away; Irulan budget v5 =
  Ruthless (our estimate Bracket 3), 2 combos, 107 one card away.
- **Synergy v2** ("Our estimate"): corpus = Forge `Commander.dat` + Forge's 184 bundled Commander precons;
  same-colour-identity baseline, shrinkage `a = 10` for inclusion and 30 for thin identities, blend with style fit
  (OptimizerStyles + Tagger role tags), commander-text matches, combo relevance and the `edhrec_rank` prior exactly as
  in 8.5 (weights 0.40 / 0.25 / 0.15 / 0.10 / 0.10).
- **Buy links**: each suggested card has a small "Buy" link to Scryfall's purchase link as-is (TCGplayer first, else
  Card Kingdom / Cardmarket, else a Scryfall search). One function, `buyLink(card, store)` in
  `bridge/web/app/common/insights.js`, is where an affiliate tag would go; a disclosure note sits in its code comment.

Not built yet (from 8.2-8.8): MTGJSON (AllPricesToday vendor prices, the 206-precon corpus: no local copy exists, so
the corpus uses Forge's 184 precons), the release-time bundled card index and reduced combo list (a fresh offline
install has no prices, popularity or tags until insights have been on once), the credits panel in About.

---

## 9. Sources (all read 2026-12-10)
- Scryfall: https://scryfall.com/docs/api , https://scryfall.com/docs/api/rate-limits ,
  https://scryfall.com/docs/api/bulk-data , https://scryfall.com/docs/api/cards , https://scryfall.com/docs/syntax ,
  https://api.scryfall.com/bulk-data
- MTGJSON: https://mtgjson.com/license/ , https://mtgjson.com/downloads/all-files/ ,
  https://mtgjson.com/data-models/price/price-formats/ , https://mtgjson.com/data-models/deck/
- Commander Spellbook: https://commanderspellbook.com/about/ , https://backend.commanderspellbook.com/ ,
  https://backend.commanderspellbook.com/schema/ , https://github.com/SpaceCowMedia/commander-spellbook-backend
- Archidekt: https://archidekt.com/terms , https://archidekt.com/forum/thread/40353 , https://archidekt.com/robots.txt
- Moxfield: https://github.com/moxfield/moxfield-public (terms pages returned 403)
- TappedOut: https://tappedout.net/terms-of-use/
- MTGGoldfish: https://www.mtggoldfish.com/policies/terms-of-use , https://www.mtggoldfish.com/faq
- TopDeck.gg: https://topdeck.gg/docs/tournaments-v2 , https://topdeck.gg/developer-terms , https://cedhstats.org/about
- EDHTop16: https://edhtop16.com/llms.txt , https://edhtop16.com/about , live test of https://edhtop16.com/api/graphql
- Datasets: https://huggingface.co/datasets/vedalken/paupergeddon-decklists ,
  https://github.com/cEDH-Decklist-Database/cEDH-Decklist-Database
- TCGplayer: https://docs.tcgplayer.com/docs/getting-started
- EDHREC: https://edhrec.com/terms , https://edhrec.com/contact , https://edhrec.com/articles/tag/partnership ,
  https://edhrec.com/articles/archidekt-and-edhrec-announce-partnership
- Space Cow Media portfolio: https://commandersherald.com/tag/space-cow-media
