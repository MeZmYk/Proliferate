# Proliferate for Android: technical plan (R21 arch)

Status: plan + groundwork done on the PC (no Android SDK yet). Written so a build worker can execute it in one sitting
once the SDK is installed on `E:\Android`. Evidence is file:line in this repository (lines as of 2026-12-11).

Goal (owner): an APK he can sideload on his phone and attach to the GitHub release next to the PC zip, with nothing
that blocks a later Play Store release. One codebase: the same web UI (`bridge/web/app`), the same Forge engine, the same
Java bridge, and a phone that can join or host "Play with friends" games with the PC app.

Architecture in one picture:

```
 APK (app.proliferate)
 +-- MainActivity (Kotlin or Java)           WebView  --http://127.0.0.1:<port>/app/-->  in-process app server
 |     - WebView, file picker, share sheet,                    ws://127.0.0.1:<wsPort>/   (Netty, as today)
 |       back button, lifecycle -> pause                                                   |
 +-- EngineService/holder (same process)  --> TesterServer routes + AppServer + OnlineHost + LiveGame (bridge.jar)
 |                                             Forge: forge-core / game / ai / gui jars (NOT forge-gui-desktop)
 +-- assets/ : web.zip (bridge/web minus fixtures) + forge-res.zip (res minus music/skins/languages)
       unpacked to filesDir on first run / after an update
```

---------------------------------------------------------------------------------------------------------------------

## 0. Groundwork already in the bridge (R21 arch, desktop unchanged)

| What | Files | Why |
|---|---|---|
| `Platform` (VM detection, `setForgeGui(...)`) | `bridge/src/mtgar/bridge/Platform.java` (new) | the one switch a host uses; desktop default untouched |
| `ForgeHeadlessGui implements IGuiBase` (no java.awt / javax.swing) | `bridge/src/mtgar/bridge/ForgeHeadlessGui.java` (new) | `forge.GuiDesktop` (forge-gui-desktop, Swing) was the bridge's only Forge class outside forge-core/game/ai/gui |
| `LiveGame.initForge()` asks `Platform.forgeGui(GuiDesktop::new)` | `LiveGame.java:69` | desktop still gets `GuiDesktop` |
| `HttpCall` (the 9 methods of `HttpExchange` the routes use) + `JdkHttpCall` (desktop adapter) | `HttpCall.java`, `JdkHttpCall.java` (new); signature-only change in `AppServer`, `AppUpdate`, `CardSync`, `CurveStats`, `OnlineHost`, `Optimizer`, `OptimizerApi`, `TesterServer`, `ValuePack` | Android has no `com.sun.net.httpserver`; the routes no longer depend on it. Only `TesterServer.start` (`TesterServer.java:103-127`) and `JdkHttpCall` still touch the JDK server |
| Test `platformSeams` | `bridge/test/mtgar/bridge/PlatformTests.java`, registered in `LiveTests.java` | UI-thread semantics, dialog answers, VM detection |

Proof that the engine runs without Swing: 17 game/route tests (liveDemoVsAi, opponentRespondsToAttack,
ordersModesSacrificeDiscard, splitDamage, libraryChoices, floatMana, xKickerPlaneswalker, commanderPod, networkVsAi,
reconnectMidGame, cardLookup, deckImport, testerServer, valuePackBrackets, choicesPalmDuoDoubleFirst, concedeMidInput,
mandatoryLoopDraw) PASS with `-Dproliferate.forgeGui=headless` and Forge's profile/cache redirected
(`-Dforge.ios.userDir/-Dforge.ios.cacheDir`), no AWT/Swing line in the log. Details: `docs/QA-R14/r21-arch.md`.

---------------------------------------------------------------------------------------------------------------------

## 1. Inventory: what does not work on Android (ART) and its replacement

Rule that keeps the work small: ART loads classes lazily and only fails (`NoClassDefFoundError`) when a missing class is
actually USED. A reference to `java.awt.Desktop` inside a branch that never runs on the phone is harmless (Forge's own
Android port relies on the same: `forge-gui-android/proguard.cfg` `-dontwarn java.awt.** javax.**`). So the list splits
into "reached on the phone: must be replaced" and "never reached on the phone: leave, but keep it unreached".

### 1a. Reached on the phone: must be replaced

| # | Desktop-only piece | Where (file:line) | Replacement on Android |
|---|---|---|---|
| A1 | `forge.GuiDesktop` (Swing) as Forge's IGuiBase | `LiveGame.java:69` (`ScriptedGame.java:61`, `SnapshotGame.java:64` are CLI tools, excluded) | DONE: `Platform.setForgeGui(() -> new ForgeHeadlessGui(filesDir + "/forge/"))` before `LiveGame.initForge()` |
| A2 | `com.sun.net.httpserver.HttpServer` (the app's HTTP server) | `TesterServer.java:103-127` (`start`) | `AndroidHttpFront` (android module) on **Netty** (already in the APK via forge-gui: `netty-all 4.1.115`, `engine/forge/forge-gui/pom.xml:51-52`; the bridge already serves HTTP with it, `OnlineHost.java:1301`, `WebSocketServer.java:107`): `HttpServerCodec` + `HttpObjectAggregator(16 MB = TesterServer.MAX_REQUEST_BODY)` -> an `HttpCall` impl -> the same `TesterServer.serve`. Needs one small bridge change: make `TesterServer.serve(HttpCall)` package-visible + a public `TesterServer.dispatch(HttpCall)` that runs the slow-route split (`TesterServer.java:114-125`). Bind 127.0.0.1 only. |
| A3 | `com.sun.net.httpserver.HttpExchange` in every route handler | 24 signatures in 9 files | DONE: `HttpCall` |
| A4 | `java.net.http.HttpClient` (absent on Android at every API level) | `AppUpdate.java:62`, `CardSync.java:116`, `OnlineHost.java:107`, `OptimizerOnline.java:54`, `OptimizerPrices.java:247`, `ScryfallBulk.java:378-381`, `Upnp.java:121`, `ValuePack.java:335`, (`ProliferateMain.java:335/350/373`, `Updater.java:317`: desktop launcher, excluded) | New `Net` facade in the bridge: `Net.get(url, headers, timeout) -> Net.Response{status, headers, bytes / stream}`, `Net.post(...)`. Desktop impl = today's `HttpClient` code (behaviour identical); Android impl = `HttpURLConnection` (on Android backed by OkHttp; supports redirects, timeouts, TLS). Do it file by file: each file has 1-3 `send` calls. |
| A5 | `java.net.http.WebSocket` client | `OnlineHost.java:1126-1199` (`Upstream`: a friend's table -> the local game WebSocket), `OnlineHost.java:1504-1529` (`RelayLink`: host -> relay), `WebSocketClientChannel.java:54` (CLI client, excluded) | Netty WebSocket client (`WebSocketClientHandshakerFactory`, `io.netty.handler.codec.http.websocketx`), behind a tiny `Net.WebSocketListener` interface mirroring `onOpen/onText/onClose/onError`. Upstream only talks to `ws://127.0.0.1`, the relay needs `wss://` (Netty `SslContextBuilder.forClient()`; Android's TLS provider works with Netty's JDK SSL engine). |
| A6 | `java.lang.management` memory guard | `GameWatchdog.java:136-175` | Not a crash (`oldGen()` catches `Error`, returns null), but on the phone the "board too big" guard is OFF and a huge board would kill the app. Add an Android branch in `checkMemory`: `Runtime.totalMemory()-freeMemory()` vs `maxMemory()` after `System.gc()` throttled to once per MEM_EVERY*10 checks, or `Debug.getRuntimeStat("art.gc.bytes-allocated")`-free variant. Phone heap is small (section 3.8), so this matters more than on the PC. |
| A7 | `System.exit(0)` from Quit | `AppServer.java:113` (`/api/app/quit`) | On Android: route to the Activity (`finishAndRemoveTask()`), never `System.exit`. Add `Platform.setExit(IntConsumer)` (default `System::exit`) and call it at `AppServer.java:113`. The web app should hide Quit on Android anyway (`/api/status` gets `"platform":"android"`). |
| A8 | Open folder / open URL in the OS | `AppServer.java:489-496` (explorer.exe / `java.awt.Desktop.open`), `LiveGame.java:545-549` (`openUrl`, only from `--open-window`) | `Platform.setFolderOpener`/`setUrlOpener` hooks; Android: no folder button (decks are inside the app; offer Export/Share instead), URLs -> `Intent.ACTION_VIEW`. The WebView must also send `target=_blank` / `window.open` (`views/home.js:225`) to the system browser (`WebViewClient.shouldOverrideUrlLoading` + `WebChromeClient.onCreateWindow`). |
| A9 | Card picture folders under `%LOCALAPPDATA%\Forge` and `~/Desktop/NeoForge` | `AppServer.java:71-80`, `LiveGame.java:596-597` | Harmless (dirs do not exist -> skipped) but make the list come from `Platform` so the phone can add its own image cache dir (section 3.6). |
| A10 | `Release.dataDir()` = `%LOCALAPPDATA%\Proliferate` or `~/.proliferate` | `Release.java:182-188` | Already overridable: the Android host sets `System.setProperty("proliferate.data", filesDir + "/data")` before anything else. No code change. |
| A11 | Forge profile/cache dirs (`%APPDATA%\Forge`, `%LOCALAPPDATA%\Forge\Cache`) | `engine/forge/forge-gui/.../ForgeProfileProperties.java:158-200` | DONE by `ForgeHeadlessGui.isRunningOnDesktop()==false`: Forge uses `ASSETS/data` and `ASSETS/cache` (or `forge.ios.userDir`/`forge.ios.cacheDir` if set). On ART `user.home` is empty, so the desktop branch would throw (`ForgeProfileProperties.java:176`). |
| A12 | `Upnp` (SSDP multicast, SOAP over `HttpClient`) | `Upnp.java:121-122, 290-354, 449, 485, 588` | SOAP calls via `Net` (A4). SSDP needs `WifiManager.MulticastLock` + `CHANGE_WIFI_MULTICAST_STATE`; on mobile data (CGNAT) it can never work, `Upnp` already detects private/CGNAT public addresses and stops. v1: allow only on Wi-Fi. |
| A13 | `ProcessHandle.current().pid()` | `AppUpdate.java:485` (self-update restart) | AppUpdate's install path is desktop-only: on Android the update flow is "open the release page" (section 5.5). Keep `AppUpdate.api` reachable for the check, disable `/api/update/install` on Android. |
| A14 | Thread pools sized for a PC | `TesterServer.java:113` (48 HTTP threads), `TesterServer.java:139` (slow pool), `TesterServer.java:545-547` (`maxGameThreads` up to 16), `DeckTester.java:63` (2) | Android: HTTP 8 threads, slow pool 2, `maxGameThreads()` = 1 (heap, section 3.8). Make `maxGameThreads` consult `Platform.ANDROID`. |

### 1b. Never reached on the phone: excluded or left as is

| Piece | Where | On Android |
|---|---|---|
| Launcher / packaging (`ProliferateMain`: ProcessBuilder child JVM, jlink runtime, CDS, `-XX:+ExitOnOutOfMemoryError`, `javax.swing.JOptionPane` error box, `FileSystemView` Documents, Edge/Chrome `--app` window, `%LOCALAPPDATA%\Proliferate\window-profile`) | `ProliferateMain.java:87-178, 191-215, 269, 298-307, 335-490`; `tools/package-app.ps1` steps 3-4 (jlink with `jdk.httpserver`, `jdk.management`; jpackage) | Not in the APK. The Activity is the launcher. |
| Self-updater (`Updater`: ProcessBuilder `Proliferate.exe`, `ProcessHandle.of`, file swap) | `Updater.java:203, 250, 291, 304-317` | In the jar (AppUpdate references its constants) but never run: `/api/update/install` is off on Android (A13). |
| CLI tools with `System.exit` | `Client`, `DeckCheck`, `DeckImport.main`, `DeckTester.main`, `ScriptedGame`, `SnapshotGame`, `CardSync.main`, `LiveGame.main` (`LiveGame.java:561, 637`) | `main` methods are never called; leave in the jar (or exclude the 4 pure CLI classes). |
| `TesterServer.startIdleExit` -> `System.exit` | `TesterServer.java:188-216` | Not started on Android (the app process lifetime is the Activity's). |
| `System.setProperty("java.awt.headless","true")` | `LiveGame.java:68` | Harmless. |
| `JdkHttpCall`, `TesterServer.start` | new / `TesterServer.java:103` | Not called on Android (A2). |
| Desktop dev tools in `bridge/Launcher.java` (Maven, javac, `forge-run` packing) | `bridge/Launcher.java` | Build-time only on the PC. |

Keep it unreached: add a build check (section 5.3) that lists every reference from `bridge.jar` to
`java.awt|javax.swing|javax.sound|com.sun.net.httpserver|java.net.http|java.lang.management|forge.GuiDesktop` with
`jdeps -verbose:class` and fails when a class outside the allowlist above gains one.

### 1c. Java 17 language and library features vs Android (minSdk 26, D8/R8 + core library desugaring)

Counts in `bridge/src/mtgar/bridge` (2026-12-11):

| Feature | Count | On Android |
|---|---|---|
| `record` | 49 in 31 files | D8 desugars records for minSdk < 34 (AGP 8.x). No Gson binding to records in the bridge (checked: `fromJson` only into `JsonObject`), so the lost `isRecord()` does not matter. |
| `instanceof` patterns (95), switch `->` (177) | | javac-only syntax: no runtime support needed. |
| `sealed`, text blocks, `.formatted` | 0 | - |
| `List.of / Set.of / Map.of / Map.entry / copyOf` | 109 / 42 / 11 / 18 / 4 | API 30; D8 backports them for lower minSdk. |
| `String.isBlank` (65), `.lines()` (2), `.repeat` (1), `Optional.isEmpty/orElseThrow()` | | Java 11; D8 backports `isBlank/repeat/strip`; `lines()` -> verify with Lint. |
| `InputStream.readAllBytes` (17), `readNBytes` (3), `transferTo` (1) | | API 33. Not backported everywhere: **verify with Lint NewApi**; fallback a 10-line `IoCompat.readAll(InputStream)`. |
| `Files.readString` (21) / `Files.writeString` (21), `Path.of` (26), `ATOMIC_MOVE` (7), `Files.walk/list` (10) | | java.nio.file exists from API 26. `readString/writeString/Path.of` are Java 11: provided by core library desugaring with `desugar_jdk_libs_nio` (2.x); else `IoCompat`. |
| `Stream.toList()` | 11 in 5 files | API 34; `desugar_jdk_libs` 2.x provides it (verify), else `collect(Collectors.toList())`. |
| `CompletableFuture` (8) | | API 24. |
| `ProcessHandle` (5) | | absent; only in desktop-only classes (1b, A13). |

Forge itself is compiled with `release 17` (`engine/forge/pom.xml:27`) and Forge's Android port ships it with d8
`minApi 26` and no core-library desugaring (`forge-gui-android/pom.xml:312-326`); forge-core/game/ai use no
java.awt/javax.swing/java.net.http (Explore sweep), forge-gui only in `forge/download/AutoUpdater.java:11-12`
(desktop-only).

Decision: **minSdk 26** (Android 8.0, same as Forge's port; covers ~97 % of active devices), **compileSdk/targetSdk 36**
(Play requires the current target for new apps), Java 17 source/target, `isCoreLibraryDesugaringEnabled = true` with
`com.android.tools:desugar_jdk_libs_nio:2.1.x`. The bridge and Forge come in as jars (section 5.2), which Lint does not
scan, so the build worker runs one extra check: build once with **minSdk 26 on an API 26-29 emulator or device** and
run the smoke test (section 5.4); any `NoSuchMethodError` there goes into `IoCompat`.

---------------------------------------------------------------------------------------------------------------------

## 2. What we reuse from Forge's own Android port (`engine/forge/forge-gui-android`, `forge-gui-mobile`)

Facts (from the code):

- Build: **Maven** with `com.simpligility android-maven-plugin 4.6.2` (pom:270), `androidPlatform 35`,
  `buildTools 35.0.0` (pom:19-20), d8 `minApi 26` + multidex (pom:312-326), ProGuard not R8 (`proguard.cfg`),
  manifest package `forge.app`, minSdk 26 / target 35 (`AndroidManifest.xml:3-7`), `largeHeap="true"` (:39), many
  storage permissions incl. `MANAGE_EXTERNAL_STORAGE` and `REQUEST_INSTALL_PACKAGES` (:11-28).
- Card data is NOT in the APK: on first run `AssetsDownloader.checkForUpdates` (`forge-gui-mobile/src/forge/assets/
  AssetsDownloader.java:38`) downloads `assets.zip` (~160 MB, `:50`, `:277`) and unzips it with
  `GuiDownloadZipService.downloadAndUnzip` (`forge-gui/.../gui/download/GuiDownloadZipService.java:69,151`) into
  `getObbDir()/Forge/` (API > 29) or `/sdcard/Forge/` (`forge-gui-android/src/forge/app/Main.java:542`). The zip is made
  by the `android-release-packaging` profile: `res/**` minus `cardsfolder`, plus `cardsfolder.zip` (pom:487-511).
- `CardStorageReader` reads `res/cardsfolder/cardsfolder.zip` directly (`forge-core/.../CardStorageReader.java:97-105`),
  in parallel chunks (:257-275). Lazy card loading exists (`loadCardsLazily`, :80) but FModel forces it OFF on mobile
  (`forge-gui/.../model/FModel.java:235`).
- `GuiMobile implements IGuiBase` (`forge-gui-mobile/src/forge/GuiMobile.java:46`) is libgdx-bound
  (`isLibgdxPort()==true`, :69) and changes prompt behaviour in `PlayerControllerHuman`, `InputPayMana`, `InputConfirm`.
- Native `.so` (libgdx, freetype, box2d, sentry) for 4 ABIs: needed only by libgdx.

What we reuse:

| Reuse | How |
|---|---|
| The engine jars: forge-core, forge-game, forge-ai, forge-gui (+ their deps: guava-android 33.3.1, commons-lang3/text/math3, gson 2.13.2, netty-all, xstream, jgrapht, lz4, tinylog, sentry core) | same versions; NOT forge-gui-desktop, NOT forge-gui-mobile / libgdx / native .so (our UI is the WebView). Exclude jetty-* and jupnp from the APK if R8 shows them unused (the bridge's UPnP is its own `Upnp.java`). |
| `minSdk 26`, d8 multidex, Java 17 | same |
| Their keep rules | `-dontobfuscate`, `-keep class forge.** { *; }` (Forge uses reflection and enum class lookups), keep xstream, guava, commons.lang3, tinylog/slf4j `META-INF/services` (the android-maven-plugin dropped them; with Gradle keep `META-INF/services/**` in `packaging.resources`), plus ours: `-keep class mtgar.** { *; }`, gson, netty (`-keep class io.netty.** { *; }`, `-dontwarn io.netty.**`), `-dontwarn java.awt.** javax.swing.** javax.sound.** com.sun.net.httpserver.** java.net.http.** java.lang.management.** forge.GuiDesktop`. v1 may ship with `isMinifyEnabled = false` (bigger APK, no keep-rule risk). |
| `cardsfolder.zip` packing | we already ship `engine/forge/forge-run/res/cardsfolder/cardsfolder.zip` (16.8 MB, made by `bridge/Launcher.java` `packCards`, :474+). |
| `.nomedia`, onLowMemory/onTrimMemory hooks (`Main.java:551-554, 599-607`) | same idea |

What we do NOT copy: the 160 MB first-run download (ours is small enough to bundle, section 3.5), external-storage
permissions (Play-hostile; we use app-private storage only), `REQUEST_INSTALL_PACKAGES` (Play restricts it), Sentry
crash upload (privacy promise: "no tracking"; Forge only calls Sentry breadcrumbs, harmless without `Sentry.init`),
libgdx.

---------------------------------------------------------------------------------------------------------------------

## 3. Design

### 3.1 Identity (Play-safe)

- applicationId / namespace: **`app.proliferate`** (no "magic", "mtg", "gathering", "wizards"; the Java packages
  `mtgar.bridge` stay internal and are not user-visible: fine, but do not show them in UI or store text).
- App name "Proliferate", our own bloom icon (`tools/assets/brand/`), adaptive icon from it. No WotC marks, no card art
  bundled (pictures load from Scryfall at runtime, as on the PC). Fan Content Policy text in the About screen (same
  as README.txt in `tools/package-app.ps1:86-98`).
- Permissions: `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE` + `CHANGE_WIFI_MULTICAST_STATE` (UPnP/LAN host,
  optional), `POST_NOTIFICATIONS` only if a foreground service is added later. Nothing else (no storage permissions:
  file picker + share sheet give access per file). If the target SDK enforces the new local-network permission
  (Android 17 "local network protection"), request it only when the user opens Play with friends.

### 3.2 Process layout and the in-process server

- One process. `ProliferateApp : Application` starts an `Engine` singleton on a background thread:
  1. `System.setProperty("proliferate.data", filesDir/data)`, `mtgar.*` properties for the phone (section 3.8).
  2. Unpack assets if needed (section 3.5).
  3. `Platform.setForgeGui(() -> new ForgeHeadlessGui(filesDir + "/forge/"))`; set the exit / URL hooks (A7, A8).
  4. Create `TesterServer(myDecks = filesDir/user/decks, results = filesDir/user/results, page = filesDir/web/tester.html)`,
     `enableApp(wsPort)`, `app.prefs = new AppServer.Prefs(filesDir/user/prefs.json)`, `configureOnline(...)`.
     (A small public `TesterServer.forAndroid(...)` factory keeps the constructor package-private.)
  5. Start `AndroidHttpFront` on **127.0.0.1:7778** (fallback: next free of 7790-7799), game WebSocket on the next port
     (as the PC: `--ws-port`), then `LiveGame.initForge()` in the background (~10-30 s on a phone: show the web app's
     existing "Loading cards" state; `/api/status` already reports `forgeReady`).
- Why a loopback HTTP server and not `WebViewAssetLoader` / `shouldInterceptRequest`: `shouldInterceptRequest` cannot
  see POST bodies and cannot carry WebSockets; the web app uses both (`common/api.js`, `common/game.js`). The loopback
  server keeps the web app byte-identical to the PC.
- Library choice: **Netty**, already shipped (Apache-2.0, GPL-3 compatible, used by the bridge's game server). No new
  dependency. (Alternatives checked: NanoHTTPD = BSD-3, Java-WebSocket = MIT: both GPL-compatible but would duplicate
  what Netty already does. A JS bridge (`addJavascriptInterface`) would need a second transport in the web app: no.)
- **Fixed port matters**: `localStorage` is per origin including the port; a different port each launch would lose the
  web app's local settings. The `prefs.json` mirror (`AppServer.Prefs`, `common/prefsync.js`) restores most of them,
  but keep 7778 stable.
- **Local security**: any app on the phone can connect to 127.0.0.1. The PC's checks (`TesterServer.sameComputer`,
  Host/Origin, `TesterServer.java:268-283`; WS origin guard, `releaseWsOriginGuard`) stay, plus an Android-only launch
  secret: the Activity sets a random cookie `pl_key` for `http://127.0.0.1` with `CookieManager` before loading; the
  front answers 403 to any `/api/*`, `/pic` and WebSocket upgrade without it (cookies are host-scoped, so it also
  reaches the game port). Static `/app/*` files may stay open.
- WebView settings: `javaScriptEnabled`, `domStorageEnabled`, `mediaPlaybackRequiresUserGesture=false` (the table's
  sounds follow the user's settings), `setSupportMultipleWindows(true)` + `onCreateWindow` -> system browser,
  `WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)`. `network_security_config.xml`: cleartext allowed (home
  network play uses `http://192.168.x.y:7780` and `ws://`; Play accepts this with a declared config).
- Back button: `onBackPressed` -> `webView.evaluateJavascript("window.proliferateBack && window.proliferateBack()")`,
  falling back to `webView.goBack()`; the web worker adds `proliferateBack` (closes a modal / goes up one view).

### 3.3 Where things live on the phone (app-private, removed on uninstall, backed up by Android Auto Backup)

| PC | Phone (`context.filesDir` = `/data/data/app.proliferate/files`) |
|---|---|
| `Documents\Proliferate\decks` (my-decks) | `files/user/decks/` (seeded once from the APK's `decks-seed`, like `ProliferateMain` does) |
| `Documents\Proliferate\results` | `files/user/results/` |
| `Documents\Proliferate\prefs.json`, `records.json` | `files/user/prefs.json`, `files/user/records.json` (AppServer puts them next to the decks folder's parent: unchanged code) |
| `%LOCALAPPDATA%\Proliferate` (`Release.dataDir`: update state, logs) | `files/data/` (`proliferate.data` property) |
| `home\forge-run\res` | `files/forge/res/` (unpacked, read-only by convention) |
| Forge profile / cache (`%APPDATA%\Forge`) | `files/forge/data/`, `files/forge/cache/` (ForgeHeadlessGui) |
| `home\web` | `files/web/` (unpacked) |
| card image cache (browser HTTP cache) | WebView HTTP cache (`cacheDir`), see 3.6 |
| logs | `files/data/logs/` + logcat |

`android:allowBackup="true"` with `dataExtractionRules` that include `files/user/` and exclude `files/forge/`,
`files/web/`, caches (big, re-creatable).

### 3.4 Deck import and export

- Paste: the existing Deck Library "Import a list" (textarea) works as is.
- File picker: an `<input type="file">` in the import dialog -> WebView `onShowFileChooser` -> `ACTION_OPEN_DOCUMENT`
  (`text/*`, `application/octet-stream` for `.dck/.dec/.txt`). The web app reads it with `FileReader` and posts the text
  like a paste. (Desktop browsers get the same input for free.)
- Share sheet in: intent filters on `ACTION_SEND` (`text/plain`) and `ACTION_VIEW` (`text/plain`, `*/*` with
  `.txt/.dck/.dec` path patterns). The Activity passes the text to the page: `window.proliferateImport({name,text})`
  (web worker adds it: opens Import with the text filled in).
- Share sheet out: "Share deck" in the deck menu (Android only) -> `window.ProliferateHost.share(name, text)` via a
  minimal `@JavascriptInterface` (only `share` and `openUrl`; nothing that reads files) -> `Intent.ACTION_SEND`.
- Deck code (PC <-> phone without cables): `proliferate:deck:1:` + base64url(deflate(UTF-8 list)). A 100-card list
  is ~2.5 KB text -> ~0.9-1.2 KB code: fits one QR code (version ~25). The PC shows the QR (pure JS QR encoder, our own
  or a GPL-compatible MIT one, vendored), the phone pastes the code or scans it with the system camera / Google Lens
  (which offers "copy text"); the import box accepts a deck code anywhere a list is accepted. No server involved.

### 3.5 Assets: what goes in the APK and first-run unpacking

Measured (deflate level 6, `engine/forge/forge-run/res` minus `music/`, `skins/`, `sound/`, `languages/cardnames-*`,
`cardsync-check.json`, `_cardsync` = the same exclusions as `tools/package-app.ps1:68-77` plus `sound`):
**14,967 files, 57.7 MB raw, 33.8 MB compressed** (cardsfolder.zip 16.8, quest 4.8, deckgendecks 3.4, editions 1.8,
effects 1.6, formats 1.2). Web app: `bridge/web` 29 MB of which `app/table/fixtures` 20 MB (excluded, as in the PC
build) -> ~9 MB (music 4.2, sfx 2.0, brand 0.6).

Decision: **bundle, no first-run download** (APK ~ 33.8 + ~8 + dex ~15-20 MB ≈ **60-70 MB**; Play's limit is 200 MB per
module, so this also works for an AAB later).

- Build: `assets/forge-res.zip` and `assets/web.zip` (store `cardsfolder.zip` inside uncompressed: it is already a zip),
  plus `assets/content.properties` = `{version, sha256 of each zip}`.
- First run and after each update: if `files/forge/.content` != `content.properties`, unzip into `files/forge.new/`,
  `files/web.new/`, then rename over the old ones (atomic swap; a half-unpacked folder is never used), write `.content`.
  On a mid-range phone ~15 k small files take ~10-20 s: show a native progress screen (the WebView cannot load before
  `files/web` exists). Card updates later (CardSync) would write into `files/forge/res/` too.
- `CardSync` (Forge card updates from GitHub) on the phone: v1 OFF (cards update with the app). Its paths are relative
  to Forge's working folder (`CardSync.java:114`, `run`), so enabling it later needs only the folder passed in.

### 3.6 Card pictures

The web app already fetches from Scryfall (`common/images.js:35-45`, rate-limited slot) with `/pic` as a first try for
a local Forge cache (`AppServer.java:229`). On the phone `/pic` finds nothing (no Forge picture folders) and answers 404
once per card -> Scryfall. Caching: WebView's HTTP cache honours Scryfall's cache headers; make it bigger and
persistent by setting `webView.settings.cacheMode = LOAD_DEFAULT` (default) and nothing else for v1. Phase 2: an
on-disk picture cache in `files/cache/pics/` served by `/pic` (the front downloads once with `HttpURLConnection`,
`If-None-Match`), capped (e.g. 300 MB, LRU), with a "Download pictures on Wi-Fi only" setting.

### 3.7 Threading

- Main (UI) thread: Activity/WebView only. Never block it: `Engine` work runs on its own threads (Netty event loops,
  the HTTP worker pool, Forge's game threads, `forge-ui` = ForgeHeadlessGui's single "EDT").
- Forge's game threads need deep stacks: `LiveGame` already starts games on its own threads with a 32 MB stack
  (`BridgeController.java:190` comment, `LiveGame.play`); Android honours the `Thread(group, r, name, stackSize)`
  stack size. Keep it, verify a long combo game on the phone.
- The card database loads on a background thread at start (parallel chunks, `CardStorageReader.java:257-275`).

### 3.8 Memory: the main risk

Measured on the PC (HotSpot, serial GC, `-Dproliferate.forgeGui=headless`):

- after loading the card DB: **~175-200 MB live** (also `docs/QA-R14/perf.md:30`: 185 MB live, 122 k PaperCard).
- a 4-player Commander game: **570-730 MB live** on the PC (`perf.md:57-60`), mostly Forge's undo recorder
  (`GameMemento`, `perf.md:68-74`), whose budget scales with the heap (`UndoManager.java:48`, `maxMemory()/7`).
- `commanderPod` (4 players, turn-capped) passes at `-Xmx256m`; the test `commanderRandomGames` (whose test policies
  also keep every message) runs out of memory at 384 MB and 512 MB with BOTH the desktop GUI and the headless GUI (so
  the GUI is not the cause), and passes at 2 GB.
- With undo OFF (`-Dmtgar.undo=false`) at 512 MB, `commanderRandomGames` finished 2 of its 3 long games (36 and 29
  turns) before running out; `commanderPodRandom` (4 players, random human clicks, undo on) ran out at 512 MB with
  470 MB still live after a full GC. The test policies keep every message they received, so a real app game needs
  less, but **a long 4-player Commander game will not fit in a 512 MB phone heap today**. This is the #1 risk:
  measure on the owner's phone first (a debug APK that logs `maxMemory()` and plays a 4-player pod), before polishing.

Android's per-app Java heap with `android:largeHeap="true"` is `ActivityManager.getLargeMemoryClass()`, typically
**512 MB** on current phones (256-384 MB on low-end ones), independent of total RAM. So:

1. `largeHeap="true"`; at start log `getMemoryClass()/getLargeMemoryClass()/Runtime.maxMemory()`; refuse 4-player
   pods (show a friendly message, offer 1-2 AIs) when `maxMemory() < 400 MB`.
2. Undo: keep it (the owner likes "back out of any spell"), its budget already scales (73 MB at 512 MB). If games die,
   set the undo budget lower on Android via a `mtgar.undo.*` property, or `-Dmtgar.undo=false`
   (`UndoSupport.java:29-32`).
3. Free the last game's undo history at game end (`perf.md:142` P4, never done): helps the PC too.
4. A6: an Android memory guard so a huge board ends as a draw with a message instead of the process dying.
5. Test vs AI / Deck Lab batches: `maxGameThreads()` = 1 on Android, cap games per run (e.g. 10, "on the PC you can run
   more"), keep the screen on during a run (`FLAG_KEEP_SCREEN_ON`) and stop it when the app goes to the background.
6. Phase 2 only if needed: Forge's lazy card loading (`FPref.LOAD_CARD_SCRIPTS_LAZILY`; honoured because we do NOT set
   `GuiBase.setIsAndroid`), but CardLookup's typo suggestions and the Deck Lab read all cards: needs a name index first.

### 3.9 AI speed on a phone

Phone cores are ~2-4x slower than the owner's PC for Forge's AI. Defaults on Android: Normal speed (not Fast), AI
think budget as the PC (`aiThinkSeconds`), "Strong AI" off by default for 4-player pods; Test vs AI: 1 game thread,
10 games default / 50 max; Deck Lab analyses that run games (ladder) capped the same way. All via `/api/status`
`"platform":"android"` + `"limits":{...}` so the web app greys out and explains ("on the phone: up to 10 games").

### 3.10 Lifecycle: backgrounded mid-game

- `onStop` (app hidden, screen off): if a vs-AI game runs, pause it with R19 GamePause: the host seat's own message
  `{"type":"settings","smartStops":{"pause":true}}` (`GamePause.java:13-15`). Simplest and identical in the web app:
  on `document.visibilitychange` -> hidden, the table sends that pause when `body.mobile` (or the Android flag) is set,
  and shows "Paused while you were away" with Play on return. No auto-resume.
- Friends games: the host phone cannot pause friends' time; Android may kill a background process after minutes. v1:
  warn in the lobby "keep Proliferate open while you host"; the friends' 3-minute disconnect rule handles a dead host.
  Phase 2: a foreground service (`foregroundServiceType="specialUse"` / `connectedDevice` with Play justification)
  while hosting.
- Process death: the game is lost (as when the PC app is closed); on next launch the web app's normal start. Records
  are written at game end already.
- `onTrimMemory(TRIM_MEMORY_RUNNING_CRITICAL)` -> log + `System.gc()`; `onDestroy` -> stop the game, close the room
  (`OnlineHost` stop) and the servers.

---------------------------------------------------------------------------------------------------------------------

## 4. PC <-> phone synergy

Everything below already exists for PC <-> PC (`docs/MULTIPLAYER.md`): the phone only has to run the same code.

- **Phone joins a PC game** (home network): Play with friends > Join > `192.168.1.20:7780/K7QP4M`. The phone's WebView
  opens `ws://192.168.1.20:7780/r/K7QP4M` from `common/lobby.js` directly (no phone server involved), picks one of the
  phone's decks (sent as text, `{"type":"deck","text":...}`, MULTIPLAYER.md "Guest endpoint"), then the table connects
  to the PC's game. Needs only cleartext permission (3.2). The PC host checks the deck with its Forge.
- **Phone joins online** (relay or the PC's UPnP invite): same, `wss://relay/g/CODE` or `ws://<public>:<port>/r/CODE`.
- **Phone hosts**: `OnlineHost`'s Netty LAN listener on `0.0.0.0:7780` (`OnlineHost.java:1301-1311`) works on Android
  over Wi-Fi; the relay link needs A5; UPnP only on Wi-Fi (A12). Show the phone's Wi-Fi address on the host screen
  (`/api/online/info` `addresses[]` already lists interfaces; filter out `rmnet*`/cellular).
- **A friend without the app** opens `http://<host>:7780/r/CODE` in any browser (`join.html`): works for a phone host too.
- **Versions**: one `version.txt` -> PC zip and APK `versionName` (`0.2.0`), `versionCode` = `major*10000 + minor*100 +
  patch` (0.2.0 -> 200; leave room: ×10 if hotfix builds are needed). Lobby protocol `OnlineHost.PROTOCOL = 1`
  (`OnlineHost.java:99`) / `lobby.js:13` is shared code, so PC and phone of the same release always agree; different
  releases get the existing "update" messages (MULTIPLAYER.md step 3). Game protocol: `docs/PROTOCOL.md` unchanged.
- **Deck sync**: deck code / QR (3.4), share sheet, or plain copy-paste. Later (optional): "Send to my phone" while both
  are in the same room/lobby (the lobby already carries deck text from guest to host; the reverse direction would be
  a new lobby message -> bump `PROTOCOL`). No cloud account (privacy promise).
- **Records**: per device. Export/import of `records.json` via share sheet is a phase-2 nicety.

---------------------------------------------------------------------------------------------------------------------

## 5. Build and release

### 5.1 SDK and tools (all on E:, C: is nearly full)

```
ANDROID_HOME        = E:\Android\sdk
ANDROID_USER_HOME   = E:\Android\.android         (AVDs, adb keys)
ANDROID_AVD_HOME    = E:\Android\.android\avd
GRADLE_USER_HOME    = E:\Android\gradle-home      (Gradle + Maven caches, ~1-2 GB)
JAVA_HOME           = C:\Program Files\Eclipse Adoptium\jdk-17.0.21.10002-hotspot   (AGP 8.x needs JDK 17: already installed)
```

SDK packages (`sdkmanager --sdk_root=E:\Android\sdk ...`), approximate download / installed sizes:

| Package | Why | Download | Installed |
|---|---|---|---|
| `cmdline-tools;latest` | sdkmanager, avdmanager | ~150 MB | ~170 MB |
| `platform-tools` | adb (install on the owner's phone over USB) | ~7 MB | ~20 MB |
| `platforms;android-36` | compileSdk / targetSdk 36 | ~65 MB | ~120 MB |
| `build-tools;36.0.0` | d8/aapt2/apksigner/zipalign | ~60 MB | ~150 MB |
| `emulator` (optional) | only if testing without the phone | ~300 MB | ~1 GB |
| `system-images;android-36;google_apis;x86_64` (optional) | modern WebView/Chrome, matches target | ~1.5 GB | ~4 GB |
| `system-images;android-26;default;x86_64` (optional) | the minSdk check (1c) | ~600 MB | ~1.5 GB |
| AVD userdata | per AVD, 2 GB data partition | - | 2-6 GB |

Minimal set (owner's phone over USB, no emulator): cmdline-tools + platform-tools + platforms;android-36 +
build-tools;36.0.0 ≈ **0.3 GB download, ~0.5 GB installed**, + Gradle wrapper/dependencies ~1-1.5 GB.
With one emulator: **~2.5 GB download, ~7-10 GB on E:**. Emulator on this AMD PC needs Windows Hypervisor Platform
(WHPX) enabled (a Windows feature + reboot: owner decision) or the `extras;google;Android_Emulator_hypervisor_driver`
package; the owner's real phone (USB debugging on) avoids all of that and is the better test anyway.

The build also downloads (once) the Gradle distribution (~130 MB) and Maven Central / Google Maven artifacts (AGP,
`androidx.core`, `androidx.webkit`, `desugar_jdk_libs_nio`). That is part of "installing the SDK"; it needs the owner's OK
like the SDK.

### 5.2 Project layout: `E:\Proliferate\android\`

```
android/
  settings.gradle.kts            rootProject.name = "proliferate-android"; include(":app")
  build.gradle.kts               plugins { id("com.android.application") version "8.x" apply false; kotlin optional }
  gradle.properties              org.gradle.jvmargs=-Xmx2g ; android.useAndroidX=true
  gradle/wrapper/...             (committed wrapper; the jar is ~60 KB)
  app/
    build.gradle.kts             namespace/applicationId "app.proliferate", minSdk 26, compile/targetSdk 36,
                                 versionName from ../version.txt, versionCode computed, Java 17, coreLibraryDesugaring,
                                 packaging { resources.excludes += META-INF/*.SF,*.DSA,*.RSA, INDEX.LIST, versions/**
                                             (keep META-INF/services/**) }
    proguard-rules.pro           (section 2 keep rules; minify off in v1)
    src/main/AndroidManifest.xml one Activity (singleTask, configChanges=orientation|screenSize|keyboardHidden|uiMode),
                                 intent filters (3.4), largeHeap, networkSecurityConfig, no storage permissions
    src/main/java/app/proliferate/
      ProliferateApp.java        Application: Engine start
      MainActivity.java          WebView, cookie secret, file chooser, share in/out, back, lifecycle -> pause
      Engine.java                unpack, properties, Platform hooks, TesterServer + fronts, initForge
      AndroidHttpFront.java      Netty HTTP -> HttpCall (A2)
      NettyHttpCall.java         HttpCall over a FullHttpRequest + a ByteArrayOutputStream response
      Unpacker.java              assets -> files (3.5)
    src/main/res/                icons (from tools/assets/brand), strings, xml/network_security_config.xml,
                                 xml/data_extraction_rules.xml
  libs/                          (build output, git-ignored) bridge.jar, forge-*.jar copied by the task below
```

How the bridge and Forge get in (no Maven-to-Gradle port of Forge; reuse what the PC build already makes):

1. `java bridge/Launcher.java setup` already builds Forge with Maven (`engine/forge/*/target/*.jar`). Gradle uses the
   four module jars `forge-core/game/ai/gui-2.0.17-SNAPSHOT.jar` + their Maven dependencies declared in
   `app/build.gradle.kts` with the SAME versions as the Forge poms (guava `33.3.1-android`, commons-lang3,
   commons-text, commons-math3, gson 2.13.2, xstream 1.4.21, xmlpull, netty-all 4.1.115.Final, jgrapht-core, lz4-java
   1.10.2, tinylog, sentry core; exclude jetty and jupnp at first and add back only if D8/R8 or the smoke test needs
   them). Do NOT use `forge-gui-desktop-...-jar-with-dependencies.jar` (32 MB, Swing, FlatLaf, ...).
2. A Gradle task `bridgeJar` runs the JDK's javac (Exec or JavaCompile with a JDK 17 toolchain) on `bridge/src/**`
   **minus** `ProliferateMain, ScriptedGame, SnapshotGame, Client` (pure CLI / launcher; nothing else references them.
   `Updater` stays: `AppUpdate` references it; `JdkHttpCall` stays: `TesterServer.start` references it; both unreached) against the forge jars + `forge-gui-desktop-2.0.17-SNAPSHOT.jar` as compile-only (only
   `LiveGame`'s `GuiDesktop::new` and the excluded tools need it; R8/D8 `-dontwarn forge.GuiDesktop`), copies
   `version.txt` and `release.properties` into `mtgar/bridge/` (as `tools/package-app.ps1:30-31`), and jars to
   `android/libs/bridge.jar`. `implementation(files("libs/bridge.jar", ...))`.
   (Cleaner later: move `GuiDesktop::new` into a desktop-only class so LiveGame has no desktop reference at all.)
3. A task `packContent` builds `app/src/main/assets/forge-res.zip` (from `engine/forge/forge-run/res`, exclusions in
   3.5), `web.zip` (from `bridge/web`, minus `app/table/fixtures`, `standalone.html`, `preview.html`, like
   `tools/package-app.ps1:57`), `decks-seed/` (`my-decks/example-mutant-menace.txt` only), `content.properties`.
   `preBuild.dependsOn(bridgeJar, packContent)`. The generated assets are git-ignored.
4. `./gradlew assembleDebug` -> `app/build/outputs/apk/debug/app-debug.apk`; `assembleRelease` (signed, 5.4).

### 5.3 Checks the build worker runs

- `jdeps -verbose:class android/libs/bridge.jar | findstr /R "java.awt javax.swing javax.sound com.sun.net.httpserver java.net.http java.lang.management GuiDesktop"`
  -> every hit must be in an allowlisted class (1b list + the A4/A5 files until `Net` lands).
- `node --check` on edited JS; the PC tests near any bridge change (`java bridge/Launcher.java test platformSeams
  testerServer releaseBodyCap onlineHostAndGuests ...`), and the same game tests with `-Dproliferate.forgeGui=headless`.

### 5.4 Smoke test on the phone (definition of done for the first APK)

`adb install -r Proliferate-0.2.0-android.apk`; first start unpacks (time it), cards load (time it, log
`maxMemory`), Home renders, a 1v1 vs AI Commander game to the end with taps (cast, target, attack, block), pause on
Home button / resume, import a pasted deck, share a deck out, open a Scryfall link (system browser), join a PC-hosted
friends game on the same Wi-Fi, host one and let the PC join. `adb logcat | findstr /I "proliferate AndroidRuntime"`
must show no `NoClassDefFoundError` / `NoSuchMethodError`. Then the same on an API 26-29 emulator for 1c.

### 5.5 Signing, naming, release, update check

- Keystore OUTSIDE the repo, like the Ed25519 key: `%USERPROFILE%\.proliferate-release\android-release.jks`
  (`keytool -genkeypair -v -keystore ... -alias proliferate -keyalg RSA -keysize 4096 -validity 36500`), passwords in
  `%USERPROFILE%\.proliferate-release\android-signing.properties` (never committed; `app/build.gradle.kts` reads it if it
  exists, else builds unsigned/debug). Back it up: losing it means users must uninstall to update (and for Play,
  enrol in Play App Signing with this key as upload key). Debug builds use the SDK's debug key.
- Name: `Proliferate-<version>-android.apk` (e.g. `Proliferate-0.2.0-android.apk`) next to
  `Proliferate-0.2.0-windows.zip` on the GitHub release. `tools/release/make-release.ps1` gains `-Apk <path>`: copies it
  to `dist\`, computes sha256 + Ed25519 signature with the same key (`ReleaseTool.java`), and writes the android entry.
- `latest.json` (old PC apps ignore unknown keys: `AppUpdate.java:122-148` reads only its own fields):
  ```json
  { "version": "0.2.0", "url": "...windows.zip", "size": ..., "sha256": "...", "signature": "...",
    "android": { "version": "0.2.0", "versionCode": 200, "url": "https://github.com/<repo>/releases/download/v0.2.0/Proliferate-0.2.0-android.apk",
                 "size": ..., "sha256": "...", "signature": "..." } }
  ```
- The phone's update check (GitHub build only; a `distribution` build flag `github|play` turns it off for Play, where
  Play updates the app): reuse `AppUpdate`'s check (with `Net`, A4) reading the `android` object; when newer, show
  "Proliferate 0.2.1 is available" with a button that opens the release page / APK URL in the browser. No
  `REQUEST_INSTALL_PACKAGES`, no in-app installer (Play policy; Android verifies the APK signature itself and refuses
  an update signed with another key).

### 5.6 Play Store later: what is already compatible

App-private storage only, no broad permissions, no in-app APK installs (flag), target SDK current, our own icon/name,
no bundled card art, Fan Content notice, privacy policy (`PRIVACY.md`: add "Android: same, no tracking"), a Data
safety form with "no data collected" (Scryfall/GitHub requests carry no user data; relay only when the user hosts or
joins). AAB instead of APK (`bundleRelease`), 60-70 MB < 200 MB module limit. Things to check then: Play's policy on
"simulated gambling"/card games (none: no purchases), content rating questionnaire, the cleartext/local network
justification.

---------------------------------------------------------------------------------------------------------------------

## 6. Work order for the build worker (one sitting)

1. Install the SDK set from 5.1 (owner's OK), set the env vars, `sdkmanager --licenses` (the owner accepts the licences).
2. Bridge (PC first, tests near each change, desktop identical):
   a. `Net` facade (A4) + Netty WebSocket client (A5) in `OnlineHost` (Upstream, RelayLink) and the other `HttpClient`
      users; desktop impl keeps `java.net.http`.
   b. `Platform` hooks: exit (A7), URL/folder openers (A8), picture dirs (A9), `maxGameThreads`/pool sizes (A14),
      `/api/status` `platform` + `limits`.
   c. `TesterServer.dispatch(HttpCall)` + a public Android factory (A2, 3.2 step 4).
   d. GameWatchdog Android memory guard (A6).
3. `android/` Gradle project (5.2) with `AndroidHttpFront`, `Unpacker`, `Engine`, `MainActivity`.
4. Web app (with the R21 web workers): Android flag from `/api/status`, hide Quit / Open folder / Install update,
   `proliferateBack`, `proliferateImport`, Share deck, deck code, visibility -> pause (3.10), limits (3.9).
5. Smoke test on the phone (5.4), then minSdk check (1c), then a signed release build and the `latest.json` entry.

Open questions for the owner: keep undo on phones (memory) or a lighter undo; foreground service while hosting (Play
justification); is the owner's phone 8 GB+ (largeMemoryClass) - ask him to install a debug APK early to read it.
