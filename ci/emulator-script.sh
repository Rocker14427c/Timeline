#!/usr/bin/env bash
# Booted-emulator smoke test for the v1.3 dynamic tracker and RemoteViews countdown.
# Pure scheduling edge cases live in tools/tests/RoutineEngineTest.java.
set -euo pipefail

PKG=com.timeline24.tracker
PREF=/data/data/$PKG/shared_prefs/tracker_state.xml
APK=dist/24h-activity-tracker.apk
# The shared dump path, which asks the app to walk its own topmost window before falling back to
# uiautomator. This script used to call `uiautomator dump` directly and could not read Today at all.
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/dump-helpers.sh"
mkdir -p dist/screenshots

# The app stores one versioned JSON payload in mirrored SharedPreferences. Parse the
# platform XML on the host, so assertions exercise exactly what Android persisted.
getp() {
  local field="$1"
  adb exec-out cat "$PREF" | python3 -c '
import json,sys,xml.etree.ElementTree as ET
key=sys.argv[1]
root=ET.fromstring(sys.stdin.read())
node=next((n for n in root if n.attrib.get("name")=="payload"),None)
if node is None: raise SystemExit("missing tracker payload")
data=json.loads(node.text or "{}")
state=data.get("state",{})
if key=="phase": print(state.get("phase", ""))
elif key=="active": print(state.get("activeId") or "")
elif key.startswith("c:"): print(state.get("consumedMs",{}).get(key[2:],0))
elif key=="minutes": print(sum(t.get("duration",0) for t in data.get("schedule",{}).get("tasks",[]))+data.get("retiredMinutes",0))
else: print(state.get(key, ""))
' "$field"
}
expect() {
  local got
  got=$(getp "$1")
  if [ "$got" != "$2" ]; then echo "FAIL: $1 expected '$2' got '$got'"; exit 1; fi
  echo "ok: $1 = $2"
}
expect_at_most() {
  local got
  got=$(getp "$1")
  if [ "$got" -gt "$2" ]; then echo "FAIL: $1 expected <= '$2' got '$got'"; exit 1; fi
  echo "ok: $1 = $got (<= $2)"
}
shot() { adb exec-out screencap -p > "dist/screenshots/$1.png"; echo "shot: $1"; }
dev_epoch() { adb shell date +%s | tr -d '\r'; }
dev_set_epoch() { adb shell date "$(date -u -d "@$1" +%m%d%H%M%Y)"; }
dev_jump() { dev_set_epoch "$(( $(dev_epoch) + $1 ))"; }
next_midnight_epoch() { local e; e=$(dev_epoch); echo "$(( (e / 86400 + 1) * 86400 ))"; }
launch_sync() {
  adb shell am force-stop "$PKG" >/dev/null 2>&1 || true
  adb shell am start -n "$PKG/.MainActivity" >/dev/null
  sleep 2
}

adb root >/dev/null 2>&1 || true
sleep 1
adb install -r "$APK"
adb shell settings put global auto_time 0 || true
adb shell settings put global auto_time_zone 0 || true
adb shell setprop persist.sys.timezone UTC || true
adb shell settings put global time_zone UTC || true
# Start mid-day. A fresh install now begins its first day at the moment it is installed and ends it
# at the next day boundary - RoutineEngine.beginFirstDay. This block used to assert the opposite,
# because it was written against the shipped behaviour, where a new install sat in WAITING until
# midnight and a person who installed at noon had a tracker that did nothing for twelve hours. The
# app changed and the script did not, and nobody noticed because the step is advisory and
# continue-on-error reports success either way.
dev_set_epoch "$(date -u -d '2026-01-28 12:00:00' +%s)"
adb shell pm clear "$PKG" >/dev/null
adb shell am start -n "$PKG/.MainActivity" >/dev/null
sleep 3
# Dismiss onboarding with Back; its cancel handler records the choice without opening settings.
adb shell input keyevent 4
sleep 1
launch_sync

# The corrected contract, not a loosened one: TRACKING rather than WAITING, Sleep active as every
# day starts, and the budget still the full 1,440 minutes rather than what is left of the calendar
# day - a first day that began at noon with only twelve hours of budget would be the same bug in a
# different shape. c:sleep is bounded rather than exact, because the day started a few seconds
# before this assertion ran.
expect phase 1
expect active sleep
expect_at_most c:sleep 60000
expect minutes 1440
shot 01-first-day-live-from-install

echo "== the first day ends at the boundary and the next starts Sleep-first =="
dev_set_epoch "$(next_midnight_epoch)"
launch_sync
expect phase 1
expect active sleep
expect_at_most c:sleep 60000
shot 02-sleep-started-at-midnight

# Use the app's visible task cards (not a test-only code path) to switch to Study.
# Scroll below the live widget preview, then tap the lowest visible exact task label.
find_and_tap_task() {
  local label="$1" task_id="$2" width height tree bounds
  width=$(adb shell wm size | sed -n 's/.*: \([0-9]*\)x\([0-9]*\).*/\1/p' | head -1)
  height=$(adb shell wm size | sed -n 's/.*: \([0-9]*\)x\([0-9]*\).*/\2/p' | head -1)
  [ -n "$width" ] || width=1080; [ -n "$height" ] || height=1920
  for attempt in 1 2 3 4; do
    # Today repaints a countdown once a second, so its window never goes idle, and `uiautomator dump`
    # then leaves behind a file holding its own complaint. Four attempts each produced a Python parse
    # error and this function reported a label missing from a screen that was displaying it.
    tree=$(mktemp)
    bounds=""
    if dump_hierarchy "$tree"; then
      bounds=$(python3 -c '
import sys,xml.etree.ElementTree as ET,re
label=sys.argv[1]; h=int(sys.argv[2]); root=ET.fromstring(sys.stdin.read())
found=[]
for n in root.iter("node"):
 if n.attrib.get("text")==label:
  m=re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]",n.attrib.get("bounds",""))
  if m:
   x1,y1,x2,y2=map(int,m.groups()); cy=(y1+y2)//2
   if int(h*0.55) < cy < h-150: found.append((cy,(x1+x2)//2,cy))
if found: print("%d %d" % (max(found)[1], max(found)[2]))
' "$label" "$height" < "$tree" || true)
    fi
    rm -f "$tree" "$tree.err"
    if [ -n "$bounds" ]; then
      adb shell input tap $bounds
      sleep 1
      [ "$(getp active)" = "$task_id" ] && return 0
    fi
    adb shell input swipe "$((width/2))" "$((height-220))" "$((width/2))" 350 350
  done
  echo "Unable to find visible task label: $label" >&2; return 1
}

echo "== task selection updates one shared active task state =="
find_and_tap_task Study study
expect active study
before=$(getp c:study)
dev_jump 70
launch_sync
after=$(getp c:study)
if [ "$after" -lt "$((before + 60 * 1000))" ]; then echo "FAIL: Study did not accrue from timestamps"; exit 1; fi
echo "ok: Study accrued $((after-before))ms after a wall-clock advance"
shot 03-study-countdown

echo "== manual task switch remains synchronized; task completion falls back to Other =="
find_and_tap_task Walk walk
expect active walk
dev_jump $((35 * 60))
launch_sync
expect c:walk 1800000
expect active other
shot 04-auto-fallback-to-other

echo "== exhausting Other locks an unresolved day =="
dev_jump $((120 * 60))
launch_sync
expect phase 2
expect active ''
expect c:other 7200000
shot 05-user-left

echo "== midnight starts a fresh day, still with Sleep first =="
dev_set_epoch "$(next_midnight_epoch)"
launch_sync
expect phase 1
expect active sleep
expect_at_most c:sleep 60000
expect c:other 0
shot 06-new-day

echo "== reboot recovery preserves the active task and charges downtime to Other =="
find_and_tap_task Study study
expect active study
before_study=$(getp c:study); before_other=$(getp c:other)
adb reboot
adb wait-for-device
sleep 30
adb root >/dev/null 2>&1 || true
sleep 2
expect c:study "$before_study"
expect active study
after_other=$(getp c:other)
if [ "$after_other" -lt "$before_other" ]; then echo "FAIL: reboot recovery lost Other time"; exit 1; fi
echo "ok: reboot recovery retained Study and settled idle time into Other"
dev_jump 70
launch_sync
after_study=$(getp c:study)
if [ "$after_study" -lt "$((before_study + 60 * 1000))" ]; then echo "FAIL: Study did not resume after boot"; exit 1; fi
echo "ok: Study resumed accruing after reboot ($((after_study-before_study))ms total)"
shot 07-after-reboot

echo
echo "EMULATOR SMOKE CHECKS PASSED ✅"
