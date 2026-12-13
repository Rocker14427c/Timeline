#!/usr/bin/env bash
# Static verification of the built APK using the SDK's own tools (aapt2, apksigner).
# Catches packaging-level defects without needing an emulator: manifest integrity,
# permissions, component wiring, widget metadata, resource completeness, dex
# contents and signature validity.
#
# stdout carries the verdicts and the identity of the artifact they were read from, which is what CI
# commits; the full aapt2 and apksigner dump goes to dist/ci-logs/static-checks.log and is printed only
# when something failed, where it is the evidence for what went wrong. On success it is ~100KB of
# resource dump per run, and committing that every push would put bulk in the branch that says nothing
# the summary does not.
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
# Version: not merely present, but the version the manifest declares. build.sh generates BuildConfig
# from the manifest and the release names itself from the manifest, so an APK that disagreed would put
# one version on the release page and another in Settings, and "versionCode present" would have passed
# it. This is also the only place in the pipeline where the built artifact states its own version.
MANIFEST=app/src/main/AndroidManifest.xml
want_code=$(sed -n 's/.*android:versionCode="\([0-9]*\)".*/\1/p' "$MANIFEST" | head -1)
want_name=$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' "$MANIFEST" | head -1)
# Either separator, because aapt2 prints the package line as `name='x' versionCode='7' versionName='1.4.0'`
# while its standalone keys are `sdkVersion:'26'`, and the check this replaces looked only for the colon
# form - so it never matched, `fails` rose on every run, the script exited 1 on every run, and the step
# that ran it ended with `echo "static-checks exit: $?"` whose own status is 0. A check that had been
# failing since it was written looked green the whole time, and only the exit status could have said so.
got_code=$(echo "$BADGE" | sed -n "s/.*versionCode[=:]'\([0-9]*\)'.*/\1/p" | head -1)
got_name=$(echo "$BADGE" | sed -n "s/.*versionName[=:]'\([^']*\)'.*/\1/p" | head -1)
if [ -n "$got_code" ] && [ "$got_code" = "$want_code" ]; then
  ok "versionCode $got_code is the one the manifest declares"
else
  bad "versionCode is '${got_code:-absent}', the manifest declares '${want_code:-absent}'"
fi
if [ -n "$got_name" ] && [ "$got_name" = "$want_name" ]; then
  ok "versionName $got_name is the one the manifest declares"
else
  bad "versionName is '${got_name:-absent}', the manifest declares '${want_name:-absent}'"
fi

# Launchable activity
echo "$BADGE" | grep -q "launchable-activity" \
  && echo "$BADGE" | grep -q "MainActivity" \
  && ok "launcher activity" || bad "launcher activity"

# Permissions: boot receiver allowed, INTERNET forbidden, exact alarms removed entirely
echo "$BADGE" | grep -q "uses-permission:'android.permission.RECEIVE_BOOT_COMPLETED'" \
  && ok "BOOT_COMPLETED permission" || bad "BOOT_COMPLETED permission"
if echo "$BADGE" | grep -q "uses-permission:'android.permission.INTERNET'"; then
  bad "must NOT request INTERNET"
else
  ok "no INTERNET permission (fully offline)"
fi
for p in SCHEDULE_EXACT_ALARM USE_EXACT_ALARM; do
  if echo "$BADGE" | grep -q "uses-permission:'android.permission.$p'"; then
    bad "alarm permission $p must NOT be requested (alarm feature removed)"
  else
    ok "no $p permission (alarm feature removed)"
  fi
done

# Widget provider, list service and system-event receiver registered in the manifest
echo "$MAN" | grep -q "com.timeline24.tracker.MainWidgetProvider" \
  && ok "widget provider registered" || bad "widget provider registered"
echo "$MAN" | grep -q "com.timeline24.tracker.WidgetService" \
  && ok "list RemoteViewsService registered" || bad "list RemoteViewsService registered"
echo "$MAN" | grep -q "android.permission.BIND_REMOTEVIEWS" \
  && ok "service guarded by BIND_REMOTEVIEWS" || bad "service guarded by BIND_REMOTEVIEWS"
echo "$MAN" | grep -q "com.timeline24.tracker.SystemEventsReceiver" \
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
    && grep -Fq 'Tracker.syncAndRender(context, false)' app/src/main/java/com/timeline24/tracker/TapReceiver.java; then
  ok "header refresh affordance is wired to an immediate tracker refresh"
else
  bad "header refresh affordance must trigger an immediate tracker refresh"
fi

# Every application class landed in classes.dex
for cls in Tracker Fmt RoutineCodec WidgetRenderer WidgetService MainWidgetProvider \
           TickReceiver TapReceiver SystemEventsReceiver MainActivity; do
  echo "$DEX" | grep -q "Lcom/timeline24/tracker/$cls;" \
    && ok "class $cls in dex" || bad "class $cls missing from dex"
done
for cls in TrackerEngine RoutineEngine; do
  echo "$DEX" | grep -q "Lcom/timeline24/tracker/core/$cls;" \
    && ok "core class $cls in dex" || bad "core class $cls missing from dex"
done

# Signature valid
echo "$SIG" | grep -q "rc=0" && ok "APK signature valid" || bad "APK signature invalid"

echo >> "$LOG"
echo "failures: $fails" >> "$LOG"

# What artifact these verdicts were read from. The release names itself from the manifest, so the built
# package's own account of its version, size and digest is the only way to see the two side by side.
echo "artifact: $APK"
echo "  versionCode=${got_code:-?} versionName=${got_name:-?}"
echo "  $(wc -c < "$APK" | tr -d ' ') bytes, sha256 $(sha256sum "$APK" | cut -d' ' -f1)"
echo "  failures: $fails"
echo
if [ "$fails" -gt 0 ]; then
  cat "$LOG"
  echo
  echo "STATIC CHECKS FAILED ($fails)"
  exit 1
fi
echo "ALL STATIC APK CHECKS PASSED ✅"
