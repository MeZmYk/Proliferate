# Good morning: the Android version (built overnight 2026-12-11 → 12)

## Install it on your phone
The app: `E:\Proliferate\dist\Proliferate-0.2.0-android.apk` (about 48 MB). It's signed with the same key as last night's
version, so it installs as an **update** (your imported decks stay).

1. Upload the APK to Google Drive (drag it into drive.google.com).
2. On the phone, open the **Drive app** → tap the APK → **⋮ → Download**.
3. Open **My Files → Downloads** → tap `Proliferate-0.2.0-android.apk` → **Install** (or **Update**).
   If Samsung asks, allow installs from My Files; if Play Protect warns, **More details → Install anyway**.
4. Open Proliferate. The first start after an update unpacks the card data for a few seconds.

If the install fails with "conflicts with an existing package", uninstall the old Proliferate first, then install.

## What changed since your first try
- **"Game ended" right after Play: fixed.** Two Android-only bugs stopped every game: a missing compression component
  (the phone connected but never received a message) and a Java feature Android doesn't have (the game screen crashed at
  start). Both found by running the app's exact Android code on the PC; three more crashes on Android 8–13 fixed too.
  If a game ever fails now, the screen says why in plain words.
- **Redesigned for phones** (not just squeezed): top app bar with Back, bottom tabs (Home, Play, Friends, Decks, More),
  full-screen pages and bottom sheets instead of floating windows, nothing under the clock or the gesture bar, the keyboard
  never covers what you're typing.
- **The game on a phone:** your board and hand at the bottom, one opponent at a time (swipe or tap their tab), big hand
  cards you scroll sideways, the decision panel above your hand, the stack as a slim bar that never covers your board,
  tap-and-hold any card for a full-screen preview, a magnifier for big boards (pick targets/attackers there too),
  Pause in the top bar. Sideways works too.
- **Memory:** full 4-player games fit a phone's memory (peak ~285 MB of ~512 MB).
- **Play together:** phone ↔ PC and phone ↔ phone. Host → Home network shows a **QR code** and invite; Join lists
  **"Games on your Wi-Fi"** for one-tap join. **Share deck** sends a deck list between devices (share sheet on the phone,
  clipboard on PC). Both devices must be on the same Wi-Fi (or use the internet switch / relay as on PC).
- Test vs AI, Deck Lab (all tabs), Watch AI play it, Full report (opens inside the app) all work on the phone.

## How it was tested
No phone was connected, so everything ran on the PC: the APK's own code and files in "Android mode" (Android's code
paths forced on, phone-sized memory), and the screens in Chrome's engine (what Android uses inside apps) at Samsung sizes
with real touch events. 180 of 190 tests pass in Android mode (the other 10 fail only because of how those tests are set up),
and a scripted phone session ran start to finish with no errors: import a Toxrill-style deck by paste → game vs 3 AIs by
touch → concede → Deck Lab → Test vs AI + report → Watch AI → hosting with the QR code. About 80 layout fixes came out of
five rounds of phone play-throughs; the last passes came back clean.

## Not tested on a real phone yet (tell me what you see)
Install/update and the first unpack on your phone, the real keyboard and touch feel, how your Samsung's edge-to-edge
screen looks, Back gestures, Wi-Fi discovery and QR joining between real devices, and older Android versions (8–13).
Screenshots (Power + Volume Down) of anything that looks off are the fastest way to get it fixed.

## Notes
- The PC version your friend has (0.2.0 zip) is unchanged. The PC code also got tonight's shared improvements (clearer
  error messages, Share deck, Wi-Fi list, QR invite); they'll ship in the next PC zip.
- The Android signing key is `%USERPROFILE%\.proliferate-release\android-release.jks` with `android-signing.properties`
  beside it. **Back up both together** (USB stick): without them, installed phones can never take an update.
- Nothing was committed or published. Detailed reports: `docs\QA-R14\r21-*.md` … `r24-final.md`.
