#!/usr/bin/env bash
# Switch the watch's adb to fixed port 5555 so later runs don't need the changing
# Wireless debugging port. Lasts until the watch reboots.
# Usage: scripts/watch-fixed-port.sh [IP:PORT]   (IP:PORT from Wireless debugging, if not connected yet)
set -euo pipefail
WATCH_IP="${WATCH_IP:-192.168.0.9}"
[[ $# -ge 1 ]] && adb connect "$1"
SERIAL="$(adb devices | awk -v ip="$WATCH_IP" 'index($1, ip ":")==1 && $2=="device" {print $1; exit}')"
if [[ -z "$SERIAL" ]]; then
  echo "Connect first: scripts/watch-fixed-port.sh $WATCH_IP:<port from Wireless debugging>" >&2
  exit 1
fi
[[ "$SERIAL" == "$WATCH_IP:5555" ]] && { echo "Already on port 5555"; exit 0; }
adb -s "$SERIAL" tcpip 5555
sleep 4
adb disconnect "$SERIAL" >/dev/null || true
adb connect "$WATCH_IP:5555"
