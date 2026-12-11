# Sound-effect source recordings (licence manifest)

Every sound effect in `bridge/web/app/assets/sfx/` (R11 "recorded" palette) is built by `tools/audio/render_sfx_samples.py` from the recordings listed here. **All of them are CC0 1.0 / public domain** (no attribution required; credit is given anyway). Nothing else was used: no attribution-licensed, Pixabay, BBC, Sonniss, Zapsplat or game-ripped material.

- Downloaded on 2026-12-10 into `tools/audio/sources/` (git-ignored; not shipped). Re-fetch with `tools/audio/fetch_sources.py` (`kenney` for the Kenney packs; `get <ids>` for the Freesound ids below - it re-checks the CC0 licence on each sound page first).
- Freesound: no account and no API key were used. Only the public HQ preview files (`cdn.freesound.org/previews/...-hq.mp3`, about 128 kbps MP3) linked from each sound's page could be fetched without logging in. The originals are lossless; with a Freesound API key the same ids could be fetched in full quality and the renders re-run unchanged.
- Kenney: the packs are CC0 ("License (Creative Commons Zero, CC0)" in each pack's License.txt). Only `Audio/*.ogg` and `License.txt` are extracted from the zips.
- Downloaded files are only ever decoded as audio (ffmpeg); nothing downloaded is executed.

Totals: 134 source files used: 62 Kenney, 72 Freesound (the Freesound count includes the room impulse response 466020).

## Kenney (kenney.nl) - author Kenney Vleugels - CC0 1.0

| pack | page | licence | date | files used |
|---|---|---|---|---|
| Casino Audio | https://kenney.nl/assets/casino-audio | CC0 1.0 (https://creativecommons.org/publicdomain/zero/1.0/) | 2026-12-10 | 23: `card-fan-2.ogg`, `card-place-1.ogg`, `card-place-2.ogg`, `card-place-3.ogg`, `card-place-4.ogg`, `card-shove-1.ogg`, `card-shove-2.ogg`, `card-shove-3.ogg`, `card-shuffle.ogg`, `card-slide-1.ogg`, `card-slide-2.ogg`, `card-slide-3.ogg`, `card-slide-4.ogg`, `card-slide-5.ogg`, `card-slide-6.ogg`, `card-slide-7.ogg`, `card-slide-8.ogg`, `chips-collide-1.ogg`, `chips-collide-2.ogg`, `chips-collide-4.ogg`, `die-throw-1.ogg`, `die-throw-2.ogg`, `die-throw-4.ogg` |
| RPG Audio | https://kenney.nl/assets/rpg-audio | CC0 1.0 (https://creativecommons.org/publicdomain/zero/1.0/) | 2026-12-10 | 29: `beltHandle1.ogg`, `bookClose.ogg`, `bookFlip2.ogg`, `bookPlace1.ogg`, `bookPlace2.ogg`, `bookPlace3.ogg`, `cloth1.ogg`, `cloth2.ogg`, `cloth3.ogg`, `clothBelt.ogg`, `clothBelt2.ogg`, `doorClose_4.ogg`, `drawKnife1.ogg`, `drawKnife2.ogg`, `dropLeather.ogg`, `footstep00.ogg`, `footstep01.ogg`, `footstep02.ogg`, `footstep03.ogg`, `footstep05.ogg`, `footstep06.ogg`, `footstep08.ogg`, `handleCoins2.ogg`, `handleSmallLeather.ogg`, `handleSmallLeather2.ogg`, `knifeSlice.ogg`, `knifeSlice2.ogg`, `metalClick.ogg`, `metalLatch.ogg` |
| Impact Sounds | https://kenney.nl/assets/impact-sounds | CC0 1.0 (https://creativecommons.org/publicdomain/zero/1.0/) | 2026-12-10 | 4: `impactPlate_light_001.ogg`, `impactSoft_heavy_001.ogg`, `impactSoft_heavy_002.ogg`, `impactSoft_heavy_003.ogg` |
| UI Audio | https://kenney.nl/assets/ui-audio | CC0 1.0 (https://creativecommons.org/publicdomain/zero/1.0/) | 2026-12-10 | 6: `click3.ogg`, `click4.ogg`, `click5.ogg`, `switch2.ogg`, `switch3.ogg`, `switch7.ogg` |

Also downloaded but not used: Kenney Interface Sounds (https://kenney.nl/assets/interface-sounds, CC0; zip kept, nothing extracted - its sounds are synthetic).

## Freesound (freesound.org) - each sound page checked for "Creative Commons 0" before download

| id | title | author | licence | sound page | file fetched (HQ preview) | date |
|---|---|---|---|---|---|---|
| 17502 | Coin dropping.wav | Jace | CC0 1.0 | https://freesound.org/people/Jace/sounds/17502/ | https://cdn.freesound.org/previews/17/17502_60285-hq.mp3 | 2026-12-10 |
| 22417 | Single Heartbeat HQ_BeatSmith.wav | Lunardrive | CC0 1.0 | https://freesound.org/people/Lunardrive/sounds/22417/ | https://cdn.freesound.org/previews/22/22417_120830-hq.mp3 | 2026-12-10 |
| 22440 | Single Heartbeat Clean HQ_BeatSmith.wav | Lunardrive | CC0 1.0 | https://freesound.org/people/Lunardrive/sounds/22440/ | https://cdn.freesound.org/previews/22/22440_120830-hq.mp3 | 2026-12-10 |
| 106131 | leafrustle.wav | j1987 | CC0 1.0 | https://freesound.org/people/j1987/sounds/106131/ | https://cdn.freesound.org/previews/106/106131_367313-hq.mp3 | 2026-12-10 |
| 107589 | unsheath_sword.wav | Qat | CC0 1.0 | https://freesound.org/people/Qat/sounds/107589/ | https://cdn.freesound.org/previews/107/107589_1855536-hq.mp3 | 2026-12-10 |
| 150453 | Crystal bowl hit F3 1.wav | caiogracco | CC0 1.0 | https://freesound.org/people/caiogracco/sounds/150453/ | https://cdn.freesound.org/previews/150/150453_2703701-hq.mp3 | 2026-12-10 |
| 150454 | Crystal bowl F#3 1.wav | caiogracco | CC0 1.0 | https://freesound.org/people/caiogracco/sounds/150454/ | https://cdn.freesound.org/previews/150/150454_2703701-hq.mp3 | 2026-12-10 |
| 165206 | Water Drop Sound.wav | metaepitome | CC0 1.0 | https://freesound.org/people/metaepitome/sounds/165206/ | https://cdn.freesound.org/previews/165/165206_1053041-hq.mp3 | 2026-12-10 |
| 174718 | Single Water Drop | paespedro | CC0 1.0 | https://freesound.org/people/paespedro/sounds/174718/ | https://cdn.freesound.org/previews/174/174718_1850811-hq.mp3 | 2026-12-10 |
| 183451 | Wood Crack 4 | utsuru | CC0 1.0 | https://freesound.org/people/utsuru/sounds/183451/ | https://cdn.freesound.org/previews/183/183451_418644-hq.mp3 | 2026-12-10 |
| 183453 | Wood Crack 1 | utsuru | CC0 1.0 | https://freesound.org/people/utsuru/sounds/183453/ | https://cdn.freesound.org/previews/183/183453_418644-hq.mp3 | 2026-12-10 |
| 188038 | Fire Crackling | AntumDeluge | CC0 1.0 | https://freesound.org/people/AntumDeluge/sounds/188038/ | https://cdn.freesound.org/previews/188/188038_3403708-hq.mp3 | 2026-12-10 |
| 198401 | ANI - Wine Glass - Hard | ani_music | CC0 1.0 | https://freesound.org/people/ani_music/sounds/198401/ | https://cdn.freesound.org/previews/198/198401_3008343-hq.mp3 | 2026-12-10 |
| 218459 | Music box note | thomasjaunism | CC0 1.0 | https://freesound.org/people/thomasjaunism/sounds/218459/ | https://cdn.freesound.org/previews/218/218459_3344538-hq.mp3 | 2026-12-10 |
| 235264 | bubble1.wav | Godowan | CC0 1.0 | https://freesound.org/people/Godowan/sounds/235264/ | https://cdn.freesound.org/previews/235/235264_1662097-hq.mp3 | 2026-12-10 |
| 235754 | Crumple Dry Leaf 2 | elliotlp | CC0 1.0 | https://freesound.org/people/elliotlp/sounds/235754/ | https://cdn.freesound.org/previews/235/235754_2017016-hq.mp3 | 2026-12-10 |
| 235755 | Crumple Dry Leaf 1 | elliotlp | CC0 1.0 | https://freesound.org/people/elliotlp/sounds/235755/ | https://cdn.freesound.org/previews/235/235755_2017016-hq.mp3 | 2026-12-10 |
| 262118 | Kirkstall Rock Crumble .wav | rokenjocu | CC0 1.0 | https://freesound.org/people/rokenjocu/sounds/262118/ | https://cdn.freesound.org/previews/262/262118_4883517-hq.mp3 | 2026-12-10 |
| 268225 | Woosh 1.mp3 | XxChr0nosxX | CC0 1.0 | https://freesound.org/people/XxChr0nosxX/sounds/268225/ | https://cdn.freesound.org/previews/268/268225_5078136-hq.mp3 | 2026-12-10 |
| 268226 | Woosh 2.mp3 | XxChr0nosxX | CC0 1.0 | https://freesound.org/people/XxChr0nosxX/sounds/268226/ | https://cdn.freesound.org/previews/268/268226_5078136-hq.mp3 | 2026-12-10 |
| 268227 | Swing.mp3 | XxChr0nosxX | CC0 1.0 | https://freesound.org/people/XxChr0nosxX/sounds/268227/ | https://cdn.freesound.org/previews/268/268227_5078136-hq.mp3 | 2026-12-10 |
| 271370 | singing bowl strike sound | inoshirodesign | CC0 1.0 | https://freesound.org/people/inoshirodesign/sounds/271370/ | https://cdn.freesound.org/previews/271/271370_5159066-hq.mp3 | 2026-12-10 |
| 273870 | water drop 1.aif | beskhu | CC0 1.0 | https://freesound.org/people/beskhu/sounds/273870/ | https://cdn.freesound.org/previews/273/273870_1031833-hq.mp3 | 2026-12-10 |
| 280206 | Singing bowl | SuzyFox | CC0 1.0 | https://freesound.org/people/SuzyFox/sounds/280206/ | https://cdn.freesound.org/previews/280/280206_3471543-hq.mp3 | 2026-12-10 |
| 319226 | Single rock hitting wood.wav | worthahep88 | CC0 1.0 | https://freesound.org/people/worthahep88/sounds/319226/ | https://cdn.freesound.org/previews/319/319226_3443504-hq.mp3 | 2026-12-10 |
| 319228 | Single Rock hitting wood 2.wav | worthahep88 | CC0 1.0 | https://freesound.org/people/worthahep88/sounds/319228/ | https://cdn.freesound.org/previews/319/319228_3443504-hq.mp3 | 2026-12-10 |
| 326304 | sandfall5.wav | Wagna | CC0 1.0 | https://freesound.org/people/Wagna/sounds/326304/ | https://cdn.freesound.org/previews/326/326304_3271346-hq.mp3 | 2026-12-10 |
| 331719 | Belt Buckle | IndigoRay | CC0 1.0 | https://freesound.org/people/IndigoRay/sounds/331719/ | https://cdn.freesound.org/previews/331/331719_2887210-hq.mp3 | 2026-12-10 |
| 343462 | Real Coin Drop | Rocotilos | CC0 1.0 | https://freesound.org/people/Rocotilos/sounds/343462/ | https://cdn.freesound.org/previews/343/343462_1400623-hq.mp3 | 2026-12-10 |
| 348022 | Water Drop 01 | LilMati | CC0 1.0 | https://freesound.org/people/LilMati/sounds/348022/ | https://cdn.freesound.org/previews/348/348022_6142149-hq.mp3 | 2026-12-10 |
| 350876 | Coin_C_09 | cabled_mess | CC0 1.0 | https://freesound.org/people/cabled_mess/sounds/350876/ | https://cdn.freesound.org/previews/350/350876_5450487-hq.mp3 | 2026-12-10 |
| 364699 | Twig Snap | alegemaate | CC0 1.0 | https://freesound.org/people/alegemaate/sounds/364699/ | https://cdn.freesound.org/previews/364/364699_2531187-hq.mp3 | 2026-12-10 |
| 369428 | Small Gong_Soft Hit_RAW | cabled_mess | CC0 1.0 | https://freesound.org/people/cabled_mess/sounds/369428/ | https://cdn.freesound.org/previews/369/369428_5450487-hq.mp3 | 2026-12-10 |
| 370203 | shield guard | nekoninja | CC0 1.0 | https://freesound.org/people/nekoninja/sounds/370203/ | https://cdn.freesound.org/previews/370/370203_4682356-hq.mp3 | 2026-12-10 |
| 373261 | F Horn - sustain - A3 (MOHorn_sus_A2_v3_1.wav) | sgossner | CC0 1.0 | https://freesound.org/people/sgossner/sounds/373261/ | https://cdn.freesound.org/previews/373/373261_2475994-hq.mp3 | 2026-12-10 |
| 373268 | F Horn - sustain - C4 (MOHorn_sus_C3_v4_1.wav) | sgossner | CC0 1.0 | https://freesound.org/people/sgossner/sounds/373268/ | https://cdn.freesound.org/previews/373/373268_2475994-hq.mp3 | 2026-12-10 |
| 373269 | F Horn - sustain - D3 (MOHorn_sus_D2_v4_1.wav) | sgossner | CC0 1.0 | https://freesound.org/people/sgossner/sounds/373269/ | https://cdn.freesound.org/previews/373/373269_2475994-hq.mp3 | 2026-12-10 |
| 373364 | Glockenspiel - C5 (glock_medium_C5.wav) | sgossner | CC0 1.0 | https://freesound.org/people/sgossner/sounds/373364/ | https://cdn.freesound.org/previews/373/373364_2475994-hq.mp3 | 2026-12-10 |
| 373365 | Glockenspiel - C6 (glock_medium_C6.wav) | sgossner | CC0 1.0 | https://freesound.org/people/sgossner/sounds/373365/ | https://cdn.freesound.org/previews/373/373365_2475994-hq.mp3 | 2026-12-10 |
| 373368 | Glockenspiel - F#5 (glock_medium_G5.wav) | sgossner | CC0 1.0 | https://freesound.org/people/sgossner/sounds/373368/ | https://cdn.freesound.org/previews/373/373368_2475994-hq.mp3 | 2026-12-10 |
| 373369 | Glockenspiel - F#6 (glock_medium_G6.wav) | sgossner | CC0 1.0 | https://freesound.org/people/sgossner/sounds/373369/ | https://cdn.freesound.org/previews/373/373369_2475994-hq.mp3 | 2026-12-10 |
| 373542 | Percussion - G5 (Triangle6-HitFM_v2_rr1_Sum.wav) | sgossner | CC0 1.0 | https://freesound.org/people/sgossner/sounds/373542/ | https://cdn.freesound.org/previews/373/373542_2475994-hq.mp3 | 2026-12-10 |
| 373565 | Harp - D4 (KSHarp_D4_mf.wav) | sgossner | CC0 1.0 | https://freesound.org/people/sgossner/sounds/373565/ | https://cdn.freesound.org/previews/373/373565_2475994-hq.mp3 | 2026-12-10 |
| 373566 | Harp - D6 (KSHarp_D6_mf.wav) | sgossner | CC0 1.0 | https://freesound.org/people/sgossner/sounds/373566/ | https://cdn.freesound.org/previews/373/373566_2475994-hq.mp3 | 2026-12-10 |
| 373568 | Harp - E5 (KSHarp_E5_mf.wav) | sgossner | CC0 1.0 | https://freesound.org/people/sgossner/sounds/373568/ | https://cdn.freesound.org/previews/373/373568_2475994-hq.mp3 | 2026-12-10 |
| 373570 | Harp - E#4 (KSHarp_F4_mf.wav) | sgossner | CC0 1.0 | https://freesound.org/people/sgossner/sounds/373570/ | https://cdn.freesound.org/previews/373/373570_2475994-hq.mp3 | 2026-12-10 |
| 373572 | Harp - F#3 (KSHarp_G3_mf.wav) | sgossner | CC0 1.0 | https://freesound.org/people/sgossner/sounds/373572/ | https://cdn.freesound.org/previews/373/373572_2475994-hq.mp3 | 2026-12-10 |
| 373573 | Harp - F#5 (KSHarp_G5_mf.wav) | sgossner | CC0 1.0 | https://freesound.org/people/sgossner/sounds/373573/ | https://cdn.freesound.org/previews/373/373573_2475994-hq.mp3 | 2026-12-10 |
| 373578 | Marimba - B5 (Marimba_hit_Outrigger_B4_loud_01.wav) | sgossner | CC0 1.0 | https://freesound.org/people/sgossner/sounds/373578/ | https://cdn.freesound.org/previews/373/373578_2475994-hq.mp3 | 2026-12-10 |
| 373580 | Marimba - C5 (Marimba_hit_Outrigger_C4_loud_01.wav) | sgossner | CC0 1.0 | https://freesound.org/people/sgossner/sounds/373580/ | https://cdn.freesound.org/previews/373/373580_2475994-hq.mp3 | 2026-12-10 |
| 373583 | Marimba - E#4 (Marimba_hit_Outrigger_F3_loud_01.wav) | sgossner | CC0 1.0 | https://freesound.org/people/sgossner/sounds/373583/ | https://cdn.freesound.org/previews/373/373583_2475994-hq.mp3 | 2026-12-10 |
| 373586 | Marimba - F#5 (Marimba_hit_Outrigger_G4_loud_01.wav) | sgossner | CC0 1.0 | https://freesound.org/people/sgossner/sounds/373586/ | https://cdn.freesound.org/previews/373/373586_2475994-hq.mp3 | 2026-12-10 |
| 374274 | Tubular Bells - C5 (TB_hit_C5_v4_rr1.wav) | sgossner | CC0 1.0 | https://freesound.org/people/sgossner/sounds/374274/ | https://cdn.freesound.org/previews/374/374274_2475994-hq.mp3 | 2026-12-10 |
| 374275 | Tubular Bells - F#4 (TB_hit_G4_v4_rr1.wav) | sgossner | CC0 1.0 | https://freesound.org/people/sgossner/sounds/374275/ | https://cdn.freesound.org/previews/374/374275_2475994-hq.mp3 | 2026-12-10 |
| 381853 | wind_gust_short_sqeeeek.wav | sqeeeek | CC0 1.0 | https://freesound.org/people/sqeeeek/sounds/381853/ | https://cdn.freesound.org/previews/381/381853_4277312-hq.mp3 | 2026-12-10 |
| 397548 | Page Turn 01 | LilMati | CC0 1.0 | https://freesound.org/people/LilMati/sounds/397548/ | https://cdn.freesound.org/previews/397/397548_6142149-hq.mp3 | 2026-12-10 |
| 398698 | Slow Pebble Tumble.wav | bbrocer | CC0 1.0 | https://freesound.org/people/bbrocer/sounds/398698/ | https://cdn.freesound.org/previews/398/398698_4297074-hq.mp3 | 2026-12-10 |
| 447910 | Plop! | Breviceps | CC0 1.0 | https://freesound.org/people/Breviceps/sounds/447910/ | https://cdn.freesound.org/previews/447/447910_9159316-hq.mp3 | 2026-12-10 |
| 464302 | PaperSlide.wav | eyesonlegs | CC0 1.0 | https://freesound.org/people/eyesonlegs/sounds/464302/ | https://cdn.freesound.org/previews/464/464302_775844-hq.mp3 | 2026-12-10 |
| 466020 | Living Room Impulse | Fission9 | CC0 1.0 | https://freesound.org/people/Fission9/sounds/466020/ | https://cdn.freesound.org/previews/466/466020_9395330-hq.mp3 | 2026-12-10 |
| 471160 | embers 2.wav | AuDRoger | CC0 1.0 | https://freesound.org/people/AuDRoger/sounds/471160/ | https://cdn.freesound.org/previews/471/471160_9938764-hq.mp3 | 2026-12-10 |
| 484968 | Quiet Page Turn - 8 | SpaceJoe | CC0 1.0 | https://freesound.org/people/SpaceJoe/sounds/484968/ | https://cdn.freesound.org/previews/484/484968_6150892-hq.mp3 | 2026-12-10 |
| 494797 | Jacket/Cloth Rustle 9 | brandondelehoy | CC0 1.0 | https://freesound.org/people/brandondelehoy/sounds/494797/ | https://cdn.freesound.org/previews/494/494797_4682121-hq.mp3 | 2026-12-10 |
| 496188 | Whoosh (Clothing Drag) | JonasTisell | CC0 1.0 | https://freesound.org/people/JonasTisell/sounds/496188/ | https://cdn.freesound.org/previews/496/496188_3910073-hq.mp3 | 2026-12-10 |
| 549899 | small wine glass.wav | Tairblenn | CC0 1.0 | https://freesound.org/people/Tairblenn/sounds/549899/ | https://cdn.freesound.org/previews/549/549899_11663790-hq.mp3 | 2026-12-10 |
| 549900 | medium wine glass.wav | Tairblenn | CC0 1.0 | https://freesound.org/people/Tairblenn/sounds/549900/ | https://cdn.freesound.org/previews/549/549900_11663790-hq.mp3 | 2026-12-10 |
| 569109 | Short Wind/Air Woosh \| A gust of wind | NIKOKnecht | CC0 1.0 | https://freesound.org/people/NIKOKnecht/sounds/569109/ | https://cdn.freesound.org/previews/569/569109_10612333-hq.mp3 | 2026-12-10 |
| 630018 | Singular Coin Dropping.wav | Flem0527 | CC0 1.0 | https://freesound.org/people/Flem0527/sounds/630018/ | https://cdn.freesound.org/previews/630/630018_12715066-hq.mp3 | 2026-12-10 |
| 649853 | buckle clipping.wav | korry999 | CC0 1.0 | https://freesound.org/people/korry999/sounds/649853/ | https://cdn.freesound.org/previews/649/649853_12540805-hq.mp3 | 2026-12-10 |
| 714566 | Fire Crackling - Cozy Campfire & Fireplace SFX | LilMati | CC0 1.0 | https://freesound.org/people/LilMati/sounds/714566/ | https://cdn.freesound.org/previews/714/714566_6142149-hq.mp3 | 2026-12-10 |
| 841989 | Sing bowl ring | Tpkmusic | CC0 1.0 | https://freesound.org/people/Tpkmusic/sounds/841989/ | https://cdn.freesound.org/previews/841/841989_17925993-hq.mp3 | 2026-12-10 |
| 844258 | Sword Tap | Foxfire- | CC0 1.0 | https://freesound.org/people/Foxfire-/sounds/844258/ | https://cdn.freesound.org/previews/844/844258_12873144-hq.mp3 | 2026-12-10 |

### Downloaded from Freesound (CC0, same checks) but not used by the current renders (25)

| id | title | author | licence | sound page | date |
|---|---|---|---|---|---|
| 59988 | SWOSH-01 44.1kHz | qubodup | CC0 1.0 | https://freesound.org/people/qubodup/sounds/59988/ | 2026-12-10 |
| 60013 | Whoosh | qubodup | CC0 1.0 | https://freesound.org/people/qubodup/sounds/60013/ | 2026-12-10 |
| 60024 | swosh swinging sword 37.flac | qubodup | CC0 1.0 | https://freesound.org/people/qubodup/sounds/60024/ | 2026-12-10 |
| 94024 | BurmaBell.aif | LozKaye | CC0 1.0 | https://freesound.org/people/LozKaye/sounds/94024/ | 2026-12-10 |
| 149765 | Crystal Bowl G4 #6 .wav | caiogracco | CC0 1.0 | https://freesound.org/people/caiogracco/sounds/149765/ | 2026-12-10 |
| 169855 | Wind Chime (G-003) +.wav | GnoteSoundz | CC0 1.0 | https://freesound.org/people/GnoteSoundz/sounds/169855/ | 2026-12-10 |
| 178615 | The Rustle of a Bush | Montacue | CC0 1.0 | https://freesound.org/people/Montacue/sounds/178615/ | 2026-12-10 |
| 251464 | twig snap classic.wav | martian | CC0 1.0 | https://freesound.org/people/martian/sounds/251464/ | 2026-12-10 |
| 252847 | 20141025 Kijjaz - IR New Office 01.aiff | kijjaz | CC0 1.0 | https://freesound.org/people/kijjaz/sounds/252847/ | 2026-12-10 |
| 344334 | TD_F4_mallet.wav | nemaavla | CC0 1.0 | https://freesound.org/people/nemaavla/sounds/344334/ | 2026-12-10 |
| 352719 | Woosh (stick swung in the air) | Dalesome | CC0 1.0 | https://freesound.org/people/Dalesome/sounds/352719/ | 2026-12-10 |
| 353125 | Paper Rustle | BenjaminNelan | CC0 1.0 | https://freesound.org/people/BenjaminNelan/sounds/353125/ | 2026-12-10 |
| 367182 | swing.mp3 | GaussTheWizard | CC0 1.0 | https://freesound.org/people/GaussTheWizard/sounds/367182/ | 2026-12-10 |
| 373567 | Harp - E3 (KSHarp_E3_mf.wav) | sgossner | CC0 1.0 | https://freesound.org/people/sgossner/sounds/373567/ | 2026-12-10 |
| 374272 | Tubular Bells - E#5 (TB_hit_F5_v3_rr1.wav) | sgossner | CC0 1.0 | https://freesound.org/people/sgossner/sounds/374272/ | 2026-12-10 |
| 398496 | wind chimes - single 04.wav | Anthousai | CC0 1.0 | https://freesound.org/people/Anthousai/sounds/398496/ | 2026-12-10 |
| 422513 | Swinging staff whoosh (strong) 04.wav | Nightflame | CC0 1.0 | https://freesound.org/people/Nightflame/sounds/422513/ | 2026-12-10 |
| 425209 | water_drop.wav | velkstar | CC0 1.0 | https://freesound.org/people/velkstar/sounds/425209/ | 2026-12-10 |
| 449996 | whoosh_short_mid.wav | DJT4NN3R | CC0 1.0 | https://freesound.org/people/DJT4NN3R/sounds/449996/ | 2026-12-10 |
| 471147 | Sword slide.wav | AuDRoger | CC0 1.0 | https://freesound.org/people/AuDRoger/sounds/471147/ | 2026-12-10 |
| 501015 | Leather Stress 1 (Short) | Crinkem | CC0 1.0 | https://freesound.org/people/Crinkem/sounds/501015/ | 2026-12-10 |
| 581594 | Sword draw unsheathe | SamsterBirdies | CC0 1.0 | https://freesound.org/people/SamsterBirdies/sounds/581594/ | 2026-12-10 |
| 691805 | G4 soft - kalimba | hollandm | CC0 1.0 | https://freesound.org/people/hollandm/sounds/691805/ | 2026-12-10 |
| 730078 | paper-slide | brokenmachinery | CC0 1.0 | https://freesound.org/people/brokenmachinery/sounds/730078/ | 2026-12-10 |
| 810426 | temple bowl | midge-f | CC0 1.0 | https://freesound.org/people/midge-f/sounds/810426/ | 2026-12-10 |

## Notes on specific sources

- VSCO 2 Community Edition (Versilian Studios, uploaded to Freesound by sgossner, CC0): harp, glockenspiel, marimba, tubular bells and F horn notes. Their Freesound titles are off by a semitone in places (e.g. "Harp - F#3 (KSHarp_G3_mf.wav)"); the render script retunes from measured pitches, not titles.
- 466020 (Fission9, "Living Room Impulse") is used as the shared room reverb (direct sound removed, 0.32 s, band-limited).
- Freesound uploads by the account "zapsplat.com" and by deleted users were deliberately skipped.
