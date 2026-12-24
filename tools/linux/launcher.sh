#!/bin/sh
C="$(dirname "$(readlink -f "$0")")"
exec "$C/runtime/bin/java" -Xmx256m -Dfile.encoding=UTF-8 -cp "$C/app/bridge.jar:$C/app/forge.jar" mtgar.bridge.ProliferateMain "$@"
