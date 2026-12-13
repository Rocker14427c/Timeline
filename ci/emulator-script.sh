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
# With seconds. Android's date setter takes MMDDhhmm[[CC]YY][.ss], and without the .ss it truncates to
# the start of the target minute, so "jump forward 70 seconds" moved the clock by anything from 11 to
# 70 depending on the second it was issued on. The accrual assertion asks for at least 60s of charged
# time after a 70s jump and failed for exactly that reason: the engine charges the wall-clock gap since
# the last settle, so a jump that only really moved the clock 15s charges 15s.
dev_set_epoch() { adb shell date "$(date -u -d "@$1" +%m%d%H%M%Y.%S)"; }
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
# Mid-day today, and not a date written into the script. The emulator's clock returns to host time
# across `adb reboot`, so a test date months away from today means the reboot moves the clock forward
# by that whole distance; the app then settles across every midnight in between - the loop is capped
# at 48 of them - and the day the reboot section was verifying is gone. That is what "c:study expected
# 11 got 0" was: not a reboot that lost progress, but a new day that had legitimately started. Anchored
# to today, the post-reboot clock lands behind the app's state instead of ahead of it, and a backwards
# adjustment is the one case the engine already refuses to charge for.
#
# A fresh install now begins its first day at the moment it is installed and ends it
# at the next day boundary - RoutineEngine.beginFirstDay. This block used to assert the opposite,
# because it was written against the shipped behaviour, where a new install sat in WAITING until
# midnight and a person who installed at noon had a tracker that did nothing for twelve hours. The
# app changed and the script did not, and nobody noticed because the step is advisory and
# continue-on-error reports success either way.
dev_set_epoch "$(date -u -d '12:00:00' +%s)"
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
  # Through the shared finder, which reads the part of a node that is actually on screen. This
  # function used to carry its own parser and its own idea of where a task card may be - the band
  # between 55% of the display and 150px from the bottom - so a label above that band was reported
  # missing from a screen that was showing it. It also swiped from 220px above the bottom edge, which
  # is the bottom navigation on this AVD: the gesture switched tabs instead of scrolling, and after
  # that the label really was not there.
  local label="$1" task_id="$2" width height tree coords attempt
  local find="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/../tools/ui-find.py"
  width=$(adb shell wm size | sed -n 's/.*: \([0-9]*\)x\([0-9]*\).*/\1/p' | head -1)
  height=$(adb shell wm size | sed -n 's/.*: \([0-9]*\)x\([0-9]*\).*/\2/p' | head -1)
  [ -n "$width" ] || width=1080; [ -n "$height" ] || height=2400
  for attempt in 1 2 3 4 5 6; do
    tree=$(mktemp)
    coords=""
    if dump_hierarchy "$tree"; then
      coords=$(python3 "$find" "$tree" "$label" --clickable 2>/dev/null)
      [ -z "$coords" ] && coords=$(python3 "$find" "$tree" "$label" --clickable --contains 2>/dev/null)
    fi
    rm -f "$tree" "$tree.err"
    if [ -n "$coords" ]; then
      adb shell input tap $coords
      sleep 1
      if [ "$(getp active)" = "$task_id" ]; then
        echo "ok: tapped $label at $coords (attempt $attempt)"
        return 0
      fi
      echo "note: tapped $label at $coords but the active task did not become $task_id"
    fi
    # Well inside the content, dragged rather than flicked, so it cannot begin on the navigation bar
    # or fling past the row being looked for.
    adb shell input swipe "$((width / 2))" "$((height * 7 / 10))" "$((width / 2))" \
      "$((height * 3 / 10))" 400 > /dev/null 2>&1
    sleep 1
  done
  echo "Unable to find and activate a task labelled: $label" >&2
  return 1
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

echo "== reboot recovery preserves the active task and its progress =="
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
# What this proves on a device is preservation: the active task and its recorded progress survive a real
# reboot. It cannot also prove that downtime is charged to Other, because that needs a clock that moved
# forward while the device was down, and the emulator's clock comes back at host time instead - so the
# gap is backwards and the engine correctly charges nothing for it. That half of the rule is verified
# where the clock can be controlled: RoutineEngineTest.timestampAndRebootSettlement settles with boot=true
# and asserts both that the active task's progress is preserved and that twenty minutes lands in Other.
echo "ok: reboot recovery retained Study and its progress"
# Settle once at the post-reboot clock before measuring a resume. Until the app has settled here, its
# last settle is in this clock's future and every gap it computes is negative, so a jump of 70 seconds
# would charge nothing and look like a task that failed to resume.
launch_sync
dev_jump 70
launch_sync
after_study=$(getp c:study)
if [ "$after_study" -lt "$((before_study + 60 * 1000))" ]; then echo "FAIL: Study did not resume after boot"; exit 1; fi
echo "ok: Study resumed accruing after reboot ($((after_study-before_study))ms total)"
shot 07-after-reboot

echo
echo "EMULATOR SMOKE CHECKS PASSED ✅"
