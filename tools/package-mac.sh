#!/bin/bash
# Builds the Mac app: dist/Proliferate.app and dist/Proliferate-<version>-mac.dmg (2026-12-20).
#
# One app for every Mac: it carries a Java runtime for Apple silicon (runtime-arm64) and one for Intel (runtime-x64),
# and its launcher (Contents/MacOS/Proliferate, a small script) picks the right one. Everything else (bridge.jar,
# Forge, the card database, the web pages) is shared. Layout inside Proliferate.app/Contents:
#   MacOS/Proliferate       launcher script (starts mtgar.bridge.ProliferateMain on the runtime for this Mac)
#   app/bridge.jar, forge.jar
#   runtime-arm64/, runtime-x64/   jlink'd Java 17 runtimes (the same modules as the Windows build)
#   home/web, home/forge-run/res, home/decks-seed   as in the Windows build (tools/package-app.ps1)
#   Resources/Proliferate.icns, licences, README
# The app never writes inside itself: Forge runs from a copy in ~/Library/Application Support/Proliferate/forge-run
# (ProliferateMain.storeForgeRun), logs and the window profile live there too, decks in ~/Documents/Proliferate.
#
# Usage (on a Mac, from the project; Forge built and the cards packed: java bridge/Launcher.java test does both):
#   JDK_ARM64=<Temurin 17 aarch64 JDK> JDK_X64=<Temurin 17 x64 JDK, same version> tools/package-mac.sh
# JAVA_HOME (this Mac's JDK) builds; each JDK_<arch> gives that runtime's jmods (jlink links for another CPU from its
# jmods). Leave one out for a single-CPU app. Same build flavour as the public Windows zip (online=off, store=off).
#
# Signing (off by default: the app is then ad-hoc signed, and macOS asks once to allow it, see docs/MAC.md):
#   MAC_SIGN_IDENTITY="Developer ID Application: Name (TEAMID)"   sign with a Developer ID (hardened runtime)
#   MAC_NOTARY_PROFILE=<notarytool keychain profile>, or MAC_NOTARY_APPLE_ID + MAC_NOTARY_PASSWORD + MAC_NOTARY_TEAM_ID:
#                                                                 also notarize and staple the .dmg
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
VERSION="$(tr -d '[:space:]' < "$ROOT/version.txt")"
[[ "$VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+(-[0-9A-Za-z.-]+)?$ ]] || { echo "version.txt must hold a version like 0.3.0 (found '$VERSION')"; exit 1; }
SHORT_VERSION="${VERSION%%-*}"
JAVA_HOME="${JAVA_HOME:-$(/usr/libexec/java_home -v 17 2>/dev/null || true)}"
[ -x "$JAVA_HOME/bin/javac" ] || { echo "JAVA_HOME must point to a JDK 17"; exit 1; }
DIST="${OUT_DIR:-$ROOT/dist}"
STAGE="$DIST/mac-staging"
APP="$DIST/Proliferate.app"
C="$APP/Contents"
DMG="$DIST/Proliferate-$VERSION-mac.dmg"
FORGE_JAR="$(ls "$ROOT"/engine/forge/forge-gui-desktop/target/*-jar-with-dependencies.jar 2>/dev/null | head -1 || true)"
RES="$ROOT/engine/forge/forge-run/res"
[ -n "$FORGE_JAR" ] || { echo "Forge is not built (engine/forge/forge-gui-desktop/target/*-jar-with-dependencies.jar)"; exit 1; }
[ -f "$RES/cardsfolder/cardsfolder.zip" ] || { echo "No packed card database in engine/forge/forge-run. Run: java bridge/Launcher.java test"; exit 1; }
# 0.3.3: a package never ships a card script older than engine/patches
(cd "$ROOT" && "$JAVA_HOME/bin/java" bridge/Launcher.java packed-check) || { echo "The packed card files are older than engine/patches (listed above). Run: java bridge/Launcher.java setup"; exit 1; }
[ -n "${JDK_ARM64:-}${JDK_X64:-}" ] || { echo "Give JDK_ARM64 and/or JDK_X64 (the target JDKs, with jmods)"; exit 1; }

echo "== 1/6 build the bridge"
rm -rf "$STAGE" "$APP" "$DMG"
mkdir -p "$STAGE/classes" "$STAGE/lib" "$C/MacOS" "$C/Resources" "$C/app" "$C/home/forge-run" "$C/home/decks-seed"
find "$ROOT/bridge/src" -name '*.java' > "$STAGE/sources.txt"
"$JAVA_HOME/bin/javac" -d "$STAGE/classes" -cp "$FORGE_JAR" -encoding UTF-8 -nowarn @"$STAGE/sources.txt"

echo "== 2/6 jars (version.txt and release.properties inside bridge.jar, as tools/package-app.ps1 does)"
cp "$ROOT/version.txt" "$STAGE/classes/mtgar/bridge/version.txt"
# 0.3.2: this version's release notes, for the one-time "What's new" panel after an update (Release.notes)
[ -f "$ROOT/docs/release-notes/$VERSION.md" ] && cp "$ROOT/docs/release-notes/$VERSION.md" "$STAGE/classes/mtgar/bridge/release-notes.md"
{ grep -vE '^\s*(online|store)\s*=' "$ROOT/release.properties" | tr -d '\r'; echo "online=off"; echo "store=off"; } > "$STAGE/classes/mtgar/bridge/release.properties"
"$JAVA_HOME/bin/jar" --create --file "$C/app/bridge.jar" -C "$STAGE/classes" .
cp "$FORGE_JAR" "$C/app/forge.jar"

echo "== 3/6 Java runtimes (jlink)"
MODULES="java.se,jdk.unsupported,jdk.crypto.ec,jdk.zipfs,jdk.httpserver,jdk.net,jdk.localedata,jdk.management"
HOST_ARCH="$(uname -m)"   # arm64 or x86_64
for arch in arm64 x64; do
  if [ "$arch" = arm64 ]; then target="${JDK_ARM64:-}"; native=$([ "$HOST_ARCH" = arm64 ] && echo y || echo n)
  else target="${JDK_X64:-}"; native=$([ "$HOST_ARCH" = x86_64 ] && echo y || echo n); fi
  [ -n "$target" ] || continue
  [ -d "$target/jmods" ] || { echo "$target has no jmods (a full JDK is needed, not a JRE)"; exit 1; }
  cds=(); [ "$native" = y ] && cds=(--generate-cds-archive)   # the CDS archive is made by running the target's java
  "$JAVA_HOME/bin/jlink" --module-path "$target/jmods" --add-modules "$MODULES" \
      --strip-debug --no-header-files --no-man-pages ${cds[@]+"${cds[@]}"} --output "$C/runtime-$arch"
  file "$C/runtime-$arch/bin/java"
done

echo "== 4/6 app content (web pages, Forge resources, starter decks, licences)"
# the same leave-outs as the Windows build (see tools/package-app.ps1 for why each one)
rsync -a --exclude 'app/table/fixtures/' --exclude 'standalone.html' --exclude 'preview.html' "$ROOT/bridge/web/" "$C/home/web/"
rsync -a --exclude 'cardnames-*.txt' --exclude 'cardsync-check.json' --exclude '_cardsync/' \
      --exclude '/music/' --exclude '/skins/' "$RES/" "$C/home/forge-run/res/"
cp "$ROOT/my-decks/example-mutant-menace.txt" "$C/home/decks-seed/"
cp "$ROOT/bridge/LICENSE" "$C/Resources/LICENSE-GPL3.txt"
cp "$ROOT/tools/release/THIRD-PARTY-NOTICES.txt" "$C/Resources/THIRD-PARTY-NOTICES.txt"
cp "$ROOT/NOTICE.md" "$C/Resources/NOTICE.txt"
REPO="$(grep -E '^\s*repo\s*=' "$ROOT/release.properties" | head -1 | sed -E 's/^\s*repo\s*=\s*//' | tr -d '\r ')"
FORGE_COMMIT="$(tr -d '[:space:]' < "$ROOT/engine/FORGE_COMMIT")"
cat > "$C/Resources/README.txt" <<EOF
Proliferate $VERSION for Mac - free, unofficial fan-made card game table (rules engine: Forge, GPL-3.0).
Original Proliferate by Smiles. Copyright (C) 2026 Smiles; credits and the attribution term: NOTICE.txt.
Drag Proliferate to Applications and open it. The first start copies the card database (up to a minute).
Your decks: Documents/Proliferate/decks   Test reports: Documents/Proliferate/results
App data and logs: ~/Library/Application Support/Proliferate. If it does not start, a message shows the log.
Updates: Settings > App updates tells you when a new version is out; get it from proliferatemtg.com/download.
Proliferate checks for new cards by itself (Settings > Card updates).
Proliferate is a free, unofficial fan project. It is not approved or endorsed by Wizards of the Coast.
Portions of the materials used are property of Wizards of the Coast. (c)Wizards of the Coast LLC.
Card images are loaded from Scryfall at runtime and are not included.
Licence: GNU GPL v3 (LICENSE-GPL3.txt). Bundled components and their licences: THIRD-PARTY-NOTICES.txt.
Source code of this version (Proliferate and its changes to Forge in engine/patches): https://github.com/$REPO
(tag v$VERSION). Forge: https://github.com/Card-Forge/forge at commit $FORGE_COMMIT.
Privacy: no account, no tracking. Network use: card images/prices (Scryfall), update checks (GitHub), optional deck
insights (Commander Spellbook, only when switched on).
EOF

# the icon: made from the 1024 px master with Apple's own tools when they are there, else the prepared .icns
if command -v iconutil >/dev/null && command -v sips >/dev/null; then
  set_dir="$STAGE/Proliferate.iconset"; mkdir -p "$set_dir"
  for s in 16 32 128 256 512; do
    sips -z $s $s "$ROOT/tools/mac/Proliferate-1024.png" --out "$set_dir/icon_${s}x${s}.png" >/dev/null
    sips -z $((s*2)) $((s*2)) "$ROOT/tools/mac/Proliferate-1024.png" --out "$set_dir/icon_${s}x${s}@2x.png" >/dev/null
  done
  iconutil -c icns "$set_dir" -o "$C/Resources/Proliferate.icns"
else
  cp "$ROOT/tools/mac/Proliferate.icns" "$C/Resources/Proliferate.icns"
fi

echo "== 5/6 launcher + Info.plist"
cp "$ROOT/tools/mac/launcher.sh" "$C/MacOS/Proliferate"
chmod 755 "$C/MacOS/Proliferate"
sed -e "s/@VERSION@/$SHORT_VERSION/g" -e "s/@FULL_VERSION@/$VERSION/g" "$ROOT/tools/mac/Info.plist" > "$C/Info.plist"
plutil -lint "$C/Info.plist" 2>/dev/null || true
printf 'APPL????' > "$C/PkgInfo"
# jlink leaves the runtimes' licence files read-only: writable for the owner, so replacing or deleting the app (and
# macOS clearing its quarantine flag) never meets "Permission denied"
chmod -R u+w "$APP"
xattr -cr "$APP" 2>/dev/null || true

# 0.3.3: the same check as the Windows packages (engine fixes, card scripts, version, notes); stops here when it fails
(cd "$ROOT" && "$JAVA_HOME/bin/java" tools/release/VerifyPackage.java "$APP") | grep -v '^OK ' || { echo "The app failed the check above; no disk image was made."; exit 1; }

echo "== 6/6 sign + disk image"
IDENTITY="${MAC_SIGN_IDENTITY:--}"   # "-" = ad-hoc (no Apple account): valid seal, macOS asks once to allow it
SIGN_OPTS=(--force --sign "$IDENTITY")
if [ "$IDENTITY" != "-" ]; then SIGN_OPTS+=(--timestamp --options runtime --entitlements "$ROOT/tools/mac/entitlements.plist"); fi
# every Mach-O file first (runtimes, and native libraries anywhere in the bundle), then the bundle itself
while IFS= read -r -d '' f; do
  if file -b "$f" | grep -q 'Mach-O'; then codesign "${SIGN_OPTS[@]}" "$f"; fi
done < <(find "$C/runtime-arm64" "$C/runtime-x64" -type f -print0 2>/dev/null)
codesign "${SIGN_OPTS[@]}" "$APP"
codesign --verify --deep --strict --verbose=2 "$APP"

mkdir -p "$STAGE/dmg"
cp -R "$APP" "$STAGE/dmg/"
ln -s /Applications "$STAGE/dmg/Applications"
hdiutil create -volname "Proliferate" -srcfolder "$STAGE/dmg" -fs HFS+ -format UDZO -imagekey zlib-level=9 -ov "$DMG" >/dev/null
if [ "$IDENTITY" != "-" ]; then
  codesign --force --timestamp --sign "$IDENTITY" "$DMG"
  if [ -n "${MAC_NOTARY_PROFILE:-}" ]; then
    xcrun notarytool submit "$DMG" --keychain-profile "$MAC_NOTARY_PROFILE" --wait
  elif [ -n "${MAC_NOTARY_APPLE_ID:-}" ]; then
    xcrun notarytool submit "$DMG" --apple-id "$MAC_NOTARY_APPLE_ID" --password "$MAC_NOTARY_PASSWORD" --team-id "$MAC_NOTARY_TEAM_ID" --wait
  fi
  if [ -n "${MAC_NOTARY_PROFILE:-}${MAC_NOTARY_APPLE_ID:-}" ]; then xcrun stapler staple "$DMG"; fi
fi
rm -rf "$STAGE"
echo "$APP ($(du -sh "$APP" | cut -f1)); disk image: $DMG ($(du -h "$DMG" | cut -f1))"
