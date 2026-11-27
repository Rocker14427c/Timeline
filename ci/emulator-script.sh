#!/usr/bin/env bash
# Runs on a GitHub Actions runner inside a booted emulator (android-emulator-runner).
# Installs the APK and verifies the REAL product end-to-end through adb:
# waiting state → midnight reset → selection → accrual → auto-fallback → User Left
# → new-day reset → reboot recovery. Exits non-zero on any failed expectation.
set -euo pipefail

PKG=com.timeline24.tracker
PREF=/data/data/$PKG/shared_prefs/tracker_state.xml
APK=./24h-activity-tracker.apk
mkdir -p dist/screenshots

getp() {
  adb shell cat "$PREF" | tr -d '\r' | sed -n "s/.*name=\"$1\" value=\"\([^\"]*\)\".*/\1/p" | head -1
}
expect() {
  local got
  got=$(getp "$1")
  if [ "$got" != "$2" ]; then
    echo "FAIL: $1 expected '$2' got '$got'"
    exit 1
  fi
  echo "ok: $1 = $2"
}
shot() {
  adb exec-out screencap -p > "dist/screenshots/$1.png"
  echo "shot: $1"
}
# Device time lives in GMT (fresh emulator); the runner is UTC, so epochs map 1:1.
dev_epoch() { adb shell date +%s | tr -d '\r'; }
dev_set_epoch() {
  adb shell date "$(date -u -d "@$1" +%m%d%H%M%Y)"
}
dev_jump() { dev_set_epoch "$(( $(dev_epoch) + $1 ))"; }
next_midnight_epoch() {
  local e
  e=$(dev_epoch)
  echo "$(( (e / 86400 + 1) * 86400 ))"
}

adb root >/dev/null 2>&1 || true
sleep 1
adb install -r "$APK"

echo "== fresh install → waiting state =="
adb shell pm clear "$PKG" || true
adb shell am start -n "$PKG/.MainActivity"
sleep 6
expect phase 0
expect active -1
expect c0 0
expect c4 0
shot 01-waiting-starts-at-midnight

echo "== taps ignored while waiting =="
adb shell am start -n "$PKG/.MainActivity" --ei select 0
sleep 2
expect phase 0
expect active -1
expect c0 0
shot 02-select-ignored-while-waiting

echo "== designed-state previews (exact widget RemoteViews render) =="
adb shell am start -n "$PKG/.MainActivity" --ei preview 1
sleep 2
shot 03-preview-tracking
adb shell am start -n "$PKG/.MainActivity" --ei preview 2
sleep 2
shot 04-preview-user-left

echo "== midnight → Sleep auto-starts =="
dev_set_epoch "$(next_midnight_epoch)"
adb shell am start -n "$PKG/.MainActivity" --ei tick 1
sleep 2
expect phase 1
expect active 3
expect c0 0
shot 05-midnight-sleep-active

echo "== select Study, switch preserves progress, accrual is real =="
adb shell am start -n "$PKG/.MainActivity" --ei select 1
sleep 2
expect active 1
sleep 65
adb shell am start -n "$PKG/.MainActivity" --ei tick 1
sleep 2
C1=$(getp c1)
if [ "$C1" -lt 60000 ]; then echo "FAIL: study did not accrue a minute ($C1)"; exit 1; fi
echo "ok: study accrued ${C1}ms in ~65s of real time"
shot 06-study-running

echo "== back to Sleep, then Study again — progress preserved both ways =="
adb shell am start -n "$PKG/.MainActivity" --ei select 3
sleep 2
expect active 3
S1=$(getp c1)
adb shell am start -n "$PKG/.MainActivity" --ei select 1
sleep 2
expect active 1
C1B=$(getp c1)
if [ "$C1B" != "$S1" ]; then echo "FAIL: study progress lost across switches ($S1 → $C1B)"; exit 1; fi
echo "ok: study progress preserved across switches"

echo "== Walk to its limit → Other auto-resumes =="
adb shell am start -n "$PKG/.MainActivity" --ei select 0
sleep 2
expect active 0
dev_jump $(( 35 * 60 ))
adb shell am start -n "$PKG/.MainActivity" --ei tick 1
sleep 2
expect c0 1800000
expect active 4
shot 07-walk-complete-other-fallback

echo "== Other to its limit → User Left, everything locks =="
dev_jump $(( 125 * 60 ))
adb shell am start -n "$PKG/.MainActivity" --ei tick 1
sleep 2
expect phase 2
expect c4 7200000
expect active -1
shot 08-user-left

echo "== locked even though other activities still have unused time =="
adb shell am start -n "$PKG/.MainActivity" --ei select 1
sleep 2
expect active -1
expect phase 2

echo "== next midnight → fresh day starting with Sleep =="
dev_set_epoch "$(next_midnight_epoch)"
adb shell am start -n "$PKG/.MainActivity" --ei tick 1
sleep 2
expect phase 1
expect active 3
expect c0 0
expect c4 0
shot 09-new-day-sleep

echo "== REBOOT RECOVERY: downtime → Other, progress + resume preserved =="
adb shell am start -n "$PKG/.MainActivity" --ei select 1
sleep 2
adb shell am start -n "$PKG/.MainActivity" --ei tick 1
sleep 2
S2=$(getp c1)
O2=$(getp c4)
adb reboot
adb wait-for-device
sleep 30
adb root >/dev/null 2>&1 || true
sleep 2
adb wait-for-device
expect c1 "$S2"
expect active 1
O2B=$(getp c4)
if [ "$O2B" -lt "$O2" ]; then echo "FAIL: Other lost time over reboot ($O2 → $O2B)"; exit 1; fi
echo "ok: reboot downtime added $(( (O2B - O2) / 1000 ))s to Other, Study preserved + resumed"
dev_jump $(( 3 * 60 ))
adb shell am start -n "$PKG/.MainActivity" --ei tick 1
sleep 2
S3=$(getp c1)
if [ "$S3" -le "$S2" ]; then echo "FAIL: study did not resume after boot"; exit 1; fi
echo "ok: study resumed accruing after reboot"
shot 10-after-reboot-recovery

echo
echo "ALL EMULATOR CHECKS PASSED ✅"
