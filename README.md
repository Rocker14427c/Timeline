# 24-Hour Activity Tracker — Premium Android Widget

A lightweight, fully offline Android app whose **product is an interactive home-screen widget**
that tracks your daily activities inside a single 24-hour budget — five shipped as sensible
defaults, **every one of them (and the total structure itself) fully customisable in-app**:

![Widget design](docs/design-preview.png)


| Activity | Icon        | Colour             | Daily limit |
|----------|-------------|--------------------|-------------|
| Walk     | Footprints  | Amber `#F5B942`    | 30 minutes  |
| Study    | Open book   | Coral red `#F06470`| 15 hours    |
| Eat      | Fork & knife| Emerald `#36B779`  | 30 minutes  |
| Sleep    | Moon        | Lavender `#A78BFA` | 6 hours     |
| Other    | Three dots  | Slate grey `#94A3B8`| 2 hours    |

The five limits total **exactly 24 hours**. These are the *shipped defaults* — nothing about
them is fixed (see [Customisation](#customisation)). Deep charcoal widget body (`#151923`), glass-like
rows, rounded progress bars whose fill always matches the activity colour, a glowing ring plus
`ACTIVE` pill on the running activity, check badges on completed ones, and a locked appearance
during waiting / user-left states. The rows live in a scrollable list: all five fit a standard
4×4 placement, and smaller placements scroll up-down so **no activity is ever hidden**.

## Getting the APK

- **GitHub Releases:** grab the latest APK from the [Releases](../../releases) section.
- **Repo:** every push builds `dist/24h-activity-tracker.apk` on this branch.
- **Local:** `bash build.sh` (needs Android SDK with build-tools + a platform, JDK 8+, `zip`).

Install: `adb install -r 24h-activity-tracker.apk` (or sideload the file), then add the widget:
**long-press home screen → Widgets → 24H Tracker → drag the 4×4 widget out**.
The in-app screen shows the live widget render, designed-state previews and tap simulation,
a *✎ Customise tasks, budgets & day start* button for the customisation screen, and a
one-top button for *battery exemption* (recommended on aggressive phones — see
Troubleshooting below). No alarm permission of any kind is requested or used.

## Customisation

Open the app → **Customise tasks**. Everything about the tracker is editable, and the changes
take effect **immediately — even while a task is running** (the running timer keeps its
progress; consumed time is keyed by task id):

- rename any task, swap its icon (15 glyphs) or its colour;
- per-task time budget via hour/minute pickers or −/+15-minute steppers;
- **add tasks** (up to 12) and **delete tasks**;
- move the **day start** (default 00:00) to any local time — reset, rollover and the
  midnight alarm all follow it;
- **↺ Shipped defaults** restores the complete shipped setup in one tap (the five tasks and
  their exact budgets, 00:00 day start, icons, colours, names); today's progress is kept.

**The 24-hour rule is absolute.** Raising a task's budget borrows time from another task's
*remaining* budget (you pick the donor) — time is never created. Lowering a task returns time
to that donor. Time already spent today can never be taken back. Add/delete are funded from /
donated to the catch-all task, so the day always totals exactly 24 h.

## Behaviour contract (as implemented and verified)

- **Single runner.** Exactly one activity accumulates at any moment. Tap a circular icon on the
  widget to switch: the previous timer stops at the tap instant, the new one resumes its old
  progress. Tapping the active activity never resets it; completed activities cannot be
  selected again that day.
- **Automatic fallback.** When Walk/Study/Eat/Sleep reaches its limit, Other automatically
  resumes from its own progress. When Other reaches its 2-hour limit the day ends:
  **User Left ❌** — all timers stop, all buttons are disabled, everything stays locked until
  midnight, even if other activities still have unused time.
- **Shipped defaults (out of the box).** The table above is what the app tracks before any
  customisation, with auto-start at 00:00 and Sleep starting the day.
- **First install.** Installed mid-day, the widget waits: *Starts at 00:00*, a live countdown
  (*Starts in 08h 25m*), zeroed bars and disabled icons. At 00:00 all bars reset, all buttons
  enable and **Sleep starts from zero** — on every new day, including after User Left.
- **Reboot recovery.** Boot downtime is untracked time charged to Other (once), the previously
  active activity keeps its progress and automatically resumes after boot. If downtime
  exhausts Other, the day ends in User Left instead. A reboot crossing midnight splits the
  downtime at 00:00 across the two days' Other budgets, and the new day still starts with
  Sleep. Ordinary app closure, swipe-away and screen-off are *not* reboots — tracking simply
  continues (accounting is timestamp-based, not tick-based).
- **Refresh — live and on demand.** The header shows a second-by-second countdown of the
  running activity (and the waiting banner a live countdown to 00:00), rendered by the
  launcher itself so it ticks even in deep idle. On top of that, the whole widget re-settles
  and repaints at least every minute on the system clock: a minute-aligned one-shot driver
  (permission-free, re-anchored on every event), a self-perpetuating catch-all alarm, the
  launcher's own cycle, and `DATE_CHANGED` at midnight. Tapping the header (or its ↻ glyph,
  or the banner) forces an immediate re-settle and repaint. Deep Doze may stretch a system
  update window; the accounting stays exact regardless, because every settle
  recomputes real elapsed time from wall-clock anchors.
- **The widget cannot go stale.** Updates are driven by several *independent* mechanisms,
  each of which alone recovers the full state on its next fire — so a midnight reset or a
  minute refresh never depends on a single alarm chain surviving:
  1. the minute-aligned one-shot driver, **re-armed before any rendering** so a rendering
     failure can never kill it (no exact-alarm permission needed);
  2. a self-perpetuating inexact repeating catch-all alarm that never needs re-arming and
     re-establishes the one-shot on every fire;
  3. a dedicated one-shot timer just past local midnight for the 00:00 reset;
  4. system-driven updates: the launcher's own `updatePeriodMillis` cycle, plus
     `DATE_CHANGED` / `TIME_SET` / `TIMEZONE_CHANGED` / `BOOT_COMPLETED` broadcasts — the
     date-flip broadcast fires the 00:00 reset at midnight even if every alarm was lost;
  5. the launcher-rendered Chronometer countdown, which ticks live with zero app wakeups,
     and tap-to-refresh on the header.
- **Reliability.** State is committed synchronously to two mirrored preference files on every
  event (a corrupted primary file falls back to the mirror instead of resetting your day);
  reboot detection is redundant (BOOT_COMPLETED broadcast **and** a monotonic-clock-reset
  check, so a missed broadcast still recovers); limits can never be exceeded; two activities
  can never run simultaneously (verified by a randomized fuzz simulation of 80,000+
  operations).

## Troubleshooting (real-world phones)

- **Battery:** open the app once and tap *Battery ✓* so the system exempts the tracker from
  battery optimization. On MIUI/OneUI/OxygenOS also allow *autostart* and set the app to
  *No battery restrictions* — otherwise the OS may silently stop minute updates.
- **Force-stopping the app** (or an OEM "cleaner" doing it) stops all background execution
  until you open the app again — this is an Android platform rule that no widget can bypass.
  Normal swiping away or closing the app is *fine*: tracking continues and the widget keeps
  updating.

## Verification

- `bash run-tests.sh` — 2.2 million assertions in a pure-JVM suite covering every rule,
  for the shipped plan and for custom plans (including repair of corrupt stored plans):
  waiting state, midnight reset, switching semantics, auto-fallback, User Left, day rollover,
  same-day/cross-midnight reboot recovery, double-count prevention, clock jumps, timezone
  correctness, formatting, and invariant fuzzing.
- CI (`.github/workflows/build.yml`) on every push: runs the engine suite, builds and
  signature-verifies the APK, then **statically verifies the shipped APK with the SDK's own
  tools** (`ci/apk-static-checks.sh`): manifest integrity, min/target SDK, launcher activity,
  permissions (incl. the *absence* of `INTERNET` — fully offline), the widget provider, the
  scrollable list service and the system-event receiver, widget metadata, all widget view
  resources, per-colour drawables, every application class in `classes.dex`, and a valid
  signature. The freshly built APK is committed back to this branch at
  `dist/24h-activity-tracker.apk` and attached to GitHub Releases.
- On KVM-capable runners (or via `[emulator]` in the commit message), CI additionally boots an
  Android 11 emulator and verifies the real product end-to-end through adb
  (`ci/emulator-script.sh`): fresh install → waiting → midnight start → selection → real-time
  accrual → switch preservation → Walk-limit fallback → User Left lockout → next-day reset →
  **`adb reboot`** → downtime accounting and resume, with screenshots of the actual widget
  render committed under `dist/screenshots/`.

## Project layout

```
app/src/main/java/com/timeline24/tracker/
  core/TrackerEngine.java   ← pure state machine (no Android imports)
  core/Plan.java            ← immutable, validated task plan (shipped defaults live here)
  core/Fmt.java             ← "5h 20m / 15h", "9h 40m remaining", "Starts in 08h 25m"
  Tracker.java              ← persistence (mirrored), settlement, permission-free refresh drivers
  WidgetRenderer.java       ← root RemoteViews: header, banner, scrollable list
  WidgetService.java        ← list factory: settles, binds the five rows, fill-in taps
  MainWidgetProvider.java   ← widget provider (updates, timezone changes)
  TickReceiver.java         ← minute tick (signature-guarded)
  TapReceiver.java          ← widget tap handling (not exported)
  SystemEventsReceiver.java ← boot/shutdown/date-change/time-set recovery net
  MainActivity.java         ← live preview, designed-state previews, tap simulation
  CustomiseActivity.java    ← the in-app customisation screen (all settings live here)
tools/tests/EngineTest.java ← JVM test suite
ci/emulator-script.sh       ← end-to-end adb verification on an emulator
build.sh / run-tests.sh     ← toolchain scripts (raw aapt2/javac/d8/apksigner, no Gradle)
keystore/tracker.keystore   ← self-signed signing key (store/key pass: tracker24, alias: tracker)
```

## Privacy

Everything is local and offline. No accounts, cloud services, ads or analytics. No
`INTERNET` permission is requested at all.
