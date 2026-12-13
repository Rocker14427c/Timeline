# 24H Activity Tracker

A lightweight, offline Android tracker with a customizable home-screen widget. The v1.4.0
release keeps the shipped v1.2 routine as the default and the four-destination UI, the expanded
editor (16 tasks, 30 glyphs, 17 colours, per-task notes, custom day start, templates and presets),
on-device backup and restore, optional notifications with a Quick Settings tile, and full
English/Hindi parity — and adds the work that came from finally looking at the app on a screen:
every display captured on an emulator in four configurations and checked by rules that read the
rendered view tree, a first day that starts at install instead of at midnight, insets that reach
every sheet and snackbar, 48dp touch targets throughout, a palette that measures against WCAG 2.1,
and a portrait contract that is declared rather than assumed.

## Original v1.2 defaults

| Task | Icon / colour | Allocation |
|---|---|---:|
| Walk | Footprints · amber `#F5B942` | 30 min |
| Study | Book · coral `#F06470` | 15 h |
| Eat | Fork and knife · emerald `#36B779` | 30 min |
| Sleep | Moon · lavender `#A78BFA` | 6 h |
| Other | Dots · slate `#94A3B8` | 2 h |

These allocations total **1,440 minutes**. A new install starts its first day immediately, at the
moment of installation, and that first day ends at the next day boundary - so the tracker is already
working the first time the app is opened, rather than after a wait of up to 24 hours. Every day,
including that first one, starts with Sleep. Users can
switch to another unfinished task without losing elapsed progress. Completing a non-Other task
falls through to Other; exhausting Other with unfinished work enters User Left.

## The four destinations

- **Today** — a hero ring with the live countdown, the day's budget, streak and state, quick
  actions (switch, recover, customize), and the task list. Rows repaint from timestamps once a
  second; the tree is rebuilt only when the schedule actually changes. Long-press a row to drag
  it into a new order — the move is applied through the engine, so a rejected reorder snaps back.
- **Customize** — the editor: name, glyph, colour, notes, allocation with a live donor preview,
  split sessions, duplicate with allocation transfer, delete with a recipient for the freed
  minutes, five built-in templates, and up to twelve named presets.
- **History** — week summary, planned-vs-actual bars for the retained days, insight stats, the
  newest day's composition donut with a legend, achievements read out of retained history, and a
  newest-first day list whose detail sheet can start a recovery for that day.
- **Settings** — theme (system/dark/light/AMOLED) and accent, 12/24-hour override, week start,
  day boundary, notifications and quiet hours, widget theme and compact mode, haptics, backup,
  battery and about. The version shown comes from the manifest through generated `BuildConfig`.

Screens never mutate state directly: they ask the activity to settle once and rebind every
destination from the same immutable snapshot.

## Customize safely

- Rename tasks, change their glyph (30 available) and colour (17 swatches, plus "auto" which
  keeps the locked family colour), add a note of up to 500 characters, change allocations, add up
  to 16 tasks, duplicate, delete, reorder, and save or load up to 12 custom presets.
  **Restore v1.2 defaults** is a separate, confirmed built-in action; it cannot be overwritten
  and does not remove history or saved presets.
- Five templates — Student, Shift, Balanced, Focus and Wellness — each sum to exactly 1,440
  minutes and apply atomically: a template that would not validate leaves the schedule untouched.
- The daily budget is kept at 1,440 minutes. A duration increase previews its counterparty and
  borrows only unelapsed time (Other is the default donor). A decrease returns time to the
  selected task. Changes that would consume elapsed time, make an allocation negative, or
  violate a split budget are rejected without applying the schedule edit — and the rejection is
  shown with the engine's own wording.
- Split a task into up to twelve active parts whose durations must sum to that task's
  allocation. Optional automatic transitions take configured breaks from Other's existing
  allocation; they never extend the day. If Other is exhausted, the normal User Left rule
  applies.
- The day boundary can move to any hour (for shift work). Changing it re-anchors today through
  the engine; history keeps the boundary each record was written with.

## Recovery and history

The app keeps the latest 14 local dates on-device. Daily records retain task identity, planned
and actual time, interrupted status, recovery totals, and schedule adjustments—even when a task
is later renamed or deleted. A qualifying day is one where the full schedule is accounted for
and completed. A streak is shown only after at least three consecutive qualifying days; an
unresolved User Left breaks it immediately.

Recovery shows a non-mutating preview of the task's added minutes and the exact donor debits.
Other is used first, followed by the future donors you select. The operation is applied only if
the full amount can be accounted for without taking elapsed time or time reserved for split
breaks. An unsuccessful preview leaves User Left and all allocations unchanged.

Charts and reports are derived, never invented: a day with no record contributes zeros and is
marked absent, and every aggregate (`core/Reports.java`) is covered by the JVM test suite.

## Backup and restore

- **Export** writes a versioned JSON envelope (`format: 24h-tracker-backup`, `envelope: 1`)
  through the Storage Access Framework, named `24h-tracker-yyyyMMdd-HHmm.json`, plus an optional
  CSV of retained history for spreadsheets. Exports are capped at 8 MB.
- **Import** reads the file, shows its version, export timestamp, day count and time zone, and
  asks for confirmation before replacing anything. The payload is re-settled under the device
  clock and time zone inside one transaction, so a restore cannot leave a half-applied day.
- The scanner accepts a bare payload as well as an envelope, ignores pretty-printing, and tracks
  brace depth and string escapes so embedded metadata can never be mistaken for the payload.
- State is written mirror-then-primary with a monotonic stamp. If the primary store is ever
  unreadable, the mirror is used and the app says so instead of silently starting over.

## Notifications, tile, widget and timing

- **Notifications** (off by default, permission requested once and never required): task
  transitions, User Left and day-complete states on one channel, and a recap of the day that just
  closed on a low-importance channel. Quiet hours and a 10-minute snooze suppress alerts without
  losing de-duplication, and snooze re-arms one inexact wake-up.
- A **Quick Settings tile** shows the active task and switches to the next one.
- The widget rows are bound from the same persisted schedule and active-task state as the app.
  The header countdown is an Android `Chronometer` using an absolute timestamp; the launcher can
  render its seconds without a per-second app service. A one-shot **inexact** alarm, widget
  lifecycle callbacks, and boot/time/time-zone broadcasts re-settle timestamp-based state and
  refresh the rows. Reboot downtime is charged to Other; task progress survives process death,
  reboot and widget recreation.
- Widget text is sized in `sp` and rows expose a single spoken summary, so font scaling and
  TalkBack work; the decorative glyphs are hidden from accessibility. The widget follows the app
  theme (auto/dark/light), has a compact mode, and resizes from 4×4 down to 2×2.
- Launcher long-press shortcuts open Today, Customize, History or a JSON export directly, and
  back returns to Today (predictive back on Android 13+).

Android and individual launchers may defer background work in Doze or under OEM battery
management. The system countdown can reach zero before the next deferred app update refreshes
the task rows. The app does not request exact-alarm permissions, run a foreground countdown
service, or promise unrestricted launcher refreshes. First-launch onboarding is four pages,
explains the day boundary and the 1,440-minute budget, and offers the notification permission and
the standard Android battery-optimization settings flow once; both are optional and can be
skipped, and Back dismisses the tour for good.

## Install, build and verify

- Download an APK from GitHub Releases, or build locally with `bash build.sh` (Android SDK
  build-tools/platform, JDK 8+, and `zip` required). `build.sh` compiles against the newest
  **stable** platform it finds (preview SDKs churn public API), generates `BuildConfig` from the
  manifest so About, the backup envelope and the APK can never disagree, and signs with
  `keystore/tracker.keystore`. The APK is not committed: `dist/` is ignored, and the signed asset
  attached to the release is the artifact of record, because a binary in the tree cannot be
  attributed to the build that produced it.
- Add the widget from the launcher after installing. Existing v1.2 tracker preferences are
  migrated into the versioned local store; app data is not intentionally cleared.
- `bash run-tests.sh` runs the pure-JVM engine regressions (two suites, 46 test methods, 496
  assertions). `bash
  ci/apk-static-checks.sh` checks a built APK with Android SDK tools. `bash ci/emulator-script.sh`
  is the Android emulator smoke test used by CI; it expects `dist/24h-activity-tracker.apk` and a
  booted, writable emulator.
- Two static gates run without a JDK: `python3 tools/check-ui-refs.py` resolves every resource
  reference and enforces English/Hindi catalogue parity, and `python3 tools/check-api.py` parses
  all Java sources to verify member names, argument counts, format-string argument counts,
  imports, the self-referencing-initializer pattern that javac rejects, and any view added to a
  second parent (which throws at inflation time and takes the activity down).
- `emulator-macos` — an Apple-silicon lane that boots a real emulator and runs a launch gate
  (install, start `MainActivity`, visit every tab, require an empty crash buffer) followed by
  `ci/emulator-script.sh`. It probes for virtualisation first and skips with a notice when the
  runner cannot provide it: GitHub-hosted runners cannot, because their Linux images expose no
  `/dev/kvm` and their macOS arm64 images report `kern.hv_support: 0` inside
  `kern.hv_vmm_present: 1`. Point it at a self-hosted runner that can virtualise and it runs for
  real. Advisory (`continue-on-error`) either way, so APK delivery never depends on it.
- CI is configured in `.github/workflows/build.yml` to run the JVM tests and APK build, then
  perform static and (when KVM is available) emulator verification.

## Source layout

- `app/src/main/java/com/timeline24/tracker/core/RoutineEngine.java` — Android-free schedule,
  timestamp settlement, splits, templates, presets, recovery and 14-day history.
- `core/Palette.java` — the locked family colours plus the extended swatches and their alpha
  helpers. `core/Reports.java` — derived aggregates: CSV, per-day charts, streaks, donut
  segments. `core/BackupCodec.java` — the backup envelope scanner. `core/Fmt.java` — durations.
- `app/src/main/java/com/timeline24/tracker/RoutineCodec.java` — versioned JSON codec (schema 3,
  reads 2 and 3) for the mirrored local state.
- `Tracker.java`, `WidgetRenderer.java`, `WidgetService.java`, receivers — persistence,
  timestamp scheduling and synchronized RemoteViews.
- `ui/` — the design system (`Ds`, `ThemeManager`, `Widgets`, `Icons`, `TimeFmt`), components
  (`Sheet`, `Snack`, `Stepper`, `ChipGrid`, `Pickers`, `BottomNav`, `RingView`, `DonutView`,
  `BarChartView`, `SegmentsView`), services (`Notifier`, `NotificationReceiver`,
  `TrackerTileService`, `Backup`, `Prefs`) and the four `Screen` implementations behind `Host`.
- `MainActivity.java` — the single activity: bottom navigation, the per-second repaint tick,
  onboarding, shortcuts and the SAF round trip.
- `tools/tests/RoutineEngineTest.java`, `tools/tests/EngineTest.java` — engine regressions.

## Privacy

Tracking data stays in mirrored SharedPreferences on the device. Backups are written only where
you point the system file picker. No account, cloud service, analytics or `INTERNET` permission
is used.
