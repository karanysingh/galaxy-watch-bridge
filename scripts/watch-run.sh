#!/usr/bin/env bash
# Build the watch app, install it on the Galaxy Watch over Wi-Fi, and launch it.
# Usage: scripts/watch-run.sh [IP:PORT]
#   With no argument it uses the fixed port 5555 (set by `scripts/watch-fixed-port.sh`; lasts
#   until the watch reboots). After a reboot, pass the IP:PORT from the watch's main
#   Wireless debugging screen once, then run scripts/watch-fixed-port.sh again.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
export JAVA_HOME="${JAVA_HOME:-$(/usr/libexec/java_home -v 21)}"
# The watch's IP lives in scripts/local.env (not committed); see scripts/local.env.example.
[[ -f "$(dirname "$0")/local.env" ]] && source "$(dirname "$0")/local.env"
if [[ -z "${WATCH_IP:-}" ]]; then
  echo "Set WATCH_IP: copy scripts/local.env.example to scripts/local.env and put the watch's IP in it." >&2
  exit 1
fi

TARGET="${1:-$WATCH_IP:5555}"
# The watch's Wi-Fi sleeps with the screen off; give it a few tries to wake up.
for _ in 1 2 3; do
  adb connect "$TARGET" | grep -q "connected to" && break
  sleep 3
done
SERIAL="$(adb devices | awk -v t="$TARGET" '$1==t && $2=="device" {print $1; exit}')"
if [[ -z "$SERIAL" ]]; then
  echo "Watch not reachable at $TARGET. Wake the watch (or put it on the charger)." >&2
  echo "After a reboot: scripts/watch-run.sh $WATCH_IP:<port from Wireless debugging>, then scripts/watch-fixed-port.sh" >&2
  exit 1
fi

(cd "$ROOT/watch" && ./gradlew :app:assembleDebug -q)
adb -s "$SERIAL" install -r "$ROOT/watch/app/build/outputs/apk/debug/app-debug.apk"
adb -s "$SERIAL" shell am start -n com.karanysingh.watchbridge/.MainActivity
echo "Launched on $SERIAL"
