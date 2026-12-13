#!/usr/bin/env bash
# Captures the real UI: a screenshot plus the uiautomator hierarchy for every screen and overlay,
# across a matrix of device configurations. tools/ui-gate.py then applies the layout rules to the
# dumps, and the screenshots are published as a workflow artifact so a human can look at the result
# instead of trusting a green tick.
#
# This exists because the app shipped a first-run screen whose primary button was below the bottom
# of the display: the build was clean, the static gates were clean, and nothing had ever looked at
# the rendered UI.
#
# Requires a booted emulator (ci/emulator-boot.sh) and dist/24h-activity-tracker.apk.
#
# Environment:
#   OUT        capture directory                  (default dist/ui)
#   APK        signed APK to install              (default dist/24h-activity-tracker.apk)
#   CONFIGS    override the configuration matrix  (newline separated name|w|h|dpi|font|night)
#
# Exit status: 0 when every required screen was captured, 1 otherwise. Optional sheets are
# best-effort: a picker that will not open is reported, not fatal, because the four destinations and
# the first-run tour are what must never be missing.
set -uo pipefail

PKG=com.timeline24.tracker
ACTIVITY="$PKG/.MainActivity"
OUT="${OUT:-dist/ui}"
APK="${APK:-dist/24h-activity-tracker.apk}"
DEVICE_DUMP=/sdcard/timeline-window.xml
# The app's own external files directory: writable by the app with no permission, readable by adb.
APP_DUMP="/sdcard/Android/data/$PKG/files/hierarchy.xml"
# The same file as root sees it, for images where `adb root` worked but /sdcard/Android/data did not.
APP_DUMP_ROOT="/data/media/0/Android/data/$PKG/files/hierarchy.xml"
PX_W=1080
PX_H=2400
# The tour's page count comes from its source rather than from a number written here. The script tapped
# Next three times for a five-page tour, so it never reached the page whose button says "Get started",
# the tour was never dismissed, and three captures named after Today were the tour's tree again.
ONBOARDING_JAVA="$(dirname "$0")/../app/src/main/java/com/timeline24/tracker/ui/Onboarding.java"
PAGES=$(sed -n 's/.*PAGES = \([0-9][0-9]*\).*/\1/p' "$ONBOARDING_JAVA" 2>/dev/null | head -1)
[ -n "$PAGES" ] && [ "$PAGES" -ge 2 ] 2>/dev/null || PAGES=5
DUMP_SOURCE=uiautomator
# Every tree captured in this configuration, as "<hash>=<name>" pairs. Compared against all of them
# rather than just the previous one: a capture filed under the wrong screen's name does not have to
# follow the screen it duplicates.
SEEN=""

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
  printf '::error title=ui capture::adb not found (tried PATH, ANDROID_HOME=%s)\n' "${ANDROID_HOME:-unset}"
  echo "adb not found: no capture is possible" >&2
  exit 1
fi
FIND="$(dirname "$0")/../tools/ui-find.py"
REQUIRED=0
CAPTURED=0
MISSED=""

# name|width px|height px|density dpi|font scale|night mode
# 1080x2400 @420dpi is 411x914dp, 1080x1920 @480dpi is 360x640dp, 640x1136 @320dpi is 320x568dp -
# the last being the smallest the acceptance criteria demand the tour survive, at the largest font.
CONFIGS="${CONFIGS:-411x914-f1.0-dark|1080|2400|420|1.0|yes
411x914-f1.0-light|1080|2400|420|1.0|no
360x640-f2.0-dark|1080|1920|480|2.0|yes
320x568-f2.0-light|640|1136|320|2.0|no}"

note() { printf '%s\n' "$*"; }
warn() { printf 'WARN %s\n' "$*" >&2; }

# ---------------------------------------------------------------- device helpers
shell_trim() { tr -d '\r'; }

dev_epoch() { $ADB shell date +%s 2>/dev/null | shell_trim; }

# GNU date on the Linux lane, coreutils on the macOS lane (its install step puts gnubin on PATH).
dev_set_epoch() { $ADB shell date "$(date -u -d "@$1" +%m%d%H%M%Y 2>/dev/null)" > /dev/null 2>&1; }

apply_config() {  # $1=name $2=w $3=h $4=dpi $5=font $6=night
  local dir="$OUT/$1"
  mkdir -p "$dir"
  # Kept for the scroll gestures, which have to be fractions of the real display: a swipe written
  # for 1080x2400 starts off-screen on the 640x1136 configuration and does nothing.
  PX_W="$2"
  PX_H="$3"
  # The identical-tree check is only meaningful within a configuration: a different display size
  # changes every bounds string in the tree.
  SEEN=""
  $ADB shell wm size "$2x$3" > /dev/null 2>&1 < /dev/null
  $ADB shell wm density "$4" > /dev/null 2>&1
  $ADB shell settings put system font_scale "$5" > /dev/null 2>&1
  if [ "$6" = "yes" ]; then $ADB shell cmd uimode night yes > /dev/null 2>&1
  else $ADB shell cmd uimode night no > /dev/null 2>&1; fi
  sleep 2
  # The gate needs the display geometry and the system bar frames; the dump is the authority for
  # both, and it is kept next to the screenshots so a report can be re-derived later.
  $ADB shell dumpsys window displays > "$dir/window.txt" 2>&1
  cat > "$dir/meta.json" <<EOF
{
  "name": "$1",
  "px": [$2, $3],
  "dpi": $4,
  "fontScale": $5,
  "night": $([ "$6" = "yes" ] && echo true || echo false),
  "requestedDp": [$(python3 -c "print(int(round($2 / ($4 / 160.0))))"), $(python3 -c "print(int(round($3 / ($4 / 160.0))))")]
}
EOF
  note "config $1: ${2}x${3}px @${4}dpi font=$5 night=$6"
}

launch() {  # $1 = tab index
  $ADB shell am start -n "$ACTIVITY" --es tab "$1" > /dev/null 2>&1
  sleep 3
}

# One screenshot plus one hierarchy dump, named for what is on screen.
# A dump that is not a dump. `uiautomator dump` leaves the previous file in place when it cannot
# reach an idle window, and writes its complaint into the file when the bridge returns no root node,
# so "the file is not empty" accepted both: one run reported a 60-byte hierarchy for three screens
# and handed the settings tree to three others as though it were theirs.
# Reading the device's view tree. Shared with ci/emulator-script.sh, which used to have its own copy
# and its own bug: see the comment at the top of that file.
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/dump-helpers.sh"

capture() {  # $1 = config dir, $2 = screen name, $3 = required|optional, $4 = same-ok
  local dir="$1" name="$2" kind="${3:-required}" same="${4:-}" hash dumped=0
  $ADB exec-out screencap -p > "$dir/$name.png" 2>/dev/null < /dev/null
  if dump_hierarchy "$dir/$name.xml"; then
    dumped=1
  else
    # One retry. The first capture after a configuration change can land while the activity is still
    # being recreated for the new theme or density, and there is then no settled window to walk: the
    # light configuration lost its onboarding-1 dump that way and nothing else.
    warn "no dump for $name on the first attempt, retrying"
    sleep 3
    $ADB exec-out screencap -p > "$dir/$name.png" 2>/dev/null < /dev/null
    dump_hierarchy "$dir/$name.xml" && dumped=1
  fi
  if [ "$dumped" = 1 ]; then
    # A capture whose tree matches one already taken in this configuration means the tap before it did
    # nothing, or the dump came from somewhere other than the screen it is named after. Both have
    # happened, and both were logged as a successful capture of a screen that was never on the device:
    # a search for "Accent colour" once tapped the bottom navigation instead of the row, and the
    # History screen was filed as picker-accent. It matched a capture four places back, which a
    # comparison against the previous capture alone cannot see.
    hash=$(sha256sum "$dir/$name.xml" 2>/dev/null | cut -c1-16)
    for entry in $SEEN; do
      [ "${entry%%=*}" = "$hash" ] || continue
      twin="${entry#*=}"
      [ "$twin" = "$name" ] && continue
      if [ "$same" = "same-ok" ]; then
        # Some captures are deliberately taken twice: relaunching the app and capturing Today again is
        # here to prove the second launch renders the same state, so a matching tree is the result and
        # not a suspicion. Say so instead of warning, or the warnings that do mean something - a tap
        # that did nothing, a dump filed under the wrong screen's name - sit in a pile of noise.
        note "  $name matches $twin, which is what this capture is here to show"
      else
        warn "$name has a tree identical to $twin, captured earlier in this configuration"
        printf '::warning title=ui capture::%s has a tree identical to %s, so it is probably that screen and not the one it is named after\n' \
          "$name" "$twin"
      fi
      break
    done
    SEEN="$SEEN $hash=$name"
    CAPTURED=$((CAPTURED + 1))
    note "  captured $name ($(wc -c < "$dir/$name.png") bytes png, $(wc -c < "$dir/$name.xml") bytes hierarchy from $DUMP_SOURCE)"
    return 0
  fi
  if [ "$kind" = "required" ]; then
    REQUIRED=$((REQUIRED + 1))
    MISSED="$MISSED $dir/$name"
    printf '::error title=ui capture::required capture failed: %s in %s\n' "$name" "$dir"
    warn "required capture failed: $name in $dir"
  else
    printf '::warning title=ui capture::optional capture failed: %s in %s\n' "$name" "$dir"
    warn "optional capture failed: $name in $dir"
  fi
  return 1
}

# Taps a node found by its label in the current hierarchy. Returns 1 when the label is not there,
# which callers treat as "this sheet does not exist on this screen" rather than as a failure.
tap_text() {  # $1 = label, $2 = config dir, $3 = optional dump name, $4 = "scroll" to opt in
  # Scrolling is opt-in. A label that is legitimately absent - the tour's last page has no Next, an
  # optional sheet may not exist - must cost one dump, not four dumps and four swipes, or the whole
  # capture budget goes on proving that things are not there.
  local label="$1" dir="$2" dump="${3:-}" fixed="${3:-}" coords cx cy attempt
  local attempts=1
  # Eight, not four. A search only finds what the dump contains, and the app's dump leaves out what a
  # scroll view has parked below its viewport, so a row is found only once it has been scrolled into
  # view. The settings screen at 320x568 with font scale 2.0 is about three viewports long, which four
  # attempts cannot cross: three rows reported as "not tappable" that were merely still below the fold.
  [ "${4:-}" = "scroll" ] && attempts=8

  for attempt in $(seq 1 "$attempts"); do
    if [ -z "$dump" ]; then
      # The same source the captures use. With uiautomator alone no label could be found on the tour
      # or on Today, so the tour could never be advanced or dismissed and every screen after it was
      # captured with the tour still up - three "Today" dumps identical to the tour's own.
      dump="$dir/.find.xml"
      dump_hierarchy "$dump" || dump=""
    fi
    [ -z "$dump" ] && continue

    coords=$(python3 "$FIND" "$dump" "$label" --clickable 2>/dev/null)
    [ -z "$coords" ] && coords=$(python3 "$FIND" "$dump" "$label" --clickable --contains 2>/dev/null)

    if [ -n "$coords" ]; then
      cx="${coords%% *}"; cy="${coords##* }"
      if [ "$cx" -ge 0 ] && [ "$cx" -le "$PX_W" ] && [ "$cy" -ge 0 ] && [ "$cy" -le "$PX_H" ]; then
        $ADB shell input tap "$coords" > /dev/null 2>&1 < /dev/null
        sleep 2
        return 0
      fi
      # The app's own dump walks the view tree, so it contains rows a scroll view laid out below the
      # fold, which the accessibility tree uiautomator reports does not. Tapping those coordinates is
      # a silent no-op that returns success and then captures a screen that never changed.
      # Naming the source, because the two disagree: the app's own dump reports the tree as the user
      # can see it, with what an ancestor clips away left out, while uiautomator reports every node
      # the layout measured, including rows a scroll view has parked below the viewport. A label
      # "found off-screen" means one thing from each, and the log did not say which had been read.
      warn "label '$label' is off-screen at $coords on a ${PX_W}x${PX_H} display (tree from $DUMP_SOURCE)"
    fi

    # Found below the fold, or not found at all: either way it is not reachable from here, and
    # scrolling is the only way to reach the rest of a list.
    [ -n "$fixed" ] && break
    [ "$attempts" -eq 1 ] && break
    # Three quarters of the viewport, dragged over 400ms rather than flicked: a fling travels several
    # viewports and can carry the screen clean past the row being looked for, and every swipe here goes
    # the same way, so a row overshot is a row never found.
    $ADB shell input swipe $((PX_W / 2)) $((PX_H * 3 / 4)) $((PX_W / 2)) $((PX_H * 3 / 10)) 400 \
      > /dev/null 2>&1 < /dev/null
    sleep 1
    dump=""
  done
  return 1
}

dismiss() { $ADB shell input keyevent 4 > /dev/null 2>&1; sleep 1; }

# ---------------------------------------------------------------- run
[ -f "$APK" ] || { warn "no APK at $APK"; exit 1; }
$ADB wait-for-device
$ADB root > /dev/null 2>&1 || true
sleep 2
$ADB wait-for-device
$ADB install -r "$APK" 2>&1 | tail -2
$ADB shell settings put global auto_time 0 > /dev/null 2>&1 || true
$ADB shell settings put global auto_time_zone 0 > /dev/null 2>&1 || true
# Start from nothing. build.sh no longer wipes dist/, and a dump left over from an earlier run would
# be audited as though this run had produced it - the same mistake as a failed dump inheriting the
# previous screen's tree.
rm -rf "$OUT"
mkdir -p "$OUT"

CONFIG_COUNT=$(printf '%s\n' "$CONFIGS" | grep -c '.')
index=0
# Read the matrix from descriptor 3: every adb call below inherits stdin, and adb shell reads it, so
# a loop fed on stdin runs the first configuration and then finds the rest of the list consumed.
while IFS='|' read -r name width height dpi font night <&3; do
  [ -n "$name" ] || continue
  index=$((index + 1))
  dir="$OUT/$name"
  apply_config "$name" "$width" "$height" "$dpi" "$font" "$night"

  # A fresh install shows the first-run tour, so every configuration captures it: the tour is the
  # screen that has to work at the smallest size and the largest font, and it is the one that broke.
  $ADB shell pm clear "$PKG" > /dev/null 2>&1
  launch 0
  capture "$dir" "onboarding-1" required
  for page in $(seq 2 "$PAGES"); do
    if tap_text "Next" "$dir"; then capture "$dir" "onboarding-$page" required
    else warn "could not reach onboarding page $page"; fi
  done
  if tap_text "Get started" "$dir"; then
    capture "$dir" "today-fresh" required
  else
    warn "the tour did not finish on a Get started tap"
    capture "$dir" "today-fresh" required
  fi

  for tab in 0 1 2 3; do
    case "$tab" in
      0) screen="today" ;; 1) screen="customize" ;; 2) screen="history" ;; 3) screen="settings" ;;
    esac
    launch "$tab"
    # Tab 0 is Today, which the tour's last page already landed on, so its tree is expected to match
    # today-fresh; the point of capturing it again is that a fresh launch renders the same state.
    capture "$dir" "$screen" required $([ "$screen" = "today" ] && echo same-ok)
  done

  # Two configurations also capture a live day, the pickers and the sheets. This used to be one, the
  # first, on the reasoning that these are the same views at every size and the gate checks geometry
  # rather than pixels - which is backwards: geometry is precisely what changes with the size and the
  # font scale, because the sheet body is capped by the chrome around it and a picker's rows grow with
  # the text. The first configuration is 411x914 at font scale 1.0, the roomiest combination there is
  # and the one least able to show an overflow, so the sheets and pickers were audited only where they
  # could not fail. The last configuration is 320x568 at font scale 2.0, the tightest, and the capture
  # step runs in four minutes against a thirty-minute budget, so both ends are affordable.
  if [ "$index" = 1 ] || [ "$index" = "$CONFIG_COUNT" ]; then

    # Past midnight the engine settles a live day from timestamps, so Today shows its main state:
    # an active task, a countdown and the task list, rather than the fresh-install waiting state.
    now=$(dev_epoch)
    if [ -n "$now" ]; then
      dev_set_epoch "$(( (now / 86400 + 1) * 86400 + 3600 ))"
      launch 0
      capture "$dir" "today-live" required
    fi

    launch 3
    for row in "Theme:picker-theme" "Accent colour:picker-accent" "Time format:picker-time-format" \
        "Week starts on:picker-week-start" "Day starts at:sheet-day-boundary"; do
      label="${row%%:*}"; screen="${row##*:}"
      if tap_text "$label" "$dir" "" scroll; then
        capture "$dir" "$screen" optional
        dismiss
      else
        warn "settings row not tappable: $label"
      fi
    done

    launch 1
    if tap_text "Add task" "$dir"; then
      capture "$dir" "sheet-new-task" optional
      # And actually scroll it. The second capture used to be taken straight after the first with no
      # gesture in between, so a file named -scrolled held the unscrolled tree, the capture log
      # reported both as successes, and the evidence claimed a coverage it did not have. Whether the
      # sheet's chrome-aware body cap leaves anything below the fold is what this capture is for.
      # Aim the drag at the scroller the dump names rather than at a fraction of the display. The
      # fraction is a guess about where the sheet's body is, and on a bottom-sheet dialog 80% of the
      # display height is in the sheet's fixed footer, below the scroll view - so the drag scrolled
      # nothing, the tree came back unchanged, and the capture logged "nothing below the fold" for a
      # sheet whose gesture had simply never landed inside it. Inside the body the drag leaves an
      # eighth of the height at each end, so it neither starts nor finishes outside the scroller, and
      # 400 ms keeps it a drag: a fling would travel several viewports of a short body.
      body=$(python3 "$FIND" "$dir/sheet-new-task.xml" --attr scroll-y --box 2>/dev/null < /dev/null)
      if [ -n "$body" ]; then
        read -r bx1 by1 bx2 by2 <<EOF
$body
EOF
        $ADB shell input swipe $(( (bx1 + bx2) / 2 )) $(( by2 - (by2 - by1) / 8 )) \
          $(( (bx1 + bx2) / 2 )) $(( by1 + (by2 - by1) / 8 )) 400 > /dev/null 2>&1 < /dev/null
      else
        # No vertical scroller to aim at, so keep the old display-relative drag: it costs nothing and
        # the report below will say the sheet had nothing below the fold.
        $ADB shell input swipe $((PX_W / 2)) $((PX_H * 8 / 10)) $((PX_W / 2)) $((PX_H * 4 / 10)) 300 \
          > /dev/null 2>&1 < /dev/null
      fi
      sleep 1
      # Whether an unchanged tree is the expected result is something the sheet says before the
      # gesture, so capture() is told. With no vertical scroller there is nothing below the fold and
      # the second tree has to match the first, which makes the duplicate the finding rather than a
      # suspicion; with a scroller, an unchanged tree is a drag that went nowhere.
      if [ -n "$body" ]; then
        capture "$dir" "sheet-new-task-scrolled" optional
      else
        capture "$dir" "sheet-new-task-scrolled" optional same-ok
      fi
      # And report what the drag did by comparing the two trees, not by assuming it from the flag that
      # decided where to aim. This used to warn that "the swipe that left its tree unchanged did not
      # scroll it" whenever the sheet had a vertical scroller at all - including the 320x568 font-2.0
      # configuration where the drag had just taken the tree from 9,042 bytes to 13,224 and revealed
      # exactly the content below the fold this capture exists to check. A warning that contradicts the
      # two files beside it is worse than no warning, because this line is where a reader goes to find
      # out what happened.
      if [ -f "$dir/sheet-new-task.xml" ] && [ -f "$dir/sheet-new-task-scrolled.xml" ]; then
        before=$(sha256sum "$dir/sheet-new-task.xml" | cut -c1-16)
        after=$(sha256sum "$dir/sheet-new-task-scrolled.xml" | cut -c1-16)
        if [ "$before" != "$after" ]; then
          note "  the new-task sheet scrolled: $(wc -c < "$dir/sheet-new-task.xml" | tr -d ' ') bytes of tree before the drag and $(wc -c < "$dir/sheet-new-task-scrolled.xml" | tr -d ' ') after, so the drag reached content below the fold"
        elif [ -n "$body" ]; then
          warn "the new-task sheet reports a container that can scroll vertically (dragged inside $body), but its tree is byte-identical after the drag: the gesture did not scroll it"
        else
          note "  the new-task sheet has nothing below the fold: no container in it can scroll vertically, so the two trees match"
        fi
      fi
      dismiss
    else
      warn "Add task not tappable on Customize"
    fi
    # The first task row opens the editor; its icon and colour rows open the pickers.
    if tap_text "Sleep" "$dir"; then
      capture "$dir" "sheet-edit-task" optional
      dismiss
    fi

    launch 0
    if tap_text "More actions" "$dir" || tap_text "Task actions" "$dir"; then
      capture "$dir" "sheet-row-actions" optional
      dismiss
    fi
  fi
done 3<<EOF
$CONFIGS
EOF

$ADB shell wm size reset > /dev/null 2>&1
$ADB shell wm density reset > /dev/null 2>&1
$ADB shell settings put system font_scale 1.0 > /dev/null 2>&1
rm -f "$OUT"/*/.find.xml

note ""
note "captured $CAPTURED screen(s); required failures: $REQUIRED"
if [ "$REQUIRED" -ne 0 ]; then
  note "missing:$MISSED"
  exit 1
fi
note "ui capture complete: $OUT"
exit 0
