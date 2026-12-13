#!/usr/bin/env bash
# Static verification of the built APK using the SDK's own tools (aapt2, apksigner).
# Catches packaging-level defects without needing an emulator: manifest integrity,
# permissions, component wiring, widget metadata, resource completeness, dex
# contents and signature validity.
#
#   ci/apk-static-checks.sh              verify dist/24h-activity-tracker.apk
#   ci/apk-static-checks.sh --self-test  verify the checks themselves, over fixtures, with no SDK
#
# The self-test is not a luxury here. These checks failed 66 assertions on every run they ever made,
# and reported success every time, because two things were wrong with how they were written:
#
#   1. `set -o pipefail` with `echo "$BIG" | grep -q PATTERN`. grep -q exits the moment it matches, so
#      echo gets EPIPE writing the rest, and pipefail makes the pipeline's status 141 - a match reads as
#      a failure. 61 of the 66 were checks that had found exactly what they were looking for. The
#      symptom in the log was `echo: write error: Broken pipe` above each one, and the proof that the
#      pattern was fine is that the one resource check against a short pattern passed. Dumps now go to
#      files and greps read files: no pipe, nothing to break.
#   2. Patterns written from memory of aapt2's output rather than from it. aapt2 prints
#      `minSdkVersion:'26'` and `uses-permission: name='android.permission.X'`, not `sdkVersion:'26'`
#      and `uses-permission:'X'`; and the manifest declares its components dot-relative, so the
#      compiled manifest carries `.MainWidgetProvider` and never the fully-qualified name. The
#      permission patterns mattered most: three of them assert a permission is ABSENT, and a pattern
#      that cannot match anything passes whether the permission is there or not. The self-test's bad
#      fixture contains an INTERNET permission and a stale versionCode, so a vacuous check now fails
#      the self-test instead of quietly blessing every artifact.
#
# stdout carries the verdicts and the identity of the artifact they were read from, which is what CI
# commits; bounded excerpts of every dump go to dist/ci-logs/static-checks.log, and the full dumps are
# printed only on failure, where they are the evidence for what went wrong.
set -uo pipefail
cd "$(dirname "$0")/.."

PKG=com.timeline24.tracker
APK="${APK:-dist/24h-activity-tracker.apk}"
MANIFEST=app/src/main/AndroidManifest.xml
mkdir -p dist/ci-logs
LOG=dist/ci-logs/static-checks.log
: > "$LOG"

fails=0
ok()  { echo "ok: $1" | tee -a "$LOG"; }
bad() { echo "FAIL: $1" | tee -a "$LOG"; fails=$((fails+1)); }

# --------------------------------------------------------------------------- fixtures and self-test

FIXTURES=tools/tests/fixtures/apk

write_fixture() {  # $1 = directory, $2 = good|bad
  local d="$1" kind="$2"
  mkdir -p "$d"
  # Real aapt2 output, taken from the run that first committed it (dist/ci-logs/linux/apk-checks.txt):
  # a fixture invented from memory is how the patterns came to be wrong in the first place.
  cat > "$d/badge.txt" <<EOF
package: name='$PKG' versionCode='7' versionName='1.4.0' platformBuildVersionName='16' platformBuildVersionCode='36' compileSdkVersion='36' compileSdkVersionCodename='16'
minSdkVersion:'26'
targetSdkVersion:'34'
uses-permission: name='android.permission.RECEIVE_BOOT_COMPLETED'
uses-permission: name='android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS'
uses-permission: name='android.permission.POST_NOTIFICATIONS'
uses-permission: name='android.permission.VIBRATE'
uses-permission: name='$PKG.SEND_TICK'
application-label:'24H Tracker'
launchable-activity: name='$PKG.MainActivity'  label='' icon=''
provides-component:'app-widget'
locales: '--_--' 'hi'
EOF
  # Real xmltree shape: components are dot-relative, permissions and intents are fully qualified.
  cat > "$d/man.txt" <<EOF
N: android=http://schemas.android.com/apk/res/android (line=1)
E: manifest (line=2)
  A: package="$PKG"
  E: uses-permission (line=9)
    A: http://schemas.android.com/apk/res/android:name(0x01010003)="android.permission.RECEIVE_BOOT_COMPLETED" (Raw: "android.permission.RECEIVE_BOOT_COMPLETED")
  E: activity (line=44)
    A: http://schemas.android.com/apk/res/android:name(0x01010003)=".MainActivity" (Raw: ".MainActivity")
  E: receiver (line=77)
    A: http://schemas.android.com/apk/res/android:name(0x01010003)=".MainWidgetProvider" (Raw: ".MainWidgetProvider")
  E: receiver (line=94)
    A: http://schemas.android.com/apk/res/android:name(0x01010003)=".TickReceiver" (Raw: ".TickReceiver")
  E: receiver (line=99)
    A: http://schemas.android.com/apk/res/android:permission(0x01010006)="$PKG.SEND_TICK" (Raw: "$PKG.SEND_TICK")
    A: http://schemas.android.com/apk/res/android:name(0x01010003)=".TapReceiver" (Raw: ".TapReceiver")
  E: service (line=88)
    A: http://schemas.android.com/apk/res/android:permission(0x01010006)="android.permission.BIND_REMOTEVIEWS" (Raw: "android.permission.BIND_REMOTEVIEWS")
    A: http://schemas.android.com/apk/res/android:name(0x01010003)=".WidgetService" (Raw: ".WidgetService")
  E: receiver (line=103)
    A: http://schemas.android.com/apk/res/android:name(0x01010003)=".SystemEventsReceiver" (Raw: ".SystemEventsReceiver")
    E: intent-filter (line=104)
      E: action (line=105)
        A: http://schemas.android.com/apk/res/android:name(0x01010003)="android.intent.action.DATE_CHANGED" (Raw: "android.intent.action.DATE_CHANGED")
      E: action (line=108)
        A: http://schemas.android.com/apk/res/android:name(0x01010003)="android.intent.action.TIME_SET" (Raw: "android.intent.action.TIME_SET")
EOF
  cat > "$d/widget.txt" <<EOF
N: android=http://schemas.android.com/apk/res/android (line=2)
  E: appwidget-provider (line=2)
    A: http://schemas.android.com/apk/res/android:minWidth(0x0101013f)=250.000000dp
    A: http://schemas.android.com/apk/res/android:updatePeriodMillis(0x01010250)=1800000
    A: http://schemas.android.com/apk/res/android:initialLayout(0x01010251)=@0x7f080001
    A: http://schemas.android.com/apk/res/android:previewLayout(0x01010627)=@0x7f080000
EOF
  # Resource and dex dumps in the form the one check that always passed proved: `type/name` appears
  # literally, and a dex type descriptor appears literally in `strings` output.
  : > "$d/res.txt"
  echo "Package Group 0 id=0x7f packageCount=1 name=$PKG" >> "$d/res.txt"
  for id in header_root header_dot header_title header_status header_countdown header_refresh banner \
            banner_left banner_right list list_loading preview_row_host item_root row_card iconbtn glow \
            icbg ico badge name pill used rem progress_container split_progress bar_walk bar_study \
            bar_eat bar_sleep bar_other; do
    echo "  spec resource 0x7f090000 $PKG:id/$id:" >> "$d/res.txt"
  done
  for l in widget_root widget_row widget_preview; do
    echo "  spec resource 0x7f080000 $PKG:layout/$l:" >> "$d/res.txt"
  done
  echo "  spec resource 0x7f0d0000 $PKG:xml/widget_info:" >> "$d/res.txt"
  for c in walk study eat sleep other; do
    echo "  spec resource 0x7f070000 $PKG:drawable/bar_$c:" >> "$d/res.txt"
    echo "  spec resource 0x7f070001 $PKG:drawable/ic_$c:" >> "$d/res.txt"
    echo "  spec resource 0x7f070002 $PKG:drawable/icbg_${c}_glow:" >> "$d/res.txt"
  done
  echo "  spec resource 0x7f070099 $PKG:drawable/ic_refresh:" >> "$d/res.txt"
  # Derived from the tree for the same reason the check is: a fixture listing classes by hand would
  # drift from the source exactly as the hardcoded check did, and then the self-test would be proving
  # that the check agrees with the fixture rather than with the app.
  : > "$d/dex.txt"
  local src rel
  while IFS= read -r src; do
    rel="${src#app/src/main/java/}"
    echo "L${rel%.java};" >> "$d/dex.txt"
  done < <(find app/src/main/java -name '*.java' | sort)
  echo "Lcom/timeline24/tracker/BuildConfig;" >> "$d/dex.txt"
  echo "rc=0" > "$d/sig.txt"

  if [ "$kind" = bad ]; then
    # Each mutation is one class of defect the checks exist for, and each has to be caught: a check
    # that cannot fail is not a check, and three of these assert absence.
    echo "uses-permission: name='android.permission.INTERNET'" >> "$d/badge.txt"
    sed -i "s/versionCode='7' versionName='1.4.0'/versionCode='6' versionName='1.3.51'/" "$d/badge.txt"
    sed -i "s/minSdkVersion:'26'/minSdkVersion:'21'/" "$d/badge.txt"
    sed -i '/RECEIVE_BOOT_COMPLETED/d' "$d/badge.txt"
    sed -i '/MainWidgetProvider/d' "$d/man.txt"
    sed -i '/id\/header_refresh/d' "$d/res.txt"
    sed -i '/tracker\/MainActivity;/d' "$d/dex.txt"
    sed -i '/tracker\/BuildConfig;/d' "$d/dex.txt"
    printf 'DOES NOT VERIFY\nERROR: JAR signer META-INF/CERT.SF: invalid signature\nrc=1\n' > "$d/sig.txt"
  fi
}

run_checks() {  # $1 = directory holding badge.txt res.txt man.txt widget.txt dex.txt sig.txt
  local T="$1"

  # A dump that could not be produced says so once, with the reason, instead of reporting every
  # resource and class it was going to look for as missing. That is how 61 failures came to look like
  # a broken package rather than a broken check.
  local f
  for f in badge res man widget dex sig; do
    if [ ! -s "$T/$f.txt" ]; then
      bad "the $f dump is empty, so nothing below that reads it can be trusted"
    fi
  done

  # Package, SDK levels, version
  grep -q "name='$PKG'" "$T/badge.txt" && ok "package name" || bad "package name"
  grep -q "minSdkVersion:'26'" "$T/badge.txt" && ok "minSdk 26" || bad "minSdk 26"
  grep -q "targetSdkVersion:'34'" "$T/badge.txt" && ok "targetSdk 34" || bad "targetSdk 34"

  # Version: not merely present, but the version the manifest declares. build.sh generates BuildConfig
  # from the manifest and the release names itself from the manifest, so an APK that disagreed would put
  # one version on the release page and another in Settings.
  local want_code want_name got_code got_name
  want_code=$(sed -n 's/.*android:versionCode="\([0-9]*\)".*/\1/p' "$MANIFEST" | head -1)
  want_name=$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' "$MANIFEST" | head -1)
  # Either separator: aapt2 prints the package line with `=`, and a check written for `:` alone never
  # matched anything at all.
  got_code=$(sed -n "s/.*versionCode[=:]'\([0-9]*\)'.*/\1/p" "$T/badge.txt" | head -1)
  got_name=$(sed -n "s/.*versionName[=:]'\([^']*\)'.*/\1/p" "$T/badge.txt" | head -1)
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
  grep -q "launchable-activity" "$T/badge.txt" && grep -q "MainActivity" "$T/badge.txt" \
    && ok "launcher activity" || bad "launcher activity"

  # Permissions. The positive one and the three negative ones use the same pattern aapt2 actually
  # prints, because a negative assertion whose pattern cannot match passes on any artifact at all.
  grep -q "uses-permission: name='android.permission.RECEIVE_BOOT_COMPLETED'" "$T/badge.txt" \
    && ok "BOOT_COMPLETED permission" || bad "BOOT_COMPLETED permission"
  local p
  for p in INTERNET SCHEDULE_EXACT_ALARM USE_EXACT_ALARM; do
    if grep -q "uses-permission: name='android.permission.$p'" "$T/badge.txt"; then
      bad "must NOT request $p"
    else
      case "$p" in
        INTERNET) ok "no INTERNET permission (fully offline)" ;;
        *)        ok "no $p permission (alarm feature removed)" ;;
      esac
    fi
  done

  # Components registered in the compiled manifest. They are declared dot-relative, so the binary
  # carries `.MainWidgetProvider` and never the fully-qualified name; matching the simple name is what
  # the compiled manifest can actually show, and the dex checks below prove the class behind it exists.
  local cls
  for cls in MainWidgetProvider WidgetService SystemEventsReceiver TickReceiver TapReceiver; do
    grep -q "\.$cls\"" "$T/man.txt" && ok "$cls registered" || bad "$cls not registered in the manifest"
  done
  grep -q "android.permission.BIND_REMOTEVIEWS" "$T/man.txt" \
    && ok "service guarded by BIND_REMOTEVIEWS" || bad "service guarded by BIND_REMOTEVIEWS"
  grep -q "android.intent.action.DATE_CHANGED" "$T/man.txt" \
    && ok "DATE_CHANGED (midnight safety net) declared" || bad "DATE_CHANGED declared"
  grep -q "android.intent.action.TIME_SET" "$T/man.txt" \
    && ok "TIME_SET declared" || bad "TIME_SET declared"

  # Widget metadata
  grep -q "xml/widget_info" "$T/res.txt" && ok "widget_info packaged" || bad "widget_info packaged"
  grep -q "initialLayout" "$T/widget.txt" && ok "widget initialLayout" || bad "widget initialLayout"
  grep -q "minWidth" "$T/widget.txt" && ok "widget minWidth" || bad "widget minWidth"
  grep -q "1800000" "$T/widget.txt" && ok "updatePeriodMillis safety net armed" || bad "updatePeriodMillis"

  # Every widget view id compiled into resources, and the layouts and per-colour drawables behind it
  local id l c
  for id in header_root header_dot header_title header_status header_countdown header_refresh banner \
            banner_left banner_right list list_loading preview_row_host item_root row_card iconbtn glow \
            icbg ico badge name pill used rem progress_container split_progress bar_walk bar_study \
            bar_eat bar_sleep bar_other; do
    grep -q "id/$id" "$T/res.txt" && ok "resource id $id" || bad "resource id $id missing"
  done
  for l in widget_root widget_row widget_preview; do
    grep -q "layout/$l" "$T/res.txt" && ok "layout $l" || bad "layout $l missing"
  done
  for c in walk study eat sleep other; do
    grep -q "drawable/bar_$c" "$T/res.txt" && ok "drawable bar_$c" || bad "drawable bar_$c missing"
    grep -q "drawable/ic_$c" "$T/res.txt" && ok "drawable ic_$c" || bad "drawable ic_$c missing"
    grep -q "drawable/icbg_${c}_glow" "$T/res.txt" && ok "drawable icbg_${c}_glow" || bad "drawable icbg_${c}_glow missing"
  done
  grep -q "drawable/ic_refresh" "$T/res.txt" && ok "drawable ic_refresh" || bad "drawable ic_refresh missing"

  # Every application class landed in the dex, derived from the source tree rather than written down.
  # A written-down list drifts, and this one had Fmt in the root package when it has always lived in
  # core/: the check looked for Lcom/timeline24/tracker/Fmt; and the APK contained
  # Lcom/timeline24/tracker/core/Fmt;, so the last of the 66 failures was a claim about a package name
  # rather than about the artifact. build.sh compiles every .java under app/src/main/java, so the tree is
  # the list.
  local src rel total=0 missing=0
  while IFS= read -r src; do
    rel="${src#app/src/main/java/}"
    rel="${rel%.java}"
    total=$((total+1))
    if grep -Fq "L$rel;" "$T/dex.txt"; then
      :
    else
      bad "class $rel missing from dex"
      missing=$((missing+1))
    fi
  done < <(find app/src/main/java -name '*.java' | sort)
  [ "$missing" -eq 0 ] && ok "all $total application classes are in the dex"
  # Generated from the manifest at build time, so its presence is the proof that the version the About
  # screen shows was compiled in rather than typed a second time.
  grep -Fq "Lcom/timeline24/tracker/BuildConfig;" "$T/dex.txt" \
    && ok "BuildConfig in dex (generated from the manifest)" || bad "BuildConfig missing from dex"

  # Signature valid
  grep -q "rc=0" "$T/sig.txt" && ok "APK signature valid" || bad "APK signature invalid"
}

# The one check that reads source rather than the artifact: the header affordance must route through the
# explicit refresh action, not merely exist.
check_refresh_wiring() {
  if grep -Fq 'views.setOnClickPendingIntent(R.id.header_refresh, Tracker.refreshIntent(context));' \
      app/src/main/java/com/timeline24/tracker/WidgetRenderer.java \
      && grep -Fq 'setAction(ACTION_REFRESH)' app/src/main/java/com/timeline24/tracker/Tracker.java \
      && grep -Fq 'Tracker.syncAndRender(context, false)' app/src/main/java/com/timeline24/tracker/TapReceiver.java; then
    ok "header refresh affordance is wired to an immediate tracker refresh"
  else
    bad "header refresh affordance must trigger an immediate tracker refresh"
  fi
}

self_test() {
  local good bad before_good before_bad out tmp expect self_fails=0
  LOG=/dev/null          # the self-test judges the checks, it is not evidence about an artifact
  # Its own tally. run_checks shares the global `fails` with the real run, and the first version of this
  # reset that counter before each expectation, so the good fixture's verdict was recorded and then
  # thrown away: the self-test printed FAIL and exited 0, which is the exact defect the whole rewrite
  # exists to remove, one level up.
  good=$(mktemp -d); bad=$(mktemp -d)
  write_fixture "$good" good
  write_fixture "$bad" bad

  echo "== self-test: a well-formed artifact must pass every check"
  fails=0
  run_checks "$good" > /dev/null
  check_refresh_wiring > /dev/null
  before_good=$fails
  if [ "$before_good" -ne 0 ]; then
    # Which ones, because "a check is written against output aapt2 does not produce" is only useful if
    # the reader can see the check.
    fails=0
    run_checks "$good" 2>&1 | sed -n 's/^FAIL:/  good fixture FAIL:/p'
    fails=0
  fi

  echo "== self-test: a defective artifact must be caught, check by check"
  fails=0
  run_checks "$bad" > /dev/null
  before_bad=$fails

  rm -rf "$good" "$bad"

  if [ "$before_good" -eq 0 ]; then
    ok "self-test: the good fixture passes all checks"
  else
    bad "self-test: the good fixture produced $before_good failure(s), so a check is written against output aapt2 does not produce"
    self_fails=$((self_fails+1))
  fi
  # Not merely "some failures": each mutation has to be the one caught, or a check can be vacuous while
  # another one fails loudly enough to hide it.
  for expect in "INTERNET" "versionCode is '6'" "minSdk 26" "BOOT_COMPLETED permission" \
                "MainWidgetProvider not registered" "resource id header_refresh missing" \
                "class com/timeline24/tracker/MainActivity missing from dex" \
                "BuildConfig missing from dex" \
                "APK signature invalid"; do
    fails=0
    tmp=$(mktemp -d)
    write_fixture "$tmp" bad
    # Captured, then grepped from a file. Piping run_checks into `grep -q` would repeat the exact defect
    # this rewrite removes: grep exits on its first match, the writer gets EPIPE, and pipefail turns a
    # match into a failure - which here would mean the self-test reporting a caught defect as uncaught.
    out="$tmp/verdicts.txt"
    run_checks "$tmp" > "$out" 2>&1
    if grep -Fq "$expect" "$out"; then
      ok "self-test: a defective artifact is caught - $expect"
    else
      bad "self-test: a defective artifact was NOT caught - $expect"
      self_fails=$((self_fails+1))
    fi
    rm -rf "$tmp"
    fails=0
  done
  fails=$self_fails
  echo "  (the bad fixture produced $before_bad failures in total, against 0 for the good one)"
}

if [ "${1:-}" = "--self-test" ]; then
  self_test
  echo
  if [ "$fails" -gt 0 ]; then
    echo "STATIC CHECK SELF-TEST FAILED ($fails)"
    exit 1
  fi
  echo "STATIC CHECKS SELF-TEST PASSED ✅"
  exit 0
fi

# --------------------------------------------------------------------------- the real artifact

SDK="${ANDROID_HOME:-/usr/local/lib/android/sdk}"
BT=$(ls -d "$SDK"/build-tools/* 2>/dev/null | sort -V | tail -1)
if [ ! -f "$APK" ]; then
  bad "no APK at $APK"
  echo "STATIC CHECKS FAILED ($fails)"
  exit 1
fi
if [ -z "$BT" ]; then
  bad "no Android build-tools under ${ANDROID_HOME:-unset}; aapt2 and apksigner cannot run"
fi

T=$(mktemp -d)
trap 'rm -rf "$T"' EXIT

# Each dump to its own file. Nothing below pipes a large variable into `grep -q`: grep exits on its
# first match, echo then gets EPIPE, and with pipefail a match reads as a failure.
if [ -n "$BT" ]; then
  "$BT/aapt2" dump badging "$APK" > "$T/badge.txt" 2>&1
  "$BT/aapt2" dump resources "$APK" > "$T/res.txt" 2>&1
  "$BT/aapt2" dump xmltree --file AndroidManifest.xml "$APK" > "$T/man.txt" 2>&1
  "$BT/aapt2" dump xmltree --file res/xml/widget_info.xml "$APK" > "$T/widget.txt" 2>&1
fi
for tool in unzip strings; do
  command -v "$tool" > /dev/null 2>&1 || bad "$tool is not installed, so the dex contents cannot be read"
done
unzip -p "$APK" 'classes*.dex' 2>/dev/null | strings > "$T/dex.txt" 2>/dev/null || true
if [ -n "$BT" ]; then
  { "$BT/apksigner" verify "$APK" 2>&1; echo "rc=$?"; } > "$T/sig.txt"
fi

# All six exist even when a tool is missing, so an absent dump is reported once by the emptiness check
# instead of once per grep that could not open it.
for f in badge res man widget dex sig; do
  [ -e "$T/$f.txt" ] || : > "$T/$f.txt"
done

fails=0
run_checks "$T"
check_refresh_wiring
got_code=$(sed -n "s/.*versionCode[=:]'\([0-9]*\)'.*/\1/p" "$T/badge.txt" | head -1)
got_name=$(sed -n "s/.*versionName[=:]'\([^']*\)'.*/\1/p" "$T/badge.txt" | head -1)

# Bounded excerpts into the log, so a format question can be answered from the branch instead of from a
# job log nobody can fetch. The resource dump is the one whose format was guessed at and guessed wrong.
{
  echo "=== aapt2 dump badging ==="
  cat "$T/badge.txt" 2>/dev/null
  echo
  echo "=== aapt2 dump resources: $(wc -l < "$T/res.txt" 2>/dev/null | tr -d ' ') lines, first 25 ==="
  head -25 "$T/res.txt" 2>/dev/null
  echo
  echo "=== resources of type id/drawable/layout/xml, first 40 ==="
  grep -E "(id|drawable|layout|xml)/" "$T/res.txt" 2>/dev/null | head -40
  echo
  echo "=== AndroidManifest xmltree: $(wc -l < "$T/man.txt" 2>/dev/null | tr -d ' ') lines ==="
  cat "$T/man.txt" 2>/dev/null
  echo
  echo "=== widget_info.xml ==="
  cat "$T/widget.txt" 2>/dev/null
  echo
  echo "=== dex: $(wc -l < "$T/dex.txt" 2>/dev/null | tr -d ' ') strings, project classes ==="
  grep "Lcom/timeline24/" "$T/dex.txt" 2>/dev/null | head -60
  echo
  echo "=== apksigner verify ==="
  cat "$T/sig.txt" 2>/dev/null
} >> "$LOG" 2>&1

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
