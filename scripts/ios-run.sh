#!/usr/bin/env bash
# Build the iOS app, install it on a connected iPhone, and launch it.
# Usage: scripts/ios-run.sh [DEVICE_NAME_OR_ID]   (default: first iPhone devicectl lists)
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT/ios"

xcodegen generate --quiet
xcodebuild -project WatchBridge.xcodeproj -scheme WatchBridge \
  -destination 'generic/platform=iOS' -derivedDataPath build/DerivedData \
  -allowProvisioningUpdates -quiet build

APP="build/DerivedData/Build/Products/Debug-iphoneos/Watch Bridge.app"
DEVICE="${1:-$(xcrun devicectl list devices 2>/dev/null | awk '/iPhone/ && /available|connected/ {for(i=1;i<=NF;i++) if ($i ~ /^[0-9A-F-]{36}$/) {print $i; exit}}')}"
if [[ -z "$DEVICE" ]]; then
  echo "No iPhone available. Connect it by USB (or same Wi-Fi), unlock it, and enable Developer Mode." >&2
  exit 1
fi

xcrun devicectl device install app --device "$DEVICE" "$APP"
xcrun devicectl device process launch --device "$DEVICE" com.karanysingh.watchbridge
echo "Launched on $DEVICE"
