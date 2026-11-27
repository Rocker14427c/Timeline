#!/usr/bin/env bash
# Static verification of the built APK using the SDK's own tools (aapt2, apksigner).
# Catches packaging-level defects without needing an emulator: manifest integrity,
# permissions, component wiring, widget metadata, compiled layout completeness,
# dex contents and resource integrity. Exits non-zero on any failed expectation.
set -euo pipefail
cd "$(dirname "$0")/.."

SDK="${ANDROID_HOME:-/usr/local/lib/android/sdk}"
BT=$(ls -d "$SDK"/build-tools/* 2>/dev/null | sort -V | tail -1)
APK=dist/24h-activity-tracker.apk
fails=0

ok()   { echo "ok: $1"; }
bad()  { echo "FAIL: $1"; fails=$((fails+1)); }
have() { echo "$2" | grep -qF "$1"; }

BADGE=$( "$BT/aapt2" dump badging "$APK" )

# Package, version, SDK levels
have "package:name='com.timeline24.tracker'" "$BADGE" && ok "package name" || bad "package name"
have "sdkVersion:'26'" "$BADGE" && ok "minSdk 26" || bad "minSdk 26"
have "targetSdkVersion:'34'" "$BADGE" && ok "targetSdk 34" || bad "targetSdk 34"

# Launchable activity
have "launchable-activity: name='com.timeline24.tracker.MainActivity'" "$BADGE" \
  && ok "launcher activity" || bad "launcher activity"

# Permissions
have "uses-permission:'android.permission.RECEIVE_BOOT_COMPLETED'" "$BADGE" \
  && ok "BOOT_COMPLETED permission" || bad "BOOT_COMPLETED permission"

# No INTERNET permission — the app must be fully offline
if echo "$BADGE" | grep -q "uses-permission:'android.permission.INTERNET'"; then
  bad "must NOT request INTERNET"
else
  ok "no INTERNET permission (fully offline)"
fi

# Widget provider + its metadata
have "receiver: name='com.timeline24.tracker.MainWidgetProvider'" "$BADGE" \
  && ok "widget provider registered" || bad "widget provider registered"

# Compiled widget layout: every row id + dynamic view id must exist
LAYOUT=$( "$BT/aapt2" dump xmltree --file res/layout/widget_root.xml "$APK" )
for id in row_walk row_study row_eat row_sleep row_other \
          iconbtn_walk iconbtn_study iconbtn_eat iconbtn_sleep iconbtn_other \
          glow_walk glow_study glow_eat glow_sleep glow_other \
          icbg_walk icbg_study icbg_eat icbg_sleep icbg_other \
          ico_walk ico_study ico_eat ico_sleep ico_other \
          badge_walk badge_study badge_eat badge_sleep badge_other \
          name_walk name_study name_eat name_sleep name_other \
          pill_walk pill_study pill_eat pill_sleep pill_other \
          bar_walk bar_study bar_eat bar_sleep bar_other \
          used_walk used_study used_eat used_sleep used_other \
          rem_walk rem_study rem_eat rem_sleep rem_other \
          header_dot header_status banner banner_left banner_right; do
  have "id/@+id/$id" "$LAYOUT" 2>/dev/null || have "$id" "$LAYOUT" \
    && ok "layout id $id" || bad "layout id $id missing"
done

# Widget provider metadata xml exists and declares the initial layout
META=$( "$BT/aapt2" dump xmltree --file res/xml/widget_info.xml "$APK" )
have "initialLayout" "$META" && ok "widget initialLayout" || bad "widget initialLayout"
have "minWidth" "$META" && ok "widget minWidth" || bad "widget minWidth"

# Five per-colour progress bar drawables packaged
for c in walk study eat sleep other; do
  "$BT/aapt2" dump resources "$APK" | grep -q "drawable/bar_$c" \
    && ok "drawable bar_$c" || bad "drawable bar_$c"
done

# Dex contains every application class (compilation + dexing landed in the APK)
DEX=$( "$BT/dexdump" "$APK" 2>/dev/null || unzip -p "$APK" classes.dex | strings )
for cls in TrackerEngine Fmt Tracker WidgetRenderer MainWidgetProvider \
           TickReceiver TapReceiver BootReceiver MainActivity; do
  have "Lcom/timeline24/tracker/$cls" "$DEX" 2>/dev/null \
    || have "$cls;" "$DEX" \
    && ok "class $cls in dex" || bad "class $cls missing from dex"
done

# Signature is valid
"$BT/apksigner" verify "$APK" && ok "APK signature valid" || bad "APK signature invalid"

echo
if [ "$fails" -gt 0 ]; then
  echo "STATIC CHECKS FAILED ($fails)"
  exit 1
fi
echo "ALL STATIC APK CHECKS PASSED ✅"
