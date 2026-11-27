#!/usr/bin/env bash
# Builds the signed APK with raw Android SDK tools (aapt2 → javac → d8 → zipalign → apksigner).
# No Gradle required. Needs: ANDROID_HOME (or ANDROID_SDK_ROOT) with build-tools + a platform,
# a JDK 8+ and zip. CI runs this on ubuntu-latest which ships everything preinstalled.
set -euo pipefail
cd "$(dirname "$0")"

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/usr/local/lib/android/sdk}}"
if [ ! -d "$SDK" ]; then
  echo "ERROR: Android SDK not found at $SDK (set ANDROID_HOME)" >&2
  exit 1
fi

BT=$(ls -d "$SDK"/build-tools/* 2>/dev/null | sort -V | tail -1)
PLAT=$(ls -d "$SDK"/platforms/android-* 2>/dev/null | sort -V | tail -1)
if [ -z "${BT:-}" ] || [ -z "${PLAT:-}" ]; then
  echo "ERROR: build-tools / platform missing in $SDK" >&2
  "$SDK/cmdline-tools/latest/bin/sdkmanager" "build-tools;34.0.0" "platforms;android-34" || true
  BT=$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)
  PLAT=$(ls -d "$SDK"/platforms/android-* | sort -V | tail -1)
fi
echo "Using build-tools: $BT"
echo "Using platform:    $PLAT"

rm -rf build dist
mkdir -p build/gen build/classes build/dex dist

echo "==> aapt2 compile"
"$BT/aapt2" compile --dir app/src/main/res -o build/res.flata

echo "==> aapt2 link"
"$BT/aapt2" link \
  -o build/base.apk \
  -I "$PLAT/android.jar" \
  --manifest app/src/main/AndroidManifest.xml \
  -R build/res.flata \
  --java build/gen \
  --auto-add-overlay

echo "==> javac"
find app/src/main/java build/gen -name '*.java' > build/sources.txt
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options \
  -bootclasspath "$PLAT/android.jar" \
  -d build/classes @build/sources.txt

echo "==> d8"
jar cf build/app.jar -C build/classes .
"$BT/d8" --release --lib "$PLAT/android.jar" --min-api 26 --output build/dex build/app.jar

echo "==> package dex"
cd build/dex && zip -q ../base.apk classes.dex && cd ../..

echo "==> zipalign"
"$BT/zipalign" -f -p 4 build/base.apk build/aligned.apk

echo "==> apksigner"
KS=keystore/tracker.keystore
if [ ! -f "$KS" ]; then
  echo "Generating keystore (self-signed, local tracker app)…"
  mkdir -p keystore
  keytool -genkeypair -keystore "$KS" -alias tracker \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass tracker24 -keypass tracker24 \
    -dname "CN=24H Activity Tracker,O=Timeline,C=IN"
fi
"$BT/apksigner" sign \
  --ks "$KS" --ks-key-alias tracker \
  --ks-pass pass:tracker24 --key-pass pass:tracker24 \
  --out dist/24h-activity-tracker.apk \
  build/aligned.apk

"$BT/apksigner" verify --print-certs dist/24h-activity-tracker.apk

echo
echo "BUILD OK → dist/24h-activity-tracker.apk ($(du -h dist/24h-activity-tracker.apk | cut -f1))"
