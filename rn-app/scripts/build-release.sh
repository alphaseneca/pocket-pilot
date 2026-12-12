#!/bin/bash
# Builds the release APK and signs it with the Pocket Pilot release key.
# The signature carries a rotation lineage from the old debug key, so phones
# that had the earlier debug-signed build upgrade in place (no data loss).
# Output: dist/PocketPilot-<version>.apk
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
BT=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
KEYS=android/keys
prop() { grep -E "^$1=" "$KEYS/keystore.properties" | cut -d= -f2-; }
storePassword=$(prop storePassword)
keyAlias=$(prop keyAlias)

[ "${SKIP_GRADLE:-}" = 1 ] || (cd android && ./gradlew :app:assembleRelease --console=plain -q)
VERSION=$(grep -m1 versionName android/app/build.gradle | sed -E 's/.*"(.*)".*/\1/')
mkdir -p dist
OUT="dist/PocketPilot-$VERSION.apk"
"$BT/zipalign" -f -p 4 android/app/build/outputs/apk/release/app-release.apk "$OUT.tmp"
"$BT/apksigner" sign \
  --ks android/app/debug.keystore --ks-pass pass:android --ks-key-alias androiddebugkey \
  --next-signer --ks "$KEYS/release.jks" --ks-pass "pass:$storePassword" --ks-key-alias "$keyAlias" \
  --lineage "$KEYS/lineage.bin" --rotation-min-sdk-version 28 \
  --out "$OUT" "$OUT.tmp"
rm -f "$OUT.tmp" "$OUT.idsig"
"$BT/apksigner" verify --print-certs "$OUT" | grep -E 'Signer|DN' | head -4
echo "Built $OUT"
