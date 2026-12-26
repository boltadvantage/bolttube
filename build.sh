#!/bin/bash
# Builds BoltTube. "./build.sh" makes a debug APK; "./build.sh release" makes the signed release APK.
# The release key lives outside the repo (~/.android/bolttube-release.jks) and its password in the
# macOS Keychain (service "bolttube-release-keystore").
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p out
if [ "${1:-debug}" = "release" ]; then
  export BOLTTUBE_KEYSTORE="${BOLTTUBE_KEYSTORE:-$HOME/.android/bolttube-release.jks}"
  export BOLTTUBE_KEYSTORE_PASSWORD="${BOLTTUBE_KEYSTORE_PASSWORD:-$(security find-generic-password -s bolttube-release-keystore -w)}"
  ./gradlew :app:assembleRelease --console=plain -q
  cp app/build/outputs/apk/release/app-release.apk out/BoltTube.apk
else
  ./gradlew :app:assembleDebug --console=plain -q
  cp app/build/outputs/apk/debug/app-debug.apk out/BoltTube-debug.apk
fi
ls -lh out
