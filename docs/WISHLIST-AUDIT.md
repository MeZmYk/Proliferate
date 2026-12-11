# Wishlist audit: every player complaint and wish vs what Stackwise actually does (2026-12-10)

**Sources.** I checked all 220 rows of `reports/player-feedback-tracker.csv` (F001–F220) against the code, not against the docs. I also used the P0 rows of `reports/Best MTG client research.md`, `docs/OVERNIGHT-SUMMARY.md`, `docs/QA-ROUND4.md` and `docs/TESTER-REVIEW-2026-12-09.md`.

**Path shorthand:**
- `T/` = `bridge/web/app/table/`
- `V/` = `bridge/web/app/views/`
- `C/` = `bridge/web/app/common/`
- `A/` = `bridge/web/app/`
- `J/` = `bridge/src/mtgar/bridge/`
- `E/` = `engine/forge/forge-game/src/main/java/forge/game/`

**Status:**
- **Done:** it's in the code and does what the row asks.
- **Partial:** part of the row is built.
- **Missing:** nothing is built.
- **N/A:** it doesn't apply to a free solo client against AI. This covers online-only rows (Phase 4), the card economy and other clients' modes.
- **In progress:** another worker is building it now.

**Effort:** S is under a day, M is 1–3 days, L is more than 3 days.

**Totals by tracker ID (220):** 74 Done · 58 Partial · 67 Missing (15 of them are the online/Phase-4 group) · 16 N/A · 2 N/A-or-Missing (F206, F216) · 3 In progress. Many tracker "Status" values say "Planned" for things that are now built, and a few say "Built" for things that are only partly done (F087 is one). The table below is the corrected view.

---

## 1. Every tracker row

### Priority and stops
| ID | Complaint / wish | Source | Status | Evidence | Eff |
|---|---|---|---|---|---|
| F001 | Pass key doesn't give priority back for triggers | Arena | Done | `SmartStops.decide` runs at every priority, triggers included. A trigger that targets you stops you: J/SmartStops.java:189-193 | |
| F002 | Tired of Resolve on triggers I can't answer | Arena | Done | `worthResponding` gate: J/BridgeController.java:294-305, J/SmartStops.java:186 | |
| F003 | Pass speed leaks my hand (bluff) | Arena | Missing | The end-step stop needs `worthResponding` (J/SmartStops.java:206-211). No "always pause" bluff option | S |
| F004 | Pass controls hidden / badly explained | Arena | Done | Buttons name their key and say what they do (T/table.js:52-55). Key list in the drawer (T/table.js:1689). Rail markers (T/table.js:1011) | |
| F005 | Sticky full control | Arena | Partial | Only "Every opponent spell and ability" (T/table.js:1664, J/SmartStops.java:200). It doesn't stop at every priority or step, and there's no hotkey | S |
| F006 | Game skips my set stops | Arena, MTGO | Partial | User stops are honoured (J/SmartStops.java:204-213). End turn and Resolve all pass over them by design (J/SmartStops.java:160-184), and the rail doesn't show that | S |
| F007 | Keeps asking with no legal action | Arena | Done | `Verdict.pass("nothing you can do")`: J/SmartStops.java:154 | |
| F008 | Main-2 stop confusing | Arena | Done | Rail is labelled per step (T/table.js:1010-1014). Default end-step stop (J/SmartStops.java:208) | |
| F009 | Next beside pass-turn → misclick | Arena | Partial | Space and E are separate (T/table.js:53-55). No "leave main with plays unused" confirm (spec row 492) | S |
| F010 | Pass-turn doesn't register | Arena | Done | `endTurn()`: T/decide.js:872-880, J/SmartStops.java:160-170 | |
| F011 | Pass-turn that still stops if attacked or targeted | Arena, MTGO, NeoForge | Done | `endTurnInterrupts`: J/SmartStops.java:162-166 | |
| F012 | Keep MTGO's precise control | MTGO, Forge | Partial | Has graded keys, per-step stops, hold and yields. No per-opponent stops, no clear-all key (T/table.js:1826-1836) | M |
| F013 | Stop model opaque | MTGO | Partial | The stop reason is shown (T/decide.js:394-397). The pass reason is worked out (`Verdict.pass`) and then thrown away: J/BridgeController.java:309-312 only adds 1 to `autoPassCount` | S |
| F014 | Auto-pass miscounts mana | Forge | Done | Every option is listed, affordable or not: J/BridgeController.java:313-332 | |
| F015 | See why it auto-passed, take it back | Forge | Partial | Only a count (T/table.js:1736). No reasons, no take-back | S / L |
| F016 | Engine skips steps → regression suite | Forge | Partial | `bridge/scenarios`, `bridge/test`, `test-live.sh` (27 live tests). They don't gate `tools/package-app.ps1` | M |
| F017 | Hold priority | MTGO, Arena | Done | `toggleHold`: T/decide.js:886-891, J/SmartStops.java:172-175 | |
| F018 | Pass until my turn unless it matters | MTGO | Done | E plus `endTurnInterrupts` covers attacks and targets. There's no separate "lethal only" Shift+E | |
| F019 | One key clears all automation | MTGO | Partial | Separate clear buttons: T/table.js:1696-1700, V/settings.js "Forget all". No single key | S |
| F020 | One-click phase-ladder stops | Arena, Forge | Done | T/table.js:1011-1021 | |
| F021 | Stop at opponent's beginning of combat when I hold removal | Arena | Missing | No such rule in the empty-stack branch (J/SmartStops.java:202-214) | S |
| F022 | Last-chance stop before my turn | MTGO, Arena | Done | J/SmartStops.java:208-211 | |
| F023 | Smart stops forgot activated abilities | Arena | Done | `permanentAbility` counts abilities on the battlefield and in the command zone (J/BridgeController.java:299-302) | |
| F024 | Stops patched card by card | Arena | Partial | Mass effects are still a regex guess: J/SmartStops.java:289-303 | M |
| F025 | Auto-resolve abilities I never answer | Arena | Done | `yieldTo` by card name: T/table.js:1436-1440, J/SmartStops.java:191-193 | |
| F026 | Don't stop in combat steps that can't happen | Arena | Done | They pass without stopping: J/SmartStops.java:206-214 | |
| F027 | Reset yields and targets after an elimination | MTGO | Done | A remembered target only matches live options (T/decide.js:255-261), so eliminated players drop out | |
| F028 | Who holds priority? | General | Done | "thinking…" plus a `tw-prio` ring: T/table.js:1080-1083, T/decide.js:345-346 | |
| F029–F033 | Timers and chess clock (rope, unfair charging, optional timer) | Arena, NeoForge, SpellTable | N/A | Solo against AI. Only matters for online play (Phase 4) | |

### Targeting and selection
| ID | Complaint / wish | Source | Status | Evidence | Eff |
|---|---|---|---|---|---|
| F034 | Arrows and glows feel intuitive | Arena | Done | T/arrows.js, T/cards.js:7-12 | |
| F035 | Target lines stay visible | Arena | Done | Stack target lines: T/table.js:1455-1474 | |
| F036 | Live arrow, invalid-target reason, clean cancel | General | Done | Snap and Tab (T/arrows.js:136-170). Reason toast (T/decide.js:587-595). Right-click or Esc cancels (T/arrows.js:151-155) | |
| F037 | Drag to cast and attack | NeoForge | Partial | Drag to play from hand (T/table.js:206-245) and drag to block. No drag to attack | S |
| F038 | Click-then-click alternative | General | Done | T/table.js:246-259 | |
| F039 | Hover unreliable | Arena | Partial | 450 ms hover (T/inspect.js:7). Touch is ignored (T/inspect.js:71). Right-click toggle in progress | S |
| F040 | Drag for surveil and mulligan | Arena | Partial | Dialogs show images and order (T/dialogs.js:10,24), but they're click-only | M |
| F041 | Clicking my creature to attack did nothing | NeoForge | Done | Attack clicks: T/decide.js:~690-705 | |
| F042 | Ambiguous optional-cost prompt | NeoForge | Partial | Generic confirm with Forge's labels. Forge wording still shows (QA4 N22 "Not fixed") | S |
| F043 | Accidental cycling or activation | NeoForge | Done | Ability menu with costs (T/decide.js, STACKWISE-GUIDE) | |
| F044 | Select a token pile and split it | Arena, NeoForge | Partial | Piles with a ×N badge; click to spread (T/table.js:1149-1212). Can't take k from a pile, e.g. attack with 5 of 10 | M |

### Board readability
| ID | Complaint / wish | Source | Status | Evidence | Eff |
|---|---|---|---|---|---|
| F045 | Oracle or simplified frame as default | Arena | Missing | The text frame only shows while the image loads (T/cards.js:27-33, 48-62) | M |
| F046 | Hide alternate styles, opponents included | Arena | Missing | Comes with F045 | M |
| F047 | Modern look | Arena | Done | New web table. Card-game framing is in progress | |
| F048 | Old clients look dated | MTGO, Forge… | Done | Forge runs headless (J/HeadlessGui.java) | |
| F049 | Browse any zone any time | Arena, NeoForge | Partial | Every graveyard and exile is clickable (T/table.js:1093-1098, 1386-1391). Library is a count only. No list of your face-down cards or past reveals | S |
| F050 | Group identical permanents | Arena, Forge | Done | Piles and a land row: T/table.js:1143-1191 (row order rework in progress) | |
| F051 | Computed view shows current text | NeoForge | Partial | Pin shows P/T against printed, counters and attachments (T/inspect.js:43-57). Granted abilities only appear through `c.text` | S |
| F052 | Hand scale, bigger mana cost | NeoForge | Partial | The Card size setting (V/settings.js:69 → `--card-w`, A/shell.js:31) never reaches the table hand (T/table.js:1336). No cost overlay | S |
| F053 | Stack panel expands and can be hidden | Arena | Partial | Fixed right column (T/table.js:38). Can't hide or expand it | S |
| F054 | Floating mana on portrait | Arena | Done | T/table.js:1393-1399 | |
| F055 | Save layout, grid or rows | Forge | In progress | Multiplayer focus/split/all view (other worker) | |

### Animation and feel
| ID | Complaint / wish | Source | Status | Evidence | Eff |
|---|---|---|---|---|---|
| F056 | Animations lose the overview | Arena | Done | Every motion is 400 ms or less (T/anim.js:147) and backed by the log and feed | |
| F057 | Repeated effects animate one by one | Arena | Done | Speeds up past 5 queued, summarises past 20 (T/anim.js:148, 158-162) | |
| F058 | Speed setting or fast mode | General | Done | 0.5×/1×/2×/instant (T/table.js:1687). Any click skips (T/table.js:1787) | |
| F059 | Pacing too slow or too fast | Arena | Done | `aiPaceMs` 0–1.5 s (T/table.js:1666). But see perf R2 | |
| F060 | Respondable after the server resolved it | Arena | Done | The priority UI waits on the server's decision: T/table.js:505-523 | |
| F061 | Physical juice | General | Partial | Lunge, burst and trauma shake (T/anim.js:287-371). No tilt or settle on drag | S |
| F062 | Too loud, volume sliders | Arena | In progress | Sound worker. Today only `sound:false` exists (C/store.js:39) | |

### Card inspection
| ID | Complaint / wish | Source | Status | Evidence | Eff |
|---|---|---|---|---|---|
| F063 | Right-click full view with related objects | Arena | Partial | Hover plus a pin with related tokens (T/inspect.js:144-170). No keyword reminder chips. Right-click toggle in progress | S |
| F064 | Zoom inside reveal and pile windows | NeoForge | Done | Dialog card copies support inspect: T/cards.js:113-118 | |
| F065 | "View battlefield" during prompts | NeoForge | Done | T/dialogs.js:70, V key (T/table.js:1835) | |
| F066 | Long-press zoom on touch | Arena | Missing | Touch is ignored (T/inspect.js:71). Needs mobile (Phase 5) | L |
| F067 | Zoom never pauses the game | NeoForge | Done | Inspection only shows things | |

### Combat
| ID | Complaint / wish | Source | Status | Evidence | Eff |
|---|---|---|---|---|---|
| F068 | Block ordering and menace clumsy | XMage, Arena | Done | Damage-split dialog (T/dialogs.js:158). Forge enforces menace | |
| F069 | Confirm before skipping blocks | NeoForge | Done | Asks twice if the damage is lethal: T/decide.js:800 | |
| F070 | Blocking easier | NeoForge | Done | Click an attacker then the blocker, or drag (STACKWISE-GUIDE) | |
| F071 | Auto damage assignment kills the wrong creature | Arena | Done | `assignDamage` steppers: T/dialogs.js:10,158 | |
| F072 | See unblocked attackers per defender | Arena | Partial | Incoming-damage chip with LETHAL (T/decide.js:736-756). No per-defender hover summary | S |
| F073 | Cheap attack and block buttons | Arena | Done | Badges and arrows (T/cards.js:10-11) | |

### Mana and auto-tap
| ID | Complaint / wish | Source | Status | Evidence | Eff |
|---|---|---|---|---|---|
| F074 | Keep auto-pay and tap-all | Arena | Partial | Auto-pay toggle exists. No tap-all | S |
| F075 | Auto-tapper makes losing choices | Arena, Forge | Missing | Plain Forge auto-pay. QA4 A10: pain lands used before painless ones | L |
| F076 | Preview the lands it will tap | Arena | Missing | | M |
| F077 | Mana creatures last | Arena | Missing | Same tie-break rules as F075 | M |
| F078 | Remember colour per source | Arena, MTGO | Missing | | M |
| F079 | Choose manual or auto | MTGO | Done | Manual `payMana` (T/decide.js:~855-866) | |
| F080 | Turn auto-tap off | Arena | Done | T/table.js:1676, V/settings.js:62 | |

### Triggers and loops
| ID | Complaint / wish | Source | Status | Evidence | Eff |
|---|---|---|---|---|---|
| F081 | Big trigger batches are slow | Forge | Partial | The client is fast, but the server sleeps 600 ms for every opponent stack entry, triggers included (perf R2) | S |
| F082 | Yields keyed by name, not by instance | Forge | Done | Yields by name. Answers by prompt key (T/decide.js:147-148) | |
| F083 | Trigger-order window freezes | NeoForge | Partial | Auto-order rules (T/decide.js:169-201). No timeout on the engine hook | M |
| F084 | Risky auto-order | Arena | Done | Safe-rule toggles: T/table.js:1679-1680 | |
| F085 | Save a trigger order | MTGO, Forge | Done | `rememberedOrders` | |
| F086 | Remember a "may" answer | MTGO, Forge | Done | T/decide.js:142-153 | |
| F087 | Marker for remembered answers, plus forget | NeoForge | Partial | Reset lists exist. The marker CSS (T/table.css:195) and badge (T/cards.js:12) exist, but **no JS ever adds `tw-remembered`** | S |
| F088 | Combo loops cost hundreds of clicks | MTGO, Forge | Missing | | L |
| F089 | Wrong draw detection | Arena | Missing | | L |
| F090 | Loop detection | XMage | Missing | | L |
| F091 | Resolve all interrupted by scry | Arena | Partial | Resolve all exists. Scry is a real decision, so it still asks (by design) | S |
| F092 | Resolve All button | Arena, Forge | Done | T/table.js:54, J/SmartStops.java:178-185 | |
| F093 | Commander-zone question every time | Forge | Done | `commanderHome` (T/table.js:1677) | |

### Undo, replay and log
| ID | Complaint / wish | Source | Status | Evidence | Eff |
|---|---|---|---|---|---|
| F094 | Undo beyond land taps | Arena, MTGO | Missing | `z` shows "Undo is not available yet" (T/table.js:1834) | M |
| F095 | Undo where the rules allow | NeoForge, Untap | Missing | Same | M |
| F096 | Rollback by consent | XMage | N/A | Online only | |
| F097 | Match replays | Arena, Untap | Missing | | M |
| F098 | Readable log with card hovers | Arena, NeoForge | Partial | Log with hover, a steps filter and an ARIA live region (T/table.js:1546-1628). No "why did it pass or stop" lines | S |
| F099 | End-of-game stats | NeoForge | Done | T/table.js:1704-1751. No turn-stats panel | |
| F100 | Opponent decklist and history in match | Arena | Missing | A `seenCards` map already exists (T/table.js:1589) but isn't shown anywhere | S |

### Multiplayer and Commander
| ID | Complaint / wish | Source | Status | Evidence | Eff |
|---|---|---|---|---|---|
| F101 | Polished 4-player Commander vs AI | Arena, NeoForge | Done | Core mode | |
| F102 | 2HG, Brawl and other formats | Arena | Missing | Commander and Constructed only (J/AppServer.java:393) | M |
| F103 | Bots all focus me | NeoForge | Missing | No aggression or profile setting | M |
| F104 | Commander rules glitches | NeoForge | Partial | Scenario suite exists. Upstream bugs remain | M |
| F105 | Commander duel, single games | NeoForge, Forge | Partial | Commander with 1 opponent is allowed (V/play.js:52-54), but at 40 life with no duel rules and no match length | S |
| F106 | Slow with 4+ AIs | Forge | Partial | 2 s AI cap (J/AppServer.java:369-370). QA4 A12: rounds still take 16–20 s. See perf R1–R3 | M |
| F107 | Commander damage and tax per opponent | Forge, SpellTable | Done | T/table.js:1097, 1127 | |
| F108 | Starting life, setup before start | SpellTable | Missing | No field in V/play.js or J/AppServer.java:362-393 | S |
| F109 | 5–6 seats free | Untap, TTS | Missing | At most 3 opponents (V/play.js:52-54) | M |
| F110 | 4-seat layout loses hover on small screens | NeoForge | In progress | Multiplayer view worker | |

### AI opponents
| ID | Complaint / wish | Source | Status | Evidence | Eff |
|---|---|---|---|---|---|
| F111 | AI hangs on big boards | Forge | Partial | "thinking…" indicator, client watchdog (T/table.js:456-465), `AI_TIMEOUT` (J/LiveGame.java:151). No force-pass or turn budget | M |
| F112 | AI weak with combo | XMage, Forge | Partial | Strong AI toggle (V/play.js:60, J/LiveGame.java:152-155) | M |
| F113 | AI doesn't opt out of loops | Forge, XMage | Missing | | L |
| F114 | AI blocked on public servers | XMage | Done | Runs locally | |
| F115 | Turn off AI mulligans | Forge | Missing | | S |
| F116 | Pick stronger or specific opponent decks | Forge | Partial | Random, precon or paste (V/play.js:134). No "My decks", colour pool or EDHREC | S |
| F117 | Playtesters have no opponent | Moxfield, Archidekt | Partial | Real AI games, but no goldfish or dummy | S |

### Stability and performance
| ID | Complaint / wish | Source | Status | Evidence | Eff |
|---|---|---|---|---|---|
| F118 | Crashes and freezes | Arena, MTGO, Forge | Partial | QA4: about 160 decisions with none lost. Watchdog (T/table.js:414-476). No soak gate | M |
| F119 | Server outages | Several | Done (solo) | Local server. The online part is N/A | |
| F120 | Reconnect restores my seat | MTGO, XMage, Arena | Done (local) | Token rejoin and backoff (T/table.js:286-337). Network play N/A | |
| F121 | Matchmaking stuck | Arena | N/A | | |
| F122 | Modal-card screens break after releases | Arena | Done | One generic dialog style (T/dialogs.js) | |
| F123 | Dialog soft-locks | NeoForge, Forge | Partial | Esc or back works on most dialogs. Mode choices can't be cancelled (QA4 A6) | M |
| F124 | Light updates | Arena, NeoForge | Partial | Card scripts update separately (J/CardSync.java, V/settings.js:78-93). The app is a 142 MB zip with no auto-update | M |
| F125 | Stalls with 250+ tokens | Arena | Partial | Piles limit the DOM. No frame-time metric. See perf R4 | M |
| F126 | Animations stutter | Arena | Done | Animates only translate, scale and opacity (T/anim.js:123-126) | |
| F127 | Adventure mode crashes | Forge | N/A | | |
| F128 | Install and data problems | NeoForge | Done (Windows) | `dist\Stackwise.exe` with bundled Java | |
| F129 | Installer can't resume | Arena | Partial | One zip, no installer | M |
| F130 | Exits fullscreen at transitions | Arena | N/A | App window with hash routing | |
| F131 | Destructive keys need confirmation | XMage | Done | Concede confirm (T/table.js:635-654). Two clicks to leave (T/table.js:1770-1778) | |

### Card coverage and updates
| ID | Complaint / wish | Source | Status | Evidence | Eff |
|---|---|---|---|---|---|
| F132 | New sets arrive late | XMage, Forge | Partial | Card updates button, run by hand (V/settings.js:78-93). Not scheduled | S |
| F133 | Pull Forge master | Forge | Done | J/CardSync.java (143 cards installed on the first run) | |
| F134 | Wrong scripts | Forge, XMage | Partial | Validation, backup and undo. No drift badge or override | M |
| F135 | Is the text really outdated? | General | Missing | | M |
| F136 | Resolve a broken card by hand | Cockatrice, TTS | Missing | | L |
| F137 | Missing or slow images | Several | Done | Local cache, then Scryfall (T/images.js). See perf R8 | |
| F138 | DFC and accented names fail | Cockatrice | Partial | Forge's name handling. No Scryfall bulk data | M |
| F139 | Spoilers before release | Cockatrice | Partial | CardSync installs Forge's upcoming scripts | S |
| F140 | Custom, Un- and banned cards | TTS, Cockatrice | Missing | | L |
| F141 | Alchemy and sticker cards | Forge | Missing | | L |
| F142 | Narrow card pool | Arena | Done | Full Forge pool | |
| F143 | Contribute upstream | Forge | N/A | A process, not a feature | |

### Deck building and import
| ID | Complaint / wish | Source | Status | Evidence | Eff |
|---|---|---|---|---|---|
| F144 | Paste a list and play | Untap, Arena | Done | Paste pane in V/play.js and V/library.js | |
| F145 | Moxfield links fail (403) | Moxfield | Partial | Text exports work (C/deckeditor.js:14). No link import | M |
| F146 | Import from deck URLs | Untap, TTS | Missing | | M |
| F147 | Commander lost on export | Moxfield | Done | Re-pick commander or partner: C/deckeditor.js:115-144 | |
| F148 | Archidekt categories lost | Archidekt | Partial | Categories are accepted (V/library.js:126) but not kept | M |
| F149 | Imports fail on typos or sets | Arena | Done | Tolerant parser (J/DeckImport.java:26-47) plus did-you-mean | |
| F150 | Maybeboard | Forge | Partial | The parser knows Maybeboard and Sideboard headers (J/DeckImport.java:47). No section UI | S |
| F151 | Content filters, custom banlists | Forge | Missing | | M |
| F152 | Sorting and grouping in the editor | Arena, TTS | Missing | Text editor only | M |
| F153 | Scryfall-syntax search | Moxfield | Missing | Only a precon picker search (C/picker.js) | M |
| F154 | Legality with reasons | Moxfield | Partial | One legality-note line (C/deckeditor.js:113) | M |
| F155 | Deck version history | Moxfield | Missing | | M |
| F156 | Prices | Moxfield | N/A | P3, later | |
| F157 | EDHREC suggestions | Moxfield | Missing | Not in plan | L |
| F158 | Export to Arena or MTGO | Moxfield, MTGO | Missing | No export in V/library.js | S |
| F159 | Deck-slot limits | Untap | Done | Unlimited | |
| F160 | Changing cover card is painful | Arena | Missing | Home shows the commander's art. No picker (the home redo is in progress and may cover it) | S |

### Deck testing and analytics
| ID | Complaint / wish | Source | Status | Evidence | Eff |
|---|---|---|---|---|---|
| F161 | Goldfish with sample hands, mulligan, tokens | Moxfield, Archidekt | Partial | Sample hand plus London mulligan (V/lab.js:248-268). No goldfish table | M |
| F162 | Cascade and reveal-until helpers | Archidekt | Missing | | M |
| F163 | Command zone in the playtester | Archidekt | Missing | Needs goldfish (gap #7) | M |
| F164 | Hidden toolbars | Archidekt | Done | Controls are visible | |
| F165 | Opening-hand statistics | Moxfield | Partial | One sample hand only | S |
| F166 | Mana analytics | Moxfield | Partial | Curve, average MV and identity (V/lab.js:179-205). No colour sources vs needs | S |
| F167 | Win rates that mean something | Forge | Done | Test vs AI with 95% ranges (V/labtest.js) | |
| F168 | Per-deck results over time | General | Missing | | M |
| F169 | Bracket with explanation | Moxfield | Missing | | M |
| F170 | Set up a board state | Forge, XMage | Missing | The engine supports it (`GameState`, J/LiveGame.java:157-161). No UI | M |
| F171 | Draft helpers | XMage | N/A | | |
| F172 | Flag cards the AI can't play | Forge | Missing | | S |

### Social and online
| ID | Complaint / wish | Source | Status | Evidence | Eff |
|---|---|---|---|---|---|
| F173–F180, F182–F185, F187, F188, F191 | Lobbies, spectators, moderation, chat, voice, friends, emotes, brackets, playgroups, host leaving, LAN glitches, finding a group, ratings, ping | Untap, SpellTable, Cockatrice, Arena, XMage | Missing | No online play ("Not built yet", OVERNIGHT-SUMMARY). Phase 4 | L |
| F181 | Hotkeys fire while typing | XMage | Done | `isTextInput` guard (T/table.js:79-84, 1798) and the shell guard (A/shell.js:104) | |
| F186 | Webcam play problems | SpellTable | N/A | | |
| F189 | Paid perks feel like a toll | Untap | Done | Nothing is gated. Donation only (V/support.js) | |
| F190 | Cancelled spells revealed | XMage | Done (solo) | Per-viewer view: J/ViewJson.java:56 | |

### Accessibility
| ID | Complaint / wish | Source | Status | Evidence | Eff |
|---|---|---|---|---|---|
| F192 | Colourblind support | Arena | Partial | Okabe-Ito palette (A/app.css:51-60, V/settings.js:75). Shapes back up colour. Lands still told apart by art | S |
| F193 | Text too small | Arena | Missing | No text or UI scale or high contrast. Card size doesn't reach the table (F052) | M |
| F194 | Blind players | Arena | Partial | Live region narrates turns, casts, deaths and the away summary (T/table.js:76, 1628) | L |
| F195 | Reduced motion | General | Done | V/settings.js:74, T/anim.js:131,152, A/app.css:687-693 | |
| F196 | Remap keys, keyboard-only play | General | Partial | Fixed keys (T/table.js:1796-1836). Tab moves between targets | M |
| F197 | Localisation | NeoForge | Missing | | L |

### Settings, mobile and other
| ID | Complaint / wish | Source | Status | Evidence | Eff |
|---|---|---|---|---|---|
| F198 | Clear automation options | Arena | Partial | Two settings screens with different contents: V/settings.js has no auto-order, auto-pick or reveal toggles, which exist only in the table drawer (T/table.js:1675-1682) | S |
| F199 | Macros | Forge | Missing | Same work as F088 | L |
| F200 | Report a bug in-client | Forge, NeoForge, Arena | Missing | | S |
| F201 | Themes, sleeves, playmats | Forge, Cockatrice | Missing | | M |
| F202 | Dice, coins, counters, token creator | Cockatrice, Moxfield | Missing | | S |
| F203 | Best-of-three with sideboarding | NeoForge | Missing | QA4 A8: the rematch doesn't offer play or draw either | M |
| F204 | Phone and tablet with touch | Arena, NeoForge | Missing | Phase 5 | L |
| F205 | Mobile app; 3D drains phones | TTS | Missing | Phase 5 | L |
| F206 | Trackers don't work on mobile | Arena | N/A / Missing | Built-in log only. Mobile is Phase 5 | L |
| F207 | Manual tables miss triggers | Cockatrice, Untap | Done | Forge enforces every rule | |
| F208 | Paper-like freedom | Cockatrice, TTS | Missing | No manual sandbox | L |
| F209 | Arena comfort plus MTGO control | Arena, MTGO | Partial | Smart stops plus graded passes. Missing the F005/F012 parts | M |
| F210 | MTGO economy weakening | MTGO | N/A | There's no economy | |
| F211 | Old clients hard to learn | MTGO, XMage | Partial | Stop reasons and labelled buttons. Forge wording remains (QA4 N22) | S |
| F212 | Manual stack teaches rules | MTGO | Partial | Readable stack and target lines. No rules explanations | M |
| F213 | Feedback seems ignored | Arena | Partial | No in-client reports (F200) | S |
| F214 | Free and open source | Cockatrice, Forge | Done | GPL notices (C/legal.js), donation page | |
| F215 | Play offline | NeoForge, XMage | Done | Local server | |
| F216 | Horde mode | NeoForge | N/A / Missing | Not in the mode list | M |
| F217 | Planechase, Archenemy, puzzles, draft, cube | Forge, XMage | Missing | | L |
| F218 | Draft leagues, Commander draft | XMage | Missing | | L |
| F219 | Adventure-mode wishes | Forge | N/A | | |
| F220 | Self-hosting via Docker | XMage | N/A | Waits on a lawyer review | |

---

## 2. Top 25 gaps worth doing next (player impact ÷ effort)

**Already in progress, so not listed as gaps:** board row order (creatures in front, planeswalker and artifact zones), bigger count badges, a bigger commander zone, the exile ∞ icon, right-click to toggle inspect, the multiplayer focus/split/all view, sound effects, music and commander entrance effects, capitalisation, card-game framing, and a richer home and deck picker.

| # | Gap (rows) | Eff | Sketch |
|---|---|---|---|
| 1 | **Fix the AI-pace sleep on triggers** (F081, F106, QA4 A12) | S | J/Decider.java:608-615 sleeps `aiPaceMs` (600 ms default, C/store.js:13) on Forge's game thread for every opponent `GameEventSpellAbilityCast`. E/zone/MagicStack.java:347 fires that event for triggers and activated abilities too. Pace only `cast.sa().isSpell()`. Skip it while End turn runs or when the human is out or eliminated. Cap the total at about 1.5 s per opponent turn |
| 2 | **"Why did it pass?" in the log** (F013, F015, F098) | S | In J/BridgeController.java:309-312, push `{turn, phase, reason}` into a ring buffer in `Decider` (cap 50). Attach it as `"passed":[…]` on the next decision or update in J/Decider.java:636. In the client, `addLog` shows one muted line per run of identical reasons ("Passed 7×: nothing you can do") in T/table.js:502-508. "steps" mode shows them all |
| 3 | **Remembered-answer markers** (F087) | S | The CSS already exists (T/table.css:195). In `cards.update` (T/cards.js:65-103), toggle `tw-remembered` when the card's name has an entry in `ctx.settings.remembered`, `yieldTo`, `rememberedTargets` or `rememberedOrders`. Clicking the badge opens the pin with a "Forget" button |
| 4 | **Report a problem** (F200, F213) | S | Add `POST /api/report` in J/AppServer.java (next to `/api/app/quit`, line 82). Zip the last 2 MB of `home/logs/server.log`, `Seat.lastState` (J/WebSocketServer.java:240), seed, decks and the client log from `sessionStorage['tw.log.*']` into `Documents\Stackwise\reports\`. Add a top-bar flag button in T/table.js:21-29 and a row in V/settings.js "Data". Opens the folder; nothing is uploaded |
| 5 | **Card size, hand scale and text scale reach the table** (F052, F193) | S | T/table.js:1336: multiply `cw` by `{sm:.85, md:1, lg:1.2}[app.cardSize]`. Add a "Text size" setting that sets `--ui-scale` on `:root` (A/shell.js:31). Table type uses `calc(... * var(--ui-scale))` in T/table.css. Add a "large cost" toggle that enlarges `.tw-fr-top` pips on hand cards |
| 6 | **Monarch, initiative and day/night markers** (spec P0 row 505) | S | J/ViewJson.java:96: add `monarch`, `initiative` and `dayNight` from `game.getMonarch()`, `game.getHasInitiative()` and `game.getDayTime()`. Show a crown or dungeon chip on the player panel (T/table.js:1091, 1385) and add them to the feed |
| 7 | **Goldfish mode** (F117, F161, F163) | S–M | V/play.js: add an opponent mode "Goldfish dummy". J/AppServer.java:362: build a 1-opponent game with a 60-basic-land deck and starting life 999, and skip the dummy's AI attack (its deck can't attack). Add a lab button "Goldfish this deck" (V/lab.js) that starts it |
| 8 | **Play-setup options: starting life, AI mulligans off, opponents from My decks or by colour** (F108, F115, F116, F105) | S | V/play.js:16-26: add `startingLife`, `aiMulligan` and opponent mode `mine`. In J/AppServer.java:362-393, `RegisteredPlayer.setStartingLife` goes in J/LiveGame.java seat setup. AI mulligan off: the AI seat's controller always keeps (hook in J/LiveGame.java seat creation). `random:<colors>` already exists server-side (TESTER-REVIEW §5); show it in the UI |
| 9 | **Beginning-of-combat stop, bluff pause, sticky full control, clear-all key** (F003, F005, F019, F021) | S | J/SmartStops.java:202-214: add `stopOppCombatIfRemoval` (stop at `COMBAT_BEGIN` on the opponent's turn when `worthResponding` and they have an untapped creature) and `bluffPause` (end-step stop even without `worthResponding`). Add `fullControl` that returns stop at every priority except your own spell on top. Ctrl+Shift+F toggles it and Ctrl+Backspace clears everything (T/table.js:1826) |
| 10 | **Confirmations: leave main with plays unused, attack with nobody** (F009, spec row 492) | S | T/decide.js around the priority pass: if the phase is MAIN1 or MAIN2, at least one option has `affordable!==false` and the setting is on, the first Space shows a toast "You still have N playable. Space again to pass", the same pattern as `confirmLethal` (T/decide.js:800) |
| 11 | **Opponent "cards seen" panel** (F100) | S | T/table.js:1589 already keeps `seenCards`. Store the owner too (`c.owner`) and add a "Seen" tab to the opponent panel menu that opens `inspect.openZone(\`${p.name}: cards seen\`, list)` |
| 12 | **Complete the zone browser** (F049) | S | In T/table.js:1385 the library stat becomes a button. Show your own face-down exiled cards (ViewJson must give the owner `name` for face-down cards they control). Add a "Revealed this game" list built from `showReveal` (T/table.js:902) |
| 13 | **Deck export and a maybeboard section** (F158, F150) | S | V/library.js: add a deck-card menu "Copy as Arena / MTGO / plain" that formats the `/api/deckfile` text (`1 Name (SET) 123` / `1 Name`). C/deckeditor.js: show the Maybeboard header lines (the parser already knows them, J/DeckImport.java:47) as a collapsed section that's left out of the count |
| 14 | **"AI can't pilot this" flags** (F172) | S | J/CardLookup.java: expose `card.getRules().getAiHints().getRemAIDecks()`. In the lab overview (V/lab.js:195-205) and the labtest header, warn "N cards the AI can't play well (e.g. Mind Over Matter)". This links to TESTER-REVIEW §2 |
| 15 | **Opening-hand stats and colour sources** (F165, F166) | S | V/lab.js: run 10 000 London-mulligan hands client-side from `overview.cards` (types and costs are known) and report keep rate (2–5 lands), P(land drop by turn 1–4) and P(colour X by turn 3). Show pips needed against sources as a bar pair next to the curve |
| 16 | **Game history and per-deck record** (F168, F099) | M | J/AppServer.java:597-601: append `lastResult` plus deck file, opponents and seed to `Documents\Stackwise\history.jsonl`. Add `GET /api/history`. V/home.js and V/library.js show W–L and the last 10 games per deck |
| 17 | **Undo tier 1: mana until priority passes** (F094, F095) | M | Forge's `PlayerControllerHuman.undoLastAction()` uses `game.getStack().undo()` and `ManaPool` refunds. In J/BridgeController.java, accept `{type:"undo"}` while a priority or payMana decision is open, call the undo on the game thread, then re-send the decision. Bind `z` (T/table.js:1834) and add a button next to Hold when `decision.undoable` |
| 18 | **Smarter auto-pay plus a tap preview** (F075–F077, QA4 A10) | M–L | J/BridgeController.java payMana: before auto-pay, rank sources (colourless and painless first for generic costs, keep colours still needed by cards in hand, mana creatures last) with Forge's `ComputerUtilMana.getAvailableManaSources`, then pay in that order. Send `plannedTaps:[ids]` with the decision so T/decide.js can outline those lands on hover |
| 19 | **Oracle overlay / art mode** (F045, F046) | M | Add a setting `artMode: printed|oracle|auto` in C/store.js. In T/cards.js:48-62, `setImage` skips the image for `oracle` (or `auto` when `c.frameEffects` is showcase or borderless, sent by ViewJson) and shows a larger `frameHtml` with full text |
| 20 | **Replays from the message stream** (F097) | M | J/WebSocketServer.java `Seat.send`: also append every `update` and `decision` message to `results/replays/<game>.jsonl` (gzip). The standalone fixture player (T/standalone.html) already feeds messages into `mountTable`. Add a "Replays" list with play/step controls |
| 21 | **AI aggression and profile** (F103, F112) | M | Forge has AI profiles (Default, Cautious, Reckless). In J/LiveGame.java seat creation, set `LobbyPlayerAi.setAiProfile` per seat from `aiProfile` in the start request. Add a setup dropdown "AI style". Aggression toward you: Reckless plus Forge's `AiAttackController` defender choice. A proper bias toward you is the M part |
| 22 | **Rematch play/draw and Bo3 with sideboarding** (F203, QA4 A8) | M | J/AppServer.java:582-603 `run()` loop: track who lost. Before game n+1, send a `decision` "Play or draw?" to the human loser, then `match.startGame` with that starting player. Bo3: count wins per seat, offer a sideboard dialog that swaps from the deck's Sideboard section |
| 23 | **Cancel mode choices** (F123, QA4 A6) | M | Forge commits modes before costs. In J/BridgeController.java, show the mode chooser as a client-side preview first (all modes plus Cancel) and only call Forge's `chooseModeForAbility` after confirmation, so Esc can still back out the whole cast |
| 24 | **Deck URL import** (F146, F145) | M | Add `POST /api/deck/fromUrl` in J/AppServer.java. Archidekt has a public JSON API (`/api/decks/<id>/`). For Moxfield, try its API, and on 403 show "Paste the Export → Text instead". Map categories to sections |
| 25 | **Loop shortcut "Repeat ×N"** (F088, F113, F199) | L | After the human repeats the same sequence of choices twice (compare the last k replies in `Decider`), offer "Repeat ×N / until …". `ScriptPolicy` (J/ScriptPolicy.java) already replays scripted answers. AI opponents get one accept-or-stop prompt (they auto-accept unless lethal). Detect a mandatory loop that can't be broken through a state hash and call it a draw |

**Also worth doing, just below the cut:**
- 5–6 seats (F109, M; Forge supports it, the layout worker should allow 5)
- Test-board setup from `GameState` text (F170, M; J/LiveGame.java:157)
- Key remapping (F196, M)
- Legality with reasons and custom banlists (F154/F151, M)
- One settings source of truth (F198, S)
- Scheduled card-update check (F132, S)

---

## 3. Running more cleanly: performance and robustness risks

| # | Risk | Evidence | Fix sketch |
|---|---|---|---|
| R1 | **The full game view is serialised synchronously on Forge's game thread for every visible event**: phase changes, life changes, casts, resolutions. This slows AI turns and floods the client. A big board is about 37 KB per message (fixture `bigboard.json`), and a long game's away sequence came to 265 KB (`qa3b-away.json`) | J/Decider.java:586-606 (`addStateAndLog` J/Decider.java:636-643 calls `ViewJson.view` each time) | Coalesce: mark the view dirty on events and flush at most every 50–100 ms, and always before a decision. Skip `GameEventTurnPhase` updates when no zone or counters changed (hash the view). Send graveyard and exile as deltas (`added` / `removed` ids) instead of full card arrays |
| R2 | **AI-pace sleep on the game thread for every opponent stack entry, triggers included.** 600 ms default × N triggers per round is likely the main cause of the 16–20 s late-game rounds (QA4 A12) | J/Decider.java:608-615; event fired for all stack entries at E/zone/MagicStack.java:347; default C/store.js:13 | Spells only (`cast.sa().isSpell()`). Skip it during End turn or Resolve all and when the viewer is eliminated. Cap it per turn. Better still, let the client hold the visual beat (it already has an animation queue) and drop the server sleep |
| R3 | **AI time and listeners in live games:** `AI_TIMEOUT` = 2 s per decision, with many decisions per turn. The deck tester's `ManaWatcher` is subscribed in every app game for no reason | J/AppServer.java:369-370; J/LiveGame.java:147-151 | Profile one late 4-player turn (JFR) to split the time between AI and serialisation. Subscribe `ManaWatcher` only when stats are needed (add a flag to `LiveGame.play`). Add a per-turn AI budget (`game.AI_TIMEOUT` scaled down after N decisions in a turn) and show a per-AI timer past 8 s |
| R4 | **Client: forced layout twice per message.** `applyState` reads every card's rect (`anim.snapshot`), re-renders everything, then reads every rect again (`flip`) plus the entry hints and stack rects. This runs even at "Instant" speed and with the window hidden | T/table.js:577-603; T/anim.js:190-203; T/table.js:972-987 | Batch messages per `requestAnimationFrame`: keep the latest state and queue the events for the feed and animations. Skip snapshot and flip when `anim.instant()` or `document.hidden`. Only measure rows whose children changed |
| R5 | **The arrow follow loop redraws the whole SVG every frame for about 480 ms after each state.** Each frame calls `provider()` → `ctx.controllerOf` (a scan of every zone) per target, `getBoundingClientRect` per endpoint, plus `root.getBoundingClientRect()` inside `curve()` per arrow | T/table.js:602, 1452-1482; T/arrows.js:29, 67-88 | Measure the root rect once per frame and pass it to `curve`. Build an `id → controller` map once per state. Skip the loop when `provider()` returns nothing and nobody is aiming |
| R6 | **The log re-renders all 900 entries and rebuilds one regex from up to about 1 500 card names on every new line while the drawer is open** | T/table.js:1566-1577, 1594-1627, 1589-1592 | Append-only rendering: keep the rendered count, prepend only the new lines and rebuild everything only when "steps" is toggled. Cache the regex and rebuild it only when the name set grows. Or tokenise words and look them up in a Map instead of using one giant alternation |
| R7 | **`JSON.stringify` signatures per card per render** (pile keys, card stats, opponent stats, command zone). About 150 permanents × every message adds up | T/table.js:1150-1152, 1088, 1118, 1382; T/cards.js:79 | Build counter keys by joining `Object.entries`, or ask the server for a `rev` number per card and compare that |
| R8 | **Two separate image modules, each throttled to 8 Scryfall calls a second**, so up to 16/s combined, above Scryfall's ~10/s guidance. Lookups are cached only in `sessionStorage` (lost every launch), and a network failure is cached as "none" for the whole session | T/images.js:4, 9-16, 27, 102; C/images.js:6, 14-24, 106-107 | Merge into one module with one throttle. Persist resolved URLs in IndexedDB. Batch lookups with Scryfall's `/cards/collection` (75 per POST) when a game starts (every visible card is in the first state). Cache "none" only for a 404, retrying network errors with backoff |
| R9 | **The server JVM is orphaned when the window closes.** The `-Xmx4096m` server only exits through `/api/app/quit` | J/StackwiseMain.java:66-79; J/AppServer.java:82-95 | The shell already polls every 5 s (A/shell.js:92-100, 135). The server records the last poll and exits after 3 minutes with no poll and no game in "playing". Or the launcher watches the browser process it started (J/StackwiseMain.java:121) |
| R10 | **No limit on log size within a session.** WebSocket logging is on by default and logs every decision and reply. Forge's chatter goes to the same file. It is only truncated at the next launch | J/WebSocketServer.java:483, 256, 279, 289; J/StackwiseMain.java:70; J/StdioChannel.java:24 | Default `mtgar.wslog=false` in the packaged launcher. Wrap `server.log` in a size-capped rolling writer (for example 5 MB × 2) |
| R11 | **Slow-looking start-up:** the window only opens after the server answers (it polls every 500 ms for up to 120 s while Forge reads the card database). App files are served `no-store`, so every ES module is re-read on each load | J/StackwiseMain.java:73-78; J/AppServer.java:162 | Open the window at once on a local splash page ("Loading cards… n s") that redirects when `/app/` answers. Serve `/app/` with an ETag or `max-age=300` in packaged builds (keep `no-store` for dev with a flag) |
| R12 | **A stopped game can keep running for up to 20 s while the next one starts**, so two Forge games compete for CPU | J/AppServer.java:670-700 | Mark the old game over at the next `StoppableChannel.send` (already done), and also call `game.setGameOver` straight away when the human seat is already out. Lower the background nudge from 20 s to 5 s |
| R13 | **Timers left over after unmount:** toasts, reveal timer, away-box timer, auto-pick timer and life ticker rAF aren't cleared in `unmount`, so closures keep the old root alive for up to about 22 s. `diedIds` and `hits` aren't trimmed at a turn boundary | T/table.js:1629-1636, 892, 829-833, 1880-1887; T/decide.js:605-629; T/table.js:751 | Track the timeouts in a Set and clear them on `abort`. Clear `diedIds` at TurnBegan, or cap it at 200 |
| R14 | **Two settings stores that drift apart:** the table drawer edits `play.settings` (auto-order, auto-pick, reveals) that the app's Settings screen never shows. The two animation-speed controls write `play.speed` and `app.animSpeed` | T/table.js:1675-1695; V/settings.js:60-75; T/anim.js:138-142; A/shell.js:28 | One schema in C/store.js. Settings renders every key. The table drawer becomes a filtered view of the same object |
| R15 | **Up to 9 file checks per local image lookup** (dirs × 3 names × 3 extensions), with the whole file read into memory | J/AppServer.java:180-198 | Cache name → path misses and hits in a `ConcurrentHashMap` (cap 5 000). Stream with `Files.copy(file, ex.getResponseBody())` |

---

## Verified OK (coverage)

**Fully read:**
- `T/table.js` (1 894 lines)
- `T/cards.js`, `T/anim.js`, `T/arrows.js`
- `J/SmartStops.java`, `J/Shortcuts.java`
- `J/AppServer.java` (start, run, stop, serving), `J/LiveGame.java:100-200`
- `J/Decider.java:580-644`, `J/BridgeController.java:286-340`, `J/WebSocketServer.java:213-300`
- `J/StackwiseMain.java:40-80`
- `V/settings.js:55-140`, `C/store.js`, `A/shell.js` (polling and settings)

**Grep-checked:**
- `T/decide.js`, `T/dialogs.js`, `T/inspect.js`, `T/images.js`, `C/images.js`
- `C/deckeditor.js`, `V/play.js`, `V/lab.js`, `V/library.js`
- `J/DeckImport.java`, `J/ViewJson.java`, `J/CardSync.java`
- Forge `MagicStack.java:185-350`

**Documents read:**
- `docs/OVERNIGHT-SUMMARY.md`, `docs/STACKWISE-GUIDE.md`, `docs/APP-PLAN.md`
- `docs/QA-ROUND4.md` (open items and next-15 list), `docs/TESTER-REVIEW-2026-12-09.md`
- The P0 rows of the master report
- All 220 tracker rows

**Not opened:**
- QA rounds 1–3 in full (round 4 re-verifies them)
- `research_notes/*` and `neoforge-research/*`, beyond what the tracker already distils
- `HeadlessGui.java`, `DeckTester.java`, `Report.java`, `CardSync.java` internals
- The fixtures, except their sizes

**Not run:** nothing was executed. The perf risks come from reading the code and fixture sizes, not from profiling. R2's link to QA4 A12 is inferred from the code path and still needs a JFR or timing run to confirm.
