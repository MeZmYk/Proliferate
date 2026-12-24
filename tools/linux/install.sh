#!/bin/bash
set -euo pipefail

DEST="$HOME/.local/share/proliferate-app"

if [ "${1:-}" = "--uninstall" ]; then
	rm -rf "$DEST"
	rm -f "$HOME/.local/bin/proliferate"
	rm -f "$HOME/.local/share/applications/proliferate.desktop"
	echo "Removed Proliferate."
	exit 0
fi

ARCHIVE="$1"

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP" ' EXIT

tar -xzf "$ARCHIVE" -C "$TMP"
mkdir -p ~/.local/share
mkdir -p ~/.local/bin
rm -rf "$DEST"
mv "$TMP/Proliferate" "$DEST"
ln -sf "$DEST/proliferate.sh" "$HOME/.local/bin/proliferate"

mkdir -p "$HOME/.local/share/applications"
cat > "$HOME/.local/share/applications/proliferate.desktop" <<EOF
[Desktop Entry]
Type=Application
Name=Proliferate
Exec="$DEST/proliferate.sh"
Icon=$DEST/proliferate.png
Categories=Game;CardGame;

Actions=Quit;

[Desktop Action Quit]
Name=Quit Proliferate
Exec=curl -X POST http://127.0.0.1:7778/api/app/quit

EOF
echo "Installed Proliferate"
