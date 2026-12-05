#!/usr/bin/env bash
# Builds the app and sets it up on a phone over adb: install, microphone permission and the
# accessibility service, so nothing has to be tapped through on the phone.
#
#   ./install.sh [adb-serial]     # the serial is only needed when several devices are attached
set -euo pipefail

PKG=io.github.paulimfavarato.mywisp
SERVICE="$PKG/$PKG.DictationService"
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ADB=(adb)
[ $# -ge 1 ] && ADB+=(-s "$1")

"$HERE/gradlew" -p "$HERE" --console=plain -q :app:assembleDebug
"${ADB[@]}" install -r "$HERE/app/build/outputs/apk/debug/app-debug.apk"
"${ADB[@]}" shell pm grant "$PKG" android.permission.RECORD_AUDIO

# Add the service to whatever is already enabled. `--user 0` matters: on a phone with a second
# profile (Samsung's Secure Folder) a plain `settings put` reports success and changes nothing.
enabled="$("${ADB[@]}" shell settings get --user 0 secure enabled_accessibility_services | tr -d '\r')"
case ":$enabled:" in
  *":$SERVICE:"*) ;;
  ":null:" | "::") enabled="$SERVICE" ;;
  *) enabled="$enabled:$SERVICE" ;;
esac
"${ADB[@]}" shell settings put --user 0 secure enabled_accessibility_services "$enabled"
"${ADB[@]}" shell settings put --user 0 secure accessibility_enabled 1

echo "Installed. Open my-wisp on the phone to check the server address."
