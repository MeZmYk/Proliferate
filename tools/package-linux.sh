#!/bin/bash
set -euo pipefail

# header
# cancels scripts on error, moves to project folder, reads the version number, and set shortcuts for long paths
cd "$(dirname "$0")/.."
export VERSION="$(tr -d '[:space:]' < version.txt)"
APP=build/Proliferate
H="$APP/home"

# 1. checks
# confirms the tools and Forge build exist
for tool in javac jar jlink rsync nfpm curl desktop-file-validate; do
	command -v "$tool" >/dev/null || { echo "Missing: $tool"; exit 1; }
done
FORGE_JAR=$(ls engine/forge/forge-gui-desktop/target/*-jar-with-dependencies.jar 2>/dev/null) \
	|| { echo "Forge is not built. Run: java bridge/Launcher.java setup"; exit 1; }

# 2. clean
# delete previous output and makes replacement empty folders to avoid old files persisting
rm -rf build/classes "$APP"
rm -f build/*.deb build/*.rpm build/*pkg.tar.zst build/proliferate-linux.tar.gz* build/Proliferate-x86_64.AppImage
mkdir -p build/classes "$APP/app" "$H/forge-run" "$H/decks-seed"

# 3. compile
# create java classes, sets online play and updates off in the copied settings
find bridge/src -name '*.java' > build/sources.txt
javac --release 17 -encoding UTF-8 -cp "$FORGE_JAR" -d build/classes @build/sources.txt
cp version.txt release.properties build/classes/mtgar/bridge
P=build/classes/mtgar/bridge/release.properties
sed -i -E '/^(online|store|publicKey)=/d' "$P"
printf '\nonline=off\nstore=off\npublicKey=\n' >> "$P"

# 4. JARs and runtime
# packs code into bridge.jar, copies Forge, and builds the private java
jar --create --file "$APP/app/bridge.jar" -C build/classes .
cp "$FORGE_JAR" "$APP/app/forge.jar"
jlink --add-modules java.se,jdk.unsupported,jdk.crypto.ec,jdk.zipfs,jdk.httpserver,jdk.net,jdk.localedata,jdk.management \
	--strip-debug --no-header-files --no-man-pages --output "$APP/runtime"

# 5. content
# copies game files into app folder
rsync -a --exclude 'app/table/fixtures/' --exclude standalone.html --exclude preview.html bridge/web/ "$H/web/"
rsync -a --exclude 'cardnames-*.txt' --exclude cardsync-check.json --exclude '_cardsync/' \
	--exclude '/music/' --exclude '/skins/' engine/forge/forge-run/res/ "$H/forge-run/res/"
cp my-decks/example-mutant-menace.txt "$H/decks-seed/"
cp bridge/LICENSE tools/release/THIRD-PARTY-NOTICES.txt NOTICE.md "$APP/"
cp tools/linux/launcher.sh "$APP/proliferate.sh"
chmod +x "$APP/proliferate.sh"
cp tools/mac/Proliferate-1024.png "$APP/proliferate.png"

# 6. AppImage and tarball
# adds the AppImages additional files, builds it, then creates installer archive with checksum
ln -s proliferate.sh "$APP/AppRun"
cp tools/linux/appimage.desktop "$APP/proliferate.desktop"
desktop-file-validate "$APP/proliferate.desktop"

TOOL=build/appimagetool-x86_64.AppImage
if [ ! -x "$TOOL" ]; then
	curl -fL -o "$TOOL" https://github.com/AppImage/appimagetool/releases/download/1.9.0/appimagetool-x86_64.AppImage
	chmod +x "$TOOL"
fi
ARCH=x86_64 APPIMAGE_EXTRACT_AND_RUN=1 "$TOOL" "$APP" build/Proliferate-x86_64.AppImage

tar -C build -czf build/proliferate-linux.tar.gz Proliferate
(cd build && sha256sum proliferate-linux.tar.gz > proliferate-linux.tar.gz.sha256)

# 7. packages
# builds .deb, .rpm, and arch packages from nfpm.yaml
for p in deb rpm archlinux; do
	nfpm package -f tools/linux/nfpm.yaml --packager "$p" --target build/
done
echo "Done. Output is in build/"
