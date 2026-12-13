#!/usr/bin/env bash
# The assertion v1.3.5 needed and never had: install the APK, start the activity, visit every
# destination so each screen's build() actually runs, and fail if anything crashed or if the
# activity is not the thing holding focus.
#
# A view attached to two parents throws while the screen is being inflated, which kills the
# activity in onCreate before a single frame is drawn. No compiler and no static check can see that;
# a booted device can, in about twenty seconds.
#
# Requires a booted emulator (ci/emulator-boot.sh) and dist/24h-activity-tracker.apk.
# Environment: OUT (default dist/screenshots), APK, ADB.
set -uo pipefail

PKG=com.timeline24.tracker
ACTIVITY="$PKG/.MainActivity"
OUT="${OUT:-dist/screenshots}"
APK="${APK:-dist/24h-activity-tracker.apk}"

# adb is not on PATH on every runner: the Linux image keeps it under the SDK, and a step that calls
# a bare `adb` fails silently per call, which reads as "the app is not running" rather than "adb was
# never found". Resolve it once, and say so if it cannot be.
resolve_adb() {
  if [ -n "${ADB:-}" ]; then printf '%s' "$ADB"; return 0; fi
  if command -v adb > /dev/null 2>&1; then command -v adb; return 0; fi
  local root
  for root in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}" \
      "${HOME:-}/Library/Android/sdk" /usr/local/lib/android/sdk "${HOME:-}/Android/Sdk"; do
    if [ -n "$root" ] && [ -x "$root/platform-tools/adb" ]; then
      printf '%s' "$root/platform-tools/adb"; return 0
    fi
  done
  printf 'adb'
}

ADB="$(resolve_adb)"
if ! command -v "$ADB" > /dev/null 2>&1 && [ ! -x "$ADB" ]; then
  printf '::error title=launch gate::adb not found (tried PATH, ANDROID_HOME=%s)\n' "${ANDROID_HOME:-unset}"
  echo "adb not found: refusing to report an app as dead when nothing was ever asked to run" >&2
  exit 1
fi
mkdir -p "$OUT"

# Report through check-run annotations as well as the log: the job log itself is not readable from
# the environment this project is authored in, and an annotation is.
report() { printf '::error title=launch gate::%s\n' "$1"; printf '%s\n' "$1" >&2; }

[ -f "$APK" ] || { report "no APK at $APK"; exit 1; }
$ADB wait-for-device
$ADB install -r "$APK" 2>&1 | tail -2
# API 33+ gates notifications behind a runtime permission; grant it so a system dialog cannot sit
# in front of the taps the later steps perform. Declining is supported in the product, this is only
# so the harness sees the app rather than the dialog.
$ADB shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS > /dev/null 2>&1 || true

$ADB logcat -c > /dev/null 2>&1 || true
$ADB shell am start -n "$ACTIVITY" > /dev/null 2>&1
sleep 8
$ADB exec-out screencap -p > "$OUT/00-first-launch.png" 2>/dev/null
focus=$($ADB shell dumpsys window 2>/dev/null | grep -E 'mCurrentFocus|mFocusedApp' | head -2 | tr -d '\r')
printf 'focus: %s\n' "$focus"

# Every destination, so each screen builds and binds at least once. The tab extra is a string on
# purpose: launcher shortcuts hand it over that way and MainActivity accepts both typings.
for tab in 0 1 2 3; do
  $ADB shell am start -n "$ACTIVITY" --es tab "$tab" > /dev/null 2>&1
  sleep 4
  $ADB exec-out screencap -p > "$OUT/00-tab$tab.png" 2>/dev/null
done

$ADB logcat -d -b crash > "$OUT/crash-buffer.txt" 2>/dev/null || true
$ADB logcat -d > "$OUT/logcat.txt" 2>/dev/null || true

failed=0
# Scoped to this app, because the crash buffer belongs to the device and not to the run: it holds
# whatever has died on the image since boot. A run failed here on a SIGILL in
# com.google.android.googlequicksearchbox:search - the emulator image's own search box - and that cost
# the capture step and the layout gate behind it, so a bad day on the image read as a defect in this app.
# Our own crash still fails the gate, matched on the package name and on the process tag logcat
# truncates it to, because a "Fatal signal" line carries only the tag and never the full package.
if [ -s "$OUT/crash-buffer.txt" ]; then
  short="${PKG: -15}"
  ours=$(grep -c -e "$PKG" -e "$short" "$OUT/crash-buffer.txt" 2>/dev/null || true)
  if [ "${ours:-0}" -gt 0 ]; then
    report "the crash buffer holds $ours line(s) from $PKG:"
    while IFS= read -r line; do
      printf '::error title=crash::%s\n' "${line//%/%25}"
    done < <(grep -e "$PKG" -e "$short" "$OUT/crash-buffer.txt" | head -60)
    failed=1
  else
    # Not swallowed either: published as a warning, echoed into the log, and left in the committed
    # buffer, because a device whose own services are dying is a device whose results deserve less
    # confidence than one whose buffer is empty.
    printf 'note: the crash buffer holds %s line(s) from other processes on this image, none from %s\n' \
      "$(wc -l < "$OUT/crash-buffer.txt" | tr -d ' ')" "$PKG"
    while IFS= read -r line; do
      printf '  other: %s\n' "$line"
    done < <(head -12 "$OUT/crash-buffer.txt")
    printf '::warning title=crash::the device crash buffer is not empty but nothing in it is from %s; the buffer is committed as crash-buffer.txt\n' "$PKG"
  fi
fi
case "$focus" in
  *"$PKG"*) printf 'ok: %s holds focus\n' "$PKG" ;;
  *) report "the activity does not hold focus: $focus"; failed=1 ;;
esac
# The process must still be alive: a crash after the first frame leaves focus on something else,
# and an ANR leaves it on the app while doing nothing.
if ! $ADB shell pidof "$PKG" > /dev/null 2>&1; then
  report "the process $PKG is not running after the tour of every tab"
  failed=1
fi
[ "$failed" = "0" ] || exit 1
printf 'launch gate passed: no crash, activity in focus, process alive\n'
exit 0
