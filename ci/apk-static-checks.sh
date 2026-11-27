#!/usr/bin/env bash
# Static verification of the built APK using the SDK's own tools (aapt2, apksigner).
# Catches packaging-level defects without needing an emulator: manifest integrity,
# permissions, component wiring, widget metadata, resource completeness, dex
# contents and signature validity. Full output is written to
# dist/ci-logs/static-checks.log so CI failures can be diagnosed from the branch.
set -uo pipefail
cd "$(dirname "$0")/.."

SDK="${ANDROID_HOME:-/usr/local/lib/android/sdk}"
BT=$(ls -d "$SDK"/build-tools/* 2>/dev/null | sort -V | tail -1)
APK=dist/24h-activity-tracker.apk
mkdir -p dist/ci-logs
LOG=dist/ci-logs/static-checks.log
: > "$LOG"

fails=0
ok()   { echo "ok: $1" | tee -a "$LOG"; }
bad()  { echo "FAIL: $1" | tee -a "$LOG"; fails=$((fails+1)); }

BADGE=$( "$BT/aapt2" dump badging "$APK" 2>&1 )
RES=$( "$BT/aapt2" dump resources "$APK" 2>&1 )
DEX=$( unzip -p "$APK" classes.dex | strings )
SIG=$( "$BT/apksigner" verify "$APK" 2>&1; echo "rc=$?" )

{
  echo "=== aapt2 dump badging ==="
  echo "$BADGE"
  echo
  echo "=== aapt2 dump resources (id/drawable/layout/xml only) ==="
  echo "$RES" | grep -E "com\.timeline24\.tracker:(id|drawable|layout|xml)/" || true
  echo
  echo "=== apksigner verify ==="
  echo "$SIG"
} >> "$LOG" 2>&1

# Package, SDK levels
echo "$BADGE" | grep -q "name='com.timeline24.tracker'" && ok "package name" || bad "package name"
echo "$BADGE" | grep -q "sdkVersion:'26'" && ok "minSdk 26" || bad "minSdk 26"
echo "$BADGE" | grep -q "targetSdkVersion:'34'" && ok "targetSdk 34" || bad "targetSdk 34"

# Launchable activity
echo "$BADGE" | grep -q "launchable-activity" \
  && echo "$BADGE" | grep -q "MainActivity" \
  && ok "launcher activity" || bad "launcher activity"

# Permissions: boot receiver allowed, INTERNET forbidden
echo "$BADGE" | grep -q "uses-permission:'android.permission.RECEIVE_BOOT_COMPLETED'" \
  && ok "BOOT_COMPLETED permission" || bad "BOOT_COMPLETED permission"
if echo "$BADGE" | grep -q "uses-permission:'android.permission.INTERNET'"; then
  bad "must NOT request INTERNET"
else
  ok "no INTERNET permission (fully offline)"
fi

# Widget provider registered
echo "$BADGE" | grep -q "MainWidgetProvider" \
  && ok "widget provider registered" || bad "widget provider registered"

# Every widget view id compiled into resources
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
  echo "$RES" | grep -q "id/$id" && ok "resource id $id" || bad "resource id $id missing"
done

# Widget metadata xml packaged with required attributes
echo "$RES" | grep -q "xml/widget_info" \
  && ok "widget_info packaged" || bad "widget_info packaged"
WIDGET_XML=$( "$BT/aapt2" dump xmltree --file res/xml/widget_info.xml "$APK" 2>&1 )
echo "$WIDGET_XML" | grep -q "initialLayout" && ok "widget initialLayout" || bad "widget initialLayout"
echo "$WIDGET_XML" | grep -q "minWidth" && ok "widget minWidth" || bad "widget minWidth"

# Five per-colour progress bars + five icon glyphs packaged
for c in walk study eat sleep other; do
  echo "$RES" | grep -q "drawable/bar_$c" && ok "drawable bar_$c" || bad "drawable bar_$c"
  echo "$RES" | grep -q "drawable/ic_$c" && ok "drawable ic_$c" || bad "drawable ic_$c"
done

# Widget layout present
echo "$RES" | grep -q "layout/widget_root" && ok "layout widget_root" || bad "layout widget_root"

# Every application class landed in classes.dex
for cls in TrackerEngine Fmt Tracker WidgetRenderer MainWidgetProvider \
           TickReceiver TapReceiver BootReceiver MainActivity; do
  echo "$DEX" | grep -q "Lcom/timeline24/tracker/$cls;" \
    && ok "class $cls in dex" || bad "class $cls missing from dex"
done

# Signature valid
echo "$SIG" | grep -q "rc=0" && ok "APK signature valid" || bad "APK signature invalid"

echo >> "$LOG"
echo "failures: $fails" >> "$LOG"
cat "$LOG"
echo
if [ "$fails" -gt 0 ]; then
  echo "STATIC CHECKS FAILED ($fails)"
  exit 1
fi
echo "ALL STATIC APK CHECKS PASSED ✅"
