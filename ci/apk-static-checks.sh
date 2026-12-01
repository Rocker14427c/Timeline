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
MAN=$( "$BT/aapt2" dump xmltree --file AndroidManifest.xml "$APK" 2>&1 )
WIDGET_XML=$( "$BT/aapt2" dump xmltree --file res/xml/widget_info.xml "$APK" 2>&1 )
DEX=$( unzip -p "$APK" classes.dex | strings )
SIG=$( "$BT/apksigner" verify "$APK" 2>&1; echo "rc=$?" )

{
  echo "=== aapt2 dump badging ==="
  echo "$BADGE"
  echo
  echo "=== aapt2 dump resources (id/drawable/layout/xml only) ==="
  echo "$RES" | grep -E "com\.timeline24\.tracker:(id|drawable|layout|xml)/" || true
  echo
  echo "=== AndroidManifest components ==="
  echo "$MAN" | grep -E "activity|service|receiver|permission" || true
  echo
  echo "=== widget_info.xml ==="
  echo "$WIDGET_XML"
  echo
  echo "=== apksigner verify ==="
  echo "$SIG"
} >> "$LOG" 2>&1

# Package, SDK levels, version
echo "$BADGE" | grep -q "name='com.timeline24.tracker'" && ok "package name" || bad "package name"
echo "$BADGE" | grep -q "sdkVersion:'26'" && ok "minSdk 26" || bad "minSdk 26"
echo "$BADGE" | grep -q "targetSdkVersion:'34'" && ok "targetSdk 34" || bad "targetSdk 34"
echo "$BADGE" | grep -qE "versionCode='[0-9]+'" && ok "versionCode present" || bad "versionCode present"

# Launchable activity
echo "$BADGE" | grep -q "launchable-activity" \
  && echo "$BADGE" | grep -q "MainActivity" \
  && ok "launcher activity" || bad "launcher activity"

# Permissions: boot receiver allowed, INTERNET forbidden, exact alarms removed entirely
echo "$BADGE" | grep -q "uses-permission: name='android.permission.RECEIVE_BOOT_COMPLETED'" \
  && ok "BOOT_COMPLETED permission" || bad "BOOT_COMPLETED permission"
if echo "$BADGE" | grep -q "uses-permission: name='android.permission.INTERNET'"; then
  bad "must NOT request INTERNET"
else
  ok "no INTERNET permission (fully offline)"
fi
for p in SCHEDULE_EXACT_ALARM USE_EXACT_ALARM; do
  if echo "$BADGE" | grep -q "uses-permission: name='android.permission.$p'"; then
    bad "alarm permission $p must NOT be requested (alarm feature removed)"
  else
    ok "no $p permission (alarm feature removed)"
  fi
done

# Widget provider, list service and system-event receiver registered in the manifest
echo "$MAN" | grep -qE "(\.timeline24\.tracker)?\.MainWidgetProvider" \
  && ok "widget provider registered" || bad "widget provider registered"
echo "$MAN" | grep -qE "(\.timeline24\.tracker)?\.WidgetService" \
  && ok "list RemoteViewsService registered" || bad "list RemoteViewsService registered"
echo "$MAN" | grep -q "android.permission.BIND_REMOTEVIEWS" \
  && ok "service guarded by BIND_REMOTEVIEWS" || bad "service guarded by BIND_REMOTEVIEWS"
echo "$MAN" | grep -qE "(\.timeline24\.tracker)?\.SystemEventsReceiver" \
  && ok "system events receiver registered" || bad "system events receiver registered"
echo "$MAN" | grep -q "android.intent.action.DATE_CHANGED" \
  && ok "DATE_CHANGED (midnight safety net) declared" || bad "DATE_CHANGED declared"
echo "$MAN" | grep -q "android.intent.action.TIME_SET" \
  && ok "TIME_SET declared" || bad "TIME_SET declared"

# Widget metadata
echo "$RES" | grep -q "xml/widget_info" && ok "widget_info packaged" || bad "widget_info packaged"
echo "$WIDGET_XML" | grep -q "initialLayout" && ok "widget initialLayout" || bad "widget initialLayout"
echo "$WIDGET_XML" | grep -q "minWidth" && ok "widget minWidth" || bad "widget minWidth"
echo "$WIDGET_XML" | grep -q "1800000" && ok "updatePeriodMillis safety net armed" || bad "updatePeriodMillis"

# Every widget view id compiled into resources
for id in header_root header_dot header_title header_status header_countdown header_refresh banner banner_left banner_right \
          list list_loading preview_row_host \
          item_root row_card iconbtn glow icbg ico badge name pill used rem \
          progress_container split_progress bar_walk bar_study bar_eat bar_sleep bar_other; do
  echo "$RES" | grep -q "id/$id" && ok "resource id $id" || bad "resource id $id missing"
done

# Layouts and per-colour resources
for l in widget_root widget_row widget_preview; do
  echo "$RES" | grep -q "layout/$l" && ok "layout $l" || bad "layout $l"
done
for c in walk study eat sleep other; do
  echo "$RES" | grep -q "drawable/bar_$c" && ok "drawable bar_$c" || bad "drawable bar_$c"
  echo "$RES" | grep -q "drawable/ic_$c" && ok "drawable ic_$c" || bad "drawable ic_$c"
  echo "$RES" | grep -q "drawable/icbg_${c}_glow" && ok "drawable icbg_${c}_glow" || bad "drawable icbg_${c}_glow"
done
echo "$RES" | grep -q "drawable/ic_refresh" && ok "drawable ic_refresh" || bad "drawable ic_refresh missing"

# The header affordance must be clickable and route through the explicit refresh action.
if grep -Fq 'views.setOnClickPendingIntent(R.id.header_refresh, Tracker.refreshIntent(context));' \
    app/src/main/java/com/timeline24/tracker/WidgetRenderer.java \
    && grep -Fq 'setAction(ACTION_REFRESH)' app/src/main/java/com/timeline24/tracker/Tracker.java \
    && grep -q 'Tracker.syncAndRender(context, false, done)' app/src/main/java/com/timeline24/tracker/TapReceiver.java; then
  ok "header refresh affordance is wired to an immediate tracker refresh"
else
  bad "header refresh affordance must trigger an immediate tracker refresh"
fi

# Phase 5 surface: widget sizes, Quick Settings tile, launcher shortcuts, rotation stability.
echo "$MAN" | grep -qE "(\.timeline24\.tracker)?\.WidgetProviderWide" \
  && ok "wide widget provider registered" || bad "wide widget provider registered"
echo "$MAN" | grep -qE "(\.timeline24\.tracker)?\.WidgetProviderNow" \
  && ok "now widget provider registered" || bad "now widget provider registered"
echo "$MAN" | grep -qE "(\.timeline24\.tracker)?\.TrackerTile" \
  && ok "quick settings tile registered" || bad "quick settings tile registered"
echo "$MAN" | grep -q "android.app.shortcuts" \
  && ok "launcher shortcuts registered" || bad "launcher shortcuts registered"
echo "$MAN" | grep -q "configChanges" \
  && ok "rotation keeps the activity instance" || bad "rotation keeps the activity instance"
echo "$RES" | grep -q "xml/widget_info_wide" && ok "wide widget info packaged" || bad "wide widget info packaged"
echo "$RES" | grep -q "xml/widget_info_now" && ok "now widget info packaged" || bad "now widget info packaged"

# Every application class landed in classes.dex
for cls in Tracker RoutineCodec WidgetRenderer WidgetService MainWidgetProvider \
           TickReceiver TapReceiver SystemEventsReceiver MainActivity Ui TrackerTile \
           WidgetProviderWide WidgetProviderNow; do
  echo "$DEX" | grep -q "Lcom/timeline24/tracker/$cls;" \
    && ok "class $cls in dex" || bad "class $cls missing from dex"
done
for cls in TrackerEngine RoutineEngine Fmt Json PayloadStore; do
  echo "$DEX" | grep -q "Lcom/timeline24/tracker/core/$cls;" \
    && ok "core class $cls in dex" || bad "core class $cls missing from dex"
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
