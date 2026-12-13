#!/usr/bin/env bash
# Reading the view tree off a device, shared by every script here that drives an emulator.
#
# This lived inside ci/ui-capture.sh, and ci/emulator-script.sh carried its own older version of the
# same idea: `uiautomator dump` to /sdcard, then `cat` it back. That is the version that works on a
# screen which goes idle, and Today repaints a countdown once a second, so the end-to-end script was
# handed a file containing uiautomator's complaint instead of a hierarchy, four attempts running, and
# reported "Unable to find visible task label: Study" for a label the capture lane reads from the same
# screen without trouble. One copy, so a fix cannot be applied to one script and missed by the other.
#
# Callers set ADB, PKG and ACTIVITY before sourcing this; the defaults are what both scripts use.
ADB="${ADB:-adb}"
PKG="${PKG:-com.timeline24.tracker}"
ACTIVITY="${ACTIVITY:-$PKG/.MainActivity}"
DEVICE_DUMP="${DEVICE_DUMP:-/sdcard/timeline-window.xml}"
APP_DUMP="${APP_DUMP:-/sdcard/Android/data/$PKG/files/hierarchy.xml}"
APP_DUMP_ROOT="${APP_DUMP_ROOT:-/data/media/0/Android/data/$PKG/files/hierarchy.xml}"
DUMP_SOURCE="${DUMP_SOURCE:-uiautomator}"

valid_dump() {  # $1 = file
  [ -s "$1" ] || return 1
  [ "$(wc -c < "$1")" -gt 200 ] || return 1
  head -c 200 "$1" | grep -q '<?xml\|<hierarchy' || return 1
  return 0
}

# The app writes its own view tree on request, in the same schema, for the screens whose window
# never goes idle: Today repaints a countdown once a second and the first-run tour sits above it.
# The file lands in the app's external files directory, which needs no permission to write but is
# not readable by the shell user from API 30 onwards, so each of the three ways in is tried.
read_app_dump() {  # $1 = destination file
  $ADB exec-out cat "$APP_DUMP" > "$1" 2>/dev/null < /dev/null
  valid_dump "$1" && return 0
  $ADB exec-out cat "$APP_DUMP_ROOT" > "$1" 2>/dev/null < /dev/null
  valid_dump "$1" && return 0
  $ADB exec-out run-as "$PKG" cat files/hierarchy.xml > "$1" 2>/dev/null < /dev/null
  valid_dump "$1" && return 0
  return 1
}

app_dump() {  # $1 = destination file
  $ADB shell rm -f "$APP_DUMP" > /dev/null 2>&1 < /dev/null
  $ADB shell am start -n "$ACTIVITY" --ez dumpHierarchy true > /dev/null 2>&1 < /dev/null
  local attempt
  for attempt in 1 2 3 4; do
    sleep 1
    if read_app_dump "$1"; then return 0; fi
  done
  return 1
}

uiautomator_dump() {  # $1 = destination file
  $ADB shell rm -f "$DEVICE_DUMP" > /dev/null 2>&1 < /dev/null
  $ADB shell uiautomator dump "$DEVICE_DUMP" > /dev/null 2>&1 < /dev/null || return 1
  $ADB exec-out cat "$DEVICE_DUMP" > "$1" 2>/dev/null < /dev/null
  valid_dump "$1" || return 1
  return 0
}

dump_hierarchy() {  # $1 = destination file
  DUMP_SOURCE=""
  # The app's own dump first, uiautomator as the fallback. This is the reverse of the obvious order,
  # and it is because of two things the evidence showed. uiautomator waits for an idle window, which
  # never comes on a screen with a countdown or on the first-run tour above it. And when a dialog is
  # open it dumps the activity behind it: the "picker-theme" capture came back byte-identical to the
  # settings screen while its screenshot clearly showed a sheet. The app writes the topmost window,
  # idle or not, so it is the source that actually describes what is on screen.
  if app_dump "$1"; then DUMP_SOURCE="app"; return 0; fi
  if uiautomator_dump "$1"; then DUMP_SOURCE="uiautomator"; return 0; fi
  sleep 2
  if uiautomator_dump "$1"; then DUMP_SOURCE="uiautomator"; return 0; fi
  # A dump that is not a dump. `uiautomator dump` leaves the previous file in place when it cannot
  # reach an idle window and writes its complaint into the file when the bridge returns no root node,
  # so an emptiness test alone accepted both: one run reported a 60-byte hierarchy for three screens
  # and handed the settings tree to three others as though it were theirs.
  {
    printf '%s\n' "no dump: uiautomator never reached an idle window and the app-side dump failed"
    [ -s "$1" ] && head -c 300 "$1"
  } > "$1.err" 2>&1
  return 1
}
