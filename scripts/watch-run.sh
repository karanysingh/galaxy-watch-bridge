#!/usr/bin/env bash
# Build the watch app, install it on the Galaxy Watch over Wi-Fi, and launch it.
# Usage: scripts/watch-run.sh [IP:PORT]
#   IP:PORT is the port on the watch's main Wireless debugging screen (it changes each time).
#   Leave it out if the watch is already connected (`adb devices` shows it as "device").
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
export JAVA_HOME="${JAVA_HOME:-$(/usr/libexec/java_home -v 21)}"

if [[ $# -ge 1 ]]; then
  adb connect "$1"
fi
SERIAL="$(adb devices | awk '$2=="device" && /:/ {print $1; exit}')"
if [[ -z "$SERIAL" ]]; then
  echo "No watch connected. Wake the watch and pass the IP:PORT from Settings → Developer options → Wireless debugging." >&2
  exit 1
fi

(cd "$ROOT/watch" && ./gradlew :app:assembleDebug -q)
adb -s "$SERIAL" install -r "$ROOT/watch/app/build/outputs/apk/debug/app-debug.apk"
adb -s "$SERIAL" shell am start -n com.karanysingh.watchbridge/.MainActivity
echo "Launched on $SERIAL"
